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

"""Queue coordination against a mocked GitHub boundary and local Git objects."""

import base64
import dataclasses
import datetime
from pathlib import Path
import sys
import unittest
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_merge_metadata import Repository  # noqa: E402
import coordinate  # noqa: E402
import evidence  # noqa: E402
import finalize  # noqa: E402


def node(number, head, enabled="2026-12-14T10:00:%02dZ", **changes):
    value = {
        "id": "PR_%d" % number, "number": number, "state": "OPEN", "isDraft": False,
        "isCrossRepository": False, "author": {"login": "guillermomolina"},
        "authorAssociation": "MEMBER", "baseRefName": "main",
        "headRefName": "branch-%d" % number, "headRefOid": head,
        "headRepository": {"nameWithOwner": "protoslang/protos"},
        "mergeable": "MERGEABLE", "viewerCanUpdateBranch": True,
        "autoMergeRequest": {"enabledAt": enabled % number,
                             "enabledBy": {"login": "guillermomolina"}},
    }
    value.update(changes)
    return value


class MaintainerEligibilityTests(unittest.TestCase):
    def test_organization_membership_preserves_the_named_maintainer_boundary(self):
        head = "a" * 40
        self.assertTrue(coordinate.eligible(node(1, head)))
        self.assertFalse(coordinate.eligible(node(
            1, head, author={"login": "another-member"})))
        # A private organization membership is seen by the App as CONTRIBUTOR.
        for association in ("MEMBER", "OWNER", "COLLABORATOR", "CONTRIBUTOR"):
            self.assertTrue(coordinate.eligible(node(
                1, head, authorAssociation=association)))
        self.assertFalse(coordinate.eligible(node(
            1, head, headRepository={"nameWithOwner": "guillermomolina/protos"})))
        self.assertFalse(coordinate.eligible(node(
            1, head, autoMergeRequest={
                "enabledAt": "2026-12-22T10:00:00Z",
                "enabledBy": {"login": "another-member"}})))


class FakeGitHub:
    """Simulates GitHub over the fixture repository; main is never written."""

    def __init__(self, repo, main, nodes):
        self.repo, self.main, self.nodes = repo, main, nodes
        self.mutations = []
        self.on_read = None
        self.fail_mutation = None
        # PR id -> {update method: rejection, as reported by gh}.
        self.reject_update = {}

    def pull_requests(self):
        if self.on_read:
            self.on_read(self)
        return [{"data": {"repository": {"pullRequests": {
            "nodes": [dict(n) for n in self.nodes],
            "pageInfo": {"hasNextPage": False, "endCursor": None}}}}}]

    def main_head(self):
        return self.main

    def behind(self, base, head):
        return 0 if finalize.is_ancestor(self.repo.root, base, head) else 1

    def mutate(self, query, variables):
        self.mutations.append((query, variables))
        if self.fail_mutation:
            raise coordinate.CoordinationError(self.fail_mutation)
        if "updatePullRequestBranch" in query:
            rejection = self.reject_update.get(variables["id"], {}).get(variables["method"])
            if rejection is not None:
                raise coordinate.MutationError(rejection)
            pr = next(n for n in self.nodes if n["id"] == variables["id"])
            return {"updatePullRequestBranch": {"pullRequest": {
                "number": pr["number"], "headRefOid": variables["head"]}}}
        data = variables["input"]
        pr = next(n for n in self.nodes if n["headRefName"] == data["branch"]["branchName"])
        if data["expectedHeadOid"] != pr["headRefOid"]:
            raise coordinate.CoordinationError("expected head mismatch")
        self.repo.checkout(pr["headRefOid"])
        for addition in data["fileChanges"]["additions"]:
            self.repo.write(addition["path"], base64.b64decode(addition["contents"]).decode())
        for deletion in data["fileChanges"]["deletions"]:
            self.repo.remove(deletion["path"])
        oid = self.repo.commit(data["message"]["headline"])
        pr["headRefOid"] = oid
        return {"createCommitOnBranch": {"commit": {"oid": oid}}}


def update(number, head, method="REBASE"):
    """The variables of one updatePullRequestBranch request."""
    return {"id": "PR_%d" % number, "head": head, "method": method}


def reject(rebase=None, merge=None):
    return {method: reason for method, reason in (("REBASE", rebase), ("MERGE", merge))
            if reason is not None}


