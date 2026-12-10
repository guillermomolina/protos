# External-library CI interoperability

The workflow separates artifact production from validation. `prepare` produces
the compiled JVM build, the portable JVM distribution and the external FFM
provider. `native-image` consumes that JVM build and produces the Native
distribution. `interoperability-jvm` depends only on `prepare`;
`interoperability-native` depends only on `native-image`. The initial dedicated
environment remains `wayland-clipboard-fedora44`, requiring the existing
`clipboard-wayland` scenario to pass for both profiles. Missing tools,
unsupported protocols and incomplete evidence are failures in that environment.

## Data flow and interfaces

### Shared compiled JVM build

`make prepare-java-ci` runs Maven package with tests compiled but not executed,
then produces the existing revision-bound Java shard plan. The producer resolves
and verifies the required Maven dependencies before publishing the build.

```sh
make prepare-java-ci
python3 tools/ci_interop/java_build.py pack --output target/ci-java-build
```

The compiled build bundle contains exactly `manifest.json` and `java-build.zip`.
The ZIP contains the packaged product JAR, `target/classes`,
`target/test-classes`, `target/generated-sources`, `target/runtime`,
`target/maven-archiver` and `target/native-libs`, plus complete internal file
checksums. Execution reports, test plans and unrelated `target` outputs are not
part of this build bundle. The Java shard plan is transferred separately.

Six consumer lanes restore the exact build: `compilerability`, `java-parallel`,
`java-serial`, `protos-plan`, `protos-suite` and `native-image`. They select the
immutable producer artifact ID, verify the independent manifest hash and
producer attempt, and restore into a checkout without existing owned build
outputs. Verification checks the complete owned file inventory, bytes and
file modes. Ordinary local Makefile targets retain their preparation behavior.

```sh
export PROTOS_CI_JAVA_BUILD=1
export PROTOS_CI_JAVA_BUILD_BUNDLE='<downloaded-build-directory>'
export PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256='<independent-manifest-hash>'
export PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT='<actual-producer-attempt>'
make restore-java-ci
make verify-java-ci
```

Java CI workers invoke the existing Surefire execution directly; Native CI
uses the existing Native profile staging, initialization and image goals.
The quick-build TLS JUnit image remains a separate test-only image.

### Distribution producers and foreign partitions

The JVM producer packages the already compiled shaded JAR with
`build_portable.build(skip_project_build=True)` and compiles the distributable
FFM provider once against the packaged public SPI. It verifies the bundle before
upload. The Native producer builds the production image with its compilation
inventory, then packages the exact resulting executable with
`build_native.build(skip_project_build=True)` and verifies its digest.

```sh
python3 tools/ci_interop/artifacts.py produce-jvm --output target/ci-interop/jvm
make build-native-ci
python3 tools/ci_interop/artifacts.py produce-native --output target/ci-interop/native
```

These producer commands require a clean candidate checkout with `GITHUB_SHA`
equal to `git rev-parse HEAD`, plus positive `GITHUB_RUN_ID` and
`GITHUB_RUN_ATTEMPT`. Outputs must be new or empty directories under ignored
`target/`. Packaging invokes no second Maven or Native Image build.

The ordinary `protos-foreign` lane is an independent matrix using the runner's
explicit partition inventory. It validates the complete registered callback
plan before selecting a partition. The logical case counts are:

| Partition | Cases |
| --- | ---: |
| `providers-cli` | 44 |
| `sqlite` | 24 |
| `sqlite-durable` | 9 |
| `ffi` | 20 |
| `screen` | 7 |
| `tui-results` | 7 |
| `tui-control` | 16 |
| `tui-repository` | 1 |
| `clipboard` | 5 |
| Total | 133 |

Every partition uses the same verified JVM distribution and external provider.
Common prerequisite checks and small test-only fixtures run in private
partition-local workspaces. The optional real-compositor case may be reported
as unexecuted `UNSUPPORTED` in the ordinary environment; it is never counted
as a passing case. The real Fedora cases are independently mandatory.

