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

final class ProtosPerf006Plat031BufferedWriterCPrimeTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void compatibleWritersSharePlanButKeepSuspendedOutputAndCompletionLocal() throws Exception {
        try (var engine = org.graalvm.polyglot.Engine.create();
                Context first = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).engine(engine).build();
                Context second = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).engine(engine).build()) {
            Fixture[] fixtures = new Fixture[2];
            ProtosObjectValue[] writers = new ProtosObjectValue[2];
            ProtosFutureValue[] gates = new ProtosFutureValue[2];
            ProtosFutureValue[] lower = new ProtosFutureValue[2];
            ProtosFutureValue[] outer = new ProtosFutureValue[2];
            Object[] plans = new Object[2];
            AtomicInteger[] flushes = {new AtomicInteger(), new AtomicInteger()};
            List<List<List<Object>>> outputs = List.of(new java.util.ArrayList<>(), new java.util.ArrayList<>());
            int installation = 0;
            for (Context context : List.of(first, second)) {
                context.initialize(ProtosLanguage.ID);
                context.enter();
                try {
                    int index = installation++;
                    Fixture f = fixture();
                    fixtures[index] = f;
                    gates[index] = future(f);
                    lower[index] = future(f);
                    lower[index].resolve(f.target, f.module);
                    f.module.context().createLocalSlot("gate", gates[index]);
                    f.module.context().createLocalSlot("lower", lower[index]);
                    f.module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        assertTrue(activation.task().isEmpty());
                        assertTrue(activation.deferredCPrimeOperationForRuntime().isPresent());
                        ProtosBytesValue payload = assertInstanceOf(ProtosBytesValue.class, supplied.get(0));
                        outputs.get(index).add(payload.indexedSnapshot());
                        return ProtosNullValue.INSTANCE;
                    }));
                    f.target.createLocalSlot("write", sourceClosure(LANGUAGE_REF.get(null), f.module,
                            "(payload) => { probe(payload)\ngate.value()\nlower }", "shared-writer-target.protos"));
                    writers[index] = writer(f);
                    ProtosFutureValue buffered = assertInstanceOf(ProtosFutureValue.class,
                            ProtosInvocation.invokeMessage(writers[index], "write",
                                    List.of(bytes(f.prelude, 65 + index)), f.module));
                    assertEquals(ProtosFutureValue.State.RESOLVED, buffered.state());
                    f.target.createLocalSlot("flush", ProtosClosureValue.externalClosure( (activation, supplied) -> {
                        flushes[index].incrementAndGet();
                        ProtosFutureValue resolved = future(f);
                        resolved.resolve(f.target, activation);
                        return resolved;
                    }));
                    f.module.context().createLocalSlot("writer", writers[index]);
                    plans[index] = ProtosLanguageContext.current().bufferedByteWriterCPrimePlanForRuntime();
                    outer[index] = invokeCPrimeReturningFuture(LANGUAGE_REF.get(null), f,
                            "writer.flush()", "shared-writer-pending.protos");
                    assertTrue(f.domain.dispatchOne());
                    assertEquals(ProtosFutureValue.State.PENDING, outer[index].state());
                    assertEquals(List.of(List.of(65L + index)), outputs.get(index));
                } finally {
                    context.leave();
                }
            }
            assertSame(plans[0], plans[1]);
            assertNotSame(writers[0], writers[1]);
            assertNotSame(fixtures[0].target, fixtures[1].target);
            assertNotSame(fixtures[0].domain, fixtures[1].domain);
            second.enter();
            try {
                Fixture f = fixtures[1];
                assertTrue(gates[1].resolve(ProtosNullValue.INSTANCE, f.module));
                assertEquals(ProtosFutureValue.State.PENDING, outer[1].state());
                for (int step = 0; step < 32 && f.domain.dispatchOne(); step++) {
                    // Only the second writer is runnable.
                }
                assertEquals(ProtosFutureValue.State.RESOLVED, outer[1].state());
                assertSame(writers[1], outer[1].resolvedValue().orElseThrow());

                // A second flush observes the now-empty invocation-local buffer.
                ProtosFutureValue empty = invokeCPrimeReturningFuture(LANGUAGE_REF.get(null), f,
                        "writer.flush()", "shared-writer-empty-buffer.protos");
                for (int step = 0; step < 32 && f.domain.dispatchOne(); step++) {
                    // Flush without resending the earlier payload.
                }
                assertEquals(ProtosFutureValue.State.RESOLVED, empty.state());
                assertEquals(1, outputs.get(1).size());
                assertEquals(2, flushes[1].get());
                assertFalse(f.domain.dispatchOne());
            } finally {
                second.leave();
            }
            assertEquals(ProtosFutureValue.State.PENDING, outer[0].state());
            assertEquals(List.of(List.of(65L)), outputs.get(0));
            first.enter();
            try {
                Fixture f = fixtures[0];
                assertTrue(outer[0].cancelRequest());
                assertEquals(ProtosFutureValue.State.PENDING, outer[0].state(),
                        "an in-flight first effect keeps cancellation pending until its outcome is known");
                assertTrue(gates[0].resolve(ProtosNullValue.INSTANCE, f.module));
                for (int step = 0; step < 32 && f.domain.dispatchOne(); step++) {
                    // Resume the first writer without replaying its prefix.
                }
                assertEquals(ProtosFutureValue.State.RESOLVED, outer[0].state());
                assertEquals(ProtosFutureValue.State.RESOLVED, outer[1].state(),
                        "the other writer's completed output is independent of cancellation");
                assertSame(writers[0], outer[0].resolvedValue().orElseThrow());
                assertEquals(List.of(List.of(65L)), outputs.get(0));
                assertEquals(List.of(List.of(66L)), outputs.get(1));
                assertFalse(f.domain.dispatchOne());
                assertEquals(0, f.domain.liveTaskCount());
            } finally {
                first.leave();
            }
        }
    }

    @Test
    void bufferedFlushOwnsWriteAndFlushGuestCallbacksInOneCPrime() throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue writeGate = future(f);
            ProtosFutureValue writeLower = future(f);
            ProtosFutureValue flushGate = future(f);
            ProtosFutureValue flushLower = future(f);
            AtomicInteger writes = new AtomicInteger();
            AtomicInteger flushes = new AtomicInteger();

            f.module.context().createLocalSlot(
                    "writeProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                writes.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            f.module.context().createLocalSlot(
                    "flushProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                flushes.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            f.module.context().createLocalSlot(
                    "writeGate",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> writeGate));
            f.module.context().createLocalSlot(
                    "flushGate",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> flushGate));
            f.module.context().createLocalSlot(
                    "nextWrite",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> writeLower));
            f.module.context().createLocalSlot(
                    "nextFlush",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> flushLower));

            f.target.createLocalSlot(
                    "write",
                    sourceClosure(
                            scope.language(),
                            f.module,
                            "(bytes) => { writeProbe()\nwriteGate().value()\nnextWrite() }",
                            "plat031-buffered-writer-target-write.protos"));
            f.target.createLocalSlot(
                    "flush",
                    sourceClosure(
                            scope.language(),
                            f.module,
                            "() => { flushProbe()\nflushGate().value()\nnextFlush() }",
                            "plat031-buffered-writer-target-flush.protos"));

            ProtosObjectValue writer = writer(f);
            ProtosFutureValue buffered =
                    assertInstanceOf(
                            ProtosFutureValue.class,
                            ProtosInvocation.invokeMessage(
                                    writer,
                                    "write",
                                    List.of(bytes(f.prelude, 1, 2, 3)),
                                    f.module));
            assertEquals(ProtosFutureValue.State.RESOLVED, buffered.state());

            f.module.context().createLocalSlot("writer", writer);
            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "writer.flush()",
                            "plat031-buffered-writer-flush.protos");
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertEquals(0, writes.get());
            assertEquals(0, flushes.get());
            assertEquals(0, f.domain.liveTaskCount());

            assertTrue(f.domain.dispatchOne());
            assertEquals(1, writes.get());
            assertEquals(0, flushes.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(writeGate.resolve(ProtosNullValue.INSTANCE, f.module));
            assertEquals(1, writes.get());
            assertEquals(0, flushes.get());
            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertEquals(0, flushes.get());

            assertTrue(writeLower.resolve(f.target, f.module));
            assertEquals(0, flushes.get(), "lower write completion must not invoke guest flush inline");
            assertTrue(f.domain.dispatchOne());
            assertEquals(1, writes.get());
            assertEquals(1, flushes.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(flushGate.resolve(ProtosNullValue.INSTANCE, f.module));
            assertEquals(1, flushes.get());
            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(flushLower.resolve(f.target, f.module));
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.RESOLVED, outer.state());
            assertSame(writer, outer.resolvedValue().orElseThrow());
            assertEquals(1, writes.get());
            assertEquals(1, flushes.get());
            assertEquals(0, f.domain.liveTaskCount());
            assertFalse(f.domain.dispatchOne());
        }

        System.out.println("PLAT031_BUFFERED_WRITER_FLUSH_CALLBACK_CPRIME=PASS");
        System.out.println("PLAT031_BUFFERED_WRITER_WRITE_CALLBACK_REPLAY=NO");
        System.out.println("PLAT031_BUFFERED_WRITER_FLUSH_CALLBACK_REPLAY=NO");
        System.out.println("PLAT031_BUFFERED_WRITER_HIDDEN_TASK=NO");
        System.out.println("PLAT031_BUFFERED_WRITER_BACKEND_INLINE_GUEST_REENTRY=NO");
    }

    @Test
    void unknownLowerWriteFailureBeatsPendingOuterCancellationUnderD117()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue lower = future(f);
            AtomicInteger cancels = new AtomicInteger();
            AtomicInteger flushes = new AtomicInteger();
            lower.attachCancellationProducer(cancels::incrementAndGet);

            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> lower));
            f.target.createLocalSlot(
                    "flush",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                flushes.incrementAndGet();
                                ProtosFutureValue resolved = future(f);
                                resolved.resolve(f.target, activation);
                                return resolved;
                            }));

            ProtosObjectValue writer = writer(f);
            ProtosInvocation.invokeMessage(
                    writer,
                    "write",
                    List.of(bytes(f.prelude, 4, 5, 6)),
                    f.module);
            f.module.context().createLocalSlot("writer", writer);

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "writer.flush()",
                            "plat031-buffered-writer-d117-failure.protos");
            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(outer.cancelRequest());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertEquals(1, cancels.get());

            ProtosObjectValue exact =
                    ProtosCoreErrors.newOccurrence(
                            f.module,
                            ProtosCoreErrors.StandardError.I_O_ERROR);
            assertTrue(lower.fail(exact));
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(exact, outer.failedError().orElseThrow());
            assertEquals(0, flushes.get());
        }

        System.out.println("D117_BUFFERED_CPRIME_UNKNOWN_EFFECT_FAILURE=EXACT");
        System.out.println("D117_BUFFERED_CPRIME_PENDING_CANCEL_OVERRIDDEN_BY_FAILURE=YES");
    }

    @Test
    void independentlyCancelledFirstLowerIsFailureNotOuterCancellation()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue lower = future(f);
            AtomicInteger flushes = new AtomicInteger();

            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> lower));
            f.target.createLocalSlot(
                    "flush",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                flushes.incrementAndGet();
                                ProtosFutureValue resolved = future(f);
                                resolved.resolve(f.target, activation);
                                return resolved;
                            }));

            ProtosObjectValue writer = writer(f);
            ProtosInvocation.invokeMessage(
                    writer,
                    "write",
                    List.of(bytes(f.prelude, 7, 8)),
                    f.module);
            f.module.context().createLocalSlot("writer", writer);

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "writer.flush()",
                            "plat031-buffered-writer-lower-cancel.protos");
            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(lower.cancelTerminal());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertTrue(f.domain.dispatchOne());

            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(
                    f.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                    outer.failedError().orElseThrow().parent().orElseThrow());
            assertEquals(0, flushes.get());
        }

        System.out.println("D117_BUFFERED_CPRIME_ZERO_EFFECT_LOWER_CANCEL=FAILURE_WITHOUT_OUTER_CUTOVER");
    }

    @Test
    void cancelledPostCommitLowerFlushIsCommittedFailure() throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosFutureValue lowerFlush = future(f);

            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                ProtosFutureValue resolved = future(f);
                                resolved.resolve(f.target, activation);
                                return resolved;
                            }));
            f.target.createLocalSlot(
                    "flush",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> lowerFlush));

            ProtosObjectValue writer = writer(f);
            ProtosInvocation.invokeMessage(
                    writer,
                    "write",
                    List.of(bytes(f.prelude, 9)),
                    f.module);
            f.module.context().createLocalSlot("writer", writer);

            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(),
                            f,
                            "writer.flush()",
                            "plat031-buffered-writer-postcommit-cancel.protos");

            assertTrue(f.domain.dispatchOne());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(lowerFlush.cancelTerminal());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());
            assertTrue(f.domain.dispatchOne());

            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(
                    f.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                    outer.failedError().orElseThrow().parent().orElseThrow());
        }

        System.out.println("D117_BUFFERED_CPRIME_POST_COMMIT_LOWER_CANCEL=FAILURE");
    }

    @SuppressWarnings("try")
    @Test
    void bufferedFlushIsSuspensionCapableWhileWriteAndCloseRemainOrdinary()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                ProtosFutureValue resolved = future(f);
                                resolved.resolve(f.target, activation);
                                return resolved;
                            }));

            ProtosObjectValue writer = writer(f);

            ProtosClosureValue write =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            writer.readLocalSlot("write").orElseThrow());
            ProtosClosureValue flush =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            writer.readLocalSlot("flush").orElseThrow());
            ProtosClosureValue close =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            writer.readLocalSlot("close").orElseThrow());

            assertFalse(
                    write.nativeBody().orElseThrow()
                            instanceof ProtosSuspensionCapableNativeClosureBody);
            assertInstanceOf(
                    ProtosSuspensionCapableNativeClosureBody.class,
                    flush.nativeBody().orElseThrow());
            assertFalse(
                    close.nativeBody().orElseThrow()
                            instanceof ProtosSuspensionCapableNativeClosureBody);
        }

        System.out.println("PLAT031_BUFFERED_WRITER_FLUSH_SUSPENSION_CAPABLE=YES");
        System.out.println("PLAT031_BUFFERED_WRITER_WRITE_LOCAL_LEAF=YES");
        System.out.println("PLAT031_BUFFERED_WRITER_CLOSE_INCLUDED=NO");
    }

    /*
     * PLAT070: an internal control transfer escaping either buffered-flush phase is accounted as
     * the failed target invocation of exactly the phase it interrupted; neither the write nor the
     * flush is invoked again, and the transfer keeps its identity.
     */
    private enum Phase { FIRST_WRITE, FOLLOWUP_FLUSH }

    private enum Escape { NON_LOCAL_RETURN, CANCELLATION }

    @Test
    void plat070NonLocalReturnEscapingTheInitialWriteIsAccountedToTheFirstPhase()
            throws Exception {
        assertPhaseEscape(Phase.FIRST_WRITE, Escape.NON_LOCAL_RETURN);
        System.out.println("PLAT070_BUFFERED_WRITER_NLR_FIRST_PHASE=PASS");
    }

    @Test
    void plat070NonLocalReturnEscapingTheFollowupFlushIsAccountedToTheFollowupPhase()
            throws Exception {
        assertPhaseEscape(Phase.FOLLOWUP_FLUSH, Escape.NON_LOCAL_RETURN);
        System.out.println("PLAT070_BUFFERED_WRITER_NLR_FOLLOWUP_PHASE=PASS");
    }

    @Test
    void plat070CancellationEscapingEitherPhaseKeepsIdentityAndIsAccountedOnce()
            throws Exception {
        assertPhaseEscape(Phase.FIRST_WRITE, Escape.CANCELLATION);
        assertPhaseEscape(Phase.FOLLOWUP_FLUSH, Escape.CANCELLATION);
        System.out.println("PLAT070_BUFFERED_WRITER_CANCELLATION_EITHER_PHASE=PASS");
    }

    private static void assertPhaseEscape(Phase phase, Escape kind) throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosReturnHome home = new ProtosReturnHome();
            ProtosTaskCancellationException cancellation = new ProtosTaskCancellationException();
            AtomicInteger writes = new AtomicInteger();
            AtomicInteger flushes = new AtomicInteger();
            ProtosClosureValue returning =
                    homedSourceClosure(
                            scope.language(), f.module, "() => { ^1 }",
                            "plat070-buffered-writer-return.protos", home);
            com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody escaping =
                    (activation, supplied) -> {
                        if (kind == Escape.CANCELLATION) {
                            throw cancellation;
                        }
                        return ProtosClosureInvoker.invoke(returning, List.of());
                    };
            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                writes.incrementAndGet();
                                if (phase == Phase.FIRST_WRITE) {
                                    return escaping.execute(activation, supplied);
                                }
                                ProtosFutureValue resolved = future(f);
                                resolved.resolve(f.target, activation);
                                return resolved;
                            }));
            f.target.createLocalSlot(
                    "flush",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                flushes.incrementAndGet();
                                return escaping.execute(activation, supplied);
                            }));

            ProtosObjectValue writer = writer(f);
            ProtosInvocation.invokeMessage(
                    writer, "write", List.of(bytes(f.prelude, 1, 2)), f.module);
            f.module.context().createLocalSlot("writer", writer);
            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "writer.flush()",
                            "plat070-buffered-writer-" + phase + "-" + kind + ".protos");

            ControlFlowException escaped = dispatchCapturingTransfer(f.domain);
            assertNotNull(escaped, "the original transfer leaves the dispatch");
            if (kind == Escape.CANCELLATION) {
                assertSame(cancellation, escaped);
            } else {
                assertSame(home, ((ProtosNonLocalReturnException) escaped).target());
            }
            assertEquals(1, writes.get(), "the write is never duplicated");
            assertEquals(
                    phase == Phase.FIRST_WRITE ? 0 : 1,
                    flushes.get(),
                    "no follow-up flush after a first-phase transfer, and never twice");
            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(
                    f.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                    outer.failedError().orElseThrow().parent().orElseThrow());
            assertFalse(f.domain.dispatchOne());
            assertEquals(0, f.domain.liveTaskCount());
        }
    }

    @Test
    void plat070NonLocalReturnAfterSuspendedLowerWriteResumesIsAFollowupFailure()
            throws Exception {
        try (LanguageScope scope = languageScope()) {
            Fixture f = fixture();
            ProtosReturnHome home = new ProtosReturnHome();
            ProtosFutureValue writeLower = future(f);
            ProtosFutureValue flushGate = future(f);
            AtomicInteger writes = new AtomicInteger();
            AtomicInteger flushes = new AtomicInteger();
            f.module.context().createLocalSlot(
                    "flushProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                flushes.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            f.module.context().createLocalSlot(
                    "flushGate",
                    ProtosClosureValue.externalClosure( (activation, supplied) -> flushGate));
            f.target.createLocalSlot(
                    "write",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                writes.incrementAndGet();
                                return writeLower;
                            }));
            f.module.context().createLocalSlot(
                    "returnToOwner",
                    homedSourceClosure(
                            scope.language(), f.module, "() => { ^1 }",
                            "plat070-buffered-writer-suspended-flush-outer.protos", home));
            f.target.createLocalSlot(
                    "flush",
                    sourceClosure(
                            scope.language(), f.module,
                            "() => { flushProbe()\nflushGate().value()\nreturnToOwner() }",
                            "plat070-buffered-writer-suspended-flush.protos"));

            ProtosObjectValue writer = writer(f);
            ProtosInvocation.invokeMessage(
                    writer, "write", List.of(bytes(f.prelude, 3)), f.module);
            f.module.context().createLocalSlot("writer", writer);
            ProtosFutureValue outer =
                    invokeCPrimeReturningFuture(
                            scope.language(), f, "writer.flush()",
                            "plat070-buffered-writer-suspended.protos");

            assertNull(dispatchCapturingTransfer(f.domain), "the first lower write suspends");
            assertEquals(1, writes.get());
            assertEquals(0, flushes.get());
            assertTrue(writeLower.resolve(f.target, f.module));
            assertNull(dispatchCapturingTransfer(f.domain), "the follow-up flush suspends");
            assertEquals(1, flushes.get());
            assertEquals(ProtosFutureValue.State.PENDING, outer.state());

            assertTrue(flushGate.resolve(ProtosNullValue.INSTANCE, f.module));
            ControlFlowException escaped = dispatchCapturingTransfer(f.domain);
            assertNotNull(escaped);
            assertSame(home, ((ProtosNonLocalReturnException) escaped).target());
            assertEquals(1, writes.get(), "the committed write is not repeated");
            assertEquals(1, flushes.get(), "the flush prefix is not replayed");
            assertEquals(ProtosFutureValue.State.FAILED, outer.state());
            assertSame(
                    f.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                    outer.failedError().orElseThrow().parent().orElseThrow());
        }

        System.out.println("PLAT070_BUFFERED_WRITER_NLR_AFTER_SUSPENSION=PASS");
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
        throw new AssertionError("BufferedWriter C-prime did not become idle");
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

    private static ProtosObjectValue writer(Fixture f) {
        return assertInstanceOf(
                ProtosObjectValue.class,
                ProtosInvocation.invokeMessage(
                        ProtosStandardModuleMemberTestSupport.bufferedWriterFactory(f.prelude),
                        "call",
                        List.of(f.target),
                        f.module));
    }

    private static ProtosFutureValue invokeCPrimeReturningFuture(
            ProtosLanguage language,
            Fixture fixture,
            String characters,
            String sourceName)
            throws Exception {
        // Each entry owns its activation; repeated flushes share only the module state.
        ProtosActivation entry = fixture.prelude.newModuleActivation(
                fixture.module.actorModuleState(),
                fixture.module.currentModuleKey().orElse(null),
                fixture.module.context(),
                fixture.domain);
        ProtosTask caller =
                execute(
                        fixture.domain,
                        entry,
                        lowerRoot(language, characters, sourceName));
        assertTrue(fixture.domain.dispatchOne());
        assertEquals(ProtosTask.State.COMPLETED, caller.state());
        return assertInstanceOf(
                ProtosFutureValue.class,
                caller.result().orElseThrow());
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
        ProtosObjectValue target =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        return new Fixture(prelude, domain, module, target);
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
        return new CanonicalToBytecodeLowerer(
                        language,
                        source(characters, sourceName))
                .lowerRoot(canonicalize(characters));
    }

    private static CanonicalClosure closureDefinition(String characters) {
        CanonicalSequence sequence = canonicalize(characters);
        assertEquals(1, sequence.expressions().size());
        return (CanonicalClosure) sequence.expressions().get(0);
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer()
                        .canonicalize(
                                new ProtosParser(characters).parseProgram());
    }

    private static Source source(String characters, String sourceName)
            throws Exception {
        return Source.newBuilder(
                        ProtosLanguage.ID,
                        characters,
                        sourceName)
                .build();
    }

    private static ProtosBytesValue bytes(
            ProtosPrelude prelude,
            int... values) {
        ProtosBytesValue bytes =
                new ProtosBytesValue(prelude.bytesPrototypeForRuntime());
        for (int value : values) {
            bytes.indexedAdd(
                    Long.valueOf(value));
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
        final ProtosActivation module;
        final ProtosObjectValue target;

        Fixture(
                ProtosPrelude prelude,
                ProtosActorExecutionDomain domain,
                ProtosActivation module,
                ProtosObjectValue target) {
            this.prelude = prelude;
            this.domain = domain;
            this.module = module;
            this.target = target;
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
