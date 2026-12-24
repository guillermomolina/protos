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

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.analysis.ProtosDocumentSnapshot;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I177: whole-document formatting admits only output verified against the original.
 *
 * <p>Rejections run the production path over a copy of the bundled tool whose formatting entry
 * returns a chosen text. The verification entry and its policy are the distributed ones.
 */
final class ProtosFormattedOutputVerificationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "formatter");

    private static final String INVALID = "formatted source is not valid: ";
    private static final String MEANING = "formatting would change the meaning of the source";
    private static final String SOURCE = "formatting would not preserve the source";

    private static final String COMMENTED = "a: 1\n// one\nb: 2\n// two\nc: 3\n";

    private static ProtosPolyglotRuntimeHost runtimeHost;

    @TempDir
    Path temporary;

    @BeforeAll
    static void openRuntimeHost() {
        runtimeHost = ProtosPolyglotRuntimeHost.open();
    }

    @AfterAll
    static void closeRuntimeHost() {
        runtimeHost.close();
    }

    @Test
    void admitsVerifiedOutputInTwoTerminatedProcessesAndIsIdempotent() throws Exception {
        String source = "x:(1+2) // tail\n\n\n// note\nif(x>2){\nx=3\n}\nelse{\nx=4\n}\n"
                + "%{1:2;3:4}\nf(a:1){ y=>y }";
        List<ProtosProcessRuntime> processes = new ArrayList<>();

        ProtosWholeDocumentFormatter.Result first =
                ProtosWholeDocumentFormatter.format(
                        CORE, TOOL_ROOT, new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY),
                        snapshot(source), processes::add, runtimeHost);

        assertEquals(ProtosWholeDocumentFormatter.Status.SUCCESS, first.status(),
                () -> first.reason().toString());
        assertEquals(2, processes.size());
        for (ProtosProcessRuntime process : processes) {
            assertEquals(ProtosProcessRuntime.LifecycleState.TERMINATED, process.lifecycleState());
        }

        ProtosWholeDocumentFormatter.Result second = format(TOOL_ROOT, first.source());
        assertEquals(ProtosWholeDocumentFormatter.Status.SUCCESS, second.status());
        assertEquals(first.source(), second.source());
    }

    @Test
    void rejectsOutputThatIsInvalidOrChangesTheMeaning() throws Exception {
        assertRejected("value:1", "value: (\n", INVALID);
        assertRejected("value:1", "value: 2\n", MEANING);
        assertRejected("value:1", "value: 1\nother\n", MEANING);
    }

    @Test
    void rejectsOutputThatLosesOrMovesSourceFacts() throws Exception {
        assertRejected(COMMENTED, "a: 1\nb: 2\n// two\nc: 3\n", SOURCE);
        assertRejected(COMMENTED, "a: 1\n// one\n// one\nb: 2\n// two\nc: 3\n", SOURCE);
        assertRejected(COMMENTED, "a: 1\n// two\nb: 2\n// one\nc: 3\n", SOURCE);
        assertRejected(COMMENTED, "a: 1\nb: 2\n// one\n// two\nc: 3\n", SOURCE);
        assertRejected("x: (1 + 2)\n", "x: 1 + 2\n", SOURCE);
    }

    @Test
    void reportsAnUndecidedPolicyAsAnException() throws Exception {
        for (String policy : List.of("Error().signal()", "\"yes\"")) {
            Path tool = toolReturning("value: 1\n");
            Files.writeString(tool.resolve("PreservesSource.protos"), policy + "\n");
            IOException failure =
                    assertThrows(IOException.class, () -> format(tool, "value:1"), policy);
            assertTrue(failure.getMessage().contains(
                    "bundled TOOL010 preservation policy did not return Boolean"),
                    failure.getMessage());
        }
    }

    private void assertRejected(String source, String candidate, String reason) throws Exception {
        ProtosWholeDocumentFormatter.Result result = format(toolReturning(candidate), source);
        assertEquals(ProtosWholeDocumentFormatter.Status.FAILURE, result.status(), candidate);
        assertEquals(source, result.source(), candidate);
        assertTrue(result.reason().orElseThrow().startsWith(reason),
                () -> candidate + " -> " + result.reason());
    }

    private Path toolReturning(String candidate) throws IOException {
        Path tool = Files.createTempDirectory(temporary, "formatter");
        Files.createDirectories(tool.resolve("main"));
        for (String file : List.of(
                "main/module.protos",
                "Structural.protos",
                "Preservation.protos",
                "PreservesSource.protos")) {
            Files.copy(TOOL_ROOT.resolve(file), tool.resolve(file));
        }
        Files.writeString(tool.resolve("FormatStructural.protos"),
                "\"" + candidate.replace("\n", "\\n") + "\"\n");
        return tool;
    }

    private static ProtosWholeDocumentFormatter.Result format(Path tool, String source)
            throws IOException {
        return ProtosWholeDocumentFormatter.format(
                CORE, tool, new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY),
                snapshot(source), ignored -> {}, runtimeHost);
    }

    private static ProtosDocumentSnapshot snapshot(String source) {
        return new ProtosDocumentSnapshot("memory:i177-verification", 1L, source);
    }
}
