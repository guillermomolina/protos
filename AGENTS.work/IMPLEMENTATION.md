# Protos implementation work 

These instructions apply to `Ixxx`, `CLIxxx`, `DISTxxx`, `LMxxx`, and 
familyless implementation work, and to the shared implementation discipline 
of every task that changes code or tests (`BUG`, `LIB`, `TOOL`, `PERF`, and 
`TEST` work reads this file too). 

Role: implement faithfully what the specification and the ratified decisions 
define. A ratified `Dxxx`/`PLATxxx` record is authoritative for the work that 
consumes it: read the record, then inspect the directly governing normative 
owners (canonical map in the repository-root AGENTS.md) and the affected 
implementation and tests. Do not repeat the design-space investigation. 
Expand only when concrete current-repository evidence conflicts with the 
record; then report the conflict explicitly. 

Reasoning order: applicable instruction files → durable decision/work record 
when one governs → governing specification sections → affected implementation 
and tests → derive constraints → implement. Do not design an implementation 
first and then search the specification for justification. 

Before implementation work, review the relevant entries of the durable 
blocker ledger (section below) against the current normative specification on 
the current `main` branch of `guillermomolina/protos`. 

Durable project records follow the DOC002 role-first path policy in 
`AGENTS.work/REFERENCE.md`. 

## Cost-aware task decomposition 

After the required audit and before implementation, assess whether the requested 
work is too large, costly, risky, or uncertain to implement safely as one 
monolithic change. When coherent independent boundaries exist, prefer a sequence 
of smaller implementation slices over one oversized patch. 

This assessment is continuous, not a one-time pre-implementation gate. If work 
that initially looked bounded becomes materially costly, slow, context-heavy, 
failure-prone, or repeatedly requires broadening the patch or reworking the same 
surface, the agent MUST stop expanding the current slice and automatically 
subdivide the remaining work before continuing whenever independently valid 
boundaries exist. Do not wait until an oversized patch, harness, or validation 
cycle has already become difficult to reason about. 

Automatic decomposition of already-approved implementation work does not require 
user approval when it preserves the requested parent outcome, approved 
semantics, priorities, and dependency order. The agent should choose the 
smallest useful next slice, complete and publish that slice under the ordinary 
validation/publication rules, then re-audit current `origin/main` before the next 
slice. 

Ask the user before decomposition only when the proposed split would itself make 
or expose a substantive design choice, alter the requested outcome or priority, 
require an independently invalid intermediate state, or leave multiple materially 
different dependency orders whose choice has project-level consequences. Cost or 
agent difficulty alone is not a reason to return the decomposition decision to 
the user. 

Signals that decomposition is appropriate include, without being mechanical 
thresholds: 

- several independently meaningful behaviors, subsystems, or semantic owners 
would change at once; 
- the expected diff or validation surface is large enough that failures would be 
difficult to localize; 
- one part can establish a prerequisite or invariant that later parts can build 
on independently; 
- a monolithic change would create an unnecessarily long validation/publication 
cycle or large exposure to concurrent `origin/main` movement; 
- implementation uncertainty is concentrated in separable areas; 
- available environment, tool, memory, context, or execution constraints make a 
smaller validated unit materially safer to complete. 

Decomposition is an implementation strategy, **not a reduction of the requested 
outcome**. If the user asks to implement or close a parent item completely, the 
parent remains open until every slice required for that outcome is implemented, 
validated, and published. Completing one convenient slice is not evidence that 
the parent task is complete. 

A good slice SHOULD: 

- have one narrow, explainable objective; 
- state its prerequisites and the invariants it establishes for later slices; 
- be independently reviewable and validatable; 
- leave the repository in a coherent, buildable/publishable state under the 
adaptive validation policy; 
- avoid temporary observable semantics that will immediately be replaced by a 
later slice; 
- minimize overlap with unrelated files and concurrent work; 
- make failure or rollback attributable to that slice rather than to a large 
mixed change. 

Order slices by real dependency. Prefer foundational representation or internal 
mechanism before behavior that depends on it, and behavior before final 
cross-slice closure/conformance. Do not create a dependency merely to force a 
preferred order when two slices can progress independently. 

