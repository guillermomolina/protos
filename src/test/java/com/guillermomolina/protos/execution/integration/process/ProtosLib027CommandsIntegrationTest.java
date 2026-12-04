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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * LIB027 / D274-C1: the real source-backed {@code std:io/commands} module over the actual
 * standalone execution grant and real POSIX programs (COMMANDS.md). Java only hosts the session
 * and asserts the guest report; every command, route and result is produced by the library.
 * Each probe answers the concatenated names of its failed checks, so an empty String is a pass.
 */
@org.junit.jupiter.api.parallel.Isolated
@Timeout(value = 60, unit = TimeUnit.SECONDS)
final class ProtosLib027CommandsIntegrationTest {
    private static final String CORE =
            Path.of("protos", "lib", "core").toAbsolutePath().toString();

    /** Guest helpers: borrowed capturing sink, borrowed chunk source and the check reporter. */
    static final String GUEST =
            """
            Commands: import("std:io/commands")
            check: (name, condition) => { if(condition) { "" } else { name + ";" } }
            // Keeps the exact chunk references it receives (no per-octet copy);
            // `joined` concatenates them only for small outputs.
            sink: () => {
                state: { chunks: Array(); size: 0; writes: 0; closes: 0 }
                endpoint: null
                endpoint = {
                    write: (value) => {
                        state.chunks = Array(...state.chunks, value)
                        state.size = state.size + value.size()
                        state.writes = state.writes + 1
                        (() => { endpoint }).future()
                    }
                    close: () => {
                        state.closes = state.closes + 1
                        (() => { null }).future()
                    }
                }
                { endpoint: endpoint; state: state }
            }
            source: (chunks) => {
                state: { index: 0; closes: 0 }
                endpoint: {
                    read: (maxBytes) => {
                        position: state.index
                        state.index = position + 1
                        item: null
                        if(position < chunks.size()) { item = chunks[position] }
                        (() => { item }).future()
                    }
                    close: () => {
                        state.closes = state.closes + 1
                        (() => { null }).future()
                    }
                }
                { endpoint: endpoint; state: state }
            }
            joined: (state) => {
                answer: Encoding.UTF8.encode("")
                for(chunk in state.chunks) {
                    for(octet in chunk) { answer.add(octet) }
                }
                answer
            }
            text: (state) => { Encoding.UTF8.decode(joined(state)) }
            // Per-chunk check of a uniform stream: first and last octet of every chunk.
            uniform: (state, expected) => {
                same: true
                for(chunk in state.chunks) {
                    if((chunk[0] != expected) || (chunk[chunk.size() - 1] != expected)) { same = false }
                }
                same
            }
            pattern: (count) => {
                answer: Encoding.UTF8.encode("")
                index: 0
                while(index < count) {
                    answer.add(index.mod(256))
                    index = index + 1
                }
                answer
            }
            sameOctets: (left, right) => {
                same: left.size() == right.size()
                index: 0
                while(same && (index < left.size())) {
                    same = left[index] == right[index]
                    index = index + 1
                }
                same
            }
            """;

    private static ProtosStandaloneHostedSession open(Path directory, String source)
            throws IOException {
        return ProtosI166ExternalExecutionLaunchTest.open(
                directory, GUEST + source, ExecutionGrant.HOST_EXECUTION);
    }

    private static String report(Path directory, String source) throws IOException {
        try (ProtosStandaloneHostedSession session = open(directory, source)) {
            return text(ProtosI166ExternalExecutionLaunchTest.invoke(session, "probe"));
        }
    }

    private static void assumePrograms(String... paths) {
        for (String path : paths) {
            ProtosI166ExternalExecutionLaunchTest.assumeProgram(path);
        }
    }

    private static Set<Long> childIds() {
        try (var children = ProcessHandle.current().children()) {
            return children.map(ProcessHandle::pid).collect(Collectors.toSet());
        }
    }

