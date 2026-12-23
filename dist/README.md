# Protos portable development distribution

This directory owns the build-time layout for `DIST001` and the independent
prefix-aware Linux installer (`dist/install.sh`, I131, DIST019, DIST026).

For a published first-run installation, prefer the Native installer described
in [Try Protos](../docs/guide/00-try-protos.md). Its stable URL is
`https://raw.githubusercontent.com/protoslang/protos/main/dist/install.sh`;
the script selects a compatible published Native prerelease, verifies the
official manifest and ZIP, and activates a versioned tree under the selected
installation prefix. Re-running the same script checks for updates without changing
its URL. It installs the portable JVM distribution only with an explicit
`--portable`, never as a fallback, and never installs Java, GraalVM, or Maven.

The manual published-archive path is still available from
[GitHub Releases](https://github.com/protoslang/protos/releases), with
release-specific source/runtime identity in `RELEASE_MANIFEST.txt` and each
archive's metadata. The build commands below construct development artifacts;
they do not create Git tags or publish a GitHub Release. A development archive
remains unpublished until its separately approved release-candidate gates pass.

## Dedicated CI external-library interoperability

The `prepare` job compiles and packages the JVM product and Java tests once
with `make prepare-java-ci`. It publishes the verified compiled build and a
portable JVM distribution with one separately compiled external FFM provider.
Java, Protos and Native Image build consumers restore the selected compiled JVM
build instead of repeating the ordinary Maven compilation lifecycle.

The `protos-foreign` matrix runs nine independent partitions of the existing
foreign-provider plan against the same portable JVM distribution and provider.
The ordinary local `make test-protos-foreign` still executes the complete plan.
Only the existing optional real-compositor case may be unexecuted in the
ordinary CI matrix; the dedicated Fedora interoperability jobs must pass it.
Small external test fixtures may be compiled in partition-local workspaces;
no partition recompiles the product or the distributable FFM provider.

`native-image` builds the production Native Image and its compilation inventory
from the restored JVM build, then packages the exact executable through the
existing Native builder in Oracle Linux 10. `native-regressions` runs the existing
Native regression script against that re-located executable and uses the exact
portable JVM bundle from `prepare` for LSP parity, without rebuilding either
product. The separate quick-build TLS test image remains owned by `compilerability`.

The mandatory `interoperability-jvm` and `interoperability-native` jobs consume
the bundles from `prepare` and `native-image`, respectively. Each starts when
its own producer succeeds, independently of unrelated consumers. The
prebuilt digest-pinned Fedora environment compiles neither product nor provider.

Preparation verifies the candidate revision, implementation version, run ID and
producer attempt, canonical manifests, source/runtime contracts, ZIP structure,
modes and complete checksums. Downloads select immutable producer artifact IDs
and independently supplied manifest hashes. Foreign partition evidence binds
case identity and producer identity; the aggregate requires every partition,
the separate Native regressions and both real Fedora results.

Failed foreign partition diagnostics are retained in
`target/ci-logs/interop-foreign-provider`; result evidence is written to
`target/ci-foreign-evidence/result.json` only after a successful validated run.
The required PR check remains `protos-pr-exhaustive`.

See [the interoperability interfaces and local commands](../tools/ci_interop/README.md).

## Linux installer commands

Every command except `--list-releases` accepts `--prefix PATH`.

| Purpose | Command |
|---|---|
| Install or check for an eligible Native update | `sh dist/install.sh` |
| Install, update or switch to Portable JVM | `sh dist/install.sh --portable` |
| Switch from an active Portable JVM to Native | `sh dist/install.sh --native` |
| Inspect the published Portable JVM and its required Java | `sh dist/install.sh --inspect --portable` |
| Inspect the selected published Native identity and target paths | `sh dist/install.sh --inspect` |
| Verify the official ZIP without activation | `sh dist/install.sh --verify-download` |
| Show published numeric release tags | `sh dist/install.sh --list-releases` |
| Install a specific published version | `sh dist/install.sh --tag vMAJOR.MINOR.PATCH` |
| List retained versions and the active one (offline) | `sh dist/install.sh --list-installed` |
| Activate a retained version offline | `sh dist/install.sh --rollback --tag vTAG` |
| Delete one inactive, fully verified retained version (offline) | `sh dist/install.sh --remove-version --tag vTAG` |
| Deactivate the managed command, retaining installed versions | `sh dist/install.sh --uninstall` |
| Verify a local Native SNAPSHOT ZIP without installing (offline) | `sh dist/install.sh --inspect --local-native /abs/protos-X.Y.Z-SNAPSHOT-native-linux-x86_64.zip` |
| Install a local Native SNAPSHOT ZIP (offline) | `sh dist/install.sh --local-native /abs/protos-X.Y.Z-SNAPSHOT-native-linux-x86_64.zip` |

`vTAG` is `vMAJOR.MINOR.PATCH` for an official Native release,
`vMAJOR.MINOR.PATCH-jvm` for an official Portable JVM release, or a SNAPSHOT tag as
shown by `--list-installed`: `vMAJOR.MINOR.PATCH-SNAPSHOT+ID`, where `ID` is the
first 12 hex digits of the SHA-256 of the archive's verified `SHA256SUMS`
inventory. Bare `vMAJOR.MINOR.PATCH-SNAPSHOT` tags of installations made before
that identity was introduced remain recognized.

`dist/install.sh` is a distribution **consumer**, not a Native builder or a
publication command. It makes no implicit changes to the current shell's
`PATH`, host package manager, glibc, or shell profile, and never invokes
`sudo`.

### Installer contract

- **Prefix.** `$HOME/.local` for an ordinary user, `/usr/local` for effective
  UID 0, or the absolute `--prefix PATH`. Relative paths, `/`, `.`/`..`/empty
  components, newlines, and symbolic links in the prefix or in
  `bin`, `share`, `share/protos`, `share/protos/versions` are rejected.
- **Layout.** Command `<prefix>/bin/protos`; trees
  `<prefix>/share/protos/versions/<tag>/`; marker
  `.native-installer-managed` and lock `.installer.lock` in
  `<prefix>/share/protos/`. An existing command or data directory without the
  managed signature is never adopted, replaced, or removed.
- **Flavors (DIST026).** Native is the default. `--portable` and `--native`
  apply to install, `--inspect`, and `--verify-download`; lifecycle commands
  take the installed identity instead. While Portable JVM is active, an
  installation without either option is refused. Switching keeps both trees and
  never downgrades. An invalid Portable manifest entry is an error, not a
  reason to select an older release.
- **Portable JVM.** The archive root is `protos-<version>`; JARs may exist only
  at `lib/protos.jar` and directly under `lib/runtime/`, and `libexec` is
  refused. The full `SHA256SUMS` audit runs before activation, reuse, and
  rollback. The extracted `bin/protos` checks the exact Java runtime
  (`PROTOS_JAVA`, `JAVA_HOME`, then `PATH`) in the pre-activation smoke;
  `PROTOS_ALLOW_UNSUPPORTED_RUNTIME` is ignored. The Native glibc and
  architecture checks do not apply.
- **Wrapper.** A managed `sh` script containing only the validated tag and the
  escaped absolute tree path; it `exec`s that tree's `bin/protos` so the
  launcher resolves its own distribution root. It does not depend on `HOME`,
  preserves the caller's working directory and arguments.
- **Identity channels.** Official releases require `vMAJOR.MINOR.PATCH`,
  `artifact_kind=public-prerelease`, `public_release=true`, matching
  `release_tag`/`release_version`, and the verified published manifest and
  checksums. Local SNAPSHOTs require `vMAJOR.MINOR.PATCH-SNAPSHOT+ID`,
  `artifact_kind=development-native-distribution`, `public_release=false`,
  matching `implementation_version`, a 40-hex `source_revision`, a boolean
  `source_dirty`, an adjacent `.sha256`, exact internal `SHA256SUMS` coverage,
  and no `release_tag`/`release_version`. Identity keys must occur exactly
  once. SNAPSHOT installation never contacts the network.
- **Activation.** Under the lock: extract into a private (mode 700)
  `versions/.staging-<tag>-<pid>`, set the tree to `u+rwX,go+rX,go-w`, require
  the executables of the selected flavor, run the `--version` and `-e` smokes, move the tree
  into place without overwriting, then replace the wrapper with an atomic
  rename. Any earlier failure leaves the previously active version and wrapper
  intact. An existing version is reused only if its `SOURCE.txt` and
  `SHA256SUMS` equal the verified archive's (SNAPSHOT and Portable JVM trees
  also pass the full tree audit); otherwise installation fails without modifying it. Leftover staging
  paths are reported and never adopted or deleted. Official updates do not
  downgrade and do not replace an active SNAPSHOT; channels change only
  through `--rollback` or `--uninstall`.
