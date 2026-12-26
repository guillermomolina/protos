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

"""Trusted integration-queue coordinator for eligible maintainer Pull Requests.

Runs only from trusted main code in .github/workflows/auto-rebase.yml. Each
execution performs at most one mutation on one PR branch, never on main.
One effective selection decides the work, both initially and immediately
before mutation:

- eligible, non-conflicting PRs are ordered by Auto-merge activation time,
  then PR number;
- an already finalized, current candidate whose substantive parent has
  verified prospective FULL evidence for the exact current main is never
  preempted: it waits for the lightweight required check and native
  Auto-merge (no-op), unless that check ended without success or the
  finalization is older than WAIT_LIMIT;
- a finalized head without such evidence (a premature or stale finalization)
  is reported with recovery instructions and skipped, never accepted;
- candidates carrying stale finalization, current candidates that cannot be
  finalized, and current candidates still waiting for (or failing) FULL
  evidence are reported and skipped, so they never block later candidates;
- a stale candidate that GitHub can neither rebase nor merge with main, while
  main and the candidate are confirmed unchanged, is reported and skipped for
  the rest of the execution; a rejected request mutates nothing;
- the earliest current candidate with successful prospective FULL evidence for
  its exact head and main receives exactly one expected-head-guarded
  ``createCommitOnBranch`` metadata commit calculated by finalize.py;
- otherwise, while the FULL validation of a current candidate is waiting or
  running, nothing is updated: FULL validations run one at a time and the next
  merge makes every other candidate stale again (GITHUB037);
- otherwise the earliest stale candidate is updated with GitHub's native
  expected-head-guarded ``updatePullRequestBranch``. Candidates whose own FULL
  validation failed come after the others. The branch is rebased, or merged
  with main when it already contains merge commits or GitHub cannot rebase it
  (GITHUB038).

No wait is unbounded. The end of every CI run, whatever its conclusion, and a
periodic sweep start a new execution, which decides only from the state it
reads; a run or finalization older than WAIT_LIMIT no longer holds back the
others. Waiting is only an optimization: updating one candidate too many is
harmless.

If main, the trusted checkout, the selection, its operation, its evidence, or
the selected PR's identity or head changes, the execution stops without
mutation. Candidate Git objects are fetched as data only and artifacts are
read only as bounded untrusted data; no candidate code runs. Without valid
evidence nothing is published: no version is consumed and no fragment is
deleted.
"""

from __future__ import annotations

import base64
import dataclasses
import datetime
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from typing import Any, Callable

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import evidence  # noqa: E402
import finalize  # noqa: E402

REPOSITORY = "protoslang/protos"
REMOTE_URL = "https://github.com/protoslang/protos.git"
MAINTAINER = "guillermomolina"
MAIN = "main"
MERGEABILITY_ATTEMPTS = 13
MERGEABILITY_DELAY_SECONDS = 5
DIAGNOSTIC_LIMIT = 300
# A new head may precede its CI run by some seconds. The attempts are shared
# by all candidates of one execution.
RUN_ATTEMPTS = 6
RUN_DELAY_SECONDS = 10
# Longer than the job timeouts of one FULL validation (about two hours).
WAIT_LIMIT = datetime.timedelta(hours=3)

QUERY = """
query($endCursor: String) {
  repository(owner: "protoslang", name: "protos") {
    pullRequests(first: 100, after: $endCursor, states: [OPEN], baseRefName: "main") {
      nodes {
        id number state isDraft isCrossRepository
        author { login }
        authorAssociation baseRefName headRefName headRefOid
        headRepository { nameWithOwner }
        mergeable viewerCanUpdateBranch
        autoMergeRequest { enabledAt enabledBy { login } }
      }
      pageInfo { hasNextPage endCursor }
    }
  }
}
"""

