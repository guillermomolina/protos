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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.text.BreakIterator;
import com.ibm.icu.util.VersionInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Official Unicode 17 corpus and supplemental ICU differential evidence for production graphemes. */
final class ProtosTerminalUnicodeConformanceTest {
    /** Representative scalars of every Grapheme_Cluster_Break, InCB and ExtPict class. */
    private static final int[] POOL = {
        'a', 'Z', '0', ' ', 0x0D, 0x0A, 0x01, 0x7F, 0x85, 0x2028, 0xAD, 0xFEFF,
        0x0300, 0x0301, 0x0308, 0x20DD, 0x200C, 0x200D, 0xFE0F, 0xFE00, 0x1F3FB,
        0x0903, 0x093E, 0x0E33, 0x0600, 0x0605, 0x110BD,
        0x1100, 0x115F, 0x1161, 0x11A7, 0x11A8, 0x11FF, 0xAC00, 0xAC01, 0xD7A3,
        0x0915, 0x0937, 0x094D, 0x093C, 0x0995, 0x09CD, 0x0A95, 0x0ACD,
        0x1F468, 0x1F469, 0x1F466, 0x2764, 0x00A9, 0x1F600, 0x1F3F3,
        0x1F1E6, 0x1F1FA, 0x1F1F8, 0x1F1E9,
        0x4E2D, 0x20000, 0x10437, 0x1D11E, 0x00E9, 0xFF21,
    };

    private static final int[][] FIXED = {
        {},
        {0x0D, 0x0A},
        {0x0A, 0x0D},
        {0x0D, 0x0A, 0x0D, 0x0A, 'a'},
        {'a', 0x01, 0x0301},
        {'e', 0x0301, 0x0302, 0x0303, 0x0304},
        {0x0301, 'a'},
        {0x1100, 0x1161, 0x11A8},
        {0x1100, 0xAC00, 0x11A8},
        {0xAC01, 0x11A8, 0x1100},
        {0x11A8, 0x1100, 0x1161},
        {0x0915, 0x093E, 0x0903},
        {0x0600, 'a', 0x0600, 0x0A},
        {0x0915, 0x094D, 0x0937},
        {0x0915, 0x093C, 0x094D, 0x0937},
        {0x0915, 0x094D, 0x200D, 0x0937},
        {0x0995, 0x09CD, 0x0995, 0x09CD, 0x0995},
        {'a', 0x094D, 0x0937},
        {0x1F468, 0x200D, 0x1F469, 0x200D, 0x1F466},
        {0x1F468, 0x1F3FB, 0x200D, 0x1F469},
        {0x2764, 0xFE0F, 0x200D, 0x1F600},
        {'a', 0x200D, 0x1F469},
        {0x1F3F3, 0xFE0F, 0x200D, 0x1F468, 0x200D},
        {0x1F1FA},
        {0x1F1FA, 0x1F1F8},
        {0x1F1FA, 0x1F1F8, 0x1F1E9},
        {0x1F1FA, 0x1F1F8, 0x1F1E9, 0x1F1E6},
        {'a', 0x1F1FA, 0x1F1F8, 0x1F1E9, 0x0301},
        {0x20000, 0x0301, 0x10437, 0x1D11E},
        {0x4E2D, 0x6587, 0xFF21, 0x00E9, 'e', 0x0301},
    };

    @Test
    void segmentationAgreesWithIcuGraphemeBoundaries() throws Exception {
        assertEquals(VersionInfo.getInstance(17, 0, 0, 0), UCharacter.getUnicodeVersion());
        List<int[]> corpus = new ArrayList<>(List.of(FIXED));
        Random random = new Random(0x7E5_2026L);
        for (int index = 0; index < 600; index++) {
            int[] sequence = new int[1 + random.nextInt(8)];
            for (int position = 0; position < sequence.length; position++) {
                sequence[position] = POOL[random.nextInt(POOL.length)];
            }
            corpus.add(sequence);
        }
        // Every ordered pair of pool scalars, so each pairwise rule is decided at least once.
        for (int left : POOL) {
            for (int right : POOL) {
                corpus.add(new int[] {left, right});
            }
        }

        StringBuilder program = verifier();
        for (int index = 0; index < corpus.size(); index++) {
            int[] sequence = corpus.get(index);
            program.append("verify(").append(index).append(", ")
                    .append(string(sequence)).append(", ")
                    .append(array(expected(sequence))).append(", ").append(description(index, sequence)).append(")\n");
        }
        execute(program.toString());
    }

    @Test
    void officialUnicode17GraphemeBreakCorpus() throws Exception {
        StringBuilder program = verifier();
        for (OfficialCase official : officialCases()) {
            program.append("verify(").append(official.line()).append(", ")
                    .append(string(official.scalars())).append(", ")
                    .append(array(official.bounds()))
                    .append(", ").append(description(official.line(), official.scalars())).append(")\n");
        }
        execute(program.toString());
    }