Do not create a new formal project work item or GitHub sub-issue merely because 
an informal task was decomposed. A sub-item deserves independent GitHub tracking 
when it has durable project identity: for example, it can be blocked, assigned, 
reviewed, validated, or completed independently. Cost-driven micro-decomposition, 
diagnostic attempts, launcher revisions, and other execution-only splits remain 
inside the parent Issue/checklist, local plan, or publication report. When an 
already-formal family uses slice suffixes (for example `Ixxx-A` or `LIBxxx-B`), 
preserve that identifier in the owning durable record and GitHub tracking only 
when the slice meets this independent-identity criterion. 

When such an independently tracked child Issue is created, its native GitHub 
parent relationship MUST also be established under the **Native GitHub Issue 
hierarchy** rule in `AGENTS.work/COORDINATION.md`; a textual parent note alone is 
not sufficient. 

Before starting each subsequent slice, request a fetch and inspect the current 
`origin/main` and re-check the assumptions that slice depends on. A previously 
published slice is historical evidence, not permission to assume that unrelated 
concurrent changes have not altered the implementation surface. 

For an explicitly requested complete implementation in an automated workflow, 
agents SHOULD continue through the derived slices until the parent outcome is 
closed, unless a genuine normative blocker, environment limitation, failed 
validation, publication conflict, or user-requested stopping point prevents 
further progress. Do not ask the user to choose among obvious implementation 
slices when the dependency order can be derived from the audited repository. 

When the workflow requires the maintainer to execute commands manually, provide 
one safe bounded slice at a time. After the maintainer reports successful 
publication, continue from the new `origin/main` with the next required slice 
without reopening design decisions that were already closed, unless current 
repository evidence invalidates them. 

Do not decompose a change when the semantics or repository invariants require it 
to be atomic, when no independently valid intermediate state exists, or when the 
coordination/ledger overhead of slicing would exceed the risk it removes. In 
that case, keep the change atomic and explain the reason in the implementation 
plan/report. 

## Search, do not guess the relevant documents 

Actively search documentation and specification using the concepts, symbols, 
operations, issue identifiers, dependencies, and cross-references relevant to 
the task. 

Files or search terms named in a task are minimum hints, not an exhaustive 
scope. Do not assume that the document directly associated with an 
implementation item contains every applicable requirement. Follow relevant 
cross-references. 

Historical information supplied in a prompt, previous conversation, blocker, 
ledger, or earlier implementation report is context only until verified against 
the current repository revision. 

## Specification and documentation disagreements 

Apply the normative authority and document responsibilities defined in the 
repository-root AGENTS.md and in the applicable `spec/AGENTS.md`. 

If documentation, specification, tests, and implementation appear to disagree: 

- identify the exact files and relevant clauses; 
- determine which source owns the behavior; 
- report any genuine contradiction; 
- do not silently choose the implementation or invent semantics. 

Implementation difficulty is not a normative gap. Declare a normative blocker 
only when the applicable normative material leaves an observable semantic 
choice genuinely unresolved. 

## Patch-authoring environments 

Lack of a local checkout, Maven, or other build tooling in the agent environment 
does not waive the repository/specification audit when repository contents are 
available through another read-capable mechanism. 

Repository-content publication follows the publication and repository-content 
safety rules in the repository-root AGENTS.md. Lack of local tooling MUST NOT be 
used to invent a different publication path. 

## Interactive validation handoff 

Validation proceeds from cheapest/highest-signal evidence to the most expensive 
required gate: 

1. inspect the changed-path set; 
2. run `git diff --check`; 
3. inspect the exact diff; 
4. run applicable static/style/compile checks; 
5. run the complete focal/affected regression set; and 
6. complete the final local gate and required remote integration validation
   according to the policy below.

<!-- GITHUB028 LOCAL-EVIDENCE-AND-REMOTE-ACCEPTANCE -->
For ordinary Pull Request development (the integration boundary defined in
`AGENTS.md`), local evidence and remote integration acceptance are distinct:

- local evidence is the applicable static checks and the complete focal/affected
regression set, followed by a final local `make check-all` on the definitive
candidate; and
- integration acceptance is the complete remote `FULL` validation of the Pull
Request's prospective finalized candidate (the `protos-pr-validation` check),
followed, after publication of the metadata commit, by the lightweight
required `protos-pr-exhaustive` acceptance before merge.

