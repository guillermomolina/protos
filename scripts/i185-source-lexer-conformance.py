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

"""Manual Unicode 17 conformance and installed public source-analysis acceptance.

Public contracts and corpus modes use installed Standard Library modules.
Private contracts, XID and NFC use the exact checked-out sources through
protos/SourceWhitebox.protos, explicitly labelled repository-source evidence.
The harness builds nothing; carrier regeneration determinism is checked only
when the human invokes this manual gate. Partial runs cannot report overall PASS.
"""

import argparse
import base64
import importlib.util
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_LIBRARY = ROOT / "protos/lib/source"
PUBLIC_CONTRACTS = ROOT / "protos/tests/conformance/library/source"
WHITEBOX = ROOT / "protos/SourceWhitebox.protos"
FIXTURE = ROOT / "protos/tests/parser/source"
UNICODE = ROOT / "src" / "test" / "resources" / "unicode" / "17.0.0"
BINARY = ROOT / "src" / "main" / "resources" / "com" / "guillermomolina" / "protos" / "lexer" / "unicode17.bin"
CARRIER = SOURCE_LIBRARY / "internal" / "UnicodeData.protos"
GENERATOR = ROOT / "tools" / "generate_unicode17_data.py"
PROTOS_ROOTS = ("protos/lib", "protos/tutorials", "protos/examples", "protos/tools",
                "protos/tests", "protos/benchmarks/source")
MARKDOWN_ROOTS = ("docs", "spec", "protos")
EXCLUDED_MARKDOWN = "protos/tests/conformance/"
SECTIONS = ("contracts", "carrier", "xid", "nfc", "corpus", "markdown")
ROLES = {"plain", "comment", "string", "escape", "number", "languageVariable", "control",
         "literal", "operator", "punctuation", "invalid"}
MAX_SCALAR = 0x10FFFF
NFC_BATCH = 2000
FILE_BATCH = 150
FILE_BATCH_BYTES = 1_500_000


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def distribution_mode(executable):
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
        [str(executable), *arguments], cwd=cwd, env=environment,
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=7200, check=False,
    )
    lines = result.stdout.decode("utf-8", "strict").splitlines()
    return result.returncode, lines, result.stderr.decode("utf-8", "replace")


def run_ok(executable, cwd, *arguments):
    code, lines, errors = run(executable, cwd, *arguments)
    require(code == 0, f"protos {arguments[0]} exited {code}: {errors[-3000:]}\n"
            + "\n".join(lines[-20:]))
    return lines


def exact_text(path):
    """Exact UTF-8 text: no BOM removal and no newline translation."""
    return path.read_bytes().decode("utf-8", errors="strict")


def strip_comment(line):
    return line.split("#", 1)[0].strip()


# Sections ---------------------------------------------------------------------------------


def section_contracts(context):
    def checked(cwd, entry, arguments, required, label):
        code, lines, errors = run(context["executable"], cwd, entry, *arguments)
        passes = [line for line in lines if line.startswith("PASS ")]
        failures = [line for line in lines if line.startswith("FAIL ")]
        require(lines, f"no output from {label}: {errors[-2000:]}")
        match = re.fullmatch(r"SUMMARY suites=(\d+) total=(\d+) passed=(\d+) failed=(\d+)", lines[-1])
        require(match is not None, f"missing or truncated {label} SUMMARY")
        suites, total, passed, failed = (int(value) for value in match.groups())
        require(not failures and failed == 0 and code == 0, f"{label}: " + "\n".join(failures))
        require(passed > 0 and passed == total == len(passes), f"inconsistent summary: {lines[-1]}")
        require(suites == len(required), f"wrong suite count: {label}")
        for suite in required:
            require(any(line.startswith(f"PASS {suite}: ") for line in passes), f"missing {suite}")
        print(f"PASS {label}: {passed} tests", flush=True)
        return passed

    public = checked(context["contract_root"], "Run.protos", (),
                     ("LexerContract", "LexerRecognition", "LexerRecovery", "HighlightContract",
                      "ParserContract", "ParserGrammar", "ParserLimits"),
                     "installed public Standard Library contracts")
    private = checked(ROOT, str(WHITEBOX), ("contracts",), ("UnicodeContract", "ArrayBuilderContract"),
                      "private repository-source contracts")
    return f"{public} installed public and {private} private repository-source tests"


