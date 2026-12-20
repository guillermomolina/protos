/* APL-1.0 licensed work; see LICENSE.TXT. */
package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosBufferedByteIo;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import java.util.Objects;

/**
 * Private PLAT029/PLAT031 operation-owned C-prime plan for one ordinary
 * BufferedWriter.flush.
 *
 * <p>The complete guest callback extent is one C-prime execution:
 *
 * <pre>
 * optional target.write(pending)
 *     -> await lower Future
 *     -> D117 first-effect settlement
 *     -> optional target.flush()
 *     -> await lower Future
 *     -> committed aftermath
 * </pre>
 *
 * <p>The buffered wrapper remains the sole queue/output/poison authority and
 * {@link ProtosIoOperation} remains the sole commitment/cancellation authority.
 * No lower Future owns continuation state and no hidden Task is introduced.
 */
public final class ProtosBufferedByteWriterCPrimeExecution {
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

    static final class LowerOutcome {
        enum Kind { RESOLVED, FAILED, CANCELLED, INVALID, INVOCATION_FAILED }

        private final Kind kind;
        private final ProtosObjectValue error;

        private LowerOutcome(Kind kind, ProtosObjectValue error) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.error = error;
        }

        static LowerOutcome fromFuture(ProtosFutureValue lower) {
            return switch (lower.state()) {
                case RESOLVED -> new LowerOutcome(Kind.RESOLVED, null);
                case FAILED ->
                        new LowerOutcome(
                                Kind.FAILED,
                                lower.failedError()
                                        .orElseThrow(
                                                () ->
                                                        new IllegalStateException(
                                                                "failed BufferedWriter lower Future has no Error")));
                case CANCELLED -> new LowerOutcome(Kind.CANCELLED, null);
                case PENDING ->
                        throw new IllegalStateException(
                                "BufferedWriter lower Future projected before terminalization");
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
        private final ProtosBufferedByteIo writer;
        private final Object target;
        private final boolean writeFirst;
        private final int pendingLength;
        /* The prepared positional arguments of the first lower target call. */
        private final Object[] firstArguments;
        private boolean firstOutcomeApplied;

        CallState(
                ProtosIoOperation operation,
                ProtosBufferedByteIo writer,
                Object target,
                boolean writeFirst,
                int pendingLength,
                Object[] firstArguments) {
            this.operation = Objects.requireNonNull(operation, "operation");
            this.stepWait = new ProtosIoStepWait(operation);
            this.writer = Objects.requireNonNull(writer, "writer");
            this.target = Objects.requireNonNull(target, "target");
            this.writeFirst = writeFirst;
            this.pendingLength = pendingLength;
            Objects.requireNonNull(firstArguments, "firstArguments");
            Object[] copy = new Object[firstArguments.length];
            for (int i = 0; i < firstArguments.length; i++) {
                copy[i] = Objects.requireNonNull(firstArguments[i], "firstArguments element");
            }
            this.firstArguments = copy;
        }

        Object target() {
            return target;
        }

        String firstSelector() {
            return writeFirst ? "write" : "flush";
        }

        Object[] firstArguments() {
            return firstArguments;
        }

        boolean beginFirstEffectAttempt() {
            return writer.beginFlushFirstEffectForCPrimeRuntime(operation);
        }

        TargetInvocation invocationSucceeded(Object result) {
            return new TargetInvocation(
                    false,
                    Objects.requireNonNull(
                            result, "BufferedWriter target invocation result"));
        }

        TargetInvocation invocationFailed() {
            return new TargetInvocation(true, null);
        }

        Object awaitTargetFuture(TargetInvocation invocation) {
            Objects.requireNonNull(invocation, "invocation");
            if (invocation.failed) {
                return LowerOutcome.invocationFailed();
            }
            if (!(invocation.result instanceof ProtosFutureValue lower)) {
                return LowerOutcome.invalid();
            }

            writer.installFlushLowerForCPrimeRuntime(operation, lower);
            Object wait = ProtosStandardFutureProtocol.awaitFutureForIoOperationContinuationForRuntime(
                    lower,
                    operation,
                    () -> projectFlushLower(lower));
            if (wait instanceof ProtosFutureValue terminal) {
                return projectFlushLower(terminal);
            }
            if (wait instanceof ProtosIoOperationSuspension leaf
                    && ProtosBytecodeIoOperationExecution.waitsInPlace(operation)) {
                // On the driver's own thread the wait parks that thread in place.
                return ProtosBytecodeIoOperationExecution.awaitInPlace(operation, leaf);
            }
            return wait;
        }

        private LowerOutcome projectFlushLower(ProtosFutureValue lower) {
            writer.clearFlushLowerForCPrimeRuntime(operation, lower);
            return LowerOutcome.fromFuture(lower);
        }

        /**
         * PLAT070: the escaping transfer is accounted as the failed target invocation of the
         * phase it interrupted (first write/flush, or the follow-up flush).
         */
        void transferEscaped() {
            if (operation.terminal()) {
                return;
            }
            if (firstOutcomeApplied) {
                writer.flushFollowupUnknownFailureForCPrimeRuntime(operation);
            } else {
                writer.flushFirstLowerUnknownFailureForCPrimeRuntime(operation);
            }
        }

        boolean applyFirstOutcome(LowerOutcome outcome) {
            Objects.requireNonNull(outcome, "outcome");
            boolean runFollowupFlush = applyFirstOutcomeToWriter(outcome);
            // PLAT070: the first phase counts as completed only once the writer committed it.
            firstOutcomeApplied = true;
            return runFollowupFlush;
        }

        private boolean applyFirstOutcomeToWriter(LowerOutcome outcome) {
            return switch (outcome.kind) {
                case RESOLVED ->
                        writer.flushFirstLowerResolvedForCPrimeRuntime(
                                operation, writeFirst, pendingLength);
                case FAILED -> {
                    writer.flushFirstLowerFailedForCPrimeRuntime(
                            operation, outcome.error);
                    yield false;
                }
                case CANCELLED -> {
                    writer.flushFirstLowerCancelledForCPrimeRuntime(operation);
                    yield false;
                }
                case INVALID, INVOCATION_FAILED -> {
                    writer.flushFirstLowerUnknownFailureForCPrimeRuntime(operation);
                    yield false;
                }
            };
        }

        /**
         * Applies the outcome of the wait the previous step returned to the phase that waited:
         * the first write or flush until its outcome is applied, the follow-up flush after.
         * Answers whether the follow-up flush must still run.
         */
        boolean applyResumedOutcome(LowerOutcome outcome) {
            return firstOutcomeApplied
                    ? applyFollowupFlushOutcome(outcome)
                    : applyFirstOutcome(outcome);
        }

        boolean applyFollowupFlushOutcome(LowerOutcome outcome) {
            Objects.requireNonNull(outcome, "outcome");
            switch (outcome.kind) {
                case RESOLVED ->
                        writer.flushFollowupResolvedForCPrimeRuntime(operation);
                case FAILED ->
                        writer.flushFollowupFailedForCPrimeRuntime(
                                operation, outcome.error);
                case CANCELLED, INVALID, INVOCATION_FAILED ->
                        writer.flushFollowupUnknownFailureForCPrimeRuntime(operation);
            }
            return false;
        }
    }

    private ProtosBufferedByteWriterCPrimeExecution() {}

    public static Plan planForEnteredContext() {
        ProtosLanguageContext context =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException(
                    "BufferedWriter C-prime execution requires an entered Protos Context");
        }
        return context.bufferedByteWriterCPrimePlanForRuntime();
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

                            BytecodeLocal runFirst =
                                    builder.createLocal("bufferedWriterRunFirst", null);
                            BytecodeLocal runFlush =
                                    builder.createLocal("bufferedWriterRunFlush", null);
                            BytecodeLocal prepared =
                                    builder.createLocal("bufferedWriterTargetCall", null);
                            BytecodeLocal child =
                                    builder.createLocal("bufferedWriterTargetChild", null);
                            BytecodeLocal resume =
                                    builder.createLocal("bufferedWriterTargetResume", null);
                            BytecodeLocal targetResult =
                                    builder.createLocal("bufferedWriterTargetResult", null);
                            BytecodeLocal invocation =
                                    builder.createLocal("bufferedWriterTargetInvocation", null);
                            BytecodeLocal lowerOutcome =
                                    builder.createLocal("bufferedWriterLowerOutcome", null);
                            BytecodeLocal resumed =
                                    builder.createLocal("bufferedWriterStepResumed", null);

                            /*
                             * A step whose previous step returned a wait does not begin the first effect again: it
                             * applies that wait's outcome to the phase that waited and continues from there.
                             */
                            builder.beginStoreLocal(resumed);
                            builder.beginIsIoStepResumed();
                            builder.emitLoadArgument(1);
                            builder.endIsIoStepResumed();
                            builder.endStoreLocal();

                            builder.beginStoreLocal(runFirst);
                            builder.beginConditional();
                            builder.emitLoadLocal(resumed);
                            builder.emitLoadConstant(false);
                            builder.beginBeginBufferedByteWriterFirstEffect();
                            builder.emitLoadArgument(1);
                            builder.endBeginBufferedByteWriterFirstEffect();
                            builder.endConditional();
                            builder.endStoreLocal();

                            builder.beginStoreLocal(runFlush);
                            builder.beginConditional();
                            builder.emitLoadLocal(resumed);
                            builder.beginApplyResumedBufferedByteWriterOutcome();
                            builder.emitLoadArgument(1);
                            builder.beginResumeIoStepWait();
                            builder.emitLoadArgument(1);
                            builder.endResumeIoStepWait();
                            builder.endApplyResumedBufferedByteWriterOutcome();
                            builder.emitLoadConstant(false);
                            builder.endConditional();
                            builder.endStoreLocal();

                            builder.beginWhile();
                            builder.beginIsBufferedByteWriterStepRequired();
                            builder.emitLoadLocal(runFirst);
                            builder.endIsBufferedByteWriterStepRequired();
                            builder.beginBlock();

                            builder.beginStoreLocal(runFirst);
                            builder.emitLoadConstant(false);
                            builder.endStoreLocal();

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

                            builder.beginStoreLocal(runFlush);
                            builder.beginApplyBufferedByteWriterOutcome(false);
                            builder.emitLoadArgument(1);
                            builder.emitLoadLocal(lowerOutcome);
                            builder.endApplyBufferedByteWriterOutcome();
                            builder.endStoreLocal();

                            builder.endBlock();
                            builder.endWhile();

                            // The follow-up flush, entered directly when its own wait resumed.
                            builder.beginWhile();
                            builder.beginIsBufferedByteWriterStepRequired();
                            builder.emitLoadLocal(runFlush);
                            builder.endIsBufferedByteWriterStepRequired();
                            builder.beginBlock();

                            builder.beginStoreLocal(runFlush);
                            builder.emitLoadConstant(false);
                            builder.endStoreLocal();

                            builder.beginTryCatch();

                            builder.beginBlock();
                            builder.beginStoreLocal(prepared);
                            builder.beginIoPrepareTargetCall(true);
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

                            builder.beginStoreLocal(runFlush);
                            builder.beginApplyBufferedByteWriterOutcome(true);
                            builder.emitLoadArgument(1);
                            builder.emitLoadLocal(lowerOutcome);
                            builder.endApplyBufferedByteWriterOutcome();
                            builder.endStoreLocal();

                            builder.endBlock();
                            builder.endWhile();

                            ProtosIoCPrimeTransferAccounting.markCompleted(
                                    builder, transferAccounting);
                            builder.beginReturn();
                            builder.emitLoadConstant(ProtosNullValue.INSTANCE);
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
            ProtosBufferedByteIo writer,
            Object target,
            byte[] pending,
            Object pendingPayload) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(writer, "writer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(pending, "pending");

        boolean writeFirst = pending.length > 0;
        Object[] firstArguments =
                writeFirst
                        ? new Object[] {Objects.requireNonNull(pendingPayload, "pendingPayload")}
                        : new Object[0];

        CallState state =
                new CallState(
                        operation,
                        writer,
                        target,
                        writeFirst,
                        pending.length,
                        firstArguments);

        ProtosBytecodeIoOperationExecution.installAndScheduleWithEntryState(
                operation,
                plan.target,
                operation.deferredCPrimeActivationForRuntime(),
                state,
                (current, ignored) ->
                        writer.unexpectedFlushCPrimeCompletionForRuntime(current),
                writer::flushCPrimeDriverFailedForRuntime);
    }
}
