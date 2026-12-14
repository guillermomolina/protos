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

"""Queue coordination against a mocked GitHub boundary and local Git objects."""

import base64
import dataclasses
from pathlib import Path
import sys
import unittest
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_merge_metadata import Repository  # noqa: E402
import coordinate  # noqa: E402
import finalize  # noqa: E402


def node(number, head, enabled="2026-12-14T10:00:%02dZ", **changes):
    value = {
        "id": "PR_%d" % number, "number": number, "state": "OPEN", "isDraft": False,
        "isCrossRepository": False, "author": {"login": "guillermomolina"},
        "authorAssociation": "OWNER", "baseRefName": "main",
        "headRefName": "branch-%d" % number, "headRefOid": head,
        "headRepository": {"nameWithOwner": "guillermomolina/protos"},
        "mergeable": "MERGEABLE", "viewerCanUpdateBranch": True,
        "autoMergeRequest": {"enabledAt": enabled % number,
                             "enabledBy": {"login": "guillermomolina"}},
    }
    value.update(changes)
    return value


class FakeGitHub:
    """Simulates GitHub over the fixture repository; main is never written."""

    def __init__(self, repo, main, nodes):
        self.repo, self.main, self.nodes = repo, main, nodes
        self.mutations = []
        self.on_read = None
        self.fail_mutation = None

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


class CoordinationTests(unittest.TestCase):
    def setUp(self):
        self.repo = Repository(self)
        self.logs = []

    def coordinator(self, github, trusted="main"):
        fetched = []
        trusted = github.main if trusted == "main" else trusted
        result = coordinate.Coordinator(github, fetched.append, self.repo.root, trusted,
                                        log=self.logs.append, sleep=lambda _: None)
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
        self.assertEqual("guillermomolina/protos", data["branch"]["repositoryNameWithOwner"])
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
        self.assertIn("expectedHeadOid: $head, updateMethod: REBASE", query)
        self.assertEqual({"id": "PR_1", "head": head}, variables)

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
        with self.assertRaises(coordinate.CoordinationError):
            self.coordinator(github).run()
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
        self.assertEqual("stopped", self.coordinator(github).run())
        github.nodes[0]["viewerCanUpdateBranch"] = True
        github.nodes[0]["mergeable"] = "UNKNOWN"
        github.nodes[1]["mergeable"] = "MERGEABLE"
        self.assertEqual("stopped", self.coordinator(github).run())
        self.assertEqual([], github.mutations)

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
        for path in ("src/extra.txt", "spec/changelog/notes.md"):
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
                                             log=self.logs.append, sleep=lambda _: None)
        self.assertEqual("finalized", coordinator.run())
        paths = {a["path"] for a in github.mutations[0][1]["input"]["fileChanges"]["additions"]}
        self.assertIn("spec/changelog/PROTOS_SPEC_CHANGELOG-0.1.400-0.1.499.md", paths)

    def test_eligibility_rejects_main_head_branch(self):
        self.assertFalse(coordinate.eligible(node(1, "a" * 40, headRefName="main")))
        self.assertTrue(coordinate.eligible(node(1, "a" * 40)))


if __name__ == "__main__":
    unittest.main()
