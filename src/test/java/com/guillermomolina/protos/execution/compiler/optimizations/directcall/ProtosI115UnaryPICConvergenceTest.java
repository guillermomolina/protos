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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;

/**
 * I115: the unary Closure-call PIC keyed by Closure identity, its explicit
 * megamorphic transition, the single non-capturing Closure materialization
 * and the experimental local Call1 root. Guest results prove that fresh
 * Closures stay distinct, that saturation keeps the generic D013 behavior
 * and that ReturnHome, projection and non-terminal calls keep their rules.
 * Nothing here measures time or depends on compilation.
 */
final class ProtosI115UnaryPICConvergenceTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final int PAST_CACHE_LIMITS = 12;

    private static final String FOCAL = """
            run: () => {
                identity: (value) => { value }
                identity(1)
            }
            """;

    @Test
    void freshLocalClosureUsesUnaryCallAndReturnsValue() throws Exception {
        withCore(module -> {
            evaluate(FOCAL, "i115-pic-focal-define.protos", module);
            ProtosBytecodeRootNode root = runRoot(module);
            RootCallTarget target = root.getCallTarget();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(1, evaluate("run()\n", "i115-pic-focal.protos", module));
            }
            // I115: the shared lowering; the local Closure is a native LOCAL.
            assertSharedUnaryCallRoot(runRoot(module), 1);
            assertTrue(localNames(root).contains("identity"), () -> localNames(root).toString());
            assertSame(root, runRoot(module), "one stable root");
            assertSame(target, runRoot(module).getCallTarget(), "the target is reused");
        });
    }

    @Test
    void freshClosureInstancesRemainDistinct() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    """, "i115-pic-distinct-define.protos", module);
            ProtosClosureValue first = closure("make()\n", module);
            ProtosClosureValue second = closure("make()\n", module);
            ProtosClosureValue third = closure("make()\n", module);
            assertNotSame(first, second);
            assertNotSame(second, third);
            assertNotSame(first, third);
            assertSame(first.definition(), second.definition());
            assertSame(
                    first.preparedExecutionPlanOrNullForRuntime(),
                    second.preparedExecutionPlanOrNullForRuntime());
            assertSame(
                    first.preparedExecutionPlanOrNullForRuntime(),
                    third.preparedExecutionPlanOrNullForRuntime());
            assertSame(
                    Boolean.FALSE,
                    evaluate(
                            "a: make()\nb: make()\na === b\n",
                            "i115-pic-distinct-identity.protos",
                            module));
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(3, evaluate("callOne(make(), 3)\n", "i115-pic-distinct-call.protos", module));
            }
            // Calling them through the PIC neither interns nor reuses them.
            assertNotSame(closure("make()\n", module), closure("make()\n", module));
        });
    }

    /**
     * Fresh Closures of two definitions alternate at one unary call site far
     * past the identity PIC limit. Only results are checked: the definition
     * of the called Closure decides them, never a previously cached object.
     * The internal cache state is verified separately with DSL captures.
     */
    @Test
    void freshFunctionObjectsShareCachedCodeRoot() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeA: () => { (v) => { v } }
                    makeB: () => { (v) => { v + 1 } }
                    callOne: (f, v) => { f(v) }
                    """, "i115-pic-root-define.protos", module);
            ProtosClosureValue a1 = closure("makeA()\n", module);
            ProtosClosureValue a2 = closure("makeA()\n", module);
            ProtosClosureValue b1 = closure("makeB()\n", module);
            ProtosClosureValue b2 = closure("makeB()\n", module);
            assertNotSame(a1, a2);
            assertNotSame(b1, b2);
            assertSame(a1.definition(), a2.definition());
            assertSame(b1.definition(), b2.definition());
            assertNotSame(a1.definition(), b1.definition());
            assertSame(
                    a1.preparedExecutionPlanOrNullForRuntime(),
                    a2.preparedExecutionPlanOrNullForRuntime());
            assertSame(
                    b1.preparedExecutionPlanOrNullForRuntime(),
                    b2.preparedExecutionPlanOrNullForRuntime());

            for (int i = 0; i < 4 * PAST_CACHE_LIMITS; i++) {
                assertInteger(i, evaluate(
                        "callOne(makeA(), " + i + ")\n",
                        "i115-pic-root-a.protos",
                        module));
                assertInteger(i + 1, evaluate(
                        "callOne(makeB(), " + i + ")\n",
                        "i115-pic-root-b.protos",
                        module));
            }
            // After saturation, each definition still decides its result.
            assertInteger(10, evaluate("callOne(makeA(), 10)\n", "i115-pic-root-a-after.protos", module));
            assertInteger(11, evaluate("callOne(makeB(), 10)\n", "i115-pic-root-b-after.protos", module));
        });
    }

    /**
     * A single unary call site sees fresh Closures with distinct lexical
     * captures, but one shared execution target per source definition.
     * Saturating the identity PIC must never retain a previous Closure's
     * captures when the secondary target PIC invokes the next one.
     */
    @Test
    void secondaryTargetPicPreservesCurrentClosureAndDistinctTargets() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeA: (offset) => { (value) => { value + offset } }
                    makeB: (offset) => { (value) => { offset - value } }
                    callOne: (f, value) => { f(value) }
                    """, "i115-pic-target-define.protos", module);

            ProtosClosureValue a1 = closure("makeA(2)\n", module);
            ProtosClosureValue a2 = closure("makeA(9)\n", module);
            ProtosClosureValue b1 = closure("makeB(100)\n", module);
            assertNotSame(a1, a2);
            assertNotSame(a1, b1);
            assertSame(
                    a1.preparedExecutionPlanOrNullForRuntime(),
                    a2.preparedExecutionPlanOrNullForRuntime());
            assertNotSame(
                    a1.preparedExecutionPlanOrNullForRuntime(),
                    b1.preparedExecutionPlanOrNullForRuntime());
            assertSame(
                    a1.preparedExecutionPlanOrNullForRuntime()
                            .bytecodeActivationTargetForComposition(),
                    a2.preparedExecutionPlanOrNullForRuntime()
                            .bytecodeActivationTargetForComposition());

            for (int i = 0; i < 4 * PAST_CACHE_LIMITS; i++) {
                assertInteger(i + 7, evaluate(
                        "callOne(makeA(" + i + "), 7)\n",
                        "i115-pic-target-a.protos", module));
                assertInteger(93 + i, evaluate(
                        "callOne(makeB(" + (100 + i) + "), 7)\n",
                        "i115-pic-target-b.protos", module));
            }
        });
    }

    /**
     * The primitive-closure-call program: every run() creates a fresh local
     * identity Closure and calls it once. Far past every identity cache limit
     * the single CallUnaryMethod keeps returning 1, the fresh Closures share
     * one body target, and each invocation reads its own lexical captures.
     */
    @Test
    void primitiveClosureCallReusesTheBodyTargetAcrossFreshClosures() throws Exception {
        withCore(module -> {
            evaluate(FOCAL, "primitive-closure-call-define.protos", module);
            evaluate("""
                    makeIdentity: () => {
                        identity: (value) => { value }
                        identity
                    }
                    makeOffset: (seed) => {
                        identity: (value) => { value + seed }
                        identity
                    }
                    callOne: (f, value) => { f(value) }
                    """, "primitive-closure-call-companions.protos", module);
            ProtosBytecodeRootNode root = runRoot(module);
            for (int i = 0; i < 4 * PAST_CACHE_LIMITS; i++) {
                assertInteger(1, evaluate("run()\n", "primitive-closure-call.protos", module));
            }
            assertSharedUnaryCallRoot(runRoot(module), 1);
            assertSame(root, runRoot(module), "one stable run root");

            ProtosClosureValue first = closure("makeIdentity()\n", module);
            ProtosClosureValue second = closure("makeIdentity()\n", module);
            assertNotSame(first, second, "every evaluation creates a distinct Closure");
            assertSame(first.definition(), second.definition());
            assertSame(
                    first.preparedExecutionPlanOrNullForRuntime()
                            .bytecodeActivationTargetForComposition(),
                    second.preparedExecutionPlanOrNullForRuntime()
                            .bytecodeActivationTargetForComposition(),
                    "the identity body target is reused");

            for (int i = 0; i < 4 * PAST_CACHE_LIMITS; i++) {
                assertInteger(1 + i, evaluate("callOne(makeOffset(" + i + "), 1)\n",
                        "primitive-closure-call-captures.protos", module));
            }
        });
    }

    /**
     * Two Closures of one definition capturing different values alternate at
     * one call site after the identity cache is saturated: each result
     * depends on the Closure received by that invocation, never on the first
     * Closure the PIC observed.
     */
    @Test
    void sharedTargetPicAlternatesCapturesAfterSaturation() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeA: (offset) => { (value) => { value + offset } }
                    callOne: (f, value) => { f(value) }
                    low: makeA(2)
                    high: makeA(9)
                    """, "shared-target-alternation-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7 + i, evaluate("callOne(makeA(" + i + "), 7)\n",
                        "shared-target-alternation-saturate.protos", module));
            }
            for (int i = 0; i < 2 * PAST_CACHE_LIMITS; i++) {
                assertInteger(9, evaluate("callOne(low, 7)\n",
                        "shared-target-alternation-low.protos", module));
                assertInteger(16, evaluate("callOne(high, 7)\n",
                        "shared-target-alternation-high.protos", module));
            }
        });
    }

    /*
     * Source Closures take the direct function entry only while ordinary
     * `call` lookup would select the canonical Object.call; a nearer local
     * `call` slot is selected instead (CALLABLES.md, D013). The former
     * I115 divergence is closed by owner decision.
     */
    @Test
    void megamorphicUnaryCallDispatchesSourceFunctions() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    overridden: make()
                    overridden.call: (value) => { 100 + value }
                    """, "i115-pic-mega-define.protos", module);
            assertInteger(5, evaluate("callOne(make(), 5)\n", "i115-pic-mega-before.protos", module));
            // Distinct canonical instances only, until past the PIC limit.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(i, evaluate("callOne(make(), " + i + ")\n", "i115-pic-mega-saturate.protos", module));
            }
            // D013: the nearer local call slot is selected by ordinary lookup.
            ProtosClosureValue overridden = closure("overridden\n", module);
            assertTrue(overridden.hasLocalCallSlotForRuntime(), "the override is installed");
            assertInteger(105, evaluate("callOne(overridden, 5)\n", "i115-pic-mega-after-override.protos", module));
            assertSame(
                    closure("make()\n", module).preparedExecutionPlanOrNullForRuntime(),
                    overridden.preparedExecutionPlanOrNullForRuntime(),
                    "the override keeps the source function's execution plan");
            assertInteger(5, evaluate("callOne(make(), 5)\n", "i115-pic-mega-after.protos", module));
        });
    }

    /*
     * Source Closures take the direct function entry only while ordinary
     * `call` lookup would select the canonical Object.call; a nearer local
     * `call` slot is selected instead (CALLABLES.md, D013). The former
     * I115 divergence is closed by owner decision.
     *
     * The argument is evaluated before dispatch (arm runs exactly once per
     * call and installs the override), so the installed override is the
     * selected `call` behavior of that very invocation.
     */
    @Test
    void unaryCallEvaluatesArgumentBeforeSourceFunctionDispatch() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    make: () => { (value) => { value } }
                    late: make()
                    plain: () => { 7 }
                    arm: () => {
                        armProbe()
                        late.call: (value) => { 100 + value }
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    """, "i115-pic-argument-define.protos", module);
            // Warm the direct entry for the very instance that is later armed.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callWith(late, plain)\n", "i115-pic-argument-warm.protos", module));
            }
            for (int round = 0; round < 2; round++) {
                int before = armed[0];
                assertInteger(107, evaluate("callWith(late, arm)\n", "i115-pic-argument-arm.protos", module));
                assertEquals(before + 1, armed[0], "the argument expression ran exactly once");
                assertTrue(closure("late\n", module).hasLocalCallSlotForRuntime(),
                        "argument evaluation installed the override");
                evaluate("late.removeSlot(\"call\")\n", "i115-pic-argument-remove.protos", module);
                assertFalse(closure("late\n", module).hasLocalCallSlotForRuntime());
                assertInteger(7, evaluate("callWith(late, plain)\n", "i115-pic-argument-plain.protos", module));
            }
        });
    }

    /*
     * The canonical selection is specialized on the Closure's cached Shape.
     * A Shape without `call` keeps the identity-keyed direct entry; creating
     * or removing `call` changes the Shape and is selected on the next call.
     */
    @Test
    void shapeAdmittedCallSiteStaysDirectThenFollowsLocalCallChanges() throws Exception {
        withCore(module -> {
            assertTrue(ProtosFunctionCallDispatchers.isSingleContext(),
                    "the identity tier fixture uses an implicit single-Context Engine");
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    target: make()
                    """, "shape-admission-define.protos", module);
            ProtosClosureValue target = closure("target\n", module);
            assertFalse(target.hasLocalCallSlotForRuntime());
            // Only the cached interpreter quickens the call instruction.
            rootOf("callOne\n", module).getBytecodeNode().setUncachedThreshold(0);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(target, 7)\n", "shape-admission-warm.protos", module));
            }
            assertSame(target, closure("target\n", module), "the warmed Closure keeps its identity");
            assertUnaryInstruction(rootOf("callOne\n", module), "c.CallUnaryMethod$CallCachedClosure");
            assertTrue(ProtosI115BDeferredCallerTest.siteTargets(rootOf("callOne\n", module))
                    .stream().anyMatch(call -> call == ProtosClosureCallPreparation.functionCallTarget(
                            target, ProtosLanguageContext.current())),
                    "the cached identity site contains a direct call to the actual Closure target");

            for (int round = 0; round < 2; round++) {
                evaluate("target.call: (value) => { 100 + value }\n", "shape-admission-install.protos", module);
                assertTrue(target.hasLocalCallSlotForRuntime());
                assertInteger(107, evaluate("callOne(target, 7)\n", "shape-admission-override.protos", module));
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    assertInteger(107, evaluate("callOne(target, 7)\n", "shape-admission-rewarm-installed.protos",
                            module));
                }
                assertSame(target, closure("target\n", module), "the overridden Closure keeps its identity");
                // Entering the generic path must not permanently degrade the site.
                evaluate("target.removeSlot(\"call\")\n", "shape-admission-remove.protos", module);
                assertFalse(target.hasLocalCallSlotForRuntime());
                assertInteger(7, evaluate("callOne(target, 7)\n", "shape-admission-restored.protos", module));
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    assertInteger(7, evaluate("callOne(target, 7)\n", "shape-admission-rewarm-removed.protos",
                            module));
                }
                assertSame(target, closure("target\n", module), "the rewarmed Closure keeps its identity");
                // A site that observed both selections uses the grouped quickening.
                List<String> unaryNames = rootOf("callOne\n", module).getBytecodeNode()
                        .getInstructionsAsList().stream()
                        .map(Instruction::getName)
                        .filter(name -> isInstruction(name, "c.CallUnaryMethod"))
                        .toList();
                assertEquals(1, unaryNames.size(), unaryNames.toString());
                String grouped = unaryNames.get(0);
                assertNotEquals("c.CallUnaryMethod", grouped, "the site stays quickened");
                assertTrue(grouped.startsWith("c.CallUnaryMethod$"), grouped);
                List<String> members = List.of(
                        grouped.substring("c.CallUnaryMethod$".length()).split("#"));
                assertTrue(members.contains("CallCachedClosure"), grouped);
                assertTrue(members.contains("Call"), grouped);
            }
        });
    }

    /*
     * One warmed unary site observes every `call` selection transition of
     * the same Closure: inherited, custom, local standard, same-Shape custom,
     * removal, re-entry into direct dispatch after the generic path, PIC
     * saturation by same-definition Closures with distinct Shapes, a
     * replacement during argument evaluation and a non-callable selection.
     * Every argument runs exactly once and the grouped quickening is kept.
     */
    @Test
    void warmedUnarySiteFollowsEveryCallSelectionTransition() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    makeA: (offset) => { (value) => { value + offset } }
                    target: makeA(0)
                    plain: () => {
                        armProbe()
                        7
                    }
                    swap: () => {
                        armProbe()
                        target.call = (value) => { 300 + value }
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    """, "transition-site-define.protos", module);
            ProtosClosureValue target = closure("target\n", module);
            ProtosClosureValue custom = closure("(value) => { 100 + value }\n", module);
            ProtosClosureValue other = closure("(value) => { 200 + value }\n", module);
            Object standardCall = com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject()
                    .readLocalSlot("call").orElseThrow();
            rootOf("callWith\n", module).getBytecodeNode().setUncachedThreshold(0);
            java.util.function.LongConsumer once = expected -> {
                int before = armed[0];
                assertInteger(expected, evaluate("callWith(target, plain)\n",
                        "transition-site-call.protos", module));
                assertEquals(before + 1, armed[0], "the argument ran exactly once");
            };

            // Canonical Closure without a local `call`.
            assertFalse(target.hasLocalCallSlotForRuntime());
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                once.accept(7);
            }
            assertUnaryInstruction(rootOf("callWith\n", module), "c.CallUnaryMethod$CallCachedClosure");

            for (int round = 0; round < 2; round++) {
                // Creating a custom `call`.
                target.createLocalSlot("call", custom);
                var withCall = target.getShape();
                once.accept(107);
                // Restoring the standard Object.call locally.
                target.assignLocalSlot("call", standardCall);
                assertSame(withCall, target.getShape());
                once.accept(7);
                // Replacing with a custom `call` without a Shape change.
                target.assignLocalSlot("call", other);
                assertSame(withCall, target.getShape());
                once.accept(207);
                // Replacement during argument evaluation is selected.
                target.assignLocalSlot("call", standardCall);
                int before = armed[0];
                assertInteger(307, evaluate("callWith(target, swap)\n",
                        "transition-site-swap.protos", module));
                assertEquals(before + 1, armed[0], "the argument ran exactly once");
                assertSame(withCall, target.getShape());
                // A non-callable selection raises the ordinary Error.
                target.assignLocalSlot("call", 5L);
                assertThrows(RuntimeException.class, () -> evaluate("callWith(target, plain)\n",
                        "transition-site-not-callable.protos", module));
                // Removal restores the inherited selection and direct dispatch.
                target.removeLocalSlot("call");
                assertFalse(target.hasLocalCallSlotForRuntime());
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    once.accept(7);
                }
                assertSame(target, closure("target\n", module), "the Closure keeps its identity");
            }

            // Saturation with same-definition Closures of distinct Shapes.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                evaluate("s" + i + ": makeA(" + i + ")\ns" + i + ".tag" + i + ": " + i + "\n",
                        "transition-site-saturate-define.protos", module);
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                ProtosClosureValue each = closure("s" + i + "\n", module);
                assertSame(target.definition(), each.definition());
                int before = armed[0];
                assertInteger(7 + i, evaluate("callWith(s" + i + ", plain)\n",
                        "transition-site-saturate.protos", module));
                assertEquals(before + 1, armed[0], "the argument ran exactly once");
            }
            once.accept(7);
            target.createLocalSlot("call", custom);
            once.accept(107);
            target.removeLocalSlot("call");
            once.accept(7);

            // The site stays quickened through the grouped instruction.
            List<String> unaryNames = rootOf("callWith\n", module).getBytecodeNode()
                    .getInstructionsAsList().stream()
                    .map(Instruction::getName)
                    .filter(name -> isInstruction(name, "c.CallUnaryMethod"))
                    .toList();
            assertEquals(1, unaryNames.size(), unaryNames.toString());
            String grouped = unaryNames.get(0);
            assertNotEquals("c.CallUnaryMethod", grouped, "the site stays quickened");
            assertTrue(grouped.startsWith("c.CallUnaryMethod$"), grouped);
            List<String> members = List.of(
                    grouped.substring("c.CallUnaryMethod$".length()).split("#"));
            assertTrue(members.contains("Call"), grouped);
        });
    }

    /*
     * More than three Shapes at one unary call site, mixing canonical
     * Closures and Closures with a local `call`. Only selection, single
     * argument evaluation and a later canonical call are asserted; a
     * saturated site is not required to return to a monomorphic state.
     */
    @Test
    void saturatedShapeCallSiteKeepsSelectionAndSingleArgumentEvaluation() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    make: () => { (value) => { value } }
                    canonical: make()
                    tagged: make()
                    tagged.tag: 1
                    custom: make()
                    custom.call: (value) => { 100 + value }
                    taggedCustom: make()
                    taggedCustom.tag: 2
                    taggedCustom.call: (value) => { 200 + value }
                    marked: make()
                    marked.mark: 3
                    marked.tag: 4
                    arg: () => {
                        armProbe()
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    """, "shape-saturation-define.protos", module);
            assertFalse(closure("canonical\n", module).hasLocalCallSlotForRuntime());
            assertFalse(closure("tagged\n", module).hasLocalCallSlotForRuntime());
            assertTrue(closure("custom\n", module).hasLocalCallSlotForRuntime());
            assertTrue(closure("taggedCustom\n", module).hasLocalCallSlotForRuntime());
            assertFalse(closure("marked\n", module).hasLocalCallSlotForRuntime());
            String[] names = {"canonical", "tagged", "custom", "taggedCustom", "marked"};
            long[] expected = {7, 7, 107, 207, 7};
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                for (int k = 0; k < names.length; k++) {
                    int before = armed[0];
                    assertInteger(expected[k], evaluate("callWith(" + names[k] + ", arg)\n",
                            "shape-saturation-" + names[k] + ".protos", module));
                    assertEquals(before + 1, armed[0], names[k] + ": the argument ran exactly once");
                }
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                int before = armed[0];
                assertInteger(7, evaluate("callWith(canonical, arg)\n", "shape-saturation-return.protos", module));
                assertInteger(7, evaluate("callWith(make(), arg)\n", "shape-saturation-fresh.protos", module));
                assertEquals(before + 2, armed[0], "each argument ran exactly once");
            }
        });
    }

    /*
     * A stable Shape does not make the value of a present `call` slot
     * immutable: reassigning it must be observed by the next call.
     */
    @Test
    void reassignedLocalCallWithStableShapeIsSelected() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    custom: make()
                    custom.call: (value) => { 100 + value }
                    """, "shape-reassign-define.protos", module);
            ProtosClosureValue custom = closure("custom\n", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(107, evaluate("callOne(custom, 7)\n", "shape-reassign-warm.protos", module));
            }
            var shape = custom.getShape();
            evaluate("custom.call = (value) => { 200 + value }\n", "shape-reassign-assign.protos", module);
            assertSame(shape, custom.getShape(), "assigning a present slot keeps the Shape");
            assertInteger(207, evaluate("callOne(custom, 7)\n", "shape-reassign-after.protos", module));

            Object standardCall = com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject()
                    .readLocalSlot("call").orElseThrow();
            custom.assignLocalSlot("call", standardCall);
            assertSame(shape, custom.getShape());
            assertInteger(7, evaluate("callOne(custom, 7)\n", "shape-reassign-standard.protos", module));
            evaluate("custom.call = (value) => { 300 + value }\n", "shape-reassign-again.protos", module);
            assertSame(shape, custom.getShape());
            assertInteger(307, evaluate("callOne(custom, 7)\n", "shape-reassign-final.protos", module));
        });
    }

    /*
     * Every distinct Closure of one definition passes the same unary site
     * through inherited, local custom, local standard, same-Shape custom,
     * removed and inherited `call` selections, past the identity and
     * prepared-target cache limits; the selected behavior is observed after
     * every transition.
     */
    @Test
    void canonicalCallShapeTransitionsPreservePicConvergence() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeA: (offset) => { (value) => { value + offset } }
                    callOne: (f, value) => { f(value) }
                    custom: (value) => { 100 + value }
                    other: (value) => { 200 + value }
                    """, "shape-transitions-define.protos", module);
            ProtosClosureValue custom = closure("custom\n", module);
            ProtosClosureValue other = closure("other\n", module);
            Object standardCall = com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject()
                    .readLocalSlot("call").orElseThrow();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                evaluate("f" + i + ": makeA(" + i + ")\n", "shape-transitions-make.protos", module);
            }
            ProtosClosureValue first = closure("f0\n", module);
            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    String name = "f" + i;
                    String call = "callOne(" + name + ", 7)\n";
                    ProtosClosureValue f = closure(name + "\n", module);
                    assertSame(first.definition(), f.definition());

                    assertInteger(7 + i, evaluate(call, "shape-transitions-inherited.protos", module));

                    f.createLocalSlot("call", custom);
                    assertInteger(107, evaluate(call, "shape-transitions-custom.protos", module));

                    f.assignLocalSlot("call", standardCall);
                    var shape = f.getShape();
                    assertInteger(7 + i, evaluate(call, "shape-transitions-standard.protos", module));

                    f.assignLocalSlot("call", other);
                    assertSame(shape, f.getShape(), "assigning a present slot keeps the Shape");
                    assertInteger(207, evaluate(call, "shape-transitions-same-shape.protos", module));

                    f.removeLocalSlot("call");
                    assertFalse(f.hasLocalCallSlotForRuntime());
                    assertInteger(7 + i, evaluate(call, "shape-transitions-removed.protos", module));
                    assertInteger(7 + i, evaluate(call, "shape-transitions-inherited-again.protos", module));
                }
            }
        });
    }

    /*
     * Two Closures of one definition share the prepared plan; only the one
     * with a local `call` selects it, and captures and identities stay
     * per instance at one call site.
     */
    @Test
    void sameDefinitionClosuresKeepTheirOwnCallSelectionAtOneSite() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeA: (offset) => { (value) => { value + offset } }
                    callOne: (f, value) => { f(value) }
                    low: makeA(2)
                    high: makeA(9)
                    high.call: (value) => { 100 + value }
                    """, "shape-siblings-define.protos", module);
            ProtosClosureValue low = closure("low\n", module);
            ProtosClosureValue high = closure("high\n", module);
            assertNotSame(low, high);
            assertSame(low.definition(), high.definition());
            assertSame(low.preparedExecutionPlanOrNullForRuntime(),
                    high.preparedExecutionPlanOrNullForRuntime());
            for (int i = 0; i < 2 * PAST_CACHE_LIMITS; i++) {
                assertInteger(9, evaluate("callOne(low, 7)\n", "shape-siblings-low.protos", module));
                assertInteger(107, evaluate("callOne(high, 7)\n", "shape-siblings-high.protos", module));
            }
            evaluate("high.removeSlot(\"call\")\n", "shape-siblings-remove.protos", module);
            assertInteger(16, evaluate("callOne(high, 7)\n", "shape-siblings-restored.protos", module));
            assertInteger(9, evaluate("callOne(low, 7)\n", "shape-siblings-low-after.protos", module));
            assertSame(low, closure("low\n", module));
            assertSame(high, closure("high\n", module));
        });
    }

    /*
     * Argument evaluation that replaces the value of an existing `call`
     * slot (same Shape) is observed by that very invocation, and the
     * argument expression runs exactly once.
     */
    @Test
    void argumentEvaluationReplacingLocalCallValueIsSelected() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    make: () => { (value) => { value } }
                    late: make()
                    late.call: (value) => { 100 + value }
                    plain: () => { 7 }
                    swap: () => {
                        armProbe()
                        late.call = (value) => { 200 + value }
                        7
                    }
                    reset: () => {
                        late.call = (value) => { 100 + value }
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    """, "shape-argument-replace-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(107, evaluate("callWith(late, plain)\n", "shape-argument-replace-warm.protos", module));
            }
            for (int round = 0; round < 2; round++) {
                int before = armed[0];
                assertInteger(207, evaluate("callWith(late, swap)\n", "shape-argument-replace-swap.protos", module));
                assertEquals(before + 1, armed[0], "the argument expression ran exactly once");
                assertInteger(107, evaluate("callWith(late, reset)\n", "shape-argument-replace-reset.protos", module));
            }
        });
    }

    /*
     * The canonical -> local `call` -> canonical transition at call sites of
     * every other arity (CALL0, CALL2, CALL3, CALL4 and varargs). Only
     * selection, identity and single argument evaluation are asserted.
     */
    @Test
    void otherAritiesFollowLocalCallChangesAndEvaluateArgumentsOnce() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    arg: () => {
                        armProbe()
                        1
                    }
                    t0: () => { 7 }
                    t2: (a, b) => { a + b }
                    t3: (a, b, c) => { a + b + c }
                    t4: (a, b, c, d) => { a + b + c + d }
                    t5: (a, b, c, d, e) => { a + b + c + d + e }
                    call0: (f, g) => {
                        g()
                        f()
                    }
                    call2: (f, g) => { f(g(), g()) }
                    call3: (f, g) => { f(g(), g(), g()) }
                    call4: (f, g) => { f(g(), g(), g(), g()) }
                    call5: (f, g) => { f(g(), g(), g(), g(), g()) }
                    """, "arity-transition-define.protos", module);
            String[] targets = {"t0", "t2", "t3", "t4", "t5"};
            String[] sites = {"call0", "call2", "call3", "call4", "call5"};
            String[] overrides = {
                    "() => { 100 }",
                    "(a, b) => { 100 + a + b }",
                    "(a, b, c) => { 100 + a + b + c }",
                    "(a, b, c, d) => { 100 + a + b + c + d }",
                    "(a, b, c, d, e) => { 100 + a + b + c + d + e }"
            };
            long[] canonical = {7, 2, 3, 4, 5};
            int[] evaluations = {1, 2, 3, 4, 5};
            for (int k = 0; k < targets.length; k++) {
                String call = sites[k] + "(" + targets[k] + ", arg)\n";
                String name = "arity-transition-" + sites[k];
                ProtosClosureValue target = closure(targets[k] + "\n", module);
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    int before = armed[0];
                    assertInteger(canonical[k], evaluate(call, name + "-warm.protos", module));
                    assertEquals(before + evaluations[k], armed[0], name + ": each argument ran once");
                }
                for (int round = 0; round < 2; round++) {
                    evaluate(targets[k] + ".call: " + overrides[k] + "\n", name + "-install.protos", module);
                    assertTrue(target.hasLocalCallSlotForRuntime());
                    for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                        int before = armed[0];
                        assertInteger(100 + canonical[k] - (k == 0 ? 7 : 0),
                                evaluate(call, name + "-override.protos", module));
                        assertEquals(before + evaluations[k], armed[0], name + ": each argument ran once");
                    }
                    evaluate(targets[k] + ".removeSlot(\"call\")\n", name + "-remove.protos", module);
                    assertFalse(target.hasLocalCallSlotForRuntime());
                    for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                        int before = armed[0];
                        assertInteger(canonical[k], evaluate(call, name + "-restored.protos", module));
                        assertEquals(before + evaluations[k], armed[0], name + ": each argument ran once");
                    }
                    assertSame(target, closure(targets[k] + "\n", module), name + ": identity is kept");
                }
            }
        });
    }

    private static void assertUnaryInstruction(ProtosBytecodeRootNode root, String expected) {
        List<String> unaryNames = root.getBytecodeNode().getInstructionsAsList().stream()
                .map(Instruction::getName)
                .filter(name -> isInstruction(name, "c.CallUnaryMethod"))
                .toList();
        assertEquals(1, unaryNames.size(), unaryNames.toString());
        assertEquals(expected, unaryNames.get(0));
    }

    /**
     * Each evaluation calls a fresh {@code f} whose {@code ^} targets the
     * observable ReturnHome captured from its enclosing invocation, so the
     * call sites run uncached first and then past the identity PIC limit.
     * The {@code f} invocation must not capture or complete that home; the
     * enclosing invocation that owns it must capture the return by identity,
     * terminal and non-terminal.
     */
    @Test
    void observableReturnHomeWorksAcrossDirectAndMegamorphicDispatch() throws Exception {
        withCore(module -> {
            evaluate("""
                    earlyTerminal: (v) => {
                        f: (x) => { ^ x + 1 }
                        f(v)
                    }

                    earlyInner: (v) => {
                        f: (x) => { ^ x + 1 }
                        f(v)
                        0
                    }
                    """, "i115-pic-observable-home-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(5, evaluate(
                        "earlyTerminal(4)\n", "i115-pic-observable-home-terminal.protos", module));
                assertInteger(5, evaluate(
                        "earlyInner(4)\n", "i115-pic-observable-home-inner.protos", module));
            }
        });
    }

    /*
     * Source Closures take the direct function entry only while ordinary
     * `call` lookup would select the canonical Object.call; a nearer local
     * `call` slot is selected instead (CALLABLES.md, D013). The former
     * I115 divergence is closed by owner decision.
     */
    @Test
    void projectionAndReturnHomeRemainValidWithSourceFunctionDispatch() throws Exception {
        withCore(module -> {
            evaluate("""
                    earlyTerminal: (v) => {
                        f: (x) => { ^ x + 1 }
                        f(v)
                    }
                    earlyInner: (v) => {
                        f: (x) => { ^ x + 1 }
                        f(v)
                        0
                    }
                    nonTerminal: () => {
                        identity: (value) => { value }
                        identity(1) + 1
                    }
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    projected: make()
                    overridden: make()
                    overridden.call: (value) => { 100 + value }
                    """, "i115-pic-fallback-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                // Observable ReturnHome, terminal and non-terminal.
                assertInteger(5, evaluate("earlyTerminal(4)\n", "i115-pic-home-terminal.protos", module));
                assertInteger(5, evaluate("earlyInner(4)\n", "i115-pic-home-inner.protos", module));
                // Non-terminal unary call.
                assertInteger(2, evaluate("nonTerminal()\n", "i115-pic-non-terminal.protos", module));
            }
            // Warm the unary call site with projected; no override has run there.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(projected, 7)\n", "i115-pic-projected-warm.protos", module));
            }

            // A Closure that starts requiring a Context-local projection
            // invalidates its entry instead of running the old target.
            closure("projected\n", module).detachExecutionPlanForGlobalPublicationForRuntime();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(projected, 7)\n", "i115-pic-projected.protos", module));
            }

            // D013: a local call override is selected by ordinary lookup.
            assertInteger(107, evaluate("callOne(overridden, 7)\n", "i115-pic-generic.protos", module));

            // I115: every root shares the one lowering: one CallUnaryMethod per
            // unary call site and no separate callee-context path.
            assertSharedUnaryCallRoot(rootOf("earlyTerminal\n", module), 1);
            assertSharedUnaryCallRoot(rootOf("earlyInner\n", module), 1);
            // `identity(1) + 1`: one unary call site; the fused NumberAdd
            // dispatches a redefined `+` itself, without a separate guard or send.
            ProtosBytecodeRootNode nonTerminalRoot = rootOf("nonTerminal\n", module);
            assertSharedUnaryCallRoot(nonTerminalRoot, 1);
            List<String> nonTerminalNames = nonTerminalRoot.getBytecodeNode()
                    .getInstructionsAsList().stream().map(Instruction::getName).toList();
            assertTrue(nonTerminalNames.stream()
                            .noneMatch(name -> isInstruction(name, "c.IsStandardNumericSelection")),
                    nonTerminalNames::toString);
            assertTrue(nonTerminalNames.stream()
                            .anyMatch(name -> isInstruction(name, "c.NumberAdd")),
                    nonTerminalNames::toString);
            assertTrue(nonTerminalNames.stream()
                            .anyMatch(name -> isInstruction(name, "c.NumberAdd")),
                    nonTerminalNames::toString);
            assertSharedUnaryCallRoot(rootOf("callOne\n", module), 1);
            assertTrue(localNames(rootOf("earlyTerminal\n", module)).contains("f"));
            assertTrue(localNames(rootOf("nonTerminal\n", module)).contains("identity"));
        });
    }

    /**
     * A Closure created in one Polyglot Context is invoked through the unary
     * call site of another, both with separate Engines and with a shared
     * Engine. Separate Engines require a destination-language projection; compatible Contexts
     * of one Engine reuse their language-owned executable.
     */
    @Test
    void foreignContextClosureIsCalledThroughTheEnteredContextProjection() throws Exception {
        try (Harness origin = new Harness(null);
                Harness receiver = new Harness(null)) {
            assertForeignUnaryCall(origin, receiver, false);
        }
        try (Engine engine = Engine.create();
                Harness origin = new Harness(engine);
                Harness receiver = new Harness(engine)) {
            assertForeignUnaryCall(origin, receiver, true);
        }
    }

    @Test
    void unaryCallQuickensByClosureIdentityThenBySharedPreparedTarget()
            throws Exception {
        withCore(module -> {
            evaluate(FOCAL, "i115-identity-quickening-define.protos", module);
            ProtosBytecodeRootNode root = runRoot(module);

            int specializedSnapshots = 0;
            int preparedSnapshots = 0;

            for (int i = 1; i <= 101; i++) {
                assertInteger(
                        1,
                        evaluate(
                                "run()\n",
                                "i115-identity-quickening-call.protos",
                                module));

                {
                    List<String> unaryNames =
                            root.getBytecodeNode()
                                    .getInstructionsAsList()
                                    .stream()
                                    .map(Instruction::getName)
                                    .filter(name -> isInstruction(
                                            name, "c.CallUnaryMethod"))
                                    .toList();

                    assertEquals(1, unaryNames.size(), unaryNames.toString());

                    String expected = i <= 4
                            ? "c.CallUnaryMethod$CallCachedClosure"
                            : "c.CallUnaryMethod$CallPreparedTarget";

                    assertEquals(
                            expected,
                            unaryNames.get(0),
                            "Unexpected unary quickening state after call " + i);

                    if (i <= 4) {
                        specializedSnapshots++;
                    } else {
                        preparedSnapshots++;
                    }
                }
            }

            assertEquals(4, specializedSnapshots);
            assertEquals(97, preparedSnapshots);
        });
    }

    @Test
    void unaryCallBytecodeShapeRemainsDirect() throws Exception {
        withCore(module -> {
            evaluate(FOCAL, "i115-pic-shape-define.protos", module);
            assertInteger(1, evaluate("run()\n", "i115-pic-shape.protos", module));
            ProtosBytecodeRootNode root = runRoot(module);
            List<String> names =
                    root.getBytecodeNode().getInstructionsAsList().stream()
                            .map(Instruction::getName)
                            .toList();

            // Real instruction names; a quickened form adds a '$' suffix.
            List<String> forbidden = List.of(
                    "c.CreateCurrentFrameLocal",
                    "c.ReadRootFrameLocal",
                    "c.MaterializePrimitiveNumericCarrier",
                    "c.GetMethod",
                    "c.CallBinaryMethod",
                    "c.CallNilaryMethod",
                    "c.CallVarargsMethod");
            for (String name : names) {
                for (String operation : forbidden) {
                    assertFalse(isInstruction(name, operation), names.toString());
                }
            }

            // The focal operations appear in order; structural and
            // instrumentation instructions may lie between them.
            List<String> expected = List.of(
                    "c.MaterializeCurrentClosure",
                    "store.local",
                    "load.local",
                    "c.CallUnaryMethod",
                    "return");
            int next = 0;
            for (String name : names) {
                if (next < expected.size() && isInstruction(name, expected.get(next))) {
                    next++;
                }
            }
            assertEquals(expected.size(), next, names.toString());
            assertEquals(
                    1,
                    names.stream().filter(name -> isInstruction(name, "c.CallUnaryMethod")).count(),
                    names.toString());
        });
    }

    /* Retired experimental callee-context / compact-root operations. */
    private static final List<String> RETIRED = List.of(
            "c.InvokeClosureOneTail",
            "c.InvokeExperimentalClosureOneTail",
            "c.InvokeStaticClosureOneTail",
            "c.ExperimentalLongArgument0",
            "c.CopyArguments",
            "c.CreateCurrentFrameLocal",
            "c.ReadRootFrameLocal",
            "c.InstallFrameLexicalAuthority");

    /*
     * I115 (replaces the retired callee-context classification): a root of
     * the single Bytecode DSL lowering with exactly {@code calls} unary call
     * sites, each the shared CallUnaryMethod, and none of the retired
     * experimental callee-context operations.
     */
    /**
     * A Task-free unary callee keeps its exact target and results through
     * the identity PIC, the shared prepared-target PIC and the megamorphic
     * transition; an Object.call override is still selected; a new exact
     * caller need withdraws the omission and the next calls keep their
     * results and Task-free callers stay unpublished.
     */
    @Test
    void taskFreeUnaryCalleeConvergesAndYieldsToNewCallerNeeds() throws Exception {
        withCore(module -> {
            evaluate(FOCAL, "i115-task-free-define.protos", module);
            evaluate("""
                    makeIdentity: () => { (value) => { value } }
                    makeOffset: (seed) => { (value) => { value + seed } }
                    callOne: (f, value) => { f(value) }
                    overridden: makeIdentity()
                    overridden.call: (value) => { 100 + value }
                    """, "i115-task-free-companions.protos", module);
            ProtosClosureValue sample = closure("makeIdentity()\n", module);
            RootCallTarget target = sample.preparedExecutionPlanOrNullForRuntime()
                    .bytecodeActivationTargetForComposition();
            ProtosBytecodeRootNode callee = (ProtosBytecodeRootNode) target.getRootNode();
            assertTrue(callee.taskObservationProvenAbsent());
            assertTrue(callee.admitsTaskTransportOmission());
            assertFalse(rootOf("callOne\n", module).taskObservationProvenAbsent());

            for (int i = 0; i < 4 * PAST_CACHE_LIMITS; i++) {
                assertInteger(1, evaluate("run()\n", "i115-task-free-run.protos", module));
                assertInteger(i, evaluate("callOne(makeIdentity(), " + i + ")\n",
                        "i115-task-free-shared.protos", module));
            }
            assertSame(target, closure("makeIdentity()\n", module)
                    .preparedExecutionPlanOrNullForRuntime()
                    .bytecodeActivationTargetForComposition(), "the exact target is kept");
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(1 + i, evaluate("callOne(makeOffset(" + i + "), 1)\n",
                        "i115-task-free-mega.protos", module));
            }
            assertInteger(105, evaluate("callOne(overridden, 5)\n",
                    "i115-task-free-override.protos", module));
            assertInteger(5, evaluate("callOne(makeIdentity(), 5)\n",
                    "i115-task-free-after-override.protos", module));

            callee.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            assertTrue(callee.taskObservationProvenAbsent(), "the static proof is kept");
            assertFalse(callee.admitsTaskTransportOmission(), "the omission is withdrawn");
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(1, evaluate("run()\n", "i115-task-free-run-after.protos", module));
                assertInteger(i, evaluate("callOne(makeIdentity(), " + i + ")\n",
                        "i115-task-free-shared-after.protos", module));
            }
        });
    }

    /**
     * Inside a real Task, a call site that reaches a Task-free callee, a
     * Task-observing callee and a suspending callee (directly, through the
     * shared target and past saturation) delivers the exact Task to every
     * observer; the suspending root never claims a non-suspension or
     * Task-absence proof, and its result arrives after resumption.
     */
    @Test
    void taskObservingAndSuspendingCalleesKeepTheirTaskAtSaturatedSites() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            List<ProtosTask> observed = new java.util.ArrayList<>();
            var currentWait = new java.util.concurrent.atomic.AtomicReference<ProtosFutureValue>();
            module.context().createLocalSlot("currentWait", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> currentWait.get()));
            module.context().createLocalSlot("observe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        observed.add(activation.taskForRuntime());
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    makeIdentity: () => { (value) => { value } }
                    makeObserving: () => { (value) => { observe()\n value } }
                    waiting: (value) => { currentWait().value()\n observe()\n value }
                    callOne: (f, value) => { f(value) }
                    outer: () => {
                        callOne(makeIdentity(), 1) + callOne(makeObserving(), 2) + callOne(waiting, 3)
                    }
                    branchingOuter: (condition) => {
                        result: 100
                        condition.ifTrue() {
                            result = callOne(makeIdentity(), 1) + callOne(makeObserving(), 2) + callOne(waiting, 3)
                        }
                        result
                    }
                    """, "i115-task-pic-define.protos", module);
            ProtosBytecodeRootNode waitingRoot = rootOf("waiting\n", module);
            assertFalse(waitingRoot.provablyNonSuspendingBody());
            assertFalse(waitingRoot.taskObservationProvenAbsent());
            ProtosClosureValue outer = closure("outer\n", module);

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                currentWait.set(wait);
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(outer, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "round " + round);
                assertTrue(wait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(), "round " + round);
                assertInteger(6, task.result().orElseThrow());
                assertEquals(2, observed.size(), "round " + round);
                for (ProtosTask seen : observed) {
                    assertSame(task, seen, "every observer sees the exact running Task");
                }
            }

            // A suspension inside a dynamic conditional branch summing three calls.
            observed.clear();
            assertInteger(100, evaluate("branchingOuter(false)\n",
                    "i115-task-pic-branching-false.protos", module));
            assertTrue(observed.isEmpty(), "the unselected branch never reaches waiting");
            ProtosClosureValue branchingOuter = closure("branchingOuter\n", module);
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                currentWait.set(wait);
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(
                                        branchingOuter, current, new Object[] {Boolean.TRUE}, module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "branching round " + round);
                assertTrue(wait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(),
                        () -> "branching failure=" + task.failure());
                assertInteger(6, task.result().orElseThrow());
                assertEquals(2, observed.size(), "branching round " + round);
                for (ProtosTask seen : observed) {
                    assertSame(task, seen, "every branching observer sees the exact running Task");
                }
            }
        });
    }

    /**
     * I115: one unary site moves through Closure identity, a distinct Closure
     * sharing the definition and target, megamorphic definitions, a
     * Task-owned entry, an ordinary Task-free entry, a dynamic `call`
     * replacement and the restored canonical selection. Every result is
     * exact and the argument runs exactly once per call.
     */
    @Test
    void oneSiteCrossesIdentitySharedMegamorphicTaskAndSelectionTransitions() throws Exception {
        withCore(module -> {
            int[] armed = new int[1];
            module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        armed[0]++;
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    makeOffset: (seed) => { (value) => { value + seed } }
                    target: makeOffset(0)
                    plain: () => {
                        armProbe()
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    owned: () => { callWith(target, plain) }
                    """, "i115-prepare-transitions-define.protos", module);
            ProtosClosureValue target = closure("target\n", module);
            ProtosClosureValue custom = closure("(value) => { 100 + value }\n", module);
            rootOf("callWith\n", module).getBytecodeNode().setUncachedThreshold(0);
            java.util.function.BiConsumer<String, Long> once = (call, expected) -> {
                int before = armed[0];
                assertInteger(expected, evaluate(call, "i115-prepare-transitions.protos", module));
                assertEquals(before + 1, armed[0], "the argument ran exactly once: " + call);
            };

            // 1. Closure cached by identity.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                once.accept("callWith(target, plain)\n", 7L);
            }
            // 2. Distinct Closures sharing the definition and target.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertSame(target.definition(), closure("makeOffset(" + i + ")\n", module).definition());
                once.accept("callWith(makeOffset(" + i + "), plain)\n", 7L + i);
            }
            // 3. Megamorphic definitions.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                once.accept("callWith((value) => { value + " + (100 + i) + " }, plain)\n", 107L + i);
            }
            // 4. Task-owned entry.
            ProtosClosureValue owned = closure("owned\n", module);
            for (int round = 0; round < 2; round++) {
                int before = armed[0];
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(owned, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(),
                        () -> "failure=" + task.failure());
                assertInteger(7, task.result().orElseThrow());
                assertEquals(before + 1, armed[0], "the argument ran exactly once in the Task");
            }
            // 5. Ordinary entry without a Task.
            once.accept("callWith(target, plain)\n", 7L);
            // 6. Dynamic change of the `call` slot.
            target.createLocalSlot("call", custom);
            once.accept("callWith(target, plain)\n", 107L);
            // 7. Restored canonical selection.
            target.removeLocalSlot("call");
            assertFalse(target.hasLocalCallSlotForRuntime());
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                once.accept("callWith(target, plain)\n", 7L);
            }
            // 8. Ordinary entries without a Task after the saturated caches.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                once.accept("callWith(target, plain)\n", 7L);
            }
            // 9. A Task reappears at the same site.
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                int before = armed[0];
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(owned, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(),
                        () -> "failure=" + task.failure());
                assertInteger(7, task.result().orElseThrow());
                assertTrue(task.failure().isEmpty(), "the Task did not fail");
                assertEquals(before + 1, armed[0], "the argument ran exactly once in the Task");
            }
            // 10. Ordinary entry without a Task again.
            once.accept("callWith(target, plain)\n", 7L);
            assertSame(target, closure("target\n", module), "the Closure keeps its identity");
        });
    }

    /** The shared-target, published-template and saturated paths use one physical unary site.
     * Instruction inspection identifies the cached operation, but cannot distinguish every
     * generated FunctionCachedCallNode specialization; results alone do not claim a tier hit. */
    @Test
    void compatibleContextsKeepCurrentInvocationAcrossTargetTemplateAndMegamorphicDispatch()
            throws Exception {
        Source source = Source.newBuilder(ProtosLanguage.ID, """
                makeOffset: (seed) => { (value) => { targetProbe(); value + seed } }
                target: makeOffset(captured)
                plain: () => { armProbe(); 7 }
                callWith: (f, g) => { f(g()) }
                published: subject.match
                owned: () => { callWith(target, plain) }
                home: (seed) => {
                    returning: (value) => {
                        homeProbe()
                        [value].each((x) => { ^(x + seed) })
                        0
                    }
                    callWith(returning, plain)
                    0
                }
                0
                """, "compatible-unary-transitions.protos").build();
        try (Engine engine = Engine.create(); Harness first = new Harness(engine); Harness second = new Harness(engine)) {
            Harness[] contexts = {first, second};
            ProtosClosureValue[] targets = new ProtosClosureValue[2];
            ProtosClosureValue[] published = new ProtosClosureValue[2];
            ProtosBytecodeRootNode[] sites = new ProtosBytecodeRootNode[2];
            ProtosClosureExecutionPlan[] projections = new ProtosClosureExecutionPlan[2];
            int[] arguments = new int[2];
            int[] observations = new int[2];
            ProtosTask[] expectedTask = new ProtosTask[2];
            Object[] returnHomes = new Object[2];
            for (int installation = 0; installation < 2; installation++) {
                int index = installation;
                contexts[index].run(() -> {
                    ProtosActivation module = contexts[index].module();
                    module.context().createLocalSlot("captured", 100L * (index + 1));
                    module.context().createLocalSlot("armProbe", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        assertSame(expectedTask[index], activation.task().orElse(null));
                        arguments[index]++;
                        return ProtosNullValue.INSTANCE;
                    }));
                    module.context().createLocalSlot("targetProbe", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        Boolean seen = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(frame -> {
                            if (frame.getCallTarget() == targets[index].executionPlan().orElseThrow()
                                    .bytecodeActivationTargetForComposition()) {
                                var current = ProtosFrameArguments.activation(frame.getFrame(
                                        com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_ONLY));
                                assertSame(targets[index], current.invokedClosureOrNullForRuntime());
                                assertSame(targets[index].capturedReceiver(), current.receiver());
                                assertSame(expectedTask[index], current.task().orElse(null));
                                return Boolean.TRUE;
                            }
                            return null;
                        });
                        assertEquals(Boolean.TRUE, seen, "the actual current source invocation is observed");
                        return ProtosNullValue.INSTANCE;
                    }));
                    module.context().createLocalSlot("homeProbe", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        var home = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(frame -> {
                            if (((RootCallTarget) frame.getCallTarget()).getRootNode() instanceof ProtosBytecodeRootNode root
                                    && root.isSemanticActivationRoot()) {
                                var current = ProtosFrameArguments.activation(frame.getFrame(
                                        com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_ONLY));
                                var invoked = current.invokedClosureOrNullForRuntime();
                                assertNotNull(invoked);
                                assertSame(invoked.capturedReturnHomeOrNullForRuntime(), current.returnHome().orElseThrow());
                                return current.returnHome().orElseThrow();
                            }
                            return null;
                        });
                        assertNotNull(home);
                        returnHomes[index] = home;
                        return ProtosNullValue.INSTANCE;
                    }));
                    var prototype = new com.guillermomolina.protos.runtime.ProtosObjectValue(
                            com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject());
                    var subject = new com.guillermomolina.protos.runtime.ProtosObjectValue(prototype);
                    prototype.createLocalSlot("==", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        assertSame(subject, activation.receiver());
                        assertSame(prototype, activation.methodHome().orElseThrow());
                        assertEquals(List.of(7L), supplied);
                        var owner = ProtosLanguageContext.current();
                        int before = owner.projectedBytecodeExecutionPlanCountForTesting();
                        projections[index] = owner.languageForTesting().executionPlanForTemplate(
                                published[index].executionTemplateOrNullForRuntime());
                        assertEquals(before, owner.projectedBytecodeExecutionPlanCountForTesting(),
                                "the source invocation already resolved Object.match before equality ran");
                        // Inspect the actual published Object.match invocation, independently
                        // of the equality method's own receiver and home.
                        Boolean seen = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(frame -> {
                            if (projections[index] != null && frame.getCallTarget() ==
                                    projections[index].bytecodeActivationTargetForComposition()) {
                                var caller = ProtosFrameArguments.activation(frame.getFrame(
                                        com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_ONLY));
                                assertSame(subject, caller.receiver());
                                assertSame(com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject(),
                                        caller.methodHome().orElseThrow());
                                return Boolean.TRUE;
                            }
                            return null;
                        });
                        assertEquals(Boolean.TRUE, seen);
                        observations[index]++;
                        return 900L + index;
                    }));
                    module.context().createLocalSlot("subject", subject);
                    var owner = ProtosLanguageContext.current();
                    owner.compileAdmittedSource(source).call(module);
                    targets[index] = closure("target\n", module);
                    published[index] = closure("published\n", module);
                    assertEquals(null, published[index].preparedExecutionPlanOrNullForRuntime());
                    assertTrue(published[index].isPublishedWithoutPhysicalPlanForRuntime());
                    sites[index] = rootOf("callWith\n", module);
                    sites[index].getBytecodeNode().setUncachedThreshold(0);
                });
            }
            assertNotSame(targets[0], targets[1]);
            assertNotSame(targets[0].capturedReceiver(), targets[1].capturedReceiver());
            assertNotSame(
                    ProtosCapturedBindingTestSupport.capturedBinding(targets[0], 0).scope(),
                    ProtosCapturedBindingTestSupport.capturedBinding(targets[1], 0).scope());
            assertSame(targets[0].executionPlan().orElseThrow().bytecodeActivationTargetForComposition(),
                    targets[1].executionPlan().orElseThrow().bytecodeActivationTargetForComposition());
            assertSame(sites[0], sites[1]);
            for (int round = 0; round < 4; round++) {
                for (int installation = 0; installation < 2; installation++) {
                    int index = installation;
                    contexts[index].run(() -> {
                        ProtosActivation module = contexts[index].module();
                        int before = arguments[index];
                        assertInteger(107L + 100L * index, evaluate("callWith(target, plain)", "shared-target.protos", module));
                        assertInteger(900L + index, evaluate("callWith(published, plain)", "shared-template.protos", module));
                        assertEquals(before + 2, arguments[index]);
                        var owner = ProtosLanguageContext.current();
                        int count = owner.projectedBytecodeExecutionPlanCountForTesting();
                        assertSame(projections[index], owner.languageForTesting().executionPlanForTemplate(
                                published[index].executionTemplateOrNullForRuntime()));
                        assertEquals(count, owner.projectedBytecodeExecutionPlanCountForTesting());
                        assertEquals(null, published[index].preparedExecutionPlanOrNullForRuntime());
                    });
                }
            }
            java.util.Set<CallTarget> distinct = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            assertNotNull(projections[0]);
            assertSame(projections[0], projections[1]);
            assertEquals(com.oracle.truffle.api.bytecode.BytecodeTier.CACHED, sites[0].getBytecodeNode().getTier());
            // This site has seen both prepared Closures and published inert templates.
            assertUnaryInstruction(sites[0],
                    "c.CallUnaryMethod$CallCachedClosure#CallPreparedTarget#CallSourceMegamorphic#Call");
            first.run(() -> {
                ProtosActivation module = first.module();
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    ProtosClosureValue closure = closure("(value) => { value + " + (300 + i) + " }", module);
                    distinct.add(closure.executionPlan().orElseThrow().bytecodeActivationTargetForComposition());
                    module.context().createLocalSlot("distinct" + i, closure);
                    int before = arguments[0];
                    assertInteger(307L + i, evaluate("callWith(distinct" + i + ", plain)", "distinct-target.protos", module));
                    assertEquals(before + 1, arguments[0]);
                }
            });
            assertEquals(PAST_CACHE_LIMITS, distinct.size(), "different executable targets exceed the PIC limit");
            for (int installation = 0; installation < 2; installation++) {
                int index = installation;
                contexts[index].run(() -> {
                    ProtosActivation module = contexts[index].module();
                    int before = arguments[index];
                    assertInteger(107L + 100L * index, evaluate("callWith(target, plain)", "shared-after-saturation.protos", module));
                    assertInteger(37L + index, evaluate("home(" + (30 + index) + ")", "shared-return-home.protos", module));
                    assertEquals(before + 2, arguments[index]);
                    ProtosClosureValue owned = closure("owned", module);
                    ProtosTask task = module.executionDomain().createTask(null, current ->
                            ProtosBytecodeTaskExecution.executeRequest(current,
                                    ProtosCallRequest.taskEntry(owned, current, new Object[0], module)));
                    expectedTask[index] = task;
                    assertTrue(module.executionDomain().dispatchOne());
                    assertEquals(ProtosTask.State.COMPLETED, task.state());
                    assertInteger(107L + 100L * index, task.result().orElseThrow());
                    expectedTask[index] = null;
                    assertEquals(before + 3, arguments[index]);
                    targets[index].createLocalSlot("call", closure("(value) => { value + 1000 }", module));
                    assertInteger(1007L, evaluate("callWith(target, plain)", "shared-dynamic-call.protos", module));
                    targets[index].removeLocalSlot("call");
                    assertInteger(107L + 100L * index, evaluate("callWith(target, plain)", "shared-restored-call.protos", module));
                    assertEquals(before + 5, arguments[index]);
                    assertSame(targets[index], closure("target", module));
                });
            }
            assertEquals(4, observations[0]);
            assertEquals(4, observations[1]);
            assertNotNull(returnHomes[0]);
            assertNotSame(returnHomes[0], returnHomes[1]);
        }
    }

    /**
     * I115: recursive Fibonacci returns the same result before and after a
     * call site sees distinct Closures sharing one definition and target.
     */
    @Test
    void recursiveFibonacciKeepsItsResultAcrossSameTargetClosureTransitions() throws Exception {
        withCore(module -> {
            evaluate("""
                    fibonacci: (n) => {
                        result: n

                        (n >= 2).ifTrue() {
                            result = fibonacci(n - 1) + fibonacci(n - 2)
                        }

                        result
                    }
                    makeFibonacci: () => { (n) => { fibonacci(n) } }
                    makeOffset: (seed) => { (value) => { value + seed } }
                    callOne: (f, value) => { f(value) }
                    """, "i115-prepare-fibonacci.protos", module);
            rootOf("callOne\n", module).getBytecodeNode().setUncachedThreshold(0);
            assertInteger(610, evaluate("fibonacci(15)\n", "i115-prepare-fibonacci-before.protos", module));
            assertInteger(610, evaluate("callOne(fibonacci, 15)\n",
                    "i115-prepare-fibonacci-before.protos", module));
            long[] expected = {0, 1, 1, 2, 3, 5, 8, 13, 21, 34, 55, 89};
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(expected[i], evaluate("callOne(makeFibonacci(), " + i + ")\n",
                        "i115-prepare-fibonacci-shared.protos", module));
                assertInteger(1L + i, evaluate("callOne(makeOffset(" + i + "), 1)\n",
                        "i115-prepare-fibonacci-offset.protos", module));
            }
            assertInteger(610, evaluate("fibonacci(15)\n", "i115-prepare-fibonacci-after.protos", module));
            assertInteger(610, evaluate("callOne(fibonacci, 15)\n",
                    "i115-prepare-fibonacci-after.protos", module));
            assertInteger(610, evaluate("callOne(makeFibonacci(), 15)\n",
                    "i115-prepare-fibonacci-after.protos", module));
        });
    }

    /**
     * A Closure from another Context is entered through the entered
     * Context's own projection; the projected root carries the proof its own
     * lowering established and never borrows the foreign root.
     */
    @Test
    void foreignContextClosureNeverBorrowsTheForeignRootProof() throws Exception {
        try (Harness origin = new Harness(null);
                Harness receiver = new Harness(null)) {
            ProtosClosureValue foreign = origin.call(() -> closure(
                    "(value) => { value }\n", origin.module()));
            ProtosClosureExecutionPlan template = foreign.preparedExecutionPlanOrNullForRuntime();
            assertNotNull(template);
            ProtosBytecodeRootNode foreignRoot = template.bytecodeActivationRootForTesting();
            receiver.run(() -> {
                ProtosActivation module = receiver.module();
                ProtosClosureValue holder = closure("holder: () => { 0 }\nholder\n", module);
                holder.createLocalSlot("foreign", foreign);
                evaluate("callOne: (f, value) => { f(value) }\n",
                        "i115-task-foreign-define.protos", module);
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    assertInteger(i, evaluate("callOne(holder.foreign, " + i + ")\n",
                            "i115-task-foreign-call.protos", module));
                }
                ProtosClosureExecutionPlan projected = ProtosLanguageContext.current()
                        .bytecodeExecutionPlanForDefinition(foreign.definition(), template);
                ProtosBytecodeRootNode projectedRoot = projected.bytecodeActivationRootForTesting();
                assertNotSame(foreignRoot, projectedRoot);
                assertTrue(projectedRoot.taskObservationProvenAbsent(),
                        "the projection's own lowering establishes its proof");
            });
        }
    }

    private static void assertSharedUnaryCallRoot(ProtosBytecodeRootNode root, int calls) {
        List<String> names = root.getBytecodeNode().getInstructionsAsList().stream()
                .map(Instruction::getName)
                .toList();
        assertEquals(calls,
                names.stream().filter(name -> isInstruction(name, "c.CallUnaryMethod")).count(),
                names.toString());
        assertTrue(names.stream().anyMatch(name -> isInstruction(name, "c.EnterRoot")),
                names.toString());
        for (String retired : RETIRED) {
            assertTrue(names.stream().noneMatch(name -> isInstruction(name, retired)),
                    () -> retired + ": " + names);
        }
    }

    private static List<Object> localNames(ProtosBytecodeRootNode root) {
        return root.getBytecodeNode().getLocals().stream()
                .map(local -> local.getName())
                .toList();
    }

    private static boolean isInstruction(String name, String operation) {
        return name.equals(operation) || name.startsWith(operation + "$");
    }

    private static ProtosBytecodeRootNode runRoot(ProtosActivation module) {
        return rootOf("run\n", module);
    }

    private static ProtosBytecodeRootNode rootOf(String characters, ProtosActivation module) {
        ProtosBytecodeRootNode root =
                closure(characters, module)
                        .executionPlan()
                        .orElseThrow()
                        .bytecodeActivationRootForTesting();
        root.getRootNodes().ensureComplete();
        return root;
    }

    private static void assertForeignUnaryCall(Harness origin, Harness receiver, boolean sharesLanguage)
            throws Exception {
        ProtosClosureValue foreign = origin.call(() -> closure(
                "(value) => { value + 1 }\n", origin.module()));
        ProtosClosureExecutionPlan template = foreign.preparedExecutionPlanOrNullForRuntime();
        assertNotNull(template);
        RootCallTarget foreignTarget = template.bytecodeActivationTargetForComposition();

        receiver.run(() -> {
            ProtosActivation module = receiver.module();
            ProtosClosureValue holder = closure(
                    "holder: () => { 0 }\nholder\n", module);
            holder.createLocalSlot("foreign", foreign);
            evaluate(
                    "callOne: (f, value) => { f(value) }\n",
                    "i115-pic-foreign-define.protos",
                    module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(8, evaluate(
                        "callOne(holder.foreign, 7)\n",
                        "i115-pic-foreign-call.protos",
                        module));
            }

            ProtosLanguageContext context = ProtosLanguageContext.current();
            ProtosClosureExecutionPlan projected =
                    context.bytecodeExecutionPlanForDefinition(foreign.definition(), template);
            assertNotNull(projected);
            assertEquals(sharesLanguage, template.languageForRuntime() == context.languageForRuntime());
            if (sharesLanguage) {
                assertSame(template, projected);
                assertSame(foreignTarget, projected.bytecodeActivationTargetForComposition());
            } else {
                assertNotSame(template, projected);
                assertNotSame(foreignTarget, projected.bytecodeActivationTargetForComposition());
            }
            assertSame(context.languageForRuntime(), projected.language().orElseThrow());
            ProtosBytecodeRootNode callOne = rootOf("callOne\n", module);
            assertSharedUnaryCallRoot(callOne, 1);
            ProtosBytecodeRootNode projectedRoot = projected.bytecodeActivationRootForTesting();
            if (sharesLanguage) {
                assertSame(foreignTarget.getRootNode(), projectedRoot);
            } else {
                assertNotSame(foreignTarget.getRootNode(), projectedRoot,
                        "the projection owns its root in the destination language");
            }
            assertTrue(projectedRoot.getBytecodeNode().getInstructionsAsList().stream()
                            .map(Instruction::getName)
                            .anyMatch(name -> isInstruction(name, "c.NumberAdd")),
                    "the projected body is the same single lowering");
        });

        // The originating Context still runs its own template.
        assertSame(template, foreign.preparedExecutionPlanOrNullForRuntime());
        assertSame(foreignTarget, template.bytecodeActivationTargetForComposition());
        origin.run(() -> assertInteger(8, evaluate(
                "callOne: (f, value) => { f(value) }\nlocal: (value) => { value + 1 }\ncallOne(local, 7)\n",
                "i115-pic-foreign-origin.protos",
                origin.module())));
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    @FunctionalInterface
    private interface Producer<T> {
        T get() throws Exception;
    }

    /** One raw Polyglot Context with a published Core, entered only while an action runs. */
    private static final class Harness implements AutoCloseable {
        private final Context context;
        private ProtosActivation module;

        /** A Context of {@code engine}, or of its own Engine when {@code engine} is null. */
        Harness(Engine engine) {
            Context.Builder builder = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true);
            if (engine != null) {
                builder.engine(engine);
            }
            this.context = builder.build();
            context.initialize(ProtosLanguage.ID);
        }

        void run(Action action) throws Exception {
            call(() -> {
                action.run();
                return null;
            });
        }

        <T> T call(Producer<T> action) throws Exception {
            context.enter();
            try {
                if (module == null) {
                    module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
                }
                return action.get();
            } finally {
                context.leave();
            }
        }

        /** Must run entered; one module activation per Context. */
        ProtosActivation module() {
            return module;
        }

        @Override
        public void close() {
            context.close();
        }
    }

    private interface CoreTest {
        void run(ProtosActivation module) throws Exception;
    }

    private static void withCore(CoreTest test) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                test.run(prelude.newModuleActivation());
            } finally {
                context.leave();
            }
        }
    }

    private static Object evaluate(String characters, String name, ProtosActivation activation) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, name)
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        CallTarget target = ProtosLanguageContext.current().parsePublic(source);
        return target.call(activation);
    }

    private static ProtosClosureValue closure(String characters, ProtosActivation activation) {
        return assertInstanceOf(
                ProtosClosureValue.class,
                evaluate(characters, "i115-pic-closure.protos", activation));
    }

    private static void assertInteger(long expected, Object actual) {
        assertEquals(
                Long.toString(expected),
                com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(actual));
    }
}
