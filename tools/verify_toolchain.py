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

import argparse
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Tuple


class ToolchainError(Exception):
    pass


DEVELOPMENT_BINDINGS = {
    "pom.bytecode",
    "devcontainer.image",
    "devcontainer.maven_provisioning",
    "devcontainer.maven_repository_scope",
    "devcontainer.java_path",
    "ci.tests.container",
    "ci.tests.command",
    "ci.tests.workers",
    "ci.tests.maven_cache",
    "ci.diagnostics.contract",
}

MAVEN_PROVISIONING_MODEL = "ol10-rpm:maven+maven-unbound"
MAVEN_REPOSITORY_SCOPE = "ol10_codeready_builder:maven-only"


def read_text(path):
    # type: (Path) -> str
    if not path.is_file():
        raise ToolchainError("required file is missing: %s" % path)
    return path.read_text(encoding="utf-8")


def stable_maven_version_tuple(value, label="Maven version"):
    # type: (str, str) -> Tuple[int, int, int]
    match = re.fullmatch(r"([0-9]+)\.([0-9]+)\.([0-9]+)", str(value))
    if not match:
        raise ToolchainError("%s must be a stable x.y.z coordinate" % label)
    return tuple(int(part) for part in match.groups())


def maven_version_supported(version, contract):
    # type: (str, Dict[str, object]) -> bool
    try:
        actual = stable_maven_version_tuple(version)
        maven = contract["maven"]
        minimum = stable_maven_version_tuple(
            str(maven["minimum_version"]),
            "Maven minimum_version",
        )
        supported_major = int(maven["supported_major"])
    except (KeyError, TypeError, ValueError, ToolchainError):
        return False
    return actual[0] == supported_major and actual >= minimum


def parse_maven_runtime(output):
    # type: (str) -> Tuple[str, str, str, str]
    header = re.search(
        r"^Apache Maven[ \t]+([^ \t\r\n]+)(?:[ \t].*)?$",
        output,
        flags=re.MULTILINE,
    )
    java = re.search(
        r"^Java version:[ \t]*([^,\r\n]+),"
        r"[ \t]*vendor:[ \t]*([^,\r\n]+),"
        r"[ \t]*runtime:[ \t]*(.+?)[ \t]*$",
        output,
        flags=re.MULTILINE,
    )
    if not header:
        raise ToolchainError("mvn -version did not report an Apache Maven version")
    if not java:
        raise ToolchainError("mvn -version did not report Java version/vendor/runtime")
    return (
        header.group(1).strip(),
        java.group(1).strip(),
        java.group(2).strip(),
        java.group(3).strip(),
    )


def evaluate_maven_runtime(contract, mvn_output, java_home, rpm_packages):
    # type: (Dict[str, object], str, str, List[str]) -> List[Tuple[str, str, str]]
    if not java_home:
        raise ToolchainError("JAVA_HOME is required for Maven runtime validation")

    maven_version, java_version, java_vendor, java_runtime = parse_maven_runtime(
        mvn_output
    )
    maven = contract["maven"]
    minimum = str(maven["minimum_version"])
    supported_major = int(maven["supported_major"])
    version_contract = "stable-%d.x>=%s" % (supported_major, minimum)

    java_home_real = os.path.realpath(java_home)
    java_runtime_real = os.path.realpath(java_runtime)
    openjdk_packages = sorted(
        package.strip()
        for package in rpm_packages
        if package.strip() and "openjdk" in package.lower()
    )

    return [
        (
            "runtime.maven.version",
            version_contract,
            version_contract
            if maven_version_supported(maven_version, contract)
            else maven_version,
        ),
        (
            "runtime.maven.java_version",
            str(contract["graalvm"]["jdk_version"]),
            java_version,
        ),
        (
            "runtime.maven.java_vendor",
            "GraalVM Community",
            java_vendor,
        ),
        (
            "runtime.maven.java_runtime",
            "JAVA_HOME",
            "JAVA_HOME" if java_runtime_real == java_home_real else java_runtime,
        ),
        (
            "runtime.redundant_openjdk_rpm",
            "absent",
            "absent" if not openjdk_packages else ",".join(openjdk_packages),
        ),
    ]


def command_output(command, label):
    # type: (List[str], str) -> str
    try:
        result = subprocess.run(
            command,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
        )
    except OSError as exc:
        raise ToolchainError("%s could not execute: %s" % (label, exc))
    if result.returncode != 0:
        raise ToolchainError(
            "%s failed with exit %d: %s"
            % (label, result.returncode, result.stdout.strip())
        )
    return result.stdout


def audit_runtime_environment(contract):
    # type: (Dict[str, object]) -> List[Tuple[str, str, str]]
    mvn_output = command_output(["mvn", "-version"], "mvn -version")
    rpm_output = command_output(["rpm", "-qa"], "rpm -qa")
    return evaluate_maven_runtime(
        contract,
        mvn_output,
        os.environ.get("JAVA_HOME", ""),
        rpm_output.splitlines(),
    )


def microdnf_install_transactions(text):
    # type: (str) -> List[List[str]]
    pattern = re.compile(
        r"^RUN[ \t]+microdnf install[ \t]+-y[ \t]*\\\n"
        r"(?P<body>.*?)"
        r"^[ \t]*&&[ \t]+microdnf clean all[ \t]*$",
        flags=re.MULTILINE | re.DOTALL,
    )
    transactions = []
    for match in pattern.finditer(text):
        items = []
        for line in match.group("body").splitlines():
            item = line.strip()
            if item.endswith("\\"):
                item = item[:-1].rstrip()
            if item and not item.startswith("#"):
                items.append(item)
        transactions.append(items)
    return transactions


def docker_maven_bindings(text):
    # type: (str) -> Tuple[str, str]
    transactions = microdnf_install_transactions(text)
    maven_transactions = [
        items
        for items in transactions
        if "maven" in items or "maven-unbound" in items
    ]
    expected_items = {
        "--enablerepo=ol10_codeready_builder",
        "maven",
        "maven-unbound",
    }
    if len(maven_transactions) != 1:
        return "missing", "drift"

    maven_items = set(maven_transactions[0])
    provisioning = (
        MAVEN_PROVISIONING_MODEL
        if maven_items == expected_items
        else "drift"
    )

    repository_transactions = [
        set(items)
        for items in transactions
        if "--enablerepo=ol10_codeready_builder" in items
    ]
    repository_scope = (
        MAVEN_REPOSITORY_SCOPE
        if len(repository_transactions) == 1
        and repository_transactions[0] == expected_items
        else "drift"
    )
    return provisioning, repository_scope


def load_contract(root):
    # type: (Path) -> Dict[str, object]
    path = root / "toolchain.json"
    try:
        data = json.loads(read_text(path))
    except ValueError as exc:
        raise ToolchainError("invalid toolchain.json: %s" % exc)

    if data.get("schema") != "protos-toolchain-v2":
        raise ToolchainError("unsupported toolchain schema")

    try:
        bytecode = int(data["java"]["bytecode_release"])
        graal = data["graalvm"]
        graal_release = str(graal["release"])
        feature = int(graal["jdk_feature"])
        jdk_version = str(graal["jdk_version"])
        channel = str(graal["container_channel"])
        image = str(graal["container_image"])
        components = str(data["graal_components"]["version"])
        maven_contract = data["maven"]
        maven_minimum = str(maven_contract["minimum_version"])
        maven_supported_major = int(maven_contract["supported_major"])
        policy = data["policy"]
    except (KeyError, TypeError, ValueError) as exc:
        raise ToolchainError("incomplete toolchain contract: %s" % exc)

    ci_path = root / ".github" / "ci-image-lock.json"
    try:
        ci_data = json.loads(read_text(ci_path))
    except ValueError as exc:
        raise ToolchainError("invalid CI image lock: %s" % exc)

    if ci_data.get("schema") != "protos-ci-image-lock-v1":
        raise ToolchainError("unsupported CI image lock schema")

    try:
        ci_image = str(ci_data["image"])
    except (KeyError, TypeError, ValueError) as exc:
        raise ToolchainError("incomplete CI image lock: %s" % exc)

    if graal.get("distribution") != "graalvm-community":
        raise ToolchainError("primary runtime distribution must be graalvm-community")
    if bytecode < 25:
        raise ToolchainError(
            "PLAT073 requires Java 25 or newer source/bytecode baseline"
        )
    if bytecode > feature:
        raise ToolchainError("bytecode target cannot exceed selected JDK feature")
    if not jdk_version.startswith(str(feature) + "."):
        raise ToolchainError("jdk_version does not match jdk_feature")
    if graal_release != components:
        raise ToolchainError("GraalVM release and Graal/Truffle component version must match")
    if channel not in image or jdk_version not in image:
        raise ToolchainError("container image does not encode selected GraalVM channel/JDK")
    selected_expected_prefix = (
        "ghcr.io/graalvm/native-image-community:"
        + channel
        + "-"
        + jdk_version
        + "-ol10@sha256:"
    )
    if (
        not image.startswith(selected_expected_prefix)
        or re.fullmatch(
            r"[0-9a-f]{64}",
            image[len(selected_expected_prefix):],
        ) is None
    ):
        raise ToolchainError(
            "unified devcontainer requires an immutable Native Image OL10 digest"
        )
    if "version" in maven_contract:
        raise ToolchainError("legacy exact Maven version field is not supported")
    maven_minimum_tuple = stable_maven_version_tuple(
        maven_minimum,
        "Maven minimum_version",
    )
    if maven_supported_major != maven_minimum_tuple[0]:
        raise ToolchainError("Maven minimum_version must use supported_major")
    if maven_supported_major != 3:
        raise ToolchainError("current Protos Maven contract supports major 3 only")
    if not re.fullmatch(
        r"ghcr\.io/protoslang/protos-ci@sha256:[0-9a-f]{64}",
        ci_image,
    ):
        raise ToolchainError("CI image must be an exact protos-ci digest")
    if policy.get("primary_runtime_alignment") != "development-ci-distribution":
        raise ToolchainError("unexpected primary runtime alignment policy")
    if policy.get("upgrade_mode") != "explicit-validated-change":
        raise ToolchainError("runtime upgrades must be explicit validated changes")
    if policy.get("floating_primary_runtime") is not False:
        raise ToolchainError("primary runtime must not float")

    data["ci"] = ci_data
    return data


def xml_property(path, property_name):
    # type: (Path, str) -> str
    tree = ET.parse(str(path))
    root = tree.getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    value = root.findtext("m:properties/m:%s" % property_name, namespaces=ns)
    return (value or "").strip()


def direct_graal_runtime_roots(path):
    # type: (Path) -> List[str]
    tree = ET.parse(str(path))
    root = tree.getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    result = []
    dependencies = root.find("m:dependencies", ns)
    if dependencies is None:
        return result
    for dependency in dependencies.findall("m:dependency", ns):
        group = (dependency.findtext("m:groupId", namespaces=ns) or "").strip()
        artifact = (dependency.findtext("m:artifactId", namespaces=ns) or "").strip()
        scope = (dependency.findtext("m:scope", namespaces=ns) or "compile").strip()
        if group.startswith("org.graalvm.") and scope != "test":
            result.append("%s:%s" % (group, artifact))
    return sorted(result)


def dependency_plugin_projection(path):
    # type: (Path) -> Tuple[str, List[str]]
    tree = ET.parse(str(path))
    root = tree.getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    plugins = root.find("m:build/m:plugins", ns)
    if plugins is None:
        return "<missing>", []
    for plugin in plugins.findall("m:plugin", ns):
        artifact = (plugin.findtext("m:artifactId", namespaces=ns) or "").strip()
        if artifact != "maven-dependency-plugin":
            continue
        version = (plugin.findtext("m:version", namespaces=ns) or "").strip()
        for execution in plugin.findall("m:executions/m:execution", ns):
            execution_id = (
                execution.findtext("m:id", namespaces=ns) or ""
            ).strip()
            if execution_id != "materialize-canonical-graal-runtime-plane":
                continue
            roots = []
            for graph_root in execution.findall(
                "m:configuration/m:graphRoots/m:graphRoot", ns
            ):
                group = (
                    graph_root.findtext("m:groupId", namespaces=ns) or ""
                ).strip()
                artifact_id = (
                    graph_root.findtext("m:artifactId", namespaces=ns) or ""
                ).strip()
                roots.append("%s:%s" % (group, artifact_id))
            return version, sorted(roots)
        return version, []
    return "<missing>", []


def first_match(text, pattern, label):
    # type: (str, str, str) -> str
    match = re.search(pattern, text, flags=re.MULTILINE)
    if not match:
        return "<missing:%s>" % label
    return match.group(1).strip()


def workflow_java(path):
    # type: (Path) -> Tuple[str, str]
    text = read_text(path)
    distribution = first_match(
        text,
        r"^[ \t]*distribution:[ \t]*[\"']?([^\"'\n#]+)",
        "distribution",
    )
    version = first_match(
        text,
        r"^[ \t]*java-version:[ \t]*[\"']?([^\"'\n#]+)",
        "java-version",
    )
    return distribution, version


def workflow_scalar(path, key):
    # type: (Path, str) -> str
    text = read_text(path)
    return first_match(
        text,
        r"^[ \t]*%s:[ \t]*[\"']?([^\"'\n#]+)" % re.escape(key),
        key,
    )


