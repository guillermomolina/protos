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

"""Candidate-bound artifacts and mandatory interoperability evidence."""

import argparse
import hashlib
import json
import math
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "dist"))
import build_artifact_set
import build_ffm_provider
import build_native
import build_portable
import validate_native
import test_external_foreign_providers as foreign_runner
import verify_portable
from release_identity import require_snapshot_version
from native_elf import require_glibc_within_policy

REPOSITORY = "guillermomolina/protos"
ARTIFACT_SCHEMA = "protos.ci.interop-artifact/v1"
RESULT_SCHEMA = "protos.ci.interop-result/v1"
FOREIGN_RESULT_SCHEMA = "protos.ci.foreign-result/v1"
ENVIRONMENT = "wayland-clipboard-fedora44"
FEDORA_BASE = "docker.io/library/fedora:44@sha256:b189269dfee735c54ebcd3b4e43ff2dc0d4a4b07855468970217c9df57968eb0"
PRODUCERS = {"jvm": "prepare", "native": "native-image"}
# Freeze the independently checked checkout authority for pure evidence validation.
PROJECT_VERSION = build_native.project_version(ROOT)
TOOLCHAIN = build_native.toolchain(ROOT)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def canonical(document):
    return (json.dumps(document, sort_keys=True, separators=(",", ":"),
                       ensure_ascii=False, allow_nan=False) + "\n").encode("utf-8")


def document_hash(document):
    return hashlib.sha256(canonical(document)).hexdigest()


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "duplicate JSON key: " + key)
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError("non-finite JSON number: " + value)


def finite_float(value):
    number = float(value)
    require(math.isfinite(number), "non-finite JSON number")
    return number


def decode(data):
    return json.loads(data, object_pairs_hook=unique_object, parse_constant=reject_constant,
                      parse_float=finite_float)


def read_json(path):
    return decode(Path(path).read_bytes())


def fields(value, names):
    require(type(value) is dict and set(value) == set(names.split()), "unexpected or missing fields")


def hex_value(value, length):
    require(type(value) is str and re.fullmatch(r"[0-9a-f]{%d}" % length, value), "invalid hash or revision")
    return value


def positive(value):
    require(type(value) is int and value > 0, "invalid positive integer identifier")
    return value


def identifier(value):
    require(type(value) is str and re.fullmatch(r"[1-9][0-9]*", value), "invalid identifier")
    return int(value)


def run_identity(run_id=None, attempt=None):
    values = []
    for explicit, key in ((run_id, "GITHUB_RUN_ID"), (attempt, "GITHUB_RUN_ATTEMPT")):
        inherited = os.environ.get(key)
        if inherited is not None:
            actual = identifier(inherited)
            require(explicit is None or positive(explicit) == actual, key + " disagreement")
        else:
            actual = positive(explicit)
        values.append(actual)
    return tuple(values)


def validated_revision():
    """The tested source revision; GITHUB_SHA is only the event identity (GITHUB034)."""
    return hex_value(os.environ.get("PROTOS_VALIDATED_REVISION") or os.environ.get("GITHUB_SHA"), 40)


def candidate():
    revision = validated_revision()
    require(build_portable.git(ROOT, "rev-parse", "HEAD") == revision, "checkout revision disagreement")
    require(not build_portable.git(ROOT, "status", "--porcelain=v1", "--untracked-files=all"),
            "candidate checkout is dirty")
    return revision


def version():
    return require_snapshot_version(PROJECT_VERSION)


def distribution_name(profile, implementation_version):
    suffix = "posix-jvm" if profile == "jvm" else "native-linux-x86_64"
    return f"protos-{implementation_version}-{suffix}.zip"


def distribution_root(manifest):
    name = manifest["distribution"]["file"].removesuffix(".zip")
    return name.removesuffix("-posix-jvm")


def validate_manifest(document, revision, run_id, attempt, implementation_version=None):
    fields(document, "schema repository revision implementationVersion runId producerAttempt profile producer distribution provider nativeExecutableSha256")
    hex_value(revision, 40)
    positive(run_id)
    positive(attempt)
    require(document["schema"] == ARTIFACT_SCHEMA and document["repository"] == REPOSITORY,
            "wrong artifact schema or repository")
    require(hex_value(document["revision"], 40) == revision, "artifact revision mismatch")
    require(positive(document["runId"]) == run_id, "artifact run mismatch")
    require(positive(document["producerAttempt"]) <= attempt, "future producer attempt")
    require(type(document["implementationVersion"]) is str, "invalid implementation version")
    selected_version = require_snapshot_version(document["implementationVersion"])
    require(selected_version == (implementation_version or version()), "artifact version mismatch")
    profile = document["profile"]
    require(type(profile) is str and profile in PRODUCERS, "wrong distribution profile")
    require(document["producer"] == PRODUCERS[profile], "wrong producer")
    fields(document["distribution"], "file sha256")
    require(document["distribution"]["file"] == distribution_name(profile, selected_version), "noncanonical distribution filename")
    hex_value(document["distribution"]["sha256"], 64)
    if profile == "jvm":
        fields(document["provider"], "file sha256")
        require(document["provider"]["file"] == "ffm-provider.jar", "wrong provider filename")
        hex_value(document["provider"]["sha256"], 64)
        require(document["nativeExecutableSha256"] is None, "JVM executable digest must be null")
    else:
        require(document["provider"] is None, "Native provider must be null")
        hex_value(document["nativeExecutableSha256"], 64)
    return document


