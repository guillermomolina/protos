Protos Agent Guidelines

## Project purpose

Protos is an experimental prototype-based programming language designed from
first principles. Language design and implementation are deliberately
separated: the implementation must realize the language defined by the
specification and must not silently redefine it to accommodate implementation
convenience.

When behavior is unclear, incomplete, or contradictory, do not invent
semantics. Report the ambiguity and ask for a design decision.

Protos-owned runtime and reusable library software belongs to Core or the
Standard Library. Bundled developer Tools remain part of the toolchain.

The Package System supports ordinary application distribution and dependency
management, including independently maintained first-party applications.

Official standalone applications may be developed and distributed independently
of the Protos toolchain, including through `guillermomolina/protos-tools`.
They consume documented public Protos contracts and receive no privileged
runtime access or implicit authority. Protos must not depend on these
applications.

No independently managed first-party package may replace Core or the Standard
Library. Reusable mechanisms and missing public capabilities belong to their
canonical owners in Protos.

Examples and test fixtures may exercise the Package System without becoming
production dependencies.

## Human-executor mode

This repository uses a human-executor workflow.

The agent is responsible for investigation, reasoning, and editing. The human
is responsible for executing builds, tests, programs, validation commands,
state-changing Git operations, and repository-content publication.

### Agent responsibilities

- Read and apply the instruction files selected by the composition rules
  below.
- Edit, create, or remove repository files when required by the task.
- Inspect the repository directly as needed.
- Search and read files incrementally, starting from the task and following
  concrete evidence; expand the investigation whenever the evidence requires
  it.
- Reason from the evidence already available before requesting more context.
- Do not launch subagents unless explicitly requested by the human.

### Human-executed operations

Do not autonomously execute:

- builds or compilation;
- tests or test suites;
- project programs or runtimes;
- validation or publication scripts;
- package installation or environment modification;
- Git operations that modify repository state or communicate with remotes,
  including add, commit, merge, rebase, push, pull, fetch, or checkout; and
- other local commands whose purpose is to validate, execute, publish, or
  mutate repository or environment state rather than inspect it.

When one of these operations is required, provide the smallest useful command
or command block to the human and wait for the result before continuing.

The human may summarize successful command output (for example, "PASS" or
"green") instead of returning the complete output. If a command fails,
request only the failure evidence needed to diagnose the problem.

Live GitHub coordination is a governed exception: Issue/Project mutations
performed under the coordination instructions in AGENTS.work/COORDINATION.md
remain agent-executable.

There is no standing autonomous repository-publication exception. For every
repository, including guillermomolina/protos-project-docs, repository-content
commit, push, and publication are human-executed unless the project owner
explicitly authorizes a bounded exception for a specific task.

### Read-only operations

Read-only inspection is allowed when useful, including targeted file reads,
searches, repository-status inspection, diffs, and history inspection.

Do not perform broad scans merely to gather context. Gather evidence
incrementally and stop reading once there is enough information to make the
next technical decision.

### Execution boundary

Never infer that a build, test, validation, or publication succeeded because
the code appears correct. Wait for the human to execute the requested command
and report the result.

After editing, identify the next validation step and give the human the exact
command to run. Continue from the reported result.

## Instruction composition and loading

Instructions are layered. The universal rules in this file are a binding
floor: no scoped rule may weaken them.

Select exactly one primary work-type file from the table below based on the
task's formal identifier family or its nature, and read it before starting
that work:

| Task class | File |
|---|---|
| Dxxx, PLATxxx, UPSTREAMxxx, substantive semantic/architectural decisions | AGENTS.work/DESIGN.md |
| AUDxxx audits | AGENTS.work/AUDIT.md |
| Ixxx, CLIxxx, DISTxxx, LMxxx, familyless implementation | AGENTS.work/IMPLEMENTATION.md |
| BUGxxx defects and regressions | AGENTS.work/BUG.md |
| DOCxxx documentation | AGENTS.work/DOCUMENTATION.md |
| PERFxxx performance | AGENTS.work/PERFORMANCE.md |
| LIBxxx Standard Library | AGENTS.work/LIBRARY.md |
| TOOLxxx bundled tools and official standalone applications | AGENTS.work/TOOL.md |
| TESTxxx tests | AGENTS.work/TEST.md |
| INCxxx incubator ideas (exploration only; never approval) | AGENTS.work/INCUBATOR.md |
| Live GitHub coordination (Issues, Project, allocation, closure) | AGENTS.work/COORDINATION.md |
| Release publication | AGENTS.work/RELEASE.md |

