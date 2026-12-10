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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.ContinuationRootNode;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.frame.FrameInstance;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

final class ProtosPerf006C3DParallelBytecodeRematerializationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final String WORKER_SOURCE =
            "(x, probe) => {\n"
                    + "    probe(context)\n"
                    + "    x\n"
                    + "}";

    /** Test-only record of one observed worker execution inside P. */
    private record Observation(
            ProtosLanguageContext languageContext,
            ProtosBytecodeRootNode root,
            ProtosActivation activation,
            ProtosClosureValue invoked,
            Object guestContext) {}

    @Test
    void hostedParallelClosureReusesCompatibleLanguageExecutableWithoutSharingInvocationState()
            throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        try (ProtosHostedExecutionTestFixture fixture =
                ProtosHostedExecutionTestFixture.open(prelude)) {
            assertTrue(
                    fixture.process().executionHostForRuntime().isPresent(),
                    "hosted Process must expose its retained execution host");

            // 6.1: a source-backed Closure prepared by the owning Process language.
            ProtosClosureValue sourceClosure =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            fixture.evaluatePersistent(
                                    "<perf006-c3d-reuse-worker>", WORKER_SOURCE));
            ProtosClosureExecutionPlan sourcePlan =
                    sourceClosure.preparedExecutionPlanOrNullForRuntime();
            assertNotNull(sourcePlan, "source Closure must carry a prepared plan");
            ProtosLanguageContext owningContext =
                    fixture.callEntered(ProtosLanguageContext::current);
            ProtosLanguage language = owningContext.languageForRuntime();
            assertSame(language, sourcePlan.languageForRuntime());
            assertTrue(sourcePlan.admissibleForCurrentStandardPublication());
            ProtosBytecodeRootNode sourceRoot = sourcePlan.bytecodeActivationRootForTesting();
            RootCallTarget sourceTarget = sourcePlan.bytecodeActivationTargetForComposition();
            ProtosClosureExecutionPlan.Template sourceTemplate = sourcePlan.templateForRuntime();
            Object sourceEnvironment = sourceClosure.capturedLexicalEnvironmentForRuntime();
            assertNotNull(sourceRoot);
            assertNotNull(sourceTarget);
            assertNotNull(sourceTemplate);
            assertSame(sourceRoot, sourceTarget.getRootNode());

            ProtosActivation caller = fixture.activation();
            caller.context().createLocalSlot("perf006C3DWorker", sourceClosure);

            // 6.2: a native probe observing the active worker execution.
            ConcurrentLinkedQueue<Observation> observations = new ConcurrentLinkedQueue<>();
            Object workerDefinition = sourceClosure.definition();
            caller.context()
                    .createLocalSlot(
                            "perf006C3DProbe",
                            ProtosClosureValue.externalClosure(
                                    (activation, supplied) -> {
                                        Observation observed =
                                                observeWorker(
                                                        workerDefinition,
                                                        supplied.isEmpty()
                                                                ? null
                                                                : supplied.get(0));
                                        if (observed != null) {
                                            observations.add(observed);
                                        }
                                        return ProtosNullValue.INSTANCE;
                                    }));

            // 6.3: two real P invocations of the same source Closure.
            ProtosFutureValue first =
                    assertInstanceOf(
                            ProtosFutureValue.class,
                            fixture.evaluatePersistent(
                                    "<perf006-c3d-reuse-first>",
                                    "perf006C3DWorker.parallel(42, perf006C3DProbe)"));
            awaitResolved(fixture, first, "42");
            ProtosFutureValue second =
                    assertInstanceOf(
                            ProtosFutureValue.class,
                            fixture.evaluatePersistent(
                                    "<perf006-c3d-reuse-second>",
                                    "perf006C3DWorker.parallel(43, perf006C3DProbe)"));
            awaitResolved(fixture, second, "43");

            assertEquals(2, observations.size(), "each P execution observes the worker once");
            Observation[] observed = observations.toArray(new Observation[0]);
            for (Observation observation : observed) {
                assertSame(owningContext, observation.languageContext(),
                        "P must enter the owning Process language Context");
                assertSame(sourceRoot, observation.root(),
                        "P must execute the original prepared source root");
                assertSame(sourceTarget, observation.root().getCallTarget(),
                        "P must execute the original prepared activation target");
                ProtosClosureValue invoked = observation.invoked();
                assertNotSame(sourceClosure, invoked,
                        "P must invoke a semantic projection, not the caller Closure");
                assertSame(workerDefinition, invoked.definition());
                assertSame(sourcePlan, invoked.preparedExecutionPlanOrNullForRuntime(),
                        "P must reuse the language-owned prepared plan");
                assertNotSame(sourceEnvironment, invoked.capturedLexicalEnvironmentForRuntime(),
                        "P must not share the caller lexical environment");
                assertNotSame(caller, observation.activation());
            }
            assertNotSame(observed[0].invoked(), observed[1].invoked());
            assertNotSame(observed[0].activation(), observed[1].activation());
            assertNotNull(observed[0].guestContext());
            assertNotNull(observed[1].guestContext());
            assertNotSame(observed[0].guestContext(), observed[1].guestContext());
            assertNotSame(
                    observed[0].activation().executionDomain(),
                    observed[1].activation().executionDomain());

            assertSame(sourcePlan, sourceClosure.preparedExecutionPlanOrNullForRuntime());
            assertSame(sourceEnvironment, sourceClosure.capturedLexicalEnvironmentForRuntime());

            // 6.4: reusing the language-owned plan avoids a projection.
            fixture.callEntered(
                    () -> {
                        boolean[] semanticRecords = new boolean[1];
                        List<Object> captured =
                                ProtosParallelRuntime.captureValuesForTesting(
                                        List.of(sourceClosure),
                                        fixture.activation(),
                                        semanticRecords);
                        ProtosClosureValue projected =
                                assertInstanceOf(ProtosClosureValue.class, captured.get(0));
                        assertNotSame(sourceClosure, projected);
                        assertSame(workerDefinition, projected.definition());
                        assertNull(projected.preparedExecutionPlanOrNullForRuntime(),
                                "P projection must not eagerly prepare a physical plan");
                        ProtosLanguage entered =
                                ProtosLanguageContext.current().languageForRuntime();
                        assertSame(language, entered);
                        int projections = entered.projectedBytecodeExecutionPlanCountForTesting();
                        ProtosClosureExecutionPlan reused =
                                projected.executionPlanForRuntimeInvocation();
                        assertSame(sourcePlan, reused);
                        assertSame(sourceTarget, reused.bytecodeActivationTargetForComposition());
                        assertEquals(projections,
                                entered.projectedBytecodeExecutionPlanCountForTesting(),
                                "same-language reuse must not project a new plan");
                        return null;
                    });

            System.out.println("PERF006_C3D_P_BYTECODE_REMATERIALIZATION=PASS");
            System.out.println("PERF006_C3D_SAME_LANGUAGE_EXECUTABLE_REUSE=PASS");
            System.out.println("PERF006_C3D_INDEPENDENT_INVOCATION_STATE=PASS");
            System.out.println("PERF006_C3D_AST_REPLAY_FALLBACK=NO");
        }
    }

    @Test
    void foreignEngineParallelClosureProjectsIntoDestinationLanguage() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        try (ProtosHostedExecutionTestFixture source =
                        ProtosHostedExecutionTestFixture.open(prelude);
                ProtosHostedExecutionTestFixture destination =
                        ProtosHostedExecutionTestFixture.open(prelude)) {
            ProtosClosureValue sourceClosure =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            source.evaluatePersistent(
                                    "<perf006-c3d-foreign-worker>", WORKER_SOURCE));
            ProtosClosureExecutionPlan sourcePlan =
                    sourceClosure.preparedExecutionPlanOrNullForRuntime();
            assertNotNull(sourcePlan, "source Closure must carry a prepared plan");
            ProtosLanguage sourceLanguage =
                    source.callEntered(() -> ProtosLanguageContext.current().languageForRuntime());
            ProtosLanguage destinationLanguage =
                    destination.callEntered(
                            () -> ProtosLanguageContext.current().languageForRuntime());
            assertNotSame(sourceLanguage, destinationLanguage,
                    "each fixture owns its own Engine and language");
            assertSame(sourceLanguage, sourcePlan.languageForRuntime());
            ProtosBytecodeRootNode sourceRoot = sourcePlan.bytecodeActivationRootForTesting();
            RootCallTarget sourceTarget = sourcePlan.bytecodeActivationTargetForComposition();

            // A fresh deferred P projection captured in the source Process; never
            // materialized there.
            ProtosClosureValue projected =
                    source.callEntered(
                            () -> {
                                boolean[] semanticRecords = new boolean[1];
                                return assertInstanceOf(
                                        ProtosClosureValue.class,
                                        ProtosParallelRuntime.captureValuesForTesting(
                                                        List.of(sourceClosure),
                                                        source.activation(),
                                                        semanticRecords)
                                                .get(0));
                            });
            assertNull(projected.preparedExecutionPlanOrNullForRuntime());

            destination.callEntered(
                    () -> {
                        ProtosClosureExecutionPlan destinationPlan =
                                projected.executionPlanForRuntimeInvocation();
                        assertSame(destinationLanguage, destinationPlan.languageForRuntime());
                        assertNotSame(sourcePlan, destinationPlan);
                        assertNotSame(sourceRoot, destinationPlan.bytecodeActivationRootForTesting());
                        assertNotSame(sourceTarget,
                                destinationPlan.bytecodeActivationTargetForComposition());
                        assertSame(sourcePlan.templateForRuntime(),
                                destinationPlan.templateForRuntime());
                        assertSame(sourcePlan.definitionForRuntime(),
                                destinationPlan.definitionForRuntime());
                        assertTrue(destinationPlan.admissibleForCurrentStandardPublication());
                        assertSame(destinationPlan, projected.executionPlanForRuntimeInvocation());
                        assertSame(destinationPlan, projected.preparedExecutionPlanOrNullForRuntime());

                        ProtosClosureExecutionPlan effective =
                                ProtosClosureCallPreparation.effectiveExecutionPlan(
                                        sourceClosure, destinationLanguage);
                        assertSame(destinationLanguage, effective.languageForRuntime());
                        assertNotSame(sourcePlan, effective);
                        assertNotSame(sourceTarget, effective.bytecodeActivationTargetForComposition());
                        return null;
                    });

            assertSame(sourcePlan, sourceClosure.preparedExecutionPlanOrNullForRuntime());
            assertSame(sourceRoot, sourcePlan.bytecodeActivationRootForTesting());
            assertSame(sourceTarget, sourcePlan.bytecodeActivationTargetForComposition());
            assertSame(sourceLanguage, sourcePlan.languageForRuntime());

            System.out.println("PERF006_C3D_FOREIGN_ENGINE_PROJECTION=PASS");
        }
    }

    /*
     * Locates the active worker invocation by its source definition identity,
     * never by the expected physical target, so an incorrectly rematerialized
     * target remains observable. Normalization follows
     * ProtosI115BDeferredCallerTest.innermostSourceActivation().
     */
    private static Observation observeWorker(Object workerDefinition, Object guestContext) {
        ProtosLanguageContext languageContext = ProtosLanguageContext.current();
        return Truffle.getRuntime().iterateFrames(
                instance -> {
                    Frame frame = instance.getFrame(FrameInstance.FrameAccess.READ_ONLY);
                    var root = ((RootCallTarget) instance.getCallTarget()).getRootNode();
                    if (root instanceof ContinuationRootNode continuation) {
                        root = (ProtosBytecodeRootNode) continuation.getSourceRootNode();
                    }
                    if (!(root instanceof ProtosBytecodeRootNode semantic)
                            || !semantic.isSemanticActivationRoot()) {
                        return null;
                    }
                    Frame sourceFrame = frame;
                    if (frame.getFrameDescriptor() != semantic.getFrameDescriptor()) {
                        sourceFrame = null;
                        for (Object argument : frame.getArguments()) {
                            if (argument instanceof Frame candidate
                                    && candidate.getFrameDescriptor()
                                            == semantic.getFrameDescriptor()) {
                                sourceFrame = candidate;
                                break;
                            }
                        }
                        if (sourceFrame == null) {
                            return null;
                        }
                    }
                    ProtosActivation activation = ProtosFrameArguments.activation(sourceFrame);
                    ProtosClosureValue invoked =
                            activation == null ? null : activation.invokedClosureOrNullForRuntime();
                    if (invoked == null || invoked.definition() != workerDefinition) {
                        return null;
                    }
                    return new Observation(
                            languageContext, semantic, activation, invoked, guestContext);
                });
    }

    private static void awaitResolved(
            ProtosHostedExecutionTestFixture fixture,
            ProtosFutureValue future,
            String expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (future.isPending() && System.nanoTime() < deadline) {
            fixture.callEntered(
                    () -> {
                        fixture.activation().executionDomain().dispatchUntilIdle();
                        return null;
                    });
            Thread.onSpinWait();
        }
        assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
        assertEquals(
                expected,
                ProtosNumericValueSupport.integerDecimalText(
                        future.resolvedValue().orElseThrow()));
    }
}
