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
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosTaskThread;
import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.oracle.truffle.api.CallTarget;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs the segments of a Task. With a stack-preserving Task thread, a wait inside a segment parks
 * that thread in place; a Task its host caller drives waits on the host thread. Either way a
 * segment's outcome is complete, so the Task completes with it.
 */
final class ProtosBytecodeTaskExecution {
    private ProtosBytecodeTaskExecution() {}

    static void execute(
            ProtosTask task,
            CallTarget target,
            ProtosActivation activation) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(activation, "activation");

        activation.attachTask(task);
        runTaskSegment(
                task,
                activation,
                () -> target.call(activation));
    }

    /**
     * I115: a Task-owned entry made through the shared dispatcher. The
     * driver receives the dispatcher's outcome and resumes its continuation
     * without repeating the initial invocation; the callee roots own their
     * ReturnHomes.
     */
    static void executeRequest(ProtosTask task, ProtosCallRequest request) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(request, "request");
        runTaskSegment(task, request.caller(), request::callUncached);
    }

    /**
     * Runs the first segment of {@code task} on its own stack-preserving thread when the execution
     * host provides one, so a later wait parks that thread in place; otherwise on the caller.
     */
    private static void runTaskSegment(
            ProtosTask task,
            ProtosActivation activation,
            java.util.function.Supplier<Object> segment) {
        Optional<ProtosTaskThreads> threads = taskThreads(task);
        if (threads.isEmpty() || task.stackThreadForRuntime() != null) {
            runSegment(task, activation, segment);
            return;
        }
        threads.get().run(task, () -> runSegment(task, activation, segment));
    }

    private static Optional<ProtosTaskThreads> taskThreads(ProtosTask task) {
        if (task.hostDrivenForRuntime()
                && task.owner()
                        .currentActorForRuntime()
                        .flatMap(ProtosActor::processForRuntime)
                        .flatMap(ProtosProcessRuntime::executionHostForRuntime)
                        .isEmpty()) {
            // A host-driven root Task of a Process without an execution host runs and waits on
            // its host thread, which may be entered more than once.
            return Optional.empty();
        }
        return Optional.ofNullable(ProtosLanguageContext.taskThreadsForDomainOrNull(task.owner()));
    }

    /**
     * Whether the Process of {@code task} is hosted where guest thread creation is not permitted,
     * so an actual suspension of the Task signals an Error instead of waiting. A Task its host
     * caller drives is a host-initiated entry and keeps waiting.
     */
    static boolean rejectsSuspension(ProtosTask task) {
        return !task.hostDrivenForRuntime()
                && task.owner()
                .currentActorForRuntime()
                .flatMap(ProtosActor::processForRuntime)
                .flatMap(ProtosProcessRuntime::executionHostForRuntime)
                .map(host -> !host.permitsGuestThreadsForRuntime())
                .orElse(false);
    }

    /**
     * The wait of a Task that may not suspend, whose wait relationship is already registered:
     * a pending cancellation is honored first, a prerequisite that became ready meanwhile is
     * observed normally, and otherwise a fresh Error is signaled before anything suspends. The
     * caller removes the registered wait relationship when this throws.
     */
    static Object rejectSuspension(
            ProtosTask task,
            ProtosActivation activation,
            ProtosTask.WaitDependency dependency,
            java.util.function.Supplier<Object> resumer) {
        if (task.cancellationRequested()) {
            throw beginCancellationTransfer(task, "suspension without guest threads");
        }
        if (dependency.isReady()) {
            return resumer.get();
        }
        throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }

    /**
     * The wait of a Task inside a synchronous foreign callback, whose wait relationship is already
     * registered: a prerequisite that became ready is observed normally, a pending cancellation is
     * honored, and otherwise an actual suspension is rejected with an Error at its point.
     */
    static Object awaitInForeignCallback(
            ProtosTask task,
            ProtosActivation activation,
            ProtosTask.WaitDependency dependency,
            java.util.function.Supplier<Object> resumer) {
        try {
            if (task.beginSuspensionCapture(dependency)) {
                throw new IllegalStateException(
                        "suspension capture began inside a synchronous foreign callback");
            }
        } catch (ProtosTask.SuspensionInForeignExtentRejected rejected) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        if (task.cancellationRequested()) {
            throw beginCancellationTransfer(task, "synchronous foreign callback suspension");
        }
        return resumer.get();
    }

    /** Whether a wait of {@code task} can park its own thread at the calling point. */
    static boolean parksInPlace(ProtosTask task) {
        ProtosTaskThread thread = task.stackThreadForRuntime();
        return thread != null
                && thread.isCurrent()
                && !task.inSynchronousForeignCallbackForRuntime();
    }

    /**
     * Waits for {@code dependency}, whose wait relationship is already registered, by parking the
     * Task's own thread, then finishes the native operation through {@code resumer}. Readiness and
     * the cancellation-first rule are decided exactly as for a published continuation.
     */
    static Object awaitInPlace(
            ProtosTask task,
            ProtosTask.WaitDependency dependency,
            java.util.function.Supplier<Object> resumer) {
        if (task.beginSuspensionCapture(dependency)) {
            task.stackThreadForRuntime().park(dependency);
            if (task.cancellationRequested()) {
                throw beginCancellationTransfer(task, "parked Task resume");
            }
            if (!task.consumeResume(dependency)) {
                throw new IllegalStateException("parked Task resumed without its dependency");
            }
        } else if (task.cancellationRequested()) {
            throw beginCancellationTransfer(task, "pre-park suspension");
        }
        return resumer.get();
    }

    private static void runSegment(
            ProtosTask task,
            ProtosActivation activation,
            java.util.function.Supplier<Object> segment) {
        try {
            Object outcome =
                    Objects.requireNonNull(
                            segment.get(),
                            "Bytecode C-prime segment returned null");
            driveOutcome(task, activation, outcome);
        } catch (ProtosTaskCancellationException cancelled) {
            finishCancellationUnwind(task);
        } catch (ProtosNonLocalReturnException escaped) {
            /*
             * D177 defensive boundary: a cross-Task return is normally signalled as
             * InvalidReturn at its ^ (PLAT070). A transfer still escaping this Task is
             * treated exactly like a completed home per CALLABLES.md §14: an ordinary
             * Task failure instead of an uncaught escape. It carries no trace.
             */
            task.fail(ProtosCoreErrors.newInvalidReturn(activation));
        } catch (ProtosSignalException signalled) {
            task.fail(signalled.error(), ProtosDiagnosticTraceCapture.capture(signalled));
        }
    }

    /* Every segment's outcome is complete: a wait inside it parks the Task's thread in place. */
    private static void driveOutcome(
            ProtosTask task,
            ProtosActivation activation,
            Object outcome) {
        task.complete(ProtosNumericValueSupport.guestValue(outcome));
    }

    /**
     * A synchronous foreign callback inside {@code task}: the request runs
     * through the shared dispatcher; a wait inside it is resolved or rejected
     * at its suspension point ({@link #awaitInForeignCallback}).
     */
    static Object invokeNestedSynchronous(
            ProtosTask task,
            ProtosCallRequest request,
            ProtosActivation errorSite) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(errorSite, "errorSite");
        task.enterSynchronousForeignCallbackForRuntime();
        try {
            Object outcome = request.callUncached();
            Objects.requireNonNull(outcome, "nested synchronous call returned null");
            return ProtosNumericValueSupport.guestValue(outcome);
        } finally {
            task.exitSynchronousForeignCallbackForRuntime();
        }
    }

    static ProtosTaskCancellationException beginCancellationTransfer(
            ProtosTask task,
            String boundary) {
        if (!task.beginContinuationCancellationUnwindForRuntime()) {
            throw new IllegalStateException(
                    boundary + " cancellation was not observable");
        }
        return new ProtosTaskCancellationException();
    }

    private static void finishCancellationUnwind(ProtosTask task) {
        if (!task.finishCancellationUnwind()) {
            throw new IllegalStateException(
                    "C-prime cancellation transfer escaped without an active cancellation unwind");
        }
    }
}
