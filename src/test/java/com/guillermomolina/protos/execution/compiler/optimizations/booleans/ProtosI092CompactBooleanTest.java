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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.Debugger;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;

import com.guillermomolina.protos.runtime.ProtosNullValue;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import com.oracle.truffle.api.bytecode.Instruction;
import org.junit.jupiter.api.Test;

/** I092 canonical Boolean direct path and ordinary fallback regressions. */
final class ProtosI092CompactBooleanTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @Test
    void trueRunsSelectedInlineLiteral() throws Exception {
        assertInteger(42, evaluate("""
                run: () => {
                    true.ifTrue(() => { 42 })
                }
                run()
                """));
    }

    /**
     * I101-A: a root holds only the admitted lowering of a constant
     * Boolean-control site, with no retained ordinary send; PLAT067-B: the
     * same holds with a debugger attached
     * (canonicalBooleanLiteralSiteHasOnlyTheAdmittedLowering).
     */
    @Test
    void constantBooleanControlHasOnlyTheNormalLowering()
            throws Exception {
        for (String booleanLiteral : List.of("true", "false")) {
            ProtosActivation module =
                    new ProtosCoreBootstrap()
                            .bootstrap(CORE)
                            .newModuleActivation();

            ProtosClosureValue run = assertInstanceOf(
                    ProtosClosureValue.class,
                    ProtosTestExecutionSupport.evaluate(
                            "i095-constant-control.protos",
                            "run: () => { "
                                    + booleanLiteral
                                    + ".ifTrue(() => { 41 }) }"
                                    + System.lineSeparator()
                                    + "run",
                            module));

            var root = run.executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting();
            root.getRootNodes().ensureComplete();

            List<String> names = root.getBytecodeNode()
                    .getInstructionsAsList()
                    .stream()
                    .map(ProtosInstructionNames::of)
                    .toList();

            assertTrue(position(names, "PrepareSendOne") < 0, names.toString());
            assertTrue(normalControlAdmitted(names), names.toString());

            Object value = ProtosTestExecutionSupport.evaluate(
                    "i095-constant-control-run.protos",
                    "run()",
                    module);

            if ("true".equals(booleanLiteral)) {
                assertInteger(41, value);
            } else {
                assertSame(ProtosNullValue.INSTANCE, value);
            }
        }
    }

    @Test
    void normalConstantTrueFoldsPureLiteralSequence()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-pure-sequence.protos",
                        """
                        run: () => {
                            true.ifTrue(() => {
                                3
                                false
                                41
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertInteger(
                41,
                ProtosTestExecutionSupport.evaluate(
                        "i095-pure-sequence-run.protos",
                        "run()",
                        module));
    }

    @Test
    void normalConstantFalseDiscardsUnselectedParameterizedClosure()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-unselected-closure.protos",
                        """
                        run: () => {
                            false.ifTrue((ignored) => {
                                ^99
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertSame(
                ProtosNullValue.INSTANCE,
                ProtosTestExecutionSupport.evaluate(
                        "i095-unselected-closure-run.protos",
                        "run()",
                        module));
    }

    @Test
    void normalConstantTrueInlinesPrimitiveIdentityTree()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-identity-tree.protos",
                        """
                        run: () => {
                            true.ifTrue(() => {
                                true === false
                                (true === false) !== true
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertTrue(
                position(names, "Identity") >= 0,
                names.toString());

        assertTrue(
                position(names, "Identity") >= 0,
                names.toString());

        assertSame(
                Boolean.TRUE,
                ProtosTestExecutionSupport.evaluate(
                        "i095-identity-tree-run.protos",
                        "run()",
                        module));
    }

    @Test
    void ordinaryArithmeticInsideIfTrueUsesWholeBlockInline()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-ordinary-arithmetic.protos",
                        """
                        run: () => {
                            true.ifTrue(() => { 1 + 2 })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertInteger(
                3,
                ProtosTestExecutionSupport.evaluate(
                        "i095-ordinary-arithmetic-run.protos",
                        "run()",
                        module));
    }

    @Test
    void normalTrueInlinesWholeOrdinaryArithmeticSequence()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-whole-arithmetic.protos",
                        """
                        run: () => {
                            true.ifTrue(() => {
                                1 + 2
                                3 * 4
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertTrue(
                position(names, "NumberAdd") >= 0,
                names.toString());

        assertInteger(
                12,
                ProtosTestExecutionSupport.evaluate(
                        "i095-whole-arithmetic-run.protos",
                        "run()",
                        module));
    }

    @Test
    void capturedBindingUsesDirectParentInlineRead()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-captured-fallback.protos",
                        """
                        run: () => {
                            value: 8
                            true.ifTrue(() => {
                                value + 1
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertInteger(
                9,
                ProtosTestExecutionSupport.evaluate(
                        "i095-captured-fallback-run.protos",
                        "run()",
                        module));
    }

    @Test
    void normalTrueInlinesReadOnlyParentCapture() throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b4-read-capture.protos",
                        """
                        run: () => {
                            outer: 41
                            true.ifTrue(() => {
                                outer + 1
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertTrue(
                hasLexicalRead(names),
                names.toString());

        for (int index = 0; index < 3; index++) {
            assertInteger(
                    42,
                    ProtosTestExecutionSupport.evaluate(
                            "i095-b4-read-capture-run.protos",
                            "run()",
                            module));
        }
    }

    @Test
    void callbackOwnedBindingCannotAliasParentFrame()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b4-owned-binding.protos",
                        """
                        run: () => {
                            outer: 41
                            true.ifTrue(() => {
                                outer: 7
                                outer + 1
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertInteger(
                8,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b4-owned-binding-run.protos",
                        "run()",
                        module));
    }

    @Test
    void normalTrueInlinesCapturedParentWrite() throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b5-captured-write.protos",
                        """
                        run: () => {
                            count: 40
                            true.ifTrue(() => {
                                count = count + 2
                                count
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(
                normalControlAdmitted(names),
                names.toString());

        assertTrue(
                hasLexicalWrite(names),
                names.toString());

        assertTrue(
                hasLexicalWrite(names),
                names.toString());

        for (int index = 0; index < 3; index++) {
            assertInteger(
                    42,
                    ProtosTestExecutionSupport.evaluate(
                            "i095-b5-captured-write-run.protos",
                            "run()",
                            module));
        }
    }

    @Test
    void callbackOwnedWriteUsesItsOwnInlineStorage()
            throws Exception {
        ProtosActivation module =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE)
                        .newModuleActivation();

        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b5-owned-write.protos",
                        """
                        run: () => {
                            count: 40
                            true.ifTrue(() => {
                                count: 2
                                count = count + 1
                                count
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();

        var names = root.getBytecodeNode()
                .getInstructionsAsList()
                .stream()
                .map(ProtosInstructionNames::of)
                .toList();

        assertTrue(normalControlAdmitted(names), names.toString());
        assertTrue(names.stream()
                .anyMatch(name -> name.contains("ResetInlineCallbackLocal")),
                names.toString());

        assertInteger(
                3,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b5-owned-write-run.protos",
                        "run()",
                        module));
    }

    @Test
    void i095B6aOwnScalarScopeDoesNotAliasParent() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b6a-own-scope.protos",
                        """
                        run: () => {
                            value: 9
                            inside: true.ifTrue(() => {
                                value: 41
                                value = 42
                                value
                            })
                            inside + value
                        }
                        run
                        """, module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(normalControlAdmitted(names), names.toString());
        for (int i = 0; i < 3; i++) {
            assertInteger(51, ProtosTestExecutionSupport.evaluate(
                    "i095-b6a-own-scope-call.protos", "run()", module));
        }
        System.out.println("I095_B6A_OWN_SCOPE=PASS");
    }

    @Test
    void i095B6aIndependentCallbackBindings() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b6a-two-callbacks.protos",
                        """
                        run: () => {
                            a: true.ifTrue(() => {
                                item: 1
                                item = 2
                                item
                            })
                            b: true.ifTrue(() => {
                                item: 40
                                item = 41
                                item
                            })
                            a + b
                        }
                        run
                        """, module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(normalControlAdmitted(names), names.toString());
        for (int i = 0; i < 3; i++) {
            assertInteger(43, ProtosTestExecutionSupport.evaluate(
                    "i095-b6a-two-callbacks-call.protos", "run()", module));
        }
        System.out.println("I095_B6A_MULTIPLE_CALLBACK_SCOPES=PASS");
    }

    /** I218 (PLAT087-C): an unproven presence no longer prevents inlining. */
    @Test
    void i095B6aUnprovenPresenceRunsInline() throws Exception {
        for (String body : List.of(
                "item\nitem: 7\nitem",
                "item: 1\nitem: 2\nitem")) {
            ProtosActivation module = new ProtosCoreBootstrap()
                    .bootstrap(CORE).newModuleActivation();
            ProtosClosureValue run = assertInstanceOf(
                    ProtosClosureValue.class,
                    ProtosTestExecutionSupport.evaluate(
                            "i095-b6a-fallback.protos",
                            "run: () => { true.ifTrue(() => { " + body + " }) }\nrun",
                            module));
            var root = run.executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting();
            root.getRootNodes().ensureComplete();
            var names = root.getBytecodeNode().getInstructionsAsList()
                    .stream().map(ProtosInstructionNames::of).toList();
            assertTrue(normalControlAdmitted(names), names.toString());
        }
        System.out.println("I095_B6A_UNPROVEN_PRESENCE=INLINE");
    }

    @Test
    void i095B6bOwnLocalsAndParentCaptureWrite() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b6b-mixed-write.protos",
                        """
                        run: () => {
                            outer: 40
                            shadow: 11
                            inside: true.ifTrue(() => {
                                shadow: 1
                                outer = outer + shadow
                                shadow = 2
                                outer + shadow
                            })
                            inside + outer + shadow
                        }
                        run
                        """, module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(normalControlAdmitted(names), names.toString());
        assertTrue(hasLexicalRead(names), names.toString());
        assertTrue(hasLexicalWrite(names), names.toString());
        assertTrue(hasLexicalWrite(names), names.toString());
        for (int i = 0; i < 3; i++) {
            assertInteger(95, ProtosTestExecutionSupport.evaluate(
                    "i095-b6b-mixed-write-call.protos", "run()", module));
        }
        System.out.println("I095_B6B_MIXED_CAPTURE_WRITE=PASS");
    }

    @Test
    void i095B6bOwnLocalsAndParentRead() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b6b-mixed-read.protos",
                        """
                        run: () => {
                            outer: 41
                            true.ifTrue(() => {
                                inner: 1
                                outer + inner
                            })
                        }
                        run
                        """, module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(normalControlAdmitted(names), names.toString());
        assertTrue(hasLexicalRead(names), names.toString());
        for (int i = 0; i < 3; i++) {
            assertInteger(42, ProtosTestExecutionSupport.evaluate(
                    "i095-b6b-mixed-read-call.protos", "run()", module));
        }
        System.out.println("I095_B6B_MIXED_CAPTURE_READ=PASS");
    }

    @Test
    void unresolvedCallbackNameKeepsLiveLookupAndFreshErrors() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        ProtosClosureValue run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i095-b6b-candidate-fallback.protos",
                        """
                        run: () => {
                            outer: 41
                            true.ifTrue(() => {
                                inner: 1
                                missing + inner
                            })
                        }
                        run
                        """, module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(position(names, "Lookup") >= 0, names.toString());
        var rawNames = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(instruction -> instruction.getName()).toList();
        assertTrue(position(rawNames, "AccessNamedLexicalCurrent") >= 0,
                rawNames.toString());
        assertTrue(position(names, "CurrentActivation") < 0, names.toString());
        var first = assertThrows(com.guillermomolina.protos.runtime.ProtosSignalException.class,
                () -> ProtosTestExecutionSupport.evaluate("unresolved-callback-first.protos", "run()", module));
        var second = assertThrows(com.guillermomolina.protos.runtime.ProtosSignalException.class,
                () -> ProtosTestExecutionSupport.evaluate("unresolved-callback-second.protos", "run()", module));
        assertNotSame(first.error(), second.error());
        System.out.println("I095_B6B_DYNAMIC_LOOKUP=PASS");
    }

    @Test
    void falseDoesNotInvokeBodyAndReturnsNull() throws Exception {
        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: () => {
                    false.ifTrue(() => { ^99 })
                }
                run()
                """));
    }

    @Test
    void unselectedProducingExpressionIsEvaluatedOnce() throws Exception {
        assertInteger(1, evaluate("""
                run: () => {
                    count: 0
                    producer: () => {
                        count = count + 1
                        () => { 99 }
                    }
                    false.ifTrue(producer())
                    count
                }
                run()
                """));
    }

    @Test
    void ordinaryOverrideStaysOrdinary() throws Exception {
        assertInteger(77, evaluate("""
                run: () => {
                    custom: {
                        ifTrue: (callback) => { 77 }
                    }
                    custom.ifTrue(() => { 2 })
                }
                run()
                """));
    }

    @Test
    void captureAndNonLocalReturnArePreserved() throws Exception {
        assertInteger(42, evaluate("""
                run: () => {
                    count: 41
                    true.ifTrue(() => { count + 1 })
                }
                run()
                """));

        assertInteger(42, evaluate("""
                run: () => {
                    true.ifTrue(() => { ^41 })
                    99
                }
                run() + 1
                """));
    }


    /**
     * PLAT067-B: a literal-receiver site holds only the admitted I095 lowering, with and without
     * an attached debugger; no Context keeps the I092 native ordinary lowering for it. The I092
     * native/generic branch of a dynamic receiver is covered by
     * canonicalAndOverrideExecuteOppositePhysicalBranches.
     */
    @Test
    void canonicalBooleanLiteralSiteHasOnlyTheAdmittedLowering() throws Exception {
        String program = """
                run: () => { true.ifTrue(() => { 41 }) }
                run
                """;
        for (boolean debugger : new boolean[] {false, true}) {
            List<String> names = runInstructionNames("i092-native.protos", program, debugger);
            assertTrue(normalControlAdmitted(names), names.toString());
            assertTrue(position(names, "PrepareCanonicalIfTrueCallback") < 0, names.toString());
            assertTrue(position(names, "PrepareSendOne") < 0, names.toString());
        }
        for (Class<?> owner : List.of(
                ProtosBytecodeRootNode.class,
                ProtosPreparedCalls.class,
                ProtosClosureCallPreparation.class)) {
            assertFalse(Arrays.stream(owner.getDeclaredClasses())
                    .anyMatch(type -> type.getSimpleName()
                            .equals("CompactCanonicalBooleanCall")),
                    owner.getName());
        }
    }

    /**
     * Complete instruction names of the {@code run} Closure root (the first root the module root
     * creates) of {@code characters}, parsed through the production ParsingRequest path. With
     * {@code debugger}, a Truffle debugger session is attached to the Engine first (PLAT067-B: it
     * observes, it never selects another lowering).
     */
    private static List<String> runInstructionNames(
            String name, String characters, boolean debugger) throws Exception {
        try (org.graalvm.polyglot.Context context =
                        org.graalvm.polyglot.Context.newBuilder(ProtosLanguage.ID).build();
                DebuggerSession attached =
                        debugger
                                ? Debugger.find(context.getEngine()).startSession(event -> {})
                                : null) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                // Publishes the standard root before the program is lowered.
                new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosLanguageContext languageContext = ProtosLanguageContext.current();
                var target = assertInstanceOf(
                        com.oracle.truffle.api.RootCallTarget.class,
                        languageContext.parsePublic(
                                com.oracle.truffle.api.source.Source.newBuilder(
                                                ProtosLanguage.ID, characters, name)
                                        .build()));
                var module = assertInstanceOf(
                        ProtosBytecodeRootNode.class, target.getRootNode());
                module.getRootNodes().ensureComplete();
                var run = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        module.getRootNodes().getNode(1));
                return run.getBytecodeNode().getInstructionsAsList().stream()
                        .map(ProtosInstructionNames::of)
                        .toList();
            } finally {
                context.leave();
            }
        }
    }

    /**
     * I101-A: whether the I095 lowering replaced the ordinary ifTrue
     * send. A non-admitted site keeps the I092 canonical-miss protocol or the
     * PLAT044 B-prime callback admission of the ordinary send.
     */
    private static boolean normalControlAdmitted(List<String> names) {
        return position(names, "CallNilaryMethod") < 0
                && position(names, "MaterializeClosure") < 0;
    }

    private static boolean hasLexicalRead(List<String> names) {
        return names.stream().anyMatch(name -> name.toLowerCase().contains("load.local")
                || name.contains("LoadLexicalLocal") || name.contains("LoadLexicalScoped")
                || name.contains("LoadScoped"));
    }

    private static boolean hasLexicalWrite(List<String> names) {
        return names.stream().anyMatch(name -> name.toLowerCase().contains("store.local")
                || name.contains("AssignLexicalLocal") || name.contains("AssignLexicalScoped")
                || name.contains("StoreScoped"));
    }

    private static int position(List<String> names, String operation) {
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).contains(operation)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void dynamicCallbackKeepsCanonicalControl() throws Exception {
        assertInteger(42, evaluate("""
                run: () => {
                    callback: () => { 42 }
                    true.ifTrue(callback)
                }
                run()
                """));

        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: () => {
                    callback: () => { ^99 }
                    false.ifTrue(callback)
                }
                run()
                """));
    }

    @Test
    void dynamicCallbackEmitsNativeControl() throws Exception {
        var module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        var run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i092-dynamic-control.protos",
                        """
                        run: (callback) => { true.ifTrue(callback) }
                        run
                        """,
                        module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();

        assertTrue(position(names, "CallNilaryMethod") >= 0, names.toString());
        assertTrue(position(names, "GetMethod") < 0, names.toString());
        // I217: a call's result is complete; no continuation is composed.
        assertFalse(names.contains("yield"), names.toString());
        assertFalse(names.stream().anyMatch(name -> name.contains("PrepareCanonicalIfTrue")));
        assertNoSyntheticIfTrueActivation();
    }

    /** The native path has no carrier for a standard ifTrue activation. */
    private static void assertNoSyntheticIfTrueActivation() {
        for (Class<?> root : List.of(
                ProtosBytecodeRootNode.class,
                ProtosPreparedCalls.class,
                ProtosClosureCallPreparation.class,
                ProtosStructuredControlCalls.class)) {
            assertFalse(Arrays.stream(root.getDeclaredClasses())
                    .map(Class::getSimpleName)
                    .anyMatch(name -> name.equals("PreparedNativeIfTrueCallback")
                            || name.equals("LoadNativeIfTrueCallback")
                            || name.equals("CompleteNativeIfTrueCallback")
                            || name.equals("GuardedCompactIfTrue")),
                    root.getName());
        }
    }

    @Test
    void nativeCallbackKeepsOrdinaryCallSelection() throws Exception {
        assertInteger(8, evaluate("""
                run: (callback) => { true.ifTrue(callback) }
                run({ call: () => { 8 } })
                """));
        assertInteger(95, evaluate("""
                run: (callback) => { true.ifTrue(callback) }
                Error.handle(
                    () => { run(17) },
                    (caught) => { 95 })
                """));
        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: (callback) => { false.ifTrue(callback) }
                run(17)
                """));
    }


    @Test
    void defaultParameterIfTrueBehavior() throws Exception {
        assertInteger(41, evaluate("""
                run: (answer: true.ifTrue(() => { 41 })) => { answer }
                run()
                """));
        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: (answer: false.ifTrue(() => { ^99 })) => { answer }
                run()
                """));
    }


    @Test
    void defaultParameterEmitsNativeIfTrue() throws Exception {
        var module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        var run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i092-default.protos",
                        """
                        run: (answer: true.ifTrue(() => { 41 })) => { answer }
                        run
                        """,
                        module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();
        assertTrue(position(names, "HasSuppliedArgument") >= 0
                || position(names, "HasSuppliedParameter") >= 0, names.toString());
        assertTrue(position(names, "GetMethod") < 0, names.toString());
        assertTrue(position(names, "CallNilaryMethod") < 0, names.toString());
        assertTrue(names.contains("load.constant"), names.toString());
        assertNoSyntheticIfTrueActivation();
    }


    @Test
    void spreadIfTruePreservesControlAndArity() throws Exception {
        assertInteger(42, evaluate("""
                run: () => {
                    callbacks: [() => { 42 }]
                    true.ifTrue(...callbacks)
                }
                run()
                """));
        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: () => {
                    callbacks: [17]
                    false.ifTrue(...callbacks)
                }
                run()
                """));
        assertInteger(93, evaluate("""
                Error.handle(
                    () => { true.ifTrue(...[]) },
                    (caught) => { 93 })
                """));
    }


    @Test
    void spreadIfTrueEmitsNativeControl() throws Exception {
        var module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        var run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i092-spread.protos",
                        """
                        run: (callbacks) => { true.ifTrue(...callbacks) }
                        run
                        """,
                        module));
        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        var names = root.getBytecodeNode().getInstructionsAsList()
                .stream().map(ProtosInstructionNames::of).toList();

        int packet = position(names, "AppendSpreadSuppliedArgument");
        int selection = position(names, "GetMethod");
        int call = position(names, "CallVarargsMethod");
        assertTrue(packet >= 0 && selection > packet && call > selection, names.toString());
        // I217: the call's result is complete; no continuation is composed after it.
        assertFalse(names.contains("yield"), names.toString());
        assertNoSyntheticIfTrueActivation();

    }


    @Test
    void inlineFrameNativeIfTrueBehavior() throws Exception {
        assertInteger(42, evaluate("""
                run: (callback) => {
                    true.ifTrue(() => { true.ifTrue(callback) })
                }
                run(() => { 42 })
                """));
        assertSame(ProtosNullValue.INSTANCE, evaluate("""
                run: (callback) => {
                    true.ifTrue(() => { false.ifTrue(callback) })
                }
                run(17)
                """));
        assertInteger(42, evaluate("""
                run: (callbacks) => {
                    true.ifTrue(() => { true.ifTrue(...callbacks) })
                }
                run([() => { 42 }])
                """));
    }


    /**
     * PLAT067-B: a literal outer site is always the admitted I095 inline lowering, so the
     * B-prime frame-native callback region holding the native inner controls is reached through
     * a dynamic outer receiver, whose MISS path keeps the ordinary send and its literal callback.
     */
    @Test
    void inlineFrameNativeEmitsNativeControl() throws Exception {
        var names = runInstructionNames(
                "i092-inline-frame.protos",
                """
                run: (flag, callback, callbacks) => {
                    flag.ifTrue(() => {
                        true.ifTrue(callback)
                        true.ifTrue(...callbacks)
                    })
                }
                run
                """,
                false);

        assertTrue(position(names, "IsCanonicalBooleanOperand") >= 0, names.toString());
        assertTrue(position(names, "GetMethod") >= 0, names.toString());
        // I217: a call's result is complete; no continuation is composed.
        assertFalse(names.contains("yield"), names.toString());
        assertFalse(names.stream().anyMatch(name -> name.contains("PrepareCanonicalIfTrue")));
        assertNoSyntheticIfTrueActivation();

    }


    @Test
    void canonicalAndOverrideExecuteOppositePhysicalBranches() throws Exception {
        var module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        var run = assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i092-branch-definition.protos",
                        // I095-C inlines a proven callback; a
                        // module-binding read is unproven there, so this site
                        // keeps exercising the I092 native/generic branches.
                        """
                        answer: 40
                        run: (receiver) => {
                            receiver.ifTrue(() => {
                                inner: 1
                                answer + inner
                            })
                        }
                        run
                        """,
                        module));

        var root = run.executionPlan().orElseThrow()
                .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        // Count both paths from the first invocation, not after the uncached threshold.
        root.getBytecodeNode().setUncachedThreshold(0);

        assertInteger(41, ProtosTestExecutionSupport.evaluate(
                "i092-branch-true.protos", "run(true)", module));
        assertSame(ProtosNullValue.INSTANCE,
                ProtosTestExecutionSupport.evaluate(
                        "i092-branch-false.protos", "run(false)", module));
        assertInteger(99, ProtosTestExecutionSupport.evaluate(
                "i092-branch-override.protos",
                """
                custom: { ifTrue: (callback) => { 99 } }
                run(custom)
                """,
                module));

        var instructions = root.getBytecodeNode().getInstructionsAsList();
        var names = instructions.stream().map(ProtosInstructionNames::of).toList();
        assertEquals(1L, names.stream().filter(name -> name.contains(
                "IsCanonicalBooleanOperand")).count(), names.toString());
        int classification = position(names, "IsCanonicalBooleanOperand");
        int decision = position(names, "CanonicalControlCondition");
        int materialization = position(names, "MaterializeDeclaredCallback");
        assertTrue(materialization > decision, names.toString());
        int selectedSend = position(names.subList(materialization + 1, names.size()), "GetMethod");
        assertTrue(selectedSend >= 0, names.toString());
        int generic = materialization + 1 + selectedSend;
        assertTrue(decision > classification && generic > materialization, names.toString());
        assertTrue(names.stream().anyMatch(name -> name.contains("CallUnaryMethod")), names.toString());
        var branch = instructions.subList(classification + 1, decision).stream()
                .filter(instruction -> instruction.getName().startsWith("branch.false"))
                .findFirst().orElseThrow();
        int target = branch.getArguments().stream()
                .filter(argument -> argument.getKind() == Instruction.Argument.Kind.BYTECODE_INDEX)
                .findFirst().orElseThrow().asBytecodeIndex();
        assertTrue(target > instructions.get(decision).getBytecodeIndex());
        assertTrue(target <= instructions.get(generic).getBytecodeIndex());
        var profile = branch.getArguments().stream()
                .filter(argument -> argument.getKind() == Instruction.Argument.Kind.BRANCH_PROFILE)
                .findFirst().orElseThrow().asBranchProfile();
        assertTrue(profile.falseCount() > 0, () -> "Canonical hit profile: " + profile);
        assertTrue(profile.trueCount() > 0, () -> "Generic selection profile: " + profile);

    }


    @Test
    void dynamicReceiverSiteSurvivesCanonicalAndOverrideTransitions() throws Exception {
        var module = new ProtosCoreBootstrap()
                .bootstrap(CORE).newModuleActivation();
        assertInstanceOf(
                ProtosClosureValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "i092-dynamic-definition.protos",
                        """
                        run: (receiver) => {
                            receiver.ifTrue(() => { 41 })
                        }
                        run
                        """,
                        module));

        assertInteger(41, ProtosTestExecutionSupport.evaluate(
                "i092-dynamic-true.protos", "run(true)", module));
        assertSame(ProtosNullValue.INSTANCE, ProtosTestExecutionSupport.evaluate(
                "i092-dynamic-false.protos", "run(false)", module));
        for (int i = 0; i < 8; i++) {
            assertInteger(41, ProtosTestExecutionSupport.evaluate(
                    "i092-dynamic-alt-true.protos", "run(true)", module));
            assertSame(ProtosNullValue.INSTANCE, ProtosTestExecutionSupport.evaluate(
                    "i092-dynamic-alt-false.protos", "run(false)", module));
        }
        assertInteger(99, ProtosTestExecutionSupport.evaluate(
                "i092-dynamic-override.protos",
                """
                custom: { ifTrue: (callback) => { 99 } }
                run(custom)
                """,
                module));
        assertInteger(41, ProtosTestExecutionSupport.evaluate(
                "i092-dynamic-true-after.protos", "run(true)", module));
        assertSame(ProtosNullValue.INSTANCE, ProtosTestExecutionSupport.evaluate(
                "i092-dynamic-false-after.protos", "run(false)", module));
    }

    @Test
    void dynamicReceiverUnselectedProducerIsEvaluatedOnce() throws Exception {
        assertInteger(32199, evaluate("""
                trace: () => {
                    count: 0
                    invoked: 0
                    producer: () => {
                        count = count + 1
                        () => {
                            invoked = invoked + 1
                            99
                        }
                    }
                    run: (receiver) => {
                        receiver.ifTrue(producer())
                    }
                    custom: { ifTrue: (callback) => { callback() } }
                    first: run(true)
                    second: run(custom)
                    third: run(false)
                    nullMark: (third === null).ifTrueIfFalse(() => { 1 }, () => { 0 })
                    count * 10000 + invoked * 1000 + first + second + nullMark
                }
                trace()
                """));
    }


    @Test
    void frameNativeSpreadErrorAndCallerProvenance() throws Exception {
        assertInteger(73, evaluate("""
                run: () => {
                    true.ifTrue(() => {
                        false.ifTrue(...17)
                    })
                }
                Error.handle(
                    () => { run() },
                    (caught) => { 73 })
                """));

        assertInteger(74, evaluate("""
                Error.handle(
                    () => { false.ifTrue(...17) },
                    (caught) => { 74 })
                """));

        assertInteger(44, evaluate("""
                run: (callback) => {
                    true.ifTrue(() => {
                        local: 43
                        true.ifTrue(callback)
                        local + 1
                    })
                }
                run(() => { 91 })
                """));
    }

    private static Object evaluate(String source) throws Exception {
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(
                        "i092-compact-boolean.protos",
                        source,
                        new ProtosCoreBootstrap()
                                .bootstrap(CORE)
                                .newModuleActivation());

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "Outcome: " + outcome.state()
                        + " error=" + outcome.error());
        return outcome.value();
    }

    @Test
    void capturedCallbackAndChangingOverrideUseTheSameDynamicSite() throws Exception {
        assertSame(Boolean.TRUE, evaluate("""
                make: () => {
                    x: 0
                    (receiver) => receiver.ifTrue(() => {
                        x = x + 1
                        x
                    })
                }
                run: make()
                custom: { ifTrue: (callback) => callback() }
                first: run(true)
                second: run(custom)
                skipped: run(false)
                custom.ifTrue = (callback) => 77
                replaced: run(custom)
                last: run(true)
                (first == 1) && (second == 2) && (skipped === null) && (replaced == 77) && (last == 3)
                """));
    }

    @Test
    void selectedPhysicalCallbackCanSuspendInsideTaskWithoutRepeatingItsPrefix() throws Exception {
        assertInteger(142, evaluate("""
                run: () => {
                    effects: 0
                    pending: (() => { 42 }).future()
                    callback: () => {
                        effects = effects + 1
                        pending.value()
                    }
                    answer: true.ifTrue(callback)
                    effects * 100 + answer
                }
                run()
                """));
    }

    private static void assertInteger(long expected, Object value) {
        assertEquals(Long.toString(expected), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(value));
    }
}
