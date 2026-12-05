# Pending specification changelog fragments

Each normative specification change that requires a changelog entry adds one
ordinary Markdown file here, in the same commit as the normative edits.

These fragments are non-normative historical descriptions of approved
normative changes. Normative documents are authoritative as soon as they are
integrated; a pending fragment neither defers nor grants normative authority.

- Use a meaningful, unique file name ending in `.md`, such as `D277-R1.md` or
  `D279.md`.
- Start with a `### <ID> — <title>` heading followed by bullets, as in the
  entries of `../../PROTOS_SPEC_CHANGELOG.md`, and identify the normative
  documents or domains actually changed.
- Do not use `#` or `##` headings and do not assign a specification revision.

Fragments are moved into `spec/PROTOS_SPEC_CHANGELOG.md` as one new global
revision only by an explicit consolidation, normally during release
preparation:

```sh
python3 dist/consolidate_changelog.py specification           # preview
python3 dist/consolidate_changelog.py specification --apply   # consolidate
```

See `spec/AGENTS.md` for the complete policy.
