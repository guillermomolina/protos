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

"""I190-A maintenance launcher (human-executed).

  generate --stage0 <trusted-protos-executable>
      Runs the Protos generator (the maintainer-only direct file
      protos/lib/source/internal/GenerateBootstrapSeed.protos) from the repository root with
      an explicitly supplied stage-zero executable whose own Standard Library provides
      std:source/parser (I191 layout), stages its output, checks
      completeness and only then replaces the checked-in generated seed. The actual
      stage-zero artifact identity (the selected JAR and runtime plane or the Native
      executable behind a checkout or distribution launcher, with their SHA-256) is written
      to target/i190-a/stage0-provenance.txt.

  accept [--phase PHASE ...]
      Independently selectable acceptance phases (default: all, in this order):
        focused        bounded JVM regression (ProtosI190AFrontendTest)
        exhaustive     exhaustive JVM maintenance acceptance: self-parse + regeneration over
                       one owner (A02, A03) and the fresh-process CoreRoot matrix (A07)
        native         Native candidate acceptance (A09) with the implicit Engine
        jvm-poison     JVM poison acceptance (A10, legacy Java recognition disabled)
        native-poison  Native poison acceptance (A10 on an isolated poisoned executable)
      --native-probe / --native-poison-probe reuse explicitly selected existing executables
      instead of building them. --explicit-engine-diagnostic additionally runs the Native
      cases with one explicit Engine; that result is reported separately and never replaces
      implicit-Engine acceptance.

Every probe and Maven command has a bounded lifetime; a timed-out command and its process
group are killed and reaped. A missing report, observation or executable, a skipped test,
an empty result, a timeout or a nonzero exit fails its phase. Hard invariants and
compatibility observations are reported separately: compatibility differences are
feasibility evidence, never approval. All parsing, AST generation and seed policy are
Protos code; this script only selects commands, stages artifacts and collects outcomes. It
never downloads or installs anything, never retries, and never changes the version,
changelog, Git or issue state. Complete logs are written to target/i190-a/logs.
"""

import argparse
import hashlib
import os
import re
import shutil
import signal
import subprocess
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "target" / "i190-a"
LOGS = WORK / "logs"
GENERATOR_ENTRY = "protos/lib/source/internal/GenerateBootstrapSeed.protos"
INVENTORY = "protos/lib/source/internal/bootstrap/sources.txt"
SEED = ROOT / ("src/main/java/com/guillermomolina/protos/execution/host/embedding/generated/"
               "GeneratedFrontendSeed.java")
STAGED_SEED = "target/i190-a/stage/GeneratedFrontendSeed.java"
TRAILER = "// END OF GENERATED FRONTEND SEED"
PROBE = "com.guillermomolina.protos.execution.ProtosI190AFrontendProbe"
TEST_CLASS = "ProtosI190AFrontendTest"
SUREFIRE_REPORT = ROOT / "target" / "surefire-reports" / (
    f"TEST-com.guillermomolina.protos.execution.{TEST_CLASS}.xml")
NATIVE_CLASSES = WORK / "native-classes"
NATIVE_INIT_ARGS = WORK / "native-image-init.args"
NATIVE_PROBE = WORK / "native" / "protos-i190-a-probe"
POISON = WORK / "poison"
POISON_NATIVE = WORK / "poison-native"
POISON_NATIVE_PROBE = POISON_NATIVE / "native" / "protos-i190-a-poison-probe"
MVN = os.environ.get("MVN", "mvn")
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin" / "java") if os.environ.get("JAVA_HOME") else "java"
JAVAC = str(Path(os.environ["JAVA_HOME"]) / "bin" / "javac") if os.environ.get("JAVA_HOME") else "javac"
JVM_FLAGS = ["--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
             "-Dpolyglot.engine.WarnInterpreterOnly=false",
             f"-Dpolyglot.engine.userResourceCache={ROOT / 'target' / 'polyglot-resource-cache'}"]
