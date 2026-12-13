# Protos Language Specification Changelog

All notable changes to the normative Protos language specification are
documented in this file. Non-normative design notes, including
`../docs/design/CONCURRENCY_DESIGN.md`, do not advance the specification revision
by themselves. When a design item becomes normative, update its owning
specification document and record that normative change here.

Specification revision is global: the newest changelog entry `0.1.X` is the
latest consolidated specification revision. Each entry identifies the normative
documents or domains changed by that revision.

Since GITHUB028, a normative change records its entry as an independent
fragment in [`changelog/pending/`](changelog/pending/README.md), in the same
commit as the normative edits. A consolidated revision collects all such
changes since the preceding one and is normally assigned during release
preparation. Normative documents are authoritative as soon as they are
integrated; the exact current specification is its Git source revision, and
pending consolidation does not defer normative authority. Git history is the authoritative
exact per-file history; normative documents do not carry independent
`Document revision` metadata and otherwise-unaffected documents are not edited
merely to synchronize revision metadata.

## Historical specification changelog

Older global specification revisions are archived without changing their
entry text:

- [0.1.300–0.1.399](changelog/PROTOS_SPEC_CHANGELOG-0.1.300-0.1.399.md)
- [0.1.200–0.1.299](changelog/PROTOS_SPEC_CHANGELOG-0.1.200-0.1.299.md)
- [0.1.100–0.1.199](changelog/PROTOS_SPEC_CHANGELOG-0.1.100-0.1.199.md)
- [0.1.041–0.1.099](changelog/PROTOS_SPEC_CHANGELOG-0.1.041-0.1.099.md)

## [0.1.527] - 2026-12-13

### D280-P2 — Portable default for the standalone application Filesystem grant

- Reconcile `io/FILESYSTEM.md` §20.1 so an ordinary controlled-namespace authorization may be read-only or writable, fixed by the host at provisioning, and record that the standalone application grant selects a writable ordinary authorization by default without equating it with reinforced confinement or making it a fallback in either direction.
- Reconcile `io/FILESYSTEM.md` §20.5 provider admission to include a genuine ordinary writable provider that actually implements exclusive creation, one atomic namespace replacement and nonrecursive removal under that authorization, with no safe-publication assurance and optional File capabilities only where actually established.
- Add the standalone application Filesystem grant provider policy to `io/PROCESS_IO.md`: one host-selected policy per grant, portable by default in the standalone CLI, reinforced on explicit CLI selection, no fallback, no implicit authority or inheritance; Context embedding policy is unchanged.
- Preserve §18 acquisition, commitment and stable File identity, metadata absence/failure distinction, strict reads, the I207 publication assurance requirement and the descriptor-bound timestamp mutation restrictions.

### D288-C1 — Explicit Actor-local observables and on-demand computed values

- Add `semantics/OBSERVABLES.md` as the normative owner of the ordinary Standard Library MODULE `std:observable`: exactly the `Observable` and `Computed` prototypes, receiver-local state, primitive semantic identity (`===`) change detection, commit-before-notify synchronous delivery in registration order over an IdentityMap-style logical snapshot, Closure-only callback admission, fresh-identity idempotent subscriptions that release their references, a per-source emission guard rejecting every write while emitting (including from interleaved Actor-local Tasks), fail-fast Error/non-local return/cancellation propagation without rollback, ordinary per-instance state records unaffected by shallow exterior freezing, separation of callback admission from invocation-time failures, explicit frozen Computed sources whose library state records are retained at construction and captured without sending messages to the sources (admission uses ordinary, overridable reflection), evaluated on every request without caching, invalidation instead of result-change notification, grouped subscriptions, and ordinary Actor/P transfer rules without implicit propagation.
- Add a navigation reference in `PROTOS_LANGUAGE_SPEC.md`. No Core type, Prelude binding, syntax, slot interception or authority is added.

### D289-C1-R1 — Portable Protos-first internationalization

- `semantics/INTERNATIONALIZATION.md` (new normative owner): the authority-free ordinary Standard Library MODULEs `std:i18n/locale` (`normalize`), `std:i18n/catalog` (`Catalog(locale, messages)`), `std:i18n/translator` (`Translator(catalogs)` with `translate` and `translatePlural`) and `std:i18n/plural` (`category`, `requiredCategories`, read-only `dataVersion` `"49"`); no aggregate `std:i18n` module, Core type, Prelude binding or authority.
- Exact bounded language-tag profile `language[-Script][-REGION](-variant)*` over 2–128 ASCII scalars with ASCII-only canonical casing; extensions, private use, extlang, underscores and duplicate variants are rejected; no registry validation.
- Catalogs are fresh frozen ordinary records with exactly `locale` and `messages`; only normal standard Maps are admitted, messages are a String template or a Map of cardinal categories requiring `other` and every reachable category, and every captured Map is individually frozen without retaining caller collections.
- Translators search catalogs in supplied order and select the first containing the exact identifier; wrong kind, missing arguments and failures never fall back; plural categories use the selected catalog's locale; the Integer count selects grammar only and no count argument is injected.
- Strict templates: literal scalars, `{{`/`}}` escapes and `{name}` placeholders with ASCII names of 1–64 scalars; arguments are normal Maps of name to String validated in full; substitutions are opaque literal data.
- Exact Unicode CLDR 49 cardinal rules and explicit non-root parent locales specialized to nonnegative Integers, with explicit parent and subtag-removal resolution and no root or ambient fallback.
- Inclusive deterministic resource limits with fresh ordinary generic `Error` on violation; number/date presentation, decimal and ordinal plurals, aliases, negotiation, catalog formats, rich messages, collation, segmentation, normalization, bidi and shaping are excluded.
- `PROTOS_LANGUAGE_SPEC.md`: navigation reference to the new owner.

### D292-C1-R1 — Forced Screen redraw and interactive Test Tool presentation authority

- `io/TERMINAL.md`: `screen.present(forceRedraw: false)` gains one optional exact Boolean argument. Lifecycle and failed-render state are checked before argument admission; a non-Boolean signals ordinary `Error` before any output. `true` requests complete physical publication of the unchanged pending image without changing cells, styles, geometry, input or ownership; failure and cleanup are those of an ordinary presentation; no atomicity against concurrent external terminal output is promised and no backend mechanism is made normative.
- `io/PROCESS_IO.md`: the explicitly selected bundled Test Tool interactive presentation (`protos test --tui`) may hold the fixed `ncursesw`/`libc` native libraries and the existing Timing grant for its own Process only; Case discovery, rematerialization, execution and snapshots never receive them, and explicit Case grants stay independent. No general bundled Tool authority mechanism is introduced.

### D293 — Rich interactive Test Tool and borrowed regional widgets

- Extend `ui/WIDGETS.md` with Panel, ProgressBar and guarded borrowed regional presentation, preserving modal behavior and Screen custody.
- Reconcile the Standard Library catalogue and `io/PROCESS_IO.md` interactive Tool authority with shared pause Timing, without new Core or Screen operations or grants.

### D294-C1-R3 — Bounded regular-file reads

- Extend the Standard Library file operations in `spec/io/FILESYSTEM.md`
  with `readBoundedBytes`.
- Require an explicit inclusive byte limit, strict existing-file selection,
  bounded reads with at most one extra octet, and existing File custody and
  cancellation semantics.
- Preserve the Core Filesystem surface and all existing library operations.

### D294-R3-R4 — Shared graphemes and ordinary borrowed editing

Define std:text/graphemes in VALUES_AND_COLLECTIONS, the ordinary bounded
Editor model and editorOn in WIDGETS, and opt-in representability measurement
and editing keys in TERMINAL. Preserve scalar String semantics, strict put,
existing widgets, Screen custody and operational Error/locale precedence.

### D295-C1-R1 — Modern terminal appearance and bounded adaptive composition

- `ui/WIDGETS.md` §1, §8: `showModal`, `showOn`, `confirm`, `message` and `presentationOn` gain the optional `appearance` argument admitting exactly `"modern"` (default) or `"plain"`, validated inside the Actor-local guard before widget construction, structural preflight or Screen acquisition; `editorOn` is unchanged.
- `ui/WIDGETS.md` §6.1, §6.4: application text stays admitted whole with strict one-argument `textWidth`; independent lazy Box and Progress decoration families probe each modern glyph with `textWidth(glyph, allowUnsupported: true)`, select the plain family on `null` or any other nonnegative non-unit width, signal on other results, propagate failures and commit only completed selections; plain never probes.
- `ui/WIDGETS.md` §6.4: exact plain and modern Button and footer strings with disabled-over-focused precedence, maximum-width reservation over every eligible variant, and unchanged CheckBox, TextBox, Panel and ProgressBar geometry.
- `ui/WIDGETS.md` §7.1: plain keeps the structural Screen protocol; modern adds decoration probes and styled `put` with exact initial styles, focus over checked precedence and neutral disabled Buttons.
- `ui/WIDGETS.md` §10: regional `measure()` answers a fresh frozen four-slot extent object without Screen size, writes, publication, polling, callbacks, focus change or geometry change; explicit `setStyle` triples replace initial styles completely, neutral reset stays explicit, nothing is inherited, and the regional overwrite caveat, draw and handle validation are preserved.

### D297-C1-R1 — Standalone cooperative interruption

- PROCESS_IO §28 defines default-off executable-only SIGINT selection, exact application RootTask cancellation, policy lifetime, terminal sealing, handler restoration and exit precedence on Linux x86-64 JVM/Native.
- Preserve existing Task/Future, structured cleanup, authority, I/O commitment and resource-custody contracts; no portable guest signal API or forced termination guarantee.

### D298-C2-R1 — Persistent REPL RootActor progress and command-input authority

- `concurrency/FUTURES_AND_TASKS.md` §29: new "Persistent CLI REPL execution and suspension" subsection, independent of HOST-FUT-1 (rules 7 and 9 unchanged) and of Actor initialization suspension: one Process, RootActor incarnation and persistent non-importable lexical context per session over terminal, stream and programmatic routes; no service-initialization sequence or READY cutover; incomplete or invalid input executes no guest code; no implicit Task, RootTask, synthetic Closure or structured scope; Taskless asynchronous work joins the root asynchronous scope; returned Futures are not implicitly observed, cancelled, detached or awaited; eligible Actor-local work may progress while awaiting input under existing weak fairness, without latency guarantee or preemption; a pending observation suspends the submitted unit, which keeps exclusive submission custody but releases execution exclusivity of its suspended segment so other same-RootActor segments run serially; exactly-once resumption preserving result identity, Error re-signaling, fresh `Cancelled`, return homes, `ensure` and Future ownership; no unwind on suspension; synchronous foreign callbacks still never suspend; termination invalidates the suspended unit and its wait registration; terminal results and final Errors are observed under the producing segment's Actor-local admission and leave it only as inert diagnostic presentation.
- `concurrency/ACTORS.md` §24C: bounded CLI REPL submitted-unit recovery boundary reporting the exact final guest `Error` after normal unwind and cleanup, preserving committed effects and persistent bindings; not extended to Actor turns, service initialization, standard embedding or host failures. §32 references the REPL contract; no READY transition.
- `io/PROCESS_IO.md` §22, §25.1, §25.2, §28: the host command-input channel belongs exclusively to the CLI REPL; guest stdin and `stdinEncoding` are absent from bootstrap and fail under the existing unavailable-standard-stream capability acquisition error rules, without prescribed Error identity or wording, never EOF, `null`, empty readable, revocation or busy; delegated views gain no input authority; stdout/stderr and other provisioning unchanged; REPL termination excludes new ordinary execution beyond required cancellation and cleanup and invalidates suspended units, preserving committed guest cleanup and residual host resource custody.
- `semantics/MODULES.md`: REPL submitted units evaluate in the existing persistent non-importable lexical context; no import, `ModuleKey` or synthetic module instance; standard `Context.eval` namespace unchanged.
- **Compatibility:** guest `process.stdin()` and `process.stdinEncoding()` are unavailable in persistent CLI REPL sessions.

### D287 — Minimal Wayland clipboard (I205)

- Add `io/CLIPBOARD.md` as the normative owner of the ordinary Standard Library MODULE `std:clipboard`: exactly `openWayland(socketPath, seatName, mode, maxBytes, timeoutMs)` with no defaults and no environment discovery, and the four Clipboard operations `readText()`, `writeText(text)`, `poll()` and `close()`. Import acquires nothing; acquisition requires the RootActor and the host `libc` grant and connects only to the explicit socket, seat and `ext_data_control_manager_v1` version 1, without fallback backends. Reading distinguishes absence (`null`), empty text and incompatible MIME types, rejects over-limit text without truncation and decodes strict UTF-8 without normalization or replacement. Each operation has one absolute deadline that fragments and unrelated events never extend, and a late result is not accepted. Writing publishes a fresh single-use source, confirms only after the compositor barrier and never reports an unconfirmed publication as success. Published text is served cooperatively by `poll()` and the other operations, with no Task, thread or process; requests whose receiver cannot be served without waiting are refused without data, and a receiver that abandons a transfer ends only that transfer. `close()` is synchronous, idempotent, releases everything once and reports an unreported release failure once. Closing stops that Clipboard from serving its text; it never clears another client's selection and guarantees neither disappearance nor persistence of the text. A transport failure is never reported as a recoverable timeout.
- `io/IO_CORE.md`: list `CLIPBOARD.md` among the modular I/O documents and record the explicit synchronous exception for `std:clipboard` only: its operations wait at most the acquisition timeout or never, its `close()` answers the receiver, it is not a `Closable` and promises no asynchronous cancellation; it reuses `InvalidIOArgument`, `IOLifecycleError`, `EncodingError` and `IOError`.
- Add a navigation reference in `PROTOS_LANGUAGE_SPEC.md`. No Core type, Prelude binding or ambient authority is added.

### I207 — Safe byte publication

- Extend `io/FILESYSTEM.md` §20.5 with the selected D294-C1-R3 `publishBytes` contract: synchronous admission and snapshots, explicit grant-bound host assurance, private staging identity, ordinary access profiles, no-clobber publication, replacement, exact operation Future custody and observable cleanup. The module has 23 operations; existing Filesystem, Future and Task semantics are unchanged.

### I210 — Explicit standalone Filesystem publication assurance

- Extend `io/PROCESS_IO.md` with the explicitly asserted ordinary-access-profile assurance for one reinforced standalone application Filesystem grant, including CLI admission, option placement, failure and authority isolation.
- Cross-reference the existing safe-publication assurance contract in `io/FILESYSTEM.md` §20.5 without changing publication semantics, provider guarantees or independent Entropy authority.

## [0.1.526] - 2026-12-09

### D260 — Publish the interactive terminal Screen contract

- Publish D260-B1 as the new normative owner `io/TERMINAL.md` for the ordinary
  Standard Library MODULE `std:terminal/screen`: inert import, explicit
  controlling-terminal acquisition without standard-stream or ANSI fallback,
  zero-based geometry, pending logical cells with validated placement, right
  clipping and wide-grapheme footprint replacement, Unicode 17 grapheme
  admission, the nine foreground values, explicit presentation, synchronous
  `nextEvent` polling with text, key and resize events, `ScreenError` kinds and
  Closable close.
- Include the explicitly approved PLAT078-A1 amendment: only the Process's
  RootActor acquires a Screen, at most one Screen is active per Protos Process
  (`busy`), and a Screen is non-transferable and never automatically proxied.
- `io/IO_CORE.md`: list `TERMINAL.md` among the modular I/O documents and keep
  raw terminal control and general curses-style APIs outside Core while
  referencing the Standard Library Screen.
- `PROTOS_LANGUAGE_SPEC.md`: reference the owner of `std:terminal/screen`.
- `semantics/ERRORS.md`: add the Standard Library `ScreenError` prototype.
- `concurrency/ACTORS.md`: list the Screen among non-transferable resources.
- Close distinguishes restoration and retirement of the controlling terminal from
  auxiliary releases: confirmed terminal release ends exclusivity even when an
  auxiliary release fails; uncertain terminal restoration may keep later
  acquisitions `busy`. Screen geometry is always positive.

### D276-L2-R1 / LIB033 — Capability-confined Filesystem and Path Standard Library

- Extend `io/FILESYSTEM.md` §20.2.1 with the eight synchronous, authority-free `std:io/paths` operations: `components`, `parent`, `name`, `extension`, `stem`, `join`, `parse` and `format`, including exact component preservation and portable relative-text admission.
- Define the seventeen additional `std:io/files` operations in §20.5, preserving the four existing whole-file helpers: exact no-follow metadata and predicates, exclusive directory and file creation, bounded streaming copy, planned tree copy, bounded traversal, removal and portable glob matching, exclusive temporary resources and explicit timestamps.
- Require genuine capabilities and Paths, provider-specific guarantees, confined entry selection and fail-closed admission without weaker pathname or ambient-authority fallback. Preserve bounded work, partial progress, cancellation and acquired File custody without rollback or retries.
- Define temporary names from exactly sixteen bytes of explicit Entropy and one exclusive creation attempt; ownership of a successfully published live File transfers to the caller, with no automatic removal.
- Define `setTimes` on an already selected writable File using exact Integer epoch nanoseconds, descriptor-based mutation and exact provider readback, preserving File queue ordering, cancellation, position and contents without implicit Clock authority.
- Preserve the public Core surface, existing authority model and Path semantics; archive decoding and compression remain outside this contract.

### D280-P1 — Ordinary controlled-namespace live read-only Filesystem authorization

- `io/FILESYSTEM.md` §20.1: define explicit ordinary physical controlled-namespace authorization and its host preconditions for the grant lifetime: a stable selected root, external ancestor and authorized mount bindings; no actor (guest, host, overlapping grant or external process) introducing or rebinding a traversed symbolic link, junction, device, pseudo-resource or other incompatible resource during a dependent operation; no traversed directory moved across the authority boundary while an operation resolves or commits; a final name that may change only among absence and ordinary regular resources between regular-file classification and acquisition, with analogous type stability for directory selection; and host exclusion of unwanted mounts, aliases and pseudo filesystems. These are environmental preconditions, not runtime proof of adversarial confinement; explicit authority, exact component mapping, stable resource selection, atomicity and commitment, provider mediation, rejection of static link or reparse indirection, stronger grants and embedding authority are preserved.
- `io/FILESYSTEM.md` §20.5: supply library observation guarantees through the operations a provider actually implements under its authority model, so genuine ordinary controlled-namespace read-only providers support metadata, predicates, walk, glob, strict reads and copy sources; entries that cannot be classified as a known kind fail; no mutation authority is gained.
- Metadata answers `null` only for proven absence of the final entry or a necessary ancestor; a final dangling symbolic link remains a link; invalid names, denial, intermediate links or non-directories, ambiguous classification, unsupported providers and revocation fail and are never absence. Both parts of a timestamp describe one observation, and an observation identifies only the entry selected at that moment. Captured Filesystems keep their observation guarantees and verification.
- Replace the unconditional mount-crossing prohibition with the authorized-namespace rule: authorized stable mounts and hardlink aliases belong to the namespace, and providers whose contracts exclude mount crossings keep that restriction.

### D281-C — Explicit generic variadic C downcalls for std:ffi

- `semantics/FFI.md` Public declarations: the MODULE exports thirteen scalar descriptors and thirty-one ordinary Closures, adding `bindVariadic` and `bindVariadicPreserving`.
- `semantics/FFI.md` Explicit variadic declarations: define the five-argument declarations with two shallowly copied ordinary descriptor Arrays, at least one fixed C position and a possibly empty variadic part that remains variadic; fresh Closures with `bind` invocation, publication, custody and failure semantics; no type inference from invocation values; `bind` and `bindPreserving` unchanged.
- Restrict the variadic part to `i8`, `u8`, `i16`, `u16`, `i32`, `u32`, `i64`, `u64`, `sizeT`, `f32`, `f64`, `utf8z`, typed pointers and opaque descriptors, plain or nullable; fixed positions keep every existing admission, including by-value groups and `out` positions, which count toward the C boundary but never toward Closure arity.
- Admit every argument against its original descriptor, then apply the C default argument promotions: sign- or zero-extension of 8- and 16-bit integers to `int`, and one binary32 rounding of `f32` followed by exact widening to binary64; descriptors and ranges are never changed.
- Distinguish logical identity (descriptors, boundary, borrow policy) from physical identity (promoted carriers and boundary); fixed and variadic shapes, and distinct boundaries, never admit one another. Preserving and non-preserving variadic bindings follow the existing borrow-epoch rule; refusals are ordinary pre-entry Errors that enter no C, change no region and do not advance the epoch.
- `semantics/FFI.md` Native Image signature admission: a variadic declaration is admitted only through its exactly registered promoted shape and boundary; a JVM validates variadic declarations with the native linker before symbol lookup.
- `semantics/FFI.md` Exclusions: replace the absolute variadic ABI exclusion with the exclusion of variadic group, array, `out` and owned positions, public `va_list`, inferred variadic types and unsupported variadic ABIs; correct C declarations remain the responsibility of trusted code, and pointer guarantees are not widened.

### D282-B1 — External-project Test Tool Case Network and Resolver grants

- `io/PROCESS_IO.md`: add the narrowly scoped external-project Test Tool exception. After the `test` subcommand, `--allow-network` and `--allow-resolver` are independent, valueless, default-off Test Tool options, accepted at most once each and only with an explicit `--project`; they are interpreted by the Test Tool option parser, a token consumed as another option's literal value is never a grant, and before `test` the same spellings remain application permissions unavailable to bundled Tools.
- The options grant nothing to the Test Tool Process, declaration evaluation, rematerialization, signature validation, imported modules or Actors created by a Case, and neither implies the other. Each Case admitted for execution receives its own authentic capability only as the `network`/`resolver` slot of its frozen environment after successful selection; without the option the slot is absent, not `null`. Host-private preparation performs no connect, listen or lookup; listing, valid empty shards and unadmitted Cases receive no grant.
- Case grants are bound to the Case's fresh Process incarnation and retired with it under the existing Process termination and host custody rules. Ordinary application `--allow-network`/`--allow-resolver` bootstrap, syntax and classification, and the `NETWORK.md`, `IO_CORE.md`, `TIMING.md`, `FILESYSTEM.md`, `ACTORS.md` and `FUTURES_AND_TASKS.md` contracts are unchanged.

### D283 — Admit bounded modern Hangul graphemes in terminal Screen

- Update `io/TERMINAL.md` to admit exactly modern L+V, L+V+T and LV+T graphemes when the first scalar has native width two, subsequent scalars have width zero and every original scalar is representable in one cell occupant. Preserve two-column occupancy, exact scalar identity and complete atomic rejection; the extension admits no additional marks.

### D284 — Screen background colors and reverse video

- Extend `io/TERMINAL.md` with independent basic foreground/background colors
  and exact Boolean reverse on `put`, preserving positional foreground calls.
- Define complete style per grapheme, occupied styled spaces, whole-footprint
  overwrite, complete admission before mutation, and style removal on clear
  and resize while preserving explicit, non-consuming presentation.
- Preserve mandatory foreground setup and foreign error categories; define
  stable additional-combination degradation to foreground over the default
  background, independent monochrome reverse requests and backend rendition
  limits without changing Unicode, ownership, lifecycle or StyledText.

### D285-B1-R1 — Deadline-preserving elementary Screen mouse input

- Extend `io/TERMINAL.md` with optional lifetime-scoped mouse admission, exact frozen mouse event data and logical cell coordinates, deadline-preserving partial input, and restoration of reporting and input configuration.

### D286 — Add exact terminal Screen text width measurement

- Extend `io/TERMINAL.md` with `screen.textWidth(text)`, returning
  the exact logical column width of the complete admitted String
  before clipping, using the same Unicode segmentation, admission
  and backend width policy as `put()`.
- Preserve geometry independence, explicit presentation, RootActor
  custody, lifecycle and existing Error categories.
- Add no Core String metric, detached policy API or public grapheme
  boundary representation.

### D290-C1-R1 — Minimal semantic widgets and terminal presentation

- Add `ui/WIDGETS.md` as the normative owner of the ordinary Standard Library MODULEs `std:ui` (seven ordinary widget prototypes, argument domains, receiver-local state, callback invocation and validator result domain) and `std:ui/terminal` (role protocol, structural validation, cell layout with cumulative-quotient allocation, focus, printable-ASCII editing, validation and acceptance, owned and borrowed Screen custody, Actor-local presentation guard, errors and cleanup).
- Add a navigation reference in `PROTOS_LANGUAGE_SPEC.md`. No Core type, Prelude binding, Screen operation or native authority is added.

### D291-A — Define SHA-256 over actual standard Bytes octets

- Update `semantics/CRYPTO.md` to define the existing unkeyed SHA-256
  operation over actual standard Bytes contents and length, independently
  of caller-defined slots.
