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

import com.guillermomolina.protos.execution.ProtosForeignAdmissionDescriptor.Capability;
import com.guillermomolina.protos.execution.ProtosForeignValueFixture.Fake;
import com.guillermomolina.protos.execution.ProtosForeignValueFixture.TestForeignFailure;
import com.guillermomolina.protos.runtime.ProtosBooleanValue;
import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosDynamicControlState;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.debug.Breakpoint;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.frame.FrameInstance;
import com.oracle.truffle.api.instrumentation.InstrumentableNode;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.Source;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Instrument;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.Assertions.*;

final class ProtosPlat071CatchSelectionDebuggerTest {

    private static boolean plat071Strict() {
        return Boolean.getBoolean("protos.plat071.strict");
    }

    /*
     * PLAT071-T1: permanent source-level evidence for the exact Error
     * transfer observed by the standard Truffle debugger.
     *
     * These tests do not assert that Truffle already classifies caught
     * exceptions correctly. They assert that the semantic selection
     * performed by Protos is visible at the debugger suspension point.
     *
     * This is intentionally distinct from the real DAP classification
     * tests in ProtosI026FDapBehaviorTest.
     */

    private record Observation(
            ProtosSignalException transfer,
            ProtosObjectValue error,
            ProtosDynamicControlState.Frame selectedFrame,
            ProtosDynamicControlState.FrameKind selectedKind,
            boolean selectedActiveAtStop,
            ProtosObjectValue matchPrototype) {}

    private record Run(
            ProtosExecutionOutcome outcome,
            ProtosPrelude prelude,
            List<Observation> observations) {}

    private static Source source(String program, String name) {
        return Source.newBuilder(
                        ProtosLanguage.ID,
                        program,
                        name)
                .uri(URI.create("memory:///" + name))
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    private static ProtosPolyglotExecutionContext open() {
        return ProtosPolyglotExecutionContext.open(
                InputStream.nullInputStream(),
                OutputStream.nullOutputStream(),
                OutputStream.nullOutputStream());
    }

    private static Debugger debugger(
            ProtosPolyglotExecutionContext context) {
        Instrument instrument =
                context.engineForTesting()
                        .getInstruments()
                        .get("debugger");

        assertNotNull(instrument, "Standard Truffle debugger is missing");

        Debugger debugger = instrument.lookup(Debugger.class);

        assertNotNull(debugger, "Debugger service is unavailable");

        return debugger;
    }

    private static Run run(String name, String program) throws Exception {
        return run(name, program, true, true);
    }

    /**
     * Runs {@code program} under one standard Truffle exception breakpoint built with
     * {@code Breakpoint.newExceptionBuilder(caught, uncaught)}.
     */
    private static Run run(
            String name, String program, boolean caught, boolean uncaught)
            throws Exception {
        return run(name, program, caught, uncaught, null);
    }

    /**
     * As {@link #run(String, String, boolean, boolean)}; when {@code walks} is non-null, each
     * exception stop also records its physical Truffle frame topology there (read-only
     * diagnostics, immutable strings only).
     */
    private static Run run(
            String name,
            String program,
            boolean caught,
            boolean uncaught,
            ConcurrentLinkedQueue<PhysicalWalk> walks)
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(Path.of("protos", "lib", "core"));

        ProtosActivation activation = prelude.newModuleActivation();

        ConcurrentLinkedQueue<Observation> observations =
                new ConcurrentLinkedQueue<>();

        AtomicReference<Throwable> callbackFailure =
                new AtomicReference<>();

        ProtosExecutionOutcome outcome;

        try (ProtosPolyglotExecutionContext context = open()) {
            Debugger debugger = debugger(context);

            try (DebuggerSession session =
                    debugger.startSession(event -> {
                        try {
                            assertNotNull(
                                    event.getException(),
                                    "Exception breakpoint has no DebugException");

                            Throwable raw =
                                    event.getException().getRawException(
                                            ProtosLanguage.class);

                            ProtosSignalException transfer =
                                    assertInstanceOf(
                                            ProtosSignalException.class,
                                            raw,
                                            "Debugger must expose the real Protos transfer");

                            /*
                             * Snapshot every value while the guest is
                             * suspended. No later examination of mutable
                             * handler state is used as timing evidence.
                             */
                            ProtosDynamicControlState.Frame selected =
                                    transfer.selectedHandlerFrame().orElse(null);

                            observations.add(
                                    new Observation(
                                            transfer,
                                            transfer.error(),
                                            selected,
                                            selected == null
                                                    ? null
                                                    : selected.kind(),
                                            selected != null && selected.active(),
                                            selected == null
                                                    ? null
                                                    : selected.handlerMatchPrototype()
                                                            .orElse(null)));

                            if (walks != null) {
                                walks.add(capturePhysicalWalk(
                                        walks.size() + 1, selected));
                            }

                        } catch (Throwable failure) {
                            callbackFailure.compareAndSet(null, failure);
                        } finally {
                            event.prepareContinue();
                        }
                    })) {

                session.install(
                        Breakpoint.newExceptionBuilder(caught, uncaught).build());

                outcome = context.execute(
                        source(program, "plat071-" + name + ".protos"),
                        activation);
            }
        }

        Throwable failure = callbackFailure.get();

        if (failure != null) {
            if (failure instanceof AssertionError assertionError) {
                throw assertionError;
            }
            throw new AssertionError(
                    "PLAT071 debugger callback failed: " + name,
                    failure);
        }

        return new Run(
                outcome,
                prelude,
                List.copyOf(observations));
    }

