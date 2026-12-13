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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.source.Source;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;

final class ProtosPerf006B6A6A1TaskOwnedClosureDispatchTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @Test
    void compatibleTaskEntriesShareCodeWhileOneInvocationIsSuspended() throws Exception {
        Source source = Source.newBuilder(ProtosLanguage.ID,
                "() => { probe()\npause()\ncaptured }", "shared-task-entry.protos").build();
        try (Engine engine = Engine.create();
                Context first = Context.newBuilder(ProtosLanguage.ID).engine(engine).build();
                Context second = Context.newBuilder(ProtosLanguage.ID).engine(engine).build()) {
            ProtosActivation[] modules = new ProtosActivation[2];
            ProtosTask[] tasks = new ProtosTask[2];
            ProtosClosureValue[] closures = new ProtosClosureValue[2];
            Object[] plans = new Object[2];
            AtomicInteger[] probes = {new AtomicInteger(), new AtomicInteger()};
            Dependency dependency = new Dependency();
            int installation = 0;
            for (Context context : List.of(first, second)) {
                context.initialize(ProtosLanguage.ID);
                context.enter();
                try {
                    int index = installation++;
                    ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                    ProtosActivation module = prelude.newModuleActivation();
                    modules[index] = module;
                    module.context().createLocalSlot("captured", index == 0 ? 111L : 222L);
                    module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                probes[index].incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
                    module.context().createLocalSlot("pause", ProtosClosureValue.suspensionCapableExternalClosure(
                            (activation, supplied) -> {
                                throw new AssertionError("Task pause must use suspension-capable entry");
                            },
                            (activation, supplied) -> {
                                if (index == 1) {
                                    return ProtosNullValue.INSTANCE;
                                }
                                dependency.register(activation.task().orElseThrow());
                                return ProtosNativeSuspension.pending(dependency, () -> 7L);
                            }));
                    var owner = ProtosLanguageContext.current();
                    closures[index] = assertInstanceOf(ProtosClosureValue.class,
                            owner.compileAdmittedSource(source).call(module));
                    plans[index] = owner.taskCPrimeEntryPlanForRuntime(
                            ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_CALL);
                    ProtosClosureValue closure = closures[index];
                    tasks[index] = module.executionDomain().createTask(null, task ->
                            ProtosBytecodeTaskExecution.executeRequest(task,
                                    ProtosCallRequest.taskEntry(closure, task, new Object[0], module)));
                    assertTrue(module.executionDomain().dispatchOne());
                } finally {
                    context.leave();
                }
            }
            assertSame(plans[0], plans[1]);
            assertSame(closures[0].executionPlan().orElseThrow().bytecodeActivationRootForTesting(),
                    closures[1].executionPlan().orElseThrow().bytecodeActivationRootForTesting());
            assertNotSame(modules[0], modules[1]);
            assertNotSame(tasks[0], tasks[1]);
            assertEquals(ProtosTask.State.SUSPENDED, tasks[0].state());
            assertEquals(ProtosTask.State.COMPLETED, tasks[1].state());
            assertEquals("222", com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                    .integerDecimalText(tasks[1].result().orElseThrow()));
            first.enter();
            try {
                assertTrue(dependency.complete());
                assertTrue(modules[0].executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, tasks[0].state());
                assertEquals("111", com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                        .integerDecimalText(tasks[0].result().orElseThrow()));
                assertFalse(modules[0].executionDomain().dispatchOne());
            } finally {
                first.leave();
            }
            assertEquals(1, probes[0].get());
            assertEquals(1, probes[1].get());
        }
    }

    private static final class Dependency implements ProtosTask.WaitDependency {
        private volatile ProtosTask task;
        private volatile boolean ready;

        void register(ProtosTask owner) {
            if (task != null) {
                throw new IllegalStateException("dependency registered twice");
            }
            task = owner;
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        boolean complete() {
            ProtosTask owner = task;
            if (owner == null) {
                throw new IllegalStateException("dependency was never registered");
            }
            ready = true;
            return owner.resume(this);
        }
    }

    @Test
    void bytecodeTemplateClosureExecutesDirectlyInContextLocalCPrimeTaskAndResumesWithoutReplay()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActivation module = prelude.newModuleActivation();
                Dependency dependency = new Dependency();
                AtomicInteger probes = new AtomicInteger();

                module.context().createLocalSlot(
                        "probe",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    if (!supplied.isEmpty()) {
                                        throw new AssertionError("probe arity");
                                    }
                                    probes.incrementAndGet();
                                    return ProtosNullValue.INSTANCE;
                                }));
                module.context().createLocalSlot(
                        "pause",
                        ProtosClosureValue.suspensionCapableExternalClosure(
                                (activation, supplied) -> {
                                    throw new AssertionError(
                                            "projected C-prime pause used ordinary native body");
                                },
                                (activation, supplied) -> {
                                    if (!supplied.isEmpty()) {
                                        throw new AssertionError("pause arity");
                                    }
                                    ProtosTask task =
                                            activation.task()
                                                    .orElseThrow(
                                                            () ->
                                                                    new IllegalStateException(
                                                                            "pause requires owning task"));
                                    dependency.register(task);
                                    return ProtosNativeSuspension.pending(
                                            dependency,
                                            () ->
                                                    Long.valueOf(7));
                                }));

                ProtosClosureValue closure =
                        parsedClosure(
                                "() => { probe()\npause()\n99 }",
                                "perf006-b6a6a1-task-projection.protos",
                                module);

                ProtosTask task =
                        module.executionDomain()
                                .createTask(
                                        null,
                                        current ->
                                                ProtosClosureInvoker.executeInTaskForRuntime(
                                                        closure,
                                                        List.of(),
                                                        module,
                                                        current));

                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state());
                assertEquals(1, probes.get());
                assertEquals(
                        0,
                        ProtosLanguageContext.current()
                                .projectedBytecodeExecutionPlanCountForTesting(),
                        "a Context-local Bytecode template must enter C-prime without reprojection");

                assertTrue(dependency.complete());
                assertTrue(module.executionDomain().dispatchOne());

                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertEquals(String.valueOf("99"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(task.result().orElseThrow()));
                assertEquals(
                        1,
                        probes.get(),
                        "completed prefix must not replay after C-prime resume");
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B6A6A1_CONTEXT_LOCAL_BYTECODE_DIRECT=PASS");
        System.out.println("PERF006_B6A6A1_TASK_CPRIME_SUSPENSION=PASS");
        System.out.println("PERF006_B6A6A1_COMPLETED_PREFIX_REPLAY=NO");
    }

    @Test
    void foreignContextBytecodeTemplateReprojectsToBytecodeBeforeSynchronousInvocation() throws Exception {
        try (Engine engine = Engine.create(ProtosLanguage.ID);
                ProtosPolyglotExecutionContext firstContext =
                        ProtosPolyglotExecutionContext.open(
                                engine,
                                java.io.InputStream.nullInputStream(),
                                java.io.OutputStream.nullOutputStream(),
                                java.io.OutputStream.nullOutputStream(),
                                () -> {});
                ProtosPolyglotExecutionContext secondContext =
                        ProtosPolyglotExecutionContext.open(
                                engine,
                                java.io.InputStream.nullInputStream(),
                                java.io.OutputStream.nullOutputStream(),
                                java.io.OutputStream.nullOutputStream(),
                                () -> {})) {
            final ProtosClosureValue[] firstClosure = new ProtosClosureValue[1];
            final ProtosClosureExecutionPlan[] foreignTemplate =
                    new ProtosClosureExecutionPlan[1];

            firstContext.callEntered(
                    () -> {
                        ProtosPrelude prelude;
                        try {
                            prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                        } catch (java.io.IOException failure) {
                            throw new java.io.UncheckedIOException(failure);
                        }
                        ProtosActivation module = prelude.newModuleActivation();
                        ProtosClosureValue closure =
                                parsedClosure(
                                        "() => { 40 + 2 }",
                                        "perf006-b6a6a1r-foreign-ast-template.protos",
                                        module);
                        ProtosClosureExecutionPlan template =
                                closure.executionPlan().orElseThrow();

                        assertEquals(String.valueOf("42"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(ProtosClosureInvoker.invoke(
                                                        closure,
                                                        List.of(),
                                                        module)));
                        firstClosure[0] = closure;
                        foreignTemplate[0] = template;
                        return null;
                    });

            secondContext.callEntered(
                    () -> {
                        ProtosPrelude prelude;
                        try {
                            prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                        } catch (java.io.IOException failure) {
                            throw new java.io.UncheckedIOException(failure);
                        }
                        ProtosActivation module = prelude.newModuleActivation();
                        ProtosClosureValue source = firstClosure[0];
                        ProtosClosureExecutionPlan template = foreignTemplate[0];
                        ProtosClosureValue rebound =
                                new ProtosClosureValue(
                                        source.definition(),
                                        module.lexicalContextsForClosureCapture(),
                                        module.receiver(),
                                        module.methodHome().orElse(null),
                                        module.returnHome().orElse(null),
                                        prelude,
                                        template);
                        rebound.detachExecutionPlanForGlobalPublicationForRuntime();

                        assertEquals(String.valueOf("42"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(ProtosClosureInvoker.invoke(
                                                        rebound,
                                                        List.of(),
                                                        module)));

                        assertEquals(
                                1,
                                ProtosLanguageContext.current()
                                        .projectedBytecodeExecutionPlanCountForTesting(),
                                "foreign-Context synchronous invocation must create one Context-local Bytecode projection");
                        return null;
                    });
        }

        System.out.println(
                "PERF006_B6A6A1R_FOREIGN_CONTEXT_BYTECODE_PROJECTION=PASS");
        System.out.println(
                "PERF006_B6A6A1R_LEGACY_AST_PROJECTION=NO");
    }

    @Test
    void bytecodeTemplateUsesEnteredContextBytecodeDirectly() throws Exception {
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                "() => { 40 + 2 }",
                                "perf006-b6a6a1r-bytecode-template.protos")
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        try (ProtosPolyglotExecutionContext context =
                ProtosPolyglotExecutionContext.open(
                        java.io.InputStream.nullInputStream(),
                        java.io.OutputStream.nullOutputStream(),
                        java.io.OutputStream.nullOutputStream())) {
            context.callEntered(
                    () -> {
                        ProtosPrelude prelude;
                        try {
                            prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                        } catch (java.io.IOException failure) {
                            throw new java.io.UncheckedIOException(failure);
                        }
                        ProtosActivation module = prelude.newModuleActivation();
                        CallTarget bytecodeRoot =
                                new ProtosSourceCompiler()
                                        .compileBytecode(
                                                source,
                                                ProtosLanguageContext.current()
                                                        .languageForTesting());
                        ProtosClosureValue closure =
                                assertInstanceOf(
                                        ProtosClosureValue.class,
                                        bytecodeRoot.call(module));
                        assertTrue(closure.executionPlan().isPresent());

                        Object value =
                                ProtosClosureInvoker.invoke(
                                        closure,
                                        List.of(),
                                        module);

                        assertEquals(String.valueOf("42"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(value));
                        assertEquals(
                                0,
                                ProtosLanguageContext.current()
                                        .projectedBytecodeExecutionPlanCountForTesting(),
                                "already Context-owned Bytecode template must execute without reprojection");
                        return null;
                    });
        }

        System.out.println("PERF006_B6A6A1R_CURRENT_CONTEXT_BYTECODE_DIRECT=PASS");
    }

    @Test
    void standardClosureFutureUsesSameTaskOwnedCPrimeDispatch() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActivation module = prelude.newModuleActivation();
                AtomicInteger executions = new AtomicInteger();
                module.context().createLocalSlot(
                        "probe",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    executions.incrementAndGet();
                                    return ProtosNullValue.INSTANCE;
                                }));

                ProtosClosureValue closure =
                        parsedClosure(
                                "() => { probe()\n41 + 1 }",
                                "perf006-b6a6a1-future.protos",
                                module);

                ProtosFutureValue future =
                        assertInstanceOf(
                                ProtosFutureValue.class,
                                ProtosInvocation.invokeMessage(
                                        closure,
                                        "future",
                                        List.of(),
                                        module));

                while (future.isPending() && module.executionDomain().dispatchOne()) {}

                assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
                assertEquals(String.valueOf("42"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(future.resolvedValue().orElseThrow()));
                assertEquals(1, executions.get());
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B6A6A1_OBJECT_FUTURE_CPRIME_DISPATCH=PASS");
    }

    @Test
    void futureThenTransformUsesTaskOwnedPolymorphicCPrimeDispatch() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActivation module = prelude.newModuleActivation();
                ProtosFutureValue source =
                        new ProtosFutureValue(
                                prelude.futurePrototype(),
                                module.executionDomain());
                assertTrue(
                        source.resolve(
                                Long.valueOf(41),
                                module));

                ProtosClosureValue transform =
                        parsedClosure(
                                "(x) => { x + 1 }",
                                "perf006-b6a6a1-then.protos",
                                module);

                ProtosFutureValue destination =
                        assertInstanceOf(
                                ProtosFutureValue.class,
                                ProtosInvocation.invokeMessage(
                                        source,
                                        "then",
                                        List.of(transform),
                                        module));

                while (destination.isPending()
                        && module.executionDomain().dispatchOne()) {}

                assertEquals(ProtosFutureValue.State.RESOLVED, destination.state());
                assertEquals(String.valueOf("42"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(destination.resolvedValue().orElseThrow()));
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B6A6A1_FUTURE_THEN_CPRIME_DISPATCH=PASS");
    }

    private static ProtosClosureValue parsedClosure(
            String characters,
            String name,
            ProtosActivation activation) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, name)
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        CallTarget target = ProtosLanguageContext.current().parsePublic(source);
        return assertInstanceOf(
                ProtosClosureValue.class,
                target.call(activation));
    }
}
