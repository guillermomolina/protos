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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import java.nio.file.Path;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/** I217-A: Tasks run on stack-preserving threads and park in place on a pending Future. */
final class ProtosI217TaskThreadTest {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();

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
    void aTaskWaitingOnAnotherActorParksItsThreadAndResumesWithTheValue() {
        ProtosTaskThreads threads;
        try (Context context = builder().allowCreateThread(true).build()) {
            int result =
                    context.eval(
                                    ProtosLanguage.ID,
                                    SPAWN
                                            + "task: (() => { worker.request(\"size\").value() + 1 }).future()\n"
                                            + "task.value()")
                            .asInt();
            assertEquals(4, result);
            threads = embedded(context).taskThreadsForTesting();
            assertTrue(threads.startedCountForTesting() >= 1, "the Task ran on its own thread");
        }
        assertEquals(0, threads.liveCountForTesting(), "no Task thread outlives the Context");
    }

    @Test
    void nestedTasksObserveEachOtherInPlace() {
        try (Context context = builder().allowCreateThread(true).build()) {
            int result =
                    context.eval(
                                    ProtosLanguage.ID,
                                    "a: (() => { 41 }).future()\n"
                                            + "b: (() => { a.value() + 1 }).future()\n"
                                            + "b.value()")
                            .asInt();
            assertEquals(42, result);
        }
    }

    @Test
    void aContextWithoutThreadsKeepsRunningTasksOnTheResumer() {
        try (Context context = builder().build()) {
            int result =
                    context.eval(
                                    ProtosLanguage.ID,
                                    "a: (() => { 41 }).future()\n"
                                            + "b: (() => { a.value() + 1 }).future()\n"
                                            + "b.value()")
                            .asInt();
            assertEquals(42, result);
            assertEquals(null, embedded(context).taskThreadsForTesting());
        }
    }
}
