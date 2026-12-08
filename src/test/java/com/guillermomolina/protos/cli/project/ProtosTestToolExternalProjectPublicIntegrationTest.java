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
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.execution.ProtosExactExternalPackageIdentity;
import com.guillermomolina.protos.execution.ProtosNioReadOnlyTreeFilesystemBackend;
import com.guillermomolina.protos.execution.ProtosPackageContentIdentity;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * TOOL017 public CLI integration of external project testing through {@code protos test
 * --project}. Every project is a real package project outside the Protos repository corpus: the
 * locked local workspace dependency comes from the existing execution-plan workspace case, the
 * verified external dependency from the existing local exact-materialization provider, and the
 * test registrations from the {@code tool017-external-project} fixture.
 *
 * <p>The source lives under {@code cli/project/} to respect the repository directory file limit
 * while staying in the {@code cli} package, whose package-private materialization-provider hook
 * selects the verified local external dependency.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
final class ProtosTestToolExternalProjectPublicIntegrationTest {
    private static final Path WORKSPACE_CASE =
            Path.of("protos", "tests", "package-tool", "execution-plan", "cases", "workspace");
    private static final Path PROJECT_FIXTURE =
            Path.of("src", "test", "resources", "tool017-external-project");
    private static final Pattern REF = Pattern.compile("\"ref\":\"(v1\\.[0-9a-f]+)\"");
    private static final int DEFAULT_CASES = 17;

    private static final String EXTERNAL_MANIFEST =
            "manifest-version = 1\n\n[package]\nid = \"external-a\"\nversion = \"1.0.0\"\n\n"
                    + "[exports]\nApi = \"Api\"\n";
    private static final String EXTERNAL_API =
            "this.value: \"external-module\"\n"
                    + "this.ambient: context.hasSlot(\"network\") || context.hasSlot(\"resolver\")\n";
    private static final String MIXED_ROOT_MANIFEST =
            "manifest-version = 1\n\n[package]\nid = \"root\"\nversion = \"1.0.0\"\n\n"
                    + "[dependencies.reg]\nauthority = \"public\"\npackage = \"pkg\"\n"
                    + "version = \"1.0.0\"\n";

    @TempDir Path temp;

    private record Result(int code, String stdout, String stderr) {
        List<String> refs() {
            ArrayList<String> refs = new ArrayList<>();
            Matcher matcher = REF.matcher(stdout);
            while (matcher.find()) {
                refs.add(matcher.group(1));
            }
            return refs;
        }

        String diagnostics() {
            return "exit=" + code + "\n--- stdout ---\n" + stdout + "\n--- stderr ---\n" + stderr;
        }
    }