def section_carrier(context):
    binary = BINARY.read_bytes()
    carrier = exact_text(CARRIER)
    chunks = re.findall(r'^    "([A-Za-z0-9_-]*)"', carrier, re.M)
    require(chunks, "no carrier chunks")
    decoded = bytearray()
    for index, chunk in enumerate(chunks):
        piece = base64.urlsafe_b64decode(chunk + "=" * (-len(chunk) % 4))
        require(base64.urlsafe_b64encode(piece).decode("ascii").rstrip("=") == chunk,
                f"chunk {index} is not canonical unpadded Base64url")
        if index < len(chunks) - 1:
            require(len(piece) == 3072, f"chunk {index} has {len(piece)} bytes")
        decoded.extend(piece)
    require(bytes(decoded) == binary, "carrier payload differs from unicode17.bin")
    require(f"byteCount: {len(binary)}\n" in carrier, "declared byte count")
    spec = importlib.util.spec_from_file_location("i185_unicode_generator", GENERATOR)
    generator = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(generator)
    rendered = generator.render_guest_carrier(binary)
    require(rendered == generator.render_guest_carrier(binary), "generator is not deterministic")
    require(rendered == carrier, "committed carrier differs from the generator's rendering")
    return f"{len(binary)} bytes in {len(chunks)} chunks"


def section_xid(context):
    expected = {"S": set(), "C": set()}
    lines = exact_text(UNICODE / "DerivedCoreProperties.txt").splitlines()
    require(lines[0] == "# DerivedCoreProperties-17.0.0.txt", "unexpected UCD version")
    for line in lines:
        data = strip_comment(line)
        if not data:
            continue
        field, prop = (part.strip() for part in data.split(";")[:2])
        tag = {"XID_Start": "S", "XID_Continue": "C"}.get(prop)
        if tag:
            first, _, last = field.partition("..")
            expected[tag].update(range(int(first, 16), int(last or first, 16) + 1))
    require(expected["S"] and expected["C"], "official properties missing")
    actual = {"S": set(), "C": set()}
    print("PRIVATE REPOSITORY-SOURCE xid", flush=True)
    output = run_ok(context["executable"], ROOT, str(WHITEBOX), "xid")
    require(output and output[-1] == "CONFORMANCE-DONE", "missing completion marker")
    require(output.count("CONFORMANCE-DONE") == 1, "duplicate completion marker")
    previous = {"S": -1, "C": -1}
    for line in output[:-1]:
        match = re.fullmatch(r"([SC]) (\d+) (\d+)", line)
        require(match is not None, f"malformed XID record: {line!r}")
        tag, low, high = match.group(1), int(match.group(2)), int(match.group(3))
        require(0 <= low <= high <= MAX_SCALAR, f"bad range {line!r}")
        require(low > previous[tag] + 1, f"unordered or unmerged range {line!r}")
        previous[tag] = high
        actual[tag].update(range(low, high + 1))
    for tag, name in (("S", "XID_Start"), ("C", "XID_Continue")):
        require(actual[tag], f"no {name} records")
        difference = expected[tag] ^ actual[tag]
        require(not difference, f"{name} mismatch at U+{min(difference):04X}" if difference else "")
    return "U+0000..U+10FFFF"


def section_nfc(context):
    print("PRIVATE REPOSITORY-SOURCE nfc", flush=True)
    lines = exact_text(UNICODE / "NormalizationTest.txt").splitlines()
    require(lines[0] == "# NormalizationTest-17.0.0.txt", "unexpected UCD version")
    cases = []
    for number, line in enumerate(lines, 1):
        data = strip_comment(line)
        if not data or data.startswith("@"):
            continue
        c1, c2, c3, c4, c5 = (column.strip() for column in data.split(";")[:5])
        for column, (value, verdict) in enumerate(
                ((c1, c1 == c2), (c2, True), (c3, c3 == c2), (c4, True), (c5, c5 == c4)), 1):
            cases.append((f"NormalizationTest.txt line {number} c{column}", value or ".", verdict))
    explicit = (("1100 1161", False), ("AC00 11A8", False), ("AC01", True),
                ("0061 0305 0301", True), ("0061 0316 0301", False),
                ("0078 0301 0316", False), ("0078 0316 0301", True), ("0301 0061", True),
                ("0301 0316", False), (".", True),
                ("0078" + " 0316" * 500 + " 0301" * 500, True),
                ("0078" + " 0301 0316" * 500, False))
    cases.extend(("explicit case", value, verdict) for value, verdict in explicit)
    for first in range(0, len(cases), NFC_BATCH):
        batch = cases[first:first + NFC_BATCH]
        output = run_ok(context["executable"], ROOT, str(WHITEBOX), "nfc",
                        *(value for _, value, _ in batch))
        require(output and output[-1] == "CONFORMANCE-DONE", "missing completion marker")
        verdicts = "".join(output[:-1])
        require(len(verdicts) == len(batch), f"{len(verdicts)} verdicts for {len(batch)} cases")
        require(set(verdicts) <= {"0", "1"}, "verdicts must be exactly 0 or 1")
        for (label, value, verdict), actual in zip(batch, verdicts):
            require((actual == "1") == verdict, f"NFC mismatch at {label} [{value[:80]}]")
    return f"{len(cases)} cases"