- **Ownership.** The installer runs with `umask 022`. Managed paths must be
  owned by the effective user and not world writable; as root they must also
  not be group writable. No `chown` is performed.
- **Removal.** `--remove-version` refuses the active version, malformed tags,
  untrusted or symlinked trees, and any tree that fails the identity,
  exact-inventory, and SHA-256 audit. It requires a `PATH` with absolute
  entries only, deletes only inventoried regular files through
  `find -P ... -execdir` (names passed as `./name` arguments, never as shell
  code), never uses `rm -r` on a version tree, removes directories only when
  empty, and reports `version removal incomplete` when anything is retained.
- **Security limit.** The installer protects against stale, foreign, and
  symlinked content and simulated swap races, but shell and POSIX/GNU tools
  cannot fully exclude a malicious writer that already has write access to the
  managed tree during an operation. The ownership checks exist to refuse such
  trees before any operation.

## Which command

| Purpose | Command |
|---|---|
| Canonical exact-revision artifact set (Native + portable JVM + D064) | `make artifacts` |
| Publish that set's D064 to GHCR for its exact revision (explicit only) | `make artifacts-publish-d064` |
| Portable JVM distribution only | `make dist` |
| Build and verify portable archive identity and integrity (no tests) | `make dist-validate` |
| Public release preparation/publication (explicit decision only) | `dist/prepare_release.py`, `dist/publish_release.py` |

Building artifacts and publishing a release are separate operations. No build
command above creates a Git tag, GitHub Release, upload, or version
transition.

## Canonical exact-revision artifact set

`DIST010` defines one entry point that constructs every artifact for one exact
source revision:

```sh
make artifacts
```

Run it from a clean checkout inside the canonical Native builder environment
(Oracle Linux 10 with GraalVM Native Image pinned by `toolchain.json`
and built using the single `.devcontainer/Dockerfile`). It is substantially more expensive than `make dist`
because it includes a Native Image build.

`dist/build_artifact_set.py` refuses a dirty checkout, runs `mvn clean`, then
composes the existing builders (`make build-native`,
`dist/build_native.py`, `dist/build_portable.py`) in development mode, and runs
the Protos-owned D064 Standard Library documentation producer twice from the
same checkout, requiring byte-identical output. The result is:

```text
target/artifact-set/
├── protos-<version>-posix-jvm.zip
├── protos-<version>-native-<os>-<arch>.zip
├── protos-<version>-stdlib-documentation.json           (D064)
├── protos-<version>-stdlib-documentation-coverage.txt   (D067 coverage)
├── SHA256SUMS
└── ARTIFACT-SET.json
```

`ARTIFACT-SET.json` is a deterministic (no timestamp, sorted keys/entries)
envelope recording the repository, exact revision, project version, and, per
artifact, its kind, file name, SHA-256, and identity: the archive's platform
and toolchain identity from its `RUNTIME.txt`, or the D064 format and
provenance. Each archive's own `SOURCE.txt` and the D064 `provenance.revision`
must equal the set revision, be clean, and not be a public release.

The set is assembled in `target/artifact-set.partial` and renamed to
`target/artifact-set` only after the envelope verifies; any previous set is
removed before building starts, so a failed build leaves no complete-looking
set. To re-verify an existing set against its bytes:

```sh
make artifacts-verify
python3 dist/build_artifact_set.py --verify target/artifact-set --expect-revision <sha>
```

This set is local construction evidence. Durable exact-revision publication
of the D064 artifact is the separate explicit step below.

### Filesystem grant under Native Image (I156)

`--allow-filesystem=<directory>` is served by the Linux kernel-confined
backend (`openat2` with `RESOLVE_BENEATH | RESOLVE_NO_SYMLINKS |
RESOLVE_NO_MAGICLINKS | RESOLVE_NO_XDEV`, plus one Landlock-restricted thread
per grant). Its system calls are made through Java 25 Foreign Function &
Memory downcalls of the C library `syscall` function:

- The JVM distribution needs nothing extra: `bin/protos` already starts the JVM
  with `--enable-native-access=ALL-UNNAMED`.
- The Native Image build relies on FFM support, enabled by default in GraalVM
  25, passes `--enable-native-access=ALL-UNNAMED` and registers the
  single downcall descriptor in
  `src/main/resources/META-INF/native-image/com.guillermomolina/protos/reachability-metadata.json`
  (`foreign.downcalls`, with `firstVariadicArg: 1` and `captureCallState`).
- No JNI library, C source, compiler or `.so` is built, shipped or needed on
  the target system, and the Native executable still needs no installed JVM.
  The distribution contract is unchanged: Linux x86_64 with dynamic glibc at
  the established minimum.

