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

"""Run the existing Clipboard case against one read-only relocated installation."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_interop import artifacts
from clipboard_tests import clipboard_wayland
import validate_native

JAVA_VARIABLES = ("JAVA_HOME", "PROTOS_JAVA", "CLASSPATH", "JAVA_TOOL_OPTIONS",
                  "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")
PROGRAM = artifacts.ROOT / "protos/tests/foreign-provider/clipboard/clipboard-wayland.protos"


def command_output(command):
    result = subprocess.run(command, capture_output=True, text=True, check=True, timeout=30)
    output = (result.stdout + result.stderr).strip()
    artifacts.require(bool(output), "empty environment observation: " + command[0])
    return output


def environment(image_id):
    release = dict(line.split("=", 1) for line in Path("/etc/os-release").read_text().splitlines() if "=" in line)
    packages = command_output(["rpm", "-qa", "--qf", "%{NAME}-%{EPOCHNUM}:%{VERSION}-%{RELEASE}.%{ARCH}\n"])
    return dict(id=artifacts.ENVIRONMENT, fedoraBase=artifacts.FEDORA_BASE,
                graalvmBase=artifacts.build_native.toolchain(artifacts.ROOT)["graalvm"]["container_image"],
                imageId=image_id, fedoraVersion=release["VERSION_ID"].strip('"'),
                swayVersion=command_output(["sway", "--version"]),
                wlClipboardVersion=command_output(["wl-copy", "--version"]) + "\n" + command_output(["wl-paste", "--version"]),
                javaVersion=command_output(["java", "--version"]), packages=sorted(packages.splitlines()))


def guest(profile, directory, manifest, temporary):
    env = os.environ.copy()
    for key in JAVA_VARIABLES:
        env.pop(key, None)
    env["PROTOS_HOME"] = "/deliberately-invalid-protos-home"
    cache = temporary / "cache"
    cache.mkdir(mode=0o700)
    env["XDG_CACHE_HOME"] = str(cache)
    env["HOME"] = str(temporary)
    launcher = [str(directory / "install" / artifacts.distribution_root(manifest) / "bin/protos")]
    if profile == "jvm":
        env["JAVA_HOME"] = "/opt/graalvm"
        launcher += ["--foreign-provider-path", str(directory / "ffm-provider.jar")]
    else:
        env["PATH"] = validate_native.isolated_path(temporary)
        artifacts.require(all(shutil.which(name, path=env["PATH"]) is None for name in ("java", "mvn")),
                          "Native guest can find Java or Maven")
    return launcher, env


def run_profile(profile, directory, manifest, output, missing):
    record = dict(profile=profile, case="clipboard-wayland", status="FAIL",
                  distributionSha256=manifest["distribution"]["sha256"],
                  providerSha256=manifest["provider"]["sha256"] if profile == "jvm" else None,
                  nativeExecutableSha256=manifest["nativeExecutableSha256"],
                  returncode=None, stdout="", stderr="", problems=[])
    diagnostics = []
    before = None
    try:
        before = artifacts.snapshot(directory)
        artifacts.verify_installed(directory, manifest)
        artifacts.require(not missing, "missing compositor tools: " + ", ".join(missing))
        with tempfile.TemporaryDirectory(prefix="interop-" + profile + "-") as raw:
            temporary = Path(raw)
            cwd = temporary / "caller"
            cwd.mkdir()
            launcher, env = guest(profile, directory, manifest, temporary)
            result = clipboard_wayland.run_compositor(launcher, PROGRAM, "CLIPBOARD-WAYLAND-PASS",
                                                       cwd, env, timeout=600)
            (output / (profile + ".stdout")).write_bytes(result.stdout)
            (output / (profile + ".stderr")).write_bytes(result.stderr)
            record.update(returncode=result.returncode, stdout=result.stdout.decode("utf-8", "replace"),
                          stderr=result.stderr.decode("utf-8", "replace"), problems=list(result.problems))
            diagnostics.append(result.diagnostics())
        record["status"] = "PASS"
        if not artifacts.case_passed(record):
            record["status"] = "FAIL"
            record["problems"].append("incomplete mandatory PASS evidence")
    except (Exception, SystemExit) as error:
        record["status"] = "FAIL"
        record["problems"].append(f"{type(error).__name__}: {error}")
        diagnostics.append(str(error))
    finally:
        if before is not None:
            try:
                artifacts.verify_installed(directory, manifest)
                artifacts.require(artifacts.snapshot(directory) == before, "installation or provider mutated (bytes/modes)")
            except (Exception, SystemExit) as error:
                record["status"] = "FAIL"
                record["problems"].append(str(error))
                diagnostics.append(str(error))
    (output / (profile + ".log")).write_text("\n".join(diagnostics), encoding="utf-8")
    return record


def execute(args):
    output = args.output
    output.mkdir(parents=True, exist_ok=True)
    profile = args.profile
    document = dict(
        schema=artifacts.RESULT_SCHEMA,
        repository=artifacts.REPOSITORY,
        revision=os.environ.get("PROTOS_VALIDATED_REVISION") or os.environ.get("GITHUB_SHA"),
        runId=None,
        consumerAttempt=None,
        profile=profile,
        environment={},
        producer={},
        result=None,
        status="FAIL",
    )
    try:
        run_id, attempt = artifacts.run_identity()
        revision = artifacts.validated_revision()
        document.update(runId=run_id, consumerAttempt=attempt)

        artifacts.require(profile in artifacts.PRODUCERS,
                          "unknown interoperability profile")
        artifacts.require(os.geteuid() != 0,
                          "Wayland environment requires a non-root UID")

        missing = clipboard_wayland.compositor_tools()
        document["environment"] = environment(args.image_id)
        artifacts.validate_environment(
            document["environment"], artifacts.ENVIRONMENT)

        directory = args.prepared / profile
        manifest = artifacts.read_json(directory / "manifest.json")
        artifacts.validate_manifest(manifest, revision, run_id, attempt)
        artifacts.require(manifest["profile"] == profile,
                          "prepared profile mismatch")
        artifacts.require(
            manifest["producerAttempt"] == artifacts.positive(args.producer_attempt),
            "prepared producer attempt mismatch")

        manifest_hash = artifacts.document_hash(manifest)
        artifacts.require(
            manifest_hash == artifacts.hex_value(args.manifest_sha256, 64),
            "prepared manifest identity mismatch")

        document["producer"] = dict(
            artifactId=artifacts.positive(args.artifact_id),
            manifestSha256=manifest_hash,
            manifest=manifest,
        )
        document["result"] = run_profile(
            profile, directory, manifest, output, missing)

        if artifacts.case_passed(document["result"]):
            document["status"] = "PASS"

    except (Exception, SystemExit) as error:
        (output / (profile + "-error.log")).write_text(
            f"{type(error).__name__}: {error}\\n", encoding="utf-8")

    (output / "result.json").write_bytes(artifacts.canonical(document))
    return 0 if document["status"] == "PASS" else 1


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepared", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--profile", choices=tuple(artifacts.PRODUCERS), required=True)
    parser.add_argument("--artifact-id", type=int, required=True)
    parser.add_argument("--manifest-sha256", required=True)
    parser.add_argument("--producer-attempt", type=int, required=True)
    parser.add_argument("--image-id", required=True)
    return execute(parser.parse_args(argv))


if __name__ == "__main__":
    sys.exit(main())
