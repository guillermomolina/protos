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
            self.assertEqual(7, len(plan))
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
        screen += b"\x1b[32m\x1b[1;1HPENDING-MARK-7Q"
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

    def test_rendition_replays_state_before_the_observation_offset(self) -> None:
        observations = self.harness.Observations()
        screen = b"\x1b[32mold"
        observations.begin("pending", len(screen))
        screen += b"\x1b[2;1HPENDING-\x1b[32mMARK-7Q"
        self.assertEqual([], observations.missing("pending", screen))
        # The right rendition elsewhere never rescues an unstyled marker.
        screen = b"\x1b[32melsewhere\x1b[0mPENDING-MARK-7Q"
        self.assertEqual([b"PENDING-MARK-7Q"], observations.missing("pending", screen))

    def test_only_markers_after_the_grant_with_uniform_rendition_count(self) -> None:
        observations = self.harness.Observations()
        before = b"\x1b[32mPENDING-MARK-7Q"
        observations.begin("pending", len(before))
        self.assertEqual([b"PENDING-MARK-7Q"], observations.missing("pending", before))
        screen = before + b"PENDING-\x1b[31mMARK-7Q\x1b[32m"
        self.assertEqual([b"PENDING-MARK-7Q"], observations.missing("pending", screen))
        self.assertEqual([], observations.missing("pending", screen + b"PENDING-MARK-7Q"))

    def test_combined_sgr_defaults_and_reverse_cancellation(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b[31;44;7mA\x1b[39mB\x1b[49mC\x1b[27mD"
            b"\x1b[7;32;45mE\x1b[0mF\x1b[7mG\x1b[mH")
        self.assertEqual(b"ABCDEFGH", text)
        self.assertEqual([(1, 4, True), (-1, 4, True), (-1, -1, True),
                          (-1, -1, False), (2, 5, True), (-1, -1, False),
                          (-1, -1, True), (-1, -1, False)], styles)

    def test_equivalent_indexed_colors_and_charset_controls(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b(B\x1b[0;7;38;5;7;48;5;4mA\x1b[27;39;49mB"
            b"\x1b[38:5:1;48:5:2;7mC")
        self.assertEqual(b"ABC", text)
        self.assertEqual([(7, 4, True), (-1, -1, False), (1, 2, True)], styles)

    def test_control_strings_and_partial_controls_cannot_supply_marker_text(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b]0;PENDING-MARK-7Q\x07\x1b[32mX\x1b[4")
        self.assertEqual(b"X", text)
        self.assertEqual([(2, -1, False)], styles)

    def test_each_new_marker_requires_its_own_rendition(self) -> None:
        for name, markers in self.harness.RENDITIONS.items():
            observations = self.harness.Observations()
            observations.begin(name, 0)
            screen = b""
            for marker, (foreground, background, reverse) in markers.items():
                sgr = [0, 7 if reverse else 27,
                       39 if foreground == -1 else 30 + foreground,
                       49 if background == -1 else 40 + background]
                screen += b"\x1b[" + b";".join(str(value).encode() for value in sgr) + b"m" + marker
            self.assertEqual([], observations.missing(name, screen), name)
            # Removing SGR leaves the physical text intact but must fail style
            # witnesses, without relying on one global color/reverse sequence.
            if name in ("pending", "styles", "style-unicode"):
                self.assertTrue(observations.missing(name, b"".join(markers)), name)

    def test_styled_spaces_need_no_literal_space_bytes(self) -> None:
        observations = self.harness.Observations()
        observations.begin("styles", 0)
        screen = (b"\x1b[31;44mSTY-COLOR-2A\x1b[39;42mSTY-BACK-3B"
                  b"\x1b[49;7mSTY-REV-4C\x1b[37;44mSTY-MIX-5D"
                  b"\x1b[45mSTY-SPACE-DM\x1b[3CSTY-END-EN"
                  b"\x1b[0mSTY-PLAIN-7F")
        self.assertEqual([], observations.missing("styles", screen))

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


class TerminalUiProviderPlanTest(unittest.TestCase):
    def test_jvm_plan_registers_the_ui_acceptance_case(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.tool.return_value = "java"
        runner.environment.return_value = {}
        result = validate_native.terminal_screen_pty.Result()
        result.returncode = 0
        plan = []
        with mock.patch.object(provider_tests.terminal_screen_pty, "system_ncursesw",
                               return_value="libncursesw.so.6"), \
                mock.patch.object(provider_tests.terminal_screen_pty, "run_ui",
                                  return_value=result) as ui, \
                mock.patch.object(provider_tests, "report"):
            provider_tests.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
            plan[4]()
        ui.assert_called_once()
        self.assertEqual(provider_tests.CASES / "terminal/terminal-ui.protos", ui.call_args.args[1])
        self.assertIn("--foreign-provider-path", ui.call_args.args[0])
        runner.record.assert_called_with("I201_UI_PTY", provider_tests.PASS, None)
        self.assertIn("I201_UI_PTY", provider_tests.RESULT_KEYS)
        self.assertIn("I201_UI_PTY", provider_tests.native_keys())

    def test_missing_system_ncursesw_makes_the_ui_case_unsupported(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        plan = []
        with mock.patch.object(provider_tests.terminal_screen_pty, "system_ncursesw",
                               return_value=None):
            provider_tests.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
        unsupported = [call.args[0] for call in runner.record.call_args_list
                       if call.args[1] == provider_tests.UNSUPPORTED]
        self.assertIn("I201_UI_PTY", unsupported)


class TerminalUiHarnessTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def session(self) -> object:
        session = self.harness._UiSession(self.harness.Result(), 10)
        session.process = mock.Mock(pid=123)
        session.master = 9
        session.slave = 8
        session.before = ["modes"]
        return session

    def test_stages_follow_the_acceptance_program_order(self) -> None:
        program = (Path(__file__).resolve().parents[3]
                   / "protos/tests/foreign-provider/terminal/terminal-ui.protos")
        text = program.read_text(encoding="utf-8")
        stages = []
        for line in text.splitlines():
            line = line.strip()
            if line.startswith('stage("'):
                stages.append(line[len('stage("'):line.index('")')])
        self.assertEqual(list(self.harness.UI_STAGES), stages)
        self.assertIn('print("' + self.harness.UI_PASS_MARKER + '")', text)
        for name in self.harness.UI_STAGES:
            if name.endswith("-closed"):
                self.assertEqual((("restored",),), self.harness.UI_SCRIPT[name])
                self.assertIn(
                    'stage("' + name + '")\nawaitRestored()',
                    text)

    def test_markers_contain_no_repeated_adjacent_characters(self) -> None:
        for steps in self.harness.UI_SCRIPT.values():
            for step in steps:
                if step[0] == "wait":
                    marker = step[1]
                    self.assertTrue(all(marker[i] != marker[i + 1] for i in range(len(marker) - 1)),
                                    marker)

    def test_input_waits_for_the_physical_marker(self) -> None:
        session = self.session()
        events = []
        chunks = [b"\x1b[Hunrelated", b"UI-CONFIRM-YES-7K"]

        def pump(wait):
            events.append("pump")
            if chunks:
                session.result.screen += chunks.pop(0)

        with mock.patch.object(session, "pump", side_effect=pump), \
                mock.patch.object(session, "settle"), \
                mock.patch.object(session, "exited", return_value=False), \
                mock.patch.object(session, "send", side_effect=lambda data: events.append(data)):
            session.stage("confirm-yes")
        self.assertEqual(["pump", "pump", b"\r"], events)
        self.assertEqual(len(session.result.screen), session.offset)

    def test_a_marker_before_the_offset_does_not_count(self) -> None:
        session = self.session()
        session.result.screen = b"UI-NOTICE-5M"
        session.offset = len(session.result.screen)
        session.deadline = 0
        with mock.patch.object(session, "send") as send, \
                mock.patch.object(session, "exited", return_value=False):
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage("notice")
            send.assert_not_called()
        self.assertIn("marker b'UI-NOTICE-5M' never appeared", session.result.problems)

    def test_missing_marker_fails_without_input_when_the_child_exits(self) -> None:
        session = self.session()
        with mock.patch.object(session, "send") as send, \
                mock.patch.object(session, "exited", return_value=True):
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage("form")
            send.assert_not_called()
        self.assertFalse(session.result.ok)

    def test_unexpected_stage_is_a_failure(self) -> None:
        session = self.session()
        with self.assertRaises(self.harness.UiStepFailure):
            session.stage("surprise")
        self.assertIn("unexpected stage surprise", session.result.problems)

    def test_resize_recovery_observes_warning_then_restored_dialog(self) -> None:
        session = self.session()
        sizes = []
        sent = []
        title = b"UI-RESIZE-TITLE-6R"

        def resize(fd, rows, columns):
            sizes.append((rows, columns))
            # Physical output after each resize: the warning, then the dialog.
            session.result.screen += self.harness.UI_WARNING if len(sizes) == 1 else title

        session.result.screen = title
        with mock.patch.object(self.harness, "set_size", side_effect=resize), \
                mock.patch.object(session, "pump"), \
                mock.patch.object(session, "settle"), \
                mock.patch.object(session, "exited", return_value=False), \
                mock.patch.object(session, "send", side_effect=sent.append):
            session.stage("resize")
        self.assertEqual([self.harness.UI_SMALL, self.harness.INITIAL_SIZE], sizes)
        self.assertEqual([b"\r", b"\r"], sent)
        self.assertTrue(session.result.ok)

    def test_resize_recovery_requires_a_fresh_dialog_after_the_resize(self) -> None:
        session = self.session()
        session.deadline = 0

        def resize(fd, rows, columns):
            if rows == self.harness.UI_SMALL[0]:
                session.result.screen += self.harness.UI_WARNING

        session.result.screen = b"UI-RESIZE-TITLE-6R"
        with mock.patch.object(self.harness, "set_size", side_effect=resize), \
                mock.patch.object(session, "pump"), \
                mock.patch.object(session, "settle"), \
                mock.patch.object(session, "exited", return_value=False), \
                mock.patch.object(session, "send"):
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage("resize")
        self.assertIn("marker b'UI-RESIZE-TITLE-6R' never appeared", session.result.problems)

    def test_closed_stages_compare_complete_attributes(self) -> None:
        session = self.session()
        observations = []

        def observe(fd):
            observations.append("attributes")
            return ["modes"]

        with mock.patch.object(self.harness, "attributes", side_effect=observe), \
                mock.patch.object(session, "acknowledge",
                                  side_effect=lambda data: observations.append(data)):
            session.stage("form-closed")
        self.assertTrue(session.result.ok)
        self.assertEqual(["attributes", b"restored\n"], observations)

        with mock.patch.object(self.harness, "attributes", return_value=["changed"]), \
                mock.patch.object(session, "acknowledge") as acknowledge:
            session.stage("error-closed")
        self.assertFalse(session.result.ok)
        self.assertIn("error-closed", session.result.problems[0])
        acknowledge.assert_called_once_with(b"restored\n")

    def test_ui_timeout_kills_the_child_and_releases_descriptors(self) -> None:
        sleeper = [sys.executable, "-I", "-c", "import time; time.sleep(60)"]
        with tempfile.TemporaryDirectory() as raw:
            before = len(os.listdir("/proc/self/fd"))
            result = self.harness.run_ui(sleeper, Path(raw) / "unused.protos", Path(raw),
                                         dict(os.environ), timeout=1)
            self.assertIn("timed out", result.problems)
            self.assertIn("missing " + self.harness.UI_PASS_MARKER, result.problems)
            self.assertNotEqual(0, result.returncode)
            self.assertEqual(before, len(os.listdir("/proc/self/fd")))

    def test_ui_launch_failure_is_reported_and_cleaned_up(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            before = len(os.listdir("/proc/self/fd"))
            result = self.harness.run_ui([str(Path(raw) / "missing-launcher")],
                                         Path(raw) / "unused.protos", Path(raw),
                                         dict(os.environ), timeout=10)
            self.assertFalse(result.ok)
            self.assertEqual(before, len(os.listdir("/proc/self/fd")))


if __name__ == "__main__":
    unittest.main()
