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
package com.guillermomolina.protos.runtime;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleSafepoint;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Actor-local cooperative scheduling domain.
 *
 * <p>The ordinary runnable queue is FIFO for this implementation. FIFO is an implementation
 * policy, not a new language-level total ordering guarantee; it also satisfies weak fairness for
 * continuously runnable tasks when dispatch continues. Targeted runtime-completion controls are
 * Actor-private machinery and never change the relative FIFO order of unrelated ordinary runnable
 * work.
 */
public final class ProtosActorExecutionDomain {
    private static final Runnable NOOP_WAKEUP = () -> {};
    private static final Runnable NOOP_DISCARD = () -> {};

    private static final class TargetedRuntimeCompletion {
        private final ProtosFutureValue future;
        private final BooleanSupplier completion;
        private final Runnable onDiscard;
        private final boolean committedClose;

        private TargetedRuntimeCompletion(
                ProtosFutureValue future,
                BooleanSupplier completion,
                Runnable onDiscard,
                boolean committedClose) {
            this.future = Objects.requireNonNull(future, "future");
            this.completion = Objects.requireNonNull(completion, "completion");
            this.onDiscard = Objects.requireNonNull(onDiscard, "onDiscard");
            this.committedClose = committedClose;
        }
    }

    private final ArrayDeque<Object> runnable = new ArrayDeque<>();
    private boolean actorTerminationBegun;
    private final ArrayDeque<TargetedRuntimeCompletion> targetedRuntimeCompletions =
            new ArrayDeque<>();
    /*
     * PERF025-G2: Task is backend-private runtime identity and live-task iteration order is not a
     * Protos semantic. Exact Task enumeration is retained for Actor TERMINATING cancellation.
     *
     * The registries below are ordered linear storage guarded by this domain's monitor. Membership,
     * insertion and removal compare instance identity only (see addIdentity, containsIdentity and
     * removeIdentity), so each registered object has at most one entry in registration order.
     */
    private final List<ProtosTask> liveTasks = new ArrayList<>();
    private final List<ProtosIoOperation> actorIoOperations = new ArrayList<>();
    private final List<ProtosIoReleaseExecution> actorIoReleases = new ArrayList<>();
    private final List<ProtosIoLifecycle> actorIoLifecycleCleanup = new ArrayList<>();
    private final List<ProtosFutureValue> actorNonTaskFutures = new ArrayList<>();
    private ProtosActor ownerActor;
    private Runnable schedulerWakeup = NOOP_WAKEUP;
    /*
     * PLAT054-3E2: confined to the thread that holds the RootActor host entry (entry admission
     * publishes it between entries), so it needs no monitor.
     */
    private HostEntryExtent hostEntryExtent = HostEntryExtent.NONE;
    private int activeTargetedRuntimeCompletions;
    /*
     * I158: invalidated Actor initializations whose C-prime transports still await their abandon
     * under this domain's exclusive ownership. Termination cannot complete before they are freed.
     */
    private int pendingBootstrapCleanups;
    /**
     * Task-free execution custody currently reserved: executing Actor initialization segments
     * (I158) and persistent CLI REPL submitted units, including a suspended unit until its
     * continuation completed or was abandoned. Never Tasks.
     */
    private int activeTaskFreeExecutionReservations;

    /**
     * PLAT054-3E2 ({@code FUTURES_AND_TASKS.md} §29, Suspendible host-initiated RootActor entries):
     * what the non-Task guest code currently executing in this domain may do at an explicit
     * suspension point. Task-owned execution never consults it.
     */
    public enum HostEntryExtent {
        /** No host entry governs the current execution; ordinary non-Task rules apply. */
        NONE,
        /**
         * Directly inside an outermost host entry with only Bytecode frames between the
         * suspension point and the entry, so a C-prime continuation can reach the entry's driver.
         */
        SUSPENDIBLE,
        /**
         * Inside a host entry but within a callback of a synchronous foreign operation (including
         * a nested host entry): an actual suspension is rejected with a fresh {@code Error}.
         */
        SYNCHRONOUS,
        /**
         * I158 / D251-A1 ({@code FUTURES_AND_TASKS.md} §29, Actor initialization suspension): a
         * segment of the single Task-free Actor initialization continuation is executing, with
         * only Bytecode frames between an explicit suspension point and the bootstrap C-prime
         * root. Installed only while such a segment runs and removed when it suspends or ends; it
         * is never inferred from the INITIALIZING lifecycle, never authorizes ordinary host entries,
         * and a synchronous foreign callback replaces it with {@link #SYNCHRONOUS}.
         */
        BOOTSTRAP
    }

    private HostEntryWait hostEntryWait;

    public HostEntryExtent hostEntryExtentForRuntime() {
        return hostEntryExtent;
    }