def regular(path):
    require(stat.S_ISREG(path.lstat().st_mode), "not an ordinary file: " + str(path))
    return path


def verified_document(path, expected_digest):
    hex_value(expected_digest, 64)
    regular(path)
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == expected_digest, "document hash mismatch")
    document = decode(raw)
    require(canonical(document) == raw, "document is not canonical JSON")
    return document


def archive_files(archive, root_name):
    """Reject unsafe ZIP topology before any extraction; check exact hash coverage."""
    with zipfile.ZipFile(archive) as handle:
        require(handle.testzip() is None, "ZIP CRC failure")
        entries = handle.infolist()
        names = [entry.filename for entry in entries]
        require(names and len(names) == len(set(names)), "empty or duplicate ZIP entries")
        files, directories = {}, set()
        for entry in entries:
            name = entry.filename
            path = PurePosixPath(name)
            normalized = name.removesuffix("/")
            require(str(path) == normalized and not path.is_absolute()
                    and ".." not in path.parts and "\\" not in name
                    and len(path.parts) > 1 and path.parts[0] == root_name,
                    "unsafe or ambiguous archive path: " + name)
            mode = entry.external_attr >> 16
            kind = stat.S_IFMT(mode)
            require(kind in (stat.S_IFREG, stat.S_IFDIR), "symlink or special ZIP entry")
            require(entry.is_dir() == stat.S_ISDIR(mode), "inconsistent ZIP entry type")
            if entry.is_dir():
                directories.add(normalized)
            else:
                with handle.open(entry) as stream:
                    digest = hashlib.file_digest(stream, "sha256").hexdigest()
                files[normalized] = (digest, stat.S_IMODE(mode))
            for parent in path.parents:
                if str(parent) != ".":
                    directories.add(str(parent))
        require(not set(files).intersection(directories), "file/directory collision")
        sums = build_native.parse_checksums(handle.read(root_name + "/SHA256SUMS").decode("utf-8"))
        actual = {name[len(root_name) + 1:]: value[0] for name, value in files.items()
                  if name != root_name + "/SHA256SUMS"}
        require(sums == actual, "internal checksum mismatch or incomplete coverage")
        return files


def metadata(archive, root_name):
    with zipfile.ZipFile(archive) as handle:
        return tuple(verify_portable.parse_key_values(handle.read(root_name + "/" + name).decode("utf-8"))
                     for name in ("SOURCE.txt", "RUNTIME.txt"))


