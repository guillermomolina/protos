# Contributing to Protos

Thank you for considering a contribution to Protos.

Protos is an experimental programming-language project. Contributions are
welcome across the language specification, reference implementation, standard
libraries, tools, tests, documentation, benchmarks, examples, and project
infrastructure.

The project cares about the quality and evidence behind a change, not about
whether every line was typed manually.

## Your first contribution — about 15 minutes

For a small, already-scoped Issue, you should not need to learn the project's
entire internal governance before opening a useful Pull Request. The normal
external-contributor path is:

1. **Fork and clone Protos.** Fork the repository on GitHub, then clone your fork
   and keep the main repository as `upstream`:

   ```sh
   git clone https://github.com/<your-user>/protos.git
   cd protos
   git remote add upstream https://github.com/protoslang/protos.git
   git fetch upstream
   ```

   If you already have a clone, just make sure you have the current
   `upstream/main` before branching.

2. **Use the devcontainer when convenient.** The repository includes a
   `.devcontainer/` environment so you can use the project's expected toolchain
   without recreating it manually. It is helpful, not a requirement for every
   documentation-only contribution.

3. **Pick a bounded Issue before doing broad implementation work.** A `Ready`
   Issue with no assignee is normally available; `good first issue` is the best
   starting point for a first contribution. Comment on the Issue if you need a
   maintainer to assign it to you.

4. **Create a narrow branch from current `upstream/main`:**

   ```sh
   git fetch upstream
   git switch -c issue-N-short-name upstream/main
   ```

5. **Read the authority that applies to your change, then make one narrow
   change.** The Issue acceptance criteria and the applicable `AGENTS.md` files
   tell you the operational constraints. If the change would alter language
   semantics, read the owning normative text under `spec/` first; if the desired
   behavior is unspecified or contradictory, stop and raise the design question
   instead of choosing semantics in the implementation.

6. **Add or update the right tests when behavior changes.** When observable
   behavior can be tested in Protos source, prefer Protos-owned conformance or
   regression coverage. Use Java tests for host/JVM machinery and boundaries
   that genuinely belong on the Java side.

7. **Validate according to impact.** For an executable contribution, run
   focused tests for the changed behavior and use the repository's canonical
   integrated scope (`make test` for ordinary coverage, `make test-all` for
   exhaustive coverage) required by
   the current repository policy. For a documentation-only contribution,
   inspect links and commands and run the applicable static/integrity checks;
   unrelated executable tests are not automatically required. In either case,
   inspect the final diff:

   ```sh
   git diff --check
   git diff --stat
   git diff
   ```

8. **Commit, push, and open the Pull Request using the repository template.**
   Explain what changed and what validation passed. Use `Closes #N` only when
   the PR fully satisfies that Issue. If AI materially produced or shaped the
   contribution, disclose that briefly; AI-assisted and fully AI-generated
   contributions are welcome. Prompt transcripts, token logs, and
   human-authored percentages are not required.

The ordinary local validation entry points remain `make test`, `make check`,
and `make test-native`. `make test` runs Java, core/non-library Protos and foreign
providers. Select a library with `make test-protos-lib LIB=toml`, all libraries
with `make test-protos-libs`, or exhaustive integrated coverage with `make test-all`.
`make check-all` combines the existing check controls and the fast `make test-smoke`
feedback gate. Each integrated traversal prepares the JVM package once: `make check`
packages it (or verifies the CI artifact), and the later consumers within the same
traversal (the Native analysis goals, the direct `surefire:test@default-test` smoke
run and the Protos Core suite) reuse it instead of re-entering the Maven lifecycle.
Standalone targets such as `make test-smoke`, `make test-java-smoke` and
`make check-native-runtime-compilation` keep their own preparation and never rely
on artifacts left by an earlier command. Separate Maven invocations still recompile
sources; this is not incremental compilation. The packaged Core resource
(`scripts/package-core-resources.xml`) is compared by content with `protos/lib`:
an identical published tree and metadata are reused untouched, and any difference,
missing or residual file regenerates them. Ordinary validation includes
local slow-test telemetry and reduced-contention confirmation. CI timing remains
advisory; test outcomes determine acceptance.

For fast local feedback during development, use:

```bash
make test-smoke
```

It runs a bounded selection of existing Java/JUnit smoke methods followed by the
complete core/non-library Protos suite. Combine it with complete focused tests for
the affected component. Java scope targets are also available:

```bash
make test-java-core
make test-java-libs
make test-java-smoke
```

`make test-java-core` and `make test-java-libs` cover complementary halves of the
ordinary Java suite. These targets provide early feedback only: smoke success does
not show that all Java tests or all Standard Library tests passed, and none of
these targets replaces the integrated acceptance evidence (`make test`,
`make test-all`, `make check`, `make check-all`, Native validation) that the
change's impact requires.

GitHub Actions runs independent `prepare`, `compilerability`, `java-parallel`,
`java-serial`, `protos-plan`, `protos-suite`, `protos-foreign`, and `native-image`
jobs followed by `aggregate`. Preparation compiles test classes without running them and publishes
a revision-bound Java selection plan. Four initial parallel Java partitions use
two JUnit class workers per runner. The six Makefile-owned serial classes run in
the separate serial lane. Native Image work is divided between two mandatory
jobs that both start after `prepare` and run independently:

- `compilerability` runs `make check-static` (every static and JVM-side
  compilerability control of `make check` except the standalone Native Image
  reachability analysis) and then `make test-native-tls-quick`, the complete
  Native TLS JUnit selection compiled into a test-only quick-build (`-Ob`)
  image.
