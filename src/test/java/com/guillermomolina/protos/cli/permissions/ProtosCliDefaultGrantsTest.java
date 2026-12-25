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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I219 / D307-C: a local program that selects no capability receives the closed default set, any
 * selection replaces it, and {@code --restricted} suppresses it. Default grants of {@code run} and
 * {@code debug} are covered with their own launch fixtures.
 */
@org.junit.jupiter.api.parallel.Isolated
final class ProtosCliDefaultGrantsTest {
    private static final List<String> CAPABILITIES =
            List.of(
                    "filesystem",
                    "network",
                    "resolver",
                    "entropy",
                    "clock",
                    "timing",
                    "execution",
                    "hostPaths");
    private static final String PROBE =
            CAPABILITIES.stream()
                    .map(name -> "print(context.hasSlot(\"" + name + "\"))\n")
                    .collect(Collectors.joining());
    /**
     * Whether the module context named {@code initial} holds any capability. The right operand of
     * {@code ||} is a Closure, where {@code context} would name that Closure's own context.
     */
    private static final String ANY =
            CAPABILITIES.stream()
                    .map(name -> "initial.hasSlot(\"" + name + "\")")
                    .collect(Collectors.joining(" || "));
    private static final Path WORKSPACE =
            Path.of("protos/tests/package-tool/execution-plan/cases/workspace");
    private static final String NONE = expected(List.of());
    private static final String ALL = expected(CAPABILITIES);

    @TempDir Path directory;

    private record Result(int code, String stdout, String stderr) {}

    private static String expected(List<String> granted) {
        return CAPABILITIES.stream()
                .map(name -> granted.contains(name) + "\n")
                .collect(Collectors.joining());
    }

    private static String option(String capability) {
        return "--allow-" + (capability.equals("hostPaths") ? "host-paths" : capability);
    }

    private static Result run(String... arguments) {
        return runOn(new ProtosCli(), "", arguments);
    }