UPDATE_BRANCH = """
mutation($id: ID!, $head: GitObjectID!, $method: PullRequestBranchUpdateMethod!) {
  updatePullRequestBranch(
    input: { pullRequestId: $id, expectedHeadOid: $head, updateMethod: $method }
  ) {
    pullRequest { number headRefOid baseRefOid }
  }
}
"""

CREATE_COMMIT = """
mutation($input: CreateCommitOnBranchInput!) {
  createCommitOnBranch(input: $input) {
    commit { oid }
  }
}
"""

RECOVERY = (
    "Human recovery (no reset, no force-push): disable Auto-merge; verify that the "
    "head commit is genuinely the deterministic finalization with `python3 "
    "tools/merge_metadata/finalize.py verify-finalization --base <base> --head <commit>`; "
    "revert exactly that generated commit with an ordinary `git revert`, which "
    "restores the previous version and the consumed fragments without losing "
    "substantive changes; push; update the branch against current main through the "
    "coordinator or an ordinary history-preserving update; fresh prospective FULL "
    "validation must pass before metadata is published again. Unknown commits are "
    "never reverted automatically."
)

WAIT, VALIDATE, UPDATE, FINALIZE = "wait", "validate", "update", "finalize"

# GitHub's PullRequestBranchUpdateMethod values.
REBASE, MERGE = "REBASE", "MERGE"

# Exact updatePullRequestBranch rejections meaning that GitHub cannot rebase the
# branch, although it may still report the PR as MERGEABLE. Every other rebase
# failure (head mismatch, permission, rate limit, transport) stays fatal: it is
# not specific to one PR, or its effect on the branch is unknown.
UNREBASABLE_REASONS = frozenset({"base changed", "PullRequest::RebaseConflictError"})

HTTP_FAILURE_RE = re.compile(r"\(HTTP \d+\)")


class CoordinationError(RuntimeError):
    """Coordination stopped; GitHub state may need human attention."""


class MutationError(CoordinationError):
    """A failed GraphQL mutation, with the exact reason reported by gh."""

    def __init__(self, reason: str):
        super().__init__("GraphQL mutation failed: " + bounded(reason))
        self.reason = reason.strip().removeprefix("gh: ")
        # gh prints "gh: <message>" for the errors of a GraphQL response and
        # appends the status of an HTTP failure. Only the former is an answer
        # to the mutation; after any other failure its effect is unknown.
        self.rejected = (reason.strip().startswith("gh: ")
                         and HTTP_FAILURE_RE.search(self.reason) is None)


def bounded(text: str) -> str:
    return text.strip()[:DIAGNOSTIC_LIMIT]


def eligible(node: dict[str, Any]) -> bool:
    """Restrict the organization queue to its named maintainer's own PRs.

    authorAssociation is deliberately not checked: a private organization
    membership is reported to the integration App token as CONTRIBUTOR, so it
    cannot identify the maintainer. Identity rests on the author and Auto-merge
    activator logins plus a same-repository head branch.
    """
    request = node.get("autoMergeRequest") or None
    return bool(
        node.get("state") == "OPEN"
        and node.get("isDraft") is False
        and node.get("isCrossRepository") is False
        and node.get("baseRefName") == MAIN
        and node.get("headRefName") not in (None, "", MAIN)
        and (node.get("headRepository") or {}).get("nameWithOwner") == REPOSITORY
        and (node.get("author") or {}).get("login") == MAINTAINER
        and request is not None
        and (request.get("enabledBy") or {}).get("login") == MAINTAINER
        and node.get("id")
        and type(node.get("number")) is int
        and finalize.FULL_SHA_RE.fullmatch(node.get("headRefOid") or "")
        and request.get("enabledAt")
    )


def queue(pages: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], list[int]]:
    """Return (ordered non-conflicting eligible PRs, conflicting PR numbers)."""
    nodes = []
    for page in pages:
        if page.get("errors"):
            raise CoordinationError("GraphQL errors while listing PRs: "
                                    + bounded(json.dumps(page["errors"])))
        nodes += page["data"]["repository"]["pullRequests"]["nodes"]
    candidates = [node for node in nodes if eligible(node)]
    blocked = sorted(node["number"] for node in candidates if node.get("mergeable") == "CONFLICTING")
    ordered = sorted((node for node in candidates if node.get("mergeable") != "CONFLICTING"),
                     key=lambda node: (node["autoMergeRequest"]["enabledAt"], node["number"]))
    return ordered, blocked