- Preserve exact domain rejection, synchronous deterministic operation,
  input ownership and fresh independent digest results. No public API,
  Core primitive or HMAC contract is added or changed.

### LIB034 — Physical terminal resize independent of signal delivery

- Reconcile `io/TERMINAL.md` §7.5: synchronous input observes physical terminal geometry independently of native resize notifications, preserves host signal handlers, suppresses unchanged geometry events without discarding pending content, and retains the existing timeout and observation-coalescing contracts.

## [0.1.525] - 2026-12-03

### D274-C1 / LIB027 — Standard Library external commands and byte pipelines

- Establish `io/COMMANDS.md` as the primary normative owner of the ordinary `std:io/commands` MODULE: exactly `command` and `run`, and a live run handle with exactly `wait` and `stop`.
- Require explicit execution authority: importing creates no capability, child, Task or pending operation, and a run uses only the execution capability passed to it.
- Define immutable, reusable command descriptions: frozen data records snapshotting the executable, a String argument Array, a complete String-to-String environment Map without inheritance and a nullable working directory; native admission stays with `execution.start`.
- Define ordered streaming pipelines: reverse sequential launch, one outstanding operation per route, bounded chunk retention, exact Bytes forwarding, EOF closes of owned child endpoints, and child exit distinct from EOF.
- Define borrowed endpoint ownership: supplied stdin, stdout and stderr endpoints are never probed, closed, flushed or shut down.
- Define independent wait observations and an explicit, idempotent, non-waiting stop that cancels pending starts and transfers, requests termination and closes acquired endpoints before awaiting outcomes, including recovery of a late committed child.
- Define the deterministic frozen result (`started`, `statuses`, `failures`, `cancelledOperations`, `error`, `stopped`, `success`), failure versus genuine cancellation, and record ordering independent of the triggering failure.
- Define structured cancellation under `ensure` with abnormal observation through downstream continuations, preserving ordinary unwind semantics and existing Process custody; add the normative owner reference in `PROTOS_LANGUAGE_SPEC.md` and a navigation cross-reference in `io/EXTERNAL_PROCESS.md` §10 without changing its semantics.

## [0.1.524] - 2026-12-03

### D273-C2-R1 / I192 — Safe social metadata admission in std:html

- Extend `semantics/HTML.md` §6.2 with `meta.property` and exactly three exclusive `meta` forms: `charset` alone, `name` with `content`, or `property` with `content`.
- Admit the closed Open Graph vocabulary (`og:title`, `og:description`, `og:site_name`, `og:image:alt`, `og:type`, `og:url`, `og:image`, `og:image:width`, `og:image:height`) through `property` and the closed Twitter Card vocabulary (`twitter:title`, `twitter:description`, `twitter:image:alt`, `twitter:card`, `twitter:image`) through `name`, with exact case-sensitive selectors; reject every other field, prefix or extension.
- Define contextual `content` admission: ordinary Strings, the exact `og:type` and `twitter:card` enumerations, canonical positive ASCII decimal String dimensions without numeric conversion, and §7.1 absolute HTTP/HTTPS (`og:url`, `og:image`) or absolute HTTPS (`twitter:image`) references under the complete existing URI policy.
- Preserve the structured HTML architecture, public exports, existing named metadata, URI policy and exact spelling, escaping, deterministic attribute ordering, child occurrence order, resource limits, logical work and failure behavior.

## [0.1.523] - 2026-12-02

### I191 — Standard Library source analysis

- Establish `semantics/SOURCE_ANALYSIS.md` as the normative owner of the existing lossless Lexer, Highlight and written Surface AST Parser contracts under the three lowercase `std:source/...` routes.
- Preserve operations, schemas, errors, resource limits, freshness and authority-free analysis; specify independent public module initialization and Actor-local identity without changing Core or grammar.
- Register the four module-local Error prototypes in `semantics/ERRORS.md` and add the owner navigation in `PROTOS_LANGUAGE_SPEC.md`.

## [0.1.522] - 2026-12-02

### D269-F2 / D269-F2.1-B / I181-A — Explicit monotonic Timing and deadline observation

- Establish `io/TIMING.md` as the primary normative owner of the independently granted Timing capability, exact monotonic Integer coordinates, absolute one-shot timers and non-owning Future deadline observation.
- Define deadline ordering at the source Future's original terminal transition, expiry precedence, provider failures, bounded registration custody and a single host-revocation frontier.
- Reconcile `concurrency/FUTURES_AND_TASKS.md` and `concurrency/ACTORS.md` with the explicit Actor termination exception for still-pending Timing Futures, preserving ordinary Future and I/O commitment semantics.
- Define explicit same-Process spawn provisioning and non-transferability across ordinary Actor communication, distributed placement and isolated parallel execution in the corresponding concurrency owners.
- Reconcile `io/IO_CORE.md`, `io/PROCESS_IO.md`, `io/CLOCK.md` and `io/HTTP.md` with independent Timing authority, bootstrap, lifecycle and explicit application-level deadline composition.
- Register `DeadlineExceeded` directly under `Error` in `semantics/ERRORS.md`, reconcile module authority in `semantics/MODULES.md`, and update the normative ownership references.

## [0.1.521] - 2026-12-01

### D267-C1-R1 / I179 — Structured HTML Standard Library

- Add primary owner `semantics/HTML.md` for the ordinary `std:html` MODULE: exact public exports and bounded element/attribute vocabulary, frozen ordinary node data, contextual escaping, conservative `std:uri`-based URI admission, compact deterministic serialization, inclusive resource limits with deterministic logical work, and failure semantics.
- Add the normative owner reference in `PROTOS_LANGUAGE_SPEC.md` without introducing a Core type, Prelude binding, grammar change or authority.
- Register module-local `HtmlLimitError` directly under `Error` in `semantics/ERRORS.md`.

## [0.1.520] - 2026-11-28

### D268-R1 / I182-A — Secure namespace-aware XML Standard Library contract

- Establish `semantics/XML.md` as the normative owner of the ordinary
  `std:xml/xml` MODULE, the DTD-free XML 1.0 and Namespaces 1.0 profile,
  ordinary XML records, expanded-name queries, deterministic incremental
  events, explicit resource budgets, diagnostics, serialization and
  borrowed text-I/O adapters.
- Extend `semantics/ERRORS.md` only with the module-specific `XmlError`
  prototype and its normative ownership reference.
- Update `PROTOS_LANGUAGE_SPEC.md` and the canonical normative ownership
  map without introducing Core types, Prelude bindings, grammar changes
  or implicit I/O authority.

## [0.1.519] - 2026-11-27

### D266-D1 / I183 — Reusable semantic Markdown parser

- Add primary owner `semantics/MARKDOWN.md` for the ordinary `std:markdown` module: exact CommonMark 0.31.2 and selected GFM profiles, argument validation, public node contracts, reference resolution, pinned Unicode and entity handling, optional original scalar spans, deterministic resource limits and authority boundaries.
- Add the normative owner reference in `PROTOS_LANGUAGE_SPEC.md` without introducing a Core or Prelude binding.
- Register module-local `MarkdownLimitError` directly under `Error` in `semantics/ERRORS.md`.

## [0.1.518] - 2026-11-27

### D270-D / D270-D1-B / I184 — Explicit TCP transport abort and custody

- Primary owner `io/NETWORK.md`: define the ordinary `TcpConnection.abort()` operation, authentic receiver authority, irreversible cutover, escalation of pending close, fresh follower Futures and a single logical retirement outcome.
- Update `io/IO_CORE.md` and `io/BYTE_IO.md` to reconcile committed operation aftermath, previously admitted final effect attempts, incomplete output prefixes, zero logical read consumption, directional shutdown and safe physical retirement.
- Reconcile `io/PROCESS_IO.md` with existing Process and Actor custody boundaries without introducing implicit transport abort.
- Update `io/TLS.md` and `io/HTTP.md` to preserve authenticated TLS closure, transport Error identity, borrowed and owning custody, mandatory retirement and cooperative HTTP Host shutdown.

## [0.1.517] - 2026-11-27

### D265-D / I180 — Explicit resolved module references and HTTP Host composition

- Primary owner `semantics/MODULES.md`: specify `import.resolve(String)`, exact `import.isReference(value)` authentication and `import(reference)`; distinguish contextual String resolution, ordinary reference-object identity, retained canonical MODULE/SOURCE identity and Actor-local module instances. Resolution performs no initialization or cache insertion, FOREIGN reference acquisition is excluded, and explicit delegation grants only the acquired target without broadening package resolution authority or changing cache, cycle, visibility, failure-eviction or retry rules.
- Update `concurrency/ACTORS.md` and `concurrency/DISTRIBUTED_RUNTIME.md` for same-Process reference bootstrap and initialization-argument delegation within the exact authorized resolution environment, preserving atomic pre-cutover validation, post-cutover placement/admission, graph identity and destination-local initialization. Ordinary Actor and GroupRef communication retain their non-transferability rules; no cross-Process representation or placement API is introduced.
- Update `concurrency/PARALLEL_EXECUTION.md` to exclude reference argument and result transfer under `NonParallelValue`, preserving parallel Closure projection and ordinary lookup failure for unavailable caller captures; reconcile `semantics/VALUES_AND_COLLECTIONS.md` with ordinary reference identity, hashing, delegation and immutability.
- Update `io/HTTP.md` §15 to admit semantic Strings or genuine resolved references for handler/factory modules while retaining semantic String bindings, listener custody, readiness, lifecycle and mandatory cleanup. Factory initialization remains an ordinary request payload without spawn-only reference delegation.

## [0.1.516] - 2026-11-25

### D263-C / I176 — Contextual match with implicit lazy action Closures

- Primary owner `PROTOS_GRAMMAR.md`: define the contextual `match(subject) { key: action ... }` expression on a bare, ungrouped `match` with exactly one non-spread argument and an attached `{`, recognized before named-argument reinterpretation, committed to the unchanged Map construction entry table and never retried as a trailing Closure; specify syntactic action classification (explicit Closure literals after outer grouping are kept, every other right-hand side becomes an implicit parameterless Closure) and the mandatory desugaring to the ordinary `subject.caseOf(%{ ... })` send; add `contextual-match-suffix` and the Map construction productions to the compact EBNF.
- Update `PROTOS_LANGUAGE_SPEC.md` with the contextual `match` overview beside the other contextual control forms, and `semantics/MATCHING.md` sections 8 and 10 to recognize the contextual spelling without changing `caseOf` selection semantics or restoring any removed pattern-language institution.

## [0.1.515] - 2026-11-25

### D261-R2 / I174-G — Integrated FFM R2 conformance and normative reconciliation

- Primary owner `semantics/FFI.md`: reconcile the unified R1/R2 contract, supported JVM and integrated Native Image profiles, independent host authorization and exact signature admission, and current exclusions without changing the 42-member API.
- Update `semantics/SQLITE.md` only for the supported native execution profiles and `semantics/VALUES_AND_COLLECTIONS.md` for FFI descriptors, native regions, pointer capabilities and ordinary snapshots; retain existing transfer and SQLite behavior.

## [0.1.514] - 2026-11-25

### D261-R2 / I174-F — Ordinary prototype snapshots and native aggregate writeback

- Primary owner `semantics/FFI.md`: define readAs/writeFrom exact arities, direct prototype/layout association, detached ordinary objects and nested Arrays, local-slot admission and complete preflight.
- Specify canonical createSlot/slotValue/parent selection, ordinary member shadowing, snapshot lifetime independence and unchanged native pointer restrictions; record thirteen scalar descriptors and twenty-nine public operations.

## [0.1.513] - 2026-11-25

### D261-R2 / I174-E — Explicit union selection and staged Map/Array projection

- Primary owner `semantics/FFI.md`: define unionArm path identity, exactly one selection per reached union, and readFields/writeFields admitted regions and detached Map/Array shapes.
- Specify complete preflight before native mutation, unchanged destination bytes on rejection, pointer provenance and ordinary Actor/P transfer restrictions without implicit capability transfer.

## [0.1.512] - 2026-11-25

### D261-R2 / I174-D — Aggregate-by-value calls and exact Native Image group admission

- Primary owner `semantics/FFI.md`: define exact-layout group admission, call-time copies, independently owned aggregate results and outputs, and pre-entry rejection of unsupported declarations.
- Define Native Image admission by exact physical carriers and recursive aggregate layout independently of nominal identity and host library authorization; retain JVM linker-supported signatures and defer direct C arrays by value.

## [0.1.511] - 2026-11-25

### D261-R2 / I174-C — Bounded native memory, typed views and explicit extent assertions

- Primary owner `semantics/FFI.md`: define cType, allocate, native region indexing, slice, view, addressOf and assumeExtent, including admitted anchors, access modes, checked bounds and permanent revocation.
- Reconcile `semantics/MODULES.md`, `semantics/ERRORS.md`, `concurrency/ACTORS.md` and `concurrency/PARALLEL_EXECUTION.md` with native memory acquired independently of a C library, RootActor authority and nontransferable native capabilities.

## [0.1.510] - 2026-11-25

### D261-R2 / I174-B — Typed native pointers and original-owner provenance

- Primary owner `semantics/FFI.md`: define typed pointer, nullable pointer and borrowedPointer admission, addressOf provenance, pointer outputs, null-result errors, borrow epochs and owner revocation.
- Update `concurrency/ACTORS.md` to include native pointer capabilities in the existing Actor-transfer restriction; pointers introduce no Core family or implicit native-memory access.

## [0.1.509] - 2026-11-25

### D261-R2 / I174-A — Fixed-width scalars, declarative layouts and RootActor native admission

- Primary owner `semantics/FFI.md`: define the D261-R2 scalar and declarative layout surface, exact scalar admission and f32 rounding, layout/prototype identity separation, bindPreserving and RootActor-only native FFM authority.
- Reconcile `concurrency/ACTORS.md`, `semantics/ERRORS.md`, `semantics/MODULES.md` and `semantics/SQLITE.md` with the native authority boundary and unchanged ordinary module, error, transfer and trusted in-process contracts.

## [0.1.508] - 2026-11-24

### D262-A / I173 — Explicit reflective local slot creation and update

- Primary owner `semantics/OBJECT_MODEL.md`: records the owner-selected D262-A
  contract. The standard root `Object` gains two ordinary local slots,
  `createSlot(name, value)` and `updateSlot(name, value)`, and remains frozen
  before guest observation. Core Reflection extends the semantic-String
  name-domain rule to both operations and defines exactly two formals `name`
  and `value` under ordinary positional/named/spread association; arbitrary
  Unicode scalar-value sequences as names without identifier restriction,
  normalization or coercion; OPEN-only creation of an absent local slot;
  update of an existing local slot on OPEN or CLOSED receivers; FROZEN,
  duplicate-creation, missing-local-update and represented-Number receiver
  failures as fresh ordinary Errors; no upsert, delegation search, Closure
  activation or binding, extra suspension point, or dependence on other
  overridable reflective messages. The structural return-contract table gains
  `createSlot`/`updateSlot -> exact supplied value`.
- `semantics/EXECUTION_AND_CONTROL.md`: §4 applies both operations to genuine
  execution contexts without exception, preserving live lexical membership,
  creation after capture, dynamic shadowing, captured-binding update,
  PRESENT(null) versus absence, removal and recreation, and SOURCE/MODULE
  ownership; `context.updateSlot` targets exactly that context. §6 states that
  lookup observes reflective mutation. §8.1 distinguishes the reflective
  message send (complete ordinary evaluation and association before mutation,
  explicit receiver target) from bare assignment, whose §7 early destination
  selection is unchanged.
- Unchanged: grammar, indexed access and `at`/`atPut`, object delegation,
  Error taxonomy, Closure capture, Actor transferability, host interoperation,
  FFM, MODULE export policy, `slotNames()` ordering and snapshot rules, and
  `removeSlot`, `close`, `freeze`, composition, `without` and `alias`.

## [0.1.507] - 2026-11-22

### D256-C1R — Ratified SQLite Standard Library contract

- Primary owner `semantics/SQLITE.md`: records owner ratification on
  2026-11-22 of the ordinary `std:sqlite` contract: memory and persistent
  acquisition, with `readOnly`, `readWrite` and default `readWriteCreate` modes.
- Arguments are validated before native acquisition; writable acquisition
  verifies the effective main-schema mode. Manual BEGIN/COMMIT/ROLLBACK use
  prepared Statements; `inTransaction()` directly observes SQLite autocommit,
  including active transactions after failed COMMIT and automatic rollback.
- Busy timeout accepts Integer milliseconds in `0..2147483647`, with zero
  disabling the handler; it concerns qualifying lock waits, not query deadlines
  or cancellation. Existing single-statement SQL admission, typed bindings,
  copied results and 16 MiB TEXT/BLOB bounds are preserved.
- Connections and Statements remain Actor-local, synchronous resources with
  explicit cleanup, at-most-once destruction, primary-error preservation and
  fresh terminal close Futures. No implicit native suspension or cancellation.
- D259 host authorization remains explicit. Trusted native SQLite executes
  under OS process authority, without confinement by guest Filesystem grants.
  SQLite owns locking, journals, WAL and recovery; durability depends on its
  configuration, VFS, filesystem and storage, without universal physical
  power-loss guarantees.
- Navigation: `PROTOS_LANGUAGE_SPEC.md` links the SQLite domain owner. No Core
  type, global storage capability, public `std:ffi` API or Java runtime change.

## [0.1.506] - 2026-11-21

### D259-B2+A / I169 — Trusted native FFM library allowlist

- `semantics/FFI.md`: host-supplied table of logical library aliases to native
  targets (exact load name passed unchanged to the operating-system loader, or
  host-supplied absolute path passed unchanged), empty by default; provider
  presence authorizes nothing, including `sqlite3`; case-sensitive aliases
  matching `[A-Za-z_][A-Za-z0-9_]{0,127}`; `import("ffi:<alias>")` names an
  alias, never a file, and never widens authorization; Protos performs no
  additional directory search, name derivation, prefix/suffix or version
  selection, while the OS loader's own search, dependency and initializer
  effects are accepted risks; valid unauthorized aliases fail with
  `unauthorized-library` before `protos-ffm` creates any Linker or Arena for,
  or loads, that library (no guarantee that no other provider, Actor or
  trusted Java code previously executed native code); the alias is a logical
  identifier never interpreted as a file path or native load name; invalid
  aliases follow ordinary import resolution, and unloadable authorized targets
  fail with `library-unavailable`; embedding authorization through immutable
  `protos-ffm` options `library.<alias> = <target>`; Protos permissions remain
  independent; authorized libraries run `TRUSTED_IN_PROCESS` with no isolation
  guarantee for library-internal global state; lazy loading, R1 ABI, errors
  and synchronous calls unchanged; no new `std:ffi` API or SPI.
- `concurrency/ACTORS.md` §24K.1: explicit, narrow exception to the foreign
  mutable state rule for host-authorized trusted in-process native library
  global state only; managed object isolation, handle non-transferability,
  Actor-local MODULEs, §24J and the general prohibition for all other foreign
  providers and Java/host state are preserved.
- `io/PROCESS_IO.md`: capability grants govern Protos APIs but do not confine
  a trusted in-process C library; Protos Process distinguished from the
  operating-system process; repeatable CLI option `--allow-library
  alias=target` before the application entry for file, `-e`, REPL, `run` and
  `debug` (not bundled tools); duplicate, malformed or relative assignments
  are configuration errors; the option does not grant FFM provider JAR trust;
  no new Core capability or bootstrap slot.

## [0.1.505] - 2026-11-21

### D229-B1 / I166 — Explicit external OS execution capability (normative integration)

- `io/EXTERNAL_PROCESS.md` (new primary owner): optional host-granted
  bootstrap-local `execution` capability, independent of every other grant,
  selected only by default-off `--allow-execution` (standalone CLI) or
  `protos.AllowExecution` (Polyglot embedding); no other host permission
  implies it and it widens no host permission. Definitive public API:
  `execution.start(executable, arguments, environment, workingDirectory)` with
  exactly four arguments (`String`, `Array` of `String`, complete `Map` of
  `String` to `String`, `String | null` where `null` selects the grant
  default), returning `Future<ChildProcess>`; `stdin()`, `stdout()`,
  `stderr()`, `wait()` and `terminate()`. Invocation snapshot; validation
  before any effect with `InvalidIOArgument`, denial and creation failures as
  `IOError`. Zero-child commitment frontier, cancellation precedence and
  custody of uncertain launches; PID-independent child identity. `ExitStatus`
  selectors `exited()`, `exitCode()` and `signaled()` with exactly two
  verified variants (normal exit with Integer code; signal termination with
  `null` code), no public signal number, and conservative classification: no
  numeric inference of signals, and `wait()` fails with `IOError` when the
  terminal category cannot be reliably established. Fresh-Future `wait`
  observing one stable terminal content; independent binary
  stdin/stdout/stderr endpoints with finite buffering and no automatic drain;
  endpoint closure is not termination but may have indirect native effects;
  best-effort `terminate`; Process custody, Actor death, Process termination
  cutover, host cleanup and reap obligation. Explicit same-Process Actor
  delegation of the grant as a non-amplifying local view, no `Actor.spawn`
  inheritance, `ChildProcess` and endpoints non-transferable
  (`NonTransferableValue`) and excluded from P (`NonParallelValue`), no
  cross-Process or cross-Context authority; conservative portability limits.
  No executable implementation is introduced.
- `AGENTS.md`: canonical specification map lists `io/EXTERNAL_PROCESS.md` as
  the owner of external OS execution.
- `io/PROCESS_IO.md`: Root external execution capability provisioning with
  `--allow-execution` and `protos.AllowExecution`, embedding and
  message-service slot lists, §28 boundary and custody of
  children, and Filesystem non-confinement of OS children.
- `io/IO_CORE.md`, `io/BYTE_IO.md`: module lists, scope, shared Future/error
  and commitment rules, and external child endpoint specialization.
- `concurrency/FUTURES_AND_TASKS.md`, `concurrency/ACTORS.md`,
  `concurrency/PARALLEL_EXECUTION.md`, `concurrency/DISTRIBUTED_RUNTIME.md`,
  `semantics/MODULES.md`, `semantics/ERRORS.md`: launch/wait Future
  relationships, delegation and Actor death, P rejection, distributed
  separation, import non-authority and existing Error categories, including
  `IOError` for a `wait()` whose terminal category cannot be reliably
  established.

## [0.1.504] - 2026-11-19

### D252-C1 / I162 — Standard String, Vector and Matrix traversal

- `semantics/VALUES_AND_COLLECTIONS.md` specifies ordinary `String.each`,
  `Vector.each` and `Matrix.each`: Unicode-scalar or shallow numeric-snapshot
  traversal, one argument per callback, exact receiver result, validation even
  when empty, and ordinary invocation, suspension and control transfer.

## [0.1.503] - 2026-11-19

### D249-A1 / I164 — Explicit standalone CLI Resolver selection
- `io/PROCESS_IO.md`: document default-off `--allow-resolver` for application
  SOURCE, expression, REPL, debug, package and service entries; independent
  authority, entry-bound option admission, Tool exclusion and bootstrap-local
  ownership. Standard Polyglot embedding and `NETWORK.md` §14 are unchanged.

## [0.1.502] - 2026-11-10

### D238-B1-SQL-R1 / LIB028-S1 — Protos-first Standard Library FFI R1
- `semantics/FFI.md` (new): ordinary immutable descriptors, Closure bindings,
  exact ABI admission, fresh output Arrays, owned-resource custody and irreversible
  release, borrowed-memory public boundary, host authority and initial platform limits.
- `semantics/MODULES.md`: source MODULE/private context and authority-free import;
  preserve foreign facade lifecycle and ModuleKey identity.
- `semantics/VALUES_AND_COLLECTIONS.md`: link descriptors, Arrays and opaque
  references without a new Core family or changes to D188 identity/projection.
- `semantics/CALLABLES.md`: ordinary public binding Closures and invocation.
- `semantics/ERRORS.md`: existing pre-entry Error / entered ForeignError boundary.
- `concurrency/ACTORS.md`, `concurrency/PARALLEL_EXECUTION.md`: native resource
  non-transferability and no implicit authority inheritance, suspension or parallelism.

## [0.1.501] - 2026-11-09

### D253-C1 / I163 — Explicit Core wall-clock nanoseconds
- `io/CLOCK.md` (new): source-backed, authority-free Clock protocol; independent
  host grant; synchronous exact epoch-nanoseconds Integer; ordinary errors,
  revocation, isolation, portability and explicit Instant/JWT/logging composition.
- `io/PROCESS_IO.md`: initial RootActor private bootstrap placement and independent
  CLI/Polyglot authorization, absent by default in direct and service entries.