def verify_distribution(archive, manifest):
    root_name = distribution_root(manifest)
    files = archive_files(archive, root_name)
    source, runtime = metadata(archive, root_name)
    profile = manifest["profile"]
    keys = build_artifact_set.JVM_IDENTITY_KEYS if profile == "jvm" else build_artifact_set.NATIVE_IDENTITY_KEYS
    build_artifact_set.archive_identity(archive, revision=manifest["revision"],
                                       version=manifest["implementationVersion"], identity_keys=keys)
    contract = build_native.toolchain(ROOT)
    graal = contract["graalvm"]
    expected_source = dict(artifact_kind="development-distribution" if profile == "jvm" else build_native.ARTIFACT_KIND,
                           public_release="false", implementation_version=manifest["implementationVersion"],
                           source_revision=manifest["revision"], source_dirty="false",
                           source_repository="https://github.com/" + REPOSITORY,
                           source_path="/tree/" + manifest["revision"])
    require(source == expected_source, "noncanonical source metadata")
    expected_runtime = dict(graalvm_release=graal["release"],
                            java_bytecode_release=str(contract["java"]["bytecode_release"]))
    if profile == "jvm":
        expected_runtime.update(distribution_format=build_portable.DIST_FORMAT,
                                java_version=graal["jdk_version"], java_feature=str(graal["jdk_feature"]),
                                java_vendor_contains=build_portable.SUPPORTED_VENDOR_TOKEN,
                                truffle_runtime_version=contract["graal_components"]["version"],
                                optimizing_runtime=build_portable.EXPECTED_OPTIMIZING_RUNTIME)
        verify_portable.verify(argparse.Namespace(archive=str(archive), require_clean_source=True,
                               allow_dirty_source=False, public_prerelease=False, release_baseline=None))
        build_portable.verify_archive(archive, version=manifest["implementationVersion"],
                                      source_revision=manifest["revision"], source_dirty=False,
                                      source_metadata=expected_source,
                                      expected_bytecode_release=contract["java"]["bytecode_release"])
    else:
        expected_runtime.update(distribution_format=build_native.DIST_FORMAT,
                                artifact_kind=build_native.ARTIFACT_KIND,
                                native_runtime_kind=build_native.NATIVE_RUNTIME_KIND,
                                jdk_version=graal["jdk_version"], native_image_version=graal["release"],
                                native_build_container=graal["container_image"],
                                native_build_container_role="canonical-authority",
                                native_build_authority=".devcontainer/Dockerfile", toolchain_authority="toolchain.json",
                                native_build_host_os_id=build_native.PUBLIC_NATIVE_BUILD_OS_ID,
                                target_os=build_native.PUBLIC_NATIVE_TARGET_OS,
                                target_arch=build_native.PUBLIC_NATIVE_TARGET_ARCH,
                                linkage=build_native.PUBLIC_NATIVE_LINKAGE,
                                libc_family=build_native.PUBLIC_NATIVE_LIBC_FAMILY,
                                libc_abi_min=build_native.PUBLIC_NATIVE_LIBC_ABI_MIN,
                                cpu_isa_assumption=build_native.PUBLIC_NATIVE_CPU_ISA_ASSUMPTION,
                                native_build_march=build_native.native_build_march(ROOT), external_java_required="false")
        build_native.require_native_build_os(runtime.get("native_build_host_os_id", ""),
                                            runtime.get("native_build_host_os_version", ""))
        require_glibc_within_policy(runtime["libc_abi_observed_max"], build_native.PUBLIC_NATIVE_LIBC_ABI_MIN)
        observation = {key: runtime[key] for key in (
            "libc_abi_observed_max", "glibc_symbol_versions", "elf_interpreter", "dt_needed",
            "shared_library_closure", "post_link_cpu_isa_evidence")}
        require(all(observation.values()), "missing Native observation")
        build_native.verify_archive(archive, root_name, source_metadata=expected_source,
                                    observation=observation, build_march=expected_runtime["native_build_march"],
                                    expected_bytecode_release=contract["java"]["bytecode_release"])
        require(files[root_name + "/libexec/protos-native"][0] == manifest["nativeExecutableSha256"],
                "Native executable digest mismatch")
        require(files[root_name + "/libexec/protos-native"][1] & 0o111, "Native executable mode")
    require(all(runtime.get(key) == value for key, value in expected_runtime.items()), "runtime/toolchain metadata mismatch")
    require(files[root_name + "/bin/protos"][1] & 0o111, "launcher is not executable")
    return files


def verify_bundle(directory, expected_hash, revision, run_id, attempt, profile):
    manifest = verified_document(directory / "manifest.json", expected_hash)
    validate_manifest(manifest, revision, run_id, attempt)
    require(manifest["profile"] == profile, "bundle profile mismatch")
    archive = directory / manifest["distribution"]["file"]
    names = {"manifest.json", archive.name}
    if profile == "jvm":
        names.add("ffm-provider.jar")
        require(sha256(regular(directory / "ffm-provider.jar")) == manifest["provider"]["sha256"], "provider digest mismatch")
    else:
        names.add(archive.name + ".sha256")
        regular(directory / (archive.name + ".sha256"))
        require(validate_native.read_outer_checksum(archive) == manifest["distribution"]["sha256"], "outer checksum mismatch")
    require({path.name for path in directory.iterdir()} == names, "bundle file inventory mismatch")
    require(sha256(regular(archive)) == manifest["distribution"]["sha256"], "distribution digest mismatch")
    return manifest, verify_distribution(archive, manifest)


def snapshot(tree):
    require(stat.S_ISDIR(tree.lstat().st_mode), "snapshot root is not an ordinary directory")
    result = {}
    for path in sorted(tree.rglob("*")):
        mode = path.lstat().st_mode
        require(stat.S_ISDIR(mode) or stat.S_ISREG(mode), "installation contains nonordinary entry")
        result[path.relative_to(tree).as_posix()] = (sha256(path) if path.is_file() else None, stat.S_IMODE(mode))
    return result


def verify_installed(directory, manifest):
    """Verify installed checksums and exact coverage without launching the product."""
    root = directory / "install" / distribution_root(manifest)
    require([p.name for p in (directory / "install").iterdir()] == [root.name], "wrong installed root")
    observed = snapshot(root)
    recorded = build_native.parse_checksums((root / "SHA256SUMS").read_text(encoding="utf-8"))
    actual = {name: value[0] for name, value in observed.items() if value[0] is not None and name != "SHA256SUMS"}
    require(recorded == actual, "installed checksum coverage or value mismatch")
    require(observed["bin/protos"][1] & 0o111, "installed launcher mode")
    if manifest["profile"] == "jvm":
        require(sha256(regular(directory / "ffm-provider.jar")) == manifest["provider"]["sha256"], "installed provider mismatch")
    else:
        require(observed["libexec/protos-native"][0] == manifest["nativeExecutableSha256"]
                and observed["libexec/protos-native"][1] & 0o111, "installed Native executable mismatch")
    return observed


