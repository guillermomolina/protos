# External-library CI interoperability

Two mandatory CI consumers reuse the existing JVM foreign-provider and Native
Image producers through one reusable workflow. `interoperability-jvm` depends
only on `protos-foreign`; `interoperability-native` depends only on `native-image`.
Each starts independently when its own producer succeeds. Neither compiles any
product or provider in the dedicated Fedora environment.
The initial and only environment is `wayland-clipboard-fedora44`, running the
existing `clipboard-wayland` scenario unchanged for both profiles. Missing tools,
unsupported protocols and incomplete evidence are failures.

## Data flow and interfaces

The existing `make prepare-protos-tests` supplies the shaded JAR and runtime
projection. The JVM producer invokes the canonical `make test-protos-foreign`
entry point with `PROTOS_CI_INTEROP_OUTPUT` to request CI artifact export.
The producer packages the inputs using `build_portable.build` with
`skip_project_build=True` and clean development-source identity, verifies the ZIP,
then invokes the existing full foreign-provider plan exactly once. Its explicit
`--export-tested-provider PATH` exports only the retained compiled provider after
the plan and `DISTRIBUTION_UNMODIFIED` verdict. It checks the original provider and
input ZIP digests; a failed export retains runner evidence and fails the invocation.
The optional runner argument `--diagnostics-dir PATH` copies failed-run evidence
into a new or empty directory without merging earlier evidence. The JVM producer
supplies `target/ci-logs/interop-foreign-provider`; the existing always-executed
`protos-foreign` diagnostic upload includes those files. Ordinary invocations
without this argument keep their existing temporary-evidence behavior. The
Makefile's optional CI output is mutually exclusive with
`PROTOS_FOREIGN_TEST_ARCHIVE`; normal local and release-admission invocations
retain their existing behavior.

After the unchanged `make test-native-ci`, the Native producer hashes
`target/native/protos`, packages that binary through `build_native.build`, verifies
the packaged member against the original hash, and checks that the original has
not changed. Packaging stays in the existing Oracle Linux 10 producer job.

```sh
make test-protos-foreign PROTOS_CI_INTEROP_OUTPUT=target/ci-interop/jvm
python3 tools/ci_interop/artifacts.py produce-native --output target/ci-interop/native
```

These commands require a clean candidate checkout with `GITHUB_SHA` equal to
`git rev-parse HEAD`, plus positive `GITHUB_RUN_ID` and `GITHUB_RUN_ATTEMPT`.
Outputs must be new or empty directories under ignored `target/`. No second Maven
or native-image build is invoked. Producer failures prevent bundle upload.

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

Both schemas reject extra/missing fields, duplicate JSON keys at any depth, NaN,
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
| `producer` | `protos-foreign` for JVM; `native-image` for Native |
| `distribution` | Exactly `file` (canonical basename) and `sha256` |
| `provider` | JVM: exactly `file=ffm-provider.jar` and `sha256`; Native: null |
| `nativeExecutableSha256` | Native: exact tested executable digest; JVM: null |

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
installations, and a writable private `/tmp`. No host desktop socket, devices,
HOME, credentials or Docker socket is mounted. The existing harness owns private
headless Pixman Sway, XWayland disabling, sockets and process cleanup.

JVM receives only the explicitly exported external provider and exact GraalVM.
Native receives no provider; its guest environment removes Java variables and
uses the existing isolated utility PATH without `java` or `mvn`. Python keeps its
ordinary PATH for compositor discovery. Both use private writable caches and a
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
IMAGE_ID=$(docker image inspect --format '{{.Id}}' "$IMAGE_REFERENCE")
test "$IMAGE_ID" = "$(python3 tools/ci_interop/artifacts.py image-id)"
test "$(id -u)" -ne 0
docker run --rm --platform linux/amd64 --network none --cap-drop ALL \
  --security-opt no-new-privileges:true --read-only --user "$(id -u):$(id -g)" \
  --tmpfs /tmp:rw,nosuid,nodev,mode=1777 \
  --mount "type=bind,src=$GITHUB_WORKSPACE,dst=/checkout,readonly" \
  --mount "type=bind,src=$PREPARED,dst=/prepared,readonly" \
  --mount "type=bind,src=$RESULTS,dst=/results" --workdir /tmp \
  --env GITHUB_SHA --env GITHUB_RUN_ID --env GITHUB_RUN_ATTEMPT \
  "$IMAGE_ID" python3 /checkout/tools/ci_interop/wayland.py \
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

All producer, result and diagnostic upload names contain the profile, revision,
run ID and actual producing or consuming attempt. Artifacts are immutable; no
overwrite or name search selects them. A partial retry retains successful earlier
producer and consumer IDs/hashes/attempts independently. Acceptance requires
`producerAttempt <= consumerAttempt <= aggregateAttempt` for each profile and
exactly the same candidate/run for both. The consumer attempts need not match.

The aggregate downloads both exact result artifacts using their respective
consumer outputs into `target/ci-interop-evidence/jvm/result.json` and
`target/ci-interop-evidence/native/result.json`. It rejects missing or extra
result files, duplicate artifact IDs and mismatched profiles. It checks each
outer hash before parsing and reuses the pure `verify-results` validator for
both profiles. Each consumer verifies `environment.imageId` against the
independently obtained image configuration ID (`--image-id`); the aggregate
verifies it against the repository image lock. Both scoped and unscoped
aggregation require both passing consumers, regardless of library selection.
PR FULL requirements and all eight other lanes remain mandatory. The required
check remains `protos-pr-exhaustive`.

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
