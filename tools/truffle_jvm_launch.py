#!/usr/bin/env python3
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


"""Shared packaged-JVM launch and compilation-trace parsing for Truffle checks.

Used by the TEST009-D generated-dispatch BCI compilation check and the
TEST009-F strict Truffle compilation gate. It resolves the packaged checkout
JAR and runtime plane exactly as bin/protos does in checkout mode, runs the
Protos CLI on the JVM (never the Native binary) so that polyglot system
properties govern the real runtime, and parses the engine compilation trace.
"""

from __future__ import print_function

import codecs
import os
import subprocess
import sys
import tempfile
import time
import codecs
from pathlib import Path
from typing import Callable, List, Optional, Sequence, Tuple

JVM_OPTIONS = ("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
MAIN_CLASS = "com.guillermomolina.protos.cli.ProtosCli"


class CheckError(Exception):
    pass


def packaged_classpath(root: Path) -> str:
    """The checkout-mode classpath; fail-closed when the package or runtime plane is incomplete."""
    properties = root / "target" / "maven-archiver" / "pom.properties"
    if not properties.is_file():
        raise CheckError("Maven build metadata %s not found (run mvn package)" % properties)
    values = dict(line.split("=", 1) for line in properties.read_text(encoding="utf-8").splitlines()
                  if "=" in line and not line.startswith("#"))
    jar = root / "target" / ("%s-%s.jar" % (values.get("artifactId", ""), values.get("version", "")))
    if not jar.is_file():
        raise CheckError("packaged jar %s not found (run mvn package)" % jar)
    runtime = root / "target" / "runtime"
    if not list(runtime.glob("*truffle-runtime-*.jar")) or not list(runtime.glob("*truffle-compiler-*.jar")):
        raise CheckError("runtime plane %s lacks the Truffle runtime/compiler jars (run mvn package)" % runtime)
    return "%s%s%s" % (jar, os.pathsep, runtime / "*")


def cli_command(root: Path, java: str, engine_options: Sequence[str], cli_arguments: Sequence[str]) -> List[str]:
    return [java] + list(JVM_OPTIONS) + list(engine_options) + [
        "-cp", packaged_classpath(root), MAIN_CLASS] + list(cli_arguments)


def select_java(explicit: Optional[str]) -> str:
    return explicit or os.environ.get("PROTOS_JAVA") or (
        str(Path(os.environ["JAVA_HOME"]) / "bin" / "java") if os.environ.get("JAVA_HOME") else "java")


def run_cli(root: Path, command: Sequence[str], timeout: int) -> Tuple[int, str, float]:
    """Stream merged output to stderr and return its complete text, exit code and elapsed time.

    Capture bytes independently of the incremental display decoder. TimeoutExpired
    carries every captured byte after the child has been killed and reaped.
    """
    environment = dict(os.environ)
    environment["PROTOS_HOME"] = str(root)
    started = time.monotonic()
    deadline = started + timeout
    output = bytearray()
    decoder = codecs.getincrementaldecoder("utf-8")(errors="replace")
    # Separate file positions let the child write without pipe backpressure while
    # the parent drains output, including after timeout or interruption.
    with tempfile.TemporaryDirectory() as directory:
        log = Path(directory) / "process.log"
        with log.open("wb") as sink, log.open("rb") as reader:
            def display_output(final=False):
                # Bound each drain to a snapshot so a noisy child cannot keep
                # us here indefinitely and prevent the deadline check.
                remaining = os.fstat(reader.fileno()).st_size - reader.tell()
                while remaining > 0:
                    chunk = reader.read(min(65536, remaining))
                    if not chunk:
                        break
                    remaining -= len(chunk)
                    output.extend(chunk)
                    sys.stderr.write(decoder.decode(chunk))
                if final:
                    sys.stderr.write(decoder.decode(b"", final=True))
                sys.stderr.flush()

            with subprocess.Popen(list(command), cwd=str(root), env=environment,
                                  stdout=sink, stderr=subprocess.STDOUT) as process:
                try:
                    while True:
                        remaining = deadline - time.monotonic()
                        if remaining <= 0:
                            raise subprocess.TimeoutExpired(command, timeout)
                        try:
                            process.wait(timeout=min(0.2, remaining))
                            break
                        except subprocess.TimeoutExpired:
                            display_output()
                except BaseException as error:
                    process.kill()
                    process.wait()
                    display_output(final=True)
                    if isinstance(error, subprocess.TimeoutExpired):
                        error.output = bytes(output)
                    raise
                else:
                    display_output(final=True)
    elapsed = time.monotonic() - started
    return process.returncode, output.decode("utf-8", errors="replace"), elapsed


def is_failure_line(line: str) -> bool:
    """An engine-trace permanent failure line, not arbitrary text mentioning the words."""
    return line.lstrip().startswith("[engine] opt failed")


def failure_records(output: str, starts_record: Callable[[str], bool] = lambda line: "opt failed" in line
                    ) -> List[str]:
    """Each permanent failure printed by CompilationFailureAction=Print/ExitVM, with its trace."""
    lines = output.splitlines()
    records, current = [], None
    for line in lines:
        if starts_record(line):
            if current is not None:
                records.append("\n".join(current))
            current = [line]
        elif current is not None:
            if line.startswith("[engine]") or len(current) >= 400:
                records.append("\n".join(current))
                current = None
            else:
                current.append(line)
    if current is not None:
        records.append("\n".join(current))
    return records


def is_done_line(line: str) -> bool:
    return line.lstrip().startswith("[engine] opt done")


def compilations_done(output: str, is_done: Callable[[str], bool] = lambda line: "opt done" in line) -> int:
    return sum(1 for line in output.splitlines() if is_done(line))
