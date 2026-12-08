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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.function.Executable;

/**
 * Differential tests of the Protos-native parser of the source-analysis Standard Library against the
 * independent expectations captured from the former Java tooling parser before its retirement.
 *
 * <p>The guest parser runs through the hosted direct-file route in the independent fixture's
 * {@code parse} modes; many sources are batched into one hosted direct-file execution. Accepted
 * sources must produce exactly the oracle's normalized structural projection, including every
 * record, written name, operator spelling, literal payload and scalar span; rejected sources must
 * be rejected by both parsers in the same class (lexical or syntax). Java diagnostic texts are
 * never compared: exact syntax codes and spans are checked against the dedicated normative
 * fixtures below. Nothing is canonicalized, lowered, compiled or executed.</p>
 *
 * <p>The repository-wide corpus comparison is an explicit acceptance gate, disabled unless the
 * system property {@value #EXHAUSTIVE} is {@code true}.</p>
 */
final class ProtosI189ParserDifferentialTest extends ProtosI185SourceLexerTestSupport {
    static final String EXHAUSTIVE = "protos.sourceParser.exhaustive";
    static final List<Path> CORPUS_ROOTS = List.of(
            Path.of("protos", "lib"),
            Path.of("protos", "tools"),
            Path.of("protos", "tests"),
            Path.of("protos", "examples"),
            Path.of("protos", "tutorials"),
            Path.of("protos", "benchmarks"));
    static final List<Path> MARKDOWN_ROOTS =
            List.of(Path.of("docs"), Path.of("spec"), Path.of("protos"));
    static final Path EXCLUDED_MARKDOWN = Path.of("protos", "tests", "conformance");
    /** Exhaustive batches are bounded by total input size and by input count. */
    static final long BATCH_BYTES = 400_000;
    static final int BATCH_INPUTS = 100;

