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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.execution.ProtosLanguage;
import com.guillermomolina.protos.execution.ProtosModuleResolver;
import com.guillermomolina.protos.execution.ProtosPolyglotRuntimeHost;
import com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver;
import com.guillermomolina.protos.execution.ProtosVersionIdentity;
import com.guillermomolina.protos.execution.ProtosWorkspacePackageApplicationExecution.NetworkGrant;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.source.Source;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtosCliTest {
    private R run(String... args) {
        return runWithInput(new byte[0], args);
    }

    private R runWithInput(byte[] input, String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                args,
                                new ByteArrayInputStream(input),
                                new PrintStream(out),
                                new PrintStream(err));
        return new R(
                code,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void cooperativeInterruptionUsageAndLiteralApplicationArguments() throws Exception {
        assertTrue(run("--help").o.contains("--cooperative-interrupt"));
        assertTrue(run("--help").o.contains("default off"));
        assertTrue(run("--help").o.contains("130"));
        for (String[] args : new String[][] {
                {"--cooperative-interrupt"},
                {"--cooperative-interrupt", "-e", "null"},
                {"--cooperative-interrupt=true", "-e", "null"},
                {"--cooperative-interrupt", "--cooperative-interrupt", "-e", "null"},
                {"--cooperative-interrupt", "--help"},
                {"--cooperative-interrupt", "--version"},
                {"--cooperative-interrupt", "debug", "missing.protos"},
                {"--cooperative-interrupt", "--service=main", "missing.protos"},
                {"--cooperative-interrupt", "test", "--tui"},
                {"test", "--tui", "--cooperative-interrupt"},
                {"package", "--cooperative-interrupt"},
                {"format", "--cooperative-interrupt"},
                {"lint", "--cooperative-interrupt"},
                {"lint", "--cooperative-interrupt=1"},
                {"language-server", "--cooperative-interrupt"}}) {
            R result = run(args);
            assertEquals(2, result.c, java.util.Arrays.toString(args));
            String expected = args[0].startsWith("--cooperative-interrupt=")
                    ? "accepts no value" : args[0].equals("--cooperative-interrupt")
                            ? "executable-only" : "application permissions and service mode";
            assertTrue(result.e.contains(expected), result.e);
        }
        String source = "print(process.args().at(0))";
        assertEquals("--cooperative-interrupt\n", run("-e", source, "--cooperative-interrupt").o);
        Path file = Files.createTempFile("protos-interrupt-arguments-", ".protos");
        try {
            Files.writeString(file, source);
            R result = run(file.toString(), "--cooperative-interrupt");
            assertEquals(0, result.c, result.e);
            assertEquals("--cooperative-interrupt\n", result.o);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void executableRejectsIncompatibleInterruptionWithTheSpecificDiagnostic() throws Exception {
        for (String[] row : new String[][] {
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt"},
                {"-e requires a source argument", "--cooperative-interrupt", "-e"},
                {"may be given only once", "--cooperative-interrupt", "--cooperative-interrupt", "-e", "null"},
                {"accepts no value", "--cooperative-interrupt=", "-e", "null"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "--help"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "--version"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "debug", "missing.protos"},
                {"unavailable to services", "--cooperative-interrupt", "--service=main", "missing.protos"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "test", "--tui"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "lint"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "package"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "format"},
                {"requires SOURCE, -e or ordinary run", "--cooperative-interrupt", "language-server"},
                {"unavailable to debug and services", "debug", "--cooperative-interrupt", "missing.protos"},
                {"application permissions and service mode", "test", "--tui", "--cooperative-interrupt"}}) {
            var result = ProtosI211StandaloneInterruptionTest.executable(null,
                    java.util.Arrays.copyOfRange(row, 1, row.length));
            assertEquals(2, result.code(), result.stderr());
            assertTrue(result.stderr().contains(row[0]), result.stderr());
        }
    }

    @Test
    void executableInlineAndSourceKeepBothOptionsAfterEntryAsArguments(@TempDir Path directory)
            throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").equals("Linux"));
        String source = "print(process.args().at(0))\nprint(process.args().at(1))";
        String option = "--cooperative-interrupt";
        String assurance = "--assure-filesystem-ordinary-access-profile";
        var inline = ProtosI211StandaloneInterruptionTest.executable(null,
                option, "-e", source, option, assurance);
        assertEquals(0, inline.code(), inline.stderr());
        assertEquals(option + "\n" + assurance + "\n", inline.stdout());
        Path file = Files.writeString(directory.resolve("application.protos"), source);
        var direct = ProtosI211StandaloneInterruptionTest.executable(null,
                option, file.toString(), option, assurance);
        assertEquals(0, direct.code(), direct.stderr());
        assertEquals(inline.stdout(), direct.stdout());
    }

    @Test
    void helpVersionAndNonInteractiveResultPolicy() {
        R help = run("--help");
        assertEquals(0, help.c);
        assertTrue(help.o.contains("[args...]"));
        assertTrue(help.o.contains("process.args()"));
        assertTrue(help.o.contains("protos package"));
        assertTrue(help.o.contains("protos test"));
        assertTrue(help.o.contains("protos debug [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] <file> [args...]"));
        assertTrue(help.o.contains("PROTOS_DEBUG_READY"));
        assertTrue(help.o.contains("explicit program output"));
        assertTrue(help.o.contains("protos format [<file>]"));
        // I155 / D248-B: the explicit Filesystem grant forms remain available.
        assertTrue(help.o.contains("protos --allow-filesystem=<dir> <file> [args...]"));
        assertTrue(help.o.contains("protos --allow-filesystem=<dir> -e <source> [args...]"));
        assertTrue(help.o.contains("protos --allow-filesystem=<dir>\n"));
        assertTrue(help.o.contains("protos run --allow-filesystem=<dir> <entry> [args...]"));
        assertTrue(help.o.contains("protos debug --allow-filesystem=<dir> <file> [args...]"));
        assertTrue(help.o.contains(
                "protos run --allow-filesystem=<dir> --filesystem-mode=portable|reinforced <entry> [args...]"));
        assertTrue(help.o.contains("--filesystem-mode=portable|reinforced (with --allow-filesystem only;"));
        assertTrue(help.o.contains("There is no fallback between modes."));
        assertTrue(help.o.contains("never created"));
        assertTrue(help.o.contains("not available to bundled Tools"));
        assertFalse(help.o.contains("--allow-all"));
        assertFalse(help.o.contains("mkdir"));

        String expectedIdentity =
                ProtosCli.versionIdentity(
                        ProtosCli.class.getPackage().getImplementationVersion(),
                        System.getenv(ProtosCli.IMPLEMENTATION_VERSION_ENV));
        assertEquals("Protos " + expectedIdentity + System.lineSeparator(), run("--version").o);
        assertEquals("", run("-e", "1 + 1").o);
        assertEquals("", run("-e", "\"hello\"").o);
        assertEquals("", run("-e", "null").o);
    }

    @Test
    void versionIdentityPrefersPackageThenDistributionThenDevelopment() {
        assertEquals("1.2.3", ProtosCli.versionIdentity("1.2.3", "9.9.9-native"));
        assertEquals("9.9.9-native", ProtosCli.versionIdentity(null, "9.9.9-native"));
        assertEquals("9.9.9-native", ProtosCli.versionIdentity("", "9.9.9-native"));
        assertEquals("development", ProtosCli.versionIdentity(null, null));
        assertEquals("development", ProtosCli.versionIdentity(null, ""));
    }

    @Test
    void sharedVersionIdentityPolicyMatchesCliPrecedence() {
        assertEquals("1.2.3", ProtosVersionIdentity.select("1.2.3", "9.9.9"));
        assertEquals("9.9.9", ProtosVersionIdentity.select(null, "9.9.9"));
        assertEquals("9.9.9", ProtosVersionIdentity.select("", "9.9.9"));
        assertEquals("development", ProtosVersionIdentity.select(null, null));
        assertEquals("development", ProtosVersionIdentity.select(null, ""));
        for (String packageVersion : new String[] {"1.2.3", "", null}) {
            for (String distributionVersion : new String[] {"9.9.9", "", null}) {
                assertEquals(
                        ProtosVersionIdentity.select(packageVersion, distributionVersion),
                        ProtosCli.versionIdentity(packageVersion, distributionVersion));
            }
        }
    }

    @Test
    void cliPrintRunsProtosSourceThroughProcessStdoutWithoutDoubleEcho() {
        R result = run("protos/tests/cli/print-output.protos");

        assertEquals(0, result.c, result.e);
        assertEquals("hello\n42\ntrue\nfalse\nnull\n", result.o);
        assertTrue(result.e.isBlank(), result.e);
    }

    @Test
    void printArityFailuresAreOrdinaryProtosErrors() {
        R zero = run("-e", "print()");
        assertEquals(1, zero.c);
        assertTrue(zero.o.isBlank(), zero.o);
        assertTrue(zero.e.startsWith("Error:"), zero.e);
        assertFalse(zero.e.contains("IllegalArgumentException"), zero.e);

        R two = run("-e", "print(1, 2)");
        assertEquals(1, two.c);
        assertTrue(two.o.isBlank(), two.o);
        assertTrue(two.e.startsWith("Error:"), two.e);
        assertFalse(two.e.contains("IllegalArgumentException"), two.e);
    }

    @Test
    void evalAndFileApplicationArgumentsExcludeLauncherIdentity() throws Exception {
        assertEquals(
                "2\n",
                run("-e", "print(process.args().size())", "one", "two").o);
        assertEquals(
                "two\n",
                run("-e", "print(process.args().at(1))", "one", "two").o);

        Path file = Files.createTempFile("protos-cli-", ".protos");
        try {
            Files.writeString(file, "print(process.args().at(0))");
            R result = run(file.toString(), "application-value");
            assertEquals(0, result.c);
            assertEquals("application-value\n", result.o);
            assertTrue(result.e.isBlank(), result.e);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void standaloneProcessEnvironmentActorAndEncodingAreBootstrapped() {
        assertEquals(
                "true\n",
                run("-e", "print(process.environment().contains(\"PROTOS_NO_SUCH_VARIABLE\") == false)").o);
        assertEquals(
                "true\n",
                run("-e", "print(process.stdinEncoding() === Encoding.UTF8)").o);
        assertEquals(
                "true\n",
                run("-e", "print(process.stdoutEncoding() === Encoding.UTF8)").o);
        assertEquals(
                "true\n",
                run("-e", "print(process.stderrEncoding() === Encoding.UTF8)").o);
        assertEquals(
                "true\n",
                run("-e", "print(Actor.current() === Actor.current())").o);
    }

    @Test
    void publishedHelloWorldAndValuesTutorialRunEndToEnd() {
        R hello = run("protos/examples/hello-world.protos");
        assertEquals(0, hello.c);
        assertEquals("Hello, Protos!\n", hello.o);
        assertTrue(hello.e.isBlank(), hello.e);

        R values = run("protos/tutorials/01-values-and-slots/01-values.protos");
        assertEquals(0, values.c);
        assertEquals("42\nhello\ntrue\nnull\n", values.o);
        assertTrue(values.e.isBlank(), values.e);
    }

    @Test
    void directFileLocalImportsAreCanonicalImporterRelativeAndConfined()
            throws Exception {
        Path root = Files.createTempDirectory("protos-cli009-");
        Path source = root.resolve("main.protos");
        Path helper = root.resolve("helper.protos");
        Path b = root.resolve("b.protos");
        Path caseTarget = root.resolve("CaseTarget.protos");
        Path sub = Files.createDirectory(root.resolve("sub"));
        Path a = sub.resolve("a.protos");
        Path outside =
                root.resolveSibling(
                        root.getFileName().toString() + "-outside.protos");
        try {
            Files.writeString(
                    source,
                    "print(\"main\")\n"
                            + "marker: Object()\n"
                            + "Helper: import(\"./helper.protos\")\n"
                            + "print(Helper.entryMarker === marker)\n",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    helper,
                    "Main: import(\"./main.protos\")\n"
                            + "entryMarker: Main.marker\n",
                    StandardCharsets.UTF_8);

            R cycle = run(source.toString());
            assertEquals(0, cycle.c);
            assertEquals("main\ntrue\n", cycle.o);
            assertTrue(cycle.e.isBlank(), cycle.e);

            Files.writeString(
                    source,
                    "A: import(\"./sub/a.protos\")\n"
                            + "print(A.value)\n",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    a,
                    "B: import(\"../b.protos\")\n"
                            + "value: B.value\n",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    b,
                    "value: \"nested\"\n",
                    StandardCharsets.UTF_8);

            R nested = run(source.toString());
            assertEquals(0, nested.c);
            assertEquals("nested\n", nested.o);
            assertTrue(nested.e.isBlank(), nested.e);

            Files.writeString(
                    outside,
                    "value: \"outside\"\n",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    source,
                    "Outside: import(\"../"
                            + outside.getFileName()
                            + "\")\n",
                    StandardCharsets.UTF_8);
            R escape = run(source.toString());
            assertEquals(1, escape.c);
            assertTrue(escape.o.isBlank(), escape.o);
            assertTrue(escape.e.startsWith("Error:"), escape.e);

            Files.writeString(
                    source,
                    "Missing: import(\"./helper\")\n",
                    StandardCharsets.UTF_8);
            R noImplicitExtension = run(source.toString());
            assertEquals(1, noImplicitExtension.c);
            assertTrue(noImplicitExtension.e.startsWith("Error:"), noImplicitExtension.e);

            Files.writeString(
                    caseTarget,
                    "value: 1\n",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    source,
                    "WrongCase: import(\"./casetarget.protos\")\n",
                    StandardCharsets.UTF_8);
            R wrongCase = run(source.toString());
            assertEquals(1, wrongCase.c);
            assertTrue(wrongCase.e.startsWith("Error:"), wrongCase.e);

            R locationless = run("-e", "import(\"./helper.protos\")");
            assertEquals(1, locationless.c);
            assertTrue(locationless.e.startsWith("Error:"), locationless.e);
        } finally {
            Files.deleteIfExists(a);
            Files.deleteIfExists(sub);
            Files.deleteIfExists(caseTarget);
            Files.deleteIfExists(b);
            Files.deleteIfExists(helper);
            Files.deleteIfExists(source);
            Files.deleteIfExists(root);
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void packageHostRejectsLegacyManifestBeforeProvisioning(@TempDir Path base)
            throws Exception {
        Path project = Files.createDirectory(base.resolve("project"));
        Path legacy = project.resolve("protos.toml");
        Path current = project.resolve("package.toml");

        ByteArrayOutputStream errors = new ByteArrayOutputStream();

        try (PrintStream err = new PrintStream(errors)) {
            assertFalse(ProtosCli.rejectLegacyPackageManifest(project, err));

            Files.writeString(legacy, "legacy");
            assertTrue(ProtosCli.rejectLegacyPackageManifest(project, err));

            Files.writeString(current, "current");
            assertTrue(ProtosCli.rejectLegacyPackageManifest(project, err));

            Files.delete(legacy);
            assertFalse(ProtosCli.rejectLegacyPackageManifest(project, err));

            Files.createDirectory(legacy);
            assertTrue(ProtosCli.rejectLegacyPackageManifest(project, err));
            Files.delete(legacy);

            try {
                Files.createSymbolicLink(legacy, Path.of("package.toml"));
                assertTrue(ProtosCli.rejectLegacyPackageManifest(project, err));
            } catch (UnsupportedOperationException | IOException
                    | SecurityException unavailable) {
                // Regular-entry cases were asserted independently.
            }
        }

        assertTrue(
                errors.toString(StandardCharsets.UTF_8).contains(
                        "protos.toml is forbidden; use package.toml"));
    }

    @Test
    void packageSubcommandRunsBundledProtosToolWithProcessArgsStdoutAndRestrictedFilesystem() {
        R result = run("package");

        assertEquals(0, result.c);
        assertEquals("Protos package tool bootstrap\npackage\n", result.o);
        assertTrue(result.e.isBlank(), result.e);
    }

    @Test
    void testSubcommandBootstrapsBundledToolBeforeCorpusExecution() {
        R result = run("test", "--jobs", "0");

        assertEquals(1, result.c);
        assertTrue(result.o.isBlank(), result.o);
        assertTrue(result.e.startsWith("Test tool error:"), result.e);
        assertFalse(result.e.contains("Internal error:"), result.e);
    }

    @Test
    void filesystemBindingIsAbsentWhenRestrictedAndPresentUnderExplicitGrant(@TempDir Path dir) {
        R absent = run("--restricted", "-e", "filesystem");
        assertEquals(1, absent.c);
        assertTrue(absent.e.startsWith("Error:"), absent.e);

        R granted = run("--allow-filesystem=" + dir, "-e", "print(filesystem === filesystem)");
        assertEquals(0, granted.c, granted.e);
        assertEquals("true\n", granted.o);
        // D280-P2: the unqualified grant is portable and says so once, on stderr only.
        assertTrue(granted.e.contains("--allow-filesystem now selects portable confinement"),
                granted.e);

        R portable = run("--allow-filesystem=" + dir, "--filesystem-mode=portable",
                "-e", "print(filesystem === filesystem)");
        assertEquals(0, portable.c, portable.e);
        assertEquals("true\n", portable.o);
        assertEquals("", portable.e);
        assertEquals(2, run("--filesystem-mode=portable", "-e", "null").c);
    }

    @Test
    void syntaxUsageAndMissingFile() throws Exception {
        assertNotEquals(0, run("-e", "(").c);
        assertEquals(2, run("-e").c);
        assertEquals(2, run("debug").c);
        assertEquals(2, run("--unknown").c);

        Path missingDebug = Files.createTempFile("protos-cli-debug-", ".protos");
        Files.deleteIfExists(missingDebug);
        R missingDebugResult = run("debug", missingDebug.toString());
        assertEquals(1, missingDebugResult.c);
        assertTrue(missingDebugResult.o.isBlank(), missingDebugResult.o);
        assertTrue(
                missingDebugResult.e.startsWith("protos debug: cannot read"),
                missingDebugResult.e);

        Path file = Files.createTempFile("protos-cli-", ".protos");
        Files.deleteIfExists(file);
        assertNotEquals(0, run(file.toString()).c);
    }

    @Test
    void formatFileAndStdinWriteOnlyCanonicalSourceToStdout() throws Exception {
        Path file = Files.createTempFile("protos-cli-format-", ".protos");
        try {
            byte[] original = "value:1".getBytes(StandardCharsets.UTF_8);
            Files.write(file, original);

            R fromFile = run("format", file.toString());
            assertEquals(0, fromFile.c, fromFile.e);
            assertEquals("value: 1\n", fromFile.o);
            assertEquals("", fromFile.e);
            assertArrayEquals(original, Files.readAllBytes(file));

            R fromStdin = runWithInput(original, "format");
            assertEquals(0, fromStdin.c, fromStdin.e);
            assertEquals("value: 1\n", fromStdin.o);
            assertEquals("", fromStdin.e);

            R canonical =
                    runWithInput("value: 1\n".getBytes(StandardCharsets.UTF_8), "format");
            assertEquals(0, canonical.c, canonical.e);
            assertEquals("value: 1\n", canonical.o);
            assertEquals("", canonical.e);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void i221RunsAScriptWithAnInterpreterLineAndNoExtension(@TempDir Path root)
            throws Exception {
        Path script = root.resolve("hello");
        Files.writeString(
                script,
                "#!/usr/bin/env protos\n"
                        + "Helper: import(\"./helper.protos\")\n"
                        + "print(Helper.value + process.args().at(0))\n",
                StandardCharsets.UTF_8);
        Files.writeString(
                root.resolve("helper.protos"),
                "#!/usr/bin/env protos\r\nvalue: \"hello \"\r\n",
                StandardCharsets.UTF_8);

        R result = run(script.toString(), "world");
        assertEquals(0, result.c, result.e);
        assertEquals("hello world\n", result.o);
        assertEquals("", result.e);
    }

    @Test
    void i221AcceptsAnInterpreterLineInEverySourceInput(@TempDir Path root)
            throws Exception {
        R eval = run("-e", "#!x\nprint(1)");
        assertEquals(0, eval.c, eval.e);
        assertEquals("1\n", eval.o);

        Path only = root.resolve("only");
        for (String source : List.of("#!", "#!/usr/bin/env protos\n")) {
            Files.writeString(only, source, StandardCharsets.UTF_8);
            R empty = run(only.toString());
            assertEquals(0, empty.c, empty.e);
            assertEquals("", empty.o);
        }

        R repl = runWithInput("#!x\n40 + 2\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(0, repl.c, repl.e);
        assertTrue(repl.o.contains("42"), repl.o);
        assertEquals("", repl.e);
    }

    @Test
    void i221FormatKeepsTheInterpreterLineFirstAndUnchanged() {
        String[][] cases = {
            {"#!/usr/bin/env  protos \nvalue:1", "#!/usr/bin/env  protos \nvalue: 1\n"},
            {"#!x\r\n\r\n\r\n//! Doc.\r\nvalue:1", "#!x\n\n//! Doc.\nvalue: 1\n"},
            {"#!x", "#!x\n"}
        };
        for (String[] sample : cases) {
            for (String input : List.of(sample[0], sample[1])) {
                R formatted =
                        runWithInput(input.getBytes(StandardCharsets.UTF_8), "format");
                assertEquals(0, formatted.c, formatted.e);
                assertEquals(sample[1], formatted.o);
                assertEquals("", formatted.e);
            }
        }
    }

    @Test
    void bug024FormatCliHandlesEndOfLineCommentsAfterBlankLines() {
        String expected = "a: 1\n\nb: 2 // note\nc: 3\n";

        R formatted =
                runWithInput(
                        "a:1\n\nb:2 // note\nc:3".getBytes(StandardCharsets.UTF_8),
                        "format");
        assertEquals(0, formatted.c, formatted.e);
        assertEquals(expected, formatted.o);
        assertEquals("", formatted.e);

        R canonical =
                runWithInput(formatted.o.getBytes(StandardCharsets.UTF_8), "format");
        assertEquals(0, canonical.c, canonical.e);
        assertEquals(expected, canonical.o);
        assertEquals("", canonical.e);
    }

    @Test
    void bug033FormatCliPreservesNamedArgumentsThroughStdinAndFile()
            throws Exception {
        String source = "value:f(third:3,first:1,second:2)";
        String expected =
                "value: f(third: 3, first: 1, second: 2)\n";

        byte[] original = source.getBytes(StandardCharsets.UTF_8);

        R formatted = runWithInput(original, "format");
        assertEquals(0, formatted.c, formatted.e);
        assertEquals(expected, formatted.o);
        assertEquals("", formatted.e);

        R repeated =
                runWithInput(
                        expected.getBytes(StandardCharsets.UTF_8),
                        "format");
        assertEquals(0, repeated.c, repeated.e);
        assertEquals(expected, repeated.o);

        Path file = Files.createTempFile(
                "protos-bug033-named-", ".protos");

        try {
            Files.write(file, original);

            R fromFile = run("format", file.toString());
            assertEquals(0, fromFile.c, fromFile.e);
            assertEquals(expected, fromFile.o);
            assertArrayEquals(original, Files.readAllBytes(file));
        } finally {
            Files.deleteIfExists(file);
        }

        String invalid = "f(a:1,a:2)";
        R failed =
                runWithInput(
                        invalid.getBytes(StandardCharsets.UTF_8),
                        "format");

        assertEquals(1, failed.c);
        assertEquals(invalid, failed.o);
    }

    @Test
    void bug033NamedArgumentFormattingPreservesRuntimeResult() {
        String source =
                "f: (first, second, third) => "
                        + "first * 100 + second * 10 + third\n"
                        + "print(f(third:3,first:1,second:2))";

        R before = run("-e", source);

        assertEquals(0, before.c, before.e);
        assertEquals("123\n", before.o);

        R formatted =
                runWithInput(
                        source.getBytes(StandardCharsets.UTF_8),
                        "format");

        assertEquals(0, formatted.c, formatted.e);
        assertTrue(formatted.o.contains("third: 3"));
        assertTrue(formatted.o.contains("first: 1"));
        assertTrue(formatted.o.contains("second: 2"));

        R after = run("-e", formatted.o);

        assertEquals(0, after.c, after.e);
        assertEquals(before.o, after.o);
    }

    @Test
    void formatSymlinkToRegularFileIsReadOnly() throws Exception {
        Path dir = Files.createTempDirectory("protos-cli-format-link-");
        Path target = dir.resolve("target.protos");
        Path link = dir.resolve("link.protos");
        try {
            Files.writeString(target, "value:1", StandardCharsets.UTF_8);
            try {
                Files.createSymbolicLink(link, target);
            } catch (UnsupportedOperationException | IOException | SecurityException e) {
                org.junit.jupiter.api.Assumptions.assumeTrue(false, "symlinks unavailable");
            }

            R result = run("format", link.toString());
            assertEquals(0, result.c, result.e);
            assertEquals("value: 1\n", result.o);
            assertEquals("", result.e);
            assertTrue(Files.isSymbolicLink(link));
            assertEquals("value:1", Files.readString(target, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(target);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    void formatInvalidSourceFailsClosedWithOriginalSourceOnStdout() throws Exception {
        String invalid = "foo(";
        Path file = Files.createTempFile("protos-cli-format-invalid-", ".protos");
        try {
            Files.writeString(file, invalid, StandardCharsets.UTF_8);

            R fromFile = run("format", file.toString());
            assertEquals(1, fromFile.c);
            assertEquals(invalid, fromFile.o);
            assertTrue(fromFile.e.startsWith("protos format:"), fromFile.e);
            assertFalse(fromFile.e.contains("Internal error:"), fromFile.e);
            assertEquals(invalid, Files.readString(file, StandardCharsets.UTF_8));

            R fromStdin = runWithInput(invalid.getBytes(StandardCharsets.UTF_8), "format");
            assertEquals(1, fromStdin.c);
            assertEquals(invalid, fromStdin.o);
            assertTrue(fromStdin.e.startsWith("protos format:"), fromStdin.e);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void formatInputAndUsageFailuresKeepStdoutEmpty() throws Exception {
        R tooMany = run("format", "a.protos", "b.protos");
        assertEquals(2, tooMany.c);
        assertEquals("", tooMany.o);
        assertTrue(tooMany.e.startsWith("protos: format"), tooMany.e);

        Path dir = Files.createTempDirectory("protos-cli-format-input-");
        Path missing = dir.resolve("missing.protos");
        Path malformed = dir.resolve("malformed.protos");
        byte[] malformedBytes = {'v', ':', ' ', (byte) 0xC3, (byte) 0x28, '\n'};
        try {
            Files.write(malformed, malformedBytes);

            for (R failure :
                    new R[] {
                        run("format", missing.toString()),
                        run("format", dir.toString()),
                        run("format", malformed.toString()),
                        runWithInput(malformedBytes, "format")
                    }) {
                assertEquals(1, failure.c, failure.e);
                assertEquals("", failure.o);
                assertTrue(failure.e.startsWith("protos format: cannot read"), failure.e);
            }
            assertArrayEquals(malformedBytes, Files.readAllBytes(malformed));
        } finally {
            Files.deleteIfExists(malformed);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    void restrictedEvalAndDirectFileApplicationsReceiveNoNetwork() throws Exception {
        R eval = run("--restricted", "-e", "network");
        assertEquals(1, eval.c);
        assertTrue(eval.e.startsWith("Error:"), eval.e);

        Path file = Files.createTempFile("protos-cli-network-", ".protos");
        try {
            Files.writeString(file, "network");
            R direct = run("--restricted", file.toString());
            assertEquals(1, direct.c);
            assertTrue(direct.e.startsWith("Error:"), direct.e);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /**
     * Independently verifies the shared hosting seam used by the public Network option,
     * including capability provenance from the session's own Prelude and RuntimeHost.
     */
    @Test
    void internalSessionSeamCarriesExplicitHostNetworkGrant() throws Exception {
        Path core = Path.of("protos", "lib", "core");
        Method createSession =
                ProtosCli.class.getDeclaredMethod(
                        "createSession",
                        Path.class,
                        ProtosModuleResolver.class,
                        List.class,
                        InputStream.class,
                        PrintStream.class,
                        PrintStream.class,
                        NetworkGrant.class);
        createSession.setAccessible(true);
        PrintStream discard = new PrintStream(OutputStream.nullOutputStream());
        Object session =
                createSession.invoke(
                        new ProtosCli(),
                        core,
                        new ProtosStandardLibraryModuleResolver(core.getParent()),
                        List.of(),
                        InputStream.nullInputStream(),
                        discard,
                        discard,
                        NetworkGrant.HOST_NETWORK);
        try {
            Method execute = session.getClass().getDeclaredMethod("execute", Source.class);
            execute.setAccessible(true);
            ProtosExecutionOutcome outcome =
                    (ProtosExecutionOutcome)
                            execute.invoke(
                                    session,
                                    Source.newBuilder(
                                                    ProtosLanguage.ID,
                                                    "[network, Network]",
                                                    "network-grant")
                                            .build());

            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            ProtosArrayValue result = assertInstanceOf(ProtosArrayValue.class, outcome.value());
            ProtosNetworkCapabilityValue network =
                    assertInstanceOf(
                            ProtosNetworkCapabilityValue.class, result.indexedAt(0));
            assertSame(result.indexedAt(1), network.representedDelegationParent(null));

            Method runtimeHostAccessor = session.getClass().getDeclaredMethod("runtimeHost");
            runtimeHostAccessor.setAccessible(true);
            Method networkProvisioned =
                    ProtosPolyglotRuntimeHost.class.getDeclaredMethod(
                            "networkProvisionedForTesting");
            networkProvisioned.setAccessible(true);
            assertEquals(
                    Boolean.TRUE,
                    networkProvisioned.invoke(runtimeHostAccessor.invoke(session)));
        } finally {
            Method terminate = session.getClass().getDeclaredMethod("terminate");
            terminate.setAccessible(true);
            terminate.invoke(session);
        }
    }

    @Test
    void sessionTerminationDrainsCancelledSuspendedRootTaskBeforeAwaitingProcess()
            throws Exception {
        Path core = Path.of("protos", "lib", "core");
        Method createSession =
                ProtosCli.class.getDeclaredMethod(
                        "createSession",
                        Path.class,
                        ProtosModuleResolver.class,
                        List.class,
                        InputStream.class,
                        PrintStream.class,
                        PrintStream.class,
                        NetworkGrant.class);
        createSession.setAccessible(true);

        PrintStream discard = new PrintStream(OutputStream.nullOutputStream());
        Object session =
                createSession.invoke(
                        new ProtosCli(),
                        core,
                        new ProtosStandardLibraryModuleResolver(core.getParent()),
                        List.of(),
                        InputStream.nullInputStream(),
                        discard,
                        discard,
                        NetworkGrant.NONE);

        Method activationAccessor = session.getClass().getDeclaredMethod("activation");
        activationAccessor.setAccessible(true);
        ProtosActivation activation =
                (ProtosActivation) activationAccessor.invoke(session);

        Method processAccessor = session.getClass().getDeclaredMethod("process");
        processAccessor.setAccessible(true);
        ProtosProcessRuntime process =
                (ProtosProcessRuntime) processAccessor.invoke(session);

        ProtosTask.WaitDependency pending = new ProtosTask.WaitDependency() {};
        ProtosTask suspended =
                activation.executionDomain()
                        .createTask(
                                null,
                                task -> {
                                    if (task.cancellationRequested()) {
                                        if (!task.observeCancellation()) {
                                            throw new IllegalStateException(
                                                    "pending cancellation was not observable");
                                        }
                                        return;
                                    }
                                    task.suspend(pending);
                                });
        activation.executionDomain().dispatchUntilIdle();
        assertEquals(ProtosTask.State.SUSPENDED, suspended.state());

        Method terminate = session.getClass().getDeclaredMethod("terminate");
        terminate.setAccessible(true);

        ExecutorService executor =
                Executors.newSingleThreadExecutor(
                        command -> {
                            Thread thread =
                                    new Thread(
                                            command,
                                            "protos-cli-session-termination-regression");
                            thread.setDaemon(true);
                            return thread;
                        });

        boolean externalDrainWasRequired = false;
        Future<?> termination =
                executor.submit(
                        () -> {
                            try {
                                terminate.invoke(session);
                            } catch (ReflectiveOperationException failure) {
                                Throwable cause =
                                        failure instanceof java.lang.reflect.InvocationTargetException invocation
                                                ? invocation.getCause()
                                                : failure;
                                if (cause instanceof RuntimeException runtime) {
                                    throw runtime;
                                }
                                if (cause instanceof Error error) {
                                    throw error;
                                }
                                throw new RuntimeException(cause);
                            }
                        });

        try {
            try {
                termination.get(2, TimeUnit.SECONDS);
            } catch (TimeoutException timeout) {
                externalDrainWasRequired = true;

                // Test-only recovery so a regression fails rather than hanging Surefire.
                activation.executionDomain().dispatchUntilIdle();
                termination.get(5, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertFalse(
                externalDrainWasRequired,
                "Session.terminate must drain cancellation work before awaiting Process termination");
        assertEquals(ProtosTask.State.CANCELLED, suspended.state());
        assertEquals(
                ProtosProcessRuntime.LifecycleState.TERMINATED,
                process.lifecycleState());
    }

    private static R runOn(ProtosCli cli, String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code =
                cli.run(
                        args,
                        new ByteArrayInputStream(new byte[0]),
                        new PrintStream(out),
                        new PrintStream(err));
        return new R(
                code,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void allowLibraryRecordsExactRepeatableAliasTargets() {
        ProtosCli cli = new ProtosCli();
        assertEquals(java.util.Map.of(), cli.allowedLibraries());

        R one = runOn(cli, "--allow-library", "sqlite3=libsqlite3.so.0", "-e", "1");
        assertEquals(0, one.c, one.e);
        assertEquals(java.util.Map.of("sqlite3", "libsqlite3.so.0"), cli.allowedLibraries());

        R several =
                runOn(cli,
                        "--allow-library", "sqlite3=libsqlite3.so.0",
                        "--allow-library", "zlib=/usr/lib/x86_64-linux-gnu/libz.so.1",
                        "--allow-library", "SQLite3=libsqlite3.so.0",
                        "-e", "1");
        assertEquals(0, several.c, several.e);
        assertEquals(
                java.util.Map.of(
                        "sqlite3", "libsqlite3.so.0",
                        "zlib", "/usr/lib/x86_64-linux-gnu/libz.so.1",
                        "SQLite3", "libsqlite3.so.0"),
                cli.allowedLibraries());

        // The authorization never outlives its invocation on the same CLI object.
        R plain = runOn(cli, "-e", "1");
        assertEquals(0, plain.c, plain.e);
        assertEquals(java.util.Map.of(), cli.allowedLibraries());

        // Any order with --inspect.
        R inspected =
                runOn(cli,
                        "--allow-library", "first=/opt/lib/libfirst.so",
                        "--inspect",
                        "-e", "import(\"std:inspect\")");
        assertEquals(0, inspected.c, inspected.e);
        assertEquals(java.util.Map.of("first", "/opt/lib/libfirst.so"), cli.allowedLibraries());

        // A library authorization implies no Filesystem or Network binding.
        for (String binding : List.of("filesystem", "network")) {
            R denied = runOn(cli, "--restricted", "--allow-library", "first=libfirst.so",
                    "-e", binding);
            assertEquals(1, denied.c, binding);
            assertTrue(denied.e.startsWith("Error:"), denied.e);
        }
    }

    /**
     * I170: on the JVM, --allow-library alone carries the host configuration but discovers no
     * provider; the generic provider is integrated only into the Native Image executable.
     */
    @Test
    void allowLibraryAloneGrantsNoImplicitJvmProvider() {
        ProtosCli cli = new ProtosCli();
        R result =
                runOn(cli,
                        "--allow-library", "sqlite3=libsqlite3.so.0",
                        "-e", "Error.handle(() => import(\"ffi:sqlite3\"),"
                                + " (error) => { print(\"no-route\") })");
        assertEquals(0, result.c, result.e);
        assertEquals("no-route\n", result.o);
        assertEquals(java.util.Map.of("sqlite3", "libsqlite3.so.0"), cli.allowedLibraries());
        assertTrue(cli.foreignProviderConfiguration().providerPaths().isEmpty());
    }

    @Test
    void allowLibraryCombinesWithProviderPathsInEitherOrder(@TempDir Path providers)
            throws Exception {
        Path provider = Files.createDirectories(providers.resolve("empty-provider"));
        ProtosCli cli = new ProtosCli();
        for (String[] args :
                List.of(
                        new String[] {"--foreign-provider-path", provider.toString(),
                                "--allow-library", "sqlite3=libsqlite3.so.0", "-e", "1"},
                        new String[] {"--allow-library", "sqlite3=libsqlite3.so.0",
                                "--foreign-provider-path", provider.toString(), "-e", "1"})) {
            runOn(cli, args);
            // Parsing accepted both orders and recorded the grant before host opening.
            assertEquals(java.util.Map.of("sqlite3", "libsqlite3.so.0"), cli.allowedLibraries());
        }
    }

    @Test
    void malformedAllowLibraryAssignmentsAreUsageErrors() {
        for (List<String> args :
                List.of(
                        List.of("--allow-library"),
                        List.of("--allow-library", "sqlite3"),
                        List.of("--allow-library", "=libsqlite3.so.0"),
                        List.of("--allow-library", "sqlite3="),
                        List.of("--allow-library", "lib.sqlite3=libsqlite3.so.0"),
                        List.of("--allow-library", "a/b=libsqlite3.so.0"),
                        List.of("--allow-library", "9lib=libsqlite3.so.0"),
                        List.of("--allow-library", "x".repeat(129) + "=libx.so"),
                        List.of("--allow-library", "sqlite3=lib/libsqlite3.so.0"),
                        List.of("--allow-library", "sqlite3=./libsqlite3.so.0"),
                        List.of("--allow-library", "sqlite3=libsqlite3.so.0",
                                "--allow-library", "sqlite3=libsqlite3.so.0"),
                        List.of("--allow-library", "sqlite3=libsqlite3.so.0",
                                "--allow-library", "sqlite3=/usr/lib/libsqlite3.so.0"))) {
            List<String> full = new java.util.ArrayList<>(args);
            full.add("-e");
            full.add("1");
            R result = run(full.toArray(String[]::new));
            assertEquals(2, result.c, () -> args + ": " + result.e);
            assertTrue(result.e.contains("--allow-library"), result.e);
            assertEquals("", result.o);
        }
    }

    @Test
    void allowLibraryAfterTheEntryIsAnOrdinaryApplicationArgument(@TempDir Path dir)
            throws Exception {
        Path source = dir.resolve("args.protos");
        Files.writeString(source, "print(process.args())\n");
        ProtosCli cli = new ProtosCli();
        R file = runOn(cli, source.toString(), "--allow-library", "a=b");
        assertEquals(0, file.c, file.e);
        assertTrue(file.o.contains("--allow-library"), file.o);
        assertTrue(file.o.contains("a=b"), file.o);
        assertEquals(java.util.Map.of(), cli.allowedLibraries());

        R eval = runOn(cli, "-e", "print(process.args())", "--allow-library", "a/b");
        assertEquals(0, eval.c, eval.e);
        assertTrue(eval.o.contains("a/b"), eval.o);
        assertEquals(java.util.Map.of(), cli.allowedLibraries());
    }

    @Test
    void allowLibraryIsNotAvailableToBundledToolsOrHelp() {
        for (List<String> args :
                List.of(
                        List.of("lint", "--allow-library", "a=liba.so"),
                        List.of("format", "--allow-library", "a=liba.so"),
                        List.of("test", "--allow-library", "a=liba.so"),
                        List.of("package", "--allow-library", "a=liba.so"),
                        List.of("--allow-library", "a=liba.so", "format"),
                        List.of("--allow-library", "a=liba.so", "lint"),
                        List.of("--allow-library", "a=liba.so", "language-server"),
                        List.of("--allow-library", "a=liba.so", "--help"),
                        List.of("--allow-library", "a=liba.so", "--version"))) {
            R result = run(args.toArray(String[]::new));
            assertEquals(2, result.c, () -> args + ": " + result.e);
            assertEquals("", result.o, args::toString);
        }
        R help = run("--help");
        assertEquals(0, help.c);
        assertTrue(help.o.contains("--allow-library <alias>=<target>"), help.o);
        assertTrue(help.o.contains("No library is authorized by default"), help.o);
        assertTrue(help.o.contains("not a sandbox"), help.o);
        assertTrue(help.o.contains("--foreign-provider-path"), help.o);
    }

    @Test
    void testToolNetworkAndResolverOptionsReachOnlyTheTestToolParser() {
        // Before the subcommand they remain forbidden application permissions (usage, exit 2).
        for (List<String> args :
                List.of(
                        List.of("--allow-network", "test", "--project", "."),
                        List.of("--allow-resolver", "test", "--project", "."),
                        List.of("format", "--allow-network"),
                        List.of("lint", "--allow-resolver"),
                        List.of("package", "--allow-network"),
                        List.of("language-server", "--allow-resolver"))) {
            R result = run(args.toArray(String[]::new));
            assertEquals(2, result.c, () -> args + ": " + result.e);
            assertTrue(result.e.contains("not available to bundled Tools"), result.e);
        }
        // After the test subcommand, the Test Tool option parser owns them: outside project mode,
        // duplicated or attached they are Tool option errors (exit 1), never usage failures and
        // never repository execution.
        for (List<String> args :
                List.of(
                        List.of("test", "--allow-network"),
                        List.of("test", "--allow-resolver"),
                        List.of("test", "--allow-network=yes"),
                        List.of("test", "--allow-resolver="),
                        List.of("test", "--project", ".", "--allow-network", "--allow-network"))) {
            R result = run(args.toArray(String[]::new));
            assertEquals(1, result.c, () -> args + ": " + result.e);
            assertFalse(result.e.contains("not available to bundled Tools"), result.e);
            assertFalse(result.o.contains("Protos test tool bootstrap"), result.o);
        }
        R help = run("--help");
        assertTrue(
                help.o.contains(
                        "protos test --project <dir> [--group <name>] [--allow-timing]"
                                + " [--allow-network] [--allow-resolver] [--fixtures <dir>]"),
                help.o);
        assertTrue(help.o.contains("environment.network and environment.resolver"), help.o);
    }

    private record R(int c, String o, String e) {}
}
