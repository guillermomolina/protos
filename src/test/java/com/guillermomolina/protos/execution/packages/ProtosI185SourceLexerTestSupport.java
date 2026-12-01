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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Shared staging, execution, record framing and oracle support for the I185 protos-source
 * differential tests.
 *
 * <p>Guest operations run through the production package route: a staged workspace is planned
 * from its manifest and exact lock and executed by {@link ProtosPackageRunDriver} in an
 * initialized Process, without Network, Resolver, Entropy, Clock or Filesystem grants. Source
 * texts reach the guest only as Base64url process arguments. The Java lexer is used exclusively
 * as a test oracle. The record format is test-local and parsed fail-closed.</p>
 */
abstract class ProtosI185SourceLexerTestSupport extends ProtosPackageRunDriverTestSupport {
    static final Path SOURCE_PACKAGE = Path.of("protos", "packages", "source");
    static final Path DEPENDENT_FIXTURE =
            Path.of("protos", "tests", "package-tool", "source-lexer");
    static final Set<String> ROLES = Set.of(
            "plain", "comment", "string", "escape", "number", "languageVariable", "control",
            "literal", "operator", "punctuation", "invalid");

    /** Intended lexical classification of an input. */
    enum Expect {
        VALID,
        INVALID,
        EITHER
    }

    /** Completed guest run with its captured standard output. */
    record GuestRun(ProtosExecutionOutcome outcome, String stdout) {
        List<String> lines() {
            return stdout.lines().toList();
        }

        GuestRun requireCompleted() {
            if (outcome.state() != ProtosExecutionOutcome.State.COMPLETED) {
                fail("guest run did not complete: " + outcome.state() + " "
                        + outcome.failureDiagnosticTrace() + "\n" + tail(stdout));
            }
            return this;
        }
    }

    /** One serialized piece, run or diagnostic. */
    record Piece(String kind, int start, int end, String raw, String lexeme, String escapes) {}

    /** Every record emitted for one source. */
    static final class Records {
        boolean strictOk;
        String rejectCode;
        int rejectStart;
        int rejectEnd;
        final List<Piece> strict = new ArrayList<>();
        final List<Piece> recovered = new ArrayList<>();
        final List<Piece> diagnostics = new ArrayList<>();
        final List<Piece> runs = new ArrayList<>();
        final List<Piece> highlightDiagnostics = new ArrayList<>();
    }

    /** One fenced block of a Markdown document, with its parser-extracted source. */
    record Block(int document, int ordinal, String source, Records records) {}

    /** One oracle piece in Unicode scalar positions. */
    record OraclePiece(String kind, int start, int end, String raw, String lexeme) {}

    /** Java oracle outcome: pieces when accepted, else the rejected scalar offset. */
    record Oracle(List<OraclePiece> pieces, int rejectScalar) {
        boolean accepted() {
            return pieces != null;
        }
    }

    // Staging and execution --------------------------------------------------------------------

    /** Stages the dependent fixture with an exact copy of the package as member {@code source}. */
    Path stageDependentProject(String name) throws Exception {
        Path project = temporaryRoot.resolve(name).resolve("project");
        copyTree(DEPENDENT_FIXTURE, project);
        copyTree(SOURCE_PACKAGE, project.resolve("source"));
        assumeSecureConfinement(project);
        return project;
    }