    private static Result runOn(ProtosCli cli, String input, String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                cli.run(
                        arguments,
                        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                        new PrintStream(out),
                        new PrintStream(err));
        return new Result(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void assertSilentOutput(String stdout, Result result) {
        assertEquals(0, result.code(), result.stderr());
        assertEquals(stdout, result.stdout());
        assertEquals("", result.stderr());
    }

    private static void assertUsage(String diagnostic, Result result) {
        assertEquals(2, result.code(), result.stderr());
        assertTrue(result.stderr().contains(diagnostic), result.stderr());
        assertEquals("", result.stdout());
    }

    private Path source(String name, String text) throws Exception {
        return Files.writeString(directory.resolve(name), text);
    }

    @Test
    void sourceInlineAndReplReceiveTheWholeDefaultSet() throws Exception {
        assertSilentOutput(ALL, run(source("probe.protos", PROBE).toString()));
        assertSilentOutput(ALL, run("-e", PROBE));

        Result repl = runOn(new ProtosCli(), PROBE + ":quit\n");
        assertEquals(0, repl.code(), repl.stderr());
        assertEquals(
                CAPABILITIES.size(), repl.stdout().split("true", -1).length - 1, repl.stdout());
        assertFalse(repl.stdout().contains("false"), repl.stdout());
    }

    @Test
    void defaultFilesystemIsTheInvocationDirectoryAndPortableWithoutNotice() throws Exception {
        Path elsewhere = Files.createDirectories(directory.resolve("program"));
        Path working = Files.createDirectories(directory.resolve("working"));
        Path program =
                Files.writeString(
                        elsewhere.resolve("write.protos"),
                        """
                        Files: import("std:io/files")
                        path: Path.relative().child("written.txt")
                        file: filesystem.open(path, write: true, create: true).value()
                        print(file.hasSlot("sync"))
                        file.close().value()
                        Files.writeAllText(filesystem, path, "default", Encoding.UTF8).value()
                        """);
        var result =
                ProtosI211StandaloneInterruptionTest.executable(working, program.toString());
        assertEquals(0, result.code(), result.stderr());
        assertEquals("false\n", result.stdout());
        assertFalse(result.stderr().contains("protos:"), result.stderr());
        assertEquals("default", Files.readString(working.resolve("written.txt")));
        assertTrue(Files.notExists(elsewhere.resolve("written.txt")));
    }

    @Test
    void anySelectedCapabilityReplacesTheDefault() {
        for (String capability : CAPABILITIES) {
            if (!capability.equals("filesystem")) {
                assertSilentOutput(
                        expected(List.of(capability)), run(option(capability), "-e", PROBE));
            }
        }
        assertSilentOutput(
                expected(List.of("filesystem")),
                run("--allow-filesystem=" + directory, "--filesystem-mode=portable", "-e", PROBE));
        assertSilentOutput(
                expected(List.of("network", "clock")),
                run("--allow-network", "--allow-clock", "-e", PROBE));
    }

    @Test
    void optionsOutsideTheSetKeepTheDefault() {
        assertSilentOutput(ALL, run("--inspect", "-e", PROBE));
        assertSilentOutput(ALL, run("--allow-library", "first=libfirst.so", "-e", PROBE));
    }

    @Test
    void restrictedGrantsNothingOrExactlyTheSelection() throws Exception {
        assertSilentOutput(NONE, run("--restricted", "-e", PROBE));
        assertSilentOutput(
                NONE, run("--restricted", source("probe.protos", PROBE).toString()));
        assertSilentOutput(
                expected(List.of("clock")), run("--restricted", "--allow-clock", "-e", PROBE));
        assertSilentOutput(
                expected(List.of("clock")), run("--allow-clock", "--restricted", "-e", PROBE));
        Result repl =
                runOn(new ProtosCli(), "context.hasSlot(\"network\")\n:quit\n", "--restricted");
        assertEquals(0, repl.code(), repl.stderr());
        assertTrue(repl.stdout().contains("false"), repl.stdout());
    }

    @Test
    void restrictedIsValuelessGivenOnceAndOnlyForApplications() {
        assertUsage("--restricted accepts no value", run("--restricted=true", "-e", "1"));
        assertUsage(
                "--restricted may be given only once",
                run("--restricted", "--restricted", "-e", "1"));
        assertUsage(
                "--restricted may be given only once",
                run("--restricted", "run", "--restricted", "Main"));
        assertUsage("--restricted accepts no value", run("run", "--restricted=", "Main"));
        for (String[] arguments :
                new String[][] {
                    {"--restricted", "test"},
                    {"--restricted", "package"},
                    {"--restricted", "format"},
                    {"--restricted", "lint"},
                    {"--restricted", "language-server"},
                    {"--restricted", "--help"},
                    {"--restricted", "--version"}
                }) {
            assertEquals(2, run(arguments).code(), String.join(" ", arguments));
        }
    }

    @Test
    void afterTheEntryRestrictedIsAnApplicationArgument() {
        assertSilentOutput(
                "true\n--restricted\n",
                run(
                        "-e",
                        "print(context.hasSlot(\"network\"))\nprint(process.args().at(0))",
                        "--restricted"));
    }

    @Test
    void servicesNeverReceiveTheDefault() throws Exception {
        String service =
                "initial: context\ngranted: " + ANY + "\n"
                        + """
                        writer: TextWriter(process.stdout(), process.stdoutEncoding())
                        service: () => {
                            Actor.current().send("finish")
                            {
                                finish: () => {
                                    if(granted) {
                                        writer.writeLine("granted").value()
                                    } else {
                                        writer.writeLine("none").value()
                                    }
                                    Actor.current().stop()
                                    null
                                }
                            }
                        }
                        """;
        String path = source("service.protos", service).toString();
        assertSilentOutput("none\n", run("--service=service", path));
        assertSilentOutput("none\n", run("--restricted", "--service=service", path));
        // Each grant is detected on its own, so "none" above covers the whole set.
        for (String capability : CAPABILITIES) {
            String option =
                    capability.equals("filesystem")
                            ? "--allow-filesystem=" + directory
                            : option(capability);
            Result granted = run(option, "--service=service", path);
            assertEquals(0, granted.code(), granted.stderr());
            assertEquals("granted\n", granted.stdout(), capability);
        }
    }

    @Test
    void importedModulesAndActorsInheritNothing() throws Exception {
        source(
                "other.protos",
                "initial: context\nholdsAny: " + ANY + "\nworker: () => { { probe: () => { holdsAny } } }\nnull\n");
        Path main =
                source(
                        "main.protos",
                        """
                        Other: import("./other.protos")
                        print(Other.holdsAny)
                        worker: Actor.spawn("./other.protos", "worker")
                        print(worker.request("probe").value())
                        worker.stop()
                        print(context.hasSlot("network"))
                        """);
        assertSilentOutput("false\nfalse\ntrue\n", run(main.toString()));
    }

    @Test
    void eachInvocationOfOneCliDecidesAgain() {
        ProtosCli cli = new ProtosCli();
        assertSilentOutput(ALL, runOn(cli, "", "-e", PROBE));
        assertSilentOutput(NONE, runOn(cli, "", "--restricted", "-e", PROBE));
        assertSilentOutput(
                expected(List.of("timing")), runOn(cli, "", "--allow-timing", "-e", PROBE));
        assertSilentOutput(ALL, runOn(cli, "", "-e", PROBE));
    }

    @Test
    void anExplicitDirectoryThatIsMissingStillRefusesTheStart() {
        Result result =
                run("--allow-filesystem=" + directory.resolve("missing"), "-e", "print(\"ran\")");
        assertEquals(1, result.code());
        assertEquals("", result.stdout());
    }

    /** PERF087 / D320-A: only the default grant leaves loading its provider to the first launch. */
    @Test
    void aProviderThatCannotLoadFailsTheFirstDefaultLaunch() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "the provider requires Linux");
        // The packaged library is extracted there, so loading it fails.
        List<String> noTemporaryDirectory =
                List.of("-Djava.io.tmpdir=" + directory.resolve("missing"));
        String program =
                """
                print(context.hasSlot("execution"))
                print(IOError.handle(() => {
                    execution.start("/bin/true", [], Map(), null).value()
                    "launched"
                }, (error) => { "io-error" }))
                """;
        var byDefault =
                ProtosI211StandaloneInterruptionTest.executable(
                        directory, noTemporaryDirectory, "-e", program);
        assertEquals(0, byDefault.code(), byDefault.stderr());
        assertTrue(byDefault.stdout().endsWith("true\nio-error\n"), byDefault.stdout());
        assertFalse(byDefault.stderr().contains("protos:"), byDefault.stderr());
    }

