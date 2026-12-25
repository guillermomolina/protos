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

"""PERF088: profile the Protos parser, separating import, first parse and warm parses.

Run from the repository root after `make build`:

    python3 tools/diagnostics/perf088_profile.py [--processes N] [--rounds N]

1. N fresh processes import the parser and parse one short file once, under JFR.
2. One process parses one larger file `rounds` times, under JFR; the second half
   of the rounds is the warm phase.
3. The same warm workload runs without JFR and with Truffle compilation tracing.

Recordings and the trace are kept in target/perf088-profile/. JFR adds overhead,
so use perf088_compare.py, not this script, for parse times.
"""

import argparse
import collections
import os
import re
import subprocess
import sys
import time

from perf088_compare import FILES, IMPORT, LINE, ROOT, commands

OUTPUT = ROOT / "target/perf088-profile"
SHORT_FILE = FILES[0]
WARM_FILE = FILES[2]
EVENT = re.compile(r"\[engine\] opt (\w+)\S*\s+(?:id=\S+\s+)?(.*?)\s*\|")
TIER = re.compile(r"\|\s*Tier\s+(\d)")
DURATION = re.compile(r"\|\s*Time\s+(\d+)")
CODE_SIZE = re.compile(r"CodeSize\s+(\d+)")


def run(rounds, file, java_options):
    """Runs the workload, echoing its output; answers (arrival ns, line) pairs.

    The workload completes each write before continuing, so a line's arrival time
    marks the end of the operation it reports.
    """
    environment = dict(os.environ)
    environment["JDK_JAVA_OPTIONS"] = " ".join(
        filter(None, [environment.get("JDK_JAVA_OPTIONS"), java_options])
    )
    lines = []
    with subprocess.Popen(
        commands(rounds, [file])["protos"], cwd=ROOT, env=environment,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
    ) as child:
        for line in child.stdout:
            lines.append((time.time_ns(), line))
            print(line, end="", flush=True)
    if child.returncode != 0:
        sys.exit(f"workload failed with exit code {child.returncode}")
    if sum(bool(LINE.match(line)) for _, line in lines) != rounds:
        sys.exit("incomplete workload results")
    return lines


def record(name, rounds, file, period):
    recording = OUTPUT / f"{name}.jfr"
    lines = run(rounds, file, "-XX:FlightRecorderOptions=stackdepth=1024 "
                f"-XX:StartFlightRecording=filename={recording},settings=profile,"
                f"jdk.ExecutionSample#period={period}")
    if not recording.is_file():
        sys.exit(f"no recording was written: {recording}")
    return recording, lines


def round_ends(lines):
    return [at for at, line in lines if LINE.match(line)]


def summarize_compilation(lines, warm_round):
    phase = "before warm phase"
    events = collections.Counter()
    milliseconds = collections.Counter()
    slowest = []
    seen = 0
    for _, line in lines:
        if LINE.match(line):
            seen += 1
            if seen == warm_round:
                phase = "warm phase"
        elif match := EVENT.search(line):
            event, root = match.groups()
            tier = TIER.search(line)
            key = (phase, event, f"tier {tier[1]}" if tier else "")
            events[key] += 1
            if event == "done" and (duration := DURATION.search(line)):
                milliseconds[key] += int(duration[1])
                size = CODE_SIZE.search(line)
                slowest.append((int(duration[1]), phase, key[2], size[1] if size else "?", root))
    if not any(event == "done" for _, event, _ in events):
        sys.exit("no completed Truffle compilation was traced")
    print("\n=== Truffle compilation (compiler time runs on background threads)")
    for key, count in sorted(events.items()):
        print(f"  {' / '.join(filter(None, key)):40} {count:6}  {milliseconds[key]:8} ms")
    print("\nLongest compilations: ms, phase, tier, code bytes, root")
    for duration, when, tier, size, root in sorted(slowest, reverse=True)[:20]:
        print(f"  {duration:6}  {when:17}  {tier}  {size:>8}  {root}")


def main():
    parser = argparse.ArgumentParser(description="Profile the Protos parser.")
    parser.add_argument("--processes", type=int, default=6)
    parser.add_argument("--rounds", type=int, default=150)
    options = parser.parse_args()
    if options.processes < 1 or options.rounds < 2:
        parser.error("--processes must be at least 1 and --rounds at least 2")
    OUTPUT.mkdir(parents=True, exist_ok=True)

    windows = []
    for process in range(options.processes):
        print(f"--- cold {process + 1}/{options.processes}", flush=True)
        recording, lines = record(f"cold-{process}", 1, SHORT_FILE, "1ms")
        imported, nanos = next(
            (at, int(match[1])) for at, line in lines if (match := IMPORT.match(line))
        )
        windows.append(f"import,{imported - nanos},{imported},{recording}")
        windows.append(f"first parse,{imported},{round_ends(lines)[0]},{recording}")

    warm_round = options.rounds // 2
    print("--- warm, JFR", flush=True)
    recording, lines = record("warm", options.rounds, WARM_FILE, "10ms")
    ends = round_ends(lines)
    windows.append(f"warm,{ends[warm_round - 1]},{ends[-1]},{recording}")

    print("--- warm, compilation trace", flush=True)
    traced = run(options.rounds, WARM_FILE, "-Dpolyglot.engine.TraceCompilation=true")
    (OUTPUT / "compilation.log").write_text("".join(line for _, line in traced))

    java = commands(1, [])["java"][0]
    subprocess.run([java, "tools/diagnostics/Perf088ProfileReport.java", *windows],
                   cwd=ROOT, check=True)
    summarize_compilation(traced, warm_round)
    print("\nPERF088-PROFILE complete")


if __name__ == "__main__":
    main()
