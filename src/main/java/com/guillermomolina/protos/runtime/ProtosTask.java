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
package com.guillermomolina.protos.runtime;

import com.guillermomolina.protos.runtime.diagnostics.ProtosDiagnosticTrace;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import com.guillermomolina.protos.execution.ProtosTaskCancellationException;

/**
 * Internal Actor-local unit of cooperatively scheduled Protos execution.
 *
 * <p>This is runtime machinery, not a Protos-visible Task value.
 */
public final class ProtosTask {
    public enum State {
        RUNNABLE,
        RUNNING,
        SUSPENDED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    /**
     * Internal lifecycle of the one idempotently recorded cancellation request.
     *
     * <p>This is runtime machinery, not a Protos-visible state model. REQUESTED means the
     * request still awaits a portable observation boundary. UNWINDING means that request has
     * already been observed and is running applicable ensure cleanup and/or draining structured
     * cancellation work. SUPERSEDED means a later cleanup transfer permanently replaced that
     * cancellation. TERMINAL means the recorded request can no longer be observed again because
     * the task has reached a terminal outcome.
     */
    public enum CancellationPhase {
        NONE,
        REQUESTED,
        UNWINDING,
        SUPERSEDED,
        TERMINAL
    }

    /** Opaque semantic prerequisite. I009 can use a Future waiter as one implementation. */
    public interface WaitDependency {
        /** Removes only this task's waiting relationship; it must not cancel the dependency itself. */
        default void waitingTaskCancelled(ProtosTask task) {}
        /** True once the prerequisite is already ready; used to close the register/suspend race. */
        default boolean isReady() { return false; }
    }

    @FunctionalInterface
    public interface Continuation {
        void resume(ProtosTask task);
    }

    /**
     * PERF006-B6A6A2 / PLAT027 backend-private one-shot notification for true Task
     * terminalization. This is host lifecycle state, not a guest continuation or Protos value.
     */
    @FunctionalInterface
    interface TerminalLifecycle {
        void terminalized(ProtosTask task, State terminalState, Object outcome);
    }

    private final ProtosActorExecutionDomain owner;
    private final ProtosTask parent;
    /*
     * PERF025-G1 pay-only-when-used structured-child bookkeeping. Null is equivalent to the
     * empty set; the first addChild materializes it.
     */
    private Set<ProtosTask> children;
    private final Object associatedFuture;
    private final Continuation continuation;

    /*
     * PLAT027 pay-only-when-used state. Ordinary Tasks retain only this null reference and
     * allocate no lifecycle carrier merely because terminal finalization is supported.
     */
    private TerminalLifecycle terminalLifecycle;

    private State state = State.RUNNABLE;
    private boolean queued;
    private boolean cancellationRequestRecorded;
    private CancellationPhase cancellationPhase = CancellationPhase.NONE;
    private boolean continuationStarted;
    /*
     * LIB025 pay-only-when-used opt-in: the body runs even when cancellation was requested before
     * its first ordinary instruction, so the body itself observes that cancellation inside its own
     * cleanup scope. Ordinary Tasks never set it.
     */
    private boolean entersBodyBeforePreStartCancellation;
    private WaitDependency waitDependency;

    /*
     * PLAT019 B-prime suspension publication state. Capture-pending remains
     * physically RUNNING and therefore is intentionally not a guest-visible
     * or public Task.State value.
     */
    private WaitDependency capturePendingDependency;
    private boolean captureWakeRecorded;
    private Continuation publishedSuspensionContinuation;

    private Object result;
    private Object failure;
    /*
     * CLI008-C1: inert guest-stack snapshot of the occurrence that failed this Task, captured at
     * the first failure commit while that occurrence still existed. It is never forwarded to the
     * associated Future (a consumer re-signal is a new, consumer-local occurrence).
     */
    private ProtosDiagnosticTrace failureDiagnosticTrace;


    private WaitDependency resumedDependency;
    /*
     * PERF025-G1: child drain is a stateless backend-private identity sentinel. Identity is only
     * compared against this task's own waitDependency/resumedDependency, so one shared instance
     * replaces the former per-task allocation.
     */
    private static final WaitDependency CHILD_DRAIN = new WaitDependency() {};
    private Object pendingCompletion;
    private ProtosDynamicControlState dynamicControlState;

    /*
     * D189 nesting depth of synchronous foreign callbacks currently executing guest code in this
     * Task. It stays 0 for every Task that never runs a callback; while it is positive, foreign/host
     * frames are live on the stack and an actual suspension is rejected before it commits.
     */
    private int synchronousForeignCallbackDepth;
    /* The stack-preserving thread this Task runs on, while it has one. */
    private volatile ProtosTaskThread stackThread;
    /* Whether a host caller drives this Task to its terminal state, as a host-initiated entry. */
    private volatile boolean hostDriven;