    /** Installs {@code next} and returns the previous extent, which the caller must restore. */
    public HostEntryExtent swapHostEntryExtentForRuntime(HostEntryExtent next) {
        HostEntryExtent previous = hostEntryExtent;
        hostEntryExtent = Objects.requireNonNull(next, "next");
        return previous;
    }

    /**
     * How a suspension point directly inside a {@link HostEntryExtent#SUSPENDIBLE} entry of this
     * domain waits in place for a registered dependency. It returns once the dependency is ready,
     * or throws {@link ProtosExecutionAbandoned} when the entry can no longer resume.
     */
    @FunctionalInterface
    public interface HostEntryWait {
        void await(ProtosTask.WaitDependency dependency);
    }

    /** The in-place wait of the entry currently governing this domain, or {@code null}. */
    public HostEntryWait hostEntryWaitForRuntime() {
        return hostEntryWait;
    }

    /** Installs {@code next} (nullable) and returns the previous wait, which the caller restores. */
    public HostEntryWait swapHostEntryWaitForRuntime(HostEntryWait next) {
        HostEntryWait previous = hostEntryWait;
        hostEntryWait = next;
        return previous;
    }

    /** Wakes the host threads that wait on this domain, so they re-check their condition. */
    public synchronized void wakeHostEntryWaiterForRuntime() {
        notifyAll();
    }

    /**
     * Blocks the suspended host entry's thread until runnable Actor-local work exists or {@code
     * wake} holds. {@code wake} is evaluated under this monitor, and every source that can make it
     * true notifies this monitor after changing its state, so no wakeup is lost; a spurious return
     * is harmless because the caller re-checks.
     */
    public synchronized void awaitHostEntryWakeupForRuntime(BooleanSupplier wake)
            throws InterruptedException {
        awaitHostEntryWakeup(wake, true);
    }

    /**
     * Blocks a suspended persistent REPL unit's host thread until {@code wake} holds. Its Actor is
     * attached to a scheduler that runs the Actor-local work itself, so runnable work is not a
     * reason to return. The same monitor and notification sources as {@link
     * #awaitHostEntryWakeupForRuntime} apply.
     */
    public synchronized void awaitAttachedHostEntryWakeupForRuntime(BooleanSupplier wake)
            throws InterruptedException {
        awaitHostEntryWakeup(wake, false);
    }

    private void awaitHostEntryWakeup(BooleanSupplier wake, boolean localWorkWakes)
            throws InterruptedException {
        if (localWorkWakes && (!runnable.isEmpty() || !targetedRuntimeCompletions.isEmpty())) {
            return;
        }
        if (!wake.getAsBoolean()) {
            wait();
        }
    }

    public ProtosTask createTask(
            ProtosTask parent, Object associatedFuture, ProtosTask.Continuation continuation) {
        Objects.requireNonNull(continuation, "continuation");
        ProtosTask task = new ProtosTask(this, parent, associatedFuture, continuation);
        boolean cancelOnStart = registerNewTask(task, parent);
        enqueue(task);
        if (cancelOnStart) {
            task.requestCancellation();
        }
        return task;
    }

    /**
     * Registers a fresh parentless Task and runs its first segment directly on the calling
     * (Actor-owning) execution path, without the runnable-queue round-trip of
     * {@link #createTask(ProtosTask, Object, ProtosTask.Continuation)}.
     *
     * <p>Registration, ownership and TERMINATED rejection are identical to {@code createTask}. When
     * the Actor is already TERMINATING, cancellation is recorded before the first segment starts, so
     * {@link ProtosTask#runContinuation()} observes it at the first-execution boundary instead of
     * running the ordinary continuation. If the segment suspends or becomes runnable again, the
     * Task re-enters the ordinary queue exactly as a queue-dispatched Task would. The caller
     * continues with {@link #dispatchUntilTerminal} for any remaining work.
     */
    public ProtosTask runFreshRootTaskDirectly(ProtosTask.Continuation continuation) {
        return runFreshRootTaskDirectly(continuation, null);
    }

    /**
     * Associates the exact fresh Task with its host caller before registration or dispatch.
     * The optional association runs outside the domain monitor; if it fails, no live Task has
     * been registered. It may retain an ordinary cancellation request for first execution.
     */
    public ProtosTask runFreshRootTaskDirectly(
            ProtosTask.Continuation continuation, Consumer<ProtosTask> association) {
        Objects.requireNonNull(continuation, "continuation");
        ProtosTask task = new ProtosTask(this, null, null, continuation);
        task.markHostDrivenForRuntime();
        if (association != null) {
            association.accept(task);
        }
        boolean cancelOnStart = registerNewTask(task, null);
        if (cancelOnStart) {
            task.requestCancellation();
        }
        if (!task.beginDirectDispatch()) {
            throw new IllegalStateException("fresh root task could not begin direct dispatch");
        }
        task.runContinuation();
        return task;
    }