The grant additionally requires a host kernel that serves Landlock ABI 3 or
later. On a host without it the grant is refused at startup, before guest
code runs; that is the expected fail-closed behavior, not a packaging
failure.

`make test-native` checks the grant on `target/native/protos`
(`NATIVE_I155_FILESYSTEM`): write and read in separate invocations, tree
operations, refusal without the option, refusal of missing, file and
symbolic-link roots, a symbolic link inside the root that points outside,
a bind mount when the host permits creating one
(`NATIVE_I156_BIND_MOUNT_STATUS=ADMISSION_HOST_REFUSES_BIND_MOUNT` otherwise),
and the absence of any private native library. On a host that refuses the grant
it reports `REJECTED_UNSUPPORTED_PLATFORM`, which verifies only the fail-closed
refusal. The standalone `dist/validate_native.py` diagnostic retains its existing
write, read-after-restart, outside-root refusal and denial checks against a
relocated archive. It is not invoked by distribution preparation.

### TLS under Native Image

**Native check.** The Human Executor runs:

```sh
make build-native
make test-native
```

The second command runs `scripts/native-test.sh` against the actual
`target/native/protos` executable. The mandatory TLS suites are:

- `protos/tests/library/tls/client-admission.protos`
- `protos/tests/library/tls/client-handshake.protos`
- `protos/tests/library/tls/identity.protos`

Each must exit `0` and report at least one passed and zero failed tests;
exactly three files must run, otherwise the script emits
`NATIVE_TLS_CONFORMANCE=FAIL` and does not reach
`NATIVE_REGRESSION_SUITE=PASS`. The suites cover admission, DER certificates,
availability of the JSSE/X.509 primitives, ClientHello generation, identity,
and controlled error paths. They use fixtures and simulated duplexes.

`make test-native` then runs two distinct Native checks:

| Indicator | Executable | What runs |
|---|---|---|
| `NATIVE_TLS_CONFORMANCE` | `target/native/protos` (the distributed CLI) | the guest suites above |
| `NATIVE_TLS_PEER_INTEGRATION`, `NATIVE_TLS_TRUST_PROVENANCE` | `target/native-tests` (Native JUnit) | `ProtosTlsClientIntegrationTest`, `ProtosTlsTrustTest` |

The Native JUnit integration is a separate executable built by the
`native-tls-tests` Maven profile (`native-maven-plugin:test`). It compiles and
runs the selected Java TLS tests with the same Protos code, `SSLEngine`, PKIX
verifier, and fixtures as the JVM tests: a real TLS 1.3 and TLS 1.2
negotiation against the in-memory JSSE peer `ProtosTlsTestPeer`, without
sockets or a Network capability. It is not the distributed binary. The test
fixtures, including their private keys, are registered only in the test
image's reachability metadata
(`src/test/resources/META-INF/native-image/`) and are never part of
`target/native/protos`. The two PASS indicators are printed only after the
Native JUnit executable `target/native-tests` exists, its reports under
`target/native-test-reports/` (and only there, never the JVM Surefire
reports) contain both classes, and none records a failure or error.

The trust checks it covers are:

1. `Trust.anchors` uses only the given roots
   (`ProtosTlsClientIntegrationTest`).
2. A chain to an unrelated anchor is rejected as untrusted
   (`anUnrelatedAnchorIsAnUntrustedPeer`).