Under GITHUB034 the remote FULL validation runs exactly once, before any
metadata is published: every lane tests the deterministic prospective
finalization commit of the unfinalized substantive head against its exact
base, materialized only inside isolated CI workspaces. Only after that
evidence is verified is the real metadata commit published; its required
`protos-pr-exhaustive` acceptance is an identity/evidence verification, not a
second test execution, and integration into `main` triggers no further test
suite.

Do not request local `make test` or `make test-all` merely to duplicate that
mandatory remote gate. Those targets keep their definitions and remain available
for explicit diagnostics, controlled investigations, and other authorized uses.

Agents MUST NOT repeatedly request the integrated full suite after every small 
intermediate edit. A failed earlier gate stops progression to a more expensive 
gate. Intermediate focal evidence accumulates, but it does not discharge a final 
full-suite obligation when the owning top-level closure requires one. 

The agent SHOULD provide the next validation commands directly in chat and 
interpret the maintainer's returned output before advancing to the next 
publication-sensitive step. 

## Implementation blockers 

`guillermomolina/protos-project-docs\:docs/project/registries/IMPLEMENTATION_BLOCKERS.md` 
is the durable project-record ledger for implementation work that cannot proceed 
without unresolved normative semantics. It records implementation state only; 
it is not part of the Protos specification. 

When implementation work reaches a semantic dependency that is not normatively 
closed or otherwise precise enough to implement without guessing: 

- do not invent the missing semantics; 
- do not block unrelated implementation work; 
- add or update a blocker in 
`guillermomolina/protos-project-docs\:docs/project/registries/IMPLEMENTATION_BLOCKERS.md`; 
- give the blocker a stable identifier; 
- identify the blocked implementation area; 
- state the exact normative dependency; 
- identify the specification documents or sections that own the decision; 
- state an objective, verifiable unblock condition; 
- record what implementation work may safely continue independently. 

A blocker must be based on a normative condition, not on a predicted revision, 
commit SHA, implementation strategy, agent-specific memory, or expected wording 
of a future specification change. 

Before beginning implementation work, inspect 
`guillermomolina/protos-project-docs\:docs/project/registries/IMPLEMENTATION_BLOCKERS.md`. 
Re-check every relevant `BLOCKED` or `READY` entry against the current normative 
specification on the current `main` branch of `guillermomolina/protos`. 
Never rely on the specification state that existed when the blocker was 
recorded. 

If a `BLOCKED` entry's unblock condition is now satisfied, mark it `READY`, 
re-audit the affected semantics against the current specification, and resume 
the work when it is within the current task or when no higher-priority 
independent work takes precedence. 

When the blocked implementation is completed, superseded, or no longer 
applicable, mark the entry `CLOSED` and briefly record why. Do not delete closed 
entries merely to hide project history. 

## Compatibility 

During language version "0.1", the design may evolve, but implementation changes must still follow the current speci

Do not preserve accidental implementation behavior when it contradicts the specification. 

Conversely, do not introduce a breaking semantic change merely to simplify existing code. 

If existing implementation behavior and the current specification disagree, the specification wins unless the user e

Clearly report compatibility consequences when changing already implemented behavior. 

## Test execution 

Validation scope comes from the definitive changed-file delta plus a conservative 
dependency closure, not from a work-item identifier. Tests are evidence for 
executable behavior, not a ritual for every repository edit. 

Classify the final candidate by impact: 

- **Executable/test impact** — production/distributable source, executable test 
infrastructure, build/generation/packaging/runtime configuration, or another 
change capable of altering executable behavior. Run the complete affected test 
set and the broader gate selected by the policy below. 
- **Specification-only** — run applicable specification governance, 
consistency/changelog/static checks and any focused executable guard that 
consumes the changed artifact. Normative text alone does not require the full 
executable suite. 
- **Documentation/governance-only** — run applicable formatting, integrity, 
link, governance, or other static checks plus any focused guard that directly 
consumes the changed artifact. Unrelated executable suites are not required. 
- **Mixed** — use the strongest applicable class; adding documentation or 
changelog changes never weakens executable-impact requirements. 