- `io/IO_CORE.md`: synchronous observation and existing Error/lifecycle categories.
- `concurrency/ACTORS.md`, `concurrency/PARALLEL_EXECUTION.md`: reject live Clock
  authority while preserving ordinary transfer of Integer samples.
- `semantics/MODULES.md`: Clock follows private initial-module slot placement.

## [0.1.500] - 2026-11-09

### D246-C / I161 — Strict HS256 JWT and Base64url
- `auth/JWT.md` (new): define authority-free `std:auth/jwt` with synchronous `issue` and `verify`, actual Bytes signing keys of 32–4096 octets, caller-provided strict own-slot policy and trusted exact Instant, protected compact HS256 only and fresh `JwtError` for malformed/unauthenticated tokens.
- Strict JWT registered claims and exact integral NumericDates, nanosecond precision with configurable bounded skew, full HMAC-SHA256 verification before parsing/returning payload, strict JOSE header, duplicate-name rejection, and bounded token/header/payload/depth resources.
- `encoding/BASE64URL.md` (new): independent reusable strict canonical unpadded RFC 4648 URL-safe binary-to-ASCII module, exact arbitrary octets and fresh standard Bytes output; invalid types or noncanonical encodings signal fresh ordinary Error.
- `semantics/ERRORS.md`: register the ordinary Standard Library `JwtError` prototype under `Error`; neither module adds a Core/Prelude member or ambient authority.

## [0.1.499] - 2026-11-08

### D244-C / I159 — Standard HMAC-SHA256
- `semantics/CRYPTO.md` (new): define `std:crypto/hmac_sha256` as an
  authority-free standard cryptographic module exposing `digest(key, message)`
  and `verify(key, message, tag)` for actual `Bytes` inputs.
- `digest` returns a fresh, independent, mutable 32-byte HMAC-SHA256 result.
  `verify` accepts only complete 32-byte tags, returns `false` for incorrect
  lengths or contents, and performs fixed-length tag comparison without
  data-dependent early termination.
- Define exact input validation and bounds: key length `0..4096` bytes and
  message length `0..16777216` bytes; invalid argument types and out-of-range
  inputs signal ordinary Protos errors.
- Keep the cryptographic primitive in a private JCA-backed facility, without
  a public native Core selector, ambient host authority, or private bridge
  exposure through the module API.

## [0.1.498] - 2026-11-08

### I156 — File position after a committed failed write of unknown progress (owner-approved A)
- `io/FILESYSTEM.md` §18.2.1: when a committed failed positioned write has an unknown exact
  prefix, the File cursor is indeterminate. No position-dependent operation can assume `k = 0`
  or guess an offset. `position`, `read`, `write`, and `seekBy` fail with `IOError`; a successful
  absolute `seek` or `seekToEnd` recovers a reliable position. Position-independent operations
  and close remain available. Known-prefix writes preserve the existing exact `p + k` contract.
- `io/BYTE_IO.md` §10: clarify that this is a standard File-specific recovery contract, not
  a new universal ByteSeekable failure state or observable write-prefix count.

### D251-A1 / I158 — Suspendible Actor bootstrap
- `concurrency/ACTORS.md`, `concurrency/FUTURES_AND_TASKS.md`: bootstrap
  execution may suspend on pending provider Futures while the Actor remains
  INITIALIZING; continuation ownership, cancellation and service completion
  follow the existing Actor/Process lifetime rules.
- `semantics/MODULES.md`, `semantics/EXECUTION_AND_CONTROL.md`: SOURCE and
  MODULE bootstrap retain their distinct context and public object identities
  across suspension and resumption.

## [0.1.497] - 2026-11-08

### D243-C / I157 — Explicit secure Entropy capability
- `io/ENTROPY.md` (new): separately host-granted, bootstrap-local `entropy`;
  authority-free frozen protocol; `bytes(count) -> Future<Bytes>` for Integer
  `0..65536`; fresh independent open mutable Bytes and `InvalidIOArgument`,
  `IOError`, `IOLifecycleError`, asynchronous commitment/cancellation,
  idempotent `close() -> Future<entropy>`, Process/host revocation,
  Actor/P nontransferability and CSPRNG JVM/Native security assumptions.
- `io/PROCESS_IO.md`: optional, independent RootActor `entropy` grant for
  initial SOURCE/MODULE direct and service modes; absent without authority;
  per-Context embedding `protos.AllowEntropy` defaults false and is
  independent of Network, Resolver, Filesystem, Process and import rights.
- `io/IO_CORE.md`: cross-reference for Entropy's Future-returning and
  Closable semantics; no duplicate commitment/cancellation/lifecycle model.
- `concurrency/ACTORS.md`: grant rejected by ordinary Actor
  send/request/reply/spawn graph transfer; broker references and completed
  Bytes remain transferable by their respective existing contracts;
  `Host.owningWithFactory` Worker initialization is ordinary Actor transfer.
- `concurrency/PARALLEL_EXECUTION.md`: grant is `NonParallelValue` across P;
  completed Bytes remain ordinary copied data and confer no authority.

## [0.1.496] - 2026-11-06

### D242 / I151 — MODULE/SOURCE separation and public module objects
- `semantics/MODULES.md`: `import(String)` resolves exactly two source-backed
  target kinds. A MODULE is a logical directory with a mandatory
  `module.protos`; importing it answers a distinct ordinary public module object,
  cached as `INITIALIZING` before its initializer runs in a separate private
  initializer context. Bare top-level declarations stay private; `this.Name:`
  publishes an ordinary own slot immediately; the final expression never replaces
  the public object; recursive imports observe the identical partial object;
  failure evicts the active entry without rollback. A SOURCE is an explicitly
  authorized exact `.protos` file whose import result remains its complete
  `moduleContext`. Target kind is part of canonical `ModuleKey` identity;
  explicit relative SOURCE imports, module-directory discovery without suffix
  inference, fallback, search paths or parent initialization, exact spelling,
  `[exports]` as logical module directories, `dep:` confinement and rejection of
  direct SOURCE imports of `module.protos` are specified. Runtime-provisioned
  and RootActor bootstrap-local facilities belong to private initialization
  authority.
- `semantics/EXECUTION_AND_CONTROL.md`: MODULE initializer lexical chain
  private context → public module object → frozen prelude; `context` is the
  private context and `this` the public object; no module-specific lookup,
  assignment or slot-creation rule.
- `semantics/CALLABLES.md`: Closures published by a MODULE keep lexical capture
  and follow ordinary receiver-bound extraction, `methodHome` and `super`;
  published objects keep identity and delegation parent.
- `semantics/OBJECT_MODEL.md`: module publication is ordinary slot creation.
- `concurrency/ACTORS.md`: bootstrap selects an exact own slot of a MODULE's
  public object or of a SOURCE's complete context; private initializer bindings
  and bootstrap-only capabilities are never searched or published.
- `PROTOS_LANGUAGE_SPEC.md`: overview sentence on top-level bindings updated.
- Standard Library routes in normative documents use the lowercase/underscore
  MODULE spellings (for example `std:http/server`, `std:network/resolvers`).

## [0.1.495] - 2026-11-06

### D241-B / I148 — Named open options and required listen parameters
- `io/FILESYSTEM.md` §18.0: the public surface is
  `filesystem.open(path, read: true, write: false, create: false,
  createNew: false, truncate: false)`; the five options are optional D237
  parameters with exactly those defaults, also bindable positionally after
  `path`. The public options object and its local/inherited slot rules are
  withdrawn; the bound tuple is captured once before any namespace or backend
  operation. Unknown labels and positional/named collisions are D237
  association Errors before entry; surplus positional values follow ordinary
  Closure binding; correctly bound non-Boolean values and invalid combinations
  answer a failed `InvalidIOArgument` Future.
- `io/NETWORK.md` §§5, 7: `network.listenTcp(ipVersion:, address:, port:)`
  takes three required parameters with no defaults; explicit `null` for
  `address` or `port` is a value, distinct from omission. The public
  `localRequest` object is withdrawn; association Errors precede entry, while
  omitted or invalid values answer a failed `InvalidIOArgument` Future with no
  backend effect.

## [0.1.494] - 2026-11-06

### D241-B / I149, I150 — Named per-call options for Host, UrlClient and TLS
- `io/HTTP.md`: `Host.owning` and `Host.owningWithFactory` take the named
  parameters `workers`, `maxConnections`, `maxPendingAccepts` (defaulting to
  the bound `workers`) and `limits` instead of a public `options` object;
  `initialization` remains a separate payload and `limits` a reusable object.
  `UrlClient.requestOne(url, request, limits, network:, resolver:, trust:)`
  replaces the `authorities` object; an omitted authority is distinct from
  `null` and answers an already failed `InvalidIOArgument` Future. D237
  association Errors precede the domain errors; the internal TLS handshake
  uses its defaults.
- `io/TLS.md`: `handshake` and `handshake.owning` take the four named
  configuration parameters with their defaults; omitted `alpn` versus
  `alpn: null`; the public options-object rules (unknown and inherited
  fields) are withdrawn; D237 precedence over invalid bound values.

## [0.1.493] - 2026-11-05

### D239-C1 / I145-A — Ordinary `Object.construct` protocol
- `semantics/CALLABLES.md`: standard `Object.call` sends the ordinary
  `construct` message for non-Closure ordinary receivers and answers its exact
  result; new standard `Object.construct` (fresh child, `init`, result ignored);
  custom `construct` result semantics, two-stage transparent `(P,K)`
  forwarding by the actual standard implementations, lookup/error precedence,
  changed meaning of pre-existing `construct` slots, and standard factories
  specialized through `construct`.
- `semantics/OBJECT_MODEL.md`: default construction is the inherited ordinary
  `construct` message; one additional observable root-local slot, no
  privileged prototype category.
- `semantics/EXECUTION_AND_CONTROL.md`: ordering of the nested `construct` and
  `init` selections, no argument re-evaluation, `super.construct` as an
  ordinary super send.
- `semantics/VALUES_AND_COLLECTIONS.md`: Array, Map, IdentityMap, Bytes and
  numeric conversion factories own `construct`; `%{...}` eligibility requires
  canonical `Object.call` and canonical `Map.construct`; Range and
  InvertedRange own `construct` instead of `call` (six own slots unchanged).
- `PROTOS_GRAMMAR.md`, `PROTOS_LANGUAGE_SPEC.md`: explanatory alignment of
  polymorphic invocation and `%{...}`; no syntax change.
- `io/TEXT_IO.md`, `io/BYTE_IO.md`: borrowing wrapper and Bytes factories
  reached through `construct`; lifecycle and ownership unchanged.
- `runtime/ABSTRACT_RUNTIME.md` (informative): `objectCall` / `objectConstruct`
  two-stage sketch.

## [0.1.492] - 2026-11-03

### D237 / I143 — Contextual named arguments and MIX-C R3 association
- `PROTOS_GRAMMAR.md`: contextual `identifier: expression` named-call items,
  precedence of contextual control forms, positional slot-creation grouping,
  bracket Array call sugar and syntax-time duplicate-label rejection.
- `semantics/CALLABLES.md`: exact once-only receiver/argument evaluation,
  independent positional `P` and named `K` packet, dynamic selected-call
  association, MIX-C positional-first formal binding, collisions, default
  presence, rest exclusion, and forwarding by the actual standard `Object.call`
  implementation to a Closure or a fresh child's selected `init`.
- `semantics/VALUES_AND_COLLECTIONS.md`: Array's positional-only standard
  factory, bracket named-item equivalence and lexical shadowing, spread's
  positional-only contribution, frozen positional-only rest Arrays, and
  positional-only foreign projected/interop entry without name inference.
- `semantics/ERRORS.md`: syntax-time duplicate labels versus fresh generic
  runtime binding failures, lookup-error precedence, and pre-foreign-entry
  failures distinct from `ForeignError`; no new Error taxonomy.
- `semantics/EXECUTION_AND_CONTROL.md`: `super` sends preserve receiver,
  ordinary left-to-right argument evaluation, both packet components, lookup
  before formal-name association, and selected-implementation semantics.
- D237 adds no reserved words, host/foreign name reflection, new Core value
  family, implicit callable signature, or Actor/P boundary behavior.

## [0.1.491] - 2026-11-02

### D213 / LIB023-B/C — Standard Library Array queries and bulk transformations
- `semantics/VALUES_AND_COLLECTIONS.md`: document ten additional ordinary functions of `std:collections/Array` approved in D213. They do not become Core Array selectors and do not alter Array's fixed-size, dense indexed state or the previously published LIB023-A operations.
- `find(array, predicate)` answers the first matching snapshotted element or `null`; `contains(array, sought)` scans left-to-right using `element == sought`, without Set hashing. `any` and `all` short-circuit, answering `false` and `true` respectively on empty Arrays. Predicate results must be canonical Booleans; invalid results signal `InvalidPredicateResult`.
- `take(array, count)` and `drop(array, count)` require a nonnegative semantic Integer, saturate counts at source size, and return fresh shallow base Arrays even for empty and no-op results; no numeric coercion or negative indexing is introduced.
- `flatMap(array, transform)` processes a snapshot in order, requires every mapper result to be a standard Array, captures each returned chunk immediately, and flattens exactly one level. `zip(left, right)` truncates at the shorter input and creates independent fresh two-element pair Arrays.
- `partition(array, predicate)` invokes its strict-Boolean predicate once per snapshotted element and returns a fresh outer Array of stable-order fresh matching/rejected buckets. `distinct(array)` preserves first representatives in source order under the existing ordinary Set/Map `hash` and `==` membership rules; it remembers membership decisions instead of repeating user effects during output assembly.
- All operations retain standard Array receiver-domain checks, shallow snapshot/callback and error propagation, identity-preserving elements, fresh open result storage, and existing Actor/P isolation. They introduce no native builder, new callback or equality protocol, or implicit parallel operation.

## [0.1.490] - 2026-11-01

### D231-F2-PURE — contextual generic and numeric for as ordinary each/eachStep sugar
- `PROTOS_GRAMMAR.md` §36 **Contextual `for` expression**: on the bare,
  ungrouped identifier `for`, the exact headers `for(binder in iterable)`,
  `for(binder, start, stop)` and `for(binder, start, stop, step)` with an
  attached braced body (no logical NEWLINE before `{`) are reinterpreted
  contextually. They desugar respectively to the ordinary sends
  `iterable.each(binder => { body })`,
  `Range(start, stop).each(binder => { body })` and
  `Range(start, stop).eachStep(step, binder => { body })`. For these shapes
  the contextual reading takes precedence over a lexical binding named `for`;
  `(for)(...)`, `holder.for(...)`, `for(...)` without an attached body, other
  argument counts, spread arguments and a non-identifier first argument keep
  their ordinary call meaning. `for(item in iterable)` without an attached
  body is a syntax error. The compact EBNF gains `contextual-for-suffix`.
- `Range` is an ordinary lexical lookup and call; `start` and `stop` are
  evaluated once, in order, and the `Range` call completes before `step` is
  evaluated and the body Closure is constructed. Direction selection (D236),
  `step` validation, traversal and the result are those of the ordinary
  `Range` call and the receiver's `each`/`eachStep`; the result of the
  expression is the result of that send. Through ordinary flexible arity, the
  binder of `for(key in map)` receives the key.
- Preserved: `for` and `in` stay ordinary identifiers and are never lexical
  reads; the binder is the single plain parameter of an ordinary body
  Closure, so `context`, `this`, `super`, `methodHome`, captures, `^`,
  `return`, `ensure`, Errors and Futures keep ordinary Closure semantics. No
  loop-specific canonical node, `break`, `continue`, iterator protocol,
  reserved word or runtime primitive is added; `CALLABLES.md`,
  `EXECUTION_AND_CONTROL.md` and `VALUES_AND_COLLECTIONS.md` are unchanged.

## [0.1.489] - 2026-11-01

### D236-B1 — Bidirectional guarded Range constructors
- `semantics/VALUES_AND_COLLECTIONS.md` **Standard directed Integer Range and
  InvertedRange**: invoking either canonical prototype now selects the result
  prototype from the exact order of its two Integer bounds. `Range(a, b)`
  answers a `Range` when `a <= b` and an `InvertedRange` when `a > b`;
  `InvertedRange(a, b)` answers an `InvertedRange` when `a >= b` and a `Range`
  when `a < b`. Equal bounds keep the invoked prototype and denote an empty
  range. Bounds are never swapped or converted; results remain fresh, frozen
  instances with exactly the local slots `start` and `stop`. This replaces
  D232's rule that bounds in the wrong order signal `Error`.
- Each prototype now owns six methods: an ordinary source-defined `call` joins
  `init`, `each`, `eachStep`, `invert`, and `reverse`, replacing D235-B1-F's
  statement that construction relies only on the inherited `Object.call`. The
  `call` validates arity and Integer membership before comparing bounds,
  constructs a matching direction through `super.call`, and invokes the other
  canonical prototype for the opposite direction. For any noncanonical
  receiver it delegates to `Object.call` through `super.call` with the
  original receiver and complete argument vector.
- `init` stays strict (parent, arity, domain and direction checks) and does
  not redirect construction. Traversal, the `eachStep` sign rule (now
  determined by the result prototype), `invert`, `reverse`, identity
  equality, Core/Prelude ownership, freezing and sharing, and the two-member
  `std:collections/Range` compatibility module are unchanged. No syntax, Core
  family, export, or Java kernel is added; `CALLABLES.md` is unchanged.

## [0.1.488] - 2026-11-01

### D235-B1-F — Frozen Core Range prototypes with module compatibility
- `semantics/VALUES_AND_COLLECTIONS.md` **Standard directed Integer Range and
  InvertedRange**: `Range` and `InvertedRange` become exactly two canonical
  Core-owned, source-backed prototypes delegating to `Object`, published as
  ordinary standard-prelude bindings and therefore available without import.
  Both prototypes, their methods and reachable standard graph are frozen and
  physically shared across Actor/P executions; ordinary prelude shadowing and
  frozen-binding assignment rules apply. This replaces D232's module-only
  placement and its statement that the prototypes are not frozen.
- `std:collections/Range` remains an importable source-backed compatibility
  module whose Actor-local instance holds exactly the two public slots
  `Range` and `InvertedRange` from `moduleContext` creation, initially the
  same canonical identities as the prelude bindings; rebinding a module slot
  never affects the canonical prototypes. Module identity, caching, cycles and
  failure semantics are unchanged.
- The D232 constructor, bound, step, traversal, callback and transformation
  contract is unchanged. No grammar, `for` syntax, Iterator protocol or Core
  value family is introduced.

## [0.1.487] - 2026-11-01

### D234-B2-S1 — Contextual `return` spelling of non-local return
- `PROTOS_GRAMMAR.md` section 11 **Non-local Return** and the **Compact EBNF**:
  `non-local-return` gains the `contextual-return` alternative
  `"return", expression`; `return a + b` means `^(a + b)`. Section 36 gains
  **Contextual `return` expression (D234-B2-S1)**: structural recognition only
  where an expression begins, for the bare ungrouped identifier `return`
  immediately followed (no logical NEWLINE) by an operand-start token; a
  following `(` qualifies only for exactly one non-spread expression or a
  Closure parameter list; a complete assignment or slot-creation target rooted
  at `return` stays ordinary. A logical NEWLINE after bare `return` separates
  expressions; block comments do not. Approved incompatibilities are exactly
  `return(x)`, `return - x`, `return ~ x`, `return[0]` and `return { a: 1 }`,
  each reachable in its ordinary meaning through `(return)`. Section 35 and
  the D210-Q2 contextual-identifier sentence reference the new form.
- `semantics/CALLABLES.md` 13 **Return Semantics**: `return value` is
  normatively the same non-local return as `^value` (same captured return
  home, single operand evaluation, Errors, `InvalidReturn`, `ensure`), not a
  local Closure return.
- `PROTOS_LANGUAGE_SPEC.md` 33: removes the future-question wording; `return`
  is still not reserved. No new runtime return mechanism, Closure category, or
  return-home protocol; `^` and its newline-continuation rule are unchanged.

## [0.1.486] - 2026-11-01

### D233-B1 — Fixed bitwise and shift operator syntax
- `PROTOS_GRAMMAR.md` section 21 **Operators** and 39 **Compact EBNF**: four
  new left-associative precedence levels between comparison and additive
  (`|`, binary `~`, `&`, `<<`/`>>`, lowest to highest) and `~` added to
  `unary-operator`. Section 21 defines the six mandatory desugarings `a & b` ->
  `a.bitAnd(b)`, `a | b` -> `a.bitOr(b)`, `a ~ b` -> `a.bitXor(b)`, `~a` ->
  `a.bitNot()`, `a << n` -> `a.shiftLeft(n)`, `a >> n` -> `a.shiftRight(n)`
  as ordinary sends with ordinary lookup and strict, once-only, left-to-right
  operand evaluation. The single token `~` is unary or binary by grammatical
  position only.
- Section 21.1 and **Symbolic Operator Lexing**: five fixed spellings `&`, `|`,
  `~`, `<<`, `>>` join the fixed token set; `operator-character` and maximal
  munch are unchanged (`a~~b`, `a&-b`, `a<<-1`, `a>>=b`, `a>>>b`, `a~=b` remain
  lexical errors). Newline continuation after a binary operator and the absence
  of leading-operator continuation are restated for the new operators.
- `semantics/VALUES_AND_COLLECTIONS.md` **Standard Integer bitwise messages**,
  `semantics/CALLABLES.md` 21.1 and the `PROTOS_LANGUAGE_SPEC.md` 21.1 anchor
  reference the desugaring. No change to D230-C1 numeric semantics, no custom
  operators (D149 unchanged), no reinterpretation of `^` (still non-local
  return), no change to `&&`/`||` laziness, and no `>>>`, `^^`, or compound
  assignment forms.

## [0.1.485] - 2026-11-01

### D232 — Standard Library directed Integer Range and InvertedRange
- `spec/semantics/VALUES_AND_COLLECTIONS.md` **Standard Library directed
  Integer Range and InvertedRange (D232)**: `std:collections/Range` exports
  exactly the ordinary prototypes `Range` and `InvertedRange`, constructed
  through inherited `Object.call` and `init` with exactly two Integer bounds;
  the first bound is included and the second excluded. Wrongly ordered bounds
  signal an `Error`; equal bounds are empty. Instances have their prototype as
  immediate parent, reflectable local `start`/`stop` slots and are frozen.
- `each`, `eachStep` (strictly positive step for `Range`, strictly negative
  for `InvertedRange`, invalid steps rejected even when empty), `invert`
  (swap bounds and direction) and `reverse` (same elements, opposite order)
  are defined with exact formulas over arbitrary-precision Integers, ordinary
  callback, Error, non-local return and `ensure` propagation, no implicit
  Future await, and identity equality.
- Incompatibly replaces the LIB017 helpers `each(start, stop, block)` and
  `reverseEach(start, stop, block)`. No operator, syntax, Iterator protocol or
  Core family is added.

## [0.1.484] - 2026-11-01

### D230-C1 — Standard Integer bitwise messages
- `spec/semantics/VALUES_AND_COLLECTIONS.md` **Standard Integer bitwise
  messages**: the common `Integer` prototype defines `bitAnd`, `bitOr`,
  `bitXor`, `bitNot`, `shiftLeft` and `shiftRight` over the infinite
  two's-complement bit sequence of an unbounded Integer. `bitNot()` is
  `-x - 1`, `shiftLeft(n)` is exactly `x * 2^n`, and `shiftRight(n)` is
  `x / 2^n` rounded toward negative infinity.
- Receivers and arguments must be Integer values of either concrete family;
  delegating objects, non-Integer arguments, wrong arity and negative shift
  counts signal an `Error`, with no implicit conversion. Shift counts are
  never reduced modulo a host width; a nonzero `shiftLeft` beyond
  implementation resources is a resource failure, never a truncated result.
- Results follow canonical SmallInteger/BigInteger normalization; lookup,
  dispatch, extraction and overriding are ordinary. The former exclusion of
  Integer bit-manipulation protocols is replaced by this section; wrapping
  protocols remain excluded. No grammar operator or fixed-width family is
  added, and `div`, `mod`, equality and dispatch are unchanged.

## [0.1.483] - 2026-10-30

### D225-B1 — Optional RootActor message-service bootstrap
- `spec/concurrency/ACTORS.md` §32: a host selects either the unchanged
  direct RootActor entry or an explicit message-service bootstrap entry.
  The existing RootActor initializes one canonical module and invokes one
  local binding with no arguments, installs exactly one ordinary behavior
  object before `READY`, and then handles ordinary messages. Invalid or
  failing bootstrap terminates the RootActor and its Process. No extra Actor,
  bootstrap operation, implicit service locator or behavior replacement.
