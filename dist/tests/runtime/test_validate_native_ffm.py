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

"""Focused I170 checks for the installed Native-FFM validator gate."""

from __future__ import annotations

from pathlib import Path
import contextlib
import io
import os
import sys
import tempfile
import unittest
from unittest import mock

DIST = Path(__file__).resolve().parents[2]
if str(DIST) not in sys.path:
    sys.path.insert(0, str(DIST))

import validate_native
from validate_native import bundled_shared_objects, classify_ffm_case


class ClassifyFfmCaseTest(unittest.TestCase):
    def test_success_needs_status_and_marker(self) -> None:
        self.assertEqual(
            ("PASS", ""),
            classify_ffm_case(0, "ffm-sqlite=true\n", "", expected_status=0,
                              expected_stdout="ffm-sqlite=true"),
        )

    def test_missing_marker_is_not_a_false_pass(self) -> None:
        verdict, reason = classify_ffm_case(
            0, "", "", expected_status=0, expected_stdout="ffm-sqlite=true")
        self.assertEqual("FAIL", verdict)
        self.assertIn("missing", reason)

    def test_refusal_classification(self) -> None:
        self.assertEqual(
            "PASS",
            classify_ffm_case(2, "", "usage", expected_status=2, expected_stdout=None)[0],
        )
        self.assertEqual(
            "FAIL",
            classify_ffm_case(2, "ran\n", "", expected_status=2, expected_stdout=None)[0],
        )
        self.assertEqual(
            "FAIL",
            classify_ffm_case(0, "ran\n", "", expected_status=2, expected_stdout=None)[0],
        )

    def test_missing_library_category(self) -> None:
        self.assertEqual(
            "PASS",
            classify_ffm_case(0, "library-unavailable\n", "", expected_status=0,
                              expected_stdout="library-unavailable")[0],
        )
        self.assertEqual(
            "FAIL",
            classify_ffm_case(1, "", "ForeignError", expected_status=0,
                              expected_stdout="library-unavailable")[0],
        )

    def test_absent_provider_is_a_failure(self) -> None:
        # An executable without the integrated provider cannot route ffi:.
        verdict, _ = classify_ffm_case(
            1, "", "Error: no provider for scheme ffi", expected_status=0,
            expected_stdout="ffm-libc")
        self.assertEqual("FAIL", verdict)

    def test_unsupported_signature_must_fail_cleanly(self) -> None:
        self.assertEqual(
            "PASS",
            classify_ffm_case(0, "ffm-unsupported-refused\n", "", expected_status=0,
                              expected_stdout="ffm-unsupported-refused")[0],
        )
        for marker in ("MissingForeignRegistrationError", "Internal error",
                       "UnsatisfiedLinkError"):
            verdict, reason = classify_ffm_case(
                0, "ffm-unsupported-refused\n", "x " + marker, expected_status=0,
                expected_stdout="ffm-unsupported-refused")
            self.assertEqual("FAIL", verdict, marker)
            self.assertIn(marker, reason)


class FixedWidthFixtureTest(unittest.TestCase):
    def test_missing_compiler_is_a_failure_not_a_pass(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            with contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    validate_native.compile_ffm_fixtures(None, Path(raw))

    def test_fixture_sources_and_programs_exist(self) -> None:
        for _, stem in validate_native.FFM_FIXTURES:
            self.assertTrue((validate_native.FFM_CASES / "native" / (stem + ".c")).is_file())
        for program, marker in (
                ("ffm-layouts.protos", validate_native.FFM_LAYOUTS_MARKER),
                ("ffm-scalar-layout-abi.protos",
                 validate_native.FFM_SCALAR_LAYOUT_ABI_MARKER),
                ("ffm-root-actor.protos", validate_native.FFM_ROOT_ACTOR_MARKER),
                ("ffm-pointers.protos", validate_native.FFM_POINTERS_MARKER),
                ("ffm-native-memory.protos", validate_native.FFM_NATIVE_MEMORY_MARKER)):
            text = (validate_native.FFM_CASES / program).read_text(encoding="utf-8")
            self.assertIn('print("' + marker + '")', text)
        self.assertNotIn("ffi:sqlite3", validate_native.FFM_UNREGISTERED_SCALAR)

    def test_missing_scalar_markers_are_failures(self) -> None:
        for marker in (validate_native.FFM_LAYOUTS_MARKER,
                       validate_native.FFM_SCALAR_LAYOUT_ABI_MARKER,
                       "ffm-unregistered-scalar-refused"):
            self.assertEqual(
                "FAIL",
                classify_ffm_case(0, "", "", expected_status=0, expected_stdout=marker)[0],
            )
            self.assertEqual(
                "FAIL",
                classify_ffm_case(0, marker + "\n", "MissingForeignRegistrationError",
                                  expected_status=0, expected_stdout=marker)[0],
            )


class UnregisteredScalarSignatureTest(unittest.TestCase):
    MARKER = "ffm-unregistered-scalar-refused"

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER)[0]

    def test_clean_ordinary_refusal_passes(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))

    def test_unsuccessful_exit_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))

    def test_missing_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "", ""))

    def test_missing_registration_error_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n", "MissingForeignRegistrationError: F(F,F)"))

    def test_foreign_entry_failure_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n", ""))
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + self.MARKER + "\n",
                         ""))

    def test_program_requires_an_exact_ordinary_error(self) -> None:
        program = validate_native.FFM_UNREGISTERED_SCALAR
        self.assertIn("refused.parent() === Error", program)
        self.assertIn("calls() == before", program)
        self.assertIn(validate_native.FFM_FOREIGN_ENTRY_MARKER, program)
        self.assertNotIn("MissingForeignRegistrationError", program)


