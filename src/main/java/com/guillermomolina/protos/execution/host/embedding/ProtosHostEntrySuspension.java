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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain.HostEntryExtent;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain.HostEntryWait;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosExecutionAbandoned;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleSafepoint;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * PLAT054-3E2 suspension of an outermost standard-embedding host entry ({@code
 * FUTURES_AND_TASKS.md} §29, Suspendible host-initiated RootActor entries, HOST-FUT-1).
 *
 * <p>The entry stays on its Task-free call path: the compact direct call, or, for a Closure without
 * a compact target, the shared C-prime entry root ({@link #executeSelected}). Nothing here is allocated unless an
 * explicit suspension point actually finds its prerequisite pending: the domain only records the
 * {@link HostEntryExtent} of the running entry. A pending {@code Future.value()} then registers one
 * ordinary Future observer atomically with the pending-state check and returns the same
 * backend-private {@link ProtosNativeSuspension} leaf a Task uses, so the Bytecode roots between the
 * leaf and the entry yield the exact C-prime continuation. No second evaluator and no replay
 * exist: resumption continues that continuation, and the leaf re-projects the terminal outcome
 * through the ordinary §29 rules.
 *
 * <p>Custody: the suspended continuation is retained only by the host thread that is blocked in
 * {@link #resumeAfterWaits} while it still holds the RootActor entry, so RootActor exclusivity and
 * the unsafe-concurrent-entry rejection are unchanged. While blocked it dispatches the RootActor's
 * own runnable work (which may be what terminalizes the Future) and otherwise parks in a
 * Truffle-interruptible region, so a cancelling Context close interrupts it. Process termination
 * or Context finalization ends the wait: the observer is removed, the continuation is dropped
 * without resuming guest code, and the host observes termination. The observed Future is never
 * cancelled by this.
 */
final class ProtosHostEntrySuspension {
    private ProtosHostEntrySuspension() {}

    /**
     * Test-only, read-only observation; null in production. Called on the entry thread once a
     * host entry holds its suspended continuation and is about to wait for the observed Future.
     * It changes nothing in the HOST-FUT-1 protocol.
     */
    static volatile java.util.function.Consumer<ProtosFutureValue> suspendedForTesting;

    /** Whether {@code activation} executes directly inside a suspendible outermost host entry. */
    static boolean suspendible(ProtosActivation activation) {
        ProtosActorExecutionDomain domain = activation.executionDomain();
        return domain != null
                && domain.hostEntryExtentForRuntime() == HostEntryExtent.SUSPENDIBLE
                && activation.task().isEmpty();
    }

    /**
     * The host-entry continuation body of {@code Future.value()}: the terminal outcome now, or the
     * suspension leaf whose resumer projects the terminal outcome after the registered observer
     * fired.
     */
    @TruffleBoundary
    static Object awaitFuture(ProtosActivation activation, ProtosFutureValue observed) {
        FutureDependency dependency = new FutureDependency(observed);
        // Registration and the pending check share the Future monitor: no terminalization is lost.
        observed.observe(dependency);
        if (dependency.isReady()) {
            return observed.observeValue(activation);
        }
        HostEntryWait wait = activation.executionDomain().hostEntryWaitForRuntime();
        if (wait == null) {
            dependency.release();
            throw new IllegalStateException("a host entry without its own wait cannot suspend");
        }
        // The entry's own thread keeps this stack: wait here and finish the observation in place.
        try {
            wait.await(dependency);
        } catch (RuntimeException | Error abandoned) {
            dependency.release();
            throw abandoned;
        }
        return observed.observeValue(activation);
    }

    /**
     * The wait of a Task its host caller drives, such as the root Task of a host evaluation, when
     * the Task has no stack-preserving thread: it waits on the host thread itself, which keeps the
     * stack, dispatching the domain's other work meanwhile, exactly like a host entry. A pending
     * cancellation of the Task is honored first. Another Task of a Process without guest threads
     * cannot suspend (D306-A), so no other wait is ever nested below this one.
     */
    @TruffleBoundary
    static Object awaitHostDrivenTask(
            ProtosActivation activation, ProtosTask task, ProtosFutureValue observed) {
        FutureDependency dependency = new FutureDependency(observed);
        // Registration and the pending check share the Future monitor: no terminalization is lost.
        observed.observe(dependency);
        ProtosActorExecutionDomain domain = activation.executionDomain();
        try {
            while (true) {
                if (task.cancellationRequested()) {
                    throw ProtosBytecodeTaskExecution.beginCancellationTransfer(
                            task, "host-driven wait");
                }
                if (dependency.isReady()) {
                    break;
                }
                if (domain.dispatchOne()) {
                    continue;
                }
                TruffleSafepoint.setBlockedThreadInterruptible(
                        null,
                        waiting ->
                                waiting.awaitHostEntryWakeupForRuntime(
                                        () -> dependency.isReady() || task.cancellationRequested()),
                        domain);
            }
        } finally {
            dependency.release();
        }
        return observed.observeValue(activation);
    }

    /**
     * The in-place wait of an embedded RootActor entry: dispatches the RootActor's own runnable
     * work, which may be what terminalizes the dependency, and otherwise blocks Truffle-interruptibly.
     * Process termination or Context finalization ends it by abandoning the entry.
     */
    static HostEntryWait embeddedEntryWait(ProtosEmbeddedProcess embedding) {
        Objects.requireNonNull(embedding, "embedding");
        return dependency -> awaitEmbeddedEntry(embedding, dependency);
    }

    @TruffleBoundary
    private static void awaitEmbeddedEntry(
            ProtosEmbeddedProcess embedding, ProtosTask.WaitDependency dependency) {
        ProtosActorExecutionDomain domain = embedding.rootExecutionDomain();
        // Actor-local work dispatched while waiting is not inside this entry's Bytecode extent.
        HostEntryExtent entryExtent = domain.swapHostEntryExtentForRuntime(HostEntryExtent.NONE);
        HostEntryWait entryWait = domain.swapHostEntryWaitForRuntime(null);
        try {
            java.util.function.Consumer<ProtosFutureValue> observation = suspendedForTesting;
            if (observation != null && dependency instanceof FutureDependency observer) {
                observation.accept(observer.future);
            }
            while (true) {
                // Liveness first: a terminated entry never resumes, even when ready (§29 rule 5).
                if (!embedding.hostEntryMayResume()) {
                    throw new ProtosExecutionAbandoned();
                }
                if (dependency.isReady()) {
                    return;
                }
                if (domain.dispatchOne()) {
                    continue;
                }
                TruffleSafepoint.setBlockedThreadInterruptible(
                        null,
                        waiting ->
                                waiting.awaitHostEntryWakeupForRuntime(
                                        () ->
                                                dependency.isReady()
                                                        || !embedding.hostEntryMayResume()),
                        domain);
            }
        } finally {
            domain.swapHostEntryWaitForRuntime(entryWait);
            domain.swapHostEntryExtentForRuntime(entryExtent);
        }
    }

    /**
     * Drives a host-entry call whose body yielded {@code outcome} until it
     * produces its ordinary result. I115: the pending result belongs to the
     * callee frames, whose roots own their ReturnHomes; the driver only waits
     * and resumes.
     */
    @TruffleBoundary
    static Object resumeAfterWaits(ProtosEmbeddedProcess embedding, Object outcome) {
        return drive(embedding, outcome);
    }

    /**
     * An outermost host entry of a Closure through the shared dispatcher,
     * suspendible exactly like a source entry: the host-entry extent of the
     * caller's domain lets suspension-capable builtins yield.
     */
    @TruffleBoundary
    static Object executeSelected(
            ProtosEmbeddedProcess embedding,
            ProtosClosureValue closure,
            Object[] supplied,
            ProtosActivation caller) {
        Object outcome;

            outcome =
                    Objects.requireNonNull(
                            ProtosCallRequest.call(closure, supplied, caller).callUncached(),
                            "host entry returned null");

        return drive(embedding, outcome);
    }

    private static Object drive(ProtosEmbeddedProcess embedding, Object outcome) {
        Objects.requireNonNull(embedding, "embedding");
        while (ProtosTailCallContinuation.isPending(outcome)) {
            Object continuation = outcome;
            awaitReady(embedding, suspensionLeaf(continuation).dependency(), continuation);

                outcome =
                        Objects.requireNonNull(
                                ProtosTailCallContinuation.resume(
                                        continuation, ProtosNullValue.INSTANCE),
                                "resumed host-entry continuation returned null");

        }
        return ProtosNumericValueSupport.guestValue(outcome);
    }

    private static void awaitReady(
            ProtosEmbeddedProcess embedding,
            ProtosTask.WaitDependency dependency,
            Object continuation) {
        ProtosActorExecutionDomain domain = embedding.rootExecutionDomain();
        // Actor-local work dispatched while waiting is not inside this entry's Bytecode extent.
        HostEntryExtent entryExtent = domain.swapHostEntryExtentForRuntime(HostEntryExtent.NONE);
        boolean ready = false;
        try {
            java.util.function.Consumer<ProtosFutureValue> observation = suspendedForTesting;
            if (observation != null && dependency instanceof FutureDependency observer) {
                observation.accept(observer.future);
            }
            while (true) {
                /*
                 * Liveness first: termination itself may terminalize the observed Future (Actor
                 * TERMINATING cancels registered non-Task Futures), and a terminated entry must
                 * not resume even when its dependency became ready (§29 rule 5).
                 */
                if (!embedding.hostEntryMayResume()) {
                    throw embedding.suspendedEntryTerminated();
                }
                if (dependency.isReady()) {
                    break;
                }
                if (domain.dispatchOne()) {
                    continue;
                }
                TruffleSafepoint.setBlockedThreadInterruptible(
                        null,
                        waiting ->
                                waiting.awaitHostEntryWakeupForRuntime(
                                        () ->
                                                dependency.isReady()
                                                        || !embedding.hostEntryMayResume()),
                        domain);
            }
            ready = true;
        } finally {
            domain.swapHostEntryExtentForRuntime(entryExtent);
            if (!ready) {
                // Abandoned: never resumed, so release the wait and close the return home.
                if (dependency instanceof FutureDependency observer) {
                    observer.release();
                }
                // Inner continuations first, then the homes their frames own.
                ProtosTailCallContinuation.abandon(continuation);
            }
        }
    }

    /**
     * Drives one persistent CLI REPL submitted unit ({@code FUTURES_AND_TASKS.md} §29, Persistent
     * CLI REPL execution and suspension) on the same C-prime continuation path as a host entry.
     *
     * <p>Every guest segment runs under the scheduler's ordinary execution admission of the
     * attached {@code actor} with the {@link HostEntryExtent#SUSPENDIBLE} extent installed only
     * for that segment. A pending outcome releases the admission, so the scheduler runs eligible
     * Actor-local work, and this host thread waits for the registered observer or the end of
     * {@code live} without dispatching anything. The exact continuation is then resumed once under
     * a fresh admission. The terminal value or escaping {@link ProtosSignalException} is projected
     * by {@code project}/{@code projectError} while that admission is still held, so no live guest
     * value leaves it. When {@code live} ends first, the continuation is abandoned under a
     * cleanup-only admission and the unit ends with a host-side termination failure.
     *
     * <p>The caller holds the unit's Task-free execution reservation for the whole call.
     */
    @TruffleBoundary
    static <R> R drivePersistentUnit(
            ProtosActorScheduler scheduler,
            ProtosActor actor,
            Supplier<Object> firstSegment,
            Function<Object, R> project,
            Function<ProtosSignalException, R> projectError,
            BooleanSupplier live) {
        ProtosActorExecutionDomain domain = actor.executionDomain();
        HostEntryWait unitWait =
                dependency -> awaitPersistentInPlace(scheduler, actor, domain, dependency, live);
        try {
            return drivePersistentSegments(
                    scheduler, actor, domain, unitWait, firstSegment, project, projectError, live);
        } catch (ProtosExecutionAbandoned abandoned) {
            throw persistentUnitTerminated();
        }
    }

    private static <R> R drivePersistentSegments(
            ProtosActorScheduler scheduler,
            ProtosActor actor,
            ProtosActorExecutionDomain domain,
            HostEntryWait unitWait,
            Supplier<Object> firstSegment,
            Function<Object, R> project,
            Function<ProtosSignalException, R> projectError,
            BooleanSupplier live) {
        Object step =
                scheduler.runPersistentSegment(
                        actor,
                        false,
                        () -> persistentSegment(domain, unitWait, firstSegment, project, projectError));
        while (!(step instanceof Projected)) {
            Object continuation = step;
            ProtosTask.WaitDependency dependency = suspensionLeaf(continuation).dependency();
            boolean[] started = new boolean[1];
            try {
                if (awaitPersistentDependency(domain, dependency, live)) {
                    step =
                            scheduler.runPersistentSegment(
                                    actor,
                                    false,
                                    () -> {
                                        // Rechecked under admission: a terminated unit never resumes.
                                        if (!live.getAsBoolean()) {
                                            return continuation;
                                        }
                                        started[0] = true;
                                        return persistentSegment(
                                                domain,
                                                unitWait,
                                                () ->
                                                        ProtosTailCallContinuation.resume(
                                                                continuation,
                                                                ProtosNullValue.INSTANCE),
                                                project,
                                                projectError);
                                    });
                }
            } catch (IllegalStateException refused) {
                if (started[0]) {
                    throw refused;
                }
                // Termination won the admission race; the continuation is abandoned below.
            } finally {
                if (!started[0]) {
                    abandonPersistent(scheduler, actor, dependency, continuation);
                }
            }
            if (!started[0]) {
                throw persistentUnitTerminated();
            }
        }
        @SuppressWarnings("unchecked")
        R presentation = (R) ((Projected) step).presentation();
        return presentation;
    }

    /** A terminal outcome already projected under admission; never a guest value. */
    private record Projected(Object presentation) {}

    private static <R> Object persistentSegment(
            ProtosActorExecutionDomain domain,
            HostEntryWait unitWait,
            Supplier<Object> body,
            Function<Object, R> project,
            Function<ProtosSignalException, R> projectError) {
        Object outcome;
        HostEntryExtent previous = domain.swapHostEntryExtentForRuntime(HostEntryExtent.SUSPENDIBLE);
        HostEntryWait previousWait = domain.swapHostEntryWaitForRuntime(unitWait);
        try {
            outcome = Objects.requireNonNull(body.get(), "persistent unit returned null");
        } catch (ProtosSignalException escaped) {
            domain.swapHostEntryExtentForRuntime(previous);
            previous = null;
            // The unit has no Task, so the escaping occurrence is its terminal failure.
            escaped.attachTerminalDiagnosticTraceForRuntime(
                    ProtosDiagnosticTraceCapture.capture(escaped));
            return new Projected(projectError.apply(escaped));
        } finally {
            domain.swapHostEntryWaitForRuntime(previousWait);
            if (previous != null) {
                domain.swapHostEntryExtentForRuntime(previous);
            }
        }
        if (ProtosTailCallContinuation.isPending(outcome)) {
            return outcome;
        }
        return new Projected(project.apply(ProtosNumericValueSupport.guestValue(outcome)));
    }

    /**
     * The in-place wait of a persistent REPL unit: releases the unit's scheduler admission so the
     * scheduler runs the Actor's eligible work, waits for {@code dependency} or the end of {@code
     * live}, and reacquires the admission. A unit that can no longer resume is abandoned under a
     * cleanup-only admission and runs no further guest code.
     */
    @TruffleBoundary
    private static void awaitPersistentInPlace(
            ProtosActorScheduler scheduler,
            ProtosActor actor,
            ProtosActorExecutionDomain domain,
            ProtosTask.WaitDependency dependency,
            BooleanSupplier live) {
        HostEntryExtent entryExtent = domain.swapHostEntryExtentForRuntime(HostEntryExtent.NONE);
        HostEntryWait entryWait = domain.swapHostEntryWaitForRuntime(null);
        boolean resumable;
        try {
            resumable =
                    scheduler.releasePersistentSegmentWhile(
                            actor, () -> awaitPersistentDependency(domain, dependency, live));
        } finally {
            domain.swapHostEntryWaitForRuntime(entryWait);
            domain.swapHostEntryExtentForRuntime(entryExtent);
        }
        // Rechecked under admission: a terminated unit never resumes.
        if (!resumable || !live.getAsBoolean()) {
            throw new ProtosExecutionAbandoned();
        }
    }

    /** Waits without dispatching: the attached scheduler runs the Actor's eligible work. */
    private static boolean awaitPersistentDependency(
            ProtosActorExecutionDomain domain,
            ProtosTask.WaitDependency dependency,
            BooleanSupplier live) {
        java.util.function.Consumer<ProtosFutureValue> observation = suspendedForTesting;
        if (observation != null && dependency instanceof FutureDependency observer) {
            observation.accept(observer.future);
        }
        while (true) {
            // Liveness first: termination may itself terminalize the observed Future.
            if (!live.getAsBoolean()) {
                return false;
            }
            if (dependency.isReady()) {
                return true;
            }
            TruffleSafepoint.setBlockedThreadInterruptible(
                    null,
                    waiting ->
                            waiting.awaitAttachedHostEntryWakeupForRuntime(
                                    () -> dependency.isReady() || !live.getAsBoolean()),
                    domain);
        }
    }

    /** Releases the exact observer and abandons the never-resumed continuation; runs no guest code. */
    private static void abandonPersistent(
            ProtosActorScheduler scheduler,
            ProtosActor actor,
            ProtosTask.WaitDependency dependency,
            Object continuation) {
        Runnable cleanup =
                () -> {
                    if (dependency instanceof FutureDependency observer) {
                        observer.release();
                    }
                    ProtosTailCallContinuation.abandon(continuation);
                };
        scheduler.runPersistentSegment(
                actor,
                true,
                () -> {
                    cleanup.run();
                    return null;
                });
    }

    @TruffleBoundary
    private static IllegalStateException persistentUnitTerminated() {
        return new IllegalStateException(
                "the Protos Process terminated while a REPL input was suspended");
    }

    private static ProtosNativeSuspension suspensionLeaf(Object top) {
        Object current = ProtosTailCallContinuation.suspensionLeaf(top);
        if (!(current instanceof ProtosNativeSuspension suspension)) {
            throw new IllegalStateException(
                    "host-entry C-prime suspension requires a native suspension leaf");
        }
        return suspension;
    }

    /** One host entry's ordinary observer of one pending Future; inert once terminal. */
    private static final class FutureDependency
            implements ProtosTask.WaitDependency, ProtosFutureValue.Observer {
        private final ProtosFutureValue future;
        private volatile boolean ready;

        private FutureDependency(ProtosFutureValue future) {
            this.future = future;
        }

        @Override
        public void terminal(ProtosFutureValue terminal) {
            ready = true;
            future.domain().wakeHostEntryWaiterForRuntime();
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        void release() {
            future.removeObserver(this);
        }
    }
}
