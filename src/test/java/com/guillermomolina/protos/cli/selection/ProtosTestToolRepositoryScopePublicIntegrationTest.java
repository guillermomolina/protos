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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Repository scope integration, independently selectable by behavior. */
final class ProtosTestToolRepositoryScopePublicIntegrationTest
        extends ProtosTestToolCaseSelectionPublicIntegrationTestSupport {
    private static final String CORE_CONFORMANCE_FILE =
            Path.of("protos", "tests", "conformance", "boolean", "if-true-if-false.protos").toString();
    private static final String INTEGER_POWER_FILE =
            Path.of("protos", "tests", "library", "math", "integer", "power.protos").toString();
    private static final String HTML_CONSTRUCTION_FILE =
            Path.of("protos", "tests", "conformance", "library", "html", "construction.protos")
                    .toString();

    /*
     * PERF048-A: bounded real public CLI witnesses that the environment scope reaches the Protos
     * ownership policy. Detailed core/library/family membership, incompatible scopes, entry
     * identity, ordering and the exhaustive invalid-scope matrix are owned by the Protos fixture
     * protos/tests/tooling/discovery/repository-test-ownership.protos.
     */
    @Test
    void coreScopeRetainsACoreConformanceSource() throws Exception {
        assertScopeRetainsListing(CORE_CONFORMANCE_FILE, "core");
    }

    @Test
    void hierarchicalLibraryScopeRetainsTheIntegerSource() throws Exception {
        assertScopeRetainsListing(INTEGER_POWER_FILE, "library:math/integer");
    }

    /** The scope retains exactly the unfiltered focal listing of one real source. */
    private static void assertScopeRetainsListing(String file, String scope) throws Exception {
        R unfiltered = runInScope(null, "test", "--list-cases", "--file", file);
        R selected = runInScope(scope, "test", "--list-cases", "--file", file);
        assertEquals(0, unfiltered.code(), unfiltered::err);
        assertEquals("", unfiltered.err());
        assertTrue(unfiltered.out().contains("\"ref\":\"v1."), unfiltered::out);
        assertEquals(0, selected.code(), selected::err);
        assertEquals("", selected.err());
        assertEquals(unfiltered.out(), selected.out(), "scope " + scope + " over " + file);
    }

    @Test
    void repositoryScopeIntersectsFileSelection() throws Exception {
        R selected = runInScope("library:uri", "test", "--list-cases", "--file", PARSE_FILE);
        R unfiltered = runInScope(null, "test", "--list-cases", "--file", PARSE_FILE);
        assertEquals(0, selected.code(), selected::err);
        assertEquals(0, unfiltered.code(), unfiltered::err);
        assertEquals("", selected.err());
        assertEquals("", unfiltered.err());
        assertEquals(document(PARSE_SELECTORS), selected.out());
        assertEquals(unfiltered.out(), selected.out());
        // PERF048-A: absent and explicit `all` scope are the same unfiltered selection, witnessed
        // with exact environment snapshots over the small URI source.
        // The unfiltered result above is reused as the witness for its actual exact scope; only
        // the complementary exact-environment invocation is launched.
        String unfilteredExactScope = canRunInProcessForScope(null)
                ? System.getenv("PROTOS_REPOSITORY_TEST_SCOPE")
                : null;
        R absent;
        R all;
        if (unfilteredExactScope == null) {
            absent = unfiltered;
            all = runInExactEnvironment("all", "test", "--list-cases", "--file", PARSE_FILE);
        } else {
            all = unfiltered;
            absent = runInExactEnvironment(null, "test", "--list-cases", "--file", PARSE_FILE);
        }
        assertEquals(0, absent.code(), absent::err);
        assertEquals(0, all.code(), all::err);
        assertEquals(absent.out(), all.out());
        assertEquals(absent.err(), all.err());
        assertEquals(selected.out(), absent.out());
        assertFailsBeforeScheduling(runInScope("core", "test", "--list-cases", "--file", PARSE_FILE));
    }

    @Test
    void bug044JvmToolOptionsDiagnosticIsSeparatedExactly() {
        String diagnostic = "Picked up JAVA_TOOL_OPTIONS: -Xbatch" + System.lineSeparator();
        String tool = "tool diagnostic" + System.lineSeparator() + "  second\tline ";
        assertEquals("", separateJvmToolOptionsDiagnostic("", "-Xbatch"));
        assertEquals("", separateJvmToolOptionsDiagnostic("", null));
        assertEquals("", separateJvmToolOptionsDiagnostic(diagnostic, "-Xbatch"));
        assertEquals(tool, separateJvmToolOptionsDiagnostic(diagnostic + tool, "-Xbatch"));
        assertEquals(diagnostic + tool, separateJvmToolOptionsDiagnostic(diagnostic + tool, null));
        assertEquals(diagnostic, separateJvmToolOptionsDiagnostic(diagnostic, "-Xbatch -Xint"));
        String unrelated = "Picked up JAVA_TOOL_OPTIONS: -Xint" + System.lineSeparator();
        assertEquals(unrelated, separateJvmToolOptionsDiagnostic(unrelated, "-Xbatch"));
        assertEquals(tool + diagnostic, separateJvmToolOptionsDiagnostic(tool + diagnostic, "-Xbatch"));
        assertEquals(diagnostic, separateJvmToolOptionsDiagnostic(diagnostic + diagnostic, "-Xbatch"));
        assertTrue(equivalentRepositoryScope(null, "all"));
        assertTrue(equivalentRepositoryScope("all", null));
        assertTrue(!equivalentRepositoryScope("core", null));
        assertTrue(!equivalentRepositoryScope("all", "libraries"));
        Path root = Path.of("");
        assertTrue(equivalentRepositoryHome(null, root));
        assertTrue(equivalentRepositoryHome("", root));
        assertTrue(equivalentRepositoryHome("  \t", root));
        assertTrue(equivalentRepositoryHome(root.toAbsolutePath().toString(), root));
        assertTrue(!equivalentRepositoryHome(
                root.toAbsolutePath().resolve("different-root").toString(), root));
        assertTrue(!equivalentRepositoryHome("invalid\u0000path", root));
    }

    @Test
    void repositoryScopeIntersectsDirectorySelection() throws Exception {
        String directory = Path.of(PARSE_FILE).getParent().toString();
        R original = runInScope(null, "test", "--list-cases", "--directory", directory);
        R selected = runInScope("library:uri", "test", "--list-cases", "--directory", directory);
        assertEquals(0, original.code(), original::err);
        assertEquals("", original.err());
        assertTrue(original.out().contains("\"ref\":\"v1."), original::out);
        assertEquals(0, selected.code(), selected::err);
        assertEquals("", selected.err());
        assertEquals(original.out(), selected.out());
    }

    /*
     * PERF048-A: one real execution composing repository scope, exact Case selection, sharding
     * and progress. The references are supplied in reverse order; both share one unsharded
     * positional parity, so sharding the unfiltered plan first would not yield one Case.
     */
    @Test
    void repositoryScopeIntersectsExactSelectionAndShardExecution() throws Exception {
        R result = runInScope("library:uri", "test", "--case", parseRef(3), "--case", parseRef(1),
                "--shard-count", "2", "--shard-run", "1", "--jobs", "1");
        assertEquals(0, result.code(), result::err);
        assertEquals(EXPECTED_BOOTSTRAP_STDOUT, result.out());
        assertEquals(
                "[library/uri] 0/1\n" + "[library/uri] 1/1 passed\n" + "1 passed, 0 failed\n",
                result.err());
    }

    /*
     * TOOL016: a library scope over a mixed conformance source presents only the owner-derived
     * group of its retained Cases, with totals matching the scoped listing.
     */
    @Test
    void htmlScopePresentsOnlyItsOwnerDerivedGroup() throws Exception {
        R listing = runInScope("library:html", "test", "--list-cases", "--file", HTML_CONSTRUCTION_FILE);
        assertEquals(0, listing.code(), listing::err);
        assertEquals("", listing.err());
        int cases = listing.out().split("\"ref\":\"v1\\.", -1).length - 1;
        assertTrue(cases > 0, listing::out);

        R result = runInScope("library:html", "test", "--file", HTML_CONSTRUCTION_FILE);
        assertEquals(0, result.code(), result::err);
        String group = "[conformance/standard-library/html] ";
        assertTrue(result.err().startsWith(group + "0/" + cases + "\n"), result::err);
        assertTrue(result.err().contains(group + cases + "/" + cases + " passed\n"), result::err);
        assertTrue(result.err().endsWith(cases + " passed, 0 failed\n"), result::err);
        for (String line : result.err().split("\n")) {
            assertTrue(!line.startsWith("[") || line.startsWith(group), line);
        }
    }

    @Test
    void invalidRepositoryScopeFailsBeforeScheduling() throws Exception {
        assertFailsBeforeScheduling(
                runInScope("library:unknown", "test", "--list-cases", "--file", PARSE_FILE));
    }
}