def workflow_container_image(path):
    # type: (Path) -> str
    text = read_text(path)
    return first_match(
        text,
        r"^[ \t]*image:[ \t]*[\"']?([^\"'\n#]+)",
        "container image",
    )


def workflow_job_text(path, job_id):
    # type: (Path, str) -> str
    text = read_text(path)
    lines = text.splitlines()
    target = "  %s:" % job_id
    start = None
    for index, line in enumerate(lines):
        if line == target:
            start = index + 1
            break
    if start is None:
        return ""

    body = []
    for line in lines[start:]:
        if re.match(r"^  [A-Za-z0-9_-]+:[ \t]*(?:#.*)?$", line):
            break
        body.append(line)
    if not body:
        return ""
    return "\n".join(body) + "\n"


def workflow_job_scalar(path, job_id, key):
    # type: (Path, str, str) -> str
    text = workflow_job_text(path, job_id)
    return first_match(
        text,
        r"^[ \t]*%s:[ \t]*[\"']?([^\"'\n#]+)" % re.escape(key),
        "%s.%s" % (job_id, key),
    )


def workflow_job_container_image(path, job_id):
    # type: (Path, str) -> str
    text = workflow_job_text(path, job_id)
    images = re.findall(r"(?m)^      image: ([^\n#]+)$", text)
    return images[0].strip() if len(images) == 1 else "<drift:%s.container>" % job_id


CI_CONTAINER_JOBS = (
    "prepare", "compilerability", "java-parallel", "java-serial",
    "protos-plan", "protos-suite", "protos-foreign", "native-image",
    "native-regressions",
)

CI_MAVEN_JOBS = (
    "prepare", "compilerability", "java-parallel", "java-serial",
    "native-image",
)

CI_JAVA_BUILD_CONSUMERS = (
    "compilerability", "java-parallel", "java-serial",
    "protos-plan", "protos-suite", "native-image",
)

CI_COMMANDS = {
    "prepare": [
        "prepare-java-ci",
        "prepare-java-test-dependencies",
        "prepare-java-test-dependencies",
        "prepare-native-maven-dependencies",
        "prepare-native-maven-dependencies",
    ],
    "compilerability": [
        "restore-java-ci", "check-static", "test-native-tls-quick",
    ],
    "java-parallel": ["restore-java-ci", "test-java-parallel"],
    "java-serial": ["restore-java-ci", "test-java-serial"],
    "protos-plan": ["restore-java-ci", "verify-java-ci"],
    "protos-suite": ["restore-java-ci", "test-protos-suite"],
    "protos-foreign": ["test-protos-foreign-ci"],
    "native-image": ["restore-java-ci", "build-native-ci"],
    "native-regressions": ["test-native-regressions"],
}

PROTOS_SUITE_MAKE = ('make test-protos-suite PROTOS_TEST_SHARD_COUNT="$PROTOS_TEST_SHARD_COUNT" '
                     'PROTOS_TEST_SHARD_INDEX="$PROTOS_TEST_SHARD_INDEX" PROTOS_TEST_JOBS="$PROTOS_TEST_JOBS" '
                     '2>&1 | tee target/ci-logs/protos-suite.log')
PROTOS_COMPLETE_LISTING = "bin/protos test --list-cases > target/protos-test-evidence/complete-listing.json"
PROTOS_SHARD_LISTING = ('bin/protos test --list-cases --shard-count "$PROTOS_TEST_SHARD_COUNT" '
                        '--shard-run "$PROTOS_TEST_SHARD_INDEX" > target/protos-test-evidence/shard-listing.json')
PROTOS_EXIT_TRAP = "trap 'printf \"%s\\n\" \"$?\" > target/ci-logs/protos-suite.exit' EXIT"


# GITHUB029: static scope-specific Protos shard counts. Each entry binds the
# top-level variable, its fixed value, the selector argument and the
# independently configured aggregate argument.
PROTOS_SCOPE_COUNTS = (
    ("PROTOS_CORE_TEST_SHARD_COUNT", "2", "--core-shard-count", "--protos-core-shard-count"),
    ("PROTOS_LIBRARIES_TEST_SHARD_COUNT", "6", "--libraries-shard-count", "--protos-libraries-shard-count"),
    ("PROTOS_LIBRARY_TEST_SHARD_COUNT", "4", "--library-shard-count", "--protos-library-shard-count"),
)
PROTOS_MATRIX_COUNT_BINDING = "      PROTOS_TEST_SHARD_COUNT: ${{ matrix.shardCount }}\n"
PROTOS_LEGACY_AGGREGATE_COUNT = '--protos-shard-count "$PROTOS_TEST_SHARD_COUNT"'


def exactly_once(text, argument, value):
    """True when `argument "$value"` appears once and the argument nowhere else."""
    return (len(re.findall(r"(?<![\w-])%s(?![\w-])" % re.escape(argument), text)) == 1
            and text.count('%s "$%s"' % (argument, value)) == 1)


def step_with(blocks, token):
    found = [index for index, block in enumerate(blocks) if token in block]
    return found[0] if len(found) == 1 else None


# GITHUB034: every workflow artifact download goes through the local bounded
# retry action, which alone may call the official download action.
DOWNLOAD_ACTION = "./.github/actions/download-artifact-retry"
DOWNLOAD_USES = "uses: " + DOWNLOAD_ACTION + "\n"
OFFICIAL_DOWNLOAD = "actions/download-artifact@v4"


def is_download_step(block):
    return bool(re.search(r"(?m)^\s*-?\s*uses: (?:actions/download-artifact@|"
                          + re.escape(DOWNLOAD_ACTION) + r")", block))


def workflow_downloads_confined(text):
    """No direct official download; every download step is the exact retry action."""
    if "actions/download-artifact@" in text:
        return False
    uses = re.findall(r"(?m)^\s*-?\s*uses: (\S*download-artifact\S*)\s*$", text)
    if not all(use == DOWNLOAD_ACTION for use in uses):
        return False
    # Only the five supported selection inputs: never a run, repository or token.
    for block in workflow_step_blocks(text):
        if is_download_step(block):
            inputs = re.findall(r"(?m)^          ([A-Za-z_-]+):", block)
            if not inputs or not set(inputs) <= set(DOWNLOAD_INPUTS) or len(inputs) != len(set(inputs)):
                return False
    return True


DOWNLOAD_INPUTS = ("artifact-ids", "name", "pattern", "path", "merge-multiple")
DOWNLOAD_SELECTION = (
    "        artifact-ids: ${{ inputs.artifact-ids }}\n"
    "        name: ${{ inputs.name }}\n"
    "        pattern: ${{ inputs.pattern }}\n"
    "        merge-multiple: ${{ inputs.merge-multiple }}\n"
)
DOWNLOAD_ATTEMPT_CONDITIONS = (
    "${{ !cancelled() && steps.stage.outcome == 'success' }}",
    "${{ !cancelled() && steps.attempt-1.outcome == 'failure' }}",
    "${{ !cancelled() && steps.attempt-1.outcome == 'failure' && steps.attempt-2.outcome == 'failure' }}",
)
DOWNLOAD_PUBLISH_TOKENS = (
    "        OUTCOME_1: ${{ steps.attempt-1.outcome }}\n",
    "        OUTCOME_2: ${{ steps.attempt-2.outcome }}\n",
    "        OUTCOME_3: ${{ steps.attempt-3.outcome }}\n",
    "        STAGE_ROOT: ${{ steps.stage.outputs.root }}\n",
    "        DESTINATION: ${{ steps.stage.outputs.destination }}\n",
    '"$RUNNER_TEMP"/protos-download.*) ;;',
    'if [ "$OUTCOME_1" = success ]; then\n          attempt=1\n',
    'elif [ "$OUTCOME_2" = success ]; then\n          attempt=2\n',
    'elif [ "$OUTCOME_3" = success ]; then\n          attempt=3\n',
    'if [ "$attempt" -eq 0 ]; then\n          rm -rf -- "$STAGE_ROOT"\n'
    "          printf '::error::artifact download failed after 3 bounded attempts\\n'\n"
    "          exit 1\n        fi\n",
    'staged="$STAGE_ROOT/attempt-$attempt"\n',
    'cp -a -- "$staged/." "$DESTINATION/"\n',
    "printf 'download-path=%s\\n' \"$DESTINATION\" >> \"$GITHUB_OUTPUT\"\n",
)


def composite_steps(text):
    # Split a composite action into its step blocks (four-space "- " items).
    runs = text.split("\nruns:\n", 1)
    return re.split(r"(?m)^    - ", runs[1])[1:] if len(runs) == 2 else []


def download_retry_action_contract(root):
    # type: (Path) -> bool
    """Exactly three bounded, staged, cancellation-aware official downloads.

    Intermediate failure tolerance exists only on the three official download
    steps of this action; the action itself fails when every attempt failed.
    """
    path = root / ".github" / "actions" / "download-artifact-retry" / "action.yml"
    if not path.is_file():
        return False
    text = path.read_text(encoding="utf-8")
    if not re.search(r"(?m)^  using: composite\s*$", text):
        return False
    if re.findall(r"(?m)^\s*-?\s*uses: (\S+)\s*$", text) != [OFFICIAL_DOWNLOAD] * 3:
        return False
    if any(token in text for token in ("github-token", "run-id:", "repository:", "GITHUB_TOKEN",
                                       "secrets.", "set +", "|| true")):
        return False
    # It retries the transfer only: never a build, test, Native Image or coverage step.
    if re.search(r"\b(?:make|mvn|mvnw|native-image|gradle)\b|bin/protos|tools/ci_|python", text):
        return False
    steps = composite_steps(text)
    ids = [re.findall(r"(?m)^      id: (\S+)\s*$", step) for step in steps]
    expected_ids = [["stage"], ["attempt-1"], [], ["attempt-2"], [], ["attempt-3"], ["publish"], []]
    if ids != expected_ids:
        return False
    stage, first, wait2, second, wait3, third, publish, cancel = steps
    conditions = [re.findall(r"(?m)^      if: (.+?)\s*$", step) for step in steps]
    expected_conditions = [
        ["${{ !cancelled() }}"], [DOWNLOAD_ATTEMPT_CONDITIONS[0]], [DOWNLOAD_ATTEMPT_CONDITIONS[1]],
        [DOWNLOAD_ATTEMPT_CONDITIONS[1]], [DOWNLOAD_ATTEMPT_CONDITIONS[2]],
        [DOWNLOAD_ATTEMPT_CONDITIONS[2]], [DOWNLOAD_ATTEMPT_CONDITIONS[0]], ["${{ cancelled() }}"]]
    if conditions != expected_conditions:
        return False
    tolerances = [re.findall(r"(?m)^\s*continue-on-error:\s*(.*?)\s*$", step) for step in steps]
    if tolerances != [[], ["true"], [], ["true"], [], ["true"], [], []]:
        return False
    for number, attempt in enumerate((first, second, third), 1):
        if not attempt.count(DOWNLOAD_SELECTION) == 1 or re.search(r"(?m)^\s*run:", attempt):
            return False
        withs = re.findall(r"(?m)^        ([a-z-]+):", attempt)
        if withs != ["artifact-ids", "name", "pattern", "merge-multiple", "path"]:
            return False
        if attempt.count("        path: ${{ steps.stage.outputs.root }}/attempt-%d\n" % number) != 1:
            return False
    if re.findall(r"(?m)^\s+sleep (\S+)\s*$", wait2) != ["5"] or re.findall(r"(?m)^\s+sleep (\S+)\s*$", wait3) != ["15"]:
        return False
    if len(re.findall(r"(?m)^\s+sleep ", text)) != 2:
        return False
    if not all(token in stage for token in (
            'stage_root=$(mktemp -d "$RUNNER_TEMP/protos-download.XXXXXX")',
            "printf 'root=%s\\n' \"$stage_root\" >> \"$GITHUB_OUTPUT\"", '"~"*)')):
        return False
    if not all(publish.count(token) == 1 for token in DOWNLOAD_PUBLISH_TOKENS):
        return False
    # Only the private staging root is ever removed; caller paths never are.
    removals = re.findall(r"(?m)^\s*rm (.+?)\s*$", text)
    if removals != ['-rf -- "$STAGE_ROOT"'] * 2 or re.search(r"\b(?:mv|rmdir|find)\b", publish):
        return False
    return "exit 1" in cancel and "    value: ${{ steps.publish.outputs.download-path }}\n" in text


def interop_download_contract(root):
    # type: (Path) -> bool
    """The reusable interoperability workflow downloads its exact producer once."""
    path = root / ".github" / "workflows" / "interop.yml"
    if not path.is_file():
        return False
    text = path.read_text(encoding="utf-8")
    if not workflow_downloads_confined(text) or "continue-on-error" in text:
        return False
    blocks = workflow_step_blocks(text)
    downloads = [index for index, block in enumerate(blocks) if is_download_step(block)]
    if len(downloads) != 1:
        return False
    block = blocks[downloads[0]]
    if not all(token in block for token in (
            DOWNLOAD_USES, "          artifact-ids: ${{ inputs.artifact-id }}\n",
            "          path: ${{ env.BUNDLE }}\n", "          merge-multiple: true\n")):
        return False
    if re.search(r"(?m)^\s*(?:if|name|pattern):", block.split("\n", 1)[1]):
        return False
    verify = step_with(blocks, "python3 tools/ci_interop/artifacts.py prepare")
    return verify is not None and verify > downloads[0] and "if:" not in blocks[verify]


