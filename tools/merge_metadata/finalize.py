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

"""Deterministic per-integration metadata finalization for Pull Requests.

Every integrated Pull Request is finalized by exactly one separate metadata
commit appended after its substantive commits, immediately before the
required exhaustive remote PR validation:

- the root Maven project version ``X.Y.Z-SNAPSHOT`` of the PR base becomes
  ``X.Y.(Z+1)-SNAPSHOT``; every other POM byte is preserved;
- all pending implementation fragments are consolidated into exactly one new
  ``## X.Y.(Z+1)`` section of ``CHANGELOG.md``; at least one of them must be
  newly added by the Pull Request;
- pending specification fragments, only when present, are consolidated into
  exactly one new global specification revision. Its date is the UTC calendar
  date of the committer timestamp of the unfinalized head commit, so the
  transformation is a pure function of immutable Git objects;
- every completed hundred-revision specification block strictly older than
  the active block is moved, byte for byte, from the live specification
  changelog into its new archive file under ``spec/changelog/`` (the
  ``spec/AGENTS.md`` archive discipline); archiving alone assigns no revision;
- consumed fragments are deleted; both pending README files remain.

A Pull Request that adds ``changelog/pending/NEXT_SERIES`` asks to open the
next implementation minor series (GITHUB039). Its only content is the first
version of that series, ``X.(Y+1).0``. Only the owner can approve it, in
``tools/merge_metadata/approved_series.txt``, and the approval is read from the
PR base, so a Pull Request can never approve itself. The version then becomes
``X.(Y+1).0-SNAPSHOT``, the sections of the closed series move, byte for byte,
to the new archive ``changelog/CHANGELOG-X.Y.md``, and the request is consumed
with the fragments. Any other request fails closed.

Ordinary Pull Requests may not modify, remove or create changelog archives;
only the calculated archive addition may create one.

The transformation reads only immutable Git objects and never executes
candidate code. Publication order (GITHUB034, corrected): the transformation
is first materialized only as a deterministic *prospective* commit inside
isolated CI workspaces, the complete FULL validation runs against that exact
commit, and the real metadata commit may be published to the PR branch only
after that FULL evidence has been verified. A failed, cancelled or stale
validation therefore leaves the branch, its version and its pending fragments
unchanged. Operations:

- ``preview --base SHA --head SHA``: print the calculated transformation.
- ``apply --base SHA --head SHA``: human-executed local file editing of the
  checkout at the unfinalized head; never stages, commits or contacts GitHub.
  Committing and pushing its result is permitted only after successful
  prospective FULL evidence for that exact base and head
  (``evidence.py prospective``).
- ``classify --event E --base SHA --head SHA --candidate SHA``: classify the
  CI candidate as ``revision`` (manual or scheduled), ``prospective``
  (unfinalized PR requiring FULL validation of the prospective commit) or
  ``finalized`` (published finalization requiring only evidence acceptance);
  anything else fails closed. Prints ``key=value`` outputs and ``identity``.
- ``materialize --identity JSON --candidate SHA``: independently rebuild the
  classified prospective commit in this CI workspace and check it out
  detached; prints ``PROTOS_VALIDATED_REVISION=SHA``.
- ``verify-finalization --base SHA --head SHA``: verify a published
  finalization commit (also used before a recovery revert).
- ``verify-pr --base SHA --head SHA --candidate SHA``: verify the finalized
  PR head and the synthetic CI candidate; fail closed with an explicit reason.
"""

from __future__ import annotations

import argparse
import dataclasses
import datetime
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from typing import NoReturn

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "dist"))

from consolidate_changelog import (  # noqa: E402
    FORBIDDEN_FRAGMENT_HEADING_RE,
    IMPLEMENTATION,
    IMPLEMENTATION_HEADING_RE,
    LAYOUT,
    README,
    SPECIFICATION,
    ConsolidationError,
    consolidate_implementation,
    consolidate_specification,
    render_body,
)
from release_identity import (  # noqa: E402
    FULL_SHA_RE,
    _pom_version_from_text,
    public_version_from_snapshot,
    require_snapshot_version,
)
from transition_release_candidate_version import PROJECT_VERSION_RE  # noqa: E402

POM = "pom.xml"
IMPLEMENTATION_CHANGELOG, IMPLEMENTATION_PENDING = LAYOUT[IMPLEMENTATION]
SPECIFICATION_CHANGELOG, SPECIFICATION_PENDING = LAYOUT[SPECIFICATION]
PENDING_DIRECTORIES = (IMPLEMENTATION_PENDING, SPECIFICATION_PENDING)
CHANGELOGS = (IMPLEMENTATION_CHANGELOG, SPECIFICATION_CHANGELOG)
MODIFIABLE = (POM, *CHANGELOGS)
SPECIFICATION_ARCHIVE_DIRECTORY = "spec/changelog"
ARCHIVE_DIRECTORIES = ("changelog", SPECIFICATION_ARCHIVE_DIRECTORY)
SPECIFICATION_ARCHIVE_RE = re.compile(
    r"spec/changelog/PROTOS_SPEC_CHANGELOG-([0-9]+)\.([0-9]+)\.([0-9]+)"
    r"-([0-9]+)\.([0-9]+)\.([0-9]+)\.md")
IMPLEMENTATION_ARCHIVE_RE = re.compile(r"changelog/CHANGELOG-[0-9]+\.[0-9]+\.md")
IMPLEMENTATION_ARCHIVE_LINK_RE = re.compile(
    r"^- \[[0-9]+\.[0-9]+\.x\]\(changelog/CHANGELOG-[0-9]+\.[0-9]+\.md\)$", re.MULTILINE)
