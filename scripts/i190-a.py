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
      Independently selectable acceptance phases of the production Protos compiler frontend
      (default: all, in this order):
        focused     bounded JVM regression (ProtosCompilerFrontendTest, ProtosPrivateFrontendTest)
        exhaustive  exhaustive JVM maintenance acceptance: whole-inventory self-parse and
                    deterministic regeneration, and the fresh-process CoreRoot/Object matrix
        native      Native acceptance: every case with the implicit Engine, plus the
                    public-prepared case, whose explicit shared Engine witnesses prepared
                    executable reuse of public Standard Library imports
        absence     production artifact absence of the handwritten Java recognizer
      --native-probe reuses an explicitly selected existing Native probe executable instead of
      building it.

Every probe and Maven command has a bounded lifetime; a timed-out command and its process
group are killed and reaped. A missing report, observation or executable, a skipped test,
an empty result, a timeout or a nonzero exit fails its phase. Hard invariants and
compatibility observations are reported separately. All parsing, AST generation and seed policy are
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
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "target" / "i190-a"
LOGS = WORK / "logs"
GENERATOR_ENTRY = "protos/lib/source/internal/GenerateBootstrapSeed.protos"
INVENTORY = "protos/lib/source/internal/bootstrap/sources.txt"
SEED = ROOT / ("src/build/java/com/guillermomolina/protos/execution/host/embedding/generated/"
               "GeneratedFrontendSeed.java")
STAGED_SEED = "target/i190-a/stage/GeneratedFrontendSeed.java"
TRAILER = "// END OF GENERATED FRONTEND SEED"
PROBE = "com.guillermomolina.protos.execution.ProtosI190AFrontendProbe"
TEST_CLASSES = ("ProtosCompilerFrontendTest", "ProtosPrivateFrontendTest")
# Mandatory focused witnesses: every listed case must be present in a fresh report and pass.
FOCUSED_TESTS = {
    "ProtosCompilerFrontendTest": (
        "ordinaryParseAndEvalUseTheContextFrontend", "importedSourcesCompileThroughTheFrontend",
        "repeatedImportsThroughTheParseAdmissionKeepOneModuleInstance",
        "privateCompilerRootsDoNotReachApplicationInstrumentation",
        "syntaxFailuresKeepTheirFamilyAndPosition", "incompleteSourceKeepsTheUnexpectedEndFlag",
        "unsupportedOperatorSpellingIsALexicalFailureAtItsOffset",
        "malformedHostUtf16IsRejectedNotSubstituted",
        "supplementaryCharactersKeepTheirValueAndUtf16Spans",
        "thePackagedInventoryMatchesTheGeneratedEntries", "aStaleOrCorruptInventoryIsRefused",
        "changedMissingAndUnexpectedTrustedSourcesAreRefused",
        "aSymbolicLinkEscapingTheTrustedRootIsRefusedDespiteAValidDigest",
        "aSymbolicLinkInventoryEscapingTheTrustedRootIsRefused",
        "theFrontendInitializesFromThePreparedArtifactWithoutSeedFactories",
        "independentContextsOwnIndependentFrontendsAndNoProcess",
        "ordinarySourceFailuresDoNotInvalidateAReadyOwner", "aCompilerContextCannotOwnAnotherFrontend",
        "closingAnIdleParentClosesItsCompilerAndReleasesCustody",
        "cancellingTheParentDuringAnActiveRecognitionReleasesCustody",
        "ownersAreIsolatedAndOverlappingUseOfOneOwnerIsExclusive",
        "typedToolingFactsReferToTheProjectedTreeByIdentity",
        "oneAnalysisSessionReusesOneFrontendAcrossOperations"),
    "ProtosPrivateFrontendTest": (
        "semicolonAndLogicalNewlineSeparators", "nestedSequencesReportInnerSeparatorsFirst",
        "newlineFactsFollowAllSemicolonsOfTheFollowingLine", "objectAndMapSequencesNameTheirContexts",
        "consecutiveLogicalNewlinesFormOneInterval", "nonSeparatingNewlinesAreNotFacts",
        "blockCommentNewlinesKeepTheTrailingBodyAttached", "bodyAfterLineCommentIsDetached",
        "contextualTrailingBodiesElseAndUntil", "singleParameterClosureForms",
        "factsDoNotChangeTheWrittenTree", "commentsAndLayoutDoNotDistinguishTrees",
        "structurallyDifferentTreesAreDistinguished", "deepTreesAreComparedWithoutRecursion",
        "lexicalProjectionMatchesTheOracle", "lexicalProjectionKeepsSpellingsDecodedValuesAndNewlineSpans",
        "toolingProjectionMatchesTheOracle", "separatorFactsReferToTheProjectedElements",
        "singleParameterFormsReferToTheProjectedClosures", "attachedClosureFactsReuseTheProjectedClosures",
        "recoveringLexerPartitionsMalformedSourceLosslessly", "malformedProjectionInputIsRejected",
        "factReferencesMustBelongToTheProjectedTree",
        "sourceFailuresYieldNoToolingResultAndKeepTheOwnerUsable",
        "identicalAndRelaidObjectTreesAreCompatible", "changedObjectTreesAreIncompatible",
        "malformedObjectSourceFailsBeforeComparison", "privateSyntaxDiagnosticsNameTheActualToken",
        "publicDiagnosticsKeepTheirExactShape", "generatedManifestDigestMatchesThePackagedInventory",
        "hostUtf16AdmissionDiffersFromTheFormerRecognizerOnlyAsCharacterized"),
}
# Parameterized focused cases: (class, method) -> exact invocation count; their report names are
# every case of the class that is not one of its listed plain tests.
FOCUSED_PARAMETERIZED = {("ProtosPrivateFrontendTest", "privateLexicalDiagnosticsMatchTheOracle"): 60}
# The private frontend battery stays exactly accounted for.
FOCUSED_TOTALS = {"ProtosPrivateFrontendTest": 91}
SUREFIRE_REPORTS = ROOT / "target" / "surefire-reports"
NATIVE_PROBE = WORK / "native" / "protos-i190-a-probe"
MVN = os.environ.get("MVN", "mvn")
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin" / "java") if os.environ.get("JAVA_HOME") else "java"
JVM_FLAGS = ["--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
             "-Dpolyglot.engine.WarnInterpreterOnly=false",
             f"-Dpolyglot.engine.userResourceCache={ROOT / 'target' / 'polyglot-resource-cache'}"]