class RootActorProgramTest(unittest.TestCase):
    MARKER = validate_native.FFM_ROOT_ACTOR_MARKER

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER)[0]

    def test_worker_module_exists(self) -> None:
        self.assertTrue((validate_native.FFM_CASES / "ffm-root-actor-worker.protos").is_file())

    def test_success_needs_status_and_marker(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(0, "", ""))

    def test_sqlite_lifecycle_programs_exist(self) -> None:
        for name in ("sqlite-lifecycle.protos", "sqlite-lifecycle-worker.protos"):
            self.assertTrue((validate_native.FFM_CASES / name).is_file(), name)
        text = (validate_native.FFM_CASES / "sqlite-lifecycle.protos").read_text(encoding="utf-8")
        self.assertIn('print("LIB029-LIFECYCLE-PASS")', text)

    def test_sqlite_lifecycle_classification(self) -> None:
        marker = "LIB029-LIFECYCLE-PASS"

        def verdict(returncode: int, stdout: str, stderr: str) -> str:
            return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                     expected_stdout=marker)[0]

        self.assertEqual("PASS", verdict(0, marker + "\n", ""))
        self.assertEqual("FAIL", verdict(0, "", ""))
        self.assertEqual("FAIL", verdict(1, marker + "\n", ""))
        self.assertEqual("FAIL", verdict(0, marker + "\n", "MissingForeignRegistrationError"))
        self.assertEqual(
            "FAIL",
            verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + marker + "\n", ""))

    def test_uncontrolled_failures_fail(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + self.MARKER, ""))
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n", "MissingForeignRegistrationError"))


class PointerProgramTest(unittest.TestCase):
    MARKER = validate_native.FFM_POINTERS_MARKER

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER)[0]

    def test_program_uses_both_fixture_aliases(self) -> None:
        text = (validate_native.FFM_CASES / "ffm-pointers.protos").read_text(encoding="utf-8")
        self.assertIn('import("ffi:first")', text)
        self.assertIn('import("ffi:second")', text)
        self.assertIn('print("' + self.MARKER + '")', text)

    def test_success_needs_status_and_marker(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))

    def test_missing_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "", ""))

    def test_unsuccessful_exit_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))

    def test_foreign_entry_failure_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + self.MARKER + "\n",
                         ""))

    def test_missing_registration_error_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n", "MissingForeignRegistrationError: P(I)"))


class NativeMemoryProgramTest(unittest.TestCase):
    MARKER = validate_native.FFM_NATIVE_MEMORY_MARKER

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER)[0]

    def test_program_allocates_before_importing_a_library(self) -> None:
        text = (validate_native.FFM_CASES / "ffm-native-memory.protos").read_text(
            encoding="utf-8")
        allocation = text.index("FFI.allocate(")
        self.assertLess(allocation, text.index('import("ffi:first")'))
        self.assertIn('print("' + self.MARKER + '")', text)
        self.assertEqual(1, text.count('print("' + self.MARKER + '")'))

    def test_success_needs_status_and_marker(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))

    def test_missing_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "", ""))

    def test_incorrect_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "FFM-NATIVE-MEMORY-FAIL\n", ""))
        self.assertEqual("FAIL", self.verdict(0, validate_native.FFM_POINTERS_MARKER + "\n", ""))

    def test_unsuccessful_exit_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))

    def test_incomplete_run_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, "", "CheckFailure"))
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + self.MARKER + "\n",
                         ""))

    def test_missing_registration_error_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n", "MissingForeignRegistrationError: L(P,I)"))


class GroupProgramTest(unittest.TestCase):
    MARKER = validate_native.FFM_GROUPS_MARKER

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER, exact_stdout=True)[0]

    def test_native_programs_exist_and_emit_one_unique_marker(self) -> None:
        markers = {
            "ffm-groups.protos": validate_native.FFM_GROUPS_MARKER,
            "ffm-groups-unregistered-native.protos":
                validate_native.FFM_UNREGISTERED_GROUP_MARKER,
        }
        self.assertNotEqual(*markers.values())
        for name, marker in markers.items():
            text = (validate_native.FFM_CASES / name).read_text(encoding="utf-8")
            self.assertEqual(1, text.count('print("' + marker + '")'), name)
            self.assertEqual(1, text.count("print("), name)
            self.assertIn('import("ffi:first")', text, name)

    def test_success_needs_status_and_marker(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))

    def test_missing_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "", ""))

    def test_wrong_marker_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "FFM-GROUPS-FAIL\n", ""))
        self.assertEqual(
            "FAIL", self.verdict(0, validate_native.FFM_NATIVE_MEMORY_MARKER + "\n", ""))
        self.assertEqual(
            "FAIL", self.verdict(0, validate_native.FFM_UNREGISTERED_GROUP_MARKER + "\n", ""))

    def test_unsuccessful_exit_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(1, "", "CheckFailure"))

    def test_duplicate_or_additional_output_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, self.MARKER + "\n" + self.MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(0, "ran\n" + self.MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(0, self.MARKER + "\nextra\n", ""))

    def test_missing_registration_error_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n",
                         "MissingForeignRegistrationError: struct(I,padding(4),D)()"))

    def test_exactness_is_opt_in(self) -> None:
        # Existing cases keep their substring classification unchanged.
        self.assertEqual(
            "PASS",
            classify_ffm_case(0, "noise\n" + self.MARKER + "\n", "", expected_status=0,
                              expected_stdout=self.MARKER)[0])


