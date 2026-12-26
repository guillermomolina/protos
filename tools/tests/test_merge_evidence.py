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

"""Read-only integrated-revision evidence verification with a mocked REST API."""

import copy
import hashlib
import io
import json
from pathlib import Path
import sys
import subprocess
import unittest
from unittest import mock
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_merge_metadata import Repository  # noqa: E402
import evidence  # noqa: E402
import finalize  # noqa: E402

REPO = "repos/protoslang/protos"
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

    def bounded(self, path, key, query):
        return self.get(path + "?" + query)[key]


ZIP_PATH = REPO + "/actions/artifacts/77/zip"


def transient(label="read tcp: connection reset by peer"):
    return evidence.TransportError("GET %s failed: %s" % (ZIP_PATH, label))


def flaky(github, path, failures):
    """Fail the first GETs of ``path`` with scripted transport errors."""
    original, pending = github.raw, list(failures)

    def raw(requested):
        if requested == path and pending:
            github.requests.append(requested)
            raise pending.pop(0)
        return original(requested)
    github.raw = raw
    return github


class ArtifactTransportRetryTests(unittest.TestCase):
    """Bounded retry of the read-only aggregate ZIP transfer only (GITHUB034)."""

    def setUp(self):
        patcher = mock.patch.object(evidence.time, "sleep")
        self.sleep = patcher.start()
        self.addCleanup(patcher.stop)

    def download(self, failures, artifact_id=77):
        github = flaky(FakeGitHub({}, {ZIP_PATH: b"zip-bytes"}), ZIP_PATH, failures)
        return github, evidence.download_artifact_zip(github, artifact_id)

    def delays(self):
        return [call.args[0] for call in self.sleep.call_args_list]

    def test_first_attempt_success(self):
        github, data = self.download([])
        self.assertEqual(b"zip-bytes", data)
        self.assertEqual([ZIP_PATH], github.requests)
        self.assertEqual([], self.delays())

    def test_second_attempt_success(self):
        github, data = self.download([transient()])
        self.assertEqual(b"zip-bytes", data)
        self.assertEqual([ZIP_PATH] * 2, github.requests)
        self.assertEqual([5], self.delays())

    def test_third_attempt_success(self):
        github, data = self.download([transient(), transient("(HTTP 502)")])
        self.assertEqual(b"zip-bytes", data)
        # The same immutable artifact ID on every attempt; never a name or run.
        self.assertEqual([ZIP_PATH] * 3, github.requests)
        self.assertEqual([5, 15], self.delays())

    def test_all_attempts_fail_closed(self):
        github = flaky(FakeGitHub({}, {ZIP_PATH: b"zip-bytes"}), ZIP_PATH, [transient()] * 4)
        with self.assertRaises(evidence.EvidenceError) as raised:
            evidence.download_artifact_zip(github, 77)
        self.assertIn("after 3 attempts", str(raised.exception))
        self.assertEqual([ZIP_PATH] * 3, github.requests)
        self.assertEqual([5, 15], self.delays())

    def test_permanent_unavailability_is_not_retried(self):
        gone = evidence.EvidenceError("GET %s failed: gh: Not Found (HTTP 404)" % ZIP_PATH)
        github = flaky(FakeGitHub({}, {ZIP_PATH: b"zip-bytes"}), ZIP_PATH, [gone])
        with self.assertRaises(evidence.EvidenceError) as raised:
            evidence.download_artifact_zip(github, 77)
        self.assertNotIsInstance(raised.exception, evidence.TransportError)
        self.assertEqual([ZIP_PATH], github.requests)
        self.assertEqual([], self.delays())

    def test_cancellation_is_never_retried(self):
        github = flaky(FakeGitHub({}, {ZIP_PATH: b"zip-bytes"}), ZIP_PATH, [KeyboardInterrupt()])
        with self.assertRaises(KeyboardInterrupt):
            evidence.download_artifact_zip(github, 77)
        self.assertEqual([ZIP_PATH], github.requests)
        self.assertEqual([], self.delays())

    def test_artifact_identity_is_exact(self):
        for invalid in (None, 0, -1, True, "77", 77.0):
            with self.subTest(artifact_id=invalid):
                github = FakeGitHub({}, {})
                with self.assertRaises(evidence.EvidenceError):
                    evidence.download_artifact_zip(github, invalid)
                self.assertEqual([], github.requests)

    def test_transport_classification_and_redaction(self):
        signed = ('Get "https://pipelines.actions.githubusercontent.com/zip?sig=SECRET&se=1": '
                  "read tcp 10.0.0.1:1->10.0.0.2:443: read: connection reset by peer")
        cases = (
            (signed, True), ("Failed to GetSignedArtifactURL: Unable to make request: ECONNRESET", True),
            ("gh: Server Error (HTTP 502)", True), ("gh: Service Unavailable (HTTP 503)", True),
            ("gh: API rate limit exceeded (HTTP 429)", True), ("net/http: TLS handshake timeout", True),
            ("gh: Not Found (HTTP 404)", False), ("gh: Bad credentials (HTTP 401)", False),
            ("gh: Gone (HTTP 410)", False), ("unknown failure", False),
        )
        for stderr, retryable in cases:
            with self.subTest(stderr=stderr):
                def run(command, **kwargs):
                    return subprocess.CompletedProcess(command, 1, b"", stderr.encode())
                with self.assertRaises(evidence.EvidenceError) as raised:
                    evidence.GitHub(run=run, token="TOKEN").raw(ZIP_PATH)
                self.assertEqual(retryable, isinstance(raised.exception, evidence.TransportError))
                for secret in ("SECRET", "https://", "TOKEN"):
                    self.assertNotIn(secret, str(raised.exception))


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
                "base": {"ref": "main", "repo": {"full_name": "protoslang/protos"}},
                "head": {"sha": self.head}, "merge_commit_sha": merge or self.integrated},
            REPO + "/actions/runs/%d/attempts/%d" % (RUN, ATTEMPT): {
                "id": RUN, "run_attempt": ATTEMPT, "path": ".github/workflows/tests.yml",
                "repository": {"full_name": "protoslang/protos"}, "event": event,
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
        serialized = self.github(result, "workflow_dispatch", self.integrated, self.integrated,
                                 "validation / aggregate")
        self.assertEqual(record["aggregateJobId"], evidence.verify_recovery(
            serialized, self.repo.root, PR, self.integrated, RUN, ATTEMPT)["aggregateJobId"])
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

    def test_transport_retry_never_weakens_evidence(self):
        with mock.patch.object(evidence.time, "sleep") as sleep:
            # A transient failure followed by the intact artifact verifies.
            github = flaky(self.github(), ZIP_PATH, [transient()])
            self.assertEqual("FULL PASS", self.verify(github)["verdict"])
            self.assertEqual(2, github.requests.count(ZIP_PATH))
            # Content failures after a retry fail closed and are never retried.
            cases = (
                ("digest", lambda g: g.blobs.update({ZIP_PATH: g.blobs[ZIP_PATH] + b"x"})),
                ("exactly result.json", None),
                ("JSON", None),
            )
            for contains, tamper in cases:
                with self.subTest(contains=contains):
                    if contains == "exactly result.json":
                        github = self.github(members=["result.json", "extra.json"])
                    elif contains == "JSON":
                        github = self.github(content="{not json")
                    else:
                        github = self.github()
                        tamper(github)
                    github = flaky(github, ZIP_PATH, [transient()])
                    self.rejects(github, contains)
                    self.assertEqual(2, github.requests.count(ZIP_PATH))
            # A failed identity is never accepted through retries either.
            github = flaky(self.github(head="e" * 40), ZIP_PATH, [transient(), transient()])
            self.rejects(github)
            # Exhausted transport fails closed with no evidence accepted.
            github = flaky(self.github(), ZIP_PATH, [transient()] * 3)
            self.rejects(github, "after 3 attempts")
            self.assertEqual(3, github.requests.count(ZIP_PATH))
            self.assertTrue(all(call.args[0] in (5, 15) for call in sleep.call_args_list))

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


FULL_RUN, ACCEPT_RUN = 49212848910, 49212900000
FULL_DONE, ACCEPT_DONE, MERGED = "2025-12-14T08:00:00Z", "2025-12-14T09:00:00Z", "2025-12-14T10:00:00Z"


class ProspectiveEvidenceTests(unittest.TestCase):
    """GITHUB034 (corrected): FULL validation before metadata publication."""

    def setUp(self):
        self.repo = Repository(self)
        self.base = self.repo.base
        self.validate(self.repo.substantive())

    def validate(self, head):
        """Record a successful prospective FULL run of head."""
        self.head = head
        self.head_tree = self.repo.git("rev-parse", self.head + "^{tree}")
        self.candidate = self.repo.candidate(self.base, self.head)
        self.change, self.validated, self.tree = finalize.prospective_commit(
            self.repo.root, self.base, self.head)
        self.full = self.github()

    def result(self):
        return {
            "schema": "protos.ci.validation-result/v2", "status": "pass", "revision": self.validated,
            "validationProfile": "FULL", "exhaustive": True,
            "dependencies": {lane: "success" for lane in evidence.LANES},
            "integration": {
                "schema": evidence.IDENTITY_SCHEMA_V2, "repository": evidence.REPOSITORY,
                "event": "pull_request", "mode": "prospective", "runId": FULL_RUN, "runAttempt": 1,
                "pullRequest": {"number": PR, "base": self.base, "head": self.head},
                "eventCandidate": {"commit": self.candidate, "tree": self.head_tree,
                                   "parents": [self.base, self.head]},
                "validatedCommit": self.validated, "validatedTree": self.tree,
                "validatedParents": [self.head], "implementationVersion": self.change.version,
                "validationProfile": "FULL", "verdict": "pass"}}

    def github(self, result=None, run=None, jobs=None, content=None, members=None):
        data = archive(content or json.dumps(result or self.result()), members)
        artifact = {"id": 91, "name": "aggregate-%s-1" % self.candidate, "expired": False,
                    "workflow_run": {"id": FULL_RUN},
                    "digest": "sha256:" + hashlib.sha256(data).hexdigest()}
        listed = dict({"id": FULL_RUN, "run_attempt": 1, "head_sha": self.head,
                       "path": ".github/workflows/tests.yml", "status": "completed",
                       "conclusion": "success"}, **(run or {}))
        responses = {
            REPO + "/actions/workflows/tests.yml/runs?event=pull_request&head_sha=" + self.head:
                {"workflow_runs": [listed]},
            REPO + "/actions/runs/%d/attempts/1" % FULL_RUN: {
                "id": FULL_RUN, "run_attempt": 1, "path": ".github/workflows/tests.yml",
                "repository": {"full_name": "protoslang/protos"}, "event": "pull_request",
                "status": listed["status"], "conclusion": listed["conclusion"],
                "head_sha": self.head, "pull_requests": []},
            REPO + "/actions/runs/%d/attempts/1/jobs" % FULL_RUN: {"jobs": jobs or [
                {"id": 1, "name": "classify", "status": "completed", "conclusion": "success"},
                {"id": 2, "name": "integration-acceptance", "status": "completed",
                 "conclusion": "success"},
                {"id": 3, "name": "protos-pr-validation", "status": "completed",
                 "conclusion": "success", "run_attempt": 1, "completed_at": FULL_DONE}]},
            REPO + "/actions/runs/%d/artifacts" % FULL_RUN: {"artifacts": [artifact]},
            REPO + "/git/ref/heads/main": {"object": {"sha": self.base}},
            REPO + "/git/commits/%s" % self.candidate: {
                "sha": self.candidate, "tree": {"sha": self.head_tree},
                "parents": [{"sha": self.base}, {"sha": self.head}]},
        }
        return FakeGitHub(responses, {REPO + "/actions/artifacts/91/zip": data})

    def find(self, github=None, base=None, head=None):
        return evidence.find_prospective(github or self.full, self.repo.root, PR,
                                         base or self.base, head or self.head)

    def rejects(self, github, contains="", **options):
        with self.assertRaises(evidence.EvidenceError) as raised:
            self.find(github, **options)
        self.assertIn(contains, str(raised.exception))

    def publish(self):
        """The coordinator's published finalization, after the FULL run."""
        finalized = self.repo.finalize(self.base, self.head)
        return finalized, self.repo.candidate(self.base, finalized)

    def test_prospective_evidence_is_reconstructed_independently(self):
        record = self.find()
        self.assertEqual(self.validated, record["validatedCommit"])
        self.assertEqual(self.tree, record["validatedTree"])
        self.assertEqual(self.candidate, record["eventCandidate"])
        self.assertNotEqual(record["eventCandidate"], record["validatedCommit"])
        self.assertEqual((FULL_RUN, 1, 91), (record["runId"], record["runAttempt"],
                                             record["aggregateArtifactId"]))
        # The unpublished prospective commit is never requested from GitHub.
        self.assertNotIn(REPO + "/git/commits/" + self.validated, self.full.requests)

    def test_unsuccessful_or_unfinished_validation_is_not_evidence(self):
        for state in ({"conclusion": "failure"}, {"conclusion": "cancelled"},
                      {"conclusion": "timed_out"}, {"status": "in_progress", "conclusion": None},
                      {"status": "queued", "conclusion": None}):
            with self.subTest(state=state):
                self.rejects(self.github(run=state), "no successful prospective FULL evidence")
        github = self.github()
        github.responses[REPO + "/actions/workflows/tests.yml/runs?event=pull_request&head_sha="
                         + self.head]["workflow_runs"] = []
        self.rejects(github, "no completed run")

    def test_substantive_or_base_movement_invalidates_evidence(self):
        corrected = self.repo.substantive("correction")
        self.full.responses[REPO + "/actions/workflows/tests.yml/runs?event=pull_request&head_sha="
                            + corrected] = {"workflow_runs": []}
        self.rejects(self.full, head=corrected)
        self.repo.checkout(self.base)
        self.repo.write("src/main.txt", "main\n")
        moved = self.repo.commit("Main moved")
        self.rejects(self.github(), "base differs", base=moved)

    def test_forged_or_incomplete_evidence(self):
        def mutate(change):
            result = self.result()
            change(result)
            return self.github(result)

        other_tree = self.repo.git("rev-parse", self.base + "^{tree}")
        cases = [
            ("forged tree", mutate(lambda r: r["integration"].update(validatedTree=other_tree)),
             "reconstructed prospective tree"),
            ("forged commit", mutate(lambda r: (r["integration"].update(validatedCommit=self.candidate),
                                                r.update(revision=self.candidate))),
             "reconstructed prospective commit"),
            ("forged version", mutate(lambda r: r["integration"].update(
                implementationVersion="0.4.290-SNAPSHOT")), "deterministic transformation version"),
            ("run id", mutate(lambda r: r["integration"].update(runId=1)), "run identity"),
            ("attempt", mutate(lambda r: r["integration"].update(runAttempt=2)), "run identity"),
            ("pr", mutate(lambda r: r["integration"]["pullRequest"].update(number=1)), "PR number"),
            ("v1 evidence", mutate(lambda r: r["integration"].update(schema=evidence.IDENTITY_SCHEMA)),
             "v1 evidence never authorizes"),
            ("missing lane", mutate(lambda r: r["dependencies"].pop("native-image")), "exact"),
            ("incomplete coverage", mutate(lambda r: r["dependencies"].update(
                {evidence.LANES[0]: "skipped"})), "did not succeed"),
            ("event parents", mutate(lambda r: r["integration"]["eventCandidate"].update(
                parents=[self.head, self.base])), "event candidate parents"),
        ]
        for label, github, contains in cases:
            with self.subTest(label=label):
                self.rejects(github, contains)
        github = self.github()
        github.responses[REPO + "/actions/runs/%d/artifacts" % FULL_RUN]["artifacts"][0][
            "digest"] = "sha256:" + "0" * 64
        self.rejects(github, "digest")
        github = self.github()
        github.responses[REPO + "/actions/runs/%d/artifacts" % FULL_RUN]["artifacts"][0]["id"] = 92
        self.rejects(github)
        github = self.github(jobs=[{"id": 3, "name": "protos-pr-exhaustive", "status": "completed",
                                    "conclusion": "success", "completed_at": FULL_DONE}])
        self.rejects(github, "protos-pr-validation")

    def test_partial_rerun_custody_is_preserved(self):
        github = self.github(jobs=[{"id": 3, "name": "protos-pr-validation", "status": "completed",
                                    "conclusion": "success", "run_attempt": 1,
                                    "completed_at": FULL_DONE}])
        self.assertEqual(self.validated, self.find(github)["validatedCommit"])
        github = self.github(jobs=[{"id": 3, "name": "protos-pr-validation", "status": "completed",
                                    "conclusion": "success", "run_attempt": 2}])
        self.rejects(github, "another attempt")

    def test_serialized_validation_names_identify_the_same_single_aggregate(self):
        def job(name, number=3):
            return {"id": number, "name": name, "status": "completed", "conclusion": "success",
                    "run_attempt": 1, "completed_at": FULL_DONE}

        serialized = job("validation / protos-pr-validation")
        self.assertEqual(self.validated, self.find(self.github(jobs=[serialized]))["validatedCommit"])
        for jobs in ([serialized, job("protos-pr-validation", 4)],
                     [job("other / protos-pr-validation")],
                     [job("validation / aggregate")],
                     [dict(serialized, conclusion="skipped")]):
            with self.subTest(jobs=jobs):
                self.rejects(self.github(jobs=jobs), "protos-pr-validation")
        # The required acceptance is never a job of the serialized validation.
        finalized, candidate = self.publish()
        github, _ = self.merged_github(finalized, candidate,
                                       job_name="validation / protos-pr-exhaustive")
        with self.assertRaises(evidence.EvidenceError):
            evidence.verify_pull_request(github, self.repo.root, PR, ACCEPT_RUN, 1)

    def test_run_state_schedules_work_but_is_never_evidence(self):
        path = ".github/workflows/tests.yml"

        def run(number, status, conclusion=None, **changes):
            return dict({"id": number, "head_sha": self.head, "path": path, "status": status,
                         "conclusion": conclusion}, **changes)

        def github(*runs, jobs=()):
            return FakeGitHub({
                REPO + "/actions/workflows/tests.yml/runs?event=pull_request&head_sha=" + self.head:
                    {"workflow_runs": list(runs)},
                REPO + "/actions/runs/7/jobs": {"jobs": list(jobs)}}, {})

        self.assertIsNone(evidence.latest_run(github(), self.head))
        self.assertIsNone(evidence.latest_run(github(
            run(1, "queued", path=".github/workflows/other.yml"),
            run(2, "queued", head_sha="a" * 40)), self.head))
        self.assertEqual(3, evidence.latest_run(github(
            run(2, "completed", "success"), run(3, "completed", "failure")), self.head)["id"])
        # An unfinished older run, for example a re-run, is still in progress.
        self.assertEqual(2, evidence.latest_run(github(
            run(2, "in_progress"), run(3, "completed", "failure")), self.head)["id"])

        def aggregate(conclusion, name="validation / protos-pr-validation"):
            return github(jobs=[{"name": "validation / admission", "conclusion": "failure"},
                                {"name": name, "conclusion": conclusion}])
        failed = run(7, "completed", "failure")
        self.assertTrue(evidence.validation_failed(aggregate("failure"), failed))
        self.assertTrue(evidence.validation_failed(aggregate("failure", "protos-pr-validation"), failed))
        # A candidate superseded in the queue ran no lane: it was not rejected.
        self.assertFalse(evidence.validation_failed(aggregate("skipped"), failed))
        # Superseded during preparation: the aggregate ran only to report it.
        for step, rejected in ((evidence.ADMISSION_STEP, False), ("Compile", True)):
            jobs = [{"name": "validation / prepare", "conclusion": "failure",
                     "steps": [{"name": step, "conclusion": "failure"}]},
                    {"name": "validation / protos-pr-validation", "conclusion": "failure"}]
            self.assertEqual(rejected, evidence.validation_failed(github(jobs=jobs), failed))
        workflow = (Path(__file__).resolve().parents[2]
                    / ".github/workflows/validation.yml").read_text(encoding="utf-8")
        self.assertEqual(2, workflow.count("      - name: %s\n" % evidence.ADMISSION_STEP))
        for other in (run(7, "completed", "cancelled"), run(7, "completed", "success"),
                      run(7, "in_progress")):
            self.assertFalse(evidence.validation_failed(aggregate("failure"), other))

    def test_admission_requires_the_current_open_candidate(self):
        def github(state="open", head=None, branch="main", tip=None):
            return FakeGitHub({
                REPO + "/pulls/%d" % PR: {"number": PR, "state": state,
                                          "head": {"sha": head or self.head},
                                          "base": {"ref": branch, "sha": "f" * 40}},
                REPO + "/git/ref/heads/" + branch: {"object": {"sha": tip or self.base}}}, {})

        for branch in ("main", "topic/base"):
            admitted = evidence.admit(github(branch=branch), PR, self.base, self.head)
            self.assertEqual("ADMITTED", admitted["verdict"])
        for label, state, contains in (
                ("closed", github(state="closed"), "no longer open"),
                ("newer head", github(head="a" * 40), "head moved"),
                ("newer base", github(tip="b" * 40), "main moved"),
                ("unreadable", FakeGitHub({}, {}), "404")):
            with self.subTest(label=label):
                with self.assertRaises(evidence.EvidenceError) as raised:
                    evidence.admit(state, PR, self.base, self.head)
                self.assertIn(contains, str(raised.exception))

    def test_acceptance_requires_matching_evidence_and_runs_no_tests(self):
        finalized, candidate = self.publish()
        record = evidence.accept(self.full, self.repo.root, PR, self.base, finalized, candidate,
                                 ACCEPT_RUN, 1)
        self.assertEqual(self.repo.git("rev-parse", finalized + "^{tree}"), record["validatedTree"])
        self.assertEqual((self.head, finalized, self.validated),
                         (record["substantiveHead"], record["finalizedHead"], record["validatedCommit"]))
        self.assertEqual((FULL_RUN, 1, 91), (record["fullRunId"], record["fullRunAttempt"],
                                             record["fullArtifactId"]))
        self.assertEqual("ACCEPTED", record["verdict"])
        # Without matching prospective evidence a finalized head is rejected.
        github = self.github(run={"conclusion": "failure"})
        with self.assertRaises(evidence.EvidenceError):
            evidence.accept(github, self.repo.root, PR, self.base, finalized, candidate, ACCEPT_RUN, 1)
        # A moved main is not the tested base.
        github = self.github()
        github.responses[REPO + "/git/ref/heads/main"] = {"object": {"sha": finalized}}
        with self.assertRaises(evidence.EvidenceError):
            evidence.accept(github, self.repo.root, PR, self.base, finalized, candidate, ACCEPT_RUN, 1)

    def test_minor_series_transition_is_accepted(self):
        self.repo.checkout(self.base)
        self.validate(self.repo.series())
        finalized, candidate = self.publish()
        record = evidence.accept(self.full, self.repo.root, PR, self.base, finalized, candidate,
                                 ACCEPT_RUN, 1)
        self.assertEqual(("ACCEPTED", "0.5.0-SNAPSHOT"),
                         (record["verdict"], record["implementationVersion"]))

    def test_evidence_must_predate_metadata_publication(self):
        finalized, candidate = self.publish()
        github = self.github(jobs=[{"id": 3, "name": "protos-pr-validation", "status": "completed",
                                    "conclusion": "success", "completed_at": "2030-01-01T00:00:00Z"}])
        with self.assertRaises(evidence.EvidenceError) as raised:
            evidence.accept(github, self.repo.root, PR, self.base, finalized, candidate, ACCEPT_RUN, 1)
        self.assertIn("predate", str(raised.exception))

    def merged_github(self, finalized, candidate, record=None, job_name="protos-pr-exhaustive"):
        integrated = self.repo.git("commit-tree", finalized + "^{tree}", "-p", self.base, "-m", "Merged")
        self.repo.git("update-ref", "refs/remotes/origin/main", integrated)
        github = self.github()
        record = record or evidence.accept(github, self.repo.root, PR, self.base, finalized,
                                           candidate, ACCEPT_RUN, 1)
        data = archive(json.dumps(record), ["acceptance.json"])
        github.responses.update({
            REPO + "/pulls/%d" % PR: {
                "number": PR, "merged": True, "merged_at": MERGED,
                "base": {"ref": "main", "repo": {"full_name": "protoslang/protos"}},
                "head": {"sha": finalized}, "merge_commit_sha": integrated},
            REPO + "/actions/runs/%d/attempts/1" % ACCEPT_RUN: {
                "id": ACCEPT_RUN, "run_attempt": 1, "path": ".github/workflows/tests.yml",
                "repository": {"full_name": "protoslang/protos"}, "event": "pull_request",
                "status": "completed", "conclusion": "success", "head_sha": finalized},
            REPO + "/actions/runs/%d/attempts/1/jobs" % ACCEPT_RUN: {"jobs": [
                {"id": 1, "name": "classify", "status": "completed", "conclusion": "success"},
                {"id": 4, "name": "prepare", "status": "completed", "conclusion": "skipped"},
                {"id": 5, "name": job_name, "status": "completed", "conclusion": "success",
                 "run_attempt": 1, "completed_at": ACCEPT_DONE}]},
            REPO + "/actions/runs/%d/artifacts" % ACCEPT_RUN: {"artifacts": [{
                "id": 95, "name": "acceptance-%s-1" % candidate, "expired": False,
                "workflow_run": {"id": ACCEPT_RUN},
                "digest": "sha256:" + hashlib.sha256(data).hexdigest()}]},
            REPO + "/git/ref/heads/main": {"object": {"sha": integrated}},
        })
        github.blobs[REPO + "/actions/artifacts/95/zip"] = data
        return github, integrated

    def test_post_merge_chain_full_finalization_acceptance_integration(self):
        finalized, candidate = self.publish()
        github, integrated = self.merged_github(finalized, candidate)
        record = evidence.verify_pull_request(github, self.repo.root, PR, ACCEPT_RUN, 1)
        self.assertEqual("protos.integration-evidence/v2", record["schema"])
        self.assertEqual((self.validated, finalized, integrated, self.candidate),
                         (record["validatedSha"], record["finalizedHead"], record["integratedSha"],
                          record["eventCandidate"]))
        self.assertEqual(len({self.validated, finalized, integrated, self.candidate}), 4)
        self.assertEqual(record["validatedTree"], record["integratedTree"])
        self.assertEqual((FULL_RUN, ACCEPT_RUN), (record["runId"], record["acceptanceRunId"]))

    def test_missing_pull_request_commits_name_the_ref_that_provides_them(self):
        missing, hint = "e" * 40, "run `git fetch origin refs/pull/%d/head` first" % PR
        for base, head, expected in ((self.base, missing, hint),
                                     (missing, self.head, "run `git fetch origin` first")):
            with self.assertRaises(evidence.EvidenceError) as raised:
                evidence.verify_prospective(self.full, self.repo.root, FULL_RUN, 1, PR, base, head)
            self.assertIn(expected, str(raised.exception))
        finalized, candidate = self.publish()
        good = evidence.accept(self.full, self.repo.root, PR, self.base, finalized, candidate,
                               ACCEPT_RUN, 1)
        github, _ = self.merged_github(finalized, candidate, dict(good, finalizedHead=missing))
        github.responses[REPO + "/pulls/%d" % PR]["head"]["sha"] = missing
        github.responses[REPO + "/actions/runs/%d/attempts/1" % ACCEPT_RUN]["head_sha"] = missing
        with self.assertRaises(evidence.EvidenceError) as raised:
            evidence.verify_pull_request(github, self.repo.root, PR, ACCEPT_RUN, 1)
        self.assertIn("finalized head " + missing, str(raised.exception))
        self.assertIn(hint, str(raised.exception))

    def test_successful_full_validation_alone_cannot_authorize_integration(self):
        finalized, candidate = self.publish()
        github, _ = self.merged_github(finalized, candidate, job_name="protos-pr-validation")
        with self.assertRaises(evidence.EvidenceError):
            evidence.verify_pull_request(github, self.repo.root, PR, ACCEPT_RUN, 1)
        good = evidence.accept(self.github(), self.repo.root, PR, self.base, finalized, candidate,
                               ACCEPT_RUN, 1)
        for key, value in (("fullArtifactDigest", "sha256:" + "1" * 64), ("fullRunId", 1),
                           ("validatedTree", self.head_tree), ("finalizedHead", self.head)):
            with self.subTest(key=key):
                github, _ = self.merged_github(finalized, candidate, dict(good, **{key: value}))
                with self.assertRaises((evidence.EvidenceError, KeyError)):
                    evidence.verify_pull_request(github, self.repo.root, PR, ACCEPT_RUN, 1)


if __name__ == "__main__":
    unittest.main()