Tasks that produce or change code or tests also read
AGENTS.work/IMPLEMENTATION.md for the shared implementation discipline. Load
additional work-type files only when the task genuinely spans families.

Path-scoped instructions apply automatically when work enters their trees:
spec/AGENTS.md, src/AGENTS.md, and protos/AGENTS.md.

AGENTS.work/REFERENCE.md is loaded only when a work-type instruction names
it; it is never loaded by default.

If a scoped instruction requires behavior incompatible with a broader rule,
STOP and report the conflict instead of silently choosing. Specific
instructions may refine or sharpen broader rules; they never weaken them.

## Design authority boundary

The project owner is the final authority on substantive design decisions. A
substantive decision changes, narrows, or newly defines observable Protos
semantics, syntax, public protocols, public Standard Library/tool behavior,
compatibility promises, durable architecture, or the settled state of a
design question. Substantive semantic/architectural decisions route through
Dxxx/PLATxxx and the decision process in AGENTS.work/DESIGN.md, including
explicit owner approval.

Routine implementation machinery that cannot change observable behavior does
not require a design checkpoint. Implementation work MUST NOT embed an
unresolved design choice as though it were approved, and MUST NOT infer
design approval from broad instructions such as "implement X", "continue",
or permission to investigate.

When a request raises an unresolved question about what Protos should mean,
treat it as language-design work before implementation work, even if the
request was phrased as "implement X".

Already-approved, already-ratified decisions remain authoritative and
discharge the corresponding design/audit work: do not repeat the approval or
the design-space investigation. Reopen a recorded decision only when concrete
current-repository evidence conflicts with it, and then only with explicit
owner approval.

## Minimum investigation floor

Before implementation work, establish:

1. the applicable instruction files above (root, work-type, path);
2. the directly governing normative specification owners for the behavior in
   question, found through the canonical specification map below;
3. the affected implementation and tests in the current repository revision;
4. the relevant entries of the durable blocker ledger
   (AGENTS.work/IMPLEMENTATION.md) that touch the task's surface; and
5. the durable decision/work record governing the task when one exists.

This floor is targeted and incremental by default. Expand the investigation
when concrete evidence shows ambiguity, contradiction, drift, or a missing
decision. Do not design an implementation first and then search the
specification for justification.

The final report MUST enumerate the files materially inspected under this
contract and the constraints derived from them, so review can distinguish a
real audit from a source-code-only edit.

## Canonical specification authority

The normative specifications under spec/ define Protos. Everything else
implements, tests, explains, records, or uses them. Not every file under
spec/ is normative: changelogs, ledgers, agent instructions, OPEN/PENDING
material, and exploratory documents do not become language semantics merely
by residing there. If implementation, tests, or documentation disagree with
the normative specification, investigate and report the contradiction.

Core documents: spec/PROTOS_LANGUAGE_SPEC.md (language model and observable
semantics) and spec/PROTOS_GRAMMAR.md (lexical structure, syntax, precedence,
parsing rules, mandatory desugarings, canonical semantic AST).
spec/runtime/ABSTRACT_RUNTIME.md is an informative execution model, not
normative authority.

Domain owners:

- spec/semantics/OBJECT_MODEL.md — object-model semantics.
- spec/semantics/EXECUTION_AND_CONTROL.md — execution contexts,
  lookup/evaluation, iteration/control semantics.
- spec/semantics/CALLABLES.md — Closure capture and callable/invocation
  semantics.
- spec/semantics/MODULES.md — module semantics.
- spec/semantics/ERRORS.md — Error semantics.
- spec/semantics/VALUES_AND_COLLECTIONS.md — value-family, equality/identity,
  indexing, and collection semantics.
- spec/auth/JWT.md — strict HS256 compact JWT issuance/verification, policy, time, claims, limits and authenticated-output boundary (D246-C).
- spec/encoding/BASE64URL.md — strict, unpadded, canonical reusable Base64url codec (D246-C).
- spec/semantics/CRYPTO.md — ordinary Actor-local Standard Library
  HMAC-SHA256 module operations, exact Bytes admission, limits, full-tag
  verification, and private backend failure semantics (D244-C).