    /** @return whether the owning Actor is already TERMINATING, so the Task must start cancelled */
    private boolean registerNewTask(ProtosTask task, ProtosTask parent) {
        synchronized (this) {
            if (parent != null && parent.owner() != this) {
                throw new IllegalArgumentException("structured parent belongs to another Actor domain");
            }
            if (ownerActor != null
                    && ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATED) {
                throw new IllegalStateException("terminated Actor cannot create Actor-local tasks");
            }
            if (parent != null) {
                parent.addChild(task);
            }
            addIdentity(liveTasks, task);
            return ownerActor != null
                    && ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATING;
        }
    }

    public ProtosTask createTask(Object associatedFuture, ProtosTask.Continuation continuation) {
        return createTask(null, associatedFuture, continuation);
    }

    void enqueue(ProtosTask task) {
        Objects.requireNonNull(task, "task");
        Runnable wakeup = null;
        synchronized (this) {
            requireOwned(task);
            if (task.markQueued()) {
                runnable.addLast(task);
                notifyAll();
                wakeup = schedulerWakeup;
            }
        }
        if (wakeup != null) {
            runSchedulerWakeup(wakeup);
        }
    }

    /**
     * PERF019 runtime-only publication for one caller-domain logical-Case completion.
     *
     * <p>This is not a guest scheduling API. The completion runs only after this Actor obtains
     * execution ownership. It may nominate only the exact Future waiter made runnable by its own
     * winning terminal transition.
     */
    public void enqueueTargetedFutureCompletionForRuntime(
            ProtosFutureValue future,
            BooleanSupplier completion) {
        enqueueTargetedFutureCompletionForRuntime(
                future, completion, NOOP_DISCARD);
    }

    /**
     * Host-only cleanup when an Actor termination discards a completion.
     * onDiscard must never perform guest execution.
     */
    public void enqueueTargetedFutureCompletionForRuntime(
            ProtosFutureValue future,
            BooleanSupplier completion,
            Runnable onDiscard) {
        enqueueTargetedFutureCompletionForRuntime(
                future, completion, onDiscard, false);
    }

    /**
     * Publishes the outcome of an already-committed lifecycle close.
     *
     * <p>Unlike an ordinary runtime completion, this publication may continue
     * during TERMINATING while live Tasks still own cancellation cleanup.
     * The callback executes in the Actor domain, never on the host thread.
     * It cannot create a new Task, dispatch a message or revive a terminated Actor.
     */
    public void enqueueCommittedLifecycleCloseCompletionForRuntime(
            ProtosFutureValue future,
            BooleanSupplier completion,
            Runnable onDiscard) {
        enqueueTargetedFutureCompletionForRuntime(
                future, completion, onDiscard, true);
    }

    private void enqueueTargetedFutureCompletionForRuntime(
            ProtosFutureValue future,
            BooleanSupplier completion,
            Runnable onDiscard,
            boolean committedClose) {
        Objects.requireNonNull(future, "future");
        Objects.requireNonNull(completion, "completion");
        Objects.requireNonNull(onDiscard, "onDiscard");
        if (future.domain() != this) {
            throw new IllegalArgumentException(
                    "targeted Future completion belongs to another Actor domain");
        }

        Runnable wakeup;
        synchronized (this) {
            ProtosActor.LifecycleState lifecycle =
                    ownerActor == null ? null : ownerActor.lifecycleState();
            boolean terminating =
                    actorTerminationBegun
                            || lifecycle == ProtosActor.LifecycleState.TERMINATING
                            || lifecycle == ProtosActor.LifecycleState.TERMINATED;

            if (terminating
                    && (!committedClose
                            || lifecycle != ProtosActor.LifecycleState.TERMINATING
                            || liveTasks.isEmpty())) {
                throw new IllegalStateException(
                        "terminating Actor cannot accept targeted runtime completion");
            }

            targetedRuntimeCompletions.addLast(
                    new TargetedRuntimeCompletion(
                            future, completion, onDiscard, committedClose));
            notifyAll();
            wakeup = schedulerWakeup;
        }
        runSchedulerWakeup(wakeup);
    }

    /** PLAT029 readiness publication for one already-registered Actor-local I/O operation. */
    @TruffleBoundary
    void enqueueActorIoOperationForRuntime(ProtosIoOperation operation) {
        Objects.requireNonNull(operation, "operation");
        Runnable wakeup = null;
        synchronized (this) {
            if (!containsIdentity(actorIoOperations, operation)) {
                return;
            }
            runnable.addLast(operation);
            notifyAll();
            wakeup = schedulerWakeup;
        }
        if (wakeup != null) {
            runSchedulerWakeup(wakeup);
        }
    }