- `spec/semantics/MODULES.md`: the service entry uses the importable initial
  module cache, canonical `ModuleKey`, initial-module context, local binding
  selection and the existing failed-initialization lifecycle. Recursive
  imports share the same module instance; default direct entry is unchanged.
- `spec/io/PROCESS_IO.md`: the service initial module receives only the
  existing bootstrap-local Process and independently host-granted resource
  slots. Imports, application module catalogs and child Actors do not gain
  them, and GroupRef/message transfer does not leak them.
- `spec/concurrency/DISTRIBUTED_RUNTIME.md` §50A: explanatory cross-reference
  to the existing single-member `Actor.group(Actor.current())` GroupRef;
  routing, Process ownership and the no-`stop()` surface remain unchanged.
- `spec/io/HTTP.md`, the `Host.owningWithFactory` API, Actor transfer rules
  and the existing committed `Closable.close()` semantics are unchanged.

## [0.1.482] - 2026-10-30

### D222-C — HTTP Router and explicit-authority URL client (LIB026)
- `spec/io/HTTP.md` §17 (new): `std:http/Router` exporting only
  `Router.compile(routes)`.
  - Route table admission and snapshot. Literal and whole-segment capture
    paths, plus `"*"` for `OPTIONS` only.
  - Compile-time rejection of duplicate and crossing routes of one method.
  - Byte-exact request-target projection for origin, absolute and asterisk
    forms, without percent decoding.
  - Literal-over-capture specificity and explicit `HEAD` over the `GET`
    fallback. Automatic 404 and 405 with `Allow`.
  - The `{params, query}` match shape.
- `spec/io/HTTP.md` §18 (new): `std:http/UrlClient` exporting only
  `UrlClient.requestOne(authorities, url, request, limits)`.
  - URL admission through `std:uri`, and the `Host` and origin-form target
    construction.
  - Explicit `Resolver`, `Network` and trust use, with ordered single-attempt
    TCP candidates.
  - Owning TLS and HTTP composition, with the URL host as reference identity.
  - Custody and cleanup, and the buffered `{status, headers, body}` response.
- The introduction lists the two modules. §§1–16 are unchanged.

## [0.1.481] - 2026-10-30

### D225-A — Explicit HTTP Host Worker factory (I133)
- `spec/io/HTTP.md` §15.13 (new): `Host.owningWithFactory(listener,
  factoryModule, factoryBinding, initialization, options)`.
  - Structural arguments are validated as for `Host.owning`.
  - `initialization` crosses into each Worker under the ordinary Actor
    pass-by-value rules: one independent copy per Worker, with `ActorRef`
    identity and authority kept.
  - Every value that is non-transferable at an ordinary boundary is rejected.
    This includes a caller-supplied `TcpAcceptor`: the spawn-only delegation
    is reserved for host-derived acceptors. A rejection is a `HostError`
    `"startup"` with mandatory cleanup.
  - The factory is invoked at most once per Worker incarnation, inside the
    Worker. Its result must pass the callability check and is never adopted.
  - The readiness boundary is hosting readiness (§15.7), not Actor `READY`. A
    Worker may be Actor `READY`, and a transfer may be rejected after its
    bootstrap, before construction.
  - A shutdown during construction prevents acceptance, and `abort`
    cooperatively cancels a factory invocation.
  - Hosts neither own nor stop the service Actors they reference.
- §§1, 15.1, 15.4 and 15.11: cross-references only. `ACTORS.md` is unchanged.

## [0.1.480] - 2026-10-29

### D223-A1 — Explicit Resolver authority and hostname resolution (I132-A)
- `spec/io/NETWORK.md` §14 (new): optional module `std:network/Resolvers`
  exporting exactly the authority-free `Resolver` protocol prototype and
  `ResolutionError`. A concrete Resolver is an independently host-granted
  live capability, not derived from `Network`/`Process`, imports, socket
  permissions or a service locator. `lookupAddresses(name)` answers
  `Future<Array<IpAddress>>` and `close()` answers `Future<Resolver>`.
  Names are ASCII NR-LDH labels or strict IDNA2008 A-labels (the `TLS.md`
  §4 label rules), case-insensitive, optionally root-dotted, one label
  permitted, 63/253-octet bounds; U-labels, UTS #46 mapping, numeric
  address text and search-domain expansion are rejected/excluded. Results
  are fresh frozen Arrays of 1–64 structurally distinct canonical
  `IpAddress` values in advisory order; zero addresses fail `noAddress`,
  more than 64 fail atomically `limit`. `ResolutionError` kinds are exactly
  `noAddress`, `unavailable`, `denied`, `limit`; invalid arguments fail
  `InvalidIOArgument`, post-close use `IOLifecycleError`. Bounded host
  name-service work, Actor-domain publication, commitment at publication,
  pre-commit cancellation, close and isolation are specified. Isolation
  (§14.9) covers cache and result state managed by the Protos
  implementation; caching internal to the host-authorized name service is
  outside it, unexposed and authority-free (owner-approved).
  `connectTcp(IpEndpoint)` stays numeric; the original hostname remains
  TLS reference identity and HTTP `Host`. §§1, 5, 11, 13 updated: only the
  listed connect-by-name and advanced DNS facilities remain deferred.
- `spec/io/PROCESS_IO.md`: new Root resolver capability provisioning; the
  separately optional bootstrap-local `resolver` slot exists only with an
  explicit host grant; no existing authority implies it; the standard
  Polyglot embedding defines no Resolver grant.
- `spec/io/IO_CORE.md` §13: Resolver lookup commitment and close
  cross-references; no general rule changes.
- `spec/concurrency/FUTURES_AND_TASKS.md` §27: Resolver lookups are ordinary
  operation Futures, not Tasks.
- `spec/concurrency/ACTORS.md`: Resolver is non-transferable and never
  automatically delegated; resolved `IpAddress` values stay transferable.
- `spec/semantics/MODULES.md`: bootstrap-local grant placement is separate
  from importing `std:network/Resolvers`.
- `spec/semantics/ERRORS.md`: registers `ResolutionError` as a Standard
  Library Error prototype with its four kinds.

## [0.1.479] - 2026-10-29

### D220–S12 — Client TLS strict IDNA2008 A-labels (I130-C3)
- `spec/io/TLS.md` §4: replaces the temporary NR-LDH-only restriction. A
  DNS reference label is NR-LDH or a valid IDNA2008 A-label: canonical
  RFC 3492 Punycode decoding to Unicode scalars, a non-ASCII NFC U-label
  without a leading combining mark or RFC 5891 hyphen violation, RFC 5892
  derived property PVALID or a satisfied CONTEXTJ/CONTEXTO rule, and the
  RFC 5893 Bidi Rule in every label of a bidi domain name. Every other
  R-LDH label and all U-label input stay inadmissible, with no conversion
  or UTS #46 mapping. Presented DNS-IDs are eligible under the same rules;
  SNI carries the lowercase ASCII name. A presented `*` is RFC 9525 §6.3
  pattern syntax permitted only as the whole leftmost label; every other
  presented label and the whole reference stay fully validated.
- `spec/io/TLS.md` §13: removes the incomplete-conformance note.

## [0.1.478] - 2026-10-28

### D220–S12 — Client TLS clarifications (I130-B)
- `spec/io/TLS.md` §§3.2, 9: missing, unreadable, empty or unusable Java
  `cacerts` material fails with kind `trustUnavailable` before any TLS
  octet; usable material that does not verify the peer is `untrustedPeer`.
- `spec/io/TLS.md` §4: DNS reference identities are temporarily restricted
  to ASCII NR-LDH labels; R-LDH labels, including all `xn--` A-labels, are
  inadmissible, and presented DNS-IDs containing one are ineligible. No
  implicit Unicode conversion or fallback is permitted.
- `spec/io/TLS.md` §8: an owning handshake that fails with an Error keeps
  that Error when the required close also fails; a cancelled handshake
  whose close fails fails with the close Error. `ensure` is unchanged;
  secure-duplex close keeps the `IO_CORE.md` §9 precedence.
- `spec/io/TLS.md` §13: the IDNA2008 A-label exclusion is incomplete
  D220–S12 conformance, not deferred design.

## [0.1.477] - 2026-10-28

### D220–S12 — Client TLS (`std:tls/Client`)
- `spec/io/TLS.md` (new): normative owner of `std:tls/Client` exporting
  `Client`, `Trust` and `TlsError`. Defines admission
  (`InvalidIOArgument`), `Trust` sources (bounded DER anchor snapshots
  with synchronous ordinary-Error rejection, `javaCacerts` failing closed
  without fallback, `system` answering `trustUnavailable` without an
  adapter), RFC 9525 SAN-only identity and SNI, permitted versions,
  suites and ALPN, options, secure-duplex byte I/O, closure and custody,
  `TlsError` kinds, limits, implementation constraints, HTTP composition
  and deferred features.
- `spec/io/HTTP.md` §§14, 16.3: HTTPS hosting stays deferred; a
  `std:tls/Client` secure duplex may be passed unchanged to
  `std:http/Client`.
- `spec/io/NETWORK.md` §§1, 13: client TLS is owned by `TLS.md` and adds
  no Network operation.
- `spec/semantics/ERRORS.md`: registers `TlsError`.

## [0.1.476] - 2026-10-28

### D218-B — Single-exchange HTTP/1.1 Client
- `spec/io/HTTP.md`: the document now owns three independent Standard
  Library facilities (`std:http/Server` §§1–13, `std:http/Host` §15,
  `std:http/Client` §16); §1 and §14 distinguish the bounded
  explicit-duplex Client from still-deferred higher-level client
  facilities.
- `spec/io/HTTP.md` §16 (new): `std:http/Client` exporting `Client` and
  `ClientError`. `Client.exchangeOne(duplex, request, onResponse, limits)`
  and `.owning` perform exactly one HTTP/1.1 exchange over a caller-supplied
  duplex in one service Task and answer a fresh Future of the callback
  result. Defines admission (`InvalidIOArgument`), borrowed/owning custody,
  request snapshots and exact serialization (automatic `Content-Length` and
  `Connection: close`, explicit Host required, caller framing and hop-by-hop
  fields prohibited, outer OWS preserved), strict response-head parsing,
  informational responses, 101 and non-`HTTP/1.1` versions as
  `unsupportedFeature`, the strict single-coding `Transfer-Encoding` subset
  with RFC 9110 parameter BWS, status-specific framing fields (1xx/204/205
  forbidden framing; HEAD/304 representation lengths exempt from the body
  budget), fixed, chunked and close-delimited bodies, the incremental
  `ByteReadable` body and its retirement, cancellation, cleanup and failure
  precedence, the `ClientError` taxonomy, and the ten Client limits.
- `spec/io/NETWORK.md` §1 and the deferred-design list: the Client accepts
  an already-supplied duplex and adds no `Network` operation or implicit
  authority.
- `spec/semantics/ERRORS.md`: lists the `ClientError` Standard Library
  prototype (`std:http/Client`, `HTTP.md` §16).
- D215, D216 and D217 are not revised.

## [0.1.475] - 2026-10-28

### I126 — Editorial reconciliation of D216 references
- `spec/io/NETWORK.md` §1: names `std:http/Host` as the `HTTP.md` §15 owner
  of continuous hosting over a caller-supplied listener and delegated
  `TcpAcceptor`, instead of listing all non-`Server` HTTP facilities as
  deferred.
- `spec/semantics/ERRORS.md`: lists the `HostError` Standard Library
  prototype (`std:http/Host`, `HTTP.md` §15.10) beside `HttpError`.
- Editorial only: both entries restate `HTTP.md` §15; no semantics change.

## [0.1.474] - 2026-10-27

### D216 — Optional continuous HTTP/1.1 hosting
- `spec/io/HTTP.md` §15: defines the separate optional `std:http/Host`
  Standard Library module exporting `Host` and `HostError`. The public
  `Host.owning(listener, handlerModule, handlerBinding, options)` operation
  accepts an explicitly supplied owning `TcpListener` and produces an
  Actor-local host. `ready()`, `shutdown("drain")`,
  `shutdown("abort")` and
  `termination()` return local observer Futures resolving with the host or
  failing with a hosting-level Error; observer cancellation never undoes
  lifecycle work.
- `spec/io/HTTP.md` §15: specifies same-Process Worker Actors that accept
  directly through `TcpAcceptor` delegated only by `Actor.spawn` and
  independently invoke the unchanged `Server.serveOne.owning`. Defaults
  are `workers: 1`, `maxConnections: 64` and
  `maxPendingAccepts: workers`; fixed per-Worker quotas bound admissions
  without a central accept-serializing Actor. It defines listener and
  connection custody, readiness, draining, cooperative abort, race cleanup,
  client-failure isolation, fatal Worker/listener failure, termination
  outcomes, and the `kind` classification of `HostError` instances.
- HTTP keep-alive, HTTP/2–3, TLS, WebSockets, client support, routing,
  `TcpConnection` transfer, multinode distribution and non-portable
  timers remain excluded. Orchestration is Protos-first and introduces
  no new Java HTTP engine or primitive; D215 and D217 remain unchanged.
- `AGENTS.md`: updates the normative-owner map to include
  `std:http/Host`; this is ownership bookkeeping, not new semantics.

## [0.1.473] - 2026-10-26

### D217 — TcpAcceptor same-Process acceptance capability
- `spec/io/NETWORK.md`: adds `listener.acceptCapability() -> TcpAcceptor`, a
  synchronous, attenuated, acceptance-only capability derived from one logical
  listener without a new socket, port, or `Network.listenTcp`. `TcpAcceptor`
  follows the TCP family topology (frozen protocol prototype delegating from
  `Object`, sole selector `accept`, no public binding) and grants no listener
  close or `Network` authority; inherited `acceptor.close()` stays structural.
  `acceptor.accept() -> Future<TcpConnection>` competes in the listener's
  single logical acceptance domain with no fairness or ordering policy, and
  delivers each connection exactly once and only to the invoking Actor. After
  the listener close cutover it returns a fresh failed Future with
  `IOLifecycleError`. Close, cancellation, and recipient-termination reuse
  `IO_CORE.md` §§4 and 8 without duplicate delivery or resource abandonment.
  The sole new Actor delegation is through `Actor.spawn` initialization
  arguments to same-Process Actors: it provisions a fresh `OPEN`
  destination-local representation carrying only acceptance authority,
  without copying source slots or structural state. `send()`/`request()`,
  `Closure.parallel`, and cross-Process transfer remain excluded; `Network`,
  `TcpListener`, and `TcpConnection` remain non-transferable. Implementation
  freedom and pay-as-you-grow are extended to acceptor backends.
- `spec/concurrency/ACTORS.md`: `Actor.spawn` processes `TcpAcceptor`
  argument nodes under their delegation contract within atomic graph
  validation, with same-Process placement applied through existing admission
  after the creation cutover. The §16 classification adds `Network`,
  `TcpListener`, `TcpConnection` (non-transferable) and `TcpAcceptor`
  (delegable only for same-Process spawn initialization). §24L and the D047
  boundary gain references distinguishing this explicit capability from
  automatic proxying.
- `spec/io/PROCESS_IO.md`: §26 cites `TcpAcceptor` as explicit Actor-local
  provisioning. Each acceptor is bound to one specific listener, independent
  listeners' acceptance domains never merge, and no RootActor mediation,
  `Network` recovery, cross-Process provisioning, or general I/O
  resource-transfer facility is introduced.

## [0.1.472] - 2026-10-25

### D215 — HTTP/1.1 best-effort error-response precedence
- `spec/io/HTTP.md`: clarifies service error precedence when a best-effort
  HTTP error-response write fails. Write I/O errors prevail over initial
  request rejection and optional handler/`invalidResponse` 500 outcomes. Late
  request-body framer failures preserve their original `HttpError` even when
  the best-effort 400/413 write fails. General `ensure` cleanup precedence
  remains unchanged. Final-response retry prevention does not redefine
  physical output commitment under `BYTE_IO.md`.

## [0.1.471] - 2026-10-25

### D215 — Standard Library HTTP/1.1 single-request server
- `spec/io/HTTP.md` (new normative owner): the explicit module
  `std:http/Server` defines an HTTP/1.1 origin server that services exactly
  one request per call through `Server.serveOne` (borrowed) and
  `Server.serveOne.owning` (owning) over a caller-supplied Duplex. The module
  carries no implicit Network authority and provides no listener, TLS or
  timers. Request and Response are structural; the document owns request
  validation, message framing, limits and HTTP error responses, mandates
  `Connection: close` with exactly one final response, and streams bodies
  through ByteReadable/ByteWritable. Borrowed and owning variants define
  Duplex ownership; each admitted service runs as one cooperative Task, with
  defined cancellation, cleanup and Future outcomes. HTTP/2, keep-alive and
  other extensions are expressly excluded.
- `spec/concurrency/FUTURES_AND_TASKS.md`: introduces a root asynchronous scope
  per Actor incarnation for execution without a current Task; Task-backed work
  has exclusive structured ownership, and `Future.then()` continuations are
  owned by the correct scope. Abnormal owner termination cancels children and
  awaits their unwind and cleanup before terminalizing the owner's Future. The
  existing cancellation rules for non-Task producers and RootActor
  exclusivity are preserved.
- `spec/concurrency/ACTORS.md`: synchronous host entry creates no implicit
  semantic Task; asynchronous work started from RootActor belongs to the root
  scope of its incarnation; RootActor exclusivity is preserved across
  suspension.
- `spec/io/NETWORK.md`: references the HTTP server as an independent facility;
  no new Network operations or authority are added.
- `spec/semantics/ERRORS.md`: `HttpError` is a Standard Library prototype whose
  immediate parent is `Error`; Core and the Prelude are unchanged.
- `AGENTS.md` adds `spec/io/HTTP.md` to the normative owner map; this is
  ownership bookkeeping, not new language semantics.

## [0.1.470] - 2026-10-24

### D214 — Standard Library Vector and Matrix (architecture C1, semantics D214-S1)
- `spec/semantics/VALUES_AND_COLLECTIONS.md` (normative owner): new section
  "Standard Library Vector and Matrix (D214-S1)". The explicit module
  `std:math/LinearAlgebra` exports `Vector` and `Matrix` as ordinary
  constructors of ordinary identity-bearing objects with private numeric
  storage and frozen standard prototypes (C1); no syntax, Core family or
  Prelude binding is added. Elements admit only genuine Number values
  (SmallInteger, BigInteger, Fraction, Float, Complex; heterogeneous allowed),
  checked by constructors and `atPut` without conversion or guest callbacks.
  Vector is dense, fixed-length and unoriented; Matrix is dense, rectangular
  and fixed-shape; `Vector(3)` holds the single element `3`;
  `Matrix(rows, columns, ...values)` requires exactly `rows * columns`
  row-major values; `Matrix(0, n)` and `Matrix(n, 0)` stay distinct; no
  padding or shape inference. Indexed API: Vector `size`/`at`/`atPut`/`v[i]`,
  Matrix `rows`/`columns`/`at`/`atPut` (no `m[row, column]`); `atPut` answers
  the value and checks frozen state, bounds, then admission. Algebraic API:
  `add`, `scale`, `dot`, `matvec`, `matmul`, `transpose`, `copy` with strict
  dimensions, fresh open unaliased results, no broadcasting or dtype, and
  canonical Number arithmetic without redefined-method kernels. D214-F1 strict
  reductions: ascending-index sums seeded with the first product, empty
  contraction is exact Integer `0`, no reassociation or FMA, parallelism only
  across cells. `dot` is Hermitian (conjugates the first operand); `matvec`
  and `matmul` are bilinear, using the existing coupled Complex product.
  Representation R1 (private references) with R2 adaptive primitive storage
  only as an invisible future optimization. Identity equality/hash; close
  permits and freeze forbids element replacement; Actor/P transfer shares
  frozen prototypes and copies payload and slots preserving graph identity.
  The Core statement that no `Real`, `Vector` or `Matrix` prototype exists is
  retained and clarified.

## [0.1.469] - 2026-10-23

### D213 / LIB023-A — Standard Library Array copy/edit operations and default sort comparator
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: new section "Standard Library
  Array copy/edit operations (D213 / LIB023-A)". `std:collections/Array`
  publishes `append(array, value)`, `concat(left, right)`,
  `slice(array, start, end)`, `insertAt(array, index, value)`,
  `removeAt(array, index)` and `reverse(array)`. Each answers a fresh, open,
  independently stored standard Array with shallow, identity-preserving
  element copies and never mutates its sources. Array arguments must satisfy
  `Array.recognizes` (open, closed and frozen sources are readable); indexes
  must satisfy `Integer.recognizes` and the strict bounds
  `0 <= start <= end <= size`, `0 <= index <= size` (insertAt) and
  `0 <= index < size` (removeAt), with no numeric conversion, negative
  indexing or host-width limit. `sort(array, less)` now defaults `less` to
  `(left, right) => left < right` only when the argument is absent; explicit
  `null` is not defaulted, and stability and comparator errors are unchanged.
  Core Arrays keep fixed length and dense elements; no syntax, Core selector
  or public module is added.

## [0.1.468] - 2026-10-22

### D212 / I121-B — Contextual until suffix expression
- `spec/PROTOS_GRAMMAR.md`: new contextual production
  `contextual-until-expression` (`braced-closure-body, "until", "(",
  expression, ")"`), recognized only for a parentless primary `{ ... }`
  immediately followed, with no logical `NEWLINE`, by the bare identifier
  `until` and exactly one non-spread parenthesized argument. Mandatory
  desugaring is `(() => { body }).untilTrue(() => condition)` with two
  independent lexical Closures; the form takes precedence over object
  construction and over a lexical `until` binding, admits later postfix
  suffixes, and accepts no object-only composition items in its body.
  `until` stays non-reserved; the reserved-word note, the D210-Q2 section and
  the Closure-body `{` disjointness passages now name the new form. No
  `repeat`, prefix `until`, contextual `untilFalse`, `break` or `continue`
  syntax is introduced; D210-Q2 `while`, D211 `if`/`else` and object
  construction are unchanged.

## [0.1.467] - 2026-10-21

### D212 / I121-A — Standard Closure loop polarities
- `spec/semantics/EXECUTION_AND_CONTROL.md`: new standard Closure
  operations `condition.whileFalse(body)` (pre-test, exits on canonical
  `true`), `body.untilTrue(condition)` (post-test, exits on canonical
  `true`) and `body.untilFalse(condition)` (post-test, exits on canonical
  `false`). Receiver/argument validation, zero-argument callback
  activation, strict canonical Boolean tests (no `not()`, truthiness or
  Future awaiting), body-before-condition ordering for post-test loops, and
  the exact last-body result (canonical `null` only for a pre-test loop
  with zero body activations) are specified. The control-transfer,
  suspension and cancellation rules now cover all four standard loop
  selectors. No standard `while` or `until` selector exists.
- `spec/semantics/CALLABLES.md`: `whileFalse`, `untilTrue` and
  `untilFalse` join the ordinary local Closure-valued `Object` slots with
  the semantic Closure receiver domain and the ordinary extraction and
  shadowing rules; `until` stays a non-reserved ordinary name.
- `spec/PROTOS_LANGUAGE_SPEC.md`: §17 navigation note naming the four
  standard loop selectors and their owners.
- No grammar change; contextual `until` syntax is not part of this revision.

## [0.1.466] - 2026-10-21

### D211 / I119 — Contextual if/else expression
- `spec/PROTOS_GRAMMAR.md`: §36 replaces the D051 "no conditional syntax"
  boundary with `contextual-if-expression`
  (`"if", "(", expression, ")", trailing-closure, [ "else",
  braced-closure-body ]`), recognized only for a bare, ungrouped `if` with
  exactly one non-spread argument and an attached parameterless trailing
  Closure; the optional `else` suffix pairs only with no intervening
  logical `NEWLINE`. Mandatory desugaring is `condition.ifTrue(() => {...})`
  or `condition.ifTrueIfFalse(() => {...}, () => {...})`, with the
  condition evaluated eagerly as the receiver. `if`/`else` stay
  non-reserved; §19, the reserved-word note and the D210-Q2 section are
  cross-referenced.
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: §16 removes the D200
  `if(block)` / `else(block)` standard selectors and their receiver-
  preserving results; Core publishes no standard `Object.if`,
  `Object.else`, `elseIf` or `elif`. The remaining Boolean contracts are
  unchanged.
- `spec/PROTOS_LANGUAGE_SPEC.md`: §33 records the D211 contextual exception.
- Approved incompatibilities (D211): the exact bare `if(c) { body }` shape
  no longer calls a lexical `if` binding (D051), and standard
  receiver-preserving `.if()` / `.else()` no longer exist (D200).

