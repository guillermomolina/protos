# Interactive validation handoff

Explain expected cost before expensive checks. Wait for human results.
A success summary suffices. Request only evidence needed to diagnose failures.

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
`AGENTS.work/PUBLICATION.md`), local evidence and remote integration acceptance are distinct:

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

<!-- PERF005-B2 IMPACT-AWARE-TOOL-VALIDATION -->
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

<!-- PERF005-C RETIREMENT-CONDITION -->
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
