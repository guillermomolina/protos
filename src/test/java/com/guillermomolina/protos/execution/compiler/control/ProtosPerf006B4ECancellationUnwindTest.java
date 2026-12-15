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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006B4ECancellationUnwindTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void cancellationInjectedIntoSuspendedCPrimeRunsEnsureBeforeTerminalization()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            AtomicInteger bodyPrefix = new AtomicInteger();
            AtomicReference<com.guillermomolina.protos.runtime.control.ProtosReturnHome> ownedHome =
                    new AtomicReference<>();
            AtomicInteger bodyAfter = new AtomicInteger();
            AtomicInteger cleanups = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot(
                    "bodyProbe",
                    nativeClosure(
                            (activation, supplied) -> {
                                bodyPrefix.incrementAndGet();
                                ownedHome.set(((ProtosClosureValue) supplied.get(0))
                                        .returnHome().orElseThrow());
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "bodyAfterProbe",
                    nativeClosure(
                            (activation, supplied) -> {
                                bodyAfter.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "cleanup",
                    nativeClosure(
                            (activation, supplied) -> {
                                cleanups.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { bodyProbe(() => ^0)\nbodyWait.value()\nbodyAfterProbe() }",
                            "perf006-b4e-cancel-body.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "entryB: () => { body.ensure(cleanup) }\nentryA: () => { entryB() }\nentryA()",
                                    "perf006-b4e-cancel-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertTrue(ownedHome.get().isActive());
            assertSame(execution.task(), ownedHome.get().ownerTaskForRuntime());
            assertEquals(1, bodyPrefix.get());
            assertEquals(0, bodyAfter.get());
            assertEquals(0, cleanups.get());

            assertTrue(execution.future().cancelRequest());
            assertEquals(ProtosTask.State.RUNNABLE, execution.task().state());
            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertFalse(ownedHome.get().isActive());
            org.junit.jupiter.api.Assertions.assertNull(ownedHome.get().ownerTaskForRuntime());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertEquals(ProtosTask.CancellationPhase.TERMINAL, execution.task().cancellationPhase());
            assertEquals(1, bodyPrefix.get());
            assertEquals(0, bodyAfter.get());
            assertEquals(1, cleanups.get());
            assertEquals(ProtosFutureValue.State.PENDING, bodyWait.state());

            assertTrue(bodyWait.resolve(ProtosNullValue.INSTANCE, module));
            assertFalse(
                    domain.dispatchOne(),
                    "cancelled Future.value waiter must remain detached after unwind");
        }

        System.out.println("PERF006_B4E_CANCELLATION_INJECTED_INTO_CPRIME=PASS");
        System.out.println("PERF006_B4E_ENSURE_ON_CANCELLATION=PASS");
        System.out.println("PERF006_B4E_COMPLETED_PREFIX_REPLAY=NO");
        System.out.println("PERF006_B4E_TERMINAL_AFTER_CLEANUP=PASS");
    }

    @Test
    void cancellationCleanupMaySuspendWithoutRedeliveryOrReplay()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosFutureValue cleanupWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            AtomicInteger cleanupPrefix = new AtomicInteger();
            AtomicInteger cleanupAfter = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("cleanupWait", cleanupWait);
            module.context().createLocalSlot(
                    "cleanupProbe",
                    nativeClosure(
                            (activation, supplied) -> {
                                cleanupPrefix.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "cleanupAfterProbe",
                    nativeClosure(
                            (activation, supplied) -> {
                                cleanupAfter.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "perf006-b4e-cleanup-suspend-body.protos"));
            module.context().createLocalSlot(
                    "cleanup",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { cleanupProbe()\ncleanupWait.value()\ncleanupAfterProbe() }",
                            "perf006-b4e-cleanup-suspend-cleanup.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "body.ensure(cleanup)",
                                    "perf006-b4e-cleanup-suspend-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());

            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertEquals(ProtosTask.CancellationPhase.UNWINDING, execution.task().cancellationPhase());
            assertEquals(ProtosFutureValue.State.PENDING, execution.future().state());
            assertEquals(1, cleanupPrefix.get());
            assertEquals(0, cleanupAfter.get());
            assertEquals(0, domain.runnableCount());

            assertTrue(
                    execution.future().cancelRequest(),
                    "repeated Future.cancel remains an idempotent request while pending");
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertEquals(ProtosTask.CancellationPhase.UNWINDING, execution.task().cancellationPhase());
            assertEquals(0, domain.runnableCount());
            assertEquals(1, cleanupPrefix.get());

            assertTrue(cleanupWait.resolve(ProtosNullValue.INSTANCE, module));
            assertEquals(ProtosTask.State.RUNNABLE, execution.task().state());
            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertEquals(1, cleanupPrefix.get());
            assertEquals(1, cleanupAfter.get());
        }

        System.out.println("PERF006_B4E_CLEANUP_SUSPENSION=PASS");
        System.out.println("PERF006_B4E_SAME_REQUEST_REDELIVERY=NO");
        System.out.println("PERF006_B4E_CLEANUP_PREFIX_REPLAY=NO");
    }

    /**
     * I115: a cancellation cleanup suspends, resumes with its original caller
     * off-stack, and calls a source helper twice (first entry and a re-entered
     * dispatch site). The first helper call suspends again (a nested
     * continuation) and its nested Closure observes the current activation and
     * Task after resumption. Caller provenance comes from the suspension seal.
     */
    @Test
    void resumedCancellationCleanupCallsSourceClosuresWithSealedCallers()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosFutureValue cleanupWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosFutureValue helperWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            List<ProtosTask.CancellationPhase> phases = new ArrayList<>();
            AtomicInteger cleanupPrefix = new AtomicInteger();
            AtomicInteger helperAfter = new AtomicInteger();
            AtomicInteger cleanupAfter = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("cleanupWait", cleanupWait);
            module.context().createLocalSlot("helperWait", helperWait);
            module.context().createLocalSlot("phase", phaseProbe(phases));
            module.context().createLocalSlot(
                    "cleanupProbe",
                    nativeClosure((activation, supplied) -> {
                        cleanupPrefix.incrementAndGet();
                        return ProtosNullValue.INSTANCE;
                    }));
            module.context().createLocalSlot(
                    "helperAfterProbe",
                    nativeClosure((activation, supplied) -> {
                        helperAfter.incrementAndGet();
                        return ProtosNullValue.INSTANCE;
                    }));
            module.context().createLocalSlot(
                    "cleanupAfterProbe",
                    nativeClosure((activation, supplied) -> {
                        cleanupAfter.incrementAndGet();
                        return ProtosNullValue.INSTANCE;
                    }));
            module.context().createLocalSlot(
                    "helper",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { helperWait.value()\ninner: () => { phase() }\ninner()\nhelperAfterProbe() }",
                            "i115-b4e-sealed-helper.protos"));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "i115-b4e-sealed-body.protos"));
            module.context().createLocalSlot(
                    "cleanup",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { cleanupProbe()\ncleanupWait.value()\n"
                                    + "helper()\nhelper()\ncleanupAfterProbe() }",
                            "i115-b4e-sealed-cleanup.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "body.ensure(cleanup)",
                                    "i115-b4e-sealed-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());

            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertEquals(ProtosTask.CancellationPhase.UNWINDING, execution.task().cancellationPhase());
            assertEquals(1, cleanupPrefix.get());

            // Resume the cleanup; its first helper call suspends again.
            assertTrue(cleanupWait.resolve(ProtosNullValue.INSTANCE, module));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertEquals(ProtosTask.CancellationPhase.UNWINDING, execution.task().cancellationPhase());
            assertEquals(ProtosFutureValue.State.PENDING, execution.future().state());
            assertEquals(0, helperAfter.get());

            // Cancellation requested again during the cleanup is not redelivered.
            assertTrue(execution.future().cancelRequest());
            assertEquals(0, domain.runnableCount());

            assertTrue(helperWait.resolve(ProtosNullValue.INSTANCE, module));
            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertEquals(1, cleanupPrefix.get(), "the cleanup prefix is not replayed");
            assertEquals(2, helperAfter.get(), "each helper call completes exactly once");
            assertEquals(1, cleanupAfter.get(), "the cleanup completes exactly once");
            assertEquals(
                    List.of(ProtosTask.CancellationPhase.UNWINDING,
                            ProtosTask.CancellationPhase.UNWINDING),
                    phases);
        }

        System.out.println("I115_B4E_RESUMED_CLEANUP_SEALED_CALLER=PASS");
        System.out.println("I115_B4E_RESUMED_STACK_RECOVERY=NO");
    }

    @Test
    void cleanupErrorSupersedesCancellationBeforeOuterHandlerRuns()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosObjectValue replacement = ProtosCoreErrors.newError(module);
            ProtosObjectValue recovery = new ProtosObjectValue(ProtosObjectValue.rootObject());
            AtomicInteger handlerCalls = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("replacement", replacement);
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "perf006-b4e-supersede-body.protos"));
            module.context().createLocalSlot(
                    "cleanup",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => replacement.signal()",
                            "perf006-b4e-supersede-cleanup.protos"));
            module.context().createLocalSlot(
                    "guarded",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => body.ensure(cleanup)",
                            "perf006-b4e-supersede-protected.protos"));
            module.context().createLocalSlot(
                    "handler",
                    nativeClosure(
                            (activation, supplied) -> {
                                handlerCalls.incrementAndGet();
                                assertSame(replacement, supplied.get(0));
                                ProtosTask task = activation.task().orElseThrow();
                                assertEquals(
                                        ProtosTask.CancellationPhase.SUPERSEDED,
                                        task.cancellationPhase(),
                                        "cleanup transfer must supersede cancellation before outer handling");
                                return recovery;
                            }));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "Error.handle(guarded, handler)",
                                    "perf006-b4e-supersede-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());

            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.COMPLETED, execution.task().state());
            assertEquals(ProtosFutureValue.State.RESOLVED, execution.future().state());
            assertSame(recovery, execution.task().result().orElseThrow());
            assertSame(recovery, execution.future().resolvedValue().orElseThrow());
            assertEquals(1, handlerCalls.get());
        }

        System.out.println("PERF006_B4E_LATER_CLEANUP_ERROR_SUPERSEDES=PASS");
        System.out.println("PERF006_B4E_SUPERSESSION_BEFORE_OUTER_HANDLER=PASS");
    }

    @Test
    void cleanupCancellationSupersedesSelectedErrorBeforeOuterHandlerRuns()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosObjectValue selectedError = ProtosCoreErrors.newError(module);
            ProtosFutureValue cleanupWait =
                    new ProtosFutureValue(prelude.futurePrototype(), domain);
            AtomicInteger handlerCalls = new AtomicInteger();

            module.context().createLocalSlot("selectedError", selectedError);
            module.context().createLocalSlot("cleanupWait", cleanupWait);
            module.context().createLocalSlot(
                    "requestCancel",
                    nativeClosure(
                            (activation, supplied) -> {
                                if (!activation.task().orElseThrow().requestCancellation()) {
                                    throw new IllegalStateException(
                                            "cleanup cancellation request was not recorded");
                                }
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => selectedError.signal()",
                            "perf006-b4e-selected-error-body.protos"));
            module.context().createLocalSlot(
                    "cleanup",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { requestCancel()\ncleanupWait.value()\nnull }",
                            "perf006-b4e-selected-error-cleanup-cancel.protos"));
            module.context().createLocalSlot(
                    "guarded",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => body.ensure(cleanup)",
                            "perf006-b4e-selected-error-guarded.protos"));
            module.context().createLocalSlot(
                    "handler",
                    nativeClosure(
                            (activation, supplied) -> {
                                handlerCalls.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "Error.handle(guarded, handler)",
                                    "perf006-b4e-selected-error-cleanup-cancel-top.protos"));

            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(
                    ProtosTask.CancellationPhase.TERMINAL,
                    execution.task().cancellationPhase());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertEquals(
                    0,
                    handlerCalls.get(),
                    "cleanup cancellation must replace the already-selected error before its handler");
            assertEquals(ProtosFutureValue.State.PENDING, cleanupWait.state());
        }

        System.out.println(
                "PERF006_B4E_CLEANUP_CANCELLATION_SUPERSEDES_SELECTED_ERROR=PASS");
        System.out.println(
                "PERF006_B4E_SELECTED_ERROR_HANDLER_AFTER_CLEANUP_CANCELLATION=NO");
    }

    @Test
    void nestedEnsuresRunInLifoOrderDuringCancellationUnwind()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            List<Integer> order = new ArrayList<>();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot(
                    "cleanupInner",
                    nativeClosure(
                            (activation, supplied) -> {
                                order.add(1);
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "cleanupOuter",
                    nativeClosure(
                            (activation, supplied) -> {
                                order.add(2);
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "perf006-b4e-nested-body.protos"));
            module.context().createLocalSlot(
                    "innerProtected",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => body.ensure(cleanupInner)",
                            "perf006-b4e-nested-inner.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "innerProtected.ensure(cleanupOuter)",
                                    "perf006-b4e-nested-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());

            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(List.of(1, 2), order);
        }

        System.out.println("PERF006_B4E_NESTED_ENSURE_LIFO=PASS");
    }

    @Test
    void cancellationDrainsStructuredChildrenOnlyAfterCrossedCleanup()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosTask.WaitDependency childWait = new ProtosTask.WaitDependency() {};
            AtomicReference<ProtosTask> childRef = new AtomicReference<>();
            AtomicInteger cleanups = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot(
                    "spawnChild",
                    nativeClosure(
                            (activation, supplied) -> {
                                ProtosTask parent = activation.task().orElseThrow();
                                ProtosTask child =
                                        activation.executionDomain().createTask(
                                                parent,
                                                null,
                                                current -> {
                                                    if (current.cancellationRequested()) {
                                                        if (!current.observeCancellation()) {
                                                            throw new IllegalStateException(
                                                                    "child cancellation was not observable");
                                                        }
                                                    } else {
                                                        current.suspend(childWait);
                                                    }
                                                });
                                childRef.set(child);
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "cleanup",
                    nativeClosure(
                            (activation, supplied) -> {
                                cleanups.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { spawnChild()\nbodyWait.value() }",
                            "perf006-b4e-child-body.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "body.ensure(cleanup)",
                                    "perf006-b4e-child-top.protos"));

            assertTrue(domain.dispatchOne());
            ProtosTask child = childRef.get();
            assertTrue(child != null);
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, child.state());
            assertEquals(0, domain.runnableCount());

            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());

            assertEquals(1, cleanups.get());
            assertEquals(
                    ProtosTask.State.SUSPENDED,
                    execution.task().state(),
                    "parent must drain retained structured child after cleanup");
            assertEquals(ProtosFutureValue.State.PENDING, execution.future().state());
            assertEquals(ProtosTask.State.RUNNABLE, child.state());

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.CANCELLED, child.state());
            assertEquals(ProtosTask.State.RUNNABLE, execution.task().state());
            assertEquals(ProtosFutureValue.State.PENDING, execution.future().state());

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
        }

        System.out.println("PERF006_B4E_CLEANUP_BEFORE_CHILD_DRAIN=PASS");
        System.out.println("PERF006_B4E_STRUCTURED_CHILD_DRAIN=PASS");
    }

    /*
     * PLAT070: selected transfers unwind directly and never enter a guest TryCatch, so a
     * catch-only supersession strategy cannot observe a non-local return escaping cleanup. This
     * case fails against that strategy: the cancellation would stay UNWINDING while a normal
     * result completes the Task.
     */
    @Test
    void cleanupNonLocalReturnEscapingSupersedesCancellation() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            List<ProtosTask.CancellationPhase> phases = new ArrayList<>();
            AtomicReference<com.guillermomolina.protos.runtime.control.ProtosReturnHome> outerHome =
                    new AtomicReference<>();
            module.context().createLocalSlot("homeProbe", nativeClosure((activation, supplied) -> {
                if (!supplied.isEmpty()) {
                    outerHome.set(((ProtosClosureValue) supplied.get(0)).returnHome().orElseThrow());
                }
                assertTrue(outerHome.get().isActive(), "cleanup retains the live outer home");
                assertSame(activation.taskForRuntime(), outerHome.get().ownerTaskForRuntime());
                return ProtosNullValue.INSTANCE;
            }));

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("phaseProbe", phaseProbe(phases));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "plat070-cancel-nlr-body.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    """
                                    m: () => {
                                        homeProbe(() => ^0)
                                        body.ensure(() => {
                                            phaseProbe()
                                            homeProbe()
                                            ^5
                                        })
                                        0
                                    }
                                    enter: () => { m() }
                                    middle: () => { enter() }
                                    r: middle()
                                    phaseProbe()
                                    r
                                    """,
                                    "plat070-cancel-nlr-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertTrue(outerHome.get().isActive());
            assertSame(execution.task(), outerHome.get().ownerTaskForRuntime());
            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());
            assertFalse(outerHome.get().isActive());
            org.junit.jupiter.api.Assertions.assertNull(outerHome.get().ownerTaskForRuntime());

            assertEquals(
                    List.of(
                            ProtosTask.CancellationPhase.UNWINDING,
                            ProtosTask.CancellationPhase.SUPERSEDED),
                    phases);
            assertEquals(ProtosTask.State.COMPLETED, execution.task().state());
            assertEquals(ProtosFutureValue.State.RESOLVED, execution.future().state());
            Object result = execution.task().result().orElseThrow();
            assertEquals(
                    5L,
                    result);
            assertEquals(ProtosFutureValue.State.PENDING, bodyWait.state());
            assertFalse(domain.dispatchOne(), "cancellation must not be redelivered");
        }

        System.out.println("PLAT070_CANCELLATION_SUPERSESSION=TRY_FINALLY_BASED");
        System.out.println("PLAT070_ESCAPING_NLR_SUPERSEDES_CANCELLATION=PASS");
    }

    @Test
    void foreignTaskReturnRemainsInvalidAcrossMinimalCallerChains() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActivation module = prelude.newModuleActivation();
            ProtosExecutionOutcome outcome = ProtosTestExecutionSupport.execute(
                    "i115-foreign-task-chain.protos", """
                    owner: () => {
                        escape: () => { ^42 }
                        foreign: (() => {
                            Error.handle(() => { escape() }, (caught) => { caught })
                        }).future()
                        foreign.value()
                    }
                    middle: () => { owner() }
                    entry: () => { middle() }
                    entry()
                    """, module);
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            assertSame(prelude.invalidReturnPrototype(),
                    ((ProtosObjectValue) outcome.value()).parent().orElseThrow());
        }
    }

    @Test
    void cleanupNonLocalReturnHandledInsideCleanupKeepsCancellation() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            List<ProtosTask.CancellationPhase> phases = new ArrayList<>();
            AtomicInteger after = new AtomicInteger();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("phaseProbe", phaseProbe(phases));
            module.context().createLocalSlot(
                    "afterProbe",
                    nativeClosure(
                            (activation, supplied) -> {
                                after.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "plat070-cancel-handled-body.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    """
                                    handledLocally: () => {
                                        (() => { ^0 })()
                                        1
                                    }
                                    m: () => {
                                        body.ensure(() => {
                                            handledLocally()
                                            phaseProbe()
                                        })
                                        afterProbe()
                                        0
                                    }
                                    m()
                                    afterProbe()
                                    """,
                                    "plat070-cancel-handled-top.protos"));

            assertTrue(domain.dispatchOne());
            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());

            assertEquals(List.of(ProtosTask.CancellationPhase.UNWINDING), phases);
            assertEquals(0, after.get(), "the original cancellation must survive cleanup");
            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertEquals(
                    ProtosTask.CancellationPhase.TERMINAL,
                    execution.task().cancellationPhase());
        }

        System.out.println("PLAT070_CLEANUP_HANDLED_NLR_SUPERSEDES_CANCELLATION=NO");
    }

    @Test
    void normalCleanupPreservesUnwindingUntilTerminalization() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosFutureValue bodyWait = new ProtosFutureValue(prelude.futurePrototype(), domain);
            List<ProtosTask.CancellationPhase> phases = new ArrayList<>();

            module.context().createLocalSlot("bodyWait", bodyWait);
            module.context().createLocalSlot("cleanup", phaseProbe(phases));
            module.context().createLocalSlot(
                    "body",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => bodyWait.value()",
                            "plat070-cancel-normal-body.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "body.ensure(cleanup)",
                                    "plat070-cancel-normal-top.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.CancellationPhase.NONE, execution.task().cancellationPhase());
            assertTrue(execution.future().cancelRequest());
            assertTrue(domain.dispatchOne());

            assertEquals(List.of(ProtosTask.CancellationPhase.UNWINDING), phases);
            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(
                    ProtosTask.CancellationPhase.TERMINAL,
                    execution.task().cancellationPhase());
        }

        System.out.println("PLAT070_NORMAL_CLEANUP_KEEPS_UNWINDING=PASS");
    }

    private static ProtosClosureValue phaseProbe(List<ProtosTask.CancellationPhase> phases) {
        return nativeClosure(
                (activation, supplied) -> {
                    phases.add(activation.task().orElseThrow().cancellationPhase());
                    return ProtosNullValue.INSTANCE;
                });
    }

    private static ProtosClosureValue nativeClosure(
            com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody body) {
        return ProtosClosureValue.suspensionCapableExternalClosure( body, body);
    }

    private static ProtosClosureValue sourceClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            String characters,
            String sourceName)
            throws Exception {
        CanonicalClosure definition = closureDefinition(characters);
        ProtosClosureExecutionPlan plan =
                ProtosClosureExecutionPlan.bytecode(
                        definition,
                        language,
                        source(characters, sourceName));
        return new ProtosClosureValue(
                definition,
                creator.lexicalContextsForClosureCapture(),
                creator.receiver(),
                creator.methodHome().orElse(null),
                creator.returnHome().orElse(null),
                creator.prelude().orElseThrow(),
                plan);
    }

    private static Execution executeWithFuture(
            ProtosActorExecutionDomain domain,
            ProtosPrelude prelude,
            ProtosActivation activation,
            ProtosBytecodeRootNode root) {
        ProtosFutureValue future = new ProtosFutureValue(prelude.futurePrototype(), domain);
        ProtosTask task =
                domain.createTask(
                        null,
                        future,
                        current ->
                                ProtosBytecodeTaskExecution.execute(
                                        current,
                                        root.getCallTarget(),
                                        activation));
        future.attachProducerTask(task, activation);
        return new Execution(task, future);
    }

    private static LanguageScope languageScope() {
        Context context = Context.newBuilder(ProtosLanguage.ID).build();
        context.initialize(ProtosLanguage.ID);
        context.enter();
        return new LanguageScope(context, LANGUAGE_REF.get(null));
    }

    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
    }

    private static ProtosActivation activation(
            ProtosPrelude prelude,
            ProtosActorExecutionDomain domain) {
        return prelude.newModuleActivation(
                new ProtosActorModuleState(),
                null,
                prelude.newExecutionContext(),
                domain);
    }

    private static CanonicalClosure closureDefinition(String characters) {
        CanonicalSequence sequence = canonicalize(characters);
        assertEquals(1, sequence.expressions().size());
        return (CanonicalClosure) sequence.expressions().get(0);
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer()
                        .canonicalize(new ProtosParser(characters).parseProgram());
    }

    private static Source source(String characters, String name) throws Exception {
        return Source.newBuilder(ProtosLanguage.ID, characters, name).build();
    }

    private static ProtosBytecodeRootNode lowerRoot(
            ProtosLanguage language,
            String characters,
            String sourceName)
            throws Exception {
        Source source = source(characters, sourceName);
        return new CanonicalToBytecodeLowerer(language, source)
                .lowerRoot(canonicalize(characters));
    }

    private record Execution(ProtosTask task, ProtosFutureValue future) {}

    private record LanguageScope(Context context, ProtosLanguage language)
            implements AutoCloseable {
        @Override
        public void close() {
            context.leave();
            context.close();
        }
    }

    // Capture reachability across ordinary completion,
    // non-local return and cancellation cleanup.

    private record ControlWatch(
            String name,
            java.lang.ref.WeakReference<Object> reference,
            java.lang.ref.ReferenceQueue<Object> queue) {}

    private record ControlCapture(
            ProtosClosureValue reader,
            ProtosClosureValue escape,
            List<ControlWatch> watches) {}

    private record ControlSample(
            ControlCapture holder,
            List<ControlWatch> watches) {}

    private static ControlWatch controlWatch(
            String name, Object value) {

        assertTrue(value != null, name);

        var queue = new java.lang.ref.ReferenceQueue<Object>();

        return new ControlWatch(
                name,
                new java.lang.ref.WeakReference<>(value, queue),
                queue);
    }

    private static ControlWatch controlWatchNamed(
            List<ControlWatch> watches, String name) {

        return watches.stream()
                .filter(watch -> watch.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static void controlCheckpoint(
            String scenario, String stage) {

        System.out.println(
                "BATCH9E_CHECKPOINT=" + scenario + ":" + stage);
    }

    private static Object controlField(
            Object instance, String name)
            throws ReflectiveOperationException {

        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);

        return field.get(instance);
    }

    private static void controlCollection(
            String phase, List<ControlWatch> watches)
            throws InterruptedException {

        for (int attempt = 0; attempt < 8; attempt++) {

            boolean pending = false;

            for (var watch : watches) {
                pending |= !watch.reference().refersTo(null);
            }

            if (!pending) {
                break;
            }

            System.gc();
            Thread.sleep(25L);
        }

        for (var watch : watches) {

            boolean cleared = watch.reference().refersTo(null);
            boolean queued = watch.queue().poll() != null;

            assertFalse(queued && !cleared);

            System.out.println(
                    (cleared
                            ? "BATCH9E_GC_COLLECTED="
                            : "BATCH9E_GC_INCONCLUSIVE=")
                    + phase + ":" + watch.name()
                    + ":QUEUE=" + queued);
        }
    }

    private static void controlRetained(
            String phase,
            ControlSample sample,
            String name) {

        var watch = controlWatchNamed(sample.watches(), name);

        assertFalse(
                watch.reference().refersTo(null),
                phase + ":" + name);

        System.out.println(
                "BATCH9E_GC_ALIVE_WITH_HOLDER="
                        + phase + ":" + name);

        java.lang.ref.Reference.reachabilityFence(sample);
    }

    private static ControlCapture captureControlValues(
            List<?> supplied, boolean observedContext) {

        assertEquals(
                observedContext ? 4 : 3,
                supplied.size());

        var reader = org.junit.jupiter.api.Assertions
                .assertInstanceOf(
                        ProtosClosureValue.class,
                        supplied.get(0));

        var escape = org.junit.jupiter.api.Assertions
                .assertInstanceOf(
                        ProtosClosureValue.class,
                        supplied.get(1));

        var readerCells = reader.capturedCellsForRuntime();
        var escapeCells = escape.capturedCellsForRuntime();

        assertEquals(1, readerCells.length);
        assertEquals(1, escapeCells.length);
        assertSame(readerCells[0], escapeCells[0]);

        var cell = readerCells[0];

        assertTrue(cell.isPresentForRuntime());

        var home = escape.returnHome().orElseThrow();

        assertTrue(home.isMaterialized());
        assertTrue(home.isActive());

        var watches = new ArrayList<ControlWatch>();

        watches.add(controlWatch("reader", reader));
        watches.add(controlWatch("escape", escape));
        watches.add(controlWatch("captured-cell", cell));

        watches.add(controlWatch(
                "captured-value",
                cell.valueOrNullForRuntime()));

        watches.add(controlWatch("spare", supplied.get(2)));
        watches.add(controlWatch("return-home", home));

        if (observedContext) {

            var context = org.junit.jupiter.api.Assertions
                    .assertInstanceOf(
                            ProtosObjectValue.class,
                            supplied.get(3));

            watches.add(controlWatch("context", context));

            assertSame(
                    cell.valueOrNullForRuntime(),
                    context.readLocalSlot("x").orElseThrow());

            assertSame(
                    supplied.get(2),
                    context.readLocalSlot("spare").orElseThrow());
        }

        return new ControlCapture(
                reader,
                escape,
                List.copyOf(watches));
    }

    private static ControlSample createControlSample(
            LanguageScope scope,
            ProtosPrelude prelude,
            ProtosActorExecutionDomain domain,
            ProtosActivation module,
            String mode,
            boolean observedContext,
            String scenario)
            throws Exception {

        boolean cancel = mode.equals("cancel")
                || mode.equals("supersede");

        boolean supersede = mode.equals("supersede");

        var bodyWait = new ProtosFutureValue(
                prelude.futurePrototype(), domain);

        var cleanupWait = new ProtosFutureValue(
                prelude.futurePrototype(), domain);

        var captured = new AtomicReference<ControlCapture>();

        var cleanupPrefix = new AtomicInteger();
        var cleanupAfter = new AtomicInteger();
        var after = new AtomicInteger();

        module.context().createLocalSlot(
                "bodyWait", bodyWait);

        module.context().createLocalSlot(
                "cleanupWait", cleanupWait);

        module.context().createLocalSlot(
                "fresh",
                nativeClosure((activation, supplied) ->
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject())));

        module.context().createLocalSlot(
                "captureProbe",
                nativeClosure((activation, supplied) -> {

                    assertTrue(captured.get() == null);

                    captured.set(captureControlValues(
                            supplied, observedContext));

                    return ProtosNullValue.INSTANCE;
                }));

        module.context().createLocalSlot(
                "cleanupProbe",
                nativeClosure((activation, supplied) -> {

                    assertEquals(1, supplied.size());

                    var capture = captured.get();

                    assertTrue(capture != null);

                    assertSame(
                            capture.reader()
                                    .capturedCellsForRuntime()[0]
                                    .valueOrNullForRuntime(),
                            supplied.get(0));

                    cleanupPrefix.incrementAndGet();

                    return ProtosNullValue.INSTANCE;
                }));

        module.context().createLocalSlot(
                "cleanupAfterProbe",
                nativeClosure((activation, supplied) -> {

                    assertEquals(1, supplied.size());

                    var capture = captured.get();

                    assertTrue(capture != null);

                    assertSame(
                            capture.reader()
                                    .capturedCellsForRuntime()[0]
                                    .valueOrNullForRuntime(),
                            supplied.get(0));

                    cleanupAfter.incrementAndGet();

                    return ProtosNullValue.INSTANCE;
                }));

        module.context().createLocalSlot(
                "afterProbe",
                nativeClosure((activation, supplied) -> {

                    after.incrementAndGet();

                    return ProtosNullValue.INSTANCE;
                }));

        module.context().createLocalSlot(
                "body",
                sourceClosure(
                        scope.language(),
                        module,
                        "() => bodyWait.value()",
                        "control-retention-body.protos"));

        String observation = observedContext
                ? ", context"
                : "";

        String cleanupTransfer = supersede
                ? "escape()\n"
                : "";

        String terminal = switch (mode) {

            case "normal" -> "afterProbe()\ng()\n";

            case "nlr" -> "escape()\nafterProbe()\n99\n";

            case "cancel", "supersede" -> "afterProbe()\n99\n";

            default -> throw new AssertionError(mode);
        };

        String characters =
                "owner: () => {\n"
                + "x: fresh()\n"
                + "spare: fresh()\n"
                + "g: () => x\n"
                + "escape: () => { ^x }\n"
                + "captureProbe(g, escape, spare"
                + observation + ")\n"
                + "body.ensure(() => {\n"
                + "cleanupProbe(g())\n"
                + "cleanupWait.value()\n"
                + "cleanupAfterProbe(g())\n"
                + cleanupTransfer
                + "})\n"
                + terminal
                + "}\n"
                + "owner()";

        Execution execution = executeWithFuture(
                domain,
                prelude,
                module,
                lowerRoot(
                        scope.language(),
                        characters,
                        "control-retention-" + scenario + ".protos"));

        assertTrue(domain.dispatchOne());

        assertEquals(
                ProtosTask.State.SUSPENDED,
                execution.task().state());

        var capture = captured.get();

        assertTrue(capture != null);

        var home = capture.escape().returnHome().orElseThrow();

        assertTrue(home.isActive());

        assertSame(
                execution.task(),
                home.ownerTaskForRuntime());

        var cell = capture.reader().capturedCellsForRuntime()[0];

        assertTrue(cell.isPresentForRuntime());

        assertSame(
                cell,
                capture.escape().capturedCellsForRuntime()[0]);

        var watches = new ArrayList<>(capture.watches());

        watches.add(controlWatch("task", execution.task()));
        watches.add(controlWatch("future", execution.future()));

        var rawOwner = controlField(cell, "owner");

        System.out.println(
                "BATCH9E_CELL_OWNER=" + scenario + ":"
                        + (rawOwner == null ? "ABSENT" : "PRESENT"));

        if (observedContext) {
            assertTrue(rawOwner != null);
        }

        if (rawOwner != null) {

            var owner = org.junit.jupiter.api.Assertions
                    .assertInstanceOf(
                            ProtosActivation.class,
                            rawOwner);

            var authority =
                    owner.publishedClosureLexicalAuthorityForRuntime();

            assertTrue(authority != null);

            assertEquals(
                    "ProtosBytecodeLexicalFrameView",
                    authority.getClass().getSimpleName());

            var frame = org.junit.jupiter.api.Assertions
                    .assertInstanceOf(
                            com.oracle.truffle.api.frame.MaterializedFrame.class,
                            controlField(authority, "frame"));

            watches.add(controlWatch("owner", owner));
            watches.add(controlWatch("frame-view", authority));
            watches.add(controlWatch("frame", frame));

            watches.add(controlWatch(
                    "frame-arguments",
                    frame.getArguments()));

            if (observedContext) {

                assertTrue(
                        controlWatchNamed(watches, "context")
                                .reference()
                                .refersTo(
                                        owner.materializedContextOrNullForRuntime()));
            }
        }

        assertEquals(0, cleanupPrefix.get());
        assertEquals(0, cleanupAfter.get());
        assertEquals(0, after.get());

        controlCheckpoint(scenario, "body-suspended");

        if (cancel) {

            assertTrue(execution.future().cancelRequest());

        } else {

            assertTrue(bodyWait.resolve(
                    ProtosNullValue.INSTANCE, module));
        }

        assertTrue(domain.dispatchOne());

        assertEquals(
                ProtosTask.State.SUSPENDED,
                execution.task().state());

        assertEquals(
                ProtosFutureValue.State.PENDING,
                execution.future().state());

        assertEquals(1, cleanupPrefix.get());
        assertEquals(0, cleanupAfter.get());
        assertEquals(0, after.get());

        assertTrue(home.isActive());

        assertSame(
                execution.task(),
                home.ownerTaskForRuntime());

        if (cancel) {

            assertEquals(
                    ProtosTask.CancellationPhase.UNWINDING,
                    execution.task().cancellationPhase());

            assertTrue(execution.future().cancelRequest());

            assertEquals(0, domain.runnableCount());

            assertEquals(1, cleanupPrefix.get());
        }

        controlCheckpoint(scenario, "cleanup-suspended");

        assertTrue(cleanupWait.resolve(
                ProtosNullValue.INSTANCE, module));

        assertTrue(domain.dispatchOne());

        assertEquals(1, cleanupPrefix.get());
        assertEquals(1, cleanupAfter.get());

        if (mode.equals("cancel")) {

            assertEquals(
                    ProtosTask.State.CANCELLED,
                    execution.task().state());

            assertEquals(
                    ProtosFutureValue.State.CANCELLED,
                    execution.future().state());

            assertEquals(
                    ProtosTask.CancellationPhase.TERMINAL,
                    execution.task().cancellationPhase());

        } else {

            assertEquals(
                    ProtosTask.State.COMPLETED,
                    execution.task().state());

            assertEquals(
                    ProtosFutureValue.State.RESOLVED,
                    execution.future().state());

            assertSame(
                    cell.valueOrNullForRuntime(),
                    execution.task().result().orElseThrow());
        }

        assertEquals(
                mode.equals("normal") ? 1 : 0,
                after.get());

        assertFalse(home.isActive());

        assertTrue(home.ownerTaskForRuntime() == null);

        System.out.println(
                "BATCH9E_RETURN_HOME_OWNER="
                        + scenario + ":CLEARED");

        System.out.println(
                "BATCH9E_TERMINAL_STATE="
                        + scenario + ":"
                        + execution.task().state());


        // Distinguish the return-home edge from other runtime edges.
        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":module-task:"
                        + (module.taskForRuntime() == execution.task()));

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":home-task:"
                        + (home.ownerTaskForRuntime() == execution.task()));

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":task-future:"
                        + (controlField(
                                execution.task(),
                                "associatedFuture")
                                == execution.future()));

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":future-producer-task:"
                        + (execution.future().producerTask().orElse(null)
                                == execution.task()));

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":future-producer-module:"
                        + (controlField(
                                execution.future(),
                                "producerActivation")
                                == module));

        var liveTasks = (List<?>) controlField(domain, "liveTasks");

        boolean liveTaskMember = liveTasks.stream().anyMatch(
                candidate -> candidate == execution.task());

        assertFalse(
                liveTaskMember,
                "Terminal Task must leave the live-task registry");

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":domain-live-task:"
                        + liveTaskMember);

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario
                        + ":published-suspension-present:"
                        + (controlField(
                                execution.task(),
                                "publishedSuspensionContinuation")
                                != null));

        System.out.println(
                "BATCH9ER1_EDGE=" + scenario + ":cell-owner-task:"
                        + (rawOwner instanceof ProtosActivation owner
                                && owner.taskForRuntime() == execution.task()));

        System.out.println(
                "BATCH9ER1_CHECKPOINT=" + scenario
                        + ":terminal-graph");

        controlCheckpoint(scenario, "terminal");

        if (cancel) {

            assertEquals(
                    ProtosFutureValue.State.PENDING,
                    bodyWait.state());

            assertTrue(bodyWait.resolve(
                    ProtosNullValue.INSTANCE, module));
        }

        assertFalse(
                domain.dispatchOne(),
                "Terminalized invocation must not resume");

        assertEquals(1, cleanupPrefix.get());
        assertEquals(1, cleanupAfter.get());

        controlCheckpoint(scenario, "late-wake");

        // The escaped reader still accesses the binding.
        // The non-local return must now be rejected.

        assertSame(
                cell.valueOrNullForRuntime(),
                ProtosClosureInvoker.invoke(
                        capture.reader(), List.of()));

        var invalid = org.junit.jupiter.api.Assertions.assertThrows(
                com.guillermomolina.protos.runtime.ProtosSignalException.class,
                () -> ProtosClosureInvoker.invoke(
                        capture.escape(), List.of()));

        assertSame(
                prelude.invalidReturnPrototype(),
                invalid.error().parent().orElseThrow());

        assertFalse(home.isActive());
        assertTrue(home.ownerTaskForRuntime() == null);

        controlCheckpoint(scenario, "escaped");

        // The module's native probe must not retain
        // the sample during the reachability observation.

        assertSame(capture, captured.getAndSet(null));

        return new ControlSample(
                capture,
                List.copyOf(watches));
    }

    private static List<ControlWatch> exerciseControlRetention(
            LanguageScope scope,
            ProtosPrelude prelude,
            ProtosActorExecutionDomain domain,
            ProtosActivation module,
            String mode,
            boolean observedContext,
            String scenario)
            throws Exception {

        var sample = createControlSample(
                scope,
                prelude,
                domain,
                module,
                mode,
                observedContext,
                scenario);

        System.gc();
        Thread.sleep(25L);

        for (String name : List.of(
                "reader",
                "escape",
                "captured-cell",
                "captured-value",
                "return-home")) {

            controlRetained(
                    scenario + ":closure-held",
                    sample,
                    name);
        }

        var candidates = new ArrayList<ControlWatch>();

        candidates.add(
                controlWatchNamed(sample.watches(), "task"));

        candidates.add(
                controlWatchNamed(sample.watches(), "future"));

        if (observedContext) {

            for (String name : List.of(
                    "context",
                    "owner",
                    "frame-view",
                    "frame",
                    "frame-arguments",
                    "spare")) {

                controlRetained(
                        scenario + ":closure-held",
                        sample,
                        name);
            }

        } else {

            candidates.add(
                    controlWatchNamed(sample.watches(), "spare"));
        }

        controlCollection(
                scenario + ":closure-held",
                candidates);

        var home = sample.holder()
                .escape()
                .returnHome()
                .orElseThrow();

        assertFalse(home.isActive());

        assertTrue(home.ownerTaskForRuntime() == null);

        controlCheckpoint(scenario, "holder-retained");

        java.lang.ref.Reference.reachabilityFence(sample);

        return sample.watches();
    }


    private static List<ControlWatch> controlRetentionModule(
            LanguageScope scope,
            String mode,
            boolean observedContext,
            String scenario)
            throws Exception {

        ProtosPrelude prelude = core();

        ProtosActorExecutionDomain domain =
                new ProtosActorExecutionDomain();

        ProtosActivation module = activation(prelude, domain);

        var watches = new ArrayList<>(
                exerciseControlRetention(
                        scope,
                        prelude,
                        domain,
                        module,
                        mode,
                        observedContext,
                        scenario));

        // Original measurement: module and domain intentionally live.
        controlCollection(
                scenario + ":closure-dropped",
                watches);

        controlCheckpoint(scenario, "holder-dropped");

        watches.add(controlWatch("fixture-module", module));

        watches.add(controlWatch("fixture-domain", domain));

        watches.add(controlWatch(
                "fixture-module-context",
                module.context()));

        java.lang.ref.Reference.reachabilityFence(module);
        java.lang.ref.Reference.reachabilityFence(domain);
        java.lang.ref.Reference.reachabilityFence(prelude);

        // Only weak references escape this method.
        return List.copyOf(watches);
    }

    private static List<ControlWatch> controlRetentionScope(
            String mode,
            boolean observedContext,
            String scenario)
            throws Exception {

        try (LanguageScope scope = languageScope()) {

            var watches = new ArrayList<>(
                    controlRetentionModule(
                            scope,
                            mode,
                            observedContext,
                            scenario));

            // Module, domain and their strong local references
            // have left the previous Java activation.
            controlCollection(
                    scenario + ":module-dropped-context-open",
                    watches);

            System.out.println(
                    "BATCH9ER1_CHECKPOINT=" + scenario
                            + ":module-dropped-context-open");

            watches.add(controlWatch(
                    "fixture-polyglot-context",
                    scope.context()));

            java.lang.ref.Reference.reachabilityFence(scope);

            // The try-with-resources closes the language scope.
            return List.copyOf(watches);
        }
    }

    private static void controlRetentionScenario(
            String mode,
            boolean observedContext)
            throws Exception {

        String scenario = mode
                + (observedContext ? "-observed" : "-direct");

        var watches = controlRetentionScope(
                mode,
                observedContext,
                scenario);

        // Observe again after scope closure and after the Java
        // method holding the Context has returned.
        controlCollection(
                scenario + ":context-closed",
                watches);

        System.out.println(
                "BATCH9ER1_CHECKPOINT=" + scenario
                        + ":context-closed");

        System.out.println(
                "BATCH9E_SCENARIO_COMPLETED=" + scenario);
    }

    private static void controlRetentionPair(String mode)
            throws Exception {

        controlRetentionScenario(mode, false);
        controlRetentionScenario(mode, true);
    }

    @Test
    void productionNormalReturnCaptureRetention()
            throws Exception {

        controlRetentionPair("normal");
    }

    @Test
    void productionNonLocalReturnCaptureRetention()
            throws Exception {

        controlRetentionPair("nlr");
    }

    @Test
    void productionCancellationCaptureRetention()
            throws Exception {

        controlRetentionPair("cancel");
    }

    @Test
    void productionCancellationSupersededCaptureRetention()
            throws Exception {

        controlRetentionPair("supersede");
    }

}
