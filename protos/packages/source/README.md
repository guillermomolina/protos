# protos-source

`protos-source` is an ordinary first-party Protos package that recognizes
Protos source text losslessly, classifies it for presentation, and parses its
written syntax. It is written entirely in Protos: the lexer, Unicode 17.0.0
property reader, NFC validation, malformed-source recovery, highlight classifier
and parser are ordinary package source. It is not a Standard Library module and adds no
`std:` import path.

The package recognizes text only. Its parser returns ordinary Surface AST
records. It contains no canonicalizer, compiler, semantic highlighter or editor
protocol, and it never evaluates or executes the source it reads. Recognition
needs no filesystem, network, clock or other I/O authority. The Java execution frontend of the
Protos runtime is unchanged and does not use this package.

## Exports

`package.toml` exports exactly three MODULEs:

| Export | Module directory | Purpose |
|---|---|---|
| `Lexer` | `Lexer/` | Lossless lexical recognition |
| `Highlight` | `Highlight/` | Presentation runs built from one recovering lexer pass |
| `Parser` | `Parser/` | Strict grammar recognition into a written Surface AST |

Everything under `internal/`, `tests/` and `benchmarks/` is private to the
package: a dependent package cannot reach it through `dep:`.

## Lexer

```protos
Lexer.lex(source, recover: false, maxScalars: 262144, maxPieces: 262145)
```

Answers a fresh record:

```protos
{ pieces: pieces; diagnostics: diagnostics }
```

Each piece is a fresh record:

```protos
{ kind: kind; start: start; end: end; rawText: rawText; lexeme: lexeme; escapeSpans: escapeSpans }
```

Positions are zero-based, half-open Unicode scalar offsets into `source`
(a supplementary character counts as one position).

`kind` is one of the Core grammar token kinds — `IDENTIFIER`, `NUMBER`,
`STRING`, `THIS`, `CONTEXT`, `NULL`, `TRUE`, `FALSE`, `SUPER`, `LPAREN`,
`RPAREN`, `LBRACE`, `RBRACE`, `LBRACKET`, `RBRACKET`, `DOT`, `COMMA`, `COLON`,
`SEMICOLON`, `EQUALS`, `FAT_ARROW`, `PLUS`, `MINUS`, `STAR`, `SLASH`,
`PERCENT`, `BANG`, `LESS`, `LESS_EQUAL`, `GREATER`, `GREATER_EQUAL`,
`DOUBLE_EQUALS`, `TRIPLE_EQUALS`, `NOT_EQUALS`, `NOT_EQUALS_2`, `AND`, `OR`,
`AMPERSAND`, `PIPE`, `TILDE`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `ELLIPSIS`,
`CARET`, `NEWLINE`, `EOF` — or one of the tool pieces
`HORIZONTAL_WHITESPACE`, `LINE_COMMENT`, `BLOCK_COMMENT` and `ERROR`, which
are not grammar tokens.

Only the six reserved spellings `this`, `context`, `super`, `true`, `false`
and `null` get reserved kinds. Contextual spellings such as `if`, `while`,
`for`, `match`, `return` and `args` are `IDENTIFIER`, and a reserved spelling
after `.` keeps its reserved kind: deciding member names is a parser concern.

| Piece | `rawText` | `lexeme` |
|---|---|---|
| ordinary token, `NUMBER` | original spelling | original spelling |
| `STRING` | original literal with delimiters and escapes | decoded String value |
| `NEWLINE` | `LF`, `CR` or `CRLF` as written | `"\n"` |
| `EOF` | `""` | `""` |
| trivia, `ERROR` | original text | `null` |

`escapeSpans` holds one `{ start: start; end: end }` record per escape of a
valid `STRING`, in absolute source positions (also for triple-double-quoted
literals whose indentation was removed). It is empty for every other piece.

The pieces form an exact partition of the source: the first piece starts at
0, every non-EOF piece has positive length and starts where the previous one
ended, and exactly one `EOF` piece ends the Array at
`[source.size(), source.size())`. Concatenating every `rawText` reproduces the
source exactly, including `U+0000`, a leading or embedded `U+FEFF`,
supplementary characters and every `LF`, `CR` and `CRLF`. An empty source
answers one `EOF` piece.

### Strict and recovering operation

