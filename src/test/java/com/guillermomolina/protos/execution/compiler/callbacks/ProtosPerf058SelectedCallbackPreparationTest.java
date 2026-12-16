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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.bytecode.TagTree;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.source.Source;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/** Structural preparation evidence, deliberately without timing thresholds or runtime hooks. */
final class ProtosPerf058SelectedCallbackPreparationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void standaloneCodeExistsBeforeExecutionAndSurvivesOwnerReplay() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    run: (flag) => {
                        value: 7
                        flag.ifTrue(() => { value = value + 1 })
                        value
                    }
                    run(true)
                    """);
            List<ProtosSelectedCallbackPlan> before = holders(entry);
            assertEquals(1, before.size());
            ProtosSelectedCallbackPlan holder = before.getFirst();
            ProtosClosureExecutionPlan plan = plan(holder);
            ProtosBytecodeRootNode standalone = plan.bytecodeActivationRootForTesting();
            Object target = plan.bytecodeActivationTargetForComposition();
            assertNotNull(standalone);
            assertNotNull(target, "target must exist before executing the owner");
            assertNotSame(entry.getRootNodes(), standalone.getRootNodes());

            entry.getRootNodes().ensureComplete();
            assertSame(holder, holders(entry).getFirst());
            assertSame(plan, plan(holder));
            assertSame(target, plan(holder).bytecodeActivationTargetForComposition());
            standalone.getRootNodes().ensureComplete();
            assertSame(standalone, plan.bytecodeActivationRootForTesting());
            assertSame(target, plan.bytecodeActivationTargetForComposition());
            assertInteger(8, entry.getCallTarget().call(module));
            ProtosBytecodeRootNode run = closure(module, "run").executionPlan()
                    .orElseThrow().bytecodeActivationRootForTesting();
            assertNotNull(run.getBytecodeNode().getSourceSection());
            assertEquals(2, rootTags(run.getBytecodeNode().getTagTree()));
            List<String> names = names(run);
            assertContains(names, "IsCanonicalBooleanOperand");
            assertFalse(names.stream().anyMatch(name ->
                    name.contains("PublishInlineCallbackContext")
                            || name.contains("MaterializeInlineCallbackActivation")));
        });
    }

    @Test
    void freshClosuresSharePreparedCodeAndKeepIndependentEscapingCaptures() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    custom: { ifTrue: (callback) => { callback(); callback } }
                    make: (flag, seed) => {
                        saved: flag.ifTrue(() => {
                            seed = seed + 1
                            () => seed
                        })
                        seed = seed + 10
                        saved
                    }
                    first: make(custom, 1)
                    second: make(custom, 100)
                    readFirst: first()
                    readSecond: second()
                    first()
                    readFirst() * 1000 + readSecond()
                    """);
            List<ProtosSelectedCallbackPlan> prepared = holders(entry);
            assertEquals(1, prepared.size());
            ProtosClosureExecutionPlan code = plan(prepared.getFirst());
            assertInteger(14112, entry.getCallTarget().call(module));
            ProtosClosureValue first = closure(module, "first");
            ProtosClosureValue second = closure(module, "second");
            assertNotSame(first, second);
            assertSame(code, first.executionPlan().orElseThrow());
            assertSame(code, second.executionPlan().orElseThrow());
            assertNotSame(closure(module, "readFirst"), closure(module, "readSecond"));
            assertSame(prepared.getFirst(), holders(entry).getFirst());
        });
    }

    @Test
    void firstContextObservationReusesPreparedPlanAndDetachesEveryInvocation() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            List<ProtosObjectValue> contexts = new ArrayList<>();
            List<ProtosClosureExecutionPlan> observedPlans = new ArrayList<>();
            List<ProtosSelectedCallbackPlan> prepared = new ArrayList<>();
            module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        contexts.add((ProtosObjectValue) supplied.getFirst());
                        try {
                            observedPlans.add(plan(prepared.getFirst()));
                        } catch (ReflectiveOperationException failure) {
                            throw new AssertionError(failure);
                        }
                        return ProtosNullValue.INSTANCE;
                    }));
            ProtosBytecodeRootNode entry = lower("""
                    run: () => {
                        Array(10, 20).each((element) => {
                            copy: element
                            probe(context, copy)
                            probe(context, copy)
                        })
                    }
                    run()
                    """);
            prepared.addAll(holders(entry));
            assertEquals(1, prepared.size());
            ProtosClosureExecutionPlan code = plan(prepared.getFirst());
            Object target = code.bytecodeActivationTargetForComposition();
            entry.getCallTarget().call(module);
            ProtosBytecodeRootNode run = closure(module, "run")
                    .executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting();

            assertContains(names(run), "PublishInlineCallbackContext");
            assertEquals(4, contexts.size());
            assertSame(contexts.get(0), contexts.get(1));
            assertSame(contexts.get(2), contexts.get(3));
            assertNotSame(contexts.get(0), contexts.get(2));
            assertInteger(10, contexts.get(0).readLocalSlot("copy").orElseThrow());
            assertInteger(20, contexts.get(2).readLocalSlot("copy").orElseThrow());
            assertTrue(observedPlans.stream().allMatch(observed -> observed == code));
            assertSame(target, code.bytecodeActivationTargetForComposition());
        });
    }

    @Test
    void preparationCountsExcludeStaticallyEliminatedCallbacks() throws Exception {
        inContext(() -> {
            ProtosBytecodeRootNode eliminated = lower("""
                    run: () => {
                        true.ifTrue(() => { 1 })
                        false.ifTrue(() => { 2 })
                    }
                    run()
                    """);
            assertTrue(holders(eliminated).isEmpty());
            ProtosBytecodeRootNode nested = lower("""
                    run: (flag) => {
                        flag.ifTrue(() => {
                            context
                            flag.ifTrue(() => { context })
                        })
                    }
                    run(true)
                    """);
            List<ProtosSelectedCallbackPlan> owners = holders(nested);
            // One plan for each definition in this compiler, even when both
            // context publication and custom selection need the same callback.
            assertEquals(2, owners.size());
            Set<ProtosClosureExecutionPlan> codes = identitySet();
            for (ProtosSelectedCallbackPlan holder : owners) {
                codes.add(plan(holder));
            }
            assertEquals(2, codes.size());
            // Standalone child compilers reuse the same prepared definitions.
            Set<ProtosClosureExecutionPlan> all = identitySet();
            collectPlans(nested, all);
            assertEquals(2, all.size());
            assertEquals(codes, all);

            nested.getRootNodes().ensureComplete();
            for (ProtosClosureExecutionPlan code : all) {
                code.bytecodeActivationRootForTesting()
                        .getRootNodes().ensureComplete();
            }
            Set<ProtosClosureExecutionPlan> replayed = identitySet();
            collectPlans(nested, replayed);
            assertEquals(all, replayed);
            assertEquals(owners, holders(nested));
            nested.getCallTarget().call(module());
        });
    }

    @Test
    void specializedIterationAndIndexingStayInTheOwner() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    run: () => {
                        values: Array(4, 5)
                        total: 0
                        values.each(element => { total = total + values[0] + element })
                        total
                    }
                    run()
                    """);
            assertInteger(17, entry.getCallTarget().call(module));
            List<String> names = names(closure(module, "run").executionPlan()
                    .orElseThrow().bytecodeActivationRootForTesting());
            assertContains(names, "IterationNext");
            assertContains(names, "BinarySubscript");
            assertContains(names, "branch.backward");
            assertFalse(names.stream().anyMatch(name ->
                    name.contains("PublishInlineCallbackContext")
                            || name.contains("MaterializeInlineCallbackActivation")
                            || name.contains("CallNilaryMethod")));
        });
    }

    @Test
    void nonLocalReturnAndErrorsKeepTheirControlBehavior() throws Exception {
        ProtosExecutionOutcome returned = execute("""
                custom: { ifTrue: (callback) => callback() }
                run: (flag) => {
                    flag.ifTrue(() => { ^42 })
                    0
                }
                run(custom)
                """);
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, returned.state());
        assertInteger(42, returned.value());
        ProtosExecutionOutcome failed = execute("""
                custom: { ifTrue: (callback) => callback() }
                run: (flag) => { flag.ifTrue(() => { Error.signal() }) }
                run(custom)
                """);
        assertEquals(ProtosExecutionOutcome.State.FAILED, failed.state());
        assertNotNull(failed.error());
    }

    @Test
    void selectedCallbackDefaultsAreEvaluatedPerInvocation() throws Exception {
        ProtosExecutionOutcome outcome = execute("""
                custom: { ifTrue: (callback) => callback }
                run: (flag) => {
                    count: 0
                    next: () => { count = count + 1; count }
                    callback: flag.ifTrue((value: next()) => value)
                    callback() * 100 + callback(9) * 10 + callback()
                }
                run(custom)
                """);
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
        assertInteger(192, outcome.value());
    }

    @Test
    void realSuspensionPreservesContextIdentityAndDoesNotRepeatEffects() throws Exception {
        ProtosPerf045RangeEachInlineTest.assertSuspendedRun("""
                run: () => {
                    Array(7).each(element => {
                        before: context
                        hook(element)
                        gate.value()
                        (before === context).ifTrueIfFalse(
                            () => { hook(element + 1) }, () => { hook(999) })
                    })
                    42
                }
                run()
                """, List.of(7L), List.of(7L, 8L), "42");
    }

    @Test
    void selectedCallbackPreservesCreatorModuleOrigin() throws Exception {
        inContext(() -> {
            for (boolean explicitOrigin : new boolean[]{false, true}) {
                ProtosActivation base = module();
                var prelude = base.prelude().orElseThrow();

                ProtosModuleKey origin = explicitOrigin
                        ? ProtosModuleKey.source("callback-creator.protos")
                        : null;

                ProtosActivation creator = prelude.newModuleActivation(
                        base.actorModuleState(),
                        origin,
                        prelude.newExecutionContext(),
                        base.executionDomain());

                ProtosBytecodeRootNode entry = lower("""
                        custom: { ifTrue: (callback) => { callback(); callback } }
                        make: (flag, seed) => {
                            saved: flag.ifTrue(() => {
                                seed = seed + 1
                                () => seed
                            })
                            seed = seed + 10
                            saved
                        }
                        """);

                List<ProtosSelectedCallbackPlan> prepared = holders(entry);
                assertEquals(1, prepared.size());

                ProtosClosureExecutionPlan preparedCode =
                        plan(prepared.getFirst());

                entry.getCallTarget().call(creator);

                ProtosClosureValue maker = closure(creator, "make");
                assertSame(origin, maker.definingModuleKeyOrNullForRuntime());

                ProtosObjectValue custom = assertInstanceOf(
                        ProtosObjectValue.class,
                        creator.context().readLocalSlot("custom").orElseThrow());

                ProtosBytecodeRootNode makerRoot = maker.executionPlan()
                        .orElseThrow().bytecodeActivationRootForTesting();

                assertContains(names(makerRoot), "MaterializeSelectedCallback");

                ProtosModuleKey callerKey =
                        ProtosModuleKey.source("callback-caller.protos");

                ProtosActivation caller = prelude.newModuleActivation(
                        creator.actorModuleState(),
                        callerKey,
                        prelude.newExecutionContext(),
                        creator.executionDomain());

                caller.context().createLocalSlot("make", maker);
                caller.context().createLocalSlot("custom", custom);
                caller.context().createLocalSlot("seed", 1L);

                ProtosBytecodeRootNode invocation =
                        lower("make(custom, seed)");

                ProtosClosureValue first = assertInstanceOf(
                        ProtosClosureValue.class,
                        invocation.getCallTarget().call(caller));

                caller.context().assignLocalSlot("seed", 100L);

                ProtosClosureValue second = assertInstanceOf(
                        ProtosClosureValue.class,
                        invocation.getCallTarget().call(caller));

                assertSame(origin, first.definingModuleKeyOrNullForRuntime());
                assertSame(origin, second.definingModuleKeyOrNullForRuntime());

                assertSame(preparedCode, first.executionPlan().orElseThrow());
                assertSame(preparedCode, second.executionPlan().orElseThrow());
                assertNotSame(first, second);

                assertSame(
                        prepared.getFirst(),
                        holders(entry).getFirst());

                assertSame(callerKey, caller.currentModuleKey().orElseThrow());

                System.out.println(
                        "SELECTED_CALLBACK_ORIGIN="
                        + origin
                        + " CALLER="
                        + callerKey
                        + " PRESERVED=true");
            }
        });
    }

    @Test
    void holderRetainsOnlyFinalPreparedCode() {
        Field[] fields = ProtosSelectedCallbackPlan.class.getDeclaredFields();
        assertEquals(1, fields.length);
        assertEquals(ProtosClosureExecutionPlan.class, fields[0].getType());
        assertTrue(Modifier.isFinal(fields[0].getModifiers()));
        assertFalse(Modifier.isStatic(fields[0].getModifiers()));
    }

    private static ProtosExecutionOutcome execute(String program) throws Exception {
        return ProtosTestExecutionSupport.execute(
                "selected-callback-preparation.protos", program, module());
    }

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosClosureValue closure(ProtosActivation module, String name) {
        return (ProtosClosureValue) module.context().readLocalSlot(name).orElseThrow();
    }

    private static ProtosBytecodeRootNode lower(String characters) {
        Source source = Source.newBuilder(
                ProtosLanguage.ID, characters, "selected-callback-preparation.protos").build();
        CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                .canonicalize(new ProtosParser(characters).parseProgram());
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
    }

    private static ProtosClosureExecutionPlan plan(ProtosSelectedCallbackPlan holder)
            throws ReflectiveOperationException {
        Field field = ProtosSelectedCallbackPlan.class.getDeclaredField("plan");
        field.setAccessible(true);
        return (ProtosClosureExecutionPlan) field.get(holder);
    }

    private static List<ProtosSelectedCallbackPlan> holders(ProtosBytecodeRootNode owner) {
        Set<ProtosSelectedCallbackPlan> seen = identitySet();
        List<ProtosSelectedCallbackPlan> result = new ArrayList<>();
        for (var node : owner.getRootNodes().getNodes()) {
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) node;
            for (Instruction instruction : root.getBytecodeNode().getInstructionsAsList()) {
                for (Instruction.Argument argument : instruction.getArguments()) {
                    if (argument.getKind() == Instruction.Argument.Kind.CONSTANT
                            && argument.asConstant() instanceof ProtosSelectedCallbackPlan holder
                            && seen.add(holder)) {
                        result.add(holder);
                    }
                }
            }
        }
        return result;
    }

    private static void collectPlans(
            ProtosBytecodeRootNode owner, Set<ProtosClosureExecutionPlan> plans)
            throws ReflectiveOperationException {
        for (ProtosSelectedCallbackPlan holder : holders(owner)) {
            ProtosClosureExecutionPlan code = plan(holder);
            if (plans.add(code)) {
                collectPlans(code.bytecodeActivationRootForTesting(), plans);
            }
        }
    }

    private static <T> Set<T> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static List<String> names(ProtosBytecodeRootNode root) {
        return root.getBytecodeNode().getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of).toList();
    }

    private static void assertContains(List<String> names, String operation) {
        assertTrue(names.stream().anyMatch(name -> name.contains(operation)), names.toString());
    }

    private static int rootTags(TagTree tree) {
        if (tree == null) {
            return 0;
        }
        int count = tree.hasTag(StandardTags.RootTag.class) ? 1 : 0;
        for (TagTree child : tree.getTreeChildren()) {
            count += rootTags(child);
        }
        return count;
    }

    private static void assertInteger(long expected, Object actual) {
        assertEquals(Long.toString(expected), ProtosNumericValueSupport.integerDecimalText(actual));
    }

    private static void inContext(Check check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                check.run();
            } finally {
                context.leave();
            }
        }
    }

    @FunctionalInterface
    private interface Check {
        void run() throws Exception;
    }
}
