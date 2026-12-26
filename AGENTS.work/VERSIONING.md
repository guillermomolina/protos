# Implementation versioning and changelog

GITHUB034 per-integration versioning supersedes the GITHUB028 release-cycle
versioning, which itself superseded the former per-commit policy. Historical
entries written under earlier policies remain unchanged, and the
consolidated changelog may lack sections for versions opened under GITHUB028.

The Maven project version on `main` is always one canonical
`MAJOR.MINOR.PATCH-SNAPSHOT`. Every successfully integrated ordinary Pull
Request increments the root PATCH component exactly once and adds exactly one
matching `## MAJOR.MINOR.PATCH` section to the root `CHANGELOG.md`. The
version changes only through:

- that per-integration finalization (`tools/merge_metadata/finalize.py`);
- the existing release-candidate transition `V-SNAPSHOT` → `V`, applied to the
candidate only (`AGENTS.work/RELEASE.md`); and
- an owner-approved minor series transition, performed by the same finalization
  ("Opening a minor series" below). A major transition has no tool and needs an
  explicitly owner-approved migration.

Ordinary development MUST NOT modify `pom.xml` to advance the version, MUST
NOT reserve or predict future versions, and MUST NOT edit the root
`CHANGELOG.md`. Failed, stale, conflicting, cancelled or abandoned Pull
Requests consume no version on `main` and leave their own branch unchanged:
a prospective version calculated inside an isolated validation workspace is
not a published version, and the actual PR version, changelogs and pending
fragments change only after all required FULL validation has passed.

Every ordinary Pull Request, including documentation, governance,
specification, test and infrastructure-only Pull Requests, MUST add at least
one independent Markdown fragment under `changelog/pending/` describing its
notable changes in English (see `changelog/pending/README.md`):

- use a meaningful, unique file name ending in `.md`; a work identifier such
as `PERF059.md` or `LIB034-A.md` is convenient but not required, and
familyless changes choose any descriptive name;
- write the content a `CHANGELOG.md` entry would have; no front matter, dates,
SHAs or other metadata, and no `#`/`##` headings;
- one change may add one or several fragments; it never edits another
change's fragment or any shared index; and
- add the fragment together with the substantive change, normally in the
commit that introduces it.

Normative specification changes additionally use `spec/changelog/pending/`
(`spec/AGENTS.md`); the global specification revision stays independent.

Local development and local validation (complete applicable focal checks,
then `make check-all`) precede integration finalization. The lifecycle is:

1. develop the substantive PR with independent pending fragments, updating it
against current `main` when necessary;
2. the `CI` `classify` job calculates the prospective metadata without
publishing it, and every FULL lane validates exactly that deterministic
prospective commit (`protos-pr-validation`);
3. after verified successful FULL evidence for the exact base and substantive
head, and a recheck of `main`, the PR identity, its head and the queue,
finalization publishes one separate metadata commit appended after the
substantive commits;
4. the lightweight required `protos-pr-exhaustive` acceptance verifies that
the published commit is exactly the tested prospective transformation, and
only then may native Auto-merge integrate.

The human-executed preview/apply contract remains:

```sh
python3 tools/merge_metadata/finalize.py preview --base <main SHA> --head <PR head SHA>
python3 tools/merge_metadata/finalize.py apply --base <main SHA> --head <PR head SHA>
```

It calculates, from immutable Git objects only, the PATCH increment (every
other POM byte preserved), one new `CHANGELOG.md` section containing every
pending implementation fragment in bytewise file-name order, a new
specification revision only when normative fragments are pending, the
deterministic archiving of every completed hundred-revision specification
block (`spec/AGENTS.md`; archiving alone assigns no revision), and the
deletion of exactly the consumed fragments. Ordinary Pull Requests MUST NOT
modify, remove or create changelog archives under `changelog/` or
`spec/changelog/`; only the calculated archive addition of finalization may
create a new one. For eligible maintainer Pull
Requests the trusted coordinator in `.github/workflows/auto-rebase.yml`
appends this commit automatically, only after
`tools/merge_metadata/evidence.py` has verified successful prospective FULL
evidence for the exact current head and `main`; external and bootstrap Pull
Requests are finalized by the human with `apply` and an ordinary commit, which
may be pushed only after
`python3 tools/merge_metadata/evidence.py prospective --pr N --base <main SHA> --head <PR head SHA>`
succeeds. The required `protos-pr-exhaustive` check exists only as the
acceptance job of a validly finalized candidate; it is absent or failing for
an unfinalized, invalid, stale or unproven candidate. No metadata commit is
ever created on `main`, and integration into `main` runs no further test
suite.

### Opening a minor series
<!-- GITHUB039 -->

A Pull Request opens the next implementation minor series only when it adds
`changelog/pending/NEXT_SERIES`, whose only content is one line with the first
version of that series, such as `0.5.0`. Only the owner can approve it. The
approval is the version in `tools/merge_metadata/approved_series.txt` on `main`:
finalization reads it from the Pull Request base, so it must be integrated
earlier and a Pull Request cannot approve itself. Agents MUST NOT change that
file or add a request without an explicit owner decision.

The Pull Request still needs an ordinary fragment. Its finalization, with the
same prospective validation, evidence and acceptance as any other:

- sets `MAJOR.(MINOR+1).0-SNAPSHOT`;
- moves all sections of the closed series unchanged to a new
  `changelog/CHANGELOG-X.Y.md` and links it from the root `CHANGELOG.md`;
- starts the root `CHANGELOG.md` with the `X.(Y+1).0` section; and
- deletes the request together with the fragments.

A malformed or unapproved request, one for any other version, one that `main`
has already satisfied, or an existing archive fails closed and changes nothing.
The next ordinary Pull Request becomes `X.(Y+1).1`.

### Implementation changelog archive discipline

The root `CHANGELOG.md` is the only live consolidated implementation
changelog. Consolidated sections are added there only by integration
finalization, never directly to archive files under `changelog/`. The
`changelog/pending/` directory holds transient fragments, not archives.

The `CHANGELOG-X.Y.md` files under `changelog/` are historical archives. They
MUST NOT be modified by ordinary implementation, bug-fix, library, tool, test,
performance, release, or documentation work. Editing an archived changelog requires an explicit
changelog-archive maintenance task whose purpose includes that historical edit.

The archive layout follows implementation version series:

- `CHANGELOG.md` contains the current implementation series;
- each `changelog/CHANGELOG-X.Y.md` contains the closed `X.Y.x` series.

The finalization that opens a minor series archives the closed one as a whole
and leaves the root `CHANGELOG.md` as the live file for the new series. Do not
move or rewrite historical entries as part of unrelated work.

Because fragments are independent files, concurrent changes need no
changelog reconciliation during development: a change adds its fragment
together with its substantive delta, and only the single finalization commit
after successful FULL validation assigns the version and consolidates. An
update from a newer `main` after finalization requires recovery, fresh FULL
validation and a fresh finalization (`CONTRIBUTING.md`). The rules on unrelated dirty work and
explicit staging still apply.
