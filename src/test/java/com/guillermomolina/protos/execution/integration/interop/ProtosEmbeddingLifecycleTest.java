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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import com.oracle.truffle.api.ThreadLocalAction;
import com.oracle.truffle.api.TruffleSafepoint;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

/**
 * PLAT054-3D / I086: Actors under the Polyglot Context thread policy and Context close ({@code
 * PROCESS_IO.md} Standard Polyglot embedding bootstrap and authority, §28; {@code ACTORS.md}
 * spawn creation cutover) through the public {@code Context} API.
 */
final class ProtosEmbeddingLifecycleTest {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();

    /** A Set behavior from Core: an ordinary Map whose {@code size} answers 3. */
    private static final String SPAWN =
            "worker: Actor.spawn(\"std:collections/set\", \"construct\", 1, 2, 3)\n";

    private static Context.Builder builder() {
        return Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", CORE);
    }

    private static ProtosEmbeddedProcess embedded(Context context) {
        context.enter();
        try {
            return ProtosLanguageContext.current().embeddedProcessOrNull();
        } finally {
            context.leave();
        }
    }

    @Test
    void actorsRunOnContextThreadsAndAreJoinedOnClose() {
        ProtosEmbeddedProcess process;
        try (Context context = builder().allowCreateThread(true).build()) {
            Value size = context.eval(ProtosLanguage.ID, SPAWN + "worker.request(\"size\").value()");
            assertEquals(3, size.asInt());
            process = embedded(context);
            assertTrue(process.actorCarrierSubstrateInitializedForTesting());
            assertTrue(process.isLive(), "the Actor ran without affecting the RootActor");
        }
        assertEquals(
                ProtosProcessRuntime.LifecycleState.TERMINATED,
                process.processForTesting().lifecycleState());
        assertTrue(process.actorCarriersTerminatedForTesting(), "no carrier outlives the Context");
    }

    @Test
    void aContextWithoutThreadsStartsNoCarrierAndSpawnStillReturns() {
        try (Context context = builder().build()) {
            Value worker = context.eval(ProtosLanguage.ID, SPAWN + "worker");
            // The creation cutover happened: spawn returned an ActorRef, not a synchronous failure.
            assertFalse(worker.isNull());
            ProtosEmbeddedProcess process = embedded(context);
            assertEquals(0, process.actorCarrierThreadCountForTesting(), "thread policy holds");
            assertTrue(process.isLive(), "a refused carrier is not a RootActor failure");
            assertEquals(2, context.eval(ProtosLanguage.ID, "1 + 1").asInt());
        }
    }

    /**
     * The refused incarnation terminated before {@code spawn} returned, so a later request is
     * known never to have been accepted: an ordinary failed Future ({@code ACTORS.md} §7), not
     * {@code RequestOutcomeUncertain}, and observing it does not wait.
     */
    @Test
    void aRequestToAnActorRefusedByThreadPolicyFailsWithoutWaiting() {
        try (Context context = builder().build()) {
            Value outcome =
                    context.eval(
                            ProtosLanguage.ID,
                            SPAWN
                                    + """
                                    observed: null
                                    Error.handle(
                                        () => {
                                            worker.request("size").value()
                                            null
                                        },
                                        (error) => {
                                            observed = error
                                            null
                                        }
                                    )
                                    (observed != null) && (observed.parent() !== RequestOutcomeUncertain)
                                    """);
            assertTrue(outcome.asBoolean(), "an ordinary failed request Future");
            assertTrue(embedded(context).isLive(), "the handled Error is not fatal");
        }
    }

    /**
     * Truffle may cancel a carrier before it runs anything of the pool's: the close must still
     * join that real thread without relying on any pool bookkeeping.
     */
    @Test
    void aCarrierCancelledBeforeItsFirstCommandIsJoined() throws Exception {
        Context context = builder().allowCreateThread(true).build();
        context.eval(ProtosLanguage.ID, "a: 1\n0");
        ProtosEmbeddedProcess process = embedded(context);
        process.actorSchedulerForRuntime();
        CountDownLatch entered = new CountDownLatch(1);
        process.actorCarrierPoolForTesting().beforeRunForTesting =
                () -> {
                    entered.countDown();
                    TruffleSafepoint.setBlockedThreadInterruptible(
                            null, CountDownLatch::await, new CountDownLatch(1));
                };
        context.eval(ProtosLanguage.ID, SPAWN + "0");
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        CompletableFuture.runAsync(() -> context.close(true)).get(10, TimeUnit.SECONDS);

        assertTrue(process.actorCarriersTerminatedForTesting(), "the real thread has ended");
        assertFalse(process.isLive());
    }