```sh
python3 tools/ci_interop/artifacts.py foreign-partitions
export PROTOS_CI_BUNDLE='<downloaded-jvm-bundle>'
export PROTOS_CI_MANIFEST_SHA256='<independent-manifest-hash>'
export PROTOS_CI_PRODUCER_ATTEMPT='<actual-producer-attempt>'
export PROTOS_CI_FOREIGN_ARTIFACT_ID='<selected-artifact-id>'
export PROTOS_CI_FOREIGN_PARTITION='ffi'
make test-protos-foreign-ci
```

A successful partition writes `target/ci-foreign-evidence/result.json`. Failed
runner diagnostics are retained under `target/ci-logs/interop-foreign-provider`
without merging earlier evidence. The ordinary local `make test-protos-foreign`
continues to run the complete plan, with optional
`PROTOS_FOREIGN_TEST_ARCHIVE` for an existing portable distribution. The CI
partition inputs and the local external archive input are mutually exclusive.

The independent `native-regressions` lane depends on `prepare` and
`native-image`. It selects the exact Native and portable JVM producer bundles
and runs `scripts/native-test.sh` with the extracted Native executable and
JVM launcher. LSP parity remains mandatory. The Native selection uses
`PROTOS_CI_BUNDLE`, `PROTOS_CI_MANIFEST_SHA256` and
`PROTOS_CI_PRODUCER_ATTEMPT`; the JVM reference uses
`PROTOS_CI_JVM_BUNDLE`, `PROTOS_CI_JVM_MANIFEST_SHA256` and
`PROTOS_CI_JVM_PRODUCER_ATTEMPT`. Both installations and their source bundles
are verified before and after execution. No Maven build or Native Image build
is performed by this lane. The ordinary local `make test-native-ci` remains
the integrated build followed by regression execution.

Each bundle contains exactly `manifest.json` and its canonical distribution ZIP.
JVM also contains `ffm-provider.jar`; Native also contains `<archive>.sha256`.
Canonical archive names are `protos-<version>-posix-jvm.zip` and
`protos-<version>-native-linux-x86_64.zip`. Files are ordinary files, never links.

`prepare` runs outside the container for exactly one selected profile, using
the independently supplied producer manifest hash and producing attempt. It
verifies source/runtime identity, clean development artifact kind,
toolchain compatibility, CRC, unique safe paths, regular-file types, topology,
complete internal checksums and executable modes before extraction. It reuses
the portable verifier, artifact identity reader, Native archive validator and
mode-preserving extractor. It does not execute the full distribution regressions.

```sh
python3 tools/ci_interop/artifacts.py prepare \
  --profile "$PROFILE" --bundle "$BUNDLE" \
  --manifest-sha256 "$MANIFEST_SHA256" \
  --producer-attempt "$PRODUCER_ATTEMPT" \
  --output "$PREPARED"
```

`PREPARED` must be a private new/empty temporary directory outside the checkout
and disjoint from the downloaded bundle. Only the selected profile is extracted.
The possible prepared layouts are:

```text
prepared/
  jvm/
    manifest.json
    ffm-provider.jar
    install/protos-<version>/...

# Alternatively, for Native:
prepared/
  native/
    manifest.json
    install/protos-<version>-native-linux-x86_64/...
```

For explicit local preparation, `--run-id N --attempt N` may supply otherwise
absent GitHub run/attempt values. Existing environment values must agree; revision,
cleanliness and verification requirements remain mandatory.

## Exact schemas

The evidence schemas reject extra/missing fields, duplicate JSON keys at any depth, NaN,
Infinity, wrong types and Boolean integer identifiers. Revision is lowercase
40-hex; all SHA-256 values are lowercase 64-hex; run IDs, artifact IDs and attempts
are positive integers. Canonical encoding is UTF-8 `json.dumps` with sorted keys,
compact separators, `ensure_ascii=False`, `allow_nan=False`, followed by one newline.

`protos.ci.interop-artifact/v1` has exactly these fields:

