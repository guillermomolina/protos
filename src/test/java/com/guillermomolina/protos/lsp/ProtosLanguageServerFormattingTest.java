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

package com.guillermomolina.protos.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.analysis.ProtosDocumentSnapshot;
import com.guillermomolina.protos.execution.ProtosProjectFileBindingProvider;
import com.guillermomolina.protos.execution.ProtosWholeDocumentFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.junit.jupiter.api.Test;

class ProtosLanguageServerFormattingTest {
    private static final String URI = "file:///workspace/missing-on-disk/format.protos";

    @Test
    void initializeAdvertisesWholeDocumentFormattingOnly() {
        InitializeResult result =
                new ProtosLanguageServer(code -> {}).initialize(new InitializeParams()).join();
        ServerCapabilities capabilities = result.getCapabilities();

        assertEquals(Boolean.TRUE, capabilities.getDocumentFormattingProvider().getLeft());
        assertNull(capabilities.getDocumentRangeFormattingProvider());
        assertNull(capabilities.getDocumentOnTypeFormattingProvider());
        assertEquals(Boolean.TRUE, capabilities.getDefinitionProvider().getLeft());
        assertEquals(Boolean.TRUE, capabilities.getReferencesProvider().getLeft());
        assertEquals(Boolean.TRUE, capabilities.getWorkspaceSymbolProvider().getLeft());
    }

    @Test
    void changedSourceYieldsOneFullDocumentEditOverTheOpenSnapshot() {
        List<ProtosDocumentSnapshot> seen = new ArrayList<>();
        ProtosLanguageServer server = server(snapshot -> {
            seen.add(snapshot);
            return success("value: 1\n");
        });
        server.textDocuments().didOpen(open(URI, 4, "value:1"));

        List<? extends TextEdit> edits = format(server, URI, options(4, true));

        assertEquals(List.of(new ProtosDocumentSnapshot(URI, 4, "value:1")), seen);
        assertEquals(1, edits.size());
        assertEquals(new Range(new Position(0, 0), new Position(0, 7)), edits.get(0).getRange());
        assertEquals("value: 1\n", edits.get(0).getNewText());
    }

    @Test
    void fullDocumentRangeEndsAtExactUtf16PositionOfMultilineSource() {
        String source = "a:1\r\nb: \"\u00e9\uD83D\uDE00\"\nc:3";
        ProtosLanguageServer server = server(snapshot -> success("formatted\n"));
        server.textDocuments().didOpen(open(URI, 1, source));

        List<? extends TextEdit> edits = format(server, URI, options(4, true));

        assertEquals(1, edits.size());
        assertEquals(new Position(0, 0), edits.get(0).getRange().getStart());
        assertEquals(
                ProtosLspSourcePositions.position(source, source.length()),
                edits.get(0).getRange().getEnd());
        assertEquals(new Position(2, 3), edits.get(0).getRange().getEnd());
    }

    @Test
    void unchangedFailedAndUnopenedDocumentsYieldNoEdits() {
        ProtosLanguageServer unchanged = server(snapshot -> success(snapshot.characters()));
        unchanged.textDocuments().didOpen(open(URI, 1, "value: 1\n"));
        assertEquals(List.of(), format(unchanged, URI, options(4, true)));

        ProtosLanguageServer failed = server(snapshot -> new ProtosWholeDocumentFormatter.Result(
                ProtosWholeDocumentFormatter.Status.FAILURE,
                snapshot.characters(),
                java.util.Optional.of("parse failure")));
        failed.textDocuments().didOpen(open(URI, 1, "foo("));
        assertEquals(List.of(), format(failed, URI, options(4, true)));

        ProtosLanguageServer unopened = server(snapshot -> {
            throw new AssertionError("unopened documents must not be formatted");
        });
        assertEquals(List.of(), format(unopened, URI, options(4, true)));
    }