    private static Observation single(Run run) {
        assertEquals(
                1,
                run.observations().size(),
                "Expected exactly one debugger-observed Error transfer");
        return run.observations().get(0);
    }

    private static void assertCompletedInteger(Run run, String expected) {
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertEquals(
                expected,
                ProtosNumericValueSupport.integerDecimalText(
                        run.outcome().value()));
    }

    private static void assertSelected(
            Observation observation,
            ProtosObjectValue expectedMatchPrototype) {

        assertNotNull(
                observation.selectedFrame(),
                "The matching handler must already be selected");

        assertEquals(
                ProtosDynamicControlState.FrameKind.HANDLER,
                observation.selectedKind());

        assertFalse(
                observation.selectedActiveAtStop(),
                "A selected handler must already be deactivated");

        assertSame(
                expectedMatchPrototype,
                observation.matchPrototype(),
                "The selected match prototype must retain exact identity");
    }

    @Test
    void unhandledErrorHasNoSelectedHandlerAtDebuggerStop()
            throws Exception {

        Run run = run(
                "unhandled",
                "Error().signal()\n");

        Observation observed = single(run);

        assertEquals(
                ProtosExecutionOutcome.State.FAILED,
                run.outcome().state());

        assertNull(observed.selectedFrame());
        assertNull(observed.selectedKind());
        assertNull(observed.matchPrototype());

        assertSame(
                observed.error(),
                run.outcome().error());

        assertSame(
                run.prelude().errorPrototype(),
                observed.error().parent().orElseThrow());
    }

    private static final String HANDLED_BY_STANDARD_HANDLE_PROGRAM =
            """
            Error.handle(
                () => { Error().signal() },
                (caught) => { 42 }
            )
            """;

    @Test
    void caughtOnlyBreakpointRecognizesStandardHandle()
            throws Exception {

        assumeTrue(
                plat071Strict(),
                "PLAT071: caught/uncaught classification is not implemented yet");

        Run run = run(
                "caught-only",
                HANDLED_BY_STANDARD_HANDLE_PROGRAM,
                true,
                false);

        assertCompletedInteger(run, "42");

        Observation observed = single(run);

        assertSelected(observed, run.prelude().errorPrototype());

        assertSame(
                run.prelude().errorPrototype(),
                observed.error().parent().orElseThrow());
    }

    @Test
    void uncaughtOnlyBreakpointExcludesStandardHandle()
            throws Exception {

        assumeTrue(
                plat071Strict(),
                "PLAT071: caught/uncaught classification is not implemented yet");

        Run run = run(
                "uncaught-only",
                HANDLED_BY_STANDARD_HANDLE_PROGRAM,
                false,
                true);

        assertEquals(
                List.of(),
                run.observations(),
                "A genuinely handled Error must not stop an uncaught-only "
                        + "exception breakpoint");

        assertCompletedInteger(run, "42");
    }

    @Test
    void sameTaskHandlerIsAlreadySelectedAtDebuggerStop()
            throws Exception {

        Run run = run(
                "same-task",
                """
                Error.handle(
                    () => { Error().signal() },
                    (caught) => { 42 }
                )
                """);

        assertCompletedInteger(run, "42");
        assertSelected(
                single(run),
                run.prelude().errorPrototype());
    }

    @Test
    void nestedHandlersSelectTheInnermostMatchingExtent()
            throws Exception {

        Run run = run(
                "nested",
                """
                Error.handle(
                    () => {
                        Error.handle(
                            () => { Error().signal() },
                            (caught) => { 45 }
                        )
                    },
                    (caught) => { 99 }
                )
                """);

        assertCompletedInteger(run, "45");
        assertSelected(
                single(run),
                run.prelude().errorPrototype());
    }

    @Test
    void nonmatchingInnerPrototypeLeavesOuterHandlerSelected()
            throws Exception {

        Run run = run(
                "nonmatching",
                """
                Error.handle(
                    () => {
                        InvalidReturn.handle(
                            () => { Error().signal() },
                            (ignored) => { 1 }
                        )
                    },
                    (caught) => { 44 }
                )
                """);

        assertCompletedInteger(run, "44");
        assertSelected(
                single(run),
                run.prelude().errorPrototype());
    }

