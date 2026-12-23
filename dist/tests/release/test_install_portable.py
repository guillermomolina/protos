# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/protoslang/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""DIST026: explicit Portable JVM selection in dist/install.sh.

The portable fixture ships the repository's real bin/protos, so its exact
runtime gate is exercised against a synthetic Java command.
"""

from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import stat
import subprocess
import tempfile
import unittest
import zipfile

REPOSITORY = Path(__file__).resolve().parents[3]
INSTALLER = REPOSITORY / "dist" / "install.sh"
REVISION = "1" * 40
JAVA_VERSION = "25.0.5.1"
JAVA_DISTRIBUTION = "GraalVM Community Edition 25.6.5.1 for JDK 25.0.5.1"

FAKE_CURL = r"""#!/bin/sh
destination=
request_url=
while [ "$#" -gt 0 ]; do
    if [ "$1" = "-o" ]; then
        shift
        destination=$1
    else
        case "$1" in
            https://*) request_url=$1 ;;
        esac
    fi
    shift
done
printf '%s\n' "$request_url" >> "$PROTOS_TEST_REQUESTS"
case "$request_url" in
    *'/releases?per_page=100') cp "$PROTOS_TEST_SITE/releases.json" "$destination" ;;
    *) cp "$PROTOS_TEST_SITE/${request_url#*/releases/download/}" "$destination" ;;
esac
"""

FAKE_UNAME = """#!/bin/sh
if [ "$1" = "-s" ]; then
    printf 'Linux\\n'
else
    printf '%s\\n' "$PROTOS_TEST_ARCH"
fi
"""

FAKE_GETCONF = """#!/bin/sh
printf '%s\\n' "$PROTOS_TEST_LIBC"
"""

NATIVE_LAUNCHER = """#!/bin/sh
if [ "$1" = "--version" ]; then
    printf 'Protos VERSION native\\n'
fi
"""

FAKE_JAVA = """#!/bin/sh
if [ "$1" = "-XshowSettings:properties" ]; then
    printf '    java.specification.version = 25\\n' >&2
    printf '    java.version = VERSION\\n' >&2
    printf '    java.vendor = GraalVM Community\\n' >&2
    exit 0
fi
shift 5
if [ "$1" = "--version" ]; then
    sed -n 's/^release_version=\\(.*\\)/Protos \\1 portable/p' "$PROTOS_HOME/SOURCE.txt"