def new_output(path, producer=False):
    require(not path.is_symlink(), "output must not be a symlink")
    path = path.resolve()
    if producer:
        require(path.is_relative_to(ROOT / "target"), "producer output must be under target")
    else:
        require(not path.is_relative_to(ROOT), "preparation must be outside checkout")
        temporary_roots = [Path(tempfile.gettempdir()).resolve()]
        if os.environ.get("RUNNER_TEMP"):
            temporary_roots.append(Path(os.environ["RUNNER_TEMP"]).resolve())
        require(any(path.is_relative_to(root) and path != root for root in temporary_roots),
                "preparation must use a private temporary directory")
    if path.exists():
        require(path.is_dir() and not any(path.iterdir()), "output directory is not empty")
    path.mkdir(parents=True, exist_ok=True)
    return path


def produce(profile, output):
    revision = candidate()
    run_id, attempt = run_identity()
    output = new_output(output, producer=True)
    implementation_version = version()
    args = argparse.Namespace(skip_project_build=True, allow_dirty=False,
                              public_prerelease=False, release_baseline=None)
    executable_digest = sha256(ROOT / "target/native/protos") if profile == "native" else None
    builder = build_portable if profile == "jvm" else build_native
    archive = builder.build(args)
    require(archive.name == distribution_name(profile, implementation_version), "builder returned unexpected archive")
    before = sha256(archive)
    manifest = dict(schema=ARTIFACT_SCHEMA, repository=REPOSITORY, revision=revision,
                    implementationVersion=implementation_version, runId=run_id, producerAttempt=attempt,
                    profile=profile, producer=PRODUCERS[profile],
                    distribution=dict(file=archive.name, sha256=before), provider=None,
                    nativeExecutableSha256=executable_digest)
    if profile == "jvm":
        verify_portable.verify(argparse.Namespace(archive=str(archive), require_clean_source=True,
                               allow_dirty_source=False, public_prerelease=False, release_baseline=None))
        java_home = os.environ.get("JAVA_HOME")
        javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
        require(javac is not None and build_ffm_provider.javac_major(javac) == build_ffm_provider.RELEASE,
                "required provider JDK is unavailable")
        with tempfile.TemporaryDirectory(prefix="interop-provider-") as temporary:
            scratch = Path(temporary)
            protos_jar = build_ffm_provider.protos_jar_from(archive, scratch)
            sdk_jar = build_ffm_provider.sdk_api_jar_from(archive, scratch)
            provider = output / "ffm-provider.jar"
            build_ffm_provider.build_provider_jar(
                javac, protos_jar, provider, scratch, sdk_jar=sdk_jar)
            manifest["provider"] = dict(
                file=provider.name, sha256=sha256(regular(provider)))
    else:
        require(sha256(ROOT / "target/native/protos") == executable_digest, "Native executable changed")
        require(validate_native.read_outer_checksum(archive) == before, "outer checksum mismatch")
        shutil.copy2(archive.with_suffix(".zip.sha256"), output / (archive.name + ".sha256"))
    require(sha256(archive) == before, "distribution archive changed")
    shutil.copy2(archive, output / archive.name)
    require(sha256(output / archive.name) == before, "archive copy changed")
    if profile == "native":
        require(validate_native.read_outer_checksum(output / archive.name) == before, "copied outer checksum mismatch")
    validate_manifest(manifest, revision, run_id, attempt)
    verify_distribution(output / archive.name, manifest)
    if profile == "native":
        require(sha256(ROOT / "target/native/protos") == executable_digest, "Native executable changed during packaging")
    (output / "manifest.json").write_bytes(canonical(manifest))
    print("manifest_sha256=" + document_hash(manifest))
    print("producer_attempt=" + str(attempt))


def selected_bundle(args, profile):
    revision = candidate()
    run_id, attempt = run_identity(args.run_id, args.attempt)
    producer_attempt = positive(args.producer_attempt)
    require(producer_attempt <= attempt, "future producer attempt")
    require(not args.bundle.is_symlink(), "bundle must not be a symlink")
    directory = args.bundle.resolve()
    manifest, files = verify_bundle(
        directory, args.manifest_sha256, revision, run_id, attempt, profile)
    require(manifest["producerAttempt"] == producer_attempt,
            "producer attempt mismatch")
    return directory, manifest, files


