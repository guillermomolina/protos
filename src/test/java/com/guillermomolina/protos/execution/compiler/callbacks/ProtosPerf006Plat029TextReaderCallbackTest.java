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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.*;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.callables.ProtosSuspensionCapableNativeClosureBody;
import com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006Plat029TextReaderCallbackTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void compatibleReadersSharePlanWithIndependentCancellationAndLateReadAhead() throws Exception {
        try (var engine = org.graalvm.polyglot.Engine.create();
                Context first = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).engine(engine).build();
                Context second = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).engine(engine).build()) {
            Fixture[] fixtures = new Fixture[2];
            ProtosObjectValue[] readers = new ProtosObjectValue[2];
            ProtosFutureValue[] lower = new ProtosFutureValue[2];
            ProtosFutureValue[] outer = new ProtosFutureValue[2];
            Object[] plans = new Object[2];
            AtomicInteger[] reads = {new AtomicInteger(), new AtomicInteger()};
            AtomicInteger[] cancels = {new AtomicInteger(), new AtomicInteger()};
            int installation = 0;
            for (Context context : List.of(first, second)) {
                context.initialize(ProtosLanguage.ID);
                context.enter();
                try {
                    int index = installation++;
                    Fixture f = fixture();
                    fixtures[index] = f;
                    lower[index] = future(f);
                    lower[index].attachCancellationProducer(cancels[index]::incrementAndGet);
                    f.source.createLocalSlot("read", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        assertTrue(activation.task().isEmpty());
                        assertTrue(activation.deferredCPrimeOperationForRuntime().isPresent());
                        reads[index].incrementAndGet();
                        return lower[index];
                    }));
                    readers[index] = reader(f, false);
                    f.module.context().createLocalSlot("reader", readers[index]);
                    plans[index] = ProtosLanguageContext.current().textReaderCPrimePlanForRuntime();
                    outer[index] = invokeCPrimeReturningFuture(LANGUAGE_REF.get(null), f,
                            "reader.readText()", "shared-reader-pending.protos");
                    assertTrue(f.domain.dispatchOne());
                    assertEquals(ProtosFutureValue.State.PENDING, outer[index].state());
                    assertEquals(1, reads[index].get());
                } finally {
                    context.leave();
                }
            }
            assertSame(plans[0], plans[1]);
            assertNotSame(readers[0], readers[1]);
            assertNotSame(fixtures[0].source, fixtures[1].source);
            assertNotSame(fixtures[0].domain, fixtures[1].domain);
            first.enter();
            try {
                Fixture f = fixtures[0];
                assertTrue(outer[0].cancelRequest());
                assertEquals(1, cancels[0].get());
                assertEquals(0, cancels[1].get());
                assertTrue(lower[0].resolve(bytes(f.prelude, 65, 90), f.module));
                for (int step = 0; step < 32 && f.domain.dispatchOne(); step++) {
                    // Bounded Actor-local cleanup of the cancelled operation.
                }
                assertFalse(f.domain.dispatchOne());
                assertEquals(ProtosFutureValue.State.CANCELLED, outer[0].state());
                f.module = siblingModule(f.module);
                ProtosFutureValue next = invokeCPrimeReturningFuture(LANGUAGE_REF.get(null), f,
                        "reader.readText()", "shared-reader-late.protos");
                assertEquals("AZ", assertInstanceOf(ProtosStringValue.class, next.resolvedValue().orElseThrow()).value());

                assertEquals(1, reads[0].get(), "late data must not invoke the source again");
            } finally {
                first.leave();
            }
            assertEquals(ProtosFutureValue.State.PENDING, outer[1].state());
            second.enter();
            try {
                Fixture f = fixtures[1];
                assertTrue(lower[1].resolve(bytes(f.prelude, 66, 89), f.module));
                assertEquals(ProtosFutureValue.State.PENDING, outer[1].state());
                for (int step = 0; step < 32 && f.domain.dispatchOne(); step++) {
                    // Resume only this reader's retained operation.
                }
                assertFalse(f.domain.dispatchOne());
                assertEquals(ProtosFutureValue.State.RESOLVED, outer[1].state());
                assertEquals("BY", assertInstanceOf(ProtosStringValue.class, outer[1].resolvedValue().orElseThrow()).value());

                assertEquals(1, reads[1].get());
                assertEquals(0, cancels[1].get());
                assertEquals(0, f.domain.liveTaskCount());
            } finally {
                second.leave();
            }
            assertEquals(ProtosFutureValue.State.CANCELLED, outer[0].state());
        }
    }

    @Test
    void readLineRepeatsSuspendibleGuestReadsInsideOneOperationOwnedCPrime()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue gate1 = future(f);
            ProtosFutureValue gate2 = future(f);
            ProtosFutureValue lower1 = future(f);
            ProtosFutureValue lower2 = future(f);
            lower1.resolve(bytes(f.prelude, 'A'), f.module);
            lower2.resolve(bytes(f.prelude, '\n'), f.module);
            AtomicInteger reads = new AtomicInteger();

            f.module.context().createLocalSlot(
                    "readProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                reads.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            f.module.context().createLocalSlot(
                    "readGate",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> reads.get() == 1 ? gate1 : gate2));
            f.module.context().createLocalSlot(
                    "nextRead",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> reads.get() == 1 ? lower1 : lower2));
            f.source.createLocalSlot(
                    "read",
                    sourceClosure(
                            scope.language(),
                            f.module,
                            "(max) => { readProbe()\nreadGate().value()\nnextRead() }",
                            "plat029-text-reader-repeat-source-read.protos"));

            ProtosObjectValue reader = reader(f, false);
            f.module.context().createLocalSlot("reader", reader);

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "reader.readLine()",
                            "plat029-text-reader-read-line.protos");
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertEquals(0, reads.get());
            assertEquals(0, f.domain.liveTaskCount());

            assertTrue(f.domain.dispatchOne());
            assertEquals(1, reads.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertEquals(0, f.domain.liveTaskCount());

            assertTrue(gate1.resolve(ProtosNullValue.INSTANCE, f.module));
            assertEquals(
                    1,
                    reads.get(),
                    "Future terminalization must not resume source.read guest code inline");
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(f.domain.dispatchOne());
            assertEquals(
                    2,
                    reads.get(),
                    "the same C-prime operation must perform the second required source.read");
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(gate2.resolve(ProtosNullValue.INSTANCE, f.module));
            assertEquals(2, reads.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.RESOLVED, outer.state());
            assertEquals(
                    "A",
                    assertInstanceOf(ProtosStringValue.class, outer.resolvedValue().orElseThrow())
                            .value());
            assertEquals(2, reads.get(), "source callback prefix must never replay");
            assertEquals(0, f.domain.liveTaskCount());
            assertFalse(f.domain.dispatchOne());
        }

        System.out.println("PLAT029_TEXT_READER_REPEATED_CALLBACK_CPRIME=PASS");
        System.out.println("PLAT029_TEXT_READER_CALLBACK_REPLAY=NO");
        System.out.println("PLAT029_TEXT_READER_BACKEND_INLINE_GUEST_REENTRY=NO");
    }

    @Test
    void readLineProjectsImmediateAndDeferredLowerFuturesWithoutReplay() throws Exception {
        try (LanguageScope scope = languageScope()) {
            for (boolean firstReady : new boolean[] {true, false}) {
                Fixture f = fixture();

                ProtosFutureValue first = future(f);
                ProtosFutureValue second = future(f);
                ProtosFutureValue ready = firstReady ? first : second;
                ProtosFutureValue pending = firstReady ? second : first;

                assertTrue(ready.resolve(
                        bytes(f.prelude, firstReady ? 'A' : '\n'), f.module));

                AtomicInteger reads = new AtomicInteger();

                f.source.createLocalSlot(
                        "read",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    assertTrue(activation.task().isEmpty());
                                    assertTrue(activation.deferredCPrimeOperationForRuntime().isPresent());

                                    int index = reads.getAndIncrement();
                                    assertTrue(index < 2, "source read must not replay");
                                    return index == 0 ? first : second;
                                }));

                f.module.context().createLocalSlot(
                        "reader", reader(f, false));

                ProtosFutureValue outer = invokeCPrimeReturningFuture(
                        scope.language(),
                        f,
                        "reader.readLine()",
                        "reader-ready-deferred.protos");

                assertTrue(f.domain.dispatchOne());

                int before = firstReady ? 2 : 1;

                assertEquals(before, reads.get());
                assertEquals(ProtosFutureValue.State.PENDING, outer.state());
                assertEquals(0, f.domain.liveTaskCount());

                assertTrue(pending.resolve(
                        bytes(f.prelude, firstReady ? '\n' : 'A'), f.module));

                assertEquals(before, reads.get());
                assertEquals(ProtosFutureValue.State.PENDING, outer.state());

                for (int step = 0; step < 16 && f.domain.dispatchOne(); step++) {
                    // Drain only the retained operation and its terminal bookkeeping.
                }

                assertFalse(f.domain.dispatchOne());
                assertEquals(ProtosFutureValue.State.RESOLVED, outer.state());
                assertEquals(
                        "A",
                        assertInstanceOf(
                                ProtosStringValue.class,
                                outer.resolvedValue().orElseThrow()).value());
                assertEquals(2, reads.get());
                assertEquals(0, f.domain.liveTaskCount());
            }
        }
    }

    @Test
    void cancelledReadPreservesLateReadAheadWithoutBackendGuestReentry()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue lower = future(f);
            AtomicInteger reads = new AtomicInteger();
            AtomicInteger lowerCancelRequests = new AtomicInteger();
            lower.attachCancellationProducer(lowerCancelRequests::incrementAndGet);

            f.source.createLocalSlot(
                    "read",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                reads.incrementAndGet();
                                assertTrue(activation.task().isEmpty());
                                assertTrue(activation.deferredCPrimeOperationForRuntime().isPresent());
                                return lower;
                            }));
            ProtosObjectValue reader = reader(f, false);
            f.module.context().createLocalSlot("reader", reader);

            ProtosFutureValue cancelled =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "reader.readText()",
                            "plat029-text-reader-cancelled-read.protos");
            assertTrue(f.domain.dispatchOne());
            assertEquals(1, reads.get());
            assertEquals(ProtosFutureValue.State.PENDING, cancelled.state());

            assertTrue(cancelled.cancelRequest());
            assertEquals(ProtosFutureValue.State.CANCELLED, cancelled.state());
            assertEquals(1, lowerCancelRequests.get());
            assertEquals(0, f.domain.liveTaskCount());

            assertTrue(lower.resolve(bytes(f.prelude, 'Z'), f.module));
            assertEquals(
                    ProtosFutureValue.State.CANCELLED,
                    cancelled.state(),
                    "late lower completion must not rewrite the cancelled outer Future");
            assertEquals(1, reads.get(), "late completion must not invoke guest code");

            ProtosActivation sibling = siblingModule(f.module);
            f.module = sibling;
            ProtosFutureValue next =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "reader.readText()",
                            "plat029-text-reader-late-read-ahead.protos");
            assertEquals(ProtosFutureValue.State.RESOLVED, next.state());
            assertEquals(
                    "Z",
                    assertInstanceOf(ProtosStringValue.class, next.resolvedValue().orElseThrow())
                            .value());
            assertEquals(
                    1,
                    reads.get(),
                    "late bytes from the cancelled read must feed the next ordered read");
            assertFalse(f.domain.dispatchOne());
        }

        System.out.println("PLAT029_TEXT_READER_LATE_READ_AHEAD=PASS");
        System.out.println("PLAT029_TEXT_READER_LATE_CALLBACK_GUEST_REENTRY=NO");
    }

    @SuppressWarnings("try")
    @Test
    void readOperationsAreSuspensionCapableButCloseRemainsOutsideThisSlice()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            f.source.createLocalSlot(
                    "read",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                ProtosFutureValue eof = future(f);
                                eof.resolve(ProtosNullValue.INSTANCE, activation);
                                return eof;
                            }));
            ProtosObjectValue reader = reader(f, false);

            Object readTextSlot = reader.readLocalSlot("readText").orElseThrow();
            Object readLineSlot = reader.readLocalSlot("readLine").orElseThrow();
            Object closeSlot = reader.readLocalSlot("close").orElseThrow();
            assertInstanceOf(
                    ProtosSuspensionCapableNativeClosureBody.class,
                    assertInstanceOf(ProtosClosureValue.class, readTextSlot).nativeBody().orElseThrow());
            assertInstanceOf(
                    ProtosSuspensionCapableNativeClosureBody.class,
                    assertInstanceOf(ProtosClosureValue.class, readLineSlot).nativeBody().orElseThrow());
            assertFalse(
                    assertInstanceOf(ProtosClosureValue.class, closeSlot).nativeBody().orElseThrow()
                            instanceof ProtosSuspensionCapableNativeClosureBody);
        }

        System.out.println("PLAT029_TEXT_READER_READ_CALLBACK_CPRIME=YES");
        System.out.println("PLAT029_TEXT_READER_CLOSE_INCLUDED=NO");
    }

    /*
     * PLAT070: an internal control transfer escaping the guest source.read callback unwinds
     * directly through the operation-owned C-prime. Its TryFinally applies the TextReader
     * invocation-failure lane exactly once (a non-Error transfer maps to IOError); the transfer
     * keeps its identity, the read prefix is never replayed and later reads are not blocked.
     */
    @Test
    void plat070DirectNonLocalReturnFromSourceReadAppliesTheFailureLaneOnce()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosReturnHome home = new ProtosReturnHome();
            AtomicInteger reads = probe(f, "readProbe");
            f.module.context().createLocalSlot(
                    "returnToOwner",
                    homedSourceClosure(
                            scope.language(), f.module, "() => { ^1 }",
                            "plat070-text-reader-return-read-outer.protos", home));
            f.source.createLocalSlot(
                    "read",
                    sourceClosure(
                            scope.language(), f.module, "(max) => { readProbe()\nreturnToOwner() }",
                            "plat070-text-reader-return-read.protos"));
            f.module.context().createLocalSlot("reader", reader(f, false));

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "reader.readLine()",
                            "plat070-text-reader-nlr.protos");
            ControlFlowException escaped = dispatchCapturingTransfer(f.domain);

            assertNotNull(escaped, "the original transfer leaves the dispatch");
            assertSame(home, ((ProtosNonLocalReturnException) escaped).target());
            assertEquals(1, reads.get());
            assertIoErrorFailure(f, outer);
            assertLaterReadNotBlocked(scope.language(), f);
        }

        System.out.println("PLAT070_TEXT_READER_NLR_ACCOUNTED=PASS");
    }

    @Test
    void plat070CancellationFromSourceReadKeepsIdentityAndAppliesTheFailureLaneOnce()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosTaskCancellationException cancellation = new ProtosTaskCancellationException();
            AtomicInteger reads = new AtomicInteger();
            f.source.createLocalSlot(
                    "read",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                reads.incrementAndGet();
                                throw cancellation;
                            }));
            f.module.context().createLocalSlot("reader", reader(f, false));

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "reader.readLine()",
                            "plat070-text-reader-cancel.protos");

            assertSame(cancellation, dispatchCapturingTransfer(f.domain));
            assertEquals(1, reads.get());
            assertIoErrorFailure(f, outer);
            assertLaterReadNotBlocked(scope.language(), f);
        }

        System.out.println("PLAT070_TEXT_READER_CANCELLATION_ACCOUNTED=PASS");
    }

    @Test
    void plat070GuestErrorFromSourceReadKeepsItsExactIdentity() throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosObjectValue failure = ProtosCoreErrors.newError(f.module);
            f.module.context().createLocalSlot("failure", failure);
            AtomicInteger reads = probe(f, "readProbe");
            f.source.createLocalSlot(
                    "read",
                    sourceClosure(
                            scope.language(), f.module,
                            "(max) => { readProbe()\nfailure.signal() }",
                            "plat070-text-reader-error-read.protos"));
            f.module.context().createLocalSlot("reader", reader(f, false));

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "reader.readLine()",
                            "plat070-text-reader-error.protos");

            assertNull(dispatchCapturingTransfer(f.domain), "a guest Error is not a transfer");
            assertEquals(1, reads.get());
            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(failure, outer.failedError().orElseThrow());
        }

        System.out.println("PLAT070_TEXT_READER_GUEST_ERROR_IDENTITY=PRESERVED");
    }

    @Test
    void plat070NonLocalReturnAfterSuspendedSourceReadAppliesTheFailureLaneOnce()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosReturnHome home = new ProtosReturnHome();
            ProtosFutureValue gate = future(f);
            AtomicInteger reads = probe(f, "readProbe");
            f.module.context().createLocalSlot(
                    "readGate",
                    ProtosClosureValue.externalClosure( (activation, supplied) -> gate));
            f.module.context().createLocalSlot(
                    "returnToOwner",
                    homedSourceClosure(
                            scope.language(), f.module, "() => { ^1 }",
                            "plat070-text-reader-suspended-read-outer.protos", home));
            f.source.createLocalSlot(
                    "read",
                    sourceClosure(
                            scope.language(), f.module,
                            "(max) => { readProbe()\nreadGate().value()\nreturnToOwner() }",
                            "plat070-text-reader-suspended-read.protos"));
            f.module.context().createLocalSlot("reader", reader(f, false));

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "reader.readLine()",
                            "plat070-text-reader-suspended.protos");
            assertNull(dispatchCapturingTransfer(f.domain));
            assertEquals(1, reads.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, f.module));
            ControlFlowException escaped = dispatchCapturingTransfer(f.domain);
            assertNotNull(escaped);
            assertSame(home, ((ProtosNonLocalReturnException) escaped).target());
            assertEquals(1, reads.get(), "the suspended read prefix is never replayed");
            assertIoErrorFailure(f, outer);
            assertLaterReadNotBlocked(scope.language(), f);
        }

        System.out.println("PLAT070_TEXT_READER_NLR_AFTER_SUSPENSION=PASS");
    }

    private static AtomicInteger probe(Fixture f, String name) {
        AtomicInteger count = new AtomicInteger();
        f.module.context().createLocalSlot(
                name,
                ProtosClosureValue.externalClosure(
                        (activation, supplied) -> {
                            count.incrementAndGet();
                            return ProtosNullValue.INSTANCE;
                        }));
        return count;
    }

    /** A later read reaches a terminal state: no operation is left blocked behind the failure. */
    private static void assertLaterReadNotBlocked(ProtosLanguage language, Fixture f)
            throws Exception {
        f.module = siblingModule(f.module);
        ProtosFutureValue later =
                invokeCPrimeReturningFuture(
                        language, f, "reader.readLine()", "plat070-text-reader-later.protos");
        dispatchCapturingTransfer(f.domain);
        assertNotEquals(ProtosFutureValue.State.PENDING, later.state());
        assertEquals(0, f.domain.liveTaskCount());
    }

    private static void assertIoErrorFailure(Fixture f, ProtosFutureValue outer) {
        assertEquals(ProtosFutureValue.State.FAILED, outer.state());
        assertSame(
                f.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                outer.failedError().orElseThrow().parent().orElseThrow());
    }

    /** Dispatches until idle; answers the internal transfer that left a dispatch, or null. */
    private static ControlFlowException dispatchCapturingTransfer(
            ProtosActorExecutionDomain domain) {
        ControlFlowException escaped = null;
        for (int dispatches = 0; dispatches < 32; dispatches++) {
            try {
                if (!domain.dispatchOne()) {
                    return escaped;
                }
            } catch (ControlFlowException transfer) {
                escaped = transfer;
            }
        }
        throw new AssertionError("TextReader C-prime did not become idle");
    }

    /** A source Closure whose ^ targets {@code home} (a Task-free home: a valid transfer). */
    private static ProtosClosureValue homedSourceClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            String characters,
            String sourceName,
            ProtosReturnHome home)
            throws Exception {
        CanonicalClosure definition = closureDefinition(characters);
        ProtosClosureExecutionPlan plan =
                ProtosClosureExecutionPlan.bytecode(
                        definition, language, source(characters, sourceName));
        return new ProtosClosureValue(
                definition,
                creator.lexicalContextsForClosureCapture(),
                creator.receiver(),
                creator.methodHome().orElse(null),
                home,
                creator.prelude().orElseThrow(),
                plan);
    }

    private static ProtosFutureValue invokeCPrimeReturningFuture(
            ProtosLanguage language,
            Fixture fixture,
            String characters,
            String sourceName)
            throws Exception {
        ProtosTask caller =
                execute(
                        fixture.domain,
                        fixture.module,
                        lowerRoot(language, characters, sourceName));
        assertTrue(fixture.domain.dispatchOne());
        assertEquals(ProtosTask.State.COMPLETED, caller.state());
        return assertInstanceOf(ProtosFutureValue.class, caller.result().orElseThrow());
    }

    private static ProtosObjectValue reader(Fixture f, boolean owning) {
        return assertInstanceOf(
                ProtosObjectValue.class,
                ProtosInvocation.invokeMessage(
                        f.prelude.bindings().readLocalSlot("TextReader").orElseThrow(),
                        owning ? "owning" : "call",
                        List.of(f.source, f.encoding),
                        f.module));
    }

    private static ProtosFutureValue future(Fixture f) {
        return new ProtosFutureValue(f.prelude.futurePrototype(), f.domain);
    }

    private static Fixture fixture() throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        ProtosActivation module =
                prelude.newModuleActivation(
                        new ProtosActorModuleState(),
                        null,
                        prelude.newExecutionContext(),
                        domain);
        ProtosObjectValue source = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosEncodingValue encoding =
                assertInstanceOf(
                        ProtosEncodingValue.class,
                        prelude.encodingPrototype().readLocalSlot("UTF8").orElseThrow());
        return new Fixture(prelude, domain, module, source, encoding);
    }

    private static ProtosActivation siblingModule(ProtosActivation module) {
        return module.prelude().orElseThrow().newModuleActivation(
                module.actorModuleState(),
                module.currentModuleKey().orElse(null),
                module.context(),
                module.executionDomain());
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

    private static ProtosTask execute(
            ProtosActorExecutionDomain domain,
            ProtosActivation activation,
            ProtosBytecodeRootNode root) {
        return domain.createTask(
                null,
                current ->
                        ProtosBytecodeTaskExecution.execute(
                                current,
                                root.getCallTarget(),
                                activation));
    }

    private static ProtosBytecodeRootNode lowerRoot(
            ProtosLanguage language,
            String characters,
            String sourceName)
            throws Exception {
        return new CanonicalToBytecodeLowerer(language, source(characters, sourceName))
                .lowerRoot(canonicalize(characters));
    }

    private static CanonicalClosure closureDefinition(String characters) {
        CanonicalSequence sequence = canonicalize(characters);
        assertEquals(1, sequence.expressions().size());
        return (CanonicalClosure) sequence.expressions().get(0);
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer().canonicalize(new ProtosParser(characters).parseProgram());
    }

    private static Source source(String characters, String sourceName) throws Exception {
        return Source.newBuilder(ProtosLanguage.ID, characters, sourceName).build();
    }

    private static ProtosBytesValue bytes(ProtosPrelude prelude, int... values) {
        ProtosBytesValue bytes = new ProtosBytesValue(prelude.bytesPrototypeForRuntime());
        for (int value : values) {
            bytes.indexedAdd(Long.valueOf(value));
        }
        return bytes;
    }

    private static LanguageScope languageScope() {
        Context context = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).build();
        context.initialize(ProtosLanguage.ID);
        context.enter();
        return new LanguageScope(context, LANGUAGE_REF.get(null));
    }

    private static final class Fixture {
        final ProtosPrelude prelude;
        final ProtosActorExecutionDomain domain;
        ProtosActivation module;
        final ProtosObjectValue source;
        final ProtosEncodingValue encoding;

        Fixture(
                ProtosPrelude prelude,
                ProtosActorExecutionDomain domain,
                ProtosActivation module,
                ProtosObjectValue source,
                ProtosEncodingValue encoding) {
            this.prelude = prelude;
            this.domain = domain;
            this.module = module;
            this.source = source;
            this.encoding = encoding;
        }
    }

    private record LanguageScope(Context context, ProtosLanguage language)
            implements AutoCloseable {
        @Override
        public void close() {
            context.leave();
            context.close();
        }
    }
}