Do not classify by extension alone: build files, generators, packaging scripts, 
or runtime configuration may have executable impact. 

\<!-- PERF005-B2 IMPACT-AWARE-TOOL-VALIDATION --> 
### Impact-aware validation and integrated full-suite discipline 

`scripts/validation_impact.py` is the deterministic fail-closed selector for 
publication deltas, and `scripts/publication_validation.py` validates an 
immutable candidate using that selection. Use their result when deterministic 
commit-range evidence is useful; do not duplicate or second-guess their path 
mapping in ad-hoc prose. 

The governing invariants are: 

- focused validation means the complete demonstrated affected set, not one 
convenient regression; 
- ordinary recognized language/runtime/compiler changes require complete core,
Java and foreign-provider coverage, with complete affected library coverage when
conservative dependencies identify it;
- Test Tool selection/discovery, shared test infrastructure, ambiguous cross-boundary
impact, unknown executable-impact paths and explicit exhaustive requests require
`FULL`; distribution preparation and publication do not invoke functional validation
(see AGENTS.work/RELEASE.md);
- bounded Package Tool intermediate deltas may retain their justified Tool-local
profile; top-level closure requires complete affected coverage;
- `FULL` always means exhaustive functional coverage. Top-level closure alone does
not require unrelated Standard Library corpora for a recognized core-only change.

Repository functional entry points are:

- `make test`: ordinary integrated Java/JUnit, core/non-library Protos and foreign
provider validation, preparing the packaged Protos artifact once.
- `make test-protos`: core and non-library Protos validation.
- `make test-protos-libs`: complete registered Standard Library validation.
- `make test-protos-lib LIB=...`: one canonical library owner, or an explicitly
supported unambiguous family, including its complete registered corpus.
- `make test-all`: exhaustive integrated Java, Protos and foreign-provider validation.
- `make check-all`: existing `make check` controls followed by `make test-smoke`.
- `make test-smoke`: fast local feedback using the bounded Java smoke selection
and the complete unsharded core/non-library Protos suite.
- `make test-java-smoke`: bounded selection of existing Java/JUnit methods.
- `make test-java-core`: complete ordinary Core Java/JUnit coverage, preserving
the serial-only lane.
- `make test-java-libs`: complete ordinary Standard Library Java/JUnit coverage.

`CORE` identifies ordinary integrated validation; `SELECTIVE` adds all libraries in
the conservative affected dependency closure. A library outside that closure is
`NOT SELECTED`, never passed. `make test-all` is the canonical `FULL` command.
Unrestricted `mvn test` is not the canonical integrated command. Existing Java
parallel/serial, Native Image and compilerability obligations remain independent;
`check-truffle-compilation` remains an explicit audit, never an implicit functional gate.

The adaptive selector continues to govern local and non-PR callers (manual and
scheduled runs; GITHUB034 removed ordinary post-merge push validation). Its impact-aware profiles never weaken the mandatory
exhaustive remote PR gate: every `pull_request` execution selects `FULL`, and the
aggregate independently rejects non-`FULL` evidence for Pull Requests. For
ordinary PR development, the integrated validation an impact profile would
otherwise require locally is discharged by that remote gate, not by a local
`make test`/`make test-all`.

Follow **Interactive validation handoff** from cheapest evidence to required
integrated validation. Accumulate focal evidence and do not repeatedly request
expensive gates after each intermediate edit. Pay for the final required gate
after the definitive delta and dependency closure are stable.
`make test-smoke`, `make test-java-smoke`, `make test-java-core` and
`make test-java-libs` MAY provide early focused feedback before paying for the
integrated validation required by the definitive affected scope; they never
replace or waive it.

Expensive validation belongs to exact candidate bytes and relevant dependency 
state. A pure credential/network/push retry does not invalidate already-passing 
validation; changed candidate bytes or relevant dependencies require 
reassessment. 

Validation reporting SHOULD identify the selected impact/profile, affected test 
set, applicable PASS/FAIL evidence, skipped/deferred broader validation, and the 
top-level item that owns any deferred full-suite obligation. 

\<!-- PERF005-C RETIREMENT-CONDITION --> 
The impact-routing policy is independent of its execution mechanism. A future 
official Test Tool path may replace current host-side execution only if it 
preserves deterministic affected-set selection, failure propagation, required 
isolation, complete integrated validation, fail-closed unknown-state handling, 
and auditable evidence. 

