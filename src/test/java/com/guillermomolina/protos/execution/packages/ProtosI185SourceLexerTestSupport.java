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
import java.util.List;
import java.util.Set;

/** Hosted direct-file execution and fail-closed differential framing for source analysis. */
abstract class ProtosI185SourceLexerTestSupport {
    static final Path CORE = Path.of("protos", "lib", "core");
    static final Path SOURCE_LIBRARY = Path.of("protos", "lib", "source");
    static final Path APPLICATION_FIXTURE = Path.of("protos", "tests", "parser", "source");
    static final Path PUBLIC_CONTRACTS = Path.of("protos", "tests", "conformance", "library", "source");
    static final Path BENCHMARKS = Path.of("protos", "benchmarks", "source");
    @org.junit.jupiter.api.io.TempDir Path temporaryRoot;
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
    record GuestRun(boolean completed, String diagnostic, String stdout) {
        GuestRun(ProtosExecutionOutcome outcome, String stdout) {
            this(outcome.state() == ProtosExecutionOutcome.State.COMPLETED,
                    outcome.state() + " " + outcome.failureDiagnosticTrace(), stdout);
        }

        List<String> lines() {
            return stdout.lines().toList();
        }

        GuestRun requireCompleted() {
            assertTrue(completed, "guest run did not complete: " + diagnostic + "\n" + tail(stdout));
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

    /** Captured lexical observation shape; its historical record name is part of the encoding. */
    record OraclePiece(String kind, int start, int end, String raw, String lexeme) {}

    // Staging and execution --------------------------------------------------------------------

    /** Stages only the independent application; the frontend comes from the Standard Library. */
    Path stageDependentProject(String name) throws Exception {
        Path project = Files.createDirectories(temporaryRoot.resolve(name).resolve("project"));
        Files.copy(APPLICATION_FIXTURE.resolve("Main.protos"), project.resolve("Main.protos"));
        assumeSecureConfinement(project);
        return project;
    }

    static void assumeSecureConfinement(Path root) throws Exception {
        try (ProtosNioReadOnlyTreeFilesystemBackend backend =
                new ProtosNioReadOnlyTreeFilesystemBackend(root)) {
            org.junit.jupiter.api.Assumptions.assumeTrue(
                    backend.secureConfinementAvailable(), "host provider has no SecureDirectoryStream");
        }
    }

    static GuestRun run(Path project, String entry, List<String> arguments) throws Exception {
        java.io.ByteArrayOutputStream stdout = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream stderr = new java.io.ByteArrayOutputStream();
        Path file = project.resolve(entry.endsWith(".protos") ? entry : entry + ".protos");
        ProtosExecutionOutcome outcome = ProtosStandaloneHostedExecution.executeFile(
                CORE, file, List.copyOf(arguments),
                new java.io.ByteArrayInputStream(new byte[0]), stdout, stderr);
        return new GuestRun(outcome, stdout.toString(StandardCharsets.UTF_8));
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

    // Historical reference verification --------------------------------------------------------

    /**
     * Keeps the full lexer/recovery/highlight contract for every input. Historical comparisons
     * are admitted only for exactly matching source text. The small bounded captures compare
     * complete observations; exhaustive captures compare their complete normalized digests.
     */
    static void verify(String label, String source, Records records, Expect expect) {
        HistoricalFrontendReferences.Baseline bounded = HistoricalFrontendReferences.find("lexer", source);
        HistoricalFrontendReferences.Corpus corpus = HistoricalFrontendReferences.corpus(
                HistoricalFrontendReferences.label(label), source);
        if (label.startsWith("VALID ") || label.startsWith("INVALID ") || label.startsWith("RECOVERY ")) {
            assertTrue(bounded != null, label + ": missing independent bounded expectation");
        }
        Integer rejection = null;
        if (bounded != null) {
            rejection = HistoricalFrontendReferences.lexerRejection(bounded.projection());
        } else if (corpus != null) {
            rejection = corpus.rejectScalar();
        }
        if (rejection == null) {
            HistoricalFrontendReferences.unreferenced(label, source);
        } else {
            assertEquals(rejection < 0, records.strictOk, label + ": historical lexical classification");
        }
        int length = source.codePointCount(0, source.length());
        if (expect == Expect.VALID) {
            assertTrue(records.strictOk, label + ": fixture labelled VALID was rejected");
        } else if (expect == Expect.INVALID) {
            assertTrue(!records.strictOk, label + ": fixture labelled INVALID was accepted");
        }
        verifyPartition(label + " (recovery)", source, length, records.recovered, true);
        if (records.strictOk) {
            verifyPartition(label + " (strict)", source, length, records.strict, true);
            List<OraclePiece> normalized = new ArrayList<>();
            for (int i = 0; i < records.strict.size(); i++) {
                Piece actual = records.strict.get(i);
                normalized.add(new OraclePiece(actual.kind(), actual.start(), actual.end(),
                        actual.raw(), actual.lexeme()));
                String where = label + ": piece " + i + " " + actual;
                if ("STRING".equals(actual.kind())) {
                    verifyEscapeSpans(where, actual);
                } else {
                    assertEquals("-", actual.escapes(), where);
                }
            }
            String observation = HistoricalFrontendReferences.observe(List.of(normalized, -1));
            if (bounded != null) {
                // Includes list length, order, every kind, spelling, lexeme and scalar span.
                assertEquals(bounded.projection(), observation, label + ": complete lexical projection");
            }
            if (corpus != null) {
                assertEquals("OK", corpus.lexicalStatus(), label + ": lexical classification");
                assertEquals(corpus.lexicalDigest(), HistoricalFrontendReferences.hash(observation),
                        label + ": complete lexical projection digest");
            }
            assertTrue(records.diagnostics.isEmpty(), label + ": recovery diagnosed valid source");
            assertEquals(records.strict, records.recovered, label + ": strict and recovering results differ");
        } else {
            if (rejection != null) {
                assertTrue(records.rejectStart <= rejection && rejection <= records.rejectEnd,
                        label + ": historical error scalar " + rejection + " outside guest region "
                                + records.rejectCode + " [" + records.rejectStart + ", " + records.rejectEnd + ")");
            }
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
