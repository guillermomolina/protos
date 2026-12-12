# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/guillermomolina/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""Dry-run (make -n) inspection of the prepared-artifact Make traversals.

Never runs Maven, the Protos launcher or product tests: every command is
printed by GNU Make and only recursive Make invocations execute, also in
dry-run mode.
"""

import os
from pathlib import Path
import re
import subprocess
import unittest

REPOSITORY = Path(__file__).resolve().parents[2]
MVN = "PROTOS_DRY_RUN_MVN"
LIFECYCLE_PHASES = frozenset((
    "validate", "initialize", "generate-sources", "process-sources",
    "generate-resources", "process-resources", "compile", "process-classes",
    "generate-test-sources", "process-test-sources", "generate-test-resources",
    "process-test-resources", "test-compile", "process-test-classes", "test",
    "prepare-package", "package", "pre-integration-test", "integration-test",
    "post-integration-test", "verify", "install", "deploy", "clean",
))
PREPARED_NATIVE_GOALS = [
    "antrun:run@stage-native-image-classes",
    "antrun:run@prepare-native-image-init-args",
    "native:compile-no-fork@build-stage1-native",
]
SUREFIRE_GOAL = "surefire:test@default-test"
SMOKE_REPORTS = "target/java-test-reports/local-smoke"
CORE_SUITE = ("test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=core "
              "PROTOS_TEST_SHARD_COUNT=1 PROTOS_TEST_SHARD_INDEX=1")
# Any Make or environment variable the caller could use to claim readiness.
_INHERITED = re.compile(r"\A(?:MAKE|MFLAGS|PROTOS_|JAVA_TEST_|MVN|GITHUB_ACTIONS)")


def dry_run(target, *assignments):
    """Return the joined dry-run transcript of one target."""
    environment = {key: value for key, value in os.environ.items()
                   if not _INHERITED.match(key)}
    completed = subprocess.run(
        ["make", "--no-print-directory", "-n", target, "MVN=" + MVN, *assignments],
        cwd=REPOSITORY, env=environment, capture_output=True, text=True,
        check=False, timeout=120,
    )
    if completed.returncode != 0:
        raise AssertionError("make -n %s failed: %s" % (target, completed.stderr))
    return completed.stdout.replace("\\\n", " ")


def maven_commands(transcript):
    """Every Maven argument list, including the quoted Native gate commands."""
    commands = []
    for match in re.finditer(re.escape(MVN) + r"((?:[ \t]+[^\s';&|]+)*)", transcript):
        commands.append(match.group(1).split())
    return commands


def lifecycle_phases(command):
    return [token for token in command
            if not token.startswith(("-", '"-')) and ":" not in token
            and token in LIFECYCLE_PHASES]


def lifecycle_commands(transcript):
    return [command for command in maven_commands(transcript)
            if lifecycle_phases(command)]


def position(transcript, needle, start=0):
    index = transcript.find(needle, start)
    if index < 0:
        raise AssertionError("missing %r in dry run" % needle)
    return index


def gate_command(transcript, option):
    match = re.search(r"--%s '([^']*)'" % option, transcript)
    if match is None:
        raise AssertionError("missing --%s" % option)
    return match.group(1).split()


class CheckAllTraversalTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.transcript = dry_run("check-all")

    def test_single_package_preparation(self):
        commands = lifecycle_commands(self.transcript)
        self.assertEqual([lifecycle_phases(c) for c in commands], [["package"]])
        self.assertIn("-DskipTests", commands[0])

    def test_native_analysis_reuses_the_preparation_with_its_profiles(self):
        strict = gate_command(self.transcript, "strict-command")
        graph = gate_command(self.transcript, "graph-command")
        self.assertEqual(strict, [MVN, "-Pnative,native-analysis", "-DskipTests",
                                  *PREPARED_NATIVE_GOALS])
        self.assertEqual(graph, [MVN, "-Pnative,native-analysis,native-analysis-graph",
                                 "-DskipTests", *PREPARED_NATIVE_GOALS])
        self.assertNotIn("native-ci-inventory", " ".join(strict + graph))

    def test_consumers_follow_the_preparation_in_order(self):
        package = position(self.transcript, MVN + "  package -DskipTests")
        native = position(self.transcript, "--strict-command", package)
        surefire = position(self.transcript, SUREFIRE_GOAL, native)
        suite = position(self.transcript, CORE_SUITE, surefire)
        position(self.transcript, "bin/protos test --jobs 8", suite)

    def test_no_second_preparation_after_check(self):
        surefire = position(self.transcript, SUREFIRE_GOAL)
        self.assertEqual(lifecycle_commands(self.transcript[surefire:]), [])
        self.assertNotIn("prepare-protos-tests", self.transcript)

    def test_smoke_selection_is_preserved(self):
        surefire = [c for c in maven_commands(self.transcript) if SUREFIRE_GOAL in c]
        self.assertEqual(len(surefire), 1)
        assert_smoke_selection(self, surefire[0])
        self.assertIn("rm -rf " + SMOKE_REPORTS, self.transcript)


def assert_smoke_selection(case, command):
    selectors = [t for t in command if t.startswith('"-Dtest=')]
    case.assertEqual(len(selectors), 1)
    case.assertIn("ProtosLexerTest#lexesExactlyTheSixReservedWords+", selectors[0])
    case.assertIn("ProtosArrayInteropTest#arrayExportsExactDenseIndexedState+", selectors[0])
    case.assertEqual(selectors[0].count("Test#"), 22)
    for flag in ("-Djunit.jupiter.execution.parallel.enabled=true",
                 "-Djunit.jupiter.execution.parallel.config.fixed.parallelism=6",
                 "-DfailIfNoTests=true",
                 "-Dsurefire.failIfNoSpecifiedTests=true",
                 "-Dprotos.surefire.reports=" + str(REPOSITORY / SMOKE_REPORTS)):
        case.assertIn(flag, command)


class StandaloneTraversalTests(unittest.TestCase):
    def test_test_smoke_prepares_once_then_consumes(self):
        transcript = dry_run("test-smoke")
        commands = lifecycle_commands(transcript)
        self.assertEqual([lifecycle_phases(c) for c in commands], [["package"]])
        package = position(transcript, MVN + "  package -DskipTests")
        surefire = position(transcript, SUREFIRE_GOAL, package)
        position(transcript, CORE_SUITE, surefire)
        assert_smoke_selection(
            self, [c for c in maven_commands(transcript) if SUREFIRE_GOAL in c][0])

    def test_test_java_smoke_keeps_its_own_preparation(self):
        transcript = dry_run("test-java-smoke")
        commands = maven_commands(transcript)
        self.assertEqual(len(commands), 1)
        self.assertEqual(lifecycle_phases(commands[0]), ["test"])
        self.assertNotIn(SUREFIRE_GOAL, transcript)
        assert_smoke_selection(self, commands[0])

    def test_native_runtime_compilation_keeps_its_preparation(self):
        transcript = dry_run("check-native-runtime-compilation")
        commands = lifecycle_commands(transcript)
        self.assertEqual([lifecycle_phases(c) for c in commands], [["package"]])
        package = position(transcript, MVN + "  package -DskipTests")
        position(transcript, "--strict-command", package)

    def test_ci_native_lane_keeps_its_goals(self):
        local = dry_run("build-native-ci")
        self.assertEqual(gate_command(local, "strict-command"),
                         [MVN, "-Pnative,native-ci-inventory", "-DskipTests", "package"])
        ci = dry_run("build-native-ci", "PROTOS_CI_JAVA_BUILD=1")
        self.assertEqual(gate_command(ci, "strict-command"),
                         [MVN, "-Pnative,native-ci-inventory", "-DskipTests",
                          *PREPARED_NATIVE_GOALS])
        self.assertIn("java_build.py verify", ci)


class CiArtifactTraversalTests(unittest.TestCase):
    def test_check_all_consumes_the_verified_ci_artifact(self):
        transcript = dry_run("check-all", "PROTOS_CI_JAVA_BUILD=1")
        self.assertEqual(lifecycle_commands(transcript), [])
        verify = position(transcript, "java_build.py verify")
        surefire = position(transcript, SUREFIRE_GOAL, verify)
        suite = position(transcript, "bin/protos test", surefire)
        position(transcript, "java_build.py verify", suite)


class NoPreparationBypassTests(unittest.TestCase):
    def test_no_public_readiness_parameter(self):
        makefile = (REPOSITORY / "Makefile").read_text(encoding="utf-8")
        overridable = re.findall(r"(?m)^([A-Z0-9_]+)\s*\?=", makefile)
        for name in overridable:
            self.assertIsNone(re.search(r"PREPARED|REUSE|SKIP_(?:BUILD|PACKAGE|PREPAR)", name),
                              name)

    def test_canned_consumer_is_only_used_after_a_preparation(self):
        makefile = (REPOSITORY / "Makefile").read_text(encoding="utf-8")
        users = re.findall(r"(?m)^([a-z-]+):[^\n]*\n((?:\t[^\n]*\n)+)", makefile)
        consumers = {target for target, recipe in users if "$(run-prepared-smoke)" in recipe}
        self.assertEqual(consumers, {"check-all", "test-smoke"})


if __name__ == "__main__":
    unittest.main()