    @Test
    void exactErrorInstanceHandlerPreservesMatchIdentity()
            throws Exception {

        Run run = run(
                "instance",
                """
                error: Error()
                error.handle(
                    () => { error.signal() },
                    (caught) => { 71 }
                )
                """);

        assertCompletedInteger(run, "71");

        Observation observed = single(run);

        assertSelected(observed, observed.error());

        assertSame(
                observed.error(),
                observed.matchPrototype());
    }

    @Test
    void selectedHandlerCannotRecaptureAnErrorFromItsOwnBody()
            throws Exception {

        Run run = run(
                "consumed",
                """
                Error.handle(
                    () => {
                        Error.handle(
                            () => { Error().signal() },
                            (first) => { Error().signal() }
                        )
                    },
                    (second) => { 46 }
                )
                """);

        assertCompletedInteger(run, "46");

        assertEquals(
                2,
                run.observations().size(),
                "Both independent Error transfers must reach the debugger");

        Observation first = run.observations().get(0);
        Observation second = run.observations().get(1);

        assertSelected(first, run.prelude().errorPrototype());
        assertSelected(second, run.prelude().errorPrototype());

        assertNotSame(
                first.transfer(),
                second.transfer(),
                "The second signal is a new transfer occurrence");

        assertNotSame(
                first.error(),
                second.error(),
                "Each Error() construction must produce a distinct Error");

        assertNotSame(
                first.selectedFrame(),
                second.selectedFrame(),
                "The consumed inner handler cannot select itself again");
    }

    @Test
    void failedFutureResignalsSameErrorAsDistinctConsumerOccurrence()
            throws Exception {

        Run run = run(
                "future",
                """
                sourceError: Error()
                child: (() => {
                    sourceError.signal()
                }).future()

                Error.handle(
                    () => { child.value() },
                    (caught) => { caught }
                )
                """);

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertEquals(
                2,
                run.observations().size(),
                "Producer and consumer must expose separate transfers");

        List<Observation> unselected = new ArrayList<>();
        List<Observation> selected = new ArrayList<>();

        for (Observation observation : run.observations()) {
            if (observation.selectedFrame() == null) {
                unselected.add(observation);
            } else {
                selected.add(observation);
            }
        }

        assertEquals(
                1,
                unselected.size(),
                "Producer failure must remain unhandled in its own Task");

        assertEquals(
                1,
                selected.size(),
                "Consumer re-signal must select its own handler");

        Observation producer = unselected.get(0);
        Observation consumer = selected.get(0);

        assertSelected(
                consumer,
                run.prelude().errorPrototype());

        assertNotSame(
                producer.transfer(),
                consumer.transfer(),
                "Future re-signal must create a new transfer occurrence");

        assertSame(
                producer.error(),
                consumer.error(),
                "Future re-signal must preserve the exact guest Error object");

        assertSame(
                producer.error(),
                run.outcome().value(),
                "The consumer must return that same Error object");
    }

    @Test
    void ensureCleanupPreservesSelectedHandlerAndRunsOnce()
            throws Exception {

        Run run = run(
                "ensure",
                """
                cleanupCount: 0

                result: Error.handle(
                    () => {
                        (() => {
                            Error().signal()
                        }).ensure(() => {
                            cleanupCount = cleanupCount + 1
                        })
                    },
                    (caught) => { 58 }
                )

                result + cleanupCount
                """);

        assertCompletedInteger(run, "59");

        assertSelected(
                single(run),
                run.prelude().errorPrototype());
    }

    @Test
    void ensureReplacementConsumesOriginalHandlerBeforeCleanup()
            throws Exception {

        Run run = run(
                "ensure-replacement",
                """
                Error.handle(
                    () => {
                        Error.handle(
                            () => {
                                (() => {
                                    Error().signal()
                                }).ensure(() => {
                                    Error().signal()
                                })
                            },
                            (abandoned) => { 11 }
                        )
                    },
                    (caught) => { 62 }
                )
                """);

        assertCompletedInteger(run, "62");

        assertEquals(
                2,
                run.observations().size(),
                "Original and cleanup Error must both reach the debugger");

        Observation originalError = run.observations().get(0);
        Observation cleanupError = run.observations().get(1);

        assertSelected(
                originalError,
                run.prelude().errorPrototype());

        assertSelected(
                cleanupError,
                run.prelude().errorPrototype());

        assertNotSame(
                originalError.transfer(),
                cleanupError.transfer());

        assertNotSame(
                originalError.error(),
                cleanupError.error());

        assertNotSame(
                originalError.selectedFrame(),
                cleanupError.selectedFrame(),
                "Cleanup must not reuse the consumed inner handler");
    }

