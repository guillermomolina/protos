#!/usr/bin/env python3
# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/protoslang/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

from __future__ import print_function

import json
import re
import runpy
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

TOOLCHAIN = {
    "schema": "protos-toolchain-v2",
    "java": {"bytecode_release": 25},
    "graalvm": {
        "distribution": "graalvm-community",
        "release": "25.6.5.1",
        "jdk_feature": 25,
        "jdk_version": "25.0.5.1",
        "container_channel": "25i6",
        "container_image": "ghcr.io/graalvm/native-image-community:25i6-25.0.5.1-ol10@sha256:821333cda14e1f820a6905960f2ff415c6c8ef9fa4ee0978e5b04083bbea0feb",
    },
    "graal_components": {"version": "25.6.5.1"},
    "maven": {"minimum_version": "3.9.9", "supported_major": 3},
    "policy": {
        "primary_runtime_alignment": "development-ci-distribution",
        "upgrade_mode": "explicit-validated-change",
        "floating_primary_runtime": False,
    },
}

CI_IMAGE_LOCK = {
    "schema": "protos-ci-image-lock-v1",
    "image": "ghcr.io/protoslang/protos-ci@sha256:94c01739a95d6bbcb197180b86ef3aaa8c429483686d29d2b12d50ae35028fc1",
}

CI_IMAGE = CI_IMAGE_LOCK["image"]
STALE_CI_IMAGE = (
    "ghcr.io/protoslang/protos-ci@sha256:"
    + ("0" * 64)
)


REPOSITORY = Path(__file__).resolve().parents[2]
CACHE_ACTION_PATH = Path(".github") / "actions" / "maven-cache-restore" / "action.yml"
DIAGNOSTICS_PATH = Path(".github") / "workflows" / "ci-diagnostics.yml"
DOWNLOAD_ACTION_PATH = Path(".github") / "actions" / "download-artifact-retry" / "action.yml"
INTEROP_PATH = Path(".github") / "workflows" / "interop.yml"

def materialize_fixture(source):
    return ("      - name: Materialize validated revision\n"
            "        uses: ./.github/actions/validated-revision\n"
            "        with:\n"
            "          identity: ${{ %s }}\n" % source)


PREPARE_MATERIALIZE = materialize_fixture("inputs.identity")
LANE_MATERIALIZE = materialize_fixture("needs.prepare.outputs.validated_identity")
# GITHUB037: the calling job that holds the validation slot, and the admission
# job that opens the called workflow.
VALIDATION_JOB = """  validation:
    needs: classify
    if: needs.classify.outputs.full == 'true'
    concurrency:
      group: protos-full-validation
      queue: max
      cancel-in-progress: false
    permissions:
      contents: read
      packages: read
      pull-requests: read
    uses: ./.github/workflows/validation.yml
    with:
      identity: ${{ needs.classify.outputs.identity }}
      exhaustive: ${{ github.event_name != 'workflow_dispatch' || inputs.exhaustive }}
"""
ADMISSION_JOB = """  admission:
    timeout-minutes: 5
    runs-on: ubuntu-latest
    permissions:
      contents: read
      pull-requests: read
    steps:
      - name: Check out repository
        if: github.event_name == 'pull_request'
        uses: actions/checkout@v7
        with:
          fetch-depth: 1
          persist-credentials: false
"""
ADMISSION_STEP = """      - name: Require the current candidate
        if: github.event_name == 'pull_request'
        env:
          GH_TOKEN: ${{ github.token }}
          ADMIT_PR: ${{ github.event.pull_request.number }}
          ADMIT_BASE: ${{ github.event.pull_request.base.sha }}
          ADMIT_HEAD: ${{ github.event.pull_request.head.sha }}
        run: python3 tools/merge_metadata/evidence.py admit --pr "$ADMIT_PR" --base "$ADMIT_BASE" --head "$ADMIT_HEAD"
"""
ADMISSION_JOB += ADMISSION_STEP
PREPARE_PERMISSIONS = """    permissions:
      contents: read
      packages: read
      pull-requests: read
"""
VALIDATION_HEAD = """name: FULL validation
on:
  workflow_call:
    inputs:
      identity:
        required: true
        type: string
      exhaustive:
        required: true
        type: boolean
permissions:
  contents: read
  packages: read
"""
CALLER_JOBS = ("classify", "acceptance", "validation")
CLASSIFY_JOB = """  classify:
    runs-on: ubuntu-latest
    outputs:
      mode: ${{ steps.classify.outputs.mode }}
      full: ${{ steps.classify.outputs.full }}
      identity: ${{ steps.classify.outputs.identity }}
    steps:
      - name: Check out repository
        uses: actions/checkout@v7
      - name: Classify validation candidate
        id: classify
        env:
          CLASSIFY_EVENT: ${{ github.event_name }}
          CLASSIFY_BASE: ${{ github.event.pull_request.base.sha }}
          CLASSIFY_HEAD: ${{ github.event.pull_request.head.sha }}
        run: python3 tools/merge_metadata/finalize.py classify --event "$CLASSIFY_EVENT" --base "$CLASSIFY_BASE" --head "$CLASSIFY_HEAD" --candidate "$GITHUB_SHA" >> "$GITHUB_OUTPUT"
"""
ACCEPTANCE_JOB = """  acceptance:
    name: ${{ needs.classify.outputs.mode == 'finalized' && 'protos-pr-exhaustive' || 'integration-acceptance' }}
    if: always()
    needs: classify
    runs-on: ubuntu-latest
    permissions:
      contents: read
      actions: read
    steps:
      - name: Require successful classification
        env:
          CLASSIFICATION: ${{ needs.classify.result }}
          MODE: ${{ needs.classify.outputs.mode }}
        run: |
          test "$CLASSIFICATION" = success
          test -n "$MODE"
      - name: Verify exact FULL evidence of the finalized candidate
        if: needs.classify.outputs.mode == 'finalized'
        env:
          GH_TOKEN: ${{ github.token }}
          ACCEPT_PR: ${{ github.event.pull_request.number }}
          ACCEPT_BASE: ${{ github.event.pull_request.base.sha }}
          ACCEPT_HEAD: ${{ github.event.pull_request.head.sha }}
        run: python3 tools/merge_metadata/evidence.py accept --pr "$ACCEPT_PR" --base "$ACCEPT_BASE" --head "$ACCEPT_HEAD" --candidate "$GITHUB_SHA" --output target/ci-acceptance/acceptance.json
      - name: Upload acceptance record
        if: needs.classify.outputs.mode == 'finalized'
        uses: actions/upload-artifact@v4
        with:
          name: acceptance-${{ github.sha }}-${{ github.run_attempt }}
          if-no-files-found: error
          path: target/ci-acceptance/acceptance.json
"""
RESTORE_STEP = """      - name: Restore Maven dependency cache
        id: maven-cache
        uses: ./.github/actions/maven-cache-restore
"""
SAVE_KEY = "${{ steps.maven-cache.outputs.cache-key }}"

PREPARED_ENV = (
    "        env:\n"
    "          MVN_FLAGS: ${{ steps.maven-cache.outputs.prepared-maven-flags }}\n"
)
RESOLVE_STEP = (
    "      - name: Resolve dynamic Java test dependencies\n"
    "        if: steps.maven-cache.outputs.cache-hit != 'true' || steps.maven-cache.outputs.restore-outcome != 'success'\n"
    + PREPARED_ENV
    + "        run: make prepare-java-test-dependencies\n"
)
VERIFY_STEP = """      - name: Verify prepared Java test dependencies offline
        env:
          MVN_FLAGS: "-o -Dmaven.repo.local=/root/.m2/repository"
        run: |
          make prepare-java-test-dependencies
"""
NATIVE_RESOLVE_STEP = RESOLVE_STEP.replace(
    "Resolve dynamic Java test dependencies",
    "Resolve Native Image Maven dependencies",
).replace(
    "prepare-java-test-dependencies",
    "prepare-native-maven-dependencies",
)
NATIVE_VERIFY_STEP = VERIFY_STEP.replace(
    "Verify prepared Java test dependencies offline",
    "Verify prepared Native Image Maven dependencies offline",
).replace(
    "prepare-java-test-dependencies",
    "prepare-native-maven-dependencies",
)

SAVE_STEP = """      - name: Save Maven dependency cache
        if: success() && steps.maven-cache.outputs.cache-hit != 'true'
        continue-on-error: true
        uses: actions/cache/save@v6
        with:
          path: /root/.m2/repository
          key: %s
""" % SAVE_KEY


PROTOS_MATRIX = """    strategy:
      fail-fast: false
      matrix:
        shard: [1, 2, 3, 4]
    env:
      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}
"""
PROTOS_PLAN_STEPS = """      - name: Obtain complete listing
        run: |
          mkdir -p target/protos-test-shards target/ci-logs
          bin/protos test --list-cases > target/protos-test-shards/listing.json 2> target/ci-logs/protos-plan.log
      - name: Plan
        run: >-
          python3 tools/ci_protos_test_shards.py plan
          --listing target/protos-test-shards/listing.json
          --count "$PROTOS_TEST_SHARD_COUNT"
          --jobs "$PROTOS_TEST_JOBS"
          --output target/protos-test-shards/plan.json
      - uses: actions/upload-artifact@v4
        with:
          name: protos-plan-${{ github.sha }}
          overwrite: true
          if-no-files-found: error
          path: |
            target/protos-test-shards/plan.json
            target/protos-test-shards/listing.json
"""
PROTOS_RUN = ('make test-protos-suite PROTOS_TEST_SHARD_COUNT="$PROTOS_TEST_SHARD_COUNT" '
              'PROTOS_TEST_SHARD_INDEX="$PROTOS_TEST_SHARD_INDEX" PROTOS_TEST_JOBS="$PROTOS_TEST_JOBS" '
              '2>&1 | tee target/ci-logs/protos-suite.log')
PROTOS_TRAP = "trap 'printf \"%s\\n\" \"$?\" > target/ci-logs/protos-suite.exit' EXIT"
PROTOS_SUITE_STEPS = """      - name: Obtain listings
        run: |
          bin/protos test --list-cases > target/protos-test-evidence/complete-listing.json
          bin/protos test --list-cases --shard-count "$PROTOS_TEST_SHARD_COUNT" --shard-run "$PROTOS_TEST_SHARD_INDEX" > target/protos-test-evidence/shard-listing.json
      - name: Run partition
        run: |
          %s
          %s
      - name: Record evidence
        if: always()
        run: >-
          python3 tools/ci_protos_test_shards.py report
          --listing target/protos-test-evidence/complete-listing.json
          --shard-listing target/protos-test-evidence/shard-listing.json
          --log target/ci-logs/protos-suite.log
          --exit-status-file target/ci-logs/protos-suite.exit
          --count "$PROTOS_TEST_SHARD_COUNT"
          --index "$PROTOS_TEST_SHARD_INDEX"
          --jobs "$PROTOS_TEST_JOBS"
          --output target/protos-test-evidence/protos-result.json
      - name: Upload evidence
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: protos-evidence-suite-${{ matrix.shard }}-${{ github.sha }}
          overwrite: true
          if-no-files-found: error
          path: |
            target/protos-test-evidence/
            target/ci-logs/protos-suite.log
            target/ci-logs/protos-suite.exit
""" % (PROTOS_TRAP, PROTOS_RUN)


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def write_ci(path, flat):
    """Write one flat CI fixture as tests.yml and its called validation.yml.

    The fixtures and their mutations describe all jobs in one text; the split
    keeps every mutated byte in the workflow that owns it.
    """
    head, jobs = flat.split("\njobs:\n", 1)
    head += "\n"
    env = re.search(r"(?ms)^env:\n.*?(?=^defaults:\n)", head).group(0)
    defaults = head[head.index("defaults:\n"):]
    parts = re.split(r"(?m)^(?=  [A-Za-z0-9_-]+:\n)", jobs)
    called = [part for part in parts if part.split(":", 1)[0].strip() not in CALLER_JOBS]
    calling = [part for part in parts if part not in called]
    write(path, head.replace(env, "", 1) + "jobs:\n" + "".join(calling))
    write(lanes_of(path), VALIDATION_HEAD + env + defaults + "jobs:\n" + "".join(called))


def lanes_of(path):
    return path.with_name("validation.yml")


def serialized_validation_checks(good_ci, workflow, workflow_command):
    """GITHUB037: one bounded slot, taken once and never waited on cyclically."""
    def job(name, before, after):
        return mutate_job(good_ci, name, before, after)

    slot = "      group: protos-full-validation\n"
    admit = "        run: python3 tools/merge_metadata/evidence.py admit"
    drift = (
        ("replaced pending candidates", job("validation", "      queue: max\n", "")),
        ("cancelled unrelated validation", job(
            "validation", "      cancel-in-progress: false\n", "      cancel-in-progress: true\n")),
        ("per-PR slot", job("validation", slot, "      group: protos-full-${{ github.ref }}\n")),
        ("missing slot", job("validation", "    concurrency:\n" + slot
                             + "      queue: max\n      cancel-in-progress: false\n", "")),
        ("slot held for acceptance", job("validation", "    needs: classify\n",
                                         "    needs: [classify, acceptance]\n")),
        ("acceptance waits for the slot", job("acceptance", "    needs: classify\n",
                                              "    needs: [classify, validation]\n")),
        ("acceptance takes the slot", job(
            "acceptance", "    runs-on: ubuntu-latest\n",
            "    runs-on: ubuntu-latest\n    concurrency:\n" + slot)),
        ("recursive slot", job("prepare", "    needs: admission\n",
                               "    needs: admission\n    concurrency:\n" + slot)),
        ("workflow-level slot", good_ci.replace(
            "  group: ci-${{ github.workflow }}-${{ github.event_name }}-${{ github.ref }}\n",
            "  group: protos-full-validation\n", 1)),
        ("superseded run keeps waiting", good_ci.replace(
            "  cancel-in-progress: ${{ github.event_name == 'pull_request' }}\n",
            "  cancel-in-progress: false\n", 1)),
        ("cancelled manual run", good_ci.replace(
            "  cancel-in-progress: ${{ github.event_name == 'pull_request' }}\n",
            "  cancel-in-progress: true\n", 1)),
        ("wider permissions", job("validation", "      contents: read\n", "      contents: write\n")),
        ("ignored admission", job("prepare", "    needs: admission\n",
                                  "    needs: admission\n    if: always()\n")),
        ("bypassed admission", job("prepare", "    needs: admission\n", "")),
        ("tolerated admission", job("admission", admit, "        continue-on-error: true\n" + admit)),
        ("missing admission check", job("admission", "evidence.py admit", "evidence.py prospective")),
        ("lanes start without a second check", job("prepare", ADMISSION_STEP, "")),
        ("second check before the preparation", job(
            "prepare", ADMISSION_STEP, ADMISSION_STEP + "      - run: make late-preparation\n")),
        ("tolerated second check", job("prepare", ADMISSION_STEP, ADMISSION_STEP.replace(
            "        run:", "        continue-on-error: true\n        run:"))),
        ("wider preparation permissions", job("prepare", "      pull-requests: read\n",
                                              "      pull-requests: write\n")),
        ("unbounded lane", job("java-serial", "    timeout-minutes: 30\n", "")),
        ("excessive lane bound", job("native-image", "    timeout-minutes: 30\n",
                                     "    timeout-minutes: 120\n")),
        ("lane outside the slot", job("validation", "    uses: ./.github/workflows/validation.yml\n",
                                      "    uses: ./.github/workflows/interop.yml\n")),
    )
    for label, text in drift:
        require(text != good_ci, "serialized validation fixture did not apply: " + label)
        write_ci(workflow, text)
        require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                "unsafe validation queue accepted: " + label)
    write_ci(workflow, good_ci)
    called = lanes_of(workflow).read_text(encoding="utf-8")
    for label, before, after in (
            ("independently triggered validation", "on:\n", "on:\n  workflow_dispatch:\n"),
            ("called workflow group", "permissions:\n",
             "concurrency:\n  group: protos-full-validation\npermissions:\n")):
        changed = called.replace(before, after, 1)
        require(changed != called, "called workflow fixture did not apply: " + label)
        write(lanes_of(workflow), changed)
        require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                "unsafe called workflow accepted: " + label)
    write_ci(workflow, good_ci)
    require(workflow_command(workflow, "aggregate") == "distributed validation gates",
            "serialized validation fixture was rejected")


def cache_action_text():
    # The shared restore action is exercised as committed.
    return (REPOSITORY / CACHE_ACTION_PATH).read_text(encoding="utf-8")


def diagnostics_text(image):
    # The committed diagnostic workflow, rebound to the fixture CI image.
    text = (REPOSITORY / DIAGNOSTICS_PATH).read_text(encoding="utf-8")
    return re.sub(r"(?m)^(\s+image: ).+$", lambda m: m.group(1) + image, text)