def test_foreign(args):
    """Run one foreign partition against the exact producer JVM bundle."""
    directory, manifest, _ = selected_bundle(args, "jvm")
    run_id, attempt = run_identity(args.run_id, args.attempt)

    producer = (
        positive(args.artifact_id),
        hex_value(args.manifest_sha256, 64),
        positive(args.producer_attempt),
    )

    require(args.partition in foreign_runner.FOREIGN_PARTITIONS,
            "unknown foreign partition")

    archive = directory / manifest["distribution"]["file"]
    provider = directory / manifest["provider"]["file"]

    logs = ROOT / "target/ci-logs"
    destination = args.output.resolve()

    for protected in (directory, logs.resolve()):
        require(
            not destination.is_relative_to(protected)
            and not protected.is_relative_to(destination),
            "overlapping foreign evidence paths",
        )

    output = new_output(args.output, producer=True)
    logs.mkdir(parents=True, exist_ok=True)

    raw_result = logs / "foreign-partition.json"

    require(
        not raw_result.exists() and not raw_result.is_symlink(),
        "foreign partition result already exists",
    )

    try:
        subprocess.run(
            [
                sys.executable,
                str(ROOT / "dist/test_external_foreign_providers.py"),
                "--archive", str(archive),
                "--archive-sha256", manifest["distribution"]["sha256"],
                "--ffm-provider", str(provider),
                "--ffm-provider-sha256", manifest["provider"]["sha256"],
                "--partition", args.partition,
                "--partition-result", str(raw_result),
                "--diagnostics-dir",
                str(logs / "interop-foreign-provider"),
            ],
            cwd=ROOT,
            check=True,
        )
    finally:
        # Even a failed consumer may not modify its selected producer.
        selected_bundle(args, "jvm")

    result = read_json(regular(raw_result))

    document = {
        "schema": FOREIGN_RESULT_SCHEMA,
        "repository": REPOSITORY,
        "revision": manifest["revision"],
        "runId": run_id,
        "consumerAttempt": attempt,
        "producer": {
            "artifactId": producer[0],
            "manifestSha256": producer[1],
            "manifest": manifest,
        },
        "result": result,
        "status": result["status"],
    }

    validate_foreign_partition(
        document,
        revision=manifest["revision"],
        run_id=run_id,
        aggregate_attempt=attempt,
        partition=args.partition,
        producer=producer,
    )

    with (output / "result.json").open("xb") as stream:
        stream.write(canonical(document))

    print("FOREIGN_PARTITION=" + args.partition)
    print("FOREIGN_PARTITION_RESULT=PASS")
    print("FOREIGN_PARTITION_RESULT_SHA256=" + document_hash(document))



def prepare(args):
    profile = args.profile
    require(profile in PRODUCERS, "unknown interoperability profile")
    directory, manifest, files = selected_bundle(args, profile)
    require(not args.output.is_symlink(), "output must not be a symlink")
    output = args.output.resolve()
    require(not output.is_relative_to(directory)
            and not directory.is_relative_to(output),
            "overlapping preparation paths")
    relocate_bundle(directory, manifest, files, output)


def relocate_bundle(directory, manifest, files, output):
    """Relocate an already verified bundle without rebuilding its contents."""
    output = new_output(output)
    profile = manifest["profile"]
    target = output / profile
    target.mkdir()
    (target / "manifest.json").write_bytes(canonical(manifest))
    if profile == "jvm":
        shutil.copy2(directory / "ffm-provider.jar", target / "ffm-provider.jar")
    install = target / "install"
    install.mkdir()
    validate_native.extract_preserving_modes(
        directory / manifest["distribution"]["file"], install)
    for name, (digest, mode) in files.items():
        path = install / name
        require(sha256(regular(path)) == digest
                and stat.S_IMODE(path.stat().st_mode) == mode,
                "extracted file mismatch")
    verify_installed(target, manifest)
    return target