PHASES = ("focused", "exhaustive", "native", "absence")
ROOT_SCENARIOS = ("packaged", "identical", "comments", "structural", "missing-object",
                  "malformed-object", "changed-other", "invalid-core-root", "frozen-structural",
                  "frozen-comments", "parse-only-invalid", "syntax-first")
# Production recognizer classes that must not exist in the product artifact.
REMOVED_RECOGNIZERS = ("com/guillermomolina/protos/lexer/ProtosLexer",
                       "com/guillermomolina/protos/parser/ProtosParser",
                       "com/guillermomolina/protos/parser/TokenCursor",
                       "com/guillermomolina/protos/lexer/HandwrittenLexerOracle",
                       "com/guillermomolina/protos/parser/HandwrittenParserOracle",
                       "com/guillermomolina/protos/parser/HandwrittenOracleTokenCursor")
# Build-only classes: the generated Surface seed and the prepared bootstrap generator exist only in
# the build and test class paths, never in the product classes or the product JAR.
BUILD_ONLY_CLASSES = ("com/guillermomolina/protos/execution/bootstrap/generated/GeneratedFrontendSeed",
                      "com/guillermomolina/protos/execution/ProtosBootstrapArtifactGenerator")
# The acceptance contract a probe executable must answer to `contract` before acceptance.
PROBE_CONTRACT = ("protos-frontend-acceptance-4 production-route execution-gate-1 std-source-layout-1 "
                  "historical-reference-1 public-prepared-1")

# Mandatory cancellation witnesses of an actual recognition (active parse or initialization).
CANCELLATION = ("the recognition reached the selected execution point",
                "recognizer and canceller finished within the bound", "the canceller did not fail",
                "the active recognition observed the cancellation",
                "the recognition ended by cancellation, not as a source diagnostic",
                "the private compiler Context is closed", "the requesting Context is closed",
                "compiler references are released", "a cancelled owner recognizes nothing more")