EXPLICIT_ENGINE = "-Dprotos.i190a.explicitEngine=true"
PHASES = ("focused", "exhaustive", "native", "jvm-poison", "native-poison")
ROOT_SCENARIOS = ("compiler-first", "application-first", "identical", "comments", "structural",
                  "missing", "malformed", "independent", "close-first-owner")

# Mandatory bounded JVM regression witnesses (test method -> witness).
FOCUSED_TESTS = {
    "a01SeedOnlyBootstrapInAFreshProcess": "A01",
    "a01SeedAdmissionFailsClosed": "A01",
    "a02TheInitializedParserParsesASampleOfItsOwnSeedSources": "A02",
    "a04SurfaceAndCanonicalParityWithTheIndependentBaseline": "A04",
    "a05LazyStandardEmbedding": "A05",
    "a06OwnershipAndIsolation": "A06",
    "a08CancellationDuringParsing": "A08",
    "a08CancellationBeforeAndAfterSeedModulesInitialize": "A08",
    "a08CancellationDuringRootPublicationInAFreshProcess": "A08",
    "a08PostReadinessFailureEvictsTheModuleAndKeepsTheOwner": "A08",
    "a10SelectedRoutesAreExplicit": "A10",
}

# Mandatory seed-cancellation and cleanup witnesses (cancel-init, cancel-root).
CANCELLATION = ("cancellation callback reached at", "cancellation issued and observed",
                "canceller finished without failure", "initialization cancelled at",
                "cancellation classified", "closure confirmed", "compiler references released")
# The acceptance contract a probe executable must answer to `contract` before acceptance.
PROBE_CONTRACT = ("i190-a-acceptance-3 maintenance cancellation-witness-3 reference-release-1 "
                  "bounded-isolation std-source-layout-1")

# Mandatory PASS details per probe case; each must be present in the probe output.
REQUIRED = {
    "bootstrap": ("seed closure is exactly the inventory", "seed hashes equal the exact",
                  "currentIfEnteredForRuntime detects", "parsed program executes",
                  "the application source is recognized by the Protos parser"),
    "maintenance": ("every inventory source parsed", "regenerated seed is byte-for-byte identical",
                    "seed metadata keeps inventory order", "the generator is compiled by the candidate",
                    "both witnesses used one initialized frontend"),
    "parity": ("unexpected EOF located", "unexpected token located", "lexical failure located",
               "candidate-compiled program executes after rejections"),
    "embedding": ("parse-only initializes the frontend", "catalog import compiled by the candidate"),
    "isolation": ("distinct compiler Contexts",
                  "first owner reached the selected parse callback",
                  "another owner progresses while one owner is blocked",
                  "overlapping recognition reached the owner-local lock",
                  "isolation workers finished within the bound",
                  "overlapping use of one owner is serialized",
                  "application Task activation and execution paths are preserved"),
    "cancel-parse": ("cancellation callback reached during guest parse",
                     "cancellation issued without canceller failure", "parse cancelled",
                     "parser and canceller finished within the bound",
                     "parse cancellation classified",
                     "closure confirmed", "terminal owner retains only inert diagnostics",
                     "no fallback and no use after close"),
    "cancel-init": CANCELLATION + ("a failed owner never falls back",),
    "cancel-root": CANCELLATION + ("root unfrozen after the witnessed cancellation",
                                   "a later ordinary bootstrap publishes",
                                   "the shared root is fully frozen after publication"),
    "root": ("single delegation root",),
    "poison": ("legacy Java parser and lexer entries fail immediately",
               "seed bootstrap, application Core, ordinary source and module imports avoid",
               "self-parse avoids the legacy frontend"),
}
NATIVE_CASES = (
    ("A01", ["bootstrap"]),
    ("A02", ["maintenance", str(ROOT)]),
    ("A04", ["parity"]),
    ("A05", ["embedding"]),
    ("A06", ["isolation"]),
    ("A08", ["cancel-parse"]),
    ("A08", ["cancel-init", "protos/lib/core/Context.protos", "no-retry"]),
    ("A08", ["cancel-init", "protos/lib/source/internal/Unicode.protos"]),
    ("A08", ["cancel-root"]),
)


