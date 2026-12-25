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

"""Test-only pseudoterminal harness for real std:terminal/screen programs.

Shared by ``dist/test_external_foreign_providers.py`` (portable JVM launcher)
and ``dist/validate_native.py`` (extracted Native launcher). It is never used
by production Protos.

``run_screen`` starts the supplied launcher with the explicit ``ncursesw`` and
``libc`` host grants in a new session whose controlling terminal is an
isolated pseudoterminal. A small Python bootstrap (``BOOTSTRAP``) acquires the
explicitly inherited slave descriptor as controlling terminal with
``TIOCSCTTY`` and replaces itself with the launcher through ``os.execvpe``;
no ``preexec_fn`` runs in the possibly multithreaded test runner. Standard
input, output and error are independent pipes. Standard input carries the
reopening acknowledgement, while diagnostics stay separate from physical
terminal output. Standard streams never stand in for the terminal.

The independent-notification case inherits ``SIG_IGN`` across exec. This is
distinct from the JVM's test-only ``TerminalScreenHost.java`` callable handler,
installed in-process before Screen acquisition and checked after close. The
installed Native payload uses the external test-only TerminalScreenHost.c
fixture. Ignored signal coverage remains distinct from active-handler acceptance.

The program (``protos/tests/foreign-provider/terminal/terminal-screen.protos``) prints
``STAGE <name>`` lines and waits for the harness's ``g`` key where required.
Every presentation is bracketed by ``before <name>`` and ``after <name>``:
the harness records the terminal-output offset on ``before`` and only then
grants the presentation, so output that arrives before the diagnostic
``after`` line is processed is still attributed correctly. Terminal attributes
are compared before acquisition, after the first close and after the child
exits; a successful exit alone is never taken as proof of restoration.

The forced-redraw stages present one styled image, then the harness writes an
out-of-band disturbance directly to the terminal and observes it before the
next grant. The identical pending image is then presented with
``forceRedraw: true``; only physical output after that grant, with the
expected rendition, satisfies the observation, so a marker from the first
presentation never counts.

Every descriptor is drained concurrently through one selector with raw
``os.read``; no buffered ``readline`` shares a descriptor with ``select``.
Waits are bounded and condition-driven; settling periods only drain output.
The child and every descriptor are always cleaned up, including when
process creation or any later step fails.

``run_without_terminal`` runs a program in a new session with no controlling
terminal at all.

``run_ui`` drives the std:ui/terminal acceptance program
(``protos/tests/foreign-provider/terminal/terminal-ui.protos``) over the same
session substrate. Each ``STAGE <name>`` line selects a fixed step list in
``UI_SCRIPT``: keyboard input is sent only after the stage's physical marker
has been observed in terminal output past the current observation offset,
physical resizes move that offset, and every ``-closed`` stage compares the
complete terminal attributes with those recorded before acquisition.
"""

from __future__ import annotations

import argparse
from bisect import bisect_left
import errno
import hashlib
import fcntl
import os
import re
from pathlib import Path
import selectors
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import termios
import threading
import time
from typing import Tuple, Union

GRANTS = ("ncursesw=libncursesw.so.6", "libc=libc.so.6")
NCURSESW_CANDIDATES = (
    "/usr/lib/x86_64-linux-gnu/libncursesw.so.6",
    "/lib/x86_64-linux-gnu/libncursesw.so.6",
    "/usr/lib64/libncursesw.so.6",
    "/usr/lib/libncursesw.so.6",
)
PASS_MARKER = "TERMINAL-SCREEN-PASS"
INITIAL_SIZE = (24, 80)
RESIZED = (30, 100)
PHYSICAL_RESIZED = (28, 90)

# Unique physical-output sequences expected after each presentation, relative
# to the offset recorded when that presentation was granted. None of them can
# be mistaken for a control-sequence final byte.
PRESENTATIONS = {
    "pending": ("PENDING-MARK-7Q".encode(),),
    "unicode": ("UNI-é".encode(), "中文".encode(), "WIDE-Ａ".encode()),
    "hangul": (b"HANGUL-LV:", b"HANGUL-LVT:", b"HANGUL-LV-T:",
               "\u1100\u1161".encode("utf-8"), "\u1112\u1161\u11ab".encode("utf-8"),
               "\ud558\u11ab".encode("utf-8"), b"X1", b"Y2", b"Z3"),
    "hangul-corner": (b"CORNER-9Q-HANGUL", "\u1100\u1161\u11a8".encode("utf-8")),
    "hangul-overwrite": (b"OVERWRITE-8R-HANGUL", "\u00de".encode("utf-8")),
    "corner-combining": (b"ABCDEFGH", "é".encode()),
    "corner-wide-combining": (b"IJKLMNOP", "界́".encode()),
    "corner-marks": (b"QRSTUVWX", "è́̂̃".encode()),
    "corner-wide": (b"abcdefgh", "界".encode()),
    "corner-overwrite": ("Ø".encode(),),
    "styles": (b"STY-COLOR-2A", b"STY-BACK-3B", b"STY-REV-4C", b"STY-MIX-5D",
               b"STY-SPACE-DM", b"STY-END-EN", b"STY-PLAIN-7F"),
    "style-overwrite": (b"STY-RESET-8G",),
    "style-clear": (b"STY-CLEAR-9H",),
    "style-unicode": ("STY-WIDE-AJ界́".encode(), "STY-COMB-BKé".encode(),
                      b"STY-CORNER-CL", "ô".encode()),
    "resized": (b"RESIZED-MARK-30x100",),
    "physical-resized": (b"PHYSICAL-MARK-28x90",),
    "returned": (b"RETURNED-MARK-30x100",),
    "mouse-render": (b"MOUSE-VISIBLE-8W",),
    "forced-initial": (b"FORCED-REDRAW-6T",),
    "forced-redraw": (b"FORCED-REDRAW-6T",),
    "drag-render": (b"DRAG-VISIBLE-3M",),
    "drag-redraw": (b"DRAG-REDRAW-4N",),
    "drag-forced": (b"DRAG-VISIBLE-3M", b"DRAG-REDRAW-4N"),
    "drag-resized": (b"DRAG-RESIZED-34x120",),
}
# Out-of-band physical output written to the terminal between the two forced
# presentations; it erases the display without changing the pending image.
DISTURBANCE = b"\x1b[H\x1b[2JDISTURB-5U"
PRESENTATION_ORDER = ("pending", "unicode", "hangul", "hangul-corner", "hangul-overwrite",
                      "corner-combining", "corner-wide-combining",
                      "corner-marks", "corner-wide", "corner-overwrite",
                      "styles", "style-overwrite", "style-clear", "style-unicode",
                      "forced-initial")
EXPECTED_STAGES = (
    "start", "pending-drawn",
    *(f"{edge} {name}" for name in PRESENTATION_ORDER for edge in ("before", "after")),
    "disturb", "before forced-redraw", "after forced-redraw",
    "keys", "deadline", "deadline-done", "escape-deadline", "escape-deadline-done",
    "resize", "before resized", "after resized", "physical-wait",
    "resize-unchanged", "resize-unchanged-done", "before physical-resized", "after physical-resized",
    "return-wait", "before returned", "after returned", "closed", "editing-keys", "editing-closed",
    "desktop-keys", "desktop-unsupported", "desktop-closed",
    "mouse-open", "mouse-events", "mouse-events-done",
    *(f"mouse-fragment-{budget}-{cut}{edge}" for budget in (100, 0)
      for cut in (0, 1, 2, 6) for edge in ("", "-done")),
    "mouse-recovery", "mouse-preprefix", "mouse-preprefix-done",
    "before mouse-render", "after mouse-render", "mouse-after-render",
    "mouse-resize-prefix", "mouse-resize", "mouse-resize-done", "mouse-after-resize",
    "mouse-closed", "mouse-default-input",
    "drag-open", "drag-before-present",
    "before drag-render", "after drag-render", "drag-after-render",
    "before drag-redraw", "after drag-redraw", "drag-after-redraw",
    "before drag-forced", "after drag-forced", "drag-after-forced",
    "drag-resize", "before drag-resized", "after drag-resized", "drag-after-resize",
    *(f"drag-fragment-{budget}-{cut}{edge}" for budget in (100, 0)
      for cut in (0, 2, 7) for edge in ("", "-done")),
    "drag-events", "drag-invalid", "drag-interrupt", "drag-closed",
    "drag-unwind-open", "drag-unwind-closed", "drag-default-input",
)
# xterm-256color observations only: (foreground, background, reverse), where
# -1 denotes the respective terminal default and 0..7 the basic ANSI colors.
RENDITIONS = {
    "pending": {b"PENDING-MARK-7Q": (2, -1, False)},
    "styles": {
        b"STY-COLOR-2A": (1, 4, False),
        b"STY-BACK-3B": (-1, 2, False),
        b"STY-REV-4C": (-1, -1, True),
        b"STY-MIX-5D": (7, 4, True),
        b"STY-SPACE-DM": (7, 5, True),
        b"STY-END-EN": (7, 5, True),
        b"STY-PLAIN-7F": (-1, -1, False),
    },
    "style-overwrite": {b"STY-RESET-8G": (-1, -1, False)},
    "style-clear": {b"STY-CLEAR-9H": (-1, -1, False)},
    "style-unicode": {
        "STY-WIDE-AJ界́".encode(): (6, 1, True),
        "STY-COMB-BKé".encode(): (2, 4, True),
        b"STY-CORNER-CL": (7, 1, True),
        "ô".encode(): (7, 1, True),
    },
    "forced-initial": {b"FORCED-REDRAW-6T": (2, 4, True)},
    "forced-redraw": {b"FORCED-REDRAW-6T": (2, 4, True)},
}

# Consume control sequences, including cursor movement and charset selection,
# without mistaking their parameter/final bytes for marker text. This is a
# rendition observer, not a cursor/cell emulator. OSC is irrelevant to style.
_CONTROL = re.compile(rb"\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07\x1b]*(?:\x07|\x1b\\)|(?![\[\]])[ -/]*[0-~])")


# An observed color: -1 is the terminal default, 0..255 a palette index and a
# (red, green, blue) tuple a direct RGB color, never confused with an index.
Color = Union[int, Tuple[int, int, int]]


def _decimal_color_component(value: bytes) -> int | None:
    """One complete decimal color component, without coercion."""
    if not value or not value.isdigit():
        return None
    component = int(value)
    return component if 0 <= component <= 255 else None


def _color_parameters(groups: list[bytes], index: int) -> tuple[Color | None, int]:
    """Decode semicolon color parameters without flattening colon groups."""
    if index >= len(groups):
        return None, 0

    selector = groups[index]

    if selector == b"5":
        count = 2
    elif selector == b"2":
        count = 4
    else:
        return None, len(groups) - index

    if index + count > len(groups):
        return None, len(groups) - index

    components = [
        _decimal_color_component(value)
        for value in groups[index + 1:index + count]
    ]

    if any(value is None for value in components):
        return None, count

    if selector == b"5":
        return components[0], count

    return tuple(components), count


def _colon_color(fields: list[bytes]) -> Color | None:
    """Decode one complete colon-separated 38/48 color group."""
    if len(fields) == 3 and fields[1] == b"5":
        return _decimal_color_component(fields[2])

    if len(fields) < 2 or fields[1] != b"2":
        return None

    if len(fields) == 5:
        components = fields[2:5]
    elif len(fields) == 6 and fields[2] in (b"", b"0"):
        components = fields[3:6]
    else:
        return None

    values = [_decimal_color_component(value) for value in components]

    if any(value is None for value in values):
        return None

    return tuple(values)


def rendition_bytes(screen: bytes) -> tuple[bytes, list[tuple[Color, Color, bool]], list[int]]:
    """Printable bytes with their (foreground, background, reverse) state."""
    text, styles, offsets = _rendition(screen, False)
    return text, [style[:3] for style in styles], offsets


def underline_rendition_bytes(
        screen: bytes) -> tuple[bytes, list[tuple[Color, Color, bool, bool]], list[int]]:
    """Like rendition_bytes, with underline as a fourth state element."""
    return _rendition(screen, True)


def _rendition(screen: bytes, underline_state: bool):
    """Printable bytes with their SGR state and original stream offsets.

    Replay the entire preceding stream: ncurses can keep a rendition active
    across observation offsets. Only basic, bright, indexed and direct RGB
    colors and reverse affect these witnesses; unrelated attributes never
    satisfy a witness. Semicolon and colon parameters keep their structure:
    the components of an extended color never act as independent operations.
    """
    foreground: Color = -1
    background: Color = -1
    reverse = False
    underline = False
    text = bytearray()
    styles: list = []
    offsets: list[int] = []
    position = 0
    while position < len(screen):
        if screen[position] == 27:
            control = _CONTROL.match(screen, position)
            if control is None:
                # Output may still end in a partial escape sequence.
                break
            sequence = control.group()
            if sequence.startswith(b"\x1b[") and sequence.endswith(b"m"):
                parameters = sequence[2:-1]
                if all(value in b"0123456789;:" for value in parameters):
                    groups = parameters.split(b";")
                    index = 0
                    while index < len(groups):
                        group = groups[index]
                        if b":" in group:
                            fields = group.split(b":")
                            lead = int(fields[0] or b"0")
                            if lead == 4:
                                # Underline style: 4:0 removes it.
                                underline = fields[1:2] != [b"0"]
                            if lead in (38, 48):
                                color = _colon_color(fields)
                                if color is not None:
                                    if lead == 38:
                                        foreground = color
                                    else:
                                        background = color
                            # Other colon groups (for example underline styles)
                            # are unrelated attributes.
                            index += 1
                            continue
                        value = int(group or b"0")
                        if value == 0:
                            foreground, background, reverse = -1, -1, False
                            underline = False
                        elif value == 4:
                            underline = True
                        elif value == 24:
                            underline = False
                        elif value == 7:
                            reverse = True
                        elif value == 27:
                            reverse = False
                        elif value == 39:
                            foreground = -1
                        elif value == 49:
                            background = -1
                        elif 30 <= value <= 37:
                            foreground = value - 30
                        elif 40 <= value <= 47:
                            background = value - 40
                        elif 90 <= value <= 97:
                            foreground = value - 90 + 8
                        elif 100 <= value <= 107:
                            background = value - 100 + 8
                        elif value in (38, 48):
                            color, consumed = _color_parameters(groups, index + 1)
                            if color is not None:
                                if value == 38:
                                    foreground = color
                                else:
                                    background = color
                            index += consumed
                        index += 1
            elif sequence == b"\x1bc":
                foreground, background, reverse = -1, -1, False
                underline = False
            position = control.end()
            continue
        value = screen[position]
        if value >= 32 and value != 127:
            text.append(value)
            if underline_state:
                styles.append((foreground, background, reverse, underline))
            else:
                styles.append((foreground, background, reverse))
            offsets.append(position)
        position += 1
    return bytes(text), styles, offsets


# Typed keys, in the order terminal-screen.protos expects them. xterm keypad
# (application) mode spells F1 ESC O P (unrecognized, skipped) and up ESC O A.
EDITING_KEYS = (b"\x1bOH", b"\x1bOF", b"\x1b[3~", b"\x1b[5~", b"\x1b[6~")
KEYS = (*EDITING_KEYS, b"a", b"\x1bOP", b"\x1bOA", b"\r", b"\x1b", b"\t", b"\x7f", "é".encode("utf-8"))
# xterm-256color F1..F12 (kf1..kf12) and BackTab (kcbt), then editing Home and
# PageDown; desktop mode recognizes these through native terminfo decoding.
DESKTOP_KEYS = (b"\x1bOP", b"\x1bOQ", b"\x1bOR", b"\x1bOS", b"\x1b[15~", b"\x1b[17~",
                b"\x1b[18~", b"\x1b[19~", b"\x1b[20~", b"\x1b[21~", b"\x1b[23~", b"\x1b[24~",
                b"\x1b[Z", b"\x1bOH", b"\x1b[6~")
# kf13 (Shift+F1) is native-recognized but unsupported; the text after it is not.
DESKTOP_UNSUPPORTED = (b"\x1b[1;2P", b"k")
# Drag reports after each presentation stage, and the complete event matrix.
DRAG_PROBE = b"\x1b[<33;13;6M"
DRAG_EVENTS = (b"0;13;6M", b"32;14;6M", b"32;15;7M", b"0;15;7m",
               b"1;13;6M", b"33;14;6M", b"1;14;6m",
               b"2;13;6M", b"34;14;6M", b"2;14;6m",
               b"36;13;6M", b"41;13;6M", b"50;13;6M", b"60;13;6M")
# Hover (35), motion release, wheel motion and an M-final code 3 are discarded.
DRAG_INVALID = (b"35;13;6M", b"32;13;6m", b"96;13;6M", b"97;13;6M", b"3;13;6M")
# Private modes the drag profile must never select.
FORBIDDEN_MODES = (1003, 1004, 1016)
# An idle nextEvent(1000) and an Escape answered within nextEvent(1500).
DEADLINE_BOUNDS = (0.6, 5.0)
ESCAPE_BOUND = 3.0

# Child-side bootstrap: become the session's controlling-terminal owner on the
# inherited slave descriptor, close it, and exec the launcher.
BOOTSTRAP = (
    "import fcntl, os, signal, sys, termios\n"
    "fd = int(sys.argv[1])\n"
    "fcntl.ioctl(fd, termios.TIOCSCTTY, 0)\n"
    "os.close(fd)\n"
    # SIG_IGN survives exec; a Python callable handler would be reset by exec.
    "if os.environ.pop('PROTOS_TEST_IGNORE_WINCH', '') == '1':\n"
    "    signal.signal(signal.SIGWINCH, signal.SIG_IGN)\n"
    "if os.environ.pop('PROTOS_TEST_IGNORE_HUP', '') == '1':\n"
    "    signal.signal(signal.SIGHUP, signal.SIG_IGN)\n"
    "os.execvpe(sys.argv[2], sys.argv[2:], os.environ)\n"
)


def system_ncursesw() -> str | None:
    """The system libncursesw.so.6, or None when it is not installed."""
    for candidate in NCURSESW_CANDIDATES:
        if Path(candidate).exists():
            return candidate
    return None


def grant_options() -> list[str]:
    options: list[str] = []
    for grant in GRANTS:
        options += ["--allow-library", grant]
    return options


def child_command(slave: int, command: list[str]) -> list[str]:
    """The bootstrap command that acquires slave as controlling terminal, then execs."""
    return [sys.executable, "-I", "-c", BOOTSTRAP, str(slave), *command]


class Result:
    def __init__(self) -> None:
        self.problems: list[str] = []
        self.stdout = b""
        self.stderr = b""
        self.screen = b""
        self.returncode: int | None = None
        self.stages: list[str] = []

    @property
    def ok(self) -> bool:
        return not self.problems

    def diagnostics(self) -> str:
        return (f"exit={self.returncode}\nstages={self.stages}\nproblems={self.problems}\n"
                f"--- stdout\n{self.stdout.decode('utf-8', 'replace')}"
                f"--- stderr\n{self.stderr.decode('utf-8', 'replace')}"
                f"--- terminal (repr, last 4000 bytes)\n{self.screen[-4000:]!r}\n")


class Observations:
    """Presentation offsets recorded before each presentation is granted."""

    def __init__(self) -> None:
        self.marks: dict[str, int] = {}

    def begin(self, name: str, offset: int) -> None:
        if name not in PRESENTATIONS:
            raise ValueError("unknown presentation " + name)
        self.marks[name] = offset

    def missing(self, name: str, screen: bytes) -> list[bytes]:
        """Expected sequences not yet output since the presentation was granted."""
        if name not in self.marks:
            raise ValueError("presentation observed before it was granted: " + name)
        observed = screen[self.marks[name]:]
        expected = RENDITIONS.get(name, {})
        missing = [sequence for sequence in PRESENTATIONS[name]
                   if sequence not in expected and sequence not in observed]
        if expected:
            text, styles, offsets = rendition_bytes(screen)
            for marker, rendition in expected.items():
                start = text.find(marker)
                found = False
                while start >= 0:
                    end = start + len(marker)
                    if (offsets[start] >= self.marks[name]
                            and all(style == rendition for style in styles[start:end])):
                        found = True
                        break
                    start = text.find(marker, start + 1)
                if not found and marker not in missing:
                    missing.append(marker)
        return missing


def set_size(fd: int, rows: int, columns: int) -> None:
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, columns, 0, 0))


def attributes(fd: int) -> list:
    """Complete terminal modes and control characters, without line speeds."""
    iflag, oflag, cflag, lflag, _ispeed, _ospeed, cc = termios.tcgetattr(fd)
    return [iflag, oflag, cflag, lflag, list(cc)]


def mouse_enabled(output: bytes) -> bool:
    """Whether physical output ever enabled any mouse tracking mode or SGR encoding."""
    return any({b"1000", b"1002", b"1003", b"1006"}.intersection(match[1].split(b";"))
               for match in re.finditer(rb"\x1b\[\?([0-9;]+)h", output))


def mouse_modes(output: bytes) -> tuple[int | None, bool]:
    """Effective (tracking, sgr) after interpreting every private-mode sequence.

    Tracking modes 1000, 1002 and 1003 select one exclusive tracking mode, as
    in xterm: setting one replaces the previous selection and resetting any of
    them disables tracking. SGR encoding 1006 is independent of the tracking
    selection. Combined sequences such as 1006;1000 are applied in order, so a
    historical 1002 enable never survives a later native 1000 selection.
    """
    tracking: int | None = None
    sgr = False
    for match in re.finditer(rb"\x1b\[\?([0-9;]+)([hl])", output):
        enable = match[2] == b"h"
        for value in match[1].split(b";"):
            if value in (b"1000", b"1002", b"1003"):
                tracking = int(value) if enable else None
            elif value == b"1006":
                sgr = enable
    return tracking, sgr


def mouse_disabled(output: bytes) -> bool:
    """Whether physical output ever disabled a mouse tracking mode or SGR encoding.

    A terminal may forget a held button when tracking is disabled, even if it
    is enabled again at once, and then never report the release. The harness
    writes releases itself, so only the emitted sequences can show this.
    """
    return any({b"1000", b"1002", b"1003", b"1006"}.intersection(match[1].split(b";"))
               for match in re.finditer(rb"\x1b\[\?([0-9;]+)l", output))


