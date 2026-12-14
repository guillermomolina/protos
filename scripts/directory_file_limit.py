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

"""Deterministic directory-file inventory for I103.

The canonical inventory is the Git index (the CI policy). The optional
prospective inventory additionally reflects working-tree deletions, type
changes and non-ignored untracked regular files, for local validation before
staging. Neither inventory writes the Git index.
"""

from __future__ import annotations

import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys


LIMIT = 30
UPSTREAM_PREFIX = (
    "protos/tests/conformance/library/toml/"
    "official/upstream/v2.2.0/"
)
# Pending changelog fragments are drained by each PR's integration
# finalization (GITHUB034); they may still accumulate transiently (several
# fragments per PR, inherited fragments during migration), so ordinary PRs
# must not fail because of their number. Only these exact directories are exempt, not their descendants.
PENDING_FRAGMENT_DIRECTORIES = frozenset(
    ("changelog/pending", "spec/changelog/pending")
)
REGULAR_MODES = frozenset(("100644", "100755"))
OTHER_MODES = frozenset(("120000", "160000"))
HEX_SHA = re.compile(r"(?:[0-9a-f]{40}|[0-9a-f]{64})\Z")


class InventoryError(RuntimeError):
    """Invalid or unavailable Git inventory."""


def _validate_path(name: bytes, kind: str) -> bytes:
    if not name or name.startswith(b"/") or b"\0" in name:
        raise InventoryError(f"invalid {kind} path")
    parts = name.split(b"/")
    if any(part in (b"", b".", b"..") for part in parts):
        raise InventoryError(f"invalid {kind} path components")
    return name


def _records(data: bytes, kind: str) -> list[bytes]:
    """Split strictly NUL-terminated Git output into records."""
    if not isinstance(data, bytes):
        raise InventoryError(f"{kind} output must be bytes")
    if not data:
        return []
    if not data.endswith(b"\0"):
        raise InventoryError(f"unterminated {kind} record")
    return data[:-1].split(b"\0")


def _index_modes(data: bytes) -> dict[bytes, str]:
    """Validated canonical index mapping of path bytes to Git mode."""
    if not isinstance(data, bytes):
        raise InventoryError("Git index output must be bytes")

    modes: dict[bytes, str] = {}
    records = data.split(b"\0")
    if records[-1] == b"":
        records.pop()

    for record in records:
        metadata, separator, name = record.partition(b"\t")
        if not separator or not name:
            raise InventoryError("malformed Git index record")

        fields = metadata.split(b" ")
        if len(fields) != 3:
            raise InventoryError("malformed Git index metadata")

        try:
            mode, sha, stage = (
                item.decode("ascii", "strict") for item in fields
            )
        except UnicodeDecodeError as exc:
            raise InventoryError("non-ASCII Git index metadata") from exc

        if mode not in REGULAR_MODES | OTHER_MODES:
            raise InventoryError("unsupported index mode: " + mode)
        if not HEX_SHA.fullmatch(sha):
            raise InventoryError("invalid index object id")
        if stage != "0":
            raise InventoryError("unmerged Git index entry")
        if name in modes:
            raise InventoryError("duplicate Git index entry")

        modes[_validate_path(name, "tracked")] = mode

    return modes


def _count(modes: dict[bytes, str]) -> dict[str, int]:
    """Sole owner of the direct, nonrecursive regular-file counting policy."""
    counts: Counter[str] = Counter()
    for name, mode in modes.items():
        if mode not in REGULAR_MODES:
            continue

        path = os.fsdecode(name)
        if path.startswith(UPSTREAM_PREFIX):
            continue

        directory = path.rpartition("/")[0] or "."
        if directory in PENDING_FRAGMENT_DIRECTORIES:
            continue
        counts[directory] += 1

    return dict(counts)


def parse_index(data: bytes) -> dict[str, int]:
    return _count(_index_modes(data))


def _git(repo: Path | str, *args: str) -> bytes:
    """Run one read-only Git command; any failure is an InventoryError."""
    command = ["git", "--no-optional-locks", "-C", str(repo), *args]
    try:
        result = subprocess.run(
            command, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, check=False,
        )
    except OSError as exc:
        raise InventoryError(f"Git unavailable: {exc}") from exc

    if result.returncode:
        message = result.stderr.decode(
            "utf-8", "replace"
        ).strip()
        raise InventoryError(
            f"Git {args[0]} inventory failed: {message}"
        )

    return result.stdout


def _index(repo: Path | str) -> dict[bytes, str]:
    return _index_modes(
        _git(repo, "ls-files", "--cached", "--stage", "-z")
    )


