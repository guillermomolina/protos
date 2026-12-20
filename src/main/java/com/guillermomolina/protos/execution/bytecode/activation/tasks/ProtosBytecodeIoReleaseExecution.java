/* APL-1.0 licensed work; see LICENSE.TXT. */
package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosExecutionAbandoned;
import com.guillermomolina.protos.runtime.ProtosIoReleaseExecution;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTaskThread;
import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.nodes.ControlFlowException;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Private PLAT030 Bytecode DSL driver for one lifecycle-release execution record. */
final class ProtosBytecodeIoReleaseExecution
        implements ProtosIoReleaseExecution.DeferredCPrimeExecutionForRuntime {
    private final ProtosIoReleaseExecution release;
    private final CallTarget target;
    private final ProtosActivation activation;
    private final Object entryState;
    private final boolean statefulEntry;
    private final BiConsumer<ProtosIoReleaseExecution, Object> completion;
    private final BiConsumer<ProtosIoReleaseExecution, ProtosObjectValue> failure;
    private final Object stateLock = new Object();
    private boolean started;
    private boolean finished;
    /* The release root's own continuation, retained while it yields its lower Future's wait. */
    private ContinuationResult continuation;
    private ProtosIoReleaseSuspension suspension;
    /* The thread keeping this execution's stack, when it runs on one. */
    private ProtosTaskThread unitThread;
    /* Whether the execution waits in place for suspension's dependency, instead of retaining a continuation. */
    private boolean parked;

    private ProtosBytecodeIoReleaseExecution(
            ProtosIoReleaseExecution release,
            CallTarget target,
            ProtosActivation activation,
            Object entryState,
            boolean statefulEntry,
            BiConsumer<ProtosIoReleaseExecution, Object> completion,
            BiConsumer<ProtosIoReleaseExecution, ProtosObjectValue> failure) {
        this.release = Objects.requireNonNull(release, "release");
        this.target = Objects.requireNonNull(target, "target");
        this.activation = Objects.requireNonNull(activation, "activation");
        this.entryState = entryState;
        this.statefulEntry = statefulEntry;
        this.completion = Objects.requireNonNull(completion, "completion");
        this.failure = Objects.requireNonNull(failure, "failure");
        if (activation.task().isPresent()) {
            throw new IllegalArgumentException(
                    "release-owned C-prime execution cannot use a Task-owned activation");
        }
        if (activation.deferredCPrimeReleaseForRuntime().orElse(null) != release) {
            throw new IllegalArgumentException(
                    "release-owned C-prime activation belongs to another execution owner");
        }
        if (activation.executionDomain() != release.origin().executionDomain()) {
            throw new IllegalArgumentException(
                    "release-owned C-prime activation belongs to another Actor domain");
        }
    }

    static void installAndScheduleWithEntryState(
            ProtosIoReleaseExecution release,
            CallTarget target,
            ProtosActivation activation,
            Object entryState,
            BiConsumer<ProtosIoReleaseExecution, Object> completion,
            BiConsumer<ProtosIoReleaseExecution, ProtosObjectValue> failure) {
        ProtosBytecodeIoReleaseExecution execution =
                new ProtosBytecodeIoReleaseExecution(
                        release, target, activation,
                        Objects.requireNonNull(entryState, "entryState"), true,
                        completion, failure);
        release.installDeferredCPrimeExecutionForRuntime(execution);
        if (!release.requestDeferredCPrimeRunForRuntime()) {
            throw new IllegalStateException(
                    "fresh lifecycle-release C-prime execution could not become runnable");
        }
    }

    @Override
    public void runSegment(ProtosIoReleaseExecution scheduledRelease) {
        if (scheduledRelease != release) {
            throw new IllegalArgumentException(
                    "release-owned C-prime driver dispatched for another lifecycle release");
        }
        ContinuationResult resumeContinuation = null;
        ProtosIoReleaseSuspension resumeSuspension = null;
        boolean initial = false;
        boolean resumeParked = false;
        synchronized (stateLock) {
            if (finished) return;
            if (parked) {
                if (!suspension.dependency().isReady()) return;
                resumeSuspension = suspension;
                suspension = null;
                parked = false;
                resumeParked = true;
            } else if (continuation != null) {
                if (!suspension.dependency().isReady()) return;
                resumeContinuation = continuation;
                resumeSuspension = suspension;
                continuation = null;
                suspension = null;
            } else {
                if (started) {
                    throw new IllegalStateException(
                            "release C-prime driver has no retained continuation to resume");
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
        if (initial && startOnOwnThread()) {
            return;
        }
        try {
            Object outcome;
            if (initial) {
                outcome = Objects.requireNonNull(
                        statefulEntry ? target.call(activation, entryState) : target.call(activation),
                        "release-owned C-prime entry returned null");
            } else {
                resumeSuspension.releaseWait();
                outcome = Objects.requireNonNull(
                        resumeRoot(resumeContinuation),
                        "release-owned C-prime continuation returned null");
            }
            driveOutcome(outcome);
        } catch (ProtosSignalException signalled) {
            finishFailure(signalled.error());
        }
    }

    /*
     * Runs the whole release on its own stack-preserving thread when the execution host provides
     * one; the calling domain owner waits until it waits in place or ends.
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
                    statefulEntry ? target.call(activation, entryState) : target.call(activation),
                    "release-owned C-prime entry returned null");
            driveOutcome(outcome);
        } catch (ProtosSignalException signalled) {
            finishFailure(signalled.error());
        } catch (ProtosExecutionAbandoned abandoned) {
            // The release became terminal while waiting; its terminal outcome is already owned.
        }
    }

    /** Whether a wait of {@code release}'s execution can park its own thread at the calling point. */
    static boolean waitsInPlace(ProtosIoReleaseExecution release) {
        return release.deferredCPrimeExecutionForRuntime()
                        instanceof ProtosBytecodeIoReleaseExecution execution
                && execution.unitThread != null
                && execution.unitThread.isCurrent();
    }

    /**
     * Waits in place for {@code leaf}'s dependency on this release's own thread, with the same
     * retained wait relationship and scheduling as a retained continuation, then finishes the
     * native operation through the leaf.
     */
    static Object awaitInPlace(ProtosIoReleaseExecution release, ProtosIoReleaseSuspension leaf) {
        ProtosBytecodeIoReleaseExecution execution =
                (ProtosBytecodeIoReleaseExecution) release.deferredCPrimeExecutionForRuntime();
        return execution.awaitInPlace(leaf);
    }

    private Object awaitInPlace(ProtosIoReleaseSuspension leaf) {
        if (leaf.release() != release) {
            leaf.releaseWait();
            throw new IllegalStateException(
                    "release-owned wait belongs to another lifecycle release");
        }
        if (!leaf.dependency().isReady()) {
            boolean discard;
            synchronized (stateLock) {
                discard = finished;
                if (!discard) {
                    if (continuation != null || suspension != null) {
                        throw new IllegalStateException(
                                "release C-prime driver already retains a wait");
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
                release.requestDeferredCPrimeRunForRuntime();
            }
            // Resumed by runSegment after it released the wait; abandoned on terminality.
            unitThread.parkInPlace();
        } else {
            leaf.releaseWait();
        }
        return leaf.resume();
    }

    @Override
    public void releaseTerminalized(ProtosIoReleaseExecution terminalRelease) {
        if (terminalRelease != release) {
            throw new IllegalArgumentException(
                    "release-owned C-prime terminal notification belongs to another release");
        }
        ProtosIoReleaseSuspension retained;
        boolean wasParked;
        synchronized (stateLock) {
            finished = true;
            continuation = null;
            retained = suspension;
            suspension = null;
            wasParked = parked;
            parked = false;
        }
        if (retained != null) retained.releaseWait();
        if (wasParked) {
            // This notification may come from an unentered thread: the parked release unwinds itself.
            unitThread.abandonWithoutWaiting();
        }
    }

    private void driveOutcome(Object initialOutcome) {
        Object outcome = initialOutcome;
        while (true) {
            if (!(outcome instanceof ContinuationResult next)) {
                finishCompletion(outcome);
                return;
            }
            ProtosIoReleaseSuspension leaf = releaseSuspensionLeaf(next);
            if (leaf.release() != release) {
                leaf.releaseWait();
                throw new IllegalStateException(
                        "C-prime continuation yielded a suspension owned by another lifecycle release");
            }
            if (leaf.dependency().isReady()) {
                leaf.releaseWait();
                outcome = Objects.requireNonNull(
                        resumeRoot(next),
                        "ready release-owned C-prime continuation returned null");
                continue;
            }
            boolean discard;
            synchronized (stateLock) {
                discard = finished;
                if (!discard) {
                    if (continuation != null || suspension != null) {
                        throw new IllegalStateException(
                                "release C-prime driver already retains a continuation");
                    }
                    continuation = next;
                    suspension = leaf;
                }
            }
            if (discard) {
                leaf.releaseWait();
                return;
            }
            leaf.retainWait();
            if (leaf.dependency().isReady()) release.requestDeferredCPrimeRunForRuntime();
            return;
        }
    }

    private void finishCompletion(Object value) {
        synchronized (stateLock) {
            if (finished) return;
            finished = true;
        }
        completion.accept(release, Objects.requireNonNull(value, "release C-prime completion value"));
        if (!release.terminal()) {
            throw new IllegalStateException(
                    "release C-prime completion callback did not terminalize the lifecycle release");
        }
    }

    private void finishFailure(ProtosObjectValue error) {
        synchronized (stateLock) {
            if (finished) return;
            finished = true;
        }
        failure.accept(release, Objects.requireNonNull(error, "release C-prime failure Error"));
        if (!release.terminal()) {
            throw new IllegalStateException(
                    "release C-prime failure callback did not terminalize the lifecycle release");
        }
    }

    /*
     * Resumes the release root's own continuation; a control transfer leaving it completes the
     * home its frame owns, as a dispatched call's would.
     */
    private static Object resumeRoot(ContinuationResult continuation) {
        try {
            return continuation.continueWith(ProtosNullValue.INSTANCE);
        } catch (ControlFlowException transfer) {
            return ProtosFunctionCallDispatchers.completeOwnedTransfer(
                    ProtosFrameArguments.ownedReturnHomeOrNull(
                            continuation.getFrame().getArguments()),
                    transfer);
        }
    }

    /* The release root yields its lower Future's wait directly. */
    private static ProtosIoReleaseSuspension releaseSuspensionLeaf(ContinuationResult top) {
        Object current = top.getResult();
        if (!(current instanceof ProtosIoReleaseSuspension suspension)) {
            throw new UnsupportedOperationException(
                    "PLAT030 release-owned C-prime suspension requires a release-owned suspension leaf");
        }
        return suspension;
    }
}