def identity(node: dict[str, Any]) -> dict[str, Any]:
    """PR identity and eligibility, excluding the volatile update state."""
    return {key: value for key, value in node.items()
            if key not in ("mergeable", "viewerCanUpdateBranch")}


@dataclasses.dataclass(frozen=True, eq=False)
class Selection:
    main: str
    node: dict[str, Any]
    operation: str
    change: finalize.Transformation | None = None
    proof: dict[str, Any] | None = None

    def same_as(self, other: "Selection | None") -> bool:
        return (other is not None and other.main == self.main
                and other.operation == self.operation
                and identity(other.node) == identity(self.node)
                and other.change == self.change
                and other.proof == self.proof)


class GitHub:
    """The narrow GitHub API boundary, through the gh CLI."""

    def __init__(self, run: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run):
        self._run = run

    def _api(self, *args: str) -> Any:
        result = self._run(["gh", "api", *args], capture_output=True, text=True)
        if result.returncode != 0:
            raise CoordinationError("gh api failed: " + bounded(result.stderr))
        return json.loads(result.stdout)

    def pull_requests(self) -> list[dict[str, Any]]:
        return self._api("graphql", "--paginate", "--slurp", "-f", "query=" + QUERY)

    def main_head(self) -> str:
        sha = self._api(f"repos/{REPOSITORY}/git/ref/heads/{MAIN}")["object"]["sha"]
        if not isinstance(sha, str) or finalize.FULL_SHA_RE.fullmatch(sha) is None:
            raise CoordinationError(f"invalid main OID {sha!r}")
        return sha

    def behind(self, base: str, head: str) -> int:
        comparison = self._api(f"repos/{REPOSITORY}/compare/{base}...{head}")
        behind = comparison.get("behind_by")
        if type(behind) is not int or behind < 0:
            raise CoordinationError("invalid comparison result")
        return behind

    def mutate(self, query: str, variables: dict[str, Any]) -> dict[str, Any]:
        payload = json.dumps({"query": query, "variables": variables})
        result = self._run(["gh", "api", "graphql", "--input", "-"], input=payload,
                           capture_output=True, text=True)
        if result.returncode != 0:
            raise MutationError(result.stderr)
        response = json.loads(result.stdout)
        if response.get("errors"):
            raise CoordinationError("GraphQL mutation rejected: "
                                    + bounded(json.dumps(response["errors"])))
        return response["data"]