# Request for a new minor series and its owner approval. Both files contain
# exactly one line with the first version of the series.
SERIES_REQUEST = IMPLEMENTATION_PENDING + "/NEXT_SERIES"
SERIES_APPROVAL = "tools/merge_metadata/approved_series.txt"
SERIES_RE = re.compile(r"((?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.0)\n")
SPECIFICATION_SECTION_RE = re.compile(r"^## \[([0-9]+)\.([0-9]+)\.([0-9]+)\]", re.MULTILINE)
LEVEL_TWO_HEADING_RE = re.compile(r"^## ", re.MULTILINE)
ARCHIVE_LINK_RE = re.compile(r"^- \[[^\]]+\]\(changelog/PROTOS_SPEC_CHANGELOG-[^)]+\.md\)$",
                             re.MULTILINE)
ARCHIVE_BLOCK = 100
REGULAR_FILE_MODE = "100644"
COMMIT_HEADLINE = "Finalize integration metadata for {version}"
# Fixed identity of the never-published prospective validation commit. Its
# dates are the committer timestamp of the substantive head, so the commit is
# a pure function of the immutable inputs.
PROSPECTIVE_IDENTITY = ("Protos integration validation", "integration-validation@protos.invalid")
REVISION, PROSPECTIVE, FINALIZED = "revision", "prospective", "finalized"

# One-time migration of the recognized obsolete release-cycle introductions.
# Each old text is replaced only when it occurs exactly once; no other
# consolidated content may change through this rule.
INTRODUCTION_MIGRATIONS = {
    IMPLEMENTATION_CHANGELOG: (
        "Since GITHUB028, changes record their entries as independent fragments in\n"
        "[`changelog/pending/`](changelog/pending/README.md). Fragments are consolidated\n"
        "into a section of this file by an explicit release-maintenance step, normally\n"
        "during release preparation, so the newest changes may still be pending there.\n",
        "Changes record their entries as independent fragments in\n"
        "[`changelog/pending/`](changelog/pending/README.md). Since GITHUB034, every\n"
        "integrated Pull Request is finalized immediately before integration: the\n"
        "root Maven PATCH version is incremented once and the Pull Request's fragments\n"
        "are consolidated into exactly one new section of this file named after that\n"
        "version. Versions opened under the earlier release-cycle policy may have no\n"
        "section of their own.\n",
    ),
    SPECIFICATION_CHANGELOG: (
        "Since GITHUB028, a normative change records its entry as an independent\n"
        "fragment in [`changelog/pending/`](changelog/pending/README.md), in the same\n"
        "commit as the normative edits. A consolidated revision collects all such\n"
        "changes since the preceding one and is normally assigned during release\n"
        "preparation. ",
        "A normative change records its entry as an independent fragment in\n"
        "[`changelog/pending/`](changelog/pending/README.md), in the same commit as\n"
        "the normative edits. Since GITHUB034, the pending normative fragments of a\n"
        "Pull Request are consolidated into exactly one new revision when that Pull\n"
        "Request is finalized immediately before integration; a Pull Request without\n"
        "normative fragments does not advance the revision. Completed\n"
        "hundred-revision blocks are archived by the same finalization.\n",
    ),
}


class FinalizationError(RuntimeError):
    """The metadata cannot be finalized or verified; nothing was changed."""


def fail(message: str) -> NoReturn:
    raise FinalizationError(message)


@dataclasses.dataclass(frozen=True)
class Transformation:
    base: str
    head: str
    previous_version: str
    version: str
    specification_revision: str | None
    files: dict[str, bytes]
    deletions: tuple[str, ...]
    additions: dict[str, bytes] = dataclasses.field(default_factory=dict)

    @property
    def headline(self) -> str:
        return COMMIT_HEADLINE.format(version=public_version_from_snapshot(self.version))

    @property
    def owned(self) -> list[str]:
        return sorted(set(self.files) | set(self.additions) | set(self.deletions))

    def report(self) -> str:
        lines = [
            f"BASE={self.base}",
            f"UNFINALIZED_HEAD={self.head}",
            f"PREVIOUS_VERSION={self.previous_version}",
            f"VERSION={self.version}",
            "SPECIFICATION_REVISION=" + (self.specification_revision or "unchanged"),
        ]
        lines += [f"MODIFIED={path}" for path in sorted(self.files)]
        lines += [f"ADDED={path}" for path in sorted(self.additions)]
        lines += [f"DELETED={path}" for path in self.deletions]
        lines.append(f"COMMIT_HEADLINE={self.headline}")
        return "\n".join(lines) + "\n"


# --------------------------------------------------------------------------
# Immutable Git object access. Candidate objects are data only.


def git(root: Path, *args: str, check: bool = True, env: dict[str, str] | None = None,
        data: bytes | None = None) -> subprocess.CompletedProcess[bytes]:
    """Run a credential-free Git command; never pass secrets through it."""
    result = subprocess.run(["git", *args], cwd=root, capture_output=True, env=env, input=data)
    if check and result.returncode != 0:
        fail("git " + " ".join(args) + " failed: "
             + result.stderr.decode("utf-8", "replace").strip())
    return result


def git_text(root: Path, *args: str) -> str:
    return git(root, *args).stdout.decode("utf-8").strip()