    /**
     * Signals that {@link #beginSuspensionCapture} rejected a suspension because a synchronous
     * foreign callback is executing in this Task (D189). The registered wait relationship has
     * already been removed; the caller signals the ordinary Error at the suspension point.
     */
    public static final class SuspensionInForeignExtentRejected extends RuntimeException {
        private static final long serialVersionUID = 1L;

        SuspensionInForeignExtentRejected() {
            super("suspension across a live synchronous foreign operation", null, false, false);
        }
    }

    ProtosTask(
            ProtosActorExecutionDomain owner,
            ProtosTask parent,
            Object associatedFuture,
            Continuation continuation) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.parent = parent;
        this.associatedFuture = associatedFuture;
        this.continuation = Objects.requireNonNull(continuation, "continuation");
    }

    public ProtosActorExecutionDomain owner() {
        return owner;
    }

    public Optional<ProtosTask> parent() {
        return Optional.ofNullable(parent);
    }

    /** Internal allocation-free structured-parent lookup for runtime bookkeeping. */
    ProtosTask parentForRuntime() {
        return parent;
    }

    public synchronized Set<ProtosTask> children() {
        return childrenSnapshot();
    }

    public synchronized Optional<Object> associatedFuture() {
        return Optional.ofNullable(associatedFuture);
    }

    public synchronized State state() {
        return state;
    }

    /**
     * Whether the recorded cancellation request still awaits portable observation.
     *
     * <p>Once observation begins, the same request is no longer pending. Suspension reached
     * while that same cancellation is unwinding through ensure cleanup therefore does not
     * re-deliver it; a genuinely later independent request would require a distinct task.
     */
    /**
     * LIB025 (HTTP.md §9.5): makes this not-yet-started Task enter its body even if cancellation
     * is requested before its first ordinary instruction. The request stays recorded and pending;
     * the body is then responsible for observing it before any other ordinary work, from inside
     * the cleanup scope that must run for that cancellation. General Task cancellation semantics
     * are unchanged for every Task that does not opt in.
     */
    public synchronized void enterBodyBeforePreStartCancellationForRuntime() {
        if (continuationStarted || isTerminal()) {
            throw new IllegalStateException(
                    "pre-start cancellation entry must be selected before the Task starts");
        }
        entersBodyBeforePreStartCancellation = true;
    }

    public synchronized boolean cancellationRequested() {
        return cancellationPhase == CancellationPhase.REQUESTED;
    }

    public synchronized CancellationPhase cancellationPhase() {
        return cancellationPhase;
    }

    /**
     * D121: enters the cleanup of a Bytecode-lowered {@code ensure} that the delivered
     * cancellation of this Task is crossing. A protocol {@code ensure} publishes the same extent as
     * its dynamic-control frame instead. The extent belongs to this Task only, so it follows its
     * nested synchronous calls and the suspension and resumption of its continuation, and no other
     * Task, callback or producer inherits it.
     */
    public synchronized void enterCancellationCleanupExtentForRuntime() {
        if (cancellationPhase != CancellationPhase.UNWINDING) {
            throw new IllegalStateException(
                    "cancellation cleanup extent requires a delivered cancellation unwind");
        }
        // The depth lives in the lazily materialized dynamic-control state: a Task that never
        // enters such a cleanup reserves nothing for it.
        dynamicControlState().enterCancellationCleanupExtent();
    }

    /** Leaves the extent entered by {@link #enterCancellationCleanupExtentForRuntime()}. */
    public synchronized void exitCancellationCleanupExtentForRuntime() {
        if (dynamicControlState == null) {
            throw new IllegalStateException("no cancellation cleanup extent to leave");
        }
        dynamicControlState.exitCancellationCleanupExtent();
    }

    /**
     * Whether this Task is executing inside a Bytecode cancellation cleanup extent while that
     * cancellation is still unwinding. A later transfer that superseded the cancellation ends the
     * authority even before the enclosing extents are left; UNWINDING alone, such as during the
     * final child drain, never grants it.
     */
    public synchronized boolean inCancellationCleanupExtentForRuntime() {
        return cancellationPhase == CancellationPhase.UNWINDING
                && dynamicControlState != null
                && dynamicControlState.hasCancellationCleanupExtent();
    }

    public synchronized Optional<WaitDependency> waitDependency() {
        return Optional.ofNullable(waitDependency);
    }

    public synchronized Optional<Object> result() {
        return Optional.ofNullable(result);
    }

    public synchronized Optional<Object> failure() {
        return Optional.ofNullable(failure);
    }

