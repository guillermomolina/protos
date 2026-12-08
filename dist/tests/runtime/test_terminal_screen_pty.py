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

"""Shared terminal PTY harness and JVM provider-plan regressions."""

from __future__ import annotations

from pathlib import Path
import os
import sys
import tempfile
import unittest
from unittest import mock

DIST = Path(__file__).resolve().parents[2]
if str(DIST) not in sys.path:
    sys.path.insert(0, str(DIST))

import validate_native
import test_external_foreign_providers


class TerminalScreenProviderPlanTest(unittest.TestCase):
    def test_jvm_plan_includes_ignored_and_active_host_handlers(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.tool.return_value = "java"
        runner.environment.return_value = {}
        result = validate_native.terminal_screen_pty.Result()
        result.stderr = b"TERMINAL-HOST-HANDLER-PASS\n"
        plan = []
        with mock.patch.object(provider_tests.terminal_screen_pty, "system_ncursesw",
                               return_value="libncursesw.so.6"), \
                mock.patch.object(provider_tests.terminal_screen_pty, "run_screen",
                                  return_value=result) as screen, \
                mock.patch.object(provider_tests, "report"):
            provider_tests.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
            self.assertEqual(5, len(plan))
            plan[-2]()
            self.assertTrue(screen.call_args.kwargs["ignore_winch"])
            plan[-1]()
            host = screen.call_args.args[0]
            self.assertIn(str(provider_tests.ROOT / "dist/TerminalScreenHost.java"), host)
            self.assertIn("--foreign-provider-path", host)
            self.assertIn("LIB034_SCREEN_HOST_HANDLER", provider_tests.native_keys())
            self.assertIn("LIB034_SCREEN_IGNORED_WINCH", provider_tests.native_keys())

    def test_missing_active_host_evidence_fails_the_case(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.tool.return_value = "java"
        runner.environment.return_value = {}
        result = validate_native.terminal_screen_pty.Result()
        plan = []
        with mock.patch.object(provider_tests.terminal_screen_pty, "system_ncursesw",
                               return_value="libncursesw.so.6"), \
                mock.patch.object(provider_tests.terminal_screen_pty, "run_screen", return_value=result), \
                mock.patch.object(provider_tests, "report"):
            provider_tests.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
            plan[-1]()
        runner.record.assert_called_with(
            "LIB034_SCREEN_HOST_HANDLER", provider_tests.FAIL,
            "missing active host-handler preservation evidence")


class TerminalScreenHarnessTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def test_output_buffered_before_the_after_stage_is_attributed(self) -> None:
        observations = self.harness.Observations()
        screen = b"\x1b[Hinit"
        observations.begin("pending", len(screen))
        # The presentation output arrives before the diagnostic "after" line.
        screen += b"\x1b[1;1HPENDING-MARK-7Q"
        self.assertEqual([], observations.missing("pending", screen))

    def test_output_before_the_grant_does_not_count(self) -> None:
        observations = self.harness.Observations()
        screen = b"ABCDEFGH" + "e\u0301".encode()
        observations.begin("corner-combining", len(screen))
        self.assertEqual(list(self.harness.PRESENTATIONS["corner-combining"]),
                         observations.missing("corner-combining", screen))
        with self.assertRaises(ValueError):
            observations.missing("corner-wide", screen)
        with self.assertRaises(ValueError):
            observations.begin("unknown", 0)

    def test_expected_sequences_are_not_control_final_bytes(self) -> None:
        for sequences in self.harness.PRESENTATIONS.values():
            for sequence in sequences:
                self.assertGreater(len(sequence), 1)

    def test_final_restoration_compares_complete_attributes(self) -> None:
        before = [1, 2, 3, 4, [b"a", b"b"]]
        self.assertTrue(self.harness.restored(before, [1, 2, 3, 4, [b"a", b"b"]]))
        self.assertFalse(self.harness.restored(before, [1, 2, 3, 5, [b"a", b"b"]]))
        self.assertFalse(self.harness.restored(before, [1, 2, 3, 4, [b"a", b"c"]]))

    def test_child_bootstrap_acquires_the_terminal_then_execs(self) -> None:
        command = self.harness.child_command(7, ["/opt/protos/bin/protos", "x.protos"])
        self.assertEqual(sys.executable, command[0])
        self.assertEqual(["-I", "-c", self.harness.BOOTSTRAP, "7"], command[1:5])
        self.assertEqual(["/opt/protos/bin/protos", "x.protos"], command[5:])
        self.assertIn("TIOCSCTTY", self.harness.BOOTSTRAP)
        self.assertIn("os.execvpe(", self.harness.BOOTSTRAP)
        self.assertIn("signal.SIG_IGN", self.harness.BOOTSTRAP)
        self.assertLess(self.harness.BOOTSTRAP.index("signal.signal("),
                        self.harness.BOOTSTRAP.index("os.execvpe("))

    def test_poll_entry_is_witnessed_before_resize_without_keyboard_input(self) -> None:
        session = self.harness._Session(self.harness.Result(), 10)
        session.process = mock.Mock(pid=123)
        task = mock.MagicMock()
        task.__truediv__.return_value.read_text.return_value = "7 0x1234 0x1 0x32 0 0 0 0 0"
        with mock.patch.object(Path, "iterdir", return_value=[task]), \
                mock.patch.object(session, "exited", return_value=False):
            self.assertTrue(session.wait_for_input_poll())
        with mock.patch.object(session, "wait_for_input_poll", return_value=True) as entered, \
                mock.patch.object(self.harness, "set_size") as resize, \
                mock.patch.object(session, "send") as send:
            session.master = 9
            session.stage("physical-wait")
            entered.assert_called_once()
            resize.assert_called_once_with(9, *self.harness.PHYSICAL_RESIZED)
            send.assert_not_called()

    def test_missing_poll_witness_does_not_change_physical_geometry(self) -> None:
        session = self.harness._Session(self.harness.Result(), 10)
        with mock.patch.object(session, "wait_for_input_poll", return_value=False), \
                mock.patch.object(self.harness, "set_size") as resize, \
                mock.patch.object(session, "send") as send:
            session.stage("return-wait")
            resize.assert_not_called()
            send.assert_not_called()

    def test_ignored_signal_mode_is_only_injected_into_the_child_environment(self) -> None:
        session = self.harness._Session(self.harness.Result(), 10, ignore_winch=True)
        process = mock.Mock()
        with mock.patch.object(self.harness.os, "openpty", return_value=(7, 8)), \
                mock.patch.object(self.harness, "set_size"), \
                mock.patch.object(self.harness, "attributes", return_value=[]), \
                mock.patch.object(self.harness.os, "set_blocking"), \
                mock.patch.object(self.harness.selectors, "DefaultSelector"), \
                mock.patch.object(self.harness.subprocess, "Popen", return_value=process) as start:
            environment = {"TERM": "unrelated"}
            session.start(["protos"], Path("/tmp"), environment)
            self.assertEqual("1", start.call_args.kwargs["env"]["PROTOS_TEST_IGNORE_WINCH"])
            self.assertEqual({"TERM": "unrelated"}, environment)

    def test_timeout_kills_the_child_and_releases_descriptors(self) -> None:
        sleeper = [sys.executable, "-I", "-c", "import time; time.sleep(60)"]
        with tempfile.TemporaryDirectory() as raw:
            before = len(os.listdir("/proc/self/fd"))
            result = self.harness.run_screen(sleeper, Path(raw) / "unused.protos", Path(raw),
                                             dict(os.environ), timeout=1)
            self.assertIn("timed out", result.problems)
            self.assertIsNotNone(result.returncode)
            self.assertNotEqual(0, result.returncode)
            self.assertEqual(before, len(os.listdir("/proc/self/fd")))

    def test_launch_failure_is_reported_and_cleaned_up(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            before = len(os.listdir("/proc/self/fd"))
            result = self.harness.run_screen([str(Path(raw) / "missing-launcher")],
                                             Path(raw) / "unused.protos", Path(raw),
                                             dict(os.environ), timeout=10)
            self.assertFalse(result.ok)
            self.assertEqual(before, len(os.listdir("/proc/self/fd")))


if __name__ == "__main__":
    unittest.main()
