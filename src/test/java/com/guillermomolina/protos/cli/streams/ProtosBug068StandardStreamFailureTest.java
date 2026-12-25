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
package com.guillermomolina.protos.cli.streams;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.cli.ProtosCli;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Failures of the real process streams are observable only in the executable's own process. */
final class ProtosBug068StandardStreamFailureTest {
    private static final File FULL_DEVICE = new File("/dev/full");
    private static final String STDERR_WRITE =
            "process.stderr().write(Encoding.UTF8.encode(\"lost\")).value()";

    @TempDir Path temporary;

    @Test
    void fullStandardOutputFailsTheWrite() throws Exception {
        assumeTrue(FULL_DEVICE.exists());
        Path err = temporary.resolve("err");
        assertEquals(1, run(FULL_DEVICE, err.toFile(), "-e", "print(\"lost\")"));
        assertTrue(Files.readString(err).startsWith("Error: "), Files.readString(err));
    }

    @Test
    void failedWriteSignalsAnIOErrorThatTheProgramCanHandle() throws Exception {
        assumeTrue(FULL_DEVICE.exists());
        Path err = temporary.resolve("err");
        assertEquals(
                0,
                run(
                        FULL_DEVICE,
                        err.toFile(),
                        "-e",
                        "IOError.handle(() => { print(\"lost\") }, (error) => { "
                                + "process.stderr().write(Encoding.UTF8.encode(\"handled\")).value() })"));
        assertEquals("handled", Files.readString(err));
    }

    @Test
    void fullStandardErrorFailsTheWrite() throws Exception {
        assumeTrue(FULL_DEVICE.exists());
        Path out = temporary.resolve("out");
        assertEquals(1, run(out.toFile(), FULL_DEVICE, "-e", STDERR_WRITE));
    }

    @Test
    void closedPipeFailsTheWrite() throws Exception {
        Path err = temporary.resolve("err");
        // The child waits for stdin, so its reader is closed before the first write.
        Process child =
                command("-e", "process.stdin().read(1).value(); print(\"lost\")")
                        .redirectError(err.toFile())
                        .start();
        child.getInputStream().close();
        child.getOutputStream().close();
        assertEquals(1, exitStatus(child));
        assertTrue(Files.readString(err).startsWith("Error: "), Files.readString(err));
    }

    @Test
    void successfulOutputKeepsItsContentOrderAndStatus() throws Exception {
        Path out = temporary.resolve("out");
        Path err = temporary.resolve("err");
        assertEquals(
                0,
                run(
                        out.toFile(),
                        err.toFile(),
                        "-e",
                        "print(\"first\"); " + STDERR_WRITE + "; print(\"second\")"));
        assertEquals("first\nsecond\n", Files.readString(out));
        assertEquals("lost", Files.readString(err));
    }

    private static int run(File out, File err, String... arguments) throws Exception {
        return exitStatus(command(arguments).redirectOutput(out).redirectError(err).start());
    }

    private static int exitStatus(Process child) throws Exception {
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), "protos did not finish");
            return child.exitValue();
        } finally {
            child.destroyForcibly();
        }
    }

    private static ProcessBuilder command(String... arguments) {
        var command =
                new java.util.ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin/java").toString(),
                                "--enable-native-access=ALL-UNNAMED",
                                "--sun-misc-unsafe-memory-access=allow",
                                "-cp",
                                System.getProperty(
                                        "surefire.test.class.path",
                                        System.getProperty("java.class.path")),
                                ProtosCli.class.getName()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("PROTOS_HOME", Path.of("").toAbsolutePath().toString());
        return builder;
    }
}