def scoped_workflow(path):
    text = read_text(path)
    return any(token in text for token in ("protos_matrix:", "matrix.scope", "--requirements"))


def scope_selection_contract(path):
    """Validate wiring, leaving membership and matrix construction to the shared selector."""
    prepare = workflow_job_text(path, "prepare")
    blocks = workflow_step_blocks(prepare)
    selector = step_with(blocks, "scripts/validation_impact.py")
    upload = step_with(blocks, "name: validation-requirements-${{ github.sha }}")
    if selector is None or upload is None or selector >= upload:
        return False
    if not all(token in prepare for token in (
            "protos_matrix: ${{ steps.impact.outputs.matrix }}",
            "protos_planning_matrix: ${{ steps.impact.outputs.planning_matrix }}")):
        return False
    if not all(token in blocks[selector] for token in (
            "id: impact", "IMPACT_EVENT: ${{ github.event_name }}", '--event "$IMPACT_EVENT"',
            "github.event.pull_request.base.sha || github.event.before",
            "github.event.pull_request.head.sha || github.sha",
            '--base "$IMPACT_BASE" --head "$IMPACT_HEAD"',
            "--ci-output target/validation-requirements/requirements.json", '--exhaustive',
            '>> "$GITHUB_OUTPUT"')):
        return False
    commands = [line.strip() for line in blocks[selector].splitlines()
                if "python3 scripts/validation_impact.py" in line]
    if len(commands) != 1 or re.search(r"\|\||;|&&|set \+", commands[0]):
        return False
    # Every scope-specific count is passed exactly once from its top-level variable.
    if not all(exactly_once(commands[0], argument, name) for name, _, argument, _ in PROTOS_SCOPE_COUNTS):
        return False
    if re.search(r"(?<![\w-])--shard-count(?![\w-])", blocks[selector]):
        return False
    if not all(token in blocks[upload] for token in (
            "uses: actions/upload-artifact@v4", "if-no-files-found: error",
            "path: target/validation-requirements/requirements.json")):
        return False
    if any(re.search(r"(?m)^        if:", blocks[index]) for index in (selector, upload)):
        return False
    for name, output in (("protos-plan", "protos_planning_matrix"), ("protos-suite", "protos_matrix")):
        body = workflow_job_text(path, name)
        if not all(token in body for token in (
                "    needs: prepare\n", "      fail-fast: false\n",
                "        include: ${{ fromJSON(needs.prepare.outputs." + output + ") }}",
                "      PROTOS_REPOSITORY_TEST_SCOPE: ${{ matrix.scope }}\n")):
            return False
        if len(re.findall(r"(?m)^    needs:", body)) != 1:
            return False
        if len(re.findall(r"(?m)^        include:", body)) != 1:
            return False
        # The matrix entry supplies the count: exactly one binding, never fixed.
        if body.count(PROTOS_MATRIX_COUNT_BINDING) != 1:
            return False
        if len(re.findall(r"(?m)^\s*PROTOS_TEST_SHARD_COUNT:", body)) != 1:
            return False
    return True


def protos_evidence_contract(path):
    # type: (Path) -> bool
    # The plan publishes the complete authoritative listing; each shard records
    # its own complete and I178 listings, real exit status and summary, and
    # restores the exact compiled JVM producer before discovering Cases.
    plan = workflow_job_text(path, "protos-plan")
    blocks = workflow_step_blocks(plan)
    scoped = scoped_workflow(path)
    valid = scope_selection_contract(path) if scoped else True
    valid = valid and "    needs: prepare\n" in plan
    listing = step_with(blocks, "bin/protos test --list-cases > target/protos-test-shards/listing.json")
    planner = step_with(blocks, "tools/ci_protos_test_shards.py plan")
    plan_identity = ("name: protos-plan-${{ matrix.scopeIndex }}-${{ github.sha }}" if scoped
                     else "name: protos-plan-${{ github.sha }}")
    upload = step_with(blocks, plan_identity)
    verification = step_with(blocks, "make verify-java-ci")
    valid = valid and None not in (
        listing, planner, verification, upload)
    valid = valid and listing < planner < verification < upload
    if valid:
        valid = not re.search(
            r"(?m)^\s*if:", blocks[verification])
    if valid:
        preparation = "mkdir -p target/protos-test-shards target/ci-logs"
        command = "bin/protos test --list-cases > target/protos-test-shards/listing.json"
        valid = preparation in blocks[listing]
        valid = valid and blocks[listing].index(preparation) < blocks[listing].index(command)
        valid = valid and all(token in blocks[planner] for token in (
            '--count "$PROTOS_TEST_SHARD_COUNT"', '--jobs "$PROTOS_TEST_JOBS"',
            "--listing target/protos-test-shards/listing.json",
            "--output target/protos-test-shards/plan.json"))
        valid = valid and all(token in blocks[upload] for token in (
            "uses: actions/upload-artifact@v4", "if-no-files-found: error",
            "target/protos-test-shards/plan.json", "target/protos-test-shards/listing.json"))
        valid = valid and all("if:" not in blocks[i] for i in (listing, planner, upload))
        if scoped:
            valid = valid and '--scope "$PROTOS_REPOSITORY_TEST_SCOPE"' in blocks[planner]

    suite = workflow_job_text(path, "protos-suite")
    blocks = workflow_step_blocks(suite)
    valid = valid and "    needs: prepare\n" in suite
    listings = step_with(blocks, PROTOS_SHARD_LISTING)
    run = step_with(blocks, PROTOS_SUITE_MAKE)
    report = step_with(blocks, "tools/ci_protos_test_shards.py report")
    evidence_identity = ("name: protos-evidence-suite-${{ matrix.scopeIndex }}-${{ matrix.shard }}-${{ github.sha }}"
                         if scoped else "name: protos-evidence-suite-${{ matrix.shard }}-${{ github.sha }}")
    evidence = step_with(blocks, evidence_identity)
    order = [listings, run, report, evidence]
    valid = valid and None not in order and order == sorted(order)
    if valid:
        valid = PROTOS_COMPLETE_LISTING in blocks[listings] and "if:" not in blocks[listings]
        valid = valid and PROTOS_EXIT_TRAP in blocks[run] and "if:" not in blocks[run]
        valid = valid and "        if: always()\n" in blocks[report] and all(token in blocks[report] for token in (
            "--listing target/protos-test-evidence/complete-listing.json",
            "--shard-listing target/protos-test-evidence/shard-listing.json",
            "--exit-status-file target/ci-logs/protos-suite.exit", "--log target/ci-logs/protos-suite.log",
            '--count "$PROTOS_TEST_SHARD_COUNT"', '--index "$PROTOS_TEST_SHARD_INDEX"',
            '--jobs "$PROTOS_TEST_JOBS"', "--output target/protos-test-evidence/protos-result.json"))
        if scoped:
            valid = valid and '--scope "$PROTOS_REPOSITORY_TEST_SCOPE"' in blocks[report]
        valid = valid and "        if: always()\n" in blocks[evidence]
        valid = valid and all(token in blocks[evidence] for token in (
            "uses: actions/upload-artifact@v4", "target/protos-test-evidence/",
            "target/ci-logs/protos-suite.log", "target/ci-logs/protos-suite.exit"))
    for body in (plan, suite):
        for block in workflow_step_blocks(body):
            if "ci_protos_test_shards.py" in block or "bin/protos test --list-cases" in block:
                valid = valid and not re.search(r"\|\||;|&&|set \+", block)
    return valid


# GITHUB034: the FULL aggregate of a pull request is protos-pr-validation,
# which never satisfies the required merge check.
PR_AGGREGATE_NAME = ("    name: ${{ github.event_name == 'pull_request' && "
                     "'protos-pr-validation' || 'aggregate' }}\n")


def aggregate_evidence_contract(path):
    job = workflow_job_text(path, "aggregate")
    blocks = workflow_step_blocks(job)
    gate = step_with(blocks, "tools/ci_validation_aggregate.py")
    if gate is None or "        if: always()\n" not in blocks[gate]:
        return False

    downloads = []
    for profile in ("jvm", "native"):
        lane = "interoperability-" + profile
        identity = "artifact-ids: ${{ needs.%s.outputs.artifact_id }}" % lane
        download = step_with(blocks, identity)
        if download is None or download >= gate:
            return False

        block = blocks[download]
        condition = (
            "        if: always() && needs.%s.result == 'success'"
            " && needs.%s.outputs.artifact_id != ''" % (lane, lane)
        )

        if not all(token in block for token in (
                DOWNLOAD_USES,
                "path: target/ci-interop-evidence/" + profile + "\n",
                "merge-multiple: true",
                condition + "\n")):
            return False

        if re.search(r"(?m)^\s*(name|pattern): .*interop-", block):
            return False

        downloads.append(download)

    if len(set(downloads)) != 2:
        return False

    foreign = step_with(
        blocks,
        "pattern: foreign-evidence-*-${{ github.sha }}-${{ github.run_id }}",
    )

    if foreign is None or foreign >= gate:
        return False

    if not all(token in blocks[foreign] for token in (
            DOWNLOAD_USES,
            "if: always() && needs.protos-foreign.result == 'success'",
            "path: target/ci-foreign-results",
            "merge-multiple: false")):
        return False

    if "merge-multiple: true" in blocks[foreign]:
        return False

    if blocks[gate].count(
            "--foreign-results target/ci-foreign-results") != 1:
        return False

    if re.search(r"\|\||;|&&|set \+", blocks[gate]):
        return False
    scoped = scoped_workflow(path)
    identities = [
        ("pattern: protos-plan-[0-9]*-${{ github.sha }}" if scoped else "name: protos-plan-${{ github.sha }}",
         "target/protos-test-shards"),
        ("pattern: protos-evidence-*-${{ github.sha }}", "target/ci-protos-evidence")]
    if scoped:
        identities.append(("name: validation-requirements-${{ github.sha }}", "target/validation-requirements"))
    for identity, destination in identities:
        download = step_with(blocks, identity)
        if download is None or download >= gate:
            return False
        block = blocks[download]
        if not all(token in block for token in (
                DOWNLOAD_USES, "        if: always()\n", "path: " + destination)):
            return False
        if "merge-multiple: true" in block:
            return False
    plan_argument = "--protos-plan target/protos-test-shards" + ("" if scoped else "/plan.json")
    valid = all(token in blocks[gate] for token in (
        plan_argument, "--protos-results target/ci-protos-evidence"))
    if scoped:
        valid = valid and "--requirements target/validation-requirements/requirements.json" in blocks[gate]
        # Pull requests are accepted only as FULL under a distinct required-check name.
        valid = valid and all(token in blocks[gate] for token in (
            "VALIDATION_EVENT: ${{ github.event_name }}", '--event "$VALIDATION_EVENT"'))
        valid = valid and PR_AGGREGATE_NAME in job
        valid = valid and not re.search(r"--protos-plan target/protos-test-shards/", blocks[gate])
        # Expected counts are configured independently of the requirements artifact.
        valid = valid and all(exactly_once(blocks[gate], argument, name)
                              for name, _, _, argument in PROTOS_SCOPE_COUNTS)
        valid = valid and "--protos-shard-count" not in blocks[gate]
    else:
        valid = valid and PROTOS_LEGACY_AGGREGATE_COUNT in blocks[gate]
        valid = valid and not any(argument in blocks[gate] for _, _, _, argument in PROTOS_SCOPE_COUNTS)
    return valid


def required_step(blocks, token, required=()):
    """Return one unconditional step satisfying its required fields."""
    index = step_with(blocks, token)

    if index is None:
        return None

    block = blocks[index]

    if re.search(r"(?m)^\s*if:", block):
        return None

    if token.startswith((
            "tools/ci_interop/", "make ", "bin/protos test ")):
        commands = [
            line for line in block.splitlines()
            if token in line
        ]
        if len(commands) != 1 or re.search(
                r"\|\||;|&&|set \+", commands[0]):
            return None

    if not all(value in block for value in required):
        return None

    return index


def exact_bundle_download(blocks, producer, output, destination):
    """Select an immutable producer artifact, never a name or pattern."""
    identity = (
        "artifact-ids: ${{ needs.%s.outputs.%s }}"
        % (producer, output)
    )

    index = required_step(blocks, identity, (
        DOWNLOAD_USES,
        "path: " + destination + "\n",
        "merge-multiple: true",
    ))

    if index is None:
        return None

    if re.search(r"(?m)^          (?:name|pattern):", blocks[index]):
        return None

    return index


def bundle_identity_outputs(body, prefix, upload, identity):
    expected = (
        (prefix + "_artifact_id", upload, "artifact-id"),
        (prefix + "_manifest_sha256", identity, "manifest_sha256"),
        (prefix + "_producer_attempt", identity, "producer_attempt"),
    )

    return all(
        body.count(
            "      %s: ${{ steps.%s.outputs.%s }}\n"
            % (name, step, field)
        ) == 1
        for name, step, field in expected
    )