## [0.1.465] - 2026-10-21

### D210-Q2 / I117-B — Contextual while expression
- `spec/PROTOS_GRAMMAR.md`: new `contextual-while-expression`
  (`"while", "(", expression, ")", trailing-closure`) recognized only for a
  bare, ungrouped `while` identifier with exactly one non-spread argument and
  an attached parameterless trailing Closure on the same logical line. It
  desugars to `(() => condition).whileTrue() { body }`; the `while` token is
  not a lexical lookup and takes precedence over a lexical `while` binding
  only for this exact shape. `while` stays a non-reserved identifier; no
  general identifier, message, argument, trailing-Closure or newline
  production changes.
- `spec/semantics/EXECUTION_AND_CONTROL.md`: the contextual form is exactly
  the ordinary `whileTrue` send; the `whileTrue` contract is unchanged.
- `spec/PROTOS_LANGUAGE_SPEC.md`: `while` is no longer listed as an open
  syntactic-sugar question; navigation points to the grammar contract.
- Programs that called a lexical `while` binding as
  `while(x) { body }` now get the loop; this incompatibility was approved
  in D210.

## [0.1.464] - 2026-10-21

### D210 / I117-A — Single standard whileTrue loop
- `spec/semantics/EXECUTION_AND_CONTROL.md`: `whileTrue` is the only
  standard pre-test loop selector. The D201 standard `while` selector and
  its final-`false` result are retired; the normal result is the exact last
  normal body result, or canonical `null` after zero iterations.
  Validation, activation, Boolean, Future, control-transfer, suspension and
  cancellation rules are unchanged.
- `spec/semantics/CALLABLES.md`: `Object` installs four standard
  Closure-specific selectors (`future`, `parallel`, `ensure`, `whileTrue`);
  `Object.hasSlot("while")` is false. `while` is not reserved and
  user-defined `while` slots follow the ordinary protocol.
- `spec/PROTOS_GRAMMAR.md`: the `whileTrue` syntax note no longer treats
  `condition.while(...)` as a standard call; `while` stays an ordinary
  identifier and member name. No grammar production changes.
- `spec/concurrency/FUTURES_AND_TASKS.md`: structured-ownership wording
  names only `whileTrue` callback activations; ownership rules unchanged.
- This is an intentional breaking change to the D201 contract.

## [0.1.463] - 2026-10-19

### D208-A — Runtime metadata without execution mode
- `spec/semantics/MODULES.md` §73: `std:runtime.info/0` still answers a
  fresh frozen ordinary Object delegating to `Object`, now with exactly four
  String slots: `implementation`, `implementationVersion`, `engineVersion`
  and `platform`. The `executionMode` slot is removed; no replacement
  property is defined and no execution, compilation, debugging or
  instrumentation mode is observable. This is an intentional breaking
  change to the D205 contract.
- §73A: `protos.Inspect` remains the only, independent authority of
  `std:inspect`; its wording no longer refers to the retired DEBUG mode.
  The four `std:inspect` operations and their authority, result and failure
  contracts are unchanged.
- All other D205 semantics are unchanged.

## [0.1.462] - 2026-10-18

### D205 / LIB022-B — Standard runtime inspection
- `spec/semantics/MODULES.md` §73A: new Standard Library module `std:inspect`
  with exactly four public operations, `representation/1`, `callableInfo/1`,
  `bytecode/1` and `truffleTree/1`. Each successful call answers a non-empty
  implementation-specific diagnostic String with no stable format.
- Authority is exclusively the Context option `protos.Inspect` (Boolean,
  default `false`, fixed per Context, independent of DEBUG). Importing the
  module without it signals a fresh ordinary Error, checked before any
  cached Actor-local instance; every operation re-checks the entered
  Context.
- Arity, type, authority, ownership, unavailable representation and failed
  materialization signal fresh ordinary Errors. `representation` is a
  shallow classification without contents; `bytecode` and `truffleTree`
  require a source-backed Closure and describe the entered Context's own
  physical projection, never the semantic definition or compiler IR.
- Plan preparation and rematerialization happen only on explicit request;
  no operation calls the inspected Closure or grants interop, Context,
  Actor, Process or Task authority. NORMAL/DEBUG profiles,
  cache-before-execute and Actor-local module instances are unchanged.

## [0.1.461] - 2026-10-18

### D205 / LIB022-A — Standard runtime metadata
- `spec/semantics/MODULES.md` §73: new Standard Library module `std:runtime`
  whose only public operation is `info/0`. Each successful call answers a
  fresh frozen ordinary Object delegating to `Object` with exactly five
  String slots: `implementation` (`"Protos"`), `implementationVersion` (the
  CLI `--version` identity), `engineVersion` (the entered Context's Engine),
  `platform` (`"JVM"` or `"NATIVE_IMAGE"`) and `executionMode` (the entered
  Context's `"NORMAL"` or `"DEBUG"` mode).
- Metadata is observed on demand from the currently entered Context, never
  during import or unrelated execution; any argument or unavailable metadata
  signals a fresh ordinary Error without fabricating values.
- Importing the module grants no host, foreign, debugging or inspection
  authority. Core module identity, Actor-local module instances and
  execution semantics are unchanged.

## [0.1.460] - 2026-10-16

### D203 — Flexible Closure arity and `:` parameter defaults
- `spec/semantics/CALLABLES.md`: the normative parameter-binding algorithm
  pairs each non-rest parameter with its supplied position. An absent
  argument evaluates the parameter's default, if any, exactly once in the
  real activation, otherwise binds canonical `null`; a supplied `null` never
  runs the default. Excess supplied arguments are evaluated and ignored when
  no rest parameter exists, and rest receives only supplied excess values.
  Ordinary Closure binding never signals an argument-count Error; standard
  behaviors whose owners require exact counts enforce them independently.
  Sequential slot establishment, default visibility and failure/control
  precedence are otherwise unchanged.
- `spec/PROTOS_GRAMMAR.md`: `default-parameter = identifier, ":", expression`;
  plain and defaulted parameters may appear in any order, rest stays final,
  and `=`/`:=` are not default declarators. Outside signatures `:` and `=`
  keep their slot-creation and assignment meanings.
- `spec/semantics/EXECUTION_AND_CONTROL.md` and
  `spec/concurrency/PARALLEL_EXECUTION.md`: remove references to Closure
  argument-count failures in loop callbacks and `Closure.parallel`.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): reconcile
  `bindParametersLeftToRight` and P submission with D203.

## [0.1.459] - 2026-10-13

### D201 — `whileTrue` returns its last body result; standard `while`
- `spec/semantics/EXECUTION_AND_CONTROL.md` §17: `condition.whileTrue(body)`
  now returns the exact normal result of its last normally completed body
  activation, or canonical `null` for zero iterations, without conversion,
  copying, awaiting or Future adoption. This supersedes only D044's
  constant-`null` result rule. A new distinct standard `condition.while(body)`
  runs the identical validation and pre-test loop and returns its final
  canonical `false` condition result. This supersedes only D180's prohibition
  of a standard `while` selector; the two selectors are not aliases.
- The terminal condition runs after the last body and may mutate the returned
  object. An abnormal terminal condition yields no normal result. A returned
  Future is adopted only by the existing rules of an enclosing asynchronous
  computation. Validation, strict Boolean conditions, activation order,
  control transfer, suspension, cancellation and ownership are unchanged.
  `whileFalse` remains undefined.
- `spec/semantics/CALLABLES.md`: `Object.while` joins the standard
  Closure-specific `Object` slots (now five) with the same receiver domain,
  lookup, shadowing and extraction rules.
- `spec/PROTOS_GRAMMAR.md` (Standard Closure `whileTrue` Syntax Note) and
  `spec/concurrency/FUTURES_AND_TASKS.md`: mention `while` as an ordinary
  message; no grammar or ownership change.

## [0.1.458] - 2026-10-13

### D200 — Receiver-preserving Boolean `if` / `else` messages
- `spec/semantics/VALUES_AND_COLLECTIONS.md` §16: add the standard
  one-argument messages `if(block)` and `else(block)`. `true.if` and
  `false.else` invoke the selected callback once with zero arguments; all four
  cases return the original canonical Boolean receiver and ignore the callback's
  normal result. No pairing exists between the messages, chains evaluate each
  send after the previous one completes, and no `elseIf` / `elif` is defined;
  multi-way selection composes with `or` / `||`. Existing `not`, `ifTrue`,
  `ifFalse`, `ifTrueIfFalse`, `and` and `or` are unchanged.
- `spec/PROTOS_GRAMMAR.md` §36: clarify that these are ordinary member names;
  no grammar change.

## [0.1.457] - 2026-10-12

### D198 — Public Complex construction, arithmetic, and `std:math/Math.sqrt`
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: Complex components may be any
  semantic Float, including NaN, infinities, and signed zeros. Replace the
  previous prohibitions with the public Complex contract. `Integer(...)` and
  `Float(...)` still reject Complex arguments. Complex is a scalar Number,
  not a collection, Vector, or Matrix; no `Real`, `Vector`, or `Matrix`
  prototype is introduced.
- Construction and components: `Complex(real, imaginary)` is an ordinary
  `call` on the exact `Complex` owner taking two semantic real values, with
  canonical exact-zero collapse and retained Float zeros. `Number` owns
  `real()` and `imaginary()`; a real value returns itself and exact `0`.
- Arithmetic: `+`, `-`, negation, Complex × real, and Complex ÷ real are
  separable per coordinate, with Float promotion only where a Float takes
  part (P2). Complex × Complex, Complex ÷ Complex, and real ÷ Complex are
  exact for exact operands. With any Float operand, all components are
  promoted first, and each finite coordinate is rounded once (R), with
  defined signs for exact zeros (F1).
- Exceptional results: an exhaustive, ordered Z/F/I/N rule set (G1) for
  Float-domain coupled multiplication and division, including conservative
  NaN handling (F2-A/F2-B), Float-zero divisors, and infinity directions, plus
  the real ÷ Complex convention. An all-exact division by exact zero signals
  `Error` (E2). A Float-bearing Complex ÷ exact `0` is evaluated in the Float
  domain by dividing each coordinate by `+0.0`.
- `std:math/Math` publishes the ordinary function `sqrt(value)` (F4). It
  returns the principal root, exact wherever rational (F3), with no premature
  Float conversion of exact components. It defines branch-cut zero signs and a
  NaN/Infinity table (N4). Every inexact Float coordinate, including for real
  inputs, is within 4 ULP of a correctly rounded oracle, with exact oracle
  zeros and no spurious NaN, Infinity, or flush-to-zero (G2-B).
- Equality, identity, hashing, ordering, and transfer rules (D197) are
  unchanged.

## [0.1.456] - 2026-10-12

### I091 / PLAT056-C — Structural close/freeze reject Number receivers
- `spec/semantics/OBJECT_MODEL.md`: distinguish semantic value immutability
  from ordinary open/closed/frozen structural state. Structural
  `Object.close()` and `Object.freeze()` signal an error, including on
  repeated attempts, for every Number family receiver (`SmallInteger`,
  `BigInteger`, `Float`, `Fraction`, `Complex`) independently of physical
  representation. Ordinary objects delegating to a Number keep the ordinary
  close/freeze contract. No PLAT056 architectural change.

## [0.1.455] - 2026-10-11

### I090-C1 / D197-C — Canonical Complex numeric family
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: introduce `Complex` as a
  canonical concrete Number family and Prelude binding. Its two components
  are genuine real semantic numbers (Integer, Fraction, or Float), preserved
  without binary64 coercion. An exact Integer-zero imaginary component yields
  the real value; an imaginary Float `+0.0` or `-0.0` is retained.
- Define exact trusted `Complex.recognizes`, component-wise family-sensitive
  `===`, exact mathematical Number `==` across Complex and real families,
  coherent normal/identity hashes, and Error on attempted numeric ordering.
  Actor and isolated-parallel transfer preserve numeric families, signed-zero
  distinctions, destination ownership, and repeated references.
- No public Complex construction, component selectors, literals, arithmetic,
  ordering, or principal-branch operations are specified. Complex values with
  NaN or infinite Float components remain undefined in this revision.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): standard recognition
  pseudocode now covers eight canonical owners, including Complex.

## [0.1.454] - 2026-10-11

### I090-B / D197-C — Fraction and exact rational arithmetic
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: add `Fraction` as a concrete
  numeric family and Prelude binding delegating immediately to `Number`. A
  Fraction is an immutable exact rational in unique canonical form `n/d`
  (Integer components, `d > 1`, `gcd(|n|, d) = 1`). Exact rational
  normalization turns zero and integral results into canonically normalized
  Integers and signals an Error for a zero divisor.
- `Integer / Integer` is now the canonical exact quotient (an Integer or a
  Fraction), never a Float. Exact-real `+`, `-`, `*`, `/` with a Fraction
  operand follow the exact rational rule. With a Float operand, the exact
  operand is first rounded to binary64 (a Fraction as its whole exact
  quotient, once, roundTiesToEven), then the binary64 operation applies in
  original operand order. `div`, `mod` and `%` stay Integer-only.
- `Float(fraction)` rounds the exact quotient once; `Integer(fraction)`
  signals an Error. No Fraction literal, factory or component selector is
  defined.
- `==` and ordering compare Integer, Fraction and finite Float values exactly
  (a finite Float by its exact binary64 rational); `===` includes the family,
  and equal canonical Fractions are identical. Normal hash stays coherent
  across families. `Fraction.recognizes` joins the exact standard-owner
  recognizers. Transfer rematerializes a Fraction with the destination's
  `Fraction` prototype. `Complex` remains deferred.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): recognition pseudocode
  now covers the seven owners.

## [0.1.453] - 2026-10-11

### I090-A / D197-C — Public SmallInteger and BigInteger families
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: `Integer` is now the common
  exact mathematical-integer domain, with concrete families `SmallInteger`
  (the signed-64 range `[-2^63, 2^63 - 1]`) and `BigInteger` (all other
  Integers). Both are standard prototypes and Prelude bindings delegating
  immediately to `Integer`. Canonical normalization selects the family from
  the exact value, so overflow promotes to `BigInteger`, a result returning
  into signed-64 is a `SmallInteger`, and nothing wraps, saturates or
  promotes to Float. `parent()` and `recognizes` observe the family, while
  physical representation stays unobservable.
- Add `SmallInteger.recognizes` and `BigInteger.recognizes` to the
  exact standard-owner recognizers. The concrete prototypes are not
  conversion factories. `===` and hash are unchanged because the family
  ranges are disjoint. `Fraction` and `Complex` are recorded as future
  D197-C families and are not defined by this revision.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): recognition
  pseudocode now covers the six owners.

## [0.1.452] - 2026-10-10

### I089-A / D196 B1 — Operand-first mixed Integer/Float arithmetic
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: standard `+`, `-`, `*`,
  and `/` now accept Integer/Float and Float/Integer pairs. Convert the
  Integer operand to IEEE 754 binary64 using the existing
  `Float(Integer)` roundTiesToEven rule before applying the selected
  binary64 operator in original operand order; result family is Float.
  Exact mixed arithmetic followed by one final rounding is not equivalent.
- Preserve exact Integer/Integer `+`, `-`, `*`, and the existing
  correctly rounded Float result of exact-rational Integer/Integer `/`;
  retain Integer-only `div`, `mod`, `%`, exact cross-family equality
  and ordering, identity, hashing, and ordinary overridable dispatch.

## [0.1.451] - 2026-10-08

### PLAT054-3E3-SPEC — Filesystem bootstrap failure policy (B011)
- `spec/io/PROCESS_IO.md` (Embedding filesystem base): ratified the
  owner-approved B011 Alternative A (bootstrap abort). When the host grants
  effective file access but no safely representable, provider-confined base
  can be established from the Context's working directory, initial Process
  bootstrap fails before any source expression of the initial module executes,
  and the failure is reported to the embedding host as a bootstrap
  provisioning failure. The granted-but-unprovisionable case is never silently
  converted into a successful bootstrap with the `filesystem` slot absent, and
  no new public Protos Error category is introduced. This replaces the open
  design decision recorded in 0.1.450.
- Preserved: absent `filesystem` slot without effective file-access
  authorization; provider confinement with no broader fallback; virtual and
  custom providers need no physical host directory; ordinary post-provisioning
  operation failures remain governed by `FILESYSTEM.md` and `IO_CORE.md`;
  existing bootstrap cleanup and lifecycle rules; PAY AS YOU GROW (no eager
  filesystem operation resources).
- Only `spec/io/PROCESS_IO.md` changes as a normative owner.

## [0.1.450] - 2026-10-08

### PLAT054-3E1 — Embedding host-entry suspension and authority publication
- `spec/concurrency/FUTURES_AND_TASKS.md` §29 (Suspendible host-initiated
  RootActor entries, HOST-FUT-1): a synchronous host-initiated RootActor entry,
  such as executing an extracted Closure, is a non-task-backed context
  permitted to suspend at explicit suspension points, including `value()` on a
  pending Future. It stays synchronous to the host, resumes without re-evaluation
  or duplicated effects, needs no task/scheduler/rich activation when it does
  not suspend, waits under Process and Context lifecycle, never resumes after
  termination, preserves RootActor exclusivity and §24C/§32 fatality, and
  mandates no mechanism.
- `spec/concurrency/FUTURES_AND_TASKS.md` (Synchronous foreign callbacks and
  the current Task): clarified that the no-suspension rule governs Protos
  execution nested in a synchronous foreign operation, including callbacks
  reached during a host entry, but not the outermost host entry itself. The rule
  is otherwise unchanged.
- `spec/io/PROCESS_IO.md` (Standard Polyglot embedding bootstrap and authority):
  HOST-FS-1: effective post-restriction Context file-access authorization
  determines `filesystem` eligibility; absent, never `null`; no amplification;
  the configured provider is binding and cannot be bypassed; Core resources
  confer no authority; the slot remains bootstrap-local. HOST-FS-2: the base is
  the Context's effective working directory within the provider's authorized
  namespace, denoted by `Path.relative()`, with no global CWD, no physical-root
  assumption, no broader fallback, and fail-closed provisioning. The consequence
  of a failed base (bootstrap abort versus absent slot) is explicitly left as an
  open design decision. HOST-NET-1: effective post-restriction socket
  authorization is the explicit grant for `network`, bounded by that authority,
  with only `connectTcp()`/`listenTcp()` acquisition and no new policy, option,
  or transfer surface. HOST-NET-2: Network is independent of the guest-thread
  permission; no hidden guest-executing threads; host-only machinery stays
  under Process/Context custody; unused Network creates no resources.
- Preserved: the PLAT054-2 embedding invariants (lazy single Process,
  Core-resource non-authority, Env-derived Process I/O, persistent Process
  without implicit REPL, read-only host bindings, unsafe concurrent entry
  rejection without universal serialization, Closure extraction identity, and
  PAY AS YOU GROW); §28 Process termination and cleanup custody; `FILESYSTEM.md`
  §20 confinement; `NETWORK.md`; Actor isolation; cancellation rules.

## [0.1.449] - 2026-10-08

### PLAT054-2 — Standard Polyglot embedding normative publication
- `spec/semantics/MODULES.md` (Host-initiated evaluations in an embedded
  RootActor): the first host evaluation initializes the RootActor's initial
  module; later evaluations in the live Process are additional direct entries,
  not Actors, implicit imports, or REPL steps. Source identity/name creates no
  `ModuleKey`; only the resolver and importable canonical identity enable the
  cache. A `READY` keyed entry is reused without re-execution and yields its
  stored terminal result; unkeyed entries each create a distinct standalone
  `moduleContext`. The host binding scope selects the last normally completed
  entry's `moduleContext`, exposes only its own local slots, is host-read-only,
  and exposes no live members after fatal termination. Host Closure reads
  follow `CALLABLES.md` fresh receiver-bound extraction; retained values never
  re-read the slot.
- `spec/io/PROCESS_IO.md` (Standard Polyglot embedding bootstrap and
  authority): one lazy Process per Context; Context construction and scope
  queries create no Process/RootActor/Core; bootstrap slots only on the initial
  module; stdio/args/environment from the embedding `TruffleLanguage.Env`;
  Core resources confer no filesystem authority; no default Network; unsafe
  concurrent entries are rejected without universal serialization; a fatal
  Error is not followed by Process recreation; Context close follows §28 with
  no guest callbacks after the terminal boundary.
- `spec/concurrency/ACTORS.md` §24C: a synchronous host-initiated RootActor
  entry is an Actor-local turn for unhandled Error fatality without requiring
  RootTask/ProtosTask allocation.
- Preserved: module cache-before-execute, `INITIALIZING`, cycles, partial
  objects, failed-initialization eviction, no rollback, standalone identity
  rules, §32 RootActor failure, Actor isolation, Process I/O snapshots and
  authority, `IO_CORE.md`/`NETWORK.md` ownership, and PAY AS YOU GROW (no
  per-call bootstrap, Task, scheduler, or universal rich activation).

## [0.1.448] - 2026-10-07

### I084 / D193 A_MINUS_MINIMAL_OPERATION_ONLY_ESCAPE_HATCH — `std:interop` public operations
- `spec/semantics/VALUES_AND_COLLECTIONS.md` (Foreign Values, Relation to
  explicit interoperability): `std:interop` publishes exactly `invoke(target,
  ...arguments)` (explicit foreign execution), `instantiate(target,
  ...arguments)` (explicit foreign construction, distinct from `invoke`),
  `readMember(target, name)` (explicit foreign member read bypassing ordinary
  slot/projection precedence for that operation only, reaching protected names
  such as `call`), and `writeMember(target, name, value)` (explicit foreign
  member mutation returning the exact original `value`). Outbound values use the
  existing lossless projection and the 0.1.446 callback contract; normal results
  use existing admission. Pre-entry failures are ordinary Protos Errors; entered
  failures are fresh `ForeignError`; no provider-specific Error categories.
  Possession-based: import creates no provider session/Context, discovery,
  dependency acquisition, or authority. Predicates, explicit member invocation
  (not universally equal to `invoke(readMember(...))`), indexed/hash access,
  iterators, conversion, metadata, discovery, acquisition, and retained
  callbacks are not defined. Section intro and "Callability and construction"
  references to the former future facility are updated accordingly.
- Ordinary member read/write/invocation, callability, `at`/`atPut`, projected
  `each`, foreign identity/equality/hash, `ForeignError`, callbacks, Actor/P
  transfer, and provider/session lifetime are unchanged.

## [0.1.447] - 2026-10-07

### I083 / D192 A_EXACT_RECEIVER — Projected foreign `each` normal result
- `spec/semantics/VALUES_AND_COLLECTIONS.md` (Foreign Values, Indexed access,
  foreign hash containers, and iteration): after normal exhaustion with every
  reached callback completing normally, projected `foreign.each(block)` returns
  the exact original Protos-facing receiver — the same raw foreign reference, or
  the same Actor-local foreign module facade — never the underlying foreign
  target; callback results do not select the result. Confers no Array/Map
  family membership or snapshot semantics.
- The 0.1.445 pull-iteration mechanism, admission, callback invocation, Error
  and control propagation, `ForeignError` rules, and the 0.1.446 callback
  contract are unchanged. No language-wide `each` result rule is introduced.

## [0.1.446] - 2026-10-07

### I081 / D189 A_DYNAMIC_SYNCHRONOUS_CALLBACK_BASELINE — Synchronous foreign callbacks
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: new Foreign Values subsection
  Synchronous foreign callbacks is the primary owner of the baseline
  foreign-to-Protos callback contract. The callback denotes the exact Protos
  value; a Closure callback is ordinary activation of that Closure (lexical
  environment, receiver, `methodHome`, return home, non-local return). Callback
  arguments use the existing foreign-value admission. Results are projected only
  losslessly (representable scalars, raw foreign references returning to their
  provider); no automatic export of identity-bearing Protos objects. A Protos
  Error or control outcome returned recognizably unchanged through the same
  foreign operation continues as that exact outcome; other entered-operation
  failures remain fresh `ForeignError`. Synchronous reentrancy is permitted. The
  callback is live only during the originating operation's dynamic extent; late,
  expired, or post-termination invocations are rejected before guest entry with
  no Task creation or resurrection. Retained/asynchronous callbacks are deferred.
- `spec/concurrency/ACTORS.md` §24J: callbacks run in the originating Actor
  within the same synchronous segment, with no turn, message, or interleaving;
  no concurrent Protos entry; foreign-created threads are rejected before guest
  entry; carrier identity is not Actor/Task authority.
