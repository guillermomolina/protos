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

"""Focal Maven/Ant integration test of scripts/package-core-resources.xml.

Each case runs the real Ant packaging through the minimal Maven fixture over
its own directory below target/core-resource-packaging-tests and removes only
that directory. Requires Maven (MVN, default ``mvn``) and the antrun plugin.
"""

import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import unittest

REPOSITORY = Path(__file__).resolve().parents[2]
FIXTURE_POM = REPOSITORY / "tools/tests/fixtures/core_resource_packaging/pom.xml"
WORK = REPOSITORY / "target/core-resource-packaging-tests"
MVN = shlex.split(os.environ.get("MVN") or "mvn")
PREFIX = "META-INF/resources/protos/core/"
REGENERATED = "Core resources regenerated"
REUSED = "Core resources verified and reused"
FILES_PUBLISHED = "Core resource file list published"
SHA256_PUBLISHED = "Core resource checksum published"
SOURCE_FILES = {
    "core.protos": b"core = Object clone.\n",
    "alpha.protos": b"alpha\n",
    "nested/module.protos": b"module = 1.\n",
    "nested/deep/leaf.protos": b"leaf = 2.\n",
}


def tree(root):
    """Relative files (with bytes) and directories below root."""
    files, directories = {}, set()
    for path in sorted(root.rglob("*")):
        relative = path.relative_to(root).as_posix()
        if path.is_dir():
            directories.add(relative)
        else:
            files[relative] = path.read_bytes()
    return files, directories


def timestamps(root):
    return {path.relative_to(root).as_posix(): path.stat().st_mtime_ns
            for path in root.rglob("*")}


def rewrite_preserving_size_and_time(path, content):
    status = path.stat()
    if len(content) != status.st_size:
        raise AssertionError("fixture change must preserve size")
    path.write_bytes(content)
    os.utime(path, ns=(status.st_atime_ns, status.st_mtime_ns))


class Fixture:
    def __init__(self, case, name):
        self.case = case
        self.root = WORK / name
        shutil.rmtree(self.root, ignore_errors=True)
        case.addCleanup(shutil.rmtree, self.root, True)
        self.source = self.root / "source"
        self.resource = self.root / "classes" / PREFIX.rstrip("/")
        self.previous = self.root / "previous" / PREFIX.rstrip("/")
        for relative, content in SOURCE_FILES.items():
            path = self.source / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
        (self.source / "empty").mkdir()

    def run(self, execution="package-core-resources", success=True):
        completed = subprocess.run(
            [*MVN, "-B", "-f", str(FIXTURE_POM),
             "-Dprotos.repository=" + str(REPOSITORY),
             "-Dfixture.root=" + str(self.root),
             "antrun:run@" + execution],
            cwd=REPOSITORY, capture_output=True, text=True, check=False, timeout=300,
        )
        output = completed.stdout + completed.stderr
        if success != (completed.returncode == 0):
            raise AssertionError("unexpected Maven status %d:\n%s"
                                 % (completed.returncode, output))
        return output

    def package(self, expect):
        output = self.run()
        self.case.assertIn(expect, output)
        self.case.assertNotIn(REUSED if expect == REGENERATED else REGENERATED, output)
        self.assert_published()
        return output

    def metadata(self):
        return ((self.resource / "files").read_bytes(),
                (self.resource / "sha256").read_bytes())

    def assert_published(self):
        source_files, source_directories = tree(self.source)
        files, directories = tree(self.resource / "lib")
        self.case.assertEqual(files, source_files)
        self.case.assertEqual(directories, source_directories)
        self.case.assertEqual(sorted(p.name for p in self.resource.iterdir()),
                              ["files", "lib", "sha256"])
        listed, digest = self.metadata()
        self.case.assertTrue(listed.endswith(b"\n"))
        self.case.assertEqual(
            sorted(listed.decode("utf-8").splitlines()),
            sorted(PREFIX + "lib/" + relative + "=rw-r--r--" for relative in source_files))
        self.case.assertRegex(digest.decode("ascii"), r"\A[0-9a-f]{64}\n\Z")