def compiled_jvm_contract(path):
    """Require one JVM producer and exact restoration by its consumers."""
    prepare = workflow_job_text(path, "prepare")
    blocks = workflow_step_blocks(prepare)

    build = required_step(blocks, "make prepare-java-ci")

    pack = required_step(
        blocks,
        "tools/ci_interop/java_build.py pack --output target/ci-java-build",
        ("id: java-build-identity", '>> "$GITHUB_OUTPUT"'),
    )

    upload = required_step(
        blocks,
        "name: java-build-${{ github.sha }}-${{ github.run_id }}-${{ github.run_attempt }}",
        (
            "id: java-build-upload",
            "uses: actions/upload-artifact@v4",
            "path: target/ci-java-build/",
            "if-no-files-found: error",
            "compression-level: 0",
        ),
    )

    if None in (build, pack, upload) or not build < pack < upload:
        return False

    if not bundle_identity_outputs(
            prepare, "java_build",
            "java-build-upload", "java-build-identity"):
        return False

    for job in CI_JAVA_BUILD_CONSUMERS:
        body = workflow_job_text(path, job)
        blocks = workflow_step_blocks(body)

        if re.findall(r"(?m)^    needs: (.+?)\s*$", body) != ["prepare"]:
            return False

        bindings = {
            "PROTOS_CI_JAVA_BUILD": '"1"',
            "PROTOS_CI_JAVA_BUILD_BUNDLE": "target/ci-java-build-input",
            "PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256":
                "${{ needs.prepare.outputs.java_build_manifest_sha256 }}",
            "PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT":
                "${{ needs.prepare.outputs.java_build_producer_attempt }}",
        }

        for key, value in bindings.items():
            if body.count("      " + key + ": " + value + "\n") != 1:
                return False

            if len(re.findall(r"(?m)^\s*" + key + ":", body)) != 1:
                return False

        download = exact_bundle_download(
            blocks, "prepare", "java_build_artifact_id",
            "target/ci-java-build-input",
        )

        restore = required_step(blocks, "make restore-java-ci")

        if None in (download, restore) or not download < restore:
            return False

        target = {
            "compilerability": "make check-static",
            "java-parallel": "make test-java-parallel",
            "java-serial": "make test-java-serial",
            "protos-plan":
                "bin/protos test --list-cases > target/protos-test-shards/listing.json",
            "protos-suite": PROTOS_COMPLETE_LISTING,
            "native-image": "make build-native-ci",
        }[job]

        execution = required_step(blocks, target)

        if execution is None or execution <= restore:
            return False

        if job in ("protos-plan", "protos-suite"):
            downloads = [
                index for index, block in enumerate(blocks)
                if is_download_step(block)
            ]

            if downloads != [download]:
                return False

    return True


def interop_producer_contract(path, profile, job):
    body = workflow_job_text(path, job)
    blocks = workflow_step_blocks(body)

    command = (
        "tools/ci_interop/artifacts.py produce-%s "
        "--output target/ci-interop/%s" % (profile, profile)
    )

    build = required_step(
        blocks,
        "make prepare-java-ci" if profile == "jvm"
        else "make build-native-ci",
    )

    package = required_step(blocks, command)

    identity = required_step(
        blocks, "id: interop-identity", (
            "target/ci-interop/%s/manifest.json" % profile,
            "manifest_sha256",
            "producer_attempt",
            "$GITHUB_RUN_ATTEMPT",
            '>> "$GITHUB_OUTPUT"',
        ),
    )

    upload = required_step(
        blocks,
        "name: interop-%s-" % profile
        + "${{ github.sha }}-${{ github.run_id }}-${{ github.run_attempt }}",
        (
            "id: interop-upload",
            "uses: actions/upload-artifact@v4",
            "path: target/ci-interop/" + profile + "/",
            "if-no-files-found: error",
            "compression-level: 0",
        ),
    )

    if None in (build, package, identity, upload):
        return False

    if not build < package < identity < upload:
        return False

    return bundle_identity_outputs(
        body, "interop", "interop-upload", "interop-identity",
    )


def foreign_matrix_contract(path):
    prepare = workflow_job_text(path, "prepare")
    blocks = workflow_step_blocks(prepare)

    matrix = required_step(
        blocks, "tools/ci_interop/artifacts.py foreign-partitions",
        ("id: foreign-partitions", '>> "$GITHUB_OUTPUT"'),
    )

    if matrix is None:
        return False

    if prepare.count(
            "foreign_partitions: ${{ steps.foreign-partitions.outputs.partitions }}") != 1:
        return False

    body = workflow_job_text(path, "protos-foreign")
    blocks = workflow_step_blocks(body)

    tokens = (
        "    needs: prepare\n",
        "      fail-fast: false\n",
        "        partition: ${{ fromJSON(needs.prepare.outputs.foreign_partitions) }}\n",
        "      PROTOS_CI_FOREIGN_PARTITION: ${{ matrix.partition }}\n",
        "      PROTOS_CI_FOREIGN_ARTIFACT_ID: "
        "${{ needs.prepare.outputs.interop_artifact_id }}\n",
        "      PROTOS_CI_BUNDLE: target/ci-interop-input/jvm\n",
        "      PROTOS_CI_MANIFEST_SHA256: "
        "${{ needs.prepare.outputs.interop_manifest_sha256 }}\n",
        "      PROTOS_CI_PRODUCER_ATTEMPT: "
        "${{ needs.prepare.outputs.interop_producer_attempt }}\n",
    )

    if not all(body.count(token) == 1 for token in tokens):
        return False

    if re.findall(r"(?m)^    needs: (.+?)\s*$", body) != ["prepare"]:
        return False

    if re.search(r"(?m)^\s*(?:exclude|include|max-parallel):", body):
        return False

    download = exact_bundle_download(
        blocks, "prepare", "interop_artifact_id",
        "target/ci-interop-input/jvm",
    )

    execution = required_step(blocks, "make test-protos-foreign-ci")

    evidence = required_step(
        blocks,
        "name: foreign-evidence-${{ matrix.partition }}-${{ github.sha }}-${{ github.run_id }}",
        (
            "uses: actions/upload-artifact@v4",
            "path: target/ci-foreign-evidence/result.json",
            "if-no-files-found: error",
            "overwrite: true",
        ),
    )

    return (
        None not in (download, execution, evidence)
        and download < execution < evidence
    )


def native_regression_consumer_contract(path):
    body = workflow_job_text(path, "native-regressions")
    blocks = workflow_step_blocks(body)

    if re.findall(r"(?m)^    needs: (.+?)\s*$", body) != [
        "[prepare, native-image]"
    ]:
        return False

    tokens = (
        "      PROTOS_CI_BUNDLE: target/ci-interop-input/native\n",
        "      PROTOS_CI_MANIFEST_SHA256: "
        "${{ needs.native-image.outputs.interop_manifest_sha256 }}\n",
        "      PROTOS_CI_PRODUCER_ATTEMPT: "
        "${{ needs.native-image.outputs.interop_producer_attempt }}\n",
        "      PROTOS_CI_JVM_BUNDLE: target/ci-interop-input/jvm\n",
        "      PROTOS_CI_JVM_MANIFEST_SHA256: "
        "${{ needs.prepare.outputs.interop_manifest_sha256 }}\n",
        "      PROTOS_CI_JVM_PRODUCER_ATTEMPT: "
        "${{ needs.prepare.outputs.interop_producer_attempt }}\n",
    )

    if not all(body.count(token) == 1 for token in tokens):
        return False

    native = exact_bundle_download(
        blocks, "native-image", "interop_artifact_id",
        "target/ci-interop-input/native",
    )

    jvm = exact_bundle_download(
        blocks, "prepare", "interop_artifact_id",
        "target/ci-interop-input/jvm",
    )

    execution = required_step(blocks, "make test-native-regressions")

    return (
        None not in (native, jvm, execution)
        and native != jvm
        and native < execution
        and jvm < execution
    )


def stable_artifact_retry_contract(path):
    for job in CI_CONTAINER_JOBS + ("aggregate",):
        body = workflow_job_text(path, job)

        for block in workflow_step_blocks(body):
            if "uses: actions/upload-artifact@v4" not in block:
                continue

            names = re.findall(
                r"(?m)^          name: ([^\n]+)$", block)

            if len(names) != 1:
                return False

            name = names[0]

            if name.endswith("-${{ github.sha }}"):
                if block.count("          overwrite: true\n") != 1:
                    return False
                if block.count("          if-no-files-found: error\n") != 1:
                    return False

            elif name.endswith("-${{ github.run_attempt }}"):
                if "          overwrite: true\n" in block:
                    return False

    return True


CLASSIFY_STEP = (
    "      - name: Classify validation candidate\n"
    "        id: classify\n"
    "        env:\n"
    "          CLASSIFY_EVENT: ${{ github.event_name }}\n"
    "          CLASSIFY_BASE: ${{ github.event.pull_request.base.sha }}\n"
    "          CLASSIFY_HEAD: ${{ github.event.pull_request.head.sha }}\n"
    "        run: python3 tools/merge_metadata/finalize.py classify"
    ' --event "$CLASSIFY_EVENT" --base "$CLASSIFY_BASE" --head "$CLASSIFY_HEAD"'
    ' --candidate "$GITHUB_SHA" >> "$GITHUB_OUTPUT"\n'
)
CLASSIFY_OUTPUTS = tuple("      %s: ${{ steps.classify.outputs.%s }}\n" % (name, name)
                         for name in ("mode", "full", "identity"))
# GITHUB037: tests.yml classifies and accepts outside the slot; its single
# calling job holds the repository-wide slot while validation.yml runs.
VALIDATION_WORKFLOW = "validation.yml"
VALIDATION_CALLER = """\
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
CI_RUN_CONCURRENCY = {
    "group": "ci-${{ github.workflow }}-${{ github.event_name }}-${{ github.ref }}",
    "cancel-in-progress": "${{ github.event_name == 'pull_request' }}",
}
ADMISSION_JOB = """\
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
# The same check opens the called workflow and closes prepare, so a candidate
# superseded meanwhile starts no other lane.
ADMISSION_STEP = """\
      - name: Require the current candidate
        if: github.event_name == 'pull_request'
        env:
          GH_TOKEN: ${{ github.token }}
          ADMIT_PR: ${{ github.event.pull_request.number }}
          ADMIT_BASE: ${{ github.event.pull_request.base.sha }}
          ADMIT_HEAD: ${{ github.event.pull_request.head.sha }}
        run: python3 tools/merge_metadata/evidence.py admit --pr "$ADMIT_PR" --base "$ADMIT_BASE" --head "$ADMIT_HEAD"
"""
PREPARE_PERMISSIONS = """\
    permissions:
      contents: read
      packages: read
      pull-requests: read
"""
# A lane may hold the slot for at most this long (GITHUB037).
VALIDATION_TIMEOUT_LIMIT = 30
PREPARE_ADMITTED = "    needs: admission\n"
PREPARE_IDENTITY = "      validated_identity: ${{ inputs.identity }}\n"
NATIVE_IDENTITY = "      validated_identity: ${{ needs.prepare.outputs.validated_identity }}\n"
AGGREGATE_CONDITION = "    if: always() && needs.prepare.result != 'skipped'\n"
ACCEPTANCE_NAME = ("    name: ${{ needs.classify.outputs.mode == 'finalized' && "
                   "'protos-pr-exhaustive' || 'integration-acceptance' }}\n")
ACCEPTANCE_COMMAND = ('python3 tools/merge_metadata/evidence.py accept --pr "$ACCEPT_PR" '
                      '--base "$ACCEPT_BASE" --head "$ACCEPT_HEAD" --candidate "$GITHUB_SHA" '
                      '--output target/ci-acceptance/acceptance.json')
ACCEPTANCE_TOKENS = (
    "    if: always()\n", "    needs: classify\n", "      actions: read\n",
    "          CLASSIFICATION: ${{ needs.classify.result }}\n", 'test "$CLASSIFICATION" = success',
    "          ACCEPT_PR: ${{ github.event.pull_request.number }}\n",
    "          ACCEPT_BASE: ${{ github.event.pull_request.base.sha }}\n",
    "          ACCEPT_HEAD: ${{ github.event.pull_request.head.sha }}\n",
    "          name: acceptance-${{ github.sha }}-${{ github.run_attempt }}\n",
)
# The lightweight acceptance never builds, downloads binaries or runs tests.
HEAVY_TOKENS = ("make ", "mvn", "maven-cache", "download-artifact", "native", "bin/protos",
                "tools/ci_", "continue-on-error", "container:")


def materialize_step(source):
    # The expression naming the identity: a job output or a workflow input.
    return ("      - name: Materialize validated revision\n"
            "        uses: ./.github/actions/validated-revision\n"
            "        with:\n"
            "          identity: ${{ %s }}\n" % source)


INTEGRATION_BINDINGS = (
    "          INTEGRATION_PR: ${{ github.event.pull_request.number }}\n",
    "          INTEGRATION_BASE: ${{ github.event.pull_request.base.sha }}\n",
    "          INTEGRATION_HEAD: ${{ github.event.pull_request.head.sha }}\n",
    "          INTEGRATION_CANDIDATE: ${{ github.sha }}\n",
    "          VALIDATED_IDENTITY: ${{ needs.prepare.outputs.validated_identity }}\n",
    '--pr-number "$INTEGRATION_PR"',
    '--pr-base "$INTEGRATION_BASE"',
    '--pr-head "$INTEGRATION_HEAD"',
    '--event-candidate "$INTEGRATION_CANDIDATE"',
    '--classification "$VALIDATED_IDENTITY"',
)
AGGREGATE_EVIDENCE_NAME = "          name: aggregate-${{ github.sha }}-${{ github.run_attempt }}\n"