    /** BUG071: a provider that cannot load refuses an explicit grant on every application entry. */
    @Test
    void anExplicitExecutionThatCannotLoadRefusesEverySourceEntryWithStatusOne() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "the provider requires Linux");
        String file = source("refused.protos", "print(\"ran\")\nservice: () => { null }\n").toString();
        assertExecutionRefused(directory, "--allow-execution", "-e", "print(\"ran\")");
        assertExecutionRefused(directory, "--allow-execution", file);
        assertExecutionRefused(directory, "--allow-execution");
        assertExecutionRefused(directory, "--allow-execution", "--service=service", file);
        assertExecutionRefused(directory, "debug", "--allow-execution", file);
    }

    @Test
    void anExplicitExecutionThatCannotLoadRefusesProjectEntriesWithStatusOne() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "the provider requires Linux");
        Path project = directory.resolve("project");
        try (var paths = Files.walk(WORKSPACE)) {
            for (Path path : paths.toList()) {
                Files.copy(path, project.resolve(WORKSPACE.relativize(path).toString()));
            }
        }
        Files.createDirectories(project.resolve("Main"));
        Files.writeString(
                project.resolve("Main/module.protos"),
                "print(\"ran\")\nservice: () => { null }\n");
        assertExecutionRefused(project, "run", "--allow-execution", "Main");
        assertExecutionRefused(project, "run", "--allow-execution", "--service=service", "Main");
    }

    private void assertExecutionRefused(Path workingDirectory, String... arguments)
            throws Exception {
        String entry = String.join(" ", arguments);
        // The packaged library is extracted there, so loading it fails.
        var refused =
                ProtosI211StandaloneInterruptionTest.executable(
                        workingDirectory,
                        List.of("-Djava.io.tmpdir=" + directory.resolve("missing")),
                        arguments);
        assertEquals(1, refused.code(), entry + "\n" + refused.stderr());
        // Neither guest output, a REPL banner nor a debugger readiness record.
        assertEquals("", refused.stdout(), entry);
        List<String> diagnostics =
                refused.stderr().lines().filter(line -> line.startsWith("protos")).toList();
        assertEquals(1, diagnostics.size(), entry + "\n" + refused.stderr());
        assertTrue(
                diagnostics.getFirst().contains("cannot load the native process provider: "),
                refused.stderr());
        assertFalse(refused.stderr().contains("Internal error"), refused.stderr());
        assertFalse(refused.stderr().contains("\tat "), refused.stderr());
    }

    @Test
    void theDefaultGrantLaunchesPrograms() {
        assumeTrue(Files.isExecutable(Path.of("/bin/true")), "/bin/true is required");
        assertSilentOutput(
                "0\n",
                run(
                        "-e",
                        "print(execution.start(\"/bin/true\", [], Map(), null).value()"
                                + ".wait().value().exitCode())"));
    }

    /** Changes {@code os.name} only around the selection; the engine also reads that property. */
    @Test
    void anUnsupportedSystemOmitsOnlyTheDefaultExecution() throws Exception {
        ProtosCli cli = new ProtosCli();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        var select =
                ProtosCli.class.getDeclaredMethod(
                        "selectDefaultGrantsUnlessSelected", Path.class, PrintStream.class);
        select.setAccessible(true);
        String system = System.getProperty("os.name");
        System.setProperty("os.name", "Unsupported");
        try {
            select.invoke(cli, directory.toAbsolutePath(), new PrintStream(err));
        } finally {
            System.setProperty("os.name", system);
        }
        assertEquals("NONE", grant(cli, "applicationExecutionGrant"));
        assertEquals("HOST_CLOCK", grant(cli, "applicationClockGrant"));
        assertEquals(
                "protos: default execution grant is unavailable: "
                        + "the native process provider requires Linux"
                        + System.lineSeparator(),
                err.toString(StandardCharsets.UTF_8));
    }

    private static String grant(ProtosCli cli, String accessor) throws Exception {
        var method = ProtosCli.class.getDeclaredMethod(accessor);
        method.setAccessible(true);
        return method.invoke(cli).toString();
    }

    @Test
    void helpDocumentsTheDefaultAndRestricted() {
        String help = run("--help").stdout();
        assertTrue(help.contains("Permissions:"), help);
        assertTrue(help.contains("--restricted"), help);
    }
}
