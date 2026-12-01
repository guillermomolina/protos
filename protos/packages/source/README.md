# protos-source

`protos-source` is an ordinary first-party Protos package that recognizes
Protos source text losslessly and classifies it for presentation. It is
written entirely in Protos: the lexer, the Unicode 17.0.0 property reader, NFC
validation, malformed-source recovery and the highlight classifier are
ordinary package source. It is not a Standard Library module and adds no
`std:` import path.

The package recognizes text only. It contains no parser, canonicalizer,
compiler, syntax tree, semantic highlighter or editor protocol, and it never
evaluates or executes the source it reads. Lexing needs no filesystem,
network, clock or other I/O authority. The Java execution frontend of the
Protos runtime is unchanged and does not use this package.

## Exports

`package.toml` exports exactly two MODULEs:

| Export | Module directory | Purpose |
|---|---|---|
| `Lexer` | `Lexer/` | Lossless lexical recognition |
| `Highlight` | `Highlight/` | Presentation runs built from one recovering lexer pass |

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