3. Explicitly reading a cacerts file observes its changes, with no cache in
   `ProtosTlsTrust`, and a missing file is `TRUST_MATERIAL_UNAVAILABLE`
   (`javaCacertsReadsChangedFileAtRuntime`, on a temporary file, not the
   host's `cacerts`).

**Trust sources.**

`Trust.anchors(certificates)`:

- receives explicit DER certificates;
- does not automatically use the system certificate store.

`Trust.javaCacerts()`:

- is an explicit selection;
- `ProtosTlsTrust.javaCacerts()` builds the path
  `java.home/lib/security/cacerts` and reads it when the handshake trust
  material is resolved;
- does not use `javax.net.ssl.trustStore` as an alternative source;
- does not substitute `jssecacerts` for `cacerts`;
- does not use `SSLContext.getDefault()` to select the roots;
- does not automatically include operating-system certificates;
- applies no fallback between sources.

The JVM regression
`ProtosTlsTrustTest.javaCacertsIgnoresAmbientTrustStoreProperty` checks that
changing `javax.net.ssl.trustStore` does not change the certificates returned
by `ProtosTlsTrust.javaCacerts()`. It is JVM evidence only.

`Trust.system()` currently fails closed with `trustUnavailable`.

**GraalVM Native Image specifics.** Native Image may capture at build time:

- the JSSE default trusted certificates;
- blocked or untrusted certificate information;
- cryptographic provider configuration and reachability.

Two sources must be kept distinct:

1. the JSSE default trust store, which may be captured when the Native image is
   built; and
2. the `java.home/lib/security/cacerts` file that Protos code explicitly tries
   to open.

They are not equivalent: the build-time JSSE default trust store is not the
explicit Protos `Trust.javaCacerts` source.

Native Image does not define `java.home` automatically. Without it,
`Trust.javaCacerts()` fails closed with `trustUnavailable`. When `java.home`
is configured explicitly and `java.home/lib/security/cacerts` is a readable
file, the Native executable reads that file like the JVM does. The Native
JUnit tests check both cases with a controlled `java.home` built from the test
certificates, independent of the host JDK. Native Image may also capture
blocked-certificate information at build time, and a later change to that
information is not guaranteed to alter the executable's behavior. A missing
explicit `cacerts` file must produce `trustUnavailable`, never a fallback.

**Validation limits.** A PASS of the three guest suites on
`target/native/protos` does not by itself demonstrate a complete handshake or
positive chain verification; those are the subject of the separate Native
JUnit integration. Neither check demonstrates:

- a TLS handshake with a real networked server;
- that a Native distribution defines `java.home` or ships a usable `cacerts`
  file;
- that a blocked-certificate list is updated at run time;
- complete HTTPS interoperability;
- compatibility with every cryptographic provider and cipher suite.

Server TLS and implicit Network acquisition are not supported. IDNA2008 is
supported only as strictly validated ASCII A-labels (`xn--...`) in reference
names and certificate DNS-IDs; Unicode host names are rejected, never
converted. A-label validation reads ICU Unicode data, including `nfkc.nrm`,
which the Native executable includes.

## Exact-revision D064 publication (GHCR/OCI)

`DIST010-B` publishes only the D064 member of an already-built, verified
artifact set as a public OCI artifact. It runs only when invoked; no build,
CI workflow, or `main` push publishes D064.

```sh
GHCR_USERNAME=<github-user> GHCR_TOKEN=<token with write:packages> \
  python3 dist/publish_d064_oci.py --artifact-set target/artifact-set --expect-revision <sha>
make artifacts-publish-d064   # same, without --expect-revision
```

| Item | Value |
|---|---|
| Package | `ghcr.io/protoslang/protos-stdlib-documentation` |
| Discovery alias | `rev-<X>` (full 40-hex source revision; not authority) |
| Artifact type | `application/vnd.protos.stdlib-documentation.v1` |
| D064 layer media type | `application/vnd.protos.stdlib-documentation.v1+json` |
| Config | OCI empty descriptor (`application/vnd.oci.empty.v1+json`) |

The consumer identity is `X + H + M`: the source revision `X`, `H` the SHA-256
of the exact raw D064 bytes, and `M` the OCI manifest digest. Consumers
discover `M` once through `rev-X`, record `X/H/M`, then always pull by `M`,
check the downloaded D064 SHA-256 equals `H`, and check its
`provenance.revision` equals `X`.

`dist/publish_d064_oci.py` admits D064 only after `verify_artifact_set`
accepts the whole envelope, locates it through the manifest's
`stdlib-documentation` entry, recomputes `H` from the bytes it will push, and
checks D064 provenance (`repositoryRevision`, `protoslang/protos`, `X`).
It never runs Maven, the D064 extractor, `make artifacts`, Git, or release
tooling, and never modifies the D064 bytes. It talks to GHCR through the OCI
distribution API with the Python standard library; no OCI client is
required. The manifest carries no timestamp, so the same `X/H` always yields
the same `M`.

Before writing, it resolves `rev-X`. An existing alias whose content is the
same `X/H` is an idempotent success. Any other content (different `H`, wrong
provenance, or a non-D064 manifest) fails closed and is never overwritten. If
the manifest push outcome is uncertain, it resolves and verifies the alias
instead of pushing again. A local lock serializes concurrent runs against the
same artifact set. After publishing, it requires `rev-X` to resolve to the
expected `M`, then downloads by `M` and re-verifies `H` and `X` twice: once
authenticated, and once as a separate credential-free consumer that never
sees the publisher token.

The result is printed as `KEY=VALUE` lines (`SOURCE_REVISION`,
`D064_CONTENT_SHA256`, `OCI_MANIFEST_DIGEST`, `DISCOVERY_ALIAS`,
`PACKAGE_REFERENCE`, `EXISTING_PUBLICATION`, `IDEMPOTENT_RETRY`,
`AUTHENTICATED_VERIFICATION`, `ANONYMOUS_VERIFICATION`,
`D064_PROVENANCE_VERIFICATION`, `PUBLIC_RELEASE_CREATED=NO`,
`D064_PUBLICATION`). A new GHCR package may start private. In that case the
command exits `3` with `ANONYMOUS_VERIFICATION=FAIL_PACKAGE_NOT_PUBLIC` and
`D064_PUBLICATION=AWAITING_PUBLIC_VISIBILITY`. Publication is not complete
until the owner sets the package's visibility to Public in the GitHub package
settings (a one-time step) and reruns the same command, which then takes the
idempotent path.

Retention is indefinite project policy. Nothing here deletes or cleans up
D064 versions, and the provider does not guarantee permanence. Publishing D064
is not a release: it creates no tag, GitHub Release, or release asset, and
does not change the project version.

## Portable JVM build

From the repository root:

```sh
make dist
```

or:

```sh
python3 dist/build_portable.py
```

The build first packages the current Maven project, resolves the selected
optimizing Truffle runtime dependency closure, and creates:

```text
target/distributions/protos-<implementation-version>-posix-jvm.zip
```

The archive contains a relocatable root:

```text
protos-<version>/
├── bin/protos
├── lib/
│   ├── protos.jar
│   └── runtime/
├── protos/
│   ├── lib/
│   ├── tools/
│   ├── tests/
│   ├── examples/
│   └── tutorials/
├── LICENSE.TXT
├── README.md
├── SOURCE.txt
├── RUNTIME.txt
├── DEPENDENCIES.txt
└── SHA256SUMS
```

`bin/protos` sets `PROTOS_HOME` to the extracted distribution root but preserves
the caller's current working directory. Project-relative paths therefore remain
relative to the project invoking Protos rather than to the toolchain install.

## Initial runtime contract

DIST001-A deliberately uses the exact optimizing stack already retained by
`PERF002-B`:

```text
GraalVM Community Edition for JDK 22
org.graalvm.truffle:truffle-runtime:24.0.0
expected optimizing runtime: HotSpotTruffleRuntime
```

The JDK 22/Truffle 24.0.0 selection above records the historical DIST001-A
admission contract, not the current toolchain. For new development builds,
use `toolchain.json`; each archive records its runtime in `RUNTIME.txt`.

The project Maven bytecode target remains Java 21, but that is not by itself a
distribution support claim.

The extracted launcher defaults to rejecting a different Java feature version or
a runtime whose vendor metadata does not identify GraalVM. Developers may set:

```sh
PROTOS_ALLOW_UNSUPPORTED_RUNTIME=1
```

to experiment on another runtime, but that execution is outside the DIST001-A
supported runtime contract.

The repository development container may use a newer GraalVM/JDK. Development
build compatibility and end-user optimizing-runtime support are intentionally
different claims. Moving the distribution to a newer GraalVM/Truffle stack
requires explicit revalidation rather than silently following the build
container.

## Archive identity verification

`DIST001-B2` adds a non-executing archive verifier:

```sh
python3 dist/build_portable.py
python3 dist/verify_portable.py --require-clean-source
```

The verifier opens the ZIP directly. It checks the ZIP CRCs and one-root layout,
requires `SOURCE.txt` to identify the exact repository `HEAD` and a clean source
tree, and verifies that `SHA256SUMS` covers every distributed file except itself
with no missing, extra, duplicate, unsafe, or mismatched entries.

This slice deliberately does not extract or execute Protos.

## Outside-checkout CWD smoke

The existing smoke and Native diagnostic commands are standalone checks, not
steps of distribution preparation or archive verification. They are retained
without changing their execution or moving them into another workflow.

`DIST001-B3` validates relocation and caller-working-directory behavior:

```sh
python3 dist/build_portable.py
python3 dist/verify_portable.py --require-clean-source
sh dist/smoke/smoke_cwd_package.sh
```

The smoke first relies on B2's direct archive identity/checksum verification,
then extracts the ZIP into a temporary toolchain tree outside the Git checkout
and creates a distinct temporary project directory. From that project directory
it executes a relative `.protos` source path and runs `protos package manifest`
against a `protos.toml` that exists only in the caller project.

If the validation host matches the selected GraalVM Community JDK 22 contract,
the extracted launcher runs unchanged with the bundled optimizing runtime. If the
host does not match, B3 sets the documented unsupported-runtime override and
moves the optimizing-runtime JARs out of `lib/runtime` **only inside the
disposable extracted smoke copy**. This forces B3 to exercise the fallback
Truffle path instead of loading a runtime/JDK combination outside the selected
contract. The original archive is not modified.

This isolation is intentional: B3 owns relocation/CWD behavior, while
`DIST001-B4` owns the bundled Test Tool and exact `HotSpotTruffleRuntime` proof
for the selected optimizing-runtime contract. The smoke prints captured launcher
stdout/stderr before failing so a runtime or command failure is diagnosable.


## Bundled Test Tool smoke

`DIST001-B4A` validates that the Test Tool bundled in the extracted distribution
can bootstrap and execute its current bundled plan:

```sh
python3 dist/build_portable.py
python3 dist/verify_portable.py --require-clean-source
sh dist/smoke/smoke_test_tool.sh
```

The smoke extracts a disposable toolchain outside the checkout and invokes public
`protos test` from a separate temporary project directory. It requires the
current public Test Tool bootstrap marker and argument marker after successful
execution.

If the validation JDK does not match the selected GraalVM Community JDK 22
contract, B4A applies the same disposable-copy optimizer isolation established by
B3 and exercises fallback Truffle. That proves bundled Test Tool portability
without treating the host runtime as supported.

Exact optimizing-runtime validation is deliberately separate:
`DIST001-B4B` owns the intact optimizer classpath and exact
`com.oracle.truffle.runtime.hotspot.HotSpotTruffleRuntime` proof.


## External project Test Tool smoke

`TOOL017` validates `protos test --project` from an installed toolchain. The
same script and the same public command contract apply to the portable JVM and
the Native distribution archives:

```sh
sh dist/smoke/smoke_project_test_tool.sh target/distributions/protos-X.Y.Z-posix-jvm.zip
sh dist/smoke/smoke_project_test_tool.sh target/distributions/protos-X.Y.Z-native-linux-x86_64.zip
# or
make smoke-project-test-tool PROJECT_TEST_ARCHIVE=...
```

The smoke extracts the archive outside the checkout, creates an ordinary external
package project in a separate temporary directory from the repository fixtures
(`protos/tests/package-tool/execution-plan/cases/workspace` plus
`src/test/resources/tool017-external-project`), and drives only the extracted
`bin/protos`: listing, default-group execution from outside the project,
invocation-relative `--file`, shards whose listed references must form a
complete, disjoint and repeatable partition, explicit Timing, explicit
independent Network and Resolver Case grants over real loopback TCP and local
name resolution (sequential and with parallel Cases), the offline
Markdown rendering performance workload with `--fixtures` and `--show-output`,
guest failure classification and invalid project selection.

It also accepts a verified locked external dependency. A fixed small package
with an independently calculated `protos-package-tree-v2` content identity is
placed in the extracted distribution's private local materialization store
(`protos/.package-materializations/<exact key>`, acceptance-fixture preparation
only, not a public layout). The smoke requires the locked dependency to execute,
requires a tampered materialization to be rejected, and checks that the store is
left unchanged: nothing is downloaded or installed. A JVM archive on a
host outside its runtime contract uses the same disposable-copy optimizer
isolation as the bundled Test Tool smoke.


## Exact optimizing-runtime smoke

`DIST001-B4B` validates the optimizer path separately from the fallback smokes:

```sh
PROTOS_DIST001_B4B_JAVA_HOME=/path/to/graalvm-community-jdk-22.0.0 \
    sh dist/smoke/smoke_optimizing_runtime.sh
```

The smoke requires exact GraalVM Community JDK `22.0.0`; it does not accept the
unsupported-runtime override. It extracts the verified distribution outside the
checkout, keeps `lib/runtime` intact, verifies the bundle still declares Truffle
`24.0.0`, and runs the extracted launcher through its normal supported-runtime
gate.

It then compiles `Dist001RuntimeProbe.java` against the exact extracted
distribution classpath and requires `Truffle.getRuntime()` to resolve exactly:

```text
com.oracle.truffle.runtime.hotspot.HotSpotTruffleRuntime
```

The publication launcher may provision the pinned GraalVM JDK into a user cache
before modifying the repository when the development JDK is different. The JDK
archive and its official SHA-256 are fetched from the GraalVM Community JDK
`22.0.0` release; the JDK is an external validation dependency and is not added
to the Protos distribution.


## Standard Polyglot embedding smoke

`PLAT054-3C` validates that the distributed `lib/protos.jar` carries Core as a
Truffle internal resource, so a standard `Context.newBuilder("protos").build()`
embedding needs neither `protos.CoreRoot` nor a language home:

```sh
sh dist/smoke/smoke_polyglot_embedding.sh
```

The smoke copies only `lib/protos.jar` and `lib/runtime/*.jar` out of the
extracted archive, removes the extracted tree, and runs
`dist/Plat054EmbeddingProbe.java` from an empty project directory outside the
checkout with an isolated Truffle resource cache. It checks the public example,
a `std:` import, the absence of default Filesystem/Network bindings, and the
precedence `protos.CoreRoot` > language home > packaged Core (an invalid
override fails without fallback). It uses fallback Truffle because it validates
Core packaging, not the optimizing runtime.


## Portable archive verification

`dist/validate_portable.sh` verifies the archive's identity, structure and internal
checksums using `dist/verify_portable.py`, and checks that the ZIP remains unchanged.
It does not execute the product or any test suite.

```sh
python3 dist/build_portable.py
sh dist/validate_portable.sh --require-clean-source
```

Release preparation builds both distributions and relies on the builders' archive
verification, the portable identity/integrity check and independent envelope
verification. It does not invoke `dist/validate_native.py`, the portable smoke
scripts, or `scripts/publication_validation.py`. The existing test and CI entry
points are unchanged. Archive verification does not create a tag or Release.

## CI development snapshots (historical DIST001-D evidence)

The following records the original snapshot workflow and its historical
validation; it does not prescribe tests in current distribution preparation.

`DIST001-D1` defines `.github/workflows/distribution.yml`. On every push to
`main`, and on explicit `workflow_dispatch`, the job:

1. checks out the exact workflow revision;
2. selects GraalVM Community JDK `22.0.0`;
3. runs the full Maven test suite;
4. builds the portable distribution from the clean checkout;
5. runs `dist/validate_portable.sh --require-clean-source` against that exact
   revision and selected optimizing runtime;
6. writes an outer SHA-256 file for the portable ZIP; and
7. uploads the ZIP plus checksum as a transient GitHub Actions artifact named
   `protos-snapshot-<full-source-sha>`.

Snapshots are retained for 14 days. They are development artifacts, not Git tags
or GitHub Releases, and their presence does not authorize public release
publication.

`DIST001-D2` owns observed closure: D does not close merely because the workflow
definition exists. The first D1 run (`34100296135`, source
`dc64fb8c4103b44020cd1b718d6850028f08b3a5`) completed successfully and uploaded
the expected artifact, but D2 inspection found that the external `.sha256`
recorded the runner's absolute archive path. The digest value was correct, but
`sha256sum -c` therefore failed after download on another machine.

`DIST001-D2A` corrects artifact portability by generating the checksum from the
archive directory so the checksum records only the portable ZIP basename, and
the workflow verifies that file with `sha256sum -c` before upload.

`DIST001-D2B` closes the observed-artifact boundary with real CI evidence. The
`Distribution snapshot` run `34101588533` for source `994429173b6ec0fc086f307f4a49815f219c6523` completed
successfully, including the full Maven suite, portable build, complete B5 gate,
checksum preparation, and artifact upload. GitHub published artifact
`protos-snapshot-994429173b6ec0fc086f307f4a49815f219c6523` (artifact id `10010752033`, Actions digest
`sha256:ada6593e40efee2e78981d0d0881817b5061250db6dbbd8946ad93b786e049f4`).

Independent downloaded-artifact inspection found exactly:

```text
protos-0.2.230-SNAPSHOT-posix-jvm.zip
protos-0.2.230-SNAPSHOT-posix-jvm.zip.sha256
```

The external checksum records only the portable basename:

```text
f66f011ba9a7c579f81b5aad7098bd4ec421ebc8117b3c4c8954374441e94337  protos-0.2.230-SNAPSHOT-posix-jvm.zip
```

and `sha256sum -c protos-0.2.230-SNAPSHOT-posix-jvm.zip.sha256` succeeds after download outside the
runner workspace. DIST001-D2 and parent DIST001-D are therefore closed. This CI
artifact remains a transient development snapshot, not a Git tag or GitHub
Release.


## Public pre-release candidate build mode

`DIST001-E3A` adds a release-candidate metadata path without changing the default
development build.

Normal development remains:

```sh
python3 dist/build_portable.py
```

and requires the project version to retain canonical
`MAJOR.MINOR.PATCH-SNAPSHOT`; its `SOURCE.txt` remains
`artifact_kind=development-distribution` and `public_release=false`.

A future E4 candidate whose checked-out project version is public `V` is built
explicitly with:

```sh
python3 dist/build_portable.py \
    --public-prerelease \
    --release-baseline <exact-40-hex-baseline-sha>
```

The release mode fails closed unless:

- the candidate worktree is clean;
- the project version is canonical `MAJOR.MINOR.PATCH` with no `-SNAPSHOT`;
- the baseline is an exact 40-hex commit;
- the baseline `pom.xml` version is exactly `V-SNAPSHOT`; and
- the baseline is an ancestor of the candidate source revision.

Release-mode `SOURCE.txt` records both identities and the selected E2 mapping:

```text
artifact_kind=public-prerelease
public_release=true
release_baseline_revision=<baseline-sha>
release_baseline_version=V-SNAPSHOT
release_version=V
release_tag=vV
source_revision=<candidate-sha>
```

This mechanism does not select a baseline/candidate/version. E3A unit fixtures
exercise the version/provenance rules generically; E4 owns the first real
candidate build and complete end-to-end release validation.


## Release notes and asset envelope

`DIST001-E3B` prepares deterministic user-facing metadata for an already-built
public-prerelease candidate archive. It does not select or build a real
candidate.

Generic use:

```sh
python3 dist/prepare_release_metadata.py \
    --archive /path/to/protos-V-posix-jvm.zip \
    --spec-revision X.Y.Z \
    --capability "Important capability claim" \
    --limitation "Important limitation claim" \
    --output-dir /path/to/release-envelope
```

The generator reads candidate identity and runtime facts from the ZIP's own
`SOURCE.txt` and `RUNTIME.txt`; those are not retyped as command-line claims. It
fails closed unless the bundle is clean `artifact_kind=public-prerelease`,
`public_release=true`, has coherent release version/tag/baseline/candidate
provenance, and carries the runtime fields needed for release notes.

Capabilities and limitations are always explicit inputs. The generator does not
infer product claims from open/closed ledger rows, source files, or test names.

For identical archive bytes and identical ordered claim inputs, output is
byte-for-byte deterministic:

```text
RELEASE_NOTES.md
RELEASE_MANIFEST.txt
protos-V-posix-jvm.zip.sha256
```

The checksum records only the portable ZIP basename and is suitable for
`sha256sum -c` after download. The manifest records release/source/baseline/spec
identity, runtime identity, archive SHA-256, checksum SHA-256, and notes SHA-256.
E3C owns end-to-end validation of this envelope against the candidate archive.


## Release-aware archive verification

`dist/validate_portable.sh` retains the release-aware B2 identity and checksum
verification without invoking any functional admission or smoke tests.

Development archive verification:

```sh
sh dist/validate_portable.sh --require-clean-source
```

A selected public candidate checkout whose project version is public `V` uses:

```sh
sh dist/validate_portable.sh \
    --archive /path/to/protos-V-posix-jvm.zip \
    --public-prerelease \
    --release-baseline <exact-V-SNAPSHOT-baseline-sha> \
    --require-clean-source
```

The release-aware identity step requires the candidate ZIP to identify the
current candidate `HEAD`, clean source, `artifact_kind=public-prerelease`,
`public_release=true`, public version `V`, tag `vV`, and the exact selected
baseline whose committed `pom.xml` is `V-SNAPSHOT` and which is an ancestor of
the candidate commit. The ZIP is not mutated. Successful archive verification
is reported as `DIST001_B5_ARCHIVE_VERIFICATION: PASS`.

## Independent release-envelope verification

`DIST001-E3C2` adds an independent verifier for the metadata produced by E3B:

```sh
python3 dist/verify_release_metadata.py \
    --archive /path/to/protos-V-posix-jvm.zip \
    --envelope-dir /path/to/release-envelope
```

The verifier does not regenerate the expected files. It reads the candidate ZIP
and checks the already-produced envelope against it:

- the envelope contains exactly `RELEASE_NOTES.md`, `RELEASE_MANIFEST.txt`, and
  the basename-only `<archive>.sha256`;
- the manifest has the exact v1 key set and matches candidate SOURCE/RUNTIME
  identity, baseline provenance, public version/tag, runtime, archive name and
  SHA-256;
- the external checksum content is exactly `<archive-sha256>  <archive-basename>`;
- manifest digests for the checksum and release notes match their actual bytes;
- release notes repeat the exact candidate/baseline/spec/runtime/archive
  identity from the machine-verifiable metadata; and
- both Important capabilities and Important limitations contain at least one
  explicit claim.

Changing the archive, checksum, notes, manifest, or envelope file set after E3B
therefore invalidates the envelope unless all dependent metadata is deliberately
re-prepared and revalidated.

E3C2 still does not decide whether the editorial claims are truthful for a real
candidate. That candidate-specific blocker/claim audit belongs to E3C3/E4.


## Composed public pre-release candidate gate

`DIST001-E3C3` composes the generic first-pre-release validation machinery into
one candidate gate:

```sh
python3 dist/validate_release_candidate.py \
        --archive /path/to/protos-V-posix-jvm.zip \
        --envelope-dir /path/to/release-envelope \
        --candidate-audit /path/to/RELEASE_CANDIDATE_AUDIT.txt
```

The candidate audit is candidate-specific E4 input. Its exact v1 form is:

```text
release_candidate_audit_format=protos-release-candidate-audit-v1
candidate_selection_authorized=true
selection_authorization_basis=explicit-user-decision
release_publication_authorized=false
source_revision=<candidate-sha>
release_baseline_revision=<selected-main-baseline-sha>
release_version=V
release_tag=vV
specification_revision=X.Y.Z
capabilities_review=PASS
limitations_review=PASS
known_blockers_review=PASS
```

The composed gate fails closed unless:

- candidate `SOURCE.txt` identifies the clean checkout `HEAD`;
- candidate lineage from the selected baseline changes exactly `pom.xml`,
  and that file differs only by the exact `V-SNAPSHOT -> V` project-version
  transition;
- E3C2 independently validates the E3B envelope and its specification revision
  equals the current candidate checkout specification revision;
- the audit exactly matches candidate/baseline/version/tag/current specification;
- capability, limitation, and known-blocker review are all explicit `PASS`;
- candidate selection records an explicit user decision while release publication
  remains explicitly unauthorized;
- `vV` is absent both locally and on `origin`; and
- the same ZIP passes release-aware archive identity and integrity verification.

The tag checks are availability guards only. The script contains no tag creation,
GitHub Release creation, asset upload, or push operation.

E3C3 closes generic DIST001-E3 preparation. The first real candidate audit and
candidate execution remain E4 work after an explicit exact baseline/public-version
selection.


## Detached selected-baseline candidate worktree

`DIST001-E4B1` provides the only supported local worktree preparation primitive
for the selected first-pre-release baseline.

Release tooling consumes durable project records from an explicitly chosen
checkout of `protoslang/protos-project-docs`; it does not assume that those
records exist inside the Protos checkout or at a fixed sibling path:

```sh
PROJECT_RECORDS_ROOT=/absolute/path/to/protos-project-docs
PROJECT_RECORD_REVISION=REPLACE_WITH_EXACT_40_HEX_SHA

test -z "$(git -C "${PROJECT_RECORDS_ROOT}" status --porcelain)"
git -C "${PROJECT_RECORDS_ROOT}" checkout --detach "${PROJECT_RECORD_REVISION}"
test "$(git -C "${PROJECT_RECORDS_ROOT}" rev-parse HEAD)" = "${PROJECT_RECORD_REVISION}"
test -z "$(git -C "${PROJECT_RECORDS_ROOT}" status --porcelain)"
```

`PROJECT_RECORD_REVISION` must be the exact durable-record revision required by
the owning release/project work. The project-record checkout must be clean both
before and after selecting that detached revision; a moving `main` checkout or a
dirty checkout is not sufficient revision-bound evidence.

Then invoke the release tooling with the exact durable record path from that
verified checkout:

```sh
python3 dist/prepare_release_candidate_worktree.py \
    --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt" \
    --destination /absolute/path/outside/the/main/checkout
```

The selected baseline remains `3c23eaaccecbdcc7c2bcd86bc30c445403cfb047` / `0.2.236-SNAPSHOT` and the derived
public version remains `0.2.236`. The helper validates the complete E4A
selection record, requires the selected commit to remain an ancestor of
`origin/main`, verifies the baseline POM version, refuses an existing or in-repo
destination, and creates the checkout only with `git worktree add --detach`.

After creation it proves that the new worktree is clean, detached, at the exact
selected baseline, still reports `0.2.236-SNAPSHOT`, and did not create or move any
local branch ref. If a post-creation invariant fails, it removes only the
worktree that the current invocation created before failing.

E4B1 itself does not create the real release candidate worktree. It publishes
and tests this primitive with isolated temporary Git fixtures. E4B2 owns the
first candidate-specific use plus the exact `0.2.236-SNAPSHOT -> 0.2.236`
POM transition.

The helper never creates or pushes a branch, creates a tag, changes the selected
baseline, authorizes publication, or publishes a GitHub Release/asset.


## Exact candidate POM version transition

`DIST001-E4B2` owns only the mechanical project-version mutation after E4B1 has
created an exact clean detached worktree at the selected baseline.

Generic use:

```sh
python3 dist/transition_release_candidate_version.py     --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt"     --candidate /path/to/detached-candidate-worktree
```

The helper requires the candidate to remain a registered detached worktree whose
`HEAD` is the exact selected baseline and whose worktree is clean. It then
changes only the root Protos Maven project version from the selected
`V-SNAPSHOT` to public `V`.

The resulting `pom.xml` must be byte-for-byte equal to the selected baseline
`pom.xml` except for that one exact project-version token. `git diff --name-only`
must contain only `pom.xml`, nothing is staged, `HEAD` remains the selected
baseline, and detached state is preserved.

E4B2 does not create the real candidate worktree during publication, does not
stage or commit the transition, and does not create a branch, tag, remote
candidate ref, GitHub Release, or release asset. E4B3 owns the first candidate
commit.


## Detached candidate commit primitive

`DIST001-E4B3A` publishes and tests the commit primitive that will later be used
by E4B3B to materialize the real selected candidate.

Generic use after E4B1 + E4B2:

```sh
python3 dist/commit_release_candidate.py     --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt"     --candidate /path/to/detached-candidate-worktree
```

The helper requires exactly one unstaged `pom.xml` change whose bytes equal the
E4B2 `V-SNAPSHOT -> V` transition. It rejects extra dirty/untracked paths,
pre-staged input, attached HEAD, the wrong baseline, or altered POM bytes.

Before staging it verifies local Git author/committer identity. It stages only
`pom.xml`, suppresses local hooks and commit signing for this mechanical
candidate commit, commits with the deterministic message
`release: materialize Protos V candidate`, then verifies:

- the new detached HEAD has the selected baseline as its single parent;
- baseline -> candidate changes only `pom.xml`;
- committed POM bytes equal the exact E4B2 transition;
- the worktree is clean;
- HEAD remains detached; and
- local branch and tag refs are unchanged.

The primitive performs no push, branch creation, tag creation, GitHub Release,
or release-asset publication. E4B3A itself uses only isolated fixture candidates;
E4B3B owns the first real candidate commit and exact SHA capture.


## Candidate materialization composition and recovery

`DIST001-E4B3B1` composes the already-published E4B1, E4B2 and E4B3A
mechanisms into one fail-closed local candidate materializer:

```sh
python3 dist/materialize_release_candidate.py     --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt"     --candidate /path/to/detached-candidate-worktree
```

The helper still requires the E4A selection record to say
`candidate_source_revision=UNMATERIALIZED` and
`release_publication_authorized=false`. It does not mutate that record itself.

A fresh invocation creates the exact detached baseline worktree, applies the
exact root `V-SNAPSHOT -> V` POM transition and creates the guarded detached
candidate commit. Recovery is explicit and bounded:

- an exact clean B1 baseline worktree resumes through B2+B3A;
- an exact dirty-but-unstaged B2 POM transition resumes through B3A;
- an already-created exact candidate commit is verified and reused unchanged;
- any other dirty state, existing non-worktree path, wrong lineage/version,
  attached HEAD, or local branch/tag ref to the candidate fails closed.

If this invocation created only an incomplete baseline/dirty preparation
worktree and then fails, it removes that worktree. Once a candidate commit
exists, it intentionally leaves the detached worktree registered so the commit
remains reachable and can be verified/reused by later E4 slices.

The helper creates no branch or tag, performs no push, and does not create a
GitHub Release or release asset. E4B3B1 publishes/tests this composition only;
E4B3B2 owns its first use against the real frozen `0.2.236` selection and the
subsequent persistence of that exact candidate SHA.


## Independent persisted-candidate lineage verification

`DIST001-E4B4` independently verifies the persisted candidate identity after
E4B3B2. It does not call the B1/B2/B3A/B3B1 materialization helpers.

```sh
python3 dist/verify_release_candidate_lineage.py     --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt"
```

For the frozen candidate `957b1e16793a682de1d6406e37b5734c44d32d19`, the verifier reconstructs the proof from
Git objects and the persisted selection: one parent exactly `3c23eaaccecbdcc7c2bcd86bc30c445403cfb047`, only
`pom.xml` modified, and byte-exact root project-version transition
`0.2.236-SNAPSHOT -> 0.2.236`. It discovers exactly one registered worktree at the
candidate SHA, requires clean detached state, rejects any local branch/tag or
remote-tracking ref to the candidate, requires future tag `v0.2.236` to remain
absent locally and on origin, and requires release-publication authorization and
publication-state flags to remain false.

E4B4 closes detached candidate materialization only. E4C owns archive, release
notes, envelope and audit preparation. No tag, GitHub Release or release asset is
created here.


## Persisted candidate archive identity verifier

`DIST001-E4C2` adds an independent verifier for the exact archive persisted by
E4C1. It does not rebuild or mutate the archive:

```sh
python3 dist/verify_candidate_archive_identity.py   --repository-root .   --selection "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_SELECTION.txt"   --artifact-record "${PROJECT_RECORDS_ROOT}/docs/project/evidence/DIST001/DIST001_E4_CANDIDATE_ARTIFACT.txt"   --expect-verification-state true
```

For `protos-0.2.236-posix-jvm.zip` / `b1a58ba445d082156bd4eb637ee6df70c046abdee600d468c0fac29be065e296`, the verifier requires the exact external
SHA-256, one `protos-0.2.236/` root, valid ZIP CRC, exact public-prerelease
`SOURCE.txt`, exact GraalVM/JDK/Truffle `RUNTIME.txt`, complete/value-correct
internal `SHA256SUMS`, and `lib/protos.jar` manifest
`Implementation-Version: 0.2.236`. It locates the candidate worktree by exact
persisted SHA rather than by a hardcoded path.

The expected verification-state argument makes the same verifier usable both
before closure (`false`) and after closure (`true`). It never regenerates the
archive and performs no tag, GitHub Release, envelope, audit, or asset
publication.


## Explicit authorized prerelease publication

`DIST005-D6` adds the publication step as a separate action after
`dist/prepare_release.py` has produced and independently verified one complete
`JVM_PLUS_NATIVE` candidate and release envelope. Preparation still does not
authorize or perform publication.

Publication requires a separate exact authorization record:

```text
publication_authorization_format=protos-dist005-publication-authorization-v1
release_publication_authorized=true
authorization_basis=explicit-user-decision
candidate_source_revision=<exact-40-hex-candidate-sha>
release_version=V
release_tag=vV
release_manifest_sha256=<sha256-of-exact-RELEASE_MANIFEST.txt>
github_release_prerelease=true
github_release_draft=false
```

The publisher is invoked only against the already-prepared candidate and
envelope:

```sh
python3 dist/publish_release.py     --authorization /path/to/publication-authorization.txt     --candidate /path/to/detached-candidate-worktree     --envelope-dir /path/to/release-envelope
```

Before any public mutation, the publisher fails closed unless the authorization,
candidate HEAD, detached/clean state, release-only lineage, canonical `origin`,
manifest identity, release notes, two release archives, external checksums, and
the independent multi-asset metadata verifier all agree exactly. It also checks
local/remote `vV` state and any existing GitHub Release before mutation.

For the current `JVM_PLUS_NATIVE` model, the public GitHub Release is exactly:

```text
tag: vV
title: Protos V
prerelease: true
draft: false
body: exact RELEASE_NOTES.md bytes

downloadable assets:
- Native ZIP
- Native ZIP .sha256
- portable JVM ZIP
- portable JVM ZIP .sha256
- RELEASE_MANIFEST.txt
```

`RELEASE_NOTES.md` is the Release body and is not uploaded as a sixth asset.

Publication is deliberately resumable but not destructive. An exact existing
lightweight tag, exact Release metadata/body, and exact already-published asset
bytes may be reused. A partial exact Release may upload only missing expected
assets. Conflicting tags, Release metadata/body, asset bytes, or unexpected
assets fail closed. The publisher never force-moves a tag, clobbers or replaces
an asset, deletes release state, or performs automatic rollback.

After mutation it re-verifies the public tag, Release metadata, exact five-asset
set, downloaded asset digests, and authorized release-manifest digest before
emitting `DIST005_RELEASE_PUBLICATION: PASS`.


## DIST001 boundary

DIST001-A proves that the distribution can be constructed and that its archive
contains the required relocatable toolchain assets and exact source/runtime
metadata.

DIST001-B historically established extracted execution evidence for the bundled
facilities. Those historical results remain distinct from the current archive
verification workflow, which does not execute product tests.