    /** PLAT030 readiness publication for one registered lifecycle-release C-prime owner. */
    @TruffleBoundary
    public void enqueueActorIoReleaseForRuntime(ProtosIoReleaseExecution release) {
        Objects.requireNonNull(release, "release");
        Runnable wakeup = null;
        synchronized (this) {
            if (!containsIdentity(actorIoReleases, release)) return;
            runnable.addLast(release);
            notifyAll();
            wakeup = schedulerWakeup;
        }
        if (wakeup != null) runSchedulerWakeup(wakeup);
    }

    /**
     * Dispatches one Actor-owned scheduling unit.
     *
     * <p>A PERF019 runtime completion may directly hand off to the one exact suspended Task made
     * runnable by its own Future terminal transition. The runtime action itself is not guest
     * execution, and the handoff Task remains a distinct later Actor-local guest segment.
     */
    public boolean dispatchOne() {
        TargetedRuntimeCompletion runtimeCompletion;
        synchronized (this) {
            runtimeCompletion = targetedRuntimeCompletions.pollFirst();
            if (runtimeCompletion != null) {
                activeTargetedRuntimeCompletions++;
            }
        }

        if (runtimeCompletion != null) {
            try {
                dispatchTargetedRuntimeCompletion(runtimeCompletion);
            } finally {
                finishTargetedRuntimeCompletion();
            }
            return true;
        }

        Object scheduled;
        while (true) {
            synchronized (this) {
                scheduled = runnable.pollFirst();
                if (scheduled == null) {
                    return false;
                }
                if (scheduled instanceof ProtosTask task) {
                    if (!task.beginDispatch()) {
                        continue;
                    }
                } else if (!(scheduled instanceof ProtosIoOperation)
                        && !(scheduled instanceof ProtosIoReleaseExecution)) {
                    throw new IllegalStateException(
                            "Actor runnable queue contains an unsupported execution segment");
                }
            }
            if (scheduled instanceof ProtosIoOperation operation
                    && !operation.beginDeferredCPrimeDispatchForRuntime()) continue;
            if (scheduled instanceof ProtosIoReleaseExecution release
                    && !release.beginDeferredCPrimeDispatchForRuntime()) continue;
            break;
        }

        if (scheduled instanceof ProtosTask task) task.runContinuation();
        else if (scheduled instanceof ProtosIoOperation operation)
            operation.runDeferredCPrimeSegmentForRuntime();
        else ((ProtosIoReleaseExecution) scheduled).runDeferredCPrimeSegmentForRuntime();
        return true;
    }

    private void dispatchTargetedRuntimeCompletion(
            TargetedRuntimeCompletion runtimeCompletion) {
        ProtosFutureValue.RuntimeHandoffCandidate candidate =
                runtimeCompletion.future.targetedHandoffCandidateForRuntime();

        boolean transitioned = runtimeCompletion.completion.getAsBoolean();
        if (!transitioned || candidate == null || !candidate.readyForHandoff()) {
            return;
        }

        ProtosTask handoff = claimTargetedContinuation(candidate);
        if (handoff != null) {
            handoff.runContinuation();
        }
    }

    private ProtosTask claimTargetedContinuation(
            ProtosFutureValue.RuntimeHandoffCandidate candidate) {
        ProtosTask target = candidate.task();
        if (target.owner() != this) {
            return null;
        }

        synchronized (this) {
            Iterator<Object> iterator = runnable.iterator();
            while (iterator.hasNext()) {
                Object queued = iterator.next();
                if (queued != target) {
                    continue;
                }
                if (!target.beginTargetedRuntimeHandoff(candidate.dependency())) {
                    return null;
                }
                iterator.remove();
                return target;
            }
        }
        return null;
    }

    private void finishTargetedRuntimeCompletion() {
        ProtosActor actor;
        synchronized (this) {
            if (activeTargetedRuntimeCompletions <= 0) {
                throw new IllegalStateException(
                        "targeted runtime completion accounting underflow");
            }
            activeTargetedRuntimeCompletions--;
            notifyAll();
            actor = ownerActor;
        }
        if (actor != null) {
            actor.tryCompleteTerminationForRuntime();
        }
    }

    /** Starts one already-accepted mailbox message as the current Actor segment. */
    ProtosTask dispatchAcceptedTurn(ProtosTask.Continuation continuation) {
        Objects.requireNonNull(continuation, "continuation");
        ProtosTask task = new ProtosTask(this, null, null, continuation);
        synchronized (this) {
            addIdentity(liveTasks, task);
        }
        if (!task.beginDirectDispatch()) {
            throw new IllegalStateException("fresh mailbox task could not begin dispatch");
        }
        task.runContinuation();
        return task;
    }

    public void dispatchUntilIdle() {
        while (dispatchOne()) {
            // Cooperative segments themselves decide whether to suspend or terminate.
        }
    }

