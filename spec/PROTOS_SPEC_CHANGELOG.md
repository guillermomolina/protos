# Protos Language Specification Changelog

All notable changes to the normative Protos language specification are
documented in this file. Non-normative design notes, including
`../docs/design/CONCURRENCY_DESIGN.md`, do not advance the specification revision
by themselves. When a design item becomes normative, update its owning
specification document and record that normative change here.

Specification revision is global: the newest changelog entry `0.1.X` is the
latest consolidated specification revision. Each entry identifies the normative
documents or domains changed by that revision.

A normative change records its entry as an independent fragment in
[`changelog/pending/`](changelog/pending/README.md), in the same commit as
the normative edits. Since GITHUB034, the pending normative fragments of a
Pull Request are consolidated into exactly one new revision when that Pull
Request is finalized immediately before integration; a Pull Request without
normative fragments does not advance the revision. Completed
hundred-revision blocks are archived by the same finalization.
Normative documents are authoritative as soon as they are
integrated; the exact current specification is its Git source revision, and
pending consolidation does not defer normative authority. Git history is the authoritative
exact per-file history; normative documents do not carry independent
`Document revision` metadata and otherwise-unaffected documents are not edited
merely to synchronize revision metadata.

## Historical specification changelog

Older global specification revisions are archived without changing their
entry text:

- [0.1.400–0.1.499](changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md)
- [0.1.300–0.1.399](changelog/PROTOS_SPEC_CHANGELOG-0.1.300-0.1.399.md)
- [0.1.200–0.1.299](changelog/PROTOS_SPEC_CHANGELOG-0.1.200-0.1.299.md)
- [0.1.100–0.1.199](changelog/PROTOS_SPEC_CHANGELOG-0.1.100-0.1.199.md)
- [0.1.041–0.1.099](changelog/PROTOS_SPEC_CHANGELOG-0.1.041-0.1.099.md)

## [0.1.548] - 2026-12-26

### PERF092 — Reflective admission in Array range operations

- `semantics/VALUES_AND_COLLECTIONS.md`: `slice`, `take`, `drop` and `zip` of
  `std:collections/array` may send `parent()` to a source Array that has no
  local `parent` slot. An override of `parent` inherited from a descendant Array
  factory may run, and one that hides overrides of `at` or `size` is outside the
  guarantee that overriding slots does not change the result. Local slots of the
  source still never affect the result.

## [0.1.547] - 2026-12-25

### D312-B — Program-selected exit status

- `io/PROCESS_IO.md` §28.2 (new): `process.setExitCode(code)` records an Integer from 0 to 255 as the exit status of a standalone program and returns `null`. The program then finishes normally. Only the RootActor of a direct SOURCE, `-e`, `run` or `debug` program may call it, until its RootTask is terminal; the last successful call wins.
- `io/PROCESS_IO.md` §28.1: ordinary completion without an accepted interruption ends with the selected status, or 0 when none was selected. The precedence of 70, 1 and an accepted interruption (130 or 143) is unchanged.
- `io/PROCESS_IO.md` §§22, 26 and 28: the operation is listed, is not available through another Actor's Process proxy, and terminates nothing.
- **Compatibility:** programs that do not call the operation keep their exit status.

## [0.1.546] - 2026-12-25

### D313-C — Owned process group for external processes

- `spec/io/EXTERNAL_PROCESS.md`: §2 adds `execution.startGroup(executable,
  arguments, environment, workingDirectory)` and `child.endGroup()`. §4 places
  the child in its own group before it executes its program and rejects an
  unsupported host with `IOError` without an ordinary launch. New §7.1 owns the
  reach, result, repetition and cancellation of `endGroup()`. §6 states its
  effect on endpoint EOF, and §8 the custody of the group on Actor death and
  Process termination. §10 removes only this case from the deferred process
  groups and force-kill.
- `spec/io/PROCESS_IO.md` §28: refers to the owned group of
  `EXTERNAL_PROCESS.md`; other process-group control remains outside portable
  Protos.
- `spec/io/COMMANDS.md` §1: states that `std:io/commands` does not use owned
  groups by itself.