def ci_trigger_contract(text):
    # GITHUB034: exactly the required PR run, manual exhaustive recovery and
    # the existing weekly schedule; ordinary push CI, privileged PR triggers,
    # unexpected triggers and restrictive PR filters are forbidden.
    on = yaml_block(text.splitlines(), "on", 0)
    keys = yaml_keys(on, 2)
    if keys is None or "pull_request_target" in text:
        return False
    if sorted(keys) != ["pull_request", "schedule", "workflow_dispatch"]:
        return False
    # No types, paths, paths-ignore or branches filter may narrow PR validation.
    pull_request = yaml_block(on, "pull_request", 2)
    if pull_request is None or yaml_content(pull_request) != []:
        return False
    exhaustive = yaml_content(yaml_block(workflow_dispatch_inputs(text), "exhaustive", 6) or [])
    if sorted(line.strip() for line in exhaustive if line.strip().startswith(("type:", "default:"))) \
            != ["default: true", "type: boolean"]:
        return False
    schedule = yaml_content(yaml_block(on, "schedule", 2) or [])
    return [line.strip() for line in schedule] == ["- cron: '0 3 * * 0'"]


def materialized_first(body, source):
    """One unconditional materialization before any build, cache or download."""
    blocks = workflow_step_blocks(body)
    step = materialize_step(source)
    found = [index for index, block in enumerate(blocks) if "validated-revision" in block]
    if len(found) != 1 or blocks[found[0]].strip() != step[len("      - "):].strip():
        return False
    return not any(token in block for block in blocks[:found[0]]
                   for token in ("maven-cache-restore", "make ", "mvn ", "download-artifact",
                                 "bin/protos", "tools/ci_"))


def serialized_validation_contract(path):
    # type: (Path) -> bool
    """GITHUB037: one test-bearing validation at a time, without cyclic waits.

    `path` is tests.yml; its sibling validation.yml holds every lane. The slot
    is taken once, by the calling job, after classification. Acceptance never
    depends on it, and the called workflow has no group of its own, no other
    trigger and bounded jobs only.
    """
    caller, lanes = read_text(path), read_text(path.with_name(VALIDATION_WORKFLOW))
    if yaml_scalars(yaml_block(caller.splitlines(), "concurrency", 0), 2) != CI_RUN_CONCURRENCY:
        return False
    if len(re.findall(r"(?m)^\s*concurrency:", caller)) != 2 or caller.count("protos-full-validation") != 1:
        return False
    # Comments between jobs belong to no job.
    calling = "".join(line + "\n" for line in yaml_content(
        workflow_job_text(path, "validation").splitlines()))
    if calling != VALIDATION_CALLER:
        return False
    if re.search(r"(?m)^\s*(?:concurrency|queue|cancel-in-progress):", lanes):
        return False
    lines = lanes.splitlines()
    if yaml_keys(yaml_block(lines, "on", 0), 2) != ["workflow_call"]:
        return False
    inputs = yaml_block(yaml_block(yaml_block(lines, "on", 0), "workflow_call", 2), "inputs", 4)
    if yaml_keys(inputs, 6) != ["identity", "exhaustive"]:
        return False
    if workflow_permissions(lanes) != {"contents": "read", "packages": "read"}:
        return False
    admission = "".join(line + "\n" for line in yaml_content(
        workflow_job_text(path.with_name(VALIDATION_WORKFLOW), "admission").splitlines()))
    if admission != ADMISSION_JOB + ADMISSION_STEP:
        return False
    prepare = workflow_job_text(path.with_name(VALIDATION_WORKFLOW), "prepare")
    if prepare.count(ADMISSION_STEP) != 1 or prepare.count(PREPARE_PERMISSIONS) != 1:
        return False
    # Only the unconditional diagnostics may follow the last check.
    remaining = workflow_step_blocks(prepare.split(ADMISSION_STEP, 1)[1])
    if not all("        if: always()\n" in block for block in remaining):
        return False
    for job in CI_CONTAINER_JOBS + ("aggregate",):
        body = workflow_job_text(path.with_name(VALIDATION_WORKFLOW), job)
        limits = re.findall(r"(?m)^    timeout-minutes: ([0-9]+)$", body)
        if len(limits) != 1 or not 0 < int(limits[0]) <= VALIDATION_TIMEOUT_LIMIT:
            return False
    return True


def integration_metadata_contract(path):
    # GITHUB034 (corrected): a lightweight classification precedes all FULL
    # work; every FULL lane rebuilds the same validated revision before any
    # build; the required check exists only as the evidence-verifying
    # acceptance job of a finalized candidate; the aggregate binds the event
    # candidate and the propagated classification into its evidence.
    text = read_text(path)
    lanes = path.with_name(VALIDATION_WORKFLOW)
    if "finalize.py verify-pr" in text + read_text(lanes):
        return False
    required = [sum(line.count("protos-pr-exhaustive") for line in yaml_content(read_text(part).splitlines()))
                for part in (path, lanes)]
    if required != [1, 0]:
        return False
    classify = workflow_job_text(path, "classify")
    if classify.count(CLASSIFY_STEP) != 1 or classify.count("finalize.py") != 1:
        return False
    if not all(classify.count(line) == 1 for line in CLASSIFY_OUTPUTS):
        return False
    if any(token in classify for token in HEAVY_TOKENS) or re.search(r"(?m)^\s*if:", classify):
        return False
    acceptance = workflow_job_text(path, "acceptance")
    if not acceptance.startswith(ACCEPTANCE_NAME) or acceptance.count(ACCEPTANCE_COMMAND) != 1:
        return False
    if not all(acceptance.count(token) == 1 for token in ACCEPTANCE_TOKENS):
        return False
    if any(token in acceptance for token in HEAVY_TOKENS):
        return False
    blocks = workflow_step_blocks(acceptance)
    gate = step_with(blocks, 'test "$CLASSIFICATION" = success')
    verify = step_with(blocks, ACCEPTANCE_COMMAND)
    upload = step_with(
        blocks, "name: acceptance-${{ github.sha }}-${{ github.run_attempt }}")
    if upload is None or verify is None or upload <= verify:
        return False
    if not all(token in blocks[upload] for token in (
            "uses: actions/upload-artifact@v4",
            "if: needs.classify.outputs.mode == 'finalized'",
            "if-no-files-found: error",
            "path: target/ci-acceptance/acceptance.json")):
        return False
    if gate is None or verify is None or gate != 0 or "if:" in blocks[gate]:
        return False
    if "        if: needs.classify.outputs.mode == 'finalized'\n" not in blocks[verify]:
        return False
    if re.search(r"\|\||;|&&|set \+", blocks[verify]):
        return False
    path = lanes
    prepare = workflow_job_text(path, "prepare")
    if prepare.count(PREPARE_ADMITTED) != 1 or prepare.count(PREPARE_IDENTITY) != 1:
        return False
    if re.search(r"(?m)^    if:", prepare) or not materialized_first(prepare, "inputs.identity"):
        return False
    for job in CI_CONTAINER_JOBS[1:] + ("aggregate",):
        if not materialized_first(workflow_job_text(path, job), "needs.prepare.outputs.validated_identity"):
            return False
    if workflow_job_text(path, "native-image").count(NATIVE_IDENTITY) != 1:
        return False
    aggregate = workflow_job_text(path, "aggregate")
    if aggregate.count(AGGREGATE_CONDITION) != 1:
        return False
    blocks = workflow_step_blocks(aggregate)
    gate = step_with(blocks, "tools/ci_validation_aggregate.py")
    if gate is None or not all(blocks[gate].count(token) == 1 for token in INTEGRATION_BINDINGS):
        return False
    upload = step_with(blocks, AGGREGATE_EVIDENCE_NAME)
    return (upload is not None and upload > gate
            and "        if: always()\n" in blocks[upload]
            and "          overwrite: true\n" not in blocks[upload]
            and "          if-no-files-found: error\n" in blocks[upload]
            and "aggregate-${{ github.sha }}\n" not in aggregate)


def workflow_job_test_command(path, job_id):
    # Inspect the complete distributed contract, including automatic entry and
    # acceptance wiring. Substring presence alone cannot establish ownership.
    # `path` is tests.yml; the lanes live in its called sibling workflow.
    caller = read_text(path)
    valid = ci_trigger_contract(caller)
    valid = valid and serialized_validation_contract(path)
    valid = valid and integration_metadata_contract(path)
    valid = valid and "continue-on-error" not in caller and workflow_downloads_confined(caller)
    path = path.with_name(VALIDATION_WORKFLOW)
    text = read_text(path)
    for part, expected in (
            (caller, {"classify", "acceptance", "validation"}),
            (text, set(CI_CONTAINER_JOBS) | {
                "admission", "interoperability-jvm", "interoperability-native", "aggregate"})):
        ids = re.findall(r"(?m)^  ([A-Za-z0-9_-]+):$", part.split("\njobs:\n", 1)[-1])
        valid = valid and len(ids) == len(expected) and set(ids) == expected
        valid = valid and re.findall(r"(?m)^\s*shell: (.+)$", part) == ["bash"]
        valid = valid and not re.search(r"(?m)^\s*set \+", part)
    valid = valid and continue_on_error_confined(text)
    valid = valid and stable_artifact_retry_contract(path)
    valid = valid and workflow_downloads_confined(text)
    valid = valid and "hashFiles(" not in text and not re.search(r"actions/cache@", text)
    valid = valid and "devcontainers/ci@" not in text
    # bash's default Actions invocation retains -e and pipefail; reject
    # explicit suppression in validation command lines.
    # Native Image work runs only through the exact Make targets above: no raw
    # Native profile build or standalone reachability analysis in this workflow.
    valid = valid and not re.search(
        r"-P\s*[\w,-]*native|native_runtime_compilation_gate\.py|ReturnAfterAnalysis", text)
    valid = valid and text.count(
        "tools/ci_interop/artifacts.py produce-jvm") == 1
    valid = valid and text.count(
        "tools/ci_interop/artifacts.py produce-native") == 1
    valid = valid and text.count(
        "tools/ci_interop/java_build.py pack") == 1
    valid = valid and compiled_jvm_contract(path)
    valid = valid and foreign_matrix_contract(path)
    valid = valid and native_regression_consumer_contract(path)
    for name, targets in CI_COMMANDS.items():
        body = workflow_job_text(path, name)
        commands = re.findall(r"(?m)^\s*(?:-\s+)?(?:run:\s*)?make\s+([a-zA-Z0-9_-]+)([^\n]*)$", body)
        valid = valid and [target for target, _ in commands] == targets
        valid = valid and all(not re.search(r"\|\||;|&&|continue-on-error|set \+", tail)
                              for _, tail in commands)
    aggregate = workflow_job_text(path, "aggregate")
    needs = re.search(r"(?m)^    needs: \[([^\]]+)\]$", aggregate)
    valid = valid and bool(needs) and [v.strip() for v in needs.group(1).split(",")] == list(CI_CONTAINER_JOBS) + ["interoperability-jvm", "interoperability-native"]
    valid = valid and "    if: always()" in aggregate
    scoped = scoped_workflow(path)
    count_tokens = (tuple('%s "$%s"' % (argument, name) for name, _, _, argument in PROTOS_SCOPE_COUNTS)
                    if scoped else (PROTOS_LEGACY_AGGREGATE_COUNT,))
    for token in ("tools/ci_validation_aggregate.py", "--plan", "--results", "--dependencies",
                  "${{ toJSON(needs) }}", DOWNLOAD_USES, "java-plan-${{ github.sha }}",
                  "java-evidence-*-${{ github.sha }}",
                  "protos-plan-[0-9]*-${{ github.sha }}" if scoped else "protos-plan-${{ github.sha }}",
                  "protos-evidence-*-${{ github.sha }}", "--protos-plan", "--protos-results") + count_tokens:
        valid = valid and token in aggregate
    valid = valid and protos_evidence_contract(path) and aggregate_evidence_contract(path)

    for profile, lane in (("jvm", "prepare"), ("native", "native-image")):
        caller = workflow_job_text(path, "interoperability-" + profile)

        expected_caller = [
            "    needs: " + lane,
            "    uses: ./.github/workflows/interop.yml",
            "    with:",
            "      profile: " + profile,
        ]

        for field, output in (
                ("artifact-id", "artifact_id"),
                ("manifest-sha256", "manifest_sha256"),
                ("producer-attempt", "producer_attempt")):
            expected_caller.append(
                "      %s: ${{ needs.%s.outputs.interop_%s }}"
                % (field, lane, output))
        expected_caller.append(
            "      validated-identity: ${{ needs.%s.outputs.validated_identity }}" % lane)

        valid = valid and caller.strip() == "\n".join(expected_caller).strip()

        valid = valid and interop_producer_contract(
            path, profile, lane)

    valid = valid and "--interop-results target/ci-interop-evidence" in aggregate
    valid = valid and "--interop-result " not in aggregate

    for name in ("java-parallel", "java-serial"):
        body = workflow_job_text(path, name)
        valid = valid and "    needs: prepare" in body
        valid = valid and DOWNLOAD_USES in body
        valid = valid and "java-plan-${{ github.sha }}" in body
    return "distributed validation gates" if valid else "<drift:distributed.command>"


