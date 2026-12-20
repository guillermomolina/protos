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
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.interop.TruffleObject;
import java.util.Objects;

/**
 * Private PLAT029 execution plan for one active TextWriter target write/flush operation.
 *
 * <p>Queueing, encoder state, commitment and permanent writer failure remain owned by
 * {@code ProtosTextWriter}. This class owns only the C-prime extent:
 *
 * <pre>
 * target.write/flush ordinary guest send
 *     -> await the returned Future without a hidden Task
 *     -> return inert lower-outcome evidence to the writer
 * </pre>
 */
public final class ProtosTextWriterCPrimeExecution {
    public interface Completion {
        void lowerResolved();
        void lowerFailed(ProtosObjectValue error);
        void lowerCancelled();
        void invalidLowerFuture();
        void invocationFailed();
    }

    public static final class Plan {
        private final RootCallTarget target;

        private Plan(RootCallTarget target) {
            this.target = Objects.requireNonNull(target, "target");
        }
    }

    static final class TargetInvocation {
        private final boolean failed;
        private final Object result;

        private TargetInvocation(boolean failed, Object result) {
            this.failed = failed;
            this.result = result;
        }
    }

    // Private root result: automatic root instrumentation requires an interop carrier.
    // No guest members or operations are exported by this transport.
    static final class LowerOutcome implements TruffleObject {
        enum Kind { RESOLVED, FAILED, CANCELLED, INVALID, INVOCATION_FAILED }

        private final Kind kind;
        private final ProtosObjectValue error;

        private LowerOutcome(Kind kind, ProtosObjectValue error) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.error = error;
        }

        static LowerOutcome fromFuture(ProtosFutureValue future) {
            return switch (future.state()) {
                case RESOLVED -> new LowerOutcome(Kind.RESOLVED, null);
                case FAILED ->
                        new LowerOutcome(
                                Kind.FAILED,
                                future.failedError()
                                        .orElseThrow(
                                                () ->
                                                        new IllegalStateException(
                                                                "failed TextWriter lower Future has no Error")));
                case CANCELLED -> new LowerOutcome(Kind.CANCELLED, null);
                case PENDING ->
                        throw new IllegalStateException(
                                "TextWriter lower Future projected before terminalization");
            };
        }

        static LowerOutcome invalid() {
            return new LowerOutcome(Kind.INVALID, null);
        }