## [0.1.545] - 2026-12-25

### D314-B — Cooperative cleanup on SIGTERM

- `io/PROCESS_IO.md` §28.1: `--cooperative-interrupt` also accepts SIGTERM, which requests the same cooperative cancellation of the application RootTask as SIGINT.
- `io/PROCESS_IO.md` §28.1: the first accepted signal selects the exit status, 130 for SIGINT and 143 for SIGTERM. Later signals of either kind change nothing. 143 has the precedence of 130.
- `io/PROCESS_IO.md` §28.1: a signal inherited as ignored stays ignored without an error. If the host refuses a registration, the program fails before application execution and no handler stays installed.
- **Compatibility:** programs that do not select the option are unaffected. With the option, SIGTERM no longer ends a program that does not reach a suspension; SIGKILL does.

## [0.1.544] - 2026-12-25

### D318-E — Standard Library text operations

- Define the `std:text` module in `VALUES_AND_COLLECTIONS.md`, with exactly nine
  operations: `slice`, `indexOf`, `startsWith`, `endsWith`, `split`,
  `splitFirst`, `lines`, `trim` and `join`.
- Positions are Unicode scalar offsets, invalid arguments signal `Error`, and an
  empty separator is rejected when splitting. `TEXT_IO.md` keeps ownership of
  line framing. Core `String` does not change.

## [0.1.543] - 2026-12-25

### D310-G — Host path locator

- `io/FILESYSTEM.md` §20.6 adds the `hostPaths` capability. Its one operation, `locate(text, followLink: false)`, turns host path text into a portable writable Filesystem over the real directory and a Path in it. §§20, 20.1 and 20.2 refer to it.
- Links and `..` before the final name are resolved as the host does. Text that ends with a separator denotes a directory, as in the host. Empty text fails with `InvalidIOArgument`.
- `io/PROCESS_IO.md` §22 and `semantics/MODULES.md` add the `hostPaths` slot of the RootActor's initial module and `--allow-host-paths`. The slot joins the default grants of local CLI programs; services receive it only when selected. `concurrency/ACTORS.md` lists it as not transferable.
- Accepted incompatibility: a program run without capability options that creates a top-level slot named `hostPaths` now fails, because the slot already exists.

## [0.1.542] - 2026-12-25

### D319-B1 — Import root of a linked direct entry file

- `semantics/MODULES.md`: when the selected path of a direct-file entry ends in a symbolic link, the direct-file root is the directory of the file that the link finally reaches, and the entry has that file's module identity. Otherwise the root remains the directory containing the selected path.

## [0.1.541] - 2026-12-25

### D309-B — Initial interpreter line

- `PROTOS_GRAMMAR.md` §38: new `interpreter-line`. `#!` as the first two code points of a source text starts a line comment, for every source text regardless of how it is supplied. Nothing may precede it, including U+FEFF, whitespace, a newline or another comment. Everywhere else outside String literals and comments, `#` remains a lexical error.
- `semantics/SOURCE_ANALYSIS.md`, Lexer: an `interpreter-line` is one `LINE_COMMENT` piece whose `rawText` begins with `#!`.
- **Compatibility:** source texts that begin with `#!` were previously rejected. No accepted source changes meaning.

## [0.1.540] - 2026-12-24

### D320-A — Deferred provider of the default execution capability

- `io/PROCESS_IO.md`, "Standalone CLI default application grants": for an `execution` capability granted only by default, the host may load its native process provider at the first `start` instead of before guest execution. A load failure then fails that `start` with `IOError`, creates no child and leaves the slot present.
- An explicit `--allow-execution` that cannot be provisioned still refuses the bootstrap.

## [0.1.539] - 2026-12-24

### D311-A+P — Work started by host-initiated RootActor entries