    @Test
    void staleSnapshotResultIsNotReturned() {
        ProtosLanguageServer[] holder = new ProtosLanguageServer[1];
        holder[0] = server(snapshot -> {
            // The open document advances while the formatter is in flight.
            holder[0].textDocuments().didChange(change(URI, 2, "other:2"));
            return success("value: 1\n");
        });
        holder[0].textDocuments().didOpen(open(URI, 1, "value:1"));

        assertEquals(List.of(), format(holder[0], URI, options(4, true)));
        assertEquals(
                new ProtosDocumentSnapshot(URI, 2, "other:2"),
                holder[0].textDocuments().currentSnapshot(URI).orElseThrow());
    }

    @Test
    void internalFormatterFailureCompletesRequestExceptionally() {
        IllegalStateException failure = new IllegalStateException("formatter bootstrap failed");
        ProtosLanguageServer server = server(snapshot -> {
            throw failure;
        });
        server.textDocuments().didOpen(open(URI, 1, "value:1"));

        CompletionException thrown = assertThrows(
                CompletionException.class,
                () -> server.getTextDocumentService()
                        .formatting(params(URI, options(4, true)))
                        .join());
        assertSame(failure, thrown.getCause());
    }

    @Test
    void realToolchainFormatterFormatsOpenBufferAndIgnoresEditorOptions() {
        ProtosLanguageServer server = new ProtosLanguageServer(code -> {});
        server.textDocuments().didOpen(open(URI, 1, "value:1"));

        for (FormattingOptions options : List.of(options(4, true), options(8, false))) {
            List<? extends TextEdit> edits = format(server, URI, options);
            assertEquals(1, edits.size());
            assertEquals(
                    new Range(new Position(0, 0), new Position(0, 7)),
                    edits.get(0).getRange());
            assertEquals("value: 1\n", edits.get(0).getNewText());
        }

        server.textDocuments().didChange(change(URI, 2, "value: 1\n"));
        assertEquals(List.of(), format(server, URI, options(8, false)));

        server.textDocuments().didChange(change(URI, 3, "foo("));
        assertEquals(List.of(), format(server, URI, options(4, true)));
        assertEquals(
                "foo(",
                server.textDocuments().currentSnapshot(URI).orElseThrow().characters());
    }

    @Test
    void bug022RealFormatterPreservesLeadingBlockComment() {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(
                open(URI, 1, "/* probe */\nx:  10\n"));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        assertEquals(
                "/* probe */\nx: 10\n",
                edits.get(0).getNewText());
    }

    @Test
    void bug022RealFormatterPreservesTrailingBlockComment() {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(
                open(URI, 1, "x:  10\n/* footer */"));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        assertEquals(
                "x: 10\n/* footer */\n",
                edits.get(0).getNewText());
    }

    @Test
    void bug024RealFormatterPreservesEndOfLineCommentsAfterBlankLines() {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(
                open(URI, 1, "a:1\n\nb:2 // note\nc:3"));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        assertEquals(
                new Range(new Position(0, 0), new Position(3, 3)),
                edits.get(0).getRange());
        assertEquals(
                "a: 1\n\nb: 2 // note\nc: 3\n",
                edits.get(0).getNewText());

        server.textDocuments().didChange(
                change(URI, 2, edits.get(0).getNewText()));
        assertEquals(List.of(), format(server, URI, options(8, false)));
    }

    @Test
    void i137RealFormatterFormatsUnaryAndBinaryTildeStably() {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(
                open(URI, 1, "x:a~ ~b& -c"));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        String formatted = edits.get(0).getNewText();
        assertEquals("x: a ~ ~b & -c\n", formatted);
        assertTrue(
                new com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore()
                        .parse(new ProtosDocumentSnapshot(URI, 2, formatted))
                        instanceof com.guillermomolina.protos.analysis.ProtosStaticParseResult.Parsed);

        server.textDocuments().didChange(change(URI, 2, formatted));
        assertEquals(List.of(), format(server, URI, options(8, false)));
    }

