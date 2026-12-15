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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosLexicalCell;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.frame.MaterializedFrame;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * I115 lazy-context experiment (EXPERIMENTAL, see
 * docs/design/I115_LAZY_CONTEXT_EXPERIMENT.md): an ordinary Closure root that
 * may need durable lexical state starts frame-native and installs its
 * frame-backed authority only through {@code EnsureLiveFrameLexicalAuthority},
 * immediately before a creator-capturing Closure creation or a {@code context}
 * observation. Roots whose proof fails (a {@code Candidate} reference to an own
 * name, Object construction, parameter defaults) keep the entry prologue.
 */
final class ProtosI115LazyCapturedFrameTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);


    // ---- Bytecode structure ------------------------------------------------------

    @Test
    void noncapturingNestedClosureNeitherInstallsNorPromotes() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan =
                    closurePlan(fixture, "(a) => { unused: () => 1\n a }");
            List<String> names = instructionNames(activationNode(plan));
            // PLAT066-C: the nested Closure uses nothing of this activation.
            assertNone(names, "CreateCell");
            assertNone(names, "CaptureClosureCells");
            assertNone(names, "PublishCurrentClosureContext");
            assertNone(names, "EnsureCurrentClosureLexicalView");
        });
    }

    @Test
    void capturingClosurePromotesExactlyOnceBeforeItsCreation() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan = closurePlan(fixture, "(x) => { g: () => x\n g }");
            List<String> names = instructionNames(activationNode(plan));
            // The captured x is a cell created once, before the Closure that
            // captures it; nothing binds or publishes the frame.
            assertEquals(1, count(names, "CreateCell"), names::toString);
            assertEquals(1, count(names, "CaptureClosureCells"), names::toString);
            assertEquals(1, count(names, "MaterializeCurrentClosure"), names::toString);
            assertTrue(
                    indexOf(names, "CreateCell") < indexOf(names, "CaptureClosureCells"),
                    () -> "the cell must exist before collecting captures: " + names);
            assertTrue(
                    indexOf(names, "CaptureClosureCells")
                            < indexOf(names, "MaterializeCurrentClosure"),
                    () -> "captures must precede Closure construction: " + names);
            assertNone(names, "PublishCurrentClosureContext");
            assertNone(names, "EnsureCurrentClosureLexicalView");
        });
    }

    @Test
    void contextObservationPromotesBeforeTheIntrinsic() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan = closurePlan(fixture, "(a) => { b: a\n context }");
            List<String> names = instructionNames(activationNode(plan));
            // The frame is bound to its live view once, at the observation
            // itself, after the earlier statements; there is no entry prologue.
            assertEquals(1, count(names, "PublishCurrentClosureContext"), names::toString);
            assertTrue(
                    indexOf(names, "CreateLexicalLocal") < indexOf(names, "PublishCurrentClosureContext"),
                    () -> "the observation binds the frame where it occurs: " + names);
            assertNone(names, "EnsureCurrentClosureLexicalView");
        });
    }

    @Test
    void directLocalReadAndWriteNeedNoPromotion() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan = closurePlan(fixture, "(a) => { b: a\n b = a\n b }");
            List<String> names = instructionNames(activationNode(plan));
            // Own bindings are plain frame locals: no cell, no view, no publication.
            assertNone(names, "CreateCell");
            assertNone(names, "PublishCurrentClosureContext");
            assertNone(names, "EnsureCurrentClosureLexicalView");
            assertContains(names, "store.local");
        });
    }

    @Test
    void candidateReferenceToOwnNameKeepsTheEntryPrologue() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan =
                    closurePlan(fixture,
                            "x: 7\n" + "(a) => { y: x\n" + "x: 2\n" + "g: () => y\n" + "g }");
            List<String> names = instructionNames(activationNode(plan));
            // A read of an own name before its creation is presence-aware:
            // while the own x is absent it selects the outer one.
            assertContains(names, "LoadLexicalLocal");
            assertNone(names, "EnsureCurrentClosureLexicalView");
            ProtosClosureValue g = assertInstanceOf(
                    ProtosClosureValue.class,
                    plan.plan.executeBytecodeActivationForTesting(
                            deferredInvocation(fixture, plan.closure, List.of(newObject()))));
            assertEquals(7L, unwrapNumber(ProtosClosureInvoker
                    .invoke(g, List.of())));
        });
    }

    // ---- Executable semantics ----------------------------------------------------

    @Test
    void immediateNonescapingCallbackReadsTheParentLocal() throws Exception {
        withFixture(fixture -> assertEquals(
                4L,
                unwrapNumber(run(fixture, "f: (x) => { g: () => x\n g() }\n" + "f(4)"))));
    }

    @Test
    void siblingCallbacksShareOneMutableParentLocal() throws Exception {
        withFixture(fixture -> assertEquals(
                6L,
                unwrapNumber(run(fixture,
                        "f: (x) => { set: (v) => { x = v }\n" + "get: () => x\n"
                                + "set(6)\n" + "get() }\n" + "f(1)"))));
    }

    @Test
    void escapedClosureKeepsTheOwnerStateAcrossRepeatedInvocations() throws Exception {
        withFixture(fixture -> {
            run(fixture, "mk: (x) => { put: (v) => { x = v\n x }\n put }\n" + "s: mk(1)\n" + "s(2)");
            assertEquals(3L, unwrapNumber(run(fixture, "s(3)")));
            assertEquals(4L, unwrapNumber(run(fixture, "s(4)")));
            assertEquals(
                    7L,
                    unwrapNumber(run(fixture,
                            "mkGet: (x) => { get: () => x\n get }\n" + "k: mkGet(7)\n" + "k()\n" + "k()")));
        });
    }

    @Test
    void nestedClosureReadsParentAndOuterScopes() throws Exception {
        withFixture(fixture -> {
            assertEquals(
                    3L,
                    unwrapNumber(run(fixture,
                            "outer: 10\n"
                                    + "f: (x) => { g: () => { h: () => outer\n" + "h()\n" + "x }\n"
                                    + "g() }\n"
                                    + "f(3)")));
            assertEquals(
                    10L,
                    unwrapNumber(run(fixture,
                            "f2: (x) => { g: () => { h: () => x\n" + "h()\n" + "outer }\n"
                                    + "g() }\n"
                                    + "f2(3)")));
        });
    }

    @Test
    void contextObservedBeforeAndAfterClosureCreationIsOneIdentity() throws Exception {
        withFixture(fixture -> {
            run(fixture,
                    "f: (a) => { before: context\n" + "g: () => before\n" + "after: context\n"
                            + "g }\n"
                            + "k: f(1)");
            ProtosClosureValue k = assertInstanceOf(ProtosClosureValue.class, run(fixture, "k"));
            ProtosObjectValue before = assertInstanceOf(ProtosObjectValue.class, run(fixture, "k()"));
            // g only reads the cell `before`; it receives that cell, not its
            // creator's Context (PLAT066-C), so identity is checked in guest
            // terms: the Context observed before and after creation is one.
            assertSame(before, before.readLocalSlot("after").orElseThrow());
        });
    }

    @Test
    void twoCapturesResolveTheSameContextIdentity() throws Exception {
        withFixture(fixture -> {
            ProtosObjectValue observed = assertInstanceOf(
                    ProtosObjectValue.class,
                    run(fixture, "f: (a) => { g: () => a\n" + "h: () => a\n" + "context }\n" + "f(1)"));
            ProtosClosureValue g = assertInstanceOf(
                    ProtosClosureValue.class, observed.readLocalSlot("g").orElseThrow());
            ProtosClosureValue h = assertInstanceOf(
                    ProtosClosureValue.class, observed.readLocalSlot("h").orElseThrow());
            // Guest terms (PLAT066-C): both Closures share the one binding the
            // observed Context exposes, before and after an assignment to it.
            run(fixture, "c2: f(1)");
            assertEquals(1L, unwrapNumber(run(fixture, "c2.g()")));
            assertEquals(1L, unwrapNumber(run(fixture, "c2.h()")));
            run(fixture, "c2.a = 9");
            assertEquals(9L, unwrapNumber(run(fixture, "c2.g()")));
            assertEquals(9L, unwrapNumber(run(fixture, "c2.h()")));
        });
    }

    @Test
    void candidateNameResolvesDynamicallyWithPossibleAbsence() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan =
                    closurePlan(fixture, "x: 7\n" + "(a) => { y: x\n" + "x: 2\n" + "y }");
            assertEquals(7L, unwrapNumber(plan.plan.executeBytecodeActivationForTesting(
                    deferredInvocation(fixture, plan.closure, List.of(newObject())))));
        });
    }

    @Test
    void presenceFollowsRemovalAndRecreationThroughTheObservedContext() throws Exception {
        withFixture(fixture -> {
            ProtosObjectValue observed = assertInstanceOf(
                    ProtosObjectValue.class,
                    run(fixture, "f: (a) => { b: a\n" + "g: () => b\n" + "context }\n" + "c: f(5)"));
            run(fixture, "k: c.slotValue(\"g\")");
            assertEquals(5L, unwrapNumber(run(fixture, "k()")));

            observed.removeLocalSlot("b");
            assertThrows(ProtosSignalException.class, () -> run(fixture, "k()"));

            ProtosObjectValue replacement = newObject();
            observed.createLocalSlot("b", replacement);
            assertSame(replacement, run(fixture, "k()"));
        });
    }

    @Test
    void selectedAssignmentDestinationSurvivesRightHandSideEffects() throws Exception {
        withFixture(fixture -> assertEquals(
                9L,
                unwrapNumber(run(fixture,
                        "f: (x) => { set: (v) => { x = v\n v }\n"
                                + "rhs: () => { set(2)\n 9 }\n"
                                + "x = rhs()\n"
                                + "get: () => x\n"
                                + "get() }\n"
                                + "f(1)"))));
    }

    @Test
    void nonLocalReturnThroughAPromotedCaptureReachesItsActiveHome() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan =
                    closurePlan(fixture, "(x) => { g: () => ^x\n" + "g()\n" + "99 }");
            // The returning Closure captures x as a cell of this activation.
            assertContains(instructionNames(activationNode(plan)), "CaptureClosureCells");
            ProtosObjectValue argument = newObject();
            assertSame(argument, ProtosClosureInvoker.invoke(
                    plan.closure, List.of(argument), fixture.module));
        });
    }

    @Test
    void escapedNonLocalReturnAfterItsHomeCompletedIsAnError() throws Exception {
        withFixture(fixture -> {
            ClosureUnderTest plan = closurePlan(fixture, "(x) => { g: () => ^x\n" + "g }");
            ProtosReturnHome home = new ProtosReturnHome();
            ProtosClosureValue escaped = assertInstanceOf(
                    ProtosClosureValue.class,
                    plan.plan.executeBytecodeActivationForTesting(
                            deferredInvocation(fixture, plan.closure, List.of(newObject()), home)));
            // The owning activation closes its own home when it leaves its
            // scope; complete it here only if it is still open.
            if (home.isActive()) {
                home.complete();
            }
            assertFalse(home.isActive());
            assertThrows(
                    ProtosSignalException.class,
                    () -> ProtosClosureInvoker.invoke(
                            escaped, List.of()));
        });
    }


    // Real production retention diagnostics. Collection is observational:
    // an uncleared WeakReference is not a deterministic failure.

    private record RetentionWatch(
            String name,
            WeakReference<Object> reference,
            ReferenceQueue<Object> queue) {}

    private record RetentionSample(
            ProtosClosureValue closure,
            List<RetentionWatch> watches) {}

    private static RetentionWatch retentionWatch(
            String name, Object value) {

        if (value == null) {
            throw new AssertionError(name);
        }

        var queue = new ReferenceQueue<Object>();

        return new RetentionWatch(
                name,
                new WeakReference<>(value, queue),
                queue);
    }

    private static RetentionWatch findRetentionWatch(
            RetentionSample sample, String name) {

        return sample.watches().stream()
                .filter(watch -> watch.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static void retentionCheckpoint(
            String scenario, String stage) {

        System.out.println(
                "BATCH9C_CHECKPOINT=" + scenario + ":" + stage);
    }

    private static void retentionPulse()
            throws InterruptedException {

        System.gc();
        Thread.sleep(25L);
    }

    private static void requireRetained(
            String phase,
            Object holder,
            RetentionWatch watch)
            throws InterruptedException {

        retentionPulse();

        assertFalse(
                watch.reference().refersTo(null),
                phase + ":" + watch.name());

        System.out.println(
                "BATCH9C_GC_ALIVE_WITH_HOLDER="
                        + phase + ":" + watch.name());

        Reference.reachabilityFence(holder);
    }

    private static void observeCollection(
            String phase,
            List<RetentionWatch> watches)
            throws InterruptedException {

        for (int attempt = 0; attempt < 8; attempt++) {

            boolean pending = false;

            for (var watch : watches) {
                pending |= !watch.reference().refersTo(null);
            }

            if (!pending) {
                break;
            }

            retentionPulse();
        }

        for (var watch : watches) {

            boolean cleared = watch.reference().refersTo(null);
            boolean queued = watch.queue().poll() != null;

            assertFalse(queued && !cleared);

            System.out.println(
                    (cleared
                            ? "BATCH9C_GC_COLLECTED="
                            : "BATCH9C_GC_INCONCLUSIVE=")
                    + phase + ":" + watch.name()
                    + ":QUEUE=" + queued);
        }
    }

    /**
     * Read-only diagnostic access to the actual storage edges.
     * Neither field has a public observation API.
     */
    private static Object retentionField(
            Object instance, String name)
            throws ReflectiveOperationException {

        var field = instance.getClass().getDeclaredField(name);

        field.setAccessible(true);

        return field.get(instance);
    }

    private static boolean frameArgumentEdge(
            MaterializedFrame frame, Object value) {

        for (Object argument : frame.getArguments()) {

            if (argument == value) {
                return true;
            }
        }

        return false;
    }

    private static boolean frameSlotEdge(
            MaterializedFrame frame, Object value) {

        int count = frame.getFrameDescriptor().getNumberOfSlots();

        for (int i = 0; i < count; i++) {

            if (frame.isObject(i) && frame.getValue(i) == value) {
                return true;
            }
        }

        return false;
    }

    private static void reportFrameEdges(
            String scenario,
            String name,
            MaterializedFrame frame,
            Object value) {

        System.out.println(
                "BATCH9C_FRAME_ARGUMENT_EDGE="
                        + scenario + ":" + name + ":"
                        + frameArgumentEdge(frame, value));

        System.out.println(
                "BATCH9C_FRAME_SLOT_EDGE="
                        + scenario + ":" + name + ":"
                        + frameSlotEdge(frame, value));
    }

    private static RetentionSample createRetentionSample(
            Fixture fixture,
            ProtosClosureValue factory,
            String scenario,
            boolean observed)
            throws Exception {

        var captured = newObject();
        var unused = newObject();
        var localInput = newObject();

        Object result = ProtosClosureInvoker.invoke(
                factory,
                List.of(captured, unused, localInput),
                fixture.module);

        ProtosObjectValue context = observed
                ? assertInstanceOf(ProtosObjectValue.class, result)
                : null;

        var closure = assertInstanceOf(
                ProtosClosureValue.class,
                observed
                        ? context.readLocalSlot("g").orElseThrow()
                        : result);

        var cells = closure.capturedCellsForRuntime();

        assertEquals(1, cells.length);

        var cell = cells[0];

        assertTrue(cell.isPresentForRuntime());

        assertSame(captured, cell.valueOrNullForRuntime());

        assertSame(
                captured,
                ProtosClosureInvoker.invoke(closure, List.of()));

        var watches = new ArrayList<RetentionWatch>();

        watches.add(retentionWatch("closure", closure));
        watches.add(retentionWatch("captured-cell", cell));
        watches.add(retentionWatch("captured-value", captured));
        watches.add(retentionWatch("unused-argument", unused));
        watches.add(retentionWatch("local-input", localInput));

        retentionCheckpoint(scenario, "binding-authority");

        Object rawOwner = retentionField(cell, "owner");

        System.out.println(
                "BATCH9C_CELL_OWNER="
                        + scenario + ":"
                        + (rawOwner == null ? "ABSENT" : "PRESENT"));

        if (observed) {

            var owner = assertInstanceOf(
                    ProtosActivation.class, rawOwner);

            assertSame(
                    context,
                    owner.materializedContextOrNullForRuntime());

            var authority =
                    owner.publishedClosureLexicalAuthorityForRuntime();

            assertTrue(authority != null);

            assertEquals(
                    "ProtosBytecodeLexicalFrameView",
                    authority.getClass().getSimpleName());

            var frame = assertInstanceOf(
                    MaterializedFrame.class,
                    retentionField(authority, "frame"));

            assertSame(
                    captured,
                    context.readLocalSlot("x").orElseThrow());

            assertSame(
                    unused,
                    context.readLocalSlot("unused").orElseThrow());

            assertSame(
                    localInput,
                    context.readLocalSlot("localValue").orElseThrow());

            watches.add(retentionWatch("context", context));
            watches.add(retentionWatch("owner", owner));
            watches.add(retentionWatch("frame-view", authority));
            watches.add(retentionWatch("frame", frame));

            watches.add(retentionWatch(
                    "frame-arguments", frame.getArguments()));

            reportFrameEdges(scenario, "captured", frame, captured);
            reportFrameEdges(scenario, "unused", frame, unused);
            reportFrameEdges(scenario, "local-input", frame, localInput);
            reportFrameEdges(scenario, "cell", frame, cell);

        } else {

            assertTrue(
                    rawOwner == null,
                    "Unobserved capture unexpectedly owns an activation");
        }

        retentionCheckpoint(scenario, "owner-graph");

        return new RetentionSample(
                closure, List.copyOf(watches));
    }

    private static void removeAndRecreateCapturedBinding(
            RetentionSample sample,
            String scenario)
            throws Exception {

        var closure = sample.closure();

        var cell = closure.capturedCellsForRuntime()[0];

        var owner = assertInstanceOf(
                ProtosActivation.class,
                retentionField(cell, "owner"));

        var context = owner.materializedContextOrNullForRuntime();

        assertTrue(context != null);

        var previous = cell.valueOrNullForRuntime();

        assertTrue(previous != null);

        var authority =
                owner.publishedClosureLexicalAuthorityForRuntime();

        var frame = assertInstanceOf(
                MaterializedFrame.class,
                retentionField(authority, "frame"));

        context.removeLocalSlot("x");

        assertFalse(cell.isPresentForRuntime());
        assertTrue(cell.valueOrNullForRuntime() == null);

        reportFrameEdges(
                scenario + "-removed", "previous-value", frame, previous);

        var replacement = newObject();

        context.createLocalSlot("x", replacement);

        assertSame(
                cell,
                closure.capturedCellsForRuntime()[0]);

        assertSame(replacement, cell.valueOrNullForRuntime());

        assertSame(
                replacement,
                ProtosClosureInvoker.invoke(closure, List.of()));

        reportFrameEdges(
                scenario + "-recreated", "previous-value", frame, previous);

        retentionCheckpoint(scenario, "remove-recreate");

        Reference.reachabilityFence(previous);
    }

    private static List<RetentionWatch> exerciseRetention(
            Fixture fixture,
            ProtosClosureValue factory,
            String scenario,
            boolean observed)
            throws Exception {

        var sample = createRetentionSample(
                fixture, factory, scenario, observed);

        requireRetained(
                scenario + ":closure-held",
                sample,
                findRetentionWatch(sample, "closure"));

        requireRetained(
                scenario + ":closure-held",
                sample,
                findRetentionWatch(sample, "captured-cell"));

        requireRetained(
                scenario + ":closure-held",
                sample,
                findRetentionWatch(sample, "captured-value"));

        if (observed) {

            for (String name : List.of(
                    "unused-argument",
                    "local-input",
                    "context",
                    "owner",
                    "frame-view",
                    "frame",
                    "frame-arguments")) {

                requireRetained(
                        scenario + ":closure-held",
                        sample,
                        findRetentionWatch(sample, name));
            }

        } else {

            observeCollection(
                    scenario + ":closure-held",
                    List.of(
                            findRetentionWatch(
                                    sample, "unused-argument"),
                            findRetentionWatch(
                                    sample, "local-input")));
        }

        retentionCheckpoint(scenario, "holder-retained");

        if (observed) {

            removeAndRecreateCapturedBinding(sample, scenario);

            observeCollection(
                    scenario + ":old-binding-removed",
                    List.of(findRetentionWatch(
                            sample, "captured-value")));
        }

        Reference.reachabilityFence(sample);
        Reference.reachabilityFence(factory);

        return sample.watches();
    }

    private static void runRetentionScenario(
            Fixture fixture,
            String scenario,
            String characters,
            boolean observed)
            throws Exception {

        var factory = assertInstanceOf(
                ProtosClosureValue.class,
                run(fixture, characters));

        var watches = exerciseRetention(
                fixture, factory, scenario, observed);

        observeCollection(
                scenario + ":closure-dropped",
                watches);

        retentionCheckpoint(scenario, "closure-dropped");

        // The executable factory and its module remain alive.
        Reference.reachabilityFence(factory);
        Reference.reachabilityFence(fixture);

        System.out.println(
                "BATCH9C_SCENARIO_COMPLETED=" + scenario);
    }

    @Test
    void productionDirectCaptureRetention() throws Exception {

        withFixture(fixture -> runRetentionScenario(
                fixture,
                "direct",
                "(x, unused, input) => { localValue: input\n"
                        + "g: () => x\n"
                        + "g }",
                false));
    }

    @Test
    void productionTransitiveCaptureRetention() throws Exception {

        withFixture(fixture -> runRetentionScenario(
                fixture,
                "transitive",
                "(x, unused, input) => { localValue: input\n"
                        + "middle: () => { inner: () => x\n"
                        + "inner }\n"
                        + "middle() }",
                false));
    }

    @Test
    void productionObservedContextRetention() throws Exception {

        withFixture(fixture -> runRetentionScenario(
                fixture,
                "observed-context",
                "(x, unused, input) => { localValue: input\n"
                        + "g: () => x\n"
                        + "context }",
                true));
    }

    // ---- Helpers (the ProtosPerf025FrameMaterializationSliceTest fixture) --------

    private static void assertNone(List<String> names, String operation) {
        assertTrue(
                names.stream().noneMatch(name -> name.contains(operation)),
                () -> "unexpected " + operation + " in: " + names);
    }

    private static void assertContains(List<String> names, String operation) {
        assertTrue(
                names.stream().anyMatch(name -> name.contains(operation)),
                () -> "expected " + operation + " in: " + names);
    }

    private static long count(List<String> names, String operation) {
        return names.stream().filter(name -> name.contains(operation)).count();
    }

    private static int indexOf(List<String> names, String operation) {
        for (int index = 0; index < names.size(); index++) {
            if (names.get(index).contains(operation)) {
                return index;
            }
        }
        throw new AssertionError("expected " + operation + " in: " + names);
    }

    private static List<String> instructionNames(BytecodeNode node) {
        return node.getInstructionsAsList().stream().map(Instruction::getName).toList();
    }

    private static BytecodeNode activationNode(ClosureUnderTest closure) {
        return closure.plan.bytecodeActivationRootForTesting().getBytecodeNode();
    }

    private static ProtosActivation deferredInvocation(
            Fixture fixture, ProtosClosureValue closure, List<?> supplied) {
        return deferredInvocation(fixture, closure, supplied, new ProtosReturnHome());
    }

    private static ProtosActivation deferredInvocation(
            Fixture fixture, ProtosClosureValue closure, List<?> supplied, ProtosReturnHome home) {
        return ProtosActivation.forImmediateMethodInvocationWithReturnHomeForRuntime(
                closure,
                supplied,
                newObject(),
                newObject(),
                fixture.module.prelude().orElseThrow(),
                fixture.module.actorModuleState(),
                fixture.module.currentModuleKey().orElse(null),
                fixture.module.executionDomain(),
                home);
    }

    private record ClosureUnderTest(ProtosClosureValue closure, ProtosClosureExecutionPlan plan) {}

    private record Fixture(ProtosLanguage language, ProtosActivation module) {}

    private interface FixtureTest {
        void run(Fixture fixture) throws Exception;
    }

    private static void withFixture(FixtureTest test) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                synchronized (ProtosObjectValue.rootObject()) {
                    ProtosStandardObjectProtocol.install();
                }

                ProtosObjectValue contextPrototype = newObject();
                ProtosObjectValue bindings = new ProtosObjectValue(contextPrototype);
                ProtosObjectValue errorPrototype = newObject();
                bindings.createLocalSlot("Context", contextPrototype);
                bindings.createLocalSlot("Error", errorPrototype);
                bindings.createLocalSlot("SlotNotFound", new ProtosObjectValue(errorPrototype));
                // An escaped return whose home completed is the standard InvalidReturn Error.
                bindings.createLocalSlot("InvalidReturn", new ProtosObjectValue(errorPrototype));
                bindings.createLocalSlot("Array", newObject());
                bindings.freeze();

                test.run(new Fixture(
                        LANGUAGE_REF.get(null),
                        new ProtosPrelude(bindings, contextPrototype).newModuleActivation()));
            } finally {
                context.leave();
            }
        }
    }

    /** Runs a module source whose final expression is the Closure under test. */
    private static ClosureUnderTest closurePlan(Fixture fixture, String characters) {
        ProtosClosureValue closure =
                assertInstanceOf(ProtosClosureValue.class, run(fixture, characters));
        return new ClosureUnderTest(closure, closure.executionPlan().orElseThrow());
    }

    private static Object run(Fixture fixture, String characters) {
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, "i115-lazy-context.protos").build();
        CanonicalSequence canonical =
                (CanonicalSequence) new Canonicalizer().canonicalize(new ProtosParser(characters).parseProgram());
        return new CanonicalToBytecodeLowerer(fixture.language, source)
                .lowerRoot(canonical)
                .getCallTarget()
                .call(fixture.module);
    }

    private static ProtosObjectValue newObject() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject());
    }

    private static long unwrapNumber(Object value) {
        if (value instanceof Long longValue) {
            return longValue;
        }
        throw new AssertionError("expected a Protos integer result, got: " + value);
    }

    // Real P transfer stages and indirect reachability diagnostics.

    private record ProjectionRetentionSample(
            ProtosClosureValue holder,
            List<RetentionWatch> sourceWatches,
            List<RetentionWatch> holderWatches,
            RetentionWatch discardedProjection) {}

    private static void projectionCheckpoint(
            String scenario, String stage) {

        System.out.println(
                "BATCH9D_CHECKPOINT=" + scenario + ":" + stage);
    }

    private static ProtosObjectValue projectionRoot(
            ProtosClosureValue projection) {

        var environment =
                projection.capturedLexicalEnvironmentForRuntime();

        assertTrue(environment != null);
        assertFalse(environment.isDeferredForRuntime());

        var context =
                environment.materializedContextOrNullForRuntime();

        assertTrue(context != null);
        assertTrue(environment.outer() != null);
        assertFalse(environment.outer().isDeferredForRuntime());

        assertTrue(
                environment.outer().materializedContextOrNullForRuntime()
                        != null);

        assertTrue(environment.outer().outer() == null);

        return context;
    }

    private static void verifyProjection(
            String scenario,
            String stage,
            ProtosClosureValue original,
            ProtosClosureValue projection,
            ProtosObjectValue originalContext)
            throws Exception {

        assertTrue(original != projection);

        assertSame(
                original.definition(),
                projection.definition());

        assertSame(
                com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE,
                projection.capturedReceiver());

        assertTrue(projection.methodHome().isEmpty());
        assertTrue(projection.returnHome().isEmpty());

        assertTrue(
                projection.preparedExecutionPlanOrNullForRuntime()
                        == null);

        assertTrue(
                projection.executionPlanRematerializerForParallelRuntime()
                        .isPresent());

        var originalCells = original.capturedCellsForRuntime();
        var projectedCells = projection.capturedCellsForRuntime();

        assertEquals(originalCells.length, projectedCells.length);
        assertTrue(originalCells != projectedCells);

        for (int i = 0; i < projectedCells.length; i++) {

            var cell = projectedCells[i];

            assertTrue(originalCells[i] != cell);

            assertTrue(
                    cell.isDiscardedParallelCaptureForRuntime());

            assertFalse(cell.isPresentForRuntime());

            assertTrue(cell.valueOrNullForRuntime() == null);

            assertTrue(retentionField(cell, "owner") == null);
        }

        var root = projectionRoot(projection);

        assertTrue(
                projection.capturedLexicalEnvironmentForRuntime()
                        != original.capturedLexicalEnvironmentForRuntime());

        if (originalContext != null) {

            for (var environment =
                    projection.capturedLexicalEnvironmentForRuntime();
                    environment != null;
                    environment = environment.outer()) {

                assertTrue(
                        environment.materializedContextOrNullForRuntime()
                                != originalContext);
            }
        }

        assertFalse(root.hasLocalSlot("x"));
        assertFalse(root.hasLocalSlot("unused"));
        assertFalse(root.hasLocalSlot("localValue"));

        System.out.println(
                "BATCH9D_PROJECTION_BOUNDARY="
                        + scenario + ":" + stage + ":PASS");

        System.out.println(
                "BATCH9D_PROJECTED_CELLS="
                        + scenario + ":" + stage + ":"
                        + projectedCells.length);

        System.out.println(
                "BATCH9D_REMATERIALIZER="
                        + scenario + ":" + stage + ":PRESENT");
    }

    private static ProjectionRetentionSample createProjectionSample(
            Fixture fixture,
            ProtosClosureValue factory,
            String scenario,
            boolean observedContext,
            boolean keepDestination)
            throws Exception {

        var originalSample = createRetentionSample(
                fixture,
                factory,
                "projection-" + scenario,
                observedContext);

        var sourceClosure = originalSample.closure();

        var originalCell =
                sourceClosure.capturedCellsForRuntime()[0];

        var capturedValue = originalCell.valueOrNullForRuntime();

        assertTrue(capturedValue != null);

        ProtosObjectValue originalContext = null;

        if (observedContext) {

            var owner = assertInstanceOf(
                    ProtosActivation.class,
                    retentionField(originalCell, "owner"));

            originalContext =
                    owner.materializedContextOrNullForRuntime();

            assertTrue(originalContext != null);

        } else {

            assertTrue(
                    retentionField(originalCell, "owner") == null);
        }

        var receiver = newObject();
        var methodHome = newObject();

        var bound = sourceClosure.bindMethod(receiver, methodHome);

        assertSame(receiver, bound.capturedReceiver());
        assertSame(methodHome, bound.methodHome().orElseThrow());

        assertSame(
                originalCell,
                bound.capturedCellsForRuntime()[0]);

        var sourceWatches = new java.util.ArrayList<>(
                originalSample.watches());

        sourceWatches.add(
                retentionWatch("bound-closure", bound));

        sourceWatches.add(
                retentionWatch("source-receiver", receiver));

        sourceWatches.add(
                retentionWatch("source-method-home", methodHome));

        System.out.println(
                "BATCH9D_SOURCE_RETURN_HOME="
                        + scenario + ":"
                        + (bound.returnHome().isPresent()
                                ? "PRESENT" : "ABSENT"));

        projectionCheckpoint(scenario, "source");

        // Stage 1: the actual production source transfer.

        boolean[] semanticRecords = {false};

        var captured = ProtosParallelRuntime.captureValuesForTesting(
                List.of(bound, bound),
                fixture.module,
                semanticRecords);

        assertFalse(semanticRecords[0]);
        assertEquals(2, captured.size());

        var detached = assertInstanceOf(
                ProtosClosureValue.class,
                captured.get(0));

        assertSame(detached, captured.get(1));

        verifyProjection(
                scenario,
                "source-stage",
                bound,
                detached,
                originalContext);

        projectionCheckpoint(scenario, "source-stage");

        // Stage 2: the actual production destination transfer.

        var destination = fixture.module
                .prelude()
                .orElseThrow()
                .newModuleActivation();

        assertTrue(destination != fixture.module);

        var delivered = ProtosParallelRuntime.materializeValuesForTesting(
                captured,
                destination);

        assertEquals(2, delivered.size());

        var projected = assertInstanceOf(
                ProtosClosureValue.class,
                delivered.get(0));

        assertSame(projected, delivered.get(1));

        verifyProjection(
                scenario,
                "destination-stage",
                bound,
                projected,
                originalContext);

        assertTrue(projected != detached);

        assertTrue(
                detached.capturedCellsForRuntime()
                        != projected.capturedCellsForRuntime());

        assertTrue(
                detached.capturedCellsForRuntime()[0]
                        != projected.capturedCellsForRuntime()[0]);

        assertTrue(
                projectionRoot(detached)
                        != projectionRoot(projected));

        projectionCheckpoint(scenario, "destination-stage");

        // Verify that both transfers preserve the source binding.

        assertSame(
                originalCell,
                sourceClosure.capturedCellsForRuntime()[0]);

        assertSame(
                capturedValue,
                originalCell.valueOrNullForRuntime());

        assertSame(
                capturedValue,
                ProtosClosureInvoker.invoke(
                        sourceClosure, List.of()));

        projectionCheckpoint(scenario, "source-unmodified");

        var holder = keepDestination ? projected : detached;
        var peer = keepDestination ? detached : projected;

        var holderWatches = List.of(
                retentionWatch("projected-closure", holder),
                retentionWatch(
                        "projected-cell",
                        holder.capturedCellsForRuntime()[0]),
                retentionWatch(
                        "projected-root",
                        projectionRoot(holder)),
                retentionWatch(
                        "projected-rematerializer",
                        holder.executionPlanRematerializerForParallelRuntime()
                                .orElseThrow()));

        return new ProjectionRetentionSample(
                holder,
                List.copyOf(sourceWatches),
                holderWatches,
                retentionWatch("other-projection", peer));
    }

    private static List<RetentionWatch> exerciseProjectionRetention(
            Fixture fixture,
            ProtosClosureValue factory,
            String scenario,
            boolean observedContext,
            boolean keepDestination)
            throws Exception {

        var sample = createProjectionSample(
                fixture,
                factory,
                scenario,
                observedContext,
                keepDestination);

        observeCollection(
                scenario + ":projection-held:source",
                sample.sourceWatches());

        observeCollection(
                scenario + ":projection-held:peer",
                List.of(sample.discardedProjection()));

        for (var watch : sample.holderWatches()) {

            requireRetained(
                    scenario + ":projection-held",
                    sample.holder(),
                    watch);
        }

        assertFalse(
                sample.holder().capturedCellsForRuntime()[0]
                        .isPresentForRuntime());

        assertTrue(
                sample.holder()
                        .preparedExecutionPlanOrNullForRuntime()
                        == null);

        projectionCheckpoint(scenario, "holder-retained");

        var watches = new java.util.ArrayList<>(
                sample.sourceWatches());

        watches.addAll(sample.holderWatches());
        watches.add(sample.discardedProjection());

        java.lang.ref.Reference.reachabilityFence(sample);
        java.lang.ref.Reference.reachabilityFence(factory);

        return List.copyOf(watches);
    }

    private static void runProjectionRetention(
            Fixture fixture,
            boolean observedContext,
            boolean keepDestination)
            throws Exception {

        String scenario =
                (observedContext ? "observed" : "direct")
                + "-"
                + (keepDestination ? "destination" : "source");

        String characters = observedContext
                ? "(x, unused, input) => { localValue: input\n"
                        + "g: () => x\n"
                        + "context }"
                : "(x, unused, input) => { localValue: input\n"
                        + "g: () => x\n"
                        + "g }";

        var factory = assertInstanceOf(
                ProtosClosureValue.class,
                run(fixture, characters));

        var watches = exerciseProjectionRetention(
                fixture,
                factory,
                scenario,
                observedContext,
                keepDestination);

        observeCollection(
                scenario + ":projection-dropped",
                watches);

        projectionCheckpoint(scenario, "holder-dropped");

        java.lang.ref.Reference.reachabilityFence(factory);
        java.lang.ref.Reference.reachabilityFence(fixture);

        System.out.println(
                "BATCH9D_SCENARIO_COMPLETED=" + scenario);
    }

    @Test
    void productionDirectParallelSourceRetention() throws Exception {

        withFixture(fixture ->
                runProjectionRetention(fixture, false, false));
    }

    @Test
    void productionDirectParallelDestinationRetention() throws Exception {

        withFixture(fixture ->
                runProjectionRetention(fixture, false, true));
    }

    @Test
    void productionObservedParallelSourceRetention() throws Exception {

        withFixture(fixture ->
                runProjectionRetention(fixture, true, false));
    }

    @Test
    void productionObservedParallelDestinationRetention() throws Exception {

        withFixture(fixture ->
                runProjectionRetention(fixture, true, true));
    }

}