    /**
     * Every official case built through incremental Editor revisions, appending
     * and prepending one scalar per revision; each scalar offset is selectable
     * exactly when it is an official boundary.
     */
    @Test
    void officialUnicode17CorpusThroughIncrementalEditorRevisions() throws Exception {
        StringBuilder program = new StringBuilder("""
                Editor: import("std:ui/editor").Editor
                Arrays: import("std:collections/array")
                Mismatch: Error {}
                // Selection probes change no content and record no history.
                accepts: (editor, offset) => {
                    result: true
                    Error.handle(() => { editor.select(offset, offset) }, (error) => {
                        result = false
                        null
                    })
                    result
                }
                fail: (line, description, phase, text) => {
                    Mismatch { message: description + " " + phase; corpusLine: line; sequence: text }.signal()
                }
                check: (editor, text, expected, revision, line, description, phase) => {
                    same: (editor.text() == text) && (editor.revision() == revision)
                    rank: 0
                    offset: 0
                    while(same && (offset <= text.size())) {
                        boundary: (rank < expected.size()) && (expected[rank] == offset)
                        if(boundary) { rank = rank + 1 }
                        same = accepts(editor, offset) == boundary
                        offset = offset + 1
                    }
                    if(!same || (rank != expected.size())) { fail(line, description, phase, text) }
                    null
                }
                join: (pieces, from, to) => "".concat(...Arrays.slice(pieces, from, to))
                // expectedAt(k) is the independent boundary vector of the k-scalar
                // intermediate document; k == 0 is the empty document.
                direction: (line, pieces, official, partial, description, phase, append) => {
                    size: pieces.size()
                    textAt: (k) => {
                        result: join(pieces, 0, k)
                        if(!append) { result = join(pieces, size - k, size) }
                        result
                    }
                    expectedAt: (k) => {
                        result: Array(0)
                        if(k > 0) { result = partial[k - 1] }
                        if(k == size) { result = official }
                        result
                    }
                    editor: Editor()
                    check(editor, "", expectedAt(0), 0, line, description, phase + " initial")
                    k: 0
                    while(k < size) {
                        if(append) {
                            end: editor.text().size()
                            editor.select(end, end)
                            editor.replaceSelection(pieces[k])
                        } else {
                            editor.select(0, 0)
                            editor.replaceSelection(pieces[size - 1 - k])
                        }
                        k = k + 1
                        check(editor, textAt(k), expectedAt(k), k, line, description, phase + " edit")
                    }
                    revision: size
                    while(k > 0) {
                        if(!editor.undo()) { fail(line, description, phase + " undo", textAt(k)) }
                        k = k - 1
                        revision = revision + 1
                        check(editor, textAt(k), expectedAt(k), revision, line, description, phase + " undo")
                    }
                    if(editor.undo()) { fail(line, description, phase + " undo termination", "") }
                    while(k < size) {
                        if(!editor.redo()) { fail(line, description, phase + " redo", textAt(k)) }
                        k = k + 1
                        revision = revision + 1
                        check(editor, textAt(k), expectedAt(k), revision, line, description, phase + " redo")
                    }
                    if(editor.redo()) { fail(line, description, phase + " redo termination", textAt(k)) }
                    if(editor.text() != join(pieces, 0, size)) { fail(line, description, phase + " final", textAt(k)) }
                    null
                }
                verify: (line, pieces, official, prefixes, suffixes, description) => {
                    direction(line, pieces, official, prefixes, description, "append", true)
                    direction(line, pieces, official, suffixes, description, "prepend", false)
                    null
                }
                """);
        for (OfficialCase official : officialCases()) {
            int[] scalars = official.scalars();
            StringBuilder prefixes = new StringBuilder("Array(");
            StringBuilder suffixes = new StringBuilder("Array(");
            for (int count = 1; count <= scalars.length; count++) {
                if (count > 1) {
                    prefixes.append(", ");
                    suffixes.append(", ");
                }
                prefixes.append(array(expected(Arrays.copyOfRange(scalars, 0, count))));
                suffixes.append(array(expected(Arrays.copyOfRange(scalars, scalars.length - count, scalars.length))));
            }
            prefixes.append(')');
            suffixes.append(')');
            program.append("verify(").append(official.line()).append(", ")
                    .append(pieces(scalars)).append(", ")
                    .append(array(official.bounds())).append(", ")
                    .append(prefixes).append(", ")
                    .append(suffixes)
                    .append(", ").append(description(official.line(), scalars)).append(")\n");
        }
        execute(program.toString());
    }

    private record OfficialCase(int line, int[] scalars, int[] bounds) {}

