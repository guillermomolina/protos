# Protos tutorials

This directory teaches Protos progressively. Tutorial source files use the canonical `.protos` extension.

The tutorials are explanatory, non-normative material. If an example conflicts with the normative specification under `spec/`, the specification wins.

Print-dependent tutorial programs are maintained as executable standalone-CLI sources. The CLI regression suite discovers every `.protos` file in this tree containing `print(` and executes it unchanged, including Future/Actor lessons that require RootActor task suspension and resumption.
Package lesson `08-language-interactions/06-package-exports/` instead uses
`protos run Main` from its directory; its `module.protos` files are **not**
standalone CLI entries and deliberately contain no `print(` call. They are
covered by the DOC020 package learning-material integration test.

Start with the numbered directories in order. Each source file focuses on one language mechanism and is intentionally small.

The `03-closures/` lessons build on each other: `01-closure.protos` introduces
ordinary Closure values, `02-captured-state.protos` introduces lexical capture,
and [`03-closures/03-return-home.protos`](03-closures/03-return-home.protos)
introduces normal final-expression results and the equivalence of `^value` and
contextual `return value`. The third lesson demonstrates an early exit through
nested callbacks and records the visited elements in an explicit counter, so the
skipped remainder of the enclosing function is observable.

[`01-values-and-slots/04-bitwise-operators.protos`](01-values-and-slots/04-bitwise-operators.protos)
teaches the six bitwise and shift operators (`&`, `|`, binary `~`, prefix `~`,
`<<`, `>>`). It distinguishes binary XOR from unary NOT by position, shows that
Integer is unlimited and that fixed-width fields need explicit masks, contrasts
the strict evaluation of `&` and `|` with the lazy Boolean `&&`, and
demonstrates that each operator sends an ordinary message (such as `bitAnd`)
to its receiver, including a custom object. It runs with the standalone CLI.

