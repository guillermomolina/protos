Independent frontend retirement references captured by the maintainer from the
original Java recognizers before their removal at I190-B. These are inert test
data. They must never be regenerated from the Protos frontend under test.

The capture input revision is `e220c9b755d7705a939e88e87cf5dcb901c9e9be`.
The original probes and capture inputs remain under
`target/i190-oracle-retirement/`; they are not build or runtime dependencies.

| File | Retained observations | Original SHA-256 |
| --- | --- | --- |
| `baseline.tsv` | 358: lexer 110, parser 138, lexical diagnostics 68, syntax diagnostics 4, tooling 13, canonical parity 25 | `172327ff1241773d24eb9efe515336c8916e9e161e3b26988fa33c855f5b2e37` |
| `corpus.tsv` | 1,978: 1,393 files and 585 fenced Protos blocks | `b15e9d364a027a65f9be08a97973ee2579cbfd92494149c5de843c3af8885763` |
| `markdown-inventory.tsv` | 116 documents, including documents with zero blocks | Original document paths and extracted block counts |

The three TSV files are byte-for-byte copies of the supplied captures. Baseline
columns are family, source digest, observation digest, Base64 source and Base64
observation. Corpus columns are label, source digest, lexical status, rejected
scalar offset, lexical observation digest, parser status and parser observation
digest. Markdown inventory columns are document path and block count.

All captured strings use explicit big-endian UTF-16 code units, without a BOM.
This is intentional, including unpaired surrogates. Digests of strings cover
those same code units. Base64 uses the ordinary padded alphabet. The TSV file
checksums cover the original file bytes, not decoded strings. No newline, BOM,
Unicode normalization or replacement-character transformation is permitted.

`HistoricalFrontendReferences` observes JVM test results in the original
length-prefixed format: `N;`, `S<length>:<text>`, `B0;`/`B1;`, `D` plus numeric
class and spelling, `E` plus enum class and name, `O`/`I` plus optional value,
`L<count>:` plus elements, and `R` plus record class, component count and ordered
component name/value pairs. Unknown value types fail. It neither recognizes
source nor reconstructs trees. Accepted lexical projections contain the full
ordered pieces and `-1`; accepted parser projections contain the full normalized
`PARSE OK` line. The bounded captures compare complete observations; corpus
entries compare the corresponding complete observation digest.

`ProtosI190CanonicalReferences` is a typed transcription of the 25 captured
canonical outcomes and exact source strings. JVM bounded parser tests check this
transcription against `baseline.tsv`. Native stages only these typed constructor
values, without the snapshot observer, capture resources or new reflection
metadata. The probe contract changed so a pre-retirement Native executable
cannot satisfy the new acceptance launcher.

Both exhaustive JUnit method names and their existing opt-in properties remain
unchanged. Their historical names retain “JavaOracle” for selector compatibility;
they now consume these captures and never execute a Java recognizer. CommonMark
extraction and guest record framing remain the existing facilities.

Migration acceptance requires running both exhaustive entry points with strict
reference coverage. Maintainer command (potentially long-running):

```sh
mvn -Dtest=ProtosI185LexerDifferentialTest,ProtosI189ParserDifferentialTest \
  -Dprotos.sourceLexer.exhaustive=true \
  -Dprotos.sourceParser.exhaustive=true \
  -Dprotos.frontend.referenceCoverage.strict=true test
```

Strict coverage requires every captured corpus label to be present with the
exact captured source digest, no new or changed input, and the complete Markdown
document/block inventory to match. It is a test-only migration gate, separate
from the frontend maintenance launcher and installed JVM/Native acceptance.

During subsequent repository evolution, omit the strict property. Every current
input still runs through the applicable classification, partition, diagnostic,
highlight, framing, own-source acceptance and normative checks. A historical
comparison requires the exact source digest; it never uses an expectation for
different text. Both suites print matching, new/changed and unmatched historical
coverage, identifying unreferenced sources and inventory changes explicitly.
No historical equivalence is claimed for those inputs. Missing bounded authored
case expectations remain failures. No capture is automatically rewritten.