class Coordinator:
    def __init__(self, github: Any, fetch: Callable[[str], None], root: Path,
                 trusted: str | None,
                 log: Callable[[str], None] = print,
                 sleep: Callable[[float], None] = time.sleep,
                 reader: Any = None,
                 now: Callable[[], datetime.datetime] =
                 lambda: datetime.datetime.now(datetime.timezone.utc)):
        self.github = github
        self.now = now
        self.run_attempts = RUN_ATTEMPTS
        # Read-only Actions evidence reader with its own narrowly scoped token.
        self.reader = reader
        self.fetch = fetch
        self.root = root
        self.trusted = trusted
        self.log = log
        self.sleep = sleep
        # (PR number, head) pairs that could not be updated in this execution.
        self.not_updatable: set[tuple[int, str]] = set()

    def snapshot(self) -> tuple[str, list[dict[str, Any]], list[int]]:
        ordered, blocked = queue(self.github.pull_requests())
        return self.github.main_head(), ordered, blocked

    def finalized(self, main: str, node: dict[str, Any]) -> bool:
        try:
            finalize.verify_finalization(self.root, main, node["headRefOid"])
        except finalize.FinalizationError:
            return False
        return True

    def proof(self, main: str, node: dict[str, Any], head: str, purpose: str) -> dict[str, Any] | None:
        """Exact successful prospective FULL evidence for (PR, main, head), or None."""
        if self.reader is None:
            self.log(f"::warning::PR #{node['number']}: no evidence reader; {purpose} refused.")
            return None
        try:
            return evidence.find_prospective(self.reader, self.root, node["number"], main, head)
        except (evidence.EvidenceError, finalize.FinalizationError) as exc:
            self.log(f"::warning::PR #{node['number']}: {purpose} refused: "
                     + str(exc)[:DIAGNOSTIC_LIMIT])
            return None

    def latest_run(self, head: str, wait: bool = False) -> dict[str, Any] | None:
        """The run that represents this head; ``wait`` allows it to appear."""
        if self.reader is None:
            return None
        while True:
            try:
                run = evidence.latest_run(self.reader, head)
            except evidence.EvidenceError as exc:
                raise CoordinationError("cannot read CI runs: " + bounded(str(exc))) from exc
            if run is not None or not wait or self.run_attempts <= 0:
                return run
            self.run_attempts -= 1
            self.sleep(RUN_DELAY_SECONDS)

    def validating(self, node: dict[str, Any]) -> bool:
        """True while a CI run of this exact head can still finish in time."""
        run = self.latest_run(node["headRefOid"], wait=True)
        if run is None or run.get("status") == "completed":
            return False
        started = evidence.timestamp(run.get("run_started_at") or run.get("created_at"), "run start")
        if self.now() - started < WAIT_LIMIT:
            return True
        self.log(f"::warning::PR #{node['number']}: CI run {run.get('id')} has not finished after "
                 f"{WAIT_LIMIT}; it no longer holds back other candidates. Cancel it if it is stuck.")
        return False

    def integrating(self, node: dict[str, Any]) -> bool:
        """True while a validly finalized head can still be accepted and merged."""
        head = node["headRefOid"]
        run = self.latest_run(head)
        if run is not None and run.get("status") == "completed" and run.get("conclusion") != "success":
            self.log(f"::warning::PR #{node['number']}: acceptance run {run.get('id')} of the finalized "
                     f"head ended as {run.get('conclusion')}; skipping. Re-running it can still "
                     "integrate the PR while main has not moved.")
            return False
        if self.now() - evidence.committed_at(self.root, head) >= WAIT_LIMIT:
            self.log(f"::warning::PR #{node['number']} was finalized more than {WAIT_LIMIT} ago and "
                     "is not merged; skipping.")
            return False
        return True

    def failed(self, node: dict[str, Any]) -> bool:
        """True when the last FULL validation of this stale head was rejected."""
        run = self.latest_run(node["headRefOid"])
        try:
            return run is not None and evidence.validation_failed(self.reader, run)
        except evidence.EvidenceError as exc:
            raise CoordinationError("cannot read CI jobs: " + bounded(str(exc))) from exc

    def carries_version_change(self, main: str, node: dict[str, Any]) -> bool:
        """True when the head changed the version of its fork point from main."""
        head = node["headRefOid"]
        fork = finalize.git_text(self.root, "merge-base", main, head)
        return (finalize.root_version(finalize.text_at(self.root, head, finalize.POM), "head")
                != finalize.root_version(finalize.text_at(self.root, fork, finalize.POM), "fork"))

    def contains_merges(self, main: str, head: str) -> bool:
        """True when the branch has merge commits of its own.

        A rebase drops them, with any change made in them, and replays the
        original commits, which repeats the conflicts they resolved.
        """
        return bool(finalize.git_text(self.root, "rev-list", "--merges", "--max-count=1",
                                      f"{main}..{head}"))

    def select(self, main: str, ordered: list[dict[str, Any]]) -> Selection | None:
        """The one effective queue selection, used before every decision."""
        self.fetch(main)
        current = {}
        for node in ordered:
            current[node["number"]] = self.github.behind(main, node["headRefOid"]) == 0
            if current[node["number"]]:
                self.fetch(node["headRefOid"])
                if self.finalized(main, node):
                    parent = finalize.parents(self.root, node["headRefOid"])[0]
                    proof = self.proof(main, node, parent, "acceptance of the finalized head")
                    if proof is not None:
                        if self.integrating(node):
                            return Selection(main, node, WAIT, proof=proof)
                        continue
                    self.log(f"::warning::PR #{node['number']} carries a finalization without "
                             "verified prospective FULL evidence for current main (premature "
                             "or stale finalization); skipping. " + RECOVERY)
        stale, unvalidated = [], []
        for node in ordered:
            number = node["number"]
            self.fetch(node["headRefOid"])
            if self.carries_version_change(main, node):
                self.log(f"::warning::PR #{number} carries stale finalization metadata or "
                         "a direct version change; skipping. " + RECOVERY)
                continue
            if not current[number]:
                if (number, node["headRefOid"]) not in self.not_updatable:
                    stale.append(node)
                continue
            try:
                change = finalize.calculate(self.root, main, node["headRefOid"])
            except finalize.FinalizationError as exc:
                self.log(f"::warning::PR #{number} cannot be finalized: {exc}")
                continue
            proof = self.proof(main, node, node["headRefOid"], "finalization")
            if proof is not None:
                return Selection(main, node, FINALIZE, change, proof)
            self.log(f"PR #{number} is waiting for successful prospective FULL validation; "
                     "nothing is published and later validated candidates may proceed.")
            unvalidated.append(node)
        if not stale:
            return None
        for node in unvalidated:
            if self.validating(node):
                return Selection(main, node, VALIDATE)
        # A rejected candidate is validated again, against the new main, only
        # when no other stale candidate is left.
        return Selection(main, next((node for node in stale if not self.failed(node)), stale[0]),
                         UPDATE)

    def recheck(self, selected: Selection) -> Selection | None:
        """Re-read everything and require the identical effective selection."""
        main, ordered, _ = self.snapshot()
        if main != selected.main:
            self.log("Main changed since selection; stopping without mutation.")
            return None
        fresh = self.select(main, ordered)
        if not selected.same_as(fresh):
            self.log(f"Selection of PR #{selected.node['number']} changed; "
                     "stopping without mutation.")
            return None
        return fresh

    def run(self) -> str:
        main, ordered, blocked = self.snapshot()
        if self.trusted is not None and main != self.trusted:
            self.log(f"Trusted checkout {self.trusted} is no longer main {main}; stopping "
                     "without mutation. A fresh event or manual dispatch recovers.")
            return "stale-checkout"
        if blocked:
            self.log("::warning::Skipping conflicting PRs: " + ", ".join(map(str, blocked)))
        if not ordered:
            if blocked:
                self.log("::warning::All eligible Auto-merge PRs have conflicts.")
                return "blocked"
            self.log("No eligible Auto-merge PR; nothing to do.")
            return "idle"
        while True:
            selected = self.select(main, ordered)
            if selected is None:
                self.log("::warning::No eligible PR can be updated or finalized.")
                return "blocked"
            if selected.operation == WAIT:
                self.log(f"PR #{selected.node['number']} is finalized and current; waiting for "
                         "the required check and native Auto-merge.")
                return "waiting"
            if selected.operation == VALIDATE:
                self.log(f"PR #{selected.node['number']} is current and its CI run is waiting or "
                         "running; no other PR is updated until that run ends.")
                return "validating"
            if selected.operation == FINALIZE:
                return self.finalize(selected)
            outcome = self.update_branch(selected)
            # Each rejection excludes one more candidate, so this terminates.
            if outcome != "rejected":
                return outcome

    def update_branch(self, selected: Selection) -> str:
        number = selected.node["number"]
        for attempt in range(MERGEABILITY_ATTEMPTS):
            fresh = self.recheck(selected)
            if fresh is None:
                return "stopped"
            # Permission and mergeability come only from this coherent re-read
            # of the exact selected PR.
            candidate = fresh.node
            if candidate.get("viewerCanUpdateBranch") is not True:
                self.log(f"::warning::PR #{number} cannot be updated; skipping.")
                self.not_updatable.add((number, candidate["headRefOid"]))
                return "rejected"
            state = candidate.get("mergeable")
            if state == "MERGEABLE":
                break
            if state == "CONFLICTING":
                self.log(f"::warning::PR #{number} has conflicts.")
                return "stopped"
            if state != "UNKNOWN":
                raise CoordinationError(f"unexpected mergeability: {state}")
            if attempt == MERGEABILITY_ATTEMPTS - 1:
                self.log(f"::warning::PR #{number} mergeability remains UNKNOWN; skipping.")
                self.not_updatable.add((number, candidate["headRefOid"]))
                return "rejected"
            self.log(f"PR #{number} mergeability UNKNOWN; retrying.")
            self.sleep(MERGEABILITY_DELAY_SECONDS)
        head = candidate["headRefOid"]
        methods = (MERGE,) if self.contains_merges(selected.main, head) else (REBASE, MERGE)
        rejections = []
        for method in methods:
            try:
                data = self.github.mutate(
                    UPDATE_BRANCH, {"id": candidate["id"], "head": head, "method": method})
                break
            except MutationError as exc:
                # GitHub does not document the reasons for rejecting a merge, so
                # any explicit rejection only skips the PR: a fatal error would
                # repeat in every execution and block the whole queue.
                if not (exc.rejected if method == MERGE else exc.reason in UNREBASABLE_REASONS):
                    raise
                # One line: the reason is part of a workflow command.
                rejections.append(f"{method}: {bounded(' '.join(exc.reason.split()))}")
            # The same rejection could come from a concurrent change: only an
            # unchanged selection proves that the branch itself is the cause.
            if self.recheck(selected) is None:
                return "stopped"
        else:
            self.not_updatable.add((number, head))
            self.log(f"::warning::PR #{number} cannot be updated by GitHub "
                     f"({'; '.join(rejections)}); skipping. Its branch and Auto-merge settings "
                     "are unchanged. Human recovery: bring the branch up to date with current "
                     "main, for example with an ordinary merge of main.")
            return "rejected"
        pull = (data.get("updatePullRequestBranch") or {}).get("pullRequest") or {}
        reported = pull.get("headRefOid") or ""
        if pull.get("number") != number or finalize.FULL_SHA_RE.fullmatch(reported) is None:
            raise CoordinationError(f"invalid updatePullRequestBranch result for PR #{number}")
        _, ordered, _ = self.snapshot()
        actual = next((n["headRefOid"] for n in ordered if n["number"] == number), None)
        self.log(f"Requested native {method} update of PR #{number}: previous head {head}, "
                 f"reported head {reported}, current head {actual} (may still be converging). "
                 "The synchronize event resumes coordination; nothing is claimed here.")
        return "updated"

    def finalize(self, selected: Selection) -> str:
        fresh = self.recheck(selected)
        if fresh is None:
            return "stopped"
        node, change = fresh.node, fresh.change
        number, head = node["number"], node["headRefOid"]
        if node["headRefName"] == MAIN:
            raise CoordinationError("refusing to commit to main")
        for path in change.files:
            if path not in finalize.MODIFIABLE:
                raise CoordinationError(f"refusing to modify unexpected path {path}")
        for path in change.additions:
            if (finalize.SPECIFICATION_ARCHIVE_RE.fullmatch(path) is None
                    and finalize.IMPLEMENTATION_ARCHIVE_RE.fullmatch(path) is None):
                raise CoordinationError(f"refusing to create unexpected path {path}")
            if finalize.git(self.root, "cat-file", "-e", f"{head}:{path}",
                            check=False).returncode == 0:
                raise CoordinationError(f"refusing to overwrite existing archive {path}")
        for path in change.deletions:
            if path.rpartition("/")[0] not in finalize.PENDING_DIRECTORIES:
                raise CoordinationError(f"refusing to delete unexpected path {path}")
        contents = {**change.files, **change.additions}
        variables = {"input": {
            "branch": {"repositoryNameWithOwner": REPOSITORY, "branchName": node["headRefName"]},
            "expectedHeadOid": head,
            "message": {"headline": change.headline},
            "fileChanges": {
                "additions": [{"path": path, "contents": base64.b64encode(data).decode("ascii")}
                              for path, data in sorted(contents.items())],
                "deletions": [{"path": path} for path in change.deletions],
            },
        }}
        data = self.github.mutate(CREATE_COMMIT, variables)
        oid = ((data.get("createCommitOnBranch") or {}).get("commit") or {}).get("oid")
        if not oid or finalize.FULL_SHA_RE.fullmatch(oid) is None:
            raise CoordinationError(f"missing createCommitOnBranch result for PR #{number}")
        self.fetch(oid)
        verified = finalize.verify_finalization(self.root, selected.main, oid)
        if (finalize.parents(self.root, oid) != [head] or verified != change
                or finalize.tree(self.root, oid) != fresh.proof["validatedTree"]):
            raise CoordinationError(f"published commit {oid} of PR #{number} is not the "
                                    "validated prospective transformation")
        _, ordered, _ = self.snapshot()
        actual = next((n["headRefOid"] for n in ordered if n["number"] == number), None)
        self.log(f"Finalized PR #{number} as {change.version} with commit {oid}; "
                 f"current PR head {actual}. Native Auto-merge and the required check decide.")
        return "finalized"