    private static List<OfficialCase> officialCases() throws Exception {
        List<OfficialCase> result = new ArrayList<>();
        List<String> lines = Files.readAllLines(Path.of(
                "src/test/resources/unicode/17.0.0/GraphemeBreakTest.txt"));
        assertTrue(!lines.isEmpty() && lines.get(0).equals("# GraphemeBreakTest-17.0.0.txt"),
                "Expected GraphemeBreakTest-17.0.0.txt version header on line 1");
        int cases = 0;
        for (int line = 0; line < lines.size(); line++) {
            String content = lines.get(line).split("#", 2)[0].trim();
            if (content.isEmpty()) {
                continue;
            }
            String diagnostic = "Malformed GraphemeBreakTest record at line " + (line + 1);
            String[] tokens = content.split("\\s+");
            assertTrue(tokens.length >= 3 && tokens.length % 2 == 1, diagnostic);
            assertEquals("÷", tokens[0], diagnostic + ": missing initial boundary");
            assertEquals("÷", tokens[tokens.length - 1], diagnostic + ": missing final boundary");
            List<Integer> scalars = new ArrayList<>();
            List<Integer> bounds = new ArrayList<>();
            for (int index = 0; index < tokens.length; index++) {
                String token = tokens[index];
                if (index % 2 == 0) {
                    assertTrue(token.equals("÷") || token.equals("×"), diagnostic + ": invalid marker");
                    if (token.equals("÷")) {
                        bounds.add(scalars.size());
                    }
                } else {
                    assertTrue(token.matches("[0-9A-Fa-f]{1,6}"), diagnostic + ": invalid scalar token");
                    int scalar = Integer.parseInt(token, 16);
                    assertTrue(scalar <= 0x10FFFF && (scalar < 0xD800 || scalar > 0xDFFF),
                            diagnostic + ": not a Unicode scalar");
                    scalars.add(scalar);
                }
            }
            cases++;
            result.add(new OfficialCase(line + 1,
                    scalars.stream().mapToInt(Integer::intValue).toArray(),
                    bounds.stream().mapToInt(Integer::intValue).toArray()));
        }
        assertEquals(766, cases, "Unicode 17 official data-case count");
        return result;
    }

    private static String pieces(int[] sequence) {
        StringBuilder result = new StringBuilder("Array(");
        for (int index = 0; index < sequence.length; index++) {
            if (index > 0) {
                result.append(", ");
            }
            result.append(string(new int[] {sequence[index]}));
        }
        return result.append(')').toString();
    }

    private static StringBuilder verifier() {
        return new StringBuilder("""
                Graphemes: import("std:text/graphemes")
                Mismatch: Error {}
                verify: (line, text, expected, description) => {
                    actual: Graphemes.boundaries(text)
                    same: actual.size() == expected.size()
                    position: 0
                    while(same && (position < actual.size())) {
                        same = actual[position] == expected[position]
                        position = position + 1
                    }
                    if(!same) { Mismatch { message: description; corpusLine: line; sequence: text }.signal() }
                    null
                }
                """);
    }

    private static String description(int line, int[] sequence) {
        StringBuilder text = new StringBuilder("\"line ").append(line).append(" scalars");
        for (int scalar : sequence) {
            text.append(" U+").append(Integer.toHexString(scalar));
        }
        return text.append('"').toString();
    }

    private static String string(int[] sequence) {
        StringBuilder result = new StringBuilder("\"");
        for (int scalar : sequence) {
            result.append("\\u{").append(Integer.toHexString(scalar)).append('}');
        }
        return result.append('"').toString();
    }

    private static void execute(String program) throws Exception {
        try (var fixture = new ProtosExternalForeignProviderTest.Fixture(
                ProtosPolyglotRuntimeHost.openWithForeignProviders(
                        ProtosForeignProviderConfiguration.trustedInProcess(List.of())), true)) {
            ProtosModuleKey key = ProtosModuleKey.source("terminal-unicode-conformance");
            ProtosActivation activation = fixture.prelude.newModuleActivation(
                    fixture.root.actorModuleState(), key, fixture.prelude.newExecutionContext(),
                    fixture.root.executionDomain());
            ProtosExecutionOutcome outcome = fixture.context.executeModuleSource(
                    ProtosModuleSource.fromCharacters(key, program), activation);
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    outcome.state(),
                    () -> "segmentation mismatch (corpusLine and sequence identify the case): " + outcome.error()
                            + "\nGuest trace: " + outcome.failureDiagnosticTrace()
                                    .map(Object::toString).orElse("unavailable"));
        }
    }

    /** ICU boundaries converted from UTF-16 to ascending scalar offsets. */
    private static int[] expected(int[] scalars) {
        String text = new String(scalars, 0, scalars.length);
        int[] scalarAt = new int[text.length() + 1];
        int scalar = 0;
        for (int offset = 0; offset < text.length(); offset += Character.charCount(text.codePointAt(offset))) {
            scalarAt[offset] = scalar++;
        }
        scalarAt[text.length()] = scalar;
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(text);
        List<Integer> bounds = new ArrayList<>();
        bounds.add(0);
        iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; end = iterator.next()) {
            bounds.add(scalarAt[end]);
        }
        return bounds.stream().mapToInt(Integer::intValue).toArray();
    }

    private static String array(int[] values) {
        StringBuilder text = new StringBuilder("Array(");
        for (int index = 0; index < values.length; index++) {
            if (index > 0) {
                text.append(", ");
            }
            text.append(values[index]);
        }
        return text.append(')').toString();
    }
}