JVM_BUILD_ENV = """      PROTOS_CI_JAVA_BUILD: "1"
      PROTOS_CI_JAVA_BUILD_BUNDLE: target/ci-java-build-input
      PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256: ${{ needs.prepare.outputs.java_build_manifest_sha256 }}
      PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT: ${{ needs.prepare.outputs.java_build_producer_attempt }}
"""

FIXTURE_MAVEN_JOBS = (
    "prepare", "compilerability", "java-parallel",
    "java-serial", "native-image",
)

FIXTURE_JVM_CONSUMERS = (
    "compilerability", "java-parallel", "java-serial",
    "protos-plan", "protos-suite", "native-image",
)

FOREIGN_MATRIX = """    strategy:
      fail-fast: false
      matrix:
        partition: ${{ fromJSON(needs.prepare.outputs.foreign_partitions) }}
    env:
      PROTOS_CI_FOREIGN_PARTITION: ${{ matrix.partition }}
      PROTOS_CI_FOREIGN_ARTIFACT_ID: ${{ needs.prepare.outputs.interop_artifact_id }}
"""

FOREIGN_EVIDENCE_UPLOAD = """      - name: Upload foreign evidence
        uses: actions/upload-artifact@v4
        with:
          name: foreign-evidence-${{ matrix.partition }}-${{ github.sha }}-${{ github.run_id }}
          path: target/ci-foreign-evidence/result.json
          if-no-files-found: error
          overwrite: true
"""

FOREIGN_EVIDENCE_DOWNLOAD = """      - name: Download foreign evidence
        if: always() && needs.protos-foreign.result == 'success'
        uses: ./.github/actions/download-artifact-retry
        with:
          pattern: foreign-evidence-*-${{ github.sha }}-${{ github.run_id }}
          path: target/ci-foreign-results
          merge-multiple: false
"""

FOREIGN_MATRIX_EXPORT = (
    "      - name: Export foreign matrix\n"
    "        id: foreign-partitions\n"
    '        run: python3 tools/ci_interop/artifacts.py foreign-partitions >> "$GITHUB_OUTPUT"\n'
)


def fixture_outputs(prefix, upload, identity):
    return "".join(
        "      %s: ${{ steps.%s.outputs.%s }}\n" % (name, step, field)
        for name, step, field in (
            (prefix + "_artifact_id", upload, "artifact-id"),
            (prefix + "_manifest_sha256", identity, "manifest_sha256"),
            (prefix + "_producer_attempt", identity, "producer_attempt"),
        )
    )


def fixture_bundle_env(profile, producer):
    return (
        "      PROTOS_CI_BUNDLE: target/ci-interop-input/" + profile + "\n"
        "      PROTOS_CI_MANIFEST_SHA256: "
        "${{ needs." + producer + ".outputs.interop_manifest_sha256 }}\n"
        "      PROTOS_CI_PRODUCER_ATTEMPT: "
        "${{ needs." + producer + ".outputs.interop_producer_attempt }}\n"
    )


def fixture_download(producer, output, destination):
    return (
        "      - name: Download exact producer artifact\n"
        "        uses: ./.github/actions/download-artifact-retry\n"
        "        with:\n"
        "          artifact-ids: ${{ needs.%s.outputs.%s }}\n"
        "          path: %s\n"
        "          merge-multiple: true\n"
    ) % (producer, output, destination)


JVM_BUILD_DOWNLOAD = fixture_download(
    "prepare", "java_build_artifact_id",
    "target/ci-java-build-input",
)

JVM_BUILD_RESTORE = (
    "      - name: Restore compiled JVM build\n"
    "        run: make restore-java-ci\n"
)


def fixture_upload(name, identifier, destination):
    return (
        "      - name: Upload producer bundle\n"
        "        id: %s\n"
        "        uses: actions/upload-artifact@v4\n"
        "        with:\n"
        "          name: %s-${{ github.sha }}-${{ github.run_id }}-${{ github.run_attempt }}\n"
        "          path: %s/\n"
        "          if-no-files-found: error\n"
        "          compression-level: 0\n"
    ) % (identifier, name, destination)


def fixture_jvm_package():
    return (
        "      - name: Package JVM build\n"
        "        id: java-build-identity\n"
        '        run: python3 tools/ci_interop/java_build.py pack --output target/ci-java-build >> "$GITHUB_OUTPUT"\n'
        + fixture_upload(
            "java-build", "java-build-upload",
            "target/ci-java-build")
    )


def fixture_interop_package(profile):
    destination = "target/ci-interop/" + profile

    return (
        "      - name: Package interoperability producer\n"
        "        run: python3 tools/ci_interop/artifacts.py produce-%s --output %s\n"
        "      - name: Record interoperability identity\n"
        "        id: interop-identity\n"
        "        run: |\n"
        """          printf 'manifest_sha256=%%s\\n' "$(sha256sum %s/manifest.json | cut -d ' ' -f1)" >> "$GITHUB_OUTPUT"\n"""
        """          printf 'producer_attempt=%%s\\n' "$GITHUB_RUN_ATTEMPT" >> "$GITHUB_OUTPUT"\n"""
    ) % (profile, destination, destination) + fixture_upload(
        "interop-" + profile, "interop-upload", destination)


def mutate_job(text, name, before, after):
    """Apply a negative mutation only to the intended synthetic lane."""
    marker = "  " + name + ":\n"
    assert text.count(marker) == 1, name

    start = text.index(marker)
    tail = text[start + len(marker):]

    next_job = re.search(
        r"(?m)^  [A-Za-z0-9_-]+:\n", tail)

    end = (
        start + len(marker) + next_job.start()
        if next_job else len(text)
    )

    body = text[start:end]

    assert body.count(before) == 1, (
        name, before, body.count(before)
    )

    return text[:start] + body.replace(
        before, after, 1
    ) + text[end:]


def ci_job(name, image, command, cache_action="actions/cache/save@v6", workers="2"):
    extra = ""

    if name == "prepare":
        extra = "    needs: admission\n" + PREPARE_PERMISSIONS + """    outputs:
      validated_identity: ${{ inputs.identity }}
      count: ${{ steps.plan.outputs.count }}
      indices: ${{ steps.plan.outputs.indices }}
      foreign_partitions: ${{ steps.foreign-partitions.outputs.partitions }}
"""
        extra += fixture_outputs(
            "java_build", "java-build-upload", "java-build-identity")
        extra += fixture_outputs(
            "interop", "interop-upload", "interop-identity")

    elif name == "java-parallel":
        extra = """    needs: prepare
    strategy:
      fail-fast: false
      matrix:
        shard: ${{ fromJSON(needs.prepare.outputs.indices) }}
    env:
      JAVA_TEST_SHARD_COUNT: ${{ needs.prepare.outputs.count }}
      JAVA_TEST_SHARD_INDEX: ${{ matrix.shard }}
"""

    elif name in ("java-serial", "compilerability", "protos-plan"):
        extra = "    needs: prepare\n    env:\n"

    elif name == "protos-suite":
        extra = "    needs: prepare\n" + PROTOS_MATRIX

    elif name == "protos-foreign":
        extra = (
            "    needs: prepare\n"
            + FOREIGN_MATRIX
            + fixture_bundle_env("jvm", "prepare")
        )

    elif name == "native-image":
        extra = "    needs: prepare\n    outputs:\n"
        extra += "      validated_identity: ${{ needs.prepare.outputs.validated_identity }}\n"
        extra += fixture_outputs(
            "interop", "interop-upload", "interop-identity")
        extra += "    env:\n"

    elif name == "native-regressions":
        extra = (
            "    needs: [prepare, native-image]\n    env:\n"
            + fixture_bundle_env("native", "native-image")
            + "      PROTOS_CI_JVM_BUNDLE: target/ci-interop-input/jvm\n"
            + "      PROTOS_CI_JVM_MANIFEST_SHA256: "
            + "${{ needs.prepare.outputs.interop_manifest_sha256 }}\n"
            + "      PROTOS_CI_JVM_PRODUCER_ATTEMPT: "
            + "${{ needs.prepare.outputs.interop_producer_attempt }}\n"
        )

    else:
        raise AssertionError(name)

    if name in FIXTURE_JVM_CONSUMERS:
        extra += JVM_BUILD_ENV

    body = "  %s:\n%s    container:\n      image: %s\n    timeout-minutes: 30\n    steps:\n" % (
        name, extra, image)

    body += PREPARE_MATERIALIZE if name == "prepare" else LANE_MATERIALIZE

    if name in FIXTURE_MAVEN_JOBS:
        body += RESTORE_STEP

    if name in FIXTURE_JVM_CONSUMERS:
        body += JVM_BUILD_DOWNLOAD + JVM_BUILD_RESTORE

    if name in ("java-parallel", "java-serial"):
        body += """      - uses: ./.github/actions/download-artifact-retry
        with:
          name: java-plan-${{ github.sha }}
"""

    if name == "protos-foreign":
        body += fixture_download(
            "prepare", "interop_artifact_id",
            "target/ci-interop-input/jvm")

    if name == "native-regressions":
        body += fixture_download(
            "native-image", "interop_artifact_id",
            "target/ci-interop-input/native")
        body += fixture_download(
            "prepare", "interop_artifact_id",
            "target/ci-interop-input/jvm")

    for item in command.splitlines():
        body += "      - name: Execute target\n"

        if name in FIXTURE_MAVEN_JOBS:
            body += PREPARED_ENV

        body += "        run: %s\n" % item

    if name == "prepare":
        body += RESOLVE_STEP + VERIFY_STEP
        body += NATIVE_RESOLVE_STEP + NATIVE_VERIFY_STEP
        body += SAVE_STEP.replace(
            "actions/cache/save@v6", cache_action)
        body += '      - run: python3 tools/ci_java_test_shards.py outputs >> "$GITHUB_OUTPUT"\n'
        body += FOREIGN_MATRIX_EXPORT
        body += fixture_jvm_package()
        body += fixture_interop_package("jvm")
        body += ADMISSION_STEP

    elif name == "protos-plan":
        body += PROTOS_PLAN_STEPS.replace(
            "      - uses: actions/upload-artifact@v4\n",
            "      - name: Verify unchanged JVM build\n"
            "        run: make verify-java-ci\n"
            "      - uses: actions/upload-artifact@v4\n",
            1,
        )

    elif name == "protos-suite":
        body += PROTOS_SUITE_STEPS

    elif name == "protos-foreign":
        body += FOREIGN_EVIDENCE_UPLOAD

    elif name == "native-image":
        body += fixture_interop_package("native")

    return body

def ci_workflow(test_image, test_command, cache_action="actions/cache/save@v6", workers="2"):
    commands = {
        "prepare": "make prepare-java-ci",
        "compilerability": "make check-static\nmake test-native-tls-quick",
        "java-parallel": test_command,
        "java-serial": "make test-java-serial",
        "protos-plan": "",
        "protos-suite": "",
        "protos-foreign": "make test-protos-foreign-ci",
        "native-image": "make build-native-ci",
        "native-regressions": "make test-native-regressions",
    }
    text = """name: CI
on:
  pull_request:
  workflow_dispatch:
    inputs:
      exhaustive:
        description: Require exhaustive functional coverage
        type: boolean
        default: true
  schedule:
    - cron: '0 3 * * 0'
concurrency:
  group: ci-${{ github.workflow }}-${{ github.event_name }}-${{ github.ref }}
  cancel-in-progress: ${{ github.event_name == 'pull_request' }}
env:
  JAVA_TEST_SHARD_COUNT: "4"
  JAVA_TEST_JOBS: "%s"
  PROTOS_TEST_JOBS: "%s"
  PROTOS_TEST_SHARD_COUNT: "4"
defaults:
  run:
    shell: bash
jobs:
""" % (workers, workers) + CLASSIFY_JOB + ACCEPTANCE_JOB + VALIDATION_JOB + ADMISSION_JOB
    text += "".join(ci_job(name, test_image, command, cache_action, workers)
                    for name, command in commands.items())
    return text + """  interoperability-jvm:
    needs: prepare
    uses: ./.github/workflows/interop.yml
    with:
      profile: jvm
      artifact-id: ${{ needs.prepare.outputs.interop_artifact_id }}
      manifest-sha256: ${{ needs.prepare.outputs.interop_manifest_sha256 }}
      producer-attempt: ${{ needs.prepare.outputs.interop_producer_attempt }}
      validated-identity: ${{ needs.prepare.outputs.validated_identity }}
  interoperability-native:
    needs: native-image
    uses: ./.github/workflows/interop.yml
    with:
      profile: native
      artifact-id: ${{ needs.native-image.outputs.interop_artifact_id }}
      manifest-sha256: ${{ needs.native-image.outputs.interop_manifest_sha256 }}
      producer-attempt: ${{ needs.native-image.outputs.interop_producer_attempt }}
      validated-identity: ${{ needs.native-image.outputs.validated_identity }}
  aggregate:
    if: always() && needs.prepare.result != 'skipped'
    needs: [prepare, compilerability, java-parallel, java-serial, protos-plan, protos-suite, protos-foreign, native-image, native-regressions, interoperability-jvm, interoperability-native]
    timeout-minutes: 15
    steps:
""" + LANE_MATERIALIZE + """      - uses: ./.github/actions/download-artifact-retry
        with:
          name: java-plan-${{ github.sha }}
      - uses: ./.github/actions/download-artifact-retry
        with:
          pattern: java-evidence-*-${{ github.sha }}
      - uses: ./.github/actions/download-artifact-retry
        if: always()
        with:
          name: protos-plan-${{ github.sha }}
          path: target/protos-test-shards
      - uses: ./.github/actions/download-artifact-retry
        if: always()
        with:
          pattern: protos-evidence-*-${{ github.sha }}
          path: target/ci-protos-evidence
""" + FOREIGN_EVIDENCE_DOWNLOAD + """      - name: Download exact JVM interoperability evidence
        if: always() && needs.interoperability-jvm.result == 'success' && needs.interoperability-jvm.outputs.artifact_id != ''
        uses: ./.github/actions/download-artifact-retry
        with:
          artifact-ids: ${{ needs.interoperability-jvm.outputs.artifact_id }}
          path: target/ci-interop-evidence/jvm
          merge-multiple: true
      - name: Download exact NATIVE interoperability evidence
        if: always() && needs.interoperability-native.result == 'success' && needs.interoperability-native.outputs.artifact_id != ''
        uses: ./.github/actions/download-artifact-retry
        with:
          artifact-ids: ${{ needs.interoperability-native.outputs.artifact_id }}
          path: target/ci-interop-evidence/native
          merge-multiple: true
      - name: Verify dependencies and coverage
        if: always()
        run: python3 tools/ci_validation_aggregate.py --plan p --results r --dependencies "$DEPENDENCIES" --protos-plan target/protos-test-shards/plan.json --protos-results target/ci-protos-evidence --protos-shard-count "$PROTOS_TEST_SHARD_COUNT" --interop-results target/ci-interop-evidence --foreign-results target/ci-foreign-results --pr-number "$INTEGRATION_PR" --pr-base "$INTEGRATION_BASE" --pr-head "$INTEGRATION_HEAD" --event-candidate "$INTEGRATION_CANDIDATE" --classification "$VALIDATED_IDENTITY"
        env:
          DEPENDENCIES: ${{ toJSON(needs) }}
          INTEGRATION_PR: ${{ github.event.pull_request.number }}
          INTEGRATION_BASE: ${{ github.event.pull_request.base.sha }}
          INTEGRATION_HEAD: ${{ github.event.pull_request.head.sha }}
          INTEGRATION_CANDIDATE: ${{ github.sha }}
          VALIDATED_IDENTITY: ${{ needs.prepare.outputs.validated_identity }}
      - name: Upload aggregate evidence
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: aggregate-${{ github.sha }}-${{ github.run_attempt }}
          if-no-files-found: error
          path: target/ci-aggregate/result.json
"""


SCOPED_SELECTOR_COUNTS = ('--core-shard-count "$PROTOS_CORE_TEST_SHARD_COUNT" '
                          '--libraries-shard-count "$PROTOS_LIBRARIES_TEST_SHARD_COUNT" '
                          '--library-shard-count "$PROTOS_LIBRARY_TEST_SHARD_COUNT"')
SCOPED_AGGREGATE_COUNTS = ('--protos-core-shard-count "$PROTOS_CORE_TEST_SHARD_COUNT" '
                           '--protos-libraries-shard-count "$PROTOS_LIBRARIES_TEST_SHARD_COUNT" '
                           '--protos-library-shard-count "$PROTOS_LIBRARY_TEST_SHARD_COUNT"')
SCOPED_TOP_COUNTS = ('  PROTOS_CORE_TEST_SHARD_COUNT: "2"\n'
                     '  PROTOS_LIBRARIES_TEST_SHARD_COUNT: "6"\n'
                     '  PROTOS_LIBRARY_TEST_SHARD_COUNT: "4"\n')
MATRIX_COUNT_BINDING = "      PROTOS_TEST_SHARD_COUNT: ${{ matrix.shardCount }}\n"


