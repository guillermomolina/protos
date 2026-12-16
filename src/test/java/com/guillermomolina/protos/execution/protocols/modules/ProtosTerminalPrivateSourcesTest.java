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
import static org.junit.jupiter.api.Assertions.assertSame;

import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Executes private terminal source tests under explicit host authority. */
final class ProtosTerminalPrivateSourcesTest {
    private static final Path LIBRARY = Path.of("protos", "lib");
    private static final Path CORE = LIBRARY.resolve("core");
    private static final Path INTERNAL =
            LIBRARY.resolve("terminal/screen/internal");
    private static final Path FIXTURES =
            Path.of("src/test/resources/lib032-terminal");

    private static ProtosPrelude bootstrap() throws Exception {
        Map<String, ProtosExactModuleOverlayResolver.ExactModule> sources =
                new LinkedHashMap<>();

        for (String filename : List.of(
                "LogicalCellsTest.protos",
                "UnicodeCellsTest.protos",
                "LifecycleFailureTest.protos",
                "EventMappingTest.protos",
                "MouseEventsTest.protos",
                "EditorIndexTest.protos",
                "ExtendedColorsTest.protos",
                "ManagedCursorTest.protos",
                "Support.protos")) {
            String alias = "terminal-test:" + filename;
            sources.put(
                    alias,
                    new ProtosExactModuleOverlayResolver.ExactModule(
                            ProtosModuleKey.source(alias),
                            FIXTURES.resolve(filename)));
        }

        for (String filename : List.of(
                "Unicode.protos", "Cells.protos", "Resources.protos", "Mouse.protos",
                "Colors.protos")) {
            sources.put(
                    "terminal-test:" + filename,
                    new ProtosExactModuleOverlayResolver.ExactModule(
                            ProtosModuleKey.source(
                                    "std:terminal/screen/internal/" + filename),
                            INTERNAL.resolve(filename)));
        }

        // Relative imports from overlay sources require exact authorized entries.
        for (String relative : List.of(
                "text/graphemes/internal/Segmentation.protos",
                "text/graphemes/internal/GraphemeClasses.protos",
                "text/graphemes/internal/UnicodeData.protos",
                "text/graphemes/internal/BoundaryIndex.protos",
                "ui/editor/internal/Document.protos",
                "source/internal/ArrayBuilder.protos")) {
            String filename = Path.of(relative).getFileName().toString();
            sources.put(
                    "terminal-test:" + filename,
                    new ProtosExactModuleOverlayResolver.ExactModule(
                            ProtosModuleKey.source("std:" + relative),
                            LIBRARY.resolve(relative)));
        }

        return new ProtosCoreBootstrap().bootstrap(
                CORE,
                new ProtosExactModuleOverlayResolver(
                        sources,
                        new ProtosStandardLibraryModuleResolver(LIBRARY)));
    }

    private static void completed(
            ProtosExecutionOutcome outcome, String description) {
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> description + ": " + outcome.error()
                        + "\nGuest trace: " + outcome.failureDiagnosticTrace()
                                .map(Object::toString).orElse("unavailable"));
    }

    private static void verify(String filename, long expected)
            throws Exception {
        ProtosPrelude prelude = bootstrap();

        String declaration =
                "Suite: import(\"terminal-test:" + filename + "\")\n";

        ProtosExecutionOutcome discovery =
                ProtosTestExecutionSupport.execute(
                        declaration + "Suite.tests.size()",
                        prelude.newModuleActivation());

        completed(discovery, filename + " discovery");
        assertEquals(Long.valueOf(expected), discovery.value());

        for (long index = 0; index < expected; index++) {
            // Each case receives independent Actor-local module state.
            ProtosExecutionOutcome outcome =
                    ProtosTestExecutionSupport.execute(
                            declaration
                                    + "selected: Suite.tests[" + index + "]\n"
                                    + "selected.call()\n"
                                    + "true",
                            prelude.newModuleActivation());

            completed(outcome, filename + " case " + index);
            assertSame(Boolean.TRUE, outcome.value());
        }
    }

    @Test
    void logicalCells() throws Exception {
        verify("LogicalCellsTest.protos", 31L);
    }

    @Test
    void unicodeCells() throws Exception {
        verify("UnicodeCellsTest.protos", 18L);
    }

    @Test
    void lifecycleFailure() throws Exception {
        verify("LifecycleFailureTest.protos", 30L);
    }

    @Test
    void mouseEvents() throws Exception {
        verify("MouseEventsTest.protos", 68L);
    }

    @Test
    void editorIndex() throws Exception {
        verify("EditorIndexTest.protos", 17L);
    }

    @Test
    void eventMapping() throws Exception {
        verify("EventMappingTest.protos", 37L);
    }

    @Test
    void extendedColors() throws Exception {
        verify("ExtendedColorsTest.protos", 27L);
    }

    @Test
    void managedCursor() throws Exception {
        verify("ManagedCursorTest.protos", 25L);
    }
}