def forbidden_modes(output: bytes) -> set[int]:
    """Private modes outside every Screen profile that physical output enabled."""
    found: set[int] = set()
    for match in re.finditer(rb"\x1b\[\?([0-9;]+)h", output):
        for value in match[1].split(b";"):
            if value and int(value) in FORBIDDEN_MODES:
                found.add(int(value))
    return found


def restored(before: list, after: list) -> bool:
    return before == after


class _Session:
    def __init__(self, result: Result, timeout: float, ignore_winch: bool = False,
                 marker: str | None = PASS_MARKER) -> None:
        self.result = result
        self.marker = marker
        self.deadline = time.monotonic() + timeout
        self.master: int | None = None
        self.slave: int | None = None
        self.process: subprocess.Popen | None = None
        self.selector: selectors.BaseSelector | None = None
        self.lines: list[str] = []
        self.partial = b""
        self.open_streams = 0
        self.before: list | None = None
        self.observations = Observations()
        self.timestamps: dict[str, float] = {}
        self.ignore_winch = ignore_winch
        self.mouse_deadline: float | None = None
        self.mouse_close_offset: int | None = None
        self.drag_open_offset: int | None = None
        self.drag_established_offset: int | None = None
        self.drag_unwind_offset: int | None = None
        # Whether close() had to kill a child that had not exited by itself.
        self.forced_kill = False

    def start(self, command: list[str], cwd: Path, env: dict[str, str],
              term: str = "xterm-256color") -> None:
        self.master, self.slave = os.openpty()
        set_size(self.slave, *INITIAL_SIZE)
        self.before = attributes(self.slave)
        child_env = dict(env)
        child_env["TERM"] = term
        # The Screen must observe physical dimensions, never these overrides.
        child_env["LINES"] = "5"
        child_env["COLUMNS"] = "7"
        child_env.pop("PROTOS_TEST_IGNORE_WINCH", None)
        child_env.pop("PROTOS_TEST_IGNORE_HUP", None)
        if self.ignore_winch:
            child_env["PROTOS_TEST_IGNORE_WINCH"] = "1"
        if getattr(self, "ignore_hup", False):
            # Only the terminal-hangup scenario: the child survives the loss of
            # its terminal so presentation failure, not a signal, is observed.
            child_env["PROTOS_TEST_IGNORE_HUP"] = "1"
        self.process = subprocess.Popen(
            child_command(self.slave, command), cwd=cwd, env=child_env,
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            pass_fds=(self.slave,), start_new_session=True)
        os.set_blocking(self.master, False)
        self.selector = selectors.DefaultSelector()
        self.selector.register(self.master, selectors.EVENT_READ, "screen")
        self.selector.register(self.process.stdout.fileno(), selectors.EVENT_READ, "stdout")
        self.selector.register(self.process.stderr.fileno(), selectors.EVENT_READ, "stderr")
        self.open_streams = 2

    def problem(self, text: str) -> None:
        self.result.problems.append(text)

    def expired(self) -> bool:
        limit = self.deadline
        if self.mouse_deadline is not None:
            limit = min(limit, self.mouse_deadline)
        return time.monotonic() >= limit

    def pump(self, wait: float) -> None:
        """Drain whatever is readable within wait seconds."""
        if not self.selector.get_map():
            time.sleep(max(0.0, min(wait, self.deadline - time.monotonic())))
            return
        for key, _ in self.selector.select(max(0.0, min(wait, self.deadline - time.monotonic()))):
            fd, name = key.fd, key.data
            try:
                chunk = os.read(fd, 65536)
            except BlockingIOError:
                continue
            except OSError as error:
                # EIO on the master once no slave remains open is end of output.
                if error.errno != errno.EIO:
                    raise
                chunk = b""
            if not chunk:
                self.selector.unregister(fd)
                if name != "screen":
                    self.open_streams -= 1
                continue
            if name == "screen":
                self.result.screen += chunk
            elif name == "stderr":
                self.result.stderr += chunk
            else:
                self.result.stdout += chunk
                self.partial += chunk
                *complete, self.partial = self.partial.split(b"\n")
                self.lines += [line.decode("utf-8", "replace") for line in complete]

    def settle(self, seconds: float) -> None:
        end = min(time.monotonic() + seconds, self.deadline)
        while time.monotonic() < end:
            self.pump(end - time.monotonic())

    def exited(self) -> bool:
        return self.process.poll() is not None and not self.open_streams

    def observe(self, name: str) -> None:
        while self.observations.missing(name, self.result.screen):
            if self.expired() or self.exited():
                self.problem(f"presentation {name} never showed "
                             f"{self.observations.missing(name, self.result.screen)}")
                return
            self.pump(0.1)

    def send(self, data: bytes) -> None:
        os.write(self.master, data)

    def acknowledge(self, text: bytes = b"queued\n") -> None:
        self.process.stdin.write(text)
        self.process.stdin.flush()

    def reporting(self) -> tuple[int | None, bool]:
        """Effective physical (tracking, sgr) of all terminal output so far."""
        return mouse_modes(self.result.screen)

    def require_reporting(self, tracking: int | None) -> None:
        """Wait until the effective tracking mode is exactly tracking.

        buttons requires 1000 + 1006, drag requires 1002 + 1006, and a closed
        profile (None) requires neither tracking nor SGR encoding to remain.
        Already readable output is drained first, so a mode selected before
        the guest's stage line was written is never missed.
        """
        self.pump(0)
        expected = (tracking, tracking is not None)
        end = min(self.deadline, time.monotonic() + 3.0)
        while self.reporting() != expected:
            if time.monotonic() >= end or self.exited():
                self.problem(f"physical mouse reporting is not {expected}: {self.reporting()}")
                return
            self.pump(0.05)

    def wait_for_input_poll(self) -> bool:
        """Witness an already entered bounded libc poll, without a keyboard wakeup.

        This harness is admitted only on Linux x86-64. Its SYS_poll is 7;
        libc receives one pollfd and a positive slice no larger than 50 ms.
        Read the child's task syscall snapshots rather than assuming a delay
        proves entry. Failure to obtain this evidence fails the scenario.
        """
        end = min(self.deadline, time.monotonic() + 5.0)
        tasks = Path(f"/proc/{self.process.pid}/task")
        while time.monotonic() < end and not self.exited():
            for task in tasks.iterdir():
                try:
                    fields = (task / "syscall").read_text().split()
                except OSError:
                    continue
                if (len(fields) >= 4 and fields[0] == "7"
                        and int(fields[2], 16) == 1 and 0 < int(fields[3], 16) <= 50):
                    return True
            self.pump(0.005)
        self.problem("did not observe the bounded terminal input poll before resizing")
        return False

    def stage(self, name: str) -> None:
        self.timestamps[name] = time.monotonic()
        if name.startswith(("mouse-fragment-", "drag-fragment-")):
            completed = name.endswith("-done")
            start = name[:-5] if completed else name
            cut = int(start.rsplit("-", 1)[1])
            payload = b"32;13;6M" if name.startswith("drag-") else b"0;13;6M"
            if completed:
                elapsed = self.timestamps[name] - self.timestamps.get(start, 0.0)
                if elapsed > 5.0:
                    self.problem(f"{start} exceeded bounded return: {elapsed:.3f}s")
                self.mouse_deadline = None
                # Never release the suffix merely because time elapsed. Only
                # this explicit guest completion permits the next native read.
                self.send(payload[cut:])
            else:
                self.mouse_deadline = time.monotonic() + 5.0
                self.send(b"\x1b[<" + payload[:cut])
                self.acknowledge()
        elif name == "mouse-open":
            self.pump(0)
            if mouse_enabled(self.result.screen):
                self.problem("default acquisition enabled mouse reporting")
            self.acknowledge(b"mouse-open\n")
        elif name == "mouse-events":
            self.require_reporting(1000)
            reports = (b"0;13;6M", b"0;13;6M", b"0;13;6m", b"1;13;6M", b"1;13;6m",
                       b"2;13;6M", b"2;13;6m", b"3;13;6m", b"64;13;6M", b"65;13;6M",
                       b"4;13;6M", b"8;13;6M", b"16;13;6M", b"28;13;6M", b"92;13;6M")
            self.send(b"".join(b"\x1b[<" + report for report in reports)
                      + b"x\x1bOA\x1b[<0;;6M\x1b[<2;13;6M")
        elif name == "mouse-events-done":
            self.pump(0)
            if b"MOUSE-HIDDEN-6V" in self.result.screen:
                self.problem("mouse input presented pending contents")
        elif name == "mouse-recovery":
            self.send(b"\x1b[<0;\x1bOA\x1b[<999;\x1b[<1;13;6M")
        elif name == "mouse-preprefix":
            self.mouse_deadline = time.monotonic() + 5.0
            self.send(b"\x1b[")
            self.acknowledge()
        elif name == "mouse-preprefix-done":
            self.mouse_deadline = None
            self.send(b"\x1b[<0;13;6M")
        elif name == "mouse-after-render":
            self.require_reporting(1000)
            self.send(b"\x1b[<0;13;6M")
        elif name == "mouse-resize-prefix":
            self.send(b"\x1b[<0;110;")
            self.acknowledge()
        elif name == "mouse-resize":
            if self.wait_for_input_poll():
                set_size(self.master, 32, 110)
        elif name == "mouse-resize-done":
            self.require_reporting(1000)
            self.send(b"32M")
        elif name == "mouse-after-resize":
            self.send(b"\x1b[<0;110;32m")
        elif name == "mouse-closed":
            self.require_reporting(None)
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after mouse close: {after}")
            self.mouse_close_offset = len(self.result.screen)
            self.acknowledge(b"restored\n")
        elif name == "mouse-default-input":
            self.send(b"z")
        elif name == "drag-open":
            self.require_reporting(None)
            self.drag_open_offset = len(self.result.screen)
            self.acknowledge(b"drag-open\n")
        elif name == "drag-before-present":
            self.require_reporting(1002)
            self.drag_established_offset = len(self.result.screen)
            self.send(b"".join(b"\x1b[<" + report for report in
                               (b"0;13;6M", b"32;14;6M", b"32;14;6M", b"0;14;6m")))
        elif name in ("drag-after-render", "drag-after-redraw", "drag-after-forced"):
            # The final mode after native refresh, never a historical enable.
            self.require_reporting(1002)
            self.send(DRAG_PROBE)
        elif name == "drag-resize":
            if self.wait_for_input_poll():
                set_size(self.master, 34, 120)
        elif name == "drag-after-resize":
            self.require_reporting(1002)
            self.send(b"\x1b[<32;120;34M\x1b[<34;1;1M")
        elif name == "drag-events":
            self.require_reporting(1002)
            self.send(b"".join(b"\x1b[<" + report for report in DRAG_EVENTS)
                      + b"x\x1b[<32;13;6M")
        elif name == "drag-invalid":
            self.require_reporting(1002)
            self.send(b"".join(b"\x1b[<" + report for report in DRAG_INVALID) + DRAG_PROBE)
        elif name == "drag-interrupt":
            # Covers ordinary, forced and resized presentations before close.
            self.pump(0)
            if mouse_disabled(self.result.screen[self.drag_established_offset or 0:]):
                self.problem("a presentation disabled mouse reporting")
            self.send(b"\x1b[<32;13;\x1bOP\x1b[<34;13;6M")
        elif name in ("drag-closed", "drag-unwind-closed"):
            self.require_reporting(None)
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after {name}: {after}")
            self.drag_unwind_offset = len(self.result.screen)
            self.acknowledge(b"restored\n")
        elif name == "drag-unwind-open":
            self.require_reporting(1002)
            self.acknowledge(b"unwind\n")
        elif name == "drag-default-input":
            self.pump(0)
            if mouse_enabled(self.result.screen[self.drag_unwind_offset or 0:]):
                self.problem("default acquisition after drag enabled mouse reporting")
            self.send(b"y")
        elif name == "desktop-keys":
            for key in DESKTOP_KEYS:
                self.send(key)
                self.settle(0.2)
        elif name == "desktop-unsupported":
            for key in DESKTOP_UNSUPPORTED:
                self.send(key)
                self.settle(0.2)
        elif name == "desktop-closed":
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem("terminal attributes not restored after desktop keys")
            self.acknowledge(b"restored\n")
        elif name == "mouse-unsupported-closed":
            self.pump(0)
            if mouse_enabled(self.result.screen):
                self.problem("unsupported acquisition enabled mouse reporting")
        elif name == "pending-drawn":
            self.settle(0.3)
            if PRESENTATIONS["pending"][0] in self.result.screen:
                self.problem("pending content appeared before present")
            self.send(b"g")
        elif name == "disturb":
            # Disturb the physical terminal after the first forced frame, then
            # drain the disturbance so the next observation offset follows it.
            os.write(self.slave, DISTURBANCE)
            granted = self.observations.marks["forced-initial"]
            while b"DISTURB-5U" not in self.result.screen[granted:]:
                if self.expired() or self.exited():
                    self.problem("terminal disturbance never observed")
                    return
                self.pump(0.1)
            self.send(b"g")
        elif name.startswith("before "):
            if name == "before physical-resized":
                # The guest is gated: drain already-written terminal bytes
                # before granting its first presentation at the new size.
                self.pump(0)
                if b"PHYSICAL-MARK-28x90" in self.result.screen:
                    self.problem("resized pending content appeared before present")
            # The offset is fixed before the presentation is permitted.
            self.observations.begin(name[len("before "):], len(self.result.screen))
            self.send(b"g")
        elif name.startswith("after "):
            self.observe(name[len("after "):])
            self.send(b"g")
        elif name == "editing-keys":
            for key in EDITING_KEYS:
                self.send(key)
                self.settle(0.2)
        elif name == "editing-closed":
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem("terminal attributes not restored after editing keys")
            self.acknowledge(b"restored\n")
        elif name == "keys":
            for key in KEYS:
                self.send(key)
                # Let a lone Escape resolve before the next key arrives.
                self.settle(0.6 if key == b"\x1b" else 0.2)
        elif name == "deadline-done":
            elapsed = self.timestamps[name] - self.timestamps.get("deadline", 0.0)
            if not DEADLINE_BOUNDS[0] <= elapsed <= DEADLINE_BOUNDS[1]:
                self.problem(f"idle nextEvent(1000) took {elapsed:.3f}s")
        elif name == "escape-deadline":
            self.send(b"\x1b")
        elif name == "escape-deadline-done":
            elapsed = self.timestamps[name] - self.timestamps.get("escape-deadline", 0.0)
            if elapsed > ESCAPE_BOUND:
                self.problem(f"Escape within nextEvent(1500) took {elapsed:.3f}s")
        elif name == "resize":
            set_size(self.master, *RESIZED)
        elif name in ("physical-wait", "return-wait"):
            if self.wait_for_input_poll():
                size = PHYSICAL_RESIZED if name == "physical-wait" else RESIZED
                set_size(self.master, *size)
        elif name == "resize-unchanged":
            # A repeated physical size cannot produce another logical event.
            set_size(self.master, *PHYSICAL_RESIZED)
        elif name == "resize-unchanged-done":
            if b"PHYSICAL-MARK-28x90" in self.result.screen:
                self.problem("resized pending content appeared before present")
            if b"HIDDEN-BEFORE-RESIZE" in self.result.screen:
                self.problem("resize published the discarded pending image")
        elif name == "closed":
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after close: {self.before} -> {after}")
            self.process.stdin.write(b"reopen\n")
            self.process.stdin.flush()

    def run(self) -> None:
        while True:
            while self.lines:
                line = self.lines.pop(0)
                if line.startswith("STAGE "):
                    name = line[len("STAGE "):]
                    self.result.stages.append(name)
                    self.stage(name)
                elif line != self.marker:
                    self.problem("unexpected standard output line " + repr(line))
            if self.exited():
                break
            if self.expired():
                self.problem("mouse input failed to return before withheld suffix"
                             if self.mouse_deadline is not None else "timed out")
                break
            self.pump(0.2)
        # Final terminal output still buffered in the master.
        self.settle(0.1)

    def close(self) -> None:
        process = self.process
        try:
            if process is not None:
                if process.poll() is None:
                    self.forced_kill = True
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                try:
                    process.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    self.problem("child could not be reaped")
                self.result.returncode = process.returncode
                for stream in (process.stdin, process.stdout, process.stderr):
                    if stream is not None:
                        stream.close()
                # Final restoration check, after both Screens and the child ended.
                if self.slave is not None and self.before is not None:
                    after = attributes(self.slave)
                    if not restored(self.before, after):
                        self.problem(f"terminal attributes differ after exit: {self.before} -> {after}")
        finally:
            if self.selector is not None:
                self.selector.close()
            for fd in (self.master, self.slave):
                if fd is not None:
                    try:
                        os.close(fd)
                    except OSError:
                        pass


UI_PASS_MARKER = "TERMINAL-UI-PASS"
# Decoded foreground indexes of the modern initial styles.
DEFAULT_COLOR = -1
BLACK = 0
GREEN = 2
BLUE = 4
CYAN = 6
WHITE = 7
UI_SMALL = (3, 20)
# The insufficient-size warning as clipped at UI_SMALL; no repeated characters.
UI_WARNING = b"! Terminal t"
ENTER = b"\r"
ESCAPE = b"\x1b"


def _restored_step() -> tuple:
    return (("restored",),)


# Ordered stages of terminal-ui.protos and the steps answering each one:
# ("wait", marker) blocks until marker appears past the observation offset,
# ("send", bytes) types, ("size", (rows, columns)) resizes physically,
# ("settle", seconds) only drains output and ("restored",) compares attributes.

def _finite_modal_steps(marker: bytes, prefix: bytes) -> tuple:
    """Drive the same public widget contract in every appearance.

    All keys are delivered through the existing controlling PTY.
    Popup rows are physical-output witnesses, not synthetic state.
    The acceptance program checks committed values, callback counts
    and exact snapshot/record identity independently.
    """
    down = b"\x1bOB"
    up = b"\x1bOA"
    right = b"\x1bOC"
    home = b"\x1bOH"
    end = b"\x1bOF"
    delete = b"\x1b[3~"

    return (
        ("wait-printable", marker),
        ("visible", prefix + b"-RowA"),
        ("visible", prefix + b"-RowB"),

        # ListBox: choose C, activate C, choose D, A, C.
        ("send", down),
        ("send", ENTER),
        ("send", end),
        ("send", home),
        ("send", down),
        ("send", b"\t"),

        # First preview is cancelled without notification.
        ("mark",),
        ("send", ENTER),
        ("visible", prefix + b"-PopC"),
        ("send", down),
        ("send", ESCAPE),

        # Second preview is explicitly committed.
        ("mark",),
        ("send", b" "),
        ("visible", prefix + b"-PopC"),
        ("send", down),
        ("send", ENTER),

        # Third preview is cancelled by Tab, which traverses
        # focus exactly once to RadioGroup.
        ("send", ENTER),
        ("send", up),
        ("send", b"\t"),

        # RadioGroup: A -> C -> A -> C.
        ("send", down),
        ("send", right),
        ("send", down),
        ("send", b"\t"),

        # TextBox: remove complete graphemes, then type the
        # exact two scalars of a decomposed accented letter.
        ("send", home),
        ("send", right),
        ("send", delete),
        ("send", right),
        ("send", b"\x7f"),
        ("send", end),
        ("send", b"\x7f"),
        ("send", b"e"),
        ("send", "\u0301".encode("utf-8")),
        ("send", ENTER),
    )


