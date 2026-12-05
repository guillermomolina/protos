# Protos release publication

These instructions apply to release/distribution publication (`DISTxxx` and
any release-adjacent work).

Investigation contract: the release policy surface below plus the validation
policy in `AGENTS.work/IMPLEMENTATION.md` for the exact candidate revision.

## Release publication discipline

Implementation publication and user-facing release publication are separate
operations.

A Maven implementation version ending in `-SNAPSHOT` names a development cycle
shared by many source revisions (GITHUB028); the exact development identity is
the source revision. It is not an instruction to create a Git tag, GitHub Release, release
asset, compatibility promise, or support window. Agents MUST NOT publish a
release merely because a development cycle was opened, tests passed, an
implementation slice closed, or `main` was successfully pushed.

Public releases are selected milestone revisions of a development cycle. Creating a tag or GitHub Release requires an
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
development-cycle opening into a public release.

## Release cycle and changelog consolidation

GITHUB028 release-cycle versioning applies (`AGENTS.work/IMPLEMENTATION.md`
and `spec/AGENTS.md`). For each explicitly authorized release of the current
`V-SNAPSHOT` cycle:

1. Before selecting the release baseline, the human runs the consolidation
   previews and then applies them, committing the result as an ordinary
   repository change:

   ```sh
   python3 dist/consolidate_changelog.py implementation
   python3 dist/consolidate_changelog.py specification
   python3 dist/consolidate_changelog.py implementation --apply
   python3 dist/consolidate_changelog.py specification --apply
   ```

   Each command is independent; with no pending fragments it changes nothing.
2. Select as release baseline an integrated revision that contains every
   change intended for the release together with its consolidated entries,
   and therefore no pending fragments. If other changes integrate fragments
   before selection, consolidate again first or select the already validated,
   explicitly intended consolidated revision. Public-prerelease builds reject a
   baseline that still carries pending fragments.
3. The existing candidate procedure is unchanged: the candidate differs from
   the selected baseline only by the authorized root `V-SNAPSHOT` → `V`
   transition, and the selected baseline and candidate remain immutable.
4. After the release, open the next development cycle with an explicit
   ordinary change to the next `-SNAPSHOT` version. Changes integrated after
   baseline selection belong to the next consolidation.

Consolidation, cycle opening and release publication never happen
automatically in builds, tests, CI or merges.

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