def test_native(args):
    """Run Native regressions with verified Native and JVM producer bundles."""
    directory, manifest, files = selected_bundle(args, "native")

    jvm_args = argparse.Namespace(
        bundle=args.jvm_bundle,
        manifest_sha256=args.jvm_manifest_sha256,
        producer_attempt=args.jvm_producer_attempt,
        run_id=args.run_id,
        attempt=args.attempt,
    )

    jvm_directory, jvm_manifest, jvm_files = selected_bundle(
        jvm_args, "jvm"
    )

    with tempfile.TemporaryDirectory(prefix="interop-native-regressions-") as raw:
        target = relocate_bundle(
            directory, manifest, files, Path(raw) / "prepared"
        )

        jvm_target = relocate_bundle(
            jvm_directory, jvm_manifest, jvm_files,
            Path(raw) / "jvm-prepared"
        )

        root = target / "install" / distribution_root(manifest)
        executable = root / "libexec/protos-native"

        jvm_root = (
            jvm_target / "install" / distribution_root(jvm_manifest)
        )
        jvm_launcher = jvm_root / "bin/protos"

        require(
            sha256(regular(executable)) == manifest["nativeExecutableSha256"],
            "Native regression executable digest mismatch",
        )
        require(
            os.access(executable, os.X_OK),
            "Native regression executable is not executable",
        )
        require(
            os.access(regular(jvm_launcher), os.X_OK),
            "JVM reference launcher is not executable",
        )

        installations = (
            (target, manifest, snapshot(target), args, "native"),
            (jvm_target, jvm_manifest, snapshot(jvm_target), jvm_args, "jvm"),
        )

        try:
            subprocess.run(
                [
                    "bash",
                    str(ROOT / "scripts/native-test.sh"),
                    str(executable),
                    str(jvm_launcher),
                ],
                cwd=ROOT,
                check=True,
            )
        finally:
            for installed, document, before, selection, profile in installations:
                verify_installed(installed, document)
                require(
                    snapshot(installed) == before,
                    profile + " regression installation mutated (bytes/modes)",
                )
                selected_bundle(selection, profile)


def validate_image_id(value):
    require(type(value) is str and re.fullmatch(r"sha256:[0-9a-f]{64}", value), "invalid image identity")
    return value



def locked_image(root=ROOT):
    lock = read_json(root / ".github/ci-interop-image-lock.json")
    fields(lock, "schema image imageId containerfileSha256 graalvmBase")
    require(lock["schema"] == "protos-ci-interop-image-lock-v1",
            "wrong interoperability image lock schema")
    require(type(lock["image"]) is str and re.fullmatch(
        r"ghcr\.io/guillermomolina/protos-ci-interop@sha256:[0-9a-f]{64}",
        lock["image"]), "interoperability image must be digest-pinned")
    validate_image_id(lock["imageId"])
    require(hex_value(lock["containerfileSha256"], 64) ==
            sha256(root / "tools/ci_interop/Containerfile"),
            "interoperability Containerfile changed; publish and lock a new image")
    require(lock["graalvmBase"] ==
            build_native.toolchain(root)["graalvm"]["container_image"],
            "interoperability GraalVM base changed; publish and lock a new image")
    return lock


def validate_environment(environment, expected):
    fields(environment, "id fedoraBase graalvmBase imageId fedoraVersion swayVersion wlClipboardVersion javaVersion packages")
    require(environment["id"] == expected == ENVIRONMENT, "wrong environment")
    require(environment["fedoraBase"] == FEDORA_BASE, "wrong Fedora base")
    require(environment["graalvmBase"] == TOOLCHAIN["graalvm"]["container_image"], "wrong GraalVM base")
    validate_image_id(environment["imageId"])
    for key in ("fedoraVersion", "swayVersion", "wlClipboardVersion", "javaVersion"):
        require(type(environment[key]) is str and environment[key].strip(), "missing environment version")
        require(not re.search(r"\b(?:unavailable|unknown|failed|missing|error|unsupported|skipped|not available|not selected)\b",
                              environment[key], re.IGNORECASE), "failed environment version observation")
    require(environment["fedoraVersion"] == "44", "wrong Fedora runtime")
    graal = TOOLCHAIN["graalvm"]
    for selected in (graal["jdk_version"], graal["release"]):
        require(re.search(r"(?<![\w.])" + re.escape(selected) + r"(?![\w.])", environment["javaVersion"]),
                "wrong Java runtime version")
    require(graal["distribution"] == "graalvm-community"
            and re.search(r"\bGraalVM (?:CE|Community(?: Edition)?)\b", environment["javaVersion"]),
            "wrong GraalVM runtime identity")
    packages = environment["packages"]
    require(type(packages) is list and packages and all(type(p) is str and p for p in packages)
            and packages == sorted(set(packages)), "invalid RPM inventory")
    for name in ("sway", "wl-clipboard"):
        require(any(re.match(re.escape(name) + r"-[0-9]+:", package) for package in packages),
                "missing required compositor RPM: " + name)


def case_passed(record):
    fields(record, "profile case status distributionSha256 providerSha256 nativeExecutableSha256 returncode stdout stderr problems")
    require(type(record["stdout"]) is str and type(record["stderr"]) is str
            and type(record["problems"]) is list and all(type(p) is str for p in record["problems"]), "malformed case output")
    return (record["status"] == "PASS" and type(record["returncode"]) is int and record["returncode"] == 0
            and record["stdout"] == "CLIPBOARD-WAYLAND-PASS\n" and record["stderr"] == "" and record["problems"] == [])