UI_SCRIPT = {
    "confirm-yes": (("wait", b"UI-CONFIRM-YES-7K"), ("send", ENTER)),
    "confirm-yes-closed": _restored_step(),
    "confirm-no": (("wait", b"UI-CONFIRM-NO-3P"), ("send", ESCAPE)),
    "confirm-no-closed": _restored_step(),
    "notice": (("wait", b"UI-NOTICE-5M"), ("send", ENTER)),
    "notice-closed": _restored_step(),
    "form": (("wait", b"UI-FORM-TITLE-4F"), ("send", ENTER),
             ("wait", b"UI-HOST-REQUIRED-9V"), ("send", b"db1"), ("send", b"\t"),
             ("send", b"\x7f\x7f"), ("send", b"8080"), ("send", b"\t"), ("send", b" "),
             ("send", b"\t"), ("send", ENTER)),
    "form-closed": _restored_step(),
    "draft": (("wait", b"UI-DRAFT-TITLE-8D"), ("send", b"xyz"), ("settle", 0.3),
              ("send", ESCAPE)),
    "draft-closed": _restored_step(),
    "resize": (("wait", b"UI-RESIZE-TITLE-6R"), ("size", UI_SMALL), ("wait", UI_WARNING),
               ("send", ENTER), ("settle", 0.3), ("size", INITIAL_SIZE),
               ("wait", b"UI-RESIZE-TITLE-6R"), ("send", ENTER)),
    "resize-closed": _restored_step(),
    "lent": (("wait", b"UI-LENT-1B"), ("send", ENTER)),
    "lent-after": (("wait", b"LENT-VALID-7Z"), ("send", b"g")),
    "lent-closed": _restored_step(),
    "error": (("wait", b"UI-FAIL-DIALOG-2E"), ("send", ENTER)),
    "error-closed": _restored_step(),
    "fresh": (("wait", b"UI-FRESH-0F"), ("send", ENTER)),
    "fresh-closed": _restored_step(),
    "regional-wide": (("wait", b"UI-REGION-WIDE-4K"), ("send", b"g")),
    "regional": (("wait", b"UI-REGION-DRAW-9P"), ("send", ENTER)),
    "regional-updated": (("wait", b"UI-REGION-DONE-8Q"), ("send", b"g")),
    "regional-closed": _restored_step(),
    "editor-before": (("send", b"g"),),
    "editor-draw": (("wait", b"UI-EDITOR-DRAW-7X"), ("send", b"\x1bOFx"),
                    ("settle", 0.3), ("send", ESCAPE)),
    "editor-resize": (("size", RESIZED),),
    "editor-redrawn": (("wait", b"UI-EDITOR-RESIZED-4Z"), ("send", b"g")),
    "editor-closed": _restored_step(),
    "modal-plain": (("wait", b"UI-PLAIN-CONFIRM-4C"), ("wait", b">[ OK ]<"), ("send", ENTER)),
    "modal-plain-closed": _restored_step(),
    "modal-modern": (("wait", b"UI-MODERN-MODAL-3J"),
                     ("styled", b"UI-MODERN-MODAL-3J", (CYAN, DEFAULT_COLOR, False)),
                     ("styled", b"UI-CHECK-7A", (DEFAULT_COLOR, DEFAULT_COLOR, True)),
                     ("mark",), ("send", b"\t"),
                     ("styled", b"Yes", (DEFAULT_COLOR, DEFAULT_COLOR, True)),
                     ("styled", b"UI-CHECK-7A", (GREEN, DEFAULT_COLOR, False)),
                     ("send", ENTER)),
    "modal-modern-closed": _restored_step(),
    "appearance-measure": (("wait", b"UI-MEASURE-ONLY-2T"), ("settle", 0.3),
                           ("absent", b"UI-MODERN-PANEL-2K"), ("send", b"g")),
    "appearance": (("wait", b"UI-STYLE-DRAWN-5S"), ("family",),
                   ("styled", b"UI-MODERN-PANEL-2K", (CYAN, DEFAULT_COLOR, False)),
                   ("styled", b"UI-PLAIN-PANEL-5W", (DEFAULT_COLOR, DEFAULT_COLOR, False)),
                   ("styled", b"UI-GO-8B", (DEFAULT_COLOR, DEFAULT_COLOR, True)),
                   ("send", ENTER)),
    "appearance-resize": (("size", INITIAL_SIZE),),
    "appearance-redrawn": (("wait", b"UI-STYLE-RESIZED-8N"), ("send", b"g")),
    "appearance-closed": _restored_step(),

    "finite-modal-plain": _finite_modal_steps(
        b"UI-FINITE-PLAIN-3A", b"PA"),
    "finite-modal-plain-closed": _restored_step(),

    "finite-modal-basic": _finite_modal_steps(
        b"UI-FINITE-BASIC-5B", b"MB"),
    "finite-modal-basic-closed": _restored_step(),

    "finite-modal-extended": _finite_modal_steps(
        b"UI-FINITE-EXTENDED-7C", b"ME"),
    "finite-modal-extended-closed": _restored_step(),

    "finite-region-page-down": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-page-down-drawn": (
        ("wait-printable", b"UI-LIST-PAGE-DOWN-2A"),
        ("visible", b"Reg-A0"),
        ("visible", b"Reg-B1"),
        ("visible", b"Reg-C2"),
        ("absent", b"Reg-G6"),
        ("send", b"\x1b[6~"),
    ),

    "finite-region-end": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-end-drawn": (
        ("wait-printable", b"UI-LIST-END-3B"),
        ("visible", b"Reg-D3"),
        ("send", b"\x1bOF"),
    ),

    "finite-region-page-up": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-page-up-drawn": (
        ("wait-printable", b"UI-LIST-PAGE-UP-4C"),
        ("visible", b"Reg-G6"),
        ("send", b"\x1b[5~"),
    ),

    "finite-region-home": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-home-drawn": (
        ("wait-printable", b"UI-LIST-HOME-5D"),
        ("visible", b"Reg-D3"),
        ("send", b"\x1bOH"),
    ),

    "finite-region-activate": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-activate-drawn": (
        ("wait-printable", b"UI-LIST-ACTIVATE-6E"),
        ("visible", b"Reg-A0"),
        ("send", ENTER),
    ),

    "finite-region-popup-open": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-popup-open-drawn": (
        ("wait-printable", b"UI-POP-OPEN-7F"),
        ("visible", b"RegPop-A"),
        ("send", ENTER),
    ),

    "finite-region-popup-preview": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-popup-preview-drawn": (
        ("wait-printable", b"UI-POP-PREVIEW-8G"),
        ("visible", b"RegPop-C"),
        ("send", b"\x1bOB"),
    ),

    "finite-region-popup-resize": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-popup-resize-drawn": (
        ("wait-printable", b"UI-POP-RESIZE-9H"),
        ("visible", b"RegPop-C"),
        ("size", RESIZED),
    ),

    "finite-region-popup-redrawn": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-popup-redrawn-drawn": (
        ("wait-printable", b"UI-POP-REDRAW-2J"),
        ("visible", b"RegPop-A"),
        ("absent", b"RegPop-C"),
        ("send", b"\x1bOB"),
    ),

    "finite-region-raw": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-raw-drawn": (
        ("wait-printable", b"UI-RAW-FIELD-3K"),
        ("visible", b"\\u{9}"),
        ("visible", b"\\u{378}"),
        ("absent", "\u0378".encode("utf-8")),
        ("send", b"\x1bOH"),
    ),

    "finite-region-raw-redrawn": (
        ("begin-frame",),
        ("send", b"g"),
    ),

    "finite-region-raw-redrawn-drawn": (
        ("wait-printable", b"UI-RAW-REDRAW-4L"),
        ("visible", b"\\u{9}"),
        ("visible", b"\\u{378}"),
        ("send", b"\x1bOF"),
    ),

    "finite-region-closed": _restored_step(),
}
UI_STAGES = tuple(UI_SCRIPT)

# The same stage/session infrastructure drives the actual reusable desktop.
# Pointer coordinates are SGR one-based cells, never synthetic guest records.
DESKTOP_SCRIPT = {
    "desktop-horizontal": (("wait", b"DESK-horizontal-7Q"), ("drag-profile",), ("send", b"\x1b[17~")),
    "desktop-vertical": (("wait", b"DESK-vertical-7Q"), ("send", b"\x1b[<0;2;3M")),
    "desktop-tab-release": (("wait", b"DESK-tab-release-7Q"), ("send", b"\x1b[<0;2;3m")),
    "desktop-tiles": (("wait", b"DESK-tiles-7Q"), ("send", ESCAPE)),
    "desktop-menu": (("wait", b"Run"), ("wait", b"DESK-menu-7Q"), ("send", ENTER)),
    "desktop-cascade": (("wait", b"DESK-cascade-7Q"), ("send", b"\x1bOQ")),
    "desktop-wheel": (("wait", b"DESK-wheel-7Q"), ("send", b"\x1b[<65;10;6M")),
    "desktop-thumb": (("visible", b"Line 4"), ("wait", b"DESK-thumb-7Q"), ("send", b"\x1b[<0;80;5M")),
    "desktop-drag": (("wait", b"DESK-drag-7Q"), ("drag-profile",), ("send", b"\x1b[<32;80;11M")),
    "desktop-drag-release": (("wait", b"DESK-drag-release-7Q"), ("send", b"\x1b[<0;80;11m")),
    "desktop-focus": (("wait", b"DESK-focus-7Q"), ("send", b"\x1bOF")),
    "desktop-tab": (("wait", b"DESK-tab-7Q"), ("send", b"\t")),
    "desktop-overlay": (("wait", b"DESK-overlay-7Q"), ("size", (2, 12))),
    "desktop-hidden-enter": (("wait", UI_WARNING), ("send", ENTER)),
    "desktop-hidden-f2": (("wait", UI_WARNING), ("send", b"\x1bOQ")),
    "desktop-hidden-f6": (("wait", UI_WARNING), ("send", b"\x1b[17~")),
    "desktop-hidden-mouse": (("wait", UI_WARNING), ("send", b"\x1b[<0;1;1M")),
    "desktop-visible-cancel": (("wait", b"Esc Cancel"), ("send", ESCAPE)),
    "desktop-shrink": (("wait", UI_WARNING), ("size", (1, 4))),
    "desktop-no-cancel": (("wait-printable", b"! Te"), ("send", ESCAPE)),
    "desktop-tiny": (("wait-printable", b"! Te"), ("size", (1, 2))),
    "desktop-restore": (("size", INITIAL_SIZE),),
    "desktop-restored": (("wait", b"DESK-restored-7Q"), ("send", ENTER)),
    "desktop-capture": (("wait", b"DESK-capture-7Q"), ("send", b"\x1b[<0;6;3M")),
    "desktop-capture-resize": (("wait", b"DESK-capture-resize-7Q"), ("size", (20, 70))),
    "desktop-late": (("wait", b"DESK-late-7Q"), ("send", b"\x1b[<0;68;3m")),
    "desktop-normal-close": (("wait", b"DESK-normal-close-7Q"), ("send", b"g")),
    "desktop-normal-closed": _restored_step(),
    # The default modern presentation of a fresh desktop. Each stage only
    # accepts renditions emitted after the preceding stage's marker, by the
    # forced full redraw that publishes the stage's own status marker.
    "desktop-modern": (("wait", b"DESK-modern-7Q"),
                       ("styled", b"DESK-modern-7Q", (WHITE, BLUE, False)),
                       ("styled", b"File", (WHITE, BLUE, False)),
                       ("styled", b"Modern", (WHITE, BLUE, False)),
                       ("absent", b"*Modern"),
                       ("styled", b"Alpha", (WHITE, BLACK, False)),
                       ("styled", b"^", (BLUE, BLACK, False)),
                       ("send", b"\x1b[17~")),
    "desktop-modern-windows": (("wait", b"DESK-modern-windows-7Q"),
                               ("styled", b"Alpha", (WHITE, BLUE, False)),
                               ("absent", b"*Alpha"),
                               ("styled", b"Modern", (WHITE, BLACK, False)),
                               ("send", b"\x1b[17~")),
    "desktop-modern-overlay": (("wait", b"DESK-modern-overlay-7Q"),
                               ("styled", b"Esc Cancel", (CYAN, DEFAULT_COLOR, False)),
                               ("styled", b"DESK-modal-7Q", (DEFAULT_COLOR, DEFAULT_COLOR, False)),
                               ("send", ESCAPE)),
    # The vertical tab separator of the same modern session at 24x80: the
    # workspace is rows 1..22 and the default list is min(30, 80 // 3) = 26
    # columns, so the separator is column 25 (SGR 26). Members are Alpha
    # (row 1, SGR 2) and the active Modern editor (row 2, SGR 3). Widths are
    # witnessed by the fixture through what a click at a fixed column hits.
    "desktop-modern-splitter-size": (
        ("wait", b"DESK-modern-splitter-size-7Q"),
        ("size", INITIAL_SIZE)),
    "desktop-modern-splitter": (("wait", b"DESK-modern-splitter-7Q"),
                                ("styled", "│".encode("utf-8"), (WHITE, BLACK, False)),
                                ("absent-styled", b"+", (WHITE, BLACK, True)),
                                ("send", b"\x1b[<0;26;12M")),
    # The pressed separator is marked by "+" before any movement.
    "desktop-modern-splitter-press": (("wait", b"DESK-modern-splitter-press-7Q"),
                                      ("styled", b"+", (WHITE, BLACK, True)),
                                      ("send", b"\x1b[<32;36;12M")),
    "desktop-modern-splitter-drag": (("wait", b"DESK-modern-splitter-drag-7Q"),
                                     ("styled", b"+", (WHITE, BLACK, True)),
                                     ("send", b"\x1b[<0;36;12m")),
    # Confirmed 36 columns: column 30 of Alpha's row is now its tab.
    "desktop-modern-splitter-wide": (("wait", b"DESK-modern-splitter-wide-7Q"),
                                     ("styled", "│".encode("utf-8"), (WHITE, BLACK, False)),
                                     ("absent-styled", b"+", (WHITE, BLACK, True)),
                                     ("send", b"\x1b[<0;31;2M")),
    "desktop-modern-splitter-tab": (("wait", b"DESK-modern-splitter-tab-7Q"),
                                    ("send", b"\x1b[<0;31;2m")),
    "desktop-modern-splitter-shrink": (("wait", b"DESK-modern-splitter-shrink-7Q"),
                                       ("size", (24, 32))),
    # At 32 columns the preference is temporarily limited by Alpha's content.
    "desktop-modern-splitter-narrow": (("wait", b"DESK-modern-splitter-narrow-7Q"),
                                       ("styled", "│".encode("utf-8"), (WHITE, BLACK, False)),
                                       ("size", INITIAL_SIZE)),
    # Restored 80 columns recover the confirmed 36: column 30 of Modern's
    # row is its tab again.
    "desktop-modern-splitter-restored": (("wait", b"DESK-modern-splitter-restored-7Q"),
                                         ("send", b"\x1b[<0;31;3M")),
    "desktop-modern-splitter-reactivate": (("wait", b"DESK-modern-splitter-reactivate-7Q"),
                                           ("send", b"\x1b[<0;31;3m")),
    # Keyboard adjustment started by beginResize: Left, Home, Enter.
    "desktop-modern-splitter-keys": (("wait", b"DESK-modern-splitter-keys-7Q"),
                                     ("styled", b"+", (WHITE, BLACK, True)),
                                     ("send", b"\x1bOD")),
    "desktop-modern-splitter-home": (("wait", b"DESK-modern-splitter-home-7Q"),
                                     ("send", b"\x1bOH")),
    "desktop-modern-splitter-confirm": (("wait", b"DESK-modern-splitter-confirm-7Q"),
                                        ("send", ENTER)),
    # Confirmed 10 columns: column 11 of Alpha's row is editor content.
    "desktop-modern-splitter-narrowed": (("wait", b"DESK-modern-splitter-narrowed-7Q"),
                                         ("absent-styled", b"+", (WHITE, BLACK, True)),
                                         ("send", b"\x1b[<0;12;2M")),
    "desktop-modern-splitter-content": (("wait", b"DESK-modern-splitter-content-7Q"),
                                        ("send", b"\x1b[<0;12;2m")),
    # A second keyboard adjustment moves to 11 and Escape cancels it.
    "desktop-modern-splitter-adjust": (("wait", b"DESK-modern-splitter-adjust-7Q"),
                                       ("styled", b"+", (WHITE, BLACK, True)),
                                       ("send", b"\x1bOC")),
    "desktop-modern-splitter-escape": (("wait", b"DESK-modern-splitter-escape-7Q"),
                                       ("styled", b"+", (WHITE, BLACK, True)),
                                       ("send", ESCAPE)),
    # The confirmed 10 columns remain: column 10 is editor content (wheel is
    # consumed there), whereas the cancelled 11 would make it the separator.
    "desktop-modern-splitter-cancelled": (("wait", b"DESK-modern-splitter-cancelled-7Q"),
                                          ("styled", "│".encode("utf-8"), (WHITE, BLACK, False)),
                                          ("absent-styled", b"+", (WHITE, BLACK, True)),
                                          ("send", b"\x1b[<65;11;2M")),
    "desktop-modern-closed": _restored_step(),
    "desktop-error": (("wait", b"DESK-error-7Q"), ("drag-profile",), ("send", ENTER)),
    "desktop-error-closed": _restored_step(),
}


# The reusable-widget scenarios use the existing observation,
# event, resize and restoration machinery. Each frame has a
# physical output witness after a fresh before-frame offset.

def _widget_pointer(column: int, row: int, event: str) -> bytes:
    """Encode a physical SGR event from zero-based logical cells."""
    codes = {
        "press": (0, "M"),
        "release": (0, "m"),
        "drag": (32, "M"),
        "wheel-down": (65, "M"),
    }

    code, suffix = codes[event]

    return f"\x1b[<{code};{column + 1};{row + 1}{suffix}".encode(
        "ascii"
    )


def _desktop_widget_script() -> dict:
    script = {}

    def frame(name, witnesses, event, *, absent=(), resize=None,
              drag_profile=False, glyph_checks=()):
        before = "desktop-choice-before-" + name
        after = "desktop-choice-after-" + name

        assert before not in script
        assert after not in script

        script[before] = (
            ("begin-frame",),
            ("send", b"g"),
        )

        steps = []

        for witness in witnesses:
            steps.append(("visible", witness))

        for check in glyph_checks:
            steps.append(("glyph-choice", *check))

        for witness in absent:
            steps.append(("absent", witness))

        if drag_profile:
            steps.append(("drag-profile",))

        if resize is not None:
            assert event is None
            steps.append(("size", resize))
        else:
            assert event is not None
            steps.append(("send", event))

        script[after] = tuple(steps)

    def point(column, row, event):
        return _widget_pointer(column, row, event)

    def press(column, row):
        return point(column, row, "press")

    def release(column, row):
        return point(column, row, "release")

    down = b"\x1bOB"
    up = b"\x1bOA"
    end = b"\x1bOF"
    f6 = b"\x1b[17~"

    # ListBox: contained Desktop 8x40, first item at row 2.
    # Row B is disabled, C and D are independent enabled records.

    frame("list-disabled-press", (b"RowA", b"RowB"),
          press(3, 3), drag_profile=True)

    frame("list-disabled-release", (b"RowB",),
          release(3, 3))

    frame("list-mismatch-press", (b"RowC",),
          press(3, 4))

    frame("list-mismatch-release", (b"RowD",),
          release(3, 5))

    frame("list-choose-press", (b"RowC",),
          press(3, 4))

    frame("list-choose-release", (b"RowC",),
          release(3, 4))

    frame("list-late-release", (b"RowC",),
          release(3, 4))

    frame("list-activate", (b"RowC",), ENTER)

    frame("list-wheel", (b"RowA",),
          point(3, 3, "wheel-down"))

    frame("list-hidden-enter", (b"RowD",),
          ENTER, absent=(b"RowA",))

    frame("list-reveal", (b"RowD",),
          down, absent=(b"RowA",))

    frame("list-revealed-enter", (b"RowC",), ENTER)

    # Existing shared scrollbar geometry: physical track
    # at column 38, thumb moves from row 3 to row 5.

    frame("list-thumb-press", (b"RowA",),
          press(38, 3))

    frame("list-thumb-drag", (b"RowA",),
          point(38, 5, "drag"))

    frame("list-thumb-release", (b"RowH",),
          release(38, 5), absent=(b"RowA",))

    frame("list-thumb-hidden-enter", (b"RowH",),
          ENTER, absent=(b"RowA",))

    # ComboBox: contained Desktop 12x40. Face row 1,
    # popup item B row 4, other tab at column 20.

    frame("combo-open-press", (b"PopA",),
          press(3, 1), absent=(b"PopC",))

    frame("combo-open-release", (b"PopA",),
          release(3, 1))

    frame("combo-row-press", (b"PopB", b"PopC"),
          press(3, 4))

    frame("combo-row-release", (b"PopB", b"PopC"),
          release(3, 4))

    frame("combo-open", (b"PopB",),
          ENTER, absent=(b"PopC",))

    frame("combo-preview", (b"PopC",), down)

    frame("combo-outside-press", (b"PopC", b"Other"),
          press(20, 0))

    frame("combo-outside-release", (b"PopB",),
          release(20, 0), absent=(b"PopC",))

    frame("combo-closed-down", (b"PopB",), down)

    frame("combo-resize-open", (b"PopC",), ENTER)

    frame("combo-resize", (b"PopA", b"PopC"),
          None, resize=(20, 70))

    frame("combo-resize-redrawn", (b"PopC",),
          up, absent=(b"PopA", b"PopB"))

    frame("combo-restore-size", (b"PopB",),
          None, resize=INITIAL_SIZE)

    frame("combo-stale-open", (b"PopB",), ENTER)

    frame("combo-stale-press", (b"PopA", b"PopC"),
          press(20, 0))

    frame("combo-stale-release", (b"NewA",),
          release(20, 0), absent=(b"PopC", b"NewB"))

    frame("combo-replacement-down", (b"NewA",), down)

    # RadioGroup: the disabled second option is row 2.
    # The third option is row 3.

    frame("radio-disabled-press", (b"RadB",),
          press(5, 2))

    frame("radio-disabled-release", (b"RadB",),
          release(5, 2))

    frame("radio-choose-press", (b"RadC",),
          press(5, 3))

    frame("radio-choose-release", (b"RadC",),
          release(5, 3))

    frame("radio-repeat-press", (b"RadC",),
          press(5, 3))

    frame("radio-repeat-release", (b"RadC",),
          release(5, 3))

    script["desktop-choice-finite-closed"] = _restored_step()

    # FileChooser uses the ratified natural geometry at 24x80:
    # first content row 3 and first Files data row 6 in both
    # appearances. Column 14 lies in the Up face of both: plain content
    # starts at column 12, modern content (with its right inset) at 11.

    for appearance in ("plain", "modern"):
        prefix = "chooser-" + appearance + "-"

        def chooser_frame(name, witnesses, event, **options):
            frame(prefix + name, witnesses, event, **options)

        chooser_frame(
            "root-up-press",
            (b"Location:", b"docs/", b"Name", b"Cancel",
             b"\\u{3a}"),
            press(14, 3), drag_profile=True)

        chooser_frame(
            "root-up-release", (b"docs/",),
            release(14, 3))

        chooser_frame(
            "root-name", (b"Name",), b"X")

        chooser_frame(
            "directory-press", (b"docs/",),
            press(14, 6))

        chooser_frame(
            "directory-release", (b"docs/",),
            release(14, 6))

        chooser_frame(
            "directory-enter", (b"docs/",), ENTER)

        chooser_frame(
            "unicode-name", (b"paper", b"Name"),
            "界".encode("utf-8"))

        chooser_frame(
            "unicode-accept", ("界".encode("utf-8"),),
            ENTER)

        chooser_frame(
            "parent-press", (b"paper",),
            press(14, 3))

        chooser_frame(
            "parent-release", (b"paper",),
            release(14, 3))

        chooser_frame(
            "stale-row-press", (b"docs/",),
            press(14, 6))

        chooser_frame(
            "stale-row-release", (b"fresh",),
            release(14, 6))

        chooser_frame(
            "replacement-name", (b"fresh", b"Name"),
            b"X")

        chooser_frame(
            "file-press", (b"fresh",),
            press(14, 6))

        chooser_frame(
            "file-release", (b"fresh",),
            release(14, 6))

        chooser_frame(
            "file-enter", (b"fresh",), ENTER)

        chooser_frame(
            "resize-arm", (b"fresh",),
            press(14, 6))

        chooser_frame(
            "resize", (b"fresh",),
            None, resize=(8, 24))

        chooser_frame(
            "hidden-enter", (b"Terminal",), ENTER)

        chooser_frame(
            "hidden-f6", (b"Terminal",), f6)

        chooser_frame(
            "hidden-press", (b"Terminal",),
            press(0, 0))

        chooser_frame(
            "hidden-release", (b"Terminal",),
            release(0, 0))

        chooser_frame(
            "warning-cancel", (b"Esc Cancel",), ESCAPE)

        chooser_frame(
            "restore-size", (b"Terminal",),
            None, resize=INITIAL_SIZE)

        chooser_frame(
            "resize-late-release", (b"fresh", b"Name"),
            release(14, 6))

        chooser_frame(
            "normal-cancel", (b"fresh", b"Name"),
            ESCAPE)

        chooser_frame(
            "save-invalid", (b"Save As", b"unavailable"),
            ENTER)

        chooser_frame(
            "save-diagnostic", (b"portable relative path",),
            end)

        chooser_frame(
            "save-accept", (b"Empty", b"draft"),
            ENTER)

        chooser_frame(
            "save-cancel", (b"draft",), ESCAPE)

        script[
            "desktop-choice-chooser-" + appearance + "-closed"
        ] = _restored_step()


    # Real modern chrome: public Screen measurement chooses
    # a whole glyph family. The physical witnesses then
    # require the expected glyph with its exact rendition.

    gate = b"PTY-AP-GATE-9Z"

    normal = (WHITE, BLUE, False)
    pressed = (BLACK, CYAN, False)

    def chrome_family(modern, ascii_form, style):
        return (
            b"GLY-WINDOW",
            tuple(value.encode("utf-8") for value in modern),
            tuple(value.encode("ascii") for value in ascii_form),
            style,
        )

    restore_normal = chrome_family("▣×", "vx", normal)
    maximize_normal = chrome_family("□×", "^x", normal)

    restore_pressed = (
        chrome_family("▣", "v", pressed),
        chrome_family("×", "x", normal),
    )

    close_pressed = (
        chrome_family("□", "^", normal),
        chrome_family("×", "x", pressed),
    )

    maximize_pressed = (
        chrome_family("□", "^", pressed),
        chrome_family("×", "x", normal),
    )

    grip_family = (
        b"GLY-GRIP",
        ("◢".encode("utf-8"),),
        (b"+",),
        (WHITE, BLUE, False),
    )

    grip_pressed = (*grip_family[:3], pressed)

    def appearance_frame(
        name, witnesses, event, *,
        families=(), absent=(), drag_profile=False,
    ):
        frame(
            "appearance-" + name,
            (gate, b"END-AP-9Z", *witnesses),
            event,
            glyph_checks=families,
            absent=absent,
            drag_profile=drag_profile,
        )

    appearance_frame(
        "restore-press", (b"Document",),
        press(34, 0),
        families=(restore_normal,),
        absent=(b"*Document", "◢".encode("utf-8")),
        drag_profile=True,
    )

    appearance_frame(
        "restore-release", (b"Document",),
        release(34, 0),
        families=restore_pressed,
    )

    appearance_frame(
        "close-press", (b"Document",),
        press(37, 0),
        families=(maximize_normal, grip_family),
    )

    appearance_frame(
        "close-mismatch", (b"Document",),
        release(5, 5),
        families=close_pressed,
    )

    appearance_frame(
        "close-again", (b"Document",),
        press(37, 0),
        families=(maximize_normal,),
    )

    appearance_frame(
        "close-release", (b"Document",),
        release(37, 0),
        families=close_pressed,
    )

    appearance_frame(
        "grip-press", (b"Original",),
        press(38, 10),
        families=(grip_family,),
    )

    appearance_frame(
        "grip-drag", (b"Original",),
        point(34, 8, "drag"),
        families=(grip_pressed,),
    )

    appearance_frame(
        "grip-release", (b"Original",),
        release(34, 8),
        families=(grip_pressed,),
    )

    appearance_frame(
        "resized-close-press", (b"Document",),
        press(33, 0),
        families=(maximize_normal, grip_family),
    )

    appearance_frame(
        "resized-close-release", (b"Document",),
        release(33, 0),
        families=close_pressed,
    )

    appearance_frame(
        "maximize-press", (b"Document",),
        press(30, 0),
        families=(maximize_normal,),
    )

    appearance_frame(
        "maximize-release", (b"Document",),
        release(30, 0),
        families=maximize_pressed,
    )

    appearance_frame(
        "maximized", (b"Document",), b"g",
        families=(restore_normal,),
        absent=("◢".encode("utf-8"),),
    )

    combo_family = (
        b"GLY-COMBO",
        ("▼".encode("utf-8"),),
        (b"v",),
        None,
    )

    radio_family = (
        b"GLY-RADIO",
        ("○".encode("utf-8"), "●".encode("utf-8")),
        (b"( )", b"(*)"),
        None,
    )

    appearance_frame(
        "choice-glyphs",
        (b"PickA", b"ModeA", b"ModeB"),
        b"g",
        families=(combo_family, radio_family),
    )

    # Physical EditorView scrollbar input. Exact row
    # coordinates are witnessed independently by the
    # resulting visible document substring.

    appearance_frame(
        "editor-thumb-press",
        (b"abcdef", b"RowF", b"Ln 1 Col 1"),
        press(14, 7),
    )

    appearance_frame(
        "editor-thumb-drag",
        (b"abcdef", b"Ln 1 Col 1"),
        point(16, 7, "drag"),
    )

    appearance_frame(
        "editor-thumb-release",
        (b"klmnop", b"Ln 1 Col 1"),
        release(16, 7),
        absent=(b"abcdef",),
    )

    appearance_frame(
        "editor-home",
        (b"klmnop", b"Ln 1 Col 1"),
        b"\x1bOH",
        absent=(b"abcdef",),
    )

    appearance_frame(
        "editor-compact-press",
        (b"abcdef", b"L1:C1"),
        press(11, 7),
    )

    appearance_frame(
        "editor-compact-release",
        (b"bcdefg", b"L1:C1"),
        release(11, 7),
    )

    appearance_frame(
        "editor-hidden-end",
        (b"L1:C1",),
        b"\x1bOF",
    )

    appearance_frame(
        "editor-hidden-home",
        (b"stuvwxyz", b"L1:C1"),
        b"\x1bOH",
        absent=(b"abcdef",),
    )

    appearance_frame(
        "editor-minimum",
        (b"~",),
        b"g",
    )

    script["desktop-choice-appearance-closed"] = _restored_step()

    return script