## Static verification 

For source changes, request the narrowest applicable formatter/linter/compiler/static 
check for the modified scope unless unavailable or disproportionately expensive. 
Prefer check modes that do not rewrite files or trigger unrelated build phases. 

Static verification MUST NOT implicitly run tests when tests are not part of the 
selected gate. Formatting/check tooling MUST NOT introduce unrelated changes. 
Report unavailable or skipped applicable checks rather than claiming a clean 
result. 

Do not add warning suppressions merely to make tooling pass. Use a narrowly 
scoped suppression only when the warning is genuinely inapplicable and the 
reason is defensible. 

## Experimental I190-A frontend bootstrap maintenance

I190-A is an experimental feasibility slice of the Protos-native compiler
frontend; it is not an accepted production frontend. Its test-scoped owner
(`src/test/java/.../execution/frontend/ProtosI190AFrontend*.java`) and the
human-executed launcher `scripts/i190-a.py` are the only entry points:

- `python3 scripts/i190-a.py generate --stage0 <exe>` regenerates the
checked-in `GeneratedFrontendSeed.java` with an explicitly selected
stage-zero executable and records the actual resolved artifact identity
(JAR and runtime plane, or Native executable) in
`target/i190-a/stage0-provenance.txt`. Never edit the seed by hand. The
generator inputs are private Standard Library implementation resources:
the inventory `protos/lib/source/internal/bootstrap/sources.txt`, the pure
emitter `protos/lib/source/internal/bootstrap/SeedEmitter.protos` and the
maintainer-only direct-file entry
`protos/lib/source/internal/GenerateBootstrapSeed.protos`, run from the
repository root by a stage-zero executable whose own Standard Library
provides `std:source/parser`. The candidate resolves only through the
existing Standard Library resolver (`std:source/parser`,
`std:source/lexer`, relative `std:` SOURCE identities); no package or
bundled-tool route is admitted.
- `python3 scripts/i190-a.py accept [--phase P ...]` runs the selected
phases: `focused` (bounded JVM regression, `ProtosI190AFrontendTest`, only
with `-Dprotos.i190a=true`), `exhaustive` (whole-inventory self-parse and
regeneration over one owner, plus the 18-process CoreRoot matrix), `native`
(implicit-Engine Native candidate), `jvm-poison` and `native-poison` (legacy
Java recognition disabled; the poisoned Native executable is built in
`target/i190-a/poison-native` and never replaces the ordinary probe).
`--native-probe` and `--native-poison-probe` reuse existing executables;
`--explicit-engine-diagnostic` adds explicit-Engine Native runs reported
separately as diagnostics.

Bounded regression versus exhaustive acceptance: the JUnit class holds only
bounded witnesses and shares one initialized owner wherever independent
ownership, initialization or termination is not itself under test; fresh
processes are used only where the process-wide Object root must be
unpublished, each with a bounded lifetime. Whole-inventory self-parse,
regeneration and the CoreRoot matrix are maintenance acceptance and MUST NOT
become ordinary Maven test-suite workloads.

Acceptance contract: a probe executable answers `contract` (without creating
an Engine, Context or Core) and Native phases, including supplied
executables, reject any executable whose contract differs before running.
Mandatory PASS witnesses count only when printed by the requested probe
case. Focused results are reported per testcase from a fresh Surefire report
(passed, failed, errored, skipped, missing, duplicate), independently of the
aggregate Maven exit, which separately fails the phase. The Native poison
image is linked from staged classes with
`native:compile-no-fork@build-i190-a-probe` into
`target/i190-a/poison-native`.

Cancellation witnesses must prove that the selected callback was reached, the
cancellation was issued and observed, the canceller did not fail, the owner is
`FAILED` with the `initialization cancelled` classification, Context closure is
confirmed and compiler-owned references are released; every wait is bounded.
Any other failure (missing resources, unexpected initialization error) never
satisfies a cancellation witness. Root cancellation additionally requires an
unfrozen root afterwards and its later ordinary publication.

Unresolved, not to be reported as passed or approved:

- ordinary (implicit-Engine) Native embedding fails to obtain the Truffle
internal resources; explicit-Engine Native success is diagnostic evidence
only, and combined acceptance cannot report unconditional PASS while this
witness fails;
- CoreRoot compatibility differences between baseline and candidate:
structurally changed `Object` behavior, missing CoreRoot publication state,
and malformed `Object` source acceptance. They are feasibility findings, not
authorized semantic changes; PLAT083 and I190-B own their resolution.

## Dependencies 

Avoid adding dependencies when the functionality is small and reasonably implementable within the project. 

Before adding a dependency, check whether the JDK, GraalVM/Truffle platform, or an existing project dependency alrea

Do not upgrade Java, GraalVM, Truffle, build tooling, parser libraries, or other foundational dependencies as part o

Keep GraalVM and Truffle versions deliberately pinned and compatible. 

Dependency changes that affect the language implementation architecture should be explained before they are made. 

## Source file size 

Keep hand-written source files focused and reasonably small. 

When a source file reaches approximately 600 lines, assess whether it contains separable responsibilities. 

Do not normally let a hand-written source file exceed 800 lines; split it into cohesive components before adding sub

These thresholds are guidelines rather than mechanical limits. 

Split by semantic or architectural responsibility, not into arbitrary numbered fragments. 

Existing oversized files do not have to be split for a small unrelated change. 

Generated files, vendored code, lock files, fixtures, and primarily declarative data are exempt. 

## Consistency and reuse 

Before implementing or changing a feature, inspect nearby code and comparable features to identify established proje

Prefer extending existing lexer, parser, AST, runtime, protocol, and Truffle abstractions over introducing parallel 

New work must fit the conventions of the layer being modified. 

Keep responsibilities clear between: 

- lexical analysis 
- parsing 
- semantic AST 
- semantic validation 
- runtime object model 
- invocation and dispatch 
- execution contexts 
- Truffle execution 
- standard protocols 
- host interoperability 

Do not move behavior between these layers merely for convenience if doing so obscures the semantic model. 

## Source-code documentation 

Documentation for new or materially changed code is proportional: explain what 
the code alone cannot. 

New or materially changed code MUST document: 

- public APIs and externally observable contracts where the code itself does 
not make the contract sufficiently clear; 
- non-obvious invariants, constraints, edge cases, and semantic assumptions; 
and 
- implementation decisions whose rationale would not be evident to a future 
maintainer. 

Do not add comments or documentation that merely restate self-explanatory 
code. Documentation must explain contracts, constraints, or rationale rather 
than narrate implementation syntax. 

## Implementation versioning and changelog 

GITHUB034 per-integration versioning supersedes the GITHUB028 release-cycle
versioning, which itself superseded the former per-commit policy. Historical
entries written under earlier policies remain unchanged, and the
consolidated changelog may lack sections for versions opened under GITHUB028.

The Maven project version on `main` is always one canonical
`MAJOR.MINOR.PATCH-SNAPSHOT`. Every successfully integrated ordinary Pull
Request increments the root PATCH component exactly once and adds exactly one
matching `## MAJOR.MINOR.PATCH` section to the root `CHANGELOG.md`. The
version changes only through:

- that per-integration finalization (`tools/merge_metadata/finalize.py`);
- the existing release-candidate transition `V-SNAPSHOT` → `V`, applied to the
candidate only (`AGENTS.work/RELEASE.md`); and
- an explicitly owner-approved major/minor transition migration.

Ordinary development MUST NOT modify `pom.xml` to advance the version, MUST
NOT reserve or predict future versions, and MUST NOT edit the root
`CHANGELOG.md`. Failed, stale, conflicting, cancelled or abandoned Pull
Requests consume no version on `main` and leave their own branch unchanged:
a prospective version calculated inside an isolated validation workspace is
not a published version, and the actual PR version, changelogs and pending
fragments change only after all required FULL validation has passed.

Every ordinary Pull Request, including documentation, governance,
specification, test and infrastructure-only Pull Requests, MUST add at least
one independent Markdown fragment under `changelog/pending/` describing its
notable changes in English (see `changelog/pending/README.md`):