The control-flow progression continues with
[`04-control-flow/04-contextual-for.protos`](04-control-flow/04-contextual-for.protos).
It introduces generic Array traversal, ascending and descending numeric ranges,
signed and dynamic steps, Closure-parameter binder scope, and the exact
relationship with ordinary `each`. The lesson runs unchanged through the
standalone CLI without imports or additional host authority. See the
[control-flow guide](../../docs/guide/04-control-flow-through-protocols.md#the-contextual-for-forms-are-each-and-eachstep)
for the accompanying explanation. It then reaches
[`04-control-flow/05-contextual-match.protos`](04-control-flow/05-contextual-match.protos):
multi-way selection, ordinary `caseOf` equivalence, lazy actions, structural
captures, eager evaluation of the subject and keys, and the distinction between
explicit Closures and implicitly wrapped expressions. This lesson also runs
through the normal CLI without imports or additional capabilities. See the
[contextual matching section](../../docs/guide/12-matching-expressions.md#contextual-match).

The collection progression continues after Map and IdentityMap with
[`05-collections/03-array-copies-and-queries.protos`](05-collections/03-array-copies-and-queries.protos)
(fresh Array copy/edit operations, default sort, ordered queries and saturating
prefix/suffix copies), then
[`05-collections/04-array-bulk-transformations.protos`](05-collections/04-array-bulk-transformations.protos)
(`flatMap`, `zip`, `partition`, `distinct` and callback snapshot behavior).
The fifth lesson,
[`05-collections/05-collection-capabilities.protos`](05-collections/05-collection-capabilities.protos),
compares element replacement with growth, fresh Arrays with receiver mutation,
Map and Set with IdentitySet, mathematical Vector/Matrix addition, and String
and Range traversal. Results and contracts depend on the receiver. All three
run unchanged with the standard CLI and require no additional host permissions.

The `07-call-arguments/` progression now has two lessons:
[`01-defaults-args-and-rest.protos`](07-call-arguments/01-defaults-args-and-rest.protos)
introduces positional arguments, defaults, and rest; then
[`02-named-arguments.protos`](07-call-arguments/02-named-arguments.protos)
teaches D237 names in any order, MIX-C positional indices, spread, explicit
`null`, and grouped slot creation. Both run with the standalone CLI and need
no extra host authority. The [Closure guide](../../docs/guide/03-closures-methods-and-receivers.md#named-arguments-and-name-aware-calls-d237)
explains the corresponding dynamic binding and error boundaries.

The MODULE/SOURCE progression is
[`04-source-full-context.protos`](08-language-interactions/04-source-full-context.protos)
(SOURCE import and complete top-level context),
[`05-public-module-object.protos`](08-language-interactions/05-public-module-object.protos)
(actual Standard Library MODULE and public-value identity), followed by the
[`06-package-exports` project](08-language-interactions/06-package-exports/package.toml)
(explicit publication, private initializer capture and `package.toml`).
The first two run with `bin/protos <file>` from the product root. For the third,
change to its package directory and invoke
`/path/to/protos/bin/protos package manifest` followed by
`/path/to/protos/bin/protos run Main` (or use `protos` if it is on `PATH`).
The package project includes its matching `protos.lock`; the public CLI has no
lock-generation subcommand. See the [module guide](../../docs/guide/06-modules-and-imports.md).

Current progression:

1. `01-values-and-slots/`
2. `02-objects/`
3. `03-closures/`
4. `04-control-flow/`
5. `05-collections/`
6. `06-path-values/`
7. `07-call-arguments/`
8. `08-language-interactions/`
9. `09-futures/`
10. `10-actors/`
11. `11-actor-groups/`
12. `12-system-resources/`
13. `13-http/`
14. `14-linear-algebra/`
15. `15-structured-data/`
16. `16-documents/`
17. `17-source-analysis/`
18. `18-application-libraries/`
19. [`19-terminal-and-ui/`](19-terminal-and-ui/README.md)
20. [`20-interactive-tools/`](20-interactive-tools/README.md)
21. `21-observables/`

## Lessons added for the current Standard Library and Core

Unless a grant is listed, run each lesson from the product root with
`bin/protos <file>`; it needs no host authority, prints deterministic results
(the expected lines are written as comments next to each `print`), and is
executed by the standalone-CLI learning-material regression.
Availability: `16-documents/01`, `03`–`05` (HTML and XML), all of
`17-source-analysis/` and `09-futures/04` (Timing) need a build of current
`main`; they are newer than the 0.4.252 distribution.

| Lesson | Purpose | Grant | Guide |
|---|---|---|---|
| [`02-objects/03-reflective-slots.protos`](02-objects/03-reflective-slots.protos) | `createSlot`/`updateSlot` with runtime-computed names, failures, delegation, frozen objects | none | [bindings](../../docs/guide/01-bindings-contexts-and-state.md#runtime-computed-names-use-createslot-and-updateslot) |
| [`03-closures/03-return-home.protos`](03-closures/03-return-home.protos) (extended) | Method sends own their return home; nested callbacks; extraction keeps the captured home (`InvalidReturn`) | none | [closures](../../docs/guide/03-closures-methods-and-receivers.md#which-invocation-owns-the-return-home) |
| [`05-collections/06-sets-and-identity-sets.protos`](05-collections/06-sets-and-identity-sets.protos) | Equality versus identity membership, mutation, algebra, predicates | none | [collections](../../docs/guide/05-values-identity-equality-and-collections.md#working-with-set-and-identityset) |
| [`08-language-interactions/10-resolved-imports.protos`](08-language-interactions/10-resolved-imports.protos) | `import.resolve`, `import.isReference`, `import(reference)` and shared instance identity; its `10-resolved-imports/worker.protos` fixture is not an entry | none | [modules](../../docs/guide/06-modules-and-imports.md) |
| [`09-futures/04-deadline-observation.protos`](09-futures/04-deadline-observation.protos) | Monotonic samples, one-shot timer, observation before a deadline, deterministic `DeadlineExceeded`, independent source | `--allow-timing`; reports through a Process writer, so the print-based regression does not launch it | [futures](../../docs/guide/08-futures-and-structured-concurrency.md#deadlines-need-the-explicit-timing-capability) |
| [`12-system-resources/09-external-commands.protos`](12-system-resources/09-external-commands.protos) | `std:io/commands`: reusable descriptions, one command, a multi-stage byte pipeline, result inspection, independent observations and stop, borrowed endpoints | `--allow-execution` and host `/bin/echo`, `/bin/cat`, `/bin/ls`, `/bin/sleep`; reports through a Process writer, so the print-based regression does not launch it | [I/O helpers](../../docs/guide/library/io.md#external-commands-and-byte-pipelines-stdiocommands) |
| [`12-system-resources/08-command-line-options.protos`](12-system-resources/08-command-line-options.protos) | `std:cli/command_line` options, positionals, parse results, help, invalid input | none | [CLI library](../../docs/guide/library/cli.md) |
| [`15-structured-data/01-json-tree.protos`](15-structured-data/01-json-tree.protos) | JSON nodes, exact decimals, construction, encoding, duplicate names | none | [JSON](../../docs/guide/library/json.md) |
| [`15-structured-data/02-json-events.protos`](15-structured-data/02-json-events.protos) | Chunked event parsing, terminal failures, event writer | none | [JSON](../../docs/guide/library/json.md) |
| [`15-structured-data/03-toml-configuration.protos`](15-structured-data/03-toml-configuration.protos) | Nested tables, temporal nodes, TOML 1.0 versus 1.1, encoding | none | [TOML](../../docs/guide/library/toml.md) |
| [`15-structured-data/04-csv-rows.protos`](15-structured-data/04-csv-rows.protos) | Quoting, empty fields, chunk boundaries, encoding | none | [CSV](../../docs/guide/library/csv.md) |
| [`15-structured-data/05-uri-references.protos`](15-structured-data/05-uri-references.protos) | Seven components, absent versus empty, formatting, resolution | none | [URI](../../docs/guide/library/uri.md) |
| [`16-documents/01-structured-html.protos`](16-documents/01-structured-html.protos) | Text versus markup, attributes, escaping, URI rejection, limits | none | [HTML](../../docs/guide/library/html.md) |
| [`16-documents/02-markdown-tree.protos`](16-documents/02-markdown-tree.protos) | CommonMark tree, GFM task items, positions, tree walking | none | [Markdown](../../docs/guide/library/markdown.md) |
| [`16-documents/03-xml-tree.protos`](16-documents/03-xml-tree.protos) | Namespace-aware queries, serialization, DTD rejection | none | [XML](../../docs/guide/library/xml.md) |
| [`16-documents/04-xml-events.protos`](16-documents/04-xml-events.protos) | Chunked events, terminal reuse, depth budget, event writer | none | [XML](../../docs/guide/library/xml.md) |
| [`16-documents/05-social-metadata.protos`](16-documents/05-social-metadata.protos) | Open Graph and Twitter Card metadata and its rejections | none | [HTML](../../docs/guide/library/html.md#social-metadata) |
| [`17-source-analysis/01-lossless-lexer.protos`](17-source-analysis/01-lossless-lexer.protos) | Pieces, trivia, EOF, rawText reconstruction, strict and recovering modes | none | [source analysis](../../docs/guide/library/source.md) |
| [`17-source-analysis/02-highlighting.protos`](17-source-analysis/02-highlighting.protos) | Presentation runs, reconstruction, invalid runs | none | [source analysis](../../docs/guide/library/source.md#highlight) |
| [`17-source-analysis/03-surface-ast.protos`](17-source-analysis/03-surface-ast.protos) | Program records, groups, literal spelling, contextual syntax, retention, ParseError | none | [source analysis](../../docs/guide/library/source.md#parser) |
| [`17-source-analysis/04-analysis-limits.protos`](17-source-analysis/04-analysis-limits.protos) | Lexer and parser limits; lexical versus syntactic versus limit failures | none | [source analysis](../../docs/guide/library/source.md) |
| [`18-application-libraries/01-dates-and-durations.protos`](18-application-libraries/01-dates-and-durations.protos) | Civil dates, periods, durations, instants, offsets, ISO 8601/RFC 3339 | none | [date and time](../../docs/guide/library/datetime.md) |
| [`18-application-libraries/02-regular-expressions.protos`](18-application-libraries/02-regular-expressions.protos) | Search, named captures, findAll, replacement, split, flags, invalid patterns | none | [regex](../../docs/guide/library/regex.md) |
| [`18-application-libraries/03-structured-logging.protos`](18-application-libraries/03-structured-logging.protos) | Levels, context fields, memory sink, explicit formatters | none | [logging](../../docs/guide/library/logging.md) |
| [`18-application-libraries/04-semantic-versions.protos`](18-application-libraries/04-semantic-versions.protos) | Parsing, formatting, precedence, prerelease and build metadata | none | [semver](../../docs/guide/library/semver.md) |
| [`18-application-libraries/05-text-encoding-and-style.protos`](18-application-libraries/05-text-encoding-and-style.protos) | UTF-8, UTF-16LE, Base64url, styled text, color mode | none | [text](../../docs/guide/library/text.md) |
| [`18-application-libraries/06-tests-and-assertions.protos`](18-application-libraries/06-tests-and-assertions.protos) | `Test` values, `require`, `signals`, `AssertionFailure`; a standalone lesson, not a registered corpus | none | [Test Tool](../../docs/guide/tools/test-tool.md#writing-tests-with-stdtesttest-and-stdtestassertions) |
| [`18-application-libraries/07-internationalization.protos`](18-application-libraries/07-internationalization.protos) | Locale normalization, catalogs, ordered translation, named arguments, escaped braces, cardinal plurals | none | [internationalization](../../docs/guide/library/i18n/README.md) |
| [`12-system-resources/10-portable-paths.protos`](12-system-resources/10-portable-paths.protos) | `std:io/paths` parse, components, parent, name, extension, stem, join, format; rejected portable text | none | [I/O helpers](../../docs/guide/library/io.md#learning-path-for-paths-and-files) |
| [`12-system-resources/11-file-and-directory-operations.protos`](12-system-resources/11-file-and-directory-operations.protos) | Directories, exclusive `writeNewText`, reading, metadata versus proven absence, predicates, bounded copy, owned-subtree removal | `--allow-filesystem=<existing disposable dir>`; reports through a Process writer | [I/O helpers](../../docs/guide/library/io.md#learning-path-for-paths-and-files) |
| [`12-system-resources/12-temporary-files.protos`](12-system-resources/12-temporary-files.protos) | Temporary directory and file, the returned record, writing and closing the owned File, explicit removal | `--allow-filesystem=<existing disposable dir>` and `--allow-entropy`; reports through a Process writer | [I/O helpers](../../docs/guide/library/io.md#temporary-resources-and-explicit-timestamps) |
| [`19-terminal-and-ui/01-semantic-widgets.protos`](19-terminal-and-ui/01-semantic-widgets.protos) | `std:ui` widgets as ordinary objects, Button results, weights, frozen child snapshots, validators | none | [UI](../../docs/guide/library/ui.md) |
| [`19-terminal-and-ui/02-first-screen.protos`](19-terminal-and-ui/02-first-screen.protos) | Pending drawing, explicit presentation, acquisition and close | manual: controlling terminal and library grants; [invocations](19-terminal-and-ui/README.md#the-terminal-lessons) | [terminal](../../docs/guide/library/terminal.md) |
| [`19-terminal-and-ui/03-unicode-and-presentation.protos`](19-terminal-and-ui/03-unicode-and-presentation.protos) | Unicode logical widths, colors and styled spaces | manual: controlling terminal and library grants; [invocations](19-terminal-and-ui/README.md#the-terminal-lessons) | [terminal](../../docs/guide/library/terminal.md) |
| [`19-terminal-and-ui/04-keyboard-and-resize.protos`](19-terminal-and-ui/04-keyboard-and-resize.protos) | Synchronous keyboard input, timeout and resize recomposition | manual: controlling terminal and library grants; [invocations](19-terminal-and-ui/README.md#the-terminal-lessons) | [terminal](../../docs/guide/library/terminal.md) |
| [`19-terminal-and-ui/05-modal-dialog.protos`](19-terminal-and-ui/05-modal-dialog.protos) | Owned modal presentation, validation and draft configuration | manual: controlling terminal and library grants; [invocations](19-terminal-and-ui/README.md#the-terminal-lessons) | [UI](../../docs/guide/library/ui.md) |
| [`19-terminal-and-ui/06-clipboard.protos`](19-terminal-and-ui/06-clipboard.protos) | Wayland CLIPBOARD text: explicit acquisition, absence versus empty text, limits, publication served by `poll()`, close | manual: Wayland compositor and the libc grant; [invocation](19-terminal-and-ui/README.md#the-clipboard-lesson) | [clipboard](../../docs/guide/library/clipboard/README.md) |
| [`19-terminal-and-ui/07-regional-presentation.protos`](19-terminal-and-ui/07-regional-presentation.protos) | Borrowed regional Panel/ProgressBar, draw/handle, style, enablement and explicit Screen custody | manual: controlling terminal and library grants | [UI](../../docs/guide/library/ui.md) |
| [`19-terminal-and-ui/14-managed-caret.protos`](19-terminal-and-ui/14-managed-caret.protos) | Managed cursor acquisition and per-publication caret descriptors | manual: controlling terminal and library grants | [terminal](../../docs/guide/library/terminal.md#managed-cursor) |
| [`19-terminal-and-ui/15-rich-text-editing.protos`](19-terminal-and-ui/15-rich-text-editing.protos) | Rich TextBox and `Editor.replaceRange`: selection, revisions, exact undo/redo | none | [UI](../../docs/guide/library/ui.md#rich-editing-and-the-managed-caret) |
| [`19-terminal-and-ui/16-input-history.protos`](19-terminal-and-ui/16-input-history.protos) | Caller-supplied committed-entry history snapshots | none | [UI](../../docs/guide/library/ui.md#rich-editing-and-the-managed-caret) |
| [`19-terminal-and-ui/17-timed-list-activation.protos`](19-terminal-and-ui/17-timed-list-activation.protos) | Explicit ListBox double-click with caller-sampled monotonic time | manual: controlling terminal, library grants and `--allow-timing` | [UI](../../docs/guide/library/ui.md#rich-editing-and-the-managed-caret) |
| [`20-interactive-tools/01-forced-redraw.protos`](20-interactive-tools/01-forced-redraw.protos) | Explicit native prerequisites, default versus forced Screen presentation, `ensure` restoration; the [lesson README](20-interactive-tools/README.md) also walks through `protos test --tui` on a sample project | `--allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6` (plus `--foreign-provider-path` on the JVM) and a real terminal; it prints nothing, so the print-based regression does not launch it | [terminal](../../docs/guide/library/terminal.md), [Test Tool](../../docs/guide/tools/test-tool.md#interactive-presentation---tui) |
| [`21-observables/01-observable-values.protos`](21-observables/01-observable-values.protos) | Reading and replacing values, identical writes, identity versus contents, unobserved inner mutation | none | [observables](../../docs/guide/library/observable.md) |
| [`21-observables/02-subscriptions.protos`](21-observables/02-subscriptions.protos) | Two observers, registration order, removing one then the other, idempotent removal | none | [observables](../../docs/guide/library/observable.md) |
| [`21-observables/03-computed-values.protos`](21-observables/03-computed-values.protos) | Explicit sources, calculation only on request, invalidation without calculation | none | [observables](../../docs/guide/library/observable.md) |
| [`21-observables/04-composite-state.protos`](21-observables/04-composite-state.protos) | Intermediate states from separate writes versus one composite replacement | none | [observables](../../docs/guide/library/observable.md) |

After the tests-and-assertions lesson, continue with a real external project:
the [pricing package](../examples/modules/public-module-pricing/README.md#testing-the-package)
registers test sources in `tests.toml` and runs them with
`protos test --project .` from its directory. It is a package project, not a
standalone SOURCE program: its test files are run only by the Test Tool.

The Timing lesson runs with:

```sh
bin/protos --allow-timing protos/tutorials/09-futures/04-deadline-observation.protos
```

It writes five confirmation lines through `std:io/process_streams` and exits
with status 0; any failed self-check signals `AssertionFailure`.

The system/resource progression deliberately uses two execution hosts:
`01-process-stream-output.protos` is a normal standalone-CLI lesson, while
`02-filesystem-text-roundtrip.protos` requires an explicitly provisioned
bootstrap-local `filesystem` capability. The standalone CLI provisions one only
when asked, over a directory that must already exist
(`protos --allow-filesystem=<existing-directory> protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos`);
the LM006 system/resource integration harness also executes it with confined
test storage. Without the explicit grant there is no `filesystem` binding: the
capability is intentionally not made ambient for tutorial convenience. The
lessons use the default portable provider of that grant;
`--filesystem-mode=reinforced` selects kernel confinement on supported Linux
hosts instead, with the same program and no fallback.

The filesystem progression continues with three lessons:

1. `10-portable-paths.protos` needs no grant and runs with
   `bin/protos protos/tutorials/12-system-resources/10-portable-paths.protos`.
2. `11-file-and-directory-operations.protos` needs a Filesystem grant over an
   existing disposable directory. It creates and then removes its own
   `lesson-files` subtree, and refuses to start when that name already exists:

   ```sh
   mkdir -p ./files-lesson
   bin/protos --allow-filesystem=./files-lesson \
       protos/tutorials/12-system-resources/11-file-and-directory-operations.protos
   ```

3. `12-temporary-files.protos` additionally needs Entropy for the random
   temporary names, and removes what it created:

   ```sh
   mkdir -p ./temporary-lesson
   bin/protos --allow-filesystem=./temporary-lesson --allow-entropy \
       protos/tutorials/12-system-resources/12-temporary-files.protos
   ```

Expected output of lesson 11:

```text
created lesson-files/notes/today.txt
read: Buy apples
a second exclusive write was refused
today.txt is a regular file of 10 bytes
a missing entry answers null
copied 10 bytes
removed lesson-files
```

Expected output of lesson 12:

```text
created a temporary directory
wrote 13 bytes to a temporary file
read back: draft content
removed the temporary resources
```

Both write through `std:io/process_streams`, check their results with assertions
and exit with status 0. They contain no `print` call, so the print-based regression, which
grants no Filesystem, does not launch them.

The standalone CLI lesson
[`12-system-resources/03-hmac-sha256.protos`](12-system-resources/03-hmac-sha256.protos)
introduces keyed HMAC-SHA256 over explicit standard Bytes, a complete 32-octet
tag and verification of unchanged and altered messages. The key is a public
RFC 4231 test fixture, **not** an application authentication secret. Importing
`std:crypto/hmac_sha256` requires no host grant and does not generate a key;
real application secrets need independently authorized acquisition and custody.
See the [cryptography guide](../../docs/guide/library/crypto.md) and the
[authentication cookbook example](../examples/crypto/hmac-sha256.protos).

The HTTP progression follows the same rule. `01-serve-one-response.protos`
(`Server.serveOne`) and `02-client-response-body.protos` (`Client.exchangeOne`
with incremental body reads) are standalone-CLI lessons over the in-memory
duplex of the support module `memory-duplex.protos`, whose byte-I/O and close
contracts are checked by the standalone-CLI source `memory-duplex-contract.protos`.
`03-host-and-client-over-tcp.protos` (`Host.owning` with the named options
`workers` and `maxConnections`, Client GETs over TCP, ownership and drain)
requires an explicitly provisioned bootstrap-local
`network` capability and the support module `hello-handler.protos` installed as
`app:hello`; `ProtosHttpLearningMaterialIntegrationTest` runs it in a Java
Polyglot embedding with socket access. `04-router-dispatch.protos`
(`std:http/router`) is a standalone-CLI lesson: the compiled Router is an
ordinary handler that needs no duplex and no authority. The
[HTTP guide](../../docs/guide/library/http.md) explains all five HTTP modules.

The authority-free lesson
[`13-http/05-strict-jwt.protos`](13-http/05-strict-jwt.protos) demonstrates
an explicitly injected test Bytes key, an explicit Instant, structured JSON
claims and HS256 issue/verify. Authentication does not itself grant account
permissions. See the [strict JWT guide](../../docs/guide/library/jwt.md).

The following lessons use the generic FFM provider (I144) and the shared SQLite
library:
[`08-language-interactions/07-ffi-provider-basics.protos`](08-language-interactions/07-ffi-provider-basics.protos)
(importing `ffi:sqlite3`, building signatures, scalar C calls, C results as
data, pre-entry rejection) and
[`12-system-resources/04-ffi-ownership-and-borrows.protos`](12-system-resources/04-ffi-ownership-and-borrows.protos)
(owned handles, `out` parameters, borrowed memory, release order), followed by
[`12-system-resources/05-sqlite-protos-first.protos`](12-system-resources/05-sqlite-protos-first.protos)
(public `std:sqlite`, typed parameters, copied rows and Closable cleanup).
These lessons need an explicit SQLite authorization on Linux x86-64. On the
portable JVM (JDK 25) the external provider JAR must also be loaded:
`bin/protos --foreign-provider-path <protos-ffm-provider.jar> --allow-library sqlite3=libsqlite3.so.0 <file>`.
The installed Native executable integrates the provider and needs only
`protos --allow-library sqlite3=libsqlite3.so.0 <file>`, restricted to its
registered finite C signature set. They check their results with assertions and finish
silently on success. See the
[FFM provider guide](../../docs/guide/interop/ffm-provider.md).

The public `std:ffi` path starts with
[`08-public-ffi-descriptors.protos`](08-language-interactions/08-public-ffi-descriptors.protos),
which needs no provider and runs with the CLI:
`bin/protos protos/tutorials/08-language-interactions/08-public-ffi-descriptors.protos`.
It follows the private `07` lesson but uses only `std:ffi` descriptors and
proves that importing the public MODULE does not grant native authority.
Continue with
[`09-public-ffi-bindings.protos`](08-language-interactions/09-public-ffi-bindings.protos)
for explicitly authorized C calls, then
[`05-public-ffi-owned-out.protos`](12-system-resources/05-public-ffi-owned-out.protos)
for output Arrays and owned handles, following the private
[`04-ffi-ownership-and-borrows.protos`](12-system-resources/04-ffi-ownership-and-borrows.protos)
lesson. These latter two programs require the applicable FFM provider (the
external JAR on the portable JVM, integrated on Native) and a SQLite library
authorized by the host; importing `std:ffi` grants no native authority.

The public SQLite path builds on `std:sqlite` and is distinct from both the
private provider lessons (`07-ffi-provider-basics`,
`04-ffi-ownership-and-borrows`) and the public `std:ffi` lessons
above. Follow this progression:

- [`05-sqlite-protos-first.protos`](12-system-resources/05-sqlite-protos-first.protos):
  introduction to `std:sqlite` and copied results.
- [`06-sqlite-query-lifecycle.protos`](12-system-resources/06-sqlite-query-lifecycle.protos):
  table creation, typed parameters, Statement reuse, errors and lifecycle.
- [`07-sqlite-durable-transactions.protos`](12-system-resources/07-sqlite-durable-transactions.protos):
  persistence, commit, rollback, explicit close and read-only reopen.

Supply a disposable SQLite filename for lesson 07. Both commands assume a
repository checkout containing the tutorial source. Portable JVM:

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar \
  --allow-library sqlite3=libsqlite3.so.0 \
  protos/tutorials/12-system-resources/07-sqlite-durable-transactions.protos \
  /tmp/protos-sqlite-tutorial.db
```

Installed Native executable:

```sh
protos --allow-library sqlite3=libsqlite3.so.0 \
  protos/tutorials/12-system-resources/07-sqlite-durable-transactions.protos \
  /tmp/protos-sqlite-tutorial.db
```

These lessons need the applicable FFM provider and a SQLite library authorized by the host.
They finish silently on successful assertions.
See the [SQLite guide](../../docs/guide/library/sqlite.md).

After the HTTP progression, the next advanced workflow reaches real hosts and
is not a tutorial: the manual cookbook examples
[`http-url-client.protos`](../examples/io/http-url-client.protos) (one HTTPS
request through `std:http/url_client`),
[`hostname-resolution.protos`](../examples/io/hostname-resolution.protos) and
[`tls-client-over-tcp.protos`](../examples/io/tls-client-over-tcp.protos) need
the independent `network` and `resolver` grants, which the standard CLI
provides on request, for example
`bin/protos --allow-network --allow-resolver protos/examples/io/hostname-resolution.protos`.
They contact real Internet hosts, so they depend on the host's connectivity
and name service. Read the
[networking guide](../../docs/guide/library/networking.md) and the
[TLS client guide](../../docs/guide/library/tls.md) first.

The terminal and UI progression in
[`19-terminal-and-ui/`](19-terminal-and-ui/README.md) starts with the
authority-free widget lesson `01-semantic-widgets.protos`, which the
print-based regression runs. Lessons `02`–`05` draw on the controlling
terminal: they need an interactive terminal and the host-authorized system
libraries, and are run manually as described in the chapter README.

The linear-algebra progression is entirely standalone-CLI:
`01-vector-operations.protos`, `02-matrix-operations.protos` and
`03-complex-and-shapes.protos` use `std:math/linear_algebra` and need no host
capability. The [linear-algebra guide](../../docs/guide/library/linear-algebra.md)
is the reference.