def scoped_ci_workflow(test_image=CI_IMAGE, test_command="make test-java-parallel",
                       cache_action="actions/cache/save@v6", workers="2"):
    """The GITHUB029 scope-selected workflow with static 2/6/4 Protos counts."""
    text = ci_workflow(test_image, test_command, cache_action, workers)
    text = text.replace('  PROTOS_TEST_SHARD_COUNT: "4"\n', SCOPED_TOP_COUNTS, 1)
    text = text.replace("      indices: ${{ steps.plan.outputs.indices }}\n",
                        "      indices: ${{ steps.plan.outputs.indices }}\n"
                        "      protos_matrix: ${{ steps.impact.outputs.matrix }}\n"
                        "      protos_planning_matrix: ${{ steps.impact.outputs.planning_matrix }}\n", 1)
    selector = """      - name: Select requirements
        id: impact
        env:
          IMPACT_EVENT: ${{ github.event_name }}
          IMPACT_BASE: ${{ github.event.pull_request.base.sha || github.event.before }}
          IMPACT_HEAD: ${{ github.event.pull_request.head.sha || github.sha }}
        run: python3 scripts/validation_impact.py --event "$IMPACT_EVENT" --base "$IMPACT_BASE" --head "$IMPACT_HEAD" --exhaustive """ + SCOPED_SELECTOR_COUNTS + """ --ci-output target/validation-requirements/requirements.json >> "$GITHUB_OUTPUT"
      - name: Upload requirements
        uses: actions/upload-artifact@v4
        with:
          name: validation-requirements-${{ github.sha }}
          overwrite: true
          if-no-files-found: error
          path: target/validation-requirements/requirements.json
"""
    text = text.replace("      - run: python3 tools/ci_java_test_shards.py outputs", selector +
                        "      - run: python3 tools/ci_java_test_shards.py outputs", 1)
    for job, output in (("protos-plan", "protos_planning_matrix"), ("protos-suite", "protos_matrix")):
        matrix = ("    needs: prepare\n    strategy:\n      fail-fast: false\n      matrix:\n"
                  "        include: ${{ fromJSON(needs.prepare.outputs." + output + ") }}\n"
                  "    env:\n      PROTOS_REPOSITORY_TEST_SCOPE: ${{ matrix.scope }}\n" + MATRIX_COUNT_BINDING)
        if job == "protos-suite":
            matrix += "      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n"
            old = "    needs: prepare\n" + PROTOS_MATRIX + JVM_BUILD_ENV
            matrix = matrix.replace(
                "    env:\n", "    env:\n" + JVM_BUILD_ENV, 1)
            assert text.count(old) == 1
            text = text.replace(old, matrix, 1)
        else:
            old = "  protos-plan:\n    needs: prepare\n    env:\n" + JVM_BUILD_ENV
            matrix = matrix.replace(
                "    env:\n", "    env:\n" + JVM_BUILD_ENV, 1)
            assert text.count(old) == 1
            text = text.replace(old, "  protos-plan:\n" + matrix, 1)
    text = text.replace('--jobs "$PROTOS_TEST_JOBS"\n',
                        '--jobs "$PROTOS_TEST_JOBS"\n          --scope "$PROTOS_REPOSITORY_TEST_SCOPE"\n')
    text = text.replace("name: protos-plan-${{ github.sha }}",
                        "name: protos-plan-${{ matrix.scopeIndex }}-${{ github.sha }}", 1)
    text = text.replace("name: protos-plan-${{ github.sha }}",
                        "pattern: protos-plan-[0-9]*-${{ github.sha }}")
    text = text.replace("protos-evidence-suite-${{ matrix.shard }}",
                        "protos-evidence-suite-${{ matrix.scopeIndex }}-${{ matrix.shard }}")
    text = text.replace("      - name: Verify dependencies and coverage\n", """      - name: Download requirements
        if: always()
        uses: ./.github/actions/download-artifact-retry
        with:
          name: validation-requirements-${{ github.sha }}
          path: target/validation-requirements
      - name: Verify dependencies and coverage
""")
    text = text.replace("  aggregate:\n    if: always()",
                        "  aggregate:\n    name: ${{ github.event_name == 'pull_request' && "
                        "'protos-pr-validation' || 'aggregate' }}\n    if: always()", 1)
    text = text.replace("run: python3 tools/ci_validation_aggregate.py --plan p",
                        'run: python3 tools/ci_validation_aggregate.py --event "$VALIDATION_EVENT" --plan p', 1)
    text = text.replace("          DEPENDENCIES: ${{ toJSON(needs) }}\n",
                        "          DEPENDENCIES: ${{ toJSON(needs) }}\n"
                        "          VALIDATION_EVENT: ${{ github.event_name }}\n", 1)
    text = text.replace('--protos-shard-count "$PROTOS_TEST_SHARD_COUNT"', SCOPED_AGGREGATE_COUNTS, 1)
    return text.replace("--protos-plan target/protos-test-shards/plan.json",
                        "--requirements target/validation-requirements/requirements.json "
                        "--protos-plan target/protos-test-shards")


def make_fixture(
    root,
    *,
    development_drift=False,
    old_c_state=False,
    ci_command_drift=False,
    ci_cache_drift=False,
    ci_workers_drift=False,
):
    selected_image = TOOLCHAIN["graalvm"]["container_image"]
    write(root / "toolchain.json", json.dumps(TOOLCHAIN, indent=2) + "\n")
    write(
        root / ".github" / "ci-image-lock.json",
        json.dumps(CI_IMAGE_LOCK, indent=2) + "\n",
    )

    components = "24.0.0" if old_c_state else "25.6.5.1"
    graal_dependencies = """<dependencies>
<dependency><groupId>org.graalvm.sdk</groupId><artifactId>graal-sdk</artifactId><version>${graalvm.version}</version></dependency>
<dependency><groupId>org.graalvm.polyglot</groupId><artifactId>polyglot</artifactId><version>${graalvm.version}</version></dependency>
<dependency><groupId>org.graalvm.truffle</groupId><artifactId>truffle-api</artifactId><version>${graalvm.version}</version></dependency>
<dependency><groupId>org.graalvm.truffle</groupId><artifactId>truffle-runtime</artifactId><version>${graalvm.version}</version><scope>runtime</scope></dependency>
<dependency><groupId>org.graalvm.polyglot</groupId><artifactId>dap</artifactId><version>${graalvm.version}</version><type>pom</type><scope>runtime</scope></dependency>
<dependency><groupId>org.graalvm.polyglot</groupId><artifactId>lsp</artifactId><version>${graalvm.version}</version><type>pom</type><scope>test</scope></dependency>
</dependencies>"""

    graph_projection = ""
    shade_externalization = ""
    if not old_c_state:
        graph_projection = """<plugin>
<groupId>org.apache.maven.plugins</groupId><artifactId>maven-dependency-plugin</artifactId><version>3.11.0</version>
<executions><execution><id>materialize-canonical-graal-runtime-plane</id><configuration><graphRoots>
<graphRoot><groupId>org.graalvm.sdk</groupId><artifactId>graal-sdk</artifactId></graphRoot>
<graphRoot><groupId>org.graalvm.polyglot</groupId><artifactId>polyglot</artifactId></graphRoot>
<graphRoot><groupId>org.graalvm.truffle</groupId><artifactId>truffle-api</artifactId></graphRoot>
<graphRoot><groupId>org.graalvm.truffle</groupId><artifactId>truffle-runtime</artifactId></graphRoot>
<graphRoot><groupId>org.graalvm.polyglot</groupId><artifactId>dap</artifactId></graphRoot>
</graphRoots></configuration></execution></executions>
</plugin>"""
        shade_externalization = (
            "<artifactSet><excludes><exclude>org.graalvm.*:*</exclude>"
            "</excludes></artifactSet>"
        )

    pom = """<project xmlns="http://maven.apache.org/POM/4.0.0">
<properties><maven.compiler.release>25</maven.compiler.release><graalvm.version>%s</graalvm.version></properties>
%s
<build><plugins>
<plugin><artifactId>maven-shade-plugin</artifactId><configuration>
%s
<transformers><transformer implementation="org.apache.maven.plugins.shade.resource.ServicesResourceTransformer"/>
<transformer implementation="org.apache.maven.plugins.shade.resource.ManifestResourceTransformer"><manifestEntries><Multi-Release>true</Multi-Release></manifestEntries></transformer></transformers>
<filters><filter><excludes><exclude>META-INF/*.SF</exclude><exclude>META-INF/*.DSA</exclude><exclude>META-INF/*.RSA</exclude></excludes></filter></filters>
</configuration></plugin>
%s
</plugins></build></project>
""" % (components, graal_dependencies, shade_externalization, graph_projection)
    write(root / "pom.xml", pom)
    if development_drift:
        write(
            root / ".devcontainer" / "Dockerfile",
            "FROM %s\n"
            "RUN microdnf install -y \\\n"
            "        maven \\\n"
            "    && microdnf clean all\n" % selected_image,
        )
    else:
        write(
            root / ".devcontainer" / "Dockerfile",
            "FROM %s\n"
            "RUN microdnf install -y \\\n"
            "        findutils \\\n"
            "        procps \\\n"
            "    && microdnf clean all\n"
            "RUN microdnf install -y \\\n"
            "        --enablerepo=ol10_codeready_builder \\\n"
            "        maven \\\n"
            "        maven-unbound \\\n"
            "    && microdnf clean all\n"
            'ENV PATH="${JAVA_HOME}/bin:${PATH}"\n' % selected_image,
        )

    test_ci_image = STALE_CI_IMAGE if development_drift else CI_IMAGE
    test_command = "make test-protos" if ci_command_drift else "make test-java-parallel"
    test_workers = "6" if ci_workers_drift else "2"
    test_cache_action = (
        "actions/cache/save@v5"
        if ci_cache_drift
        else "actions/cache/save@v6"
    )
    if old_c_state:
        dist_components = "24.0.0"
        feature = "22"
        java_version = "22"
        graal_release = "24.0.0"
        launcher = "expected_feature=$(sed -n 's/^java_feature=//p' \"$RUNTIME_META\")\n"
    else:
        dist_components = "25.6.5.1"
        feature = "25"
        java_version = "25.0.5.1"
        graal_release = "25.6.5.1"
        launcher = """expected_version=$(sed -n 's/^java_version=//p' "$RUNTIME_META")
actual_version=25.0.5.1
[ "$actual_version" = "$expected_version" ] || supported=0
"""

    write_ci(
        root / ".github" / "workflows" / "tests.yml",
        scoped_ci_workflow(
            test_ci_image,
            test_command,
            test_cache_action,
            test_workers,
        ),
    )
    write(root / CACHE_ACTION_PATH, cache_action_text())
    # The bounded download retry action and the reusable interoperability
    # workflow are exercised as committed.
    write(root / DOWNLOAD_ACTION_PATH, (REPOSITORY / DOWNLOAD_ACTION_PATH).read_text(encoding="utf-8"))
    write(root / INTEROP_PATH, (REPOSITORY / INTEROP_PATH).read_text(encoding="utf-8"))
    write(root / DIAGNOSTICS_PATH, diagnostics_text(test_ci_image))

    if old_c_state:
        write(
            root / "dist" / "runtime-pom.xml",
            """<project xmlns="http://maven.apache.org/POM/4.0.0"><properties><graalvm.version>%s</graalvm.version></properties></project>
""" % dist_components,
        )
        builder_projection = (
            'DEPENDENCY_PLUGIN = "legacy"\n'
            'runtime_descriptor = "dist/runtime-pom.xml"\n'
        )
    else:
        builder_projection = (
            'source_runtime_dir = root / "target" / "runtime"\n'
            '"runtime_authority=pom.xml"\n'
        )

    write(
        root / "dist" / "build_portable.py",
        'SUPPORTED_JAVA_FEATURE = "%s"\nSUPPORTED_JAVA_VERSION = "%s"\nSUPPORTED_GRAALVM_RELEASE = "%s"\nEXPECTED_TRUFFLE_VERSION = "%s"\n%s'
        % (feature, java_version, graal_release, dist_components, builder_projection),
    )
    write(
        root / "dist" / "smoke" / "smoke_optimizing_runtime.sh",
        "EXPECTED_BYTECODE_RELEASE=%s\nEXPECTED_FEATURE=%s\nEXPECTED_JAVA_VERSION=%s\nEXPECTED_TRUFFLE_VERSION=%s\n"
        % (
            TOOLCHAIN["java"]["bytecode_release"],
            feature,
            java_version,
            dist_components,
        ),
    )
    write(root / "bin" / "protos", launcher)

def run(verifier, root, mode, scope="all"):
    return subprocess.run(
        [sys.executable, str(verifier), "--root", str(root), "--mode", mode, "--scope", scope],
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )


def require(condition, message, result=None):
    if condition:
        return
    if result is not None:
        print(result.stdout)
        print(result.stderr, file=sys.stderr)
    raise SystemExit(message)


OFFICIAL_DOWNLOAD = "actions/download-artifact@v4"
DOWNLOAD_INPUT_DEFAULTS = {"artifact-ids": "", "name": "", "pattern": "", "path": "", "merge-multiple": "false"}


def action_field(step, key):
    match = re.search(r"(?m)^      %s: (.+?)\s*$" % re.escape(key), step)
    return match.group(1) if match else None


def action_mapping(step, key):
    match = re.search(r"(?m)^      %s:\n((?:        \S.*\n?)+)" % re.escape(key), step)
    if not match:
        return {}
    return dict(line.strip().split(": ", 1) for line in match.group(1).splitlines())


def action_script(step):
    match = re.search(r"(?m)^      run: \|\n", step)
    if not match:
        return None
    lines = []
    for line in step[match.end():].splitlines():
        if line.strip() and not line.startswith("        "):
            break
        lines.append(line[8:])
    return "\n".join(lines) + "\n"


def evaluate_condition(expression, outcomes, cancelled):
    """The exact expression subset the retry action is allowed to use."""
    match = re.fullmatch(r"\$\{\{ (.+) \}\}", expression)
    require(match is not None, "unsupported retry condition: " + expression)
    value = True
    for term in match.group(1).split(" && "):
        if term == "!cancelled()":
            value = value and not cancelled
        elif term == "cancelled()":
            value = value and cancelled
        else:
            outcome = re.fullmatch(r"steps\.([\w-]+)\.outcome == '(\w+)'", term)
            require(outcome is not None, "unsupported retry condition term: " + term)
            value = value and outcomes.get(outcome.group(1), "") == outcome.group(2)
    return value


def substitute(value, inputs, outcomes, outputs):
    def resolve(match):
        expression = match.group(1)
        if expression.startswith("inputs."):
            return inputs[expression[len("inputs."):]]
        outcome = re.fullmatch(r"steps\.([\w-]+)\.outcome", expression)
        if outcome:
            return outcomes.get(outcome.group(1), "")
        output = re.fullmatch(r"steps\.([\w-]+)\.outputs\.([\w-]+)", expression)
        require(output is not None, "unsupported retry expression: " + expression)
        return outputs.get(output.group(1), {}).get(output.group(2), "")
    return re.sub(r"\$\{\{ (.+?) \}\}", resolve, value)


