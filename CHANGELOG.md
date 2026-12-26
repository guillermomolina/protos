# Protos Implementation Changelog

Current implementation-series changes are kept in this file.

Changes record their entries as independent fragments in
[`changelog/pending/`](changelog/pending/README.md). Since GITHUB034, every
integrated Pull Request is finalized immediately before integration: the
root Maven PATCH version is incremented once and the Pull Request's fragments
are consolidated into exactly one new section of this file named after that
version. Versions opened under the earlier release-cycle policy may have no
section of their own.

Historical implementation changelogs:

- [0.3.x](changelog/CHANGELOG-0.3.md)
- [0.2.x](changelog/CHANGELOG-0.2.md)
- [0.1.x](changelog/CHANGELOG-0.1.md)

## 0.4.392

- `PERF092`: `slice`, `take` and `drop` of `std:collections/array` no longer copy
  the whole source Array to read a part of it. Their cost now depends on the size
  of the result, and the cost of `zip` on the shorter Array. Arrays made by a
  descendant of `Array`, and Arrays with their own `at`, `size` or `parent` slot,
  are still copied in full. Results are still fresh, open and shallow.

## 0.4.391

- PERF091: Add an opt-in Regex benchmark, `protos/benchmarks/regex/Run.protos`,
  that separates subject decoding, impossible start positions, active threads
  and match construction.
- PERF091: Speed up `std:regex/regex` searches: skip positions whose scalar
  cannot begin a match, and stop keeping per-position counters and iteration
  identities for `+` and `*` over bodies that always consume input. Threads now
  advance in place, skipping states without effect, and allocate only when they
  branch or consume a scalar. Matching results are unchanged.

## 0.4.390

- The development and CI image now includes the released Protos 0.4.387 Native
  executable as `/usr/local/bin/protos`, installed by the official installer at
  a pinned version. It is meant for repository automation; `bin/protos` still
  runs the checkout. Python stays in the image.
- Added `tools/unicode/generate_grapheme_unicode17_data.protos`, a Protos port of
  the generator of the grapheme and width tables. The Python generator remains
  the reference.

## 0.4.389

- `GITHUB039`: a Pull Request can now open the next implementation minor
  series. It adds `changelog/pending/NEXT_SERIES` with the first version of the
  series, and its finalization sets that version, archives the closed series in
  `changelog/CHANGELOG-X.Y.md` and starts `CHANGELOG.md` again. Only the owner
  approves a series, in `tools/merge_metadata/approved_series.txt` on `main`;
  0.5.0 is approved. Other Pull Requests still increment PATCH.

## 0.4.388

- `print` now works in a source file started with `--service=<binding>`: in its
  top level, in the service binding and in the behavior that the service returns.
  Before, a service that called it failed with exit status 1. Imported sources,
  MODULE initializers and other Actors still do not receive `print`.

## 0.4.387

- A standalone program can now choose its exit status with
  `process.setExitCode(code)`, where `code` is an Integer from 0 to 255 (D312-B).
  The program continues and ends with that status when it finishes normally. It
  works for a source file, `-e`, `run` and `debug`, only from the RootActor.
- An uncaught Error still gives 1, an accepted interruption 130 or 143 and an
  internal failure 70. Programs that do not call it keep their exit status.
- The CLI guide now lists statuses 130 and 143 and shows the real `Error:` prefix of an
  uncaught Error.

## 0.4.386

- Simplify the private Array builder of the source, grapheme and terminal UI libraries to one Array that doubles when full.

## 0.4.385

- Added `execution.startGroup(executable, arguments, environment,
  workingDirectory)`, which launches an external program in a process group of
  its own, and `child.endGroup()`, which forces the end of that whole group,
  also after the direct child exited (D313-C). `endGroup()` resolves once no
  member of the group is executing. `start`, `wait()` and `terminate()` do not
  change.
- When a Process ends, the host also attempts to end every group that it
  started.
- `startGroup` needs the native process provider of the Protos host (Linux).
  Elsewhere, and in Contexts embedded in Java, it fails with `IOError` and
  starts nothing.

## 0.4.384

- GITHUB038: The integration queue now updates a Pull Request branch that
  contains merge commits by merging `main` into it instead of rebasing it. It
  does the same when GitHub cannot rebase a branch. Conflicts resolved in a
  merge no longer have to be resolved again by hand each time another Pull
  Request is integrated, and changes made in a merge commit are kept. A Pull
  Request that GitHub can update neither way is reported and skipped, so it
  does not block the others.

## 0.4.383

- BUG072: A Screen acquired with `mouse: "drag"` no longer turns mouse reporting
  off and on again at every `present()`. Some terminals, such as the VS Code
  integrated terminal, forgot the held button and never reported its release,
  so targets activated on release, such as `std:ui/terminal` menu entries, did
  not respond when the program repainted after the press.

## 0.4.382

- GITHUB037: A FULL validation checks again, after its preparation and before
  the other lanes start, that its Pull Request and base are still current. A
  Pull Request opened or updated while another one is being merged therefore
  holds the validation queue for a few minutes instead of a whole run.

## 0.4.381

- BUG068: The CLI guide and the I/O guide now explain that a failed write to
  standard output or standard error signals an `IOError`, and how to handle it.

## 0.4.380

- Remove the unused CPU SIMD diagnostics for `Vector` and `Matrix`: two standalone probes and their Java test classes.
- Keep their unique checks in the permanent linear algebra tests: rectangular Float `matmul`, infinity times zero, and products that underflow to a subnormal value.

## 0.4.379

- Extend the reinforced Linux Filesystem grant tests: FIFOs and Unix sockets are
  refused in every open mode without effects, a name alternating with a FIFO only
  yields the regular file, and a missing FIFO fixture now fails instead of
  passing silently.

## 0.4.378

- **I226 / D314-B:** With `--cooperative-interrupt`, a standalone program (SOURCE, `-e` or `run`) now also runs its `ensure` cleanup when the host sends SIGTERM, and ends with status 143. SIGINT still gives 130. The first accepted signal selects the status, and later signals do not cut cleanup short.
- With this option, a program that does not reach a suspension no longer ends on SIGTERM and needs SIGKILL. Programs that do not use the option behave as before.

## 0.4.377

- Add `std:text`, a Standard Library module written in Protos with `slice`,
  `indexOf`, `startsWith`, `endsWith`, `split`, `splitFirst`, `lines`, `trim` and
  `join`.
- Use it in the Test Tool, the Package Tool and the formatter instead of their
  private text helpers. Lock-file lines, path components and Test Tool manifest
  fields that start with U+FEFF now keep that character.

## 0.4.376

- Lower the separate root of an inline callback literal only when a receiver first selects another behavior, instead of lowering one for every declaration context in advance.

- Reduce the work of lowering source to bytecode by comparing callback declaration contexts by their distinguishing locals first and checking argument forms without streams.

## 0.4.375

- A local program can now use files outside its launch directory. `hostPaths.locate("/etc/hosts").value()` answers an object with a `filesystem` over the containing directory and the `path` of the file in it, ready for `std:io/files`. Absolute and relative host paths work, including `..` and links in the parent; a final link is followed only with `followLink: true`.
- **New default slot:** programs started without permission options receive `hostPaths` as well. A script that declares its own top-level `hostPaths` now fails because the name is taken: rename it or select the permissions explicitly. `--allow-host-paths` selects only this capability; `--restricted` and any other permission option remove it, and services receive it only with the option.

## 0.4.374

- GITHUB037: The integration coordinator now rebases one Pull Request at a time.
  It waits until the CI run of the current candidate ends, with any result,
  before it rebases the next one, and a Pull Request that failed its FULL
  validation goes after the others. Every wait has a limit, and an execution
  every 30 minutes recovers from missed events. A finalized Pull Request whose
  acceptance failed, or one that GitHub does not allow the coordinator to
  update, no longer stops the rest of the queue.

## 0.4.373

- GITHUB037: Only one FULL CI validation now runs at a time; the others wait in
  a queue without replacing each other, and any failure, cancellation or
  timeout lets the next one start. The lightweight acceptance of finalized Pull
  Requests stays outside the queue. A new push cancels the earlier run of the
  same Pull Request, and a candidate whose Pull Request was closed or whose
  head or base moved while it waited fails before any test starts. The FULL
  lanes moved to `.github/workflows/validation.yml`, with a time limit of 30
  minutes or less for each lane defined there.

## 0.4.372

- A program started through a symbolic link now finds its `./` and `../` imports next to the real file, so a link such as `~/bin/myscript -> ~/project/main.protos` works. Importing the real file returns the running entry instance. Diagnostics and the debugger keep showing the link. This applies to `protos <file>`, `debug`, `--service` and the Java sessions.
- **Changed lookup:** a program that relied on files next to the link no longer finds them. If the real directory has a file with the same name, that file is loaded instead.

## 0.4.371

- BUG068: A program whose write to standard output or standard error fails, for
  example because the device is full or the pipe is closed, now gets an
  `IOError`. If the program does not handle it, `protos` ends with status 1.
  Before, the write was reported as successful and the status was 0.

## 0.4.370

- Protos source text can now begin with an interpreter line such as
  `#!/usr/bin/env protos`, so an executable script runs directly on Linux and
  macOS (D309-B). `#!` is a line comment only at the very start of the source;
  anywhere else outside Strings and comments, `#` is still a lexical error.
- `std:source/lexer` returns the line as one `LINE_COMMENT` piece, `protos format`
  keeps it first and unchanged, and it is never read as documentation.

## 0.4.369

- Keep the 64 MiB guest call-stack budget of the CLI, Test Tool and Task threads permanently, so that 10,000-deep recursive Closure calls complete during host JVM warmup. The value does not change; it is no longer documented as temporary.

## 0.4.368

- BUG070: The integration queue no longer stops when GitHub rejects the rebase of
  a Pull Request with `PullRequest::RebaseConflictError`. That Pull Request is
  reported with a warning and skipped, and the next candidate is processed.

- DOC: The agent publication instructions now require every ordinary maintainer
  Pull Request to be created with Auto-merge enabled.

## 0.4.367

- **DOC032.** Document how a local program obtains a secret: an environment variable first, then a hidden terminal prompt through `bash` and `execution.start`, with its limits (D316-A+D). Add the runnable example `protos/examples/io/hidden-secret.protos`.

## 0.4.366

- BUG071: `--allow-execution` now exits with status 1 and a one-line message when
  the native support for launching programs cannot be loaded, instead of
  reporting an internal error with status 70 and a Java stack trace. No program
  code runs, and `protos debug` no longer announces a debugger endpoint first.

## 0.4.365

- BUG069: An interrupted publication validation no longer leaves descendant
  processes running. `scripts/publication_validation.py` now waits for the whole
  process group after SIGTERM, not only for the direct child, and sends SIGKILL
  to any process that remains after the grace period.

## 0.4.364

- Local programs start faster on the JVM: the native support for launching other programs, granted by default, is now loaded by the first `execution.start` instead of at every startup (D320). If it cannot be loaded, that `start` fails with `IOError`. `--allow-execution` still loads it at startup.
- On a system without that support, a program that selects no capability now starts without `execution` and gets a notice on stderr instead of failing to start.

## 0.4.363

- BUG066: `Context.close()` no longer hangs when a Task left behind by an earlier
  host call has pending TCP work. The close now waits until the cleanup of that
  Task, such as closing its listener or connection, has finished.

## 0.4.362

- **Incompatible embedding change:** `Context.eval` no longer waits for Tasks that the evaluated source starts and does not observe. It now follows the same rules as `Value.execute`: the pending work runs only while a later `eval` or `execute` is waiting for a Future, and is cancelled when the Context closes (D311).
- **Migration:** end the source with `value()`, for example on `Future.all(...)`, when the host needs that work to finish. Program files, `-e` and the REPL do not change.
- If an evaluation fails, cleanup of its pending Tasks may run only when the Context closes. If the Process terminates while an evaluation waits, that evaluation does not resume and its own `ensure` cleanup does not run. An `eval` made from inside another host call can no longer wait for a pending Future.
- `Context.close(true)` now stops an evaluation that waits for a Future that never completes.

## 0.4.361

- Keep a `#!` line first in Protos-owned source files, with the APL notice
  immediately after it, and move the `#!` line of `scripts/native-test.sh` and
  `scripts/native-generate-init-args.sh` to the first line, where it takes
  effect.

## 0.4.360

- In a standard Polyglot embedding, `Context.eval` and `Value.execute` are now rejected once
  termination of the RootActor has begun, including after `Actor.current().stop()` while the
  Process still runs. Bindings stay readable while the Process runs, and pending cleanup still
  completes when the Context closes.

## 0.4.359

- BUG065: `Context.close(true)` now stops a `Context.eval` that is waiting for
  Tasks that never finish. The evaluation ends as cancelled and the close
  returns.

## 0.4.358

- BUG064: The formatter now accepts comments at the edges of Closure and Object
  bodies: before the first element, after the last one, on the line of the
  opening brace, and in a body that contains only comments. A comment that
  ends its line keeps the body on several lines. The same positions in Map
  tables still leave the document unformatted.

## 0.4.357

- **Incompatible security default:** a local program started with `protos <file>`, `-e`, the REPL, `run` or `debug` and no permission option now receives `filesystem` over the invocation directory, `network`, `resolver`, `entropy`, `clock`, `timing` and `execution`. Run only code you trust; none of these options is an operating-system sandbox (I219, D307-C).
- Added `--restricted`, which grants none of those capabilities and can be combined with `--allow-...` options. Naming any of those `--allow-...` options, as existing commands do, still grants only what is listed.
- `--service` programs, bundled Tools and Java embeddings receive no default. `--allow-library`, `--foreign-provider-path` and `--inspect` remain explicit.
- **Migration:** add `--restricted` to commands that rely on capabilities being absent. A program that declares a top-level slot named like one of these capabilities, such as `clock:`, must rename it or run with `--restricted`.

- Granting `network` to a program run by the standalone launcher or the Test Tool no longer opens a selector or starts a poller thread until the program first connects or listens (I219).

## 0.4.356

- Calls to different Closures that share the same code now check the language and
  lowering phase of the Closure's execution plan once, when the call site caches
  the target. A cache hit compares only the call target and checks the phase on
  the cached root. On the JVM, in steady state, tokenizing a large source with
  `std:source/lexer` takes about 6 % less time and parsing one with
  `std:source/parser` about 5 % less.

## 0.4.355

- BUG063: `Closure.parallel(...)` now works in embeddings that do not permit
  guest thread creation. The isolated job runs inside the call, which returns an
  already terminal Future (D308-B2). A job that would actually suspend fails
  with an `Error` instead of an internal host exception, and a cancelling
  Context close interrupts a running job.

## 0.4.354

- PERF085: A call site keeps its inline cache entry when the called function
  asks for its exact caller for the first time. Before, the entry died during
  that call, so a caller compiled before its next call was compiled as if the
  call had never run and its code was thrown away on reaching it. No observable
  behavior changes.

## 0.4.353

- Point the remaining concurrency design references in the agent
  instructions, the documentation index and the specification to the archived
  documents in `protos-project-docs`. No normative change.
- Remove the instruction to update the archived concurrency design note from
  `AGENTS.work/DESIGN.md`.

- Point the concurrency design reference in `AGENTS.work/DESIGN.md` to its
  archived location in `protos-project-docs`.

## 0.4.352

- BUG058: Creating a slot no longer leaves a virtual call in compiled code. Roots
  that create slots compile again under the strict compilation audit, which
  treats such calls as errors.
- BUG058: The buffered and text I/O drivers no longer leave a virtual call in
  compiled code when they check, resume or keep a pending wait.

## 0.4.351

- I177: `protos format` and editor formatting now verify the formatted text
  before returning it. The result is parsed again without running it, and must
  keep the meaning, comments and other source details of the original. If it
  does not, the document is left unchanged and a reason is reported. Formatting
  takes roughly twice as long as before.

## 0.4.350

- Specify that a standard Polyglot host entry suspended in `value()` lets other work of its RootActor run, one segment at a time, including the Task that produces the awaited Future, while other host entries are still rejected (D299-C). The runtime already behaved this way.
- Require that progress in the host-entry suspension regression, which previously accepted either outcome, and cover Actor-local state changed during the suspension.
- Document in the Java embedding guide that RootActor state may change while a Closure called through `execute()` waits in `value()`.

## 0.4.349

- PERF085: Keep the operands of a conditional message to a receiver that is not
  a Boolean on the operand stack. Functions with many conditionals use much
  smaller frames.

## 0.4.348

- New tests check that a closed Context and its objects are released while its
  Engine stays open, also when another open Context runs the same code. Language
  behavior does not change.

## 0.4.347

- `Closure.parallel(...)` now works in a standard Polyglot embedding whose host
  permits guest thread creation, where every admitted job previously failed with
  a generic `Error`. Jobs run on bounded carriers owned by the Context and joined
  when it closes. Embeddings that deny guest thread creation and standalone
  execution are unchanged (BUG063).

## 0.4.346

- Function calls keep their local variables alive after returning only when a
  Closure, an object body or `context` can still reach them. Calls whose
  internal activation only passed information to another call no longer pay for
  it. Language behavior does not change.

## 0.4.345

- Specify `Closure.parallel(...)` for hosts that do not permit guest thread
  creation: the isolated computation runs within the call, which returns an
  already terminal Future. Specification only; the runtime does not implement
  it yet and such embeddings still return a failed Future (D308).

## 0.4.344

- PLAT084: Method calls and indexed reads, writes and `size` on Maps and other
  objects with their own internal representation, and other method calls on
  Arrays, now reuse the selected method at each call site. Before, they
  repeated the complete lookup on each call. No semantic change.

## 0.4.343

- PERF085: Look up a name that the running function does not declare in one
  place, whether or not its execution context has been observed. Large
  functions that read such names compile to less code.

## 0.4.342

- I177: The bundled formatter's source-preservation comparison no longer rejects
  equivalent source when only the number of newlines before a contextual `else`
  differs. Whole-document formatting does not use this comparison yet.

## 0.4.341

- PLAT084: Calls with named arguments now place each value once per called
  definition and then run as ordinary direct calls, instead of associating the
  names and creating the activation on every call. Constructions and calls
  that also use a spread still associate on every call. No semantic change.

## 0.4.340

- PERF085: Expand an Array argument with a direct copy, without publishing a
  snapshot of it, and create an object slot with one property access instead of
  two. Large functions that use them compile to less code.

## 0.4.339

- PERF085: Read the invocation owner once when a numeric operation looks up its
  Prelude. A long numeric loop whose exit had not run yet was compiled into code
  that was discarded immediately, up to the point where the loop stayed in the
  interpreter.
- PERF085: Tell the compiler that a published activation is never null. A large
  root that reads names by lexical lookup, such as the JSON parser, could again
  be compiled first into code that was discarded.

## 0.4.338

- PLAT084: Remove the invocation-header constructors and accessors that no
  production path used, and the call-node branches whose two outcomes were
  identical. Tests that enter a call target directly now build their headers
  through the dispatcher's own operations. Caller recovery no longer handles
  resumed continuations, because a suspended Task keeps its callers on its own
  thread's stack. No behavior change.

## 0.4.337

- PERF081: The terminal desktop measures the horizontal extent of long editor
  lines in bounded batches of complete graphemes instead of one Screen call per
  grapheme. Widths stay exact, including tabs and unsupported graphemes. Adds
  the `protos/benchmarks/ui/LongLine.protos` workload.

## 0.4.336

- DIST026: `dist/install.sh --portable` installs the published Portable JVM
  distribution with manifest, checksum, layout and full-inventory verification.
  It uses the exact external GraalVM found through `PROTOS_JAVA`, `JAVA_HOME`
  or `PATH`, and never installs Java. Native remains the default, with no JVM
  fallback. Portable versions are managed as `vX.Y.Z-jvm` beside Native ones;
  `--portable` and `--native` switch explicitly, and an installation without
  either option is refused while Portable JVM is active.

## 0.4.335

- PERF086: A prelude name read inside an object body, as in `{ items: Array }`,
  is read through cached property nodes instead of the general lookup. Lookup
  order and Errors are unchanged.

## 0.4.334

- Numeric and comparison operations answer their value directly on the operand
  stack instead of storing it in a result local, answering a discarded status
  and reloading it. Primitive fast paths no longer look up the executing
  bytecode node or store the bytecode index. Ordering comparisons
  require a canonical Boolean of a redefined operator themselves, without a
  separate instruction. No observable change (PERF084).

## 0.4.333

- Return directly from the running function when `^` or `return` targets its own
  invocation, instead of raising an internal control transfer that the caller
  catches. Returns to an outer invocation and `InvalidReturn` are unchanged.

## 0.4.332

- PERF086: `present` of `std:terminal/screen` hands the native library only the
  cells that changed since the previous publication, instead of the whole image.
  The first publication, one after a resize and `forceRedraw: true` still write
  every cell. The published image and all Errors are unchanged.

## 0.4.331

- PERF086: a modern desktop no longer fills the content surface under an
  EditorView that occupies the whole window or tab content, because the editor
  writes every one of those cells itself. The final image is unchanged.

- PERF086: the desktop of `std:ui/terminal` no longer paints cells that a later
  window or the overlay hides. A window whose interior is completely covered
  does not draw its content, and backgrounds and shadows skip covered cells.
  The final image is unchanged.

## 0.4.330

- PERF085: The compiler now knows that a materialized activation is never null,
  so large Closures with name-based lexical reads no longer compile first into
  code that is discarded immediately. Observable behavior is unchanged.

- PERF085: Reading a data member of an ordinary object no longer compiles the
  Closure binding path at sites that have never read a Closure. Observable
  behavior is unchanged.

## 0.4.329

- LIB036: Shift+Up, Shift+Down, Shift+PageUp and Shift+PageDown extend the selection of rich editors. `Screen.openControlling(editingKeys: true)` reports them as `shiftUp`, `shiftDown`, `shiftPageUp` and `shiftPageDown`.
- LIB036: `Screen.openControlling(controlKeys: true)` reports Ctrl+letter as `ctrlA` through `ctrlZ`, except Ctrl+C, Ctrl+H, Ctrl+I, Ctrl+J and Ctrl+M. While that Screen is open, Ctrl+Z does not suspend the program and Ctrl+S and Ctrl+Q do not control output flow; closing it restores the terminal mode. The default is unchanged.
- LIB036: `MenuItem(key:)` admits the same Ctrl+letter names as menu accelerators, shown as `Ctrl+Z`.
- LIB036: Modern titled desktop overlays, including FileChooser, leave one blank row below the title and one blank column before the right border when space allows. Their minimum size is unchanged.

## 0.4.328

- PERF086: `std:terminal/screen` measures each distinct one-scalar grapheme
  once per Screen and reuses its record in later `put` and `textWidth` calls,
  instead of repeating the Unicode property lookups for every written cell.
  Widths, refusals, Errors and locale handling are unchanged.

## 0.4.327

- PERF086: a module name read directly inside an object body, as in `{ kind: NAME }`, reads the member of the object under construction while it is present, and otherwise the module binding, both through cached property nodes. Only when both are absent does it take the general lookup by name. This extends the PLAT088 member-or-enclosing read to module bindings.

## 0.4.326

- PERF086: reading a prelude name such as `Array` or `Math` from a program that runs on a shared Engine, as the CLI does, goes through a cached property node on the prelude scope. It no longer takes a lookup by name outside compiled code on every read. Shadowing by nearer scopes stays live.

## 0.4.325

- Skip closed Issues that are already `Done` during full Project reconciliation, so it finishes within the workflow time limit (`GITHUB036`, #1602).

## 0.4.324

- BUG062: the REPL test for `then()` continuations that run between inputs no longer fails when the REPL writes its result or next prompt between the continuation's two output lines. The specification does not order those writes. Only the test changed.

## 0.4.323

- PLAT084: `std:interop` `invoke` and the indexed reads and writes of foreign values no longer materialize their invocation unless a Closure crosses as a callback, and the FFM provider validates each native call once before entry and once inside it.
- PLAT084: The terminal Screen obtains the native addresses of its reusable cell storage once per presentation and writes only the scalars of each cell and their terminator.

## 0.4.322

- Reading `x` in an object body that also declares it, as in `{ x: x }`, no longer moves the whole enclosing Closure frame to memory when the enclosing binding is statically known. The read selects the member while it is present and otherwise reads that binding directly (PLAT088). Large Closures that build objects this way compile to less code, and two Markdown library Closures that exceeded the compiler's code size limit now compile. Program behavior is unchanged.

## 0.4.321

- Point Project synchronization and the README/ROADMAP links at the `Protos Development` Project of the `protoslang` organization, which replaces the personal `guillermomolina` Project (`GITHUB036`, #1602).

## 0.4.320

- PLAT084: Reduce the compiled preparation of every message send. An activation keeps one dynamic-control owner field, a call header answers its effective Prelude from one position, and a call site reads its caller once for the Prelude, control owner and inherited Task. Return-home selection uses the constant callee root: target-keyed source calls compile one invocation route instead of three, and only builtin roots declared for Integer arithmetic test for a canonical arithmetic body. No language behavior changes.

## 0.4.319

- When a Pull Request's own commit is missing locally, the integration evidence verifier now suggests `git fetch origin refs/pull/<N>/head`. Plain `git fetch origin` cannot obtain that commit once the merged branch is deleted.
- Correct the Standard Library documentation provenance repository named in the distribution guide to `protoslang/protos`.

## 0.4.318

- PERF085: creating a binding in an object body or module now has one specialization per storage state (deferred frame authority, own storage, first slot, general). A site compiles only the states it has observed, and Context materialization and the other general creations run outside compiled code. A 25-slot object literal compiles to 27.6 KB instead of 182 KB.
- PERF085: the binding name of a current-slot creation is a constant operand, so it stays constant in compiled code even when the root frame is materialized. Multiple creation uses its own `CreateCurrentLocalSlots` operation with a constant name array.
- PERF085: reading a binding of an imported module reads the module's current binding storage through a cached property node. An absent binding still takes the general lookup through the delegation chain.
- PERF085: refreshed the generated BCI partial-evaluation guard baseline. All changed sites are proven, and the stale entries came from changed instruction lengths and quickening variants.

## 0.4.317

- BUG061: The automatic integration queue reports and skips a stale Pull Request that GitHub refuses to rebase (`base changed`) instead of failing the whole run and blocking every other queued Pull Request. It skips only after confirming that `main` and the Pull Request are unchanged; any other update failure still fails the run.

## 0.4.316

- At the owner's request, change the APL-1.0 Designated Web Site in `LICENSE.TXT` and the web site named in every Part 5 License Notice from `https://github.com/guillermomolina/protos` to `https://github.com/protoslang/protos`. The license terms, Exhibit A selections and Initial Contributor are unchanged.
- The interoperability `Containerfile` keeps its previous notice URL until its image is next rebuilt, because the image lock pins that file's exact digest.

## 0.4.315

- Give the filesystem bounded-read conformance cases the same 30-second liveness bound as the other complete guest compositions. After close, the guest still verifies up to 131,075 octets in interpreted code, which can exceed 5 seconds on a loaded runner.

## 0.4.314

- Remove two sources of intermittent failures in the concurrent Java test lanes. The test classes that install the process-wide host-entry suspension hook now run isolated, so the hook can no longer capture or block another test's suspending entry. The shared-engine `each` call-site test evaluates one retained `Source` in both Contexts, so a GC can no longer cause a reparse.

## 0.4.313

- Use the `ghcr.io/protoslang` namespace for the CI image lock, CI image publication, CI jobs and Standard Library documentation publication. The image digests are unchanged, and the toolchain verifier now requires the organization namespace.

## 0.4.312

- Record `https://github.com/protoslang/protos` as the source repository of new distributions, artifact sets, interoperability artifacts and Standard Library documentation provenance. Release publication now requires the `protoslang/protos` origin.
- The installer downloads releases from `protoslang/protos`. It accepts either the organization identity or the pre-transfer `guillermomolina/protos` identity recorded by existing releases, and still rejects any other source repository.
- Point maintained benchmark, core library and HTTP client example links to `protoslang`.

## 0.4.311

- Update maintained project navigation, installation-guide links and agent authority references to the transferred `protoslang` GitHub repositories.
- Accept the maintainer's Auto-merge PRs in the integration queue regardless of the author association the App token reports, so a private `protoslang` membership no longer stalls finalization.
- Trust the maintainer's formal issues by login in issue intake, since a private `protoslang` membership is reported as `CONTRIBUTOR`.

## 0.4.310

- Ordinary method invocations running inside a Task no longer materialize and publish the caller activation just to transport the owning Task: the Task already travels as the dynamic-control owner of the call header, and the exact caller is now transported only when the callee demands it, through cold recovery, or by the suspension seal.
- The compact Task accessors of the ordinary-call header now answer a method invocation's owning Task from the dynamic-control owner position, keeping the explicit Task of a function call and the exact-caller fallback unchanged.
- Removed the eager method-caller transport branch of invocation Task preparation, together with its condition profiles, from the direct, builtin and indirect invoke nodes.

- `Object.freeze` now executes as a specialized builtin kernel: an ordinary correct invocation reads its receiver and effective Core directly from the call header, so it materializes neither its own activation nor its caller's. Malformed invocations still signal the standard Error with the same handler selection as every other kernel builtin.

- `Object.slotValue`, `Object.slotNames`, `Object.hasSlot`, `Object.removeSlot`, `IdentityMap.atPut`, `IdentityMap.remove` and `Map.construct` now execute as specialized builtin kernels: an ordinary correct invocation reads its receiver, operands and effective Core directly from the call header, so it materializes neither its own activation nor its caller's. Malformed invocations keep the standard Error signaling and handler selection of every other kernel builtin.
- `Map.construct` was examined individually: its installed native body consumes only the receiver and the observing Core prelude (the canonical Map binding check), so it admits the kernel contract without touching the exported-callback semantics of construction orchestration.
- `Object.slotNames` keeps host-library sorting behind a Truffle boundary so its kernel does not expose Java sorting internals to Native runtime compilation; Unicode scalar-value ordering and fresh snapshot results are preserved.

- A non-local return (`^`) now reads its target home, owning Task, executing Task and Prelude directly from its invocation's own call header, so raising no longer materializes the invocation's activation, publishes it, or registers the exact-caller demand on its root.
- A super-send (`super.selector`) now selects from the invocation's receiver, method home and effective Prelude in the call header, removing its own activation materialization and exact-caller demand; InvalidSuper, SlotNotFound and selection Errors keep their exact occurrences and handler selection.
- Roots whose activation consumers only read header-available data no longer trigger the transitive caller materialization chain; genuine Context observation, lexical storage, declared-callback capture and structured dispatch keep their existing materialization contracts unchanged.

- The invocation materialization and closure-creation walks no longer build `java.util.Optional` wrappers on their hot paths: activation provenance reads (prelude, module key, Task, method home) use the allocation-free runtime accessors throughout compact activation materialization, published invocation headers, closure capture from a published owner, inline-callback carrier construction, member reads, structured callback invocation and ensure-cleanup Task checks, all preserving the exact same values.

## 0.4.309

- Restore Issue intake, Project synchronization and guarded PR integration for `protoslang/protos` after the GitHub organization transfer, preserving the named maintainer and exact-candidate validation requirements.
- Use the organization-owned interoperability CI image at its preserved manifest digest and publish future interoperability images under `protoslang`.

## 0.4.308

- PLAT084 Phase 3: simplify the ordinary send path without changing behavior. The desktop measurement shows no measurable change in compiled size or speed; the profile now attributes the remaining cost elsewhere (see PLAT084 #1366).
  - Builtin and source Closures use separate direct invocation shapes, so neither compiles the other's caller preparation.
  - A bound method goes straight to the cache of its callable's kind instead of a nested call dispatcher.
  - The `Call*Method` operations keep their identity cache and delegate everything else to the shared call dispatcher, which owns the target-keyed and megamorphic tiers; their duplicate target-keyed, megamorphic and bound-method specializations are removed. A native call at a site still leaves the source identity cache installed.
  - Builtin roots decide once, from their declaration, whether they can run a structured body, instead of classifying every invocation.
  - The target-keyed function cache no longer repeats the publication-phase check that its target admission already proves.
  - A builtin root completes the return home it owns; the call site no longer repeats that completion for builtins.
  - `std:interop` `readMember` reads its operands and owning Core from the frame instead of materializing an activation.
  - Call preparation reads the caller's dynamic-control owner with plain reads, without a monitor or a Truffle boundary on every send.

## 0.4.307

- I218 (PLAT087 candidate C, amendments A1/A2): captured bindings now live in a per-activation scope frame instead of `ProtosLexicalCell` cells. A Closure captures only the innermost scope frame of its creator, and the root frame stays virtual. `ProtosLexicalCell` and the cell operations are replaced by `CreateScopeFrame`, `LoadScoped`, `StoreScoped` and their lexical variants.
- I218: each inline callback invocation creates its own scope frame (A1). Parameters and creations of an inline callback that a nested Closure captures are now inlined, and an inline callback that observes `context` exposes those captured bindings through its scope frame.
- I218: removed `invokeSharedTarget` and the `CallSelectedClosureBody` operation. Shared-target calls reuse the cached Closure invocation, and selected-body calls specialize `CallRequest`.
- I218: enabled Bytecode DSL materialized local accesses, which the slow path of redefined standard callbacks will use to read the root frame.
- I218: refreshed the LocalAccessor, Bytecode API and generated BCI partial-evaluation guard baselines. All new sites are proven, or are cut by a boundary in the case of the Bytecode API guard, and the stale entries came from renamed or shifted sites.

- I218 (PLAT087-C): every callback literal of a standard construct (control selectors, `and`/`or`, `each`/`eachStep`, `caseOf` actions and immediately invoked parameterless literals) is lowered as an inline region of its root. Inline regions are not capture boundaries, so only genuine Closures create captured bindings. Parameters the construct does not supply are bound inline (defaults, `null`, rest Array).
- I218: when the receiver of a standard construct selects another behavior, the callback literal becomes a genuine Closure declared over the materialized root frame (`MaterializeDeclaredCallback`), whose root reads and writes the declaring root's locals through `LoadLocalMaterialized`/`StoreLocalMaterialized` and `LoadDeclarationFrame`. Each distinct declaration context gets its own callback root, and such roots are never relowered from their template.
- I218: an object construction inside an inline region that may select region bindings by name, and `context` observed in a region, use the region's inline activation (`PublishInlineCallbackActivation`, `PublishInlineCallbackContext`).
- I218: standard loops over Closure receivers are guarded by per-selector "not overridden" Assumptions held by the language instance; creating a loop-selector slot on a Closure invalidates them and deoptimizes the guarded sites.
- I218: `MaterializeCurrentClosure` is replaced by `CreateClosure`, which reads the creator's facts from the frame header and keeps the lightweight representation for Closures that capture nothing of their creator; the compact-capture mode and the creator identity cache are removed.
- I218: removed the callback admission machinery (`admits*` predicates, `CanonicalInlineStoragePlan`, promoted cells, `scalarLocalNamesForRoot`, `ProtosSelectedCallbackPlan`, `MaterializeSelectedCallback` and the isolated inline-analysis path).
- I218: cached callee roots of call-site caches are derived from the cached `DirectCallNode`/`CallTarget` instead of being cached as nodes, which the generated cache removal could adopt into a cyclic parent chain.
- I218: updated tests pinned to the removed admission shapes, added semantic tests for guarded regions and refreshed the LocalAccessor and generated BCI partial-evaluation guard baselines (all new sites proven; stale entries came from removed or renamed operations).

- I218: standard String traversal runs literal callbacks inline, visiting Unicode scalars with an independent cursor while preserving ordinary behavior selection, receiver identity, captures and control transfer.
- I218: published lexical frame views reuse immutable local coordinates within each layout instead of rescanning bytecode metadata for every activation. Invocation values remain in their own frames, and retained views continue to follow bytecode tier transitions and reparsing.
- I218: creating a member in an object body writes through cached property nodes under a name canonicalized when the bytecode is built, and the frozen prelude's String and Number prototypes are resolved once per prelude, so neither re-resolves its key on every execution.
- I218: a Closure created inside an inline callback region reads module bindings at the correct captured depth, so a module binding that shadows a prelude name (such as `fail`) is no longer resolved to the prelude.

## 0.4.306

- PERF084: Method sends in a program evaluated from the host keep their direct call cache. Such a program is lowered before the standard Object is published and runs its current-phase projection; the direct cache now enters that projection instead of rejecting the method and routing every send through the generic dispatcher. No observable change.

## 0.4.305

- I217-A (PLAT086 P3): Tasks of an embedded Process whose Context allows thread creation now run on their own stack-preserving platform Truffle thread. A Task that observes a pending Future parks that thread in place instead of composing a C-prime continuation, and the resumer keeps its carrier admission only while the Task runs. Closing the Context shuts down and joins parked Task threads. Synchronous foreign callbacks, Contexts without thread creation, and the actor bootstrap, host entry and I/O paths keep their existing continuations.

- I217-B1 (PLAT086 P3): A suspendible embedded host entry and a persistent REPL submitted unit now wait for a pending Future in place on their own host thread instead of yielding a C-prime continuation to their driver. The REPL unit releases its scheduler admission while waiting and reacquires it before resuming. An entry or unit that can no longer resume unwinds with an internal abandonment that runs no guest handler or cleanup, closes the crossed return homes and is reported by the entry boundary exactly as before. A parked Task thread shut down by Context close now unwinds the same way.

- I217-B2 (PLAT086 P3): A scheduled Actor initialization in an embedded Process now runs on its own stack-preserving thread, and a synchronous one on its host caller; a pending `Future.value()` during initialization waits in place there instead of yielding a C-prime continuation. Custody retains the in-place wait with the same exclusivity, wakeups and two-phase termination; an abandoned wait unwinds without running guest code. Execution threads now answer every queued message when they end, so no resumer or abandoner can wait forever.

- I217-B3 (PLAT086 P3): An operation-owned or release-owned I/O execution of an embedded Process now runs on its own stack-preserving thread, and a pending `Future.value()` in it waits in place with the same retained wait relationship and scheduling instead of yielding a C-prime continuation. The domain owner resumes the parked thread once the dependency is ready; terminalization makes it unwind on its own without running guest code.

- I217-B4 (PLAT086 P3): Contexts opened by the standalone host (CLI, REPL, service, Test Tool, LSP and Case discovery) now permit thread creation, and the Process they host provides stack-preserving Task threads, so a Task of a standalone Process waits in place for a pending `Future.value()` instead of yielding a C-prime continuation. Context finalization and disposal shut down and join those threads. Third-party embeddings keep their own thread policy.

- I217-C1 (D306-A): In a Process whose host does not permit guest thread creation, a Task whose `Future.value()` would actually suspend now honors pending cancellation first, observes a prerequisite that became ready meanwhile, and otherwise signals a fresh generic `Error` without registering a waiter, instead of yielding a C-prime continuation. Host-initiated entries, including the root Task of a host evaluation that its host caller drives, keep waiting on the host thread.
- Task threads now get the same guest call-stack budget as every other guest thread, so deep recursion inside a Task no longer overflows the host stack.
- A parked execution now reports its park only after it has left the Context, and closing joins every Task thread it created, including one that already retired but has not fully ended. A Process Context therefore never closes while a Task thread is still entered or unfinished.
- A Process Context is closed only by a carrier leaving it or by the host thread awaiting its close disposition. The Task threads are shut down and joined first, and a thread entered by other means never closes the Context itself.
- `ProtosExecutionAbandoned` moves to the actors source folder, keeping the runtime folder within the file limit, and the CLI print test reports standard error when its exit code differs.

- I217-C2a (PLAT086 scope note): The TextReader driver is now a re-entrant step function. When the Future its source returned is still pending, the driver returns the wait instead of yielding a continuation, and the next step starts once that Future is terminal. It holds no Task thread while it waits, and its internal wait works the same where guest threads are not permitted. In such a Process, guest code that a runtime I/O driver invokes and that would actually suspend now signals the D306-A `Error` instead of yielding a C-prime continuation.

- I217-C2b (PLAT086 scope note): The TextWriter and BufferedReader drivers are now re-entrant steps like the TextReader. A step whose lower Future is still pending returns the wait instead of yielding a continuation, and the next step answers that wait's outcome. The three drivers share one step state (`ProtosIoStepWait`) and three generic Bytecode operations, which replace the TextReader's own two. The reviewed Bytecode topology baseline changes accordingly.
- The BufferedWriter flush driver is a re-entrant step too. On entry it applies a resumed wait to the phase that waited, the first write or flush or the follow-up flush, which the step state already tracks. The follow-up flush moves after the first phase in its root, an equivalent order because each phase runs at most once.

- I217-C3 (PLAT086 scope note): A Task that suspends now finds its guest threads through the entered Context when the Process has no execution host. A Context gets Task threads only if its host allows thread creation. A host-driven root Task of a Process without an execution host stays on its host thread: the host thread waits there and dispatches other domain work meanwhile. Cancelling the Task wakes that wait.
- On their own thread, the I/O step drivers (TextReader, TextWriter, BufferedReader, BufferedWriter) wait in place for their lower Future instead of returning the wait.
- The `io/http-get` example also needs thread creation in its embedding, because a Task that suspends needs guest threads (D306-A).
- Tests that suspend Tasks now create their Contexts with thread creation allowed, and test hosts provide the entered Context's Task threads. Removed three tests that only covered continuation-specific behaviour of the C′ protocol: resuming a suspended frame after abandonment, sharing a bootstrap plan, and rejecting a resumption under another Context.

- I217-C3a (PLAT086 scope note): No production path creates a C′ continuation any more. A wait that has no thread of its own (a Task, a host entry, an Actor initialization, or guest code of an I/O operation or release) now raises an internal error instead of falling back to a continuation. The release driver's own wait on its lower Future is unchanged.
- A Task inside a synchronous foreign callback decides its wait at the suspension point: it observes a ready Future, honors a pending cancellation, or otherwise signals an `Error` there. Before, it reached the same outcomes through a continuation that the callback boundary resolved.
- Tasks of a `.parallel()` (P) domain use the Task threads of the execution host it was placed under.

- I217-C3b (PLAT086 scope note): An ordinary call is no longer followed by a continuation composition (`IsContinuation`, `Yield`, `ResumeDispatchedContinuation`). This applies to both lowerers, module initialization of structured imports, and the guest calls of the TextReader, TextWriter, BufferedReader and BufferedWriter drivers. A wait inside the callee parks its thread in place, so a call's result is always complete. The release driver keeps its own `Yield` on its lower Future. The non-suspension analysis is unchanged.
- Bytecode shape tests now require that ordinary calls compose no continuation. Removed 29 tests that drove the C′ protocol directly through hand-built yielding roots or native suspension leaves.

- I217-C3c1 (PLAT086 scope note): Numeric, negation, indexed and construction producers no longer guard a continuation branch with their answer. The answer is always false now, so it is discarded and the producer runs as a plain statement. The guarded branches go too, including the deferred commit to a captured cell or local. A numeric operation with a direct local destination uses that local as its own result local, with no temporary. The non-suspension analysis is unchanged.
- Bytecode shape tests now expect each producer's answer to be discarded, and count releases of a producer's result accordingly.

- I217-C3c2a (PLAT086 scope note): The ordinary call path no longer creates or checks the C′ terminal transport. Call nodes return their outcome directly. The dispatchers no longer seal the caller of a suspended callee. The builtin root and the closure invoker no longer handle suspended results, and the host executables return the outcome unchanged. Construction with `init` and `Future.value()` with a mapped result answer directly. `IsContinuation` recognizes only what the drivers still produce: the release root's own continuation and the I/O operation and release waits. The release root's dead loop for guest-call continuations is removed, along with the `IoReleaseResumeChild` and `ResumeDispatchedContinuation` operations. The release driver keeps its `Yield` on the lower Future. The generated-bytecode BCI-PE baseline drops the two removed operations.
- Removed 14 tests that drove the C′ protocol directly with hand-built suspension leaves, including the whole `ProtosPerf006B3DTopLevelTaskPublicationTest` and `ProtosPlat029IoOperationCPrimeDriverTest` classes. The Actor and group lifecycle test now waits on a real pending Future on Task threads.

- I217-C3c2b (PLAT086 scope note): The C′ protocol is gone from the drivers. A Task's segment outcome is complete, so the Task driver no longer publishes, retains or resumes a continuation, and a synchronous foreign callback no longer drives one. Host entries and persistent REPL units wait only in place. Actor initialization retains only its in-place wait, on the host caller or on its own thread. The I/O operation driver no longer retains a continuation. On its own thread, the lifecycle-release driver now also waits in place for its lower Future. Without a thread it keeps its own Bytecode `Yield`, the only remaining continuation, and resumes it directly. `ProtosNativeSuspension` and `ProtosTailCallContinuation` are removed.
- Tests drop their references to the removed types and the helpers that built C′ suspension leaves.

- I217-C4: A host-driven root Task always runs and waits on its calling host thread, whether or not its Process has an execution host. The caller keeps dispatching the domain while the Task waits. Top-level invocations of a standalone hosted session run on the calling thread again.
- Tests: the host-entry characterization of a same-Actor producer now runs in a Context that allows guest threads. Without them its producer signals an `Error` at the suspension point (D306-A). The logical-case stack-overflow test now recurses without bound, so it also overflows the larger guest stack of Task threads.
- Tests (C4b/C4c): Bytecode shape tests no longer expect a continuation or a separate store after calls and numeric producers. The four classes that install the static host-entry suspension test hook are serialized with one resource lock. The REPL session wait rechecks its condition before giving up. The P context-routing test reports the failed outcome. The idle-carrier safepoint test resubmits its thread-local action until the carrier is active in the Context.

## 0.4.304

- PERF084: Standard numeric operator sites (`<`, `+` and the other numeric operations) no longer resolve their executing root on every execution: the caller Prelude is read from the current frame arguments alone, as the caller-authority read already did since PLAT084. No observable change.

## 0.4.303

- Split agent guidance by task and phase, added shared skills and a Claude
  entry point, and documented mandatory Truffle precedent for production Java.

## 0.4.302

- PLAT084: Transport the effective Prelude in its own invocation header
  position, written before the callee is entered from the invoked Closure,
  otherwise from the caller. The caller slot carries only null or the exact
  caller Activation.
- Remove the caller Prelude demand (`NEEDS_CALLER_PRELUDE`), its lowering
  analysis and the stack-walk recovery of an untransported Prelude.
- Transport the caller's dynamic-control owner (Task, deferred I/O
  operation, deferred release or direct dynamic-control state) in its own
  invocation header position.
- Construct and signal standard Errors from the invocation's own effective
  Prelude and dynamic-control state: failing control conditions, loop Closure
  and Boolean result checks and unsupported numeric operands neither
  materialize nor publish an activation and no longer demand the exact caller
  activation; caller-side selection failures are constructed from the
  caller's effective Prelude; handler selection on root crossing reads the
  crossed invocation's own transported dynamic-control state.

## 0.4.301

- LIB035: desktop overlays accept `defaultButton:` and `cancelButton:` to
  connect Enter and Escape to explicit Buttons (D304-A); the redundant
  `Esc Cancel` text is omitted when a cancel Button is designated.

- LIB035: Labels carry an optional diagnostic severity (`error`, `warning`,
  `info`; D304-B): modern profiles color the text and plain profiles add an
  `Error: `, `Warning: ` or `Info: ` prefix, so applications no longer need
  leading punctuation such as `!`.

- LIB035: Button and CheckBox can be disabled through `enabled:` and
  `setEnabled(value)` (D304-C); every presenter skips them in focus traversal
  and ignores their activation while disabled, and the plain CheckBox face
  reserves its disabled markers.

- LIB035: an overflowing FileChooser location now shows `Location: ~` followed
  by the end of the location, in complete projected graphemes.
- LIB035: a scrolled single-line TextBox no longer hides text behind empty
  cells after deletion, a shorter replacement or a wider field; the viewport
  start never passes the earliest boundary whose tail still fits.

## 0.4.300

- Fixed rich TextBox history popups in borrowed terminal desktops by using the exact successfully drawn field geometry and preserving widget, holder and history identity. History recall no longer triggers overlay acceptance.
- Added regression coverage for keyboard and pointer history recall, popup cancellation, stale observations, resizing and modal and regional presentations.

## 0.4.299

- I216 (D303-C1-R2): `std:terminal/screen` adds the opt-in managed cursor (`openControlling(cursor: "managed")`, `present(cursor:)`) with native bar, blinking-bar and block shapes, optional underline, reverse-toggle degradation and declared visibility/shape restoration, plus opt-in native editing keys (`editingKeys: true`: insert, shiftLeft, shiftRight, shiftHome, shiftEnd, undo, redo).
- I216: `std:ui/editor` adds `Editor.replaceRange` over one shared private atomic editing kernel (range, transaction, inverse history, prospective insert/overwrite) and the opt-in `EditorView(editing: true, admitEdit:)` contract.
- I216: `std:ui` adds the rich `TextBox(editing: true, history:)` with selection, revision, bounded undo/redo and a committed-entry history, and `FileChooser(location:, editing:)` with a caller-asserted presentation location, a rich size-restricted Name and portable-parent Up availability.
- I216: `std:ui/terminal` adds the `caret` preference to `showModal`, `showOn`, `presentationOn`, `editorOn` and `desktopOn` (`caret()` descriptors, managed modal publication), `editorOn(editing: true)` with INS/OVR, rich desktop editing with `setEditMode`/`editMode`, history recall through the existing popup custody, rich TextBox drag selection, explicit ListBox double-click (`desktopOn(doubleClickMs:)`, `handle(event, observedAt:)`), disabled-mnemonic accents and capture-owned resize grip feedback.
- I216: managed presentations show normal cursor visibility before the native shape, so the shape is the last cursor request; acquisition establishes both hiding and normal visibility; underline is never combined with a reversed cell; `KEY_REDO` uses the ncurses value 371 (370 is `KEY_PREVIOUS`). Single-line rich fields (including FileChooser Name) use the managed caret alone to indicate edit mode, with no reserved indicator cells; multiline editors retain `INS`/`OVR` in their status. Overwrite uses one shared prospective-edit kernel, rich and basic roles are distinct structural identities, caret descriptors survive null polls and unconsumed events, desktop edit modes are opt-in and address rich EditorViews and TextBoxes, and ListBox double-click requires the same cell and arms only after the next compatible frame.
- I216: the managed cursor PTY acceptance runs under controlled terminfo profiles, reads effective cell renditions (underline and reverse) from the replayed stream, drives a real Overwrite edit and adds a cooperative SIGINT variant; double-click pairs keep the committed row geometry and viewport; rich TextBox history validation is reused only for a genuine TextBox's unchanged frozen snapshot; disabled-mnemonic expectations and exact-limit cases (`EditingLimitsTest`) are updated.

## 0.4.298

- Replace dynamic predicates in the eight canonical value-family recognition builtins with concrete Truffle DSL kernels, preserving exact receiver and arity checks, installation-local authority, and shared executable ownership.

## 0.4.297

- I215: Implement reusable terminal ListBox, ComboBox, RadioGroup and Separator
  widgets in Protos, with immutable item snapshots, exact selection identity,
  separate selection and activation, keyboard and pointer navigation, bounded
  visible-row projection and exclusive local dropdown previews. Reuse the
  existing modal, regional and desktop presentation mechanisms.
- Preserve exact TextBox Strings, edit by complete graphemes and display
  reversible escapes for controls, backslashes and unsupported text without
  changing the underlying value.
- Add FileChooser as a desktop-only overlay composed of five ordinary controls,
  with caller-supplied bounded directory observations, exact portable Path
  requests, navigation and acceptance callbacks, and no filesystem authority or
  I/O. Distinguish unavailable and empty listings, retain child identities and
  retire obsolete selection and pointer captures when observations change.
- Refine basic and extended modern presentation with complete control states,
  mnemonic accents, menu separators, grouped window controls, titled overlays
  and bounded opaque shadows. Preserve explicit textual state indicators in
  plain presentation; select coherent glyph families using existing Screen
  measurement and prepare automatic extended color pairs during acquisition.
  Give modern TextBox and ComboBox values their own normal/focused surfaces,
  remove generated TextBox brackets, use a compact chooser Up face and inset
  footer, and keep overlay borders on the same background as their content.
- Share the EditorView bottom row between complete adaptive position status and
  the horizontal scrollbar, recover a text row, retain logical scrolling when
  the track cannot fit, and expose an eligible floating-window resize grip
  through the existing desktop capture mechanism. Leave standalone editorOn
  unchanged.
- Extend logical conformance and the existing JVM and Native Image real-PTY
  acceptance programs, including controlled extended-color profiles, selection
  and activation, popup custody, snapshot replacement, raw Name editing,
  chrome, resize and terminal restoration. Add public examples, tutorials and
  documentation for the reusable widgets and FileChooser.
- Adapt the generic log viewer page to the available desktop height, retain
  its ScrollBar range across resize, and avoid idle redraws. Make the four
  desktop and reusable-widget lessons standalone SOURCE programs without
  weakening direct-file import confinement.

## 0.4.296

- Remove executing Closure identity from numeric operator selection and prioritize immutable primitive operator certificates, preserving dynamic operator redefinition and existing invalidation semantics.
- Transfer execution to the interpreter and invalidate compiled code when reading an uninitialized lexical cell.
- Add regression coverage for repeated Closure creation with standard and redefined numeric operators.

## 0.4.295

- Add ordinary MenuBar, Menu, MenuItem, Window, ScrollBar and EditorView protocols and a borrowed terminal desktop with shared widget/editor kernels, fixed structural identity, tab/window layouts, menus, pointer capture, independent viewports and modal no-fit input exclusivity.
- Add desktop conformance, real-terminal acceptance scenarios, bounded performance fixtures, runnable desktop and generic log-viewer examples, tutorials and public API documentation. Preserve existing modal, regional and editor presentation surfaces.
- Correct transactional free geometry and viewport publication, explicit gesture cancellation, exact membership/menu pointer targets, inactive tab close, modal pointer custody, submenu placement and overlay focus restoration. Reuse membership-local validated editor boundaries and exact caret projection data without skipping model queries or projecting hidden documents.
- Give the default modern desktop a complete private surface presentation: workspace, menu bar and bodies, tab band, opaque windows with title bands, status row, editor gutter and status, and shared scrollbar tracks and thumbs from the admitted ProgressBar family, with color-independent markers. Plain, editorOn and modal presentations are unchanged. Add cell-style desktop appearance conformance and modern real-terminal acceptance stages.
- Draw the vertical tab separator as one continuous column over every workspace row, outside every tab and overflow target, in its own complete style (`│` under modern when the box family is admitted, otherwise `|`).
- Let the vertical tab separator be dragged with real left press, drag and release, or adjusted through `beginResize()` with Left/Right/Home/End, Enter and Escape, over the existing single capture, composition and renderer. The desktop keeps one confirmed width across activation, orientation, mode, overlay, resize and membership changes, limited to ten cells and the active content's measured minimum; the default stays `min(30, floor(workspace / 3))`. Add the desktop example's View/Resize sidebar command, splitter conformance and real-terminal stages.
- Reconcile the borrowed desktop with extended terminal colors: add the optional Boolean `extendedColors` (default false), prepare the complete automatic desktop color-pair plan, reuse the shared widget renderer and semantic editor roles, preserve the basic and plain policies, and add independent logical and controlled real-PTY color acceptance plus explicit example opt-in.

## 0.4.294

- Construct closures with their complete captured-cell layout and retain immutable capture references for compilation while preserving shared mutable cells, lexical identity, rebinding, and parallel projection semantics.

- PERF080: Extend canonical control-flow inlining to lexical scopes containing bindings captured by genuine nested Closures. Separate physical invocation elimination from cell-to-local promotion, retaining shared cells where their identity must be preserved.
- Allocate fresh captured cells on each inline region entry, preserving independent iteration bindings, shared mutation, transitive captures, lexical shadowing, suspension and observable Context semantics. Reuse existing Bytecode DSL storage and closure-capture operations, preserve specialized indexed access, and expose guest binding values through debugger scopes.
- Reduce the physical root count of the nested closure-loop regression from four to two. Validate with 199 JVM unit tests and 208 Protos conformance cases on each of JVM and Native Image, with no failures. All PE, generated BCI and Native runtime compilation guards pass without baseline changes.

- Extend structured bytecode lowering to admit mixed lexical control bodies containing numeric and bitwise initializers, proven conditional values, and standalone indexed assignments while preserving lexical identity, evaluation order, and dynamic protocol selection.

- Keep scalar locals in a contiguous Bytecode DSL reset range when inline control regions also own captured cells, preserving lexical identity, evaluation order, and fresh cell allocation on each entry.
- Reconcile structural regression tests for inline while, indexed and association iteration, Environment iteration, and Boolean control. Verify that genuine nested Closures retain their own roots and captured cells, while unsupported callback shapes remain excluded from inlining.

## 0.4.293

- I214: Implement D301-C1-R1 bounded extended terminal Screen colors.
  `std:terminal/screen` admits `color0`..`color255` and `#rrggbb` colors and
  a `colorPairs` acquisition plan; a private, authority-free Colors policy
  shared with `std:ui` validates, canonicalizes and quantizes colors; the
  ABI adapter binds `init_extended_pair`, `tigetnum`, `tigetflag` and the
  existing `tgetstr`/`strcmp` pattern only when a nonempty plan is acquired
  and recognizes a conservative indexed or direct terminfo profile; pairs are
  prepared once during acquisition and rendition never allocates.
- `std:ui/terminal` presenters accept `extendedColors`, export
  `colorPairs(appearance:)`, and render extended modern widget, modal and
  editor styles from one shared private style table; the Test Tool's owned
  interactive dashboard declares its plan before acquisition and uses the
  extended classification colors.
- Tests: new private `ExtendedColorsTest` suite and additions to the logical
  cell, lifecycle, import-contract, presentation, modal, editor and Test Tool
  presentation suites; the PTY harness parses colon/semicolon RGB SGR
  exactly and runs a new `terminal-screen-colors.protos` acceptance program
  under reproducible, isolated monochrome, 8-color, restricted-pair,
  16-color, indexed semicolon/colon, reserved-prefix direct RGB and
  nonconventional 88-color terminfo fixtures in the JVM and Native terminal
  planes. These controlled PTY witnesses are distinct from system-profile
  verification and visual acceptance in a real emulator.
- Documentation, tutorials and examples describe extended colors, the plan,
  degradation and `extendedColors`.

## 0.4.292

- PLAT084: Execute adopted String, Array, Encoding and String hash kernels directly on invocation-frame operands, without eagerly publishing the native activation. Unify the eight exact-owner Core `recognizes` implementations while preserving distinct declaration-owned call targets and installation authority.
- Register exact caller demand adaptively for adopted builtin roots and preserve the existing invocation, Task, return-home and error-transfer contracts. Reconcile the proven generated `STRUCTURED_FINISH` BCI topology and extend compact execution, shared-executable ownership and control-transfer regression coverage.
- In the interpreted URI parser diagnostic, activation publications decreased from 169,716 to 80,084; the migrated recognition and Encoding kernels published no own activations. Repeated deoptimization and the eventual code-installation size failure of the URI parser remain under investigation.

### Changed

- Generic compact lexical reads now follow the existing live captured-scope and
  receiver selection when the executing frame layout proves current-local absence
  and the invoked Closure has its own Prelude, avoiding unnecessary activation
  publication for successful reads. Later publication restores current-local
  priority; missing proofs and missing bindings retain exact-activation resolution.
  Regression coverage includes live mutation, guest null, receiver binding,
  independent environments, publication and real Bytecode reads of `Encoding`.

- Reading a name outside the executing Closure's physical lexical layout no
  longer installs unrelated frame-local authority prematurely. Existing
  lexical selection, dynamic shadowing and frame retention remain authoritative.

Converge ordinary invocation operand lowering on the Bytecode DSL operand stack, eliminating unnecessary per-site physical invocation locals. Preserve left-to-right argument evaluation, late method selection, existing continuation composition, and named and spread argument semantics. Add structural frame-size regressions and functional coverage for suspension, operand identity, selection, and exceptional lexical capture retention.

### Changed

- An Error transfer whose handler has already been selected no longer publishes
  the exact activation of compact source-call frames it crosses. Handler
  selection, Error identity and frame headers are preserved; a transfer whose
  selection is withdrawn by a foreign callback boundary resumes ordinary
  selection and activation materialization on later propagation.

## 0.4.291

- GITHUB034: Correct the publication order of per-integration metadata. The
  root Maven PATCH increment and the consolidated changelogs are now
  published to a Pull Request branch only after the complete `FULL`
  validation has passed; a failed, cancelled, timed-out, incomplete or stale
  validation leaves the branch, its version and its pending fragments
  unchanged.
- Add deterministic prospective CI candidates: a lightweight `classify` job
  calculates the prospective finalization of an unfinalized Pull Request, and
  every `FULL` lane independently rebuilds the same never-published commit
  (fixed metadata from the immutable base and head) in its own isolated
  workspace and validates exactly it through the explicit
  `PROTOS_VALIDATED_REVISION`, while `GITHUB_SHA` stays the event identity.
  The aggregate of that run is `protos-pr-validation` and records integration
  identity v2 (event candidate, validated commit, tree and parents, version).
- Replace the second exhaustive execution with lightweight exact-evidence
  acceptance: for a validly finalized Pull Request no build or test lane runs
  again; the required `protos-pr-exhaustive` check exists only as the
  acceptance job, which verifies the published finalization against the
  independently reconstructed tested tree, base and version and writes a
  bounded acceptance record. The trusted coordinator also reacts to `CI`
  `workflow_run` completions and finalizes only with verified evidence, and
  post-merge evidence verification follows the complete chain from the
  original `FULL` validation to the integrated tree.
- Add bounded CI artifact download resilience after a transient
  `ECONNRESET` while obtaining a signed artifact URL failed an otherwise
  valid foreign-partition lane. Every CI and interoperability artifact
  download now uses `.github/actions/download-artifact-retry`, which retries
  the official `actions/download-artifact@v4` transfer at most three times
  (immediately, after 5 seconds, after another 15 seconds) with the identical
  selection, isolates each attempt in private staging so a failed partial
  download is never consumed, fails when every attempt failed and starts no
  attempt after cancellation. The read-only evidence verifier retries its
  aggregate ZIP transfer for the same immutable artifact ID only on
  recognized transient transport errors; digest, archive, JSON and identity
  failures are never retried. No build or test is repeated, and
  `tools/verify_toolchain.py` confines intermediate failure tolerance to the
  three download steps of that action.

## 0.4.290

- `std:terminal/screen`: `Screen.openControlling` admits the explicit `mouse: "drag"` profile, which adds identified button-motion reports (`action: "drag"` with button `"left"`, `"middle"` or `"right"`) to elementary mouse input, and the independent `keys: "desktop"` profile, which adds native-recognized `f1` through `f12` and `backTab` to the editing keys. Defaults are unchanged; unsupported drag capture fails as `"unsupported"` and is never downgraded.
- Existing Screen lifecycle and input are preserved: event shapes, Ctrl+C, ownership, exclusivity, primary-error precedence and close semantics are unchanged; button-motion reporting is reestablished after each native refresh and explicitly deactivated once during close or failed-acquisition cleanup, before the existing mouse restoration.
- Extended the deterministic private-source regression coverage for desktop keys, drag decoding, activation, reactivation and restoration failures, and the real pseudoterminal acceptance for physical 1002/1006 mode evidence, desktop keys and drag input.

## 0.4.289

- GITHUB034: Every integrated Pull Request now increments the root Maven PATCH
  version exactly once, so each revision of `main` carries its own
  `MAJOR.MINOR.PATCH-SNAPSHOT` version; failed, stale or abandoned Pull
  Requests consume no version, and public releases remain independent,
  explicitly authorized operations.
- GITHUB034: Pending changelog fragments are consolidated at integration time
  into exactly one new `CHANGELOG.md` section per Pull Request, and into a new
  specification revision only when normative fragments are pending, instead of
  during release preparation. Every ordinary Pull Request now requires an
  implementation changelog fragment.
- GITHUB034: Add `tools/merge_metadata/finalize.py`, a deterministic
  finalization helper that calculates the version and changelog metadata from
  immutable Git objects, and extend the trusted automatic rebase workflow to
  append that metadata as one expected-head-guarded commit to the eligible
  maintainer Pull Request at the head of the queue, never to `main` and never
  executing candidate code.
- GITHUB034: Remove the redundant ordinary CI run triggered by integration into
  `main`; the required `protos-pr-exhaustive` FULL validation of the exact
  finalized candidate now rejects unfinalized or incorrectly finalized Pull
  Requests before any expensive work, while manual and weekly FULL validation
  remain available.
- GITHUB034: Aggregate CI evidence now records a versioned integration identity
  (validated commit, tree and parents, PR base and head, run attempt and
  implementation version) in per-attempt artifacts, and
  `tools/merge_metadata/evidence.py` verifies read-only that FULL PR evidence
  is bound to the exact integrated tree, keeping validated and integrated
  revisions distinct. The verifier requires the exact mandatory lane set and
  pre-merge completion, independently checks the synthetic commit's tree and
  parents through GitHub, requires local `main` to match the canonical remote,
  accepts legitimate partial reruns, and recovers only the exact merged PR
  endpoint (`recovery --pr N --revision SHA`).
- GITHUB034: Integration finalization deterministically archives every
  completed hundred-revision specification changelog block, byte for byte and
  without assigning a revision, starting with the catch-up of
  `0.1.400`–`0.1.499`; ordinary Pull Requests can no longer modify, remove or
  create changelog archives.
- GITHUB034: The queue coordinator uses one effective selection before every
  mutation, so an unfinalizable or stale-finalized first PR no longer blocks
  later ones, reads rebase permission only from the selected PR, reacts to
  Auto-merge disablement, draft conversion and closing, stops when `main`
  moves past its trusted checkout, and keeps fetch credentials out of process
  arguments and diagnostics.

## 0.4.287

- Detect prospective directory-file limit violations during local validation before staging, while preserving the canonical Git-index inventory used by CI.

- Restore ordinary Truffle direct and indirect call dispatch to avoid
  Native Image deoptimized frame inspection failures during caller
  recovery and exception reporting, preserving runtime compilation,
  activation identity, return homes and suspension semantics.

- Remove unused rich numeric family identity infrastructure, preserving identity
  and hashing for existing numeric values and ordinary semantic transfer objects.
- Simplify Closure method binding through direct Shape property-count inspection,
  preserving local slot copying, independent storage and object lifecycle states.
- Extend regression coverage for mixed identity operations, IdentityMap keys,
  semantic transfer and Closure binding.

- Preserve guest exit status and diagnostics on early termination in real Wayland Clipboard interoperability tests.
- Wait for exact Clipboard acknowledgements during selection replacement and require a deterministic replacement regression before real compositor acceptance.

- Fixed the persistent REPL so asynchronous RootActor work keeps progressing while the REPL awaits input and `value()` on a pending Future waits and resumes the same input instead of failing (D298-C2-R1).
- Compatibility: in the persistent REPL, guest `process.stdin()` and `process.stdinEncoding()` are now unavailable because REPL input belongs to the REPL; file and `-e` execution keep guest stdin.
- Fixed Task-free CLI print to reuse canonical C-prime Future observation and successful-result projection, preserving guest null after output completes. Corrected asynchronous output and termination witnesses and added retained-state cleanup and scheduler observation regressions.

- Eliminate redundant Maven lifecycle traversals in integrated local validation,
  reducing `make check-all` to one JVM package preparation and reusing its
  compiled artifacts for Native Image analysis, Java smoke tests and Protos
  Core validation.
- Reuse identical packaged Core resources through content-based comparison,
  preserving resource metadata and detecting missing, modified and residual
  files and directories.
- Preserve standalone target preparation, exhaustive CI validation and all
  existing Truffle compilation controls.

- Compile the JVM product and Java tests once in CI and reuse the verified build
  across Java, Protos and Native Image build consumers. Run the existing foreign
  provider coverage in nine independent partitions against one portable JVM
  distribution and one external FFM provider. Reuse the production Native Image
  for independent Native regressions, with the exact portable JVM artifact
  for LSP parity. Require isolated real Wayland Clipboard
  interoperability for both JVM and Native in the pinned Fedora environment,
  with exact artifact identity, checksums, retained diagnostics, retry-aware
  evidence and aggregate acceptance.

- **Breaking:** `--allow-filesystem=<dir>` now selects the portable ordinary Filesystem provider by default instead of the reinforced Linux provider; add `--filesystem-mode=reinforced` to keep reinforced confinement. An unqualified grant prints one migration notice on stderr before guest execution.
- Add `--filesystem-mode=portable|reinforced`, accepted once before the input (and on either side of `run`/`debug`), only together with `--allow-filesystem`; there is no fallback between modes and bundled Tools still reject both options.
- Add the portable writable ordinary controlled-namespace backend, extracted from the existing read-only fixture implementation, with exclusive creation, open-or-create re-selection, selected-channel truncate-on-open, atomic replace and nonrecursive remove; it never advertises durable sync, timestamp mutation or safe publication.
- Add the explicit `FilesystemGrant.portableDirectory(Path)` Java host factory; the existing `FilesystemGrant` constructors and factories keep selecting the reinforced provider.

- Add the explicit interactive Test Tool presentation `protos test --tui` (D292-C1-R1): a read-only live view of PASS/FAIL/INFRA counts and bounded running Cases on the controlling terminal, keyboard inspection of unsuccessful Cases with bounded escaped captured output after the run, automatic close on success, and the ordinary summaries written after the Screen closes. The selector is valid only as the first argument after `test` and never with `--list-cases`; a selector error fails with exit 1 before any Case runs, and there is no automatic fallback. A terminal failure during a run stops presentation and attempts terminal restoration immediately, while the running Cases continue; a failed restoration is reported as a secondary presentation error. A successful run publishes its final counters before closing automatically.
- The interactive Tool Process alone receives the fixed `ncursesw`/`libc` native aliases and host Timing; Cases run on one separate shared runtime host with the original configuration. The portable JVM distribution accepts `--foreign-provider-path` before `test` only with `--tui`.
- Ctrl+C, or `SIGINT` sent to the process, during a `--tui` run or its failure view requests cooperative cancellation of the Test Tool's own run; the Tool's ordinary cleanup restores the terminal (leaving the alternate screen and restoring its modes), already started Cases may drain, and the invocation exits with 130. An interruption is never reported as a Case failure or presentation error, a repeated interrupt during cleanup is ignored, and only the executable `protos test --tui` invocation temporarily handles `SIGINT`. Non-suspending code is not stopped immediately, and termination by an unhandleable signal cannot restore the terminal.
- A presentation failure is reported separately and changes only an otherwise successful exit 0 to 1; Case classifications and INFRA exit 3 are unchanged.
- Interactive failure lists and details show authoritative human-readable Case selectors, logical source paths and corpus context while preserving opaque CaseRefs for selection and output attribution. PASS, FAIL and INFRA request green, red and yellow; selected entries retain the textual marker and request reverse video. Stream headings use semantic stdout/stderr styling, captured bytes remain escaped exactly once in bounded pages, and a diagnostic consumes a separate row only when one exists. Narrow layouts wrap counters and clip safely without a minimum terminal size.
- `std:terminal/screen`: `screen.present(forceRedraw: false)` can republish the complete unchanged pending image.

- Add the optional Protos-first Standard Library MODULE `std:observable`
  (D288-C1) exporting `Observable` and `Computed`. An Observable stores any
  value by exact reference, detects changes only by semantic identity (`===`),
  commits before notifying explicitly registered Closure callbacks
  synchronously in registration order, and rejects every write to a source
  while it is emitting. Subscriptions are fresh, idempotently removable
  handles that release their source and callback. A Computed evaluates its
  calculation on every request over an explicit, frozen list of Observable
  sources, never caches, and reports source changes through grouped
  `onInvalidate` subscriptions without evaluating anything. Ordinary slots and
  mutation inside stored objects are not observed; there is no batching,
  dependency tracking, reliable delivery or cross-Actor propagation. Each
  Observable and subscription keeps its mutable state in its own ordinary
  state record, so shallowly freezing the public object neither blocks writes
  nor prevents release of the emission guard; a Computed retains the state
  records of its admitted sources and captures from them without sending
  `value()` or reflection messages to the sources, and a grouped
  registration that fails removes its earlier registrations. The
  implementation is ordinary Protos over IdentityMap, Array, `Error.handle`
  and `ensure`, with no Java change.
- Add suite-native conformance coverage under
  `protos/tests/conformance/library/observable/` (import contract, values,
  subscriptions, reentrancy, Computed, Actor-local Task interleaving and P
  transfer) and Actor-corpus transfer coverage in
  `protos/tests/conformance/actor/observable-transfer.protos`, plus a library
  guide, four tutorials and three examples.

- Add portable internationalization to the Standard Library (D289-C1-R1), implemented in ordinary Protos: `std:i18n/locale` normalizes a bounded language-tag profile, `std:i18n/catalog` builds immutable message catalogs, `std:i18n/translator` translates with explicit ordered catalog fallback, and `std:i18n/plural` selects cardinal plural categories. No host locale is read and no grant is required.
- Translation is explicit: the first catalog containing the exact message identifier is used, a wrong-kind message or missing argument signals an Error without falling back, plural variants are chosen with the selected catalog's own language, and the displayed count is an ordinary String argument.
- Templates are strict: `{name}` placeholders, `{{` and `}}` literal braces and nothing else; arguments are validated in full and inserted as literal text without escaping or evaluation.
- Cardinal plural rules and parent locales come from versioned Unicode CLDR 49 data projected offline by `tools/i18n/cldr_data_projection.py`, with exact arbitrary-size Integer counts and no root fallback.
- Add the `library:i18n` conformance scope with locale, catalog, template, translation, plural, limit and isolation suites plus a generated cardinal-vector suite, a guide, a tutorial lesson and two examples.

- Add the Protos-first Standard Library MODULE `std:clipboard` (D287,
  I205) exporting `openWayland`. Each Clipboard owns one private Wayland
  connection to an explicitly supplied socket and seat and exchanges UTF-8
  text with the CLIPBOARD selection through `ext_data_control_manager_v1`
  version 1 only: synchronous `readText()` and `writeText(text)` bounded by
  one absolute deadline per operation, non-blocking cooperative `poll()` and
  idempotent synchronous `close()`. Everything is written in Protos over
  `std:ffi` and the host-authorized `libc`; no process, thread, Task or
  callback is created and PRIMARY is never requested.
- Descriptor and memory custody is explicit: each normally acquired descriptor has one owner
  (adoption through `fdopen`, retirement through `fclose`, never a second
  release or a retried destructor), received SCM_RIGHTS descriptors are
  adopted before their octets are exposed, request descriptors pass to the
  outgoing queue on entry and are never resent after a partial send, and a
  failed or closed connection retires its registered resources and drops its state,
  including retained publications. Secondary cleanup inside the ABI adapter
  (failed adoptions, partially opened pipes, extracted descriptors of an
  abandoned receive) checks every close and release result through a private
  synchronous notification, never stops at the first failure and never hides
  the primary Error. If an exceptional foreign acquisition leaves the
  outcome indeterminate, the adapter avoids a second close and records the
  unconfirmed retirement; acquired but unpublished FILEs remain in provider
  custody. Unreported cleanup failures are reported once by `close()`. A compositor disconnection observed while a read reaches the
  end of its transfer is fatal, never an empty or absent selection.
- Events and descriptors are associated independently: a `source.send`
  whose descriptor has not arrived yet stops dispatch in order until it
  arrives, before, with or after its octets. Client identifiers are reused
  only after `delete_id`; destroyed compositor offers are forgotten, so any
  number of successive offers is supported.
- Publication transfers are served only to pipes and FIFOs (checked with
  `fstat`), through a private nonblocking pipe and
  `splice(SPLICE_F_NONBLOCK)`, without changing the receiver's status flags;
  other receivers are refused without data and the publication stays
  available. Closing a Clipboard stops it from serving its text; neither
  disappearance nor persistence of the text is guaranteed.
- Register the six physical signatures of its libc declarations for Native
  Image (`I(I,I,I)`, `I(I,P,I)`, `P(I,P)`, `L(I,P,I)`, `L(I,P,L)`,
  `L(I,P,I,P,L,I)`) in the provider shape inventory and the reachability
  metadata; `fstat` uses the existing `I(I,P)`.
- Add foreign-provider coverage under
  `protos/tests/foreign-provider/clipboard/` (denial and argument admission,
  protocol and publication programs against the scripted test-only
  compositor of `dist/clipboard_tests/clipboard_wayland.py`, which supervises every worker
  and requires mandatory evidence stages, and interoperability under an
  isolated headless `sway` with external `wl-copy`/`wl-paste` in
  `dist/clipboard_tests/clipboard_wayland_compositor.py`), intended for
  both the JVM (`dist/test_external_foreign_providers.py`) and the extracted
  Native executable (`dist/validate_native.py`). The simulated compositor also
  checks fatal malformed framing and cooperative publication during a real
  Screen event loop through the existing PTY harness. The Native regression
  suite requires the simulated cases, without selecting real Sway.
  Includes a library guide, a tutorial and two examples.

- Add Panel and exact Integer ProgressBar widgets and borrowed regional terminal presentation with local focus, enablement and styles.
- Add interactive Test Tool admission controls, confirmed Stop with draining and partial results, live failure inspection and bounded Readable/Raw capture blocks.

- Add Protos-first `std:io/files.readBoundedBytes(fs, path, maxBytes)` for strict
  existing regular-file loading with an explicit inclusive octet limit,
  sequential bounded reads, no partial result and retained File cleanup custody.

- Connect safe byte publication to explicit host-assured reinforced Linux Filesystem grants through the existing private library bridge, namespace/open lifecycles and ordered File operations. Preserve guest policy, initial staging identity, exact operation Futures, no-clobber creation, replacement modes and conservative owned cleanup.
- Export `std:io/files.publishBytes` with synchronous independent byte snapshots and frozen completion/outcome receipts; document the host assurance boundary, cancellation and possible retained staging.

- Add the private Protos file-publication composition and controlled guest policy/cancellation fixtures. The helper is not connected to the real provider or exported by `std:io/files`; safe publication is not publicly available.

- Extend the internal Linux confined-filesystem native bridge with link-count and unsigned owner/group metadata, explicit directory creation modes, no-clobber link creation, descriptor permission changes, and effective identity queries. Add native ABI and restricted-worker coverage; public filesystem APIs and safe publication availability are unchanged.

Add authority-free std:text/graphemes and std:ui/editor, with Unicode 17 scalar
grapheme selection, monotonic revisions and bounded inverse undo/redo history.
Extract shared Protos segmentation and generated property tables from Screen;
add opt-in null representability measurement and native editing keys while
preserving strict drawing and basic input. Add borrowed regional editorOn with
canonical source highlighting, exact text projection and caller-owned custody.
Segmentation uses deduplicated generated Unicode class pages and one cached
canonical transition table. Editor revisions maintain an immutable incremental
block index instead of resegmenting whole documents; editorOn reuses only the
single most recently published Editor index whose String is exactly equal,
and otherwise traverses the observed text canonically.
All production changes are Protos; Java changes are limited to test harnesses.

Implement D295-C1-R1 terminal appearance in std:ui/terminal. Modal and regional
presentations default to the modern appearance, which lazily and independently
selects Unicode box and progress decorations only when the Screen measures
every glyph as one cell, otherwise their ASCII forms, and applies accent,
checked and reverse-focus initial styles while keeping every state textually
visible. The explicit plain appearance keeps the historical ASCII strings,
neutral styling and the structural Screen protocol. Regional presentations add
measure(), answering frozen minimum and natural extents without Screen writes.
The interactive Test Tool dashboard now selects measured wide, compact or
minimal headers, one-row or two-row controls and a complete Stop confirmation
before bounded Running and Recent failures regions, shows truthful empty
states and groups adjacent references of the identical source association.
Runner, admission, Timing, capture, interaction semantics and Screen ownership
are unchanged. All production changes are Protos; Java changes are limited to
test harnesses.

- Add the valueless, default-off `--assure-filesystem-ordinary-access-profile` launcher option: given at most once before the application entry (on either side of `run`/`debug`), and only with `--allow-filesystem=<dir>` and an explicit `--filesystem-mode=reinforced`, it selects the existing reinforced grant carrying the host's ordinary-access-profile assertion, so `Files.publishBytes` safe publication becomes available to SOURCE, `-e`, REPL, `run`, `debug` and SOURCE/MODULE service applications. Valued forms, duplicates, a missing root or a missing/non-reinforced mode are usage errors (exit 2); bundled Tools, help and version reject it; after the entry it is an ordinary `process.args()` element.
- The portable default and the unassured reinforced grant are unchanged and still refuse safe publication. The option grants no Entropy; publication still requires the independent `--allow-entropy`.
- No new library operations, Filesystem providers, grant representations or runtime infrastructure: the CLI selects the existing `FilesystemGrant.directoryWithOrdinaryAccessProfile(Path)`.
- Add JVM CLI, workspace, MODULE service and debug coverage and Native harness coverage for parsing, authority isolation and real assured publication.
- Document the option in the CLI, I/O, embedding and Process I/O guides, and add the `protos/examples/filesystem/safe-publication.protos` example.

- Add executable-only `--cooperative-interrupt` for SOURCE, inline source and ordinary package MODULE execution on Linux x86-64 JVM/Native. SIGINT requests existing cooperative cancellation of the exact application RootTask, with idempotent requests, terminal acceptance sealing and previous-handler restoration.
- Preserve application and cleanup failure precedence; return 130 for accepted interruption without prevailing failure and 70 for handler-restoration failure. Add terminal examples, documentation and shared JVM/Native subprocess acceptance.
- Preserve exact host Task failure provenance and primary/suppressed retirement failures in selected launcher paths. Strengthen isolated executable, lifecycle, publication and ordered signal evidence; run nonterminal acceptance independently of ncurses and foreign-provider admission.

- Eliminate repeated structural selection for primitive numeric operators whose standard selection is immutable, preserving dynamic behavior for uncertified selections and shared executable ownership.

- Give declared builtins inert, statically indexed code identities and Language-owned roots shared only by compatible Contexts. Resolve builtin PICs by effective root identity and megamorphic calls by indexed access, without temporary keys or a builtin target map.
- Adopt concrete NodeFactory kernels lazily for String size, indexing, concatenation and hash, Encoding encode/decode, and ordinary Array indexed access, update and size. Keep installation resources in the invoked Closure and clone kernels independently.
- Separate externally supplied Java callbacks from declared builtins while preserving the existing invocation and continuation transport. Extend executable ownership, shared-context, callback and kernel architecture coverage.
- Separate rich numeric identity admission from ordinary Bytecode identity specialization so ordinary identity compilation does not retain an unobserved virtual family call. Preserve family/value identity and identity hashing, with regression coverage for ordinary/rich selection changes at one guest identity site.
- Restrict structural-selection loop explosion to partial-evaluation-constant, bounded shape and owner chains; retain complete ordinary traversal for dynamic and longer chains.
- Specialize shared structured iteration phases on concrete state carriers, retaining one Bytecode DSL loop, snapshot semantics and continuation transport.
- Separate installed owner-free Object equality call proofs from live Boolean and String equality classification, including shared map-key admission. Keep the actual behavior and Prelude checks and preserve internal primitive and String equality.
- Replace callback-validation suppliers with explicit absence checks in structured Array, Bytes, Environment, IdentityMap and Map iteration while preserving the original signal, validation order and continuation semantics.
- Query the authoritative object Shape when binding methods to distinguish empty Closures from Closures with local slots, without virtual lexical-authority dispatch or extra storage. Preserve slot copying and mutation state.
- Retain resolved Map.match subjects in one lazily allocated, exactly sized array; reuse the immutable matcher snapshot and existing requirement count through the child phases. Preserve requirement resolution, insertion order, captures and suspension.
- Project ready operation-owned Futures directly at their concrete callers after the existing observation handshake, retaining the deferred projection only in the existing one-shot suspension. Preserve terminal and pending outcomes, flush bookkeeping and Actor-local continuation ownership.
- Adopt builtin structured-call dispatch lazily on the first admitted structured invocation. Cache up to three CallTarget identities with Truffle DSL DirectCallNode specializations and use Truffle IndirectCallNode infrastructure for megamorphic dispatch with the same target and invocation ABI.
- Preserve the 31 concrete Language-owned structured roots and their single generated interpreter. Keep admission on the current invocation and leave protocol semantics, unwind, cancellation and continuation transport unchanged.
- Extend executable-ownership and structured-control regression coverage, and retain `tools/diagnostics/Plat084MapConstruction.protos` as the focal Map construction workload (expected output: `24700`).
- Validation of this dispatch change remains pending: no compilation, tests, diagnostics or gates have been executed for it. No resolution of deoptimization cycles is claimed.
- Request standard Truffle splitting for structured builtins at their direct function and method call sites, and for their auxiliary structured roots at the inner DirectCallNodes. Retain original Language-published target identities for lookup and guards; Truffle owns the effective split targets.
- Reuse the immutable set of 31 structured declarations solely for direct-call creation policy. Preserve the existing invocation admission, Bytecode DSL interpreter and plans, primitive guest carriers, control transfers, unwind and continuation transport; leave indirect dispatch and global compiler policy unchanged.
- Extend ownership regressions to distinguish original and effective targets, independent adaptive children and compatible-Context definition sharing across repeated normal, handled Error and non-local-return Array.each calls. Retain suspension, resumption and cancellation coverage and check that ordinary Encoding.encode does not request splitting.
- Add `tools/diagnostics/Plat084EachMixedTransfers.protos` and `tools/diagnostics/Plat084EachSharedCallSiteTransfers.protos` for separate-site and shared-site callback transfers respectively (expected output for each: `3080`); retain the Map construction workload.
- Batch 14 validation remains pending: no compilation, tests, workloads or validation gates were executed for this slice. No resolution of the deoptimization cycle is claimed.

## 0.4.286

- Temporarily increase the CLI and Test Tool guest carrier stack budget from 16 MiB to 64 MiB to accommodate deep recursive Closure calls during host JVM warmup, preserving the unchanged regression and exhaustive CI validation.

- Fixed ActorGroup routing wakeups lost during bounded queue draining, preserving bounded pre-acceptance retries and existing delivery ownership semantics.

- Classify external Polyglot lexical and parser failures as syntax errors with source locations and incomplete-input reporting, while preserving internal diagnostics and ordinary embedding refusals.

- GITHUB028: Every `pull_request` CI execution now selects the exhaustive
  `FULL` validation profile (`scripts/validation_impact.py --event
  pull_request`), independent of changed paths; push and other non-PR callers
  keep impact-aware selection, and post-merge push validation is retained.
- GITHUB028: The distributed CI aggregate independently rejects non-`FULL`
  requirements and missing scoped requirements for Pull Requests, and reports
  under the stable check name `protos-pr-exhaustive` for PR executions.
- GITHUB028: Every ordinary integration into `main` now goes through a Pull
  Request for maintainers and contributors alike, with local focal checks plus
  `make check-all` and mandatory remote exhaustive validation; GitHub branch
  protection requiring the check is activated by the maintainer separately.

- **GITHUB028.** Adopt release-cycle versioning: the Maven version stays at one `MAJOR.MINOR.PATCH-SNAPSHOT` throughout a development cycle and changes only through the existing `V-SNAPSHOT -> V` release-candidate transition and an explicit next-cycle opening.
- Record implementation and specification changelog entries as independent Markdown fragments under `changelog/pending/` and `spec/changelog/pending/`, consolidated into `CHANGELOG.md` and `spec/PROTOS_SPEC_CHANGELOG.md` by the explicit `dist/consolidate_changelog.py` release-maintenance command, with a read-only preview by default.
- Reject release baselines that still carry unconsolidated fragments; existing release-candidate lineage and checksum verification are unchanged.
- Key local Native SNAPSHOT installations by version plus a digest of the verified `SHA256SUMS` inventory so different builds sharing one SNAPSHOT version install side by side; official release layouts are unchanged and existing bare `-SNAPSHOT` installations remain listable, activatable and removable.
- Keep implementation fragments impact-neutral like `CHANGELOG.md` and exempt only the two pending fragment directories from the directory file limit.

- **GITHUB029.** Replace uniform four-shard Protos CI partitioning with static scope-specific sharding: FULL validation allocates two Core and six complete Standard Library shards, and each individually selected library retains four shards; Java sharding and two local workers per runner are unchanged.
- Record a per-scope `shardCounts` mapping in revision-bound CI requirements and have the aggregate independently verify it against the configured counts, preserving deterministic global round-robin Case partitioning and exhaustive pull-request coverage.
- Log separate elapsed-time diagnostics for the planning, complete and shard Case listings; they never influence matrix generation, Case selection or acceptance.

- Compare queued pull requests against the actual current main reference before requesting an automatic rebase.

- Retry transient UNKNOWN mergeability states before automatic PR rebase.

- Automatically rebase the next queued maintainer pull request after main advances, preserving native auto-merge and exhaustive CI validation.

- Support `protos test --project ... --fixtures DIR` as an explicit ordinary controlled-namespace live read-only Filesystem grant (D280-P1): the fixture root, at or beneath a project root that is itself not a link and reached without final or intermediate link or reparse indirection, is authorized through a standard read-only provider, and each selected Case receives independent custody that is revoked, with its open Files, when the Case ends.
- The fixture Filesystem now genuinely implements `std:io/files` metadata, predicates, walk, glob, strict whole-file reads and copy sources under that model, distinguishing proven final-entry or ancestor absence from failure and observing links without following them; every mutation remains rejected.
- Ordinary fixtures no longer require reinforced Linux acquisition; secure package/source custody, captured-tree verification and the reinforced application filesystem provider are unchanged.

- Add `FFI.bindVariadic` and `FFI.bindVariadicPreserving` to `std:ffi` (D281-C): explicit generic variadic C downcalls declared with a fixed and a variadic descriptor Array, sharing the single declaration path and Closure of `bind`; the public validation, snapshots and composition stay in Protos.
- The FFM provider marks the variadic boundary on its existing immutable signature, links with the standard `firstVariadicArg` linker option, and applies the C default argument promotions after admitting each value against its original descriptor: 8- and 16-bit integers sign- or zero-extended to `int`, and `f32` rounded once to binary32 then widened exactly to `double`.
- Native Image admits a variadic declaration only through its exactly registered promoted shape and boundary (spelled `@N`); the registration adds only the shapes of the variadic fixture inventory, including the LP64 `I(I,L,P)@2` shape of `ioctl`.

- Support `protos test --project ... --allow-network` and `--allow-resolver` (D282-B1): independent, default-off, valueless external-project Test Tool options parsed by the Test Tool's own option parser, accepted at most once each and only with an explicit `--project`. The CLI forwards these spellings after the `test` subcommand to the Test Tool instead of rejecting them as application permissions; before `test` they remain forbidden for bundled Tools, and the Test Tool Process gains no authority.
- Each admitted external project Case obtains its own Network and/or Resolver capability from the existing RuntimeHost provisioning, bound to its fresh Process, and receives it as `environment.network`/`environment.resolver` only after declaration rematerialization and signature validation; without the option the slot is absent. Listing and empty shards provision nothing.
- The logical Case attempt cleanup boundary now retires Resolver and Timing grants acquired before a Process takes custody, terminates the Process when hosting or declaration preparation fails, awaits the hosted Context's terminal disposition only when hosting succeeded, and preserves the primary failure over cleanup failures.

- Extend terminal Screen admission in Protos to bounded modern Hangul L+V, L+V+T and LV+T forms with exact native widths, preserving original text, atomic admission and two-column logical cells. Add exhaustive Unicode, logical-cell, real PTY and manual emulator acceptance coverage.

- Add explicit lifetime-scoped `Screen.openControlling(mouse: "buttons")` admission and fresh frozen elementary mouse events. Decode SGR payloads incrementally in Protos within the existing input deadline, retaining ncurses input/rendering and transactional restoration. Default acquisition leaves mouse reporting disabled.

- Add `screen.textWidth(text)` to `std:terminal/screen` (D286-A1):
  exact logical column measurement before clipping, using the same
  Unicode admission and backend width policy as drawing; preserve
  pending/present isolation, geometry independence and Screen
  lifecycle, and extend the existing scripted and JVM/Native PTY
  acceptance coverage.

- Extend Screen `put` compatibly with independent foreground/background colors
  and reverse video, storing complete style per logical grapheme, including
  spaces and wide footprints, without style inheritance.
- Resolve a stable bounded native pair mapping at acquisition, preserving
  mandatory foreground setup and using foreground-only rendition for rejected
  additional combinations; monochrome color degradation leaves reverse
  independent. The Protos-first implementation uses existing FFM declarations.
- Preserve pending/present isolation, Unicode admission and lifecycle cleanup;
  extend deterministic regressions and real PTY marker-associated rendition
  observations for colors, reverse, default restoration and styled Unicode.

- Add the Protos-first Standard Library MODULEs `std:ui` (Label, Button,
  TextBox, CheckBox, Row, Column and Dialog prototypes with receiver-local
  state, strict text/Boolean/children/weights/callback domains and frozen
  shallow container snapshots) and `std:ui/terminal` (`confirm`, `message`,
  `showModal` and `showOn`): keyboard-only modal presentation on the existing
  terminal Screen with role-protocol structural validation, whole-String width
  measurement, exact cumulative-quotient layout, presentation-local focus and
  printable-ASCII editing, validated acceptance, an Actor-local presentation
  guard and owned Screen close observation. No production Java changes.
- Add deterministic `library/ui` conformance suites over a scripted
  Screen-shaped test object, register the `ui` library owner, and add a real
  pseudoterminal acceptance scenario to the shared terminal harness for the
  JVM provider plan and Native validation.
- Add the `std:ui` guide and the confirmation and server configuration
  examples.

- Add the Protos-first Standard Library module `std:terminal/screen` (D260-B1, PLAT078-A1): explicit RootActor-only acquisition of the controlling terminal over the host-authorized system `libncursesw.so.6` and `libc.so.6` through the existing FFM provider, one active Screen per Process, physical geometry, pending logical cells with Unicode 17 grapheme admission, right clipping and wide-cell footprints presented as native complex cells, nine foreground colors, explicit `present()`, synchronous `nextEvent` text/key/resize events with one deadline and descriptor failure detection, `ScreenError` and Closable close; publish the normative owner `spec/io/TERMINAL.md` with its cross-references, register the exact new native downcall shapes, add suite-native, ICU differential and real pseudoterminal tests for the JVM and Native distributions, and add the guide and an interactive example.

- Observe physical terminal geometry during synchronous Screen input independently of SIGWINCH delivery, using the existing generic variadic FFI and controlling-terminal stream. Reconcile native geometry without publishing pending content, suppress unchanged and stale resize notifications, and preserve one bounded timeout budget and transactional resource cleanup.
- Extend deterministic terminal tests and the shared JVM/Native PTY scenarios for signal-independent resize, blocked input, duplicate suppression and pending/present isolation. Add test-only JVM and installed Native host fixtures for active signal-handler preservation, distinct from inherited SIG_IGN coverage.

- **PERF047.** Extend internal specialized iteration to standard Bytes, Vector, Matrix, Map, IdentityMap and Environment receivers, reusing the existing Bytecode DSL iteration infrastructure.
- Preserve primitive snapshot storage and eliminate unnecessary boxing and association snapshot copies. Support single-parameter association iteration without reading unused values.
- Cache inherited standard iteration selections while preserving concrete receiver families, delegation, dynamic overrides and canonical call semantics.
- Extend regression coverage for polymorphic iteration, shared Shapes, exact large Integers, snapshot mutation, suspension, callback redefinition, receiver identity and physical execution topology.
- Preserve existing language semantics and specification. No measured speedup is claimed.

- Extend typed Truffle root-node invocation to captured-home, owned-home, builtin and indirect Closure calls, reducing interpreter call-boundary overhead while preserving caller identity, return ownership and suspension semantics.

- **PERF059.** Reduce intermediate work in the `std:json/json` complete-document parser: String, Number and literal scanners write into one per-parse private result record or answer the canonical value directly instead of allocating a temporary record per token.
- Scan ordinary String content with a single read, classification and append per octet, and recognize the empty String without allocating or decoding.
- Read each octet once in Number digit loops and in whitespace skipping.
- Accumulate Array elements in fixed 32-element blocks and materialize each Array once at its close, replacing binary-carry chunk merging; the dynamically selected public Array constructor is still invoked exactly once per Array.
- Extend JSON parser coverage for empty, long, mixed-escape and Unicode Strings, token-result reuse, dynamic String/Number constructor selection with reentrant parsing, digit-run terminators, string errors after long prefixes, block-boundary Array lengths and structural errors at block boundaries.

- Optimize one-shot portable Encoding conversions using canonical TruffleString operations and owned byte storage, eliminating intermediate host text, per-scalar allocations and redundant copies while preserving strict decoding, replacement policies, BOM handling and streaming semantics.

- **PERF060.** Adopt immutable TruffleString with canonical UTF-32 logical encoding for Core String values, preserving Unicode scalar validation and immutable transfer semantics.
- Specialize standard scalar indexing, length, concatenation, equality, identity, hashing and structured traversal using the existing Truffle Bytecode DSL execution architecture.
- Preserve dynamic behavior selection, overridden operations, exact Integer indexing, callback control semantics and host interoperability.
- Extend Unicode, indexed quickening, mutable selection, concatenation, iteration, Map, IdentityMap and transfer regression coverage.

- Eliminate redundant physical Closure root emission and recursive bytecode expansion by reusing existing execution plan cells for repeated definitions within each Bytecode group parse. Preserve deterministic root identity during reparsing, lexical capture semantics, non-local returns, suspension, and specialized execution paths.
- Add structural and semantic regression coverage for repeated Closure references, nested control flow, generated serializer replay, and the Standard Library Scanner.

- Optimize CSV parsing and encoding through indexed byte-range scanning,
  deferred field materialization, reusable chunked accumulators, and
  early quoting detection, preserving incremental parsing semantics,
  callback lifecycle, and text adapter contracts.
- Extend CSV regression coverage for arbitrary feed partitions,
  Unicode, large fields, wide rows, array independence, callback
  lifecycle, and asynchronous text adapters.

- Optimized the Standard Library TOML parser and encoder entirely in Protos:
  - Eliminated redundant UTF-8 conversions through byte-range parsing.
  - Unified key recognition, string decoding and chunked collection builders.
  - Optimized arbitrary-precision integer parsing, decimal conversion,
    temporal fractions and canonical floating-point serialization.
  - Reduced intermediate allocations and repeated collection lookups.
  - Preserved semantic U+FEFF content and restricted document BOM handling
    to the document boundary.
  - Expanded TOML 1.0 and 1.1 conformance and regression coverage.

- **PERF062 — Markdown.** Replace per-scalar source records with dense Integer Arrays, retain explicit origins for synthetic characters, and streamline composite source ranges.
- Introduce chunked Array accumulation, deferred inline text materialization, lazy UTF-8 output buffers and direct range serialization.
- Optimize reference normalization, entity lookup, ASCII classification, HTML recognition and extended autolink scanning.
- Eliminate redundant child Array materialization while preserving public AST identity, Unicode scalar positions, CommonMark and GFM semantics, and resource limits.
- Extend regression coverage for source positions, Unicode, transformed text, references, block and inline parsing, resource limits and mutable AST isolation. No measured performance result is established by these changes.

- Optimize XML parsing, serialization, namespace processing and tree construction by eliminating redundant Unicode conversions, reducing intermediate allocations and using bounded collection accumulation and aggregate String concatenation.

- **PERF063 — Markdown.** Fuse contiguous source descriptors, avoid composite construction for single ranges, memoize the last located composite descriptor, read scalars and dense line data directly, and add bounded ASCII scalar and prefix searches over source ranges.
- Admit GFM text groups to extended autolink projection only when a raw `@`, `www.` or `http` spelling is present, keep original tokens when a group has no autolink, create the replacement sequence only at the first link, and project consecutive raw intervals as one slice.
- Admit text groups with a single pass that separately records whether mail and URL autolinks are possible, skipping mail or URL recognition entirely when its marker is absent.
- Classify each extended autolink candidate once and pass the known scalars to recognition, and reuse one domain-run analysis across all candidates whose domains start inside that run within a group.
- Extend contiguous ordinary raw text tokens instead of emitting one token per word or space, classify special ASCII scalars with a prepared table, and create the code-span index, link scan state and HTML failure memo on first use.
- Remove the per-backtick code-span index, share the opening run end, and copy unchanged code-span intervals directly.
- Reuse indentation records across block recognizers, select interrupting and opening block recognizers by the first significant scalar, stop list tightness checks once a list is loose, reuse finished child Arrays, and bound indented-code trailing blank lines without copying.
- Recognize table delimiter rows directly over source intervals and create cell fragment builders only for escaped pipes.
- Use dense Integer Arrays for link destination indexes, resolve empty bare destinations without an index, create title failure memos lazily, and skip reference lookup work when a document has no definitions.
- Prepare examined entity-name octets once per invocation in a lazily allocated cache, decode text by copying literal intervals, and write case folding directly into label keys.
- Prepare constant HTML terminators, search their first scalar directly, and avoid name materialization when no name-dependent HTML block category can apply.
- Return early from delimiter resolution in empty scopes, finalize block frames without children in a single visit, build extents only when positions are requested, and accumulate text-node extents as numeric endpoints.
- Extend regression coverage and add representative benchmark workloads. No measured performance result is established by these changes.

- Compare Complex numeric components through the exact real equality kernel without recursively expanding Complex dispatch, preserving cross-family equality and hashing.

- Read captured-receiver local indices through the existing indexed-access specializations without typed-local exception cycles, preserving exact indices, selected protocols and continuation behavior.

- Retain the current private source ArrayBuilder chunk and append position between sequential writes, preserving fixed-capacity chunks and fresh, exact-length materializations.

- Handle ASCII leads directly during private source UTF-8 traversal while preserving scalar lookahead, exact byte intervals and independent Unicode scalar coordinates.

- **PERF068.** Optimize the Protos-first Regex compiler and prioritized Thompson matcher through indexed chunk accumulators, numeric operation codes, reusable operation-local workspaces and generation-based state deduplication.
- Reduce character-set normalization costs, redundant UTF-8 processing, intermediate allocations and capture-array copying.
- Avoid unnecessary Match and capture String materialization during replacement and splitting, preserving Unicode scalar offsets, zero-width progression, capture semantics and Actor isolation.
- Extend Regex regression coverage. No Java or public API changes. No measured performance result is established.

- Scan source ASCII runs and comment bodies through predicate-derived tables and UTF-8 bytes, retaining exact scalar spans, lossless pieces, lexical diagnostics and resource limits while reusing fixed punctuation spellings.

- Cache the private source parser cursor's current token and kind through synchronized position changes, and admit matched control headers before scanning their elements.

- Reuse private source parser continuations and deliver trampoline values without wrapper closures; allocate unary builders and independent binary stacks only when their operators are present, preserving structural resource admission.

- Construct complete written Surface AST records directly and reuse their frozen literal-kind table across parser invocations, preserving exact fields, mutability, source spans and structural resource accounting.

- Stream packaged JVM validation output with incremental UTF-8 decoding while retaining complete captures, reap interrupted children, and preserve partial timeout output in valid JSON reports without replaying raw output in callers.

- Eliminate repeated Unicode table decoding during source library initialization by generating frozen Integer arrays directly from Unicode 17.0.0 data, preserving exact XID and NFC behavior.

- **PERF075.** Optimize the Protos-first SHA-256 implementation by deferring redundant 32-bit reductions, fusing message schedule generation with compression rounds, and consuming generated words directly.
- Replace division-based octet emission with shifts and masks and eliminate per-octet input copying through the existing optimized Latin1 encoding operations.
- Implement D291-A: compute SHA-256 over actual standard Bytes contents and length, independently of caller-defined slots, preserving exact domain admission and independent digest ownership.
- Extend regression coverage for high-bit binary inputs, padding boundaries, shadowed Bytes behavior and invalid structural facades. No Java production changes.

- Optimize Markdown ordinary inline text scanning and conservative GFM admission with descriptor-oriented source traversal, maximal whitespace-aware intervals, and direct raw-text projection.
- Prepare physical lines during shared UTF-8 decoding, reuse unchanged dense LF intervals and complete immutable source Strings, and construct flat line descriptors directly.
- Defer text buffers, small Array chunks, block-frame builders, and reference destination/title commitment; retain exact final-tree accounting and independent resource verification.
- Reduce repeated destination, marker, entity, code-span, table, autolink, delimiter, HTML, and Unicode-classification work. Add semantic, source-position, resource, and isolation regressions plus deterministic workload definitions; no measured speedup is claimed.

- Optimize the complete ordinary Protos `std:html` implementation without changing its behavior, public surface or resource accounting.
- Construction reuses the fresh frozen rest Array of a public constructor as the child Array when no attribute bag is present, copies only the remaining children after an attribute bag, and admits children with invariant parent properties computed once.
- Attribute admission uses one frozen global policy table shared by elements without specific attributes, prepared per-element descriptors with prepared opening and closing markup, single Map searches for private policies, early rejection of non-extension names, and direct ASCII validation of positive decimal metadata dimensions; construction no longer invokes a callback per attribute.
- Render-time preparation charges every entry exactly as before, excludes omitted false Boolean attributes from emission, and orders only the emitting entries: zero and one entries without sorting, two entries with one comparison, and larger collections retain ascending order, reverse strictly descending order in place, and otherwise use the standard sort.
- URI admission encodes the input once, classifies the HTTP(S) scheme once, validates host labels and the numeric final label in single scans, and skips the path percent-encoding scan when the input has no percent encoding; `std:uri` remains the single parse.
- Contextual escaping measures the exact escaped size by growing from the source size only at replacements, answers unchanged input as is after complete U+0000 screening, and materializes only changed fragments.
- Serialization emits prepared ASCII markup, accumulates admitted String fragments in bounded aggregate groups instead of a complete-document byte buffer, and recycles released traversal frames, while keeping every ordinary structural observation of nodes, child Arrays and attribute and limit Maps.
- Resource limits answer one frozen default snapshot when every captured value equals its default and keep their bounds directly in the per-render accounting state.
- Extend the `std:html` conformance tests and add deterministic `std:html` benchmark workloads under `protos/benchmarks/html`.

- Reuse the Test Tool invocation's existing Truffle Engine during logical Case discovery, preserving independent discovery state, source resolution and authority while avoiding redundant compilation of compatible executables.

- Fix Core bootstrap recognition of source-backed Closures whose physical execution plans were detached for standard Object publication. Keep the executable definition check observational and preserve language-owned projection.

- **PLAT084-C.** Adopt compatible Truffle Context sharing with language-owned executable roots, CallTargets, source caches, Closure projections, native wrappers and structured execution plans.
- Preserve independent Context, Process and Actor state, lexical captures, module instances, capabilities, cancellation and resource ownership.
- Extend internal Bytecode DSL specializations to compatible shared Contexts, preserving primitive arithmetic, indexed access, collection iteration, range construction, matching, hashing and dynamic method selection.
- Reconcile executable ownership with the approved platform architecture while preserving distinct Engine and incompatible-option boundaries.
- Add regression coverage for concurrent publication, executable identity, live storage, dispatch, ReturnHome, debugger observation, inspection authorization and independent structured execution.
- No new measured performance result is established by these changes.

- Add external project testing to the bundled Test Tool (TOOL017, D278-C1). `protos test --project PATH` selects one explicit package project (no ancestor search or repository fallback) with a valid `package.toml`, consistent `protos.lock` and a `tests.toml` descriptor (`test-manifest-version = 1`, a mandatory `default` group and named groups of canonical relative SOURCE paths). Packages are prepared through the existing Package Tool validation and verified local dependency materialization without installing or resolving anything new; test sources resolve as root-package SOURCE modules (`self:`, relative and locked `dep:` imports). New options `--group`, `--allow-timing`, `--fixtures` and `--show-output` compose with the existing `--file`, `--directory`, `--case`, `--list-cases`, `--jobs` and sharding. Every Case runs in a fresh Process and receives one ordinary frozen environment object with independent captured `stdout`/`stderr` streams, plus monotonic `timing` and a read-only fixture `filesystem` only when explicitly granted; CaseRefs derive from the package ID, source path and Test name only. `std:test/test` Tests now forward invocation arguments to their body. Official repository test behavior is unchanged.

- Report external project Test Tool progress in package-qualified, per-source groups with independent retained Case totals and outcomes (TOOL018). Preserve canonical project-relative source paths, selection, sharding, CaseRefs, listing output and official repository progress behavior.

- Execute Boolean equality internally when the selected behavior is canonical Object equality, using primitive Boolean comparison and preserving identity semantics for mixed operands.

- Admit large Integer operations through their actual delegation prototype in the existing specialized numeric selection, preserving source-method and dependent-operator checks.

- Reuse standard Any admission during structured caseOf recognition, producing its canonical true outcome internally while preserving ordinary invocation for custom matchers.

## 0.4.286-SNAPSHOT

- **PERF057.** Align independent Bytecode DSL builder oracles with generated lexical ranges: mark semantic locals and bind their generated range before local initialization or supplied-argument copying.
- Update identity, static Closure call, method-call convergence and factorial bytecode expectations to include `BindLexicalFrameRange` before parameter binding.

## 0.4.285-SNAPSHOT

- **PERF057.** Replace manually constructed lexical accessors during Bytecode DSL lowering with generated local ranges. Keep immutable semantic binding layouts separate from physical accessors, publish the physical range once per nonempty Closure root, and pass separate generated parameter and own-local ranges to context-observing inline callbacks while preserving prepared callback-plan reuse.
- Resolve declared local offsets in one pass over public Bytecode DSL metadata when creating a lexical frame view, reuse those offsets for cold reflective reads and writes, and resolve offsets once per candidate root during debugger cell-owner lookup. Preserve the original frame authority, native LOCAL clearing, shared CELL identity, dynamic bindings, lazy Context publication and inline activation detachment.
- Extend lexical, compact-call, physical-layout and inline-callback regressions for presence and guest null, removal and recreation, reparse and invocation isolation, preexisting Context identity, disjoint generated ranges and semantic ordinals. Add real debugger and instrumentation coverage of the first semantic RootTag before range publication and subsequent observation of established bindings.
- Extend the existing opt-in compilation-graph acquisition test with an identity-root target alongside the default run target, separate Tier 1 and Tier 2 acquisition, mandatory identity warmup, published-accessor identity checks and fresh BGV attribution. Graph acquisition does not establish elimination of publication calls, monitors or lexical range field accesses; inspection in After TruffleTier remains required.
- Update the accessor, range-operand, range-reachability, public Bytecode API and generated cached-dispatch BCI topology inventories for the new entry operation and inline operands without relaxing their guards. No measured performance result is established by these changes.

## 0.4.284-SNAPSHOT

- **PERF058.** Prepare standalone selected callback execution plans during compilation and retain them in a compiler-instance identity map across Bytecode DSL replay, removing semantic compilation and first-use synchronization from ordinary callback materialization.
- Keep Closure creation deferred with fresh semantic identity and capture by reference; preserve existing specialized operations, lexical root grouping, Closure ABI and Context ownership policy.
- Add focused regressions for preparation before execution, code reuse and escaping mutable captures, observable contexts, replay identity, nested preparation counts, specialized iteration and indexing, non-local returns, signaling, defaults and suspension. No measured performance result is established; AST retention through Truffle replay and reconstruction between Contexts remain unchanged.

## 0.4.283-SNAPSHOT

- **PERF056.** Compose nonterminal ordinary unary calls with indexed and numeric arguments through the existing specialized Bytecode DSL operations, preserving receiver-before-argument evaluation, effective method selection after argument completion, and continuation composition.
- Reuse completed indexed outcomes directly as expression and numeric operands; clear discarded indexed outcomes without loading them and retain primitive results when an ordinary unary call's result is discarded.
- Read standard Bytes octets directly as unsigned long carriers into the existing typed indexed outcome, retaining index validation, effective-selection guards and the observable octet cache.
- Add architecture and semantic regressions for nested/staged equivalence, mixed indexed representations, unsigned octets, Bytes copy loops, method redefinition, suspension without replay, and discarded effects and errors. No measured performance result is established by these source changes.

## 0.4.282-SNAPSHOT

- Add independent own-slot and inherited method-selection caches for Shape-backed Bytes receivers, reusing ordinary selection and binding while guarding exact parent identity and mutable owners.
- Extend Bytes dispatch regressions for shared Shapes, distinct parents, independent receiver storage, slot replacement and removal, argument-before-selection ordering, extracted methods, suspension and independent cache budgets across receiver families.
- Refresh the generated cached-dispatch BCI partial-evaluation topology baseline for Bytes method specializations, updated instruction lengths and the structured ErrorHandler operation, preserving strict rejection of risky and unknown transitions.
- Remove the explicit 256 MiB limit from the development container's `/tmp` tmpfs mount.

## 0.4.281-SNAPSHOT

- **PERF050.** Optimize existing isolated value-transfer representations across Actor, isolated parallel execution and detached execution: copy logical Bytes directly into independent storage and transfer primitive Arrays through distinct published generations sharing protected primitive backing with existing copy-on-write detachment.
- Copy primitive Vector and Integer Matrix backing directly into independently owned storage; allocate reference Array placeholders without intermediate collections, retaining recursive graph population, exact Matrix dimensions, rich-number materialization and the existing Matrix Float packing policy.
- Extend Java storage, graph, rejection and cross-Prelude regressions and Actor/Group conformance, including independent snapshots of a 65,536-octet payload. No measured performance result is established by these source changes.

## 0.4.280-SNAPSHOT

- **PERF054.** Replace the Protos-first JSON tree parser's per-octet token dispatch with complete-document cursor scanning, numeric container phases and an explicit linked container stack.
- Scan strings and literals directly from indexed UTF-8 bytes and accumulate exact number coefficients and exponents through ordinary Integer arithmetic, removing number-token buffers and their second traversal while retaining arbitrary precision and written fractional precision.
- Make binary-carry array chunk merging and collection iterative, preserving element identities and order, dynamic scalar and array constructor selection, ordered object members and decoded-name duplicate rejection; leave incremental event parsing unchanged.
- Extend the existing JSON conformance files with malformed-input, Unicode, exact-number, constructor-selection and fresh-identity coverage, mixed-object arrays around carry boundaries, deep mixed-container nesting and incremental round-trip equivalence across token chunk boundaries.

## 0.4.279-SNAPSHOT

- **LIB033-C.** Complete `std:io/files` with exclusive temporary file and directory creation using an explicit Entropy capability, one 128-bit hexadecimal name and one acquisition attempt, with retained acquisition custody, late-File cleanup and caller ownership after publication.
- Add `setTimes` with exact Integer epoch-nanosecond decomposition in Protos and direct admission to the existing File queue; reuse private capability recognition, resource commitment and cancellation without adding public Core selectors or a second lifecycle.
- Implement Linux descriptor-based timestamp mutation through `utimensat(fd, NULL, ...)`, followed by exact `fstat` readback; reject unsupported representation, precision or silent clamping without promising rollback after commitment.
- Add deterministic entropy and exact negative/large timestamp tests, acquisition and File-ordering cancellation coverage, descriptor-identity and native-backend regressions; complete the filesystem specification, guides and examples. The public module surfaces remain 21 file operations and eight Path utilities.

## 0.4.278-SNAPSHOT

- **LIB033-B.** Extend `std:io/files` with fourteen Protos-first confined file and tree operations: exact metadata and predicates, exclusive file and directory creation, streaming copies, planned tree copies, bounded removal and traversal, and portable glob matching.
- Reuse capability-local observation, acquisition and mutation flows through one private library bridge; add Linux confined metadata and exclusive directory creation, captured-filesystem observations and provider admission without public Core selectors or ambient filesystem fallback.
- Add source-level and backend conformance, custody, cancellation, namespace-race and confinement regressions, test ownership and validation-impact registration, and filesystem guides and examples.

## 0.4.277-SNAPSHOT

- **LIB033-A.** Add eight synchronous, authority-free `std:io/paths` utilities in Protos: component inspection, parent, name, extension, stem, join, portable relative-text parsing and formatting, preserving exact component spellings without host-native interpretation.
- Reuse the private Path kernel without adding public Core selectors; add admission, Unicode, opaque-component and round-trip conformance, repository ownership and validation-impact registration, guides and a runnable example.

## 0.4.276-SNAPSHOT

- Synchronize standard object protocol installation on the shared root object in compiler and execution integration test fixtures to serialize concurrent bootstrap mutations.

## 0.4.275-SNAPSHOT

- **GITHUB027.** Consolidate Native Image runtime-compilation inventory validation into the production O2 build, eliminating the separate reachability-only build from successful mandatory CI.
- Run the complete Native TLS JUnit selection using quick-build optimization in the existing compilerability runner, concurrently with the production Native Image build.
- Preserve all native regression tests, TLS coverage, strict compilation policies, failure diagnostics, offline Maven preparation and complete local validation targets.
- Extend the compilation detector, CI contract verifier and architecture regression tests to enforce the new validation topology.

## 0.4.274-SNAPSHOT

- **PERF053.** Run contextual control callbacks that own indexed-read-initialized bindings and contain further contextual controls inline in their method root: callback-owned initializers admit the non-contextual one-argument `at` read, the mixed-callback mutation proof admits literal callbacks of recognized contextual controls that the shared inline policy executes in the same root, descendant accesses to a callback's own bindings are admitted when the whole-tree analysis proves the same owner with direct access, and conditionals whose receiver is proven to produce the canonical Boolean treat their callbacks as inline positions. Escaping Closures, unproven bindings and context-observing shapes keep their genuine callbacks and cells.
- Lower prefix minus and zero-argument `negated` sends to a new `NumberNegative` Bytecode DSL operation that negates signed-64 and Float operands directly, completes `Long.MIN_VALUE` and large Integers through the exact subtraction kernel, and otherwise invokes the selected behavior through the existing method selection, nilary call and continuation machinery. The direct path requires the certified source-backed Integer or Float `negated` (the Prelude now also certifies Float negation) with frozen standard `-`/`*` selections under the caller and captured Preludes.
- Add captured-control inlining and numeric negation structural and semantic regressions, and baseline the new operation in the Bytecode API and generated BCI guards.

## 0.4.273-SNAPSHOT

- **LIB027.** Implement D274-C1 `std:io/commands` entirely in Protos: frozen reusable command descriptions (`command`) and ordered byte pipelines (`run`) over an explicitly supplied external-execution capability, started last to first, with borrowed stdin/stdout/per-stage stderr endpoints, bounded validated byte pumps, independent exit and initial stdin-close observation, an operation ledger, explicit `stop()`, guarded cleanup on cancellation and a frozen result (started, statuses, failures, cancelled operations, error, stopped, success). No shell, no inherited environment, no text conversion and no production Java changes.
- Add `spec/io/COMMANDS.md` (specification 0.1.525) and cross-reference it from `EXTERNAL_PROCESS.md`; add the I/O library guide section, guide chapter 11 text, tutorial `12-system-resources/09-external-commands.protos` and the `external-command`/`byte-pipeline` examples.
- Add command-library conformance (descriptions, admission, streaming, results, cancellation), JVM integration, custody, CLI and Native regressions, and register the `io/commands` test owner in repository test selection and validation impact.

## 0.4.272-SNAPSHOT

- **PERF052.** Rewrite `std:crypto/sha256` compression in ordinary Protos with scalar `while` loops, scalar chaining and working variables, one message schedule per digest and inline sigma/choose/majority bitwise expressions, removing the per-block schedule allocation, recursive block traversal and per-round helper closures while preserving validation, snapshot, padding, result ownership and digests.
- Admit the standard binary Integer `bitAnd`, `bitOr`, `bitXor`, `shiftLeft` and `shiftRight` as canonical Integer operations and lower them to a new `IntegerBitwise` Bytecode DSL operation that computes admitted signed-64 results directly (shift counts only in `[0, 63]`, left shifts guarded by an exact reverse-shift check), completes other standard operands with the exact kernels and invokes non-standard selected behavior through the existing numeric overload and continuation machinery; `bitNot` and the compact arithmetic builtin route are unchanged.
- Add SHA-256 binary padding-boundary and multi-block vectors, ownership tests, bitwise operator/message conformance, direct-operation architecture and suspension tests, and the opt-in `protos/benchmarks/crypto/Run.protos` diagnostic benchmark.

## 0.4.271-SNAPSHOT

- **DOC030.** Complete learning material for published features: add JSON, TOML, CSV, URI and I/O helper library guides; add tutorial chapters 15–18 (structured data, documents, source analysis, application libraries) and lessons for reflective slots, Set/IdentitySet, resolved imports, Timing deadline observation and command-line options; extend the return-home lesson with BUG048 method-send and extraction cases.
- Add cookbook examples for JSON, TOML, CSV and URI data, HTML social cards, Markdown previews, source highlighting and summaries, a resolved-import Actor and TCP abort; update guide chapters, library/tool guides, availability notes and tutorial/example indexes.

## 0.4.270-SNAPSHOT

- **I192.** Implement D273-C2-R1 safe social metadata admission in `std:html`: `meta` admits exactly `charset` alone, `name` with `content`, or `property` with `content`, adding the closed Open Graph vocabulary through `property` and the closed Twitter Card vocabulary through `name`, with exact `og:type`/`twitter:card` enumerations and canonical positive decimal String image dimensions validated without numeric conversion.
- Refactor the single HTML URI admission into one shared parse with absolute HTTP/HTTPS (`og:url`, `og:image`) and absolute HTTPS (`twitter:image`) profiles, preserving the existing URI policy, exact spelling, public exports, escaping, ordering, limits and failure behavior.
- Add `social-metadata.protos` and extend URI admission, serialization, limits and stress conformance; update `spec/semantics/HTML.md` (specification 0.1.524) and the HTML guide.

## 0.4.269-SNAPSHOT

- **BUG048.** Correct remaining internal fixtures that relied on method sends returning to the creator's home: indexed-operation, buffered and text reader/writer callback, Range inline, construct-protocol and residual call-graph tests now route non-local returns through an explicitly homed owner Closure.
- Add indexed-operation regressions proving that a `^` inside an `at:`/`atPut:`/`size` method returns to the indexing site, and update the final-conformance architecture witness for context-selected source compilation.

## 0.4.268-SNAPSHOT

- **BUG048.** Restore method return homes for factory-created Closure slots: an immediate method invocation always establishes its own effective return home (a fresh physical home, or the unobservable marker under a proven-unobservable root) instead of running under the home captured by the invocation that created the Closure; ordinary Closure invocation and method extraction keep the captured home.
- Make home selection, ownership, Task binding and non-local-return consumption role-aware across cold preparation, compact and published activations, the identity, shared-target, megamorphic and uncached dispatcher tiers, the raw method SEND specialization, named invocation and Task-owned entry, keying the identity cache on the B5 invocation role.
- Add Protos conformance regressions for factory-created methods and correct escaped-callback fixtures that relied on method sends returning to the creator's home; extend internal return-home, dispatcher-tier and lifecycle tests.

## 0.4.267-SNAPSHOT

- **I190-A.** Add an experimental, test-scoped Protos-native compiler frontend bootstrap: a private lazy compiler Context per owner bootstraps Core from a deterministic generated Java Surface AST seed, admitted only for exact trusted source identities with matching SHA-256, then recognizes sources with `std:source/parser` and projects guest records directly to inert Surface AST records for the existing canonicalization, lowering and Bytecode backend.
- Generate the seed with the Protos-written `SeedEmitter` and the maintainer-only direct-file entry under `protos/lib/source/internal/`, resolving exclusively through the existing Standard Library resolver; the production Java frontend remains authoritative.
- Add the human-executed `scripts/i190-a.py` launcher with separate focused, exhaustive, Native and poison acceptance phases, probe contract checking, bounded cancellation and isolation witnesses, and an isolated experimental Native profile.

## 0.4.266-SNAPSHOT

- **I191.** Promote the lossless source Lexer, Highlight and Parser from the first-party `protos-source` package into the Standard Library under the lowercase `std:source/lexer`, `std:source/highlight` and `std:source/parser` routes, removing the package manifest and lock.
- Establish `spec/semantics/SOURCE_ANALYSIS.md` as the normative owner, registering the module-local Error prototypes and preserving operations, schemas, limits and authority-free analysis.
- Relocate contract tests into conformance, whitebox and parser fidelity suites, update repository test ownership, validation impact, benchmarks, differential tests, scripts and documentation.

## 0.4.265-SNAPSHOT

- **BUG045.** Preserve Actor bootstrap custody across the termination cutover until deferred continuation cleanup is selected or custody is released.
- Account for deferred bootstrap cleanup before publishing the pending abandonment, preventing concurrent cleanup from overtaking domain accounting.
- Add deterministic scheduler and RootActor bootstrap regression tests covering both termination publication boundaries.
- Preserve taskless initialization exclusivity, continuation ownership and the prohibition of late READY publication without introducing new runtime infrastructure.

## 0.4.264-SNAPSHOT

- **I189.** Add the complete Protos-native language parser to the existing `protos-source` package, exporting `Parser.parse`, `ParseError` and `ParserLimitError` without replacing the production Java frontend.
- Preserve written Surface AST records, Unicode scalar spans, numeric spellings, decoded Strings, Groups, contextual forms and separate trailing bodies, with optional exact source and lexer-piece retention and no execution of analyzed source.
- Enforce inclusive structural record and depth budgets, including admission of pending enclosing records, through invocation-local accounting and continuation-based recognition without recursive host-stack growth.
- Add package contracts, strict batched Java-parser differential comparison with actual Boolean payloads and mandatory own-source acceptance, opt-in repository and Markdown corpus coverage, installed JVM/Native structural parity acceptance, benchmarks and documentation.

## 0.4.263-SNAPSHOT

- **BUG047.** Correct contextual return lookahead for complete mutation targets containing reserved member names or continuation newlines after DOT.
- Share member-name recognition between non-consuming lookahead and ordinary parsing, preserving balanced postfix chains, source spans, diagnostics and genuine non-local returns.
- Add structural parser regressions for assignment, slot creation, reserved members, continuation layout and malformed candidates.

## 0.4.262-SNAPSHOT

- **I181-A.** Implement the independently granted monotonic Timing capability (D269-F2 and D269-F2.1-B), with source-backed public operations, exact Integer nanosecond coordinates, one-shot timers and non-owning Future deadline observation.
- Select observation outcomes at the source Future's terminal transition, preserving value and Error identity, deadline precedence, cancellation isolation and Actor termination semantics.
- Bound retained registrations, reconcile notification installation and withdrawal, and establish a single temporal frontier for host revocation.
- Support explicit same-Process Actor.spawn provisioning, independent CLI and embedding authorization, and default-denied authority across imports, bundled tools and isolated parallel execution.
- Keep host scheduling and notification withdrawal outside Truffle partial evaluation without introducing an unconditional clock sample or publication allocation for ordinary Futures.
- Add deterministic lifecycle and concurrency regressions, CLI and embedding coverage, Native executable validation, documentation and examples.

## 0.4.261-SNAPSHOT

- **TOOL016.** Derive Test Tool Standard Library progress groups from canonical library ownership: mixed conformance sources present under `conformance/standard-library/<canonical-owner>` (for example `html`, `json`, `text`, `text/base64url`), replacing the `data-text-test` catch-all and the duplicated library directory table. TOML, Markdown and XML official subdivisions, HTTP per-source groups and Core groups are preserved; dedicated library labels must agree with the authoritative owner, and contradictory sources fail closed. Each source is classified once per assignment, and only library groups with retained Cases are shown. No production Java changes.
- `make check-all` now runs `make check` followed by `make test-smoke` instead of `make test-all`.

## 0.4.260-SNAPSHOT

- **I179.** Add the ordinary-Protos `std:html` Standard Library (D267-C1-R1): tag-specific and generic constructors over frozen structured nodes, one shared contextual escaping kernel, conservative URI admission over `std:uri`, a single iterative bounded serializer with resource checks before materialization, and `HtmlLimitError`, with conformance tests, guide, example, and Test Tool ownership, progress-group and validation-impact registration.
- Bind the omitted `render` limits to a private frozen empty Map: the runtime does not yet evaluate Map construction as a default argument expression.

## 0.4.259-SNAPSHOT

- **I185.** Add the first-party `protos-source` package (`protos/packages/source/`): a lossless Protos-native lexer (`Lexer.lex`) and presentation classifier (`Highlight.runs`) written entirely in Protos, with Unicode 17.0.0 XID properties, exact NFC validation, scalar positions, strict and recovering operation sharing one recognition, inclusive resource limits and package-local Error prototypes. No production Java changes.
- Generate the package's Unicode data carrier from the existing `unicode17.bin` with `tools/generate_unicode17_data.py --guest-carrier-from-binary` (byte-identical payload, unchanged binary format) and record it in `THIRD_PARTY_NOTICES.md`.
- Add package-local Protos contracts, a bounded single-run Java differential test against the existing Java lexer with an opt-in exhaustive corpus gate (`-Dprotos.sourceLexer.exhaustive=true`), exact-byte fidelity fixtures, a sectioned manual Unicode/corpus conformance script, an installed-distribution smoke script and lexer benchmarks.

## 0.4.258-SNAPSHOT

- **BUG044 (partial).** Reduce interpreter call stack overhead through typed direct calls, specialized invocation Task preparation and elimination of redundant direct-call cache parameters and bindings.
- Replace the TextReader initial-state operation with an existing constant-load instruction and reconcile the generated bytecode BCI partial-evaluation baseline.
- Preserve callable selection, invalidation, Caller and Task provenance, ReturnHome ownership and suspension semantics.
- Confirm synchronous host compilation (`-Xbatch`) as a temporary JVM workaround for deep recursive Closure calls without changing the stack budget, launcher defaults or regression workload. Keep BUG044 open pending a definitive resolution.

## 0.4.257-SNAPSHOT

- **I182-C.** Add the pinned W3C XML Conformance Test Suite as official XML conformance: 1983 provenance-recorded Tests projected into 33 generated Protos sources of at most 64 Tests, with a shared harness, classification overrides and catalog reconciliations.
- Add `tools/xml/` projection tooling (`inventory`, `generate`) with fail-closed archive, catalog and classification validation, plus its unit tests; move the shared XML fixtures under `official/suite`.
- Present XML progress as the ordinary `xml` group plus one `xml-official/<source>` subgroup per official source, without changing Case identity, scheduling, isolation or classification; document the grouping and the XML acceptance status.

## 0.4.256-SNAPSHOT

- **DIST028.** Adopt GraalVM Community and Truffle 25.6.5.1 with JDK 25.0.5.1 across Maven dependencies, development and CI images, portable distribution tooling and documentation.
- Remove redundant explicit nullable cache defaults from method-call specializations while retaining explicit node binding required by the existing static partial-evaluation guard.
- Pin the new CI image by digest and validate JVM and Native Image compatibility, guest Tier-2 compilation, FFM and Native TLS without changing compilerability gates or PE baselines.

## 0.4.255-SNAPSHOT

- **I187.** Replace CommandLine's private Java Array builder with invocation-local Protos occurrence buffers that grow geometrically and materialize exact-sized Arrays through the existing Array slice operation.
- Allocate positional occurrence Arrays at their known final size; remove the native builder facility and its bootstrap registration while preserving the public CommandLine API and parsing behavior.
- Add regressions for accumulation boundaries, repeatable short-option clusters, token provenance, frozen and independent results, failure isolation, parent/child scopes and absence of native-factory provisioning.

## 0.4.254-SNAPSHOT

- **I188.** Move Logging's exact binary64 shortest-decimal calculation into one private Protos source component shared by the text and JSON formatters, preserving their public behavior.
- Remove the Java decimal implementation and formatter bootstrap facilities; retain non-dispatch event recognition and the existing Regex Unicode and semantic-transfer boundaries.
- Compare the source implementation with an independent test-only decimal oracle and deterministic binary64 corpus; extend formatter boundary and hostile event-recognition coverage.

## 0.4.253-SNAPSHOT

- **I186.** Split TOML, JSON, Regex, CommandLine, FFI, URI and Array implementations into cohesive private Protos SOURCE components while retaining their canonical public module entry points and APIs.
- Preserve ordinary public-member selection, invocation-local parser and encoder state, private Actor-local runtime facilities, lazy FFI provider acquisition and existing isolated-parallel Array execution.
- Share JSON lexical and exact-number algorithms between the independent tree and event parsers; add regressions for public operation selection, temporal constructor selection, return behavior and private implementation boundaries.

## 0.4.252-SNAPSHOT

- **DIST027.** Remove automatic product test execution from distribution preparation and release candidate verification, including Native execution admission, exhaustive functional validation and portable smoke tests.
- Retain archive construction, identity and checksum verification, independent release-envelope verification and explicit publication authorization. Leave existing test entry points and CI unchanged.

## 0.4.251-SNAPSHOT

- **TOOL015.** Separate ordinary language and tooling validation from Standard Library test execution with `make test-protos-libs`, individual `make test-protos-lib LIB=...` selection, exhaustive `make test-all` and combined `make check-all` gates.
- Classify authoritative repository sources in ordinary Protos code and select validation scopes before logical discovery, preserving public unfiltered `protos test`, source ordering, CaseRefs, execution authorities and progress grouping.
- Route CI and publication validation through conservative impact selection, bind distributed plans and results to their repository scopes and candidate revisions, and report unselected libraries separately from successful execution.
- Require exhaustive functional validation for release candidates while reusing the verified portable archive for foreign-provider tests; retain independent Native Image and compilerability gates.
- Add ownership, scope, shard-evidence, aggregation and release regressions; separate focused public selection tests from repository-scope and large-listing integration tests, and update development documentation and validation policy.

## 0.4.250-SNAPSHOT

- **I183 / D266-D1.** Add the ordinary Protos `std:markdown` module with CommonMark 0.31.2 and the selected GFM extensions, fresh semantic trees, optional original scalar source spans and deterministic resource limits.
- Include pinned Unicode 17.0.0 and HTML5 entity data, reproducible offline data projection, retained upstream licenses, official conformance cases and focused AST, isolation, Unicode and resource-boundary tests.
- Add Markdown library documentation, a semantic-tree example and benchmark workloads; integrate official progress grouping and auxiliary test-source ownership.

## 0.4.249-SNAPSHOT

- **PERF044.** Preserve constant local accessors in arithmetic stores, update bytecode assertions and refresh PE baselines.
- Replay source commit `c0b9f7a86bae9fc5caa7c0d00fe9836bcc326f84` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.248-SNAPSHOT

- **PERF044.** Revert literal matching subject comparison and last-use local cleanup fusion.
- Replay source commit `02348764485eb5a4ef258e7c6fba0234d88fa74f` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.247-SNAPSHOT

- **PERF044.** Fuse literal matching subject comparison and last-use local cleanup.
- Replay source commit `6b7bbda9300c8ba1b1f93cf94ccafabb3d83fc3d` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.246-SNAPSHOT

- **PERF044.** Eliminate lexical storage shape guards and specialize captured environment selection by Closure identity.
- Replay source commit `5a6f24d345a95dcad91201eea17401464cf2fe05` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.245-SNAPSHOT

- **PERF044.** Optimize primitive matching, eliminate redundant bytecode operations and reduce lexical selection guards.
- Replay source commit `46b0e245cf995dd17d32669a239e2e11f26ccbf1` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.244-SNAPSHOT

- **PERF044.** Lower standard Integer case selection to primitive comparisons and inline actions.
- Replay source commit `22cc30d44ea422a70d0208f1773fe86f34055be2` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.243-SNAPSHOT

- **PERF044.** Use Object operands for numeric method selection and add regressions.
- Replay source commit `50b73c4ae549a509cf4be40e179d843e84408930` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.242-SNAPSHOT

- **PERF044.** Remove recursive Complex component identity and hashing dispatch.
- Replay source commit `b631d5fbca3fbc70b420acea583e18a1cec9fe5f` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.241-SNAPSHOT

- **PERF044.** Restore explicit node binding, isolate large Integer normalization behind a Truffle boundary and refresh PE baselines.
- Replay source commit `c916f522079301c68a4488d8aa16a7c8d56a7ba3` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.240-SNAPSHOT

- **PERF044.** Preserve independent method selection and source invocation specialization families.
- Replay source commit `caf4a470a8ed2ad6af09b5324dc8c7c7d88920ef` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.239-SNAPSHOT

- **PERF044.** Select methods by Shape, shared inherited and Prelude-bound represented selections and invoke selected bound source methods through the cached function dispatcher.
- Replay source commit `c32b647a6a4d52a6e236928f2d81028481ba251c` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.238-SNAPSHOT

- **PERF044.** Inline admitted selected caseOf action bodies and invoke other actions through fixed arities up to four captures.
- Replay source commit `61c2b2d84a52213019bb9ece0e01b8d24ef07f08` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.237-SNAPSHOT

- **PERF044.** Select standard Map key hash and equality directly and transport the inherited Prelude to Prelude-free source Closures, including from resumed callers.
- Replay source commit `64ff094929042b58b769f0db88e93db2cd526806` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.236-SNAPSHOT

- **PERF044.** Construct standard Map literals directly from the evaluated factory without a guest factory call.
- Replay source commit `016c912bccd56d13c8adec3ad952d370f12674fc` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.235-SNAPSHOT

- **PERF044.** Cache operator overload selection per selector and reject absent numeric prototype bindings in caseOf carrier admission.
- Replay source commit `c1a87742eafa6d580d2ab7718440e4c557673e5a` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.234-SNAPSHOT

- **PERF044.** Lower ordinary == to a direct numeric equality operation and send caseOf and standalone match matchers through the direct method send.
- Replay source commit `d8146a6aba0a5c1b02bbe0c2ef94061e370ceb4c` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.233-SNAPSHOT

- **PERF044.** Inline standard caseOf over Map tables into the enclosing bytecode root.
- Replay source commit `c6488cc8aa3e2a8e27988794e982774587da1401` with implementation-version metadata; preserve its source, tests and baseline content.

## 0.4.232-SNAPSHOT

- **I184 / D270-D / D270-D1-B.** Add explicit TCP transport retirement through the source-backed `TcpConnection.abort()` operation, including irreversible admission cutover and escalation of pending ordinary close.
- Preserve committed read and write outcomes, including successful completion of an already admitted final write attempt; reject further effect attempts and reconcile incomplete committed writes without rollback.
- Reuse the existing I/O lifecycle, directional flows, NIO poller and owner-domain completion infrastructure, preserving fresh follower Futures, recorded Error identity and safe physical release.
- Reject post-abort writes before copying their payload or reserving retention capacity. Preserve ordinary capacity admission on open connections.
- Extend deterministic lifecycle, concurrent retirement, poller termination, Actor custody, TLS and HTTP composition regressions.
- Add real TCP loopback conformance to Native Image validation, preserving existing HTTP Host shutdown policy and authority boundaries.

## 0.4.231-SNAPSHOT

- **I180-A / I180-B / D265-D.** Add source-backed `import.resolve(String)`, `import.isReference(value)` and `import(reference)` over authenticated, immutable resolved MODULE and SOURCE references; resolution does not initialize a module, and reference loading reuses the existing Actor-local cache and structured initialization path.
- Admit exact resolved targets in same-Process Actor bootstrap and initialization arguments through existing spawn delegation, preserving aliases, collection keys, destination-local module state and authority checks; ordinary Actor and GroupRef communication, isolated P transfer and unrelated cross-context transfer continue rejecting references.
- Accept resolved handler and factory module references in HTTP Host composition while preserving semantic String bindings, listener custody, Worker readiness, lifecycle and ordinary factory initialization-payload transfer.
- Extend module, package-authority, Actor, isolation and real HTTP regressions; cover direct SOURCE and private package MODULE targets with both Host construction variants through JVM and Native executable smoke fixtures, including explicit Network denial, exact 200/404 responses and repeated requests.
- Reconcile module, Actor and HTTP documentation, preserve independent String regressions and classify the auxiliary reference-initialization fixture for repository completeness.

## 0.4.230-SNAPSHOT

- **GITHUB026.** Distribute mandatory Protos suite validation across four independent CI runners using authoritative I178 Case sharding and two workers per runner.
- Publish revision-bound complete Case plans and shard execution evidence, preserving raw listings, terminal summaries and process exit status.
- Extend fail-closed CI aggregation to reconcile complete ordered CaseRef coverage, disjoint partitions and successful terminal completion counts.
- Extend workflow contract verification and orchestration regressions while preserving unsharded local validation and all existing mandatory lanes.

## 0.4.229-SNAPSHOT

- **BUG043.** Reconcile the Test Tool architectural regression with incremental Case listing emission, preserving validation-before-publication checks.

## 0.4.228-SNAPSHOT

- **BUG043.** Serialize `protos test --list-cases` incrementally through the existing JSON event writer so complete listings can exceed single-write standard-stream admission capacity.
- Await each event write and the final completion operation before writing the single trailing newline; preserve authoritative Case order and propagate output failures without retrying or closing the borrowed writer. Individual encoded scalars remain subject to output admission capacity.
- Add full-repository listing reconstruction from four ordered shards, large synthetic Unicode listing coverage, and ordered-write, completion and failure regressions; migrate existing exact listing assertions to the incremental emitter.

## 0.4.227-SNAPSHOT

- **I178-A / D264-B′.** Add deterministic distributed Test Tool sharding through paired `--shard-count` and `--shard-run` options, using exact positive ordinary Integers and global round-robin selection after source and exact CaseRef filters.
- Share retained logical Case projections between listing and execution; preserve complete discovery signatures, identity, authority, jobs semantics and existing scheduling, with successful empty shards and complete reference validation independent of shard membership.
- Parse Main options once, reuse encoded attached-form prefixes, and avoid partition arithmetic for absent sharding and explicit `1/1`, without production Java or runtime infrastructure changes.
- Add option, selection, public listing/execution/rejection and architecture regressions; document shard reproduction and expose independent Makefile shard count/index controls while preserving the unsharded default.

## 0.4.226-SNAPSHOT

- **GITHUB026.** Distribute mandatory CI across independent validation runners with deterministic Java test sharding and revision-bound coverage aggregation.
- Replace post-job Maven cache handling with a deterministic tracked-POM key, shared restore action and explicit non-blocking cache save.
- Add isolated CI diagnostics for cache storage and retrieval, repeated HTTP termination tests and individual Java test shards.
- Verify workflow contracts and preserve fail-closed validation and aggregation.

## 0.4.225-SNAPSHOT

- **BUG042.** Mark the private buffered-reader and lifecycle-release root result carriers as Truffle interop values so automatic root instrumentation can observe their completion without a host ClassCastException. The carriers export no guest members or operations.
- Restore the full APL Part 5 notice in the buffered-reader execution source.

## 0.4.224-SNAPSHOT

- **BUG041.** Correct external child custody completion ordering: host close reclamation now waits for the dependent stages already returned by the existing termination and transport-retirement callbacks, so success is reported only after the discharging callback finished registry removal and admission return.
- Remove the redundant host-side re-invocations of the supervisor and transport callbacks; a native termination whose runtime recording is still in progress is never escalated to forced termination. Guest wait observation, endpoint-release recording, custody refusal and retry are unchanged.
- Add deterministic custody regressions for blocked registry publication, held recording callbacks, pending endpoint release, exceptional transport retirement, independence of the native terminal observation from transport retirement, and single-invocation Process-level reclamation.

## 0.4.223-SNAPSHOT

- **I176 / D263-C.** Add contextual `match(subject) { key: action ... }` syntax as mandatory sugar for the ordinary `subject.caseOf(%{ ... })` send; a non-Closure action becomes an implicit parameterless Closure, explicit Closure actions are kept unchanged, and the canonical form is identical to explicit `caseOf` with no new canonical, bytecode or runtime machinery.
- Share the Map construction entry-table parser between `%{...}` and the contextual table; recognition requires a bare `match`, one non-spread argument and an attached `{`, so grouped, member, multi-argument and spread calls keep their ordinary meaning.
- Extend static references, definitions, hover, lint and document symbols; implicit actions are analyzed as deferred activations keyed by their stable table entry.
- Project contextual match header comments and shared Map table boundaries (empty table, before first entry, after last entry, either side of an entry colon) in the source layout, render them in the Protos formatter through the shared table renderer and comment accounting, and admit them in the Protos source-preservation comparator.
- Update the grammar (including the compact EBNF Map productions), language specification and matching semantics, and the matching, control-flow and source-style guides.
- Add parser, source-fact, canonicalization, static-analysis, source-layout, formatter, guest-preservation, LSP, protocol, suspension and suite-native conformance regressions.

## 0.4.222-SNAPSHOT

- **GITHUB026.** Route repository CI through canonical `make test`, retaining the separate compilerability and Native Image validation gates.
- Align toolchain verification and CI reconciliation tests with the canonical aggregate, reject duplicate Java/Protos lane execution, and clarify the bounded four-worker configuration.

## 0.4.221-SNAPSHOT

- **BUG040.** Preserve Map-entry and Object-item comments and significant blank lines through the shared sequence-boundary renderer.
- Track comment consumption by original attachment and restore consumption checkpoints when provisional renderings are discarded; reject admitted comments without a rendering operation.
- Add Protos source-preservation comparison for independent layout projections and expose preservesSource through the formatter module, retaining existing token and blank-line normalization exceptions.
- Extend formatter, source-layout and LSP regressions and add direct guest-policy coverage for ordered facts, structural paths, lossy candidates and malformed projections.
- The whole-document preservation acceptance gate remains unconnected; candidate reparsing and independent canonical equivalence are still required before production integration is complete.

## 0.4.220-SNAPSHOT

- **I174-G.** Integrated FFM R2 conformance and normative reconciliation.
- Reuse the complete public R1 regression through a checked temporary import adaptation in portable and Native CLI runners; retain specialized JVM custody diagnostics.
- Add Actor snapshot-transfer and capability-rejection coverage, Native memory without library acquisition, exact host-side C marker verification, installed SQLite regressions and fixture-bundling guards.
- Extend Python validator tests, reconcile stale Java and Protos public-surface guards, and relocate generic provider fixtures to preserve the direct-file directory limit.
- Reconcile FFI and SQLite guides and provider documentation with R2 bounded memory, projection, execution profiles and exact Native signature admission.

## 0.4.219-SNAPSHOT

- **I174-F.** Ordinary prototype snapshots and native aggregate writeback.
- Add readAs snapshots of exactly associated ordinary prototypes and writeFrom aggregate writeback through canonical ordinary reflection.
- Preserve normal construction, slot shadowing and delegation behavior; reject inaccessible or overridden reflective routes before native mutation instead of introducing privileged slot access.
- Extend nested snapshot, prototype identity, member-name collision, pointer-provenance and staged writeback regressions; reconcile the exact 42-member public FFI inventory.

## 0.4.218-SNAPSHOT

- **I174-E.** Explicit union selection and staged Map/Array projection.
- Add frozen unionArm declarations and explicit readFields/writeFields conversion between native aggregates and detached ordinary Maps and Arrays.
- Validate complete union-selection plans, input shapes, scalars, pointers and permissions before prepared native writes; preserve padding, unselected storage, custody and borrow epochs.
- Add nested aggregate, union, failure-atomicity and no-library projection coverage using the existing generic FFM transfer path.

## 0.4.217-SNAPSHOT

- **I174-D.** Aggregate-by-value calls and exact Native Image group admission.
- Support verified struct and union arguments, returns and output positions by value through the existing generic FFM provider.
- Copy admitted aggregate arguments for calls and publish aggregate results as independently owned native roots, preserving custody before fallible conversion.
- Register only the concrete required physical Native Image group signatures and add C fixtures, JVM/Native group coverage, cross-library ABI reuse and clean unregistered-signature regressions.

## 0.4.216-SNAPSHOT

- **I174-C.** Bounded native memory, typed views and explicit extent assertions.
- Add RootActor-owned native allocation roots, typed indexed regions, bounded byte slices, typed views, canonical C type queries and explicit trusted extent assertions.
- Retain bounds, alignment, permissions, session and source provenance through derived capabilities; retire allocation roots once and revoke descendants without advancing unrelated borrow epochs.
- Extend the existing foreign boundary and generic FFM backend with lazy session-context acquisition and prepared native-memory operations; add memory, pointer, no-library and Actor regressions.

## 0.4.215-SNAPSHOT

- **I174-B.** Typed native pointers and original-owner provenance.
- Add typed native pointer capabilities, nullable and borrowed pointer results and outputs, and addressOf for existing owned resources.
- Preserve pointee identity, session and original-owner provenance across independently authorized libraries; reject stale, incompatible and nontransferable capabilities before native entry.
- Add C pointer fixtures and JVM, RootActor and Native runner coverage without exposing Integer addresses or public pointer dereferencing.

## 0.4.214-SNAPSHOT

- **I174-A.** Fixed-width scalars, declarative layouts and RootActor native admission.
- Add exact fixed-width integer and f32 descriptors, declarative aggregate layouts and layout queries, prototype associations, and bindPreserving to the source-backed FFI module.
- Restrict native FFM acquisition to the RootActor while preserving inert std:ffi import, host-only library authorization, R1 custody and synchronous calls.
- Extend C fixtures, JVM coverage, Native scalar registration and distribution runners for scalar ABI, layout and Actor-authority conformance.

## 0.4.213-SNAPSHOT

- **PERF045.** Refresh the generated bytecode BCI PE baseline and align I115 numeric structure tests with producer-owned result locals.
- Update direct-addition and general-arithmetic structure expectations, refresh the generated-bytecode BCI PE baseline, and add bash-completion to the development container packages.

## 0.4.212-SNAPSHOT

- **PERF045.** Complete Array and Range construction in one producer and release Range operands before the internal loop.

## 0.4.211-SNAPSHOT

- **PERF045.** Reconcile Bytecode API PE baseline with numeric helper and diagnostic topology.

## 0.4.210-SNAPSHOT

- **PERF045.** Pass high-arity constant Array arguments through one prepared vector.

## 0.4.209-SNAPSHOT

- **PERF045.** Resolve FROZEN numeric admission selections and the Array prototype at specialization.

## 0.4.208-SNAPSHOT

- **PERF045.** Advance unit-step primitive Ranges without overflow checks.

## 0.4.207-SNAPSHOT

- **PERF045.** Create canonical Range slots through pre-canonicalized cached keys.

## 0.4.206-SNAPSHOT

- **PERF045.** Build canonical Ranges through cached slot creation and freeze nodes.

## 0.4.205-SNAPSHOT

- **PERF045.** Preserve assignment error provenance in fused numeric cell commits.

## 0.4.204-SNAPSHOT

- **PERF045.** Move captured numeric assignment writes into producers.

## 0.4.203-SNAPSHOT

- **PERF045.** Read captured indexed receivers and local indexes inside the indexed operation.

## 0.4.202-SNAPSHOT

- **PERF045.** Store completed numeric results into captured cells from their result local.

## 0.4.201-SNAPSHOT

- **PERF045.** Store numeric and indexed results in their producer operations.

## 0.4.200-SNAPSHOT

- **PERF045.** Restrict constant Array argument cleanup to the ordinary construction fallback.
- Clear staged constant Array arguments only after ordinary fallback invocation and continuation completion; add structural checks for fallback-local lifetime and cleanup.

## 0.4.199-SNAPSHOT

- **PERF045.** Consume completed indexed results directly in numeric operations and captured cell writes.
- Read and clear completed indexed outcomes once as consumer operands, avoiding intermediate local traffic while retaining guarded continuation composition and source locations.

## 0.4.198-SNAPSHOT

- **PERF045.** Read captured cells through constant locals and fuse continuation storage and classification.
- Use constant LocalAccessor operands for captured-cell reads and writes. Store indexed outcomes and classify continuations in one operation, with regression coverage for lexical authority and iteration.

## 0.4.197-SNAPSHOT

- **PERF045.** Restore constant local cursors for Array and Range iteration.
- Read iteration state through a constant cursor local instead of a separate operand load, and update Array and Range cursor structure regressions.

## 0.4.196-SNAPSHOT

- **PERF045.** Restore operand-based iteration and direct terminal expression returns.
- Pass iteration state as an operation operand and return direct terminal expressions from the stack; retain composed invocation handling for suspending expressions.

## 0.4.195-SNAPSHOT

- **PERF045.** Advance Array and Range iteration through local cursors and streamline terminal returns.
- Keep primitive and exact Range traversal, Array snapshot order, callback suspension and once-only advancement covered by iteration regressions. Refresh generated-bytecode and local-accessor baselines.

## 0.4.194-SNAPSHOT

- **I173 / D262-A.** Add ordinary reflective `Object.createSlot(name, value)` and `Object.updateSlot(name, value)` messages for runtime-computed semantic String slot names, including names that cannot be expressed as source identifiers. Creation requires an absent local slot on an open object; updating requires an existing writable local slot. Both return the exact supplied value, support ordinary named argument association, and never mutate delegation ancestors or perform implicit upsert.
- Implement both public behaviors as source-backed Core Closures in `Object.protos`, reusing the existing bootstrap and structural mutation authority through two private native primitives. Preserve static slot access, Bytecode DSL lowering, frame-native lexical bindings and captured-cell identity without introducing new production Java classes or storage mechanisms.
- Preserve live reflective mutation of execution contexts, lexical shadowing, removal and recreation, MODULE private/public separation, Actor transfer rules and read-only host interoperability.
- Extend guest and Java conformance coverage for reflection, lexical membership, named arguments, suspension, module initialization, shared Core publication and Actor transfer.
- Publish the corresponding normative contract in specification revision 0.1.508.

## 0.4.193-SNAPSHOT

- **I171 / I172 / PLAT068-R3.** Give Bytes, Vector and Matrix their primitive private storage.
  - **Bytes** now stores its octets in a growable `byte[]`; there is no list of element objects. Reads, snapshots, `each` and interop answer unsigned Integers 0..255.
  - `add` and `atPut` reject every non-octet value (including `null`, host objects, Booleans, Floats, Strings and Integers outside 0..255) at the Java boundary before mutating, and answer the exact argument.
  - Host producers (byte I/O, file and process streams, Entropy, text writer, encodings, HMAC, Argon2, TLS, embedding and catalog acquisition) copy their source arrays into new Bytes. Actor, P and detached transfers copy the octets into the already-memoized destination shell.
  - The structured Bytecode DSL `Bytes.each` path captures a `byte[]` snapshot and keeps its internal callback path.
- **Vector** stores `long[]` when every element is a signed-64 Integer, `double[]` when every element is a Float, and element references otherwise.
- **Matrix** adds non-empty `long[]` storage for signed-64 Integers to its existing R1/R2-Float states. Float packing stays lazy, and `readonlyPackedFloatsForRuntime` never casts Integer storage.
- Writing a Number that the active primitive storage cannot hold exactly generalizes Vector or Matrix to element references, keeping every other element, with no coercion.
- Actor and P transfer shells stay element references while they are being populated. Once every element is in place, they adopt their family's storage in place, without changing identity, aliasing, cycles, slots or state.
- Add regressions for physical storage, unsigned octets, failure atomicity, snapshot and buffer independence, Latin1 binary round trips, and Actor/P transfer of primitive, rich and descriptor payloads.
- Replace two tests that injected invalid octets into Bytes:
  - one now checks that the invalid octet is rejected;
  - the other is replaced by text-reader tests for an `IOError` when the source answers a non-Bytes value or empty Bytes.
- No specification, syntax or guest-visible behavior changes.

## 0.4.192-SNAPSHOT

- **I170 / PLAT077-A.** Integrate the existing generic Java 25 FFM provider into the standalone Native Image executable. `protos --allow-library sqlite3=libsqlite3.so.0 app.protos` now works with the installed Native `protos` alone: no JDK, GraalVM or provider JAR is needed, and the operating system supplies the library. The `native` Maven profile compiles `providers/ffm` into a Native-only `target/native-classes` staging directory, together with the application classes and the provider's service declaration. `target/classes` and the portable JAR stay free of the provider, and the provider package is initialized at run time. The provider is registered through the existing SPI only in the Native image and only when the host has authorized libraries for it. Without `--allow-library` nothing is registered, and authorization alone loads nothing: a library is loaded only when the program first imports its `ffi:<alias>`. On the portable JVM, `--allow-library` alone still registers no provider. `--foreign-provider-path` is a usage error on the Native executable. The Native executable links a finite set of 27 physical C signatures, registered identically in the provider and in the reachability metadata. The set covers every `std:sqlite` declaration and the FFM fixtures. Any other exact signature is refused with an ordinary `Error` before linking, so C is never entered; the JVM keeps full dynamic signature support. Native detection uses `ImageInfo.inImageRuntimeCode()`. `dist/build_ffm_provider.py` compiles the provider against `lib/protos.jar` plus the distribution's single Native Image SDK API JAR, a compile-time dependency only; no GraalVM class is packaged. Mark foreign stable-identity comparison and the `each` capability check as Truffle boundaries so runtime compilation does not reach provider-supplied values. Add Native smoke cases (SQLite memory, persistent reopen, TEXT/BLOB, two C fixtures, refusals, unsupported signature) and installed-distribution FFM checks: no bundled SQLite, no SQLite `DT_NEEDED`, default-off. Add the builder and validator Python tests, an inventory synchronization test and JVM no-implicit-provider regressions. Update the FFM, FFI, SQLite and CLI guides. No public `std:ffi`/`std:sqlite` API, specification or guest-visible type changes; no third-party C library is bundled or linked.

## 0.4.191-SNAPSHOT

- **I166 / D229-B1.** Implement explicit external OS execution. The default-off `--allow-execution` CLI option and the embedding `protos.AllowExecution` option grant only the initial application RootActor module's private `execution` slot; no other permission implies it, and it implies none. `execution.start(executable, arguments, environment, workingDirectory)` launches one program directly, without a shell, with exact arguments and the given `Map` as the whole environment. It returns a `ChildProcess` with `stdin()`, `stdout()`, `stderr()`, `wait()` and `terminate()`. Supported for files, `-e`, the REPL, `debug`, package/workspace `run` and RootActor services. Add the Core `execution` modules (`Execution`, `ChildProcess`, `ChildStdin`, `ChildOutput`, `ExitStatus`). Child stdin/stdout/stderr endpoints use bounded NIO pipes with backpressure, ordered writes, EOF independent of exit, and committed bytes kept when a read is cancelled. Child processes stay in Process custody until a confirmed native release and reap. Add the private Linux POSIX process provider (`ProtosPosixProcessHandler` with the `protos_posix_process` C library, built and packaged by the Linux Maven profile and initialized at run time in the Native image). Runtime-built Contexts decode `wait()` into a verified `ExitStatus`; embedder-built Contexts with an unverified provider fail `wait()` with `IOError`. Mark the native child release as a Truffle boundary so runtime compilation stops at the host I/O call. Add CLI, embedding, authority, launch, stream and custody regressions. Update the native boundary, I156 C-source and native init-policy guards for the I166 library, and make the close-after-write stream test accept both commit outcomes allowed by IO_CORE §8. Move the new files into `execution` subdirectories to respect the per-directory file limit. Update the CLI, embedding and Process I/O guides and add the `external-execution` example. On the Native executable, child launch is accepted but not yet verified.

## 0.4.190-SNAPSHOT

- **DOC026.** Reorganize the Programming Guide around a practical learning path, add a first-program walkthrough with expected output and exercises, and give each language chapter a task-oriented starting point. Remove project closure ledgers and historical validation reports from guide prose while retaining runtime limitations and pending specification boundaries.

- **LIB031 / D256-C1R.** Extend Protos-first `std:sqlite` with file-backed connections in `readOnly`, `readWrite` and default `readWriteCreate` modes, effective writable-mode admission, manual `begin`/`commit`/`rollback`, live `inTransaction` queries and native `busyTimeout` configuration. Preserve native resource custody and first-error cleanup without Java or Truffle changes. Extend deterministic failure models, missing-provider and unauthorized-library coverage; add seven external-provider scenarios for local transactions, reopen, read-only access, open modes, locking, SIGKILL recovery and the durable example, with separate process evidence and cleanup. Add the filename-driven `durable_demo` example and update library, example and FFM documentation. Record maintainer-reported distribution, 84/84 foreign-provider, focused lifecycle, static, integrated and native test PASS evidence. Prepare the exact public contract in `spec/semantics/SQLITE.md`, explicitly pending owner ratification and normative publication; D256 and LIB031 remain open. Retain the Linux x86-64 portable-JVM scope, explicit native authorization and distinction between process-termination recovery and physical power-loss durability.

## 0.4.189-SNAPSHOT

- **BUG039.** Make post-run Test Tool `INFRA` lines name a short, host-independent reason when the logical Case completion alone supports one: a Case outcome that cannot be copied into the Tool (`NonTransferableValue`), a failed Case rematerialization, or a cancelled Case execution. Other infrastructure failures keep the compact line; classification, exact Case references, completion order, progress output and exit codes are unchanged, and no host exception text or stack trace is printed. Independent host failures still surface only as a plain Error. Add non-transferable Case result and host-failure exactly-once regressions, extend the logical Case result projection test, and document FAIL versus INFRA in the Test Tool guide.

## 0.4.188-SNAPSHOT

- **I115.** Construct direct `Range(a, b)` and `InvertedRange(a, b)` calls internally and iterate canonical `Range.each`/`eachStep` with inline callbacks in an internal bytecode loop over signed-64 and arbitrary-precision bounds. Each step is admitted only by runtime identity proofs of the canonical factory, Range, Number equality and Object `parent`/`freeze` behaviors; aliased factories, shadowed bindings, named or spread arguments and custom receivers keep ordinary dispatch, and ordinary binary calls keep their direct shape. Preserve evaluation order, normalized Integer representations, callback contexts, non-local return, escape and nesting. Unify inline callback admission, extend Range, numeric `for`, Array iteration, virtual return-home and lowering regressions, and refresh the local-accessor and generated-bytecode BCI partial-evaluation baselines.

## 0.4.187-SNAPSHOT

- **I169 / D259-B2+A.** Implement the default-off host-authorized native library allowlist for the external FFM provider. Accept generic logical library aliases mapped to exact load names or absolute paths through immutable `library.<alias>` provider options and the repeatable `--allow-library` CLI option. Support direct file, expression, REPL, workspace/package `run`, RootActor services and DAP `debug` using the existing RuntimeHost and foreign provider infrastructure. Authorize each library before native resource acquisition, preserve Actor-local sessions, ABI R1, existing resource custody and ordinary Protos execution semantics, and keep bundled Tool commands and guest capabilities independent of native authorization. Extend CLI, embedding, package-run, DAP, FFM, SQLite and distribution regressions, including default denial and two independent native libraries; update the operational guides and examples. Explicitly document `TRUSTED_IN_PROCESS` risks without claiming native confinement.

## 0.4.186-SNAPSHOT

- **I115.** Cache captured Preludes by Closure identity, frozen lexical binding values and missing bindings in a nearer scope guarded by current storage and Shape. Skip redundant selection validity checks for frozen owners and profile indexed Array/Bytes error paths. Extend lexical selection, numeric and String operation, indexed operation and compact lowering regressions, and refresh the generated-bytecode BCI partial-evaluation baseline for the shorter indexed instructions.

## 0.4.185-SNAPSHOT

- **I115.** Cache constant primitive Array operands per site while each Array still receives a private copy, and make the Closure lexical frame layout compilation-final with an exploded name lookup. Read module bindings through a cached location only while its storage is still the context's current authority, otherwise fall back to the owner. Refresh the generated-bytecode BCI partial-evaluation baseline for the wider constant Array instructions and extend Array, lexical selection, lexical storage, compact lowering and compact callee regressions.

## 0.4.184-SNAPSHOT

- **I115.** Store Array generation length independently of its physical backing and write directly to admitted primitive storage after copy-on-write detachment. Preserve generic storage generalization, indexed protocol selection and published snapshots. Extend Array factory, primitive indexed-write, snapshot and bytecode-lowering regressions.

## 0.4.183-SNAPSHOT

- **I115.** Resolve eligible dynamic lexical reads and write targets directly from compact invocation state using the existing selector and physical frame layout. Preserve live binding membership, receiver lookup, later Context publication and write destinations selected before the right-hand side. Prepare lexical frame authority before value-consuming bytecode operations and extend compact invocation, lexical selection, lowering and Array factory regressions.

## 0.4.182-SNAPSHOT

- **I115.** Align the local-accessor partial-evaluation baseline and bytecode census expectations with validated-comparison control lowering, staged indexed operands and temporary release at last use.

## 0.4.181-SNAPSHOT

- **I115.** Release numeric, call and staged indexed temporaries at their last use. Make the carrier materialization flag a constant operand, update composed I/O execution sites and refresh the generated-bytecode BCI partial-evaluation baseline. Extend temporary-lifetime and instrumentation regressions.

## 0.4.180-SNAPSHOT

- **I115.** Skip the outer childResult clear when a fused indexed operation has already released it at its last use. Extend indexed Array/Bytes operations, numeric temporary handling and source-instrumentation regressions.

## 0.4.179-SNAPSHOT

- **I115.** Skip redundant canonical Boolean checks for validated comparisons in controls and stage direct indexed operands as Bytecode DSL stack values. Extend indexed-operation, Boolean-control and numeric-selection regressions.

## 0.4.178-SNAPSHOT

- **I162 / D252-C1.** Add ordinary standard `String.each`, `Vector.each` and `Matrix.each` through the existing resumable Bytecode DSL loop. Visit Unicode scalars with a forward String cursor and exact Numbers from one shallow Vector/Matrix snapshot, preserving row-major order, receiver identity, ordinary overrides and callback control flow. Cover synchronous Java entry, suspension, cancellation, Unicode sequences and traversal without guest access messages; update the specification, guides, tutorials and native-boundary inventory. Keep scalar materialization and snapshot preparation compatible with Native Image runtime-compilation analysis.

## 0.4.177-SNAPSHOT

- **I164.** Add default-off `--allow-resolver` authority for standalone SOURCE, expression, REPL, debug, workspace/package and SOURCE/MODULE service entries, independently of Network and other grants. Preserve Tool isolation, post-entry application arguments and existing overload defaults; retire undelivered Resolver capabilities on provisioning failure. Add deterministic CLI, lifecycle, isolation, package, DAP and Native regressions, update the authority guides and provide a manual Resolver-only example.

## 0.4.176-SNAPSHOT

- **I115.** Resolve rematerialized Closure module bindings beyond the reparsed tree and refresh the generated-bytecode BCI partial-evaluation baseline.

## 0.4.175-SNAPSHOT

- **I115.** Lower canonical Bubble Sort controls without auxiliary roots and activate standard loop Closures through a direct selected-body operation. Extend binding analysis, contextual-activation and control regressions, add the Bubble Sort benchmark, and refresh the generated-bytecode BCI partial-evaluation baseline.

## 0.4.174-SNAPSHOT

- **I115.** Add primitive Float and Boolean Array storage, typed constant construction and indexed access. Store the bytecode index only on generic attribute reads and extend Array construction and iteration regressions.

## 0.4.173-SNAPSHOT

- **I115.** Remove redundant Array and Bytes authority checks, recover indexed-operation Activations behind the cold boundary, and cache inherited attribute reads. Extend indexed-operation, lexical-context and numeric-continuation regressions.

## 0.4.172-SNAPSHOT

- **I115.** Construct standard Arrays through admitted Bytecode DSL operations and keep indexed Error signaling cold. Extend Array construction, indexed-operation and numeric-continuation regressions.

## 0.4.171-SNAPSHOT

- **I115.** Keep standard Array and Bytes indexed selection caches eligible alongside generic receivers, move indexed Error signaling and Array snapshot detachment behind cold boundaries, and access normalized Array storage after admission. Add indexed-operation, iteration and numeric-continuation regressions.

## 0.4.170-SNAPSHOT

- **I168.** Language-server Definition navigates bare-name reads and assignment targets inside Closures and callbacks, however they are invoked, to their lexical declarations, including slots created earlier in the body of an object under construction. Closures and nested objects created in an object body skip that object and continue from the genuine context of the construction. Lexical navigation is a target, not an exact-origin proof; Hover, Completion and References keep using exact proofs only. F12 also accepts the cursor at the end of a reference.

## 0.4.169-SNAPSHOT

- **I115.** Release lowering-created invocation temporaries (call outcome, resume value, staged callable, receiver, arguments, argument vector, conditional receiver and callback value) with `clear.local` once each invocation and its continuation composition complete, binding consumed results as stack values. Disable materialized local accesses in the Bytecode DSL configuration and refresh the generated-bytecode BCI partial-evaluation baseline. Add scratch-release continuation regressions and a suspending conditional-branch case to the saturated unary PIC Task test.

## 0.4.168-SNAPSHOT

- **I115.** Profile published-Activation, Closure-header, caller-Activation and suspension presence with InlinedConditionProfiles in cached and shared call dispatch and invocation Task preparation. Update deferred-caller regressions for the new profile parameters. Remove the factorial/Fibonacci graph-budget Makefile target.

## 0.4.167-SNAPSHOT

- **I168.** Prove language-server Definition for local slots, Closures stored in slots, assignment targets and own members of bare object literals. Member writes or creations on the current context, `this` or an unproven receiver conservatively invalidate proven facts; References keeps inverting only proven definitions. Workspace Symbols tests read either response variant.

## 0.4.166-SNAPSHOT

- **I115.** Refresh the generated-bytecode BCI partial-evaluation baseline and the profile-specialized epilogue expectation after removing boolean boxing elimination. Add the factorial/Fibonacci graph-budget reporting tool.

## 0.4.165-SNAPSHOT

- **I115.** Remove boolean from Bytecode DSL boxing elimination. Add primitive-comparison control regressions and update the Native generated-structure policy expectations.

## 0.4.164-SNAPSHOT

- **I115.** Profile explicit Task presence in admitted compact headers and thread that profile through direct invocation paths. Update deferred-caller home-invocation calls and extend unary dispatch regressions.

## 0.4.163-SNAPSHOT

- **I115.** Force-quicken cached global reads and use fallback specializations for generic numeric and rich-comparison paths. Add the factorial/Fibonacci graph-budget Makefile target and extend lexical, method-call and numeric regressions.

## 0.4.162-SNAPSHOT

- **I115.** Retire the cached CallContext node. Prepare invocation headers and Task transport inline in call dispatch using an InlinedConditionProfile, with deferred-caller regressions.

## 0.4.161-SNAPSHOT

- **I115.** Prefer an explicitly supplied caller Activation over the current frame when preparing invocation Task transport and caller identity. Add deferred-caller and unary-cache regressions.

## 0.4.160-SNAPSHOT

- **I115.** Remove redundant storage and getter checks from shape-specialized call selection. Add Closure call-dispatch regressions for selection changes, direct calls and factorial control inlining.

## 0.4.159-SNAPSHOT

- **I115.** Resolve call-slot getters through node-local static helpers instead of ImportStatic in call dispatch nodes. Retain ordinary call selection and add dispatch admission and unary-cache regressions; update the generated-bytecode baseline.

## 0.4.158-SNAPSHOT

- **BUG038.** Synchronize the RootActor-failure and Host-abort HTTP hosting integration tests with the observable termination events (`failing` plus Process termination caused by the RootActor failure, and `host abort`) before requiring connection EOF, so the socket read timeout no longer measures unbounded asynchronous dispatch and termination latency. The tests still require every admitted connection to be retired; no timeout is relaxed and no production code changes.

## 0.4.157-SNAPSHOT

- **BUG037.** Admit inline callbacks that reach an outer Closure binding the physical parent already transports as a free cell, and keep those cells as cells when the custom-selection branch of the same site creates the callback as a genuine Closure. Complete a logical Case's Future when its host worker fails with a stack overflow instead of stranding the Test Tool. Extend boolean inline-callback regressions (carried cells, non-local return home on boolean and custom paths) and logical-case facility regressions.

## 0.4.156-SNAPSHOT

- **I115.** Remove the migration-only semantic performance gate (Makefile targets `semantic-performance-gate`, `i115-performance-baseline`, `i115-performance-probe` and `test-semantic-performance-gate`, `tools/i115_semantic_performance_gate.py`, `tools/i115_gate_java/`, `tools/baselines/` and their `tools/tests` suites) and the I115 compiler-graph diagnostics (`tools/i115_q_graph_capture.py`, `tools/i115_tier1_run_graph.sh`, `tools/i115_tier2_run_graph.sh` and their opt-in tests). Remove the temporary `I115_NATIVE_TERM_DIAG` Process termination diagnostic. Drop issue identifiers from product-code names: Bytecode lowering constant-folding and direct-unary helpers, free-cell and inline-callback local-name prefixes, and the experimental trace property (now `protos.experimental.trace`).

## 0.4.155-SNAPSHOT

- **I115.** Require Native guest Tier-2 JIT in `native-test.sh`: both the Bytecode DSL root and the builtin-call root must reach a successful Tier-2 compilation with no opt, compilation, FrameWithoutBoxing or fallback-runtime failures (supersedes the PLAT045 interpreter-only probe). Initialize the test-only shared Polyglot context owner `ProtosTestExecutionSupport` at image run time in the `native-tls-tests` profile so the JUnit image no longer retains a builder-created Engine, Context or thread. Update the Native profile static regression.

## 0.4.154-SNAPSHOT

- **I115.** Replace collection-copy snapshots in Future terminal transitions, I/O lifecycle close cutover and publication, and Actor termination cancellation with typed array snapshots taken under the existing monitors, removing JDK collection factories from Native Image compilation paths. Extend Future observer, I/O close cutover and follower, multi-waiter resumption and multi-task Actor termination regressions.

## 0.4.153-SNAPSHOT

- **I115.** Clear composed-sequence scratch, discarded-prefix sink and completed-store locals after their last use in Bytecode lowering. Add while-loop conformance tests (results, binding/transfer, suspension/cancellation), extend while inline-callback, while-once census and compact-boolean while regressions, and verify a real host-entry suspension in the suspending selected-addition test.

## 0.4.152-SNAPSHOT

- **I115.** Align inline-callback stack-depth, Native fallback-runtime and buffered-argument boundary test oracles with current lowering and packaging, and update Makefile runtime selection.

## 0.4.151-SNAPSHOT

- **I115.** Use typed StableAssociation array snapshots for Map.match to remove polymorphic collection dispatch from Native Image compilation paths. Update map matching and physical-index regressions.

## 0.4.150-SNAPSHOT

- **I115.** Pass lexical environments to Prelude activations and replace hashed filesystem custody and list snapshots in Native Image paths. Extend Prelude, filesystem, map and I/O release regressions.

## 0.4.149-SNAPSHOT

- **I115.** Bound logical-case facility shutdown in cancellation coverage and refine TextWriter, TextReader and test logical-case Native Image compilation paths.

## 0.4.148-SNAPSHOT

- **I115.** Snapshot TCP listener selection keys into an array, refine async facility and TextWriter paths, and assert the exact target-close error in regressions.

## 0.4.147-SNAPSHOT

- **I115.** Pass array-backed supplied arguments to taskEntry in deferred-caller and unary direct-call convergence tests.

## 0.4.146-SNAPSHOT

- **I115.** Mark nilary, binary, ternary and quaternary direct-call cache parameters exclusive to satisfy Truffle DSL cache ownership.

## 0.4.145-SNAPSHOT

- **I115.** Use array-backed BufferedWriter arguments and remove hashed outstanding-operation removal from process logical-case execution. Extend transfer-accounting and facility regressions.

## 0.4.144-SNAPSHOT

- **I115.** Resolve Native Image compilation paths in interop member names, Actor termination and text I/O. Extend transfer-accounting, termination, interop and gate regression coverage.

## 0.4.143-SNAPSHOT

- **I115.** Replace generic list copies with exact-size array snapshots in C-prime I/O, Actor routing, dynamic control and runtime paths. Refine Closure invocation and Native Image initialization configuration.

## 0.4.142-SNAPSHOT

- **I115.** Add Truffle boundaries for Closure host-context entry and source compilation, extend host-entry regressions, and update the generated-bytecode baseline.

## 0.4.141-SNAPSHOT

- **I115.** Add native-analysis and native-analysis-graph Maven profiles for strict runtime-compilation inventory and diagnostic call-tree analysis without producing an executable.

## 0.4.140-SNAPSHOT

- **I115.** Add the Native Image runtime-compilation gate with separate detector, GraalVM analysis, inventory and policy results, Makefile integration and gate regression coverage.

## 0.4.139-SNAPSHOT

- **I115.** Add Truffle boundaries for Actor I/O cleanup completion and buffered byte-I/O argument lists, with corresponding generated-structure policy checks.

## 0.4.138-SNAPSHOT

- **I115.** Replace generic structured-call classification with concrete operations. Refine password KDF cleanup, dynamic control state, identity-map snapshots and text-reader paths, and update regression oracles.

## 0.4.137-SNAPSHOT

- **I115.** Bound Resolver shutdown regressions with preemptive timeouts and worker joins. Refine Actor-domain, I/O lifecycle, lexical-authority and indexed-snapshot paths with targeted regressions.

## 0.4.136-SNAPSHOT

- **I115.** Isolate password custody, foreign handles, entropy, Actor scheduling and completion-thread operations behind Truffle boundaries. Keep indexed snapshot generation checks aligned.

## 0.4.135-SNAPSHOT

- **I115.** Refine prepared-call argument handling, identity-map snapshots and numeric hash keys, and isolate additional host I/O operations from compilation. Add named-argument, snapshot and transfer-accounting regressions.

## 0.4.134-SNAPSHOT

- **I115.** Refactor Truffle invocation and structured execution, use indexed collection snapshots, and enable the optimizing Truffle runtime in Native Image packaging. Update lowering and embedding regression coverage.

## 0.4.133-SNAPSHOT

- **I115 — Explicit Truffle DSL contracts.** Operations declare bytecode-index storage, stable guards declare idempotence, and inlining-target binds and cache-sharing declarations follow DSL conventions. The generated-bytecode baseline includes shared-plan unary dispatch. Default Java test parallelism is reduced from eight jobs to six.

## 0.4.132-SNAPSHOT

- **I115 — Task transport elision for proven Task-free callees.** Lowering records a conservative effective-root proof that a body cannot observe a Task. Direct calls omit Task transport only while that proof and invocation guards hold; unproven calls retain ordinary inheritance. Added proof, direct-header, shared-target and deferred-caller regressions.

## 0.4.131-SNAPSHOT

- **I115 — Specialized Closure creation and host entry.** Closure creation specializes admitted frame shapes, and zero-argument host entries cache adapter identity while retaining shared dispatch, RootActor admission and suspension handling. Root `call` mutation continues to invalidate canonical selection assumptions. Added host-entry, dispatch and Closure-creation regressions.

## 0.4.130-SNAPSHOT

- **I115 — Shared-plan unary call caching.** After the Closure-identity cache saturates, unary source calls cache shared prepared execution plans while reading captures and return homes from the current Closure. Deferred and Context-local plans retain general dispatch. Added shared-target, captured-home and cache-convergence regressions.

## 0.4.129-SNAPSHOT

- **I115 — Proven non-suspending direct calls.** Cached direct Closure calls use the effective root's immutable non-suspension proof to omit outcome classification, retaining the suspension path for unproven bodies. Closure creation reads the admitted creator Prelude without redundant recovery. Added continuation, terminal-send, direct-header and deferred-caller regressions.

## 0.4.128-SNAPSHOT

- **I115 — Unified guarded invocation sites.** Direct and indirect Closure dispatch now share one guarded call site per path while preserving owned and captured return-home control transfers. Added dispatch admission and unary-cache regressions; the opt-in Tier 2 graph diagnostic reports remaining invocations and enables inlining traces.

## 0.4.127-SNAPSHOT

- **I115 — Fused numeric operations with internal selection and overloaded dispatch.**
  - Lowering: every numeric operator send (`+`, `-`, `*`, `/`, `div`, `mod`, `<`, `<=`, `>`, `>=`) is one fused operation. The separate `IsStandardNumericSelection` guard and the `GetMethod`/`CallUnaryMethod` fallback are no longer emitted. The operation selects the behavior once both operands are evaluated (D237), runs the standard behavior internally, and otherwise invokes the selected method. Its result is composed with the shared continuation loop, so a resumption never re-evaluates the operands or repeats the invocation. An ordering result must be a canonical Boolean. A root's final numeric send with direct operands may use the terminal transport.
  - Numeric nodes: `NumberAdd`, `NumberSubtract`, `NumberMultiply`, `NumberDivide` and `RichCompareLt/Le/Gt/Ge` keep their `long`/`double` primitive specializations. Their generic specialization classifies the selection through the new `ProtosNumericSelectionNode` and dispatches a nonstandard selection through the new `ProtosNumericOverloadNode`. Their `doGeneric` binds its node explicitly (`@Bind("$node")`).
  - Selection: `ProtosNumericSelectionNode` caches per selector, Prelude identity and selection origin. `long` and `double` receivers have typed entries that resolve the Prelude's FROZEN `SmallInteger`/`Float` binding when the entry is installed. A fully FROZEN chain caches its classification. A mutable chain is guarded by the structural selection and by the selected location's final-value assumption. When the running compact invocation's own Closure captured its Prelude, it is read from the Closure (`ProtosFrameArguments.capturedClosurePreludeOrNull`) without the general Prelude resolution; a published activation or a Closure without a captured Prelude falls back to the general entries, keeping caller inheritance.
  - Observable change for tooling: with an attached debugger, a numeric operator site no longer carries a `CallTag`, since no separate send is emitted for it.
  - Gates: `tools/java_bytecode_api_pe_baseline.json` records the eight proven `BytecodeNode.get` sites of the fused `doGeneric` specializations. `tools/java_generated_bytecode_bci_pe_baseline.json` follows the larger encoding of the numeric instructions.
  - Tests: new `ProtosI115NumericOverloadContinuationTest`, `ProtosI115DirectAdditionStructureExperimentTest` and `ProtosI115Tier1RunGraphTest` (also reports `I115_TIER1_PRELUDE_FIELD_LOADS`), plus `tools/i115_tier1_run_graph.sh`. `ProtosPerf040E1NumericOperationReconciliationTest` and `ProtosI115StringAdditionTest` add Prelude alternation across Closures and operators, retroactive-freezing checks, and exact counts of invocations of a redefined `+`. The structural lowering tests now expect fused numeric sites with no separate guard, fallback send or `CallTag`.

## 0.4.126-SNAPSHOT

- **I167 — Protos-first module import promoted to production (PLAT075).**
  - Core: `import.call` is now the source-backed Closure of `protos/lib/core/import.protos` in every Prelude. It admits exact semantic Strings via `String.recognizes`, then resolves, performs an authorized Actor-local cache lookup, and on a miss calls `begin` and the structured `execute` of a private bootstrap-local bridge. The bridge is never a Prelude binding or a slot of `import`; `import` stays a frozen Core object with only `call`.
  - Bootstrap: `ProtosCoreBootstrap` creates the Process `ProtosModuleRuntime` before loading `import.protos`, installs the private bridge, validates and freezes the source-created facility without replacing `call`, and binds the runtime once to the Prelude's private association (`ProtosPrelude.bindModuleRuntimeForRuntime`). The experimental bootstrap seam and the `sourceBackedImportPolicy` mode were removed.
  - Import protocol: removed the native `StandardImportBody` and its recognition helpers (`runtimeForImplementation`, `selectedRuntimeForBytecodeIntrinsic`). The bridge keeps opaque single-use tokens with runtime, Actor, execution-domain and Task checks; `begin` inserts no record, and the claimed `execute` inserts INITIALIZING immediately before source initialization or FOREIGN acquisition. The only import specialization is exact post-selection recognition of the private `execute` implementation, which runs through the existing C-prime module-initialization child.
  - Module runtime: removed the obsolete native-policy entry points `prepareBytecodeImport`, `prepareBytecodeImportForTask`, `prepareBytecodeImportWithTask` and `importModule`. Shared preparation, authorization-before-cache, MODULE/SOURCE frames, FOREIGN acquisition, internal host loading and exact-record eviction are unchanged.
  - Tests: `ProtosPlat075ProtosFirstImportFeasibilityTest` now exercises the production bootstrap; `ProtosModuleRuntimeTest` and `ProtosCoreNativeBoundaryArchitectureTest` require a source-backed `import.call` (the import protocol now provides the four private bridge Closures); `module-source-separation.protos` adds cases for non-String specifiers, String impostors, local `import` shadowing and repeated canonical identity.

## 0.4.125-SNAPSHOT

- **I115 — Task-presence profiling on direct Closure calls and verified recompilation in the semantic performance gate.**
  - Calls: `prepareInvocationTask` profiles whether an inherited Task is present with an `InlinedConditionProfile`, threaded through `invokeUnobservableHome`, `invokeCapturedHome` and the direct/indirect invoke nodes of `ProtosFunctionCallDispatchers`, `ProtosCallUnaryMethodNode` and `ProtosExperimentalCallBinaryMethodNode`. Task inheritance and caller provenance are unchanged.
  - Gate: `tools/i115_semantic_performance_gate.py` `parse_trace` now accepts a recompilation of a root at the requested tier only when the trace proves the same physical CallTarget was invalidated (`opt deopt … |Invalidated true|`) between the two compilations, with no intervening same-tier compilation. The latest compilation is measured; replaced compilations are kept as `invalidated_compilations` provenance. A recompilation on another CallTarget (`RECOMPILATION_TARGET_AMBIGUOUS`), without verified invalidation (`RECOMPILATION_UNVERIFIED`), or an invalidated latest compilation (`LATEST_COMPILATION_INVALIDATED`) fails the gate.
  - Tests: `tools/tests/test_i115_local_gate.py` adds coverage for verified, cross-target, unverified, tier-interleaved and invalidated-latest recompilations; the baseline-mapping and probe-build gate tests follow the revision-keyed baseline tier counts.

## 0.4.124-SNAPSHOT

- **PERF040 — Residual lexical lookup retirement and standard numeric selection caching.**
  - Lexical lookup: removed `ProtosLexicalFallback`, the second String-keyed implementation of bare-name read and write-target selection. `ProtosLexicalSelectionNode` (Bytecode DSL) is the only runtime implementation; the debugger scope dropped its unused import. No behavior change.
  - Lowering: `I115InlineStoragePlan` renamed `CanonicalInlineStoragePlan` (nominal only; capture analysis, materialization and `BytecodeLocal`/`CELL` selection unchanged).
  - Numeric selection: `ProtosValueLookup.StructuralSelection` gains `allOwnersFrozen()`, and its `isValid()` Shape guard is `@NonIdempotent`. The `cached` specialization of `IsStandardNumericSelection` caches the standard classification only when every object of the selected chain is FROZEN; a chain that is not fully FROZEN still reads and classifies the selected behavior on every execution. Prelude and prototype identity and Shape validity still guard the cache, and the Prelude read is `@NonIdempotent`. `NumberAdd`, operand evaluation order and the generic route are unchanged.
  - Tests: `ProtosExecutionContextTest` moved and rewritten as `ProtosLexicalSelectionNodeTest`, exercising the generated selection node for reads, write targets assigned through `assignResolvedLexicalTarget`, and `SlotNotFound` Errors. The tests that used the removed helper now use the selection node or direct binding reads. `ProtosPerf040E1NumericOperationReconciliationTest` adds coverage for repeated standard `+`, mutable-prototype value and structural changes, Prelude isolation, overflow continuity, alternating numeric domains, and propagation of nonstandard selections and Errors.
  - Performance: the effect on the `primitive-integer-add` benchmark is not yet established by published benchmark results.

## 0.4.123-SNAPSHOT

- **I115 — Task failure containment, P capture isolation, package reorganization and source cleanup.**
  - Tasks: an unexpected Java `RuntimeException`/`Error` raised while a Task resumes no longer strands it. The Task is terminalized fail-closed: it is detached from its wait/capture dependencies, structured children are cancelled and drained before the parent publishes `FAILED`, the owning Actor is failed through its existing fatal-failure authority, and the original Throwable is rethrown to the host caller with any cleanup failures attached as suppressed exceptions. A pending Future of such a Task is cancelled instead of receiving a fabricated guest Error.
  - Parallel (P) projections no longer share the source Actor's captured lexical cells. A projection keeps the captured-cell layout but every cell is a fresh discarded placeholder: proven-present reads signal `SlotNotFound`, checked reads continue lexical lookup in the new P root, and a direct store to a discarded cell signals the uninitialized-cell error. This closes the previously recorded I115 divergence in `ProtosClosureValue`.
  - Lowering: a lexical lookup or assignment whose access is `SELECTED` (a Context may hold a nearer dynamic binding) is no longer treated as a transported free cell, so captured assignment and Array construction observe a dynamic Context shadow. Root-level Closure definitions are created by the new `CreateDiscardedModuleBinding` operation. Terminal nilary and two-argument calls use `CallNilaryMethod` and `CallBinaryMethod`. The constant long-array lowering shortcut was removed; Array literals take the ordinary path.
  - Truffle boundaries: native builtin bodies and suspension-capable native bodies execute behind `@TruffleBoundary(transferToInterpreterOnException = false)`; the root lookup of `ProtosNumberFactory` is a cold boundary.
  - Package reorganization (no behavior change): global access nodes and trace hooks moved to `execution.bytecode.activation.globals`, Closure execution plans and call requests to `execution.bytecode.activation.plans`, and Task/C-prime/I/O execution helpers to `execution.bytecode.activation.tasks`. Boolean and numeric optimization tests moved to `optimizations.booleans` and `optimizations.numeric`; represented-value tests to `runtime.values`.
  - Source cleanup: comments and Javadoc in main and test sources no longer reference other Truffle languages (GraalPy, TruffleRuby, SimpleLanguage, GraalJS) or Python-specific terms; they describe the Protos mechanism directly. The `ProtosCallUnaryMethodNode` specialization `callPFunction` is renamed `callCachedClosure`, and generated-name references in tests and baselines follow it.
  - Diagnostics: temporary Native termination diagnostic printed by `ProtosProcessRuntime` when `I115_NATIVE_TERM_DIAG=1` (Process, Actor and Task lifecycle snapshot, re-polled every second); default behavior unchanged.
  - Native image: `scripts/native-generate-init-args.sh` initializes the generated function-call dispatcher nodes, `ProtosLexicalSelectionNode` and the new layout/mode types at build time; `scripts/native-test.sh` adds caller-recovery smoke cases (nested call, object in Closure, CLI module import).
  - Tests: added `ProtosI115UnexpectedTaskEscapeTest` and P captured-cell isolation coverage in `ProtosParallelExecutionTest`; added conformance cases for dynamic Array and captured-assignment Context shadows; updated lowering, census and PE baselines (`tools/java_*_pe_*baseline.json`) to the new emitted operations.

## 0.4.122-SNAPSHOT

- **I115-V141 — historical replay.**
  - Restore each selection ordering after operand evaluation and finalize indexed protocol emission/names. Compose nonterminal indexed consumers through Yield/ResumeDispatchedContinuation.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Final historical state still requires independent functional/performance acceptance across dynamic selection, indexed protocols and suspension. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115EachSelectionOrderingTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`, `ProtosPerf026D2AssociationEachInlineCallbackTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 3 modified, 0 deleted (rename detection disabled for exact path accounting). All 4 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `4266299e2e5bc16489830a6d3beefabaed6b7f63`.

## 0.4.121-SNAPSHOT

- **I115-V140 — historical replay.**
  - Restore residual compiler semantics and reconcile Batch D regressions, including native arithmetic operand consumption, lazy builtin activation, instrumentation and root lexical layout.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original reconciliation claim is preserved without asserting compilation or regression success in this replay. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosDispatchTestSupport.java`, `ProtosI115StringAdditionTest.java`, `ProtosPerf006B6BFinalConformanceArchitectureTest.java`, `ProtosPerf025H1LazyRootActivationTest.java`, `ProtosPerf027AGuardedIntegerDeferredActivationTest.java`, `ProtosPerf032G7MinimalDirectHeaderTest.java`, `ProtosPerf006B6A2MutatingCanonicalCoverageTest.java`, `ProtosPerf025InlineCallbackPreparationTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosI092CompactBooleanTest.java`, `ProtosI101BArithmeticBuilderOracleTest.java`, `ProtosI107ContinuationEmissionTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115NCompactBooleanTest.java`, `ProtosI115QCompactLiteralReturnTest.java`, `ProtosPerf040E1NumericOperationReconciliationTest.java`, `ProtosI115UnaryPICConvergenceTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 7 added, 32 modified, 7 deleted (rename detection disabled for exact path accounting). All 46 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `ed42cd50cb8be355e626c44612eb8e01174bcf33`.

## 0.4.120-SNAPSHOT

- **I115-V139 — historical replay.**
  - Restore Batch C lexical tooling, terminal continuation handling, semantic traces and DAP support using physical-root tags, root-scoped locals and stored bytecode locations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Runtime tooling state remains transient; debugger, trace and continuation suites were not executed by this replay. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosReplLexicalObservationTest.java`, `ProtosPerf006B5BSourceInstrumentationLocationTest.java`, `ProtosI026EDebuggerIntegrationTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 23 modified, 0 deleted (rename detection disabled for exact path accounting). All 23 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `2b331c34b93f2dd5d320970e7ecf2f5d254f05d7`.

## 0.4.119-SNAPSHOT

- **I115-V138 — historical replay.**
  - Restore per-invocation Core numeric selection, exact arithmetic and host scalar interoperability. Keep primitive non-overflow arithmetic off the cold numeric factory path.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The historical repair does not independently certify D197-C delegation, all alternative Cores or overflow/interop edges. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI123CpuKernelCandidateSupport.java`, `ProtosPerf025MapPhysicalIndexTest.java`, `ProtosPerf006B1BytecodeLiteralSequenceTest.java`, `ProtosPerf040E1NumericOperationReconciliationTest.java`, `ProtosForeignValueProjectionTest.java`, `ProtosHostJavaProviderTest.java`, `ProtosStandardPolyglotEmbeddingTest.java`, `ProtosI123CpuKernelEligibilityTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 21 modified, 0 deleted (rename detection disabled for exact path accounting). All 22 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `d4ef51bccbf4a9c363b8870310af7d72a0265415`.

## 0.4.118-SNAPSHOT

- **I115-V137 — historical replay.**
  - Preserve C-prime release transfers across mandatory finalizers and compose suspendible conditional callbacks. Return conditional callback results unchanged, including ordinary Futures.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Release ordering, transfer cleanup and terminal suspension still require independent functional acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPlat070IoCPrimeTransferAccountingTest.java`, `ProtosPerf006Plat028BooleanCallbackTest.java`, `ProtosTextReaderLineProtocolTest.java`, `ProtosStandardBufferedByteIoProtocolTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 8 modified, 0 deleted (rename detection disabled for exact path accounting). All 8 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `b9704fc5c3d22ec1866175c7cfa7f18fac8ec39d`.

## 0.4.117-SNAPSHOT

- **I115-V136 — historical replay.**
  - Restore shape-backed object state and guarded attribute/indexed operations. Stage receivers and operands once in source order; preserve explicit atPut results and indexed-assignment RHS values.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Shape guards must prove mutation admission; the historical fix does not establish all custom indexed protocol cases. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115IndexedOperationTest.java`, `ProtosPerf010APreparedTargetSpecializationTest.java`, `ProtosPrimitiveSlotWriteRegressionTest.java`, `ProtosI091PrimitiveCarrierPropagationTest.java`, `ProtosPerf042IdentityBuilderOracleTest.java`, `ProtosGuardedLookupTest.java`, `ProtosPerf025ObjectModelPayAsYouGrowTest.java`, `ProtosRepresentedValueLookupTest.java`, `ProtosObjectValueTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 12 modified, 0 deleted (rename detection disabled for exact path accounting). All 12 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `3333f13285347ff3ac757c387136f40721971dd8`.

## 0.4.116-SNAPSHOT

- **I115-V135 — historical replay.**
  - Use Java Boolean guest values throughout affected runtime/tests and preserve embedding host-entry suspension and RootActor admission while retaining direct session calls.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports five known regression failures pending; this broad representation migration is preserved without fresh runtime acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosDiagnosticInspectorTest.java`, `ProtosTestToolH2B3PublicIntegrationTest.java`, `ProtosTestToolI8D5AHostRegistryBootstrapTest.java`, `ProtosTestToolI8D5CPublicCutoverTest.java`, `ProtosFilesystemLanguageConformanceTest.java`, `ProtosFilesystemLibraryConformanceTest.java`, `ProtosFilesystemMaturityConformanceTest.java`, `ProtosFilesystemTreeIntegratedConformanceTest.java`, `ProtosFilesystemTreeSurfaceConformanceTest.java`, `ProtosResourceLifetimeMaturityConformanceTest.java`, `ProtosSystemResourceEndToEndConformanceTest.java`, `ProtosI109ADynamicLocalEachTest.java`, `ProtosReplLexicalObservationTest.java`, `ProtosPerf025H1IndexedParameterEstablishmentTest.java`, `ProtosPerf027AGuardedIntegerDeferredActivationTest.java`, `CanonicalCompositionExecutionTest.java`, `CanonicalExplicitMemberMutationExecutionTest.java`, `CanonicalLookupExecutionTest.java`, `CanonicalMapConstructionExecutionTest.java`, `CanonicalMemberReadExecutionTest.java`, `CanonicalObjectExecutionTest.java`, `ProtosPerf006B1BytecodeLiteralSequenceTest.java`, `ProtosPerf006B6A1ReadOnlyCanonicalCoverageTest.java`, `ProtosPerf006B6A3CObjectComposeCanonicalCoverageTest.java`, `ProtosPerf006Plat028BooleanCallbackTest.java`, `ProtosPerf006Plat028IdentityMapEachCallbackTest.java`, `ProtosPerf006Plat028MapAtPutCallbackTest.java`, `ProtosPerf006Plat028MapReadLookupCallbackTest.java`, `ProtosPerf006Plat028MapRemoveCallbackTest.java`, `ProtosPerf025CallbackConsumerSpecializationTest.java`, `ProtosPerf026B1BooleanInlineCallbackTest.java`, `ProtosPerf026B2BooleanInlineCallbackTest.java`, `ProtosPerf026B3BooleanInlineCallbackTest.java`, `ProtosPerf026C1WhileInlineCallbackTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`, `ProtosPerf026D2AssociationEachInlineCallbackTest.java`, `ProtosPerf026D3EnvironmentEachInlineCallbackTest.java`, `ProtosSemanticTransferMaterializationTest.java`, `ProtosI143NamedObjectCallBridgeTest.java`, `ProtosI143NamedSendSelectionTest.java`, `ProtosI143NamedSourceExecutionTest.java`, `ProtosI143NamedSourceSemanticsTest.java`, `ProtosI143SelectedSourcePreparationTest.java`, `ProtosD212StandardLoopPolaritiesTest.java`, `ProtosHostEntryFutureSuspensionTest.java`, `ProtosNonLocalReturnTest.java`, `ProtosPerf006B4BNonLocalReturnTest.java`, `ProtosPerf006B4FStructuredWhileTest.java`, `ProtosPerf037EDirectTerminalReturnTest.java`, `ProtosI072PhaseEStructuredSendConvergenceTest.java`, `ProtosI145AConstructProtocolTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosPerf038BCompactMethodCallTest.java`, `ProtosPerf038CCompactCallSpecializationTest.java`, `ProtosPerf038ITerminalMethodSendTest.java`, `CanonicalBareSlotMutationExecutionTest.java`, `ProtosI115PublishedLexicalContextTest.java`, `ProtosI091PrimitiveCarrierRootsTest.java`, `ProtosI092CompactBooleanTest.java`, `ProtosI095BooleanProtocolInlineTest.java`, `ProtosI101CComparisonBuilderOracleTest.java`, `ProtosI101CIndependentBuilderReferenceTest.java`, `ProtosI101ProfileSpecializedLoweringTest.java`, `ProtosI107ContinuationEmissionTest.java`, `ProtosI112TailContinuationTest.java`, `ProtosI115PCompactBooleanWhileTest.java`, `ProtosPerf040E1NumericOperationReconciliationTest.java`, `ProtosI115StructuredControlSmokeTest.java`, `ProtosI115UnaryPICConvergenceTest.java`, `ProtosHmacSha256FacilityTest.java`, `ProtosExternalForeignProviderTest.java`, `ProtosForeignCallbackTest.java`, `ProtosForeignInteropTest.java`, `ProtosForeignPullEachTest.java`, `ProtosForeignValueAdmissionTest.java`, `ProtosForeignValueProjectionTest.java`, `ProtosHostJavaProviderTest.java`, `ProtosHmacSha256IntegrationTest.java`, `ProtosCapturedFilesystemCustodyTest.java`, `ProtosFilesystemIntegratedConformanceTest.java`, `ProtosLinuxConfinedFilesystemTestSupport.java`, `ProtosNioReadOnlyTreeFilesystemBackendTest.java`, `ProtosAPlusExecutionProjectionTest.java`, `ProtosCommandLineResultModelTest.java`, `ProtosExactExecutionFacilityTest.java`, `ProtosHttpClientIntegrationTest.java`, `ProtosHttpServerIntegrationTest.java`, `ProtosHttpUrlClientIntegrationTest.java`, `ProtosI026FDapBehaviorTest.java`, `ProtosA4B3ModuleProcessHostingTest.java`, `ProtosCommandLineSpecModuleTest.java`, `ProtosCoreBootstrapTest.java`, `ProtosNetworkConnectAcquisitionTest.java`, `ProtosNetworkingIpEndpointsModuleTest.java`, `ProtosNioNetworkBackendConnectTest.java`, `ProtosResolverAuthorityTest.java`, `ProtosTcpConnectionEndpointObservationTest.java`, `ProtosTcpConnectionIntegratedConformanceTest.java`, `ProtosTcpListenerAcceptTest.java`, `ProtosTcpListenerIntegratedConformanceTest.java`, `ProtosPackageTestLogicalCaseExecutionFacilityTest.java`, `ProtosAsyncProcessSnapshotExecutionFacilityTest.java`, `ProtosI158ActorBootstrapSuspensionTest.java`, `ProtosParallelExecutionTest.java`, `ProtosProcessIntegratedConformanceTest.java`, `ProtosProcessSnapshotExecutionTest.java`, `ProtosProcessSnapshotLogicalCaseExecutionFacilityTest.java`, `ProtosRootActorServiceBootstrapIntegrationTest.java`, `ProtosCaseOfProtocolTest.java`, `ProtosTlsClientIntegrationTest.java`, `ProtosCanonicalInitialModuleExecutionTest.java`, `ProtosModuleRuntimeTest.java`, `ProtosPackageToolContentIdentityTest.java`, `ProtosPackageToolFilesystemSecurityTest.java`, `ProtosPackageToolManifestTest.java`, `ProtosPackageToolMetadataPersistenceTest.java`, `ProtosPackageToolProtosTestSupport.java`, `ProtosStandardEnvironmentProtocolTest.java`, `ProtosStandardFilesystemProtocolTest.java`, `ProtosStandardFilesystemTreeMaterializationTest.java`, `ProtosStandardIpFamilyPlacementTest.java`, `ProtosStandardPathProtocolTest.java`, `ProtosTomlParserPathRegressionTest.java`, `ProtosDerivedInequalityBackendTest.java`, `ProtosInspectFacilityTest.java`, `ProtosRegexSemanticTransferTest.java`, `ProtosRuntimeMetadataFacilityTest.java`, `ProtosComplexSemanticsTest.java`, `ProtosMathModuleTest.java`, `ProtosStandardIntegerArithmeticTest.java`, `ProtosStandardNumberEqualityTest.java`, `ProtosStandardNumberOrderingProtocolTest.java`, `ProtosTomlParserFloatTemporalRegressionTest.java`, `ProtosTomlParserIntegerRegressionTest.java`, `ProtosArrayMatchProtocolTest.java`, `ProtosCollectionsArrayAlgorithmsModuleTest.java`, `ProtosCollectionsArrayReduceSortModuleTest.java`, `ProtosCollectionsSetAlgebraModuleTest.java`, `ProtosCollectionsSetMutationModuleTest.java`, `ProtosIdentityMapConformanceTest.java`, `ProtosMapConstructionFPrimeBytecodeFoundationTest.java`, `ProtosMapConstructionFPrimeProtocolTest.java`, `ProtosMapMatchProtocolTest.java`, `ProtosMatcherHelpersBootstrapTest.java`, `ProtosObjectMatchProtocolTest.java`, `ProtosStandardArrayFactoryTest.java`, `ProtosStandardLinearAlgebraProtocolTest.java`, `ProtosStandardMapProtocolTest.java`, `ProtosTomlEncoderDeepContainerRegressionTest.java`, `ProtosTomlParserArrayOfTablesRegressionTest.java`, `ProtosTomlParserFlatDocumentRegressionTest.java`, `ProtosTomlParserLexicalKeyRegressionTest.java`, `ProtosTomlParserLexicalStringTriviaRegressionTest.java`, `ProtosTomlParserNestedValueRegressionTest.java`, `ProtosTestToolDiscoveryImportedModuleTest.java`, `ProtosTestToolDiscoverySignatureTest.java`, `ProtosTestToolFileSelectionPlanTest.java`, `ProtosTestToolSourceLoaderTest.java`, `ProtosTestToolCaseSelectionTest.java`, `ProtosTestToolFutureResolvedMechanismTest.java`, `ProtosTestToolFutureTerminalMechanismTest.java`, `ProtosTestToolI8D5BTestRunOutcomeProjectionTest.java`, `ProtosTestToolLib011OptionsAdoptionTest.java`, `ProtosTestToolLogicalCaseMigrationTest.java`, `ProtosTestToolLogicalCasePlanTest.java`, `ProtosTestToolLogicalCaseResultTest.java`, `ProtosTestToolManifestPlanTest.java`, `ProtosTestToolPackageExecutionEnvironmentTest.java`, `ProtosTestToolPackageFailedExecutionTest.java`, `ProtosTestToolSequentialRunnerTest.java`, `ProtosTestToolClosureFreshExpectationsTest.java`, `ProtosTestToolErrorParentExpectationsTest.java`, `ProtosTestToolExactBinary64Test.java`, `ProtosTestToolFloatBitsExpectationsTest.java`, `ProtosTestToolFloatBitsParserTest.java`, `ProtosTestToolFloatNanExpectationsTest.java`, `ProtosTestToolFutureFreshInspectionFixtureSuiteTest.java`, `ProtosTestToolFutureObservationPolicyFixtureSuiteTest.java`, `ProtosTestToolFutureStoredExpectationRecognitionTest.java`, `ProtosTestToolFutureStoredInspectionFixtureSuiteTest.java`, `ProtosTestToolSimpleExpectationsTest.java`, `ProtosTestToolTool004BProgressBoundaryTest.java`, `ProtosTestToolTool004CProgressPresentationTest.java`, `ProtosTestToolTool009ALifecycleReporterTest.java`, `ProtosTestToolH2B1BoundedSimpleSchedulingTest.java`, `ProtosTestToolH2B2BoundedDCaseSchedulingTest.java`, `ProtosTestToolI8CResourceRoundSchedulingTest.java`, `ProtosTestToolI8D4C1ResourcefulExecutionFacilityTest.java`, `ProtosTestToolI8D4C2ResourcefulInspectionFacilityTest.java`, `ProtosTestToolI8D4C3RunnerRoundDrainTest.java`, `ProtosTestToolResourceCatalogSchemaTest.java`, `ProtosTestToolResourceRequirementsDiscoveryTest.java`, `ProtosTestToolResourceRequirementsSchemaTest.java`, `ProtosTestToolResourceReservationKernelTest.java`, `ProtosTestLogicalCaseDiscoveryFacilityTest.java`, `ProtosActorValueTransferTest.java`, `ProtosFilesystemOpenFlowTest.java`, `ProtosGuardedLookupTest.java`, `ProtosRepresentedValueLookupTest.java`, `ProtosExecutionContextTest.java`, `ProtosActorSendOperationTest.java`, `ProtosNumericValueSupportTest.java`, `ProtosClockTransferTest.java`, `ProtosArrayInteropTest.java`, `ProtosArrayValueTest.java`, `ProtosObjectValueTest.java`, `ProtosSimpleScalarInteropDisplayTest.java`, `ProtosSimpleScalarInteropTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 252 modified, 1 deleted (rename detection disabled for exact path accounting). All 253 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `da221450c955bff99375a3d98b420e1a5cee8ede`.

## 0.4.115-SNAPSHOT

- **I115-V134 — historical replay.**
  - Allow Future.value to suspend Task-free Actor initialization, fail suspended module records on abrupt composition exit, recover inherited Prelude demand from caller frames and bind numeric construction at Actor bootstrap.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves hostFut1 guest translation and indexed access pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosDetachedExecutionValueCrossPreludeTest.java`, `ProtosCoreBootstrapTest.java`, `ProtosNetworkingIpEndpointsModuleTest.java`, `ProtosI158ActorBootstrapSuspensionTest.java`, `ProtosProcessStandardStreamBindingTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 11 modified, 0 deleted (rename detection disabled for exact path accounting). All 11 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `bd5d6504d421c40a187b632b9e17dc7a4603c3a7`.

## 0.4.114-SNAPSHOT

- **I115-V133 — historical replay.**
  - Translate numeric tests to long Integer and double Float values, reconcile constant-folding oracles and bind the harness numeric factory at entry.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves alternative-Core add selection and builtin activation pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI101BArithmeticBuilderOracleTest.java`, `ProtosI101CComparisonBuilderOracleTest.java`, `ProtosI115Long4H7ArithmeticTest.java`, `ProtosI115OConstantIntegerReturnTest.java`, `ProtosPerf040E1NumericOperationReconciliationTest.java`, `ProtosTestExecutionSupport.java`, `ProtosCurrentNumericRelationsTest.java`, `ProtosComplexArithmeticTest.java`, `ProtosFractionSemanticsTest.java`, `ProtosMathModuleTest.java`, `ProtosStandardIntegerArithmeticTest.java`, `ProtosI091IdentityRepresentationTest.java`, `ProtosNumericValueSupportTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 13 modified, 0 deleted (rename detection disabled for exact path accounting). All 13 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `6c555f72431581b214acf34105a1d2f9c97c0152`.

## 0.4.113-SNAPSHOT

- **I115-V132 — historical replay.**
  - Send the original operator selector for unspecialized numeric operands, bind the numeric factory at Core bootstrap and translate folded-literal/internal-control tests.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports numeric group failures pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf037EDirectTerminalReturnTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115QCompactLiteralReturnTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 15 modified, 0 deleted (rename detection disabled for exact path accounting). All 15 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `ccec650c00685d7ee347c989f336206bac0f753d`.

## 0.4.112-SNAPSHOT

- **I115-V131 — historical replay.**
  - Execute the already-selected Closure body directly on structured Object.call, preventing a second lookup of a local call override.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves numeric, object and size failures pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf006B2D3BSelectedStandardObjectCallIntrinsicTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `da062ea4d1ff38252e00d74664c58bb4d6cf61b7`.

## 0.4.111-SNAPSHOT

- **I115-V130 — historical replay.**
  - Decide static inline-control admission using the planned physical-root entry context, publish non-suspension proofs for statically selected conditionals and translate I107 topology assertions.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves numeric, object and size failures pending; static proofs are not revalidated functionally. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI107ContinuationEmissionTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `ffce6d13dc18e933c40de58058fe2fb5a1a813f7`.

## 0.4.110-SNAPSHOT

- **I115-V129 — historical replay.**
  - Preserve inherited methodHome on cached selection, perform D013 guards before preparing a Closure target and mark changing guards NonIdempotent. Translate dispatch tests to current operations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves I107 oracles pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI143NamedActivationPresenceTest.java`, `ProtosPerf006B6A3BClosureLiteralCanonicalCoverageTest.java`, `ProtosPerf025DirectSourceClosureCompactInvocationTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosPerf038EResidualCallGraphTest.java`, `ProtosPerf038FResidualPrimitiveCallTest.java`, `ProtosPerf038ITerminalMethodSendTest.java`, `ProtosI096InlineClosureLiteralCallTest.java`, `ProtosI106ComposableCompilationFactsTest.java`, `ProtosI107ContinuationEmissionTest.java`, `ProtosI108BCallNDispatchTest.java`, `ProtosI112TailContinuationTest.java`, `ProtosI112TerminalCallBudgetTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115HStaticClosureCallTest.java`, `ProtosI115RFactorialCaptureTest.java`, `ProtosPerf042DefinitionKeyedDirectCallTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 26 modified, 0 deleted (rename detection disabled for exact path accounting). All 26 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `dbb9566313beb5cf4428d24fe191bb67575969c2`.

## 0.4.109-SNAPSHOT

- **I115-V128 — historical replay.**
  - Move send and binary-plus behavior selection after formation of the argument packet under D237. Translate H7 tests to grouped binding and current binary-send operations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports invocation failures pending; selection ordering is preserved as historical intent. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115H7MethodCallConvergenceTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `3e9dd420af875d6fd3172b4956bedc772737f754`.

## 0.4.108-SNAPSHOT

- **I115-V127 — historical replay.**
  - Treat transported free cells as shared binding references rather than capture of the creator Context; translate capture tests to guest identity and shared mutation observations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports invocation failures pending; optimized capture representation is not a new semantic rule. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115LazyCapturedFrameTest.java`, `ProtosPerf025LazyLexicalCaptureTest.java`, `ProtosPerf037CCapturedLexicalReadTest.java`, `ProtosI115ARuntimeAdmissionTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `4d021d0084d1fcc858a7abc9656c6e98f7748045`.

## 0.4.107-SNAPSHOT

- **I115-V126 — historical replay.**
  - Dispatch an alias of standard Object.call directly, make its Closure branch terminal and remove advance caller-Prelude declarations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** A terminal selected Closure body must not reselect its local call slot. The original still reports invocation failures pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115StringAdditionTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `2f74c372ae6db45cbfd80a6fdd87307ea0894ba8`.

## 0.4.106-SNAPSHOT

- **I115-V125 — historical replay.**
  - Retain the creator admitted Prelude in non-capturing Closures so host entry owns its Core, without retaining the creator environment, receiver, methodHome or ReturnHome.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports invocation failures pending; Core ownership is not newly validated. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `6c286ea2a0fc7380974c204c83c38f252366a397`.

## 0.4.105-SNAPSHOT

- **I115-V124 — historical replay.**
  - Implement the historical D013 call-slot reconciliation and select call behavior using the admitted Prelude, demanding a caller activation only for Error construction. Translate dispatch tests to the current ABI.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original claims D013 reconciliation but still reports invocation failures pending; this replay does not certify closure. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI143NamedArgumentStagingTest.java`, `ProtosPerf006B2D1OrdinarySendCompositionTest.java`, `ProtosPerf006B2D3AOrdinaryObjectCallProtocolTest.java`, `ProtosPerf006B2D3BSelectedStandardObjectCallIntrinsicTest.java`, `ProtosPerf006B2D4AComposedCallTargetTest.java`, `ProtosPerf006B2D4BComposedSendReceiverTest.java`, `ProtosI115BDeferredCallerTest.java`, `ProtosI115UnaryPICConvergenceTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 9 modified, 0 deleted (rename detection disabled for exact path accounting). All 9 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `6bbc31881158bc5ef2f04be60407fd6f9fc77258`.

## 0.4.104-SNAPSHOT

- **I115-V123 — historical replay.**
  - Remove the retired control-flow interceptor and translate Closure-call tests to the current ABI, preserving distinct CallTargets for ordinary binding calls.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports invocation failures pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026B3BooleanInlineCallbackTest.java`, `ProtosPerf026C1WhileInlineCallbackTest.java`, `ProtosPerf006B2AClosureActivationTest.java`, `ProtosPerf006B2BClosureContinuationCompositionTest.java`, `ProtosPerf006B3CSuspensionCapableNativeLeafTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `6205b344468272b1828ad341b2b5d1f2580a5208`.

## 0.4.103-SNAPSHOT

- **I115-V122 — historical replay.**
  - Translate inline-context and lexical-write tests to lazy context publication, physical-root callback execution and selected-binding guest observations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** These are translated assertions; no result is asserted for the unexecuted tests. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf025InlineCallbackPreparationTest.java`, `ProtosPerf028AResolvedCurrentLexicalWriteTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `0f53fbfaadef914b2297a69779b39d767e911e97`.

## 0.4.102-SNAPSHOT

- **I115-V121 — historical replay.**
  - Restore lazy Closure binding and callback inlining. From the first default parameter onward, use checked creation because defaults may observe or mutate the invocation Context; retain grouped stores for eligible parameter lists.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly reports regression failures pending. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf006B2D5CDefaultSpreadTest.java`, `ProtosPerf025H1IndexedParameterEstablishmentTest.java`, `ProtosPerf025CallbackConsumerSpecializationTest.java`, `ProtosPerf025LazyInlineCallbackActivationTest.java`, `ProtosBug018CapturedMaterializedReadAfterOwnerTierTransitionTest.java`, `ProtosI115LazyCapturedFrameTest.java`, `ProtosPerf013SliceB2MaterializedCapturedWriteTest.java`, `ProtosPerf025FrameMaterializationSliceTest.java`, `ProtosPerf025LazyLexicalCaptureTest.java`, `ProtosPerf037CCapturedLexicalReadTest.java`, `ProtosPerf006B2C3B2SimpleDefaultBindingTest.java`, `ProtosPerf006B2C3B3CallSendDefaultBindingTest.java`, `ProtosPerf006B5ABytecodeDebuggerScopeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 21 modified, 0 deleted (rename detection disabled for exact path accounting). All 21 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `28ba26844e3fa5ed29b25680770f103d80f98926`.

## 0.4.101-SNAPSHOT

- **I115-V120 — historical replay.**
  - Re-evaluate mutable lexical presence/selection guards on every execution and translate capture tests to D179 and PLAT066-C guest guarantees.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Representation-level capture changes do not waive live binding visibility, mutation or context identity semantics. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `CanonicalClosureMaterializationTest.java`, `ProtosI068Slice5CapturedMaterializedLexicalLoweringTest.java`, `ProtosI115LazyCapturedFrameTest.java`, `ProtosPerf025LazyLexicalCaptureTest.java`, `ProtosPerf037CCapturedLexicalReadTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 7 modified, 0 deleted (rename detection disabled for exact path accounting). All 7 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `9f2008aaf277b6d88d70f9f74d0c882ed12d31cb`.

## 0.4.100-SNAPSHOT

- **I115-V119 — historical replay.**
  - Support context-observing inline callbacks with lazy genuine per-invocation activations. Detach present bindings into durable own storage before frame locals are reused.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Activation lifetime and context identity are historical implementation claims, not certified runtime outcomes. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosArrayEachNativeIterationTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `44b9fb13fc082b5a46851204f8ee06fef191db6b`.

## 0.4.99-SNAPSHOT

- **I115-V118 — historical replay.**
  - Run standard Map, IdentityMap, Environment and Bytes each through local inline loops, with standard-selection admission and association snapshots at iteration start.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Snapshot ordering, callback effects and custom dispatch remain subject to later functional validation. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026D1IndexedEachInlineCallbackTest.java`, `ProtosPerf026D2AssociationEachInlineCallbackTest.java`, `ProtosPerf026D3EnvironmentEachInlineCallbackTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `90ff7024afeb77a8d1affdae58a1f01ae0c49bb0`.

## 0.4.98-SNAPSHOT

- **I115-V117 — historical replay.**
  - Inline callbacks with non-local returns into their creating home root and reject direct writes to frozen receivers by routing them through ordinary mutation validation.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original repairs frozen-write admission and return-home lowering; this is not independent proof of every non-local-return or mutation path. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026C1WhileInlineCallbackTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`, `ProtosPerf025VirtualReturnHomeTest.java`, `ProtosI095BooleanProtocolInlineTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `471e479d33c72e7abb71f978b1e3f92dd1c01788`.

## 0.4.97-SNAPSHOT

- **I115-V116 — historical replay.**
  - Recover standard Closure loop behavior with actual receiver selection, complete operand evaluation followed by Closure-domain validation, and structured native fallback.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Invokable non-Closure operands remain invalid for standard loops; child-call outcome and suspension behavior are not executed in this replay. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026C1WhileInlineCallbackTest.java`, `ProtosI115NCompactBooleanTest.java`, `ProtosI115PCompactBooleanWhileTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 11 modified, 0 deleted (rename detection disabled for exact path accounting). All 11 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `fe0736936dfe9859d7b5e4f7bc170226255c219e`.

## 0.4.96-SNAPSHOT

- **I115-V115 — historical replay.**
  - Keep standard and/or right operands local, materialize live-frame callbacks for custom dispatch and attach inline-region tags to the callback literal source.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Short-circuit semantics, custom selection and source instrumentation remain separate acceptance surfaces. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI095BooleanProtocolInlineTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `88beb746ca879a7c035d4a8cfb75414a076e50d5`.

## 0.4.95-SNAPSHOT

- **I115-V114 — historical replay.**
  - Materialize conditional callbacks over a live frame-backed view only for non-Boolean ordinary dispatch, so custom behavior observes the same local storage as inline execution.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The custom branch creates genuine Closures; lifetime and lexical-write behavior require later runtime validation. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115NCompactBooleanTest.java`, `ProtosI115StructuredControlSmokeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `443dd0f853fd1d370115ce45c2d0312b921f0258`.

## 0.4.94-SNAPSHOT

- **I115-V113 — historical replay.**
  - Admit nested callbacks owned by one physical root without persistent frame authority, accounting for eliminated lexical hops and materialized nested free cells.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Physical-root admission must preserve genuine lexical sharing; no nested-capture regression suite was executed. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 3 modified, 0 deleted (rename detection disabled for exact path accounting). All 3 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `be3ba3eca10e859ea522f87d18c7db6189765738`.

## 0.4.93-SNAPSHOT

- **I115-V112 — historical replay.**
  - Restore ordinary-dispatch standard conditional methods for spread/named calls, extraction and reflective sends. Keep canonical Boolean sites internal and inline conditional storage local.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Callback invocation count and exact result propagation remain intended semantics rather than newly executed evidence. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115NCompactBooleanTest.java`, `ProtosI115StructuredControlSmokeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `2404b28020e6ff8c510f960a5979aef6ad500bd1`.

## 0.4.92-SNAPSHOT

- **I115-V111 — historical replay.**
  - Select standard or custom conditional behavior and inline proven callbacks with their RootTag. Admit live Dynamic reads by name while retaining genuine Closures for unproven writes, parameters and resolutions.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Custom conditional branches may materialize callbacks; semantic and instrumentation equivalence are not inferred from the inline plan. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026B1BooleanInlineCallbackTest.java`, `ProtosPerf026B2BooleanInlineCallbackTest.java`, `ProtosPerf026B3BooleanInlineCallbackTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`, `ProtosI095BooleanControlInlineTest.java`, `ProtosI095BooleanProtocolInlineTest.java`, `ProtosI115NCompactBooleanTest.java`, `ProtosI115StructuredControlSmokeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 10 modified, 0 deleted (rename detection disabled for exact path accounting). All 10 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `9212aa82556c8395eb17fd476d6b55a38d585c75`.

## 0.4.91-SNAPSHOT

- **I115-V110 — historical replay.**
  - Migrate control, call and lexical execution details to the current bytecode path. Overlay live physical-parent LOCAL/CELL bindings when tooling requests an inline callback scope and add diagnostic Error views.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Diagnostic projections preserve the original transfer path; debugger and inline lexical visibility are not functionally validated here. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf026B1BooleanInlineCallbackTest.java`, `ProtosPerf026B2BooleanInlineCallbackTest.java`, `ProtosPerf026B3BooleanInlineCallbackTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `5ac2f849a1a410a25d380399e28083956019d88a`.

## 0.4.90-SNAPSHOT

- **I115-V109 — historical replay.**
  - Implement native Array.each iteration with literal callback inlining guarded by actual standard each selection and canonical Object.call; use ordinary dispatch on other selections.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Selection invalidation, callback callability and iteration behavior still require independent acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosArrayEachNativeIterationTest.java`, `ProtosPerf025InlineCallbackPreparationTest.java`, `ProtosPerf026D1IndexedEachInlineCallbackTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 7 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `a768bbdc940723520937867efb0196fee6d8ee92`.

## 0.4.89-SNAPSHOT

- **I115-V108 — historical replay.**
  - Restore debugger lexical scopes and defining-source module visibility for imported constant Closures; reconcile native-control tests with physical Closure roots.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Tooling scope and native-control regressions are incorporated without executing debugger or guest tests. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf032ExecutionModeTest.java`, `ProtosPerf025InlineCallbackPreparationTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `172398cd1a4203051e2c474715a92d1a8112b87a`.

## 0.4.88-SNAPSHOT

- **I115-V107 — historical replay.**
  - Reconcile B5 ReturnHome assertions for zero-argument host entry and checkpoint the debugger lexical-scope investigation.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Debugger scope behavior remains under investigation in this historical checkpoint. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf032ExecutionModeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `c982dc862cdbdb0a2396bdffb6aafacf69b38c73`.

## 0.4.87-SNAPSHOT

- **I115-V106 — historical replay.**
  - Translate Closure-call regression expectations to arity-selected bytecode calls, callee-owned parameter binding and distinct physical Closure roots/CallTargets.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Root cloning may change physical identity; translated structural assertions do not replace guest semantic acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI096InlineClosureLiteralCallTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `1994f148af0ef000b5ce2ca7f6ba46660c4b9dd1`.

## 0.4.86-SNAPSHOT

- **I115-V105 — historical replay.**
  - Restore callable selection across all arities. Use specialized source dispatch only while selected call behavior is canonical; already-selected bound methods must not perform another callable lookup.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** All-arity selection fixes are historical implementation intent; no call regression suite was run. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115LexicalStorageConvergenceTest.java`, `ProtosI096InlineClosureLiteralCallTest.java`, `ProtosI115ARuntimeAdmissionTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 11 modified, 0 deleted (rename detection disabled for exact path accounting). All 11 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `bdb023ab018bad3e5bffd7de07ce6b95e74a4cdf`.

## 0.4.85-SNAPSHOT

- **I115-V104 — historical replay.**
  - Reconcile Protos semantics with the Bytecode DSL implementation across compiler, runtime and regression sources; retain the historical specialized execution architecture.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** This broad semantic reconciliation checkpoint does not independently discharge the remaining dynamic selection, numeric, control and invocation acceptance obligations. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `indexed-protocol-selection.protos`, `grammar-and-lexical-surface.protos`, `manifest.tsv`, `ProtosI115BooleanOperatorTest.java`, `ProtosI115BytesDirectOperationTest.java`, `ProtosI115ContextualActivationTest.java`, `ProtosI115IndexedOperationTest.java`, `ProtosI115StringAdditionTest.java`, `CanonicalBindingAnalyzerTest.java`, `ProtosI068Slice7ActivationLexicalDecompositionTest.java`, `ProtosI115LexicalStorageConvergenceTest.java`, `ProtosI115PublishedLexicalContextTest.java`, `ProtosStandardStringProtocolTest.java`, `ProtosLexicalBindingAuthoritySeamTest.java`, `ProtosExecutionContextValueTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 9 added, 31 modified, 0 deleted (rename detection disabled for exact path accounting). All 40 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `14149b2dd4683bcedeb06a7875a430b6945a1042`.

## 0.4.84-SNAPSHOT

- **I115-V103 — historical replay.**
  - Resume ordinary lexical/receiver lookup when a captured module binding is absent, including standard SlotNotFound behavior after lookup exhaustion.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly retains direct reads of established module bindings without checking nearer dynamic lexical shadowing. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI115LexicalStorageConvergenceTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `9b8d84f9ec5f6fd8a1e933565c32804aaa4847f0`.

## 0.4.83-SNAPSHOT

- **I115-V102 — historical replay.**
  - Restore ordinary lexical fallback for LOCAL Candidate reads before binding establishment while keeping established local reads optimized.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Assignment destination selection remains separate; other dynamic binding-presence and nearer-scope cases are not certified by this change. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosI068Slice7ActivationLexicalDecompositionTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `a9b56ef7066b555942ccfe8f8babd71f2f854f2d`.

## 0.4.82-SNAPSHOT

- **I115-V101 — historical replay.**
  - Rebaseline the stored GraalVM 25.5 structural gate at the historical checkpoint.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Changed baseline data records the original checkpoint, not a newly executed gate or an independently accepted performance result. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 3 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `d3f5e4f39a15e1470967fa15f3689ba76da43f38`.

## 0.4.81-SNAPSHOT

- **I115-V100 — historical replay.**
  - Remove ReturnHome checks from proven-unobservable hot paths. Monotonically invalidate the no-home assumption when a published entry carries an owned physical home.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The optimization depends on no-home proofs and cold admission; this replay does not measure speed or establish proof completeness. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosDispatchTestSupport.java`, `ProtosPerf025H1LazyRootActivationTest.java`, `ProtosPerf032G7MinimalDirectHeaderTest.java`, `ProtosPerf025VirtualReturnHomeTest.java`, `ProtosPerf006B2D4AComposedCallTargetTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 11 modified, 0 deleted (rename detection disabled for exact path accounting). All 11 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `3fdf1e1144457526c98593565dceafcd95ecdb54`.

## 0.4.80-SNAPSHOT

- **I115-V99 — historical replay.**
  - Bypass redundant generic CallNode classification for prepared zero-argument host entry while retaining entered Context, caller provenance and B5 layout. Add host-entry arity regression coverage.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The direct host path is preserved without claiming host-boundary or suspension acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf033CanonicalCallableInteropTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `c914562306dc50786ca6805c8de8e3d614e16575`.

## 0.4.79-SNAPSHOT

- **I115-V98 — historical replay.**
  - Apply ReturnHome mode specialization to unary and SEND1 identity PICs.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The added fixed-arity paths inherit the historical ownership assumptions; no invocation regression suite was executed. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 3 modified, 0 deleted (rename detection disabled for exact path accounting). All 3 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `fb3db48c379fd2b9221614cb3fdba5ffd7ad8004`.

## 0.4.78-SNAPSHOT

- **I115-V97 — historical replay.**
  - Specialize ReturnHome handling per exact Closure-identity PIC entry into stable invocation modes; retain per-call selection when Closures merely share a target.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** PIC-specific ownership proofs require later functional acceptance; target sharing alone must not freeze a captured home. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosNonLocalReturnTest.java`, `ProtosPerf025VirtualReturnHomeTest.java`, `ProtosI115H6HostEntryConvergenceTest.java`, `ProtosI115ARuntimeAdmissionTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 9 modified, 0 deleted (rename detection disabled for exact path accounting). All 9 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `5dddba09e8bf9708830cf68facb7cb0fe159e9f3`.

## 0.4.77-SNAPSHOT

- **I115-V96 — historical replay.**
  - Restore an omitted ReturnHome ownership/suspension call-dispatch operation in the shared dispatcher.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** This one-line historical repair is preserved without treating it as proof that all call arities and suspension paths are correct. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `2c93c2508715ed5552ef1c0f7723a9be1cd1c482`.

## 0.4.76-SNAPSHOT

- **I115-V95 — historical replay.**
  - Align object storage, call selection and lexical tests. Guard canonical root call selection with both Shape and an independently invalidated selector-stability Assumption.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** A same-Shape selector rewrite must invalidate selection; creator-context retention and lexical representation remain separate acceptance concerns. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `ProtosPerf025VirtualReturnHomeTest.java`, `ProtosI115ARuntimeAdmissionTest.java`, `ProtosI115BDeferredCallerTest.java`, `ProtosPerf025ObjectModelPayAsYouGrowTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 8 modified, 0 deleted (rename detection disabled for exact path accounting). All 8 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `bcd84b7f38d46671dd8621395c68f6d53655004c`.

## 0.4.75-SNAPSHOT

- **I115-V94 — historical replay.**
  - Close owned ReturnHomes during PLAT070 continuation unwind. Use bytecode TryFinally for configured unwind exceptions and consume exact-home returns at the owning invocation boundary, including resumption.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Continuation unwind coverage is incorporated as source evidence; the replay executes no control-transfer tests. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `closure-call-and-return.protos`, `ensure-control-transfer.protos`, `nonlocal-and-escaped-return.protos`, `ProtosDispatchTestSupport.java`, `ProtosPerf006B4CStructuredEnsureTest.java`, `ProtosI143NamedObjectCallBridgeTest.java`, `ProtosI143SelectedNamedBindingTest.java`, `ProtosNonLocalReturnTest.java`, `ProtosPerf006B4ECancellationUnwindTest.java`, `ProtosPerf025VirtualReturnHomeTest.java`, `ProtosI145AConstructProtocolTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosI115ARuntimeAdmissionTest.java`, `ProtosI115BDeferredCallerTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 27 modified, 0 deleted (rename detection disabled for exact path accounting). All 27 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `19294381b56f5be226276c540240150629b1a587`.

## 0.4.74-SNAPSHOT

- **I115-V93 — historical replay.**
  - Converge Closure dispatch and B5 activation transport. Preserve positional/named argument information until cold name-aware selection freezes the packet; adjust owned ReturnHome lifetime on normal, suspended and abrupt outcomes.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Broad invocation transport changes do not independently establish full D013, ReturnHome or suspension conformance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `named-arguments.protos`, `ProtosDispatchTestSupport.java`, `ProtosI109ASharedLocalEachLoweringTest.java`, `ProtosInstructionNames.java`, `ProtosPerf006B4ATransferSubstrateTest.java`, `ProtosPerf006B4CStructuredEnsureTest.java`, `ProtosI143NamedActivationPresenceTest.java`, `ProtosI143NamedObjectCallBridgeTest.java`, `ProtosI143NamedSendSelectionTest.java`, `ProtosI143SelectedNamedBindingTest.java`, `ProtosI143SelectedSourcePreparationTest.java`, `ProtosNonLocalReturnTest.java`, `ProtosPerf006B4ECancellationUnwindTest.java`, `ProtosPerf006B4FStructuredWhileTest.java`, `ProtosI072PhaseEStructuredSendConvergenceTest.java`, `ProtosI145AConstructProtocolTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosI091NumericStructuralAdmissionTest.java`, `ProtosI107NonSuspensionFactsTest.java`, `ProtosI108BCallNDispatchTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115HStaticClosureCallTest.java`, `ProtosI115ARuntimeAdmissionTest.java`, `ProtosI115BDeferredCallerTest.java`, `ProtosTcpAcceptorActorDelegationTest.java`, `ProtosActorBootstrapTest.java`, `ProtosI158ActorBootstrapSuspensionTest.java`, `ProtosSemanticTransferFamilyTest.java`, `ProtosGuardedLookupTest.java`, `ProtosPerf025ObjectModelPayAsYouGrowTest.java`, `ProtosActivationLexicalNamesTest.java`, `ProtosLongRepresentationTest.java`, `ProtosByteIoReadDeliveryTest.java`, `ProtosFileFlowReadDeliveryTest.java`, `ProtosNetworkCapabilityTransferTest.java`, `ProtosTcpAcceptorTest.java`, `ProtosTcpListenerFoundationTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 49 modified, 0 deleted (rename detection disabled for exact path accounting). All 49 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `38dfb9cca33a7bf6743d7ee6b272ae5475b10963`.

## 0.4.73-SNAPSHOT

- **I115-V92 — historical replay.**
  - Reconcile dispatch after the main rebase, routing Actor bootstrap module/binding phases and module initialization through shared call operations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Bootstrap suspension and module READY publication remain historical behavior requiring later functional validation. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `a386898f52a19828fd06e6960092198ece440277`.

## 0.4.72-SNAPSHOT

- **I115-V91 — historical replay.**
  - Add a self-contained semantic/performance gate, case sources and a 41-root structural baseline using explicit i115 case URIs.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The gate and stored baseline are historical artifacts; this replay does not execute them or establish performance acceptance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved except for the explicitly authorized whitespace correction described below.
  - Tests added or modified (not executed): `test_i115_baseline_mapping_gate.py`, `test_i115_local_gate.py`, `test_i115_probe_build_gate.py`, `test_i115_runtime_plane_gate.py`, `test_i115_semantic_performance_gate.py`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 28 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 29 historical path transitions preserve original modes and deletion state. Blob and parent identity checks allow only the explicitly authorized one-byte whitespace correction introduced in I115-V91: `tools/i115_gate_cases/primitive-if-true.protos:20`, original blob `b29428dbbee0f06243f105627c0a7ba472abea5a`, corrected blob `06420027434dabfae0edb537abfca37225e710aa`. All other payload blobs match exactly. Root `pom.xml` and `CHANGELOG.md` receive version/record metadata edits.
  - Original implementation: `2cfc0df89ef008c9f25c10a99df681e8548514b9`.

## 0.4.71-SNAPSHOT

- **I115-V90 — historical replay.**
  - Reconcile the rebased runtime interfaces and remove obsolete activation/frame machinery across 18 files. Adapt abrupt-control transport and affected runtime/test callers to the current bytecode activation representation.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly leaves lexical-name observation temporarily unavailable through the new activation representation. Its compilation-restoration intent is not a compilation result from this replay. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 18 modified, 0 deleted (rename detection disabled for exact path accounting). All 18 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `b5c995bfb117b1c5c72ae82b3d69833c546e4819`.

## 0.4.70-SNAPSHOT

- **I115-V89 — historical replay.**
  - Set the uncached threshold to zero for semantic activation roots after lowering, entering the cached Bytecode DSL tier on first invocation.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** No benchmark or Graal graph was executed to establish a performance improvement; semantic limitations from earlier checkpoints remain. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `7d314edbfbd3d68a75283518e2c88fcddb4117c9`.

## 0.4.69-SNAPSHOT

- **I115-V88 — historical replay.**
  - Cache the frozen Prelude Array binding at Prelude construction and use the admitted Prelude for constant Array construction. Preserve the original cold missing-binding and wrong-binding checks.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Caching the admitted Prelude is not independent acceptance of alternative-Core construction or indexed protocol behavior. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `3ddda1757dbb014084ad53be89f68cbbbee3961b`.

## 0.4.68-SNAPSHOT

- **I115-V87 — historical replay.**
  - Add BinarySubscript, SetItem, MakeConstantLongArray and GetLen operations with primitive long Array storage. Copy constant arrays per evaluation, streamline stack/result handling and resolve inline control block bindings in the surrounding function scope.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly omits ordinary at/atPut protocol dispatch for non-Array receivers; contextual callback scope and lexical observation remain divergent. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 9 modified, 0 deleted (rename detection disabled for exact path accounting). All 9 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `e5bfd57bc2b789e2690e86aea306c6fbf2d74ea0`.

## 0.4.67-SNAPSHOT

- **I115-V86 — historical replay.**
  - Cache hasProperty(cachedShape, name) as propertyPresent in the SetAttribute direct specialization and use that cached Boolean as its guard.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The inherited direct-write frozen-state divergence remains; caching property presence does not resolve it. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `5cbb8395ff056ecb14ab7a1a5be2049821a4d9c6`.

## 0.4.66-SNAPSHOT

- **I115-V85 — historical replay.**
  - Move ordinary object properties onto the receiver DynamicObject shape. Use shape-cached PropertyGetter reads and PutNode writes for own properties, retain generic inherited-member fallback and extract Closure bindings freshly.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The direct write path explicitly bypasses frozen-state admission until reconciliation; shape migration is not proof of object-model compliance. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 10 modified, 0 deleted (rename detection disabled for exact path accounting). All 10 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `1b8e735878cea95f2106e4490803d9a47476b69d`.

## 0.4.65-SNAPSHOT

- **I115-V84 — historical replay.**
  - Return the exact outcome from experimental zero-argument host entry instead of routing it through general host Integer normalization, preserving the raw Long carrier.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** This changes the historical host return boundary; host interoperability and numeric normalization are not independently validated. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `c9a792fdab360baf3df400f9840ea488f1ba48f9`.

## 0.4.64-SNAPSHOT

- **I115-V83 — historical replay.**
  - Allow boolean/long/double boxing elimination and carry specialized relational results as primitive booleans into control decisions; generic comparisons retain their guest Boolean results.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original identifies the primitive Boolean as an experimental internal carrier; guest identity, projection and numeric dispatch remain separate acceptance concerns. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 6 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `88cc861113a85f5ee760f96341bad831cc011899`.

## 0.4.63-SNAPSHOT

- **I115-V82 — historical replay.**
  - Add cold caller recovery through a Truffle stack walk, register the effective callee caller need and reuse demand-driven B5 transport on later calls. Reduce eager prologue state and simplify host dispatch.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Caller recovery and lean host entry do not prove equivalence across suspension, cancellation, Futures or Actor transfer. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 6 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `c7ea10ee1d838b9c58f401e60480bbebf6d7f552`.

## 0.4.62-SNAPSHOT

- **I115-V81 — historical replay.**
  - Streamline primitive and structured control lowering: eliminate statically empty controls, inline selected literal callbacks, emit effects-only statements and allocate discard sinks lazily. Keep CallTag on dynamic dispatch rather than synthetic eliminated calls.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Static control admission still needs semantic acceptance for dynamic selection, callback activation identity and instrumentation equivalence. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `1776846b99289cda0b5fac6f2d6a1bc49ca0c122`.

## 0.4.61-SNAPSHOT

- **I115-V80 — historical replay.**
  - Replace root-wide cached-entry markers with an auxiliary per-invocation frame token and volatile readiness publication. Add a bounded elapsed-time escape during compiler preparation for non-returning or continually throwing roots.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The compilation-deferral policy remains a historical optimization; no latency or compilation improvement is established by this replay. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `775f55ec2ba16f0ee0245c43108a5ed31f8592fa`.

## 0.4.60-SNAPSHOT

- **I115-V79 — historical replay.**
  - Refine the compilation-readiness diagnostic to require an interpreted cached entry followed by a return, rather than accepting a return after an UNCACHED-to-CACHED transition.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original root-wide readiness marker is explicitly not per-invocation or safe as a concurrent production protocol. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `759fae7d8b9984d020f245826aa88822d3ca794b`.

## 0.4.59-SNAPSHOT

- **I115-V78 — historical replay.**
  - Add a reversible cold Tier-1 diagnostic that delays semantic-root compilation until the first interpreted normal return, without changing JIT thresholds or generated interpreters.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original marks this as a diagnostic, not a production fix: a root that never returns cannot become compilable under this probe. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `2cf2e603bc6512bab4fb22b4bf5b6bab3dc72110`.

## 0.4.58-SNAPSHOT

- **I115-V77 — historical replay.**
  - Replace recursive retention of caller B5 arrays with demand-driven null/Prelude/Activation caller transport. Invalidate incoming PICs when callee caller needs grow; publish only the current invocation header.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Demand-driven caller state does not independently establish context identity, ReturnHome, Task ownership or suspension equivalence. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 11 modified, 1 deleted (rename detection disabled for exact path accounting). All 12 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `2362d6889261a39b34d140bb8fb4f2be91499a0a`.

## 0.4.57-SNAPSHOT

- **I115-V76 — historical replay.**
  - Converge CALL1/SEND1 dispatch on Closure-identity PICs guarded by code-stability assumptions. Transport receiver separately, share fixed-arity dispatch and remove legacy invocation preparation overhead.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly loses exact inherited methodHome on the direct selection path and omits historical ReturnHome preparation, terminal-suspension translation and early numeric projection. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `65ac24a85e031289babd083eb6e44b2ae1b9a45b`.

## 0.4.56-SNAPSHOT

- **I115-V75 — historical replay.**
  - Add CopySuppliedArguments for an entire contiguous range of LOCAL positional parameters without defaults/rest bindings. Add experimental direct unary operand and call emission using the existing invocation transport.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The direct unary path deliberately does not compose a continuation returned by the callee; the original calls this a temporary invocation-semantic divergence. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 2 modified, 0 deleted (rename detection disabled for exact path accounting). All 2 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `48d03199e749e4477c9827fec15538464e3be37e`.

## 0.4.55-SNAPSHOT

- **I115-V74 — historical replay.**
  - Introduce direct GetAttribute, SetAttribute and CreateAttribute Bytecode DSL operations. Keep physical attribute writes void and preserve consumed expression results in the lowerer; separate explicit attributes from lexical write targets.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original SetAttribute fast path explicitly bypasses frozen-state admission and retains internal numeric carriers pending semantic reconciliation. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 5 modified, 0 deleted (rename detection disabled for exact path accounting). All 5 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `29d9802de950f9e58831f9db6e155259998c0503`.

## 0.4.54-SNAPSHOT

- **I115-V73 — historical replay.**
  - Unify lexical binding creation/write emission by storage class and avoid preserving unused results. Keep NAME/MEMBER creation on the named-slot path; write LOCAL/CELL bindings directly. Compute continuation-scratch needs from the expression subtree.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Synchronous classification and omitted continuation scratch are historical implementation choices, not proof of suspension or cancellation correctness. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 1 modified, 0 deleted (rename detection disabled for exact path accounting). All 1 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `56d823d13891919f0d961adc94e9ceaf664a8d5a`.

## 0.4.53-SNAPSHOT

- **I115-V72 — historical replay.**
  - Lower numeric operands directly and plan physical inline storage before the prologue. Promote captures owned only by inline regions from CELL storage to root LOCAL storage; avoid result stores for discarded expressions and synchronous numeric operations.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The original explicitly records that promoted inline captures appear as plain locals and do not provide the old shared activation-cell introspection. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 2 added, 10 modified, 0 deleted (rename detection disabled for exact path accounting). All 12 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `39da87599a72cad1d75a45e09f833a3ddd820088`.

## 0.4.52-SNAPSHOT

- **I115-V71 — historical replay.**
  - Unify conditional and loop lowering through structured Bytecode DSL operations and CanonicalControlCondition. Encode selector arity, polarity and operand roles in compile-time rows; validate canonical Boolean conditions without truthiness or automatic Future adoption.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** These internal control paths bypass ordinary selector sends; custom selection and suspendible callback equivalence remain unaccepted. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - Tests added or modified (not executed): `ProtosI115StructuredControlSmokeTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 1 added, 8 modified, 0 deleted (rename detection disabled for exact path accounting). All 9 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `2e6ab63f097caa479e679842e670282ff869da79`.

## 0.4.51-SNAPSHOT

- **I115-V70 — historical replay.**
  - Remove superseded Boolean/while execution infrastructure and narrow the remaining Boolean control table to native not/and/or behaviors. Consolidate root-analysis facts and the unified control emitter.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** Infrastructure removal does not restore dynamically overridden conditional or loop methods. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - No test files are added or modified by this historical commit. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 7 modified, 0 deleted (rename detection disabled for exact path accounting). All 7 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `530c73a8cb24cd8cd14fce88b9bf78b8aa01ac4d`.

## 0.4.50-SNAPSHOT

- **I115-V69 — historical replay.**
  - Migrate 26 test/helper files to the unified Bytecode DSL lowering: native parameter locals/cells, shared return epilogue, module binding reads and current instruction topology. Retain guest semantic assertions separately from retired implementation-layout assertions.
  - Intended semantic baseline: message syntax and selection/evaluation rules, signed-64 `long`/`Long` Integer carriers, live lexical capture and ordinary callable behavior. Internal specialized operations do not authorize new guest semantics.
  - **Historical semantic limitations and divergences:** The migrated parameter tests explicitly retain the known D179 divergence: reflected Closure contexts expose NAME bindings while LOCAL/CELL removal and recreation remain incomplete. D013, D179 C0, D197-C, dynamic selection, lexical captures, ReturnHome, suspension, cancellation, Futures, Task/C-prime and Actor transfer are not independently certified or declared closed by this replay. Historical code is preserved without repairs.
  - Tests added or modified (not executed): `ProtosInstructionNames.java`, `ProtosPerf025H1IndexedParameterEstablishmentTest.java`, `ProtosPerf025CallbackConsumerSpecializationTest.java`, `ProtosBug013FrameLexicalAuthorityMaterializationTest.java`, `ProtosI068Slice5CapturedMaterializedLexicalLoweringTest.java`, `ProtosPerf025FrameMaterializationSliceTest.java`, `ProtosPerf037CCapturedLexicalReadTest.java`, `ProtosPerf025CompactCalleeExecutionTest.java`, `ProtosBug018FrameLexicalAuthorityReadAfterOwnerTierTransitionTest.java`, `ProtosI075DLexicalAuthorityCurrentBytecodeNodeTest.java`, `ProtosPerf012FrameLexicalLayoutTest.java`, `ProtosPerf025D179LexicalMembershipStabilityReadTest.java`, `ProtosPerf028AResolvedCurrentLexicalWriteTest.java`, `ProtosPrimitiveSlotWriteRegressionTest.java`, `ProtosI101BLocalBindingBuilderOracleTest.java`, `ProtosI101CIndependentBuilderReferenceTest.java`, `ProtosI101ProfileSpecializedLoweringTest.java`, `ProtosI112TailContinuationTest.java`, `ProtosI115H7MethodCallConvergenceTest.java`, `ProtosI115HStaticClosureCallTest.java`, `ProtosI115PCompactBooleanWhileTest.java`, `ProtosI115RFactorialCaptureTest.java`, `ProtosPerf040E1NumericOperationReconciliationTest.java`, `ProtosI115BDeferredCallerTest.java`, `ProtosI115UnaryPICConvergenceTest.java`, `ProtosI068Slice6DebuggerReflectionProjectionTest.java`. No Protos tests, builds, Maven commands or benchmarks were run during this replay.
  - Historical file transitions: 0 added, 26 modified, 0 deleted (rename detection disabled for exact path accounting). All 26 original paths retain their exact Git blobs/modes or deletion state; reconstructed parent blobs/modes also match the original parent. Only root `pom.xml` and `CHANGELOG.md` receive replay metadata edits.
  - Original implementation: `47b78f3c6be248c68c42a7661cd52302944c3c86`.

## 0.4.49-SNAPSHOT

- **I115 — retire compact-root lowering; use a single GraalPy-shaped Bytecode DSL path (historical).**
  - Remove the separate experimental compact-root emitter and its repeated
    control and numeric lowering. `CanonicalToBytecodeLowerer` now routes
    ordinary and previously compact source roots through one Bytecode DSL
    lowering strategy, using the existing internal structured `ifTrue`,
    `ifFalse`, `ifTrueIfFalse`, `whileTrue` and unified Number/RichCompare
    operations. The historical source changes are replayed unchanged; this
    version does not independently prove the correct guest semantics.
  - Retire the experimental static/minimal unary frame argument layouts in
    `ProtosFrameArguments` and compact-only root/result classifications.
    Consolidate closure parameter access, source-root execution and host
    result transport around the remaining B5 invocation contract; retain
    signed-64 `long`/`Long` Integer and direct `Double` Float from V66.
  - Rework `ReadGlobal` for own module roots and captured-module reads with
    cached module-context/Closure identities and physical lexical depth.
    Add `ProtosExperimentalWriteGlobalNode` (`SelectWriteGlobal`): select the
    module NAME destination before evaluating the RHS, hold its fixed
    `ProtosModuleBindingLocation`, check runtime presence and signal
    `SlotNotFound` if absent. The write then uses the already-selected
    location rather than resolving a different name after RHS side effects.
  - Delete twelve obsolete numeric/compact-only classes, including
    `ProtosNumericCoreAdmission`, `ProtosPrimitiveNumericSendFastPathsBase`,
    `ProtosNumericAddNode`, `ProtosNumericDivideNode`,
    `ProtosNumericLessNode`, `ProtosNumericGreaterNode`,
    `ProtosExperimentalLessNode` and
    `ProtosExperimentalNumberInPlaceAddNode`. Retain the shared
    `NumberDivide` and `RichCompare` nodes from V65. One new source file is
    introduced, thirteen others are modified and twelve are deleted.
  - **Historical semantic limitations and divergences:** V67's D179 C0
    lexical classification is not fully correct for dynamic `Candidate`
    presence, `LOCAL`/`CELL` removeSlot and recreation, or nearer-scope
    shadowing; this refactor does not restore those behaviors. `ReadGlobal`
    and `SelectWriteGlobal` use static module ownership and do not recover
    arbitrary dynamic lookup retargeting. Closure captures, parallel Actor
    projection, context identity and non-local ReturnHome transfers still
    require separate semantic acceptance. Internal Boolean controls can
    bypass overridden `ifTrue`/`whileTrue` methods, while D013 `Object.call`
    override behavior remains independently unresolved. Suspension,
    cancellation, terminal Futures, Task/C-prime ownership, D197-C
    BigInteger prototype delegation, dynamic numeric dispatch, and the
    `Double` migration remain separately unverified. The removal of legacy
    operations does not itself prove runtime correctness or a performance
    improvement. No tests, Maven build, Graal compiler graphs or benchmarks
    were run after this version bump in the historical replay.
  - Original implementation: `100e03e479ddf33d14b5d0d02dee492a0c4419ea`.
    All 26 original source blobs and Git modes are preserved byte-for-byte;
    only root `pom.xml` and `CHANGELOG.md` receive versioned metadata edits.

## 0.4.48-SNAPSHOT

- **I115 — GraalPy-style NAME/LOCAL/CELL lexical storage convergence (historical).**
  - Replace the earlier frame-authority/storage-selection infrastructure
    with one compile-time storage classification in `CanonicalLexicalScope`:
    `NAME` for module ROOT declarations in the module context, `MEMBER` for
    object-body members, `LOCAL` for uncaptured Closure bindings held directly
    by Bytecode DSL locals, and `CELL` for Closure bindings captured through
    nested Closure boundaries. `CanonicalBindingAnalyzer` records free cells
    in deterministic order and distinguishes `Resolved`, `CapturedResolved`,
    `Candidate` and `Dynamic` identities without selecting storage at runtime.
  - Add `ProtosLexicalCell`, a shared-by-reference guest-value cell with Java
    `null` exclusively marking an uninitialized binding; a guest null value
    remains distinct. `ProtosClosureValue` and `ProtosActivation` carry arrays
    of captured cells, and B5 invocation arguments expose those cells to the
    callee. Repeated captures share the same actual cell rather than copying
    a frame slot, context or a captured value. Module `NAME` reads use
    `ProtosModuleBindingLocation` with a specialized `DynamicObject` getter;
    removal/recreation of the module slot can be observed by its NAME path.
  - Retire `ProtosCapturedLexicalAccess`,
    `ProtosFrameLexicalBindingAuthority` and `ProtosFrameLexicalLayout`.
    Rework root operations, name lookup, lexical capture and assignments,
    parameter binding and source lowering around their single preselected
    storage. Preserve the explicit `MEMBER` path and dynamic NAME lookup.
    Add `ProtosI115LexicalStorageConvergenceTest` and update the canonical
    binding analyzer tests; these historical tests are not executed here.
  - **Historical semantic limitations and recorded divergences:** D179 C0
    presence and shadowing are NOT fully preserved by this change. A
    statically classified `LOCAL` or `CELL` does not track `removeSlot` and
    recreation through an observed Context, and a `Candidate` read before
    its binding point can raise an Error instead of finding an outer name.
    Classified captured cells do not dynamically retarget to late nearer
    bindings. Parallel Closure projection shares cells rather than providing
    isolated copies, leaving Actor confinement and cross-Actor transfer
    semantics independently unverified. The new bytecode storage model is
    not proof of full lexical semantics, stable context identity or all
    return/closure cases. D013 `Object.call` overrides, Boolean control
    selector overrides (`ifTrue`/`whileTrue`), `ReturnHome`, non-local
    control transfer, suspension, cancellation, terminal Futures,
    Task/C-prime ownership, D197-C BigInteger prototype delegation and
    numeric behavior remain separate acceptance concerns. Integer is a
    semantic `long`/`Long` value (not a guest `int` lane); Float now uses
    direct `Double`, as in V66. No tests, Maven build, compiler graphs or
    benchmarks have been run in this versioned replay after the version
    increment; no performance gain or full conformance is claimed.
  - Original implementation: `3b59add7397d75038922f6498c2028ddedae9ee6`.
    Sixteen modified files, three new files and three deletions are replayed
    as exact historical Git blobs and modes. Only root `pom.xml` and
    `CHANGELOG.md` receive versioned metadata edits.

## 0.4.47-SNAPSHOT

- **I115 — GraalPy-style direct `double` as the semantic Float representation (historical).**
  - Normalize ordinary Float values to a direct Java `Double`: `ProtosNumericValueSupport.floating`
    now returns `Double.valueOf`, `isCurrentFloat` recognizes both `Double`
    and the legacy `ProtosFloatValue`, and `guestValue` no longer boxes a
    `Double` into a representation object. A direct `Double` is an authentic
    Protos Float in every invocation lane, rather than a temporary carrier.
    Protos Integer remains signed-64 `long`/`Long`, not a guest `int` lane.
  - Make numeric family identity and hash agree across direct `Double` and
    legacy boxed Float; distinguish negative zero from positive zero by raw
    IEEE-754 bits and normalize NaN identity. Copying/transferring a direct
    immutable Float requires no representation allocation. `ProtosValueLookup`
    admits `Double` and delegates method lookup to the observing Prelude's
    Float prototype, preserving the normal method lookup home.
  - Update numeric comparison and equality, fast-path family checks, the
    standard Float/Integer/Fraction conversion protocols, mixed arithmetic,
    exact-to-binary64 rounding, Complex arithmetic and transfer descriptors,
    `ProtosSquareRoot`, and packed `ProtosMatrixValue` read/write/unpack to
    recognize the direct Float representation. Foreign binary64 admissions
    and actor value transfer also treat `Double` as a guest number, not an
    impermissible host carrier.
  - Add `ProtosI115DoubleSemanticTest` for direct Double family membership,
    legacy-object identity/hash equivalence, negative-zero/NaN bits and
    allocation-free copying. Reconcile existing numeric conversion, sqrt,
    Complex, matrix, foreign, value-lookup and actor-transfer test expectations.
    All original tests are preserved byte-for-byte and are not executed during
    this versioned replay.
  - **Historical semantic limitations:** this is a representation migration,
    not a complete semantic acceptance of Float arithmetic, equality,
    signed zero, NaN, infinities, overflow, precision, mixed Integer/Fraction
    and BigInteger operations, conversion, prototype delegation, foreign
    boundaries or actor transfer. The legacy `ProtosFloatValue` remains
    recognized; callers outside this commit may still rely on boxed forms.
    D197-C Context-owned BigInteger Prelude and dynamic numeric delegation,
    D013 `Object.call` overrides, D179 C0 lexical binding, unconditional
    `ifTrue` / `whileTrue` internal lowering, `ReturnHome`, non-local control
    transfers, suspension, cancellation, terminal Futures and Task/C-prime
    ownership remain independently unverified. No tests, Maven builds, Graal
    compiler graphs or benchmarks are run after this version increment. No performance improvement or full semantic conformance is claimed.
  - Original implementation: `b67281510e29c65ed9671167053f39ba2644bb46`.
    Nineteen original modified files and one new test are reproduced as
    exact Git blobs with their modes. Only root `pom.xml` and `CHANGELOG.md`
    receive versioned metadata edits.

## 0.4.46-SNAPSHOT

- **I115 — unified GraalPy-style numeric DSL operators and result projection (historical).**
  - Register five new Bytecode DSL operations: `NumberDivide` and
    `RichCompareLt`, `RichCompareLe`, `RichCompareGt`, `RichCompareGe`.
    The new nodes specialize `long`/`Long` and supported floating numeric
    operands, with a cold composable generic send for other guest values.
    Integer `/` returns a signed-64 quotient directly only for exact,
    nonzero divisions without `Long.MIN_VALUE / -1` overflow. Nonintegral
    results, zero and overflow defer to guest division semantics rather
    than silently truncating a result.
  - Route both ordinary and admitted compact numeric lowering through the
    same DSL `NumberAdd`, `NumberSubtract`, `NumberMultiply`, `NumberDivide`
    and `RichCompare` operations where selected. Evaluate receiver and
    argument once, in source order. Compose any suspended generic result
    through `emitDispatchedContinuationComposition` before exposing the
    completed value, including the canonical Boolean branch condition.
  - Add `ProtosFunctionCallDispatchers.sendOneComposable`: the cold
    generic operator selects a guest method through `GetMethod` and the
    shared call dispatcher without prematurely rejecting a suspended
    continuation. Move completed primitive carrier projection to the
    call-site contract with `projectForCaller`; direct callee epilogues
    return raw outcomes, while an ordinary observable host call boundary
    materializes guest Float and other necessary guest representations.
    `ProtosClosureInvoker` establishes an entered Truffle Context for
    synchronous Java-to-guest calls only when one is not already entered.
  - Reconcile historical PERF040 numeric-operation structure, I115-B
    deferred-caller carrier expectations, and complex-number semantics
    after adopting `Long` as the physical SmallInteger representation.
    Those original tests are preserved byte-for-byte, not executed here.
  - **Historical semantic limitations:** this commit does not eliminate
    all legacy compact numeric fallback operations. The compatibility
    MISS/dispatch route remains for some arithmetic selectors, pending
    further convergence. Generic division, comparison, custom operator
    selection, dynamic prototype overrides, mixed types and exact
    Fraction/BigInteger edge cases require independent conformance.
    Suspension, cancellation, terminal continuations, Task/C-prime,
    lexical captures, `ReturnHome`, non-local returns, D179 C0 and the
    D013 `Object.call` divergence remain separate open concerns. The
    Context-owned BigInteger Prelude / D197-C delegation and the earlier
    unconditional `ifTrue` / `whileTrue` internal lowering also remain
    unverified. Guest integers are signed-64 `long` / `Long` (no guest
    `int` lane). No tests, Maven builds, Graal BGV traces or benchmarks
    were executed after the version bump. No performance or full semantic
    conformance claim is made for this historical replay.
  - Original implementation: `937addb1f06d51a232b7e4270db7bf94cda2dd11`.
    Seven modified and five newly added source/test blobs and their Git
    file modes are preserved; only root pom.xml and CHANGELOG.md differ.

## 0.4.45-SNAPSHOT

- **I115 — experimental lazy promotion of live-frame lexical authority (historical).**
  - Introduce `RootFacts.admitsLazyFrameAuthority` alongside
    `requiresPersistentFrameAuthority` in `CanonicalCompilationFacts`. For
    qualifying ordinary Closure roots, start with frame-native locals even
    if persistent lexical authority may later be needed. The admission proof
    requires a matching lexical scope/body and fails closed for module roots,
    parameter defaults, `Candidate` or `Dynamic` own-name lookup, foreign
    ownership, Object construction, `compose` and other unproven demands.
  - Add the `EnsureLiveFrameLexicalAuthority` Bytecode DSL operation and the
    `ProtosFrameLocalBindings.ensureLiveFrameLexicalAuthority` transition.
    The lowerer inserts it **before** creating a creator-capturing Closure or
    observing the `context` intrinsic, rather than at root entry. Noncapturing
    Closures and ordinary frame-local reads and writes need no promotion.
    Roots that fail static admission retain the existing
    `InstallFrameLexicalAuthority` entry prologue.
  - Recognize an already-installed authority by its root and frame layout
    before calling `frame.materialize()`. Promotion preserves the executing
    activation and uses that root's live frame; a second capture/observation
    does not install another authority, and no `VirtualFrame` is retained.
    `ProtosFrameLexicalBindingAuthority.isDeclaredBy` supports this proof.
    The lowerer saves/restores its per-root lazy-state during nested lowering.
  - Add `ProtosI115LazyCapturedFrameTest` and extend the BUG013 and PERF025
    suites. The historical tests cover capture-before-creation ordering,
    escaped mutable captures, sibling state, context identity, dynamic
    presence and removal/recreation, assignment effects, non-local returns,
    completed ReturnHome errors and single-authority installation.
    These tests were **added but not executed** during this versioned replay.
  - **Historical semantic limitations:** this is an experimental admission
    and publication policy, not proof of all capture and frame lifetime paths.
    Dynamic `Candidate` presence, shadowing, D179 C0 lexical ownership,
    `ReturnHome` observability, non-local return, suspension and cancellation,
    Task/C-prime transfers and module/foreign contexts require independent
    conformance. The existing D013 / `Object.call` divergence and unconditional
    `ifTrue` / `whileTrue` internal lowering may still bypass user-overridden
    methods; the Context-owned BigInteger factory and D197-C prototype
    delegation remain separate concerns. Guest Integer is signed-64
    `long` / `Long`, not a guest `int` tier. No runtime tests, Maven build,
    BGV captures or benchmarks were executed after this historical version
    bump, and no performance or full-conformance claim is made.
  - Original implementation: `94d56ec200f1486d86c2d1f8f00b643eab12c4e3`.
    The seven modified source/test blobs and one new test blob retain the
    original content and Git modes; only Maven version and changelog differ.

## 0.4.44-SNAPSHOT

- **I115 — unified Closure inlining and recursive captured-control callbacks (historical).**
  - Use `i115AdmitsInlineClosure` as the common static admission policy for
    immediately invoked zero-argument Closure literals and structured Boolean
    callbacks, including `ifTrue` and `whileTrue`. Refuse syntactic inlining
    when lexical capture, `ReturnHome` or persistent frame authority cannot
    be proved; dynamic/nonliteral closures still use dispatched callable
    execution. Consolidate execution through `emitI115ClosureInvocation`
    and the renamed `emitI115InlineClosureBody`, keeping a fresh Closure
    for rejected callbacks instead of silently applying a second compact policy.
  - Extend `CanonicalBindingAnalysis` with owner-and-depth proofs for
    inlined module-owned `CapturedResolved` global reads and for
    `CanonicalBindingResolution.Candidate` reads. Candidate is **not**
    an assertion of runtime presence: preserve named, presence-aware lookup
    and shadowing at the physical parent. Reads and writes have intentionally
    different admission policies; captured assignments continue to require
    a separate direct-parent proof. Emit `ReadGlobal` with the corrected
    lexical depth after the callback activation is eliminated.
  - Add optional `protos.i115.traceInlineAdmission` diagnostics for lexical
    admission and capture proofs. Add
    `ProtosI115FactorialControlInliningTest`, a structural oracle requiring
    the exact `factorial(20)` value `2432902008176640000` and three physical
    Bytecode DSL roots (module, factorial and run) rather than a fourth
    physical root for the `ifTrue` callback. The historical test is present
    but **was not executed** during this versioned replay.
  - **Historical semantic limitations:** admitting Candidate reads requires
    independent acceptance of runtime presence, shadowing, D179 C0 lexical
    ownership and published binding behavior; a name/depth proof is not a
    general PRESENT proof. Inlined recursive captures, assignments, closure
    identity and non-local control transfer still require conformance.
    The earlier unconditional `ifTrue` / `ifFalse` / `ifTrueIfFalse` /
    `whileTrue` lowering may bypass user-defined selector overrides and
    ordinary dynamic message selection. D013 / `Object.call` divergence,
    `ReturnHome` observability, suspension, cancellation, Task/C-prime
    lifetime and Context-owned BigInteger / D197-C numeric delegation also
    remain unverified. Signed-64 guest Integer uses `long` / `Long` and no
    guest `int` tier. No runtime tests, Maven build, compiler graph captures
    or benchmarks were run after this version bump; this historical commit
    does not establish full semantic conformance or a performance gain.
  - Original implementation: `ab20a890f74a6d117f3b653055d107456fe880aa`.
    Both modified production blobs and the newly added test blob and Git modes
    are reproduced exactly, with only version metadata and changelog changed.

## 0.4.43-SNAPSHOT

- **I115 — unified Bytecode DSL Boolean branches and `whileTrue` lowering (historical).**
  - Replace separate compact and general Boolean-control emitters with the
    single `emitI115UnifiedControl` in `CanonicalToBytecodeLowerer`. Lower
    `ifTrue`, `ifFalse`, `ifTrueIfFalse` and `whileTrue` as internal
    `IfThen` / `IfThenElse` / `While` Bytecode DSL control rather than an
    ordinary selector send or Boolean method activation.
  - Consolidate ordinary and compact callback selection. Stage eligible
    non-inline operands left to right, then select the callback using
    `ExperimentalCanonicalBooleanCondition`; reuse the existing I095
    lexical/activation proof for normal-root inline literal callbacks.
    Retain the generic Closure call dispatcher with continuation transport
    for callbacks that cannot be inlined. Compact roots continue to use
    their admitted literal callback bodies without allocating a Closure.
  - Add `emitI115ProvenInlineCallback` to preserve isolated callback lexical
    bindings, source statement tags and nested invocation lowering; restore
    previous callback-local compiler state in `finally`. The same lowering
    owns both conditional branches and loop bodies; remove the older
    `emitExperimentalCompactWhile`, `emitExperimentalCompactBooleanControl`,
    `emitExperimentalCompactBooleanDispatch` and associated branch emitters.
  - **Historical semantic limitations:** the unified internal selection
    bypasses user-defined `ifTrue` / `ifFalse` / `ifTrueIfFalse` / `whileTrue`
    method overrides and normal selection for noncanonical receivers.
    `ExperimentalCanonicalBooleanCondition` may reject an ordinary guest
    object instead of dispatching its selector. Requiring fixed positional
    callbacks without spread is not a general send-equivalence proof.
    Eager/staged callback operand evaluation, the timing of captures, result
    semantics, lexical publication, non-local returns and loop iteration
    ordering require separate acceptance. The I095 admission proof does not
    certify all callback shapes or all `D179 C0` lexical cases.
  - Existing `D013` / `Object.call` dispatch divergence remains distinct.
    `ReturnHome` observability, suspension, cancellation, Task/C-prime
    ownership, `D197-C` Context-owned BigInteger numeric delegation and
    signed-64 `long`/`Long` carrier correctness remain unverified by this
    commit. There is no guest `int` numeric tier. No runtime tests, Maven
    build, Graal compiler graphs or benchmarks were executed after the
    version bump during this historical replay; no performance improvement
    or complete semantic conformance is claimed.
  - Original implementation: `75c3e289e083553ee0a9fd5e13d6443b49ce8738`.
    The sole original source blob and its Git mode are reproduced exactly.

## 0.4.42-SNAPSHOT

- **I115 — Bytecode DSL `ifTrue` control and primitive root-frame reads (historical).**
  - Lower a unary `ifTrue` send via `emitI115IfTrueScalar` into the
    Bytecode DSL `IfThenElse` control structure, rather than entering
    `GetMethod(ifTrue)` or a Boolean method activation. Stage the receiver
    and callback-producing expression once, in that order; use
    `ExperimentalCanonicalBooleanCondition` to select the true branch.
    The true branch invokes the callback through the shared dispatcher and
    continuation transport, while the false branch produces guest `null`
    after evaluating, but not invoking, the callback.
  - Change the experimental compact Boolean dispatch to use its structured
    control path without the previous `IsCanonicalBooleanValue` fallback
    and ordinary method-send MISS branch. Dynamic comparisons yielding
    canonical Booleans are covered by the added factorial and `ifTrue`
    source tests. Their historical addition does not mean they have run
    during the versioned replay.
  - Add a constant `localOffset` to `ReadRootFrameLocal`; use
    `BytecodeNode.getLocalValue(bytecodeIndex, frame, localOffset)` in
    compact and published-present specializations instead of
    `LocalAccessor.getObject`. Adjust the lowerer and the D179 / I101
    independent-builder test sites to supply their frame-layout offsets.
  - **Historical semantic limitations:** unconditional internal lowering
    of `ifTrue` can bypass a user-defined method override or a noncanonical
    receiver's ordinary message selection. It does not establish full
    Boolean-control behavior for all receiver shapes, inherited lookup or
    error signaling. This is separate from the existing D013 / `Object.call`
    divergence. Direct frame reads still require D179 C0 lexical binding
    acceptance and correct materialization after publication. `ReturnHome`
    proof, suspension, cancellation, Task/C-prime ownership, non-local
    control transfer, and Context-owned BigInteger / D197-C prototype
    delegation remain unverified. Guest Integer uses `long` / `Long`, with
    no guest `int` tier. No tests, Maven build, Graal compiler graphs or
    benchmarks were executed after the version bump in this historical
    replay, and no performance or full-conformance claim is made.
  - Original implementation: `64ebc59bb8b8a8e754dd144f4cf4231b09b8462d`.
    All six original source/test blobs and Git modes are reproduced intact.

## 0.4.41-SNAPSHOT

- **I115 — cached non-capturing Closure materialization (historical).**
  - Add the `nonCapturingCached` specialization to the Bytecode DSL
    `MaterializeCurrentClosure` operation. It is admitted only when a
    literal neither captures its creator Context nor may observe its
    invocation `ReturnHome`; the source execution-plan cell is the PIC key.
  - Cache the frozen `ProtosClosureExecutionPlan` from the identity of its
    `ProtosClosureExecutionPlanCell` with `@Cached`, limit `3`. Reuse that
    plan without reading the plan cell on every hit, but still construct a
    **fresh** `ProtosClosureValue.experimentalNonCapturing` per invocation.
    Neither the Closure nor lexical/caller state is retained by the cache.
  - Preserve `nonCapturing` as the general specialization using
    `replaces = "nonCapturingCached"` after saturation; capturing and
    ReturnHome-observing Closure paths are unchanged by this commit.
  - **Historical semantic limitations:** this PIC does not establish that
    the full guest semantics have recovered. D013 / `Object.call` still
    distinguishes implicit direct source-Closure calls from an explicit
    instance-local `call` override. Correct `ReturnHome` proof and
    publication, suspension and cancellation, Task/C-prime ownership,
    non-local control transfer and D179 C0 lexical binding remain subject
    to independent acceptance. Context-owned BigInteger promotion and
    D197-C numeric-prototype delegation likewise remain unresolved.
    Guest Integer stays `long` / `Long` (signed 64 bit), not a Java `int`
    guest lane. No runtime tests, build, compiler graphs, or benchmarks
    were executed during this historical replay; no performance claim.
  - Original implementation: `2354f61720c9a2bd8931cfb66c3b3539a99c6f15`.
    Its sole source blob and Git mode are preserved exactly.

## 0.4.40-SNAPSHOT

- **I115 — opt-in Tier 2 compiler graph witness for run() (historical).**
  - Add `ProtosI115Tier2RunGraphTest`, an opt-in compiler regression
    that compiles the concrete `run()` root for a unary Closure identity
    call and selects its own fresh BGV graph at the `After TruffleTier`
    phase using Graal's graphio parser. It checks the selected root's
    optimized CallTarget, cached Bytecode DSL tier, and natural Tier 2
    compilation after 2,001 (`2001`) invocations, rather than consulting a prebuilt
    graph summary.
  - The executable assertions require `LoadFieldNode=0` and
    `IsNullNode=0` on that selected compiled graph. The test also reports
    `I115_RUN_TIER2_TOTAL_NODES`, but does **not** assert total nodes < 50,
    notwithstanding the original commit's 'under 50 nodes' title. Do not
    misrepresent the title as a measured acceptance criterion.
  - Add `tools/i115_tier2_run_graph.sh` to run the witness with the GraalVM
    JDK compiler module, synchronous Truffle compilation, stable root
    identity and a fresh dump directory. The test is normally skipped
    unless `protos.i115.graphCapture=true` is provided. Invoking this
    historical script creates files under `target/truffle-compilation/`;
    this replay does not run it or generate such artifacts.
  - **Historical semantic limitations:** a Tier 2 graph node census does
    not establish guest correctness, dynamic `Object.call` / D013 dispatch,
    ReturnHome, suspension, cancellation, Task/C-prime ownership, non-local
    control transfers, D179 C0 lexical behavior, or D197-C numeric-prototype
    delegation of the Context-owned BigInteger factory. The signed-64
    Integer representation remains `long` / `Long`; no Java int guest
    integer lane is introduced here. No runtime tests, builds, compiler
    captures, graph measurements, or benchmarks were executed during this
    versioned replay; neither <50 total nodes nor the zero-node assertions
    are claimed as observed results here.
  - Original implementation: `cfb7ab8d266df7127965c9a3bb3aecea667099dc`.
    Both original additions are preserved byte-for-byte, including
    executable content and test assertions.

## 0.4.39-SNAPSHOT

- **I115 — proof-driven null ReturnHome for direct Closure invocation (historical).**
  - Introduce the compilation-final `returnHomeProvenUnobservable` fact on
    `ProtosBytecodeRootNode`. The lowerer records the result of
    `!compilationFacts.mayObserveReturnHome(activationDefinition)` for each
    source-Closure activation root at construction, rather than inspecting
    the Closure execution plan on each cached direct call.
  - `ProtosFunctionCallDispatchers` passes a `null` ReturnHome in the B5
    header only when it has a resolved callee root with the recorded
    unobservability proof. Other calls continue to obtain the invocation's
    normal semantic ReturnHome from the Closure. A fast no-home entry can
    therefore avoid allocating the unobservable marker on initial entry.
  - Teach `ProtosFrameArguments` to recognize a null ReturnHome in compact
    and deferred B5 headers, and to materialize `ProtosReturnHome.unobservable()`
    only if the slow semantic path actually requires a home object.
  - **Historical semantic limitations:** `null` is an internal B5 carrier,
    not a guest-facing value. The proof relies on the lowerer's analysis
    of the Closure's lexical subtree, including defaults and nested Closures;
    this historical replay does not demonstrate its completeness under
    dynamic mutation, non-local return, or unusual control transfers.
    D013 / `Object.call` still lets implicit source-function invocation
    bypass instance-local `call` overrides. suspension, cancellation,
    Task/C-prime ownership, D179 C0 lexical behavior, and ReturnHome
    propagation after resumption require independent acceptance. Context-
    owned BigInteger creation, D197-C numeric-prototype delegation, and
    the long/Long-only Integer lane are separate concerns; no correctness,
    performance or allocation benefit has been measured in this replay.
    No build, tests, compiler graphs or benchmarks were run after bumping
    the version.
  - Original implementation: `339fd0102d12b419e3d5e97ab4e5ece881d91751`.
    All four original production blobs are reproduced without modification.

## 0.4.38-SNAPSHOT

- **I115 — secondary RootCallTarget PIC after unary Closure-identity saturation (historical).**
  - Re-enable a secondary `callFunctionCachedCt` specialization in
    `ProtosFunctionCallDispatchers.FunctionCachedCallNode`: once the
    unary Closure-identity cache saturates, cache the prepared executable
    `RootCallTarget` and its `DirectCallNode`, not the Closure instance or
    its captured lexical environment. Different Closures sharing the
    same source definition may therefore enter the same physical root,
    while the current Closure and its actual captures travel in the B5
    arguments at every call.
  - Bound the secondary target PIC to three entries, checking the
    entered Context, the already-prepared plan, the plan's language,
    the need for Context-local projection, and the selected effective
    call target. Deferred plans and foreign/projection-required plans
    remain on the general resolver; there is no preparation in a guard.
    The `@Megamorphic` fallback still handles other target shapes.
  - Add a regression witness that repeatedly invokes fresh Closure
    instances with different captured offsets and different source
    targets beyond cache limits. The test was added in the historical
    implementation, but was not executed in this versioned replay.
  - **Historical semantic limitations:** this additional direct-call PIC
    does not repair D013 / `Object.call`: an implicit source-Closure
    invocation may bypass an instance-local `call` override, whereas an
    explicit `object.call(...)` send still selects the override.
    `ReturnHome`, suspension, cancellation, Task/C-prime ownership,
    non-local control transfers and D179 C0 lexical behavior require
    independent acceptance. The earlier Context-owned BigInteger
    factory and D197-C numeric-prototype delegation remain separate
    concerns. Protos uses `long`/`Long` for signed-64 Integer values;
    nothing in this replay establishes compiled performance or full
    semantics. No tests, build or benchmarks were run after the bump.
  - Original implementation: `175ff17945d91e63e5e0a7b95e6eacb6ad06eae1`.
    Both source/test blobs are reproduced exactly, without alterations.

## 0.4.37-SNAPSHOT

- **I115 — GraalPy-style unary Closure PIC quickening (historical).**
  - Restore an identity-keyed, weakly cached source-Closure `CallUnaryMethod`
    direct PIC: an installed `callPFunction` entry matches the concrete
    Closure, not just its shared execution plan, and uses the prepared
    `cachedPlan` and stable `RootCallTarget` for the direct call.
  - Raise the experimental unary PIC limit to four entries. Once four
    distinct Closure identities have been seen, the `@Megamorphic`
    specialization `callSourceMegamorphic` takes over through the common
    `ProtosFunctionCallDispatchers.CallNode` and the B5 call layout.
    Retain single-Context and prepared-plan restrictions on the direct hit;
    source-function fallback is restored rather than disabled.
  - Reconcile the deferred-caller test with identity-cache saturation:
    the underlying target is checked independently, not inferred from a
    remaining direct cache entry. Add a 101-call structural witness for
    quickening (`c.CallUnaryMethod$CallPFunction` on the first four calls)
    and the generic operation after saturation. The witness was added
    historically, but has not been executed during this versioned replay.
  - **Historical semantic limitations:** the preceding D013 / `Object.call`
    behavior still lets direct source-function calls bypass a local `call`
    override, even though an explicit `object.call(...)` send selects it.
    Identity-PIC quickening alone does not establish `ReturnHome`,
    suspension or cancellation correctness, Task/C-prime ownership,
    non-local control transfer, D179 C0 lexical semantics, or dynamic
    numeric-prototype delegation. The Context-owned BigInteger Prelude of
    V55 remains a separate D197-C concern. `long`/`Long` is the intended
    64-bit numeric lane; no new arithmetic or delegation acceptance is
    claimed here. No runtime tests, graph evidence, benchmarks, or
    compilation were executed for this historical replay.
  - Original implementation: `b5263d39cf277c1fb2ebfd1458aed6d62461b784`.
    The three source/test blobs are reproduced without modification.

## 0.4.36-SNAPSHOT

- **I115 — GraalPy-style arithmetic and Context-owned BigInteger promotion (historical).**
  - Replace the guest signed-64 `ProtosIntegerValue` wrapper with Java `Long`
    as the canonical semantic Integer in-range, retaining
    `ProtosLargeIntegerValue` for values outside signed 64 bits. Remove
    `ProtosIntegerValue.java`; normalize integer reads, interop,
    numeric relations, slot storage and tests to the new representation.
  - Introduce direct `NumberSubtract` and `NumberMultiply` fast paths,
    beside `NumberAdd` and the general `ProtosNumericAddNode`,
    `ProtosNumericSubtractNode` and `ProtosNumericMultiplyNode`.
    Signed-64 arithmetic uses primitive `long` / `Math.*Exact`; overflow
    promotes exactly to a BigInteger-backed guest value, without int
    narrowing or a generic message send on the numeric hit.
  - Introduce `ProtosNumberFactory`: a GraalPy PFactory-style numeric
    constructor owned by `ProtosLanguageContext`. Its prototype Prelude
    is bound on initial root entry, rather than recovered from caller
    frames at every overflowing arithmetic site. Non-numeric fallback
    retains dynamic selector dispatch.
  - Add LONG-4/LONG-5 arithmetic witnesses and rename
    `ProtosIntegerValueRepresentationTest.java` to
    `ProtosLongRepresentationTest.java`; update the wider test corpus
    for the new `Long` representation. No historical runtime tests or
    performance measurements are claimed for this replay.
  - **Historical source delta:** GitHub reports 221 file entries:
    212 modified, 7 added, 1 deleted and 1 renamed. With Git
    `--no-renames` the rename is one addition and one deletion:
    222 changes = 212 modified, 8 added and 2 deleted.
    All historical source/test blobs, including the removed class and
    renamed test, are retained without alteration.
  - **Historical semantic limitations:** the Context-owned numeric
    factory pins an initial Prelude; a different caller Prelude or
    an overridden numeric prototype may therefore not redirect
    large-Integer construction, so D197-C / dynamic number protocol
    semantics remain open. The prior source-function `Object.call`
    override discrepancy (D013) also remains. Signed-64 `long` is the
    intended numeric carrier, but project-wide conformance of
    `ReturnHome`, Task/C-prime, suspension, cancellation, non-local
    control transfers, D179 C0 lexical selection and optimized
    internal message execution has not been established. Replacing
    the guest wrapper with `Long` also needs independent interop,
    identity and delegation acceptance. No benchmarks, graph evidence
    or compilation/tests were executed for this historical replay.
  - Original implementation: `bdca637a534ca9a1e071e9670461fddf61ae6690`.

## 0.4.35-SNAPSHOT

- **I115 — GraalPy-shaped unary call lowering and single-Context direct dispatch (historical).**
  - `CanonicalToBytecodeLowerer.emitCall` emits a terminal one-argument
    `CallUnaryMethod` directly from its evaluated callable and argument,
    removing intermediate BytecodeLocal staging for this admitted case.
  - `ProtosCallUnaryMethodNode.callPFunction` adds a three-entry, weak
    Closure-identity PIC with `@ForceQuickening` and a `DirectCallNode`.
    Its fast admission requires one Context, a prepared source execution
    plan in the caller root's language, stable code and Context-projection
    assumptions. Deferred, multi-context and projection-required cases
    retain the Context-aware `FunctionCachedCallNode` fallback.
  - `ProtosLanguage` records the single-Context language-instance fact and
    invalidates this condition when `initializeMultipleContexts` runs.
    In `ProtosFunctionCallDispatchers`, a proven non-suspending callee
    returns its direct result without terminal continuation wrapping;
    unproven callees still use the existing completion path.
  - Source and test delta: 4 modified files, 0 added, 0 deleted; exact
    original source/test blobs are preserved without further edits.
  - **Historical semantic limitations:** the previous source-function
    selection behavior still bypasses instance-local `Object.call`
    overrides for direct source function calls, a known D013 dynamic-send
    divergence. The direct path also depends on sound single-Context,
    code/projection-stability and non-suspension proofs; continuation,
    Task/C-prime, ReturnHome, cancellation, structured cleanup and non-local
    transfers require independent conformance. D179 C0 lexical behavior
    remains unproven; `long`-only integer and internal-specialized message
    execution remain requirements, not certified project-wide here.
    No runtime tests, compilation graphs or performance measurements are
    asserted for this reconstructed historical version.
  - Original implementation: `88c175a941c58f17cf3096626d5fdb79bdd7aea5`.

## 0.4.34-SNAPSHOT

- **I115 — experimental GraalPy-shaped source-function root and Context lookup.**
  - Resolve an already prepared source Closure's bytecode activation root directly
    when its execution plan belongs to the entered Context and needs no
    Context-local projection. Preserve the general target lookup for deferred
    plans and Context-local projections, rather than assuming all Closures
    share a physical target or lifetime.
  - The shared `ProtosFunctionCallDispatchers` resolves its entered
    `ProtosLanguageContext` using `current(node)` instead of the host-side
    `currentIfEnteredForRuntime()` lookup.
  - Update source-call admission tests and deferred-caller tests to pin the
    historical selection of a source function despite an instance-local
    `call` override (including overrides created during argument evaluation).
    A separate explicit `late.call(7)` still selects that local method.
  - Original source delta: 3 modified files, 0 added, 0 deleted. All source
    and test blobs are reproduced verbatim from the historical commit.
  - **Historical semantic limitations:** the source-function direct-dispatch
    rule bypasses an instance-local `Object.call` override on `callOne(late, 7)`.
    This is a known D013/dynamic-message-selection semantic divergence, not
    evidence that Protos' ordinary message semantics were recovered. Deferred
    caller, ReturnHome, Task/C-prime, suspension/resumption, cancellation,
    structured cleanup, non-local transfer and D179 C0 require independent
    conformance. `long`-only integer representation and internal specialized
    message execution remain project-wide requirements, not certified here.
    No runtime tests, Truffle graphs, timing or performance acceptance were
    run for this reconstructed versioned historical commit.
  - Original implementation: `b3730cd8abbfdcb1674c650019a3ab4c572472a0`.

## 0.4.33-SNAPSHOT

- **I116 — experimental unification of Bytecode DSL semantic execution and on-demand Truffle tooling**
  in the chronological I115 source branch. This is the original implementation
  state, not a certification of semantic or performance equivalence.
  - Replace the separate prepared-call, guarded-send and callback entry
    mechanisms with `ProtosFunctionCallDispatchers`, `ProtosCallRequest`,
    `ProtosBoundMethod` and fixed-arity `CallNilaryMethod`, `CallUnaryMethod`,
    `CallTernaryMethod`, `CallQuaternaryMethod` and `CallVarargsMethod` nodes.
    Add Context-owned builtin call roots and dispatch source/native Closures
    through the shared B5 argument protocol, including selected method homes.
  - Route structured Boolean/control, collection and Map protocols, Task-owned
    execution, host-entry continuation and I/O C-prime through shared call
    requests and dispatcher-owned invocation handling. The revised continuation
    transport intends to resume a suspended callee without repeating its
    original call; cancellation and ReturnHome ownership require independent
    behavioral conformance checks.
  - Reconcile Truffle tag-tree and debugger scope access with on-demand
    activation materialization. Remove historical inline callback binding
    preparation/tooling, guarded send helpers and other superseded code.
    The removal of inline-specific scope projection is a tooling-behavior
    change requiring explicit debugger and instrumentation verification.
  - Original source delta: 87 files (9 added, 71 modified, 7 deleted).
    The entire implementation, test and source file tree delta is copied
    byte-for-byte from the original commit. The historical tests were not
    run while constructing this versioned replay; no tests, Tier 1/Tier 2
    graphs or timing results are claimed for this reconstructed version.
  - **Historical semantic limitations:** unification alone does not prove
    `Object.call` override selection, frozen-state or lexical authority,
    exactly-once ReturnHome completion, Task cancellation, C-prime ownership,
    suspension/resumption, structured cleanup, non-local transfers or D179 C0.
    The signed-64 `long` numeric contract and specialized internal message
    execution still require independent regression gates across all paths;
    compatibility of on-demand Truffle tooling remains unverified here.
  - Original implementation: `0c1df650522717a390089eaeac111135935a7862`.

## 0.4.32-SNAPSHOT

- **I115 — experimental convergence of the unary Closure PIC and local `run` root**
  with GraalPy-style fixed-arity dispatch. This entry records the original
  implementation state; replaying its bytes is not semantic acceptance.
  - Rework the `CallUnaryMethod` direct-call PIC around weakly held concrete
    Closure identity (limit three), with guarded canonical `Object.call`
    selection and root-call, code, and Context-projection assumptions.
    On saturation the generic tier handles the megamorphic transition.
  - Specialize `MaterializeCurrentClosure` for noncapturing Closures whose
    `ReturnHome` is unobservable, without binding or publishing a creator
    activation. Select the experimental local `Call1`/`run` result transport
    from compilation facts rather than an invocation name or a separate PIC.
  - Add `ProtosI115UnaryPICConvergenceTest` for fresh Closure identity,
    override/restore behavior, cache saturation, capture/ReturnHome cases,
    and local unary call-root structure. Historical tests are preserved,
    not executed by this versioned replay; no Tier 1/Tier 2 graph or timing
    measurements are claimed here.
  - **Historical semantic limitations:** the lightweight noncapturing
    Closure may omit creator metadata, and the admitted compact path can
    bypass caller/Task/ReturnHome lifecycle and Context admission. Dynamic
    `Object.call` overrides, suspension and non-local control transfer
    require ordinary fallback and have not been proven equivalent on all
    paths. The prior experimental H7 numeric-protocol and Boolean-control
    divergences and D179 C0 remain open. The signed-64 `long` contract is
    retained in the source replay, but full semantic and performance gates
    are not established by this commit.
  - Original implementation: `4c69f201c560abed905b0a38065b6df6dda1c754`.
    All four original source/test blobs are preserved byte-for-byte.

## 0.4.31-SNAPSHOT

- **I115 — experimental convergence of H7 signed-64 numeric fast paths and
  direct Closure calls with GraalPy.** This is a historical implementation
  checkpoint; the following code and tests are preserved as originally
  committed, not rerun or independently accepted by this replay.
  - Replace 32-bit `int`/`Integer` compact numeric paths with primitive
    signed-64 `long`/`Long` literals, arithmetic and comparisons. The H7
    `NumberAdd` fast path uses checked `long` addition; signed-64 overflow
    promotes to the exact large guest Integer using the effective Prelude.
    A host-supplied Java `Integer` is normalized at guest boundaries and
    is no longer an admitted 32-bit internal numeric carrier.
  - Extend the H11 reduced unary call ABI to transport the effective Prelude
    when a callee registers `NEEDS_CALLER_PRELUDE`, including cold recovery
    on initial numeric overflow. Keep deferred caller transport where it
    is needed, and allow raw `Long` results to cross the admitted compact
    root and Polyglot boundary without premature guest materialization.
  - Update method-call, static/recursive Closure, compact-lowering and
    factorial test expectations. Original tests cover signed-64 literals,
    recursive arithmetic, exact overflow, lazy Prelude propagation and
    host return representation; none are executed as part of this replay.
  - **Historical semantic limitations:** some direct H7 method-call paths
    no longer require a global proof of non-suspension, so exceptional
    continuations and non-terminal suspension may diverge. Experimental
    arithmetic does not always perform the ordinary Prelude numeric-protocol
    admission or dynamic `+`/comparison selection. `Object.call`, Boolean
    control, caller authority, `ReturnHome`, Task lifecycle and D179 C0
    retain historical open divergences. This local `long` migration does
    not establish full language-wide semantic or performance acceptance,
    and no Tier 1/Tier 2 graph evidence is claimed by the replay.
  - Original implementation: `4ac5d115f7c00294be1a8a0133b988eab80708b9`.
    All fourteen original source/test blobs are preserved byte-for-byte.

## 0.4.30-SNAPSHOT

- **I115-C6 — reconcile Bytecode DSL call and Boolean-control oracles with
  the GraalPy-shaped physical lowering.** This is a historical migration
  checkpoint, not a completed semantic or performance acceptance.
  - Add `ProtosCallUnaryMethodNode` with a specialized unary Closure call
    and its generic fallback; converge fixed-arity terminal lowering on
    `CallUnaryMethod` / `CallNilaryMethod`, and retain `CallVarargsMethod`
    for spread and variable arity. Move shared Closure admission helpers
    into `ProtosClosureCallPreparation`; retire the obsolete composed
    `InvokeClosureArguments` operation. The new unary node is the one added
    original source file in this commit.
  - For host Closures with observable `ReturnHome`, add an ordinary-entry
    fallback with RootActor ownership, prepared call completion and
    continuation handling. The narrow no-home direct/indirect route remains
    experimental for Closures with unobservable homes.
  - Reconcile builder, profiling, continuation, CallN/spread, tail-call,
    PERF042 and deferred-caller test oracles with the new physical DSL.
    Update the nested Boolean-control oracle to expect inline conditional
    branches and the H7 `NumberAdd` operation, while still recording
    dynamic-receiver fallback cases. No tests are executed in this replay.
  - **Historical semantic limitations:** retaining the experimental
    compact paths does not prove dynamic `Object.call` selection,
    `ReturnHome`, caller authority, suspension, cancellation or
    non-local control-transfer equivalence; D179 C0 also remains open.
    GraalPy-shaped H7 arithmetic/Boolean paths still use Java `int`
    carriers beyond the H10 `long` attribute lane, in conflict with the
    Protos long-only design. Structural oracle changes are not Tier 1/
    Tier 2 graph evidence or a correctness/performance acceptance.
  - Original implementation: `bbba82478bc48721b75d01b587b5cdbf397f90ac`.
    All thirteen original source/test blobs (one addition) are preserved
    byte-for-byte, without editing the code or historical commits.

## 0.4.29-SNAPSHOT

- **I115-H11 — experimental convergence of Closure and method calls on a compact unary ABI.**
  - Replace the H7 method-call B5-like experimental header with two selected
    unary argument layouts: `[supplied0]` for callees that do not require a
    lexical owner; `[selectedClosure, supplied0]` for roots using `ReadGlobal`.
    A compilation-final callee-root fact selects the layout after lowering.
    `CopyArguments` and `ReadGlobal` recognize these layouts alongside B5.
  - Apply the same reduced unary call protocol to admitted direct Closure
    sends and experimental `CallBinaryMethod`, including indirect tiers where
    admitted. Preserve the selected home only in the generic method lookup
    tier; the cached `GetMethod` path reads a Shape-backed selected value
    through a cached `DynamicObject.GetNode` without copying the slot value.
  - Extend H7 convergence and deferred-caller test coverage for layouts with
    and without captured lexical owner, generic home selection and reduced
    caller publication. These original tests are not run on this replay.
  - **Historical semantic limitations:** the optimized unary ABI omits the
    receiver, method home, caller, `Task` and `ReturnHome` transport, and
    non-local control transfers are not fully translated. Direct admission
    does not establish equivalence to dynamic `Object.call` selection or
    general suspension/continuation semantics. H7 still contains Java `int`
    carriers outside the H10 attribute `long` lane, so Protos' long-only
    goal is not yet met; D179 C0 and other existing experimental divergences
    remain unresolved. No complete correctness or performance acceptance is
    claimed for this historical point.
  - Original implementation: `b429ee096421fc55f326cfff9b986d0155b9d4a8`.
    All ten original source/test blobs are preserved byte-for-byte.

## 0.4.28-SNAPSHOT

- **I115-H10 — experimental 64-bit Shape-backed attribute operations.**
  - Replace `ExperimentalSetAttribute.directInt` with a signed-64 `directLong`
    specialization and use a `PropertyGetter.getLong` fast path in
    `ExperimentalGetAttribute`, with a guest-value Object fallback.
    Compact numeric assignment emits a `Long` constant for eligible
    attribute stores rather than narrowing the value to `int`.
  - Keep one authoritative Shape-backed `DynamicObject` store: normalize
    Protos guest Integer values and residual Java `Integer` carriers into
    Java `Long` on storage, then return guest-facing `ProtosIntegerValue`
    representations from standard binding reads, snapshots and removals.
    Read admission no longer mutates storage simply to convert to `int`.
  - Extend tests for signed-64 storage, large positive and negative values,
    type generalization, removal/recreation and the typed/object fallback.
    A generalized Shape may continue using an Object location after recreate.
  - **Historical semantic limitations:** this H10 attribute-storage lane
    uses `long` (signed 64-bit), but other I115-H7 experimental operations
    still use Java `int` and raw `Integer` carriers, so Protos' global
    long-only design is not yet achieved. The H8/H9 direct write retains
    the deliberate bypass of frozen-state mutation checks; other known
    divergences in `Object.call`, `ReturnHome`, suspension and D179 C0
    remain unresolved. No complete semantic or performance acceptance
    is implied, and no behavioral tests run on this historical replay.
  - Original implementation: `f8dce47fbf371e5033c3fccd178cfb592c8867ac`.
    All six source/test blobs are copied without modification.

## 0.4.27-SNAPSHOT

- **I115-H9 — experimental Shape-backed object attribute access.**
  Replace the ordinary object's prior map/cell value storage with one
  authoritative `DynamicObject` whose `Shape` holds the local slot values.
  The `LinkedHashMap` continues to index names and optional PIC `SlotCell`
  handles but no longer duplicates guest values.
  - Introduce `ExperimentalGetAttribute`, with a cached `PropertyGetter`
    and a primitive `int` specialization followed by an Object fallback.
    The lowering of admitted compact member reads now uses this operation
    instead of `ReadMemberAtRoot`; call-site guards and assumptions govern
    selected locations and non-Closure continuity.
  - Specialize `ExperimentalSetAttribute` for primitive `int` writes and
    Object writes using `DynamicObject.PutNode`. Both use the same selected
    Shape-backed storage as ordinary lookup and writes; invalidation of
    value-lookup dependencies remains the selected-slot responsibility.
  - The experimental readable-slot admission may normalize an existing
    signed-32 guest `ProtosIntegerValue` into a raw Java `Integer` in the
    authoritative store. Extend the compact slot read/write tests and
    pay-as-you-grow storage tests for the new physical representation.
  - **Historical semantic limitations:** the optimized write retains H8's
    deliberate bypass of frozen-state checks and guest value normalization.
    Primitive `int` (`Integer`) carriers remain in storage and at compact
    boundaries, in conflict with Protos' long-only Integer design. Caching
    Shape-backed locations is experimental and does not establish general
    equivalence with dynamic message selection, mutable object semantics or
    lexical rebinding under D179 C0. Previous divergences involving
    `Object.call`, `ReturnHome` and suspension remain unresolved.
    This historical replay does not claim compilation, behavioral tests,
    numerical conformance or a measured performance improvement.
  - Original implementation: `24ad02ed3a21f946e7222be64c144e4700e64cdd`.
    All seven original source/test blobs remain unchanged in this replay.

## 0.4.26-SNAPSHOT

- **I115-H8 — experimental GraalPy-shaped compact object-slot writes.**
  Introduce `ExperimentalSetAttribute` in the Bytecode DSL for a compact
  explicit assignment to an existing member of a module-captured object.
  The receiver is evaluated before the right-hand side, and the write
  executes as one specialized bytecode operation, not a prepared send.
  - At specialization installation, cache the identity of an exact
    `ProtosObjectValue` and its stable physical `SlotCell` through
    `ProtosValueLookup.experimentalWritableSelection`. A valid Truffle
    assumption protects the selected location, while slot-value changes
    invalidate value-lookup dependencies. The slow tier uses ordinary
    `assignLocalSlot` and emits a guest error for an invalid mutation.
  - Expand compact-root admission and emission for explicit member stores
    and selected member reads. Reuse `ReadGlobal`, `ReadMemberAtRoot`, and
    the R5 raw-Integer return convention on the experimental path.
  - Extend `ProtosPrimitiveSlotWriteRegressionTest` to assert the physical
    `ExperimentalSetAttribute` shape and that the stored value may remain
    an internal Java `Integer` carrier. These are historical source tests;
    none were executed in this versioned replay.
  - **Historical semantic limitations:** the optimized write intentionally
    bypasses frozen-state checks and guest numeric normalization, allowing
    mutation that ordinary Protos would reject and permitting raw `int`
    (`Integer`) storage rather than the guest long-only Integer contract.
    It is NOT a normative implementation of `slotAtPut` or ordinary slot
    mutation. Prior experimental divergences in dynamic `Object.call`
    selection, `ReturnHome`, suspension, and D179 C0 lexical authority
    remain unproven or unresolved. No successful compilation, complete
    semantic test gate, or performance improvement is claimed.
  - Original implementation: `ba680dd2c93c9994f81164dc4b395279a455a1d6`.
    All five original source/test blobs remain unchanged in this replay.

## 0.4.25-SNAPSHOT

- **I115-H7-R5 — retain raw Integer carriers across compact returns and Polyglot host entry.**
  Preserve an H7 compact result as a Java `Integer` through both the bytecode
  root epilogue and the source-backed Polyglot host boundary, instead of
  allocating a guest `ProtosIntegerValue` at either location.
  - Add the compilation-final root flag `experimentalH7RawIntegerReturn`
    when compact lowering admits an H7 invocation. `EpilogForReturn` preserves
    raw `Integer` results for that root; other result types and generic roots
    retain their preceding projection behavior.
  - Use the same root flag in direct and indirect `ProtosHostExecutableClosure`
    entry. A flagged root returns an `Integer` unchanged; a non-flagged root
    still converts its `Integer` to a guest numeric value at the host edge.
  - Extend the original tests to inspect the **actual Java return type** at
    both boundaries and check that wider numbers and ordinary roots do not
    accidentally use this special case. No tests were run on this historical
    versioned replay; this is source-level reconstruction, not validation.
  - **Historical semantic limitations:** R5 deliberately exposes a Java `int`
    carrier (`Integer`) across the host boundary, conflicting with Protos's
    long-only `Integer` design. This historical exception does not establish
    preservation of guest Integer identity, dynamic `Object.call` selection,
    `ReturnHome` lifecycle, suspension or all caller/Prelude transport.
    Existing H7 numeric protocol deviations, D179 C0 lexical retargeting,
    and R4's version-dependent physical Object-frame indexing remain open.
    No compilation, comprehensive test acceptance, or performance gain is
    asserted for this replay.
  - Original implementation: `52e3f221bde99841c2a395a42af269bb8d98ca4c`.
    The four original source/test files retain their exact Git blobs.

## 0.4.24-SNAPSHOT

- **I115-H7-R4 — validated direct Object-frame ReadGlobal fast path.**
  Specialize the experimental H7 module-global read for compact Closure
  invocations using a PIC of up to three Closure identities, instead of
  repeatedly traversing the captured module's lexical chain on every read.
  - Resolve the module and its frame-backed physical `Object` location at
    PIC installation behind `TruffleBoundary`. Require that the selected
    binding, bytecode root, frame offset and physical Object value agree
    with the public Bytecode local-value API before admitting the fast path.
  - Use a hardcoded `USER_LOCALS_START_INDEX = 2` in the frame indexing:
    this is an internal generated layout assumption for Truffle 25.4.4.1.1,
    **not a portable Truffle API guarantee**. Revalidate on upgrades.
  - On the hot path, read `MaterializedFrame.getObject(physicalIndex)`
    directly, without `ProtosNumericValueSupport.guestValue` or a lexical
    lookup. Read the current slot value rather than caching a prior value,
    so an Object rebinding remains visible. A primitive frame-tag change
    invalidates the optimized site and recovers via a cold generic read.
  - Published invocations, non-Object physical slots, and locations without
    a valid admission use `readGeneric`. Extend the H7 tests with Object
    rebinding, layout/guard and primitive-tag transition probes.
  - **Historical limitations:** the cached frame mapping does not recheck
    binding presence or lexical layout on every read; deletion or late
    retargeting may violate D179 C0. This step does not resolve H7's `int`
    carriers versus Protos's `long`-only contract, `Object.call` dispatch,
    Caller/Prelude transport, nonterminal suspension or `ReturnHome`.
    The original source and tests are experimental; no new performance or
    comprehensive semantic acceptance is claimed for this replay.
  - Original implementation: `bb8fab40beacb1514bc9713bbf7642e2d985767b`.
    No compilation or behavioral tests were run on this historical replay;
    three original files retain their Git blobs unchanged.

## 0.4.23-SNAPSHOT

- **I115-H7-R3 — converge primitive-method-call bytecode with GraalPy 25.4.4.1.1.**
  Continue the experimental H7 `primitive-method-call` workload using the
  GraalPy-shaped `ReadGlobal`, `GetMethod`, `CallBinaryMethod`, `CopyArguments`
  and return epilogue, without changing the normative specification.
  - Introduce `ExperimentalGlobalReadLocation`: cache the exact physical
    frame-backed module-binding location at specialization installation;
    guard the selected BytecodeNode with `isCurrent()` and read its current
    value directly. The fast path does **not** recheck binding presence or
    layout; deletion and late lexical retargeting are not guaranteed (D179 C0).
  - Make `GetMethod` return the selected physical slot **value**, rather than
    a `Method` descriptor; retain identity and slot-stability guards but
    remove caller-Prelude selection and its cache guard from this hot path.
    Thus some inherited-Prelude needs are no longer registered there.
  - Lower the receiver once with `BindStackValue`, reload for `GetMethod`
    and `CallBinaryMethod`, and evaluate the explicit argument once, after
    method selection. `CallBinaryMethod` consumes `(callable, receiver,
    argument)`, with generic fallback retained for non-admitted selections.
    Direct compact method calls omit `methodHome` and normally carry no
    caller reference unless a callee root has registered a caller need.
  - Simplify the admitted `CopyArguments` and return paths: the unary
    parameter is copied directly from its B5 slot, without a per-call arity
    or publication fallback; experimental roots return primitive results
    without a caller-side carrier projection test. An internal `int` carrier
    may escape. H7's `int` paths conflict with Protos's `long`-only design.
  - Update H7 structural tests and B5 deferred-caller expectations. The
    original experiment document cites **R2** After TruffleTier 417/329,
    Final IR 866/714 (Tier 1/Tier 2) and five Tier 2 invokes. R3 has no new graph capture,
    invocation-count or timing measurement. These R2
    numbers are historical observations, not measurements of this replay.
  - **Historical limitations:** dynamic message overrides, Caller/Prelude
    transport, nonterminal suspension, `ReturnHome`, binding presence and
    D179 C0 lexical semantics are not established as equivalent. This is
    an experimental checkpoint, not an accepted semantic/performance gate.
  - Original implementation: `94e321dbb94ff8d6f65e380cd80a71bbdff3048f`.
    No compilation or behavioral tests were run on this historical replay;
    the ten original source, test and experiment files retain their Git blobs.

## 0.4.22-SNAPSHOT

- **I115-H7-R2 — preserve deferred B5 callers across direct sends.**
  A guarded, synchronous source `TryDirectSendZero` can retain the caller's
  unmaterialized B5 frame when the caller inherits its Prelude, instead of
  eagerly publishing a `ProtosActivation` merely for method dispatch. Roots
  owning their own Prelude retain the existing exact-caller route.
  - Query the selected callee root's `NEEDS_CALLER_PRELUDE` contract and
    transport the inherited prelude through `InvokeMethodOneTail.callerArgument`
    only when requested; otherwise keep the caller reference deferred. The
    callee may register that need on its first untransported read.
  - Change `compactImmediateMethodCallZeroNoHome` to accept a general B5
    caller reference, not only an already materialized activation.
  - Make the generic `InvokeClosureOneTail.exactCaller` request
    `NEEDS_EXACT_ACTIVATION` even if its incoming caller is already published;
    distinguish that conservative fallback from the direct Send0 route.
  - Restrict experimental `CallBinaryMethod` direct/indirect target admission
    to non-native, non-suspending source Closures with **unobservable**
    invocation `ReturnHome`; an observable captured home stays on ordinary
    send dispatch. This prevents silently discarding a materialized home.
  - Remove temporary `PROTOS_I115_TRACE_CALLER_NEEDS` probes. Extend H7
    method-call and deferred-caller structural tests: the A/B/C/D chain now
    records inherited-prelude needs on B, C and D, not A, with convergence
    after transport is established.
  - **Historical limits:** this is a targeted correction within the unfinished
    H7 experiment, not a complete semantic or performance gate. H7's `int`
    carriers remain contrary to Protos's `long`-only integer design; generic
    nonterminal suspension, dynamic message overrides and lexical authority
    are not proven equivalent. Earlier D179 C0 lexical-retargeting and H6
    host-entry / RootActor divergences are not resolved by this commit.
  - Original implementation: `a38f551b39a7681ec05c4154142f16488278a264`.
    Replayed without compilation or behavioral tests; all six original code
    and test files are required to retain their historical Git blob IDs.

## 0.4.21-SNAPSHOT

- **I115-H7 Unfinished** — experimental GraalPy-shaped physical convergence for a
  `receiver.identity(i)` method-call workload inside a literal `whileTrue`
  (reference result `499500`). This is a historical *unfinished* checkpoint,
  not a validated implementation or a normative specification change.
  - Add experimental Bytecode DSL operations `GetMethod`, `CallBinaryMethod`,
    `NumberAdd`, `NumberInPlaceAdd`, `Lt` and `CopyArguments`; introduce guarded
    method selection, small direct/indirect Closure call caches, and generic
    send fallbacks. Existing source-level message syntax remains unchanged.
  - Lower admitted literal `whileTrue` expressions as an internal `While`
    without creating condition/body Closure objects. Overrides of `whileTrue`
    and observable callback identity, capture and lifetime are not respected.
  - Replace H5's frozen `ReadGlobal` specialization with a module binding
    read that can observe later module mutations; late nearer lexical
    retargeting required by D179 C0 is still not fully preserved.
  - Specialize arithmetic and local storage on `int`, `long`, and `double`,
    with selected exact-overflow promotion and generic fallbacks. **Historical
    nonconformance:** `int` guest carriers contradict Protos's long-only
    Integer architecture. Primitive numeric fast paths bypass the Prelude
    protocol / overridden operators, and some mixed `int`/`long` pairs fall
    through to generic dispatch. This is not an endorsed long-only design.
  - The generic dispatch paths may publish a caller activation without
    promoting its frame-local bindings to lexical authority; nonterminal
    suspension has no correct continuation in the experimental compact root.
    Dynamic method selection, caller authority, cancellation and ReturnHome
    are not established as equivalent by the new optimization.
  - Add the non-normative experiment report and H7 regression tests. The
    original H7 note explicitly says that instruction censuses, Tier 1/Tier 2
    graphs and timings were pending human execution. A temporary
    `PROTOS_I115_TRACE_CALLER_NEEDS` diagnostic remains in the original code.
  - Reconstructed byte-for-byte (for original files) from commit
    `b51a9a5f82271dc0c6b41897a0afc25e3105e3cc`. No behavioral tests or
    compilation were performed during this versioned historical replay.

## 0.4.20-SNAPSHOT

- `I115-H6` (experimental collapse of source-backed Java/Polyglot host entry):
  enter the guest with exactly one compact no-home B5 call when a source-backed
  executable receives zero or one supplied argument. The installed call target
  is invoked directly or indirectly; the target-null generic path remains.
  - Remove host-entry processing from this admitted route: no Context
    revalidation, Process or RootActor admission, host-entry extent or Task,
    ReturnHome completion, suspension/continuation driver, bridged
    control-transfer translation, failure mapping, or guest-result projection.
    Raw guest-call results cross the Polyglot boundary without conversion.
  - Add focused H6 host-entry regression tests and revise interop and future-
    suspension oracles to reflect the narrower experimental entry contract.
    These original test changes are evidence of historical intent, not proof
    that ordinary host entry remains semantically equivalent.
  - **Historical semantic limitations:** bypassing RootActor and Context
    checks can violate normal concurrency and lifecycle guarantees; omitting
    suspension, ReturnHome, and control-transfer handling can change observable
    program behavior. Existing H5 stale global-value caching and H3 wrapping
    long arithmetic remain, as does the D179 C0 late-retargeting divergence.
    This is not a normative change or a complete correctness/performance gate.
  - Reconstructed from original I115 commit
    `f8e51ff6b76fbbe011c77dfdcc43f9f7ac26afb8`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.19-SNAPSHOT

- `I115-H5` (experimental factorial hot-path reductions): retain the physical
  factorial root while removing experimental unary dispatcher/context helpers
  and restoring one direct `InvokeExperimentalClosureOneTail` Bytecode DSL
  operation for statically admitted recursive Integer callees.
  - The optimized Call1 resolves the target once when installing its direct
    specialization and invokes it with a reduced static unary header, without
    transporting the caller, Prelude, Task or ReturnHome. Non-admitted callees
    continue through the ordinary Call1 path.
  - Simplify module `ReadGlobal` to an unguarded specialization-installation
    value cache; an uncached interpreter still resolves each execution.
    Remove primitive return-carrier projection for experimental callee roots.
  - Update factorial and structural oracles, removing three experimental
    call-dispatch/context source files no longer used by this iteration.
  - **Historical semantic divergences:** the cached global value does not
    observe later rebinding, module/Context changes or authority mutations;
    the direct static invocation does not recheck `Object.call`, receiver
    identity or Context, and omits suspension and bridged control-transfer
    handling. The existing H3 wrapping `long` arithmetic and D179 C0 late
    lexical-retargeting divergence remain. This is not normative conformance.
  - Reconstructed from original I115 commit
    `d319618e17e7c36a9f1713784ac0564a284d2f36`. No behavioral tests
    were run on this versioned historical replay.

## 0.4.18-SNAPSHOT

- `I115-H4-B` (converge experimental unary Closure dispatch on B5):
  move the experimental direct Call1 path back to the existing B5+ frame
  header and its caller transport, instead of the separate seven-slot ABI7.
  - Stage the Closure and caller in the B5+ header, with dynamic per-receiver
    admission and the ordinary D013 terminal Call1 fallback for misses. The
    revised path accounts for target stability, ReturnHome and suspension
    handling without certifying general semantic equivalence.
  - Remove the unused `ProtosExperimentalCalleeContext` and its private
    per-invocation state. Use B5 as the callee frame contract and eliminate
    the ABI7-specific lowering admission and header implementation.
  - Revisit the experimental module `ReadGlobal` prelude cache: inspect the
    module on every read, and avoid caching an outer scope that could be
    shadowed by a nearer scope. Refresh structural factorial tests.
  - **Historical limitations:** the separate H3 static recursive unary lane
    retains the wrapping `long` overflow divergence; D179 C0 late lexical
    retargeting remains unproved for module-owned `ReadGlobal`. The altered
    bytecode tagging and generator configuration remain experimental. This
    historical replay performs no compilation, tests or acceptance gates.
  - Reconstructed from original I115 commit
    `883c77744936fa8e2fe65fb6272987f13745d315`.

## 0.4.17-SNAPSHOT

- `WIP I115-H4-B` (experimental GraalPy-style unary-call infrastructure):
  port an experimental `CallUnaryMethodNode`-like direct call path with
  `ProtosExperimentalCallUnaryNode`, dispatch helpers, caller/callee contexts,
  and a separate seven-slot GraalPy-inspired frame-argument ABI (ABI7).
  - Admit the direct path only for a statically certified ABI7-compatible
    recursive Integer callee; use the ordinary B5 terminal Call1 for
    non-admitted callees. Introduce a per-Closure code-stability Assumption
    and specialized module `ReadGlobal` support.
  - Experiment with automatic RootTag/RootBodyTag tagging, Bytecode DSL
    serialization configuration, frame bytecode-index storage and an optional
    JVM-controlled call-trace instrumentation; these are not validated as
    behaviorally equivalent to the preceding instrumentation configuration.
  - Extend factorial and incompatible-callee tests; the original commit is
    explicitly WIP and does not establish successful compilation, complete
    regression coverage or a passing semantic/performance acceptance gate.
  - **Historical semantic divergences:** the specialized route does not
    preserve all dynamic `Object.call` selection, caller/Task/Prelude/
    `ReturnHome` transport, suspension, bridged control transfers, null-result
    validation or B5 interoperability. The experimental `ReadGlobal` behavior
    still diverges from D179 C0 late lexical retargeting; H3's wrapping `long`
    arithmetic and disabled exact-overflow test also remain. These are
    historical characteristics, not normative changes or an acceptance.
  - Reconstructed from original I115 commit
    `0b75afa903a33c3fba0acca1c7b9300531aaa2f4`.
    No behavioral tests have been run on this versioned historical replay.

## 0.4.16-SNAPSHOT

- `I115-H4-A` (experimental GraalPy-style direct terminal Call1 for factorial
  `run()`): add `InvokeExperimentalClosureOneTail`, with a cached
  Closure-identity PIC and `DirectCallNode` for a structurally admitted
  terminal call to a certified H3 recursive Integer Closure. Non-admitted
  invocations retain the general `InvokeClosureOneTail` path.
  - Record the certified recursive module binding during lowering and
    restrict the new operation to the corresponding terminal unary call
    of a parameterless Closure root; preserve other ordinary call sites.
  - Update the historical factorial structural expectations: three
    physical roots and the six-instruction `run()` including one
    `InvokeExperimentalClosureOneTail`. These are source-test oracles,
    not measurements made during this versioned replay.
  - **Historical semantic divergence:** the direct PIC ignores dynamic
    `Object.call` replacement and cross-Context projection, reuses a
    cached target without a code-stability invalidation equivalent,
    transports no caller, Task, Prelude or ReturnHome, and does not
    check ReturnHome observability or potential suspension. It also
    bypasses bridged control-transfer translation and null-result
    checking and returns directly to the calling root's epilogue.
  - H3's wrapping signed-64 `long` overflow and the earlier D179 C0
    late-lexical-retargeting divergence remain unresolved. This is an
    intermediate experimental optimization, not a complete semantic,
    suspension, Context-isolation or performance acceptance gate.
  - Reconstructed from original I115 commit
    `aac8ee5fc091491c4b04447ae4c9dc271fdc2e7a`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.15-SNAPSHOT

- `I115-H3` (experimental factorial bytecode hot path): specialize the
  previously admitted compact recursive factorial lane, without widening
  its correctness or method-selection guarantees.
  - Bind the recursive unary Integer parameter directly to its Bytecode DSL
    local using `ExperimentalLongArgument0` and `StoreLocal`; move the
    experimental static-unary argument to the usual B5 supplied-argument
    offset. The private frame representation still is not equivalent to
    an ordinary B5+ invocation.
  - Make the admitted `ExperimentalIntegerGreaterBool` long-only and perform
    direct wrapping signed-64 subtraction and multiplication without the
    earlier exact overflow promotion or generic Integer fallback.
  - Initialize the static direct-call target once in the first entered
    Context, without a per-invocation Context guard. A call from a different
    Context may retain the original target, and the direct path no longer
    translates a bridged control transfer.
  - Update the historical factorial FULL DSL expectations: 3 physical roots;
    module 17, run 6 and factorial 19 instructions, total 42. The original
    overflow-to-large-Integer regression test is explicitly `@Disabled` in
    this historical commit. These are source-test expectations, not results
    measured by this versioned replay.
  - **Historical semantic divergence:** signed-64 overflow wrapping conflicts
    with exact Protos Integer semantics; the experimental recursive call also
    bypasses dynamic `Object.call` selection, caller/Task/ReturnHome context,
    and some cross-Context/control-transfer guarantees. Earlier D179 C0
    module-binding lexical-retargeting divergence is not resolved. No
    semantic, suspension, or performance acceptance gate is established.
  - Reconstructed from original I115 commit
    `29d4f0e6e2089e901c164d886d31d83645ff4545`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.14-SNAPSHOT

- `I115-H2` (PLAT066-C / experimental recursive factorial): restore the
  narrow compact recursive factorial lowering on top of the H1-FIX ordinary
  dispatch and frame-lexical-authority fallbacks.
  - Recognize the selected unary Integer recursive Closure and reintroduce
    the experimental `InvokeStaticClosureOneTail` execution lane with the
    reduced static unary argument layout; other roots keep the H1 ordinary
    B5+ invocation and selection paths.
  - Re-enable compact signed-64 arithmetic/comparison operations and exact
    overflow promotion in this admitted lane; leave numeric protocol lookup
    and dynamic selection to ordinary paths outside its strict admission.
  - Restore structural assertions for `factorial(20)` and its historical
    Bytecode DSL census: three roots, module 17, factorial 18, run 6,
    and 41 instructions in total. These are test expectations from the
    original I115 commit, not measurements on this versioned replay.
  - **Historical semantic limitation:** the reduced two-slot static unary
    ABI is not an equivalent replacement for B5+; the experimental recursive
    lane deliberately does not preserve every dynamic `Object.call` override,
    module-binding retargeting, or D179 C0 late lexical-selection guarantee.
    This snapshot does not establish full Protos semantic conformance or a
    general optimization acceptance gate.
  - Reconstructed from original I115 commit
    `a49cab249116bd59680ad50b3ec9ea192726dbda`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.13-SNAPSHOT

- `I115-H1-FIX` (restore ordinary dispatch and frame lexical authority in compact lowering):
  retire the experimental reduced static-unary argument layout and the
  `InvokeStaticClosureOneTail` bypass for locally bound Closures. Preserve
  ordinary B5+ call arguments and `InvokeClosureOneTail`, allowing the
  standard `Object.call` selection and its override/fallback behavior.
  - Remove the static-local-Closure-call canonical admission and associated
    experimental recursive/static-call paths, while keeping the admitted
    compact lowering paths that remain eligible after the correction.
  - Use shared guarded primitive-numeric operations with ordinary dispatch
    on a numeric miss rather than the dedicated experimental Integer path;
    retain exact numeric services, overflow handling and resumable fallback.
  - Restore frame lexical-authority promotion for compact roots with proven
    declaration order, and reconcile parameter/frame-local admission.
  - Update structural and behavior tests for ordinary terminal call selection,
    numeric fallback and compact frame authority.
  - **Historical limitation:** these repairs address specific invalid
    experimental assumptions but do not establish full Protos conformance.
    The remaining compact and module-global specializations, including the
    prior `ReadGlobal` versus D179 C0 issue, need independent acceptance.
  - Reconstructed from original I115 commit
    `1c8c57f0eb75534fa004ec37d8ab6799d2b05dca`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.12-SNAPSHOT

- `I115` (post-rebase Boolean control selector reconciliation): restrict
  experimental compact Boolean-control admission to `ifTrue`, `ifFalse`
  and `ifTrueIfFalse`; the `if` and `else` selector forms no longer enter
  this specialized branch.
  - Remove the shortcut that classified receiver-selected control results
    unconditionally as BOOLEAN. Preserve the existing branch-result join
    classification instead, avoiding an unjustified compact type proof.
  - **Historical limitation:** this is a narrowly scoped correction to the
    experimental I115 compact lowerer. It does not establish a complete
    override, method-selection, suspension or semantic-conformance gate.
  - Reconstructed from original I115 commit `8b839b40e22087187be18922d5e13becd05b7c6a`.
    No behavioral tests were run on this versioned historical replay.

## 0.4.11-SNAPSHOT

- `I115-R6` (experimental GraalPy-style module-global reads): introduce the
  `ReadGlobal` Bytecode DSL operation for lexically resolved ROOT/module
  bindings; read the live module authority directly, without materializing
  the caller or emitting captured-owner selection and conditional fallback.
  - Keep module presence, mutation and `PRESENT(null)` observable; only an
    ABSENT module binding consults outer scopes such as the Prelude through
    a cold fallback. Do not fall back to the receiver.
  - Reject inline-callback admission for module-owned reads and leave
    other captured reads on their existing owner-selection paths.
  - Extend capture, structural and factorial tests. The original I115-R6
    report records a reduction of factorial `run()` FULL DSL instructions
    from 17 (R5) to 6 (R6); this is historical evidence, not a measurement
    made on this versioned replay.
  - **Historical semantic divergence:** the statically resolved module read
    ignores a nearer binding created later, contrary to D179 C0's late
    lexical-retargeting behavior. The added design note is non-normative,
    grants no approval for changing `spec/`, and does not establish complete
    Protos semantic equivalence or a final performance gate.
  - Reconstructed from original I115 commit
    `48db4247d1d63e31a75fe908fe731b13536a0009`. No behavioral tests were
    run on this versioned historical replay.

## 0.4.10-SNAPSHOT

- `I115-R4` (experimental recursive factorial / Tier 1 graph evidence):
  extend compact Bytecode DSL lowering to selected unary Integer Closure roots
  and statically recognized recursive self-calls, retaining the signed-64
  `long` carrier model and using the existing static unary call path.
  - Register recursive module Closure bindings before nested root lowering
    and publish pending execution-plan cells early enough for recursive
    references to use the existing `InvokeStaticClosureOneTail` operation.
  - Admit certain module-level sequences consisting of named Closure
    creations to the frame-native authority path, and collapse immediate
    enclosing-scope captured reads into `ReadCapturedFrameLocalAtRoot`.
  - Add a deterministic `factorial(20)` correctness and Bytecode DSL census
    fixture, optional Tier 1 compiler-graph capture, and update captured-read
    structural oracles to recognize the revised lowering shape.
  - **Historical semantic limitation:** the experimental static recursive
    admission intentionally does not preserve every dynamic Object.call
    selection, module-binding retargeting, or dynamic presence guarantee.
    Physical instruction counts and opt-in compiler graphs are evidence,
    not a complete semantic or performance acceptance gate.
  - Reconstructed from original I115 commit
    `ce5d7af4a73fa630db7f526bb456b8115707385f`.
    No behavioral tests have been run on the versioned historical replay.

## 0.4.9-SNAPSHOT

- `I115` (host-to-guest Call0/Call1 fast entry): streamline the admitted
  non-suspending Polyglot `Value.execute()` path and extend static terminal
  `Call1` non-suspension evidence to a narrowly proved local-Closure pattern.
  - Refine effective-root non-suspension for a static terminal one-argument
    Closure call only when the callee body and supplied argument satisfy
    structural restrictions; retain UNKNOWN for unproved calls.
  - Cache host-entry eligibility for Closures with unobservable invocation
    `ReturnHome`, use direct compact Call0/Call1 B5 frame preparation and
    admit eligible host arguments without an extra supplied-argument array.
    The frame itself is still allocated, and fallback preserves normal
    conversion, call handling and suspension machinery.
  - Expand host-entry/Future tests for the static proof, argument provenance,
    fast and fallback routes, and correctness of eligible calls.
  - **Historical semantic limitation:** this optimization continues the
    temporary non-atomic RootActor admission bypass introduced in 0.4.8.
    Non-suspension alone does not establish concurrent-entry, reentrancy or
    termination equivalence, nor does the narrow static proof establish
    complete language conformance.
  - Reconstructed from original I115 commit
    `a0372478c1bad7faa22fbb6871324f451f0f3972`. No behavioral tests
    were run on this versioned historical replay.

## 0.4.8-SNAPSHOT

- `I115` (host entry / Call0): introduce a fast host-to-guest execution path for
  extracted source-backed Closures in standard Polyglot embedding when their
  effective root is proven non-suspending. Cache the proof at adapter creation
  and invoke the prepared guest call through its direct target.
  - For eligible `Value.execute()` calls, avoid conventional per-call RootActor
    admission and host-entry extent management; preserve argument conversion,
    owning-Context checks, B5 call preparation and return projection. Keep the
    ordinary admission/suspension path for unproven or ineligible cases.
  - Reject an unexpected pending continuation as a violated non-suspension
    precondition; retain fatal-error handling on the fast route. Extend
    host-entry/Future and canonical-callable interop test coverage.
  - **Historical semantic limitation:** the fast route deliberately omits
    exclusive RootActor admission. Its non-atomic owner/liveness check allows
    concurrency, reentrancy and termination races; non-suspension is not an
    equivalence proof for Actor isolation. The new design note
    `docs/design/I115_HOST_ENTRY_TEMPORARY_DEVIATION.md` is expressly
    non-normative. This snapshot does not establish full semantic conformance.
  - Reconstructed from original I115 commit
    `1510fdb7ccc8384da89eb2b534c046e3ab867df1`. No behavioral tests
    have been run on this versioned replay.

## 0.4.7-SNAPSHOT

- `I115-R` (GraalPy-inspired caller handling / PERF038-I / PLAT066-C):
  introduce `ProtosCallerFrameReference` for admitted terminal calls, preserving
  the exact caller's B5 header and optionally transporting its effective Prelude
  without eagerly publishing a `ProtosActivation`.
  - Record per-root caller needs (`NEEDS_EXACT_ACTIVATION` and
    `NEEDS_CALLER_PRELUDE`) with monotonic, invalidatable assumptions so
    subsequent calls prepare only requested information; retain validating
    general accessors for unadmitted and malformed representations.
  - Extend the terminal-call specialization to eligible one-argument method
    sends through `InvokeMethodOneTail`, preserving selection and fallbacks;
    refine compact-root non-suspension and captured lexical access paths.
  - Use exact Integer services on compact arithmetic overflow and results
    outside signed-64 range; this repairs numerical overflow handling but
    does not establish general user-defined method-selection equivalence.
  - Include terminal-call, deferred-caller, compact-frame and compiler-graph
    tests, plus the non-normative GraalPy caller-optimization report.
  - **Historical limitation:** this intermediate implementation retains
    experimental compact and caller paths. Its design report does not grant
    normative approval to all proposed relaxations; a complete semantic,
    suspension and performance gate is not asserted for this replay.
  - Reconstructed from original I115 commit
    `d9b803ca4299d4195964e5bcbd56e43d929b858a`.
    No behavioral tests have been run on the versioned replay.

## 0.4.6-SNAPSHOT

- `I115-Q` (PLAT066-C / PERF039) extends the experimental compact Bytecode DSL lowering for literal Integer returns and constant Boolean control.
  - Return an eligible signed-64 Integer terminal literal as a prepared guest `ProtosIntegerValue` constant, without compact return-carrier projection; keep the prior representation for unadmitted expressions and other terminal families.
  - Admit `whileTrue` conditions whose complete body has a proven Boolean final value, not only an Integer comparison (`I115-P`). Preserve the condition's preceding expressions on every iteration and use a direct primitive Boolean for `true`/`false` literals in structured control.
  - Add I115-P Boolean-while and I115-Q literal-return regression/structural tests, plus an opt-in compiler-graph capture oracle. Physical instruction censuses and opt-in captures are measurements, not proof of a general optimization or semantics gate.
  - **Historical semantic limitation:** this is an experimental compact subset inherited from I115-M/N. It does not establish full protocol-override behavior, arbitrary method selection, suspension, capture/ReturnHome equivalence, or complete Protos semantic conformance.
  - Reconstructed from original I115 commit `cfde3264318a7fab8b9df1a31f448c626210e553`. No behavioral tests have been run on this versioned replay.

## 0.4.5-SNAPSHOT

- `I115-O` (PLAT066-C / PERF041): optimize certified constant Integer
  returns in experimental compact Bytecode DSL roots.
  - Admit a returned root-local binding only when its terminal use is a
    lookup and all other stores to it are eligible literal statements
    (signed-64 Integer, `null`, `true` or `false`), with at least one
    Integer store and no other read of that binding.
  - Store prepared guest Integer constants directly at eligible write sites
    and skip the compact return-carrier projection for the proven return.
    Retain the previous lowering and return handling for unadmitted roots.
  - Add constant-provenance, conditional-assignment, and physical Bytecode
    census coverage, including the PERF041 variable-`ifTrue` case.
  - **Historical semantic limitation:** this was an experimental
    specialization layered on the I115-M/N compact path, not proof of
    general method-selection, override, suspension, or numerical-equivalence
    guarantees. Full language conformance was not established at this step.
  - Reconstructed from original I115 commit
    `9d41d119967a493e7236f7a0e3e76aeff2499fb9`;
    no behavioral tests were run on this versioned replay.

## 0.4.4-SNAPSHOT

- `I115-M/N` (PLAT066-C / PERF039 / PERF041): generalize the experimental
  compact Bytecode DSL lowering path for admitted root-local Integer operations,
  Boolean control and simple `whileTrue` loops.
  - Use specialized Integer operations and local Bytecode storage within the
    admitted compact roots, avoiding prepared message sends and persistent
    frame-backed lexical authority on those narrowly proven paths.
  - Lower admitted standard Boolean selectors (`ifTrue`, `ifFalse`,
    `ifTrueIfFalse`, `if`, `else`) to structured `IfThen`/`IfThenElse`
    operations. Require canonical Boolean conditions, never truthiness.
  - Add I115-M/N root and Boolean-control regression/structural tests and a
    PERF039 primitive-while census with opt-in real compiler-graph capture.
  - **Historical semantic limitation:** the experimental Integer operations
    do not generally preserve operator method selection, custom numeric
    methods or arbitrary-precision overflow promotion. The special Boolean
    lane is likewise not evidence of equivalence for arbitrary receiver
    overrides. This intermediate snapshot does not claim full Protos semantic
    conformance.
  - Reconstructed from original I115 commit `8de92642fa98eaa060fa39132fc97dfb472cc141`. No behavioral
    tests have been run on this versioned replay.

- `PERF041` (test-only, historical commit `e835fc1a5d068fd83da9413e53159d94d02f4c19`):
  add observational physical Bytecode DSL censuses for the primitive
  `true.ifTrue` and variable `value.ifTrue` workloads. Enumerate all
  source-group roots and instructions without filtering auxiliary roots,
  fallback paths or instrumentation. Verify the guest result but pin no
  static instruction-count budget. No behavioral tests were run during
  this historical replay; the Maven version remains `0.4.4-SNAPSHOT`.

## 0.4.3-SNAPSHOT

- `I115-H` (PLAT066-C): introduce an experimental static invocation path for a
  provably local Closure whose only use is a terminal one-argument call.
  - Use canonical identity and body-shape proofs to emit `InvokeStaticClosureOneTail`
    and a reduced unary call argument layout (`[marker, supplied0]`) instead of
    the normal Closure call preparation for the narrowly admitted case.
  - Add a lightweight non-capturing Closure representation when the body cannot
    observe its creator's `ReturnHome`; keep ordinary creation and fallback
    for cases outside the structural proof.
  - Add independent-builder and static-call structural/runtime tests that
    describe the admitted paths and their limitations.
  - **Historical semantic limitation:** this path was explicitly experimental
    and did not establish normative equivalence for dynamic D013 selection,
    Closure identity, creator context, caller/Task ownership or `ReturnHome`.
    It is not evidence of complete Protos semantic conformance.
  - Reconstructed from original I115 commit
    `7af12ea1c0c163da8de4bb745c6a245770914ba0`; no behavioral tests
    have been run on this versioned replay.

## 0.4.2-SNAPSHOT

- `I115-G` (PLAT066-C): classify whether each created Closure actually
  captures its creator's execution context. For a non-capturing Closure,
  reuse the creator's outer lexical environment instead of retaining its
  invocation's frame/activation; keep the capturing path for Closures that
  read, write or otherwise observe creator bindings.
  - Store eligible ordinary Closure bindings in plain Bytecode DSL locals
    instead of installing persistent lexical frame authority. Preserve the
    distinct storage path for genuinely captured bindings.
  - Extend lexical capture, terminal-call budget, independent-builder and
    PERF042 identity-root structural tests for the compact local layout.
  - **Historical semantic limitation:** at this point the optimization was
    explicitly recorded as diverging from the unconditional creator-context
    capture required by `spec/semantics/CALLABLES.md`, pending a design/semantic
    reconciliation. This entry does not claim full conformance or acceptance.
  - Historical reconstruction of original commit
    `015f76f946f2857c25f278142d475f2daf61e496` from I115. No new
    behavioral tests have been run on this versioned replay.

## 0.4.1-SNAPSHOT

- `PERF042` (PLAT066-C / I115): lower eligible terminal calls of a lexically
  bound one-argument Closure through the physical `InvokeClosureOneTail`
  operation instead of copying the callee's body into the caller during
  Bytecode DSL lowering. The callee retains its separate CallTarget and
  GraalVM decides whether to inline between targets.
  - Keep other I096 inline candidates on their existing paths, including
    immediate Closure literals and C0/C2/N calls. Preserve dynamic D013
    call selection and fallback; this lowering is not a non-suspension proof.
  - Update physical-root structural tests, terminal-call budgets and the
    opt-in compiler graph capture oracle for the new lexical C1 topology.
  - Historical reconstruction of `c00e6e8e2c33` from the I115 development
    branch. This is an intermediate development snapshot, not a claim that
    the full Protos semantic conformance suite passed at this revision.

## 0.4.0-SNAPSHOT

- Start the 0.4.x implementation development series and archive the complete 0.3.x implementation history. This transition changes only version and changelog metadata; it does not change Protos runtime behavior or the language specification.