    private record ForeignRun(
            Run run,
            boolean selectionReleasedAtProvider,
            ProtosObjectValue foreignErrorPrototype) {}

    /*
     * D189 integration uses the existing real foreign-provider fixture.
     * The provider is a test double for the foreign implementation, not
     * a mock of Protos, the debugger, or the callback machinery.
     */
    private static ForeignRun runForeign(
            String name,
            boolean replaceFailure) throws Exception {

        try (ProtosForeignValueFixture fixture =
                new ProtosForeignValueFixture()) {

            Fake root = new Fake(false);
            Fake function = new Fake(false, Capability.EXECUTABLE);

            root.member("fn", function);
            fixture.provider.modules.put("root", root);

            ConcurrentLinkedQueue<Observation> observations =
                    new ConcurrentLinkedQueue<>();

            AtomicReference<ProtosSignalException> firstTransfer =
                    new AtomicReference<>();

            AtomicReference<Boolean> selectionReleased =
                    new AtomicReference<>();

            AtomicReference<Throwable> callbackFailure =
                    new AtomicReference<>();

            function.body = arguments -> {
                ProtosForeignArgument callback = arguments.get(0);

                assertTrue(
                        callback.isCallback(),
                        "Foreign provider must receive a real callback");

                try {
                    callback.callback().invoke(List.of());
                    return ProtosForeignValueFixture.Marker.NULL;

                } catch (RuntimeException carrier) {
                    ProtosSignalException original =
                            firstTransfer.get();

                    selectionReleased.set(
                            original != null
                                    && original.selectedHandlerFrame().isEmpty());

                    if (replaceFailure) {
                        throw new TestForeignFailure(
                                "replacement after callback failure");
                    }

                    throw carrier;

                } catch (Exception checked) {
                    throw new IllegalStateException(checked);
                }
            };

            Debugger debugger =
                    Debugger.find(fixture.context.engineForTesting());

            ProtosExecutionOutcome outcome;

            try (DebuggerSession session =
                    debugger.startSession(event -> {
                        try {
                            assertNotNull(
                                    event.getException(),
                                    "Expected a real exception breakpoint");

                            ProtosSignalException transfer =
                                    assertInstanceOf(
                                            ProtosSignalException.class,
                                            event.getException().getRawException(
                                                    ProtosLanguage.class));

                            firstTransfer.compareAndSet(null, transfer);

                            ProtosDynamicControlState.Frame selected =
                                    transfer.selectedHandlerFrame().orElse(null);

                            observations.add(
                                    new Observation(
                                            transfer,
                                            transfer.error(),
                                            selected,
                                            selected == null
                                                    ? null
                                                    : selected.kind(),
                                            selected != null && selected.active(),
                                            selected == null
                                                    ? null
                                                    : selected.handlerMatchPrototype()
                                                            .orElse(null)));

                        } catch (Throwable failure) {
                            callbackFailure.compareAndSet(null, failure);
                        } finally {
                            event.prepareContinue();
                        }
                    })) {

                session.install(
                        Breakpoint.newExceptionBuilder(true, true).build());

                outcome = fixture.run(
                        """
                        m: import("test:root")
                        original: Error()

                        Error.handle(
                            () => {
                                m.fn(() => {
                                    original.signal()
                                })
                            },
                            (caught) => { caught }
                        )
                        """);
            }

            Throwable failure = callbackFailure.get();

            if (failure != null) {
                if (failure instanceof AssertionError assertionError) {
                    throw assertionError;
                }
                throw new AssertionError(
                        "Foreign debugger callback failed: " + name,
                        failure);
            }

            assertNotNull(
                    selectionReleased.get(),
                    "Foreign provider never observed the callback failure");

            return new ForeignRun(
                    new Run(
                            outcome,
                            fixture.prelude,
                            List.copyOf(observations)),
                    selectionReleased.get(),
                    fixture.standardError("ForeignError"));
        }
    }

    @Test
    void foreignCallbackReleasesAndReselectsHandler()
            throws Exception {

        ForeignRun foreign = runForeign("foreign-same", false);
        Run run = foreign.run();

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertTrue(
                foreign.selectionReleasedAtProvider(),
                "D189 must release the selected handler before the "
                        + "foreign provider receives the escaped callback");

        assertFalse(
                run.observations().isEmpty(),
                "The original Error must reach the debugger");

        Observation selected = run.observations().stream()
                .filter(o -> o.selectedFrame() != null)
                .findFirst()
                .orElseThrow(
                        () -> new AssertionError(
                                "No selected handler observed for callback Error"));

        assertSelected(
                selected,
                run.prelude().errorPrototype());

        assertSame(
                selected.error(),
                run.outcome().value(),
                "The unchanged carrier must preserve the guest Error");

        assertSame(
                run.prelude().errorPrototype(),
                selected.error().parent().orElseThrow());

        for (Observation observation : run.observations()) {
            assertSame(
                    selected.transfer(),
                    observation.transfer(),
                    "Re-crossing foreign frames must not manufacture "
                            + "a new transfer for an unchanged carrier");

            assertSame(
                    selected.error(),
                    observation.error());
        }
    }