    /** Complete programs every implementation must accept with identical structure. */
    static final List<String> VALID = List.of(
            "",
            "  // only trivia\r\n/* block\n */\n",
            "x: 1 + 2",
            "true; false; null; (true); ((false)); (null)",
            "f(true, false, null, enabled: true, disabled: false, absent: null)",
            "[true, false, null, [false, true, null]]",
            "%{ true: false; false: null; null: [true, false, null] }",
            "if(flag: true) { [false, null] } else { f(true) }",
            "while(flag: false) { null }\nmatch(subject: null) { true: false; false: null }",
            "{ true } until(flag: false)\nfor(i, initial: true, terminal: false) { null }",
            "f(a: true)\nf((a: false))\nf((a: null))",
            "x => true\n(x) => false\n() => null\n(a: true, b: false) => [a, b, null]",
            "return true\nreturn(false)\nreturn null\nreturn ([true, false, null])",
            "a || b && c == d < e | f ~ g & h << i + j * k",
            "a * b + c << d & e ~ f | g >= h != i && j || k",
            "a === b !== c; a <= b > c >= d; a / b % c >> d",
            "-a.b; ! -a; -a * ~b; -\na",
            "a: b: c\na = b = c\n^a + b\n^a = b",
            "a.b = c; a[0].b: c; f().b: c; f()[0] = c; this.x: 1",
            "(a, b): values\n(a, a): values\n(\n  a,\n  b\n): f()\n((a, b): v)",
            "a: 1 +\n  2\nx:\n  value\n\n\nb\r\nc\rd",
            "result: object\n    .foo()\n    .bar()\nx => x\n.foo()\na.\nb",
            "a /* x\n y */ + b\nfoo(\n  a,\n\n  b\n\n)\narray[\n  index\n]",
            "\uD801\uDC37: '\uD83D\uDE00' + \u00E9\ncaf\u00E9.\u65E5()",
            "a.this.context.super.true.false.null\nthis.x\ncontext\nargs\nobj.return()",
            "super.true()\nsuper.super(a, b: 1)\nsuper.foo()(x)\nsuper.foo().bar",
            "x => x * 2\n() => value\n(a, b) => a + b\n(a: 10, b) => a\n(first, ...rest) => rest",
            "(...items) => items\n(\n  a,\n\n  b\n) => {\n  body\n}\nx =>\n  x + 1",
            "x => { value: x }\nx => ({ value: x })\nx => y => x + y\n(x => x * 2)(10)",
            "x => print(x); foo()\nx => this.value = x\nx => ^x\nf(x => x, y)\n() => {}",
            "{...base}\n{\n  ...base\n  name: 'Rex'\n}\n{ ...base; name: 1 }\n{\n\n}",
            "animal { name: 'Rex' }\nthis {}\nlib.models.animal {}\n(make()) {}\n(42) {}",
            "f(a: 1)\nf((a: 1))\nf(object.a: 10)\nf(a, ...b, c: 1)\nf(a: b: 1)\nf(a: 1, (a: 2))",
            "f(return: x)\nf(a:\n  1)\nf(a: 1) { b }\nf(a: 1, ...a)",
            "foo() (x) { body }",
            "foo() { body }\nfoo(a, b)    { body }\nfoo() /*\n c\n*/ { body }\nfoo()\n{ body }",
            "foo() // c\n{ body }\nc.ifTrue() { x }\nPoint(a) { b }\nf() { a }.b",
            "[]\n[a]\n[a, ...items, b]\n[a: 10]\n[(a: 10)]\n[a][0]\n[[a], b]\na[0]",
            "%{}\n%{ key: value }\n%{ k1: v1; k2: v2 }\n%{\n  k1: v1\n\n  k2:\n    v2\n}",
            "%{1: a; 1: b}\n%{ a + b: c }\n%{ a: b: c }\na % b",
            "if(a) { b }\nif(a) { b } else { c }\nif(a: true) {\n    body()\n}",
            "if(a) { b } else { c }.d\nif(a) { if(b) { c } else { d } }",
            "if(\n  a\n) /* c */ { b } /* d */ else /* e */ { c }",
            "(if)(c) { b }\nobject.if(c) { b }\nif(c)\nif(a, b) { c }\nif(...xs) { c }\nif() { b }",
            "if(c)\n{ b }\nelse { d }\nif(a) { b }\nelse { c }",
            "while(a) { b }\nwhile(a: 1) { b }\nwhile { b }\nholder.while(c) { b }\nwhile(a, b) { c }",
            "{ b } until(c)\n{\n  body()\n} until(done)\n{ b } until(c: 1)\n{ b } /* c */ until(c)",
            "{ b } until(c).d\n{ b } until(f(x, y))\n{ b }.until(c)\n{ b }\nuntil(c)\nuntil(c) { b }",
            "for(item in items) { item }\nfor(\n  x in [a, b]\n) { x }\nfor(key in f(a, b)) { key }",
            "for(i, 0, 10) { i }\nfor(i, 0, 10, 2) { i }\nfor(i, a: 1, a: 2) { c }",
            "for(\n  i,\n  0,\n  n\n) { i }\nfor(i, a) { b }\nfor(i, a, b, c, d) { e }",
            "for(...xs) { b }\nfor(i, ...rest) { b }\nfor(1, a, b) { c }\nfor(i, a, b)",
            "(for)(i, a, b) { c }\nholder.for(i, a, b) { c }\nfor(x in xs) { x }.y",
            "match(flag: true) {\n    true: 11\n    Any: 23\n}\nmatch(s) {}",
            "match(s) { 0: { x: 10 }; 1: () => { x: 10 } }\nmatch(s) { a: b }.c",
            "match(value)\n(match)(v) { b }\nobject.match(v) { b }\nmatch(v, cb) { b }",
            "match(...xs) { b }\nmatch(v)\n{ b }\npattern.match(subject)",
            "return x\nreturn x + y\nreturn(x)\nreturn (x) * 2\nreturn -x\nreturn ~x",
            "return[0]\nreturn { a: 1 }\nreturn (\n  calculate()\n)\nreturn ^x",
            "return (a) => a\nreturn /* c */ x\nreturn (%{ a: 1 })\nreturn super.f()",
            "return\nreturn: x\nreturn = x\nreturn => x\nreturn()\nreturn(x, y)\nreturn(...xs)",
            "return * 2\nobject.return(x)\n(return)(x)\nreturn[0] = x\nreturn[0].name = x",
            "return[0].name: x\nreturn // c\nx\nreturn %{ a: 1 }\nreturn.foo()",
            // Normative mutation exclusion applies to all structural member
            // suffixes. Keep these visible: the former Java cursor
            // handled only an immediately following IDENTIFIER after DOT.
            "return[0].true = x",
            "return[0].\nname = x",
            "return[0].this = x\nreturn[0].context = x\nreturn[0].super = x",
            "return[0].false = x\nreturn[0].null = x",
            "return[0].this: x\nreturn[0].context: x\nreturn[0].super: x",
            "return[0].true: x\nreturn[0].false: x\nreturn[0].null: x",
            "return[0].\ntrue = x\nreturn[0].\nfalse: x",
            "return[0].\nthis = x\nreturn[0].\ncontext = x\nreturn[0].\nsuper = x",
            "return[0].\nfalse = x\nreturn[0].\nnull = x",
            "return[0].\nthis: x\nreturn[0].\ncontext: x\nreturn[0].\nsuper: x",
            "return[0].\ntrue: x\nreturn[0].\nnull: x",
            "if: 1; while: 2; for: 3\nmatch: until; in: else\na.in.else.until\nfor => 1",
            "0x1F; 1_000; 1.50; 2e3; 'a\\n'; \"\"\"\n  x\n  \"\"\"; true; false; null",
            "p: { ...base; x: a.b(c, d: 1, ...e) { f } }\nq = r[0]\n(m, n): [1, 'two', true]\n"
                    + "o: %{ k: v }\ns: super.call(this, context)\nt: (u: 1, ...w) => -u + (u)");

