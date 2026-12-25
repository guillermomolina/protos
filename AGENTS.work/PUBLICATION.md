# Protos publication and project coordinates

Loaded before any publication handoff, GitHub interaction or durable-record
work. The binding summary is in the repository-root AGENTS.md; this file is
the complete contract.

## Current project coordinates

These are exact spellings; copy them from authoritative repository state
rather than memory:

- GitHub repository: protoslang/protos
- Durable project-record repository: protoslang/protos-project-docs
- Maven groupId: com.guillermomolina
- Java package root: com.guillermomolina.protos
- Java source/test package path root: com/guillermomolina/protos

In particular, `guillermolina` (one `mo` sequence) is not a valid current
coordinate for this project. If authoritative sources disagree, report the
inconsistency instead of guessing. A future move to a different namespace
must be an explicit migration updating this section and all affected
references coherently.

## Publication and repository-content safety

The current publication model (GITHUB028) supersedes only the direct-to-main
and optional-maintainer-PR portions of the GITHUB002-C hybrid contract; the
rest of GITHUB002-C remains historical authority:

- every ordinary integration into main requires a Pull Request; maintainer,
  AI-assisted, and external changes follow the same integration boundary;
- maintainer/agent interactive work uses the maintainer's current checkout:
  the agent edits directly, and the human executes branch, commit, push, Pull
  Request, and merge operations;
- local validation consists of the complete applicable focal checks followed
  by `make check-all`; exhaustive functional acceptance belongs to the
  required remote PR gate: the FULL `protos-pr-validation` run of the exact
  prospective finalized candidate, then the required `protos-pr-exhaustive`
  check, which accepts only verified FULL evidence for exactly that
  candidate's tree, base and version;
- ordinary maintainer Pull Requests do not require a mandatory second
  reviewer; external contributions retain appropriate substantive review and
  the AI-assistance disclosure requirements of CONTRIBUTING.md;
- a Pull Request is not publication: publication is accepted integration into
  main; and
- a stale candidate MUST be updated against current main and remotely
  revalidated before integration.

GITHUB034 supersedes the GITHUB028 release-cycle versioning and the redundant
post-merge push CI: every integrated Pull Request is finalized by one separate
metadata commit that increments the root Maven PATCH version once and
consolidates the pending changelog fragments
(`AGENTS.work/VERSIONING.md`). That commit is published only after the
complete FULL validation has passed for the deterministic prospective
finalized candidate, which exists only inside isolated CI workspaces; a
failed, cancelled, incomplete or stale validation leaves the PR branch, its
version and its fragments unchanged. The strict, mandatory, current-base
`protos-pr-exhaustive` check is then a lightweight identity/evidence
acceptance of the published finalization, never a second test execution, and
is absent or failing for any unfinalized, invalid, stale or unproven
candidate; integration into main runs no further test suite. Manual and
weekly FULL validation remain available.

Branch protection (mandatory PR plus the strict required `protos-pr-exhaustive`
status check) is established by the human through GitHub settings only after
the workflow is published and its genuine PR check has been observed. Until
the human reports that activation, do not assume GitHub enforces it; the
policy above applies regardless.

<!-- GITHUB002-C HYBRID-CONTRIBUTION-PUBLICATION-CONTRACT (superseded in part by GITHUB028) -->

Work from the repository state the human is actually using. Ordinary named
Pull Request branches are necessary and permitted, created and pushed only by
the human. Do not create temporary branches, temporary worktrees, staging
repositories, launcher mechanisms, or out-of-checkout publication environments
for an ordinary change.

Before each edit, inspect the current changed-path set and the current
content of every path the edit owns. Existing tracked or untracked work
outside the patch-owned paths MUST remain untouched. When a patch-owned path
already carries unrelated edits, proceed only when the requested
transformation preserves them; otherwise stop and report the overlap.

The staged set must be exactly the patch-owned paths: provide explicit
`git add <path>` lines in the commands handed to the human; never `git add
-A` or `git add .`. Never force-push. Never modify repository history. Never
create or push temporary remote branches. The agent does not itself create
releases, tags, branches, or pull requests; the ordinary PR branch and Pull
Request are human-executed operations the agent may hand over as commands.

Narrow exception (GITHUB031): when the repository owner has explicitly enabled
it, the dedicated `.github/workflows/auto-rebase.yml` workflow may rebase one
explicitly eligible maintainer Pull Request branch per execution through
GitHub's native `updatePullRequestBranch` operation guarded by
`expectedHeadOid`. Under GITHUB038 the same operation, with the same guard and
limit, may instead merge current `main` into that branch when the branch
contains merge commits that are not in `main`, or when GitHub has rejected its
rebase as impossible. Under GITHUB034 the same workflow may additionally append
exactly one integration-metadata finalization commit, calculated by
`tools/merge_metadata/finalize.py` and limited to the root POM, the two
consolidated changelogs, the consumed pending fragments and the creation of
exactly the calculated new completed-block specification changelog archive
(never overwriting, modifying or deleting an existing archive), to one eligible
current maintainer Pull Request branch per execution through GitHub's native
`createCommitOnBranch` operation guarded by `expectedHeadOid`, and only after
verified successful prospective FULL evidence for that branch's exact
substantive head and current main. This exception
never covers `main`, external or fork branches, general agent-direct commits,
manual or agent force-pushes, branch-protection or acceptance bypass, or any
other history rewriting.

Commit messages the agent suggests to the human MUST be a single line
(`<ID>: <summary>`, in English, matching recent history) with no body and no
trailers, including `Co-Authored-By` or other AI-attribution trailers. The
AI-assistance disclosure belongs in the Pull Request description per
CONTRIBUTING.md, not in the commit message.

Every ordinary maintainer Pull Request is created with Auto-merge enabled,
unless the owner asks otherwise or the Pull Request is a draft. The commands
handed to the human always pair creation with activation:

```sh
gh pr create --base main --title "<ID>: <summary>" --body-file <file>
gh pr merge --auto --squash
```

`gh pr create` has no Auto-merge option, so the second command is required;
without it the integration queue ignores the Pull Request. For a draft, hand
over the second command when it becomes ready for review. Auto-merge never
bypasses the required checks.

Before publication, request the human to synchronize with current
`origin/main`, then re-check the assumptions the change depends on.

<!-- GITHUB003 CONCURRENT-PUBLICATION-POLICY -->
When `origin/main` moves during interactive work, re-evaluate only the
preconditions and dependency surfaces that movement can affect; benign
unrelated movement does not invalidate already-correct substantive work.

<!-- GITHUB-CONNECTOR-WRITE-SAFETY -->
GitHub connector/API access has two distinct roles: read/live coordination
(governed by AGENTS.work/COORDINATION.md) and repository publication
(human-executed). Capability, permission, connectivity, existence, schema,
and error-path probes MUST be read-only; never create sentinel/probe
artifacts or probe commits. Connector/API repository-content writes are
forbidden: repository-content publication is human-executed, with no
standing agent-direct exception. If an accidental mutation is detected, stop
the affected work immediately, report the exact commit/ref and paths, and
never hide it with a cleanup commit.