- `concurrency/FUTURES_AND_TASKS.md` §29, "Suspendible host-initiated RootActor entries" (HOST-FUT-1): every host evaluation of a standard Polyglot embedding, including the first, is now stated to be a host-initiated entry under the same rules as the invocation of an extracted Closure. It creates no implicit Task. Rules 1–9 are unchanged.
- New rule 10: returning or failing neither waits for nor cancels asynchronous work the entry started, and between host entries no guest code of the RootActor executes except required termination cleanup. Eligible work, including I/O completions, advances only while an entry is suspended, so a Future may stay pending indefinitely.
- `semantics/MODULES.md` (Host-initiated evaluations in an embedded RootActor) and `io/PROCESS_IO.md` (Standard Polyglot embedding bootstrap and authority) refer to those rules.
- **Compatibility:** an evaluation no longer completes work it does not observe, and a failed evaluation no longer guarantees cleanup of its pending Tasks before the Error reaches the host. If the Process terminates while an evaluation is suspended, the evaluation does not resume and its own `ensure` cleanup does not run. An evaluation nested in a synchronous callback cannot suspend. Program files, `-e`, the CLI REPL, RootActor message services and spawned Actors are unchanged.

## [0.1.538] - 2026-12-24

### D307-C — Default capabilities for trusted local CLI programs

- `io/PROCESS_IO.md` §22 adds "Standalone CLI default application grants": a SOURCE file, `-e`, REPL, `run` or `debug` application that selects no capability receives `filesystem` over the invocation directory (portable policy), `network`, `resolver`, `entropy`, `clock`, `timing` and `execution`. Selecting any of them replaces the default with exactly the listed capabilities, and the new `--restricted` option suppresses it.
- A default capability that cannot be provisioned is reported on standard error and left absent; an explicitly selected one still refuses the bootstrap.
- Services (`--service`), bundled Tools, Test Tool Cases and embeddings receive no default. Native libraries, foreign providers and inspection remain explicit. Imported modules, other Actors, isolated P and other Processes inherit nothing.
- `io/EXTERNAL_PROCESS.md` §1, `io/ENTROPY.md` §1, `io/CLOCK.md` §1, `io/TIMING.md` §1, `io/NETWORK.md` §14.2 and `io/FILESYSTEM.md` §20.1 refer to the host grant instead of requiring an explicit option in the standalone CLI.
- **Compatibility:** programs run from the command line without options now hold these capabilities; `--restricted` restores the previous behavior. An initial module that declares a top-level slot with one of these names must rename it or run with `--restricted`.

## [0.1.537] - 2026-12-24

### D299-C — Cooperative suspension of host-initiated RootActor entries

- `concurrency/FUTURES_AND_TASKS.md` §29, "Suspendible host-initiated RootActor entries" (HOST-FUT-1): rule 7 now makes a suspended entry retain exclusive custody of host entry while releasing execution exclusivity of its suspended guest segment only, so other eligible segments of the same RootActor, including the producer of the observed Future, may execute serially under the existing weak-fairness rules. Actor-local state may change between suspension and resumption. Rule 9 drops the exclusion of same-RootActor tasks and keeps the absence of an implicit Task and the root asynchronous scope; the illustrative case is updated. Rules 1–6 and 8 are unchanged.
- The persistent CLI REPL subsection of §29 updates its comparison with HOST-FUT-1; REPL behavior is unchanged. Actor initialization suspension remains exclusive.
- `concurrency/ACTORS.md` §24C refers to that rule for work of the root asynchronous scope while an entry is suspended.
- **Compatibility:** embedded code can no longer assume that RootActor state is unchanged across a `value()` that suspends. Rejection of concurrent host entries and synchronous foreign callbacks are unchanged.

## [0.1.536] - 2026-12-24

### D308-B2 — Isolated parallel execution without guest thread creation

- `concurrency/PARALLEL_EXECUTION.md` adds §71.7D: in a Process whose host does not permit guest thread creation, `Closure.parallel(...)` executes the isolated computation within the submitting invocation and returns a fresh, already terminal Future. Input snapshot and synchronous `NonParallelValue` rejection are unchanged, failures remain the Future's outcome, nested P follows the same rule, and an actual suspension inside the computation follows D306-A. The caller cannot cancel the computation while it runs, and a computation that never terminates prevents the invocation from returning. Processes that permit guest threads are unaffected.
- `concurrency/FUTURES_AND_TASKS.md` §29 and `io/PROCESS_IO.md` §22 (Embedding network grant and thread policy) reference the new rule.

