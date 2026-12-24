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
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * D296-C1 public CLI assertion of the ordinary access profile for one explicitly reinforced
 * application Filesystem grant: {@code --assure-filesystem-ordinary-access-profile} is valueless,
 * default-off, given at most once before the entry and only with an explicit root and {@code
 * --filesystem-mode=reinforced}; it grants no Entropy and is never inferred.
 *
 * <p>Syntactic cases run on every host. Publication cases first probe the unchanged reinforced
 * grant; only a valid refusal of that grant, asserted here, admits skipping them.
 */
final class ProtosI210CliFilesystemAssuranceTest {
    private static final String ASSURE = "--assure-filesystem-ordinary-access-profile";
    private static final String PORTABLE = "--filesystem-mode=portable";
    private static final String REINFORCED = "--filesystem-mode=reinforced";
    private static final String ENTROPY = "--allow-entropy";
    private static final String RAN = "print(\"ran\")";
    private static final String MISSING_ROOT = ASSURE + " requires --allow-filesystem=<directory>";
    private static final String MISSING_MODE = ASSURE + " requires --filesystem-mode=reinforced";
    private static final String VALUED = ASSURE + " does not accept a value";
    private static final String REPEATED = ASSURE + " may be given only once";
    private static final String TOOLS =
            "application permissions and service mode are not available to bundled Tools";

    /** New-target then expected-replacement publication, adapted from the I207 conformance. */
    private static final String PUBLISH =
            """
            Assertions: import("std:test/assertions")
            Files: import("std:io/files")
            path: Path.relative().child("published")
            old: Encoding.UTF8.encode("old")
            new: Encoding.UTF8.encode("new")
            created: Files.publishBytes(filesystem, path, entropy, null, old, 3)
            Assertions.require(created.completion.value() === filesystem)
            Assertions.require(created.outcome().published)
            Assertions.require(created.outcome().stagingPath === null)
            Assertions.require(created.outcome().cleanupError === null)
            replaced: Files.publishBytes(filesystem, path, entropy, old, new, 3)
            Assertions.require(replaced.completion.value() === filesystem)
            Assertions.require(replaced.outcome().published)
            Assertions.require(replaced.outcome().stagingPath === null)
            Assertions.require(replaced.outcome().cleanupError === null)
            print(Encoding.UTF8.decode(Files.readBoundedBytes(filesystem, path, 3).value()))
            """;

    /** Publication refused for want of the assurance, before any staging or effect. */
    private static final String REFUSE =
            """
            Assertions: import("std:test/assertions")
            Files: import("std:io/files")
            path: Path.relative().child("refused")
            refused: Files.publishBytes(filesystem, path, entropy, null, Encoding.UTF8.encode("x"), 1)
            initial: refused.outcome()
            Assertions.require(!initial.published)
            Assertions.require(initial.stagingPath === null)
            Assertions.require(initial.cleanupError === null)
            Assertions.signals(IOError, () => { refused.completion.value() })
            observed: refused.outcome()
            Assertions.require(!observed.published)
            Assertions.require(observed.stagingPath === null)
            Assertions.require(observed.cleanupError === null)
            print("refused")
            """;

    /** Ordinary Filesystem access, then whether the independent Entropy binding exists. */
    private static final String ENTROPY_PROBE =
            """
            Files: import("std:io/files")
            path: Path.relative().child("access.txt")
            Files.writeAllText(filesystem, path, "written", Encoding.UTF8).value()
            print(Files.readAllText(filesystem, path, Encoding.UTF8).value())
            print(context.hasSlot("entropy"))
            """;

    @TempDir Path temporary;

    private record Result(int code, String stdout, String stderr) {}

    private static Result run(String... arguments) {
        return runWithInput(new byte[0], arguments);
    }

    private static Result runWithInput(byte[] input, String... arguments) {
        return runOn(new ProtosCli(), input, arguments);
    }

