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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Owned process groups over the standalone execution grant and real POSIX programs
 * (EXTERNAL_PROCESS.md §§2, 4, 7.1, 8). Every descendant reports its own identifier on stdout, so
 * a test observes exactly the processes it created.
 */
@org.junit.jupiter.api.parallel.Isolated
@Timeout(value = 30, unit = TimeUnit.SECONDS)
final class ProtosI224OwnedProcessGroupTest {
    private static final String GUEST =
            """
            shell: (script) => {
                child: execution.startGroup("/bin/sh", ["-c", script], Map(), null).value()
                child.stdin().close().value()
                child
            }
            line: (endpoint) => {
                text: ""
                piece: Encoding.UTF8.decode(endpoint.read(1).value())
                while(piece != "\\n") {
                    text = text + piece
                    piece = Encoding.UTF8.decode(endpoint.read(1).value())
                }
                text
            }
            invalid: (thunk) => {
                InvalidIOArgument.handle(() => { thunk().value(); false }, (error) => { true })
            }
            """;

    @BeforeEach
    void requirePrograms() {
        ProtosI166ExternalExecutionLaunchTest.assumeProgram("/bin/sh");
        ProtosI166ExternalExecutionLaunchTest.assumeProgram("/bin/sleep");
        ProtosI166ExternalExecutionLaunchTest.assumeProgram("/bin/true");
    }

    private static Object probe(Path directory, String source) throws IOException {
        try (ProtosStandaloneHostedSession session = ProtosI166ExternalExecutionLaunchTest.open(
                directory, GUEST + source, ExecutionGrant.HOST_EXECUTION)) {
            return ProtosI166ExternalExecutionLaunchTest.invoke(session, "probe");
        }
    }

    /** Whether {@code pid} runs; a zombie that nobody reaped yet does not. */
    private static boolean executing(long pid) throws IOException {
        String stat;
        try {
            stat = Files.readString(Path.of("/proc", Long.toString(pid), "stat"));
        } catch (NoSuchFileException gone) {
            return false;
        } catch (IOException gone) {
            return Files.exists(Path.of("/proc", Long.toString(pid)));
        }
        char state = stat.charAt(stat.lastIndexOf(')') + 2);
        return state != 'Z' && state != 'X';
    }

    private static long pid(Object reported) {
        return Long.parseLong(((ProtosStringValue) reported).value());
    }

    @Test
    void endGroupEndsMembersThatIgnoreATerminationRequest(@TempDir Path directory)
            throws IOException {
        try (ProtosStandaloneHostedSession session = ProtosI166ExternalExecutionLaunchTest.open(
                directory, GUEST + """
                state: { child: null }
                probe: () => {
                    state.child = shell("trap '' TERM; /bin/sleep 60 & echo $!; wait; wait")
                    pid: line(state.child.stdout())
                    state.child.terminate().value()
                    pid
                }
                finish: () => {
                    ended: state.child.endGroup().value()
                    status: state.child.wait().value()
                    (ended === null) && status.signaled() && (drain(state.child.stdout()) == "")
                }
                """, ExecutionGrant.HOST_EXECUTION)) {
            long descendant = pid(ProtosI166ExternalExecutionLaunchTest.invoke(session, "probe"));
            assertTrue(executing(descendant));
            assertSame(Boolean.TRUE, ProtosI166ExternalExecutionLaunchTest.invoke(session, "finish"));
            assertFalse(executing(descendant));
        }
    }

    @Test
    void endGroupReachesDescendantsAfterTheDirectChildExitedAndIsRepeatable(@TempDir Path directory)
            throws IOException {
        try (ProtosStandaloneHostedSession session = ProtosI166ExternalExecutionLaunchTest.open(
                directory, GUEST + """
                state: {
                    child: null
                    status: null
                }
                probe: () => {
                    state.child = shell("/bin/sleep 60 & echo $!; exit 7")
                    state.status = state.child.wait().value()
                    line(state.child.stdout())
                }
                finish: () => {
                    first: state.child.endGroup().value()
                    second: state.child.endGroup().value()
                    (state.status.exitCode() == 7) && (first === null) && (second === null) &&
                        (drain(state.child.stdout()) == "") &&
                        (state.child.wait().value().exitCode() == 7)
                }
                """, ExecutionGrant.HOST_EXECUTION)) {
            long descendant = pid(ProtosI166ExternalExecutionLaunchTest.invoke(session, "probe"));
            assertTrue(executing(descendant), "the exit of the direct child must not end its group");
            assertSame(Boolean.TRUE, ProtosI166ExternalExecutionLaunchTest.invoke(session, "finish"));
            assertFalse(executing(descendant));
        }
    }

    /** The observed exit proves that the request was submitted before the cancellation. */
    @Test
    void cancellationAfterSubmissionDoesNotUndoTheRequest(@TempDir Path directory)
            throws IOException {
        assertSame(Boolean.TRUE, probe(directory, """
                probe: () => {
                    child: shell("/bin/sleep 60")
                    request: child.endGroup()
                    status: child.wait().value()
                    request.cancel()
                    status.signaled() && (request.value() === null)
                }
                """));
    }