def simulate_download_action(steps, work, transport, inputs, cancel_after=None):
    """Run the committed composite action against a mocked artifact transport.

    Official download steps never touch the network: each consumes the next
    scripted (outcome, files) result, writing those files (also for a failed,
    partial attempt) under the path it was given. Wait steps are recorded
    instead of slept. Every other step runs as real bash, exactly as written.
    """
    runner_temp, workspace = work / "runner-temp", work / "workspace"
    runner_temp.mkdir(parents=True, exist_ok=True)
    workspace.mkdir(parents=True, exist_ok=True)
    inputs = dict(DOWNLOAD_INPUT_DEFAULTS, **inputs)
    outcomes, outputs = {}, {}
    trace = {"downloads": [], "sleeps": [], "failed": False, "scripts": []}
    cancelled = False
    for index, step in enumerate(steps):
        identifier = action_field(step, "id") or "step-%d" % index
        condition = action_field(step, "if")
        require(condition is not None, "retry action step without explicit condition")
        if not evaluate_condition(condition, outcomes, cancelled):
            outcomes[identifier] = "skipped"
            continue
        tolerant = action_field(step, "continue-on-error") == "true"
        uses = action_field(step, "uses")
        if uses is not None:
            require(uses == OFFICIAL_DOWNLOAD, "retry action used another action: " + uses)
            selection = {key: substitute(value, inputs, outcomes, outputs)
                         for key, value in action_mapping(step, "with").items()}
            destination = Path(selection.pop("path"))
            require(len(trace["downloads"]) < len(transport), "more download attempts than scripted")
            outcome, files = transport[len(trace["downloads"])]
            trace["downloads"].append((selection, destination))
            for name, content in files.items():
                write(destination / name, content)
            outcomes[identifier] = outcome
            if cancel_after is not None and len(trace["downloads"]) == cancel_after:
                cancelled = True
        else:
            script = action_script(step)
            trace["scripts"].append(script)
            sleep = re.findall(r"(?m)^sleep (\d+)$", script)
            if sleep:
                trace["sleeps"].append(int(sleep[0]))
                outcomes[identifier] = "success"
                continue
            output_file = work / ("output-%d" % index)
            output_file.write_text("", encoding="utf-8")
            env = {"PATH": "/usr/bin:/bin", "RUNNER_TEMP": str(runner_temp),
                   "GITHUB_WORKSPACE": str(workspace), "GITHUB_OUTPUT": str(output_file)}
            env.update({key: substitute(value, inputs, outcomes, outputs)
                        for key, value in action_mapping(step, "env").items()})
            result = subprocess.run(["bash", "--noprofile", "--norc", "-eo", "pipefail", "-c", script],
                                    cwd=str(workspace), env=env, text=True,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            outcomes[identifier] = "success" if result.returncode == 0 else "failure"
            outputs[identifier] = dict(line.split("=", 1) for line in
                                       output_file.read_text(encoding="utf-8").splitlines() if "=" in line)
        if outcomes[identifier] == "failure" and not tolerant:
            trace["failed"] = True
    trace["outputs"] = outputs.get("publish", {})
    trace["staging"] = sorted(path.name for path in runner_temp.glob("protos-download.*"))
    trace["workspace"] = workspace
    return trace


def tree(path):
    return {str(item.relative_to(path)): item.read_text(encoding="utf-8")
            for item in sorted(path.rglob("*")) if item.is_file()} if path.is_dir() else None


def download_retry_runtime_checks(verifier_api):
    steps = verifier_api["composite_steps"]((REPOSITORY / DOWNLOAD_ACTION_PATH).read_text(encoding="utf-8"))
    exact = {"artifact-ids": "16717386892", "path": "target/ci-interop-input/jvm", "merge-multiple": "true"}
    good = {"manifest.json": "{}", "bin/protos": "complete"}
    partial = {"manifest.json": "truncated", "partial.tmp": "left by a failed attempt"}
    failure = ("failure", partial)
    with tempfile.TemporaryDirectory(prefix="protos-download-retry-") as tmp:
        tmp = Path(tmp)

        def scenario(label, transport, inputs=exact, cancel_after=None):
            return simulate_download_action(steps, tmp / label, transport, inputs, cancel_after)

        def selections(trace):
            return [selection for selection, _ in trace["downloads"]]

        cases = (
            ("first-attempt", [("success", good)], 1, []),
            ("second-attempt", [failure, ("success", good)], 2, [5]),
            ("third-attempt", [failure, failure, ("success", good)], 3, [5, 15]),
        )
        for label, transport, attempt, sleeps in cases:
            trace = scenario(label, transport)
            destination = trace["workspace"] / "target/ci-interop-input/jvm"
            require(not trace["failed"], "retry action failed with a successful attempt: " + label)
            require(len(trace["downloads"]) == attempt, "a successful attempt did not stop retries: " + label)
            require(trace["sleeps"] == sleeps, "unexpected retry delays: " + label)
            require(trace["outputs"].get("attempt") == str(attempt), "attempt number not reported: " + label)
            require(trace["outputs"].get("download-path") == str(destination),
                    "download-path output not preserved: " + label)
            # Partial-download isolation: only the complete attempt is visible.
            require(tree(destination) == good, "partial download contaminated the result: " + label)
            require(len({str(path) for _, path in trace["downloads"]}) == attempt,
                    "attempts shared a staging directory: " + label)
            require(all(str(path).startswith(str(tmp / label / "runner-temp")) for _, path in trace["downloads"]),
                    "an attempt downloaded outside private staging: " + label)
            require(trace["staging"] == [], "private staging was left behind: " + label)
            # Identical immutable selection, never a name, pattern, run or producer.
            expected = {"artifact-ids": "16717386892", "name": "", "pattern": "", "merge-multiple": "true"}
            require(selections(trace) == [expected] * attempt, "artifact selection changed across attempts: " + label)

        for label in ("exhausted", "permanently-unavailable"):
            trace = scenario(label, [failure, failure, failure])
            destination = trace["workspace"] / "target/ci-interop-input/jvm"
            require(trace["failed"], "exhausted attempts did not fail the action: " + label)
            require(len(trace["downloads"]) == 3 and trace["sleeps"] == [5, 15], "attempts were not bounded: " + label)
            require(tree(destination) is None, "a failed download became visible: " + label)
            require(trace["staging"] == [], "failed staging was left behind: " + label)

        trace = scenario("cancelled", [failure, ("success", good), ("success", good)], cancel_after=1)
        require(trace["failed"], "cancellation did not fail the action")
        require(len(trace["downloads"]) == 1 and trace["sleeps"] == [], "a download started after cancellation")
        require(tree(trace["workspace"] / "target/ci-interop-input/jvm") is None,
                "a cancelled download became visible")

        # Name and pattern selections keep the official layout; unrelated
        # destination content is never removed.
        layout = {"foreign-evidence-a/result.json": "a", "foreign-evidence-b/result.json": "b"}
        pattern = {"pattern": "foreign-evidence-*-sha-1", "path": "target/ci-foreign-results",
                   "merge-multiple": "false"}
        work = tmp / "pattern"
        write(work / "workspace" / "target/ci-foreign-results/unrelated.txt", "kept")
        trace = scenario("pattern", [failure, ("success", layout)], pattern)
        require(not trace["failed"], "pattern download failed")
        require(tree(trace["workspace"] / "target/ci-foreign-results") == dict(layout, **{"unrelated.txt": "kept"}),
                "pattern layout or unrelated destination content was not preserved")
        require(selections(trace)[0] == selections(trace)[1] == {
            "artifact-ids": "", "name": "", "pattern": "foreign-evidence-*-sha-1", "merge-multiple": "false"},
            "pattern selection changed across attempts")
        trace = scenario("name", [("success", {"plan.json": "{}"})],
                         {"name": "java-plan-sha", "path": "target/java-test-shards"})
        require(tree(trace["workspace"] / "target/java-test-shards") == {"plan.json": "{}"}, "named download layout")
        require(selections(trace)[0]["name"] == "java-plan-sha", "name selection was not forwarded")
        trace = scenario("workspace", [("success", {"a.txt": "a"})], {"name": "x"})
        require(trace["outputs"].get("download-path") == str(trace["workspace"]), "default destination changed")
        trace = scenario("tilde", [("success", good)], {"name": "x", "path": "~/x"})
        require(trace["failed"] and trace["downloads"] == [], "a home-relative destination was accepted")
        # The action retries the transfer only: no build, test or coverage.
        scripts = [action_script(step) for step in steps if action_script(step) is not None]
        require(len(scripts) == 5, "unexpected retry action script inventory")
        for script in scripts:
            require(not re.search(r"\b(?:make|mvn|python3?)\b|bin/protos", script),
                    "retry action executes more than the transfer")


def download_retry_static_checks(verifier_api, tmp, good_ci, workflow, workflow_command):
    action_contract = verifier_api["download_retry_action_contract"]
    interop_contract = verifier_api["interop_download_contract"]
    root = tmp / "download-retry"
    make_fixture(root)
    require(action_contract(root), "committed download retry action was rejected")
    require(interop_contract(root), "committed interoperability download was rejected")
    action = (REPOSITORY / DOWNLOAD_ACTION_PATH).read_text(encoding="utf-8")
    selection = ("        artifact-ids: ${{ inputs.artifact-ids }}\n        name: ${{ inputs.name }}\n"
                 "        pattern: ${{ inputs.pattern }}\n        merge-multiple: ${{ inputs.merge-multiple }}\n")
    third = selection + "        path: ${{ steps.stage.outputs.root }}/attempt-3\n"
    fourth = ("    - name: Download artifact (attempt 4)\n      id: attempt-4\n      if: ${{ !cancelled() }}\n"
              "      continue-on-error: true\n      uses: actions/download-artifact@v4\n      with:\n"
              + selection + "        path: ${{ steps.stage.outputs.root }}/attempt-4\n\n")
    second_if = "      id: attempt-2\n      if: ${{ !cancelled() && steps.attempt-1.outcome == 'failure' }}\n"
    third_if = ("      id: attempt-3\n      if: ${{ !cancelled() && steps.attempt-1.outcome == 'failure'"
                " && steps.attempt-2.outcome == 'failure' }}\n")
    publish_if = "      id: publish\n      if: ${{ !cancelled() && steps.stage.outcome == 'success' }}\n"
    cancel_guard = action[action.index("    - name: Refuse further attempts after cancellation\n"):]
    action_drift = (
        ("fourth attempt", action.replace("    - name: Publish the successful download\n",
                                          fourth + "    - name: Publish the successful download\n", 1)),
        ("retry without preceding failure", action.replace(second_if, "      id: attempt-2\n      if: ${{ !cancelled() }}\n", 1)),
        ("retry after a successful attempt", action.replace(
            third_if, "      id: attempt-3\n      if: ${{ !cancelled() && steps.attempt-1.outcome == 'failure' }}\n", 1)),
        ("cancellation-blind retry", action.replace(
            second_if, second_if.replace("!cancelled()", "always()"), 1)),
        ("missing cancellation guard", action.replace(cancel_guard, "", 1)),
        ("tolerant publication", action.replace("      id: publish\n",
                                                "      id: publish\n      continue-on-error: true\n", 1)),
        ("unconditional publication", action.replace(publish_if, "      id: publish\n      if: ${{ always() }}\n", 1)),
        ("tolerance expression", action.replace("      continue-on-error: true\n",
                                                "      continue-on-error: ${{ always() }}\n", 1)),
        ("missing intermediate tolerance", action.replace("      continue-on-error: true\n", "", 1)),
        ("shared staging", action.replace("/attempt-2\n", "/attempt-1\n", 1)),
        ("name fallback", action.replace(third, third.replace("${{ inputs.name }}", "interop-jvm"), 1)),
        ("pattern fallback", action.replace(third, third.replace("${{ inputs.pattern }}", "interop-*"), 1)),
        ("previous run fallback", action.replace(third, third + "        run-id: 1\n", 1)),
        ("token override", action.replace(third, third + "        github-token: ${{ github.token }}\n", 1)),
        ("third-party retry", action.replace("      uses: actions/download-artifact@v4\n",
                                             "      uses: nick-fields/retry@v3\n", 1)),
        ("unpinned official action", action.replace(
            "      uses: actions/download-artifact@v4\n",
            "      uses: actions/download-artifact@main\n", 1)),
        ("swallowed exhaustion", action.replace("          exit 1\n        fi\n        staged=",
                                                "          exit 0\n        fi\n        staged=", 1)),
        ("whole staging published", action.replace('cp -a -- "$staged/."', 'cp -a -- "$STAGE_ROOT/."', 1)),
        ("destination removal", action.replace('          mkdir -p -- "$DESTINATION"\n',
                                               '          rm -rf -- "$DESTINATION"\n          mkdir -p -- "$DESTINATION"\n', 1)),
        ("shortened backoff", action.replace("        sleep 15\n", "        sleep 1\n", 1)),
        ("repeated build", action.replace("        printf 'artifact downloaded on attempt",
                                          "        make test-java\n        printf 'artifact downloaded on attempt", 1)),
        ("suppressed failure", action.replace("        attempt=0\n", "        set +e\n        attempt=0\n", 1)),
    )
    path = root / DOWNLOAD_ACTION_PATH
    for label, text in action_drift:
        require(text != action, "download retry fixture did not apply: " + label)
        write(path, text)
        require(not action_contract(root), "weakened download retry action accepted: " + label)
    path.unlink()
    require(not action_contract(root), "missing download retry action accepted")
    write(path, action)

    interop = (REPOSITORY / INTEROP_PATH).read_text(encoding="utf-8")
    retry_uses = "        uses: ./.github/actions/download-artifact-retry\n"
    interop_drift = (
        ("direct official download", interop.replace(retry_uses, "        uses: actions/download-artifact@v4\n", 1)),
        ("name substitution", interop.replace("artifact-ids: ${{ inputs.artifact-id }}",
                                              "name: interop-${{ inputs.profile }}", 1)),
        ("conditional download", interop.replace(retry_uses, "        if: always()\n" + retry_uses, 1)),
        ("tolerant download", interop.replace(retry_uses, retry_uses + "        continue-on-error: true\n", 1)),
        ("previous run", interop.replace("          merge-multiple: true\n",
                                         "          merge-multiple: true\n          run-id: 1\n", 1)),
        ("skipped verification", interop.replace("python3 tools/ci_interop/artifacts.py prepare",
                                                 "python3 tools/ci_interop/artifacts.py inspect", 1)),
    )
    for label, text in interop_drift:
        require(text != interop, "interoperability download fixture did not apply: " + label)
        write(root / INTEROP_PATH, text)
        require(not interop_contract(root), "weakened interoperability download accepted: " + label)
    write(root / INTEROP_PATH, interop)

    # Every workflow call site keeps the exact retry action, its selection and
    # its mandatory verification; no call site tolerates a failure.
    workflow_drift = (
        ("direct official download", good_ci.replace(retry_uses.strip(), "uses: " + OFFICIAL_DOWNLOAD, 1)),
        ("impostor retry action", good_ci.replace("download-artifact-retry\n", "download-artifact-retry-any\n", 1)),
        ("tolerant download", good_ci.replace(
            JVM_BUILD_DOWNLOAD, JVM_BUILD_DOWNLOAD.replace("        with:\n", "        continue-on-error: true\n        with:\n"), 1)),
        ("previous run", good_ci.replace("          path: target/ci-java-build-input\n",
                                         "          path: target/ci-java-build-input\n          run-id: 1\n", 1)),
        ("name substitution", good_ci.replace("artifact-ids: ${{ needs.prepare.outputs.interop_artifact_id }}",
                                              "name: interop-jvm", 1)),
        ("skipped restoration", good_ci.replace(JVM_BUILD_RESTORE, "", 1)),
    )
    for label, text in workflow_drift:
        require(text != good_ci, "download call-site fixture did not apply: " + label)
        write_ci(workflow, text)
        require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                "weakened artifact download call site accepted: " + label)
    write_ci(workflow, good_ci)