class Failure(Exception):
    pass


def require(condition, message):
    if not condition:
        raise Failure(message)


def run(command, log_name, timeout_minutes, cwd=ROOT, env=None):
    """Runs one command once with a bounded lifetime, logging its complete output.

    Answers (exit code or None on timeout, output text). The command runs in its own process
    group, so a timeout kills and reaps every descendant (Maven forks, probe children)."""
    LOGS.mkdir(parents=True, exist_ok=True)
    log = LOGS / log_name
    print(f"RUN {' '.join(str(part) for part in command)}  (log: {log})", flush=True)
    with open(log, "wb") as sink:
        process = subprocess.Popen([str(part) for part in command], cwd=cwd, env=env,
                                   stdin=subprocess.DEVNULL, stdout=sink,
                                   stderr=subprocess.STDOUT, start_new_session=True)
        try:
            code = process.wait(timeout=timeout_minutes * 60)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()
            code = None
    output = log.read_text(encoding="utf-8", errors="replace")
    if code is None:
        with open(log, "a", encoding="utf-8") as sink:
            sink.write(f"\nI190-A TIMEOUT after {timeout_minutes} minutes: process group killed\n")
        print(f"TIMEOUT {log_name} after {timeout_minutes} minutes", flush=True)
    return code, output


def inventory_count():
    lines = (ROOT / INVENTORY).read_text(encoding="utf-8").splitlines()
    require(lines and all(lines), "inventory is empty or has empty lines")
    return len(lines)


def complete_seed(text, count):
    return text.endswith(f"}}\n{TRAILER} {count}\n") and text.isascii()


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


# generate ------------------------------------------------------------------------------------

def stage0_identity(executable):
    """The actual stage-zero artifact behind {executable}, as provenance lines.

    A native executable is identified directly. A shell launcher (checkout or distribution
    bin/protos) is resolved the way it selects its payload: libexec/protos-native, else
    lib/protos.jar with lib/runtime, else the checkout JAR named by
    target/maven-archiver/pom.properties with target/runtime; the selected Java runtime is
    identified too. Unrecognized launchers fail instead of recording only the script."""
    lines = [f"stage0.launcher={executable}", f"stage0.launcher.sha256={sha256_file(executable)}"]
    with open(executable, "rb") as source:
        script = source.read(2) == b"#!"
    if not script:
        lines.append("stage0.kind=native-executable")
        return lines
    home = executable.parent.parent
    native = home / "libexec" / "protos-native"
    if native.is_file() and os.access(native, os.X_OK):
        return lines + ["stage0.kind=native-distribution", f"stage0.artifact={native}",
                        f"stage0.artifact.sha256={sha256_file(native)}"]
    if (home / "lib" / "protos.jar").is_file():
        jar, runtime, kind = home / "lib" / "protos.jar", home / "lib" / "runtime", "jvm-distribution"
    else:
        properties = home / "target" / "maven-archiver" / "pom.properties"
        require(properties.is_file(), f"unrecognized stage-zero launcher {executable}")
        values = dict(line.split("=", 1) for line in properties.read_text(encoding="utf-8").splitlines()
                      if "=" in line and not line.startswith("#"))
        jar = home / "target" / f"{values.get('artifactId')}-{values.get('version')}.jar"
        runtime, kind = home / "target" / "runtime", "jvm-checkout"
    require(jar.is_file(), f"stage-zero JAR not found: {jar}")
    lines += [f"stage0.kind={kind}", f"stage0.artifact={jar}", f"stage0.artifact.sha256={sha256_file(jar)}"]
    if runtime.is_dir():
        for path in sorted(runtime.glob("*.jar")):
            lines.append(f"stage0.runtime.{path.name}.sha256={sha256_file(path)}")
    java = os.environ.get("PROTOS_JAVA") or JAVA
    code, settings = run([java, "-XshowSettings:properties", "-version"], "stage0-java.log", 5)
    require(code == 0, "cannot identify the stage-zero Java runtime")
    for key in ("java.home", "java.version", "java.vendor", "java.vendor.version", "java.vm.version"):
        match = re.search(rf"^\s*{re.escape(key)} = (.*)$", settings, re.MULTILINE)
        lines.append(f"stage0.{key}={match.group(1).strip() if match else '<unknown>'}")
    return lines