- use a meaningful, unique file name ending in `.md`; a work identifier such
as `PERF059.md` or `LIB034-A.md` is convenient but not required, and
familyless changes choose any descriptive name;
- write the content a `CHANGELOG.md` entry would have; no front matter, dates,
SHAs or other metadata, and no `#`/`##` headings;
- one change may add one or several fragments; it never edits another
change's fragment or any shared index; and
- add the fragment together with the substantive change, normally in the
commit that introduces it.

Normative specification changes additionally use `spec/changelog/pending/`
(`spec/AGENTS.md`); the global specification revision stays independent.

Local development and local validation (complete applicable focal checks,
then `make check-all`) precede integration finalization. The lifecycle is:

1. develop the substantive PR with independent pending fragments, updating it
against current `main` when necessary;
2. the `CI` `classify` job calculates the prospective metadata without
publishing it, and every FULL lane validates exactly that deterministic
prospective commit (`protos-pr-validation`);
3. after verified successful FULL evidence for the exact base and substantive
head, and a recheck of `main`, the PR identity, its head and the queue,
finalization publishes one separate metadata commit appended after the
substantive commits;
4. the lightweight required `protos-pr-exhaustive` acceptance verifies that
the published commit is exactly the tested prospective transformation, and
only then may native Auto-merge integrate.

The human-executed preview/apply contract remains:

```sh
python3 tools/merge_metadata/finalize.py preview --base <main SHA> --head <PR head SHA>
python3 tools/merge_metadata/finalize.py apply --base <main SHA> --head <PR head SHA>
```

It calculates, from immutable Git objects only, the PATCH increment (every
other POM byte preserved), one new `CHANGELOG.md` section containing every
pending implementation fragment in bytewise file-name order, a new
specification revision only when normative fragments are pending, the
deterministic archiving of every completed hundred-revision specification
block (`spec/AGENTS.md`; archiving alone assigns no revision), and the
deletion of exactly the consumed fragments. Ordinary Pull Requests MUST NOT
modify, remove or create changelog archives under `changelog/` or
`spec/changelog/`; only the calculated archive addition of finalization may
create a new one. For eligible maintainer Pull
Requests the trusted coordinator in `.github/workflows/auto-rebase.yml`
appends this commit automatically, only after
`tools/merge_metadata/evidence.py` has verified successful prospective FULL
evidence for the exact current head and `main`; external and bootstrap Pull
Requests are finalized by the human with `apply` and an ordinary commit, which
may be pushed only after
`python3 tools/merge_metadata/evidence.py prospective --pr N --base <main SHA> --head <PR head SHA>`
succeeds. The required `protos-pr-exhaustive` check exists only as the
acceptance job of a validly finalized candidate; it is absent or failing for
an unfinalized, invalid, stale or unproven candidate. No metadata commit is
ever created on `main`, and integration into `main` runs no further test
suite.

### Implementation changelog archive discipline

The root `CHANGELOG.md` is the only live consolidated implementation
changelog. Consolidated sections are added there only by integration
finalization, never directly to archive files under `changelog/`. The
`changelog/pending/` directory holds transient fragments, not archives.

The `CHANGELOG-X.Y.md` files under `changelog/` are historical archives. They
MUST NOT be modified by ordinary implementation, bug-fix, library, tool, test,
performance, release, or documentation work. Editing an archived changelog requires an explicit
changelog-archive maintenance task whose purpose includes that historical edit.

The archive layout follows implementation version series:

- `CHANGELOG.md` contains the current implementation series;
- `changelog/CHANGELOG-0.2.md` contains the closed `0.2.x` series; and
- `changelog/CHANGELOG-0.1.md` contains the closed `0.1.x` series.

When an explicitly approved implementation major/minor transition closes the
current series, archive that closed series as a whole under
`changelog/CHANGELOG-X.Y.md` and leave the root `CHANGELOG.md` as the live file
for the new series. Do not move or rewrite historical entries as part of
unrelated work.

Because fragments are independent files, concurrent changes need no
changelog reconciliation during development: a change adds its fragment
together with its substantive delta, and only the single finalization commit
after successful FULL validation assigns the version and consolidates. An
update from a newer `main` after finalization requires recovery, fresh FULL
validation and a fresh finalization (`CONTRIBUTING.md`). The rules on unrelated dirty work and
explicit staging still apply.
