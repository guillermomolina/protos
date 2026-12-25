#!/usr/bin/env python3
# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED AT:
# https://github.com/protoslang/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""PERF088: compare the Java and Protos parsers on the same source files.

Run from the repository root after `make build`:

    python3 tools/diagnostics/perf088_compare.py [--processes N] [--rounds N] [file ...]

Each frontend runs in N fresh JVM processes, alternating between the two. Every
process parses each file `rounds` times. "first" is the first parse of a file in
its process; only the first file listed is parsed by a completely cold parser.
"warm" is the median of the second half of the rounds. Both columns report the
median over the processes, with the minimum and maximum.

Times include lexing and exclude JVM startup and file reading. The Protos parser
is the ordinary Standard Library module, without I190 prepared code; its import
is reported separately. The parsers build different trees: the Protos one
follows the written syntax. Matching scalar and top-level expression counts are
checked, not tree equality.
"""

import argparse
import collections
import os
import pathlib
import re
import statistics
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
FILES = [
    "protos/examples/collections/maps.protos",
    "protos/lib/source/parser/module.protos",
    "protos/lib/source/internal/ParserEngine.protos",
    "protos/lib/ui/terminal/internal/DesktopComposition.protos",
]
LINE = re.compile(
    r"frontend=(\w+) file=(.+) round=(\d+) scalars=(\d+) expressions=(\d+) nanos=(\d+)$"
)
IMPORT = re.compile(r"frontend=protos import nanos=(\d+)$")


def commands(rounds, files):
    # Same Java and jar selection as bin/protos in a checkout.
    home = os.environ.get("JAVA_HOME")
    java = os.environ.get("PROTOS_JAVA") or (
        f"{home}/bin/java" if home and os.access(f"{home}/bin/java", os.X_OK) else "java"
    )
    properties = dict(
        line.split("=", 1)
        for line in (ROOT / "target/maven-archiver/pom.properties").read_text().splitlines()
        if "=" in line
    )
    jar = ROOT / "target" / f"{properties['artifactId']}-{properties['version']}.jar"
    if not jar.is_file():
        sys.exit(f"built jar not found: {jar}; run `make build`")
    return {
        "java": [java, "-cp", str(jar), "tools/diagnostics/Perf088JavaParser.java",
                 str(rounds), *files],
        "protos": ["bin/protos", "--allow-timing", "--allow-filesystem=.",
                   "protos/benchmarks/source/FrontendCompare.protos", str(rounds), *files],
    }


def spread(values):
    return f"{statistics.median(values):9.2f} [{min(values):.2f}..{max(values):.2f}]"


def main():
    parser = argparse.ArgumentParser(description="Compare the Java and Protos parsers.")
    parser.add_argument("--processes", type=int, default=5)
    parser.add_argument("--rounds", type=int, default=20)
    parser.add_argument("files", nargs="*", default=FILES, metavar="file")
    options = parser.parse_args()
    if options.processes < 1 or options.rounds < 2:
        parser.error("--processes must be at least 1 and --rounds at least 2")
    files = list(dict.fromkeys(options.files))

    first = collections.defaultdict(list)
    warm = collections.defaultdict(list)
    shapes = collections.defaultdict(set)
    imports = []
    run = commands(options.rounds, files)
    for process in range(options.processes):
        # Alternate which frontend goes first so drift does not favour one.
        for frontend in ("java", "protos") if process % 2 == 0 else ("protos", "java"):
            print(f"--- process {process + 1}/{options.processes} {frontend}", flush=True)
            times = collections.defaultdict(list)
            with subprocess.Popen(
                run[frontend], cwd=ROOT, stdout=subprocess.PIPE, text=True
            ) as child:
                for line in child.stdout:
                    print(line, end="", flush=True)
                    if match := LINE.match(line):
                        _, file, _, scalars, expressions, nanos = match.groups()
                        times[file].append(int(nanos) / 1e6)
                        shapes[file].add((int(scalars), int(expressions)))
                    elif match := IMPORT.match(line):
                        imports.append(int(match[1]) / 1e6)
            if child.returncode != 0:
                sys.exit(f"{frontend} failed with exit code {child.returncode}")
            for file in files:
                if len(times[file]) != options.rounds:
                    sys.exit(f"{frontend}: incomplete results for {file}")
                first[frontend, file].append(times[file][0])
                warm[frontend, file].append(statistics.median(times[file][options.rounds // 2:]))

    for file in files:
        if len(shapes[file]) != 1:
            sys.exit(f"frontends disagree on (scalars, expressions) of {file}: {shapes[file]}")

    print("\nMilliseconds: median [min..max] over processes")
    print(f"Protos parser import: {spread(imports)}")
    for file in files:
        print(f"\n{file} ({next(iter(shapes[file]))[0]} scalars)")
        for name, results in (("first", first), ("warm", warm)):
            java, protos = results["java", file], results["protos", file]
            ratio = statistics.median(protos) / statistics.median(java)
            print(f"  {name:5}  java {spread(java)}  protos {spread(protos)}  ratio {ratio:.1f}x")
    print("\nPERF088-COMPARISON complete")


if __name__ == "__main__":
    main()