| Field | Contract |
| --- | --- |
| `schema` | `protos.ci.interop-artifact/v1` |
| `repository` | `guillermomolina/protos` |
| `revision` | Exact checkout SHA |
| `implementationVersion` | Current POM development version |
| `runId` | Workflow run ID |
| `producerAttempt` | Actual producing attempt |
| `profile` | `jvm` or `native` |
| `producer` | `prepare` for JVM; `native-image` for Native |
| `distribution` | Exactly `file` (canonical basename) and `sha256` |
| `provider` | JVM: exactly `file=ffm-provider.jar` and `sha256`; Native: null |
| `nativeExecutableSha256` | Native: exact produced executable digest; JVM: null |

`protos.ci.interop-result/v1` has exactly `schema`, `repository`, `revision`,
`runId`, `consumerAttempt`, `profile`, `environment`, `producer`, `result`,
`status`. Repository and revision have the same meaning as above. Each document
represents exactly one profile (`jvm` or `native`).

| Nested object | Exact fields |
| --- | --- |
| `environment` | `id`, `fedoraBase`, `graalvmBase`, `imageId`, `fedoraVersion`, `swayVersion`, `wlClipboardVersion`, `javaVersion`, `packages` |
| `producer` | `artifactId`, `manifestSha256`, `manifest` (complete producer manifest) |
| `result` | `profile`, `case`, `status`, `distributionSha256`, `providerSha256`, `nativeExecutableSha256`, `returncode`, `stdout`, `stderr`, `problems` |

The environment records both pinned base image references, the verified
`sha256:` image configuration ID, actual Fedora/Sway/wl-copy/wl-paste/Java versions and the sorted installed RPM
inventory. All runtime observations must succeed with nonempty output within a
bounded timeout. Failed-observation placeholders are rejected. The reported Java
version and GraalVM Community release must match `toolchain.json`; Sway and
wl-clipboard must occur in the RPM inventory, without imposing historical package
versions. Exactly one result is required in each document, with the selected
profile and `case=clipboard-wayland`.
Only JVM carries a provider digest; only Native carries an executable digest.
Digests must match the corresponding independently verified producer manifest.

A consumer succeeds only with result and document `status=PASS`, integer
`returncode=0`, `stdout="CLIPBOARD-WAYLAND-PASS\n"`, empty `stderr`, and
`problems=[]`. `UNSUPPORTED`, `NOT SELECTED`, `SKIPPED`, missing results and
mismatched profiles cannot pass. Aggregate acceptance requires both consumers.
Failed execution writes `result.json` and human-readable per-profile diagnostics,
and returns nonzero. Preparation/environment errors also retain failure diagnostics.

`protos.ci.java-build/v1` has exactly `schema`, `repository`, `revision`,
`implementationVersion`, `runId`, `producerAttempt` and `archive`. The archive
object contains exactly `file=java-build.zip` and `sha256`.

`protos.ci.foreign-result/v1` has exactly `schema`, `repository`, `revision`,
`runId`, `consumerAttempt`, `producer`, `result` and `status`. The producer
object is the same exact artifact identity used by the JVM interoperability
consumer. Its `result` uses `protos.ci.foreign-partition/v1`, with exactly
`schema`, `partition`, `archiveSha256`, `providerSha256`, `setup`, `cases` and
`status`. Each case records `id`, `key`, `status` and Boolean `executed`. Case
identities use the result key and its ordinal within the partition. All six
setup results must be `PASS`; all required cases must execute and pass. Only
the optional ordinary compositor case can be unexecuted `UNSUPPORTED`.

## Isolation, image authority and local execution

The ordinary CI workflow never builds the Fedora environment. It pulls the
immutable GHCR image selected by `.github/ci-interop-image-lock.json`.

The lock binds the registry digest, image configuration ID, Containerfile
checksum and canonical GraalVM base. A changed build input requires explicit
image publication and lock replacement before acceptance.