- `native-image` runs `make test-native-ci`: one production O2 Native Image
  build that also prints GraalVM's official runtime compilation inventory,
  gated by the global blocklist/neverPartOfCompilation detector against that
  same build, followed by the complete native executable regression script.
  The standalone analysis runs only to collect diagnostics after a rejected
  build and never turns a failure into a pass.

Locally, `make check` and `make test-native` keep their full validation
contracts (including the standalone reachability analysis and the O2 Native
TLS JUnit image). Each Protos lane packages its own CLI:

```sh
make prepare-protos-tests
make test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=core PROTOS_TEST_SHARD_COUNT=2 PROTOS_TEST_SHARD_INDEX=1 PROTOS_TEST_JOBS=2
# On an independent worker, after the same preparation:
make test-protos-foreign
```

The Protos suite still runs through `bin/protos test`; the existing foreign
provider harness retains its FFM checks. The independent `protos-plan` job
packages the checkout and obtains an authoritative listing for each required
scope. The shared `scripts/validation_impact.py` selector binds requirements to the
candidate revision and the complete event delta. Unknown impact or unavailable
revision ranges require exhaustive coverage. Weekly and default manual runs are
exhaustive. Every run includes core; affected library owners and conservative
dependents add scoped matrix entries. Each required scope has a static shard
count from the workflow's top-level environment: two shards for `core`, six for
the complete Standard Library scope `libraries`, and four for each individually
selected `library:<owner>` scope. FULL validation therefore runs eight
`protos-suite` jobs (two Core and six complete-library jobs); selective
validation runs two Core jobs plus four jobs per selected library. Each runner
packages its own CLI for the same revision, obtains its own complete
authoritative listing and its shard listing with
`--list-cases --shard-count N --shard-run K` for its scope's count `N`, and
executes that shard with two workers. The scope-specific count is independent
of local worker admission (`PROTOS_TEST_JOBS`). Listing durations are logged as
`PROTOS_PLAN_LISTING_SECONDS`, `PROTOS_COMPLETE_LISTING_SECONDS` and
`PROTOS_SHARD_LISTING_SECONDS` for observation only: timings never influence
matrix generation, partition assignment, Case selection or acceptance.
`fail-fast: false` lets every shard finish when another fails. No
compiled target directories are transferred between runners. Ordinary local
`make test` remains unsharded unless shard controls are explicitly supplied.
Plans and results bind scope, revision, workers, ordered CaseRefs and digest.
Aggregation requires every selected scope and shard; unselected libraries are
reported as `NOT SELECTED`. The CI jobs do not additionally execute `make test`
or its Java/Protos aggregates.

To reproduce a Java partition locally:

```sh
make prepare-java-test-shards JAVA_TEST_SHARD_COUNT=4
make test-java-parallel JAVA_TEST_SHARD_COUNT=4 JAVA_TEST_SHARD_INDEX=1 JAVA_TEST_JOBS=2
```

`JAVA_TEST_SHARD_COUNT`, `JAVA_TEST_SHARD_INDEX`, and `JAVA_TEST_SHARD_DIR` control
planning and selection; `JAVA_TEST_JOBS` controls JUnit concurrency independently.
`PROTOS_TEST_JOBS` controls the existing Test Tool workers. CI defaults live in the
workflow's top-level environment (four Java partitions; Protos
`PROTOS_CORE_TEST_SHARD_COUNT=2`, `PROTOS_LIBRARIES_TEST_SHARD_COUNT=6` and
`PROTOS_LIBRARY_TEST_SHARD_COUNT=4`; and two workers per runner in each lane).
The selector writes the resulting per-scope `shardCounts` mapping into the
revision-bound requirements and each matrix entry; each Protos job binds its
entry's count to `PROTOS_TEST_SHARD_COUNT`. Protos count/index controls are
`PROTOS_TEST_SHARD_COUNT` and `PROTOS_TEST_SHARD_INDEX`; they are independent
of `PROTOS_TEST_JOBS`.
Changing that initial CI configuration also requires updating its toolchain
contract and regression fixtures.

Plans and exact class-path inclusion files live under `target/java-test-shards`.
They partition lexicographically sorted compiled fully qualified identities by
position modulo shard count; source filenames are not authoritative. Workers
reject stale inventories, revisions, plan digests, and inclusion files. Remove
an old dedicated report directory before repeating a partition invocation:
report directories must initially be empty. Distributed XML and `result.json`
live under `target/java-test-reports/parallel-<index>` or `serial`. The serial CI
lane uses `JAVA_SERIAL_REPORTS=target/java-test-reports/serial` and the prepared
plan. This is also the serial report default when the shard count exceeds one;
ordinary local serial execution keeps its existing report location.

Candidate selection coverage is distinct from observed execution coverage.
Surefire owns discovery and execution; a selected compiled candidate may have no
executable JUnit methods. XML evidence records executed invocations, nested class
ownership, actual skips, failures and errors separately. A missing report is
never a skip. Candidates without testcase evidence stay visible as unresolved
and block acceptance. Reconcile these against authoritative Surefire discovery
or an unpartitioned reference execution before claiming equivalent coverage;
there is no manually maintained helper exemption or automatic coverage waiver.