def _apply_worktree_changes(modes: dict[bytes, str], data: bytes) -> None:
    """Apply index-to-working-tree deletions and type changes in place.

    Expects ``git diff --raw -z --diff-filter=DT`` output: each change is a
    ``:srcmode dstmode srcsha dstsha status`` record followed by one path.
    """
    records = _records(data, "Git raw diff")
    if len(records) % 2:
        raise InventoryError("malformed Git raw diff record")

    for metadata, name in zip(records[0::2], records[1::2]):
        if not metadata.startswith(b":"):
            raise InventoryError("malformed Git raw diff metadata")
        fields = metadata[1:].split(b" ")
        if len(fields) != 5:
            raise InventoryError("malformed Git raw diff metadata")
        try:
            source, target, source_sha, target_sha, status = (
                item.decode("ascii", "strict") for item in fields
            )
        except UnicodeDecodeError as exc:
            raise InventoryError(
                "non-ASCII Git raw diff metadata"
            ) from exc

        if not (HEX_SHA.fullmatch(source_sha)
                and HEX_SHA.fullmatch(target_sha)):
            raise InventoryError("invalid Git raw diff object id")
        _validate_path(name, "changed")
        if modes.get(name) != source:
            raise InventoryError("Git raw diff does not match the index")

        if status == "D":
            if target != "000000":
                raise InventoryError("inconsistent Git raw diff deletion")
            del modes[name]
        elif status == "T":
            if (target == source
                    or target not in REGULAR_MODES | OTHER_MODES):
                raise InventoryError(
                    "inconsistent Git raw diff type change"
                )
            modes[name] = target
        else:
            raise InventoryError(
                "unexpected Git raw diff status: " + status
            )


def _add_untracked(
    modes: dict[bytes, str], root: Path, data: bytes
) -> None:
    """Admit every non-ignored untracked regular file in place.

    Git reports embedded repositories as ``directory/`` entries; they are not
    traversed. Symlinks are never followed: only ``lstat`` regular files are
    admitted, so directories, symlinks, FIFOs and other entries never count.
    """
    for name in _records(data, "Git untracked"):
        if name.endswith(b"/"):
            _validate_path(name[:-1], "untracked")
            continue
        _validate_path(name, "untracked")
        if name in modes:
            raise InventoryError("untracked path is already indexed")
        try:
            status = os.lstat(root / os.fsdecode(name))
        except OSError as exc:
            raise InventoryError(
                f"cannot inspect untracked path: {exc}"
            ) from exc
        if stat.S_ISREG(status.st_mode):
            modes[name] = "100644"


def inventory(
    repo: Path | str = ".", *, prospective: bool = False
) -> dict[str, int]:
    """Direct regular-file counts per directory.

    The default is the canonical Git-index inventory. The prospective
    inventory starts from the same validated index, applies working-tree
    deletions and type changes reported by Git, and conservatively treats
    every non-ignored untracked regular file as a potential addition, because
    the working tree cannot tell which subset will eventually be staged.
    Ignored files are excluded through Git's standard exclude rules.
    """
    if not prospective:
        return _count(_index(repo))

    top = _git(repo, "rev-parse", "--show-toplevel")
    if len(top) < 2 or not top.endswith(b"\n") or b"\n" in top[:-1]:
        raise InventoryError("malformed Git top-level directory")
    root = Path(os.fsdecode(top[:-1]))

    modes = _index(root)
    _apply_worktree_changes(modes, _git(
        root, "diff", "--raw", "--no-renames", "--no-abbrev",
        "--no-ext-diff", "--no-textconv", "--diff-filter=DT", "-z", "--",
    ))
    _add_untracked(modes, root, _git(
        root, "ls-files", "--others", "--exclude-standard", "-z",
    ))
    return _count(modes)


def ordered(counts: dict[str, int]):
    return sorted(counts.items(), key=lambda item: os.fsencode(item[0]))


def violations(counts: dict[str, int]):
    return [
        (path, count)
        for path, count in ordered(counts)
        if count > LIMIT
    ]


def render(
    counts: dict[str, int], mode: str, *, prospective: bool = False
) -> bool:
    offenders = violations(counts)
    if prospective:
        print("INVENTORY=PROSPECTIVE")
    print(f"DIRECT_FILE_LIMIT={LIMIT}")
    print(f"APPLICABLE_DIRECTORIES={len(counts)}")
    label = "PROSPECTIVE" if prospective else "TRACKED"
    print(f"{label}_REGULAR_FILES={sum(counts.values())}")
    print(f"VIOLATING_DIRECTORIES={len(offenders)}")

    for path, count in offenders:
        escaped = json.dumps(path, ensure_ascii=True)
        print(f"VIOLATION count={count} directory={escaped}")

    status = "VIOLATIONS" if offenders else "PASS"
    print(f"STATUS={status}")
    return not offenders


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description="Check direct tracked regular files per directory"
    )
    parser.add_argument(
        "mode", choices=("report", "check")
    )
    parser.add_argument("--repo", default=".")
    parser.add_argument(
        "--prospective", action="store_true",
        help="also apply working-tree deletions and non-ignored untracked "
        "regular files (read-only local validation before staging)",
    )
    args = parser.parse_args(argv)

    try:
        counts = inventory(Path(args.repo), prospective=args.prospective)
    except InventoryError as exc:
        print(f"DIRECTORY_FILE_LIMIT_ERROR: {exc}", file=sys.stderr)
        return 2

    passed = render(counts, args.mode, prospective=args.prospective)
    return 0 if (passed or args.mode == "report") else 1


if __name__ == "__main__":
    raise SystemExit(main())
