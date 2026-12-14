- GITHUB034: Correct the publication order of per-integration metadata. The
  root Maven PATCH increment and the consolidated changelogs are now
  published to a Pull Request branch only after the complete `FULL`
  validation has passed; a failed, cancelled, timed-out, incomplete or stale
  validation leaves the branch, its version and its pending fragments
  unchanged.
- Add deterministic prospective CI candidates: a lightweight `classify` job
  calculates the prospective finalization of an unfinalized Pull Request, and
  every `FULL` lane independently rebuilds the same never-published commit
  (fixed metadata from the immutable base and head) in its own isolated
  workspace and validates exactly it through the explicit
  `PROTOS_VALIDATED_REVISION`, while `GITHUB_SHA` stays the event identity.
  The aggregate of that run is `protos-pr-validation` and records integration
  identity v2 (event candidate, validated commit, tree and parents, version).
- Replace the second exhaustive execution with lightweight exact-evidence
  acceptance: for a validly finalized Pull Request no build or test lane runs
  again; the required `protos-pr-exhaustive` check exists only as the
  acceptance job, which verifies the published finalization against the
  independently reconstructed tested tree, base and version and writes a
  bounded acceptance record. The trusted coordinator also reacts to `CI`
  `workflow_run` completions and finalizes only with verified evidence, and
  post-merge evidence verification follows the complete chain from the
  original `FULL` validation to the integrated tree.
- Add bounded CI artifact download resilience after a transient
  `ECONNRESET` while obtaining a signed artifact URL failed an otherwise
  valid foreign-partition lane. Every CI and interoperability artifact
  download now uses `.github/actions/download-artifact-retry`, which retries
  the official `actions/download-artifact@v4` transfer at most three times
  (immediately, after 5 seconds, after another 15 seconds) with the identical
  selection, isolates each attempt in private staging so a failed partial
  download is never consumed, fails when every attempt failed and starts no
  attempt after cancellation. The read-only evidence verifier retries its
  aggregate ZIP transfer for the same immutable artifact ID only on
  recognized transient transport errors; digest, archive, JSON and identity
  failures are never retried. No build or test is repeated, and
  `tools/verify_toolchain.py` confines intermediate failure tolerance to the
  three download steps of that action.
