# Source analysis

The Standard Library provides lossless source recognition, presentation runs and
written Surface AST parsing through `std:source/lexer`, `std:source/highlight`
and `std:source/parser`. The implementation is entirely Protos under
`protos/lib/source`. It ships with the library: no frontend package installation,
dependency declaration, workspace membership or separate frontend version is
needed. Installed JVM and Native support is subject to distribution acceptance.

[The source-analysis specification](../../../spec/semantics/SOURCE_ANALYSIS.md)
is the normative authority. Public analysis is distinct from ongoing compiler
bootstrap integration; relocation does not establish I190 feasibility.

```protos
Lexer: import("std:source/lexer")
Highlight: import("std:source/highlight")
Parser: import("std:source/parser")
```

## Learning path

1. **No package needed.** Import the three modules above; they ship with the
   Standard Library on `main` after the 0.4.252 distribution. Earlier
   `protos-source` package installation, `dep:` imports and workspace
   membership are obsolete.
2. **Nothing executes.** Lexing, highlighting and parsing only read the String.
   They resolve no imports or names.
3. **Coordinates** are zero-based, half-open Unicode scalar offsets: a
   supplementary character counts once.
4. **Lexing is lossless.** Concatenating every piece's `rawText` reproduces the
   source. Strict lexing signals the first `LexicalError`; `recover: true`
   turns malformed regions into `ERROR` pieces plus diagnostics.
   Lesson: [`17-source-analysis/01-lossless-lexer.protos`](../../../protos/tutorials/17-source-analysis/01-lossless-lexer.protos).
5. **Highlighting answers roles**, not colors or HTML; run text rebuilds the
   source. Lesson: [`17-source-analysis/02-highlighting.protos`](../../../protos/tutorials/17-source-analysis/02-highlighting.protos);
   cookbook: [`examples/source/highlighted-html.protos`](../../../protos/examples/source/highlighted-html.protos)
   maps roles to CSS classes through [`std:html`](html.md).
6. **The parser preserves written syntax** (groups, literal spellings,
   contextual forms); it is not the canonicalized executable AST. Source and
   pieces are retained only with `retainSource: true`. Syntax failures are
   strict `ParseError`s. Lesson: [`17-source-analysis/03-surface-ast.protos`](../../../protos/tutorials/17-source-analysis/03-surface-ast.protos);
   cookbook: [`examples/source/source-summary.protos`](../../../protos/examples/source/source-summary.protos).
7. **Limits are deterministic and inclusive** and fail with `LexerLimitError`
   or `ParserLimitError`, distinct from lexical and syntactic failures.
   Lesson: [`17-source-analysis/04-analysis-limits.protos`](../../../protos/tutorials/17-source-analysis/04-analysis-limits.protos).

The experimental compiler-bootstrap work is separate from this public
programming surface and is not covered by these lessons.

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

The library publishes both Error prototypes on the `Lexer` MODULE:

```protos
Lexer.LexicalError.handle(() => { Lexer.lex(text) }, (error) => { error.code })
Lexer.LexerLimitError.handle(() => { Lexer.lex(text) }, (error) => { error.limit })
```

Results are fresh: no piece, Array or record is shared with another call or
with module state.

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
Parser: import("std:source/parser")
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
unchanged. Syntax failures signal fresh module-local `ParseError` occurrences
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

## Unicode data

`src/main/resources/com/guillermomolina/protos/lexer/unicode17.bin` remains
the reference binary payload (Unicode 17.0.0 XID_Start, XID_Continue,
canonical combining classes, canonical decompositions and primary
compositions). `internal/UnicodeData.protos` is generated data holding the
same content directly as eight frozen Arrays of Integers: the XID_Start,
XID_Continue and combining-class ranges, the decomposition scalars, offsets
and entries, and the composition keys and values. The generator decodes and
validates the payload once and emits the tables from it, so importing the
library performs no Base64url decoding or table reconstruction; it only binds
the tables and checks their version and dimensions. The source-lexer
conformance harness independently rebuilds the complete binary payload from
the emitted tables and compares it byte for byte with `unicode17.bin`.
Regenerate the carrier offline from the repository binary with:

```sh
python3 tools/generate_unicode17_data.py --guest-carrier-from-binary
```

The generator's default mode rebuilds both outputs from the Unicode 17.0.0
UCD. The data is subject to the Unicode License V3; see
`THIRD_PARTY_NOTICES.md`.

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

## Validation and acceptance

The seven public suites are registered under canonical owner `source`:

```sh
make test-protos-lib LIB=source
```

The auxiliary public reporter runs every suite and preserves individual records:

```sh
protos protos/tests/conformance/library/source/Run.protos
```

Private Unicode and ArrayBuilder checks execute the exact repository sources,
separately from installed public acceptance:

```sh
protos protos/SourceWhitebox.protos contracts
```

Bounded differential tests use hosted direct-file execution and the unchanged
Java oracle. Exhaustive gates remain opt-in:

```sh
mvn test -Dtest=ProtosI185LexerDifferentialTest,ProtosI189ParserDifferentialTest
mvn test -Dtest=ProtosI185LexerDifferentialTest -Dprotos.sourceLexer.exhaustive=true
mvn test -Dtest=ProtosI189ParserDifferentialTest -Dprotos.sourceParser.exhaustive=true
```

The differential fixtures deliberately retain two currently known Java-oracle
discrepancies found by source inspection: `return[0].true = x` and
`return[0].\nname = x` must be ordinary Assignments under the grammar's contextual
return mutation-target exclusion. The existing Java `TokenCursor` only skips a
DOT followed immediately by IDENTIFIER in that lookahead, and consequently
recognizes a NonLocalReturn for these cases. The library parser handles reserved
member names and the grammatical continuation after DOT. These inputs remain
in the bounded full-tree comparison, with no mismatch allowlist; acceptance
cannot be declared green while the discrepancy persists. Production Java is
outside this change's authorized scope. The specification is unchanged.

These discrepancies remain a separate unresolved strict-differential acceptance
blocker. Passing public contracts or installed smoke does not discharge it or
constitute complete I189 acceptance.

Installed acceptance uses existing distributions outside the checkout, without
copying the frontend or overriding the library root:

```sh
python3 scripts/i185-source-lexer-native-smoke.py /jvm-root/bin/protos --mode jvm
python3 scripts/i185-source-lexer-native-smoke.py /native-root/bin/protos --mode native
python3 scripts/i189-source-parser-native-smoke.py /native-root/bin/protos --mode native --compare-executable /jvm-root/bin/protos
```

The manual `scripts/i185-source-lexer-conformance.py` harness retains complete
Unicode 17 XID/NFC checks, carrier verification and deterministic regeneration,
corpus scanning and Markdown fences. Partial runs cannot report overall PASS.
Private repository-source sections are distinct from installed public execution.

## Benchmarks

Workload construction and structural counting precede measured operations.
Clock authority belongs only to the benchmark. Run only after acceptance:

```sh
protos --allow-clock protos/benchmarks/source/Run.protos 5
protos --allow-clock protos/benchmarks/source/ParserRun.protos 5 2
```

Lexer and full-parser measurements remain separate; their difference is not an
exact parser-only measurement. Allocation sampling and retained-heap inspection
require independent profiling; no performance or execution result is claimed.
