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

package com.guillermomolina.protos.cli.timing;

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.cli.ProtosCli;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Explicit, independent CLI Timing authorization (PROCESS_IO.md, TIMING.md). */
final class ProtosCliTimingOptionTest {
    private record Result(int code, String stdout, String stderr) {}

    private static final String PROBE = "print(context.hasSlot(\"timing\"))";

    private static Result run(String... arguments) {
        return runWithCli(new ProtosCli(), new byte[0], arguments);
    }

    private static Result runWithCli(ProtosCli cli, byte[] input, String... arguments) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = cli.run(arguments, new ByteArrayInputStream(input),
                new PrintStream(stdout), new PrintStream(stderr));
        return new Result(code, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    @Test
    void absentWhenRestrictedAndResetWhenTheCliInstanceIsReused() {
        ProtosCli cli = new ProtosCli();
        Result granted = runWithCli(cli, new byte[0], "--allow-timing", "-e", PROBE);
        assertEquals(0, granted.code(), granted.stderr());
        assertEquals("true\n", granted.stdout());
        Result denied = runWithCli(cli, new byte[0], "--restricted", "-e", PROBE);
        assertEquals(0, denied.code(), denied.stderr());
        assertEquals("false\n", denied.stdout());
        Result absent = run("--restricted", "-e", "timing");
        assertEquals(1, absent.code());
        assertTrue(absent.stderr().startsWith("Error:"), absent.stderr());
    }

    @Test
    void clockAndOtherPermissionsAreIndependentOfTiming() {
        Result clockOnly = run("--allow-clock", "-e", PROBE);
        assertEquals("false\n", clockOnly.stdout(), clockOnly.stderr());
        Result timingOnly = run("--allow-timing", "-e", "print(context.hasSlot(\"clock\"))");
        assertEquals("false\n", timingOnly.stdout(), timingOnly.stderr());
        Result others = run("--allow-network", "--allow-entropy", "--allow-resolver", "-e", PROBE);
        assertEquals("false\n", others.stdout(), others.stderr());
        Result both = run("--allow-clock", "--allow-timing", "-e",
                PROBE + "\nprint(context.hasSlot(\"clock\"))");
        assertEquals(0, both.code(), both.stderr());
        assertEquals("true\ntrue\n", both.stdout());
    }

    @Test
    void grantedOperationsComposeAsOrdinaryProtos() {
        Result result = run("--allow-timing", "-e", """
                now: timing.monotonicNanoseconds()
                print(Integer.recognizes(now))
                print(timing.atNanoseconds(now).value() === null)
                print(timing.atNanoseconds(timing.monotonicNanoseconds() + 1000000).value() === null)
                distant: timing.atNanoseconds(now + 3600000000000)
                print(DeadlineExceeded.handle(() => { timing.observeUntil(distant, now).value(); false }, (error) => { true }))
                distant.cancel()
                print(InvalidIOArgument.handle(() => { timing.monotonicNanoseconds(1); false }, (error) => { true }))
                """);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("true\ntrue\ntrue\ntrue\ntrue\n", result.stdout());
    }

    @Test
    void sourceReplRunAndDebugEntriesAcceptTheGrantBeforeTheEntry(@TempDir Path directory) throws Exception {
        Path source = directory.resolve("timing.protos");
        Files.writeString(source, PROBE + "\nprint(process.args().at(0))\n");
        Result granted = run("--allow-timing", source.toString(), "x");
        assertEquals(0, granted.code(), granted.stderr());
        assertEquals("true\nx\n", granted.stdout());
        Result argument = run("--restricted", source.toString(), "--allow-timing");
        assertEquals(0, argument.code(), argument.stderr());
        assertEquals("false\n--allow-timing\n", argument.stdout());

        byte[] commands = "context.hasSlot(\"timing\")\n:quit\n".getBytes(StandardCharsets.UTF_8);
        Result repl = runWithCli(new ProtosCli(), commands, "--allow-timing");
        assertEquals(0, repl.code(), repl.stderr());
        assertTrue(repl.stdout().contains("true"), repl.stdout());

        Result debug = run("debug", "--allow-timing", "nonexistent-timing-debug.protos");
        assertEquals(1, debug.code());
        assertTrue(debug.stderr().startsWith("protos debug: cannot read"), debug.stderr());
    }

    @Test
    void serviceEntryReceivesOnlyItsExplicitTimingPermission(@TempDir Path directory) throws Exception {
        Path source = directory.resolve("timing-service.protos");
        Files.writeString(source, """
                hadTiming: context.hasSlot("timing")
                writer: TextWriter(process.stdout(), process.stdoutEncoding())
                service: () => {
                    Actor.current().send("finish")
                    {
                        finish: () => {
                            if(hadTiming) {
                                timing.atNanoseconds(timing.monotonicNanoseconds()).value()
                                writer.writeLine("true").value()
                            } else {
                                writer.writeLine("false").value()
                            }
                            Actor.current().stop()
                            null
                        }
                    }
                }
                """);
        Result denied = run("--service=service", source.toString());
        assertEquals(0, denied.code(), denied.stderr());
        assertEquals("false\n", denied.stdout());
        Result granted = run("--allow-timing", "--service=service", source.toString());
        assertEquals(0, granted.code(), granted.stderr());
        assertEquals("true\n", granted.stdout());
    }

    @Test
    void duplicatesPlacementHelpAndBundledToolsAreRejected() {
        assertEquals(2, run("--allow-timing", "--allow-timing", "-e", "null").code());
        assertEquals(2, run("run", "--allow-timing", "--allow-timing", "entry").code());
        assertEquals(2, run("--allow-timing", "debug", "--allow-timing", "entry.protos").code());
        assertEquals(2, run("--allow-timing", "--help").code());
        assertEquals(2, run("--allow-timing", "--version").code());
        assertEquals(2, run("--allow-timing", "package").code());
        assertEquals(2, run("package", "--allow-timing").code());
        assertEquals(1, run("test", "--allow-timing").code());
        assertEquals(2, run("--allow-timing", "test").code());
        assertEquals(2, run("format", "--allow-timing").code());
        assertEquals(2, run("lint", "--allow-timing").code());
        assertEquals(2, run("language-server", "--allow-timing").code());
        String help = run("--help").stdout();
        assertTrue(help.contains("--allow-timing (initial application RootActor only"), help);
    }
}
