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

"""Transfer the exact prepared JVM build between CI jobs."""

import argparse
import os
from pathlib import Path, PurePosixPath
import stat
import sys
import tempfile
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from ci_interop import artifacts as a


ROOT = a.ROOT
SCHEMA = "protos.ci.java-build/v1"
ARCHIVE = "java-build.zip"

DIRECTORIES = (
    "classes",
    "test-classes",
    "generated-sources",
    "runtime",
    "maven-archiver",
    "native-libs",
)


def jar_name():
    return "protos-" + a.version() + ".jar"


def owned_names():
    return (*DIRECTORIES, jar_name())


def required_files():
    return (
        "classes/com/guillermomolina/protos/cli/ProtosCli.class",
        "maven-archiver/pom.properties",
        "native-libs/libprotos_posix_process.so",
        jar_name(),
    )


def inventory(target):
    """Observe only build outputs owned by this artifact."""
    a.require(
        target.is_dir() and not target.is_symlink(),
        "invalid JVM build root",
    )

    files = {}

    for name in DIRECTORIES:
        directory = target / name
        entries = a.snapshot(directory)

        selected = {
            "target/" + name + "/" + relative: value
            for relative, value in entries.items()
            if value[0] is not None
        }

        a.require(bool(selected), "empty JVM build directory: " + name)
        files.update(selected)

    jar = a.regular(target / jar_name())
    files["target/" + jar.name] = (
        a.sha256(jar),
        stat.S_IMODE(jar.stat().st_mode),
    )

    validate_inventory(files)
    return files


def validate_inventory(files):
    """Require the complete, bounded projection of compilation outputs."""
    for name in files:
        parts = PurePosixPath(name).parts
        a.require(
            len(parts) >= 2 and parts[0] == "target",
            "unexpected JVM build archive root",
        )
        a.require(
            (parts[1] in DIRECTORIES and len(parts) >= 3)
            or (parts[1] == jar_name() and len(parts) == 2),
            "unexpected JVM build member: " + name,
        )

    for directory in DIRECTORIES:
        prefix = "target/" + directory + "/"
        a.require(
            any(name.startswith(prefix) for name in files),
            "missing JVM build directory: " + directory,
        )

    for relative in required_files():
        a.require(
            "target/" + relative in files,
            "missing JVM build file: " + relative,
        )

    a.require(
        any(name.startswith("target/test-classes/") and name.endswith(".class")
            for name in files),
        "compiled Java tests are missing",
    )

    a.require(
        any(name.startswith("target/generated-sources/") and name.endswith(".java")
            for name in files),
        "generated Java sources are missing",
    )

    a.require(
        any(name.startswith("target/runtime/") and name.endswith(".jar")
            for name in files),
        "JVM runtime JARs are missing",
    )


def archive_inventory(archive):
    """Reuse the existing ZIP topology and internal checksum verifier."""
    with zipfile.ZipFile(archive) as handle:
        a.require(
            not any(info.is_dir() for info in handle.infolist()),
            "unexpected explicit JVM archive directory",
        )

    files = a.archive_files(archive, "target")
    del files["target/SHA256SUMS"]
    validate_inventory(files)

    return files


def pack(output):
    revision = a.candidate()
    run_id, attempt = a.run_identity()
    output = a.new_output(output, producer=True)

    target = ROOT / "target"
    files = inventory(target)
    archive = output / ARCHIVE

    with zipfile.ZipFile(
            archive, "x", compression=zipfile.ZIP_DEFLATED,
            compresslevel=3) as handle:

        for name in sorted(files):
            handle.write(ROOT / name, arcname=name)

        sums = "".join(
            digest + "  " + name.removeprefix("target/") + "\n"
            for name, (digest, mode) in sorted(files.items())
        )

        info = zipfile.ZipInfo("target/SHA256SUMS")
        info.create_system = 3
        info.external_attr = (stat.S_IFREG | 0o644) << 16
        info.compress_type = zipfile.ZIP_DEFLATED

        handle.writestr(info, sums.encode("utf-8"))

    a.require(
        archive_inventory(archive) == files,
        "packaged JVM build differs from the original build",
    )

    a.require(
        inventory(target) == files,
        "JVM build mutated during packaging",
    )

    document = dict(
        schema=SCHEMA,
        repository=a.REPOSITORY,
        revision=revision,
        implementationVersion=a.version(),
        runId=run_id,
        producerAttempt=attempt,
        archive=dict(file=ARCHIVE, sha256=a.sha256(archive)),
    )

    (output / "manifest.json").write_bytes(a.canonical(document))

    print("manifest_sha256=" + a.document_hash(document))
    print("producer_attempt=" + str(attempt))


