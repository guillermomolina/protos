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
revision only by the integration finalization of the Pull Request that carries
them (`tools/merge_metadata/finalize.py`), published only after the complete
FULL validation of its prospective finalized candidate has passed; until then
the fragments stay here unchanged. A Pull Request without fragments here assigns no
revision. The revision date is the UTC calendar date of the committer
timestamp of the unfinalized Pull Request head. A normative change also adds
the implementation fragment every Pull Request requires under
`../../../changelog/pending/`. The same finalization archives every completed
hundred-revision block into a new file under `spec/changelog/` without
assigning a revision; archives are never edited by hand. This README is never
consumed.

See `spec/AGENTS.md` for the complete policy.