Both modes share one recognition. Every malformed region is the same in both
modes:

- strict (`recover: false`): the first malformed region signals a fresh
  `LexicalError` occurrence with `code`, `start` and `end`; a successful
  result has no diagnostics;
- recovering (`recover: true`): each malformed region becomes one `ERROR`
  piece and one `{ code: code; start: start; end: end }` diagnostic with the
  same span, and recognition continues. No `STRING` is ever fabricated from a
  malformed literal.

Diagnostic codes: `UNEXPECTED_SCALAR`, `NON_NFC_IDENTIFIER`,
`INVALID_NUMERIC_LITERAL`, `INVALID_SYMBOLIC_OPERATOR`,
`INVALID_STRING_ESCAPE`, `UNTERMINATED_STRING`, `STRING_NEWLINE`,
`INVALID_TRIPLE_INDENTATION` and `UNTERMINATED_BLOCK_COMMENT`. Regions:

- an unknown scalar is exactly one scalar;
- a malformed numeric literal covers the attempted literal, an attempted
  radix fraction and its adjacent identifier-like continuation, never
  following punctuation;
- an unsupported maximal symbolic run covers the whole run;
- an ordinary String runs through its closing quote, or stops before a
  logical newline or at the end of the source; a triple-double String runs
  through its closing `"""` or to the end of the source;
- an unterminated block comment runs to the end of the source.

### Arguments, limits and errors

`source` must be a String, `recover` a Boolean, `maxScalars` an Integer of at
least 0 and `maxPieces` an Integer of at least 1. Arguments are never
coerced; an argument outside its domain signals a fresh ordinary `Error`.

Limits are inclusive. A source longer than `maxScalars` scalars, or a
partition that needs more than `maxPieces` pieces including `EOF`, signals a
fresh `LexerLimitError` occurrence with `limit` (`"maxScalars"` or
`"maxPieces"`) and `maximum`, and no partial result is answered. Room for
`EOF` is always reserved, so `Lexer.lex("", maxScalars: 0, maxPieces: 1)`
succeeds and `Lexer.lex("a", maxPieces: 1)` fails.

The package publishes both Error prototypes on the `Lexer` MODULE:

```protos
Lexer.LexicalError.handle(() => { Lexer.lex(text) }, (error) => { error.code })
Lexer.LexerLimitError.handle(() => { Lexer.lex(text) }, (error) => { error.limit })
```

Results are fresh: no piece, Array or record is shared with another call or
with package state.

## Highlight

```protos
Highlight.runs(source, maxScalars: 262144, maxPieces: 262145)
```

Lexes `source` once with recovery and answers:

```protos
{ runs: runs; diagnostics: diagnostics }
```

Each run is `{ role: role; start: start; end: end; text: text }` with a
positive scalar span and the original source text. Concatenating every
`text` reproduces the source exactly; an empty source answers no runs.
Adjacent runs never share a role. Roles:

| Role | Pieces |
|---|---|
| `plain` | `IDENTIFIER`, `HORIZONTAL_WHITESPACE`, `NEWLINE`, and a reserved spelling right after `.` |
| `comment` | `LINE_COMMENT`, `BLOCK_COMMENT` |
| `string` / `escape` | `STRING`, split at its escape spans |
| `number` | `NUMBER` |
| `languageVariable` | `THIS`, `CONTEXT` |
| `control` | `SUPER` |
| `literal` | `TRUE`, `FALSE`, `NULL` |
| `operator` | symbolic operators and `COLON` |
| `punctuation` | parentheses, braces, brackets, `DOT`, `COMMA`, `SEMICOLON`, `ELLIPSIS` |
| `invalid` | `ERROR` |

Highlighting produces no colors, markup or HTML. Argument errors and
`LexerLimitError` failures propagate unchanged.

## Parser

```protos
Parser: import("dep:source/Parser")
parsed: Parser.parse(source)
root: parsed.root
kept: Parser.parse(source, retainSource: true)
```

The module exports exactly `parse`, `ParseError` and `ParserLimitError`.
The complete signature is:

```protos
Parser.parse(source, retainSource: false, maxScalars: 262144,
    maxPieces: 262145, maxRecords: 524290, maxDepth: 1024)
```

