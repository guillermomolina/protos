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

import com.oracle.truffle.api.bytecode.BytecodeLocal;

/**
 * PLAT042 structured-protocol lowering, I115 form.
 *
 * <p>It owns the structured-protocol root (while, each, ensure,
 * Error.handle, match/case, import, structured collection callbacks, Boolean
 * control and Object.call) entered by {@link ProtosBuiltinCallRootNode} with
 * a structured native's activation and state. Every callback is made through
 * the shared dispatcher as a {@code CallRequest} and its suspension composes
 * through this root's continuation. I111-B: it emits into auxiliary roots of
 * the single {@link ProtosBytecodeRootNode} interpreter; those roots are
 * never marked as semantic activations and carry no tag.
 */
final class ProtosStructuredDispatchLowerer {
    private ProtosStructuredDispatchLowerer() {}

    /**
     * Entry point for infrastructure (C-prime) roots, whose current activation
     * is always frame argument 0.
     */
    static void emitStructuredInvocationForRuntime(
            ProtosBytecodeRootNodeGen.Builder builder,
            ProtosBuiltinDeclaration declaration,
            BytecodeLocal result,
            BytecodeLocal structuredInvocation,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        emitStructuredInvocation(
                builder,
                declaration,
                activationBuilder -> activationBuilder.emitLoadArgument(0),
                result,
                structuredInvocation,
                childResult,
                resumeValue);
    }

