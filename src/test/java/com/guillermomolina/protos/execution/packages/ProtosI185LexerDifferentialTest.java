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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.function.Executable;

/**
 * Differential I185 tests: the Protos-native lexer of the source-analysis Standard Library, executed
 * through the hosted direct-file route, against independent observations captured before the
 * Java lexer was retired.
 *
 * <p>The ordinary test stages the independent application once and performs exactly one hosted run
 * over a bounded input set (labelled VALID and INVALID fixtures, independently specified
 * recovery regions and exact-byte fidelity files), then checks each group separately. Valid
 * inputs must match the oracle's kinds, raw spellings, lexemes and scalar spans exactly and
 * agree between strict and recovering operation; invalid inputs must be rejected by both
 * lexers, with the oracle's error location inside the guest's region.</p>
 *
 * <p>The repository-wide corpus comparison is an explicit acceptance gate, disabled unless the
 * system property {@value #EXHAUSTIVE} is {@code true}.</p>
 */
final class ProtosI185LexerDifferentialTest extends ProtosI185SourceLexerTestSupport {
    static final String EXHAUSTIVE = "protos.sourceLexer.exhaustive";
    static final Path FIDELITY = APPLICATION_FIXTURE.resolve("fidelity");
    static final List<Path> CORPUS_ROOTS = List.of(
            Path.of("protos", "lib"),
            Path.of("protos", "tutorials"),
            Path.of("protos", "examples"),
            Path.of("protos", "tools"),
            Path.of("protos", "tests"),
            Path.of("protos", "benchmarks"));
    static final List<Path> MARKDOWN_ROOTS =
            List.of(Path.of("docs"), Path.of("spec"), Path.of("protos"));
    static final Path EXCLUDED_MARKDOWN = Path.of("protos", "tests", "conformance");
    /** Exhaustive batches are bounded by total input size and by input count. */
    static final long BATCH_BYTES = 1_500_000;
    static final int BATCH_INPUTS = 200;

    static final List<String> VALID = List.of(
            "",
            "x",
            "this context super true false null",
            "if else while until for in return match case when args Any This _x",
            "obj.true.this.super",
            "( ) { } [ ] . , : ; ... ....",
            "=> = == === != !== <= >= && || + - * / % < > ! ^ & | ~ << >>",
            "a&&b a|b ~(~a) a & -b !x ^x x:=1",
            "a\nb\rc\r\nd\n\n\r\r\n",
            " \t a\t\t//c\r\n/* x\r\n y */z/**/",
            "0 007 0xFF 0b1010 0o77 1_000 1.5 2e3 1.5e-3 1E+5 0XAb_Cd 12345678901234567890123",
            "1. .5 1.foo() 0xFF.foo 0b10.foo 1.e5 1..2 1...x 1.5.3 -1",
            "'\\\\\\'\\\"\\n\\r\\t\\b\\f\\u{41}\\u{10FFFF}\\u{0}'",
            "\"it's\" 'say \"hi\"' '' \"\" '${x}'",
            "'\u0000' '\uFEFFx' '\\u{FEFF}' '\uD83D\uDE00\u2028\u00A0'",
            "\"\"\"\"\"\" \"\"\"text\"\"\"\"\" \"\"\"\"text\"\"\" \"\"\"a\\\"\"\"b\"\"\"",
            "\"\"\"a\r\nb\rc\"\"\" \"\"\"\nabc\"\"\" \"\"\"\r\n  a\r\n  \"\"\"",
            "\"\"\"\n    hello\n        world\n    \"\"\"",
            "\"\"\"\n  a\n   \n\n  b\n  \"\"\" \"\"\"\n  a\n   \n  b\"\"\"",
            "\"\"\"\n  \\n\n  \"\"\" \"\"\"\n\t a\n\t \"\"\" \"\"\"\n  \uFEFFa\n  \"\"\"",
            "café año π 日本語 _private \uD801\uDC37 \uD835\uDC00 x\u0301 \u00E9t\u00E9 \uAC00\uAC01",
            "x: (a, b) => {\r\n    a + 0x1F // sum\r    \"t\\n\" /* c */\n}\n",
            "f(...args) obj.null = value; super.true()",
            "// trailing comment without newline");