`source` must be a semantic String, `retainSource` canonical `true` or `false`,
and all limits semantic Integers. `maxScalars` admits zero; the other limits
must be at least one. Invalid arguments signal a fresh ordinary Error.
No argument is coerced. Parsing requires no authority and never executes source,
resolves imports or names, or changes the production Java frontend.

Each successful invocation answers exactly `{ root, source, pieces }`. `root`
is a Program covering the entire input, including exterior trivia. With
retention disabled, `source` and `pieces` are null. With retention enabled,
`source` is the original String and `pieces` the original unaltered lexer Array.
Retention does not change the tree. Disabling retention removes those result
references; it does not eliminate the lexer's temporary materialization cost.

The parser calls the existing lexer once in strict mode before recognizing
syntax. `LexicalError`, `LexerLimitError` and unrelated runtime errors propagate
unchanged. Syntax failures signal fresh package-local `ParseError` occurrences
with exactly `{ code, start, end }` payload slots. Codes are:

- `UNEXPECTED_TOKEN`
- `UNEXPECTED_EOF`
- `INVALID_SLOT_TARGET`
- `INVALID_ASSIGNMENT_TARGET`
- `DUPLICATE_PARAMETER`
- `DUPLICATE_ARGUMENT_LABEL`

Intervals identify the unexpected token, offending write operator, or second
duplicate identifier. EOF is the empty interval at `source.size()`. No partial
Program or recovery result is returned.

All coordinates are zero-based, half-open Unicode scalar offsets, including
for supplementary characters and mixed CR/LF/CRLF input. Every labeled record
has exactly `kind`, `start`, `end` plus its fields below. Span fields are ordinary
records with exactly `start` and `end`. Other records cover their actual written
syntax, including their delimiters and excluding unrelated exterior trivia.

| Kind | Additional own fields |
|---|---|
| Program | expressions |
| Literal | literalKind, value |
| Name | name |
| Intrinsic | name |
| Group | expression |
| Member | receiver, name, nameSpan |
| Call | receiver, arguments, argumentSpan, trailingBody |
| SuperSend | name, nameSpan, arguments, argumentSpan |
| Index | receiver, index, bracketSpan |
| ArrayConstruction | arguments |
| MapConstruction | table |
| Object | parentExpression, items, bodySpan |
| Closure | parameters, parameterForm, parameterSpan, arrowSpan, body |
| Unary | operator, operatorSpan, operand |
| Binary | operator, operatorSpan, left, right |
| SlotCreation | target, operatorSpan, value |
| MultipleSlotCreation | targets, targetSpan, operatorSpan, value |
| Assignment | target, operatorSpan, value |
| NonLocalReturn | spelling, keywordSpan, expression |
| ContextualIf | condition, headerSpan, trueBody, elseSpan, falseBody |
| ContextualWhile | condition, headerSpan, body |
| ContextualUntil | body, keywordSpan, condition, headerSpan |
| ContextualFor | form, binder, binderSpan, headerSpan, iterable, initial, terminal, step, body |
| ContextualMatch | subject, headerSpan, table |
| BracedBody | expressions |
| Argument | form, name, nameSpan, expression |
| Parameter | form, name, nameSpan, defaultValue |
| ObjectItem | form, expression |
| MapTable | entries |
| MapEntry | key, value |

Sequences are ordered ordinary Arrays; empty sequences are fresh Arrays.
Optional fields always exist and use null for absence. Records and structural
Arrays are mutable ordinary objects, independent between invocations. There is
no node prototype hierarchy, hidden public accounting field, cursor, parent
pointer, execution Context or visitor protocol.

`Literal.literalKind` is `NUMBER`, `STRING`, `TRUE`, `FALSE` or `NULL`.
NUMBER preserves the original spelling String without numeric conversion;
STRING reuses the lexer's decoded String; the other values are canonical
`true`, `false` and `null`. `Intrinsic.name` is `this` or `context`; `args`
is an ordinary Name. Member names and unary/binary operator spellings remain
as written. Groups are preserved.

`Closure.parameterForm` is `BARE` or `PARENTHESIZED`. Its body is the actual
expression or BracedBody. `Parameter.form` is `PLAIN`, `DEFAULT` or `REST`;
only DEFAULT has a non-null `defaultValue`. `Argument.form` is `POSITIONAL`,
`NAMED` or `SPREAD`; only NAMED has non-null `name` and `nameSpan`.
`Call.trailingBody` is a separate BracedBody or null, never a synthetic Argument.
`ObjectItem.form` distinguishes `EXPRESSION` and `COMPOSITION`.
`Object.parentExpression` is null when no parent is written.