## [0.1.535] - 2026-12-23

### LIB036 — Shifted vertical selection, Ctrl accelerators and overlay inset

- `spec/io/TERMINAL.md` §1, §2.2 and §7.2: `editingKeys: true` additionally recognizes `shiftUp`, `shiftDown`, `shiftPageUp` and `shiftPageDown`; the new optional `controlKeys: false` argument, when `true`, reports the C0 controls of Ctrl+letter as `ctrlA` through `ctrlZ` except Ctrl+C, Ctrl+H, Ctrl+I, Ctrl+J and Ctrl+M, and disables terminal suspension and output flow control for the lifetime of the Screen.
- `spec/ui/WIDGETS.md` §3.9 and §14.6: MenuItem `key` admits the same Ctrl+letter names, with the precedence of the function keys.
- `spec/ui/WIDGETS.md` §14.8: modern titled overlays inset their content by one row below the title band and one column before the right border, omitted when the content minimum would not fit.
- `spec/ui/WIDGETS.md` §17.2 and §17.3: the shifted vertical keys extend the selection of a rich editor and are not consumed by a rich TextBox.

## [0.1.534] - 2026-12-20

### D306-A — Suspension in a Process without guest thread creation

- `concurrency/FUTURES_AND_TASKS.md` §29 adds "Suspension in a Process without guest thread creation": outside a host-initiated entry, an explicit suspension point that would actually suspend in a Process whose host does not permit guest thread creation honors pending cancellation first and otherwise signals a fresh standard `Error` before the suspension commits. No waiter, Task, thread or continuation is created, and the observed Future is unaffected. Already-terminal observations, host-initiated entries and runtime-internal waits are unaffected, and applicability is fixed by the host thread policy for the life of the Process. Whether a particular observation actually suspends still depends on the unspecified execution order of independent work, so such a program may complete under one conforming order and signal the Error under another.
- `concurrency/ACTORS.md` §5 and `io/PROCESS_IO.md` §22 (Embedding network grant and thread policy) reference the new rule.

## [0.1.533] - 2026-12-17

### D304-A — Explicit default and cancel Buttons for desktop overlays

- `spec/ui/WIDGETS.md` §14.1 and §14.8: `setOverlay` admits optional
  `defaultButton` and `cancelButton`, exact Button focus targets of the overlay
  content that replace the `accept`/`cancel` callbacks; Enter, Escape, title
  close and no-fit Escape activate them only while enabled and, when fitting,
  drawn; a designated cancel Button removes the fitting `Esc Cancel` text.

### D304-B — Label diagnostic severity

- `spec/ui/WIDGETS.md` §3.1 and §7.1: `Label(text, severity: null)` answers
  `severity()`/`setSeverity(value)` with exactly `null`, `"error"`, `"warning"`
  or `"info"`; plain draws an `Error: `, `Warning: ` or `Info: ` prefix measured
  whole; modern draws the text alone with red, yellow or cyan basic styles and
  declared extended styles.

### D304-C — Widget-owned enablement for Button and CheckBox

- `spec/ui/WIDGETS.md` §3.2, §3.4, §6.4 and §10.2: Button and CheckBox accept
  `enabled: true` and answer `enabled()`/`setEnabled(value)`; a disabled Button's
  `activate()` answers null; effective enablement combines the widget state with
  the regional presentation-local Button value; disabled Buttons and CheckBoxes
  are not focus targets and ignore Space, Enter and mouse; plain disabled
  CheckBox face `"![x] label!"`, modern disabled style.

### LIB035 — FileChooser location overflow keeps the location suffix

- `spec/ui/WIDGETS.md` §16.3: a clipped read-only FileChooser location keeps
  its whole `Location: ` caption, a leading ASCII tilde and the longest suffix
  of complete projected tokens that fits; clipped messages keep their leading
  tokens as before.

## [0.1.532] - 2026-12-16

### D303-C1-R2 — Managed terminal cursor, rich text editing and explicit activation