class UnregisteredGroupSignatureTest(unittest.TestCase):
    MARKER = validate_native.FFM_UNREGISTERED_GROUP_MARKER

    def verdict(self, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=self.MARKER, exact_stdout=True)[0]

    def test_clean_ordinary_refusal_passes(self) -> None:
        self.assertEqual("PASS", self.verdict(0, self.MARKER + "\n", ""))

    def test_refusal_needs_its_own_marker(self) -> None:
        self.assertEqual("FAIL", self.verdict(0, "", ""))
        self.assertEqual("FAIL", self.verdict(0, validate_native.FFM_GROUPS_MARKER + "\n", ""))
        self.assertEqual("FAIL", self.verdict(0, "ffm-unregistered-scalar-refused\n", ""))

    def test_missing_registration_error_is_not_a_refusal(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(1, "", "MissingForeignRegistrationError: struct(D,I,padding(4))"))
        self.assertEqual(
            "FAIL",
            self.verdict(0, self.MARKER + "\n", "MissingForeignRegistrationError"))

    def test_foreign_entry_failure_fails(self) -> None:
        self.assertEqual(
            "FAIL",
            self.verdict(0, validate_native.FFM_FOREIGN_ENTRY_MARKER + "\n" + self.MARKER
                         + "\n", ""))

    def test_unsuccessful_exit_fails(self) -> None:
        self.assertEqual("FAIL", self.verdict(1, self.MARKER + "\n", ""))

    def test_program_requires_an_exact_ordinary_error_before_lookup(self) -> None:
        text = (validate_native.FFM_CASES / "ffm-groups-unregistered-native.protos").read_text(
            encoding="utf-8")
        self.assertIn("error.parent() === Error", text)
        self.assertIn("(error.parent() === ForeignError) == false", text)
        self.assertIn("ffi_test_group_no_such_symbol", text)
        self.assertIn("calls() == before", text)


class VariadicProgramTest(unittest.TestCase):
    MARKER = validate_native.FFM_VARIADIC_MARKER
    REFUSAL = validate_native.FFM_UNREGISTERED_VARIADIC_MARKER

    def verdict(self, marker: str, returncode: int, stdout: str, stderr: str) -> str:
        return classify_ffm_case(returncode, stdout, stderr, expected_status=0,
                                 expected_stdout=marker, exact_stdout=True)[0]

    def test_native_programs_exist_and_emit_one_unique_marker(self) -> None:
        markers = {
            "variadic/ffm-variadic.protos": self.MARKER,
            "variadic/ffm-variadic-unregistered-native.protos": self.REFUSAL,
        }
        self.assertNotEqual(*markers.values())
        for name, marker in markers.items():
            text = (validate_native.FFM_CASES / name).read_text(encoding="utf-8")
            self.assertEqual(1, text.count('print("' + marker + '")'), name)
            self.assertEqual(1, text.count("print("), name)
            self.assertIn('import("ffi:first")', text, name)

    def test_success_needs_its_own_exact_marker(self) -> None:
        for marker, other in ((self.MARKER, self.REFUSAL), (self.REFUSAL, self.MARKER)):
            with self.subTest(marker=marker):
                self.assertEqual("PASS", self.verdict(marker, 0, marker + "\n", ""))
                self.assertEqual("FAIL", self.verdict(marker, 0, "", ""))
                self.assertEqual("FAIL", self.verdict(marker, 0, other + "\n", ""))
                self.assertEqual("FAIL", self.verdict(marker, 1, marker + "\n", ""))
                self.assertEqual(
                    "FAIL", self.verdict(marker, 0, marker + "\n" + marker + "\n", ""))
                self.assertEqual(
                    "FAIL",
                    self.verdict(marker, 0, marker + "\n",
                                 "MissingForeignRegistrationError: I(I,I)@2"))

    def test_refusal_requires_an_exact_ordinary_error_before_lookup(self) -> None:
        text = (validate_native.FFM_CASES / "variadic/ffm-variadic-unregistered-native.protos").read_text(
            encoding="utf-8")
        self.assertIn("error.parent() === Error", text)
        self.assertIn("(error.parent() === ForeignError) == false", text)
        self.assertIn("ffi_test_variadic_no_such_symbol", text)
        self.assertIn("calls() == before", text)


class IntegratedMarkersTest(unittest.TestCase):
    def test_new_markers_require_clean_exact_success(self) -> None:
        for marker in (validate_native.FFM_NATIVE_MEMORY_NO_LIBRARY_MARKER,
                       validate_native.FFM_R1_PUBLIC_API_MARKER,
                       validate_native.FFM_TWO_LIBRARIES_MARKER):
            for status, stdout, stderr, expected in (
                (0, marker + "\n", "", "PASS"),
                (1, marker + "\n", "", "FAIL"),
                (0, "", "", "FAIL"),
                (0, marker + "\n" + marker + "\n", "", "FAIL"),
                (0, marker + "\nextra\n", "", "FAIL"),
                (0, marker + "\n", "MissingForeignRegistrationError", "FAIL"),
                (0, marker + "\n", "UnsatisfiedLinkError", "FAIL"),
                (0, marker + "\n", "Internal error", "FAIL"),
            ):
                with self.subTest(marker=marker, status=status, stdout=stdout, stderr=stderr):
                    self.assertEqual(expected, classify_ffm_case(
                        status, stdout, stderr, expected_status=0,
                        expected_stdout=marker, exact_stdout=True)[0])


