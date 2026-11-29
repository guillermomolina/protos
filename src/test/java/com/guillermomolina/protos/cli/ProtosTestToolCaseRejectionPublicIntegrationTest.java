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

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TOOL009-G2 / D185 public `protos test --case CASE_REF` rejection before scheduling. */
final class ProtosTestToolCaseRejectionPublicIntegrationTest
        extends ProtosTestToolCaseSelectionPublicIntegrationTestSupport {
    /*
     * PERF048-A: one small public witness per distinct rejection stage, alternating listing and
     * execution so both routes reach the shared validation barrier. The exhaustive invalid
     * shard-option matrix is owned by the Protos fixture
     * protos/tests/tooling/packages/tool002-lib011-options-adoption.protos, which exercises the
     * real Options.parse; selection rejection by the Protos CaseSelection component tests.
     */
    @Test
    void invalidOptionsFailBeforeExecution() {
        assertRejected(false, List.of("--shard-count", "0", "--shard-run", "1"));
    }

    @Test
    void invalidOptionsFailBeforeListing() {
        assertRejected(true, List.of("--shard-count", "1", "--shard-run", "2"));
    }

    @Test
    void invalidSourceSelectionFailsBeforeListing() {
        assertRejected(true, List.of("--file", "protos/tests/library/uri/missing.protos"));
    }

    @Test
    void malformedRefFailsBeforeExecution() {
        assertRejected(false, List.of("--case", "uri/parse.protos::parse valid"));
    }

    @Test
    void unsupportedRefVersionFailsBeforeListing() {
        assertRejected(true, List.of("--case", "v2." + parseRef(2).substring("v1.".length())));
    }

    @Test
    void repeatedExactRefFailsBeforeExecution() {
        assertRejected(false, List.of("--case", parseRef(1), "--case", parseRef(1)));
    }

    @Test
    void wellFormedUnknownRefFailsBeforeListing() {
        assertRejected(true, List.of("--case", ref(CORPUS, PARSE_SOURCE, "missing")));
    }

    @Test
    void refOutsideActiveFileScopeFailsBeforeExecution() {
        assertRejected(false,
                List.of("--case", ref(CORPUS, "uri/format.protos", "format constructed")));
    }

    @Test
    void emptyShardCannotHideAnUnknownRefWhileListing() {
        assertRejected(true, List.of("--case", ref(CORPUS, PARSE_SOURCE, "missing"),
                "--shard-count", "9", "--shard-run", "9"));
    }

    @Test
    void emptyShardCannotHideAnInvalidSelectorWhileExecuting() {
        assertRejected(false, List.of("--directory", "protos/tests/library/uri/missing",
                "--shard-count", "9", "--shard-run", "9"));
    }

    private static void assertRejected(boolean listing, List<String> options) {
        List<String> arguments = new ArrayList<>(List.of("test", "--file", PARSE_FILE));
        if (listing) {
            arguments.add("--list-cases");
        }
        arguments.addAll(options);
        R result = run(arguments.toArray(String[]::new));
        assertFailsBeforeScheduling(result);
        assertFalse(result.err().contains(" passed, "), result::err);
    }
}