The always-running aggregate checks every required dependency and exactly one
revision/digest-bound result per Java partition plus serial evidence. Missing,
failed, cancelled, skipped, duplicated or inconsistent evidence fails acceptance.
For Protos, it independently receives the three configured scope counts,
requires the requirements `shardCounts` mapping to equal them exactly, and
requires exactly one successful result per expected shard of every required scope,
the same revision, complete ordered plan identity, shard count and worker
configuration. It validates the public `protos.test.cases/v1` listings, rejects
duplicate or overlapping CaseRefs, checks their complete union and ordered global
round-robin assignment, and reconciles the retained raw logs and process exit
status with exactly one terminal summary. Every shard must exit zero, report zero
failures, and pass exactly as many Cases as it listed; valid empty shards pass.
Missing, ambiguous or infrastructure-aborted summaries fail acceptance. CaseRefs
remain opaque, and only the Test Tool assigns execution membership. This evidence
establishes planned identity coverage and terminal completion quantity, not
independently observed per-Case successful identities. The Actions summary contains lane status, candidate coverage and invocation/skip
counts; raw XML, evidence and logs are available in revision-named `java-plan-*`,
`java-evidence-parallel-*`, `java-evidence-serial-*`, `protos-plan-*`,
`protos-evidence-suite-<index>-*`, and lane diagnostic artifacts. Java and Protos
coverage counts remain separate in the aggregate JSON and GitHub summary.
Reproduce a failed Protos shard on the same revision with the command above,
substituting the same scope, that scope's shard count and the shard index (for
example `PROTOS_REPOSITORY_TEST_SCOPE=libraries PROTOS_TEST_SHARD_COUNT=6
PROTOS_TEST_SHARD_INDEX=5`); use `PROTOS_TEST_JOBS=1` to investigate serially without
changing membership. Preserve its raw listings, log and exit-status evidence.
Each lane retains a 120-minute timeout and records elapsed time and runner
resources without adding a test-duration admission threshold.

The static 2/6/4 scope-specific configuration (GITHUB029) is a measured
optimization candidate, not a guarantee of equal execution duration across
shards or of an overall CI reduction. It replaced the initial uniform
four-shard/two-worker configuration, which was likewise not an
optimal-performance claim. Phase 1 main CI observed 339 seconds for the Protos suite, including
294 seconds of test execution, and 629 seconds for Native Image. Measure phase 2
after publication against those observations before claiming any reduction in
overall CI duration.

The Maven dependency cache is infrastructure, not validation. Every Maven job
restores it through `.github/actions/maven-cache-restore`, which computes the
key once, before validation, from the tracked POM paths and contents. Only a
successful `prepare` job saves the cache, in an explicit non-blocking step that
reuses that key; no post-job step recomputes it over a populated workspace. A
cache service failure therefore cannot turn successful repository tests into a
failed run, and it never masks a failed one: failure tolerance is confined to
the cache steps and `tools/verify_toolchain.py` rejects it anywhere else.

Artifact transfer is also infrastructure. Every artifact download in `CI` and
in the reusable interoperability workflow goes through
`.github/actions/download-artifact-retry`, which calls the official
`actions/download-artifact@v4` at most three times: immediately, after 5
seconds if the first attempt failed, and after another 15 seconds if both
earlier attempts failed. Every attempt uses the identical selection (exact
artifact IDs stay exact IDs; a name or pattern is never replaced by another
artifact, run or producer attempt) and downloads into its own private
staging directory under `RUNNER_TEMP`; only a complete successful attempt is
copied into the requested destination, so files left by a failed partial
attempt are never consumed, and nothing at the destination is ever removed.
The action fails when no attempt succeeds and starts no attempt after
cancellation. The official action exposes no reliable error classification,
so a permanent error (for example an expired or missing artifact) is also
tried three times before it fails. Only the transfer is retried: no build,
test, Native Image or coverage step is ever repeated, and every caller keeps
its mandatory verification (producer manifest digest, producer attempt and
revision binding, compiled-build restoration, aggregate coverage). Intermediate
failure tolerance exists only on the three download steps inside that action;
`tools/verify_toolchain.py` rejects a direct official download, any extra
selection input such as `run-id`, and tolerance anywhere else. The read-only
evidence verifier (`tools/merge_metadata/evidence.py`) retries its aggregate
ZIP transfer for the same immutable artifact ID with the same bounded
schedule, only for recognized transient connection errors and HTTP 408, 429,
500, 502, 503 and 504; digest, archive, JSON and identity failures are never
retried, and diagnostics redact URLs.

After publication, accept the runtime behavior once in GitHub Actions: on a
disposable branch, add a temporary `workflow_dispatch` workflow whose job
checks out the branch and calls the action with `artifact-ids: 1` (an ID that
cannot belong to the run). The step must fail after exactly three attempts,
logging the 5- and 15-second waits and `artifact download failed after 3
bounded attempts`, with nothing created at the destination. A second job that
uploads a small artifact and downloads it by its `artifact-id` output must
succeed on attempt 1 with identical contents. Cancel a third run during the
5-second wait and confirm that no further attempt starts. Delete the
temporary workflow and branch afterward; never publish it.

### Diagnostic CI

`CI` (`.github/workflows/tests.yml`) is the mandatory acceptance workflow; its
FULL lanes live in `.github/workflows/validation.yml`, which only `CI` calls.
`CI Diagnostics` (`.github/workflows/ci-diagnostics.yml`) is an isolated,
non-authoritative aid for reproducing individual CI problems. It never
aggregates, never claims repository coverage, never publishes anything and
never substitutes for `CI`. Its artifacts are named
`ci-diagnostics-<lane>-<revision>` (the Java shard lane adds its index).

GitHub offers manual `workflow_dispatch` only once a workflow exists on the
default branch. Before `CI Diagnostics` is published, push the same candidate
commit to the exact diagnostic branches instead; this needs no extra commits and
does not touch `main`:

```sh
git push origin HEAD:refs/heads/ci-validation
git push origin HEAD:refs/heads/ci-validation-http
git push origin HEAD:refs/heads/ci-validation-java-2
```

- `ci-validation` runs the cache lane: shared restore, dependency resolution,
  the ordinary explicit Maven save, and a small run-specific marker round trip
  (save, local removal, exact-key restore without fallback keys, content
  check) under a separate `protos-ci-diagnostic-roundtrip-` namespace. A
  successful cache action status is not proof of storage; the round trip
  verifies actual storage and retrieval. Cache errors fail this lane visibly.