def commit(root: Path, revision: str, label: str) -> str:
    if not isinstance(revision, str) or FULL_SHA_RE.fullmatch(revision) is None:
        fail(f"{label} must be an exact 40-hex commit SHA: {revision!r}")
    kind = git(root, "cat-file", "-t", revision, check=False)
    if kind.returncode != 0 or kind.stdout.strip() != b"commit":
        fail(f"{label} {revision} is not an available commit object")
    return revision


def parents(root: Path, revision: str) -> list[str]:
    return git_text(root, "rev-list", "--parents", "-n", "1", revision).split()[1:]


def tree(root: Path, revision: str) -> str:
    return git_text(root, "rev-parse", revision + "^{tree}")


def is_ancestor(root: Path, ancestor: str, descendant: str) -> bool:
    result = git(root, "merge-base", "--is-ancestor", ancestor, descendant, check=False)
    if result.returncode not in (0, 1):
        fail("cannot establish ancestry: " + result.stderr.decode("utf-8", "replace").strip())
    return result.returncode == 0


def entries(root: Path, revision: str, path: str) -> dict[str, tuple[str, str, str]]:
    """Map name -> (mode, type, oid) for the direct entries of a tree path."""
    output = git(root, "ls-tree", "-z", "--full-tree", revision, "--", path + "/").stdout
    found: dict[str, tuple[str, str, str]] = {}
    for record in output.split(b"\0"):
        if not record:
            continue
        meta, _, name = record.partition(b"\t")
        mode, kind, oid = meta.decode("ascii").split(" ")
        relative = name.decode("utf-8", "strict")
        if not relative.startswith(path + "/"):
            fail(f"unexpected tree entry {relative!r} at {revision}")
        if relative in found:
            fail(f"duplicate tree entry {relative!r} at {revision}")
        found[relative] = (mode, kind, oid)
    return found


def blob_entry(root: Path, revision: str, path: str) -> tuple[str, str]:
    output = git(root, "ls-tree", "-z", "--full-tree", revision, "--", path).stdout
    records = [record for record in output.split(b"\0") if record]
    if len(records) != 1:
        fail(f"{path} is missing at {revision}")
    meta, _, name = records[0].partition(b"\t")
    mode, kind, oid = meta.decode("ascii").split(" ")
    if name.decode("utf-8") != path or kind != "blob" or mode != REGULAR_FILE_MODE:
        fail(f"{path} is not a regular file at {revision}")
    return mode, oid


def blob(root: Path, oid: str) -> bytes:
    return git(root, "cat-file", "blob", oid).stdout


def text_at(root: Path, revision: str, path: str) -> str:
    data = blob(root, blob_entry(root, revision, path)[1])
    try:
        return data.decode("utf-8", "strict")
    except UnicodeDecodeError:
        fail(f"{path} at {revision} is not valid UTF-8")


# --------------------------------------------------------------------------
# Pure transformation.


def next_patch_version(snapshot: str) -> str:
    try:
        public = public_version_from_snapshot(require_snapshot_version(snapshot))
    except ValueError as exc:
        fail(str(exc))
    major, minor, patch = public.split(".")
    return f"{major}.{minor}.{int(patch) + 1}-SNAPSHOT"


def series_version(root: Path, revision: str, path: str) -> str:
    match = SERIES_RE.fullmatch(text_at(root, revision, path))
    if match is None:
        fail(f"{path} at {revision} must contain exactly one line MAJOR.MINOR.0")
    return match.group(1)


def requested_series_version(root: Path, base: str, head: str, base_version: str) -> str | None:
    """Return the approved first snapshot of the series that head opens, if any."""
    if SERIES_REQUEST not in entries(root, head, IMPLEMENTATION_PENDING):
        return None
    if SERIES_REQUEST in entries(root, base, IMPLEMENTATION_PENDING):
        fail(f"{SERIES_REQUEST} is already present in the base; only the Pull Request that "
             "opens the series may add it")
    requested = series_version(root, head, SERIES_REQUEST)
    major, minor, _ = version_key(base_version)
    if version_key(requested) <= (major, minor, 0):
        fail(f"{SERIES_REQUEST} requests {requested}, but main is already at {base_version}; "
             "remove the request")
    if version_key(requested) != (major, minor + 1, 0):
        fail(f"{SERIES_REQUEST} requests {requested}, but the next minor series after "
             f"{base_version} starts at {major}.{minor + 1}.0")
    approved = series_version(root, base, SERIES_APPROVAL)
    if approved != requested:
        fail(f"{SERIES_REQUEST} requests {requested}, but the owner approval in "
             f"{SERIES_APPROVAL} of the base is {approved}")
    return requested + "-SNAPSHOT"


def root_version(pom: str, label: str) -> str:
    try:
        version = _pom_version_from_text(pom)
    except ValueError as exc:
        fail(f"{label}: {exc}")
    matches = list(PROJECT_VERSION_RE.finditer(pom))
    if len(matches) != 1 or matches[0].group(2) != version:
        fail(f"{label}: ambiguous or inconsistent root project version representation")
    return version


def increment_pom(pom: str, version: str, label: str) -> str:
    match = PROJECT_VERSION_RE.search(pom)
    updated = pom[: match.start(2)] + version + pom[match.end(2):]
    if root_version(updated, label) != version:
        fail(f"{label}: version transition did not produce {version}")
    return updated


