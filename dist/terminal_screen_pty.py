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
import errno
import fcntl
import os
import re
from pathlib import Path
import selectors
import signal
import struct
import subprocess
import sys
import termios
import time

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
}
PRESENTATION_ORDER = ("pending", "unicode", "hangul", "hangul-corner", "hangul-overwrite",
                      "corner-combining", "corner-wide-combining",
                      "corner-marks", "corner-wide", "corner-overwrite",
                      "styles", "style-overwrite", "style-clear", "style-unicode")
EXPECTED_STAGES = (
    "start", "pending-drawn",
    *(f"{edge} {name}" for name in PRESENTATION_ORDER for edge in ("before", "after")),
    "keys", "deadline", "deadline-done", "escape-deadline", "escape-deadline-done",
    "resize", "before resized", "after resized", "physical-wait",
    "resize-unchanged", "resize-unchanged-done", "before physical-resized", "after physical-resized",
    "return-wait", "before returned", "after returned", "closed",
    "mouse-open", "mouse-events", "mouse-events-done",
    *(f"mouse-fragment-{budget}-{cut}{edge}" for budget in (100, 0)
      for cut in (0, 1, 2, 6) for edge in ("", "-done")),
    "mouse-recovery", "mouse-preprefix", "mouse-preprefix-done",
    "before mouse-render", "after mouse-render", "mouse-after-render",
    "mouse-resize-prefix", "mouse-resize", "mouse-resize-done", "mouse-after-resize",
    "mouse-closed", "mouse-default-input",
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
}

# Consume control sequences, including cursor movement and charset selection,
# without mistaking their parameter/final bytes for marker text. This is a
# rendition observer, not a cursor/cell emulator. OSC is irrelevant to style.
_CONTROL = re.compile(rb"\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07\x1b]*(?:\x07|\x1b\\)|(?![\[\]])[ -/]*[0-~])")


def rendition_bytes(screen: bytes) -> tuple[bytes, list[tuple[int, int, bool]], list[int]]:
    """Printable bytes with their SGR state and original stream offsets.

    Replay the entire preceding stream: ncurses can keep a rendition active
    across observation offsets. Only xterm basic/indexed colors and reverse
    affect these witnesses; unrelated attributes never satisfy a witness.
    """
    foreground, background, reverse = -1, -1, False
    text = bytearray()
    styles: list[tuple[int, int, bool]] = []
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
                    values = [int(value or b"0")
                              for value in parameters.replace(b":", b";").split(b";")]
                    index = 0
                    while index < len(values):
                        value = values[index]
                        if value == 0:
                            foreground, background, reverse = -1, -1, False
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
                        elif (value in (38, 48) and index + 2 < len(values)
                              and values[index + 1] == 5):
                            if value == 38:
                                foreground = values[index + 2]
                            else:
                                background = values[index + 2]
                            index += 2
                        index += 1
            elif sequence == b"\x1bc":
                foreground, background, reverse = -1, -1, False
            position = control.end()
            continue
        value = screen[position]
        if value >= 32 and value != 127:
            text.append(value)
            styles.append((foreground, background, reverse))
            offsets.append(position)
        position += 1
    return bytes(text), styles, offsets


