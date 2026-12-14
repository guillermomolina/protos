<!-- GITHUB002-C HYBRID-PR-TEMPLATE -->
## Summary

What problem does this change address, and what is the resulting behavior or
project-state change?

## Issue linkage

Leaf Issue completed by this PR:

- `Closes #...` / `Fixes #...` / `Resolves #...`, **only** if merge fully
  satisfies that Issue; or
- `Refs #...` when the Issue must remain open.

Parent/related work:

- `Refs #...`

Do not use a closing keyword for a parent merely because one child/slice lands.

## Scope and authority

List the important specification, design, documentation, or implementation
constraints that govern this change. Write `N/A` when genuinely not applicable.

## Local validation

List the exact focused/static/full checks run on the candidate branch and their
results. Do not describe skipped validation as passing validation.

## CI and merge readiness

Every Pull Request must first pass the exhaustive remote `FULL` validation of
its prospective finalized candidate (`protos-pr-validation`, which alone never
authorizes a merge); the metadata finalization is published only afterwards,
and the required `protos-pr-exhaustive` check then verifies that exact evidence
without running tests again. Do not treat this PR as published until it is
merged into `main`.

- [ ] `protos-pr-validation` succeeded for the unfinalized head on current `main` before any finalization commit was published.
- [ ] `protos-pr-exhaustive` is green, or is still pending and this PR is not being merged yet.
- [ ] The branch is current with `main`, its last commit is the finalization commit, and the green check belongs to that finalized current-base candidate; a stale or prematurely finalized branch was recovered, updated, revalidated and refinalized.
- [ ] Review conversations that block merge are resolved.

## Review

Describe meaningful review performed for substantive changes, including any
independent review context when applicable.

## AI assistance

Choose or describe the closest fit:

- [ ] none or incidental
- [ ] substantial
- [ ] fully generated
- [ ] other / explained below

Prompts, transcripts, token counts, and model-by-model logs are not required.

## Known limitations or deferred work

List anything deliberately left out, or write `None`.

## Checklist

- [ ] I read the applicable `AGENTS.md` and `CONTRIBUTING.md`.
- [ ] I started from current repository state rather than relying on an old SHA or historical behavior.
- [ ] I kept unrelated changes out of this Pull Request.
- [ ] I linked the correct leaf Issue and used closing keywords only when merge truly completes it.
- [ ] I referenced parents/related work without accidentally closing them.
- [ ] I ran and reported the applicable focal checks and `make check-all`.
- [ ] I updated documentation/specification owners when the change requires it.
- [ ] I added at least one implementation changelog fragment under `changelog/pending/` (required for every ordinary PR, including documentation, governance, specification, test and infrastructure-only changes).
- [ ] When the change is normative, I added a specification fragment under `spec/changelog/pending/`.
- [ ] I did not edit `pom.xml` versions or the consolidated changelogs; one separate finalization commit performs the version increment and consolidation only after successful FULL validation (automatically for eligible maintainer PRs, otherwise with `tools/merge_metadata/finalize.py apply` after `tools/merge_metadata/evidence.py prospective` succeeds).
- [ ] I understand that opening this PR is not publication; merge into `main` is the publication event.
- [ ] I have the right to contribute the submitted material.
