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

    private static final String STANDARD_LIBRARY_GROUP = "conformance/standard-library/";

    private static final String MARKDOWN_OFFICIAL = "conformance/standard-library/markdown-official";

    /** Fixed Core conformance groups preceding the Standard Library section. */
    private static final List<String> CORE_GROUPS_BEFORE_LIBRARIES =
            List.of(
                    "conformance/values",
                    "conformance/object-model",
                    "conformance/control-concurrency",
                    "conformance/io");

    /** Fixed Core conformance groups following the Standard Library section. */
    private static final List<String> CORE_GROUPS_AFTER_LIBRARIES =
            List.of("conformance/language-surface", "conformance/regression-maturity");

    /**
     * Conformance groups independent of retained Cases: the Core descriptors only. Library groups,
     * official subgroups included, appear only when they own a retained Case.
     */
    private static final List<String> CORE_CONFORMANCE_GROUPS = coreConformanceGroups();

    /** Independently specified owner-derived names of representative ordinary library paths. */
    private static final Map<String, String> REPRESENTATIVE_LIBRARY_GROUPS =
            representativeLibraryGroups();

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
        expected.put("protos/conformance", CORE_CONFORMANCE_GROUPS);
        ORDINARY_LEAF_GROUPS.forEach((id, name) -> expected.put(id, emptyPlanGroups(id, name)));

        assertEquals(expected, actual);
        // LIB025: the subdivided HTTP leaf presents no group without retained Cases.
        // TOOL016: an empty conformance plan presents no empty library group.
        assertEquals(38, actual.values().stream().mapToInt(List::size).sum());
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

        assertEquals(35, pairs.indexedSize());
        List<String> order = new ArrayList<>();
        for (int index = 0; index < 35; index++) {
            ProtosArrayValue pair = arrayAt(pairs, index);
            String id = stringAt(pair, 0);
            List<String> names = strings(arrayAt(pair, 1));
            order.add(id);
            if (id.equals("protos/conformance")) {
                assertEquals(CORE_CONFORMANCE_GROUPS, names);
            } else {
                assertEquals(emptyPlanGroups(id, ORDINARY_LEAF_GROUPS.get(id)), names, id);
            }
        }
        assertEquals("protos/actor", order.get(0));
        assertEquals("protos/library/terminal", order.get(1));
        assertEquals("protos/library/ffi", order.get(2));
        assertEquals("protos/package-tool/project-projection", order.get(3));
        assertEquals("protos/conformance", order.get(34));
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
        paths.add("library/text/base64url/tool011.protos");
        paths.add("library/text/base64urlx/tool011.protos");
        paths.add("library/test/nested/tool011.protos");
        paths.add("library/runtime/tool011.protos");
        paths.add("library/inspect/tool011.protos");
        paths.add("library/math/integer/tool011.protos");
        paths.add("library/crypto/sha256/tool011.protos");
        paths.add("library/toml/tool011.protos");
        paths.add("library/toml/official/tool011.protos");
        paths.add("library/toml/official/suite/tool011.protos");
        paths.add("library/markdown/tool011.protos");
        paths.add("library/markdown/official/suite/tool011.protos");
        paths.add("library/source/LexerContract.protos");
        paths.add("library/html/tool011.protos");
        paths.add("library/html/construction.protos");
        paths.add("library/ui/tool011.protos");
        paths.addAll(REPRESENTATIVE_LIBRARY_GROUPS.keySet());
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

        // Each entry pairs the production progress name with the authoritative owner
        // answered by the hosted Protos ownership classifier (null for Core).
        ProtosArrayValue pairs =
                assertInstanceOf(
                        ProtosArrayValue.class,
                        completed(
                                PRELUDE
                                        + "Ownership: import(\"./RepositoryTestOwnership.protos\")\n"
                                        + "Arrays.map("
                                        + literal
                                        + ", (path) => Array(RepositorySuite.progressGroupName("
                                        + "conformance, path, \""
                                        + SELECTOR
                                        + "\"), Ownership.classify(conformance.corpus, path)))"));

        assertEquals(paths.size(), pairs.indexedSize());
        Set<String> observedGroups = new LinkedHashSet<>();
        for (int index = 0; index < paths.size(); index++) {
            String path = paths.get(index);
            ProtosArrayValue pair = arrayAt(pairs, index);
            Object ownerValue = pair.indexedAt(1);
            String owner =
                    ownerValue instanceof ProtosStringValue string ? string.value() : null;
            assertEquals(path.startsWith("library/"), owner != null, path);
            String expected = expectedConformanceGroup(path, owner);
            assertNotNull(expected, () -> "unclassified current conformance root: " + path);
            assertEquals(expected, stringAt(pair, 0), path);
            String representative = REPRESENTATIVE_LIBRARY_GROUPS.get(path);
            if (representative != null) {
                assertEquals(representative, stringAt(pair, 0), path);
            }
            observedGroups.add(expected);
        }
        assertTrue(observedGroups.containsAll(CORE_CONFORMANCE_GROUPS), observedGroups::toString);
        assertTrue(observedGroups.containsAll(REPRESENTATIVE_LIBRARY_GROUPS.values()));
        for (String expected :
                List.of(
                        TOML_OFFICIAL + "/invalid/tool011",
                        MARKDOWN_OFFICIAL + "/invalid/tool011",
                        XML_OFFICIAL + "/accept-00",
                        XML_OFFICIAL + "/reject-03",
                        XML_OFFICIAL + "/profile-reject-26",
                        STANDARD_LIBRARY_GROUP + "toml",
                        STANDARD_LIBRARY_GROUP + "markdown",
                        STANDARD_LIBRARY_GROUP + "xml")) {
            assertTrue(observedGroups.contains(expected), expected);
        }
        assertFalse(observedGroups.contains(STANDARD_LIBRARY_GROUP + "data-text-test"));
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

        // Only groups owning a retained Case follow the fixed Core descriptors;
        // each official block keeps its position and precedes its ordinary group.
        List<String> expected = new ArrayList<>(CORE_GROUPS_BEFORE_LIBRARIES);
        expected.add(TOML_OFFICIAL + "/invalid/array");
        expected.add(MARKDOWN_OFFICIAL + "/commonmark/blocks");
        expected.addAll(List.of(
                XML_OFFICIAL + "/reject-03",
                XML_OFFICIAL + "/accept-00",
                XML_OFFICIAL + "/profile-reject-26",
                STANDARD_LIBRARY_GROUP + "xml"));
        expected.addAll(CORE_GROUPS_AFTER_LIBRARIES);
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
        assertConformancePathsSignal(
                List.of(
                        "unknown/a.protos",
                        "main/a.protos",
                        "integer.protos",
                        "integer//a.protos",
                        "/integer/a.protos",
                        ""));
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
                        "library/ui/nested/a.protos",
                        "library/xml/other/a.protos",
                        "library/xml/official/a.protos",
                        "library/xml/official/upstream/a.protos",
                        "library/xml/official/suite/nested/a.protos",
                        "library/a.protos",
                        "library/unknown/a.protos",
                        "library/toml/other/a.protos",
                        "library/markdown/other/a.protos",
                        "library/markdown/official/a.protos",
                        "library/markdown/official/upstream/a.protos",
                        "library/xml/official/suite/a.txt",
                        "library/textual/a.protos",
                        "library/htmlx/a.protos",
                        "library/math/a.protos",
                        "library/toml-extra/a.protos"));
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

    @Test
    void uiSourcesHaveBoundedCompleteAndDistinctCaseGroups() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        for (String line : Files.readAllLines(CONFORMANCE_MANIFEST, StandardCharsets.UTF_8)) {
            if (line.startsWith("library/ui/")) {
                String source = line.substring(0, line.indexOf('\t'));
                String basename = source.substring(source.lastIndexOf('/') + 1,
                        source.length() - ".protos".length());
                assertFalse(sources.containsKey(source), source);
                sources.put(source, STANDARD_LIBRARY_GROUP + "ui/" + basename);
            }
        }
        assertFalse(sources.isEmpty());
        List<String[]> listed = listCases(
                new String[] {"--directory", CONFORMANCE.resolve("library/ui").toString()});
        Set<String> discoveredRefs = new LinkedHashSet<>();
        for (String[] entry : listed) {
            assertTrue(discoveredRefs.add(entry[0]), entry[0]);
        }
        Map<String, Integer> totals = expectedGroupTotals(listed, sources);
        assertEquals(new LinkedHashSet<>(sources.values()), totals.keySet());
        for (Map.Entry<String, Integer> group : totals.entrySet()) {
            assertTrue(group.getValue() > 0 && group.getValue() <= 50, group::toString);
        }
        assertEquals(listed.size(), totals.values().stream().mapToInt(Integer::intValue).sum());
        Set<String> groupedRefs = new LinkedHashSet<>();
        for (String source : sources.keySet()) {
            for (String[] entry : listed) {
                if (entry[1].startsWith("protos/corpus/conformance:" + source + "::")) {
                    assertTrue(groupedRefs.add(entry[0]), entry[0]);
                }
            }
        }
        assertEquals(discoveredRefs, groupedRefs);
    }

    @Test
    void selectedLegacyUiSourcesPreserveGroupsAndExactCaseIdentity() {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("library/ui/WidgetsTest.protos", STANDARD_LIBRARY_GROUP + "ui/WidgetsTest");
        sources.put("library/ui/LayoutTest.protos", STANDARD_LIBRARY_GROUP + "ui/LayoutTest");
        String[] selectors = {
            "--file", conformanceFile("library/ui/WidgetsTest.protos"),
            "--file", conformanceFile("library/ui/LayoutTest.protos")
        };
        List<String[]> listed = listCases(selectors);
        Map<String, Integer> expected = expectedGroupTotals(listed, sources);
        assertEquals(sources.values().size(), expected.size());
        R result = run(concat(new String[] {"test"}, selectors));
        assertEquals(0, result.code(), result::err);
        assertEquals(expected, groupStarts(result.err()));
        assertEquals(List.copyOf(expected.keySet()), List.copyOf(groupStarts(result.err()).keySet()));
        assertEquals(expected.keySet(), groupLabels(result.err()));
        assertTrue(result.err().endsWith(listed.size() + " passed, 0 failed\n"), result::err);

        for (Map.Entry<String, String> source : sources.entrySet()) {
            String[] selected = listed.stream()
                    .filter(entry -> entry[1].startsWith("protos/corpus/conformance:" + source.getKey() + "::"))
                    .findFirst().orElseThrow();
            String[] exactSelectors = concat(selectors, new String[] {"--case", selected[0]});
            List<String[]> exactListed = listCases(exactSelectors);
            assertEquals(List.of(selected[0]), refs(exactListed));
            assertEquals(selected[1], exactListed.get(0)[1]);
            R exact = run(concat(new String[] {"test"}, exactSelectors));
            assertEquals(0, exact.code(), exact::err);
            assertEquals(
                    "[" + source.getValue() + "] 0/1\n"
                            + "[" + source.getValue() + "] 1/1 passed\n"
                            + "1 passed, 0 failed\n",
                    exact.err());
        }
    }

    /**
     * TOOL016: real sources of formerly grouped libraries present under their owner-derived groups,
     * in canonical owner order, for a selected, an exact-Case and a sharded invocation.
     */
    @Test
    void representativeLibrarySourcesPresentOwnerDerivedGroups() {
        // Source, in canonical owner presentation order, and its owner-derived group.
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("library/json/import-surface.protos", STANDARD_LIBRARY_GROUP + "json");
        sources.put("library/text/ansi.protos", STANDARD_LIBRARY_GROUP + "text");
        sources.put("library/test/assertions-require.protos", STANDARD_LIBRARY_GROUP + "test");
        sources.put("library/runtime/info.protos", STANDARD_LIBRARY_GROUP + "runtime");
        sources.put("library/html/construction.protos", STANDARD_LIBRARY_GROUP + "html");
        List<String> selectorList = new ArrayList<>();
        for (String source : List.of(
                "library/html/construction.protos",
                "library/json/import-surface.protos",
                "library/text/ansi.protos",
                "library/runtime/info.protos",
                "library/test/assertions-require.protos")) {
            selectorList.add("--file");
            selectorList.add(conformanceFile(source));
        }
        String[] selectors = selectorList.toArray(String[]::new);
        List<String[]> listed = listCases(selectors);

        Map<String, Integer> expected = expectedGroupTotals(listed, sources);
        assertEquals(listed.size(), expected.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(List.copyOf(sources.values()), List.copyOf(expected.keySet()));

        R result = run(concat(new String[] {"test"}, selectors));

        assertEquals(0, result.code(), result::err);
        Map<String, Integer> groups = groupStarts(result.err());
        assertEquals(List.copyOf(expected.keySet()), List.copyOf(groups.keySet()));
        assertEquals(expected, groups);
        assertEquals(expected.keySet(), groupLabels(result.err()));
        assertFalse(result.err().contains("data-text-test"), result::err);
        assertTrue(
                result.err().endsWith(listed.size() + " passed, 0 failed\n"), result::err);

        // The exact Case comes from the same listing.
        String ref = null;
        for (String[] entry : listed) {
            if (entry[1].contains(":library/html/construction.protos::")) {
                ref = entry[0];
                break;
            }
        }
        assertNotNull(ref);
        R exact = run(concat(concat(new String[] {"test"}, selectors), new String[] {"--case", ref}));
        assertEquals(0, exact.code(), exact::err);
        assertEquals(
                "[conformance/standard-library/html] 0/1\n"
                        + "[conformance/standard-library/html] 1/1 passed\n"
                        + "1 passed, 0 failed\n",
                exact.err());

        // Each shard lists the ordered round-robin projection of the unsharded listing;
        // the shards are complete and pairwise disjoint.
        List<String> shardOne = new ArrayList<>();
        List<String> shardTwo = new ArrayList<>();
        for (int index = 0; index < listed.size(); index++) {
            (index % 2 == 0 ? shardOne : shardTwo).add(listed.get(index)[0]);
        }
        String[] firstShard = {"--shard-count", "2", "--shard-run", "1"};
        List<String[]> firstListed = listCases(concat(selectors, firstShard));
        List<String[]> secondListed =
                listCases(concat(selectors, new String[] {"--shard-count", "2", "--shard-run", "2"}));
        assertEquals(shardOne, refs(firstListed));
        assertEquals(shardTwo, refs(secondListed));
        Set<String> union = new LinkedHashSet<>(refs(firstListed));
        for (String shardRef : refs(secondListed)) {
            assertTrue(union.add(shardRef), shardRef);
        }
        assertEquals(new LinkedHashSet<>(refs(listed)), union);

        // One representative shard executes; its group totals match its own listing.
        Map<String, Integer> shardExpected = expectedGroupTotals(firstListed, sources);
        R shard = run(concat(concat(new String[] {"test"}, selectors), firstShard));
        assertEquals(0, shard.code(), shard::err);
        Map<String, Integer> shardGroups = groupStarts(shard.err());
        assertEquals(List.copyOf(shardExpected.keySet()), List.copyOf(shardGroups.keySet()));
        assertEquals(shardExpected, shardGroups);
        assertEquals(shardExpected.keySet(), groupLabels(shard.err()));
        assertTrue(
                shard.err().endsWith(firstListed.size() + " passed, 0 failed\n"), shard::err);
    }

    /** Ordered group totals of a listing, in the order of `sources`, omitting empty groups. */
    private static Map<String, Integer> expectedGroupTotals(
            List<String[]> listed, Map<String, String> sources) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        int counted = 0;
        for (Map.Entry<String, String> source : sources.entrySet()) {
            int count =
                    countDisplayed(listed, "protos/corpus/conformance:" + source.getKey() + "::");
            if (count > 0) {
                totals.put(source.getValue(), count);
            }
            counted += count;
        }
        assertEquals(listed.size(), counted);
        return totals;
    }

    private static List<String> refs(List<String[]> listed) {
        List<String> refs = new ArrayList<>();
        for (String[] entry : listed) {
            refs.add(entry[0]);
        }
        return refs;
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

    /**
     * Test-side oracle of the conformance presentation policy. The ordinary library owner is the
     * authoritative one answered by the hosted Protos classifier; this oracle never reimplements
     * ownership, only the official-corpus subdivision contracts and the Core descriptors.
     */
    private static String expectedConformanceGroup(String path, String owner) {
        String directory = path.substring(0, path.lastIndexOf('/'));
        if ("source".equals(owner) || "ui".equals(owner)) {
            if (!directory.equals("library/" + owner) || !path.endsWith(".protos")) {
                return null;
            }
            return STANDARD_LIBRARY_GROUP + owner + "/"
                    + path.substring(path.lastIndexOf('/') + 1,
                            path.length() - ".protos".length());
        }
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
        if (path.startsWith("library/")) {
            if (owner == null
                    || owner.equals("toml")
                    || owner.equals("markdown")
                    || owner.equals("xml")) {
                return null;
            }
            return STANDARD_LIBRARY_GROUP + owner;
        }
        return CONFORMANCE_ROOTS.get(path.substring(0, path.indexOf('/')));
    }

    private static List<String> coreConformanceGroups() {
        List<String> groups = new ArrayList<>(CORE_GROUPS_BEFORE_LIBRARIES);
        groups.addAll(CORE_GROUPS_AFTER_LIBRARIES);
        return List.copyOf(groups);
    }

    private static Map<String, String> representativeLibraryGroups() {
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("library/source/LexerContract.protos", "conformance/standard-library/source/LexerContract");
        groups.put("library/source/ParserGrammar.protos", "conformance/standard-library/source/ParserGrammar");
        groups.put("library/html/construction.protos", "conformance/standard-library/html");
        groups.put("library/ui/WidgetsTest.protos", "conformance/standard-library/ui/WidgetsTest");
        groups.put("library/ui/DesktopLayoutTest.protos", "conformance/standard-library/ui/DesktopLayoutTest");
        groups.put("library/ui/DesktopEditorTest.protos", "conformance/standard-library/ui/DesktopEditorTest");
        groups.put("library/json/parser-positive.protos", "conformance/standard-library/json");
        groups.put("library/text/ansi.protos", "conformance/standard-library/text");
        groups.put("library/test/assertions-require.protos", "conformance/standard-library/test");
        groups.put("library/runtime/info.protos", "conformance/standard-library/runtime");
        groups.put("library/inspect/authorization.protos", "conformance/standard-library/inspect");
        groups.put("library/collections/example.protos", "conformance/standard-library/collections");
        groups.put(
                "library/text/base64url/example.protos",
                "conformance/standard-library/text/base64url");
        groups.put(
                "library/crypto/sha256/example.protos",
                "conformance/standard-library/crypto/sha256");
        return groups;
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
                        "library/ffi",
                        "library/terminal")) {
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
