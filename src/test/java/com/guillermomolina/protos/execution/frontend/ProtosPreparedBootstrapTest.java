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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The operational bootstrap from the prepared artifact packaged with the product: the private
 * compiler Context and the standard Core run admitted prepared code, the standard Object's
 * source-backed Closures project their admitted language-owned variants, ordinary programs keep
 * the Protos frontend, a selected CoreRoot keeps its rules, and the admission refuses every
 * changed or incomplete artifact without any alternative. Manipulated artifacts are private
 * in-memory fixtures handed to the admission; the packaged resources are never changed.
 */
final class ProtosPreparedBootstrapTest {
    private static final List<String> OBJECT_SOURCE_CLOSURES =
            List.of("init", "==", "match", "createSlot", "updateSlot", "ifNull", "ifNotNull");
    private static final String RESOURCES = ProtosCompilerFrontend.PreparedAdmission.RESOURCES;

    @TempDir
    Path temporary;

    private static org.graalvm.polyglot.Source source(String text, String name) {
        return org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, text, name).buildLiteral();
    }

    // Product class path ------------------------------------------------------------------------

    @Test
    void thePreparedArtifactIsAProductResourceAndTheSeedIsBuildOnly() throws IOException {
        for (String name : List.of("index", "index.sha256", "graalvm")) {
            assertNotNull(ProtosCompilerFrontend.class.getResource(RESOURCES + name), name);
        }
        Path classes = Path.of("target", "classes");
        Path packaged = classes.resolve("META-INF/protos/bootstrap");
        try (Stream<Path> files = Files.list(packaged)) {
            assertEquals(77, files.filter(file -> file.toString().endsWith(".code")).count(),
                    "70 source payloads and 7 Object projections");
        }
        String seed = "com/guillermomolina/protos/execution/bootstrap/generated/GeneratedFrontendSeed";
        String generator = "com/guillermomolina/protos/execution/ProtosBootstrapArtifactGenerator";
        for (String buildOnly : List.of(seed, generator)) {
            assertFalse(Files.exists(classes.resolve(buildOnly + ".class")), buildOnly);
            assertTrue(Files.exists(Path.of("target", "bootstrap-generator-classes", buildOnly + ".class")),
                    buildOnly);
            assertTrue(Files.exists(Path.of("target", "test-classes", buildOnly + ".class")),
                    "maintenance reaches " + buildOnly + " through the test class path only");
        }
        try (Stream<Path> files = Files.walk(classes)) {
            assertEquals(List.of(), files.map(Path::toString)
                    .filter(name -> name.contains("GeneratedFrontendSeed")
                            || name.contains("ProtosCompilerFrontend$SeedAdmission")
                            || name.contains("ProtosBootstrapArtifactGenerator"))
                    .toList(), "no build-only class in the product output");
        }
        assertFalse(Files.exists(Path.of("src", "main", "java", "com", "guillermomolina", "protos", "execution",
                "host", "embedding", "generated", "GeneratedFrontendSeed.java")), "the seed is build source");
        String metadata = Files.readString(Path.of("src", "main", "resources", "META-INF", "native-image",
                "com.guillermomolina", "protos", "reachability-metadata.json"), StandardCharsets.UTF_8);
        assertTrue(metadata.contains("\"META-INF/protos/bootstrap/**\""), "Native Image includes the artifact");
        assertFalse(metadata.contains("GeneratedFrontendSeed") || metadata.contains("ArtifactGenerator"),
                "Native Image registers no build-only class");
    }

    // Operational bootstrap ---------------------------------------------------------------------

    @Test
    void thePrivateContextBootstrapsFromPreparedCodeWithoutAuthority() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            assertEquals(3L, owner.context().eval(source("1 + 2", "first.protos")).asLong());
            assertTrue(owner.isReady(), owner.failure());
            owner.withCompilerEntered(() -> {
                ProtosLanguageContext compiler = ProtosLanguageContext.current();
                assertTrue(compiler.isCompilerContextForRuntime());
                assertNull(compiler.embeddedProcessOrNull(), "no Process in the private Context");
                assertNull(compiler.hostExecutionContextOrNullForRuntime(), "no RootActor host");
                for (ProtosObjectValue module : List.of(
                        owner.parserModule(), owner.moduleEntered(ProtosCompilerFrontend.FRONTEND))) {
                    int prepared = 0;
                    for (Object value : module.localSlotsSnapshot().values()) {
                        if (value instanceof ProtosClosureValue closure && closure.nativeBody().isEmpty()) {
                            ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
                            assertNotNull(plan.preparedMemberOrNull(), "a prepared bootstrap Closure");
                            assertNull(plan.definitionForRuntime(), "no canonical definition");
                            assertNotNull(plan.definitionMetadataForRuntime(), "metadata is kept");
                            prepared++;
                        }
                    }
                    assertTrue(prepared > 0, "the module publishes prepared Closures");
                }
                return null;
            });
            assertEquals(1, owner.recognize("a").expressions().size(), "prepared Closures behave");
        }
    }

    @Test
    void aTrustedResourceOutsideTheInventoryIsRecognizedAfterReadiness() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            owner.recognize("x");
            String module = "uri";
            assertFalse(owner.manifest().contains("protos/lib/" + module + "/module.protos"));
            owner.withCompilerEntered(() -> {
                ProtosObjectValue loaded = owner.moduleEntered(
                        ProtosStandardLibraryModuleResolver.moduleKey(module));
                boolean recognized = loaded.localSlotsSnapshot().values().stream()
                        .filter(value -> value instanceof ProtosClosureValue closure
                                && closure.nativeBody().isEmpty())
                        .map(value -> ((ProtosClosureValue) value).preparedExecutionPlanOrNullForRuntime())
                        .anyMatch(plan -> plan.preparedMemberOrNull() == null && plan.definitionForRuntime() != null);
                assertTrue(recognized, "recognized and compiled by the private Protos frontend");
                return null;
            });
            assertTrue(owner.isReady(), owner.failure());
        }
    }

    @Test
    void theStandardCoreOfTheOwnerRunsPreparedCode() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            assertEquals(6L, owner.context().eval(source("(1 + 2) * 2", "core.protos")).asLong());
            Set<String> prepared = preparedSources(owner.owner());
            assertTrue(prepared.contains("lib/core/Array.protos"), prepared::toString);
            assertTrue(prepared.contains("lib/core/prelude.protos"), prepared::toString);
            assertFalse(prepared.contains("core.protos"), "an application program is never prepared");
            assertTrue(owner.isReady(), owner.failure());
        }
    }

    /** The trailing path of the Source of every prepared code rebuilt in {@code context}. */
    @SuppressWarnings("unchecked")
    private static Set<String> preparedSources(ProtosLanguageContext context) {
        try {
            Field field = ProtosLanguage.class.getDeclaredField("preparedCodeGroups");
            field.setAccessible(true);
            Map<ProtosPreparedCode, ?> groups =
                    Map.copyOf((Map<ProtosPreparedCode, ?>)
                            field.get(context.languageForRuntime()));
            Set<String> names = new TreeSet<>();
            for (ProtosPreparedCode code : groups.keySet()) {
                String path = code.source().getURI() == null
                        ? code.source().getName()
                        : String.valueOf(code.source().getURI().getPath());
                int lib = path.lastIndexOf("lib/core/");
                names.add(lib >= 0 ? path.substring(lib) : code.source().getName());
            }
            return names;
        } catch (ReflectiveOperationException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    @Test
    void objectClosuresSharePreparedVariantsOnlyWithinTheirLanguage() {
        try (Engine engine = Engine.create();
                ProtosFrontendTestOwner first = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner second = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner foreign = ProtosFrontendTestOwner.open()) {

            for (ProtosFrontendTestOwner owner : List.of(first, second, foreign)) {
                assertTrue(owner.context().eval(source(
                        "1.ifNull(() => 0) == 1", "object.protos")).asBoolean());
            }

            assertNotSame(first.owner(), second.owner());
            assertNotSame(first.frontend(), second.frontend());

            assertSame(
                    first.owner().languageForRuntime(),
                    second.owner().languageForRuntime());

            assertNotSame(
                    first.owner().languageForRuntime(),
                    foreign.owner().languageForRuntime());

            ProtosObjectValue object = ProtosObjectValue.rootObject();
            assertTrue(object.isFrozen());

            for (String selector : OBJECT_SOURCE_CLOSURES) {
                ProtosClosureValue closure = assertInstanceOf(
                        ProtosClosureValue.class,
                        object.readLocalSlot(selector).orElseThrow());

                assertTrue(
                        closure.isPublishedWithoutPhysicalPlanForRuntime(),
                        selector);

                assertNull(
                        closure.preparedExecutionPlanOrNullForRuntime(),
                        selector);

                ProtosClosureExecutionPlan.Template template =
                        closure.executionTemplateOrNullForRuntime();

                assertNotNull(template, selector);

                ProtosPreparedCode.Member member = template.preparedMember();
                assertNotNull(member, "Object must be published from prepared code");
                assertNull(template.definition(), selector);
                assertNull(template.bindingAnalysis(), selector);

                ProtosPreparedCode variant =
                        member.code().objectProjectionOrNull(member);
                assertNotNull(variant, selector);

                ProtosClosureExecutionPlan one = project(first, closure);
                ProtosClosureExecutionPlan again = project(first, closure);
                ProtosClosureExecutionPlan other = project(second, closure);
                ProtosClosureExecutionPlan independent = project(foreign, closure);

                assertSame(one, again, selector);

                // The logical identity belongs to the initial member,
                // while the actual executable comes from its admitted
                // post-publication variant.
                assertSame(
                        one,
                        first.inOwner(() ->
                                first.owner().preparedCodeGroups(variant).entryPlan()));

                assertSame(
                        independent,
                        foreign.inOwner(() ->
                                foreign.owner().preparedCodeGroups(variant).entryPlan()));

                assertSame(one, other, selector + ": one executable per language");
                assertNotSame(one, independent, selector);

                assertSame(
                        one.bytecodeActivationRootForTesting(),
                        other.bytecodeActivationRootForTesting());

                assertSame(
                        one.bytecodeActivationTargetForComposition(),
                        other.bytecodeActivationTargetForComposition());

                assertNotSame(
                        one.bytecodeActivationTargetForComposition(),
                        independent.bytecodeActivationTargetForComposition());

                for (ProtosClosureExecutionPlan plan : List.of(one, independent)) {
                    assertTrue(plan.loweredAfterStandardPublication(), selector);
                    assertNull(plan.definitionForRuntime(), selector);
                    assertNull(plan.bytecodeBindingAnalysisForTesting(), selector);
                    assertSame(template, plan.templateForRuntime(), selector);
                    assertSame(member, plan.preparedMemberOrNull(), selector);

                    assertEquals(
                            template.definitionMetadata().parameters(),
                            plan.definitionMetadataForRuntime().parameters(),
                            selector);
                }

                assertNull(
                        closure.preparedExecutionPlanOrNullForRuntime(),
                        "invocation never installs a physical plan into Object");

                assertSame(
                        template,
                        closure.executionTemplateOrNullForRuntime());
            }
        }
    }

    private static ProtosClosureExecutionPlan project(
            ProtosFrontendTestOwner owner, ProtosClosureValue closure) {
        return owner.inOwner(() ->
                ProtosClosureCallPreparation.effectiveExecutionPlan(
                        closure, owner.owner().languageForRuntime()));
    }

    @Test
    void independentlyAdmittedPayloadsReuseOneLanguageOwnedGroup()
            throws IOException {
        try (Engine engine = Engine.create();
                ProtosFrontendTestOwner first = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner second = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner foreign = ProtosFrontendTestOwner.open()) {

            String identity = "protos/lib/core/Array.protos";
            Path root = first.trustedRoot();

            ProtosCompilerFrontend.PreparedAdmission admissionA =
                    ProtosCompilerFrontend.PreparedAdmission.admit(root);
            ProtosCompilerFrontend.PreparedAdmission admissionB =
                    ProtosCompilerFrontend.PreparedAdmission.admit(root);

            assertNotSame(admissionA, admissionB);

            Path path = admissionA.pathOf(identity);
            String characters = first.trustedText(identity);

            Source sourceA = Source.newBuilder(
                            ProtosLanguage.ID, characters, path.toString())
                    .uri(path.toUri())
                    .mimeType(ProtosLanguage.MIME_TYPE)
                    .build();

            Source sourceB = Source.newBuilder(sourceA).build();

            ProtosPreparedCode a = first.inOwner(() ->
                    admissionA.prepared(
                            identity, sourceA,
                            first.owner().languageForRuntime()));

            ProtosPreparedCode b = second.inOwner(() ->
                    admissionB.prepared(
                            identity, sourceB,
                            second.owner().languageForRuntime()));

            ProtosPreparedCode c = foreign.inOwner(() ->
                    admissionB.prepared(
                            identity, sourceB,
                            foreign.owner().languageForRuntime()));

            assertSame(a, b, "one admitted code identity in the shared language");
            assertNotSame(a, c, "independent languages own independent admissions");

            ProtosPreparedCode.LocalGroups groupsA =
                    first.inOwner(() -> first.owner().preparedCodeGroups(a));

            ProtosPreparedCode.LocalGroups groupsB =
                    second.inOwner(() -> second.owner().preparedCodeGroups(b));

            ProtosPreparedCode.LocalGroups groupsC =
                    foreign.inOwner(() -> foreign.owner().preparedCodeGroups(c));

            assertSame(groupsA, groupsB);
            assertNotSame(groupsA, groupsC);

            assertSame(
                    first.inOwner(() -> groupsA.entryRoot().getCallTarget()),
                    second.inOwner(() -> groupsB.entryRoot().getCallTarget()));

            assertNotSame(
                    first.inOwner(() -> groupsA.entryRoot().getCallTarget()),
                    foreign.inOwner(() -> groupsC.entryRoot().getCallTarget()));
        }
    }

    @Test
    void applicationSyntaxErrorsKeepTheirPrecedence() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            PolyglotException failure = assertThrows(PolyglotException.class,
                    () -> owner.context().eval(source("1 + )", "syntax.protos")));
            assertTrue(failure.isSyntaxError());
            assertFalse(failure.isInternalError());
            assertTrue(owner.isReady(), owner.failure());
        }
    }

    @SuppressWarnings("unchecked")
    private static RootCallTarget preparedTarget(
            ProtosFrontendTestOwner owner, Path path, boolean internal) {
        return owner.inOwner(() -> {
            try {
                Field field = ProtosLanguage.class.getDeclaredField("preparedCodeGroups");
                field.setAccessible(true);
                Map<ProtosPreparedCode, ProtosPreparedCode.LocalGroups> groups =
                        (Map<ProtosPreparedCode, ProtosPreparedCode.LocalGroups>)
                                field.get(owner.owner().languageForRuntime());
                for (var entry : groups.entrySet()) {
                    Source source = entry.getKey().source();
                    if (path.toAbsolutePath().normalize().toUri().equals(source.getURI())
                            && source.isInternal() == internal) {
                        var root = entry.getValue().entryRoot();
                        root.getRootNodes().ensureSourceInformation();
                        assertEquals(source, root.getSourceSection().getSource());
                        return root.getCallTarget();
                    }
                }
                return null;
            } catch (ReflectiveOperationException unavailable) {
                throw new IllegalStateException(unavailable);
            }
        });
    }

    @Test
    void publicLibraryImportsRestorePreparedCodeWithIndependentState() {
        try (Engine engine = Engine.create();
                ProtosFrontendTestOwner first = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner second = ProtosFrontendTestOwner.open(engine)) {

            assertEquals(2L, first.context().eval(source(
                    "Lexer: import(\"std:source/lexer\")\n"
                            + "Lexer.preparedProbe: 41\n"
                            + "Lexer.lex(\"a\").pieces.size()",
                    "first-public-import.protos")).asLong());

            assertFalse(second.context().eval(source(
                    "import(\"std:source/lexer\").hasSlot(\"preparedProbe\")",
                    "second-public-import.protos")).asBoolean());

            assertEquals(2L, second.context().eval(source(
                    "import(\"std:source/lexer\").lex(\"a\").pieces.size()",
                    "second-public-lex.protos")).asLong());

            first.withCompilerEntered(() -> {
                assertFalse(first.moduleEntered(ProtosCompilerFrontend.LEXER)
                        .hasLocalSlot("preparedProbe"));
                return null;
            });

            Path path = first.trustedRoot().resolve("lib/source/lexer/module.protos");

            RootCallTarget publicFirst = preparedTarget(first, path, false);
            RootCallTarget publicSecond = preparedTarget(second, path, false);
            RootCallTarget privateTarget = preparedTarget(first, path, true);

            assertNotNull(publicFirst);
            assertNotNull(publicSecond);
            assertNotNull(privateTarget);
            assertSame(publicFirst, publicSecond);
            assertNotSame(publicFirst, privateTarget);
        }
    }

    @Test
    void identicalSelectedLibraryUsesPreparedCodeButChangedLibraryDoesNot()
            throws IOException {
        Path core = copiedCore();
        Path module = core.getParent().resolve("text/base64url/module.protos");
        Files.createDirectories(module.getParent());

        String characters;
        try (ProtosFrontendTestOwner probe = ProtosFrontendTestOwner.open()) {
            characters = probe.trustedText("protos/lib/text/base64url/module.protos");
        }
        Files.writeString(module, characters, StandardCharsets.UTF_8);

        Map<String, String> options = Map.of("protos.CoreRoot", core.toString());

        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
            assertTrue(owner.context().eval(source(
                    "import(\"std:text/base64url\").hasSlot(\"encode\")",
                    "identical-library.protos")).asBoolean());
            assertNotNull(preparedTarget(owner, module, false));
        }

        Files.writeString(module,
                characters + "\nthis.preparedAdmissionMarker: 41\n",
                StandardCharsets.UTF_8);

        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
            assertEquals(41L, owner.context().eval(source(
                    "import(\"std:text/base64url\").preparedAdmissionMarker",
                    "changed-library.protos")).asLong());
            assertNull(preparedTarget(owner, module, false));
        }
    }

    @Test
    void publicPreparedImportRejectsDamagedPayloadEvenAfterAdmission()
            throws Exception {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            assertEquals(1L, owner.context().eval(
                    source("1", "prepared-admission-owner.protos")).asLong());
            assertTrue(owner.isReady(), owner.failure());
            Path root = owner.trustedRoot();
            String identity = "protos/lib/text/base64url/module.protos";

            var resolver = new ProtosStandardLibraryModuleResolver(root.resolve("lib"));
            var module = resolver.loadSource(
                    ProtosStandardLibraryModuleResolver.moduleKey("text/base64url"));

            owner.inOwner(() -> owner.owner().compileAdmittedSource(module));

            Map<String, byte[]> artifact = packagedArtifact();
            String payload = index(artifact).lines()
                    .filter(line -> line.startsWith("source ")
                            && line.split(" ")[2].equals(identity))
                    .findFirst().orElseThrow().split(" ")[4];

            Field field = ProtosCompilerFrontend.class.getDeclaredField("admission");
            field.setAccessible(true);

            Map<String, byte[]> corrupt = new HashMap<>(artifact);
            byte[] bytes = corrupt.get(payload).clone();
            bytes[bytes.length - 1] ^= 1;
            corrupt.put(payload, bytes);

            Map<String, byte[]> missing = new HashMap<>(artifact);
            missing.remove(payload);

            for (Map<String, byte[]> invalid : List.of(corrupt, missing)) {
                field.set(owner.frontend(),
                        ProtosCompilerFrontend.PreparedAdmission.admit(
                                root, resources(invalid)));

                IllegalStateException failure = assertThrows(
                        IllegalStateException.class,
                        () -> owner.inOwner(
                                () -> owner.owner().compileAdmittedSource(module)));

                String expected = invalid == corrupt
                        ? "prepared bootstrap payload differs from its digest"
                        : "missing prepared bootstrap payload";

                assertTrue(failure.getMessage().contains(expected),
                        failure::getMessage);
            }
        }
    }

    // Selected CoreRoot -------------------------------------------------------------------------

    private Path copiedCore() throws IOException {
        Path packagedCore;
        try (ProtosFrontendTestOwner probe = ProtosFrontendTestOwner.open()) {
            packagedCore = probe.trustedRoot().resolve("lib").resolve("core");
        }
        Path core = temporary.resolve("lib").resolve("core");
        try (Stream<Path> files = Files.walk(packagedCore)) {
            for (Path file : files.toList()) {
                Path target = core.resolve(packagedCore.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
        return core;
    }

    private static Set<String> bootstrapWith(Path core, String program, long expected) {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(Map.of("protos.CoreRoot", core.toString()))) {
            assertEquals(expected, owner.context().eval(source(program, "core-root.protos")).asLong());
            return preparedSources(owner.owner());
        }
    }

    @Test
    void anIdenticalExternalCoreUsesPreparedCodeAndAChangedSourceIsCompiled() throws IOException {
        Path core = copiedCore();
        Set<String> identical = bootstrapWith(core, "1 + 1", 2L);
        assertTrue(identical.contains("lib/core/Array.protos"), identical::toString);
        assertTrue(identical.contains("lib/core/Any.protos"), identical::toString);

        Path any = core.resolve("Any.protos");
        Files.writeString(any, Files.readString(any, StandardCharsets.UTF_8) + "\n// changed\n",
                StandardCharsets.UTF_8);
        Set<String> changed = bootstrapWith(core, "1 + 1", 2L);
        assertFalse(changed.contains("lib/core/Any.protos"), "a changed Core source is compiled ordinarily");
        assertTrue(changed.contains("lib/core/Array.protos"), changed::toString);
    }

    @Test
    void anExternalObjectIsComparedAndNeverExecuted() throws IOException {
        Path core = copiedCore();
        Path object = core.resolve("Object.protos");
        String text = Files.readString(object, StandardCharsets.UTF_8);
        Files.writeString(object, "// layout only\n" + text, StandardCharsets.UTF_8);
        bootstrapWith(core, "1.ifNull(() => 0)", 1L);

        String structural = text.replace("if(this === null) { block() } else { this }",
                "if(this === null) { block() } else { \"structurally-changed\" }");
        assertFalse(structural.equals(text), "the structural fixture changes Object");
        Files.writeString(object, structural, StandardCharsets.UTF_8);
        PolyglotException refused = assertThrows(PolyglotException.class,
                () -> bootstrapWith(core, "1.ifNull(() => 0)", 1L));
        assertTrue(refused.getMessage().contains("incompatible"), refused.getMessage());
    }

    // Admission of the packaged artifact ----------------------------------------------------------

    /** The packaged artifact as a private in-memory fixture, by flat resource name. */
    private static Map<String, byte[]> packagedArtifact() throws IOException {
        Map<String, byte[]> resources = new HashMap<>();
        for (String name : List.of("index", "index.sha256", "graalvm")) {
            resources.put(name, packaged(name));
        }
        for (String line : new String(resources.get("index"), StandardCharsets.UTF_8).split("\n")) {
            String[] fields = line.split(" ");
            if (fields[0].equals("source")) {
                resources.put(fields[4], packaged(fields[4]));
            } else if (fields[0].equals("object-projection")) {
                resources.put(fields[3], packaged(fields[3]));
            }
        }
        return resources;
    }

    private static byte[] packaged(String name) throws IOException {
        try (InputStream in = ProtosCompilerFrontend.class.getResourceAsStream(RESOURCES + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static Function<String, byte[]> resources(Map<String, byte[]> artifact) {
        return name -> artifact.get(name) == null ? null : artifact.get(name).clone();
    }

    /** {@code artifact} with its index replaced by {@code index} and a matching digest. */
    private static Map<String, byte[]> withIndex(Map<String, byte[]> artifact, String index) {
        Map<String, byte[]> changed = new HashMap<>(artifact);
        byte[] bytes = index.getBytes(StandardCharsets.UTF_8);
        changed.put("index", bytes);
        changed.put("index.sha256", (ProtosCompilerFrontend.sha256(bytes) + "\n").getBytes(StandardCharsets.UTF_8));
        return changed;
    }

    private static String index(Map<String, byte[]> artifact) {
        return new String(artifact.get("index"), StandardCharsets.UTF_8);
    }

    private static Path trustedRoot() {
        try (ProtosFrontendTestOwner probe = ProtosFrontendTestOwner.open()) {
            return probe.trustedRoot();
        }
    }

    private static void refused(Path root, Map<String, byte[]> artifact, String reason) {
        assertThrows(IllegalStateException.class,
                () -> ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(artifact)), reason);
    }

    @Test
    void thePackagedArtifactIsAdmitted() throws IOException {
        ProtosCompilerFrontend.PreparedAdmission admitted =
                ProtosCompilerFrontend.PreparedAdmission.admit(trustedRoot());
        assertTrue(admitted.contains(ProtosCompilerFrontend.STANDARD_OBJECT));
        assertEquals("protos-prepared-bootstrap 1\n", index(packagedArtifact()).lines().findFirst()
                .map(line -> line + "\n").orElseThrow());
    }

    @Test
    void aChangedOrIncompleteIndexIsRefused() throws IOException {
        Path root = trustedRoot();
        Map<String, byte[]> artifact = packagedArtifact();
        String index = index(artifact);
        List<String> lines = index.lines().toList();

        Map<String, byte[]> undigested = new HashMap<>(artifact);
        undigested.put("index", (index + "end\n").getBytes(StandardCharsets.UTF_8));
        refused(root, undigested, "an index that differs from its packaged digest");

        refused(root, withIndex(artifact, index.replace("protos-prepared-bootstrap 1", "protos-prepared-bootstrap 2")),
                "an unknown contract");
        Map<String, byte[]> version = new HashMap<>(artifact);
        version.put("graalvm", "0.0.0\n".getBytes(StandardCharsets.UTF_8));
        refused(root, version, "another GraalVM version");
        refused(root, withIndex(artifact, index.replace(lines.get(2), "manifest " + "0".repeat(64))),
                "another manifest");
        refused(root, withIndex(artifact, index.replace("end\n", "unknown entry\nend\n")), "an unknown entry");
        refused(root, withIndex(artifact, index.replace("end\n", "")), "no exact end");
        refused(root, withIndex(artifact, index + "end\n"), "text after the end");
        refused(root, withIndex(artifact, index.substring(0, index.length() - 1)), "an unterminated index");

        String firstSource = lines.get(3);
        String secondSource = lines.get(4);
        refused(root, withIndex(artifact, index.replace(firstSource + "\n", "")), "a missing source");
        refused(root, withIndex(artifact, index.replace(firstSource + "\n" + secondSource,
                secondSource + "\n" + firstSource)), "another order");
        String[] fields = secondSource.split(" ");
        refused(root, withIndex(artifact, index.replace(secondSource,
                String.join(" ", fields[0], fields[1], fields[2], fields[3], firstSource.split(" ")[4], fields[5]))),
                "a duplicate payload");
        refused(root, withIndex(artifact, index.replace(secondSource,
                String.join(" ", fields[0], fields[1], fields[2], fields[3], "../" + fields[4], fields[5]))),
                "a payload name that is not flat");
        refused(root, withIndex(artifact, index.replace(secondSource,
                String.join(" ", fields[0], fields[1], fields[2], fields[3].toUpperCase(), fields[4], fields[5]))),
                "a malformed digest");
        refused(root, withIndex(artifact, index.replace(secondSource,
                String.join(" ", fields[0], "01", fields[2], fields[3], fields[4], fields[5]))),
                "a malformed ordinal");
    }

    @Test
    void invalidOrIncompleteObjectProjectionsAreRefused() throws IOException {
        Path root = trustedRoot();
        Map<String, byte[]> artifact = packagedArtifact();
        String index = index(artifact);
        List<String> projections = index.lines().filter(line -> line.startsWith("object-projection ")).toList();
        assertEquals(7, projections.size());
        String first = projections.get(0);
        String second = projections.get(1);
        refused(root, withIndex(artifact, index.replace(first + "\n", "")), "an incomplete Object");
        refused(root, withIndex(artifact, index.replace(first, first.replaceFirst("^object-projection 0 ",
                "object-projection 1 "))), "a projection outside the initial group");
        String[] fields = second.split(" ");
        refused(root, withIndex(artifact, index.replace(second,
                String.join(" ", fields[0], fields[1], first.split(" ")[2], fields[3], fields[4]))),
                "a duplicate projection member");
        refused(root, withIndex(artifact, index.replace(second,
                String.join(" ", fields[0], fields[1], fields[2], first.split(" ")[3], fields[4]))),
                "a duplicate projection payload");
        String object = index.lines()
                .filter(line -> line.startsWith("source ") && line.split(" ")[2].equals(ProtosCompilerFrontend.STANDARD_OBJECT))
                .findFirst().orElseThrow();
        refused(root, withIndex(artifact, index.replace(object + "\n", "")), "no standard Object");
    }

    @Test
    void changedMissingOrForeignPayloadsFailWithoutAlternative() throws IOException {
        Path root = trustedRoot();
        Map<String, byte[]> artifact = packagedArtifact();
        String identity = "protos/lib/core/Array.protos";
        String payload = index(artifact).lines()
                .filter(line -> line.startsWith("source ") && line.split(" ")[2].equals(identity))
                .findFirst().orElseThrow().split(" ")[4];
        ProtosCompilerFrontend.PreparedAdmission admitted =
                ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(artifact));
        String characters = new String(admitted.exactBytes(identity), StandardCharsets.UTF_8);
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, identity).build();
        assertNotNull(admitted.prepared(identity, source), "the intact payload is admitted");

        Source other = Source.newBuilder(ProtosLanguage.ID, characters + "\n", identity).build();
        assertThrows(IllegalStateException.class, () -> admitted.prepared(identity, other), "another Source");

        Map<String, byte[]> changed = new HashMap<>(artifact);
        byte[] bytes = changed.get(payload).clone();
        bytes[bytes.length - 1] ^= 1;
        changed.put(payload, bytes);
        ProtosCompilerFrontend.PreparedAdmission corrupt =
                ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(changed));
        assertThrows(IllegalStateException.class, () -> corrupt.prepared(identity, source), "a changed payload");

        Map<String, byte[]> missing = new HashMap<>(artifact);
        missing.remove(payload);
        ProtosCompilerFrontend.PreparedAdmission absent =
                ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(missing));
        assertThrows(IllegalStateException.class, () -> absent.prepared(identity, source), "a missing payload");

        String objectPayload = index(artifact).lines()
                .filter(line -> line.startsWith("object-projection "))
                .findFirst().orElseThrow().split(" ")[3];
        Map<String, byte[]> noProjection = new HashMap<>(artifact);
        noProjection.remove(objectPayload);
        ProtosCompilerFrontend.PreparedAdmission incomplete =
                ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(noProjection));
        String object = new String(incomplete.exactBytes(ProtosCompilerFrontend.STANDARD_OBJECT), StandardCharsets.UTF_8);
        Source objectSource = Source.newBuilder(ProtosLanguage.ID, object, "Object.protos").build();
        assertThrows(IllegalStateException.class, () -> incomplete.preparedObject(objectSource),
                "an incomplete Object artifact");
    }

    @Test
    void trustedFilesEscapingTheTrustedRootAreRefused() throws IOException {
        Map<String, byte[]> artifact = packagedArtifact();
        Path root = temporary.resolve("root");
        Path trusted = trustedRoot();
        String manifest = Files.readString(trusted.resolve(ProtosCompilerFrontend.MANIFEST), StandardCharsets.UTF_8);
        for (String identity : manifest.lines().collect(Collectors.toList())) {
            Path target = root.resolve(identity.substring(ProtosCompilerFrontend.IDENTITY_PREFIX.length()));
            Files.createDirectories(target.getParent());
            Files.copy(trusted.resolve(identity.substring(ProtosCompilerFrontend.IDENTITY_PREFIX.length())), target);
        }
        Files.createDirectories(root.resolve(ProtosCompilerFrontend.MANIFEST).getParent());
        Files.writeString(root.resolve(ProtosCompilerFrontend.MANIFEST), manifest, StandardCharsets.UTF_8);
        ProtosCompilerFrontend.PreparedAdmission admitted =
                ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(artifact));
        assertNull(admitted.trustedIdentity(temporary.resolve("elsewhere.protos")));

        Path outside = temporary.resolve("outside");
        Files.createDirectories(outside);
        Path array = root.resolve("lib/core/Array.protos");
        Files.move(array, outside.resolve("Array.protos"));
        Files.createSymbolicLink(array, outside.resolve("Array.protos"));
        assertNull(admitted.trustedIdentity(array), "a symbolic link escaping the root");
        assertThrows(IllegalStateException.class, () -> admitted.exactBytes("protos/lib/core/Array.protos"));
        refused(root, artifact, "an inventory source outside the trusted root");
    }
}
