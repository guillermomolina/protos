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

package com.guillermomolina.protos.documentation;

import com.guillermomolina.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.documentation.ProtosDocumentationModel.StandardModuleIdentity;
import com.guillermomolina.protos.documentation.ProtosDocumentationModel.Symbol;
import com.guillermomolina.protos.lexer.LineCommentOccurrence;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProtosStandardLibraryDocumentationExtractorTest {
    private static final String REVISION =
            "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path temp;

    @Test
    void lineCommentObservationIsOptInAndTokenStable() {
        String source = "value: 1 // ordinary\n//! module docs\n";
        List<TokenOccurrence> ordinary = ProtosTestFrontend.tokenOccurrences(source);

        var tooling = ProtosTestFrontend.tooling(source);
        List<LineCommentOccurrence> comments = ProtosSourceDocumentation.lineComments(source, tooling);
        List<TokenOccurrence> observed = tooling.tokens();

        assertEquals(ordinary, observed);
        assertEquals(2, comments.size());
        assertEquals(" ordinary", comments.get(0).text());
        assertEquals("! module docs", comments.get(1).text());
        assertEquals(source.indexOf("// ordinary"), comments.get(0).span().startOffset());
    }

    @Test
    void extractsOnlyImportableStandardLibrarySurfaceWithCoverage() throws Exception {
        writeModule(
                "collections/set",
                """
                // legal preamble
                //! Set utilities.
                //!
                //! Canonical module documentation.
                /// Creates a set containing `elements`.
                this.call: (...elements) => {
                    elements
                }
                this.helper: 1
                """);
        writeCore(
                "Object",
                """
                ignored: 1
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(1, extraction.artifact().modules().size());
        assertEquals(2, extraction.artifact().symbols().size());
        assertEquals(
                "std:collections/set",
                ((StandardModuleIdentity) extraction.artifact().modules().get(0).identity()).name());
        assertEquals(
                "Set utilities.\n\nCanonical module documentation.",
                extraction.artifact().modules().get(0).documentation());

        Symbol call = symbol(extraction, "call");
        assertEquals("Creates a set containing `elements`.", call.documentation());
        assertNotNull(call.callable());
        assertEquals(List.of(), call.callable().parameters());
        assertEquals("elements", call.callable().restParameter());
        assertEquals(6, call.source().range().startLine());
        assertEquals(1, call.source().range().startColumn());

        Symbol helper = symbol(extraction, "helper");
        assertNull(helper.documentation());
        assertNull(helper.callable());

        ProtosStandardLibraryDocumentationExtractor.Coverage coverage =
                extraction.coverage();
        assertEquals(1, coverage.moduleCount());
        assertEquals(1, coverage.documentedModuleCount());
        assertEquals(List.of(), coverage.missingModuleDocumentation());
        assertEquals(2, coverage.symbolCount());
        assertEquals(1, coverage.documentedSymbolCount());
        assertEquals(
                List.of("std:collections/set::helper"),
                coverage.missingSymbolDocumentation());

        byte[] first = ProtosDocumentationJson.serialize(extraction.artifact());
        byte[] second = ProtosDocumentationJson.serialize(
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION).artifact());
        assertArrayEquals(first, second);
        String json = new String(first, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"name\":\"std:collections/set\""));
        assertTrue(json.contains("\"documentation\":null"));
        assertFalse(json.contains("std:core"));
    }

    @Test
    void directlyRemovedPrivateModuleSlotIsNotPublished() throws Exception {
        writeModule(
                "collections/private",
                """
                //! Private helper fixture.
                _helper: 1
                /// Published Closure using the captured helper.
                this.published: () => { _helper }
                context.removeSlot("_helper")
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(1, extraction.artifact().symbols().size());
        assertEquals("published",
                extraction.artifact().symbols().get(0).identity().slotName());
        assertEquals(List.of(), extraction.coverage().missingSymbolDocumentation());
    }

    @Test
    void internalDirectorySegmentModulesAreNotDocumented() throws Exception {
        writeModule(
                "http/public",
                """
                //! Public module fixture.
                /// Public member.
                this.visible: 1
                """);
        writeModule(
                "http/internal/hidden",
                """
                //! Internal module fixture.
                /// Internal member.
                this.hidden: 1
                """);
        writeModule(
                "http/internal_tools/named",
                """
                //! Directory name merely containing the word.
                /// Named member.
                this.named: 1
                """);
        writeModule(
                "http/internal_helpers",
                """
                //! Module name merely containing the word.
                /// Helper member.
                this.helper: 1
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        List<String> sources =
                extraction.artifact().modules().stream()
                        .map(module -> module.source().path())
                        .toList();
        assertEquals(
                List.of(
                        "protos/lib/http/internal_helpers/module.protos",
                        "protos/lib/http/internal_tools/named/module.protos",
                        "protos/lib/http/public/module.protos"),
                sources.stream().sorted().toList());
        assertTrue(
                extraction.artifact().symbols().stream()
                        .noneMatch(symbol -> symbol.identity().slotName().equals("hidden")));
        assertEquals(List.of(), extraction.coverage().missingModuleDocumentation());
    }

    @Test
    void nestedRemovalDoesNotHideTopLevelSlot() throws Exception {
        writeModule(
                "collections/nested_removal",
                """
                //! Nested removal fixture.
                /// Documented helper.
                this.helper: 1
                /// Deferred removal, not executed at module initialization.
                this.deferred: () => { this.removeSlot("helper") }
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(2, extraction.artifact().symbols().size());
        assertEquals(List.of(), extraction.coverage().missingSymbolDocumentation());
    }

    @Test
    void recreationAfterDirectRemovalIsPublished() throws Exception {
        writeModule(
                "collections/recreated",
                """
                //! Recreated binding fixture.
                this.helper: 1
                this.removeSlot("helper")
                /// The final public binding.
                this.helper: 2
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(1, extraction.artifact().symbols().size());
        assertEquals("helper",
                extraction.artifact().symbols().get(0).identity().slotName());
        assertEquals("The final public binding.",
                extraction.artifact().symbols().get(0).documentation());
        assertEquals(List.of(), extraction.coverage().missingSymbolDocumentation());
    }

    @Test
    void groupedTopLevelSlotCanReceiveDocumentation() throws Exception {
        writeModule(
                "collections/grouped",
                """
                /// Calls with `value`.
                (this.call: (value) => value)
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        Symbol call = symbol(extraction, "call");
        assertEquals("Calls with `value`.", call.documentation());
        assertEquals(List.of("value"), call.callable().parameters());
        assertNull(call.callable().restParameter());
        assertEquals(2, call.source().range().startLine());
        assertEquals(1, call.source().range().startColumn());
    }

    @Test
    void blankLineBreaksSymbolDocumentationAssociation() throws Exception {
        writeModule(
                "collections/blank",
                """
                /// Documentation.

                this.call: 1
                """);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));

        assertTrue(error.getMessage().contains(
                "`///` must immediately precede a documentable named slot creation"));
    }

    @Test
    void ordinaryCommentBreaksSymbolDocumentationAssociation() throws Exception {
        writeModule(
                "collections/ordinary",
                """
                /// Documentation.
                // implementation note
                this.call: 1
                """);

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));
    }

    @Test
    void nestedDocumentationIsValidButNotPublishedAsTopLevelSymbol() throws Exception {
        writeModule(
                "collections/nested",
                """
                this.holder: {
                    /// Nested documentation.
                    nested: 1
                }
                this.next: 1
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(2, extraction.artifact().symbols().size());
        assertTrue(extraction.artifact().symbols().stream()
                .anyMatch(symbol -> symbol.identity().slotName().equals("holder")));
        assertTrue(extraction.artifact().symbols().stream()
                .anyMatch(symbol -> symbol.identity().slotName().equals("next")));
        assertFalse(extraction.artifact().symbols().stream()
                .anyMatch(symbol -> symbol.identity().slotName().equals("nested")));
    }

    @Test
    void standardMemberDeclarationsPublishSymbolsWithoutSlots() throws Exception {
        writeModule(
                "collections/pair",
                """
                //! Pair compatibility module.

                //% @standard-member Left | The left prototype.
                  //% @standard-member Right |   The right prototype.
                """);
        writeModule(
                "collections/plain",
                """
                //! Plain module.
                /// A value.
                this.value: 1
                """);

        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION);

        assertEquals(2, extraction.artifact().modules().size());
        assertEquals(1, extraction.artifact().modules().stream()
                .filter(module -> ((StandardModuleIdentity) module.identity()).name()
                        .equals("std:collections/pair"))
                .count());
        List<Symbol> pair = extraction.artifact().symbols().stream()
                .filter(symbol -> ((StandardModuleIdentity) symbol.identity().module()).name()
                        .equals("std:collections/pair"))
                .toList();
        assertEquals(2, pair.size());
        assertEquals("Left", pair.get(0).identity().slotName());
        assertEquals("Right", pair.get(1).identity().slotName());

        Symbol left = pair.get(0);
        assertEquals("The left prototype.", left.documentation());
        assertNull(left.callable());
        assertEquals("protos/lib/collections/pair/module.protos", left.source().path());
        assertEquals(3, left.source().range().startLine());
        assertEquals(1, left.source().range().startColumn());
        assertEquals(3, left.source().range().endLine());

        Symbol right = pair.get(1);
        assertEquals("The right prototype.", right.documentation());
        assertNull(right.callable());
        assertEquals(4, right.source().range().startLine());
        assertEquals(3, right.source().range().startColumn());

        Symbol value = symbol(extraction, "value");
        assertEquals("A value.", value.documentation());
        assertEquals(3, extraction.artifact().symbols().size());

        ProtosStandardLibraryDocumentationExtractor.Coverage coverage = extraction.coverage();
        assertEquals(3, coverage.symbolCount());
        assertEquals(3, coverage.documentedSymbolCount());
        assertEquals(List.of(), coverage.missingSymbolDocumentation());

        byte[] first = ProtosDocumentationJson.serialize(extraction.artifact());
        byte[] second = ProtosDocumentationJson.serialize(
                ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION).artifact());
        assertArrayEquals(first, second);
    }

    @Test
    void malformedStandardMemberDeclarationsAreRejected() throws Exception {
        assertStandardMemberRejected(
                "//% @standard-member Left | One.\n//% @standard-member Left | Two.\n",
                "duplicate `//% @standard-member` declaration");
        assertStandardMemberRejected(
                "//% @standard-member Left\n",
                "requires `NAME | DOCUMENTATION`");
        assertStandardMemberRejected(
                "//% @standard-member  | Nameless.\n",
                "name is not a slot identifier");
        assertStandardMemberRejected(
                "//% @standard-member 1x | Bad name.\n",
                "name is not a slot identifier");
        assertStandardMemberRejected(
                "//% @standard-member Left |   \n",
                "documentation is empty");
        assertStandardMemberRejected(
                "//% @standard-members Left | Typo.\n",
                "malformed `//% @standard-member` declaration");
        assertStandardMemberRejected(
                "value: 1 //% @standard-member Left | Inline.\n",
                "must begin its line");
        assertStandardMemberRejected(
                "//% @standard-member value | Collides.\nthis.value: 1\n",
                "collides with a module slot");
    }

    private void assertStandardMemberRejected(String source, String message) throws IOException {
        writeModule("collections/bad", source);
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));
        assertTrue(error.getMessage().contains(message), error.getMessage());
    }

    @Test
    void inlineDocumentationMarkerIsRejected() throws Exception {
        writeModule(
                "collections/inline",
                """
                this.first: 1 /// not a documentation line
                this.next: 1
                """);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));

        assertTrue(error.getMessage().contains(
                "documentation markers must begin a documentation line"));
    }

    @Test
    void moduleDocumentationAfterFirstConstructIsRejected() throws Exception {
        writeModule(
                "collections/late_module",
                """
                this.call: 1
                //! Too late.
                """);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));

        assertTrue(error.getMessage().contains(
                "`//!` is only valid in the module preamble"));
    }

    @Test
    void moreThanOneModuleDocumentationBlockIsRejected() throws Exception {
        writeModule(
                "collections/two_modules",
                """
                //! First.
                // ordinary separator
                //! Second.
                this.call: 1
                """);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));

        assertTrue(error.getMessage().contains(
                "at most one `//!` module block is permitted"));
    }

    @Test
    void ambiguousCaseFoldSiblingSpellingIsRejected() throws Exception {
        writeModule("collections/set", "call: 1\n");
        writeModule("Collections/other", "call: 1\n");

        IOException error = assertThrows(
                IOException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, REVISION));

        assertTrue(error.getMessage().contains(
                "ambiguous Standard Library path spelling"));
    }

    @Test
    void invalidOrAbbreviatedRevisionIsRejectedBeforeExtraction() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ProtosStandardLibraryDocumentationExtractor.extract(temp, "abc"));

        assertTrue(error.getMessage().contains("full Git object id"));
    }

    @Test
    void currentRepositoryStandardLibraryIsExtractableWithoutCoreIdentity() throws Exception {
        ProtosStandardLibraryDocumentationExtractor.Extraction extraction =
                ProtosStandardLibraryDocumentationExtractor.extract(
                        Path.of("."),
                        "0000000000000000000000000000000000000000");

        assertTrue(extraction.artifact().modules().size() > 0);
        assertTrue(extraction.artifact().symbols().size() > 0);
        assertEquals(
                extraction.artifact().modules().size(),
                extraction.coverage().moduleCount());
        assertEquals(
                extraction.artifact().symbols().size(),
                extraction.coverage().symbolCount());

        extraction.artifact().modules().forEach(module -> {
            String identity = module.identity().toString();
            assertFalse(identity.contains("std:core"));
            assertTrue(module.source().path().startsWith("protos/lib/"));
        });
        extraction.artifact().symbols().forEach(symbol ->
                assertTrue(symbol.source().path().startsWith("protos/lib/")));

        ProtosStandardLibraryDocumentationExtractor.Coverage coverage =
                extraction.coverage();
        assertEquals(List.of(), coverage.missingModuleDocumentation());
        assertEquals(List.of(), coverage.missingSymbolDocumentation());
        assertEquals(coverage.moduleCount(), coverage.documentedModuleCount());
        assertEquals(coverage.symbolCount(), coverage.documentedSymbolCount());
    }

    private Symbol symbol(
            ProtosStandardLibraryDocumentationExtractor.Extraction extraction,
            String name) {
        return extraction.artifact().symbols().stream()
                .filter(symbol -> symbol.identity().slotName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private void writeModule(String logicalName, String source) throws IOException {
        Path file = temp.resolve("protos/lib").resolve(logicalName).resolve("module.protos");
        Files.createDirectories(file.getParent());
        Files.writeString(file, source, StandardCharsets.UTF_8);
    }

    private void writeCore(String name, String source) throws IOException {
        Path file = temp.resolve("protos/lib/core").resolve(name + ".protos");
        Files.createDirectories(file.getParent());
        Files.writeString(file, source, StandardCharsets.UTF_8);
    }
}
