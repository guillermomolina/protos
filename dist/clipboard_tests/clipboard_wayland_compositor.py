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

"""Test-only interoperability of std:clipboard with a real Wayland compositor.

Used through the facade of ``dist/clipboard_tests/clipboard_wayland.py``. ``run_compositor``
starts an isolated headless ``sway`` (XWayland disabled, pixman renderer)
with a private 0700 ``XDG_RUNTIME_DIR`` and ``HOME``, and exercises the real
program with the external ``wl-copy`` and ``wl-paste`` tools. The user's
desktop session is never consulted: ``WAYLAND_DISPLAY``, ``WAYLAND_SOCKET``,
``DISPLAY`` and ``SWAYSOCK`` are removed from every child environment.
Without those tools the case is UNSUPPORTED, never PASS; nothing is
installed or downloaded. The compositor's and the program's output go to
files, never to unattended pipes.
"""

from __future__ import annotations

import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import time

from .clipboard_wayland import (EXTERNAL, LARGE, STEP_TIMEOUT, TEXT, UNICODE, Result,
                               ScenarioFailure, finish, grant_options, isolated)


def compositor_tools() -> list[str]:
    """The external tools the real-compositor case needs that are missing."""
    return [tool for tool in ("sway", "wl-copy", "wl-paste") if shutil.which(tool) is None]


def _wayland_socket(runtime: Path) -> Path | None:
    """A listening socket the isolated compositor created, never a lock file."""
    for path in sorted(runtime.glob("wayland-*")):
        if not path.name.endswith(".lock") and stat.S_ISSOCK(path.lstat().st_mode):
            return path
    return None


def run_compositor(launcher: list[str], program: Path, marker: str, cwd: Path, env: dict[str, str],
                   timeout: float = 600) -> Result:
    """Run the interoperability program under an isolated headless sway."""
    result = Result()
    runtime = Path(tempfile.mkdtemp(prefix="protos-clipboard-runtime-"))
    os.chmod(runtime, 0o700)
    config = runtime / "sway.config"
    config.write_text("xwayland disable\n", encoding="utf-8")
    diagnostics = runtime / "sway.log"
    program_stdout = runtime / "program.stdout"
    program_stderr = runtime / "program.stderr"
    base = isolated(env)
    base.update({"XDG_RUNTIME_DIR": str(runtime), "HOME": str(runtime), "WLR_BACKENDS": "headless",
                 "WLR_RENDERER": "pixman", "WLR_LIBINPUT_NO_DEVICES": "1"})
    # External compositor utilities use the harness PATH, not the
    # guest's deliberately restricted runtime PATH.
    tool_base = dict(base, PATH=os.environ.get("PATH", os.defpath))
    compositor: subprocess.Popen | None = None
    copies: list[subprocess.Popen] = []
    program_process: subprocess.Popen | None = None
    try:
        executables = {name: shutil.which(name)
                       for name in ("sway", "wl-copy", "wl-paste")}
        if not all(executables.values()):
            raise ScenarioFailure("missing external compositor tools")
        with open(diagnostics, "wb") as log:
            compositor = subprocess.Popen([executables["sway"], "-c", str(config)], env=tool_base, stdin=subprocess.DEVNULL,
                                          stdout=log, stderr=log)
        deadline = time.monotonic() + STEP_TIMEOUT
        wayland = _wayland_socket(runtime)
        while wayland is None:
            if time.monotonic() > deadline or compositor.poll() is not None:
                raise ScenarioFailure("isolated compositor did not start")
            time.sleep(0.05)
            wayland = _wayland_socket(runtime)
        tools = dict(tool_base, WAYLAND_DISPLAY=wayland.name)

        def copy(data: bytes) -> None:
            process = subprocess.Popen([executables["wl-copy"], "--foreground", "--type", TEXT], env=tools,
                                       stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
                                       stderr=subprocess.DEVNULL)
            copies.append(process)
            process.stdin.write(data)
            process.stdin.close()
            result.log.append(f"copied {len(data)} octets")

        def clear() -> None:
            cleared = subprocess.run([executables["wl-copy"], "--clear"], env=tools, stdin=subprocess.DEVNULL,
                                     capture_output=True, timeout=STEP_TIMEOUT)
            if cleared.returncode != 0:
                raise ScenarioFailure(f"wl-copy --clear exited {cleared.returncode}")
            result.log.append("cleared")

        def paste_until(expected: bytes, count: int = 1) -> None:
            """Exact octets of the requested MIME type with exit status 0,
            count times, each within an absolute limit."""
            for attempt in range(count):
                limit = time.monotonic() + STEP_TIMEOUT
                last = "nothing"
                while True:
                    remaining = limit - time.monotonic()
                    if remaining <= 0:
                        raise ScenarioFailure(f"paste {attempt} of {len(expected)} octets: {last}")
                    try:
                        pasted = subprocess.run([executables["wl-paste"], "--no-newline", "--type", TEXT], env=tools,
                                                stdin=subprocess.DEVNULL, capture_output=True,
                                                timeout=remaining)
                    except subprocess.TimeoutExpired:
                        continue
                    if pasted.returncode == 0 and pasted.stdout == expected:
                        break
                    last = (f"exit {pasted.returncode}, {len(pasted.stdout)} octets; "
                            f"stderr={pasted.stderr[-1000:]!r}")
                    if program_process is not None and program_process.poll() is not None:
                        raise ScenarioFailure(
                            f"the program ended early with exit {program_process.returncode}; "
                            f"expected paste of {len(expected)} octets, "
                            f"attempt {attempt + 1}/{count}; last paste: {last}")
                    time.sleep(0.1)
            result.log.append(f"pasted {len(expected)} octets {count} times")

        copy(EXTERNAL.encode("utf-8"))
        paste_until(EXTERNAL.encode("utf-8"))
        with open(program_stdout, "wb") as out, open(program_stderr, "wb") as err:
            program_process = subprocess.Popen(
                [*launcher, *grant_options(), str(program), str(wayland)], cwd=cwd, env=base,
                stdin=subprocess.DEVNULL, stdout=out, stderr=err)
        paste_until(UNICODE, 2)
        copy(b"ack-1")
        paste_until(LARGE)
        copy(b"ack-2")
        paste_until(b"ack-2-observed")
        clear()
        paste_until(b"absence-observed")
        final = b"external-survives-close"
        copy(final)
        returncode = program_process.wait(timeout=timeout)
        finish(result, returncode, program_stdout.read_bytes(), program_stderr.read_bytes(), marker)
        # Closing the Clipboard kept the selection another client owns; its
        # owner is still alive.
        paste_until(final)
    except (OSError, subprocess.SubprocessError, ScenarioFailure) as error:
        result.problems.append(f"harness: {type(error).__name__}: {error}")
    finally:
        if program_process is not None:
            if program_process.poll() is None:
                result.log.append("terminating unfinished guest during cleanup")
                program_process.kill()
            result.returncode = program_process.wait()
            result.stdout = program_stdout.read_bytes() if program_stdout.exists() else b""
            result.stderr = program_stderr.read_bytes() if program_stderr.exists() else b""
        for process in copies:
            if process.poll() is None:
                process.kill()
            process.wait()
        if compositor is not None:
            compositor.terminate()
            try:
                compositor.wait(10)
            except subprocess.TimeoutExpired:
                compositor.kill()
                compositor.wait()
        if diagnostics.exists():
            result.log.append(diagnostics.read_text(encoding="utf-8", errors="replace")[-4000:])
        shutil.rmtree(runtime, ignore_errors=True)
    return result
