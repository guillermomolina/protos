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

from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
import hashlib
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

fixture = Path(__file__).resolve().parent
repo = fixture.parents[3]

manifest = json.loads(
    (fixture / "checkpoint.json").read_text()
)

selection = set(sys.argv[1:])

available = {
    case["batch"] for case in manifest["cases"]
}

assert selection, "Specify one or more batch names, or all"
assert selection <= available | {"all"}, selection

cases = [
    case for case in manifest["cases"]
    if "all" in selection or case["batch"] in selection
]

assert cases

pom = ET.parse(repo / "pom.xml")
namespace = {"m": "http://maven.apache.org/POM/4.0.0"}

version = pom.find(
    "m:properties/m:graalvm.version", namespace
).text

assert version == manifest["graalvm_version"]

out = (
    repo / "target/plat084-phase1-replay"
    / datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
)

sys.dont_write_bytecode = True
from materialize import materialize_sources

materializer_path = fixture / "materialize.py"
assert hashlib.sha256(
    materializer_path.read_bytes()
).hexdigest() == manifest["source_consolidation"]["materializer_sha256"]

source_directory = materialize_sources(
    fixture,
    out / "sources" / "frameprobe",
    manifest
)

for entry in manifest["sources"]:

    path = source_directory / entry["name"]

    current = hashlib.sha256(path.read_bytes()).hexdigest()

    assert current == entry["versioned_sha256"], (
        "Source differs from recorded checkpoint", path
    )

for name in (
    "classes/base",
    "classes/scoped",
    "classes/serializable",
    "classes/drivers",
    "generated/base",
    "generated/scoped",
    "generated/serializable",
    "logs",
    "serialized",
):
    (out / name).mkdir(parents=True, exist_ok=True)

def run(name, args):

    print(f"\n========== {name} ==========", flush=True)

    log = out / "logs" / f"{name}.log"

    with log.open("w", encoding="utf-8") as file:

        process = subprocess.Popen(
            list(map(str, args)),
            cwd=repo,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1
        )

        for line in process.stdout:
            print(line, end="", flush=True)
            file.write(line)

        result = process.wait()

    print(f"{name}_EXIT={result}", flush=True)

    return result, log.read_text()

def require_success(name, args):

    result, output = run(name, args)

    assert result == 0, (name, result)

    return output

require_success("java-version", ["java", "-version"])

require_success("resolve-classpath", [
    "mvn", "-o", "-B",
    "org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath",
    "-DincludeScope=test",
    "-Dmdep.outputFile=" + str(out / "classpath.txt"),
])

dependencies = [
    Path(value)
    for value in (out / "classpath.txt")
        .read_text().strip().split(os.pathsep)
    if not value.endswith(".pom")
]

assert all(path.is_file() for path in dependencies)

classpath = os.pathsep.join(map(str, dependencies))

api = [
    path for path in dependencies
    if path.name == f"truffle-api-{version}.jar"
]

assert len(api) == 1

processor = (
    api[0].parents[2] / "truffle-dsl-processor"
    / version / f"truffle-dsl-processor-{version}.jar"
)

assert processor.is_file()

known = {
    frozenset(values)
    for values in manifest["known_annotation_warning_sets"]
}

def check_generated_warnings(output):

    for line in output.splitlines():

        if "warning:" not in line:
            continue

        if (
            "warning: [processing]" in line
            and "annotations: " in line
        ):

            values = frozenset(
                value.strip().lstrip("/")
                for value in line.split(
                    "annotations: ", 1
                )[1].split(",")
            )

            assert values in known, line
            continue

        match = re.fullmatch(
            r"(.+):(\d+): warning: \[removal\] "
            r"ThreadDeath in java.lang has been deprecated "
            r"and marked for removal",
            line
        )

        assert match, line

        path = Path(match.group(1)).resolve()
        number = int(match.group(2))

        assert path.is_relative_to(out / "generated")

        assert "ThreadDeath" in (
            path.read_text().splitlines()[number - 1]
        )

root_groups = {
    "base": [
        "ProbeLanguage.java",
        "NumericFrameRoot.java",
        "PrimitiveFrameRoot.java",
    ],
    "scoped": [
        "NumericScopedFrameRoot.java",
        "PrimitiveScopedFrameRoot.java",
    ],
    "serializable": [
        "NumericSerializableFrameRoot.java",
        "PrimitiveSerializableFrameRoot.java",
    ],
}

class_directories = []

for group, names in root_groups.items():

    classes = out / "classes" / group

    cp = os.pathsep.join(
        list(map(str, class_directories)) + [classpath]
    )

    output = require_success("compile-" + group, [
        "javac", "--release", "25", "-Xlint:all",
        "-classpath", cp,
        "-processorpath", str(processor) + os.pathsep + classpath,
        "-s", out / "generated" / group,
        "-d", classes,
        *[source_directory / name for name in names],
    ])

    check_generated_warnings(output)

    class_directories.append(classes)

root_files = {
    name
    for names in root_groups.values()
    for name in names
}

driver_files = [
    path for path in sorted(source_directory.glob("*.java"))
    if path.name not in root_files
]

cp = os.pathsep.join(
    list(map(str, class_directories)) + [classpath]
)

driver_output = require_success("compile-drivers", [
    "javac", "--release", "25",
    "-proc:none", "-Xlint:all",
    "-classpath", cp,
    "-d", out / "classes/drivers",
    *driver_files,
])

assert "warning:" not in driver_output

runtime_classpath = os.pathsep.join([
    str(out / "classes/drivers"),
    cp,
])

results = []

for case in cases:

    args = [
        value.replace("$OUTPUT", str(out / "serialized"))
        for value in case["arguments"]
    ]

    result, output = run(
        case["batch"] + "-" + case["name"],
        [
            "java",
            "-" + case["assertions"],
            "--enable-native-access=ALL-UNNAMED",
            "--sun-misc-unsafe-memory-access=allow",
            "-Dpolyglot.engine.userResourceCache="
            + str(out / "resource-cache"),
            "-classpath", runtime_classpath,
            "frameprobe." + case["driver"],
            *args,
        ]
    )

    lines = output.splitlines()
    observed = Counter(lines)

    missing = [
        marker for marker in case["required_markers"]
        if marker not in lines
    ]

    differences = [
        {
            "observation": line,
            "expected": expected,
            "observed": observed[line],
        }
        for line, expected
        in case["expected_observations"].items()
        if observed[line] != expected
    ]

    results.append({
        "case": case["name"],
        "batch": case["batch"],
        "return_code": result,
        "missing_markers": missing,
        "observation_differences": differences,
        "passed": result == 0 and not missing and not differences,
    })

(out / "results.json").write_text(
    json.dumps(results, indent=2) + "\n"
)

passed = sum(result["passed"] for result in results)

print(f"REPLAY_PROCESSES={passed}/{len(results)}")
print("EVIDENCE_DIRECTORY=" + str(out))

for result in results:
    if not result["passed"]:
        print("FAILED_CASE=" + json.dumps(result))

assert passed == len(results)
