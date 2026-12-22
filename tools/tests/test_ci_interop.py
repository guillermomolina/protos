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

"""Offline interoperability contract regressions; no product execution."""

import argparse
import copy
from contextlib import ExitStack
import hashlib
import io
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_interop import artifacts as a
from ci_interop import java_build as j
from ci_interop import wayland as w
import test_external_foreign_providers as foreign

# GITHUB034: CI lanes export the validated revision; these tests model
# GITHUB_SHA explicitly, so the ambient lane value must not leak in.
__import__("os").environ.pop("PROTOS_VALIDATED_REVISION", None)

REVISION = "a" * 40


def manifest(profile, attempt=1):
    return dict(schema=a.ARTIFACT_SCHEMA, repository=a.REPOSITORY, revision=REVISION,
                implementationVersion=a.version(), runId=123, producerAttempt=attempt,
                profile=profile, producer=a.PRODUCERS[profile],
                distribution=dict(file=a.distribution_name(profile, a.version()), sha256="b" * 64),
                provider=dict(file="ffm-provider.jar", sha256="c" * 64) if profile == "jvm" else None,
                nativeExecutableSha256="d" * 64 if profile == "native" else None)


def environment():
    graal = a.TOOLCHAIN["graalvm"]
    return dict(id=a.ENVIRONMENT, fedoraBase=a.FEDORA_BASE, graalvmBase=graal["container_image"],
                imageId="sha256:" + "e" * 64, fedoraVersion="44", swayVersion="sway version 1.11",
                wlClipboardVersion="wl-copy 2.2.1\nwl-paste 2.2.1",
                javaVersion="GraalVM CE " + graal["release"] + " JDK " + graal["jdk_version"],
                packages=["sway-0:1.11-1.fc44.x86_64", "wl-clipboard-0:2.2.1-1.fc44.x86_64"])


def evidence(profile="jvm", producer_attempt=1, consumer_attempt=1):
    value = manifest(profile, producer_attempt)
    producer = dict(
        artifactId=101 if profile == "jvm" else 102,
        manifestSha256=a.document_hash(value),
        manifest=value,
    )
    record = dict(
        profile=profile, case="clipboard-wayland", status="PASS",
        distributionSha256=value["distribution"]["sha256"],
        providerSha256=value["provider"]["sha256"] if profile == "jvm" else None,
        nativeExecutableSha256=value["nativeExecutableSha256"],
        returncode=0, stdout="CLIPBOARD-WAYLAND-PASS\n",
        stderr="", problems=[],
    )
    return dict(
        schema=a.RESULT_SCHEMA, repository=a.REPOSITORY,
        revision=REVISION, runId=123,
        consumerAttempt=consumer_attempt, profile=profile,
        environment=environment(), producer=producer,
        result=record, status="PASS",
    )


def expectations(document, aggregate_attempt=None):
    item = document["producer"]
    return dict(
        revision=REVISION, run_id=123,
        aggregate_attempt=aggregate_attempt or document["consumerAttempt"],
        consumer_attempt=document["consumerAttempt"],
        profile=document["profile"],
        producer=(item["artifactId"], item["manifestSha256"],
                  item["manifest"]["producerAttempt"]),
        image_id=document["environment"]["imageId"],
    )


def foreign_evidence(partition, producer, consumer_attempt=1,
                     compositor_available=False):
    value = producer["manifest"]

    cases = []

    for key, ordinal in foreign.expected_partition_cases(partition):
        executed = (
            key != foreign.OPTIONAL_COMPOSITOR
            or compositor_available
        )

        cases.append({
            "id": f"{key}:{ordinal}",
            "key": key,
            "status": foreign.PASS if executed else foreign.UNSUPPORTED,
            "executed": executed,
        })

    result = {
        "schema": foreign.PARTITION_SCHEMA,
        "partition": partition,
        "archiveSha256": value["distribution"]["sha256"],
        "providerSha256": value["provider"]["sha256"],
        "setup": {
            key: foreign.PASS
            for key in foreign.PARTITION_SETUP_KEYS
        },
        "cases": cases,
        "status": foreign.PASS,
    }

    return {
        "schema": a.FOREIGN_RESULT_SCHEMA,
        "repository": a.REPOSITORY,
        "revision": value["revision"],
        "runId": value["runId"],
        "consumerAttempt": consumer_attempt,
        "producer": copy.deepcopy(producer),
        "result": result,
        "status": foreign.PASS,
    }


def foreign_fixture(directory, producer, consumer_attempt=1):
    root = directory / "foreign-evidence"
    value = producer["manifest"]

    for partition in foreign.FOREIGN_PARTITIONS:
        name = (
            f"foreign-evidence-{partition}-"
            f"{value['revision']}-{value['runId']}"
        )

        path = root / name / "result.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(a.canonical(foreign_evidence(
            partition, producer, consumer_attempt)))

    return root


def aggregate_fixture(directory, dependencies, *,
                      jvm_attempt=1, native_attempt=1,
                      jvm_consumer_attempt=1, native_consumer_attempt=1):
    root = directory / "interop-evidence"
    for profile, producer_attempt, consumer_attempt, result_id in (
            ("jvm", jvm_attempt, jvm_consumer_attempt, 103),
            ("native", native_attempt, native_consumer_attempt, 104)):
        document = evidence(profile, producer_attempt, consumer_attempt)
        document["environment"]["imageId"] = a.locked_image()["imageId"]
        path = root / profile / "result.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(a.canonical(document))

        entry = document["producer"]
        dependencies[a.PRODUCERS[profile]]["outputs"] = dict(
            interop_artifact_id=str(entry["artifactId"]),
            interop_manifest_sha256=entry["manifestSha256"],
            interop_producer_attempt=str(producer_attempt),
        )
        dependencies["interoperability-" + profile]["outputs"] = dict(
            artifact_id=str(result_id),
            result_sha256=a.sha256(path),
            consumer_attempt=str(consumer_attempt),
        )

        if profile == "jvm":
            foreign_fixture(directory, entry, consumer_attempt)

    return root


class PrebuiltProviderTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.runner = foreign.Runner(self.root, None)
        self.runner.results = {key: foreign.PASS for key in foreign.RESULT_KEYS}
        (self.root / "compiled").mkdir()
        self.runner.tested_provider = self.root / "compiled/exact.jar"
        self.runner.tested_provider.write_bytes(b"the exact tested provider")
        self.runner.tested_provider_digest = a.sha256(self.runner.tested_provider)
        self.runner.input_archive = self.root / "distribution.zip"
        self.runner.input_archive.write_bytes(b"archive")
        self.runner.input_archive_digest = a.sha256(self.runner.input_archive)
        self.runner.prebuilt_provider = self.runner.tested_provider
        self.runner.prebuilt_provider_digest = self.runner.tested_provider_digest

    def validate(self):
        foreign.validate_prebuilt_provider(self.runner)

    def prebuilt_arguments(self):
        return [
            "--ffm-provider", str(self.runner.prebuilt_provider),
            "--ffm-provider-sha256", self.runner.prebuilt_provider_digest,
            "--archive-sha256", self.runner.input_archive_digest,
        ]

    def test_exact_provider_and_optional_compositor_unsupported(self):
        self.runner.results["I205_CLIPBOARD_COMPOSITOR"] = foreign.UNSUPPORTED
        self.validate()
        self.assertEqual(
            self.runner.prebuilt_provider_digest,
            a.sha256(self.runner.tested_provider),
        )

    def test_missing_or_changed_provider(self):
        self.runner.tested_provider.write_bytes(b"changed")
        with self.assertRaises(ValueError):
            self.validate()
        self.runner.tested_provider.unlink()
        with self.assertRaises(ValueError):
            self.validate()

    def test_every_required_verdict_is_pass(self):
        for key in foreign.REQUIRED_CI_RESULTS:
            for value in (None, foreign.FAIL, foreign.UNSUPPORTED):
                original = self.runner.results.pop(key)
                if value is not None:
                    self.runner.results[key] = value
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    self.validate()
                self.runner.results[key] = original

    def test_failed_overall_verdict(self):
        key = next(key for key in foreign.RESULT_KEYS if key not in foreign.REQUIRED_CI_RESULTS)
        self.runner.results[key] = foreign.FAIL
        with self.assertRaises(ValueError):
            self.validate()

    def test_different_provider_path_is_rejected(self):
        other = self.root / "different.jar"
        other.write_bytes(self.runner.tested_provider.read_bytes())
        self.runner.tested_provider = other

        with self.assertRaisesRegex(ValueError, "different provider"):
            self.validate()

    def test_missing_prebuilt_provider_is_rejected(self):
        self.runner.prebuilt_provider = None

        with self.assertRaisesRegex(ValueError, "not selected"):
            self.validate()

    def test_invalid_or_different_provider_digest_is_rejected(self):
        original = self.runner.prebuilt_provider_digest

        for digest in (None, "", "invalid", "0" * 64):
            self.runner.prebuilt_provider_digest = digest

            with self.subTest(digest=digest), self.assertRaises(ValueError):
                self.validate()

            self.runner.tested_provider_digest = digest

            with self.subTest(digest=digest), self.assertRaises(ValueError):
                self.validate()

        self.runner.prebuilt_provider_digest = original
        self.runner.tested_provider_digest = original
        self.validate()

    def test_symlink_provider_is_rejected(self):
        provider = self.runner.prebuilt_provider
        saved = provider.with_suffix(".saved")
        provider.rename(saved)
        provider.symlink_to(saved)

        with self.assertRaisesRegex(ValueError, "nonregular artifact"):
            self.validate()

    def test_missing_nonrequired_result_is_rejected(self):
        key = next(
            key for key in foreign.RESULT_KEYS
            if key not in foreign.REQUIRED_CI_RESULTS
        )

        del self.runner.results[key]

        with self.assertRaisesRegex(ValueError, "overall foreign-provider"):
            self.validate()

    def test_archive_mutation(self):
        self.runner.input_archive.write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "artifact digest mismatch"):
            self.validate()

    def test_single_compilation_retains_exact_provider(self):
        self.runner.prebuilt_provider = None
        self.runner.prebuilt_provider_digest = None
        provider = self.runner.tested_provider
        with patch.object(foreign.build_ffm_provider, "build_provider_jar", return_value=provider) as build, \
                patch.object(foreign.Runner, "tool", return_value="javac"), \
                patch.object(foreign, "shared_sqlite", return_value=None), \
                patch.object(foreign, "plan_i205"), patch.object(foreign, "plan_i169"), \
                patch.object(foreign, "plan_lib032"):
            foreign.plan_i144(self.runner, self.root, self.root / "protos.jar", self.root, True, "", [])
        build.assert_called_once()
        self.assertIs(provider, self.runner.tested_provider)
        self.assertEqual(a.sha256(provider), self.runner.tested_provider_digest)

    def test_prebuilt_provider_is_used_without_compilation(self):
        provider = self.runner.prebuilt_provider
        plan = []

        with ExitStack() as stack:
            build = stack.enter_context(patch.object(
                foreign.build_ffm_provider, "build_provider_jar"))
            stack.enter_context(patch.object(
                foreign, "shared_sqlite", return_value=None))
            for name in ("plan_i205", "plan_i169", "plan_lib032"):
                stack.enter_context(patch.object(foreign, name))

            foreign.plan_i144(
                self.runner, self.root,
                self.root / "protos.jar", self.root,
                True, "", plan,
            )

        build.assert_not_called()
        self.assertEqual(provider, self.runner.tested_provider)
        self.assertEqual(
            a.sha256(provider),
            self.runner.tested_provider_digest,
        )
        self.assertEqual(
            foreign.PASS,
            self.runner.results["I144_FFM_PROVIDER_JAR"],
        )

    def test_ordinary_invocation_does_not_require_prebuilt_identity(self):
        install = self.root / "install"
        (install / "lib").mkdir(parents=True)
        with zipfile.ZipFile(install / "lib/protos.jar", "w") as handle:
            handle.writestr("com/guillermomolina/protos/cli/ProtosCli.class", bytes.fromhex("cafebabe00000045"))
        with ExitStack() as stack:
            stack.enter_context(patch.object(sys, "argv", ["foreign", "--archive", str(self.runner.input_archive)]))
            stack.enter_context(patch.object(foreign.tempfile, "mkdtemp", return_value=str(self.root)))
            stack.enter_context(patch.object(foreign, "Runner", return_value=self.runner))
            stack.enter_context(patch.object(self.runner, "tool", return_value="unused"))
            stack.enter_context(patch.object(self.runner, "run", return_value=argparse.Namespace(returncode=0, stdout="I085-B-LAUNCH\n")))
            stack.enter_context(patch.object(foreign, "extract", return_value=install))
            stack.enter_context(patch.object(foreign, "java_major", return_value=25))
            stack.enter_context(patch.object(foreign, "build_plugin", return_value=self.runner.tested_provider))
            stack.enter_context(patch.object(foreign, "check_i169_baseline", return_value=True))
            for name in (
                "check_program", "check_failure", "plan_i144",
                "plan_i169_cli", "plan_standalone_nonterminal",
            ):
                stack.enter_context(patch.object(foreign, name))
            validator = stack.enter_context(patch.object(foreign, "validate_prebuilt_provider"))
            diagnostics = stack.enter_context(patch.object(foreign, "retain_failure_diagnostics"))
            cleanup = stack.enter_context(patch.object(foreign.shutil, "rmtree"))
            output = stack.enter_context(patch("sys.stdout", new_callable=io.StringIO))
            self.runner.results["I205_CLIPBOARD_COMPOSITOR"] = foreign.UNSUPPORTED
            self.assertEqual(0, foreign.main())
            validator.assert_not_called()
            diagnostics.assert_not_called()
            cleanup.assert_called_once_with(self.root)
            self.assertIn("I205_CLIPBOARD_COMPOSITOR=UNSUPPORTED", output.getvalue())
            self.assertNotIn("artifact identity failed", output.getvalue())

    def failed_invocation(self, *arguments):
        """Exercise the actual CLI verdict and evidence handling with no programs."""
        install = self.root / "install"
        (install / "lib").mkdir(parents=True)
        with zipfile.ZipFile(install / "lib/protos.jar", "w") as handle:
            handle.writestr("com/guillermomolina/protos/cli/ProtosCli.class", bytes.fromhex("cafebabe00000045"))
        self.runner.results["EXTERNAL_JAR_COMPILE"] = foreign.FAIL
        (self.runner.evidence / "compiler.log").write_text("actual compiler diagnostic\n")
        (self.runner.evidence / "nested").mkdir()
        (self.runner.evidence / "nested/program.stderr").write_bytes(b"actual guest stderr\n")
        with ExitStack() as stack:
            stack.enter_context(patch.object(sys, "argv", ["foreign", "--archive", str(self.runner.input_archive), *arguments]))
            stack.enter_context(patch.object(foreign.tempfile, "mkdtemp", return_value=str(self.root)))
            stack.enter_context(patch.object(foreign, "Runner", return_value=self.runner))
            stack.enter_context(patch.object(self.runner, "tool", return_value="unused"))
            stack.enter_context(patch.object(self.runner, "run", return_value=argparse.Namespace(returncode=0, stdout="I085-B-LAUNCH\n")))
            stack.enter_context(patch.object(foreign, "extract", return_value=install))
            stack.enter_context(patch.object(foreign, "java_major", return_value=25))
            stack.enter_context(patch.object(foreign, "build_plugin", return_value=self.runner.tested_provider))
            stack.enter_context(patch.object(foreign, "check_i169_baseline", return_value=True))
            for name in (
                "check_program", "check_failure", "plan_i144",
                "plan_i169_cli", "plan_standalone_nonterminal",
            ):
                stack.enter_context(patch.object(foreign, name))
            cleanup = stack.enter_context(patch.object(foreign.shutil, "rmtree"))
            stack.enter_context(patch("sys.stdout", new_callable=io.StringIO))
            errors = stack.enter_context(patch("sys.stderr", new_callable=io.StringIO))
            code = foreign.main()
            cleanup.assert_not_called()
            return code, errors.getvalue()

    def test_explicit_failed_run_retains_actual_and_identity_diagnostics(self):
        destination = self.root / "retained"
        code, _ = self.failed_invocation("--diagnostics-dir", str(destination),
                                          *self.prebuilt_arguments())
        self.assertEqual(1, code)
        self.assertEqual("actual compiler diagnostic\n", (destination / "compiler.log").read_text())
        self.assertEqual(b"actual guest stderr\n", (destination / "nested/program.stderr").read_bytes())
        self.assertIn("overall foreign-provider verdict failed", (destination / "artifact-identity-error.txt").read_text())
        self.assertTrue((self.runner.evidence / "compiler.log").is_file())

    def test_failed_ordinary_invocation_does_not_export_diagnostics(self):
        with patch.object(foreign, "retain_failure_diagnostics") as retain:
            code, _ = self.failed_invocation()
        self.assertEqual(1, code)
        retain.assert_not_called()

    def test_stale_diagnostics_destination_is_rejected_without_mixing(self):
        destination = self.root / "retained"
        destination.mkdir()
        (destination / "stale.log").write_text("previous invocation")
        code, errors = self.failed_invocation("--diagnostics-dir", str(destination))
        self.assertEqual(1, code)
        self.assertIn("diagnostics destination is not an empty directory", errors)
        self.assertEqual(["stale.log"], [p.name for p in destination.iterdir()])
        self.assertEqual("previous invocation", (destination / "stale.log").read_text())

    def test_diagnostics_copy_failure_preserves_failed_verdict(self):
        with patch.object(foreign.shutil, "copytree", side_effect=OSError("retention failed")):
            code, errors = self.failed_invocation("--diagnostics-dir", str(self.root / "retained"))
        self.assertEqual(1, code)
        self.assertIn("failed to retain diagnostics: retention failed", errors)

    def test_exceptional_failure_retains_requested_diagnostics(self):
        (self.runner.evidence / "timeout.log").write_text("actual timeout diagnostic\n")
        for requested in (False, True):
            with self.subTest(requested=requested):
                destination = self.root / "retained-exception"
                arguments = ["foreign", "--archive", str(self.runner.input_archive)]
                if requested:
                    arguments += ["--diagnostics-dir", str(destination)]
                failure = subprocess.TimeoutExpired("foreign program", 10)
                with patch.object(sys, "argv", arguments), \
                        patch.object(foreign.tempfile, "mkdtemp", return_value=str(self.root)), \
                        patch.object(foreign, "Runner", return_value=self.runner), \
                        patch.object(foreign, "extract", side_effect=failure), \
                        patch.object(foreign.shutil, "rmtree") as cleanup:
                    with self.assertRaises(subprocess.TimeoutExpired):
                        foreign.main()
                cleanup.assert_not_called()
                self.assertEqual(requested, destination.exists())
                if requested:
                    self.assertEqual("actual timeout diagnostic\n", (destination / "timeout.log").read_text())
                self.assertTrue((self.runner.evidence / "timeout.log").is_file())

    def test_empty_diagnostics_destination_is_supported(self):
        destination = self.root / "retained"
        destination.mkdir()
        (self.runner.evidence / "failure.log").write_text("failure")
        foreign.retain_failure_diagnostics(self.runner, destination)
        self.assertEqual("failure", (destination / "failure.log").read_text())


class ForeignPlanTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.runner = foreign.Runner(self.root, None)

        self.archive = self.root / "distribution.zip"
        self.archive.write_bytes(b"fixture archive")

        provider_dir = self.root / "producer"
        provider_dir.mkdir()

        self.provider = provider_dir / "ffm-provider.jar"
        self.provider.write_bytes(b"fixture provider")

        self.install = self.root / "install"
        (self.install / "lib").mkdir(parents=True)

        with zipfile.ZipFile(
            self.install / "lib/protos.jar", "w"
        ) as handle:
            handle.writestr(
                "com/guillermomolina/protos/cli/ProtosCli.class",
                bytes.fromhex("cafebabe00000045"),
            )

    def build_plan(self, compositor_available):
        runner = self.runner
        actual_selector = foreign.select_partition
        captured = {}

        class PlanCaptured(Exception):
            pass

        def plugin(active, name, release, jar, output):
            path = output / (name + "-provider.jar")
            path.write_bytes(name.encode())
            active.record("EXTERNAL_JAR_COMPILE", foreign.PASS)
            return path

        def baseline(active, install):
            active.record("I169_DISTRIBUTION_BASELINE", foreign.PASS)
            return True

        def capture(plan, active, partition):
            captured["plan"] = plan
            captured["groups"] = {
                name: actual_selector(plan, active, name)
                for name in foreign.FOREIGN_PARTITIONS
            }
            raise PlanCaptured()

        args = argparse.Namespace(
            archive=str(self.archive),
            archive_sha256=a.sha256(self.archive),
            ffm_provider=self.provider,
            ffm_provider_sha256=a.sha256(self.provider),
            partition="providers-cli",
            partition_result=self.root / "result.json",
            keep=True,
        )

        with ExitStack() as stack:
            for name, value in (
                    ("extract", self.install),
                    ("java_major", 25),
                    ("shared_sqlite", "/fixture/libsqlite3.so.0")):
                stack.enter_context(patch.object(
                    foreign, name, return_value=value))

            stack.enter_context(patch.object(
                runner, "tool", return_value="java"))
            stack.enter_context(patch.object(
                runner, "run",
                return_value=argparse.Namespace(
                    returncode=0, stdout="I085-B-LAUNCH\n")))
            stack.enter_context(patch.object(
                foreign, "build_plugin", side_effect=plugin))
            stack.enter_context(patch.object(
                foreign, "check_i169_baseline", side_effect=baseline))
            stack.enter_context(patch.object(
                foreign.platform, "system", return_value="Linux"))
            stack.enter_context(patch.object(
                foreign.platform, "machine", return_value="x86_64"))
            stack.enter_context(patch.object(
                foreign.shutil, "which", return_value="/fixture/cc"))
            stack.enter_context(patch.object(
                foreign.terminal_screen_pty, "system_ncursesw",
                return_value="/fixture/libncursesw.so.6"))
            stack.enter_context(patch.object(
                foreign.clipboard_wayland, "compositor_tools",
                return_value=[] if compositor_available else ["sway"]))
            stack.enter_context(patch.object(
                foreign, "select_partition", side_effect=capture))
            stack.enter_context(patch("sys.stdout", new_callable=io.StringIO))

            with self.assertRaises(PlanCaptured):
                foreign.run_foreign_plan(args, self.archive, runner)

        return captured["plan"], captured["groups"]

    def assert_exact_plan(self, compositor_available):
        plan, groups = self.build_plan(compositor_available)

        counts = {
            "providers-cli": 44 + len(foreign.I211_NONTERMINAL_KEYS),
            "sqlite": 24,
            "sqlite-durable": 9,
            "ffi": 20,
            "screen": 8 + len(foreign.I211_TERMINAL_KEYS) + len(foreign.I214_KEYS) + len(foreign.I213_COLOR_KEYS) + len(foreign.I216_CURSOR_KEYS),
            "tui-results": 7,
            "tui-control": 19,
            "tui-repository": 1,
            "clipboard": 5 if compositor_available else 4,
        }

        self.assertEqual(counts, {
            name: len(group)
            for name, group in groups.items()
        })

        self.assertEqual(
            (137 if compositor_available else 136) + len(foreign.I211_KEYS) + len(foreign.I214_KEYS) + len(foreign.I213_COLOR_KEYS) + len(foreign.I216_CURSOR_KEYS),
            len(plan),
        )

        complete = {
            id(callback) for _, callback in plan
        }

        selected = [
            id(callback)
            for group in groups.values()
            for _, callback in group
        ]

        self.assertEqual(len(plan), len(complete))
        self.assertEqual(len(selected), len(set(selected)))
        self.assertEqual(complete, set(selected))

        for altered in (
                plan[:-1],
                plan + [plan[0]],
                [("UNEXPECTED_CASE", plan[0][1]), *plan[1:]]):
            with self.assertRaises(ValueError):
                foreign.select_partition(
                    altered, self.runner, "providers-cli")

    def test_actual_plan_without_compositor(self):
        self.assert_exact_plan(False)

    def test_actual_plan_with_compositor(self):
        self.assert_exact_plan(True)

    def test_case_recording_preserves_the_worst_outcome(self):
        key = "NO_PROVIDER_NEGATIVE"

        self.runner.record(key, foreign.FAIL)
        self.runner.case_results = {}
        self.runner.record(key, foreign.PASS)

        self.assertEqual(
            foreign.PASS, self.runner.case_results[key])
        self.assertEqual(
            foreign.FAIL, self.runner.results[key])

        self.runner.record(key, foreign.UNSUPPORTED)
        self.runner.record(key, foreign.PASS)

        self.assertEqual(
            foreign.UNSUPPORTED, self.runner.case_results[key])
        self.assertEqual(
            foreign.FAIL, self.runner.results[key])

    def test_variadic_cases_participate_in_complete_verdict(self):
        for key in (
                "I195_FFM_VARIADIC",
                "I195_FFM_VARIADIC_UNREGISTERED_JVM"):
            self.assertIn(key, foreign.RESULT_KEYS)
            self.assertIn(key, foreign.native_keys())
            self.assertIn(key, foreign.COMPILED_FIXTURE_KEYS)
            self.assertIn(key, foreign.FOREIGN_PARTITIONS["ffi"])


class ForeignConsumerTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.bundle = self.root / "bundle"
        self.bundle.mkdir()

        self.producer = evidence()["producer"]
        self.manifest = self.producer["manifest"]

        self.args = argparse.Namespace(
            bundle=self.bundle,
            manifest_sha256=self.producer["manifestSha256"],
            producer_attempt=1,
            artifact_id=self.producer["artifactId"],
            partition="providers-cli",
            output=self.root / "target/ci-foreign-evidence",
            run_id=123,
            attempt=2,
        )

    def execute(self, mutation=None, process_failure=False):
        document = foreign_evidence(
            self.args.partition, self.producer, 2)

        if mutation is not None:
            mutation(document["result"])

        def runner(command, **kwargs):
            self.assertEqual(
                self.args.partition,
                command[command.index("--partition") + 1],
            )
            self.assertEqual(
                self.manifest["distribution"]["sha256"],
                command[command.index("--archive-sha256") + 1],
            )
            self.assertEqual(
                self.manifest["provider"]["sha256"],
                command[command.index("--ffm-provider-sha256") + 1],
            )
            self.assertTrue(kwargs["check"])
            self.assertNotIn("--export-tested-provider", command)

            if process_failure:
                raise subprocess.CalledProcessError(1, command)

            path = Path(command[
                command.index("--partition-result") + 1
            ])
            path.write_bytes(a.canonical(document["result"]))

        with ExitStack() as stack:
            stack.enter_context(patch.object(a, "ROOT", self.root))
            verify = stack.enter_context(patch.object(
                a, "selected_bundle",
                return_value=(self.bundle, self.manifest, {})))
            stack.enter_context(patch.object(
                a, "run_identity", return_value=(123, 2)))
            run = stack.enter_context(patch.object(
                a.subprocess, "run", side_effect=runner))
            stack.enter_context(patch("sys.stdout", new_callable=io.StringIO))

            try:
                a.test_foreign(self.args)
            finally:
                self.assertEqual(2, verify.call_count)
                run.assert_called_once()

    def test_consumer_publishes_exact_canonical_evidence(self):
        self.execute()

        path = self.args.output / "result.json"

        document = a.verify_foreign_partition_file(
            path,
            revision=REVISION,
            run_id=123,
            aggregate_attempt=2,
            partition=self.args.partition,
            producer=(
                self.producer["artifactId"],
                self.producer["manifestSha256"],
                1,
            ),
        )

        self.assertEqual(
            self.producer, document["producer"])
        self.assertEqual(2, document["consumerAttempt"])

    def test_missing_case_is_not_published(self):
        with self.assertRaisesRegex(ValueError, "case count"):
            self.execute(lambda result: result["cases"].pop())

        self.assertFalse(
            (self.args.output / "result.json").exists())

    def test_failed_process_is_not_published(self):
        with self.assertRaises(subprocess.CalledProcessError):
            self.execute(process_failure=True)

        self.assertFalse(
            (self.args.output / "result.json").exists())