    static final List<String> INVALID = List.of(
            "0x", "0xG", "0b2", "0o8", "0b10.5", "0o17.25", "0x1.8", "2e", "2e+", "2e-", "1__2",
            "1_", "0x_FF", "123abc", "0b12", "1e5x", "1\u0663", "0x\uFF11",
            "!!x", "^^x", "--x", "-!x", "!-x", "a @ b", "a |> b", "a~~b", "a<<-1", "a>>=b",
            "a>>>b", "a~=b", "$", "?", "\\", "a+//b", "/* a /* b */ c */",
            "'abc", "\"abc", "'ab\ncd'", "'a\r\n", "'a\\qb'", "'\\u{}'", "'\\u{D800}'",
            "'\\u{110000}'", "'\\u{1234567}'", "'\\u41'", "'\\u{41'", "'\\x41'", "'\\0'", "'\\",
            "\"\"\"abc", "\"\"\"a\n\"\"", "\"\"\"a\\qb\"\"\"", "\"\"\"\n  a\n\t\"\"\"",
            "\"\"\"\n a\n  \"\"\"", "\"\"\"\n\\ta\n  \"\"\"", "\"\"\"text\"\"\"\"",
            "a /* b", "/*/", "e\u0301", "x \u212B", "\u1100\u1161", "\uAC00\u11A8",
            "\u0301a", "\uFEFFa", "\u0000", "\u00A0", "\u2028", "\u200B", "\u000B", "\u000C",
            "#", "`", "a\u00A0\u00A0b", "x @ 'abc");

    static final List<String[]> RECOVERY = List.of(
                new String[] {"0b10.5.foo", "ERROR[0b10.5] DOT IDENTIFIER EOF"},
                new String[] {"123abc+1", "ERROR[123abc] PLUS NUMBER EOF"},
                new String[] {"2e+;", "ERROR[2e+] SEMICOLON EOF"},
                new String[] {"!!x", "ERROR[!!] IDENTIFIER EOF"},
                new String[] {"a<<-1", "IDENTIFIER ERROR[<<-] NUMBER EOF"},
                new String[] {"'ab\ncd'", "ERROR['ab] NEWLINE IDENTIFIER ERROR['] EOF"},
                new String[] {"'a\\qb' x", "ERROR['a\\qb'] IDENTIFIER EOF"},
                new String[] {"\"\"\"text\"\"\"\"", "STRING ERROR[\"] EOF"},
                new String[] {"a /* b\n c", "IDENTIFIER ERROR[/* b\n c] EOF"},
                new String[] {"a\u00A0\u00A0b", "IDENTIFIER ERROR[\u00A0] ERROR[\u00A0] IDENTIFIER EOF"},
                new String[] {"\u0301a", "ERROR[\u0301] IDENTIFIER EOF"},
                new String[] {"\uFEFFa", "ERROR[\uFEFF] IDENTIFIER EOF"},
                new String[] {"e\u0301 x", "ERROR[e\u0301] IDENTIFIER EOF"});

    @Test
    void boundedInputsMatchTheJavaOracleInOneHostedRun() throws Exception {
        List<Path> fidelity = files(FIDELITY, ".protos");
        assertTrue(fidelity.size() >= 6, "fidelity fixtures are present");
        List<String> sources = new ArrayList<>();
        sources.addAll(VALID);
        sources.addAll(INVALID);
        for (String[] entry : RECOVERY) {
            sources.add(entry[0]);
        }
        List<String> fidelitySources = new ArrayList<>();
        for (Path file : fidelity) {
            fidelitySources.add(exactUtf8(file));
        }
        sources.addAll(fidelitySources);

        List<Records> records = lexInGuest(stageDependentProject("differential"), sources);

        int validEnd = VALID.size();
        int invalidEnd = validEnd + INVALID.size();
        int recoveryEnd = invalidEnd + RECOVERY.size();
        assertAll(
                group("VALID", () -> {
                    for (int i = 0; i < validEnd; i++) {
                        verify("VALID " + i, sources.get(i), records.get(i), Expect.VALID);
                    }
                }),
                group("INVALID", () -> {
                    for (int i = validEnd; i < invalidEnd; i++) {
                        verify("INVALID " + (i - validEnd), sources.get(i), records.get(i), Expect.INVALID);
                    }
                }),
                group("RECOVERY", () -> {
                    for (int i = invalidEnd; i < recoveryEnd; i++) {
                        String[] entry = RECOVERY.get(i - invalidEnd);
                        Records record = records.get(i);
                        StringJoiner rendered = new StringJoiner(" ");
                        for (Piece piece : record.recovered) {
                            if (!"HORIZONTAL_WHITESPACE".equals(piece.kind())) {
                                rendered.add("ERROR".equals(piece.kind())
                                        ? "ERROR[" + piece.raw() + "]"
                                        : piece.kind());
                            }
                        }
                        String label = "RECOVERY " + (i - invalidEnd);
                        assertEquals(entry[1], rendered.toString(), label + " regions");
                        verify(label, entry[0], record, Expect.INVALID);
                    }
                }),
                group("FIDELITY", () -> {
                    for (int i = recoveryEnd; i < sources.size(); i++) {
                        Path file = fidelity.get(i - recoveryEnd);
                        verify(file.toString(), sources.get(i), records.get(i), Expect.EITHER);
                    }
                }));
    }

