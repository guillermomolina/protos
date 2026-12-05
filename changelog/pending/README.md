# Pending implementation changelog fragments

Each change that requires an implementation changelog entry adds one ordinary
Markdown file here, in the same commit as the change. Independent changes add
independently named files, so they never conflict over shared metadata.

- Use a meaningful, unique file name ending in `.md`, such as `PERF059.md`,
  `LIB034-A.md` or `PERF059-followup.md`. A work identifier is convenient but
  not required.
- Write the same English content a `CHANGELOG.md` entry would have, usually
  one or more `- ` bullets. No front matter, dates, SHAs or other metadata.
- Do not use `#` or `##` headings; `###` and deeper are fine.
- Do not edit `CHANGELOG.md` or `pom.xml` in ordinary changes.

Fragments are moved into `CHANGELOG.md` only by an explicit release-maintenance
consolidation, normally during release preparation:

```sh
python3 dist/consolidate_changelog.py implementation           # preview
python3 dist/consolidate_changelog.py implementation --apply   # consolidate
```

See `AGENTS.work/IMPLEMENTATION.md` for the complete policy.