DESKTOP_WIDGET_SCRIPT = _desktop_widget_script()

DESKTOP_SCRIPT.update(DESKTOP_WIDGET_SCRIPT)


def run_desktop(launcher: list[str], program: Path, cwd: Path, env: dict[str, str],
                timeout: float = 240) -> Result:
    """Reuse the existing PTY runner for desktop input, modal safety and cleanup."""
    return run_ui(launcher, program, cwd, env, timeout, script=DESKTOP_SCRIPT,
                  marker="TERMINAL-DESKTOP-PASS")


# Generated decoration glyphs of the modern families, as UTF-8.
UI_BOX_GLYPHS = tuple(glyph.encode("utf-8") for glyph in "┌┐└┘─│")
UI_BAR_GLYPHS = tuple(glyph.encode("utf-8") for glyph in "█░")


def decoration_problems(segment: bytes) -> list[str]:
    """Check decoration families in the printable stream text of one frame.

    ``segment`` is printable text emitted since the frame's mark, as produced
    by ``rendition_bytes``: control sequences (cursor motion, SGR, REP) are
    removed, so it is stream evidence, not a reconstructed terminal image.
    The acceptance program draws ``UI-BOX-UNICODE-4H`` or ``UI-BOX-PLAIN-9N``
    (and the BAR equivalents) from the real Screen's representability; each
    family is checked independently against its announcement, and the
    explicit plain presentation must show its ASCII border and bar.
    """
    problems = []
    families = ((b"BOX", UI_BOX_GLYPHS), (b"BAR", UI_BAR_GLYPHS))
    for name, glyphs in families:
        unicode = b"UI-" + name + b"-UNICODE-"
        plain = b"UI-" + name + b"-PLAIN-"
        if unicode in segment and plain in segment:
            problems.append(f"both {name.decode()} family markers were drawn")
        elif unicode in segment:
            missing = [glyph for glyph in glyphs if glyph not in segment]
            if missing:
                problems.append(f"modern {name.decode()} decoration missing {missing!r}")
        elif plain in segment:
            present = [glyph for glyph in glyphs if glyph in segment]
            if present:
                problems.append(f"refused {name.decode()} decoration still drew {present!r}")
            if name == b"BOX" and not (b"+" in segment and b"|" in segment):
                problems.append("refused modern BOX family did not draw the ASCII border")
        else:
            problems.append(f"no {name.decode()} family marker was drawn")
    # The explicit plain Panel and ProgressBar: ASCII border, title, fill and
    # empty. Blank cells may be skipped by cursor motion, so no evidence
    # depends on emitted spaces.
    for evidence in (b"UI-PLAIN-PANEL-5W", b"+", b"|", b"[=", b"=-", b"-]", b"50%"):
        if evidence not in segment:
            problems.append(f"explicit plain decoration {evidence!r} was not drawn")
    return problems
# A lone Escape must resolve before any following byte arrives.
UI_ESCAPE_SETTLE = 0.6


class UiStepFailure(Exception):
    """A UI scenario step whose required observation never happened."""


class _UiSession(_Session):
    """Observation-gated keyboard driver of the std:ui acceptance program."""

    def __init__(self, result: Result, timeout: float, *, script: dict | None = None,
                 marker: str = UI_PASS_MARKER) -> None:
        super().__init__(result, timeout, marker=marker)
        self.script = UI_SCRIPT if script is None else script
        self.offset = 0
        # Raw output offset from which decoded-cell checks of a stage start.
        self.mark = 0
        self.frame_complete = False
        self._decoded_screen = None
        self._decoded_data = None

    def decoded_stream(self):
        """Reuse decoding until another physical byte changes the snapshot."""
        screen = self.result.screen
        if self._decoded_screen is not screen:
            self._decoded_data = rendition_bytes(screen)
            self._decoded_screen = screen
        return self._decoded_data

    def drain_frame(self) -> None:
        """The guest has completed present and waits for its next event.

        Drain queued PTY output before examining positive or negative evidence.
        The separate stdout stage cannot itself prove the master is drained.
        """
        while True:
            before = len(self.result.screen)
            self.pump(0)
            if len(self.result.screen) == before:
                self.frame_complete = True
                return
            if self.expired():
                self.problem("timed out draining completed UI frame")
                raise UiStepFailure("frame drain")

    def decoded_since(self) -> tuple[bytes, list[tuple[Color, Color, bool]]]:
        """Printable stream text and its SGR renditions emitted since the mark.

        This is emission evidence only: cursor motion and overwrites are not
        replayed, so it is not the final terminal image. Output emitted before
        the mark (earlier frames and stages) never satisfies a check.
        """
        text, styles, offsets = self.decoded_stream()
        start = bisect_left(offsets, self.mark)
        return text[start:], styles[start:]

    def styled(self, marker: bytes, rendition: tuple[Color, Color, bool] | None) -> None:
        """Block until marker is emitted with exactly (foreground, background, reverse).

        The marker may be split across output operations: controls between
        its fragments are ignored by ``rendition_bytes``.
        """
        while True:
            text, styles = self.decoded_since()
            found = text.find(marker)
            while found >= 0:
                if rendition is None or all(style == rendition for style in styles[found:found + len(marker)]):
                    return
                found = text.find(marker, found + 1)
            if self.frame_complete or self.expired() or self.exited():
                self.problem(f"marker {marker!r} never appeared with rendition {rendition}")
                raise UiStepFailure(marker)
            self.pump(0.1)

    def wait_for(self, marker: bytes, *, printable: bool = False) -> None:
        """Observe a fresh marker, optionally across terminal control sequences."""
        while True:
            if printable:
                text, _, offsets = self.decoded_stream()
                start = bisect_left(offsets, self.offset)
                found = text.find(marker, start)
                if found >= 0:
                    self.offset = offsets[found + len(marker) - 1] + 1
                    return
            else:
                found = self.result.screen.find(marker, self.offset)
                if found >= 0:
                    self.offset = found + len(marker)
                    return
            if self.frame_complete or self.expired() or self.exited():
                self.problem(f"marker {marker!r} never appeared")
                raise UiStepFailure(marker)
            self.pump(0.1)

    def editor_projection(self) -> None:
        """Observe complete narrow/wide selection and the unsupported caret glyph."""
        start = self.editor_start
        while True:
            text, styles, offsets = rendition_bytes(self.result.screen)
            missing = []
            for glyph in (b"A", "界".encode("utf-8"), b"?"):
                witnessed = False
                position = 0
                while True:
                    position = text.find(glyph, position)
                    if position < 0:
                        break
                    end = position + len(glyph)
                    if offsets[position] >= start and all(style[2] for style in styles[position:end]):
                        witnessed = True
                        break
                    position += 1
                if not witnessed:
                    missing.append(glyph)
            if not missing:
                break
            if self.expired() or self.exited():
                for glyph in missing:
                    self.problem(f"editor projection missing reverse glyph {glyph!r}")
                return
            self.pump(0.1)
        if "\u0378".encode("utf-8") in self.result.screen[start:]:
            self.problem("editor emitted unsupported document scalar instead of projection")

    def stage(self, name: str) -> None:
        if name == "editor-before":
            self.pump(0)
            self.editor_start = len(self.result.screen)
        self.mark = self.offset
        self.frame_complete = False
        steps = self.script.get(name)
        if steps is None:
            self.problem("unexpected stage " + name)
            raise UiStepFailure(name)
        if name.startswith(("desktop-choice-after-", "desktop-colors-after-")):
            # These controlled xterm profiles force a complete redraw.
            # The clear separates it from acquisition output. Screen
            # reestablishes and flushes drag reporting after refresh.
            # Observe both physical boundaries before inspecting the
            # frame; stdout completion alone cannot prove PTY delivery.
            frame_offset = self.offset
            self.wait_for(b"\x1b[2J")
            self.wait_for(b"\x1b[?1002h")
            self.offset = frame_offset
            self.frame_complete = True
        elif name.startswith("finite-region-") and name.endswith("-drawn"):
            # Regional fixtures have no drag reporting. Their own
            # physical marker is drawn below the tested content.
            first = steps[0]
            if first[0] != "wait-printable":
                self.problem("missing regional frame marker")
                raise UiStepFailure(name)
            self.wait_for(first[1], printable=True)
            self.drain_frame()
            steps = steps[1:]
        for step in steps:
            kind = step[0]
            if kind == "wait":
                self.wait_for(step[1])
                if name == "editor-draw":
                    self.editor_projection()
            elif kind == "wait-printable":
                self.wait_for(step[1], printable=True)
            elif kind == "send":
                self.send(step[1])
                self.settle(UI_ESCAPE_SETTLE if step[1] == ESCAPE else 0.05)
            elif kind == "size":
                # Only output produced after the resize can witness it.
                self.pump(0)
                self.offset = len(self.result.screen)
                set_size(self.master, *step[1])
            elif kind == "settle":
                self.settle(step[1])
            elif kind == "begin-frame":
                self.pump(0)
                self.offset = len(self.result.screen)
                self.mark = self.offset
            elif kind == "mark":
                # Only cells published after this point satisfy later checks.
                self.pump(0)
                self.mark = len(self.result.screen)
            elif kind == "styled":
                self.styled(step[1], step[2])
            elif kind == "visible":
                self.styled(step[1], None)
            elif kind == "absent":
                text, _ = self.decoded_since()
                if step[1] in text:
                    self.problem(f"{step[1]!r} was published by {name}")
            elif kind == "absent-styled":
                text, styles = self.decoded_since()
                marker, rendition = step[1], step[2]
                found = text.find(marker)
                while found >= 0:
                    if all(style == rendition for style in
                           styles[found:found + len(marker)]):
                        self.problem(
                            f"{marker!r} with rendition {rendition} "
                            f"was published by {name}")
                        break
                    found = text.find(marker, found + 1)
            elif kind == "glyph-choice":
                # A fixture-owned marker records an independent
                # public Screen.textWidth probe. The rendering
                # must exhibit the selected complete family.
                prefix, modern, ascii_form, rendition = step[1:]

                text, _ = self.decoded_since()

                unicode_marker = prefix + b"-U"
                ascii_marker = prefix + b"-A"

                if (unicode_marker in text) == (ascii_marker in text):
                    self.problem(
                        f"missing or ambiguous glyph admission {prefix!r}"
                    )
                    raise UiStepFailure(prefix)

                admitted = unicode_marker in text
                expected = modern if admitted else ascii_form

                for glyph in expected:
                    self.styled(glyph, rendition)

                if not admitted:
                    text, _ = self.decoded_since()

                    for glyph in modern:
                        if glyph in text:
                            self.problem(
                                f"refused glyph {glyph!r} in {name}"
                            )
                            raise UiStepFailure(glyph)
            elif kind == "family":
                text, _ = self.decoded_since()
                for problem in decoration_problems(text):
                    self.problem(problem)
            elif kind == "drag-profile":
                self.pump(0)
                if mouse_modes(self.result.screen) != (1002, True):
                    self.problem(f"drag profile not effective after desktop redraw at {name}")
                entered = max(self.result.screen.rfind(ALTERNATE_SCREEN_ENTER), 0)
                if mouse_disabled(self.result.screen[entered:]):
                    self.problem(f"desktop presentation disabled mouse reporting at {name}")
                if forbidden_modes(self.result.screen):
                    self.problem(f"unselected mouse modes at {name}")
            elif kind == "restored":
                after = attributes(self.slave)
                if not restored(self.before, after):
                    self.problem(f"terminal attributes not restored at {name}: {self.before} -> {after}")
                if name.startswith("desktop-"):
                    self.pump(0)
                    if mouse_modes(self.result.screen) != (None, False):
                        self.problem(f"desktop mouse reporting still enabled at {name}")
                    entered = self.result.screen.rfind(ALTERNATE_SCREEN_ENTER)
                    left = self.result.screen.rfind(ALTERNATE_SCREEN_EXIT)
                    if entered < 0 or left <= entered:
                        self.problem(f"desktop alternate screen not restored at {name}")
                self.acknowledge(b"restored\n")
            else:
                raise ValueError("unknown UI step " + kind)


def run_ui(launcher: list[str], program: Path, cwd: Path, env: dict[str, str],
           timeout: float = 240, *, script: dict | None = None,
           marker: str = UI_PASS_MARKER, term: str | None = None) -> Result:
    """Run the real std:ui acceptance program under an isolated controlling pseudoterminal."""
    result = Result()
    session = _UiSession(result, timeout, script=script, marker=marker)
    try:
        command = [*launcher, *grant_options(), str(program)]
        if term is None:
            session.start(command, cwd, env)
        else:
            session.start(command, cwd, env, term)
        session.run()
    except UiStepFailure:
        pass
    except Exception as error:  # noqa: BLE001 - every failure is reported, then cleaned up.
        result.problems.append(f"harness failure: {error!r}")
    finally:
        session.close()
    if b"\x1b" in result.stdout:
        result.problems.append("terminal control output reached standard output")
    if result.returncode != 0:
        result.problems.append(f"exit {result.returncode}")
    if marker not in result.stdout.decode("utf-8", "replace").splitlines():
        result.problems.append("missing " + marker)
    expected = UI_STAGES if script is None else tuple(script)
    if tuple(result.stages) != expected:
        result.problems.append(f"stages {result.stages} != {list(expected)}")
    return result


def run_clipboard(launcher: list[str], program: Path, directory: Path, cwd: Path,
                  env: dict[str, str], request, marker: str, timeout: float) -> Result:
    """Observe the Screen, request its published text, then deliver a key."""
    result = Result()
    session = _Session(result, timeout, marker=marker)
    try:
        session.start([*launcher, *grant_options(), str(program), str(directory)],
                      cwd, env)
        while b"CLIPBOARD-SCREEN-READY" not in rendition_bytes(result.screen)[0]:
            if session.expired() or session.exited():
                raise RuntimeError("Clipboard Screen never presented its ready marker")
            session.pump(0.1)
        # No keyboard event is supplied until the external transfer completes.
        request()
        session.send(b"g")
        session.run()
    except Exception as error:
        result.problems.append(f"Clipboard Screen harness failure: {error!r}")
    finally:
        session.close()
    if session.forced_kill:
        result.problems.append("Clipboard Screen did not exit voluntarily")
    return result


def run_screen(launcher: list[str], program: Path, cwd: Path, env: dict[str, str],
               timeout: float = 180, expected_stages: tuple[str, ...] | None = EXPECTED_STAGES,
               marker: str | None = PASS_MARKER, ignore_winch: bool = False,
               term: str = "xterm-256color") -> Result:
    """Run the real Screen program under an isolated controlling pseudoterminal."""
    result = Result()
    session = _Session(result, timeout, ignore_winch, marker)
    try:
        session.start([*launcher, *grant_options(), str(program)], cwd, env, term)
        session.run()
    except Exception as error:  # noqa: BLE001 - every failure is reported, then cleaned up.
        result.problems.append(f"harness failure: {error!r}")
    finally:
        session.close()
    stdout = result.stdout.decode("utf-8", "replace")
    if b"\x1b" in result.stdout:
        result.problems.append("terminal control output reached standard output")
    if b"HIDDEN-BEFORE-RESIZE" in result.screen:
        result.problems.append("resize published the discarded pending image")
    if b"MOUSE-HIDDEN-6V" in result.screen:
        result.problems.append("mouse input published pending content")
    if session.mouse_close_offset is not None:
        if mouse_enabled(result.screen[session.mouse_close_offset:session.drag_open_offset]):
            result.problems.append("subsequent default acquisition enabled mouse reporting")
    if session.drag_unwind_offset is not None:
        if mouse_enabled(result.screen[session.drag_unwind_offset:]):
            result.problems.append("default acquisition after drag enabled mouse reporting")
    if mouse_modes(result.screen) != (None, False):
        result.problems.append(f"mouse reporting remained enabled: {mouse_modes(result.screen)}")
    if forbidden_modes(result.screen):
        result.problems.append(f"forbidden private modes enabled: {sorted(forbidden_modes(result.screen))}")
    if result.returncode != 0:
        result.problems.append(f"exit {result.returncode}")
    if term == "vt100" and mouse_enabled(result.screen):
        result.problems.append("unsupported acquisition enabled mouse reporting")
    if marker is not None and marker not in stdout.splitlines():
        result.problems.append("missing " + marker)
    if expected_stages is not None and tuple(result.stages) != expected_stages:
        result.problems.append(f"stages {result.stages} != {list(expected_stages)}")
    return result