- `spec/concurrency/FUTURES_AND_TASKS.md`: callbacks run in the current Task and
  structured scope and create no Task, Future, scope, or cancellation
  checkpoint; an actual Task suspension across the foreign extent is rejected
  before it commits with a fresh `Error`; cancellation is observed only at
  ordinary boundaries, with the cancellation-first rule unchanged.
- Foreign-value semantics of 0.1.445 are unchanged. Adds no syntax, no Error
  category, and no runtime interoperability API.

## [0.1.445] - 2026-10-07

### I080 / D188 C_HYBRID_PROTOS_SEMANTIC_PROJECTION — Foreign-value semantics
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: new section Foreign Values is the
  primary owner of foreign-value semantics. Ordinary Protos semantics come
  first; source-language or runtime-API semantics are never imported. Lossless,
  source-classified primitive admission (Boolean, true null, valid Unicode
  String, unbounded Integer, exact binary64 Float); everything else stays a raw
  foreign reference. Raw foreign references are identity-bearing under `===`
  (stable foreign identity when available, no global wrapper cache required)
  and use default Object `==` and identity `hash`; Map and IdentityMap rules
  are unchanged and foreign hash containers are not standard Maps. Member read
  is projection first, then faithful foreign fallback, then ordinary missing
  member; Protos institution names (`call`, `at`, `atPut`, `each`, `==`,
  `hash`) cannot be taken over by foreign members. Writes are not redirected to
  foreign members. Member invocation is read plus ordinary invocation.
  Callability is only through a projected `call` adapter Closure; raw foreign
  references get no default `Object.call` construction, and the generic layer
  does not guess between execution and instantiation or between array and hash
  `at`. Iteration is projected as a Protos-side pull `each` without foreign
  callbacks. Entered foreign operations fail with a fresh `ForeignError`
  carrying only safe payload slots. Import and a future `std:interop` share one
  admission/identity/conversion/failure substrate; no `std:interop` API is
  defined. No automatic Actor or P transfer of foreign values.
- `spec/semantics/MODULES.md`: source-backed module instances remain their
  `moduleContext`. A foreign module instance is an Actor-local Protos module
  facade over the provider-acquired target, under the unchanged `ModuleKey`,
  Actor-local cache, cache-before-initialization, cycle, eviction, and retry
  rules.
- `spec/semantics/ERRORS.md`: taxonomy adds `ForeignError` with parent `Error`.
- `spec/semantics/CALLABLES.md`: cross-reference excluding raw foreign
  references from inherited default construction.
- Adds no syntax and no runtime interoperability API.

## [0.1.444] - 2026-10-05

### I060 / D167 Candidate D — Standard Library placement of the buffered byte wrappers
- `spec/io/IO_CORE.md`: `BufferedReader` and `BufferedWriter` are no longer
  described as frozen-Prelude bindings. The exact frozen standard factories
  are published as `std:io/BufferedReader.BufferedReader` and
  `std:io/BufferedWriter.BufferedWriter`, reachable only through an explicit
  import. Every Actor-local instance of each module publishes the same factory
  identity. The borrowing/owning factory forms, fresh wrapper per construction,
  ownership rules and the complete buffering, D117 and PLAT031 contracts are
  unchanged.

## [0.1.443] - 2026-10-05

### I064 / D171 — Remove public `Filesystem.captureTree`
- `spec/io/FILESYSTEM.md` section 20.4: `Filesystem.captureTree` is no longer
  part of the standard Filesystem protocol. Core v0.1 defines no guest
  operation that captures, snapshots, clones or freezes an arbitrary subtree
  into a new Filesystem. `Filesystem.entries` and its invocation, authority,
  no-follow, failure and cancellation rules are retained. The former
  captured-tree contract is restated as requirements on host/runtime-provisioned
  captured Filesystems. These are ordinary immutable, read-only Filesystems
  consumed only through retained operations, with no capture selector. They
  expose no source Path, URL or backing, and physical backing is not identity.
  Verify-then-use uses the same captured capability without reopening the
  source. The Future, cancellation and result semantics specific to
  `captureTree` are removed. D046's public `captureTree` contract is
  superseded by D171.

## [0.1.442] - 2026-10-05

### I066 / D172 — Standard Library placement of the canonical IP families
- `spec/io/NETWORK.md`: `IpAddress` and `IpEndpoint` are no longer described
  as Prelude factories. New section 3.1 places the canonical families at
  `std:network/IpAddresses.IpAddress` and `std:network/IpEndpoints.IpEndpoint`.
  Core requires no Prelude binding for either name. There is one FROZEN
  canonical family of each kind per Process, present as an initial local slot
  of the corresponding Actor-local module instance before its body executes.
  Module instances stay Actor-local while sharing the family identity.
  Internal runtime access (transfer, Network/TCP) is not a binding or an
  implicit import, creates no module instance and confers no authority.
  Transfer preserves the canonical parent. D048 construction, recognition,
  equality and hashing semantics are unchanged.

## [0.1.441] - 2026-10-03

### I059 / D166 Candidate C — Narrow mandatory placement, admission, and capacity architecture
- `spec/concurrency/DISTRIBUTED_RUNTIME.md`: this revision narrows mandatory
  portable architecture; it removes no implemented public API and introduces
  no replacement API. No public placement, resource-request, capacity-demand,
  autoscaler, Infrastructure Controller, or availability-status API is added.
- Section 45 now specifies placement outcomes only: hard feasibility must be
  respected, hard constraints and soft preferences are distinct, and scoring or
  preferences never make an infeasible destination valid. The mandatory
  two-stage filter+score model, the canonical scoring-input catalogue, and the
  rule that normal Actors are not expected to declare CPU/memory requests are
  removed; candidate enumeration, pipeline stages, dynamic scoring, resource
  accounting, learning, and cost models are implementation freedom.
- Section 46 keeps outcome semantics only: the runtime may delay admission
  under pressure, the incarnation stays `INITIALIZING` with an unchanged
  `ActorRef`, `Actor.spawn(...)` does not synchronously fail, and no fixed
  portable threshold exists. The mandatory adaptive multidimensional
  architecture, the placement/capacity-demand/admission pressure taxonomy, and
  proactive capacity-demand observability are removed.
- Section 51 is renamed `Capacity and Infrastructure Boundary`. Capacity
  demand is no longer a mandatory semantic institution, and the Infrastructure
  Controller and the intent-to-demand pipeline are no longer mandatory. The
  section keeps that Core does not provision raw infrastructure, that shortage
  may be observable through implementation-specific feedback, that external
  infrastructure may add or remove raw capacity but is not Protos semantic
  authority, that new capacity becomes usable only through normal Protos
  bootstrap/discovery/membership/lifecycle rules, and that correctness must not
  depend on graceful draining.
- Sections 43, 50, and 61 drop the capacity-demand signal and Infrastructure
  Controller coupling while keeping Actor creation/admission semantics, Group
  backpressure without provisioning, and the Process-termination and
  no-resurrection invariants.
- Section 49 is reduced to generic availability-evidence semantics: claims
  require demonstrable evidence, unknown availability or failure independence
  is never reported as satisfied, and HA placement is not persistence,
  replication, consensus, transactional replication, mutable-state failover,
  or exactly-once processing. Group-based HA policy and desired cardinality
  (D164) are explicitly not decided. Section 48 failure-domain semantics and
  the D165 Process/Node/Cluster/Authority invariants are unchanged. Related
  future APIs remain listed as open design topics.

## [0.1.440] - 2026-10-03

### I058 / D160 — Move parallel Array algorithms from Core to the Standard Library
- `spec/concurrency/PARALLEL_EXECUTION.md`: section 71.6 now states that Core
  v0.1 standardizes no parallel collection algorithm. The standard Array
  prototype has no `parallelMap`, `parallelFilter`, `parallelFindIndex`,
  `parallelReduce`, or `parallelSort` selector and no compatibility alias.
  Parallel Array algorithms are Standard Library functions of
  `std:collections/Array`, composed only from `Closure.parallel(...)`, Future
  observation, `Future.all(...)`, and structured ownership/cancellation, with
  no privileged helper, batching authority, scheduler/worker/task object, or
  writable partition authority. Their operation-level contracts are owned by
  that module. The general library determinism and failure-selection rules are
  retained. Sections 71.6A, 71.6B, 71.6C, 71.6D, and 71.6F (the Core
  `parallelMap`, `parallelFilter`, `parallelFindIndex`, `parallelReduce`, and
  `parallelSort` contracts, including the canonical reduction and merge-sort
  trees and atomic child prevalidation) are removed. Section 71.6E keeps the
  `Array.parallelEach` exclusion, now covering both Core and the Standard
  Library.
- `spec/semantics/VALUES_AND_COLLECTIONS.md`: the "Standard Array Parallel
  Operations" section is replaced by a statement that Core Array defines no
  parallel algorithm selectors.
- `spec/semantics/ERRORS.md`: `InvalidPredicateResult`,
  `InvalidComparatorResult`, and `InvalidComparatorOrder` remain required Core
  Error prototypes; their triggers are now the Standard Library
  predicate/comparator contracts.
- `spec/PROTOS_LANGUAGE_SPEC.md`: the parallel Array navigation anchor points to
  the Standard Library placement.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): the runtime provides no
  parallel Array algorithm.
- `Closure.parallel`, P isolation, projection and transfer, Futures, and
  `Future.all` are unchanged.

## [0.1.439] - 2026-10-03

### I057 / D161 — Remove ByteRegion and writable parallel-range reservations
- `spec/concurrency/PARALLEL_EXECUTION.md`: the Core P entry surface (section
  71.1) is now only `Closure.parallel(arguments...)`. Section 71.5 states that
  Core v0.1 standardizes no writable partitioning facility: there is no
  `Bytes.parallelRange` and no `ByteRegion` value family, and ordinary `Bytes`
  carries no parallel reservation state. P work never makes a `Bytes`
  operation fail, block, or suspend. Byte-indexed state in P uses the ordinary
  section 71.3 snapshot and result-transfer rules, and physical sharing remains
  the invisible optimization of section 71.4. Section 71.5A now also excludes
  writable partitioning for `Bytes`, and no longer reserves `ByteRegion` as a
  Core facility. Sections 71.18-71.20 (byte-region submission, reservation and
  overlap, commit/publication and recursive subdivision) are removed, together
  with the ByteRegion entries in the scheduling-invariant and vectorization
  lists. P isolation and snapshot/value semantics, and the absence of shared
  mutable Protos memory, are unchanged.
- `spec/semantics/ERRORS.md`: removed `ParallelRegionOverlap`,
  `ParallelRegionInUse`, and `ParallelRegionOutsideP` from the required Core
  Error prototypes.
- `spec/io/BYTE_IO.md`: removed the P-local `ByteRegion` authority paragraph.
- `spec/concurrency/ACTORS.md`: the Buffer section no longer allows exclusive
  mutable partitioning; it refers to `PARALLEL_EXECUTION.md` sections 71.5 and
  71.5A.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): removed the standard
  byte-region submission and publication pseudocode.

## [0.1.438] - 2026-10-03

### I063 / D170 — Remove standard File append semantics
- `spec/io/FILESYSTEM.md` (section 18 File open semantics): standard
  `filesystem.open` has no `append` option, append mode, or write-placement
  dimension; the standard option slots are exactly `read`, `write`, `create`,
  `createNew`, and `truncate`, so a local `append` slot is an invalid unknown
  option. The append-specific combination rules, the append placement and
  logical-position rules, and the cross-File/cross-alias atomic
  append-placement invariant are removed. Section 18.3 now states that every
  writable standard File uses positioned writes, and that `seekToEnd()`
  followed by `write(bytes)` is an ordinary two-operation composition on one
  receiver. That composition is not atomic and gives no placement
  coordination or non-interleaving guarantee across File capabilities or
  aliases. Zero initial logical position, truncate-on-open, and the optional
  `ByteSeekable`, `ByteSized`, `Truncatable`, and `Syncable` File capabilities
  are unchanged.
- `spec/io/IO_CORE.md`: removed the append-write logical-position rule and the
  append dimension from the open-configuration capture summary.
- `spec/io/BYTE_IO.md`: removed append writes from the sequence-state ordering
  domain examples.

## [0.1.437] - 2026-10-03

### D180 — Rename the standard Closure loop selector to `whileTrue`
- `spec/semantics/EXECUTION_AND_CONTROL.md` (Standard Closure `whileTrue`
  operation; control transfer, suspension and cancellation): the standard
  Closure pre-test loop is `condition.whileTrue(body)`. It is the only standard
  pre-test loop selector. The standard `while(body)` selector is removed with
  no compatibility alias, and no standard inverse `whileFalse(body)` selector
  is added. All non-name D044 semantics are unchanged.
- `spec/semantics/CALLABLES.md`: the ordinary local Closure-valued slot of
  `Object` is `whileTrue` in place of `while`; ordinary lookup, shadowing,
  extraction, override and invocation-role rules are unchanged.
- `spec/PROTOS_GRAMMAR.md` (Standard Closure `whileTrue` Syntax Note): no
  `while` or `whileTrue` keyword, statement form or dedicated production is
  introduced; the loop uses ordinary message and trailing-Closure syntax.
- `spec/concurrency/FUTURES_AND_TASKS.md`: structured-ownership reference
  renamed to `whileTrue` condition/body activations; semantics unchanged.
- No truthiness, coercion, selector intrinsic or sealing is introduced. `while`
  (and `whileFalse`) remain ordinary non-reserved member names that programs
  may define themselves without acquiring the standard loop behavior.

### Compatibility and implementation state
- Portable code must use `whileTrue(body)`; `while(body)` no longer reaches a
  standard loop.
- Implementation is owned by I078.

## [0.1.436] - 2026-09-30

