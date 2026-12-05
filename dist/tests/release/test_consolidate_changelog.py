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

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

import consolidate_changelog as tool  # noqa: E402

POM = """<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <version>{version}</version>
</project>
"""

IMPLEMENTATION_HEAD = """# Protos Implementation Changelog

Historical implementation changelogs:

- [0.3.x](changelog/CHANGELOG-0.3.md)

"""
IMPLEMENTATION_HISTORY = """## 0.4.286-SNAPSHOT

- **PERF057.** Historical entry.

## 0.4.285-SNAPSHOT

- Older entry.
"""

SPECIFICATION_HEAD = """# Protos Language Specification Changelog

## Historical specification changelog

- [0.1.300-0.1.399](changelog/PROTOS_SPEC_CHANGELOG-0.1.300-0.1.399.md)

"""
SPECIFICATION_HISTORY = """## [0.1.525] - 2026-12-03

### D274-C1 / LIB027 — Historical

- Historical normative entry.
"""


class ConsolidateChangelogTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="protos-changelog-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.write("pom.xml", POM.format(version="0.4.286-SNAPSHOT"))
        self.write("CHANGELOG.md", IMPLEMENTATION_HEAD + IMPLEMENTATION_HISTORY)
        self.write(
            "spec/PROTOS_SPEC_CHANGELOG.md",
            SPECIFICATION_HEAD + SPECIFICATION_HISTORY,
        )
        self.write("changelog/pending/README.md", "# Pending\n")
        self.write("spec/changelog/pending/README.md", "# Pending\n")

    def write(self, relative: str, text: str) -> None:
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def read(self, relative: str) -> str:
        return (self.root / relative).read_text(encoding="utf-8")

    def pending(self, directory: str) -> list[str]:
        return sorted(p.name for p in (self.root / directory).iterdir())

    def apply(self, kind: str) -> str:
        return tool.consolidate(self.root, kind, apply=True, date="2026-12-05")

    def test_independent_implementation_fragments_coexist_verbatim(self) -> None:
        # Fragment content is kept byte-for-byte, including inner structure.
        self.write("changelog/pending/PERF059.md", "- **PERF059.** First.\n")
        self.write(
            "changelog/pending/LIB034-A.md",
            "- **LIB034.** Second.\n  - nested detail with `code`.\n\n"
            "### Notes\n\nParagraph.\n",
        )
        report = self.apply(tool.IMPLEMENTATION)

        self.assertIn("SECTION=0.4.286", report)
        self.assertEqual(
            IMPLEMENTATION_HEAD
            + "## 0.4.286\n\n"
            "- **LIB034.** Second.\n  - nested detail with `code`.\n\n"
            "### Notes\n\nParagraph.\n\n"
            "- **PERF059.** First.\n\n"
            + IMPLEMENTATION_HISTORY,
            self.read("CHANGELOG.md"),
        )
        self.assertEqual(["README.md"], self.pending("changelog/pending"))

    def test_independent_specification_fragments_coexist(self) -> None:
        self.write("spec/changelog/pending/D278-C2.md", "### D278-C2\n\n- B.\n")
        self.write("spec/changelog/pending/D277-R1.md", "### D277-R1\n\n- A.\n")
        report = self.apply(tool.SPECIFICATION)

        self.assertIn("SECTION=0.1.526", report)
        self.assertEqual(
            SPECIFICATION_HEAD
            + "## [0.1.526] - 2026-12-05\n\n"
            "### D277-R1\n\n- A.\n\n### D278-C2\n\n- B.\n\n"
            + SPECIFICATION_HISTORY,
            self.read("spec/PROTOS_SPEC_CHANGELOG.md"),
        )
        self.assertEqual(["README.md"], self.pending("spec/changelog/pending"))

    def test_consolidation_is_deterministic(self) -> None:
        outputs = []
        for _ in range(2):
            self.setUp()
            # Creation order differs; output order must not.
            self.write("changelog/pending/b.md", "- B.\n")
            self.write("changelog/pending/a.md", "- A.\n")
            preview = tool.consolidate(
                self.root, tool.IMPLEMENTATION, apply=False
            )
            self.apply(tool.IMPLEMENTATION)
            outputs.append((preview, self.read("CHANGELOG.md")))
        self.assertEqual(outputs[0], outputs[1])

    def test_preview_changes_nothing(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        before = self.read("CHANGELOG.md")
        report = tool.consolidate(self.root, tool.IMPLEMENTATION, apply=False)
        self.assertIn("MODE=preview", report)
        self.assertIn("- PERF059.", report)
        self.assertEqual(before, self.read("CHANGELOG.md"))
        self.assertIn("PERF059.md", self.pending("changelog/pending"))

    def test_empty_consolidation_is_harmless(self) -> None:
        for kind, changelog in (
            (tool.IMPLEMENTATION, "CHANGELOG.md"),
            (tool.SPECIFICATION, "spec/PROTOS_SPEC_CHANGELOG.md"),
        ):
            before = self.read(changelog)
            report = self.apply(kind)
            self.assertTrue(report.startswith("NO_PENDING_FRAGMENTS="))
            self.assertEqual(before, self.read(changelog))

    def test_repeated_consolidation_does_not_duplicate(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        self.write("spec/changelog/pending/D279.md", "### D279\n\n- C.\n")
        self.apply(tool.IMPLEMENTATION)
        self.apply(tool.SPECIFICATION)
        implementation = self.read("CHANGELOG.md")
        specification = self.read("spec/PROTOS_SPEC_CHANGELOG.md")

        self.apply(tool.IMPLEMENTATION)
        self.apply(tool.SPECIFICATION)
        self.assertEqual(implementation, self.read("CHANGELOG.md"))
        self.assertEqual(
            specification, self.read("spec/PROTOS_SPEC_CHANGELOG.md")
        )
        self.assertEqual(1, implementation.count("- PERF059."))
        self.assertEqual(1, specification.count("### D279"))

    def test_later_fragment_in_same_cycle_extends_one_section(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        self.apply(tool.IMPLEMENTATION)
        # Integrated after the first consolidation, before baseline selection.
        self.write("changelog/pending/BUG049.md", "- BUG049.\n")
        self.apply(tool.IMPLEMENTATION)

        text = self.read("CHANGELOG.md")
        self.assertEqual(1, text.count("## 0.4.286\n"))
        self.assertEqual(
            IMPLEMENTATION_HEAD
            + "## 0.4.286\n\n- PERF059.\n\n- BUG049.\n\n"
            + IMPLEMENTATION_HISTORY,
            text,
        )

    def test_existing_older_section_for_version_is_ambiguous(self) -> None:
        self.write(
            "CHANGELOG.md",
            IMPLEMENTATION_HEAD
            + "## 0.4.287\n\n- Newer.\n\n## 0.4.286\n\n- Released.\n\n"
            + IMPLEMENTATION_HISTORY,
        )
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        before = self.read("CHANGELOG.md")
        with self.assertRaisesRegex(tool.ConsolidationError, "not the newest"):
            self.apply(tool.IMPLEMENTATION)
        self.assertEqual(before, self.read("CHANGELOG.md"))
        self.assertIn("PERF059.md", self.pending("changelog/pending"))

    def test_implementation_and_specification_are_independent(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        self.write("spec/changelog/pending/D279.md", "### D279\n\n- C.\n")
        specification = self.read("spec/PROTOS_SPEC_CHANGELOG.md")

        self.apply(tool.IMPLEMENTATION)
        self.assertEqual(
            specification, self.read("spec/PROTOS_SPEC_CHANGELOG.md")
        )
        self.assertIn("D279.md", self.pending("spec/changelog/pending"))

        implementation = self.read("CHANGELOG.md")
        self.apply(tool.SPECIFICATION)
        self.assertEqual(implementation, self.read("CHANGELOG.md"))

    def test_historical_entries_remain_intact(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        self.write("spec/changelog/pending/D279.md", "### D279\n\n- C.\n")
        self.apply(tool.IMPLEMENTATION)
        self.apply(tool.SPECIFICATION)

        implementation = self.read("CHANGELOG.md")
        specification = self.read("spec/PROTOS_SPEC_CHANGELOG.md")
        self.assertTrue(implementation.startswith(IMPLEMENTATION_HEAD))
        self.assertTrue(implementation.endswith(IMPLEMENTATION_HISTORY))
        self.assertTrue(specification.startswith(SPECIFICATION_HEAD))
        self.assertTrue(specification.endswith(SPECIFICATION_HISTORY))

    def test_fragment_added_after_reading_is_not_lost(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        original = tool.read_fragments

        def read_then_race(pending: Path):
            fragments = original(pending)
            (pending / "LIB035.md").write_text("- LIB035.\n", encoding="utf-8")
            return fragments

        with mock.patch.object(tool, "read_fragments", read_then_race):
            self.apply(tool.IMPLEMENTATION)

        self.assertNotIn("LIB035", self.read("CHANGELOG.md"))
        self.assertEqual(
            ["LIB035.md", "README.md"], self.pending("changelog/pending")
        )
        self.apply(tool.IMPLEMENTATION)
        self.assertIn("- PERF059.\n\n- LIB035.\n", self.read("CHANGELOG.md"))

    def test_fragment_changed_after_reading_aborts_without_writing(self) -> None:
        self.write("changelog/pending/PERF059.md", "- PERF059.\n")
        before = self.read("CHANGELOG.md")
        original = tool.read_fragments

        def read_then_edit(pending: Path):
            fragments = original(pending)
            (pending / "PERF059.md").write_text("- edited\n", encoding="utf-8")
            return fragments

        with mock.patch.object(tool, "read_fragments", read_then_edit):
            with self.assertRaisesRegex(tool.ConsolidationError, "changed"):
                self.apply(tool.IMPLEMENTATION)
        self.assertEqual(before, self.read("CHANGELOG.md"))
        self.assertEqual("- edited\n", self.read("changelog/pending/PERF059.md"))

    def test_fragment_cannot_introduce_a_version_heading(self) -> None:
        self.write(
            "spec/changelog/pending/D280.md", "## [0.1.999] - 2026-12-05\n"
        )
        before = self.read("spec/PROTOS_SPEC_CHANGELOG.md")
        with self.assertRaisesRegex(tool.ConsolidationError, "heading"):
            self.apply(tool.SPECIFICATION)
        self.assertEqual(before, self.read("spec/PROTOS_SPEC_CHANGELOG.md"))
        self.assertIn("D280.md", self.pending("spec/changelog/pending"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
