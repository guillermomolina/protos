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

"""Focused tests for scripts/validation_impact.py."""

from __future__ import print_function

import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
MODULE_PATH = os.path.join(HERE, "validation_impact.py")
SPEC = importlib.util.spec_from_file_location("validation_impact", MODULE_PATH)
IMPACT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(IMPACT)


# GITHUB034: CI lanes export the validated revision; these tests model
# GITHUB_SHA explicitly, so the ambient lane value must not leak in.
__import__("os").environ.pop("PROTOS_VALIDATED_REVISION", None)


class ValidationImpactTest(unittest.TestCase):

    def test_external_interoperability_infrastructure_requires_full(self):
        for path in (".github/workflows/interop.yml", ".github/workflows/tests.yml",
                     ".github/workflows/validation.yml",
                     "tools/ci_interop/artifacts.py", "tools/ci_interop/wayland.py",
                     "tools/ci_interop/java_build.py",
                     "scripts/native-test.sh",
                     "tools/ci_interop/Containerfile", "tools/tests/test_ci_interop.py",
                     "tools/ci_validation_aggregate.py", "tools/tests/test_ci_validation_aggregate.py",
                     "dist/test_external_foreign_providers.py", "tools/verify_toolchain.py",
                     "tools/tests/test_verify_toolchain.py"):
            with self.subTest(path=path):
                self.assert_full([path])

    def test_observable_library_ownership(self):
        for path in (
            "protos/lib/observable/module.protos",
            "protos/lib/observable/internal/Observables.protos",
            "protos/tests/conformance/library/observable/ComputedTest.protos",
        ):
            self.assertEqual("observable", IMPACT.library_owner(path))

    def test_clipboard_paths_remain_full(self):
        # std:clipboard has foreign-provider coverage only, no library owner:
        # each of its paths keeps the conservative FULL classification.
        for path in (
            "protos/lib/clipboard/module.protos",
            "protos/lib/clipboard/internal/Abi.protos",
            "protos/lib/clipboard/internal/Wayland.protos",
            "protos/lib/clipboard/internal/Wire.protos",
            "protos/tests/foreign-provider/clipboard/clipboard-protocol.protos",
            "dist/clipboard_tests/clipboard_wayland.py",
            "dist/clipboard_tests/clipboard_wayland_compositor.py",
        ):
            self.assertIsNone(IMPACT.library_owner(path))
            self.assert_full([path])

    def assert_package(self, paths):
        result = IMPACT.classify_paths(paths)
        self.assertEqual("TOOL_LOCAL:PACKAGE", result.impact)
        self.assertTrue(result.skip_allowed)
        self.assertEqual(IMPACT.PACKAGE_TEST_SET, result.test_set)

    def assert_test_tool(self, paths):
        result = IMPACT.classify_paths(paths)
        self.assertEqual("FULL", result.impact)
        self.assertFalse(result.skip_allowed)
        self.assertEqual("ALL", result.test_set)

    def assert_full(self, paths, closure=False):
        result = IMPACT.classify_paths(paths, top_level_closure=closure)
        self.assertEqual("FULL", result.impact)
        self.assertFalse(result.skip_allowed)
        self.assertEqual("ALL", result.test_set)

    def test_package_source_is_local(self):
        self.assert_package(["protos/tools/package/LockDocument.protos"])

    def test_package_fixture_is_local(self):
        self.assert_package(["protos/tests/package-tool/lock/canonical.protos"])

    def test_package_java_owned_test_is_local(self):
        self.assert_package([
            "src/test/java/com/guillermomolina/protos/execution/"
            "ProtosPackageContentVerificationTest.java"
        ])

    def test_package_with_docs_is_still_local(self):
        self.assert_package([
            "protos/tools/package/ExecutionPlan.protos",
            "docs/design/PACKAGE_TOOL_ARCHITECTURE.md",
            "CHANGELOG.md",
            "changelog/pending/LIB999.md",
        ])

    def test_package_affected_set_includes_test_tool_package_consumers(self):
        result = IMPACT.classify_paths([
            "protos/tools/package/ExecutionPlan.protos"
        ])
        self.assertEqual("TOOL_LOCAL:PACKAGE", result.impact)
        self.assertIn("ProtosTestToolPackage*Test", result.test_set)

    def test_test_tool_package_test_remains_test_tool_local_when_it_is_the_delta(self):
        self.assert_test_tool([
            "src/test/java/com/guillermomolina/protos/execution/"
            "ProtosTestToolPackageExecutionEnvironmentTest.java"
        ])

    def test_test_tool_source_is_local(self):
        self.assert_test_tool(["protos/tools/test/Runner.protos"])

    def test_tool002_fixture_is_local(self):
        self.assert_test_tool([
            "protos/tests/tooling/execution/tool002-d3a3-sequential-runner.protos"
        ])

    def test_test_tool_java_owned_test_is_local(self):
        self.assert_test_tool([
            "src/test/java/com/guillermomolina/protos/execution/"
            "ProtosTestToolSequentialRunnerTest.java"
        ])

    def test_test_tool_cli_owned_test_is_local(self):
        self.assert_test_tool([
            "src/test/java/com/guillermomolina/protos/cli/"
            "ProtosTestToolCorpusRegistryTest.java"
        ])

    def test_test_tool_owned_production_sources_are_local(self):
        self.assert_test_tool([
            "src/main/java/com/guillermomolina/protos/cli/"
            "ProtosTestCorpusRegistry.java"
        ])
        self.assert_test_tool([
            "src/main/java/com/guillermomolina/protos/execution/"
            "ProtosTestToolCatalogAcquisitionFacility.java"
        ])

    def test_protos_cli_path_remains_shared_without_delta_proof(self):
        self.assert_full([
            "src/main/java/com/guillermomolina/protos/cli/ProtosCli.java"
        ])

    def test_protos_cli_method_parser_is_fail_closed(self):
        before = (
            "final class ProtosCli {\n"
            "    private int runBundledTestTool(\n"
            "            String[] args) {\n"
            "        return 1;\n"
            "    }\n"
            "    private int shared() { return 2; }\n"
            "}\n"
        )
        after_method = before.replace("return 1;", "return 7;")
        self.assertEqual(
            IMPACT._without_java_method(before, IMPACT.PROTOS_CLI_TEST_TOOL_METHOD),
            IMPACT._without_java_method(after_method, IMPACT.PROTOS_CLI_TEST_TOOL_METHOD),
        )
        after_shared = before.replace("return 2;", "return 9;")
        self.assertNotEqual(
            IMPACT._without_java_method(before, IMPACT.PROTOS_CLI_TEST_TOOL_METHOD),
            IMPACT._without_java_method(after_shared, IMPACT.PROTOS_CLI_TEST_TOOL_METHOD),
        )

    def test_classify_delta_maps_only_test_tool_method_change(self):
        with tempfile.TemporaryDirectory() as directory:
            subprocess.check_call(["git", "-C", directory, "init", "-q"])
            subprocess.check_call([
                "git", "-C", directory, "config", "user.email", "test@example.invalid"
            ])
            subprocess.check_call([
                "git", "-C", directory, "config", "user.name", "Validation Test"
            ])
            path = os.path.join(
                directory, "src", "main", "java", "com", "guillermomolina",
                "protos", "cli", "ProtosCli.java")
            os.makedirs(os.path.dirname(path))
            before = (
                "final class ProtosCli {\n"
                "    private int runBundledTestTool(\n"
                "            String[] args) {\n"
                "        return 1;\n"
                "    }\n"
                "    private int shared() { return 2; }\n"
                "}\n"
            )
            with open(path, "w") as handle:
                handle.write(before)
            subprocess.check_call(["git", "-C", directory, "add", "."])
            subprocess.check_call(["git", "-C", directory, "commit", "-qm", "base"])
            base = subprocess.check_output(
                ["git", "-C", directory, "rev-parse", "HEAD"], text=True).strip()

            with open(path, "w") as handle:
                handle.write(before.replace("return 1;", "return 7;"))
            subprocess.check_call(["git", "-C", directory, "add", "."])
            subprocess.check_call(["git", "-C", directory, "commit", "-qm", "tool"])
            head = subprocess.check_output(
                ["git", "-C", directory, "rev-parse", "HEAD"], text=True).strip()

            result = IMPACT.classify_delta(directory, base, head)
            self.assertEqual("FULL", result.impact)
            self.assertFalse(result.skip_allowed)

            with open(path, "w") as handle:
                handle.write(
                    before.replace("return 1;", "return 7;")
                          .replace("return 2;", "return 9;"))
            subprocess.check_call(["git", "-C", directory, "add", "."])
            subprocess.check_call(["git", "-C", directory, "commit", "-qm", "shared"])
            shared_head = subprocess.check_output(
                ["git", "-C", directory, "rev-parse", "HEAD"], text=True).strip()

            result = IMPACT.classify_delta(directory, base, shared_head)
            self.assertEqual("FULL", result.impact)
            self.assertFalse(result.skip_allowed)

    def test_cli_derives_delta_from_git_base_head_not_stdin(self):
        with tempfile.TemporaryDirectory() as directory:
            subprocess.check_call(["git", "-C", directory, "init", "-q"])
            subprocess.check_call([
                "git", "-C", directory, "config", "user.email", "test@example.invalid"
            ])
            subprocess.check_call([
                "git", "-C", directory, "config", "user.name", "Validation Test"
            ])
            path = os.path.join(directory, "protos", "tools", "test", "Runner.protos")
            os.makedirs(os.path.dirname(path))
            with open(path, "w") as handle:
                handle.write("// base\n")
            subprocess.check_call(["git", "-C", directory, "add", "."])
            subprocess.check_call(["git", "-C", directory, "commit", "-qm", "base"])
            base = subprocess.check_output(
                ["git", "-C", directory, "rev-parse", "HEAD"], text=True).strip()

            with open(path, "w") as handle:
                handle.write("// head\n")
            subprocess.check_call(["git", "-C", directory, "add", "."])
            subprocess.check_call(["git", "-C", directory, "commit", "-qm", "tool"])
            head = subprocess.check_output(
                ["git", "-C", directory, "rev-parse", "HEAD"], text=True).strip()

            # Paths on stdin that would classify as FULL must be ignored.
            irrelevant_stdin = "src/main/java/Shared.java\nAGENTS.md\n"
            output = subprocess.check_output(
                [
                    sys.executable, MODULE_PATH,
                    "--repo", directory,
                    "--base", base,
                    "--head", head,
                    "--format", "json",
                ],
                input=irrelevant_stdin,
                text=True,
            )
            data = json.loads(output)
            self.assertEqual("FULL", data["validation_impact"])
            self.assertEqual("REQUIRED", data["full_test_suite"])

    def test_shared_main_requires_full(self):
        self.assert_full([
            "src/main/java/com/guillermomolina/protos/execution/modules/ProtosModuleRuntime.java"
        ])

    def test_shared_library_requires_full(self):
        self.assertEqual("CORE", IMPACT.classify_paths(["protos/lib/core/Object.protos"]).impact)

    def test_relocated_tool002_fixture_still_test_tool_local(self):
        self.assert_test_tool([
            "protos/tests/tooling/numeric/tool002-d3c2b-exact-binary64.protos"
        ])

    def test_relocated_foreign_fixture_still_requires_full(self):
        self.assert_full([
            "protos/tests/tooling/scheduling/parallel-execution-ip-data-transfer.protos"
        ])

    def test_unknown_tooling_fixture_requires_full(self):
        self.assert_full(["protos/tests/tooling/tool003-future.protos"])

    def test_validation_infrastructure_requires_full(self):
        self.assert_full(["scripts/validation_impact.py"])

    def test_agents_change_is_full_even_with_package(self):
        self.assert_full([
            "protos/tools/package/LockDocument.protos",
            "AGENTS.md",
        ])

    def test_cross_tool_delta_is_full(self):
        self.assert_full([
            "protos/tools/package/LockDocument.protos",
            "protos/tools/test/Runner.protos",
        ])

    def test_unknown_path_requires_full(self):
        self.assert_full(["future/new-executable-surface/file.protos"])

    def test_empty_delta_requires_full(self):
        self.assert_full([])

    def test_top_level_closure_with_tool_change_forces_full(self):
        self.assertEqual("CORE", IMPACT.classify_paths(["protos/tools/package/LockDocument.protos"], top_level_closure=True).impact)

    def test_top_level_closure_without_tool_change_forces_full(self):
        self.assert_full(
            ["src/main/java/com/guillermomolina/protos/execution/modules/ProtosModuleRuntime.java"],
            closure=True,
        )

    def test_shared_plus_package_tool_change_requires_full_with_tools(self):
        self.assert_full([
            "src/main/java/com/guillermomolina/protos/execution/modules/ProtosModuleRuntime.java",
            "protos/tools/package/LockDocument.protos",
        ])

    def test_rename_parser_keeps_old_and_new_paths(self):
        payload = (
            b"R100\0"
            b"src/main/java/com/guillermomolina/protos/Shared.java\0"
            b"protos/tools/package/Shared.protos\0"
        )
        paths = IMPACT.parse_name_status_z(payload)
        self.assertEqual(2, len(paths))
        self.assert_full(paths)

    def test_normal_name_status_parser(self):
        payload = (
            b"M\0protos/tools/test/Runner.protos\0"
            b"A\0docs/design/TEST_TOOL_ARCHITECTURE.md\0"
        )
        self.assertEqual(
            [
                "protos/tools/test/Runner.protos",
                "docs/design/TEST_TOOL_ARCHITECTURE.md",
            ],
            IMPACT.parse_name_status_z(payload),
        )

    # AUD007-B2: one taxonomy for commit deltas and untracked checkout input.
    def test_observability_shares_the_delta_taxonomy(self):
        observable = [
            "src/main/java/com/guillermomolina/protos/Shadow.java",
            "src/test/java/com/guillermomolina/protos/ShadowTest.java",
            "protos/lib/Shadow.protos",
            "protos/tools/package/Shadow.protos",
            "protos/tools/test/Shadow.protos",
            "scripts/shadow.py",
            "tools/shadow.py",
            "pom.xml",
            "future/unknown.txt",
            ".mvn/maven.config",
        ]
        self.assertEqual(observable, IMPACT.observable_paths(observable))
        self.assertEqual([], IMPACT.observable_paths([
            "docs/scratch/notes.md",
            "./docs/x.md",
            "CHANGELOG.md",
            "changelog/pending/PERF999.md",
        ]))
        # Only the pending fragment directory is neutral, not the archives.
        self.assertTrue(IMPACT.path_is_validation_observable(
            "changelog/CHANGELOG-0.3.md"
        ))

    def test_dot_directory_cannot_alias_neutral_root(self):
        self.assertTrue(IMPACT.path_is_validation_observable(".docs/x.md"))
        self.assert_full([".docs/x.md"])
        self.assertFalse(IMPACT.path_is_validation_observable("./docs/x.md"))

    def test_ignored_maven_configuration_is_declared_observable(self):
        self.assertIn(".mvn/", IMPACT.IGNORED_OBSERVABLE_PREFIXES)
        for prefix in IMPACT.IGNORED_OBSERVABLE_PREFIXES:
            self.assertTrue(
                IMPACT.path_is_validation_observable(prefix + "config"))

    def test_library_dependency_closure_and_canonical_paths(self):
        for path in ("protos/lib/network/ip_addresses/module.protos",
                     "protos/tests/library/network/ip-addresses/surface.protos"):
            data = IMPACT.classify_paths([path], top_level_closure=True).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            self.assertEqual(["http", "network/ip-addresses", "network/ip-endpoints", "network/resolvers", "tls"],
                             data["library_validation"])
            IMPACT.validate_requirements(data)

    def test_source_library_ownership_and_dependencies(self):
        for path in ("protos/lib/source/lexer/module.protos",
                     "protos/lib/source/highlight/module.protos",
                     "protos/lib/source/parser/module.protos",
                     "protos/lib/source/internal/UnicodeData.protos",
                     "protos/tests/conformance/library/source/ParserContract.protos"):
            self.assertEqual("source", IMPACT.library_owner(path))
            selected = IMPACT.classify_paths([path], top_level_closure=True).to_dict()
            self.assertEqual("SELECTIVE", selected["validation_impact"])
            self.assertEqual(["source"], selected["library_validation"])
            self.assertEqual(["core", "library:source"], IMPACT.required_scopes(selected))
        self.assertEqual(["source"], IMPACT.library_closure(["source"]))
        self.assertIn("source", IMPACT.library_closure(["text/base64url"]))
        self.assertIn("source", IMPACT.LIBRARY_DEPENDENTS["collections"])
        self.assertIn("collections", IMPACT.SHARED_LIBRARIES)
        self.assertIsNone(IMPACT.library_owner("protos/lib/source-extra/module.protos"))

    def test_html_library_ownership_and_uri_dependency_closure(self):
        for path in ("protos/lib/html/module.protos",
                     "protos/lib/html/internal/Serializer.protos",
                     "protos/tests/conformance/library/html/construction.protos"):
            self.assertEqual("html", IMPACT.library_owner(path))
            data = IMPACT.classify_paths([path], top_level_closure=True).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            self.assertEqual(["html"], data["library_validation"])
            IMPACT.validate_requirements(data)
        self.assertEqual(["html", "http", "uri"], IMPACT.library_closure(["uri"]))
        self.assertIn("http", IMPACT.LIBRARY_DEPENDENTS["uri"])
        self.assertIn("html", IMPACT.LIBRARY_DEPENDENTS["uri"])
        self.assertEqual(["markdown"], IMPACT.library_closure(["markdown"]))
        self.assertEqual(["html"], IMPACT.library_closure(["html"]))
        data = IMPACT.classify_paths(["protos/lib/uri/module.protos"], top_level_closure=True).to_dict()
        self.assertEqual("SELECTIVE", data["validation_impact"])
        self.assertEqual(["html", "http", "uri"], data["library_validation"])

    def test_i18n_library_ownership_without_reverse_dependencies(self):
        for path in ("protos/lib/i18n/locale/module.protos",
                     "protos/lib/i18n/catalog/module.protos",
                     "protos/lib/i18n/translator/module.protos",
                     "protos/lib/i18n/plural/module.protos",
                     "protos/lib/i18n/internal/Templates.protos",
                     "protos/lib/i18n/internal/generated/CardinalData.protos",
                     "protos/tests/conformance/library/i18n/plurals.protos",
                     "protos/tests/conformance/library/i18n/generated/cardinal-vectors.protos"):
            self.assertEqual("i18n", IMPACT.library_owner(path))
            data = IMPACT.classify_paths([path], top_level_closure=True).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            self.assertEqual(["i18n"], data["library_validation"])
            IMPACT.validate_requirements(data)
        self.assertEqual(["i18n"], IMPACT.library_closure(["i18n"]))
        self.assertNotIn("i18n", IMPACT.LIBRARY_DEPENDENTS)
        for owner in ("datetime", "html", "terminal"):
            self.assertNotIn("i18n", IMPACT.library_closure([owner]))
        self.assertIsNone(IMPACT.library_owner("protos/lib/i18n-extra/module.protos"))

    def test_io_commands_library_ownership(self):
        for path in ("protos/lib/io/commands/module.protos",
                     "protos/lib/io/commands/internal/Run.protos",
                     "protos/tests/conformance/library/io/commands/streaming.protos"):
            self.assertEqual("io/commands", IMPACT.library_owner(path))
            data = IMPACT.classify_paths([path], top_level_closure=True).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            self.assertEqual(["io/commands"], data["library_validation"])
            IMPACT.validate_requirements(data)
        self.assertIsNone(IMPACT.library_owner("protos/lib/io/commandsx/module.protos"))

    def test_io_paths_library_ownership(self):
        for path in (
            "protos/lib/io/paths/module.protos",
            "protos/tests/conformance/library/io/paths/paths.protos",
        ):
            self.assertEqual("io/paths", IMPACT.library_owner(path))
            data = IMPACT.classify_paths(
                [path], top_level_closure=True
            ).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            # std:io/files imports std:io/paths, so its library is selected too.
            self.assertEqual(["io/files", "io/paths"], data["library_validation"])
            IMPACT.validate_requirements(data)
        self.assertIsNone(
            IMPACT.library_owner("protos/lib/io/paths-extra/module.protos")
        )

    def test_io_files_library_ownership(self):
        for path in (
            "protos/lib/io/files/module.protos",
            "protos/lib/io/files/internal/Traversal.protos",
            "protos/lib/io/files/internal/Glob.protos",
            "protos/tests/conformance/library/io/files/files.protos",
        ):
            self.assertEqual("io/files", IMPACT.library_owner(path))
            data = IMPACT.classify_paths(
                [path], top_level_closure=True
            ).to_dict()
            self.assertEqual("SELECTIVE", data["validation_impact"])
            self.assertEqual(["io/files"], data["library_validation"])
            IMPACT.validate_requirements(data)
        self.assertEqual(["io/files", "io/paths"], IMPACT.library_closure(["io/paths"]))
        self.assertIsNone(
            IMPACT.library_owner("protos/lib/io/files-extra/module.protos")
        )

    def test_core_closure_does_not_require_unrelated_libraries(self):
        data = IMPACT.classify_paths(["protos/lib/core/Object.protos"], top_level_closure=True).to_dict()
        self.assertEqual("CORE", data["validation_impact"])
        self.assertEqual(["core"], IMPACT.required_scopes(data))

    def test_shared_libraries_and_unknown_paths_are_exhaustive(self):
        for path in ("protos/lib/collections/array/module.protos", "protos/lib/new/module.protos",
                     "protos/tools/test/Discovery.protos", "tools/ci_protos_test_shards.py"):
            self.assert_full([path])

    SHARD_COUNT_ARGUMENTS = ("--core-shard-count", "2", "--libraries-shard-count", "6",
                             "--library-shard-count", "4")

    def run_selector_main(self, *arguments, **options):
        """Run the real selector entry point and capture its GitHub outputs.

        options: selection (the classified delta, CORE by default) and
        counts (the shard-count arguments, the CI configuration by default).
        """
        import io
        from unittest import mock
        narrow = options.get("selection") or IMPACT.Selection(
            "CORE", "ALL", "complete ordinary affected coverage", True)
        counts = options.get("counts", self.SHARD_COUNT_ARGUMENTS)
        candidate = "a" * 40
        environment = dict({"GITHUB_SHA": candidate}, **options.get("environment", {}))
        with tempfile.TemporaryDirectory() as directory:
            output_path = os.path.join(directory, "requirements.json")
            argv = (["--base", "b" * 40, "--head", "c" * 40] + list(counts)
                    + ["--ci-output", output_path] + list(arguments))
            stdout = io.StringIO()
            with mock.patch.object(IMPACT, "classify_delta", return_value=narrow) as classify, \
                    mock.patch.dict(os.environ, environment), \
                    mock.patch("sys.stdout", new=stdout):
                self.assertEqual(0, IMPACT.main(argv))
            with open(output_path) as stream:
                document = json.load(stream)
        IMPACT.validate_requirements(document)
        self.assertEqual(environment.get("PROTOS_VALIDATED_REVISION") or candidate, document["revision"])
        outputs = {}
        for line in stdout.getvalue().splitlines():
            name, value = line.split("=", 1)
            self.assertNotIn(name, outputs)
            outputs[name] = json.loads(value)
        self.assertEqual({"scopes", "planning_matrix", "matrix"}, set(outputs))
        self.assertEqual(document["scopes"], outputs["scopes"])
        self.outputs = outputs
        return document, classify

    def assert_static_matrices(self, document, expected_counts):
        """Both matrices derive from one exact scope-to-count mapping."""
        scopes = list(expected_counts)
        self.assertEqual(scopes, document["scopes"])
        self.assertEqual(expected_counts, document["shardCounts"])
        self.assertNotIn("shardCount", document)
        planning, matrix = self.outputs["planning_matrix"], self.outputs["matrix"]
        self.assertEqual([dict(scope=s, scopeIndex=i, shardCount=expected_counts[s])
                          for i, s in enumerate(scopes)], planning)
        self.assertEqual(len(scopes), len(planning))
        expected = [dict(scope=s, scopeIndex=i, shardCount=expected_counts[s], shard=n)
                    for i, s in enumerate(scopes) for n in range(1, expected_counts[s] + 1)]
        self.assertEqual(expected, matrix)
        self.assertEqual(sum(expected_counts.values()), len(matrix))
        keys = [json.dumps(entry, sort_keys=True) for entry in matrix]
        self.assertEqual(len(keys), len(set(keys)))
        for i, scope in enumerate(scopes):
            entries = [entry for entry in matrix if entry["scope"] == scope]
            self.assertTrue(all(e["scopeIndex"] == i and e["shardCount"] == expected_counts[scope]
                                for e in entries))
            self.assertEqual(list(range(1, expected_counts[scope] + 1)), [e["shard"] for e in entries])

    def test_validated_revision_is_recorded_instead_of_the_event_sha(self):
        # GITHUB034: a prospective validated commit differs from GITHUB_SHA.
        validated = "d" * 40
        document, _ = self.run_selector_main(
            "--event", "pull_request", environment={"PROTOS_VALIDATED_REVISION": validated})
        self.assertEqual(validated, document["revision"])

    def test_pull_request_event_selects_full_over_narrow_classification(self):
        document, classify = self.run_selector_main("--event", "pull_request")
        classify.assert_not_called()
        self.assertEqual("FULL", document["validation_impact"])
        self.assertEqual("ALL", document["affected_test_set"])
        self.assertEqual("REQUIRED", document["full_test_suite"])
        self.assertEqual("all", document["library_validation"])
        self.assertEqual(["core", "libraries"], document["scopes"])

    def test_non_pull_request_events_remain_impact_aware(self):
        # GITHUB034: ordinary push CI no longer exists; manual non-exhaustive
        # runs remain impact-aware.
        for arguments in ((), ("--event", "workflow_dispatch")):
            with self.subTest(arguments=arguments):
                document, classify = self.run_selector_main(*arguments)
                classify.assert_called_once()
                self.assertEqual("CORE", document["validation_impact"])
                self.assertEqual(["core"], document["scopes"])

    def test_explicit_exhaustive_selection_is_unchanged(self):
        document, classify = self.run_selector_main("--exhaustive", "--event", "schedule")
        classify.assert_not_called()
        self.assertEqual("FULL", document["validation_impact"])
        self.assertEqual("explicit exhaustive validation", document["reason"])
        self.assertEqual(["core", "libraries"], document["scopes"])

    def test_finalized_integration_metadata_has_no_pull_request_exemption(self):
        # GITHUB034: a finalization delta touches only metadata paths, yet the
        # required PR gate stays FULL whatever the classification would be.
        metadata = IMPACT.classify_paths([
            "pom.xml", "CHANGELOG.md", "spec/PROTOS_SPEC_CHANGELOG.md",
            "changelog/pending/GITHUB999.md", "spec/changelog/pending/D999.md",
        ])
        document, classify = self.run_selector_main("--event", "pull_request", selection=metadata)
        classify.assert_not_called()
        self.assertEqual("FULL", document["validation_impact"])
        self.assertEqual(["core", "libraries"], document["scopes"])

    def test_manual_recovery_and_scheduled_runs_are_full(self):
        for event in ("workflow_dispatch", "schedule"):
            with self.subTest(event=event):
                document, classify = self.run_selector_main("--exhaustive", "--event", event)
                classify.assert_not_called()
                self.assertEqual("FULL", document["validation_impact"])
                self.assertEqual(["core", "libraries"], document["scopes"])

    def test_full_static_shard_configuration(self):
        document, _ = self.run_selector_main("--event", "pull_request")
        self.assertEqual("a" * 40, document["revision"])
        self.assertEqual("FULL", document["validation_impact"])
        self.assertEqual(["core", "libraries"], IMPACT.required_scopes(document))
        self.assert_static_matrices(document, {"core": 2, "libraries": 6})
        self.assertEqual(2, len(self.outputs["planning_matrix"]))
        self.assertEqual(8, len(self.outputs["matrix"]))

    def test_core_static_shard_configuration(self):
        document, _ = self.run_selector_main("--event", "workflow_dispatch")
        self.assertEqual("CORE", document["validation_impact"])
        self.assert_static_matrices(document, {"core": 2})
        self.assertEqual(1, len(self.outputs["planning_matrix"]))
        self.assertEqual(2, len(self.outputs["matrix"]))

    def test_selective_static_shard_configuration(self):
        selective = IMPACT.classify_paths(["protos/lib/semver/module.protos",
                                           "protos/lib/toml/module.protos"])
        self.assertEqual(["semver", "toml"], selective.libraries)
        document, _ = self.run_selector_main("--event", "workflow_dispatch", selection=selective)
        self.assertEqual("SELECTIVE", document["validation_impact"])
        self.assert_static_matrices(document, {"core": 2, "library:semver": 4, "library:toml": 4})
        self.assertNotIn("libraries", document["scopes"])
        self.assertEqual(10, len(self.outputs["matrix"]))

    def test_invalid_shard_count_configuration_is_rejected(self):
        import io
        from unittest import mock
        complete = list(self.SHARD_COUNT_ARGUMENTS)
        variants = []
        for index in (0, 2, 4):
            variants.append(complete[:index] + complete[index + 2:])
            for value in ("0", "-1", "2.5", "two", "true"):
                variant = list(complete)
                variant[index + 1] = value
                variants.append(variant)
        variants.append(["--shard-count", "4"])
        for counts in variants:
            with self.subTest(counts=counts), self.assertRaises(SystemExit), \
                    mock.patch("sys.stderr", new_callable=io.StringIO):
                self.run_selector_main("--event", "pull_request", counts=counts)

    def test_scope_shard_counts_helper(self):
        full = IMPACT.Selection("FULL", "ALL", "explicit exhaustive validation", False).to_dict()
        self.assertEqual({"core": 2, "libraries": 6}, IMPACT.scope_shard_counts(full, 2, 6, 4))
        selective = IMPACT.classify_paths(["protos/lib/toml/module.protos"]).to_dict()
        self.assertEqual({"core": 2, "library:toml": 4}, IMPACT.scope_shard_counts(selective, 2, 6, 4))
        for counts in ((True, 6, 4), (2, False, 4), (2, 6, True), (0, 6, 4), (2, -6, 4),
                       (2, 6, 4.0), (2, "6", 4), (None, 6, 4)):
            with self.subTest(counts=counts), self.assertRaises(ValueError):
                IMPACT.scope_shard_counts(full, *counts)
        with self.assertRaises(ValueError):
            IMPACT.scope_shard_counts(dict(full, library_validation="none"), 2, 6, 4)

    def test_malformed_requirements_fail_closed(self):
        import copy
        valid = IMPACT.classify_paths(["protos/lib/toml/module.protos"]).to_dict()
        for patch in ({"library_validation": []}, {"library_validation": ["unknown"]},
                      {"library_validation": ["toml", "toml"]}, {"validation_impact": "CORE"},
                      {"full_test_suite": "REQUIRED"}, {"validation_impact": "unrecognized"}):
            data = copy.deepcopy(valid)
            data.update(patch)
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                IMPACT.validate_requirements(data)


if __name__ == "__main__":
    unittest.main()
