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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.text.BreakIterator;
import com.ibm.icu.util.VersionInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Differential evidence that the private grapheme segmentation of std:terminal/screen agrees
 * with the Unicode 17.0.0 default extended grapheme-cluster boundaries of ICU4J.
 *
 * <p>The production {@code internal/Unicode.protos} source runs in the hosted execution
 * boundary with the exact private Unicode property facility registered for
 * {@code std:terminal/screen}; the expected boundaries come from
 * {@link BreakIterator#getCharacterInstance(Locale)} and are converted from UTF-16 offsets to
 * Unicode scalar indices. The corpus is a deterministic, generated representative corpus over
 * every rule the source implements; it is not the official GraphemeBreakTest corpus. Backend
 * cell representability is deliberately not examined here.
 */
final class ProtosTerminalUnicodeConformanceTest {
    private static final Path UNICODE_SOURCE =
            Path.of("protos", "lib", "terminal", "screen", "internal", "Unicode.protos");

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

        StringBuilder program = new StringBuilder();
        program.append(Files.readString(UNICODE_SOURCE)).append('\n');
        program.append("Mismatch: Error {}\n");
        program.append("instance: create(facility)\n");
        program.append("verify: (index, values, expected) => {\n");
        program.append("    actual: instance.segment(values)\n");
        program.append("    flat: Array()\n");
        program.append("    for(bound in actual) { flat = Arrays.concat(flat, bound) }\n");
        program.append("    same: flat.size() == expected.size()\n");
        program.append("    position: 0\n");
        program.append("    while(same && (position < flat.size())) {\n");
        program.append("        same = flat[position] == expected[position]\n");
        program.append("        position = position + 1\n");
        program.append("    }\n");
        program.append("    if(!same) { Mismatch { corpusIndex: index }.signal() }\n");
        program.append("    null\n");
        program.append("}\n");
        for (int index = 0; index < corpus.size(); index++) {
            int[] sequence = corpus.get(index);
            program.append("verify(").append(index).append(", ")
                    .append(array(sequence)).append(", ")
                    .append(array(expected(sequence))).append(")\n");
        }

        try (var fixture = new ProtosExternalForeignProviderTest.Fixture(
                ProtosPolyglotRuntimeHost.openWithForeignProviders(
                        ProtosForeignProviderConfiguration.trustedInProcess(List.of())), true)) {
            ProtosModuleKey key = ProtosModuleKey.source("terminal-unicode-conformance");
            ProtosActivation activation = fixture.prelude.newModuleActivation(
                    fixture.root.actorModuleState(), key, fixture.prelude.newExecutionContext(),
                    fixture.root.executionDomain());
            activation.createCurrentLocalSlotForRuntime(
                    "facility",
                    ProtosStandardModuleMemberTestSupport.member(
                            fixture.prelude, "std:terminal/screen", "_terminalUnicodeFacility"));
            ProtosExecutionOutcome outcome = fixture.context.executeModuleSource(
                    ProtosModuleSource.fromCharacters(key, program.toString()), activation);
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    outcome.state(),
                    () -> "segmentation differs from ICU: " + outcome.error()
                            + "\nGuest trace: " + outcome.failureDiagnosticTrace()
                                    .map(Object::toString).orElse("unavailable"));
        }
    }

    /** ICU boundaries as flat [start, end) scalar-index pairs. */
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
        int start = iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; end = iterator.next()) {
            bounds.add(scalarAt[start]);
            bounds.add(scalarAt[end]);
            start = end;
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