Contextual forms preserve their written headers and bodies rather than creating
synthetic closures or protocol calls. `NonLocalReturn.spelling` is `^` or
`return`. The optional `elseSpan` and `falseBody` of ContextualIf are both null
or both present. `ContextualFor.form` is `GENERIC` or `NUMERIC`; its binder is
the written identifier String with `binderSpan`. GENERIC uses `iterable` and
null numeric fields; NUMERIC uses `initial`, `terminal`, an optional `step` and
null `iterable`. MapConstruction and ContextualMatch contain a MapTable covering
the written braces. MultipleSlotCreation contains ordered Name targets.
This representation precedes canonicalization; no written operation is lowered.

Limits are inclusive. `maxPieces` includes EOF. `maxRecords` counts all labeled
records, including Program and auxiliary Argument, Parameter, ObjectItem,
MapTable and MapEntry records, but excludes spans, Arrays, pieces and the result
wrapper. Before nested recognition or record allocation, admission also counts
committed enclosing records still awaiting construction and the next child,
without counting the reserved Program twice or recounting completed operands.
`maxDepth` counts record nesting, with Program at depth one and
child-bearing auxiliary records participating. Empty input fits `(1, 1)`, `x`
needs `(2, 2)` and `(x)` needs `(3, 3)`. Structural failures signal a fresh
`ParserLimitError` with `{ limit, maximum }`, where limit is `maxRecords` or
`maxDepth`. Contextual lookahead builds no abandoned records. Private subtree
heights avoid repeated tree walks, delimiter partners are indexed once, flat
lists use ArrayBuilder, and nested recognition runs through explicit private
grammar continuations instead of growing the host stack.

## Consuming the package

Consumers pin the package through the ordinary package mechanism and import
its exports through `dep:`. In a workspace, stage this directory as a member
and declare a path dependency:

```toml
manifest-version = 1

[package]
id = "my-app"
version = "1.0.0"

[exports]
Main = "Main"

[dependencies.source]
path = "source"

[workspace]
members = ["source"]
```

```protos
Lexer: import("dep:source/Lexer")
Highlight: import("dep:source/Highlight")

pieces: Lexer.lex("x: 1 + 2").pieces
runs: Highlight.runs("x: 'a\\n'").runs
```

The consumer's `protos.lock` records the workspace member and the dependency
edge (`protos/tests/package-tool/source-lexer/` is a complete example), and
its resolution-input digest pins the exact manifest versions.

## Unicode data

`internal/UnicodeData.protos` is generated data: the byte-identical payload of
`src/main/resources/com/guillermomolina/protos/lexer/unicode17.bin` (Unicode
17.0.0 XID_Start, XID_Continue, canonical combining classes, canonical
decompositions and primary compositions), encoded as unpadded Base64url
chunks. Regenerate it offline from the repository binary with:

```sh
python3 tools/generate_unicode17_data.py --guest-carrier-from-binary
```

The generator's default mode rebuilds both outputs from the Unicode 17.0.0
UCD. The data is subject to the Unicode License V3; see
`THIRD_PARTY_NOTICES.md`. The package decodes it with `std:text/base64url`,
validates its structure, and fails visibly on any inconsistency.

## Website integration requirements

The first planned consumer is the Protos website. That integration is not
implemented here; the consumer must provide:

- highlighting of at most the first 64 candidate code blocks of a document;
- at most 32,768 UTF-16 units per block (pass a matching `maxScalars`);
- at most 32,769 pieces per block (`maxPieces: 32769`);
- a total highlighted budget of 131,072 UTF-16 units per document;
- a safe uncolored fallback whenever a limit is reached or an error occurs;
- Markdown fence extraction owned by D266, and HTML serialization and
  escaping owned by D267;
- website theme and TextMate grammar reconciliation as consumer
  responsibilities.

## Validation gates

Each gate supplies different evidence. Only the first runs automatically;
none of the others has been reported as passed merely by existing.