    /** The terminal failure's diagnostic trace, absent when the failure site had no occurrence. */
    public synchronized Optional<ProtosDiagnosticTrace> failureDiagnosticTraceForRuntime() {
        return Optional.ofNullable(failureDiagnosticTrace);
    }

    /**
     * Installs the single PLAT027 terminal lifecycle boundary before its owning guest
     * computation starts. The caller owns that precondition; Task enforces only bounded
     * cardinality and rejects installation after terminalization.
     */
    synchronized void installTerminalLifecycleForRuntime(TerminalLifecycle lifecycle) {
        Objects.requireNonNull(lifecycle, "lifecycle");
        if (isTerminal()) {
            throw new IllegalStateException(
                    "terminal Task cannot acquire a terminal lifecycle boundary");
        }
        if (terminalLifecycle != null) {
            throw new IllegalStateException(
                    "Task already owns a terminal lifecycle boundary");
        }
        terminalLifecycle = lifecycle;
    }

    /** Internal lazy task-local handler/cleanup state; never inherited by child tasks. */
    public synchronized ProtosDynamicControlState dynamicControlState() {
        if (dynamicControlState == null) {
            dynamicControlState = new ProtosDynamicControlState();
        }
        return dynamicControlState;
    }

    public synchronized Optional<ProtosDynamicControlState> dynamicControlStateIfPresent() {
        return Optional.ofNullable(dynamicControlState);
    }

    /** Executes one real Truffle evaluation segment for this cooperative task. */
    public synchronized boolean consumeResume(WaitDependency dependency) {
        if (state != State.RUNNING || resumedDependency != dependency) {
            return false;
        }
        resumedDependency = null;
        return true;
    }

    synchronized void addChild(ProtosTask child) {
        if (isTerminal()) {
            throw new IllegalStateException("terminal task cannot acquire a structured child");
        }
        Objects.requireNonNull(child, "child");
        if (children == null) {
            children = new LinkedHashSet<>();
        }
        children.add(child);
    }

    /** Caller holds this monitor. */
    private boolean hasChildren() {
        return children != null && !children.isEmpty();
    }

    /** Caller holds this monitor. Returns an allocation-free empty set when no child is owned. */
    private Set<ProtosTask> childrenSnapshot() {
        return hasChildren() ? Set.copyOf(children) : Set.of();
    }

    /** Testing seam: whether the structured-child collection has ever been materialized. */
    synchronized boolean childrenMaterializedForTesting() {
        return children != null;
    }

    void removeChild(ProtosTask child) {
        boolean wake;
        synchronized (this) {
            if (children != null) {
                children.remove(child);
            }
            wake = !hasChildren() && state == State.SUSPENDED && waitDependency == CHILD_DRAIN;
        }
        if (wake) resume(CHILD_DRAIN);
    }

    synchronized boolean markQueued() {
        if (state != State.RUNNABLE || queued) {
            return false;
        }
        queued = true;
        return true;
    }

    synchronized boolean beginDispatch() {
        if (state != State.RUNNABLE || !queued) {
            return false;
        }
        queued = false;
        state = State.RUNNING;
        return true;
    }

    synchronized boolean beginDirectDispatch() {
        if (state != State.RUNNABLE || queued) {
            return false;
        }
        state = State.RUNNING;
        return true;
    }

    /**
     * Claims one queued continuation only when it is still the exact dependency-resumption
     * nominated by a targeted runtime completion.
     */
    synchronized boolean beginTargetedRuntimeHandoff(WaitDependency dependency) {
        Objects.requireNonNull(dependency, "dependency");
        if (state != State.RUNNABLE
                || !queued
                || resumedDependency != dependency
                || cancellationPhase == CancellationPhase.REQUESTED) {
            return false;
        }
        queued = false;
        state = State.RUNNING;
        return true;
    }

