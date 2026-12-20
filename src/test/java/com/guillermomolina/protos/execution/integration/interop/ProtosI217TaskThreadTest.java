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

    /** D306-A: without threads, a Task observing an already terminal Future does not suspend. */
    @Test
    void aContextWithoutThreadsKeepsRunningTasksOnTheResumer() {
        try (Context context = builder().build()) {
            int result =
                    context.eval(
                                    ProtosLanguage.ID,
                                    "a: (() => { 41 }).future()\n"
                                            + "a.value()\n"
                                            + "b: (() => { a.value() + 1 }).future()\n"
                                            + "b.value()")
                            .asInt();
            assertEquals(42, result);
            assertEquals(null, embedded(context).taskThreadsForTesting());
        }
    }

    /** Each source read answers a still pending Task Future, so the reader waits between steps. */
    private static final String READ_THROUGH_PENDING_SOURCE =
            """
            bytes: Encoding.UTF8.encode("hi")
            state: { index: 0 }
            source: {
                read: (maximum) => {
                    current: state.index
                    state.index = current + 1
                    value: null
                    if(current == 0) { value = bytes }
                    (() => { value }).future()
                }
                close: () => { (() => { null }).future() }
            }
            reader: TextReader(source, Encoding.UTF8)
            reader.readText().value()
            """;

    /** I217-C2a: the TextReader's own wait on its source holds no continuation and no thread. */
    @Test
    void aTextReaderWaitsForItsSourceWithThreads() {
        try (Context context = builder().allowCreateThread(true).build()) {
            assertEquals("hi", context.eval(ProtosLanguage.ID, READ_THROUGH_PENDING_SOURCE).asString());
        }
    }

    /** I217-C2a / D306-A: a runtime-internal wait is not a guest suspension and needs no thread. */
    @Test
    void aTextReaderWaitsForItsSourceWithoutThreads() {
        try (Context context = builder().build()) {
            assertEquals("hi", context.eval(ProtosLanguage.ID, READ_THROUGH_PENDING_SOURCE).asString());
        }
    }

    /** I217-C2b: the TextWriter waits for a pending target write between steps without threads. */
    @Test
    void aTextWriterWaitsForItsTargetWithoutThreads() {
        try (Context context = builder().build()) {
            int writes =
                    context.eval(
                                    ProtosLanguage.ID,
                                    """
                                    state: { writes: 0 }
                                    target: {
                                        write: (bytes) => {
                                            state.writes = state.writes + bytes.size()
                                            (() => { target }).future()
                                        }
                                    }
                                    writer: TextWriter(target, Encoding.UTF8)
                                    writer.writeText("hi").value()
                                    state.writes
                                    """)
                            .asInt();
            assertEquals(2, writes);
        }
    }

    /** I217-C2b: the BufferedReader waits for a pending source read between steps without threads. */
    @Test
    void aBufferedReaderWaitsForItsSourceWithoutThreads() {
        try (Context context = builder().build()) {
            int size =
                    context.eval(
                                    ProtosLanguage.ID,
                                    """
                                    BufferedReader: import("std:io/buffered_reader").BufferedReader
                                    bytes: Encoding.UTF8.encode("hi")
                                    source: {
                                        read: (maximum) => { (() => { bytes }).future() }
                                        close: () => { (() => { null }).future() }
                                    }
                                    reader: BufferedReader(source)
                                    reader.read(16).value().size()
                                    """)
                            .asInt();
            assertEquals(2, size);
        }
    }

    /**
     * I217-C2b: a BufferedWriter flush waits for its pending first write and then for its pending
     * follow-up flush, each between steps, without threads.
     */
    @Test
    void aBufferedWriterFlushWaitsForBothPhasesWithoutThreads() {
        try (Context context = builder().build()) {
            int observed =
                    context.eval(
                                    ProtosLanguage.ID,
                                    """
                                    BufferedWriter: import("std:io/buffered_writer").BufferedWriter
                                    state: {
                                        written: 0
                                        flushes: 0
                                    }
                                    target: {
                                        write: (bytes) => {
                                            state.written = state.written + bytes.size()
                                            (() => { target }).future()
                                        }
                                        flush: () => {
                                            state.flushes = state.flushes + 1
                                            (() => { target }).future()
                                        }
                                        close: () => { (() => { null }).future() }
                                    }
                                    writer: BufferedWriter(target)
                                    writer.write(Encoding.UTF8.encode("hi")).value()
                                    writer.flush().value()
                                    state.written * 10 + state.flushes
                                    """)
                            .asInt();
            assertEquals(21, observed, "two bytes written, one follow-up flush");
        }
    }

    /** The inner Task is still pending when the outer one observes it, so the wait suspends. */
    private static final String SUSPENDING_WAIT =
            "outer: (() => { (() => { 41 }).future().value() + 1 }).future()\n";

    @Test
    void aSuspendingWaitWithThreadsResumesWithTheValue() {
        try (Context context = builder().allowCreateThread(true).build()) {
            int result = context.eval(ProtosLanguage.ID, SUSPENDING_WAIT + "outer.value()").asInt();
            assertEquals(42, result);
        }
    }

    /** I217-C1 / D306-A: without guest threads, an actual suspension signals a fresh Error. */
    @Test
    void aSuspendingWaitWithoutThreadsSignalsAGenericError() {
        try (Context context = builder().build()) {
            boolean generic =
                    context.eval(
                                    ProtosLanguage.ID,
                                    SUSPENDING_WAIT
                                            + """
                                            observed: null
                                            Error.handle(
                                                () => {
                                                    outer.value()
                                                    null
                                                },
                                                (error) => {
                                                    observed = error
                                                    null
                                                }
                                            )
                                            (observed != null) && (observed.parent() === Error)
                                            """)
                            .asBoolean();
            assertTrue(generic, "the outer Task failed with a generic Error");
            assertTrue(embedded(context).isLive(), "the handled Error is not fatal");
        }
    }
}
