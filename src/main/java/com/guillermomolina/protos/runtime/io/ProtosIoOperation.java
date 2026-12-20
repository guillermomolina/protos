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

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;

import java.util.Objects;

/** Internal producer-side state for one asynchronous I/O operation. Commitment is not Future state. */
public final class ProtosIoOperation {
    /**
     * PLAT029 private non-Task execution hook. The concrete driver owns C-prime-specific
     * mechanics; this operation owns only the driver reference and scheduling state.
     */
    @FunctionalInterface
    public interface DeferredCPrimeExecutionForRuntime {
        void runSegment(ProtosIoOperation operation);

        /** Releases any retained C-prime/dependency state after operation terminality. */
        default void operationTerminalized(ProtosIoOperation operation) {}
    }

    enum Phase { UNCOMMITTED, ATTEMPTING_FIRST_EFFECT, COMMITTED, TERMINAL }

    private enum DeferredCutover { NONE, CANCELLATION, CLOSE }

    /**
     * Close cutover recorded under the lifecycle lock. A deferred foreign settlement carries no
     * Error: the owning foreign Actor constructs and publishes it (I125-B).
     */
    record CloseCutoverAction(
            ProtosObjectValue error,
            Runnable cancellationHandler,
            boolean deferredForeignSettlement) {}

    private final ProtosIoLifecycle lifecycle;
    private final ProtosActivation origin;
    private final ProtosFutureValue future;
    /** I125-B explicitly delegated TcpAcceptor accept; grants no general foreign-domain permission. */
    private final boolean delegatedTcpAccept;
    private boolean closeSettlementClaimed;
    private Phase phase = Phase.UNCOMMITTED;
    private DeferredCutover deferredCutover = DeferredCutover.NONE;
    private ProtosObjectValue deferredCloseError;
    private boolean cancellationRequested;
    private Runnable cancellationHandler;
    private final Object deferredCPrimeLock = new Object();
    private DeferredCPrimeExecutionForRuntime deferredCPrimeExecution;
    private boolean deferredCPrimeQueued;
    private boolean deferredCPrimeRunning;
    private boolean deferredCPrimeRescheduleRequested;
    private ProtosActivation deferredCPrimeActivation;
    private ProtosDynamicControlState deferredCPrimeDynamicControlState;
    /**
     * Optional retirement notification guarded by {@link #deferredCPrimeLock}; delivered at most
     * once when the operation is terminal and no C-prime segment is running.
     */
    private Runnable deferredCPrimeTerminalIdleHandler;
    private boolean deferredCPrimeTerminalIdleRegistered;

    ProtosIoOperation(ProtosIoLifecycle lifecycle, ProtosActivation origin, ProtosFutureValue future) {
        this(lifecycle, origin, future, false);
    }

    ProtosIoOperation(
            ProtosIoLifecycle lifecycle,
            ProtosActivation origin,
            ProtosFutureValue future,
            boolean delegatedTcpAccept) {
        this.delegatedTcpAccept=delegatedTcpAccept;
        this.lifecycle=Objects.requireNonNull(lifecycle,"lifecycle");
        this.origin=Objects.requireNonNull(origin,"origin");
        this.future=Objects.requireNonNull(future,"future");
        future.attachCancellationProducer(this::requestCancellation);
        origin.executionDomain().registerActorIoOperation(this);
    }

    public ProtosFutureValue future() { return future; }
    public ProtosActivation origin() { return origin; }

