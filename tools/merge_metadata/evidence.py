# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/protoslang/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""Read-only verification of FULL validation evidence (GITHUB034, corrected).

It performs only GitHub REST reads through the gh CLI, executes no tests or
product code and writes nothing remotely. The chain it proves is::

    prospective FULL validation -> published metadata finalization
        -> lightweight required acceptance -> integrated tree

and it keeps distinct the GitHub event candidate (synthetic merge commit),
the never-published prospective validated commit, the published finalized
head and the integrated revision; equal trees never make commits identical.

- ``prospective --pr N --base SHA --head SHA``: locate, with bounded
  pagination and exact identities, successful FULL ``protos-pr-validation``
  evidence for the unfinalized substantive head against the exact base. The
  prospective commit exists only in validation runners: it is reconstructed
  here from immutable objects and never taken from the artifact.
- ``accept --pr N --base SHA --head SHA --candidate SHA``: the lightweight
  ``protos-pr-exhaustive`` acceptance of a published finalization; it
  verifies the finalization, locates the FULL evidence of its substantive
  parent, requires an identical tree, base and version, and writes a bounded
  acceptance record. It never runs or fabricates tests.
- ``admit --pr N --base SHA --head SHA``: the first check of a FULL validation
  that has just obtained the serialized slot (GITHUB037): the PR is still open
  and its head and base branch have not moved. It saves runners and accepts
  nothing; evidence and acceptance still verify every identity themselves.
- ``pr --pr N --run-id R --attempt A``: post-merge verification of a merged PR
  from its acceptance run (or, only for historical candidates integrated
  under the earlier GITHUB034 v1 contract, from its v1 FULL run).
- ``recovery --pr N --revision SHA --run-id R --attempt A``: a FULL manual or
  scheduled run that tested exactly that PR's integrated endpoint.

