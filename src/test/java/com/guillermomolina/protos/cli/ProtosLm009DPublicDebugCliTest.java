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

import com.guillermomolina.protos.execution.ProtosExternalForeignProviderTest;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class ProtosLm009DPublicDebugCliTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern READINESS =
            Pattern.compile(
                    "^PROTOS_DEBUG_READY "
                            + "\\{\\\"version\\\":1,"
                            + "\\\"protocol\\\":\\\"dap\\\","
                            + "\\\"transport\\\":\\\"tcp\\\","
                            + "\\\"host\\\":\\\"([^\\\"]+)\\\","
                            + "\\\"port\\\":([0-9]+)\\}$");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicDebugCommandPublishesReadinessAndRoutesGuestStreamsThroughRealDap(boolean allowResolver)
            throws Exception {
        Path root = Files.createTempDirectory("protos-lm009-d2-");
        Path source = root.resolve("main.protos");
        Path helper = root.resolve("helper.protos");
        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);

        Files.writeString(
                helper,
                "value: \"application-out\"\n",
                StandardCharsets.UTF_8);
        Files.writeString(
                source,
                "if(context.hasSlot(\"resolver\") != " + allowResolver + ") { Error().signal() }\n"
                        + "if(context.hasSlot(\"network\")) { Error().signal() }\n"
                        + (allowResolver ? "resolver.close().value()\n" : "")
                        + "Helper: import(\"./helper.protos\")\n"
                        + "errorWriter: TextWriter(process.stderr(), process.stderrEncoding())\n"
                        + "print(Helper.value)\n"
                        + "errorWriter.writeLine(process.args().at(1)).value()",
                StandardCharsets.UTF_8);

        Thread cliThread =
                Thread.ofPlatform()
                        .name("protos-lm009-d2-cli")
                        .start(
                                () ->
                                        exitCode.set(
                                                new ProtosCli()
                                                        .run(
                                                                allowResolver
                                                                        ? new String[] {
                                                                            "debug", "--allow-resolver",
                                                                            source.toString(),
                                                                            "application-out", "application-err"
                                                                        }
                                                                        : new String[] {
                                                                            "debug", "--restricted",
                                                                            source.toString(),
                                                                            "application-out", "application-err"
                                                                        },
                                                                InputStream.nullInputStream(),
                                                                new PrintStream(
                                                                        controlOut,
                                                                        true,
                                                                        StandardCharsets.UTF_8),
                                                                new PrintStream(
                                                                        diagnostics,
                                                                        true,
                                                                        StandardCharsets.UTF_8))));

        DapClient client = null;
        try {
            String readiness = awaitReadinessLine(controlOut);
            Matcher match = READINESS.matcher(readiness);
            assertTrue(match.matches(), () -> "Unexpected readiness: " + readiness);

            String host = match.group(1);
            int port = Integer.parseInt(match.group(2));
            assertTrue(InetAddress.getByName(host).isLoopbackAddress());
            assertTrue(port > 0 && port <= 65535);

            client = DapClient.connect(host, port, TIMEOUT);

            int initialize =
                    client.request(
                            "initialize",
                            "{\"adapterID\":\"protos\","
                                    + "\"clientID\":\"protos-lm009-d2\","
                                    + "\"clientName\":\"Protos LM009-D2\","
                                    + "\"linesStartAt1\":true,"
                                    + "\"columnsStartAt1\":true,"
                                    + "\"pathFormat\":\"path\"}");
            assertSuccessfulResponse(
                    client.awaitResponse(initialize, TIMEOUT),
                    initialize,
                    "initialize");
            client.awaitEvent("initialized", TIMEOUT);

            int launch = client.request("launch", "{}");
            assertSuccessfulResponse(
                    client.awaitResponse(launch, TIMEOUT),
                    launch,
                    "launch");

            int configurationDone = client.request("configurationDone", "{}");
            assertSuccessfulResponse(
                    client.awaitResponse(configurationDone, TIMEOUT),
                    configurationDone,
                    "configurationDone");

            String stdoutEvent =
                    client.awaitOutputContaining(
                            "stdout", "application-out", TIMEOUT);
            assertTrue(stdoutEvent.contains("application-out"), stdoutEvent);

            String stderrEvent =
                    client.awaitOutputContaining(
                            "stderr", "application-err", TIMEOUT);
            assertTrue(stderrEvent.contains("application-err"), stderrEvent);

            String terminated = client.awaitEvent("terminated", TIMEOUT);
            assertTrue(
                    terminated.contains("\"event\":\"terminated\""),
                    () -> "Expected DAP terminated event: " + terminated);

            client.close();
            client = null;

            cliThread.join(TIMEOUT.toMillis());
            assertFalse(
                    cliThread.isAlive(),
                    "public protos debug invocation must complete after DAP transport teardown");
            assertEquals(0, exitCode.get(),
                    () -> "Public debug CLI exited nonzero; diagnostics:\n"
                            + diagnostics.toString(StandardCharsets.UTF_8));

            String controlText = controlOut.toString(StandardCharsets.UTF_8);
            assertEquals(readiness + System.lineSeparator(), controlText);
            assertFalse(controlText.contains("application-out"), controlText);
            assertFalse(controlText.contains("application-err"), controlText);

            String diagnosticText = diagnostics.toString(StandardCharsets.UTF_8);
            assertFalse(
                    diagnosticText.contains(
                            "[Graal DAP] Starting server and listening on"),
                    "raw Graal readiness must not escape the version-bounded adapter");
            assertFalse(diagnosticText.contains("application-out"), diagnosticText);
            assertFalse(diagnosticText.contains("application-err"), diagnosticText);
        } finally {
            if (client != null) {
                client.close();
            }
            if (cliThread.isAlive()) {
                cliThread.interrupt();
                cliThread.join(TIMEOUT.toMillis());
            }
            Files.deleteIfExists(helper);
            Files.deleteIfExists(source);
            Files.deleteIfExists(root);
        }
    }

    /** I155: debug startup under a Filesystem grant keeps the exact readiness protocol. */
    @Test
    void grantedDebugStartupKeepsReadinessProtocolAndUsesTheGrant() throws Exception {
        Path root = Files.createTempDirectory("protos-i155-debug-");
        Path data = Files.createDirectories(root.resolve("data"));
        Path source = root.resolve("main.protos");
        Files.writeString(
                source,
                "Files: import(\"std:io/files\")\n"
                        + "path: Path.relative().child(\"debug.txt\")\n"
                        + "Files.writeAllText(filesystem, path, \"debug-granted\", Encoding.UTF8).value()\n"
                        + "print(Files.readAllText(filesystem, path, Encoding.UTF8).value())\n"
                        + "process.setExitCode(7)\n",
                StandardCharsets.UTF_8);
        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
        Thread cliThread =
                startDebug(
                        controlOut,
                        diagnostics,
                        exitCode,
                        "debug",
                        "--allow-filesystem=" + data,
                        source.toString());
        DapClient client = null;
        try {
            String readiness = awaitReadinessLine(controlOut);
            Matcher match = READINESS.matcher(readiness);
            assertTrue(match.matches(), () -> "Unexpected readiness: " + readiness);
            client = DapClient.connect(match.group(1), Integer.parseInt(match.group(2)), TIMEOUT);
            driveToTermination(client);
            String stdoutEvent = client.awaitOutputContaining("stdout", "debug-granted", TIMEOUT);
            assertTrue(stdoutEvent.contains("debug-granted"), stdoutEvent);
            client.awaitEvent("terminated", TIMEOUT);
            client.close();
            client = null;
            cliThread.join(TIMEOUT.toMillis());
            assertFalse(cliThread.isAlive());
            // I223: a debugged program selects its own status.
            assertEquals(7, exitCode.get(), () -> diagnostics.toString(StandardCharsets.UTF_8));
            assertEquals(
                    readiness + System.lineSeparator(),
                    controlOut.toString(StandardCharsets.UTF_8));
            assertEquals("debug-granted", Files.readString(data.resolve("debug.txt")));
            // D280-P2: the unqualified grant's migration notice is a diagnostic, never framing.
            String diagnosticText = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(
                    diagnosticText.contains("--allow-filesystem now selects portable confinement"),
                    diagnosticText);
            assertFalse(controlOut.toString(StandardCharsets.UTF_8).contains("portable"));
        } finally {
            if (client != null) {
                client.close();
            }
            if (cliThread.isAlive()) {
                cliThread.interrupt();
                cliThread.join(TIMEOUT.toMillis());
            }
            Files.deleteIfExists(data.resolve("debug.txt"));
            Files.deleteIfExists(data);
            Files.deleteIfExists(source);
            Files.deleteIfExists(root);
        }
    }

    /** I155: an invalid grant root fails before readiness, so no false-ready record exists. */
    @Test
    void invalidFilesystemGrantRootNeverPublishesReadiness() throws Exception {
        Path root = Files.createTempDirectory("protos-i155-debug-invalid-");
        Path source = root.resolve("main.protos");
        Files.writeString(source, "print(\"ran\")\n", StandardCharsets.UTF_8);
        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
        try {
            Thread cliThread =
                    startDebug(
                            controlOut,
                            diagnostics,
                            exitCode,
                            "debug",
                            "--allow-resolver",
                            "--allow-filesystem=" + root.resolve("missing"),
                            source.toString());
            cliThread.join(TIMEOUT.toMillis());
            assertFalse(cliThread.isAlive());
            assertEquals(1, exitCode.get());
            assertEquals("", controlOut.toString(StandardCharsets.UTF_8));
            String diagnosticText = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(
                    diagnosticText.contains("cannot authorize Filesystem root"), diagnosticText);
            assertFalse(diagnosticText.contains("Internal error"), diagnosticText);
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(root);
        }
    }

    private static final String ASSURE = "--assure-filesystem-ordinary-access-profile";
    private static final String REINFORCED = "--filesystem-mode=reinforced";

    /** Publishes a new target, replaces it with the exact expected Bytes and prints the result. */
    private static final String PUBLISH_DEBUG_MAIN =
            """
            Files: import("std:io/files")
            path: Path.relative().child("published")
            old: Encoding.UTF8.encode("old")
            created: Files.publishBytes(filesystem, path, entropy, null, old, 3)
            created.completion.value()
            replaced: Files.publishBytes(filesystem, path, entropy, old, Encoding.UTF8.encode("new"), 3)
            replaced.completion.value()
            print("published-" + Encoding.UTF8.decode(Files.readBoundedBytes(filesystem, path, 3).value()))
            """;

    /**
     * D296-C1: an explicitly assured reinforced grant with explicit Entropy keeps the exact
     * readiness protocol, and the debugged application publishes through it.
     */
    @Test
    void assuredFilesystemDebugPublishesAndKeepsReadinessProtocol(@TempDir Path work)
            throws Exception {
        Path data = Files.createDirectories(work.resolve("data"));
        if (Files.getFileStore(data).supportsFileAttributeView("unix")) {
            Files.setAttribute(data, "unix:mode", 0700);
        }
        ByteArrayOutputStream probeOut = new ByteArrayOutputStream();
        ByteArrayOutputStream probeErr = new ByteArrayOutputStream();
        int probe =
                new ProtosCli()
                        .run(
                                new String[] {REINFORCED, "--allow-filesystem=" + data, "-e", "null"},
                                InputStream.nullInputStream(),
                                new PrintStream(probeOut),
                                new PrintStream(probeErr));
        if (probe != 0) {
            String refusal = probeErr.toString(StandardCharsets.UTF_8);
            assertEquals(1, probe, refusal);
            assertTrue(refusal.contains("cannot authorize Filesystem root"), refusal);
        }
        assertEquals("", probeOut.toString(StandardCharsets.UTF_8));
        assertFalse(
                probeErr.toString(StandardCharsets.UTF_8).contains("Internal error"));
        try (var entries = Files.list(data)) {
            assertEquals(0, entries.count());
        }
        assumeTrue(probe == 0, "ADMISSION: host cannot provide the reinforced primitives");
        Path source = Files.writeString(work.resolve("main.protos"), PUBLISH_DEBUG_MAIN);

        DebugRun run =
                debugToTermination(
                        List.of(
                                "--allow-entropy",
                                ASSURE,
                                "debug",
                                REINFORCED,
                                "--allow-filesystem=" + data,
                                source.toString(),
                                ASSURE),
                        List.of("published-new"));

        assertEquals(0, run.exitCode(), run.diagnostics());
        assertFalse(run.diagnostics().contains("PROTOS_DEBUG_READY"), run.diagnostics());
        assertFalse(run.diagnostics().contains("published-new"), run.diagnostics());
        assertEquals("new", Files.readString(data.resolve("published")));
        try (var entries = Files.list(data)) {
            assertEquals(
                    List.of("published"),
                    entries.map(path -> path.getFileName().toString()).toList());
        }
    }

    /**
     * D296-C1: an invalid assurance combination is a usage failure and a refused provisioning is
     * an application failure; neither publishes readiness or runs the guest.
     */
    @Test
    void invalidOrUnprovisionedAssuranceNeverPublishesReadiness(@TempDir Path work)
            throws Exception {
        Path data = Files.createDirectories(work.resolve("data"));
        Path source = Files.writeString(work.resolve("main.protos"), "print(\"ran\")\n");
        List<List<String>> usage =
                List.of(
                        List.of("debug", ASSURE, "--allow-filesystem=" + data, source.toString()),
                        List.of(ASSURE, "debug", REINFORCED, source.toString()),
                        List.of("debug", ASSURE + "=true", REINFORCED,
                                "--allow-filesystem=" + data, source.toString()),
                        List.of(ASSURE, "debug", ASSURE, REINFORCED,
                                "--allow-filesystem=" + data, source.toString()));
        for (List<String> arguments : usage) {
            assertNoReadiness(arguments, 2, ASSURE);
        }
        assertNoReadiness(
                List.of("--allow-entropy", "debug", REINFORCED, ASSURE,
                        "--allow-filesystem=" + work.resolve("missing"), source.toString()),
                1,
                "cannot authorize Filesystem root");
        assertFalse(Files.exists(work.resolve("missing")));
        try (var entries = Files.list(data)) {
            assertEquals(0, entries.count());
        }
    }

    private static void assertNoReadiness(List<String> arguments, int status, String diagnostic)
            throws InterruptedException {
        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
        Thread cliThread =
                startDebug(controlOut, diagnostics, exitCode, arguments.toArray(String[]::new));
        cliThread.join(TIMEOUT.toMillis());
        assertFalse(cliThread.isAlive(), arguments::toString);
        String diagnosticText = diagnostics.toString(StandardCharsets.UTF_8);
        assertEquals(status, exitCode.get(), () -> arguments + ": " + diagnosticText);
        assertEquals("", controlOut.toString(StandardCharsets.UTF_8), arguments::toString);
        assertTrue(diagnosticText.contains(diagnostic), diagnosticText);
        assertFalse(diagnosticText.contains("Internal error"), diagnosticText);
        assertFalse(diagnosticText.contains("PROTOS_DEBUG_READY"), diagnosticText);
    }

    /**
     * I169: a program that calls one authorized C function through protos-ffm. It prints its
     * first application argument so that argument isolation after {@code <file>} is observable.
     */
    private static final String FFI_DEBUG_MAIN =
            "ffi: import(\"ffi:first\")\n"
                    + "identity: ffi.bind(\"ffi_test_i32_identity\","
                    + " ffi.param(ffi.signature(ffi.i32), ffi.i32))\n"
                    + "if(!(identity(5) == 5)) { Error().signal() }\n"
                    + "print(\"ffi-debug-5\")\n"
                    + "print(process.args().at(0))\n"
                    + "print(process.args().size())\n";

    @Test
    void i169DebugReachesTheSelectedFfmHostInBothOptionPositions(@TempDir Path work)
            throws Exception {
        Path library = ProtosExternalForeignProviderTest.ffiTestLibrary(work);
        assumeTrue(library != null, "FFM fixture requires Linux x86-64 and a C compiler");
        Path provider = ProtosExternalForeignProviderTest.distributableFfmProviderJar(work);
        Path source = Files.writeString(work.resolve("ffi.protos"), FFI_DEBUG_MAIN);
        String grant = "first=" + library;
        for (List<String> arguments :
                List.of(
                        List.of("debug", "--foreign-provider-path", provider.toString(),
                                "--allow-library", grant, source.toString(),
                                "--allow-library", "x=y"),
                        List.of("--foreign-provider-path", provider.toString(),
                                "--allow-library", grant, "debug", source.toString(),
                                "--allow-library", "x=y"))) {
            // Only the two spellings after <file> reach process.args().
            DebugRun run =
                    debugToTermination(arguments, List.of("ffi-debug-5", "--allow-library", "2"));
            assertEquals(0, run.exitCode(), () -> arguments + ": " + run.diagnostics());
        }
    }

    @Test
    void i169DebugWithoutAuthorizationOrProviderFailsTheGuestImportOnly(@TempDir Path work)
            throws Exception {
        Path library = ProtosExternalForeignProviderTest.ffiTestLibrary(work);
        assumeTrue(library != null, "FFM fixture requires Linux x86-64 and a C compiler");
        Path provider = ProtosExternalForeignProviderTest.distributableFfmProviderJar(work);
        Path source = Files.writeString(work.resolve("ffi.protos"), FFI_DEBUG_MAIN);
        for (List<String> arguments :
                List.of(
                        // The alias the program imports is not authorized.
                        List.of("debug", "--foreign-provider-path", provider.toString(),
                                "--allow-library", "other=" + library, source.toString(), "a"),
                        // The library is authorized but no provider is loaded.
                        List.of("debug", "--allow-library", "first=" + library,
                                source.toString(), "a"))) {
            // The host itself is valid, so readiness is published and the DAP protocol holds;
            // only the guest import fails.
            DebugRun run = debugToTermination(arguments, List.of());
            assertEquals(1, run.exitCode(), () -> arguments + ": " + run.diagnostics());
        }
    }

    @Test
    void i169InvalidProviderConfigurationNeverPublishesReadiness(@TempDir Path work)
            throws Exception {
        Path source = Files.writeString(work.resolve("main.protos"), "print(\"ran\")\n");
        Path empty = Files.createDirectories(work.resolve("no-plugins"));
        for (List<String> arguments :
                List.of(
                        List.of("debug", "--foreign-provider-path", empty.toString(),
                                source.toString()),
                        List.of("--foreign-provider-path", empty.toString(), "debug",
                                source.toString()),
                        List.of("debug", "--foreign-provider-path",
                                work.resolve("absent.jar").toString(), source.toString()),
                        List.of("debug", "--allow-library", "first=lib/relative.so",
                                source.toString()),
                        List.of("--allow-library", "a=liba.so", "debug",
                                "--allow-library", "a=libb.so", source.toString()))) {
            ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
            ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
            AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
            Thread cliThread =
                    startDebug(controlOut, diagnostics, exitCode, arguments.toArray(String[]::new));
            cliThread.join(TIMEOUT.toMillis());
            assertFalse(cliThread.isAlive(), arguments::toString);
            // Usage errors exit 2; a plugin-less provider path fails host construction (exit 1).
            assertTrue(exitCode.get() == 1 || exitCode.get() == 2, arguments::toString);
            assertEquals("", controlOut.toString(StandardCharsets.UTF_8), arguments::toString);
            assertFalse(
                    diagnostics.toString(StandardCharsets.UTF_8).contains("PROTOS_DEBUG_READY"),
                    arguments::toString);
        }
    }

    /** I219 / D307-C: debug applies the same default, and {@code --restricted} suppresses it. */
    @Test
    void debugReceivesTheDefaultGrantsUnlessRestricted(@TempDir Path work) throws Exception {
        Path source = Files.writeString(work.resolve("defaults.protos"), """
                initial: context
                all: initial.hasSlot("filesystem") && initial.hasSlot("network") &&
                    initial.hasSlot("resolver") && initial.hasSlot("entropy") &&
                    initial.hasSlot("clock") && initial.hasSlot("timing") &&
                    initial.hasSlot("execution") && initial.hasSlot("hostPaths")
                any: initial.hasSlot("filesystem") || initial.hasSlot("network") ||
                    initial.hasSlot("resolver") || initial.hasSlot("entropy") ||
                    initial.hasSlot("clock") || initial.hasSlot("timing") ||
                    initial.hasSlot("execution") || initial.hasSlot("hostPaths")
                if(all) { print("debug-all") }
                if(!any) { print("debug-none") }
                """);
        assertEquals(0, debugToTermination(
                List.of("debug", source.toString()), List.of("debug-all")).exitCode());
        assertEquals(0, debugToTermination(
                List.of("debug", "--restricted", source.toString()),
                List.of("debug-none")).exitCode());
    }

    /** D319-B1: the debugger names the entry by its link and its imports by their real path. */
    @Test
    void linkedEntryKeepsTheLinkPathAndImportsFromTheRealDirectory(@TempDir Path work)
            throws Exception {
        Path root = work.toRealPath();
        Path project = Files.createDirectory(root.resolve("project"));
        Path main = Files.writeString(
                project.resolve("main.protos"), "print(import(\"./util.protos\").value)\n");
        Path util = Files.writeString(project.resolve("util.protos"), "value: \"real-util\"\n");
        Path link = root.resolve("start");
        try {
            Files.createSymbolicLink(link, main);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            assumeTrue(false, "symbolic links unavailable: " + unavailable);
        }

        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
        Thread cliThread =
                startDebug(controlOut, diagnostics, exitCode, "debug", link.toString());
        try {
            Matcher match = READINESS.matcher(awaitReadinessLine(controlOut));
            assertTrue(match.matches());
            try (DapClient client =
                    DapClient.connect(
                            match.group(1), Integer.parseInt(match.group(2)), TIMEOUT)) {
                driveToTermination(client);
                client.awaitOutputContaining("stdout", "real-util", TIMEOUT);
                List<Path> loaded = new ArrayList<>();
                while (!loaded.contains(link) || !loaded.contains(util)) {
                    String path =
                            optionalPath(client.awaitEvent("loadedSource", TIMEOUT));
                    if (path != null) {
                        loaded.add(Path.of(path));
                    }
                }
                assertFalse(loaded.contains(main), loaded::toString);
                client.awaitEvent("terminated", TIMEOUT);
            }
            cliThread.join(TIMEOUT.toMillis());
            assertFalse(cliThread.isAlive());
            assertEquals(0, exitCode.get(), () -> diagnostics.toString(StandardCharsets.UTF_8));
        } finally {
            if (cliThread.isAlive()) {
                cliThread.interrupt();
                cliThread.join(TIMEOUT.toMillis());
            }
        }
    }

    private static String optionalPath(String loadedSourceEvent) {
        return DapClient.optionalStringField(loadedSourceEvent, "path");
    }

    private record DebugRun(int exitCode, String diagnostics) {}

    /**
     * Runs one public debug invocation through the real DAP client until termination, asserting
     * the exact readiness record and that each of {@code expectedStdout}, in order, travelled
     * through DAP as guest stdout.
     */
    private static DebugRun debugToTermination(
            List<String> arguments, List<String> expectedStdout)
            throws Exception {
        ByteArrayOutputStream controlOut = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);
        Thread cliThread =
                startDebug(controlOut, diagnostics, exitCode, arguments.toArray(String[]::new));
        DapClient client = null;
        try {
            String readiness = awaitReadinessLine(controlOut);
            Matcher match = READINESS.matcher(readiness);
            assertTrue(match.matches(), () -> "Unexpected readiness: " + readiness);
            client = DapClient.connect(match.group(1), Integer.parseInt(match.group(2)), TIMEOUT);
            driveToTermination(client);
            for (String expected : expectedStdout) {
                String stdoutEvent = client.awaitOutputContaining("stdout", expected, TIMEOUT);
                assertTrue(stdoutEvent.contains(expected), stdoutEvent);
            }
            client.awaitEvent("terminated", TIMEOUT);
            client.close();
            client = null;
            cliThread.join(TIMEOUT.toMillis());
            assertFalse(cliThread.isAlive(), arguments::toString);
            assertEquals(
                    readiness + System.lineSeparator(),
                    controlOut.toString(StandardCharsets.UTF_8),
                    arguments::toString);
            return new DebugRun(exitCode.get(), diagnostics.toString(StandardCharsets.UTF_8));
        } finally {
            if (client != null) {
                client.close();
            }
            if (cliThread.isAlive()) {
                cliThread.interrupt();
                cliThread.join(TIMEOUT.toMillis());
            }
        }
    }

    private static Thread startDebug(
            ByteArrayOutputStream controlOut,
            ByteArrayOutputStream diagnostics,
            AtomicInteger exitCode,
            String... arguments) {
        return Thread.ofPlatform()
                .name("protos-i155-debug-cli")
                .start(
                        () ->
                                exitCode.set(
                                        new ProtosCli()
                                                .run(
                                                        arguments,
                                                        InputStream.nullInputStream(),
                                                        new PrintStream(
                                                                controlOut,
                                                                true,
                                                                StandardCharsets.UTF_8),
                                                        new PrintStream(
                                                                diagnostics,
                                                                true,
                                                                StandardCharsets.UTF_8))));
    }

    private static void driveToTermination(DapClient client) throws Exception {
        int initialize =
                client.request(
                        "initialize",
                        "{\"adapterID\":\"protos\","
                                + "\"clientID\":\"protos-i155\","
                                + "\"linesStartAt1\":true,"
                                + "\"columnsStartAt1\":true,"
                                + "\"pathFormat\":\"path\"}");
        assertSuccessfulResponse(client.awaitResponse(initialize, TIMEOUT), initialize, "initialize");
        client.awaitEvent("initialized", TIMEOUT);
        int launch = client.request("launch", "{}");
        assertSuccessfulResponse(client.awaitResponse(launch, TIMEOUT), launch, "launch");
        int configurationDone = client.request("configurationDone", "{}");
        assertSuccessfulResponse(
                client.awaitResponse(configurationDone, TIMEOUT),
                configurationDone,
                "configurationDone");
    }

    private static String awaitReadinessLine(ByteArrayOutputStream output)
            throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            String current = output.toString(StandardCharsets.UTF_8);
            int newline = current.indexOf('\n');
            if (newline >= 0) {
                String line = current.substring(0, newline);
                return line.endsWith("\r")
                        ? line.substring(0, line.length() - 1)
                        : line;
            }
            Thread.sleep(10L);
        }
        throw new AssertionError(
                "Timed out waiting for PROTOS_DEBUG_READY; stdout="
                        + output.toString(StandardCharsets.UTF_8));
    }

    private static void assertSuccessfulResponse(
            String message, int requestSequence, String command) {
        assertEquals("response", stringField(message, "type"));
        assertEquals(requestSequence, integerField(message, "request_seq"));
        assertEquals(command, stringField(message, "command"));
        assertTrue(
                booleanField(message, "success"),
                () -> "DAP " + command + " failed: " + message);
    }

    private static String stringField(String json, String name) {
        Pattern pattern =
                Pattern.compile(
                        "\\\""
                                + Pattern.quote(name)
                                + "\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"])*)\\\"");
        Matcher matcher = pattern.matcher(json);
        assertTrue(matcher.find(), () -> "Missing JSON string field " + name + ": " + json);
        return matcher.group(1);
    }

    private static int integerField(String json, String name) {
        Pattern pattern =
                Pattern.compile(
                        "\\\""
                                + Pattern.quote(name)
                                + "\\\"\\s*:\\s*(-?[0-9]+)");
        Matcher matcher = pattern.matcher(json);
        assertTrue(matcher.find(), () -> "Missing JSON integer field " + name + ": " + json);
        return Integer.parseInt(matcher.group(1));
    }

    private static boolean booleanField(String json, String name) {
        Pattern pattern =
                Pattern.compile(
                        "\\\""
                                + Pattern.quote(name)
                                + "\\\"\\s*:\\s*(true|false)");
        Matcher matcher = pattern.matcher(json);
        assertTrue(matcher.find(), () -> "Missing JSON boolean field " + name + ": " + json);
        return Boolean.parseBoolean(matcher.group(1));
    }

    private static final class DapClient implements AutoCloseable {
        private static final Pattern RESPONSE_REQUEST =
                Pattern.compile("\\\"request_seq\\\"\\s*:\\s*([0-9]+)");

        private final Socket socket;
        private final BufferedInputStream input;
        private final BufferedOutputStream output;
        private final Deque<String> deferred = new ArrayDeque<>();
        private int nextSequence = 1;

        private DapClient(Socket socket) throws IOException {
            this.socket = socket;
            this.input = new BufferedInputStream(socket.getInputStream());
            this.output = new BufferedOutputStream(socket.getOutputStream());
        }

        static DapClient connect(
                String host, int port, Duration timeout)
                throws IOException {
            Socket socket = new Socket();
            socket.connect(
                    new InetSocketAddress(host, port),
                    (int) timeout.toMillis());
            socket.setSoTimeout((int) timeout.toMillis());
            return new DapClient(socket);
        }

        int request(String command, String argumentsJson) throws IOException {
            int sequence = nextSequence++;
            String body =
                    "{"
                            + "\"seq\":" + sequence + ","
                            + "\"type\":\"request\","
                            + "\"command\":\"" + command + "\","
                            + "\"arguments\":" + argumentsJson
                            + "}";
            write(body);
            return sequence;
        }

        String awaitResponse(int requestSequence, Duration timeout)
                throws IOException {
            String existing = removeDeferredResponse(requestSequence);
            if (existing != null) {
                return existing;
            }

            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                String message = read();
                if ("response".equals(optionalStringField(message, "type"))
                        && responseRequestSequence(message) == requestSequence) {
                    return message;
                }
                deferred.addLast(message);
            }
            throw new IOException(
                    "Timed out waiting for DAP response request_seq="
                            + requestSequence);
        }

        String awaitEvent(String eventName, Duration timeout)
                throws IOException {
            String existing = removeDeferredEvent(eventName);
            if (existing != null) {
                return existing;
            }

            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                String message = read();
                if ("event".equals(optionalStringField(message, "type"))
                        && eventName.equals(optionalStringField(message, "event"))) {
                    return message;
                }
                deferred.addLast(message);
            }
            throw new IOException("Timed out waiting for DAP event " + eventName);
        }

        String awaitOutputContaining(
                String category, String fragment, Duration timeout)
                throws IOException {
            String existing =
                    removeDeferredOutputContaining(category, fragment);
            if (existing != null) {
                return existing;
            }

            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                String message = read();
                if ("event".equals(optionalStringField(message, "type"))
                        && "output".equals(optionalStringField(message, "event"))
                        && category.equals(optionalStringField(message, "category"))
                        && message.contains(fragment)) {
                    return message;
                }
                deferred.addLast(message);
            }
            throw new IOException(
                    "Timed out waiting for DAP "
                            + category
                            + " output containing "
                            + fragment);
        }

        private String removeDeferredResponse(int requestSequence) {
            Iterator<String> iterator = deferred.iterator();
            while (iterator.hasNext()) {
                String message = iterator.next();
                if ("response".equals(optionalStringField(message, "type"))
                        && responseRequestSequence(message) == requestSequence) {
                    iterator.remove();
                    return message;
                }
            }
            return null;
        }

        private String removeDeferredEvent(String eventName) {
            Iterator<String> iterator = deferred.iterator();
            while (iterator.hasNext()) {
                String message = iterator.next();
                if ("event".equals(optionalStringField(message, "type"))
                        && eventName.equals(optionalStringField(message, "event"))) {
                    iterator.remove();
                    return message;
                }
            }
            return null;
        }

        private String removeDeferredOutputContaining(
                String category, String fragment) {
            Iterator<String> iterator = deferred.iterator();
            while (iterator.hasNext()) {
                String message = iterator.next();
                if ("event".equals(optionalStringField(message, "type"))
                        && "output".equals(optionalStringField(message, "event"))
                        && category.equals(optionalStringField(message, "category"))
                        && message.contains(fragment)) {
                    iterator.remove();
                    return message;
                }
            }
            return null;
        }

        private static int responseRequestSequence(String message) {
            Matcher matcher = RESPONSE_REQUEST.matcher(message);
            return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
        }

        private static String optionalStringField(String json, String name) {
            Pattern pattern =
                    Pattern.compile(
                            "\\\""
                                    + Pattern.quote(name)
                                    + "\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"])*)\\\"");
            Matcher matcher = pattern.matcher(json);
            return matcher.find() ? matcher.group(1) : null;
        }

        private void write(String body) throws IOException {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            output.write(
                    ("Content-Length: " + payload.length + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            output.write(payload);
            output.flush();
        }

        private String read() throws IOException {
            int contentLength = -1;
            while (true) {
                String header = readHeaderLine();
                if (header.isEmpty()) {
                    break;
                }
                int colon = header.indexOf(':');
                if (colon <= 0) {
                    throw new IOException("Malformed DAP header: " + header);
                }
                String name = header.substring(0, colon).trim();
                String value = header.substring(colon + 1).trim();
                if ("Content-Length".equalsIgnoreCase(name)) {
                    contentLength = Integer.parseInt(value);
                }
            }

            if (contentLength < 0) {
                throw new IOException("DAP message has no Content-Length header");
            }

            byte[] body = input.readNBytes(contentLength);
            if (body.length != contentLength) {
                throw new EOFException(
                        "DAP body truncated: expected "
                                + contentLength
                                + " bytes, got "
                                + body.length);
            }
            return new String(body, StandardCharsets.UTF_8);
        }

        private String readHeaderLine() throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int previous = -1;

            while (true) {
                int current = input.read();
                if (current < 0) {
                    throw new EOFException(
                            "DAP socket closed while reading headers");
                }
                if (previous == '\r' && current == '\n') {
                    byte[] bytes = line.toByteArray();
                    int length = Math.max(0, bytes.length - 1);
                    return new String(
                            bytes,
                            0,
                            length,
                            StandardCharsets.US_ASCII);
                }
                line.write(current);
                previous = current;
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
