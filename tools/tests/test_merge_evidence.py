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

"""Read-only integrated-revision evidence verification with a mocked REST API."""

import copy
import hashlib
import io
import json
from pathlib import Path
import sys
import unittest
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_merge_metadata import Repository  # noqa: E402
import evidence  # noqa: E402

REPO = "repos/guillermomolina/protos"
RUN, ATTEMPT, PR = 49099162940, 1, 1506
MERGED_AT = "2026-12-14T12:00:00Z"


def archive(content, members=None):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w") as zipped:
        for name in members or ["result.json"]:
            zipped.writestr(name, content)
    return stream.getvalue()


class FakeGitHub:
    def __init__(self, responses, blobs):
        self.responses, self.blobs, self.requests = responses, blobs, []

    def get(self, path):
        self.requests.append(path)
        if path not in self.responses:
            raise evidence.EvidenceError("GET %s failed: 404" % path)
        return copy.deepcopy(self.responses[path])

    def items(self, path, key):
        return self.get(path)[key]

    def raw(self, path):
        self.requests.append(path)
        return self.blobs[path]


class EvidenceTests(unittest.TestCase):
    def setUp(self):
        self.repo = Repository(self)
        base = self.repo.base
        self.head = self.repo.finalize(base, self.repo.substantive())
        # GitHub supplies the synthetic candidate's identity by default; the
        # local object is used only when GitHub lacks it.
        self.candidate = self.repo.candidate(base, self.head)
        self.base = base
        self.tree = self.repo.git("rev-parse", self.head + "^{tree}")
        # Squash/rebase-style integration: a different SHA with the identical tree.
        self.integrated = self.repo.git("commit-tree", self.tree, "-p", base, "-m", "Integrated")
        self.repo.git("update-ref", "refs/remotes/origin/main", self.integrated)

    def result(self, event="pull_request", validated=None, pull=True):
        validated = validated or self.candidate
        return {
            "schema": "protos.ci.validation-result/v2", "status": "pass", "revision": validated,
            "validationProfile": "FULL", "exhaustive": True,
            "dependencies": {lane: "success" for lane in evidence.LANES},
            "integration": {
                "schema": evidence.IDENTITY_SCHEMA, "repository": evidence.REPOSITORY,
                "event": event, "runId": RUN, "runAttempt": ATTEMPT,
                "validatedCommit": validated, "validatedTree": self.tree,
                "validatedParents": [self.base, self.head] if pull else [self.base],
                "pullRequest": ({"number": PR, "base": self.base, "head": self.head}
                                if pull else None),
                "implementationVersion": "0.4.289-SNAPSHOT",
                "validationProfile": "FULL", "verdict": "pass"}}

    def github(self, result=None, event="pull_request", head=None, validated=None,
               aggregate="protos-pr-exhaustive", members=None, content=None,
               merge=None, completed="2026-12-14T11:00:00Z"):
        validated = validated or self.candidate
        data = archive(content or json.dumps(result or self.result()), members)
        artifact = {"id": 77, "name": "aggregate-%s-%d" % (validated, ATTEMPT),
                    "expired": False, "workflow_run": {"id": RUN},
                    "digest": "sha256:" + hashlib.sha256(data).hexdigest()}
        responses = {
            REPO + "/pulls/%d" % PR: {
                "number": PR, "merged": True, "merged_at": MERGED_AT,
                "base": {"ref": "main", "repo": {"full_name": "guillermomolina/protos"}},
                "head": {"sha": self.head}, "merge_commit_sha": merge or self.integrated},
            REPO + "/actions/runs/%d/attempts/%d" % (RUN, ATTEMPT): {
                "id": RUN, "run_attempt": ATTEMPT, "path": ".github/workflows/tests.yml",
                "repository": {"full_name": "guillermomolina/protos"}, "event": event,
                "status": "completed", "conclusion": "success",
                "head_sha": head or self.head, "pull_requests": []},
            REPO + "/actions/runs/%d/attempts/%d/jobs" % (RUN, ATTEMPT): {"jobs": [
                {"id": 1, "name": "prepare", "status": "completed", "conclusion": "success"},
                {"id": 2, "name": aggregate, "status": "completed", "conclusion": "success",
                 "run_attempt": ATTEMPT, "completed_at": completed}]},
            REPO + "/actions/runs/%d/artifacts" % RUN: {"artifacts": [artifact]},
            REPO + "/git/ref/heads/main": {"object": {"sha": self.integrated}},
            REPO + "/git/commits/%s" % self.candidate: {
                "sha": self.candidate, "tree": {"sha": self.tree},
                "parents": [{"sha": self.base}, {"sha": self.head}]},
            REPO + "/git/commits/%s" % self.head: {
                "sha": self.head, "tree": {"sha": self.tree}, "parents": [{"sha": "f" * 40}]},
        }
        return FakeGitHub(responses, {REPO + "/actions/artifacts/77/zip": data})

    def verify(self, github, main_ref="origin/main"):
        return evidence.verify_pull_request(github, self.repo.root, PR, RUN, ATTEMPT, main_ref)

    def rejects(self, github, contains="", main_ref="origin/main"):
        with self.assertRaises(evidence.EvidenceError) as raised:
            self.verify(github, main_ref)
        self.assertIn(contains, str(raised.exception))

    def test_distinct_validated_and_integrated_shas_with_identical_tree(self):
        record = self.verify(self.github())
        self.assertNotEqual(record["validatedSha"], record["integratedSha"])
        self.assertEqual(self.candidate, record["validatedSha"])
        self.assertEqual(self.integrated, record["integratedSha"])
        self.assertEqual(record["validatedTree"], record["integratedTree"])
        self.assertEqual((PR, self.base, self.head), (record["pr"], record["base"], record["head"]))
        self.assertEqual("0.4.289-SNAPSHOT", record["implementationVersion"])
        self.assertEqual((2, 77, "FULL PASS"), (record["aggregateJobId"],
                         record["aggregateArtifactId"], record["verdict"]))

    def test_synthetic_commit_from_local_object_when_github_lacks_it(self):
        github = self.github()
        del github.responses[REPO + "/git/commits/%s" % self.candidate]
        self.assertEqual(self.candidate, self.verify(github)["validatedSha"])
        # Unavailable from both authoritative sources: fail closed.
        github = self.github()
        missing = "e" * 40
        result = self.result(validated=missing)
        github = self.github(result, validated=missing)
        self.rejects(github, "unavailable")

    def test_independent_commit_identity_mismatches(self):
        cases = []
        github = self.github()
        github.responses[REPO + "/git/commits/%s" % self.candidate]["parents"] = [
            {"sha": self.head}, {"sha": self.base}]
        cases.append(("actual parents", github, "actual validated commit parents"))
        github = self.github()
        github.responses[REPO + "/git/commits/%s" % self.candidate]["tree"] = {"sha": "0" * 40}
        cases.append(("actual tree", github, "actual validated commit tree"))
        github = self.github()
        github.responses[REPO + "/git/commits/%s" % self.candidate]["sha"] = self.head
        cases.append(("returned commit", github, "another commit"))
        github = self.github()
        github.responses[REPO + "/git/commits/%s" % self.head]["tree"] = {"sha": "0" * 40}
        cases.append(("PR head tree", github, "PR head tree"))
        for label, github, contains in cases:
            with self.subTest(label=label):
                self.rejects(github, contains)

    def test_recovery_requires_the_merged_pr_endpoint(self):
        result = self.result("workflow_dispatch", self.integrated, pull=False)
        github = self.github(result, "workflow_dispatch", self.integrated, self.integrated, "aggregate")
        record = evidence.verify_recovery(github, self.repo.root, PR, self.integrated, RUN, ATTEMPT)
        self.assertEqual(record["validatedSha"], record["integratedSha"])
        # A newer main run is not evidence of the selected revision.
        with self.assertRaises(evidence.EvidenceError):
            evidence.verify_recovery(github, self.repo.root, PR, self.head, RUN, ATTEMPT)
        # An intermediate commit of the integration is not the versioned endpoint.
        intermediate = self.repo.git("rev-parse", self.head + "^")
        result = self.result("schedule", intermediate, pull=False)
        github = self.github(result, "schedule", intermediate, intermediate, "aggregate")
        with self.assertRaises(evidence.EvidenceError) as raised:
            evidence.verify_recovery(github, self.repo.root, PR, intermediate, RUN, ATTEMPT)
        self.assertIn("integration endpoint", str(raised.exception))
        selective = copy.deepcopy(self.result("schedule", self.integrated, pull=False))
        selective["validationProfile"] = "SELECTIVE"
        with self.assertRaises(evidence.EvidenceError):
            evidence.verify_recovery(self.github(selective, "schedule", self.integrated,
                                                 self.integrated, "aggregate"),
                                     self.repo.root, PR, self.integrated, RUN, ATTEMPT)

    def test_rejected_identities(self):
        def mutate(change):
            result = self.result()
            change(result)
            return self.github(result)

        cases = [
            ("tree", mutate(lambda r: r["integration"].update(validatedTree="0" * 40)), "tree"),
            ("pr", mutate(lambda r: r["integration"]["pullRequest"].update(number=1)), "PR number"),
            ("run", mutate(lambda r: r["integration"].update(runId=1)), "run identity"),
            ("attempt", mutate(lambda r: r["integration"].update(runAttempt=2)), "run identity"),
            ("head", mutate(lambda r: r["integration"]["pullRequest"].update(head=self.base)), "head"),
            ("declared parents", mutate(lambda r: r["integration"].update(
                validatedParents=[self.head])), "declared validated parents"),
            ("missing identity", mutate(lambda r: r["integration"].clear()), "integration identity"),
            ("revision", mutate(lambda r: r.update(revision=self.head)), "aggregate revision"),
            ("schema", mutate(lambda r: r.update(schema="protos.ci.validation-result/v1")), "schema"),
            ("missing lane", mutate(lambda r: r["dependencies"].pop("native-image")), "exact"),
            ("unexpected lane", mutate(lambda r: r["dependencies"].update(extra="success")), "exact"),
            ("skipped lane", mutate(lambda r: r["dependencies"].update(prepare="skipped")),
             "did not succeed"),
        ]
        for label, github, contains in cases:
            with self.subTest(label=label):
                self.rejects(github, contains)

    def test_duplicate_json_keys(self):
        text = json.dumps(self.result())
        duplicated = text.replace('"status": "pass"', '"status": "fail", "status": "pass"', 1)
        self.rejects(self.github(content=duplicated), "ambiguous")

    def test_wrong_workflow_run_jobs_and_timing(self):
        def adjust(key, change, **options):
            github = self.github(**options)
            change(github.responses[key])
            return github
        run = REPO + "/actions/runs/%d/attempts/%d" % (RUN, ATTEMPT)
        jobs = run + "/jobs"
        cases = [
            ("workflow", adjust(run, lambda r: r.update(path=".github/workflows/other.yml"))),
            ("event", adjust(run, lambda r: r.update(event="push"))),
            ("incomplete", adjust(run, lambda r: r.update(status="in_progress"))),
            ("run head is synthetic", adjust(run, lambda r: r.update(head_sha=self.candidate))),
            ("failed lane", adjust(jobs, lambda j: j["jobs"][0].update(conclusion="failure"))),
            ("cancelled lane", adjust(jobs, lambda j: j["jobs"][0].update(conclusion="cancelled"))),
            ("other attempt", adjust(jobs, lambda j: j["jobs"][1].update(run_attempt=2))),
            ("no aggregate", adjust(jobs, lambda j: j["jobs"].pop())),
            ("not merged", adjust(REPO + "/pulls/%d" % PR, lambda p: p.update(merged=False))),
            ("other repository", adjust(REPO + "/pulls/%d" % PR,
                                        lambda p: p["base"].update(repo={"full_name": "x/protos"}))),
            ("after merge", self.github(completed="2026-12-14T12:00:01Z")),
        ]
        for label, github in cases:
            with self.subTest(label=label):
                self.rejects(github)

    def test_partial_rerun_reusing_previous_producers(self):
        github = self.github()
        jobs = REPO + "/actions/runs/%d/attempts/%d/jobs" % (RUN, ATTEMPT)
        # Only the rerun aggregate appears for this attempt; reused producers
        # carry no attempt field of their own.
        github.responses[jobs]["jobs"] = [github.responses[jobs]["jobs"][1]]
        self.assertEqual("FULL PASS", self.verify(github)["verdict"])

    def test_artifact_custody(self):
        artifacts = REPO + "/actions/runs/%d/artifacts" % RUN
        github = self.github()
        github.responses[artifacts]["artifacts"][0]["expired"] = True
        self.rejects(github, "expired")
        github = self.github()
        github.responses[artifacts]["artifacts"] = []
        self.rejects(github, "exactly one")
        github = self.github()
        github.responses[artifacts]["artifacts"].append(
            dict(github.responses[artifacts]["artifacts"][0], id=78))
        self.rejects(github, "exactly one")
        github = self.github()
        github.responses[artifacts]["artifacts"][0]["digest"] = "sha256:" + "0" * 64
        self.rejects(github, "digest")
        self.rejects(self.github(members=["result.json", "extra.json"]), "exactly result.json")

    def test_main_authority(self):
        # An arbitrary local branch cannot stand in for canonical main.
        self.repo.git("update-ref", "refs/heads/fake-main", self.integrated)
        github = self.github()
        github.responses[REPO + "/git/ref/heads/main"] = {"object": {"sha": self.head}}
        self.rejects(github, "canonical main", main_ref="fake-main")
        # Integrated revision outside canonical main history.
        self.repo.git("update-ref", "refs/remotes/origin/main", self.base)
        github = self.github()
        github.responses[REPO + "/git/ref/heads/main"] = {"object": {"sha": self.base}}
        self.rejects(github, "history")

    def test_cli_requires_explicit_identities(self):
        with self.assertRaises(SystemExit):
            evidence.main(["pr", "--pr", "1"])
        with self.assertRaises(SystemExit):
            evidence.main(["recovery", "--revision", "a" * 40, "--run-id", "1", "--attempt", "1"])


if __name__ == "__main__":
    unittest.main()