A legitimate partial rerun, whose aggregate reuses successful producer jobs
of an earlier attempt of the same run, is accepted: only the requested
attempt's aggregate job, its unique artifact and its exact dependency
evidence are required. Records are printed as one compact JSON line; any
doubt fails closed. Evidence created before GITHUB034 has no integration
identity and is never upgraded retroactively; v1 evidence never authorizes a
new finalization.
"""

from __future__ import annotations

import argparse
import datetime
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from typing import Any, Callable, NoReturn
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import finalize  # noqa: E402
from ci_validation_aggregate import LANES  # noqa: E402
from ci_protos_test_shards import unique_object  # noqa: E402

REPOSITORY = "protoslang/protos"
API = "repos/" + REPOSITORY
WORKFLOW_PATH = ".github/workflows/tests.yml"
PR_AGGREGATE = "protos-pr-exhaustive"
PR_VALIDATION = "protos-pr-validation"
AGGREGATE = "aggregate"
# GITHUB037: GitHub prefixes a called workflow's job names with the calling
# job. Runs that predate the serialized validation carry the bare name.
SERIALIZED_PREFIX = "validation / "
# The step of validation.yml that stops a candidate superseded in the queue.
ADMISSION_STEP = "Require the current candidate"
RESULT_SCHEMA = "protos.ci.validation-result/v2"
IDENTITY_SCHEMA = "protos.ci.integration-identity/v1"
IDENTITY_SCHEMA_V2 = "protos.ci.integration-identity/v2"
ACCEPTANCE_SCHEMA = "protos.ci.integration-acceptance/v1"
RESULT_MEMBER = "result.json"
ACCEPTANCE_MEMBER = "acceptance.json"
RESULT_LIMIT = 4 * 1024 * 1024
ACCEPTANCE_LIMIT = 64 * 1024
RUN_PAGES = 5
RECOVERY_EVENTS = ("workflow_dispatch", "schedule")
FAILED_CONCLUSIONS = ("failure", "cancelled", "timed_out", "action_required", "stale")
SHA = finalize.FULL_SHA_RE


class EvidenceError(RuntimeError):
    """The evidence does not prove the claimed revision."""


class TransportError(EvidenceError):
    """A recognized transient transport failure of one read-only GET."""


# Bounded artifact ZIP transport retry: immediate, then after 5 and 15 more
# seconds, always for the same immutable artifact ID. Only the transfer is
# retried; digest, archive, JSON and identity failures are never retried.
DOWNLOAD_DELAYS = (0, 5, 15)
RETRYABLE_HTTP = frozenset((408, 429, 500, 502, 503, 504))
TRANSIENT_MARKERS = (
    "econnreset", "connection reset", "connection refused", "broken pipe",
    "unexpected eof", "i/o timeout", "tls handshake timeout",
    "timeout awaiting response headers", "context deadline exceeded",
    "temporary failure in name resolution",
)


def redact(message: str) -> str:
    """Never expose signed URLs or credentials in diagnostics."""
    return re.sub(r"[a-z][a-z0-9+.-]*://\S+", "<redacted-url>", message, flags=re.IGNORECASE)


def transient(stderr: str) -> bool:
    status = re.search(r"\(HTTP (\d{3})\)", stderr)
    if status is not None:
        return int(status.group(1)) in RETRYABLE_HTTP
    lowered = stderr.lower()
    return any(marker in lowered for marker in TRANSIENT_MARKERS)


def fail(message: str) -> NoReturn:
    raise EvidenceError(message)


def require(condition: Any, message: str) -> None:
    if not condition:
        fail(message)


def strict_json(data: bytes | str) -> Any:
    try:
        return json.loads(data, object_pairs_hook=unique_object)
    except (UnicodeDecodeError, ValueError) as exc:
        fail(f"invalid or ambiguous JSON: {exc}")


class GitHub:
    """Read-only REST access through the gh CLI."""

    def __init__(self, run: Callable[..., subprocess.CompletedProcess[bytes]] = subprocess.run,
                 token: str | None = None):
        self._run = run
        # A separately scoped read-only token, passed only through the child
        # environment, never through arguments or logs.
        self._env = None if token is None else dict(os.environ, GH_TOKEN=token)

    def raw(self, path: str, *extra: str) -> bytes:
        kwargs: dict[str, Any] = {"capture_output": True}
        if self._env is not None:
            kwargs["env"] = self._env
        result = self._run(["gh", "api", "--method", "GET", *extra, path], **kwargs)
        if result.returncode != 0:
            stderr = result.stderr.decode("utf-8", "replace")
            message = f"GET {path} failed: " + redact(stderr).strip()[:300]
            if transient(stderr):
                raise TransportError(message)
            fail(message)
        return result.stdout

    def get(self, path: str) -> Any:
        return strict_json(self.raw(path))

    def items(self, path: str, key: str) -> list[dict[str, Any]]:
        pages = strict_json(self.raw(path + "?per_page=100", "--paginate", "--slurp"))
        return [item for page in pages for item in page[key]]

    def bounded(self, path: str, key: str, query: str, pages: int = RUN_PAGES) -> list[dict[str, Any]]:
        """At most ``pages`` explicit pages; fail closed beyond that bound."""
        found: list[dict[str, Any]] = []
        for page in range(1, pages + 1):
            data = self.get(f"{path}?{query}&per_page=100&page={page}")
            require(isinstance(data, dict) and isinstance(data.get(key), list),
                    f"malformed {key} listing")
            found += data[key]
            if len(data[key]) < 100:
                return found
        fail(f"more than {pages * 100} {key} for one exact identity; refusing to guess")


def timestamp(value: Any, label: str) -> datetime.datetime:
    try:
        return datetime.datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        fail(f"invalid {label} timestamp {value!r}")


def artifact_name(validated: str, attempt: int) -> str:
    return f"aggregate-{validated}-{attempt}"


def download_artifact_zip(github: Any, artifact_id: Any) -> bytes:
    """The ZIP of exactly ``artifact_id``, with at most three bounded attempts."""
    require(type(artifact_id) is int and artifact_id > 0, "artifact has no valid immutable ID")
    path = f"{API}/actions/artifacts/{artifact_id}/zip"
    last: TransportError | None = None
    for attempt, delay in enumerate(DOWNLOAD_DELAYS, 1):
        if delay:
            time.sleep(delay)
        try:
            data = github.raw(path)
        except TransportError as exc:
            last = exc
            print(f"artifact {artifact_id} download attempt {attempt} of {len(DOWNLOAD_DELAYS)} "
                  "failed with a transient transport error", file=sys.stderr)
            continue
        if attempt > 1:
            print(f"artifact {artifact_id} downloaded on attempt {attempt} of {len(DOWNLOAD_DELAYS)}",
                  file=sys.stderr)
        return data
    fail(f"artifact {artifact_id} download failed after {len(DOWNLOAD_DELAYS)} attempts: {last}")


def run_artifact(github: Any, run_id: int, attempt: int, prefix: str, member: str,
                 limit: int) -> tuple[dict[str, Any], dict[str, Any]] | None:
    """The unique digest-verified ``<prefix>-<sha>-<attempt>`` artifact, or None."""
    pattern = re.compile(rf"{re.escape(prefix)}-([0-9a-f]{{40}})-{attempt}")
    artifacts = [artifact for artifact in github.items(f"{API}/actions/runs/{run_id}/artifacts",
                                                       "artifacts")
                 if pattern.fullmatch(artifact.get("name", ""))]
    if not artifacts:
        return None
    require(len(artifacts) == 1, f"expected exactly one {prefix} artifact for attempt {attempt}, "
            f"found {len(artifacts)}")
    artifact = artifacts[0]
    require(artifact.get("expired") is False, f"{prefix} artifact expired")
    require((artifact.get("workflow_run") or {}).get("id") == run_id, "artifact run mismatch")
    digest = artifact.get("digest") or ""
    require(re.fullmatch(r"sha256:[0-9a-f]{64}", digest), f"{prefix} artifact has no SHA-256 digest")
    data = download_artifact_zip(github, artifact.get("id"))
    require("sha256:" + hashlib.sha256(data).hexdigest() == digest,
            f"{prefix} artifact digest mismatch")
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            members = archive.infolist()
            require([m.filename for m in members] == [member],
                    f"{prefix} artifact must contain exactly {member}")
            require(members[0].file_size <= limit, f"{prefix} record is too large")
            with archive.open(members[0]) as stream:
                content = stream.read(limit + 1)
    except zipfile.BadZipFile:
        fail(f"{prefix} artifact is not a valid ZIP archive")
    require(len(content) <= limit, f"{prefix} record is too large")
    result = strict_json(content.decode("utf-8", "strict"))
    require(isinstance(result, dict), f"{prefix} record is not an object")
    return artifact, result


def aggregate_artifact(github: Any, run_id: int, attempt: int) -> tuple[dict[str, Any], dict[str, Any]]:
    found = run_artifact(github, run_id, attempt, "aggregate", RESULT_MEMBER, RESULT_LIMIT)
    require(found is not None, f"expected exactly one aggregate artifact for attempt {attempt}, found 0")
    return found


def verify_run(github: Any, run_id: int, attempt: int, events: tuple[str, ...],
               aggregate_name: str) -> tuple[dict[str, Any], dict[str, Any]]:
    run = github.get(f"{API}/actions/runs/{run_id}/attempts/{attempt}")
    require(run.get("id") == run_id and run.get("run_attempt") == attempt, "run identity mismatch")
    require(run.get("path") == WORKFLOW_PATH, f"run is not {WORKFLOW_PATH}")
    require((run.get("repository") or {}).get("full_name") == REPOSITORY, "run repository mismatch")
    require(run.get("event") in events, f"run event {run.get('event')} is not one of {events}")
    require(run.get("status") == "completed" and run.get("conclusion") == "success",
            "run attempt did not complete successfully")
    jobs = github.items(f"{API}/actions/runs/{run_id}/attempts/{attempt}/jobs", "jobs")
    for job in jobs:
        # A partial rerun legitimately reuses earlier successful producers;
        # only a job explicitly reported for another attempt is inconsistent.
        if "run_attempt" in job:
            require(job["run_attempt"] == attempt, "job belongs to another attempt")
        require(job.get("conclusion") not in FAILED_CONCLUSIONS,
                f"job {job.get('name')} did not succeed")
    names = {aggregate_name}
    if aggregate_name in (PR_VALIDATION, AGGREGATE):
        names.add(SERIALIZED_PREFIX + aggregate_name)
    aggregates = [job for job in jobs if job.get("name") in names]
    require(len(aggregates) == 1, f"expected exactly one {aggregate_name} job in attempt {attempt}")
    job = aggregates[0]
    require(job.get("status") == "completed" and job.get("conclusion") == "success",
            f"{aggregate_name} did not succeed")
    return run, job


def verify_result(result: dict[str, Any], run_id: int, attempt: int, event: str) -> dict[str, Any]:
    require(result.get("schema") == RESULT_SCHEMA, "aggregate result schema is not current")
    require(result.get("status") == "pass", "aggregate verdict is not pass")
    require(result.get("validationProfile") == "FULL" and result.get("exhaustive") is True,
            "aggregate evidence is not FULL")
    dependencies = result.get("dependencies")
    require(isinstance(dependencies, dict) and set(dependencies) == set(LANES),
            "aggregate dependency inventory is not the exact mandatory lane set")
    require(all(dependencies[lane] == "success" for lane in LANES),
            "a required lane did not succeed")
    integration = result.get("integration")
    require(isinstance(integration, dict)
            and integration.get("schema") in (IDENTITY_SCHEMA, IDENTITY_SCHEMA_V2),
            "aggregate evidence carries no integration identity")
    require(integration.get("repository") == REPOSITORY, "evidence repository mismatch")
    require(integration.get("event") == event, "evidence event mismatch")
    require(integration.get("runId") == run_id and integration.get("runAttempt") == attempt,
            "evidence run identity mismatch")
    require(integration.get("validationProfile") == "FULL" and integration.get("verdict") == "pass",
            "evidence identity is not FULL PASS")
    for key in ("validatedCommit", "validatedTree"):
        require(SHA.fullmatch(integration.get(key) or ""), f"evidence {key} is invalid")
    require(result.get("revision") == integration["validatedCommit"],
            "aggregate revision differs from the validated commit")
    return integration


def commit_identity(github: Any, root: Path, sha: str, label: str) -> tuple[str, list[str]]:
    """Return (tree, ordered parents) of sha from GitHub or an exact local object."""
    try:
        data = github.get(f"{API}/git/commits/{sha}")
        require(data.get("sha") == sha, f"GitHub returned another commit for {label}")
        tree = (data.get("tree") or {}).get("sha") or ""
        found = [(parent or {}).get("sha") or "" for parent in data.get("parents") or []]
    except EvidenceError as exc:
        if "returned another commit" in str(exc):
            raise
        try:
            finalize.commit(root, sha, label)
        except finalize.FinalizationError:
            fail(f"{label} {sha} is unavailable from GitHub and locally")
        tree, found = finalize.tree(root, sha), finalize.parents(root, sha)
    require(SHA.fullmatch(tree) and all(SHA.fullmatch(p) for p in found),
            f"{label} identity is malformed")
    return tree, found


def canonical_main(github: Any, root: Path, main_ref: str) -> str:
    """The canonical remote main, which the local lookup ref must equal."""
    remote = (github.get(f"{API}/git/ref/heads/main").get("object") or {}).get("sha") or ""
    require(SHA.fullmatch(remote), "invalid canonical main SHA")
    local = finalize.git(root, "rev-parse", "--verify", main_ref + "^{commit}", check=False)
    require(local.returncode == 0 and local.stdout.decode().strip() == remote,
            f"{main_ref} is not the canonical main {remote}; run `git fetch origin` and retry")
    return remote


def merged_pull(github: Any, number: int) -> dict[str, Any]:
    pull = github.get(f"{API}/pulls/{number}")
    require(pull.get("number") == number, "PR identity mismatch")
    base = pull.get("base") or {}
    require(pull.get("merged") is True and base.get("ref") == "main"
            and (base.get("repo") or {}).get("full_name") == REPOSITORY,
            "PR is not merged into the canonical main")
    for key in ("merge_commit_sha",):
        require(SHA.fullmatch(pull.get(key) or ""), "PR merge commit is invalid")
    require(SHA.fullmatch((pull.get("head") or {}).get("sha") or ""), "PR head is invalid")
    return pull


def integrated_identity(github: Any, root: Path, integrated: str, main_ref: str) -> dict[str, str]:
    try:
        finalize.commit(root, integrated, "integrated revision")
    except finalize.FinalizationError as exc:
        fail(f"{exc}; run `git fetch origin` first")
    main = canonical_main(github, root, main_ref)
    require(finalize.is_ancestor(root, integrated, main),
            f"integrated revision {integrated} is not in canonical main history")
    pom = finalize.text_at(root, integrated, finalize.POM)
    version = finalize.root_version(pom, "integrated pom.xml")
    newest = finalize.newest_implementation_section(
        finalize.text_at(root, integrated, finalize.IMPLEMENTATION_CHANGELOG))
    require(newest == finalize.public_version_from_snapshot(version),
            f"integrated newest changelog section {newest} does not match {version}")
    return {"sha": integrated, "tree": finalize.tree(root, integrated), "version": version}


def record(run_id: int, attempt: int, job: dict[str, Any], artifact: dict[str, Any],
           integration: dict[str, Any], integrated: dict[str, str], number: int) -> dict[str, Any]:
    require(integrated["tree"] == integration["validatedTree"],
            "integrated tree differs from the validated tree")
    require(integrated["version"] == integration.get("implementationVersion"),
            "integrated version differs from the validated version")
    pull = integration.get("pullRequest") or {}
    return {
        "schema": "protos.integration-evidence/v1",
        "pr": number,
        "base": pull.get("base"),
        "head": pull.get("head"),
        "validatedSha": integration["validatedCommit"],
        "validatedTree": integration["validatedTree"],
        "integratedSha": integrated["sha"],
        "integratedTree": integrated["tree"],
        "runId": run_id,
        "runAttempt": attempt,
        "aggregateJobId": job.get("id"),
        "aggregateArtifactId": artifact.get("id"),
        "aggregateArtifactDigest": artifact.get("digest"),
        "implementationVersion": integrated["version"],
        "verdict": "FULL PASS",
    }


def local_commit(root: Path, sha: str, label: str, number: int | None = None) -> str:
    """Require a local commit; ``number`` names the PR whose head ref provides it.

    A squash or rebase merge leaves the PR's own commits outside ``main``, so
    once the branch is deleted only ``refs/pull/<N>/head`` still serves them.
    """
    source = "origin" if number is None else f"origin refs/pull/{number}/head"
    try:
        return finalize.commit(root, sha, label)
    except finalize.FinalizationError as exc:
        fail(f"{exc}; run `git fetch {source}` first")


def committed_at(root: Path, sha: str) -> datetime.datetime:
    seconds = finalize.git_text(root, "show", "-s", "--format=%ct", sha)
    require(seconds.isdigit(), f"invalid committer timestamp of {sha}")
    return datetime.datetime.fromtimestamp(int(seconds), datetime.timezone.utc)


def verify_prospective(github: Any, root: Path, run_id: int, attempt: int, number: int,
                       base: str, head: str) -> dict[str, Any]:
    """Verify one successful pre-finalization FULL run for exactly (PR, base, head)."""
    for sha, label, source in ((base, "base", None), (head, "substantive head", number)):
        require(SHA.fullmatch(sha or ""), f"{label} must be an exact 40-hex SHA")
        local_commit(root, sha, label, source)
    run, job = verify_run(github, run_id, attempt, ("pull_request",), PR_VALIDATION)
    require(run.get("head_sha") == head, "run head is not the substantive head")
    artifact, result = aggregate_artifact(github, run_id, attempt)
    integration = verify_result(result, run_id, attempt, "pull_request")
    require(integration.get("schema") == IDENTITY_SCHEMA_V2 and integration.get("mode") == "prospective",
            "evidence is not prospective FULL validation (v1 evidence never authorizes finalization)")
    pull = integration.get("pullRequest")
    require(isinstance(pull, dict) and pull.get("number") == number, "evidence PR number mismatch")
    require(pull.get("base") == base, "evidence base differs; main moved, fresh FULL validation is required")
    require(pull.get("head") == head, "evidence head differs; the PR changed, fresh FULL validation is required")
    event = integration.get("eventCandidate")
    require(isinstance(event, dict) and SHA.fullmatch(event.get("commit") or ""),
            "evidence event candidate is invalid")
    require(artifact["name"] == artifact_name(event["commit"], attempt),
            "artifact name does not match the event candidate")
    event_tree, event_parents = commit_identity(github, root, event["commit"], "event candidate")
    require(event_parents == [base, head] == event.get("parents"),
            "actual event candidate parents are not the evidence base and head")
    require(event_tree == finalize.tree(root, head) == event.get("tree"),
            "actual event candidate tree differs from the substantive head tree")
    try:
        change, commit, tree = finalize.prospective_commit(root, base, head)
    except finalize.FinalizationError as exc:
        fail(f"cannot reconstruct the prospective commit: {exc}")
    require(integration["validatedCommit"] == commit, "declared validated commit is not the "
            "independently reconstructed prospective commit")
    require(integration["validatedTree"] == tree, "declared validated tree is not the "
            "independently reconstructed prospective tree")
    require(integration.get("validatedParents") == [head], "declared validated parents are not [head]")
    require(integration.get("implementationVersion") == change.version,
            "declared version is not the deterministic transformation version")
    return {
        "runId": run_id, "runAttempt": attempt, "aggregateJobId": job.get("id"),
        "completedAt": job.get("completed_at"),
        "aggregateArtifactId": artifact.get("id"), "aggregateArtifactDigest": artifact.get("digest"),
        "pr": number, "base": base, "head": head,
        "eventCandidate": event["commit"], "eventCandidateTree": event_tree,
        "validatedCommit": commit, "validatedTree": tree, "implementationVersion": change.version,
    }


def admit(github: Any, number: int, base: str, head: str) -> dict[str, Any]:
    """Require that a queued (PR, base, head) candidate is still current."""
    for sha, label in ((base, "base"), (head, "head")):
        require(SHA.fullmatch(sha or ""), f"{label} must be an exact 40-hex SHA")
    pull = github.get(f"{API}/pulls/{number}")
    require(pull.get("number") == number, "PR identity mismatch")
    require(pull.get("state") == "open", f"PR #{number} is no longer open")
    current = (pull.get("head") or {}).get("sha")
    require(current == head, f"PR #{number} head moved from {head} to {current}")
    # The PR's own base SHA may lag behind its branch: read the branch itself.
    branch = (pull.get("base") or {}).get("ref") or ""
    require(branch, "PR has no base branch")
    tip = (github.get(f"{API}/git/ref/heads/{branch}").get("object") or {}).get("sha")
    require(tip == base, f"{branch} moved from {base} to {tip}; update the PR to validate it again")
    return {"pr": number, "base": base, "head": head, "verdict": "ADMITTED"}


def candidate_runs(github: Any, head: str) -> list[dict[str, Any]]:
    """The CI runs of exactly this PR head, newest first."""
    require(SHA.fullmatch(head or ""), "head must be an exact 40-hex SHA")
    runs = github.bounded(f"{API}/actions/workflows/tests.yml/runs", "workflow_runs",
                          f"event=pull_request&head_sha={head}")
    return sorted((run for run in runs
                   if run.get("head_sha") == head and run.get("path") == WORKFLOW_PATH),
                  key=lambda run: run.get("id") or 0, reverse=True)


def latest_run(github: Any, head: str) -> dict[str, Any] | None:
    """The unfinished CI run of this head, else its newest one, else None.

    It only schedules work. It is never evidence that a candidate passed.
    """
    runs = candidate_runs(github, head)
    return next((run for run in runs if run.get("status") != "completed"),
                runs[0] if runs else None)


def validation_failed(github: Any, run: dict[str, Any]) -> bool:
    """True when the FULL lanes of a finished run ran and were rejected.

    A candidate superseded in the queue or during preparation was not
    rejected: its run fails in the admission step.
    """
    if run.get("status") != "completed" or run.get("conclusion") != "failure":
        return False
    jobs = github.items(f"{API}/actions/runs/{run['id']}/jobs", "jobs")
    if any(step.get("name") == ADMISSION_STEP and step.get("conclusion") == "failure"
           for job in jobs for step in job.get("steps") or []):
        return False
    names = (PR_VALIDATION, SERIALIZED_PREFIX + PR_VALIDATION)
    return any(job.get("name") in names and job.get("conclusion") == "failure" for job in jobs)


def find_prospective(github: Any, root: Path, number: int, base: str, head: str) -> dict[str, Any]:
    """Exact successful FULL evidence for (PR, base, head), bounded; never 'latest'."""
    pending, problems = [], []
    for run in candidate_runs(github, head):
        if run.get("status") != "completed":
            pending.append(run.get("id"))
            continue
        if run.get("conclusion") != "success":
            problems.append(f"run {run.get('id')}: {run.get('conclusion')}")
            continue
        try:
            return verify_prospective(github, root, int(run["id"]), int(run["run_attempt"]),
                                      number, base, head)
        except (EvidenceError, KeyError, TypeError, ValueError) as exc:
            problems.append(f"run {run.get('id')}: {exc}")
    state = "running" if pending else "absent, failed or invalid"
    fail(f"no successful prospective FULL evidence for PR #{number} head {head} on base {base} "
         f"({state}; " + ("; ".join(problems)[:600] or "no completed run") + ")")


def accept(github: Any, root: Path, number: int, base: str, head: str, candidate: str,
           run_id: int, attempt: int) -> dict[str, Any]:
    """Lightweight acceptance of a published finalization; executes no tests."""
    try:
        expected = finalize.verify_pr(root, base, head, candidate)
    except finalize.FinalizationError as exc:
        fail(str(exc))
    parent = finalize.parents(root, head)[0]
    current = (github.get(f"{API}/git/ref/heads/main").get("object") or {}).get("sha")
    require(current == base, f"the tested base {base} is no longer the current main {current}")
    evidence = find_prospective(github, root, number, base, parent)
    final_tree = finalize.tree(root, head)
    require(final_tree == evidence["validatedTree"],
            "finalized tree differs from the independently reconstructed tested tree")
    require(expected.version == evidence["implementationVersion"],
            "finalized version differs from the tested prospective version")
    require(timestamp(evidence["completedAt"], "FULL completion") <= committed_at(root, head),
            "FULL evidence does not predate the metadata publication")
    return {
        "schema": ACCEPTANCE_SCHEMA, "repository": REPOSITORY, "pr": number, "base": base,
        "substantiveHead": parent, "finalizedHead": head, "finalizedTree": final_tree,
        "eventCandidate": candidate, "eventCandidateTree": finalize.tree(root, candidate),
        "acceptanceRunId": run_id, "acceptanceRunAttempt": attempt,
        "fullRunId": evidence["runId"], "fullRunAttempt": evidence["runAttempt"],
        "fullAggregateJobId": evidence["aggregateJobId"],
        "fullArtifactId": evidence["aggregateArtifactId"],
        "fullArtifactDigest": evidence["aggregateArtifactDigest"],
        "validatedCommit": evidence["validatedCommit"], "validatedTree": evidence["validatedTree"],
        "implementationVersion": expected.version, "verdict": "ACCEPTED",
    }


def verify_pull_request(github: Any, root: Path, number: int, run_id: int, attempt: int,
                        main_ref: str = "origin/main") -> dict[str, Any]:
    pull = merged_pull(github, number)
    head, integrated = pull["head"]["sha"], pull["merge_commit_sha"]
    run, job = verify_run(github, run_id, attempt, ("pull_request",), PR_AGGREGATE)
    # The run API head is the PR head, not the synthetic merge commit, and its
    # pull_requests list may be empty: identify the PR through the evidence.
    require(run.get("head_sha") == head, "run head is not the merged PR head")
    require(timestamp(job.get("completed_at"), "aggregate completion")
            <= timestamp(pull.get("merged_at"), "merge"),
            "the aggregate completed after the merge; it is not pre-integration evidence")
    acceptance = run_artifact(github, run_id, attempt, "acceptance", ACCEPTANCE_MEMBER,
                              ACCEPTANCE_LIMIT)
    if acceptance is not None:
        return verify_accepted_chain(github, root, number, pull, run_id, attempt, job,
                                     acceptance, main_ref)
    # Historical GITHUB034 v1 candidates only: FULL evidence of the finalized
    # head itself. It proves an integrated revision; it never authorizes one.
    artifact, result = aggregate_artifact(github, run_id, attempt)
    integration = verify_result(result, run_id, attempt, "pull_request")
    require(integration.get("schema") == IDENTITY_SCHEMA,
            "a historical PR aggregate must carry v1 integration identity")
    validated = integration["validatedCommit"]
    require(artifact["name"] == artifact_name(validated, attempt),
            "artifact name does not match the validated commit")
    evidence_pull = integration.get("pullRequest")
    require(isinstance(evidence_pull, dict) and evidence_pull.get("number") == number,
            "evidence PR number mismatch")
    require(evidence_pull.get("head") == head, "evidence head differs from the merged PR head")
    base = evidence_pull.get("base") or ""
    require(SHA.fullmatch(base), "evidence base is invalid")
    require(integration.get("validatedParents") == [base, head],
            "declared validated parents are not the evidence base and head")
    synthetic_tree, synthetic_parents = commit_identity(github, root, validated, "validated commit")
    require(synthetic_parents == [base, head],
            "actual validated commit parents are not the evidence base and head")
    require(synthetic_tree == integration["validatedTree"],
            "actual validated commit tree differs from the declared tree")
    head_tree, _ = commit_identity(github, root, head, "PR head")
    require(head_tree == synthetic_tree, "PR head tree differs from the validated candidate tree")
    identity = integrated_identity(github, root, integrated, main_ref)
    try:
        finalize.commit(root, base, "evidence base")
    except finalize.FinalizationError as exc:
        fail(f"{exc}; run `git fetch origin` first")
    require(finalize.is_ancestor(root, base, integrated),
            "evidence base is not an ancestor of the integrated revision")
    return record(run_id, attempt, job, artifact, integration, identity, number)


def verify_accepted_chain(github: Any, root: Path, number: int, pull: dict[str, Any], run_id: int,
                          attempt: int, job: dict[str, Any],
                          acceptance: tuple[dict[str, Any], dict[str, Any]],
                          main_ref: str) -> dict[str, Any]:
    """FULL prospective evidence -> finalization -> acceptance -> integrated tree."""
    artifact, accepted = acceptance
    head, integrated = pull["head"]["sha"], pull["merge_commit_sha"]
    require(accepted.get("schema") == ACCEPTANCE_SCHEMA and accepted.get("verdict") == "ACCEPTED",
            "acceptance record schema or verdict is invalid")
    require(accepted.get("repository") == REPOSITORY and accepted.get("pr") == number,
            "acceptance record PR mismatch")
    require(accepted.get("acceptanceRunId") == run_id and accepted.get("acceptanceRunAttempt") == attempt,
            "acceptance record run identity mismatch")
    require(accepted.get("finalizedHead") == head, "acceptance record finalized head mismatch")
    require(artifact["name"] == f"acceptance-{accepted.get('eventCandidate')}-{attempt}",
            "acceptance artifact name does not match its event candidate")
    base = accepted.get("base") or ""
    local_commit(root, head, "finalized head", number)
    try:
        expected = finalize.verify_finalization(root, base, head)
    except finalize.FinalizationError as exc:
        fail(f"merged head is not the deterministic finalization: {exc}")
    parent = finalize.parents(root, head)[0]
    require(accepted.get("substantiveHead") == parent, "acceptance record substantive head mismatch")
    full = verify_prospective(github, root, accepted.get("fullRunId"), accepted.get("fullRunAttempt"),
                              number, base, parent)
    for key, field in (("fullArtifactId", "aggregateArtifactId"),
                       ("fullArtifactDigest", "aggregateArtifactDigest"),
                       ("validatedCommit", "validatedCommit"), ("validatedTree", "validatedTree"),
                       ("implementationVersion", "implementationVersion")):
        require(accepted.get(key) == full[field], f"acceptance record {key} differs from the FULL evidence")
    require(finalize.tree(root, head) == full["validatedTree"],
            "finalized tree differs from the tested prospective tree")
    require(timestamp(full["completedAt"], "FULL completion") <= committed_at(root, head)
            <= timestamp(job.get("completed_at"), "acceptance completion")
            <= timestamp(pull.get("merged_at"), "merge"),
            "evidence chain is not ordered FULL -> finalization -> acceptance -> merge")
    identity = integrated_identity(github, root, integrated, main_ref)
    require(identity["tree"] == full["validatedTree"], "integrated tree differs from the tested tree")
    require(identity["version"] == expected.version, "integrated version differs from the tested version")
    require(finalize.is_ancestor(root, base, integrated),
            "evidence base is not an ancestor of the integrated revision")
    return {
        "schema": "protos.integration-evidence/v2", "pr": number, "base": base,
        "substantiveHead": parent, "finalizedHead": head,
        "validatedSha": full["validatedCommit"], "validatedTree": full["validatedTree"],
        "eventCandidate": full["eventCandidate"],
        "integratedSha": identity["sha"], "integratedTree": identity["tree"],
        "runId": full["runId"], "runAttempt": full["runAttempt"],
        "aggregateJobId": full["aggregateJobId"],
        "aggregateArtifactId": full["aggregateArtifactId"],
        "aggregateArtifactDigest": full["aggregateArtifactDigest"],
        "acceptanceRunId": run_id, "acceptanceRunAttempt": attempt,
        "acceptanceJobId": job.get("id"), "acceptanceArtifactId": artifact.get("id"),
        "acceptanceArtifactDigest": artifact.get("digest"),
        "implementationVersion": identity["version"], "verdict": "FULL PASS",
    }


def verify_recovery(github: Any, root: Path, number: int, revision: str, run_id: int,
                    attempt: int, main_ref: str = "origin/main") -> dict[str, Any]:
    require(SHA.fullmatch(revision), "revision must be an exact 40-hex SHA")
    pull = merged_pull(github, number)
    require(pull["merge_commit_sha"] == revision,
            f"{revision} is not the integration endpoint of PR #{number}")
    run, job = verify_run(github, run_id, attempt, RECOVERY_EVENTS, AGGREGATE)
    require(run.get("head_sha") == revision,
            "run did not test the selected revision; a newer main is not evidence for it")
    artifact, result = aggregate_artifact(github, run_id, attempt)
    integration = verify_result(result, run_id, attempt, run["event"])
    require(integration["validatedCommit"] == revision, "evidence validated another revision")
    require(integration.get("pullRequest") is None, "recovery evidence must not claim a PR")
    require(artifact["name"] == artifact_name(revision, attempt), "artifact name mismatch")
    return record(run_id, attempt, job, artifact, integration,
                  integrated_identity(github, root, revision, main_ref), number)


def write_record(path: Path, value: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, sort_keys=True, separators=(",", ":")) + "\n", encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    modes = parser.add_subparsers(dest="mode", required=True)
    pr = modes.add_parser("pr")
    recovery = modes.add_parser("recovery")
    recovery.add_argument("--revision", required=True)
    for mode in (pr, recovery):
        mode.add_argument("--pr", type=int, required=True)
        mode.add_argument("--run-id", type=int, required=True)
        mode.add_argument("--attempt", type=int, required=True)
        mode.add_argument("--main-ref", default="origin/main",
                          help="local lookup of main; must equal the canonical remote main")
    prospective = modes.add_parser("prospective")
    admission = modes.add_parser("admit")
    acceptance = modes.add_parser("accept")
    acceptance.add_argument("--candidate", required=True)
    acceptance.add_argument("--output", type=Path, required=True)
    for mode in (prospective, admission, acceptance):
        mode.add_argument("--pr", type=int, required=True)
        mode.add_argument("--base", required=True)
        mode.add_argument("--head", required=True)
    args = parser.parse_args(argv)
    try:
        if args.mode == "pr":
            verified = verify_pull_request(GitHub(), finalize.ROOT, args.pr, args.run_id,
                                           args.attempt, args.main_ref)
        elif args.mode == "recovery":
            verified = verify_recovery(GitHub(), finalize.ROOT, args.pr, args.revision,
                                       args.run_id, args.attempt, args.main_ref)
        elif args.mode == "prospective":
            verified = find_prospective(GitHub(), finalize.ROOT, args.pr, args.base, args.head)
        elif args.mode == "admit":
            verified = admit(GitHub(), args.pr, args.base, args.head)
        else:
            run_id = int(os.environ.get("GITHUB_RUN_ID", "0"))
            attempt = int(os.environ.get("GITHUB_RUN_ATTEMPT", "0"))
            require(run_id > 0 and attempt > 0, "acceptance requires the GitHub run identity")
            verified = accept(GitHub(), finalize.ROOT, args.pr, args.base, args.head,
                              args.candidate, run_id, attempt)
            write_record(args.output, verified)
    except (EvidenceError, finalize.FinalizationError, ValueError, KeyError, TypeError) as exc:
        print(f"evidence verification failed: {exc}", file=sys.stderr)
        return 1
    print(json.dumps(verified, sort_keys=True, separators=(",", ":")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
