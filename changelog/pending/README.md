# Pending implementation changelog fragments

Every ordinary Pull Request, including documentation, governance,
specification, test and infrastructure-only Pull Requests, adds at least one
ordinary Markdown file here, normally in the commit that introduces the
change. Independent changes add independently named files, so they never
conflict over shared metadata.

- Use a meaningful, unique file name ending in `.md`, such as `PERF059.md`,
  `LIB034-A.md` or `PERF059-followup.md`. A work identifier is convenient but
  not required.
- Write the same English content a `CHANGELOG.md` entry would have, usually
  one or more `- ` bullets. No front matter, dates, SHAs or other metadata.
- Do not use `#` or `##` headings; `###` and deeper are fine.
- Do not edit `CHANGELOG.md` or `pom.xml` in ordinary changes.

Fragments are moved into `CHANGELOG.md` only by integration finalization,
one separate metadata commit appended to each Pull Request after the complete
FULL validation of its prospective finalized candidate has passed; a failed or
unfinished validation leaves the fragments and the version untouched. It
increments the root Maven PATCH version once and consolidates every pending
fragment, in bytewise file-name order, into one new section named after that
version. Eligible maintainer Pull Requests are finalized automatically;
otherwise, after the successful FULL run, the human runs:

```sh
python3 tools/merge_metadata/evidence.py prospective --pr <N> --base <main SHA> --head <PR head SHA>
python3 tools/merge_metadata/finalize.py preview --base <main SHA> --head <PR head SHA>
python3 tools/merge_metadata/finalize.py apply --base <main SHA> --head <PR head SHA>
```

A Pull Request opens the next implementation minor series only when it adds
`changelog/pending/NEXT_SERIES`, whose only content is one line with the first
version of that series, such as `0.5.0`. The file is not a fragment: the
Pull Request still needs one. Only the owner can approve a series, beforehand,
in `tools/merge_metadata/approved_series.txt` on `main`; without that approval
the Pull Request cannot be finalized. See "Opening a minor series" in
`AGENTS.work/VERSIONING.md`.

This README is never consumed.

See `AGENTS.work/VERSIONING.md` for the complete policy.