def selected(args):
    revision = a.candidate()
    run_id, attempt = a.run_identity(args.run_id, args.attempt)

    producer_attempt = a.positive(args.producer_attempt)
    a.require(producer_attempt <= attempt, "future JVM producer attempt")

    a.require(
        args.bundle.is_dir() and not args.bundle.is_symlink(),
        "invalid JVM build bundle directory",
    )

    bundle = args.bundle.resolve()

    a.require(
        {entry.name for entry in bundle.iterdir()}
        == {"manifest.json", ARCHIVE},
        "JVM build bundle inventory mismatch",
    )

    manifest = a.verified_document(
        bundle / "manifest.json", args.manifest_sha256
    )

    a.fields(
        manifest,
        "schema repository revision implementationVersion "
        "runId producerAttempt archive",
    )

    a.require(manifest["schema"] == SCHEMA, "wrong JVM build schema")
    a.require(
        manifest["repository"] == a.REPOSITORY,
        "wrong JVM build repository",
    )
    a.require(
        a.hex_value(manifest["revision"], 40) == revision,
        "JVM build revision mismatch",
    )
    a.require(
        manifest["implementationVersion"] == a.version(),
        "JVM build implementation version mismatch",
    )
    a.require(
        a.positive(manifest["runId"]) == run_id,
        "JVM build run mismatch",
    )
    a.require(
        a.positive(manifest["producerAttempt"]) == producer_attempt,
        "JVM build producer attempt mismatch",
    )

    a.fields(manifest["archive"], "file sha256")

    a.require(
        manifest["archive"]["file"] == ARCHIVE,
        "unexpected JVM build archive name",
    )

    archive = a.regular(bundle / ARCHIVE)
    digest = a.hex_value(manifest["archive"]["sha256"], 64)

    a.require(
        a.sha256(archive) == digest,
        "JVM build archive hash mismatch",
    )

    files = archive_inventory(archive)

    a.require(
        a.sha256(archive) == digest,
        "JVM build archive changed during verification",
    )

    return archive, files


def restore(args):
    archive, files = selected(args)
    target = ROOT / "target"

    a.require(
        not target.is_symlink(),
        "JVM build target must not be a symlink",
    )

    target.mkdir(exist_ok=True)

    for name in owned_names():
        a.require(
            not os.path.lexists(target / name),
            "refusing to overwrite existing JVM build output: " + name,
        )

    # Verify a private extraction before admitting any build output.
    with tempfile.TemporaryDirectory(
            prefix="java-build-", dir=target) as raw:

        staging = a.validate_native.extract_preserving_modes(
            archive, Path(raw)
        )

        a.require(
            staging.name == "target",
            "unexpected restored JVM build root",
        )

        a.require(
            {entry.name for entry in staging.iterdir()}
            == {*owned_names(), "SHA256SUMS"},
            "unexpected restored JVM build inventory",
        )

        a.require(
            inventory(staging) == files,
            "restored JVM build differs from producer",
        )

        for name in owned_names():
            (staging / name).rename(target / name)

    a.require(
        inventory(target) == files,
        "admitted JVM build differs from producer",
    )

    print("JVM_BUILD_RESTORED=PASS")


def verify(args):
    _, files = selected(args)

    a.require(
        inventory(ROOT / "target") == files,
        "JVM build outputs mutated",
    )

    print("JVM_BUILD_UNMODIFIED=PASS")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)

    command = commands.add_parser("pack")
    command.add_argument("--output", type=Path, required=True)

    for name in ("restore", "verify"):
        command = commands.add_parser(name)
        command.add_argument("--bundle", type=Path, required=True)
        command.add_argument("--manifest-sha256", required=True)
        command.add_argument("--producer-attempt", type=int, required=True)
        command.add_argument("--run-id", type=int)
        command.add_argument("--attempt", type=int)

    args = parser.parse_args(argv)

    try:
        if args.command == "pack":
            pack(args.output)
        elif args.command == "restore":
            restore(args)
        else:
            verify(args)
        return 0
    except (
            ValueError, TypeError, KeyError, OSError,
            zipfile.BadZipFile, SystemExit) as error:
        print("JVM build: " + str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