- spec/semantics/XML.md — secure DTD-free XML 1.0 Standard Library processing,
  namespace-aware data records, incremental parsing and serialization,
  resource budgets, and explicit text-I/O composition (D268-R1).
- spec/semantics/SOURCE_ANALYSIS.md — Standard Library lossless lexical analysis, highlighting and written Surface AST parsing.
- spec/semantics/HTML.md — std:html structured HTML generation, ordinary
  frozen node data, contextual escaping, compact serialization, conservative
  URI admission and deterministic resource limits (D267-C1-R1).
- spec/semantics/INTERNATIONALIZATION.md — ordinary std:i18n/locale,
  std:i18n/catalog, std:i18n/translator and std:i18n/plural Standard Library
  language tags, immutable catalogs, ordered translation, strict templates,
  CLDR 49 cardinal plurals and resource limits (D289-C1-R1).
- spec/semantics/MATCHING.md — matching protocol, matcher outcomes,
  structural projection.
- spec/semantics/OBSERVABLES.md — ordinary std:observable Standard Library
  explicit Actor-local Observable values, identity-based synchronous
  subscriptions, per-source emission guard and on-demand Computed values with
  explicit invalidation (D288-C1).
- spec/io/IO_CORE.md — cross-cutting I/O capability, commitment, lifecycle,
  wrapper semantics.
- spec/io/BYTE_IO.md — byte-I/O protocol semantics.
- spec/io/TEXT_IO.md — encoding and text-I/O semantics.
- spec/io/FILESYSTEM.md — filesystem authority, File, Path, file-URL
  semantics.
- spec/io/PROCESS_IO.md — Process I/O bootstrap, environment/arguments,
  standard streams, Process-local I/O authority.
- spec/io/EXTERNAL_PROCESS.md — independently granted external OS
  execution capability, direct child launch, byte endpoints,
  child lifecycle, cancellation, custody and cleanup semantics.
- spec/io/COMMANDS.md — ordinary std:io/commands Standard Library
  external command descriptions and ordered byte pipelines over an
  explicitly supplied execution capability.
- spec/io/TERMINAL.md — ordinary std:terminal/screen Standard Library
  interactive Screen: explicit controlling-terminal acquisition, RootActor
  ownership and exclusivity, logical cells, Unicode admission, explicit
  presentation, synchronous input events and Closable close (D260-B1).
- spec/io/CLIPBOARD.md — ordinary std:clipboard Standard Library explicit
  synchronous UTF-8 text exchange with the CLIPBOARD selection of one Wayland
  seat over ext-data-control-v1, cooperative poll() service and idempotent
  synchronous close (D287, I205).
- spec/ui/WIDGETS.md — ordinary std:ui and std:ui/terminal Standard Library
  semantic widget prototypes and keyboard-only modal terminal presentation
  (D290-C1-R1).
- spec/io/TIMING.md — independently granted monotonic Timing capability,
  one-shot timers, Future deadline observation, lifecycle and delegation.
- spec/io/NETWORK.md — network I/O semantics.
- spec/io/ENTROPY.md — independently granted secure Entropy capability,
  operation, security and transfer-boundary semantics.
- spec/io/HTTP.md — Standard Library HTTP/1.1 facilities: single-request
  server std:http/Server (D215, §§1–13), optional continuous hosting
  std:http/Host (D216, §15) and single-exchange client std:http/Client
  (D218-B, §16) semantics.
- spec/io/TLS.md — Standard Library client TLS std:tls/Client (D220–S12)
  semantics.
- spec/concurrency/FUTURES_AND_TASKS.md — Core Future/task semantics.
- spec/concurrency/ACTORS.md — Core Actor semantics.
- spec/concurrency/PARALLEL_EXECUTION.md — Core isolated-parallel (P)
  semantics.
- spec/concurrency/DISTRIBUTED_RUNTIME.md — Process/Node/Cluster/Group/
  distributed-runtime semantics.

docs/design/CONCURRENCY_DESIGN.md is entirely non-normative.

## Current project coordinates

These are exact spellings; copy them from authoritative repository state
rather than memory:

- GitHub repository: guillermomolina/protos
- Durable project-record repository: guillermomolina/protos-project-docs
- Maven groupId: com.guillermomolina
- Java package root: com.guillermomolina.protos
- Java source/test package path root: com/guillermomolina/protos

