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
package com.guillermomolina.protos.cli.permissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.cli.ProtosCli;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * D280-P2 public CLI selection of the application Filesystem provider: {@code
 * --allow-filesystem=<dir>} is portable by default, {@code --filesystem-mode=portable|reinforced}
 * selects explicitly, and no mode ever falls back to another.
 *
 * <p>The selected provider is identified by a guest-observable File capability: the portable
 * provider never advertises {@code sync}, the reinforced provider always does. Portable cases run
 * on every host; the reinforced success case is an explicit admission on hosts without the Linux
 * primitives, where the refusal itself is asserted instead.
 */
final class ProtosI194CliFilesystemModeTest {
    private static final String WARNING =
            "protos: --allow-filesystem now selects portable confinement by default; use"
                    + " --filesystem-mode=reinforced to retain reinforced confinement."
                    + " Portable mode requires a host-controlled namespace.";
    private static final String PORTABLE = "--filesystem-mode=portable";
    private static final String REINFORCED = "--filesystem-mode=reinforced";

    /** Prints whether the acquired writable File has {@code sync}, then writes through it. */
    private static final String PROVIDER_PROBE =
            """
            Files: import("std:io/files")
            path: Path.relative().child("probe.txt")
            file: filesystem.open(path, write: true, create: true).value()
            print(file.hasSlot("sync"))
            file.close().value()
            Files.writeAllText(filesystem, path, "written", Encoding.UTF8).value()
            """;

    @TempDir Path temporary;

    private record Result(int code, String stdout, String stderr) {}

    private static Result run(String... arguments) {
        return runWithInput(new byte[0], arguments);
    }