# Extended Screen colors (terminal-screen-colors.protos): one program, run
# once per terminfo profile. Each presentation is granted after its output
# offset is recorded; only the SGR state of printable marker bytes after that
# offset satisfies an expectation, so absent markers never pass.
COLOR_PASS_MARKER = "TERMINAL-SCREEN-COLORS-PASS"
COLOR_STAGES = (
    "open", "before colors-declared", "after colors-declared",
    "before colors-forced", "after colors-forced",
    "before colors-cleared", "after colors-cleared", "colors-resize",
    "before colors-resized", "after colors-resized", "closed",
)
COLOR_MARKERS = (b"CLR-A1", b"CLR-B2", b"CLR-C3", b"CLR-D4", b"CLR-E5", b"CLR-F6", b"CLR-G7",
                 b"CLR-H8", b"CLR-I9", b"CLR-J0 SP", b"CLR-K1", "CLR-L2\u754c".encode())
# Frame -> markers and the reference marker whose rendition each must show.
COLOR_FRAMES = {
    "colors-declared": {marker: marker for marker in COLOR_MARKERS},
    "colors-forced": {marker: marker for marker in COLOR_MARKERS},
    "colors-cleared": {b"CLR-M3": b"CLR-B2"},
    "colors-resized": {b"CLR-N4": b"CLR-C3"},
}


def _color_profile(a1, b2, c3, d4, e5, f6, g7, h8, j0, k1) -> dict:
    """Renditions of the reference markers; aliases and wide text share theirs."""
    return {
        b"CLR-A1": a1, b"CLR-B2": b2, b"CLR-C3": c3, b"CLR-D4": d4, b"CLR-E5": e5,
        b"CLR-F6": f6, b"CLR-G7": g7, b"CLR-H8": h8, b"CLR-I9": h8, b"CLR-J0 SP": j0,
        b"CLR-K1": k1, "CLR-L2\u754c".encode(): b2,
    }


_GRAY208, _GRAY38, _GRAY48 = (208, 208, 208), (38, 38, 38), (48, 48, 48)
_AZURE, _NAVY, _SLATE = (0, 135, 255), (17, 34, 51), (51, 65, 85)
# Expected (foreground, background, reverse) per profile, derived from the
# ratified nominal palette, quantization and reserved direct prefixes.
COLOR_PROFILES = {
    # Monochrome: pair zero everywhere, reverse independent.
    "vt100": _color_profile(*([(-1, -1, False)] * 8), (-1, -1, True), (-1, -1, False)),
    # Default-color pairs extend the reported capacity of 64.
    "xterm": _color_profile((7, 0, False), (6, 0, False), (0, 0, False), (0, 4, False),
                            (0, -1, False), (0, -1, False), (-1, 6, False), (1, 4, False),
                            (7, 0, True), (7, -1, False)),
    # With only 32 reported pairs, the late basic combinations fail.
    "xterm-limited": _color_profile(
        (7, -1, False), (6, -1, False), (0, 0, False), (0, 4, False),
        (0, -1, False), (0, -1, False), (-1, 6, False), (1, 4, False),
        (7, -1, True), (7, -1, False)),
    "xterm-16color": _color_profile((7, 0, False), (14, 0, False), (0, 0, False), (0, 12, False),
                                    (0, -1, False), (0, -1, False), (-1, 6, False), (1, 4, False),
                                    (7, 0, True), (7, -1, False)),
    "xterm-256color": _color_profile((252, 235, False), (33, 236, False), (235, 235, False),
                                     (16, 21, False), (16, -1, False), (16, -1, False),
                                     (-1, 238, False), (1, 4, False), (252, 235, True),
                                     (7, -1, False)),
    "xterm-direct": _color_profile((_GRAY208, _GRAY38, False), (_AZURE, _GRAY48, False),
                                   (_NAVY, (32, 40, 48), False), ((0, 1, 1), (0, 0, 255), False),
                                   ((0, 0, 8), -1, False), ((0, 1, 0), -1, False),
                                   (-1, _SLATE, False), (1, 4, False),
                                   (_GRAY208, _GRAY38, True), (7, -1, False)),
    "xterm-direct16": _color_profile((_GRAY208, _GRAY38, False), (_AZURE, _GRAY48, False),
                                     (_NAVY, (32, 40, 48), False), ((0, 1, 1), (0, 0, 255), False),
                                     ((0, 1, 8), -1, False), ((0, 1, 0), -1, False),
                                     (-1, _SLATE, False), (1, 4, False),
                                     (_GRAY208, _GRAY38, True), (7, -1, False)),
    "xterm-direct256": _color_profile((252, 235, False), (33, 236, False),
                                      (_NAVY, (32, 40, 48), False), ((0, 1, 1), (0, 1, 255), False),
                                      ((0, 1, 8), -1, False), ((0, 1, 0), -1, False),
                                      (-1, _SLATE, False), (1, 4, False), (252, 235, True),
                                      (7, -1, False)),
    # 88 colors: not a conventional palette, so only the basic representation.
    "xterm-88color": _color_profile((7, 0, False), (6, 0, False), (0, 0, False), (0, 4, False),
                                    (0, -1, False), (0, -1, False), (-1, 6, False), (1, 4, False),
                                    (7, 0, True), (7, -1, False)),
}

# Both indexed syntaxes must produce exactly the same observed indexes.
COLOR_PROFILES["xterm-256color-colon"] = dict(COLOR_PROFILES["xterm-256color"])

# Scenario names remain stable result identities. The actual TERM values
# belong exclusively to the controlled fixture compiled for the test child.
COLOR_FIXTURE_TERMS = {
    "vt100": "protos-color-mono",
    "xterm": "protos-color-8",
    "xterm-limited": "protos-color-limited",
    "xterm-16color": "protos-color-16",
    "xterm-256color": "protos-color-256",
    "xterm-256color-colon": "protos-color-256-colon",
    "xterm-direct": "protos-color-direct8",
    "xterm-direct16": "protos-color-direct16",
    "xterm-direct256": "protos-color-direct256",
    "xterm-88color": "protos-color-88",
}

COLOR_TERMINFO_SOURCE = (
    Path(__file__).resolve().parent
    / "tests" / "fixtures" / "terminal" / "extended-colors.ti"
)


def prepare_color_terminfo(directory: Path, env: dict[str, str]) -> str | None:
    """Compile the controlled fixture; never change the system database."""
    compiler = shutil.which("tic", path=env.get("PATH"))
    if compiler is None:
        return "terminfo fixture preparation failed: tic is not installed"

    try:
        completed = subprocess.run(
            [compiler, "-x", "-o", str(directory), str(COLOR_TERMINFO_SOURCE)],
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=30,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        return f"terminfo fixture preparation failed: {error}"

    if completed.returncode != 0:
        diagnostics = (
            completed.stdout + b"\n" + completed.stderr
        ).decode("utf-8", "replace")
        return (
            f"terminfo fixture preparation failed: tic exit "
            f"{completed.returncode}\n{diagnostics}"
        )

    return None


class _ColorSession(_Session):
    """Grants each color presentation and checks its observed renditions."""

    def __init__(self, result: Result, timeout: float, expected: dict) -> None:
        super().__init__(result, timeout, marker=COLOR_PASS_MARKER)
        self.expected = expected
        self.marks: dict[str, int] = {}

    def missing(self, frame: str) -> list[bytes]:
        text, styles, offsets = rendition_bytes(self.result.screen)
        absent = []
        for marker, reference in COLOR_FRAMES[frame].items():
            rendition = self.expected[reference]
            start = text.find(marker)
            found = False
            while start >= 0 and not found:
                end = start + len(marker)
                found = (offsets[start] >= self.marks[frame]
                         and all(style == rendition for style in styles[start:end]))
                start = text.find(marker, start + 1)
            if not found:
                absent.append(marker)
        return absent

    def stage(self, name: str) -> None:
        if name.startswith("before "):
            self.pump(0)
            self.marks[name[len("before "):]] = len(self.result.screen)
            self.send(b"g")
        elif name.startswith("after "):
            frame = name[len("after "):]
            while self.missing(frame):
                if self.expired() or self.exited():
                    self.problem(f"presentation {frame} never showed {self.missing(frame)}")
                    break
                self.pump(0.1)
            self.send(b"g")
        elif name == "colors-resize":
            set_size(self.master, *RESIZED)
        elif name == "closed":
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after close: {self.before} -> {after}")
        elif name != "open":
            self.problem("unexpected stage " + name)


def run_screen_colors(launcher: list[str], program: Path, cwd: Path,
                      env: dict[str, str], term: str, timeout: float = 180,
                      *, system_profile: bool = False) -> Result:
    """Observe extended colors under a controlled or explicit system profile.

    Automated acceptance uses reproducible private terminfo entries.
    A system-profile run is separate evidence and is never substituted for
    the controlled matrix.
    """
    result = Result()
    if term not in COLOR_PROFILES:
        raise ValueError("unknown color profile " + term)

    child_env = dict(env)
    selected_term = term

    # Keep temporary data inside the checkout's diagnostic directory.
    scratch = Path(__file__).resolve().parent.parent / "target"
    scratch.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(
            prefix="terminal-colors-", dir=scratch) as temporary:
        if not system_profile:
            database = Path(temporary)
            problem = prepare_color_terminfo(database, child_env)
            if problem is not None:
                result.problems.append(problem)
                return result
            child_env["TERMINFO"] = str(database)
            selected_term = COLOR_FIXTURE_TERMS[term]

        session = _ColorSession(result, timeout, COLOR_PROFILES[term])
        try:
            session.start(
                [*launcher, *grant_options(), str(program)],
                cwd, child_env, selected_term)
            session.run()
        except Exception as error:  # noqa: BLE001
            result.problems.append(f"harness failure: {error!r}")
        finally:
            session.close()

    if b"\x1b" in result.stdout:
        result.problems.append("terminal control output reached standard output")
    if result.returncode != 0:
        result.problems.append(f"exit {result.returncode}")
    if COLOR_PASS_MARKER not in result.stdout.decode("utf-8", "replace").splitlines():
        result.problems.append("missing " + COLOR_PASS_MARKER)
    if tuple(result.stages) != COLOR_STAGES:
        result.problems.append(f"stages {result.stages} != {list(COLOR_STAGES)}")
    return result


# Managed cursor (terminal-managed-cursor.protos): one program, run once per
# controlled terminfo profile compiled from COLOR_TERMINFO_SOURCE. Every frame
# is bracketed and gated like the color frames. Cell checks replay the whole
# stream (ncurses keeps renditions across publications and rewrites only
# changed cells) and read the effective state of unique witness characters.
# These checks prove which requests and renditions reached the terminal, never
# how an emulator draws a shape: that remains manual Konsole acceptance.
CURSOR_PASS_MARKER = "TERMINAL-MANAGED-CURSOR-PASS"

# Witness characters of the guest image and their cells.
CURSOR_WITNESSES = {
    "p": b"p", "q": b"q", "r": b"r", "s": b"s", "t": b"t", "u": b"u", "v": b"v",
    "wide": "界".encode(), "combining": "é".encode(), "w": b"w",
}
# Frame -> (cued witness or None, style or None, force redraw). "eof" cues an
# empty cell (no witness). The first frame records every base rendition.
CURSOR_FRAMES = (
    ("cursor-base", None, None),
    ("cursor-bar", "q", "bar"),
    ("cursor-underline", "q", "barUnderline"),
    ("cursor-move", "r", "barUnderline"),
    ("cursor-colored", "t", "barUnderline"),
    ("cursor-extended", "v", "barUnderline"),
    ("cursor-reverse-cell", "w", "barUnderline"),
    ("cursor-blinking", "t", "blinkingBar"),
    ("cursor-block", "p", "block"),
    ("cursor-combining", "combining", "bar"),
    ("cursor-wide", "wide", "bar"),
    ("cursor-eof", "eof", "bar"),
    ("cursor-hidden", None, None),
    ("cursor-forced", "q", "bar"),
)
CURSOR_SHAPE = {"bar": 6, "barUnderline": 6, "blinkingBar": 5, "block": 2}


class CursorProfile:
    """Independent expectations of one controlled cursor profile."""

    def __init__(self, term: str, *, shapes: bool = True, underline: bool = True,
                 ncv_underline: bool = False, ncv_reverse: bool = False,
                 refused: bool = False, keys: bool = False) -> None:
        self.term, self.shapes, self.underline = term, shapes, underline
        self.ncv_underline, self.ncv_reverse = ncv_underline, ncv_reverse
        self.refused, self.keys = refused, keys


# Logical scenario name -> private fixture TERM and its declared facts.
CURSOR_PROFILES = {
    "cursor-shapes": CursorProfile("protos-cursor-shapes", keys=True),
    "cursor-no-shapes": CursorProfile("protos-cursor-no-shapes", shapes=False),
    "cursor-no-underline": CursorProfile("protos-cursor-no-underline", underline=False),
    "cursor-ncv-underline": CursorProfile("protos-cursor-ncv-underline", ncv_underline=True),
    "cursor-ncv-reverse": CursorProfile("protos-cursor-ncv-reverse", shapes=False,
                                        ncv_reverse=True),
    "cursor-basic": CursorProfile("protos-cursor-basic"),
    "cursor-no-visibility": CursorProfile("protos-cursor-no-visibility", refused=True),
}
# Special scenarios over a declared profile, registered separately.
CURSOR_SPECIAL = {"cursor-sigint": "cursor-shapes"}

CURSOR_STAGES = (
    "open",
    *(f"{edge} {frame}" for frame, _, _ in CURSOR_FRAMES for edge in ("before", "after")),
    "editing", "overwrite", "replacement", "keys", "closed",
)
CURSOR_SIGINT_STAGES = ("open", "waiting", "closed")
# Native editing keys as the fixture profiles (xterm-256color base) send them,
# then Ctrl+Z, Ctrl+Y, Ctrl+S and Ctrl+Q as controlKeys: true reports them.
CURSOR_KEYS = (
    (b"\x1b[2~", "insert"), (b"\x1b[1;2D", "shiftLeft"), (b"\x1b[1;2C", "shiftRight"),
    (b"\x1b[1;2H", "shiftHome"), (b"\x1b[1;2F", "shiftEnd"),
    (b"\x1b[1;2A", "shiftUp"), (b"\x1b[1;2B", "shiftDown"),
    (b"\x1b[5;2~", "shiftPageUp"), (b"\x1b[6;2~", "shiftPageDown"),
    (b"\x1a", "ctrlZ"), (b"\x19", "ctrlY"), (b"\x13", "ctrlS"), (b"\x11", "ctrlQ"),
)
_SHAPE = re.compile(rb"\x1b\[([0-9]+) q")
_VISIBILITY = re.compile(rb"\x1b\[\?25([hl])")


def cursor_shapes(output: bytes) -> list[int]:
    """Every DECSCUSR shape parameter requested in output, in order."""
    return [int(match.group(1)) for match in _SHAPE.finditer(output)]


def cursor_visible(output: bytes) -> bool | None:
    """The last DECTCEM visibility requested in output, or None."""
    found = None
    for match in _VISIBILITY.finditer(output):
        found = match.group(1) == b"h"
    return found


def underlined(output: bytes) -> bool:
    """Whether any printable byte of output is rendered with underline."""
    _, styles, _ = underline_rendition_bytes(output)
    return any(style[3] for style in styles)


def shape_order_problems(frame: str, segment: bytes) -> list[str]:
    """The native shape must be the last cursor request of a frame:
    nothing after it may change visibility or blinking (?12)."""
    matches = list(_SHAPE.finditer(segment))
    if not matches:
        return []
    after = segment[matches[-1].end():]
    if _VISIBILITY.search(after) or b"\x1b[?12" in after:
        return [f"{frame}: a cursor request follows the native shape"]
    return []


def cell_style(screen: bytes, witness: bytes, mark: int | None = None):
    """The effective (fg, bg, reverse, underline) of a witness after the
    whole stream; with mark, only a rewrite at or after mark counts."""
    text, styles, offsets = underline_rendition_bytes(screen)
    found = None
    start = text.find(witness)
    while start >= 0:
        if mark is None or offsets[start] >= mark:
            found = styles[start]
        start = text.find(witness, start + 1)
    return found


def cue_style(base, style: str, profile: CursorProfile):
    """The independent expectation of a cued cell's rendition."""
    foreground, background, reverse, _ = base
    colored = foreground != -1 or background != -1
    if profile.shapes:
        underline = (style == "barUnderline" and profile.underline and not reverse
                     and not (profile.ncv_underline and colored))
        return (foreground, background, reverse, underline)
    if profile.ncv_reverse and colored:
        return (-1, -1, not reverse, False)
    return (foreground, background, not reverse, False)


def cursor_frame_problems(frame: str, cue, style, segment: bytes, screen: bytes,
                          mark: int, bases: dict, previous, profile: CursorProfile) -> list[str]:
    """Problems of one frame's attributed output and effective cells."""
    problems = []
    requested = cursor_shapes(segment)
    if profile.shapes and style is not None:
        native = CURSOR_SHAPE[style]
        if requested[-1:] != [native]:
            problems.append(f"{frame}: shape {requested} does not end with {native}")
        if cursor_visible(segment) is not True:
            problems.append(f"{frame}: cursor not shown")
        problems += shape_order_problems(frame, segment)
    else:
        if requested:
            problems.append(f"{frame}: unexpected shape requests {requested}")
        if cursor_visible(screen) is True:
            problems.append(f"{frame}: physical cursor shown")
    if cue in CURSOR_WITNESSES and cue in bases:
        expected = cue_style(bases[cue], style, profile)
        actual = cell_style(screen, CURSOR_WITNESSES[cue])
        if actual != expected:
            problems.append(f"{frame}: cued {cue} is {actual}, expected {expected}")
        if frame == "cursor-forced" and cell_style(screen, CURSOR_WITNESSES[cue], mark) is None:
            problems.append(f"{frame}: forced redraw did not rewrite the cued cell")
    # Every other witness keeps (or got back) its base rendition.
    for name, base in bases.items():
        if name != cue:
            actual = cell_style(screen, CURSOR_WITNESSES[name])
            if actual != base:
                withdrawn = " (previous cue not withdrawn)" if name == previous else ""
                problems.append(f"{frame}: {name} is {actual}, base {base}{withdrawn}")
    return problems


class _CursorSession(_Session):
    """Grants each cursor frame, attributes its output, drives editing and keys.

    In the SIGINT variant, the single "waiting" stage is written while the
    guest is suspended on a Future; one SIGINT is sent only after the blinking
    bar and normal visibility are observed to be established.
    """

    def __init__(self, result: Result, timeout: float, profile: CursorProfile,
                 signal_variant: bool = False) -> None:
        super().__init__(result, timeout, marker=None if signal_variant else CURSOR_PASS_MARKER)
        self.profile = profile
        self.signal_variant = signal_variant
        self.signalled = 0
        self.signal_offset: int | None = None
        self.marks: dict[str, int] = {}
        self.bases: dict = {}
        self.previous = None
        self.keys: list[str] = []
        self.edited: str | None = None
        self.edit_mark: int | None = None

    def frame(self, name: str):
        for entry in CURSOR_FRAMES:
            if entry[0] == name:
                return entry
        raise ValueError("unknown cursor frame " + name)

    def interrupt(self) -> None:
        self.pump(0)
        established = cursor_shapes(self.result.screen)[-1:] == [5] and \
            cursor_visible(self.result.screen) is True
        if not established:
            self.problem("SIGINT withheld: the blinking bar was never established")
            return
        group = os.getpgid(self.process.pid)
        if group != self.process.pid or group == os.getpgrp():
            self.problem("the child does not lead its own isolated process group")
            return
        self.signalled += 1
        self.signal_offset = len(self.result.screen)
        os.killpg(group, signal.SIGINT)

    def stage(self, name: str) -> None:
        if name == "waiting" and self.signal_variant:
            if self.signalled == 0:
                self.interrupt()
            else:
                self.problem("waiting was reported more than once")
            return
        if name.startswith("key "):
            self.keys.append(name[len("key "):])
            return
        if name.startswith("edited "):
            self.edited = name[len("edited "):]
            return
        if name.startswith("before "):
            self.pump(0)
            self.marks[name[len("before "):]] = len(self.result.screen)
            self.send(b"g")
        elif name.startswith("after "):
            frame, cue, style = self.frame(name[len("after "):])
            self.settle(0.3)
            mark = self.marks[frame]
            screen = self.result.screen
            if frame == "cursor-base":
                for witness, data in CURSOR_WITNESSES.items():
                    base = cell_style(screen, data)
                    if base is None:
                        self.problem(f"base image lacks witness {witness}")
                    else:
                        self.bases[witness] = base
            else:
                for problem in cursor_frame_problems(frame, cue, style, screen[mark:], screen,
                                                     mark, self.bases, self.previous,
                                                     self.profile):
                    self.problem(problem)
            if mouse_modes(screen) != (1002, True):
                self.problem(f"{frame}: drag reporting not preserved: {mouse_modes(screen)}")
            self.previous = cue
            self.send(b"g")
        elif name == "editing":
            # The guest has published its initial Insert frame.
            self.settle(0.3)
            screen = self.result.screen
            if b"INS" not in rendition_bytes(screen)[0]:
                self.problem("editing: initial Insert indicator missing")
            if self.profile.shapes:
                if cursor_shapes(screen)[-1:] != [6]:
                    self.problem("editing: initial bar missing")
                if cursor_visible(screen) is not True:
                    self.problem("editing: initial cursor hidden")
            self.edit_mark = len(screen)
            self.send(b"\x1b[2~")
        elif name == "overwrite":
            # Insert has been consumed and the Overwrite frame published.
            self.settle(0.3)
            screen = self.result.screen
            if self.edit_mark is None:
                self.problem("editing: overwrite without initial frame")
                segment = b""
            else:
                segment = screen[self.edit_mark:]
            if b"OVR" not in rendition_bytes(segment)[0]:
                self.problem("editing: Overwrite indicator missing")
            if self.profile.shapes:
                if cursor_shapes(segment)[-1:] != [2]:
                    self.problem("editing: Insert did not show the overwrite block")
                if cursor_visible(screen) is not True:
                    self.problem("editing: overwrite cursor hidden")
                for problem in shape_order_problems("overwrite", segment):
                    self.problem(problem)
            else:
                if cursor_visible(screen) is True:
                    self.problem("editing: degraded physical cursor shown")
            self.send(b"Q")
        elif name == "replacement":
            # The replacement has been applied and published.
            self.settle(0.3)
            self.send(b"\x1b")
        elif name == "keys":
            if self.profile.keys:
                for sequence, _ in CURSOR_KEYS:
                    self.send(sequence)
                    self.settle(0.2)
            self.send(b"q")
        elif name == "closed":
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after close: {self.before} -> {after}")
        elif name != "open":
            self.problem("unexpected stage " + name)


def restoration_problems(screen: bytes, profile: CursorProfile, shaped: bool,
                         after: int = 0) -> list[str]:
    """Declared restoration: normal visibility before curses ends and, only
    after a shape request, the conventional reset after it ends."""
    problems = []
    end = screen.rfind(ALTERNATE_SCREEN_EXIT)
    if end < 0:
        return ["curses mode never ended"]
    if end < after:
        return ["curses mode did not end after interruption"]
    if cursor_visible(screen[:end]) is not True:
        problems.append("normal visibility was not restored before curses ended")
    reset = cursor_shapes(screen[end:])
    if shaped and profile.shapes and 2 not in reset:
        problems.append(f"shape reset missing after curses ended: {reset}")
    if not profile.shapes and cursor_shapes(screen):
        problems.append("shape requests without native shapes")
    return problems


def cursor_command(launcher: list[str], program: Path, interrupt: bool) -> list[str]:
    """The child command: --cooperative-interrupt only for the SIGINT variant,
    before the grants and the program, as run_standalone selects it."""
    options = ["--cooperative-interrupt"] if interrupt else []
    return [*launcher, *options, *grant_options(), str(program), *(["signal"] if interrupt else [])]


def run_managed_cursor(launcher: list[str], program: Path, cwd: Path,
                       env: dict[str, str], scenario: str, timeout: float = 180) -> Result:
    """Run one managed cursor scenario under its controlled terminfo profile."""
    interrupt = scenario in CURSOR_SPECIAL
    logical = CURSOR_SPECIAL.get(scenario, scenario)
    if logical not in CURSOR_PROFILES:
        raise ValueError("unknown cursor scenario " + scenario)
    profile = CURSOR_PROFILES[logical]
    result = Result()
    child_env = dict(env)
    scratch = Path(__file__).resolve().parent.parent / "target"
    scratch.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="terminal-cursor-", dir=scratch) as temporary:
        problem = prepare_color_terminfo(Path(temporary), child_env)
        if problem is not None:
            result.problems.append(problem)
            return result
        child_env["TERMINFO"] = temporary
        session = _CursorSession(result, timeout, profile, signal_variant=interrupt)
        try:
            session.start(cursor_command(launcher, program, interrupt), cwd, child_env,
                          profile.term)
            session.run()
        except Exception as error:  # noqa: BLE001
            result.problems.append(f"harness failure: {error!r}")
        finally:
            session.close()
    result.problems.extend(cursor_result_problems(session, result, profile, interrupt))
    return result