    static GuestRun run(Path project, String entry, List<String> arguments) throws Exception {
        CapturingWritableBackend stdout = new CapturingWritableBackend();
        ProtosWorkspaceRunDriver.Request request =
                new ProtosWorkspaceRunDriver.Request(
                        CORE,
                        TOOL_ROOT,
                        project,
                        new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY),
                        entry,
                        List.copyOf(arguments),
                        exactEnvironmentDomain(),
                        List.<com.guillermomolina.protos.runtime.ProtosEnvironmentValue.NativeEntry>of(),
                        null,
                        stdout,
                        null,
                        null,
                        "UTF8",
                        null);
        ProtosExecutionOutcome outcome =
                ProtosPackageRunDriver.execute(
                        request,
                        identity -> {
                            throw new IOException("workspace-only project has no externals");
                        },
                        ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE,
                        ProtosStandaloneHostedExecution.ResolverGrant.NONE,
                        ProtosStandaloneHostedExecution.EntropyGrant.NONE,
                        ProtosStandaloneHostedExecution.ClockGrant.NONE,
                        ProtosStandaloneHostedExecution.ExecutionGrant.NONE);
        return new GuestRun(outcome, stdout.utf8());
    }

    static String encode(String text) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    static String decodeField(String field) {
        if (".".equals(field)) {
            return "";
        }
        return new String(Base64.getUrlDecoder().decode(field), StandardCharsets.UTF_8);
    }

    /** Exact strict UTF-8 text: no BOM removal and no newline translation. */
    static String exactUtf8(Path file) throws IOException {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Files.readAllBytes(file)))
                    .toString();
        } catch (CharacterCodingException failure) {
            throw new IOException("not valid UTF-8: " + file, failure);
        }
    }

    /** Lexes every source in one guest Process and parses the framed records. */
    static List<Records> lexInGuest(Path project, List<String> sources) throws Exception {
        List<String> arguments = new ArrayList<>();
        arguments.add("lex");
        for (String source : sources) {
            arguments.add(encode(source));
        }
        GuestRun run = run(project, "Main", arguments).requireCompleted();
        Frames frames = new Frames(run.lines());
        List<Records> result = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            frames.expect("INPUT " + i);
            result.add(frames.records());
        }
        frames.expect("DONE " + sources.size());
        frames.end();
        return result;
    }

    /** Extracts and lexes the {@code protos} fenced blocks of every document in one Process. */
    static List<Block> markdownInGuest(Path project, List<String> documents) throws Exception {
        List<String> arguments = new ArrayList<>();
        arguments.add("markdown");
        for (String document : documents) {
            arguments.add(encode(document));
        }
        GuestRun run = run(project, "Main", arguments).requireCompleted();
        Frames frames = new Frames(run.lines());
        List<Block> blocks = new ArrayList<>();
        for (int document = 0; document < documents.size(); document++) {
            String[] header = frames.fields("DOCUMENT", 3);
            frames.require(Integer.parseInt(header[1]) == document, "document ordinal");
            int count = Integer.parseInt(header[2]);
            for (int ordinal = 0; ordinal < count; ordinal++) {
                String[] block = frames.fields("BLOCK", 3);
                frames.require(Integer.parseInt(block[1]) == ordinal, "block ordinal");
                blocks.add(new Block(document, ordinal, decodeField(block[2]), frames.records()));
            }
        }
        frames.expect("DONE " + documents.size());
        frames.end();
        return blocks;
    }

    /** Fail-closed reader of the test-local record framing. */
    static final class Frames {
        private final List<String> lines;
        private int next;

        Frames(List<String> lines) {
            this.lines = lines;
        }

        void require(boolean condition, String what) {
            if (!condition) {
                fail("malformed guest records (" + what + ") at line " + next + ": "
                        + (next - 1 < lines.size() && next > 0 ? lines.get(next - 1) : "<none>"));
            }
        }

        String line() {
            require(next < lines.size(), "truncated output");
            return lines.get(next++);
        }

        void expect(String exact) {
            String line = line();
            require(exact.equals(line), "expected '" + exact + "'");
        }

        String[] fields(String tag, int count) {
            String[] fields = line().split(" ", -1);
            require(fields.length == count && tag.equals(fields[0]), "expected " + tag + " record");
            return fields;
        }

        void end() {
            require(next == lines.size(), "unconsumed output");
        }

        Records records() {
            Records records = new Records();
            String[] strict = line().split(" ", -1);
            require("STRICT".equals(strict[0]), "expected STRICT");
            if ("OK".equals(strict[1]) && strict.length == 3) {
                records.strictOk = true;
                int count = Integer.parseInt(strict[2]);
                for (int i = 0; i < count; i++) {
                    records.strict.add(piece("P"));
                }
            } else {
                require("REJECT".equals(strict[1]) && strict.length == 5, "STRICT outcome");
                records.rejectCode = strict[2];
                records.rejectStart = Integer.parseInt(strict[3]);
                records.rejectEnd = Integer.parseInt(strict[4]);
            }
            String[] recover = fields("RECOVER", 3);
            int pieces = Integer.parseInt(recover[1]);
            int diagnostics = Integer.parseInt(recover[2]);
            for (int i = 0; i < pieces; i++) {
                records.recovered.add(piece("R"));
            }
            for (int i = 0; i < diagnostics; i++) {
                records.diagnostics.add(diagnostic("D"));
            }
            String[] highlight = fields("HIGHLIGHT", 3);
            int runs = Integer.parseInt(highlight[1]);
            int highlightDiagnostics = Integer.parseInt(highlight[2]);
            for (int i = 0; i < runs; i++) {
                String[] run = fields("H", 5);
                records.runs.add(new Piece(run[1], Integer.parseInt(run[2]),
                        Integer.parseInt(run[3]), decodeField(run[4]), null, "-"));
            }
            for (int i = 0; i < highlightDiagnostics; i++) {
                records.highlightDiagnostics.add(diagnostic("HD"));
            }
            expect("END");
            return records;
        }

        private Piece piece(String tag) {
            String[] fields = fields(tag, 8);
            boolean nullLexeme = "N".equals(fields[5]);
            require(nullLexeme ? ".".equals(fields[6]) : "S".equals(fields[5]), "lexeme flag");
            return new Piece(fields[1], Integer.parseInt(fields[2]), Integer.parseInt(fields[3]),
                    decodeField(fields[4]), nullLexeme ? null : decodeField(fields[6]), fields[7]);
        }

        private Piece diagnostic(String tag) {
            String[] fields = fields(tag, 4);
            return new Piece(fields[1], Integer.parseInt(fields[2]), Integer.parseInt(fields[3]),
                    null, null, "-");
        }
    }

    // Oracle ----------------------------------------------------------------------------------

    /** Scalar index of every UTF-16 offset 0..length (surrogate pairs count once). */
    static int[] scalarIndex(String source) {
        int[] index = new int[source.length() + 1];
        int scalar = 0;
        int offset = 0;
        while (offset < source.length()) {
            int width = Character.charCount(source.codePointAt(offset));
            for (int i = 0; i < width; i++) {
                index[offset + i] = scalar;
            }
            offset += width;
            scalar++;
        }
        index[source.length()] = scalar;
        return index;
    }

    /** Runs the existing Java lexer as an oracle, merging tokens and trivia in source order. */
    static Oracle oracle(String source) {
        int[] scalars = scalarIndex(source);
        List<OraclePiece> pieces = new ArrayList<>();
        List<ProtosLexer.TriviaOccurrence> trivia = new ArrayList<>();
        List<TokenOccurrence> tokens;
        try {
            tokens = new ProtosLexer(source).tokenizeOccurrencesWithTrivia(trivia::add);
        } catch (ProtosLexer.LexicalError failure) {
            int offset = failure.offset().orElseThrow();
            return new Oracle(null, scalars[Math.min(offset, source.length())]);
        }
        for (TokenOccurrence token : tokens) {
            int start = token.span().startOffset();
            int end = token.span().endOffset();
            pieces.add(new OraclePiece(
                    token.token().type().name(), scalars[start], scalars[end],
                    source.substring(start, end), token.token().lexeme()));
        }
        for (ProtosLexer.TriviaOccurrence occurrence : trivia) {
            int start = occurrence.span().startOffset();
            int end = occurrence.span().endOffset();
            pieces.add(new OraclePiece(
                    occurrence.kind().name(), scalars[start], scalars[end],
                    source.substring(start, end), null));
        }
        pieces.sort(Comparator.comparingInt(OraclePiece::start)
                .thenComparingInt(piece -> "EOF".equals(piece.kind()) ? 1 : 0));
        return new Oracle(pieces, -1);
    }

    // Verification ----------------------------------------------------------------------------

    /**
     * Checks one record set: the intended classification, exact agreement with the Java oracle,
     * strict/recovery agreement, the lossless partitions and the highlight contract. Failures
     * name {@code label} and the offending region.
     */
    static void verify(String label, String source, Records records, Expect expect) {
        Oracle oracle = oracle(source);
        int length = source.codePointCount(0, source.length());
        if (expect == Expect.VALID) {
            assertTrue(oracle.accepted(), label + ": fixture labelled VALID is rejected by the Java lexer");
        } else if (expect == Expect.INVALID) {
            assertTrue(!oracle.accepted(), label + ": fixture labelled INVALID is accepted by the Java lexer");
        }
        verifyPartition(label + " (recovery)", source, length, records.recovered, true);
        if (oracle.accepted()) {
            assertTrue(records.strictOk, label + ": guest rejected oracle-valid source at "
                    + records.rejectCode + " [" + records.rejectStart + ", " + records.rejectEnd + ")");
            verifyPartition(label + " (strict)", source, length, records.strict, true);
            assertEquals(oracle.pieces().size(), records.strict.size(), label + ": piece count");
            for (int i = 0; i < records.strict.size(); i++) {
                OraclePiece expected = oracle.pieces().get(i);
                Piece actual = records.strict.get(i);
                String where = label + ": piece " + i + " " + expected;
                assertEquals(expected.kind(), actual.kind(), where);
                assertEquals(expected.start(), actual.start(), where);
                assertEquals(expected.end(), actual.end(), where);
                assertEquals(expected.raw(), actual.raw(), where);
                assertEquals(expected.lexeme(), actual.lexeme(), where);
                if ("STRING".equals(actual.kind())) {
                    verifyEscapeSpans(where, actual);
                } else {
                    assertEquals("-", actual.escapes(), where);
                }
            }
            assertTrue(records.diagnostics.isEmpty(), label + ": recovery diagnosed valid source");
            assertEquals(records.strict, records.recovered, label + ": strict and recovering results differ");
        } else {
            assertTrue(!records.strictOk, label + ": guest accepted source the oracle rejects at scalar "
                    + oracle.rejectScalar());
            assertTrue(records.rejectStart <= oracle.rejectScalar()
                            && oracle.rejectScalar() <= records.rejectEnd,
                    label + ": oracle error scalar " + oracle.rejectScalar() + " outside guest region "
                            + records.rejectCode + " [" + records.rejectStart + ", "
                            + records.rejectEnd + ")");
            assertTrue(!records.diagnostics.isEmpty(), label + ": recovery lost the diagnostic");
            assertEquals(
                    new Piece(records.rejectCode, records.rejectStart, records.rejectEnd, null, null, "-"),
                    records.diagnostics.get(0), label + ": strict rejection differs from the first diagnostic");
        }
        int errors = 0;
        for (Piece piece : records.recovered) {
            if ("ERROR".equals(piece.kind())) {
                assertTrue(errors < records.diagnostics.size(), label + ": ERROR without diagnostic");
                Piece diagnostic = records.diagnostics.get(errors++);
                assertEquals(piece.start(), diagnostic.start(), label + ": ERROR/diagnostic span");
                assertEquals(piece.end(), diagnostic.end(), label + ": ERROR/diagnostic span");
                assertEquals(null, piece.lexeme(), label + ": ERROR lexeme");
            } else if ("STRING".equals(piece.kind())) {
                verifyEscapeSpans(label + ": recovered " + piece, piece);
            }
        }
        assertEquals(records.diagnostics.size(), errors, label + ": one diagnostic per ERROR");
        verifyHighlight(label, source, length, records);
    }

    static void verifyHighlight(String label, String source, int length, Records records) {
        verifyPartition(label + " (highlight)", source, length, records.runs, false);
        assertEquals(records.diagnostics, records.highlightDiagnostics, label + ": highlight diagnostics");
        BitSet escapes = new BitSet();
        for (Piece piece : records.recovered) {
            if ("STRING".equals(piece.kind()) && !"-".equals(piece.escapes())) {
                for (String span : piece.escapes().split(",")) {
                    String[] bounds = span.split(":");
                    escapes.set(Integer.parseInt(bounds[0]), Integer.parseInt(bounds[1]));
                }
            }
        }
        BitSet escapeRuns = new BitSet();
        for (int i = 0; i < records.runs.size(); i++) {
            Piece run = records.runs.get(i);
            assertTrue(ROLES.contains(run.kind()), label + ": unknown role " + run);
            if (i > 0) {
                assertTrue(!records.runs.get(i - 1).kind().equals(run.kind()),
                        label + ": adjacent runs share a role at " + run);
            }
            if ("escape".equals(run.kind())) {
                escapeRuns.set(run.start(), run.end());
            }
        }
        assertEquals(escapes, escapeRuns, label + ": escape runs differ from String escape spans");
    }

    static void verifyEscapeSpans(String where, Piece piece) {
        if ("-".equals(piece.escapes())) {
            return;
        }
        int previous = piece.start();
        for (String span : piece.escapes().split(",")) {
            String[] bounds = span.split(":");
            int start = Integer.parseInt(bounds[0]);
            int end = Integer.parseInt(bounds[1]);
            assertTrue(previous <= start && start < end && end <= piece.end(), where + " escape " + span);
            int offset = piece.raw().offsetByCodePoints(0, start - piece.start());
            assertEquals('\\', piece.raw().charAt(offset), where + " escape " + span);
            previous = end;
        }
    }

    /**
     * Checks an exact ordered partition. Lexer results ({@code withEof}) must be nonempty and
     * end with exactly one EOF at {@code [length, length)} with empty raw text; every other
     * entry has positive length. Highlight runs have no EOF and are empty only for empty input.
     */
    static void verifyPartition(
            String label, String source, int length, List<Piece> pieces, boolean withEof) {
        if (withEof) {
            assertTrue(!pieces.isEmpty(), label + ": empty piece Array");
        }
        StringBuilder rebuilt = new StringBuilder();
        int expected = 0;
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            boolean last = i == pieces.size() - 1;
            assertEquals(expected, piece.start(), label + ": gap or overlap before " + piece);
            if (withEof && last) {
                assertEquals("EOF", piece.kind(), label + ": final piece");
                assertEquals(length, piece.start(), label + ": EOF position");
                assertEquals(length, piece.end(), label + ": EOF position");
                assertEquals("", piece.raw(), label + ": EOF raw text");
                assertEquals("", piece.lexeme(), label + ": EOF lexeme");
            } else {
                assertTrue(!"EOF".equals(piece.kind()), label + ": EOF before the end at " + i);
                assertTrue(piece.end() > piece.start(), label + ": empty piece " + piece);
                assertEquals(piece.end() - piece.start(),
                        piece.raw().codePointCount(0, piece.raw().length()), label + ": span " + piece);
            }
            rebuilt.append(piece.raw());
            expected = piece.end();
        }
        assertEquals(length, expected, label + ": coverage");
        assertEquals(source, rebuilt.toString(), label + ": reconstruction");
    }

    static String tail(String text) {
        return text.length() <= 4000 ? text : text.substring(text.length() - 4000);
    }
}
