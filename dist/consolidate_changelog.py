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

"""Consolidate pending changelog fragments into the live changelogs.

GITHUB028 release-cycle model: ordinary changes add independent Markdown
fragments under ``changelog/pending/`` (implementation) or
``spec/changelog/pending/`` (specification). This explicit, human-run
maintenance command moves them into ``CHANGELOG.md`` or
``spec/PROTOS_SPEC_CHANGELOG.md``. Without ``--apply`` it only previews.

- implementation: the section is ``## MAJOR.MINOR.PATCH``, the public version
  of the current ``pom.xml`` ``V-SNAPSHOT``. When that section is already the
  newest one (an earlier consolidation in the same cycle), the new fragments
  are appended to it; any other existing occurrence is an ambiguity.
- specification: the section is ``## [0.1.N+1] - DATE`` after the newest
  global revision ``0.1.N``.

Fragments are included verbatim in bytewise filename order. Only fragments
that were included, and whose content is unchanged, are deleted afterwards.
"""

from __future__ import annotations

import argparse
import datetime
import os
from pathlib import Path
import re
import sys
import tempfile
from typing import NoReturn

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

from release_identity import (  # noqa: E402
    _pom_version_from_text,
    public_version_from_snapshot,
)

IMPLEMENTATION = "implementation"
SPECIFICATION = "specification"

LAYOUT = {
    IMPLEMENTATION: ("CHANGELOG.md", "changelog/pending"),
    SPECIFICATION: (
        "spec/PROTOS_SPEC_CHANGELOG.md",
        "spec/changelog/pending",
    ),
}
# The explanatory file kept in each pending directory.
README = "README.md"

IMPLEMENTATION_HEADING_RE = re.compile(
    r"^## ([0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT)?)[ \t]*$", re.MULTILINE
)
SPECIFICATION_HEADING_RE = re.compile(
    r"^## \[([0-9]+)\.([0-9]+)\.([0-9]+)\]", re.MULTILINE
)
# A fragment must not introduce document- or version-level headings: they
# would split the consolidated section or impersonate a revision.
FORBIDDEN_FRAGMENT_HEADING_RE = re.compile(r"^#{1,2}[ \t]", re.MULTILINE)
DATE_RE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")


class ConsolidationError(RuntimeError):
    """Consolidation cannot proceed without losing or inventing content."""


def fail(message: str) -> NoReturn:
    raise ConsolidationError(message)


def read_fragments(pending: Path) -> list[tuple[Path, str]]:
    if not pending.exists():
        return []
    if pending.is_symlink() or not pending.is_dir():
        fail(f"{pending} is not a directory")
    fragments = []
    for path in sorted(pending.iterdir(), key=lambda p: os.fsencode(p.name)):
        if path.name == README:
            continue
        if path.is_symlink() or not path.is_file() or path.suffix != ".md":
            fail(f"unexpected entry in pending directory: {path}")
        text = path.read_text(encoding="utf-8")
        if not text.strip():
            fail(f"empty changelog fragment: {path}")
        if FORBIDDEN_FRAGMENT_HEADING_RE.search(text):
            fail(f"fragment uses a level-1 or level-2 heading: {path}")
        fragments.append((path, text))
    return fragments


def render_body(fragments: list[tuple[Path, str]]) -> str:
    return "\n\n".join(text.strip("\n") for _, text in fragments) + "\n"


def first_match_offset(pattern: re.Pattern[str], text: str, label: str) -> int:
    match = pattern.search(text)
    if match is None:
        fail(f"no existing {label} section found")
    return match.start()