    /** Programs every implementation must reject as syntax errors. */
    static final List<String> INVALID = List.of(
            "(a, b) = values", "a[0]: 1", "foo(1,)", "super", "() => {...base}", "a\n+ b",
            "x\n=> x + 1", "; a", "a;", "a;; b", "a;\nb", "a b", "a\n\n.b", "foo(a\n b)",
            "foo(\n a,\n b,\n)", "super.x", "f(super)", "super.foo() { b }", "=> value",
            "a, b => a + b", "x: 10 => x", "...items => items", "(a,) => a", "(a b) => a",
            "(...rest, a) => a", "(a = 10, b) => a", "true => 1", "(a, a) => a",
            "{ ...base name: 1 }", "{ x: 10, y: 20 }", "x: ...value", "42 {}", "a[0] {}",
            "f(a: 1, a: 2)", "[a: 1, a: 2]", "[a,]", "%{ a: 1, b: 2 }",
            "%{ a: 1; }", "%a", "if(a) { b } else c", "({ b }) until(c)", "{ b } until(a, b)",
            "{ ...base } until(c)", "for(item in items)", "for(item in a, b) { c }",
            "match(s) { b }", "match(s) { a: 1, b: 2 }", "(a, b)", "x: (a, b)", "(a, b).name",
            "a + b: c", "f() = 1", "(a): 1", "((((", ")))", "([)]", "x => { b } until(c)");

    /** Exact guest outcomes fixed by the parser contract, independent of the Java oracle. */
    static final List<String[]> NORMATIVE = List.of(
            new String[] {"a b", "PARSE SYNTAX UNEXPECTED_TOKEN 2 3"},
            new String[] {"f(", "PARSE SYNTAX UNEXPECTED_EOF 2 2"},
            new String[] {"a[0]: 1", "PARSE SYNTAX INVALID_SLOT_TARGET 4 5"},
            new String[] {"f() = 1", "PARSE SYNTAX INVALID_ASSIGNMENT_TARGET 4 5"},
            new String[] {"(a, a) => a", "PARSE SYNTAX DUPLICATE_PARAMETER 4 5"},
            new String[] {"f(a: 1, a: 2)", "PARSE SYNTAX DUPLICATE_ARGUMENT_LABEL 8 9"},
            new String[] {"\uD801\uDC37 \uD801\uDC37", "PARSE SYNTAX UNEXPECTED_TOKEN 2 3"},
            new String[] {"a @", "PARSE LEXICAL INVALID_SYMBOLIC_OPERATOR 2 3"},
            new String[] {"x", "PARSE OK (Program 0 1 [(Name 0 1 eA)])"});