def cursor_result_problems(session: _CursorSession, result: Result, profile: CursorProfile,
                           interrupt: bool) -> list[str]:
    """Final checks of a managed cursor run (separate for harness tests)."""
    problems = []
    stdout = result.stdout.decode("utf-8", "replace")
    if b"\x1b" in result.stdout:
        problems.append("terminal control output reached standard output")
    if profile.refused:
        if result.returncode != 1:
            problems.append(f"unsupported acquisition exit {result.returncode}, expected 1")
        if tuple(result.stages) != ("open",):
            problems.append(f"stages {result.stages} != ['open']")
        errors = result.stderr.decode("utf-8", "replace").splitlines()
        if not any(line.startswith("Error: ")
                   and 'operation: "openControlling"' in line
                   and 'kind: "unsupported"' in line for line in errors):
            problems.append("missing openControlling unsupported error")
        if ALTERNATE_SCREEN_EXIT not in result.screen:
            problems.append("refused acquisition did not leave curses mode")
        if cursor_shapes(result.screen):
            problems.append("refused acquisition requested a cursor shape")
        if mouse_modes(result.screen) != (None, False):
            problems.append("refused acquisition left mouse reporting enabled")
        return problems
    if interrupt:
        if session.signalled != 1:
            problems.append("SIGINT was not sent exactly once after the shape was established")
        # Only the cooperative route exits 130 after running the cleanup.
        if result.returncode != 130:
            problems.append(f"exit {result.returncode}, not the cooperative 130")
        if tuple(result.stages) != CURSOR_SIGINT_STAGES:
            problems.append(f"stages {result.stages} != {list(CURSOR_SIGINT_STAGES)}")
        problems.extend(
            restoration_problems(
                result.screen, profile, True, after=session.signal_offset)
            if session.signal_offset is not None
            else ["no restoration observed after SIGINT"])
        return problems
    if result.returncode != 0:
        problems.append(f"exit {result.returncode}")
    if CURSOR_PASS_MARKER not in stdout.splitlines():
        problems.append("missing " + CURSOR_PASS_MARKER)
    stages = tuple(stage for stage in result.stages
                   if not stage.startswith(("key ", "edited ")))
    if stages != CURSOR_STAGES:
        problems.append(f"stages {list(stages)} != {list(CURSOR_STAGES)}")
    if session.edited != "Qyz":
        problems.append(f"overwrite edited {session.edited!r}, expected 'Qyz'")
    expected = [name for _, name in CURSOR_KEYS] if profile.keys else []
    if session.keys != expected:
        problems.append(f"editing keys {session.keys} != {expected}")
    problems.extend(restoration_problems(result.screen, profile, True))
    if mouse_modes(result.screen) != (None, False):
        problems.append(f"mouse reporting remained enabled: {mouse_modes(result.screen)}")
    return problems


# Extended desktop acceptance uses the same controlled terminfo entries,
# the same UI driver and the same printable rendition decoder.
DESKTOP_COLOR_PASS_MARKER = "TERMINAL-DESKTOP-COLORS-PASS"
DESKTOP_COLOR_PROFILES = (
    "xterm-256color", "xterm-direct", "xterm-limited", "vt100",
)

# Independent expectations for the visible presentation contract.
# Values describe the expected RGB, not the implementation's private table.
_DC_TEXT = "e2e8f0"
_DC_SURFACE = "1e293b"
_DC_WORKSPACE = "111827"
_DC_RAISED = "334155"
_DC_ACTIVE = "475569"
_DC_MUTED = "94a3b8"
_DC_ACCENT = "82b3ff"
_DC_BORDER = "64748b"
_DC_LITERAL = "c4b5fd"
_DC_RAISED_MUTED = "a8b7c8"
_DC_TRACK = "8798ad"

_DC_MENU_TEXT = "172c3c"
_DC_MENU_BODY = "dce6ef"
_DC_MENU_SELECTED_TEXT = "ffffff"
_DC_MENU_SELECTED = "17567b"
_DC_MENU_DISABLED = "526474"
_DC_MENU_SELECTED_DISABLED = "b8cbd8"
_DC_MENU_MNEMONIC = "8c241b"
_DC_MENU_SELECTED_MNEMONIC = "ffe29a"
_DC_MENU_DISABLED_MNEMONIC = "9a6a64"
_DC_MENU_SELECTED_DISABLED_MNEMONIC = "d9c79a"

# Independent oracle for the controlled eight-color, 32-pair
# profile. Acquisition establishes eight foreground/default and
# eight default/background pairs before the complete basic pairs.
# With ncurses default colors enabled, these sixteen pairs extend
# the admitted identifiers through 48 inclusive.
# An unavailable full pair degrades to foreground/default.

def _desktop_basic(rgb: str) -> int:
    components = tuple(bytes.fromhex(rgb))

    palette = (
        (0, 0, 0),
        (128, 0, 0),
        (0, 128, 0),
        (128, 128, 0),
        (0, 0, 128),
        (128, 0, 128),
        (0, 128, 128),
        (192, 192, 192),
    )

    return min(
        range(len(palette)),
        key=lambda index: (
            sum(
                (left - right) ** 2
                for left, right in zip(
                    components, palette[index])
            ),
            index,
        ),
    )


def _desktop_limited(
    foreground: str, background: str, reverse: bool,
) -> tuple[Color, Color, bool]:
    fg = _desktop_basic(foreground)
    bg = _desktop_basic(background)

    pair = 17 + fg * 8 + bg

    reported_pairs = 32
    default_pairs = 16
    last_admitted_pair = reported_pairs + default_pairs

    if pair > last_admitted_pair:
        bg = -1

    return fg, bg, reverse


def _desktop_indexed(rgb: str) -> int:
    """Independent nominal 256-color oracle, excluding indexes 0..15."""
    components = tuple(bytes.fromhex(rgb))
    levels = (0, 95, 135, 175, 215, 255)
    candidates = []

    for red in range(6):
        for green in range(6):
            for blue in range(6):
                index = 16 + 36 * red + 6 * green + blue
                candidates.append(
                    (index, (levels[red], levels[green], levels[blue]))
                )

    for index in range(232, 256):
        level = 8 + 10 * (index - 232)
        candidates.append((index, (level, level, level)))

    return min(
        candidates,
        key=lambda candidate: (
            sum(
                (left - right) ** 2
                for left, right in zip(components, candidate[1])
            ),
            candidate[0],
        ),
    )[0]


def desktop_color_rendition(
    term: str, foreground: str, background: str, reverse: bool = False,
) -> tuple[Color, Color, bool]:
    """The exact expected observed rendition for one desktop witness."""
    if term == "xterm-256color":
        return (
            _desktop_indexed(foreground),
            _desktop_indexed(background),
            reverse,
        )
    if term == "xterm-direct":
        return (
            tuple(bytes.fromhex(foreground)),
            tuple(bytes.fromhex(background)),
            reverse,
        )
    if term == "xterm-limited":
        return _desktop_limited(foreground, background, reverse)
    if term == "vt100":
        return (-1, -1, reverse)
    raise ValueError("unknown desktop color profile " + term)


# Each frame has its own status witness, visible role witnesses, and the
# single event that permits the program to continue.
DESKTOP_COLOR_FRAMES = {
    "horizontal": (
        b"DCLR-A1",
        (
            (b"File", _DC_MENU_TEXT, _DC_MENU_BODY, False),
            (b"Alpha", _DC_MUTED, _DC_WORKSPACE, False),
            (b"Doc", _DC_TEXT, _DC_ACTIVE, False),
            (b"ColorNote", _DC_MUTED, _DC_SURFACE, False),
            (b"42", _DC_LITERAL, _DC_SURFACE, False),
            (b"Ln 1", _DC_TEXT, _DC_RAISED, False),
            (b"^", _DC_TRACK, _DC_RAISED, False),
            ("█".encode("utf-8"), _DC_ACCENT, _DC_RAISED, False),
        ),
        b"\x1b[21~",
    ),

    "menu": (
        b"DCLR-B2",
        (
            (b"File", _DC_MENU_SELECTED_TEXT,
             _DC_MENU_SELECTED, False),
            (b"D", _DC_MENU_SELECTED_DISABLED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"isabled", _DC_MENU_SELECTED_DISABLED,
             _DC_MENU_SELECTED, False),
            (b"R", _DC_MENU_MNEMONIC,
             _DC_MENU_BODY, False),
            (b"un", _DC_MENU_TEXT,
             _DC_MENU_BODY, False),
            ("┌".encode("utf-8"), _DC_MENU_TEXT,
             _DC_MENU_BODY, False),
            ("─".encode("utf-8"), _DC_MENU_TEXT,
             _DC_MENU_BODY, False),
        ),
        b"\x1b[<0;4;4M",
    ),

    "menu-separator-release": (
        b"DCLR-G7",
        (
            (b"D", _DC_MENU_SELECTED_DISABLED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"isabled", _DC_MENU_SELECTED_DISABLED,
             _DC_MENU_SELECTED, False),
        ),
        b"\x1b[<0;4;4m",
    ),

    "menu-next": (
        b"DCLR-H8",
        (
            (b"D", _DC_MENU_SELECTED_DISABLED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"isabled", _DC_MENU_SELECTED_DISABLED,
             _DC_MENU_SELECTED, False),
        ),
        b"\x1bOB",
    ),

    "menu-enabled": (
        b"DCLR-J9",
        (
            (b"D", _DC_MENU_DISABLED_MNEMONIC,
             _DC_MENU_BODY, False),
            (b"isabled", _DC_MENU_DISABLED,
             _DC_MENU_BODY, False),
            (b"R", _DC_MENU_SELECTED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"un", _DC_MENU_SELECTED_TEXT,
             _DC_MENU_SELECTED, False),
        ),
        b"\x1b[<0;4;7M",
    ),

    "menu-shadow-release": (
        b"DCLR-K1",
        (
            (b"R", _DC_MENU_SELECTED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"un", _DC_MENU_SELECTED_TEXT,
             _DC_MENU_SELECTED, False),
        ),
        b"\x1b[<0;4;7m",
    ),

    "menu-mnemonic": (
        b"DCLR-L2",
        (
            (b"R", _DC_MENU_SELECTED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"un", _DC_MENU_SELECTED_TEXT,
             _DC_MENU_SELECTED, False),
        ),
        b"r",
    ),

    "menu-reopen": (
        b"DCLR-M3",
        (
            (b"File", _DC_MENU_TEXT, _DC_MENU_BODY, False),
        ),
        b"\x1b[21~",
    ),

    "menu-close": (
        b"DCLR-N4",
        (
            (b"File", _DC_MENU_SELECTED_TEXT,
             _DC_MENU_SELECTED, False),
            (b"D", _DC_MENU_SELECTED_DISABLED_MNEMONIC,
             _DC_MENU_SELECTED, False),
            (b"isabled", _DC_MENU_SELECTED_DISABLED,
             _DC_MENU_SELECTED, False),
        ),
        b"\x1b[21~",
    ),

    "windows": (
        b"DCLR-C3",
        (
            (b"Alpha", _DC_RAISED_MUTED, _DC_RAISED, False),
            (b"Doc", _DC_TEXT, _DC_ACTIVE, False),
            (b"ClrBody", _DC_TEXT, _DC_SURFACE, False),
            ("┌".encode("utf-8"), _DC_BORDER,
             _DC_WORKSPACE, False),
            ("┌".encode("utf-8"), _DC_ACCENT,
             _DC_WORKSPACE, False),
        ),
        b"g",
    ),

    "vertical": (
        b"DCLR-D4",
        (
            (b"Alpha", _DC_MUTED, _DC_WORKSPACE, False),
            (b"Doc", _DC_TEXT, _DC_ACTIVE, False),
            ("│".encode("utf-8"), _DC_BORDER,
             _DC_WORKSPACE, False),
        ),
        b"\x1b[<0;26;12M",
    ),

    "adjusting": (
        b"DCLR-E5",
        (
            (b"+", _DC_BORDER, _DC_WORKSPACE, True),
            ("│".encode("utf-8"), _DC_BORDER,
             _DC_WORKSPACE, True),
        ),
        b"\x1b[<0;26;12m",
    ),

    "overlay": (
        b"DCLR-F6",
        (
            (b"ClrOverlay", _DC_TEXT, _DC_SURFACE, False),
            ("┌".encode("utf-8"), _DC_ACCENT,
             _DC_SURFACE, False),
            (b"Esc Cancel", _DC_ACCENT, _DC_SURFACE, False),
        ),
        ESCAPE,
    ),
}


def desktop_color_script(term: str) -> dict:
    if term not in DESKTOP_COLOR_PROFILES:
        raise ValueError("unknown desktop color profile " + term)

    script = {}

    for name, (marker, witnesses, event) in DESKTOP_COLOR_FRAMES.items():
        script["desktop-colors-before-" + name] = (
            ("begin-frame",),
            ("send", b"g"),
        )
        steps = [
            ("wait-printable", marker),
            (
                "styled", marker,
                desktop_color_rendition(term, _DC_TEXT, _DC_RAISED),
            ),
        ]
        for value, foreground, background, reverse in witnesses:
            steps.append(
                (
                    "styled", value,
                    desktop_color_rendition(
                        term, foreground, background, reverse),
                )
            )
        steps.append(("absent", b"*Doc"))
        steps.append(("absent", b"[File]"))
        steps.append(("absent", b"!Disabled"))
        if name == "vertical":
            steps.append(
                (
                    "absent-styled", b"+",
                    desktop_color_rendition(
                        term, _DC_BORDER, _DC_WORKSPACE, True),
                )
            )
        if name in ("vertical", "adjusting"):
            steps.append(("drag-profile",))

        steps.append(("send", event))
        script["desktop-colors-after-" + name] = tuple(steps)

    script["desktop-colors-closed"] = _restored_step()
    return script


def run_desktop_colors(
    launcher: list[str], program: Path, cwd: Path, env: dict[str, str],
    term: str, timeout: float = 120,
) -> Result:
    """Run one focused desktop scenario using the private terminfo fixture."""
    script = desktop_color_script(term)
    scratch = Path(__file__).resolve().parent.parent / "target"
    scratch.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(
            prefix="terminal-desktop-colors-", dir=scratch) as temporary:
        database = Path(temporary)
        child_env = dict(env)
        problem = prepare_color_terminfo(database, child_env)
        if problem is not None:
            result = Result()
            result.problems.append(problem)
            return result

        child_env["TERMINFO"] = str(database)

        return run_ui(
            launcher, program, cwd, child_env, timeout,
            script=script,
            marker=DESKTOP_COLOR_PASS_MARKER,
            term=COLOR_FIXTURE_TERMS[term],
        )


# Interactive Test Tool (protos test --tui) acceptance over the dedicated
# project protos/tests/foreign-provider/test-tool-tui, always copied first to
# a private directory so the probe port file never touches the checkout.
TEST_TOOL_PROJECT = (Path(__file__).resolve().parents[1]
                     / "protos/tests/foreign-provider/test-tool-tui")
TEST_TOOL_LIVE = b"Protos Test Tool"
TEST_TOOL_FAILURES = b"unsuccessful Cases"
TEST_TOOL_BOOTSTRAP = b"Protos test tool bootstrap"
TEST_TOOL_PRESENTATION_ERROR = b"Test tool presentation error: "
TEST_TOOL_PROBE = b"CASE-RAN\n"
# A frame naming the stalled Case as running: never the initial empty frame.
TEST_TOOL_RUNNING = b"waits past the watchdog threshold | tests/StalledTest.protos"
# The externally observed exit status of an accepted Ctrl+C interruption.
TEST_TOOL_INTERRUPTED_EXIT = 130
# Delivery routes that signal the child's process group directly.
SIGNAL_ROUTES = {"signal": signal.SIGINT, "terminate": signal.SIGTERM}
CTRL_C = b"\x03"
ALTERNATE_SCREEN_ENTER = b"\x1b[?1049h"
ALTERNATE_SCREEN_EXIT = b"\x1b[?1049l"
# Seconds within which an accepted interruption must restore the terminal.
# Already admitted Cases may still drain lawfully afterwards, before exit.
INTERRUPT_RESTORE_BOUND = 15.0
DOWN = b"\x1bOB"
UP = b"\x1bOA"
BACKSPACE = b"\x7f"
# The second failure's captured stdout as displayed: escaped exactly once,
# one escaped line per row. Double escaping cannot contain either sequence.
TEST_TOOL_SECOND_LINE = b"SECOND-OUT-4M\\n"
TEST_TOOL_SECOND_ESCAPES = b"\\r\\t\\\\\\x1b\\x00\\xc3(\\xff"
TEST_TOOL_FIRST_IDENTITY = b"first failure | tests/FailingTest.protos"
TEST_TOOL_SECOND_IDENTITY = b"second failure | tests/FailingTest.protos"
TEST_TOOL_INFRA_IDENTITY = b"signals a non-transferable error | tests/InfraTest.protos"
TEST_TOOL_INFRA_DIAGNOSTIC = b"diagnostic: case outcome transfer failed: NonTransferableValue"
TINY = (3, 12)
# Too narrow for the wide header, one-row controls and the Stop confirmation.
NARROW = (8, 40)