def generate(stage0, timeout_minutes):
    executable = Path(stage0).absolute()
    require(executable.is_file() and os.access(executable, os.X_OK),
            f"supply an existing stage-zero executable: {executable}")
    count = inventory_count()
    WORK.mkdir(parents=True, exist_ok=True)
    staged = ROOT / STAGED_SEED
    staged.parent.mkdir(parents=True, exist_ok=True)
    staged.unlink(missing_ok=True)

    code, version = run([executable, "--version"], "stage0-version.log", 5)
    require(code == 0, "the stage-zero executable cannot report its version")
    head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, check=False).stdout.decode().strip()
    provenance = "\n".join(stage0_identity(executable)
                           + [f"stage0.version={version.strip()}", f"checkout={head}"]) + "\n"
    (WORK / "stage0-provenance.txt").write_text(provenance, encoding="utf-8")
    print(provenance, end="")

    environment = os.environ.copy()
    environment.pop("PROTOS_HOME", None)
    code, output = run([executable, f"--allow-filesystem={ROOT}", GENERATOR_ENTRY,
                        INVENTORY, STAGED_SEED], "generate.log", timeout_minutes,
                       cwd=ROOT, env=environment)
    require(code == 0 and "GENERATE PASS" in output.splitlines(),
            f"generation failed (exit {code}); see {LOGS / 'generate.log'}")
    require(staged.is_file(), "generator wrote no staged seed")
    text = staged.read_text(encoding="utf-8")
    require(complete_seed(text, count), "staged seed is incomplete")
    SEED.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(staged, SEED)
    print(f"I190_A_SEED_GENERATED={SEED.relative_to(ROOT)} bytes={len(text)} sources={count}")


# probe outcomes ------------------------------------------------------------------------------

def probe_outcome(case, code, output, engine, arguments=()):
    """Hard result of one probe run: (passed, reasons, lines)."""
    lines = output.splitlines()
    reasons = []
    if code is None:
        reasons.append("timeout")
    elif code != 0:
        reasons.append(f"exit {code}")
    reasons += [line for line in lines if line.startswith("FAIL ")]
    # Only PASS lines of the requested case count as its witnesses.
    passes = [line for line in lines if line.startswith(f"PASS {case} ")]
    if not passes:
        reasons.append("empty result")
    required = list(REQUIRED[case])
    if case == "cancel-init" and arguments:
        identity = arguments[0]
        required.extend((
            f"cancellation callback reached at {identity}",
            f"initialization cancelled at {identity}",
        ))
        if "no-retry" not in arguments[1:]:
            required.append("a new owner initializes after a cancelled one")
    for detail in required:
        if not any(line.startswith(f"PASS {case} {detail}") for line in passes):
            reasons.append(f"missing witness '{detail}'")
    if engine is not None and f"OBSERVED engine mode={engine}" not in lines:
        reasons.append(f"engine mode {engine} not confirmed")
    return not reasons, reasons, lines


def report(label, passed, reasons):
    print(f"{'PASS' if passed else 'FAIL'} {label}" + ("" if passed else f" ({'; '.join(reasons[:5])})"),
          flush=True)