    /**
     * Drives this domain until {@code root} is terminal, on a thread that is not entered in a
     * Context or whose Context is never cancelled. An interrupt of the waiting thread requests the
     * cancellation of {@code root}.
     */
    public void dispatchUntilTerminal(ProtosTask root, BooleanSupplier helper) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(helper, "helper");
        while (!isTerminal(root)) {
            if (dispatchOne() || helper.getAsBoolean()) {
                continue;
            }
            synchronized (this) {
                awaitWork(() -> isTerminal(root), () -> cancelInterruptedRoot(root));
            }
        }
    }

    /**
     * Drives this domain until {@code root} is terminal, on a thread entered in its Context. The
     * wait is a Truffle safepoint, so a cancelling Context close ends it. An interrupt of the
     * waiting thread by the host still requests the cancellation of {@code root}.
     */
    @TruffleBoundary
    public void dispatchEnteredUntilTerminal(ProtosTask root) {
        Objects.requireNonNull(root, "root");
        dispatchEnteredUntil(() -> isTerminal(root), () -> cancelInterruptedRoot(root));
    }

    /**
     * Drives this domain until its terminating Actor is TERMINATED, on a thread entered in its
     * Context, for an Actor that has no scheduler. Termination cleanup may suspend on host work
     * whose completion is published here later, so an idle domain does not mean that cleanup has
     * ended. The wait is a Truffle safepoint. An interrupt does not end it; the interrupt status
     * is restored on return.
     */
    @TruffleBoundary
    public void dispatchEnteredUntilActorTerminated() {
        boolean[] interrupted = new boolean[1];
        try {
            dispatchEnteredUntil(this::isOwnerActorTerminated, () -> interrupted[0] = true);
        } finally {
            if (interrupted[0]) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private synchronized boolean isOwnerActorTerminated() {
        return ownerActor == null
                || ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATED;
    }

    private void dispatchEnteredUntil(BooleanSupplier done, Runnable onInterrupt) {
        SafepointWakeup wakeup = null;
        while (!done.getAsBoolean()) {
            if (dispatchOne()) {
                continue;
            }
            if (wakeup == null) {
                wakeup = new SafepointWakeup();
            }
            TruffleSafepoint.getCurrent()
                    .setBlocked(
                            null,
                            wakeup,
                            requested -> awaitWorkOrSafepoint(done, onInterrupt, requested),
                            wakeup,
                            null,
                            null);
        }
    }

    private static boolean isTerminal(ProtosTask task) {
        return switch (task.state()) {
            case COMPLETED, FAILED, CANCELLED -> true;
            default -> false;
        };
    }

    /** Keeps the interrupt status, which belongs to the host, and requests cancellation. */
    private static void cancelInterruptedRoot(ProtosTask root) {
        Thread.currentThread().interrupt();
        root.requestCancellation();
    }

    /**
     * Waits once, under this monitor, unless {@code done} holds or work is queued. Every source
     * that can make {@code done} true notifies this monitor after changing its state.
     */
    private void awaitWork(BooleanSupplier done, Runnable onInterrupt) {
        if (done.getAsBoolean() || !runnable.isEmpty() || !targetedRuntimeCompletions.isEmpty()) {
            return;
        }
        try {
            wait();
        } catch (InterruptedException e) {
            onInterrupt.run();
        }
    }

    /** {@link #awaitWork}, reporting a requested safepoint as Truffle expects. */
    private synchronized void awaitWorkOrSafepoint(
            BooleanSupplier done, Runnable onInterrupt, SafepointWakeup wakeup)
            throws InterruptedException {
        if (!wakeup.requested) {
            awaitWork(done, onInterrupt);
        }
        if (wakeup.requested) {
            throw new InterruptedException();
        }
    }

    /**
     * Wakes a blocked entered wait for a safepoint without interrupting its thread, so that a thread
     * interrupt always comes from the host and keeps its meaning.
     */
    private final class SafepointWakeup implements TruffleSafepoint.Interrupter {
        /* Guarded by the domain monitor. */
        private boolean requested;

        @Override
        public void interrupt(Thread waiting) {
            synchronized (ProtosActorExecutionDomain.this) {
                requested = true;
                ProtosActorExecutionDomain.this.notifyAll();
            }
        }

        @Override
        public void resetInterrupted() {
            synchronized (ProtosActorExecutionDomain.this) {
                requested = false;
            }
        }
    }

    /**
     * I158: whether an Actor-private targeted runtime completion is queued. This is the precise
     * work predicate of an Actor whose initialization is suspended: ordinary runnable Tasks,
     * deferred C-prime I/O segments and mailbox turns are excluded by that initialization and must
     * not make the Actor schedulable.
     */
    public synchronized boolean hasTargetedRuntimeCompletionForRuntime() {
        return !targetedRuntimeCompletions.isEmpty();
    }

    /**
     * I158 / D251-A1: dispatches exactly one queued targeted runtime completion while the Actor's
     * initialization is suspended, in this Actor's domain and Context.
     *
     * <p>The completion runs with the ownership, cancellation, release and commitment checks it
     * already carries, so its terminal transition may wake a suspended bootstrap observer. Unlike
     * {@link #dispatchOne()}, the optimized handoff to a single waiting Task is never performed and
     * the ordinary runnable queue is never consumed: a Task made runnable by the completion stays
     * queued, in FIFO order, for the regime after READY or for termination cancellation.
     *
     * @return whether a completion was dispatched
     */
    public boolean dispatchTargetedRuntimeCompletionWithoutHandoffForRuntime() {
        TargetedRuntimeCompletion runtimeCompletion;
        synchronized (this) {
            runtimeCompletion = targetedRuntimeCompletions.pollFirst();
            if (runtimeCompletion == null) {
                return false;
            }
            activeTargetedRuntimeCompletions++;
        }
        try {
            runtimeCompletion.completion.getAsBoolean();
        } finally {
            finishTargetedRuntimeCompletion();
        }
        return true;
    }

    /**
     * I158 / D251-A1: work classes of a suspended or invalidated Actor initialization. Only the
     * first three are runtime work admitted by the initialization itself; ordinary Tasks, deferred
     * C-prime operations and mailbox turns gain no authorization from it.
     */
    public enum BootstrapWork {
        /** A targeted Future completion, dispatched without Task handoff. */
        SAFE_COMPLETION,
        /** The resumption of the initialization's own continuation. */
        RESUMPTION,
        /** The deferred abandon of an invalidated initialization's C-prime transports. */
        CLEANUP
    }

    /**
     * I158: records that an invalidated initialization still owns C-prime transports to abandon.
     * Safe from any thread; it only blocks the TERMINATING -> TERMINATED completion.
     */
    public synchronized void beginBootstrapCleanupForRuntime() {
        pendingBootstrapCleanups++;
    }

    /**
     * I158: the deferred abandon ran under this domain's exclusive ownership; termination may now
     * complete if nothing else remains.
     */
    public void finishBootstrapCleanupForRuntime() {
        ProtosActor actor;
        synchronized (this) {
            if (pendingBootstrapCleanups <= 0) {
                throw new IllegalStateException("bootstrap cleanup accounting underflow");
            }
            pendingBootstrapCleanups--;
            notifyAll();
            actor = ownerActor;
        }
        if (actor != null) {
            actor.tryCompleteTerminationForRuntime();
        }
    }

    /**
     * I158: reserves one executing initialization segment, from before its Context is entered to
     * after it is left. While any reservation exists the Actor cannot reach TERMINATED, so a
     * termination begun from another thread waits for the segment instead of overtaking it. The
     * reservation is neither a Task nor a Future and runs no code.
     */
    public synchronized void beginTaskFreeExecutionReservationForRuntime() {
        activeTaskFreeExecutionReservations++;
    }

    /**
     * I158: releases one reservation taken by {@link #beginTaskFreeExecutionReservationForRuntime()}. When the
     * last reservation is released the ordinary termination completion is re-evaluated; no monitor
     * is held while doing so.
     */
    public void finishTaskFreeExecutionReservationForRuntime() {
        ProtosActor actor;
        synchronized (this) {
            if (activeTaskFreeExecutionReservations <= 0) {
                throw new IllegalStateException("bootstrap segment accounting underflow");
            }
            activeTaskFreeExecutionReservations--;
            if (activeTaskFreeExecutionReservations != 0) {
                return;
            }
            notifyAll();
            actor = ownerActor;
        }
        if (actor != null) {
            actor.tryCompleteTerminationForRuntime();
        }
    }

    /** I158 test inspection: number of executing initialization segments. */
    public synchronized int activeTaskFreeExecutionReservationCountForRuntime() {
        return activeTaskFreeExecutionReservations;
    }

    /**
     * I158: blocks a host thread that synchronously drives an Actor initialization (never a
     * scheduler carrier) until a targeted completion is queued or {@code wake} holds. Every source
     * that can make {@code wake} true notifies this monitor, so no wakeup is lost.
     */
    public synchronized void awaitBootstrapWakeupForRuntime(BooleanSupplier wake)
            throws InterruptedException {
        if (targetedRuntimeCompletions.isEmpty() && !wake.getAsBoolean()) {
            wait();
        }
    }

    /**
     * I158: asks the attached scheduler to re-evaluate this Actor. Used by a terminalized observer
     * of a suspended initialization; it runs no guest code and holds no monitor while signalling.
     */
    public void requestSchedulerWakeupForRuntime() {
        Runnable wakeup;
        synchronized (this) {
            notifyAll();
            wakeup = schedulerWakeup;
        }
        runSchedulerWakeup(wakeup);
    }

    public synchronized int runnableCount() {
        return runnable.size() + targetedRuntimeCompletions.size();
    }

    synchronized boolean hasRunnableForRuntime() {
        return !runnable.isEmpty() || !targetedRuntimeCompletions.isEmpty();
    }

    public synchronized int liveTaskCount() {
        return liveTasks.size();
    }

    public synchronized Optional<ProtosTask> nextRunnableForTesting() {
        Object next = runnable.peekFirst();
        return next instanceof ProtosTask task ? Optional.of(task) : Optional.empty();
    }

    void terminal(ProtosTask task) {
        ProtosActor actor;
        synchronized (this) {
            requireOwned(task);
            removeIdentity(liveTasks, task);
            notifyAll();
            ProtosTask parent = task.parentForRuntime();
            if (parent != null) {
                parent.removeChild(task);
            }
            actor = ownerActor;
        }
        if (actor != null) {
            actor.tryCompleteTerminationForRuntime();
        }
    }

    void registerActorIoReleaseForRuntime(ProtosIoReleaseExecution release) {
        Objects.requireNonNull(release, "release");
        synchronized (this) {
            if (ownerActor != null && ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATED)
                throw new IllegalStateException("terminated Actor cannot acquire lifecycle-release guest execution");
            addIdentity(actorIoReleases, release);
        }
    }

    @TruffleBoundary
    public void terminalActorIoReleaseForRuntime(ProtosIoReleaseExecution release) {
        ProtosActor actor;
        synchronized (this) { removeIdentity(actorIoReleases, release); notifyAll(); actor=ownerActor; }
        if (actor != null) actor.tryCompleteTerminationForRuntime();
    }

    void registerActorIoLifecycleCleanupForRuntime(ProtosIoLifecycle lifecycle) {
        Objects.requireNonNull(lifecycle, "lifecycle");
        synchronized (this) {
            if (ownerActor != null && ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATED)
                throw new IllegalStateException("terminated Actor cannot acquire lifecycle cleanup obligation");
            addIdentity(actorIoLifecycleCleanup, lifecycle);
        }
    }

    @TruffleBoundary
    void terminalActorIoLifecycleCleanupForRuntime(ProtosIoLifecycle lifecycle) {
        ProtosActor actor;
        synchronized (this) { removeIdentity(actorIoLifecycleCleanup, lifecycle); notifyAll(); actor=ownerActor; }
        if (actor != null) actor.tryCompleteTerminationForRuntime();
    }

    @TruffleBoundary
    void registerActorIoOperation(ProtosIoOperation operation) {
        synchronized (this) { addIdentity(actorIoOperations, Objects.requireNonNull(operation, "operation")); }
    }

    @TruffleBoundary
    void terminalActorIoOperation(ProtosIoOperation operation) {
        synchronized (this) { removeIdentity(actorIoOperations, operation); }
    }

    /** Includes Actor domains without a separately bound Actor. */
    public synchronized boolean actorTerminationBegunForRuntime() {
        return actorTerminationBegun;
    }

    /** TERMINATING cutover hook: request cooperative cancellation without undoing commitments. */
    public void actorTerminationBegun() {
        ProtosTask[] tasks;
        ProtosIoOperation[] io;
        ProtosFutureValue[] nonTask;
        java.util.List<TargetedRuntimeCompletion> dropped;
        synchronized (this) {
            actorTerminationBegun = true;
            java.util.List<TargetedRuntimeCompletion> discarded =
                    new ArrayList<>();
            Iterator<TargetedRuntimeCompletion> pending =
                    targetedRuntimeCompletions.iterator();
            while (pending.hasNext()) {
                TargetedRuntimeCompletion candidate = pending.next();
                if (!candidate.committedClose || liveTasks.isEmpty()) {
                    discarded.add(candidate);
                    pending.remove();
                }
            }
            // discarded is a fresh local list, never a view of the mutable registry.
            dropped = discarded;
            notifyAll();
            // Independent snapshots taken under the monitor; the live registries may change as
            // soon as the lock is released.
            tasks = new ProtosTask[liveTasks.size()];
            int taskIndex = 0;
            for (ProtosTask task : liveTasks) {
                tasks[taskIndex++] = task;
            }
            io = new ProtosIoOperation[actorIoOperations.size()];
            int operationIndex = 0;
            for (ProtosIoOperation operation : actorIoOperations) {
                io[operationIndex++] = operation;
            }
            nonTask = new ProtosFutureValue[actorNonTaskFutures.size()];
            int futureIndex = 0;
            for (ProtosFutureValue future : actorNonTaskFutures) {
                nonTask[futureIndex++] = future;
            }
        }
        // Reconcile host custody before cancelling remaining operations.
        // Never run cleanup under the domain lock or execute guest code here.
        for (TargetedRuntimeCompletion completion : dropped) {
            try {
                completion.onDiscard.run();
            } catch (RuntimeException ignored) {
                // A failed cleanup cannot suppress the termination cutover.
            }
        }
        for (ProtosTask task : tasks) task.requestCancellation();
        for (ProtosIoOperation operation : io) operation.requestCancellation();
        for (ProtosFutureValue future : nonTask) future.cancelRequest();
    }

    /** Historical/internal compatibility hook; termination cancellation now starts at TERMINATING. */
    public void actorTerminated() {
        actorTerminationBegun();
    }

    /** Runtime/bootstrap hook for registering an ordinary pending non-task Future. */
    public void registerActorNonTaskFutureForRuntime(ProtosFutureValue future) {
        registerActorNonTaskFuture(future);
    }

    void registerActorNonTaskFuture(ProtosFutureValue future) {
        Objects.requireNonNull(future, "future");
        boolean cancelNow;
        synchronized (this) {
            if (!future.isPending()) return;
            addIdentity(actorNonTaskFutures, future);
            cancelNow = ownerActor != null
                    && (ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATING
                            || ownerActor.lifecycleState() == ProtosActor.LifecycleState.TERMINATED);
        }
        future.observe(ignored -> terminalActorNonTaskFuture(future));
        if (cancelNow) future.cancelRequest();
    }

    void terminalActorNonTaskFuture(ProtosFutureValue future) {
        synchronized (this) { removeIdentity(actorNonTaskFutures, future); }
    }

    synchronized boolean hasLiveTasksForRuntime() { return !liveTasks.isEmpty(); }
    synchronized boolean hasTerminationCleanupForRuntime() {
        return activeTargetedRuntimeCompletions != 0
                || pendingBootstrapCleanups != 0
                || activeTaskFreeExecutionReservations != 0
                || (actorTerminationBegun && !targetedRuntimeCompletions.isEmpty())
                || !actorIoLifecycleCleanup.isEmpty()
                || !actorIoReleases.isEmpty();
    }


    synchronized int actorNonTaskFutureCountForTesting() { return actorNonTaskFutures.size(); }
    synchronized int actorIoOperationCountForTesting() { return actorIoOperations.size(); }
    synchronized int actorIoReleaseCountForTesting() { return actorIoReleases.size(); }
    synchronized int actorIoLifecycleCleanupCountForTesting() { return actorIoLifecycleCleanup.size(); }

    void bindActor(ProtosActor actor) {
        Objects.requireNonNull(actor, "actor");
        synchronized (this) {
            if (ownerActor != null && ownerActor != actor) {
                throw new IllegalStateException("execution domain already belongs to another Actor");
            }
            ownerActor = actor;
        }
    }

    void bindSchedulerWakeup(Runnable wakeup) {
        Objects.requireNonNull(wakeup, "wakeup");
        synchronized (this) {
            if (schedulerWakeup != NOOP_WAKEUP) {
                throw new IllegalStateException("execution domain is already attached to a scheduler");
            }
            schedulerWakeup = wakeup;
        }
    }

    /** Runtime owner lookup; Actor identity remains local to this execution domain. */
    public synchronized Optional<ProtosActor> currentActorForRuntime() {
        return Optional.ofNullable(ownerActor);
    }

    /** Runtime substrate for the future Actor.current() primitive; no global current Actor. */
    public synchronized Optional<ProtosActorRefValue> currentActorReference() {
        return ownerActor == null ? Optional.empty() : Optional.of(ownerActor.reference());
    }

    private void requireOwned(ProtosTask task) {
        if (task.owner() != this) {
            throw new IllegalArgumentException("task belongs to another Actor execution domain");
        }
    }

    /** Identity membership over an ordered registry; callers hold this domain's monitor. */
    private static boolean containsIdentity(List<?> registry, Object element) {
        for (int i = 0; i < registry.size(); i++) {
            if (registry.get(i) == element) {
                return true;
            }
        }
        return false;
    }

    /** Appends {@code element} unless the same instance is already registered. */
    private static <T> void addIdentity(List<T> registry, T element) {
        if (!containsIdentity(registry, element)) {
            registry.add(element);
        }
    }

    /** Removes the entry holding exactly {@code element}, preserving the order of the rest. */
    private static void removeIdentity(List<?> registry, Object element) {
        for (int i = 0; i < registry.size(); i++) {
            if (registry.get(i) == element) {
                registry.remove(i);
                return;
            }
        }
    }

    @TruffleBoundary
    private static void runSchedulerWakeup(Runnable wakeup) {
        wakeup.run();
    }

}