def fetch_pull(root: Path, token: str,
               run: Callable[..., subprocess.CompletedProcess[bytes]] = subprocess.run
               ) -> Callable[[str], None]:
    """Fetch exact OIDs from the canonical repository as data.

    The authentication header is supplied only through the per-process Git
    environment configuration (GIT_CONFIG_COUNT/KEY/VALUE): never in process
    arguments, repository configuration, exceptions or logs.
    """
    header = "AUTHORIZATION: basic " + base64.b64encode(
        ("x-access-token:" + token).encode()).decode("ascii")

    def fetch(expected: str) -> None:
        if not isinstance(expected, str) or finalize.FULL_SHA_RE.fullmatch(expected) is None:
            raise CoordinationError("refusing to fetch an invalid OID")
        if finalize.git(root, "cat-file", "-e", expected + "^{commit}", check=False).returncode == 0:
            return
        environment = dict(os.environ, GIT_TERMINAL_PROMPT="0", GIT_CONFIG_COUNT="1",
                           GIT_CONFIG_KEY_0="http.https://github.com/.extraheader",
                           GIT_CONFIG_VALUE_0=header)
        result = run(["git", "fetch", "--no-tags", "--quiet", REMOTE_URL, expected],
                     cwd=root, env=environment, capture_output=True)
        if result.returncode != 0:
            # Raw Git output is deliberately not echoed.
            raise CoordinationError(f"authenticated fetch of {expected} from {REPOSITORY} "
                                    f"failed with exit status {result.returncode}")
        finalize.commit(root, expected, "fetched object")
    return fetch


def main() -> int:
    root = finalize.ROOT
    try:
        trusted = finalize.git_text(root, "rev-parse", "HEAD")
        reader = evidence.GitHub(token=os.environ["EVIDENCE_TOKEN"])
        coordinator = Coordinator(GitHub(), fetch_pull(root, os.environ["GH_TOKEN"]), root, trusted,
                                  reader=reader)
        coordinator.run()
    except KeyError:
        print("::error::integration coordination failed: GH_TOKEN or EVIDENCE_TOKEN is not set")
        return 1
    except (CoordinationError, finalize.FinalizationError) as exc:
        print(f"::error::integration coordination failed: {exc}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
