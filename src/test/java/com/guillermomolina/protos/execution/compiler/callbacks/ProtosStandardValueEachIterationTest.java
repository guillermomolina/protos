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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosMatrixValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosVectorValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;

/** Real guest calls through the hosted Bytecode DSL and its resumable structured loop. */
final class ProtosStandardValueEachIterationTest {
    @Test
    void mixedWidthStringSuspensionRetainsScalarPosition() throws Exception {
        inContext(() -> {
            Module module = new Module(null);
            ProtosFutureValue gate = module.future();
            module.bind("gate", gate);
            Object receiver = module.run("text: \"Aé水😀e\\u{301}\"\ntext");
            ProtosTask task = module.start("text.each(n => { hook(n); gate.value(); hook(n) })", null);
            assertTrue(module.domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, task.state());
            assertEquals(List.of("A"), module.observed());
            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation));
            assertTrue(module.domain.dispatchOne());
            assertEquals(ProtosTask.State.COMPLETED, task.state());
            assertSame(receiver, task.result().orElseThrow());
            assertEquals(List.of("A", "A", "é", "é", "水", "水", "😀", "😀", "e", "e", "\u0301", "\u0301"), module.observed());
        });
    }

    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);
    private static final String IMPORTS = """
            LA: import("std:math/linear_algebra")
            Vector: LA.Vector
            Matrix: LA.Matrix
            """;
    private static final List<String> RECEIVERS = List.of(
            "\"A😀B\"", "Vector(1, 2, 3)", "Matrix(1, 3, 1, 2, 3)");
    private static final List<List<Object>> EXPECTED = List.of(
            List.of("A", "😀", "B"), List.of(1L, 2L, 3L), List.of(1L, 2L, 3L));

    @Test
    void combiningAndFamilyEmojiScalarsUseTheStructuredLoop() throws Exception {
        inContext(() -> {
            List<String> inputs = List.of(
                    "\"e\\u{301}\"",
                    "\"👨‍👩‍👧‍👦\"",
                    "\"\"",
                    "\"abc\"",
                    "\"Aé水😀\"");
            List<List<String>> expected = List.of(
                    List.of("e", "\u0301"),
                    List.of("👨", "\u200D", "👩", "\u200D", "👧", "\u200D", "👦"),
                    List.of(), List.of("a", "b", "c"), List.of("A", "é", "水", "😀"));
            for (int input = 0; input < inputs.size(); input++) {
                Module module = new Module(null);
                Object receiver = module.run("text: " + inputs.get(input) + "\ntext");
                Object result = module.run("text.each(c => hook(c))");
                assertSame(receiver, result);
                assertEquals(expected.get(input).size(), module.visits.size());
                assertEquals(expected.get(input), module.observed());
                for (Object value : module.visits) {
                    ProtosStringValue scalar = assertInstanceOf(ProtosStringValue.class, value);
                    assertEquals(1, scalar.scalarCountForRuntime());
                }
                if (expected.get(input).isEmpty()) {
                    assertFalse(module.sawStructuredLoop);
                } else {
                    assertTrue(module.sawStructuredLoop);
                }
            }
        });
    }

    @Test
    void publishedSynchronousMessageEntryUsesStructuredDispatch() throws Exception {
        inContext(() -> {
            List<String> emptyReceivers = List.of("\"\"", "Vector()", "Matrix(0, 5)");
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                Object receiver = module.run(IMPORTS + RECEIVERS.get(family));
                ProtosClosureValue callback = ProtosClosureValue.externalClosure( (caller, supplied) -> {
                    assertEquals(1, supplied.size());
                    module.visits.add(supplied.get(0));
                    return ProtosNullValue.INSTANCE;
                });

                Object result = assertDoesNotThrow(() -> ProtosInvocation.invokeMessage(
                        receiver, "each", List.of(callback), module.activation));
                assertSame(receiver, result);
                assertEquals(EXPECTED.get(family), module.observed());

                module.visits.clear();
                Object notInvokable = module.run("{ call: 1 }");
                assertThrows(ProtosSignalException.class, () -> ProtosInvocation.invokeMessage(
                        receiver, "each", List.of(notInvokable), module.activation));
                assertTrue(module.visits.isEmpty());

                Object empty = module.run(emptyReceivers.get(family));
                assertThrows(ProtosSignalException.class, () -> ProtosInvocation.invokeMessage(
                        empty, "each", List.of(notInvokable), module.activation));
                assertTrue(module.visits.isEmpty());
            }
        });
    }

    @Test
    void literalAndPolymorphicCallbacksVisitInOrder() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                for (boolean polymorphic : List.of(false, true)) {
                    Module module = new Module(null);
                    String callback = polymorphic ? "{ call: callback }" : "n => hook(n)";
                    Object result = module.run(IMPORTS + """
                            run: () => {
                                values: %s
                                callback: n => hook(n)
                                result: values.each(%s)
                                result === values
                            }
                            run()
                            """.formatted(RECEIVERS.get(family), callback));
                    assertSame(Boolean.TRUE, result);
                    assertEquals(EXPECTED.get(family), module.observed());
                    // Standard Vector and Matrix run an admitted literal inline.
                    assertEquals(polymorphic || family == 0, module.sawStructuredLoop);
                }
            }
        });
    }

    @Test
    void contextualForSharesTheEachPath() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                Object result = module.run(IMPORTS + """
                        run: () => {
                            values: %s
                            result: for(n in values) { hook(n) }
                            result === values
                        }
                        run()
                        """.formatted(RECEIVERS.get(family)));
                assertSame(Boolean.TRUE, result);
                assertEquals(EXPECTED.get(family), module.observed());
                assertEquals(family == 0, module.sawStructuredLoop);
            }
        });
    }

    @Test
    void firstCallbackMutationCannotChangePendingNumericSnapshot() throws Exception {
        inContext(() -> {
            for (String receiver : RECEIVERS.subList(1, 3)) {
                Module module = new Module(null);
                String write = receiver.startsWith("Vector")
                        ? "values.atPut(1, 99)" : "values.atPut(0, 1, 99)";
                Object result = module.run(IMPORTS + """
                        run: () => {
                            values: %s
                            count: 0
                            result: values.each(n => {
                                hook(n)
                                count = count + 1
                                if(count == 1) { %s }
                            })
                            result === values
                        }
                        run()
                        """.formatted(receiver, write));
                assertSame(Boolean.TRUE, result);
                assertEquals(List.of(1L, 2L, 3L), module.observed());
                assertFalse(module.sawStructuredLoop);
            }
        });
    }

    @Test
    void suspensionRetainsCursorAndSnapshotAcrossReentrantMutation() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                ProtosFutureValue gate = module.future();
                module.bind("gate", gate);
                Object receiver = module.run(IMPORTS + "values: " + RECEIVERS.get(family) + "\nvalues");
                ProtosTask task = module.start("""
                        run: () => {
                            callback: n => { hook(n); gate.value() }
                            values.each({ call: callback })
                        }
                        run()
                        """, null);
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state());
                assertEquals(EXPECTED.get(family).subList(0, 1), module.observed());
                if (receiver instanceof ProtosVectorValue vector) {
                    vector.indexedPut(1L, 99L);
                } else if (receiver instanceof ProtosMatrixValue matrix) {
                    matrix.indexedPut(0L, 1L, 99L);
                }
                assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation));
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertSame(receiver, task.result().orElseThrow());
                assertEquals(EXPECTED.get(family), module.observed());
                assertTrue(module.sawStructuredLoop);
            }
        });
    }

    @Test
    void literalCallbacksResumeWithoutReplayingCompletedEffects() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                ProtosFutureValue gate = module.future();
                module.bind("gate", gate);
                module.run(IMPORTS + "values: " + RECEIVERS.get(family));
                ProtosTask task = module.start(
                        "values.each(n => { hook(n); gate.value(); hook(n) })", null);
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state());
                assertEquals(EXPECTED.get(family).subList(0, 1), module.observed());
                assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation));
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                List<Object> expected = new ArrayList<>();
                for (Object element : EXPECTED.get(family)) {
                    expected.add(element);
                    expected.add(element);
                }
                assertEquals(expected, module.observed());
                // I218: the literal callback runs inline; the structured loop is not required.
            }
        });
    }

    @Test
    void errorStopsTraversalAndEnsureRunsOnce() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                Object result = module.run(IMPORTS + """
                        run: () => {
                            values: %s
                            cleaned: 0
                            expected: Error()
                            caught: Error.handle(() => {
                                (() => values.each(n => {
                                    hook(n)
                                    expected.signal()
                                })).ensure(() => { cleaned = cleaned + 1 })
                            }, error => error)
                            (caught === expected) && (cleaned == 1)
                        }
                        run()
                        """.formatted(RECEIVERS.get(family)));
                assertSame(Boolean.TRUE, result);
                assertEquals(EXPECTED.get(family).subList(0, 1), module.observed());
                if (family == 0) {
                    assertTrue(module.sawStructuredLoop);
                }
            }
        });
    }

    @Test
    void nonlocalReturnPreservesPrefixAndRunsEnsure() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                Object result = module.run(IMPORTS + """
                        cleaned: { count: 0 }
                        run: () => {
                            values: %s
                            (() => values.each(n => {
                                hook(n)
                                ^42
                            })).ensure(() => { cleaned.count = cleaned.count + 1 })
                            100
                        }
                        (run() == 42) && (cleaned.count == 1)
                        """.formatted(RECEIVERS.get(family)));
                assertSame(Boolean.TRUE, result);
                assertEquals(EXPECTED.get(family).subList(0, 1), module.observed());
                if (family == 0) {
                    assertTrue(module.sawStructuredLoop);
                }
            }
        });
    }

    @Test
    void cancellationUnwindsEnsureWithoutAnotherCallback() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                for (boolean dynamic : List.of(false, true)) {
                    Module module = new Module(null);
                    String scenario = RECEIVERS.get(family) + ", dynamic=" + dynamic;

                    ProtosFutureValue gate = module.future();
                    module.bind("gate", gate);
                    module.run(IMPORTS + "values: " + RECEIVERS.get(family)
                            + "\ncleaned: { count: 0 }");

                    String program = dynamic
                            ? """
                              (() => {
                                  callback: n => { hook(n); gate.value() }
                                  values.each({ call: callback })
                              }).ensure(() => {
                                  cleaned.count = cleaned.count + 1
                              })
                              """
                            : """
                              (() => values.each(n => { hook(n); gate.value() })).ensure(() => {
                                  cleaned.count = cleaned.count + 1
                              })
                              """;

                    ProtosFutureValue producer = module.future();
                    ProtosTask task = module.start(program, producer);
                    producer.attachProducerTask(task, module.activation);

                    assertTrue(module.domain.dispatchOne(), scenario);
                    assertEquals(ProtosTask.State.SUSPENDED, task.state(), scenario);
                    assertEquals(0L, module.run("cleaned.count"), scenario);

                    assertTrue(module.sawStructuredEnsure,
                            "ensure must own the cleanup extent: " + scenario);

                    if (dynamic || family == 0) {
                        assertTrue(module.sawStructuredLoop,
                                "structured each must own the iteration: " + scenario);
                    }

                    assertTrue(producer.cancelRequest(), scenario);
                    assertTrue(module.domain.dispatchOne(), scenario);
                    assertEquals(ProtosTask.State.CANCELLED, task.state(), scenario);
                    assertEquals(ProtosFutureValue.State.CANCELLED, producer.state(), scenario);
                    assertEquals(1L, module.run("cleaned.count"), scenario);
                    assertEquals(EXPECTED.get(family).subList(0, 1),
                            module.observed(), scenario);

                    assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation),
                            scenario);
                    assertFalse(module.domain.dispatchOne(), scenario);
                    assertEquals(1L, module.run("cleaned.count"), scenario);
                    assertEquals(EXPECTED.get(family).subList(0, 1),
                            module.observed(), scenario);
                }
            }
        });
    }

    @Test
    void callbackFutureIsAnOrdinaryIgnoredValue() throws Exception {
        inContext(() -> {
            for (int family = 0; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                ProtosFutureValue pending = module.future();
                module.bind("pending", pending);
                module.run(IMPORTS + "values: " + RECEIVERS.get(family));
                ProtosTask task = module.start("values.each(n => { hook(n); pending })", null);
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertEquals(EXPECTED.get(family), module.observed());
                assertEquals(ProtosFutureValue.State.PENDING, pending.state());
                // I218: the literal callback runs inline; the structured loop is not required.
            }
        });
    }

    @Test
    void nestedTraversalsKeepIndependentCursors() throws Exception {
        inContext(() -> {
            for (String outer : RECEIVERS) {
                for (String inner : RECEIVERS) {
                    Module module = new Module(null);
                    Object result = module.run(IMPORTS + """
                            run: () => {
                                outer: %s
                                inner: %s
                                count: 0
                                result: outer.each(a => {
                                    inner.each(b => { hook(b); count = count + 1 })
                                })
                                (count == 9) && (result === outer)
                            }
                            run()
                            """.formatted(outer, inner));
                    assertSame(Boolean.TRUE, result);
                    assertEquals(9, module.visits.size());
                    // I218: the literal callbacks run inline; the structured loop is not required.
                }
            }
        });
    }

    @Test
    void openClosedAndFrozenNumericReceiversKeepExactNumbers() throws Exception {
        inContext(() -> {
            String numbers = "1, 1000000000000000000000000000000, 1 / 3, -0.0, Complex(2, 3)";
            for (String receiver : List.of("Vector(" + numbers + ")", "Matrix(1, 5, " + numbers + ")")) {
                for (String state : List.of("", "values.close()", "values.freeze()")) {
                    Module module = new Module(null);
                    Object result = module.run(IMPORTS + """
                            run: () => {
                                expected: [%s]
                                values: %s
                                %s
                                index: 0
                                valid: true
                                result: values.each(n => {
                                    hook(n)
                                    valid = valid && (n === expected[index])
                                    index = index + 1
                                })
                                valid && (index == 5) && (result === values)
                            }
                            run()
                            """.formatted(numbers, receiver, state));
                    assertSame(Boolean.TRUE, result);
                    assertEquals(5, module.visits.size());
                    // I218: the literal callback runs inline; the structured loop is not required.
                }
            }
        });
    }

    @Test
    void packedMatrixSnapshotSurvivesSuspendedRepresentationChange() throws Exception {
        inContext(() -> {
            Module module = new Module(null);
            ProtosFutureValue gate = module.future();
            module.bind("gate", gate);
            ProtosMatrixValue matrix = (ProtosMatrixValue) module.run(IMPORTS + """
                    values: Matrix(1, 2, 1.0, -0.0).matmul(Matrix(2, 2, 1.0, 0.0, 0.0, 1.0))
                    values
                    """);
            // Compare semantic numeric identity, including the kernel's signed-zero outcome.
            Object result = module.run("""
                    expected: [values.at(0, 0), values.at(0, 1)]
                    index: 0
                    valid: true
                    true
                    """);
            assertSame(Boolean.TRUE, result);
            ProtosTask task = module.start("""
                    values.each(n => {
                        hook(n)
                        valid = valid && (n === expected[index])
                        index = index + 1
                        gate.value()
                    })
                    """, null);
            assertTrue(module.domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, task.state());
            matrix.indexedPut(0L, 1L, 99L);
            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation));
            assertTrue(module.domain.dispatchOne());
            assertEquals(ProtosTask.State.COMPLETED, task.state());
            assertSame(matrix, task.result().orElseThrow());
            assertSame(Boolean.TRUE, module.run("valid && (index == 2) && (values.at(0, 1) === 99)"));
            // I218: the literal callback runs inline; the structured loop is not required.
        });
    }

    private interface Body {
        void run() throws Exception;
    }

    /**
     * An admitted literal over a standard Vector or Matrix runs inside the
     * iterating root: suspension keeps the primitive snapshot and cursor,
     * a representation change while suspended is not observed, and the
     * resumed visit is not replayed.
     */
    @Test
    void inlineLiteralSuspensionKeepsPrimitiveSnapshotWithoutReplay() throws Exception {
        inContext(() -> {
            for (int family = 1; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                ProtosFutureValue gate = module.future();
                module.bind("gate", gate);
                Object receiver = module.run(IMPORTS + "values: " + RECEIVERS.get(family) + "\nvalues");
                ProtosTask task = module.start("""
                        run: () => {
                            values.each(n => { hook(n); gate.value(); hook(n) })
                        }
                        run()
                        """, null);
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state());
                assertEquals(List.of(1L), module.observed());
                if (receiver instanceof ProtosVectorValue vector) {
                    vector.indexedPut(1L, 2.5);
                } else if (receiver instanceof ProtosMatrixValue matrix) {
                    matrix.indexedPut(0L, 1L, 2.5);
                }
                assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module.activation));
                assertTrue(module.domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertSame(receiver, task.result().orElseThrow());
                assertEquals(List.of(1L, 1L, 2L, 2L, 3L, 3L), module.observed());
                assertFalse(module.sawStructuredLoop);
            }
        });
    }

    /**
     * Float storage and an Object generation with an exact Integer keep their
     * exact elements on the inline path, in row-major order for Matrix.
     */
    @Test
    void inlineLiteralVisitsFloatAndMixedStorageExactly() throws Exception {
        inContext(() -> {
            List<String> receivers = List.of(
                    "Vector(1.5, -0.0)", "Vector(1, 2.5)",
                    "Matrix(2, 2, 1.0, 2.0, 3.0, 4.0).matmul(Matrix(2, 2, 1.0, 0.0, 0.0, 1.0))",
                    "Matrix(1, 2, 1, 2.5)", "Vector()", "Matrix(0, 3)");
            List<List<Object>> expected = List.of(
                    List.of(1.5, -0.0), List.of(1L, 2.5),
                    List.of(1.0, 2.0, 3.0, 4.0), List.of(1L, 2.5), List.of(), List.of());
            for (int index = 0; index < receivers.size(); index++) {
                Module module = new Module(null);
                Object result = module.run(IMPORTS + """
                        run: () => {
                            values: %s
                            values.each(n => { hook(n) }) === values
                        }
                        run()
                        """.formatted(receivers.get(index)));
                assertSame(Boolean.TRUE, result);
                assertEquals(expected.get(index), module.observed(), receivers.get(index));
                assertFalse(module.sawStructuredLoop);
            }
        });
    }

    /**
     * The same site first selects the standard behavior and then an own
     * redefinition of {@code each}; the redefinition is invoked ordinarily
     * with a genuine callback, and the standard selection never runs it.
     */
    @Test
    void redefinedEachOnTheSameSiteIsInvokedOrdinarily() throws Exception {
        inContext(() -> {
            for (int family = 1; family < RECEIVERS.size(); family++) {
                Module module = new Module(null);
                Object result = module.run(IMPORTS + """
                        visit: values => values.each(n => { hook(n) })
                        run: () => {
                            standard: %1$s
                            custom: %1$s
                            custom.each: block => { block(7); "custom" }
                            (visit(standard) === standard) && (visit(custom) == "custom")
                        }
                        run()
                        """.formatted(RECEIVERS.get(family)));
                assertSame(Boolean.TRUE, result);
                assertEquals(List.of(1L, 2L, 3L, 7L), module.observed());
            }
        });
    }

    /**
     * One physical {@code values.each(n => { hook(n) })} site alternates
     * Vector and Matrix receivers, including different storage
     * representations: every standard receiver keeps the inline path, visits
     * its elements in order exactly once and answers itself.
     */
    @Test
    void singleSiteAlternatesVectorAndMatrixInline() throws Exception {
        inContext(() -> {
            Module module = new Module(null);
            Object result = module.run(IMPORTS + """
                    visit: values => values.each(n => { hook(n) })
                    run: () => {
                        integers: Vector(1, 2)
                        floats: Vector(0.5)
                        matrix: Matrix(1, 2, 3, 4)
                        packed: Matrix(1, 1, 2.0).matmul(Matrix(1, 1, 1.0))
                        first: (visit(integers) === integers) && (visit(matrix) === matrix)
                        second: (visit(floats) === floats) && (visit(packed) === packed)
                        third: (visit(matrix) === matrix) && (visit(integers) === integers)
                        first && second && third
                    }
                    run()
                    """);
            assertSame(Boolean.TRUE, result);
            assertEquals(List.of(1L, 2L, 3L, 4L, 0.5, 2.0, 3L, 4L, 1L, 2L), module.observed());
            assertFalse(module.sawStructuredLoop);
        });
    }

    /**
     * A Vector and a Matrix built by the existing constructors share the
     * canonical Vector prototype as parent. After the site has installed its
     * entry for the standard Vector, the Matrix is not admitted as a standard
     * Vector: the site produces exactly the outcome of the ordinary
     * invocation with a dynamic callback, and the valid Vector entry keeps
     * working afterwards.
     */
    @Test
    void sharedParentAcrossFamiliesIsNotAdmittedFromAnInstalledEntry() throws Exception {
        inContext(() -> {
            Module module = new Module(null);
            Object prototype = module.run(IMPORTS + "Vector");
            ProtosObjectValue vectorPrototype = assertInstanceOf(ProtosObjectValue.class, prototype);
            ProtosVectorValue vector = new ProtosVectorValue(vectorPrototype, List.of(1L, 2L));
            ProtosMatrixValue matrix = new ProtosMatrixValue(vectorPrototype, 1L, 2L, List.of(3L, 4L));
            assertSame(vector.parent().orElseThrow(), matrix.parent().orElseThrow());
            assertSame(vector.getShape(), matrix.getShape());
            assertTrue(vector.usesObjectStorageForRuntime());
            assertTrue(matrix.usesObjectStorageForRuntime());
            module.bind("vector", vector);
            module.bind("matrix", matrix);
            Object result = module.run("""
                    visit: values => values.each(n => { hook(n) })
                    dynamic: n => hook(n)
                    outcome: action => Error.handle(() => { action(); "completed" }, error => "error")
                    run: () => {
                        first: visit(vector) === vector
                        inline: outcome(() => { visit(matrix) })
                        ordinary: outcome(() => { matrix.each(dynamic) })
                        again: visit(vector) === vector
                        first && again && (inline == ordinary)
                    }
                    run()
                    """);
            assertSame(Boolean.TRUE, result);
            List<Object> observed = module.observed();
            assertEquals(List.of(1L, 2L), observed.subList(0, 2));
            assertEquals(List.of(1L, 2L), observed.subList(observed.size() - 2, observed.size()));
            List<Object> middle = observed.subList(2, observed.size() - 2);
            assertEquals(0, middle.size() % 2, () -> "observed=" + observed);
            assertEquals(middle.subList(0, middle.size() / 2), middle.subList(middle.size() / 2, middle.size()),
                    "the inline and ordinary outcomes must observe the same elements");
        });
    }

    private static void inContext(Body body) {
        try (ProtosPolyglotExecutionContext host = ProtosPolyglotExecutionContext.open(
                java.io.InputStream.nullInputStream(),
                java.io.OutputStream.nullOutputStream(),
                java.io.OutputStream.nullOutputStream())) {
            host.callEntered(() -> {
                try {
                    body.run();
                } catch (RuntimeException failure) {
                    throw failure;
                } catch (Exception failure) {
                    throw new AssertionError("hosted iteration test failed", failure);
                }
                return null;
            });
        }
    }

    /** The same hosted bootstrap/parser/lowerer harness used by Array callback tests. */
    private static final class Module {
        private final List<Object> visits = new ArrayList<>();
        private final ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        private final ProtosPrelude prelude;
        private final ProtosActivation activation;
        private boolean sawStructuredLoop;
        private boolean sawStructuredEnsure;

        Module(BiConsumer<ProtosActivation, Object> effect) throws Exception {
            prelude = new ProtosCoreBootstrap().bootstrap(
                    CORE, new ProtosStandardLibraryModuleResolver(Path.of("protos", "lib")));
            activation = prelude.newModuleActivation(
                    new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
            bind("hook", ProtosClosureValue.externalClosure( (caller, supplied) -> {
                assertEquals(1, supplied.size());
                Object element = supplied.get(0);
                visits.add(element);
                List<RootCallTarget> structuredTargets = List.of(
                        ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(
                                ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_EACH),
                        ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(
                                ProtosBuiltinDeclaration.VECTOR_EACH),
                        ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(
                                ProtosBuiltinDeclaration.MATRIX_EACH));
                RootCallTarget ensureTarget =
                        ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(
                                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_ENSURE);

                CallTarget[] preceding = {null};
                Truffle.getRuntime().iterateFrames(frame -> {
                    CallTarget observed = frame.getCallTarget();
                    // The caller's call node describes the preceding (inner) callee.
                    CallTarget original = frame.getCallNode() instanceof DirectCallNode direct
                                    && direct.getCurrentCallTarget() == preceding[0]
                            ? direct.getCallTarget() : null;
                    if (structuredTargets.stream().anyMatch(target -> target == observed || target == original)) {
                        sawStructuredLoop = true;
                    }
                    if (observed == ensureTarget || original == ensureTarget) {
                        sawStructuredEnsure = true;
                    }
                    preceding[0] = observed;
                    return null;
                });
                if (effect != null) {
                    effect.accept(caller, element);
                }
                return ProtosNullValue.INSTANCE;
            }));
        }

        void bind(String name, Object value) {
            activation.context().createLocalSlot(name, value);
        }

        ProtosFutureValue future() {
            return new ProtosFutureValue(prelude.futurePrototype(), domain);
        }

        Object run(String program) {
            try {
                return lower(program).getCallTarget().call(activation);
            } catch (ProtosSignalException signal) {
                throw new AssertionError(
                        "Guest Error: " + signal.error().localSlotsSnapshot()
                                + "\nGuest trace: " + ProtosDiagnosticTraceCapture.capture(signal)
                                + "\nSource:\n" + program,
                        signal);
            }
        }

        ProtosTask start(String program, ProtosFutureValue producer) {
            ProtosBytecodeRootNode root = lower(program);
            return domain.createTask(null, producer, current ->
                    ProtosBytecodeTaskExecution.execute(current, root.getCallTarget(), activation));
        }

        private ProtosBytecodeRootNode lower(String characters) {
            Source source = Source.newBuilder(
                    ProtosLanguage.ID, characters, "standard-value-each-iteration.protos").build();
            CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                    .canonicalize(new ProtosParser(characters).parseProgram());
            return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
        }

        List<Object> observed() {
            return visits.stream().map(value -> value instanceof ProtosStringValue text
                    ? (Object) text.value() : value).toList();
        }
    }
}