    @Test
    void boundedFrontendSourcesMatchTheJavaLexer() throws Exception {
        List<Path> paths = List.of(SOURCE_LIBRARY.resolve("lexer/module.protos"),
                SOURCE_LIBRARY.resolve("highlight/module.protos"),
                SOURCE_LIBRARY.resolve("parser/module.protos"),
                SOURCE_LIBRARY.resolve("internal/ArrayBuilder.protos"),
                SOURCE_LIBRARY.resolve("internal/Scanner.protos"),
                SOURCE_LIBRARY.resolve("internal/ParserEngine.protos"));
        List<String> sources = new ArrayList<>();
        for (Path path : paths) sources.add(exactUtf8(path));
        List<Records> records = lexInGuest(stageDependentProject("self-source"), sources);
        for (int i = 0; i < paths.size(); i++) {
            verify(paths.get(i).toString(), sources.get(i), records.get(i), Expect.VALID);
        }
    }

    /**
     * Explicit acceptance gate: every applicable repository {@code .protos} file and every
     * {@code protos} fenced block found by the Standard Library CommonMark parser, compared
     * with source-bound historical captures. Enable with {@code -Dprotos.sourceLexer.exhaustive=true}.
     */
    @Test
    @EnabledIfSystemProperty(named = EXHAUSTIVE, matches = "true")
    void exhaustiveRepositoryCorpusMatchesTheJavaOracle() throws Exception {
        List<Path> corpus = new ArrayList<>();
        corpus.add(Path.of("protos", "SourceWhitebox.protos"));
        for (Path root : CORPUS_ROOTS) {
            corpus.addAll(files(root, ".protos"));
        }
        assertTrue(corpus.contains(SOURCE_LIBRARY.resolve("internal").resolve("Scanner.protos")),
                "the lexer's own sources are part of the corpus");
        Path project = stageDependentProject("exhaustive");
        List<String> failures = new ArrayList<>();
        HistoricalFrontendReferences.Coverage coverage = new HistoricalFrontendReferences.Coverage();
        int compared = 0;
        int first = 0;
        while (first < corpus.size()) {
            List<Path> batch = new ArrayList<>();
            List<String> sources = new ArrayList<>();
            long bytes = 0;
            while (first < corpus.size() && batch.size() < BATCH_INPUTS
                    && (batch.isEmpty() || bytes + Files.size(corpus.get(first)) <= BATCH_BYTES)) {
                Path file = corpus.get(first++);
                batch.add(file);
                sources.add(exactUtf8(file));
                bytes += Files.size(file);
            }
            List<Records> records = lexInGuest(project, sources);
            for (int i = 0; i < batch.size(); i++) {
                coverage.source("file:" + batch.get(i).toString().replace('\\', '/'), sources.get(i));
                try {
                    verify(batch.get(i).toString(), sources.get(i), records.get(i), Expect.EITHER);
                } catch (AssertionError failure) {
                    failures.add(failure.getMessage());
                }
                compared++;
            }
        }

        List<Path> documents = new ArrayList<>();
        for (Path root : MARKDOWN_ROOTS) {
            for (Path file : files(root, ".md")) {
                if (!file.startsWith(EXCLUDED_MARKDOWN)) {
                    documents.add(file);
                }
            }
        }
        documents.add(Path.of("README.md"));
        int blocks = 0;
        first = 0;
        while (first < documents.size()) {
            List<Path> batch = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            long bytes = 0;
            while (first < documents.size() && batch.size() < BATCH_INPUTS
                    && (batch.isEmpty() || bytes + Files.size(documents.get(first)) <= BATCH_BYTES)) {
                Path file = documents.get(first++);
                batch.add(file);
                texts.add(exactUtf8(file));
                bytes += Files.size(file);
            }
            int[] documentBlocks = new int[batch.size()];
            for (Block block : markdownInGuest(project, texts)) {
                documentBlocks[block.document()]++;
                coverage.source("markdown:" + batch.get(block.document()).toString().replace('\\', '/')
                        + "#" + block.ordinal(), block.source());
                String label = batch.get(block.document()) + " protos block " + block.ordinal();
                try {
                    verify(label, block.source(), block.records(), Expect.EITHER);
                } catch (AssertionError failure) {
                    failures.add(failure.getMessage());
                }
                blocks++;
            }
            for (int document = 0; document < batch.size(); document++) {
                coverage.document(batch.get(document), documentBlocks[document]);
            }
        }
        coverage.finish();
        assertTrue(compared == corpus.size() && compared > 0, "every corpus file was compared");
        assertTrue(blocks > 0, "no protos fenced code blocks were found");
        if (!failures.isEmpty()) {
            fail(failures.size() + " corpus input(s) failed:\n" + String.join("\n", failures));
        }
    }

    private static Executable group(String name, Executable checks) {
        return () -> {
            try {
                checks.execute();
            } catch (AssertionError failure) {
                throw new AssertionError(name + " group: " + failure.getMessage(), failure);
            }
        };
    }

    static List<Path> files(Path root, String suffix) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        }
    }
}