    /** A Truffle safepoint action reaches an idle carrier, which then keeps serving Actors. */
    @Test
    void aSafepointActionOnAnIdleCarrierIsNotAClose() throws Exception {
        try (Context context = builder().allowCreateThread(true).build()) {
            context.eval(ProtosLanguage.ID, SPAWN + "worker.request(\"size\").value()");
            ProtosEmbeddedProcess process = embedded(context);
            Thread carrier = process.actorCarrierPoolForTesting().carriersForTesting().get(0);
            AtomicReference<Thread> performedOn = new AtomicReference<>();
            context.enter();
            try {
                // Truffle performs a thread-local action only on a thread active in the Context
                // when it is submitted; an idle carrier between turns may not be, so resubmit.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (performedOn.get() == null && System.nanoTime() < deadline) {
                    ProtosLanguageContext.current()
                            .env()
                            .submitThreadLocal(
                                    new Thread[] {carrier},
                                    new ThreadLocalAction(false, false) {
                                        @Override
                                        protected void perform(Access access) {
                                            performedOn.compareAndSet(null, Thread.currentThread());
                                        }
                                    })
                            .get(5, TimeUnit.SECONDS);
                    if (performedOn.get() == null) {
                        Thread.sleep(10);
                    }
                }
            } finally {
                context.leave();
            }
            assertSame(carrier, performedOn.get());
            assertTrue(carrier.isAlive(), "the action did not end the carrier");

            // Actor work still completes and the interrupted carrier stays in service. The pool may
            // add carriers for concurrent scheduler workers, so their number is not asserted. (A
            // pending value() is observed through eval: a host Closure call cannot suspend yet.)
            assertEquals(
                    3,
                    context.eval(ProtosLanguage.ID, SPAWN + "worker.request(\"size\").value()")
                            .asInt());
            assertTrue(process.actorCarrierPoolForTesting().carriersForTesting().contains(carrier));
            assertTrue(carrier.isAlive());
            assertTrue(process.isLive());
        }
    }

    /** BUG067: neither kind of host entry begins; a rejected one runs no guest code. */
    private static void assertNoNewHostEntry(Context context, Value touch) {
        for (int index = 0; index < 2; index++) {
            for (PolyglotException rejected :
                    new PolyglotException[] {
                        assertThrows(PolyglotException.class, touch::execute),
                        assertThrows(
                                PolyglotException.class,
                                () -> context.eval(ProtosLanguage.ID, "1 + 1"))
                    }) {
                assertTrue(
                        rejected.getMessage().contains("admits no new host entry"),
                        rejected.getMessage());
            }
        }
        assertEquals(
                0,
                context.getBindings(ProtosLanguage.ID).getMember("touched").asInt(),
                "bindings stay readable and no rejected entry ran");
    }

    /** BUG067: a RootActor may stop while its Process keeps running ({@code ACTORS.md} §24A). */
    @Test
    void aStoppedRootActorAdmitsNoNewHostEntry() {
        ProtosProcessRuntime process;
        try (Context context = builder().build()) {
            context.eval(
                    ProtosLanguage.ID,
                    """
                    touched: 0
                    touch: () => { touched = touched + 1 }
                    stop: () => {
                        Actor.current().stop()
                        5
                    }
                    0
                    """);
            Value bindings = context.getBindings(ProtosLanguage.ID);
            Value touch = bindings.getMember("touch");
            process = embedded(context).processForTesting();

            assertEquals(5, bindings.getMember("stop").execute().asInt(), "the turn completes");

            assertEquals(
                    ProtosActor.LifecycleState.TERMINATED,
                    process.rootActorForRuntime().lifecycleState());
            assertEquals(ProtosProcessRuntime.LifecycleState.RUNNING, process.lifecycleState());
            assertNoNewHostEntry(context, touch);
        }
        assertEquals(ProtosProcessRuntime.LifecycleState.TERMINATED, process.lifecycleState());
    }

    /** BUG067: pending cleanup keeps the RootActor terminating; it still runs at close. */
    @Test
    void aTerminatingRootActorAdmitsNoNewHostEntryAndStillCleansUp() {
        ProtosProcessRuntime process;
        ProtosObjectValue module;
        try (Context context = builder().allowCreateThread(true).build()) {
            context.eval(
                    ProtosLanguage.ID,
                    """
                    touched: 0
                    cleaned: false
                    touch: () => { touched = touched + 1 }
                    box: { other: null }
                    start: () => {
                        first: (() => {
                            (() => { box.other.value() }).ensure(() => { cleaned = true })
                        }).future()
                        box.other = (() => { first.value() }).future()
                        (() => 1).future().value()
                    }
                    stop: () => {
                        Actor.current().stop()
                        5
                    }
                    0
                    """);
            Value bindings = context.getBindings(ProtosLanguage.ID);
            Value touch = bindings.getMember("touch");
            ProtosEmbeddedProcess embedded = embedded(context);
            process = embedded.processForTesting();
            module = embedded.selectedModuleContext().orElseThrow();
            assertEquals(1, bindings.getMember("start").execute().asInt());
            assertEquals(2, embedded.rootExecutionDomain().liveTaskCount());

            assertEquals(5, bindings.getMember("stop").execute().asInt(), "the turn completes");

            assertEquals(
                    ProtosActor.LifecycleState.TERMINATING,
                    process.rootActorForRuntime().lifecycleState());
            assertNoNewHostEntry(context, touch);
            assertEquals(false, module.readLocalSlot("cleaned").orElseThrow());
        }
        assertEquals(ProtosProcessRuntime.LifecycleState.TERMINATED, process.lifecycleState());
        assertEquals(true, module.readLocalSlot("cleaned").orElseThrow(), "ensure cleanup ran");
    }

    /** BUG067: a callback inside a turn that was already executing is not a new turn. */
    @Test
    void aNestedEntryStillRunsAfterTheRootActorStops() {
        try (Context context = builder().build()) {
            context.eval(
                    ProtosLanguage.ID,
                    "one: () => { 1 }\nstop: () => {\n    Actor.current().stop()\n    5\n}\n0");
            Value bindings = context.getBindings(ProtosLanguage.ID);
            Value one = bindings.getMember("one");
            Value stop = bindings.getMember("stop");
            ProtosEmbeddedProcess process = embedded(context);
            Thread token = process.enterRootActor();
            try {
                assertEquals(5, stop.execute().asInt());
                assertEquals(1, one.execute().asInt());
            } finally {
                process.exitRootActor(token);
            }
            assertThrows(PolyglotException.class, one::execute);
        }
    }

    @Test
    void programsWithoutActorsCreateNoCarrierSubstrate() {
        try (Context context = builder().allowCreateThread(true).build()) {
            context.eval(ProtosLanguage.ID, "truffleRun: () => { 1 }\n0");
            Value run = context.getBindings(ProtosLanguage.ID).getMember("truffleRun");
            assertEquals(1, run.execute().asInt());
            assertFalse(embedded(context).actorCarrierSubstrateInitializedForTesting());
        }
    }

    @Test
    void closingAContextWithoutAProcessCreatesNone() {
        Context context = builder().build();
        context.getBindings(ProtosLanguage.ID);
        assertNull(embedded(context));
        context.close();
    }

    @Test
    void valuesRetainedAfterCloseAreUnusable() {
        Value run;
        ProtosProcessRuntime process;
        try (Context context = builder().build()) {
            context.eval(ProtosLanguage.ID, "truffleRun: () => { 1 }\n0");
            run = context.getBindings(ProtosLanguage.ID).getMember("truffleRun");
            process = embedded(context).processForTesting();
        }
        // Polyglot reports a closed Context as IllegalStateException or PolyglotException.
        RuntimeException closed = assertThrows(RuntimeException.class, run::execute);
        assertTrue(
                closed instanceof IllegalStateException || closed instanceof PolyglotException,
                closed.toString());
        assertEquals(ProtosProcessRuntime.LifecycleState.TERMINATED, process.lifecycleState());
    }

    @Test
    void cancellingABusyEntryClosesWithoutBlockingAndLeavesOtherContextsRunning()
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Context other = builder().build()) {
            other.eval(ProtosLanguage.ID, "a: 1\n0");
            Context context = builder().allowCreateThread(true).out(out).build();
            CompletableFuture<Throwable> busy =
                    CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    // The answered Actor leaves an idle carrier in the pool;
                                    // only the initial module has the process slot.
                                    context.eval(
                                            ProtosLanguage.ID,
                                            SPAWN
                                                    + """
                                            worker.request("size").value()
                                            process.stdout().write(process.stdoutEncoding().encode("go")).value()
                                            (() => true).whileTrue() { 0 }
                                            """);
                                    return null;
                                } catch (PolyglotException cancelled) {
                                    return cancelled;
                                }
                            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (out.size() == 0 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertEquals("go", out.toString(StandardCharsets.UTF_8));
            ProtosEmbeddedProcess process = embedded(context);
            assertTrue(process.actorCarrierThreadCountForTesting() > 0);

            // Bounded by the test: a close that never returns fails here instead of hanging.
            CompletableFuture.runAsync(() -> context.close(true)).get(10, TimeUnit.SECONDS);

            assertTrue(process.actorCarriersTerminatedForTesting(), "every carrier has ended");
            Throwable failure = busy.get(5, TimeUnit.SECONDS);
            assertTrue(failure instanceof PolyglotException cancelled && cancelled.isCancelled());
            assertFalse(process.isLive());
            assertNotEquals(
                    ProtosProcessRuntime.LifecycleState.RUNNING,
                    process.processForTesting().lifecycleState());
            assertEquals(1, other.getBindings(ProtosLanguage.ID).getMember("a").asInt());
        }
    }

    /** Two Tasks that wait for each other, so nothing but a cancelling close ends them. */
    private static final String DEADLOCK =
            """
            box: { other: null }
            never: (() => { box.other.value() }).future()
            box.other = (() => { never.value() }).future()
            """;

    /** BUG065: an evaluation waits for its structured Tasks in an interruptible way. */
    @Test
    void cancellingCloseEndsAnEvaluationThatWaitsForTasksThatNeverFinish() throws Exception {
        Context context = builder().allowCreateThread(true).build();
        assertCancellingCloseEnds(
                context, () -> context.eval(ProtosLanguage.ID, DEADLOCK + "0"));
    }

    @Test
    void cancellingCloseEndsAHostCallThatWaitsForTasksThatNeverFinish() throws Exception {
        Context context = builder().allowCreateThread(true).build();
        context.eval(
                ProtosLanguage.ID, "run: () => {\n" + DEADLOCK + "never.value()\n}\n0");
        Value run = context.getBindings(ProtosLanguage.ID).getMember("run");
        assertCancellingCloseEnds(context, run::execute);
    }

    /** Every wait is bounded, so a regression fails instead of hanging the suite. */
    private static void assertCancellingCloseEnds(Context context, Runnable entry)
            throws Exception {
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread caller =
                new Thread(
                        () -> {
                            try {
                                entry.run();
                            } catch (Throwable thrown) {
                                ended.set(thrown);
                            }
                        });
        caller.setDaemon(true);
        caller.start();
        // Long enough to reach the wait, which cannot end by itself.
        caller.join(1_000);
        assertTrue(caller.isAlive(), () -> "ended early with " + ended.get());

        CompletableFuture.runAsync(() -> context.close(true)).get(10, TimeUnit.SECONDS);

        caller.join(5_000);
        assertFalse(caller.isAlive());
        assertTrue(
                ended.get() instanceof PolyglotException cancelled && cancelled.isCancelled(),
                () -> "ended with " + ended.get());
    }
}