class Frames:
    def __init__(self, lines):
        self.lines = lines
        self.next = 0

    def line(self):
        require(self.next < len(self.lines), "truncated guest output")
        self.next += 1
        return self.lines[self.next - 1]

    def fields(self, tag, count):
        line = self.line()
        fields = line.split(" ")
        require(len(fields) == count and fields[0] == tag, f"expected {tag} record, got {line!r}")
        return fields

    def expect(self, exact):
        line = self.line()
        require(line == exact, f"expected {exact!r}, got {line!r}")

    def end(self):
        require(self.next == len(self.lines), "unconsumed guest output")

    @staticmethod
    def text(field):
        return "" if field == "." else base64.urlsafe_b64decode(
            field + "=" * (-len(field) % 4)).decode("utf-8")

    def piece(self, tag):
        fields = self.fields(tag, 8)
        return (fields[1], int(fields[2]), int(fields[3]), self.text(fields[4]))

    def records(self):
        strict = self.line().split(" ")
        require(strict[0] == "STRICT" and strict[1] in ("OK", "REJECT"), "expected STRICT")
        ok = strict[1] == "OK"
        require(len(strict) == (3 if ok else 5), "STRICT fields")
        for _ in range(int(strict[2]) if ok else 0):
            self.piece("P")
        recover = self.fields("RECOVER", 3)
        pieces = [self.piece("R") for _ in range(int(recover[1]))]
        diagnostics = [tuple(self.fields("D", 4)[1:]) for _ in range(int(recover[2]))]
        highlight = self.fields("HIGHLIGHT", 3)
        runs = []
        for _ in range(int(highlight[1])):
            fields = self.fields("H", 5)
            runs.append((fields[1], int(fields[2]), int(fields[3]), self.text(fields[4])))
        highlighted = [tuple(self.fields("HD", 4)[1:]) for _ in range(int(highlight[2]))]
        self.expect("END")
        return {"strict": ok, "R": pieces, "D": diagnostics, "H": runs, "HD": highlighted}


def verify(label, source, records):
    length = len(source)
    for key, with_eof in (("R", True), ("H", False)):
        pieces = records[key]
        require(pieces or not with_eof, f"{label}: empty piece Array")
        position = 0
        rebuilt = []
        for index, (kind, start, end, raw) in enumerate(pieces):
            require(start == position, f"{label}: gap or overlap at scalar {position} ({key})")
            if with_eof and index == len(pieces) - 1:
                require(kind == "EOF" and start == end == length and raw == "",
                        f"{label}: final EOF ({key})")
            else:
                require(kind != "EOF", f"{label}: EOF before the end ({key})")
                require(end > start and len(raw) == end - start,
                        f"{label}: bad span [{start}, {end}) ({key})")
            if key == "H":
                require(kind in ROLES, f"{label}: unknown role {kind}")
            rebuilt.append(raw)
            position = end
        require(position == length and "".join(rebuilt) == source,
                f"{label}: {key} does not reproduce the source")
    errors = [(str(start), str(end)) for kind, start, end, _ in records["R"] if kind == "ERROR"]
    require(errors == [(start, end) for _, start, end in records["D"]],
            f"{label}: ERROR pieces and diagnostics differ")
    require(records["D"] == records["HD"], f"{label}: highlight diagnostics differ")
    require(records["strict"] == (not records["D"]), f"{label}: strict and recovery disagree")


def batches(paths):
    batch, size = [], 0
    for path in paths:
        weight = (ROOT / path).stat().st_size
        if batch and (len(batch) >= FILE_BATCH or size + weight > FILE_BATCH_BYTES):
            yield batch
            batch, size = [], 0
        batch.append(path)
        size += weight
    if batch:
        yield batch


def staged_corpus(context, paths):
    corpus = context["directory"] / "corpus"
    for path in paths:
        target = corpus / path
        if not target.exists():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / path, target)
    return f"--allow-filesystem={corpus}"