def validate_producer_entry(entry, producer, revision, run_id,
                            consumer_attempt, profile):
    """Verify an independently selected producer and its canonical manifest."""
    artifact_id, manifest_hash, producer_attempt = producer
    positive(artifact_id)
    require(positive(producer_attempt) <= consumer_attempt,
            "future producer attempt")
    hex_value(manifest_hash, 64)

    fields(entry, "artifactId manifestSha256 manifest")
    require(positive(entry["artifactId"]) == artifact_id,
            "wrong producer artifact ID")
    require(entry["manifestSha256"] == manifest_hash
            == document_hash(entry["manifest"]),
            "producer manifest hash mismatch")
    manifest = validate_manifest(
        entry["manifest"], revision, run_id, consumer_attempt)
    require(manifest["profile"] == profile
            and manifest["producerAttempt"] == producer_attempt,
            "producer identity mismatch")
    return manifest


def validate_result(document, revision, run_id, aggregate_attempt,
                    profile, producer, consumer_attempt, image_id,
                    environment=ENVIRONMENT):
    """Accept exactly one profile and its independently identified producer."""
    fields(document, "schema repository revision runId consumerAttempt "
                     "profile environment producer result status")
    require(profile in PRODUCERS, "unknown interoperability profile")
    hex_value(revision, 40)
    positive(run_id)
    positive(aggregate_attempt)
    require(positive(consumer_attempt) <= aggregate_attempt,
            "future consumer attempt")
    require(document["schema"] == RESULT_SCHEMA
            and document["repository"] == REPOSITORY,
            "wrong result schema or repository")
    require(hex_value(document["revision"], 40) == revision
            and positive(document["runId"]) == run_id,
            "result candidate mismatch")
    require(positive(document["consumerAttempt"]) == consumer_attempt,
            "consumer attempt mismatch")
    require(document["profile"] == profile, "wrong result profile")

    validate_environment(document["environment"], environment)
    require(document["environment"]["imageId"] == validate_image_id(image_id),
            "locked container image identity mismatch")

    manifest = validate_producer_entry(
        document["producer"], producer, revision,
        run_id, consumer_attempt, profile)

    record = document["result"]
    require(case_passed(record), "incomplete mandatory PASS evidence")
    require(record["profile"] == profile, "wrong case profile")
    require(record["case"] == "clipboard-wayland", "wrong case")
    require(record["distributionSha256"] == manifest["distribution"]["sha256"],
            "case distribution digest mismatch")
    require(record["providerSha256"] ==
            (manifest["provider"]["sha256"] if profile == "jvm" else None),
            "case provider digest mismatch")
    require(record["nativeExecutableSha256"] == manifest["nativeExecutableSha256"],
            "case Native digest mismatch")
    require(document["status"] == "PASS", "wrong overall status")
    return document


def validate_foreign_partition(document, revision, run_id,
                               aggregate_attempt, partition, producer):
    """Accept exactly one complete, successful foreign-provider partition."""
    fields(document, "schema repository revision runId consumerAttempt "
                     "producer result status")

    require(
        type(partition) is str
        and partition in foreign_runner.FOREIGN_PARTITIONS,
        "unknown foreign partition",
    )

    require(
        document["schema"] == FOREIGN_RESULT_SCHEMA
        and document["repository"] == REPOSITORY,
        "wrong foreign result schema or repository",
    )

    require(
        hex_value(document["revision"], 40) == hex_value(revision, 40)
        and positive(document["runId"]) == positive(run_id),
        "foreign result candidate mismatch",
    )

    consumer_attempt = positive(document["consumerAttempt"])

    require(
        consumer_attempt <= positive(aggregate_attempt),
        "future foreign consumer attempt",
    )

    manifest = validate_producer_entry(
        document["producer"], producer, revision,
        run_id, consumer_attempt, "jvm",
    )

    result = document["result"]

    fields(
        result,
        "schema partition archiveSha256 providerSha256 setup cases status",
    )

    require(
        result["schema"] == foreign_runner.PARTITION_SCHEMA
        and result["partition"] == partition,
        "foreign partition identity mismatch",
    )

    require(
        result["archiveSha256"] == manifest["distribution"]["sha256"],
        "foreign distribution digest mismatch",
    )

    require(
        result["providerSha256"] == manifest["provider"]["sha256"],
        "foreign provider digest mismatch",
    )

    setup = result["setup"]

    fields(setup, " ".join(foreign_runner.PARTITION_SETUP_KEYS))

    require(
        all(value == foreign_runner.PASS for value in setup.values()),
        "foreign partition prerequisite failed",
    )

    expected = foreign_runner.expected_partition_cases(partition)
    cases = result["cases"]

    require(
        type(cases) is list and len(cases) == len(expected),
        "foreign partition case count mismatch",
    )

    for case, (key, ordinal) in zip(cases, expected):
        fields(case, "id key status executed")

        require(
            case["id"] == f"{key}:{ordinal}"
            and case["key"] == key,
            "foreign case identity or order mismatch",
        )

        require(
            type(case["executed"]) is bool,
            "invalid foreign case execution marker",
        )

        passed = (
            case["executed"]
            and case["status"] == foreign_runner.PASS
        )

        optional_compositor = (
            key == foreign_runner.OPTIONAL_COMPOSITOR
            and not case["executed"]
            and case["status"] == foreign_runner.UNSUPPORTED
        )

        require(
            passed or optional_compositor,
            f"missing or failed foreign case: {key}:{ordinal}",
        )

        if key in foreign_runner.REQUIRED_CI_RESULTS:
            require(
                passed,
                f"required foreign case is not PASS: {key}:{ordinal}",
            )

    require(
        document["status"] == result["status"] == foreign_runner.PASS,
        "wrong foreign partition verdict",
    )

    return document