1. **Ordinary JUnit differential (automatic).**
   `ProtosI185LexerDifferentialTest` stages the dependent fixture once and
   performs one package run over a bounded input set: labelled VALID and
   INVALID fixtures, independently specified recovery regions and the
   exact-byte files under `protos/tests/package-tool/source-lexer/fidelity/`.
   It compares every result with the existing Java lexer, strict with
   recovering operation, and highlighting with the recovered pieces.

   ```sh
   mvn test -Dtest=ProtosI185LexerDifferentialTest
   ```

2. **Package-local semantic contracts (manual).** The Protos fixtures in
   `tests/` run through the non-exported entry `tests/Run`, which fails
   unless at least one test ran and none failed:

   ```sh
   cd protos/packages/source
   protos run tests/Run
   ```

3. **Exhaustive Unicode gates (manual).**
   `scripts/i185-source-lexer-conformance.py` checks XID_Start and
   XID_Continue over every code point, every NormalizationTest record plus
   explicit Hangul, blocking, leading non-starter and adversarial cases, and
   byte equality of the generated carrier with `unicode17.bin`. Its sections
   are selected with `--section contracts|carrier|xid|nfc|corpus|markdown|all`
   (repeatable; default `all`, `--skip-corpus` kept for compatibility, and
   `--require-mode` to insist on a distribution mode). It prints one
   `SECTION <name> PASS|FAIL` line per section and
   `I185_SOURCE_LEXER_CONFORMANCE=PASS` only when every section ran; partial
   selections end with `...=PARTIAL`.

4. **Corpus and Markdown differential (manual, opt-in JUnit).** The Java-oracle
   comparison of every repository `.protos` file and every `protos` fenced
   block extracted by `std:markdown`:

   ```sh
   mvn test -Dtest=ProtosI185LexerDifferentialTest -Dprotos.sourceLexer.exhaustive=true
   ```

   The script's `corpus` and `markdown` sections check exact source
   preservation through recovery and highlighting only; they are not a
   substitute for this Java-oracle gate, and running one of the two corpus
   paths per acceptance cycle is enough for the evidence it supplies.

5. **Installed distribution smoke (manual).**
   `python3 scripts/i185-source-lexer-native-smoke.py <root>/bin/protos --mode native`
   requires an installed Native distribution layout (it does not trust the
   flag alone and does not force `PROTOS_HOME`), runs bounded semantic checks
   with no grants, checks that two Processes do not share module state, and
   runs the package contracts.

6. **Performance measurements (manual).** `benchmarks/Run` measures lexing and
   highlighting separately on deterministic workloads, including one
   identifier whose combining sequence grows with the input size, in
   canonical and adversarial order. Representative files are read as exact
   bytes when a filesystem is granted:

   ```sh
   cd protos/packages/source
   protos run --allow-clock benchmarks/Run 5
   protos run --allow-clock --allow-filesystem=<dir> benchmarks/Run 5 <file>...
   ```

## Parser acceptance and measurements

Inspect both the staged and unstaged delta and check whitespace first:

```sh
git diff --cached --check
git diff --check
```

Run each stage separately and stop at its first failure. Select the named JUnit
method rather than the entire class, so a completed package-contract run is not
repeated by the bounded or exhaustive differential command.

**1. Compile Java tests without executing tests.**

```sh
mvn -DskipTests test-compile
```

**2. Execute the package contracts once.** This method runs the existing lexer,
Unicode and highlight suites plus ParserContract, ParserGrammar and ParserLimits.
It requires actual PASS records from all three parser suites and a consistent,
nonzero SUMMARY. A separate direct `tests/Run` invocation is unnecessary.

```sh
mvn test -Dtest='ProtosI189ParserDifferentialTest#packageContractsExecuteEveryParserSuite'
```

**3. Execute the bounded strict differential once.** Fixtures are batched through
the real dependent-package route and complete normalized Surface trees are
compared with the Java tooling parser. Literal projection compares actual true,
false and null payloads, not just the literal discriminator. The oracle only
tokenizes and parses: corpus text is never compiled or executed.

```sh
mvn test -Dtest='ProtosI189ParserDifferentialTest#boundedGrammarCorpusMatchesTheJavaOracleInOnePackageRun'
```