- `spec/io/TERMINAL.md`: `openControlling` adds `cursor` ("legacy" | "managed") and `editingKeys`; `present` adds a per-publication `cursor` descriptor (§4.3, new §4.5); optional native editing keys (§7.2); managed visibility and shape restoration (§9).
- `spec/ui/WIDGETS.md`: signatures of §1, §3.3, §3.14 and §14.1; `Editor.replaceRange` (§11); editable `EditorView` (§13); new §17 for the caret preference and `caret()` descriptors, rich TextBox and committed-entry history, prospective editing and `admitEdit`, FileChooser location and rich Name, explicit ListBox double-click and appearance feedback.
- `spec/ui/WIDGETS.md` §17 also fixes the double-click geometry and viewport revalidation, the reuse rule of committed-entry history validation and the meaning of the legacy chooser root caption.
- `spec/ui/WIDGETS.md` §17: owner-approved visual refinement removes the textual mode indicator and its reserved cells from single-line fields, including FileChooser Name; the managed caret conveys the edit mode and the multiline editor retains its status indicator.

## [0.1.531] - 2026-12-15

### D302-C1-R2-R1 — Reusable terminal widgets and modern presentation

- Extend `spec/ui/WIDGETS.md` with the ordinary ListBox, ComboBox, RadioGroup
  and Separator protocols, their frozen item snapshots, exact selection and
  callback contracts, measured geometry, keyboard and pointer behavior,
  visible-row scrolling, and exclusive provisional ComboBox popup custody.
  Admit the reusable roles in modal, regional and desktop presentations, and
  horizontal separators in menus without adding a public selection framework.
- Reconcile TextBox admission and presentation in `spec/ui/WIDGETS.md` with
  exact raw Strings, complete-grapheme editing and reversible display-only
  projection of controls, backslashes and unsupported text.
- Specify FileChooser in `spec/ui/WIDGETS.md` as the complete desktop overlay
  root, composed of five fixed ordinary controls and supplied with immutable
  direct-child observations by the caller. Define exact portable relative Path
  intent, canonical entry order, unavailable versus empty observations,
  snapshot-bound navigate and accept requests, argument-free cancellation,
  replacement and focus rules, and the absence of filesystem operations or
  acquired authority. Bound observations to 4096 entries and 1 MiB of UTF-8
  names, bound the Path payload to 1 MiB, and admit one additional final slash
  byte in Name for explicit navigation intent.
- Reconcile modern and plain appearance in `spec/ui/WIDGETS.md`: complete
  normal, focused, disabled, selected and armed styles; modern mnemonic
  accents and measured hints; grouped measured glyph families with coherent
  ASCII alternatives; opaque bounded shadows, titled overlays and eligible
  close controls; and the bounded automatic extended color-pair plan. Preserve
  explicit textual state markers in plain without guaranteeing that every
  modern state remains visually distinct under monochrome style collapse.
  Incorporate the visual-review refinements: separate modern field and label
  surfaces, no generated modern TextBox brackets, distinct Button faces,
  continuous overlay backgrounds, and compact Up/inset FileChooser footer
  geometry without changing plain layout or public protocols.
- Reconcile desktop composition, focus, event precedence and capture in
  `spec/ui/WIDGETS.md`, including overlay callback ownership, exclusive popup
  input, passive separator and shadow hits, compatible redraw preservation,
  stale snapshot and geometry retirement, and no click-through.
- Revise EditorView geometry in `spec/ui/WIDGETS.md`: share the final row
  between complete adaptive status and the horizontal track, retain logical
  horizontal scrolling when the track cannot fit, and allow a resize grip only
  at the eligible corner of a floating resizable desktop window. Preserve the
  independent editorOn contract and the existing Screen authority and custody.

## [0.1.530] - 2026-12-14

### D300-C1-R2 — Reusable borrowed terminal desktop