    @Test
    void boundedGrammarCorpusMatchesTheJavaOracleInOneHostedRun() throws Exception {
        List<String> sources = new ArrayList<>();
        sources.addAll(VALID);
        sources.addAll(INVALID);
        for (String[] entry : NORMATIVE) {
            sources.add(entry[0]);
        }
        List<String> outcomes = parseInGuest(stageDependentProject("parser-differential"), sources);

        int validEnd = VALID.size();
        int invalidEnd = validEnd + INVALID.size();
        // Aggregate each fixture independently so an earlier known mismatch
        // cannot prevent either return counterexample from being compared.
        assertAll(
                group("CANONICAL_REFERENCE_DATA", HistoricalFrontendReferences::verifyCanonicalReferences),
                group("VALID", () -> assertAll(java.util.stream.IntStream.range(0, validEnd)
                        .mapToObj(i -> (Executable) () ->
                                verify("VALID " + i, sources.get(i), outcomes.get(i), Expect.VALID)))),
                group("INVALID", () -> assertAll(java.util.stream.IntStream.range(validEnd, invalidEnd)
                        .mapToObj(i -> (Executable) () ->
                                verify("INVALID " + (i - validEnd), sources.get(i), outcomes.get(i),
                                        Expect.INVALID)))),
                group("NORMATIVE", () -> assertAll(java.util.stream.IntStream.range(invalidEnd, sources.size())
                        .mapToObj(i -> (Executable) () -> {
                            String[] entry = NORMATIVE.get(i - invalidEnd);
                            assertEquals(entry[1], outcomes.get(i), "NORMATIVE " + (i - invalidEnd)
                                    + " " + entry[0]);
                            verify("NORMATIVE " + (i - invalidEnd), entry[0], outcomes.get(i), Expect.EITHER);
                        }))));
    }

    /** Private repository-source contracts; public contracts have canonical library ownership. */
    @Test
    void privateUnicodeAndArrayBuilderContracts() throws Exception {
        List<String> lines = run(Path.of("protos"), "SourceWhitebox.protos", List.of("contracts"))
                .requireCompleted().lines();
        assertTrue(!lines.isEmpty(), "missing contract output");
        String summary = lines.get(lines.size() - 1);
        java.util.regex.Matcher counts = java.util.regex.Pattern.compile(
                "SUMMARY suites=(\\d+) total=(\\d+) passed=(\\d+) failed=(\\d+)").matcher(summary);
        assertTrue(counts.matches(), "missing or truncated SUMMARY: " + summary);
        assertEquals(3, Long.parseLong(counts.group(1)), "white-box suite count");
        long passed = lines.stream().filter(line -> line.startsWith("PASS ")).count();
        assertTrue(passed > 0, "no contracts executed");
        assertEquals(passed, Long.parseLong(counts.group(2)), "total contract count");
        assertEquals(passed, Long.parseLong(counts.group(3)), "passed contract count");
        assertEquals(0, Long.parseLong(counts.group(4)), "failed contracts");
        assertTrue(lines.stream().noneMatch(line -> line.startsWith("FAIL ")), "contract failure");
        for (String suite : List.of("UnicodeContract", "ArrayBuilderContract", "FrontendMaterialization")) {
            assertTrue(lines.stream().anyMatch(line -> line.startsWith("PASS " + suite + ": ")),
                    "no executed tests for " + suite);
        }
    }

    @Test
    void privateParserCursorContracts() throws Exception {
        List<String> lines = run(Path.of("protos"), "SourceWhitebox.protos", List.of("parser-cursor"))
                .requireCompleted().lines();
        assertEquals(List.of("PASS parser-cursor contracts"), lines);
    }

    @Test
    void boundedFrontendSourcesMatchTheJavaParser() throws Exception {
        List<Path> paths = List.of(SOURCE_LIBRARY.resolve("lexer/module.protos"),
                SOURCE_LIBRARY.resolve("highlight/module.protos"),
                SOURCE_LIBRARY.resolve("parser/module.protos"),
                SOURCE_LIBRARY.resolve("internal/ArrayBuilder.protos"),
                SOURCE_LIBRARY.resolve("internal/Scanner.protos"),
                SOURCE_LIBRARY.resolve("internal/ParserEngine.protos"));
        List<String> sources = new ArrayList<>();
        for (Path path : paths) sources.add(exactUtf8(path));
        List<String> outcomes = parseInGuest(stageDependentProject("self-source"), sources);
        for (int i = 0; i < paths.size(); i++) {
            verify(paths.get(i).toString(), sources.get(i), outcomes.get(i), Expect.VALID);
        }
    }

