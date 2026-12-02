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

"""Bounded parser acceptance for an existing JVM or installed Native launcher.

Use --compare-executable to require exact JVM/Native projection parity in the
same invocation. No executable is built and no dependencies are installed.
"""

import argparse
import base64
import importlib.util
import os
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
_spec = importlib.util.spec_from_file_location(
    "source_lexer_acceptance", ROOT / "scripts/i185-source-lexer-native-smoke.py")
lexer = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(lexer)
require = lexer.require

SMOKE_CHECKS = (
    "parser exports", "program root", "slot creation tree", "retention disabled",
    "retained pieces reconstruct the source", "scalar positions", "contextual if",
    "named argument", "trailing body", "syntax failure", "duplicate label",
    "unexpected end", "record limit", "depth limit", "lexical failure propagates",
    "effects are not executed", "fresh results", "parser module identity",
    "parser Standard Library public surface", "no parser private surface",
)
SOURCES = (
    "", "x: 1 + 2", "f(a: 1, ...xs) { b }", "(a: 1, ...rest) => { a }",
    "if(a: true) { b } else { c }", "while(a) { b }", "{ b } until(c)",
    "for(i in xs) { i }", "for(i, 0, 10, 2) { i }", "match(x) { a: b }",
    "return[0].name: x", "return (%{ a: 1 })", "super.true()",
    "[a: 1, ...xs][0]", "{ ...base; x: 1 }", "x: '😀'\r\n",
    "a[0]: 1", "f(a: 1, a: 2)", "f(", "a @",
)


def launcher(path, expected):
    executable = path.absolute()
    require(executable.is_file() and os.access(executable, os.X_OK),
            f"supply an existing executable: {executable}")
    root, mode = lexer.distribution_mode(executable)
    require(mode != "checkout" and not root.resolve().is_relative_to(ROOT.resolve()),
            "installed acceptance requires a distribution outside the checkout")
    if expected == "native":
        require(mode == "native", f"expected Native distribution, got {mode}")
        require(not root.resolve().is_relative_to(ROOT.resolve()),
                "Native distribution must be installed outside the checkout")
    else:
        require(mode != "native" and not os.access(root / "libexec/protos-native", os.X_OK),
                "JVM acceptance cannot use a Native launcher")
    return executable


def projections(executable, project):
    encoded = [base64.urlsafe_b64encode(text.encode("utf-8")).decode("ascii").rstrip("=")
               for text in SOURCES]
    lines = lexer.run_ok(executable, project, "Main.protos", "parse", *encoded)
    require(len(lines) == len(SOURCES) * 3 + 1, "unexpected parser framing record count")
    for ordinal in range(len(SOURCES)):
        first = ordinal * 3
        require(lines[first] == f"INPUT {ordinal}", "missing or duplicate INPUT ordinal")
        outcome = lines[first + 1]
        if ordinal < 16:
            require(outcome.startswith("PARSE OK (Program ") and outcome.endswith(")"),
                    f"expected complete AST for {SOURCES[ordinal]!r}: {outcome}")
        else:
            category = "LEXICAL" if ordinal == 19 else "SYNTAX"
            fields = outcome.split(" ")
            require(len(fields) == 5 and fields[:2] == ["PARSE", category]
                    and fields[3].isdigit() and fields[4].isdigit(),
                    f"expected located {category} rejection: {outcome}")
        require(lines[first + 2] == "END", "missing END")
    require(lines[-1] == f"DONE {len(SOURCES)}", "missing final completion marker")
    return lines


def accept(executable, project, contracts):
    lines = lexer.run_ok(executable, project, "Main.protos", "parse-smoke")
    require(lines == [f"PASS {check}" for check in SMOKE_CHECKS]
            + ["SOURCE-PARSER-SMOKE PASS"], "incomplete parser smoke:\n" + "\n".join(lines))
    for _ in range(2):
        lines = lexer.run_ok(executable, project, "Main.protos", "parse-isolation")
        require(lines == ["MARKER ABSENT", "PASS parser marker set in this Process",
                          "SOURCE-PARSER-ISOLATION PASS"], "parser Process isolation failed")
    code, lines, errors = lexer.run(executable, contracts, "Run.protos")
    lexer.check_contract_summary(lines, code)
    for suite in ("ParserContract", "ParserGrammar", "ParserLimits"):
        require(any(line.startswith(f"PASS {suite}: ") for line in lines),
                f"no executed tests for {suite}: {errors[-2000:]}")
    return projections(executable, project)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("executable", type=Path)
    parser.add_argument("--mode", choices=("jvm", "native"), required=True)
    parser.add_argument("--compare-executable", type=Path,
                        help="opposite-mode launcher; require identical structural projections")
    args = parser.parse_args()
    executable = launcher(args.executable, args.mode)
    other = None
    if args.compare_executable:
        other = launcher(args.compare_executable, "jvm" if args.mode == "native" else "native")
    with tempfile.TemporaryDirectory(prefix="source-parser-") as directory:
        project = Path(directory) / "project"
        project.mkdir()
        shutil.copyfile(lexer.FIXTURE / "Main.protos", project / "Main.protos")
        contracts = Path(directory) / "contracts"
        shutil.copytree(lexer.PUBLIC_CONTRACTS, contracts)
        actual = accept(executable, project, contracts)
        if other:
            expected = accept(other, project, contracts)
            for ordinal, (left, right) in enumerate(zip(actual, expected)):
                require(left == right, f"JVM/Native projection mismatch at line {ordinal}:"
                        f"\n{left}\n{right}")
            require(len(actual) == len(expected), "JVM/Native record count mismatch")
            print("SOURCE_PARSER_JVM_NATIVE_PARITY=PASS")
    print(f"SOURCE_PARSER_{args.mode.upper()}_ACCEPTANCE=PASS")


if __name__ == "__main__":
    try:
        main()
    except (AssertionError, OSError, ValueError) as failure:
        print(f"FAIL {failure}", file=sys.stderr)
        sys.exit(1)
