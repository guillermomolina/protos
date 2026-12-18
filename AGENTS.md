# Protos

Investigate and edit in scope. Read incrementally, no broad scans. Report
unrelated issues. English for development content. No subagents unless asked.

Use only read-only local commands for inspection (including Git status, diff and log). The human runs builds, tests,
programs, checks, installs, publication and all state-changing or remote Git.
Give the smallest exact command and wait for results. Never assume success.
Only governed live GitHub Issue/Project coordination is agent-executable.

## Routing

Choose one primary `AGENTS.work/<NAME>.md` by ID or intent. Add other
families only for overlapping work. Skills are optional shortcuts.

- DESIGN — D/PLAT/UPSTREAM, unresolved semantics or architecture
- AUDIT — AUD, audits
- IMPLEMENTATION — I/CLI/DIST/LM, other implementation
- BUG — defects and regressions
- DOCUMENTATION — DOC, docs
- PERFORMANCE — PERF, optimization
- LIBRARY — LIB, Standard Library
- TOOL — bundled tools and standalone apps
- TEST — tests
- INCUBATOR — INC, exploration only
- COORDINATION — GitHub Issues, Project, allocation and closure
- RELEASE — release work

Also load when applicable, relative to AGENTS.work/:

- Code or test changes → IMPLEMENTATION.md. Spec lookup → SPEC_MAP.md.
- Validation planning and handoff → VALIDATION.md. Cheapest checks first.
- GitHub, durable records or publication → PUBLICATION.md.
- Project boundaries, contribution policy or durable records → WORKFLOW.md.
- Source licensing, durable records or explicit references → REFERENCE.md.

Apply spec/AGENTS.md, src/AGENTS.md and protos/AGENTS.md when working in those trees.
Production Java must follow the inviolable Truffle precedent in src/AGENTS.md.
Scoped rules may only strengthen these rules. AGENTS files govern skills.
Stop and report conflicts.

## Authority and investigation

Only normative spec/ text defines Protos. Report ambiguity and ask the
owner. Changes to semantics, syntax, public behavior or APIs, compatibility
or durable architecture require explicit owner approval via DESIGN.md.
Implementation requests grant none. Reopen ratified decisions only with
conflicting repository evidence and owner approval.

For non-behavioral wording, comments, formatting or mechanical renames, inspect
touched files and applicable instructions. For observable changes or
production Java logic, first inspect the governing decision if any,
normative owners, affected code and tests, and relevant implementation
blockers. Derive constraints before designing. Report files and constraints.

## Delivery

Every ordinary PR adds a fragment per changelog/pending/README.md.
Version changes and finalization follow AGENTS.work/VERSIONING.md.
PR only to main. Explicit `git add <path>`, one-line `<ID>: <summary>`,
no trailers, force pushes or history rewrites.
Verify APL 1.0 Part 5 notices for Protos-owned source changes.
Report changes, spec impact, checks requested, results, omissions,
open issues and license status.