- `ci-validation-http` repeats the HTTP root-actor failure test 20 times.
- `ci-validation-java-2` reruns the original concurrent Java shard 2 with its
  two JUnit workers. The focused HTTP lane does not establish equivalence with
  that shard.

No other branch, pull request or `main` push runs diagnostics. Once the workflow
is on the default branch, a manual dispatch selects one fixed `lane` (`cache`,
`prepare`, `compilerability`, `java-shard`, `java-serial`, `protos-suite`,
`protos-foreign`, `native-image`, `http-root-failure`), a Java `shard` (1–4)
and, for the HTTP lane, `repetitions` (1, 5, 10, 20). An early step rejects any
other value, so an invalid selection fails instead of silently running nothing.
There are no free-form commands or test selectors.

The `http-root-failure` lane compiles test classes once and repeats exactly
`ProtosHttpHostFactoryIntegrationTest#rootActorFailureTerminatesTheProcessAndRetiresEveryWorker`
through the configured Surefire `default-test` execution, without retries.
Each repetition keeps its own report directory and must contain an executed,
non-skipped testcase; any failed repetition fails the lane.

To reproduce that test locally (remove `target/http-root-failure` first):

```sh
mvn test-compile
mvn surefire:test@default-test \
  -Dtest='ProtosHttpHostFactoryIntegrationTest#rootActorFailureTerminatesTheProcessAndRetiresEveryWorker' \
  -Dsurefire.rerunFailingTestsCount=0 \
  -Dprotos.surefire.reports="$PWD/target/http-root-failure/run-1"
```

A green diagnostic lane is not acceptance, and no diagnostic workflow substitutes
for `CI`. Before publishing to `main`, manually dispatch the full `CI` workflow
against `ci-validation` and require it to pass.

That is enough for a normal first PR. The sections below explain the project's
design discipline, validation expectations, AI policy, and detailed review
standards. `AGENTS.md` remains the source for the project's more detailed
operational/publication rules when they apply.

## Before you start

Protos deliberately separates language design from implementation.

The normative specification under `spec/` defines the language. Implementation,
tests, documentation, historical behavior, Java/Truffle constraints, or the
output of an AI system do not silently redefine Protos semantics.

Before making a substantive implementation or language change:

1. Read the applicable `AGENTS.md` files.
2. Inspect the relevant documentation under `docs/`.
3. Inspect the normative specification that owns the behavior under `spec/`.
4. Inspect the current implementation and tests.
5. Derive the constraints before designing the change.

If the desired behavior is genuinely unspecified or contradictory, surface the
design question rather than encoding an arbitrary answer in the implementation.

## Where to discuss a change

