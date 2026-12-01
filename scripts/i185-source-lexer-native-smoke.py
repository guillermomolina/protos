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

"""I185 protos-source bounded smoke against an installed Protos distribution.

The executable must be a distribution launcher ``<root>/bin/protos``. Its mode
is established from the distribution layout used by that launcher, never from
a command-line claim: ``<root>/libexec/protos-native`` with ``SOURCE.txt`` is a
Native distribution, ``<root>/lib/protos.jar`` a JVM distribution, and
anything else a source checkout. ``--mode native`` requires a Native layout
outside this checkout; otherwise the script fails instead of printing a Native
PASS. PROTOS_HOME is not forced: the launcher sets it from its own root.

The script stages protos/tests/package-tool/source-lexer/ with an exact copy
of protos/packages/source/ as its workspace member ``source`` (and a separate
copy of the package as a root project) in a temporary directory, then runs:

- ``protos run Main smoke``: bounded semantic checks with no grants;
- ``protos run Main isolation`` twice, in two Processes: each must observe the
  module marker absent although the previous Process set it;
- ``protos run tests/Run``: the package-local contracts, fail closed.

It does not build, install, publish, use the network, or change repository
files, and it does not run the exhaustive Unicode or corpus gates.
"""

import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = ROOT / "protos" / "packages" / "source"
FIXTURE = ROOT / "protos" / "tests" / "package-tool" / "source-lexer"

SMOKE_CHECKS = (
    "strict lexing succeeds",
    "lossless reconstruction",
    "string decoding",
    "escape span",
    "numeric spelling",
    "supplementary identifier",
    "triple string value",
    "eof position",
    "non-NFC identifier rejected",
    "unicode start property",
    "recovery diagnostics",
    "recovery error piece",
    "highlight classification",
    "source limit",
    "piece limit",
    "empty source",
    "bom preserved",
    "separate results",
    "no filesystem authority",
    "no network authority",
    "no clock authority",
    "no entropy authority",
    "executable-looking source is not executed",
    "module identity is cached within the Actor",
    "highlight module identity",
    "private sources are not dependency exports",
    "no lexer private surface",
)


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def distribution_mode(executable):
    """Mode of the launcher's distribution, from the layout bin/protos uses."""
    require(executable.name == "protos" and executable.parent.name == "bin",
            f"expected a distribution launcher <root>/bin/protos, got {executable}")
    root = executable.parent.parent
    if (root / "libexec" / "protos-native").is_file() and (root / "SOURCE.txt").is_file():
        return root, "native"
    if (root / "lib" / "protos.jar").is_file():
        return root, "jvm-distribution"
    return root, "checkout"


def run(executable, cwd, *arguments):
    environment = os.environ.copy()
    environment.pop("PROTOS_HOME", None)
    result = subprocess.run(
        [str(executable), "run", *arguments], cwd=cwd, env=environment,
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=600, check=False,
    )
    output = result.stdout.decode("utf-8", "strict")
    return result.returncode, output.splitlines(), result.stderr.decode("utf-8", "replace")


def run_ok(executable, cwd, *arguments):
    code, lines, errors = run(executable, cwd, *arguments)
    require(code == 0, f"protos run {' '.join(arguments)} exited {code}: {errors[-2000:]}\n"
            + "\n".join(lines[-40:]))
    return lines


def check_contract_summary(lines, code):
    """Fail closed: a SUMMARY consistent with the PASS/FAIL lines, no failure, nonzero tests."""
    passes = [line for line in lines if line.startswith("PASS ")]
    failures = [line for line in lines if line.startswith("FAIL ")]
    require(lines, "no output from tests/Run")
    match = re.fullmatch(r"SUMMARY suites=(\d+) total=(\d+) passed=(\d+) failed=(\d+)", lines[-1])
    require(match is not None, "missing or truncated SUMMARY:\n" + "\n".join(lines[-20:]))
    suites, total, passed, failed = (int(value) for value in match.groups())
    require(not failures and failed == 0, "\n".join(failures) or lines[-1])
    require(passed > 0 and passed == total == len(passes), f"inconsistent summary: {lines[-1]}")
    require(code == 0, f"tests/Run exited {code}")
    return suites, passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("executable", type=Path)
    parser.add_argument("--mode", choices=("jvm", "native"), required=True)
    args = parser.parse_args()
    executable = args.executable.absolute()
    require(executable.is_file() and os.access(executable, os.X_OK),
            "supply an already-built executable")
    root, mode = distribution_mode(executable)
    if args.mode == "native":
        require(mode == "native",
                f"{executable} is a {mode} launcher; a Native PASS requires an installed "
                "Native distribution (libexec/protos-native and SOURCE.txt)")
        require(root.resolve() != ROOT,
                "the Native gate must use an installed distribution, not this checkout")
    print(f"I185 executable {executable} distribution root {root} mode {mode}")

    with tempfile.TemporaryDirectory(prefix="i185-source-lexer-") as directory:
        project = Path(directory) / "project"
        shutil.copytree(FIXTURE, project)
        shutil.copytree(PACKAGE, project / "source")
        package_root = Path(directory) / "protos-source"
        shutil.copytree(PACKAGE, package_root)

        lines = run_ok(executable, project, "Main", "smoke")
        require(not any(line.startswith("FAIL ") for line in lines), "\n".join(lines))
        for check in SMOKE_CHECKS:
            require(f"PASS {check}" in lines, f"missing PASS {check}\n" + "\n".join(lines))
        require(lines[-1] == "SOURCE-LEXER-SMOKE PASS", "\n".join(lines))
        print(f"PASS smoke ({len(SMOKE_CHECKS)} checks)")

        for round_number in (1, 2):
            lines = run_ok(executable, project, "Main", "isolation")
            require("MARKER ABSENT" in lines and "SOURCE-LEXER-ISOLATION PASS" in lines,
                    f"isolation round {round_number}:\n" + "\n".join(lines))
        print("PASS independent Processes do not share mutable module state")

        code, lines, errors = run(executable, package_root, "tests/Run")
        suites, passed = check_contract_summary(lines, code)
        print(f"PASS package contracts ({suites} suites, {passed} tests)")

    label = {"native": "NATIVE", "jvm-distribution": "JVM_DISTRIBUTION", "checkout": "CHECKOUT"}[mode]
    print(f"I185_{label}_SOURCE_LEXER_SMOKE=PASS")


if __name__ == "__main__":
    try:
        main()
    except AssertionError as failure:
        print(f"FAIL {failure}", file=sys.stderr)
        sys.exit(1)
