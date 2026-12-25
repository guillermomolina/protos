# Protos examples

This directory is a task-oriented cookbook: **how do I do X in Protos?** It is inspired by the task-oriented organization of Rosetta Code rather than by a linear tutorial.

All Protos source files use the canonical `.protos` extension. Examples are non-normative; `spec/` remains authoritative.

[`ROSETTA_CODE.md`](ROSETTA_CODE.md) maps exact external Rosetta Code tasks to their canonical sources in this tree, tracks their correctness status, and records any possible future Rosetta Code publication.

Print-dependent cookbook programs are maintained as executable standalone-CLI sources. The CLI regression suite discovers every `.protos` file in this tree containing `print(` and executes it unchanged, including concurrent examples whose `Future.value()` suspension must run inside the Process RootActor task.
The examples `modules/public-module-pricing/` and `modules/package-invoice/`
are package projects, not standalone `.protos` files. Their `module.protos`
entries use `protos run Main` and are verified separately; do not treat their
`module.protos` paths as standalone CLI entries.

`closures/non-local-return.protos` compares contextual `return value` with
`^value` when returning early from an enclosing function inside an Array
callback, records the number of visited elements, and shows `(return)(x)` for
an ordinary function binding named `return`. It teaches that control-flow
requirement; ordinary index searches may use `std:collections/array.findIndex`
instead.