    @Test
    void foreignReplacementReusesReleasedHandlerForNewError()
            throws Exception {

        ForeignRun foreign = runForeign("foreign-replacement", true);
        Run run = foreign.run();

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertTrue(
                foreign.selectionReleasedAtProvider(),
                "Original selection must be withdrawn before replacement");

        ProtosObjectValue replacementError =
                assertInstanceOf(
                        ProtosObjectValue.class,
                        run.outcome().value());

        assertSame(
                foreign.foreignErrorPrototype(),
                replacementError.parent().orElseThrow(),
                "Provider replacement must be a standard ForeignError");

        Observation original = run.observations().stream()
                .filter(o -> o.error() != replacementError)
                .filter(o -> o.selectedFrame() != null)
                .findFirst()
                .orElseThrow(
                        () -> new AssertionError(
                                "Original callback Error was not observed selected"));

        Observation replacement = run.observations().stream()
                .filter(o -> o.error() == replacementError)
                .filter(o -> o.selectedFrame() != null)
                .findFirst()
                .orElseThrow(
                        () -> new AssertionError(
                                "Replacement ForeignError was not observed selected"));

        assertSelected(
                original,
                run.prelude().errorPrototype());

        assertSelected(
                replacement,
                run.prelude().errorPrototype());

        assertSame(
                run.prelude().errorPrototype(),
                original.error().parent().orElseThrow());

        assertNotSame(
                original.error(),
                replacement.error());

        assertNotSame(
                original.transfer(),
                replacement.transfer());

        assertSame(
                original.selectedFrame(),
                replacement.selectedFrame(),
                "D189 must reactivate the original handler installation "
                        + "so the replacement Error can select it");

        for (Observation observation : run.observations()) {
            assertTrue(
                    observation.transfer() == original.transfer()
                            || observation.transfer() == replacement.transfer(),
                    "Only the original and replacement transfer occurrences "
                            + "may be observed");
        }
    }

    @Test
    void handlerSelectionSurvivesFutureValueObservationInSameTask()
            throws Exception {

        Run run = run(
                "future-observation",
                """
                work: () => {
                    original: Error()
                    dependency: (() => { 7 }).future()

                    original.handle(
                        () => {
                            dependency.value()
                            original.signal()
                        },
                        (caught) => {
                            caught === original
                        }
                    )
                }

                work.future().value()
                """);

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertSame(
                ProtosBooleanValue.TRUE,
                run.outcome().value());

        Observation observation = single(run);

        assertSelected(
                observation,
                observation.error());

        assertSame(
                observation.error(),
                observation.matchPrototype());
    }


    /*
     * PLAT071-T1 actual Task suspension.
     *
     * Run the real Bytecode Task in a deterministic Actor domain, exactly
     * as in ProtosI109ADynamicLocalEachTest. The pending Future is owned by
     * that domain, and no test thread, sleep, or synthetic control transfer
     * is used to manufacture the suspension.
     *
     * Debugger observations are captured synchronously while guest code
     * is suspended at the exception breakpoint.
     */
    private record SuspendedRun(
            ProtosPrelude prelude,
            ProtosObjectValue originalError,
            Object result,
            String beforeAtSuspension,
            String afterAtSuspension,
            String beforeAfterResume,
            String afterAfterResume,
            List<Observation> beforeCompletion,
            List<Observation> allObservations) {}

    private static String numericSlot(
            ProtosActivation activation,
            String name) {
        return ProtosNumericValueSupport.integerDecimalText(
                activation.context()
                        .readLocalSlot(name)
                        .orElseThrow());
    }