    /**
     * Explicit acceptance gate: every applicable repository {@code .protos} file, including the
     * parser's and lexer's own sources, and every {@code protos} fenced block found by the
     * Standard Library CommonMark parser, compared with source-bound historical captures. Enable with
     * {@code -Dprotos.sourceParser.exhaustive=true}.
     */
    @Test
    @EnabledIfSystemProperty(named = EXHAUSTIVE, matches = "true")
    void exhaustiveRepositoryCorpusMatchesTheJavaOracle() throws Exception {
        List<Path> corpus = new ArrayList<>();
        corpus.add(Path.of("protos", "SourceWhitebox.protos"));
        for (Path root : CORPUS_ROOTS) {
            corpus.addAll(ProtosI185LexerDifferentialTest.files(root, ".protos"));
        }
        for (Path own : List.of(
                SOURCE_LIBRARY.resolve("parser").resolve("module.protos"),
                SOURCE_LIBRARY.resolve("internal").resolve("ParserEngine.protos"),
                SOURCE_LIBRARY.resolve("internal").resolve("ParserCursor.protos"),
                SOURCE_LIBRARY.resolve("lexer").resolve("module.protos"),
                SOURCE_LIBRARY.resolve("internal").resolve("Scanner.protos"),
                SOURCE_LIBRARY.resolve("highlight").resolve("module.protos"),
                SOURCE_LIBRARY.resolve("internal").resolve("ParserNodes.protos"),
                SOURCE_LIBRARY.resolve("internal").resolve("ParserErrors.protos"),
                PUBLIC_CONTRACTS.resolve("ParserContract.protos"),
                PUBLIC_CONTRACTS.resolve("ParserGrammar.protos"),
                PUBLIC_CONTRACTS.resolve("ParserLimits.protos"),
                PUBLIC_CONTRACTS.resolve("ParserSupport.protos"),
                PUBLIC_CONTRACTS.resolve("Run.protos"),
                BENCHMARKS.resolve("ParserWorkloads.protos"),
                BENCHMARKS.resolve("ParserRun.protos"))) {
            assertTrue(corpus.contains(own), "own source is part of the corpus: " + own);
        }
        Path project = stageDependentProject("parser-exhaustive");
        List<String> failures = new ArrayList<>();
        HistoricalFrontendReferences.Coverage coverage = new HistoricalFrontendReferences.Coverage();
        long ownExpected = corpus.stream()
                .filter(ProtosI189ParserDifferentialTest::requiresValidOwnSource).count();
        int ownAccepted = 0;
        int compared = 0;
        int accepted = 0;
        int rejected = 0;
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
            List<String> outcomes = parseInGuest(project, sources);
            for (int i = 0; i < batch.size(); i++) {
                coverage.source("file:" + batch.get(i).toString().replace('\\', '/'), sources.get(i));
                try {
                    boolean ownSource = requiresValidOwnSource(batch.get(i));
                    verify(batch.get(i).toString(), sources.get(i), outcomes.get(i),
                            ownSource ? Expect.VALID : Expect.EITHER);
                    if (ownSource) {
                        ownAccepted++;
                    }
                } catch (AssertionError failure) {
                    failures.add(failure.getMessage());
                }
                if (outcomes.get(i).startsWith("PARSE OK ")) {
                    accepted++;
                } else {
                    rejected++;
                }
                compared++;
            }
        }

