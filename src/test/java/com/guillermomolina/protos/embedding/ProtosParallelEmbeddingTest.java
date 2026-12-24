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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** BUG063: admitted isolated parallel work in embedding Contexts that permit or deny threads. */
/* A separate thread, so a test that hangs fails instead of blocking the run. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
final class ProtosParallelEmbeddingTest {
    private static final String CORE =
            Path.of("protos", "lib", "core").toAbsolutePath().toString();

    private static Context context() {
        return context(true);
    }

    private static Context context(boolean guestThreads) {
        return Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE)
                .allowIO(IOAccess.NONE)
                .allowCreateThread(guestThreads)
                .build();
    }

    private static ProtosEmbeddedParallelCarriers carriers(Context context) {
        context.enter();
        try {
            return ProtosLanguageContext.current()
                    .embeddedProcessOrNull()
                    .parallelCarriersForTesting();
        } finally {
            context.leave();
        }
    }

    private static long evaluate(String source) {
        try (Context context = context()) {
            return context.eval(ProtosLanguage.ID, source).asLong();
        }
    }

    @Test
    void completesWhenGuestThreadsArePermitted() {
        assertEquals(1, evaluate("((x) => { x }).parallel(1).value()"));
    }

    @Test
    void nestedWorkCompletesWhenGuestThreadsArePermitted() {
        assertEquals(
                3,
                evaluate(
                        "((x) => { ((y) => { y + 1 }).parallel(x).value() + 1 })"
                                + ".parallel(1).value()"));
    }

    @Test
    void carriersBelongToTheContextAndEndWithIt() {
        List<Thread> threads;
        try (Context context = context()) {
            context.eval(ProtosLanguage.ID, "((x) => { x }).parallel(1).value()");
            threads = carriers(context).carriersForTesting();
            assertFalse(threads.isEmpty());
        }
        assertTrue(threads.stream().noneMatch(Thread::isAlive));
    }

    /** More simultaneous parents than carriers: waiting parents must help their children. */
    @Test
    void nestedWorkProgressesWithEveryCarrierOccupied() {
        int parents = ProtosParallelRuntime.configuredCarrierLimit() * 2;
        StringBuilder source =
                new StringBuilder("job: (x) => { ((y) => { y + 1 }).parallel(x).value() }\n");
        StringBuilder sum = new StringBuilder("0");
        for (int i = 0; i < parents; i++) {
            source.append("f").append(i).append(": job.parallel(0)\n");
            sum.append(" + f").append(i).append(".value()");
        }
        assertEquals(parents, evaluate(source.append(sum).toString()));
    }

    /**
     * Calls {@code start}, whose Task-free host entry does not wait for the jobs it submits, unlike
     * an evaluation, which ends only after its structured children.
     */
    private static void start(Context context) {
        context.getBindings(ProtosLanguage.ID).getMember("start").execute();
    }

    /** Nested jobs may be running, waiting or still queued when the Context closes. */
    @Test
    void closingWithUnfinishedJobsEndsEveryCarrier() {
        List<Thread> threads;
        try (Context context = context()) {
            context.eval(
                    ProtosLanguage.ID,
                    """
                    job: (x) => { ((y) => { y + 1 }).parallel(x).value() }
                    start: () => {
                        job.parallel(0)
                        0
                    }
                    0
                    """);
            for (int i = 0; i < ProtosParallelRuntime.configuredCarrierLimit() * 2; i++) {
                start(context);
            }
            threads = carriers(context).carriersForTesting();
            assertFalse(threads.isEmpty());
        }
        assertTrue(threads.stream().noneMatch(Thread::isAlive));
    }

    /** The parent waits for a child that never ends: only a cancelling close can stop them. */
    @Test
    void cancellingCloseEndsAJobThatNeverFinishes() throws InterruptedException {
        List<Thread> threads;
        // Closed only once: closing a cancelled Context again throws its cancellation.
        Context context = context();
        try {
            context.eval(
                    ProtosLanguage.ID,
                    """
                    job: (x) => { ((y) => { while(true) { y } }).parallel(x).value() }
                    start: () => {
                        job.parallel(1)
                        0
                    }
                    0
                    """);
            start(context);
            // The second carrier runs the child, so the parent has submitted it.
            while (carriers(context).carriersForTesting().size() < 2) {
                Thread.sleep(5);
            }
            threads = carriers(context).carriersForTesting();
        } finally {
            context.close(true);
        }
        assertTrue(threads.stream().noneMatch(Thread::isAlive));
    }

    /** Evaluates {@code source} without guest threads and checks that no thread was created. */
    private static Object evaluateDenied(String source) {
        try (Context context = context(false)) {
            Object result = context.eval(ProtosLanguage.ID, source).as(Object.class);
            assertNull(carriers(context));
            return result;
        }
    }

    /** Whether handling {@code body} observes an occurrence of exactly {@code category}. */
    private static String fails(String body, String category) {
        return """
                observed: null
                Error.handle(
                    () => {
                        %s
                        null
                    },
                    (error) => {
                        observed = error
                        null
                    }
                )
                (observed != null) && (observed.parent() === %s)
                """
                .formatted(body, category);
    }

    @Test
    void completesInsideTheCallWithoutGuestThreads() {
        assertEquals(1, ((Number) evaluateDenied("((x) => { x }).parallel(1).value()")).intValue());
    }

    @Test
    void nestedWorkCompletesWithoutGuestThreads() {
        assertEquals(
                3,
                ((Number)
                                evaluateDenied(
                                        "((x) => { ((y) => { y + 1 }).parallel(x).value() + 1 })"
                                                + ".parallel(1).value()"))
                        .intValue());
    }

    /** Only an already terminal Future can be observed by a Task that may not suspend. */
    @Test
    void theFutureIsTerminalWhenTheCallReturnsWithoutGuestThreads() {
        assertEquals(
                5,
                ((Number)
                                evaluateDenied(
                                        "(() => { ((x) => { x }).parallel(5).value() })"
                                                + ".future().value()"))
                        .intValue());
    }

    /** A failure belongs to the Future: the call itself returns normally. */
    @Test
    void aFailingJobFailsOnlyItsFutureWithoutGuestThreads() {
        assertEquals(
                true,
                evaluateDenied(
                        "failed: (() => { missingName }).parallel()\n"
                                + fails("failed.value()", "SlotNotFound")));
    }

    /** The child is still queued when its parent waits for it, so the wait would suspend. */
    @Test
    void aSuspendingJobFailsWithAGenericErrorWithoutGuestThreads() {
        assertEquals(
                true,
                evaluateDenied(
                        "failed: (() => { (() => { 41 }).future().value() }).parallel()\n"
                                + fails("failed.value()", "Error")));
    }

    @Test
    void inputRejectionStaysSynchronousWithoutGuestThreads() {
        assertEquals(
                true,
                evaluateDenied(
                        fails(
                                "((x) => { x }).parallel((() => { 1 }).future())",
                                "NonParallelValue")));
    }

    @Test
    void cancellingCloseInterruptsAJobInsideItsCall() throws InterruptedException {
        Context context = context(false);
        CountDownLatch entering = new CountDownLatch(1);
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread caller =
                new Thread(
                        () -> {
                            entering.countDown();
                            try {
                                context.eval(
                                        ProtosLanguage.ID,
                                        "((x) => { while(true) { x } }).parallel(1)");
                            } catch (Throwable thrown) {
                                ended.set(thrown);
                            }
                        });
        caller.setDaemon(true);
        caller.start();
        entering.await();
        // Long enough for the evaluation to reach the endless job; it cannot end by itself.
        caller.join(2_000);
        assertTrue(caller.isAlive());
        context.close(true);
        caller.join(20_000);
        assertFalse(caller.isAlive());
        assertTrue(
                ended.get() instanceof PolyglotException cancelled && cancelled.isCancelled(),
                () -> "ended with " + ended.get());
    }
}