    @Test
    void i141RealFormatterFormatsAllThreeContextualForFormsStably() {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(
                open(URI, 1, "for(x in xs){x}\nfor(i,0,5){i}\nfor(i,10,0,-2){i}"));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        String formatted = edits.get(0).getNewText();
        assertEquals(
                "for(x in xs) { x }\nfor(i, 0, 5) { i }\nfor(i, 10, 0, -2) { i }\n",
                formatted);

        server.textDocuments().didChange(change(URI, 2, formatted));
        assertEquals(List.of(), format(server, URI, options(8, false)));
    }

    @Test
    void bug033RealFormatterRetainsNamedArgumentsAcrossEdits()
            throws Exception {
        String source = "value:f(third:3,first:1,second:2)";
        String expected =
                "value: f(third: 3, first: 1, second: 2)\n";

        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(open(URI, 1, source));

        List<? extends TextEdit> first =
                format(server, URI, options(4, true));

        assertEquals(1, first.size());
        assertEquals(expected, first.get(0).getNewText());

        server.textDocuments().didChange(
                change(URI, 2, first.get(0).getNewText()));

        assertEquals(
                List.of(),
                format(server, URI, options(8, false)));

        server.textDocuments().didChange(
                change(
                        URI,
                        3,
                        "value:f(first:1,second:2,third:3)"));

        List<? extends TextEdit> second =
                format(server, URI, options(8, false));

        assertEquals(1, second.size());
        assertEquals(
                "value: f(first: 1, second: 2, third: 3)\n",
                second.get(0).getNewText());

        server.textDocuments().didChange(
                change(URI, 4, second.get(0).getNewText()));

        assertEquals(
                List.of(),
                format(server, URI, options(4, true)));

        server.textDocuments().didChange(
                change(URI, 5, "f(a:1,a:2)"));

        assertEquals(
                List.of(),
                format(server, URI, options(4, true)));
    }

    @Test
    void bug032RealFormatterPreservesCaretOperandCommentInLsp() {
        String source =
                "f:()=>{\n"
                        + "^\n"
                        + "// keep return comment\n"
                        + "42\n"
                        + "}";

        String expected =
                "f: () => { ^\n"
                        + "    // keep return comment\n"
                        + "    42 }\n";

        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(open(URI, 1, source));

        List<? extends TextEdit> edits =
                format(server, URI, options(8, false));

        assertEquals(1, edits.size());
        assertEquals(expected, edits.get(0).getNewText());

        assertTrue(
                new com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore()
                        .parse(new ProtosDocumentSnapshot(URI, 2, expected))
                        instanceof com.guillermomolina.protos.analysis
                                .ProtosStaticParseResult.Parsed);

        server.textDocuments().didChange(change(URI, 2, expected));

        assertEquals(
                List.of(),
                format(server, URI, options(4, true)));
    }