def workflow_job_test_workers(path, job_id):
    text = read_text(path)
    top = text.split("\njobs:\n", 1)[0]
    scoped = scoped_workflow(path)
    common = (("JAVA_TEST_SHARD_COUNT", "4"), ("JAVA_TEST_JOBS", "2"), ("PROTOS_TEST_JOBS", "2"))
    configured = common + (tuple((name, value) for name, value, _, _ in PROTOS_SCOPE_COUNTS)
                           if scoped else (("PROTOS_TEST_SHARD_COUNT", "4"),))
    bounded = all(re.search(r'^  %s: "%s"$' % (name, value), top, re.MULTILINE)
                  and len(re.findall(r"(?m)^\s*%s:" % name, top)) == 1
                  for name, value in configured)
    # Reject job-local worker or Protos count overrides that bypass the bounded defaults.
    bounded = bounded and not re.search(
        r"(?m)^ {6,}(JAVA_TEST_JOBS|PROTOS_TEST_JOBS|PROTOS_CORE_TEST_SHARD_COUNT|"
        r"PROTOS_LIBRARIES_TEST_SHARD_COUNT|PROTOS_LIBRARY_TEST_SHARD_COUNT):", text)
    # The Protos matrix enumerates exactly every index of the declared count,
    # never cancels siblings, and passes each control to the Makefile explicitly.
    suite = workflow_job_text(path, "protos-suite")
    if scoped:
        # The uniform count is obsolete; only the two matrix-derived bindings
        # in the planning and suite jobs may define PROTOS_TEST_SHARD_COUNT.
        bounded = bounded and not re.search(r"(?m)^\s*PROTOS_TEST_SHARD_COUNT:", top)
        local = re.findall(r"(?m)^ {6,}PROTOS_TEST_SHARD_COUNT:[^\n]*$", text)
        bounded = bounded and local == [PROTOS_MATRIX_COUNT_BINDING.rstrip("\n")] * 2
        bounded = bounded and all(workflow_job_text(path, job).count(PROTOS_MATRIX_COUNT_BINDING) == 1
                                  for job in ("protos-plan", "protos-suite"))
        bounded = bounded and scope_selection_contract(path)
        bounded = bounded and "      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n" in suite
        bounded = bounded and PROTOS_SUITE_MAKE in suite
        bounded = bounded and not re.search(r"(?m)^\s+shard: ", suite)
    else:
        bounded = bounded and not re.search(r"(?m)^ {6,}PROTOS_TEST_SHARD_COUNT:", text)
        for token in ("    strategy:\n      fail-fast: false\n      matrix:\n        shard: [1, 2, 3, 4]\n",
                      "    env:\n      PROTOS_TEST_SHARD_INDEX: ${{ matrix.shard }}\n", PROTOS_SUITE_MAKE):
            bounded = bounded and token in suite
        bounded = bounded and len(re.findall(r"(?m)^\s+shard: ", suite)) == 1
    parallel = workflow_job_text(path, "java-parallel")
    prepare = workflow_job_text(path, "prepare")
    for token in ("fail-fast: false", "shard: ${{ fromJSON(needs.prepare.outputs.indices) }}",
                  "JAVA_TEST_SHARD_COUNT: ${{ needs.prepare.outputs.count }}",
                  "JAVA_TEST_SHARD_INDEX: ${{ matrix.shard }}"):
        bounded = bounded and token in parallel
    for token in ("count: ${{ steps.plan.outputs.count }}", "indices: ${{ steps.plan.outputs.indices }}",
                  "tools/ci_java_test_shards.py outputs", '>> "$GITHUB_OUTPUT"'):
        bounded = bounded and token in prepare
    if not bounded:
        return "<drift:distributed.workers>"
    return CI_WORKERS_EXPECTED if scoped else CI_WORKERS_LEGACY_EXPECTED


CI_WORKERS_EXPECTED = ("Java 4 shards; Protos core 2 shards, libraries 6 shards, "
                       "individual library 4 shards; Java=2 Protos=2")
# Historical unscoped fixture contract only; it never satisfies the audited
# scoped workflow row, which compares against CI_WORKERS_EXPECTED.
CI_WORKERS_LEGACY_EXPECTED = "Java 4 shards; Protos 4 shards; Java=2 Protos=2"
MAVEN_CACHE_ACTION = "./.github/actions/maven-cache-restore"
MAVEN_CACHE_SAVE_JOB = "prepare"
MAVEN_CACHE_EXPECTED = "shared restore; computed key; explicit prepare save"
MAVEN_CACHE_KEY_REF = "${{ steps.maven-cache.outputs.cache-key }}"


def workflow_step_blocks(text):
    # Split a job body into its step blocks (six-space "- " list items).
    return re.split(r"(?m)^      - ", text)[1:]


def continue_on_error_confined(text):
    # Failure tolerance is permitted only on explicit Maven cache save steps;
    # job-level and validation/aggregation tolerance stay forbidden.
    steps = []  # type: List[List[str]]
    for line in text.splitlines():
        if line.startswith("      - "):
            steps.append([line])
        elif line.startswith("      ") and steps:
            steps[-1].append(line)
        else:
            if "continue-on-error" in line:
                return False
            steps.append([])
    for step in steps:
        body = "\n".join(step)
        tolerances = re.findall(r"(?m)^\s*-?\s*continue-on-error:\s*(.*?)\s*$", body)
        if not tolerances:
            continue
        if tolerances != ["true"]:
            return False
        if not re.search(r"(?m)^\s*uses: actions/cache/save@v6\s*$", body):
            return False
        if re.search(r"(?m)^\s*-?\s*run:", body):
            return False
    return True


def maven_cache_action_contract(root):
    # type: (Path) -> bool
    path = root / ".github" / "actions" / "maven-cache-restore" / "action.yml"
    if not path.is_file():
        return False
    text = path.read_text(encoding="utf-8")
    valid = bool(re.search(r"(?m)^  using: composite\s*$", text))
    valid = valid and "hashFiles(" not in text and not re.search(r"actions/cache@", text)
    restores = re.findall(r"(?m)^\s*uses: (actions/cache/restore@\S+)\s*$", text)
    valid = valid and restores == ["actions/cache/restore@v6"]
    valid = valid and "actions/cache/save@" not in text
    valid = valid and bool(re.search(r"(?m)^\s*path: /root/\.m2/repository\s*$", text))
    valid = valid and bool(re.search(
        r"(?m)^\s*key: " + re.escape("${{ steps.key.outputs.key }}") + r"\s*$", text))
    valid = valid and bool(re.search(
        r"(?m)^\s*restore-keys: \|\n\s*" + re.escape("${{ runner.os }}-maven-v4-")
        + r"\n\s*" + re.escape("${{ runner.os }}-maven-") + r"\s*$", text))
    for token in ("import hashlib", "hashlib.sha256", "ls-files", "missing root pom.xml",
                  "value: ${{ steps.key.outputs.key }}", "value: ${{ steps.restore.outputs.cache-hit }}"):
        valid = valid and token in text
    valid = valid and bool(re.search(r"(?m)^  cache-key:\s*$", text))
    valid = valid and bool(re.search(r"(?m)^  cache-hit:\s*$", text))
    valid = valid and bool(re.search(r"(?m)^  prepared-maven-flags:\s*$", text))
    # An exact hit is usable offline only under the prepared cache schema.
    for token in (
            'key = "%s-maven-v4-%s" % (runner_os, digest.hexdigest())',
            "value: ${{ steps.report.outputs.prepared-maven-flags }}",
            "id: report",
            'flags="-Dmaven.repo.local=/root/.m2/repository"',
            'if [ "$RESTORE_OUTCOME" = "success" ] && [ "$CACHE_HIT" = "true" ]; then',
            'flags="$flags -o"',
            r"""printf 'prepared-maven-flags=%s\n' "$flags" >> "$GITHUB_OUTPUT" """.rstrip()):
        valid = valid and token in text
    key_step = text.find("id: key")
    restore_step = text.find("uses: actions/cache/restore@")
    valid = valid and 0 <= key_step < restore_step
    return valid


PREPARED_MAVEN_FLAGS = "${{ steps.maven-cache.outputs.prepared-maven-flags }}"
OFFLINE_MAVEN_FLAGS = '"-o -Dmaven.repo.local=/root/.m2/repository"'
MAVEN_RESOLVE_CONDITION = (
    "steps.maven-cache.outputs.cache-hit != 'true' || "
    "steps.maven-cache.outputs.restore-outcome != 'success'"
)


def prepared_maven_contract(blocks, job_id):
    """Require provider preparation before save and prepared consumer flags."""
    targets = {
        "prepare": ("prepare-java-ci",),
        "java-parallel": ("test-java-parallel",),
        "java-serial": ("test-java-serial",),
        "compilerability": ("check-static", "test-native-tls-quick"),
        "native-image": ("build-native-ci",),
    }

    def steps_for(target):
        return [
            i for i, block in enumerate(blocks)
            if re.search(
                r"(?m)^\s*(?:run:\s*)?make\s+"
                + re.escape(target) + r"(?:\s|$)", block)
        ]

    def fields(block, key):
        return re.findall(
            r"(?m)^\s*" + re.escape(key) + r": (.+?)\s*$", block)

    indices = []
    for target in targets.get(job_id, ()):
        selected = steps_for(target)
        if len(selected) != 1:
            return False
        index = selected[0]
        block = blocks[index]
        if fields(block, "MVN_FLAGS") != [PREPARED_MAVEN_FLAGS]:
            return False
        if fields(block, "if"):
            return False
        indices.append(index)

    if job_id != "prepare":
        return indices == sorted(indices)

    previous = indices[0]
    for target in ("prepare-java-test-dependencies",
                   "prepare-native-maven-dependencies"):
        probes = steps_for(target)
        if len(probes) != 2:
            return False

        resolve, verify = probes
        if not previous < resolve < verify:
            return False

        if fields(blocks[resolve], "if") != [MAVEN_RESOLVE_CONDITION]:
            return False
        if fields(blocks[resolve], "MVN_FLAGS") != [PREPARED_MAVEN_FLAGS]:
            return False
        if fields(blocks[verify], "if"):
            return False
        if fields(blocks[verify], "MVN_FLAGS") != [OFFLINE_MAVEN_FLAGS]:
            return False
        if not re.search(
                r"(?m)^\s*make " + re.escape(target) + r"\s*$",
                blocks[verify]):
            return False
        previous = verify
    return True


def workflow_job_maven_cache_contract(path, job_id):
    text = workflow_job_text(path, job_id)
    blocks = workflow_step_blocks(text)
    valid = "hashFiles(" not in text and not re.search(r"actions/cache@", text)
    valid = valid and "actions/cache/restore@" not in text

    if job_id not in CI_MAVEN_JOBS:
        valid = valid and job_id in CI_CONTAINER_JOBS
        valid = valid and MAVEN_CACHE_ACTION not in text
        valid = valid and "actions/cache/save@" not in text
        valid = valid and "MVN_FLAGS:" not in text
        valid = valid and "maven-cache.outputs." not in text
        return (
            MAVEN_CACHE_EXPECTED if valid
            else "<drift:%s.maven_cache>" % job_id
        )

    restores = [i for i, block in enumerate(blocks)
                if re.search(r"(?m)^\s*uses: " + re.escape(MAVEN_CACHE_ACTION) + r"\s*$", block)]
    valid = valid and len(restores) == 1
    if valid:
        restore = blocks[restores[0]]
        valid = bool(re.search(r"(?m)^\s*id: maven-cache\s*$", restore))
        # The key is computed by the restore action before any validation.
        makes = [i for i, block in enumerate(blocks) if re.search(r"(?m)\bmake\s+[a-zA-Z0-9_-]+", block)]
        valid = valid and all(restores[0] < i for i in makes)
        saves = [i for i, block in enumerate(blocks) if "actions/cache/save@" in block]
        if job_id == MAVEN_CACHE_SAVE_JOB:
            valid = valid and len(saves) == 1
            if valid:
                save = blocks[saves[0]]
                valid = bool(re.search(r"(?m)^\s*uses: actions/cache/save@v6\s*$", save))
                valid = valid and bool(re.search(r"(?m)^\s*path: /root/\.m2/repository\s*$", save))
                keys = re.findall(r"(?m)^\s*key: (.+?)\s*$", save)
                valid = valid and keys == [MAVEN_CACHE_KEY_REF]
                valid = valid and bool(re.search(
                    r"(?m)^\s*if: success\(\) && steps\.maven-cache\.outputs\.cache-hit != 'true'\s*$", save))
                valid = valid and bool(re.search(r"(?m)^\s*continue-on-error: true\s*$", save))
                valid = valid and all(i < saves[0] for i in makes)
        else:
            valid = valid and not saves
    if job_id in CI_MAVEN_JOBS and job_id != "prepare":
        valid = valid and re.findall(
            r"(?m)^    needs: (.+?)\s*$", text) == ["prepare"]
    valid = valid and prepared_maven_contract(blocks, job_id)
    return MAVEN_CACHE_EXPECTED if valid else "<drift:%s.maven_cache>" % job_id