### D169 — Simplify Core Path to relative downward components
- `spec/io/FILESYSTEM.md` §§18–21: a Core `Path` is one immutable authority-free
  ordered sequence of normal component Strings. `Path.relative()` creates the
  empty Path (the interpreting Filesystem's configured base) and
  `path.child(name)` appends exactly one validated normal component. There is no
  rootedness dimension, no parent component, and no `Path.rooted()` or
  `path.parentComponent()`; `path.parent()` remains ordinary reflection.
- Structural, Filesystem-independent Path equality and hash now depend only on
  the ordered component String sequence. D169 supersedes D037 only for the
  removed rootedness and Parent-component dimensions; all other D037 semantics
  are retained.
- `spec/io/FILESYSTEM.md` §21: the Core file-URL to Path conversion contract
  (including the conceptual `filesystem.pathFromURL(url)`) is removed. Path and
  URL/URI data remain inert and grant no Filesystem or network authority.
  Future file-URI behavior is deferred.
- `spec/io/IO_CORE.md`: Path equality summary and scope list reconciled.

### Compatibility and implementation state
- Portable code must not use `Path.rooted()` or `path.parentComponent()`.
- Implementation is owned by I062.

## [0.1.435] - 2026-09-30

### D168 — Replace ProcessArguments with frozen Array bootstrap snapshots
- `spec/io/PROCESS_IO.md` §23: `process.args()` returns an ordinary Core
  `Array` of the application-argument Strings, frozen before exposure. The
  Process-specific immutable sequence protocol (`size`, `at`, `each` with its own
  receiver-return rules) is removed; Array semantics apply unchanged.
- `spec/io/PROCESS_IO.md` §22: the canonical bootstrap-snapshot identity rule is
  replaced. Stable content (count, order, values, and for Environment the native
  name semantics and representability) remains the portable contract; the
  identity of containers returned by separate `process.args()` or
  `process.environment()` acquisitions has no portable relation in either
  direction (`===`, `!==`, `identityHashOf`, default equality/hash, `IdentityMap`).
- `spec/io/PROCESS_IO.md` §24: the `Environment` family, native-name identity,
  representability, `contains`/`get`/`each`, and stability rules are retained;
  only the canonical accessor-result identity reference is removed.
- Supersedes the parts of D018 that required canonical Process-argument snapshot
  object identity, a special ProcessArguments representation, and canonical
  repeated Environment accessor-result identity. Retains all other D018 Process
  I/O authority and lifecycle rules.

### Compatibility and implementation state
- Portable code must not rely on `process.args() === process.args()` or
  `process.environment() === process.environment()` being true or false.
- Implementation is owned by I061.

## [0.1.434] - 2026-09-25

### D179 — Restore Candidate C0 execution-context structural removal
- Supersedes the active normative C3 monotonic-membership rule introduced by
  specification revision 0.1.433 while preserving that earlier entry as
  historical record.
- `spec/semantics/EXECUTION_AND_CONTROL.md` §4 now applies the ordinary
  structural `Object` contract to genuine execution contexts: while OPEN, a
  PRESENT local slot may be removed and becomes ABSENT; CLOSED/FROZEN
  structural restrictions remain unchanged.
- A successful removal returns the exact removed value. Subsequent bare lookup
  observes the resulting semantic absence, so an outer lexical binding may
  become visible and, after lexical exhaustion, ordinary receiver fallback may
  become visible.
- Closure capture and escaped contexts remain by reference, so removal through
  any reference to the same execution context is observed by later reads. A
  later legal creation of the same name while OPEN may make the binding PRESENT
  again.
- `PRESENT(null)` remains distinct from ABSENT, ordinary non-execution-context
  `Object.removeSlot(name)` behavior is unchanged, and bare assignment still
  fixes its destination before evaluating the right-hand side.
- `spec/semantics/OBJECT_MODEL.md` §22 removes the former C3 specialization
  cross-reference and instead points to the lexical consequences owned by
  `EXECUTION_AND_CONTROL.md`.

## [0.1.433] - 2026-09-24

### D179 — Execution Context Object-Model Capability Boundary (Candidate C3: monotonic context membership)
- Implements ratified D179 Candidate C3. `spec/semantics/EXECUTION_AND_CONTROL.md`
  §4 adds "Monotonic Local-Slot Membership": once a local slot of a genuine
  execution context (the object bound to a Closure invocation's fresh
  activation, or to a module's `moduleContext`) becomes present, it can never
  become absent again. `removeSlot(name)` on such an execution context is
  rejected whenever `name` currently identifies a local slot, regardless of
  open/closed/frozen state, and signals the same ordinary `Error` that
  `OBJECT_MODEL.md` §22 already defines for a rejected structural mutation. No
  new Error family or public selector is introduced. Absent-to-present
  creation while open, present-to-present value mutation while writable, late
  creation and its effect on subsequent lexical lookup, closure
  capture-by-reference, context escape, `close()`, `freeze()`, and the
  existing present-`null`-distinct-from-absent invariant are unchanged.
- `spec/semantics/OBJECT_MODEL.md` §22 cross-references this specialization
  from the general `removeSlot(name)` contract it owns; the general contract
  for ordinary objects, including the object under construction that
  temporarily serves as an object-literal body's slot-creation context, is
  unchanged.
- Candidate C0 (retaining unrestricted execution-context slot removal) is
  deferred, not rejected, pending concrete evidence from the Bytecode DSL
  platform work.

## [0.1.432] - 2026-09-21

### D159 — Remove `Future.detach()`; strict structured child lifetime
- Implements ratified D159 Candidate B. Core exposes no public
  `Future.detach()` operation, and no Core operation removes, transfers, or
  re-parents the structured-ownership edge of a task-backed child Future after
  creation. Task-backed child work remains owned by the creating asynchronous
  task scope for the child's complete lifetime.
- `spec/concurrency/FUTURES_AND_TASKS.md` §24, §24E, §24G, §26, §28, §30, §31
  and the `Future then() continuations` contract are reconciled: detachment
  clauses are removed and the complete-lifetime ownership invariant is stated
  directly, including the Actor-termination and non-task-backed consequences.
- `spec/semantics/EXECUTION_AND_CONTROL.md`: the `ensure` structured-scope rule
  no longer contrasts detached work, and the D121 termination-cleanup authority
  rule no longer names a detached-computation category.
- `spec/concurrency/ACTORS.md`: Actor graceful-stop cancellation no longer
  names detached tasks, and the D121 cleanup-authorization rule drops the
  detached-job category.
- `spec/concurrency/PARALLEL_EXECUTION.md`: P-local cooperative tasks lose the
  detachment escape clause; the ownership edge cannot be removed.
- `spec/io/IO_CORE.md`: the D121 authority-transfer rule drops the detached-job
  category; adapter lifecycle rules are unchanged.
- `spec/runtime/ABSTRACT_RUNTIME.md` (informative): the Task model drops the
  `detached` participation flag and remaining detachment cross-references are
  removed.

## [0.1.431] - 2026-09-20

### D177 — Non-local return target reachability across a Task/Future boundary
- Generalizes `spec/semantics/CALLABLES.md` §14 ("Return from Escaped
  Closures"): a captured return-home activation is reachable only from the
  Task that owns it. A `^` whose captured return home belongs to a different
  Task than the one currently executing the `^` is unreachable exactly as an
  already-completed home is, regardless of whether the owning Task itself has
  completed, and signals `InvalidReturn`.
- Does not reopen the already-ratified D162 fixed fatal-failure authority
  (non-root fatal failure terminates that Actor incarnation; RootActor fatal
  failure terminates the Process); this revision only settles what an
  escaping `^` itself signals before that already-fixed consequence applies.
- Normative owner changed by this revision: `spec/semantics/CALLABLES.md`.

## [0.1.430] - 2026-09-19

### D156 / I052 — Remove Core fixed-width integer families
- Removes `UInt8`, `Int8`, `UInt16`, `Int16`, `UInt32`, `Int32`, `UInt64`, and
  `Int64` as Core numeric semantic families, prototype objects, and prelude
  bindings.
- Defines the Core numeric hierarchy as exactly the common `Number` prototype,
  the single unbounded exact mathematical `Integer` family, and the IEEE
  binary64 `Float` family.
- Removes the former fixed-width conversion factories, checked same-family
  arithmetic/division/quotient/remainder rules, cross-family identity examples,
  and width/signedness participation in standard numeric equality, ordering, and
  hashing.
- Keeps width/range-specific host or binary representations outside Core
  semantics. Implementations may preserve such machinery internally or at an
  interop/FFI boundary, but this revision selects no guest-visible fixed-width
  value model or public FFI surface.
- Requires standard Integer-domain APIs, indexed access, Bytes, Map hashes, and
  IP-address/endpoint validation to consume the single semantic `Integer`
  family rather than a wider family set.
- Normative owners changed by this revision:
  `spec/semantics/VALUES_AND_COLLECTIONS.md`, `spec/io/BYTE_IO.md`, and
  `spec/io/NETWORK.md`.
- Informative/runtime alignment is reconciled in
  `spec/runtime/ABSTRACT_RUNTIME.md`.

### Compatibility and implementation state
- Programs that reference the removed fixed-width Core names now encounter the
  ordinary missing-binding behavior unless a program or library defines those
  names itself.
- The former Test Tool `fixed-integer` expectation kind is retired because its
  value family no longer exists in Core.
- Executable implementation is delivered by I052 in the same repository change.
- Reusable exact host-width projection remains internal implementation machinery
  and does not constitute a public FFI contract.
- Maven implementation version becomes `0.3.56-SNAPSHOT`.

## [0.1.429] - 2026-09-19

### D157 / I053 — Scalar Core String indexing with preserved grapheme capability
- Defines every semantic `String` value as an exact ordered sequence of Unicode
  scalar values.
- Defines standard `String.size` as the exact semantic Integer count of Unicode
  scalars and standard `String.at(index)` / bracket read as returning the
  one-scalar String at the zero-based semantic-Integer index.
- Supplementary-plane scalars therefore occupy one Core String position even
  when represented by a UTF-16 surrogate pair; negative and out-of-range indexes
  continue to signal `Error`.
- Removes Unicode extended-grapheme segmentation from Core `String.size` /
  `String.at` semantics while preserving exact scalar identity, immutability,
  no implicit normalization, strict String-family receiver rules, `String +`,
  `String.concat`, explicit Encoding boundaries, and `String != Bytes`.
- Preserves the existing Unicode-17 default extended-grapheme segmentation
  capability for separate Standard Library use; the final public grapheme
  module/prototype/view topology and selector spelling remain deferred.
- Normative owners changed by this revision:
  `spec/semantics/VALUES_AND_COLLECTIONS.md` and `spec/PROTOS_GRAMMAR.md`.
- Informative/public alignment documents reconciled by the implementation:
  `spec/runtime/ABSTRACT_RUNTIME.md` and `README.md`.

### Compatibility and implementation state
- This is an observable Core String indexing/counting semantic change for
  multi-scalar grapheme clusters; ASCII behavior and single-scalar supplementary
  characters retain their prior visible results.
- Executable implementation is delivered by I053 in the same repository change.
- `ProtosStringValue` enforces the semantic Unicode-scalar-sequence invariant by
  rejecting host strings with unpaired UTF-16 surrogates.
- Maven implementation version becomes `0.3.54-SNAPSHOT`.

## [0.1.428] - 2026-09-19

### D154 / I051 — Remove public semantic identity-hash selector
- Removes the standard ordinary `Object.identityHash()` selector under ratified
  D154 Candidate A.
- Keeps primitive `identityHashOf(value)` as the non-overridable semantic
  identity-hash authority used by identity-sensitive Core/runtime machinery.
- Preserves primitive `===` / `!==`, `IdentityMap` identity lookup semantics,
  default `Object.hash()` behavior, execution-scoped identity-hash stability and
  collision rules, and ActorRef/GroupRef semantic identity.
- A program-defined ordinary slot named `identityHash` remains ordinary message
  behavior only and has no semantic identity-hash authority.
- `IdentityMap` continues to use primitive `identityHashOf(key)` together with
  primitive `===` and does not dispatch a user-defined `identityHash` message.
- Core v0.1 exposes no replacement guest-visible numeric identity-hash accessor.
- Normative owner changed by this revision:
  `spec/semantics/VALUES_AND_COLLECTIONS.md`.
- Informative/runtime-alignment documents reconciled by the implementation:
  `spec/runtime/ABSTRACT_RUNTIME.md`,
  `spec/concurrency/DISTRIBUTED_RUNTIME.md`, and `README.md`.

### Compatibility and implementation state
- This revision removes one previously standard guest-visible Object selector.
- Executable implementation is delivered by I051 in the same repository change.
- Maven implementation version becomes `0.3.52-SNAPSHOT`.

## [0.1.427] - 2026-09-18

### D144 / I048-A — Null-aware standard Object control
- Adds ordinary standard `Object.ifNull(block)` and
  `Object.ifNotNull(block)` behavior under ratified D144 Candidate B-prime.
- Branch selection tests only exact canonical `null` identity of the original
  receiver; there is no truthiness, and delegation to canonical `null` does not
  confer null identity.
- `null.ifNull(block)` invokes the reached callback exactly once with zero
  supplied arguments and returns its exact normal result; non-null receivers do
  not callability-validate or invoke the callback and return the exact receiver.
- `null.ifNotNull(block)` does not callability-validate or invoke the callback
  and returns canonical `null`; non-null receivers invoke the reached callback
  exactly once with the exact receiver as its sole supplied argument and return
  its exact normal result.
- Preserves ordinary eager receiver/argument evaluation, path-sensitive
  callability validation, polymorphic callback invocation, Error and non-local
  control propagation, and unchanged Future results with no implicit await,
  adoption, wrapping, conversion, or hidden suspension.
- Preserves ordinary failed-lookup errors and D142 Map
  absent-versus-present-with-null semantics.
- Adds no optional-navigation or null-coalescing syntax, `Optional`/`Maybe`,
  `undefined`, truthiness, failed-lookup-to-null conversion, or combined
  null-aware operation.
- Normative owner changed by this revision:
  `spec/semantics/VALUES_AND_COLLECTIONS.md`.

### Compatibility and implementation state
- This is a specification-only publication of already-ratified D144 semantics.
- Executable implementation remains I048 follow-up work and must occur only
  after this revision is published to `main`.
- The Maven implementation version is unchanged by this revision.


## [0.1.426] - 2026-09-18

### D147 / I045-A — Exact standard-owner `recognizes(value)` predicates
- Adds the ordinary selector `recognizes(value)` as standard local behavior on
  exactly the canonical standard owners `String`, `Integer`, `Float`, and
  `Array`.
- `String.recognizes` recognizes exactly semantic String values.
- `Integer.recognizes` recognizes exactly ordinary unbounded Integer values;
  all fixed-width Integer-family values are rejected and internal
  SmallInteger/BigInteger representation is irrelevant.
- `Float.recognizes` recognizes exactly semantic Float values and performs no
  numeric promotion or conversion.
- `Array.recognizes` recognizes ownership of standard Array indexed state;
  immediate delegation-parent identity is irrelevant, descendant-factory
  Arrays remain recognized, and ordinary delegation to `Array` is insufficient.
- Each recognizer requires its exact canonical standard owner as receiver,
  accepts exactly one arbitrary candidate value, returns canonical `true` or
  `false`, and treats candidate mismatch as `false`.
- Recognition performs no candidate message lookup/dispatch, `parent()` lookup,
  equality/hash dispatch, callback, conversion, coercion, or delegation-based
  membership inference.
- Standard owner objects themselves are not thereby members of the domains they
  recognize; in particular `String.recognizes(String)`,
  `Integer.recognizes(Integer)`, `Float.recognizes(Float)`, and
  `Array.recognizes(Array)` are all `false`.
- Adds no recognizer to `Number`, fixed-width Integer owners, `Map`,
  `IdentityMap`, `Bytes`, or any other owner by symmetry, and adds no generic
  family/type descriptor or user-extensible recognition mechanism.
- Normative owners changed by this revision:
  `spec/semantics/OBJECT_MODEL.md` and
  `spec/semantics/VALUES_AND_COLLECTIONS.md`.
- Informative runtime pseudocode is reconciled in
  `spec/runtime/ABSTRACT_RUNTIME.md`.

### Compatibility and implementation state
- This revision exposes already-approved exact Core semantic/state domains
  without changing ordinary protocol-oriented polymorphism or making delegation
  equivalent to semantic-family membership.
- This is a specification-only publication. Executable implementation and
  production probe migration remain I045-B follow-up work and must occur only
  after this revision is published to `main`.
- The Maven implementation version is unchanged by this revision.


## [0.1.425] - 2026-09-18

### D149 / I044 — Remove custom symbolic binary operators
- Removes arbitrary custom symbolic binary operators from valid Protos source.
- Removes the custom symbolic token/category, custom-binary grammar alternative,
  custom precedence domain, and custom/standard mixing rule while preserving the
  fixed standard symbolic surface and its existing precedence/associativity.
- Defines unsupported maximal symbolic spellings as lexical errors. Former
  custom spellings such as `@`, `|>`, `!!`, `^^`, `--`, `-!`, and `!-` are not
  split into shorter standard tokens; `!!x`, `^^x`, `--x`, `-!x`, and `!-x`
  therefore do not become stacked-prefix syntax.
- Preserves D148-derived `!=`, ordinary named messages/calls including
  one-argument sends, and `Object.alias`.
- Introduces no direct symbolic declaration syntax, named-infix mechanism,
  fixity/precedence declarations, precedence groups, or spare custom-operator
  reservation.
- Normative/public owners reconciled by this revision:
  `spec/PROTOS_GRAMMAR.md`, `spec/PROTOS_LANGUAGE_SPEC.md`,
  `spec/semantics/CALLABLES.md`, `spec/runtime/ABSTRACT_RUNTIME.md`, and
  `README.md`.

### Compatibility and implementation state
- Source that relied on arbitrary custom symbolic binary operators is no longer
  valid and must use ordinary named messages/calls or another independently
  specified current language construct.
- The fixed standard operator surface, standard precedence ladder, and D148
  inequality semantics are unchanged.
- Executable implementation is aligned in I044. Maven implementation version is
  `0.3.42-SNAPSHOT`.


## [0.1.424] - 2026-09-18

### D141 — Strict variadic standard String `concat`
- Adds ordinary standard receiver-oriented `String.concat` for zero or more
  already-evaluated positional String values, including values contributed by
  ordinary call spread. The original receiver and every supplied value must be
  semantic Strings; delegation alone does not confer eligibility.
- Preserves composition/conversion separation: `concat` performs no implicit
  textual conversion, normalization, encoding/decoding, locale operation,
  equality/hash dispatch, callback, mutation, or hidden suspension.
- Defines the successful result as the exact receiver Unicode-scalar sequence
  followed by every supplied String scalar sequence in positional order. The
  zero-argument form therefore preserves the receiver's String semantic value.
- Preserves ordinary call evaluation: receiver/target plus all explicit
  arguments/spreads are evaluated under the existing left-to-right call rules
  before standard `concat` validates the resulting supplied vector.
- Keeps standard binary String `+` unchanged. `concat` is not repeated `+`
  dispatch; the two selectors remain independent ordinary behaviors even though
  `a.concat(b)` and standard `a + b` produce the same String semantic value for
  valid standard String inputs.
- Leaves physical construction strategy implementation-private and adds no
  interpolation, syntactic sugar, implicit conversion protocol, collection join,
  public StringBuilder, stream, rope, or iodata-like public abstraction.
- Normative owner changed by this revision:
  `spec/semantics/VALUES_AND_COLLECTIONS.md`.
- Informative runtime pseudocode updated in:
  `spec/runtime/ABSTRACT_RUNTIME.md`.

### Compatibility and implementation state
- Existing String literals, strict binary `+`, identity/equality/hash/indexing,
  encoding semantics, and all source grammar remain unchanged.
- This is a specification-only publication. Executable implementation of the new
  `concat` selector is separate follow-up work; the Maven implementation version
  is unchanged.
- D141 intentionally defers syntactic sugar and textual conversion to separate
  later decisions.

## [0.1.423] - 2026-09-18

### D146 / I046-A — Standard prelude `fail()` semantics
- Adds `fail` as one ordinary zero-argument standard-prelude callable.
- Each reached valid `fail()` invocation creates one fresh generic standard
  Error occurrence whose immediate parent is the canonical standard `Error`
  prototype, then signals that exact object through the existing non-resumable
  Error semantics.
- The callable keeps canonical Error provenance under caller-local `Error`
  shadowing and after extraction/storage; separate reached invocations preserve
  distinct observable identity.
- Supplied arguments follow the ordinary standard-callable arity-failure path
  without first executing the generic failure occurrence.
- Adds no syntax, keyword, reserved identifier, intrinsic, payload/cause/rethrow
  shorthand, Error-taxonomy category, assertion meaning, or guest-visible
  stack/source payload.
- Preserves exact `Error.signal()` / `error.signal()` receiver identity,
  handler matching, unwind/`ensure`, Future failure identity, Actor/P boundary
  rules, and the existing shallow non-resumable Error model.
- Normative owners changed by this revision:
  `spec/semantics/ERRORS.md`, `spec/semantics/MODULES.md`, and
  `spec/PROTOS_GRAMMAR.md`.

### Compatibility and implementation state
- A previously absent bare `fail` lookup is now specified to resolve to the
  standard prelude callable when no nearer lexical binding shadows it.
- Existing explicit local `fail` bindings remain valid and shadow the standard
  prelude binding normally.
- This is a specification-only publication. Executable implementation and any
  bounded equivalent-source migration remain I046-B follow-up work.
- The Maven implementation version is unchanged by this revision.

## [0.1.422] - 2026-09-18

### D143 — Fixed-prefix standard-Array multiple slot creation
- Adds the dedicated slot-creation target `(a, b): source` for two or more bare
  identifiers while keeping `(a, b)` invalid as a general expression, tuple,
  comma-expression, or reusable pattern.
- Evaluates the right-hand side exactly once, requires receiver-owned standard
  Array indexed state and `length >= targetCount`, then shallowly observes the
  first `targetCount` element references in ascending index order before any
  target slot is created. Extra elements are ignored and no remainder is built.
- Creates target slots left-to-right with the existing ordinary bare `:` rules in
  the current slot-creation context. There is no duplicate-name preflight,
  transaction, or rollback; later creation failure leaves earlier successful
  creations in place.
- A successful expression returns the exact original right-hand-side object.
- Adds no multiple assignment, rest/nested/Map/object destructuring, wildcard,
  matcher-binding surface, or arbitrary-object positional-deconstruction
  protocol. D080-A and D131-C remain preserved.
- Normative owners changed by this revision:
  `spec/PROTOS_GRAMMAR.md` and
  `spec/semantics/EXECUTION_AND_CONTROL.md`.

### Compatibility and implementation state
- A previously invalid source form, `(a, b): source`, becomes valid with the
  exact D143 semantics above.
- Parser/runtime implementation is intentionally unchanged by this
  specification-only publication and remains follow-up work.
- Implementation version is unchanged.

## [0.1.421] - 2026-09-18

### D142 — Standard Map expected-absence fallback
- Adds the standard non-mutating `Map.atIfAbsent(key, fallback)` and
  `IdentityMap.atIfAbsent(key, fallback)` protocols selected by ratified D142
  Candidate C.
- Requires exactly one logical key search under the receiver's existing key law:
  normal `Map` retains deterministic query `hash` plus directed
  `queryKey == storedKey`, while `IdentityMap` retains semantic identity-hash
  plus `===` matching.
- Preserves `ABSENT != PRESENT_WITH_NULL`: a present association returns its
  exact stored value, including `null` or `false`, without validating or invoking
  the fallback.
- On absence, requires path-sensitive fallback callability and exactly one
  ordinary zero-argument invocation whose exact normal result is returned.
  Search/fallback effects, suspension, errors, and non-local control transfer
  retain their existing semantics with no rollback.
- Defines `atIfAbsent` itself as non-mutating. Fallback execution begins only
  after the missing-key search completes, may perform ordinary mutations when
  existing rules permit them, and never causes the outer operation to re-search
  or reinterpret the established miss.
- Adds no eager `atOr`, mutating `atIfAbsentPut`, implicit key/receiver callback
  arguments, ambient Map default state, presence-result carrier, Optional/Maybe,
  hidden sentinel, truthiness, syntax, transaction, or atomic compute/install
  guarantee.

### Compatibility and implementation state
- Existing `at(key)`, indexed access, `containsKey`, `atPut`, `remove`, Map
  insertion order, normal Map hashing/equality, IdentityMap identity matching,
  receiver-domain, reentrancy, and open/closed/frozen semantics remain unchanged.
- Normative changes are confined to `semantics/VALUES_AND_COLLECTIONS.md` plus
  this global specification changelog entry.
- This is a specification-only revision. Executable implementation of the new
  selectors remains separate work, and the Maven implementation version is
  unchanged by this revision.


## [0.1.420] - 2026-09-18

### D145 / I042 — Remove Closure `args` intrinsic
- Removes the ambient Closure-invocation `args` intrinsic selected by D145
  Candidate A. The spelling `args` is now an ordinary identifier throughout
  Core source syntax and ordinary unqualified lookup.
- Removes `args` from the reserved-word set and from `intrinsic-reference`.
  `args` may therefore be used as a parameter name, rest-parameter name, local
  slot name, captured binding, ordinary lookup name, and member name without a
  contextual exception.
- Preserves the caller-supplied positional vector as implementation-internal
  activation/binding state where required for arity, required/default/rest
  parameter binding, spread composition, dispatch, debugging, or equivalent
  runtime machinery. That internal vector is no longer a guest-visible
  semantic object merely by virtue of invocation.
- Preserves required parameters, default parameters, rest parameters, call
  spread, receiver binding, `this`, `context`, `super`, return homes, and
  ordinary invocation semantics. A rest parameter continues to receive a
  fresh frozen standard Array containing exactly the unconsumed caller-supplied
  suffix.
- Preserves `process.args()` unchanged. Process bootstrap argument snapshots are
  a separate capability API and are not the removed Closure intrinsic.
- Adds no replacement call-metadata API, parameter-suppliedness API, full-vector
  capture marker, or reserved future meaning for the old spelling.

### Compatibility and implementation state
- Bare `args` no longer exposes the complete caller-supplied argument vector.
  Existing source that needs forwarding must bind an ordinary parameter/rest
  name explicitly, for example `(...args) => target(...args)`.
- The parser/runtime removal and conformance reconciliation are owned by I042.
- Implementation version becomes `0.3.37-SNAPSHOT`.

## [0.1.419] - 2026-09-18

### I043 — D148 derived inequality semantics
- Reconciles the normative specification with ratified D148 Candidate A-prime:
  source `a != b` remains available but is the mandatory logical complement of
  the receiver's validated ordinary `a == b` behavior.
- Makes `==` the sole ordinary customization point for Core semantic equality.
  Source `!=` no longer dispatches an ordinary selector named `!=`, and the
  standard `Object` protocol no longer includes `Object.!=`.
- Requires left-to-right exactly-once operand evaluation, exactly one ordinary
  `==` invocation, the existing strict canonical-Boolean-or-Error equality
  result boundary, and canonical Boolean inversion.
- Preserves `===` / `!==`, Map/hash equality contracts, and the absence of
  truthiness.

### Compatibility and implementation state
- Ordinary source using `a != b` retains its spelling and normal not-equal
  meaning when it did not depend on an independently customized `!=` selector.
- A structural slot named `!=` is no longer part of the Core equality protocol
  and is not selected by source `a != b`.
- Implementation is owned by I043 under ratified D148 A-prime.

## [0.1.418] - 2026-09-18

### I041-E — D131 final grammar/documentation consistency correction
- Removes one stale pre-D131 sentence in `PROTOS_GRAMMAR.md` that still referred
  to a separate pattern-position Map grammar after revision `0.1.417` had
  already removed that grammar.
- Clarifies that `%{...}` is Map construction only and that structural Map
  matching is ordinary `matcherMap.match(subject)` behavior owned by
  `semantics/MATCHING.md`.
- This is a consistency correction to the already-ratified D131 model; it
  introduces no new matching syntax, semantics, matcher capability, or
  implementation behavior.
- Programmer-facing chapter 12 is reconciled from the superseded I038 dedicated
  matching language to the protocol-first D131 surface.

### Compatibility and implementation state
- The dedicated pre-D131 matching syntax remains removed, not deprecated or
  dormant.
- Implementation behavior and implementation version are unchanged by this
  specification/documentation-only revision.

## [0.1.417] - 2026-09-17

### D131 / I041-A2 — Remove dedicated matching grammar
- Removes the dedicated postfix `match` expression, `case` arms, `when` guards,
  binder/wildcard, Array/Map pattern, remainder, exact-Map, OR, alias and
  `captures(...)` productions from the normative Core v0.1 grammar.
- Restores the ordinary expression root to `slot-creation | assignment |
  non-local-return | binary-expression`; matching no longer owns a separate
  expression category.
- `pattern.match(subject)` and `value.caseOf(cases)` are ordinary member/call
  syntax rather than keywords or structural grammar forms.
- `match`, `case`, `when`, `exact`, and `captures` no longer carry
  matching-specific contextual structural meaning and remain ordinary
  identifier/member-name spellings where otherwise admitted.
- `_`, `@`, `|`, and `...` receive no matching-specific grammar under D131.
- Ordinary Array construction under D130 and Map construction under D136 remain
  the source forms used to build structural matcher values.

### Compatibility and implementation state
- `PROTOS_GRAMMAR.md` is normatively reconciled to the D131 protocol-first model.
- Parser/AST/lowering/runtime behavior still accepts/implements the old matching
  language until later I041 executable-removal slices; that temporary mismatch
  is owned by I041 and is not a compatibility promise.
- `semantics/MATCHING.md` remains the primary normative owner of matching
  behavior from specification revision `0.1.416`.
- Implementation behavior and implementation version are unchanged by I041-A2.

## [0.1.416] - 2026-09-17

### D131 / I041-A1 — Protocol-first matching semantic authority cutover
- Replaces the dedicated Core v0.1 matching-language semantic model with the
  ratified D131 Candidate C protocol-first foundation.
- Retains the single public matcher authority `pattern.match(subject)`, inherited
  `Object.match(subject) -> this == subject`, and the exact
  `false | true | non-empty Array` matcher-result carrier.
- Defines direct fixed exact-length structural recognition on standard
  `Array.match` and open/subset structural recognition on normal standard
  `Map.match`, including receiver eligibility, shallow attempt observation,
  deterministic child order, normal Map key-search semantics, and positional
  capture composition.
- Defines the initial standard helper matchers `Any` and `Capture`.
- Defines ordinary multi-way selection through `value.caseOf(cases)`, where
  `cases` is a normal insertion-ordered Map of matcher keys to callable values;
  normal Map hash/equality/unique-key semantics are deliberately part of that
  representation.
- Removes the dedicated match/case/when language, pattern-owned binding syntax,
  OR/remainder/exact/alias/captures institutions, and matching-specific static
  coverage framework from the normative Core v0.1 model.
- Removed capabilities are not dormant compatibility features; future recovery
  requires a new explicit decision.

### Compatibility and implementation state
- `semantics/MATCHING.md` is cut over normatively to D131 in I041-A1.
- Grammar, parser/AST/lowering/runtime, tests/conformance, and programmer
  documentation remain to be reconciled by later I041 slices; this temporary
  normative/executable mismatch is owned by I041 and is not a compatibility
  promise.
- Implementation behavior and implementation version are unchanged by I041-A1.

## [0.1.415] - 2026-09-17

### D136 — F′ Map initial-association construction correction
- Supersedes the `0.1.414` E′ interpretation of `%{...}` while preserving the
  already-ratified source syntax and layout.
- `%{...}` defines construction-time initial Map associations; it is not
  repeated post-construction `atPut` dispatch.
- Ordinary `Map` and `call` lookup remain observable, but construction accepts
  only the canonical standard Map factory behavior selected directly or by
  inheritance/delegation. A nearer arbitrary or copied `call` behavior signals
  `Error` before that behavior or any entry executes.
- The eligible factory is invoked once with zero arguments and produces a fresh
  standard normal Map whose parent is the actual factory receiver.
- Each entry evaluates key then value exactly once before initial association
  definition. The query key's hash is then computed exactly once and prior
  equal-hash initial associations are tested in insertion order using directed
  `queryKey == storedRepresentativeKey`.
- A duplicate/equal initial key signals `Error`; it does not replace the first
  representative or value.
- Initial association definition does not dispatch `atPut`. Later
  `map[key] = value` remains ordinary `atPut` mutation and is unchanged.
- No Association value, generic keyed-literal protocol, `IdentityMap` syntax,
  or matching semantic change is introduced.

### Compatibility and implementation state
- `PROTOS_GRAMMAR.md` and `semantics/VALUES_AND_COLLECTIONS.md` are reconciled
  to the owner-approved F′ D136 record.
- I040-C cuts both direct AST and C-prime Map-construction execution over to the
  same F′ semantics and replaces the stale E′ conformance expectations.
- Implementation version becomes `0.3.8-SNAPSHOT`.

## [0.1.414] - 2026-09-16

### D136 — Map populated construction syntax
- Adds expression-position `%{...}` Map construction as a primary expression.
- Construction resolves ordinary shadow-sensitive `Map`, invokes it exactly once
  with zero arguments before entry evaluation, then processes entries strictly
  left-to-right as key evaluation, value evaluation, and one fresh ordinary
  `atPut` dispatch before the next entry.
- Entry key/value evaluation remains in the enclosing activation; construction
  creates no guest-visible temporary binding, Closure, lexical scope,
  construction activation, receiver change, or non-local-return home.
- Empty `%{}` still performs ordinary `Map()` lookup/invocation. Custom or
  shadowed `Map` may return any object supporting the reached `atPut` dispatches;
  syntax itself does not guarantee standard-Map freshness.
- Construction is fail-fast and non-transactional. Earlier effects/insertions
  are not rolled back when a later key, value, hash/equality callback,
  insertion, Error, cancellation, suspension, or control transfer interrupts
  construction.
- Entry layout follows ordinary sequential-body style: newline between logical
  lines and `;` on one line. Comma is not an entry separator; leading/trailing/
  consecutive `;` are invalid. Bare key expressions are evaluated rather than
  converted to String names.
- Adds no Association value, spread/merge/comprehension form, generic keyed
  literal protocol, implicit key conversion, `IdentityMap` sugar, or matching
  semantic change.

### Compatibility and implementation state
- Normative changes are confined to `PROTOS_GRAMMAR.md` and
  `semantics/VALUES_AND_COLLECTIONS.md`.
- Existing standard Map factory, `atPut`, equality/hash, insertion-order,
  mutation, comparison-scope and matching contracts remain authoritative.
- I040/#543 implements the syntax with dedicated surface/canonical construction
  forms and equivalent direct-AST/C-prime execution, plus parser/tooling
  regressions and Protos/Test-Tool conformance.
- Implementation version becomes `0.3.3-SNAPSHOT`.

## [0.1.413] - 2026-09-16

### D130 — Array construction syntax as ordinary-call sugar
- Adds primary-expression construction forms `[]`, `[a]`, `[a, b]`, and spread
  forms such as `[a, ...items, b]`.
- Requires exact lowering to the corresponding ordinary `Array(...)` call.
  `Array` remains an ordinary identifier lookup, so local shadowing and ordinary
  non-invokable failure are preserved rather than bypassed by a privileged Core
  constructor.
- Reuses the existing call argument grammar and semantics, including comma/layout
  rules, no trailing comma, spread, left-to-right and exact-once evaluation,
  Error propagation, and control flow.
- Construction remains a primary expression, so ordinary postfix indexing and
  nesting compose mechanically: `[a][0]` lowers to `Array(a)[0]`, and
  `[[a], b]` lowers to `Array(Array(a), b)`.
- Adds no holes, comprehensions, repetition/fill form, generic collection-literal
  protocol, expected-type conversion, implicit iterable expansion, reserved
  word, or second runtime construction category.
- Existing Array match-pattern brackets remain a separate matching grammar and
  D130 changes no matching semantics.

### Compatibility and implementation state
- Normative changes are confined to `PROTOS_GRAMMAR.md` and
  `semantics/VALUES_AND_COLLECTIONS.md`.
- Standard Array factory, indexing, identity, mutability, and delegation
  semantics are unchanged; D130 only adds source syntax whose behavior is the
  existing ordinary-call path.
- I039/#539 implements the syntax with a surface-only AST form that canonicalizes
  to ordinary lookup/call semantics, with parser/tooling regressions and TOOL002
  conformance for construction, spread/order, postfix use, nesting, and
  shadow-sensitive `Array` lookup.
- Implementation version becomes `0.3.2-SNAPSHOT`.

## [0.1.412] - 2026-09-13

### D121 — Resource close initiated during Actor termination cleanup
- Ratifies D121 Candidate A′: a first lifecycle `close()` after Actor termination
  cutover is admissible only when invoked from the exact dynamic execution extent
  already authorized as termination cleanup.
- The authority follows ordinary nested calls and suspension/resumption of that
  same cleanup continuation. `TERMINATING` state alone is insufficient, and the
  authority is not inherited merely by creating a new Task, Future producer,
  mailbox turn, detached job or unrelated callback.
- A close admitted this way commits as one ordinary lifecycle close. If its
  release requires Actor-local guest execution, PLAT030 release-owned C′ runs in
  the same Actor domain and that release becomes another termination-cleanup
  obligation that delays `TERMINATED`.
- D112 remains authoritative for close commitments that predate termination
  cutover. D121 governs only first-close commitment after cutover from an
  already-authorized cleanup flow.
- Actor termination remains non-implicit with respect to resource close. D121
  adds no hidden Task, system Actor, domain migration, post-`TERMINATED` guest
  lane, timeout or hard-kill semantics.

### Compatibility and implementation state
- Existing `ensure` cancellation shielding and async-cleanup semantics remain
  authoritative; D121 specifies their lifecycle-close consequence rather than
  introducing a second cleanup mechanism.
- Existing close commitment/follower/Error rules, D112 and PLAT030 ownership
  remain intact.
- D121 releases the remaining semantic gate for PERF006-B PLAT030
  lifecycle-release C′ implementation.
- This ratification changes specification/governance only. It changes no Java
  implementation, Maven implementation version, native boundary or
  standard-library source and executes no Protos tests.

## [0.1.411] - 2026-09-12

### D112 — Actor termination versus committed I/O lifecycle release requiring guest re-entry
- Ratifies D112 Candidate A′: a lifecycle `close()` committed before Actor
  termination cutover becomes an Actor termination-cleanup obligation only while
  its remaining release requires ordinary guest execution.
- Required guest release remains in the same Actor execution domain under
  PLAT030 lifecycle-release-owned C′. It is not a Task, not a new ordinary Actor
  turn and does not reopen admission after the termination cutover.
- The Actor remains `TERMINATING` while required pre-cutover committed guest
  release suspends/resumes and reaches `TERMINATED` only after those obligations
  and the already-required Task cancellation/unwind cleanup have settled.
- Backend-only residual work that needs no guest execution does not by itself
  keep the Actor alive and still may not re-enter guest code after `TERMINATED`.
- Actor termination remains non-implicit with respect to `close`, `flush`,
  `sync` and shutdown; D112 applies only to a lifecycle already committed before
  the termination cutover.
- D112 adds no system-Actor migration, post-`TERMINATED` guest lane, hidden Task,
  timeout or force-kill semantics. A future hard-stop policy requires a separate
  normative decision.

### Compatibility and implementation state
- Existing Future states, I/O commitment rules, close follower semantics,
  Actor isolation, Error identity/precedence, PLAT029 operation-owned C′,
  PLAT030 lifecycle-release ownership, PLAT031 buffered operation identity and
  D117 delegated-effect arbitration remain intact.
- D112 releases the previously blocked `TextWriter.close` and equivalent
  buffered lifecycle-release C′ implementation work under PERF006-B.
- This ratification slice changes specification/governance only. It changes no
  Java implementation, Maven implementation version, native boundary or
  standard-library source and executes no Protos tests.

## [0.1.410] - 2026-09-12

### D117 — Buffered wrapper delegated-effect commitment across cancellation and close cutover
- Ratifies D117 Candidate C-prime: standard output wrappers arbitrate a delegated first irreversible effect using three semantic evidence classes — proven zero effect, known irreversible effect, and failure with unknown effect.
- A pending lower Future does not itself expose producer commitment. While first-effect aftermath is unknown, cancellation, Actor termination and close cutover may be recorded but cannot publish an outer terminal outcome that promises zero irreversible effect.
- A standard lower cancelled outcome can provide zero-effect evidence because cancellation is terminal only when that lower operation's cancellation contract permits the corresponding zero-effect result.
- A failed ordinary `ByteWritable.write` may have contributed hidden prefix `k` with `0 <= k <= N`; because `k` is not exposed, failure proves neither `k == 0` nor `k > 0`. The wrapper therefore fails with unknown-effect aftermath, does not let a competing zero-effect cancellation/closure overwrite that failure, and must not replay uncertain output.
- Once the outer wrapper operation is committed, cancellation of a later required delegated operation is committed failure aftermath rather than outer cancellation.
- Stronger lower contracts may provide stronger zero-effect evidence, but ordinary Future failure does not imply failure atomicity.

### Compatibility and implementation state
- `Future` retains exactly `pending`, `resolved`, `failed`, and `cancelled`; D117 adds no public progress/commitment state, partial-write result, byte-count exposure, Error category, hidden Task, scheduler or shadow operation.
- Existing `IO_CORE.md` commitment/cancellation/close rules and `BYTE_IO.md` hidden-prefix, flush-frontier and no-replay rules remain authoritative; D117 supplies the missing wrapper-composition rule.
- PLAT009 remains the internal first-effect-gate precedent; PLAT029/PLAT031 remain authoritative for operation-owned C-prime and one `ProtosIoOperation`/one lifecycle buffered ownership.
- D117 releases the PLAT031 buffered-operation/lifecycle convergence portion of PERF006-B; D112/PLAT030 lifecycle-release execution remains independently unresolved.
- No executable implementation, Maven implementation-version, native boundary or standard-library source change is included in this ratification slice.

## [0.1.409] - 2026-09-12

### D103 — Dynamic capture rest composition and arm-binding interface
- Ratifies D103-A: a variable-arity segment introduced by `captures(...rest)` is valid in a composed pattern only when that segment is terminal in the final ordered arm-binding interface.
- Terminality is evaluated over the whole logical binding order, not merely within the local `captures(...)` spelling.
- A standard structural remainder binding such as Array `...@middle` contributes one ordinary capture whose value is the D084 fresh frozen remainder Array; it is not a D103 variable-arity segment. The analogous D086 Map remainder remains one Map capture.
- Non-terminal dynamic segments are static source/interface errors. Core does not repartition captures from both ends, silently aggregate the segment, pad/drop captures, or introduce a richer binding carrier.
- D072 remains the outcome carrier, D083 remains the shallow ordered composition rule, and D088 remains the ordinary positional selected-arm Closure/callable ABI.

### Compatibility and implementation state
- Existing top-level/terminal `captures(required..., ...rest)` remains valid.
- Existing fixed structural binder, alias, Array/Map remainder and fixed-capture interfaces retain their ratified meaning.
- No matcher-result carrier, Pattern hierarchy, CaptureFrame/Signature, named-argument mechanism, runtime implementation or Maven implementation-version change is introduced by this ratification slice.

## [0.1.408] - 2026-09-12

### D100 — Match-arm guard / Closure-arrow disambiguation
- Ratifies D100-A-prime: within a D093 `when` guard, the first `=>` at the guard's own structural nesting level is the match-arm delimiter.
- An ordinary Closure expression is not admitted as the ungrouped root guard expression. Grouped and nested Closures remain ordinary and legal.
- `case p when x => y => body` has one Core v0.1 parse: guard `x`; arm body `y => body`.
- The rule is structural rather than newline/layout based; no rightmost-arrow search, root-Closure greediness, parser backtracking, type-directed parsing or runtime-value disambiguation is permitted.
- D092 runtime guard semantics are unchanged and no new token, reserved word, runtime Guard/Match/Case object or alternate guard path is introduced.

### Compatibility and implementation state
- D093's postfix surface and `=>` arm boundary are preserved.
- D095 pattern syntax and D096 coverage semantics are unchanged.
- No parser/runtime implementation or Maven implementation-version change is included.

## [0.1.407] - 2026-09-11

### D096 — Match exhaustiveness, redundancy and static no-match analysis
- Ratifies D096-C-prime: static matching coverage is a sound tri-state proof layer with `PROVEN_EXHAUSTIVE`, `PROVEN_NON_EXHAUSTIVE`, and `UNKNOWN`.
- Core v0.1 does not require every matching expression to be statically exhaustive. `UNKNOWN` and proven partiality remain valid source; D092 terminal fresh ordinary `Error` remains the runtime no-selection semantics.
- Arbitrary matcher/value patterns, D081 ordinary equality, D095 `captures(...)`, D092 guards, Map query-key evaluation, `hash` and ordinary `==` provide no implicit static coverage contract.
- `_`, `@name`, and their parenthesized/irrefutable aliases provide syntax-stable irrefutability. An unguarded universal arm proves totality from that point.
- Arms after an unguarded syntactically universal-irrefutable arm, and OR alternatives after an already reachable syntactically universal-irrefutable alternative, are fixed structural source errors.
- Richer soundly proven redundancy/subsumption and proven non-exhaustiveness are warning/lint territory rather than Core validity errors; `UNKNOWN` must never be mislabeled non-exhaustive.
- Standard Array/Map patterns may contribute only conservative D084/D086 language-owned shape/domain facts; key/equality/effect-sensitive reasoning remains opaque.
- Delegation/prototype state is never inferred to be a closed universe. Future sealed/enum facilities may add separately ratified static proof facts.
- Analysis is resource-bounded and degrades to `UNKNOWN` on complexity-budget exhaustion rather than rejecting valid source.
- Coverage proof never changes D071-D095 observable matcher/guard ordering or effects; only a stable exhaustive proof may remove the unreachable final D092 no-selection branch.

### Compatibility and implementation state
- D071-D095 runtime matching semantics are preserved and not reopened.
- No new matching syntax, Pattern hierarchy, CoverageSignature, CaptureSignature, matcher registry, reflection protocol, closed delegation taxonomy, MatchFailure subtype or runtime metadata is introduced.
- No parser/runtime implementation, Java implementation, Maven implementation version, native boundary, standard-library source or license change is included in this ratification slice.

## [0.1.406] - 2026-09-11

### D095 — Match-pattern source grammar and explicit binding surface
- Ratifies D095-A-prime and completes D093's pattern grammar parameter.
- Bare literal/reference/call/member forms remain ordinary matcher/value patterns; bare identifiers are never implicit binders.
- Adds contextual `@name`, `_`, `@name: pattern`, standard Array `[ ... ]`, standard Map `%{ ... }`, `exact %{ ... }`, D090 `|`, contextual remainder `...`, and consumer-side `captures(...)`.
- Array syntax maps only to D084; Map syntax maps only to D086.
- Map query keys evaluate once left-to-right after the D086 snapshot and before child matching; all keys resolve before mapped-value children run.
- Fixed binders are unique/linear; fixed OR branches expose the same ordered logical binding interface.
- `captures(...)` adds no matcher-side names/arity metadata and does not change D072/D088.
- Activates the normative D093 matching-expression grammar in `PROTOS_GRAMMAR.md`.

### Compatibility and implementation state
- D071-D093 semantics are preserved.
- `exact` and `captures` remain contextual, `_` remains an ordinary identifier outside pattern position, and `@`/`|` remain ordinary symbolic-operator characters outside pattern position.
- No Pattern runtime class, registry, CaptureSignature, BindingMap, generic object inspection, or generic deconstruction protocol is introduced.
- Parser/runtime implementation remains separate; no Java implementation or implementation-version change is included.

## [0.1.405] - 2026-09-11

### D093 — Postfix match-expression surface and lowering envelope
- Ratifies the outer matching surface as a low-precedence postfix expression envelope: `subjectExpression match { case PATTERN [when guard] => closureBody ... }`.
- `match`, `case`, and `when` remain lexical identifier spellings and are structural only in their exact matching positions; the global reserved-word set is unchanged and ordinary `.match(...)` / source-defined `match` names remain valid.
- The subject is one complete `binary-expression`; the matching result is expression-valued, and source may parenthesize the complete match to use its result as a later operand/receiver.
- Every matching envelope has at least one explicit `case` arm. Arms follow the existing newline/semicolon source-line convention; `=>` reuses the existing Closure-body boundary. D093 adds no privileged `default`/`else` arm and no fallthrough form.
- `when` is the source attachment point for exactly D092's strict-Boolean post-pattern guard semantics.
- The surface lowers only onto D071-D092: subject exactly once, ordered D073 matcher attempts, D072/D083 outcomes, D088 bindings/selected Closure invocation, D090 first-success OR commitment, D092 guard continuation and terminal fresh ordinary Error.
- No runtime `Match`, `Case`, arm descriptor, registry, binding carrier or second matcher authority is introduced.
- Concrete internal pattern grammar remains deferred. `PROTOS_GRAMMAR.md` records the D093 outer envelope with an explicit `MATCH-PATTERN` grammar parameter; this revision does not yet activate the envelope in the executable `expression` production or authorize parser/runtime implementation.

### Compatibility and implementation state
- Normative owners changed: `PROTOS_GRAMMAR.md` for the outer surface envelope and `semantics/MATCHING.md` for its semantic lowering; adds durable non-normative D093 decision record under `docs/project/decisions/language/`.
- D051 ordinary-call compatibility and D073 ordinary `pattern.match(subject)` remain intact because contextual `match` does not reinterpret `match(subject) { ... }` or reserve the identifier globally.
- Existing D071-D092 matching semantics remain authoritative and are not reopened.
- Array/Map/binder/alias/OR/irrefutable pattern source spelling, exhaustivity/redundancy, optional/repetition/search/backtracking patterns, a dedicated no-match Error subtype and implementation remain unresolved.
- No parser/runtime production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D091 is unrelated Test Tool work and is excluded; later matching checkpoints are excluded.

## [0.1.404] - 2026-09-11

### D092 — Guard evaluation, arm continuation and terminal no-selection
- Ratifies guards as ordinary post-pattern Protos evaluation: a guard runs only after complete D072-valid pattern success, with that arm's D088 logical bindings available.
- Guard results are strict canonical Booleans: `true` selects the arm; `false` rejects only that arm and continues with the next arm. Every other normal guard result signals ordinary `Error`; there is no truthiness or implicit Future adoption/await.
- Guard `false` never reopens an already-successful D090 alternative composite. Error, non-local control, cancellation and explicit suspension propagate normally and never become arm rejection.
- Matching/guard effects are not transactional or rolled back. Rejected-arm bindings remain arm-local while ordinary reachable state mutations remain visible to later arms.
- A selected arm body executes only after pattern success plus guard acceptance; D088 remains the capture-to-callable binding authority and the selected body's normal result becomes the matching operation's normal result.
- If no arm is selected, the matching operation signals one fresh ordinary `Error` under the existing standard failure-occurrence rules. D092 adds no `MatchFailure` prototype, `null` fallback, implicit default, or mandatory general exhaustivity institution.
- Any future catch-all/default surface must be semantically an ordinary irrefutable arm rather than a privileged fallback path.

### Compatibility and implementation state
- Normative owner changed: `semantics/MATCHING.md`; adds durable non-normative D092 decision record under `docs/project/decisions/language/`.
- Existing D071-D090 matcher, capture, collection-pattern, binding and ordered-alternative semantics remain authoritative; D092 refines guarded-arm selection without reopening D090 alternatives or replacing D088.
- Concrete matching/guard/default grammar, exhaustivity/redundancy analysis, whole-subject aliases, optional/repetition/search/backtracking patterns, pattern reflection and a dedicated no-match Error subtype remain unresolved.
- No parser, grammar, production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D091 is unrelated concurrent Test Tool work and is excluded; later matching-design checkpoints are excluded.

## [0.1.403] - 2026-09-11

### D090 — Ordered OR / alternative-pattern semantics
- Ratifies standard alternatives as deterministic ordered choice: alternatives are attempted in semantic order through ordinary `alternative.match(subject)`, and only canonical `false` advances to the next alternative.
- The first D072-valid success commits immediately. Canonical `true` succeeds with zero captures; a non-empty capture Array succeeds with its capture interface; invalid normal results signal ordinary `Error`.
- Error, non-local control, cancellation and explicit suspension propagate from the currently attempted matcher and never trigger another alternative. Alternative execution is neither speculative nor parallel.
- Effects from an alternative that later mismatches are not rolled back; a later alternative observes ordinary program state after those effects.
- Later outer failure does not reopen an already-successful alternative composite. In particular, a future guard failure cannot resume D090 at a later branch; guard semantics otherwise remain deferred.
- D072/D083 remain the sole standard capture representation. D090 adds no branch tag, named matcher carrier, `CaptureFrame`, `CaptureSignature`, binding Map, rollback log, mutable sink or second matcher authority.
- D088 remains authoritative for bindings: alternatives feeding one fixed arm must be projectable to the same ordered logical arm-binding ABI, while arbitrary matchers retain dynamic capture arity and require no static capture-name/signature metadata.
- Nested standard alternatives preserve the same ordered leaf-attempt sequence regardless of grouping; alternative choice is not commutative. Optimizations may flatten or specialize only when all ordered matcher/effect/control/capture behavior is observationally unchanged.

### Compatibility and implementation state
- Normative owner changed: `semantics/MATCHING.md`; adds durable non-normative D090 decision record under `docs/project/decisions/language/`.
- Existing D072/D073/D083/D084/D086/D088 matching, capture and callable semantics remain authoritative and are not reopened.
- Concrete alternative/match/arm grammar, OR spelling, guard semantics beyond no-reopen, exhaustivity/redundancy analysis, repetition/optional/search/backtracking patterns, whole-subject alias and pattern reflection remain unresolved.
- No parser, grammar, production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D089 is unrelated concurrent tooling work and is excluded; later matching-design checkpoints are excluded.

## [0.1.402] - 2026-09-11

### D088 — Capture-to-arm binding ABI
- Ratifies D072/D083 positional captures as the sole standard runtime capture payload for source arm binding; no named matcher-result carrier, binding Map, `CaptureFrame`, `CaptureSignature`, or required capture-name metadata is introduced.
- After one candidate pattern succeeds completely and its D072 result is validated, the selected arm is invoked through ordinary Protos callable/Closure semantics: `true` supplies zero capture actuals and `[c1, ..., cn]` supplies `c1 ... cn` as ordinary positional actual arguments.
- Source-visible binder names belong to the source/arm binding interface and become ordinary selected-arm parameter slots; no source-visible arm binding exists during tentative/failing matching and no binding rollback mechanism is introduced.
- One D072 capture remains one arm argument. Captured Arrays, Maps and other aggregate values remain opaque ordinary values, preserving D083/D084/D086 capture boundaries.
- Fixed source binding interfaces are linear; duplicate binder names are invalid rather than hidden equality/conjunction or shadowing semantics.
- Arbitrary matchers may retain dynamic capture arity. Consumers intentionally accepting variable capture counts may use existing ordinary Closure rest-parameter semantics.
- Recognition success followed by selected-arm arity/binding incompatibility is ordinary callable invocation Error, not mismatch and not permission to try another arm.
- Future OR/alternative patterns exposed through one fixed arm interface must map every successful alternative onto the same ordered logical binding interface; OR recognition/backtracking itself remains unresolved.

### Compatibility and implementation state
- Normative owner changed: `semantics/MATCHING.md`; adds durable non-normative D088 decision record under `docs/project/decisions/language/`.
- Existing D072/D073/D083/D084/D086 matching and callable semantics remain unchanged.
- Named binding syntax, whole-subject alias, OR recognition mechanics, guards, exhaustivity, repetition/optional semantics and sequence-search/stream semantics remain unresolved.
- No parser, grammar, production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D087 is unrelated concurrent work and is excluded; D089 and later matching checkpoints are excluded.

## [0.1.401] - 2026-09-11

### D086 — Standard Map keyed-pattern semantics
- Ratifies standard keyed matching as pattern-owned semantics specialized to subjects owning normal standard `Map` keyed-entry state; `IdentityMap`, arbitrary `at`/`containsKey` objects, delegated/copied Map behavior, slots, and generic mapping duck types do not automatically participate.
- One stable shallow logical snapshot of current Map associations is established before query-key `hash` / `==` behavior or nested mapped-value child matching. Snapshot associations preserve representative key references, mapped value references, recorded hashes, and relative insertion order.
- Each keyed requirement uses an ordinary query key value and the existing normal-Map search relation: compute that query's current standard hash once, filter by recorded hash, inspect candidates in snapshot insertion order, and send `queryKey == storedRepresentativeKey`. Missing requested keys are mismatch, not `Map.at` Error.
- All keyed requirements resolve before mapped-value child matching. Repeated/equivalent requirements are allowed as repeated constraints and may select the same subject association; residue accounting counts a selected association once.
- Residue policy is explicit: `ignore` is open/subset default, `require-empty` provides exact keyed matching, and `match-remainder` supplies unmatched associations to a remainder child.
- A requested remainder is a fresh frozen normal standard `Map` preserving unmatched snapshot associations, recorded hashes and relative insertion order without ordinary user-visible `hash`, `==`, `atPut`, or iteration sends merely to rebuild the residue. Remainder allocation may be deferred or omitted when unobservable.
- D072/D073/D083 capture/failure/control semantics remain authoritative; a captured remainder Map is one ordinary captured value and is never flattened into entries.

### Compatibility and implementation state
- Normative owner changed: `semantics/MATCHING.md`; adds durable non-normative D086 decision record under `docs/project/decisions/language/`.
- Existing D071-D075, D078, D080, D081, D083 and D084 matching semantics remain unchanged.
- `IdentityMap` keyed patterns, arbitrary key-pattern entry search, optional/defaulted missing keys, generic keyed projection, repetition/quantification, concrete grammar, source binding spelling, guards and exhaustivity remain unresolved.
- No parser, grammar, production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D085 and D087 are unrelated concurrent work and are excluded; D088 and later matching-design checkpoints are excluded.

## [0.1.400] - 2026-09-11

### D084 — Standard Array sequence-pattern semantics
- Ratifies standard finite sequence matching as pattern-owned semantics specialized to subjects that own standard Array indexed state; arbitrary `at`/`size`/`each` behavior, iteration, delegation to Array, String, Bytes, Map, and other objects do not automatically confer sequence-pattern eligibility.
- Fixed sequence patterns are exact-length by default. A standard sequence pattern may contain at most one semantic remainder component, representing exactly the contiguous unmatched middle between fixed prefix/suffix children and allowing zero elements.
- Before any child matcher runs, the sequence matcher establishes a shallow logical observation of every Array element reference semantically needed by that attempt. It does not obtain standard Array structure by sending ordinary `size`, `at`, `each`, iterator, or deconstruction messages.
- A discard-only remainder need not traverse/materialize the middle. When the unmatched remainder must be supplied as one value, it is a fresh frozen standard Array containing the shallow unmatched references in order, including a fresh frozen empty Array for an empty remainder.
- Child execution and captures remain governed by D072/D073/D083. A captured remainder Array is one ordinary capture and is never recursively flattened.
- No generic `Sequence` family, registration mechanism, universal positional subject protocol, borrowed Slice/View type, iterator rollback rule, subsequence-search rule, or sequence-deconstruction protocol is introduced.

### Compatibility and implementation state
- Normative owner changed: `semantics/MATCHING.md`; adds durable non-normative D084 decision record under `docs/project/decisions/language/`.
- Existing D071-D075, D078, D080, D081 and D083 matching semantics remain unchanged.
- Map/keyed patterns and Map remainder capture, repetition/optional patterns, sequence find/subsequence search, iterator/generator/stream matching, String/Bytes patterns, generic sequence interoperability, concrete grammar, source binding spelling, guards and exhaustivity remain unresolved.
- No parser, grammar, production implementation, Maven implementation version, native boundary, license term, or standard-library source changes in this publication slice.
- D085 and later matching-design checkpoints are excluded.
