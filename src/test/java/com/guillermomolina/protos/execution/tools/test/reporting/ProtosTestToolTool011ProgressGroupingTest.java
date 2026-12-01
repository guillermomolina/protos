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
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.cli.ProtosCli;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * TOOL011 repository progress grouping owned by RepositorySuite, projected by Main. TOOL012
 * toml-official subdivision is covered by {@link ProtosTestToolTool012TomlOfficialProgressGroupingTest}.
 */
final class ProtosTestToolTool011ProgressGroupingTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "test");
    private static final Path MAIN = TOOL_ROOT.resolve("Main.protos");
    private static final Path CONFORMANCE = Path.of("protos", "tests", "conformance");
    private static final Path CONFORMANCE_MANIFEST = CONFORMANCE.resolve("manifest.tsv");

    private static final String PRELUDE =
            "SuiteGraph: import(\"./SuiteGraph.protos\")\n"
                    + "RepositorySuite: import(\"./RepositorySuite.protos\")\n"
                    + "Arrays: import(\"std:collections/array\")\n"
                    + "leaves: SuiteGraph.flattenLeaves(RepositorySuite.root)\n"
                    + "conformance: Arrays.filter(leaves, (leaf) => leaf.id == \"protos/conformance\")[0]\n";

    private static final String XML_OFFICIAL = "conformance/standard-library/xml-official";

    private static final String TOML_OFFICIAL = "conformance/standard-library/toml-official";

    /** Selector used where only the casePath matters; TOOL012 subdivides toml-official by it. */
    private static final String SELECTOR = "invalid/tool011/case";

    /** Conformance groups independent of retained Cases (TOOL012 toml-official is not). */
    private static final List<String> CONFORMANCE_GROUPS =
            List.of(
                    "conformance/values",
                    "conformance/object-model",
                    "conformance/control-concurrency",
                    "conformance/io",
                    "conformance/standard-library/toml",
                    "conformance/standard-library/markdown",
                    "conformance/standard-library/xml",
                    "conformance/standard-library/collections",
                    "conformance/standard-library/data-text-test",
                    "conformance/language-surface",
                    "conformance/regression-maturity");

    /** Every accepted current non-library first casePath component and its owning group. */
    private static final Map<String, String> CONFORMANCE_ROOTS = conformanceRoots();

    private static final Map<String, String> ORDINARY_LEAF_GROUPS = ordinaryLeafGroups();

    private static final String VALUES_SOURCE = "boolean/lazy-binary.protos";
    private static final String CONTROL_SOURCE = "error/fail.protos";
    private static final String URI_SOURCE = "uri/parse.protos";

    private static final Pattern LISTED_CASE =
            Pattern.compile("\\{\"ref\":\"(v1\\.[0-9a-f]+)\",\"display\":\"([^\"]*)\"\\}");
    private static final Pattern GROUP_START = Pattern.compile("^\\[([^\\]]+)\\] 0/(\\d+)$");
    private static final Pattern GROUP_LINE = Pattern.compile("^\\[([^\\]]+)\\] .*$");

    @Test
    void mainHasNoPositionalPhaseMappingOrMainGroup() throws Exception {
        String main = Files.readString(MAIN, StandardCharsets.UTF_8);

        assertFalse(main.contains("phaseNames"));
        assertFalse(main.contains("phaseName:"));
        assertFalse(main.contains("\"main\""));
        for (String historical :
                List.of(
                        "\"uri\"",
                        "\"csv\"",
                        "\"math-integer\"",
                        "\"crypto-sha256\"",
                        "\"package-tool-version\"",
                        "\"process-snapshot\"",
                        "\"actor\"")) {
            assertFalse(main.contains(historical), historical);
        }
        assertTrue(main.contains("RepositorySuite.progressGroupAssignment(suite.leaf, suiteCaseKeys)"));
        assertTrue(main.contains(".caseGroupIndexes[cursor]"));
        assertTrue(main.contains("Manifest.casePath(spec)"));
        assertTrue(main.contains("CasePlan.selector(retainedCase)"));

        // Grouping is a projection over the final retained Logical Cases and
        // never runs on the --list-cases path.
        int requireComplete = main.indexOf("CaseSelection.requireComplete(caseSelection)");
        int listOnly = main.indexOf("if(listCases) {");
        int executing = main.indexOf("listCases.ifFalse(");
        int grouping = main.indexOf("RepositorySuite.progressGroupAssignment(");
        int progressStart = main.indexOf("startProgress(", grouping);
        int scheduler = main.indexOf("logicalCompletions:");
        assertTrue(requireComplete >= 0);
        assertTrue(listOnly > requireComplete);
        assertTrue(executing > listOnly);
        assertTrue(grouping > executing);
        assertTrue(progressStart > grouping);
        assertTrue(scheduler > progressStart);
        assertEquals(1, occurrences(main, "RepositorySuite.progressGroupAssignment("));
        assertEquals(0, occurrences(main, "RepositorySuite.progressGroupNames("));

        // Failure attribution targets the Case's progress group, not its suite.
        assertTrue(main.contains("groupObservers[targetGroupIndex]("));
        assertTrue(main.contains("groupInfrastructureFailed[targetGroupIndex] = true"));
    }

    @Test
    void repositoryLeavesPresentExactConformanceAndSuiteIdDerivedGroups() throws Exception {
        ProtosArrayValue pairs =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        completed(
                                PRELUDE
                                        + "Arrays.map(leaves, (leaf) => "
                                        + "Array(leaf.id, RepositorySuite.progressGroupNames(leaf, Array())))"));

        Map<String, List<String>> actual = leafGroups(pairs);
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("protos/conformance", CONFORMANCE_GROUPS);
        ORDINARY_LEAF_GROUPS.forEach((id, name) -> expected.put(id, emptyPlanGroups(id, name)));

        assertEquals(expected, actual);
        // LIB025: the subdivided HTTP leaf presents no group without retained Cases.
        assertEquals(42, actual.values().stream().mapToInt(List::size).sum());
    }

    @Test
    void progressGroupsFollowLeafIdentityRatherThanPosition() throws Exception {
        ProtosArrayValue pairs =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        completed(
                                PRELUDE
                                        + "reversed: Array()\n"
                                        + "leaves.each((leaf) => {\n"
                                        + "    reversed = Array(leaf, ...reversed)\n"
                                        + "})\n"
                                        + "detached: SuiteGraph.leaf(\"protos/actor\", "
                                        + "\"protos/corpus/actor\", \"protos/test/actor\")\n"
                                        + "Arrays.map(Array(detached, ...reversed), (leaf) => "
                                        + "Array(leaf.id, RepositorySuite.progressGroupNames(leaf, Array())))"));

        assertEquals(34, pairs.indexedSize());
        List<String> order = new ArrayList<>();
        for (int index = 0; index < 34; index++) {
            ProtosArrayValue pair = arrayAt(pairs, index);
            String id = stringAt(pair, 0);
            List<String> names = strings(arrayAt(pair, 1));
            order.add(id);
            if (id.equals("protos/conformance")) {
                assertEquals(CONFORMANCE_GROUPS, names);
            } else {
                assertEquals(emptyPlanGroups(id, ORDINARY_LEAF_GROUPS.get(id)), names, id);
            }
        }
        assertEquals("protos/actor", order.get(0));
        assertEquals("protos/library/ffi", order.get(1));
        assertEquals("protos/package-tool/project-projection", order.get(2));
        assertEquals("protos/conformance", order.get(33));
    }

    @Test
    void everyCurrentConformanceRootAndManifestPathClassifiesExactly() throws Exception {
        List<String> paths = new ArrayList<>();
        for (String root : CONFORMANCE_ROOTS.keySet()) {
            paths.add(root + "/tool011.protos");
        }
        paths.add("library/collections/tool011.protos");
        paths.add("library/collections/nested/tool011.protos");
        paths.add("library/json/tool011.protos");
        paths.add("library/xml/tool011.protos");
        paths.add("library/xml/parser-positive.protos");
        paths.add("library/xml/resource-limits.protos");
        paths.add("library/xml/official/suite/accept-00.protos");
        paths.add("library/xml/official/suite/reject-03.protos");
        paths.add("library/xml/official/suite/profile-reject-26.protos");
        paths.add("library/text/tool011.protos");
        paths.add("library/test/nested/tool011.protos");
        paths.add("library/toml/tool011.protos");
        paths.add("library/toml/official/tool011.protos");
        paths.add("library/toml/official/suite/tool011.protos");
        paths.add("library/markdown/tool011.protos");
        paths.add("library/markdown/official/suite/tool011.protos");
        paths.add("library/html/tool011.protos");
        paths.add("library/html/construction.protos");
        int synthetic = paths.size();

        for (String line : Files.readAllLines(CONFORMANCE_MANIFEST, StandardCharsets.UTF_8)) {
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            paths.add(line.substring(0, line.indexOf('\t')));
        }
        assertTrue(paths.size() > synthetic);

        StringBuilder literal = new StringBuilder("Array(");
        for (int index = 0; index < paths.size(); index++) {
            if (index > 0) {
                literal.append(", ");
            }
            literal.append('"').append(paths.get(index)).append('"');
        }
        literal.append(')');

        ProtosArrayValue names =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        completed(
                                PRELUDE
                                        + "Arrays.map("
                                        + literal
                                        + ", (path) => RepositorySuite.progressGroupName("
                                        + "conformance, path, \""
                                        + SELECTOR
                                        + "\"))"));

        assertEquals(paths.size(), names.indexedSize());
        Set<String> observedGroups = new LinkedHashSet<>();
        for (int index = 0; index < paths.size(); index++) {
            String path = paths.get(index);
            String expected = expectedConformanceGroup(path);
            assertNotNull(expected, () -> "unclassified current conformance root: " + path);
            assertEquals(expected, stringAt(names, index), path);
            observedGroups.add(expected);
        }
        Set<String> expectedGroups = new LinkedHashSet<>(CONFORMANCE_GROUPS);
        expectedGroups.add(TOML_OFFICIAL + "/invalid/tool011");
        expectedGroups.add(
                "conformance/standard-library/markdown-official/invalid/tool011");
        expectedGroups.add(XML_OFFICIAL + "/accept-00");
        expectedGroups.add(XML_OFFICIAL + "/reject-03");
        expectedGroups.add(XML_OFFICIAL + "/profile-reject-26");
        for (String path : paths.subList(synthetic, paths.size())) {
            if (path.substring(0, path.lastIndexOf('/')).equals("library/xml/official/suite")) {
                expectedGroups.add(expectedConformanceGroup(path));
            }
        }
        assertEquals(expectedGroups, observedGroups);
    }

    @Test
    void xmlSourceGroupsPreserveSelectedOrderAndAssignmentIndexes() throws Exception {
        ProtosArrayValue result =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        completed(
                                PRELUDE
                                        + """
                                        keys: Array(
                                            Array("library/xml/official/suite/reject-03.protos", "catalog/first"),
                                            Array("library/xml/official/suite/accept-00.protos", "catalog/first"),
                                            Array("library/xml/official/suite/reject-03.protos", "different/deep/catalog/second"),
                                            Array("library/xml/official/suite/profile-reject-26.protos", "flat"),
                                            Array("library/xml/parser-positive.protos", "xml/parse"),
                                            Array("library/xml/resource-limits.protos", "xml/limits"),
                                            Array("library/toml/official/suite/example.protos", "invalid/array/one"),
                                            Array("library/markdown/official/suite/example.protos", "commonmark/blocks/one")
                                        )
                                        assignment: RepositorySuite.progressGroupAssignment(conformance, keys)
                                        index: 0
                                        for(key in keys) {
                                            (path, selector): key
                                            groupIndex: assignment.caseGroupIndexes[index]
                                            if(assignment.names[groupIndex] != RepositorySuite.progressGroupName(conformance, path, selector)) {
                                                Error().signal()
                                            }
                                            if(groupIndex != RepositorySuite.progressGroupIndex(conformance, assignment.names, path, selector)) {
                                                Error().signal()
                                            }
                                            index = index + 1
                                        }
                                        Array(assignment.names, Arrays.map(assignment.caseGroupIndexes, (index) => assignment.names[index]))
                                        """));

        List<String> expected = new ArrayList<>(CONFORMANCE_GROUPS);
        expected.add(4, TOML_OFFICIAL + "/invalid/array");
        expected.add(6, "conformance/standard-library/markdown-official/commonmark/blocks");
        expected.addAll(8, List.of(
                XML_OFFICIAL + "/reject-03",
                XML_OFFICIAL + "/accept-00",
                XML_OFFICIAL + "/profile-reject-26"));
        assertEquals(expected, strings(arrayAt(result, 0)));
        assertEquals(
                List.of(
                        XML_OFFICIAL + "/reject-03",
                        XML_OFFICIAL + "/accept-00",
                        XML_OFFICIAL + "/reject-03",
                        XML_OFFICIAL + "/profile-reject-26",
                        "conformance/standard-library/xml",
                        "conformance/standard-library/xml",
                        TOML_OFFICIAL + "/invalid/array",
                        "conformance/standard-library/markdown-official/commonmark/blocks"),
                strings(arrayAt(result, 1)));
    }

    @Test
    void unknownOrMalformedConformancePathsFailClosed() throws Exception {
        assertConformancePathsSignal(List.of("unknown/a.protos", "main/a.protos", "integer.protos"));
        // PERF048-B: the class's one independent uncaught root failure witness.
        assertFailed(
                PRELUDE
                        + "RepositorySuite.progressGroupName(conformance, \"unknown/a.protos\", \""
                        + SELECTOR
                        + "\")");
    }

    @Test
    void libraryPathsOutsideTheStandardLibraryGroupsFailClosed() throws Exception {
        assertConformancePathsSignal(
                List.of(
                        "library/xml/other/a.protos",
                        "library/xml/official/a.protos",
                        "library/xml/official/upstream/a.protos",
                        "library/xml/official/suite/nested/a.protos",
                        "library/a.protos",
                        "library/unknown/a.protos",
                        "library/toml/other/a.protos",
                        "library/markdown/other/a.protos",
                        "library/markdown/official/upstream/a.protos"));
    }

    /**
     * PERF048-B: one ordinary Protos program checks that RepositorySuite rejects every path, each
     * inside its own Closure under Assertions.signals.
     */
    private static void assertConformancePathsSignal(List<String> paths) throws Exception {
        StringBuilder literal = new StringBuilder("Array(");
        for (int index = 0; index < paths.size(); index++) {
            literal.append(index == 0 ? "" : ", ").append('"').append(paths.get(index)).append('"');
        }
        literal.append(')');
        assertEquals(
                Boolean.TRUE,
                completed(
                        PRELUDE
                                + "Assertions: import(\"std:test/assertions\")\n"
                                + "for(path in "
                                + literal
                                + ") {\n"
                                + "    Assertions.signals(Error, () => {\n"
                                + "        RepositorySuite.progressGroupName(conformance, path, \""
                                + SELECTOR
                                + "\")\n"
                                + "    })\n"
                                + "}\n"
                                + "true"));
    }

    @Test
    void ordinaryLeafOutsideRepositoryPrefixFailsClosed() throws Exception {
        assertEquals(
                Boolean.TRUE,
                completed(
                        PRELUDE
                                + "Assertions: import(\"std:test/assertions\")\n"
                                + "Assertions.signals(Error, () => {\n"
                                + "    RepositorySuite.progressGroupNames(SuiteGraph.leaf("
                                + "\"other/actor\", \"protos/corpus/actor\", \"protos/test/actor\"), Array())\n"
                                + "})\n"
                                + "Assertions.signals(Error, () => {\n"
                                + "    RepositorySuite.progressGroupNames(SuiteGraph.leaf("
                                + "\"protos\", \"protos/corpus/actor\", \"protos/test/actor\"), Array())\n"
                                + "})\n"
                                + "true"));
    }

    @Test
    void selectedSourcesCreateOnlyTheirGroupsAndPreserveTheCaseSet() {
        String[] selectors = {
            "--file", conformanceFile(VALUES_SOURCE),
            "--file", conformanceFile(CONTROL_SOURCE),
            "--file", uriFile()
        };
        List<String[]> listed = listCases(selectors);
        int values = countDisplayed(listed, "protos/corpus/conformance:" + VALUES_SOURCE + "::");
        int control = countDisplayed(listed, "protos/corpus/conformance:" + CONTROL_SOURCE + "::");
        int uri = countDisplayed(listed, "protos/corpus/library/uri:" + URI_SOURCE + "::");
        assertTrue(values > 0 && control > 0 && uri > 0);
        assertEquals(listed.size(), values + control + uri);

        R result = run(concat(new String[] {"test"}, selectors));

        assertEquals(0, result.code(), result::err);
        Map<String, Integer> groups = groupStarts(result.err());
        Map<String, Integer> expected = new LinkedHashMap<>();
        expected.put("conformance/values", values);
        expected.put("conformance/control-concurrency", control);
        expected.put("library/uri", uri);
        assertEquals(expected, groups);
        assertEquals(listed.size(), groups.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(expected.keySet(), groupLabels(result.err()));
        assertTrue(
                result.err().endsWith(listed.size() + " passed, 0 failed\n"), result::err);

        // PERF048-B: the exact CONTROL_SOURCE Case comes from the same listing and
        // still executes through the original two-file selection.
        String ref = null;
        for (String[] entry : listed) {
            if (entry[1].contains(":" + CONTROL_SOURCE + "::")) {
                ref = entry[0];
                break;
            }
        }
        assertNotNull(ref);
        String[] files = {
            "--file", conformanceFile(VALUES_SOURCE),
            "--file", conformanceFile(CONTROL_SOURCE)
        };

        R exact = run(concat(concat(new String[] {"test"}, files), new String[] {"--case", ref}));

        assertEquals(0, exact.code(), exact::err);
        assertEquals(
                "[conformance/control-concurrency] 0/1\n"
                        + "[conformance/control-concurrency] 1/1 passed\n"
                        + "1 passed, 0 failed\n",
                exact.err());
    }

    private static Map<String, String> conformanceRoots() {
        Map<String, String> roots = new LinkedHashMap<>();
        for (String root :
                List.of(
                        "integer",
                        "float",
                        "numeric-conversion",
                        "boolean",
                        "numeric-equality",
                        "equality",
                        "collections",
                        "number",
                        "string",
                        "bytes")) {
            roots.put(root, "conformance/values");
        }
        for (String root :
                List.of(
                        "call",
                        "object",
                        "reflection",
                        "object-structural",
                        "matching",
                        "execution-context",
                        "modules")) {
            roots.put(root, "conformance/object-model");
        }
        for (String root : List.of("error", "control", "future")) {
            roots.put(root, "conformance/control-concurrency");
        }
        for (String root : List.of("path", "encoding", "text-reader", "text-writer", "network")) {
            roots.put(root, "conformance/io");
        }
        for (String root : List.of("core-surface", "surface-sugar")) {
            roots.put(root, "conformance/language-surface");
        }
        for (String root : List.of("regression", "maturity")) {
            roots.put(root, "conformance/regression-maturity");
        }
        return Map.copyOf(roots);
    }

    /** Test-side oracle mirroring the ratified TOOL011 conformance policy. */
    private static String expectedConformanceGroup(String path) {
        String directory = path.substring(0, path.lastIndexOf('/'));
        if (directory.equals("library/xml")) {
            return "conformance/standard-library/xml";
        }
        if (directory.equals("library/xml/official/suite")) {
            return XML_OFFICIAL
                    + "/"
                    + path.substring(path.lastIndexOf('/') + 1, path.length() - ".protos".length());
        }
        if (directory.equals("library/toml/official")
                || directory.startsWith("library/toml/official/")) {
            return TOML_OFFICIAL + "/invalid/tool011";
        }
        if (directory.equals("library/markdown/official/suite")
                || directory.startsWith("library/markdown/official/suite/")) {
            return "conformance/standard-library/markdown-official/invalid/tool011";
        }
        if (directory.equals("library/markdown")) {
            return "conformance/standard-library/markdown";
        }
        if (directory.equals("library/toml")) {
            return "conformance/standard-library/toml";
        }
        if (directory.equals("library/collections")
                || directory.startsWith("library/collections/")) {
            return "conformance/standard-library/collections";
        }
        for (String data : List.of(
                "library/json", "library/text", "library/test", "library/runtime",
                "library/inspect", "library/html")) {
            if (directory.equals(data) || directory.startsWith(data + "/")) {
                return "conformance/standard-library/data-text-test";
            }
        }
        if (path.startsWith("library/")) {
            return null;
        }
        return CONFORMANCE_ROOTS.get(path.substring(0, path.indexOf('/')));
    }

    /**
     * Groups a leaf presents for an empty plan: its SuiteId-derived name, except the LIB025
     * per-source HTTP leaf, which presents only groups owning a retained Case.
     */
    private static List<String> emptyPlanGroups(String id, String name) {
        return id.equals("protos/library/http") ? List.of() : List.of(name);
    }

    private static Map<String, String> ordinaryLeafGroups() {
        Map<String, String> groups = new LinkedHashMap<>();
        for (String name :
                List.of(
                        "process-snapshot",
                        "actor",
                        "group",
                        "package-toml",
                        "library/uri",
                        "library/csv",
                        "library/cli",
                        "library/math/integer",
                        "library/math/linear-algebra",
                        "library/crypto/sha256",
                        "library/crypto/hmac_sha256",
                        "library/text/base64url",
                        "library/crypto/password",
                        "library/auth/jwt",
                        "library/network/ip-addresses",
                        "library/network/ip-endpoints",
                        "library/network/resolvers",
                        "library/semver",
                        "library/datetime",
                        "library/regex",
                        "library/logging",
                        "library/http",
                        "library/tls",
                        "package-tool/version",
                        "package-tool/lock",
                        "package-tool/resolution-input",
                        "package-tool/content-identity",
                        "package-tool/resolution-input-lock",
                        "package-tool/resolution-root",
                        "package-tool/execution-plan",
                        "package-tool/project-projection",
                        "library/ffi")) {
            groups.put("protos/" + name, name);
        }
        return groups;
    }

    private static Map<String, List<String>> leafGroups(ProtosArrayValue pairs) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        int size = pairs.indexedSize();
        for (int index = 0; index < size; index++) {
            ProtosArrayValue pair = arrayAt(pairs, index);
            groups.put(stringAt(pair, 0), strings(arrayAt(pair, 1)));
        }
        return groups;
    }

    private static String conformanceFile(String source) {
        return CONFORMANCE.resolve(source).toString();
    }

    private static String uriFile() {
        return Path.of("protos", "tests", "library", "uri", "parse.protos").toString();
    }

    private static List<String[]> listCases(String[] selectors) {
        R listing = run(concat(new String[] {"test", "--list-cases"}, selectors));
        assertEquals(0, listing.code(), listing::err);
        assertEquals("", listing.err());
        // The listing-only contract: the schema document and no progress output.
        assertTrue(listing.out().startsWith("{\"schema\":\"protos.test.cases/v1\""), listing::out);
        assertTrue(groupLabels(listing.out()).isEmpty(), listing::out);
        List<String[]> cases = new ArrayList<>();
        Matcher matcher = LISTED_CASE.matcher(listing.out());
        while (matcher.find()) {
            cases.add(new String[] {matcher.group(1), matcher.group(2)});
        }
        return cases;
    }

    private static int countDisplayed(List<String[]> listed, String prefix) {
        int count = 0;
        for (String[] entry : listed) {
            if (entry[1].startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    /** Ordered group label to declared total, from each group's initial "0/N" line. */
    private static Map<String, Integer> groupStarts(String err) {
        Map<String, Integer> starts = new LinkedHashMap<>();
        for (String line : err.split("\n")) {
            Matcher matcher = GROUP_START.matcher(line);
            if (matcher.matches()) {
                assertFalse(starts.containsKey(matcher.group(1)), line);
                starts.put(matcher.group(1), Integer.parseInt(matcher.group(2)));
            }
        }
        return starts;
    }

    private static Set<String> groupLabels(String err) {
        Set<String> labels = new LinkedHashSet<>();
        for (String line : err.split("\n")) {
            Matcher matcher = GROUP_LINE.matcher(line);
            if (matcher.matches()) {
                labels.add(matcher.group(1));
            }
        }
        return labels;
    }

    private static String[] concat(String[] first, String[] second) {
        String[] result = new String[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private static ProtosArrayValue arrayAt(ProtosArrayValue array, int index) {
        return assertInstanceOf(
                ProtosArrayValue.class, array.indexedAt(index));
    }

    private static String stringAt(ProtosArrayValue array, int index) {
        return assertInstanceOf(
                        ProtosStringValue.class, array.indexedAt(index))
                .value();
    }

    private static List<String> strings(ProtosArrayValue array) {
        List<String> values = new ArrayList<>();
        int size = array.indexedSize();
        for (int index = 0; index < size; index++) {
            values.add(stringAt(array, index));
        }
        return values;
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private static Object completed(String source) throws Exception {
        ProtosExecutionOutcome outcome = execute(source);
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "expected completion, error=" + outcome.error() + "; trace=" + outcome.failureDiagnosticTrace());
        return outcome.value();
    }

    private static void assertFailed(String source) throws Exception {
        ProtosExecutionOutcome outcome = execute(source);
        assertEquals(
                ProtosExecutionOutcome.State.FAILED,
                outcome.state(),
                () -> "expected fail-closed result, value=" + outcome.value());
    }

    /** PERF031 class-local Prelude preparation; every invocation keeps a fresh activation. */
    private static final class SharedPrelude {
        private static final ProtosPrelude INSTANCE = create();

        private static ProtosPrelude create() {
            try {
                ProtosBundledToolModuleResolver resolver =
                        new ProtosBundledToolModuleResolver(
                                "test",
                                TOOL_ROOT,
                                TOOL_ROOT.resolveSibling("shared"),
                                new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
                return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
            } catch (Exception exception) {
                throw new ExceptionInInitializerError(exception);
            }
        }
    }

    private static ProtosExecutionOutcome execute(String source) throws Exception {
        ProtosPrelude prelude = SharedPrelude.INSTANCE;
        return ProtosTestExecutionSupport.execute(source, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test"));
    }

    private static R run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        int code =
                new ProtosCli()
                        .run(
                                args,
                                InputStream.nullInputStream(),
                                new PrintStream(out),
                                new PrintStream(err));

        return new R(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private record R(int code, String out, String err) {}
}