def section_corpus(context):
    files = sorted(str(path.relative_to(ROOT)) for root in PROTOS_ROOTS
                   for path in (ROOT / root).rglob("*.protos") if path.is_file())
    files.append("protos/SourceWhitebox.protos")
    require(files, "empty corpus")
    grant = staged_corpus(context, files)
    failures, invalid = [], 0
    for batch in batches(files):
        frames = Frames(run_ok(context["executable"], context["project"], grant, "Main.protos", "files", *batch))
        for index, path in enumerate(batch):
            frames.expect(f"INPUT {index}")
            records = frames.records()
            invalid += 0 if records["strict"] else 1
            try:
                verify(path, exact_text(ROOT / path), records)
            except AssertionError as failure:
                failures.append(str(failure))
        frames.expect(f"DONE {len(batch)}")
        frames.end()
    require(not failures, f"{len(failures)} file(s) failed:\n" + "\n".join(failures))
    return f"{len(files)} .protos files ({invalid} lexically invalid)"


def section_markdown(context):
    documents = sorted(str(path.relative_to(ROOT)) for root in MARKDOWN_ROOTS
                       for path in (ROOT / root).rglob("*.md")
                       if path.is_file() and not str(path.relative_to(ROOT)).startswith(EXCLUDED_MARKDOWN))
    documents.append("README.md")
    grant = staged_corpus(context, documents)
    failures, blocks = [], 0
    for batch in batches(documents):
        frames = Frames(run_ok(context["executable"], context["project"], grant, "Main.protos",
                               "markdown-files", *batch))
        for index, path in enumerate(batch):
            header = frames.fields("DOCUMENT", 3)
            require(header[1] == str(index), f"document identity for {path}")
            for ordinal in range(int(header[2])):
                block = frames.fields("BLOCK", 3)
                require(block[1] == str(ordinal), f"block ordinal in {path}")
                records = frames.records()
                try:
                    verify(f"{path} protos block {ordinal}", Frames.text(block[2]), records)
                except AssertionError as failure:
                    failures.append(str(failure))
                blocks += 1
        frames.expect(f"DONE {len(batch)}")
        frames.end()
    require(blocks > 0, "no protos fenced blocks were extracted")
    require(not failures, f"{len(failures)} block(s) failed:\n" + "\n".join(failures))
    return f"{len(documents)} documents, {blocks} protos blocks"


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("executable", type=Path)
    parser.add_argument("--section", action="append", choices=SECTIONS + ("all",))
    parser.add_argument("--skip-corpus", action="store_true",
                        help="compatibility: run every section except corpus and markdown")
    parser.add_argument("--require-mode", choices=("native", "jvm-distribution", "checkout"))
    args = parser.parse_args()
    executable = args.executable.absolute()
    require(executable.is_file() and os.access(executable, os.X_OK),
            "supply an already-built executable")
    root, mode = distribution_mode(executable)
    if args.require_mode:
        require(mode == args.require_mode, f"{executable} is a {mode} launcher, not {args.require_mode}")
    require(mode != "checkout" and not root.resolve().is_relative_to(ROOT.resolve()),
            "public acceptance requires an installed distribution outside the checkout")
    print("Public sections use installed modules; contracts/xid/nfc also execute explicitly labelled private repository sources")
    print(f"I185 executable {executable} distribution root {root} mode {mode}")

    selected = args.section or ["all"]
    sections = list(SECTIONS) if "all" in selected else [s for s in SECTIONS if s in selected]
    if args.skip_corpus:
        sections = [s for s in sections if s not in ("corpus", "markdown")]

    functions = {"contracts": section_contracts, "carrier": section_carrier, "xid": section_xid,
                 "nfc": section_nfc, "corpus": section_corpus, "markdown": section_markdown}
    failed = []
    with tempfile.TemporaryDirectory(prefix="i185-source-conformance-") as name:
        directory = Path(name)
        contract_root = directory / "contracts"
        shutil.copytree(PUBLIC_CONTRACTS, contract_root)
        project = directory / "project"
        project.mkdir()
        shutil.copyfile(FIXTURE / "Main.protos", project / "Main.protos")
        context = {"executable": executable, "directory": directory,
                   "contract_root": contract_root, "project": project}
        for section in sections:
            try:
                detail = functions[section](context)
                print(f"SECTION {section} PASS ({detail})", flush=True)
            except AssertionError as failure:
                failed.append(section)
                print(f"SECTION {section} FAIL {failure}", flush=True)

    skipped = [s for s in SECTIONS if s not in sections]
    if failed:
        print(f"I185_SOURCE_LEXER_CONFORMANCE=FAIL sections={','.join(failed)}")
        sys.exit(1)
    if skipped:
        print(f"I185_SOURCE_LEXER_CONFORMANCE=PARTIAL ran={','.join(sections)} skipped={','.join(skipped)}")
    else:
        print("I185_SOURCE_LEXER_CONFORMANCE=PASS")


if __name__ == "__main__":
    try:
        main()
    except AssertionError as failure:
        print(f"FAIL {failure}", file=sys.stderr)
        sys.exit(1)