fi
"""


def _digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class InstallPortableTest(unittest.TestCase):
    OLD = "0.3.398"
    NEW = "0.3.399"

    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="protos-install-portable-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.site = self.root / "site"
        self.site.mkdir()
        self.prefix = self.root / "install prefix"
        self.wrapper = self.prefix / "bin" / "protos"
        self.versions = self.prefix / "share" / "protos" / "versions"
        self.requests = self.root / "requests.log"

        commands = self.root / "commands"
        commands.mkdir()
        self._executable(commands / "curl", FAKE_CURL)
        self._executable(commands / "uname", FAKE_UNAME)
        self._executable(commands / "getconf", FAKE_GETCONF)
        self.java = self.root / "supported-java"
        self._executable(self.java, FAKE_JAVA.replace("VERSION", JAVA_VERSION))
        self.wrong_java = self.root / "wrong-java"
        self._executable(self.wrong_java, FAKE_JAVA.replace("VERSION", "25.0.1"))

        self.environment = os.environ.copy()
        self.environment.pop("JAVA_HOME", None)
        self.environment.pop("PROTOS_ALLOW_UNSUPPORTED_RUNTIME", None)
        self.environment.update({
            "HOME": str(self.root),
            "PATH": str(commands) + os.pathsep + os.environ.get("PATH", ""),
            "PROTOS_JAVA": str(self.java),
            "PROTOS_TEST_ARCH": "x86_64",
            "PROTOS_TEST_LIBC": "glibc 2.40",
            "PROTOS_TEST_REQUESTS": str(self.requests),
            "PROTOS_TEST_SITE": str(self.site),
        })

    # --- fixtures

    @staticmethod
    def _executable(path: Path, text: str) -> None:
        path.write_text(text, encoding="utf-8")
        path.chmod(0o755)

    @staticmethod
    def _common_files(version: str) -> dict[str, bytes]:
        source = (
            "artifact_kind=public-prerelease\n"
            "public_release=true\n"
            "source_dirty=false\n"
            "source_repository=https://github.com/protoslang/protos\n"
            f"source_revision={REVISION}\n"
            f"implementation_version={version}\n"
            f"release_version={version}\n"
            f"release_tag=v{version}\n"
        )
        return {
            "LICENSE.TXT": b"license\n",
            "README.md": b"readme\n",
            "DEPENDENCIES.txt": b"dependencies\n",
            "SOURCE.txt": source.encode(),
            "protos/lib/example.protos": b"lib\n",
            "protos/tools/example.protos": b"tool\n",
            "protos/tests/example.protos": b"test\n",
        }

    def _portable_files(self, version: str) -> dict[str, bytes]:
        return {
            **self._common_files(version),
            "bin/protos": (REPOSITORY / "bin" / "protos").read_bytes(),
            "lib/protos.jar": b"product jar\n",
            "lib/runtime/truffle-runtime.jar": b"runtime jar\n",
            "RUNTIME.txt": (
                "distribution_format=protos-portable-posix-jvm-v1\n"
                "java_feature=25\n"
                f"java_version={JAVA_VERSION}\n"
                "java_vendor_contains=GraalVM\n"
                f"java_distribution={JAVA_DISTRIBUTION}\n"
            ).encode(),
        }

    def _native_files(self, version: str) -> dict[str, bytes]:
        return {
            **self._common_files(version),
            "bin/protos": NATIVE_LAUNCHER.replace("VERSION", version).encode(),
            "libexec/protos-native": b"native image",
            "RUNTIME.txt": (
                "distribution_format=protos-native-image-posix-v1\n"
                "native_runtime_kind=graalvm-native-image-truffle\n"
                "external_java_required=false\n"
                "target_os=linux\n"
                "target_arch=x86_64\n"
                "libc_family=glibc\n"
                "libc_abi_min=2.39\n"
                "linkage=dynamic\n"
                "cpu_isa_assumption=compatibility\n"
            ).encode(),
        }

    def _archive(self, directory, name, root, files, *, sums=None, symlink=None):
        """Write one ZIP and its checksum; return their SHA-256 digests."""
        files = dict(files)
        files["SHA256SUMS"] = sums if sums is not None else "".join(
            f"{_digest(data)}  {path}\n" for path, data in sorted(files.items())
        ).encode()
        path = directory / name
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
            for member, data in files.items():
                info = zipfile.ZipInfo(f"{root}/{member}")
                info.create_system = 3
                info.compress_type = zipfile.ZIP_DEFLATED
                executable = member in ("bin/protos", "libexec/protos-native")
                mode = stat.S_IFREG | (0o755 if executable else 0o644)
                if member == symlink:
                    mode = stat.S_IFLNK | 0o777
                info.external_attr = mode << 16
                archive.writestr(info, data)
        archive_digest = _digest(path.read_bytes())
        checksum = f"{archive_digest}  {name}\n".encode()
        (directory / f"{name}.sha256").write_bytes(checksum)
        return archive_digest, _digest(checksum)

    def _publish(self, *versions, mutate=None, manifest=None, sums=None,
                 symlink=None, root=None):
        """Publish both flavors of each version; hooks alter Portable only."""
        for version in versions:
            directory = self.site / f"v{version}"
            directory.mkdir()

            files = self._portable_files(version)
            if mutate is not None:
                mutate(files)
            portable = f"protos-{version}-posix-jvm.zip"
            portable_sha, portable_sum = self._archive(
                directory, portable, root or f"protos-{version}", files,
                sums=sums, symlink=symlink,
            )
            native_root = f"protos-{version}-native-linux-x86_64"
            native = native_root + ".zip"
            native_sha, native_sum = self._archive(
                directory, native, native_root, self._native_files(version)
            )

            text = "\n".join([
                "release_envelope_format=protos-public-prerelease-envelope-v2",
                "distribution_model=JVM_PLUS_NATIVE",
                f"release_version={version}",
                f"release_tag=v{version}",
                "source_repository=https://github.com/protoslang/protos",
                f"source_revision={REVISION}",
                "asset_count=2",
                "asset.0.kind=native",
                "asset.0.role=recommended-first-run",
                "asset.0.distribution_format=protos-native-image-posix-v1",
                "asset.0.external_java_required=false",
                "asset.0.native_runtime_kind=graalvm-native-image-truffle",
                "asset.0.target_os=linux",
                "asset.0.target_arch=x86_64",
                "asset.0.libc_family=glibc",
                "asset.0.libc_abi_min=2.39",
                "asset.0.libc_abi_observed_max=2.34",
                "asset.0.glibc_symbol_versions=2.34",
                "asset.0.elf_interpreter=/lib64/ld-linux-x86-64.so.2",
                "asset.0.dt_needed=libc.so.6",
                "asset.0.shared_library_closure=libc.so.6",
                "asset.0.linkage=dynamic",
                "asset.0.cpu_isa_assumption=compatibility",
                "asset.0.platform_identity="
                "linux/x86_64/glibc/2.39/dynamic/compatibility",
                f"asset.0.archive={native}",
                f"asset.0.archive_sha256={native_sha}",
                f"asset.0.checksum={native}.sha256",
                f"asset.0.checksum_sha256={native_sum}",
                "asset.1.kind=portable-jvm",
                "asset.1.role=compatibility-fallback",
                "asset.1.platform_identity=portable-posix-jvm",
                "asset.1.distribution_format=protos-portable-posix-jvm-v1",
                f"asset.1.archive={portable}",
                f"asset.1.archive_sha256={portable_sha}",
                f"asset.1.checksum={portable}.sha256",
                f"asset.1.checksum_sha256={portable_sum}",
                "asset.1.external_java_required=true",
                f"asset.1.java_distribution={JAVA_DISTRIBUTION}",
                "asset.1.java_feature=25",
            ]) + "\n"
            if manifest is not None:
                old, new = manifest
                self.assertEqual(1, text.count(old))
                text = text.replace(old, new)
            (directory / "RELEASE_MANIFEST.txt").write_text(text, encoding="utf-8")

        tags = sorted(path.name for path in self.site.iterdir() if path.is_dir())
        (self.site / "releases.json").write_text(
            json.dumps([{"tag_name": tag, "draft": False} for tag in tags]),
            encoding="utf-8",
        )

    # --- helpers

    def _run(self, *arguments, **environment):
        self.requests.write_text("", encoding="utf-8")
        return subprocess.run(
            ["sh", str(INSTALLER), "--prefix", str(self.prefix), *arguments],
            cwd=self.root,
            env={**self.environment, **environment},
            capture_output=True,
            text=True,
            check=False,
            timeout=30,
        )

    def _ok(self, *arguments, **environment):
        result = self._run(*arguments, **environment)
        self.assertEqual(0, result.returncode, result.stderr)
        return result

    def _refused(self, message, *arguments, **environment):
        """The command fails and leaves the installation exactly as it was."""
        before = self._snapshot()
        result = self._run(*arguments, **environment)
        self.assertNotEqual(0, result.returncode, result.stdout)
        self.assertIn(message, result.stderr)
        self.assertEqual(before, self._snapshot())
        return result

    def _snapshot(self):
        wrapper = self.wrapper.read_bytes() if self.wrapper.is_file() else None
        trees = sorted(p.name for p in self.versions.iterdir()) \
            if self.versions.is_dir() else []
        return wrapper, trees

    def _command_version(self) -> str:
        result = subprocess.run(
            [str(self.wrapper), "--version"], cwd=self.root,
            env=self.environment, capture_output=True, text=True,
            check=False, timeout=30,
        )
        self.assertEqual(0, result.returncode, result.stderr)
        return result.stdout.strip()

    def _downloads(self) -> str:
        return self.requests.read_text(encoding="utf-8")

    # --- selection

    def test_default_remains_native(self) -> None:
        self._publish(self.OLD)
        result = self._ok()
        self.assertIn(f"ACTIVE_VERSION=v{self.OLD}\n", result.stdout)
        self.assertEqual(f"Protos {self.OLD} native", self._command_version())
        self.assertNotIn("posix-jvm", self._downloads())

    def test_unsuitable_native_host_never_falls_back_to_portable(self) -> None:
        self._publish(self.OLD)
        result = self._refused(
            "no published Native release supports", PROTOS_TEST_ARCH="aarch64"
        )
        self.assertNotIn("PORTABLE", result.stdout)
        self.assertNotIn("posix-jvm", self._downloads())

    def test_inspect_reports_required_java_without_installing(self) -> None:
        self._publish(self.OLD)
        result = self._ok("--inspect", "--portable", PROTOS_JAVA="/nonexistent")
        self.assertIn(f"JAVA_DISTRIBUTION={JAVA_DISTRIBUTION}\n", result.stdout)
        self.assertIn("PLATFORM=portable-posix-jvm\n", result.stdout)
        self.assertNotIn("HOST_GLIBC", result.stdout)
        self.assertFalse(self.prefix.exists())

    def test_verify_download_does_not_install(self) -> None:
        self._publish(self.OLD)
        result = self._ok("--verify-download", "--portable")
        self.assertIn("PORTABLE_LAYOUT_VERIFIED=PASS", result.stdout)
        self.assertFalse(self.prefix.exists())

    def test_portable_ignores_native_host_contract(self) -> None:
        self._publish(self.OLD)
        self._ok("--portable", PROTOS_TEST_ARCH="aarch64", PROTOS_TEST_LIBC="musl")
        self.assertEqual(f"Protos {self.OLD} portable", self._command_version())

    def test_invalid_flavor_combinations_are_rejected(self) -> None:
        self._publish(self.OLD)
        cases = {
            ("--native", "--portable"): "mutually exclusive",
            ("--rollback", "--portable", "--tag", "v0.3.398"): "apply only to",
            ("--remove-version", "--native", "--tag", "v0.3.398"): "apply only to",
            ("--list-installed", "--portable"): "apply only to",
            ("--uninstall", "--portable"): "apply only to",
            ("--portable", "--local-native", "/x.zip"): "cannot be combined",
            ("--portable", "--tag", "v0.3.398-jvm"): "not a published",
        }
        for arguments, message in cases.items():
            with self.subTest(arguments=arguments):
                self._refused(message, *arguments)

    # --- lifecycle

    def test_install_is_idempotent(self) -> None:
        self._publish(self.OLD)
        first = self._ok("--portable")
        self.assertIn("INSTALL_STATUS=INSTALLED\n", first.stdout)
        self.assertIn(f"ACTIVE_VERSION=v{self.OLD}-jvm\n", first.stdout)
        second = self._ok("--portable")
        self.assertIn("INSTALL_STATUS=ALREADY_ACTIVE\n", second.stdout)
        self.assertEqual(f"Protos {self.OLD} portable", self._command_version())

    def test_same_version_flavors_coexist_and_switch_explicitly(self) -> None:
        self._publish(self.OLD)
        self._ok()
        native = self.versions / f"v{self.OLD}"
        inventory = (native / "SHA256SUMS").read_bytes()

        self._ok("--portable")
        self.assertEqual(f"Protos {self.OLD} portable", self._command_version())
        self.assertEqual(inventory, (native / "SHA256SUMS").read_bytes())
        listed = self._ok("--list-installed").stdout
        self.assertIn(f"INSTALLED_VERSION=v{self.OLD} STATUS=inactive\n", listed)
        self.assertIn(f"INSTALLED_VERSION=v{self.OLD}-jvm STATUS=active\n", listed)

        switched = self._ok("--native")
        self.assertIn("INSTALL_STATUS=ACTIVATED_EXISTING\n", switched.stdout)
        self.assertEqual(f"Protos {self.OLD} native", self._command_version())

    def test_unflagged_update_of_portable_is_refused_before_network(self) -> None:
        self._publish(self.OLD, self.NEW)
        self._ok("--portable", "--tag", f"v{self.OLD}")
        self._refused("pass --portable to keep it or --native to switch")
        self.assertEqual("", self._downloads())

        self._ok("--portable")
        self.assertEqual(f"Protos {self.NEW} portable", self._command_version())

    def test_downgrade_is_refused_across_flavors(self) -> None:
        self._publish(self.OLD, self.NEW)
        self._ok("--portable")
        for flavor in ("--native", "--portable"):
            with self.subTest(flavor=flavor):
                self._refused(
                    "refusing downgrade", flavor, "--tag", f"v{self.OLD}"
                )

    def test_active_snapshot_is_not_replaced(self) -> None:
        self._publish(self.OLD)
        self._ok()
        text = self.wrapper.read_text(encoding="utf-8")
        self.wrapper.write_text(
            text.replace(f"# PROTOS_VERSION=v{self.OLD}\n",
                         "# PROTOS_VERSION=v0.3.397-SNAPSHOT\n"),
            encoding="utf-8",
        )
        self._refused("active SNAPSHOT requires explicit rollback", "--portable")

    def test_rollback_and_removal_use_the_listed_identity(self) -> None:
        self._publish(self.OLD)
        self._ok("--portable")
        self._ok("--native")

        self._ok("--rollback", "--tag", f"v{self.OLD}-jvm")
        self.assertEqual(f"Protos {self.OLD} portable", self._command_version())
        self._refused("refusing to remove active version",
                      "--remove-version", "--tag", f"v{self.OLD}-jvm")

        self._ok("--rollback", "--tag", f"v{self.OLD}")
        self._ok("--remove-version", "--tag", f"v{self.OLD}-jvm")
        self.assertEqual("", self._downloads())
        self.assertEqual([f"v{self.OLD}"], self._snapshot()[1])
        self.assertEqual(f"Protos {self.OLD} native", self._command_version())

    def test_uninstall_retains_portable_for_rollback(self) -> None:
        self._publish(self.OLD)
        self._ok("--portable")
        self._ok("--uninstall")
        self.assertFalse(self.wrapper.exists())
        self._ok("--rollback", "--tag", f"v{self.OLD}-jvm")
        self.assertEqual(f"Protos {self.OLD} portable", self._command_version())

    def test_modified_portable_tree_is_never_activated(self) -> None:
        self._publish(self.OLD)
        self._ok("--portable")
        self._ok("--native")
        jar = self.versions / f"v{self.OLD}-jvm" / "lib" / "protos.jar"
        jar.write_bytes(b"modified\n")
        self._refused("failed its full tree audit",
                      "--rollback", "--tag", f"v{self.OLD}-jvm")
        self._refused("failed its full audit", "--portable")
        self.assertEqual(b"modified\n", jar.read_bytes())

    def test_foreign_command_is_preserved(self) -> None:
        self._publish(self.OLD)
        self.wrapper.parent.mkdir(parents=True)
        self._executable(self.wrapper, "#!/bin/sh\n# foreign\n")
        self._refused("non-managed protos command", "--portable")

    # --- Java runtime

    def test_unsupported_java_keeps_the_active_native_version(self) -> None:
        self._publish(self.OLD)
        self._ok()
        cases = {
            "wrong": {"PROTOS_JAVA": str(self.wrong_java)},
            "missing": {"PROTOS_JAVA": "/nonexistent/java"},
            "override": {
                "PROTOS_JAVA": str(self.wrong_java),
                "PROTOS_ALLOW_UNSUPPORTED_RUNTIME": "1",
            },
        }
        for name, environment in cases.items():
            with self.subTest(name):
                self._refused(f"requires {JAVA_DISTRIBUTION}", "--portable",
                              **environment)
        self.assertEqual(f"Protos {self.OLD} native", self._command_version())

    def test_rollback_to_portable_needs_the_supported_java(self) -> None:
        self._publish(self.OLD)
        self._ok("--portable")
        self._ok("--native")
        self._refused(f"requires {JAVA_DISTRIBUTION}",
                      "--rollback", "--tag", f"v{self.OLD}-jvm",
                      PROTOS_JAVA=str(self.wrong_java))

    # --- identity and integrity

    def test_invalid_portable_manifest_never_selects_an_older_release(self) -> None:
        self._publish(self.OLD)
        self._publish(self.NEW, manifest=(
            "asset.1.external_java_required=true",
            "asset.1.external_java_required=false",
        ))
        self._refused(f"release v{self.NEW} has no valid Portable JVM artifact",
                      "--portable")
        self.assertNotIn(f"/v{self.OLD}/", self._downloads())

    def _assert_rejected(self, message, **publication) -> None:
        self._publish(self.OLD, **publication)
        self._refused(message, "--portable")
        self.assertFalse(self.wrapper.exists())

    def test_native_archive_name_in_portable_slot_is_rejected(self) -> None:
        self._assert_rejected("no valid Portable JVM artifact", manifest=(
            "asset.1.archive=protos-0.3.398-posix-jvm.zip",
            "asset.1.archive=protos-0.3.398-native-linux-x86_64.zip",
        ))

    def test_tampered_archive_is_rejected(self) -> None:
        self._publish(self.OLD)
        archive = self.site / f"v{self.OLD}" / f"protos-{self.OLD}-posix-jvm.zip"
        archive.write_bytes(archive.read_bytes() + b"tampering")
        self._refused("ZIP SHA-256 mismatch", "--portable")

    def test_wrong_source_revision_is_rejected(self) -> None:
        def mutate(files):
            files["SOURCE.txt"] = files["SOURCE.txt"].replace(b"1" * 40, b"2" * 40)

        self._assert_rejected("SOURCE.txt identity mismatch", mutate=mutate)

    def test_wrong_runtime_identity_is_rejected(self) -> None:
        def mutate(files):
            files["RUNTIME.txt"] = files["RUNTIME.txt"].replace(
                b"for JDK 25.0.5.1", b"for JDK 21"
            )

        self._assert_rejected("RUNTIME.txt identity mismatch", mutate=mutate)

    def test_wrong_root_is_rejected(self) -> None:
        self._assert_rejected("ZIP layout", root="protos-0.3.398-posix-jvm")

    def test_unsafe_members_are_rejected(self) -> None:
        for index, member in enumerate((
            "../escape.txt",
            "libexec/protos-native",
            "lib/extra.jar",
            "lib/runtime/nested/extra.jar",
            "protos/lib/extra.jar",
        )):
            with self.subTest(member=member):
                version = f"0.3.{400 + index}"
                self._publish(
                    version,
                    mutate=lambda files, name=member: files.update({name: b"x"}),
                )
                self._refused("ZIP layout", "--portable", "--tag", f"v{version}")

    def test_missing_jars_are_rejected(self) -> None:
        for index, member in enumerate((
            "lib/protos.jar", "lib/runtime/truffle-runtime.jar",
        )):
            with self.subTest(member=member):
                version = f"0.3.{400 + index}"
                self._publish(
                    version, mutate=lambda files, name=member: files.pop(name)
                )
                self._refused("ZIP layout", "--portable", "--tag", f"v{version}")

    def test_symbolic_link_member_is_rejected(self) -> None:
        self._assert_rejected("non-regular", symlink="README.md")

    def test_internal_checksum_mismatch_is_rejected(self) -> None:
        self._publish(self.OLD, sums=("0" * 64 + "  README.md\n").encode())
        self._refused("internal checksum audit", "--portable")
        self.assertFalse(self.wrapper.exists())


if __name__ == "__main__":
    unittest.main()