- Extend `spec/ui/WIDGETS.md` with additive semantic menus, windows, exact scrollbar ranges and EditorView admission, and the exact desktopOn operations, identity, geometry, event/capture, independent scrolling, keyboard focus and modal no-fit safety contracts. Preserve legacy role sets and public presentation behavior; Screen input remains owned by TERMINAL.
- Make the selected transactional geometry, exact holder/menu identity, tab close, submenu reachability, silent resize cancellation and overlay content-focus acceptance/restoration rules explicit.
- Add `spec/ui/WIDGETS.md` §14.9: the fixed private modern desktop surface policy over the existing Screen colors, whole-region surfaces, the shared modern scrollbar presentation and color-independent markers; plain, editorOn and modal presentations are unchanged.
- Pending owner ratification: specify in §§14.3, 14.5 and 14.9 the continuous vertical tab separator, the desktop-wide confirmed manual list width with its admissible limits and adaptive fallback, its pointer and keyboard capture with contextual `beginResize()`, and its separator style and adjustment marker. The default width formula and its thirty-column admission threshold are unchanged.
- Reconcile D300 desktop surfaces with D301-C1-R1 in `spec/ui/WIDGETS.md` §§1, 7.9, 14.1 and 14.9: add the optional exact Boolean, complete automatic pair declarations, private extended surfaces and shared semantic editor rendering, preserving the existing basic default, plain presentation, geometry, custody and non-color state markers.

## [0.1.529] - 2026-12-14

### D301-C1-R1 — Bounded extended terminal Screen colors

- `spec/io/TERMINAL.md`: `Screen.put` foreground and background admit the nine
  basic colors, `color0`..`color255` (canonical decimal, `color0`..`color7`
  privately aliasing the basic colors) and lowercase `#rrggbb` RGB; ordinary
  String equality is unchanged and RGB stays distinct from palette indexes.
- `spec/io/TERMINAL.md`: `Screen.openControlling` gains
  `colorPairs: null`, a genuine Array of at most 256 two-color declarations,
  validated after `mouse` and `keys` and before exclusivity, authorization and
  acquisition, then canonicalized, deduplicated by first appearance and copied.
- `spec/io/TERMINAL.md`: acquisition keeps the 80 D284 basic initializations,
  then prepares declared foregrounds over default and declared pairs with
  physical reuse, no retries or recycling, at most 512 additional attempts and
  593 identities; nominal palette quantization, reserved direct-RGB index
  prefixes, conservative basic fallback for unknown profiles, and the bounded
  rendition precedence for undeclared combinations. Optional pair rejection is
  a representation limit, never an Error; no new Screen operation is added.
- `spec/ui/WIDGETS.md`: every `std:ui/terminal` presenter gains
  `extendedColors: false`; the new `colorPairs(appearance: "modern")` export
  answers the frozen declarations of the extended initial styles; owned
  presenters acquire with that plan only for modern extended presentation;
  borrowed presenters never renegotiate the caller's Screen; the extended
  editor keeps projection, viewport and reverse decorations unchanged.

## [0.1.528] - 2026-12-14

### D300-C1-R2 — Terminal Screen drag input and desktop keys

- `io/TERMINAL.md` §2.2: `openControlling` additionally admits `mouse: "drag"` (elementary mouse input plus identified button-motion reports) and `keys: "desktop"` (editing keys plus native function keys and BackTab); the two arguments are independent and validated before native acquisition or authorization; unsupported drag capture signals `"unsupported"` and is never silently downgraded.
- `io/TERMINAL.md` §7.2: desktop key names `f1` through `f12` and `backTab` for exactly the native-recognized keys; no other function key, modified identity, raw decoding or modifier inference.
- `io/TERMINAL.md` §7.5: `"drag"` mouse action in the existing frozen eight-slot record, only for identified left, middle and right buttons and without inferred gesture state; SGR backend removes only modifier bits 4, 8 and 16 and admits M-final motion codes 32, 33 and 34 only under the drag profile, rejecting code 35, m-final motion, wheel motion and unknown combinations.
- `io/TERMINAL.md` §4.3, §9: close and failed-acquisition cleanup deactivate the explicitly selected button-motion profile once before the remaining restoration; an uncertain deactivation is a terminal-restoration failure; a presentation that leaves drag reporting uncertain makes later `nextEvent` signal `"input"`.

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