    private static Result run(ProtosCli cli, String... arguments) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] command = new String[arguments.length + 1];
        command[0] = "test";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        int code =
                cli.run(
                        command,
                        new ByteArrayInputStream(new byte[0]),
                        new PrintStream(stdout, true, StandardCharsets.UTF_8),
                        new PrintStream(stderr, true, StandardCharsets.UTF_8));
        return new Result(
                code,
                stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8));
    }

    private static Result run(String... arguments) {
        return run(new ProtosCli(), arguments);
    }

    private static String invocationRelative(Path path) {
        return Path.of("").toAbsolutePath().normalize().relativize(path).toString();
    }

    private Path materializeProject(String name) throws Exception {
        Path project = temp.resolve(name).resolve("project");
        copyTree(WORKSPACE_CASE, project);
        copyTree(PROJECT_FIXTURE, project);
        assumeSecureConfinement(project);
        return project;
    }

    private static void requirePassed(Result result, int passed) {
        assertEquals(0, result.code(), result.diagnostics());
        assertTrue(
                result.stderr().contains(passed + " passed, 0 failed"), result.diagnostics());
        assertTrue(
                result.stdout().contains("Protos test tool bootstrap"), result.diagnostics());
    }

    /** Configuration, project and Tool-policy errors: exit 1 and no Case result summary. */
    private static void requireRejected(Result result) {
        assertEquals(1, result.code(), result.diagnostics());
        assertFalse(result.stderr().contains(" passed, "), result.diagnostics());
        assertFalse(
                result.stdout().contains("Protos test tool bootstrap"), result.diagnostics());
    }

    private static final Pattern REF_DISPLAY =
            Pattern.compile("\"ref\":\"(v1\\.[0-9a-f]+)\",\"display\":\"([^\"]*)\"");

    private static Map<String, String> refsByDisplay(Result listing) {
        Map<String, String> refs = new java.util.LinkedHashMap<>();
        Matcher matcher = REF_DISPLAY.matcher(listing.stdout());
        while (matcher.find()) {
            refs.put(matcher.group(2), matcher.group(1));
        }
        return refs;
    }

    private static final Pattern PROGRESS_LINE =
            Pattern.compile("^\\[([^\\]]+)\\] [0-9]+/[0-9]+(?: .*)?$");
    private static final Pattern INITIAL_PROGRESS_LINE =
            Pattern.compile("^\\[([^\\]]+)\\] 0/[0-9]+$");

    /** The registered default SOURCEs of the fixture with their declaration counts. */
    private static final Map<String, Integer> DEFAULT_SOURCE_CASES = defaultSourceCases();

    private static Map<String, Integer> defaultSourceCases() {
        Map<String, Integer> sources = new java.util.LinkedHashMap<>();
        sources.put("tests/MathTest.protos", 4);
        sources.put("tests/EnvironmentTest.protos", 3);
        sources.put("tests/ImportBoundaryTest.protos", 3);
        sources.put("tests/OutputTest.protos", 2);
        sources.put("tests/IsolationTest.protos", 3);
        sources.put("tests/render/RenderTest.protos", 2);
        return sources;
    }

    private static List<String> lines(String text) {
        return List.of(text.split("\n", -1));
    }

    private static void requireLineOnce(Result result, String line) {
        long count = lines(result.stderr()).stream().filter(line::equals).count();
        assertEquals(1, count, "expected exactly one line <" + line + ">\n" + result.diagnostics());
    }

    /** Progress group names of every initial {@code [group] 0/N} record, in emission order. */
    private static List<String> initialProgressGroups(Result result) {
        ArrayList<String> groups = new ArrayList<>();
        for (String line : lines(result.stderr())) {
            Matcher matcher = INITIAL_PROGRESS_LINE.matcher(line);
            if (matcher.matches()) {
                groups.add(matcher.group(1));
            }
        }
        return groups;
    }

    private static void requireNoProgressGroups(Result result) {
        for (String line : lines(result.stdout())) {
            assertFalse(PROGRESS_LINE.matcher(line).matches(), result.diagnostics());
        }
        for (String line : lines(result.stderr())) {
            assertFalse(PROGRESS_LINE.matcher(line).matches(), result.diagnostics());
        }
    }

    /**
     * Requires exactly the given progress groups, in initial emission order, each with one
     * initial record and one passing terminal record carrying its own total.
     */
    private static void requirePassedGroups(Result result, Map<String, Integer> totals) {
        assertEquals(new ArrayList<>(totals.keySet()), initialProgressGroups(result), result.diagnostics());
        for (Map.Entry<String, Integer> entry : totals.entrySet()) {
            String group = entry.getKey();
            int total = entry.getValue();
            requireLineOnce(result, "[" + group + "] 0/" + total);
            requireLineOnce(result, "[" + group + "] " + total + "/" + total + " passed");
            for (String line : lines(result.stderr())) {
                assertFalse(line.startsWith("[" + group + "] FAIL "), result.diagnostics());
            }
        }
        assertFalse(lines(result.stderr()).stream().anyMatch(line -> line.startsWith("[default]")),
                result.diagnostics());
    }

    /** Qualifies fixture SOURCE totals with the {@code root/default/} presentation prefix. */
    private static Map<String, Integer> rootDefaultGroups(Map<String, Integer> sources) {
        Map<String, Integer> groups = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : sources.entrySet()) {
            groups.put("root/default/" + entry.getKey(), entry.getValue());
        }
        return groups;
    }

    /** Retained Case counts per SOURCE path, derived from listing displays in listing order. */
    private static Map<String, Integer> sourceCounts(Result listing) {
        Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (String display : refsByDisplay(listing).keySet()) {
            String path = display.substring(display.indexOf(':') + 1, display.indexOf("::"));
            counts.merge(path, 1, Integer::sum);
        }
        return counts;
    }

    /** Orders SOURCE counts by fixture registration order. */
    private static Map<String, Integer> inRegistrationOrder(Map<String, Integer> counts) {
        Map<String, Integer> ordered = new java.util.LinkedHashMap<>();
        for (String source : DEFAULT_SOURCE_CASES.keySet()) {
            if (counts.containsKey(source)) {
                ordered.put(source, counts.get(source));
            }
        }
        assertEquals(counts.keySet(), ordered.keySet());
        return ordered;
    }

    private static String qstring(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /**
     * Independent oracle of a dependency-free root package lock: the frozen
     * protos-resolution-input-v1 text for language compatibility "0.1".
     */
    private static String rootOnlyLock(String packageId, String version) throws Exception {
        String input =
                "protos-resolution-input-v1\n"
                        + "language \"0.1\"\n"
                        + "manifest root "
                        + qstring(packageId)
                        + " "
                        + qstring(version)
                        + " compatibility none\n";
        String digest =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(input.getBytes(StandardCharsets.UTF_8)));
        return "lock-format 1\n"
                + "resolver-version 1\n"
                + "resolution-input protos-resolution-input-v1 sha256:"
                + digest
                + "\n\n"
                + "root workspace "
                + qstring(packageId)
                + "\n";
    }

    private static final String IDENTITY_TESTS =
            """
            Test: import("std:test/test")

            tests: Array(
                Test("alpha", () => null),
                Test("beta", () => null)
            )
            tests.freeze()
            """;

    private Path rootOnlyProject(String name, String packageId, String version, String tests)
            throws Exception {
        Path project = Files.createDirectories(temp.resolve(name).resolve("project"));
        Files.writeString(
                project.resolve("package.toml"),
                "manifest-version = 1\n\n[package]\nid = "
                        + qstring(packageId)
                        + "\nversion = "
                        + qstring(version)
                        + "\n");
        Files.writeString(project.resolve("protos.lock"), rootOnlyLock(packageId, version));
        Files.writeString(
                project.resolve("tests.toml"),
                "test-manifest-version = 1\n\n[groups]\n"
                        + "default = [\"tests/IdentityTest.protos\"]\n");
        Files.createDirectories(project.resolve("tests"));
        Files.writeString(project.resolve("tests/IdentityTest.protos"), tests);
        assumeSecureConfinement(project);
        return project;
    }

    @Test
    void listsTheDefaultGroupWithoutExecutingOrProvisioningCases() throws Exception {
        Path project = materializeProject("listing");

        Result withoutFixtures = run("--project", project.toString(), "--list-cases");
        assertEquals(0, withoutFixtures.code(), withoutFixtures.diagnostics());
        Result listing =
                run("--project", project.toString(), "--fixtures", "tests/fixtures", "--list-cases");
        assertEquals(withoutFixtures.stdout(), listing.stdout(), listing.diagnostics());
        // Network and Resolver grants are inert authorization data while listing: the plan is
        // identical and no Case executes, so no grant is ever provisioned.
        Result grantedListing =
                run(
                        "--project", project.toString(), "--allow-network", "--list-cases",
                        "--allow-resolver");
        assertEquals(0, grantedListing.code(), grantedListing.diagnostics());
        assertEquals(withoutFixtures.stdout(), grantedListing.stdout(), grantedListing.diagnostics());
        assertFalse(
                grantedListing.stdout().contains("Protos test tool bootstrap"),
                grantedListing.diagnostics());
        assertFalse(grantedListing.stderr().contains("passed"), grantedListing.diagnostics());
        requireNoProgressGroups(grantedListing);

        assertEquals(0, listing.code(), listing.diagnostics());
        String stdout = listing.stdout().strip();
        assertTrue(stdout.startsWith("{\"schema\":\"protos.test.cases/v1\""), stdout);
        assertTrue(stdout.endsWith("]}"), stdout);
        assertEquals(DEFAULT_CASES, listing.refs().size(), stdout);
        assertTrue(stdout.contains("project/corpus/root:tests/MathTest.protos::"), stdout);
        assertFalse(stdout.contains("tests/Unregistered.protos"), stdout);
        assertFalse(stdout.contains("tests/unselected"), stdout);
        assertFalse(stdout.contains("tool017-stdout-line"), stdout);
        assertFalse(stdout.contains("[output]"), stdout);
        assertFalse(stdout.contains("Protos test tool bootstrap"), stdout);
        assertFalse(listing.stderr().contains("passed"), listing.diagnostics());
        requireNoProgressGroups(listing);
        assertFalse(listing.stdout().contains("[root/default/"), listing.diagnostics());
        assertFalse(listing.stderr().contains("[root/default/"), listing.diagnostics());
    }

    @Test
    void strictLiveReadOnlyFixturesSupportLibraryObservations() throws Exception {
        Path project = materializeProject("strict-observations");
        Path fixtures = project.resolve("tests/fixtures");
        Files.createDirectories(fixtures.resolve("nested"));
        Files.writeString(fixtures.resolve("nested/leaf.txt"), "nested-data\n");
        Path outside = Files.createDirectories(temp.resolve("strict-outside"));
        Path secret = Files.writeString(outside.resolve("secret.txt"), "outside-secret\n");
        Path sentinel = Files.writeString(temp.resolve("strict-sentinel.txt"), "sentinel\n");
        Files.createSymbolicLink(fixtures.resolve("outside-link"), outside);
        Files.createSymbolicLink(fixtures.resolve("dangling-link"), outside.resolve("missing"));
        Files.createSymbolicLink(fixtures.resolve("file-link"), sentinel);
        String guide = Files.readString(fixtures.resolve("guide.md"));
        var modified = Files.getLastModifiedTime(fixtures.resolve("data.txt"));

        for (String jobs : List.of("1", "4")) {
            Result result =
                    run("--project", project.toString(), "--group", "strict-fixtures",
                            "--fixtures", "tests/fixtures", "--jobs", jobs);
            requirePassed(result, 14);
            assertEquals("fixture-data\n", Files.readString(fixtures.resolve("data.txt")));
            assertEquals(guide, Files.readString(fixtures.resolve("guide.md")));
            assertEquals("nested-data\n", Files.readString(fixtures.resolve("nested/leaf.txt")));
            assertEquals(modified, Files.getLastModifiedTime(fixtures.resolve("data.txt")));
            assertEquals("outside-secret\n", Files.readString(secret));
            assertEquals("sentinel\n", Files.readString(sentinel));
            assertEquals(outside, Files.readSymbolicLink(fixtures.resolve("outside-link")));
            assertEquals(outside.resolve("missing"),
                    Files.readSymbolicLink(fixtures.resolve("dangling-link")));
            assertEquals(sentinel, Files.readSymbolicLink(fixtures.resolve("file-link")));
            for (String destination :
                    List.of("write-text.txt", "write-bytes.bin", "new-text.txt", "new-bytes.bin",
                            "made-dir", "made-tree", "replacement.md", "create.txt",
                            "create-new.txt", "copy.txt", "copy-tree")) {
                assertFalse(Files.exists(fixtures.resolve(destination),
                        java.nio.file.LinkOption.NOFOLLOW_LINKS), destination);
            }
        }
    }

    @Test
    void strictRootFixturesObserveProjectFilesThroughTheGrantedFilesystem() throws Exception {
        Path project = rootOnlyProject("strict-root", "strict-root", "1.0.0", """
                Test: import("std:test/test")
                Assertions: import("std:test/assertions")
                Files: import("std:io/files")
                Paths: import("std:io/paths")
                tests: Array(Test("observes the granted project root", (environment) => {
                    fs: environment.filesystem
                    Assertions.require(Files.metadata(fs, Path.relative()).value().kind == "directory")
                    Assertions.require(Files.isFile(fs, Paths.parse("package.toml")).value())
                    Assertions.require(Files.isFile(fs, Paths.parse("tests.toml")).value())
                    Assertions.require(Files.readAllText(
                        fs, Paths.parse("root-fixture.txt"), Encoding.UTF8
                    ).value() == "root fixture authority\\n")
                }))
                tests.freeze()
                """);
        Files.writeString(project.resolve("root-fixture.txt"), "root fixture authority\n");
        requirePassed(run("--project", project.toString(), "--fixtures", "."), 1);
    }

    @Test
    void strictExecutionRejectsSymbolicLinkGrantRootsBeforeCaseBodies() throws Exception {
        Path project = rootOnlyProject("strict-link-root", "strict-link-root", "1.0.0", """
                Test: import("std:test/test")
                tests: Array(Test("body must not execute", (environment) => {
                    environment.stdout.write(Encoding.UTF8.encode("strict-body-executed")).value()
                    Error().signal()
                }))
                tests.freeze()
                """);
        Files.createDirectories(project.resolve("fixtures"));
        Path fixtureAlias = project.resolve("fixture-alias");
        Files.createSymbolicLink(fixtureAlias, project.resolve("fixtures"));
        Path projectAlias = project.getParent().resolve("project-alias");
        Files.createSymbolicLink(projectAlias, project);
        Files.createDirectories(project.resolve("real/fixtures"));
        Files.createSymbolicLink(project.resolve("route"), project.resolve("real"));
        for (Result result :
                List.of(
                        run("--project", project.toString(), "--fixtures", "fixture-alias",
                                "--show-output"),
                        run("--project", projectAlias.toString(), "--fixtures", ".",
                                "--show-output"),
                        // I193: intermediate link indirection is rejected like a final one.
                        run("--project", project.toString(), "--fixtures", "route/fixtures",
                                "--show-output"),
                        // I193: a linked project anchor is rejected for descendant fixtures.
                        run("--project", projectAlias.toString(), "--fixtures", "fixtures",
                                "--show-output"),
                        run("--project", projectAlias.toString(), "--fixtures",
                                projectAlias.resolve("fixtures").toString(), "--show-output"))) {
            requireRejected(result);
            assertFalse(result.stdout().contains("strict-body-executed"), result.diagnostics());
            assertFalse(result.stderr().contains("strict-body-executed"), result.diagnostics());
        }
    }

    @Test
    void runsTheDefaultGroupFromOutsideTheProjectWithAbsoluteAndRelativeSelection()
            throws Exception {
        Path project = materializeProject("default");

        assertEquals(
                DEFAULT_CASES,
                DEFAULT_SOURCE_CASES.values().stream().mapToInt(Integer::intValue).sum());
        Map<String, Integer> groups = rootDefaultGroups(DEFAULT_SOURCE_CASES);

        Result sequential = run("--project", project.toString());
        requirePassed(sequential, DEFAULT_CASES);
        requireLineOnce(sequential, DEFAULT_CASES + " passed, 0 failed");
        requirePassedGroups(sequential, groups);

        Result parallel =
                run("--project", invocationRelative(project), "--group", "default", "--jobs", "4");
        requirePassed(parallel, DEFAULT_CASES);
        requireLineOnce(parallel, DEFAULT_CASES + " passed, 0 failed");
        requirePassedGroups(parallel, groups);
    }

    @Test
    void caseRefsDependOnlyOnPackageSourceAndTestName() throws Exception {
        Path first = materializeProject("relocated-a");
        Path second = materializeProject("relocated-b");

        Result firstListing = run("--project", first.toString(), "--list-cases");
        Result secondListing = run("--project", second.toString(), "--list-cases");

        assertEquals(0, firstListing.code(), firstListing.diagnostics());
        assertEquals(0, secondListing.code(), secondListing.diagnostics());
        assertEquals(firstListing.stdout(), secondListing.stdout());

        Result grouped =
                run("--project", first.toString(), "--group", "failing", "--list-cases");
        assertEquals(0, grouped.code(), grouped.diagnostics());
        assertEquals(2, grouped.refs().size(), grouped.diagnostics());
        for (String ref : grouped.refs()) {
            assertFalse(firstListing.refs().contains(ref), ref);
        }
    }

    @Test
    void fileDirectoryAndExactSelectionComposeOverRegisteredSources() throws Exception {
        Path project = materializeProject("selection");
        String root = project.toString();

        Result file =
                run(
                        "--project", root, "--file",
                        invocationRelative(project.resolve("tests/MathTest.protos")),
                        "--list-cases");
        assertEquals(0, file.code(), file.diagnostics());
        assertEquals(4, file.refs().size(), file.diagnostics());

        Result directory =
                run(
                        "--project", root, "--directory",
                        project.resolve("tests/render").toString(),
                        "--list-cases");
        assertEquals(0, directory.code(), directory.diagnostics());
        assertEquals(2, directory.refs().size(), directory.diagnostics());

        Result union =
                run(
                        "--project", root,
                        "--file", project.resolve("tests/MathTest.protos").toString(),
                        "--directory", project.resolve("tests/render").toString(),
                        "--list-cases");
        assertEquals(0, union.code(), union.diagnostics());
        assertEquals(6, union.refs().size(), union.diagnostics());

        String selected = file.refs().get(1);
        Result exact =
                run(
                        "--project", root,
                        "--file", project.resolve("tests/MathTest.protos").toString(),
                        "--case", selected);
        requirePassed(exact, 1);
        requirePassedGroups(exact, Map.of("root/default/tests/MathTest.protos", 1));

        Result fileRun =
                run("--project", root, "--file", project.resolve("tests/MathTest.protos").toString());
        requirePassed(fileRun, 4);
        requirePassedGroups(fileRun, Map.of("root/default/tests/MathTest.protos", 4));

        Result directoryRun =
                run("--project", root, "--directory", project.resolve("tests/render").toString());
        requirePassed(directoryRun, 2);
        requirePassedGroups(directoryRun, Map.of("root/default/tests/render/RenderTest.protos", 2));

        Result unionRun =
                run(
                        "--project", root,
                        "--file", project.resolve("tests/MathTest.protos").toString(),
                        "--directory", project.resolve("tests/render").toString());
        requirePassed(unionRun, 6);
        Map<String, Integer> unionGroups = new java.util.LinkedHashMap<>();
        unionGroups.put("root/default/tests/MathTest.protos", 4);
        unionGroups.put("root/default/tests/render/RenderTest.protos", 2);
        requirePassedGroups(unionRun, unionGroups);

        Result outsideSelectors =
                run(
                        "--project", root,
                        "--directory", project.resolve("tests/render").toString(),
                        "--case", selected);
        requireRejected(outsideSelectors);

        Result unregistered =
                run(
                        "--project", root,
                        "--file", project.resolve("tests/Unregistered.protos").toString());
        requireRejected(unregistered);

        Result otherGroupFile =
                run(
                        "--project", root,
                        "--file", project.resolve("tests/timing/TimingTest.protos").toString());
        requireRejected(otherGroupFile);
    }

    @Test
    void shardsPartitionTheSelectionDeterministicallyAndAcceptEmptyShards() throws Exception {
        Path project = materializeProject("shards");
        String root = project.toString();

        Set<String> union = new HashSet<>();
        int total = 0;
        for (int shard = 1; shard <= 3; shard++) {
            Result listing =
                    run(
                            "--project", root, "--shard-count", "3",
                            "--shard-run", Integer.toString(shard), "--list-cases");
            assertEquals(0, listing.code(), listing.diagnostics());
            Result again =
                    run(
                            "--project", root, "--shard-count", "3",
                            "--shard-run", Integer.toString(shard), "--list-cases");
            assertEquals(listing.stdout(), again.stdout());
            union.addAll(listing.refs());
            total += listing.refs().size();

            if (!listing.refs().isEmpty()) {
                Map<String, Integer> counts = inRegistrationOrder(sourceCounts(listing));
                assertEquals(
                        listing.refs().size(),
                        counts.values().stream().mapToInt(Integer::intValue).sum());
                Result executed =
                        run(
                                "--project", root, "--shard-count", "3",
                                "--shard-run", Integer.toString(shard));
                requirePassed(executed, listing.refs().size());
                requireLineOnce(executed, listing.refs().size() + " passed, 0 failed");
                requirePassedGroups(executed, rootDefaultGroups(counts));
            }
        }
        assertEquals(DEFAULT_CASES, total);
        assertEquals(DEFAULT_CASES, union.size());

        Result empty =
                run(
                        "--project", root, "--file",
                        project.resolve("tests/render/RenderTest.protos").toString(),
                        "--shard-count", "64", "--shard-run", "64");
        assertEquals(0, empty.code(), empty.diagnostics());
        assertTrue(empty.stderr().contains("0 passed, 0 failed"), empty.diagnostics());
        requireNoProgressGroups(empty);
    }

    @Test
    void failuresAndCapturedOutputArePresentedInLogicalOrder() throws Exception {
        Path project = materializeProject("failing");

        Result failing =
                run(
                        "--project", project.toString(), "--group", "failing",
                        "--show-output", "--jobs", "2");

        assertEquals(1, failing.code(), failing.diagnostics());
        assertTrue(failing.stderr().contains("1 passed, 1 failed"), failing.diagnostics());
        int pass = failing.stdout().indexOf("tool017-pass-output\\n");
        int fail = failing.stdout().indexOf("tool017-fail-output\\n");
        assertTrue(pass >= 0 && fail > pass, failing.diagnostics());
        assertEquals(
                List.of("root/failing/tests/failing/FailingTest.protos"),
                initialProgressGroups(failing),
                failing.diagnostics());
        requireLineOnce(failing, "[root/failing/tests/failing/FailingTest.protos] 0/2");
        requireLineOnce(failing, "[root/failing/tests/failing/FailingTest.protos] 2/2 failed=1");

        Result quiet = run("--project", project.toString(), "--group", "failing");
        assertEquals(1, quiet.code(), quiet.diagnostics());
        assertFalse(quiet.stdout().contains("[output]"), quiet.diagnostics());
        assertFalse(quiet.stdout().contains("tool017-pass-output"), quiet.diagnostics());
    }

    @Test
    void capturedStreamsStayIndependentAndEscaped() throws Exception {
        Path project = materializeProject("output");

        Result result =
                run(
                        "--project", project.toString(), "--file",
                        project.resolve("tests/OutputTest.protos").toString(),
                        "--show-output", "--jobs", "2");

        requirePassed(result, 2);
        String stdout = result.stdout();
        int stdoutHeader = stdout.indexOf(" stdout\n| tool017-stdout-line\\n\n");
        int stderrHeader = stdout.indexOf(" stderr\n| tool017-stderr-line\\n\n");
        assertTrue(stdoutHeader >= 0 && stderrHeader > stdoutHeader, result.diagnostics());
        assertTrue(stdout.contains("| \\x1b[31mred\\x1b[0m\\\\\\n"), result.diagnostics());
        for (String line : stdout.split("\n")) {
            assertTrue(
                    line.isEmpty()
                            || line.startsWith("[output] v1.")
                            || line.startsWith("| ")
                            || line.equals("Protos test tool bootstrap")
                            || line.equals("test"),
                    "unmarked presentation line: " + line);
        }
        assertFalse(stdout.contains("\u001b"), result.diagnostics());
        assertFalse(result.stderr().contains("tool017-stderr-line"), result.diagnostics());
    }

    @Test
    void timingAndFixturesAreGrantedOnlyExplicitly() throws Exception {
        Path project = materializeProject("grants");
        String root = project.toString();

        requirePassed(run("--project", root, "--group", "timing", "--allow-timing"), 1);
        Result ungrantedTiming = run("--project", root, "--group", "timing");
        assertEquals(1, ungrantedTiming.code(), ungrantedTiming.diagnostics());
        assertTrue(ungrantedTiming.stderr().contains("0 passed, 1 failed"), ungrantedTiming.diagnostics());

        Path fixtures = project.resolve("tests/fixtures");
        Path outside = Files.createDirectories(temp.resolve("grants-outside"));
        Files.writeString(outside.resolve("package.toml"), "outside\n");
        boolean linked = true;
        try {
            Files.createSymbolicLink(fixtures.resolve("outside-link"), outside);
        } catch (UnsupportedOperationException | java.io.IOException unsupported) {
            linked = false;
        }
        assumeTrue(linked, "symbolic links are unavailable");

        requirePassed(
                run("--project", root, "--group", "fixtures", "--fixtures", "tests/fixtures"),
                4);
        Result ungrantedFixtures = run("--project", root, "--group", "fixtures");
        assertEquals(1, ungrantedFixtures.code(), ungrantedFixtures.diagnostics());
        assertTrue(ungrantedFixtures.stderr().contains("0 passed, 4 failed"), ungrantedFixtures.diagnostics());
        assertFalse(Files.exists(fixtures.resolve("written.txt")));

        requireRejected(
                run("--project", root, "--group", "fixtures", "--fixtures", ".."));
        requireRejected(
                run(
                        "--project", root, "--group", "fixtures",
                        "--fixtures", "tests/fixtures/outside-link"));
        requireRejected(
                run("--project", root, "--group", "fixtures", "--fixtures", "missing"));
    }

    @Test
    void offlineRenderingPerformanceWorkloadReportsMeasuredPhases() throws Exception {
        Path project = materializeProject("performance");

        Result result =
                run(
                        "--project", project.toString(),
                        "--group", "performance",
                        "--allow-timing",
                        "--fixtures", "tests/fixtures",
                        "--show-output",
                        "--jobs", "1");

        requirePassed(result, 1);
        assertTrue(result.stdout().contains("markdown-parse-ns "), result.diagnostics());
        assertTrue(result.stdout().contains("html-render-ns "), result.diagnostics());
    }

    @Test
    void descriptorAndProjectFailuresNeverFallBackToTheRepository() throws Exception {
        Path project = materializeProject("failures");
        String root = project.toString();

        requireRejected(run("--project", temp.resolve("missing").toString()));
        requireRejected(run("--project", root, "--group", "unknown"));
        requireRejected(run("--project", root, "--group", "unselected"));
        requireRejected(run("--project", root, "--resource-catalog", "catalog.toml"));
        requireRejected(run("--project=" + root));
        requireRejected(run("--group", "default"));
        requireRejected(run("--allow-timing"));
        requireRejected(run("--allow-network"));
        requireRejected(run("--allow-resolver"));
        requireRejected(run("--fixtures", "tests/fixtures"));

        Path invalidDescriptor = materializeProject("invalid-descriptor");
        Files.writeString(
                invalidDescriptor.resolve("tests.toml"),
                Files.readString(invalidDescriptor.resolve("tests.toml"))
                        + "broken = [\"/absolute.protos\"]\n");
        requireRejected(run("--project", invalidDescriptor.toString()));

        Path missingSource = materializeProject("missing-source");
        Files.delete(missingSource.resolve("tests/failing/FailingTest.protos"));
        requireRejected(run("--project", missingSource.toString()));

        Path crossing = materializeProject("crossing");
        Files.writeString(
                crossing.resolve("tests.toml"),
                Files.readString(crossing.resolve("tests.toml"))
                        + "crossing = [\"libs/a/internal/Secret.protos\"]\n");
        requireRejected(run("--project", crossing.toString()));

        Path noDescriptor = materializeProject("no-descriptor");
        Files.delete(noDescriptor.resolve("tests.toml"));
        requireRejected(run("--project", noDescriptor.toString()));

        Path invalidLock = materializeProject("invalid-lock");
        Files.writeString(invalidLock.resolve("protos.lock"), "lock-format 1\n");
        // A host failure inside the lazy acquisition is contained: it is reported once with
        // its cause and fails the Tool as an ordinary configuration error, and the Tool
        // invocation still terminates and releases every acquired resource.
        Result lockFailure = run("--project", invalidLock.toString());
        requireRejected(lockFailure);
        assertTrue(lockFailure.stderr().contains("Test tool error: "), lockFailure.diagnostics());
        requirePassed(run("--project", root, "--file",
                project.resolve("tests/MathTest.protos").toString()), 4);
    }

    @Test
    void verifiedExternalDependencyResolvesThroughThePreparedPackagePlan() throws Exception {
        Path root = temp.resolve("mixed");
        Path project = Files.createDirectories(root.resolve("project"));
        Path external = Files.createDirectories(root.resolve("external-source"));
        Files.writeString(external.resolve("package.toml"), EXTERNAL_MANIFEST);
        Files.createDirectories(external.resolve("Api"));
        Files.writeString(external.resolve("Api/module.protos"), EXTERNAL_API);
        ProtosPackageContentIdentity content =
                contentIdentity(
                        Map.of(
                                "package.toml", EXTERNAL_MANIFEST,
                                "Api/module.protos", EXTERNAL_API));
        ProtosExactExternalPackageIdentity.Registry identity =
                new ProtosExactExternalPackageIdentity.Registry("external-a", "1.0.0", content);

        Files.writeString(project.resolve("package.toml"), MIXED_ROOT_MANIFEST);
        Files.writeString(project.resolve("protos.lock"), mixedLock(content));
        Files.writeString(
                project.resolve("tests.toml"),
                "test-manifest-version = 1\n\n[groups]\n"
                        + "default = [\"tests/ExternalTest.protos\"]\n");
        Files.createDirectories(project.resolve("tests"));
        Files.writeString(
                project.resolve("tests/ExternalTest.protos"),
                """
                Assertions: import("std:test/assertions")
                Test: import("std:test/test")
                Api: import("dep:reg/Api")

                declarationHadTiming: context.hasSlot("timing") || context.hasSlot("environment")
                declarationHadNetwork: context.hasSlot("network") || context.hasSlot("resolver")

                tests: Array(
                    Test("reads the verified external dependency", () => {
                        Assertions.require(Api.value == "external-module")
                        Assertions.require(Api.ambient == false)
                        Assertions.require(declarationHadNetwork == false)
                    }),
                    Test("declaration and imports receive no Timing", (environment) => {
                        Assertions.require(declarationHadTiming == false)
                        Assertions.require(environment.hasSlot("timing"))
                        Assertions.require(Integer.recognizes(environment.timing.monotonicNanoseconds()))
                    }),
                    Test("external dependency private sources stay private", () => {
                        rejected: false
                        Error.handle(
                            () => {
                                import("dep:reg/Api/module")
                                null
                            },
                            (error) => {
                                rejected = true
                                null
                            }
                        )
                        Assertions.require(rejected)
                    })
                )
                tests.freeze()
                """);
        assumeSecureConfinement(project);

        ProtosLocalExactPackageMaterializationProvider provider =
                new ProtosLocalExactPackageMaterializationProvider(root.resolve("store"));
        Path selectedRoot = provider.locationFor(identity);
        copyTree(external, selectedRoot);
        assumeSecureConfinement(selectedRoot);

        ProtosCli cli = new ProtosCli(ignored -> provider);
        requirePassed(
                run(cli, "--project", project.toString(), "--jobs", "2", "--allow-timing"), 3);
        Result ungranted = run(cli, "--project", project.toString());
        assertEquals(1, ungranted.code(), ungranted.diagnostics());
        assertTrue(ungranted.stderr().contains("2 passed, 1 failed"), ungranted.diagnostics());
        // Granted Network and Resolver reach no dependency module or declaration.
        requirePassed(
                run(
                        cli, "--project", project.toString(), "--allow-timing",
                        "--allow-network", "--allow-resolver"),
                3);

        Files.writeString(
                selectedRoot.resolve("Api/module.protos"), "this.value: \"tampered\"\n");
        requireRejected(run(cli, "--project", project.toString(), "--allow-timing"));
    }

    @Test
    void declarationAuthorityIsIdenticalInEveryModeAndGrantsReachOnlyTheBody() throws Exception {
        Path project = materializeProject("authority");
        String root = project.toString();

        Result listing =
                run(
                        "--project", root, "--group", "authority", "--list-cases",
                        "--allow-timing", "--fixtures", "tests/fixtures",
                        "--allow-network", "--allow-resolver");
        assertEquals(0, listing.code(), listing.diagnostics());
        assertEquals(1, listing.refs().size(), listing.diagnostics());

        Result ungranted = run("--project", root, "--group", "authority", "--show-output");
        requirePassed(ungranted, 1);
        Result granted =
                run(
                        "--project", root, "--group", "authority", "--show-output",
                        "--allow-timing", "--fixtures", "tests/fixtures");
        requirePassed(granted, 1);
        Result networkOnly =
                run("--project", root, "--group", "authority", "--show-output", "--allow-network");
        requirePassed(networkOnly, 1);
        Result resolverOnly =
                run("--project", root, "--group", "authority", "--show-output", "--allow-resolver");
        requirePassed(resolverOnly, 1);
        Result everything =
                run(
                        "--project", root, "--group", "authority", "--show-output",
                        "--allow-resolver", "--allow-timing", "--fixtures", "tests/fixtures",
                        "--allow-network");
        requirePassed(everything, 1);

        for (Result result : List.of(ungranted, granted, networkOnly, resolverOnly, everything)) {
            assertTrue(
                    result.stdout().contains("| declaration 000000000000000\\n"),
                    result.diagnostics());
            assertTrue(result.stdout().contains("| helper 0000000000\\n"), result.diagnostics());
            assertTrue(result.stdout().contains("| actor 00000\\n"), result.diagnostics());
        }
        assertTrue(ungranted.stdout().contains("| body 0000\\n"), ungranted.diagnostics());
        assertFalse(ungranted.stdout().contains("| passed"), ungranted.diagnostics());
        assertFalse(ungranted.stdout().contains("| network"), ungranted.diagnostics());
        assertFalse(ungranted.stdout().contains("| resolver"), ungranted.diagnostics());
        assertTrue(granted.stdout().contains("| body 1100\\n"), granted.diagnostics());
        assertTrue(granted.stdout().contains("| passed 1\\n"), granted.diagnostics());
        assertFalse(granted.stdout().contains("| network"), granted.diagnostics());

        // Each grant is published alone and proven authentic by a real operation.
        assertTrue(networkOnly.stdout().contains("| body 0010\\n"), networkOnly.diagnostics());
        assertTrue(networkOnly.stdout().contains("| network 1\\n"), networkOnly.diagnostics());
        assertFalse(networkOnly.stdout().contains("| resolver"), networkOnly.diagnostics());
        assertTrue(resolverOnly.stdout().contains("| body 0001\\n"), resolverOnly.diagnostics());
        assertTrue(resolverOnly.stdout().contains("| resolver 1\\n"), resolverOnly.diagnostics());
        assertFalse(resolverOnly.stdout().contains("| network"), resolverOnly.diagnostics());
        assertTrue(everything.stdout().contains("| body 1111\\n"), everything.diagnostics());
        assertTrue(everything.stdout().contains("| network 1\\n"), everything.diagnostics());
        assertTrue(everything.stdout().contains("| resolver 1\\n"), everything.diagnostics());
    }

    @Test
    void networkAndResolverGrantsAreIndependentAndCaseLocal() throws Exception {
        Path project = materializeProject("network");
        String root = project.toString();

        // No grants: every Case needing a capability fails; nothing is provisioned implicitly.
        Result noNetwork = run("--project", root, "--group", "network");
        assertEquals(1, noNetwork.code(), noNetwork.diagnostics());
        assertTrue(noNetwork.stderr().contains("0 passed, 6 failed"), noNetwork.diagnostics());
        Result noResolver = run("--project", root, "--group", "resolver");
        assertEquals(1, noResolver.code(), noResolver.diagnostics());
        assertTrue(noResolver.stderr().contains("0 passed, 4 failed"), noResolver.diagnostics());

        // Network only: real loopback TCP, sequentially and with parallel Cases.
        requirePassed(run("--project", root, "--group", "network", "--allow-network"), 6);
        requirePassed(
                run("--project", root, "--group", "network", "--allow-network", "--jobs", "4"), 6);
        // The Network grant never implies a Resolver.
        Result resolverWithNetwork =
                run("--project", root, "--group", "resolver", "--allow-network");
        assertEquals(1, resolverWithNetwork.code(), resolverWithNetwork.diagnostics());
        assertTrue(
                resolverWithNetwork.stderr().contains("0 passed, 4 failed"),
                resolverWithNetwork.diagnostics());

        // Resolver only: local resolution works without a Network grant.
        requirePassed(run("--project", root, "--group", "resolver", "--allow-resolver"), 4);
        Result networkWithResolver =
                run("--project", root, "--group", "network", "--allow-resolver");
        assertEquals(1, networkWithResolver.code(), networkWithResolver.diagnostics());
        assertTrue(
                networkWithResolver.stderr().contains("0 passed, 6 failed"),
                networkWithResolver.diagnostics());

        // Both: independent capabilities together, sequential and concurrent Cases, in either
        // option order and composed with Timing.
        requirePassed(
                run(
                        "--project", root, "--group", "network-resolver",
                        "--allow-network", "--allow-resolver"),
                4);
        requirePassed(
                run(
                        "--allow-resolver", "--project", root, "--group", "network-resolver",
                        "--allow-network", "--allow-timing", "--jobs", "4"),
                4);
        Result partial =
                run("--project", root, "--group", "network-resolver", "--allow-network");
        assertEquals(1, partial.code(), partial.diagnostics());
        assertTrue(partial.stderr().contains("0 passed, 4 failed"), partial.diagnostics());

        // A failed assertion after acquiring resources fails only its own Case; the shared host
        // keeps serving the next Case.
        for (String jobs : List.of("1", "2")) {
            Result failing =
                    run(
                            "--project", root, "--group", "network-failing", "--jobs", jobs,
                            "--allow-network", "--allow-resolver");
            assertEquals(1, failing.code(), failing.diagnostics());
            assertTrue(failing.stderr().contains("1 passed, 1 failed"), failing.diagnostics());
        }

        // The same CLI instance keeps working after Cases terminated with live resources.
        ProtosCli cli = new ProtosCli();
        requirePassed(run(cli, "--project", root, "--group", "network", "--allow-network"), 6);
        requirePassed(run(cli, "--project", root, "--group", "network", "--allow-network"), 6);

        // Grant spellings consumed as literal selected values never grant and never select the
        // repository.
        for (String[] arguments :
                List.of(
                        new String[] {"--project", "--allow-network"},
                        new String[] {"--project", "--allow-resolver"},
                        new String[] {"--project", "--allow-network=yes"},
                        new String[] {"--project", "--allow-resolver=yes"},
                        new String[] {"--project", root, "--group", "--allow-network"},
                        new String[] {"--project", root, "--fixtures", "--allow-resolver"})) {
            Result result = run(arguments);
            requireRejected(result);
            assertFalse(result.stdout().contains("protos/corpus/"), result.diagnostics());
        }
        Result literalFile =
                run(
                        "--project", root, "--file", "--allow-network", "--group", "network",
                        "--list-cases");
        assertFalse(literalFile.stdout().contains("protos/corpus/"), literalFile.diagnostics());
        assertFalse(
                literalFile.stdout().contains("Protos test tool bootstrap"),
                literalFile.diagnostics());
    }

    @Test
    void opaquePackageIdsUseTheCanonicalProjectCorpusEncoding() throws Exception {
        Path project = rootOnlyProject("opaque", "Org Example/Site", "1.0.0", IDENTITY_TESTS);

        Result listing = run("--project", project.toString(), "--list-cases");
        assertEquals(0, listing.code(), listing.diagnostics());
        String encoded =
                "project/corpus/0/"
                        + HexFormat.of()
                                .formatHex("Org Example/Site".getBytes(StandardCharsets.UTF_8));
        assertTrue(
                listing.stdout().contains(encoded + ":tests/IdentityTest.protos::alpha"),
                listing.diagnostics());
        Result executed = run("--project", project.toString());
        requirePassed(executed, 2);
        requirePassedGroups(
                executed, Map.of("Org%20Example%2fSite/default/tests/IdentityTest.protos", 2));
    }

    @Test
    void progressIsPresentedPerSourceWithoutBecomingAnExecutionAuthority() throws Exception {
        Path project = rootOnlyProject("per-source", "progress-site", "1.0.0", IDENTITY_TESTS);
        Files.delete(project.resolve("tests/IdentityTest.protos"));
        Files.writeString(
                project.resolve("tests.toml"),
                "test-manifest-version = 1\n\n[groups]\n"
                        + "default = [\"tests/a/SameTest.protos\", \"tests/b/SameTest.protos\", "
                        + "\"tests/OtherTest.protos\"]\n");
        Files.createDirectories(project.resolve("tests/a"));
        Files.createDirectories(project.resolve("tests/b"));
        Files.writeString(
                project.resolve("tests/a/SameTest.protos"),
                """
                Test: import("std:test/test")

                tests: Array(
                    Test("first", () => null),
                    Test("second", () => {
                        Error().signal()
                    })
                )
                tests.freeze()
                """);
        Files.writeString(
                project.resolve("tests/b/SameTest.protos"),
                """
                Test: import("std:test/test")

                tests: Array(
                    Test("first", () => null),
                    Test("second", () => null)
                )
                tests.freeze()
                """);
        Files.writeString(
                project.resolve("tests/OtherTest.protos"),
                """
                Test: import("std:test/test")

                tests: Array(
                    Test("only", () => null)
                )
                tests.freeze()
                """);

        Result listing = run("--project", project.toString(), "--list-cases");
        assertEquals(0, listing.code(), listing.diagnostics());
        String failingDisplay = null;
        for (String display : refsByDisplay(listing).keySet()) {
            if (display.endsWith(":tests/a/SameTest.protos::second")) {
                failingDisplay = display;
            }
        }
        assertTrue(failingDisplay != null, listing.diagnostics());

        Result result = run("--project", project.toString(), "--jobs", "3");

        assertEquals(1, result.code(), result.diagnostics());
        requireLineOnce(result, "4 passed, 1 failed");
        String a = "[progress-site/default/tests/a/SameTest.protos]";
        String b = "[progress-site/default/tests/b/SameTest.protos]";
        String other = "[progress-site/default/tests/OtherTest.protos]";
        assertEquals(
                List.of(
                        "progress-site/default/tests/a/SameTest.protos",
                        "progress-site/default/tests/b/SameTest.protos",
                        "progress-site/default/tests/OtherTest.protos"),
                initialProgressGroups(result),
                result.diagnostics());
        requireLineOnce(result, a + " 0/2");
        requireLineOnce(result, b + " 0/2");
        requireLineOnce(result, other + " 0/1");
        requireLineOnce(result, a + " 2/2 failed=1");
        requireLineOnce(result, b + " 2/2 passed");
        requireLineOnce(result, other + " 1/1 passed");
        requireLineOnce(result, a + " FAIL " + failingDisplay);
        for (String line : lines(result.stderr())) {
            assertFalse(line.startsWith(b + " FAIL"), result.diagnostics());
            assertFalse(line.startsWith(b + " INFRA"), result.diagnostics());
            assertFalse(line.startsWith(other + " FAIL"), result.diagnostics());
            assertFalse(line.startsWith(other + " INFRA"), result.diagnostics());
        }
    }

    @Test
    void externalCaseRefsSurviveVersionChangesGroupMovesAndReordering() throws Exception {
        Path first = rootOnlyProject("version-1", "Org Example/Site", "1.0.0", IDENTITY_TESTS);
        Path second = rootOnlyProject("version-2", "Org Example/Site", "2.0.0", IDENTITY_TESTS);
        Result firstListing = run("--project", first.toString(), "--list-cases");
        Result secondListing = run("--project", second.toString(), "--list-cases");
        assertEquals(0, firstListing.code(), firstListing.diagnostics());
        assertEquals(0, secondListing.code(), secondListing.diagnostics());
        assertEquals(firstListing.refs(), secondListing.refs());

        Path reordered =
                rootOnlyProject(
                        "reordered",
                        "Org Example/Site",
                        "1.0.0",
                        IDENTITY_TESTS.replace(
                                "    Test(\"alpha\", () => null),\n    Test(\"beta\", () => null)",
                                "    Test(\"beta\", () => null),\n    Test(\"alpha\", () => null)"));
        Result reorderedListing = run("--project", reordered.toString(), "--list-cases");
        assertEquals(0, reorderedListing.code(), reorderedListing.diagnostics());
        assertEquals(new HashSet<>(firstListing.refs()), new HashSet<>(reorderedListing.refs()));
        assertNotEquals(firstListing.refs(), reorderedListing.refs());

        Path moved = materializeProject("group-move");
        Map<String, String> before =
                refsByDisplay(run("--project", moved.toString(), "--list-cases"));
        String descriptor = Files.readString(moved.resolve("tests.toml"));
        Files.writeString(
                moved.resolve("tests.toml"),
                descriptor.replace("    \"tests/MathTest.protos\",\n", "")
                        + "math = [\"tests/MathTest.protos\"]\n");
        Map<String, String> after =
                refsByDisplay(run("--project", moved.toString(), "--group", "math", "--list-cases"));
        assertEquals(4, after.size(), after.toString());
        for (Map.Entry<String, String> entry : after.entrySet()) {
            assertEquals(before.get(entry.getKey()), entry.getValue(), entry.getKey());
        }
    }

    @Test
    void repositoryCaseRefsAreUnchanged() throws Exception {
        Result listing =
                run(
                        "--file",
                        "protos/tests/conformance/library/test/test-invocation.protos",
                        "--list-cases");
        assertEquals(0, listing.code(), listing.diagnostics());
        assertEquals(
                "v1.5b5b2270726f746f732f636f727075732f636f6e666f726d616e6365222c226c6962726172792f"
                        + "746573742f746573742d696e766f636174696f6e2e70726f746f73225d2c2254657374"
                        + "20696e766f636174696f6e2072657475726e7320657861637420726573756c74225d",
                refsByDisplay(listing)
                        .get(
                                "protos/corpus/conformance:library/test/test-invocation.protos"
                                        + "::Test invocation returns exact result"),
                listing.diagnostics());

        int selected = listing.refs().size();
        Result executed =
                run("--file", "protos/tests/conformance/library/test/test-invocation.protos");
        requirePassed(executed, selected);
        requireLineOnce(executed, "[conformance/standard-library/test] 0/" + selected);
        requireLineOnce(
                executed,
                "[conformance/standard-library/test] " + selected + "/" + selected + " passed");
        for (String line : lines(executed.stderr())) {
            if (PROGRESS_LINE.matcher(line).matches()) {
                assertFalse(line.contains("/default/"), executed.diagnostics());
                assertFalse(line.startsWith("[protos/"), executed.diagnostics());
            }
        }
    }

    @Test
    void emptySelectionsFailButValidEmptyShardsSucceed() throws Exception {
        Path project = materializeProject("empty");
        String root = project.toString();

        requireRejected(run("--project", root, "--group", "empty"));
        requireRejected(run("--project", root, "--group", "empty", "--list-cases"));

        // One Case across eight shards: the deterministic partition leaves seven empty shards.
        String emptyRun = null;
        int populated = 0;
        for (int shard = 1; shard <= 8; shard++) {
            Result listing =
                    run("--project", root, "--group", "timing", "--fixtures", "tests/fixtures", "--list-cases",
                            "--shard-count", "8", "--shard-run", Integer.toString(shard));
            assertEquals(0, listing.code(), listing.diagnostics());
            if (listing.refs().isEmpty()) {
                emptyRun = Integer.toString(shard);
            } else {
                populated++;
            }
        }
        assertEquals(1, populated);
        assertTrue(emptyRun != null);
        Result emptyShard =
                run("--project", root, "--group", "timing", "--fixtures", "tests/fixtures", "--allow-timing",
                        "--shard-count", "8", "--shard-run", emptyRun);
        assertEquals(0, emptyShard.code(), emptyShard.diagnostics());
        assertTrue(emptyShard.stderr().contains("0 passed, 0 failed"), emptyShard.diagnostics());
        requireNoProgressGroups(emptyShard);
        assertTrue(emptyShard.stdout().contains("Protos test tool bootstrap"), emptyShard.diagnostics());

        // A valid empty shard with Network and Resolver grants succeeds without executing (and
        // therefore without provisioning) any Case.
        Result grantedEmptyShard =
                run("--project", root, "--group", "timing", "--allow-network", "--allow-resolver",
                        "--shard-count", "8", "--shard-run", emptyRun);
        assertEquals(0, grantedEmptyShard.code(), grantedEmptyShard.diagnostics());
        assertTrue(
                grantedEmptyShard.stderr().contains("0 passed, 0 failed"),
                grantedEmptyShard.diagnostics());
        requireNoProgressGroups(grantedEmptyShard);
        requireRejected(
                run("--project", root, "--group", "empty", "--allow-network", "--allow-resolver"));
    }

    @Test
    void invalidProjectOptionSyntaxNeverSelectsTheRepository() throws Exception {
        Path project = materializeProject("syntax");
        String root = project.toString();

        for (String[] arguments :
                List.of(
                        new String[] {"--project=" + root},
                        new String[] {"--project"},
                        new String[] {"--project", ""},
                        new String[] {"--project", root, "--project", root},
                        new String[] {"--project", root, "--group=default"},
                        new String[] {"--project", root, "--allow-timing=yes"},
                        new String[] {"--project", root, "--fixtures=tests/fixtures"},
                        new String[] {"--show-output=yes"},
                        new String[] {"--group", "default", "--list-cases"},
                        new String[] {"--allow-timing", "--list-cases"},
                        new String[] {"--fixtures", "tests/fixtures", "--list-cases"},
                        new String[] {"--allow-network", "--list-cases"},
                        new String[] {"--allow-resolver", "--list-cases"},
                        new String[] {"--allow-network", "--allow-resolver"},
                        new String[] {"--project", root, "--allow-network=yes"},
                        new String[] {"--project", root, "--allow-network="},
                        new String[] {"--project", root, "--allow-resolver=yes"},
                        new String[] {"--project", root, "--allow-resolver="},
                        new String[] {"--project", root, "--allow-network", "--allow-network"},
                        new String[] {"--project", root, "--allow-resolver", "--allow-resolver"},
                        new String[] {"--allow-network=", "--list-cases"},
                        new String[] {"--allow-resolver=yes", "--list-cases"})) {
            Result result = run(arguments);
            requireRejected(result);
            assertFalse(result.stdout().contains("protos/corpus/"), result.diagnostics());
        }
    }

    private static String mixedLock(ProtosPackageContentIdentity content) {
        return "lock-format 1\n"
                + "resolver-version 1\n"
                + "resolution-input protos-resolution-input-v1 "
                + "sha256:"
                + "6f2526d30fdc07e44c319bdb194eb0e7fafadcd61768eb36fc13917abf2fc2c5\n"
                + "\n"
                + "root workspace \"root\"\n"
                + "registry-node registry \"external-a\" \"1.0.0\" "
                + "locator \"pkg\" authority \"public\" content "
                + content.method()
                + " "
                + content.algorithm()
                + ":"
                + content.hex()
                + "\n"
                + "dependency workspace \"root\" alias \"reg\" "
                + "target registry \"external-a\" \"1.0.0\"\n";
    }

    /** Independent small-tree oracle of the frozen protos-package-tree-v2 framing. */
    private static ProtosPackageContentIdentity contentIdentity(Map<String, String> files)
            throws Exception {
        TreeMap<String, String> ordered = new TreeMap<>(files);
        ByteArrayOutputStream canonical = new ByteArrayOutputStream();
        canonical.writeBytes("protos-package-tree-v2\0".getBytes(StandardCharsets.US_ASCII));
        for (Map.Entry<String, String> entry : ordered.entrySet()) {
            byte[] name = entry.getKey().getBytes(StandardCharsets.US_ASCII);
            byte[] bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
            canonical.write(0x01);
            writeVaruint(canonical, name.length);
            canonical.writeBytes(name);
            writeVaruint(canonical, bytes.length);
            canonical.writeBytes(bytes);
        }
        canonical.write(0x00);
        return new ProtosPackageContentIdentity(
                "protos-package-tree-v2",
                "sha256",
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(canonical.toByteArray())));
    }

    private static void writeVaruint(ByteArrayOutputStream out, int value) {
        int remaining = value;
        do {
            int low = remaining & 0x7f;
            remaining >>>= 7;
            out.write(remaining == 0 ? low : low | 0x80);
        } while (remaining != 0);
    }

    private static void copyTree(Path source, Path target) throws Exception {
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path current : paths.toList()) {
                Path destination = target.resolve(source.relativize(current).toString());
                if (Files.isDirectory(current)) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(current, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void assumeSecureConfinement(Path root) throws Exception {
        try (ProtosNioReadOnlyTreeFilesystemBackend backend =
                new ProtosNioReadOnlyTreeFilesystemBackend(root)) {
            assumeTrue(
                    backend.secureConfinementAvailable(),
                    "host provider has no SecureDirectoryStream");
        }
    }
}
