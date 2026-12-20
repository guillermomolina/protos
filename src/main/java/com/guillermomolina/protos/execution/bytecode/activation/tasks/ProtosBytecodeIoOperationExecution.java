/* APL-1.0 licensed work; see LICENSE.TXT. */
package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosExecutionAbandoned;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTaskThread;
import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import com.oracle.truffle.api.CallTarget;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Private PLAT029 C-prime driver retained by one non-Task asynchronous I/O operation. */
final class ProtosBytecodeIoOperationExecution
        implements ProtosIoOperation.DeferredCPrimeExecutionForRuntime {
    private final ProtosIoOperation operation;
    private final CallTarget target;
    private final ProtosActivation activation;
    private final Object entryState;
    private final boolean statefulEntry;
    private final BiConsumer<ProtosIoOperation, Object> completion;
    private final BiConsumer<ProtosIoOperation, ProtosObjectValue> failure;
    private final Object stateLock = new Object();

    private boolean started;
    private boolean finished;
    /* The retained pending result: a ContinuationResult or an I112 terminal transport. */
    private Object continuation;
    private ProtosIoOperationSuspension suspension;
    /* The thread keeping this execution's stack, when it runs on one. */
    private ProtosTaskThread unitThread;
    /* Whether the execution waits in place for suspension's dependency, instead of retaining a continuation. */
    private boolean parked;
    /* Whether suspension is the wait a step returned, so the next step re-enters the root. */
    private boolean stepWait;

    private ProtosBytecodeIoOperationExecution(
            ProtosIoOperation operation,
            CallTarget target,
            ProtosActivation activation,
            Object entryState,
            boolean statefulEntry,
            BiConsumer<ProtosIoOperation, Object> completion,
            BiConsumer<ProtosIoOperation, ProtosObjectValue> failure) {
        this.operation = Objects.requireNonNull(operation, "operation");
        this.target = Objects.requireNonNull(target, "target");
        this.activation = Objects.requireNonNull(activation, "activation");
        this.entryState = entryState;
        this.statefulEntry = statefulEntry;
        this.completion = Objects.requireNonNull(completion, "completion");
        this.failure = Objects.requireNonNull(failure, "failure");
        if (activation.task().isPresent()) {
            throw new IllegalArgumentException(
                    "operation-owned C-prime execution cannot use a Task-owned activation");
        }
        if (activation.deferredCPrimeOperationForRuntime().orElse(null) != operation) {
            throw new IllegalArgumentException(
                    "operation-owned C-prime activation belongs to another execution owner");
        }
        if (activation.executionDomain() != operation.origin().executionDomain()) {
            throw new IllegalArgumentException(
                    "operation-owned C-prime activation belongs to another Actor domain");
        }
    }

    static void installAndSchedule(
            ProtosIoOperation operation,
            CallTarget target,
            ProtosActivation activation,
            BiConsumer<ProtosIoOperation, Object> completion,
            BiConsumer<ProtosIoOperation, ProtosObjectValue> failure) {
        installAndScheduleInternal(
                operation,
                target,
                activation,
                null,
                false,
                completion,
                failure);
    }

    static void installAndScheduleWithEntryState(
            ProtosIoOperation operation,
            CallTarget target,
            ProtosActivation activation,
            Object entryState,
            BiConsumer<ProtosIoOperation, Object> completion,
            BiConsumer<ProtosIoOperation, ProtosObjectValue> failure) {
        installAndScheduleInternal(
                operation,
                target,
                activation,
                Objects.requireNonNull(entryState, "entryState"),
                true,
                completion,
                failure);
    }

    private static void installAndScheduleInternal(
            ProtosIoOperation operation,
            CallTarget target,
            ProtosActivation activation,
            Object entryState,
            boolean statefulEntry,
            BiConsumer<ProtosIoOperation, Object> completion,
            BiConsumer<ProtosIoOperation, ProtosObjectValue> failure) {
        ProtosBytecodeIoOperationExecution execution =
                new ProtosBytecodeIoOperationExecution(
                        operation,
                        target,
                        activation,
                        entryState,
                        statefulEntry,
                        completion,
                        failure);
        operation.installDeferredCPrimeExecutionForRuntime(execution);
        if (!operation.requestDeferredCPrimeRunForRuntime()) {
            throw new IllegalStateException(
                    "fresh operation-owned C-prime execution could not become runnable");
        }
    }

    @Override
    public void runSegment(ProtosIoOperation scheduledOperation) {
        if (scheduledOperation != operation) {
            throw new IllegalArgumentException(
                    "operation-owned C-prime driver dispatched for another operation");
        }

        Object resumeContinuation = null;
        ProtosIoOperationSuspension resumeSuspension = null;
        boolean initial = false;
        boolean resumeParked = false;
        boolean nextStep = false;
        synchronized (stateLock) {
            if (finished) {
                return;
            }
            if (parked) {
                if (!suspension.dependency().isReady()) {
                    return;
                }
                resumeSuspension = suspension;
                suspension = null;
                parked = false;
                resumeParked = true;
            } else if (stepWait) {
                if (!suspension.dependency().isReady()) {
                    return;
                }
                resumeSuspension = suspension;
                suspension = null;
                stepWait = false;
                nextStep = true;
            } else if (continuation != null) {
                if (!suspension.dependency().isReady()) {
                    return;
                }
                resumeContinuation = continuation;
                resumeSuspension = suspension;
                continuation = null;
                suspension = null;
            } else {
                if (started) {
                    throw new IllegalStateException(
                            "operation C-prime driver has no retained continuation to resume");
                }
                started = true;
                initial = true;
            }
        }

        if (resumeParked) {
            resumeSuspension.releaseWait();
            unitThread.resumeAndWait();
            return;
        }
        if (nextStep) {
            // The step state applies the released wait when the root is entered again.
            resumeSuspension.releaseWait();
        }
        if ((initial || nextStep) && startOnOwnThread()) {
            return;
        }
        try {
            Object outcome;
            if (initial || nextStep) {
                outcome = Objects.requireNonNull(
                        statefulEntry
                                ? target.call(activation, entryState)
                                : target.call(activation),
                        "operation-owned C-prime entry returned null");
            } else {
                resumeSuspension.releaseWait();
                outcome = Objects.requireNonNull(
                        ProtosTailCallContinuation.resume(
                                resumeContinuation, ProtosNullValue.INSTANCE),
                        "operation-owned C-prime continuation returned null");
            }
            driveOutcome(outcome);
        } catch (ProtosSignalException signalled) {
            finishFailure(signalled.error());
        }
    }

    /*
     * Runs the whole execution on its own stack-preserving thread when the execution host
     * provides one; the calling domain owner waits until it waits in place or ends.
     */
    private boolean startOnOwnThread() {
        ProtosTaskThreads threads = ProtosLanguageContext.taskThreadsForDomainOrNull(activation.executionDomain());
        ProtosTaskThread thread = threads == null ? null : threads.create(null);
        if (thread == null) {
            return false;
        }
        unitThread = thread;
        thread.startAndWait(this::runOnOwnThread);
        return true;
    }

    private void runOnOwnThread() {
        try {
            Object outcome = Objects.requireNonNull(
                    statefulEntry
                            ? target.call(activation, entryState)
                            : target.call(activation),
                    "operation-owned C-prime entry returned null");
            driveOutcome(outcome);
        } catch (ProtosSignalException signalled) {
            finishFailure(signalled.error());
        } catch (ProtosExecutionAbandoned abandoned) {
            // The operation became terminal while waiting; its terminal outcome is already owned.
        }
    }

    /** Whether a wait of {@code operation}'s execution can park its own thread at the calling point. */
    static boolean waitsInPlace(ProtosIoOperation operation) {
        return operation.deferredCPrimeExecutionForRuntime()
                        instanceof ProtosBytecodeIoOperationExecution execution
                && execution.unitThread != null
                && execution.unitThread.isCurrent();
    }

    /**
     * Waits in place for {@code leaf}'s dependency on this execution's own thread, with the same
     * retained wait relationship and scheduling as a retained continuation, then finishes the
     * native operation through the leaf.
     */
    static Object awaitInPlace(ProtosIoOperation operation, ProtosIoOperationSuspension leaf) {
        ProtosBytecodeIoOperationExecution execution =
                (ProtosBytecodeIoOperationExecution) operation.deferredCPrimeExecutionForRuntime();
        return execution.awaitInPlace(leaf);
    }

    private Object awaitInPlace(ProtosIoOperationSuspension leaf) {
        if (leaf.operation() != operation) {
            leaf.releaseWait();
            throw new IllegalStateException(
                    "operation-owned wait belongs to another I/O operation");
        }
        if (!leaf.dependency().isReady()) {
            boolean discard;
            synchronized (stateLock) {
                discard = finished;
                if (!discard) {
                    if (continuation != null || suspension != null) {
                        throw new IllegalStateException(
                                "operation C-prime driver already retains a wait");
                    }
                    suspension = leaf;
                    parked = true;
                }
            }
            if (discard) {
                leaf.releaseWait();
                throw new ProtosExecutionAbandoned();
            }
            leaf.retainWait();
            if (leaf.dependency().isReady()) {
                operation.requestDeferredCPrimeRunForRuntime();
            }
            // Resumed by runSegment after it released the wait; abandoned on terminality.
            unitThread.parkInPlace();
        } else {
            leaf.releaseWait();
        }
        return leaf.resume();
    }

    @Override
    public void operationTerminalized(ProtosIoOperation terminalOperation) {
        if (terminalOperation != operation) {
            throw new IllegalArgumentException(
                    "operation-owned C-prime terminal notification belongs to another operation");
        }
        ProtosIoOperationSuspension release;
        boolean wasParked;
        synchronized (stateLock) {
            finished = true;
            continuation = null;
            release = suspension;
            suspension = null;
            stepWait = false;
            wasParked = parked;
            parked = false;
        }
        if (release != null) {
            release.releaseWait();
        }
        if (wasParked) {
            // This notification may come from an unentered thread: the parked execution unwinds itself.
            unitThread.abandonWithoutWaiting();
        }
    }

    private void driveOutcome(Object initialOutcome) {
        Object outcome = initialOutcome;
        while (true) {
            if (outcome instanceof ProtosIoOperationSuspension stepLeaf) {
                if (!retainStepWait(stepLeaf)) {
                    return;
                }
                // Ready already: the next step applies it at once.
                outcome = Objects.requireNonNull(
                        statefulEntry
                                ? target.call(activation, entryState)
                                : target.call(activation),
                        "operation-owned step returned null");
                continue;
            }
            if (!ProtosTailCallContinuation.isPending(outcome)) {
                finishCompletion(outcome);
                return;
            }
            Object next = outcome;

            ProtosIoOperationSuspension leaf = operationSuspensionLeaf(next);
            if (leaf.operation() != operation) {
                leaf.releaseWait();
                throw new IllegalStateException(
                        "C-prime continuation yielded a suspension owned by another I/O operation");
            }
            if (leaf.dependency().isReady()) {
                leaf.releaseWait();
                outcome = Objects.requireNonNull(
                        ProtosTailCallContinuation.resume(next, ProtosNullValue.INSTANCE),
                        "ready operation-owned C-prime continuation returned null");
                continue;
            }

            boolean release;
            synchronized (stateLock) {
                release = finished;
                if (!release) {
                    if (continuation != null || suspension != null) {
                        throw new IllegalStateException(
                                "operation C-prime driver already retains a continuation");
                    }
                    continuation = next;
                    suspension = leaf;
                }
            }
            if (release) {
                leaf.releaseWait();
                return;
            }
            leaf.retainWait();
            if (leaf.dependency().isReady()) {
                operation.requestDeferredCPrimeRunForRuntime();
            }
            return;
        }
    }

    /*
     * Retains the wait a step returned, holding no continuation; the next step starts when its
     * dependency is ready. Returns true when it is already ready, after releasing it.
     */
    private boolean retainStepWait(ProtosIoOperationSuspension leaf) {
        if (leaf.operation() != operation) {
            leaf.releaseWait();
            throw new IllegalStateException(
                    "operation-owned step returned a wait owned by another I/O operation");
        }
        if (leaf.dependency().isReady()) {
            leaf.releaseWait();
            return true;
        }
        boolean release;
        synchronized (stateLock) {
            release = finished;
            if (!release) {
                if (continuation != null || suspension != null) {
                    throw new IllegalStateException(
                            "operation-owned step already retains a wait");
                }
                suspension = leaf;
                stepWait = true;
            }
        }
        if (release) {
            leaf.releaseWait();
            return false;
        }
        leaf.retainWait();
        if (leaf.dependency().isReady()) {
            operation.requestDeferredCPrimeRunForRuntime();
        }
        return false;
    }

    private void finishCompletion(Object value) {
        synchronized (stateLock) {
            if (finished) {
                return;
            }
            finished = true;
        }
        completion.accept(operation, Objects.requireNonNull(value, "C-prime completion value"));
        if (!operation.terminal()) {
            throw new IllegalStateException(
                    "operation C-prime completion callback did not terminalize the I/O operation");
        }
    }

    private void finishFailure(ProtosObjectValue error) {
        synchronized (stateLock) {
            if (finished) {
                return;
            }
            finished = true;
        }
        failure.accept(operation, Objects.requireNonNull(error, "C-prime failure Error"));
        if (!operation.terminal()) {
            throw new IllegalStateException(
                    "operation C-prime failure callback did not terminalize the I/O operation");
        }
    }

    private static ProtosIoOperationSuspension operationSuspensionLeaf(Object top) {
        Object current = ProtosTailCallContinuation.suspensionLeaf(top);
        if (!(current instanceof ProtosIoOperationSuspension suspension)) {
            throw new UnsupportedOperationException(
                    "PLAT029 operation-owned C-prime suspension requires an operation-owned suspension leaf");
        }
        return suspension;
    }
}