The separate `interop-image.yml` workflow publishes a new environment on
manual dispatch and produces a candidate lock as an artifact. Updating the
repository lock is an explicit reviewed operation. Ordinary test runs reuse
the selected environment and always execute fresh interoperability cases
against the exact candidate distributions. The package must grant the repository
GitHub Actions read access for ordinary CI and write access for environment
publication; the workflows use the job-scoped `GITHUB_TOKEN` with the respective
permission.

The Fedora base is pinned to the official amd64 manifest:
`docker.io/library/fedora:44@sha256:b189269dfee735c54ebcd3b4e43ff2dc0d4a4b07855468970217c9df57968eb0`.
The GraalVM image comes directly from root `toolchain.json`; no second image
constant governs it. RPM packages resolve from Fedora 44 repositories and their
actual versions are recorded. This is not a bit-for-bit reproducible RPM snapshot.
The reference environment used Sway 1.11 and wl-clipboard 2.2.1; evidence always
records actual versions rather than substituting those reference values.

The image removes Sway's packaged file capability. Execution uses a non-root UID,
no network, no capabilities, no privilege escalation, read-only root/checkout/
installations, and a writable private `/tmp` with executable mappings
required by Truffle's native attachment library. No host desktop socket, devices,
HOME, credentials or Docker socket is mounted. The existing harness owns private
headless Pixman Sway, XWayland disabling, sockets and process cleanup.

JVM receives only the selected precompiled external provider and exact GraalVM.
Native receives no provider; its guest environment removes Java variables and
uses the existing isolated utility PATH without `java` or `mvn`. Python keeps its
ordinary PATH for compositor discovery and external compositor processes. Both use private writable caches and a
working directory unrelated to checkout/installation. Before/after snapshots
check installed contents, provider bytes and file modes. Runtime warnings are
not suppressed.

For local use, obtain the verified bundle and independent job outputs for one
profile. Export the exact candidate/run/attempt identity and selected artifact
ID as shown below. Repeat with the other profile and fresh private directories
if both profiles are needed. These commands do not build producer artifacts.

```sh
export GITHUB_SHA='<candidate-sha>'
export GITHUB_RUN_ID='<original-run-id>'
export GITHUB_RUN_ATTEMPT='<consumer-attempt>'
export PROFILE='jvm' # Or native
export PRODUCER_ARTIFACT_ID='<selected-artifact-id>'
export MANIFEST_SHA256='<independent-manifest-hash>'
export PRODUCER_ATTEMPT='<actual-producer-attempt>'
export GITHUB_WORKSPACE="$PWD"
export RUNNER_TEMP=$(mktemp -d)
export PREPARED="$RUNNER_TEMP/prepared"
export RESULTS="$RUNNER_TEMP/results"
mkdir "$RESULTS"
export BUNDLE='<absolute-path-to-selected-downloaded-bundle>'
python3 tools/ci_interop/artifacts.py prepare \
  --profile "$PROFILE" --bundle "$BUNDLE" \
  --manifest-sha256 "$MANIFEST_SHA256" \
  --producer-attempt "$PRODUCER_ATTEMPT" --output "$PREPARED"
IMAGE_REFERENCE=$(python3 tools/ci_interop/artifacts.py image-reference)
docker pull --platform linux/amd64 "$IMAGE_REFERENCE"
docker buildx imagetools inspect --raw "$IMAGE_REFERENCE" > "$RESULTS/image-manifest.json"
test "sha256:$(sha256sum "$RESULTS/image-manifest.json" | cut -d ' ' -f1)" = "${IMAGE_REFERENCE##*@}"
IMAGE_ID=$(python3 -c 'import json, sys; print(json.load(sys.stdin)["config"]["digest"])' < "$RESULTS/image-manifest.json")
test "$IMAGE_ID" = "$(python3 tools/ci_interop/artifacts.py image-id)"
test "$(id -u)" -ne 0
docker run --rm --pull=never --platform linux/amd64 --network none --cap-drop ALL \
  --security-opt no-new-privileges:true --read-only --user "$(id -u):$(id -g)" \
  --tmpfs /tmp:rw,exec,nosuid,nodev,mode=1777 \
  --mount "type=bind,src=$GITHUB_WORKSPACE,dst=/checkout,readonly" \
  --mount "type=bind,src=$PREPARED,dst=/prepared,readonly" \
  --mount "type=bind,src=$RESULTS,dst=/results" --workdir /tmp \
  --env GITHUB_SHA --env GITHUB_RUN_ID --env GITHUB_RUN_ATTEMPT \
  "$IMAGE_REFERENCE" python3 /checkout/tools/ci_interop/wayland.py \
    --prepared /prepared --output /results \
    --profile "$PROFILE" --artifact-id "$PRODUCER_ARTIFACT_ID" \
    --manifest-sha256 "$MANIFEST_SHA256" \
    --producer-attempt "$PRODUCER_ATTEMPT" --image-id "$IMAGE_ID"
RESULT_SHA256=$(sha256sum "$RESULTS/result.json" | cut -d ' ' -f1)
python3 tools/ci_interop/artifacts.py verify-results \
  --result "$RESULTS/result.json" --result-sha256 "$RESULT_SHA256" \
  --image-id "$IMAGE_ID" \
  --revision "$GITHUB_SHA" --consumer-attempt "$GITHUB_RUN_ATTEMPT" \
  --profile "$PROFILE" --artifact-id "$PRODUCER_ARTIFACT_ID" \
  --manifest-sha256 "$MANIFEST_SHA256" \
  --producer-attempt "$PRODUCER_ATTEMPT"
```