The differential fixtures deliberately retain two currently known Java-oracle
discrepancies found by source inspection: `return[0].true = x` and
`return[0].\nname = x` must be ordinary Assignments under the grammar's contextual
return mutation-target exclusion. The existing Java `TokenCursor` only skips a
DOT followed immediately by IDENTIFIER in that lookahead, and consequently
recognizes a NonLocalReturn for these cases. The package parser handles reserved
member names and the grammatical continuation after DOT. These inputs remain
in the bounded full-tree comparison, with no mismatch allowlist; acceptance
cannot be declared green while the discrepancy persists. Production Java is
outside this change's authorized scope. The specification is unchanged.

These discrepancies remain a separate unresolved strict-differential acceptance
blocker. Passing package contracts or installed smoke does not discharge it or
constitute complete I189 acceptance.

**4. Explicitly opt into the exhaustive differential.** This is a more expensive
repository-wide gate; run it after focal reconciliation. It includes repository
packages, the parser's and lexer's own sources, and Protos fences extracted by
the existing Markdown implementation. Sources under this package's Parser,
Lexer, Highlight, internal, tests and benchmarks directories must parse
successfully (`Expect.VALID`), even if both parsers would otherwise reject them.
`ownAccepted` counts successful own-source full-tree comparisons independently
of the other accepted/rejected and extracted-block counts. Deliberate malformed
fixtures and exact-byte lexical fidelity data elsewhere remain in the corpus;
they are compared without assuming that each is a valid complete Program.
Documentation fragments likewise retain their independent classification.
Every explicit exclusion is reported.

```sh
mvn test -Dtest='ProtosI189ParserDifferentialTest#exhaustiveRepositoryCorpusMatchesTheJavaOracle' -Dprotos.sourceParser.exhaustive=true
```

**5. Check installed JVM/Native acceptance and structural parity.**

Installed acceptance builds nothing. Supply an existing launcher. Native mode
requires an installed Native distribution outside the checkout. The optional
opposite-mode launcher runs the same contracts and fixtures and requires exact
structural projection equality; independent exit codes alone do not claim parity:

```sh
python3 scripts/i189-source-parser-native-smoke.py /jvm-root/bin/protos --mode jvm
python3 scripts/i189-source-parser-native-smoke.py /native-root/bin/protos --mode native --compare-executable /jvm-root/bin/protos
```

**6. Measure only after functional reconciliation.** Neither measurements nor
independent successful smoke runs replace strict differential acceptance.
The benchmark builds each workload before timing and reports source size, piece
count, labeled record count, retention, repetitions, warm-up versus measurement,
and nanoseconds, consuming actual results in a checksum. The lexer baseline and
full parse modes are measured separately; their difference is not an exact
parser-only measurement. Clock authority exists only in this harness:

```sh
(cd protos/packages/source && /jvm-root/bin/protos run --allow-clock benchmarks/ParserRun 5 2)
(cd protos/packages/source && /native-root/bin/protos run --allow-clock benchmarks/ParserRun 5 2)
```

For JVM allocation samples, existing launcher JVM-option forwarding can record
JFR without adding parser instrumentation:

```sh
(cd protos/packages/source && JAVA_TOOL_OPTIONS='-XX:StartFlightRecording=filename=/tmp/source-parser.jfr,settings=profile,dumponexit=true' /jvm-root/bin/protos run --allow-clock benchmarks/ParserRun 5 2)
jfr summary /tmp/source-parser.jfr
jfr print --events jdk.ObjectAllocationSample /tmp/source-parser.jfr
```

Allocation samples are not exact allocation totals or retained-heap sizes.
For retained-heap inspection, use the existing JVM's `jcmd <pid> GC.heap_dump
/tmp/source-parser.hprof` while the measured process is alive, and inspect its
retaining paths with the available heap-analysis tooling. The benchmark does
not keep all previous parse results alive or report fabricated memory numbers.
The existing explicit compilation audit is `make check-truffle-compilation`;
Native availability alone is not evidence of guest Tier-2 compilation.
After focused acceptance is reconciled, use the repository's applicable
`make check` and integrated validation gate. The current fail-closed impact
selector classifies the new package and acceptance-script paths as `FULL`, so
final functional validation is `make test-all`. Do not repeat the expensive
exhaustive I185 Unicode conformance gate for this additive parser change.
No execution result is claimed here.