    private static void assertNoNewChild(Set<Long> before) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (true) {
            try (var children = ProcessHandle.current().children()) {
                if (children.allMatch(child -> before.contains(child.pid()))) {
                    return;
                }
            }
            assertTrue(System.nanoTime() < deadline, "a command child was left unreaped");
            Thread.sleep(10);
        }
    }

    @Test
    void importGrantsNothingAndRunsOnlyWithTheExplicitGrant(@TempDir Path directory)
            throws IOException {
        String probe = GUEST + """
                probe: () => {
                    check("no-grant", context.hasSlot("execution") == false) +
                        check("surface", Commands.slotNames().size() == 2)
                }
                """;
        try (ProtosStandaloneHostedSession session =
                ProtosI166ExternalExecutionLaunchTest.open(directory, probe, ExecutionGrant.NONE)) {
            assertEquals("", text(ProtosI166ExternalExecutionLaunchTest.invoke(session, "probe")));
        }
        assumePrograms("/bin/true");
        assertEquals("", report(directory, """
                probe: () => {
                    result: Commands.run(execution, [Commands.command("/bin/true", [], Map(), null)],
                        null, null, [null]).wait().value()
                    check("success", result.success) + check("exit", result.statuses[0].exitCode() == 0)
                }
                """));
    }

    private static String text(Object value) {
        return value instanceof ProtosStringValue string ? string.value() : String.valueOf(value);
    }

    @Test
    void argumentsAndCompleteEnvironmentAreForwardedExactly(@TempDir Path directory)
            throws IOException {
        assumePrograms("/bin/echo", "/usr/bin/env");
        assertEquals("", report(directory, """
                probe: () => {
                    out: sink()
                    echo: Commands.command("/bin/echo", ["a b", "ñ", "$HOME", "*", ""], Map(), null)
                    first: Commands.run(execution, [echo], null, out.endpoint, [null]).wait().value()
                    environment: Map()
                    environment["ONLY"] = "value"
                    listed: sink()
                    env: Commands.command("/usr/bin/env", [], environment, null)
                    environment["LATER"] = "ignored"
                    second: Commands.run(execution, [env], null, listed.endpoint, [null]).wait().value()
                    empty: sink()
                    third: Commands.run(execution, [Commands.command("/usr/bin/env", [], Map(), null)],
                        null, empty.endpoint, [null]).wait().value()
                    check("echo", first.success && (text(out.state) == "a b ñ $HOME * \\n")) +
                        check("env", second.success && (text(listed.state) == "ONLY=value\\n")) +
                        check("empty", third.success && (empty.state.size == 0))
                }
                """));
    }

    @Test
    void nativeInvalidInputAndMissingExecutableFailAtTheStartBoundary(@TempDir Path directory)
            throws IOException {
        assertEquals("", report(directory, """
                probe: () => {
                    nul: Commands.command("/bin/echo", ["a\\u{0}b"], Map(), null)
                    invalid: Commands.run(execution, [nul], null, null, [null]).wait().value()
                    missing: Commands.run(execution, [Commands.command("/nonexistent/protos-lib027", [], Map(), null)],
                        null, null, [null]).wait().value()
                    invalidKind: InvalidIOArgument.handle(() => { invalid.error.signal() }, (error) => { "invalid" })
                    missingKind: IOError.handle(() => { missing.error.signal() }, (error) => { "io" })
                    check("invalid-launch", (invalid.failures[0].phase == "launch") && (invalid.started[0] == false)) +
                        check("invalid-category", invalidKind == "invalid") +
                        check("missing-launch", (missing.failures[0].phase == "launch") && (missing.success == false)) +
                        check("missing-category", missingKind == "io") +
                        check("no-status", (invalid.statuses[0] === null) && (missing.statuses[0] === null))
                }
                """));
    }

    @Test
    void singleCommandSeparatesStdoutAndStderr(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/sh");
        assertEquals("", report(directory, """
                probe: () => {
                    out: sink()
                    err: sink()
                    command: Commands.command("/bin/sh", ["-c", "printf out; printf err >&2"], Map(), null)
                    result: Commands.run(execution, [command], null, out.endpoint, [err.endpoint]).wait().value()
                    check("success", result.success) +
                        check("stdout", text(out.state) == "out") +
                        check("stderr", text(err.state) == "err") +
                        check("borrowed", (out.state.closes == 0) && (err.state.closes == 0))
                }
                """));
    }

    @Test
    void multiStagePipelinesCarryExactBinaryBytes(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/cat");
        assertEquals("", report(directory, """
                probe: () => {
                    payload: pattern(256 * 64)
                    cat: Commands.command("/bin/cat", [], Map(), null)
                    two: sink()
                    input: source([payload])
                    first: Commands.run(execution, [cat, cat], input.endpoint, two.endpoint, [null, null]).wait().value()
                    four: sink()
                    second: Commands.run(execution, [cat, cat, cat, cat], source([payload, payload]).endpoint,
                        four.endpoint, [null, null, null, null]).wait().value()
                    doubled: Encoding.UTF8.encode("")
                    for(octet in payload) { doubled.add(octet) }
                    for(octet in payload) { doubled.add(octet) }
                    check("two", first.success && sameOctets(joined(two.state), payload)) +
                        check("four", second.success && sameOctets(joined(four.state), doubled)) +
                        check("input-borrowed", input.state.closes == 0)
                }
                """));
    }

    /** Each stream exceeds the native pipe capacity; checked by count and per chunk. */
    @Test
    void largeSimultaneousStdoutAndStderrStaySeparate(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/sh", "/usr/bin/head", "/usr/bin/tr");
        assertEquals("", report(directory, """
                probe: () => {
                    out: sink()
                    err: sink()
                    script: "/usr/bin/head -c 200000 /dev/zero | /usr/bin/tr '\\\\000' o & " +
                        "/usr/bin/head -c 200000 /dev/zero | /usr/bin/tr '\\\\000' e >&2; wait"
                    command: Commands.command("/bin/sh", ["-c", script], Map(), null)
                    result: Commands.run(execution, [command], null, out.endpoint, [err.endpoint]).wait().value()
                    check("success", result.success) +
                        check("stdout-size", out.state.size == 200000) +
                        check("stderr-size", err.state.size == 200000) +
                        check("stdout-only", uniform(out.state, 111)) +
                        check("stderr-only", uniform(err.state, 101))
                }
                """));
    }

    @Test
    void nonzeroAndSignalExitsAreDataNotFailures(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/sh");
        assertEquals("", report(directory, """
                probe: () => {
                    nonzero: Commands.run(execution, [Commands.command("/bin/sh", ["-c", "exit 7"], Map(), null)],
                        null, null, [null]).wait().value()
                    killed: Commands.run(execution, [Commands.command("/bin/sh", ["-c", "kill -TERM $$"], Map(), null)],
                        null, null, [null]).wait().value()
                    check("nonzero", nonzero.statuses[0].exited() && (nonzero.statuses[0].exitCode() == 7)) +
                        check("nonzero-data", (nonzero.success == false) && (nonzero.stopped == false) &&
                            (nonzero.failures.size() == 0)) +
                        check("signal", killed.statuses[0].signaled() && (killed.statuses[0].exitCode() === null)) +
                        check("signal-data", (killed.success == false) && (killed.stopped == false) &&
                            (killed.failures.size() == 0))
                }
                """));
    }

    /**
     * The Java process backend cannot verify a terminal category: every wait is an IOError. A
     * synchronous host entry keeps RootActor exclusivity while it suspends, so the run and its
     * producer live in a separate holder Actor that receives the grant explicitly at creation;
     * the host entry only awaits that Actor's reply.
     */
    @Test
    void unverifiedEmbeddingProviderReportsWaitIOErrors() {
        assumePrograms("/bin/true");
        try (Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE)
                .option("protos.AllowExecution", "true")
                .allowCreateProcess(true)
                .allowCreateThread(true)
                .allowIO(IOAccess.ALL)
                .build()) {
            ProtosEmbeddedModules.install(context, java.util.Map.of("app:runner", GUEST + """
                    start: (grant) => {
                        {
                            probe: () => {
                                result: Commands.run(grant, [Commands.command("/bin/true", [], Map(), null)],
                                    null, null, [null]).wait().value()
                                kind: IOError.handle(() => { result.error.signal() }, (error) => { "io" })
                                check("wait-failure", (result.failures[0].phase == "wait") && (kind == "io")) +
                                    check("no-status", result.statuses[0] === null) +
                                    check("started", result.started[0]) +
                                    check("unsuccessful", result.success == false)
                            }
                        }
                    }
                    """));
            context.eval(ProtosLanguage.ID, """
                    runner: Actor.spawn("app:runner", "start", execution)
                    probe: () => { runner.request("probe").value() }
                    finish: () => {
                        runner.stop()
                        runner.termination().value()
                        true
                    }
                    0
                    """);
            try {
                assertEquals("", context.getBindings(ProtosLanguage.ID).getMember("probe").execute().asString());
            } finally {
                assertTrue(context.getBindings(ProtosLanguage.ID).getMember("finish").execute().asBoolean());
            }
        }
    }

    /**
     * head exits after 10 octets while 1 MiB (beyond every pipe and host buffer) is still being
     * forwarded to it, so the link write to its closed stdin must fail as an ordinary IOError.
     * How many octets head printed and how cat ended race with the cleanup and are not asserted.
     */
    @Test
    void earlyDownstreamCloseIsAGenericBrokenPipe(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/cat", "/usr/bin/head");
        assertEquals("", report(directory, """
                probe: () => {
                    chunk: pattern(65536)
                    chunks: Array()
                    index: 0
                    while(index < 16) {
                        chunks = Array(...chunks, chunk)
                        index = index + 1
                    }
                    out: sink()
                    cat: Commands.command("/bin/cat", [], Map(), null)
                    head: Commands.command("/usr/bin/head", ["-c", "10"], Map(), null)
                    result: Commands.run(execution, [cat, head], source(chunks).endpoint, out.endpoint,
                        [null, null]).wait().value()
                    brokenPipe: false
                    for(failure in result.failures) {
                        if((failure.phase == "transfer") && (failure.stage == 1) && (failure.stream == "stdin")) {
                            brokenPipe = IOError.handle(() => { failure.error.signal() }, (error) => { true })
                        }
                    }
                    check("broken-pipe", brokenPipe) +
                        check("bounded-output", out.state.size <= 10) +
                        check("stopped", result.stopped && (result.success == false)) +
                        check("started", result.started[0] && result.started[1])
                }
                """));
    }

    @Test
    void partialAcquisitionFailureCleansUpStartedStages(@TempDir Path directory)
            throws Exception {
        assumePrograms("/bin/sleep");
        Set<Long> before = childIds();
        assertEquals("", report(directory, """
                probe: () => {
                    missing: Commands.command("/nonexistent/protos-lib027", [], Map(), null)
                    sleeper: Commands.command("/bin/sleep", ["30"], Map(), null)
                    result: Commands.run(execution, [missing, sleeper], null, null, [null, null]).wait().value()
                    check("started", (result.started[0] == false) && result.started[1]) +
                        check("launch-failure", result.failures[0].phase == "launch") +
                        check("stopped", result.stopped) +
                        check("terminated", result.statuses[1].signaled())
                }
                """));
        assertNoNewChild(before);
    }

    /**
     * The run reads its borrowed input only after stage 0 was acquired, so a stop requested from
     * a Task spawned by that first read stops a live child. The read answers a genuine pending
     * operation (another child's wait), which the stop cancels. Whether the child reports a
     * signal or another status is not asserted.
     */
    @Test
    void explicitStopOfAnAcquiredChildCompletes(@TempDir Path directory) throws Exception {
        assumePrograms("/bin/sleep");
        Set<Long> before = childIds();
        assertEquals("", report(directory, """
                probe: () => {
                    blocker: execution.start("/bin/sleep", ["30"], Map(), null).value()
                    run: null
                    same: false
                    input: {
                        read: (maxBytes) => {
                            (() => {
                                same = run.stop() === run
                                null
                            }).future()
                            blocker.wait()
                        }
                    }
                    run = Commands.run(execution, [Commands.command("/bin/sleep", ["30"], Map(), null)],
                        input, null, [null])
                    result: run.wait().value()
                    blocker.terminate().value()
                    blocker.wait().value()
                    check("same-handle", same) +
                        check("stopped", result.stopped && (result.success == false)) +
                        check("acquired", result.started[0]) +
                        check("cancelled-input", result.cancelledOperations.size() >= 1)
                }
                """));
        assertNoNewChild(before);
    }

    @Test
    void descriptionsAreReusedAcrossRepeatedAndConcurrentRuns(@TempDir Path directory)
            throws IOException {
        assumePrograms("/bin/echo");
        assertEquals("", report(directory, """
                probe: () => {
                    echo: Commands.command("/bin/echo", ["again"], Map(), null)
                    a: sink()
                    b: sink()
                    first: Commands.run(execution, [echo], null, a.endpoint, [null])
                    second: Commands.run(execution, [echo], null, b.endpoint, [null])
                    one: first.wait().value()
                    two: second.wait().value()
                    c: sink()
                    three: Commands.run(execution, [echo], null, c.endpoint, [null]).wait().value()
                    check("concurrent", one.success && two.success) +
                        check("repeated", three.success) +
                        check("output", (text(a.state) == "again\\n") && (text(b.state) == "again\\n") &&
                            (text(c.state) == "again\\n"))
                }
                """));
    }

    @Test
    void resultIdentityAndFrozenStructures(@TempDir Path directory) throws IOException {
        assumePrograms("/bin/true");
        assertEquals("", report(directory, """
                probe: () => {
                    run: Commands.run(execution, [Commands.command("/bin/true", [], Map(), null)], null, null, [null])
                    first: run.wait()
                    second: run.wait()
                    result: first.value()
                    frozen: Error.handle(() => { result.success = false; false }, (error) => { true })
                    frozenStarted: Error.handle(() => { result.started[0] = false; false }, (error) => { true })
                    check("fresh", first !== second) +
                        check("identity", second.value() === result) +
                        check("frozen", frozen && frozenStarted) +
                        check("success", result.success)
                }
                """));
    }
}
