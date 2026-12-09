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
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.oracle.truffle.api.debug.Breakpoint;
import com.oracle.truffle.api.debug.DebugScope;
import com.oracle.truffle.api.debug.DebugValue;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.SourceElement;
import com.oracle.truffle.api.debug.StepConfig;
import com.oracle.truffle.api.debug.SuspendAnchor;
import com.oracle.truffle.api.debug.SuspendedEvent;
import com.oracle.truffle.api.source.Source;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.graalvm.polyglot.Instrument;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ProtosI026EDebuggerIntegrationTest {
    private static final long TIMEOUT_SECONDS = 5L;

    @Test
    void realDebuggerSessionReadsTheActivationNativeScope() throws Exception {
        Source source = source("marker\n0", "i026-e2-single.protos");
        ProtosActivation activation = activationWithMarker("single");
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        AtomicReference<String> observedMarker = new AtomicReference<>();
        AtomicInteger callbacks = new AtomicInteger();

        try (ProtosPolyglotExecutionContext polyglot = open()) {
            Debugger debugger = debugger(polyglot);
            try (DebuggerSession session =
                    debugger.startSession(
                            event -> {
                                try {
                                    callbacks.incrementAndGet();
                                    assertEquals(
                                            1,
                                            event.getSourceSection().getStartLine(),
                                            "breakpoint must suspend at the Protos statement");
                                    DebugScope scope = event.getTopStackFrame().getScope();
                                    assertNotNull(scope, "debugger frame must expose the E1 scope");
                                    assertEquals("scope", scope.getName());
                                    assertNull(
                                            scope.getParent(),
                                            "PLAT015 baseline has no scope-parent hierarchy");
                                    assertNull(
                                            scope.getReceiver(),
                                            "PLAT015 baseline invents no named receiver");
                                    DebugValue marker = scope.getDeclaredValue("marker");
                                    assertNotNull(marker, "activation-local marker must be visible");
                                    observedMarker.set(marker.toDisplayString());
                                } catch (Throwable failure) {
                                    callbackFailure.compareAndSet(null, failure);
                                } finally {
                                    event.prepareContinue();
                                }
                            })) {
                assertNull(
                        polyglot.callEntered(
                                () -> session.getTopScope(ProtosLanguage.ID)),
                        "Protos must not gain an artificial language top scope");

                session.install(Breakpoint.newBuilder(source).lineIs(1).build());

                ProtosExecutionOutcome outcome = polyglot.execute(source, activation);
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            }
        }

        rethrowCallbackFailure(callbackFailure);
        assertEquals(1, callbacks.get(), "exactly one source breakpoint must suspend");
        assertEquals("single", observedMarker.get());
    }

    @Test
    void firstRootSuspensionReadsOriginalLocalsBeforeGeneratedRangePublication() throws Exception {
        Source definition = source("""
                run: (argument) => {
                    earlyLocal: null
                    saved: context
                    saved.removeSlot("earlyLocal")
                    earlyLocal: argument
                    saved
                }
                """, "debugger-first-root-range.protos");
        ProtosActivation module = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core")).newModuleActivation();
        ProtosObjectValue outer = new ProtosObjectValue(ProtosObjectValue.rootObject());
        module.context().createLocalSlot("outerIdentity", outer);
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        AtomicReference<ProtosActivation> observed = new AtomicReference<>();
        AtomicReference<Object> authority = new AtomicReference<>();
        AtomicInteger before = new AtomicInteger();
        AtomicInteger after = new AtomicInteger();
        StepConfig roots = StepConfig.newBuilder().sourceElements(SourceElement.ROOT)
                .suspendAnchors(SourceElement.ROOT, SuspendAnchor.BEFORE, SuspendAnchor.AFTER).build();
        try (ProtosPolyglotExecutionContext polyglot = open()) {
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, polyglot.execute(definition, module).state());
            ProtosClosureValue closure = (ProtosClosureValue) module.context().readLocalSlot("run").orElseThrow();
            ProtosBytecodeRootNode root = polyglot.callEntered(() ->
                    closure.executionPlan().orElseThrow().bytecodeActivationRootForTesting());
            assertNull(root.lexicalFrameRangeOrNull());
            ProtosActivation invocation = ProtosActivation.forClosureInvocation(
                    closure, List.of(ProtosNullValue.INSTANCE),
                    module.prelude().orElseThrow(), module.actorModuleState(),
                    module.currentModuleKey().orElse(null), module.executionDomain());
            try (DebuggerSession session = debugger(polyglot).startSession(event -> {
                try {
                    if (event.getSourceSection().getSource().equals(definition)) {
                        DebugScope scope = event.getTopStackFrame().getScope();
                        assertNotNull(scope);
                        ProtosActivation activation = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(frame -> {
                            if (frame.getCallTarget() != root.getCallTarget()) {
                                return null;
                            }
                            return ProtosFrameArguments.activation(frame.getFrame(
                                    com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_WRITE));
                        });
                        assertNotNull(activation);
                        DebugValue marker = scope.getDeclaredValue("outerIdentity");
                        assertNotNull(marker);
                        assertSame(outer, marker.getRawValue(ProtosLanguage.class));
                        assertFalse(marker.isWritable(), "the early scope provides no mutation route");
                        for (DebugValue value : scope.getDeclaredValues()) {
                            assertFalse(value.isWritable());
                            assertFalse(value.getName().startsWith("inlineCallback"));
                            assertFalse(value.getName().startsWith("freeCell:"));
                            assertFalse(value.getName().startsWith("default"));
                        }
                        if (event.getSuspendAnchor() == SuspendAnchor.BEFORE) {
                            before.incrementAndGet();
                            assertNull(root.lexicalFrameRangeOrNull());
                            assertNull(scope.getDeclaredValue("argument"));
                            assertNull(scope.getDeclaredValue("earlyLocal"));
                            assertNull(scope.getDeclaredValue("saved"));
                            observed.set(activation);
                            authority.set(activation.publishedClosureLexicalAuthorityForRuntime());
                            assertNotNull(authority.get());
                            // Reflective root reads need no published range: unestablished
                            // declared bindings are ABSENT in the original frame.
                            var early = activation.publishedClosureLexicalAuthorityForRuntime();
                            for (String name : List.of("argument", "earlyLocal", "saved")) {
                                assertFalse(early.containsBinding(name), name);
                                assertTrue(early.readBinding(name).isEmpty(), name);
                            }
                            assertTrue(early.bindingsSnapshot().isEmpty());
                        } else {
                            after.incrementAndGet();
                            assertNotNull(root.lexicalFrameRangeOrNull());
                            assertSame(observed.get(), activation);
                            assertSame(authority.get(), activation.publishedClosureLexicalAuthorityForRuntime());
                            assertTrue(scope.getDeclaredValue("earlyLocal").isNull());
                            var established = activation.publishedClosureLexicalAuthorityForRuntime();
                            assertSame(ProtosNullValue.INSTANCE,
                                    established.readBinding("argument").orElseThrow());
                            assertSame(ProtosNullValue.INSTANCE,
                                    established.readBinding("earlyLocal").orElseThrow());
                            assertSame(activation.context(), established.readBinding("saved").orElseThrow());
                            assertSame(activation.context(), activation.context().readLocalSlot("saved").orElseThrow());
                        }
                    }
                } catch (Throwable failure) {
                    callbackFailure.compareAndSet(null, failure);
                } finally {
                    event.prepareStepInto(roots);
                }
            }, SourceElement.ROOT)) {
                session.suspendNextExecution();
                Object result = polyglot.callEntered(() ->
                        closure.executionPlan().orElseThrow()
                                .executeBytecodeActivationForTesting(invocation));
                assertSame(invocation.context(), result);
            }
        }
        rethrowCallbackFailure(callbackFailure);
        assertEquals(1, before.get());
        assertEquals(1, after.get());
        assertSame(authority.get(), observed.get().publishedClosureLexicalAuthorityForRuntime());
    }

    @Test
    void closureScopesReadExactFramesAcrossCapturePresenceAndRecreation() throws Exception {
        Source program = source("""
                make: (seed) => {
                    captured: seed
                    (argument) => {
                        0
                        nullable: null
                        marker: argument
                        0
                        context.removeSlot("nullable")
                        0
                        nullable: null
                        0
                        captured + marker
                    }
                }
                first: make(10)
                second: make(20)
                first(1)
                second(2)
                """, "debugger-closure-presence.protos");
        ProtosActivation activation = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core")).newModuleActivation();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        List<String> captures = new ArrayList<>();
        List<String> arguments = new ArrayList<>();
        AtomicInteger stops = new AtomicInteger();
        try (ProtosPolyglotExecutionContext polyglot = open()) {
            try (DebuggerSession session = debugger(polyglot).startSession(event -> {
                try {
                    stops.incrementAndGet();
                    int line = event.getSourceSection().getStartLine();
                    DebugScope scope = event.getTopStackFrame().getScope();
                    assertNotNull(scope);
                    DebugValue argument = scope.getDeclaredValue("argument");
                    assertNotNull(argument, "the invocation's parameter is PRESENT");
                    DebugValue captured = scope.getDeclaredValue("captured");
                    assertNotNull(captured, "the original captured cell remains live");
                    if (line == 4) {
                        captures.add(captured.toDisplayString());
                        arguments.add(argument.toDisplayString());
                        assertNull(scope.getDeclaredValue("marker"));
                        assertNull(scope.getDeclaredValue("nullable"));
                    } else {
                        DebugValue marker = scope.getDeclaredValue("marker");
                        assertNotNull(marker);
                        assertEquals(argument.toDisplayString(), marker.toDisplayString());
                        DebugValue nullable = scope.getDeclaredValue("nullable");
                        if (line == 9) {
                            assertNull(nullable, "removal updates physical membership");
                        } else {
                            assertTrue(line == 7 || line == 11);
                            assertNotNull(nullable, "guest null is PRESENT, including after recreation");
                            assertTrue(nullable.isNull());
                        }
                    }
                } catch (Throwable failure) {
                    callbackFailure.compareAndSet(null, failure);
                } finally {
                    event.prepareContinue();
                }
            })) {
                for (int line : List.of(4, 7, 9, 11)) {
                    session.install(Breakpoint.newBuilder(program).lineIs(line).build());
                }
                ProtosExecutionOutcome outcome = polyglot.execute(program, activation);
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            }
        }
        rethrowCallbackFailure(callbackFailure);
        assertEquals(List.of("10", "20"), captures);
        assertEquals(List.of("1", "2"), arguments);
        assertEquals(8, stops.get());
    }

    @Test
    void numericCallbackScopeUsesTheCreatorOfItsExactCapturedCell() throws Exception {
        Source program = source("""
                run: (outerMarker) => {
                    total: 0
                    for(i, 0, 2) {
                        total = total + i
                    }
                    total
                }
                run(41)
                run(73)
                """, "debugger-numeric-creator-identity.protos");
        ProtosActivation activation = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core")).newModuleActivation();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        List<String> visits = new ArrayList<>();
        AtomicInteger afterLoop = new AtomicInteger();
        try (ProtosPolyglotExecutionContext polyglot = open()) {
            try (DebuggerSession session = debugger(polyglot).startSession(event -> {
                try {
                    DebugScope scope = event.getTopStackFrame().getScope();
                    assertNotNull(scope);
                    DebugValue marker = scope.getDeclaredValue("outerMarker");
                    assertNotNull(marker);
                    if (event.getSourceSection().getStartLine() == 4) {
                        DebugValue binder = scope.getDeclaredValue("i");
                        assertNotNull(binder);
                        visits.add(marker.toDisplayString() + ":" + binder.toDisplayString());
                    } else {
                        assertEquals(6, event.getSourceSection().getStartLine());
                        assertNull(scope.getDeclaredValue("i"));
                        afterLoop.incrementAndGet();
                    }
                } catch (Throwable failure) {
                    callbackFailure.compareAndSet(null, failure);
                } finally {
                    event.prepareContinue();
                }
            })) {
                session.install(Breakpoint.newBuilder(program).lineIs(4).build());
                session.install(Breakpoint.newBuilder(program).lineIs(6).build());
                assertEquals(ProtosExecutionOutcome.State.COMPLETED,
                        polyglot.execute(program, activation).state());
            }
        }
        rethrowCallbackFailure(callbackFailure);
        assertEquals(List.of("41:0", "41:1", "73:0", "73:1"), visits);
        assertEquals(2, afterLoop.get());
    }

    @Test
    void genericContextualForKeepsBinderInsideDebuggerCallbackScope()
            throws Exception {
        assertContextualForDebuggerScopes(
                "generic",
                "for(item in Array(5, 6))",
                "item",
                List.of("5", "6"),
                11);
    }

    @Test
    void numericContextualForKeepsBinderInsideDebuggerCallbackScope()
            throws Exception {
        assertContextualForDebuggerScopes(
                "numeric",
                "for(i, 0, 2)",
                "i",
                List.of("0", "1"),
                1);
    }

    @Test
    void steppedContextualForKeepsBinderInsideDebuggerCallbackScope()
            throws Exception {
        assertContextualForDebuggerScopes(
                "stepped",
                "for(i, 3, 1, -1)",
                "i",
                List.of("3", "2"),
                5);
    }

    private static void assertContextualForDebuggerScopes(
            String scenario,
            String header,
            String binder,
            List<String> expectedVisits,
            long expectedResult)
            throws Exception {
        String characters = "run: () => {\n"
                + "    outerMarker: 41\n"
                + "    total: 0\n"
                + "    " + header + " {\n"
                + "        total = total + " + binder + "\n"
                + "    }\n"
                + "    total\n"
                + "}\n"
                + "run()\n";

        Source program = source(
                characters, "aud022-for-" + scenario + ".protos");

        ProtosActivation activation = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"))
                .newModuleActivation();

        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        List<String> visits = new ArrayList<>();
        AtomicInteger afterLoop = new AtomicInteger();

        try (ProtosPolyglotExecutionContext polyglot = open()) {
            Debugger debugger = debugger(polyglot);

            try (DebuggerSession session =
                    debugger.startSession(event -> {
                        try {
                            int line = event.getSourceSection().getStartLine();
                            DebugScope scope = event.getTopStackFrame().getScope();
                            assertNotNull(scope);

                            DebugValue outer = scope.getDeclaredValue(
                                    "outerMarker");
                            assertNotNull(outer, () -> "outerMarker missing at line " + line
                                    + "; visible names=" + java.util.stream.StreamSupport.stream(
                                            scope.getDeclaredValues().spliterator(), false)
                                            .map(DebugValue::getName).toList());
                            assertEquals("41", outer.toDisplayString());

                            if (line == 5) {
                                DebugValue value =
                                        scope.getDeclaredValue(binder);
                                assertNotNull(
                                        value,
                                        "binder must be visible in the callback");
                                visits.add(value.toDisplayString());
                            } else if (line == 7) {
                                assertNull(
                                        scope.getDeclaredValue(binder),
                                        "binder must not leak after the loop");
                                afterLoop.incrementAndGet();
                            } else {
                                assertEquals(
                                        5, line,
                                        "unexpected debugger stop location");
                            }
                        } catch (Throwable failure) {
                            callbackFailure.compareAndSet(null, failure);
                        } finally {
                            event.prepareContinue();
                        }
                    })) {

                session.install(
                        Breakpoint.newBuilder(program).lineIs(5).build());
                session.install(
                        Breakpoint.newBuilder(program).lineIs(7).build());

                ProtosExecutionOutcome outcome =
                        polyglot.execute(program, activation);

                assertEquals(
                        ProtosExecutionOutcome.State.COMPLETED,
                        outcome.state());
                assertEquals(
                        Long.toString(expectedResult),
                        ProtosNumericValueSupport.integerDecimalText(
                                outcome.value()));
            }
        }

        rethrowCallbackFailure(callbackFailure);
        assertEquals(
                expectedVisits, visits,
                "each iteration must suspend with its exact binder value");
        assertEquals(
                1, afterLoop.get(),
                "execution must suspend once after the loop");
    }

    @Test
    void twoSameContextCarriersSuspendConcurrentlyWithIndependentActivationScopes()
            throws Exception {
        CountDownLatch bothAtGuestGate = new CountDownLatch(2);
        CountDownLatch bothSuspended = new CountDownLatch(2);
        Set<Thread> guestCarriers = ConcurrentHashMap.newKeySet();
        Set<Thread> debuggerCarriers = ConcurrentHashMap.newKeySet();
        Set<ProtosLanguageContext> guestLanguageContexts = ConcurrentHashMap.newKeySet();
        Set<ProtosLanguageContext> debuggerLanguageContexts = ConcurrentHashMap.newKeySet();
        Set<String> observedMarkers = ConcurrentHashMap.newKeySet();
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();

        ProtosClosureValue gate =
                ProtosClosureValue.nativeClosure(
                        (activation, supplied) -> {
                            if (!supplied.isEmpty()) {
                                throw new AssertionError("gate must receive no arguments");
                            }
                            guestCarriers.add(Thread.currentThread());
                            guestLanguageContexts.add(ProtosLanguageContext.current());
                            bothAtGuestGate.countDown();
                            await(
                                    bothAtGuestGate,
                                    "both carriers must overlap before debugger suspension");
                            return ProtosNullValue.INSTANCE;
                        });

        ProtosPrelude prelude = minimalPrelude();
        ProtosActivation firstActivation = activationWith(prelude, gate, "first");
        ProtosActivation secondActivation = activationWith(prelude, gate, "second");
        Source source = source("gate()\nmarker", "i026-e2-concurrent.protos");
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try (ProtosPolyglotExecutionContext polyglot = open()) {
            Debugger debugger = debugger(polyglot);
            try (DebuggerSession session =
                    debugger.startSession(
                            event -> observeConcurrentSuspension(
                                    event,
                                    bothSuspended,
                                    callbacks,
                                    debuggerCarriers,
                                    debuggerLanguageContexts,
                                    observedMarkers,
                                    callbackFailure))) {
                assertNull(
                        polyglot.callEntered(
                                () -> session.getTopScope(ProtosLanguage.ID)),
                        "same-Context debugging must not manufacture global scope state");

                session.install(Breakpoint.newBuilder(source).lineIs(2).build());

                Future<ProtosExecutionOutcome> first =
                        executor.submit(() -> polyglot.execute(source, firstActivation));
                Future<ProtosExecutionOutcome> second =
                        executor.submit(() -> polyglot.execute(source, secondActivation));

                awaitLatchOrPropagate(
                        bothAtGuestGate,
                        "both guest carriers must overlap inside one Process-scoped Context",
                        first,
                        second);

                ProtosExecutionOutcome firstOutcome =
                        first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                ProtosExecutionOutcome secondOutcome =
                        second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, firstOutcome.state());
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, secondOutcome.state());
            }

            rethrowCallbackFailure(callbackFailure);

            assertEquals(2, callbacks.get(), "both guest executions must suspend");
            assertEquals(
                    0L,
                    bothSuspended.getCount(),
                    "both debugger callbacks must overlap before either resumes");
            assertEquals(
                    Set.of("first", "second"),
                    observedMarkers,
                    "each suspended scope must retain its own activation-local value");
            assertEquals(2, guestCarriers.size(), "two distinct guest carriers must execute");
            assertEquals(
                    2,
                    debuggerCarriers.size(),
                    "synchronous debugger callbacks must run on both guest carriers");
            assertEquals(
                    1,
                    guestLanguageContexts.size(),
                    "both executions must share one exact Protos language context");
            assertEquals(
                    1,
                    debuggerLanguageContexts.size(),
                    "both debugger callbacks must observe one exact Protos language context");
            assertSame(
                    guestLanguageContexts.iterator().next(),
                    debuggerLanguageContexts.iterator().next(),
                    "debugger suspension must remain inside the same Process-scoped context");
        } finally {
            executor.shutdownNow();
            assertTrue(
                    executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "debugger integration executor must terminate");
        }
    }

    private static void observeConcurrentSuspension(
            SuspendedEvent event,
            CountDownLatch bothSuspended,
            AtomicInteger callbacks,
            Set<Thread> debuggerCarriers,
            Set<ProtosLanguageContext> debuggerLanguageContexts,
            Set<String> observedMarkers,
            AtomicReference<Throwable> callbackFailure) {
        try {
            callbacks.incrementAndGet();
            debuggerCarriers.add(Thread.currentThread());
            debuggerLanguageContexts.add(ProtosLanguageContext.current());

            assertEquals(
                    2,
                    event.getSourceSection().getStartLine(),
                    "concurrent breakpoint must suspend after the guest overlap gate");

            bothSuspended.countDown();
            await(
                    bothSuspended,
                    "both guest threads must be suspended concurrently by one DebuggerSession");

            DebugScope scope = event.getTopStackFrame().getScope();
            assertNotNull(scope, "each suspended frame must expose one activation-native scope");
            assertEquals("scope", scope.getName());
            assertNull(scope.getParent());
            assertNull(scope.getReceiver());

            DebugValue marker = scope.getDeclaredValue("marker");
            assertNotNull(marker, "each activation-local marker must remain debugger-visible");
            observedMarkers.add(marker.toDisplayString());
        } catch (Throwable failure) {
            callbackFailure.compareAndSet(null, failure);
        } finally {
            event.prepareContinue();
        }
    }

    private static Debugger debugger(ProtosPolyglotExecutionContext polyglot) {
        Instrument instrument = polyglot.engineForTesting().getInstruments().get("debugger");
        assertNotNull(instrument, "GraalVM debugger instrument must be installed");
        Debugger debugger = instrument.lookup(Debugger.class);
        assertNotNull(debugger, "debugger instrument must expose Debugger service");
        return debugger;
    }

    private static ProtosActivation activationWithMarker(String marker) {
        ProtosObjectValue context = new ProtosObjectValue(ProtosObjectValue.rootObject());
        context.createLocalSlot("marker", new ProtosStringValue(marker));
        return new ProtosActivation(context, List.of(), context);
    }

    private static ProtosActivation activationWith(
            ProtosPrelude prelude,
            ProtosClosureValue gate,
            String marker) {
        ProtosActivation activation = prelude.newModuleActivation();
        activation.context().createLocalSlot("gate", gate);
        activation.context().createLocalSlot("marker", new ProtosStringValue(marker));
        return activation;
    }

    private static ProtosPrelude minimalPrelude() {
        synchronized (ProtosObjectValue.rootObject()) {
            ProtosStandardObjectProtocol.install();
        }

        ProtosObjectValue contextPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue errorPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue arrayPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        ProtosObjectValue bindings = new ProtosObjectValue(contextPrototype);
        bindings.createLocalSlot("Context", contextPrototype);
        bindings.createLocalSlot("Error", errorPrototype);
        bindings.createLocalSlot("Array", arrayPrototype);
        bindings.freeze();
        return new ProtosPrelude(bindings, contextPrototype);
    }

    private static Source source(String characters, String name) {
        return Source.newBuilder(ProtosLanguage.ID, characters, name)
                .uri(URI.create("memory:///" + name))
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    private static void awaitLatchOrPropagate(
            CountDownLatch latch,
            String message,
            Future<?>... work)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (latch.getCount() != 0 && System.nanoTime() < deadline) {
            for (Future<?> future : work) {
                if (future.isDone()) {
                    future.get();
                }
            }
            latch.await(10L, TimeUnit.MILLISECONDS);
        }
        for (Future<?> future : work) {
            if (latch.getCount() != 0 && future.isDone()) {
                future.get();
            }
        }
        assertEquals(0L, latch.getCount(), message);
    }

    private static void await(CountDownLatch latch, String message) {
        try {
            assertTrue(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), message);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static void rethrowCallbackFailure(
            AtomicReference<Throwable> callbackFailure) {
        Throwable failure = callbackFailure.get();
        if (failure == null) {
            return;
        }
        if (failure instanceof AssertionError assertionError) {
            throw assertionError;
        }
        throw new AssertionError("Debugger callback failed", failure);
    }

    private static ProtosPolyglotExecutionContext open() {
        return ProtosPolyglotExecutionContext.open(
                InputStream.nullInputStream(),
                OutputStream.nullOutputStream(),
                OutputStream.nullOutputStream());
    }
}