    private static Result runWithInput(byte[] input, String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                arguments,
                                new ByteArrayInputStream(input),
                                new PrintStream(out),
                                new PrintStream(err));
        return new Result(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path root() throws IOException {
        return Files.createDirectories(temporary.resolve("data"));
    }

    private static String grant(Path root) {
        return "--allow-filesystem=" + root;
    }

    private static int occurrences(String text, String fragment) {
        int count = 0;
        for (int index = text.indexOf(fragment); index >= 0; index = text.indexOf(fragment, index + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void unqualifiedGrantSelectsPortableAndWarnsExactlyOnce() throws Exception {
        Path root = root();
        Result result = run(grant(root), "-e", PROVIDER_PROBE);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("false\n", result.stdout());
        assertEquals(WARNING + System.lineSeparator(), result.stderr());
        assertFalse(result.stdout().contains("portable confinement"));
        assertEquals("written", Files.readString(root.resolve("probe.txt")));
    }

    @Test
    void explicitPortableIsOrderIndependentAndSilent() throws Exception {
        Path root = root();
        for (String[] arguments :
                new String[][] {
                    {PORTABLE, grant(root), "-e", PROVIDER_PROBE},
                    {grant(root), PORTABLE, "-e", PROVIDER_PROBE}
                }) {
            Result result = run(arguments);
            assertEquals(0, result.code(), result.stderr());
            assertEquals("false\n", result.stdout());
            assertEquals("", result.stderr());
        }
    }

    @Test
    void explicitReinforcedNeverFallsBackToPortable() throws Exception {
        Path root = root();
        for (String[] arguments :
                new String[][] {
                    {REINFORCED, grant(root), "-e", PROVIDER_PROBE},
                    {grant(root), REINFORCED, "-e", PROVIDER_PROBE}
                }) {
            Result result = run(arguments);
            assertFalse(result.stderr().contains(WARNING), result.stderr());
            if (result.code() == 0) {
                // The reinforced provider was available and selected.
                assertEquals("true\n", result.stdout());
            } else {
                // Unavailable here: refused before guest execution, never served by portable.
                assertEquals(1, result.code(), result.stderr());
                assertEquals("", result.stdout());
                assertTrue(
                        result.stderr().contains("cannot authorize Filesystem root"),
                        result.stderr());
                assertFalse(Files.exists(root.resolve("probe.txt")));
            }
        }
    }

    @Test
    void reinforcedSuccessIsAnExplicitAdmission() throws Exception {
        Path root = root();
        Result probe = run(REINFORCED, grant(root), "-e", "null");
        assumeTrue(
                probe.code() == 0,
                "ADMISSION: host cannot provide the reinforced primitives: " + probe.stderr());
        Result result = run(REINFORCED, grant(root), "-e", PROVIDER_PROBE);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("true\n", result.stdout());
        assertEquals("", result.stderr());
    }

    @Test
    void sourceFileAndReplEntriesReceiveThePortableGrant() throws Exception {
        Path root = root();
        Path source = Files.writeString(temporary.resolve("main.protos"), PROVIDER_PROBE);
        Result file = run(grant(root), source.toString(), "argument");
        assertEquals(0, file.code(), file.stderr());
        assertEquals("false\n", file.stdout());
        assertEquals(1, occurrences(file.stderr(), WARNING), file.stderr());

        byte[] input =
                "print(filesystem === filesystem)\nprint(filesystem === filesystem)\n"
                        .getBytes(StandardCharsets.UTF_8);
        Result repl = runWithInput(input, grant(root));
        assertEquals(0, repl.code(), repl.stderr());
        assertTrue(repl.stdout().contains("true"), repl.stdout());
        // One notice per invocation, never per evaluated expression.
        assertEquals(1, occurrences(repl.stderr(), WARNING), repl.stderr());
        assertFalse(repl.stdout().contains("portable confinement"), repl.stdout());

        Result explicit = runWithInput(input, PORTABLE, grant(root));
        assertEquals(0, explicit.code(), explicit.stderr());
        assertEquals(0, occurrences(explicit.stderr(), WARNING), explicit.stderr());
    }

    @Test
    void sourceServiceKeepsThePortableGrantAfterReady() throws Exception {
        Path root = root();
        Path source =
                Files.writeString(
                        temporary.resolve("service.protos"),
                        """
                        Files: import("std:io/files")
                        this.service: () => {
                            Actor.current().send("finish")
                            {
                                finish: () => {
                                    path: Path.relative().child("service.txt")
                                    Files.writeAllText(filesystem, path, "served", Encoding.UTF8).value()
                                    writer: TextWriter(process.stdout(), process.stdoutEncoding())
                                    writer.writeLine(Files.readAllText(filesystem, path, Encoding.UTF8).value()).value()
                                    Actor.current().stop()
                                    null
                                }
                            }
                        }
                        """);
        Result result = run(PORTABLE, grant(root), "--service=service", source.toString());
        assertEquals(0, result.code(), result.stderr());
        assertEquals("served\n", result.stdout());
        assertEquals("served", Files.readString(root.resolve("service.txt")));
    }

    @Test
    void modeIsMergedAcrossTheRunAndDebugOptionRegions() throws Exception {
        Path missing = temporary.resolve("missing");
        Path source = Files.writeString(temporary.resolve("main.protos"), "print(\"ran\")\n");
        // Parsing accepts the mode in either region; the absent root then fails provisioning
        // with status 1 before guest execution and before any debug readiness record.
        for (String[] arguments :
                new String[][] {
                    {PORTABLE, "debug", grant(missing), source.toString()},
                    {grant(missing), "debug", REINFORCED, source.toString()},
                    {"debug", REINFORCED, grant(missing), source.toString()}
                }) {
            Result result = run(arguments);
            assertEquals(1, result.code(), result.stderr());
            assertEquals("", result.stdout());
            assertTrue(result.stderr().contains("cannot authorize Filesystem root"), result.stderr());
        }
        assertFalse(Files.exists(missing), "the directory is never created");
    }

    @Test
    void malformedRepeatedAndOrphanModesAreUsageFailures() throws Exception {
        Path root = root();
        // Bare, empty and unknown modes.
        assertEquals(2, run(grant(root), "--filesystem-mode", "-e", "null").code());
        assertEquals(2, run(grant(root), "--filesystem-mode=", "-e", "null").code());
        assertEquals(2, run(grant(root), "--filesystem-mode=Portable", "-e", "null").code());
        assertEquals(2, run(grant(root), "--filesystem-mode=sandbox", "-e", "null").code());
        assertEquals(2, run("run", grant(root), "--filesystem-mode=", "app").code());
        // Repeated modes, within one region and across both regions.
        assertEquals(2, run(PORTABLE, PORTABLE, grant(root), "-e", "null").code());
        assertEquals(2, run(PORTABLE, grant(root), REINFORCED, "-e", "null").code());
        assertEquals(2, run(PORTABLE, "run", REINFORCED, grant(root), "app").code());
        assertEquals(2, run(REINFORCED, "debug", REINFORCED, grant(root), "main.protos").code());
        // Repeated roots across both regions.
        assertEquals(2, run(grant(root), "run", PORTABLE, grant(root), "app").code());
        // A mode without a Filesystem root, in every application route.
        Result orphan = run(PORTABLE, "-e", "print(\"ran\")");
        assertEquals(2, orphan.code());
        assertFalse(orphan.stdout().contains("ran"));
        assertEquals(2, run(REINFORCED).code());
        assertEquals(2, run("run", PORTABLE, "app").code());
        assertEquals(2, run(REINFORCED, "debug", "main.protos").code());
        // Application options never reach help or version.
        assertEquals(2, run(PORTABLE, grant(root), "--help").code());
        assertEquals(2, run(PORTABLE, "--version").code());
    }

    @Test
    void postEntryModeIsAnOrdinaryApplicationArgument() throws Exception {
        Path root = root();
        Result alone = run("-e", "print(process.args().at(0))", PORTABLE);
        assertEquals(0, alone.code(), alone.stderr());
        assertEquals(PORTABLE + "\n", alone.stdout());
        assertEquals("", alone.stderr());

        // The mode after the entry does not qualify the grant before it.
        Result granted = run(grant(root), "-e", "print(process.args().at(0))", REINFORCED);
        assertEquals(0, granted.code(), granted.stderr());
        assertEquals(REINFORCED + "\n", granted.stdout());
        assertEquals(1, occurrences(granted.stderr(), WARNING), granted.stderr());
    }

    @Test
    void noGrantMeansNoBindingAndNoNotice() {
        Result absent = run("--restricted", "-e", "filesystem");
        assertEquals(1, absent.code());
        assertTrue(absent.stderr().startsWith("Error:"), absent.stderr());
        assertFalse(absent.stderr().contains(WARNING));
    }

    @Test
    void bundledToolsCannotReceiveTheMode() throws Exception {
        Path root = root();
        assertEquals(2, run(PORTABLE, "package").code());
        assertEquals(2, run("package", PORTABLE).code());
        assertEquals(2, run("test", REINFORCED).code());
        assertEquals(2, run("format", PORTABLE).code());
        assertEquals(2, run("lint", PORTABLE).code());
        assertEquals(2, run("language-server", REINFORCED).code());
        assertEquals(2, run(PORTABLE, grant(root), "test").code());
    }

    @Test
    void portableProvisioningFailuresExitOneBeforeGuestExecution() throws Exception {
        Path missing = temporary.resolve("missing");
        Result absent = run(PORTABLE, grant(missing), "-e", "print(\"ran\")");
        assertEquals(1, absent.code());
        assertFalse(absent.stdout().contains("ran"));
        assertTrue(absent.stderr().contains("cannot authorize Filesystem root"), absent.stderr());
        assertFalse(absent.stderr().contains("Internal error"), absent.stderr());
        assertTrue(Files.notExists(missing));

        Path file = Files.writeString(temporary.resolve("file"), "x");
        assertEquals(1, run(PORTABLE, grant(file), "-e", "print(\"ran\")").code());

        Path link = temporary.resolve("link");
        try {
            Files.createSymbolicLink(link, root());
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            assumeTrue(false, "host cannot create symlink fixture");
        }
        Result refused = run(PORTABLE, grant(link), "-e", "print(\"ran\")");
        assertEquals(1, refused.code());
        assertFalse(refused.stdout().contains("ran"));
    }

    @Test
    void portableGrantImpliesNoOtherAuthority() throws Exception {
        Path root = root();
        for (String binding : new String[] {"network", "resolver", "entropy"}) {
            Result result = run(PORTABLE, grant(root), "-e", binding);
            assertEquals(1, result.code(), binding);
            assertTrue(result.stderr().startsWith("Error:"), result.stderr());
        }
    }
}