    private static void emitStructuredInvocation(
            ProtosBytecodeRootNodeGen.Builder builder,
            ProtosBuiltinDeclaration declaration,
            java.util.function.Consumer<ProtosBytecodeRootNodeGen.Builder> emitActivation,
            BytecodeLocal result,
            BytecodeLocal structuredInvocation,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        CanonicalToBytecodeLowerer.requireDefaultScratch(
                result,
                structuredInvocation,
                childResult,
                resumeValue);

        switch (declaration) {
            case STANDARD_MAP_PROTOCOL_STANDARD_MATCH -> {
                BytecodeLocal structuredMapMatch =
                        builder.createLocal("structuredMapMatchCall", null);
                BytecodeLocal structuredMapMatchChild =
                        builder.createLocal("structuredMapMatchChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredMapMatch();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredMapMatch();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredMapMatch);
                builder.beginPrepareStructuredMapMatch();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredMapMatch();
                builder.endStoreLocal();

                /*
                 * Phase 1: resolve and freeze every required subject association.
                 * No nested value matcher is executed before this loop completes.
                 */
                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredHasNext();

                builder.beginBlock();

                /* Hash callback under the subject comparison scope. */
                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.HASH,
                        structuredMapMatch,
                        structuredMapMatchChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.HASH);
                builder.emitLoadLocal(structuredMapMatch);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                /* Same-hash candidates are tested in subject insertion order. */
                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredHasNext();

                builder.beginBlock();

                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.EQUALITY,
                        structuredMapMatch,
                        structuredMapMatchChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapMatch);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.endBlock();
                builder.endWhile();

                builder.beginStructuredAdvance(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredAdvance();

                builder.endBlock();
                builder.endWhile();

                /*
                 * Phase 2: only after all associations are fixed do value matchers run.
                 */
                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredHasNext();

                builder.beginBlock();

                /*
                 * The matcher is invoked with the structured caller explicitly: this
                 * root may run in a continuation or resumer frame, which is never a
                 * substitute for the protocol's caller.
                 */
                builder.beginStoreLocal(structuredMapMatchChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredMapMatchChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredMapMatch);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.endBlock();
                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredMapMatch);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_OBJECT_PROTOCOL_STANDARD_CASE_OF -> {
                BytecodeLocal structuredCaseOf =
                        builder.createLocal("structuredCaseOfCall", null);
                BytecodeLocal structuredCaseOfMatcher =
                        builder.createLocal("structuredCaseOfMatcherCall", null);
                BytecodeLocal structuredCaseOfAction =
                        builder.createLocal("structuredCaseOfActionCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredCaseOf();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredCaseOf();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredCaseOf);
                builder.beginPrepareStructuredCaseOf();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredCaseOf();
                builder.endStoreLocal();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredCaseOf);
                builder.endStructuredHasNext();

                builder.beginBlock();

                /*
                 * The matcher is invoked with the structured caller explicitly: this
                 * root may run in a continuation or resumer frame, which is never a
                 * substitute for the protocol's caller.
                 */
                builder.beginStoreLocal(structuredCaseOfMatcher);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredCaseOf);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredCaseOfMatcher,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredCaseOf);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.endBlock();
                builder.endWhile();

                builder.beginStoreLocal(structuredCaseOfAction);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.SECONDARY_CHILD);
                builder.emitLoadLocal(structuredCaseOf);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        result,
                        structuredCaseOfAction,
                        childResult,
                        resumeValue);

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_ARRAY_PROTOCOL_STANDARD_MATCH,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_TRUE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_FALSE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_TRUE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_FALSE -> {
                BytecodeLocal structuredArrayMatch =
                        builder.createLocal("structuredArrayMatchCall", null);
                BytecodeLocal structuredArrayMatchChild =
                        builder.createLocal("structuredArrayMatchChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredChildOutcomeSequence();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredChildOutcomeSequence();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredArrayMatch);
                builder.beginPrepareStructuredChildOutcomeSequence();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredChildOutcomeSequence();
                builder.endStoreLocal();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredArrayMatch);
                builder.endStructuredHasNext();

                builder.beginBlock();

                /*
                 * The matcher is invoked with the structured caller explicitly: this
                 * root may run in a continuation or resumer frame, which is never a
                 * substitute for the protocol's caller.
                 */
                builder.beginStoreLocal(structuredArrayMatchChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredArrayMatch);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredArrayMatchChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredArrayMatch);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.endBlock();
                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredArrayMatch);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_OBJECT_PROTOCOL_STANDARD_CALL -> {
                BytecodeLocal structuredObjectCall =
                        builder.createLocal("structuredObjectCall", null);
                BytecodeLocal structuredObjectCallChild =
                        builder.createLocal("structuredObjectCallChild", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredObjectCall();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredObjectCall();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredObjectCall);
                builder.beginPrepareStructuredObjectCall();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredObjectCall();
                builder.endStoreLocal();

                builder.beginStoreLocal(structuredObjectCallChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredObjectCall);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredObjectCallChild,
                        childResult,
                        resumeValue);

                builder.beginStoreLocal(result);
                builder.beginStructuredFinishWithChildResult();
                builder.emitLoadLocal(structuredObjectCall);
                builder.emitLoadLocal(childResult);
                builder.endStructuredFinishWithChildResult();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case IMPORT_BRIDGE_EXECUTE -> {
                BytecodeLocal structuredImportCall =
                        builder.createLocal("structuredImportCall", null);
                BytecodeLocal structuredImportCallChild =
                        builder.createLocal("structuredImportCallChild", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredImportCall();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredImportCall();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredImportCall);
                builder.beginPrepareStructuredImportCall();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredImportCall();
                builder.endStoreLocal();

                builder.beginStoreLocal(structuredImportCallChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredImportCall);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitModuleInitialization(
                        builder,
                        childResult,
                        structuredImportCallChild,
                        childResult,
                        resumeValue);

                builder.beginStoreLocal(result);
                builder.beginStructuredFinishWithChildResult();
                builder.emitLoadLocal(structuredImportCall);
                builder.emitLoadLocal(childResult);
                builder.endStructuredFinishWithChildResult();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_OBJECT_PROTOCOL_STANDARD_ENSURE -> {
                BytecodeLocal structuredEnsure =
                        builder.createLocal("structuredEnsureCall", null);
                BytecodeLocal structuredEnsureCancellationWasUnwinding =
                        builder.createLocal("structuredEnsureCancellationWasUnwinding", null);
                // Retained in the continuation when cleanup yields.
                BytecodeLocal structuredEnsureCleanupCompletedNormally =
                        builder.createLocal("structuredEnsureCleanupCompletedNormally", null);
                BytecodeLocal structuredChild =
                        builder.createLocal("structuredEnsureChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredEnsure();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredEnsure();

                builder.beginBlock();
                builder.beginBlock();

                /* Validation precedes the protected semantic extent. */
                builder.beginStoreLocal(structuredEnsure);
                builder.beginPrepareStructuredEnsure();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredEnsure();
                builder.endStoreLocal();

                builder.beginTryFinally(
                        () -> {
                            /*
                             * Snapshot cancellation ownership before cleanup runs.
                             * A cancellation initiated by cleanup is itself the later
                             * transfer and must supersede the body's pending
                             * error/return/normal outcome. Only cancellation that was
                             * already UNWINDING on entry to cleanup may be superseded
                             * by a still-later cleanup transfer.
                             */
                            builder.beginStoreLocal(
                                    structuredEnsureCancellationWasUnwinding);
                            builder.beginBeginEnsureCleanup();
                            emitActivation.accept(builder);
                            builder.endBeginEnsureCleanup();
                            builder.endStoreLocal();

                            /*
                             * D121: a cleanup run by that cancellation was published as
                             * its Task's termination-cleanup extent; it is left here,
                             * normally or by a later transfer.
                             */
                            builder.beginTryFinally(
                                    () -> {
                                        builder.beginExitCancellationCleanupExtent();
                                        emitActivation.accept(builder);
                                        builder.emitLoadLocal(
                                                structuredEnsureCancellationWasUnwinding);
                                        builder.endExitCancellationCleanupExtent();
                                    });

                            /*
                             * PLAT070: a later transfer escaping cleanup supersedes a
                             * cancellation that was already unwinding. Selected
                             * internal transfers unwind directly and never enter a
                             * guest TryCatch, so escape is detected by a nested
                             * TryFinally and a normal-completion marker instead: the
                             * marker becomes true only after the cleanup Closure
                             * invocation completes normally (including a transfer it
                             * handled itself), so any escaping Error, non-local
                             * return or cancellation leaves it false. The original
                             * pending transfer is rethrown by the outer TryFinally
                             * after this generator returns.
                             */
                            builder.beginBlock();
                            builder.beginStoreLocal(structuredEnsureCleanupCompletedNormally);
                            builder.emitLoadConstant(false);
                            builder.endStoreLocal();

                            builder.beginTryFinally(
                                    () -> {
                                        builder.beginSupersedeCancellationUnwindIfActive();
                                        emitActivation.accept(builder);
                                        builder.emitLoadLocal(
                                                structuredEnsureCancellationWasUnwinding);
                                        builder.emitLoadLocal(
                                                structuredEnsureCleanupCompletedNormally);
                                        builder.endSupersedeCancellationUnwindIfActive();
                                    });

                            builder.beginBlock();
                            builder.beginStoreLocal(structuredChild);
                            builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.SECONDARY_CHILD);
                            builder.emitLoadLocal(structuredEnsure);
                            builder.endStructuredPrepareChildCall();
                            builder.endStoreLocal();
                            emitCallRequest(
                                    builder,
                                    childResult,
                                    structuredChild,
                                    childResult,
                                    resumeValue);
                            builder.beginStoreLocal(structuredEnsureCleanupCompletedNormally);
                            builder.emitLoadConstant(true);
                            builder.endStoreLocal();
                            builder.endBlock();

                            builder.endTryFinally();
                            builder.endBlock();
                            builder.endTryFinally();
                        });
                builder.beginBlock();
                builder.beginStoreLocal(structuredChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredEnsure);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        result,
                        structuredChild,
                        childResult,
                        resumeValue);
                builder.endBlock();
                builder.endTryFinally();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_ERROR_PROTOCOL_HANDLE -> {
                BytecodeLocal structuredHandler =
                        builder.createLocal("structuredErrorHandlerCall", null);
                BytecodeLocal structuredHandlerChild =
                        builder.createLocal("structuredErrorHandlerChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredErrorHandler();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredErrorHandler();

                builder.beginBlock();
                builder.beginBlock();

                /*
                 * Receiver/arity/body/handler validation happens before frame
                 * installation. The returned descriptor owns exactly one Task/direct
                 * dynamic handler token for the protected extent.
                 */
                builder.beginStoreLocal(structuredHandler);
                builder.beginPrepareStructuredErrorHandler();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredErrorHandler();
                builder.endStoreLocal();

                builder.beginTryFinally(
                        () -> {
                            builder.beginStructuredAdvance(ProtosStructuredPhase.STEP);
                            builder.emitLoadLocal(structuredHandler);
                            builder.endStructuredAdvance();
                        });
                builder.beginBlock();

                /*
                 * Bytecode DSL TryCatch is a void operation. Each branch writes the
                 * semantic Error.handle result directly into the shared result local;
                 * the TryCatch itself must not be used as a value-producing child.
                 */
                builder.beginTryCatch();

                builder.beginBlock();
                builder.beginStoreLocal(structuredHandlerChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredHandler);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        result,
                        structuredHandlerChild,
                        childResult,
                        resumeValue);
                builder.endBlock();

                builder.beginBlock();
                builder.beginStoreLocal(structuredHandlerChild);
                builder.beginPrepareSelectedStructuredErrorHandlerCall();
                builder.emitLoadLocal(structuredHandler);
                builder.emitLoadException();
                builder.endPrepareSelectedStructuredErrorHandlerCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        result,
                        structuredHandlerChild,
                        childResult,
                        resumeValue);
                builder.endBlock();

                builder.endTryCatch();

                builder.endBlock();
                builder.endTryFinally();

                builder.endBlock();
                builder.endBlock();
            }
            case BOOLEAN_AND,
                    BOOLEAN_OR,
                    BOOLEAN_IF_TRUE,
                    BOOLEAN_IF_FALSE,
                    BOOLEAN_IF_TRUE_IF_FALSE -> {
                BytecodeLocal structuredBoolean =
                        builder.createLocal("structuredBooleanCall", null);
                BytecodeLocal structuredBooleanChild =
                        builder.createLocal("structuredBooleanChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredBoolean();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredBoolean();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredBoolean);
                builder.beginPrepareStructuredBoolean();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredBoolean();
                builder.endStoreLocal();

                builder.beginIfThenElse();
                builder.beginStructuredHasNext(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredBoolean);
                builder.endStructuredHasNext();

                builder.beginBlock();
                builder.beginStoreLocal(structuredBooleanChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredBoolean);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        childResult,
                        structuredBooleanChild,
                        childResult,
                        resumeValue);
                builder.beginStoreLocal(result);
                builder.beginStructuredFinishWithChildResult();
                builder.emitLoadLocal(structuredBoolean);
                builder.emitLoadLocal(childResult);
                builder.endStructuredFinishWithChildResult();
                builder.endStoreLocal();
                builder.endBlock();

                builder.beginBlock();
                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredBoolean);
                builder.endStructuredFinish();
                builder.endStoreLocal();
                builder.endBlock();

                builder.endIfThenElse();
                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_ARRAY_PROTOCOL_STANDARD_EACH,
                    STANDARD_BYTES_PROTOCOL_STANDARD_EACH,
                    STANDARD_STRING_PROTOCOL_STANDARD_EACH,
                    VECTOR_EACH,
                    MATRIX_EACH,
                    STANDARD_ENVIRONMENT_PROTOCOL_STANDARD_EACH,
                    STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH,
                    STANDARD_MAP_PROTOCOL_STANDARD_EACH -> {
                BytecodeLocal structuredLocalEach =
                        builder.createLocal("structuredLocalEachCall", null);
                BytecodeLocal structuredLocalEachChild =
                        builder.createLocal("structuredLocalEachChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredLocalEach(declaration);
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredLocalEach();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredLocalEach);
                builder.beginPrepareStructuredLocalEach(declaration);
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredLocalEach();
                builder.endStoreLocal();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredLocalEach);
                builder.endStructuredHasNext();

                builder.beginBlock();
                builder.beginStoreLocal(structuredLocalEachChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredLocalEach);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        childResult,
                        structuredLocalEachChild,
                        childResult,
                        resumeValue);
                builder.beginStructuredAdvance(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredLocalEach);
                builder.endStructuredAdvance();
                builder.endBlock();

                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredLocalEach);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case FOREIGN_PROJECTED_OPERATIONS_EACH -> {
                BytecodeLocal structuredForeignEach =
                        builder.createLocal("structuredForeignEachCall", null);
                BytecodeLocal structuredForeignEachChild =
                        builder.createLocal("structuredForeignEachChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredForeignEach();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredForeignEach();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredForeignEach);
                builder.beginPrepareStructuredForeignEach();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredForeignEach();
                builder.endStoreLocal();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredForeignEach);
                builder.endStructuredHasNext();

                builder.beginBlock();
                builder.beginStoreLocal(structuredForeignEachChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredForeignEach);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();
                emitCallRequest(
                        builder,
                        childResult,
                        structuredForeignEachChild,
                        childResult,
                        resumeValue);
                builder.beginStructuredAdvance(ProtosStructuredPhase.STEP);
                builder.emitLoadLocal(structuredForeignEach);
                builder.endStructuredAdvance();
                builder.endBlock();

                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredForeignEach);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT -> {
                BytecodeLocal structuredIdentityMapAtIfAbsent =
                        builder.createLocal("structuredIdentityMapAtIfAbsentCall", null);
                BytecodeLocal structuredIdentityMapAtIfAbsentChild =
                        builder.createLocal("structuredIdentityMapAtIfAbsentChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredIdentityMapAtIfAbsent();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredIdentityMapAtIfAbsent();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredIdentityMapAtIfAbsent);
                builder.beginPrepareStructuredIdentityMapAtIfAbsent();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredIdentityMapAtIfAbsent();
                builder.endStoreLocal();

                builder.beginIfThenElse();

                builder.beginStructuredHasNext(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredIdentityMapAtIfAbsent);
                builder.endStructuredHasNext();

                builder.beginBlock();

                builder.beginStoreLocal(structuredIdentityMapAtIfAbsentChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredIdentityMapAtIfAbsent);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredIdentityMapAtIfAbsentChild,
                        childResult,
                        resumeValue);

                builder.beginStoreLocal(result);
                builder.beginStructuredFinishWithChildResult();
                builder.emitLoadLocal(structuredIdentityMapAtIfAbsent);
                builder.emitLoadLocal(childResult);
                builder.endStructuredFinishWithChildResult();
                builder.endStoreLocal();

                builder.endBlock();

                builder.beginBlock();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredIdentityMapAtIfAbsent);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();

                builder.endIfThenElse();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_MAP_PROTOCOL_STANDARD_AT,
                    STANDARD_MAP_PROTOCOL_STANDARD_CONTAINS_KEY,
                    STANDARD_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT -> {
                BytecodeLocal structuredMapReadLookup =
                        builder.createLocal("structuredMapReadLookupCall", null);
                BytecodeLocal structuredMapReadLookupChild =
                        builder.createLocal("structuredMapReadLookupChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredMapReadLookup();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredMapReadLookup();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredMapReadLookup);
                builder.beginPrepareStructuredMapReadLookup();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredMapReadLookup();
                builder.endStoreLocal();

                /* Hash callback: comparison scope spans suspension but not result validation. */
                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.HASH,
                        structuredMapReadLookup,
                        structuredMapReadLookupChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.HASH);
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                /* Candidate equality callbacks repeat in insertion order over the hash-filtered snapshot. */
                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.endStructuredHasNext();

                builder.beginBlock();
                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.EQUALITY,
                        structuredMapReadLookup,
                        structuredMapReadLookupChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();
                builder.endBlock();

                builder.endWhile();

                builder.beginIfThenElse();

                builder.beginStructuredHasNext(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.endStructuredHasNext();

                builder.beginBlock();

                builder.beginStoreLocal(structuredMapReadLookupChild);
                builder.beginStructuredPrepareChildCall(ProtosStructuredPhase.CHILD);
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.endStructuredPrepareChildCall();
                builder.endStoreLocal();

                emitCallRequest(
                        builder,
                        childResult,
                        structuredMapReadLookupChild,
                        childResult,
                        resumeValue);

                builder.beginStoreLocal(result);
                builder.beginStructuredFinishWithChildResult();
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.emitLoadLocal(childResult);
                builder.endStructuredFinishWithChildResult();
                builder.endStoreLocal();

                builder.endBlock();

                builder.beginBlock();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredMapReadLookup);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();

                builder.endIfThenElse();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_MAP_PROTOCOL_STANDARD_AT_PUT -> {
                BytecodeLocal structuredMapAtPut =
                        builder.createLocal("structuredMapAtPutCall", null);
                BytecodeLocal structuredMapAtPutChild =
                        builder.createLocal("structuredMapAtPutChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredMapAtPut();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredMapAtPut();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredMapAtPut);
                builder.beginPrepareStructuredMapAtPut();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredMapAtPut();
                builder.endStoreLocal();

                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.HASH,
                        structuredMapAtPut,
                        structuredMapAtPutChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.HASH);
                builder.emitLoadLocal(structuredMapAtPut);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapAtPut);
                builder.endStructuredHasNext();

                builder.beginBlock();
                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.EQUALITY,
                        structuredMapAtPut,
                        structuredMapAtPutChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapAtPut);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();
                builder.endBlock();

                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredMapAtPut);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            case STANDARD_MAP_PROTOCOL_STANDARD_REMOVE -> {
                BytecodeLocal structuredMapRemove =
                        builder.createLocal("structuredMapRemoveCall", null);
                BytecodeLocal structuredMapRemoveChild =
                        builder.createLocal("structuredMapRemoveChildCall", null);

                builder.beginIfThenElse();
                builder.beginIsStructuredMapRemove();
                builder.emitLoadLocal(structuredInvocation);
                builder.endIsStructuredMapRemove();

                builder.beginBlock();
                builder.beginBlock();

                builder.beginStoreLocal(structuredMapRemove);
                builder.beginPrepareStructuredMapRemove();
                builder.emitLoadLocal(structuredInvocation);
                builder.endPrepareStructuredMapRemove();
                builder.endStoreLocal();

                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.HASH,
                        structuredMapRemove,
                        structuredMapRemoveChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.HASH);
                builder.emitLoadLocal(structuredMapRemove);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();

                builder.beginWhile();
                builder.beginStructuredHasNext(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapRemove);
                builder.endStructuredHasNext();

                builder.beginBlock();
                emitMapKeyComparison(
                        builder,
                        ProtosStructuredPhase.EQUALITY,
                        structuredMapRemove,
                        structuredMapRemoveChild,
                        childResult,
                        resumeValue);

                builder.beginStructuredAcceptChildOutcome(ProtosStructuredPhase.EQUALITY);
                builder.emitLoadLocal(structuredMapRemove);
                builder.emitLoadLocal(childResult);
                builder.endStructuredAcceptChildOutcome();
                builder.endBlock();

                builder.endWhile();

                builder.beginStoreLocal(result);
                builder.beginStructuredFinish();
                builder.emitLoadLocal(structuredMapRemove);
                builder.endStructuredFinish();
                builder.endStoreLocal();

                builder.endBlock();
                builder.endBlock();
            }
            default -> throw new IllegalArgumentException(
                    "Not a structured declaration: " + declaration);
        }

        builder.beginBlock();
        builder.beginStoreLocal(result);
        builder.beginRejectUnstructuredInvocation();
        builder.emitLoadLocal(structuredInvocation);
        builder.endRejectUnstructuredInvocation();
        builder.endStoreLocal();
        builder.endBlock();
        builder.endIfThenElse();
    }

    /**
     * I115: one call a structured protocol makes through the shared
     * dispatcher ({@code CallRequest}), composing its pending result through
     * this root's continuation: {@code IsContinuation -> Yield ->
     * ResumeDispatchedContinuation}. The callee frames, never this root,
     * own their ReturnHomes.
     */
    /**
     * One key comparison of a prepared Map protocol, of the builder-fixed
     * {@code HASH} or {@code EQUALITY} phase, under the protocol's comparison
     * scope. {@code StructuredTryStandardKeyOperation} first attempts the
     * admitted standard hash or equality, which stores its exact result in
     * {@code callbackResult}; only when it declines is the ordinary send
     * prepared into {@code request} and dispatched by {@code invocation},
     * which composes any continuation and leaves its result in
     * {@code callbackResult}. {@code admitted} emits what the admitted branch
     * must still do so that it leaves the same scratch state as
     * {@code invocation}. The caller emits the acceptance afterwards, so the
     * comparison scope is left before the result is validated.
     */
    static void emitMapKeyComparison(
            ProtosBytecodeRootNodeGen.Builder builder,
            ProtosStructuredPhase phase,
            BytecodeLocal prepared,
            BytecodeLocal request,
            BytecodeLocal callbackResult,
            Runnable admitted,
            Runnable invocation) {
        builder.beginStructuredAdvance(ProtosStructuredPhase.ENTER_COMPARISON);
        builder.emitLoadLocal(prepared);
        builder.endStructuredAdvance();

        builder.beginTryFinally(
                () -> {
                    builder.beginStructuredAdvance(ProtosStructuredPhase.LEAVE_COMPARISON);
                    builder.emitLoadLocal(prepared);
                    builder.endStructuredAdvance();
                });
        builder.beginIfThenElse();

        builder.beginStructuredTryStandardKeyOperation(phase, callbackResult);
        builder.beginStructuredComparisonKey();
        builder.emitLoadLocal(prepared);
        builder.endStructuredComparisonKey();
        if (phase == ProtosStructuredPhase.EQUALITY) {
            builder.beginStructuredComparisonCandidate();
            builder.emitLoadLocal(prepared);
            builder.endStructuredComparisonCandidate();
        } else {
            builder.emitLoadNull();
        }
        builder.beginStructuredComparisonCaller();
        builder.emitLoadLocal(prepared);
        builder.endStructuredComparisonCaller();
        builder.endStructuredTryStandardKeyOperation();

        // Admitted: the standard result is already stored.
        builder.beginBlock();
        admitted.run();
        builder.endBlock();

        // Declined: the ordinary caller-aware send.
        builder.beginBlock();
        builder.beginStoreLocal(request);
        builder.beginStructuredPrepareChildCall(phase);
        builder.emitLoadLocal(prepared);
        builder.endStructuredPrepareChildCall();
        builder.endStoreLocal();
        invocation.run();
        builder.endBlock();

        builder.endIfThenElse();
        builder.endTryFinally();
    }

    /** {@link #emitMapKeyComparison} dispatched through {@link #emitCallRequest}. */
    static void emitMapKeyComparison(
            ProtosBytecodeRootNodeGen.Builder builder,
            ProtosStructuredPhase phase,
            BytecodeLocal prepared,
            BytecodeLocal request,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        emitMapKeyComparison(
                builder,
                phase,
                prepared,
                request,
                childResult,
                () -> {},
                () -> emitCallRequest(builder, childResult, request, childResult, resumeValue));
    }

    static void emitCallRequest(
            ProtosBytecodeRootNodeGen.Builder builder,
            BytecodeLocal result,
            BytecodeLocal request,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        builder.beginStoreLocal(childResult);
        builder.beginCallRequest(false);
        builder.emitLoadLocal(request);
        builder.endCallRequest();
        builder.endStoreLocal();
        emitContinuationLoop(builder, result, childResult, resumeValue);
    }

    /**
     * The module body of a structured standard import, composed the same way.
     * Every segment, the resumed ones included, belongs to the initialization:
     * leaving the composition without completing it, by a guest Error or a
     * control transfer, fails the module record. A suspension is not an exit.
     */
    static void emitModuleInitialization(
            ProtosBytecodeRootNodeGen.Builder builder,
            BytecodeLocal result,
            BytecodeLocal module,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        BytecodeLocal completed = builder.createLocal();
        builder.beginStoreLocal(completed);
        builder.emitLoadConstant(false);
        builder.endStoreLocal();
        builder.beginTryFinally(
                () -> {
                    builder.beginFailModuleInitializationUnlessCompleted();
                    builder.emitLoadLocal(module);
                    builder.emitLoadLocal(completed);
                    builder.endFailModuleInitializationUnlessCompleted();
                });
        builder.beginBlock();
        builder.beginStoreLocal(childResult);
        builder.beginRunModuleInitialization();
        builder.emitLoadLocal(module);
        builder.endRunModuleInitialization();
        builder.endStoreLocal();
        emitContinuationLoop(builder, result, childResult, resumeValue);
        builder.beginStoreLocal(completed);
        builder.emitLoadConstant(true);
        builder.endStoreLocal();
        builder.endBlock();
        builder.endTryFinally();
    }

    private static void emitContinuationLoop(
            ProtosBytecodeRootNodeGen.Builder builder,
            BytecodeLocal result,
            BytecodeLocal childResult,
            BytecodeLocal resumeValue) {
        builder.beginWhile();
        builder.beginIsContinuation();
        builder.emitLoadLocal(childResult);
        builder.endIsContinuation();
        builder.beginBlock();
        builder.beginStoreLocal(resumeValue);
        builder.beginSuspendSourceFrame();
        builder.emitLoadLocal(childResult);
        builder.endSuspendSourceFrame();
        builder.endStoreLocal();
        builder.beginStoreLocal(childResult);
        builder.beginResumeDispatchedContinuation();
        builder.emitLoadLocal(childResult);
        builder.emitLoadLocal(resumeValue);
        builder.endResumeDispatchedContinuation();
        builder.endStoreLocal();
        builder.endBlock();
        builder.endWhile();

        builder.beginStoreLocal(result);
        builder.beginMaterializePrimitiveNumericCarrier(true);
        builder.emitLoadLocal(childResult);
        builder.endMaterializePrimitiveNumericCarrier();
        builder.endStoreLocal();
    }
}