    private static SuspendedRun runWithActualTaskSuspension(
            String name,
            String program,
            boolean failPendingFuture) throws Exception {

        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {

            context.initialize(ProtosLanguage.ID);
            context.enter();

            try {
                ProtosPrelude prelude =
                        new ProtosCoreBootstrap()
                                .bootstrap(Path.of("protos", "lib", "core"));

                ProtosActorExecutionDomain domain =
                        new ProtosActorExecutionDomain();

                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(),
                                null,
                                prelude.newExecutionContext(),
                                domain);

                ProtosFutureValue gate =
                        new ProtosFutureValue(
                                prelude.futurePrototype(),
                                domain);

                module.context().createLocalSlot("gate", gate);

                Source guestSource = source(
                        program,
                        "plat071-real-suspension-" + name + ".protos");

                CanonicalSequence canonical =
                        (CanonicalSequence)
                                new Canonicalizer().canonicalize(
                                        new ProtosParser(program).parseProgram());

                ProtosBytecodeRootNode root =
                        new CanonicalToBytecodeLowerer(
                                LanguageReference.create(
                                        ProtosLanguage.class).get(null),
                                guestSource)
                                .lowerRoot(canonical);

                ConcurrentLinkedQueue<Observation> observations =
                        new ConcurrentLinkedQueue<>();

                AtomicReference<Throwable> callbackFailure =
                        new AtomicReference<>();

                Debugger debugger =
                        Debugger.find(context.getEngine());

                try (DebuggerSession session =
                        debugger.startSession(event -> {
                            try {
                                assertNotNull(
                                        event.getException(),
                                        "Exception breakpoint must expose DebugException");

                                ProtosSignalException transfer =
                                        assertInstanceOf(
                                                ProtosSignalException.class,
                                                event.getException().getRawException(
                                                        ProtosLanguage.class));

                                ProtosDynamicControlState.Frame selected =
                                        transfer.selectedHandlerFrame()
                                                .orElse(null);

                                observations.add(
                                        new Observation(
                                                transfer,
                                                transfer.error(),
                                                selected,
                                                selected == null
                                                        ? null
                                                        : selected.kind(),
                                                selected != null
                                                        && selected.active(),
                                                selected == null
                                                        ? null
                                                        : selected.handlerMatchPrototype()
                                                                .orElse(null)));

                            } catch (Throwable failure) {
                                callbackFailure.compareAndSet(
                                        null, failure);
                            } finally {
                                event.prepareContinue();
                            }
                        })) {

                    session.install(
                            Breakpoint.newExceptionBuilder(true, true)
                                    .build());

                    ProtosTask task =
                            domain.createTask(
                                    null,
                                    current ->
                                            ProtosBytecodeTaskExecution.execute(
                                                    current,
                                                    root.getCallTarget(),
                                                    module));

                    assertTrue(
                            domain.dispatchOne(),
                            "First dispatch must execute the actual guest Task");

                    assertEquals(
                            ProtosTask.State.SUSPENDED,
                            task.state(),
                            "Task must genuinely suspend on the pending Future");

                    assertEquals(
                            ProtosFutureValue.State.PENDING,
                            gate.state(),
                            "Future must still be pending at suspension");

                    String beforeAtSuspension =
                            numericSlot(module, "before");
                    String afterAtSuspension =
                            numericSlot(module, "after");

                    assertEquals(
                            "1",
                            beforeAtSuspension,
                            "The protected body must run before suspension");

                    assertEquals(
                            "0",
                            afterAtSuspension,
                            "The continuation must not execute prematurely");

                    ProtosObjectValue originalError =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    module.context()
                                            .readLocalSlot("original")
                                            .orElseThrow());

                    List<Observation> beforeCompletion =
                            List.copyOf(observations);

                    if (failPendingFuture) {
                        assertTrue(
                                gate.fail(originalError),
                                "Pending Future must accept its Error outcome");
                    } else {
                        assertTrue(
                                gate.resolve(
                                        ProtosNullValue.INSTANCE,
                                        module),
                                "Pending Future must accept its normal outcome");
                    }

                    assertTrue(
                            domain.dispatchOne(),
                            "The resumed guest continuation must be dispatched");

                    assertEquals(
                            ProtosTask.State.COMPLETED,
                            task.state(),
                            "The same Task must complete after resumption");

                    assertEquals(
                            failPendingFuture
                                    ? ProtosFutureValue.State.FAILED
                                    : ProtosFutureValue.State.RESOLVED,
                            gate.state());

                    Throwable callbackError =
                            callbackFailure.get();

                    if (callbackError != null) {
                        if (callbackError instanceof AssertionError assertion) {
                            throw assertion;
                        }
                        throw new AssertionError(
                                "Debugger callback failed during " + name,
                                callbackError);
                    }

                    return new SuspendedRun(
                            prelude,
                            originalError,
                            task.result().orElseThrow(),
                            beforeAtSuspension,
                            afterAtSuspension,
                            numericSlot(module, "before"),
                            numericSlot(module, "after"),
                            beforeCompletion,
                            List.copyOf(observations));
                }

            } finally {
                context.leave();
            }
        }
    }

    @Test
    void realTaskSuspensionRetainsExactInstanceHandler()
            throws Exception {

        SuspendedRun run =
                runWithActualTaskSuspension(
                        "instance-handler",
                        """
                        original: Error()
                        before: 0
                        after: 0

                        original.handle(
                            () => {
                                before = before + 1
                                gate.value()
                                after = after + 1
                                original.signal()
                            },
                            (caught) => { caught === original }
                        )
                        """,
                        false);

        assertSame(ProtosBooleanValue.TRUE, run.result());

        assertEquals("1", run.beforeAfterResume());
        assertEquals("1", run.afterAfterResume());

        assertTrue(
                run.beforeCompletion().isEmpty(),
                "No Error may be signalled before the Task resumes");

        assertEquals(1, run.allObservations().size());

        Observation observation =
                run.allObservations().get(0);

        assertSame(
                run.originalError(),
                observation.error());

        assertSelected(
                observation,
                run.originalError());
    }

    @Test
    void failedPendingFutureResignalsUnderResumedTaskHandler()
            throws Exception {

        SuspendedRun run =
                runWithActualTaskSuspension(
                        "failed-future",
                        """
                        original: Error()
                        before: 0
                        after: 0

                        Error.handle(
                            () => {
                                before = before + 1
                                gate.value()
                                after = after + 1
                                0
                            },
                            (caught) => { caught === original }
                        )
                        """,
                        true);

        assertSame(ProtosBooleanValue.TRUE, run.result());

        assertEquals("1", run.beforeAfterResume());

        assertEquals(
                "0",
                run.afterAfterResume(),
                "An Error from Future.value() abandons its continuation");

        assertTrue(
                run.beforeCompletion().isEmpty(),
                "Future failure must not signal before resumption");

        assertEquals(1, run.allObservations().size());

        Observation observation =
                run.allObservations().get(0);

        assertSame(
                run.originalError(),
                observation.error(),
                "Future failure must re-signal the identical Error object");

        assertSelected(
                observation,
                run.prelude().errorPrototype());
    }

    @Test
    void selectedErrorSurvivesSuspensionInsideEnsureCleanup()
            throws Exception {

        SuspendedRun run =
                runWithActualTaskSuspension(
                        "ensure-cleanup",
                        """
                        original: Error()
                        before: 0
                        after: 0

                        original.handle(
                            () => {
                                (() => {
                                    original.signal()
                                }).ensure(() => {
                                    before = before + 1
                                    gate.value()
                                    after = after + 1
                                })
                            },
                            (caught) => { caught === original }
                        )
                        """,
                        false);

        assertSame(ProtosBooleanValue.TRUE, run.result());

        assertEquals("1", run.beforeAfterResume());
        assertEquals("1", run.afterAfterResume());

        assertEquals(
                1,
                run.beforeCompletion().size(),
                "Original Error must already be selected "
                        + "before cleanup suspends");

        Observation first =
                run.beforeCompletion().get(0);

        assertSame(
                run.originalError(),
                first.error());

        assertSelected(
                first,
                run.originalError());

        assertFalse(
                run.allObservations().isEmpty(),
                "The original transfer must remain observable");

        for (Observation observation :
                run.allObservations()) {

            assertSame(
                    first.transfer(),
                    observation.transfer(),
                    "Cleanup suspension must not create another Error transfer");

            assertSame(
                    run.originalError(),
                    observation.error());

            assertSelected(
                    observation,
                    run.originalError());
        }
    }

    /*
     * PLAT071-2B.1: read-only evidence of the physical frame topology the
     * standard Truffle exception filter walks. Each stop records, per
     * FrameInstance, the raw getCallNode() parent chain and whether each
     * ancestor is an InstrumentableNode reporting TryBlockTag. The
     * getInstrumentableCallNode() result is captured separately for
     * comparison only. FrameInstance.getFrame() is never called, and no
     * physical frame or node object is retained after the callback.
     * These tests assert the guest outcome and occurrence count only; they
     * do not assert that the debugger classifies catches correctly.
     */

    private record PhysicalWalk(
            int occurrence,
            String selectedHandler,
            List<String> frames) {}

    private static PhysicalWalk capturePhysicalWalk(
            int occurrence,
            ProtosDynamicControlState.Frame selected) {
        List<String> frames = new ArrayList<>();
        int[] depth = {0};
        Truffle.getRuntime().iterateFrames(frameInstance -> {
            frames.add(describeFrame(depth[0]++, frameInstance));
            return null;
        });
        String selectedHandler =
                selected == null
                        ? "none"
                        : selected.kind()
                                + "@" + Integer.toHexString(
                                        System.identityHashCode(selected))
                                + " active=" + selected.active();
        return new PhysicalWalk(occurrence, selectedHandler, List.copyOf(frames));
    }

    private static String describeFrame(int depth, FrameInstance frameInstance) {
        StringBuilder text = new StringBuilder();
        text.append("PLAT071_WALK_FRAME_DEPTH=").append(depth).append('\n');

        RootNode root = null;
        if (frameInstance.getCallTarget() instanceof RootCallTarget target) {
            root = target.getRootNode();
        }
        int bci;
        try {
            bci = frameInstance.getBytecodeIndex();
        } catch (RuntimeException unavailable) {
            bci = -1;
        }
        text.append("PLAT071_WALK_ROOT=")
                .append(identity(root))
                .append(" callTarget=")
                .append(identity(frameInstance.getCallTarget()))
                .append(" bci=")
                .append(bci < 0 ? "unavailable" : Integer.toString(bci))
                .append('\n');

        text.append("PLAT071_WALK_BYTECODE_TIER=");
        if (root instanceof BytecodeRootNode bytecodeRoot) {
            BytecodeNode bytecode = bytecodeRoot.getBytecodeNode();
            text.append(bytecode == null ? "unavailable" : bytecode.getTier());
        } else {
            text.append("not-bytecode");
        }
        text.append('\n');

        Node raw = frameInstance.getCallNode();
        text.append("PLAT071_WALK_RAW_CALL_NODE=").append(identity(raw)).append('\n');

        text.append("PLAT071_WALK_RAW_ANCESTORS=[");
        boolean first = true;
        for (Node node = raw; node != null; node = node.getParent()) {
            if (!first) {
                text.append(" -> ");
            }
            first = false;
            boolean instrumentable = node instanceof InstrumentableNode;
            boolean tryBlock =
                    instrumentable
                            && ((InstrumentableNode) node)
                                    .hasTag(StandardTags.TryBlockTag.class);
            text.append(identity(node))
                    .append("{instrumentable=").append(instrumentable)
                    .append(",tryBlock=").append(tryBlock)
                    .append('}');
        }
        text.append("]\n");

        text.append("PLAT071_WALK_INSTRUMENTABLE_CALL_NODE=")
                .append(identity(frameInstance.getInstrumentableCallNode()))
                .append(" (diagnostic comparison only)");
        return text.toString();
    }

    private static String identity(Object value) {
        return value == null
                ? "null"
                : value.getClass().getName()
                        + "@" + Integer.toHexString(System.identityHashCode(value));
    }

    private static void printWalks(
            String caseName,
            ConcurrentLinkedQueue<PhysicalWalk> walks) {
        for (PhysicalWalk walk : walks) {
            System.out.println("PLAT071_WALK_CASE=" + caseName);
            System.out.println("PLAT071_WALK_OCCURRENCE=" + walk.occurrence());
            System.out.println("PLAT071_WALK_SELECTED_HANDLER=" + walk.selectedHandler());
            for (String frame : walk.frames()) {
                System.out.println(frame);
            }
        }
    }

    @Test
    void plat071PhysicalCatchWalkHandled() throws Exception {
        ConcurrentLinkedQueue<PhysicalWalk> walks = new ConcurrentLinkedQueue<>();

        Run run = run(
                "walk-handled",
                HANDLED_BY_STANDARD_HANDLE_PROGRAM,
                true,
                true,
                walks);

        printWalks("handled", walks);

        assertCompletedInteger(run, "42");
        single(run);
        assertEquals(1, walks.size(), "Expected one captured physical walk");
    }

    @Test
    void plat071PhysicalCatchWalkUnhandled() throws Exception {
        ConcurrentLinkedQueue<PhysicalWalk> walks = new ConcurrentLinkedQueue<>();

        Run run = run(
                "walk-unhandled",
                "Error().signal()\n",
                true,
                true,
                walks);

        printWalks("unhandled", walks);

        Observation observed = single(run);

        assertEquals(
                ProtosExecutionOutcome.State.FAILED,
                run.outcome().state());

        assertSame(observed.error(), run.outcome().error());

        assertSame(
                run.prelude().errorPrototype(),
                observed.error().parent().orElseThrow());

        assertEquals(1, walks.size(), "Expected one captured physical walk");
    }

    @Test
    void plat071PhysicalCatchWalkFutureResignal() throws Exception {
        ConcurrentLinkedQueue<PhysicalWalk> walks = new ConcurrentLinkedQueue<>();

        Run run = run(
                "walk-future",
                """
                sourceError: Error()
                child: (() => {
                    sourceError.signal()
                }).future()

                Error.handle(
                    () => { child.value() },
                    (caught) => { caught }
                )
                """,
                true,
                true,
                walks);

        printWalks("future-resignal", walks);

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                run.outcome().state());

        assertEquals(
                2,
                run.observations().size(),
                "Producer and consumer must expose separate transfers");

        assertEquals(
                2,
                walks.size(),
                "Each occurrence must capture its own physical walk");

        ProtosObjectValue result =
                assertInstanceOf(ProtosObjectValue.class, run.outcome().value());

        for (Observation observation : run.observations()) {
            assertSame(
                    result,
                    observation.error(),
                    "Both occurrences carry the producer's exact Error");
        }
    }
}
