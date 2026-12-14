- GITHUB034: Every integrated Pull Request now increments the root Maven PATCH
  version exactly once, so each revision of `main` carries its own
  `MAJOR.MINOR.PATCH-SNAPSHOT` version; failed, stale or abandoned Pull
  Requests consume no version, and public releases remain independent,
  explicitly authorized operations.
- GITHUB034: Pending changelog fragments are consolidated at integration time
  into exactly one new `CHANGELOG.md` section per Pull Request, and into a new
  specification revision only when normative fragments are pending, instead of
  during release preparation. Every ordinary Pull Request now requires an
  implementation changelog fragment.
- GITHUB034: Add `tools/merge_metadata/finalize.py`, a deterministic
  finalization helper that calculates the version and changelog metadata from
  immutable Git objects, and extend the trusted automatic rebase workflow to
  append that metadata as one expected-head-guarded commit to the eligible
  maintainer Pull Request at the head of the queue, never to `main` and never
  executing candidate code.
- GITHUB034: Remove the redundant ordinary CI run triggered by integration into
  `main`; the required `protos-pr-exhaustive` FULL validation of the exact
  finalized candidate now rejects unfinalized or incorrectly finalized Pull
  Requests before any expensive work, while manual and weekly FULL validation
  remain available.
- GITHUB034: Aggregate CI evidence now records a versioned integration identity
  (validated commit, tree and parents, PR base and head, run attempt and
  implementation version) in per-attempt artifacts, and
  `tools/merge_metadata/evidence.py` verifies read-only that FULL PR evidence
  is bound to the exact integrated tree, keeping validated and integrated
  revisions distinct. The verifier requires the exact mandatory lane set and
  pre-merge completion, independently checks the synthetic commit's tree and
  parents through GitHub, requires local `main` to match the canonical remote,
  accepts legitimate partial reruns, and recovers only the exact merged PR
  endpoint (`recovery --pr N --revision SHA`).
- GITHUB034: Integration finalization deterministically archives every
  completed hundred-revision specification changelog block, byte for byte and
  without assigning a revision, starting with the catch-up of
  `0.1.400`–`0.1.499`; ordinary Pull Requests can no longer modify, remove or
  create changelog archives.
- GITHUB034: The queue coordinator uses one effective selection before every
  mutation, so an unfinalizable or stale-finalized first PR no longer blocks
  later ones, reads rebase permission only from the selected PR, reacts to
  Auto-merge disablement, draft conversion and closing, stops when `main`
  moves past its trusted checkout, and keeps fetch credentials out of process
  arguments and diagnostics.