# Mandatory PASS details per probe case; each must be present in the probe output.
REQUIRED = {
    "bootstrap": ("the frontend is lazy", "ordinary evaluation compiles through the Protos frontend",
                  "the first compilation made the owner ready"),
    "maintenance": ("every inventory source self-parses to its seed tree",
                    "regeneration reproduces the checked-in seed exactly"),
    "parity": ("rejections keep the owner ready",),
    "embedding": ("Context.parse recognizes through the frontend", "parsing establishes no Process",
                  "the parsed source executes", "a source failure keeps the owner ready"),
    "isolation": ("independent Contexts own independent frontends",
                  "an admitted recognition of the first owner is active",
                  "another owner progresses while the first owner recognizes",
                  "overlapping recognition of the same owner waits for its exclusion",
                  "the overlapping recognition has not run",
                  "both recognitions finished within the bound",
                  "both overlapping recognitions completed",
                  "a source failure poisons no owner", "closing one owner leaves the other usable"),
    "close-idle": ("ready before close", "the parent close completed without failure",
                   "the private compiler Context closed with its parent",
                   "closing the parent releases compiler custody", "a closed owner recognizes nothing more"),
    "cancel-parse": CANCELLATION,
    "cancel-init": CANCELLATION + ("no partially initialized root was published",
                                   "a later ordinary bootstrap publishes the root",
                                   "the shared root is fully frozen after publication"),
    "absence": ("no handwritten recognizer is loadable",
                "Core, application source and module imports compile"),
    "public-prepared": (
        # Actual prepared executable reuse.
        "the first owner imports and runs the public Lexer",
        "the second owner imports and runs the public Lexer",
        "both public Lexer imports have physical prepared groups",
        "both owners of the shared Engine reuse one public prepared RootCallTarget",
        "the private compiler Lexer has its prepared target",
        "the private compiler target is distinct from the public target",
        "the public prepared Source has the physical Lexer URI and is not internal",
        "the private compiler Source remains internal",
        "every prepared root source section retains its admitted Source",
        "an owner of an independent Engine imports and runs the public Lexer",
        "an independent Engine does not reuse the shared Engine's prepared target",
        # Guest module and error-state isolation.
        "repeated imports in one actor retain the existing module instance",
        "a public Lexer mutation in one owner does not reach the other owner",
        "a public Lexer mutation does not reach the private compiler Lexer",
        "public Lexer, Parser and Highlight report the importing Lexer error families",
        "public Parser observes the replaced Lexer operation and its error identity",
        "public Highlight observes the replaced Lexer operation and its error identity",
        "the original public Lexer operation is restored",
        "the restored public Lexer and Parser remain usable",
        "the private compiler Lexer stays unaffected by public mutations",
        # Finite prepared inventory.
        "the public Parser import reuses one shared prepared target",
        "the public Highlight import executes",
        "the non-inventory Highlight module initializer has no prepared group",
        # Selected external CoreRoot.
        "the identical selected external Base64url import executes",
        "the identical selected external Base64url source acquires prepared code",
        "the prepared group's Source identifies the selected external file",
        "no public prepared group identifies the packaged Base64url file",
        "the changed external Base64url import exposes its marker",
        "the changed external Base64url source acquires no prepared group",
        "the owner remains ready after importing the changed external source",
        # Missing and corrupt payloads after successful admission.
        "the admission owner is ready",
        "the valid public Base64url prepared executable is admitted and cached first",
        "the Base64url payload is located by its source identity",
        "a corrupt payload fails with its digest diagnostic after admission",
        "an absent payload fails with its missing-payload diagnostic after admission",
        "the original admission is restored",
        "the intact admission remains usable after restoration",
        "a public Base64url import succeeds after restoration"),
}
ROOT_REQUIRED = {
    "packaged": "packaged Core is accepted",
    "identical": "an identical Object is accepted",
    "comments": "a comments/layout-only Object is accepted",
    "structural": "a structurally different Object is refused",
    "missing-object": "a missing Object.protos is refused",
    "malformed-object": "a malformed Object.protos is refused",
    "changed-other": "a changed non-Object Core source keeps its selected origin",
    "invalid-core-root": "an explicitly invalid CoreRoot is refused without fallback",
    "frozen-structural": "an incompatible Object is refused although the root is frozen",
    "frozen-comments": "a layout-equivalent Object is accepted with a frozen root",
    "parse-only-invalid": "parse-only succeeds without bootstrap or Process",
    "syntax-first": "a syntax failure precedes application bootstrap",
}
NATIVE_CASES = (["bootstrap"], ["maintenance", str(ROOT)], ["parity"], ["embedding"],
                ["isolation"], ["close-idle"], ["cancel-parse"], ["absence"], ["public-prepared"])
