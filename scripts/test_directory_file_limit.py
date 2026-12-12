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

"""Isolated synthetic-Git conformance tests for I103 and the prospective guard."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import directory_file_limit as guard  # noqa: E402

SCRIPTS = Path(__file__).resolve().parent
MAKEFILE = SCRIPTS.parent / "Makefile"


class DirectoryFileLimitTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.git("init", "-q")

    def git(self, *args, data=None):
        return subprocess.run(
            ["git", "-C", str(self.root), *args],
            input=data,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=True,
        ).stdout

    def create(self, directory, number, *, tracked=True):
        paths = []
        for index in range(number):
            relative = Path(directory) / f"file-{index:03}.txt"
            absolute = self.root / relative
            absolute.parent.mkdir(parents=True, exist_ok=True)
            absolute.write_text(str(index), encoding="utf-8")
            paths.append(relative.as_posix())
        if tracked and paths:
            self.git("add", "--", *paths)
        return paths

    def counts(self):
        return guard.inventory(self.root)

    def commit_fixture(self):
        self.git(
            "-c", "user.name=Test",
            "-c", "user.email=test@example.invalid",
            "-c", "commit.gpgsign=false",
            "commit", "-q", "-m", "Fixture baseline",
        )

    def prospective(self):
        return guard.inventory(self.root, prospective=True)

    def write(self, relative, text="new"):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def symlink(self, target, relative):
        try:
            os.symlink(target, self.root / relative)
        except (OSError, NotImplementedError) as exc:
            self.skipTest(f"symlink unsupported: {exc}")

    def staged(self):
        return set(self.git("ls-files", "--cached", "-z").split(b"\0"))

    def run_main(self, *args):
        output = io.StringIO()
        with redirect_stdout(output), redirect_stderr(io.StringIO()):
            status = guard.main([*args, "--repo", str(self.root)])
        return status, output.getvalue()

    def test_29_passes(self):
        self.create("domain", 29)
        self.assertEqual([], guard.violations(self.counts()))

    def test_30_passes(self):
        self.create("domain", 30)
        self.assertEqual([], guard.violations(self.counts()))

    def test_31_fails(self):
        self.create("domain", 31)
        self.assertEqual([("domain", 31)],
                         guard.violations(self.counts()))

    def test_parent_does_not_accumulate_descendants(self):
        self.create("parent", 30)
        self.create("parent/child", 31)
        counts = self.counts()
        self.assertEqual(30, counts["parent"])
        self.assertEqual(31, counts["parent/child"])
        self.assertEqual(
            [("parent/child", 31)], guard.violations(counts)
        )

    def test_parent_and_child_each_30_pass(self):
        self.create("parent", 30)
        self.create("parent/child", 30)
        self.assertEqual([], guard.violations(self.counts()))

    def test_parent_31_and_child_30_only_parent_fails(self):
        self.create("parent", 31)
        self.create("parent/child", 30)
        counts = self.counts()
        self.assertEqual(31, counts["parent"])
        self.assertEqual(30, counts["parent/child"])
        self.assertEqual([("parent", 31)], guard.violations(counts))

    def test_parent_29_and_child_30_both_pass(self):
        self.create("parent", 29)
        self.create("parent/child", 30)
        self.assertEqual([], guard.violations(self.counts()))

    def test_multiple_offenders_sorted_and_reported(self):
        self.create("zeta", 31)
        self.create("alpha", 32)
        counts = self.counts()
        self.assertEqual(
            [("alpha", 32), ("zeta", 31)],
            guard.violations(counts),
        )
        output = io.StringIO()
        with redirect_stdout(output):
            self.assertEqual(
                0, guard.main(["report", "--repo", str(self.root)])
            )
        lines = [
            line for line in output.getvalue().splitlines()
            if line.startswith("VIOLATION ")
        ]
        self.assertEqual(2, len(lines))
        self.assertIn("alpha", lines[0])
        self.assertIn("zeta", lines[1])
        self.assertIn("STATUS=VIOLATIONS", output.getvalue())
        with redirect_stdout(io.StringIO()):
            self.assertEqual(
                1, guard.main(["check", "--repo", str(self.root)])
            )

    def test_executable_is_regular(self):
        relative = Path("bin/run")
        target = self.root / relative
        target.parent.mkdir()
        target.write_text("hello\n", encoding="utf-8")
        target.chmod(0o755)
        self.git("add", "--", relative.as_posix())
        self.assertEqual(1, self.counts()["bin"])

    def test_symlink_does_not_count(self):
        self.create("domain", 30)
        link = self.root / "domain/link"
        try:
            os.symlink("file-000.txt", link)
        except (OSError, NotImplementedError) as exc:
            self.skipTest(f"symlink unsupported: {exc}")
        self.git("add", "--", "domain/link")
        self.assertEqual(30, self.counts()["domain"])

    def test_untracked_does_not_count(self):
        self.create("domain", 30)
        untracked = self.root / "domain/untracked.txt"
        untracked.write_text("new", encoding="utf-8")
        self.assertEqual(30, self.counts()["domain"])

    def test_upstream_exemption_is_exact(self):
        parent = (
            "protos/tests/conformance/library/toml/official"
        )
        self.create(parent + "/upstream/v2.2.0/fixtures", 31)
        self.create(parent + "/suite", 31)
        counts = self.counts()
        self.assertNotIn(
            parent + "/upstream/v2.2.0/fixtures", counts
        )
        self.assertEqual(
            [(parent + "/suite", 31)],
            guard.violations(counts),
        )

    def test_pending_changelog_fragment_exemption_is_exact(self):
        self.create("changelog/pending", 31)
        self.create("spec/changelog/pending", 31)
        self.create("changelog/pending/nested", 31)
        self.create("changelog", 31)
        counts = self.counts()
        self.assertNotIn("changelog/pending", counts)
        self.assertNotIn("spec/changelog/pending", counts)
        self.assertEqual(
            [("changelog", 31), ("changelog/pending/nested", 31)],
            guard.violations(counts),
        )

    def test_unusual_tracked_filename(self):
        relative = "spaces/a file with space\nand newline.txt"
        path = self.root / relative
        path.parent.mkdir(parents=True)
        path.write_text("ok", encoding="utf-8")
        self.git("add", "--", relative)
        self.assertEqual(1, self.counts()["spaces"])

    def test_unmerged_index_rejected(self):
        sha = self.git(
            "hash-object", "-w", "--stdin", data=b"conflict\n"
        ).decode("ascii").strip()
        records = (
            f"100644 {sha} 1\tconflict.txt\n"
            f"100644 {sha} 2\tconflict.txt\n"
        ).encode("ascii")
        self.git("update-index", "--index-info", data=records)
        with self.assertRaises(guard.InventoryError):
            self.counts()

    def test_git_failure_rejected(self):
        with self.assertRaises(guard.InventoryError):
            guard.inventory(self.root / "not-a-repository")

    def test_malformed_metadata_rejected(self):
        with self.assertRaises(guard.InventoryError):
            guard.parse_index(b"100644 invalid 0\tbad.txt\0")

    def test_unknown_mode_rejected(self):
        record = b"100600 " + b"a" * 40 + b" 0\tbad.txt\0"
        with self.assertRaises(guard.InventoryError):
            guard.parse_index(record)

    # Prospective inventory: boundary and reproduction.

    def test_prospective_29_indexed_plus_one_new_passes(self):
        self.create("domain", 29)
        self.write("domain/new.txt")
        self.assertEqual(29, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])
        self.assertEqual([], guard.violations(self.prospective()))

    def test_prospective_detects_unstaged_31st_file(self):
        self.create("domain", 30)
        self.write("domain/new.txt")
        self.assertEqual(30, self.counts()["domain"])
        self.assertEqual(31, self.prospective()["domain"])
        self.assertEqual(0, self.run_main("check")[0])
        self.assertEqual(1, self.run_main("check", "--prospective")[0])
        self.git("add", "--", "domain/new.txt")
        self.assertEqual(1, self.run_main("check")[0])
        self.assertEqual(31, self.counts()["domain"])
        self.assertEqual(31, self.prospective()["domain"])

    def test_31_indexed_still_fails_canonical(self):
        self.create("domain", 31)
        self.assertEqual(1, self.run_main("check")[0])
        self.assertEqual(1, self.run_main("check", "--prospective")[0])

    def test_clean_checkout_inventories_are_equal(self):
        self.create("domain", 30)
        self.create("domain/child", 5)
        self.create(".", 3)
        self.commit_fixture()
        self.assertEqual(self.counts(), self.prospective())

    def test_empty_repository(self):
        self.assertEqual({}, self.counts())
        self.assertEqual({}, self.prospective())
        self.assertEqual(0, self.run_main("check", "--prospective")[0])

    # Staging, deletion and rename.

    def test_staged_new_files_count_once(self):
        self.create("domain", 3)
        self.write("domain/new.txt")
        self.git("add", "--", "domain/new.txt")
        self.assertEqual(4, self.counts()["domain"])
        self.assertEqual(4, self.prospective()["domain"])

    def test_mixed_staged_and_unstaged_additions(self):
        self.create("domain", 28)
        self.write("domain/staged.txt")
        self.git("add", "--", "domain/staged.txt")
        self.write("domain/unstaged-1.txt")
        self.write("domain/unstaged-2.txt")
        self.assertEqual(29, self.counts()["domain"])
        self.assertEqual(31, self.prospective()["domain"])

    def test_unstaged_modification_does_not_change_counts(self):
        self.create("domain", 30)
        self.write("domain/file-000.txt", "changed")
        self.assertEqual(self.counts(), self.prospective())

    def test_unstaged_deletion(self):
        self.create("domain", 31)
        (self.root / "domain/file-000.txt").unlink()
        self.assertEqual(31, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])

    def test_staged_deletion(self):
        self.create("domain", 31)
        self.commit_fixture()
        self.git("rm", "-q", "--", "domain/file-000.txt")
        self.assertEqual(30, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])

    def test_unstaged_rename_within_directory_at_30(self):
        self.create("domain", 30)
        os.rename(self.root / "domain/file-000.txt",
                  self.root / "domain/renamed.txt")
        self.assertEqual(30, self.prospective()["domain"])

    def test_unstaged_rename_between_directories(self):
        self.create("source", 30)
        self.create("target", 30)
        os.rename(self.root / "source/file-000.txt",
                  self.root / "target/moved.txt")
        counts = self.prospective()
        self.assertEqual(29, counts["source"])
        self.assertEqual(31, counts["target"])

    def test_staged_rename_within_directory(self):
        self.create("domain", 30)
        self.commit_fixture()
        self.git("mv", "domain/file-000.txt", "domain/renamed.txt")
        self.assertEqual(30, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])

    def test_staged_rename_between_directories(self):
        self.create("source", 30)
        self.create("target", 30)
        self.commit_fixture()
        self.git("mv", "source/file-000.txt", "target/moved.txt")
        for counts in (self.counts(), self.prospective()):
            self.assertEqual(29, counts["source"])
            self.assertEqual(31, counts["target"])

    def test_deletion_plus_replacement_at_boundary(self):
        self.create("domain", 30)
        (self.root / "domain/file-000.txt").unlink()
        self.write("domain/replacement.txt")
        self.assertEqual(30, self.prospective()["domain"])
        self.write("domain/extra.txt")
        self.assertEqual(31, self.prospective()["domain"])

    def test_staged_deletion_recreated_untracked_counts_once(self):
        self.create("domain", 30)
        self.commit_fixture()
        self.git("rm", "-q", "--", "domain/file-000.txt")
        self.write("domain/file-000.txt", "recreated")
        self.assertEqual(29, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])

    def test_moving_untracked_file_between_directories(self):
        self.create("first", 30)
        self.create("second", 30)
        self.write("first/new.txt")
        self.assertEqual(31, self.prospective()["first"])
        self.assertEqual(30, self.prospective()["second"])
        os.rename(self.root / "first/new.txt",
                  self.root / "second/new.txt")
        self.assertEqual(30, self.prospective()["first"])
        self.assertEqual(31, self.prospective()["second"])

    # Ignore handling.

    def test_ignored_build_artifacts_do_not_count(self):
        self.create("domain", 30)
        self.write(".gitignore", "target/\n*.class\n")
        self.git("add", "--", ".gitignore")
        self.write("domain/Generated.class")
        self.write("domain/target/output.jar")
        counts = self.prospective()
        self.assertEqual(30, counts["domain"])
        self.assertNotIn("domain/target", counts)

    def test_nested_gitignore_respected(self):
        self.create("domain", 30)
        self.write("domain/.gitignore", "*.out\n")
        self.git("add", "--", "domain/.gitignore")
        self.write("domain/result.out")
        self.write("other/result.out")
        counts = self.prospective()
        self.assertEqual(31, counts["domain"])
        self.assertEqual(1, counts["other"])

    def test_repository_exclude_respected(self):
        self.create("domain", 30)
        exclude = self.root / ".git/info/exclude"
        exclude.parent.mkdir(parents=True, exist_ok=True)
        exclude.write_text("local-*\n", encoding="utf-8")
        self.write("domain/local-notes.txt")
        self.assertEqual(30, self.prospective()["domain"])

    def test_tracked_file_matched_by_ignore_still_counts(self):
        self.create("domain", 31)
        self.write("domain/.gitignore", "*.txt\n")
        self.git("add", "--", "domain/.gitignore")
        self.assertEqual(32, self.counts()["domain"])
        self.assertEqual(32, self.prospective()["domain"])

    def test_no_extension_heuristics(self):
        for name in ("a.class", "b.log", "c.tmp", "d.bak", "e"):
            self.write("domain/" + name)
        self.assertEqual(5, self.prospective()["domain"])

    # File types and paths.

    def test_untracked_executable_counts(self):
        path = self.write("bin/run", "#!/bin/sh\n")
        path.chmod(0o755)
        self.assertEqual(1, self.prospective()["bin"])

    def test_untracked_symlinks_do_not_count(self):
        self.create("domain", 30)
        self.symlink("file-000.txt", "domain/link")
        self.symlink("missing.txt", "domain/dangling")
        self.assertEqual(30, self.prospective()["domain"])

    def test_tracked_regular_replaced_by_symlink(self):
        self.create("domain", 31)
        (self.root / "domain/file-000.txt").unlink()
        self.symlink("file-001.txt", "domain/file-000.txt")
        self.assertEqual(31, self.counts()["domain"])
        self.assertEqual(30, self.prospective()["domain"])

    def test_tracked_symlink_replaced_by_regular(self):
        self.create("domain", 30)
        self.symlink("file-000.txt", "domain/link")
        self.git("add", "--", "domain/link")
        (self.root / "domain/link").unlink()
        self.write("domain/link", "regular")
        self.assertEqual(30, self.counts()["domain"])
        self.assertEqual(31, self.prospective()["domain"])

    def test_gitlinks_and_embedded_repositories_do_not_count(self):
        self.create("domain", 30)
        for name in ("tracked", "untracked"):
            nested = self.root / "domain" / name
            nested.mkdir()
            subprocess.run(
                ["git", "-C", str(nested), "init", "-q"], check=True
            )
            (nested / "inner.txt").write_text("x", encoding="utf-8")
            subprocess.run(
                ["git", "-C", str(nested),
                 "-c", "user.name=Test",
                 "-c", "user.email=test@example.invalid",
                 "add", "inner.txt"], check=True,
            )
            subprocess.run(
                ["git", "-C", str(nested),
                 "-c", "user.name=Test",
                 "-c", "user.email=test@example.invalid",
                 "-c", "commit.gpgsign=false",
                 "commit", "-q", "-m", "init"], check=True,
            )
        self.git("-c", "advice.addEmbeddedRepo=false",
                 "add", "--", "domain/tracked")
        for counts in (self.counts(), self.prospective()):
            self.assertEqual(30, counts["domain"])
            self.assertNotIn("domain/tracked", counts)
            self.assertNotIn("domain/untracked", counts)

    def test_nonregular_entries_do_not_count(self):
        if not hasattr(os, "mkfifo"):
            self.skipTest("mkfifo unsupported")
        self.create("domain", 30)
        os.mkfifo(self.root / "domain/pipe")
        (self.root / "domain/empty-directory").mkdir()
        self.assertEqual(30, self.prospective()["domain"])

    def test_unusual_untracked_filenames(self):
        for name in ("a file with space", "tab\tname",
                     "new\nline", "trailing "):
            self.write("odd/" + name)
        self.assertEqual(4, self.prospective()["odd"])

    def test_prospective_root_counting(self):
        self.create(".", 2)
        self.write("root-new.txt")
        self.assertEqual(2, self.counts()["."])
        self.assertEqual(3, self.prospective()["."])

    def test_prospective_parent_and_child_are_independent(self):
        self.create("parent", 30)
        self.create("parent/child", 30)
        self.write("parent/child/new.txt")
        counts = self.prospective()
        self.assertEqual(30, counts["parent"])
        self.assertEqual(31, counts["parent/child"])
        self.assertEqual([("parent/child", 31)],
                         guard.violations(counts))

    def test_prospective_from_subdirectory_uses_top_level(self):
        self.create("domain", 30)
        self.write("domain/new.txt")
        counts = guard.inventory(self.root / "domain", prospective=True)
        self.assertEqual(31, counts["domain"])

    def test_skip_worktree_absence_is_not_deletion(self):
        self.create("domain", 31)
        try:
            self.git("update-index", "--skip-worktree",
                     "--", "domain/file-000.txt")
        except subprocess.CalledProcessError as exc:
            self.skipTest(f"skip-worktree unsupported: {exc}")
        (self.root / "domain/file-000.txt").unlink()
        self.assertEqual(31, self.counts()["domain"])
        self.assertEqual(31, self.prospective()["domain"])

    # Exemptions in both inventories.

    def test_prospective_exemptions_are_exact(self):
        toml = "protos/tests/conformance/library/toml/official"
        self.create(toml + "/upstream/v2.2.0/fixtures", 30)
        self.create(toml + "/suite", 30)
        self.create("changelog/pending", 30)
        self.create("spec/changelog/pending", 30)
        self.create("changelog/pending/nested", 30)
        self.create("changelog/pending-similar", 30)
        self.create("other/changelog/pending", 30)
        for directory in (
            toml + "/upstream/v2.2.0/fixtures", toml + "/suite",
            "changelog/pending", "spec/changelog/pending",
            "changelog/pending/nested", "changelog/pending-similar",
            "other/changelog/pending",
        ):
            self.write(directory + "/untracked.txt")
        expected = [
            ("changelog/pending-similar", 31),
            ("changelog/pending/nested", 31),
            ("other/changelog/pending", 31),
            (toml + "/suite", 31),
        ]
        counts = self.prospective()
        self.assertNotIn(toml + "/upstream/v2.2.0/fixtures", counts)
        self.assertNotIn("changelog/pending", counts)
        self.assertNotIn("spec/changelog/pending", counts)
        self.assertEqual(expected, guard.violations(counts))
        self.assertEqual([], guard.violations(self.counts()))
        self.git("add", "-A")
        self.assertEqual(expected, guard.violations(self.counts()))

    # Error handling.

    def test_prospective_git_failure_rejected(self):
        with self.assertRaises(guard.InventoryError):
            guard.inventory(self.root / "not-a-repository",
                            prospective=True)

    def test_prospective_unmerged_index_rejected(self):
        sha = self.git(
            "hash-object", "-w", "--stdin", data=b"conflict\n"
        ).decode("ascii").strip()
        records = (
            f"100644 {sha} 1\tconflict.txt\n"
            f"100644 {sha} 2\tconflict.txt\n"
        ).encode("ascii")
        self.git("update-index", "--index-info", data=records)
        with self.assertRaises(guard.InventoryError):
            self.prospective()

    def test_prospective_invalid_index_rejected(self):
        bad = b"100644 invalid 0\tbad.txt\0"
        with mock.patch.object(guard, "_git", side_effect=[
            str(self.root).encode() + b"\n", bad,
        ]):
            with self.assertRaises(guard.InventoryError):
                self.prospective()

    def test_malformed_raw_diff_rejected(self):
        sha = "a" * 40
        zero = "0" * 40
        modes = {b"a.txt": "100644"}
        malformed = [
            b"not-metadata\0a.txt\0",
            f":100644 000000 {sha} {zero} D\0".encode(),
            f":100644 000000 {sha} {zero} D\0a.txt".encode(),
            f":100644 000000 {sha} D\0a.txt\0".encode(),
            f":100644 000000 {sha} bad D\0a.txt\0".encode(),
            f":100644 100644 {sha} {zero} D\0a.txt\0".encode(),
            f":100644 100644 {sha} {zero} T\0a.txt\0".encode(),
            f":100644 040000 {sha} {zero} T\0a.txt\0".encode(),
            f":100644 100644 {sha} {zero} M\0a.txt\0".encode(),
            f":100755 000000 {sha} {zero} D\0a.txt\0".encode(),
            f":100644 000000 {sha} {zero} D\0missing.txt\0".encode(),
            f":100644 000000 {sha} {zero} D\0../a.txt\0".encode(),
            "not bytes",
        ]
        for data in malformed:
            with self.subTest(data=data):
                with self.assertRaises(guard.InventoryError):
                    guard._apply_worktree_changes(dict(modes), data)

    def test_well_formed_raw_diff_applied(self):
        sha = "a" * 40
        zero = "0" * 40
        modes = {b"a.txt": "100644", b"b": "120000", b"c": "100644"}
        guard._apply_worktree_changes(modes, (
            f":100644 000000 {sha} {zero} D\0a.txt\0"
            f":120000 100644 {sha} {zero} T\0b\0"
            f":100644 120000 {sha} {zero} T\0c\0"
        ).encode())
        self.assertEqual({b"b": "100644", b"c": "120000"}, modes)

    def test_malformed_untracked_records_rejected(self):
        for data in (b"unterminated", b"\0", b"a\0\0", b"/abs\0",
                     b"a/../b\0", b"a//b\0", b"./a\0", b"//\0"):
            with self.subTest(data=data):
                with self.assertRaises(guard.InventoryError):
                    guard._add_untracked({}, self.root, data)

    def test_untracked_path_already_indexed_rejected(self):
        self.write("a.txt")
        with self.assertRaises(guard.InventoryError):
            guard._add_untracked({b"a.txt": "100644"}, self.root,
                                 b"a.txt\0")

    def test_untracked_inspection_failure_rejected(self):
        self.write("domain/new.txt")
        with mock.patch.object(
            guard.os, "lstat", side_effect=PermissionError("denied")
        ):
            with self.assertRaises(guard.InventoryError):
                self.prospective()

    def test_vanished_untracked_candidate_rejected(self):
        with self.assertRaises(guard.InventoryError):
            guard._add_untracked({}, self.root, b"vanished.txt\0")

    def test_cli_inventory_error_exit_status(self):
        missing = str(self.root / "not-a-repository")
        for args in (["check"], ["report"], ["check", "--prospective"],
                     ["report", "--prospective"]):
            with self.subTest(args=args):
                error = io.StringIO()
                with redirect_stdout(io.StringIO()), \
                        redirect_stderr(error):
                    status = guard.main([*args, "--repo", missing])
                self.assertEqual(2, status)
                self.assertIn("DIRECTORY_FILE_LIMIT_ERROR",
                              error.getvalue())

    # Output compatibility.

    def test_canonical_report_fields_unchanged(self):
        self.create("domain", 2)
        self.write("domain/new.txt")
        status, output = self.run_main("report")
        self.assertEqual(0, status)
        self.assertEqual([
            "DIRECT_FILE_LIMIT=30",
            "APPLICABLE_DIRECTORIES=1",
            "TRACKED_REGULAR_FILES=2",
            "VIOLATING_DIRECTORIES=0",
            "STATUS=PASS",
        ], output.splitlines())

    def test_prospective_report_identifies_inventory(self):
        self.create("domain", 2)
        self.write("domain/new.txt")
        status, output = self.run_main("report", "--prospective")
        self.assertEqual(0, status)
        self.assertEqual([
            "INVENTORY=PROSPECTIVE",
            "DIRECT_FILE_LIMIT=30",
            "APPLICABLE_DIRECTORIES=1",
            "PROSPECTIVE_REGULAR_FILES=3",
            "VIOLATING_DIRECTORIES=0",
            "STATUS=PASS",
        ], output.splitlines())
        self.assertNotIn("TRACKED_REGULAR_FILES", output)

    def test_prospective_violations_ordered_and_statuses(self):
        self.create("zeta", 30)
        self.create("alpha", 30)
        self.create("Beta", 30)
        for directory in ("zeta", "alpha", "Beta"):
            self.write(directory + "/new.txt")
        self.write("alpha/new\tname.txt")
        status, output = self.run_main("report", "--prospective")
        self.assertEqual(0, status)
        lines = [line for line in output.splitlines()
                 if line.startswith("VIOLATION ")]
        self.assertEqual([
            'VIOLATION count=31 directory="Beta"',
            'VIOLATION count=32 directory="alpha"',
            'VIOLATION count=31 directory="zeta"',
        ], lines)
        self.assertIn("STATUS=VIOLATIONS", output)
        self.assertEqual(1, self.run_main("check", "--prospective")[0])

    def test_prospective_escapes_violation_paths(self):
        self.create("odd\tdir", 30)
        self.write("odd\tdir/new.txt")
        _, output = self.run_main("report", "--prospective")
        self.assertIn('VIOLATION count=31 directory="odd\\tdir"', output)

    # Read-only behavior.

    def test_prospective_inventory_never_modifies_index(self):
        self.create("domain", 30)
        self.create("other", 3)
        self.write("domain/new.txt")
        self.write("other/new.txt")
        (self.root / "other/file-000.txt").unlink()
        self.write("domain/file-001.txt", "modified")
        index = self.root / ".git/index"
        before = index.read_bytes()
        staged = self.staged()
        self.prospective()
        self.run_main("check", "--prospective")
        self.run_main("report", "--prospective")
        self.assertEqual(before, index.read_bytes())
        self.assertEqual(staged, self.staged())
        self.assertTrue((self.root / "domain/new.txt").exists())
        self.assertFalse((self.root / "other/file-000.txt").exists())

    # Actual Makefile integration.

    def make(self, *args):
        if shutil.which("make") is None:
            self.skipTest("make unavailable")
        scripts = self.root / "scripts"
        if not scripts.exists():
            scripts.mkdir()
            shutil.copy2(SCRIPTS / "directory_file_limit.py", scripts)
            exclude = self.root / ".git/info/exclude"
            exclude.parent.mkdir(parents=True, exist_ok=True)
            with exclude.open("a", encoding="utf-8") as stream:
                stream.write("/scripts/\n")
        return subprocess.run(
            ["make", "--no-print-directory", "-f", str(MAKEFILE),
             "-C", str(self.root), f"PYTHON={sys.executable}", *args],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            check=False,
        )

    def prerequisites(self, target):
        database = self.make("-p", "-q", "directory-file-report")
        text = database.stdout.decode("utf-8", "replace")
        match = re.search(
            rf"^{re.escape(target)}:(?: (.*))?$", text, re.MULTILINE
        )
        self.assertIsNotNone(match, target)
        return (match.group(1) or "").split()

    def test_make_guards_on_unstaged_31st_file(self):
        self.create("domain", 30)
        self.write("domain/new.txt")
        self.assertEqual(0, self.make("directory-file-check").returncode)
        self.assertEqual(
            0, self.make("check-directory-file-limit").returncode
        )
        for target in (
            "directory-file-prospective-check",
            "check-prospective-directory-file-limit",
        ):
            with self.subTest(target=target):
                result = self.make(target)
                self.assertNotEqual(0, result.returncode)
                self.assertIn(b"INVENTORY=PROSPECTIVE", result.stdout)
                self.assertIn(
                    b'VIOLATION count=31 directory="domain"',
                    result.stdout,
                )
                self.assertIn(b"STATUS=VIOLATIONS", result.stdout)
                self.assertNotIn(
                    b"DIRECTORY_FILE_LIMIT_ERROR", result.stderr
                )
        report = self.make("directory-file-prospective-report")
        self.assertEqual(0, report.returncode)
        self.assertIn(b"INVENTORY=PROSPECTIVE", report.stdout)
        self.git("add", "--", "domain/new.txt")
        result = self.make("directory-file-check")
        self.assertNotEqual(0, result.returncode)
        self.assertIn(
            b'VIOLATION count=31 directory="domain"',
            result.stdout,
        )
        self.assertIn(b"STATUS=VIOLATIONS", result.stdout)
        self.assertNotIn(b"INVENTORY=PROSPECTIVE", result.stdout)
        self.assertNotIn(b"DIRECTORY_FILE_LIMIT_ERROR", result.stderr)

    def test_make_check_graphs_select_expected_guards(self):
        check = self.prerequisites("check")
        static = self.prerequisites("check-static")
        self.assertIn("check-prospective-directory-file-limit", check)
        self.assertNotIn("check-directory-file-limit", check)
        self.assertIn("check-directory-file-limit", static)
        self.assertNotIn("check-prospective-directory-file-limit", static)
        self.assertEqual(
            ["directory-file-prospective-check"],
            self.prerequisites("check-prospective-directory-file-limit"),
        )
        self.assertEqual(
            ["directory-file-check"],
            self.prerequisites("check-directory-file-limit"),
        )


if __name__ == "__main__":
    unittest.main(verbosity=2)