| Task | Example |
| --- | --- |
| Sample wall time and construct an Instant (`--allow-clock`) | `clock/current-time.protos` |
| Wait on a monotonic timer and observe work against an absolute deadline (`--allow-timing`) | `timing/deadline.protos` |
| Hash and verify a password with explicit Argon2id entropy | `crypto/password-argon2id.protos` (requires `--allow-entropy`) |
| Print a value | `hello-world.protos` |
| Query the SQLite version with public `std:ffi` (`--foreign-provider-path`, see `ffi/README.md` and the [public guide](../../docs/guide/library/ffi.md)) | `ffi/sqlite-version-public.protos` |
| Check whether a SQL statement is complete with public `std:ffi` (`--foreign-provider-path`) | `ffi/sqlite-complete-public.protos` |
| Run a parameterized numeric SQLite query with public `std:ffi` (`--foreign-provider-path`) | `ffi/sqlite-numeric-query-public.protos` |
| Query and filter numeric SQLite records with prepared parameters (`std:sqlite`, `--foreign-provider-path`, see the [SQLite guide](../../docs/guide/library/sqlite.md)) | `ffi/sqlite-prepared-numeric.protos` |
| Create and reopen a persistent SQLite database (`std:sqlite`) | `ffi/sqlite-durable.protos` |
| Configure persistent database-wide WAL and `synchronous=FULL` on the writer connection (`std:sqlite`) | `ffi/sqlite-wal.protos` |
| Read independent SQLite TEXT/BLOB results safely (`std:sqlite`, `--foreign-provider-path`) | `ffi/sqlite-copied-values.protos` |
| Check the I144 backend's ability to call C: the SQLite version (`--foreign-provider-path`, low-level provider example) | `ffi/sqlite-version.protos` |
| Query SQLite through the low-level I144 backend example (`--foreign-provider-path`) | `ffi/sqlite-memory-query.protos` |
| Print the exact Rosetta Code Hello world/Text message | `basics/rosetta-hello-world-text.protos` |
| Create and modify slots | `basics/slots.protos` |
| Create an object | `objects/object-literal.protos` |
| Delegate behavior | `objects/delegation.protos` |
| Override delegated behavior | `objects/overriding.protos` |
| Use `this` | `objects/this.protos` |
| Create a closure | `closures/basic.protos` |
| Capture local state | `closures/captured-state.protos` |
| Pass behavior as a value | `closures/higher-order.protos` |
| Work with closure call arguments | `closures/rest-arguments.protos` |
| Triage incident records with named arguments and constructor defaults | `closures/named-arguments.protos` |
| Share captured mutable state across closures | `closures/shared-captured-state.protos` |
| Return early from an enclosing function inside an Array callback | `closures/non-local-return.protos` |
| Inherit callable behavior through delegation | `objects/inherited-callability.protos` |
| Express conditional control flow | `control-flow/conditional.protos` |
| Dispatch a status code using contextual match | [control-flow/status-dispatch.protos](control-flow/status-dispatch.protos) |
| Process structured messages using captures | [control-flow/structural-dispatch.protos](control-flow/structural-dispatch.protos) |
| Reuse case tables and existing callable actions | [control-flow/custom-case-selection.protos](control-flow/custom-case-selection.protos) |
| Compute Fibonacci with recursive and iterative variants | `algorithms/fibonacci-recursive.protos` |
| Compute factorial recursively | `algorithms/factorial-recursive.protos` |
| Run FizzBuzz over 1 through 100 | `algorithms/fizzbuzz.protos` |
| Compute the greatest common divisor | `algorithms/greatest-common-divisor.protos` |
| Simulate the 100 doors problem | `algorithms/100-doors.protos` |
| Search a sorted integer Array with binary search | `algorithms/binary-search.protos` |
| Sort an Array with bubble sort | `algorithms/bubble-sort.protos` |
| Summarize threshold alerts and reconcile forward/reverse stride samples | `algorithms/stride-sampling-summary.protos` |
| Store, compose and invert first-class functions | `closures/first-class-functions.protos` |
| Capture independent values in a collection of Closures | `closures/value-capture.protos` |
| Delegate optional behavior to a helper object | `objects/rosetta-delegates.protos` |
| Work with exact Fractions, Float mixing, Complex numbers and square roots | `numbers/exact-and-complex.protos` |
| Set, clear, test and toggle Integer flags with an explicit 32-bit mask | `numbers/bit-flags-and-masks.protos` |
| Apply and verify a linear transformation with Vectors and Matrices (`std:math/linear_algebra`) | `numbers/vector-matrix.protos` |
| Parse Markdown into a mutable semantic tree | `markdown/semantic-tree.protos` |
| Build and serialize a monthly report with exact decimal amounts (`std:json/json`) | [data/json-report.protos](data/json-report.protos) |
| Parse, adjust and re-encode application settings (`std:toml/toml`) | [data/toml-settings.protos](data/toml-settings.protos) |
| Summarize embedded CSV rows and encode a new table (`std:csv/csv`) | [data/csv-summary.protos](data/csv-summary.protos) |
| Resolve a document's relative links against its base URI (`std:uri`) | [data/uri-links.protos](data/uri-links.protos) |
| Build an escaped HTML article preview from Markdown (not a full renderer; `std:markdown`, `std:html`, `std:uri`) | [markdown/article-preview.protos](markdown/article-preview.protos) |
| Build a reusable page with Open Graph and Twitter Card metadata (`std:html`) | [html/social-card.protos](html/social-card.protos) |
| Translate stable message identifiers with two explicit translators, ordered fallback and plurals (`std:i18n/*`, [guide](../../docs/guide/library/i18n/README.md)) | [i18n/localized-messages.protos](i18n/localized-messages.protos) |
| Compare cardinal plural categories across es, pt-BR, pt-PT, pt-AO, ru, ar and ja (`std:i18n/plural`, [guide](../../docs/guide/library/i18n/README.md)) | [i18n/locale-plurals.protos](i18n/locale-plurals.protos) |
| Render highlighted source code as classed HTML spans (`std:source/highlight`, `std:html`) | [source/highlighted-html.protos](source/highlighted-html.protos) |
| Outline the written top-level structure of a source without executing it (`std:source/parser`) | [source/source-summary.protos](source/source-summary.protos) |
| Bootstrap a worker Actor from a resolved SOURCE reference | [modules/resolved-actor/main.protos](modules/resolved-actor/main.protos) |
| Abort a loopback TCP connection and observe retirement (`--allow-network`) | [io/tcp-abort.protos](io/tcp-abort.protos) |
| Render a complete HTML document from structured data with components and spread (`std:html`) | `html/document.protos` |
| Show portable runtime metadata (`std:runtime`) | `runtime-introspection/info.protos` |
| Inspect the runtime (`std:inspect`, requires `--inspect`) | `runtime-introspection/inspect.protos` |
| Summarize incident severities and distinct responsible teams with Array operations | `collections/array-incident-summary.protos` |
| Pair ordered stock counts, split by threshold and deduplicate item names | `collections/array-pairing-and-deduplication.protos` |
| Use value-keyed maps | `collections/maps.protos` |
| Use identity-keyed maps | `collections/identity-map.protos` |
| Use structurally equal values as Map vs IdentityMap keys | `collections/path-keys.protos` |
| Build and compare portable paths | `paths/portable-paths.protos` |
| Parse, inspect, join and format portable paths and reject `..` entries without any grant (`std:io/paths`) | `paths/library-paths.protos` |
| Run work asynchronously and compose Futures | `concurrency/future-chain.protos` |
| Observe the current Actor identity | `concurrency/actor-current.protos` |
| Spawn an Actor and request a reply | `concurrency/actor-request-reply.protos` |
| Observe same-sender FIFO with send then request | `concurrency/actor-send-fifo.protos` |
| Route a request through an ActorGroup | `concurrency/actor-group-request.protos` |
| Serve messages from the RootActor through a single-member GroupRef (RootActor service entry) | `actors/root-message-service.protos` |
| Generate secure 16/32-byte secrets without printing secret material (`--allow-entropy`) | `entropy/secure-bytes.protos` |
| Demonstrate complete HMAC-SHA256 authentication of explicit Bytes with a public RFC 4231 test key | `crypto/hmac-sha256.protos` |
| Broker secure Bytes through a RootActor service and ActorRef (`--allow-entropy --service=service`) | `entropy/actor-broker.protos` |
| Execute work in an isolated parallel domain | `concurrency/parallel-execution.protos` |
| Encode, mutate, and decode bytes | `io/encoding-and-bytes.protos` |
| Answer one HTTP request and observe a rejected request (`std:http/server`) | `io/http-minimal-response.protos` |
| Perform an HTTP GET over an application-opened TCP connection (`std:http/client`, requires `network`) | `io/http-get.protos` |
| Host HTTP on loopback with explicit bounds and drain it (`std:http/host`, requires `network`) | `io/http-loopback-hosting.protos` with `io/http-echo-handler.protos` |
| Host HTTP Workers that call a RootActor service (`std:http/host`, RootActor service entry, requires `network`) | `http/root-service-host.protos` with `http/root-service-handler.protos` as `app:root-service-handler` |
| Verify a compact JWT and reject a tampered token without HTTP/network authority | `http/jwt-token-verification.protos` |
| Dispatch requests by method and path with captured parameters (`std:http/router`) | `io/http-router.protos` |
| Make one HTTPS request to a URL (`std:http/url_client`, requires `network` and `resolver`, manual) | `io/http-url-client.protos` |
| Resolve a hostname without TCP (`--allow-resolver`, manual) | `io/resolver-only.protos` |
| Launch programs directly, read stdout/stderr as Bytes, feed stdin, terminate, wait and end a process group (`--allow-execution`, manual) | `io/external-execution.protos` |
| Run one external command from a frozen description and report its verified exit status (`std:io/commands`, `--allow-execution`, manual) | `io/external-command.protos` |
| Read a secret from the environment or a hidden terminal prompt (`--allow-execution`, manual terminal, Linux with `bash`) | `io/hidden-secret.protos` |
| Stream a multi-stage byte pipeline to the raw Process stdout with separate stderr routes (`std:io/commands`, `--allow-execution`, manual) | `io/byte-pipeline.protos` |
| Resolve a hostname and connect to a chosen address (`std:network/resolvers`, requires `network` and `resolver`, manual) | `io/hostname-resolution.protos` |
| Authenticate TLS over a TCP connection and send one HTTP request (`std:tls/client`, requires `network` and `resolver`, manual) | `io/tls-client-over-tcp.protos` |
| Write, append to and list application data under an explicit directory grant (requires `--allow-filesystem`) | `filesystem/cli-confined-data.protos` |
| Create directories, write and copy exclusively, glob, create temporary resources and set descriptor timestamps (`std:io/files`, requires `--allow-filesystem` and `--allow-entropy`; timestamps need `--filesystem-mode=reinforced`) | `filesystem/library-files.protos` |
| Copy a file named by any host path into another directory (`hostPaths`, no option needed) | `filesystem/host-paths.protos` |
| Import a neighboring SOURCE context and pass output behavior explicitly | `modules/direct-file-import/main.protos` |
| Publish a pricing MODULE with an encapsulated discount helper | `modules/public-module-pricing/` (`protos run Main`) |
| Test a package project with registered test groups, captured output and per-source progress (Test Tool, package project) | [`modules/public-module-pricing/`](modules/public-module-pricing/README.md#testing-the-package) (`protos test --project .`) |
| Read test data from a read-only fixture directory in a test Case (`--fixtures`, package project) | [`modules/public-module-pricing/tests/FixtureTest.protos`](modules/public-module-pricing/tests/FixtureTest.protos) |
| Give a test Case explicit Network or Resolver authority (`--allow-network`, `--allow-resolver`, package project) | [`tests/NetworkTest.protos`](modules/public-module-pricing/tests/NetworkTest.protos), [`tests/ResolverTest.protos`](modules/public-module-pricing/tests/ResolverTest.protos) |
| Draw text, colors and keyboard input on an interactive terminal Screen (`std:terminal/screen`, manual terminal) | [`terminal/screen.protos`](terminal/screen.protos) |
| Place Unicode text by measured display width and apply styles (`textWidth()`, manual terminal) | [`terminal/screen.protos`](terminal/screen.protos) |
| Read elementary mouse presses, releases and scrolling (`mouse: "buttons"`, manual terminal) | [`terminal/mouse-events.protos`](terminal/mouse-events.protos) |
| Read button-motion drags, F1–F12 and BackTab (`mouse: "drag"`, `keys: "desktop"`, manual terminal) | [`terminal/desktop-input.protos`](terminal/desktop-input.protos) |
| Read, publish and serve CLIPBOARD text on a Wayland seat (`std:clipboard`, manual compositor) | [`clipboard/clipboard.protos`](clipboard/clipboard.protos) |
| Copy and paste from a terminal Screen with one loop serving the Clipboard (`std:clipboard` with `std:terminal/screen`, manual terminal and compositor) | [`clipboard/terminal-clipboard.protos`](clipboard/terminal-clipboard.protos) |
| Ask a yes/no question in an owned modal dialog (`std:ui/terminal`, manual terminal) | [`ui/confirmation.protos`](ui/confirmation.protos) |
| Derive a configuration endpoint and watch it with an explicit invalidation subscription (`std:observable`, no grant) | [`observable/configuration.protos`](observable/configuration.protos) |
| Report progress counts through a Computed value with a bounded subscription lifetime (`std:observable`, no grant) | [`observable/progress.protos`](observable/progress.protos) |
| Keep an inventory stock value coherent by replacing a composite record (`std:observable`, no grant) | [`observable/inventory.protos`](observable/inventory.protos) |
| Edit and validate server settings in a modal form (`std:ui`, manual terminal) | [`ui/server-configuration.protos`](ui/server-configuration.protos) |
| Present a dialog on a Screen the application owns (`showOn`, manual terminal) | [`ui/borrowed-screen.protos`](ui/borrowed-screen.protos) |
| Compose non-modal Panel, ProgressBar and controls on a borrowed region (`presentationOn`, manual terminal) | [`ui/regional-presentation.protos`](ui/regional-presentation.protos) |
| Select finite options, preview a combo, edit Unicode and use a separator (manual terminal) | [`ui/selection-form.protos`](ui/selection-form.protos) |
| Browse an explicitly granted directory and report exact Path intent (manual terminal, Filesystem grant, no file open/write) | [`ui/file-chooser.protos`](ui/file-chooser.protos) |
| Edit with the managed terminal cursor, INS/OVR, Shift selection and undo/redo (`editorOn(caret:, editing:)`, manual terminal) | [`ui/managed-editor.protos`](ui/managed-editor.protos) |
| Edit a rich TextBox with a caller-supplied entry history and optional explicit clipboard paste (manual terminal, optional compositor) | [`ui/editable-textbox.protos`](ui/editable-textbox.protos) |
| Activate ListBox rows by explicit double-click with application-sampled monotonic time (`doubleClickMs`, manual terminal, Timing grant) | [`ui/timed-listbox.protos`](ui/timed-listbox.protos) |
| Compose a real invoice across root and dependency MODULE exports | `modules/package-invoice/` (`protos run Main`) |

The three matching examples above run through the normal CLI without imports
or additional capabilities. They teach status selection, structural message
captures, and deliberate use of the explicit selection protocol. See the
[Programming Guide matching chapter](../../docs/guide/12-matching-expressions.md).

The [`direct-file-import`](modules/direct-file-import/main.protos) example uses
`bin/protos protos/examples/modules/direct-file-import/main.protos` from the
product root. Its imported helper is a SOURCE: every top-level binding is
visible. The entry passes its CLI-local `print` callable to `Helper.greet`;
the helper has no implicit `print` binding. Expected output is `Hello`,
`Hello from a local module`, and `Main, Protos!`, on separate lines. See
[the output-injection explanation](../../docs/guide/06-modules-and-imports.md#passing-cli-output-to-an-imported-source).
By contrast, the [pricing package](modules/public-module-pricing/package.toml)
exports a distinct public MODULE object, and the
[invoice workspace](modules/package-invoice/package.toml) uses a declared
`dep:rates/Rates` module export. Both package projects ship matching
`protos.lock` files. From each respective project directory invoke
`<absolute-path-to-repo>/bin/protos package manifest`, then
`<absolute-path-to-repo>/bin/protos run Main`. The runnable negative entries
`CheckPrivate`, `CheckDepPrivate`, `CheckDepSource`, and `CheckMissingInitializer`
are documented in the invoice package's [project README](modules/package-invoice/README.md).
The public CLI cannot regenerate those lockfiles or install packages.


Run the metadata example normally from the product repository root:
`bin/protos protos/examples/runtime-introspection/info.protos`. The
inspection example requires explicit authority:
`bin/protos --inspect protos/examples/runtime-introspection/inspect.protos`.
The inspection command produces implementation-specific diagnostic text;
do not treat its contents as a stable output format.

`numbers/bit-flags-and-masks.protos` runs with the standalone CLI
(`bin/protos protos/examples/numbers/bit-flags-and-masks.protos`); it needs no
imports and no host authority, and prints six true Boolean checks.

The sensor-sampling example
[`algorithms/stride-sampling-summary.protos`](algorithms/stride-sampling-summary.protos)
also runs with the standalone CLI and needs no imports or host authorization.
It exercises generic `for` traversal, positive stepping and descending negative
stepping, and prints exactly three lines: `2`, `55` and `true`. It is paired
with the
[`04-control-flow/04-contextual-for.protos`](../tutorials/04-control-flow/04-contextual-for.protos)
tutorial.

A program run with `bin/protos <file>` and no permission option receives the
common capabilities, including `network`; the `--allow-...` commands below grant
only what each example needs. Services never receive that default. See
[Permissions of a local program](../../docs/guide/tools/cli.md#permissions-of-a-local-program).
The existing `io/` examples marked
"requires `network`" have no `print(...)` call and are not run by the ordinary
print-example sweep; they are also exercised by
`ProtosHttpLearningMaterialIntegrationTest` with a Java Polyglot socket grant.
The RootActor message service in `actors/root-message-service.protos` can now
be launched as `protos --service=service protos/examples/actors/root-message-service.protos`.
The HTTP `root-service-host.protos` example still uses the separate Java host
application catalog to provide `app:root-service-handler`. Ordinary file entry
without `--service` still only evaluates its top level.
See the [HTTP guide](../../docs/guide/library/http.md).

The `ffi/` examples are not runnable with a plain `bin/protos <file>`:
they require the separately built FFM provider JAR, passed with
`--foreign-provider-path`, the portable JVM distribution on Linux x86-64,
JDK 25 and a shared SQLite library.
They signal success with exit status 0 and no output and contain no `print`
call. The public
C declaration examples use `std:ffi`; application examples use `std:sqlite`
for prepared queries, typed data and persistent transactions. The two original
examples remain private low-level I144 backend material. SQLite also requires
explicit `--allow-library sqlite3=libsqlite3.so.0` authorization. See [`ffi/README.md`](ffi/README.md) and the
[public `std:ffi` guide](../../docs/guide/library/ffi.md).

D243-C / I157 adds two explicit secure-entropy examples. Direct entry:
`bin/protos --allow-entropy protos/examples/entropy/secure-bytes.protos`
returns the ordinary Array of requested lengths without exposing secret bytes.
To run the RootActor broker, use
`bin/protos --allow-entropy --service=service protos/examples/entropy/actor-broker.protos`.
The latter prints only `entropy-broker ok` from a client Actor that receives a
`GroupRef`, not the grant. An imported module or an HTTP Worker never obtains
`entropy` by importing code, by possessing `process`, or by having `network`.
`std:http/Host.owningWithFactory` Worker initialization must carry only a broker
communication reference; the generated Bytes are returned by ordinary Actor
request/reply value transfer. See the
[authority guide](../../docs/guide/11-process-io-filesystems-and-authority.md#secure-entropy-is-an-explicit-rootactor-capability-d243-c).
Without a permission option `filesystem` covers the directory where you invoked
`bin/protos`. `--allow-filesystem=<directory>` selects another one: it must
already exist, and access is recursive but confined to it.
`filesystem/cli-confined-data.protos` needs a grant over
a directory that already contains a `notes` subdirectory:

```sh
mkdir -p ./app-data/notes
bin/protos --allow-filesystem=./app-data protos/examples/filesystem/cli-confined-data.protos
```

That grant uses the default portable provider, which relies on the host
keeping `./app-data` under its control and prints a one-line migration notice
on stderr. Add `--filesystem-mode=portable` to silence it, or
`--filesystem-mode=reinforced` to require the kernel-confined Linux provider;
that mode fails at startup on other hosts and never falls back. See the
[CLI guide](../../docs/guide/tools/cli.md#filesystem-authority-d248-b--d280-p2--i155--i156--i194).

It writes through `std:io/process_streams` rather than `print(...)`, so the
ordinary print-example sweep does not run it.

`io/external-command.protos` and `io/byte-pipeline.protos` demonstrate
`std:io/commands` and need the execution grant and host programs:

```sh
bin/protos --allow-execution protos/examples/io/external-command.protos
bin/protos --allow-execution protos/examples/io/byte-pipeline.protos
```

They report through `std:io/process_streams` rather than `print(...)`, so the
ordinary print-example sweep does not run them. Importing `std:io/commands`
grants nothing; each run uses only the `execution` grant passed to it.

Execution modes at a glance:

- **Standalone CLI** (`bin/protos <file>`): `io/http-router.protos`,
  `numbers/vector-matrix.protos`, and the in-memory byte-duplex HTTP example
  `io/http-minimal-response.protos`.
- **Explicit host authority required**: `io/hostname-resolution.protos`,
  `io/tls-client-over-tcp.protos` and `io/http-url-client.protos` (`network`
  and `resolver`), and the TCP Host/Client examples above (`network`).

Run the DNS examples explicitly:

```sh
bin/protos --allow-resolver protos/examples/io/resolver-only.protos
bin/protos --allow-network --allow-resolver protos/examples/io/hostname-resolution.protos
bin/protos --allow-network --allow-resolver protos/examples/io/http-url-client.protos
bin/protos --allow-network --allow-resolver protos/examples/io/tls-client-over-tcp.protos
```

The four DNS examples marked "manual" use real host name services; three also
connect to an external host. They are not
CI tests and no automated test runs them unchanged. Verified behavior of the
same facilities lives in controlled-fixture Java integration tests:
`ProtosResolverAuthorityTest`, `ProtosTlsClientIntegrationTest` and
`ProtosHttpUrlClientIntegrationTest`. See the
[networking guide](../../docs/guide/library/networking.md) and the
[TLS client guide](../../docs/guide/library/tls.md).

### Explicit current wall time

`bin/protos --allow-clock protos/examples/clock/current-time.protos` samples an
exact Integer and constructs a normal Instant. The example has
no `print(...)` and is not automatically executed by the ordinary
print-example sweep. It provides wall time, not monotonic timing or HTTP deadlines.

## Running the newer examples

Run from the product root with `bin/protos <file>` unless noted. The
authority-free examples print deterministic results; expected lines are
written as comments next to their `print` calls, and the standalone-CLI
learning-material regression executes them. `html/social-card.protos`,
`markdown/article-preview.protos` and the `source/` examples need a build of
current `main` (newer than the 0.4.252 distribution).

- `modules/resolved-actor/main.protos` runs with `bin/protos`; its
  `worker.protos` is a bootstrap SOURCE, not an entry.
- `io/tcp-abort.protos` needs the Network grant and reports through an explicit
  Process writer instead of `print`, so the print-based regression does not
  launch it:

  ```sh
  bin/protos --allow-network protos/examples/io/tcp-abort.protos
  ```

  It prints three confirmation lines and a final "peer and listener closed",
  exiting with status 0.
- The `terminal/` and `ui/` examples are interactive and run manually in a
  real terminal (not with redirected output). They need the RootActor's
  controlling terminal and the host-authorized system libraries; they contain
  no `print` call, so the print-based regression does not launch them:

  ```sh
  bin/protos --allow-library ncursesw=libncursesw.so.6 \
             --allow-library libc=libc.so.6 \
             protos/examples/terminal/mouse-events.protos
  ```

  On the portable JVM also pass the FFM provider JAR with
  `--foreign-provider-path`, as described in the
  [terminal and UI tutorials](../tutorials/19-terminal-and-ui/README.md).
  `terminal/mouse-events.protos` explicitly requests mouse reporting; a
  terminal that cannot provide it fails with `ScreenError` kind
  `"unsupported"`. `terminal/desktop-input.protos` explicitly requests
  `mouse: "drag"` and `keys: "desktop"`:

  ```sh
  bin/protos --allow-library ncursesw=libncursesw.so.6 \
             --allow-library libc=libc.so.6 \
             protos/examples/terminal/desktop-input.protos
  ```

  When drag reporting is refused it reports the `ScreenError` on standard
  error and stops; the library never substitutes `"buttons"` or `"none"`, so
  request one of them yourself if dragging is optional for your program.
  The Screen/input examples exit with Escape and restore the terminal.
  The desktop example below opens its menu with Escape and exits with File/Quit.
- The `clipboard/` examples run manually against a Wayland compositor that
  exposes `ext_data_control_manager_v1`; the compositor socket and the seat
  are explicit arguments, and only the `libc` grant is needed
  (`terminal-clipboard.protos` also needs a terminal and the `ncursesw`
  grant). They report through an explicit Process writer or the Screen, so
  the print-based regression does not launch them:

  ```sh
  bin/protos --allow-library libc=libc.so.6 \
             protos/examples/clipboard/clipboard.protos \
             "$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" seat0
  ```

  On the portable JVM also pass the FFM provider JAR with
  `--foreign-provider-path`. Closing a Clipboard stops it from serving its
  published text; a clipboard manager may already have kept a copy, so
  neither disappearance nor persistence is guaranteed, and another
  application's selection is never cleared. See the
  [clipboard guide](../../docs/guide/library/clipboard/README.md).
- `modules/public-module-pricing/tests/` holds Test Tool sources of a package
  project, not standalone programs. Run them from `modules/public-module-pricing/` with
  `protos test --project .` as described in its
  [README](modules/public-module-pricing/README.md#testing-the-package).


## Reusable desktop and ordinary scroll ranges

[terminal/desktop.protos](terminal/desktop.protos) demonstrates independent Editor
models, menus, both tab orientations, windows, tiling/cascade, maximize/restore,
move/resize, scrollbars, keyboard viewport focus, overlays and explicit close
requests. Menu callbacks record requests; the application processes them after
`desktop.handle` releases the shared guard. Escape opens the menu; File/Quit
exits, while closing the last window leaves File/New available. With vertical
tabs, drag the sidebar divider with the left button or choose View/Resize
sidebar, then use Left/Right to resize, Home/End to reach the limits, Enter to
confirm and Escape to cancel; Help/About presents a titled overlay with a
separator and an inset right-aligned OK button. The desktop redraws after
input instead of recomposing an unchanged image on idle polls.

[ui/log-viewer.protos](ui/log-viewer.protos) uses a generic ScrollBar with ordinary
bounded log data and labels, without Editor or EditorView. Its page follows
the available desktop height, preserving the same ScrollBar range on resize
and clamping its offset. Arrow/page/Home/End on the focused range and
wheel/thumb drag on the track change its offset; File/First and File/Last are
application requests. The application redraws after input instead of idle
polls. Both examples own one explicit clear/draw/present/poll loop and observe
Screen.close in ensure. Both examples prepare `Terminal.colorPairs()` when
opening the Screen and opt in to `extendedColors: true` on `desktopOn`.
Their layout, keyboard/pointer controls and custody do not depend on colors;
the Screen handles rendition limits. The basic modern desktop remains the
default for applications that omit the option. Run with the ncursesw/libc grants documented above;
portable JVM also requires its FFM provider. Add `--keyboard-only` after either
program path to select none/basic explicitly. Default drag/desktop admission
fails if unsupported, never automatically downgrades. They have no file/editing
publication policy or dependency on protos-tools. See the [UI guide](../../docs/guide/library/ui.md).

## Finite choices and explicit file intents

[ui/selection-form.protos](ui/selection-form.protos) demonstrates ListBox
selection versus activation, ComboBox preview/cancel, RadioGroup, Separator
and reversible Unicode TextBox data using an owned modal. It accepts `--plain`
after the path; otherwise it selects modern extended colors.

[ui/file-chooser.protos](ui/file-chooser.protos) demonstrates the compound
FileChooser with an explicit `--allow-filesystem=<directory>` grant in
addition to the terminal library grants. It lists outside the shared guard,
validates snapshot identity before effects, navigates directories, and prints
the accepted portable Path intent after terminal close. It never opens or
changes a file. Pass `--plain` or `--keyboard-only` after its path for explicit
appearance or input selection. The example redraws after events rather than
on idle polls. Modern uses a compact Up arrow, separate Name value surface
and inset footer buttons within one continuous dialog surface. See lessons 12 and 13 in
[terminal and UI](../tutorials/19-terminal-and-ui/README.md).
It also accepts `--location <absolute directory>`: a caller-asserted
presentation location shown verbatim, never resolved by the chooser. Its Name
is a rich TextBox and the desktop publishes the managed bar caret.
`ui/selection-form.protos --rich` switches its Name to a rich TextBox with a
history popup and the managed caret.

## Managed caret, rich editing and explicit activation

[ui/managed-editor.protos](ui/managed-editor.protos) acquires the Screen with
`cursor: "managed"` and `editingKeys: true` and passes `view.caret()` to its
single `present(cursor:)`; Insert toggles INS/OVR (bar versus block).
[ui/editable-textbox.protos](ui/editable-textbox.protos) shows a rich TextBox
with a caller-supplied committed-entry history in `showModal(caret: "bar")` and
an optional explicit `--paste <socket> <seat>` composition with
`std:clipboard`. [ui/timed-listbox.protos](ui/timed-listbox.protos) enables
`desktopOn(doubleClickMs: 400)` and passes `timing.monotonicNanoseconds()` to
`handle(event, observedAt:)`; it needs `--allow-timing`. Cursor shapes and
native keys depend on the terminal; see the
[terminal guide](../../docs/guide/library/terminal.md#managed-cursor).
