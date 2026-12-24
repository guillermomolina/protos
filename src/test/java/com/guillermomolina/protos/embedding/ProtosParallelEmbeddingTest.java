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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** BUG063: admitted isolated parallel work in an embedding Context that permits threads. */
/* A separate thread, so a test that hangs fails instead of blocking the run. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
final class ProtosParallelEmbeddingTest {
    private static final String CORE =
            Path.of("protos", "lib", "core").toAbsolutePath().toString();

    private static Context context() {
        return Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE)
                .allowIO(IOAccess.NONE)
                .allowCreateThread(true)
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
}
