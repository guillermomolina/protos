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
package com.guillermomolina.protos.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Real signals reach a separate executable, sent by a child process of the guest program. */
final class ProtosI226CooperativeTerminationTest {
    /** The body waits for a long child; its cleanup suspends until a second signal was sent. */
    private static final String PROGRAM = """
            signalParent: (script) => execution.start("/bin/sh", ["-c", script], Map(), null).value()
            (() => {
                signalParent("kill -%s $PPID; exec /bin/sleep 20").wait().value()
                print("not cancelled")
            }).ensure(() => {
                signalParent("kill -%s $PPID").wait().value()
                print("cleaned")
                %s
            })
            """;

    @BeforeEach
    void requireSupportedHost() {
        assumeTrue(System.getProperty("os.name").equals("Linux"));
        assumeTrue(System.getProperty("os.arch").matches("amd64|x86_64"));
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && Files.isExecutable(Path.of("/bin/sleep")));
    }

    private static ProtosI211StandaloneInterruptionTest.ExecutableResult run(
            String first, String second, String lastCleanup) throws Exception {
        return ProtosI211StandaloneInterruptionTest.executable(null,
                "--cooperative-interrupt", "-e", PROGRAM.formatted(first, second, lastCleanup));
    }

    @Test
    void repeatedTerminationRunsSuspendingCleanupOnceAndSelects143() throws Exception {
        var result = run("TERM", "TERM", "null");
        assertEquals(143, result.code(), result.stderr());
        assertEquals("cleaned\n", result.stdout());
    }

    @Test
    void interruptDuringTerminationCleanupKeeps143() throws Exception {
        var result = run("TERM", "INT", "null");
        assertEquals(143, result.code(), result.stderr());
        assertEquals("cleaned\n", result.stdout());
    }

    @Test
    void terminationDuringInterruptCleanupKeeps130() throws Exception {
        var result = run("INT", "TERM", "null");
        assertEquals(130, result.code(), result.stderr());
        assertEquals("cleaned\n", result.stdout());
    }

    @Test
    void cleanupFailurePrevailsOverTermination() throws Exception {
        var result = run("TERM", "TERM", "Error { message: \"cleanup failed\" }.signal()");
        assertEquals(1, result.code(), result.stderr());
        assertTrue(result.stderr().contains("cleanup failed"), result.stderr());
    }

    @Test
    void terminationInheritedAsIgnoredStaysIgnored() throws Exception {
        var command = new ArrayList<>(List.of(
                "/bin/sh", "-c", "trap '' TERM; exec \"$@\"", "sh"));
        command.addAll(ProtosI211StandaloneInterruptionTest.command(List.of(),
                "--cooperative-interrupt", "-e", """
                execution.start("/bin/sh", ["-c", "kill -TERM $PPID"], Map(), null).value().wait().value()
                (() => null).future().value()
                print("completed")
                """));
        var result = ProtosI211StandaloneInterruptionTest.execute(null, command);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("completed\n", result.stdout());
        assertFalse(result.stderr().contains("Error"), result.stderr());
    }
}
