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
package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Mechanical execution of one exact entry as a real RootActor-local cooperative task.
 *
 * <p>This class owns no CLI, test, reporting, timeout, worker or scheduling policy. It only drives
 * the supplied Actor execution domain until the supplied root task reaches a semantic terminal
 * state and then returns inert terminal data.
 */
public final class ProtosRootTaskExecution {
    private ProtosRootTaskExecution() {}

    public static ProtosExecutionOutcome execute(
            CallTarget target,
            ProtosActivation activation) {
        return execute(target, activation, null);
    }

    /** Executes with an optional host association before the exact RootTask first runs. */
    public static ProtosExecutionOutcome execute(
            CallTarget target,
            ProtosActivation activation,
            Consumer<ProtosTask> association) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(activation, "activation");
        if (!isProductionBytecodeRoot(target)) {
            throw new IllegalArgumentException(
                    "cooperative RootTask execution requires a semantic Bytecode root");
        }

        return runRootTask(
                activation,
                task -> ProtosBytecodeTaskExecution.execute(task, target, activation),
                association);
    }

    /**
     * Invokes an already-materialized source-backed Closure as a RootActor-local cooperative root
     * task with the same terminal-state mapping as {@link #execute(CallTarget, ProtosActivation)}.
     *
     * <p>The Closure must belong to the Polyglot Context the caller is entered in. {@code creator}
     * supplies the Prelude, module state and execution domain of the invocation.
     */
    public static ProtosExecutionOutcome executeClosure(
            ProtosClosureValue closure,
            List<?> supplied,
            ProtosActivation creator) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(supplied, "supplied");
        Objects.requireNonNull(creator, "creator");
        return runRootTask(
                creator,
                task -> ProtosClosureInvoker.executeInTaskForRuntime(closure, supplied, creator, task),
                null);
    }

    private static ProtosExecutionOutcome runRootTask(
            ProtosActivation activation, ProtosTask.Continuation continuation,
            Consumer<ProtosTask> association) {
        // Number construction is bound once to this language Context.
        // No arithmetic node needs to recover a Protos caller/Prelude chain.
        ProtosLanguageContext languageContext =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (languageContext != null) {
            activation.prelude().ifPresent(languageContext::bindNumericFactoryPreludeForRuntime);
        }
        ProtosActorExecutionDomain domain = activation.executionDomain();
        // The first segment runs directly; only later runnable re-entries use the Actor queue.
        ProtosTask rootTask = domain.runFreshRootTaskDirectly(continuation, association);

        if (languageContext != null) {
            domain.dispatchEnteredUntilTerminal(rootTask);
        } else {
            domain.dispatchUntilTerminal(rootTask, () -> false);
        }

        return switch (rootTask.state()) {
            case COMPLETED ->
                    ProtosExecutionOutcome.completed(
                            rootTask
                                    .result()
                                    .orElseThrow(
                                            () ->
                                                    new IllegalStateException(
                                                            "completed root task has no result")));
            case FAILED -> {
                Object failure =
                        rootTask
                                .failure()
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "failed root task has no error"));
                if (!(failure instanceof ProtosObjectValue error)) {
                    throw new IllegalStateException(
                            "root task failed with a non-Protos error value");
                }
                yield ProtosExecutionOutcome.failed(
                        error,
                        rootTask.failureDiagnosticTraceForRuntime().orElse(null));
            }
            case CANCELLED -> ProtosExecutionOutcome.cancelled();
            default ->
                    throw new IllegalStateException(
                            "root task returned before reaching a terminal state");
        };
    }
    private static boolean isProductionBytecodeRoot(CallTarget target) {
        return target instanceof RootCallTarget rootTarget
                && rootTarget.getRootNode() instanceof ProtosBytecodeRootNode root
                && root.isSemanticActivationRoot();
    }

}
