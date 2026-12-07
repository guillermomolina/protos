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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ProtosAPlusExecutionProjectionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    /*
     * PLAT084-C: the globally published Object methods retain only their inert definition
     * template. An unentered invocation runs through a bounded temporary host whose language
     * resolves its own executable; nothing is installed back into the published Closure.
     */
    @Test
    void sharedRootSourceClosureKeepsStagedDirectFallbackUntilA4B3() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosClosureValue init = rootClosure("init");
        ProtosClosureExecutionPlan.Template template = init.executionTemplateOrNullForRuntime();
        ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());

        assertFalse(ProtosPolyglotExecutionContext.hasEnteredContextForRuntime());
        assertTrue(init.isPublishedWithoutPhysicalPlanForRuntime());
        assertTrue(rootClosure("==").isPublishedWithoutPhysicalPlanForRuntime());
        assertTrue(rootClosure("match").isPublishedWithoutPhysicalPlanForRuntime());
        ProtosClosureValue boundInit =
                (ProtosClosureValue)
                        ProtosValueLookup.readMember(receiver, "init", prelude).orElseThrow();
        assertTrue(boundInit.isPublishedWithoutPhysicalPlanForRuntime());
        assertSame(template, boundInit.executionTemplateOrNullForRuntime());
        assertSame(
                receiver,
                ProtosInvocation.invokeMessage(
                        receiver,
                        "init",
                        List.of(),
                        prelude.newModuleActivation()));
        assertSame(template, init.executionTemplateOrNullForRuntime());
        assertNull(init.preparedExecutionPlanOrNullForRuntime());
    }

    @Test
    void unenteredComposedCallOfContextLocalClosureRejectsProjection() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosClosureValue init = rootClosure("init");

        assertFalse(ProtosPolyglotExecutionContext.hasEnteredContextForRuntime());
        assertTrue(init.isPublishedWithoutPhysicalPlanForRuntime());
        UnsupportedOperationException failure =
                assertThrows(
                        UnsupportedOperationException.class,
                        () ->
                                // I115: the call is made by the shared dispatcher.
                                ProtosCallRequest.call(
                                                init, new Object[0], prelude.newModuleActivation())
                                        .callUncached());
        assertSame(UnsupportedOperationException.class, failure.getClass());
        assertEquals(
                "a published source Closure requires an entered Protos Context",
                failure.getMessage());
    }

    @Test
    void enteredContextPreparedInvocationExecutesSharedRootClosureThroughBytecode()
            throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosClosureValue match = rootClosure("match");

        ProtosObjectValue receiver =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        receiver.createLocalSlot(
                "==",
                ProtosClosureValue.nativeClosure(
                        (activation, supplied) -> Boolean.TRUE));

        ProtosObjectValue argument =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosActivation caller = prelude.newModuleActivation();

        try (ProtosPolyglotExecutionContext context =
                ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream())) {
            Object result =
                    context.callEntered(
                            () -> {
                                // I115: GetMethod selection, then the shared dispatcher.
                                ProtosCallRequest prepared =
                                        ProtosCallRequest.send(
                                                receiver, "match", caller, new Object[] {argument});
                                ProtosBoundMethod method =
                                        assertInstanceOf(
                                                ProtosBoundMethod.class, prepared.callable());
                                assertFalse(method.callable().nativeBody().isPresent());

                                return prepared.callUncached();
                            });

            assertSame(Boolean.TRUE, result);
        }

        assertSame(match, rootClosure("match"));
    }

    @Test
    void twoProcessContextsProjectOneSharedRootClosureThroughBytecodeAndOverlap()
            throws Exception {
        ProtosPrelude firstPrelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosPrelude secondPrelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosClosureValue match = rootClosure("match");
        ProtosClosureExecutionPlan.Template template = match.executionTemplateOrNullForRuntime();
        ProtosProcessRuntime firstProcess =
                new ProtosProcessRuntime(firstPrelude.actorRefPrototypeForRuntime());
        ProtosProcessRuntime secondProcess =
                new ProtosProcessRuntime(secondPrelude.actorRefPrototypeForRuntime());
        CountDownLatch bothInEquality = new CountDownLatch(2);
        CountDownLatch releaseEquality = new CountDownLatch(1);
        ExecutorService carriers = Executors.newFixedThreadPool(2);

        try (ProtosPolyglotRuntimeHost host = ProtosPolyglotRuntimeHost.open()) {
            try {
                ProtosPolyglotProcessContext firstContext = host(host, firstProcess);
            ProtosPolyglotProcessContext secondContext = host(host, secondProcess);
            ProtosLanguageContext firstLanguageContext =
                    firstContext.currentLanguageContextForTesting();
            ProtosLanguageContext secondLanguageContext =
                    secondContext.currentLanguageContextForTesting();

            assertNotSame(firstLanguageContext, secondLanguageContext);
            // PLAT084-C: compatible Contexts of one explicit Engine share the language.
            assertSame(
                    firstLanguageContext.languageForTesting(),
                    secondLanguageContext.languageForTesting());

            ProtosObjectValue firstReceiver = blockingEqualityReceiver(bothInEquality, releaseEquality);
            ProtosObjectValue secondReceiver = blockingEqualityReceiver(bothInEquality, releaseEquality);

            Future<Object> first =
                    carriers.submit(
                            () ->
                                    firstContext.callForRuntime(
                                            () -> invokeMatch(firstPrelude, firstReceiver)));
            Future<Object> second =
                    carriers.submit(
                            () ->
                                    secondContext.callForRuntime(
                                            () -> invokeMatch(secondPrelude, secondReceiver)));

            assertTrue(
                    bothInEquality.await(10, TimeUnit.SECONDS),
                    "both Process Contexts must overlap inside the shared source-backed behavior");
            releaseEquality.countDown();
            assertSame(Boolean.TRUE, first.get(10, TimeUnit.SECONDS));
            assertSame(Boolean.TRUE, second.get(10, TimeUnit.SECONDS));

            // One language-owned executable of Object.match serves both Contexts.
            assertEquals(
                    1,
                    firstLanguageContext
                            .projectedBytecodeExecutionPlanCountForTesting());
            assertSame(
                    firstLanguageContext.languageForTesting().executionPlanForTemplate(template),
                    secondLanguageContext.languageForTesting().executionPlanForTemplate(template));
            assertEquals(
                    1,
                    secondLanguageContext
                            .projectedBytecodeExecutionPlanCountForTesting());
            assertSame(template, match.executionTemplateOrNullForRuntime());
            assertNull(match.preparedExecutionPlanOrNullForRuntime());
            } finally {
                releaseEquality.countDown();
                carriers.shutdownNow();
                terminate(firstProcess);
                terminate(secondProcess);
            }
        }
    }

    /*
     * Repeated sends of match from one compiled guest site select the shared
     * root Object.match source Closure, inherited by receivers sharing a
     * Shape and parent and by SmallInteger receivers of the observing
     * Prelude. Each entered Context executes its own projection of that
     * Closure, created by the selected send itself; the actual receiver is
     * bound and its custom equality result is returned unchanged.
     */
    private static final String SELECTED_MATCH_PROGRAM =
            """
            EqBase: { equalTo: (other) => [this, other] }
            Eq: EqBase.alias("equalTo", "==")
            a: Eq()
            b: Eq()
            probe: (pattern, subject) => pattern.match(subject)
            state: { mismatches: 0 }
            rounds: [1, 2, 3, 4]
            rounds.each((round) => {
                ra: probe(a, round)
                rb: probe(b, round)
                ((ra[0] === a) && (ra[1] == round) && (rb[0] === b) && (rb[1] == round) &&
                        probe(round, round) && (probe(round, round + 1) == false))
                    .ifFalse(() => { state.mismatches = state.mismatches + 1 })
            })
            state.mismatches == 0
            """;

    @Test
    void selectedInheritedSourceMethodExecutesEachEnteredContextProjection() throws Exception {
        ProtosClosureValue match = rootClosure("match");
        ProtosClosureExecutionPlan.Template template = match.executionTemplateOrNullForRuntime();
        assertTrue(match.isPublishedWithoutPhysicalPlanForRuntime());
        ProtosClosureExecutionPlan[] projections = new ProtosClosureExecutionPlan[2];
        for (int index = 0; index < projections.length; index++) {
            ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
            ProtosActivation module = prelude.newModuleActivation();
            int slot = index;
            try (ProtosPolyglotExecutionContext context =
                    ProtosPolyglotExecutionContext.open(
                            InputStream.nullInputStream(),
                            OutputStream.nullOutputStream(),
                            OutputStream.nullOutputStream())) {
                Object result =
                        context.callEntered(
                                () -> {
                                    Object outcome =
                                            ProtosTestExecutionSupport.evaluate(
                                                    SELECTED_MATCH_PROGRAM, module);
                                    ProtosLanguageContext languageContext =
                                            ProtosLanguageContext.current();
                                    int before =
                                            languageContext
                                                    .projectedBytecodeExecutionPlanCountForTesting();
                                    assertTrue(before >= 1, "the selected send projected Object.match");
                                    projections[slot] =
                                            languageContext
                                                    .languageForRuntime()
                                                    .executionPlanForTemplate(template);
                                    assertEquals(
                                            before,
                                            languageContext
                                                    .projectedBytecodeExecutionPlanCountForTesting(),
                                            "Object.match was projected by the selected send itself");
                                    return outcome;
                                });
                assertSame(Boolean.TRUE, result);
            }
        }
        // Each implicit Engine is distinct: distinct Engines never share an executable target.
        assertSame(template, projections[0].templateForRuntime());
        assertNotSame(projections[0], projections[1], "each Engine keeps its own projection");
        assertNotSame(
                projections[0].bytecodeActivationTargetForComposition(),
                projections[1].bytecodeActivationTargetForComposition());
        assertSame(template, match.executionTemplateOrNullForRuntime());
    }

    // D241-B / I148, PLAT084-C: the private source Filesystem open method stays local to its Core
    // installation and keeps its prepared plan. A Core installed through a temporary bootstrap
    // host is projected into each hosting language by its inert template.
    @Test
    void privateFilesystemOpenMethodProjectsPerProcessContext() throws Exception {
        ProtosPrelude firstPrelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosPrelude secondPrelude = new ProtosCoreBootstrap().bootstrap(CORE);
        for (ProtosPrelude prelude : List.of(firstPrelude, secondPrelude)) {
            ProtosClosureValue method = prelude.filesystemOpenMethodForRuntime();
            assertTrue(method.hasSourceExecutableDefinitionForRuntime());
            assertNotNull(method.definitionMetadataForRuntime());
            assertNotNull(method.executionTemplateOrNullForRuntime());
            assertTrue(method.executionPlan().isPresent());
            assertTrue(method.nativeBody().isEmpty());
            assertFalse(method.isPublishedWithoutPhysicalPlanForRuntime());
            ProtosObjectValue filesystem = new ProtosObjectValue(ProtosObjectValue.rootObject());
            assertFalse(
                    method.bindMethod(filesystem, filesystem)
                            .isPublishedWithoutPhysicalPlanForRuntime());
        }
        ProtosClosureExecutionPlan firstTemplate =
                firstPrelude.filesystemOpenMethodForRuntime().executionPlan().orElseThrow();
        ProtosClosureExecutionPlan secondTemplate =
                secondPrelude.filesystemOpenMethodForRuntime().executionPlan().orElseThrow();
        ProtosProcessRuntime firstProcess =
                new ProtosProcessRuntime(firstPrelude.actorRefPrototypeForRuntime());
        ProtosProcessRuntime secondProcess =
                new ProtosProcessRuntime(secondPrelude.actorRefPrototypeForRuntime());

        try (ProtosPolyglotRuntimeHost host = ProtosPolyglotRuntimeHost.open()) {
            try {
                ProtosPolyglotProcessContext firstContext = host(host, firstProcess);
                ProtosPolyglotProcessContext secondContext = host(host, secondProcess);
                ProtosLanguageContext firstLanguageContext =
                        firstContext.currentLanguageContextForTesting();
                ProtosLanguageContext secondLanguageContext =
                        secondContext.currentLanguageContextForTesting();
                assertNotSame(firstLanguageContext, secondLanguageContext);

                assertInvalidOpen(
                        firstPrelude, firstContext.callForRuntime(() -> invokeOpen(firstPrelude)));
                assertInvalidOpen(
                        secondPrelude,
                        secondContext.callForRuntime(() -> invokeOpen(secondPrelude)));

                // The shared language already owns the projection of each installation's foreign
                // open template: looking it up again is a hit that adds no projection, and the two
                // independently emitted definitions keep distinct projections.
                ProtosClosureExecutionPlan firstProjection =
                        projectedPlan(firstLanguageContext, firstPrelude, firstTemplate);
                ProtosClosureExecutionPlan secondProjection =
                        projectedPlan(secondLanguageContext, secondPrelude, secondTemplate);
                assertNotSame(firstProjection, secondProjection);
                assertNotSame(firstTemplate, firstProjection);
                assertNotSame(secondTemplate, secondProjection);
                assertSame(
                        firstTemplate,
                        firstPrelude.filesystemOpenMethodForRuntime().executionPlan().orElseThrow());
                assertSame(
                        secondTemplate,
                        secondPrelude.filesystemOpenMethodForRuntime().executionPlan().orElseThrow());
            } finally {
                terminate(firstProcess);
                terminate(secondProcess);
            }
        }
    }

    private static ProtosClosureExecutionPlan projectedPlan(
            ProtosLanguageContext languageContext,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan template) {
        int before = languageContext.projectedBytecodeExecutionPlanCountForTesting();
        ProtosClosureExecutionPlan projection =
                languageContext.bytecodeExecutionPlanForDefinition(
                        prelude.filesystemOpenMethodForRuntime().definition(), template);
        assertEquals(
                before,
                languageContext.projectedBytecodeExecutionPlanCountForTesting(),
                "the open template was projected by the invocation itself");
        return projection;
    }

    /* An open admitted by the signature that fails on a non-Path value before any backend use. */
    private static Object invokeOpen(ProtosPrelude prelude) {
        assertTrue(ProtosPolyglotExecutionContext.hasEnteredContextForRuntime());
        ProtosActivation caller = prelude.newModuleActivation();
        ProtosObjectValue filesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(),
                        caller,
                        (path, options, completion) -> {
                            throw new AssertionError("backend reached for an invalid Path");
                        });
        return ProtosInvocation.invokeMessage(
                filesystem,
                "open",
                List.of(new ProtosObjectValue(ProtosObjectValue.rootObject())),
                caller);
    }

    private static void assertInvalidOpen(ProtosPrelude prelude, Object result) {
        com.guillermomolina.protos.runtime.ProtosFutureValue future =
                assertInstanceOf(com.guillermomolina.protos.runtime.ProtosFutureValue.class, result);
        assertEquals(com.guillermomolina.protos.runtime.ProtosFutureValue.State.FAILED, future.state());
        assertSame(
                prelude.bindings().readLocalSlot("InvalidIOArgument").orElseThrow(),
                future.failedError().orElseThrow().parent().orElseThrow());
    }

    private static ProtosObjectValue blockingEqualityReceiver(
            CountDownLatch bothInEquality, CountDownLatch releaseEquality) {
        ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
        receiver.createLocalSlot(
                "==",
                ProtosClosureValue.nativeClosure(
                        (activation, supplied) -> {
                            bothInEquality.countDown();
                            try {
                                if (!releaseEquality.await(10, TimeUnit.SECONDS)) {
                                    throw new AssertionError("peer Process Context did not reach equality");
                                }
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(interrupted);
                            }
                            return Boolean.TRUE;
                        }));
        return receiver;
    }

    private static Object invokeMatch(ProtosPrelude prelude, ProtosObjectValue receiver) {
        assertTrue(ProtosPolyglotExecutionContext.hasEnteredContextForRuntime());
        ProtosActivation caller = prelude.newModuleActivation();
        return ProtosInvocation.invokeMessage(
                receiver,
                "match",
                List.of(new ProtosObjectValue(ProtosObjectValue.rootObject())),
                caller);
    }

    private static ProtosClosureValue rootClosure(String selector) {
        Object value =
                ProtosObjectValue.rootObject()
                        .readLocalSlot(selector)
                        .orElseThrow();
        if (!(value instanceof ProtosClosureValue closure)) {
            throw new AssertionError("Object." + selector + " is not a Closure");
        }
        return closure;
    }

    private static ProtosPolyglotProcessContext host(
            ProtosPolyglotRuntimeHost host, ProtosProcessRuntime process) {
        return host.hostProcess(
                process,
                InputStream.nullInputStream(),
                OutputStream.nullOutputStream(),
                OutputStream.nullOutputStream());
    }

    private static void terminate(ProtosProcessRuntime process) {
        if (process.lifecycleState() == ProtosProcessRuntime.LifecycleState.RUNNING) {
            process.requestTerminationForRuntime();
        }
    }
}