# Cases that need an unpublished process-wide root: each runs first in its own fresh process.
FRESH_CASES = (["cancel-init"],)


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
        with open(log, "rb") as reader:
            deadline = time.monotonic() + timeout_minutes * 60

            def display_output():
                sys.stdout.buffer.write(reader.read())
                sys.stdout.buffer.flush()

            try:
                while True:
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        raise subprocess.TimeoutExpired(
                            command, timeout_minutes * 60
                        )
                    try:
                        code = process.wait(timeout=min(0.2, remaining))
                    except subprocess.TimeoutExpired:
                        display_output()
                        continue
                    break
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(process.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                process.wait()
                code = None
            finally:
                display_output()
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

def probe_outcome(case, code, output, required):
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
    for detail in required:
        if not any(line.startswith(f"PASS {case} {detail}") for line in passes):
            reasons.append(f"missing witness '{detail}'")
    return not reasons, reasons, lines


def report(label, passed, reasons):
    print(f"{'PASS' if passed else 'FAIL'} {label}" + ("" if passed else f" ({'; '.join(reasons[:5])})"),
          flush=True)


def root_matrix(launch, label, timeout_minutes):
    """Runs every CoreRoot/Object scenario in its own fresh process; answers the hard result."""
    hard = True
    for scenario in ROOT_SCENARIOS:
        code, output = run(launch(["root", scenario]), f"{label}-root-{scenario}.log", timeout_minutes)
        passed, reasons, _ = probe_outcome("root", code, output, (ROOT_REQUIRED[scenario],))
        hard &= passed
        report(f"{label} root {scenario}", passed, reasons)
    return hard


# phases --------------------------------------------------------------------------------------

class Acceptance:
    def __init__(self, options):
        self.options = options
        self.phases = {}
        self.jvm_classpath = None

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

    def jvm_launch(self):
        path = os.pathsep.join([str(ROOT / "target" / "test-classes"),
                                str(ROOT / "target" / "classes"), self.classpath()])
        return lambda arguments: [JAVA, *JVM_FLAGS, "-cp", path, PROBE, *arguments]

    def focused(self):
        reports = {name: SUREFIRE_REPORTS / f"TEST-com.guillermomolina.protos.execution.{name}.xml"
                   for name in TEST_CLASSES}
        for path in reports.values():
            path.unlink(missing_ok=True)
        maven_ok, _ = self.maven([f"-Dtest={','.join(TEST_CLASSES)}",
                                  "-Dsurefire.failIfNoSpecifiedTests=false", "test"], "focused.log")
        reasons = [] if maven_ok else ["Maven exited nonzero or timed out"]
        for test_class, path in reports.items():
            if not path.is_file():
                reasons.append(f"no fresh Surefire report {path.name}")
                continue
            outcomes = []
            for case in ElementTree.parse(path).getroot().iter("testcase"):
                name = case.get("name", "").split("(")[0]
                state = "PASSED"
                for tag, label in (("error", "ERRORED"), ("failure", "FAILED"), ("skipped", "SKIPPED")):
                    if case.find(tag) is not None:
                        state = label
                        break
                outcomes.append((name, state))
            plain = FOCUSED_TESTS.get(test_class, ())
            for required in plain:
                found = [state for name, state in outcomes if name == required]
                state = ("MISSING" if not found else f"DUPLICATE {len(found)}" if len(found) > 1
                         else found[0])
                print(f"{'PASS' if state == 'PASSED' else 'FAIL'} JVM {test_class}.{required} {state}",
                      flush=True)
                if state != "PASSED":
                    reasons.append(f"{test_class}.{required} {state}")
            parameterized = [(name, state) for name, state in outcomes if name not in plain]
            for (owner, method), count in FOCUSED_PARAMETERIZED.items():
                if owner != test_class:
                    continue
                failed = [name for name, state in parameterized if state != "PASSED"]
                ok = len(parameterized) == count and not failed
                print(f"{'PASS' if ok else 'FAIL'} JVM {test_class}.{method} "
                      f"{len(parameterized)}/{count} invocations", flush=True)
                if not ok:
                    reasons.append(f"{test_class}.{method}: {len(parameterized)}/{count} invocations, "
                                   f"{len(failed)} not passed")
            if not any(owner == test_class for owner, _ in FOCUSED_PARAMETERIZED) and parameterized:
                reasons.append(f"{test_class}: unaccounted cases {[name for name, _ in parameterized][:5]}")
            expected = FOCUSED_TOTALS.get(test_class)
            if expected is not None and len(outcomes) != expected:
                reasons.append(f"{test_class}: {len(outcomes)} cases, expected {expected}")
        return not reasons, reasons

    def exhaustive(self):
        launch = self.jvm_launch()
        code, output = run(launch(["maintenance", str(ROOT)]), "jvm-maintenance.log",
                           self.options.maintenance_timeout)
        passed, reasons, _ = probe_outcome("maintenance", code, output, REQUIRED["maintenance"])
        report("JVM maintenance (self-parse + regeneration)", passed, reasons)
        hard = root_matrix(launch, "jvm", self.options.probe_timeout)
        for arguments in FRESH_CASES:
            code, output = run(launch(arguments), f"jvm-{arguments[0]}.log", self.options.probe_timeout)
            fresh, fresh_reasons, _ = probe_outcome(arguments[0], code, output, REQUIRED[arguments[0]])
            report(f"JVM {arguments[0]} (fresh process)", fresh, fresh_reasons)
            hard &= fresh
        failures = ([] if passed else ["maintenance"]) + ([] if hard else ["root matrix or fresh cases"])
        return not failures, failures

    @staticmethod
    def product_jar():
        """The current product JAR from the project coordinates (never a stage-zero JAR)."""
        namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
        project = ElementTree.parse(ROOT / "pom.xml").getroot()
        artifact = project.findtext("m:artifactId", namespaces=namespace)
        version = project.findtext("m:version", namespaces=namespace)
        require(artifact and version, "cannot read the project coordinates from pom.xml")
        return ROOT / "target" / f"{artifact}-{version}.jar"

    def absence(self):
        ok, _ = self.maven(
            ["-DskipTests", "package"],
            "absence-package.log"
        )
        require(ok, "cannot package the current product JAR")

        classes = ROOT / "target" / "classes"
        require(classes.is_dir(), "target/classes is missing: build the product first")
        reasons = []
        for removed in REMOVED_RECOGNIZERS:
            present = []
            exact = classes / (removed + ".class")
            if exact.is_file():
                present.append(exact)
            present.extend(sorted(classes.glob(removed + "$*.class")))
            if present:
                reasons.append(f"recognizer class present in product classes: {present[0]}")
        print(f"{'FAIL' if reasons else 'PASS'} product classes contain no handwritten recognizer", flush=True)
        for build_only in BUILD_ONLY_CLASSES:
            if (classes / (build_only + ".class")).is_file() or any(classes.glob(build_only + "$*.class")):
                reasons.append(f"build-only class present in product classes: {build_only}")
        if not (classes / "META-INF" / "protos" / "bootstrap" / "index").is_file():
            reasons.append("product classes contain no prepared bootstrap index")
        print(f"{'FAIL' if reasons else 'PASS'} product classes contain no generated seed", flush=True)
        jar = self.product_jar()
        newest_class = max((path.stat().st_mtime for path in classes.rglob("*.class")), default=0)
        if not jar.is_file():
            reasons.append(f"no current product JAR {jar.name}: run `mvn -DskipTests package` first")
        elif jar.stat().st_mtime < newest_class:
            reasons.append(f"stale product JAR {jar.name}: older than target/classes")
        else:
            code, output = run(["jar", "tf", jar], f"absence-{jar.name}.log", self.options.probe_timeout)
            entries = output.splitlines()
            if code != 0 or not entries:
                reasons.append(f"cannot list {jar.name}")
            for removed in REMOVED_RECOGNIZERS + BUILD_ONLY_CLASSES:
                if any(entry == removed + ".class" or entry.startswith(removed + "$") for entry in entries):
                    reasons.append(f"{jar.name} contains {removed}")
            if "META-INF/protos/bootstrap/index" not in entries:
                reasons.append(f"{jar.name} contains no prepared bootstrap index")
            print(f"{'FAIL' if reasons else 'PASS'} product JAR {jar.name} contains no handwritten recognizer",
                  flush=True)
        code, output = run(self.jvm_launch()(["absence"]), "jvm-absence.log", self.options.probe_timeout)
        passed, probe_reasons, _ = probe_outcome("absence", code, output, REQUIRED["absence"])
        report("JVM ordinary frontend execution", passed, probe_reasons)
        reasons += [] if passed else probe_reasons
        return not reasons, reasons

    def native_cases(self, executable):
        launch = lambda arguments: [executable, *arguments]
        hard = True
        for arguments in NATIVE_CASES:
            timeout = (self.options.maintenance_timeout if arguments[0] == "maintenance"
                       else self.options.probe_timeout)
            code, output = run(launch(arguments), f"native-{arguments[0]}.log", timeout)
            passed, reasons, _ = probe_outcome(arguments[0], code, output, REQUIRED[arguments[0]])
            report(f"native {arguments[0]}", passed, reasons)
            hard &= passed
        for arguments in FRESH_CASES:
            code, output = run(launch(arguments), f"native-{arguments[0]}.log", self.options.probe_timeout)
            passed, reasons, _ = probe_outcome(arguments[0], code, output, REQUIRED[arguments[0]])
            report(f"native {arguments[0]} (fresh process)", passed, reasons)
            hard &= passed
        roots_passed = root_matrix(launch, "native", self.options.probe_timeout)
        return hard and roots_passed

    def check_contract(self, executable):
        """Rejects an executable that does not implement the current acceptance contract."""
        if not (executable.is_file() and os.access(executable, os.X_OK)):
            return f"missing native executable {executable}"
        code, output = run([executable, "contract"], "native-contract.log", 1)
        answered = next((line[len("PROBE_CONTRACT="):] for line in output.splitlines()
                         if line.startswith("PROBE_CONTRACT=")), None)
        if code != 0 or answered != PROBE_CONTRACT:
            return (f"incompatible native executable {executable}: contract "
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
                return False, ["Native build failed or timed out"]
            executable = NATIVE_PROBE
        incompatible = self.check_contract(executable)
        if incompatible:
            return False, [incompatible]
        passed = self.native_cases(executable)
        return passed, [] if passed else ["Native frontend acceptance witnesses failed"]

    def execute(self, selected):
        count = inventory_count()
        require(SEED.is_file(), "the generated seed is missing: run `generate --stage0 <exe>` first")
        require(complete_seed(SEED.read_text(encoding="utf-8"), count), "the generated seed is incomplete")
        if "exhaustive" in selected and "focused" not in selected:
            ok, _ = self.maven(["-DskipTests", "test-compile"], "build-gate.log")
            require(ok, f"build gate failed; see {LOGS / 'build-gate.log'}")
        for phase in PHASES:
            if phase not in selected:
                continue
            print(f"== phase {phase}", flush=True)
            try:
                passed, reasons = getattr(self, phase)()
            except Failure as failure:
                passed, reasons = False, [str(failure)]
            self.phases[phase] = passed
            report(f"phase {phase}", passed, reasons)

    def summary(self, selected):
        print()
        for phase in PHASES:
            state = ("NOT_SELECTED" if phase not in selected
                     else "PASS" if self.phases.get(phase) else "FAIL")
            print(f"FRONTEND_PHASE_{phase.upper()}={state}")
        hard = all(self.phases.get(phase) for phase in selected)
        verdict = "FAIL" if not hard else "PARTIAL" if set(selected) != set(PHASES) else "PASS"
        print(f"FRONTEND_ACCEPTANCE={verdict}")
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
