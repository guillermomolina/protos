# Experimental I190-A frontend bootstrap maintenance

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