    @Test
    void bug040RealFormatterPreservesStructuralCommentsAndIsIdempotent() {
        String[] sources = {
            "%{\n"
                        + "    0: 1 // next\n"
                        + "    1: 2\n"
                        + "}",
            "%{\n"
                        + "    0: 1\n"
                        + "    // between\n"
                        + "    1: 2\n"
                        + "}",
            "%{\n"
                        + "    0: 1 // trailing\n"
                        + "    // first\n"
                        + "\n"
                        + "    // second\n"
                        + "    1: 2\n"
                        + "\n"
                        + "    2: 3\n"
                        + "}",
            "%{\n"
                        + "    0: 1\n"
                        + "    // repeated\n"
                        + "    1: 2\n"
                        + "    // repeated\n"
                        + "    2: 3\n"
                        + "}",
            "{\n"
                        + "    first: 1 // next\n"
                        + "    second: 2\n"
                        + "}",
            "{\n"
                        + "    first: 1\n"
                        + "    // between\n"
                        + "    second: 2\n"
                        + "}",
            "{\n"
                        + "    first: 1 // trailing\n"
                        + "    // first\n"
                        + "\n"
                        + "    // second\n"
                        + "    second: 2\n"
                        + "\n"
                        + "    third: 3\n"
                        + "}",
            "{\n"
                        + "    first: 1\n"
                        + "    // repeated\n"
                        + "    second: 2\n"
                        + "    // repeated\n"
                        + "    third: 3\n"
                        + "}",
            "{\n"
                        + "    mapping: %{\n"
                        + "        0: {\n"
                        + "            first: 1\n"
                        + "            // repeated\n"
                        + "            second: 2\n"
                        + "        } // trailing\n"
                        + "        // repeated\n"
                        + "\n"
                        + "        1: 2\n"
                        + "    }\n"
                        + "    // repeated\n"
                        + "    action: () => {\n"
                        + "        mapping: %{\n"
                        + "            0: 1\n"
                        + "            // repeated\n"
                        + "            1: 2\n"
                        + "        }\n"
                        + "        // repeated\n"
                        + "        mapping\n"
                        + "    }\n"
                        + "}"
        };

        for (String source : sources) {
            ProtosLanguageServer server = new ProtosLanguageServer(code -> {});
            server.textDocuments().didOpen(open(URI, 1, source));
            List<? extends TextEdit> edits = format(server, URI, options(4, true));
            assertEquals(1, edits.size(), source);
            TextEdit edit = edits.get(0);
            assertEquals(new Position(0, 0), edit.getRange().getStart(), source);
            assertEquals(
                    ProtosLspSourcePositions.position(source, source.length()),
                    edit.getRange().getEnd(),
                    source);
            assertEquals(source + "\n", edit.getNewText(), source);
            // The fixture returns a single whole-document replacement.
            String applied = edit.getNewText();
            server.textDocuments().didChange(change(URI, 2, applied));
            assertEquals(List.of(), format(server, URI, options(4, true)), source);
        }
    }

    @Test
    void bug040RealFormatterFailsClosedForUnconsumedParameterComment() {
        String source = "(x /* unconsumed */) => \"/* unconsumed */\"";
        assertTrue(
                new com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore()
                        .parse(new ProtosDocumentSnapshot(URI, 1L, source))
                        instanceof com.guillermomolina.protos.analysis
                                .ProtosStaticParseResult.Parsed);
        ProtosLanguageServer server = new ProtosLanguageServer(code -> {});
        server.textDocuments().didOpen(open(URI, 1, source));
        // Guest formatter rejection crosses the existing bootstrap boundary
        // as IOException; the LSP completes exceptionally without returning edits.
        CompletionException failure = assertThrows(
                CompletionException.class,
                () -> format(server, URI, options(4, true)));
        java.io.IOException cause = org.junit.jupiter.api.Assertions.assertInstanceOf(
                java.io.IOException.class, failure.getCause());
        assertTrue(cause.getMessage().contains(
                "bundled TOOL010 structural formatter did not return String"));
        assertTrue(cause.getMessage().contains("state=FAILED"));
    }

    @Test
    void i177OutputRejectedByVerificationYieldsNoEdits(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tool) throws Exception {
        java.nio.file.Path tools = java.nio.file.Path.of("protos", "tools", "formatter");
        java.nio.file.Files.createDirectories(tool.resolve("main"));
        for (String file : List.of(
                "main/module.protos",
                "Structural.protos",
                "Preservation.protos",
                "PreservesSource.protos")) {
            java.nio.file.Files.copy(tools.resolve(file), tool.resolve(file));
        }
        // This formatter drops the comment.
        java.nio.file.Files.writeString(
                tool.resolve("FormatStructural.protos"), "\"a: 1\\nb: 2\\n\"\n");

        List<ProtosWholeDocumentFormatter.Result> results = new ArrayList<>();
        ProtosLanguageServer server = server(snapshot -> {
            try (var host = com.guillermomolina.protos.execution.ProtosPolyglotRuntimeHost.open()) {
                results.add(ProtosWholeDocumentFormatter.format(
                        java.nio.file.Path.of("protos", "lib", "core"),
                        tool,
                        new com.guillermomolina.protos.execution
                                .ProtosStandardLibraryModuleResolver(
                                        java.nio.file.Path.of("protos", "lib")),
                        snapshot,
                        ignored -> {},
                        host));
                return results.get(0);
            }
        });
        server.textDocuments().didOpen(open(URI, 1, "a:1\n// note\nb:2"));

        assertEquals(List.of(), format(server, URI, options(4, true)));
        assertEquals(1, results.size());
        assertEquals(ProtosWholeDocumentFormatter.Status.FAILURE, results.get(0).status());
    }