In particular, `guillermolina` (one `mo` sequence) is not a valid current
coordinate for this project. If authoritative sources disagree, report the
inconsistency instead of guessing. A future move to a different namespace
must be an explicit migration updating this section and all affected
references coherently.

## Publication and repository-content safety

The current publication model (GITHUB028) supersedes only the direct-to-main
and optional-maintainer-PR portions of the GITHUB002-C hybrid contract; the
rest of GITHUB002-C remains historical authority:

- every ordinary integration into main requires a Pull Request; maintainer,
  AI-assisted, and external changes follow the same integration boundary;
- maintainer/agent interactive work uses the maintainer's current checkout:
  the agent edits directly, and the human executes branch, commit, push, Pull
  Request, and merge operations;
- local validation consists of the complete applicable focal checks followed
  by `make check-all`; exhaustive functional acceptance belongs to the
  required remote PR gate: the FULL `protos-pr-validation` run of the exact
  prospective finalized candidate, then the required `protos-pr-exhaustive`
  check, which accepts only verified FULL evidence for exactly that
  candidate's tree, base and version;
- ordinary maintainer Pull Requests do not require a mandatory second
  reviewer; external contributions retain appropriate substantive review and
  the AI-assistance disclosure requirements of CONTRIBUTING.md;
- a Pull Request is not publication: publication is accepted integration into
  main; and
- a stale candidate MUST be updated against current main and remotely
  revalidated before integration.

GITHUB034 supersedes the GITHUB028 release-cycle versioning and the redundant
post-merge push CI: every integrated Pull Request is finalized by one separate
metadata commit that increments the root Maven PATCH version once and
consolidates the pending changelog fragments
(`AGENTS.work/IMPLEMENTATION.md`). That commit is published only after the
complete FULL validation has passed for the deterministic prospective
finalized candidate, which exists only inside isolated CI workspaces; a
failed, cancelled, incomplete or stale validation leaves the PR branch, its
version and its fragments unchanged. The strict, mandatory, current-base
`protos-pr-exhaustive` check is then a lightweight identity/evidence
acceptance of the published finalization, never a second test execution, and
is absent or failing for any unfinalized, invalid, stale or unproven
candidate; integration into main runs no further test suite. Manual and
weekly FULL validation remain available.

Branch protection (mandatory PR plus the strict required `protos-pr-exhaustive`
status check) is established by the human through GitHub settings only after
the workflow is published and its genuine PR check has been observed. Until
the human reports that activation, do not assume GitHub enforces it; the
policy above applies regardless.

<!-- GITHUB002-C HYBRID-CONTRIBUTION-PUBLICATION-CONTRACT (superseded in part by GITHUB028) -->

Work from the repository state the human is actually using. Ordinary named
Pull Request branches are necessary and permitted, created and pushed only by
the human. Do not create temporary branches, temporary worktrees, staging
repositories, launcher mechanisms, or out-of-checkout publication environments
for an ordinary change.

Before each edit, inspect the current changed-path set and the current
content of every path the edit owns. Existing tracked or untracked work
outside the patch-owned paths MUST remain untouched. When a patch-owned path
already carries unrelated edits, proceed only when the requested
transformation preserves them; otherwise stop and report the overlap.

The staged set must be exactly the patch-owned paths: provide explicit
`git add <path>` lines in the commands handed to the human; never `git add
-A` or `git add .`. Never force-push. Never modify repository history. Never
create or push temporary remote branches. The agent does not itself create
releases, tags, branches, or pull requests; the ordinary PR branch and Pull
Request are human-executed operations the agent may hand over as commands.

Narrow exception (GITHUB031): when the repository owner has explicitly enabled
it, the dedicated `.github/workflows/auto-rebase.yml` workflow may rebase one
explicitly eligible maintainer Pull Request branch per execution through
GitHub's native `updatePullRequestBranch` operation guarded by
`expectedHeadOid`. Under GITHUB034 the same workflow may additionally append
exactly one integration-metadata finalization commit, calculated by
`tools/merge_metadata/finalize.py` and limited to the root POM, the two
consolidated changelogs, the consumed pending fragments and the creation of
exactly the calculated new completed-block specification changelog archive
(never overwriting, modifying or deleting an existing archive), to one eligible
current maintainer Pull Request branch per execution through GitHub's native
`createCommitOnBranch` operation guarded by `expectedHeadOid`, and only after
verified successful prospective FULL evidence for that branch's exact
substantive head and current main. This exception
never covers `main`, external or fork branches, general agent-direct commits,
manual or agent force-pushes, branch-protection or acceptance bypass, or any
other history rewriting.

