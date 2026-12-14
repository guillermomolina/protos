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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;

import com.guillermomolina.protos.runtime.ProtosNullValue;

import java.nio.file.Path;
import java.util.StringJoiner;
import org.junit.jupiter.api.Test;

class ProtosArrayMatchProtocolTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE);
    }

    private static Object evaluate(ProtosPrelude prelude, String source) {
        return ProtosTestExecutionSupport.evaluate(
                source,
                prelude.newModuleActivation());
    }

    @Test
    void matchesOnlyEligibleArraysOfExactLength() throws Exception {
        ProtosPrelude prelude = core();

        assertSame(
                Boolean.TRUE,
                evaluate(prelude, "[].match([])"));
        assertSame(
                Boolean.TRUE,
                evaluate(prelude, "[1, 2].match([1, 2])"));
        assertSame(
                Boolean.FALSE,
                evaluate(prelude, "[1, 2].match([1])"));
        assertSame(
                Boolean.FALSE,
                evaluate(prelude, "[1].match(1)"));
    }

    @Test
    void rejectsLengthMismatchBeforeInvokingAnyChild() throws Exception {
        ProtosPrelude prelude = core();

        Object result =
                evaluate(
                        prelude,
                        """
                        Bad: {
                            match: (subject) => null
                        }

                        [Bad].match([])
                        """);

        assertSame(Boolean.FALSE, result);
    }

    @Test
    void invokesReachedChildrenLeftToRightExactlyOnce() throws Exception {
        ProtosPrelude prelude = core();

        Object result =
                evaluate(
                        prelude,
                        """
                        state: {
                            count: 0
                        }

                        First: {
                            match: (subject) => {
                                state.count = state.count + 1
                                state.count == 1
                            }
                        }

                        Second: {
                            match: (subject) => {
                                state.count = state.count + 1
                                state.count == 2
                            }
                        }

                        [First, Second].match([0, 0])
                        """);

        assertSame(Boolean.TRUE, result);
    }

    @Test
    void stopsAtFirstMismatchWithoutInvokingLaterChildren() throws Exception {
        ProtosPrelude prelude = core();

        Object result =
                evaluate(
                        prelude,
                        """
                        Bad: {
                            match: (subject) => null
                        }

                        [1, Bad].match([2, 0])
                        """);

        assertSame(Boolean.FALSE, result);
    }

    @Test
    void composesCapturesWithoutFlatteningCapturedArrays() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue captures =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                "[Capture, Capture].match([1, [2, 3]])"));

        assertEquals(2, captures.indexedSize());

        Long first =
                assertInstanceOf(
                        Long.class,
                        captures.indexedAt(0));
        assertEquals(String.valueOf("1"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(first));

        ProtosArrayValue nested =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        captures.indexedAt(1));
        assertEquals(2, nested.indexedSize());
    }

    @Test
    void snapshotsMatcherAndSubjectArraysBeforeInvokingChildren() throws Exception {
        ProtosPrelude prelude = core();

        Object result =
                evaluate(
                        prelude,
                        """
                        holder: Map()

                        Second: {
                            match: (value) => value == 2
                        }

                        Replacement: {
                            match: (value) => false
                        }

                        First: {
                            match: (value) => {
                                currentMatcher: holder["matcher"]
                                currentSubject: holder["subject"]

                                currentMatcher[1] = Replacement
                                currentSubject[1] = 99
                                true
                            }
                        }

                        matcher: [First, Second]
                        subject: [1, 2]

                        holder["matcher"] = matcher
                        holder["subject"] = subject

                        matcher.match(subject)
                        """);

        assertSame(Boolean.TRUE, result);
    }

    @Test
    void consumesEachChildCaptureCarrierBeforeContinuing() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue captures =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                """
                                carrier: [1]

                                First: {
                                    match: (subject) => carrier
                                }

                                Second: {
                                    match: (subject) => {
                                        carrier[0] = 99
                                        true
                                    }
                                }

                                [First, Second].match([0, 0])
                                """));

        assertEquals(1, captures.indexedSize());

        Long captured =
                assertInstanceOf(
                        Long.class,
                        captures.indexedAt(0));
        assertEquals(String.valueOf("1"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(captured));
    }

    @Test
    void rejectsInvalidReachedMatcherOutcomes() throws Exception {
        ProtosPrelude prelude = core();

        assertThrows(
                ProtosSignalException.class,
                () ->
                        evaluate(
                                prelude,
                                """
                                Bad: {
                                    match: (subject) => null
                                }

                                [Bad].match([1])
                                """));

        assertThrows(
                ProtosSignalException.class,
                () ->
                        evaluate(
                                prelude,
                                """
                                Bad: {
                                    match: (subject) => []
                                }

                                [Bad].match([1])
                                """));
    }

    @Test
    void rejectsInheritedArrayBehaviorOnIneligibleReceiver() throws Exception {
        ProtosPrelude prelude = core();

        assertThrows(
                ProtosSignalException.class,
                () ->
                        evaluate(
                                prelude,
                                """
                                fake: Array {
                                }

                                fake.match([])
                                """));
    }

    private static final String PASS =
            """
            Pass: {
                match: (subject) => subject
            }
            """;

    /* Guest Array literal of the consecutive Integers from {@code from} (inclusive) to {@code to} (exclusive). */
    private static String integers(int from, int to) {
        StringJoiner joiner = new StringJoiner(", ", "[", "]");
        for (int value = from; value < to; value++) {
            joiner.add(Integer.toString(value));
        }
        return joiner.toString();
    }

    /*
     * A Pass-only matcher and its subject whose children return {@code count} ordered Integer
     * captures, in carriers of at most {@code chunk} captures each.
     */
    private static String passMatch(int count, int chunk) {
        StringJoiner matcher = new StringJoiner(", ", "[", "]");
        StringJoiner subject = new StringJoiner(", ", "[", "]");
        for (int from = 0; from < count; from += chunk) {
            matcher.add("Pass");
            subject.add(integers(from, Math.min(count, from + chunk)));
        }
        return matcher + ".match(" + subject + ")";
    }

    private static void assertOrderedIntegers(int count, ProtosArrayValue captures) {
        assertEquals(count, captures.indexedSize());
        for (int index = 0; index < count; index++) {
            assertEquals((long) index, captures.indexedAt(index));
        }
    }

    @Test
    void concatenatesManyChildCapturesInOrder() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue captures =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(prelude, PASS + passMatch(50, 25)));

        assertOrderedIntegers(50, captures);
        assertSame(prelude.arrayPrototype(), captures.parent().orElseThrow());
    }

    @Test
    void keepsExactCapturesAcrossAccumulatorGrowthBoundaries() throws Exception {
        ProtosPrelude prelude = core();

        for (int count : new int[] {1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 65}) {
            for (int chunk : new int[] {1, 3, count}) {
                ProtosArrayValue captures =
                        assertInstanceOf(
                                ProtosArrayValue.class,
                                evaluate(prelude, PASS + passMatch(count, chunk)));
                assertOrderedIntegers(count, captures);
                assertSame(prelude.arrayPrototype(), captures.parent().orElseThrow());
            }
        }
    }

    @Test
    void recognizedChildrenContributeNoCaptures() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue captures =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(prelude, PASS + "[1, Pass, 3].match([1, [7, 8, 9], 3])"));

        assertEquals(3, captures.indexedSize());
        assertEquals(7L, captures.indexedAt(0));
        assertEquals(8L, captures.indexedAt(1));
        assertEquals(9L, captures.indexedAt(2));
    }

    @Test
    void keepsHeterogeneousCapturesWithoutFlattening() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue outcome =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                PASS
                                        + """
                                        captures: [Pass, Capture].match([[1, 2.5, true, "s", null], [4, 5]])
                                        [captures, captures[3] == "s"]
                                        """));

        ProtosArrayValue captures =
                assertInstanceOf(ProtosArrayValue.class, outcome.indexedAt(0));
        assertSame(Boolean.TRUE, outcome.indexedAt(1));

        assertEquals(6, captures.indexedSize());
        assertEquals(1L, captures.indexedAt(0));
        assertEquals(2.5d, assertInstanceOf(Double.class, captures.indexedAt(1)));
        assertSame(Boolean.TRUE, captures.indexedAt(2));
        assertSame(ProtosNullValue.INSTANCE, captures.indexedAt(4));

        ProtosArrayValue nested =
                assertInstanceOf(ProtosArrayValue.class, captures.indexedAt(5));
        assertEquals(2, nested.indexedSize());
        assertEquals(4L, nested.indexedAt(0));
        assertEquals(5L, nested.indexedAt(1));
        assertSame(prelude.arrayPrototype(), captures.parent().orElseThrow());
    }

    @Test
    void successiveMatchesProduceIndependentArrays() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue outcome =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                PASS
                                        + "run: () => "
                                        + passMatch(12, 5)
                                        + """

                                        first: run()
                                        second: run()
                                        first[0] = 99
                                        [first, second, first === second]
                                        """));

        ProtosArrayValue first =
                assertInstanceOf(ProtosArrayValue.class, outcome.indexedAt(0));
        ProtosArrayValue second =
                assertInstanceOf(ProtosArrayValue.class, outcome.indexedAt(1));

        assertNotSame(first, second);
        assertSame(Boolean.FALSE, outcome.indexedAt(2));
        assertEquals(99L, first.indexedAt(0));
        assertOrderedIntegers(12, second);
        assertSame(prelude.arrayPrototype(), first.parent().orElseThrow());
        assertSame(prelude.arrayPrototype(), second.parent().orElseThrow());
    }

    private static final String LATER_PROBE =
            """
            state: {
                count: 0
            }

            Probe: {
                match: (subject) => {
                    state.count = state.count + 1
                    true
                }
            }

            Nope: {
                match: (subject) => false
            }

            Empty: {
                match: (subject) => []
            }
            """;

    @Test
    void mismatchAfterManyCapturesStopsBeforeLaterChildren() throws Exception {
        ProtosPrelude prelude = core();

        ProtosArrayValue outcome =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                PASS
                                        + LATER_PROBE
                                        + "result: [Pass, Pass, Nope, Probe].match(["
                                        + integers(0, 5)
                                        + ", "
                                        + integers(5, 10)
                                        + ", 0, 0])\n"
                                        + "[result, state.count]\n"));

        assertSame(Boolean.FALSE, outcome.indexedAt(0));
        assertEquals(0L, outcome.indexedAt(1));
    }

    @Test
    void emptyCarrierAfterManyCapturesSignalsBeforeLaterChildren() throws Exception {
        ProtosPrelude prelude = core();

        assertThrows(
                ProtosSignalException.class,
                () ->
                        evaluate(
                                prelude,
                                PASS
                                        + LATER_PROBE
                                        + "[Pass, Pass, Empty, Probe].match(["
                                        + integers(0, 5)
                                        + ", "
                                        + integers(5, 10)
                                        + ", 0, 0])\n"));

        ProtosArrayValue outcome =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        evaluate(
                                prelude,
                                PASS
                                        + LATER_PROBE
                                        + "handled: Error.handle(() => [Pass, Pass, Empty, Probe].match(["
                                        + integers(0, 5)
                                        + ", "
                                        + integers(5, 10)
                                        + ", 0, 0]), (error) => 42)\n"
                                        + "[handled, state.count]\n"));

        assertEquals(42L, outcome.indexedAt(0));
        assertEquals(0L, outcome.indexedAt(1));
    }
}