        static LowerOutcome invocationFailed() {
            return new LowerOutcome(Kind.INVOCATION_FAILED, null);
        }
    }

    static final class CallState implements ProtosIoStepWait.State {
        private final ProtosIoStepWait stepWait;

        @Override
        public ProtosIoStepWait stepWait() {
            return stepWait;
        }

        private final ProtosIoOperation operation;
        private final Object target;
        private final String selector;
        /* The prepared positional arguments of the lower target call. */
        private final Object[] arguments;
        private final Completion completion;

        CallState(
                ProtosIoOperation operation,
                Object target,
                String selector,
                Object[] arguments,
                Completion completion) {
            this.operation = Objects.requireNonNull(operation, "operation");
            this.stepWait = new ProtosIoStepWait(operation);
            this.completion = Objects.requireNonNull(completion, "completion");
            this.target = Objects.requireNonNull(target, "target");
            this.selector = Objects.requireNonNull(selector, "selector");
            Objects.requireNonNull(arguments, "arguments");
            Object[] copy = new Object[arguments.length];
            for (int i = 0; i < arguments.length; i++) {
                copy[i] = Objects.requireNonNull(arguments[i], "arguments element");
            }
            this.arguments = copy;
        }

        Object target() {
            return target;
        }

        String selector() {
            return selector;
        }

        Object[] arguments() {
            return arguments;
        }

        TargetInvocation invocationSucceeded(Object result) {
            return new TargetInvocation(
                    false,
                    Objects.requireNonNull(result, "TextWriter target invocation result"));
        }

        TargetInvocation invocationFailed() {
            return new TargetInvocation(true, null);
        }

        /** PLAT070: the escaping transfer is accounted as the failed target invocation it is. */
        void transferEscaped() {
            if (!operation.terminal()) {
                completion.invocationFailed();
            }
        }

        Object awaitTargetFuture(TargetInvocation invocation) {
            Objects.requireNonNull(invocation, "invocation");
            if (invocation.failed) {
                return LowerOutcome.invocationFailed();
            }
            if (!(invocation.result instanceof ProtosFutureValue lower)) {
                return LowerOutcome.invalid();
            }
            Object wait = ProtosStandardFutureProtocol.awaitFutureForIoOperationContinuationForRuntime(
                    lower,
                    operation,
                    () -> LowerOutcome.fromFuture(lower));
            if (wait instanceof ProtosFutureValue terminal) {
                return LowerOutcome.fromFuture(terminal);
            }
            if (wait instanceof ProtosIoOperationSuspension leaf
                    && ProtosBytecodeIoOperationExecution.waitsInPlace(operation)) {
                // On the driver's own thread the wait parks that thread in place.
                return ProtosBytecodeIoOperationExecution.awaitInPlace(operation, leaf);
            }
            return wait;
        }
    }

    private ProtosTextWriterCPrimeExecution() {}

    public static Plan planForEnteredContext() {
        ProtosLanguageContext context =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException(
                    "TextWriter C-prime execution requires an entered Protos Context");
        }
        return context.textWriterCPrimePlanForRuntime();
    }

    static Plan createPlan(ProtosLanguage language) {
        Objects.requireNonNull(language, "language");
        BytecodeRootNodes<ProtosBytecodeRootNode> roots =
                ProtosBytecodeRootNodeGen.create(
                        language,
                        BytecodeConfig.DEFAULT,
                        builder -> {
                            builder.beginRoot();
                            // PLAT070: account internal transfers crossing this root.
                            BytecodeLocal transferAccounting =
                                    ProtosIoCPrimeTransferAccounting.begin(builder);

                            // A step whose previous step returned a wait answers that wait's outcome.
                            builder.beginIfThen();
                            builder.beginIsIoStepResumed();
                            builder.emitLoadArgument(1);
                            builder.endIsIoStepResumed();
                            builder.beginBlock();
                            ProtosIoCPrimeTransferAccounting.markCompleted(builder, transferAccounting);
                            builder.beginReturn();
                            builder.beginResumeIoStepWait();
                            builder.emitLoadArgument(1);
                            builder.endResumeIoStepWait();
                            builder.endReturn();
                            builder.endBlock();
                            builder.endIfThen();

                            BytecodeLocal prepared =
                                    builder.createLocal("textWriterTargetCall", null);
                            BytecodeLocal child =
                                    builder.createLocal("textWriterTargetChild", null);
                            BytecodeLocal resume =
                                    builder.createLocal("textWriterTargetResume", null);
                            BytecodeLocal targetResult =
                                    builder.createLocal("textWriterTargetResult", null);
                            BytecodeLocal invocation =
                                    builder.createLocal("textWriterTargetInvocation", null);
                            BytecodeLocal lowerOutcome =
                                    builder.createLocal("textWriterLowerOutcome", null);

                            /*
                             * Map an ordinary guest Error/control transfer during target invocation
                             * to the writer's existing invocation-failure lane. The target Closure's
                             * ReturnHome is owned and closed by its own root.
                             */
                            builder.beginTryCatch();

                            builder.beginBlock();
                            builder.beginStoreLocal(prepared);
                            builder.beginIoPrepareTargetCall(false);
                            builder.emitLoadArgument(1);
                            builder.emitLoadArgument(0);
                            builder.endIoPrepareTargetCall();
                            builder.endStoreLocal();
                            builder.beginBlock();

                            builder.beginStoreLocal(child);
                            builder.beginCallRequest(false);
                            builder.emitLoadLocal(prepared);
                            builder.endCallRequest();
                            builder.endStoreLocal();

                            builder.beginWhile();
                            builder.beginIsContinuation();
                            builder.emitLoadLocal(child);
                            builder.endIsContinuation();
                            builder.beginBlock();
                            builder.beginStoreLocal(resume);
                            builder.beginYield();
                            builder.emitLoadLocal(child);
                            builder.endYield();
                            builder.endStoreLocal();
                            builder.beginStoreLocal(child);
                            builder.beginResumeDispatchedContinuation();
                            builder.emitLoadLocal(child);
                            builder.emitLoadLocal(resume);
                            builder.endResumeDispatchedContinuation();
                            builder.endStoreLocal();
                            builder.endBlock();
                            builder.endWhile();

                            builder.beginStoreLocal(targetResult);
                            builder.beginMaterializePrimitiveNumericCarrier(true);
                            builder.emitLoadLocal(child);
                            builder.endMaterializePrimitiveNumericCarrier();
                            builder.endStoreLocal();

                            builder.endBlock();

                            builder.beginStoreLocal(invocation);
                            builder.beginIoInvocationSucceeded(false);
                            builder.emitLoadArgument(1);
                            builder.emitLoadLocal(targetResult);
                            builder.endIoInvocationSucceeded();
                            builder.endStoreLocal();
                            builder.endBlock();

                            builder.beginBlock();
                            builder.beginStoreLocal(invocation);
                            builder.beginIoInvocationFailed();
                            builder.emitLoadArgument(1);
                            builder.endIoInvocationFailed();
                            builder.endStoreLocal();
                            builder.endBlock();

                            builder.endTryCatch();

                            builder.beginStoreLocal(lowerOutcome);
                            builder.beginIoInvocationSucceeded(true);
                            builder.emitLoadArgument(1);
                            builder.emitLoadLocal(invocation);
                            builder.endIoInvocationSucceeded();
                            builder.endStoreLocal();

                            /*
                             * The lower Future wait is itself the operation-owned PLAT029 leaf.
                             * It is not another guest send to Future.value() and therefore cannot
                             * be redirected by Future instance mutation/override.
                             */
                            builder.beginIfThen();
                            builder.beginIsContinuation();
                            builder.emitLoadLocal(lowerOutcome);
                            builder.endIsContinuation();
                            builder.beginBlock();
                            // A pending lower Future ends this step without a continuation.
                            ProtosIoCPrimeTransferAccounting.markCompleted(builder, transferAccounting);
                            builder.beginReturn();
                            builder.beginRetainIoStepWait();
                            builder.emitLoadArgument(1);
                            builder.emitLoadLocal(lowerOutcome);
                            builder.endRetainIoStepWait();
                            builder.endReturn();
                            builder.endBlock();
                            builder.endIfThen();

                            ProtosIoCPrimeTransferAccounting.markCompleted(
                                    builder, transferAccounting);
                            builder.beginReturn();
                            builder.emitLoadLocal(lowerOutcome);
                            builder.endReturn();
                            ProtosIoCPrimeTransferAccounting.end(
                                    builder, transferAccounting);
                            builder.endRoot();
                        });
        return new Plan(roots.getNode(0).getCallTarget());
    }

    public static void schedule(
            Plan plan,
            ProtosIoOperation operation,
            Object target,
            String selector,
            Object[] arguments,
            Completion completion) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(completion, "completion");

        CallState state = new CallState(operation, target, selector, arguments, completion);
        ProtosBytecodeIoOperationExecution.installAndScheduleWithEntryState(
                operation,
                plan.target,
                operation.deferredCPrimeActivationForRuntime(),
                state,
                (current, result) -> {
                    if (!(result instanceof LowerOutcome outcome)) {
                        throw new IllegalStateException(
                                "TextWriter C-prime root returned an invalid outcome carrier");
                    }
                    switch (outcome.kind) {
                        case RESOLVED -> completion.lowerResolved();
                        case FAILED -> completion.lowerFailed(outcome.error);
                        case CANCELLED -> completion.lowerCancelled();
                        case INVALID -> completion.invalidLowerFuture();
                        case INVOCATION_FAILED -> completion.invocationFailed();
                    }
                },
                (current, error) -> completion.invocationFailed());
    }
}