        List<Path> documents = new ArrayList<>();
        for (Path root : MARKDOWN_ROOTS) {
            for (Path file : ProtosI185LexerDifferentialTest.files(root, ".md")) {
                if (!file.startsWith(EXCLUDED_MARKDOWN)) {
                    documents.add(file);
                }
            }
        }
        documents.add(Path.of("README.md"));
        int blocks = 0;
        int fragmentsAccepted = 0;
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
            for (ParsedBlock block : parseMarkdownInGuest(project, texts)) {
                documentBlocks[block.document()]++;
                coverage.source("markdown:" + batch.get(block.document()).toString().replace('\\', '/')
                        + "#" + block.ordinal(), block.source());
                String label = batch.get(block.document()) + " protos fragment " + block.ordinal();
                try {
                    verify(label, block.source(), block.outcome(), Expect.EITHER);
                } catch (AssertionError failure) {
                    failures.add(failure.getMessage());
                }
                if (block.outcome().startsWith("PARSE OK ")) {
                    fragmentsAccepted++;
                }
                blocks++;
            }
            for (int document = 0; document < batch.size(); document++) {
                coverage.document(batch.get(document), documentBlocks[document]);
            }
        }
        coverage.finish();
        System.out.println("I189 parser corpus: compared=" + compared + " accepted=" + accepted
                + " rejected=" + rejected + " ownAccepted=" + ownAccepted + " ownExpected=" + ownExpected
                + " documents=" + documents.size() + " blocks=" + blocks
                + " blocksAccepted=" + fragmentsAccepted + " exclusions=[" + EXCLUDED_MARKDOWN + "]");
        assertTrue(compared == corpus.size() && compared > 0, "every corpus file was compared");
        assertTrue(accepted > 0, "no corpus file was accepted");
        assertTrue(ownExpected > 0, "no ordinary frontend implementation sources were selected");
        if (ownAccepted != ownExpected) {
            failures.add("own-source acceptance incomplete: accepted=" + ownAccepted
                    + " expected=" + ownExpected);
        }
        assertTrue(blocks > 0, "no protos fenced code blocks were found");
        if (!failures.isEmpty()) {
            fail(failures.size() + " corpus input(s) failed:\n" + String.join("\n", failures));
        }
    }

    /** Authored frontend sources are complete programs, unlike deliberate syntax-negative data. */
    private static boolean requiresValidOwnSource(Path path) {
        return path.startsWith(SOURCE_LIBRARY) || path.startsWith(PUBLIC_CONTRACTS)
                || path.startsWith(BENCHMARKS)
                || path.equals(Path.of("protos", "SourceWhitebox.protos"))
                || (path.startsWith(APPLICATION_FIXTURE)
                        && !path.startsWith(APPLICATION_FIXTURE.resolve("fidelity")));
    }

    // Guest execution ---------------------------------------------------------------------------

    /** One fenced block with the guest parser outcome line. */
    record ParsedBlock(int document, int ordinal, String source, String outcome) {}

    /** Parses every source in one guest Process and answers its outcome lines, in order. */
    static List<String> parseInGuest(Path project, List<String> sources) throws Exception {
        List<String> arguments = new ArrayList<>();
        boolean files = sources.stream().anyMatch(source -> source.length() > 64_000);
        arguments.add(files ? "parse-files" : "parse");
        Path inputRoot = project.getParent().resolve("parser-inputs");
        if (files) {
            Files.createDirectories(inputRoot);
        }
        for (int i = 0; i < sources.size(); i++) {
            if (files) {
                String name = "source-" + i + ".txt";
                Files.writeString(inputRoot.resolve(name), sources.get(i),
                        java.nio.charset.StandardCharsets.UTF_8);
                arguments.add(name);
            } else {
                arguments.add(encode(sources.get(i)));
            }
        }
        GuestRun run = (files ? runWithFiles(project, arguments, inputRoot)
                : run(project, "Main", arguments)).requireCompleted();
        Frames frames = new Frames(run.lines());
        List<String> outcomes = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            frames.expect("INPUT " + i);
            outcomes.add(outcome(frames));
        }
        frames.expect("DONE " + sources.size());
        frames.end();
        return outcomes;
    }

    /** Extracts and parses the {@code protos} fenced blocks of every document in one Process. */
    static List<ParsedBlock> parseMarkdownInGuest(Path project, List<String> documents)
            throws Exception {
        List<String> arguments = new ArrayList<>();
        boolean files = documents.stream().anyMatch(document -> document.length() > 64_000);
        arguments.add(files ? "parse-markdown-files" : "parse-markdown");
        Path inputRoot = project.getParent().resolve("parser-documents");
        if (files) {
            Files.createDirectories(inputRoot);
        }
        for (int i = 0; i < documents.size(); i++) {
            if (files) {
                String name = "document-" + i + ".md";
                Files.writeString(inputRoot.resolve(name), documents.get(i),
                        java.nio.charset.StandardCharsets.UTF_8);
                arguments.add(name);
            } else {
                arguments.add(encode(documents.get(i)));
            }
        }
        GuestRun run = (files ? runWithFiles(project, arguments, inputRoot)
                : run(project, "Main", arguments)).requireCompleted();
        Frames frames = new Frames(run.lines());
        List<ParsedBlock> blocks = new ArrayList<>();
        for (int document = 0; document < documents.size(); document++) {
            String[] header = frames.fields("DOCUMENT", 3);
            frames.require(Integer.parseInt(header[1]) == document, "document ordinal");
            int count = Integer.parseInt(header[2]);
            for (int ordinal = 0; ordinal < count; ordinal++) {
                String[] block = frames.fields("BLOCK", 3);
                frames.require(Integer.parseInt(block[1]) == ordinal, "block ordinal");
                blocks.add(new ParsedBlock(document, ordinal, decodeField(block[2]), outcome(frames)));
            }
        }
        frames.expect("DONE " + documents.size());
        frames.end();
        return blocks;
    }

    /** Existing in-process CLI boundary with only the exact corpus input directory granted. */
    private static GuestRun runWithFiles(Path project, List<String> arguments, Path inputRoot)
            throws Exception {
        assumeSecureConfinement(inputRoot);
        java.io.ByteArrayOutputStream stdout = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream stderr = new java.io.ByteArrayOutputStream();
        List<String> command = new ArrayList<>();
        command.add("--allow-filesystem=" + inputRoot.toAbsolutePath());
        command.add(project.resolve("Main.protos").toAbsolutePath().toString());
        command.addAll(arguments);
        int probe = new com.guillermomolina.protos.cli.ProtosCli().run(
                new String[] {command.get(0), "-e", "null"},
                new java.io.ByteArrayInputStream(new byte[0]),
                new java.io.PrintStream(stdout), new java.io.PrintStream(stderr));
        org.junit.jupiter.api.Assumptions.assumeTrue(probe == 0,
                "ADMISSION: host cannot provide kernel confinement: "
                        + stderr.toString(java.nio.charset.StandardCharsets.UTF_8));
        stdout.reset();
        stderr.reset();
        int code = new com.guillermomolina.protos.cli.ProtosCli().run(
                command.toArray(String[]::new), new java.io.ByteArrayInputStream(new byte[0]),
                new java.io.PrintStream(stdout), new java.io.PrintStream(stderr));
        return new GuestRun(code == 0, stderr.toString(java.nio.charset.StandardCharsets.UTF_8),
                stdout.toString(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** One framed outcome: exactly one well-formed PARSE line followed by END. */
    private static String outcome(Frames frames) {
        String line = frames.line();
        String[] fields = line.split(" ", -1);
        boolean ok = line.startsWith("PARSE OK (Program ") && line.endsWith(")");
        boolean located = fields.length == 5 && "PARSE".equals(fields[0])
                && ("LEXICAL".equals(fields[1]) || "SYNTAX".equals(fields[1]));
        boolean limited = fields.length == 4 && "PARSE".equals(fields[0]) && "LIMIT".equals(fields[1]);
        if (located) {
            located = fields[3].matches("[0-9]+") && fields[4].matches("[0-9]+")
                    && Long.parseLong(fields[3]) <= Long.parseLong(fields[4]);
            if ("SYNTAX".equals(fields[1])) {
                located &= List.of("UNEXPECTED_TOKEN", "UNEXPECTED_EOF", "INVALID_SLOT_TARGET",
                        "INVALID_ASSIGNMENT_TARGET", "DUPLICATE_PARAMETER",
                        "DUPLICATE_ARGUMENT_LABEL").contains(fields[2]);
            }
        }
        if (limited) {
            limited = List.of("maxScalars", "maxPieces", "maxRecords", "maxDepth").contains(fields[2])
                    && fields[3].matches("[0-9]+");
        }
        frames.require(ok || located || limited, "parse outcome");
        frames.expect("END");
        return line;
    }

    // Verification ------------------------------------------------------------------------------

    /**
     * Checks one guest outcome against its independent capture and intended classification. Accepted
     * sources must match the complete projection; a mismatch names the input, the enclosing
     * record kind, the field and the projection position.
     */
    static void verify(String label, String source, String guest, Expect expect) {
        HistoricalFrontendReferences.Baseline bounded = HistoricalFrontendReferences.find("parser", source);
        HistoricalFrontendReferences.Corpus corpus = HistoricalFrontendReferences.corpus(
                HistoricalFrontendReferences.label(label), source);
        if (label.startsWith("VALID ") || label.startsWith("INVALID ") || label.startsWith("NORMATIVE ")) {
            assertTrue(bounded != null, label + ": missing independent bounded expectation");
        }
        String expected = bounded != null ? HistoricalFrontendReferences.parserLine(source) : null;
        String status = expected != null ? expected.split(" ", 3)[1]
                : corpus != null ? corpus.parserStatus() : null;
        if (status == null) HistoricalFrontendReferences.unreferenced(label, source);
        label = label + " source=" + abbreviate(source.replace("\r", "\\r").replace("\n", "\\n"));
        assertTrue(!guest.startsWith("PARSE LIMIT "), label + ": LIMIT is not a syntax rejection");
        if (guest.startsWith("PARSE LEXICAL ") || guest.startsWith("PARSE SYNTAX ")) {
            String[] fields = guest.split(" ", -1);
            long start = Long.parseLong(fields[3]);
            long end = Long.parseLong(fields[4]);
            assertTrue(0 <= start && start <= end && end <= source.codePointCount(0, source.length()),
                    label + ": diagnostic outside source");
        }
        if (expect == Expect.VALID) {
            assertTrue(guest.startsWith("PARSE OK "), label + ": fixture labelled VALID was rejected");
            if (status != null) assertEquals("OK", status, label + ": historical VALID classification");
        } else if (expect == Expect.INVALID) {
            assertTrue(guest.startsWith("PARSE SYNTAX "), label + ": fixture labelled INVALID needs syntax rejection");
            if (status != null) assertEquals("SYNTAX", status, label + ": historical INVALID classification");
        }
        if (status == null) return;
        switch (status) {
            case "OK" -> {
                assertTrue(guest.startsWith("PARSE OK "), label + ": historical accepted source was rejected");
                if (expected != null && !expected.equals(guest)) fail(mismatch(label, expected, guest));
                if (corpus != null) {
                    assertEquals(corpus.parserDigest(),
                            HistoricalFrontendReferences.hash(HistoricalFrontendReferences.observe(guest)),
                            label + ": complete parser projection digest");
                }
            }
            case "LEXICAL", "SYNTAX" -> assertTrue(guest.startsWith("PARSE " + status + " "),
                    label + ": historical " + status + " rejection, guest answered " + abbreviate(guest));
            default -> fail(label + ": unknown historical classification " + status);
        }
    }

    /** Locates the first projection difference within its enclosing record and field. */
    static String mismatch(String label, String expected, String actual) {
        int position = 0;
        int limit = Math.min(expected.length(), actual.length());
        while (position < limit && expected.charAt(position) == actual.charAt(position)) {
            position++;
        }
        Deque<String[]> frames = new ArrayDeque<>();
        for (int i = 0; i < position; i++) {
            char c = expected.charAt(i);
            if (c == '(') {
                int end = expected.indexOf(' ', i);
                frames.push(new String[] {expected.substring(i + 1, end < 0 ? i + 1 : end), "0"});
            } else if (c == '[') {
                frames.push(new String[] {"[list]", "0"});
            } else if ((c == ')' || c == ']') && !frames.isEmpty()) {
                frames.pop();
            } else if (c == ' ' && !frames.isEmpty()) {
                String[] top = frames.peek();
                top[1] = Integer.toString(Integer.parseInt(top[1]) + 1);
            }
        }
        String variant = frames.isEmpty() ? "<none>" : frames.peek()[0];
        String field = frames.isEmpty() ? "-" : frames.peek()[1];
        return label + ": structural mismatch in " + variant + " field " + field
                + " (after kind, start, end) at projection position " + position
                + "\n  oracle: ..." + window(expected, position)
                + "\n  guest:  ..." + window(actual, position);
    }

    private static String window(String text, int position) {
        int start = Math.max(0, position - 80);
        int end = Math.min(text.length(), position + 80);
        return text.substring(start, end);
    }

    private static String abbreviate(String text) {
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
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
}
