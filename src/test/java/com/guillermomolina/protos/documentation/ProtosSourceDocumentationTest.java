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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.guillermomolina.protos.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProtosSourceDocumentationTest {
    @Test
    void identifiesNamedSlotCreationOwnersInSourceOrder() {
        String source = """
                top: 1
                container: () => {
                    nested: 2
                }
                target.member: 3
                """;

        ProtosSourceDocumentation.SourceOwners owners =
                ProtosSourceDocumentation.owners(source);

        assertEquals(0, owners.sourceUnitSpan().startOffset());
        assertEquals(source.length(), owners.sourceUnitSpan().endOffset());

        assertEquals(
                List.of("top", "container", "nested", "member"),
                owners.slots().stream()
                        .map(ProtosSourceDocumentation.SlotOwner::name)
                        .toList());
    }

    @Test
    void parametersAndAssignmentsAreNotIndependentOwners() {
        String source = """
                call: (value) => value
                existing = value
                """;

        ProtosSourceDocumentation.SourceOwners owners =
                ProtosSourceDocumentation.owners(source);

        assertEquals(
                List.of("call"),
                owners.slots().stream()
                        .map(ProtosSourceDocumentation.SlotOwner::name)
                        .toList());
    }

    @Test
    void sameNamedCreationsRemainDistinctOccurrences() {
        String source = """
                value: 1
                holder: () => {
                    value: 2
                }
                """;

        List<ProtosSourceDocumentation.SlotOwner> values =
                ProtosSourceDocumentation.owners(source).slots().stream()
                        .filter(owner -> owner.name().equals("value"))
                        .toList();

        assertEquals(2, values.size());
        assertEquals(source.indexOf("value: 1"), values.get(0).span().startOffset());
        assertEquals(source.indexOf("value: 2"), values.get(1).span().startOffset());
    }
    @Test
    void extractsContiguousModuleDocumentationFromPreamble() {
        String source = """
                // ordinary preamble comment

                //! Module documentation.
                //! Second line.
                value: 1
                """;

        assertEquals(
                "Module documentation.\nSecond line.",
                ProtosSourceDocumentation.moduleDocumentation(source));
    }

    @Test
    void interpreterLineIsNeverDocumentation() {
        for (String line : List.of("#!/usr/bin/env protos\n", "#!! text\n")) {
            assertNull(ProtosSourceDocumentation.moduleDocumentation(line + "value: 1\n"));
            assertEquals(
                    List.of(),
                    ProtosSourceDocumentation.slotDocumentation(line + "value: 1\n"));
            assertEquals(
                    "Module documentation.",
                    ProtosSourceDocumentation.moduleDocumentation(
                            line + "//! Module documentation.\nvalue: 1\n"));
        }
    }

    @Test
    void returnsNullWhenModuleDocumentationIsAbsent() {
        assertNull(ProtosSourceDocumentation.moduleDocumentation("value: 1\n"));
    }

    @Test
    void rejectsModuleDocumentationAfterFirstConstruct() {
        String source = """
                value: 1
                //! Too late.
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.moduleDocumentation(source));
    }

    @Test
    void rejectsMultipleModuleDocumentationBlocks() {
        String source = """
                //! First block.

                //! Second block.
                value: 1
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.moduleDocumentation(source));
    }

    @Test
    void rejectsInlineModuleDocumentationMarker() {
        String source = """
                value: 1 //! Not line-leading.
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.moduleDocumentation(source));
    }

    @Test
    void associatesSlotDocumentationWithExactOwnersInSourceOrder() {
        String source = """
                /// Top documentation.
                top: 1
                container: () => {
                    /// Nested documentation.
                    nested: 2
                }
                /// Member documentation.
                target.member: 3
                """;

        List<ProtosSourceDocumentation.SlotDocumentation> documentation =
                ProtosSourceDocumentation.slotDocumentation(source);

        assertEquals(
                List.of("top", "nested", "member"),
                documentation.stream()
                        .map(entry -> entry.owner().name())
                        .toList());
        assertEquals(
                List.of(
                        "Top documentation.",
                        "Nested documentation.",
                        "Member documentation."),
                documentation.stream()
                        .map(ProtosSourceDocumentation.SlotDocumentation::documentation)
                        .toList());
    }

    @Test
    void treatsGroupingAsTransparentForSlotDocumentation() {
        String source = """
                /// Calls with `value`.
                (call: (value) => value)
                """;

        List<ProtosSourceDocumentation.SlotDocumentation> documentation =
                ProtosSourceDocumentation.slotDocumentation(source);

        assertEquals(1, documentation.size());
        assertEquals("call", documentation.get(0).owner().name());
        assertEquals("Calls with `value`.", documentation.get(0).documentation());
    }

    @Test
    void preservesDistinctSameNamedDocumentedOccurrences() {
        String source = """
                /// First value.
                value: 1
                holder: () => {
                    /// Second value.
                    value: 2
                }
                """;

        List<ProtosSourceDocumentation.SlotDocumentation> values =
                ProtosSourceDocumentation.slotDocumentation(source).stream()
                        .filter(entry -> entry.owner().name().equals("value"))
                        .toList();

        assertEquals(2, values.size());
        assertEquals(
                source.indexOf("value: 1"),
                values.get(0).owner().span().startOffset());
        assertEquals(
                source.indexOf("value: 2"),
                values.get(1).owner().span().startOffset());
    }

    @Test
    void rejectsBlankLineBetweenSlotDocumentationAndOwner() {
        String source = """
                /// Documentation.

                value: 1
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.slotDocumentation(source));
    }

    @Test
    void rejectsOrdinaryCommentBetweenSlotDocumentationAndOwner() {
        String source = """
                /// Documentation.
                // ordinary comment
                value: 1
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.slotDocumentation(source));
    }

    @Test
    void rejectsSlotDocumentationBeforeNonOwner() {
        String source = """
                /// Not an owner.
                existing = 1
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.slotDocumentation(source));
    }

    @Test
    void rejectsSlotDocumentationThatWouldJumpScope() {
        String source = """
                holder: () => {
                    /// No owner in this scope.
                }
                next: 1
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.slotDocumentation(source));
    }

    @Test
    void rejectsInlineSlotDocumentationMarker() {
        String source = """
                value: 1 /// Not line-leading.
                """;

        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosSourceDocumentation.slotDocumentation(source));
    }

}