# Each scenario: (group, Case options, expected exit, steps, stderr evidence).
# Steps: ("wait", marker) needs marker in physical output after the current
# offset; ("key", data) first moves the offset to the end of the output, so
# only a frame published after that input can satisfy the next wait;
# ("resize", size) likewise; ("stderr", marker) waits for Tool stderr;
# ("disturb",) writes DISTURBANCE out of band and moves the offset past it;
# ("hangup",) closes the terminal master while the run continues;
# ("interrupt", route) moves the offset to the end of the output, then types
# Ctrl+C into the PTY ("keyboard") or sends SIGINT to the child's own
# isolated process group ("signal").
TEST_TOOL_SCENARIOS = {
    "failures-list": ("default", (), 1, (
        ("wait", TEST_TOOL_FAILURES),
        ("wait", b"> FAIL " + TEST_TOOL_FIRST_IDENTITY),
        ("wait", TEST_TOOL_SECOND_IDENTITY),
        ("key", ENTER), ("wait", b"FAIL first failure"),
        ("wait", b"tests/FailingTest.protos"), ("wait", b"FIRST-OUT-3K"),
        ("key", ESCAPE), ("wait", TEST_TOOL_FAILURES),
        ("key", DOWN), ("wait", TEST_TOOL_FAILURES),
        ("wait", b"> FAIL " + TEST_TOOL_SECOND_IDENTITY),
        ("key", ENTER), ("wait", b"FAIL second failure"),
        ("wait", b"tests/FailingTest.protos"),
        ("key", b"v"), ("wait", TEST_TOOL_SECOND_LINE), ("wait", TEST_TOOL_SECOND_ESCAPES),
        ("key", DOWN), ("wait", TEST_TOOL_SECOND_ESCAPES),
        ("key", UP), ("wait", TEST_TOOL_SECOND_LINE),
        ("key", BACKSPACE), ("wait", TEST_TOOL_FAILURES),
        # The selection really moved back: inspecting it shows the first failure.
        ("key", UP), ("wait", TEST_TOOL_FAILURES),
        ("key", ENTER), ("wait", b"FIRST-OUT-3K"),
        ("key", ESCAPE), ("wait", TEST_TOOL_FAILURES),
        ("resize", RESIZED), ("wait", TEST_TOOL_FAILURES),
        ("resize", TINY), ("wait", b"Protos Test"),
        ("key", b"q"),
    ), (b"2 passed, 2 failed",)),
    "failures-detail": ("default", (), 1, (
        ("wait", TEST_TOOL_FAILURES),
        ("wait", b"> FAIL " + TEST_TOOL_FIRST_IDENTITY),
        ("key", ENTER), ("wait", b"FAIL first failure"),
        ("wait", b"tests/FailingTest.protos"), ("wait", b"FIRST-OUT-3K"),
        ("key", b"q"),
    ), (b"2 passed, 2 failed",)),
    "infra": ("infra", (), 3, (
        ("wait", TEST_TOOL_FAILURES),
        ("wait", b"> INFRA " + TEST_TOOL_INFRA_IDENTITY),
        ("key", ENTER), ("wait", b"INFRA signals a non-transferable error"),
        ("wait", b"tests/InfraTest.protos"), ("wait", TEST_TOOL_INFRA_DIAGNOSTIC),
        ("key", b"q"),
    ), (b"infrastructure-aborted",)),
    "success": ("authority", (), 0, (), (b"2 passed, 0 failed",)),
    "granted": ("granted", ("--allow-timing", "--allow-network", "--allow-resolver",
                            "--fixtures", "tests/fixtures"), 0, (), (b"3 passed, 0 failed",)),
    "probe": ("probe", ("--allow-network", "--fixtures", "tests/fixtures"), 0, (),
              (b"1 passed, 0 failed",)),
    # The production 30-second watchdog: explicit PTY acceptance only. The
# final successful publication carries "completed 1" after the disturbance.
    "watchdog": ("stalled", ("--allow-timing",), 0, (
        ("wait", TEST_TOOL_LIVE),
        ("stderr", b"[stalled] "),
        ("disturb",),
        ("wait", b"completed 1"),
    ), (b"1 passed, 0 failed", b"[stalled] ")),
    "presentation-failure": ("stalled", ("--allow-timing",), 1, (
        ("wait", TEST_TOOL_LIVE),
        ("hangup",),
    ), (TEST_TOOL_PRESENTATION_ERROR, b"1 passed, 0 failed")),
    # Ctrl+C while a Case is actually running, then during final inspection.
    "interrupt-running-keyboard": ("stalled", ("--allow-timing",), TEST_TOOL_INTERRUPTED_EXIT, (
        ("wait", TEST_TOOL_RUNNING),
        ("interrupt", "keyboard"),
    ), ()),
    "interrupt-running-signal": ("stalled", ("--allow-timing",), TEST_TOOL_INTERRUPTED_EXIT, (
        ("wait", TEST_TOOL_RUNNING),
        ("interrupt", "signal"),
    ), ()),
    "interrupt-inspection-keyboard": ("default", (), TEST_TOOL_INTERRUPTED_EXIT, (
        ("wait", TEST_TOOL_FAILURES),
        ("interrupt", "keyboard"),
    ), ()),
    "interrupt-inspection-signal": ("default", (), TEST_TOOL_INTERRUPTED_EXIT, (
        ("wait", TEST_TOOL_FAILURES),
        ("interrupt", "signal"),
    ), ()),
}


# The same PTY session and listener drive admission barriers on both providers.
_CONTROL_OPTIONS = ("--jobs", "4", "--allow-network", "--fixtures", "tests/fixtures")
_CONTROL_RUNNING = b"controlled one | tests/ControlledTest.protos"
TEST_TOOL_SCENARIOS.update({
    "pause-resume": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("key", b"p"), ("wait", b"PAUSING"),
        ("release", 4), ("wait", b"PAUSED"),
        ("resize", (1, 8)), ("wait", b"PAUSED"),
        ("key", b"r"), ("wait", b"RUNNING"),
        ("resize", INITIAL_SIZE), ("wait", TEST_TOOL_LIVE),
        ("release", 4), ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    "stop-confirmed": ("controlled", _CONTROL_OPTIONS, 130, (
        ("wait", _CONTROL_RUNNING), ("key", b"s"), ("wait", b"Confirm Stop"),
        ("key", b"y"), ("wait", b"STOPPING"), ("release", 4),
        ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"stopped: selected=9 completed=5 PASS=4 FAIL=1 INFRA=0 not-run=4",)),
    "stop-infra": ("controlled-infra", _CONTROL_OPTIONS, 3, (
        ("wait", b"controlled one | tests/ControlledInfraTest.protos"),
        ("key", b"s"), ("wait", b"Confirm Stop"), ("key", b"y"),
        ("wait", b"STOPPING"), ("release", 4),
        ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"stopped: selected=9 completed=5 PASS=4 FAIL=0 INFRA=1 not-run=4",)),
    "stop-without-failures": ("controlled-pass", _CONTROL_OPTIONS, 130, (
        ("wait", b"controlled one | tests/ControlledPassTest.protos"), ("key", b"s"), ("wait", b"Confirm Stop"),
        ("key", b"y"), ("wait", b"STOPPING"), ("release", 4),
    ), (b"stopped: selected=9 completed=5 PASS=5 FAIL=0 INFRA=0 not-run=4",)),
    "stop-paused": ("controlled", _CONTROL_OPTIONS, 130, (
        ("wait", _CONTROL_RUNNING), ("key", b"p"), ("wait", b"PAUSING"),
        ("release", 4), ("wait", b"PAUSED"),
        ("key", b"s"), ("wait", b"Confirm Stop"), ("key", b"y"),
        ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"stopped: selected=9 completed=5 PASS=4 FAIL=1 INFRA=0 not-run=4",)),
    "stop-rejected": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("key", b"s"), ("wait", b"Confirm Stop"),
        ("key", b"n"), ("wait", b"RUNNING"), ("release", 8),
        ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    "confirmation-resize": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("key", b"s"), ("wait", b"Confirm Stop"),
        ("resize", (1, 8)), ("wait", b"RUNNING"), ("key", b"y"),
        ("resize", INITIAL_SIZE), ("wait", TEST_TOOL_LIVE),
        ("release", 8), ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    "live-evidence": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("key", b"i"), ("wait", TEST_TOOL_FAILURES),
        ("key", ENTER), ("wait", b"LIVE-OUT-7K"),
        ("key", b"v"), ("wait", b"raw 0..256"),
        ("key", b"\x1bOC"), ("wait", b"raw 256..512"),
        ("key", b"\x1bOD"), ("wait", b"raw 0..256"),
        ("key", b"q"), ("wait", TEST_TOOL_LIVE), ("release", 8),
        ("wait", b"FAIL live evidence"), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    "interrupt-paused": ("controlled", _CONTROL_OPTIONS, 130, (
        ("wait", _CONTROL_RUNNING), ("key", b"p"), ("wait", b"PAUSING"),
        ("release", 4), ("wait", b"PAUSED"), ("interrupt", "keyboard"),
    ), ()),
    # Adaptive composition: compact header with two-row controls, the
    # minimal 1x1 status with Resume, and the wide dashboard again.
    # The minimal 1x1 frame shows only the first cell of the trusted status:
    # "P" while admission is paused and "R" after Resume.
    "adaptive-controls": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("resize", NARROW), ("wait", b"S 9 A 5"),
        ("key", b"p"), ("wait", b"PAUSING"),
        ("resize", (1, 1)), ("wait", b"P"),
        ("key", b"r"), ("wait", b"R"),
        ("resize", INITIAL_SIZE), ("wait", b"RUNNING elapsed"), ("wait", b"admitted 5"),
        ("release", 8), ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    # A confirmation that cannot be shown completely is cancelled, and a
    # following y cannot stop admission.
    "invisible-confirmation": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("resize", NARROW), ("wait", b"S 9 A 5"),
        # Stop is requested, and the forced republication at this geometry
        # (which cancels the prompt) is observed before y is typed.
        ("key", b"s"), ("wait", b"S 9 A 5"), ("key", b"y"),
        ("resize", INITIAL_SIZE), ("wait", b"RUNNING elapsed"), ("wait", b"queued 4"),
        ("release", 8), ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    # Resume stays available while live failure inspection is shown.
    "resume-inspection": ("controlled", _CONTROL_OPTIONS, 1, (
        ("wait", _CONTROL_RUNNING), ("key", b"p"), ("wait", b"PAUSING"),
        ("key", b"i"), ("wait", TEST_TOOL_FAILURES), ("key", b"r"),
        ("key", b"q"), ("wait", b"RUNNING"),
        ("release", 8), ("wait", TEST_TOOL_FAILURES), ("key", b"q"),
    ), (b"8 passed, 1 failed",)),
    "interrupt-draining": ("controlled", _CONTROL_OPTIONS, 130, (
        ("wait", _CONTROL_RUNNING), ("key", b"s"), ("wait", b"Confirm Stop"),
        ("key", b"y"), ("wait", b"STOPPING"), ("interrupt", "keyboard"),
        ("release", 4),
    ), ()),
})


class _ProbeListener:
    """Loopback listener recording whether any Case connected and reported."""

    def __init__(self, controlled: bool = False) -> None:
        self.controlled = controlled
        self.release_condition = threading.Condition()
        self.release_budget = 0
        self.socket = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.socket.bind(("127.0.0.1", 0))
        self.socket.listen(4)
        self.socket.settimeout(0.2)
        self.received = b""
        self.stopped = False
        self.thread = threading.Thread(target=self.serve, daemon=True)
        self.thread.start()

    @property
    def port(self) -> int:
        return self.socket.getsockname()[1]

    def release(self, count: int) -> None:
        with self.release_condition:
            self.release_budget += count
            self.release_condition.notify_all()

    def serve(self) -> None:
        while not self.stopped:
            try:
                connection, _ = self.socket.accept()
            except (socket.timeout, OSError):
                continue
            with connection:
                connection.settimeout(5)
                try:
                    while True:
                        chunk = connection.recv(64)
                        if not chunk:
                            break
                        self.received += chunk
                        if self.controlled and b"\n" in chunk:
                            with self.release_condition:
                                self.release_condition.wait_for(
                                    lambda: self.release_budget > 0 or self.stopped,
                                    timeout=180)
                                if self.release_budget > 0:
                                    self.release_budget -= 1
                                    connection.sendall(b"x")
                            break
                except OSError:
                    pass

    def close(self) -> None:
        """Stop accepting, then drain every already queued connection to EOF.

        A Case that connected just before the child exited is never lost to
        the shutdown race; no fixed delay is used as evidence either way.
        """
        self.stopped = True
        self.release(1024)
        self.thread.join(timeout=5)
        self.socket.setblocking(False)
        while True:
            try:
                connection, _ = self.socket.accept()
            except (BlockingIOError, OSError):
                break
            with connection:
                connection.settimeout(5)
                try:
                    while True:
                        chunk = connection.recv(64)
                        if not chunk:
                            break
                        self.received += chunk
                except OSError:
                    pass
        self.socket.close()


def _private_project(root: Path, listener: _ProbeListener | None) -> Path:
    project = root / "project"
    shutil.copytree(TEST_TOOL_PROJECT, project)
    if listener is not None:
        (project / "tests/fixtures/port.txt").write_text(f"{listener.port}\n", encoding="utf-8")
    return project


class _TestToolSession(_Session):
    """Drives protos test --tui: every action needs its own subsequent frame."""

    def __init__(self, result: Result, timeout: float, steps: tuple,
                 ignore_hup: bool = False, listener: _ProbeListener | None = None) -> None:
        super().__init__(result, timeout, marker=None)
        self.listener = listener
        self.steps = steps
        self.offset = 0
        self.ignore_hup = ignore_hup
        self.hung_up = False
        # Interruption evidence: when and after which output offset it was
        # delivered, and when the alternate screen was left afterwards.
        self.interrupted_at: float | None = None
        self.interrupt_offset: int | None = None
        self.restored_at: float | None = None

    def wait_for(self, marker: bytes) -> bool:
        """Observe printable text across rendition writes, retaining raw freshness.

        Replay the complete stream for split controls and retained SGR state.
        Escaped Case evidence contains printable backslashes, never raw ESC,
        so normalization cannot interpret captured content as terminal controls.
        """
        while True:
            text, _, offsets = rendition_bytes(self.result.screen)
            start = next((index for index, offset in enumerate(offsets)
                          if offset >= self.offset), len(text))
            found = text.find(marker, start)
            if found >= 0:
                self.offset = offsets[found + len(marker) - 1] + 1
                return True
            if self.expired() or self.exited():
                self.problem(f"marker {marker!r} never appeared")
                return False
            self.pump(0.1)

    def wait_for_stderr(self, marker: bytes) -> bool:
        while marker not in self.result.stderr:
            if self.expired() or self.exited():
                self.problem(f"stderr {marker!r} never appeared")
                return False
            self.pump(0.1)
        return True

    def fresh(self) -> None:
        """Only output published after this point may satisfy the next wait."""
        self.pump(0)
        self.offset = len(self.result.screen)

    def hangup(self) -> None:
        self.selector.unregister(self.master)
        os.close(self.master)
        self.master = None
        self.hung_up = True
        # The child attempts restoration of a terminal that no longer exists;
        # its success is never claimed, so attributes are not compared.
        self.before = None

    def interrupt(self, route: str) -> bool:
        """Deliver one interruption to the isolated child only.

        The keyboard route requires the active terminal modes to generate
        SIGINT from Ctrl+C; the signal route targets the child's own process
        group, never the harness's.
        """
        self.fresh()
        if route == "keyboard":
            modes = termios.tcgetattr(self.slave)
            if not modes[3] & termios.ISIG:
                self.problem("the active terminal modes do not generate signals")
                return False
            if modes[6][termios.VINTR] != CTRL_C:
                self.problem(f"VINTR is {modes[6][termios.VINTR]!r}, not Ctrl+C")
                return False
            self.interrupt_offset = len(self.result.screen)
            self.interrupted_at = time.monotonic()
            self.send(CTRL_C)
        elif route in SIGNAL_ROUTES:
            group = os.getpgid(self.process.pid)
            if group != self.process.pid or group == os.getpgrp():
                self.problem("the child does not lead its own isolated process group")
                return False
            self.interrupt_offset = len(self.result.screen)
            self.interrupted_at = time.monotonic()
            os.killpg(group, SIGNAL_ROUTES[route])
        else:
            self.problem(f"unknown interruption route {route!r}")
            return False
        return True

    def note_restoration(self) -> None:
        """Record the first alternate-screen exit published after the interruption."""
        if self.interrupt_offset is not None and self.restored_at is None \
                and ALTERNATE_SCREEN_EXIT in self.result.screen[self.interrupt_offset:]:
            self.restored_at = time.monotonic()

    def run(self) -> None:
        if not self.wait_for(TEST_TOOL_LIVE):
            return
        if self.listener is not None and self.listener.controlled:
            # One initial nonblocking Case plus four reserved, unreleased
            # Cases. Wait for the authoritative admission/completion counts
            # before sending any control, rather than a first visible name.
            if not self.wait_for(b"admitted 5"):
                return
            if not self.wait_for(b"completed 1"):
                return
        for step in self.steps:
            kind = step[0]
            if kind == "wait":
                if not self.wait_for(step[1]):
                    return
            elif kind == "release":
                if self.listener is None:
                    raise ValueError("release requires the existing probe listener")
                self.listener.release(step[1])
            elif kind == "stderr":
                if not self.wait_for_stderr(step[1]):
                    return
            elif kind == "key":
                self.fresh()
                self.send(step[1])
            elif kind == "resize":
                self.fresh()
                set_size(self.master, *step[1])
            elif kind == "disturb":
                os.write(self.slave, DISTURBANCE)
                if not self.wait_for(b"DISTURB-5U"):
                    return
            elif kind == "hangup":
                self.hangup()
            elif kind == "interrupt":
                if not self.interrupt(step[1]):
                    return
        while not self.exited():
            self.note_restoration()
            if self.expired():
                self.problem("timed out waiting for the Test Tool to exit")
                return
            self.pump(0.2)
        self.settle(0.1)
        self.note_restoration()


def test_tool_presentation_problems(screen: bytes, scenario: str) -> list[str]:
    """Check only active-Screen evidence, never the ordinary output protocol."""
    if scenario not in ("failures-list", "failures-detail", "infra"):
        return []
    text, styles, _ = rendition_bytes(screen)
    problems = []
    if re.search(rb"(?:FAIL|INFRA) v1\.[0-9a-f]+", text):
        problems.append("an opaque CaseRef was displayed as a failure heading")
    if b"diagnostic: none" in text:
        problems.append("a missing diagnostic consumed a presentation row")
    required = [(b"FAIL first failure", (217, -1, False)),
                (b"[stdout readable ", (6, -1, False))]
    if scenario == "infra":
        required = [(b"INFRA signals a non-transferable error", (222, -1, False))]
        if TEST_TOOL_INFRA_DIAGNOSTIC not in text:
            problems.append("missing authoritative infrastructure diagnostic on Screen")
    for marker, rendition in required:
        # A heading spans a colored status followed by default identity text.
        styled = marker
        if marker.startswith((b"FAIL ", b"INFRA ")):
            styled = marker.split(b" ", 1)[0]
        found = text.find(marker)
        witnessed = False
        while found >= 0:
            if all(style == rendition for style in styles[found:found + len(styled)]):
                witnessed = True
                break
            found = text.find(marker, found + 1)
        if not witnessed:
            problems.append(f"missing styled Test Tool heading {marker!r}")
    # Selection is visible in text and also requests reverse independently of color.
    selected = b"> FAIL " + TEST_TOOL_FIRST_IDENTITY
    rendition = (217, -1, True)
    if scenario == "infra":
        selected = b"> INFRA " + TEST_TOOL_INFRA_IDENTITY
        rendition = (222, -1, True)
    found = text.find(selected)
    label_length = len(selected.split(b" ", 2)[1])
    if found < 0 or not all(style == rendition
                            for style in styles[found + 2:found + 2 + label_length]):
        problems.append("missing reverse-video selected failure identity")
    return problems


def interruption_problems(session: "_TestToolSession", result: Result, group: str) -> list[str]:
    """Evidence of an orderly restoration after one accepted interruption.

    The terminal attributes themselves are compared by close(). Here: the
    interruption was delivered, the alternate screen was left after it and
    promptly, nothing was presented afterwards, the child exited by itself,
    and no ordinary Case failure or Tool error was manufactured.
    """
    problems = []
    if session.interrupted_at is None:
        problems.append("the interruption was never delivered")
        return problems
    if session.forced_kill:
        problems.append("the interrupted child had to be killed")
    screen = result.screen
    entered = screen.rfind(ALTERNATE_SCREEN_ENTER)
    left = screen.rfind(ALTERNATE_SCREEN_EXIT)
    if entered < 0:
        problems.append("the alternate screen was never entered")
    elif left < entered:
        problems.append("no alternate-screen exit after the alternate-screen entry")
    elif left < session.interrupt_offset:
        problems.append("no alternate-screen exit after the interruption")
    else:
        after, _, _ = rendition_bytes(screen[left:])
        if TEST_TOOL_LIVE in after or TEST_TOOL_FAILURES in after:
            problems.append("a presentation frame was published after restoration")
    if session.restored_at is None:
        problems.append("terminal restoration was not observed after the interruption")
    elif session.restored_at - session.interrupted_at > INTERRUPT_RESTORE_BOUND:
        problems.append(f"terminal restoration took "
                        f"{session.restored_at - session.interrupted_at:.1f}s")
    for diagnostic in (b"Test tool runtime error", b"Test tool error", b"Test tool syntax error",
                       TEST_TOOL_PRESENTATION_ERROR):
        if diagnostic in result.stderr:
            problems.append(f"unexpected Tool diagnostic {diagnostic!r} after interruption")
    if group == "stalled":
        # The only running Case passes when it completes: interruption is not a failure.
        for line in result.stderr.splitlines():
            if line.startswith((b"FAIL ", b"INFRA ")):
                problems.append(f"interruption manufactured a Case failure: {line!r}")
    return problems


def run_test_tool_tui(launcher: list[str], scenario: str, cwd: Path, env: dict[str, str],
                      timeout: float = 180) -> Result:
    """Run one TEST_TOOL_SCENARIOS entry of protos test --tui on a controlling PTY.

    Never adds --allow-library: the interactive Tool provisions its own fixed
    libraries, and application grants remain unavailable to the Test Tool.
    """
    group, options, expected_exit, steps, evidence = TEST_TOOL_SCENARIOS[scenario]
    result = Result()
    hangup = any(step[0] == "hangup" for step in steps)
    interrupted = any(step[0] == "interrupt" for step in steps)
    controlled = group in ("controlled", "controlled-infra", "controlled-pass")
    listener = _ProbeListener(controlled) if group == "probe" or controlled else None
    session = _TestToolSession(result, timeout, steps, ignore_hup=hangup, listener=listener)
    with tempfile.TemporaryDirectory(prefix="protos-tui-") as raw:
        try:
            project = _private_project(Path(raw), listener)
            session.start([*launcher, "test", "--tui", "--project", str(project),
                           "--group", group, *options], cwd, env)
            session.run()
        except Exception as error:  # noqa: BLE001 - every failure is reported, then cleaned up.
            result.problems.append(f"harness failure: {error!r}")
        finally:
            session.close()
            if listener is not None:
                listener.close()
    if result.returncode != expected_exit:
        result.problems.append(f"exit {result.returncode}, expected {expected_exit}")
    if b"\x1b" in result.stdout:
        result.problems.append("terminal control output reached standard output")
    # An interrupted Tool unwinds cooperatively; its completion output is not owed.
    if not interrupted and TEST_TOOL_BOOTSTRAP not in result.stdout:
        result.problems.append("missing Test Tool completion output after the Screen closed")
    if interrupted:
        result.problems.extend(interruption_problems(session, result, group))
    if b"] 0/" in result.stderr:
        result.problems.append("live progress lines were written while the Screen was active")
    for required in evidence:
        if required not in result.stderr:
            result.problems.append(f"missing stderr evidence {required!r}")
    screen_text, _, _ = rendition_bytes(result.screen)
    if (expected_exit == 0 or scenario == "stop-without-failures") and TEST_TOOL_FAILURES in screen_text:
        result.problems.append("a run without failures opened the failure view")
    if controlled and not interrupted and expected_exit in (130, 3):
        if b"STOPPED" not in screen_text:
            result.problems.append("the final stopped counters were not published")
    if not hangup and TEST_TOOL_PRESENTATION_ERROR in result.stderr:
        result.problems.append("unexpected presentation failure")
    if listener is not None and TEST_TOOL_PROBE not in listener.received:
        result.problems.append("the probe Case never reported its execution")
    result.problems.extend(test_tool_presentation_problems(result.screen, scenario))
    if controlled and listener is not None:
        expected_cases = 4 if expected_exit in (130, 3) else 8
        if not interrupted and listener.received.count(TEST_TOOL_PROBE) != expected_cases:
            result.problems.append("controlled admission/drain count differs from the expected prefix")
    return result