Use [GitHub Discussions](https://github.com/protoslang/protos/discussions)
for questions, exploratory proposals, design discussion, contributor help, and
ideas that are not yet concrete work.

Use [GitHub Issues](https://github.com/protoslang/protos/issues) for
reproducible bugs, concrete documentation problems, and sufficiently scoped
actionable work. If you are unsure which applies, start in Discussions.

Security-sensitive information must not be posted in an ordinary public issue;
follow [SECURITY.md](SECURITY.md).

Project participation is governed by
[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), and general support routing is
documented in [SUPPORT.md](SUPPORT.md).

## Claiming work
<!-- GITHUB002-C HYBRID-CONTRIBUTOR-WORKFLOW -->

An assignee means active responsibility for the Issue; it does not mean repository
ownership.

A `Ready` Issue with no assignee is normally available to be claimed. If GitHub
does not let you self-assign, leave a short comment saying you would like to work
on it and a maintainer can assign it. `good first issue` identifies bounded work
suited to a first contribution; `help wanted` means contributions are welcome but
the task may require more project/domain context.

Do not start broad implementation from an exploratory Discussion. Once the work
is bounded, create or use the corresponding Issue first so scope and acceptance
criteria have a stable coordination point.

## AI-assisted development

**AI-assisted and fully AI-generated contributions are welcome in Protos.**

The project itself is developed with extensive use of AI agents, including
changes for which the implementation was generated entirely by AI. Protos does
not require a human-authored percentage of a contribution and does not reject a
change merely because an AI system wrote it.

The same standards apply regardless of how a contribution was produced:

- it must have a clear purpose and scope;
- it must respect the normative specification and project architecture;
- its assumptions must be checked against the current repository state;
- it must receive appropriate review before publication;
- it must include the validation evidence appropriate to its impact; and
- the contributor submitting it remains responsible for the contribution.

AI generation is not a substitute for review, testing, specification
compliance, or responsibility.

### Review does not have to mean "human typed it"

For substantive changes, independent review is strongly preferred when
practical. The reviewer may also use AI tools. What matters is that the review
is a real second evaluation of the change rather than an uncritical continuation
of the generation step.

For AI-heavy work, useful independent review can include a separate agent,
model, session, or clean context that is asked to inspect the actual diff,
relevant specification, assumptions, edge cases, and validation evidence.

A review should be able to challenge the proposed change. Passing the same text
through another model without asking it to verify the underlying evidence is not
meaningful independent review.

### No fire-and-forget generated pull requests

Please do not submit a large generated patch and leave maintainers to determine
what it does, whether it matches the specification, or whether it has been
validated.

This rule is about contribution quality, not about AI. The same expectation
applies to manually written code.

A pull request should make it reasonably easy to understand:

- what problem it addresses;
- what behavior or project state changes;
- which specification or design constraints are relevant;
- what important alternatives or risks were considered when applicable; and
- what validation was performed and with what result.

### Transparency

When AI materially produced or shaped a contribution, please say so briefly in
the pull request description. A simple note such as `AI assistance: substantial`
or `AI assistance: fully generated` is enough.

There is no requirement to publish prompts, transcripts, token counts, private
conversations, API credentials, or the identity of every model used. Disclosure
is intended to provide useful review context, not to create a separate class of
contribution.

Do not claim that a change received human review if it did not. AI-based review
is acceptable when it satisfies the review expectations above; describe it
accurately.

## What makes a good contribution

Prefer changes that are narrow enough to review and validate coherently. Large
outcomes may be implemented in several independently publishable slices when
that reduces risk without weakening the requested result.

For implementation work, tests should demonstrate observable Protos behavior at
the highest useful level. When behavior can be tested in Protos source, prefer
Protos-owned conformance or regression coverage. Java tests remain appropriate
for host/JVM machinery, embedding boundaries, fixtures that Protos cannot yet
provide itself, and other behavior that genuinely belongs to the Java side.

Do not change normative specification text merely to make an implementation
convenient. If implementation and specification disagree, investigate the
mismatch and change the correct owner.


## Protos source style

For hand-written Protos source, prefer stable, specified idiomatic syntax in
ordinary programs and libraries rather than exposing the canonical/desugared
protocol form everywhere. Use the explicit form when the protocol or lowering is
itself under test or discussion, when bootstrap/layering requires it, or when it
is materially clearer.

This is a non-normative style preference; `spec/` remains authoritative for
which forms exist and what they mean. See
[`docs/guide/SOURCE_STYLE.md`](docs/guide/SOURCE_STYLE.md) for the complete rule,
exceptions, and rationale.

## Validation

Validation should match the impact of the change.

Executable changes normally require focused tests for the affected behavior and
the broader suite required by the repository's current validation policy.
Specification-only and documentation/governance-only changes use the applicable
static, integrity, link, governance, or focused guards instead of automatically
running unrelated expensive test suites.

A contribution should report what was run and whether it passed. Do not present
skipped validation as successful validation.

The repository's `AGENTS.md` contains the current operational rules used by the
project's automated agents and publication workflows. Those rules are more
detailed than this contributor-facing overview and should be followed when they
apply to the work being performed.

## Pull requests

Every ordinary integration into `main` goes through a Pull Request. The same
boundary applies to maintainers, AI-assisted work, and external contributors:

```text
Issue → branch/fork → local validation → Pull Request → prospective FULL CI/review → finalization → evidence acceptance → merge
```

Do not assume that being able to open an Issue grants authority to publish
directly to `main`. Maintainer/project automation additionally follows the
operational contract in `AGENTS.md`; this guide does not duplicate it.

Before opening or updating a Pull Request, run the complete focal checks that
apply to your change and then `make check-all`. You do not need to run the
exhaustive suites (`make test`, `make test-all`) locally merely to duplicate CI:
every Pull Request is validated remotely with the exhaustive `FULL` profile
(the `protos-pr-validation` check) against its exact prospective finalized
candidate, and the required `protos-pr-exhaustive` check succeeds only after
that complete validation succeeded and the published finalization was
verified to be exactly the tested candidate.

Directory-file limit (at most 30 direct maintained regular files per
directory):

- `make check-all` (through `make check`) runs the prospective guard before
  you stage anything. It starts from the Git index, applies working-tree
  deletions and type changes, and conservatively treats every non-ignored
  untracked regular file as a potential addition. Ignored build output is
  excluded. The check is read-only: it never stages files or modifies the Git
  index.
- `make check-static`, used by the CI compilerability lane, keeps the
  canonical Git-index guard.
- After explicitly staging the intended candidate paths, run
  `make directory-file-check` before committing, and repeat it whenever the
  staged candidate changes. This inexpensive canonical check is still
  required because the working tree cannot tell which exact subset of
  additions and deletions you will ultimately stage.

For every Pull Request that is opened, link Issues deliberately:

- use `Closes #N`, `Fixes #N`, or `Resolves #N` only when merging the PR fully
  satisfies that leaf Issue's acceptance criteria;
- use `Refs #N` for parent, related, or partially advanced work that must remain
  open; and
- never close a parent merely because one child/slice was implemented.

### Versions, changelog fragments and finalization

Do not change the version in `pom.xml` or edit `CHANGELOG.md` or
`spec/PROTOS_SPEC_CHANGELOG.md` directly, and never reserve a version. Every
Pull Request, including documentation, governance, specification, test and
infrastructure-only Pull Requests, adds at least one uniquely named Markdown
implementation fragment under `changelog/pending/`; a normative specification
change also adds one under `spec/changelog/pending/`. The README in each
directory explains the format. Fragments from independent Pull Requests never
conflict during development.

After its complete FULL validation has passed, and before integration, each
Pull Request is finalized by one separate metadata commit appended after its
substantive commits: the root
Maven PATCH version is incremented exactly once, all pending implementation
fragments become one new `CHANGELOG.md` section for that version, pending
specification fragments (only when present) become one new specification
revision, every completed hundred-revision specification block is moved into
a newly created archive under `spec/changelog/` (without assigning a
revision; the first finalization catches up `0.1.400`–`0.1.499`), and the
consumed fragments are deleted. Ordinary Pull Requests never edit changelog
archives. The calculation is
deterministic and reads only immutable Git objects:

```sh
python3 tools/merge_metadata/finalize.py preview --base <main SHA> --head <PR head SHA>
python3 tools/merge_metadata/finalize.py apply --base <main SHA> --head <PR head SHA>
```

A Pull Request opens the next implementation minor series only when it adds
`changelog/pending/NEXT_SERIES`, whose only content is one line with the first
version of that series, such as `0.5.0`. Only the project
owner can approve it, by integrating that version in
`tools/merge_metadata/approved_series.txt` beforehand; any other request makes
the Pull Request unfinalizable. Finalization then sets that version instead of
incrementing PATCH and archives the closed series in
`changelog/CHANGELOG-X.Y.md` (`AGENTS.work/VERSIONING.md`).

Validation happens before publication (GITHUB034):

- On every `pull_request` run the lightweight `classify` job of `CI`
  classifies the candidate. For an unfinalized Pull Request it calculates the
  prospective metadata and every FULL lane independently rebuilds the same
  deterministic prospective finalization commit (fixed metadata derived from
  the immutable base and head; no ref, push or signature) inside its own
  isolated workspace, checks it out detached and validates exactly it. The
  aggregate check of that run is `protos-pr-validation`; it never authorizes
  a merge, and the required `protos-pr-exhaustive` check is absent from it.
- A failed, cancelled, timed-out, incomplete or stale FULL run changes
  nothing: the branch keeps its version and pending fragments, and the
  developer corrects and pushes normally.
- Maintainer Pull Requests eligible for the automatic queue (below) are
  finalized automatically once successful FULL evidence for their exact head
  and current `main` has been verified.
- External and fork Pull Requests are finalized by a maintainer or the
  contributor with the human-executed `apply` on a checkout of the exact
  unfinalized head that is current with `main`, followed by an ordinary
  commit and push, and only after
  `python3 tools/merge_metadata/evidence.py prospective --pr <N> --base <main SHA> --head <PR head SHA>`
  reports successful FULL evidence. `apply` never stages, commits, pushes or
  contacts GitHub, and preserves unrelated working-tree changes.
- For a finalized Pull Request no compilation, test, Native Image or
  interoperability lane runs again. The `acceptance` job, named
  `protos-pr-exhaustive` only for a validly finalized candidate, verifies with
  `evidence.py accept` that the published commit is exactly the deterministic
  transformation of its substantive parent, that its tree, base and version
  equal those of the successful prospective FULL run, and that this evidence
  predates the publication; it uploads a bounded acceptance record and
  fabricates no test results. An invalid or failed classification can never
  produce a successful acceptance check.
- Integration into `main` runs no further test suite. Manual
  (`workflow_dispatch`, exhaustive by default) and weekly scheduled FULL
  validation remain available.
- Public releases remain independent, explicitly authorized operations
  (`AGENTS.work/RELEASE.md`).

#### Serialized FULL validation

At most one FULL validation runs at a time in the repository (GITHUB037), so
its parallel lanes do not compete with another candidate for runners. The
`validation` job of `CI` holds the concurrency group `protos-full-validation`
while it runs `.github/workflows/validation.yml`; Pull Request, manual and
weekly runs all use it. GitHub therefore shows the aggregate check as
`validation / protos-pr-validation`. `CI Diagnostics` is manual, accepts
nothing and does not use the slot.

- **Dependencies.** `classify` → `validation` (slot) → evidence → coordinator
  finalization → new run: `classify` → `acceptance` → Auto-merge. A run that
  holds the slot waits only for its own jobs. `classify`, `acceptance` and the
  coordinator never enter the group, so a finalized candidate and the
  coordinator progress while other validations wait, run or fail.
- **Order.** Waiting candidates do not replace each other. GitHub normally
  starts them in the order in which they began to wait, without guaranteeing
  it; nothing depends on that order. At most 100 can wait, and GitHub cancels
  the excess. A cancelled run is not evidence: re-run it.
- **Release.** Success, failure, cancellation and timeout all free the slot.
  A failed validation is never retried automatically.
- **Superseded candidates.** A new push to a Pull Request cancels only that
  Pull Request's earlier run. When a candidate obtains the slot, its
  `admission` job reads the Pull Request again and fails, without starting any
  lane, if the Pull Request is closed or its head or base branch has moved.
  `prepare` repeats that check as its last step, before the other lanes start,
  because the previous candidate is often merged during those first minutes.
  After a merge, a validation still waiting on the previous `main` therefore
  ends in failure without having run a test. The coordinator rebases the Pull
  Requests in its queue, one at a time, which requests their validation again;
  update any other Pull Request yourself. Re-running the old run cannot
  succeed, because it keeps the old base.
- **Bounds.** The job timeouts add up to about two hours on the longest path;
  a validation normally takes much less. Time spent waiting for a GitHub
  runner is not covered by those timeouts.
- **Recovery.** If a run is stuck, cancel it (`gh run cancel <RUN>`, or
  `gh run cancel <RUN> --force` if it does not respond); the next candidate
  then starts. If an event was missed, dispatch the coordinator manually.
  Neither action accepts a candidate or weakens protection. During a GitHub
  Actions outage nothing progresses until the service recovers.

Stale or premature finalization recovery (for example after `main` moved
past a finalized Pull Request, or for a branch finalized under the earlier
GITHUB034 v1 contract before its FULL validation, such as PR #1516 whose
generated commit is `957c16d63fe8cf3bf84595cf666d0dc15a12397d`), without
reset, force-push or history rewriting:

1. Disable Auto-merge on the Pull Request.
2. Verify that the commit is genuinely the deterministic finalization of its
   parent against the base it was calculated for:
   `python3 tools/merge_metadata/finalize.py verify-finalization --base <base SHA> --head <generated commit>`.
   Never revert an unverified or unknown commit.
3. Revert exactly that generated commit with an ordinary `git revert`, which
   restores the previous version and the consumed fragments while
   preserving every substantive change; push.
4. Update the branch against current `main` through the coordinator or an
   ordinary history-preserving update.
5. Obtain fresh successful prospective FULL validation; only then may
   metadata be published again (automatically or with `apply`).

The coordinator recognizes a finalized head without matching prospective FULL
evidence and fails closed with these instructions; a legacy finalization is
never accepted merely because its changelog looks valid.

Exact validation evidence of an integrated revision is verified read-only
with:

```sh
python3 tools/merge_metadata/evidence.py pr --pr <N> --run-id <RUN> --attempt <ATTEMPT>
python3 tools/merge_metadata/evidence.py recovery --pr <N> --revision <SHA> --run-id <RUN> --attempt <ATTEMPT>
```

The first takes the run and attempt of the merged Pull Request's successful
`protos-pr-exhaustive` acceptance and follows the complete chain: original
prospective FULL validation → published metadata finalization → lightweight
acceptance → integrated tree. The FULL aggregate must have completed before the
finalization commit, which precedes the acceptance, which precedes the merge;
its dependency inventory must be the exact mandatory lane set; the GitHub
event candidate's tree and parents are verified independently through
GitHub's Git commit API (or an exact local object); the prospective commit and
tree are reconstructed from immutable objects, never taken from the artifact;
and the finalized and integrated trees must equal the tested tree. The event
candidate, validated, finalized and integrated SHAs stay distinct. Evidence of
historical candidates integrated under the earlier GITHUB034 v1 contract
(FULL `protos-pr-exhaustive` runs of the finalized head) remains verifiable
through the same command; it never authorizes a new finalization. A legitimate partial rerun, whose
aggregate reuses successful producers of an earlier attempt of the same run,
is accepted. The second accepts only a FULL manual or scheduled run that
tested exactly the named PR's integration endpoint (its `merge_commit_sha`);
an intermediate commit that a rebase merge placed into `main` history is not a
versioned integration endpoint. Run `git fetch origin` first: the local
`--main-ref` (default `origin/main`) must equal the canonical remote `main`.
After a merged PR's branch is deleted, also run
`git fetch origin refs/pull/<N>/head` to obtain its finalized head.
Missing evidence or Git objects fail closed; evidence produced before GITHUB034
is never upgraded retroactively.

A useful Pull Request description normally contains:

- the leaf Issue linkage and any parent/related references;
- a concise statement of the problem and result;
- important semantic/design constraints when relevant;
- the exact local validation performed and its results;
- meaningful review evidence for substantive changes;
- known limitations, deferred work, or blockers; and
- a brief AI-assistance disclosure when AI materially produced the change.

Opening a Pull Request is not publication; accepted integration into `main` is.
A Pull Request is ready to merge only when `protos-pr-exhaustive` is green for a
finalized candidate that is current with `main`; a stale branch must be
recovered, updated and revalidated. External Pull Requests also need appropriate substantive review.
Ordinary maintainer Pull Requests do not require a mandatory second approver.

The approved enforcement model is GitHub branch protection on `main` requiring a
Pull Request and the strict `protos-pr-exhaustive` status check. The maintainer
activates it after the workflow is published and its genuine PR check has been
observed; until then the policy above applies even where GitHub does not yet
enforce it.

Contributions are evaluated on correctness, coherence, reviewability, evidence,
and maintainability, not on whether the author is a maintainer or an external
contributor.

### Automatic PR rebase and finalization queue

The queue is restricted to `protoslang/protos` Pull Requests authored by
`guillermomolina` with GitHub's `MEMBER` association in the organization.
Both the author and the user enabling Auto-merge must match that exact login.

When enabled, `.github/workflows/auto-rebase.yml` runs after every push to
`main`, on manual dispatch, every 30 minutes, on `workflow_run` completion of
`CI` with any conclusion, and on
`pull_request_target` Auto-merge enablement or
disablement, synchronization, reopening, ready-for-review, conversion to draft
and closing of same-repository maintainer PRs, so the queue moves on when its
selected or finalized PR leaves it. One job-level concurrency group, after the
eligibility condition, serializes coordination. It checks out only trusted
`main` code with credential persistence disabled and stops without mutation if
`main` has moved past that checkout. Authenticated fetches of exact OIDs pass
the token only through per-process Git environment configuration, never in
arguments, configuration or logs. It reads candidate Git objects as data, never executes
candidate code, and performs at most one branch mutation per execution
(`tools/merge_metadata/coordinate.py`):

- eligible maintainer PRs with active Auto-merge are ordered by Auto-merge
  activation time, then PR number; one effective selection, also repeated
  immediately before any mutation, skips conflicting, stale-finalized and
  unfinalizable PRs and picks the earliest remaining one;
- an already finalized PR that is current with `main` and whose substantive
  parent has verified prospective FULL evidence for that `main` is never
  preempted; it waits for the lightweight required check and native
  Auto-merge, and repeated events are no-ops. If that check ends without
  success, or the Pull Request is not merged within three hours, it is reported
  and no longer holds back the others; re-running the check can still integrate
  it while `main` has not moved;
- a finalized PR without such evidence (premature or stale finalization) is
  reported with the recovery procedure above and skipped;
- validated Pull Requests are finalized before any other is updated;
- while a current Pull Request in the queue has a `CI` run waiting or running,
  no other is updated: validations run one at a time, and each merge makes the
  rest stale again. When that run ends, with any conclusion, the earliest stale
  Pull Request is updated through GitHub's native expected-head-guarded branch
  update. Those whose own FULL validation failed come after the others, so a
  failing Pull Request is validated again only when no other one is left;
- the update is a rebase, unless the branch contains merge commits that are not
  in `main`: a rebase would drop them, with any change made in them, and repeat
  the conflicts they resolved, so GitHub merges `main` into the branch instead.
  The same merge is attempted when GitHub refuses the rebase (`base changed` or
  `PullRequest::RebaseConflictError`) and `main` and the PR are confirmed
  unchanged. Pull Requests are integrated by squash, so these merges never
  reach the history of `main`;
- no wait is unbounded: a run that has not finished after three hours no longer
  holds back the others, a run that never appears is awaited for one minute,
  and the periodic execution recovers from a missed event;
- a current unfinalized queue head receives exactly one finalization commit
  through GitHub's expected-head-guarded `createCommitOnBranch`, limited to the
  root POM, the two consolidated changelogs, consumed fragments and the
  creation of exactly the calculated new completed-block specification
  archive, only when successful prospective FULL evidence for its exact head
  and current `main` has been verified; the published commit and its tree are
  verified afterwards; no version is reserved for other queued PRs;
- a current unfinalized PR whose FULL validation is absent, running, failed,
  cancelled, stale or invalid is skipped without any publication, so later
  successfully validated PRs still progress;
- `workflow_run` event fields are only hints: the run, attempt, workflow, PR
  and artifacts are re-read through the read-only evidence verifier with the
  job's separately scoped read-only Actions token (`EVIDENCE_TOKEN`), while
  the App installation token keeps only its branch-coordination role; only a
  successful `pull_request` run of `.github/workflows/tests.yml` from this
  repository can lead to a finalization, artifacts are bounded untrusted data, and
  no candidate program, action, binary, build output or cache is used; a
  completed lightweight acceptance run finds a finalized candidate and is a
  no-op;
- if `main`, the PR head, its eligibility, the effective selection, its
  operation or its evidence changes during preparation, the execution stops
  without mutation; update permission and mergeability are read only from the
  coherent re-read of the selected PR;
- a PR carrying stale finalization metadata, or one that cannot be finalized
  (for example without an implementation fragment), is reported and skipped
  for human recovery; the exhaustive PR CI and native Auto-merge remain
  unchanged and decide integration;
- conflicting PRs, and those that GitHub does not allow the coordinator to
  update or whose mergeability stays unknown, are reported and temporarily
  skipped without modifying their branches or Auto-merge settings;
- a stale PR whose merge of `main` GitHub also rejects, for any reason, is
  likewise reported and skipped once `main` and the PR are confirmed unchanged;
  updating its branch by hand with an ordinary merge of `main` recovers it.
  Any other rebase failure, and a merge request that fails without an answer
  from GitHub to the mutation itself, still fail the run;
- other blocked queue heads still require maintainer intervention;
- manually dispatching the workflow recovers after a missed event or a
  resolved conflict; and
- the mechanism serializes automatic updates only, not GitHub's native merge
  scheduler.

Rebasing rewrites the selected PR branch's commit identities, and a merge adds a
commit to it: maintainers with local copies of that branch must account for this
before further work.

Initial configuration (no branch-protection bypass or administrative
permissions are ever granted):

1. Create a private GitHub App owned by `protoslang`.
2. Install it exclusively in `protoslang/protos`.
3. Grant it Contents and Pull requests write permissions.
4. Create the `auto-rebase` environment restricted to `main`.
5. Configure the `PROTOS_AUTO_REBASE_APP_CLIENT_ID` variable.
6. Configure `PROTOS_AUTO_REBASE_APP_PRIVATE_KEY` as an environment secret.
7. Set `PROTOS_AUTO_REBASE_ENABLED=true` only when ready to activate.

If GitHub rejects rebasing a PR that modifies workflows because additional
permissions are required, stop and report it instead of broadening the App's
permissions. The App's write authority is never extended to external
repositories or forks.

Required external Actions configuration: repository Actions policy 31758,
which already restricts the coordinator events to
`.github/workflows/auto-rebase.yml`, must additionally allow the
`workflow_run` event, still exclusively for `.github/workflows/auto-rebase.yml`.
This editing never changes GitHub settings; the owner applies it. Without it,
coordinator runs triggered by `CI` completion end in `startup_failure`.
`startup_failure` recovery: such a run performed no step and no mutation;
correct the policy (or the workflow) and then dispatch the coordinator
manually, which discovers already successful matching FULL evidence and
proceeds; never re-run a failed run to bypass the policy.

Migration of the GITHUB034 validation-before-finalization correction: the
corrective Pull Request targets a `main` whose coordinator still has the old
premature behavior, so `PROTOS_AUTO_REBASE_ENABLED` stays disabled throughout
the migration. The human executor (1) pushes the corrective PR unfinalized;
its own new `CI` runs the prospective FULL validation without publishing
metadata; (2) only after that run succeeds, verifies it with
`evidence.py prospective` and publishes the deterministic finalization with
`finalize.py apply` and an ordinary commit; (3) the resulting run satisfies
the genuine required `protos-pr-exhaustive` check through the new
lightweight evidence-verification path, with no special bypass; (4) after
integration and after Actions policy 31758 allows `workflow_run` for
`.github/workflows/auto-rebase.yml`, the owner re-enables the coordinator.
The old coordinator never needs to understand the new evidence schema.

Bootstrap: the coordinator cannot finalize the Pull Request that introduces
it, because only trusted `main` code runs. That first Pull Request is
finalized by the human: substantive commit after complete local validation,
synchronization with current `main`, successful prospective FULL validation,
`finalize.py apply` against the exact base and head, a separate metadata
commit, then the required lightweight acceptance. After integration the owner verifies that the `main`
ruleset requires a Pull Request and the strict `protos-pr-exhaustive` check
with no acceptance bypass, and exercises two sequential automatic
integrations, including a non-executable-only Pull Request.

## Licensing

Protos is distributed under the Adaptive Public License 1.0 (APL-1.0). See
[`LICENSE.TXT`](LICENSE.TXT) for the authoritative license terms and
[`docs/project/governance/LICENSING_RATIONALE.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/governance/LICENSING_RATIONALE.md) for
the project's non-normative explanation of that choice.

Please make sure you have the right to contribute the material you submit.
Accepted contributions become part of the Protos codebase distributed under the
project's applicable license terms.