class EvidenceTests(unittest.TestCase):
    profile = "jvm"

    def setUp(self):
        self.document = evidence(self.profile)
        self.expected = expectations(self.document)

    def accept(self, document=None):
        return a.validate_result(self.document if document is None else document, **self.expected)

    def test_valid_profiles_and_canonical_encoding(self):
        self.accept()
        for profile in a.PRODUCERS:
            a.validate_manifest(manifest(profile), REVISION, 123, 1)
        reordered = dict(reversed(list(self.document.items())))
        self.assertEqual(a.canonical(self.document), a.canonical(reordered))
        self.assertTrue(a.canonical(self.document).endswith(b"\n"))

    def test_strict_json(self):
        for value in ('{"a":1,"a":2}', '{"x":{"a":1,"a":2}}', '{', 'NaN', 'Infinity', '-Infinity', '1e999'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                a.decode(value)

    def test_manifest_identity_and_exact_fields(self):
        changes = dict(schema="wrong", repository="other/protos", revision="f" * 40,
                       implementationVersion="0.0.0-SNAPSHOT", runId=124, producerAttempt=2,
                       producer="wrong", profile="other", extra=1)
        for profile in a.PRODUCERS:
            for key, value in changes.items():
                bad = manifest(profile)
                bad[key] = value
                with self.subTest(profile=profile, key=key), self.assertRaises(ValueError):
                    a.validate_manifest(bad, REVISION, 123, 1)
        for value in (True, 0, -1, "1", 1.0):
            with self.subTest(value=value), self.assertRaises(ValueError):
                a.validate_manifest(dict(manifest("jvm"), runId=value), REVISION, 123, 1)

    def test_exact_nested_manifest_fields_and_hashes(self):
        for profile in a.PRODUCERS:
            for key, value in (("file", "../escape.zip"), ("sha256", "A" * 64), ("extra", True)):
                document = manifest(profile)
                document["distribution"][key] = value
                with self.subTest(profile=profile, key=key), self.assertRaises(ValueError):
                    a.validate_manifest(document, REVISION, 123, 1)
            document = manifest(profile)
            document["provider"] = None if profile == "jvm" else {"file": "ffm-provider.jar", "sha256": "0" * 64}
            with self.assertRaises(ValueError):
                a.validate_manifest(document, REVISION, 123, 1)
        document = manifest("jvm")
        document["provider"]["sha256"] = "invalid"
        with self.assertRaises(ValueError):
            a.validate_manifest(document, REVISION, 123, 1)

    def test_all_top_level_fields_required(self):
        for key in self.document:
            bad = copy.deepcopy(self.document)
            del bad[key]
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept(bad)
        for key, value in (("revision", "b" * 40), ("runId", 124), ("status", "FAIL"),
                           ("consumerAttempt", 2), ("unexpected", True)):
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept(dict(self.document, **{key: value}))

    def test_missing_duplicate_unexpected_profiles(self):
        other = "native" if self.profile == "jvm" else "jvm"
        for record in (None, [], [self.document["result"]],
                       [self.document["result"]] * 2,
                       evidence(other)["result"]):
            with self.subTest(record=record), self.assertRaises(ValueError):
                self.accept(dict(self.document, result=record))
        with self.assertRaises(ValueError):
            self.accept(evidence(other))
        with self.assertRaises(ValueError):
            self.accept(dict(self.document, profile=other))
        with self.assertRaises(ValueError):
            self.accept(dict(self.document, producer=evidence(other)["producer"]))

    def test_case_verdicts_are_independently_mandatory(self):
        changes = dict(
            case="other", status="FAIL", returncode=1,
            stdout="wrong\n", stderr="warning\n",
            problems=["compositor failed"],
            distributionSha256="0" * 64,
            providerSha256="0" * 64,
            nativeExecutableSha256="0" * 64,
        )
        for key, value in changes.items():
            bad = copy.deepcopy(self.document)
            bad["result"][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept(bad)
        for status in ("UNSUPPORTED", "NOT SELECTED", "SKIPPED"):
            bad = copy.deepcopy(self.document)
            bad["result"]["status"] = status
            with self.subTest(status=status), self.assertRaises(ValueError):
                self.accept(bad)

    def test_environment_and_producer_selection(self):
        for key in self.document["environment"]:
            bad = copy.deepcopy(self.document)
            bad["environment"][key] = None
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept(bad)
        for key, value in (("artifactId", 999), ("manifestSha256", "0" * 64)):
            bad = copy.deepcopy(self.document)
            bad["producer"][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept(bad)

        bad = copy.deepcopy(self.document)
        bad["environment"]["imageId"] = "sha256:" + "f" * 64
        with self.assertRaisesRegex(ValueError, "image identity mismatch"):
            self.accept(bad)

    def test_retry_identity(self):
        for producer, consumer, aggregate in (
                (1, 1, 1), (1, 2, 2), (2, 2, 2),
                (1, 2, 3), (2, 3, 4)):
            document = evidence(self.profile, producer, consumer)
            with self.subTest(attempts=(producer, consumer, aggregate)):
                a.validate_result(document, **expectations(document, aggregate))

        for producer, consumer, aggregate in (
                (2, 1, 2), (1, 3, 2), (3, 2, 4)):
            document = evidence(self.profile, producer, consumer)
            with self.subTest(attempts=(producer, consumer, aggregate)):
                with self.assertRaises(ValueError):
                    a.validate_result(document, **expectations(document, aggregate))

    def test_outer_result_hash_and_stale_selection(self):
        with tempfile.TemporaryDirectory() as raw:
            path = Path(raw) / "result.json"
            path.write_bytes(a.canonical(self.document))
            digest = a.sha256(path)
            a.verify_result_file(path, digest, **self.expected)
            path.write_bytes(path.read_bytes() + b" ")
            with self.assertRaisesRegex(ValueError, "hash mismatch"):
                a.verify_result_file(path, digest, **self.expected)
        self.expected["producer"] = (999, self.expected["producer"][1], 1)
        with self.assertRaises(ValueError):
            self.accept()

    def test_explicit_run_identity_cannot_override_github(self):
        with patch.dict(os.environ, {"GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "2"}, clear=True):
            self.assertEqual((123, 2), a.run_identity(123, 2))
            for run, attempt in ((124, 2), (123, 1), (True, 2)):
                with self.assertRaises(ValueError):
                    a.run_identity(run, attempt)

    def test_verify_results_cli_reuses_full_evidence_validation(self):
        with tempfile.TemporaryDirectory() as raw, patch.dict(os.environ, {}, clear=True):
            path = Path(raw) / "result.json"
            path.write_bytes(a.canonical(self.document))
            arguments = ["verify-results", "--result", str(path), "--result-sha256", a.sha256(path),
                         "--revision", REVISION, "--run-id", "123", "--attempt", "1", "--consumer-attempt", "1",
                         "--image-id", "sha256:" + "e" * 64]
            entry = self.document["producer"]
            arguments += [
                "--profile", self.profile,
                "--artifact-id", str(entry["artifactId"]),
                "--manifest-sha256", entry["manifestSha256"],
                "--producer-attempt", "1",
            ]
            self.assertEqual(0, a.main(arguments))
            for expected_image in ("sha256:" + "f" * 64, "e" * 64, "sha256:" + "E" * 64,
                                   "sha256:invalid", "sha256:" + "e" * 63, "sha256:" + "e" * 65):
                incorrect = list(arguments)
                incorrect[incorrect.index("--image-id") + 1] = expected_image
                with self.subTest(image=expected_image), patch("sys.stderr", new_callable=io.StringIO):
                    self.assertEqual(1, a.main(incorrect))
            path.write_bytes(path.read_bytes() + b" ")
            with patch("sys.stderr", new_callable=io.StringIO):
                self.assertEqual(1, a.main(arguments))

    def test_required_version_observations_cannot_be_placeholders(self):
        for field in ("fedoraVersion", "swayVersion", "wlClipboardVersion", "javaVersion"):
            for value in ("", "  ", "unavailable: command failed", "unknown", "UNAVAILABLE: timeout"):
                document = copy.deepcopy(self.document)
                document["environment"][field] = value
                with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                    self.accept(document)

    def test_required_compositor_rpms_and_actual_java_identity(self):
        for name in ("sway", "wl-clipboard"):
            document = copy.deepcopy(self.document)
            document["environment"]["packages"] = [p for p in document["environment"]["packages"] if not p.startswith(name + "-")]
            with self.subTest(package=name), self.assertRaisesRegex(ValueError, "missing required compositor RPM"):
                self.accept(document)
        graal = a.TOOLCHAIN["graalvm"]
        for value in ("GraalVM CE 0.0.0 JDK " + graal["jdk_version"],
                      "GraalVM CE " + graal["release"] + " JDK " + graal["jdk_version"] + "0",
                      "OtherVM " + graal["release"] + " JDK " + graal["jdk_version"],
                      "unavailable: GraalVM CE " + graal["release"] + " JDK " + graal["jdk_version"]):
            document = copy.deepcopy(self.document)
            document["environment"]["javaVersion"] = value
            with self.subTest(version=value), self.assertRaises(ValueError):
                self.accept(document)
        document = copy.deepcopy(self.document)
        document["environment"]["swayVersion"] = "sway version 1.12"
        document["environment"]["wlClipboardVersion"] = "wl-copy 2.3.0\nwl-paste 2.3.0"
        document["environment"]["packages"] = ["sway-0:1.12-2.fc44.x86_64", "wl-clipboard-0:2.3.0-2.fc44.x86_64"]
        self.accept(document)


class NativeEvidenceTests(EvidenceTests):
    profile = "native"


def synthetic_archive(directory, profile, source_change=None, runtime_change=None, files_change=None,
                      sums_change=None, entries=()):
    value = manifest(profile)
    root = a.distribution_root(value)
    graal = a.TOOLCHAIN["graalvm"]
    source = dict(artifact_kind="development-distribution" if profile == "jvm" else a.build_native.ARTIFACT_KIND,
                  public_release="false", implementation_version=a.version(), source_revision=REVISION,
                  source_dirty="false", source_repository="https://github.com/" + a.REPOSITORY,
                  source_path="/tree/" + REVISION)
    runtime = dict(distribution_format=a.build_portable.DIST_FORMAT if profile == "jvm" else a.build_native.DIST_FORMAT,
                   graalvm_release=graal["release"], java_bytecode_release=str(a.TOOLCHAIN["java"]["bytecode_release"]))
    if profile == "jvm":
        runtime.update(java_version=graal["jdk_version"], java_feature=str(graal["jdk_feature"]), java_vendor_contains="GraalVM",
                       truffle_runtime_version=graal["release"], optimizing_runtime=a.build_portable.EXPECTED_OPTIMIZING_RUNTIME)
    else:
        runtime.update(artifact_kind=a.build_native.ARTIFACT_KIND, native_runtime_kind=a.build_native.NATIVE_RUNTIME_KIND,
            jdk_version=graal["jdk_version"], native_image_version=graal["release"], native_build_container=graal["container_image"],
            native_build_container_role="canonical-authority", native_build_authority=".devcontainer/Dockerfile",
            toolchain_authority="toolchain.json", native_build_host_os_id="ol", native_build_host_os_version="10",
            native_build_host_glibc="2.39", target_os="linux", target_arch="x86_64", linkage="dynamic", libc_family="glibc",
            libc_abi_min="2.39", libc_abi_observed_max="2.39", cpu_isa_assumption="compatibility",
            native_build_march=a.build_native.native_build_march(a.ROOT), external_java_required="false",
            glibc_symbol_versions="GLIBC_2.39", elf_interpreter="/lib64/ld-linux-x86-64.so.2",
            dt_needed="libc.so.6", shared_library_closure="libc.so.6", post_link_cpu_isa_evidence="x86-64-baseline")
    source.update(source_change or {})
    runtime.update(runtime_change or {})
    payload = {name: (b"fixture", 0o644) for name in ("LICENSE.TXT", "README.md", "DEPENDENCIES.txt",
        "protos/lib/core/fixture", "protos/tools/package/fixture", "protos/tools/test/fixture",
        "protos/tests/conformance/fixture", "protos/examples/fixture", "protos/tutorials/fixture")}
    for name, metadata in (("SOURCE.txt", source), ("RUNTIME.txt", runtime)):
        payload[name] = ("".join(f"{key}={item}\n" for key, item in metadata.items()).encode(), 0o644)
    payload["bin/protos"] = (b"launcher", 0o755)
    if profile == "native":
        payload["libexec/protos-native"] = (b"tested Native", 0o755)
        value["nativeExecutableSha256"] = hashlib.sha256(b"tested Native").hexdigest()
    else:
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as handle:
            handle.writestr("com/guillermomolina/protos/cli/ProtosCli.class", bytes.fromhex("cafebabe00000045"))
        payload["lib/protos.jar"] = (jar.getvalue(), 0o644)
        for name in ("truffle-runtime", "truffle-compiler", "dap"):
            payload[f"lib/runtime/{name}-{graal['release']}.jar"] = (b"fixture", 0o644)
    payload.update(files_change or {})
    sums = {name: hashlib.sha256(data).hexdigest() for name, (data, _) in payload.items()}
    if sums_change:
        sums_change(sums)
    payload["SHA256SUMS"] = ("".join(f"{digest}  {name}\n" for name, digest in sums.items()).encode(), 0o644)
    archive = directory / value["distribution"]["file"]
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", UserWarning)
        with zipfile.ZipFile(archive, "w") as handle:
            for name, (data, mode) in payload.items():
                info = zipfile.ZipInfo(root + "/" + name)
                info.create_system = 3
                info.external_attr = (stat.S_IFREG | mode) << 16
                handle.writestr(info, data)
            for name, mode in entries:
                info = zipfile.ZipInfo(root + "/" + name)
                info.create_system = 3
                info.external_attr = mode << 16
                handle.writestr(info, b"unsafe")
    value["distribution"]["sha256"] = a.sha256(archive)
    if profile == "jvm":
        (directory / "ffm-provider.jar").write_bytes(b"provider")
        value["provider"]["sha256"] = a.sha256(directory / "ffm-provider.jar")
    else:
        (directory / (archive.name + ".sha256")).write_text(a.sha256(archive) + "  " + archive.name + "\n")
    (directory / "manifest.json").write_bytes(a.canonical(value))
    return archive, value


class ArtifactTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.git = patch.object(a.verify_portable, "run_git", return_value=REVISION)
        self.git.start()
        self.addCleanup(self.git.stop)

    def test_both_profiles_and_extraction(self):
        for profile in a.PRODUCERS:
            bundle = self.root / profile
            bundle.mkdir()
            archive, value = synthetic_archive(bundle, profile)
            checked, files = a.verify_bundle(bundle, a.document_hash(value), REVISION, 123, 1, profile)
            self.assertEqual(value, checked)
            installed = self.root / (profile + "-installed")
            installed.mkdir()
            (installed / "install").mkdir()
            a.validate_native.extract_preserving_modes(archive, installed / "install")
            if profile == "jvm":
                (installed / "ffm-provider.jar").write_bytes(b"provider")
            a.verify_installed(installed, value)
            launcher = installed / "install" / a.distribution_root(value) / "bin/protos"
            launcher.chmod(0o644)
            with self.assertRaises(ValueError):
                a.verify_installed(installed, value)
            self.assertTrue(files)

    def test_prepare_reuses_archive_verifiers_and_modes(self):
        for profile in a.PRODUCERS:
            bundle = self.root / profile
            bundle.mkdir()
            _, value = synthetic_archive(bundle, profile)
            args = argparse.Namespace(
                profile=profile, bundle=bundle,
                manifest_sha256=a.document_hash(value), producer_attempt=1,
                output=self.root / ("prepared-" + profile),
                run_id=123, attempt=2,
            )
            with patch.object(a, "candidate", return_value=REVISION), \
                    patch.dict(os.environ, {}, clear=True):
                a.prepare(args)

            self.assertEqual({profile}, {p.name for p in args.output.iterdir()})
            directory = args.output / profile
            self.assertEqual(value, a.read_json(directory / "manifest.json"))
            a.verify_installed(directory, value)
            self.assertEqual(
                {"manifest.json", "install", "ffm-provider.jar"}
                if profile == "jvm" else {"manifest.json", "install"},
                {p.name for p in directory.iterdir()},
            )

    def test_native_regressions_use_exact_producer_executable(self):
        native_bundle = self.root / "native-regressions"
        jvm_bundle = self.root / "jvm-regressions"

        native_bundle.mkdir()
        jvm_bundle.mkdir()

        native_archive, native_manifest = synthetic_archive(
            native_bundle, "native")
        jvm_archive, jvm_manifest = synthetic_archive(
            jvm_bundle, "jvm")

        arguments = argparse.Namespace(
            bundle=native_bundle,
            manifest_sha256=a.document_hash(native_manifest),
            producer_attempt=1,
            jvm_bundle=jvm_bundle,
            jvm_manifest_sha256=a.document_hash(jvm_manifest),
            jvm_producer_attempt=1,
            run_id=123,
            attempt=2,
        )

        native_before = a.snapshot(native_bundle)
        jvm_before = a.snapshot(jvm_bundle)

        for outcome in (
                "pass", "failure", "native-mutation",
                "jvm-mutation", "jvm-mode-mutation"):
            with self.subTest(outcome=outcome):

                def execute(command, *, cwd, check):
                    self.assertEqual(
                        ["bash", str(a.ROOT / "scripts/native-test.sh")],
                        command[:2],
                    )
                    self.assertEqual(4, len(command))
                    self.assertEqual(a.ROOT, cwd)
                    self.assertTrue(check)

                    executable = Path(command[2])
                    launcher = Path(command[3])

                    self.assertEqual("protos-native", executable.name)
                    self.assertEqual(
                        native_manifest["nativeExecutableSha256"],
                        a.sha256(executable),
                    )
                    self.assertEqual("protos", launcher.name)
                    self.assertEqual(b"launcher", launcher.read_bytes())

                    self.assertTrue(os.access(executable, os.X_OK))
                    self.assertTrue(os.access(launcher, os.X_OK))

                    self.assertFalse(executable.is_relative_to(native_bundle))
                    self.assertFalse(launcher.is_relative_to(jvm_bundle))

                    self.assertTrue(
                        (launcher.parent.parent / "lib/protos.jar").is_file()
                    )

                    self.assertFalse(
                        (launcher.parent.parent / "libexec/protos-native").exists()
                    )

                    if outcome == "failure":
                        raise subprocess.CalledProcessError(1, command)

                    if outcome == "native-mutation":
                        executable.write_bytes(b"mutated executable")

                    if outcome == "jvm-mutation":
                        launcher.write_bytes(b"mutated launcher")

                    if outcome == "jvm-mode-mutation":
                        launcher.chmod(0o700)

                with patch.object(
                        a, "candidate", return_value=REVISION), \
                        patch.dict(os.environ, {}, clear=True), \
                        patch.object(
                            a.subprocess, "run",
                            side_effect=execute) as run:

                    if outcome == "pass":
                        a.test_native(arguments)

                    elif outcome == "failure":
                        with self.assertRaises(
                                subprocess.CalledProcessError):
                            a.test_native(arguments)

                    else:
                        with self.assertRaises(ValueError):
                            a.test_native(arguments)

                    run.assert_called_once()

                self.assertEqual(native_before, a.snapshot(native_bundle))
                self.assertEqual(jvm_before, a.snapshot(jvm_bundle))

        for changes in (
                {"jvm_bundle": self.root / "missing"},
                {"jvm_bundle": native_bundle,
                 "jvm_manifest_sha256": a.document_hash(native_manifest)},
                {"jvm_manifest_sha256": "0" * 64},
                {"jvm_producer_attempt": 2},
                {"jvm_producer_attempt": 3},
                {"manifest_sha256": "0" * 64}):
            with self.subTest(changes=changes):
                invalid = argparse.Namespace(
                    **(vars(arguments) | changes)
                )

                with patch.object(
                        a, "candidate", return_value=REVISION), \
                        patch.dict(os.environ, {}, clear=True), \
                        patch.object(a.subprocess, "run") as run:
                    with self.assertRaises((ValueError, OSError)):
                        a.test_native(invalid)

                    run.assert_not_called()

        self.assertEqual(
            native_manifest["distribution"]["sha256"],
            a.sha256(native_archive),
        )
        self.assertEqual(
            jvm_manifest["distribution"]["sha256"],
            a.sha256(jvm_archive),
        )

    def test_prepare_rejects_wrong_profile_and_producer_attempt(self):
        bundle = self.root / "jvm"
        bundle.mkdir()
        _, value = synthetic_archive(bundle, "jvm")

        for profile, producer_attempt in (("native", 1), ("jvm", 2), ("jvm", 3)):
            args = argparse.Namespace(
                profile=profile, bundle=bundle,
                manifest_sha256=a.document_hash(value),
                producer_attempt=producer_attempt,
                output=self.root / "rejected", run_id=123, attempt=2,
            )
            with patch.object(a, "candidate", return_value=REVISION), \
                    patch.dict(os.environ, {}, clear=True), self.assertRaises(ValueError):
                a.prepare(args)
            self.assertFalse(args.output.exists())

    def test_prepare_rejects_symlink_output(self):
        bundle = self.root / "jvm"
        bundle.mkdir()
        _, value = synthetic_archive(bundle, "jvm")
        actual = self.root / "actual"
        actual.mkdir()
        output = self.root / "redirected"
        output.symlink_to(actual, target_is_directory=True)
        args = argparse.Namespace(
            profile="jvm", bundle=bundle,
            manifest_sha256=a.document_hash(value),
            producer_attempt=1, output=output,
            run_id=123, attempt=1,
        )
        with patch.object(a, "candidate", return_value=REVISION), \
                patch.dict(os.environ, {}, clear=True), self.assertRaisesRegex(ValueError, "symlink"):
            a.prepare(args)
        self.assertEqual([], list(actual.iterdir()))

    def test_candidate_checks_sha_and_clean_checkout(self):
        with patch.dict(os.environ, {"GITHUB_SHA": REVISION}), \
                patch.object(a.build_portable, "git", side_effect=[REVISION, ""]):
            self.assertEqual(REVISION, a.candidate())
        for responses in (["b" * 40], [REVISION, " M README.md"]):
            with patch.dict(os.environ, {"GITHUB_SHA": REVISION}), \
                    patch.object(a.build_portable, "git", side_effect=responses), self.assertRaises(ValueError):
                a.candidate()

    def test_validated_revision_is_the_tested_source_not_the_event_sha(self):
        # GITHUB034: the prospective validated commit differs from GITHUB_SHA.
        validated = "c" * 40
        environment = {"GITHUB_SHA": REVISION, "PROTOS_VALIDATED_REVISION": validated}
        with patch.dict(os.environ, environment), \
                patch.object(a.build_portable, "git", side_effect=[validated, ""]):
            self.assertEqual(validated, a.candidate())
        with patch.dict(os.environ, environment), \
                patch.object(a.build_portable, "git", side_effect=[REVISION]), self.assertRaises(ValueError):
            a.candidate()
        workflow = (a.ROOT / ".github/workflows/interop.yml").read_text(encoding="utf-8")
        self.assertIn("uses: ./.github/actions/validated-revision", workflow)
        self.assertIn('test "$(git rev-parse HEAD)" = "$PROTOS_VALIDATED_REVISION"', workflow)
        self.assertIn("--env PROTOS_VALIDATED_REVISION", workflow)
        self.assertIn('--revision "$PROTOS_VALIDATED_REVISION"', workflow)
        self.assertNotIn('--revision "$GITHUB_SHA"', workflow)

    def test_output_boundaries_and_stale_directory(self):
        stale = self.root / "stale"
        stale.mkdir()
        (stale / "old").write_text("old")
        for output, producer in ((stale, False), (self.root / "producer", True), (a.ROOT / "prepared", False)):
            with self.subTest(output=output), self.assertRaises(ValueError):
                a.new_output(output, producer)

    def test_metadata_rejections(self):
        for profile in a.PRODUCERS:
            for source, runtime in (({"source_dirty": "true"}, {}), ({"artifact_kind": "wrong"}, {}),
                                    ({"public_release": "true"}, {}), ({"source_revision": "0" * 40}, {}),
                                    ({}, {"distribution_format": "wrong"}), ({}, {"graalvm_release": "wrong"})):
                archive, value = synthetic_archive(self.root, profile, source, runtime)
                with self.subTest(profile=profile, source=source, runtime=runtime), \
                        self.assertRaises((ValueError, SystemExit, a.build_artifact_set.ArtifactSetError)):
                    a.verify_distribution(archive, value)

    def test_unsafe_duplicate_special_and_colliding_entries(self):
        for entry in (("../escape", stat.S_IFREG | 0o644), ("/absolute", stat.S_IFREG | 0o644),
                      ("a//b", stat.S_IFREG | 0o644), ("bin/protos", stat.S_IFREG | 0o755),
                      ("link", stat.S_IFLNK | 0o777), ("fifo", stat.S_IFIFO | 0o644),
                      ("bin/protos/child", stat.S_IFREG | 0o644)):
            archive, value = synthetic_archive(self.root, "native", entries=[entry])
            with self.subTest(entry=entry), self.assertRaises(ValueError):
                a.verify_distribution(archive, value)

    def test_internal_checksum_and_executable_failures(self):
        for change in (lambda sums: sums.pop("README.md"), lambda sums: sums.update({"README.md": "0" * 64})):
            archive, value = synthetic_archive(self.root, "native", sums_change=change)
            with self.assertRaises(ValueError):
                a.verify_distribution(archive, value)
        archive, value = synthetic_archive(self.root, "native", files_change={"bin/protos": (b"launcher", 0o644)})
        with self.assertRaises((ValueError, SystemExit)):
            a.verify_distribution(archive, value)
        archive, value = synthetic_archive(self.root, "native")
        value["nativeExecutableSha256"] = "0" * 64
        with self.assertRaises(ValueError):
            a.verify_distribution(archive, value)

    def test_bundle_inventory_digests_and_manifest_hash(self):
        for profile in a.PRODUCERS:
            directory = self.root / profile
            directory.mkdir()
            archive, value = synthetic_archive(directory, profile)
            digest = a.document_hash(value)
            with self.assertRaises(ValueError):
                a.verify_bundle(directory, "0" * 64, REVISION, 123, 1, profile)
            extra = directory / "extra"
            extra.write_text("unexpected")
            with self.assertRaises(ValueError):
                a.verify_bundle(directory, digest, REVISION, 123, 1, profile)
            extra.unlink()
            if profile == "jvm":
                (directory / "ffm-provider.jar").write_bytes(b"corrupt")
            else:
                (directory / (archive.name + ".sha256")).write_text("0" * 64 + "  " + archive.name + "\n")
            with self.assertRaises(ValueError):
                a.verify_bundle(directory, digest, REVISION, 123, 1, profile)

    def test_archive_corruption_and_missing_file(self):
        archive, value = synthetic_archive(self.root, "jvm")
        archive.write_bytes(b"corrupt")
        with self.assertRaises(ValueError):
            a.verify_bundle(self.root, a.document_hash(value), REVISION, 123, 1, "jvm")
        archive.unlink()
        with self.assertRaises((ValueError, OSError)):
            a.verify_bundle(self.root, a.document_hash(value), REVISION, 123, 1, "jvm")

    def test_bundle_rejects_symlink_and_outer_checksum_syntax(self):
        archive, value = synthetic_archive(self.root, "native")
        checksum = archive.with_suffix(".zip.sha256")
        original = checksum.read_bytes()
        for data in (b"malformed", ("0" * 64 + "  another.zip\n").encode()):
            checksum.write_bytes(data)
            with self.assertRaises(SystemExit):
                a.verify_bundle(self.root, a.document_hash(value), REVISION, 123, 1, "native")
        checksum.write_bytes(original)
        target = self.root / "saved-checksum"
        checksum.rename(target)
        checksum.symlink_to(target)
        with self.assertRaises(ValueError):
            a.verify_bundle(self.root, a.document_hash(value), REVISION, 123, 1, "native")

    def test_producer_builds_provider_once_without_running_foreign_tests(self):
        for profile in a.PRODUCERS:
            source = self.root / (profile + "-source")
            source.mkdir()
            archive, value = synthetic_archive(source, profile)
            output = self.root / (profile + "-output")
            output.mkdir()
            binary = self.root / "target/native/protos"
            binary.parent.mkdir(parents=True, exist_ok=True)
            binary.write_bytes(b"tested Native")
            def compile_provider(javac, jar, provider, scratch, *, sdk_jar):
                self.assertEqual("fixture-javac", javac)
                self.assertEqual(source / "protos.jar", jar)
                self.assertEqual(source / "sdk.jar", sdk_jar)
                self.assertEqual(output / "ffm-provider.jar", provider)
                provider.write_bytes(b"provider")
                return provider

            with patch.object(a, "ROOT", self.root), patch.object(a, "candidate", return_value=REVISION), \
                    patch.object(a, "run_identity", return_value=(123, 1)), \
                    patch.object(a, "verify_distribution"), \
                    patch.object(a.verify_portable, "verify"), \
                    patch.object(a, "new_output", return_value=output), \
                    patch.object(a.build_portable, "build", return_value=archive) as jvm, \
                    patch.object(a.build_native, "build", return_value=archive) as native, \
                    patch.dict(os.environ, {}, clear=True), \
                    patch.object(a.shutil, "which", return_value="fixture-javac"), \
                    patch.object(a.build_ffm_provider, "javac_major",
                                 return_value=a.build_ffm_provider.RELEASE), \
                    patch.object(a.build_ffm_provider, "protos_jar_from",
                                 return_value=source / "protos.jar") as product, \
                    patch.object(a.build_ffm_provider, "sdk_api_jar_from",
                                 return_value=source / "sdk.jar") as sdk, \
                    patch.object(a.build_ffm_provider, "build_provider_jar",
                                 side_effect=compile_provider) as compile, \
                    patch.object(a.subprocess, "run") as run:
                a.produce(profile, output)
            selected, other = (jvm, native) if profile == "jvm" else (native, jvm)
            selected.assert_called_once()
            self.assertFalse(selected.call_args.args[0].allow_dirty)
            self.assertTrue(selected.call_args.args[0].skip_project_build)
            self.assertFalse(selected.call_args.args[0].public_prerelease)
            self.assertIsNone(selected.call_args.args[0].release_baseline)
            other.assert_not_called()
            run.assert_not_called()
            expected = 1 if profile == "jvm" else 0
            self.assertEqual(expected, compile.call_count)
            self.assertEqual(expected, product.call_count)
            self.assertEqual(expected, sdk.call_count)

            if profile == "jvm":
                self.assertEqual(
                    b"provider",
                    (output / "ffm-provider.jar").read_bytes(),
                )
                document = a.read_json(output / "manifest.json")
                self.assertEqual(
                    a.sha256(output / "ffm-provider.jar"),
                    document["provider"]["sha256"],
                )


class JavaBuildTransferTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

        self.producer = self.root / "producer"
        self.consumer = self.root / "consumer"

        self.source = self.producer / "target"
        self.destination = self.consumer / "target"

        self.source.mkdir(parents=True)
        self.destination.mkdir(parents=True)

        self.bundle = self.source / "ci-java-build"

        payload = {
            "classes/com/guillermomolina/protos/cli/ProtosCli.class":
                (bytes.fromhex("cafebabe00000045"), 0o644),
            "classes/example/Resource.txt":
                (b"compiled resource", 0o644),
            "test-classes/example/ExampleTest.class":
                (b"compiled test", 0o644),
            "generated-sources/example/Generated.java":
                (b"final class Generated {}", 0o644),
            "runtime/example-runtime.jar":
                (b"runtime dependency", 0o644),
            "maven-archiver/pom.properties":
                (b"artifactId=protos\n", 0o644),
            "native-libs/libprotos_posix_process.so":
                (b"compiled shared library", 0o755),
            j.jar_name():
                (b"packaged JVM product", 0o644),
        }

        self.expected_files = {}

        for relative, (data, mode) in payload.items():
            path = self.source / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            path.chmod(mode)

            self.expected_files["target/" + relative] = (
                hashlib.sha256(data).hexdigest(),
                mode,
            )

        for relative in (
                "surefire-reports/TEST-example.xml",
                "java-test-shards/plan.json",
                "ci-logs/build.log",
                "native/protos",
                "other.jar"):
            path = self.source / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"not owned by the JVM build")

    def pack(self):
        with patch.object(j, "ROOT", self.producer), \
                patch.object(a, "ROOT", self.producer), \
                patch.object(a, "candidate", return_value=REVISION), \
                patch.dict(os.environ, {
                    "GITHUB_RUN_ID": "123",
                    "GITHUB_RUN_ATTEMPT": "1",
                }, clear=True), \
                patch("sys.stdout", new_callable=io.StringIO) as stdout:

            j.pack(self.bundle)

        self.document = a.read_json(self.bundle / "manifest.json")
        self.digest = a.sha256(self.bundle / "manifest.json")

        self.assertIn(
            "manifest_sha256=" + self.digest,
            stdout.getvalue(),
        )
        self.assertIn("producer_attempt=1", stdout.getvalue())

        return self.document

    def arguments(self, **changes):
        values = {
            "bundle": self.bundle,
            "manifest_sha256": self.digest,
            "producer_attempt": 1,
            "run_id": 123,
            "attempt": 2,
        }

        values.update(changes)

        return argparse.Namespace(**values)

    def invoke(self, operation, **changes):
        with patch.object(j, "ROOT", self.consumer), \
                patch.object(a, "ROOT", self.consumer), \
                patch.object(a, "candidate", return_value=REVISION), \
                patch.dict(os.environ, {}, clear=True), \
                patch("sys.stdout", new_callable=io.StringIO):

            return operation(self.arguments(**changes))

    def rewrite_manifest(self, document):
        path = self.bundle / "manifest.json"
        path.write_bytes(a.canonical(document))
        self.digest = a.sha256(path)

    def assert_no_admitted_outputs(self):
        for name in j.owned_names():
            self.assertFalse(
                os.path.lexists(self.destination / name),
                "failed restore admitted an output: " + name,
            )

    def test_exact_pack_restore_and_verify(self):
        document = self.pack()

        self.assertEqual(j.SCHEMA, document["schema"])
        self.assertEqual(a.REPOSITORY, document["repository"])
        self.assertEqual(REVISION, document["revision"])
        self.assertEqual(a.version(), document["implementationVersion"])
        self.assertEqual(123, document["runId"])
        self.assertEqual(1, document["producerAttempt"])

        archive = self.bundle / j.ARCHIVE

        self.assertEqual(
            {"manifest.json", j.ARCHIVE},
            {path.name for path in self.bundle.iterdir()},
        )

        self.assertEqual(
            a.sha256(archive),
            document["archive"]["sha256"],
        )

        self.assertEqual(
            self.expected_files,
            j.archive_inventory(archive),
        )

        self.assertEqual(
            self.expected_files,
            j.inventory(self.source),
        )

        log = self.destination / "ci-logs" / "existing.log"
        log.parent.mkdir()
        log.write_bytes(b"consumer log")

        self.invoke(j.restore)

        self.assertEqual(
            self.expected_files,
            j.inventory(self.destination),
        )

        self.assertEqual(b"consumer log", log.read_bytes())

        for name in (
                "surefire-reports", "native",
                "java-test-shards", "other.jar"):
            self.assertFalse((self.destination / name).exists())

        self.assertEqual(
            0o755,
            stat.S_IMODE(
                (self.destination /
                 "native-libs/libprotos_posix_process.so").stat().st_mode
            ),
        )

        self.invoke(j.verify)

    def test_missing_required_output_prevents_packaging(self):
        for relative in (
                *j.required_files(),
                "test-classes/example/ExampleTest.class",
                "generated-sources/example/Generated.java",
                "runtime/example-runtime.jar"):
            path = self.source / relative
            saved = path.read_bytes()
            mode = stat.S_IMODE(path.stat().st_mode)

            path.unlink()

            try:
                with self.subTest(relative=relative):
                    with self.assertRaises((ValueError, OSError)):
                        self.pack()

                    self.assertFalse(
                        (self.bundle / "manifest.json").exists())
            finally:
                path.write_bytes(saved)
                path.chmod(mode)

    def test_source_symlink_is_not_packaged(self):
        path = self.source / "classes/example/Resource.txt"
        outside = self.root / "outside.txt"
        outside.write_bytes(path.read_bytes())
        path.unlink()
        path.symlink_to(outside)

        with self.assertRaises(ValueError):
            self.pack()

        self.assertFalse(
            (self.bundle / "manifest.json").exists())

    def test_restore_refuses_existing_build_outputs(self):
        self.pack()

        for name in j.owned_names():
            existing = self.destination / name
            existing.write_bytes(b"existing build output")

            try:
                with self.subTest(name=name):
                    with self.assertRaisesRegex(
                            ValueError, "refusing to overwrite"):
                        self.invoke(j.restore)

                    self.assertEqual(
                        b"existing build output",
                        existing.read_bytes(),
                    )

                    for other in j.owned_names():
                        if other != name:
                            self.assertFalse(
                                os.path.lexists(self.destination / other))
            finally:
                existing.unlink()

        self.assert_no_admitted_outputs()

    def test_restore_refuses_dangling_output_symlink(self):
        self.pack()

        destination = self.destination / "classes"
        destination.symlink_to(self.root / "nonexistent")

        with self.assertRaisesRegex(
                ValueError, "refusing to overwrite"):
            self.invoke(j.restore)

        self.assertTrue(destination.is_symlink())
        self.assertFalse(destination.exists())

    def test_producer_identity_rejection(self):
        original = self.pack()

        mutations = (
            dict(schema="unknown"),
            dict(repository="another/repository"),
            dict(revision="b" * 40),
            dict(implementationVersion="0.0.0-SNAPSHOT"),
            dict(runId=124),
            dict(producerAttempt=2),
            dict(producerAttempt=True),
            dict(archive={"file": "other.zip", "sha256": "0" * 64}),
            dict(unexpected=True),
        )

        for change in mutations:
            document = copy.deepcopy(original)
            document.update(change)
            self.rewrite_manifest(document)

            with self.subTest(change=change):
                with self.assertRaises(ValueError):
                    self.invoke(j.restore)

                self.assert_no_admitted_outputs()

        self.rewrite_manifest(original)

        for changes in (
                dict(manifest_sha256="0" * 64),
                dict(manifest_sha256="invalid"),
                dict(run_id=124),
                dict(producer_attempt=2),
                dict(producer_attempt=3),
                dict(attempt=0)):
            with self.subTest(arguments=changes):
                with self.assertRaises(ValueError):
                    self.invoke(j.restore, **changes)

                self.assert_no_admitted_outputs()

        self.invoke(j.restore)
        self.invoke(j.verify)

    def test_noncanonical_manifest_is_rejected(self):
        self.pack()

        manifest = self.bundle / "manifest.json"
        manifest.write_bytes(manifest.read_bytes() + b" ")
        self.digest = a.sha256(manifest)

        with self.assertRaisesRegex(ValueError, "canonical JSON"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_modified_archive_rejected_before_restoration(self):
        self.pack()
        archive = self.bundle / j.ARCHIVE

        with archive.open("ab") as stream:
            stream.write(b"changed archive")

        with self.assertRaisesRegex(ValueError, "archive hash mismatch"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_unexpected_bundle_member_is_rejected(self):
        self.pack()
        (self.bundle / "unexpected.txt").write_bytes(b"unexpected")

        with self.assertRaisesRegex(ValueError, "bundle inventory"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_archive_symlink_is_rejected(self):
        self.pack()

        archive = self.bundle / j.ARCHIVE
        saved = self.root / "saved.zip"
        archive.rename(saved)
        archive.symlink_to(saved)

        with self.assertRaisesRegex(ValueError, "ordinary file"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def rewrite_archive(self, omit=None, additional=None,
                        duplicate=None, recompute_sums=False):
        archive = self.bundle / j.ARCHIVE
        replacement = self.root / "replacement.zip"

        with zipfile.ZipFile(archive) as source:
            entries = [
                (info, source.read(info))
                for info in source.infolist()
                if info.filename != omit
            ]

        if additional is not None:
            entries.append(additional)

        if duplicate is not None:
            entries.append(next(
                (info, data)
                for info, data in entries
                if info.filename == duplicate
            ))

        if recompute_sums:
            entries = [
                (info, data) for info, data in entries
                if info.filename != "target/SHA256SUMS"
            ]

            sums = "".join(
                hashlib.sha256(data).hexdigest()
                + "  " + info.filename.removeprefix("target/")
                + "\n"
                for info, data in sorted(
                    entries, key=lambda item: item[0].filename)
                if not info.is_dir()
            )

            info = zipfile.ZipInfo("target/SHA256SUMS")
            info.create_system = 3
            info.external_attr = (stat.S_IFREG | 0o644) << 16

            entries.append((info, sums.encode("utf-8")))

        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)

            with zipfile.ZipFile(replacement, "w") as handle:
                for info, data in entries:
                    handle.writestr(info, data)

        replacement.replace(archive)

        document = copy.deepcopy(self.document)
        document["archive"]["sha256"] = a.sha256(archive)
        self.rewrite_manifest(document)

    def archive_entry(self, name, mode=stat.S_IFREG | 0o644):
        info = zipfile.ZipInfo(name)
        info.create_system = 3
        info.external_attr = mode << 16

        return info, b"fixture entry"

    def test_archive_internal_checksum_rejection(self):
        self.pack()

        self.rewrite_archive(
            additional=self.archive_entry(
                "target/classes/unrecorded.class"),
        )

        with self.assertRaisesRegex(ValueError, "checksum"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_archive_duplicate_entry_rejection(self):
        self.pack()

        self.rewrite_archive(
            duplicate="target/" + j.jar_name(),
        )

        with self.assertRaisesRegex(ValueError, "duplicate ZIP"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_archive_unowned_output_rejected_even_with_valid_hashes(self):
        self.pack()

        self.rewrite_archive(
            additional=self.archive_entry(
                "target/surefire-reports/TEST-example.xml"),
            recompute_sums=True,
        )

        with self.assertRaisesRegex(ValueError, "unexpected JVM build member"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_archive_missing_output_rejected_even_with_valid_hashes(self):
        self.pack()

        self.rewrite_archive(
            omit="target/" + j.jar_name(),
            recompute_sums=True,
        )

        with self.assertRaisesRegex(ValueError, "missing JVM build file"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_archive_nonordinary_entry_rejected(self):
        self.pack()

        self.rewrite_archive(
            additional=self.archive_entry(
                "target/classes/nonordinary",
                stat.S_IFLNK | 0o777),
            recompute_sums=True,
        )

        with self.assertRaisesRegex(ValueError, "symlink or special"):
            self.invoke(j.restore)

        self.assert_no_admitted_outputs()

    def test_consumer_mutation_of_bytes_modes_and_inventory(self):
        self.pack()
        self.invoke(j.restore)
        self.invoke(j.verify)

        path = self.destination / "classes/example/Resource.txt"
        original = path.read_bytes()
        original_mode = stat.S_IMODE(path.stat().st_mode)

        path.write_bytes(b"mutated")

        with self.assertRaisesRegex(ValueError, "outputs mutated"):
            self.invoke(j.verify)

        path.write_bytes(original)

        path.chmod(0o600)

        with self.assertRaisesRegex(ValueError, "outputs mutated"):
            self.invoke(j.verify)

        path.chmod(original_mode)

        extra = self.destination / "classes/unexpected.class"
        extra.write_bytes(b"new class")

        with self.assertRaisesRegex(ValueError, "outputs mutated"):
            self.invoke(j.verify)

        extra.unlink()
        path.unlink()

        with self.assertRaisesRegex(ValueError, "outputs mutated"):
            self.invoke(j.verify)

        path.write_bytes(original)
        path.chmod(original_mode)

        self.invoke(j.verify)

    def test_unrelated_execution_outputs_do_not_invalidate_build(self):
        self.pack()
        self.invoke(j.restore)

        for relative in (
                "surefire-reports/TEST-example.xml",
                "java-test-shards/plan.json",
                "ci-logs/consumer.log",
                "native/protos"):
            path = self.destination / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"consumer execution evidence")

        self.invoke(j.verify)


class IsolationTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def observation(self, command, **kwargs):
        self.assertEqual(dict(capture_output=True, text=True, check=True, timeout=30), kwargs)
        expected = environment()
        values = {"rpm": "\n".join(reversed(expected["packages"])) + "\n",
                  "sway": expected["swayVersion"],
                  "wl-copy": expected["wlClipboardVersion"].splitlines()[0],
                  "wl-paste": expected["wlClipboardVersion"].splitlines()[1],
                  "java": expected["javaVersion"]}
        value = values[command[0]] + "\n"
        # Java and other tools may report a version on stderr.
        return subprocess.CompletedProcess(command, 0, "" if command[0] == "java" else value,
                                           value if command[0] == "java" else "")

    def test_actual_environment_observations(self):
        expected = environment()
        with patch.object(w.Path, "read_text", return_value='VERSION_ID="44"\n'), \
                patch.object(a.build_native, "toolchain", return_value=a.TOOLCHAIN), \
                patch.object(w.subprocess, "run", side_effect=self.observation) as run:
            actual = w.environment(expected["imageId"])
        self.assertEqual(expected, actual)
        self.assertEqual(["rpm", "sway", "wl-copy", "wl-paste", "java"],
                         [call.args[0][0] for call in run.call_args_list])
        a.validate_environment(actual, a.ENVIRONMENT)

    def test_observation_failures_prevent_execution_and_retain_diagnostics(self):
        for executable in ("rpm", "sway", "wl-copy", "wl-paste", "java"):
            for failure in ("missing", "nonzero", "timeout", "empty"):
                with self.subTest(executable=executable, failure=failure):
                    def observe(command, **kwargs):
                        if command[0] != executable:
                            return self.observation(command, **kwargs)
                        self.assertEqual(30, kwargs["timeout"])
                        self.assertTrue(kwargs["check"])
                        if failure == "missing":
                            raise FileNotFoundError(executable)
                        if failure == "nonzero":
                            raise subprocess.CalledProcessError(1, command)
                        if failure == "timeout":
                            raise subprocess.TimeoutExpired(command, kwargs["timeout"])
                        return subprocess.CompletedProcess(command, 0, " \n", "\t")

                    args = argparse.Namespace(prepared=self.root / "prepared",
                                              output=self.root / (executable + "-" + failure),
                                              profile="jvm", artifact_id=101,
                                              manifest_sha256=a.document_hash(manifest("jvm")),
                                              producer_attempt=1,
                                              image_id=environment()["imageId"])
                    with patch.dict(os.environ, {"GITHUB_SHA": REVISION, "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1"}), \
                            patch.object(w.os, "geteuid", return_value=1000), \
                            patch.object(w.Path, "read_text", return_value='VERSION_ID="44"\n'), \
                            patch.object(a.build_native, "toolchain", return_value=a.TOOLCHAIN), \
                            patch.object(w.clipboard_wayland, "compositor_tools", return_value=[]), \
                            patch.object(w.subprocess, "run", side_effect=observe), \
                            patch.object(w, "run_profile") as profile:
                        self.assertEqual(1, w.execute(args))
                    profile.assert_not_called()
                    result = a.read_json(args.output / "result.json")
                    self.assertEqual("FAIL", result["status"])
                    self.assertIsNone(result["result"])
                    diagnostic = (args.output / "jvm-error.log").read_text()
                    self.assertIn(executable, diagnostic)
                    self.assertIn({"missing": "FileNotFoundError", "nonzero": "CalledProcessError",
                                   "timeout": "TimeoutExpired", "empty": "empty environment observation"}[failure],
                                  diagnostic)

    def test_guest_profiles_cache_and_parent_path(self):
        parent_path = os.environ.get("PATH")
        for profile in a.PRODUCERS:
            directory = self.root / profile
            directory.mkdir()
            with patch.dict(os.environ, {key: "poison" for key in w.JAVA_VARIABLES}):
                launcher, env = w.guest(profile, self.root, manifest(profile), directory)
            self.assertEqual(parent_path, os.environ.get("PATH"))
            self.assertTrue(Path(env["XDG_CACHE_HOME"]).is_dir())
            (Path(env["XDG_CACHE_HOME"]) / "writable").write_text("yes")
            if profile == "jvm":
                self.assertEqual(["--foreign-provider-path", str(self.root / "ffm-provider.jar")], launcher[1:])
            else:
                self.assertEqual(1, len(launcher))
                self.assertTrue(all(key not in env for key in w.JAVA_VARIABLES))
                self.assertIsNone(w.shutil.which("java", path=env["PATH"]))
                self.assertIsNone(w.shutil.which("mvn", path=env["PATH"]))

    def test_real_verdict_checks_and_failure_diagnostics(self):
        def result():
            value = w.clipboard_wayland.Result()
            value.stdout = b"CLIPBOARD-WAYLAND-PASS\n"
            value.returncode = 0
            return value
        for profile in a.PRODUCERS:
            for change in ({}, {"stderr": b"warning"}, {"stdout": b"wrong"}, {"returncode": 1},
                           {"problems": ["timeout"]}, {"problems": ["unsupported protocol"]}):
                outcome = result()
                for key, value in change.items():
                    setattr(outcome, key, value)
                with patch.object(a, "verify_installed"), patch.object(a, "snapshot", return_value={}), \
                        patch.object(w, "guest", return_value=(["launcher"], {})), \
                        patch.object(w.clipboard_wayland, "run_compositor", return_value=outcome) as run:
                    record = w.run_profile(profile, self.root, manifest(profile), self.root, [])
                self.assertEqual("FAIL" if change else "PASS", record["status"])
                cwd = run.call_args.args[3]
                self.assertFalse(cwd.is_relative_to(a.ROOT))
                self.assertNotEqual(cwd, self.root)
                self.assertEqual(600, run.call_args.kwargs["timeout"])

    def test_missing_tools_timeout_and_mutation_fail(self):
        for missing, side_effect in ((["sway"], None), ([], subprocess.TimeoutExpired("sway", 600))):
            with patch.object(a, "verify_installed"), patch.object(a, "snapshot", return_value={}), \
                    patch.object(w, "guest", return_value=(["launcher"], {})), \
                    patch.object(w.clipboard_wayland, "run_compositor", side_effect=side_effect):
                record = w.run_profile("jvm", self.root, manifest("jvm"), self.root, missing)
            self.assertEqual("FAIL", record["status"])
        outcome = w.clipboard_wayland.Result()
        outcome.returncode, outcome.stdout = 0, b"CLIPBOARD-WAYLAND-PASS\n"
        with patch.object(a, "verify_installed"), \
                patch.object(a, "snapshot", side_effect=[{}, {"changed": ("digest", 0o644)}, {"changed": ("digest", 0o644)}]), \
                patch.object(w, "guest", return_value=(["launcher"], {})), \
                patch.object(w.clipboard_wayland, "run_compositor", return_value=outcome):
            self.assertEqual("FAIL", w.run_profile("native", self.root, manifest("native"), self.root, [])["status"])

    def test_only_selected_profile_attempted_and_failure_nonzero(self):
        prepared = self.root / "prepared"
        for profile in a.PRODUCERS:
            directory = prepared / profile
            directory.mkdir(parents=True)
            (directory / "manifest.json").write_bytes(a.canonical(manifest(profile)))

        for profile in a.PRODUCERS:
            for status in ("PASS", "FAIL"):
                document = evidence(profile)
                record = dict(document["result"], status=status)
                args = argparse.Namespace(
                    profile=profile, prepared=prepared,
                    output=self.root / (profile + "-" + status),
                    artifact_id=document["producer"]["artifactId"],
                    manifest_sha256=document["producer"]["manifestSha256"],
                    producer_attempt=1, image_id=environment()["imageId"],
                )
                with patch.dict(os.environ, {"GITHUB_SHA": REVISION, "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1"}), \
                        patch.object(w.os, "geteuid", return_value=1000), \
                        patch.object(w, "environment", return_value=environment()), \
                        patch.object(w.clipboard_wayland, "compositor_tools", return_value=[]), \
                        patch.object(w, "run_profile", return_value=record) as run:
                    self.assertEqual(0 if status == "PASS" else 1, w.execute(args))

                run.assert_called_once()
                self.assertEqual(profile, run.call_args.args[0])
                self.assertEqual(prepared / profile, run.call_args.args[1])
                actual = a.read_json(args.output / "result.json")
                self.assertEqual(profile, actual["profile"])
                self.assertEqual(status, actual["status"])
                if status == "PASS":
                    a.validate_result(actual, **expectations(document))

    def test_prepared_identity_mismatch_prevents_execution(self):
        directory = self.root / "prepared/jvm"
        directory.mkdir(parents=True)
        value = manifest("jvm")
        (directory / "manifest.json").write_bytes(a.canonical(value))
        for digest, producer_attempt in (("0" * 64, 1), (a.document_hash(value), 2)):
            args = argparse.Namespace(
                profile="jvm", prepared=directory.parent,
                output=self.root / ("invalid-" + str(producer_attempt)),
                artifact_id=101, manifest_sha256=digest,
                producer_attempt=producer_attempt, image_id=environment()["imageId"],
            )
            with patch.dict(os.environ, {"GITHUB_SHA": REVISION, "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "2"}), \
                    patch.object(w.os, "geteuid", return_value=1000), \
                    patch.object(w, "environment", return_value=environment()), \
                    patch.object(w.clipboard_wayland, "compositor_tools", return_value=[]), \
                    patch.object(w, "run_profile") as run:
                self.assertEqual(1, w.execute(args))
            run.assert_not_called()
            self.assertEqual("FAIL", a.read_json(args.output / "result.json")["status"])

    def test_actual_installed_file_mode_mutation_fails(self):
        bundle = self.root / "bundle"
        bundle.mkdir()
        archive, value = synthetic_archive(bundle, "native")
        prepared = self.root / "native"
        (prepared / "install").mkdir(parents=True)
        root = a.validate_native.extract_preserving_modes(archive, prepared / "install")
        (prepared / "manifest.json").write_bytes(a.canonical(value))
        def mutate(*args, **kwargs):
            (root / "README.md").chmod(0o600)
            result = w.clipboard_wayland.Result()
            result.returncode, result.stdout = 0, b"CLIPBOARD-WAYLAND-PASS\n"
            return result
        with patch.object(w.clipboard_wayland, "run_compositor", side_effect=mutate):
            record = w.run_profile("native", prepared, value, self.root, [])
        self.assertEqual("FAIL", record["status"])
        self.assertTrue(any("mutated" in problem for problem in record["problems"]))



class CompositorEnvironmentTests(unittest.TestCase):
    def test_external_tools_keep_host_path_without_changing_guest(self):
        from clipboard_tests import clipboard_wayland_compositor as c
        from unittest.mock import Mock

        host_path = "/opt/graalvm/bin:/usr/bin:/bin"
        guest_path = "/private/no-java-path"
        sway = Mock()
        copy_process = Mock()
        copy_process.poll.return_value = 0

        pasted = subprocess.CompletedProcess(
            ["wl-paste"], 0, c.EXTERNAL.encode("utf-8"), b"")

        with patch.dict(os.environ, {"PATH": host_path}), \
                patch.object(c.shutil, "which",
                             side_effect=lambda name: "/usr/bin/" + name), \
                patch.object(c, "_wayland_socket",
                             return_value=Path("wayland-0")), \
                patch.object(c.subprocess, "Popen",
                             side_effect=[sway, copy_process,
                                          OSError("guest launch probe")]) as launch, \
                patch.object(c.subprocess, "run",
                             return_value=pasted) as run:
            result = c.run_compositor(
                ["protos"], Path("clipboard.protos"), "PASS",
                Path.cwd(), {"PATH": guest_path})

        self.assertFalse(result.ok)
        self.assertEqual(3, launch.call_count)
        self.assertEqual(host_path, launch.call_args_list[0].kwargs["env"]["PATH"])
        self.assertEqual(host_path, launch.call_args_list[1].kwargs["env"]["PATH"])
        self.assertEqual(host_path, run.call_args.kwargs["env"]["PATH"])
        self.assertEqual(guest_path, launch.call_args_list[2].kwargs["env"]["PATH"])


    def test_early_guest_exit_preserves_diagnostics(self):
        from clipboard_tests import clipboard_wayland_compositor as c
        from unittest.mock import Mock

        sway = Mock()
        copy_process = Mock()
        copy_process.poll.return_value = 0

        guest = Mock()
        guest.poll.return_value = 17
        guest.returncode = 17
        guest.wait.return_value = 17

        def launch(command, **kwargs):
            if command[0] == "/usr/bin/sway":
                return sway
            if command[0] == "/usr/bin/wl-copy":
                return copy_process

            kwargs["stdout"].write(b"guest stdout\n")
            kwargs["stdout"].flush()
            kwargs["stderr"].write(b"guest failure diagnostic\n")
            kwargs["stderr"].flush()
            return guest

        pastes = [
            subprocess.CompletedProcess(
                ["wl-paste"], 0, c.EXTERNAL.encode("utf-8"), b""),
            subprocess.CompletedProcess(
                ["wl-paste"], 0, b"unexpected", b""),
        ]

        with (
            patch.object(c.shutil, "which",
                         side_effect=lambda name: "/usr/bin/" + name),
            patch.object(c, "_wayland_socket",
                         return_value=Path("wayland-0")),
            patch.object(c.subprocess, "Popen", side_effect=launch),
            patch.object(c.subprocess, "run", side_effect=pastes),
        ):
            result = c.run_compositor(
                ["protos"], Path("clipboard.protos"), "PASS",
                Path.cwd(), {})

        self.assertFalse(result.ok)
        self.assertEqual(17, result.returncode)
        self.assertEqual(b"guest stdout\n", result.stdout)
        self.assertEqual(b"guest failure diagnostic\n", result.stderr)
        self.assertIn("ended early with exit 17", " ".join(result.problems))
        self.assertIn("44 octets", " ".join(result.problems))
        guest.kill.assert_not_called()


class WorkflowProfileTests(unittest.TestCase):
    def test_locked_manifest_identity_is_storage_independent(self):
        workflow = (a.ROOT / ".github/workflows/interop.yml").read_text(
            encoding="utf-8")

        self.assertIn("docker buildx imagetools inspect --raw", workflow)
        self.assertIn('sha256sum "$RESULTS/image-manifest.json"', workflow)
        self.assertIn('${IMAGE_REFERENCE##*@}', workflow)
        self.assertIn('["config"]["digest"]', workflow)
        self.assertIn('test "$IMAGE_ID" = "$EXPECTED_ID"', workflow)
        self.assertIn("docker run --rm --pull=never", workflow)
        self.assertIn(
            "--tmpfs /tmp:rw,exec,nosuid,nodev,mode=1777", workflow)
        self.assertIn("Report failure diagnostics", workflow)
        self.assertIn(
            '"$IMAGE_REFERENCE" python3 /checkout/tools/ci_interop/wayland.py',
            workflow,
        )
        self.assertNotIn("docker image inspect --format", workflow)

    def test_profile_specific_artifact_names(self):
        workflow = (a.ROOT / ".github/workflows/interop.yml").read_text(
            encoding="utf-8")
        suffix = "-${{ github.sha }}-${{ github.run_id }}-${{ github.run_attempt }}"

        for kind in ("result", "diagnostics"):
            name = "name: interop-" + kind + "-${{ inputs.profile }}" + suffix
            self.assertEqual(1, workflow.count(name))
            self.assertNotIn("name: interop-" + kind + suffix, workflow)

        self.assertEqual(3, workflow.count('--profile "$PROFILE"'))
        self.assertEqual(1, workflow.count("artifact-ids: ${{ inputs.artifact-id }}"))
        self.assertNotIn("JVM_ARTIFACT_ID", workflow)
        self.assertNotIn("NATIVE_ARTIFACT_ID", workflow)


class ImageLockTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

        (self.root / ".github").mkdir()
        (self.root / "tools/ci_interop").mkdir(parents=True)
        self.containerfile = self.root / "tools/ci_interop/Containerfile"
        self.containerfile.write_text("FROM example\n")
        (self.root / "toolchain.json").write_bytes(
            (a.ROOT / "toolchain.json").read_bytes()
        )
        self.path = self.root / ".github/ci-interop-image-lock.json"
        self.lock = {
            "schema": "protos-ci-interop-image-lock-v1",
            "image": "ghcr.io/protoslang/protos-ci-interop@sha256:" + "a" * 64,
            "imageId": "sha256:" + "b" * 64,
            "containerfileSha256": a.sha256(self.containerfile),
            "graalvmBase": a.TOOLCHAIN["graalvm"]["container_image"],
        }

    def write_lock(self):
        self.path.write_bytes(a.canonical(self.lock))

    def test_exact_lock(self):
        self.write_lock()
        self.assertEqual(self.lock, a.locked_image(self.root))

    def test_changed_containerfile(self):
        self.write_lock()
        self.containerfile.write_text("FROM changed\n")
        with self.assertRaises(ValueError):
            a.locked_image(self.root)

    def test_invalid_lock_fields(self):
        original = self.lock.copy()
        for field, value in (
            ("schema", "unknown"),
            ("image", "ghcr.io/protoslang/protos-ci-interop:latest"),
            ("image", "ghcr.io/guillermomolina/protos-ci-interop@sha256:" + "a" * 64),
            ("imageId", "invalid"),
            ("containerfileSha256", "0" * 64),
            ("graalvmBase", "different"),
        ):
            with self.subTest(field=field):
                self.lock = original.copy()
                self.lock[field] = value
                self.write_lock()
                with self.assertRaises(ValueError):
                    a.locked_image(self.root)

    def test_missing_lock(self):
        with self.assertRaises(OSError):
            a.locked_image(self.root)

    def test_repository_lock(self):
        a.locked_image()


if __name__ == "__main__":
    unittest.main()