def root_matrix(launch, label, timeout_minutes, engine):
    """Runs the 9x2 fresh-process root matrix; answers (hard pass, compatibility differences)."""
    hard = True
    differences = []
    for scenario in ROOT_SCENARIOS:
        seen = {}
        for mode in ("baseline", "candidate"):
            code, output = run(launch(["root", scenario, mode]),
                               f"{label}-root-{scenario}-{mode}.log", timeout_minutes)
            passed, reasons, lines = probe_outcome("root", code, output, engine)
            prefix = f"OBSERVED root outcome.{scenario}.{mode}="
            observed = next((line[len(prefix):] for line in lines if line.startswith(prefix)), None)
            if observed is None:
                passed = False
                reasons.append("missing outcome observation")
            seen[mode] = observed
            hard &= passed
            report(f"{label} A07 root {scenario} {mode}", passed, reasons)
        if None not in seen.values() and seen["baseline"] != seen["candidate"]:
            differences.append(f"{label} {scenario}: baseline={seen['baseline']} "
                               f"candidate={seen['candidate']}")
    return hard, differences


# phases --------------------------------------------------------------------------------------

class Acceptance:
    def __init__(self, options):
        self.options = options
        self.phases = {}
        self.witnesses = {}
        self.differences = []
        self.diagnostics = {}
        self.jvm_classpath = None

    def witness(self, identifier, passed):
        self.witnesses[identifier] = self.witnesses.get(identifier, True) and passed

    def maven(self, arguments, log_name):
        code, output = run([MVN, *arguments], log_name, self.options.maven_timeout)
        return code == 0, output

    def classpath(self):
        if self.jvm_classpath is None:
            output = WORK / "classpath.txt"
            output.unlink(missing_ok=True)
            ok, _ = self.maven(["dependency:build-classpath", "-Dmdep.includeScope=test",
                                f"-Dmdep.outputFile={output}"], "classpath.log")
            require(ok and output.is_file(), "cannot resolve the test classpath")
            self.jvm_classpath = output.read_text(encoding="utf-8").strip()
        return self.jvm_classpath

    def jvm_launch(self, extra_classes=()):
        path = os.pathsep.join([*map(str, extra_classes), str(ROOT / "target" / "test-classes"),
                                str(ROOT / "target" / "classes"), self.classpath()])
        return lambda arguments: [JAVA, *JVM_FLAGS, "-cp", path, PROBE, *arguments]

    def focused(self):
        SUREFIRE_REPORT.unlink(missing_ok=True)
        maven_ok, _ = self.maven([f"-Dtest={TEST_CLASS}", "-Dprotos.i190a=true",
                                  "-Dsurefire.failIfNoSpecifiedTests=false", "test"], "focused.log")
        reasons = [] if maven_ok else ["Maven exited nonzero or timed out"]
        results = {}
        if SUREFIRE_REPORT.is_file():
            for case in ElementTree.parse(SUREFIRE_REPORT).getroot().iter("testcase"):
                name = case.get("name", "").split("(")[0]
                outcome = ("PASSED", "")
                for tag, label in (("error", "ERRORED"), ("failure", "FAILED"), ("skipped", "SKIPPED")):
                    element = case.find(tag)
                    if element is not None:
                        message = (element.get("message") or "").strip().splitlines()
                        outcome = (label, f"{element.get('type') or tag}: "
                                          f"{message[0][:200] if message else ''}".rstrip(": "))
                        break
                results.setdefault(name, []).append(outcome)
                for line in (case.findtext("system-out") or "").splitlines():
                    if line.startswith("OBSERVED"):
                        print(line)
        else:
            reasons.append("no fresh Surefire report")
        for name, identifier in FOCUSED_TESTS.items():
            outcomes = results.get(name, [])
            if not outcomes:
                state, detail = "MISSING", ""
            elif len(outcomes) > 1:
                state, detail = "DUPLICATE", f"{len(outcomes)} results: {outcomes}"
            else:
                state, detail = outcomes[0]
            passed = state == "PASSED"
            print(f"{'PASS' if passed else 'FAIL'} JVM {identifier} {name} {state}"
                  + (f" ({detail})" if detail else ""), flush=True)
            self.witness(identifier, passed)
            if not passed:
                reasons.append(f"{name} {state}")
        return not reasons, reasons

    def exhaustive(self):
        launch = self.jvm_launch()
        code, output = run(launch(["maintenance", str(ROOT)]), "jvm-maintenance.log",
                           self.options.maintenance_timeout)
        passed, reasons, _ = probe_outcome("maintenance", code, output, "implicit")
        report("JVM A02+A03 maintenance", passed, reasons)
        self.witness("A02", passed)
        self.witness("A03", passed)
        hard, differences = root_matrix(launch, "jvm", self.options.probe_timeout, "implicit")
        self.witness("A07", hard)
        self.differences += differences
        failures = ([] if passed else ["maintenance"]) + ([] if hard else ["root matrix"])
        return not failures, failures

    def poison_classes(self):
        """Compiles the two legacy frontend classes with their entry methods failing at once."""
        sources = POISON / "src"
        classes = POISON / "classes"
        shutil.rmtree(POISON, ignore_errors=True)
        targets = (
            ("com/guillermomolina/protos/parser/ProtosParser.java",
             r"(    public SurfaceSequence parseProgram\(\) \{\n)", "ProtosParser.parseProgram"),
            ("com/guillermomolina/protos/lexer/ProtosLexer.java",
             r"(    private List<TokenOccurrence> tokenizeOccurrences\(\n"
             r"\s+java\.util\.function\.Consumer<LineCommentOccurrence> lineCommentSink,\n"
             r"\s+java\.util\.function\.Consumer<TriviaOccurrence> triviaSink\) \{\n)",
             "ProtosLexer.tokenizeOccurrences"),
        )
        staged = []
        for relative, pattern, label in targets:
            text = (ROOT / "src" / "main" / "java" / relative).read_text(encoding="utf-8")
            poisoned, count = re.subn(
                pattern,
                lambda match: match.group(1) + "        if (true) {\n            throw new AssertionError("
                              f"\"I190-A poison: legacy {label}\");\n        }}\n",
                text)
            require(count == 1, f"cannot locate the exact entry method of {relative}")
            target = sources / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(poisoned, encoding="utf-8")
            staged.append(target)
        classes.mkdir(parents=True, exist_ok=True)
        code, _ = run([JAVAC, "-proc:none", "-d", classes, "-cp",
                       f"{ROOT / 'target' / 'classes'}{os.pathsep}{self.classpath()}", *staged],
                      "poison-compile.log", self.options.probe_timeout)
        require(code == 0, "poison staging failed to compile")
        require(any(classes.rglob("ProtosParser.class")) and any(classes.rglob("ProtosLexer.class")),
                "poison staging produced no classes")
        return classes

    def jvm_poison(self):
        classes = self.poison_classes()
        code, output = run(self.jvm_launch([classes])(["poison"]), "jvm-poison.log",
                           self.options.probe_timeout)
        passed, reasons, _ = probe_outcome("poison", code, output, "implicit")
        report("JVM A10 poison", passed, reasons)
        self.witness("A10", passed)
        return passed, reasons

    def native_cases(self, executable, label, explicit):
        engine = "explicit" if explicit else "implicit"
        prefix = [executable, EXPLICIT_ENGINE] if explicit else [executable]
        launch = lambda arguments: [*prefix, *arguments]
        hard = True
        for identifier, arguments in NATIVE_CASES:
            suffix = f"-{Path(arguments[1]).stem}" if arguments[0] == "cancel-init" else ""
            timeout = (self.options.maintenance_timeout if arguments[0] == "maintenance"
                       else self.options.probe_timeout)
            code, output = run(launch(arguments), f"{label}-{arguments[0]}{suffix}.log", timeout)
            passed, reasons, _ = probe_outcome(
                arguments[0], code, output, engine, arguments[1:])
            report(f"{label} {identifier} {arguments[0]}", passed, reasons)
            hard &= passed
        matrix, differences = root_matrix(launch, label, self.options.probe_timeout, engine)
        return hard and matrix, differences

    def check_contract(self, executable, label):
        """Rejects an executable that does not implement the current acceptance contract."""
        if not (executable.is_file() and os.access(executable, os.X_OK)):
            return f"missing {label} executable {executable}"
        code, output = run([executable, "contract"], f"{label}-contract.log", 1)
        answered = next((line[len("PROBE_CONTRACT="):] for line in output.splitlines()
                         if line.startswith("PROBE_CONTRACT=")), None)
        if code != 0 or answered != PROBE_CONTRACT:
            return (f"incompatible {label} executable {executable}: contract "
                    f"{answered or '<none>'} (exit {code}), expected {PROBE_CONTRACT}; "
                    "rebuild it from the current probe sources")
        return None

    def native(self):
        if self.options.native_probe:
            executable = Path(self.options.native_probe).absolute()
        else:
            NATIVE_PROBE.unlink(missing_ok=True)
            ok, _ = self.maven(["-Pnative-i190-a", "-DskipTests", "package"], "native-build.log")
            if not ok:
                self.witness("A09", False)
                return False, ["Native build failed or timed out"]
            executable = NATIVE_PROBE
        incompatible = self.check_contract(executable, "native")
        if incompatible:
            self.witness("A09", False)
            return False, [incompatible]
        passed, differences = self.native_cases(executable, "native", explicit=False)
        self.witness("A09", passed)
        self.differences += differences
        if self.options.explicit_engine_diagnostic:
            diagnostic, diagnostic_differences = self.native_cases(
                executable, "native-explicit-engine", explicit=True)
            self.diagnostics["NATIVE_EXPLICIT_ENGINE"] = diagnostic
            self.differences += diagnostic_differences
        return passed, [] if passed else ["implicit-Engine Native witnesses failed"]

    def native_poison(self):
        if self.options.native_poison_probe:
            executable = Path(self.options.native_poison_probe).absolute()
        else:
            require(NATIVE_CLASSES.is_dir() and NATIVE_INIT_ARGS.is_file(),
                    "staged Native classes are missing: run the native phase (build) first")
            poisoned = self.poison_classes()
            classes = POISON_NATIVE / "classes"
            shutil.rmtree(POISON_NATIVE, ignore_errors=True)
            shutil.copytree(NATIVE_CLASSES, classes)
            shutil.copyfile(NATIVE_INIT_ARGS, POISON_NATIVE / NATIVE_INIT_ARGS.name)
            for path in poisoned.rglob("*.class"):
                target = classes / path.relative_to(poisoned)
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(path, target)
            # Links the already staged classes only: no Java compilation lifecycle.
            ok, _ = self.maven(["-Pnative-i190-a", f"-Dprotos.i190a.directory={POISON_NATIVE}",
                                f"-Dprotos.i190a.classes={classes}",
                                f"-Dprotos.i190a.nativeOutput={POISON_NATIVE_PROBE.parent}",
                                f"-Dprotos.i190a.imageName={POISON_NATIVE_PROBE.name}",
                                "native:compile-no-fork@build-i190-a-probe"],
                               "native-poison-build.log")
            if not ok:
                self.witness("A10", False)
                return False, ["poisoned Native build failed or timed out"]
            executable = POISON_NATIVE_PROBE
        if NATIVE_PROBE.exists() and executable.resolve() == NATIVE_PROBE.resolve():
            self.witness("A10", False)
            return False, ["the poisoned executable must not be the ordinary experimental probe"]
        incompatible = self.check_contract(executable, "native-poison")
        if incompatible:
            self.witness("A10", False)
            return False, [incompatible]
        code, output = run([executable, "poison"], "native-poison.log", self.options.probe_timeout)
        passed, reasons, _ = probe_outcome("poison", code, output, "implicit")
        report("NATIVE A10 poison", passed, reasons)
        self.witness("A10", passed)
        if self.options.explicit_engine_diagnostic:
            code, output = run([executable, EXPLICIT_ENGINE, "poison"],
                               "native-poison-explicit-engine.log", self.options.probe_timeout)
            diagnostic, diagnostic_reasons, _ = probe_outcome("poison", code, output, "explicit")
            report("NATIVE A10 poison (explicit-Engine diagnostic)", diagnostic, diagnostic_reasons)
            self.diagnostics["NATIVE_POISON_EXPLICIT_ENGINE"] = diagnostic
        return passed, reasons

    def execute(self, selected):
        count = inventory_count()
        require(SEED.is_file(), "the generated seed is missing: run `generate --stage0 <exe>` first")
        require(complete_seed(SEED.read_text(encoding="utf-8"), count), "the generated seed is incomplete")
        if {"exhaustive", "jvm-poison"} & set(selected) and "focused" not in selected:
            ok, _ = self.maven(["-DskipTests", "test-compile"], "build-gate.log")
            require(ok, f"build gate failed; see {LOGS / 'build-gate.log'}")
        for phase in PHASES:
            if phase not in selected:
                continue
            print(f"== phase {phase}", flush=True)
            try:
                passed, reasons = getattr(self, phase.replace("-", "_"))()
            except Failure as failure:
                passed, reasons = False, [str(failure)]
            self.phases[phase] = passed
            report(f"phase {phase}", passed, reasons)

    def summary(self, selected):
        print()
        for difference in self.differences:
            print(f"COMPATIBILITY DIFFERENCE {difference}")
        print()
        for phase in PHASES:
            state = ("NOT_SELECTED" if phase not in selected
                     else "PASS" if self.phases.get(phase) else "FAIL")
            print(f"I190_A_PHASE_{phase.upper().replace('-', '_')}={state}")
        for identifier in sorted(self.witnesses):
            print(f"I190_A_{identifier}={'PASS' if self.witnesses[identifier] else 'FAIL'}")
        for name, passed in self.diagnostics.items():
            print(f"I190_A_DIAGNOSTIC_{name}={'PASS' if passed else 'FAIL'} "
                  "(diagnostic only; not implicit-Engine acceptance)")
        print(f"I190_A_COMPATIBILITY_DIFFERENCES={len(self.differences)}")
        hard = all(self.phases.get(phase) for phase in selected)
        if not hard:
            verdict = "FAIL"
        elif set(selected) != set(PHASES):
            verdict = "PARTIAL"
        elif self.differences:
            verdict = "PASS_WITH_UNRESOLVED_COMPATIBILITY"
        else:
            verdict = "PASS"
        print(f"I190_A_ACCEPTANCE={verdict}")
        print("Compatibility differences are feasibility evidence only; they are not approval.")
        return 0 if hard else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    generate_parser = commands.add_parser("generate")
    generate_parser.add_argument("--stage0", required=True,
                                 help="explicitly identified protos executable providing std:source/parser")
    generate_parser.add_argument("--timeout-minutes", type=int, default=120)
    accept_parser = commands.add_parser("accept")
    accept_parser.add_argument("--phase", action="append", choices=PHASES,
                               help="phase to run (repeatable; default: all)")
    accept_parser.add_argument("--native-probe", help="reuse this existing Native probe executable")
    accept_parser.add_argument("--native-poison-probe",
                               help="reuse this existing poisoned Native probe executable")
    accept_parser.add_argument("--explicit-engine-diagnostic", action="store_true",
                               help="also run Native cases with one explicit Engine (diagnostic only)")
    accept_parser.add_argument("--probe-timeout", type=int, default=10, help="minutes per probe")
    accept_parser.add_argument("--maintenance-timeout", type=int, default=60,
                               help="minutes for the exhaustive maintenance probe")
    accept_parser.add_argument("--maven-timeout", type=int, default=120, help="minutes per Maven command")
    arguments = parser.parse_args()
    if arguments.command == "generate":
        generate(arguments.stage0, arguments.timeout_minutes)
        return 0
    selected = [phase for phase in PHASES if phase in (arguments.phase or PHASES)]
    acceptance = Acceptance(arguments)
    acceptance.execute(selected)
    return acceptance.summary(selected)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Failure as failure:
        print(f"FAIL {failure}", file=sys.stderr)
        sys.exit(1)
