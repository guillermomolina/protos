# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/guillermomolina/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""Read-only verification of FULL validation evidence for an integrated revision.

Human-executed after ``git fetch origin``; it performs only GitHub REST reads
through the gh CLI, executes no tests or product code and writes nothing
remotely. Two modes, both naming the merged PR whose integration endpoint
(its ``merge_commit_sha``, the versioned revision) is being proven; an
arbitrary intermediate commit of a rebase merge is never an endpoint:

- ``pr --pr N --run-id R --attempt A``: the FULL ``protos-pr-exhaustive``
  evidence that passed before the merge, bound to the integrated revision by
  tree equality. The validated synthetic commit, the PR head and the
  integrated commit stay distinct, and the synthetic commit's tree and
  parents are verified independently through GitHub (or an exact local
  object), not taken from the artifact.
- ``recovery --pr N --revision SHA --run-id R --attempt A``: a FULL manual or
  scheduled run that tested exactly that PR's integrated endpoint.

A legitimate partial rerun, whose aggregate reuses successful producer jobs
of an earlier attempt of the same run, is accepted: only the requested
attempt's aggregate job, its unique artifact and its exact dependency
evidence are required. The record is printed as one compact JSON line; any
doubt fails closed. Evidence created before GITHUB034 has no integration
identity and is never upgraded retroactively.
"""

from __future__ import annotations

import argparse
import datetime
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import sys
from typing import Any, Callable, NoReturn
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import finalize  # noqa: E402
from ci_validation_aggregate import LANES  # noqa: E402
from ci_protos_test_shards import unique_object  # noqa: E402

REPOSITORY = "guillermomolina/protos"
API = "repos/" + REPOSITORY
WORKFLOW_PATH = ".github/workflows/tests.yml"
PR_AGGREGATE = "protos-pr-exhaustive"
AGGREGATE = "aggregate"
RESULT_SCHEMA = "protos.ci.validation-result/v2"
IDENTITY_SCHEMA = "protos.ci.integration-identity/v1"
RESULT_MEMBER = "result.json"
RESULT_LIMIT = 4 * 1024 * 1024
RECOVERY_EVENTS = ("workflow_dispatch", "schedule")
FAILED_CONCLUSIONS = ("failure", "cancelled", "timed_out", "action_required", "stale")
SHA = finalize.FULL_SHA_RE


class EvidenceError(RuntimeError):
    """The evidence does not prove the claimed revision."""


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

    def __init__(self, run: Callable[..., subprocess.CompletedProcess[bytes]] = subprocess.run):
        self._run = run

    def raw(self, path: str, *extra: str) -> bytes:
        result = self._run(["gh", "api", "--method", "GET", *extra, path], capture_output=True)
        if result.returncode != 0:
            fail(f"GET {path} failed: "
                 + result.stderr.decode("utf-8", "replace").strip()[:300])
        return result.stdout

    def get(self, path: str) -> Any:
        return strict_json(self.raw(path))

    def items(self, path: str, key: str) -> list[dict[str, Any]]:
        pages = strict_json(self.raw(path + "?per_page=100", "--paginate", "--slurp"))
        return [item for page in pages for item in page[key]]


def timestamp(value: Any, label: str) -> datetime.datetime:
    try:
        return datetime.datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        fail(f"invalid {label} timestamp {value!r}")


def artifact_name(validated: str, attempt: int) -> str:
    return f"aggregate-{validated}-{attempt}"


def aggregate_artifact(github: Any, run_id: int, attempt: int) -> tuple[dict[str, Any], dict[str, Any]]:
    pattern = re.compile(rf"aggregate-([0-9a-f]{{40}})-{attempt}")
    artifacts = [artifact for artifact in github.items(f"{API}/actions/runs/{run_id}/artifacts",
                                                       "artifacts")
                 if pattern.fullmatch(artifact.get("name", ""))]
    require(len(artifacts) == 1, f"expected exactly one aggregate artifact for attempt {attempt}, "
            f"found {len(artifacts)}")
    artifact = artifacts[0]
    require(artifact.get("expired") is False, "aggregate artifact expired")
    require((artifact.get("workflow_run") or {}).get("id") == run_id, "artifact run mismatch")
    digest = artifact.get("digest") or ""
    require(re.fullmatch(r"sha256:[0-9a-f]{64}", digest), "aggregate artifact has no SHA-256 digest")
    data = github.raw(f"{API}/actions/artifacts/{artifact['id']}/zip")
    require("sha256:" + hashlib.sha256(data).hexdigest() == digest,
            "aggregate artifact digest mismatch")
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            members = archive.infolist()
            require([m.filename for m in members] == [RESULT_MEMBER],
                    "aggregate artifact must contain exactly result.json")
            require(members[0].file_size <= RESULT_LIMIT, "aggregate result is too large")
            with archive.open(members[0]) as stream:
                content = stream.read(RESULT_LIMIT + 1)
    except zipfile.BadZipFile:
        fail("aggregate artifact is not a valid ZIP archive")
    require(len(content) <= RESULT_LIMIT, "aggregate result is too large")
    result = strict_json(content.decode("utf-8", "strict"))
    require(isinstance(result, dict), "aggregate result is not an object")
    return artifact, result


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
    aggregates = [job for job in jobs if job.get("name") == aggregate_name]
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
    require(isinstance(integration, dict) and integration.get("schema") == IDENTITY_SCHEMA,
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
    artifact, result = aggregate_artifact(github, run_id, attempt)
    integration = verify_result(result, run_id, attempt, "pull_request")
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
    args = parser.parse_args(argv)
    try:
        if args.mode == "pr":
            verified = verify_pull_request(GitHub(), finalize.ROOT, args.pr, args.run_id,
                                           args.attempt, args.main_ref)
        else:
            verified = verify_recovery(GitHub(), finalize.ROOT, args.pr, args.revision,
                                       args.run_id, args.attempt, args.main_ref)
    except (EvidenceError, finalize.FinalizationError, ValueError, KeyError) as exc:
        print(f"evidence verification failed: {exc}", file=sys.stderr)
        return 1
    print(json.dumps(verified, sort_keys=True, separators=(",", ":")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
