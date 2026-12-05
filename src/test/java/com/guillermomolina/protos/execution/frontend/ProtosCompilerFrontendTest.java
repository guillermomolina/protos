/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.analysis.ProtosDocumentSnapshot;
import com.guillermomolina.protos.analysis.ProtosStaticAnalysisSession;
import com.guillermomolina.protos.analysis.ProtosStaticParseResult;
import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.ToolingProjection;
import com.guillermomolina.protos.execution.bootstrap.generated.GeneratedFrontendSeed;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ast.SurfaceLiteral;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.parser.ast.SurfaceSlotCreation;
import com.guillermomolina.protos.source.SourceSpan;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.management.ExecutionListener;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * Focused regression of the production route: ordinary parsing, evaluation, imports and tooling
 * recognize source through the Context-owned Protos compiler frontend and reach the existing
 * compiler backend. One initialized owner is shared wherever independent ownership,
 * initialization or termination is not itself under test. The CoreRoot matrix needs an
 * unpublished root per scenario and stays in the explicitly selected maintenance acceptance of
 * {@link ProtosI190AFrontendProbe}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class ProtosCompilerFrontendTest {
    private ProtosFrontendTestOwner shared;

    @TempDir
    Path temporary;

    private synchronized ProtosFrontendTestOwner shared() {
        if (shared == null) {
            shared = ProtosFrontendTestOwner.open();
        }
        return shared;
    }

    @AfterAll
    void closeShared() {
        if (shared != null) {
            shared.close();
        }
    }

    private static Source source(String text, String name) {
        return Source.newBuilder(ProtosLanguage.ID, text, name).buildLiteral();
    }

    // Compiler recognition ---------------------------------------------------------------------

    @Test
    void ordinaryParseAndEvalUseTheContextFrontend() {
        ProtosFrontendTestOwner owner = shared();
        assertEquals(42L, owner.context().parse(source("x: 40\nx + 2", "parse.protos")).execute().asLong());
        assertTrue(owner.isReady(), owner.failure());
        assertEquals(3L, owner.context().eval(source("1 + 2", "eval.protos")).asLong());
    }

    @Test
    void importedSourcesCompileThroughTheFrontend() {
        assertEquals(3L, shared().context().eval(source(
                "Arrays: import(\"std:collections/array\")\nArrays.reverse([1, 2, 3])[0]",
                "imports.protos")).asLong());
    }

    @Test
    void repeatedImportsThroughTheParseAdmissionKeepOneModuleInstance() {
        assertTrue(shared().context().eval(source(
                "first: import(\"std:collections/array\")\n"
                        + "second: import(\"std:collections/array\")\n"
                        + "(first === second) && (first.reverse([1, 2])[0] == 2)",
                "import-identity.protos")).asBoolean());
    }

    /**
     * The private compiler's implementation sources are internal: an application observer filtered
     * to them sees nothing while the private frontend recognizes a fresh application source,
     * whereas an observer filtered to that application source sees its roots.
     */
    @Test
    void privateCompilerRootsDoNotReachApplicationInstrumentation() {
        ProtosFrontendTestOwner owner = shared();
        List<String> privateSources = Collections.synchronizedList(new ArrayList<>());
        List<String> applicationRoots = Collections.synchronizedList(new ArrayList<>());
        try (ExecutionListener privateListener = ExecutionListener.newBuilder()
                        .roots(true)
                        .sourceFilter(candidate -> isPrivateFrontendSource(candidate.getName()))
                        .onEnter(event -> privateSources.add(String.valueOf(event.getLocation())))
                        .attach(owner.context().getEngine());
                ExecutionListener applicationListener = ExecutionListener.newBuilder()
                        .roots(true)
                        .sourceFilter(candidate -> candidate.getName().equals("instrumented.protos"))
                        .onEnter(event -> applicationRoots.add(String.valueOf(event.getRootName())))
                        .attach(owner.context().getEngine())) {
            assertEquals(14L, owner.context().eval(source(
                    "twice: (value) => { value * 2 }\n/* fresh text for recognition */ twice(7)",
                    "instrumented.protos")).asLong());
            assertTrue(owner.isReady(), owner.failure());
        }
        assertTrue(privateSources.isEmpty(),
                () -> "private compiler roots reached application instrumentation: " + privateSources);
        assertFalse(applicationRoots.isEmpty(), "the application observer must be live");
    }

    private static boolean isPrivateFrontendSource(String name) {
        String normalized = name.replace('\\', '/');
        return normalized.endsWith("/source/internal/Frontend.protos")
                || normalized.endsWith("/source/internal/ParserEngine.protos")
                || normalized.endsWith("/source/internal/Scanner.protos");
    }

    @Test
    void syntaxFailuresKeepTheirFamilyAndPosition() {
        ParseError rparen = assertThrows(ParseError.class, () -> shared().recognize("1 + )"));
        assertTrue(rparen.getMessage().contains("RPAREN"), rparen.getMessage());
        assertEquals(new SourceSpan(4, 5), rparen.span());
        assertFalse(rparen.isUnexpectedEndOfSource());

        PolyglotException hosted = assertThrows(PolyglotException.class,
                () -> shared().context().parse(source("x: 1\n1 + )", "named.protos")));
        assertTrue(hosted.getMessage().contains("RPAREN"), hosted.getMessage());
        assertTrue(hosted.isSyntaxError());
        assertFalse(hosted.isInternalError());
        assertFalse(hosted.isIncompleteSource());
        assertEquals(9, hosted.getSourceLocation().getCharIndex());
        assertEquals(1, hosted.getSourceLocation().getCharLength());
        assertTrue(shared().isReady(), shared().failure());
    }

    @Test
    void incompleteSourceKeepsTheUnexpectedEndFlag() {
        ParseError eof = assertThrows(ParseError.class, () -> shared().recognize("f(1, "));
        assertTrue(eof.isUnexpectedEndOfSource());
        assertTrue(eof.getMessage().contains("EOF"), eof.getMessage());

        PolyglotException hosted = assertThrows(PolyglotException.class,
                () -> shared().context().parse(source("f(1, ", "incomplete.protos")));
        assertTrue(hosted.isSyntaxError());
        assertFalse(hosted.isInternalError());
        assertTrue(hosted.isIncompleteSource());
    }

    @Test
    void unsupportedOperatorSpellingIsALexicalFailureAtItsOffset() {
        LexicalError lexical = assertThrows(LexicalError.class, () -> shared().recognize("a ~~> b"));
        assertEquals(2, lexical.offset().orElse(-1));
        assertTrue(lexical.getMessage().startsWith("Unsupported symbolic operator '~~>'"),
                lexical.getMessage());

        PolyglotException hosted = assertThrows(PolyglotException.class,
                () -> shared().context().parse(source("a ~~> b", "lexical.protos")));
        assertTrue(hosted.isSyntaxError());
        assertFalse(hosted.isInternalError());
        assertFalse(hosted.isIncompleteSource());
        assertEquals(2, hosted.getSourceLocation().getCharIndex());
    }

    @Test
    void malformedHostUtf16IsRejectedNotSubstituted() {
        LexicalError unpaired = assertThrows(LexicalError.class, () -> shared().recognize("a + \uD800"));
        assertEquals(4, unpaired.offset().orElse(-1));
        LexicalError low = assertThrows(LexicalError.class, () -> shared().recognize("'\uDC00'"));
        assertEquals(1, low.offset().orElse(-1));
        assertTrue(shared().isReady(), shared().failure());
    }

    @Test
    void supplementaryCharactersKeepTheirValueAndUtf16Spans() {
        SurfaceSequence program = shared().recognize("x: '😀'");
        SurfaceSlotCreation creation = assertInstanceOf(SurfaceSlotCreation.class, program.expressions().get(0));
        SurfaceLiteral literal = assertInstanceOf(SurfaceLiteral.class, creation.value());
        assertEquals(new SourceSpan(3, 7), literal.span());
        assertEquals(7, program.span().endOffset());
    }

    // Build-time seed admission and ownership ----------------------------------------------------

    @Test
    void thePackagedInventoryMatchesTheGeneratedEntries() throws IOException {
        ProtosBootstrapArtifactGenerator.SeedAdmission admitted =
                ProtosBootstrapArtifactGenerator.SeedAdmission.admit(shared().trustedRoot());
        StringBuilder canonical = new StringBuilder();
        for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
            canonical.append(entry.identity()).append('\n');
        }
        assertEquals(GeneratedFrontendSeed.MANIFEST_SHA256,
                ProtosCompilerFrontend.sha256(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        assertEquals(70, GeneratedFrontendSeed.entries().size());
        String object = shared().trustedText(ProtosCompilerFrontend.STANDARD_OBJECT);
        assertEquals(GeneratedFrontendSeed.entries().stream()
                        .filter(entry -> entry.identity().equals(ProtosCompilerFrontend.STANDARD_OBJECT))
                        .findFirst().orElseThrow().factory().get(),
                admitted.seedSurface(ProtosCompilerFrontend.STANDARD_OBJECT, object));
    }

    private Path copiedInventory() throws IOException {
        Path root = temporary.resolve("root");
        Path manifest = root.resolve(ProtosCompilerFrontend.MANIFEST);
        Files.createDirectories(manifest.getParent());
        Files.copy(shared().trustedRoot().resolve(ProtosCompilerFrontend.MANIFEST), manifest);
        return root;
    }

    @Test
    void aStaleOrCorruptInventoryIsRefused() throws IOException {
        Path root = copiedInventory();
        Path manifest = root.resolve(ProtosCompilerFrontend.MANIFEST);
        Files.writeString(manifest, Files.readString(manifest, StandardCharsets.UTF_8)
                + "protos/lib/core/Unexpected.protos\n", StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root));
        Files.delete(manifest);
        assertThrows(IOException.class, () -> ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root));
    }

    @Test
    void changedMissingAndUnexpectedTrustedSourcesAreRefused() throws IOException {
        Path root = copiedInventory();
        ProtosBootstrapArtifactGenerator.SeedAdmission admitted = ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root);
        String identity = ProtosCompilerFrontend.STANDARD_OBJECT;
        assertThrows(IllegalStateException.class, () -> admitted.exactBytes(identity), "missing source");
        Path object = admitted.pathOf(identity);
        Files.createDirectories(object.getParent());
        String text = shared().trustedText(identity);
        Files.writeString(object, text + "\n", StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> admitted.seedSurface(identity, text + "\n"),
                "changed source");
        assertThrows(IllegalStateException.class,
                () -> admitted.exactBytes("protos/lib/core/Unexpected.protos"), "unexpected source");
        assertEquals(null, admitted.trustedIdentity(temporary.resolve("elsewhere.protos")));
    }

    @Test
    void aSymbolicLinkEscapingTheTrustedRootIsRefusedDespiteAValidDigest() throws IOException {
        Path root = copiedInventory();
        String identity = ProtosCompilerFrontend.STANDARD_OBJECT;
        Path outside = temporary.resolve("outside").resolve("core");
        Files.createDirectories(outside);
        // Exact packaged content: its digest is valid, only its origin is outside the root.
        Files.writeString(outside.resolve("Object.protos"), shared().trustedText(identity), StandardCharsets.UTF_8);
        Path linkedCore = root.resolve("lib").resolve("core");
        Files.createDirectories(linkedCore.getParent());
        ProtosBootstrapArtifactGenerator.SeedAdmission admitted =
                ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root);
        Files.createSymbolicLink(linkedCore, outside);

        IllegalStateException admissionRefused =
                assertThrows(IllegalStateException.class,
                        () -> ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root));
        assertTrue(admissionRefused.getMessage().contains(
                "seed identity outside the trusted root " + identity),
                admissionRefused.getMessage());

        IllegalStateException refused =
                assertThrows(IllegalStateException.class, () -> admitted.exactBytes(identity));
        assertTrue(String.valueOf(refused.getCause()).contains("outside the trusted root"),
                String.valueOf(refused.getCause()));
        assertEquals(null, admitted.trustedIdentity(admitted.pathOf(identity)));
    }

    @Test
    void aSymbolicLinkInventoryEscapingTheTrustedRootIsRefused() throws IOException {
        Path root = copiedInventory();
        Path manifest = root.resolve(ProtosCompilerFrontend.MANIFEST);
        Path outside = temporary.resolve("outside-inventory.txt");
        Files.move(manifest, outside);
        Files.createSymbolicLink(manifest, outside);
        IOException refused = assertThrows(IOException.class, () -> ProtosBootstrapArtifactGenerator.SeedAdmission.admit(root));
        assertTrue(refused.getMessage().contains("outside the trusted root"), refused.getMessage());
    }

    @Test
    void theFrontendInitializesFromThePreparedArtifactWithoutSeedFactories() {
        shared().recognize("x");
        assertTrue(shared().isReady(), shared().failure());
        for (Class<?> nested : ProtosCompilerFrontend.class.getDeclaredClasses()) {
            assertFalse(nested.getSimpleName().equals("SeedAdmission"), "no runtime seed admission");
        }
        assertEquals(null, ProtosCompilerFrontend.class.getResource(
                "/com/guillermomolina/protos/execution/ProtosCompilerFrontend$SeedAdmission.class"));
    }

    @Test
    void independentContextsOwnIndependentFrontendsAndNoProcess() {
        try (ProtosFrontendTestOwner other = ProtosFrontendTestOwner.open()) {
            SurfaceSequence first = shared().recognize("a + 1");
            SurfaceSequence second = other.recognize("a + 1");
            assertNotSame(shared().frontend(), other.frontend());
            assertEquals(first, second);
            assertEquals(null, other.owner().embeddedProcessOrNull(), "recognition creates no Process");
            assertTrue(other.isReady() && shared().isReady());
        }
    }

    @Test
    void ordinarySourceFailuresDoNotInvalidateAReadyOwner() {
        assertThrows(ParseError.class, () -> shared().recognize("a b"));
        assertThrows(LexicalError.class, () -> shared().recognize("'unterminated"));
        assertTrue(shared().isReady(), shared().failure());
        assertEquals(1, shared().recognize("a").expressions().size());
    }

    @Test
    void aCompilerContextCannotOwnAnotherFrontend() {
        shared().recognize("x");
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> shared().withCompilerEntered(
                        () -> ProtosLanguageContext.current().compilerFrontendForRuntime()));
        assertTrue(refused.getMessage().contains("cannot own another compiler frontend"),
                refused.getMessage());
        assertTrue(shared().isReady(), shared().failure());
    }

    private static void requireAllPass(List<String> lines) {
        assertTrue(lines.stream().noneMatch(line -> line.startsWith("FAIL ")), String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("PASS ")), "no witness executed");
    }

    @Test
    void closingAnIdleParentClosesItsCompilerAndReleasesCustody() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("close-idle"));
    }

    @Test
    void cancellingTheParentDuringAnActiveRecognitionReleasesCustody() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("cancel-parse"));
    }

    @Test
    void ownersAreIsolatedAndOverlappingUseOfOneOwnerIsExclusive() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("isolation"));
    }

    @Test
    void typedToolingFactsReferToTheProjectedTreeByIdentity() {
        ToolingProjection tooling = shared().parseTooling("f(a) { b }\nif(c) { d } else { e }");
        assertEquals(1, tooling.contextualElseOrigins().size());
        assertSame(tooling.program().expressions().get(1), tooling.contextualElseOrigins().get(0).owner());
        assertEquals("", tooling.tokens().get(tooling.tokens().size() - 1).token().lexeme());
    }

    // Tooling ownership -------------------------------------------------------------------------

    @Test
    void oneAnalysisSessionReusesOneFrontendAcrossOperations() {
        try (ProtosStaticAnalysisSession session = new ProtosStaticAnalysisSession()) {
            session.openWorkspace("w");
            session.putDocument("w", new ProtosDocumentSnapshot("d", 1, "x: 1\nx"));
            assertTrue(session.parseCurrent("w", "d").orElseThrow() instanceof ProtosStaticParseResult.Parsed);
            var frontend = session.core().frontend();
            session.putDocument("w", new ProtosDocumentSnapshot("d", 2, "1 + )"));
            ProtosStaticParseResult.Failed failed = assertInstanceOf(
                    ProtosStaticParseResult.Failed.class, session.parseCurrent("w", "d").orElseThrow());
            assertTrue(failed.message().contains("RPAREN"), failed.message());
            assertSame(frontend, session.core().frontend());
            assertTrue(session.core().sourceLayout(new ProtosDocumentSnapshot("d", 3, "a; b"))
                    .sourceFacts().sequenceSeparators().size() == 1);
        }
    }
}
