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

"""Integration-metadata finalization over disposable local Git fixtures."""

import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "merge_metadata"))
import finalize  # noqa: E402

POM = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <groupId>com.guillermomolina</groupId>
    <artifactId>protos</artifactId>
    <version>%s</version>
    <dependencies>
        <dependency>
            <artifactId>other</artifactId>
            <version>1.86</version>
        </dependency>
    </dependencies>
</project>
"""


def implementation_changelog(newest="0.4.287"):
    old = finalize.INTRODUCTION_MIGRATIONS[finalize.IMPLEMENTATION_CHANGELOG][0]
    return ("# Protos Implementation Changelog\n\n" + old
            + "\nHistorical implementation changelogs:\n\n"
              "- [0.3.x](changelog/CHANGELOG-0.3.md)\n"
            + "\n## %s\n\n- Historical entry.\n\n## 0.4.286\n\n- Older entry.\n" % newest)


ARCHIVE_INDEX = ("## Historical specification changelog\n\n"
                 "- [0.1.300–0.1.399](changelog/PROTOS_SPEC_CHANGELOG-0.1.300-0.1.399.md)\n\n")


def revision_section(patch):
    """A compact generated historical revision section."""
    return "## [0.1.%03d] - 2026-01-01\n\n### D%d — Revision %d\n\n- Entry %d.\n\n" % (
        patch, patch, patch, patch)


def specification_changelog(revisions=None, skip=(), duplicate=()):
    old = finalize.INTRODUCTION_MIGRATIONS[finalize.SPECIFICATION_CHANGELOG][0]
    text = ("# Protos Language Specification Changelog\n\n" + old
            + "Normative documents are authoritative.\n\n")
    if revisions is None:
        return text + "## [0.1.527] - 2026-12-13\n\n- Historical revision.\n"
    low, high = revisions
    sections = "".join(revision_section(p) * (2 if p in duplicate else 1)
                       for p in range(high, low - 1, -1) if p not in skip)
    return text + ARCHIVE_INDEX + sections.rstrip("\n") + "\n"


class Repository:
    """A disposable Git repository under repository-owned target storage."""

    def __init__(self, test, version="0.4.288-SNAPSHOT", newest="0.4.287",
                 spec_revisions=None, **spec_options):
        storage = ROOT / "target" / "merge-metadata-tests"
        storage.mkdir(parents=True, exist_ok=True)
        self._directory = tempfile.TemporaryDirectory(dir=storage)
        test.addCleanup(self._directory.cleanup)
        self.root = Path(self._directory.name)
        self.clock = 1765700000
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "commit.gpgsign", "false")
        self.write("pom.xml", POM % version)
        self.write("CHANGELOG.md", implementation_changelog(newest))
        self.write("spec/PROTOS_SPEC_CHANGELOG.md",
                   specification_changelog(spec_revisions, **spec_options))
        if spec_revisions is not None:
            self.write("spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.300-0.1.399.md",
                       "# Archived 0.1.300–0.1.399\n")
        self.write("changelog/CHANGELOG-0.3.md", "# Archived 0.3\n")
        self.write("changelog/pending/README.md", "Implementation fragments.\n")
        self.write("spec/changelog/pending/README.md", "Specification fragments.\n")
        self.write(finalize.SERIES_APPROVAL, "0.5.0\n")
        self.write("src/code.txt", "code\n")
        self.base = self.commit("Initial")

    def git(self, *args):
        env = dict(os.environ, GIT_COMMITTER_DATE="%d +0000" % self.clock,
                   GIT_AUTHOR_DATE="%d +0000" % self.clock)
        return subprocess.run(["git", *args], cwd=self.root, env=env, check=True,
                              capture_output=True, text=True).stdout.strip()

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")

    def remove(self, path):
        (self.root / path).unlink()

    def commit(self, message):
        self.clock += 60
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")

    def checkout(self, revision):
        self.git("checkout", "-q", "--detach", revision)

    def substantive(self, name="feature", fragment=True, spec=False):
        self.write("src/%s.txt" % name, name + "\n")
        if fragment:
            self.write("changelog/pending/%s.md" % name, "- Add %s.\n" % name)
        if spec:
            self.write("spec/changelog/pending/%s.md" % name, "- Specify %s.\n" % name)
        return self.commit("Substantive " + name)

    def series(self, request="0.5.0\n", name="series"):
        """A substantive change that also asks to open a minor series."""
        self.write(finalize.SERIES_REQUEST, request)
        return self.substantive(name)

    def finalize(self, base, head):
        self.checkout(head)
        finalize.apply(self.root, base, head)
        return self.commit("Finalize")

    def candidate(self, base, head):
        tree = self.git("rev-parse", head + "^{tree}")
        return self.git("commit-tree", tree, "-p", base, "-p", head, "-m", "Merge")

    def text(self, revision, path):
        return self.git("show", "%s:%s" % (revision, path))


class MetadataTests(unittest.TestCase):
    def setUp(self):
        self.repo = Repository(self)

    def rejected(self, function, *args, contains=""):
        with self.assertRaises(finalize.FinalizationError) as raised:
            function(self.repo.root, *args)
        self.assertIn(contains, str(raised.exception))

    def test_single_increment_preserves_unrelated_pom_bytes(self):
        base = self.repo.base
        self.repo.write("pom.xml", (POM % "0.4.288-SNAPSHOT").replace("1.86", "1.87"))
        head = self.repo.substantive()
        change = finalize.calculate(self.repo.root, base, head)
        self.assertEqual("0.4.289-SNAPSHOT", change.version)
        self.assertEqual((POM % "0.4.289-SNAPSHOT").replace("1.86", "1.87").encode(),
                         change.files["pom.xml"])
        self.assertEqual(("changelog/pending/feature.md",), change.deletions)
        self.assertIsNone(change.specification_revision)

    def test_migration_lag_history_and_introductions(self):
        head = self.repo.substantive()
        change = finalize.calculate(self.repo.root, self.repo.base, head)
        changelog = change.files["CHANGELOG.md"].decode()
        self.assertIn("## 0.4.289\n\n- Add feature.\n\n## 0.4.287\n\n- Historical entry.", changelog)
        self.assertNotIn("## 0.4.288", changelog)
        self.assertIn("Since GITHUB034", changelog)
        self.assertNotIn("Since GITHUB028", changelog)
        # The specification introduction migrates without a new revision.
        spec = change.files["spec/PROTOS_SPEC_CHANGELOG.md"].decode()
        self.assertIn("Since GITHUB034", spec)
        self.assertNotIn("## [0.1.528]", spec)

    def test_multi_commit_documentation_only_pr(self):
        self.repo.write("docs/guide.md", "Guide.\n")
        self.repo.commit("Docs one")
        self.repo.write("changelog/pending/docs.md", "- Document the guide.\n")
        head = self.repo.commit("Docs two")
        change = finalize.calculate(self.repo.root, self.repo.base, head)
        self.assertEqual(("changelog/pending/docs.md",), change.deletions)

    def test_specification_revision_is_independent_and_dated_by_committer(self):
        head = self.repo.substantive(spec=True)
        change = finalize.calculate(self.repo.root, self.repo.base, head)
        self.assertEqual("0.1.528", change.specification_revision)
        date = finalize.committer_date(self.repo.root, head)
        self.assertIn("## [0.1.528] - %s\n\n- Specify feature.\n" % date,
                      change.files["spec/PROTOS_SPEC_CHANGELOG.md"].decode())
        self.assertEqual(change, finalize.calculate(self.repo.root, self.repo.base, head))

    def test_specification_only_pr_still_requires_implementation_fragment(self):
        self.repo.write("spec/changelog/pending/only.md", "- Specify.\n")
        head = self.repo.commit("Spec only")
        self.rejected(finalize.calculate, self.repo.base, head, contains="no implementation")
        self.repo.write("changelog/pending/only.md", "- Record the specification change.\n")
        head = self.repo.commit("Fragment")
        change = finalize.calculate(self.repo.root, self.repo.base, head)
        self.assertEqual("0.1.528", change.specification_revision)

    def test_inherited_pending_fragments_are_consolidated(self):
        self.repo.write("changelog/pending/a-inherited.md", "- Inherited.\n")
        base = self.repo.commit("Inherited")
        head = self.repo.substantive()
        change = finalize.calculate(self.repo.root, base, head)
        self.assertIn("- Inherited.\n\n- Add feature.\n", change.files["CHANGELOG.md"].decode())
        self.repo.checkout(base)
        self.repo.write("changelog/pending/a-inherited.md", "- Altered.\n")
        self.repo.write("changelog/pending/new.md", "- New.\n")
        altered = self.repo.commit("Alter inherited")
        self.rejected(finalize.calculate, base, altered, contains="inherited")

    def test_missing_and_invalid_fragments(self):
        head = self.repo.substantive(fragment=False)
        self.rejected(finalize.calculate, self.repo.base, head, contains="no implementation")
        for path, text in (("changelog/pending/bad.md", "## 1.0\n"),
                           ("changelog/pending/empty.md", "  \n"),
                           ("changelog/pending/bad.txt", "- Text.\n"),
                           ("changelog/pending/nested/x.md", "- Nested.\n")):
            with self.subTest(path=path):
                self.repo.checkout(self.repo.base)
                self.repo.write("changelog/pending/ok.md", "- Fine.\n")
                self.repo.write(path, text)
                self.rejected(finalize.calculate, self.repo.base, self.repo.commit("bad"))
        self.repo.checkout(self.repo.base)
        os.symlink("README.md", self.repo.root / "changelog/pending/link.md")
        self.rejected(finalize.calculate, self.repo.base, self.repo.commit("link"),
                      contains="regular file")

    def test_direct_changelog_and_version_edits(self):
        self.repo.write("CHANGELOG.md", implementation_changelog() + "edited\n")
        head = self.repo.substantive()
        self.rejected(finalize.calculate, self.repo.base, head, contains="edited directly")
        self.repo.checkout(self.repo.base)
        self.repo.write("pom.xml", POM % "0.4.290-SNAPSHOT")
        head = self.repo.substantive("skip")
        self.rejected(finalize.calculate, self.repo.base, head, contains="differs from base")

    def test_duplicate_section_and_ambiguous_version(self):
        repo = Repository(self, newest="0.4.289")
        head = repo.substantive()
        with self.assertRaises(finalize.FinalizationError):
            finalize.calculate(repo.root, repo.base, head)
        repo.checkout(repo.base)
        repo.write("pom.xml", (POM % "0.4.288-SNAPSHOT").replace(
            "</project>", "<x><artifactId>protos</artifactId><version>9</version></x></project>"))
        repo_base = repo.commit("ambiguous")
        with self.assertRaises(finalize.FinalizationError):
            finalize.calculate(repo.root, repo_base, repo.substantive("again"))

    def test_stale_base(self):
        head = self.repo.substantive()
        self.repo.checkout(self.repo.base)
        moved = self.repo.substantive("other")
        self.rejected(finalize.calculate, moved, head, contains="not an ancestor")

    def test_apply_verify_and_idempotence(self):
        head = self.repo.substantive(spec=True)
        self.repo.checkout(head)
        report = finalize.apply(self.repo.root, self.repo.base, head)
        self.assertIn("VERSION=0.4.289-SNAPSHOT", report)
        self.assertIn("ALREADY_APPLIED", finalize.apply(self.repo.root, self.repo.base, head))
        self.assertTrue((self.repo.root / "changelog/pending/README.md").exists())
        finalized = self.repo.commit("Finalize")
        self.assertIn("ALREADY_FINALIZED",
                      finalize.apply(self.repo.root, self.repo.base, head))
        candidate = self.repo.candidate(self.repo.base, finalized)
        verified = finalize.verify_pr(self.repo.root, self.repo.base, finalized, candidate)
        self.assertEqual("0.4.289-SNAPSHOT", verified.version)

    def test_apply_preserves_unrelated_and_rejects_owned_modifications(self):
        head = self.repo.substantive()
        self.repo.checkout(head)
        self.repo.write("src/code.txt", "local work\n")
        self.repo.write("CHANGELOG.md", "local\n")
        self.rejected(finalize.apply, self.repo.base, head, contains="local modifications")
        self.repo.git("checkout", "--", "CHANGELOG.md")
        self.repo.write("changelog/pending/untracked.md", "- Untracked.\n")
        self.rejected(finalize.apply, self.repo.base, head, contains="untracked")
        self.repo.remove("changelog/pending/untracked.md")
        finalize.apply(self.repo.root, self.repo.base, head)
        self.assertEqual("local work\n", (self.repo.root / "src/code.txt").read_text())
        self.rejected(finalize.apply, self.repo.base, self.repo.base)

    def test_two_sequential_prs_receive_consecutive_versions(self):
        first = self.repo.finalize(self.repo.base, self.repo.substantive("one"))
        second = self.repo.finalize(first, self.repo.substantive("two"))
        self.assertIn("<version>0.4.290-SNAPSHOT</version>", self.repo.text(second, "pom.xml"))
        changelog = self.repo.text(second, "CHANGELOG.md")
        self.assertIn("## 0.4.290\n\n- Add two.\n\n## 0.4.289\n\n- Add one.\n", changelog)
        self.assertEqual(1, changelog.count("Since GITHUB034"))

    def test_verify_rejections(self):
        base = self.repo.base
        head = self.repo.substantive()
        self.rejected(finalize.verify_pr, base, head, self.repo.candidate(base, head))
        finalized = self.repo.finalize(base, head)
        good = self.repo.candidate(base, finalized)
        cases = [
            ("wrong parents", base, finalized, self.repo.candidate(head, finalized)),
            ("wrong base", head, finalized, good),
        ]
        tree = self.repo.git("rev-parse", head + "^{tree}")
        wrong_tree = self.repo.git("commit-tree", tree, "-p", base, "-p", finalized, "-m", "x")
        cases.append(("wrong tree", base, finalized, wrong_tree))
        for label, b, h, c in cases:
            with self.subTest(label=label):
                self.rejected(finalize.verify_pr, b, h, c)
        # Unexpected path inside the finalization commit.
        self.repo.checkout(head)
        finalize.apply(self.repo.root, base, head)
        self.repo.write("src/extra.txt", "extra\n")
        extra = self.repo.commit("Finalize with extra")
        self.rejected(finalize.verify_pr, base, extra, self.repo.candidate(base, extra),
                      contains="differ")
        # Substantive change after finalization.
        self.repo.checkout(finalized)
        after = self.repo.substantive("late")
        self.rejected(finalize.verify_pr, base, after, self.repo.candidate(base, after))
        # Additional increment.
        self.repo.checkout(finalized)
        self.repo.write("pom.xml", POM % "0.4.290-SNAPSHOT")
        double = self.repo.commit("Again")
        self.rejected(finalize.verify_pr, base, double, self.repo.candidate(base, double))
        # Stale metadata against a moved base.
        self.repo.checkout(base)
        moved = self.repo.finalize(base, self.repo.substantive("other"))
        self.rejected(finalize.verify_pr, moved, finalized, self.repo.candidate(moved, finalized))
        # Skipped version: same paths, wrong bytes.
        self.repo.checkout(head)
        finalize.apply(self.repo.root, base, head)
        pom = (self.repo.root / "pom.xml").read_text().replace("0.4.289", "0.4.291")
        self.repo.write("pom.xml", pom)
        skipped = self.repo.commit("Skip")
        self.rejected(finalize.verify_pr, base, skipped, self.repo.candidate(base, skipped))

    # Specification changelog archiving (spec/AGENTS.md archive discipline).

    ARCHIVE = "spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md"
    LINK = "- [0.1.400–0.1.499](changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md)\n"

    def test_completed_block_is_archived_without_a_revision(self):
        repo = Repository(self, spec_revisions=(400, 527))
        head = repo.substantive()
        change = finalize.calculate(repo.root, repo.base, head)
        self.assertIsNone(change.specification_revision)
        self.assertEqual([self.ARCHIVE], list(change.additions))
        expected = "".join(revision_section(p) for p in range(499, 399, -1)).rstrip("\n") + "\n"
        self.assertEqual(
            ("# Protos Language Specification Changelog — 0.1.400–0.1.499\n\n"
             "Archived from [`../PROTOS_SPEC_CHANGELOG.md`](../PROTOS_SPEC_CHANGELOG.md).\n\n"
             + expected).encode(), change.additions[self.ARCHIVE])
        live = change.files["spec/PROTOS_SPEC_CHANGELOG.md"].decode()
        self.assertEqual(1, live.count(self.LINK))
        self.assertLess(live.index(self.LINK), live.index("- [0.1.300–0.1.399]"))
        self.assertNotIn("## [0.1.499]", live)
        self.assertTrue(live.endswith(revision_section(500).rstrip("\n") + "\n"))
        self.assertIn(revision_section(527) + revision_section(526), live)
        self.assertEqual("0.1.527", re.search(r"^## \[([0-9.]+)\]", live, re.M).group(1))

    def test_new_hundred_boundary_archives_the_completed_block(self):
        repo = Repository(self, spec_revisions=(500, 599))
        head = repo.substantive(spec=True)
        change = finalize.calculate(repo.root, repo.base, head)
        self.assertEqual("0.1.600", change.specification_revision)
        self.assertEqual(["spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.500-0.1.599.md"],
                         list(change.additions))
        live = change.files["spec/PROTOS_SPEC_CHANGELOG.md"].decode()
        self.assertIn("## [0.1.600]", live)
        self.assertNotIn("## [0.1.599]", live)

    def test_malformed_blocks_and_archive_collisions_are_rejected(self):
        for options in (dict(skip=(450,)), dict(duplicate=(450,))):
            with self.subTest(options=options):
                repo = Repository(self, spec_revisions=(400, 527), **options)
                with self.assertRaises(finalize.FinalizationError):
                    finalize.calculate(repo.root, repo.base, repo.substantive())
        repo = Repository(self, spec_revisions=(400, 527))
        repo.write(self.ARCHIVE, "# Existing\n")
        base = repo.commit("Existing archive")
        with self.assertRaises(finalize.FinalizationError) as raised:
            finalize.calculate(repo.root, base, repo.substantive())
        self.assertIn("already exists", str(raised.exception))

    def test_ordinary_prs_cannot_touch_archives(self):
        for path, text in (("changelog/CHANGELOG-0.3.md", "# Edited\n"),
                           ("spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md", "# New\n")):
            with self.subTest(path=path):
                self.repo.checkout(self.repo.base)
                self.repo.write(path, text)
                self.rejected(finalize.calculate, self.repo.base, self.repo.substantive(),
                              contains="archives")
        self.repo.checkout(self.repo.base)
        self.repo.remove("changelog/CHANGELOG-0.3.md")
        self.rejected(finalize.calculate, self.repo.base, self.repo.substantive("rm"),
                      contains="archives")

    def test_apply_creates_archive_idempotently_and_verification_is_exact(self):
        repo = Repository(self, spec_revisions=(400, 527))
        head = repo.substantive()
        repo.checkout(head)
        self.assertIn("ADDED=" + self.ARCHIVE, finalize.apply(repo.root, repo.base, head))
        self.assertTrue((repo.root / self.ARCHIVE).is_file())
        self.assertEqual(0o644, (repo.root / self.ARCHIVE).stat().st_mode & 0o777)
        self.assertIn("ALREADY_APPLIED", finalize.apply(repo.root, repo.base, head))
        finalized = repo.commit("Finalize")
        candidate = repo.candidate(repo.base, finalized)
        finalize.verify_pr(repo.root, repo.base, finalized, candidate)
        # Altered archive bytes or an extra archive are not the calculated addition.
        for path, text in ((self.ARCHIVE, "# Tampered\n"),
                           ("spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.500-0.1.599.md", "# Extra\n")):
            with self.subTest(path=path):
                repo.checkout(head)
                finalize.apply(repo.root, repo.base, head)
                repo.write(path, text)
                forged = repo.commit("Forged")
                with self.assertRaises(finalize.FinalizationError):
                    finalize.verify_pr(repo.root, repo.base, forged,
                                       repo.candidate(repo.base, forged))
        # An incomplete previous application fails visibly.
        repo.checkout(head)
        repo.write(self.ARCHIVE, "# Partial\n")
        with self.assertRaises(finalize.FinalizationError):
            finalize.apply(repo.root, repo.base, head)

    def test_apply_rejects_staged_metadata_and_symlinked_directories(self):
        head = self.repo.substantive()
        self.repo.checkout(head)
        original = (self.repo.root / "CHANGELOG.md").read_text()
        self.repo.write("CHANGELOG.md", original + "staged\n")
        self.repo.git("add", "CHANGELOG.md")
        self.repo.write("CHANGELOG.md", original)
        self.rejected(finalize.apply, self.repo.base, head, contains="staged")
        self.repo.git("reset", "-q", "--", "CHANGELOG.md")
        pending = self.repo.root / "changelog" / "pending"
        moved = self.repo.root / "elsewhere"
        pending.rename(moved)
        os.symlink(moved, pending)
        self.rejected(finalize.apply, self.repo.base, head, contains="ordinary directory")
        pending.unlink()
        moved.rename(pending)
        self.assertIn("MODE=applied", finalize.apply(self.repo.root, self.repo.base, head))

    def test_apply_preserves_unrelated_staged_and_unstaged_work(self):
        head = self.repo.substantive()
        self.repo.checkout(head)
        self.repo.write("src/staged.txt", "staged\n")
        self.repo.git("add", "src/staged.txt")
        self.repo.write("src/code.txt", "unstaged\n")
        finalize.apply(self.repo.root, self.repo.base, head)
        self.assertEqual("src/staged.txt", self.repo.git("diff", "--cached", "--name-only"))
        self.assertEqual("unstaged\n", (self.repo.root / "src/code.txt").read_text())

    def test_cli_contract(self):
        head = self.repo.substantive()
        self.assertEqual(0, finalize.main(["--root", str(self.repo.root), "preview",
                                           "--base", self.repo.base, "--head", head]))
        self.assertEqual(1, finalize.main(["--root", str(self.repo.root), "preview",
                                           "--base", "main", "--head", head]))


class MinorSeriesTests(unittest.TestCase):
    """GITHUB039: a Pull Request opens the next implementation minor series."""

    ARCHIVE = "changelog/CHANGELOG-0.4.md"

    def setUp(self):
        self.repo = Repository(self)
        self.base = self.repo.base

    def rejected(self, base, head, contains):
        with self.assertRaises(finalize.FinalizationError) as raised:
            finalize.calculate(self.repo.root, base, head)
        self.assertIn(contains, str(raised.exception))
        with self.assertRaises(finalize.FinalizationError):
            finalize.classify(self.repo.root, "pull_request", base, head,
                              self.repo.candidate(base, head))

    def test_transition_archives_the_closed_series_byte_for_byte(self):
        head = self.repo.series()
        change = finalize.calculate(self.repo.root, self.base, head)
        self.assertEqual("0.5.0-SNAPSHOT", change.version)
        self.assertEqual("Finalize integration metadata for 0.5.0", change.headline)
        self.assertEqual((POM % "0.5.0-SNAPSHOT").encode(), change.files["pom.xml"])
        self.assertEqual({"changelog/pending/series.md", finalize.SERIES_REQUEST},
                         set(change.deletions))
        before = implementation_changelog()
        history = before[before.index("## 0.4.287"):]
        self.assertEqual({self.ARCHIVE: (
            "# Protos Implementation Changelog — 0.4.x\n\n"
            "Archived from [`../CHANGELOG.md`](../CHANGELOG.md).\n\n" + history).encode()},
            change.additions)
        live = change.files["CHANGELOG.md"].decode()
        self.assertTrue(live.endswith(
            "- [0.4.x](changelog/CHANGELOG-0.4.md)\n- [0.3.x](changelog/CHANGELOG-0.3.md)\n\n"
            "## 0.5.0\n\n- Add series.\n"))
        self.assertNotIn("## 0.4.", live)

    def test_prospective_published_and_accepted_like_a_patch_increment(self):
        head = self.repo.series()
        identity = finalize.classify(self.repo.root, "pull_request", self.base, head,
                                     self.repo.candidate(self.base, head))
        self.assertEqual(("prospective", "0.5.0-SNAPSHOT"), (identity["mode"], identity["version"]))
        published = self.repo.finalize(self.base, head)
        self.assertEqual(identity["validatedTree"], finalize.tree(self.repo.root, published))
        self.assertIn("ALREADY_FINALIZED", finalize.apply(self.repo.root, self.base, head))
        verified = finalize.verify_pr(self.repo.root, self.base, published,
                                      self.repo.candidate(self.base, published))
        self.assertEqual("0.5.0-SNAPSHOT", verified.version)
        # Altered history is not the calculated archive.
        self.repo.checkout(head)
        finalize.apply(self.repo.root, self.base, head)
        self.repo.write(self.ARCHIVE, "# Tampered\n")
        forged = self.repo.commit("Forged")
        with self.assertRaises(finalize.FinalizationError):
            finalize.verify_finalization(self.repo.root, self.base, forged)
        # Recovery restores the request, so the head can be finalized again.
        self.repo.checkout(published)
        self.repo.git("revert", "--no-edit", published)
        self.assertEqual(finalize.tree(self.repo.root, head),
                         finalize.tree(self.repo.root, self.repo.git("rev-parse", "HEAD")))

    def test_ordinary_pr_after_the_transition(self):
        opened = self.repo.finalize(self.base, self.repo.series())
        change = finalize.calculate(self.repo.root, opened, self.repo.substantive("next"))
        self.assertEqual("0.5.1-SNAPSHOT", change.version)
        self.assertEqual({}, change.additions)
        self.assertTrue(change.files["CHANGELOG.md"].decode().endswith(
            "\n\n## 0.5.1\n\n- Add next.\n\n## 0.5.0\n\n- Add series.\n"))

    def test_stale_base_and_satisfied_request(self):
        head = self.repo.series()
        self.repo.checkout(self.base)
        moved = self.repo.finalize(self.base, self.repo.substantive("other"))
        self.rejected(moved, head, "not an ancestor")
        # Updated with the new main, the same request still opens the series.
        self.repo.checkout(moved)
        opened = self.repo.finalize(moved, self.repo.series())
        self.assertIn("## 0.4.289\n\n- Add other.", self.repo.text(opened, self.ARCHIVE))
        # Another Pull Request with the same request never opens a second series.
        self.rejected(opened, self.repo.series(name="late"), "already at 0.5.0-SNAPSHOT")

    def test_existing_archive_or_foreign_section_is_rejected(self):
        self.repo.write(self.ARCHIVE, "# Existing\n")
        base = self.repo.commit("Existing archive")
        self.rejected(base, self.repo.series(), "already exists")
        self.repo.checkout(self.base)
        self.repo.write("CHANGELOG.md", implementation_changelog() + "\n## 0.3.9\n\n- Old.\n")
        base = self.repo.commit("Foreign section")
        self.rejected(base, self.repo.series(), "0.3.9")

    def test_malformed_requests_are_rejected(self):
        for request, contains in (("", "exactly one line"), ("0.5.0", "exactly one line"),
                                  ("0.5\n", "exactly one line"), ("0.5.1\n", "exactly one line"),
                                  ("0.05.0\n", "exactly one line"),
                                  ("0.5.0\n0.6.0\n", "exactly one line"),
                                  ("0.4.0\n", "already at"), ("0.6.0\n", "starts at 0.5.0"),
                                  ("1.0.0\n", "starts at 0.5.0")):
            with self.subTest(request=request):
                self.repo.checkout(self.base)
                self.rejected(self.base, self.repo.series(request), contains)
        # A misspelled name is an invalid pending entry, never an ordinary fragment.
        self.repo.checkout(self.base)
        self.repo.write("changelog/pending/NEXT-SERIES", "0.5.0\n")
        self.rejected(self.base, self.repo.substantive(), "must be a .md file")
        # The request does not replace the ordinary fragment.
        self.repo.checkout(self.base)
        self.repo.write(finalize.SERIES_REQUEST, "0.5.0\n")
        self.rejected(self.base, self.repo.substantive(fragment=False), "no implementation")

    def test_only_an_approval_in_the_base_counts(self):
        self.repo.write(finalize.SERIES_APPROVAL, "0.4.0\n")
        base = self.repo.commit("Not approved")
        self.rejected(base, self.repo.series(), "owner approval")
        # The Pull Request approves itself.
        self.repo.checkout(base)
        self.repo.write(finalize.SERIES_APPROVAL, "0.5.0\n")
        self.rejected(base, self.repo.series(), "owner approval")
        self.repo.checkout(base)
        self.repo.remove(finalize.SERIES_APPROVAL)
        base = self.repo.commit("No approval file")
        self.rejected(base, self.repo.series(), "is missing")

    def test_request_inherited_from_the_base_is_rejected(self):
        self.repo.write(finalize.SERIES_REQUEST, "0.5.0\n")
        base = self.repo.commit("Inherited request")
        self.rejected(base, self.repo.substantive(), "already present in the base")


class ProspectiveCandidateTests(unittest.TestCase):
    """GITHUB034 (corrected): validation before publication."""

    def setUp(self):
        self.repo = Repository(self)
        self.base = self.repo.base
        self.head = self.repo.substantive(spec=True)
        self.candidate = self.repo.candidate(self.base, self.head)

    def clone(self):
        """An independent workspace with the same immutable objects."""
        storage = ROOT / "target" / "merge-metadata-tests"
        directory = tempfile.TemporaryDirectory(dir=storage)
        self.addCleanup(directory.cleanup)
        other = Path(directory.name) / "clone"
        self.repo.git("config", "uploadpack.allowAnySHA1InWant", "true")
        subprocess.run(["git", "clone", "-q", "--no-local", str(self.repo.root), str(other)],
                       check=True, capture_output=True)
        subprocess.run(["git", "fetch", "-q", "origin", self.candidate],
                       cwd=other, check=True, capture_output=True)
        return other

    def test_deterministic_across_independent_workspaces(self):
        first = finalize.prospective_commit(self.repo.root, self.base, self.head)
        other = self.clone()
        environment = dict(os.environ, GIT_AUTHOR_NAME="Someone", GIT_COMMITTER_NAME="Else",
                           GIT_AUTHOR_DATE="1 +0000", GIT_COMMITTER_DATE="2 +0000",
                           LC_ALL="de_DE.UTF-8", TZ="America/Argentina/Buenos_Aires")
        saved = dict(os.environ)
        try:
            os.environ.clear()
            os.environ.update(environment)
            second = finalize.prospective_commit(other, self.base, self.head)
        finally:
            os.environ.clear()
            os.environ.update(saved)
        self.assertEqual(first, second)
        self.assertEqual(first, finalize.prospective_commit(self.repo.root, self.base, self.head))
        change, commit, tree = first
        self.assertEqual([self.head], finalize.parents(self.repo.root, commit))
        self.assertEqual(tree, finalize.tree(self.repo.root, commit))
        self.assertEqual("0.4.289-SNAPSHOT", change.version)

    def test_source_branch_is_unchanged_and_no_ref_is_created(self):
        self.repo.checkout(self.head)
        refs = self.repo.git("for-each-ref")
        status = self.repo.git("status", "--porcelain=v1", "--untracked-files=all")
        finalize.prospective_commit(self.repo.root, self.base, self.head)
        self.assertEqual(self.head, self.repo.git("rev-parse", "HEAD"))
        self.assertEqual(refs, self.repo.git("for-each-ref"))
        self.assertEqual(status, self.repo.git("status", "--porcelain=v1", "--untracked-files=all"))
        self.assertEqual("0.4.288-SNAPSHOT", finalize.root_version(
            (self.repo.root / "pom.xml").read_text(), "pom"))
        self.assertTrue((self.repo.root / "changelog/pending/feature.md").exists())

    def test_prospective_tree_equals_the_published_finalized_tree(self):
        _, commit, tree = finalize.prospective_commit(self.repo.root, self.base, self.head)
        published = self.repo.finalize(self.base, self.head)
        self.assertEqual(tree, finalize.tree(self.repo.root, published))
        # Equal trees never make the commits identical.
        self.assertNotEqual(commit, published)

    def test_classification_modes(self):
        identity = finalize.classify(self.repo.root, "pull_request", self.base, self.head,
                                     self.candidate)
        self.assertEqual(("prospective", True), (identity["mode"], identity["full"]))
        self.assertEqual(self.candidate, identity["candidate"])
        self.assertNotEqual(self.candidate, identity["validatedCommit"])
        finalized = self.repo.finalize(self.base, self.head)
        candidate = self.repo.candidate(self.base, finalized)
        identity = finalize.classify(self.repo.root, "pull_request", self.base, finalized, candidate)
        self.assertEqual(("finalized", False, ""), (identity["mode"], identity["full"],
                                                    identity["validatedCommit"]))
        for event in ("workflow_dispatch", "schedule"):
            identity = finalize.classify(self.repo.root, event, "", "", self.head)
            self.assertEqual(("revision", self.head), (identity["mode"], identity["validatedCommit"]))
        outputs = finalize.classification_outputs(identity)
        self.assertIn("mode=revision\nfull=true\n", outputs)
        self.assertEqual(1, outputs.count("identity={"))

    def test_invalid_candidates_fail_closed(self):
        stale = self.repo.substantive("later")
        self.repo.checkout(self.base)
        self.repo.write("src/main.txt", "main\n")
        moved = self.repo.commit("Main moved")
        cases = (
            ("wrong parents", self.base, self.head, self.repo.candidate(moved, self.head)),
            ("tree mismatch", self.base, self.head,
             self.repo.git("commit-tree", self.base + "^{tree}", "-p", self.base, "-p", self.head,
                           "-m", "Merge")),
            ("other head", self.base, self.head, self.repo.candidate(self.base, stale)),
            ("base not ancestor", moved, self.head, self.repo.candidate(moved, self.head)),
        )
        for label, base, head, candidate in cases:
            with self.subTest(label=label), self.assertRaises(finalize.FinalizationError):
                finalize.classify(self.repo.root, "pull_request", base, head, candidate)
        self.repo.checkout(self.head)
        self.repo.write("pom.xml", POM % "0.4.300-SNAPSHOT")
        direct = self.repo.commit("Direct version change")
        with self.assertRaises(finalize.FinalizationError):
            finalize.classify(self.repo.root, "pull_request", self.base, direct,
                              self.repo.candidate(self.base, direct))

    def test_materialize_checks_out_exactly_the_classified_commit(self):
        identity = finalize.classify(self.repo.root, "pull_request", self.base, self.head,
                                     self.candidate)
        encoded = finalize.encode_identity(identity)
        other = self.clone()
        subprocess.run(["git", "checkout", "-q", "--detach", self.candidate], cwd=other, check=True)
        output = finalize.materialize(other, encoded, self.candidate)
        self.assertEqual("PROTOS_VALIDATED_REVISION=%s\n" % identity["validatedCommit"], output)
        head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=other, check=True,
                              capture_output=True, text=True).stdout.strip()
        self.assertEqual(identity["validatedCommit"], head)
        for forged in (dict(identity, validatedCommit=self.head), dict(identity, validatedTree=self.base),
                       dict(identity, version="0.4.300-SNAPSHOT"), dict(identity, mode="finalized"),
                       dict(identity, head=self.base)):
            with self.subTest(forged=forged), self.assertRaises(finalize.FinalizationError):
                finalize.materialize(self.repo.root, finalize.encode_identity(forged), self.candidate)
        with self.assertRaises(finalize.FinalizationError):
            finalize.materialize(self.repo.root, encoded, self.head)

    def test_recovery_revert_restores_original_fragments_and_version(self):
        published = self.repo.finalize(self.base, self.head)
        self.assertEqual("0.4.289-SNAPSHOT", finalize.verify_finalization(
            self.repo.root, self.base, published).version)
        self.repo.git("revert", "--no-edit", published)
        reverted = self.repo.git("rev-parse", "HEAD")
        self.assertEqual(finalize.tree(self.repo.root, self.head), finalize.tree(self.repo.root, reverted))
        self.assertEqual("- Add feature.\n", self.repo.text(reverted, "changelog/pending/feature.md") + "\n")
        self.assertEqual("0.4.288-SNAPSHOT", finalize.root_version(
            self.repo.text(reverted, "pom.xml"), "pom"))
        # The recovered head is again an ordinary candidate for fresh validation.
        identity = finalize.classify(self.repo.root, "pull_request", self.base, reverted,
                                     self.repo.candidate(self.base, reverted))
        self.assertEqual("prospective", identity["mode"])


if __name__ == "__main__":
    unittest.main()