def pending_fragments(root: Path, base: str, head: str, directory: str) -> list[tuple[str, str]]:
    """Return admitted (path, text) fragments of head in bytewise name order."""
    base_entries = entries(root, base, directory)
    head_entries = entries(root, head, directory)
    readme = directory + "/" + README
    if head_entries.get(readme, ("", "", ""))[:2] != (REGULAR_FILE_MODE, "blob"):
        fail(f"{readme} must be preserved as a regular file")
    for path, entry in base_entries.items():
        if path != readme and head_entries.get(path) != entry:
            fail(f"inherited pending fragment changed or removed: {path}")
    fragments = []
    for path in sorted(head_entries, key=os.fsencode):
        if path in (readme, SERIES_REQUEST):
            continue
        mode, kind, oid = head_entries[path]
        if kind != "blob" or mode != REGULAR_FILE_MODE:
            fail(f"pending entry is not a regular file: {path} ({mode} {kind})")
        if not path.endswith(".md"):
            fail(f"pending fragment must be a .md file: {path}")
        try:
            text = blob(root, oid).decode("utf-8", "strict")
        except UnicodeDecodeError:
            fail(f"pending fragment is not valid UTF-8: {path}")
        if text.startswith("﻿"):
            fail(f"pending fragment starts with a byte-order mark: {path}")
        if not text.strip():
            fail(f"empty changelog fragment: {path}")
        if FORBIDDEN_FRAGMENT_HEADING_RE.search(text):
            fail(f"fragment uses a level-1 or level-2 heading: {path}")
        fragments.append((path, text))
    return fragments


def require_unchanged_archives(root: Path, base: str, head: str) -> None:
    """Ordinary Pull Requests never modify, remove or create changelog archives."""
    for directory in ARCHIVE_DIRECTORIES:
        pending = directory + "/pending"
        before = {p: e for p, e in entries(root, base, directory).items() if p != pending}
        after = {p: e for p, e in entries(root, head, directory).items() if p != pending}
        if before != after:
            changed = sorted(p for p in set(before) | set(after) if before.get(p) != after.get(p))
            fail("changelog archives may change only through finalization: " + ", ".join(changed))


def migrate_introduction(path: str, text: str) -> str:
    old, new = INTRODUCTION_MIGRATIONS[path]
    count = text.count(old)
    if count > 1:
        fail(f"{path}: obsolete introduction occurs more than once")
    return text.replace(old, new, 1) if count == 1 else text


def specification_sections(changelog: str) -> list[tuple[tuple[int, int, int], int, int, int]]:
    """Return (revision, start, end, patch width) for every revision section.

    A section runs from its level-2 revision heading to the next level-2
    heading of any kind, or to the end of the file.
    """
    headings = [m.start() for m in LEVEL_TWO_HEADING_RE.finditer(changelog)] + [len(changelog)]
    sections = []
    for match in SPECIFICATION_SECTION_RE.finditer(changelog):
        end = next(offset for offset in headings if offset > match.start())
        revision = tuple(int(part) for part in match.groups())
        sections.append((revision, match.start(), end, len(match.group(3))))
    return sections


def archive_path(series: tuple[int, int], low: int, width: int) -> str:
    major, minor = series
    return (f"{SPECIFICATION_ARCHIVE_DIRECTORY}/PROTOS_SPEC_CHANGELOG-"
            f"{major}.{minor}.{low:0{width}d}-{major}.{minor}.{low + ARCHIVE_BLOCK - 1:0{width}d}.md")