# Typed keys, in the order terminal-screen.protos expects them. xterm keypad
# (application) mode spells F1 ESC O P (unrecognized, skipped) and up ESC O A.
KEYS = (b"a", b"\x1bOP", b"\x1bOA", b"\r", b"\x1b", b"\t", b"\x7f", "é".encode("utf-8"))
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
    """Whether physical output ever enabled either requested reporting mode."""
    return any({b"1000", b"1006"}.intersection(match[1].split(b";"))
               for match in re.finditer(rb"\x1b\[\?([0-9;]+)h", output))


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
        if self.ignore_winch:
            child_env["PROTOS_TEST_IGNORE_WINCH"] = "1"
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

    def reporting(self) -> dict[int, bool]:
        """Interpret physical private-mode output, including combined 1006;1000."""
        states: dict[int, bool] = {}
        for match in re.finditer(rb"\x1b\[\?([0-9;]+)([hl])", self.result.screen):
            for value in match[1].split(b";"):
                if value in (b"1000", b"1006"):
                    states[int(value)] = match[2] == b"h"
        return states

    def require_reporting(self, enabled: bool) -> None:
        end = min(self.deadline, time.monotonic() + 3.0)
        while any(self.reporting().get(mode) is not enabled for mode in (1000, 1006)):
            if time.monotonic() >= end or self.exited():
                self.problem(f"physical mouse reporting is not {enabled}: {self.reporting()}")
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
        if name.startswith("mouse-fragment-"):
            completed = name.endswith("-done")
            start = name[:-5] if completed else name
            cut = int(start.rsplit("-", 1)[1])
            payload = b"0;13;6M"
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
            self.require_reporting(True)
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
            self.require_reporting(True)
            self.send(b"\x1b[<0;13;6M")
        elif name == "mouse-resize-prefix":
            self.send(b"\x1b[<0;110;")
            self.acknowledge()
        elif name == "mouse-resize":
            if self.wait_for_input_poll():
                set_size(self.master, 32, 110)
        elif name == "mouse-resize-done":
            self.require_reporting(True)
            self.send(b"32M")
        elif name == "mouse-after-resize":
            self.send(b"\x1b[<0;110;32m")
        elif name == "mouse-closed":
            self.require_reporting(False)
            after = attributes(self.slave)
            if not restored(self.before, after):
                self.problem(f"terminal attributes not restored after mouse close: {after}")
            self.mouse_close_offset = len(self.result.screen)
            self.acknowledge(b"restored\n")
        elif name == "mouse-default-input":
            self.send(b"z")
        elif name == "mouse-unsupported-closed":
            self.pump(0)
            if mouse_enabled(self.result.screen):
                self.problem("unsupported acquisition enabled mouse reporting")
        elif name == "pending-drawn":
            self.settle(0.3)
            if PRESENTATIONS["pending"][0] in self.result.screen:
                self.problem("pending content appeared before present")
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
}
UI_STAGES = tuple(UI_SCRIPT)
# A lone Escape must resolve before any following byte arrives.
UI_ESCAPE_SETTLE = 0.6


class UiStepFailure(Exception):
    """A UI scenario step whose required observation never happened."""


class _UiSession(_Session):
    """Observation-gated keyboard driver of the std:ui acceptance program."""

    def __init__(self, result: Result, timeout: float) -> None:
        super().__init__(result, timeout, marker=UI_PASS_MARKER)
        self.offset = 0

    def wait_for(self, marker: bytes) -> None:
        """Block until marker appears past the offset, then move the offset past it."""
        while True:
            found = self.result.screen.find(marker, self.offset)
            if found >= 0:
                self.offset = found + len(marker)
                return
            if self.expired() or self.exited():
                self.problem(f"marker {marker!r} never appeared")
                raise UiStepFailure(marker)
            self.pump(0.1)

    def stage(self, name: str) -> None:
        steps = UI_SCRIPT.get(name)
        if steps is None:
            self.problem("unexpected stage " + name)
            raise UiStepFailure(name)
        for step in steps:
            kind = step[0]
            if kind == "wait":
                self.wait_for(step[1])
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
            elif kind == "restored":
                after = attributes(self.slave)
                if not restored(self.before, after):
                    self.problem(f"terminal attributes not restored at {name}: {self.before} -> {after}")
                self.acknowledge(b"restored\n")
            else:
                raise ValueError("unknown UI step " + kind)


def run_ui(launcher: list[str], program: Path, cwd: Path, env: dict[str, str],
           timeout: float = 240) -> Result:
    """Run the real std:ui acceptance program under an isolated controlling pseudoterminal."""
    result = Result()
    session = _UiSession(result, timeout)
    try:
        session.start([*launcher, *grant_options(), str(program)], cwd, env)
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
    if UI_PASS_MARKER not in result.stdout.decode("utf-8", "replace").splitlines():
        result.problems.append("missing " + UI_PASS_MARKER)
    if tuple(result.stages) != UI_STAGES:
        result.problems.append(f"stages {result.stages} != {list(UI_STAGES)}")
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
        if mouse_enabled(result.screen[session.mouse_close_offset:]):
            result.problems.append("subsequent default acquisition enabled mouse reporting")
    if result.returncode != 0:
        result.problems.append(f"exit {result.returncode}")
    if term == "vt100" and mouse_enabled(result.screen):
        result.problems.append("unsupported acquisition enabled mouse reporting")
    if marker is not None and marker not in stdout.splitlines():
        result.problems.append("missing " + marker)
    if expected_stages is not None and tuple(result.stages) != expected_stages:
        result.problems.append(f"stages {result.stages} != {list(expected_stages)}")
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
    result = run_screen(arguments.launcher, arguments.program.resolve(), Path.cwd(),
                        dict(os.environ))
    sys.stdout.write(result.diagnostics())
    return 0 if result.ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