def verify_foreign_partition_file(path, **expected):
    """Read canonical evidence without accepting ambiguous JSON documents."""
    raw = regular(path).read_bytes()
    document = decode(raw)

    require(
        canonical(document) == raw,
        "foreign partition evidence is not canonical JSON",
    )

    return validate_foreign_partition(document, **expected)


def verify_result_file(path, digest, **expected):
    return validate_result(verified_document(path, digest), **expected)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("image-reference")
    commands.add_parser("image-id")
    commands.add_parser("foreign-partitions")
    for name in ("produce-jvm", "produce-native"):
        command = commands.add_parser(name)
        command.add_argument("--output", type=Path, required=True)
    command = commands.add_parser("prepare")
    command.add_argument("--profile", choices=tuple(PRODUCERS), required=True)
    command.add_argument("--bundle", type=Path, required=True)
    command.add_argument("--output", type=Path, required=True)
    command.add_argument("--manifest-sha256", required=True)
    command.add_argument("--producer-attempt", type=int, required=True)
    command.add_argument("--run-id", type=int)
    command.add_argument("--attempt", type=int)
    for name in ("test-foreign", "test-native"):
        command = commands.add_parser(name)
        if name == "test-native":
            command.add_argument("--jvm-bundle", type=Path, required=True)
            command.add_argument("--jvm-manifest-sha256", required=True)
            command.add_argument("--jvm-producer-attempt", type=int, required=True)

        command.add_argument("--bundle", type=Path, required=True)
        command.add_argument("--manifest-sha256", required=True)
        command.add_argument("--producer-attempt", type=int, required=True)
        command.add_argument("--run-id", type=int)
        command.add_argument("--attempt", type=int)
        if name == "test-foreign":
            command.add_argument(
                "--partition",
                choices=tuple(foreign_runner.FOREIGN_PARTITIONS),
                required=True,
            )
            command.add_argument("--artifact-id", type=int, required=True)
            command.add_argument("--output", type=Path, required=True)
    command = commands.add_parser("verify-results")
    command.add_argument("--result", type=Path, required=True)
    command.add_argument("--result-sha256", required=True)
    command.add_argument("--image-id", required=True)
    command.add_argument("--revision", required=True)
    command.add_argument("--run-id", type=int)
    command.add_argument("--attempt", type=int)
    command.add_argument("--consumer-attempt", type=int, required=True)
    command.add_argument("--profile", choices=tuple(PRODUCERS), required=True)
    command.add_argument("--artifact-id", type=int, required=True)
    command.add_argument("--manifest-sha256", required=True)
    command.add_argument("--producer-attempt", type=int, required=True)
    args = parser.parse_args(argv)
    try:
        if args.command == "image-reference":
            print(locked_image()["image"])
        elif args.command == "image-id":
            print(locked_image()["imageId"])
        elif args.command == "foreign-partitions":
            print("partitions=" + json.dumps(
                list(foreign_runner.FOREIGN_PARTITIONS),
                separators=(",", ":"),
            ))
        elif args.command.startswith("produce-"):
            produce(args.command.removeprefix("produce-"), args.output)
        elif args.command == "prepare":
            prepare(args)
        elif args.command == "test-foreign":
            test_foreign(args)
        elif args.command == "test-native":
            test_native(args)
        else:
            run_id, attempt = run_identity(args.run_id, args.attempt)
            require((os.environ.get("PROTOS_VALIDATED_REVISION") or os.environ.get("GITHUB_SHA", args.revision))
                    == args.revision, "revision environment mismatch")
            verify_result_file(args.result, args.result_sha256, revision=args.revision, run_id=run_id,
                               aggregate_attempt=attempt, consumer_attempt=args.consumer_attempt, image_id=args.image_id,
                               profile=args.profile,
                               producer=(args.artifact_id, args.manifest_sha256,
                                         args.producer_attempt))
        return 0
    except (ValueError, TypeError, KeyError, OSError, subprocess.SubprocessError, zipfile.BadZipFile,
            build_artifact_set.ArtifactSetError, build_ffm_provider.BuildError,
            SystemExit) as error:
        print("interoperability: " + str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
