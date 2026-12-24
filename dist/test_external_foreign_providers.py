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

"""I085-B: external foreign providers exercised from Protos programs.

Extracts the portable JVM distribution built by ``make dist``, compiles the
three external plugin fixtures under ``protos/tests/foreign-provider/plugins``
against the extracted ``lib/protos.jar`` only, keeps the plugin JARs outside
the installation, and runs the ``.protos`` programs in that directory through
the extracted ``bin/protos`` as independent OS processes. Behavioral
assertions live in the ``.protos`` files; this runner only checks exit codes,
markers, provider trace lines, and that the installation is left unmodified.

I144 extends the same run with the optional external FFM provider
(``providers/ffm``), built by ``dist/build_ffm_provider.py`` against the same
extracted ``lib/protos.jar`` and passed only with ``--foreign-provider-path``:
real shared SQLite when present, the denial cases, and the absence of implicit
authorization. Native library authorization is default-off: every case that
loads a library also passes exactly the ``--allow-library alias=target``
options it needs (``sqlite3=libsqlite3.so.0`` for SQLite), and the negative
cases prove that provider presence alone authorizes nothing. The two-library
case compiles ``native/ffi_test.c`` and ``native/ffi_second.c`` under the
runner's work directory and authorizes both by absolute path under the same
distributable JAR. I174 adds, under the same distributable JAR, the pure
declarative layout program (``ffm-layouts.protos``, no library grant) and the
fixed-width scalar and C-measured layout program
(``ffm-scalar-layout-abi.protos``), which authorizes both compiled fixtures
and calls the same registered scalar shape through each of them, and the
typed native pointer program (``ffm-pointers.protos``) and the bounded native
memory program (``ffm-native-memory.protos``) and the by-value group programs
(``ffm-groups.protos``, ``ffm-groups-unregistered-jvm.protos``) and the
explicit variadic programs (``variadic/ffm-variadic.protos``,
``variadic/ffm-variadic-unregistered-jvm.protos``) under the same grants, and a
native allocation program (``ffm-native-memory-no-library.protos``) with the
provider configured and no library grant. The ``ffi-test`` ABI fixture (``ffm-abi.protos``) is run by
the Java test host ``ProtosI144FfmFixtureAbiTest``. Missing platform support or
shared SQLite is reported as UNSUPPORTED, never as PASS. The I144 tutorials
and examples (``protos/tutorials``, ``protos/examples/ffi``) run from their
real paths against the same JAR; they validate by assertion and must exit 0
with empty stdout and stderr.

I205 runs ``std:clipboard`` under the same provider JAR: denial and argument
admission without a grant, then, with exactly the grant ``libc=libc.so.6``,
the protocol and publication programs against the scripted test-only
compositor of ``dist/clipboard_tests/clipboard_wayland.py`` and the interoperability program
under an isolated headless ``sway`` with the external ``wl-copy``/``wl-paste``
tools. Without those tools the compositor case is UNSUPPORTED, never PASS.

LIB032 runs ``std:terminal/screen`` under the same provider JAR: denial
without terminal grants, absence of a controlling terminal, and the real
program under an isolated controlling pseudoterminal through the shared
test-only harness ``dist/terminal_screen_pty.py``, with exactly the grants
``ncursesw=libncursesw.so.6`` and ``libc=libc.so.6``. A host without the system
``libncursesw.so.6`` reports the terminal cases as UNSUPPORTED, never PASS.

Before any I144/I169 case, two minimal launcher invocations (no provider, no
library) confirm that the extracted archive implements the I169 option
contract; a stale archive is an explicit I169_DISTRIBUTION_BASELINE failure
and no native case is attempted. Launcher parsing and rejection cases need no
native support and are never UNSUPPORTED for platform reasons; they run under
a shorter timeout, and a timeout is reported as FAIL for that command.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import selectors
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import zipfile

import build_ffm_provider
from clipboard_tests import clipboard_wayland
import terminal_screen_pty

ROOT = Path(__file__).resolve().parents[1]
CASES = ROOT / "protos" / "tests" / "foreign-provider"
# I144 learning material: assertion-validated, no marker, run from real paths.
I144_LEARNING = (
    ("I144_LIB028_PUBLIC_VERSION", ROOT / "protos" / "examples" / "ffi" / "sqlite-version-public.protos"),
    ("I144_DOC023_PUBLIC_BINDINGS", ROOT / "protos" / "tutorials" / "08-language-interactions"
     / "09-public-ffi-bindings.protos"),
    ("I144_DOC023_PUBLIC_OWNERSHIP", ROOT / "protos" / "tutorials" / "12-system-resources"
     / "05-public-ffi-owned-out.protos"),
    ("I144_DOC023_PUBLIC_COMPLETE", ROOT / "protos" / "examples" / "ffi"
     / "sqlite-complete-public.protos"),
    ("I144_DOC023_PUBLIC_NUMERIC_QUERY", ROOT / "protos" / "examples" / "ffi"
     / "sqlite-numeric-query-public.protos"),
    ("I144_TUTORIAL_BASIC", ROOT / "protos" / "tutorials" / "08-language-interactions"
     / "07-ffi-provider-basics.protos"),
    ("I144_TUTORIAL_LIFETIME", ROOT / "protos" / "tutorials" / "12-system-resources"
     / "04-ffi-ownership-and-borrows.protos"),
    ("I144_EXAMPLE_VERSION", ROOT / "protos" / "examples" / "ffi" / "sqlite-version.protos"),
    ("I144_EXAMPLE_QUERY", ROOT / "protos" / "examples" / "ffi" / "sqlite-memory-query.protos"),
)
# LIB029 assertions stay in Protos; runner keys distinguish native availability
# from behavioral acceptance and from the provider-free import/denial case.
LIB029_CASES = (
    ("LIB029_QUERY", "sqlite-query.protos", "LIB029-QUERY-PASS"),
    ("LIB029_ROWS", "sqlite-rows.protos", "LIB029-ROWS-PASS"),
    ("LIB029_LIFECYCLE", "sqlite-lifecycle.protos", "LIB029-LIFECYCLE-PASS"),
    ("LIB029_DENIED", "sqlite-denied.protos", "LIB029-DENIED-PASS"),
)
# LIB030 real-SQLite extension: TEXT/BLOB input, statement reuse and complete
# single-statement SQL admission, through the same authorized provider JAR.
LIB030_CASES = (
    ("LIB030_BIND_TEXT_BLOB", "sqlite-bind-text-blob.protos", "LIB030-BIND-TEXT-BLOB-PASS"),
    ("LIB030_STATEMENT_REUSE", "sqlite-statement-reuse.protos", "LIB030-STATEMENT-REUSE-PASS"),
    ("LIB030_SQL_ADMISSION", "sqlite-sql-admission.protos", "LIB030-SQL-ADMISSION-PASS"),
    # Exact 16 MiB / 16 MiB + 1 input policy; separate because it builds large values.
    ("LIB030_INPUT_LIMITS", "sqlite-input-limits.protos", "LIB030-INPUT-LIMITS-PASS"),
)
# Each scenario owns its own SQLite file inside Runner.work. Reopen/recovery
# phases always invoke independent Protos processes against that same file.
LIB031_CASES = (
    ("LIB031_LOCAL", "local"),
    ("LIB031_REOPEN", "reopen"),
    ("LIB031_READ_ONLY", "readOnly"),
    ("LIB031_OPEN_MODES", "missing"),
    ("LIB031_LOCKING", "locked"),
    ("LIB031_RECOVERY", "recover"),
    ("LIB031_EXAMPLE", "example"),
    ("LIB031_TUTORIAL", "tutorial"),
    ("LIB031_WAL_EXAMPLE", "walExample"),
)
LIB029_LEARNING = (
    ("LIB029_EXAMPLE", ROOT / "protos/examples/ffi/sqlite-library.protos"),
    ("LIB029_TUTORIAL", ROOT / "protos/tutorials/12-system-resources/05-sqlite-protos-first.protos"),
)
# DOC024 public std:sqlite learning programs: silent, assertion-validated,
# run from their real paths through the same authorized provider JAR.
DOC024_LEARNING = (
    ("DOC024_TUTORIAL_SQLITE_LIFECYCLE",
     ROOT / "protos/tutorials/12-system-resources/06-sqlite-query-lifecycle.protos"),
    ("DOC024_EXAMPLE_NUMERIC", ROOT / "protos/examples/ffi/sqlite-prepared-numeric.protos"),
    ("DOC024_EXAMPLE_COPIED_VALUES", ROOT / "protos/examples/ffi/sqlite-copied-values.protos"),
)
SERVICE = "META-INF/services/com.guillermomolina.protos.spi.foreign.ProtosForeignProviderPlugin"
TRACE = "I085-B-TRACE "
OPAQUE = "i085b-opaque"
LIBC = "i085b-libc"
JAVA = "i085b-java"
TIMEOUT = 120
# CLI usage errors are rejected before any program or Tool runs; they get a shorter bound.
USAGE_TIMEOUT = 30
# Exact load name the host authorizes for SQLite cases; passed unchanged to the loader.
SQLITE_GRANT = ("sqlite3=libsqlite3.so.0",)
SECOND_MARKER_TEXT = "PROTOS-FFI-SECOND-MARKER\n"
R1_PUBLIC_API_MARKER = "FFM-R1-PUBLIC-API-PASS"


def prepare_r1_public_api(source: Path, target: Path) -> Path:
    """Adapt the complete R1 fixture in runner-owned temporary storage only.

    Keep the final retained-resource object and every assertion. The specialized
    JVM host remains responsible for its separate session-close diagnostics.
    """
    original = source.read_bytes().decode("utf-8")
    declaration = 'native: import("ffi-test:ffi_test")'
    if original.count(declaration) != 1:
        raise ValueError("R1 fixture must contain exactly one test-provider import")
    if source.resolve() == target.resolve():
        raise ValueError("R1 adaptation must not overwrite its source fixture")
    adapted = original.replace(declaration, 'native: import("ffi:first")', 1)
    target.write_bytes((adapted + '\nprint("' + R1_PUBLIC_API_MARKER + '")\n').encode("utf-8"))
    return target


PASS, FAIL, UNSUPPORTED = "PASS", "FAIL", "UNSUPPORTED"
# protos test --tui acceptance results: one per PTY scenario, plus no terminal.
I202_KEYS = (
    *("I202_TEST_TOOL_TUI_" + scenario.upper().replace("-", "_")
      for scenario in terminal_screen_pty.TEST_TOOL_SCENARIOS),
    "I202_TEST_TOOL_TUI_REPOSITORY_ROUTES",
    "I202_TEST_TOOL_TUI_NO_TTY",
)

I211_KEYS = tuple("I211_STANDALONE_" + name.upper().replace("-", "_")
                  for name in terminal_screen_pty.STANDALONE_SCENARIOS)

I211_NONTERMINAL_KEYS = tuple("I211_STANDALONE_" + name.upper().replace("-", "_")
                              for name in terminal_screen_pty.STANDALONE_NONTERMINAL)
I211_TERMINAL_KEYS = tuple(key for key in I211_KEYS if key not in I211_NONTERMINAL_KEYS)

I214_KEYS = tuple("I214_SCREEN_COLORS_" + term.upper().replace("-", "_")
                  for term in terminal_screen_pty.COLOR_PROFILES)

I213_COLOR_KEYS = tuple(
    "I213_DESKTOP_COLORS_" + term.upper().replace("-", "_")
    for term in terminal_screen_pty.DESKTOP_COLOR_PROFILES
)

# One key per declared profile and per special scenario, derived together.
I216_CURSOR_SCENARIOS = (*terminal_screen_pty.CURSOR_PROFILES, *terminal_screen_pty.CURSOR_SPECIAL)
I216_CURSOR_KEYS = tuple("I216_MANAGED_" + scenario.upper().replace("-", "_")
                         for scenario in I216_CURSOR_SCENARIOS)

RESULT_KEYS = (
    "PROTOS_CLASSFILE_BASELINE",
    "EXTERNAL_JAR_COMPILE",
    "PORTABLE_JVM_LAUNCH",
    "PROTOS_OPAQUE_PROVIDER",
    "PROTOS_NATIVE_FFM_PROVIDER",
    "PROTOS_MULTIPLE_PROVIDERS",
    "PROTOS_JAVA_MATH_PROVIDER",
    "PROTOS_JAVA_DATE_PROVIDER",
    "NO_PROVIDER_NEGATIVE",
    "DEFAULT_ZERO_DISCOVERY",
    "UNUSED_PROVIDER_NO_SESSION",
    "DISTRIBUTION_UNMODIFIED",
    "I144_LIB028_PUBLIC_VERSION",
    "I144_DOC023_PUBLIC_BINDINGS",
    "I144_DOC023_PUBLIC_OWNERSHIP",
    "I144_DOC023_PUBLIC_COMPLETE",
    "I144_DOC023_PUBLIC_NUMERIC_QUERY",
    "I144_FFM_PROVIDER_JAR",
    "I144_FFM_SQLITE",
    "I144_FFM_DENIED",
    "I144_NO_IMPLICIT_AUTHORIZATION",
    "I144_UNUSED_NO_SESSION",
    "I144_ARBITRARY_ALIAS_DENIED",
    "I144_TUTORIAL_BASIC",
    "I144_TUTORIAL_LIFETIME",
    "I144_EXAMPLE_VERSION",
    "I144_EXAMPLE_QUERY",
    "LIB029_MISSING",
    "I169_DISTRIBUTION_BASELINE",
    "I169_PROVIDER_ABSENT",
    "I169_ALLOWLIST_DENIED",
    "I169_UNAUTHORIZED_ALIAS",
    "I169_LIBRARY_UNAVAILABLE",
    "I169_CLI_INVALID_OPTIONS",
    "I169_TOOLS_DENIED",
    "I169_TWO_LIBRARIES",
    "I174_FFM_LAYOUTS",
    "I174_FFM_R1_PUBLIC_API",
    "I174_FFM_SCALAR_LAYOUT_ABI",
    "I174_FFM_ROOT_ACTOR",
    "I174_FFM_POINTERS",
    "I174_FFM_NATIVE_MEMORY",
    "I174_FFM_NATIVE_MEMORY_NO_LIBRARY",
    "I174_FFM_GROUPS",
    "I174_FFM_GROUPS_UNREGISTERED_JVM",
    "I195_FFM_VARIADIC",
    "I195_FFM_VARIADIC_UNREGISTERED_JVM",
    "LIB032_SCREEN_DENIED",
    "LIB032_SCREEN_NO_TTY",
    "LIB032_SCREEN_PTY",
    "LIB032_SCREEN_MOUSE_UNSUPPORTED",
    *I214_KEYS,
    "LIB034_SCREEN_IGNORED_WINCH",
    "LIB034_SCREEN_HOST_HANDLER",
    "I201_UI_PTY",
    "I213_DESKTOP_PTY",
    *I213_COLOR_KEYS,
    *I216_CURSOR_KEYS,
    *I202_KEYS,
    *I211_KEYS,
    "I205_CLIPBOARD_DENIED",
    "I205_CLIPBOARD_PROTOCOL",
    "I205_CLIPBOARD_PUBLISH",
    "I205_CLIPBOARD_SCREEN",
    "I205_CLIPBOARD_COMPOSITOR",
    *(key for key, _, _ in LIB029_CASES),
    *(key for key, _, _ in LIB030_CASES),
    *(key for key, _ in LIB031_CASES),
    *(key for key, _ in LIB029_LEARNING),
    *(key for key, _ in DOC024_LEARNING),
)
SQLITE_CANDIDATES = (
    "/usr/lib/x86_64-linux-gnu/libsqlite3.so.0",
    "/lib/x86_64-linux-gnu/libsqlite3.so.0",
    "/usr/lib64/libsqlite3.so.0",
    "/usr/lib/libsqlite3.so.0",
)


class Runner:
    def __init__(self, work: Path, java_home: Path | None) -> None:
        self.work = work
        self.evidence = work / "evidence"
        self.evidence.mkdir()
        self.java_home = java_home
        self.results: dict[str, str] = {}
        self.case_results: dict[str, str] | None = None
        self.notes: dict[str, list[str]] = {}
        self.tested_provider: Path | None = None
        self.tested_provider_digest: str | None = None
        self.prebuilt_provider: Path | None = None
        self.prebuilt_provider_digest: str | None = None

    def record(self, key: str, status: str, note: str | None = None) -> None:
        # A key checked by several runs keeps its worst outcome.
        for results in (self.results, self.case_results):
            if results is None:
                continue
            previous = results.get(key)
            if previous != FAIL and not (previous == UNSUPPORTED and status == PASS):
                results[key] = status
        if note:
            self.notes.setdefault(key, []).append(note)

    def tool(self, name: str) -> str:
        if self.java_home is not None:
            return str(self.java_home / "bin" / name)
        found = shutil.which(name)
        if found is None:
            raise SystemExit(f"error: {name} not found on PATH; set JAVA_HOME")
        return found

    def environment(self, extra: dict[str, str] | None = None) -> dict[str, str]:
        env = {k: v for k, v in os.environ.items() if k not in ("CLASSPATH", "PROTOS_HOME")}
        if self.java_home is not None:
            env["JAVA_HOME"] = str(self.java_home)
        env.update(extra or {})
        return env

    def run(self, label: str, command: list[str], cwd: Path, env: dict[str, str],
            timeout: int = TIMEOUT):
        try:
            completed = subprocess.run(
                command, cwd=cwd, env=env, capture_output=True, text=True, timeout=timeout
            )
        except subprocess.TimeoutExpired as expired:
            (self.evidence / f"{label}.log").write_text(
                f"$ {' '.join(command)}\ntimeout after {timeout}s\n",
                encoding="utf-8",
            )
            raise expired
        log = self.evidence / f"{label}.log"
        log.write_text(
            f"$ {' '.join(command)}\nexit={completed.returncode}\n"
            f"--- stdout\n{completed.stdout}--- stderr\n{completed.stderr}",
            encoding="utf-8",
        )
        return completed


def java_major(command: list[str]) -> int | None:
    try:
        completed = subprocess.run(command, capture_output=True, text=True, timeout=60)
    except OSError:
        return None
    match = re.search(r'(?:version "|javac )(\d+)', completed.stdout + completed.stderr)
    return int(match.group(1)) if match else None


def classfile_major(bytecode: bytes) -> int:
    if len(bytecode) < 8 or bytecode[:4] != bytes.fromhex("CAFEBABE"):
        raise ValueError("invalid Java classfile header")
    return int.from_bytes(bytecode[6:8], "big")


def locate_archive(explicit: str | None) -> Path:
    if explicit:
        archive = Path(explicit).resolve()
    else:
        # The packaged project version selects the archive, as bin/protos does in checkout mode.
        properties = ROOT / "target" / "maven-archiver" / "pom.properties"
        versions = [
            line.split("=", 1)[1].strip()
            for line in (properties.read_text(encoding="utf-8").splitlines()
                         if properties.is_file() else [])
            if line.startswith("version=")
        ]
        if not versions:
            raise SystemExit(f"error: no packaged version in {properties}; run 'mvn package'")
        archive = ROOT / "target" / "distributions" / f"protos-{versions[0]}-posix-jvm.zip"
    if not archive.is_file():
        raise SystemExit(f"error: portable archive not found: {archive}")
    return archive


def extract(archive: Path, target: Path) -> Path:
    with zipfile.ZipFile(archive) as zf:
        for info in zf.infolist():
            path = Path(zf.extract(info, target))
            mode = (info.external_attr >> 16) & 0o777
            if mode and not info.is_dir():
                path.chmod(mode)
    roots = [p for p in target.iterdir() if p.is_dir()]
    if len(roots) != 1 or not (roots[0] / "bin" / "protos").is_file():
        raise SystemExit(f"error: unexpected portable archive layout in {archive}")
    return roots[0]


def snapshot(tree: Path) -> dict[str, str]:
    return {
        str(path.relative_to(tree)): hashlib.sha256(path.read_bytes()).hexdigest()
        for path in sorted(tree.rglob("*"))
        if path.is_file()
    }


def build_plugin(runner: Runner, name: str, release: int, protos_jar: Path, out: Path) -> Path | None:
    source_root = CASES / "plugins" / name
    classes = runner.work / "classes" / name
    classes.mkdir(parents=True)
    sources = sorted(str(p) for p in (source_root / "src").rglob("*.java"))
    completed = runner.run(
        f"compile-{name}",
        [runner.tool("javac"), "--release", str(release), "-proc:none",
         "-classpath", str(protos_jar), "-d", str(classes), *sources],
        runner.work,
        runner.environment(),
    )
    if completed.returncode != 0:
        runner.record("EXTERNAL_JAR_COMPILE", FAIL, f"{name}: javac exit {completed.returncode}")
        return None
    compiled_classes = sorted(classes.rglob("*.class"))
    if not compiled_classes:
        runner.record("EXTERNAL_JAR_COMPILE", FAIL, f"{name}: no classfiles")
        return None

    expected_major = release + 44
    for compiled in compiled_classes:
        try:
            actual_major = classfile_major(compiled.read_bytes())
        except ValueError as failure:
            runner.record(
                "EXTERNAL_JAR_COMPILE",
                FAIL,
                f"{name}: {compiled.name}: {failure}",
            )
            return None
        if actual_major != expected_major:
            runner.record(
                "EXTERNAL_JAR_COMPILE",
                FAIL,
                f"{name}: {compiled.name}: expected classfile "
                f"{expected_major}, found {actual_major}",
            )
            return None

    jar = out / f"{name}-provider.jar"
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as zf:
        for path in compiled_classes:
            zf.write(path, path.relative_to(classes).as_posix())
        zf.write(source_root / SERVICE, SERVICE)
    runner.record("EXTERNAL_JAR_COMPILE", PASS)
    return jar


def traces(stderr: str) -> list[str]:
    return [line[len(TRACE):] for line in stderr.splitlines() if line.startswith(TRACE)]


def other_stderr(stderr: str) -> list[str]:
    return [line for line in stderr.splitlines() if line and not line.startswith(TRACE)]


def check_ffm_program(
    runner: Runner,
    key: str,
    install: Path,
    program: str,
    jar: Path,
    marker: str,
    libraries: tuple[str, ...] = (),
    arguments: tuple[str, ...] = (),
    report_progress: bool = True,
    evidence_suffix: str = "",
) -> None:
    """Runs one program with exactly the FFM provider JAR and the given library grants."""
    check_program(runner, key, install, program, [jar], marker, [],
                  library_options(libraries), list(arguments), report_progress, evidence_suffix)


def library_options(libraries: tuple[str, ...]) -> list[str]:
    """Explicit ``--allow-library`` options, one per ``alias=target`` grant."""
    options: list[str] = []
    for grant in libraries:
        options += ["--allow-library", grant]
    return options


def terminate_sqlite_writer(runner: Runner, key: str, install: Path,
                            provider: Path, database: Path) -> None:
    """Wait for an uncommitted-write acknowledgment, then kill and reap the JVM.

    This verifies process-termination recovery, not physical power-loss safety.
    Readiness is pipe-driven and bounded; no timing sleep stands in for a signal.
    """
    command = [str(install / "bin" / "protos"), "--foreign-provider-path", str(provider),
               *library_options(SQLITE_GRANT), str(CASES / "sqlite-durable.protos"),
               "crashWriter", str(database)]
    log = runner.evidence / f"{key.lower()}-crash-writer.log"
    stderr_log = runner.evidence / f"{key.lower()}-crash-writer.stderr"
    output = bytearray()
    child = None
    primary_failure = None
    cleanup_failures = []
    try:
        with stderr_log.open("wb") as stderr:
            child = subprocess.Popen(command, cwd=runner.work, env=runner.environment(),
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=stderr, start_new_session=True)
            try:
                deadline = time.monotonic() + TIMEOUT
                with selectors.DefaultSelector() as ready:
                    ready.register(child.stdout, selectors.EVENT_READ)
                    while b"\n" not in output:
                        remaining = deadline - time.monotonic()
                        if remaining <= 0 or not ready.select(remaining):
                            raise TimeoutError("uncommitted SQLite writer did not acknowledge readiness")
                        chunk = os.read(child.stdout.fileno(), 4096)
                        if not chunk:
                            raise RuntimeError("SQLite writer exited before readiness")
                        output.extend(chunk)
                        if len(output) > 4096:
                            raise RuntimeError("unexpected SQLite writer output")
                if bytes(output) != b"LIB031-UNCOMMITTED\n" or child.poll() is not None:
                    raise RuntimeError("SQLite writer did not remain alive after its uncommitted write")
                # Kill the launcher's entire process group, including a JVM if
                # a launcher ever stops using exec. Always reap the direct child.
                os.killpg(child.pid, signal.SIGKILL)
                remainder, _ = child.communicate(timeout=USAGE_TIMEOUT)
                output.extend(remainder)
                if child.returncode != -signal.SIGKILL:
                    raise RuntimeError(f"unexpected writer termination: {child.returncode}")
                if bytes(output) != b"LIB031-UNCOMMITTED\n":
                    raise RuntimeError("unexpected output after uncommitted-write acknowledgment")
            except BaseException as failure:
                primary_failure = failure
                raise
            finally:
                # Attempt every cleanup step without hiding the readiness or
                # termination failure that made this phase fail.
                for cleanup in (
                    lambda: os.killpg(child.pid, signal.SIGKILL),
                    lambda: child.wait(timeout=USAGE_TIMEOUT),
                    child.stdin.close,
                    child.stdout.close,
                ):
                    try:
                        cleanup()
                    except ProcessLookupError:
                        pass
                    except Exception as failure:
                        cleanup_failures.append(failure)
                if cleanup_failures:
                    if primary_failure is None:
                        primary_failure = cleanup_failures[0]
                        raise primary_failure
        if stderr_log.read_bytes():
            raise RuntimeError("unexpected SQLite crash writer stderr")
    except BaseException as failure:
        primary_failure = failure
        raise
    finally:
        try:
            log.write_text(f"$ {' '.join(command)}\nexit={child.returncode if child else 'not started'}\n"
                           f"--- stdout\n{output.decode('utf-8', errors='replace')}\n"
                           f"--- failure\n{primary_failure!r}\n"
                           f"--- cleanup failures\n{cleanup_failures!r}\n", encoding="utf-8")
        except Exception:
            if primary_failure is None:
                raise


def check_lib031(runner: Runner, key: str, scenario: str, install: Path, provider: Path) -> None:
    """Compose existing FFM invocations; any behavioral/harness failure is FAIL."""
    database = runner.work / f"{key.lower()}.sqlite"

    def run(mode: str) -> bool:
        check_ffm_program(runner, key, install, "sqlite-durable.protos", provider,
                          "LIB031-DURABLE-PASS", SQLITE_GRANT, (mode, str(database)),
                          report_progress=False, evidence_suffix=f"-{mode}")
        return runner.results.get(key) == PASS

    programs = {
        "example": "protos/examples/ffi/sqlite-durable.protos",
        "tutorial": "protos/tutorials/12-system-resources/07-sqlite-durable-transactions.protos",
        "walExample": "protos/examples/ffi/sqlite-wal.protos",
    }
    try:
        if scenario in ("local", "missing"):
            run(scenario)
        elif scenario in programs:
            command = [str(install / "bin" / "protos"), "--foreign-provider-path", str(provider),
                       *library_options(SQLITE_GRANT),
                       str(ROOT / programs[scenario]), str(database)]
            for index in range(2):
                completed = runner.run(f"{key.lower()}-{index}", command,
                                       runner.work, runner.environment())
                if completed.returncode or completed.stdout or completed.stderr:
                    raise RuntimeError(f"{scenario} run {index}: exit={completed.returncode}, "
                                       f"stdout={completed.stdout!r}, stderr={completed.stderr!r}")
            runner.record(key, PASS)
        elif run("seed"):
            if scenario == "reopen":
                run("verify")
            elif scenario == "readOnly":
                run("readOnly")
            elif scenario == "locked":
                # External instrumentation only: all round trips and recovery
                # assertions still execute in independent Protos processes.
                import sqlite3

                lock = sqlite3.connect(database, timeout=0, isolation_level=None)
                try:
                    lock.execute("BEGIN IMMEDIATE")
                    lock.execute("UPDATE samples SET n=n")
                    if not run("locked"):
                        return
                finally:
                    lock.close()
                run("verify")
            elif scenario == "recover":
                terminate_sqlite_writer(runner, key, install, provider, database)
                run("recover")
            else:
                raise ValueError(f"unknown SQLite scenario {scenario}")
    except Exception as failure:
        runner.record(key, FAIL, f"{type(failure).__name__}: {failure}")
    finally:
        # The plan contains one logical case even when several OS processes
        # contribute evidence. Preserve one progress event and every phase log.
        problems = [] if runner.results.get(key) == PASS else ["SQLite scenario failed"]
        report(f"sqlite-{scenario}", [provider], problems)


def check_ffm_silent(runner: Runner, key: str, install: Path, source: Path, jar: Path,
                     libraries: tuple[str, ...] = ()) -> None:
    """Runs one assertion-validated program: exit 0, no stdout, no stderr."""
    command = [str(install / "bin" / "protos"), "--foreign-provider-path", str(jar),
               *library_options(libraries), str(source)]
    label = f"{key.lower()}-{source.stem}"
    completed = runner.run(label, command, runner.work, runner.environment())
    problems = []
    if completed.returncode != 0:
        problems.append(f"exit {completed.returncode}")
    if completed.stdout:
        problems.append(f"stdout {completed.stdout!r}")
    if traces(completed.stderr):
        problems.append(f"traces {traces(completed.stderr)} != []")
    if other_stderr(completed.stderr):
        problems.append("unexpected stderr")
    report(source.name, [jar], problems)
    runner.record(key, FAIL if problems else PASS, f"{label}: {'; '.join(problems)}" if problems else None)


def shared_sqlite() -> str | None:
    for candidate in SQLITE_CANDIDATES:
        if Path(candidate).exists():
            return candidate
    return None


# I169 cases that only exercise launcher parsing and rejection: no provider, library,
# Linux, JDK 25 or C compiler is needed, so they never become UNSUPPORTED for those reasons.
I169_PARSE_KEYS = ("I169_DISTRIBUTION_BASELINE", "I169_CLI_INVALID_OPTIONS", "I169_TOOLS_DENIED")


def native_keys() -> list[str]:
    """Result keys that need the native FFM provider (Linux x86_64, JDK 25)."""
    return [key for key in RESULT_KEYS
            if (key.startswith(("I144_", "I169_", "I174_", "I195_", "DOC024_", "LIB030_", "LIB031_",
                                "LIB032_", "LIB034_", "I201_", "I202_", "I205_", "I211_",
                                "I213_", "I214_"))
                or (key.startswith("LIB029_") and key != "LIB029_MISSING"))
            and key not in (*I169_PARSE_KEYS, *I211_NONTERMINAL_KEYS)]


def check_i169_baseline(runner: Runner, install: Path) -> bool:
    """Fail closed unless the extracted launcher implements the I169 option contract.

    Two minimal invocations load no provider and no library: a library grant before -e
    is accepted and the program runs, and a grant after 'run' is parsed as a run option
    (so the missing entry is reported) rather than rejected as an unknown option. A
    launcher built before I169 fails one of them; no version heuristic is used.
    """
    protos = str(install / "bin" / "protos")
    problems = []
    try:
        accepted = runner.run(
            "i169-baseline-file", [protos, "--allow-library", "probe=libprotos_i169_probe.so",
                                   "-e", 'print("I169-BASELINE")'],
            runner.work, runner.environment(), USAGE_TIMEOUT)
        if accepted.returncode != 0 or accepted.stdout != "I169-BASELINE\n":
            problems.append(f"--allow-library before -e: exit {accepted.returncode}, "
                            f"stdout {accepted.stdout!r}")
        run_option = runner.run(
            "i169-baseline-run", [protos, "run", "--allow-library", "probe=libprotos_i169_probe.so"],
            runner.work, runner.environment(), USAGE_TIMEOUT)
        if (run_option.returncode != 2
                or "run requires a root-package logical entry" not in run_option.stderr):
            problems.append(f"--allow-library after run: exit {run_option.returncode}, "
                            f"stderr {run_option.stderr.strip()!r}")
    except subprocess.TimeoutExpired as expired:
        problems.append(f"timeout after {expired.timeout}s: {' '.join(expired.cmd)}")
    report("I169 distribution baseline", [], problems)
    runner.record("I169_DISTRIBUTION_BASELINE", FAIL if problems else PASS,
                  "archive does not contain the I169 launcher: " + "; ".join(problems)
                  if problems else None)
    return not problems


def plan_i144(runner: Runner, install: Path, protos_jar: Path, plugins: Path,
              native_supported: bool, native_reason: str, plan: list) -> None:
    keys = native_keys()
    if not native_supported:
        for key in keys:
            runner.record(key, UNSUPPORTED, native_reason)
        return
    try:
        if runner.prebuilt_provider is not None:
            provider = runner.prebuilt_provider
            require_artifact_digest(
                provider, runner.prebuilt_provider_digest, "FFM provider")
            digest = runner.prebuilt_provider_digest
        else:
            scratch = runner.work / "i144-build"
            scratch.mkdir()
            provider = build_ffm_provider.build_provider_jar(
                runner.tool("javac"), protos_jar, plugins / "ffm-provider.jar", scratch,
                log=runner.evidence / "i144-compile-ffm.log")
            digest = hashlib.sha256(provider.read_bytes()).hexdigest()
        runner.tested_provider = provider
        runner.tested_provider_digest = digest
    except (build_ffm_provider.BuildError, OSError, ValueError) as failure:
        for key in keys:
            runner.record(key, FAIL, f"provider JAR unavailable: {str(failure).splitlines()[0]}")
        return
    runner.record("I144_FFM_PROVIDER_JAR", PASS)

    sqlite = shared_sqlite()
    if sqlite is None:
        for key in ("I144_FFM_SQLITE", "I144_FFM_DENIED", *(key for key, _ in I144_LEARNING),
                    *(key for key, _, _ in LIB029_CASES), *(key for key, _, _ in LIB030_CASES),
                    *(key for key, _ in LIB031_CASES),
                    *(key for key, _ in LIB029_LEARNING),
                    *(key for key, _ in DOC024_LEARNING)):
            runner.record(key, UNSUPPORTED, f"no shared libsqlite3.so.0 in {SQLITE_CANDIDATES}")
    else:
        plan.append(("I144_FFM_SQLITE", lambda: check_ffm_program(runner, "I144_FFM_SQLITE", install, "ffm-sqlite.protos",
                      provider, "I144-FFM-SQLITE-PASS", SQLITE_GRANT)))
        plan.append(("I144_FFM_DENIED", lambda: check_ffm_program(runner, "I144_FFM_DENIED", install, "ffm-denied.protos",
                      provider, "I144-FFM-DENIED-PASS", SQLITE_GRANT)))
        for key, source in I144_LEARNING:
            plan.append((key, lambda key=key, source=source: check_ffm_silent(
                runner, key, install, source, provider, SQLITE_GRANT)))

        for key, program, marker in LIB029_CASES:
            plan.append((key, lambda key=key, program=program, marker=marker: check_ffm_program(
                runner, key, install, program, provider, marker, SQLITE_GRANT)))
        for key, program, marker in LIB030_CASES:
            plan.append((key, lambda key=key, program=program, marker=marker: check_ffm_program(
                runner, key, install, program, provider, marker, SQLITE_GRANT)))
        for key, scenario in LIB031_CASES:
            plan.append((key, lambda key=key, scenario=scenario: check_lib031(
                runner, key, scenario, install, provider)))
        for key, source in LIB029_LEARNING:
            plan.append((key, lambda key=key, source=source: check_ffm_silent(
                runner, key, install, source, provider, SQLITE_GRANT)))
        for key, source in DOC024_LEARNING:
            plan.append((key, lambda key=key, source=source: check_ffm_silent(
                runner, key, install, source, provider, SQLITE_GRANT)))

    # The distributable provider never registers the ffi-test scheme: the fixture
    # program must fail without any native access.
    plan.append(("I144_ARBITRARY_ALIAS_DENIED", lambda: check_failure(runner, "I144_ARBITRARY_ALIAS_DENIED", install,
                  ["--foreign-provider-path", str(provider), str(CASES / "ffm-abi.protos")],
                  "i144-alias-denied", "I144-FFM-ABI-PASS", [])))
    # Configured but never imported: the program runs and nothing else happens.
    plan.append(("I144_UNUSED_NO_SESSION", lambda: check_program(runner, "I144_UNUSED_NO_SESSION", install, "providers/unused-provider.protos",
                  [provider], "I085-B-UNUSED-PASS", [])))
    # Presence on CLASSPATH or in the working directory authorizes nothing, not even
    # together with a library grant: the provider itself was never loaded.
    shutil.copy2(provider, runner.work / provider.name)
    exposed = runner.environment({"CLASSPATH": str(provider)})
    plan.append(("I144_NO_IMPLICIT_AUTHORIZATION", lambda: check_failure(runner, "I144_NO_IMPLICIT_AUTHORIZATION", install,
                  [*library_options(SQLITE_GRANT), str(CASES / "ffm-denied.protos")],
                  "i144-zero-discovery", "I144-FFM-DENIED-PASS", [], exposed)))

    plan_i169(runner, install, provider, plan)
    plan_lib032(runner, install, provider, plan)
    plan_i205(runner, install, provider, plan)


def plan_i205(runner: Runner, install: Path, provider: Path, plan: list) -> None:
    """std:clipboard over libc through the FFM provider.

    Denial needs no grant and no compositor. Protocol and publication run
    against the scripted compositor; interoperability needs sway, wl-copy and
    wl-paste, and is UNSUPPORTED (never PASS) without them.
    """
    plan.append(("I205_CLIPBOARD_DENIED", lambda: check_ffm_program(runner, "I205_CLIPBOARD_DENIED", install,
                  "clipboard/clipboard-denied.protos", provider, "CLIPBOARD-DENIED-PASS")))
    launcher = [str(install / "bin" / "protos"), "--foreign-provider-path", str(provider)]

    def clipboard_case(key: str, run) -> None:
        try:
            result = run()
        except Exception as error:  # An unexpected harness failure is FAIL, never UNSUPPORTED.
            runner.record(key, FAIL, f"harness failure: {type(error).__name__}: {error}")
            report(key, [provider], ["harness failure"])
            return
        (runner.evidence / f"{key.lower()}.log").write_text(result.diagnostics(), encoding="utf-8")
        report(key, [provider], result.problems)
        runner.record(key, PASS if result.ok else FAIL,
                      "; ".join(result.problems) if result.problems else None)

    for key, program, marker, stages in (
            ("I205_CLIPBOARD_PROTOCOL", "clipboard-protocol.protos", "CLIPBOARD-PROTOCOL-PASS",
             clipboard_wayland.PROTOCOL_STAGES),
            ("I205_CLIPBOARD_PUBLISH", "clipboard-publish.protos", "CLIPBOARD-PUBLISH-PASS",
             clipboard_wayland.PUBLISH_STAGES)):
        plan.append((key, lambda key=key, program=program, marker=marker, stages=stages: clipboard_case(
            key, lambda: clipboard_wayland.run_protocol(
                launcher, CASES / "clipboard" / program, marker, stages, runner.work,
                runner.environment()))))
    if terminal_screen_pty.system_ncursesw() is None:
        runner.record("I205_CLIPBOARD_SCREEN", UNSUPPORTED, "no system libncursesw.so.6")
    else:
        plan.append(("I205_CLIPBOARD_SCREEN", lambda: clipboard_case("I205_CLIPBOARD_SCREEN",
                    lambda: clipboard_wayland.run_protocol(
                        launcher, CASES / "clipboard/clipboard-screen.protos",
                        "CLIPBOARD-SCREEN-PASS", clipboard_wayland.COMPOSITION_STAGES,
                        runner.work, runner.environment(), with_screen=True))))
    missing = clipboard_wayland.compositor_tools()
    if missing:
        runner.record("I205_CLIPBOARD_COMPOSITOR", UNSUPPORTED, f"missing external test tools {missing}")
        return
    plan.append(("I205_CLIPBOARD_COMPOSITOR", lambda: clipboard_case("I205_CLIPBOARD_COMPOSITOR",
                  lambda: clipboard_wayland.run_compositor(
                      launcher, CASES / "clipboard/clipboard-wayland.protos", "CLIPBOARD-WAYLAND-PASS",
                      runner.work, runner.environment()))))


def plan_standalone_nonterminal(runner: Runner, install: Path, plan: list) -> None:
    """Ordinary standalone cases need Linux x86-64, but no FFM provider or ncurses."""
    if platform.system() != "Linux" or platform.machine() not in ("x86_64", "amd64"):
        for key in I211_NONTERMINAL_KEYS:
            runner.record(key, UNSUPPORTED, "standalone interruption requires Linux x86-64")
        return
    launcher = [str(install / "bin/protos")]
    for scenario in terminal_screen_pty.STANDALONE_NONTERMINAL:
        key = "I211_STANDALONE_" + scenario.upper().replace("-", "_")

        def run_case(scenario=scenario, key=key):
            result = terminal_screen_pty.run_standalone(
                launcher, scenario, CASES / "terminal/cooperative-interruption.protos",
                runner.work, runner.environment(), install, launcher)
            (runner.evidence / f"{key.lower()}.log").write_text(result.diagnostics(), encoding="utf-8")
            report(key, [], result.problems)
            runner.record(key, PASS if result.ok else FAIL,
                          "; ".join(result.problems) if result.problems else None)

        plan.append((key, run_case))


def plan_lib032(runner: Runner, install: Path, provider: Path, plan: list) -> None:
    """std:terminal/screen over the system ncursesw and libc through the FFM provider.

    Denial needs no terminal library. The no-terminal and pseudoterminal cases,
    including the std:ui/terminal acceptance scenario, need the system
    libncursesw.so.6; without it they are UNSUPPORTED, never PASS.
    """
    plan.append(("LIB032_SCREEN_DENIED", lambda: check_ffm_program(runner, "LIB032_SCREEN_DENIED", install,
                  "terminal/terminal-screen-denied.protos", provider, "TERMINAL-SCREEN-DENIED-PASS")))
    if terminal_screen_pty.system_ncursesw() is None:
        for key in ("LIB032_SCREEN_NO_TTY", "LIB032_SCREEN_PTY", "LIB032_SCREEN_MOUSE_UNSUPPORTED",
                    "LIB034_SCREEN_IGNORED_WINCH", "LIB034_SCREEN_HOST_HANDLER",
                    "I201_UI_PTY", "I213_DESKTOP_PTY", *I213_COLOR_KEYS, *I216_CURSOR_KEYS,
                    *I202_KEYS, *I211_TERMINAL_KEYS, *I214_KEYS):
            runner.record(key, UNSUPPORTED,
                          f"no libncursesw.so.6 in {terminal_screen_pty.NCURSESW_CANDIDATES}")
        return
    launcher = [str(install / "bin" / "protos"), "--foreign-provider-path", str(provider)]

    def screen_case(key: str, run) -> None:
        try:
            result = run()
        except (OSError, subprocess.SubprocessError) as error:
            runner.record(key, FAIL, f"harness failure: {error}")
            return
        (runner.evidence / f"{key.lower()}.log").write_text(result.diagnostics(), encoding="utf-8")
        report(key, [provider], result.problems)
        runner.record(key, PASS if result.ok else FAIL,
                      "; ".join(result.problems) if result.problems else None)

    plan.append(("LIB032_SCREEN_NO_TTY", lambda: screen_case("LIB032_SCREEN_NO_TTY",
                  lambda: terminal_screen_pty.run_without_terminal(
                      launcher, CASES / "terminal/terminal-screen-no-tty.protos",
                      "TERMINAL-SCREEN-NO-TTY-PASS", runner.work, runner.environment()))))
    plan.append(("LIB032_SCREEN_PTY", lambda: screen_case("LIB032_SCREEN_PTY",
                  lambda: terminal_screen_pty.run_screen(
                      launcher, CASES / "terminal/terminal-screen.protos", CASES / "terminal", runner.environment()))))
    plan.append(("LIB032_SCREEN_MOUSE_UNSUPPORTED", lambda: screen_case("LIB032_SCREEN_MOUSE_UNSUPPORTED",
                  lambda: terminal_screen_pty.run_unsupported(
                      launcher, CASES / "terminal/terminal-screen-unsupported.protos",
                      CASES / "terminal", runner.environment()))))
    # Extended colors: the same public program under every terminfo profile.
    for term, key in zip(terminal_screen_pty.COLOR_PROFILES, I214_KEYS):
        plan.append((key, lambda term=term, key=key: screen_case(key,
                      lambda: terminal_screen_pty.run_screen_colors(
                          launcher, CASES / "terminal/terminal-screen-colors.protos",
                          CASES / "terminal", runner.environment(), term))))
    # The shared real-PTY program also covers borrowed Editor redraw/projection,
    # editing input, resize and restoration; both distribution planes reuse it.
    plan.append(("I201_UI_PTY", lambda: screen_case("I201_UI_PTY",
                  lambda: terminal_screen_pty.run_ui(
                      launcher, CASES / "terminal/terminal-ui.protos", CASES / "terminal", runner.environment()))))
    plan.append(("I213_DESKTOP_PTY", lambda: screen_case("I213_DESKTOP_PTY",
                  lambda: terminal_screen_pty.run_desktop(
                      launcher, CASES / "terminal/terminal-desktop.protos", CASES / "terminal", runner.environment()))))
    for term, key in zip(terminal_screen_pty.DESKTOP_COLOR_PROFILES,
                         I213_COLOR_KEYS):
        plan.append((key, lambda term=term, key=key: screen_case(
            key, lambda: terminal_screen_pty.run_desktop_colors(
                launcher, CASES / "terminal/terminal-desktop-colors.protos",
                CASES / "terminal", runner.environment(), term))))
    # Managed cursor requests, restoration and editing keys per system profile.
    # Every controlled profile and the cooperative SIGINT variant.
    for scenario, key in zip(I216_CURSOR_SCENARIOS, I216_CURSOR_KEYS):
        plan.append((key, lambda scenario=scenario, key=key: screen_case(
            key, lambda: terminal_screen_pty.run_managed_cursor(
                launcher, CASES / "terminal/terminal-managed-cursor.protos",
                CASES / "terminal", runner.environment(), scenario))))
    # protos test --tui: the provider path precedes "test"; no --allow-library.
    for scenario in terminal_screen_pty.TEST_TOOL_SCENARIOS:
        plan.append(("I202_TEST_TOOL_TUI_" + scenario.upper().replace("-", "_"), lambda scenario=scenario: screen_case(
            "I202_TEST_TOOL_TUI_" + scenario.upper().replace("-", "_"),
            lambda: terminal_screen_pty.run_test_tool_tui(
                launcher, scenario, runner.work, runner.environment()))))
    # Repository routes from a private toolchain; the JVM payload is invoked
    # directly because bin/protos exports its own installation as PROTOS_HOME.
    payload = [runner.tool("java"), "--enable-native-access=ALL-UNNAMED",
               "--sun-misc-unsafe-memory-access=allow", "-cp",
               os.pathsep.join((str(install / "lib/protos.jar"), str(install / "lib/runtime/*"))),
               "com.guillermomolina.protos.cli.ProtosCli",
               "--foreign-provider-path", str(provider)]
    for scenario in terminal_screen_pty.STANDALONE_TERMINAL:
        key = "I211_STANDALONE_" + scenario.upper().replace("-", "_")
        plan.append((key, lambda scenario=scenario, key=key: screen_case(
            key, lambda: terminal_screen_pty.run_standalone(
                launcher, scenario, CASES / "terminal/cooperative-interruption.protos",
                runner.work, runner.environment(), install, payload))))
    plan.append(("I202_TEST_TOOL_TUI_REPOSITORY_ROUTES", lambda: screen_case("I202_TEST_TOOL_TUI_REPOSITORY_ROUTES",
                  lambda: terminal_screen_pty.run_test_tool_repository(
                      payload, install, runner.work, runner.environment()))))
    plan.append(("I202_TEST_TOOL_TUI_NO_TTY", lambda: screen_case("I202_TEST_TOOL_TUI_NO_TTY",
                  lambda: terminal_screen_pty.run_test_tool_without_terminal(
                      launcher, runner.work, runner.environment()))))
    plan.append(("LIB034_SCREEN_IGNORED_WINCH", lambda: screen_case("LIB034_SCREEN_IGNORED_WINCH",
                  lambda: terminal_screen_pty.run_screen(
                      launcher, CASES / "terminal/terminal-screen.protos", CASES / "terminal",
                      runner.environment(), ignore_winch=True))))

    # Source-launch a test-only host on the existing public synchronous CLI
    # boundary. Its callable handler is installed in-process, after exec and
    # before acquisition; the ordinary launcher cases above remain unchanged.
    host = [runner.tool("java"), "--enable-native-access=ALL-UNNAMED",
            "--sun-misc-unsafe-memory-access=allow", "-cp",
            os.pathsep.join((str(install / "lib/protos.jar"), str(install / "lib/runtime/*"))),
            str(ROOT / "dist/TerminalScreenHost.java"),
            "--foreign-provider-path", str(provider)]

    def host_case():
        result = terminal_screen_pty.run_screen(
            host, CASES / "terminal/terminal-screen.protos", CASES / "terminal",
            runner.environment({"PROTOS_HOME": str(install)}))
        if b"TERMINAL-HOST-HANDLER-PASS\n" not in result.stderr:
            result.problems.append("missing active host-handler preservation evidence")
        return result

    plan.append(("LIB034_SCREEN_HOST_HANDLER", lambda: screen_case("LIB034_SCREEN_HOST_HANDLER", host_case)))


# Cases that need the two compiled C fixtures; without them none of these passes.
COMPILED_FIXTURE_KEYS = (
    "I169_TWO_LIBRARIES",
    "I174_FFM_R1_PUBLIC_API",
    "I174_FFM_SCALAR_LAYOUT_ABI",
    "I174_FFM_ROOT_ACTOR",
    "I174_FFM_POINTERS",
    "I174_FFM_NATIVE_MEMORY",
    "I174_FFM_GROUPS",
    "I174_FFM_GROUPS_UNREGISTERED_JVM",
    "I195_FFM_VARIADIC",
    "I195_FFM_VARIADIC_UNREGISTERED_JVM",
)


def plan_i169(runner: Runner, install: Path, provider: Path, plan: list) -> None:
    """Default-off native library allowlist: denial, CLI validation, and two libraries."""
    sqlite_program = str(CASES / "ffm-sqlite.protos")
    # No provider: a library grant alone discovers and enables nothing.
    plan.append(("I169_PROVIDER_ABSENT", lambda: check_failure(runner, "I169_PROVIDER_ABSENT", install,
                  [*library_options(SQLITE_GRANT), sqlite_program],
                  "i169-provider-absent", "I144-FFM-SQLITE-PASS", [])))
    # Provider present, empty allowlist: nothing is authorized, sqlite3 included.
    plan.append(("I169_ALLOWLIST_DENIED", lambda: check_ffm_program(runner, "I169_ALLOWLIST_DENIED", install,
                  "ffm-allowlist-denied.protos", provider, "FFM-ALLOWLIST-DENIED-PASS")))
    plan.append(("I169_ALLOWLIST_DENIED", lambda: check_failure(runner, "I169_ALLOWLIST_DENIED", install,
                  ["--foreign-provider-path", str(provider), sqlite_program],
                  "i169-empty-allowlist", "I144-FFM-SQLITE-PASS", [])))
    # A different valid alias does not authorize sqlite3.
    plan.append(("I169_UNAUTHORIZED_ALIAS", lambda: check_failure(runner, "I169_UNAUTHORIZED_ALIAS", install,
                  ["--foreign-provider-path", str(provider),
                   *library_options(("other=libsqlite3.so.0",)), sqlite_program],
                  "i169-unauthorized-alias", "I144-FFM-SQLITE-PASS", [])))
    # An authorized target that does not exist is unavailable, never PASS.
    missing = runner.work / "absent" / "libsqlite3.so.0"
    plan.append(("I169_LIBRARY_UNAVAILABLE", lambda: check_failure(runner, "I169_LIBRARY_UNAVAILABLE", install,
                  ["--foreign-provider-path", str(provider),
                   *library_options((f"sqlite3={missing}",)), sqlite_program],
                  "i169-library-unavailable", "I144-FFM-SQLITE-PASS", [])))

    # Declarative layouts need no library grant at all.
    plan.append(("I174_FFM_LAYOUTS", lambda: check_ffm_program(runner, "I174_FFM_LAYOUTS", install,
                  "ffm-layouts.protos", provider, "FFM-LAYOUTS-PASS")))
    # Native memory needs the configured provider but no library grant.
    plan.append(("I174_FFM_NATIVE_MEMORY_NO_LIBRARY", lambda: check_ffm_program(runner, "I174_FFM_NATIVE_MEMORY_NO_LIBRARY", install,
                  "ffm-native-memory-no-library.protos", provider,
                  "FFM-NATIVE-MEMORY-NO-LIBRARY-PASS")))

    compiler = next((found for found in (shutil.which(name) for name in ("cc", "gcc", "clang"))
                     if found is not None), None)
    if compiler is None:
        for key in COMPILED_FIXTURE_KEYS:
            runner.record(key, UNSUPPORTED, "no C compiler (cc, gcc, or clang) on PATH")
        return
    native = runner.work / "i169-native"
    native.mkdir()
    libraries = {}
    for alias, source in (("first", "ffi_test.c"), ("second", "ffi_second.c")):
        target = native / f"lib{Path(source).stem}.so"
        completed = runner.run(
            f"i169-cc-{alias}",
            [compiler, "-shared", "-fPIC", "-O2", "-std=c11", "-Wall", "-Werror",
             "-o", str(target), str(CASES / "native" / source)],
            runner.work, runner.environment())
        if completed.returncode != 0:
            for key in COMPILED_FIXTURE_KEYS:
                runner.record(key, FAIL, f"{source} did not compile")
            return
        libraries[alias] = target
    marker_file = native / "second-marker.txt"
    grants = tuple(f"{alias}={path}" for alias, path in libraries.items())

    def two_libraries() -> None:
        # --restricted: the library grants alone must not imply a guest capability.
        check_program(runner, "I169_TWO_LIBRARIES", install, "ffm-library-allowlist.protos",
                      [provider], "FFM-LIBRARY-ALLOWLIST-PASS", [],
                      ["--restricted", *library_options(grants)], [str(marker_file)])
        # The native write happened under OS process authority only; verified by the host.
        try:
            written = marker_file.read_text(encoding="utf-8")
        except OSError:
            written = None
        if written != SECOND_MARKER_TEXT:
            runner.record("I169_TWO_LIBRARIES", FAIL, f"native marker file content {written!r}")

    plan.append(("I169_TWO_LIBRARIES", two_libraries))

    def r1_public_api() -> None:
        try:
            program = prepare_r1_public_api(
                CASES / "ffm-public-api.protos", native / "ffm-r1-public-api.protos")
        except (OSError, ValueError) as error:
            runner.record("I174_FFM_R1_PUBLIC_API", FAIL, "R1 preparation failed: " + str(error))
            return
        check_ffm_program(runner, "I174_FFM_R1_PUBLIC_API", install, str(program),
                          provider, R1_PUBLIC_API_MARKER,
                          (f"first={libraries['first']}",))

    plan.append(("I174_FFM_R1_PUBLIC_API", r1_public_api))
    # Fixed-width scalars and C-measured layouts; the u8(u8) shape is also called
    # through the second, independently authorized library.
    plan.append(("I174_FFM_SCALAR_LAYOUT_ABI", lambda: check_ffm_program(runner, "I174_FFM_SCALAR_LAYOUT_ABI", install,
                  "ffm-scalar-layout-abi.protos", provider, "FFM-SCALAR-LAYOUT-ABI-PASS", grants)))
    # Native FFM authority is RootActor-only; a real secondary Actor is refused.
    plan.append(("I174_FFM_ROOT_ACTOR", lambda: check_ffm_program(runner, "I174_FFM_ROOT_ACTOR", install,
                  "ffm-root-actor.protos", provider, "FFM-ROOT-ACTOR-PASS", grants)))
    # Typed native pointer capabilities, reusing the same compiled fixtures.
    plan.append(("I174_FFM_POINTERS", lambda: check_ffm_program(runner, "I174_FFM_POINTERS", install,
                  "ffm-pointers.protos", provider, "FFM-POINTERS-PASS", grants)))
    # Bounded native memory; the program allocates before it imports a library.
    plan.append(("I174_FFM_NATIVE_MEMORY", lambda: check_ffm_program(runner, "I174_FFM_NATIVE_MEMORY", install,
                  "ffm-native-memory.protos", provider, "FFM-NATIVE-MEMORY-PASS", grants)))
    # By-value struct and union calls, group outs and owned group results.
    plan.append(("I174_FFM_GROUPS", lambda: check_ffm_program(runner, "I174_FFM_GROUPS", install,
                  "ffm-groups.protos", provider, "FFM-GROUPS-PASS", grants)))
    # A by-value group shape absent from the Native Image registration is a real JVM downcall.
    plan.append(("I174_FFM_GROUPS_UNREGISTERED_JVM", lambda: check_ffm_program(runner, "I174_FFM_GROUPS_UNREGISTERED_JVM", install,
                  "ffm-groups-unregistered-jvm.protos", provider,
                  "FFM-UNREGISTERED-GROUP-JVM-PASS", grants)))
    # Explicit variadic calls against genuinely variadic C functions.
    plan.append(("I195_FFM_VARIADIC", lambda: check_ffm_program(runner, "I195_FFM_VARIADIC", install,
                  "variadic/ffm-variadic.protos", provider, "FFM-VARIADIC-PASS", grants)))
    # A variadic boundary absent from the Native Image registration is a real JVM downcall.
    plan.append(("I195_FFM_VARIADIC_UNREGISTERED_JVM", lambda: check_ffm_program(runner, "I195_FFM_VARIADIC_UNREGISTERED_JVM", install,
                  "variadic/ffm-variadic-unregistered-jvm.protos", provider,
                  "FFM-UNREGISTERED-VARIADIC-JVM-PASS", grants)))


def plan_i169_cli(runner: Runner, install: Path, plan: list) -> None:
    """I169 launcher parsing and early rejection; no provider is loaded and no library opened."""
    sqlite_program = str(CASES / "ffm-sqlite.protos")
    # The parser only checks that a provider path exists; it is never loaded here.
    placeholder = runner.work / "i169-placeholder-provider.jar"
    placeholder.write_bytes(b"")
    provider = str(placeholder)
    # Malformed, relative, invalid-alias and duplicate grants are usage errors (exit 2),
    # for file execution and for run/debug in both option positions.
    for index, grants in enumerate((
        ("--allow-library",),
        ("--allow-library", "sqlite3"),
        ("--allow-library", "=libsqlite3.so.0"),
        ("--allow-library", "sqlite3="),
        ("--allow-library", "libsqlite3.so.0=libsqlite3.so.0"),
        ("--allow-library", "lib/sqlite3=libsqlite3.so.0"),
        ("--allow-library", "sqlite3=lib/libsqlite3.so.0"),
        ("--allow-library", "sqlite3=libsqlite3.so.0", "--allow-library", "sqlite3=libsqlite3.so.0"),
    )):
        plan.append(("I169_CLI_INVALID_OPTIONS", lambda index=index, grants=grants: check_usage(
            runner, "I169_CLI_INVALID_OPTIONS", install,
            ["--foreign-provider-path", provider, *grants, sqlite_program],
            f"i169-cli-invalid-{index}")))
        if grants != ("--allow-library",):
            plan.append(("I169_CLI_INVALID_OPTIONS", lambda index=index, grants=grants: check_usage(
                runner, "I169_CLI_INVALID_OPTIONS", install,
                ["run", "--foreign-provider-path", provider, *grants, "Main"],
                f"i169-cli-invalid-run-{index}")))
            plan.append(("I169_CLI_INVALID_OPTIONS", lambda index=index, grants=grants: check_usage(
                runner, "I169_CLI_INVALID_OPTIONS", install,
                ["--foreign-provider-path", provider, *grants, "debug", sqlite_program],
                f"i169-cli-invalid-debug-{index}")))
    # A duplicate alias split across the two run/debug option positions.
    for index, subcommand, entry in ((0, "run", "Main"), (1, "debug", sqlite_program)):
        plan.append(("I169_CLI_INVALID_OPTIONS", lambda index=index, subcommand=subcommand, entry=entry: check_usage(
            runner, "I169_CLI_INVALID_OPTIONS", install,
            ["--allow-library", "sqlite3=libsqlite3.so.0", subcommand,
             "--allow-library", "sqlite3=/usr/lib/libsqlite3.so.0", entry],
            f"i169-cli-invalid-split-{index}")))
    # A nonexistent provider path is rejected before any host exists.
    plan.append(("I169_CLI_INVALID_OPTIONS", lambda: check_usage(
        runner, "I169_CLI_INVALID_OPTIONS", install,
        ["run", "--foreign-provider-path", str(runner.work / "absent-provider.jar"), "Main"],
        "i169-cli-invalid-provider-path")))
    # Bundled Tools never receive native library authority: an authorization before the
    # subcommand is rejected by the outer launcher parser, before any Tool starts.
    for tool in ("test", "package", "format", "lint", "language-server"):
        plan.append(("I169_TOOLS_DENIED", lambda tool=tool: check_usage(
            runner, "I169_TOOLS_DENIED", install,
            ["--allow-library", "sqlite3=libsqlite3.so.0", tool], f"i169-tools-denied-{tool}")))


def check_usage(runner: Runner, key: str, install: Path, command_tail: list[str], label: str) -> None:
    """A CLI usage error: exit 2, nothing on stdout, a diagnostic on stderr.

    A timeout is a FAIL naming the command, never a PASS and never an aborted campaign.
    """
    command = [str(install / "bin" / "protos"), *command_tail]
    try:
        completed = runner.run(label, command, runner.work, runner.environment(), USAGE_TIMEOUT)
    except subprocess.TimeoutExpired:
        problem = f"timeout after {USAGE_TIMEOUT}s: {' '.join(command_tail)}"
        report(label, [], [problem])
        runner.record(key, FAIL, f"{label}: {problem}")
        return
    problems = []
    if completed.returncode != 2:
        problems.append(f"exit {completed.returncode}, expected 2")
    if completed.stdout:
        problems.append(f"stdout {completed.stdout!r}")
    if not completed.stderr.strip():
        problems.append("no diagnostic on stderr")
    report(label, [], problems)
    runner.record(key, FAIL if problems else PASS, f"{label}: {'; '.join(problems)}" if problems else None)


class Progress:
    """Emits the Test Tool progress lines (protos/tools/test/Progress.protos) for one phase."""

    def __init__(self, phase: str, total: int) -> None:
        self.phase = phase
        self.total = total
        self.completed = 0
        self.failed = 0
        self.step = max(1, -(-total // 10))
        self.next = self.step
        self.emit(f"0/{total}")

    def emit(self, text: str) -> None:
        print(f"[{self.phase}] {text}", flush=True)

    def complete(self, reference: str, failed: bool) -> None:
        self.completed += 1
        if failed:
            self.failed += 1
            self.emit(f"FAIL {reference}")
        if self.next <= self.completed < self.total:
            self.emit(f"{self.completed}/{self.total}")
            while self.next <= self.completed:
                self.next += self.step

    def finish(self) -> None:
        outcome = "passed" if self.failed == 0 else f"failed={self.failed}"
        self.emit(f"{self.completed}/{self.total} {outcome}")


PROGRESS: Progress | None = None


def report(program: str, jars: list[Path], problems: list[str]) -> None:
    providers = ",".join(jar.stem.removesuffix("-provider") for jar in jars) or "none"
    if PROGRESS is not None:
        PROGRESS.complete(f"foreign-provider/{program} providers={providers}", bool(problems))


def check_program(
    runner: Runner,
    key: str,
    install: Path,
    program: str,
    jars: list[Path],
    marker: str,
    expected_traces: list[str],
    options: list[str] | None = None,
    arguments: list[str] | None = None,
    report_progress: bool = True,
    evidence_suffix: str = "",
) -> None:
    command = [str(install / "bin" / "protos")]
    if jars:
        command += ["--foreign-provider-path", os.pathsep.join(str(j) for j in jars)]
    command += options or []
    command.append(str(CASES / program))
    command += arguments or []
    label = f"{key.lower()}-{Path(program).stem}{evidence_suffix}"
    completed = runner.run(label, command, runner.work, runner.environment())
    problems = []
    if completed.returncode != 0:
        problems.append(f"exit {completed.returncode}")
    if completed.stdout != marker + "\n":
        problems.append(f"stdout {completed.stdout!r}")
    if sorted(traces(completed.stderr)) != sorted(expected_traces):
        problems.append(f"traces {traces(completed.stderr)} != {expected_traces}")
    if other_stderr(completed.stderr):
        problems.append("unexpected stderr")
    if report_progress:
        report(program, jars, problems)
    runner.record(key, FAIL if problems else PASS, f"{label}: {'; '.join(problems)}" if problems else None)


def check_failure(
    runner: Runner,
    key: str,
    install: Path,
    command_tail: list[str],
    label: str,
    forbidden_stdout: str,
    expected_traces: list[str],
    env: dict[str, str] | None = None,
) -> None:
    command = [str(install / "bin" / "protos"), *command_tail]
    completed = runner.run(label, command, runner.work, env or runner.environment())
    problems = []
    if completed.returncode == 0:
        problems.append("exit 0 for a failing program")
    if forbidden_stdout in completed.stdout:
        problems.append("success marker printed")
    if traces(completed.stderr) != expected_traces:
        problems.append(f"traces {traces(completed.stderr)} != {expected_traces}")
    if not completed.stderr.strip():
        problems.append("no diagnostic on stderr")
    report(Path(command_tail[-1]).name, [], problems)
    runner.record(key, FAIL if problems else PASS, f"{label}: {'; '.join(problems)}" if problems else None)


REQUIRED_CI_RESULTS = (
    "PORTABLE_JVM_LAUNCH", "DISTRIBUTION_UNMODIFIED", "I144_FFM_PROVIDER_JAR",
    "I144_FFM_SQLITE", "I144_FFM_DENIED", "I169_DISTRIBUTION_BASELINE",
    "I174_FFM_NATIVE_MEMORY", "I205_CLIPBOARD_DENIED", "I205_CLIPBOARD_PROTOCOL",
    "I205_CLIPBOARD_PUBLISH",
)


PARTITION_SCHEMA = "protos.ci.foreign-partition/v1"

PARTITION_SETUP_KEYS = (
    "PROTOS_CLASSFILE_BASELINE",
    "EXTERNAL_JAR_COMPILE",
    "PORTABLE_JVM_LAUNCH",
    "I169_DISTRIBUTION_BASELINE",
    "I144_FFM_PROVIDER_JAR",
    "DISTRIBUTION_UNMODIFIED",
)

FOREIGN_PARTITIONS = {
    "providers-cli": (
        "PROTOS_OPAQUE_PROVIDER",
        "PROTOS_NATIVE_FFM_PROVIDER",
        "PROTOS_MULTIPLE_PROVIDERS",
        "PROTOS_JAVA_MATH_PROVIDER",
        "PROTOS_JAVA_DATE_PROVIDER",
        *("NO_PROVIDER_NEGATIVE",) * 3,
        *("DEFAULT_ZERO_DISCOVERY",) * 4,
        "UNUSED_PROVIDER_NO_SESSION",
        "LIB029_MISSING",
        *I211_NONTERMINAL_KEYS,
        *("I169_CLI_INVALID_OPTIONS",) * 25,
        *("I169_TOOLS_DENIED",) * 5,
    ),
    "sqlite": (
        "I144_FFM_SQLITE",
        "I144_FFM_DENIED",
        *(key for key, _ in I144_LEARNING),
        *(key for key, _, _ in LIB029_CASES),
        *(key for key, _, _ in LIB030_CASES),
        *(key for key, _ in LIB029_LEARNING),
        *(key for key, _ in DOC024_LEARNING),
    ),
    "sqlite-durable": (
        *(key for key, _ in LIB031_CASES),
    ),
    "ffi": (
        "I144_ARBITRARY_ALIAS_DENIED",
        "I144_UNUSED_NO_SESSION",
        "I144_NO_IMPLICIT_AUTHORIZATION",
        "I169_PROVIDER_ABSENT",
        "I169_ALLOWLIST_DENIED",
        "I169_ALLOWLIST_DENIED",
        "I169_UNAUTHORIZED_ALIAS",
        "I169_LIBRARY_UNAVAILABLE",
        "I174_FFM_LAYOUTS",
        "I174_FFM_NATIVE_MEMORY_NO_LIBRARY",
        *COMPILED_FIXTURE_KEYS,
    ),
    "screen": (
        "LIB032_SCREEN_DENIED",
        "LIB032_SCREEN_NO_TTY",
        "LIB032_SCREEN_PTY",
        "LIB032_SCREEN_MOUSE_UNSUPPORTED",
        *I214_KEYS,
        "I201_UI_PTY",
        "I213_DESKTOP_PTY",
        *I213_COLOR_KEYS,
        *I216_CURSOR_KEYS,
        *I211_TERMINAL_KEYS,
        "LIB034_SCREEN_IGNORED_WINCH",
        "LIB034_SCREEN_HOST_HANDLER",
    ),
    "tui-results": (
        "I202_TEST_TOOL_TUI_FAILURES_LIST",
        "I202_TEST_TOOL_TUI_FAILURES_DETAIL",
        "I202_TEST_TOOL_TUI_INFRA",
        "I202_TEST_TOOL_TUI_SUCCESS",
        "I202_TEST_TOOL_TUI_GRANTED",
        "I202_TEST_TOOL_TUI_PROBE",
        "I202_TEST_TOOL_TUI_NO_TTY",
    ),
    "tui-control": (
        "I202_TEST_TOOL_TUI_WATCHDOG",
        "I202_TEST_TOOL_TUI_PRESENTATION_FAILURE",
        "I202_TEST_TOOL_TUI_INTERRUPT_RUNNING_KEYBOARD",
        "I202_TEST_TOOL_TUI_INTERRUPT_RUNNING_SIGNAL",
        "I202_TEST_TOOL_TUI_INTERRUPT_INSPECTION_KEYBOARD",
        "I202_TEST_TOOL_TUI_INTERRUPT_INSPECTION_SIGNAL",
        "I202_TEST_TOOL_TUI_PAUSE_RESUME",
        "I202_TEST_TOOL_TUI_STOP_CONFIRMED",
        "I202_TEST_TOOL_TUI_STOP_INFRA",
        "I202_TEST_TOOL_TUI_STOP_WITHOUT_FAILURES",
        "I202_TEST_TOOL_TUI_STOP_PAUSED",
        "I202_TEST_TOOL_TUI_STOP_REJECTED",
        "I202_TEST_TOOL_TUI_CONFIRMATION_RESIZE",
        "I202_TEST_TOOL_TUI_LIVE_EVIDENCE",
        "I202_TEST_TOOL_TUI_INTERRUPT_PAUSED",
        "I202_TEST_TOOL_TUI_ADAPTIVE_CONTROLS",
        "I202_TEST_TOOL_TUI_INVISIBLE_CONFIRMATION",
        "I202_TEST_TOOL_TUI_RESUME_INSPECTION",
        "I202_TEST_TOOL_TUI_INTERRUPT_DRAINING",
    ),
    "tui-repository": (
        "I202_TEST_TOOL_TUI_REPOSITORY_ROUTES",
    ),
    "clipboard": (
        "I205_CLIPBOARD_DENIED",
        "I205_CLIPBOARD_PROTOCOL",
        "I205_CLIPBOARD_PUBLISH",
        "I205_CLIPBOARD_SCREEN",
        "I205_CLIPBOARD_COMPOSITOR",
    ),
}

OPTIONAL_COMPOSITOR = "I205_CLIPBOARD_COMPOSITOR"


def expected_partition_cases(partition: str) -> list[tuple[str, int]]:
    """Return stable identities for every logical case in one partition."""
    counts: dict[str, int] = {}
    identities = []

    for key in FOREIGN_PARTITIONS[partition]:
        counts[key] = counts.get(key, 0) + 1
        identities.append((key, counts[key]))

    return identities


def select_partition(plan: list, runner: Runner, partition: str) -> list:
    """Check the complete registered plan before selecting any callbacks."""
    owners: dict[str, str] = {}

    for name, keys in FOREIGN_PARTITIONS.items():
        for key in keys:
            if owners.setdefault(key, name) != name:
                raise ValueError(f"case belongs to multiple partitions: {key}")

    covered = set(owners) | set(PARTITION_SETUP_KEYS)

    if covered != set(RESULT_KEYS):
        raise ValueError(
            "partition result coverage mismatch: "
            f"missing={sorted(set(RESULT_KEYS) - covered)}, "
            f"unexpected={sorted(covered - set(RESULT_KEYS))}"
        )

    if set(owners) & set(PARTITION_SETUP_KEYS):
        raise ValueError("case and setup result keys overlap")

    if not set(REQUIRED_CI_RESULTS).issubset(covered):
        raise ValueError("partition plan omits required CI results")

    for key in PARTITION_SETUP_KEYS[:-1]:
        if runner.results.get(key) != PASS:
            raise ValueError(
                f"partition prerequisite is not PASS: {key}"
            )

    optional_missing = (
        runner.results.get(OPTIONAL_COMPOSITOR) == UNSUPPORTED
    )

    allowed_setup = set(PARTITION_SETUP_KEYS[:-1])

    if optional_missing:
        allowed_setup.add(OPTIONAL_COMPOSITOR)

    if set(runner.results) != allowed_setup:
        raise ValueError(
            "unexpected setup result keys: "
            f"{sorted(set(runner.results) ^ allowed_setup)}"
        )

    groups = {name: [] for name in FOREIGN_PARTITIONS}

    for key, run in plan:
        if key not in owners:
            raise ValueError(f"unassigned foreign case: {key}")
        groups[owners[key]].append((key, run))

    for name, keys in FOREIGN_PARTITIONS.items():
        expected = list(keys)

        if optional_missing and name == "clipboard":
            expected.remove(OPTIONAL_COMPOSITOR)

        actual = [key for key, _ in groups[name]]

        if actual != expected:
            raise ValueError(
                f"foreign partition inventory mismatch: {name}; "
                f"expected={expected!r}; actual={actual!r}"
            )

    return groups[partition]


def partition_evidence(
    runner: Runner, partition: str, observed: dict[str, list[str]]
) -> dict:
    """Retain explicit outcomes, not progress counters, for aggregation."""
    validate_prebuilt_identity(runner)

    cases = []

    for key, ordinal in expected_partition_cases(partition):
        outcomes = observed.get(key, [])

        if ordinal <= len(outcomes):
            status = outcomes[ordinal - 1]
            executed = True

        elif (
            key == OPTIONAL_COMPOSITOR
            and runner.results.get(key) == UNSUPPORTED
        ):
            status = UNSUPPORTED
            executed = False

        else:
            raise ValueError(f"missing case outcome: {key}:{ordinal}")

        if status not in (PASS, FAIL, UNSUPPORTED):
            raise ValueError(f"invalid case outcome: {key}:{ordinal}")

        cases.append({
            "id": f"{key}:{ordinal}",
            "key": key,
            "status": status,
            "executed": executed,
        })

    if sum(case["executed"] for case in cases) != sum(
        len(outcomes) for outcomes in observed.values()
    ):
        raise ValueError("unexpected additional foreign case outcomes")

    setup = {
        key: runner.results.get(key, FAIL)
        for key in PARTITION_SETUP_KEYS
    }

    passed = all(value == PASS for value in setup.values()) and all(
        (
            case["executed"] and case["status"] == PASS
        ) or (
            case["key"] == OPTIONAL_COMPOSITOR
            and not case["executed"]
            and case["status"] == UNSUPPORTED
        )
        for case in cases
    )

    return {
        "schema": PARTITION_SCHEMA,
        "partition": partition,
        "archiveSha256": runner.input_archive_digest,
        "providerSha256": runner.prebuilt_provider_digest,
        "setup": setup,
        "cases": cases,
        "status": PASS if passed else FAIL,
    }


def require_artifact_digest(path: Path, expected: str, label: str) -> None:
    if not isinstance(expected, str) or re.fullmatch(r"[0-9a-f]{64}", expected) is None:
        raise ValueError(f"{label}: invalid expected digest")
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"{label}: missing or nonregular artifact")
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError(f"{label}: artifact digest mismatch")


def validate_prebuilt_provider(runner: Runner) -> None:
    """Require the complete existing foreign plan against the selected artifacts."""
    if any(runner.results.get(key, FAIL) == FAIL for key in RESULT_KEYS):
        raise ValueError("overall foreign-provider verdict failed")
    if any(runner.results.get(key) != PASS for key in REQUIRED_CI_RESULTS):
        raise ValueError("required foreign-provider evidence is not PASS")
    validate_prebuilt_identity(runner)


def validate_prebuilt_identity(runner: Runner) -> None:
    if runner.prebuilt_provider is None:
        raise ValueError("prebuilt provider was not selected")
    if runner.tested_provider != runner.prebuilt_provider:
        raise ValueError("foreign plan used a different provider")
    if runner.tested_provider_digest != runner.prebuilt_provider_digest:
        raise ValueError("foreign plan used a different provider digest")

    require_artifact_digest(
        runner.prebuilt_provider, runner.prebuilt_provider_digest, "FFM provider")
    require_artifact_digest(
        runner.input_archive, runner.input_archive_digest, "JVM distribution")



def retain_failure_diagnostics(runner: Runner, destination: Path) -> None:
    """Copy failed-run evidence without merging it with a previous invocation."""
    if destination.is_symlink():
        raise ValueError("diagnostics destination must not be a symlink")
    destination = destination.resolve()
    evidence = runner.evidence.resolve()
    if destination == evidence or destination.is_relative_to(evidence) or evidence.is_relative_to(destination):
        raise ValueError("diagnostics destination overlaps temporary evidence")
    if destination.exists() and (not destination.is_dir() or any(destination.iterdir())):
        raise ValueError("diagnostics destination is not an empty directory")
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copytree(runner.evidence, destination, dirs_exist_ok=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--archive", help="portable ZIP (default: the one matching the packaged project version)")
    parser.add_argument("--keep", action="store_true", help="keep the work directory even on success")
    parser.add_argument("--ffm-provider", type=Path)
    parser.add_argument("--ffm-provider-sha256")
    parser.add_argument("--archive-sha256")
    parser.add_argument("--partition", choices=tuple(FOREIGN_PARTITIONS))
    parser.add_argument("--partition-result", type=Path)
    parser.add_argument("--diagnostics-dir", type=Path,
                        help="retain failed-run evidence in a new or empty directory")
    args = parser.parse_args()

    selected = (
        args.ffm_provider, args.ffm_provider_sha256, args.archive_sha256)
    if any(value is not None for value in selected):
        if any(value is None for value in selected) or not args.archive:
            parser.error("prebuilt provider requires an explicit archive and both artifact digests")

    if (args.partition is None) != (args.partition_result is None):
        parser.error("partition and partition-result must be supplied together")

    if args.partition is not None:
        if any(value is None for value in selected) or not args.archive:
            parser.error("partition execution requires a prebuilt provider")
        if args.partition_result.exists() or args.partition_result.is_symlink():
            parser.error("partition result destination already exists")
        if not args.partition_result.parent.is_dir():
            parser.error("partition result parent directory is missing")

    archive = locate_archive(args.archive)
    java_home = Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None
    work = Path(tempfile.mkdtemp(prefix="protos-i085b-"))
    runner = Runner(work, java_home)
    status = 1
    try:
        status = run_foreign_plan(args, archive, runner)
        return status
    finally:
        if status != 0 and args.diagnostics_dir is not None:
            try:
                retain_failure_diagnostics(runner, args.diagnostics_dir)
            except (OSError, ValueError) as error:
                print(f"failed to retain diagnostics: {error}", file=sys.stderr)


def run_foreign_plan(args: argparse.Namespace, archive: Path, runner: Runner) -> int:
    work = runner.work
    if args.ffm_provider is not None:
        runner.input_archive = archive
        runner.input_archive_digest = args.archive_sha256
        try:
            require_artifact_digest(archive, args.archive_sha256, "JVM distribution")
            require_artifact_digest(
                args.ffm_provider, args.ffm_provider_sha256, "FFM provider")
            runner.prebuilt_provider = args.ffm_provider.resolve()
            runner.prebuilt_provider_digest = args.ffm_provider_sha256
        except (OSError, ValueError) as error:
            (runner.evidence / "artifact-identity-error.txt").write_text(
                str(error) + "\n", encoding="utf-8")
            print(f"artifact identity failed: {error}", file=sys.stderr)
            return 1

    install = extract(archive, work / "install")
    protos_jar = install / "lib" / "protos.jar"
    before = snapshot(install)
    plugins = work / "plugins"
    plugins.mkdir()

    try:
        with zipfile.ZipFile(protos_jar) as packaged:
            product_major = classfile_major(
                packaged.read(
                    "com/guillermomolina/protos/cli/ProtosCli.class"
                )
            )
        runner.record(
            "PROTOS_CLASSFILE_BASELINE",
            PASS if product_major == 69 else FAIL,
            f"Protos CLI classfile major={product_major}, expected=69",
        )
    except (OSError, KeyError, ValueError, zipfile.BadZipFile) as failure:
        runner.record(
            "PROTOS_CLASSFILE_BASELINE",
            FAIL,
            f"Protos classfile inspection failed: {failure}",
        )

    javac = java_major([runner.tool("javac"), "--version"])
    java = java_major([runner.tool("java"), "-version"])
    native_supported = (
        platform.system() == "Linux"
        and platform.machine() in ("x86_64", "amd64")
        and javac == 25
        and java == 25
    )
    native_reason = (
        f"requires Linux x86_64 with JDK 25; found {platform.system()} "
        f"{platform.machine()} javac={javac} java={java}"
    )

    launch = runner.run(
        "portable-jvm-launch",
        [str(install / "bin" / "protos"), "-e", 'print("I085-B-LAUNCH")'],
        work,
        runner.environment(),
    )
    runner.record(
        "PORTABLE_JVM_LAUNCH",
        PASS if launch.returncode == 0 and launch.stdout == "I085-B-LAUNCH\n" else FAIL,
    )

    plan: list = []
    opaque = build_plugin(runner, "opaque", 21, protos_jar, plugins)
    libc = build_plugin(runner, "libc", 25, protos_jar, plugins) if native_supported else None
    java_jar = build_plugin(runner, "java", 21, protos_jar, plugins)

    if opaque is not None:
        plan.append(("PROTOS_OPAQUE_PROVIDER", lambda: check_program(runner, "PROTOS_OPAQUE_PROVIDER", install, "providers/opaque-provider.protos",
                      [opaque], "I085-B-OPAQUE-PASS",
                      [f"provider-loaded {OPAQUE}", f"session-open {OPAQUE}"])))
    else:
        runner.record("PROTOS_OPAQUE_PROVIDER", FAIL, "plugin JAR not built")

    if not native_supported:
        runner.record("PROTOS_NATIVE_FFM_PROVIDER", UNSUPPORTED, native_reason)
        runner.record("PROTOS_MULTIPLE_PROVIDERS", UNSUPPORTED, native_reason)
    elif libc is None or opaque is None:
        runner.record("PROTOS_NATIVE_FFM_PROVIDER", FAIL, "plugin JAR not built")
        runner.record("PROTOS_MULTIPLE_PROVIDERS", FAIL, "plugin JAR not built")
    else:
        plan.append(("PROTOS_NATIVE_FFM_PROVIDER", lambda: check_program(runner, "PROTOS_NATIVE_FFM_PROVIDER", install, "providers/native-ffm-provider.protos",
                      [libc], "I085-B-FFM-PASS",
                      [f"provider-loaded {LIBC}", f"session-open {LIBC}"])))
        plan.append(("PROTOS_MULTIPLE_PROVIDERS", lambda: check_program(runner, "PROTOS_MULTIPLE_PROVIDERS", install, "providers/multiple-providers.protos",
                      [opaque, libc], "I085-B-MULTIPLE-PASS",
                      [f"provider-loaded {OPAQUE}", f"provider-loaded {LIBC}",
                       f"session-open {OPAQUE}", f"session-open {LIBC}"])))

    java_session = [f"provider-loaded {JAVA}", f"session-open {JAVA}",
                    "jdk-origin java.base java.base"]
    for key, program, marker in (
        ("PROTOS_JAVA_MATH_PROVIDER", "providers/java-math.protos", "I085-B-JAVA-MATH-PASS"),
        ("PROTOS_JAVA_DATE_PROVIDER", "providers/java-date.protos", "I085-B-JAVA-DATE-PASS"),
    ):
        if java_jar is None:
            runner.record(key, FAIL, "plugin JAR not built")
        else:
            plan.append((key, lambda key=key, program=program, marker=marker: check_program(
                runner, key, install, program, [java_jar], marker, java_session)))

    ids = {opaque: OPAQUE, libc: LIBC, java_jar: JAVA}
    configured = [jar for jar in (opaque, libc, java_jar) if jar is not None]
    loaded = [f"provider-loaded {ids[jar]}" for jar in configured]

    # The handled form: the Error is observed inside Protos.
    plan.append(("NO_PROVIDER_NEGATIVE", lambda: check_program(runner, "NO_PROVIDER_NEGATIVE", install, "providers/missing-provider.protos",
                  [], "I085-B-MISSING-PASS", [])))
    if configured:
        plan.append(("NO_PROVIDER_NEGATIVE", lambda: check_program(runner, "NO_PROVIDER_NEGATIVE", install, "providers/missing-provider.protos",
                      configured, "I085-B-MISSING-PASS", loaded)))
    # The unhandled form must fail the process, never report false success.
    plan.append(("NO_PROVIDER_NEGATIVE", lambda: check_failure(runner, "NO_PROVIDER_NEGATIVE", install,
                  [str(CASES / "providers/missing-provider-direct.protos")], "no-provider-direct",
                  "I085-B-MISSING-DIRECT-UNREACHABLE", [])))

    # Without --foreign-provider-path nothing is discovered, even when the plugin
    # JARs sit on CLASSPATH and in the working directory.
    if configured:
        for jar in configured:
            shutil.copy2(jar, work / jar.name)
        exposed = runner.environment({"CLASSPATH": os.pathsep.join(str(j) for j in configured)})
        plan.append(("DEFAULT_ZERO_DISCOVERY", lambda: check_failure(runner, "DEFAULT_ZERO_DISCOVERY", install,
                      [str(CASES / "providers/opaque-provider.protos")], "zero-discovery-opaque",
                      "I085-B-OPAQUE-PASS", [], exposed)))
        if libc is not None:
            plan.append(("DEFAULT_ZERO_DISCOVERY", lambda: check_failure(runner, "DEFAULT_ZERO_DISCOVERY", install,
                          [str(CASES / "providers/native-ffm-provider.protos")], "zero-discovery-libc",
                          "I085-B-FFM-PASS", [], exposed)))
        if java_jar is not None:
            for program in ("java-math", "java-date"):
                plan.append(("DEFAULT_ZERO_DISCOVERY", lambda program=program: check_failure(runner, "DEFAULT_ZERO_DISCOVERY", install,
                              [str(CASES / "providers" / f"{program}.protos")], f"zero-discovery-{program}",
                              "-PASS", [], exposed)))
        plan.append(("UNUSED_PROVIDER_NO_SESSION", lambda: check_program(runner, "UNUSED_PROVIDER_NO_SESSION", install, "providers/unused-provider.protos",
                      configured, "I085-B-UNUSED-PASS", loaded)))
    else:
        runner.record("DEFAULT_ZERO_DISCOVERY", FAIL, "no plugin JAR built")
        runner.record("UNUSED_PROVIDER_NO_SESSION", FAIL, "no plugin JAR built")

    # LIB029_MISSING loads no provider or library and does not depend on the I169 launcher.
    plan.append(("LIB029_MISSING", lambda: check_program(runner, "LIB029_MISSING", install, "sqlite-missing.protos",
                                     [], "LIB029-MISSING-PASS", [])))
    plan_standalone_nonterminal(runner, install, plan)
    if check_i169_baseline(runner, install):
        plan_i169_cli(runner, install, plan)
        plan_i144(runner, install, protos_jar, plugins, native_supported, native_reason, plan)
    else:
        # A stale archive cannot validate the current launcher: nothing native is attempted.
        for key in (*native_keys(), "I169_CLI_INVALID_OPTIONS", "I169_TOOLS_DENIED"):
            runner.record(key, FAIL, "not run: I169 distribution baseline failed")

    if args.partition is not None:
        try:
            plan = select_partition(plan, runner, args.partition)
        except ValueError as error:
            (runner.evidence / "partition-plan-error.txt").write_text(
                str(error) + "\n", encoding="utf-8")
            print(f"partition plan failed: {error}", file=sys.stderr)
            return 1

    observed: dict[str, list[str]] = {}

    global PROGRESS
    phase = "foreign-provider"
    if args.partition is not None:
        phase += "/" + args.partition

    PROGRESS = Progress(phase, len(plan))

    try:
        for key, run in plan:
            if args.partition is not None:
                runner.case_results = {}

            try:
                run()
            finally:
                recorded = runner.case_results
                runner.case_results = None

            if args.partition is not None:
                if recorded is None or tuple(recorded) != (key,):
                    raise ValueError(
                        f"unexpected callback result keys: {key}: {recorded!r}"
                    )

                observed.setdefault(key, []).append(recorded[key])

        PROGRESS.finish()
    finally:
        PROGRESS = None

    after = snapshot(install)
    changed = sorted(set(before.items()) ^ set(after.items()))
    runner.record("DISTRIBUTION_UNMODIFIED", FAIL if changed else PASS,
                  f"changed: {sorted({name for name, _ in changed})}" if changed else None)

    if args.partition is not None:
        try:
            document = partition_evidence(
                runner, args.partition, observed)

            with args.partition_result.open("x", encoding="utf-8") as output:
                json.dump(document, output, sort_keys=True, indent=2)
                output.write("\n")

            for key, status in document["setup"].items():
                print(f"{key}={status}")

            for case in document["cases"]:
                print(f'{case["id"]}={case["status"]}')

            failed = document["status"] != PASS
            print(f'FOREIGN_PARTITION={args.partition}')
            print(f'FOREIGN_PARTITION_STATUS={document["status"]}')

        except (OSError, ValueError) as error:
            failed = True
            (runner.evidence / "partition-evidence-error.txt").write_text(
                str(error) + "\n", encoding="utf-8")
            print(f"partition evidence failed: {error}", file=sys.stderr)
    else:
        print(f"archive={archive}")
        for key in RESULT_KEYS:
            status = runner.results.get(key, FAIL)
            print(f"{key}={status}")
            for note in runner.notes.get(key, []):
                print(f"  {note}")
        failed = any(runner.results.get(key, FAIL) == FAIL for key in RESULT_KEYS)
        if args.ffm_provider is not None:
            try:
                validate_prebuilt_provider(runner)
            except (OSError, ValueError) as error:
                failed = True
                (runner.evidence / "artifact-identity-error.txt").write_text(
                    str(error) + "\n", encoding="utf-8")
                print(f"artifact identity failed: {error}", file=sys.stderr)
    if failed or args.keep:
        print(f"evidence={runner.evidence}")
    else:
        shutil.rmtree(work)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
