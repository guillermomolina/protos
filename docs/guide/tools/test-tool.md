# Test Tool

The **Test Tool** is the bundled Protos Tool behind `protos test`.

It owns higher-level testing policy in Protos: loading the retained corpus plans,
interpreting expectations, deciding bounded outer test-case admission, aggregating
results in a stable order, and producing Test Tool progress/results. The host
runtime supplies lower mechanisms such as executing one already-selected source
in an isolated semantic Process.

For the general Tool/Core/Standard-Library/runtime boundary, start with
[Bundled Tools](README.md). The durable implementation/work record is
[`TOOL002`](https://github.com/guillermomolina/protos-project-docs/blob/main/docs/project/work/TOOL002/TOOL002_TEST_TOOL.md).

> **Current-surface note:** this chapter documents the executable Test Tool that
> exists now. The repository suite graph that orders its plans is an internal
> routing structure, not a public CLI selection surface.

The Test Tool has two invocation corpora:

- **repository mode** (no `--project`): the official Protos repository corpora
  described in most of this chapter;
- **external project mode** (`--project PATH`): the registered tests of one
  ordinary package project, described in
  [Testing an external project](#testing-an-external-project).

Both modes share one logical Case pipeline: discovery, CaseRefs, exact
selection, sharding, bounded `--jobs` execution, progress and exit status.

## First use

The ordinary command is:

```text
protos test
```

Without `--project`, the Test Tool executes the Protos test corpora selected by
the installed/repository toolchain. It does **not** recursively discover
arbitrary `*.protos` files from the current working directory. To test your own
package, select it explicitly with `protos test --project PATH` (see
[Testing an external project](#testing-an-external-project)).

Today the bundled entry point executes the leaves of the repository suite graph
([`RepositorySuite.protos`](../../../protos/tools/test/RepositorySuite.protos))
in their fixed logical order. Each leaf is reported under a phase label such as
`main`, `actor`, `group` or `package-toml`; the complete label list lives in
[`Main.protos`](../../../protos/tools/test/Main.protos). The first phase, `main`,
is the primary language/runtime/library conformance corpus rooted at
`protos/tests/conformance`.

This routing is a **current implementation boundary**, not a design
recommendation for future corpus composition.

## Writing tests with `std:test/test` and `std:test/assertions`

Tests are ordinary Protos values built from two Standard Library modules:

```protos
Test: import("std:test/test")
Assertions: import("std:test/assertions")

tests: [
    Test("exact division", () => {
        Assertions.require(1 / 3 + 2 / 3 == 1)
    }),
    Test("missing slot is an Error", () => {
        Assertions.signals(Error, () => { {}.missing() })
    })
]
tests.freeze()
```

- `Test(name, body)` answers a fresh frozen, callable test value with a
  non-empty `name`. Calling it runs `body` with exactly the arguments supplied
  to the call and answers its result; a test **passes** when its body
  completes without an Error. Repository Cases are invoked with no arguments;
  external project Cases are invoked with one environment object. A body that
  declares no parameter ignores surplus arguments by ordinary Closure binding.
- `Assertions.require(condition)` answers `null` for `true` and signals an
  `Assertions.AssertionFailure` for `false`. Any non-Boolean signals an Error.
- `Assertions.signals(errorPrototype, body)` runs `body` and answers the Error
  it signalled when `errorPrototype` handles it. If no such Error occurs it
  signals `AssertionFailure`.
- An **expected** Error is one you capture with `signals`. Any other Error
  escaping a body is an **unexpected failure**; it is reported as a failed
  test, but it is not an `AssertionFailure`.

A source becomes part of a repository suite only through its registered corpus
and manifest (see the next section). A standalone file that constructs `Test`
values — such as the lesson
[`18-application-libraries/06-tests-and-assertions.protos`](../../../protos/tutorials/18-application-libraries/06-tests-and-assertions.protos),
which invokes its tests directly — is an ordinary program, not an automatically
registered corpus. Likewise, tutorials and cookbook examples are executable
learning material, not Test Tool corpora.

## The corpus is manifest-driven

Manifest-backed plans, such as `main`, have a `manifest.tsv`. For the ordinary
conformance-style plans, every non-empty, non-comment line has three tab-separated fields:

```text
path<TAB>expectation<TAB>expected
```

Blank lines and lines beginning with `#` are ignored.

The path is a confined relative test path. The current parser rejects empty path
components, `.` and `..` components, backslashes and NUL. A manifest therefore
selects an exact file inside the corpus rather than giving the Tool an ambient
host path to resolve freely.

The primary retained manifest can be inspected at
[`protos/tests/conformance/manifest.tsv`](../../../protos/tests/conformance/manifest.tsv).
The manifest parser and inert plan representation live in
[`Manifest.protos`](../../../protos/tools/test/Manifest.protos).

The Package Tool TOML syntax corpus retains a smaller two-field format:

```text
path<TAB>retained-expectation
```

where the current retained values are `true` and `error`. The Test Tool maps
those rows into its ordinary internal expectation model before execution.

These manifest formats are the current repository corpus contract. They should
not be read as a promise that all future third-party/project tests will be
registered through exactly this file format.

## A real minimal suite-native case

The current Integer conformance source
[`integer/arithmetic-and-unary.protos`](../../../protos/tests/conformance/integer/arithmetic-and-unary.protos)
contains the logical Test named `add small`. Its body verifies that adding
`1 + 1` answers the Integer `2`.

The source is registered in the conformance manifest:

```text
integer/arithmetic-and-unary.protos	suite-native	-
```

The following simplified example illustrates the same assertion:

```protos
Assertions: import("std:test/assertions")
Test: import("std:test/test")

tests: [
    Test("add small", () => {
        Assertions.require((1 + 1) == 2)
    })
]
tests.freeze()
```

The manifest registers the source, while the declared Test values establish
its logical Cases. Each selected Case executes independently.

Retained manifest expectations are also supported where used by an existing
corpus. In that model, the program result and its registered expectation
determine success or failure without requiring a suite-native assertion.

## Expectation model

The Test Tool compares each supported manifest expectation against the captured
execution observation. Common retained forms include:

| Expectation | Meaning of `expected` |
|---|---|
| `boolean` | `true` or `false` |
| `null` | no payload (`-` is retained convention) |
| `integer` | decimal ordinary Integer text |
| `float-bits` | exact 16-hex-digit binary64 bit pattern |
| `float-nan` | NaN result; payload/sign are not made portable semantics |
| `error` | execution must fail with an ordinary guest Error |
| `error-parent` | guest Error whose parent matches the retained prototype name |

The current retained corpus also has specialized expectation families for
Futures and error-identity/liveness checks, including resolved Future values,
Future cancellation/error states and selected inspection-based cases. Those are
implemented by the same runner rather than by a second test framework.

The current expectation vocabulary is defined by
[`Runner.protos`](../../../protos/tools/test/Runner.protos). When adding retained
corpus rows, use an expectation that the current runner already recognizes;
documentation is not authority to invent a new expectation kind.

## One fresh semantic Process per test execution

Each selected test execution runs in a **fresh semantic Protos Process**. The
source is parsed/executed inside that fresh Process context, and the Process is
terminated after the execution observation is obtained.

That is the isolation boundary that matters publicly. One case must not depend
on mutable Process/RootActor state left by a previous case.

The lower exact-execution mechanism is deliberately test-neutral; it receives an
already-selected source and returns captured execution evidence. The Test Tool,
not that host mechanism, owns manifests, expectations, scheduling and reporting.

Current mechanism references:

- [`ProtosFreshProcessExecutor`](../../../src/main/java/com/guillermomolina/protos/execution/host/embedding/ProtosFreshProcessExecutor.java)
  creates one fresh semantic Process for an exact source;
- [`ProtosCapturedProcessExecution`](../../../src/main/java/com/guillermomolina/protos/execution/host/resources/ProtosCapturedProcessExecution.java)
  captures the execution outcome and private standard streams.

Those Java class names explain the current implementation. They are **not** a
portable Test Tool API.

## Standard output is private to the case execution

A test execution receives private standard-stream backends. Its `stdout` and
`stderr` bytes are captured as part of that execution's evidence instead of
sharing one writable stream with concurrently running cases.

This matters for parallel testing: two tests may physically overlap without
interleaving their guest output into one semantic test stream.

The Test Tool has its own progress/reporting channel. Do not use guest output
timing as a synchronization or result-order contract.

## `--jobs`: bounded outer test-case parallelism

By default, the Test Tool uses logical capacity `1`:

```text
protos test
```

To allow up to four outer test-case executions to be in flight in one scheduling
window:

```text
protos test --jobs 4
```

`--jobs N` controls **Test Tool case admission**, not the concurrency mechanisms
inside one test. A test remains free to use ordinary Protos Futures, Actors,
Actor Groups or other published concurrency semantics inside its own fresh
Process.

The current option contract is:

- `N` is required after the exact separate token `--jobs`;
- `N` must contain only decimal digits and represent an Integer greater than
  zero;
- if `--jobs` is absent, the value is `1`;
- the selected option may occur at most once; duplicate or missing selected
  values fail option parsing;
- there is currently no separate documented numeric maximum below the ordinary
  Integer domain; practical admitted concurrency may be lower when other Test
  Tool constraints apply.

For compatibility with the existing TOOL002 argument policy, only the exact
separate-token form is selected. In particular:

```text
--jobs 4     # selected
--jobs=4     # currently ignored, not an alias for --jobs 4
```

Other unknown tokens are currently ignored by the Test Tool projection layer,
including `--`. That permissive compatibility behavior should not be used as a
namespace for scripts. Prefer only documented exact options.

The current parser is
[`Options.protos`](../../../protos/tools/test/Options.protos).

## Determinism with `--jobs > 1`

Increasing `--jobs` changes how many independent test cases may execute
concurrently; it does not make physical completion order the public result
order.

The runner admits bounded windows, waits for the admitted executions, then
projects their observations in the original TestPlan/manifest order. The stable
case order therefore comes from the plan, even when physical executions finish
in another order.

Conceptually:

```text
manifest / TestPlan order
    case A   case B   case C   case D
       \       |        /       /
        \--- physical overlap --/
                 |
                 v
       observations projected back
          in TestPlan order
```

This is why CI or tooling that consumes Test Tool results should not infer
meaning from which physical case happened to finish first.

The outer scheduler belongs to bundled Protos policy in
[`Runner.protos`](../../../protos/tools/test/Runner.protos). Current host code
only transports already-admitted exact executions; host thread topology is not
part of the portable `--jobs` contract.

## Progress is separate from case completion order

The current Test Tool reports phase progress independently from guest case
streams. Phases use the suite-graph labels described in [First use](#first-use),
and the progress layer can report failed cases plus phase/invocation summaries.

See [Results and exit status](#results-and-exit-status) for failure classes
and diagnostics. When choosing parallelism, keep this rule in mind:

> parallel execution may change physical timing, but it must not redefine the
> plan's logical ordering or make guest stream interleaving the reporting model.

The current progress policy is implemented in
[`Progress.protos`](../../../protos/tools/test/Progress.protos).

Which progress groups exist is a presentation policy owned by the selected
mode. In repository mode it is unchanged: `RepositorySuite` presents the
repository suite-graph labels. In external project mode `ProjectSuite` presents
one package-qualified group per registered SOURCE; see
[Progress in an external project](#progress-in-an-external-project). In both
modes progress is Test Tool stderr output, separate from every guest captured
stream.

## `--file`: exact file-backed focal selection

To run only the tests that the Test Tool already associates with one local
source file:

```text
bin/protos test --file protos/tests/library/uri/parse.protos
```

The option uses the exact separate-token form `--file FILE`. As with `--jobs`,
an attached form such as `--file=FILE` is not an alias and is currently ignored.

`FILE` is a **locator for this invocation only**. A relative path is
interpreted against the working directory of the `protos test` invocation; an
absolute path is also accepted. The path is not a test's identity: it is not a
Case identity or `--case` reference, not a corpus or suite identity, not an
execution-requirement identity, and it is not persisted anywhere as a name for
the selected tests.

Selection is a filter over the authoritative test plans the Test Tool has
already built, not a discovery mechanism. An existing `*.protos` file does not
become a test because it was named on the command line, and `--file` never
executes an arbitrary source that the plans do not already contain. The file
can correspond to:

| Authoritative Cases for `FILE` | Result |
|---|---|
| none (unregistered, missing, outside every corpus, or a directory) | the selection fails as a Test Tool configuration error before any test runs |
| one | that Case is selected |
| several | every matching Case is retained |

The example above is the "several" case: the file is one physical source, but
its `protos/corpus/library/uri` plan entry contributes several logical Cases
(`parse components`, `parse invalid`, `parse valid`, ...). All of them run,
each still a distinct logical Case.

`--file FILE` may be repeated. Each occurrence must independently match at
least one authoritative Case, otherwise the invocation fails before scheduling.
The matches of all occurrences are combined as a union: a Case selected more
than once runs once, and selected Cases keep the canonical plan order rather
than the order of the `--file` arguments.

Selection happens after the authoritative plans are materialized and before
progress counting and scheduling. Each selected Case keeps its existing
metadata, expectations, resource requirements and execution authority and then
follows the ordinary Test Tool pipeline. `--file` does not change the meaning of
`--jobs` or `--resource-catalog`, fresh-Process isolation, result
classification, progress or exit status; it only reduces which Cases are
executed.

## `--directory`, `--list-cases`, and `--case`

Three further options refine the same authoritative plans. Like `--file`, they
use separate-token forms only; attached forms are ignored.

**`--directory DIR`** (repeatable) selects every authoritative Case whose source
lies under `DIR`, recursively. It is a filter, not filesystem discovery: files
under `DIR` that no plan contains are not run. Each `--directory` must match at
least one Case. `--file` and `--directory` combine as a union, a Case selected
twice runs once, and plan order is kept.

```text
bin/protos test --directory protos/tests/library/semver
```

**`--list-cases`** builds the normal plans, applies any `--file`,
`--directory`, and `--case` selection, prints one JSON document on stdout, and
stops before progress, scheduling, or running any Test body:

```text
{"schema":"protos.test.cases/v1","cases":[{"ref":"v1.…","display":"…"}, …]}
```

Cases appear in authoritative plan order. `ref` is the stable Case reference;
`display` is presentation-only text for people and must not be parsed.

**`--case CASE_REF`** (repeatable) restricts execution, or a listing, to the
discovered Cases whose `ref` matches exactly. A ref is opaque: copy it from
`--list-cases` output rather than building it. A malformed, repeated, unknown,
stale, or out-of-scope ref fails the invocation before any Case runs.
Selected Cases still run in plan order, regardless of argument order.

```text
bin/protos test --directory protos/tests/library/semver --list-cases
bin/protos test --case v1.… --case v1.…
```

None of these options changes `--jobs`, isolation, result classification, or
exit status; they only reduce which Cases run.

### Suite-native Cases

Many current corpora, including the Standard Library suites under
`protos/tests/library/`, are *suite-native*: each source declares its own Cases
with `std:test/test` and `std:test/assertions`, and the Test Tool discovers them
from the source's `tests` Array:

```protos
Assertions: import("std:test/assertions")
Test: import("std:test/test")
SemVer: import("std:semver/sem_ver")

tests: [
    Test("build metadata is ignored by precedence", () => {
        a: SemVer.parse("1.2.3+linux")
        b: SemVer.parse("1.2.3+windows")
        Assertions.require(SemVer.comparePrecedence(a, b) == 0)
    })
]
```

Each `Test(name, body)` is one logical Case. `Assertions.require(condition)`
signals `Assertions.AssertionFailure` when `condition` is `false`, and
`Assertions.signals(errorPrototype, body)` requires `body` to signal a matching
Error. A suite-native source runs only when it belongs to a registered corpus;
writing such a file elsewhere does not make `protos test` find it.

## Distributed sharding

Independent invocations can share a selected logical CasePlan:

```sh
protos test --shard-count 4 --shard-run 2
protos test --shard-count 4 --shard-run 2 --jobs 8
protos test --list-cases --shard-count 4 --shard-run 2
```

Shard indices are one-based. Both options must be absent, or each must occur
exactly once with a separate positive decimal ordinary Integer value satisfying
`1 <= shard-run <= shard-count`. Leading zeros and Integers larger than signed-64
are accepted exactly. Incomplete pairs, missing values, duplicate options,
malformed values, zero, negatives, out-of-range indices and attached forms such
as `--shard-count=4` fail in the existing Tool Error lane. There is no implicit
environment configuration.

Sharding applies global round-robin **after** file/directory source selection and
exact `--case` selection. Zero-based position `i` in the final selected plan goes
to shard `i mod N + 1`. The position never resets at a source, suite or corpus
boundary; CLI argument order does not define plan order. Each shard preserves
canonical relative order. For five selected logical Cases:

```text
Shard 1: A, D
Shard 2: B, E
Shard 3: C
```

For the same ordered plan, all shards have a complete union and pairwise disjoint
CaseRefs, with counts differing by at most one. Equal counts do not guarantee
equal running times. Running one shard does not validate the whole corpus;
every required shard must complete successfully. Reproduce an assignment using
the same revision, corpus, selectors and shard configuration; changing the plan
can change assignments. `--jobs` controls local admission independently and never
changes membership. Use `--jobs 1` for serial local reproduction.

Each runner still discovers every in-scope source and validates every exact
reference and discovered identity before listing or scheduling, including Cases
assigned elsewhere. Existing catalog acquisition and suite-native resource
restrictions remain in force. A valid empty shard lists exactly
`{"schema":"protos.test.cases/v1","cases":[]}` or executes no bodies and emits
normal bootstrap output and `0 passed, 0 failed`, with exit code zero and no Case
progress groups. Explicit `1/1` is equivalent to unsharded selection.

Listing reports assigned Cases, not independently observed execution results.
Execution uses those same retained projections, the existing fresh Process per
Case and private output. Exit classification is unchanged. This is distribution
between independent invocations, with no distributed scheduler, automatic remote
placement or cross-run resource reservations.

The Makefile keeps the unsharded default and exposes independent count/index
controls. Every non-default configuration is forwarded to the Test Tool for
validation, including empty or invalid overrides:

```sh
make test-protos-suite \
    PROTOS_TEST_SHARD_COUNT=4 \
    PROTOS_TEST_SHARD_INDEX=2 \
    PROTOS_TEST_JOBS=1
```

## Repository development validation scopes

Public `protos test` remains unfiltered: without repository automation input it
executes the entire original registered suite. There is no new public CLI option.
The repository Makefile provides separate development gates:

| Command | Functional coverage |
| --- | --- |
| `make test` | Java, core/non-library Protos and foreign providers |
| `make test-protos` | Core/non-library Protos |
| `make test-protos-libs` | All registered Standard Library corpora |
| `make test-protos-lib LIB=toml` | Complete TOML corpus, including official cases |
| `make test-protos-lib LIB=markdown` | Complete Markdown corpus when registered |
| `make test-protos-foreign` | Independent foreign-provider validation |
| `make test-all` | Exhaustive Java, Protos and foreign-provider validation |
| `make check-all` | Existing check controls followed by the `make test-smoke` consumers, reusing the JVM package prepared by `make check` |
| `make test-smoke` | One JVM package, then selected Java smoke methods (direct Surefire) and complete Core/non-library Protos validation |
| `make test-java-smoke` | Bounded Java/JUnit smoke selection |
| `make test-java-core` | Complete ordinary Core Java/JUnit coverage |
| `make test-java-libs` | Complete ordinary Standard Library Java/JUnit coverage |
| `make test-java` | Complete ordinary Java/JUnit coverage |

Choose the gate by purpose:

| Purpose | Gate |
| --- | --- |
| Exhaustive validation of what a change affects | The complete focal corpora (`make test-protos-lib LIB=...`, `make test-protos`, specific Java tests) plus `make test` or `make test-protos-libs` as the affected scope requires |
| Local integrated check gate | `make check-all`, which is `make check` followed by the `make test-smoke` validations without a second package; it is **not** an alias for `make test-all` and does not replace affected regressions |
| Exhaustive local validation | `make test-all` |
| Exhaustive CI validation | Weekly and default manual CI dispatch over all libraries |
| Release validation | The release-aware exhaustive functional validation of the exact candidate (see `AGENTS.work/RELEASE.md`) |

Local scoped-target contracts:

- `make test-smoke` is the fast local feedback entry point.
- The Java smoke selection contains 40 existing methods across 22 test classes.
- The Protos portion of `make test-smoke` is the complete Core corpus, not a
  sampled corpus.
- The Java Core (`make test-java-core`) and Java Standard Library
  (`make test-java-libs`) selections are complementary.
- Java scope ownership is maintained in the Makefile and is independent of the
  Java source-directory layout.
- Core retains the existing serial-only Java test lane.
- The Java Standard Library selection does not execute the corresponding
  ordinary Protos Standard Library corpora. Use the existing
  `make test-protos-lib LIB=...` target for a particular Protos library.
- The new local targets do not replace required integrated validation.
- Do not put Maven selector overrides (such as `-Dtest=...`) in `MVN_FLAGS` when
  invoking the fixed-scope targets.
- Distributed CI continues using its existing complete Java coverage and
  sharding protocol.

The `library:source` scope selects the seven source-analysis suites in the mixed
conformance corpus. They are included by `libraries` and `all`, excluded by
`core`, and presented in separate per-source progress groups under
`conformance/standard-library/source/<source-basename>`.

The `library:i18n` scope selects the internationalization conformance sources
under `library/i18n/`, including the generated
`library/i18n/generated/cardinal-vectors.protos` suite. Like every ordinary
library owner it is included by `libraries` and `all`, excluded by `core`, and
presented in the single `conformance/standard-library/i18n` progress group:

```sh
make prepare-protos-tests
make test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=library:i18n
```

Individual owners include hierarchical names such as `math/integer`,
`math/linear-algebra`, `crypto/sha256`, `crypto/hmac_sha256`, `text/base64url`
and `network/ip-addresses`. Explicit `math`, `crypto`, `network` and `auth`
family selections select their registered modules. Unrecognized or ambiguous
shorthand is rejected. A requested library with no registered sources is rejected.

The common `prepare-protos-tests` preparation and `test-protos-suite` runner
remain available; the runner does no build and defaults to complete coverage.
Repository automation sets its internal `PROTOS_REPOSITORY_TEST_SCOPE` to `all`,
`core`, `libraries` or `library:<owner>`. This is internal automation input, not
a supported public Test Tool option. An absent input preserves public behavior;
empty or invalid input fails through the existing Tool Error lane.

Ownership uses corpus identity and `Manifest.casePath`, including `library/`
sources inside mixed conformance. Package Tool tests stay tooling-owned even
when they use TOML or another library. Selection projects original authoritative
source entries before logical discovery, then intersects file/directory selectors.
Only selected source modules are evaluated for discovery. Exact CaseRef selection
and global round-robin sharding follow discovery. Scope selection changes neither
CaseRefs, execution authorities, isolation boundaries nor progress groups.

For distributed selected validation, use the same scope on every worker:

```sh
make prepare-protos-tests
make test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=library:toml \
    PROTOS_TEST_SHARD_COUNT=4 PROTOS_TEST_SHARD_INDEX=2 PROTOS_TEST_JOBS=1
```

All four shards are required to validate that scope. Repository CI uses a
static scope-specific shard count: two shards for `core`, six for `libraries`
and four for each selected `library:<owner>` scope, with two workers per shard.
CI obtains listings and executes shards with precisely the same scope and that
scope's count; reproducing a CI shard requires the same revision, scope, count
and index. Listing timings recorded by CI are diagnostics only and never affect
partition membership. Its shared impact selector chooses
core, core plus conservative affected library dependencies, or exhaustive coverage.
Unknown impact selects exhaustive validation. Scope/revision-bound evidence is
required at aggregation; libraries outside the selected scope are `NOT SELECTED`.
Weekly exhaustive CI and the default exhaustive manual dispatch cover all libraries.
Release-aware B5 requires exhaustive functional validation for its exact candidate
and reuses its identity-verified portable archive for foreign-provider tests, so
ordinary development packaging cannot overwrite the release candidate.
Native and compilerability gates retain their independent responsibilities.

To register a new library corpus, keep using the authoritative manifest or
`RepositoryCorpusPlans.protos` and its existing suite/corpus authority. Register
its canonical owner/convention in `RepositoryTestOwnership.protos`; mixed
conformance sources use `library/<owner>/...`, dedicated sources use
`<owner>/...` within `protos/corpus/library/<owner>`. Unknown or contradictory
ownership fails the audit. Markdown follows these conventions automatically once
registered. Keep host-side impact dependencies conservative in
`scripts/validation_impact.py`; an unknown mapping requires exhaustive validation.
Do not add parallel registrations or classify by test names or progress groups.

## Repository test registration integrity

Registration in the repository corpus stays explicit. Adding a new suite-native
source under `protos/tests/` therefore also means adding it to the plan that owns
its corpus: the corpus `manifest.tsv`, or the corpus entry in
[`RepositoryCorpusPlans.protos`](../../../protos/tools/test/RepositoryCorpusPlans.protos)
for the Standard Library suites. Until then, no plan contains it, so `protos test`
never runs it. `--file` and `--directory` cannot work around this: they filter
the existing plans and never discover files.

The ordinary Java test run of `make test` includes a registration integrity
check. It compares the physical `.protos` sources with the registrations of the
real repository plans, using
[`RepositoryCorpusAudit.protos`](../../../protos/tools/test/RepositoryCorpusAudit.protos).
The check rejects:

- a source that declares suite-native Tests but has no registration;
- a registration whose source no longer exists;
- the same registration listed twice;
- a source that no ownership boundary accounts for.

The check runs no Test body. It counts one registration per source, however many
logical Cases that source declares. One fixture source may be registered several
times only when each registration carries a distinct D133 project authority.

The integrity check covers two kinds of source differently:

- **Semantic tests executed by Protos.** These are the suite-native sources of
  the `library/`, `conformance/`, and `package-tool/` corpora, and every one of
  them must be registered.
- **Fixtures and internal tests owned by Java/Truffle.** These must be accounted
  for by their owner, but they are never registered:
  - sources under `tooling/`, `parser/`, `filesystem/`, `cli/`, and
    `foreign-provider/`;
  - conformance sources whose JUnit owner needs host-specific filesystem,
    Process, stream, or lifecycle setup;
  - Package Tool project data and Java-hosted Package Tool cases;
  - auxiliary modules imported by suite-native sources.

## Testing an external project

`protos test --project PATH` tests one ordinary package project. Selection is
always explicit: `PATH` is resolved against the invocation working directory
(absolute paths are accepted), no ancestor directory is searched, nested
projects are never discovered, and an invalid project fails instead of falling
back to the repository corpus.

```text
protos test --project .
protos test --project . --group performance
protos test --project . --file tests/MathTest.protos
protos test --project . --directory tests
protos test --project . --list-cases
protos test --project . --case CASE_REF
protos test --project . --jobs 8
protos test --project . --shard-count 4 --shard-run 2
protos test --project . --allow-timing
protos test --project . --allow-network
protos test --project . --allow-resolver
protos test --project . --allow-network --allow-resolver
protos test --project . --allow-network --allow-timing --jobs 4
protos test --project . --fixtures tests/fixtures
protos test --project . --show-output
```

### A complete walkthrough

The checked-in
[pricing project](../../../protos/examples/modules/public-module-pricing/README.md#testing-the-package)
is the canonical runnable example. It adds a `tests.toml` to an existing
package without changing its `package.toml` or `protos.lock`, and each of its
test sources demonstrates one part of this section:

| Source | Group and grant | Demonstrates |
|---|---|---|
| `tests/PricingTest.protos` | `default` | `self:Prices` imports, several Tests in one SOURCE, a Test receiving `environment`, absent optional slots |
| `tests/OutputTest.protos` | `default` | Captured `environment.stdout`/`environment.stderr`, shown with `--show-output` |
| `tests/FixtureTest.protos` | `fixtures`, `--fixtures tests/fixtures` | Read-only fixture reads, metadata, `null` for absence, rejected creation |
| `tests/TimingTest.protos` | `timing`, `--allow-timing` | Monotonic samples without thresholds |
| `tests/NetworkTest.protos` | `network`, `--allow-network` | Loopback TCP on an automatically allocated port |
| `tests/ResolverTest.protos` | `resolver`, `--allow-resolver` | Host-local `localhost` resolution without Network |

Run the default group from the project directory with
`protos test --project .`; its two sources appear as two progress groups,
`root/default/tests/PricingTest.protos` and
`root/default/tests/OutputTest.protos`. Each optional group is run with its
own grant, for example `protos test --project . --group network --allow-network`.
These grants belong to the external-project Cases; they are not application
permissions of the Test Tool Process.

### Project requirements

The project root must contain:

- a valid `package.toml`;
- a `protos.lock` consistent with it;
- a `tests.toml` test descriptor directly in the root.

The package is prepared exactly as for `protos run`: the Package Tool validates
the manifest and lock, and locked external dependencies are taken only from
already available verified local materializations. The Test Tool never
installs, downloads, updates or newly resolves a dependency.

### The `tests.toml` descriptor

```toml
test-manifest-version = 1

[groups]
default = ["tests/MathTest.protos", "tests/CollectionTest.protos"]
integration = ["tests/IntegrationTest.protos"]
performance = ["tests/MarkdownPerformance.protos"]
```

- The root table has exactly `test-manifest-version` (the Integer `1`) and
  `groups`.
- `groups` must contain `default`. A group name starts with a lowercase ASCII
  letter followed by lowercase ASCII letters, digits or hyphens.
- Each group is an Array of package-relative SOURCE paths: canonical,
  `/`-separated, without empty, `.` or `..` components, absolute spellings,
  backslashes or NUL, ending in `.protos`, and never a `module.protos`
  initializer. Each path must name a SOURCE of the root package itself; a path
  beneath a nested package is rejected.
- A source is registered at most once across all groups. Each group keeps its
  declared order.

The complete descriptor, including every registered source of every group, is
validated before the selected group (`--group`, default `default`) is chosen.
Sources of unselected groups are validated as registrations but their
declarations are never evaluated. An unknown group is a configuration error.

**Registration is not filtering.** Only registered sources are tests.
`--file` and `--directory` keep their usual meaning — they select among the
selected group's registered sources, as a union, relative to the invocation
working directory — and a file that exists but is not registered in the
selected group is rejected rather than run.

### Modules and dependencies

Each registered source is evaluated as a root-package SOURCE module through the
prepared package resolver, with the same import rules as a package application:
`std:` for the Standard Library, `self:` for root-package MODULEs, relative
SOURCE imports such as `../support/Helpers.protos` inside the root package, and
`dep:alias/Export` only for exported MODULEs of locked dependencies. Dependency
private sources and the Test Tool's own sources are never importable.

### Discovery, identity and selection

Discovery evaluates each selected declaration once without any authority and
projects its ordered `tests` signature; no Test body runs and no Case
environment exists. The project corpus identity is derived from the PackageId,
which the Package Tool treats as an opaque non-empty String:

- `project/corpus/<package-id>` when the PackageId already satisfies the
  CorpusId grammar (`/`-separated segments of lowercase ASCII letters, digits,
  `.`, `_` and `-`, each starting with a letter or digit) and does not begin
  with the reserved `0/`; for example `protos-website` becomes
  `project/corpus/protos-website`;
- otherwise `project/corpus/0/` followed by the lowercase hexadecimal UTF-8
  bytes of the complete PackageId; for example `Org/Example` becomes
  `project/corpus/0/4f72672f4578616d706c65`. A PackageId beginning with `0/`
  is always encoded, so a literal PackageId never collides with an encoded one.

CaseRefs derive from that project corpus, the canonical source path and the
Test name only, so they are stable across checkout locations, project versions, group
membership and declaration reordering. `--list-cases` prints the usual
`protos.test.cases/v1` document and executes nothing. `--case`, sharding and
`--jobs` behave exactly as in repository mode; a valid empty shard succeeds.

### Progress in an external project

After selection and sharding, every retained Case is presented in the progress
group of its registered SOURCE. A label has the shape
`package-id/group/source-relative-path`:

```text
[example/default/tests/MathTest.protos] 0/4
[example/default/tests/render/RenderTest.protos] 0/2
[example/default/tests/MathTest.protos] 4/4 passed
[example/default/tests/render/RenderTest.protos] 2/2 passed
6 passed, 0 failed
```

- The complete project-relative path is kept, so sources with identical
  basenames in different directories are distinct groups.
- Only sources owning at least one retained Case are presented, in the order
  of their first retained Case; an empty shard presents no group.
- Each group has its own retained Case total, failure records and outcome. The
  final invocation summary aggregates every retained logical Case.
- Labels are diagnostic presentation only: they are neither selectors nor
  CaseRefs, and they never decide scheduling or execution.
- The package and source components use deterministic lowercase percent
  escaping where necessary: ASCII letters, digits, `-`, `.`, `_` and `~` are
  kept, `/` is kept only inside the source path, and every other UTF-8 byte,
  including `%`, brackets, whitespace and control characters, becomes `%`
  followed by two lowercase hexadecimal digits. The PackageId `Org Example/Site`
  is therefore presented as `Org%20Example%2fSite`. Labels stay unambiguous and
  terminal-safe; the PackageId itself, the CorpusId and the CaseRefs are
  unchanged.

### Fresh Process and the Case environment

Every Case runs in a fresh Process with fresh module state. The declaration is
rematerialized and its complete signature validated before the selected Test
is invoked as `selected(environment)`. The environment is an ordinary frozen
object:

| Slot | Present | Value |
|---|---|---|
| `stdout` | always | the Case's private captured standard output stream |
| `stderr` | always | the Case's private captured standard error stream |
| `timing` | with `--allow-timing` | the monotonic Timing capability |
| `network` | with `--allow-network` | an ordinary host TCP Network capability |
| `resolver` | with `--allow-resolver` | an ordinary host name Resolver capability |
| `filesystem` | with `--fixtures DIR` | an independently owned live read-only Filesystem rooted at `DIR` |

No other authority is ambient: there is no `process`, default Filesystem,
Clock, Entropy or external execution capability, Network and Resolver exist
only when explicitly granted, and the declaration itself never sees the
environment. An absent slot is really absent (`environment.hasSlot("network")`
is `false`); it is not a slot bound to `null`, and it is different from passing
an explicit `null` argument to a library operation.

```protos
Test: import("std:test/test")
Assertions: import("std:test/assertions")
Files: import("std:io/files")

tests: Array(
    Test("reads a fixture", (environment) => {
        text: Files.readAllText(
            environment.filesystem,
            Path.relative().child("data.txt"),
            Encoding.UTF8
        ).value()
        TextWriter(environment.stdout, Encoding.UTF8).writeLine(text).value()
        Assertions.require(text != "")
    })
)
tests.freeze()
```

### Network and Resolver grants

`--allow-network` and `--allow-resolver` are independent, default-off,
valueless Test Tool options, each accepted at most once and only together with
an explicit `--project`; they may appear before or after it. A spelling such as
`--allow-network` consumed as the literal value of another option (for example
`--project --allow-network`) is that value, never a grant. Attached forms
(`--allow-network=...`) and duplicates are option errors. Given before the
`test` subcommand they are ordinary application permissions, which are not
available to bundled Tools.

- They grant nothing to the Test Tool Process itself. Each admitted external
  project Case receives its own capability as `environment.network` or
  `environment.resolver`, published only after its declaration was
  rematerialized and its signature validated. Discovery, listing
  (`--list-cases`), valid empty shards and Cases that never reach execution
  receive nothing.
- They are independent: `--allow-network` implies no Resolver and
  `--allow-resolver` implies no Network. Operations on numeric IP addresses,
  such as the loopback `IpAddress(4, 2130706433)`, need no Resolver.
- Network is ordinary host TCP authority, not a loopback-only sandbox: trusted
  test code can reach any destination the host itself permits. Grant it only to
  test code you trust.
- Resolver lookups use the host name service; its caching remains subject to
  the existing host contract, so do not assume any public DNS answer, ordering
  or address-family set in a test.
- Listen with `port: null` to obtain an automatically allocated port and read
  it with `localPort()` while you retain the listener; this avoids fixed-port
  conflicts between concurrently running Cases.
- Cases keep their fresh Process isolation: connections, listeners and the
  Resolver of one Case are retired with that Case's Process and never affect
  another Case. Physical host infrastructure, such as the networking poller,
  may be shared by the Cases of one invocation.
- Existing cancellation and Timing observation semantics are unchanged: a
  deadline observed with `--allow-timing` never cancels or aborts network work,
  and the Test Tool never forcibly interrupts a running Case.

```protos
Test: import("std:test/test")
Assertions: import("std:test/assertions")
IpAddress: import("std:network/ip_addresses").IpAddress
IpEndpoint: import("std:network/ip_endpoints").IpEndpoint

loopback: IpAddress(4, 2130706433)

tests: Array(
    Test("echoes over loopback", (environment) => {
        network: environment.network
        listener: network.listenTcp(ipVersion: 4, address: loopback, port: null).value()
        (() => {
            accepting: listener.accept()
            client: network.connectTcp(IpEndpoint(loopback, listener.localPort())).value()
            server: accepting.value()
            client.write(Encoding.UTF8.encode("ping")).value()
            Assertions.require(Encoding.UTF8.decode(server.read(4).value()) != "")
            server.close().value()
            client.close().value()
        }).ensure(() => { listener.close().value() })
    }),
    Test("resolves the local host", (environment) => {
        addresses: environment.resolver.lookupAddresses("localhost").value()
        Assertions.require(addresses.size() >= 1)
    })
)
tests.freeze()
```

### Fixture directories

`--fixtures DIR` explicitly authorizes an ordinary, live, read-only Filesystem
over a controlled namespace. `DIR` is resolved relative to the project root (an
absolute `DIR` must also name a directory at or beneath the project root);
`--fixtures .` selects the project root itself. The project root you pass to
`--project` and every component from it down to `DIR`, including `DIR` itself,
must be an ordinary directory: a symbolic link, junction or other reparse
indirection on that route, including a project root that is itself a link, is
rejected before any Case runs. Only the directories above the project root are
trusted as given.

The grant relies on the host keeping the authorized namespace controlled while
the run lasts:

- the fixture root, its ancestors and its mounts stay where they are;
- nothing, whether a Case, the host, another grant or another process, puts a
  symbolic link, junction, device or other special entry in place of an entry
  an operation is walking through, or moves such a directory out of the
  fixture tree while an operation uses it;
- a file being opened changes at most between missing and an ordinary regular
  file, never into a special entry; and
- unwanted mounts, aliases and pseudo filesystems are kept out of the fixture
  tree.

These are conditions you provide, not checks the Test Tool performs: it makes
no claim of protection against a hostile process concurrently rearranging the
namespace. Contents are live, not snapshots: edits, and replacement of a
regular file by another regular file, are visible to later operations, while a
File that is already open keeps reading the file it opened. Stable mounts and
hard links inside the fixture tree are part of it.

Each selected Case receives its own independent read-only Filesystem
capability, released together with any File still open when the Case ends. With
it, the `std:io/files` operations `metadata`, `exists`, `isFile`,
`isDirectory`, `isLink`, `walk`, `glob`, `readAllText`, `readAllBytes` and the
source side of `copy` and `copyTree` work as documented: links are observed and
never followed, a missing entry or missing parent directory reads as `null`, and
an intermediate link or file, denied access or an invalid name fails with
`IOError`. Every mutation fails: writes, creation, removal, replacement,
directory creation, timestamp changes and copies into the fixture.

Listing and valid empty shards do not provision unused Case grants. Discovery
and declaration signature validation receive no Case fixture authority.
Fixture authority remains separate from package and module resolution.

An empty selected group is a configuration error; a valid empty shard of a
non-empty selection succeeds.

### Captured output

Without `--show-output` captured output is not printed. With it, after every
Case finished, the Test Tool prints each Case's captured streams to stdout in
logical Case order, passing and failing alike, each under a trusted header
naming the opaque CaseRef and stream. Every captured payload line starts with
the fixed marker `| `, so guest output can never imitate a header:

```text
[output] v1.5b2270726f6a656374... stdout
| markdown-parse-ns 1834201\n
| [output] v1.forged stdout\n
[output] v1.5b2270726f6a656374... stderr
```

Bytes are escaped reversibly: printable ASCII stays readable, a backslash is
`\\`, LF, CR and TAB are `\n`, `\r` and `\t`, and every other byte is `\xHH`. A
line break follows each `\n` escape for readability only; removing the `| `
marker and those line breaks restores the escaped stream. Raw terminal control
sequences are never emitted. A Case that failed without capture shows nothing.

### Functional and performance groups

Groups separate workloads without changing identity. A performance group is an
ordinary group whose Tests measure what they need with explicitly granted
Timing and report it on their own captured stdout; the Test Tool applies no
thresholds and has no benchmark framework:

```text
protos test --project . --group performance --allow-timing \
    --fixtures tests/fixtures --show-output --jobs 1
```

### Errors and exit status

Results and exit codes are the same as in repository mode: `0` when every Case
passed, `1` for a guest failure or a configuration/project error (an invalid
project, lock, descriptor, group, selector or grant), and `3` for an
infrastructure abort.

## Interactive presentation (`--tui`)

`--tui` presents a run on the controlling terminal instead of the plain
progress lines. It is always explicit: the Test Tool never selects it from
terminal availability, environment variables, CI, an IDE or redirection.

```text
# Native executable: the foreign provider is integrated
protos test --tui --jobs 4

# Portable JVM distribution: load the official provider before "test"
protos --foreign-provider-path /path/to/official-ffm.jar test --tui --jobs 4

# External project
protos test --tui --project . --group default
```

### Selection and prerequisites

- `--tui` must be the **first argument after `test`**, given once, without a
  value. Any other placement, a repetition or `--tui=...` is reported as
  `Test tool error: ...` with exit `1` before any corpus, Screen or Case
  exists. The operand of a value option, such as `--file --tui`, is an
  ordinary value, never the selector.
- `--tui` cannot be combined with `--list-cases` (also exit `1`, before
  anything runs).
- General launcher usage errors and prohibited application options keep exit
  `2`.
- The Screen needs the system `libncursesw.so.6` and `libc.so.6` and a
  controlling terminal. The Native executable integrates the provider; the
  portable JVM distribution needs `--foreign-provider-path` before `test`.
  `--foreign-provider-path` is accepted for the Test Tool only together with
  `--tui`; `--inspect`, `--allow-library` and the application grants stay
  unavailable to the Test Tool.
- There is no fallback. When the Screen cannot be acquired, for example
  without a terminal or provider, the invocation fails with exit `1` before
  any Case runs.

### Colors

The interactive Screen is acquired with the extended color plan of the
modern widget presentation plus the Tool's own classification colors, so on a
256-color or direct-color terminal titles, borders, focus and the PASS, FAIL
and INFRA labels use the extended palette. The text labels stay the
authoritative indication: on 8- or 16-color terminals the colors approximate,
and on a monochrome terminal only text and reverse video remain. No `TERM`
setting or terminal-specific option is needed, and colors never affect Case
classification, admission or control.

### Independent authority

The Test Tool itself receives the two fixed native libraries and the host
Timing capability it needs for its own Screen. **Cases do not inherit these
grants**: Case discovery, rematerialization and execution use a separate
shared runtime host with the ordinary configuration, exactly as without
`--tui`, so neither `ffi:ncursesw` nor `ffi:libc` is authorized for a Case.
A Case still receives Timing when, and only when, its own explicit
`--allow-timing` grant is given; `--allow-network`, `--allow-resolver` and
`--fixtures` likewise stay independent and work as before.

### Live view and inspection

The dashboard shows state, selected/admitted/completed progress, in-flight work,
PASS/FAIL/INFRA, queued counts (not-run after permanent Stop), monotonic
elapsed seconds, running Cases and recent failures. It adapts between wide, compact and minimal compositions using
ordinary `std:ui` regional widgets in their modern appearance. Color supplements
visible focus, disabled markers, labels and progress; every state is also shown
as text.

Each frame chooses from measured widget minima, top to bottom:

1. A pending Stop confirmation is reserved first, complete with its message
   `Stop admission? Admitted Cases will drain.` and both Yes and No. When no
   permitted composition can show all of it, the confirmation is cancelled;
   an invisible prompt can never be accepted with `y`.
2. Otherwise the controls: Pause, Resume, Stop and Failures in one row, or the
   same four Buttons as Pause/Resume over Stop/Failures in two rows when one row
   does not fit, or no controls at all. Each arrangement keeps its own focus.
3. The largest header that still leaves room for that reservation: wide
   (title, status, counts, PASS/FAIL/INFRA, progress), compact (one counts
   line), or a one-line status that always starts with the state, even at 1x1.
4. Only the remaining rows hold the Running and Recent failures panels; either
   may be absent. They show actual references, `... N more running` style
   summaries only when needed, and truthful empty states: `No running Cases.`
   and `No failures yet.`, which never claims that a stopped or partial run
   passed.

Adjacent references of the same retained source association are grouped:
the first shows `selector | sourcePath | corpus`, following ones only the
selector, but only while the preceding context was displayed completely;
clipped context is repeated. Grouping uses the exact association identity,
never path or corpus text.

Controls and confirmations become active only after the frame showing them is
published; resize invalidates them until the next frame. All of this is
presentation only: admission, Pause, Resume, Stop, results, captured output and
the noninteractive Tool output are owned by the authoritative runner and do
not change with geometry.

| Key | Effect |
|---|---|
| `p`, `r` | Pause admission / Resume; `r` remains available on minimal geometry and during live inspection |
| `s` | Request Stop; Cases keep running while confirmation is pending |
| `y`, `n`, Escape | Confirm a visible published Stop prompt / reject it |
| Tab, Enter/Space | Navigate/activate the controls actually visible |
| `i` | Inspect available failures during execution |
| Up/Down, Enter | Select failure / inspect; in detail scroll rows of this block |
| Left/Right | Previous/next 256-byte block; across a stream boundary select stdout/stderr at block zero |
| `v` | Toggle Readable/Raw, retaining the source byte anchor |
| Escape/Backspace | Return from detail to list, then to the live dashboard |
| `q` | Return from live inspection; after the run, dismiss final inspection |

Pause closes admission immediately; it does not suspend admitted Cases. State is
PAUSING while they drain, then PAUSED when none remains in flight. Resume works
from either state and never cancels a Future to notify lanes. Stop permanently
closes admission after explicit confirmation from a prompt that has actually
been published at the current geometry. `s` followed immediately by `y` before
publication cannot confirm. Resize invalidates the prompt; invisible controls
cannot activate. Stop is STOPPING while admitted Cases drain and STOPPED after
the runner barrier. Pause/Stop have no effect after the last reservation;
natural completion prevails. An empty plan completes normally.

Stopped summaries distinguish selected, completed, PASS, FAIL, INFRA and not-run.
Unadmitted Cases have no result, lifecycle event or execution grant. Incomplete
groups never report fully passed. Stop with unadmitted work exits 130, or 3 if
INFRA occurred. Ctrl+C retains its independent host interruption path.

Failures are available live in completion order; recent failures show newest
first. After draining, the list switches to logical Case order while preserving
the selected exact CaseRef, stream, mode and byte anchor. Duplicate visible names
do not merge identities. Capture blocks retain the original Bytes, with no full
capture copy, global line index or scan through an enormous preceding line.
Readable suppresses LF escapes but preserves physical breaks, without adding an
empty row when an LF coincides with the end of a full-width row. Raw includes
`\n` escapes and physical breaks. Both escape all other controls and invalid UTF-8;
ANSI is never interpreted. Trusted headers show stream, mode, source offsets,
continuation and unavailable versus empty; matching captured text stays payload.
Resize and mode change rebuild only the selected block around the same byte.

Elapsed starts before the first frame and freezes at the runner barrier, excluding
final inspection. Frames consume at most eight zero-timeout events and publish
only on dirty state, resize or changed whole second. The existing independent
watchdog remains armed only with in-flight work: starts do not reset its deadline,
terminal progress rearms it, and it reports at most eight names plus omissions.
There is at most one presentation timer and one shared pause timer. Known
presentation failure reopens temporary pause, never permanent Stop. Unexpected
presentation-child termination also releases a temporary pause so the runner can
reach its terminal barrier and the existing child Future can propagate the
original failure or cancellation.

Complete success and Stop without FAIL/INFRA publish final counters and close
without waiting. With failures, final inspection follows the child-terminal
barrier. Screen closes before ordinary summaries and `--show-output`, whose
format and escaping remain unchanged. No mouse, Case reexecution, editing,
clipboard, implicit backend choice or additional Case authority is provided.

Opaque CaseRefs remain the internal identities for selection and captured-output
attribution. Their spelling and the existing machine-readable and captured-output
protocols are unchanged; presentation identities come directly from the CasePlan.
A missing diagnostic consumes no row. For example, the existing deliberately
failing example can show this detail view when the geometry permits:

```text
FAIL reports a deliberate failure
tests/FailingTest.protos
corpus: project/corpus/test-tool-tui-example
(up/down: rows, left/right: blocks/streams, v: mode)
[stdout readable 0..19]
computed 1 + 1 = 2
```

From the checkout root, use an **already built Native distribution** explicitly:

```sh
/path/to/native-distribution/bin/protos test --tui --project protos/examples/test-tool-tui --group default
```

The checkout's `bin/protos` launcher selects the JVM path unless a Native
distribution payload is present in the appropriate installation layout. For JVM
execution, keep the explicit official `--foreign-provider-path` shown above.

### Watchdog and limitations

The stalled-Case diagnostic is written to standard error independently of the
Screen. On an interactive terminal it may disturb the display; the next live
frame repaints it, but a diagnostic written after the last frame is not
repaired. Nothing is guaranteed in real time.

### Presentation failures

- **Before execution**: a selector error, an unavailable provider or
  terminal, or a failure to publish the first frame stops the invocation with
  exit `1` before any Case runs. There is no fallback to plain progress.
- **During a run**: when the terminal fails while Cases are running, the
  failure is recorded, no further frame is published and terminal restoration
  is attempted immediately, while the already-started Cases keep running to
  their end. A disconnected or broken terminal may not be restorable; a failed
  restoration is reported as a secondary presentation error. The final
  summaries are written as usual.

### Interrupting with Ctrl+C

Pressing Ctrl+C, or sending `SIGINT` to the `protos` process, while a `--tui`
run is in progress or while the failure view is open interrupts the run in
an orderly way:

- The interrupt requests cooperative cancellation of the Test Tool's own run.
  No further frame is published, the failure view stops waiting for keys
  within its bounded input wait, and the Tool's ordinary cleanup restores
  the terminal: the alternate screen is left and the original terminal modes
  return, so no `stty sane` is needed.
- Cases that were already started are not killed. Interrupting stops waiting
  for them; the process exits once they have drained, which may happen after
  the terminal was restored.
- An interruption is not a Case result. It is never reported as a failed or
  INFRA Case or as a presentation error. The exit status is `130`, as usual
  for Ctrl+C, unless the Tool itself failed, in which case its own error and
  exit status are reported.
- A repeated Ctrl+C while cleanup is in progress is ignored; the terminal is
  still restored first.

Restoration relies on cooperative cancellation. Code that never suspends,
such as a long native call, is not stopped immediately, and a process ended
by a signal that cannot be handled (for example `SIGKILL`) or by a crash
cannot restore the terminal. Without `--tui`, Ctrl+C keeps its existing
behavior.

### Exit status

Case exit codes are unchanged: `3` when any Case is INFRA, otherwise `1` when
any Case failed, otherwise `0`. A presentation failure, including a failed
restoration, is reported separately on standard error as
`Test tool presentation error: ...` (and `Test tool presentation secondary
error: ...` for later failures). It turns an otherwise successful exit `0`
into `1`; it never changes a Case result, never counts as a failed Case and
never replaces an INFRA exit `3`. An accepted Ctrl+C interruption exits with
`130` (see above).

## What `protos test` does not mean yet

With the current published executable surface:

- it does not recursively discover every repository `*.protos` test;
- it does not discover project tests: only `tests.toml` registrations are
  tests, and `--project` is never inferred;
- it does not expose the D122 suite graph as a public CLI selection surface;
- `--jobs` does not mean "number of Actors" or "number of host threads";
- manifest ordering remains semantically relevant even when cases overlap.

## Results and exit status

`protos test` has more than one failure lane. The final process status is useful
for automation, but it should be interpreted together with the diagnostic lane
that produced it.

For a normally completed Test Tool invocation, bundled Protos aggregates every
owned plan that actually executed. The primary conformance plan remains the
compatibility payload, but it is **not** the only plan that can make the command
fail.

| Outcome | Meaning | Current CLI exit |
|---|---|---:|
| completed; every executed owned plan healthy | ordinary successful test run | `0` |
| completed; at least one ordinary guest/test failure | tests ran normally, but one or more tests failed | `1` |
| infrastructure-aborted | the Test Tool could not complete normal execution because an admitted resource/provider attempt reached infrastructure failure | `3` |
| unexpected Test Tool/runtime failure | internal/tool implementation failure rather than a structured Test Tool outcome | `70` |

The completed classification is invocation-wide. A failure in `actor`, `group` or
`package-toml` affects the command just as a failure in `main` does. An ordinary
guest/test failure does not by itself stop later owned plans from running.

Infrastructure abort is different. D108 fail-stop prevents later work from being
admitted once the invocation reaches that condition, and exit `3` has precedence
even if ordinary guest/test failures were already produced earlier.

### Configuration and Tool-policy errors are not completed test failures

There is one important current CLI distinction around exit `1`.

Some failures happen before the Test Tool can return a completed `TestRunOutcome`.
For example, an invalid selected `--jobs` value or an invalid Tool-owned
configuration/schema can signal an ordinary Test Tool Error. The bundled-tool
host reports that lane as:

```text
Test tool error: ...
```

and currently returns exit `1`.

That is **not** the same thing as:

```text
TestRunOutcome.status = "completed"
exit = 1
```

from an ordinary failed test run.

Therefore automation that needs to distinguish "a test failed" from "the Test
Tool rejected its configuration" must also inspect the diagnostic class/text;
the numeric exit alone is not sufficient for that distinction today.

The driver retains exit `2` for its CLI usage-error lane, but the Test Tool's
historical argument projection is intentionally permissive: unknown Test Tool
tokens are currently ignored, while invalid values of selected Tool options are
Tool Errors rather than a new generic usage classification.

## Guest failure and infrastructure failure are orthogonal

A guest program can fail its expected test without anything being wrong with the
Test Tool infrastructure.

Conceptually:

```text
test executes
    |
    +-- observation matches expectation
    |       -> guest/test PASS
    |
    `-- observation does not match expectation
            -> guest/test FAIL
```

That is ordinary completed Test Tool policy.

Infrastructure evidence belongs to a separate lane. A provider/provisioning,
transport, terminalization, cleanup or unsafe-capacity failure must not be
invented as a failed guest test.

The stable infrastructure-abort payload preserves these categories separately:

```text
executedCaseRuns
ordinaryUnsupportedCount
infrastructureAttempts
cutoverNotAdmittedCases
retainedUnsafeReservationCount
```

Already-produced guest CaseRuns remain real guest evidence even if a later
cleanup/infrastructure failure changes the invocation status to
`infrastructure-aborted`.

Likewise, a case that was never admitted after fail-stop is not fabricated as a
failed test or an ordinary skipped test.

## Current infrastructure-abort CLI diagnostic

The current host-side reporter consumes the already-decided Test Tool outcome.
It does not recompute guest pass/fail policy.

For `infrastructure-aborted`, the current CLI writes a bounded summary to
standard error with this shape:

```text
Test infrastructure aborted
infrastructure attempts: N
cutover not admitted: N
retained unsafe reservations: N
```

The internal Test Tool outcome retains richer ordered evidence than these three
counts. The current human-readable CLI output is deliberately not a frozen
machine-readable report schema.

In particular, do not parse those prose lines as a durable JSON/JUnit-style API.
A future structured reporter can project the same Test Tool evidence without
changing the `0` / `1` / `3` classification.

## Progress output

Test Tool progress is separate from guest standard output.

Guest `stdout` and `stderr` remain private captured streams for the individual
case execution. Test Tool progress is written on the Tool's own standard-error
channel.

Repository progress groups are human-readable diagnostics. They are not a
selection mechanism and do not transport CaseRefs.

Standard Library conformance sources in the mixed conformance tree present under
their authoritative library owner:

```text
conformance/standard-library/<canonical-owner>
```

for example:

```text
conformance/standard-library/html
conformance/standard-library/json
conformance/standard-library/text
conformance/standard-library/text/base64url
```

The owner comes from the existing repository ownership classifier, the same one
behind `PROTOS_REPOSITORY_TEST_SCOPE`, and keeps the complete canonical owner,
including qualified hierarchical owners. An ordinary library registered through
that classifier needs no separate progress descriptor. Unknown library sources
fail closed. Within the Standard Library section, which sits between
`conformance/io` and `conformance/language-surface`, the TOML, Markdown and XML
blocks come first, each official subdivision before its ordinary group, and
every other library group follows in canonical owner order.

UI and source-analysis conformance use independent per-source progress groups,
`conformance/standard-library/ui/<source-basename>` and
`conformance/standard-library/source/<source-basename>`. UI conformance sources
contain at most 50 Cases each; the library can grow by registering new sources.
Only sources with retained Cases contribute groups, in first-retained-Case order
within their canonical owner's block. UI sources must lie directly in
`library/ui`; unsupported subdirectories fail closed.

`make test-protos-lib LIB=ui` still selects the entire UI library; `--file` selects
one concrete source. This subdivision affects only progress presentation: it
changes neither CaseRefs, planning, execution nor sharding.

Repository XML conformance progress uses `conformance/standard-library/xml`
for sources directly in `library/xml`. Official sources directly in
`library/xml/official/suite` use `conformance/standard-library/xml-official/<source>`,
where `<source>` is the authoritative filename without `.protos`, for example
`accept-00`, `reject-03` or `profile-reject-26`. The 1983 official Tests are
projected into 33 sources with at most 64 Tests per source. Only official sources
with retained Cases contribute subgroups, in first-retained-Case order within
the XML block. Catalog identities and selector directories do not
determine these subgroup names. TOML and Markdown official Cases keep their
selector-directory subdivision, and ordinary TOML and Markdown sources must lie
directly in `library/toml` or `library/markdown`. Unknown TOML, Markdown and
XML subdirectories fail closed.

The dedicated HTTP corpus keeps one group per admitted source, such as
`library/http/request-head`. Every other dedicated corpus keeps its label
derived from its suite, such as `library/uri` or `library/math/integer`, and
that label must agree with the authoritative owner of each source. Core
conformance groups such as `conformance/values` are unchanged.

Grouping is presentation only, after existing file, directory, scope, Case and
shard selection; only groups with retained Cases are displayed. It is
independent of execution ownership and changes no Case identity, scheduling,
Process isolation or result classification. The maintainer reported the
ordinary XML scope passing
105/105 under the former `data-text-test` label (117 seconds). On 2026-11-28
the maintainer reported 2088/2088 passing in 157.435 seconds using the ordinary
Test Tool with `--jobs 8`, including all 33 official groups and the ordinary XML
group. This is JVM acceptance of the selected XML profile; the remaining
independent acceptance obligations are documented in the XML guide.

Current progress records have shapes such as:

```text
[main] 0/N
[main] FAIL some/case.protos
[main] K/N
[main] N/N passed
```

or, for infrastructure failure:

```text
[main] INFRA some/case.protos
[main] K/N infrastructure-aborted
```

`FAIL` means the Case itself ran and failed (a guest failure, exit 1 unless an
infrastructure failure also occurred). `INFRA` means the Tool could not obtain
an ordinary Case outcome (exit 3). When the Tool can state why from the Case
completion alone, the post-run `INFRA` line adds a short reason, for example:

```text
[main] INFRA some/case.protos (case outcome transfer failed: NonTransferableValue)
```

This reason is printed when a Case returned a value that cannot be copied
into the Tool (such as a mutable object), when the Case could not be
rematerialized, or when its execution was cancelled. Other infrastructure
failures keep the compact line. Host exception details and stack traces are
never printed.

The final invocation summary reports aggregate passed/failed counts for normal
completion, or completed/failed counts plus `infrastructure-aborted` for the
infrastructure lane.

These records are useful to humans and CI logs, but physical case completion
order is still not the result-order contract. Logical TestPlan order remains the
stable evidence order.

## CI recipes

### Simple fail-closed CI

If the CI system only needs success versus non-success, use the command directly:

```sh
bin/protos test --jobs 2
```

The command returns non-zero for ordinary completed test failure, structured
infrastructure abort, or an unexpected Tool/runtime failure.

The repository's TOOL002 closure uses this Java-first / Protos-tool-second model:
Java/runtime validation is one stage, then the real public Test Tool command is
a separate fail-closed stage.

### Distinguish the major exit lanes

When CI needs to react differently to infrastructure abort, inspect the exit code
without trying to infer semantics from physical completion order:

```sh
set +e
bin/protos test --jobs 2
status=$?
set -e

case "$status" in
  0)
    echo "Protos tests passed"
    ;;
  1)
    echo "Protos tests failed or the Test Tool rejected configuration/policy" >&2
    exit 1
    ;;
  2)
    echo "Protos CLI usage error" >&2
    exit 2
    ;;
  3)
    echo "Protos Test Tool infrastructure aborted" >&2
    exit 3
    ;;
  70)
    echo "Unexpected Test Tool/runtime failure" >&2
    exit 70
    ;;
  *)
    echo "Unexpected protos test exit: $status" >&2
    exit "$status"
    ;;
esac
```

If your CI needs to distinguish ordinary failed tests from Tool configuration
errors within exit `1`, retain and classify the Test Tool diagnostic text as
well. Do not silently treat every `1` as an assertion/test mismatch.

### Do not key automation to completion timing

With `--jobs > 1`, independent cases may finish physically in a different order
from their manifest order. CI should use the final exit classification and
stable Test Tool evidence/reporting rather than treating "the first line that
finished" as authoritative.

## What is deliberately not a public reporting contract yet

The current Test Tool does not publish a stable JSON result schema, JUnit XML
mapping, retry/flaky classification, remote-worker protocol, hard timeout
recovery model or event-stream API.

Those can be added later without changing the current core classification:

```text
0  completed and healthy
1  completed with ordinary guest/test failure
3  infrastructure-aborted
```

Nor should a future richer reporter erase the distinction between guest evidence
and infrastructure evidence.

## Resource-guide status

For manifest-backed and `package-toml` plans, the Test Tool still applies the
ratified `resource-requirements.toml` join while planning. True absence of the
sidecar leaves the plan without added requirements; a present sidecar remains
fail-closed under the existing D094 acquisition, schema and D091
referential-join rules. This is retained planning/validation behavior only.

The current Test Tool does not execute resource-backed Cases. Every scheduled
Case runs through the logical Case runner, which fails closed if a Case carries
resource requirements. A parsed `--resource-catalog PATH` does not feed that
execution path, and no public resource provider, binding or reservation path
exists. This chapter therefore documents no resource-aware recipe.

## Where to go next

This chapter now covers the current Test Tool fundamentals plus the published
result/diagnostic/exit-status and CI surface.
