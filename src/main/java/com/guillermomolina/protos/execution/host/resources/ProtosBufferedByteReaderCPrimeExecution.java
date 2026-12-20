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
import com.guillermomolina.protos.runtime.ProtosBufferedByteIo;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.interop.TruffleObject;
import java.util.List;
import java.util.Objects;

/**
 * Private PLAT029 operation-owned C-prime plan for one active BufferedReader.read.
 *
 * <p>The buffered wrapper retains queueing, read-ahead, commitment, cancellation and
 * lifecycle semantics. This class owns only the suspendible guest-control extent:
 *
 * <pre>
 * target.read(max)
 *     -> await returned Future without a hidden Task
 *     -> return inert lower-outcome evidence to ProtosBufferedByteIo
 * </pre>
 *
 * <p>No Future terminal callback re-enters guest code.
 */
public final class ProtosBufferedByteReaderCPrimeExecution {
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
        enum Kind {
            FUTURE_TERMINAL,
            INVALID,
            INVOCATION_FAILED,
            OUTER_TERMINAL
        }

        private final Kind kind;
        private final ProtosFutureValue lower;

        private LowerOutcome(Kind kind, ProtosFutureValue lower) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.lower = lower;
        }

        static LowerOutcome fromFuture(ProtosFutureValue lower) {
            if (lower.state() == ProtosFutureValue.State.PENDING) {
                throw new IllegalStateException(
                        "BufferedReader lower Future projected before terminalization");
            }
            return new LowerOutcome(Kind.FUTURE_TERMINAL, lower);
        }

        static LowerOutcome invalid() {
            return new LowerOutcome(Kind.INVALID, null);
        }

        static LowerOutcome invocationFailed() {
            return new LowerOutcome(Kind.INVOCATION_FAILED, null);
        }

        static LowerOutcome outerTerminal() {
            return new LowerOutcome(Kind.OUTER_TERMINAL, null);
        }
    }

    static final class CallState implements ProtosIoStepWait.State {
        private final ProtosIoStepWait stepWait;

        @Override
        public ProtosIoStepWait stepWait() {
            return stepWait;
        }

        private final ProtosIoOperation operation;
        private final ProtosBufferedByteIo reader;
        private final Object target;
        /* The prepared positional arguments of the lower target call. */
        private final Object[] arguments;

        CallState(
                ProtosIoOperation operation,
                ProtosBufferedByteIo reader,
                Object target,
                Object[] arguments) {
            this.operation = Objects.requireNonNull(operation, "operation");
            this.stepWait = new ProtosIoStepWait(operation);
            this.reader = Objects.requireNonNull(reader, "reader");
            this.target = Objects.requireNonNull(target, "target");
            // Already an independent validated snapshot owned by this state; never written.
            this.arguments = Objects.requireNonNull(arguments, "arguments");
        }

        Object target() {
            return target;
        }

        Object[] arguments() {
            return arguments;
        }

        TargetInvocation invocationSucceeded(Object result) {
            return new TargetInvocation(
                    false,
                    Objects.requireNonNull(result, "BufferedReader target invocation result"));
        }

        TargetInvocation invocationFailed() {
            return new TargetInvocation(true, null);
        }

        /** PLAT070: the escaping transfer is accounted as the failed target invocation it is. */
        void transferEscaped() {
            if (!operation.terminal()) {
                reader.readInvocationFailedForCPrimeRuntime(operation);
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
            if (!reader.observeReadLowerForCPrimeRuntime(operation, lower)) {
                return LowerOutcome.outerTerminal();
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

    private ProtosBufferedByteReaderCPrimeExecution() {}

    public static Plan planForEnteredContext() {
        ProtosLanguageContext context =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException(
                    "BufferedReader C-prime execution requires an entered Protos Context");
        }
        return context.bufferedByteReaderCPrimePlanForRuntime();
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
                                    builder.createLocal("bufferedReaderTargetCall", null);
                            BytecodeLocal child =
                                    builder.createLocal("bufferedReaderTargetChild", null);
                            BytecodeLocal resume =
                                    builder.createLocal("bufferedReaderTargetResume", null);
                            BytecodeLocal targetResult =
                                    builder.createLocal("bufferedReaderTargetResult", null);
                            BytecodeLocal invocation =
                                    builder.createLocal("bufferedReaderTargetInvocation", null);
                            BytecodeLocal lowerOutcome =
                                    builder.createLocal("bufferedReaderLowerOutcome", null);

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
            ProtosBufferedByteIo reader,
            Object target,
            List<?> arguments) {
        Objects.requireNonNull(arguments, "arguments");
        Object[] snapshot = new Object[arguments.size()];
        for (int index = 0; index < snapshot.length; index++) {
            snapshot[index] = Objects.requireNonNull(arguments.get(index), "argument");
        }
        scheduleSnapshot(plan, operation, reader, target, snapshot);
    }

    /**
     * {@link #schedule(Plan, ProtosIoOperation, ProtosBufferedByteIo, Object, List)} for already
     * prepared positional arguments; the deferred call retains an independent snapshot of the
     * array, so later writes to the caller's array cannot change the prepared arguments.
     */
    public static void schedule(
            Plan plan,
            ProtosIoOperation operation,
            ProtosBufferedByteIo reader,
            Object target,
            Object[] arguments) {
        Objects.requireNonNull(arguments, "arguments");
        Object[] snapshot = new Object[arguments.length];
        for (int index = 0; index < snapshot.length; index++) {
            snapshot[index] = Objects.requireNonNull(arguments[index], "argument");
        }
        scheduleSnapshot(plan, operation, reader, target, snapshot);
    }

    /** Schedules with an exact-size validated snapshot owned exclusively by the new call state. */
    private static void scheduleSnapshot(
            Plan plan,
            ProtosIoOperation operation,
            ProtosBufferedByteIo reader,
            Object target,
            Object[] arguments) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(reader, "reader");

        CallState state = new CallState(operation, reader, target, arguments);
        ProtosBytecodeIoOperationExecution.installAndScheduleWithEntryState(
                operation,
                plan.target,
                operation.deferredCPrimeActivationForRuntime(),
                state,
                (current, result) -> {
                    if (!(result instanceof LowerOutcome outcome)) {
                        reader.unexpectedReadCPrimeCompletionForRuntime(current);
                        return;
                    }
                    switch (outcome.kind) {
                        case FUTURE_TERMINAL ->
                                reader.consumeReadLowerForCPrimeRuntime(
                                        current, outcome.lower);
                        case INVALID ->
                                reader.invalidReadLowerForCPrimeRuntime(current);
                        case INVOCATION_FAILED ->
                                reader.readInvocationFailedForCPrimeRuntime(current);
                        case OUTER_TERMINAL -> { }
                    }
                },
                reader::readCPrimeDriverFailedForRuntime);
    }
}