# Repository-route authority isolation. bin/protos always exports its own
# installation as PROTOS_HOME, so these runs invoke the installed payload
# directly (as the active-host scenario does) with PROTOS_HOME set to a
# private toolchain tree: a copy of the installed protos/lib, protos/tools and
# protos/tests plus the acceptance fixtures registered in that copy only. The
# installation and the checkout are never modified.
REPOSITORY_FIXTURES = TEST_TOOL_PROJECT / "repository"
# (fixture, private corpus directory, manifest line, Actor module directory)
REPOSITORY_ROUTES = (
    ("conformance-tui-authority.protos", "conformance/integer",
     "integer/conformance-tui-authority.protos\tsuite-native\t-", None),
    ("process-tui-authority.protos", "conformance/process",
     "process-tui-authority.protos\tsuite-native\t-", None),
    ("actor-tui-authority.protos", "conformance/actor",
     "actor-tui-authority.protos\tsuite-native\t-", "conformance/actor/modules"),
    ("group-tui-authority.protos", "conformance/group",
     "group-tui-authority.protos\tsuite-native\t-", "conformance/group/modules"),
    ("package-tui-authority.protos", "package-tool/toml-syntax",
     "package-tui-authority.protos\tsuite-native", None),
)
# Manifest owning each private corpus directory.
REPOSITORY_MANIFESTS = {
    "conformance/integer": "conformance/manifest.tsv",
    "conformance/process": "conformance/process/manifest.tsv",
    "conformance/actor": "conformance/actor/manifest.tsv",
    "conformance/group": "conformance/group/manifest.tsv",
    "package-tool/toml-syntax": "package-tool/toml-syntax/manifest.tsv",
}
REPOSITORY_SUMMARY = f"{len(REPOSITORY_ROUTES)} passed, 0 failed".encode()
REPOSITORY_FINAL = f"completed {len(REPOSITORY_ROUTES)}".encode()


def prepare_private_toolchain(install: Path, root: Path) -> tuple[Path, list[Path]]:
    """A private PROTOS_HOME under root with the acceptance fixtures registered.

    Answers the private home and the selected fixture paths, one per route.
    Only Protos sources and corpus data are copied: no executable or provider.
    """
    home = root / "home"
    for part in ("lib", "tools", "tests"):
        source = install / "protos" / part
        if not source.is_dir():
            raise FileNotFoundError(f"installed toolchain has no protos/{part}: {source}")
        shutil.copytree(source, home / "protos" / part, symlinks=False)
    tests = home / "protos" / "tests"
    selected = []
    for fixture, directory, line, modules in REPOSITORY_ROUTES:
        target = tests / directory
        target.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(REPOSITORY_FIXTURES / fixture, target / fixture)
        if modules is not None:
            worker = tests / modules / "workers.protos"
            extension = (REPOSITORY_FIXTURES / "tui-authority-worker.protos").read_text(
                encoding="utf-8")
            with worker.open("a", encoding="utf-8") as output:
                output.write("\n" + extension + "\n")
        manifest = tests / REPOSITORY_MANIFESTS[directory]
        text = manifest.read_text(encoding="utf-8")
        if line in text.splitlines():
            raise ValueError(f"fixture already registered in {manifest}")
        if not text.endswith("\n"):
            text += "\n"
        manifest.write_text(text + line + "\n", encoding="utf-8")
        selected.append(target / fixture)
    return home, selected


def native_implementation_version(install: Path) -> str:
    """The identity bin/protos would transport to the Native payload."""
    for line in (install / "SOURCE.txt").read_text(encoding="utf-8").splitlines():
        if line.startswith("implementation_version="):
            return line[len("implementation_version="):]
    raise ValueError("SOURCE.txt has no implementation_version")


def repository_command(payload: list[str], files: list[Path]) -> list[str]:
    """test --tui first, then exactly one --file per route; never --project."""
    command = [*payload, "test", "--tui"]
    for path in files:
        command += ["--file", str(path)]
    return command


def run_test_tool_repository(payload: list[str], install: Path, cwd: Path,
                             env: dict[str, str], timeout: float = 300) -> Result:
    """Run the repository routes under protos test --tui from a private toolchain."""
    result = Result()
    session = _TestToolSession(result, timeout, (("wait", REPOSITORY_FINAL),))
    with tempfile.TemporaryDirectory(prefix="protos-tui-repository-") as raw:
        try:
            home, files = prepare_private_toolchain(install, Path(raw))
            private_env = dict(env)
            private_env["PROTOS_HOME"] = str(home)
            private_env.pop("PROTOS_REPOSITORY_TEST_SCOPE", None)
            session.start(repository_command(payload, files), home, private_env)
            session.run()
        except Exception as error:  # noqa: BLE001 - every failure is reported, then cleaned up.
            result.problems.append(f"harness failure: {error!r}")
        finally:
            session.close()
    verify_repository_result(result)
    return result


def verify_repository_result(result: Result) -> None:
    """Every route executed and passed; an empty or partial selection never counts."""
    if result.returncode != 0:
        result.problems.append(f"exit {result.returncode}, expected 0")
    if REPOSITORY_SUMMARY not in result.stderr.splitlines():
        result.problems.append(f"missing exact route summary {REPOSITORY_SUMMARY!r}")
    if TEST_TOOL_BOOTSTRAP not in result.stdout:
        result.problems.append("missing Test Tool completion output after the Screen closed")
    if b"] 0/" in result.stderr:
        result.problems.append("live progress lines were written while the Screen was active")
    if TEST_TOOL_PRESENTATION_ERROR in result.stderr:
        result.problems.append("unexpected presentation failure")


def run_test_tool_without_terminal(launcher: list[str], cwd: Path, env: dict[str, str],
                                   timeout: float = 120) -> Result:
    """protos test --tui without a controlling terminal fails before any Case, without fallback.

    The probe Case would connect to a harness listener; no connection proves
    that no Case executed.
    """
    result = Result()
    listener = _ProbeListener()
    with tempfile.TemporaryDirectory(prefix="protos-tui-") as raw:
        try:
            project = _private_project(Path(raw), listener)
            completed = subprocess.run(
                [*launcher, "test", "--tui", "--project", str(project), "--group", "probe",
                 "--allow-network", "--fixtures", "tests/fixtures"],
                cwd=cwd, env=env, stdin=subprocess.DEVNULL, capture_output=True,
                start_new_session=True, timeout=timeout)
            result.returncode = completed.returncode
            result.stdout, result.stderr = completed.stdout, completed.stderr
        except subprocess.TimeoutExpired as expired:
            result.problems.append(f"timed out after {timeout}s")
            result.stdout = expired.stdout or b""
            result.stderr = expired.stderr or b""
        finally:
            listener.close()
    if result.returncode != 1:
        result.problems.append(f"exit {result.returncode}, expected 1")
    if listener.received:
        result.problems.append("a Case executed without a Screen")
    if TEST_TOOL_BOOTSTRAP in result.stdout:
        result.problems.append("the invocation completed without a Screen")
    if b"] 0/" in result.stderr:
        result.problems.append("fell back to plain live progress")
    return result


def run_unsupported(launcher: list[str], program: Path, cwd: Path,
                    env: dict[str, str]) -> Result:
    return run_screen(launcher, program, cwd, env, term="vt100",
                      expected_stages=("mouse-unsupported-closed",),
                      marker="TERMINAL-SCREEN-UNSUPPORTED-PASS")


def run_without_terminal(launcher: list[str], program: Path, marker: str, cwd: Path,
                         env: dict[str, str], libraries: tuple[str, ...] = GRANTS,
                         timeout: float = 120) -> Result:
    """Run a program in a new session that has no controlling terminal."""
    result = Result()
    options: list[str] = []
    for grant in libraries:
        options += ["--allow-library", grant]
    try:
        completed = subprocess.run(
            [*launcher, *options, str(program)], cwd=cwd, env=env, stdin=subprocess.DEVNULL,
            capture_output=True, start_new_session=True, timeout=timeout)
    except subprocess.TimeoutExpired as expired:
        result.problems.append(f"timed out after {timeout}s")
        result.stdout = expired.stdout or b""
        result.stderr = expired.stderr or b""
        return result
    result.returncode = completed.returncode
    result.stdout, result.stderr = completed.stdout, completed.stderr
    if completed.returncode != 0:
        result.problems.append(f"exit {completed.returncode}")
    if marker not in completed.stdout.decode("utf-8", "replace").splitlines():
        result.problems.append("missing " + marker)
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("program", type=Path)
    parser.add_argument("launcher", nargs="+",
                        help="launcher command and its options, before the grants")
    arguments = parser.parse_args()
    if arguments.program.name == "terminal-managed-cursor.protos":
        result = run_managed_cursor(arguments.launcher, arguments.program.resolve(), Path.cwd(),
                                    dict(os.environ), "cursor-shapes")
    else:
        run = run_desktop if arguments.program.name == "terminal-desktop.protos" else run_screen
        result = run(arguments.launcher, arguments.program.resolve(), Path.cwd(), dict(os.environ))
    sys.stdout.write(result.diagnostics())
    return 0 if result.ok else 1



# One shared standalone application matrix for JVM and rebuilt Native acceptance.
# (entry route, guest mode, signal source, expected status, selected policy)
STANDALONE_SCENARIOS = {
    "source-keyboard": ("source", "poll", "keyboard", 130, True),
    "source-signal": ("source", "poll", "signal", 130, True),
    "inline-signal": ("inline", "poll", "signal", 130, True),
    "workspace-signal": ("workspace", "poll", "signal", 130, True),
    "external-signal": ("external", "poll", "signal", 130, True),
    "workspace-before-signal": ("workspace-before", "poll", "signal", 130, True),
    "external-before-signal": ("external-before", "poll", "signal", 130, True),
    "repeat-cleanup": ("source", "repeat", "signal", 130, True),
    "cleanup-failure": ("source", "failure", "signal", 1, True),
    "normal-cleanup": ("source", "normal-cleanup", "signal", 130, True),
    "normal": ("source", "normal", None, 0, True),
    "drag-signal": ("source", "drag", "signal", 130, True),
    "unselected": ("source", "normal", None, 0, False),
    "no-tty": ("source", "no-tty", "signal", 130, True),
    "unselected-signal": ("source", "no-tty", "signal", None, False),
    "source-terminate": ("source", "poll", "terminate", 143, True),
    "workspace-terminate": ("workspace", "poll", "terminate", 143, True),
    # SIGTERM first, then SIGINT while cleanup is suspended.
    "repeat-terminate": ("source", "repeat", "terminate", 143, True),
    "no-tty-terminate": ("source", "no-tty", "terminate", 143, True),
    "unselected-terminate": ("source", "no-tty", "terminate", None, False),
    "cpu": ("source", "cpu", "signal", 130, True),
    "unrelated": ("source", "unrelated", None, 1, True),
}


STANDALONE_NONTERMINAL = tuple(
    name for name, (_, mode, _, _, _) in STANDALONE_SCENARIOS.items()
    if mode in ("no-tty", "cpu", "unrelated"))
STANDALONE_TERMINAL = tuple(name for name in STANDALONE_SCENARIOS
                            if name not in STANDALONE_NONTERMINAL)


def standalone_stages(mode: str, selected: bool = True) -> tuple[str, ...]:
    if mode == "cpu":
        return ("cpu", "cpu-done")
    if mode == "unrelated":
        return ("unrelated-cancellation",)
    if mode == "no-tty":
        return ("body-entry", "body-waiting", "closed") if selected else ("body-entry", "body-waiting")
    return ("body-entry", "body-waiting", "cleanup-entry",
            *(("cleanup-waiting",) if mode in ("repeat", "normal-cleanup") else ()), "closed")


class _StandaloneSession(_Session):
    """Ordinary application on the existing PTY/pipe substrate, never the Test Tool."""

    def __init__(self, result: Result, timeout: float, mode: str, route: str | None,
                 selected: bool = True) -> None:
        super().__init__(result, timeout, marker=None)
        self.mode, self.route, self.selected = mode, route, selected
        self.interrupted_at: float | None = None
        self.interrupt_offset: int | None = None
        self.deliveries: list[tuple[str, tuple[str, ...], float, int]] = []

    def fresh(self) -> None:
        self.pump(0)
        if self.mode == "cpu" and b"STAGE cpu-done" in self.result.stdout:
            raise RuntimeError("CPU completion was already observed before signal delivery")

    def interrupt(self, route: str) -> bool:
        # Drain first: a CPU completion already in stdout cannot count as post-delivery work.
        self.fresh()
        first_time, first_offset = self.interrupted_at, self.interrupt_offset
        accepted = _TestToolSession.interrupt(self, route)
        if accepted:
            self.deliveries.append((route, tuple(self.result.stages),
                                    self.interrupted_at, self.interrupt_offset))
        if first_time is not None:
            self.interrupted_at, self.interrupt_offset = first_time, first_offset
        return accepted

    def start_without_terminal(self, command: list[str], cwd: Path, env: dict[str, str]) -> None:
        self.process = subprocess.Popen(command, cwd=cwd, env=env, stdin=subprocess.PIPE,
                                        stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                        start_new_session=True)
        self.selector = selectors.DefaultSelector()
        for name in ("stdout", "stderr"):
            self.selector.register(getattr(self.process, name).fileno(), selectors.EVENT_READ, name)
        self.open_streams = 2

    def stage(self, name: str) -> None:
        expected = standalone_stages(self.mode, self.selected)
        position = len(self.result.stages) - 1
        if position >= len(expected) or name != expected[position]:
            self.problem(f"unexpected standalone stage {name!r} at {position}; expected {expected}")
            return
        if name in ("body-waiting", "cpu"):
            if self.mode == "normal-cleanup" or self.route is None:
                self.send(ESCAPE)
            else:
                self.interrupt(self.route)
        elif name == "cleanup-waiting":
            self.interrupt("signal")
            self.send(b"g")


def standalone_problems(session: _StandaloneSession, result: Result,
                        expected: int | None, mode: str, interrupted: bool) -> list[str]:
    problems = []
    if expected is None:
        # Host signal exit representations differ between executable distribution planes.
        sent = SIGNAL_ROUTES[session.route]
        if result.returncode not in (-sent, 128 + sent):
            problems.append(
                f"unselected {sent.name} did not terminate the host: {result.returncode}")
        if b"Error:" in result.stderr or b"Internal error:" in result.stderr:
            problems.append(f"unselected {sent.name} was replaced by a guest/toolchain failure")
    elif result.returncode != expected:
        problems.append(f"exit {result.returncode}, expected {expected}")
    stages = standalone_stages(mode, session.selected)
    if tuple(result.stages) != stages:
        problems.append(f"standalone stages {result.stages!r}, expected {stages!r}")
    wanted = 2 if mode == "repeat" else 1 if interrupted else 0
    if len(session.deliveries) != wanted:
        problems.append(f"standalone signal deliveries {len(session.deliveries)}, expected {wanted}")
    if interrupted and session.interrupted_at is None:
        problems.append("standalone interruption was never delivered")
    if mode == "repeat" and len(session.deliveries) == 2:
        second = session.deliveries[1][1]
        if "cleanup-entry" not in second or "cleanup-waiting" not in second or "closed" in second:
            problems.append("second SIGINT was not delivered while cleanup was waiting")
    if mode == "cpu":
        if not session.deliveries or session.deliveries[0][1] != ("cpu",):
            problems.append("CPU signal delivery did not precede finite completion")
        if "cpu-done" not in result.stages:
            problems.append("finite CPU workload did not complete after the request")
    if session.forced_kill:
        problems.append("standalone application required forced kill")
    if session.slave is not None:
        acquired = result.screen.find(b"\x1b[?1049h")
        left = result.screen.rfind(ALTERNATE_SCREEN_EXIT)
        if acquired < 0:
            problems.append("alternate screen was never acquired")
        if left <= acquired or left < (session.interrupt_offset or 0):
            problems.append("no alternate-screen exit after interruption/completion")
    if mode == "drag":
        offset = session.interrupt_offset
        if offset is None:
            problems.append("missing drag interruption offset")
        else:
            before = mouse_modes(result.screen[:offset])
            if before != (1002, True):
                problems.append(
                    f"drag reporting at interruption was {before}")
            retirement = result.screen[offset:]
            if retirement.count(bytes((27,)) + b"[?1002l") != 1:
                problems.append(
                    "drag interruption did not explicitly disable "
                    "button-motion reporting exactly once")
        if mouse_modes(result.screen) != (None, False):
            problems.append(
                f"drag interruption left mouse reporting "
                f"{mouse_modes(result.screen)}")
        if forbidden_modes(result.screen):
            problems.append(
                f"drag interruption enabled "
                f"{sorted(forbidden_modes(result.screen))}")
    if mode == "failure" and b"standalone cleanup failure" not in result.stderr:
        problems.append("cleanup failure diagnostic was lost")
    if mode == "unrelated":
        if (b"Error:" not in result.stderr
                or b"\n  at " not in result.stderr
                or b"Internal error:" in result.stderr):
            problems.append("unrelated cancellation diagnostic was lost")
    if b"\x1b" in result.stdout:
        problems.append("terminal control output reached application stdout")
    return problems


def _standalone_external(home: Path, project: Path) -> None:
    """Prepare the same exact local materialization fixture as the Java package CLI tests.

    This is test data framing, not a resolver: production preflight and F2E2 still
    derive, capture and verify the identity before the application starts.
    """
    manifest = ('manifest-version = 1\n\n[package]\nid = "external-a"\n'
                'version = "1.0.0"\n\n[exports]\nApi = "Api"\n')
    files = {"package.toml": manifest, "Api/module.protos": 'this.value: "external-module"\n'}

    def varuint(value: int) -> bytes:
        out = bytearray()
        while value >= 128:
            out.append((value & 127) | 128)
            value >>= 7
        out.append(value)
        return bytes(out)

    framed = bytearray(b"protos-package-tree-v2\0")
    for name, text in sorted(files.items()):
        key, value = name.encode(), text.encode()
        framed += b"\x01" + varuint(len(key)) + key + varuint(len(value)) + value
    framed += b"\0"
    content = hashlib.sha256(framed).hexdigest()
    digest = hashlib.sha256()
    for field in ("protos-private-exact-materialization", "registry", "external-a", "1.0.0",
                  "protos-package-tree-v2", "sha256", content):
        encoded = field.encode()
        digest.update(len(encoded).to_bytes(4, "big") + encoded)
    selected = home / "protos" / ".package-materializations" / digest.hexdigest()
    for name, text in files.items():
        target = selected / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
    (project / "package.toml").write_text(
        'manifest-version = 1\n\n[package]\nid = "root"\nversion = "1.0.0"\n\n'
        '[dependencies.reg]\nauthority = "public"\npackage = "pkg"\nversion = "1.0.0"\n',
        encoding="utf-8")
    (project / "protos.lock").write_text(
        'lock-format 1\nresolver-version 1\nresolution-input protos-resolution-input-v1 sha256:'
        '6f2526d30fdc07e44c319bdb194eb0e7fafadcd61768eb36fc13917abf2fc2c5\n\n'
        'root workspace "root"\nregistry-node registry "external-a" "1.0.0" '
        'locator "pkg" authority "public" content protos-package-tree-v2 sha256:' + content + '\n'
        'dependency workspace "root" alias "reg" target registry "external-a" "1.0.0"\n',
        encoding="utf-8")


def run_standalone(launcher: list[str], scenario: str, program: Path, cwd: Path,
                   env: dict[str, str], install: Path, payload: list[str],
                   timeout: float = 180) -> Result:
    route, mode, delivery, expected, selected = STANDALONE_SCENARIOS[scenario]
    result = Result()
    session = _StandaloneSession(result, timeout, mode, delivery, selected)
    with tempfile.TemporaryDirectory(prefix="protos-standalone-") as raw:
        root = Path(raw)
        try:
            options = ["--cooperative-interrupt"] if selected else []
            options += ["--allow-timing"] if mode in ("no-tty", "cpu") else []
            terminal = mode not in ("no-tty", "cpu", "unrelated")
            if terminal:
                options += grant_options()
            source = program.read_text(encoding="utf-8")
            work, child_env, command = cwd, dict(env), list(launcher)
            if route in ("workspace", "external", "workspace-before", "external-before"):
                work = root / "project"
                if route.startswith("workspace"):
                    fixture = (Path(__file__).resolve().parents[1]
                               / "protos/tests/package-tool/execution-plan/cases/workspace")
                    shutil.copytree(fixture, work)
                else:
                    (work / "Main").mkdir(parents=True)
                if route.startswith("external"):
                    home, _ = prepare_private_toolchain(install, root)
                    _standalone_external(home, work)
                    child_env["PROTOS_HOME"] = str(home)
                    command = list(payload)
                    source = 'Api: import("dep:reg/Api")\n' + source
                entry_source = work / "Main/module.protos"
                entry_source.parent.mkdir(parents=True, exist_ok=True)
                entry_source.write_text(source, encoding="utf-8")
                entry = ([*options, "run", "Main", mode] if route.endswith("-before")
                         else ["run", *options, "Main", mode])
            elif route == "inline":
                entry = [*options, "-e", source, mode]
            else:
                entry = [*options, str(program.resolve()), mode]
            if terminal:
                session.start([*command, *entry], work, child_env)
            else:
                session.start_without_terminal([*command, *entry], work, child_env)
            session.run()
        except Exception as error:  # noqa: BLE001 - report and always reap the child.
            result.problems.append(
                f"standalone harness failure: {type(error).__name__}: {error}")
        finally:
            session.close()
    result.problems.extend(standalone_problems(session, result, expected, mode, delivery is not None))
    return result


if __name__ == "__main__":
    raise SystemExit(main())