class R1PreparationTest(unittest.TestCase):
    def test_complete_fixture_is_preserved_except_import_and_final_marker(self) -> None:
        source = validate_native.FFM_CASES / "ffm-public-api.protos"
        original = source.read_bytes()
        with tempfile.TemporaryDirectory() as raw:
            target = Path(raw) / "r1.protos"
            self.assertEqual(target, validate_native.prepare_r1_public_api(source, target))
            adapted = target.read_text(encoding="utf-8")
            expected = original.decode("utf-8").replace(
                'native: import("ffi-test:ffi_test")', 'native: import("ffi:first")', 1)
            self.assertEqual(expected + '\nprint("' + validate_native.FFM_R1_PUBLIC_API_MARKER
                             + '")\n', adapted)
            self.assertEqual(1, adapted.count(validate_native.FFM_R1_PUBLIC_API_MARKER))
            self.assertIn("retained: succeeded[1]", adapted)
            self.assertIn("increment: increment", adapted)
        self.assertEqual(original, source.read_bytes())

    def test_missing_or_ambiguous_import_is_rejected_without_output(self) -> None:
        declaration = 'native: import("ffi-test:ffi_test")\n'
        with tempfile.TemporaryDirectory() as raw:
            source, target = Path(raw) / "source.protos", Path(raw) / "target.protos"
            for text in ("null\n", declaration * 2):
                source.write_text(text, encoding="utf-8")
                with self.assertRaises(ValueError):
                    validate_native.prepare_r1_public_api(source, target)
                self.assertFalse(target.exists())
                self.assertEqual(text, source.read_text(encoding="utf-8"))

    def test_source_cannot_be_overwritten(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            source = Path(raw) / "source.protos"
            original = 'native: import("ffi-test:ffi_test")\n'
            source.write_text(original, encoding="utf-8")
            with self.assertRaises(ValueError):
                validate_native.prepare_r1_public_api(source, source)
            self.assertEqual(original, source.read_text(encoding="utf-8"))


class InstalledRunnerPlanTest(unittest.TestCase):
    def test_sqlite_fixtures_and_markers_exist(self) -> None:
        for name, marker in (("sqlite-query.protos", "LIB029-QUERY-PASS"),
                             ("sqlite-bind-text-blob.protos", "LIB030-BIND-TEXT-BLOB-PASS"),
                             ("sqlite-durable.protos", "LIB031-DURABLE-PASS"),
                             ("ffm-native-memory-no-library.protos",
                              validate_native.FFM_NATIVE_MEMORY_NO_LIBRARY_MARKER)):
            self.assertIn('print("' + marker + '")',
                          (validate_native.FFM_CASES / name).read_text(encoding="utf-8"))

    def test_installed_invocations_and_native_effect_check(self) -> None:
        # This checks runner wiring only. No launcher, C compiler or SQLite executes.
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            launcher, cwd = root / "installed" / "bin" / "protos", root / "unrelated"
            env = {"PATH": "/restricted"}

            def case(label, command, **kwargs):
                if label == "FFM_TWO_LIBRARIES":
                    Path(command[-1]).write_bytes(validate_native.SECOND_MARKER_TEXT.encode("utf-8"))

            with mock.patch.object(validate_native, "run_ffm_case", side_effect=case) as run, \
                    mock.patch.object(validate_native, "ffm_fixture_compiler", return_value="cc"), \
                    mock.patch.object(validate_native, "compile_ffm_fixtures", return_value={
                        "first": root / "libffi_test.so", "second": root / "libffi_second.so"}), \
                    mock.patch.object(validate_native, "os_library_available", return_value=True), \
                    contextlib.redirect_stdout(io.StringIO()):
                validate_native.validate_native_ffm(launcher, root / "dist", "libc.so.6",
                                                    root, cwd, env, "ldconfig")
            cases = {call.args[0]: call for call in run.call_args_list}
            for call in run.call_args_list:
                self.assertEqual(str(launcher), call.args[1][0])
                self.assertEqual(cwd, call.kwargs["cwd"])
                self.assertEqual(env, call.kwargs["env"])
                self.assertNotIn("--foreign-provider-path", call.args[1])
            no_library = cases["FFM_NATIVE_MEMORY_NO_LIBRARY"]
            self.assertEqual([str(launcher), "--allow-library",
                              "unused=" + str(root / "absent" / "libunused.so"),
                              str(validate_native.FFM_CASES / "ffm-native-memory-no-library.protos")],
                             no_library.args[1])
            self.assertTrue(no_library.kwargs["exact_stdout"])
            r1 = cases["FFM_R1_PUBLIC_API"]
            self.assertEqual(1, r1.args[1].count("--allow-library"))
            self.assertEqual("first=" + str(root / "libffi_test.so"), r1.args[1][2])
            self.assertTrue(r1.kwargs["exact_stdout"])
            self.assertTrue(cases["FFM_TWO_LIBRARIES"].kwargs["exact_stdout"])
            local = cases["FFM_SQLITE_LOCAL_TRANSACTIONS"].args[1]
            seed = cases["FFM_SQLITE_SEED"].args[1]
            verify = cases["FFM_SQLITE_REOPEN"].args[1]
            self.assertEqual(("local", "seed", "verify"), (local[-2], seed[-2], verify[-2]))
            self.assertEqual(seed[-1], verify[-1])
            self.assertNotEqual(local[-1], seed[-1])
            for label in ("FFM_SQLITE_QUERY", "FFM_SQLITE_TEXT_BLOB",
                          "FFM_SQLITE_LOCAL_TRANSACTIONS", "FFM_SQLITE_SEED", "FFM_SQLITE_REOPEN"):
                self.assertIn("sqlite3=libsqlite3.so.0", cases[label].args[1])
                self.assertTrue(cases[label].kwargs["exact_stdout"])


class DistributionContentTest(unittest.TestCase):
    def test_bundled_sqlite_is_detected(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            (root / "lib").mkdir()
            self.assertEqual([], bundled_shared_objects(root, "libsqlite3"))
            (root / "lib" / "libsqlite3.so.0").write_bytes(b"\x7fELF")
            self.assertEqual(1, len(bundled_shared_objects(root, "libsqlite3")))

    def test_sqlite_dt_needed_fails_before_any_execution(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            with contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_ffm(
                        root / "absent-launcher", root,
                        "libc.so.6,libsqlite3.so.0", root, root, {}, None)

    def test_fixture_libraries_are_detected(self) -> None:
        for stem in ("libffi_test.so", "libffi_second.so"):
            with self.subTest(stem=stem), tempfile.TemporaryDirectory() as raw:
                root = Path(raw)
                self.assertEqual([], bundled_shared_objects(root, stem))
                (root / "lib").mkdir()
                (root / "lib" / stem).write_bytes(b"\x7fELF")
                self.assertEqual([root / "lib" / stem], bundled_shared_objects(root, stem))
                with mock.patch.object(validate_native, "run_ffm_case") as run, \
                        contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit):
                        validate_native.validate_native_ffm(
                            root / "absent-launcher", root, "libc.so.6", root, root, {}, None)
                    run.assert_not_called()

    def test_fixture_dt_needed_fails_before_launcher_execution(self) -> None:
        for stem in ("libffi_test.so", "libffi_second.so"):
            with self.subTest(stem=stem), tempfile.TemporaryDirectory() as raw:
                root = Path(raw)
                with mock.patch.object(validate_native, "run_ffm_case") as run, \
                        contextlib.redirect_stdout(io.StringIO()), \
                        contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit):
                        validate_native.validate_native_ffm(
                            root / "absent-launcher", root, "libc.so.6," + stem,
                            root, root, {}, None)
                    run.assert_not_called()

    def test_missing_os_sqlite_is_never_reported_as_pass(self) -> None:
        self.assertFalse(validate_native.os_library_available("libsqlite3.so.0", None))


class TerminalScreenValidationTest(unittest.TestCase):
    def test_programs_and_markers_exist(self) -> None:
        cases = validate_native.FFM_CASES / "terminal"
        for program, marker in (
                ("terminal-screen.protos", validate_native.terminal_screen_pty.PASS_MARKER),
                ("terminal-screen-denied.protos", "TERMINAL-SCREEN-DENIED-PASS"),
                ("terminal-screen-no-tty.protos", "TERMINAL-SCREEN-NO-TTY-PASS")):
            text = (cases / program).read_text(encoding="utf-8")
            self.assertIn('print("' + marker + '")', text)
        self.assertTrue((cases / "terminal-screen-worker.protos").is_file())
        harness = validate_native.terminal_screen_pty
        program = (cases / "terminal-screen.protos").read_text(encoding="utf-8")
        fragment_stages = tuple(
            f"mouse-fragment-{budget}-{cut}{edge}"
            for budget in (100, 0)
            for cut in (0, 1, 2, 6)
            for edge in ("", "-done")
        )
        self.assertEqual(
            fragment_stages,
            tuple(stage for stage in harness.EXPECTED_STAGES
                  if stage.startswith("mouse-fragment-")))
        for source in (
                'for(budgetEntry in Array(Array(100, "100"), Array(0, "0")))',
                'for(cut in Array("0", "1", "2", "6"))',
                'label: "mouse-fragment-" + budgetEntry[1] + "-" + cut',
                'stage(label)',
                'stage(label + "-done")'):
            self.assertIn(source, program)

        drag_fragment_stages = tuple(
            f"drag-fragment-{budget}-{cut}{edge}"
            for budget in (100, 0)
            for cut in (0, 2, 7)
            for edge in ("", "-done")
        )
        self.assertEqual(
            drag_fragment_stages,
            tuple(stage for stage in harness.EXPECTED_STAGES
                  if stage.startswith("drag-fragment-")))

        for source in (
                'for(cut in Array("0", "2", "7"))',
                'label: "drag-fragment-" + budgetEntry[1] + "-" + cut',
                'stage(label)',
                'stage(label + "-done")'):
            self.assertIn(source, program)

        dynamic_stages = set(fragment_stages + drag_fragment_stages)
        for stage in harness.EXPECTED_STAGES:
            if stage in dynamic_stages:
                continue
            edge, _, name = stage.partition(" ")
            if edge in ("before", "after"):
                if name.startswith("drag-"):
                    receiver = "dragScreen"
                elif name == "mouse-render":
                    receiver = "mouseScreen"
                else:
                    receiver = "screen"
                self.assertIn(
                    'presentation(' + receiver + ', "' + name + '"',
                    program)
            else:
                self.assertIn('stage("' + stage + '")', program)
        for name in harness.PRESENTATIONS:
            self.assertIn("before " + name, harness.EXPECTED_STAGES)
            self.assertLess(harness.EXPECTED_STAGES.index("before " + name),
                            harness.EXPECTED_STAGES.index("after " + name))

    def test_grants_are_exactly_the_authorized_aliases(self) -> None:
        self.assertEqual(
            ["--allow-library", "ncursesw=libncursesw.so.6", "--allow-library", "libc=libc.so.6"],
            validate_native.terminal_screen_pty.grant_options())

    def test_bundled_or_linked_ncurses_is_a_failure(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            dist = Path(raw)
            (dist / "lib").mkdir()
            (dist / "lib" / "libncursesw.so.6").write_bytes(b"")
            with contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_terminal(
                        dist / "bin" / "protos", dist, "libc.so.6", dist, {})
        with tempfile.TemporaryDirectory() as raw:
            with contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_terminal(
                        Path(raw) / "protos", Path(raw), "libncursesw.so.6 libc.so.6",
                        Path(raw), {})

    def test_missing_system_ncursesw_is_a_failure_not_a_pass(self) -> None:
        with tempfile.TemporaryDirectory() as raw, \
                mock.patch.object(validate_native.terminal_screen_pty, "system_ncursesw",
                                  return_value=None), \
                mock.patch.object(validate_native, "run_ffm_case", return_value=None):
            with contextlib.redirect_stdout(io.StringIO()), \
                    contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_terminal(
                        Path(raw) / "protos", Path(raw), "libc.so.6", Path(raw), {})

    HOST_READY = b"TERMINAL-NATIVE-HOST-HANDLER-READY\n"
    HOST_SIGNAL = b"TERMINAL-NATIVE-HOST-HANDLER-SIGNAL\n"
    HOST_PASS = b"TERMINAL-NATIVE-HOST-HANDLER-PASS\n"

    @contextlib.contextmanager
    def host_validation(self):
        harness = validate_native.terminal_screen_pty
        ordinary, ignored, active = harness.Result(), harness.Result(), harness.Result()
        self.ui_result = harness.Result()
        self.unsupported_result = harness.Result()
        self.colors_result = harness.Result()
        self.desktop_result = harness.Result()
        self.desktop_colors_result = harness.Result()
        self.cursor_result = harness.Result()
        self.standalone_result = harness.Result()
        self.tui_result = harness.Result()
        for result in (ordinary, ignored, active, self.ui_result,
                       self.unsupported_result, self.colors_result,
                       self.desktop_result, self.desktop_colors_result,
                       self.cursor_result, self.standalone_result, self.tui_result):
            result.returncode = 0
        active.stderr = self.HOST_READY + self.HOST_SIGNAL * 3 + self.HOST_PASS
        output, environment = io.StringIO(), {"PATH": "/usr/bin"}
        with tempfile.TemporaryDirectory() as raw, contextlib.ExitStack() as stack:
            installation = Path(raw) / "installed"
            installation.mkdir()

            def compile_fixture(target):
                self.assertFalse(target.is_relative_to(installation))
                library = target / "libterminal_screen_host.so"
                library.write_bytes(b"external test fixture")
                return library

            stack.enter_context(mock.patch.object(harness, "system_ncursesw", return_value="libncursesw.so.6"))
            stack.enter_context(mock.patch.object(harness, "run_without_terminal", return_value=ordinary))
            screen = stack.enter_context(mock.patch.object(
                harness, "run_screen", side_effect=[ordinary, ignored, active]))
            self.unsupported_run = stack.enter_context(mock.patch.object(
                harness, "run_unsupported", return_value=self.unsupported_result))
            self.colors_run = stack.enter_context(mock.patch.object(
                harness, "run_screen_colors", return_value=self.colors_result))
            self.cursor_run = stack.enter_context(mock.patch.object(
                harness, "run_managed_cursor", return_value=self.cursor_result))
            self.ui_run = stack.enter_context(mock.patch.object(
                harness, "run_ui", return_value=self.ui_result))
            self.desktop_run = stack.enter_context(mock.patch.object(
                harness, "run_desktop", return_value=self.desktop_result))
            self.desktop_colors_run = stack.enter_context(mock.patch.object(
                harness, "run_desktop_colors",
                return_value=self.desktop_colors_result))
            self.standalone_run = stack.enter_context(mock.patch.object(
                harness, "run_standalone", return_value=self.standalone_result))
            self.tui_run = stack.enter_context(mock.patch.object(
                harness, "run_test_tool_tui", return_value=self.tui_result))
            self.tui_no_tty_run = stack.enter_context(mock.patch.object(
                harness, "run_test_tool_without_terminal", return_value=self.tui_result))
            self.repository_run = stack.enter_context(mock.patch.object(
                harness, "run_test_tool_repository", return_value=self.tui_result))
            stack.enter_context(mock.patch.object(
                harness, "native_implementation_version", return_value="1.2.3-test"))
            compiled = stack.enter_context(mock.patch.object(
                validate_native, "compile_terminal_host_fixture", side_effect=compile_fixture))
            stack.enter_context(mock.patch.object(validate_native.shutil, "which", return_value="/usr/bin/env"))
            stack.enter_context(mock.patch.object(validate_native, "run_ffm_case"))
            stack.enter_context(contextlib.redirect_stdout(output))
            stack.enter_context(contextlib.redirect_stderr(io.StringIO()))
            yield installation, environment, screen, active, output, compiled

    def test_native_terminal_runs_three_independent_host_scenarios(self) -> None:
        with self.host_validation() as (installation, environment, screen, active, output, compiled):
            validate_native.validate_native_terminal(
                installation / "bin/protos", installation, "libc.so.6", installation, environment)
            self.assertEqual(3, screen.call_count)
            ordinary, ignored, hosted = screen.call_args_list
            self.assertEqual([str(installation / "bin/protos")], ordinary.args[0])
            self.assertEqual(ordinary.args[0], ignored.args[0])
            self.assertEqual({}, ordinary.kwargs)
            self.assertEqual({"ignore_winch": True}, ignored.kwargs)
            self.assertEqual({}, hosted.kwargs)
            command = hosted.args[0]
            self.assertEqual(str(Path("/usr/bin/env").resolve()), command[0])
            self.assertEqual("PROTOS_HOME=" + str(installation), command[2])
            self.assertEqual(str(installation / "libexec/protos-native"), command[3])
            target = compiled.call_args.args[0]
            self.assertEqual("LD_PRELOAD=" + str(target / "libterminal_screen_host.so"), command[1])
            self.assertFalse(target.exists())
            self.assertEqual([], list(installation.iterdir()))
            for call in screen.call_args_list:
                self.assertEqual({"PATH": "/usr/bin"}, call.args[3])
                self.assertEqual(validate_native.FFM_CASES / "terminal/terminal-screen.protos", call.args[1])
            self.assertIn("NATIVE_DIST_TERMINAL_SCREEN_ACTIVE_HOST_HANDLER_CHECK: PASS", output.getvalue())
            self.assertEqual(
                list(validate_native.terminal_screen_pty.COLOR_PROFILES),
                [call.args[4] for call in self.colors_run.call_args_list])
            for term in validate_native.terminal_screen_pty.COLOR_PROFILES:
                self.assertIn(
                    "NATIVE_DIST_TERMINAL_SCREEN_COLORS_"
                    + term.upper().replace("-", "_") + "_CHECK: PASS",
                    output.getvalue())
            self.assertTrue(output.getvalue().endswith("NATIVE_DIST_TERMINAL=PASS\n"))
            self.unsupported_run.assert_called_once()
            unsupported = self.unsupported_run.call_args
            self.assertEqual([str(installation / "bin/protos")], unsupported.args[0])
            self.assertEqual(
                validate_native.FFM_CASES / "terminal/terminal-screen-unsupported.protos",
                unsupported.args[1])
            self.assertIn("NATIVE_DIST_TERMINAL_SCREEN_UNSUPPORTED_CHECK: PASS",
                          output.getvalue())
            self.assertEqual(
                list(validate_native.terminal_screen_pty.STANDALONE_TERMINAL),
                [call.args[1] for call in self.standalone_run.call_args_list])
            self.ui_run.assert_called_once()
            ui = self.ui_run.call_args
            self.assertEqual([str(installation / "bin/protos")], ui.args[0])
            self.assertEqual(validate_native.FFM_CASES / "terminal/terminal-ui.protos", ui.args[1])
            self.assertEqual({"PATH": "/usr/bin"}, ui.args[3])
            self.assertIn("NATIVE_DIST_TERMINAL_UI_PTY_CHECK: PASS", output.getvalue())
            self.desktop_run.assert_called_once()
            self.assertEqual(
                validate_native.FFM_CASES / "terminal/terminal-desktop.protos",
                self.desktop_run.call_args.args[1],
            )
            self.assertIn("NATIVE_DIST_TERMINAL_DESKTOP_PTY_CHECK: PASS",
                          output.getvalue())
            self.assertEqual(
                list(validate_native.terminal_screen_pty.DESKTOP_COLOR_PROFILES),
                [call.args[4] for call in self.desktop_colors_run.call_args_list],
            )
            for call in self.desktop_colors_run.call_args_list:
                self.assertEqual(
                    validate_native.FFM_CASES / "terminal/terminal-desktop-colors.protos",
                    call.args[1],
                )
            scenarios = [*validate_native.terminal_screen_pty.CURSOR_PROFILES,
                         *validate_native.terminal_screen_pty.CURSOR_SPECIAL]
            self.assertEqual(scenarios, [call.args[4] for call in self.cursor_run.call_args_list])
            for call in self.cursor_run.call_args_list:
                self.assertEqual(
                    validate_native.FFM_CASES / "terminal/terminal-managed-cursor.protos",
                    call.args[1])
            for scenario in scenarios:
                self.assertIn(
                    "NATIVE_DIST_I216_MANAGED_"
                    + scenario.upper().replace("-", "_") + "_CHECK: PASS",
                    output.getvalue())
            for term in validate_native.terminal_screen_pty.DESKTOP_COLOR_PROFILES:
                self.assertIn(
                    "NATIVE_DIST_TERMINAL_DESKTOP_COLORS_"
                    + term.upper().replace("-", "_") + "_CHECK: PASS",
                    output.getvalue(),
                )
            # protos test --tui: every PTY scenario and the no-terminal case,
            # always without application library grants.
            scenarios = tuple(validate_native.terminal_screen_pty.TEST_TOOL_SCENARIOS)
            self.assertEqual(list(scenarios), [call.args[1] for call in self.tui_run.call_args_list])
            for call in self.tui_run.call_args_list:
                self.assertEqual([str(installation / "bin/protos")], call.args[0])
            self.tui_no_tty_run.assert_called_once()
            for scenario in scenarios:
                self.assertIn(
                    "NATIVE_DIST_TEST_TOOL_TUI_"
                    + validate_native.test_tool_check_name(scenario) + "_CHECK: PASS",
                    output.getvalue())
            self.assertIn("NATIVE_DIST_TEST_TOOL_TUI_NO_TTY_CHECK: PASS", output.getvalue())
            # Repository routes: the Native payload directly, from a private toolchain.
            self.repository_run.assert_called_once()
            repository = self.repository_run.call_args
            self.assertEqual([str(installation / "libexec/protos-native")], repository.args[0])
            self.assertEqual(installation, repository.args[1])
            self.assertEqual("1.2.3-test", repository.args[3]["PROTOS_IMPLEMENTATION_VERSION"])
            self.assertNotIn("PROTOS_HOME", repository.args[3])
            self.assertIn("NATIVE_DIST_TEST_TOOL_TUI_REPOSITORY_ROUTES_CHECK: PASS", output.getvalue())

    def test_native_test_tool_tui_failure_stops_terminal_validation(self) -> None:
        with self.host_validation() as data:
            installation, environment, screen, active, output, compiled = data
            self.tui_result.problems.append("marker b'unsuccessful Cases' never appeared")
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    installation / "bin/protos", installation, "libc.so.6", installation, environment)
            self.assertNotIn("NATIVE_DIST_TEST_TOOL_TUI_FAILURES_LIST_CHECK: PASS", output.getvalue())
            self.assertNotIn("NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_native_desktop_color_failure_stops_terminal_validation(self) -> None:
        with self.host_validation() as data:
            installation, environment, screen, active, output, compiled = data
            self.desktop_colors_result.problems.append(
                "desktop rendition did not match the controlled profile")
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    installation / "bin/protos", installation,
                    "libc.so.6", installation, environment)
            self.desktop_run.assert_called_once()
            self.desktop_colors_run.assert_called_once()
            self.standalone_run.assert_not_called()
            self.tui_run.assert_not_called()
            self.assertNotIn(
                "NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_native_color_failure_stops_terminal_validation(self) -> None:
        with self.host_validation() as data:
            installation, environment, screen, active, output, compiled = data
            self.colors_result.problems.append(
                "declared RGB rendition was not observed")
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    installation / "bin/protos", installation,
                    "libc.so.6", installation, environment)
            self.colors_run.assert_called_once()
            self.unsupported_run.assert_not_called()
            self.ui_run.assert_not_called()
            self.assertNotIn(
                "NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_native_unsupported_mouse_failure_stops_terminal_validation(self) -> None:
        with self.host_validation() as data:
            installation, environment, screen, active, output, compiled = data
            self.unsupported_result.problems.append("unsupported mouse scenario failed")
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    installation / "bin/protos", installation, "libc.so.6",
                    installation, environment)
            self.ui_run.assert_not_called()
            self.assertNotIn("NATIVE_DIST_TERMINAL_SCREEN_UNSUPPORTED_CHECK: PASS",
                             output.getvalue())
            self.assertNotIn("NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_native_ui_acceptance_failure_stops_terminal_validation(self) -> None:
        with self.host_validation() as data:
            installation, environment, screen, active, output, compiled = data
            self.ui_result.problems.append("marker b'UI-FORM-TITLE-4F' never appeared")
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    installation / "bin/protos", installation, "libc.so.6", installation, environment)
            self.assertNotIn("NATIVE_DIST_TERMINAL_UI_PTY_CHECK: PASS", output.getvalue())
            self.assertNotIn("NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_active_host_requires_exact_complete_markers_and_actual_signal_delivery(self) -> None:
        good = self.HOST_READY + self.HOST_SIGNAL * 3 + self.HOST_PASS
        for evidence in (self.HOST_SIGNAL * 3 + self.HOST_PASS,
                         self.HOST_READY + self.HOST_SIGNAL * 2 + self.HOST_PASS,
                         self.HOST_READY + self.HOST_SIGNAL * 3,
                         b"prefix " + good, good.rstrip(b"\n"),
                         self.HOST_READY + good, good + self.HOST_PASS):
            with self.subTest(evidence=evidence), self.host_validation() as data:
                installation, environment, screen, active, output, compiled = data
                active.stderr = evidence
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_terminal(
                        installation / "bin/protos", installation, "libc.so.6", installation, environment)
                self.assertNotIn("ACTIVE_HOST_HANDLER_CHECK: PASS", output.getvalue())
                self.assertFalse(compiled.call_args.args[0].exists())

    def test_active_host_compilation_and_pty_failures_stop_acceptance(self) -> None:
        for failure in ("compile", "pty", "exit"):
            with self.subTest(failure=failure), self.host_validation() as data:
                installation, environment, screen, active, output, compiled = data
                if failure == "compile":
                    compiled.side_effect = SystemExit("fixture compilation failed")
                elif failure == "pty":
                    active.problems.append("physical resize timed out")
                else:
                    active.returncode = 125
                with self.assertRaises(SystemExit):
                    validate_native.validate_native_terminal(
                        installation / "bin/protos", installation, "libc.so.6", installation, environment)
                self.assertNotIn("ACTIVE_HOST_HANDLER_CHECK: PASS", output.getvalue())
                self.assertNotIn("NATIVE_DIST_TERMINAL=PASS", output.getvalue())

    def test_terminal_host_compiler_requires_strict_flags_and_a_created_library(self) -> None:
        with tempfile.TemporaryDirectory() as raw, \
                mock.patch.object(validate_native, "ffm_fixture_compiler", return_value="/usr/bin/cc"), \
                mock.patch.object(validate_native.subprocess, "run") as compile_c, \
                contextlib.redirect_stderr(io.StringIO()):
            target = Path(raw)
            compile_c.return_value = mock.Mock(returncode=1, stderr="compiler failure")
            with self.assertRaises(SystemExit):
                validate_native.compile_terminal_host_fixture(target)
            compile_c.return_value = mock.Mock(returncode=0, stderr="")
            with self.assertRaises(SystemExit):
                validate_native.compile_terminal_host_fixture(target)
            library = target / "libterminal_screen_host.so"
            library.write_bytes(b"compiled fixture")
            self.assertEqual(library, validate_native.compile_terminal_host_fixture(target))
            command = compile_c.call_args.args[0]
            for flag in ("-shared", "-fPIC", "-std=c11", "-Wall", "-Werror"):
                self.assertIn(flag, command)
            source = Path(validate_native.__file__).resolve().parent / "tests/fixtures/terminal/TerminalScreenHost.c"
            self.assertEqual(str(source), command[-1])
            with mock.patch.object(validate_native, "ffm_fixture_compiler", return_value=None):
                with self.assertRaises(SystemExit):
                    validate_native.compile_terminal_host_fixture(target)

    def test_signal_independent_resize_failure_is_never_skipped(self) -> None:
        harness = validate_native.terminal_screen_pty
        passed, failed = harness.Result(), harness.Result()
        failed.problems.append("physical resize timed out")
        with tempfile.TemporaryDirectory() as raw, \
                mock.patch.object(harness, "system_ncursesw", return_value="libncursesw.so.6"), \
                mock.patch.object(harness, "run_without_terminal", return_value=passed), \
                mock.patch.object(harness, "run_screen", side_effect=[passed, failed]), \
                mock.patch.object(validate_native, "run_ffm_case"), \
                contextlib.redirect_stdout(io.StringIO()), \
                contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                validate_native.validate_native_terminal(
                    Path(raw) / "protos", Path(raw), "libc.so.6", Path(raw), {})


if __name__ == "__main__":
    unittest.main()