def consolidate_implementation(
    changelog: str, body: str, pom_text: str
) -> tuple[str, str]:
    try:
        version = public_version_from_snapshot(_pom_version_from_text(pom_text))
    except ValueError as exc:
        fail(str(exc))

    headings = list(IMPLEMENTATION_HEADING_RE.finditer(changelog))
    if not headings:
        fail("no existing implementation version section found")
    same = [m for m in headings if m.group(1) == version]
    if same and same[0] is not headings[0]:
        fail(
            f"section {version} exists but is not the newest section; "
            "open the next development cycle before consolidating"
        )
    if len(same) > 1:
        fail(f"section {version} occurs more than once")

    if same:
        # Extend the newest section after its existing entries.
        end = headings[1].start() if len(headings) > 1 else len(changelog)
        existing = changelog[:end].rstrip("\n")
        return existing + "\n\n" + body + "\n" + changelog[end:], version

    start = headings[0].start()
    section = f"## {version}\n\n{body}\n"
    return changelog[:start] + section + changelog[start:], version


def consolidate_specification(
    changelog: str, body: str, date: str
) -> tuple[str, str]:
    if DATE_RE.fullmatch(date) is None:
        fail("date must be YYYY-MM-DD")
    match = SPECIFICATION_HEADING_RE.search(changelog)
    if match is None:
        fail("no existing specification revision section found")
    major, minor, patch = match.groups()
    revision = f"{major}.{minor}.{int(patch) + 1:0{len(patch)}d}"
    if re.search(rf"^## \[{re.escape(revision)}\]", changelog, re.MULTILINE):
        fail(f"specification revision {revision} already exists")
    section = f"## [{revision}] - {date}\n\n{body}\n"
    start = match.start()
    return changelog[:start] + section + changelog[start:], revision


def write_atomically(path: Path, text: str) -> None:
    handle, temporary = tempfile.mkstemp(
        prefix="." + path.name + ".", dir=path.parent
    )
    try:
        with os.fdopen(handle, "w", encoding="utf-8", newline="") as stream:
            stream.write(text)
        os.chmod(temporary, path.stat().st_mode & 0o777)
        os.replace(temporary, path)
    except BaseException:
        if os.path.exists(temporary):
            os.unlink(temporary)
        raise


def consolidate(
    root: Path,
    kind: str,
    *,
    apply: bool,
    date: str | None = None,
) -> str:
    """Return a report; with apply, update the changelog and drain fragments."""
    changelog_name, pending_name = LAYOUT[kind]
    changelog_path = root / changelog_name
    fragments = read_fragments(root / pending_name)
    if not fragments:
        return f"NO_PENDING_FRAGMENTS={pending_name}\n"

    changelog = changelog_path.read_text(encoding="utf-8")
    body = render_body(fragments)
    if kind == IMPLEMENTATION:
        pom = (root / "pom.xml").read_text(encoding="utf-8")
        updated, label = consolidate_implementation(changelog, body, pom)
    else:
        date = date or datetime.date.today().isoformat()
        updated, label = consolidate_specification(changelog, body, date)

    report = [f"CHANGELOG={changelog_name}", f"SECTION={label}"]
    report += [f"FRAGMENT={path.relative_to(root).as_posix()}"
               for path, _ in fragments]
    if not apply:
        report.append("MODE=preview")
        return "\n".join(report) + "\n\n" + body

    # Nothing is written if a fragment changed after it was read.
    for path, text in fragments:
        if path.read_text(encoding="utf-8") != text:
            fail(f"fragment changed during consolidation: {path}")
    write_atomically(changelog_path, updated)
    for path, _ in fragments:
        path.unlink()
    report.append("MODE=applied")
    if kind == SPECIFICATION and label.endswith("00"):
        report.append(
            "NOTE=first revision of a new hundred-revision block; archive "
            "the completed block per spec/AGENTS.md"
        )
    return "\n".join(report) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("kind", choices=(IMPLEMENTATION, SPECIFICATION))
    parser.add_argument(
        "--apply", action="store_true",
        help="write the changelog and delete included fragments",
    )
    parser.add_argument(
        "--date", help="specification section date (default: today)",
    )
    parser.add_argument(
        "--root", type=Path, default=Path(__file__).resolve().parents[1],
        help=argparse.SUPPRESS,
    )
    args = parser.parse_args(argv)
    try:
        sys.stdout.write(
            consolidate(args.root, args.kind, apply=args.apply, date=args.date)
        )
    except (ConsolidationError, OSError, UnicodeDecodeError) as exc:
        print(f"changelog consolidation failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
