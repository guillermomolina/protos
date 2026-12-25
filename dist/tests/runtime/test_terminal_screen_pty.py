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
    @staticmethod
    def harness_scenarios() -> tuple:
        # One plan entry per Test Tool scenario plus the no-terminal case.
        return (*validate_native.terminal_screen_pty.TEST_TOOL_SCENARIOS, "repository", "no-tty")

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
            self.assertEqual(
                8 + len(self.harness_scenarios())
                + len(validate_native.terminal_screen_pty.STANDALONE_TERMINAL)
                + len(validate_native.terminal_screen_pty.COLOR_PROFILES)
                + len(validate_native.terminal_screen_pty.DESKTOP_COLOR_PROFILES)
                + len(validate_native.terminal_screen_pty.CURSOR_PROFILES)
                + len(validate_native.terminal_screen_pty.CURSOR_SPECIAL),
                len(plan))
            self.assertTrue(
                set(provider_tests.I216_CURSOR_KEYS).issubset(dict(plan)))
            self.assertTrue(
                set(provider_tests.I214_KEYS).issubset(dict(plan)))
            self.assertTrue(
                set(provider_tests.I213_COLOR_KEYS).issubset(dict(plan)))
            self.assertIn("I213_DESKTOP_PTY", dict(plan))
            self.assertEqual(len(plan), len(dict(plan)))
            dict(plan)["LIB034_SCREEN_IGNORED_WINCH"]()
            self.assertTrue(screen.call_args.kwargs["ignore_winch"])
            dict(plan)["LIB034_SCREEN_HOST_HANDLER"]()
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
            dict(plan)["LIB034_SCREEN_HOST_HANDLER"]()
        runner.record.assert_called_with(
            "LIB034_SCREEN_HOST_HANDLER", provider_tests.FAIL,
            "missing active host-handler preservation evidence")


class TerminalScreenHarnessTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def test_cursor_requests_are_decoded_exactly(self) -> None:
        output = b"\x1b[?25l\x1b[?25h\x1b[6 q\x1b[4;31mX\x1b[0m\x1b[2 q"
        self.assertEqual([6, 2], self.harness.cursor_shapes(output))
        self.assertTrue(self.harness.cursor_visible(output))
        self.assertTrue(self.harness.underlined(output))
        self.assertFalse(self.harness.underlined(b"\x1b[34mX"))
        self.assertFalse(self.harness.cursor_visible(b"\x1b[?25h\x1b[?25l"))
        self.assertIsNone(self.harness.cursor_visible(b"plain"))

    def test_disabled_mouse_reporting_is_detected_even_when_restored(self) -> None:
        disabled = self.harness.mouse_disabled
        self.assertFalse(disabled(b"\x1b[?1006;1000h\x1b[?1002h\x1b[?25lX\x1b[?1002h"))
        for sequence in (b"\x1b[?1000l", b"\x1b[?1002l", b"\x1b[?1006;1000l"):
            with self.subTest(sequence=sequence):
                self.assertTrue(disabled(b"X" + sequence + b"\x1b[?1002h"))

    def test_drag_presentations_must_not_disable_mouse_reporting(self) -> None:
        for sequence, expected in (
                (b"\x1b[?1002h", []),
                (b"\x1b[?1000l\x1b[?1002h", ["a presentation disabled mouse reporting"])):
            with self.subTest(sequence=sequence):
                session = self.harness._Session(self.harness.Result(), 10)
                # Resets before the drag Screen was established do not count.
                session.result.screen = b"\x1b[?1000l\x1b[?1006;1000h\x1b[?1002h"
                with mock.patch.object(session, "pump"), mock.patch.object(session, "send"):
                    session.stage("drag-before-present")
                    session.result.screen += b"DRAG" + sequence
                    session.stage("drag-interrupt")
                self.assertEqual(expected, session.result.problems)

    def test_visibility_must_precede_the_shape(self) -> None:
        good = b"\x1b[?25l\x1b[1;8HCUR\x1b[?25h\x1b[6 q"
        self.assertEqual([], self.harness.shape_order_problems("cursor-bar", good))
        wrong = b"\x1b[?25l\x1b[1;8HCUR\x1b[6 q\x1b[?25h"
        self.assertTrue(self.harness.shape_order_problems("cursor-bar", wrong))
        late = b"\x1b[?25l\x1b[5 q\x1b[?12l"
        self.assertTrue(self.harness.shape_order_problems("cursor-blinking", late))
        self.assertEqual([], self.harness.shape_order_problems("cursor-hidden", b"\x1b[?25l"))

    def test_underline_and_reverse_are_replayed_across_segments(self) -> None:
        decode = self.harness.underline_rendition_bytes
        text, styles, _ = decode(b"\x1b[7mA" + b"B" + b"\x1b[27mC\x1b[4mD\x1b[24mE")
        self.assertEqual(b"ABCDE", text)
        self.assertEqual([True, True, False, False, False], [style[2] for style in styles])
        self.assertEqual([False, False, False, True, False], [style[3] for style in styles])
        _, styles, _ = decode(b"\x1b[4;7mF\x1b[0mG")
        self.assertEqual((-1, -1, True, True), styles[0])
        self.assertEqual((-1, -1, False, False), styles[1])
        # Extended color components are never attributes.
        _, styles, _ = decode(b"\x1b[38;5;4mH\x1b[48;2;4;7;24mI\x1b[38:2::4:7:27mJ")
        self.assertEqual([False, False, False], [style[3] for style in styles])
        self.assertEqual([False, False, False], [style[2] for style in styles])
        self.assertEqual(4, styles[0][0])
        # The historical contract keeps three-element styles.
        _, legacy, _ = self.harness.rendition_bytes(b"\x1b[4;7mK")
        self.assertEqual([(-1, -1, True)], legacy)

    def test_cell_style_reads_the_effective_witness(self) -> None:
        screen = b"\x1b[Hpq\x1b[1;2H\x1b[4mq\x1b[24m"
        mark = len(screen)
        self.assertEqual((-1, -1, False, True), self.harness.cell_style(screen, b"q"))
        # ncurses rewrites only changed cells: an unchanged p keeps its state.
        screen += b"\x1b[1;2Hq"
        self.assertEqual((-1, -1, False, False), self.harness.cell_style(screen, b"q"))
        self.assertEqual((-1, -1, False, False), self.harness.cell_style(screen, b"p"))
        self.assertIsNotNone(self.harness.cell_style(screen, b"q", mark))
        self.assertIsNone(self.harness.cell_style(screen, b"p", mark))
        colored = b"\x1b[31;44mt\x1b[1;1H\x1b[31;44;7mt"
        self.assertEqual((1, 4, True, False), self.harness.cell_style(colored, b"t"))

    def test_cue_expectations_are_declared_per_profile(self) -> None:
        profiles = self.harness.CURSOR_PROFILES
        plain = (-1, -1, False, False)
        colored = (1, -1, False, False)
        reversed_cell = (-1, -1, True, False)
        cue = self.harness.cue_style
        self.assertEqual((-1, -1, False, True), cue(plain, "barUnderline", profiles["cursor-shapes"]))
        self.assertEqual(plain, cue(plain, "bar", profiles["cursor-shapes"]))
        self.assertEqual(plain, cue(plain, "barUnderline", profiles["cursor-no-underline"]))
        self.assertEqual(colored, cue(colored, "barUnderline", profiles["cursor-ncv-underline"]))
        self.assertEqual(reversed_cell, cue(reversed_cell, "barUnderline", profiles["cursor-shapes"]))
        self.assertEqual((-1, -1, True, False), cue(plain, "bar", profiles["cursor-no-shapes"]))
        self.assertEqual((-1, -1, True, False), cue(colored, "bar", profiles["cursor-ncv-reverse"]))
        self.assertEqual((1, -1, True, False), cue(colored, "bar", profiles["cursor-no-shapes"]))

    def test_cue_moves_and_withdraws_on_witness_cells(self) -> None:
        profile = self.harness.CURSOR_PROFILES["cursor-no-shapes"]
        bases = {"q": (-1, -1, False, False), "r": (-1, -1, False, False)}
        screen = b"\x1b[?25lqr\x1b[1;1H\x1b[7mq\x1b[27m"
        self.assertEqual([], self.harness.cursor_frame_problems(
            "cursor-bar", "q", "bar", screen, screen, 0, bases, None, profile))
        mark = len(screen)
        moved = screen + b"\x1b[1;1Hq\x1b[7mr\x1b[27m"
        self.assertEqual([], self.harness.cursor_frame_problems(
            "cursor-move", "r", "bar", moved[mark:], moved, mark, bases, "q", profile))
        stale = screen + b"\x1b[1;2H\x1b[7mr\x1b[27m"
        problems = self.harness.cursor_frame_problems(
            "cursor-move", "r", "bar", stale[mark:], stale, mark, bases, "q", profile)
        self.assertTrue(any("not withdrawn" in problem for problem in problems))

    def test_cursor_scenarios_are_declared_together(self) -> None:
        self.assertEqual({"cursor-sigint": "cursor-shapes"}, self.harness.CURSOR_SPECIAL)
        for profile in self.harness.CURSOR_PROFILES.values():
            self.assertTrue(profile.term.startswith("protos-cursor-"))
        self.assertTrue(self.harness.CURSOR_PROFILES["cursor-no-visibility"].refused)
        self.assertEqual("open", self.harness.CURSOR_STAGES[0])
        self.assertEqual(
            ("editing", "overwrite", "replacement", "keys", "closed"),
            self.harness.CURSOR_STAGES[-5:])
        self.assertEqual(
            2 * len(self.harness.CURSOR_FRAMES) + 6,
            len(self.harness.CURSOR_STAGES))
        with self.assertRaises(ValueError):
            self.harness.run_managed_cursor(["unused"], Path("unused.protos"), Path("."), {}, "vt100")

    def test_only_the_sigint_variant_is_cooperative(self) -> None:
        with mock.patch.object(self.harness, "grant_options", return_value=["--grant"]):
            ordinary = self.harness.cursor_command(["protos"], Path("p.protos"), False)
            interrupted = self.harness.cursor_command(["protos"], Path("p.protos"), True)
        self.assertEqual(["protos", "--grant", "p.protos"], ordinary)
        self.assertEqual(["protos", "--cooperative-interrupt", "--grant", "p.protos", "signal"],
                         interrupted)

    def _cursor_session(self, screen: bytes) -> object:
        result = self.harness.Result()
        result.screen = screen
        session = self.harness._CursorSession(
            result, 1, self.harness.CURSOR_PROFILES["cursor-shapes"], signal_variant=True)
        session.process = mock.Mock(pid=4321)
        session.selector = mock.Mock()
        session.selector.get_map.return_value = {}
        return session

    def test_sigint_is_sent_once_only_after_the_shape_is_established(self) -> None:
        established = b"\x1b[?25l\x1b[?25h\x1b[5 q"
        session = self._cursor_session(established)
        with mock.patch.object(self.harness.os, "getpgid", return_value=4321), \
                mock.patch.object(self.harness.os, "getpgrp", return_value=1), \
                mock.patch.object(self.harness.os, "killpg") as kill:
            session.stage("waiting")
            session.stage("waiting")
        kill.assert_called_once_with(4321, self.harness.signal.SIGINT)
        self.assertIn("waiting was reported more than once", session.result.problems)
        early = self._cursor_session(b"\x1b[?25l")
        with mock.patch.object(self.harness.os, "killpg") as kill:
            early.stage("waiting")
        kill.assert_not_called()
        self.assertTrue(early.result.problems)

    def test_editing_waits_for_each_published_frame(self) -> None:
        session = self._cursor_session(
            b"\x1b[?25hINS\x1b[6 q")
        session.send = mock.Mock()
        session.settle = mock.Mock()

        session.stage("editing")
        session.send.assert_called_once_with(b"\x1b[2~")
        self.assertEqual([], session.result.problems)

        session.result.screen += b"\x1b[?25lOVR\x1b[?25h\x1b[2 q"
        session.stage("overwrite")
        self.assertEqual(
            [mock.call(b"\x1b[2~"), mock.call(b"Q")],
            session.send.call_args_list)
        self.assertEqual([], session.result.problems)

        session.stage("replacement")
        self.assertEqual(mock.call(b"\x1b"), session.send.call_args_list[-1])

    def test_overwrite_requires_new_block_after_insert(self) -> None:
        session = self._cursor_session(
            b"\x1b[?25hINS\x1b[6 q")
        session.send = mock.Mock()
        session.settle = mock.Mock()
        session.stage("editing")
        session.result.screen += b"OVR"
        session.stage("overwrite")
        self.assertIn(
            "editing: Insert did not show the overwrite block",
            session.result.problems)

    def test_restoration_retains_visibility_established_before_sigint(self) -> None:
        profile = self.harness.CURSOR_PROFILES["cursor-shapes"]
        prefix = b"\x1b[?25l\x1b[?25h\x1b[5 q"
        suffix = b"\x1b[?1049l\x1b[2 q"
        check = self.harness.restoration_problems

        self.assertEqual([], check(
            prefix + suffix, profile, True, after=len(prefix)))

        self.assertTrue(check(
            prefix + b"\x1b[?25l" + suffix,
            profile, True, after=len(prefix)))

        self.assertTrue(check(
            prefix + suffix, profile, True,
            after=len(prefix + suffix)))

        self.assertTrue(check(
            prefix + b"\x1b[?1049l",
            profile, True, after=len(prefix)))

    def test_refused_acquisition_requires_the_expected_error(self) -> None:
        profile = self.harness.CURSOR_PROFILES["cursor-no-visibility"]
        session = self._cursor_session(b"")
        result = session.result
        result.returncode = 1
        result.stages = ["open"]
        result.stderr = (
            b'Error: Object {operation: "openControlling", '
            b'kind: "unsupported"}\n')
        result.screen = b"\x1b[?1049h\x1b[?1049l"
        check = self.harness.cursor_result_problems

        self.assertEqual([], check(session, result, profile, False))

        result.stderr = b"Unrelated error"
        self.assertTrue(check(session, result, profile, False))

        result.stderr = (
            b'Error: Object {operation: "openControlling", '
            b'kind: "unsupported"}\n')
        result.returncode = -2
        self.assertTrue(check(session, result, profile, False))

    def test_sigint_requires_an_isolated_process_group(self) -> None:
        session = self._cursor_session(b"\x1b[?25h\x1b[5 q")
        with mock.patch.object(self.harness.os, "getpgid", return_value=1), \
                mock.patch.object(self.harness.os, "getpgrp", return_value=1), \
                mock.patch.object(self.harness.os, "killpg") as kill:
            session.stage("waiting")
        kill.assert_not_called()
        self.assertIn("the child does not lead its own isolated process group",
                      session.result.problems)

    def test_sigint_results_require_cooperative_cleanup_and_restoration(self) -> None:
        profile = self.harness.CURSOR_PROFILES["cursor-shapes"]
        session = self._cursor_session(b"")
        session.signalled = 1
        session.signal_offset = 0
        result = session.result
        result.stages = ["open", "waiting", "closed"]
        result.returncode = 130
        result.screen = b"\x1b[?25h\x1b[5 q\x1b[?1049l\x1b[2 q"
        self.assertEqual([], self.harness.cursor_result_problems(session, result, profile, True))
        # Direct termination is not a cooperative cleanup.
        result.returncode = -2
        self.assertTrue(self.harness.cursor_result_problems(session, result, profile, True))
        result.returncode = 130
        result.stages = ["open", "waiting"]
        self.assertTrue(self.harness.cursor_result_problems(session, result, profile, True))
        result.stages = ["open", "waiting", "closed"]
        # A reset before the shape was established is no restoration.
        session.signal_offset = 10
        result.screen = b"\x1b[2 q\x1b[?25h\x1b[5 q\x1b[?1049l"
        self.assertTrue(self.harness.cursor_result_problems(session, result, profile, True))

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

    def test_forced_redraw_requires_output_after_the_disturbance(self) -> None:
        observations = self.harness.Observations()
        styled = b"\x1b[32m\x1b[44m\x1b[7m\x1b[16;1HFORCED-REDRAW-6T\x1b[0m"
        screen = b"\x1b[Hinit"
        observations.begin("forced-initial", len(screen))
        screen += styled
        self.assertEqual([], observations.missing("forced-initial", screen))
        screen += self.harness.DISTURBANCE
        # The marker of the first presentation never satisfies the forced one.
        observations.begin("forced-redraw", len(screen))
        self.assertEqual([b"FORCED-REDRAW-6T"], observations.missing("forced-redraw", screen))
        # Unstyled repaint text does not satisfy the expected rendition either.
        self.assertEqual([b"FORCED-REDRAW-6T"],
                         observations.missing("forced-redraw", screen + b"FORCED-REDRAW-6T"))
        screen += styled
        self.assertEqual([], observations.missing("forced-redraw", screen))

    def test_forced_redraw_stages_follow_the_acceptance_program(self) -> None:
        program = (Path(__file__).resolve().parents[3]
                   / "protos/tests/foreign-provider/terminal/terminal-screen.protos")
        text = program.read_text(encoding="utf-8")
        self.assertIn('presentation(screen, "forced-initial"', text)
        self.assertIn('stage("disturb")', text)
        self.assertIn('presentation(screen, "forced-redraw", () => null, forceRedraw: true)', text)
        stages = list(self.harness.EXPECTED_STAGES)
        initial = stages.index("after forced-initial")
        self.assertEqual(["disturb", "before forced-redraw", "after forced-redraw", "keys"],
                         stages[initial + 1:initial + 5])

    def test_disturbance_is_drained_before_the_forced_grant(self) -> None:
        result = self.harness.Result()
        session = self.harness._Session(result, 5)
        session.slave = 8
        # A running child: the disturbance wait polls it before draining output.
        session.process = mock.Mock()
        session.process.poll.return_value = None
        session.observations.begin("forced-initial", 0)
        written = []

        def pump(wait: float) -> None:
            result.screen += self.harness.DISTURBANCE

        with mock.patch.object(self.harness.os, "write",
                               side_effect=lambda fd, data: written.append((fd, data))), \
                mock.patch.object(session, "pump", side_effect=pump), \
                mock.patch.object(session, "send") as send:
            session.stage("disturb")
        self.assertEqual([(8, self.harness.DISTURBANCE)], written)
        send.assert_called_once_with(b"g")
        self.assertEqual([], result.problems)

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

    def test_direct_rgb_components_are_never_independent_operations(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b[7;38;2;0;7;27mA\x1b[48;2;39;49;0mB\x1b[38:2::0:0:7mC"
            b"\x1b[48:2::27:39:49mD\x1b[38:2:0:7:27mE\x1b[0mF")
        self.assertEqual(b"ABCDEF", text)
        self.assertEqual([((0, 7, 27), -1, True), ((0, 7, 27), (39, 49, 0), True),
                          ((0, 0, 7), (39, 49, 0), True), ((0, 0, 7), (27, 39, 49), True),
                          ((0, 7, 27), (27, 39, 49), True), (-1, -1, False)], styles)

    def test_rgb_is_distinct_from_indexes_and_changes_independently(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b[38;5;1;48;2;0;0;1mA\x1b[38;2;0;0;1mB\x1b[39mC\x1b[49;7mD"
            b"\x1b[27;96;101mE\x1b[38:5:200;48:2::1:2:3mF")
        self.assertEqual(b"ABCDEF", text)
        self.assertEqual([(1, (0, 0, 1), False), ((0, 0, 1), (0, 0, 1), False),
                          (-1, (0, 0, 1), False), (-1, -1, True), (14, 9, False),
                          (200, (1, 2, 3), False)], styles)
        self.assertNotEqual((0, 0, 1), 1)

    def test_incomplete_extended_colors_change_nothing(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b[31mA\x1b[38;2;0;7mB\x1b[48;5mC\x1b[38:2::1:2mD\x1b[7;38;5m"
            b"E\x1b[38;2")
        self.assertEqual(b"ABCDE", text)
        self.assertEqual([(1, -1, False), (1, -1, False), (1, -1, False),
                          (1, -1, False), (1, -1, True)], styles)

    def test_invalid_rgb_groups_cannot_fabricate_color_evidence(self) -> None:
        text, styles, _ = self.harness.rendition_bytes(
            b"\x1b[31;7mA"
            b"\x1b[38:2:1:10:20:30mB"
            b"\x1b[38:2::10::30mC"
            b"\x1b[38:2::10:20:256mD"
            b"\x1b[38:2::10:20:30:40mE"
            b"\x1b[38;2;10;20;48:5:4mF"
            b"\x1b[38;2;10;;30mG"
            b"\x1b[38;5;mH"
            b"\x1b[38:2:0:10:20:30mI"
            b"\x1b[48:2::39:49:0;27mJ"
            b"\x1b[38;2")
        self.assertEqual(b"ABCDEFGHIJ", text)
        self.assertEqual(
            [(1, -1, True)] * 8
            + [((10, 20, 30), -1, True),
               ((10, 20, 30), (39, 49, 0), False)],
            styles)

    def test_color_profiles_cover_every_marker_and_profile_family(self) -> None:
        self.assertEqual(
            {"vt100", "xterm", "xterm-limited", "xterm-16color",
             "xterm-256color", "xterm-256color-colon", "xterm-direct",
             "xterm-direct16", "xterm-direct256", "xterm-88color"},
            set(self.harness.COLOR_PROFILES))
        self.assertEqual(set(self.harness.COLOR_PROFILES),
                         set(self.harness.COLOR_FIXTURE_TERMS))
        self.assertEqual(
            self.harness.COLOR_PROFILES["xterm-256color"],
            self.harness.COLOR_PROFILES["xterm-256color-colon"])
        self.assertNotEqual(
            self.harness.COLOR_PROFILES["xterm"][b"CLR-A1"],
            self.harness.COLOR_PROFILES["xterm-limited"][b"CLR-A1"])
        for term, expected in self.harness.COLOR_PROFILES.items():
            self.assertEqual(set(self.harness.COLOR_MARKERS), set(expected), term)
        # A direct profile never accepts an indexed degradation of RGB.
        direct = self.harness.COLOR_PROFILES["xterm-direct256"]
        self.assertEqual(((0, 1, 1), (0, 1, 255), False), direct[b"CLR-D4"])

    def test_missing_terminfo_compiler_is_not_accepted(self) -> None:
        with mock.patch.object(self.harness.shutil, "which", return_value=None):
            result = self.harness.run_screen_colors(
                ["unused"], Path("unused.protos"), Path("."),
                {}, "xterm-direct")
        self.assertFalse(result.ok)
        self.assertIn("tic is not installed", result.problems[0])

    def test_terminfo_fixture_compilation_failure_is_not_accepted(self) -> None:
        failed = mock.Mock(
            returncode=1, stdout=b"", stderr=b"invalid terminfo")
        with (
            mock.patch.object(
                self.harness.shutil, "which", return_value="/usr/bin/tic"),
            mock.patch.object(
                self.harness.subprocess, "run", return_value=failed),
        ):
            result = self.harness.run_screen_colors(
                ["unused"], Path("unused.protos"), Path("."),
                {}, "xterm-direct")
        self.assertFalse(result.ok)
        self.assertIn("invalid terminfo", result.problems[0])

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
            dict(plan)["I201_UI_PTY"]()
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
        self.assertIn("I213_DESKTOP_PTY", unsupported)
        self.assertTrue(set(provider_tests.I213_COLOR_KEYS).issubset(unsupported))


class TestToolTuiPlanTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def failure_frame(self, indexed: bool = False) -> bytes:
        red = b"\x1b[38:5:217m" if indexed else b"\x1b[38;5;217m"
        cyan = b"\x1b[38;5;6m" if indexed else b"\x1b[36m"
        return (b"\x1b[7m> " + red + b"FAIL\x1b[39m "
                + self.harness.TEST_TOOL_FIRST_IDENTITY
                + b"\x1b[0m\x1b[H" + red + b"FAIL\x1b[0m first failure"
                + b"\x1b[2;1Htests/FailingTest.protos"
                + b"\x1b[5;1H" + cyan + b"[stdout readable 0-13/13]\x1b[0m"
                + b"FIRST-OUT-3K\\n\x1b[7;1H" + red + b"[stderr empty]\x1b[0m")

    def test_scenarios_require_readable_identities_and_the_authoritative_diagnostic(self) -> None:
        scenarios = self.harness.TEST_TOOL_SCENARIOS
        for name in ("failures-list", "failures-detail"):
            markers = [step[1] for step in scenarios[name][3] if step[0] == "wait"]
            self.assertIn(b"> FAIL " + self.harness.TEST_TOOL_FIRST_IDENTITY, markers)
            self.assertIn(b"FAIL first failure", markers)
            self.assertIn(b"tests/FailingTest.protos", markers)
        markers = [step[1] for step in scenarios["failures-list"][3] if step[0] == "wait"]
        self.assertIn(b"> FAIL " + self.harness.TEST_TOOL_SECOND_IDENTITY, markers)
        self.assertIn(b"FAIL second failure", markers)
        infra = scenarios["infra"][3]
        self.assertIn(("wait", b"> INFRA " + self.harness.TEST_TOOL_INFRA_IDENTITY), infra)
        self.assertIn(("key", self.harness.ENTER), infra)
        self.assertIn(("wait", b"tests/InfraTest.protos"), infra)
        self.assertIn(("wait", self.harness.TEST_TOOL_INFRA_DIAGNOSTIC), infra)

    def test_real_rendition_observer_accepts_equivalent_sgr_but_rejects_plain_headings(self) -> None:
        for indexed in (False, True):
            with self.subTest(indexed=indexed):
                frame = self.failure_frame(indexed)
                self.assertEqual([], self.harness.test_tool_presentation_problems(frame, "failures-detail"))
                plain, _, _ = self.harness.rendition_bytes(frame)
                problems = self.harness.test_tool_presentation_problems(plain, "failures-detail")
                self.assertTrue(any("styled Test Tool heading" in value for value in problems))
                self.assertIn("missing reverse-video selected failure identity", problems)
        frame = self.failure_frame() + b"\x1b[0mFAIL v1.0123abcd"
        self.assertIn("an opaque CaseRef was displayed as a failure heading",
                      self.harness.test_tool_presentation_problems(frame, "failures-detail"))
        self.assertIn("a missing diagnostic consumed a presentation row",
                      self.harness.test_tool_presentation_problems(
                          self.failure_frame() + b"diagnostic: none", "failures-detail"))

    def test_basic_classification_color_is_not_extended_rendition(self) -> None:
        frame = self.failure_frame().replace(b"\x1b[38;5;217m", b"\x1b[31m")
        problems = self.harness.test_tool_presentation_problems(
            frame, "failures-detail")
        self.assertTrue(any("styled Test Tool heading" in problem
                            for problem in problems))
        self.assertIn("missing reverse-video selected failure identity", problems)

    def test_infrastructure_style_and_diagnostic_are_independent_requirements(self) -> None:
        frame = (b"\x1b[7m> \x1b[38;5;222mINFRA\x1b[39m " + self.harness.TEST_TOOL_INFRA_IDENTITY
                 + b"\x1b[0m\x1b[H\x1b[38;5;222mINFRA\x1b[0m signals a non-transferable error"
                 + b"\x1b[2;1Htests/InfraTest.protos\x1b[3;1H")
        self.assertIn("missing authoritative infrastructure diagnostic on Screen",
                      self.harness.test_tool_presentation_problems(frame, "infra"))
        self.assertEqual([], self.harness.test_tool_presentation_problems(
            frame + self.harness.TEST_TOOL_INFRA_DIAGNOSTIC, "infra"))

    def test_rendition_normalization_keeps_raw_freshness_and_literal_evidence(self) -> None:
        result = self.harness.Result()
        session = self.harness._TestToolSession(result, 5, ())
        marker = b"> FAIL " + self.harness.TEST_TOOL_FIRST_IDENTITY
        result.screen = self.failure_frame()
        with mock.patch.object(session, "pump"), mock.patch.object(session, "send"):
            session.fresh()
            with mock.patch.object(session, "exited", return_value=True):
                self.assertFalse(session.wait_for(marker))
            result.screen += self.failure_frame(indexed=True)
            self.assertTrue(session.wait_for(marker))
            self.assertGreater(session.offset, len(self.failure_frame()))
            session.fresh()
            result.screen += b"\x1b[31mPASS\x1b[0m 1\x1b[33m  FAIL\x1b[0m 2"
            self.assertTrue(session.wait_for(b"PASS 1  FAIL 2"))
            session.fresh()
            result.screen += b"\\x1b[31m[stdout]\\n"
            self.assertTrue(session.wait_for(b"\\x1b[31m[stdout]\\n"))

    def test_ordinary_post_close_refs_do_not_count_as_displayed_headings(self) -> None:
        def run(session):
            session.result.screen = self.failure_frame()
            session.result.stdout = self.harness.TEST_TOOL_BOOTSTRAP
            session.result.stderr = b"FAIL v1.0123abcd\n2 passed, 2 failed\n"
            session.result.returncode = 1

        with mock.patch.object(self.harness._TestToolSession, "start"), \
                mock.patch.object(self.harness._TestToolSession, "run", run), \
                mock.patch.object(self.harness._TestToolSession, "close"), \
                mock.patch.object(self.harness, "_private_project", return_value=Path("/project")):
            result = self.harness.run_test_tool_tui(["protos"], "failures-detail", Path("/"), {})
        self.assertEqual([], result.problems)

    def test_jvm_plan_registers_every_scenario_without_library_grants(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.tool.return_value = "java"
        runner.environment.return_value = {}
        result = self.harness.Result()
        plan = []
        scenarios = tuple(self.harness.TEST_TOOL_SCENARIOS)
        with mock.patch.object(provider_tests.terminal_screen_pty, "system_ncursesw",
                               return_value="libncursesw.so.6"), \
                mock.patch.object(provider_tests.terminal_screen_pty, "run_test_tool_tui",
                                  return_value=result) as tui, \
                mock.patch.object(provider_tests.terminal_screen_pty,
                                  "run_test_tool_without_terminal", return_value=result) as no_tty, \
                mock.patch.object(provider_tests.terminal_screen_pty,
                                  "run_test_tool_repository", return_value=result) as repository, \
                mock.patch.object(provider_tests, "report"):
            provider_tests.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
            operations = dict(plan)
            for scenario in scenarios:
                key = "I202_TEST_TOOL_TUI_" + scenario.upper().replace("-", "_")
                operations[key]()
            operations["I202_TEST_TOOL_TUI_REPOSITORY_ROUTES"]()
            operations["I202_TEST_TOOL_TUI_NO_TTY"]()
        repository.assert_called_once()
        payload = repository.call_args.args[0]
        self.assertEqual("com.guillermomolina.protos.cli.ProtosCli", payload[-3])
        self.assertEqual(["--foreign-provider-path", "/provider.jar"], payload[-2:])
        self.assertNotIn(str(Path("/installed/bin/protos")), payload)
        self.assertEqual(Path("/installed"), repository.call_args.args[1])
        self.assertEqual(list(scenarios), [call.args[1] for call in tui.call_args_list])
        for call in tui.call_args_list:
            launcher = call.args[0]
            self.assertEqual(["--foreign-provider-path", "/provider.jar"], launcher[1:])
            self.assertNotIn("--allow-library", launcher)
        no_tty.assert_called_once()
        for key in provider_tests.I202_KEYS:
            self.assertIn(key, provider_tests.RESULT_KEYS)
            self.assertIn(key, provider_tests.native_keys())
        self.assertEqual(len(scenarios) + 2, len(provider_tests.I202_KEYS))

    def test_scenarios_cover_the_required_acceptance_matrix(self) -> None:
        scenarios = self.harness.TEST_TOOL_SCENARIOS
        exits = {entry[2] for entry in scenarios.values()}
        self.assertEqual({0, 1, 3, self.harness.TEST_TOOL_INTERRUPTED_EXIT}, exits)
        self.assertEqual(130, self.harness.TEST_TOOL_INTERRUPTED_EXIT)
        steps = [step for entry in scenarios.values() for step in entry[3]]
        kinds = {step[0] for step in steps}
        self.assertTrue({"wait", "key", "resize", "stderr", "disturb", "hangup",
                         "interrupt"} <= kinds)
        keys = {step[1] for step in steps if step[0] == "key"}
        self.assertTrue({self.harness.ENTER, self.harness.ESCAPE, self.harness.DOWN,
                         self.harness.UP, self.harness.BACKSPACE, b"q"} <= keys)
        sizes = {step[1] for step in steps if step[0] == "resize"}
        self.assertIn(self.harness.TINY, sizes)
        # Dismissal from the list and from the detail view.
        list_steps = scenarios["failures-list"][3]
        detail_steps = scenarios["failures-detail"][3]
        self.assertEqual(("key", b"q"), list_steps[-1])
        self.assertEqual(("wait", b"FIRST-OUT-3K"), detail_steps[-2])
        self.assertEqual(("key", b"q"), detail_steps[-1])
        # Logical order: the first failure is inspected before the second.
        flat = [step[1] for step in list_steps if step[0] == "wait"]
        self.assertLess(flat.index(b"FIRST-OUT-3K"), flat.index(self.harness.TEST_TOOL_SECOND_LINE))
        # Escaped evidence is the single escaping, never doubled.
        self.assertEqual(b"\\r\\t\\\\\\x1b\\x00\\xc3(\\xff", self.harness.TEST_TOOL_SECOND_ESCAPES)
        self.assertEqual(("presentation-failure", 1),
                         ("presentation-failure", scenarios["presentation-failure"][2]))
        self.assertIn(self.harness.TEST_TOOL_PRESENTATION_ERROR,
                      scenarios["presentation-failure"][4])

    def test_adaptive_scenarios_cover_narrow_minimal_confirmation_and_inspection(self) -> None:
        scenarios = self.harness.TEST_TOOL_SCENARIOS
        for name in ("adaptive-controls", "invisible-confirmation", "resume-inspection"):
            self.assertEqual("controlled", scenarios[name][0])
            self.assertEqual(1, scenarios[name][2])
            self.assertEqual((b"8 passed, 1 failed",), scenarios[name][4])
            steps = scenarios[name][3]
            # Every controlled Case completes and is inspected at the end.
            self.assertEqual([("release", 8), ("wait", self.harness.TEST_TOOL_FAILURES),
                              ("key", b"q")], list(steps[-3:]))
        adaptive = list(scenarios["adaptive-controls"][3])
        narrow = adaptive.index(("resize", self.harness.NARROW))
        self.assertEqual(("wait", b"S 9 A 5"), adaptive[narrow + 1])
        pause = adaptive.index(("key", b"p"))
        minimal = adaptive.index(("resize", (1, 1)))
        resume = adaptive.index(("key", b"r"))
        # Paused (observed) before the minimal resize; minimal observed before Resume;
        # fresh resumed evidence afterwards; then the wide running dashboard.
        self.assertLess(narrow, pause)
        self.assertEqual(("wait", b"PAUSING"), adaptive[pause + 1])
        self.assertLess(pause + 1, minimal)
        self.assertEqual(("wait", b"P"), adaptive[minimal + 1])
        self.assertEqual(minimal + 2, resume)
        self.assertEqual(("wait", b"R"), adaptive[resume + 1])
        self.assertEqual(("resize", self.harness.INITIAL_SIZE), adaptive[resume + 2])
        self.assertEqual(("wait", b"RUNNING elapsed"), adaptive[resume + 3])
        self.assertEqual(1, adaptive.count(("key", b"p")))
        invisible = list(scenarios["invisible-confirmation"][3])
        stop = invisible.index(("key", b"s"))
        # A republished frame is observed after Stop is requested and before y.
        self.assertEqual(("wait", b"S 9 A 5"), invisible[stop + 1])
        self.assertEqual(("key", b"y"), invisible[stop + 2])
        self.assertNotIn(("wait", b"Confirm Stop"), invisible)
        self.assertIn(("wait", b"queued 4"), invisible)
        inspection = list(scenarios["resume-inspection"][3])
        self.assertLess(inspection.index(("wait", b"PAUSING")), inspection.index(("key", b"i")))
        self.assertLess(inspection.index(("wait", self.harness.TEST_TOOL_FAILURES)),
                        inspection.index(("key", b"r")))
        self.assertLess(inspection.index(("key", b"r")), inspection.index(("wait", b"RUNNING")))
        for name in ("adaptive-controls", "invisible-confirmation", "resume-inspection"):
            key = "I202_TEST_TOOL_TUI_" + name.upper().replace("-", "_")
            self.assertIn(key, test_external_foreign_providers.FOREIGN_PARTITIONS["tui-control"])

    def test_interruption_scenarios_cover_both_routes_while_running_and_inspecting(self) -> None:
        scenarios = self.harness.TEST_TOOL_SCENARIOS
        expected = {
            "interrupt-running-keyboard": ("stalled", self.harness.TEST_TOOL_RUNNING, "keyboard"),
            "interrupt-running-signal": ("stalled", self.harness.TEST_TOOL_RUNNING, "signal"),
            "interrupt-inspection-keyboard": ("default", self.harness.TEST_TOOL_FAILURES, "keyboard"),
            "interrupt-inspection-signal": ("default", self.harness.TEST_TOOL_FAILURES, "signal"),
        }
        for name, (group, witness, route) in expected.items():
            with self.subTest(name=name):
                entry = scenarios[name]
                self.assertEqual(group, entry[0])
                self.assertEqual(self.harness.TEST_TOOL_INTERRUPTED_EXIT, entry[2])
                # A fresh witness of the running Case or failure view, then the interruption.
                self.assertEqual((("wait", witness), ("interrupt", route)), entry[3])
                if group == "stalled":
                    self.assertEqual(("--allow-timing",), entry[1])
        # A running Case is witnessed by name, never by the initial empty frame.
        self.assertNotIn(self.harness.TEST_TOOL_RUNNING, self.harness.TEST_TOOL_LIVE)
        # Hangup stays a separate scenario: a lost terminal proves no restoration.
        for name in expected:
            self.assertNotIn(("hangup",), scenarios[name][3])
        self.assertNotIn("interrupt", {step[0] for step in scenarios["presentation-failure"][3]})

    def interrupt_session(self):
        result = self.harness.Result()
        session = self.harness._TestToolSession(result, 5, ())
        session.slave = 7
        session.master = 9
        session.process = mock.Mock(pid=4242)
        result.screen = b"\x1b[?1049hProtos Test Tool running:"
        return result, session

    def test_keyboard_interruption_requires_signal_generating_ctrl_c(self) -> None:
        termios = self.harness.termios
        for lflag, intr, delivered in ((termios.ISIG, b"\x03", True),
                                       (0, b"\x03", False),
                                       (termios.ISIG, b"\x04", False)):
            with self.subTest(lflag=lflag, intr=intr):
                result, session = self.interrupt_session()
                cc = [b"\x00"] * 32
                cc[termios.VINTR] = intr
                with mock.patch.object(self.harness.termios, "tcgetattr",
                                       return_value=[0, 0, 0, lflag, 0, 0, cc]), \
                        mock.patch.object(session, "pump"), \
                        mock.patch.object(session, "send") as send:
                    self.assertEqual(delivered, session.interrupt("keyboard"))
                if delivered:
                    send.assert_called_once_with(b"\x03")
                    self.assertEqual(len(result.screen), session.interrupt_offset)
                    self.assertEqual(session.offset, session.interrupt_offset)
                    self.assertEqual([], result.problems)
                else:
                    send.assert_not_called()
                    self.assertIsNone(session.interrupted_at)
                    self.assertTrue(result.problems)

    def test_signal_interruption_targets_only_the_isolated_child_group(self) -> None:
        sigint, sigterm = self.harness.signal.SIGINT, self.harness.signal.SIGTERM
        for route, sent, group, own, delivered in (
                ("signal", sigint, 4242, 1, True), ("terminate", sigterm, 4242, 1, True),
                ("signal", sigint, 4242, 4242, False), ("signal", sigint, 17, 1, False)):
            with self.subTest(route=route, group=group, own=own):
                result, session = self.interrupt_session()
                with mock.patch.object(self.harness.os, "getpgid", return_value=group), \
                        mock.patch.object(self.harness.os, "getpgrp", return_value=own), \
                        mock.patch.object(self.harness.os, "killpg") as killpg, \
                        mock.patch.object(session, "pump"):
                    self.assertEqual(delivered, session.interrupt(route))
                if delivered:
                    killpg.assert_called_once_with(4242, sent)
                    self.assertEqual([], result.problems)
                else:
                    killpg.assert_not_called()
                    self.assertTrue(result.problems)

    def test_restoration_is_noted_only_after_the_interruption(self) -> None:
        result, session = self.interrupt_session()
        result.screen += self.harness.ALTERNATE_SCREEN_EXIT
        session.note_restoration()
        self.assertIsNone(session.restored_at)
        result.screen += b"\x1b[?1049h more"
        session.interrupt_offset = len(result.screen)
        session.interrupted_at = 1.0
        session.note_restoration()
        self.assertIsNone(session.restored_at)
        result.screen += self.harness.ALTERNATE_SCREEN_EXIT
        session.note_restoration()
        self.assertIsNotNone(session.restored_at)

    def test_interruption_requires_prompt_unforced_restoration_without_manufactured_failure(
            self) -> None:
        harness = self.harness

        def evidence(**changes):
            result, session = self.interrupt_session()
            session.interrupt_offset = len(result.screen)
            session.interrupted_at = 10.0
            session.restored_at = 11.0
            result.screen += b"\x1b[?1049l\x1b[23;0;0t"
            result.stderr = b"1 passed, 0 failed\n"
            for name, value in changes.items():
                if name in ("screen", "stderr"):
                    setattr(result, name, value)
                else:
                    setattr(session, name, value)
            return harness.interruption_problems(session, result, "stalled")

        self.assertEqual([], evidence())
        self.assertIn("the interruption was never delivered", evidence(interrupted_at=None))
        self.assertIn("the interrupted child had to be killed", evidence(forced_kill=True))
        self.assertIn("no alternate-screen exit after the alternate-screen entry",
                      evidence(screen=b"\x1b[?1049hProtos Test Tool"))
        self.assertIn("no alternate-screen exit after the interruption",
                      evidence(screen=b"\x1b[?1049h\x1b[?1049l" + b"x" * 64))
        self.assertIn("the alternate screen was never entered", evidence(screen=b"plain"))
        self.assertIn("a presentation frame was published after restoration",
                      evidence(screen=b"\x1b[?1049h" + b"x" * 40
                               + b"\x1b[?1049l\x1b[HProtos \x1b[1mTest Tool"))
        self.assertIn("terminal restoration was not observed after the interruption",
                      evidence(restored_at=None))
        self.assertTrue(any("restoration took" in problem
                            for problem in evidence(restored_at=10.0 + 60)))
        self.assertTrue(any("manufactured a Case failure" in problem
                            for problem in evidence(stderr=b"FAIL tests/StalledTest.protos\n")))
        self.assertTrue(any("unexpected Tool diagnostic" in problem
                            for problem in evidence(stderr=b"Test tool runtime error: x\n")))

    def test_interrupted_runs_owe_no_completion_output_but_need_exit_130(self) -> None:
        def run(session):
            session.result.screen = b"\x1b[?1049hProtos Test Tool"
            session.interrupt_offset = len(session.result.screen)
            session.interrupted_at = 1.0
            session.result.screen += b"\x1b[?1049l"
            session.restored_at = 1.5
            session.result.returncode = 130

        with mock.patch.object(self.harness._TestToolSession, "start"), \
                mock.patch.object(self.harness._TestToolSession, "run", run), \
                mock.patch.object(self.harness._TestToolSession, "close"), \
                mock.patch.object(self.harness, "_private_project", return_value=Path("/project")):
            result = self.harness.run_test_tool_tui(
                ["protos"], "interrupt-running-signal", Path("/"), {})
        self.assertEqual([], result.problems)

    def test_command_selects_tui_first_after_test_and_never_grants_libraries(self) -> None:
        captured = {}

        def start(session, command, cwd, env, term="xterm-256color"):
            captured["command"] = command
            raise OSError("no terminal in this unit test")

        with mock.patch.object(self.harness._Session, "start", start), \
                mock.patch.object(self.harness._Session, "close"):
            result = self.harness.run_test_tool_tui(["protos"], "granted", Path("/"), {})
        command = captured["command"]
        self.assertEqual(["protos", "test", "--tui", "--project"], command[:4])
        self.assertTrue(command[4].endswith("/project"))
        self.assertEqual(["--group", "granted", "--allow-timing", "--allow-network",
                          "--allow-resolver", "--fixtures", "tests/fixtures"], command[5:])
        self.assertNotIn("--allow-library", command)
        self.assertFalse(result.ok)

    def test_an_action_needs_a_frame_published_after_it(self) -> None:
        result = self.harness.Result()
        session = self.harness._TestToolSession(result, 5, ())
        session.master = 9
        result.screen = b"Protos Test Tool ... 2 unsuccessful Cases"
        with mock.patch.object(session, "pump"), mock.patch.object(session, "send"):
            session.fresh()
            # The earlier failure view is stale once the key was sent.
            with mock.patch.object(session, "exited", return_value=True):
                self.assertFalse(session.wait_for(self.harness.TEST_TOOL_FAILURES))
            result.screen += b"\x1b[H 2 unsuccessful Cases"
            self.assertTrue(session.wait_for(self.harness.TEST_TOOL_FAILURES))

    def test_hangup_disables_only_the_unrestorable_attribute_comparison(self) -> None:
        result = self.harness.Result()
        session = self.harness._TestToolSession(result, 5, (), ignore_hup=True)
        session.selector = mock.Mock()
        session.before = ["modes"]
        read, write = os.pipe()
        os.close(write)
        session.master = read
        session.hangup()
        self.assertIsNone(session.master)
        self.assertIsNone(session.before)
        self.assertTrue(session.hung_up)

    def test_probe_listener_drains_a_report_queued_before_shutdown(self) -> None:
        listener = self.harness._ProbeListener()
        import socket
        # Connected and closed while the listener stops: draining on close
        # must still record it, with no fixed delay as evidence.
        client = socket.create_connection(("127.0.0.1", listener.port), timeout=5)
        client.sendall(self.harness.TEST_TOOL_PROBE)
        client.close()
        listener.close()
        self.assertIn(self.harness.TEST_TOOL_PROBE, listener.received)

    def test_no_terminal_case_execution_is_detected_by_the_probe(self) -> None:
        def fake_run(command, **kwargs):
            project = Path(command[command.index("--project") + 1])
            port = int((project / "tests/fixtures/port.txt").read_text(encoding="utf-8"))
            import socket
            with socket.create_connection(("127.0.0.1", port), timeout=5) as client:
                client.sendall(self.harness.TEST_TOOL_PROBE)
            return mock.Mock(returncode=1, stdout=b"", stderr=b"")

        with mock.patch.object(self.harness.subprocess, "run", side_effect=fake_run):
            result = self.harness.run_test_tool_without_terminal(["protos"], Path("/"), {})
        self.assertIn("a Case executed without a Screen", result.problems)

    def test_no_terminal_without_case_execution_passes(self) -> None:
        completed = mock.Mock(returncode=1, stdout=b"", stderr=b"Test tool error: ...\n")
        with mock.patch.object(self.harness.subprocess, "run", return_value=completed):
            result = self.harness.run_test_tool_without_terminal(["protos"], Path("/"), {})
        self.assertEqual([], result.problems)

    def test_private_project_copy_never_touches_the_checkout(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            listener = self.harness._ProbeListener()
            try:
                project = self.harness._private_project(Path(raw), listener)
            finally:
                listener.close()
            self.assertTrue((project / "tests.toml").is_file())
            self.assertTrue((project / "tests/fixtures/port.txt").is_file())
        self.assertFalse((self.harness.TEST_TOOL_PROJECT / "tests/fixtures/port.txt").exists())


class TestToolRepositoryRouteTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def installation(self, root: Path) -> Path:
        """A minimal installed layout holding the real corpus manifests."""
        install = root / "install"
        checkout = Path(__file__).resolve().parents[3] / "protos"
        (install / "protos" / "lib" / "core").mkdir(parents=True)
        (install / "protos" / "tools" / "test").mkdir(parents=True)
        for manifest in set(self.harness.REPOSITORY_MANIFESTS.values()):
            target = install / "protos" / "tests" / manifest
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes((checkout / "tests" / manifest).read_bytes())
        for modules in ("conformance/actor/modules", "conformance/group/modules"):
            target = install / "protos" / "tests" / modules
            target.mkdir(parents=True, exist_ok=True)
            (target / "workers.protos").write_bytes(
                (checkout / "tests" / modules / "workers.protos").read_bytes())
        return install

    def test_private_toolchain_registers_every_route_without_touching_the_install(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            install = self.installation(root)
            before = {path: path.read_bytes() for path in install.rglob("*") if path.is_file()}
            home, files = self.harness.prepare_private_toolchain(install, root / "private")
            after = {path: path.read_bytes() for path in install.rglob("*") if path.is_file()}
            self.assertEqual(before, after)
            self.assertEqual(len(self.harness.REPOSITORY_ROUTES), len(files))
            tests = home / "protos" / "tests"
            for (fixture, directory, line, modules), path in zip(self.harness.REPOSITORY_ROUTES, files):
                self.assertEqual(tests / directory / fixture, path)
                self.assertTrue(path.is_file())
                manifest = tests / self.harness.REPOSITORY_MANIFESTS[directory]
                self.assertEqual(1, manifest.read_text(encoding="utf-8").splitlines().count(line))
                if modules is not None:
                    worker = tests / modules / "workers.protos"
                    self.assertIn("probe: () =>", worker.read_text(encoding="utf-8"))
            self.assertFalse(list(home.rglob("protos-native")))
            self.assertFalse(list(home.rglob("*.jar")))

    def test_a_missing_installed_tree_fails_preparation(self) -> None:
        with tempfile.TemporaryDirectory() as raw:
            with self.assertRaises(FileNotFoundError):
                self.harness.prepare_private_toolchain(Path(raw) / "missing", Path(raw) / "p")

    def test_selection_is_tui_first_and_one_file_per_route_without_project(self) -> None:
        files = [Path("/h/a.protos"), Path("/h/b.protos")]
        command = self.harness.repository_command(["payload"], files)
        self.assertEqual(["payload", "test", "--tui", "--file", "/h/a.protos",
                          "--file", "/h/b.protos"], command)
        self.assertNotIn("--project", command)

    def test_private_home_is_exported_and_the_tree_is_removed(self) -> None:
        captured = {}

        def start(session, command, cwd, env, term="xterm-256color"):
            captured.update(command=command, cwd=cwd, env=env)
            raise OSError("no terminal in this unit test")

        with tempfile.TemporaryDirectory() as raw:
            install = self.installation(Path(raw))
            with mock.patch.object(self.harness._Session, "start", start), \
                    mock.patch.object(self.harness._Session, "close"):
                result = self.harness.run_test_tool_repository(
                    ["payload"], install, Path("/"), {"PROTOS_REPOSITORY_TEST_SCOPE": "x"})
        home = Path(captured["env"]["PROTOS_HOME"])
        self.assertEqual(home, captured["cwd"])
        self.assertNotIn("PROTOS_REPOSITORY_TEST_SCOPE", captured["env"])
        self.assertFalse(home.exists())
        self.assertFalse(result.ok)

    def test_only_the_exact_complete_route_summary_counts(self) -> None:
        for stderr, ok in ((self.harness.REPOSITORY_SUMMARY, True),
                           (b"0 passed, 0 failed", False),
                           (b"4 passed, 0 failed", False),
                           (b"4 passed, 1 failed", False)):
            result = self.harness.Result()
            result.returncode = 0 if ok else 1
            result.stdout = self.harness.TEST_TOOL_BOOTSTRAP
            result.stderr = stderr + b"\n"
            self.harness.verify_repository_result(result)
            self.assertEqual(ok, result.ok, stderr)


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

    def test_finite_regional_frames_have_fresh_physical_gates(self) -> None:
        stages = self.harness.UI_STAGES
        names = [name for name in stages
                 if name.startswith("finite-region-")
                 and not name.endswith(("-closed", "-drawn"))]
        self.assertEqual(11, len(names))
        markers = []
        for name in names:
            self.assertEqual((("begin-frame",), ("send", b"g")),
                             self.harness.UI_SCRIPT[name])
            drawn = name + "-drawn"
            self.assertEqual(drawn, stages[stages.index(name) + 1])
            steps = self.harness.UI_SCRIPT[drawn]
            self.assertEqual("wait-printable", steps[0][0])
            markers.append(steps[0][1])
            self.assertIn(steps[-1][0], ("send", "size"))
        self.assertEqual(len(markers), len(set(markers)))

    def test_completed_frame_drains_before_checking_absence(self) -> None:
        session = self.session()
        name = "finite-region-regression-drawn"
        session.script = {
            name: (
                ("wait-printable", b"ready"),
                ("absent", b"forbidden"),
            ),
        }
        session.result.screen = b"previous forbidden"
        session.offset = len(session.result.screen)
        chunks = iter((b"", b"ready", b" forbidden", b""))

        def pump(wait):
            session.result.screen += next(chunks, b"")

        with mock.patch.object(session, "pump", side_effect=pump) as drain, \
                mock.patch.object(session, "exited", return_value=False):
            session.stage(name)

        self.assertTrue(session.frame_complete)
        self.assertEqual(
            [mock.call(0.1), mock.call(0.1),
             mock.call(0), mock.call(0)],
            drain.call_args_list,
        )
        self.assertEqual(
            [f"b'forbidden' was published by {name}"],
            session.result.problems,
        )

    def test_completed_frame_fails_missing_witness_without_waiting(self) -> None:
        session = self.session()
        name = "desktop-choice-after-regression"
        session.script = {name: (("visible", b"missing"),)}
        session.result.screen = (
            b"\x1b[2J"
            b"other content"
            b"\x1b[?1002h"
        )

        with mock.patch.object(session, "pump") as drain:
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage(name)

        drain.assert_not_called()
        self.assertTrue(session.frame_complete)
        self.assertEqual(
            ["marker b'missing' never appeared with rendition None"],
            session.result.problems,
        )

    def test_color_frame_waits_for_delayed_physical_marker(self) -> None:
        session = self.session()
        name = "desktop-colors-after-regression"
        session.script = {
            name: (
                ("wait-printable", b"DCLR-L2"),
                ("visible", b"fresh"),
                ("absent", b"forbidden"),
            ),
        }
        session.result.screen = (
            b"\x1b[2Jprevious DCLR-L2"
            b"\x1b[?1002h"
        )
        session.offset = len(session.result.screen)

        # An acquisition trailer is not the end of the next
        # presentation. Neither is the first printable witness.
        chunks = iter((
            b"\x1b[?1002h",
            b"\x1b[2Jfresh DCLR-L2",
            b" forbidden",
            b"\x1b[?1002h",
        ))

        def pump(wait):
            session.result.screen += next(chunks, b"")

        with mock.patch.object(session, "pump", side_effect=pump) as drain, \
                mock.patch.object(session, "exited", return_value=False):
            session.stage(name)

        self.assertTrue(session.frame_complete)
        self.assertEqual([mock.call(0.1)] * 4, drain.call_args_list)
        self.assertEqual(
            [f"b'forbidden' was published by {name}"],
            session.result.problems,
        )

    def test_color_frame_rejects_stale_marker_at_deadline(self) -> None:
        session = self.session()
        name = "desktop-colors-after-regression"
        session.script = {
            name: (
                ("wait-printable", b"DCLR-L2"),
                ("send", b"r"),
            ),
        }
        session.result.screen = b"previous DCLR-L2"
        session.offset = len(session.result.screen)
        session.result.screen += (
            b"\x1b[2Jnew unrelated frame"
            b"\x1b[?1002h"
        )
        session.deadline = 0

        with mock.patch.object(session, "pump") as pump, \
                mock.patch.object(session, "send") as send:
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage(name)

        pump.assert_not_called()
        send.assert_not_called()
        self.assertTrue(session.frame_complete)
        self.assertEqual(
            ["marker b'DCLR-L2' never appeared"],
            session.result.problems,
        )

    def test_widget_frame_waits_for_fragmented_physical_completion(self) -> None:
        session = self.session()
        name = "desktop-choice-after-list-thumb-drag"
        session.script = {
            name: (
                ("visible", b"RowA"),
                ("visible", b"RowE"),
                ("send", b"g"),
            ),
        }
        session.result.screen = (
            b"\x1b[2Jprevious RowA RowE"
            b"\x1b[?1002h"
        )
        session.offset = len(session.result.screen)

        chunks = iter((
            b"",
            b"\x1b[",
            b"2J>RowA",
            b" RowE",
            b"\x1b[?10",
            b"02h",
        ))

        def pump(wait):
            session.result.screen += next(chunks, b"")

        def send(data):
            self.assertTrue(session.frame_complete)
            self.assertTrue(session.result.screen.endswith(
                b"\x1b[?1002h"))
            self.assertEqual(b"g", data)

        with mock.patch.object(session, "pump", side_effect=pump) as drain, \
                mock.patch.object(session, "exited", return_value=False), \
                mock.patch.object(session, "settle"), \
                mock.patch.object(session, "send", side_effect=send) as delivery:
            session.stage(name)

        self.assertTrue(session.frame_complete)
        self.assertEqual([mock.call(0.1)] * 6, drain.call_args_list)
        delivery.assert_called_once_with(b"g")
        self.assertEqual([], session.result.problems)

    def test_widget_frame_rejects_acquisition_trailer_before_clear(self) -> None:
        session = self.session()
        name = "desktop-choice-after-regression"
        session.script = {
            name: (
                ("visible", b"RowA"),
                ("send", b"g"),
            ),
        }
        session.result.screen = (
            b"\x1b[?1002h"
            b"\x1b[2J>RowA"
        )
        session.deadline = 0

        with mock.patch.object(session, "pump") as pump, \
                mock.patch.object(session, "send") as send:
            with self.assertRaises(self.harness.UiStepFailure):
                session.stage(name)

        pump.assert_not_called()
        send.assert_not_called()
        self.assertFalse(session.frame_complete)
        self.assertEqual(1, len(session.result.problems))

    def test_decoding_reuses_unchanged_physical_snapshot_and_retains_sgr(self) -> None:
        session = self.session()
        session.result.screen = b"\x1b[31mfirst"
        with mock.patch.object(self.harness, "rendition_bytes",
                               wraps=self.harness.rendition_bytes) as decode:
            self.assertEqual(b"first", session.decoded_since()[0])
            self.assertEqual(b"first", session.decoded_since()[0])
            session.mark = len(session.result.screen)
            session.result.screen += b"second"
            text, styles = session.decoded_since()
            self.assertEqual(b"second", text)
            self.assertEqual([(1, -1, False)] * 6, styles)
            self.assertEqual(2, decode.call_count)

    def test_editor_keys_and_borrowed_redraw_are_in_both_real_plans(self) -> None:
        self.assertEqual(5, len(self.harness.EDITING_KEYS))
        self.assertEqual(self.harness.EDITING_KEYS, self.harness.KEYS[:5])
        self.assertIn("editing-keys", self.harness.EXPECTED_STAGES)
        self.assertIn("editing-closed", self.harness.EXPECTED_STAGES)
        self.assertIn("editor-draw", self.harness.UI_STAGES)
        self.assertIn("editor-redrawn", self.harness.UI_STAGES)
        self.assertEqual((("restored",),), self.harness.UI_SCRIPT["editor-closed"])

    def test_editor_projection_requires_real_reverse_glyphs(self) -> None:
        session = self.session()
        session.editor_start = 0
        session.result.screen = b"\x1b[7mA" + "界".encode("utf-8") + b"?\x1b[0m"
        session.editor_projection()
        self.assertEqual([], session.result.problems)
        session.result.screen = b"A" + "界".encode("utf-8") + b"?"
        session.deadline = 0
        session.editor_projection()
        self.assertEqual(3, len(session.result.problems))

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

    def test_appearance_stages_follow_measure_draw_resize_and_restoration(self) -> None:
        stages = self.harness.UI_STAGES
        expected = ["modal-plain", "modal-plain-closed", "modal-modern", "modal-modern-closed",
                    "appearance-measure", "appearance", "appearance-resize",
                    "appearance-redrawn", "appearance-closed"]
        start = stages.index(expected[0])
        self.assertEqual(expected, list(stages[start:start + len(expected)]))
        self.assertEqual("finite-modal-plain", stages[start + len(expected)])
        self.assertIn(("wait", b">[ OK ]<"), self.harness.UI_SCRIPT["modal-plain"])
        self.assertIn(("absent", b"UI-MODERN-PANEL-2K"), self.harness.UI_SCRIPT["appearance-measure"])
        self.assertIn(("family",), self.harness.UI_SCRIPT["appearance"])

    PLAIN_EVIDENCE = b"+ UI-PLAIN-PANEL-5W -+ | [==========-----------]  50%"

    def test_decoration_requires_exactly_the_announced_family(self) -> None:
        unicode = ("UI-BOX-UNICODE-4H UI-BAR-UNICODE-6P \u250c\u2510\u2514\u2518\u2500\u2502"
                   " \u2588\u2591 ").encode("utf-8") + self.PLAIN_EVIDENCE
        self.assertEqual([], self.harness.decoration_problems(unicode))
        ascii_only = b"UI-BOX-PLAIN-9N UI-BAR-PLAIN-1L " + self.PLAIN_EVIDENCE
        self.assertEqual([], self.harness.decoration_problems(ascii_only))

    def test_decoration_families_are_checked_independently(self) -> None:
        box_only = ("UI-BOX-UNICODE-4H UI-BAR-PLAIN-1L \u250c\u2510\u2514\u2518\u2500\u2502 "
                    ).encode("utf-8") + self.PLAIN_EVIDENCE
        self.assertEqual([], self.harness.decoration_problems(box_only))
        bar_only = ("UI-BOX-PLAIN-9N UI-BAR-UNICODE-6P \u2588\u2591 ").encode("utf-8") \
            + self.PLAIN_EVIDENCE
        self.assertEqual([], self.harness.decoration_problems(bar_only))
        # A refused family must not draw its modern glyphs.
        refused = ("UI-BOX-PLAIN-9N UI-BAR-PLAIN-1L \u2588 ").encode("utf-8") + self.PLAIN_EVIDENCE
        self.assertEqual(1, len(self.harness.decoration_problems(refused)))
        both = b"UI-BOX-PLAIN-9N UI-BOX-UNICODE-4H UI-BAR-PLAIN-1L " + self.PLAIN_EVIDENCE
        self.assertEqual(1, len(self.harness.decoration_problems(both)))

    def test_missing_decoration_evidence_is_reported(self) -> None:
        missing = b"UI-BOX-UNICODE-4H UI-BAR-PLAIN-1L " + self.PLAIN_EVIDENCE
        self.assertEqual(1, len(self.harness.decoration_problems(missing)))
        no_plain = b"UI-BOX-PLAIN-9N UI-BAR-PLAIN-1L + | UI-PLAIN-PANEL-5W 50%"
        problems = self.harness.decoration_problems(no_plain)
        self.assertEqual(3, len(problems))
        self.assertTrue(all("explicit plain decoration" in problem for problem in problems))
        self.assertEqual(2 + 7, len(self.harness.decoration_problems(b"nothing")))

    def test_styled_marker_requires_exact_foreground_background_and_reverse(self) -> None:
        harness = self.harness
        session = self.session()
        session.result.screen = b"\x1b[36mUI-MODERN-MODAL-3J\x1b[0m \x1b[7mUI-CHECK-7A\x1b[0m"
        session.styled(b"UI-MODERN-MODAL-3J", (harness.CYAN, harness.DEFAULT_COLOR, False))
        session.styled(b"UI-CHECK-7A", (harness.DEFAULT_COLOR, harness.DEFAULT_COLOR, True))
        self.assertEqual([], session.result.problems)
        session.deadline = 0
        for rendition in ((harness.GREEN, harness.DEFAULT_COLOR, True),
                          (harness.DEFAULT_COLOR, harness.CYAN, True),
                          (harness.DEFAULT_COLOR, harness.DEFAULT_COLOR, False)):
            with mock.patch.object(session, "exited", return_value=False):
                with self.assertRaises(harness.UiStepFailure):
                    session.styled(b"UI-CHECK-7A", rendition)
        self.assertEqual(3, len(session.result.problems))

    def test_styled_marker_may_be_split_but_history_never_counts(self) -> None:
        harness = self.harness
        session = self.session()
        reversed_check = (harness.DEFAULT_COLOR, harness.DEFAULT_COLOR, True)
        # Split by cursor motion inside one emission.
        session.result.screen = b"\x1b[7mUI-CHE\x1b[5;9HCK-7A\x1b[0m"
        session.styled(b"UI-CHECK-7A", reversed_check)
        self.assertEqual([], session.result.problems)
        # A frame before the mark cannot satisfy a later assertion.
        session.mark = len(session.result.screen)
        session.result.screen += b"\x1b[32mUI-CHECK-7A\x1b[0m"
        session.deadline = 0
        with mock.patch.object(session, "exited", return_value=False):
            with self.assertRaises(harness.UiStepFailure):
                session.styled(b"UI-CHECK-7A", reversed_check)
        session.styled(b"UI-CHECK-7A", (harness.GREEN, harness.DEFAULT_COLOR, False))

    def test_historical_family_markers_are_rejected(self) -> None:
        session = self.session()
        unicode = ("UI-BOX-UNICODE-4H UI-BAR-UNICODE-6P \u250c\u2510\u2514\u2518\u2500\u2502"
                   " \u2588\u2591 ").encode("utf-8") + self.PLAIN_EVIDENCE
        session.result.screen = unicode
        session.mark = len(session.result.screen)
        session.result.screen += b"UI-STYLE-DRAWN-5S"
        text, _ = session.decoded_since()
        self.assertEqual(9, len(self.harness.decoration_problems(text)))

    def test_measure_stage_rejects_published_widget_cells(self) -> None:
        session = self.session()
        session.result.screen = b"UI-MEASURE-ONLY-2T UI-MODERN-PANEL-2K"
        with mock.patch.object(session, "pump"), \
                mock.patch.object(session, "settle"), \
                mock.patch.object(session, "exited", return_value=False), \
                mock.patch.object(session, "send") as send:
            session.stage("appearance-measure")
        send.assert_called_once_with(b"g")
        self.assertIn("b'UI-MODERN-PANEL-2K' was published by appearance-measure",
                      session.result.problems)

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



class StandaloneInterruptionHarnessTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def test_jvm_registers_each_case_with_its_actual_dependencies(self) -> None:
        provider = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.environment.return_value = {}
        runner.tool.return_value = "java"
        plan = []
        with mock.patch.object(provider.platform, "system", return_value="Linux"), \
                mock.patch.object(provider.platform, "machine", return_value="x86_64"), \
                mock.patch.object(self.harness, "system_ncursesw", return_value="libncursesw.so.6"), \
                mock.patch.object(self.harness, "run_standalone", return_value=self.harness.Result()) as run, \
                mock.patch.object(provider, "report"):
            provider.plan_standalone_nonterminal(runner, Path("/installed"), plan)
            provider.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
            operations = dict(plan)
            for name in self.harness.STANDALONE_SCENARIOS:
                key = "I211_STANDALONE_" + name.upper().replace("-", "_")
                self.assertIn(key, provider.RESULT_KEYS)
                operations[key]()
                self.assertEqual(name, run.call_args.args[1])
                if name in self.harness.STANDALONE_NONTERMINAL:
                    self.assertNotIn(key, provider.native_keys())
                    self.assertNotIn("--foreign-provider-path", run.call_args.args[0])
                    self.assertIn(key, provider.FOREIGN_PARTITIONS["providers-cli"])
                else:
                    self.assertIn(key, provider.native_keys())
                    self.assertIn("--foreign-provider-path", run.call_args.args[0])
                    self.assertIn(key, provider.FOREIGN_PARTITIONS["screen"])

    def test_ncurses_absence_does_not_remove_nonterminal_acceptance(self) -> None:
        provider = test_external_foreign_providers
        runner = mock.MagicMock()
        plan = []
        with mock.patch.object(provider.platform, "system", return_value="Linux"), \
                mock.patch.object(provider.platform, "machine", return_value="x86_64"), \
                mock.patch.object(self.harness, "system_ncursesw", return_value=None):
            provider.plan_standalone_nonterminal(runner, Path("/installed"), plan)
            provider.plan_lib032(runner, Path("/installed"), Path("/provider.jar"), plan)
        self.assertTrue(set(provider.I211_NONTERMINAL_KEYS).issubset(dict(plan)))
        for key in provider.I211_NONTERMINAL_KEYS:
            self.assertFalse(any(call.args[0] == key for call in runner.record.call_args_list))
        for key in provider.I211_TERMINAL_KEYS:
            self.assertTrue(any(call.args[:2] == (key, provider.UNSUPPORTED)
                                for call in runner.record.call_args_list))

    def test_native_registers_the_same_split_standalone_matrix(self) -> None:
        class EndOfStandalone(Exception):
            pass
        result = self.harness.Result()
        with mock.patch.object(validate_native, "bundled_shared_objects", return_value=[]), \
                mock.patch.object(validate_native, "run_ffm_case"), \
                mock.patch.object(self.harness, "system_ncursesw", return_value="libncursesw.so.6"), \
                mock.patch.object(self.harness, "run_without_terminal", return_value=result), \
                mock.patch.object(self.harness, "run_screen", return_value=result), \
                mock.patch.object(self.harness, "run_screen_colors", return_value=result), \
                mock.patch.object(self.harness, "run_desktop", return_value=result), \
                mock.patch.object(self.harness, "run_desktop_colors", return_value=result), \
                mock.patch.object(self.harness, "run_managed_cursor", return_value=result) as managed, \
                mock.patch.object(self.harness, "run_unsupported", return_value=result), \
                mock.patch.object(self.harness, "run_ui", return_value=result), \
                mock.patch.object(self.harness, "run_standalone", return_value=result) as run, \
                mock.patch.object(self.harness, "run_test_tool_tui", side_effect=EndOfStandalone), \
                mock.patch("builtins.print"):
            validate_native.validate_native_standalone_nonterminal(
                Path("/installed/bin/protos"), Path("/installed"), Path("/work"), {})
            with self.assertRaises(EndOfStandalone):
                validate_native.validate_native_terminal(
                    Path("/installed/bin/protos"), Path("/installed"), "", Path("/work"), {})
            self.assertEqual([*self.harness.STANDALONE_NONTERMINAL, *self.harness.STANDALONE_TERMINAL],
                             [call.args[1] for call in run.call_args_list])
            for call in run.call_args_list:
                self.assertEqual(["/installed/libexec/protos-native"], call.args[6])
            self.assertEqual(
                [*self.harness.CURSOR_PROFILES, *self.harness.CURSOR_SPECIAL],
                [call.args[4] for call in managed.call_args_list],
            )


    def evidence(self, mode="poll", selected=True):
        result = self.harness.Result()
        result.returncode = 130
        result.stages = list(self.harness.standalone_stages(mode, selected))
        result.screen = b"\x1b[?1049hframe\x1b[?1049l"
        session = self.harness._StandaloneSession(result, 10, mode, "signal", selected)
        session.slave = 9 if mode not in ("cpu", "no-tty", "unrelated") else None
        session.interrupted_at, session.interrupt_offset = 1.0, 8
        first = ("cpu",) if mode == "cpu" else ("body-entry", "body-waiting")
        session.deliveries = [("signal", first, 1.0, 8)]
        if mode == "repeat":
            session.deliveries.append(("signal", tuple(result.stages[:-1]), 2.0, 10))
        return session, result

    def test_workspace_materializes_application_entry_before_launch(self) -> None:
        program = DIST.parent / "protos/tests/foreign-provider/terminal/cooperative-interruption.protos"
        for scenario in ("workspace-signal", "workspace-before-signal"):
            with self.subTest(scenario=scenario), tempfile.TemporaryDirectory() as raw:
                root = Path(raw)

                def verify(command, cwd, env):
                    self.assertTrue((cwd / "package.toml").is_file())
                    self.assertEqual(program.read_text(encoding="utf-8"),
                                     (cwd / "Main/module.protos").read_text(encoding="utf-8"))

                with (
                    mock.patch.object(self.harness._StandaloneSession, "start", side_effect=verify) as start,
                    mock.patch.object(self.harness._StandaloneSession, "run"),
                    mock.patch.object(self.harness._StandaloneSession, "close"),
                ):
                    result = self.harness.run_standalone(
                        ["protos"], scenario, program, root, {}, root, ["protos"])
                start.assert_called_once()
                self.assertFalse(any("harness failure" in item for item in result.problems),
                                 result.problems)

    def test_exact_stages_reject_missing_duplicate_reordered_and_unexpected_evidence(self) -> None:
        session, result = self.evidence()
        check = lambda: self.harness.standalone_problems(session, result, 130, "poll", True)
        self.assertEqual([], check())
        expected = list(result.stages)
        for altered in (expected[:-1], [*expected, "closed"], list(reversed(expected)),
                        [*expected[:-1], "unexpected", "closed"]):
            result.stages = altered
            self.assertTrue(any("standalone stages" in item for item in check()))
        result.stages = expected
        session.forced_kill = True
        self.assertIn("standalone application required forced kill", check())
        session.forced_kill = False
        session.interrupted_at = None
        self.assertIn("standalone interruption was never delivered", check())
        result.screen = b"frame"
        self.assertIn("alternate screen was never acquired", check())
        self.assertIn("no alternate-screen exit after interruption/completion", check())

    def test_keyboard_and_repeated_delivery_wait_for_actual_consumer_suspension(self) -> None:
        result = self.harness.Result()
        session = self.harness._StandaloneSession(result, 10, "repeat", "keyboard")
        with mock.patch.object(session, "interrupt", return_value=True) as interrupt, \
                mock.patch.object(session, "send") as send:
            for name in ("body-entry", "body-waiting", "cleanup-entry"):
                result.stages.append(name)
                session.stage(name)
            interrupt.assert_called_once_with("keyboard")
            send.assert_not_called()
            result.stages.append("cleanup-waiting")
            session.stage("cleanup-waiting")
            self.assertEqual([mock.call("keyboard"), mock.call("signal")], interrupt.call_args_list)
            send.assert_called_once_with(b"g")

    def test_first_delivery_is_not_overwritten_by_the_repeated_signal(self) -> None:
        session, result = self.evidence("repeat")
        session.deliveries = []
        session.interrupted_at = session.interrupt_offset = None
        def deliver(owner, route):
            owner.interrupted_at = float(len(owner.deliveries) + 1)
            owner.interrupt_offset = len(owner.deliveries) + 8
            return True
        with mock.patch.object(session, "fresh"), \
                mock.patch.object(self.harness._TestToolSession, "interrupt", new=deliver):
            session.interrupt("signal")
            session.interrupt("signal")
        self.assertEqual((1.0, 8), (session.interrupted_at, session.interrupt_offset))
        self.assertEqual(2, len(session.deliveries))
        self.assertEqual(2.0, session.deliveries[1][2])

    def test_repeated_delivery_outside_cleanup_cannot_pass(self) -> None:
        session, result = self.evidence("repeat")
        self.assertEqual([], self.harness.standalone_problems(session, result, 130, "repeat", True))
        session.deliveries[1] = ("signal", ("closed",), 2.0, 10)
        self.assertTrue(any("second SIGINT" in item for item in
                            self.harness.standalone_problems(session, result, 130, "repeat", True)))

    def test_cpu_requires_readiness_then_delivery_then_finite_completion(self) -> None:
        session, result = self.evidence("cpu")
        self.assertEqual([], self.harness.standalone_problems(session, result, 130, "cpu", True))
        result.stdout = b"STAGE cpu\nSTAGE cpu-done\n"
        with mock.patch.object(session, "pump"):
            with self.assertRaisesRegex(RuntimeError, "already observed"):
                session.interrupt("signal")
        result.stages = ["cpu"]
        self.assertIn("finite CPU workload did not complete after the request",
                      self.harness.standalone_problems(session, result, 130, "cpu", True))

    def test_unrelated_failure_and_default_host_signal_need_distinct_evidence(self) -> None:
        session, result = self.evidence("unrelated")
        session.deliveries = []
        result.returncode = 1
        self.assertIn("unrelated cancellation diagnostic was lost",
                      self.harness.standalone_problems(session, result, 1, "unrelated", False))
        for diagnostic in (
                b"Error: Object {}\n",
                b"Internal error: unexpected failure\n  at fixture:1:1\n"):
            result.stderr = diagnostic
            self.assertIn("unrelated cancellation diagnostic was lost",
                          self.harness.standalone_problems(
                              session, result, 1, "unrelated", False))
        result.stderr = b"Error: Object {}\n  at fixture:1:1\n"
        self.assertEqual([], self.harness.standalone_problems(
            session, result, 1, "unrelated", False))
        session, result = self.evidence("no-tty", False)
        for code in (-2, 130):
            result.returncode = code
            self.assertEqual([], self.harness.standalone_problems(session, result, None, "no-tty", True))
        for code in (None, 0, 1, 70, -9, -11, 139):
            result.returncode = code
            self.assertTrue(any("unselected SIGINT did not terminate" in item for item in
                                self.harness.standalone_problems(
                                    session, result, None, "no-tty", True)))
        session.route = "terminate"
        for code, accepted in ((-15, True), (143, True), (130, False), (0, False)):
            result.returncode = code
            self.assertEqual(accepted, not self.harness.standalone_problems(
                session, result, None, "no-tty", True))
        session.route = "signal"
        result.returncode = 130
        result.stages.append("closed")
        self.assertTrue(any("standalone stages" in item for item in
                            self.harness.standalone_problems(session, result, None, "no-tty", True)))



class DesktopExtendedColorHarnessTest(unittest.TestCase):
    harness = validate_native.terminal_screen_pty

    def test_existing_desktop_stages_are_preserved(self) -> None:
        previous = [
            name for name in self.harness.DESKTOP_SCRIPT
            if not name.startswith("desktop-choice-")
        ]

        self.assertEqual(52, len(previous))

        added = tuple(self.harness.DESKTOP_WIDGET_SCRIPT)

        self.assertEqual(
            tuple(self.harness.DESKTOP_SCRIPT)[52:],
            added,
        )
        self.assertIn(
            ("size", self.harness.INITIAL_SIZE),
            self.harness.DESKTOP_SCRIPT["desktop-modern-splitter-size"],
        )


    def test_reusable_widget_frames_preserve_physical_handshake(self) -> None:
        script = self.harness.DESKTOP_WIDGET_SCRIPT

        closed = (
            "desktop-choice-finite-closed",
            "desktop-choice-chooser-plain-closed",
            "desktop-choice-chooser-modern-closed",
            "desktop-choice-appearance-closed",
        )

        names = tuple(script)

        self.assertEqual(
            closed,
            tuple(name for name in names if name.endswith("-closed")),
        )

        for name in closed:
            self.assertEqual((("restored",),), script[name])

        before_prefix = "desktop-choice-before-"
        after_prefix = "desktop-choice-after-"

        for index, name in enumerate(names):
            if name.startswith(before_prefix):
                frame = name[len(before_prefix):]
                after = after_prefix + frame

                self.assertEqual(after, names[index + 1])

                self.assertEqual(
                    (("begin-frame",), ("send", b"g")),
                    script[name],
                )

                steps = script[after]

                self.assertEqual("visible", steps[0][0])

                self.assertIn(steps[-1][0], ("send", "size"))

        for appearance in ("plain", "modern"):
            prefix = after_prefix + "chooser-" + appearance + "-"

            self.assertEqual(
                ("size", (8, 24)),
                script[prefix + "resize"][-1],
            )

            self.assertEqual(
                ("size", self.harness.INITIAL_SIZE),
                script[prefix + "restore-size"][-1],
            )

            self.assertEqual(
                ("send", b"\x1b[<0;15;7M"),
                script[prefix + "directory-press"][-1],
            )

            self.assertEqual(
                ("send", b"\x1b[<0;15;7m"),
                script[prefix + "directory-release"][-1],
            )

            self.assertEqual(
                ("send", b"\x1b[<0;15;7m"),
                script[prefix + "resize-late-release"][-1],
            )

    def test_appearance_frames_observe_complete_gate_before_glyphs(self) -> None:
        prefix = "desktop-choice-after-appearance-"
        frames = [steps for name, steps in
                  self.harness.DESKTOP_WIDGET_SCRIPT.items()
                  if name.startswith(prefix)]
        self.assertEqual(24, len(frames))
        for steps in frames:
            self.assertEqual(("visible", b"PTY-AP-GATE-9Z"), steps[0])
            self.assertEqual(("visible", b"END-AP-9Z"), steps[1])

    def test_reusable_widget_pointer_encoding(self) -> None:
        pointer = self.harness._widget_pointer

        self.assertEqual(
            b"\x1b[<0;4;5M",
            pointer(3, 4, "press"),
        )

        self.assertEqual(
            b"\x1b[<0;4;5m",
            pointer(3, 4, "release"),
        )

        self.assertEqual(
            b"\x1b[<32;39;6M",
            pointer(38, 5, "drag"),
        )

        self.assertEqual(
            b"\x1b[<65;4;4M",
            pointer(3, 3, "wheel-down"),
        )

    def test_glyph_family_requires_physical_selected_glyphs(self) -> None:
        harness = self.harness

        unicode_glyph = "×".encode("utf-8")

        script = {
            "glyph-test": (
                (
                    "glyph-choice",
                    b"GLY-WINDOW",
                    (unicode_glyph,),
                    (b"x",),
                    None,
                ),
            ),
        }

        admitted = harness._UiSession(
            harness.Result(), 10, script=script,
        )

        admitted.result.screen = (
            unicode_glyph + b"GLY-WINDOW-U"
        )

        admitted.stage("glyph-test")

        self.assertEqual([], admitted.result.problems)

        refused = harness._UiSession(
            harness.Result(), 10, script=script,
        )

        refused.result.screen = b"xGLY-WINDOW-A"

        refused.stage("glyph-test")

        self.assertEqual([], refused.result.problems)

        contradictory = harness._UiSession(
            harness.Result(), 10, script=script,
        )

        contradictory.result.screen = (
            unicode_glyph + b"xGLY-WINDOW-A"
        )

        with self.assertRaises(harness.UiStepFailure):
            contradictory.stage("glyph-test")

        self.assertTrue(contradictory.result.problems)

        missing = harness._UiSession(
            harness.Result(), 10, script=script,
        )

        missing.result.screen = b"GLY-WINDOW-U"
        missing.deadline = 0

        with self.assertRaises(harness.UiStepFailure):
            missing.stage("glyph-test")

        self.assertTrue(missing.result.problems)

    def test_exact_profile_renditions(self) -> None:
        rendition = self.harness.desktop_color_rendition

        self.assertEqual(
            (254, 236, False),
            rendition("xterm-256color", "e2e8f0", "1e293b"),
        )
        self.assertEqual(
            (66, 234, True),
            rendition("xterm-256color", "64748b", "111827", True),
        )
        self.assertEqual(
            (111, 238, False),
            rendition("xterm-256color", "82b3ff", "334155"),
        )
        self.assertEqual(
            ((130, 179, 255), (51, 65, 85), False),
            rendition("xterm-direct", "82b3ff", "334155"),
        )
        self.assertEqual(
            (7, -1, False),
            rendition("xterm-limited", "e2e8f0", "1e293b"),
        )
        self.assertEqual(
            (6, -1, True),
            rendition("xterm-limited", "64748b", "111827", True),
        )
        self.assertEqual(
            (-1, -1, True),
            rendition("vt100", "64748b", "111827", True),
        )

        # Black/white is an admitted early basic pair.
        self.assertEqual(
            (0, 7, False),
            rendition("xterm-limited", "172c3c", "dce6ef"),
        )

        # The selected menu's complete pair exceeds capacity.
        self.assertEqual(
            (7, -1, False),
            rendition("xterm-limited", "ffffff", "17567b"),
        )

        # Default-color reservations admit red/white at pair 32.
        self.assertEqual(
            (1, 7, False),
            rendition("xterm-limited", "8c241b", "dce6ef"),
        )

        # Pair 48 is the final admitted complete basic pair.
        self.assertEqual(
            (3, 7, False),
            rendition("xterm-limited", "808000", "c0c0c0"),
        )

        # Pair 49 is the first unavailable complete basic pair.
        self.assertEqual(
            (4, -1, False),
            rendition("xterm-limited", "000080", "000000"),
        )

        # Reverse remains independent of pair availability.
        self.assertEqual(
            (3, 7, True),
            rendition("xterm-limited", "808000", "c0c0c0", True),
        )

        self.assertEqual(
            (4, -1, True),
            rendition("xterm-limited", "000080", "000000", True),
        )

        self.assertEqual(
            (0, 7, False),
            rendition("xterm-limited", "111827", "82b3ff"),
        )

        self.assertEqual(
            ((23, 44, 60), (220, 230, 239), False),
            rendition("xterm-direct", "172c3c", "dce6ef"),
        )

        self.assertEqual(
            (-1, -1, False),
            rendition("vt100", "172c3c", "dce6ef"),
        )

        # A tie between adjacent grayscale entries keeps the lower index.
        self.assertEqual(232, self.harness._desktop_indexed("0d0d0d"))

    def test_profiles_share_exact_stage_accounting(self) -> None:
        names = (
            "horizontal", "menu",
            "menu-separator-release",
            "menu-next",
            "menu-enabled",
            "menu-shadow-release",
            "menu-mnemonic",
            "menu-reopen",
            "menu-close",
            "windows", "vertical",
            "adjusting", "overlay",
        )
        expected = tuple(
            stage
            for name in names
            for stage in (
                "desktop-colors-before-" + name,
                "desktop-colors-after-" + name,
            )
        ) + ("desktop-colors-closed",)

        self.assertEqual(
            set(self.harness.DESKTOP_COLOR_PROFILES),
            {"xterm-256color", "xterm-direct", "xterm-limited", "vt100"},
        )

        program = (
            Path(__file__).resolve().parents[3]
            / "protos/tests/foreign-provider/terminal/terminal-desktop-colors.protos"
        ).read_text(encoding="utf-8")

        for term in self.harness.DESKTOP_COLOR_PROFILES:
            script = self.harness.desktop_color_script(term)
            self.assertEqual(expected, tuple(script))
            for name in names:
                self.assertEqual(
                    (("begin-frame",), ("send", b"g")),
                    script["desktop-colors-before-" + name],
                )
                self.assertIn('frame("' + name + '",', program)
            self.assertEqual(
                (("restored",),),
                script["desktop-colors-closed"],
            )

        self.assertIn(
            'print("' + self.harness.DESKTOP_COLOR_PASS_MARKER + '")',
            program,
        )

    def test_resize_grip_requires_owning_capture_rendition(self) -> None:
        script = self.harness.DESKTOP_WIDGET_SCRIPT
        prefix = "desktop-choice-after-appearance-"

        for stage, rendition in (
            ("grip-press", (7, 4, False)),
            ("grip-drag", (0, 6, False)),
            ("grip-release", (0, 6, False)),
            ("resized-close-press", (7, 4, False)),
        ):
            with self.subTest(stage=stage):
                self.assertIn(
                    ("glyph-choice", b"GLY-GRIP",
                     ("◢".encode("utf-8"),), (b"+",), rendition),
                    script[prefix + stage],
                )

    def test_disabled_menu_mnemonics_have_independent_witnesses(self) -> None:
        for term in self.harness.DESKTOP_COLOR_PROFILES:
            script = self.harness.desktop_color_script(term)

            for stage in (
                "menu", "menu-separator-release",
                "menu-next", "menu-close", "menu-enabled",
            ):
                with self.subTest(term=term, stage=stage):
                    selected = stage != "menu-enabled"
                    foreground = "d9c79a" if selected else "9a6a64"
                    body = "b8cbd8" if selected else "526474"
                    background = "17567b" if selected else "dce6ef"
                    steps = script["desktop-colors-after-" + stage]

                    for value, color in ((b"D", foreground), (b"isabled", body)):
                        self.assertIn(
                            ("styled", value, self.harness.desktop_color_rendition(
                                term, color, background)),
                            steps,
                        )

                    self.assertFalse(any(
                        step[:2] == ("styled", b"Disabled") for step in steps
                    ))

    def test_previous_frame_cannot_satisfy_color_witness(self) -> None:
        term = "xterm-direct"
        script = self.harness.desktop_color_script(term)
        session = self.harness._UiSession(
            self.harness.Result(), 10, script=script,
            marker=self.harness.DESKTOP_COLOR_PASS_MARKER,
        )

        previous = (
            b"\x1b[38:2::226:232:240m"
            b"\x1b[48:2::51:65:85m"
            b"DCLR-A1"
        )
        session.result.screen = previous

        with mock.patch.object(session, "pump"), \
                mock.patch.object(session, "send"), \
                mock.patch.object(session, "settle"):
            session.stage("desktop-colors-before-horizontal")

        self.assertEqual(len(previous), session.offset)

        session.mark = session.offset
        session.deadline = 0

        expected = ((226, 232, 240), (51, 65, 85), False)

        with self.assertRaises(self.harness.UiStepFailure):
            session.styled(b"DCLR-A1", expected)

        session.result.screen += (
            b"\x1b[38;2;226;232;240m"
            b"\x1b[48;2;51;65;85m"
            b"DCLR-A1"
        )
        session.styled(b"DCLR-A1", expected)

    def test_controlled_profile_is_routed_to_existing_ui_runner(self) -> None:
        result = self.harness.Result()
        environment = {"PATH": "/usr/bin"}

        with mock.patch.object(
                self.harness, "prepare_color_terminfo",
                return_value=None) as prepare, \
                mock.patch.object(
                    self.harness, "run_ui",
                    return_value=result) as ui:
            observed = self.harness.run_desktop_colors(
                ["protos"], Path("desktop.protos"), Path("."),
                environment, "xterm-direct",
            )

        self.assertIs(result, observed)
        prepare.assert_called_once()
        ui.assert_called_once()
        self.assertEqual(
            self.harness.COLOR_FIXTURE_TERMS["xterm-direct"],
            ui.call_args.kwargs["term"],
        )
        self.assertEqual(
            self.harness.DESKTOP_COLOR_PASS_MARKER,
            ui.call_args.kwargs["marker"],
        )
        database = Path(ui.call_args.args[3]["TERMINFO"])
        self.assertEqual("target", database.parent.name)
        self.assertFalse(database.exists())
        self.assertNotIn("TERMINFO", environment)

    def test_missing_terminfo_compiler_never_runs_desktop(self) -> None:
        with mock.patch.object(
                self.harness, "prepare_color_terminfo",
                return_value="missing tic"), \
                mock.patch.object(self.harness, "run_ui") as ui:
            result = self.harness.run_desktop_colors(
                ["protos"], Path("desktop.protos"), Path("."),
                {}, "xterm-direct",
            )
        self.assertFalse(result.ok)
        self.assertIn("missing tic", result.problems)
        ui.assert_not_called()

    def test_every_profile_has_its_own_foreign_route(self) -> None:
        provider_tests = test_external_foreign_providers
        runner = mock.MagicMock()
        runner.tool.return_value = "java"
        runner.environment.return_value = {}
        result = self.harness.Result()
        result.returncode = 0
        plan = []

        with mock.patch.object(
                self.harness, "system_ncursesw",
                return_value="libncursesw.so.6"), \
                mock.patch.object(
                    self.harness, "run_desktop_colors",
                    return_value=result) as run, \
                mock.patch.object(provider_tests, "report"):
            provider_tests.plan_lib032(
                runner, Path("/installed"), Path("/provider.jar"), plan)
            routes = dict(plan)
            for key in provider_tests.I213_COLOR_KEYS:
                routes[key]()

        self.assertEqual(
            list(self.harness.DESKTOP_COLOR_PROFILES),
            [call.args[4] for call in run.call_args_list],
        )
        for call in run.call_args_list:
            self.assertEqual(
                provider_tests.CASES / "terminal/terminal-desktop-colors.protos",
                call.args[1],
            )
            self.assertIn("--foreign-provider-path", call.args[0])

        native = provider_tests.native_keys()
        self.assertIn("I213_DESKTOP_PTY", native)
        self.assertTrue(set(provider_tests.I214_KEYS).issubset(native))

        for key in provider_tests.I213_COLOR_KEYS:
            self.assertIn(key, provider_tests.RESULT_KEYS)
            self.assertIn(key, native)
            self.assertIn(key, provider_tests.FOREIGN_PARTITIONS["screen"])
            runner.record.assert_any_call(key, provider_tests.PASS, None)


if __name__ == "__main__":
    unittest.main()