DIAGNOSTIC_LANES = ("cache", "prepare", "compilerability", "java-shard", "java-serial",
                    "protos-suite", "protos-foreign", "native-image", "http-root-failure")
DIAGNOSTIC_EXPECTED = "isolated manual/ci-validation diagnostics"
DIAGNOSTIC_BRANCHES = ("ci-validation", "ci-validation-http", "ci-validation-java-2")
DIAGNOSTIC_PUSH_SELECTIONS = {
    "ci-validation": {"LANE": "cache", "SHARD": "1", "REPETITIONS": "1"},
    "ci-validation-http": {"LANE": "http-root-failure", "SHARD": "1", "REPETITIONS": "20"},
    "ci-validation-java-2": {"LANE": "java-shard", "SHARD": "2", "REPETITIONS": "1"},
}
DIAGNOSTIC_INPUT_KEYS = {"description", "type", "default", "options"}
DIAGNOSTIC_ROUNDTRIP_PATH = "target/ci-cache-roundtrip"
DIAGNOSTIC_ROUNDTRIP_KEY = "${{ steps.cache-roundtrip-key.outputs.key }}"
DIAGNOSTIC_SELECTION_CASES = (
    'case "$LANE" in',
    "            " + "|".join(DIAGNOSTIC_LANES) + ") ;;",
    'case "$SHARD" in',
    "            1|2|3|4) ;;",
    'case "$REPETITIONS" in',
    "            1|5|10|20) ;;",
)


def line_indent(line):
    # type: (str) -> int
    return len(line) - len(line.lstrip(" "))


def yaml_block(lines, key, indent):
    # Lines strictly inside the mapping entry `key:` at exactly `indent`.
    # The block ends at the first content line indented at or above the
    # header, so later sibling sections are never consumed.
    if lines is None:
        return None
    header = " " * indent + key + ":"
    for index, line in enumerate(lines):
        if line.rstrip() != header:
            continue
        body = []
        for following in lines[index + 1:]:
            stripped = following.strip()
            if stripped and not stripped.startswith("#") and line_indent(following) <= indent:
                break
            body.append(following)
        return body
    return None


def yaml_content(lines):
    # type: (List[str]) -> List[str]
    return [line for line in lines if line.strip() and not line.strip().startswith("#")]


def yaml_keys(lines, indent):
    # Direct child keys at exactly `indent`, in order.
    if lines is None:
        return None
    return [m.group(1) for m in (re.match(r"^ {%d}([A-Za-z0-9_-]+):" % indent, line) for line in lines)
            if m and line_indent(m.group(0)) == indent]


def yaml_scalars(lines, indent):
    # A flat mapping block: every content line must be `key: value` at indent.
    if lines is None:
        return None
    result = {}  # type: Dict[str, str]
    for line in yaml_content(lines):
        match = re.match(r"^ {%d}([A-Za-z0-9_-]+): (.+?)\s*$" % indent, line)
        if not match or line_indent(line) != indent:
            return None
        result[match.group(1)] = match.group(2)
    return result


def yaml_list(lines, indent):
    # A flat sequence block: every content line must be `- item` at indent.
    if lines is None:
        return None
    items = []
    for line in yaml_content(lines):
        match = re.match(r"^ {%d}- (.+?)\s*$" % indent, line)
        if not match or line_indent(line) != indent:
            return None
        items.append(match.group(1).strip('"').strip("'"))
    return items


def workflow_push_branches(text):
    # type: (str) -> object
    push = yaml_block(yaml_block(text.splitlines(), "on", 0), "push", 2)
    if push is None or yaml_keys(push, 4) != ["branches"]:
        return None
    return yaml_list(yaml_block(push, "branches", 4), 6)


def workflow_permissions(text):
    # type: (str) -> object
    return yaml_scalars(yaml_block(text.splitlines(), "permissions", 0), 2)


def workflow_dispatch_inputs(text):
    # type: (str) -> object
    dispatch = yaml_block(yaml_block(text.splitlines(), "on", 0), "workflow_dispatch", 2)
    return yaml_block(dispatch, "inputs", 4)


def workflow_choice_options(text, name):
    # type: (str, str) -> List[str]
    options = yaml_list(yaml_block(yaml_block(workflow_dispatch_inputs(text), name, 6), "options", 8), 10)
    return options or []


def diagnostic_selection(text, event_name, ref_name):
    # Evaluate the fixed LANE/SHARD/REPETITIONS selection expressions for an
    # event. Only `cond && 'literal' || ...` chains over event_name/ref_name
    # and the three declared inputs are understood; anything else is None.
    env = yaml_scalars(yaml_block(text.splitlines(), "env", 0), 2)
    if env is None:
        return None
    selection = {}  # type: Dict[str, str]
    for name in ("LANE", "SHARD", "REPETITIONS"):
        match = re.match(r"^\$\{\{ (.+) \}\}$", env.get(name, ""))
        if not match:
            return None
        chosen = None
        for term in match.group(1).split(" || "):
            parts = term.split(" && ")
            holds = True
            for condition in parts[:-1]:
                cond = re.match(r"^github\.(event_name|ref_name) == '([^']+)'$", condition)
                if not cond:
                    return None
                actual = event_name if cond.group(1) == "event_name" else ref_name
                holds = holds and actual == cond.group(2)
            value = parts[-1]
            literal = re.match(r"^'([^']*)'$", value)
            source = re.match(r"^inputs\.(lane|shard|repetitions)$", value)
            if not literal and not source:
                return None
            if holds and chosen is None:
                chosen = literal.group(1) if literal else "<input:%s>" % source.group(1)
        if chosen is None:
            return None
        selection[name] = chosen
    return selection


def workflow_steps(lines):
    # Split a steps block into step texts (six-space "- " list items).
    steps = []  # type: List[str]
    for line in lines or []:
        if line.startswith("      - "):
            steps.append(line + "\n")
        elif steps:
            steps[-1] += line + "\n"
    return steps


def step_field(step, key):
    # type: (str, str) -> List[str]
    return re.findall(r"(?m)^ {6,10}(?:- )?%s: (.+?)\s*$" % re.escape(key), step)


def diagnostics_workflow_contract(root, expected_image):
    # type: (Path, str) -> str
    path = root / ".github" / "workflows" / "ci-diagnostics.yml"
    if not path.is_file():
        return "<missing:ci-diagnostics.yml>"
    text = path.read_text(encoding="utf-8")
    lines = text.splitlines()
    jobs = yaml_block(lines, "jobs", 0) or []
    job = yaml_block(jobs, "diagnose", 2)
    steps = workflow_steps(yaml_block(job, "steps", 4))
    env = yaml_scalars(yaml_block(lines, "env", 0), 2) or {}
    checks = []  # type: List[Tuple[str, bool]]

    on = yaml_block(lines, "on", 0)
    checks.append(("triggers", bool(re.search(r"(?m)^name: CI Diagnostics\s*$", text))
                   and yaml_keys(on, 2) == ["push", "workflow_dispatch"]
                   and "pull_request" not in text))
    checks.append(("branches", workflow_push_branches(text) == list(DIAGNOSTIC_BRANCHES)))

    inputs = workflow_dispatch_inputs(text)
    declared = yaml_keys(inputs, 6) == ["lane", "shard", "repetitions"]
    for name in ("lane", "shard", "repetitions"):
        block = yaml_block(inputs, name, 6)
        declared = declared and block is not None and set(yaml_keys(block, 8)) <= DIAGNOSTIC_INPUT_KEYS
        declared = declared and any(line.strip() == "type: choice" and line_indent(line) == 8
                                    for line in block or [])
    checks.append(("inputs.declaration", declared))
    checks.append(("inputs.choices",
                   workflow_choice_options(text, "lane") == list(DIAGNOSTIC_LANES)
                   and workflow_choice_options(text, "shard") == ["1", "2", "3", "4"]
                   and workflow_choice_options(text, "repetitions") == ["1", "5", "10", "20"]))

    mapping = all(diagnostic_selection(text, "push", branch) == expected
                  for branch, expected in DIAGNOSTIC_PUSH_SELECTIONS.items())
    for other in ("main", "ci-validation-other", "feature"):
        selected = diagnostic_selection(text, "push", other)
        mapping = mapping and selected is not None and selected["LANE"] == "invalid"
    mapping = mapping and diagnostic_selection(text, "workflow_dispatch", "main") == {
        "LANE": "<input:lane>", "SHARD": "<input:shard>", "REPETITIONS": "<input:repetitions>"}
    checks.append(("push_lanes", mapping))

    first = steps[0] if steps else ""
    validation = "- name: Validate diagnostic selection\n" in first
    validation = validation and all(case in first for case in DIAGNOSTIC_SELECTION_CASES)
    validation = validation and first.count("; false ;;") == 3 and "uses:" not in first
    checks.append(("input_validation", validation))

    images = re.findall(r"(?m)^[ \t]+image: ([^\n#]+)$", text)
    checks.append(("image", bool(images) and all(image.strip() == expected_image for image in images)))
    checks.append(("permissions", workflow_permissions(text) == {"contents": "read", "packages": "read"}
                   and not re.search(r"(?m)^[ \t]+permissions:", text) and ": write" not in text))
    checks.append(("runner", re.findall(r"(?m)^[ \t]+runs-on: (.+?)[ \t]*$", text) == ["ubuntu-latest"]))
    checks.append(("workers", all(env.get(name) == '"%s"' % value for name, value in
                                  (("JAVA_TEST_SHARD_COUNT", "4"), ("JAVA_TEST_JOBS", "2"),
                                   ("PROTOS_TEST_JOBS", "2")))
                   and not re.search(r"(?m)^ {6,}(JAVA_TEST_JOBS|PROTOS_TEST_JOBS):", text)))
    checks.append(("concurrency", yaml_scalars(yaml_block(lines, "concurrency", 0), 2) == {
        "group": "ci-diagnostics-${{ github.ref }}", "cancel-in-progress": "true"}))

    def find(predicate):
        found = [i for i, step in enumerate(steps) if predicate(step)]
        return found[0] if len(found) == 1 else None

    def uses(step, action):
        return step_field(step, "uses") == [action]

    restore = find(lambda s: uses(s, MAVEN_CACHE_ACTION))
    maven_save = find(lambda s: uses(s, "actions/cache/save@v6")
                      and step_field(s, "path") == ["/root/.m2/repository"])
    builds = [i for i, s in enumerate(steps) if re.search(r"\b(?:make|mvn)\s+\S", s)]
    lifecycle = restore is not None and step_field(steps[restore], "id") == ["maven-cache"]
    lifecycle = lifecycle and all(restore < i for i in builds)
    lifecycle = lifecycle and maven_save is not None
    lifecycle = lifecycle and step_field(steps[maven_save], "key") == ["diagnostic-" + MAVEN_CACHE_KEY_REF]
    lifecycle = lifecycle and "hashFiles(" not in text and not re.search(r"actions/cache@", text)
    lifecycle = lifecycle and all(step_field(s, "path") in (["/root/.m2/repository"], [DIAGNOSTIC_ROUNDTRIP_PATH])
                                  for s in steps if re.search(r"actions/cache/(?:save|restore)@", s))
    checks.append(("cache_lifecycle", lifecycle))

    marker = find(lambda s: step_field(s, "id") == ["cache-roundtrip-key"])
    rt_save = find(lambda s: uses(s, "actions/cache/save@v6")
                   and step_field(s, "path") == [DIAGNOSTIC_ROUNDTRIP_PATH])
    removal = find(lambda s: "rm -rf " + DIAGNOSTIC_ROUNDTRIP_PATH in s)
    rt_restore = find(lambda s: uses(s, "actions/cache/restore@v6")
                      and step_field(s, "path") == [DIAGNOSTIC_ROUNDTRIP_PATH])
    verify = find(lambda s: "- name: Verify cache round-trip marker\n" in s)
    order = [marker, rt_save, removal, rt_restore, verify]
    roundtrip = None not in order and order == sorted(order) and maven_save is not None and maven_save < marker
    if roundtrip:
        roundtrip = all(token in steps[marker] for token in (
            "MAVEN_CACHE_KEY: " + MAVEN_CACHE_KEY_REF,
            'key="protos-ci-diagnostic-roundtrip-${MAVEN_CACHE_KEY}-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"',
            DIAGNOSTIC_ROUNDTRIP_PATH + "/marker.txt"))
        roundtrip = roundtrip and step_field(steps[rt_save], "key") == [DIAGNOSTIC_ROUNDTRIP_KEY]
        roundtrip = roundtrip and step_field(steps[rt_restore], "key") == [DIAGNOSTIC_ROUNDTRIP_KEY]
        roundtrip = roundtrip and step_field(steps[rt_restore], "fail-on-cache-miss") == ["true"]
        roundtrip = roundtrip and "restore-keys" not in steps[rt_restore]
        roundtrip = roundtrip and step_field(steps[rt_restore], "id") == ["cache-roundtrip-restore"]
        roundtrip = roundtrip and all(token in steps[verify] for token in (
            "ROUNDTRIP_HIT: ${{ steps.cache-roundtrip-restore.outputs.cache-hit }}",
            '[ "$ROUNDTRIP_HIT" = "true" ]',
            '[ "$(cat %s/marker.txt)" = "$EXPECTED_MARKER" ]' % DIAGNOSTIC_ROUNDTRIP_PATH))
    checks.append(("cache_roundtrip", bool(roundtrip)))

    compile_step = find(lambda s: "mvn -B test-compile" in s)
    http = find(lambda s: "surefire:test@default-test" in s)
    http_valid = compile_step is not None and http is not None and compile_step < http
    if http_valid:
        http_valid = all(token in steps[http] for token in (
            "HTTP_TEST_CLASS: ProtosHttpHostFactoryIntegrationTest",
            "HTTP_TEST_METHOD: rootActorFailureTerminatesTheProcessAndRetiresEveryWorker",
            '"-Dtest=$HTTP_TEST_CLASS#$HTTP_TEST_METHOD"',
            "-Dsurefire.rerunFailingTestsCount=0",
            '"-Dprotos.surefire.reports=$reports/run-$run"',
            "status=97",
            'first_failure=$run',
            '[ "$failures" -eq 0 ]'))
        http_valid = http_valid and steps[http].count("surefire:test@") == 1
    checks.append(("http_execution", bool(http_valid)))
    checks.append(("java_shard", find(lambda s: (
        'make test-java-parallel JAVA_TEST_SHARD_COUNT=4 JAVA_TEST_SHARD_INDEX="$SHARD" JAVA_TEST_JOBS=2' in s
        and "if: env.LANE == 'java-shard'" in s)) is not None))

    isolation = yaml_keys(jobs, 2) == ["diagnose"]
    isolation = isolation and not re.search(r"(?<![A-Za-z0-9_])ci_validation_aggregate\.py", text)
    for token in ("aggregate-", "java-evidence-", "java-plan-${{", "protos-evidence-",
                  "protos-plan-${{", "ci_protos_test_shards",
                  "releases", "git push", "git commit", "gh release", "contents: write"):
        isolation = isolation and token not in text
    isolation = isolation and not re.search(r"\$\{\{\s*inputs\.", "\n".join(jobs))
    checks.append(("isolation", isolation))

    checks.append(("failure_suppression", "continue-on-error" not in text
                   and not re.search(r"\|\|\s*(?:true|:)\s*$|set \+[eo]", text, flags=re.MULTILINE)
                   and yaml_scalars(yaml_block(yaml_block(lines, "defaults", 0), "run", 2), 4)
                   == {"shell": "bash"}))

    uploads = [s for s in steps if uses(s, "actions/upload-artifact@v4")]
    names = [n for s in uploads for n in step_field(s, "name") if not s.startswith("      - name: " + n)]
    checks.append(("artifacts", bool(uploads) and len(names) == len(uploads)
                   and all(n.startswith("ci-diagnostics-${{ env.LANE }}") and n.endswith("-${{ github.sha }}")
                           for n in names)))

    failed = [name for name, ok in checks if not ok]
    return DIAGNOSTIC_EXPECTED if not failed else "<drift:ci.diagnostics:%s>" % ",".join(failed)