class CoreResourcePackagingTests(unittest.TestCase):
    def test_initial_build_matches_previous_contract(self):
        fixture = Fixture(self, "previous-contract")
        fixture.package(REGENERATED)
        fixture.run("previous-contract")
        self.assertEqual(tree(fixture.resource / "lib"), tree(fixture.previous / "lib"))
        listed, digest = fixture.metadata()
        self.assertEqual(digest, (fixture.previous / "sha256").read_bytes())
        self.assertEqual(sorted(listed.splitlines()),
                         sorted((fixture.previous / "files").read_bytes().splitlines()))

    def test_unchanged_and_touched_sources_reuse_the_published_tree(self):
        fixture = Fixture(self, "unchanged")
        fixture.package(REGENERATED)
        published = timestamps(fixture.resource)
        metadata = fixture.metadata()
        output = fixture.package(REUSED)
        self.assertNotIn(FILES_PUBLISHED, output)
        self.assertNotIn(SHA256_PUBLISHED, output)
        self.assertEqual(timestamps(fixture.resource), published)
        for path in fixture.source.rglob("*"):
            os.utime(path, ns=(path.stat().st_atime_ns, path.stat().st_mtime_ns + 10**10))
        fixture.package(REUSED)
        self.assertEqual(timestamps(fixture.resource), published)
        self.assertEqual(fixture.metadata(), metadata)

    def test_source_changes_regenerate_the_tree_and_metadata(self):
        fixture = Fixture(self, "source-changes")
        fixture.package(REGENERATED)
        digests = [fixture.metadata()[1]]
        changes = (
            lambda: rewrite_preserving_size_and_time(fixture.source / "alpha.protos", b"omega\n"),
            lambda: (fixture.source / "nested/added.protos").write_bytes(b"added\n"),
            lambda: (fixture.source / "nested/deep/leaf.protos").unlink(),
            lambda: (fixture.source / "core.protos").rename(fixture.source / "renamed.protos"),
        )
        for change in changes:
            change()
            fixture.package(REGENERATED)
            digests.append(fixture.metadata()[1])
        self.assertEqual(len(set(digests)), len(digests))
        fresh = Fixture(self, "source-changes-fresh")
        shutil.rmtree(fresh.source)
        shutil.copytree(fixture.source, fresh.source)
        fresh.package(REGENERATED)
        self.assertEqual(fresh.metadata()[1], fixture.metadata()[1])

    def test_damaged_published_tree_is_regenerated(self):
        fixture = Fixture(self, "damaged-tree")
        fixture.package(REGENERATED)
        metadata = fixture.metadata()
        lib = fixture.resource / "lib"
        damages = (
            lambda: rewrite_preserving_size_and_time(lib / "alpha.protos", b"ALPHA\n"),
            lambda: (lib / "nested/module.protos").unlink(),
            lambda: (lib / "nested/residual.protos").write_bytes(b"residual\n"),
            lambda: (lib / "residual-directory").mkdir(),
            lambda: (fixture.resource / "residual").write_bytes(b"residual\n"),
            lambda: (fixture.resource / "residual-directory").mkdir(),
        )
        for damage in damages:
            damage()
            fixture.package(REGENERATED)
            self.assertEqual(fixture.metadata()[1], metadata[1])

    def test_published_empty_directory_replaced_by_file(self):
        fixture = Fixture(self, "directory-replaced-by-file")
        fixture.package(REGENERATED)

        published = fixture.resource / "lib/empty"
        published.rmdir()
        published.write_bytes(b"unexpected file")

        fixture.package(REGENERATED)
        self.assertTrue(published.is_dir())
        fixture.package(REUSED)

    def test_default_excluded_source_is_not_published(self):
        fixture = Fixture(self, "default-excluded-resource")
        fixture.package(REGENERATED)

        excluded_source = fixture.source / ".gitignore"
        excluded_target = fixture.resource / "lib/.gitignore"

        excluded_source.write_bytes(b"ignored\\n")
        excluded_target.write_bytes(b"ignored\\n")

        output = fixture.run()
        self.assertIn(REGENERATED, output)
        self.assertNotIn(REUSED, output)
        self.assertFalse(excluded_target.exists())

        excluded_source.unlink()
        fixture.assert_published()
        fixture.package(REUSED)

    def test_damaged_metadata_is_republished(self):
        fixture = Fixture(self, "damaged-metadata")
        fixture.package(REGENERATED)
        files, digest = fixture.metadata()
        lib = timestamps(fixture.resource / "lib")
        for name, message in (("files", FILES_PUBLISHED), ("sha256", SHA256_PUBLISHED)):
            for damage in (lambda p: p.write_bytes(b"corrupt\n"), lambda p: p.unlink()):
                damage(fixture.resource / name)
                output = fixture.package(REUSED)
                self.assertIn(message, output)
                self.assertEqual(fixture.metadata(), (files, digest))
                self.assertEqual(timestamps(fixture.resource / "lib"), lib)

    def test_missing_source_directory_fails_visibly(self):
        fixture = Fixture(self, "missing-source")
        shutil.rmtree(fixture.source)
        output = fixture.run(success=False)
        self.assertIn("Core resource source directory does not exist", output)
        self.assertFalse(fixture.resource.exists())


if __name__ == "__main__":
    unittest.main()
