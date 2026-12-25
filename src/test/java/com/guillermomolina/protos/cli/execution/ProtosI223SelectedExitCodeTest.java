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

package com.guillermomolina.protos.cli.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.cli.ProtosCli;
import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** PROCESS_IO.md §28.2: the exit status selected by a standalone program. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
final class ProtosI223SelectedExitCodeTest {
    private record Result(int code, String stdout, String stderr) {}

    private static final String ATTEMPT =
            "Error.handle(() => { process.setExitCode(3); \"accepted\" }, (error) => { \"rejected\" })";

    @TempDir Path directory;

    private static Result run(String... arguments) {
        return runWithInput("", arguments);
    }

    private static Result runWithInput(String input, String... arguments) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = new ProtosCli().run(
                arguments,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(stdout),
                new PrintStream(stderr));
        return new Result(code, stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8));
    }

    private static void assertResult(int code, String stdout, Result result) {
        assertEquals(code, result.code(), result.stderr());
        assertEquals(stdout, result.stdout(), result.stderr());
    }

    private Path source(String name, String text) throws Exception {
        return Files.writeString(directory.resolve(name), text);
    }

    @Test
    void theCallReturnsNullAndTheProgramContinuesToItsSelectedStatus() throws Exception {
        String program = "print(process.setExitCode(3) === null)\nprint(\"after\")\n";
        assertResult(3, "true\nafter\n", run("-e", program));
        assertResult(3, "true\nafter\n", run(source("main.protos", program).toString()));
        assertResult(0, "", run("-e", "7"));
    }

    @Test
    void everyStatusFromZeroTo255IsAcceptedAndTheLastOneWins() {
        for (int code : new int[] {0, 1, 2, 70, 130, 255}) {
            assertResult(code, "", run("-e", "process.setExitCode(9)\nprocess.setExitCode(" + code + ")"));
        }
    }

    @Test
    void anyOtherValueFailsInTheCallAndKeepsThePreviousStatus() {
        assertResult(4, "rejected\n".repeat(10), run("-e", """
                process.setExitCode(4)
                attempt: (block) => {
                    print(Error.handle(() => { block(); "accepted" }, (error) => { "rejected" }))
                }
                for(bad in Array(-1, 256, 99999999999999999999, 3.0, "3", true, null, Array(3))) {
                    attempt(() => { process.setExitCode(bad) })
                }
                attempt(() => { process.setExitCode() })
                attempt(() => { process.setExitCode(1, 2) })
                """));
    }

    @Test
    void cleanupAndChildTasksMayStillSelectTheStatus() {
        assertResult(5, "", run("-e",
                "(() => { process.setExitCode(3) }).ensure(() => { process.setExitCode(5) })"));
        assertResult(6, "", run("-e",
                "(() => { process.setExitCode(6) }).future()\nprocess.setExitCode(3)"));
    }

    @Test
    void anUncaughtErrorPrevailsOverTheSelectedStatus() {
        Result result = run("-e", "process.setExitCode(0)\nprocess.setExitCode(5)\nError().signal()");
        assertResult(1, "", result);
        assertTrue(result.stderr().startsWith("Error:"), result.stderr());
    }

    @Test
    void anImportedModuleSelectsOnlyThroughTheProcessItReceives() throws Exception {
        source("helper.protos", "select: (process) => { process.setExitCode(8) }\nnull\n");
        Path main = source("main.protos",
                "Helper: import(\"./helper.protos\")\nHelper.select(process)\n");
        assertResult(8, "", run(main.toString()));
    }

    @Test
    void anotherActorCannotSelectEvenWithAProcessProxy() throws Exception {
        source("worker.protos", "worker: () => { { select: (process) => { " + ATTEMPT + " } } }\nnull\n");
        Path main = source("main.protos", """
                process.setExitCode(4)
                worker: Actor.spawn("./worker.protos", "worker")
                print(worker.request("select", process).value())
                worker.stop()
                """);
        assertResult(4, "rejected\n", run(main.toString()));
    }

    @Test
    void theReplServicesAndEmbeddingRejectTheCall() throws Exception {
        Result repl = runWithInput(ATTEMPT + "\n:quit\n");
        assertEquals(0, repl.code(), repl.stderr());
        assertTrue(repl.stdout().contains("rejected"), repl.stdout());

        Path service = source("service.protos", """
                writer: TextWriter(process.stdout(), process.stdoutEncoding())
                service: () => {
                    behavior: {
                        finish: () => {
                            writer.writeLine(%s).value()
                            Actor.current().stop()
                            null
                        }
                    }
                    Actor.current().send("finish")
                    behavior
                }
                """.formatted(ATTEMPT));
        assertResult(0, "rejected\n", run("--service=service", service.toString()));

        ProtosExecutionOutcome embedded = ProtosStandaloneHostedExecution.executeFile(
                Path.of("protos", "lib", "core"), source("embedded.protos", ATTEMPT + "\n"));
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, embedded.state());
        assertEquals("rejected", ((ProtosStringValue) embedded.value()).value());
    }

    @Test
    void aChildExitCodeIsPassedOnButASignalTerminationIsNot() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "/bin/sh is required");
        String child = """
                child: execution.start("/bin/sh", ["-c", "%s"], Map(), null).value()
                process.setExitCode(child.wait().value().exitCode())
                """;
        assertResult(23, "", run("-e", child.formatted("exit 23")));
        assertResult(1, "", run("-e", child.formatted("kill -TERM $$")));
    }
}