    void runContinuation() {
        Object deferredFailure;
        Object deferredCompletion;
        boolean finishCancellationChildDrain;
        boolean cancelBeforeFirstOrdinaryInstruction;
        synchronized (this) {
            deferredFailure = failure;
            deferredCompletion = pendingCompletion;
            finishCancellationChildDrain =
                    cancellationPhase == CancellationPhase.UNWINDING
                            && resumedDependency == CHILD_DRAIN;
            if (finishCancellationChildDrain) {
                resumedDependency = null;
            }
            cancelBeforeFirstOrdinaryInstruction =
                    !continuationStarted
                            && cancellationPhase == CancellationPhase.REQUESTED
                            && !entersBodyBeforePreStartCancellation;
            if (!cancelBeforeFirstOrdinaryInstruction && !finishCancellationChildDrain) {
                // This is the semantic first-execution boundary. Once crossed, later cancellation
                // cannot preempt arbitrary non-suspending ordinary code.
                continuationStarted = true;
            }
        }
        if (deferredFailure != null) { finalizeFailure(deferredFailure); return; }
        if (deferredCompletion != null) { complete(deferredCompletion); return; }
        if (finishCancellationChildDrain) {
            finishCancellationAfterChildDrain();
            return;
        }
        if (cancelBeforeFirstOrdinaryInstruction) {
            if (!observeCancellation()) {
                throw new IllegalStateException("pre-start cancellation was not observable");
            }
            return;
        }
        Continuation resumeContinuation;
        synchronized (this) {
            resumeContinuation = publishedSuspensionContinuation;
            publishedSuspensionContinuation = null;
        }
        try {
            if (resumeContinuation != null) {
                resumeContinuation.resume(this);
            } else {
                continuation.resume(this);
            }
        } catch (RuntimeException | Error unexpected) {
            /*
             * An internal Java failure is not a guest Error or a cooperative
             * cancellation. Release this Task's runtime ownership while
             * preserving the original Throwable for its host caller.
             */
            try {
                abortUnexpectedRuntimeFailure(unexpected);
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != unexpected) {
                    unexpected.addSuppressed(cleanupFailure);
                }
            }
            throw unexpected;
        }
    }

    /**
     * Fail-closed terminalization for an unexpected host/runtime exception.
     * This is not a Protos guest failure and never fabricates a guest Error.
     * Structured children must drain before the terminal lifecycle runs.
     */
    private void abortUnexpectedRuntimeFailure(Throwable unexpected) {
        Set<ProtosTask> childrenToCancel = Set.of();
        WaitDependency waitingToDetach = null;
        WaitDependency captureToDetach = null;
        boolean terminalNow = false;
        boolean alreadyTerminal;

        synchronized (this) {
            alreadyTerminal = isTerminal();
            if (!alreadyTerminal) {
                waitingToDetach = waitDependency;
                captureToDetach = capturePendingDependency;
                capturePendingDependency = null;
                captureWakeRecorded = false;
                publishedSuspensionContinuation = null;
                resumedDependency = null;

                failure = unexpected;
                childrenToCancel = childrenSnapshot();
                terminalNow = childrenToCancel.isEmpty();

                if (terminalNow) {
                    state = State.FAILED;
                    waitDependency = null;
                    if (cancellationRequestRecorded) {
                        cancellationPhase = CancellationPhase.TERMINAL;
                    }
                } else {
                    state = State.SUSPENDED;
                    waitDependency = CHILD_DRAIN;
                }
            }
        }

        /*
         * A host/runtime failure remains distinct from a guest Error.
         * The owning Actor already provides the fatal-failure authority,
         * including Process supervision and termination cleanup.
         */
        try {
            owner.currentActorForRuntime()
                    .ifPresent(actor -> actor.failForRuntime(unexpected));
        } catch (RuntimeException | Error reportingFailure) {
            if (reportingFailure != unexpected) {
                unexpected.addSuppressed(reportingFailure);
            }
        }

        if (alreadyTerminal) {
            return;
        }

        if (waitingToDetach != null && waitingToDetach != CHILD_DRAIN) {
            try {
                waitingToDetach.waitingTaskCancelled(this);
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != unexpected) {
                    unexpected.addSuppressed(cleanupFailure);
                }
            }
        }
        if (captureToDetach != null && captureToDetach != waitingToDetach) {
            try {
                captureToDetach.waitingTaskCancelled(this);
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != unexpected) {
                    unexpected.addSuppressed(cleanupFailure);
                }
            }
        }

        for (ProtosTask child : childrenToCancel) {
            try {
                child.requestCancellation();
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != unexpected) {
                    unexpected.addSuppressed(cleanupFailure);
                }
            }
        }

        if (terminalNow) {
            publishTerminal(State.FAILED, unexpected);
        }
    }

    /**
     * Executes one host/runtime-only Task action without materializing legacy evaluator replay.
     *
     * <p>This boundary is for inert caller-domain rematerialization/completion work only. It must
     * not execute guest expressions or attempt semantic suspension. Cancellation and ordinary
     * guest Error transfers retain the same terminal mapping previously provided by
     * {@code executeAction}; replay segment/tape ownership is intentionally absent.
     */
    public void executeHostActionForRuntime(java.util.function.Supplier<Object> action) {
        Objects.requireNonNull(action, "action");
        try {
            complete(action.get());
        } catch (ProtosTaskCancellationException cancelled) {
            finishCancellationUnwind();
        } catch (ProtosSignalException signalled) {
            fail(signalled.error());
        }
    }

    /**
     * Begins the private PLAT019 capture-pending phase after a wait relationship has been
     * registered.
     *
     * <p>The task remains physically RUNNING. A concurrent dependency wake or cancellation may
     * record its outcome, but neither is allowed to enqueue this task before
     * {@link #publishSuspensionContinuation(WaitDependency, Continuation)} installs the complete
     * top-level logical continuation.
     *
     * <p>This is also the single commit gate for D189: while a synchronous foreign callback runs in
     * this Task, a suspension that would actually commit is rejected instead. Readiness and the
     * cancellation-first rule are decided first, exactly as without a callback.
     *
     * @return {@code true} when continuation capture/publication is required; {@code false} when
     *     readiness or an already-recorded cancellation makes suspension unnecessary
     * @throws SuspensionInForeignExtentRejected when the suspension would commit across a live
     *     synchronous foreign operation; no capture state was recorded
     */
    public boolean beginSuspensionCapture(WaitDependency dependency) {
        Objects.requireNonNull(dependency, "dependency");
        boolean detachCancelledWait = false;
        boolean rejectInForeignExtent = false;
        synchronized (this) {
            requireState(State.RUNNING, "begin suspension capture");
            if (capturePendingDependency != null) {
                throw new IllegalStateException("suspension capture is already pending");
            }
            if (publishedSuspensionContinuation != null) {
                throw new IllegalStateException(
                        "cannot begin capture while another published continuation is retained");
            }
            if (cancellationPhase == CancellationPhase.REQUESTED) {
                detachCancelledWait = true;
            } else if (dependency.isReady()) {
                return false;
            } else if (synchronousForeignCallbackDepth > 0) {
                rejectInForeignExtent = true;
            } else {
                capturePendingDependency = dependency;
                captureWakeRecorded = false;
                return true;
            }
        }
        /*
         * The caller contract registers the wait relationship before entering capture.
         * Cancellation or a D189 rejection therefore removes only that relationship; it never
         * cancels the dependency itself.
         */
        if (detachCancelledWait || rejectInForeignExtent) {
            dependency.waitingTaskCancelled(this);
        }
        if (rejectInForeignExtent) {
            throw new SuspensionInForeignExtentRejected();
        }
        return false;
    }

    /** The stack-preserving thread this Task currently runs on, or {@code null}. */
    public ProtosTaskThread stackThreadForRuntime() {
        return stackThread;
    }

    /** Marks this Task as driven to its terminal state by its host caller. */
    public void markHostDrivenForRuntime() {
        hostDriven = true;
    }

    /** Whether a host caller drives this Task, so it waits on the host's own thread. */
    public boolean hostDrivenForRuntime() {
        return hostDriven;
    }

    void attachStackThreadForRuntime(ProtosTaskThread thread) {
        stackThread = Objects.requireNonNull(thread, "thread");
    }

    void detachStackThreadForRuntime(ProtosTaskThread thread) {
        if (stackThread == thread) {
            stackThread = null;
        }
    }

    /** Whether a D189 synchronous foreign callback is active in this Task. */
    public synchronized boolean inSynchronousForeignCallbackForRuntime() {
        return synchronousForeignCallbackDepth > 0;
    }

    /** Enters one D189 synchronous foreign callback executing guest code in this running Task. */
    public synchronized void enterSynchronousForeignCallbackForRuntime() {
        requireState(State.RUNNING, "enter synchronous foreign callback");
        synchronousForeignCallbackDepth++;
    }

    /** Leaves the innermost D189 synchronous foreign callback entered in this Task. */
    public synchronized void exitSynchronousForeignCallbackForRuntime() {
        if (synchronousForeignCallbackDepth == 0) {
            throw new IllegalStateException("no synchronous foreign callback is active");
        }
        synchronousForeignCallbackDepth--;
    }

    /**
     * Atomically publishes the complete top-level continuation for one PLAT019 suspension.
     *
     * <p>Publication and the RUNNABLE/SUSPENDED decision occur under the same Task monitor. A
     * wake recorded during capture, a last-moment ready dependency, or cancellation makes the
     * task runnable only after the continuation has become Task-owned. If the dependency remains
     * pending, the task becomes ordinarily SUSPENDED and later {@link #resume(WaitDependency)}
     * enqueues it through the existing Actor-local queue.
     *
     * @return {@code true} when the published task remains suspended; {@code false} when a
     *     ready/cancel signal makes it immediately runnable after publication
     */
    public boolean publishSuspensionContinuation(
            WaitDependency dependency, Continuation continuation) {
        Objects.requireNonNull(dependency, "dependency");
        Objects.requireNonNull(continuation, "continuation");

        boolean enqueue;
        boolean suspended;
        synchronized (this) {
            requireState(State.RUNNING, "publish suspension continuation");
            if (capturePendingDependency != dependency) {
                throw new IllegalStateException(
                        "published continuation does not match the active suspension capture");
            }
            if (publishedSuspensionContinuation != null) {
                throw new IllegalStateException("a suspension continuation is already published");
            }

            boolean cancellationWins = cancellationPhase == CancellationPhase.REQUESTED;
            boolean dependencyReady = captureWakeRecorded || dependency.isReady();

            publishedSuspensionContinuation = continuation;
            capturePendingDependency = null;
            captureWakeRecorded = false;

            if (cancellationWins || dependencyReady) {
                waitDependency = null;
                resumedDependency = cancellationWins ? null : dependency;
                state = State.RUNNABLE;
                enqueue = true;
                suspended = false;
            } else {
                waitDependency = dependency;
                resumedDependency = null;
                state = State.SUSPENDED;
                enqueue = false;
                suspended = true;
            }
        }

        if (enqueue) {
            owner.enqueue(this);
        }
        return suspended;
    }

    public boolean suspend(WaitDependency dependency) {
        Objects.requireNonNull(dependency, "dependency");
        boolean cancellationWake;
        synchronized (this) {
            requireState(State.RUNNING, "suspend");
            if (cancellationPhase == CancellationPhase.REQUESTED) {
                state = State.RUNNABLE;
                waitDependency = null;
                cancellationWake = true;
            } else if (dependency.isReady()) {
                return false;
            } else {
                state = State.SUSPENDED;
                waitDependency = dependency;
                cancellationWake = false;
            }
        }
        if (cancellationWake) {
            owner.enqueue(this);
        }
        return !cancellationWake;
    }

    public boolean resume(WaitDependency dependency) {
        Objects.requireNonNull(dependency, "dependency");
        synchronized (this) {
            /*
             * PLAT019: a wake during capture is remembered but cannot make the task
             * dispatchable until the complete top-level continuation is published.
             */
            if (state == State.RUNNING && capturePendingDependency == dependency) {
                captureWakeRecorded = true;
                return true;
            }
            if (state != State.SUSPENDED || waitDependency != dependency) {
                return false;
            }
            waitDependency = null;
            resumedDependency = dependency;
            state = State.RUNNABLE;
        }
        owner.enqueue(this);
        return true;
    }

    /**
     * Requests cooperative cancellation. A suspended task becomes runnable immediately so that
     * cancellation can be observed without waiting for its prerequisite. The prerequisite itself
     * is deliberately untouched.
     */
    public boolean requestCancellation() {
        boolean enqueue = false;
        WaitDependency cancelledWait = null;
        synchronized (this) {
            if (isTerminal()) {
                return false;
            }
            if (cancellationRequestRecorded) {
                return false;
            }
            /*
             * A committed failure already owns the terminal outcome.
             * Its structured children have received cancellation and
             * must finish draining before the parent can be dispatched.
             */
            if (state == State.SUSPENDED
                    && waitDependency == CHILD_DRAIN
                    && failure != null) {
                return false;
            }
            cancellationRequestRecorded = true;
            cancellationPhase = CancellationPhase.REQUESTED;
            resumedDependency = null;
            if (state == State.RUNNING && capturePendingDependency != null) {
                /*
                 * Detach the registered waiter immediately, but keep capture-pending
                 * ownership until the continuation is published. Publication, not
                 * cancellation, is the first point at which this task may be enqueued.
                 */
                cancelledWait = capturePendingDependency;
            } else if (state == State.SUSPENDED) {
                cancelledWait = waitDependency;
                waitDependency = null;
                state = State.RUNNABLE;
                enqueue = true;
            }
        }
        if (cancelledWait != null) {
            cancelledWait.waitingTaskCancelled(this);
        }
        if (enqueue) {
            owner.enqueue(this);
        } else if (hostDriven) {
            // A host-driven Task may be waiting in place on its host thread: wake it to observe.
            owner.wakeHostEntryWaiterForRuntime();
        }
        return true;
    }

    /**
     * Mandatory cooperative cancellation observation boundary used by future suspension/resume.
     */
    public boolean observeCancellation() {
        java.util.Set<ProtosTask> cancelChildren;
        boolean terminalNow;
        synchronized (this) {
            if (cancellationPhase != CancellationPhase.REQUESTED || isTerminal()) {
                return false;
            }
            if (state != State.RUNNING) {
                throw new IllegalStateException(
                        "cancellation can be observed only by running task");
            }

            cancellationPhase = CancellationPhase.UNWINDING;
            cancelChildren = childrenSnapshot();
            boolean hasEnsureCleanup =
                    dynamicControlState != null
                            && dynamicControlState.hasActiveEnsureFrames();
            if (hasEnsureCleanup) {
                // Cleanup owns the running task first. Existing structured children still receive
                // cancellation below, but they must not force the parent into childDrain before
                // crossed ensure cleanup has had a chance to run or suspend.
                terminalNow = false;
            } else if (!cancelChildren.isEmpty()) {
                state = State.SUSPENDED;
                waitDependency = CHILD_DRAIN;
                terminalNow = false;
            } else {
                cancellationPhase = CancellationPhase.TERMINAL;
                state = State.CANCELLED;
                terminalNow = true;
            }
        }

        for (ProtosTask child : cancelChildren) {
            child.requestCancellation();
        }

        if (terminalNow) {
            publishCancellationTerminal();
        }
        return true;
    }

    /**
     * Begins cancellation unwind for an already-materialized C-prime continuation.
     *
     * <p>Unlike the legacy observation path, this entry deliberately does not
     * terminalize the task or enter childDrain merely because no replay-owned
     * ensure frame is visible. The suspended Bytecode continuation itself owns
     * the active structured cleanup extents and must receive the exact control
     * transfer first. Existing structured children still receive their one
     * idempotent cancellation request immediately; post-cleanup child drainage
     * remains owned by {@link #finishCancellationUnwind()}.
     */
    public boolean beginContinuationCancellationUnwindForRuntime() {
        java.util.Set<ProtosTask> cancelChildren;
        synchronized (this) {
            if (cancellationPhase != CancellationPhase.REQUESTED || isTerminal()) {
                return false;
            }
            requireState(State.RUNNING, "begin continuation cancellation unwind");
            cancellationPhase = CancellationPhase.UNWINDING;
            cancelChildren = childrenSnapshot();
        }

        for (ProtosTask child : cancelChildren) {
            child.requestCancellation();
        }
        return true;
    }

    /**
     * Completes an already-delivered cancellation after all crossed ensure cleanup has finished.
     *
     * <p>Any structured children still owned at this cutover, including children created while
     * ensure cleanup runs, receive cancellation and are drained before the parent publishes its
     * terminal cancelled Future. Children that cleanup explicitly awaited may already be gone.
     */
    public boolean finishCancellationUnwind() {
        java.util.Set<ProtosTask> cancelChildren = Set.of();
        boolean terminalNow = false;
        synchronized (this) {
            if (cancellationPhase != CancellationPhase.UNWINDING || isTerminal()) {
                return false;
            }

            if (state == State.RUNNING) {
                cancelChildren = childrenSnapshot();
                if (!cancelChildren.isEmpty()) {
                    state = State.SUSPENDED;
                    waitDependency = CHILD_DRAIN;
                } else {
                    cancellationPhase = CancellationPhase.TERMINAL;
                    state = State.CANCELLED;
                    terminalNow = true;
                }
            } else if (state == State.SUSPENDED && waitDependency == CHILD_DRAIN) {
                return true;
            } else {
                throw new IllegalStateException(
                        "finish cancellation unwind requires running cleanup or child drain");
            }
        }

        for (ProtosTask child : cancelChildren) {
            child.requestCancellation();
        }

        if (terminalNow) {
            publishCancellationTerminal();
        }
        return true;
    }

    /**
     * Records that a later cleanup transfer replaced the delivered cancellation.
     *
     * <p>The original request remains idempotently recorded but can never be delivered again.
     * Returning a suspended child-drain task to RUNNING lets the ordinary later transfer path
     * re-establish its own structured completion/failure drain.
     */
    public synchronized boolean supersedeCancellationUnwind() {
        if (cancellationPhase != CancellationPhase.UNWINDING || isTerminal()) {
            return false;
        }
        cancellationPhase = CancellationPhase.SUPERSEDED;
        if (state == State.SUSPENDED && waitDependency == CHILD_DRAIN) {
            state = State.RUNNING;
            waitDependency = null;
            resumedDependency = null;
        }
        return true;
    }

    /**
     * Completes the final structured-child drain of a cancellation unwind.
     *
     * <p>At this point applicable ensure cleanup has finished normally and every child that
     * remained owned at the post-cleanup cutover has already received a cancellation request.
     */
    private void finishCancellationAfterChildDrain() {
        synchronized (this) {
            if (cancellationPhase != CancellationPhase.UNWINDING) {
                throw new IllegalStateException(
                        "cancellation child drain requires UNWINDING phase");
            }
            requireState(State.RUNNING, "finish cancellation child drain");
            if (hasChildren()) {
                throw new IllegalStateException(
                        "cancellation child drain resumed before children became terminal");
            }
            waitDependency = null;
            cancellationPhase = CancellationPhase.TERMINAL;
            state = State.CANCELLED;
        }
        publishCancellationTerminal();
    }

    private void publishCancellationTerminal() {
        publishTerminal(State.CANCELLED, null);
    }

    public void complete(Object value) {
        Object completed;
        synchronized (this) {
            requireState(State.RUNNING, "complete");
            if (hasChildren()) {
                pendingCompletion = value;
                state = State.SUSPENDED;
                waitDependency = CHILD_DRAIN;
                return;
            }
            state = State.COMPLETED;
            if (cancellationRequestRecorded) {
                cancellationPhase = CancellationPhase.TERMINAL;
            }
            completed = pendingCompletion != null ? pendingCompletion : value;
            pendingCompletion = null;
            result = completed;
        }
        publishTerminal(State.COMPLETED, completed);
    }

    public void fail(Object error) {
        fail(error, null);
    }

    /**
     * Fails this Task with {@code error}, retaining {@code diagnosticTrace} (nullable) as inert
     * metadata of the failing occurrence. The trace is recorded here, at the first commit, so a
     * failure deferred behind structured child drain keeps the stack of the original occurrence.
     */
    public void fail(Object error, ProtosDiagnosticTrace diagnosticTrace) {
        Object checked = Objects.requireNonNull(error, "error");
        java.util.Set<ProtosTask> cancelChildren;
        synchronized (this) {
            requireState(State.RUNNING, "fail");
            failureDiagnosticTrace = diagnosticTrace;
            cancelChildren = childrenSnapshot();
            if (!cancelChildren.isEmpty()) {
                failure = checked;
                state = State.SUSPENDED;
                waitDependency = CHILD_DRAIN;
            } else {
                state = State.FAILED;
                if (cancellationRequestRecorded) {
                    cancellationPhase = CancellationPhase.TERMINAL;
                }
                failure = checked;
            }
        }
        for (ProtosTask child : cancelChildren) child.requestCancellation();
        if (!cancelChildren.isEmpty()) return;
        finalizeFailure(checked);
    }

    private void finalizeFailure(Object error) {
        synchronized (this) {
            if (state == State.RUNNING) state = State.FAILED;
            if (cancellationRequestRecorded) {
                cancellationPhase = CancellationPhase.TERMINAL;
            }
            failure = error;
        }
        publishTerminal(State.FAILED, error);
    }

    /**
     * Publishes already-established true terminal state through the existing Task bookkeeping
     * first, then consumes the optional PLAT027 finalizer exactly once on the same execution
     * path. An escaping Java failure from that finalizer is deliberately not translated into a
     * second guest outcome.
     */
    private void publishTerminal(State terminal, Object outcome) {
        TerminalLifecycle lifecycle;

        /*
         * Every caller establishes the exact terminal state under this Task monitor before
         * entering this private publication boundary. Reacquiring the same monitor solely to
         * revalidate that just-established state adds no semantic protection.
         *
         * Preserve the historical externally observable ordering: the domain first releases the
         * Task (including structured-parent child removal), then the associated Future publishes
         * its terminal state. Existing host post-processing ran only after both steps returned.
         */
        owner.terminal(this);
        terminalizeAssociatedFuture(terminal, outcome);

        synchronized (this) {
            lifecycle = terminalLifecycle;
            terminalLifecycle = null;
        }
        if (lifecycle != null) {
            lifecycle.terminalized(this, terminal, outcome);
        }
    }

    private void terminalizeAssociatedFuture(State terminal, Object outcome) {
        if (!(associatedFuture instanceof ProtosFutureValue future)) return;
        switch (terminal) {
            case COMPLETED -> future.resolve(outcome, future.producerActivation());
            case FAILED -> {
                if (outcome instanceof ProtosObjectValue guestError) {
                    future.fail(guestError);
                } else if (outcome instanceof Throwable) {
                    // An internal host failure must not become a fabricated
                    // guest Error. Terminate the pending Future fail-closed.
                    future.cancelTerminal();
                } else {
                    throw new IllegalStateException(
                            "failed Task has neither guest Error nor internal Throwable");
                }
            }
            case CANCELLED -> future.cancelTerminal();
            default -> { }
        }
    }

    private boolean isTerminal() {
        return state == State.COMPLETED || state == State.FAILED || state == State.CANCELLED;
    }

    private void requireState(State required, String operation) {
        if (state != required) {
            throw new IllegalStateException(operation + " requires " + required + ", was " + state);
        }
    }
}
