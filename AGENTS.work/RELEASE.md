# Protos release publication

These instructions apply to release/distribution publication (`DISTxxx` and
any release-adjacent work).

Investigation contract: the release policy surface below plus the validation
policy in `AGENTS.work/IMPLEMENTATION.md` for the exact candidate revision.

## Release publication discipline

Implementation publication and user-facing release publication are separate
operations.

A Maven implementation version ending in `-SNAPSHOT` names one integrated
Pull Request on `main` (GITHUB034 per-integration versioning); the exact
development identity remains the source revision. It is not an instruction to create a Git tag, GitHub Release, release
asset, compatibility promise, or support window. Agents MUST NOT publish a
release merely because a version was incremented, tests passed, an
implementation slice closed, or a Pull Request was integrated into `main`.

Public releases are selected integrated revisions of `main`. Creating a tag or GitHub Release requires an
explicit release decision for the exact candidate revision; ordinary permission
to commit/push implementation work does not imply permission to release it.

CI snapshot artifacts, when configured, are development artifacts rather than
releases. Agents MUST keep that distinction visible in names, documentation,
reports, and automation.

While Core v0.1 remains a draft, public GitHub Releases should normally be marked
as pre-releases unless an explicit project decision changes the release channel.

A distributable Protos build MUST declare and validate its supported runtime/JDK
contract. Do not advertise generic Java compatibility merely because the shaded
JAR can start on a particular JDK; Truffle/Graal optimizing-runtime support and
fallback execution must not be conflated without evidence.

Distribution preparation, candidate verification and release publication MUST NOT
execute test suites, smoke tests, guest execution probes, or compilerability test
harnesses. This includes Java, Protos, Standard Library, foreign-provider, Native
Image and guest-JIT tests. These workflows build the selected revision and verify
archive contents, identity, runtime metadata, licenses/notices and checksums without
running product tests. Native Image compilation itself remains a build operation.
Repository test and CI entry points remain unchanged; this policy does not move,
add or schedule tests elsewhere. Existing applicable repository validation evidence
may support release claims, but distribution preparation is not a second test run.
This operational rule supersedes contrary historical distribution-test admission
requirements in the DIST001 record.

Release automation MUST preserve exact source-revision identity, required
validation, license/notices, runtime requirements, release metadata, and artifact
checksums. It MUST NOT automatically turn every successful `main` revision or
per-integration version increment into a public release.

## Release baseline, versioning and changelogs

GITHUB034 per-integration versioning applies (`AGENTS.work/IMPLEMENTATION.md`
and `spec/AGENTS.md`); it supersedes the GITHUB028 release-cycle procedure.
Every integrated revision of `main` already carries its own `V-SNAPSHOT`
version, its consolidated `CHANGELOG.md` section and, when applicable, its
consolidated specification revision. Releases therefore require no
pre-release consolidation and no post-release cycle opening. For each
explicitly authorized release:

1. Select as release baseline an exact integrated revision of `main`. It
   already contains its integrated version and consolidated changelogs and
   no pending fragments; public-prerelease builds still reject a baseline
   that carries pending fragments.
2. The existing candidate procedure is unchanged: the candidate differs from
   the selected baseline only by the authorized root `V-SNAPSHOT` → `V`
   transition, and the selected baseline and candidate remain immutable.
   The next integration into `main` continues from the baseline's
   `V-SNAPSHOT` with the ordinary PATCH increment.
3. Release acceptance may rely on either verified FULL PR evidence bound to
   the exact integrated tree, checked read-only with
   `python3 tools/merge_metadata/evidence.py pr --pr N --run-id R --attempt A`
   (R and A name the PR's successful `protos-pr-exhaustive` acceptance run;
   the verifier follows the complete chain prospective FULL validation →
   published finalization → acceptance → integrated tree, and accepts the
   earlier v1 form only for historical candidates integrated under it),
   or FULL validation executed on the exact selected integrated revision
   (`evidence.py recovery --pr N --revision SHA --run-id R --attempt A`).
   A release baseline is a versioned integration endpoint: the
   `merge_commit_sha` of a merged Pull Request, never an intermediate commit
   that a rebase merge placed into `main` history. The PR evidence must have
   passed before the merge, its synthetic commit identity is verified
   independently through GitHub, local `main` must equal the canonical remote
   `main`, and legitimate partial reruns of the same run are accepted. The
   GitHub event candidate, the never-published prospective validated commit,
   the published finalized head and the integrated SHA remain distinct
   identities, even with equal trees; CI binaries of the validated candidate are never relabeled as
   built from the integrated SHA, and release artifacts are built from the
   selected candidate as before.
4. Release notes consider every change since the preceding public release,
   that is every consolidated section between the two releases, not only the
   newest per-integration section.

Version increments, consolidation and release publication never happen in
builds or tests; per-integration finalization happens only in the guarded
Pull Request finalization step, and releases only by explicit authorization.

The complete non-normative release policy and DIST001 slice boundaries are in
`guillermomolina/protos-project-docs:docs/project/work/DIST001/DIST001_RELEASE_POLICY.md`.

## Public release announcements

For every explicitly authorized public Protos release, agents MUST prepare the
public announcements as follows:

1. Derive announcement content from the exact published release identity,
   release notes, verified artifacts, accepted validation evidence, and relevant
   published changes.
2. Preserve the distinction between implementation snapshots and public
   releases.
3. Prepare the canonical English release announcement for GitHub Discussions —
   Announcements
   (`https://github.com/guillermomolina/protos/discussions/categories/announcements`).
4. Prepare a separate English Reddit publication for `r/Protos`
   (`https://www.reddit.com/r/Protos/`), using the `Release` post flair.
5. Prepare a concise English X publication for `@ProtosLang`
   (`https://x.com/ProtosLang`), suitable for the ordinary account's post-length
   limit.
6. Include the exact GitHub Release URL in both social publications.
7. Include links to the canonical GitHub Discussion or the official website
   (`https://protoslang.com/`) when useful.
8. Keep public statements factual, proportionate, and limited to published
   evidence.
9. Preserve experimental and prerelease qualifications where applicable.
10. Do not claim performance improvements, platform compatibility, production
    readiness, or implementation completeness without corresponding evidence.
11. Present the prepared content to the project owner for publication.
12. After human publication, record the actual URLs in the owning release Issue
    when available.
13. Explicitly report any pending publication rather than fabricating success.

The website already displays canonical GitHub announcements and releases
dynamically. It does not require a separate authored news copy or a
website-image rebuild for each announcement.

Reddit and X publication is a communication step after canonical release
publication, not a new release-artifact acceptance gate. This procedure does not
require new credentials, tokens, API integrations, automated posting scripts, or
social account management.