## Retry and aggregate acceptance

Compiled build and distribution producer artifact names include the revision,
run ID and producing attempt. Dedicated interoperability result names also
include the profile and consuming attempt. These artifacts are selected by
immutable IDs and independent manifest or result hashes, never by a latest
artifact name. A partial retry may reuse earlier successful producer and
consumer attempts within the same candidate and run. Each accepted result must
satisfy `producerAttempt <= consumerAttempt <= aggregateAttempt`.

Foreign partitions publish evidence under stable partition/revision/run names,
with overwrite enabled so a retry replaces only its corresponding partition.
The aggregate downloads the nine separate directories into
`target/ci-foreign-results`. It checks exact partition and ordered case
coverage, all mandatory prerequisites, canonical evidence and the common JVM
producer ID, manifest hash and attempt. It rejects missing, additional or
incompatible partition evidence. A failed, cancelled or skipped matrix lane
cannot be accepted using previously successful evidence. The optional ordinary
compositor outcome is reported separately from executed passing cases.

Java and Protos plans and shard evidence with stable names are replaced on a
retry of their publishing job. Independent diagnostic uploads have attempt-bound
names. The aggregate still independently verifies the existing Java and Protos
plan and execution evidence.

The aggregate downloads both exact dedicated interoperability result artifacts
using their respective consumer outputs into
`target/ci-interop-evidence/jvm/result.json` and
`target/ci-interop-evidence/native/result.json`. It rejects missing or extra
result files, duplicate artifact IDs and mismatched profiles. It checks each
outer hash before parsing and reuses the pure `verify-results` validator for
both profiles. Each consumer verifies `environment.imageId` against the
independently obtained image configuration ID (`--image-id`); the aggregate
verifies it against the repository image lock. Both scoped and unscoped
aggregation require the complete foreign matrix, independent Native regressions,
both passing dedicated consumers and all other mandatory lanes. PR FULL
requirements remain mandatory. The required check remains `protos-pr-exhaustive`.

## One future concrete environment

1. Identify an actual external-library requirement.
2. Reuse these existing producer artifacts.
3. Add a bounded environment and explicit case runner.
4. Add its mandatory evidence to the aggregate contract.
5. Add focused regression coverage.

There is no plugin architecture, dynamic test discovery or generalized test DSL.
Offline focal tests are `python3 tools/tests/test_ci_interop.py`,
`python3 tools/tests/test_ci_validation_aggregate.py` and
`python3 scripts/test_validation_impact.py`.