    private static Result runOn(ProtosCli cli, byte[] input, String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                cli.run(
                        arguments,
                        new ByteArrayInputStream(input),
                        new PrintStream(out),
                        new PrintStream(err));
        return new Result(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path root(String name) throws IOException {
        Path root = Files.createDirectories(temporary.resolve(name));
        // A dedicated test-owned directory with an ordinary owner-only mode.
        if (Files.getFileStore(root).supportsFileAttributeView("unix")) {
            Files.setAttribute(root, "unix:mode", 0700);
        }
        return root;
    }

    private static String grant(Path root) {
        return "--allow-filesystem=" + root;
    }

    private static List<String> entries(Path root) throws IOException {
        try (Stream<Path> listed = Files.list(root)) {
            return listed.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private static void assertUsage(Result result, String diagnostic) {
        assertEquals(2, result.code(), result.stderr());
        assertFalse(result.stdout().contains("ran"), result.stdout());
        assertFalse(result.stderr().contains("Internal error"), result.stderr());
        if (diagnostic != null) {
            assertTrue(result.stderr().contains(diagnostic), result.stderr());
        }
    }

    /**
     * Admits the provider-dependent cases only after the unchanged reinforced grant either works
     * or is validly refused here: exit 1 before guest execution, no effect and no internal error.
     */
    private void assumeReinforcedAvailable() throws IOException {
        Path probeRoot = root("probe");
        Result probe = run(REINFORCED, grant(probeRoot), "-e", "null");
        if (probe.code() != 0) {
            assertEquals(1, probe.code(), probe.stderr());
            assertEquals("", probe.stdout());
            assertTrue(probe.stderr().contains("cannot authorize Filesystem root"), probe.stderr());
            assertFalse(probe.stderr().contains("Internal error"), probe.stderr());
            assertEquals(List.of(), entries(probeRoot));
        }
        assumeTrue(
                probe.code() == 0,
                "ADMISSION: host cannot provide the reinforced primitives: " + probe.stderr());
    }

    private static void assertPublished(Path root) throws IOException {
        Path published = root.resolve("published");
        assertEquals("new", Files.readString(published));
        assertEquals(
                0600, ((Number) Files.getAttribute(published, "unix:mode")).intValue() & 07777);
        assertTrue(
                entries(root).stream().noneMatch(name -> name.startsWith(".protos-publish-")),
                "no residual staging");
    }

    @Test
    void assuranceRequiresAnExplicitRootAndAnExplicitReinforcedMode() throws Exception {
        Path root = root("data");
        assertUsage(run(ASSURE, "-e", RAN), MISSING_ROOT);
        assertUsage(run(ASSURE, REINFORCED, "-e", RAN), MISSING_ROOT);
        assertUsage(run(REINFORCED, ASSURE), MISSING_ROOT);
        assertUsage(run(ASSURE, grant(root), "-e", RAN), MISSING_MODE);
        assertUsage(run(grant(root), ASSURE, "-e", RAN), MISSING_MODE);
        assertUsage(run(ASSURE, PORTABLE, grant(root), "-e", RAN), MISSING_MODE);
        assertUsage(run(grant(root), PORTABLE, ASSURE, "-e", RAN), MISSING_MODE);
        // The same requirements after merging both run/debug option regions.
        assertUsage(run("run", ASSURE, "app"), MISSING_ROOT);
        assertUsage(run(ASSURE, "run", REINFORCED, "app"), MISSING_ROOT);
        assertUsage(run(ASSURE, "debug", grant(root), "main.protos"), MISSING_MODE);
        assertUsage(run("debug", grant(root), PORTABLE, ASSURE, "main.protos"), MISSING_MODE);
        assertUsage(run(grant(root), "run", ASSURE, "app"), MISSING_MODE);
        assertEquals(List.of(), entries(root));
    }

    @Test
    void valuedAndRepeatedAssurancesAreUsageFailures() throws Exception {
        Path root = root("data");
        for (String valued : List.of(ASSURE + "=", ASSURE + "=true", ASSURE + "=false", ASSURE + "=1")) {
            assertUsage(run(valued, REINFORCED, grant(root), "-e", RAN), VALUED);
            assertUsage(run(REINFORCED, grant(root), valued, "-e", RAN), VALUED);
            assertUsage(run("run", REINFORCED, grant(root), valued, "app"), VALUED);
            assertUsage(run(valued, "debug", REINFORCED, grant(root), "main.protos"), VALUED);
            assertUsage(run("debug", valued, "main.protos"), VALUED);
        }
        // Repeated within the first region, within the second region and across both.
        assertUsage(run(ASSURE, ASSURE, REINFORCED, grant(root), "-e", RAN), REPEATED);
        assertUsage(run(ASSURE, REINFORCED, grant(root), ASSURE, "-e", RAN), REPEATED);
        assertUsage(run("run", ASSURE, REINFORCED, grant(root), ASSURE, "app"), REPEATED);
        assertUsage(run("debug", ASSURE, ASSURE, REINFORCED, grant(root), "main.protos"), REPEATED);
        assertUsage(run(ASSURE, "run", ASSURE, REINFORCED, grant(root), "app"), REPEATED);
        assertUsage(run(ASSURE, REINFORCED, "debug", grant(root), ASSURE, "main.protos"), REPEATED);
        assertEquals(List.of(), entries(root));
    }

    @Test
    void bundledToolsHelpAndVersionRejectTheAssurance() throws Exception {
        Path root = root("data");
        for (String option : List.of(ASSURE, ASSURE + "=true")) {
            // Before the command a valued form is already rejected while parsing options.
            String before = option.equals(ASSURE) ? TOOLS : VALUED;
            assertUsage(run(option, "package"), before);
            assertUsage(run("package", option), TOOLS);
            assertUsage(run("test", option), TOOLS);
            assertUsage(run(option, "test"), before);
            assertUsage(run("format", option), TOOLS);
            assertUsage(run(option, "format"), before);
            assertUsage(run("lint", option), TOOLS);
            assertUsage(run("language-server", option), TOOLS);
        }
        assertUsage(run(ASSURE, REINFORCED, grant(root), "package"), TOOLS);
        assertUsage(run(ASSURE, REINFORCED, grant(root), "test"), TOOLS);
        for (String request : List.of("--help", "-h", "--version", "-v")) {
            Result alone = run(ASSURE, request);
            assertUsage(alone, "application options require application execution");
            assertFalse(alone.stdout().contains("Usage"), alone.stdout());
            assertUsage(
                    run(ASSURE, REINFORCED, grant(root), request),
                    "application options require application execution");
        }
        assertEquals(List.of(), entries(root));
    }

    @Test
    void everyOptionOrderIsAcceptedAndReachesProvisioning() throws Exception {
        Path missing = temporary.resolve("missing");
        String root = grant(missing);
        // A valid combination is accepted syntactically in every order; the absent root then fails
        // provisioning with status 1, never usage status 2, before guest execution.
        String[][] orders = {
            {root, REINFORCED, ASSURE},
            {root, ASSURE, REINFORCED},
            {REINFORCED, root, ASSURE},
            {REINFORCED, ASSURE, root},
            {ASSURE, root, REINFORCED},
            {ASSURE, REINFORCED, root}
        };
        for (String[] order : orders) {
            Result result = run(order[0], order[1], order[2], "-e", RAN);
            assertEquals(1, result.code(), result.stderr());
            assertEquals("", result.stdout());
            assertTrue(result.stderr().contains("cannot authorize Filesystem root"), result.stderr());
            assertFalse(result.stderr().contains("Internal error"), result.stderr());
        }
        Path source = Files.writeString(temporary.resolve("main.protos"), RAN + "\n");
        // Distributed across both debug option regions, in either order.
        for (String[][] regions :
                new String[][][] {
                    {{ASSURE}, {REINFORCED, root}},
                    {{root}, {ASSURE, REINFORCED}},
                    {{REINFORCED, ASSURE}, {root}},
                    {{}, {ASSURE, root, REINFORCED}},
                    {{root, ASSURE, REINFORCED}, {}}
                }) {
            String[] arguments =
                    Stream.of(
                                    Stream.of(regions[0]),
                                    Stream.of("debug"),
                                    Stream.of(regions[1]),
                                    Stream.of(source.toString()))
                            .flatMap(part -> part)
                            .toArray(String[]::new);
            Result result = run(arguments);
            assertEquals(1, result.code(), result.stderr());
            assertEquals("", result.stdout(), "no debug readiness or guest output");
            assertTrue(result.stderr().contains("cannot authorize Filesystem root"), result.stderr());
        }
        assertFalse(Files.exists(missing), "the directory is never created");
    }

    @Test
    void assuredReinforcedGrantPublishesAndReplaces() throws Exception {
        assumeReinforcedAvailable();
        Path root = root("data");
        Result result = run(grant(root), REINFORCED, ASSURE, ENTROPY, "-e", PUBLISH);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("new\n", result.stdout());
        assertEquals("", result.stderr());
        assertPublished(root);
        assertEquals(List.of("published"), entries(root));
    }

    @Test
    void withoutTheAssurancePublicationIsRefusedWithoutEffects() throws Exception {
        Path implicit = root("implicit");
        Result portableDefault = run(grant(implicit), ENTROPY, "-e", REFUSE);
        assertEquals(0, portableDefault.code(), portableDefault.stderr());
        assertEquals("refused\n", portableDefault.stdout());
        assertEquals(List.of(), entries(implicit));

        Path explicit = root("explicit");
        Result portable = run(PORTABLE, grant(explicit), ENTROPY, "-e", REFUSE);
        assertEquals(0, portable.code(), portable.stderr());
        assertEquals("refused\n", portable.stdout());
        assertEquals("", portable.stderr());
        assertEquals(List.of(), entries(explicit));

        assumeReinforcedAvailable();
        Path reinforced = root("reinforced");
        Result unassured = run(REINFORCED, grant(reinforced), ENTROPY, "-e", REFUSE);
        assertEquals(0, unassured.code(), unassured.stderr());
        assertEquals("refused\n", unassured.stdout());
        assertEquals("", unassured.stderr());
        assertEquals(List.of(), entries(reinforced));
    }

    @Test
    void assuranceGrantsNoEntropyAndEntropyStaysIndependent() throws Exception {
        assumeReinforcedAvailable();
        Path root = root("data");
        Result without = run(REINFORCED, grant(root), ASSURE, "-e", ENTROPY_PROBE);
        assertEquals(0, without.code(), without.stderr());
        assertEquals("written\nfalse\n", without.stdout());

        Result with = run(ENTROPY, REINFORCED, grant(root), ASSURE, "-e", ENTROPY_PROBE);
        assertEquals(0, with.code(), with.stderr());
        assertEquals("written\ntrue\n", with.stdout());
    }

    @Test
    void postEntryAssurancesAreOrdinaryApplicationArguments() throws Exception {
        String echo = "process.args().each((argument) => print(argument))";
        Result alone = run("-e", echo, ASSURE, ASSURE + "=true", ASSURE);
        assertEquals(0, alone.code(), alone.stderr());
        assertEquals(ASSURE + "\n" + ASSURE + "=true\n" + ASSURE + "\n", alone.stdout());
        assertEquals("", alone.stderr());

        Path source = Files.writeString(temporary.resolve("echo.protos"), echo + "\n");
        Result file = run(source.toString(), ASSURE + "=", ASSURE);
        assertEquals(0, file.code(), file.stderr());
        assertEquals(ASSURE + "=\n" + ASSURE + "\n", file.stdout());

        // A post-entry assertion never qualifies the reinforced grant before the entry.
        assumeReinforcedAvailable();
        Path root = root("data");
        Result unassured = run(REINFORCED, grant(root), ENTROPY, "-e", REFUSE, ASSURE);
        assertEquals(0, unassured.code(), unassured.stderr());
        assertEquals("refused\n", unassured.stdout());
        assertEquals(List.of(), entries(root));
    }

    @Test
    void assuranceDoesNotOutliveItsInvocation() throws Exception {
        assumeReinforcedAvailable();
        Path root = root("data");
        ProtosCli cli = new ProtosCli();
        Result assured = runOn(cli, new byte[0], REINFORCED, grant(root), ASSURE, ENTROPY, "-e", PUBLISH);
        assertEquals(0, assured.code(), assured.stderr());
        assertEquals("new\n", assured.stdout());
        assertPublished(root);

        Result unassured = runOn(cli, new byte[0], REINFORCED, grant(root), ENTROPY, "-e", REFUSE);
        assertEquals(0, unassured.code(), unassured.stderr());
        assertEquals("refused\n", unassured.stdout());
        assertEquals(List.of("published"), entries(root));
        assertEquals("new", Files.readString(root.resolve("published")));

        Result none = runOn(cli, new byte[0], "--restricted", "-e", "print(context.hasSlot(\"filesystem\"))");
        assertEquals(0, none.code(), none.stderr());
        assertEquals("false\n", none.stdout());
        assertEquals(List.of("published"), entries(root));
    }

    @Test
    void sourceFilePublishesWithTheAssuredGrant() throws Exception {
        assumeReinforcedAvailable();
        Path fileRoot = root("file");
        Path source = Files.writeString(temporary.resolve("main.protos"), PUBLISH);
        Result file = run(ENTROPY, ASSURE, REINFORCED, grant(fileRoot), source.toString(), "argument");
        assertEquals(0, file.code(), file.stderr());
        assertEquals("new\n", file.stdout());
        assertPublished(fileRoot);

    }

    /**
     * D296-C1 admission in the existing persistent REPL.
     * Asynchronous REPL Task progress is independently tracked by BUG057.
     */
    @Test
    void replAdmitsTheAssuredGrantAndKeepsEntropyIndependent() throws Exception {
        assumeReinforcedAvailable();

        Path replRoot = root("repl");

        byte[] withoutEntropy = String.join(
                "\n",
                "print(filesystem !== null)",
                "print(filesystem === filesystem)",
                "print(SlotNotFound.handle("
                        + "() => { entropy; false }, "
                        + "(error) => { true }))",
                ":quit",
                "").getBytes(StandardCharsets.UTF_8);

        Result absent = runWithInput(
                withoutEntropy, grant(replRoot), REINFORCED, ASSURE);

        assertEquals(0, absent.code(), absent.stderr());
        assertEquals("", absent.stderr(), absent.stdout());
        assertTrue(
                absent.stdout().contains(
                        "protos> true\nnull\n"
                                + "protos> true\nnull\n"
                                + "protos> true\nnull\n"),
                () -> "REPL without Entropy:\n"
                        + absent.stdout() + "\n" + absent.stderr());

        byte[] withEntropy = String.join(
                "\n",
                "print(filesystem !== null)",
                "print(filesystem === filesystem)",
                "print(entropy !== null)",
                "print(entropy === entropy)",
                ":quit",
                "").getBytes(StandardCharsets.UTF_8);

        Result present = runWithInput(
                withEntropy, ASSURE, ENTROPY, REINFORCED, grant(replRoot));

        assertEquals(0, present.code(), present.stderr());
        assertEquals("", present.stderr(), present.stdout());
        assertTrue(
                present.stdout().contains(
                        "protos> true\nnull\n"
                                + "protos> true\nnull\n"
                                + "protos> true\nnull\n"
                                + "protos> true\nnull\n"),
                () -> "REPL with Entropy:\n"
                        + present.stdout() + "\n" + present.stderr());

        assertEquals(List.of(), entries(replRoot));
    }

    @Test
    void shippedSafePublicationExampleRunsWithTheAssuredGrant() throws Exception {
        assumeReinforcedAvailable();
        Path root = root("example");
        Path example = Path.of(
                "protos", "examples", "filesystem", "safe-publication.protos");

        Result result = run(
                REINFORCED, grant(root), ASSURE, ENTROPY, example.toString());

        assertEquals(0, result.code(), result.stderr());
        assertEquals(
                "create: published yes\n"
                        + "replace: published yes\n"
                        + "content: approved\n",
                result.stdout());
        assertEquals("", result.stderr());
        assertEquals("approved", Files.readString(root.resolve("report.txt")));
        assertEquals(List.of("report.txt"), entries(root));
    }

    @Test
    void sourceServicePublishesWithTheAssuredGrantAfterReady() throws Exception {
        assumeReinforcedAvailable();
        Path root = root("data");
        Path source =
                Files.writeString(
                        temporary.resolve("service.protos"),
                        """
                        Files: import("std:io/files")
                        this.service: () => {
                            Actor.current().send("finish")
                            {
                                finish: () => {
                                    path: Path.relative().child("published")
                                    receipt: Files.publishBytes(filesystem, path, entropy, null, Encoding.UTF8.encode("new"), 3)
                                    receipt.completion.value()
                                    writer: TextWriter(process.stdout(), process.stdoutEncoding())
                                    writer.writeLine(Files.readAllText(filesystem, path, Encoding.UTF8).value()).value()
                                    Actor.current().stop()
                                    null
                                }
                            }
                        }
                        """);
        Result result =
                run(REINFORCED, grant(root), ASSURE, ENTROPY, "--service=service", source.toString());
        assertEquals(0, result.code(), result.stderr());
        assertEquals("new\n", result.stdout());
        assertPublished(root);
        assertEquals(List.of("published"), entries(root));
    }
}
