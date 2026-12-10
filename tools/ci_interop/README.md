# External-library CI interoperability

The ninth mandatory CI lane consumes the existing JVM foreign-provider and
Native Image producers. It compiles no product in the dedicated Fedora environment.
The initial and only environment is `wayland-clipboard-fedora44`, running the
existing `clipboard-wayland` scenario unchanged for both profiles. Missing tools,
unsupported protocols and incomplete evidence are failures.

## Data flow and interfaces

The existing `make prepare-protos-tests` supplies the shaded JAR and runtime
projection. The JVM producer packages them using `build_portable.build` with
`skip_project_build=True` and clean development-source identity, verifies the ZIP,
then invokes the existing full foreign-provider plan exactly once. Its explicit
`--export-tested-provider PATH` exports only the retained compiled provider after
the plan and `DISTRIBUTION_UNMODIFIED` verdict. It checks the original provider and
input ZIP digests; a failed export retains runner evidence and fails the invocation.
The optional runner argument `--diagnostics-dir PATH` copies failed-run evidence
into a new or empty directory without merging earlier evidence. The JVM producer
supplies `target/ci-logs/interop-foreign-provider`; the existing always-executed
`protos-foreign` diagnostic upload includes those files. Ordinary invocations
without this argument keep their existing temporary-evidence behavior.

After the unchanged `make test-native-ci`, the Native producer hashes
`target/native/protos`, packages that binary through `build_native.build`, verifies
the packaged member against the original hash, and checks that the original has
not changed. Packaging stays in the existing Oracle Linux 10 producer job.

```sh
python3 tools/ci_interop/artifacts.py produce-jvm --output target/ci-interop/jvm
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

`prepare` runs outside the container, using independently supplied producer manifest
hashes. It verifies source/runtime identity, clean development artifact kind,
toolchain compatibility, CRC, unique safe paths, regular-file types, topology,
complete internal checksums and executable modes before extraction. It reuses
the portable verifier, artifact identity reader, Native archive validator and
mode-preserving extractor. It does not execute the full distribution regressions.

```sh
python3 tools/ci_interop/artifacts.py prepare \
  --jvm "$JVM_BUNDLE" --native "$NATIVE_BUNDLE" \
  --jvm-manifest-sha256 "$JVM_MANIFEST_SHA256" \
  --native-manifest-sha256 "$NATIVE_MANIFEST_SHA256" \
  --output "$PREPARED"
```

`PREPARED` must be a private new/empty temporary directory outside the checkout
and both download directories. The prepared layout is:

```text
prepared/
  jvm/
    manifest.json
    ffm-provider.jar
    install/protos-<version>/...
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
`runId`, `consumerAttempt`, `environment`, `producers`, `results`, `status`.
Repository and revision have the same meaning as above.

| Nested object | Exact fields |
| --- | --- |
| `environment` | `id`, `fedoraBase`, `graalvmBase`, `imageId`, `fedoraVersion`, `swayVersion`, `wlClipboardVersion`, `javaVersion`, `packages` |
| `producers` | Exactly `jvm` and `native` |
| Each producer | `artifactId`, `manifestSha256`, `manifest` (complete producer manifest) |
| Each result | `profile`, `case`, `status`, `distributionSha256`, `providerSha256`, `nativeExecutableSha256`, `returncode`, `stdout`, `stderr`, `problems` |

The environment records both pinned image references, the built `sha256:` image
ID, actual Fedora/Sway/wl-copy/wl-paste/Java versions and the sorted installed RPM
inventory. All runtime observations must succeed with nonempty output within a
bounded timeout. Failed-observation placeholders are rejected. The reported Java
version and GraalVM Community release must match `toolchain.json`; Sway and
wl-clipboard must occur in the RPM inventory, without imposing historical package
versions. Exactly one result per profile is required, with `case=clipboard-wayland`.
Only JVM carries a provider digest; only Native carries an executable digest.
Digests must match the corresponding independently verified producer manifest.

Success requires both results and overall `status=PASS`, integer `returncode=0`,
`stdout="CLIPBOARD-WAYLAND-PASS\n"`, empty `stderr`, and `problems=[]`.
`UNSUPPORTED`, `NOT SELECTED`, `SKIPPED` and missing/duplicate profiles cannot pass.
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
against the exact candidate distributions.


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

For local use, first obtain verified producer bundles and their independent job
outputs. Export the exact candidate/run/attempt identity and selected artifact IDs
as shown below; choose temporary paths appropriate to your machine. Run `prepare`
above before invoking the environment. These commands do not produce artifacts.

```sh
export GITHUB_SHA='<candidate-sha>'
export GITHUB_RUN_ID='<original-run-id>'
export GITHUB_RUN_ATTEMPT='<consumer-attempt>'
export JVM_ARTIFACT_ID='<selected-jvm-artifact-id>'
export NATIVE_ARTIFACT_ID='<selected-native-artifact-id>'
export JVM_MANIFEST_SHA256='<independent-jvm-manifest-hash>'
export NATIVE_MANIFEST_SHA256='<independent-native-manifest-hash>'
export JVM_PRODUCER_ATTEMPT='<actual-jvm-attempt>'
export NATIVE_PRODUCER_ATTEMPT='<actual-native-attempt>'
export GITHUB_WORKSPACE="$PWD"
export RUNNER_TEMP=$(mktemp -d)
export PREPARED="$RUNNER_TEMP/prepared"
export RESULTS="$RUNNER_TEMP/results"
mkdir "$RESULTS"
# Set JVM_BUNDLE and NATIVE_BUNDLE to the separate downloaded bundle directories,
# then run the prepare command above.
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
    --jvm-artifact-id "$JVM_ARTIFACT_ID" --native-artifact-id "$NATIVE_ARTIFACT_ID" \
    --image-id "$IMAGE_ID"
RESULT_SHA256=$(sha256sum "$RESULTS/result.json" | cut -d ' ' -f1)
python3 tools/ci_interop/artifacts.py verify-results \
  --result "$RESULTS/result.json" --result-sha256 "$RESULT_SHA256" \
  --image-id "$IMAGE_ID" \
  --revision "$GITHUB_SHA" --consumer-attempt "$GITHUB_RUN_ATTEMPT" \
  --jvm-artifact-id "$JVM_ARTIFACT_ID" --jvm-manifest-sha256 "$JVM_MANIFEST_SHA256" \
  --jvm-producer-attempt "$JVM_PRODUCER_ATTEMPT" \
  --native-artifact-id "$NATIVE_ARTIFACT_ID" --native-manifest-sha256 "$NATIVE_MANIFEST_SHA256" \
  --native-producer-attempt "$NATIVE_PRODUCER_ATTEMPT"
```

## Retry and aggregate acceptance

All new upload names contain revision, run ID and the actual producing attempt.
Artifacts are immutable; no overwrite or name search selects them. A partial retry
retains successful earlier producer IDs/hashes/attempts. Producer attempts may
differ; acceptance requires `producerAttempt <= consumerAttempt <= aggregateAttempt`
and the exact same candidate/run. A repeated aggregate downloads the exact result
artifact returned by the applicable consumer, checks its outer hash before parsing,
and reuses the same pure result validator as `verify-results`. Before publishing
successful evidence, the consumer verifies `environment.imageId` against the
independently obtained container build ID (`--image-id`), not against an ID read
from the result itself. Both scoped and
unscoped aggregation require evidence, regardless of library selection. PR FULL
requirements and the other eight lanes remain mandatory.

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