def archive_completed_blocks(root: Path, head: str, changelog: str) -> tuple[str, dict[str, bytes]]:
    """Move completed hundred-revision blocks from the live file to new archives."""
    sections = specification_sections(changelog)
    if not sections:
        fail("no specification revision section found")
    newest = sections[0][0]
    series = newest[:2]
    seen = [revision for revision, *_ in sections]
    if len(seen) != len(set(seen)):
        fail("duplicate specification revision sections")
    ordered = [r for r in seen if r[:2] == series]
    if ordered != sorted(ordered, reverse=True):
        fail("specification revision sections are not in descending order")
    active = newest[2] // ARCHIVE_BLOCK
    blocks = sorted({r[2] // ARCHIVE_BLOCK for r in ordered if r[2] // ARCHIVE_BLOCK < active},
                    reverse=True)
    existing = entries(root, head, SPECIFICATION_ARCHIVE_DIRECTORY)
    additions: dict[str, bytes] = {}
    removals = []
    for block in blocks:
        low = block * ARCHIVE_BLOCK
        members = [s for s in sections if s[0][:2] == series and s[0][2] // ARCHIVE_BLOCK == block]
        expected = [(*series, patch) for patch in range(low + ARCHIVE_BLOCK - 1, low - 1, -1)]
        if [s[0] for s in members] != expected:
            fail(f"specification block {series[0]}.{series[1]}.{low}–{low + ARCHIVE_BLOCK - 1} "
                 "is incomplete, duplicated or malformed; refusing to archive it")
        positions = [sections.index(s) for s in members]
        if positions != list(range(positions[0], positions[0] + len(positions))):
            fail("completed specification block is not contiguous")
        widths = {s[3] for s in members}
        if len(widths) != 1:
            fail("inconsistent revision number widths in a completed block")
        path = archive_path(series, low, widths.pop())
        if path in existing:
            fail(f"archive {path} already exists while its revisions remain live")
        start, end = members[0][1], members[-1][2]
        title = path.rpartition("PROTOS_SPEC_CHANGELOG-")[2].removesuffix(".md").replace("-", "–")
        body = changelog[start:end].rstrip("\n") + "\n"
        additions[path] = (f"# Protos Language Specification Changelog — {title}\n\n"
                           "Archived from [`../PROTOS_SPEC_CHANGELOG.md`]"
                           "(../PROTOS_SPEC_CHANGELOG.md).\n\n" + body).encode("utf-8")
        removals.append((start, end, title, path))
    # Remove later sections first so earlier offsets stay valid, then insert
    # the index links oldest first, so the newest archive ends up first.
    for start, end, _, _ in sorted(removals, reverse=True):
        tail = changelog[end:]
        changelog = (changelog[:start] + tail) if tail else changelog[:start].rstrip("\n") + "\n"
    for _, _, title, path in sorted(removals, key=lambda item: item[3]):
        link = f"- [{title}]({path.removeprefix('spec/')})"
        if changelog.count(link + "\n") > 1:
            fail(f"archive link {link} occurs more than once")
        if link + "\n" not in changelog:
            first = ARCHIVE_LINK_RE.search(changelog)
            if first is None:
                fail("no historical specification changelog index found")
            changelog = changelog[:first.start()] + link + "\n" + changelog[first.start():]
    return changelog, additions


def newest_implementation_section(changelog: str) -> str | None:
    match = IMPLEMENTATION_HEADING_RE.search(changelog)
    return match.group(1) if match else None


def archive_closed_series(root: Path, head: str, changelog: str,
                          closed: str) -> tuple[str, dict[str, bytes]]:
    """Move every section of the closed series, byte for byte, to its new archive.

    Return the remaining introduction, which links the archive, and the archive.
    """
    series = version_key(closed)[:2]
    name = f"{series[0]}.{series[1]}"
    path = f"changelog/CHANGELOG-{name}.md"
    if path in entries(root, head, "changelog"):
        fail(f"archive {path} already exists while its series remains live")
    headings = list(IMPLEMENTATION_HEADING_RE.finditer(changelog))
    foreign = [m.group(1) for m in headings if version_key(m.group(1))[:2] != series]
    if not headings or foreign:
        fail(f"{IMPLEMENTATION_CHANGELOG} must contain only sections of the closed {name}.x "
             "series: " + (", ".join(foreign) or "no section found"))
    start = headings[0].start()
    introduction, sections = changelog[:start], changelog[start:]
    first = IMPLEMENTATION_ARCHIVE_LINK_RE.search(introduction)
    if first is None:
        fail("no historical implementation changelog index found")
    if f"({path})" in introduction:
        fail(f"{IMPLEMENTATION_CHANGELOG} already links {path}")
    introduction = (introduction[:first.start()] + f"- [{name}.x]({path})\n"
                    + introduction[first.start():])
    archive = (f"# Protos Implementation Changelog — {name}.x\n\n"
               "Archived from [`../CHANGELOG.md`](../CHANGELOG.md).\n\n" + sections)
    return introduction, {path: archive.encode("utf-8")}


def version_key(version: str) -> tuple[int, ...]:
    return tuple(int(part) for part in version.removesuffix("-SNAPSHOT").split("."))


def committer_date(root: Path, revision: str) -> str:
    seconds = int(git_text(root, "show", "-s", "--format=%ct", revision))
    return datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc).date().isoformat()


def calculate(root: Path, base: str, head: str) -> Transformation:
    """Return the complete expected finalization of head against base."""
    commit(root, base, "base")
    commit(root, head, "unfinalized head")
    if not is_ancestor(root, base, head):
        fail(f"base {base} is not an ancestor of unfinalized head {head}; "
             "update the Pull Request with current main first")

    base_version = root_version(text_at(root, base, POM), "base pom.xml")
    try:
        require_snapshot_version(base_version)
    except ValueError as exc:
        fail("base: " + str(exc))
    head_pom = text_at(root, head, POM)
    head_version = root_version(head_pom, "unfinalized pom.xml")
    if head_version != base_version:
        fail(f"unfinalized head project version {head_version} differs from base "
             f"{base_version}: the head already carries a version change or stale "
             "finalization; follow the recovery procedure in CONTRIBUTING.md")
    series = requested_series_version(root, base, head, base_version)
    version = series or next_patch_version(base_version)

    changelogs = {}
    for path in CHANGELOGS:
        before = text_at(root, base, path)
        if text_at(root, head, path) != before:
            fail(f"{path} was edited directly; record changes as pending fragments")
        changelogs[path] = migrate_introduction(path, before)
    require_unchanged_archives(root, base, head)

    implementation = pending_fragments(root, base, head, IMPLEMENTATION_PENDING)
    specification = pending_fragments(root, base, head, SPECIFICATION_PENDING)
    inherited = entries(root, base, IMPLEMENTATION_PENDING)
    if not any(path not in inherited for path, _ in implementation):
        fail("the Pull Request adds no implementation changelog fragment under "
             f"{IMPLEMENTATION_PENDING}/; every ordinary Pull Request requires one")

    public = public_version_from_snapshot(version)
    changelog = changelogs[IMPLEMENTATION_CHANGELOG]
    existing = [m.group(1) for m in IMPLEMENTATION_HEADING_RE.finditer(changelog)]
    if public in existing or version in existing:
        fail(f"{IMPLEMENTATION_CHANGELOG} already has a section {public}")
    newest = newest_implementation_section(changelog)
    if newest is None or version_key(newest) >= version_key(public):
        fail(f"newest {IMPLEMENTATION_CHANGELOG} section {newest} is not older than {public}")

    files: dict[str, bytes] = {}
    new_pom = increment_pom(head_pom, version, "finalized pom.xml")
    revision = None
    spec_changelog = changelogs[SPECIFICATION_CHANGELOG]
    additions: dict[str, bytes] = {}
    body = render_body(implementation)
    try:
        if series:
            introduction, additions = archive_closed_series(root, head, changelog, base_version)
            updated, label = f"{introduction}## {public}\n\n{body}", public
        else:
            updated, label = consolidate_implementation(changelog, body, new_pom)
        if label != public:
            fail(f"consolidated section {label} does not match {public}")
        files[IMPLEMENTATION_CHANGELOG] = updated.encode("utf-8")
        if specification:
            spec_changelog, revision = consolidate_specification(
                spec_changelog, render_body(specification), committer_date(root, head))
    except ConsolidationError as exc:
        fail(str(exc))
    spec_changelog, spec_additions = archive_completed_blocks(root, head, spec_changelog)
    additions = {**additions, **spec_additions}
    if spec_changelog != text_at(root, head, SPECIFICATION_CHANGELOG):
        files[SPECIFICATION_CHANGELOG] = spec_changelog.encode("utf-8")
    files[POM] = new_pom.encode("utf-8")
    deletions = tuple(path for path, _ in implementation + specification)
    if series:
        deletions += (SERIES_REQUEST,)
    return Transformation(base, head, base_version, version, revision, files, deletions, additions)


# --------------------------------------------------------------------------
# Verification of a finalized Pull Request.


def finalization_changes(root: Path, parent: str, head: str) -> dict[str, tuple[str, str]]:
    """Map path -> (status, new mode) for every change of the head commit."""
    output = git(root, "diff-tree", "-r", "-z", "--no-renames", "--no-commit-id",
                 "--raw", parent, head).stdout
    fields = output.split(b"\0")
    changes: dict[str, tuple[str, str]] = {}
    index = 0
    while index < len(fields) and fields[index]:
        meta = fields[index].decode("ascii").lstrip(":").split(" ")
        path = fields[index + 1].decode("utf-8")
        changes[path] = (meta[4], meta[1])
        index += 2
    return changes


def verify_finalization(root: Path, base: str, head: str) -> Transformation:
    """Verify that head is exactly one correct finalization commit."""
    commit(root, head, "finalized head")
    commit(root, base, "base")
    head_parents = parents(root, head)
    if len(head_parents) != 1:
        fail(f"finalized head {head} must have exactly one parent; "
             "append one separate metadata finalization commit")
    parent = head_parents[0]
    try:
        expected = calculate(root, base, parent)
    except FinalizationError as exc:
        fail(f"head {head} is not a valid finalization of its parent {parent}: {exc}. "
             "Missing finalization, a substantive commit after finalization, or stale "
             "metadata all require a fresh finalization against current main")
    changes = finalization_changes(root, parent, head)
    wanted = {path: ("M", REGULAR_FILE_MODE) for path in expected.files}
    wanted.update({path: ("A", REGULAR_FILE_MODE) for path in expected.additions})
    wanted.update({path: ("D", "000000") for path in expected.deletions})
    if changes != wanted:
        unexpected = sorted(p for p in set(changes) | set(wanted) if changes.get(p) != wanted.get(p))
        fail("finalization commit changes differ from the calculated transformation: "
             + ", ".join(unexpected))
    for path, data in {**expected.files, **expected.additions}.items():
        if blob(root, blob_entry(root, head, path)[1]) != data:
            fail(f"finalized {path} differs from the calculated bytes")
    actual = root_version(text_at(root, head, POM), "finalized pom.xml")
    if actual != expected.version:
        fail(f"finalized version {actual} is not the expected {expected.version}")
    newest = newest_implementation_section(text_at(root, head, IMPLEMENTATION_CHANGELOG))
    if newest != public_version_from_snapshot(expected.version):
        fail(f"newest implementation section {newest} does not match {expected.version}")
    for directory in PENDING_DIRECTORIES:
        left = set(entries(root, head, directory)) - {directory + "/" + README}
        if left:
            fail("unconsumed pending fragments: " + ", ".join(sorted(left)))
    return expected


def verify_pr(root: Path, base: str, head: str, candidate: str) -> Transformation:
    expected = verify_finalization(root, base, head)
    commit(root, candidate, "candidate")
    if parents(root, candidate) != [base, head]:
        fail(f"candidate {candidate} parents are not exactly base {base} and head {head}")
    if tree(root, candidate) != tree(root, head):
        fail("candidate tree differs from the finalized head tree; "
             "the Pull Request is not current with its base")
    return expected


# --------------------------------------------------------------------------
# Prospective validation candidate (never published).


def prospective_message(change: Transformation) -> str:
    return (f"{change.headline}\n\nProspective validation candidate; never published.\n"
            f"Base: {change.base}\nSubstantive-Head: {change.head}\n")


def prospective_commit(root: Path, base: str, head: str) -> tuple[Transformation, str, str]:
    """Write the deterministic prospective commit object; return (change, commit, tree).

    Only Git objects are written: an isolated temporary index builds the tree
    and ``commit-tree`` creates the commit with fixed metadata. No ref, branch,
    working tree, hook, signature or remote is touched, and the result does
    not depend on the host, the current time, the temporary path, the Git user
    configuration, the locale or the run attempt.
    """
    change = calculate(root, base, head)
    seconds = git_text(root, "show", "-s", "--format=%ct", head)
    if not seconds.isdigit():
        fail(f"invalid committer timestamp of {head}")
    name, email = PROSPECTIVE_IDENTITY
    with tempfile.TemporaryDirectory(prefix="protos-prospective-") as directory:
        environment = {
            key: value for key, value in os.environ.items()
            if not key.startswith(("GIT_AUTHOR_", "GIT_COMMITTER_", "GIT_INDEX_FILE", "LC_", "LANG"))
        }
        environment.update(
            GIT_INDEX_FILE=os.path.join(directory, "index"), LC_ALL="C", TZ="UTC",
            GIT_AUTHOR_NAME=name, GIT_AUTHOR_EMAIL=email, GIT_AUTHOR_DATE=f"@{seconds} +0000",
            GIT_COMMITTER_NAME=name, GIT_COMMITTER_EMAIL=email,
            GIT_COMMITTER_DATE=f"@{seconds} +0000")
        git(root, "read-tree", head, env=environment)
        for path, data in sorted({**change.files, **change.additions}.items()):
            oid = git(root, "hash-object", "-w", "--stdin", env=environment,
                      data=data).stdout.decode("ascii").strip()
            git(root, "update-index", "--add", "--cacheinfo",
                f"{REGULAR_FILE_MODE},{oid},{path}", env=environment)
        for path in change.deletions:
            git(root, "update-index", "--force-remove", "--", path, env=environment)
        built = git(root, "write-tree", env=environment).stdout.decode("ascii").strip()
        created = git(root, "-c", "commit.gpgSign=false", "-c", "i18n.commitEncoding=UTF-8",
                      "commit-tree", built, "-p", head, env=environment,
                      data=prospective_message(change).encode("utf-8")).stdout.decode("ascii").strip()
    if FULL_SHA_RE.fullmatch(created) is None or tree(root, created) != built:
        fail("prospective commit construction produced an invalid object")
    if verify_finalization(root, base, created) != change:
        fail("prospective tree is not the transformation expected by verify_finalization")
    return change, created, built


def verify_synthetic_candidate(root: Path, base: str, head: str, candidate: str) -> None:
    """The GitHub pull_request merge candidate is exactly base + head, tree of head."""
    for revision, label in ((base, "base"), (head, "head"), (candidate, "event candidate")):
        commit(root, revision, label)
    if parents(root, candidate) != [base, head]:
        fail(f"event candidate {candidate} parents are not exactly base {base} and head {head}")
    if not is_ancestor(root, base, head):
        fail(f"base {base} is not an ancestor of head {head}; update the Pull Request")
    if tree(root, candidate) != tree(root, head):
        fail("event candidate tree differs from the head tree; the Pull Request is not current")


def classify(root: Path, event: str, base: str, head: str, candidate: str) -> dict[str, object]:
    """Classify a CI candidate; an invalid candidate fails closed."""
    if event != "pull_request":
        commit(root, candidate, "selected revision")
        version = root_version(text_at(root, candidate, POM), "pom.xml")
        return {"mode": REVISION, "full": True, "base": "", "head": "", "candidate": candidate,
                "validatedCommit": candidate, "validatedTree": tree(root, candidate),
                "version": version}
    verify_synthetic_candidate(root, base, head, candidate)
    try:
        finalized = verify_finalization(root, base, head)
    except FinalizationError as not_finalized:
        try:
            change, created, built = prospective_commit(root, base, head)
        except FinalizationError as not_finalizable:
            fail(f"invalid candidate: not a valid finalization ({not_finalized}); "
                 f"not finalizable ({not_finalizable})")
        return {"mode": PROSPECTIVE, "full": True, "base": base, "head": head,
                "candidate": candidate, "validatedCommit": created, "validatedTree": built,
                "version": change.version}
    return {"mode": FINALIZED, "full": False, "base": base, "head": head,
            "candidate": candidate, "validatedCommit": "", "validatedTree": "",
            "version": finalized.version}


def encode_identity(identity: dict[str, object]) -> str:
    return json.dumps(identity, sort_keys=True, separators=(",", ":"))


def classification_outputs(identity: dict[str, object]) -> str:
    lines = [f"mode={identity['mode']}", f"full={str(identity['full']).lower()}",
             f"base={identity['base']}", f"head={identity['head']}",
             f"candidate={identity['candidate']}",
             f"validated_commit={identity['validatedCommit']}",
             f"validated_tree={identity['validatedTree']}",
             f"version={identity['version']}", f"identity={encode_identity(identity)}"]
    return "\n".join(lines) + "\n"


def materialize(root: Path, encoded: str, candidate: str) -> str:
    """Rebuild and check out, detached, the classified validated revision."""
    try:
        declared = json.loads(encoded)
    except ValueError:
        fail("invalid validated identity")
    if not isinstance(declared, dict) or declared.get("candidate") != candidate:
        fail("validated identity does not belong to this event candidate")
    mode = declared.get("mode")
    if mode not in (REVISION, PROSPECTIVE):
        fail(f"candidate mode {mode!r} must not run FULL validation lanes")
    event = "pull_request" if mode == PROSPECTIVE else "revision"
    actual = classify(root, event, str(declared.get("base")), str(declared.get("head")), candidate)
    if actual != declared:
        fail("independent reconstruction differs from the classified validated identity")
    validated = str(actual["validatedCommit"])
    if mode == PROSPECTIVE:
        git(root, "-c", "core.hooksPath=/dev/null", "-c", "advice.detachedHead=false",
            "checkout", "--quiet", "--detach", validated)
    if git_text(root, "rev-parse", "HEAD") != validated:
        fail("checked-out commit is not the validated commit")
    if tree(root, "HEAD") != actual["validatedTree"]:
        fail("checked-out tree is not the validated tree")
    if git_text(root, "status", "--porcelain=v1", "--untracked-files=no"):
        fail("validated checkout has tracked modifications")
    return f"PROTOS_VALIDATED_REVISION={validated}\n"


# --------------------------------------------------------------------------
# Human-executed local application.


def require_plain_directories(root: Path, path: str) -> None:
    """Every ancestor directory of path must be an ordinary directory."""
    current = root
    for part in Path(path).parts[:-1]:
        current = current / part
        if current.is_symlink() or not current.is_dir():
            fail(f"{current.relative_to(root)} is not an ordinary directory")


def working_bytes(root: Path, path: str) -> bytes | None:
    require_plain_directories(root, path)
    target = root / path
    if target.is_symlink():
        fail(f"{path} is a symbolic link in the working tree")
    if not target.exists():
        return None
    if not target.is_file():
        fail(f"{path} is not a regular file in the working tree")
    return target.read_bytes()


def write_atomically(path: Path, data: bytes) -> None:
    """Replace or create path; an existing file keeps its mode, a new one is 0644."""
    mode = path.stat().st_mode & 0o777 if path.exists() else 0o644
    handle, temporary = tempfile.mkstemp(prefix="." + path.name + ".", dir=path.parent)
    try:
        with os.fdopen(handle, "wb") as stream:
            stream.write(data)
        os.chmod(temporary, mode)
        os.replace(temporary, path)
    except BaseException:
        if os.path.exists(temporary):
            os.unlink(temporary)
        raise


def staged_paths(root: Path, paths: list[str]) -> list[str]:
    output = git(root, "diff", "--cached", "--name-only", "-z", "HEAD", "--", *paths).stdout
    return sorted(name.decode("utf-8") for name in output.split(b"\0") if name)


def apply(root: Path, base: str, head: str) -> str:
    actual = git_text(root, "rev-parse", "HEAD")
    if actual != head:
        if parents(root, actual) == [head]:
            verify_finalization(root, base, actual)
            return f"ALREADY_FINALIZED={actual}\n"
        fail(f"checkout HEAD {actual} is not the unfinalized head {head}")
    expected = calculate(root, base, head)
    owned = expected.owned
    for directory in (*PENDING_DIRECTORIES, SPECIFICATION_ARCHIVE_DIRECTORY):
        require_plain_directories(root, directory + "/entry")
        if (root / directory).is_symlink() or not (root / directory).is_dir():
            fail(f"{directory} is not an ordinary directory")
    staged = staged_paths(root, [*owned, *PENDING_DIRECTORIES, SPECIFICATION_ARCHIVE_DIRECTORY])
    if staged:
        fail("staged changes affect finalization metadata paths: " + ", ".join(staged))
    committed = {path: (blob(root, blob_entry(root, head, path)[1])
                        if path not in expected.additions else None) for path in owned}
    current = {path: working_bytes(root, path) for path in owned}
    target = {**expected.files, **expected.additions}
    target.update({path: None for path in expected.deletions})
    for directory in PENDING_DIRECTORIES:
        tracked = set(entries(root, head, directory))
        listed = {directory + "/" + name for name in os.listdir(root / directory)}
        untracked = listed - tracked
        if untracked:
            fail(f"untracked entries in {directory}: " + ", ".join(sorted(untracked)))
    if current == target:
        return "ALREADY_APPLIED\n" + expected.report()
    modified = [path for path in owned if current[path] != committed[path]]
    if modified:
        fail("owned metadata paths have local modifications or an incomplete previous "
             "application: " + ", ".join(modified))
    for path, data in target.items():
        if data is not None:
            write_atomically(root / path, data)
    for path in expected.deletions:
        (root / path).unlink()
    return "MODE=applied\n" + expected.report()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("preview", "apply", "verify-pr", "verify-finalization", "classify"):
        command = commands.add_parser(name)
        command.add_argument("--base", required=name != "classify", default="")
        command.add_argument("--head", required=name != "classify", default="")
        if name in ("verify-pr", "classify"):
            command.add_argument("--candidate", required=True)
        if name == "classify":
            command.add_argument("--event", required=True)
    command = commands.add_parser("materialize")
    command.add_argument("--identity", required=True)
    command.add_argument("--candidate", required=True)
    parser.add_argument("--root", type=Path, default=ROOT, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    try:
        if args.command == "preview":
            sys.stdout.write(calculate(args.root, args.base, args.head).report())
        elif args.command == "apply":
            sys.stdout.write(apply(args.root, args.base, args.head))
        elif args.command == "verify-finalization":
            verified = verify_finalization(args.root, args.base, args.head)
            sys.stdout.write(f"FINALIZATION=PASS\nVERSION={verified.version}\n")
        elif args.command == "classify":
            sys.stdout.write(classification_outputs(
                classify(args.root, args.event, args.base, args.head, args.candidate)))
        elif args.command == "materialize":
            sys.stdout.write(materialize(args.root, args.identity, args.candidate))
        else:
            verified = verify_pr(args.root, args.base, args.head, args.candidate)
            sys.stdout.write(f"FINALIZATION=PASS\nVERSION={verified.version}\n")
    except (FinalizationError, OSError) as exc:
        print(f"integration metadata {args.command} failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