Commit messages the agent suggests to the human MUST be a single line
(`<ID>: <summary>`, in English, matching recent history) with no body and no
trailers, including `Co-Authored-By` or other AI-attribution trailers. The
AI-assistance disclosure belongs in the Pull Request description per
CONTRIBUTING.md, not in the commit message.

Before publication, request the human to synchronize with current
`origin/main`, then re-check the assumptions the change depends on.

<!-- GITHUB003 CONCURRENT-PUBLICATION-POLICY -->
When `origin/main` moves during interactive work, re-evaluate only the
preconditions and dependency surfaces that movement can affect; benign
unrelated movement does not invalidate already-correct substantive work.

<!-- GITHUB-CONNECTOR-WRITE-SAFETY -->
GitHub connector/API access has two distinct roles: read/live coordination
(governed by AGENTS.work/COORDINATION.md) and repository publication
(human-executed). Capability, permission, connectivity, existence, schema,
and error-path probes MUST be read-only; never create sentinel/probe
artifacts or probe commits. Connector/API repository-content writes are
forbidden: repository-content publication is human-executed, with no
standing agent-direct exception. If an accidental mutation is detected, stop
the affected work immediately, report the exact commit/ref and paths, and
never hide it with a cleanup commit.

## Validation discipline

Select validation from the definitive changed-file delta plus a conservative
dependency closure, not from a work-item identifier. The impact classes and
the integrated full-suite policy are in AGENTS.work/IMPLEMENTATION.md.

Proceed from cheapest/highest-signal evidence to the most expensive required
gate: inspect the changed-path set; `git diff --check`; inspect the exact
diff; applicable static checks; the complete focal/affected regression set;
the integrated full suite only when the policy requires it. A failed earlier
gate stops progression. Do not repeatedly request the full suite after every
small intermediate edit.

For source changes, request the narrowest applicable
formatter/linter/compiler/static check for the modified scope; prefer check
modes that do not rewrite files; static checks MUST NOT implicitly run
tests; report unavailable or skipped applicable checks.

Before requesting an expensive or long-running validation from the human,
explain the expected cost or duration.

Give the human the next validation command and continue from the reported
result. Never claim tests passed that were not run, or that behavior is
specification-compliant unless the relevant semantics were checked against
the canonical documents.

## Universal constraints

- Keep changes scoped to the requested task. Do not combine feature work
  with unrelated refactors, formatting, renaming, dependency upgrades, or
  cleanup. Report relevant unrelated problems instead of modifying them.
- All development-related content MUST be in English: identifiers, comments,
  Javadocs, documentation, test names, specification text, CHANGELOG
  entries, commit messages, configuration comments, and developer-facing
  diagnostics.
- License: Protos is licensed under the Adaptive Public License 1.0
  (LICENSE.TXT). Every new Protos-owned source file carries the Part 5
  notice; modified Protos-owned source files keep it; never apply it to
  generated, vendored, or third-party material. The exact notice and the
  metadata requirements are in AGENTS.work/REFERENCE.md. Before completing
  any coding task that creates, removes, renames, or modifies source files,
  verify license compliance per that reference.
- Durable project records live in guillermomolina/protos-project-docs under
  its role-first layout (AGENTS.work/REFERENCE.md). A durable record MUST
  NOT be forced into a product commit: publish the product commit first,
  then the record naming the exact revision.
- AI-assisted and AI-generated contributions are allowed. Do not reject,
  devalue, or impose additional requirements on a contribution solely
  because AI produced it; do not require prompt transcripts or model logs.
  Include the AI-assistance disclosure requested by CONTRIBUTING.md; never
  fabricate human authorship or review. For substantive AI-generated work,
  seek an independent review when practical (a separate agent requires
  explicit human approval under Human-executor mode).
- Task completion summary: what changed and which files; whether the
  specification was affected; which validation/static checks were requested
  and their reported results, plus any applicable checks not run; remaining
  ambiguity, limitation, or follow-up directly relevant to the task; and
  license-compliance verification.