def main():
    verifier = Path(__file__).resolve().parents[1] / "verify_toolchain.py"
    verifier_api = runpy.run_path(str(verifier))
    maven_version_supported = verifier_api["maven_version_supported"]
    evaluate_maven_runtime = verifier_api["evaluate_maven_runtime"]

    for version in ("3.9.9", "3.9.10", "3.10.0", "3.99.1"):
        require(
            maven_version_supported(version, TOOLCHAIN),
            "supported Maven version was rejected: %s" % version,
        )
    for version in ("3.9.8", "4.0.0", "3.9.9-rc-1", "3.9", "garbage"):
        require(
            not maven_version_supported(version, TOOLCHAIN),
            "unsupported Maven version was accepted: %s" % version,
        )

    good_maven_output = """Apache Maven 3.9.10 (Red Hat 3.9.10-1)
Maven home: /usr/share/maven
Java version: 25.0.5.1, vendor: GraalVM Community, runtime: /opt/graalvm-community-java25i6
"""
    runtime_rows = evaluate_maven_runtime(
        TOOLCHAIN,
        good_maven_output,
        "/opt/graalvm-community-java25i6",
        ["maven-3.9.10-1.el10.noarch", "maven-unbound-3.9.10-1.el10.noarch"],
    )
    require(
        all(expected == actual for _, expected, actual in runtime_rows),
        "aligned Maven runtime evidence unexpectedly drifted",
    )

    below_floor_rows = evaluate_maven_runtime(
        TOOLCHAIN,
        good_maven_output.replace("Apache Maven 3.9.10", "Apache Maven 3.9.8"),
        "/opt/graalvm-community-java25i6",
        [],
    )
    require(
        any(
            name == "runtime.maven.version" and expected != actual
            for name, expected, actual in below_floor_rows
        ),
        "below-floor Maven runtime was accepted",
    )

    wrong_java_rows = evaluate_maven_runtime(
        TOOLCHAIN,
        good_maven_output.replace("vendor: GraalVM Community", "vendor: Oracle"),
        "/opt/graalvm-community-java25i6",
        [],
    )
    require(
        any(
            name == "runtime.maven.java_vendor" and expected != actual
            for name, expected, actual in wrong_java_rows
        ),
        "non-GraalVM Maven Java vendor was accepted",
    )

    wrong_runtime_rows = evaluate_maven_runtime(
        TOOLCHAIN,
        good_maven_output.replace(
            "runtime: /opt/graalvm-community-java25i6",
            "runtime: /usr/lib/jvm/java-25-openjdk",
        ),
        "/opt/graalvm-community-java25i6",
        [],
    )
    require(
        any(
            name == "runtime.maven.java_runtime" and expected != actual
            for name, expected, actual in wrong_runtime_rows
        ),
        "Maven runtime outside JAVA_HOME was accepted",
    )

    redundant_jdk_rows = evaluate_maven_runtime(
        TOOLCHAIN,
        good_maven_output,
        "/opt/graalvm-community-java25i6",
        ["java-25-openjdk-headless-25.0.1.0.8-1.el10.x86_64"],
    )
    require(
        any(
            name == "runtime.redundant_openjdk_rpm" and expected != actual
            for name, expected, actual in redundant_jdk_rows
        ),
        "redundant OpenJDK RPM was accepted",
    )

    with tempfile.TemporaryDirectory(prefix="protos-toolchain-test-") as tmp:
        tmp = Path(tmp)

        root = tmp / "aligned"
        make_fixture(root)
        result = run(verifier, root, "check")
        require(result.returncode == 0, "aligned fixture unexpectedly failed", result)
        require(
            "TOOLCHAIN_DRIFT_COUNT: 0" in result.stdout,
            "aligned fixture did not report zero drift",
            result,
        )

        # PLAT073: a Java 21 project contract is no longer accepted.
        root = tmp / "java21-contract-rejected"
        make_fixture(root)
        old_contract = json.loads(json.dumps(TOOLCHAIN))
        old_contract["java"]["bytecode_release"] = 21
        write(
            root / "toolchain.json",
            json.dumps(old_contract, indent=2) + "\n",
        )
        result = run(verifier, root, "contract")
        require(
            result.returncode == 2,
            "Java 21 toolchain contract was accepted",
            result,
        )
        require(
            "PLAT073 requires Java 25" in result.stderr,
            "PLAT073 rejection reason is missing",
            result,
        )

        # Maven must not silently compile Protos for the older target.
        root = tmp / "java21-pom-rejected"
        make_fixture(root)
        pom_path = root / "pom.xml"
        pom_text = pom_path.read_text(encoding="utf-8")
        current = "<maven.compiler.release>25</maven.compiler.release>"
        require(
            pom_text.count(current) == 1,
            "Java 25 Maven fixture is missing",
        )
        write(
            pom_path,
            pom_text.replace(
                current,
                "<maven.compiler.release>21</maven.compiler.release>",
                1,
            ),
        )
        result = run(verifier, root, "check", "development")
        require(
            result.returncode == 1,
            "Java 21 Maven compiler drift was accepted",
            result,
        )
        require(
            "pom.bytecode" in result.stdout,
            "Maven bytecode drift was not reported",
            result,
        )

        root = tmp / "development-drift"
        make_fixture(root, development_drift=True)
        result = run(verifier, root, "check", "development")
        require(result.returncode == 1, "development drift did not fail closed", result)
        for binding in (
            "devcontainer.maven_provisioning",
            "devcontainer.maven_repository_scope",
            "devcontainer.java_path",
            "ci.tests.container",
        ):
            require(
                binding in result.stdout,
                "development drift did not identify %s" % binding,
                result,
            )

        # PLAT073: the portable smoke must follow the same bytecode floor.
        root = tmp / "java21-smoke-drift"
        make_fixture(root)
        smoke_path = root / "dist" / "smoke" / "smoke_optimizing_runtime.sh"
        smoke_text = smoke_path.read_text(encoding="utf-8")
        expected = "EXPECTED_BYTECODE_RELEASE=25"
        require(
            smoke_text.count(expected) == 1,
            "Java 25 smoke fixture is missing",
        )
        write(
            smoke_path,
            smoke_text.replace(
                expected,
                "EXPECTED_BYTECODE_RELEASE=21",
                1,
            ),
        )
        result = run(verifier, root, "check")
        require(
            result.returncode == 1,
            "Java 21 portable smoke metadata was accepted",
            result,
        )
        require(
            "dist.smoke.java_bytecode" in result.stdout,
            "Portable bytecode drift was not identified",
            result,
        )

        # Check the real preparation recipe against the actual POM,
        # not the deliberately minimal synthetic toolchain fixtures.
        pom = ET.parse(REPOSITORY / "pom.xml").getroot()
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        native_versions = {
            plugin.findtext("m:version", namespaces=ns)
            for plugin in pom.findall(
                "m:profiles/m:profile/m:build/m:plugins/m:plugin", ns)
            if plugin.findtext("m:artifactId", namespaces=ns) == "native-maven-plugin"
            and plugin.find("m:version", ns) is not None
        }
        require(len(native_versions) == 1,
                "Native Build Tools version mismatch between profiles")
        native_version = next(iter(native_versions))
        jupiter_versions = [
            dependency.findtext("m:version", namespaces=ns)
            for dependency in pom.findall("m:dependencies/m:dependency", ns)
            if dependency.findtext("m:artifactId", namespaces=ns) == "junit-jupiter"
        ]
        require(len(jupiter_versions) == 1
                and re.fullmatch(r"5\.\d+\.\d+", jupiter_versions[0] or ""),
                "Review Native JUnit Platform dependency version mapping")
        platform_version = "1." + jupiter_versions[0][2:]

        makefile = (REPOSITORY / "Makefile").read_text(encoding="utf-8")
        recipe = re.search(
            r"(?m)^prepare-native-maven-dependencies:\n((?:\t[^\n]*\n)+)",
            makefile,
        )
        require(recipe is not None, "Missing Native dependency preparation target")
        for token in (
                "-Pnative -DskipNativeBuild=true native:compile-no-fork",
                "org.graalvm.buildtools:graalvm-reachability-metadata:"
                + native_version + ":zip:repository",
                "org.graalvm.buildtools:junit-platform-native:" + native_version,
                "org.junit.platform:junit-platform-console:" + platform_version,
                "org.junit.platform:junit-platform-reporting:" + platform_version):
            require(token in recipe.group(1),
                    "Missing or stale Native dependency preparation: " + token)

        module = runpy.run_path(str(verifier))
        workflow_command = module["workflow_job_test_command"]
        # These contracts inspect the lanes, which live in the called workflow.
        workflow_workers = lambda path, job: module["workflow_job_test_workers"](lanes_of(path), job)
        workflow_image = lambda path, job: module["workflow_job_container_image"](lanes_of(path), job)
        workflow_cache = lambda path, job: module["workflow_job_maven_cache_contract"](lanes_of(path), job)
        workflow = tmp / "distributed-fixture" / "tests.yml"
        good_ci = ci_workflow(CI_IMAGE, "make test-java-parallel")
        expected_workers = module["CI_WORKERS_LEGACY_EXPECTED"]
        scoped_workers = module["CI_WORKERS_EXPECTED"]
        require(expected_workers != scoped_workers,
                "legacy unscoped worker contract could satisfy the scoped contract")
        require(scoped_workers == ("Java 4 shards; Protos core 2 shards, libraries 6 shards, "
                                   "individual library 4 shards; Java=2 Protos=2"),
                "scoped worker description drifted")
        write_ci(workflow, good_ci)
        require(workflow_workers(workflow, "java-parallel") == expected_workers,
                "distributed worker fixture was rejected")
        require(workflow_command(workflow, "aggregate") == "distributed validation gates",
                "distributed fixture was rejected")
        scoped_ci = scoped_ci_workflow()
        write_ci(workflow, scoped_ci)
        require(workflow_command(workflow, "aggregate") == "distributed validation gates",
                "scope-bound distributed fixture was rejected")
        require(workflow_workers(workflow, "java-parallel") == scoped_workers,
                "scope-bound worker fixture was rejected")
        scoped_drift = (
            ("selector output", "protos_matrix: ${{ steps.impact.outputs.matrix }}", "protos_matrix: []"),
            ("event range", "github.event.pull_request.base.sha || github.event.before", "github.event.before"),
            ("suite matrix", "fromJSON(needs.prepare.outputs.protos_matrix)", "fromJSON('[1,2,3]')"),
            ("planning matrix", "fromJSON(needs.prepare.outputs.protos_planning_matrix)", "fromJSON('[]')"),
            ("scope binding", "PROTOS_REPOSITORY_TEST_SCOPE: ${{ matrix.scope }}", "PROTOS_REPOSITORY_TEST_SCOPE: all"),
            ("scope evidence", '--scope "$PROTOS_REPOSITORY_TEST_SCOPE"', '--scope all'),
            ("unique artifacts", "protos-evidence-suite-${{ matrix.scopeIndex }}-${{ matrix.shard }}",
             "protos-evidence-suite-${{ matrix.shard }}"),
            ("required evidence", "--requirements target/validation-requirements/requirements.json", ""),
            ("requirements download", "path: target/validation-requirements", "path: target/wrong-requirements"),
            ("failed selector", '>> "$GITHUB_OUTPUT"', '>> "$GITHUB_OUTPUT" || true'),
            ("selector event argument", '--event "$IMPACT_EVENT" ', ""),
            ("missing selector event binding", "          IMPACT_EVENT: ${{ github.event_name }}\n", ""),
            ("incorrect selector event binding", "IMPACT_EVENT: ${{ github.event_name }}",
             "IMPACT_EVENT: push"),
            ("aggregate event argument", '--event "$VALIDATION_EVENT" ', ""),
            ("missing aggregate event binding", "          VALIDATION_EVENT: ${{ github.event_name }}\n", ""),
            ("incorrect aggregate event binding", "VALIDATION_EVENT: ${{ github.event_name }}",
             "VALIDATION_EVENT: push"),
            ("missing PR aggregate identity",
             "    name: ${{ github.event_name == 'pull_request' && 'protos-pr-validation' || 'aggregate' }}\n", ""),
            ("incorrect PR aggregate identity", "'protos-pr-validation'", "'aggregate-pr'"),
            ("FULL aggregate impersonates the required check", "'protos-pr-validation'",
             "'protos-pr-exhaustive'"),
        )
        for label, before, after in scoped_drift:
            changed = scoped_ci.replace(before, after)
            require(changed != scoped_ci, "scoped fixture did not apply: " + label)
            write_ci(workflow, changed)
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "unsafe scope wiring accepted: " + label)
        # GITHUB029: static scope-specific counts. Every drift must be rejected
        # by the distributed-command contract, the worker contract, or both.
        plan_binding = ("      PROTOS_REPOSITORY_TEST_SCOPE: ${{ matrix.scope }}\n" + MATRIX_COUNT_BINDING
                        + "    container:")
        suite_binding = MATRIX_COUNT_BINDING + "      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n"
        selector_core = '--core-shard-count "$PROTOS_CORE_TEST_SHARD_COUNT"'
        selector_libraries = '--libraries-shard-count "$PROTOS_LIBRARIES_TEST_SHARD_COUNT"'
        selector_library = '--library-shard-count "$PROTOS_LIBRARY_TEST_SHARD_COUNT"'
        aggregate_core = '--protos-core-shard-count "$PROTOS_CORE_TEST_SHARD_COUNT"'
        aggregate_libraries = '--protos-libraries-shard-count "$PROTOS_LIBRARIES_TEST_SHARD_COUNT"'
        aggregate_library = '--protos-library-shard-count "$PROTOS_LIBRARY_TEST_SHARD_COUNT"'
        # (label, before, after, contracts expected to reject: "command", "workers" or both)
        scoped_count_drift = (
            ("missing Core count", '  PROTOS_CORE_TEST_SHARD_COUNT: "2"\n', "", ("workers",)),
            ("incorrect Core count", 'PROTOS_CORE_TEST_SHARD_COUNT: "2"', 'PROTOS_CORE_TEST_SHARD_COUNT: "4"',
             ("workers",)),
            ("missing complete-library count", '  PROTOS_LIBRARIES_TEST_SHARD_COUNT: "6"\n', "", ("workers",)),
            ("incorrect complete-library count", 'PROTOS_LIBRARIES_TEST_SHARD_COUNT: "6"',
             'PROTOS_LIBRARIES_TEST_SHARD_COUNT: "4"', ("workers",)),
            ("missing individual-library count", '  PROTOS_LIBRARY_TEST_SHARD_COUNT: "4"\n', "", ("workers",)),
            ("incorrect individual-library count", 'PROTOS_LIBRARY_TEST_SHARD_COUNT: "4"',
             'PROTOS_LIBRARY_TEST_SHARD_COUNT: "6"', ("workers",)),
            ("duplicate top-level count", SCOPED_TOP_COUNTS,
             SCOPED_TOP_COUNTS + '  PROTOS_CORE_TEST_SHARD_COUNT: "2"\n', ("workers",)),
            ("obsolete uniform top-level count", SCOPED_TOP_COUNTS,
             SCOPED_TOP_COUNTS + '  PROTOS_TEST_SHARD_COUNT: "4"\n', ("workers",)),
            ("missing Core selector argument", selector_core + " ", "", ("command", "workers")),
            ("missing complete-library selector argument", selector_libraries + " ", "", ("command", "workers")),
            ("missing individual-library selector argument", selector_library + " ", "", ("command", "workers")),
            ("incorrectly sourced selector argument", selector_core,
             '--core-shard-count "$PROTOS_LIBRARY_TEST_SHARD_COUNT"', ("command", "workers")),
            ("fixed selector argument", selector_libraries, "--libraries-shard-count 6", ("command", "workers")),
            ("duplicate selector argument", selector_core, selector_core + " " + selector_core,
             ("command", "workers")),
            ("uniform selector argument", selector_core, selector_core + ' --shard-count "$PROTOS_TEST_SHARD_COUNT"',
             ("command", "workers")),
            ("missing planner count binding", plan_binding, plan_binding.replace(MATRIX_COUNT_BINDING, ""),
             ("command", "workers")),
            ("missing suite count binding", suite_binding, suite_binding.replace(MATRIX_COUNT_BINDING, ""),
             ("command", "workers")),
            ("hardcoded planner count", plan_binding,
             plan_binding.replace("${{ matrix.shardCount }}", '"2"'), ("command", "workers")),
            ("hardcoded suite count", suite_binding,
             suite_binding.replace("${{ matrix.shardCount }}", '"6"'), ("command", "workers")),
            ("incorrect matrix property", suite_binding,
             suite_binding.replace("${{ matrix.shardCount }}", "${{ matrix.shard }}"), ("command", "workers")),
            ("duplicate job-local count binding", suite_binding, MATRIX_COUNT_BINDING + suite_binding,
             ("command", "workers")),
            ("extra count override in another job", "          VALIDATION_EVENT: ${{ github.event_name }}\n",
             "          VALIDATION_EVENT: ${{ github.event_name }}\n"
             "          PROTOS_TEST_SHARD_COUNT: ${{ matrix.shardCount }}\n", ("workers",)),
            ("scope count override in another job", "          VALIDATION_EVENT: ${{ github.event_name }}\n",
             "          VALIDATION_EVENT: ${{ github.event_name }}\n"
             '          PROTOS_LIBRARIES_TEST_SHARD_COUNT: "3"\n', ("workers",)),
            ("worker override", suite_binding, suite_binding + '      PROTOS_TEST_JOBS: "4"\n', ("workers",)),
            ("missing aggregate Core argument", aggregate_core + " ", "", ("command",)),
            ("missing aggregate complete-library argument", aggregate_libraries + " ", "", ("command",)),
            ("missing aggregate individual-library argument", aggregate_library, "", ("command",)),
            ("incorrect aggregate count source", aggregate_core,
             '--protos-core-shard-count "$PROTOS_LIBRARIES_TEST_SHARD_COUNT"', ("command",)),
            ("uniform aggregate argument", aggregate_core,
             aggregate_core + ' --protos-shard-count "$PROTOS_TEST_SHARD_COUNT"', ("command",)),
            ("uniform aggregate replacement", SCOPED_AGGREGATE_COUNTS,
             '--protos-shard-count "$PROTOS_TEST_SHARD_COUNT"', ("command",)),
        )
        for label, before, after, contracts in scoped_count_drift:
            changed = scoped_ci.replace(before, after, 1)
            require(changed != scoped_ci, "scoped count fixture did not apply: " + label)
            write_ci(workflow, changed)
            if "command" in contracts:
                require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                        "scoped count drift accepted by the command contract: " + label)
            if "workers" in contracts:
                require(workflow_workers(workflow, "java-parallel") != scoped_workers,
                        "scoped count drift accepted by the worker contract: " + label)
        # The historical unscoped fixture never satisfies the scoped worker row.
        write_ci(workflow, good_ci)
        require(workflow_workers(workflow, "java-parallel") != scoped_workers,
                "legacy unscoped workflow satisfied the scoped worker contract")
        write_ci(workflow, good_ci)
        for lane in ("prepare", "compilerability", "java-parallel", "java-serial",
                     "protos-plan", "protos-suite", "protos-foreign", "native-image", "native-regressions", "interoperability-jvm", "interoperability-native", "aggregate"):
            write_ci(workflow, good_ci.replace("  " + lane + ":\n", "  missing-lane:\n", 1))
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "missing lane accepted: " + lane)
        for before, after in (
                ("artifact-id: ${{ needs.prepare.outputs.interop_artifact_id }}", "artifact-id: stale"),
                ("manifest-sha256: ${{ needs.native-image.outputs.interop_manifest_sha256 }}", "manifest-sha256: stale"),
                ("uses: ./.github/workflows/interop.yml", "uses: ./.github/workflows/other.yml"),
                ("--interop-results target/ci-interop-evidence", ""),
                ("artifact-ids: ${{ needs.interoperability-jvm.outputs.artifact_id }}", "name: latest-interop"),
                ("artifact-ids: ${{ needs.interoperability-native.outputs.artifact_id }}", "name: latest-interop"),
                ("  interoperability-jvm:\n    needs: prepare\n",
                 "  interoperability-jvm:\n    needs: [prepare, protos-foreign]\n"),
                ("  interoperability-native:\n    needs: native-image\n",
                 "  interoperability-native:\n    needs: [native-image, native-regressions]\n"),
                ("      profile: jvm\n", "      profile: native\n"),
                ("      profile: native\n", "      profile: jvm\n"),
                ("path: target/ci-interop-evidence/native", "path: target/ci-interop-evidence/jvm"),
                ("manifest-sha256: ${{ needs.native-image.outputs.interop_manifest_sha256 }}",
                 "manifest-sha256: ${{ needs.protos-foreign.outputs.interop_manifest_sha256 }}"),
                ("PROTOS_CI_BUNDLE: target/ci-interop-input/jvm",
                 "PROTOS_CI_BUNDLE: target/ci-interop-input/native")):
            changed = good_ci.replace(before, after, 1)
            require(changed != good_ci, "interoperability fixture did not apply: " + before)
            write_ci(workflow, changed)
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "interoperability identity drift accepted: " + before)
        for before, after in (("on:\n  pull_request:\n", "on:\n  push:\n    branches:\n      - main\n  pull_request:\n"),
                              ("  pull_request:\n", "  disabled-pr:\n"),
                              ("  workflow_dispatch:\n", "  disabled-dispatch:\n"),
                              ("  schedule:\n    - cron: '0 3 * * 0'\n", ""),
                              ("        default: true\n", "        default: false\n"),
                              ("on:\n", "on:\n  pull_request_target:\n"),
                              ("on:\n", "on:\n  merge_group:\n"),
                              ("  pull_request:\n", "  pull_request:\n    paths:\n      - src/**\n"),
                              ("  pull_request:\n", "  pull_request:\n    types: [opened]\n"),
                              ("- cron: '0 3 * * 0'", "- cron: '0 4 * * 1'"),
                              ("- cron: '0 3 * * 0'", "- cron: '0 3 * * *'"),
                              ("        run: python3 tools/merge_metadata/finalize.py",
                               "        continue-on-error: true\n        run: python3 tools/merge_metadata/finalize.py"),
                              ('--candidate "$GITHUB_SHA" >> "$GITHUB_OUTPUT"\n',
                               '--candidate "$GITHUB_SHA" >> "$GITHUB_OUTPUT" || true\n'),
                              ('--base "$CLASSIFY_BASE"', '--base "$CLASSIFY_HEAD"'),
                              ("CLASSIFY_HEAD: ${{ github.event.pull_request.head.sha }}",
                               "CLASSIFY_HEAD: ${{ github.sha }}"),
                              ("    needs: classify\n    if: needs.classify.outputs.full == 'true'\n",
                               "    needs: classify\n"),
                              ("    needs: classify\n    if: needs.classify.outputs.full == 'true'\n",
                               "    needs: classify\n    if: always()\n"),
                              (PREPARE_MATERIALIZE, ""),
                              (PREPARE_MATERIALIZE, "      - run: make check-static\n" + PREPARE_MATERIALIZE),
                              (LANE_MATERIALIZE, ""),
                              ("  acceptance:\n    name: ${{ needs.classify.outputs.mode == 'finalized' && "
                               "'protos-pr-exhaustive' || 'integration-acceptance' }}\n",
                               "  acceptance:\n    name: protos-pr-exhaustive\n"),
                              ("'protos-pr-exhaustive' || 'integration-acceptance'",
                               "'integration-acceptance' || 'protos-pr-exhaustive'"),
                              ("  acceptance:\n    name: ${{ needs.classify.outputs.mode == 'finalized'",
                               "  acceptance:\n    name: ${{ needs.classify.outputs.mode != 'invalid'"),
                              ("      - name: Require successful classification\n",
                               "      - name: Require successful classification\n        if: false\n"),
                              ('test "$CLASSIFICATION" = success', 'test "$CLASSIFICATION" != failure'),
                              ("        if: needs.classify.outputs.mode == 'finalized'\n        env:\n          GH_TOKEN",
                               "        if: false\n        env:\n          GH_TOKEN"),
                              ('--candidate "$GITHUB_SHA" --output',
                               '--candidate "$GITHUB_SHA" --output target/x.json || true --output'),
                              ("          name: acceptance-${{ github.sha }}-${{ github.run_attempt }}\n",
                               "          name: acceptance-${{ github.sha }}\n"),
                              ("      - name: Upload acceptance record\n",
                               "      - run: make test-java\n      - name: Upload acceptance record\n"),
                              ("      - name: Upload acceptance record\n",
                               "      - uses: ./.github/actions/download-artifact-retry\n      - name: Upload acceptance record\n"),
                              ("    if: always() && needs.prepare.result != 'skipped'\n", "    if: always()\n"),
                              ("      validated-identity: ${{ needs.native-image.outputs.validated_identity }}\n", ""),
                              ("      validated_identity: ${{ needs.prepare.outputs.validated_identity }}\n    "
                               "  interop", "      interop"),
                              (' --event-candidate "$INTEGRATION_CANDIDATE"', ""),
                              (' --classification "$VALIDATED_IDENTITY"', ""),
                              ("          INTEGRATION_CANDIDATE: ${{ github.sha }}\n",
                               "          INTEGRATION_CANDIDATE: ${{ github.event.pull_request.head.sha }}\n"),
                              (' --pr-number "$INTEGRATION_PR"', ""),
                              ("INTEGRATION_BASE: ${{ github.event.pull_request.base.sha }}",
                               "INTEGRATION_BASE: ${{ github.event.pull_request.head.sha }}"),
                              ("INTEGRATION_HEAD: ${{ github.event.pull_request.head.sha }}",
                               "INTEGRATION_HEAD: ${{ github.sha }}"),
                              ("name: aggregate-${{ github.sha }}-${{ github.run_attempt }}\n",
                               "name: aggregate-${{ github.sha }}\n          overwrite: true\n"),
                              ("interoperability-jvm, interoperability-native]", "interoperability-jvm]"),
                              ("native-image, native-regressions, interoperability-jvm, interoperability-native]", "protos-suite, interoperability-jvm, interoperability-native]"),
                              ("protos-plan, protos-suite", "protos-suite"),
                              ("run: make check-static", "continue-on-error: true\n        run: make check-static")):
            write_ci(workflow, good_ci.replace(before, after, 1))
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "unsafe workflow accepted: " + before)
        for duplicate in ("test", "test-java", "test-protos"):
            write_ci(workflow, good_ci.replace("run: make check-static", "run: make check-static\n      - run: make " + duplicate))
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "duplicate aggregate accepted: " + duplicate)
        for before, after in (('JAVA_TEST_SHARD_COUNT: "4"', 'JAVA_TEST_SHARD_COUNT: "3"'),
                              ('JAVA_TEST_JOBS: "2"', 'JAVA_TEST_JOBS: "4"'),
                              ('PROTOS_TEST_JOBS: "2"', 'PROTOS_TEST_JOBS: "4"'),
                              ("fail-fast: false", "fail-fast: true"),
                              ("fromJSON(needs.prepare.outputs.indices)", "fromJSON('[1,2,3,4]')")):
            write_ci(workflow, good_ci.replace(before, after, 1))
            require(workflow_workers(workflow, "java-parallel") != expected_workers,
                    "unbounded worker configuration accepted: " + before)
        protos_matrix_drift = (
            ("Protos shard count", 'PROTOS_TEST_SHARD_COUNT: "4"', 'PROTOS_TEST_SHARD_COUNT: "3"'),
            ("incomplete Protos matrix", "shard: [1, 2, 3, 4]", "shard: [1, 2, 3]"),
            ("out-of-range Protos matrix", "shard: [1, 2, 3, 4]", "shard: [1, 2, 3, 5]"),
            ("repeated Protos matrix index", "shard: [1, 2, 3, 4]", "shard: [1, 2, 3, 4, 4]"),
            ("Protos fail-fast", "      fail-fast: false\n      matrix:\n        shard: [1, 2, 3, 4]",
             "      fail-fast: true\n      matrix:\n        shard: [1, 2, 3, 4]"),
            ("job-local Protos count", "      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n",
             "      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n      PROTOS_TEST_SHARD_COUNT: \"1\"\n"),
            ("fixed Protos index", "PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}", "PROTOS_TEST_SHARD_INDEX: 1"),
            ("unsharded Protos run", PROTOS_RUN, "make test-protos-suite 2>&1 | tee target/ci-logs/protos-suite.log"),
        )
        for label, before, after in protos_matrix_drift:
            text = good_ci.replace(before, after, 1)
            require(text != good_ci, "Protos matrix fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_workers(workflow, "java-parallel") != expected_workers,
                    "weakened Protos matrix accepted: " + label)
        protos_evidence_drift = (
            ("missing Protos plan log directory",
             "mkdir -p target/protos-test-shards target/ci-logs",
             "mkdir -p target/protos-test-shards"),
            ("conditional aggregate", "      - name: Verify dependencies and coverage\n        if: always()\n",
             "      - name: Verify dependencies and coverage\n"),
            ("merged evidence", "          path: target/ci-protos-evidence\n",
             "          path: target/ci-protos-evidence\n          merge-multiple: true\n"),
            ("wrong evidence destination", "path: target/ci-protos-evidence", "path: target/other-evidence"),
            ("missing raw exit upload", "            target/ci-logs/protos-suite.exit\n", ""),
            ("missing plan listing upload", "            target/protos-test-shards/listing.json\n", ""),
            ("missing Protos plan download", "          name: protos-plan-${{ github.sha }}\n          path: target/protos-test-shards",
             "          name: other-${{ github.sha }}\n          path: target/protos-test-shards"),
            ("missing Protos evidence download", "pattern: protos-evidence-*-${{ github.sha }}",
             "pattern: other-*-${{ github.sha }}"),
            ("missing Protos aggregate count", '--protos-shard-count "$PROTOS_TEST_SHARD_COUNT"', ""),
            ("missing complete plan listing",
             "          bin/protos test --list-cases > target/protos-test-shards/listing.json 2> target/ci-logs/protos-plan.log\n",
             "          true\n"),
            ("tolerant Protos plan upload",
             "          name: protos-plan-${{ github.sha }}\n"
             "          overwrite: true\n"
             "          if-no-files-found: error\n",
             "          name: protos-plan-${{ github.sha }}\n"
             "          overwrite: true\n"
             "          if-no-files-found: warn\n"),
            ("tolerant acceptance upload",
             "          name: acceptance-${{ github.sha }}-${{ github.run_attempt }}\n"
             "          if-no-files-found: error\n",
             "          name: acceptance-${{ github.sha }}-${{ github.run_attempt }}\n"
             "          if-no-files-found: warn\n"),
            ("missing shard listing", "--shard-run \"$PROTOS_TEST_SHARD_INDEX\" >", "--shard-run 1 >"),
            ("lost exit status", PROTOS_TRAP + "\n", ""),
            ("conditional Protos run", "      - name: Run partition\n",
             "      - name: Run partition\n        if: success()\n"),
            ("conditional evidence", "      - name: Record evidence\n        if: always()\n",
             "      - name: Record evidence\n        if: success()\n"),
            ("missing exit evidence", "--exit-status-file target/ci-logs/protos-suite.exit", ""),
            ("conditional evidence upload", "      - name: Upload evidence\n        if: always()\n",
             "      - name: Upload evidence\n"),
            ("transferred Protos directories", "      - name: Obtain listings\n",
             "      - uses: ./.github/actions/download-artifact-retry\n      - name: Obtain listings\n"),
            ("dependent Protos shards", PROTOS_MATRIX, "    needs: protos-plan\n" + PROTOS_MATRIX),
        )
        for label, before, after in protos_evidence_drift:
            text = good_ci.replace(before, after, 1)
            require(text != good_ci, "Protos evidence fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "weakened Protos evidence accepted: " + label)
        write_ci(workflow, good_ci.replace(CI_IMAGE, STALE_CI_IMAGE, 1))
        require(workflow_image(workflow, "prepare") != CI_IMAGE, "single-job image drift accepted")
        write_ci(workflow, good_ci.replace("actions/cache/save@v6", "actions/cache/save@v5", 1))
        require("drift" in workflow_cache(workflow, "prepare"), "single-job cache drift accepted")

        # Maven cache lifecycle: one shared restore per job, one explicit
        # non-blocking save in prepare consuming the precomputed key.
        expected_cache = module["MAVEN_CACHE_EXPECTED"]
        write_ci(workflow, good_ci)
        for lane in (
                "prepare", "compilerability", "java-parallel", "java-serial",
                "protos-plan", "protos-suite", "protos-foreign", "native-image",
                "native-regressions"):
            require(workflow_cache(workflow, lane) == expected_cache,
                    "good cache lifecycle rejected: " + lane)
        combined = good_ci.replace(
            "        uses: ./.github/actions/maven-cache-restore\n",
            "        uses: actions/cache@v6\n        with:\n          path: /root/.m2/repository\n"
            "          key: k\n", 1)
        hashed_key = "${{ runner.os }}-maven-${{ hashFiles('**/pom.xml') }}"
        lifecycle_drift = (
            ("combined cache action", "prepare", combined),
            ("hashFiles save key", "prepare", good_ci.replace(SAVE_KEY, hashed_key, 1)),
            ("recomputed save key", "prepare",
             good_ci.replace(SAVE_KEY, "${{ runner.os }}-maven-${{ github.sha }}", 1)),
            ("incorrect save path", "prepare",
             good_ci.replace("          path: /root/.m2/repository\n", "          path: /root/.m2\n", 1)),
            ("incorrect save version", "prepare",
             good_ci.replace("actions/cache/save@v6", "actions/cache/save@v5", 1)),
            ("missing save", "prepare", good_ci.replace(SAVE_STEP, "", 1)),
            ("missing dynamic resolution", "prepare",
             good_ci.replace(RESOLVE_STEP, "", 1)),
            ("missing offline verification", "prepare",
             good_ci.replace(VERIFY_STEP, "", 1)),
            ("offline verification after save", "prepare",
             good_ci.replace(VERIFY_STEP, "", 1).replace(
                 SAVE_STEP, SAVE_STEP + VERIFY_STEP, 1)),
            ("online verification", "prepare",
             good_ci.replace(VERIFY_STEP, VERIFY_STEP.replace(
                 '"-o -Dmaven.repo.local=', '"-Dmaven.repo.local='), 1)),
            ("conditional offline verification", "prepare",
             good_ci.replace(VERIFY_STEP, VERIFY_STEP.replace(
                 "        env:", "        if: false\\n        env:".replace("\\n", "\n")), 1)),
            ("missing prepared flags", "java-parallel",
             good_ci.replace(
                 PREPARED_ENV + "        run: make test-java-parallel\n",
                 "        run: make test-java-parallel\n", 1)),
            ("missing Native dependency resolution", "prepare",
             good_ci.replace(NATIVE_RESOLVE_STEP, "", 1)),
            ("missing Native offline verification", "prepare",
             good_ci.replace(NATIVE_VERIFY_STEP, "", 1)),
            ("Native verification after cache save", "prepare",
             good_ci.replace(NATIVE_VERIFY_STEP, "", 1).replace(
                 SAVE_STEP, SAVE_STEP + NATIVE_VERIFY_STEP, 1)),
            ("Native verification online", "prepare",
             good_ci.replace(NATIVE_VERIFY_STEP, NATIVE_VERIFY_STEP.replace(
                 '"-o -Dmaven.repo.local=', '"-Dmaven.repo.local='), 1)),
            ("Native missing prepared flags", "native-image",
             good_ci.replace(
                 PREPARED_ENV + "        run: make build-native-ci\n",
                 "        run: make build-native-ci\n", 1)),
            ("Native missing prepare dependency", "native-image",
             good_ci.replace("  native-image:\n    needs: prepare\n",
                             "  native-image:\n", 1)),
            ("compilerability missing prepared flags", "compilerability",
             good_ci.replace(
                 PREPARED_ENV + "        run: make check-static\n",
                 "        run: make check-static\n", 1)),
            ("compilerability missing prepare dependency", "compilerability",
             good_ci.replace("  compilerability:\n    needs: prepare\n",
                             "  compilerability:\n", 1)),
            ("unexpected foreign Maven cache", "protos-foreign",
             mutate_job(
                 good_ci, "protos-foreign",
                 "    steps:\n", "    steps:\n" + RESTORE_STEP)),
            ("unexpected foreign Maven flags", "protos-foreign",
             mutate_job(
                 good_ci, "protos-foreign",
                 "        run: make test-protos-foreign-ci\n",
                 PREPARED_ENV + "        run: make test-protos-foreign-ci\n")),
            ("blocking save", "prepare",
             good_ci.replace("        continue-on-error: true\n", "", 1)),
            ("missing shared restore", "native-image",
             mutate_job(good_ci, "native-image", RESTORE_STEP, "")),
            ("save from unexpected job", "compilerability",
             good_ci.replace("        run: make check-static\n",
                             "        run: make check-static\n" + SAVE_STEP, 1)),
            ("restore after validation", "compilerability",
             mutate_job(
                 mutate_job(good_ci, "compilerability", RESTORE_STEP, ""),
                 "compilerability",
                 "        run: make check-static\n",
                 "        run: make check-static\n" + RESTORE_STEP)),
        )
        for label, lane, text in lifecycle_drift:
            require(text != good_ci, "cache drift fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_cache(workflow, lane) != expected_cache,
                    "cache lifecycle drift accepted: " + label)
        for label, text in (
                ("combined cache action", combined),
            ("missing package preparation", good_ci.replace(
                "      - name: Execute target\n"
                + PREPARED_ENV
                + "        run: make prepare-java-ci\n", "", 1)),
                ("hashFiles expression", good_ci.replace(SAVE_KEY, hashed_key, 1)),
                ("tolerant validation step",
                 good_ci.replace("run: make check-static", "continue-on-error: true\n        run: make check-static", 1)),
                ("tolerant aggregation step",
                 good_ci.replace("        run: python3 tools/ci_validation_aggregate.py",
                                 "        continue-on-error: true\n        run: python3 tools/ci_validation_aggregate.py", 1)),
                ("job-level tolerance",
                 good_ci.replace("  native-image:\n", "  native-image:\n    continue-on-error: true\n", 1)),
                ("tolerance with expression",
                 good_ci.replace("        continue-on-error: true\n",
                                 "        continue-on-error: ${{ always() }}\n", 1))):
            require(text != good_ci, "suppression fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "failure suppression accepted: " + label)
        download_retry_static_checks(module, tmp, good_ci, workflow, workflow_command)
        serialized_validation_checks(good_ci, workflow, workflow_command)

        # Native Image ownership: compilerability runs the static/JVM checks and
        # the quick-build TLS test image; native-image runs the single production
        # build with its compilation inventory. Nothing may duplicate either image
        # or reintroduce the standalone reachability analysis.
        def step(target):
            return "      - name: Execute target\n" + PREPARED_ENV + "        run: make %s\n" % target

        def tolerant(block):
            return block.replace("        run:", "        continue-on-error: true\n        run:")

        def conditional(block, condition):
            return block.replace("        env:", "        if: %s\n        env:" % condition)

        static_step, tls_step, native_step = (step("check-static"), step("test-native-tls-quick"),
                                              step("build-native-ci"))
        for fixture in (static_step, tls_step, native_step):
            require(good_ci.count(fixture) == 1, "Native ownership fixture missing: " + fixture)
        raw_analysis = ("      - name: Analyze\n        run: mvn -Pnative,native-analysis "
                        "-DskipTests package\n")
        raw_gate = ("      - name: Analyze\n        run: python3 tools/native_runtime_compilation_gate.py "
                    "check\n")
        native_ownership_drift = (
            ("missing static compilerability checks", good_ci.replace(static_step, "", 1)),
            ("missing Native TLS quick validation", good_ci.replace(tls_step, "", 1)),
            ("missing full-image inventory validation", good_ci.replace(native_step, "", 1)),
            ("old full compilerability target", good_ci.replace(static_step, step("check"), 1)),
            ("old full Native target", good_ci.replace(native_step, step("test-native"), 1)),
            ("duplicate TLS quick image", good_ci.replace(tls_step, tls_step + tls_step, 1)),
            ("duplicate O2 TLS image",
             good_ci.replace(tls_step, tls_step + step("test-native-tls"), 1)),
            ("duplicate full-image build",
             good_ci.replace(native_step, native_step + native_step, 1)),
            ("duplicate production build",
             good_ci.replace(native_step, step("build-native") + native_step, 1)),
            ("TLS image in native-image", good_ci.replace(native_step, native_step + tls_step, 1)),
            ("standalone reachability target",
             good_ci.replace(static_step, static_step + step("check-native-runtime-compilation"), 1)),
            ("standalone reachability in native-image",
             good_ci.replace(native_step, step("check-native-runtime-compilation") + native_step, 1)),
            ("raw standalone reachability Maven",
             good_ci.replace(native_step, native_step + raw_analysis, 1)),
            ("raw standalone reachability detector",
             good_ci.replace(static_step, static_step + raw_gate, 1)),
            ("incorrect compilerability order",
             good_ci.replace(static_step + tls_step, tls_step + static_step, 1)),
            ("TLS quick continue-on-error", good_ci.replace(tls_step, tolerant(tls_step), 1)),
            ("full-image continue-on-error", good_ci.replace(native_step, tolerant(native_step), 1)),
            ("compilerability aggregate dependency",
             good_ci.replace("needs: [prepare, compilerability, ", "needs: [prepare, ", 1)),
            ("native-image aggregate dependency",
             good_ci.replace(", protos-foreign, native-image, native-regressions, interoperability-jvm, interoperability-native]", ", protos-foreign, interoperability-jvm, interoperability-native]", 1)),
        )
        for label, text in native_ownership_drift:
            require(text != good_ci, "Native ownership fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_command(workflow, "aggregate") != "distributed validation gates",
                    "Native ownership drift accepted: " + label)
        native_cache_drift = (
            ("TLS quick missing prepared flags", "compilerability",
             good_ci.replace(tls_step, tls_step.replace(PREPARED_ENV, ""), 1)),
            ("static checks missing prepared flags", "compilerability",
             good_ci.replace(static_step, static_step.replace(PREPARED_ENV, ""), 1)),
            ("full-image missing prepared flags", "native-image",
             good_ci.replace(native_step, native_step.replace(PREPARED_ENV, ""), 1)),
            ("incorrect compilerability order", "compilerability",
             good_ci.replace(static_step + tls_step, tls_step + static_step, 1)),
            ("conditional TLS quick", "compilerability",
             good_ci.replace(tls_step, conditional(tls_step, "success()"), 1)),
            ("conditional static checks", "compilerability",
             good_ci.replace(static_step, conditional(static_step, "false"), 1)),
            ("conditional full-image", "native-image",
             good_ci.replace(native_step, conditional(native_step, "success()"), 1)),
            ("duplicate TLS quick image", "compilerability",
             good_ci.replace(tls_step, tls_step + tls_step, 1)),
            ("duplicate full-image build", "native-image",
             good_ci.replace(native_step, native_step + native_step, 1)),
            ("compilerability missing prepare dependency", "compilerability",
             good_ci.replace("  compilerability:\n    needs: prepare\n", "  compilerability:\n", 1)),
            ("native-image missing prepare dependency", "native-image",
             good_ci.replace("  native-image:\n    needs: prepare\n", "  native-image:\n", 1)),
        )
        for label, lane, text in native_cache_drift:
            require(text != good_ci, "Native prepared-flags fixture did not apply: " + label)
            write_ci(workflow, text)
            require(workflow_cache(workflow, lane) != expected_cache,
                    "Native prepared-flags drift accepted: " + label)
        write_ci(workflow, good_ci)
        for lane in ("compilerability", "native-image"):
            require(workflow_cache(workflow, lane) == expected_cache,
                    "good Native ownership rejected: " + lane)
        require(workflow_command(workflow, "aggregate") == "distributed validation gates",
                "good Native ownership workflow rejected")

        # Compiled artifacts are immutable producer inputs. Each consumer
        # must download and restore the exact build before validation.
        build_drift = []

        for lane in FIXTURE_JVM_CONSUMERS:
            for label, before, after in (
                    ("missing restoration", JVM_BUILD_RESTORE, ""),
                    ("missing download", JVM_BUILD_DOWNLOAD, ""),
                    ("wrong artifact identity",
                     "${{ needs.prepare.outputs.java_build_artifact_id }}",
                     "123"),
                    ("wrong manifest identity",
                     "${{ needs.prepare.outputs.java_build_manifest_sha256 }}",
                     "stale"),
                    ("wrong producer attempt",
                     "${{ needs.prepare.outputs.java_build_producer_attempt }}",
                     "1"),
                    ("local fallback",
                     'PROTOS_CI_JAVA_BUILD: "1"',
                     'PROTOS_CI_JAVA_BUILD: "0"'),
                    ("wrong restore path",
                     "      PROTOS_CI_JAVA_BUILD_BUNDLE: target/ci-java-build-input",
                     "      PROTOS_CI_JAVA_BUILD_BUNDLE: target/other"),
                    ("conditional restoration",
                     JVM_BUILD_RESTORE,
                     JVM_BUILD_RESTORE.replace(
                         "        run:", "        if: false\n        run:")),
                    ("duplicate compilation",
                     JVM_BUILD_RESTORE,
                     JVM_BUILD_RESTORE + "      - run: make prepare-java-ci\n"),
                    ("restore before download",
                     JVM_BUILD_DOWNLOAD + JVM_BUILD_RESTORE,
                     JVM_BUILD_RESTORE + JVM_BUILD_DOWNLOAD)):
                build_drift.append((
                    lane + ": " + label,
                    mutate_job(good_ci, lane, before, after),
                ))

        build_drift += [
            (
                "missing compiled JVM package",
                mutate_job(
                    good_ci, "prepare",
                    fixture_jvm_package(), ""),
            ),
            (
                "wrong compiled JVM upload identity",
                mutate_job(
                    good_ci, "prepare",
                    "java_build_artifact_id: ${{ steps.java-build-upload.outputs.artifact-id }}",
                    "java_build_artifact_id: 123"),
            ),
            (
                "missing foreign matrix export",
                mutate_job(
                    good_ci, "prepare",
                    FOREIGN_MATRIX_EXPORT, ""),
            ),
            (
                "foreign matrix hardcoded",
                mutate_job(
                    good_ci, "protos-foreign",
                    "${{ fromJSON(needs.prepare.outputs.foreign_partitions) }}",
                    "[ffi]"),
            ),
            (
                "foreign fail-fast",
                mutate_job(
                    good_ci, "protos-foreign",
                    "fail-fast: false", "fail-fast: true"),
            ),
            (
                "foreign partition excluded",
                mutate_job(
                    good_ci, "protos-foreign",
                    "    env:\n",
                    "        exclude: [{partition: ffi}]\n    env:\n"),
            ),
            (
                "foreign producer dependency lost",
                mutate_job(
                    good_ci, "protos-foreign",
                    "    needs: prepare\n",
                    "    needs: native-image\n"),
            ),
            (
                "foreign partition binding lost",
                mutate_job(
                    good_ci, "protos-foreign",
                    "PROTOS_CI_FOREIGN_PARTITION: ${{ matrix.partition }}",
                    "PROTOS_CI_FOREIGN_PARTITION: ffi"),
            ),
            (
                "foreign local execution reintroduced",
                mutate_job(
                    good_ci, "protos-foreign",
                    "make test-protos-foreign-ci",
                    "make test-protos-foreign"),
            ),
            (
                "foreign evidence lost",
                mutate_job(
                    good_ci, "protos-foreign",
                    FOREIGN_EVIDENCE_UPLOAD, ""),
            ),
            (
                "foreign evidence cannot be retried",
                mutate_job(
                    good_ci, "protos-foreign",
                    "overwrite: true", "overwrite: false"),
            ),
            (
                "foreign evidence loses partition identity",
                mutate_job(
                    good_ci, "protos-foreign",
                    "foreign-evidence-${{ matrix.partition }}-",
                    "foreign-evidence-"),
            ),
            (
                "foreign evidence download lost",
                good_ci.replace(FOREIGN_EVIDENCE_DOWNLOAD, "", 1),
            ),
            (
                "foreign evidence files merged",
                mutate_job(
                    good_ci, "aggregate",
                    FOREIGN_EVIDENCE_DOWNLOAD,
                    FOREIGN_EVIDENCE_DOWNLOAD.replace(
                        "merge-multiple: false", "merge-multiple: true")),
            ),
            (
                "foreign aggregate input omitted",
                good_ci.replace(
                    "--foreign-results target/ci-foreign-results", "", 1),
            ),
            (
                "Native regressions omit JVM producer",
                mutate_job(
                    good_ci, "native-regressions",
                    "    needs: [prepare, native-image]\n",
                    "    needs: native-image\n"),
            ),
            (
                "Native regressions omit Native producer",
                mutate_job(
                    good_ci, "native-regressions",
                    "    needs: [prepare, native-image]\n",
                    "    needs: prepare\n"),
            ),
            (
                "Native regressions omit exact JVM download",
                mutate_job(
                    good_ci, "native-regressions",
                    fixture_download(
                        "prepare", "interop_artifact_id",
                        "target/ci-interop-input/jvm"),
                    ""),
            ),
            (
                "Native regressions use unbound JVM artifact",
                mutate_job(
                    good_ci, "native-regressions",
                    "${{ needs.prepare.outputs.interop_artifact_id }}",
                    "123"),
            ),
            (
                "Native regressions use wrong JVM manifest",
                mutate_job(
                    good_ci, "native-regressions",
                    "${{ needs.prepare.outputs.interop_manifest_sha256 }}",
                    "${{ needs.native-image.outputs.interop_manifest_sha256 }}"),
            ),
            (
                "Native regressions use wrong JVM attempt",
                mutate_job(
                    good_ci, "native-regressions",
                    "${{ needs.prepare.outputs.interop_producer_attempt }}",
                    "${{ needs.native-image.outputs.interop_producer_attempt }}"),
            ),
            (
                "Native regressions overlap bundle destinations",
                mutate_job(
                    good_ci, "native-regressions",
                    "path: target/ci-interop-input/jvm",
                    "path: target/ci-interop-input/native"),
            ),
            (
                "Native regressions missing exact artifact",
                mutate_job(
                    good_ci, "native-regressions",
                    "${{ needs.native-image.outputs.interop_artifact_id }}",
                    "123"),
            ),
            (
                "Native regressions duplicate Native build",
                mutate_job(
                    good_ci, "native-regressions",
                    "make test-native-regressions",
                    "make build-native-ci"),
            ),
            (
                "Native regressions omitted from acceptance",
                good_ci.replace(
                    "native-image, native-regressions, interoperability-jvm",
                    "native-image, interoperability-jvm", 1),
            ),
        ]

        for label, changed in build_drift:
            require(changed != good_ci,
                    "compiled topology fixture did not apply: " + label)
            write_ci(workflow, changed)
            require(
                workflow_command(workflow, "aggregate")
                != "distributed validation gates",
                "compiled topology drift accepted: " + label,
            )

        for lane in (
                "protos-plan", "protos-suite",
                "protos-foreign", "native-regressions"):
            changed = mutate_job(
                good_ci, lane,
                "    steps:\n", "    steps:\n" + RESTORE_STEP)
            write_ci(workflow, changed)
            require(
                workflow_cache(workflow, lane) != expected_cache,
                "unnecessary Maven restore accepted: " + lane,
            )

        write_ci(workflow, good_ci)
        require(
            workflow_command(workflow, "aggregate")
            == "distributed validation gates",
            "compiled topology positive fixture rejected",
        )

        retry_drift = (
            (
                "aggregate evidence overwritten by another attempt",
                mutate_job(
                    good_ci, "aggregate",
                    "          name: aggregate-${{ github.sha }}-${{ github.run_attempt }}\n",
                    "          name: aggregate-${{ github.sha }}-${{ github.run_attempt }}\n"
                    "          overwrite: true\n"),
            ),
            (
                "stable Protos plan cannot be retried",
                mutate_job(
                    good_ci, "protos-plan",
                    "          overwrite: true\n", ""),
            ),
            (
                "stable Protos evidence cannot be retried",
                mutate_job(
                    good_ci, "protos-suite",
                    "          overwrite: true\n", ""),
            ),
            (
                "missing Protos evidence tolerated",
                mutate_job(
                    good_ci, "protos-suite",
                    "          if-no-files-found: error\n",
                    "          if-no-files-found: warn\n"),
            ),
            (
                "immutable JVM producer overwritten",
                mutate_job(
                    good_ci, "prepare",
                    fixture_jvm_package(),
                    fixture_jvm_package().replace(
                        "          compression-level: 0\n",
                        "          compression-level: 0\n"
                        "          overwrite: true\n")),
            ),
            (
                "failed foreign inventory suppressed",
                mutate_job(
                    good_ci, "prepare",
                    FOREIGN_MATRIX_EXPORT,
                    FOREIGN_MATRIX_EXPORT.replace(
                        '>> "$GITHUB_OUTPUT"',
                        '>> "$GITHUB_OUTPUT" || true')),
            ),
            (
                "failed JVM packaging suppressed",
                mutate_job(
                    good_ci, "prepare",
                    fixture_jvm_package(),
                    fixture_jvm_package().replace(
                        '>> "$GITHUB_OUTPUT"',
                        '>> "$GITHUB_OUTPUT" || true')),
            ),
        )

        for label, changed in retry_drift:
            require(changed != good_ci,
                    "retry fixture did not apply: " + label)

            write_ci(workflow, changed)

            require(
                workflow_command(workflow, "aggregate")
                != "distributed validation gates",
                "retry contract drift accepted: " + label,
            )

        write_ci(workflow, good_ci)

        action_contract = module["maven_cache_action_contract"]
        action_root = tmp / "cache-action"
        good_action = cache_action_text()
        write(action_root / CACHE_ACTION_PATH, good_action)
        require(action_contract(action_root), "shared restore action rejected")
        for label, before, after in (
                ("incorrect action path", "path: /root/.m2/repository", "path: /root/.m2"),
                ("incorrect restore version", "actions/cache/restore@v6", "actions/cache/restore@v5"),
                ("combined action", "actions/cache/restore@v6", "actions/cache@v6"),
                ("hashFiles key", "key: ${{ steps.key.outputs.key }}",
                 "key: ${{ runner.os }}-maven-${{ hashFiles('**/pom.xml') }}"),
                ("lost restore prefix", "          ${{ runner.os }}-maven-\n", "          maven-\n"),
                ("old cache schema", 'key = "%s-maven-v4-%s"',
                 'key = "%s-maven-v3-%s"'),
                ("missing v4 prefix", "          ${{ runner.os }}-maven-v4-\n", ""),
                ("missing prepared flags output", "  prepared-maven-flags:\n", "  unused-flags:\n"),
                ("missing offline flag", 'flags="$flags -o"', 'flags="$flags"'),
                ("missing cache-hit output", "  cache-hit:\n", "  hit:\n")):
            require(good_action.count(before) == 1, "action fixture anchor missing: " + label)
            write(action_root / CACHE_ACTION_PATH, good_action.replace(before, after, 1))
            require(not action_contract(action_root), "shared action drift accepted: " + label)
        (action_root / CACHE_ACTION_PATH).unlink()
        require(not action_contract(action_root), "missing shared restore action accepted")

        diagnostics_contract = module["diagnostics_workflow_contract"]
        expected_diagnostics = module["DIAGNOSTIC_EXPECTED"]
        push_branches = module["workflow_push_branches"]
        permissions = module["workflow_permissions"]
        selection = module["diagnostic_selection"]

        # Line-bounded extraction never consumes later workflow sections.
        bounded = ("on:\n  push:\n    branches:\n      - a\n  workflow_dispatch:\n    inputs:\n"
                   "      x:\n        options:\n          - y\n"
                   "permissions:\n  contents: read\n  packages: read\n\n"
                   "concurrency:\n  group: g\nenv:\n  A: \"1\"\njobs:\n  j:\n    runs-on: x\n")
        require(push_branches(bounded) == ["a"], "branch extraction consumed later sections")
        require(permissions(bounded) == {"contents": "read", "packages": "read"},
                "permissions extraction consumed later sections")
        require(permissions("permissions:\n  contents: read\n    nested: x\n") is None,
                "malformed permissions block accepted")

        diag_root = tmp / "diagnostics"
        good_diag = diagnostics_text(CI_IMAGE)
        require(push_branches(good_diag) == ["ci-validation", "ci-validation-http", "ci-validation-java-2"],
                "diagnostic branches not extracted exactly")
        require(permissions(good_diag) == {"contents": "read", "packages": "read"},
                "diagnostic permissions not extracted exactly")
        require(selection(good_diag, "push", "ci-validation-http")
                == {"LANE": "http-root-failure", "SHARD": "1", "REPETITIONS": "20"},
                "HTTP bootstrap branch does not select 20 repetitions")
        require(selection(good_diag, "push", "ci-validation-java-2")
                == {"LANE": "java-shard", "SHARD": "2", "REPETITIONS": "1"},
                "Java bootstrap branch does not select shard 2")
        require(selection(good_diag, "push", "ci-validation")["LANE"] == "cache",
                "cache bootstrap branch does not select the cache lane")
        require(selection(good_diag, "push", "main")["LANE"] == "invalid",
                "an undeclared branch selects a runnable lane")

        def diagnostic_drift(text, image=CI_IMAGE):
            write(diag_root / DIAGNOSTICS_PATH, text)
            result = diagnostics_contract(diag_root, image)
            if result == expected_diagnostics:
                return set()
            match = re.match(r"^<drift:ci\.diagnostics:(.+)>$", result)
            return set(match.group(1).split(",")) if match else {result}

        def remove_step(text, name):
            begin = text.index("      - name: %s\n" % name)
            finish = text.index("      - name: ", begin + 1)
            return text[:begin] + text[finish:]

        def insert_after(text, anchor, addition):
            require(text.count(anchor) == 1, "diagnostic fixture anchor not unique: " + anchor)
            return text.replace(anchor, anchor + addition, 1)

        require(diagnostic_drift(good_diag) == set(), "diagnostic workflow rejected")
        require(diagnostic_drift(good_diag, STALE_CI_IMAGE) == {"image"},
                "stale expected image not isolated to the image contract")

        suppress = "        continue-on-error: true\n"
        cases = (
            ("stale workflow image", good_diag.replace(CI_IMAGE, STALE_CI_IMAGE), {"image"}),
            ("automatic main execution",
             good_diag.replace("      - ci-validation\n", "      - main\n", 1), {"branches"}),
            ("additional main branch",
             insert_after(good_diag, "      - ci-validation-java-2\n", "      - main\n"), {"branches"}),
            ("wildcard branch",
             insert_after(good_diag, "      - ci-validation-java-2\n", "      - ci-validation-*\n"), {"branches"}),
            ("pull request trigger",
             good_diag.replace("  workflow_dispatch:\n", "  pull_request:\n  workflow_dispatch:\n", 1), {"triggers"}),
            ("pull request target trigger",
             good_diag.replace("  workflow_dispatch:\n", "  pull_request_target:\n  workflow_dispatch:\n", 1),
             {"triggers"}),
            ("changed HTTP lane mapping",
             good_diag.replace("'ci-validation-http' && 'http-root-failure'", "'ci-validation-http' && 'cache'", 1),
             {"push_lanes"}),
            ("changed HTTP repetitions",
             good_diag.replace("'ci-validation-http' && '20'", "'ci-validation-http' && '5'", 1), {"push_lanes"}),
            ("changed Java shard",
             good_diag.replace("'ci-validation-java-2' && '2'", "'ci-validation-java-2' && '3'", 1), {"push_lanes"}),
            ("runnable fallback lane",
             good_diag.replace("|| 'invalid' }}", "|| 'cache' }}", 1), {"push_lanes"}),
            ("unknown input",
             good_diag.replace("      shard:\n", "      command:\n        description: Shell\n"
                               "        type: string\n      shard:\n", 1), {"inputs.declaration"}),
            ("unrestricted lane input",
             good_diag.replace("        type: choice\n        default: cache\n",
                               "        type: string\n        default: cache\n", 1), {"inputs.declaration"}),
            ("unbounded repetitions",
             good_diag.replace('          - "20"\n', '          - "20"\n          - "1000"\n', 1), {"inputs.choices"}),
            ("missing lane choice",
             good_diag.replace("          - http-root-failure\n", "", 1), {"inputs.choices"}),
            ("missing shard validation",
             good_diag.replace("            1|2|3|4) ;;\n", "            *) ;;\n", 1), {"input_validation"}),
            ("permissive lane validation",
             good_diag.replace("|http-root-failure) ;;", "|http-root-failure|*) ;;", 1), {"input_validation"}),
            ("write permission",
             good_diag.replace("  contents: read\n", "  contents: write\n", 1), {"permissions", "isolation"}),
            ("different runner",
             good_diag.replace("    runs-on: ubuntu-latest\n", "    runs-on: self-hosted\n", 1), {"runner"}),
            ("worker drift",
             good_diag.replace('  JAVA_TEST_JOBS: "2"\n', '  JAVA_TEST_JOBS: "4"\n', 1), {"workers"}),
            ("no obsolete cancellation",
             good_diag.replace("  cancel-in-progress: true\n", "  cancel-in-progress: false\n", 1), {"concurrency"}),
            ("hashFiles expression",
             good_diag.replace("key: diagnostic-${{ steps.maven-cache.outputs.cache-key }}",
                               "key: ${{ hashFiles('**/pom.xml') }}", 1), {"cache_lifecycle"}),
            ("diagnostic cache aliases primary cache",
             good_diag.replace("key: diagnostic-${{ steps.maven-cache.outputs.cache-key }}",
                               "key: ${{ steps.maven-cache.outputs.cache-key }}", 1),
             {"cache_lifecycle"}),
            ("bypassed shared restore",
             good_diag.replace("uses: ./.github/actions/maven-cache-restore", "uses: actions/cache/restore@v6", 1),
             {"cache_lifecycle"}),
            ("missing diagnostic save", remove_step(good_diag, "Save cache round-trip marker"), {"cache_roundtrip"}),
            ("missing exact restore", remove_step(good_diag, "Restore cache round-trip marker"), {"cache_roundtrip"}),
            ("fallback restore keys",
             insert_after(good_diag, "          fail-on-cache-miss: true\n",
                          "          restore-keys: protos-ci-diagnostic-roundtrip-\n"), {"cache_roundtrip"}),
            ("missing marker removal", remove_step(good_diag, "Remove local cache round-trip marker"),
             {"cache_roundtrip"}),
            ("missing marker verification", remove_step(good_diag, "Verify cache round-trip marker"),
             {"cache_roundtrip"}),
            ("suppressed marker verification",
             insert_after(good_diag, "      - name: Verify cache round-trip marker\n", suppress),
             {"failure_suppression"}),
            ("suppressed HTTP diagnostic",
             insert_after(good_diag, "      - name: Repeat HTTP root-actor failure test\n", suppress),
             {"failure_suppression"}),
            ("suppressed Java shard",
             insert_after(good_diag, "      - name: Run selected Java parallel partition\n", suppress),
             {"failure_suppression"}),
            ("ignored Java shard status",
             good_diag.replace("tee target/ci-logs/java-parallel.log\n",
                               "tee target/ci-logs/java-parallel.log || true\n", 1), {"failure_suppression"}),
            ("HTTP automatic retries",
             good_diag.replace("-Dsurefire.rerunFailingTestsCount=0", "-Dsurefire.rerunFailingTestsCount=2", 1),
             {"http_execution"}),
            ("HTTP accepts no executed test",
             good_diag.replace("status=97", "status=0", 1), {"http_execution"}),
            ("aggregation replacement",
             good_diag.replace("      - name: Record lane wall time\n",
                               "      - name: Aggregate\n        run: python3 tools/ci_validation_aggregate.py\n"
                               "      - name: Record lane wall time\n", 1), {"isolation"}),
            ("foreign artifact name",
             good_diag.replace("name: ci-diagnostics-${{ env.LANE }}", "name: diag-${{ env.LANE }}", 1),
             {"artifacts"}),
            ("mandatory artifact name",
             good_diag.replace("name: ci-diagnostics-${{ env.LANE }}", "name: java-evidence-${{ env.LANE }}", 1),
             {"artifacts", "isolation"}),
        )
        for label, text, expected in cases:
            require(text != good_diag, "diagnostic fixture did not apply: " + label)
            actual = diagnostic_drift(text)
            require(actual == expected,
                    "diagnostic drift %s reported %s, expected %s" % (label, sorted(actual), sorted(expected)))
        (diag_root / DIAGNOSTICS_PATH).unlink()
        require(diagnostics_contract(diag_root, CI_IMAGE) != expected_diagnostics,
                "missing diagnostic workflow accepted")

        # The toolchain audit reports the specific failing diagnostic contract.
        root = tmp / "diagnostic-branch-drift"
        make_fixture(root)
        result = run(verifier, root, "check", "development")
        require(result.returncode == 0, "aligned diagnostic fixture failed", result)
        write(root / DIAGNOSTICS_PATH,
              diagnostics_text(CI_IMAGE).replace("      - ci-validation\n", "      - main\n", 1))
        result = run(verifier, root, "check", "development")
        require(result.returncode == 1, "diagnostic branch drift did not fail closed", result)
        require("<drift:ci.diagnostics:branches>" in result.stdout,
                "diagnostic drift did not name the failing contract", result)

        root = tmp / "ci-command-drift"
        make_fixture(root, ci_command_drift=True)
        result = run(verifier, root, "check", "development")
        require(
            result.returncode == 1,
            "CI command drift did not fail closed",
            result,
        )
        require(
            "ci.tests.command" in result.stdout,
            "CI command drift did not identify ci.tests.command",
            result,
        )

        root = tmp / "ci-workers-drift"
        make_fixture(root, ci_workers_drift=True)
        result = run(verifier, root, "check", "development")
        require(
            result.returncode == 1,
            "CI worker drift did not fail closed",
            result,
        )
        require(
            "ci.tests.workers" in result.stdout,
            "CI worker drift did not identify ci.tests.workers",
            result,
        )

        root = tmp / "ci-cache-drift"
        make_fixture(root, ci_cache_drift=True)
        result = run(verifier, root, "check", "development")
        require(
            result.returncode == 1,
            "CI Maven cache drift did not fail closed",
            result,
        )
        require(
            "ci.tests.maven_cache" in result.stdout,
            "CI Maven cache drift did not identify ci.tests.maven_cache",
            result,
        )

        # A single source of container authority: changing the development
        # Dockerfile image must fail the development-scope binding check.
        root = tmp / "unified-container-drift"
        make_fixture(root)
        docker_path = root / ".devcontainer" / "Dockerfile"
        old_docker = docker_path.read_text(encoding="utf-8")
        selected = TOOLCHAIN["graalvm"]["container_image"]
        unexpected = selected.replace(
            "ghcr.io/graalvm/native-image-community:",
            "ghcr.io/graalvm/graalvm-community:",
            1,
        )
        require(unexpected != selected, "Fixture is not Native Image based")
        require(old_docker.count("FROM " + selected) == 1,
                "Cannot replace the unified Dockerfile test image")
        write(docker_path, old_docker.replace("FROM " + selected,
                                              "FROM " + unexpected, 1))
        result = run(verifier, root, "check", "development")
        require(result.returncode == 1,
                "An inconsistent devcontainer image was accepted", result)
        require("devcontainer.image" in result.stdout,
                "The devcontainer image mismatch was not reported", result)

        root = tmp / "pre-c"
        make_fixture(root, old_c_state=True)
        result = run(verifier, root, "check", "development")
        require(
            result.returncode == 0,
            "pre-C state should remain development-aligned",
            result,
        )
        result = run(verifier, root, "check")
        require(
            result.returncode == 1,
            "pre-C all-surface drift did not fail closed",
            result,
        )
        for binding in (
            "pom.graal_components",
            "pom.shade_multi_release",
            "pom.shade_services",
            "pom.shade_signature_filter",
            "pom.runtime_plane.graph_roots",
            "pom.runtime_plane.shade_externalization",
            "dist.runtime_pom_absent",
            "dist.builder.canonical_runtime_projection",
            "dist.builder.java_version",
            "dist.smoke.graal_components",
            "dist.launcher.java_version_gate",
        ):
            require(
                binding in result.stdout,
                "pre-C drift did not identify %s" % binding,
                result,
            )

        old_exact_schema = json.loads(json.dumps(TOOLCHAIN))
        old_exact_schema["schema"] = "protos-toolchain-v1"
        old_exact_schema["maven"] = {"version": "3.9.9"}
        write(root / "toolchain.json", json.dumps(old_exact_schema, indent=2) + "\n")
        result = run(verifier, root, "contract")
        require(
            result.returncode == 2,
            "legacy exact-Maven schema did not fail closed",
            result,
        )

        malformed_maven = json.loads(json.dumps(TOOLCHAIN))
        malformed_maven["maven"]["minimum_version"] = "3.9"
        write(root / "toolchain.json", json.dumps(malformed_maven, indent=2) + "\n")
        result = run(verifier, root, "contract")
        require(
            result.returncode == 2,
            "malformed Maven minimum did not fail closed",
            result,
        )

        malformed = json.loads(json.dumps(TOOLCHAIN))
        malformed["graal_components"]["version"] = "25.3.4"
        write(root / "toolchain.json", json.dumps(malformed, indent=2) + "\n")
        result = run(verifier, root, "contract")
        require(
            result.returncode == 2,
            "malformed contract did not fail closed",
            result,
        )

        write(root / "toolchain.json", json.dumps(TOOLCHAIN, indent=2) + "\n")
        malformed_ci_lock = {
            "schema": "protos-ci-image-lock-v1",
            "image": "ghcr.io/protoslang/protos-ci:ci",
        }
        write(
            root / ".github" / "ci-image-lock.json",
            json.dumps(malformed_ci_lock, indent=2) + "\n",
        )
        result = run(verifier, root, "contract")
        require(
            result.returncode == 2,
            "floating CI image lock did not fail closed",
            result,
        )

    download_retry_runtime_checks(runpy.run_path(str(verifier)))
    print("TOOLCHAIN_VERIFIER_TESTS: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