def audit_bindings(root, contract):
    # type: (Path, Dict[str, object]) -> List[Tuple[str, str, str]]
    graal = contract["graalvm"]
    bytecode = str(contract["java"]["bytecode_release"])
    components = str(contract["graal_components"]["version"])
    feature = str(graal["jdk_feature"])
    jdk_version = str(graal["jdk_version"])

    rows = []  # type: List[Tuple[str, str, str]]

    pom = root / "pom.xml"
    rows.append(("pom.bytecode", bytecode, xml_property(pom, "maven.compiler.release")))
    rows.append(("pom.graal_components", components, xml_property(pom, "graalvm.version")))
    pom_text = read_text(pom)
    rows.append(("pom.shade_multi_release", "present", "present" if "<Multi-Release>true</Multi-Release>" in pom_text else "missing"))
    rows.append(("pom.shade_services", "present", "present" if "org.apache.maven.plugins.shade.resource.ServicesResourceTransformer" in pom_text else "missing"))
    shade_signature_filter = all(token in pom_text for token in ("<exclude>META-INF/*.SF</exclude>", "<exclude>META-INF/*.DSA</exclude>", "<exclude>META-INF/*.RSA</exclude>"))
    rows.append(("pom.shade_signature_filter", "present", "present" if shade_signature_filter else "missing"))

    canonical_roots = direct_graal_runtime_roots(pom)
    dependency_plugin_version, projected_roots = dependency_plugin_projection(pom)
    rows.append((
        "pom.runtime_plane.graph_roots",
        ",".join(canonical_roots),
        ",".join(projected_roots),
    ))
    rows.append((
        "pom.runtime_plane.dependency_plugin",
        "3.11.0",
        dependency_plugin_version,
    ))
    rows.append((
        "pom.runtime_plane.shade_externalization",
        "present",
        "present" if "<exclude>org.graalvm.*:*</exclude>" in pom_text else "missing",
    ))

    docker = read_text(root / ".devcontainer" / "Dockerfile")
    rows.append((
        "devcontainer.image",
        str(graal["container_image"]),
        first_match(docker, r"^FROM[ \t]+([^ \t\n]+)", "FROM"),
    ))
    docker_maven_provisioning, docker_maven_repository_scope = docker_maven_bindings(
        docker
    )
    rows.append((
        "devcontainer.maven_provisioning",
        MAVEN_PROVISIONING_MODEL,
        docker_maven_provisioning,
    ))
    rows.append((
        "devcontainer.maven_repository_scope",
        MAVEN_REPOSITORY_SCOPE,
        docker_maven_repository_scope,
    ))

    docker_java_path = (
        "JAVA_HOME-first"
        if 'ENV PATH="${JAVA_HOME}/bin:${PATH}"' in docker
        else "missing"
    )
    rows.append(("devcontainer.java_path", "JAVA_HOME-first", docker_java_path))

    ci_workflow = root / ".github" / "workflows" / "tests.yml"
    validation_workflow = ci_workflow.with_name(VALIDATION_WORKFLOW)
    images = [
        workflow_job_container_image(validation_workflow, name)
        for name in CI_CONTAINER_JOBS
    ]
    expected_image = str(contract["ci"]["image"])
    rows.append(("ci.tests.container", expected_image,
                 expected_image if all(image == expected_image for image in images) else " | ".join(images)))
    command = workflow_job_test_command(ci_workflow, "aggregate")
    if command == "distributed validation gates" and not download_retry_action_contract(root):
        command = "<drift:download-artifact-retry.action>"
    if command == "distributed validation gates" and not interop_download_contract(root):
        command = "<drift:interop.download>"
    rows.append(("ci.tests.command", "distributed validation gates", command))
    rows.append(("ci.tests.workers", CI_WORKERS_EXPECTED,
                 workflow_job_test_workers(validation_workflow, "java-parallel")))
    caches = [
        workflow_job_maven_cache_contract(validation_workflow, name)
        for name in CI_CONTAINER_JOBS
    ]
    if not maven_cache_action_contract(root):
        caches.append("<drift:maven-cache-restore.action>")
    rows.append(("ci.tests.maven_cache", MAVEN_CACHE_EXPECTED,
                 MAVEN_CACHE_EXPECTED if all(cache == MAVEN_CACHE_EXPECTED for cache in caches)
                 else " | ".join(cache for cache in caches if cache != MAVEN_CACHE_EXPECTED)))
    rows.append(("ci.diagnostics.contract", DIAGNOSTIC_EXPECTED,
                 diagnostics_workflow_contract(root, expected_image)))
    rows.append((
        "dist.runtime_pom_absent",
        "absent",
        "absent" if not (root / "dist" / "runtime-pom.xml").exists() else "present",
    ))

    builder = read_text(root / "dist" / "build_portable.py")
    builder_projection = (
        "present"
        if 'source_runtime_dir = root / "target" / "runtime"' in builder
        and "runtime-pom.xml" not in builder
        and '"runtime_authority=pom.xml"' in builder
        else "missing"
    )
    rows.append((
        "dist.builder.canonical_runtime_projection",
        "present",
        builder_projection,
    ))
    rows.append((
        "dist.builder.java_feature",
        feature,
        first_match(builder, r'^SUPPORTED_JAVA_FEATURE[ \t]*=[ \t]*[\"\']([^\"\']+)', "SUPPORTED_JAVA_FEATURE"),
    ))
    rows.append((
        "dist.builder.java_version",
        jdk_version,
        first_match(builder, r'^SUPPORTED_JAVA_VERSION[ \t]*=[ \t]*[\"\']([^\"\']+)', "SUPPORTED_JAVA_VERSION"),
    ))
    rows.append((
        "dist.builder.graalvm_release",
        str(graal["release"]),
        first_match(builder, r'^SUPPORTED_GRAALVM_RELEASE[ \t]*=[ \t]*[\"\']([^\"\']+)', "SUPPORTED_GRAALVM_RELEASE"),
    ))
    rows.append((
        "dist.builder.graal_components",
        components,
        first_match(builder, r'^EXPECTED_TRUFFLE_VERSION[ \t]*=[ \t]*[\"\']([^\"\']+)', "EXPECTED_TRUFFLE_VERSION"),
    ))

    smoke = read_text(root / "dist" / "smoke" / "smoke_optimizing_runtime.sh")
    rows.append((
        "dist.smoke.java_bytecode",
        bytecode,
        first_match(
            smoke,
            r"^EXPECTED_BYTECODE_RELEASE=([0-9]+)",
            "EXPECTED_BYTECODE_RELEASE",
        ),
    ))
    rows.append((
        "dist.smoke.java_feature",
        feature,
        first_match(smoke, r"^EXPECTED_FEATURE=([^ \t\n]+)", "EXPECTED_FEATURE"),
    ))
    rows.append((
        "dist.smoke.java_version",
        jdk_version,
        first_match(smoke, r"^EXPECTED_JAVA_VERSION=([^ \t\n]+)", "EXPECTED_JAVA_VERSION"),
    ))
    rows.append((
        "dist.smoke.graal_components",
        components,
        first_match(smoke, r"^EXPECTED_TRUFFLE_VERSION=([^ \t\n]+)", "EXPECTED_TRUFFLE_VERSION"),
    ))

    launcher = read_text(root / "bin" / "protos")
    launcher_version_gate = (
        "present"
        if "s/^java_version=//p" in launcher
        and '[ "$actual_version" = "$expected_version" ] || supported=0' in launcher
        else "missing"
    )
    rows.append(("dist.launcher.java_version_gate", "present", launcher_version_gate))
    return rows


def print_contract(contract):
    graal = contract["graalvm"]
    print("TOOLCHAIN_SCHEMA: %s" % contract["schema"])
    print("JAVA_BYTECODE_RELEASE: %s" % contract["java"]["bytecode_release"])
    print("PRIMARY_GRAALVM_RELEASE: %s" % graal["release"])
    print("PRIMARY_JDK_FEATURE: %s" % graal["jdk_feature"])
    print("PRIMARY_JDK_VERSION: %s" % graal["jdk_version"])
    print("PRIMARY_CONTAINER_IMAGE: %s" % graal["container_image"])
    print("GRAAL_COMPONENTS_VERSION: %s" % contract["graal_components"]["version"])
    print("MAVEN_MINIMUM_VERSION: %s" % contract["maven"]["minimum_version"])
    print("MAVEN_SUPPORTED_MAJOR: %s" % contract["maven"]["supported_major"])
    print("MAVEN_EXACT_VERSION_REQUIRED: NO")
    print("MAVEN_RUNTIME_VALIDATION_MODE: runtime")
    print("CI_IMAGE: %s" % contract["ci"]["image"])
    print("TOOLCHAIN_CONTRACT: PASS")


def main(argv=None):
    parser = argparse.ArgumentParser(description="Verify the repository-owned Protos toolchain contract and static bindings.")
    parser.add_argument("--root", default=None, help="repository root; defaults to parent of tools/")
    parser.add_argument(
        "--mode",
        choices=("contract", "report", "check", "runtime"),
        default="check",
    )
    parser.add_argument("--scope", choices=("all", "development"), default="all")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve() if args.root else Path(__file__).resolve().parents[1]
    try:
        contract = load_contract(root)
        print_contract(contract)
        if args.mode == "contract":
            return 0

        if args.mode == "runtime":
            rows = audit_runtime_environment(contract)
        else:
            rows = audit_bindings(
                root,
                contract,
            )
            if args.scope == "development":
                rows = [row for row in rows if row[0] in DEVELOPMENT_BINDINGS]
    except (ToolchainError, ET.ParseError, OSError) as exc:
        print("TOOLCHAIN_ERROR: %s" % exc, file=sys.stderr)
        return 2

    drift = []
    for name, expected, actual in rows:
        status = "PASS" if expected == actual else "DRIFT"
        print("TOOLCHAIN_BINDING: %s status=%s expected=%s actual=%s" % (name, status, expected, actual))
        if status == "DRIFT":
            drift.append(name)

    if drift:
        print("TOOLCHAIN_DRIFT_COUNT: %d" % len(drift))
        print("TOOLCHAIN_DRIFT: %s" % ",".join(drift))
        if args.mode == "check":
            return 1
    else:
        print("TOOLCHAIN_DRIFT_COUNT: 0")
        print("TOOLCHAIN_BINDINGS: PASS")
        if args.mode == "runtime":
            print("MAVEN_RUNTIME_VALIDATION: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