    @Test
    void i176RealFormatterPreservesContextualMatchSyntax() {
        String source =
                "match( x ){\n"
                        + "0:{ x: 10 }\n"
                        + "[Capture]:(k=>k)\n"
                        + "Any:null\n"
                        + "}";

        String expected =
                "match(x) {\n"
                        + "    0: { x: 10 }\n"
                        + "    [Capture]: (k => k)\n"
                        + "    Any: null\n"
                        + "}\n";

        assertRealFormatting(source, expected);
    }

    @Test
    void i176RealFormatterPreservesContextualMatchHeaderComments() {
        String source = "match /* a */ ( /* b */ x /* c */ ) /* d */ { 0: 1; Any: () => 2 }";

        String expected =
                "match /* a */ (/* b */ x /* c */) /* d */ { 0: 1; Any: () => 2 }\n";

        assertRealFormatting(source, expected);
    }

    @Test
    void i176RealFormatterIsIdempotentForNestedContextualMatchComments() {
        String source =
                "match /* outer */ (a) {\n"
                        + "    0: match(/* inner */ b) /* table */ {\n"
                        + "        1: /* value */ 2\n"
                        + "        // between\n"
                        + "        Any: 3\n"
                        + "    }\n"
                        + "    Any: 4\n"
                        + "}";

        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});
        server.textDocuments().didOpen(open(URI, 1, source));

        List<? extends TextEdit> edits =
                format(server, URI, options(4, true));
        assertEquals(1, edits.size());
        String formatted = edits.get(0).getNewText();
        for (String comment : List.of(
                "/* outer */", "/* inner */", "/* table */", "/* value */", "// between")) {
            assertEquals(
                    2,
                    formatted.split(java.util.regex.Pattern.quote(comment), -1).length,
                    comment + " exactly once in\n" + formatted);
        }
        assertTrue(formatted.startsWith("match /* outer */ (a) {"), formatted);

        com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore analysis =
                new com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore();
        var originalView = analysis.sourceLayout(new ProtosDocumentSnapshot(URI, 10L, source));
        var formattedView = analysis.sourceLayout(new ProtosDocumentSnapshot(URI, 11L, formatted));
        assertInstanceOf(
                com.guillermomolina.protos.parser.ast.SurfaceContextualMatch.class,
                formattedView.program().expressions().get(0));
        var originalComments = originalView.preservationProjection().comments();
        var formattedComments = formattedView.preservationProjection().comments();
        assertEquals(originalComments.size(), formattedComments.size(), formatted);
        for (int index = 0; index < originalComments.size(); index++) {
            assertEquals(originalComments.get(index).rawText(),
                    formattedComments.get(index).rawText(), formatted);
            assertEquals(originalComments.get(index).boundaryKind(),
                    formattedComments.get(index).boundaryKind(), formatted);
            assertEquals(originalComments.get(index).preceding(),
                    formattedComments.get(index).preceding(), formatted);
            assertEquals(originalComments.get(index).following(),
                    formattedComments.get(index).following(), formatted);
        }
        assertEquals(
                spanIndependentCanonical(originalView.program()),
                spanIndependentCanonical(formattedView.program()),
                formatted);

        server.textDocuments().didChange(change(URI, 2, formatted));

        assertEquals(
                List.of(),
                format(server, URI, options(4, true)));
    }

    @Test
    void i176RealFormatterKeepsEmbeddedTableAndColonCommentsOnTheirBoundaries() {
        assertRealTableFormatting(
                "match(x){ /* empty */ }",
                "match(x) { /* empty */ }\n");
        assertRealTableFormatting(
                "match(x){/* first */ 0:1}",
                "match(x) { /* first */ 0: 1 }\n");
        assertRealTableFormatting(
                "match(x){0/* before */:/* after */1}",
                "match(x) { 0 /* before */: /* after */ 1 }\n");
        assertRealTableFormatting(
                "match(x){0:1/* last */}",
                "match(x) { 0: 1 /* last */ }\n");
    }

    private static void assertRealTableFormatting(String source, String expected) {
        assertRealFormatting(source, expected);

        com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore analysis =
                new com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore();
        var originalView = analysis.sourceLayout(new ProtosDocumentSnapshot(URI, 20L, source));
        var formattedView = analysis.sourceLayout(new ProtosDocumentSnapshot(URI, 21L, expected));
        assertInstanceOf(
                com.guillermomolina.protos.parser.ast.SurfaceContextualMatch.class,
                formattedView.program().expressions().get(0));
        var originalComments = originalView.preservationProjection().comments();
        var formattedComments = formattedView.preservationProjection().comments();
        assertEquals(originalComments.size(), formattedComments.size(), expected);
        for (int index = 0; index < originalComments.size(); index++) {
            assertEquals(originalComments.get(index).rawText(),
                    formattedComments.get(index).rawText(), expected);
            assertEquals(originalComments.get(index).boundaryKind(),
                    formattedComments.get(index).boundaryKind(), expected);
            assertEquals(originalComments.get(index).preceding(),
                    formattedComments.get(index).preceding(), expected);
            assertEquals(originalComments.get(index).following(),
                    formattedComments.get(index).following(), expected);
        }
        assertEquals(
                spanIndependentCanonical(originalView.program()),
                spanIndependentCanonical(formattedView.program()),
                expected);
    }

    private static String spanIndependentCanonical(
            com.guillermomolina.protos.parser.ast.SurfaceSequence program) {
        return new com.guillermomolina.protos.semantic.Canonicalizer()
                .canonicalize(program)
                .toString()
                .replaceAll("SourceSpan\\[[^\\]]*\\]", "");
    }

    private static void assertRealFormatting(String source, String expected) {
        ProtosLanguageServer server =
                new ProtosLanguageServer(code -> {});

        server.textDocuments().didOpen(open(URI, 1, source));

        List<? extends TextEdit> edits =
                format(server, URI, options(4, true));

        assertEquals(1, edits.size());
        assertEquals(expected, edits.get(0).getNewText());

        server.textDocuments().didChange(change(URI, 2, expected));

        assertEquals(
                List.of(),
                format(server, URI, options(4, true)));
    }

    private static ProtosLanguageServer server(ProtosLspDocumentFormatter formatter) {
        return new ProtosLanguageServer(
                code -> {}, new ProtosProjectFileBindingProvider(), formatter);
    }

    private static ProtosWholeDocumentFormatter.Result success(String source) {
        return new ProtosWholeDocumentFormatter.Result(
                ProtosWholeDocumentFormatter.Status.SUCCESS,
                source,
                java.util.Optional.empty());
    }

    private static List<? extends TextEdit> format(
            ProtosLanguageServer server, String uri, FormattingOptions options) {
        List<? extends TextEdit> edits =
                server.getTextDocumentService().formatting(params(uri, options)).join();
        assertTrue(edits.size() <= 1);
        return edits;
    }

    private static DocumentFormattingParams params(String uri, FormattingOptions options) {
        return new DocumentFormattingParams(new TextDocumentIdentifier(uri), options);
    }

    private static FormattingOptions options(int tabSize, boolean insertSpaces) {
        return new FormattingOptions(tabSize, insertSpaces);
    }

    private static DidOpenTextDocumentParams open(String uri, int version, String text) {
        return new DidOpenTextDocumentParams(new TextDocumentItem(uri, "protos", version, text));
    }

    private static DidChangeTextDocumentParams change(String uri, int version, String text) {
        return new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, version),
                List.of(new TextDocumentContentChangeEvent(text)));
    }
}