    @Test
    void processEndEndsAGroupWhoseDirectChildAlreadyExited(@TempDir Path directory)
            throws IOException {
        long descendant = pid(probe(directory, """
                probe: () => {
                    child: shell("trap '' TERM; /bin/sleep 60 & echo $!; exit 0")
                    child.wait().value()
                    line(child.stdout())
                }
                """));
        assertFalse(executing(descendant));
    }

    @Test
    void onlyAChildOfStartGroupHasAGroupToEnd(@TempDir Path directory) throws IOException {
        assertSame(Boolean.TRUE, probe(directory, """
                probe: () => {
                    child: execution.start("/bin/sleep", ["60"], Map(), null).value()
                    refused: invalid(() => { child.endGroup() })
                    child.terminate().value()
                    refused && child.wait().value().signaled()
                }
                """));
    }

    @Test
    void startGroupValidatesAndLaunchesLikeStart(@TempDir Path directory) throws IOException {
        assertSame(Boolean.TRUE, probe(directory, """
                probe: () => {
                    environment: Map()
                    environment["ONLY"] = "value"
                    child: execution.startGroup("/bin/sh", ["-c", "echo \\"$ONLY $1\\"; pwd", "sh", "$x"],
                        environment, "/").value()
                    arity: Error.handle(() => { execution.startGroup("/bin/true"); false }, (error) => { true })
                    missing: IOError.handle(() => {
                        execution.startGroup("/nonexistent/protos-i224", [], Map(), null).value()
                        false
                    }, (error) => { true })
                    relative: IOError.handle(() => {
                        execution.startGroup("/bin/true", [], Map(), "relative").value()
                        false
                    }, (error) => { true })
                    (drain(child.stdout()) == "value $x\\n/\\n") && arity && missing && relative &&
                        invalid(() => { execution.startGroup("/bin/true", [1], Map(), null) })
                }
                """));
    }

    @Test
    void commandsUseAGroupThroughAnAdapter(@TempDir Path directory) throws IOException {
        assertSame(Boolean.TRUE, probe(directory, """
                Commands: import("std:io/commands")
                probe: () => {
                    acquired: { child: null }
                    adapter: {
                        start: (executable, arguments, environment, workingDirectory) => {
                            started: execution.startGroup(
                                executable, arguments, environment, workingDirectory)
                            acquired.child = started.value()
                            started
                        }
                    }
                    result: Commands.run(adapter, [Commands.command("/bin/true", [], Map(), null)],
                        null, null, [null]).wait().value()
                    result.success && (acquired.child.endGroup().value() === null)
                }
                """));
    }

    /** The unreaped leader keeps the group identifier in use while a member remains. */
    @Test
    void leaderIsReapedOnlyAfterItsGroupEnded() throws Exception {
        var provider = new ProtosPosixProcessHandler();
        var leader = provider.startGroup(
                List.of("/bin/sh", "-c", "/bin/sleep 60 & echo $!; exit 3"), "/", Map.of());
        leader.getOutputStream().close();
        long descendant;
        try {
            var output = leader.inputReader();
            descendant = Long.parseLong(output.readLine());
            assertEquals(3, leader.waitFor());
            assertFalse(leader.pollGroup(false));
            assertFalse(leader.groupReaped());
            assertTrue(Files.exists(Path.of("/proc", Long.toString(leader.pid()))));
            assertTrue(executing(descendant));
        } finally {
            while (!leader.pollGroup(true)) {
                Thread.sleep(5);
            }
        }
        assertTrue(leader.groupReaped());
        assertFalse(executing(descendant));
        assertEquals(3, leader.exitValue());
        leader.getInputStream().close();
        leader.getErrorStream().close();
        assertTrue(leader.pollGroup(true), "a released group answers without a native request");
    }

    @Test
    void aGroupWithoutLeftoversIsReapedWithoutARequest() throws Exception {
        var provider = new ProtosPosixProcessHandler();
        var leader = provider.startGroup(List.of("/bin/true"), "/", Map.of());
        assertEquals(0, leader.waitFor());
        assertTrue(leader.pollGroup(false));
        assertTrue(leader.groupReaped());
        leader.getOutputStream().close();
        leader.getInputStream().close();
        leader.getErrorStream().close();
    }

    @Test
    void aFailedGroupLaunchLeavesNoChild(@TempDir Path directory)
            throws Exception {
        var provider = new ProtosPosixProcessHandler();
        try (var children = ProcessHandle.current().children()) {
            var before = children.map(ProcessHandle::pid).toList();
            assertThrows(IOException.class, () -> provider.startGroup(
                    List.of(directory.resolve("missing").toString()), "/", Map.of()));
            try (var after = ProcessHandle.current().children()) {
                assertTrue(after.allMatch(child -> before.contains(child.pid())));
            }
        }
    }
}