    /**
     * Returns the private non-Task caller activation for this operation-owned C-prime execution.
     * It owns a fresh internal execution Context while sharing the origin Actor/module/Prelude
     * authority; it never copies origin Task identity or caller lexical activation state.
     */
    public ProtosActivation deferredCPrimeActivationForRuntime() {
        synchronized (deferredCPrimeLock) {
            if (terminal()) {
                throw new IllegalStateException(
                        "terminal I/O operation has no deferred C-prime activation");
            }
            if (deferredCPrimeActivation == null) {
                ProtosPrelude prelude =
                        origin.prelude()
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "deferred I/O C-prime execution requires an owning Core prelude"));
                ProtosActivation created =
                        ProtosActivation.withPreludeAndModuleState(
                                prelude.newExecutionContext(),
                                null,
                                origin.receiver(),
                                prelude,
                                origin.actorModuleState(),
                                origin.currentModuleKey().orElse(null),
                                origin.executionDomain());
                created.attachDeferredCPrimeOperationForRuntime(this);
                deferredCPrimeActivation = created;
            }
            return deferredCPrimeActivation;
        }
    }

    ProtosDynamicControlState deferredCPrimeDynamicControlStateForRuntime() {
        synchronized (deferredCPrimeLock) {
            if (deferredCPrimeDynamicControlState == null) {
                deferredCPrimeDynamicControlState = new ProtosDynamicControlState();
            }
            return deferredCPrimeDynamicControlState;
        }
    }

    java.util.Optional<ProtosDynamicControlState>
            deferredCPrimeDynamicControlStateIfPresentForRuntime() {
        synchronized (deferredCPrimeLock) {
            return java.util.Optional.ofNullable(deferredCPrimeDynamicControlState);
        }
    }

    public boolean committed() { synchronized(lifecycle) { return phase == Phase.COMMITTED; } }
    public boolean terminal() { synchronized(lifecycle) { return phase == Phase.TERMINAL; } }

    /** The installed deferred driver, or {@code null}. */
    public DeferredCPrimeExecutionForRuntime deferredCPrimeExecutionForRuntime() {
        synchronized (deferredCPrimeLock) {
            return deferredCPrimeExecution;
        }
    }

    /** Installs exactly one PLAT029 operation-owned deferred C-prime driver. */
    public void installDeferredCPrimeExecutionForRuntime(
            DeferredCPrimeExecutionForRuntime execution) {
        Objects.requireNonNull(execution, "execution");
        synchronized (deferredCPrimeLock) {
            if (terminal()) {
                throw new IllegalStateException(
                        "terminal I/O operation cannot acquire deferred C-prime execution");
            }
            if (deferredCPrimeExecution != null && deferredCPrimeExecution != execution) {
                throw new IllegalStateException(
                        "I/O operation already owns deferred C-prime execution");
            }
            deferredCPrimeExecution = execution;
        }
    }

    /**
     * Registers the single runtime-internal notification delivered once this operation is
     * terminal and no deferred C-prime segment is running. A registration after that point is
     * delivered immediately. The handler runs at most once, outside every internal lock; it is a
     * host-only retirement signal and must not run guest code.
     */
    @TruffleBoundary
    public void onDeferredCPrimeTerminalIdleForRuntime(Runnable handler) {
        Objects.requireNonNull(handler, "handler");
        Runnable deliver;
        synchronized (deferredCPrimeLock) {
            if (deferredCPrimeTerminalIdleRegistered) {
                throw new IllegalStateException(
                        "I/O operation already has a deferred C-prime terminal-idle handler");
            }
            deferredCPrimeTerminalIdleRegistered = true;
            deferredCPrimeTerminalIdleHandler = handler;
            deliver = claimDeferredCPrimeTerminalIdleLocked();
        }
        if (deliver != null) {
            runTerminalIdleHandler(deliver);
        }
    }

    private Runnable claimDeferredCPrimeTerminalIdleLocked() {
        Runnable handler = deferredCPrimeTerminalIdleHandler;
        if (handler == null || deferredCPrimeRunning || !terminal()) return null;
        deferredCPrimeTerminalIdleHandler = null;
        return handler;
    }

    /**
     * Publishes Actor-local readiness for the operation without executing guest work on the
     * caller thread. Multiple requests while queued coalesce; one request while running becomes
     * exactly one later Actor-domain segment.
     */
    @TruffleBoundary
    public boolean requestDeferredCPrimeRunForRuntime() {
        boolean enqueue = false;
        boolean accepted;
        synchronized (deferredCPrimeLock) {
            if (terminal()) {
                return false;
            }
            if (deferredCPrimeExecution == null) {
                throw new IllegalStateException(
                        "I/O operation has no deferred C-prime execution driver");
            }
            if (deferredCPrimeQueued) {
                return false;
            }
            if (deferredCPrimeRunning) {
                accepted = !deferredCPrimeRescheduleRequested;
                deferredCPrimeRescheduleRequested = true;
            } else {
                deferredCPrimeQueued = true;
                enqueue = true;
                accepted = true;
            }
        }
        if (enqueue) {
            origin.executionDomain().enqueueActorIoOperationForRuntime(this);
        }
        return accepted;
    }

    boolean beginDeferredCPrimeDispatchForRuntime() {
        synchronized (deferredCPrimeLock) {
            if (!deferredCPrimeQueued) {
                return false;
            }
            deferredCPrimeQueued = false;
            if (terminal()) {
                return false;
            }
            if (deferredCPrimeRunning) {
                throw new IllegalStateException(
                        "I/O operation deferred C-prime execution is already running");
            }
            if (deferredCPrimeExecution == null) {
                throw new IllegalStateException(
                        "queued I/O operation lost deferred C-prime execution driver");
            }
            deferredCPrimeRunning = true;
            return true;
        }
    }

    void runDeferredCPrimeSegmentForRuntime() {
        DeferredCPrimeExecutionForRuntime execution;
        synchronized (deferredCPrimeLock) {
            if (!deferredCPrimeRunning) {
                throw new IllegalStateException(
                        "I/O operation deferred C-prime segment is not running");
            }
            execution = Objects.requireNonNull(
                    deferredCPrimeExecution,
                    "running I/O operation lost deferred C-prime execution driver");
        }

        boolean requeue = false;
        Runnable terminalIdle = null;
        try {
            execution.runSegment(this);
        } finally {
            synchronized (deferredCPrimeLock) {
                if (!deferredCPrimeRunning) {
                    throw new IllegalStateException(
                            "I/O operation deferred C-prime running state was corrupted");
                }
                deferredCPrimeRunning = false;
                if (!terminal() && deferredCPrimeRescheduleRequested) {
                    deferredCPrimeRescheduleRequested = false;
                    deferredCPrimeQueued = true;
                    requeue = true;
                } else {
                    deferredCPrimeRescheduleRequested = false;
                    if (terminal()) {
                        deferredCPrimeExecution = null;
                        deferredCPrimeActivation = null;
                        deferredCPrimeDynamicControlState = null;
                        terminalIdle = claimDeferredCPrimeTerminalIdleLocked();
                    }
                }
            }
            if (requeue) {
                origin.executionDomain().enqueueActorIoOperationForRuntime(this);
            }
            if (terminalIdle != null) {
                runTerminalIdleHandler(terminalIdle);
            }
        }
    }

    boolean deferredCPrimeQueuedForTesting() {
        synchronized (deferredCPrimeLock) {
            return deferredCPrimeQueued;
        }
    }

    boolean deferredCPrimeRunningForTesting() {
        synchronized (deferredCPrimeLock) {
            return deferredCPrimeRunning;
        }
    }

    /** Crosses this operation's irreversible semantic commitment boundary exactly once. */
    public boolean commit() {
        synchronized(lifecycle) {
            if (phase != Phase.UNCOMMITTED || cancellationRequested || !lifecycle.isOpenLocked()) return false;
            phase=Phase.COMMITTED;
            return true;
        }
    }

    /**
     * Starts one PLAT009 first-effect attempt without committing the operation.
     *
     * <p>The caller must settle every successful begin with
     * {@link #finishFirstEffectAttempt(boolean)} after the host aftermath is known.
     */
    public boolean beginFirstEffectAttempt() {
        synchronized(lifecycle) {
            if (phase != Phase.UNCOMMITTED
                    || cancellationRequested
                    || !lifecycle.isOpenLocked()) {
                return false;
            }
            phase = Phase.ATTEMPTING_FIRST_EFFECT;
            return true;
        }
    }

    /** TCP continuation admission shares the irreversible resource cutover monitor. */
    public boolean beginTcpWriteAttemptForRuntime() {
        synchronized(lifecycle) {
            if (lifecycle.tcpAbortedLocked()) return false;
            if (phase == Phase.COMMITTED) return true;
            return beginFirstEffectAttempt();
        }
    }

    boolean tcpAbortedForRuntime() {
        synchronized(lifecycle) { return lifecycle.tcpAbortedLocked(); }
    }

    /**
     * Settles the in-flight PLAT009 attempt.
     *
     * @param contributed whether the attempt produced the first positive irreversible effect
     * @return true when backend progress may continue; false when a deferred zero-effect cutover
     *     terminalized the operation
     */
    public boolean finishFirstEffectAttempt(boolean contributed) {
        boolean cancel = false;
        ProtosObjectValue closeError = null;
        synchronized(lifecycle) {
            if (phase != Phase.ATTEMPTING_FIRST_EFFECT) {
                throw new IllegalStateException("no first-effect attempt is in flight");
            }

            if (contributed) {
                phase = Phase.COMMITTED;
                deferredCutover = DeferredCutover.NONE;
                deferredCloseError = null;
                return true;
            }

            phase = Phase.UNCOMMITTED;
            if (deferredCutover == DeferredCutover.CANCELLATION) {
                phase = Phase.TERMINAL;
                cancel = true;
            } else if (deferredCutover == DeferredCutover.CLOSE) {
                phase = Phase.TERMINAL;
                closeError = deferredCloseError;
            }
            deferredCutover = DeferredCutover.NONE;
            deferredCloseError = null;
        }

        if (cancel) {
            if (lifecycle.tcpTransportForRuntime()) {
                settleTcpFirstEffectCutover(null);
                return false;
            }
            future.cancelTerminal();
            finishTerminal();
            return false;
        }
        if (closeError != null) {
            if (lifecycle.tcpTransportForRuntime()) {
                settleTcpFirstEffectCutover(closeError);
                return false;
            }
            future.fail(closeError);
            finishTerminal();
            return false;
        }
        return true;
    }

    private void settleTcpFirstEffectCutover(ProtosObjectValue error) {
        try {
            origin.executionDomain().enqueueTargetedFutureCompletionForRuntime(future, () -> {
                if (error == null) future.cancelTerminal();
                else future.fail(error);
                finishTerminal();
                return true;
            }, this::finishTerminal);
        } catch (IllegalStateException terminatingOwner) {
            finishTerminal();
        }
    }

    /**
     * D117 settlement for a delegated first-effect attempt whose lower operation failed while
     * its standard contract permits an irreversible effect but does not expose whether one
     * occurred. Competing zero-effect cancellation/close cannot replace this failure.
     */
    public boolean failFirstEffectAttemptWithUnknownEffect(ProtosObjectValue error) {
        Objects.requireNonNull(error, "error");
        synchronized(lifecycle) {
            if (phase != Phase.ATTEMPTING_FIRST_EFFECT) {
                throw new IllegalStateException("no first-effect attempt is in flight");
            }
            phase = Phase.TERMINAL;
            deferredCutover = DeferredCutover.NONE;
            deferredCloseError = null;
        }
        boolean won = future.fail(error);
        finishTerminal();
        return won;
    }

    /**
     * I156: settles an in-flight first-effect attempt whose effect is unknown when its owning
     * Actor is already terminating, so the owner can no longer receive the unknown-effect failure.
     * Only the termination disposition is applied (no guest Error is built off the owner domain);
     * it is valid solely in {@code ATTEMPTING_FIRST_EFFECT} and never touches a committed or
     * terminal operation.
     *
     * @return whether this call terminalized the operation
     */
    public boolean abandonFirstEffectAttemptAtOwnerTerminationForRuntime() {
        synchronized (lifecycle) {
            if (phase != Phase.ATTEMPTING_FIRST_EFFECT) {
                return false;
            }
            phase = Phase.TERMINAL;
            deferredCutover = DeferredCutover.NONE;
            deferredCloseError = null;
        }
        future.cancelTerminal();
        finishTerminal();
        return true;
    }

    boolean firstEffectAttemptInFlight() {
        synchronized(lifecycle) {
            return phase == Phase.ATTEMPTING_FIRST_EFFECT;
        }
    }

    boolean backendCancellationRequested() {
        synchronized(lifecycle) {
            return cancellationRequested
                    || deferredCutover == DeferredCutover.CLOSE
                    || phase == Phase.TERMINAL;
        }
    }

    /** Installs the backend cancellation hook; a request that won the registration race is delivered immediately. */
    public void onCancellation(Runnable handler) {
        Objects.requireNonNull(handler,"handler");
        boolean call;
        synchronized(lifecycle) {
            if (cancellationHandler != null) throw new IllegalStateException("cancellation handler already installed");
            cancellationHandler=handler; call=cancellationRequested;
        }
        if (call) runCancellationHandler(handler);
    }

    /** Producer-visible cancellation request. Pre-commit cancellation wins; post-commit cancellation cannot rewrite outcome. */
    public boolean requestCancellation() {
        boolean cancel=false; Runnable handler;
        synchronized(lifecycle) {
            if (phase == Phase.TERMINAL || cancellationRequested) return false;
            if (phase == Phase.ATTEMPTING_FIRST_EFFECT
                    && deferredCutover == DeferredCutover.CLOSE) {
                return false;
            }
            cancellationRequested=true;
            handler=cancellationHandler;
            if (phase == Phase.UNCOMMITTED) {
                phase=Phase.TERMINAL;
                cancel=true;
            } else if (phase == Phase.ATTEMPTING_FIRST_EFFECT) {
                deferredCutover=DeferredCutover.CANCELLATION;
            }
        }
        if (handler != null) runCancellationHandler(handler);
        if (cancel) {
            future.cancelTerminal();
            finishTerminal();
        }
        return true;
    }


    @TruffleBoundary
    private static void runCancellationHandler(Runnable handler) {
        handler.run();
    }

    @TruffleBoundary
    private static void runTerminalIdleHandler(Runnable handler) {
        handler.run();
    }

    @TruffleBoundary
    private static void notifyTerminalizedExecution(
            DeferredCPrimeExecutionForRuntime execution,
            ProtosIoOperation operation) {
        execution.operationTerminalized(operation);
    }

    public boolean resolve(Object value) {
        Objects.requireNonNull(value,"value");
        synchronized(lifecycle) {
            if (phase != Phase.COMMITTED) return false;
            phase=Phase.TERMINAL;
        }
        boolean won=future.resolve(value,origin);
        finishTerminal();
        return won;
    }

    /** Directional lifecycle cutover may commit a terminal result for an otherwise uncommitted operation. */
    public boolean resolveAtLifecycleCutover(Object value) {
        Objects.requireNonNull(value,"value");
        synchronized(lifecycle) {
            if (phase != Phase.UNCOMMITTED) return false;
            phase=Phase.TERMINAL;
        }
        boolean won=future.resolve(value,origin);
        finishTerminal();
        return won;
    }

    public boolean fail(ProtosObjectValue error) {
        Objects.requireNonNull(error,"error");
        synchronized(lifecycle) {
            if (phase == Phase.TERMINAL || phase == Phase.ATTEMPTING_FIRST_EFFECT) return false;
            phase=Phase.TERMINAL;
        }
        boolean won=future.fail(error);
        finishTerminal();
        return won;
    }

    CloseCutoverAction closeCutoverLocked() {
        if (phase == Phase.UNCOMMITTED) {
            phase=Phase.TERMINAL;
            if (foreignDelegatedLocked()) {
                // The cutover is recorded here; the Error belongs to the accepting Actor.
                return new CloseCutoverAction(null, cancellationHandler, true);
            }
            return new CloseCutoverAction(
                    ProtosCoreErrors.newOccurrence(
                            origin,ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR),
                    cancellationHandler,
                    false);
        }
        if (phase == Phase.ATTEMPTING_FIRST_EFFECT
                && deferredCutover == DeferredCutover.NONE) {
            deferredCutover=DeferredCutover.CLOSE;
            deferredCloseError=ProtosCoreErrors.newOccurrence(
                    origin,ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR);
            return new CloseCutoverAction(null, cancellationHandler, false);
        }
        return null;
    }

    private boolean foreignDelegatedLocked() {
        return delegatedTcpAccept
                && origin.executionDomain() != lifecycle.ownerDomainForRuntime();
    }

    void failAtCloseCutover(ProtosObjectValue error) {
        future.fail(error);
        finishTerminal();
    }

    /**
     * I125-B: settles an already-recorded foreign close cutover inside the accepting Actor. The
     * IOLifecycleError is constructed there; a discarded or rejected completion retires the
     * operation host-only, without guest execution.
     */
    void scheduleDeferredCloseCutoverSettlement() {
        try {
            origin.executionDomain()
                    .enqueueTargetedFutureCompletionForRuntime(
                            future,
                            this::settleDeferredCloseCutoverInOrigin,
                            this::retireUnsettledCloseCutover);
        } catch (IllegalStateException terminatingActor) {
            retireUnsettledCloseCutover();
        }
    }

    private boolean settleDeferredCloseCutoverInOrigin() {
        if (!claimCloseSettlement()) return false;
        boolean won = false;
        try {
            won = future.fail(ProtosCoreErrors.newOccurrence(
                    origin,ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR));
        } finally {
            finishTerminal();
        }
        return won;
    }

    private void retireUnsettledCloseCutover() {
        if (!claimCloseSettlement()) return;
        // The terminating Actor's Future keeps its existing termination contract; only the
        // registrations are retired so lifecycle release can proceed.
        finishTerminal();
    }

    private boolean claimCloseSettlement() {
        synchronized(lifecycle) {
            if (closeSettlementClaimed) return false;
            closeSettlementClaimed=true;
            return true;
        }
    }

    /**
     * I125-B host-only retirement of a committed acquisition whose accepted host resource was
     * released undelivered because its owning Actor is terminating. Idempotent; creates no guest
     * object, runs no guest code, never turns a committed operation into a precommit
     * cancellation and leaves the Future to the existing Actor-termination contract. Returns
     * false when the operation was not committed and undelivered.
     */
    public boolean abandonCommittedAcquisitionForRuntime() {
        synchronized(lifecycle) {
            if (phase != Phase.COMMITTED) return false;
            phase=Phase.TERMINAL;
        }
        finishTerminal();
        return true;
    }

    private void finishTerminal() {
        DeferredCPrimeExecutionForRuntime terminalizedExecution;
        synchronized (deferredCPrimeLock) {
            deferredCPrimeQueued = false;
            deferredCPrimeRescheduleRequested = false;
            terminalizedExecution = deferredCPrimeExecution;
            if (!deferredCPrimeRunning) {
                deferredCPrimeExecution = null;
                deferredCPrimeActivation = null;
                deferredCPrimeDynamicControlState = null;
            }
        }
        if (terminalizedExecution != null) {
            notifyTerminalizedExecution(terminalizedExecution, this);
        }
        Runnable terminalIdle;
        synchronized (deferredCPrimeLock) {
            terminalIdle = claimDeferredCPrimeTerminalIdleLocked();
        }
        // A failing retirement callback must never leave a terminal operation registered.
        try {
            if (terminalIdle != null) {
                runTerminalIdleHandler(terminalIdle);
            }
        } finally {
            try {
                origin.executionDomain().terminalActorIoOperation(this);
            } finally {
                lifecycle.operationTerminal(this);
            }
        }
    }
}