class CoordinationTests(unittest.TestCase):
    def setUp(self):
        self.repo = Repository(self)
        self.logs = []
        # Successful prospective FULL evidence, keyed by exact (main, head).
        # None means every current candidate has passed FULL validation.
        self.validated = None
        patcher = mock.patch.object(coordinate.evidence, "find_prospective",
                                    side_effect=self.find_prospective)
        patcher.start()
        self.addCleanup(patcher.stop)
        # CI runs by head; by default every head has a finished run.
        self.runs = {}
        self.rejected = set()
        for name, fake in (("latest_run", self.latest_run),
                           ("validation_failed", lambda reader, run: run["head_sha"] in self.rejected)):
            patcher = mock.patch.object(coordinate.evidence, name, side_effect=fake)
            patcher.start()
            self.addCleanup(patcher.stop)
        self.now = datetime.datetime(2000, 1, 1, tzinfo=datetime.timezone.utc)

    def latest_run(self, reader, head):
        run = self.runs.get(head, self.ci_run(head, "completed", "success"))
        return run() if callable(run) else run

    @staticmethod
    def ci_run(head, status, conclusion=None, started="2000-01-01T00:00:00Z"):
        return {"id": 9, "head_sha": head, "status": status, "conclusion": conclusion,
                "run_started_at": started}

    def find_prospective(self, reader, root, number, base, head):
        if self.validated is not None and (base, head) not in self.validated:
            raise evidence.EvidenceError("no successful prospective FULL evidence (failed)")
        _, commit, tree = finalize.prospective_commit(root, base, head)
        return {"runId": 7, "runAttempt": 1, "pr": number, "base": base, "head": head,
                "validatedCommit": commit, "validatedTree": tree}

    def coordinator(self, github, trusted="main"):
        fetched = []
        trusted = github.main if trusted == "main" else trusted
        result = coordinate.Coordinator(github, fetched.append, self.repo.root, trusted,
                                        log=self.logs.append, sleep=lambda _: None,
                                        reader=object(), now=lambda: self.now)
        result.fetched = fetched
        return result

    def branch(self, name, base=None):
        self.repo.checkout(base or self.repo.base)
        return self.repo.substantive(name)

    def test_current_unfinalized_pr_is_finalized_once(self):
        github = FakeGitHub(self.repo, self.repo.base, [node(1, self.branch("one"))])
        self.assertEqual("finalized", self.coordinator(github).run())
        query, variables = github.mutations[0]
        self.assertIn("createCommitOnBranch", query)
        data = variables["input"]
        self.assertEqual("branch-1", data["branch"]["branchName"])
        self.assertEqual("protoslang/protos", data["branch"]["repositoryNameWithOwner"])
        self.assertEqual("Finalize integration metadata for 0.4.289", data["message"]["headline"])
        self.assertEqual({"pom.xml", "CHANGELOG.md", "spec/PROTOS_SPEC_CHANGELOG.md"},
                         {a["path"] for a in data["fileChanges"]["additions"]})
        # Duplicate event: already finalized and current, no further mutation.
        self.assertEqual("waiting", self.coordinator(github).run())
        self.assertEqual(1, len(github.mutations))

    def test_two_prs_receive_consecutive_versions(self):
        one, two = self.branch("one"), self.branch("two")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, one), node(2, two)])
        self.assertEqual("finalized", self.coordinator(github).run())
        # Native Auto-merge integrates PR 1 (fast-forward for the fixture).
        github.main = github.nodes[0]["headRefOid"]
        github.nodes = github.nodes[1:]
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertIn("updatePullRequestBranch", github.mutations[-1][0])
        self.assertEqual(two, github.mutations[-1][1]["head"])
        # Simulate the native rebase result of PR 2 onto the new main.
        github.nodes[0]["headRefOid"] = self.branch("two", github.main)
        self.assertEqual("finalized", self.coordinator(github).run())
        head = github.nodes[0]["headRefOid"]
        self.assertIn("<version>0.4.290-SNAPSHOT</version>", self.repo.text(head, "pom.xml"))

    def test_finalized_current_candidate_is_not_preempted(self):
        conflicting = self.branch("first")
        finalized = self.repo.finalize(self.repo.base, self.branch("second"))
        github = FakeGitHub(self.repo, self.repo.base,
                            [node(1, conflicting), node(2, finalized)])
        self.assertEqual("waiting", self.coordinator(github).run())
        self.assertEqual([], github.mutations)

    def test_stale_unfinalized_pr_uses_native_guarded_update(self):
        head = self.branch("one")
        self.repo.checkout(self.repo.base)
        main = self.repo.finalize(self.repo.base, self.repo.substantive("main"))
        github = FakeGitHub(self.repo, main, [node(1, head)])
        self.assertEqual("updated", self.coordinator(github).run())
        query, variables = github.mutations[0]
        self.assertIn("expectedHeadOid: $head, updateMethod: $method", query)
        self.assertEqual(update(1, head), variables)

    def test_previously_finalized_stale_pr_requires_human_recovery(self):
        stale = self.repo.finalize(self.repo.base, self.branch("one"))
        self.repo.checkout(self.repo.base)
        main = self.repo.finalize(self.repo.base, self.repo.substantive("main"))
        github = FakeGitHub(self.repo, main, [node(1, stale)])
        self.assertEqual("blocked", self.coordinator(github).run())
        self.assertEqual([], github.mutations)
        self.assertTrue(any("git revert" in line for line in self.logs))

    def test_conflicting_and_external_prs_are_excluded(self):
        head = self.branch("one")
        nodes = [node(1, head, mergeable="CONFLICTING"),
                 node(2, head, isCrossRepository=True,
                      headRepository={"nameWithOwner": "someone/protos"}),
                 node(3, head, author={"login": "someone"}, authorAssociation="CONTRIBUTOR"),
                 node(4, head, autoMergeRequest=None),
                 node(5, head, isDraft=True)]
        github = FakeGitHub(self.repo, self.repo.base, nodes)
        self.assertEqual("blocked", self.coordinator(github).run())
        github.nodes = nodes[1:]
        self.assertEqual("idle", self.coordinator(github).run())
        self.assertEqual([], github.mutations)

    def test_concurrent_changes_stop_without_mutation(self):
        def move_main(github):
            github.main = self.repo.git("rev-parse", "HEAD")

        def move_head(github):
            github.nodes[0]["headRefOid"] = self.repo.base

        def disable(github):
            github.nodes[0]["autoMergeRequest"] = None

        def preempt(github):
            github.nodes.insert(0, node(9, github.nodes[0]["headRefOid"], enabled="2026-01-01T00:00:%02dZ"))

        for label, change in (("main", move_main), ("head", move_head),
                              ("eligibility", disable), ("selection", preempt)):
            with self.subTest(label=label):
                github = FakeGitHub(self.repo, self.repo.base, [node(1, self.branch(label))])
                coordinator = self.coordinator(github)
                reads = []

                def on_read(g, reads=reads, change=change):
                    reads.append(1)
                    if len(reads) == 2:
                        if label == "main":
                            self.repo.checkout(self.repo.base)
                            self.repo.substantive("moved-" + label)
                        change(g)
                github.on_read = on_read
                self.assertEqual("stopped", coordinator.run())
                self.assertEqual([], github.mutations)

    def test_mutation_failures_are_reported(self):
        for message in ("GraphQL mutation rejected", "expected head mismatch"):
            with self.subTest(message=message):
                github = FakeGitHub(self.repo, self.repo.base, [node(1, self.branch("f"))])
                github.fail_mutation = message
                with self.assertRaises(coordinate.CoordinationError):
                    self.coordinator(github).run()

    def advanced_main(self):
        self.repo.checkout(self.repo.base)
        return self.repo.finalize(self.repo.base, self.repo.substantive("main"))

    def merged_branch(self, name):
        """(new main, head of a stale branch that merged an earlier main)."""
        head, merged = self.branch(name), self.advanced_main()
        self.repo.checkout(head)
        self.repo.git("merge", "-q", "--no-ff", "-m", "Merge main", merged)
        head = self.repo.git("rev-parse", "HEAD")
        self.repo.checkout(merged)
        return self.repo.finalize(merged, self.repo.substantive("later")), head

    def test_branch_with_merges_is_merged_without_trying_a_rebase(self):
        main, head = self.merged_branch("one")
        github = FakeGitHub(self.repo, main, [node(1, head)])
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual([update(1, head, "MERGE")],
                         [variables for _, variables in github.mutations])
        self.assertIn("expectedHeadOid: $head, updateMethod: $method", github.mutations[0][0])

    def test_merges_already_in_main_do_not_prevent_a_rebase(self):
        merged, head = self.merged_branch("one")
        # A branch created from a main whose own history contains a merge.
        self.repo.checkout(merged)
        self.repo.git("merge", "-q", "--no-ff", "-m", "Merge", head)
        fork = self.repo.git("rev-parse", "HEAD")
        two = self.branch("two", fork)
        self.repo.checkout(fork)
        github = FakeGitHub(self.repo, self.repo.substantive("newer"), [node(2, two)])
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual([update(2, two)], [variables for _, variables in github.mutations])

    def test_unrebasable_pr_is_merged_instead(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        for reason in ("base changed", "PullRequest::RebaseConflictError"):
            with self.subTest(reason=reason):
                github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
                github.reject_update = {"PR_1": reject(f"gh: {reason}\n")}
                self.assertEqual("updated", self.coordinator(github).run())
                self.assertEqual([update(1, one), update(1, one, "MERGE")],
                                 [variables for _, variables in github.mutations])
        self.assertFalse(any("cannot be updated" in line for line in self.logs))

    def test_pr_rejected_by_both_methods_does_not_block_stale_second(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
        github.reject_update = {"PR_1": reject("gh: PullRequest::RebaseConflictError\n",
                                               "gh: some undocumented\nreason\n")}
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual([update(1, one), update(1, one, "MERGE"), update(2, two)],
                         [variables for _, variables in github.mutations])
        warnings = [line for line in self.logs if "cannot be updated by GitHub" in line]
        self.assertEqual(1, len(warnings))
        self.assertTrue(warnings[0].startswith(
            "::warning::PR #1 cannot be updated by GitHub (REBASE: "
            "PullRequest::RebaseConflictError; MERGE: some undocumented reason)"))

    def test_rejected_branch_with_merges_does_not_block_stale_second(self):
        main, one = self.merged_branch("one")
        two = self.branch("two")
        github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
        github.reject_update = {"PR_1": reject(merge="gh: some undocumented reason\n")}
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual([update(1, one, "MERGE"), update(2, two)],
                         [variables for _, variables in github.mutations])

    def test_unrebasable_first_pr_does_not_block_validated_second(self):
        one, main = self.branch("one"), self.advanced_main()
        github = FakeGitHub(self.repo, main, [node(1, one), node(2, self.branch("two", main))])
        github.reject_update = {"PR_1": reject("gh: base changed\n")}
        # Validated work is published before anything is rebased.
        self.assertEqual("finalized", self.coordinator(github).run())
        self.assertEqual(1, len(github.mutations))
        self.assertEqual("branch-2", github.mutations[0][1]["input"]["branch"]["branchName"])
        self.assertEqual(one, github.nodes[0]["headRefOid"])

    def test_only_rejected_pr_is_reported_once_without_retry(self):
        github = FakeGitHub(self.repo, self.advanced_main(), [node(1, self.branch("one"))])
        github.reject_update = {"PR_1": reject("gh: base changed\n", "gh: base changed\n")}
        self.assertEqual("blocked", self.coordinator(github).run())
        self.assertEqual(2, len(github.mutations))
        self.assertEqual(1, sum("PR #1 cannot be updated by GitHub" in line for line in self.logs))

    def test_rebase_rejected_during_concurrent_change_stops(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        moved = self.branch("moved")

        def move_main(github):
            github.main = moved

        def move_head(github):
            github.nodes[0]["headRefOid"] = moved

        for reason in ("base changed", "PullRequest::RebaseConflictError"):
            for label, change in (("main", move_main), ("head", move_head)):
                with self.subTest(reason=reason, label=label):
                    github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
                    github.reject_update = {"PR_1": reject(f"gh: {reason}\n")}
                    github.on_read = lambda g, change=change: change(g) if g.mutations else None
                    self.assertEqual("stopped", self.coordinator(github).run())
                    self.assertEqual(1, len(github.mutations))

    def test_merge_rejected_during_concurrent_change_stops(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        moved = self.branch("moved")

        def move_main(github):
            github.main = moved

        def move_head(github):
            github.nodes[0]["headRefOid"] = moved

        for label, change in (("main", move_main), ("head", move_head)):
            with self.subTest(label=label):
                github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
                github.reject_update = {"PR_1": reject("gh: base changed\n", "gh: base changed\n")}
                github.on_read = (lambda g, change=change:
                                  change(g) if len(g.mutations) == 2 else None)
                self.assertEqual("stopped", self.coordinator(github).run())
                self.assertEqual(2, len(github.mutations))

    def test_merge_failure_with_unknown_effect_fails_the_run(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        for reason in ("gh: Bad Gateway (HTTP 502)", "error connecting to api.github.com", ""):
            with self.subTest(reason=reason):
                github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
                github.reject_update = {"PR_1": reject("gh: base changed\n", reason)}
                with self.assertRaises(coordinate.MutationError):
                    self.coordinator(github).run()
                self.assertEqual(2, len(github.mutations))

    def test_other_update_failures_still_fail_the_run(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        for reason in ("gh: expected head mismatch", "gh: base changed (HTTP 502)",
                       "gh: PullRequest::RebaseConflictError (HTTP 502)",
                       "gh: API rate limit exceeded", ""):
            with self.subTest(reason=reason):
                github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
                github.reject_update = {"PR_1": reject(reason)}
                with self.assertRaises(coordinate.MutationError):
                    self.coordinator(github).run()
                self.assertEqual(1, len(github.mutations))

    def test_mutation_boundary_reports_the_exact_gh_reason(self):
        result = mock.Mock(returncode=1, stdout="", stderr="gh: base changed\n")
        github = coordinate.GitHub(run=mock.Mock(return_value=result))
        with self.assertRaises(coordinate.MutationError) as caught:
            github.mutate(coordinate.UPDATE_BRANCH, {})
        self.assertEqual("base changed", caught.exception.reason)
        self.assertEqual("GraphQL mutation failed: gh: base changed", str(caught.exception))

    def test_unfinalizable_pr_is_skipped(self):
        self.repo.checkout(self.repo.base)
        missing = self.repo.substantive("bad", fragment=False)
        github = FakeGitHub(self.repo, self.repo.base, [node(1, missing)])
        self.assertEqual("blocked", self.coordinator(github).run())
        self.assertTrue(any("no implementation" in line for line in self.logs))

    def test_never_mutates_main_and_never_executes_candidate_code(self):
        head = self.branch("one")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, head)])
        real = __import__("subprocess")
        with mock.patch.object(finalize, "subprocess") as boundary:
            boundary.run.side_effect = real.run
            self.coordinator(github).run()
        run = boundary.run
        programs = {call.args[0][0] for call in run.call_args_list}
        self.assertEqual({"git"}, programs)
        commands = {call.args[0][1] for call in run.call_args_list}
        self.assertFalse(commands & {"push", "commit", "checkout", "merge", "reset"})
        self.assertNotEqual("main", github.mutations[0][1]["input"]["branch"]["branchName"])
        self.assertEqual(self.repo.base, github.main)

    def test_unfinalizable_first_pr_does_not_block_second(self):
        self.repo.checkout(self.repo.base)
        missing = self.repo.substantive("bad", fragment=False)
        valid = self.branch("good")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, missing), node(2, valid)])
        self.assertEqual("finalized", self.coordinator(github).run())
        self.assertEqual("branch-2", github.mutations[0][1]["input"]["branch"]["branchName"])

    def test_stale_finalized_first_pr_does_not_block_second(self):
        stale = self.repo.finalize(self.repo.base, self.branch("one"))
        self.repo.checkout(self.repo.base)
        main = self.repo.finalize(self.repo.base, self.repo.substantive("main"))
        valid = self.branch("two", main)
        github = FakeGitHub(self.repo, main, [node(1, stale), node(2, valid)])
        self.assertEqual("finalized", self.coordinator(github).run())
        self.assertEqual("branch-2", github.mutations[0][1]["input"]["branch"]["branchName"])

    def test_effective_selection_change_during_recheck(self):
        self.repo.checkout(self.repo.base)
        missing = self.repo.substantive("bad2", fragment=False)
        valid = self.branch("good")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, missing), node(2, valid)])
        reads = []

        def on_read(g):
            reads.append(1)
            if len(reads) == 2:
                # The skipped PR becomes finalizable: the effective selection moves.
                g.nodes[0]["headRefOid"] = self.branch("fixed")
        github.on_read = on_read
        self.assertEqual("stopped", self.coordinator(github).run())
        self.assertEqual([], github.mutations)

    def test_rebase_state_never_comes_from_another_pr(self):
        head = self.branch("one")
        other = self.branch("two")
        self.repo.checkout(self.repo.base)
        main = self.repo.finalize(self.repo.base, self.repo.substantive("main"))
        github = FakeGitHub(self.repo, main, [
            node(1, head, viewerCanUpdateBranch=False),
            node(2, other, enabled="2026-12-14T11:00:%02dZ")])
        # The blocked PR is never updated, and it does not block the next one.
        self.assertEqual("updated", self.coordinator(github).run())
        github.nodes[0]["viewerCanUpdateBranch"] = True
        github.nodes[0]["mergeable"] = "UNKNOWN"
        github.nodes[1]["mergeable"] = "MERGEABLE"
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual([update(2, other)] * 2,
                         [variables for _, variables in github.mutations])

    def test_main_beyond_trusted_checkout_stops(self):
        github = FakeGitHub(self.repo, self.repo.base, [node(1, self.branch("one"))])
        self.assertEqual("stale-checkout", self.coordinator(github, trusted="f" * 40).run())
        self.assertEqual([], github.mutations)

    def test_removed_finalized_pr_lets_next_progress(self):
        for label, change in (("auto-merge disabled", dict(autoMergeRequest=None)),
                              ("draft", dict(isDraft=True)),
                              ("closed", dict(state="CLOSED"))):
            with self.subTest(label=label):
                finalized = self.repo.finalize(self.repo.base, self.branch("first-" + label))
                github = FakeGitHub(self.repo, self.repo.base,
                                    [node(1, finalized), node(2, self.branch("next-" + label))])
                self.assertEqual("waiting", self.coordinator(github).run())
                github.nodes[0].update(change)
                self.assertEqual("finalized", self.coordinator(github).run())
                self.assertEqual("branch-2",
                                 github.mutations[-1][1]["input"]["branch"]["branchName"])

    def test_fetch_failure_never_exposes_credentials(self):
        token = "ghs_secretTOKEN123"
        encoded = base64.b64encode(("x-access-token:" + token).encode()).decode()
        calls = []

        def run(arguments, **options):
            calls.append((arguments, options))
            return mock.Mock(returncode=128, stdout=b"",
                             stderr=("fatal: " + encoded + " " + token).encode())
        fetch = coordinate.fetch_pull(self.repo.root, token, run=run)
        with self.assertRaises(coordinate.CoordinationError) as raised:
            fetch("d" * 40)
        message = str(raised.exception)
        self.assertIn("d" * 40, message)
        self.assertNotIn(token, message)
        self.assertNotIn(encoded, message)
        arguments, options = calls[0]
        self.assertNotIn(encoded, " ".join(arguments))
        self.assertNotIn(token, " ".join(arguments))
        self.assertEqual(coordinate.REMOTE_URL, arguments[-2])
        self.assertEqual("1", options["env"]["GIT_CONFIG_COUNT"])
        self.assertIn(encoded, options["env"]["GIT_CONFIG_VALUE_0"])

    def test_only_calculated_archive_additions_pass_the_mutation_surface(self):
        github = FakeGitHub(self.repo, self.repo.base, [node(1, self.branch("one"))])
        coordinator = self.coordinator(github)
        selected = coordinator.select(github.main, coordinate.queue(github.pull_requests())[0])
        for path in ("src/extra.txt", "spec/changelog/notes.md", "changelog/notes.md"):
            change = dataclasses.replace(selected.change, additions={path: b"x\n"})
            forged = coordinate.Selection(selected.main, selected.node, coordinate.FINALIZE, change)
            with self.subTest(path=path), \
                    mock.patch.object(coordinator, "recheck", return_value=forged):
                with self.assertRaises(coordinate.CoordinationError):
                    coordinator.finalize(forged)
        self.assertEqual([], github.mutations)

    def test_archive_addition_is_committed(self):
        repo = Repository(self, spec_revisions=(400, 527))
        github = FakeGitHub(repo, repo.base, [node(1, repo.substantive("one"))])
        coordinator = coordinate.Coordinator(github, lambda _: None, repo.root, repo.base,
                                             log=self.logs.append, sleep=lambda _: None,
                                             reader=object())
        self.assertEqual("finalized", coordinator.run())
        paths = {a["path"] for a in github.mutations[0][1]["input"]["fileChanges"]["additions"]}
        self.assertIn("spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md", paths)

    def test_minor_series_transition_is_committed(self):
        github = FakeGitHub(self.repo, self.repo.base, [node(1, self.repo.series())])
        self.assertEqual("finalized", self.coordinator(github).run())
        data = github.mutations[0][1]["input"]
        self.assertEqual("Finalize integration metadata for 0.5.0", data["message"]["headline"])
        self.assertIn("changelog/CHANGELOG-0.4.md",
                      {a["path"] for a in data["fileChanges"]["additions"]})
        self.assertIn({"path": finalize.SERIES_REQUEST}, data["fileChanges"]["deletions"])

    def test_missing_or_failed_evidence_publishes_nothing(self):
        head = self.branch("one")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, head)])
        self.validated = set()
        self.assertEqual("blocked", self.coordinator(github).run())
        self.assertEqual([], github.mutations)
        # The development branch keeps its version and pending fragments.
        self.assertEqual("0.4.288-SNAPSHOT", finalize.root_version(
            self.repo.text(github.nodes[0]["headRefOid"], "pom.xml"), "pom"))
        self.assertEqual(head, github.nodes[0]["headRefOid"])
        self.assertTrue(any("waiting for successful prospective FULL validation" in line
                            for line in self.logs))
        # Without any evidence reader nothing can be finalized either.
        self.validated = None
        refused = coordinate.Coordinator(github, lambda _: None, self.repo.root, github.main,
                                         log=self.logs.append, sleep=lambda _: None)
        self.assertEqual("blocked", refused.run())
        self.assertEqual([], github.mutations)

    def test_successful_evidence_allows_exactly_one_finalization(self):
        head = self.branch("one")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, head)])
        self.validated = {(self.repo.base, head)}
        self.assertEqual("finalized", self.coordinator(github).run())
        published = github.nodes[0]["headRefOid"]
        _, _, tree = finalize.prospective_commit(self.repo.root, self.repo.base, head)
        self.assertEqual(tree, finalize.tree(self.repo.root, published))
        # The duplicate workflow_run or synchronize event is idempotent.
        self.assertEqual("waiting", self.coordinator(github).run())
        self.assertEqual(1, len(github.mutations))

    def test_corrected_head_or_moved_main_invalidates_evidence(self):
        head = self.branch("one")
        self.validated = {(self.repo.base, head)}
        self.repo.checkout(head)
        corrected = self.repo.substantive("correction")
        github = FakeGitHub(self.repo, self.repo.base, [node(1, corrected)])
        self.assertEqual("blocked", self.coordinator(github).run())
        self.repo.checkout(self.repo.base)
        main = self.repo.finalize(self.repo.base, self.repo.substantive("main"))
        rebased = self.branch("one-rebased", main)
        github = FakeGitHub(self.repo, main, [node(1, rebased)])
        self.assertEqual("blocked", self.coordinator(github).run())
        self.assertEqual([], [m for m in github.mutations if "createCommitOnBranch" in m[0]])

    def test_unvalidated_pr_does_not_block_later_validated_pr(self):
        failing, valid = self.branch("failing"), self.branch("valid")
        self.validated = {(self.repo.base, valid)}
        github = FakeGitHub(self.repo, self.repo.base, [node(1, failing), node(2, valid)])
        self.assertEqual("finalized", self.coordinator(github).run())
        self.assertEqual("branch-2", github.mutations[0][1]["input"]["branch"]["branchName"])
        self.assertEqual(failing, github.nodes[0]["headRefOid"])

    def test_premature_finalization_without_evidence_fails_closed(self):
        substantive = self.branch("premature")
        finalized = self.repo.finalize(self.repo.base, substantive)
        valid = self.branch("later")
        self.validated = {(self.repo.base, valid)}
        github = FakeGitHub(self.repo, self.repo.base, [node(1, finalized), node(2, valid)])
        self.assertEqual("finalized", self.coordinator(github).run())
        self.assertTrue(any("premature" in line and "git revert" in line
                            and "verify-finalization" in line for line in self.logs))
        self.assertEqual(finalized, github.nodes[0]["headRefOid"])
        # With genuine evidence of its substantive parent it is never preempted.
        self.validated.add((self.repo.base, substantive))
        github = FakeGitHub(self.repo, self.repo.base, [node(1, finalized), node(3, self.branch("x"))])
        self.assertEqual("waiting", self.coordinator(github).run())

    def test_evidence_change_before_publication_stops(self):
        head = self.branch("one")
        self.validated = {(self.repo.base, head)}
        github = FakeGitHub(self.repo, self.repo.base, [node(1, head)])
        reads = []

        def on_read(g):
            reads.append(1)
            if len(reads) == 2:
                self.validated.clear()
        github.on_read = on_read
        self.assertEqual("stopped", self.coordinator(github).run())
        self.assertEqual([], github.mutations)

    def test_nothing_is_rebased_while_a_current_candidate_validates(self):
        main, stale = self.advanced_main(), self.branch("stale")
        current = self.branch("current", main)
        self.validated = set()
        github = FakeGitHub(self.repo, main, [node(1, stale), node(2, current)])
        for status in ("queued", "pending", "waiting", "in_progress"):
            with self.subTest(status=status):
                self.runs[current] = self.ci_run(current, status)
                self.assertEqual("validating", self.coordinator(github).run())
        self.assertEqual([], github.mutations)
        # Every way in which the run can end releases the next candidate.
        for conclusion in ("failure", "cancelled", "timed_out", "startup_failure", "success"):
            with self.subTest(conclusion=conclusion):
                self.runs[current] = self.ci_run(current, "completed", conclusion)
                self.assertEqual("updated", self.coordinator(github).run())
                self.assertEqual(update(1, stale), github.mutations[-1][1])

    def test_a_stuck_or_missing_run_never_holds_back_the_queue(self):
        main, stale = self.advanced_main(), self.branch("stale")
        current = self.branch("current", main)
        self.validated = set()
        github = FakeGitHub(self.repo, main, [node(1, stale), node(2, current)])
        self.runs[current] = self.ci_run(current, "queued")
        self.now += coordinate.WAIT_LIMIT
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertTrue(any("has not finished after" in line for line in self.logs))
        # A run that never appears is awaited only for a bounded time.
        self.runs[current] = None
        sleeps = []
        coordinator = self.coordinator(github)
        coordinator.sleep = sleeps.append
        self.assertEqual("updated", coordinator.run())
        self.assertEqual([coordinate.RUN_DELAY_SECONDS] * coordinate.RUN_ATTEMPTS, sleeps)
        # A run that appears late is respected.
        self.now -= coordinate.WAIT_LIMIT
        found = iter([None, None])
        self.runs[current] = lambda: next(found, self.ci_run(current, "queued"))
        self.assertEqual("validating", self.coordinator(github).run())
        self.assertEqual(2, len(github.mutations))

    def test_unaccepted_finalization_never_holds_back_the_queue(self):
        finalized = self.repo.finalize(self.repo.base, self.branch("one"))
        valid = self.branch("two")

        def outcome():
            github = FakeGitHub(self.repo, self.repo.base, [node(1, finalized), node(2, valid)])
            result = self.coordinator(github).run()
            self.assertEqual(finalized, github.nodes[0]["headRefOid"])
            return result

        for run in (None, self.ci_run(finalized, "queued"),
                    self.ci_run(finalized, "completed", "success")):
            self.runs[finalized] = run
            self.assertEqual("waiting", outcome())
        for conclusion in ("failure", "cancelled", "timed_out"):
            with self.subTest(conclusion=conclusion):
                self.runs[finalized] = self.ci_run(finalized, "completed", conclusion)
                self.assertEqual("finalized", outcome())
        self.runs[finalized] = self.ci_run(finalized, "completed", "success")
        self.now = evidence.committed_at(self.repo.root, finalized) + coordinate.WAIT_LIMIT
        self.assertEqual("finalized", outcome())

    def test_rejected_candidate_is_revalidated_after_the_others(self):
        main, one, two = self.advanced_main(), self.branch("one"), self.branch("two")
        self.rejected = {one}
        github = FakeGitHub(self.repo, main, [node(1, one), node(2, two)])
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual(update(2, two), github.mutations[-1][1])
        github.nodes.pop()
        self.assertEqual("updated", self.coordinator(github).run())
        self.assertEqual(update(1, one), github.mutations[-1][1])

    def test_unreadable_run_state_mutates_nothing(self):
        main = self.advanced_main()
        current = self.branch("current", main)
        self.validated = set()
        github = FakeGitHub(self.repo, main, [node(1, self.branch("stale")), node(2, current)])

        def unreadable():
            raise evidence.TransportError("GET runs failed")
        self.runs[current] = unreadable
        with self.assertRaises(coordinate.CoordinationError):
            self.coordinator(github).run()
        self.assertEqual([], github.mutations)

    def test_queue_drains_with_one_validation_at_a_time(self):
        """Drive the events of four PRs, two of which never pass, to the end."""
        names = {1: "fails", 2: "passes", 3: "cancelled", 4: "passes-too"}
        self.validated = set()
        nodes = [node(number, self.branch(name)) for number, name in names.items()]
        github = FakeGitHub(self.repo, self.advanced_main(), nodes)
        attempts, merged = [], []
        for _ in range(40):
            result = self.coordinator(github).run()
            active = [head for head, run in self.runs.items() if run["status"] != "completed"]
            self.assertLessEqual(len(active), 1)
            if result == "updated":
                # GitHub rebases the branch; its synchronize event starts CI.
                self.assertEqual([], active)
                number = int(github.mutations[-1][1]["id"].removeprefix("PR_"))
                pr = next(n for n in github.nodes if n["number"] == number)
                pr["headRefOid"] = self.branch("%s-%d" % (names[number], len(attempts)), github.main)
                attempts.append(number)
                self.runs[pr["headRefOid"]] = self.ci_run(pr["headRefOid"], "queued")
            elif result == "validating":
                # The end of the run, whatever its conclusion, is the next event.
                head, number = active[0], attempts[-1]
                conclusion = {1: "failure", 3: "cancelled"}.get(number, "success")
                self.runs[head] = self.ci_run(head, "completed", conclusion)
                if conclusion == "success":
                    self.validated.add((github.main, head))
                elif conclusion == "failure":
                    self.rejected.add(head)
            elif result == "finalized":
                # Native Auto-merge integrates the accepted finalization.
                pr = next(n for n in github.nodes if n["number"] == attempts[-1])
                github.main = pr["headRefOid"]
                github.nodes.remove(pr)
                merged.append(pr["number"])
            else:
                self.assertEqual("blocked", result)
                if not active:
                    break
                self.runs[active[0]] = self.ci_run(active[0], "completed", "cancelled")
        else:
            self.fail("the queue did not drain: %s %s" % (attempts, merged))
        self.assertEqual([2, 4], merged)
        self.assertEqual({1, 3}, {n["number"] for n in github.nodes})
        self.assertLessEqual(len(attempts), 8)

    def test_coordinator_workflow_trust_boundary(self):
        root = Path(__file__).resolve().parents[2]
        workflow = (root / ".github/workflows/auto-rebase.yml").read_text(encoding="utf-8")
        for token in ("  workflow_run:\n    workflows:\n      - CI\n    types:\n      - completed\n",
                      "github.event.workflow_run.event == 'pull_request'",
                      "  schedule:\n    - cron: '17,47 * * * *'\n",
                      "github.event.workflow_run.path == '.github/workflows/tests.yml'",
                      "github.event.workflow_run.head_repository.full_name == 'protoslang/protos'",
                      "github.ref == 'refs/heads/main'", "ref: refs/heads/main",
                      "persist-credentials: false", "EVIDENCE_TOKEN: ${{ github.token }}",
                      "  actions: read\n", "group: auto-rebase-main",
                      "run: python3 tools/merge_metadata/coordinate.py"):
            self.assertIn(token, workflow)
        for forbidden in ("download-artifact", "actions/cache", "head_sha", "head_branch",
                          "workflow_run.head_commit", "run: make", "bin/protos",
                          # A failed or cancelled validation must also start the next one.
                          "workflow_run.conclusion", "permission-actions", "permission-workflows"):
            self.assertNotIn(forbidden, workflow)
        tests = (root / ".github/workflows/tests.yml").read_text(encoding="utf-8")
        trigger = tests.split("\npermissions:", 1)[0]
        self.assertNotIn("  push:", trigger)
        self.assertEqual(1, tests.count("'protos-pr-exhaustive'"))

    def test_eligibility_rejects_main_head_branch(self):
        self.assertFalse(coordinate.eligible(node(1, "a" * 40, headRefName="main")))
        self.assertTrue(coordinate.eligible(node(1, "a" * 40)))


if __name__ == "__main__":
    unittest.main()
