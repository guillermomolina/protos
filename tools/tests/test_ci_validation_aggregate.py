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

"""Acceptance fixtures for missing, inconsistent and failed distributed evidence."""

import copy
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import ci_java_test_shards as shards
import ci_protos_test_shards as protos
import ci_validation_aggregate as gate
from test_ci_interop import aggregate_fixture

# GITHUB034: CI lanes export the validated revision; these tests model
# GITHUB_SHA explicitly, so the ambient lane value must not leak in.
__import__("os").environ.pop("PROTOS_VALIDATED_REVISION", None)


def listing(refs):
    return json.dumps({"schema": protos.LISTING_SCHEMA,
                       "cases": [{"ref": ref, "display": "Case " + ref} for ref in refs]})


def protos_evidence(refs, count, jobs, rev):
    """A complete passing distributed run, partitioned as the Test Tool would."""
    plan = protos.make_plan(listing(refs), count, jobs, rev)
    results = [protos.shard_result(count, index, jobs, listing(refs), listing(refs[index - 1::count]),
                                   "[suite] done\n%s passed, 0 failed\n" % len(refs[index - 1::count]),
                                   0, rev)
               for index in range(1, count + 1)]
    return plan, results


class AggregateTests(unittest.TestCase):
    def setUp(self):
        identity = patch.dict("os.environ", {"GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1"})
        identity.start()
        self.addCleanup(identity.stop)
        # Git-bound integration identity is covered by IntegrationIdentityTests.
        integration = patch.object(gate, "integration_identity",
                                   side_effect=lambda result, *args, **kwargs: {"bound": True})
        integration.start()
        self.addCleanup(integration.stop)
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        root = Path(self.temporary.name)
        for name in ("ATest", "BTest", "SerialTest"):
            (root / (name + ".class")).write_bytes(b"")
        self.rev = "a" * 40
        self.plan = shards.make_plan(root, "SerialTest", "**/SerialTest.java", 2, self.rev)
        self.dependencies = {lane: {"result": "success"} for lane in gate.LANES}
        self.interop_path = aggregate_fixture(root, self.dependencies)
        self.foreign_path = root / "foreign-evidence"
        self.aggregate_attempt = 1
        self.results = []
        for lane, index, classes in (("parallel", 1, ["ATest"]), ("parallel", 2, ["BTest"]),
                                     ("serial", 1, ["SerialTest"])):
            self.results.append(dict(schema=shards.RESULT_SCHEMA, revision=self.rev,
                                     planDigest=self.plan["digest"], lane=lane, shardIndex=index,
                                     assignedClasses=classes, observedClasses=classes,
                                     reportedCandidates=classes, unresolvedCandidates=[],
                                     candidateCounts={c: dict(executed=1, skipped=0) for c in classes},
                                     testCount=1, failureCount=0, errorCount=0, skippedCount=0,
                                     mavenExitCode=0, status="pass"))
        self.refs = ["case-%s" % n for n in range(1, 8)]
        self.protos_count = 4
        self.protos_plan, self.protos_results = protos_evidence(self.refs, 4, 2, self.rev)

    def accept(self):
        return gate.aggregate(self.plan, self.results, self.dependencies, self.rev,
                              self.protos_plan, self.protos_results, self.protos_count,
                              interop_results=self.interop_path, foreign_results=self.foreign_path,
                              run_id=123, attempt=self.aggregate_attempt)

    def interop_cli(self):
        return ["--interop-results", str(self.interop_path),
                "--foreign-results", str(self.foreign_path), "--run-id", "123",
                "--attempt", str(self.aggregate_attempt)]

    def rebind_protos(self):
        self.protos_plan, self.protos_results = protos_evidence(self.refs, 4, 2, self.rev)

    def test_local_aggregation_without_revision(self):
        from unittest.mock import patch

        with patch.dict("os.environ", {}, clear=True):
            self.rev = shards.revision()
            self.assertEqual(self.rev, "")
            self.plan["revision"] = self.rev
            self.plan["digest"] = shards.digest(self.plan)

            for result in self.results:
                result["revision"] = self.rev
                result["planDigest"] = self.plan["digest"]
            self.rebind_protos()

            # Java retains local revision-less inspection; mandatory interoperability
            # acceptance now requires an exact candidate even outside GitHub.
            accepted = gate.java_coverage(self.plan, self.results, self.rev)
            self.assertEqual(accepted["status"], "pass")
            self.assertEqual(accepted["revision"], "")
            self.assertEqual(accepted["assignedCandidateCount"], 3)
            self.assertEqual(accepted["unresolvedCandidateCount"], 0)
            with self.assertRaisesRegex(ValueError, "invalid hash or revision"):
                self.accept()

    def test_local_aggregation_rejects_mixed_revisions(self):
        from unittest.mock import patch

        with patch.dict("os.environ", {}, clear=True):
            self.rev = shards.revision()
            self.plan["revision"] = self.rev
            self.plan["digest"] = shards.digest(self.plan)

            for result in self.results:
                result["revision"] = self.rev
                result["planDigest"] = self.plan["digest"]
            self.rebind_protos()

            self.results[0]["revision"] = "b" * 40

            with self.assertRaisesRegex(ValueError, "evidence identity mismatch"):
                self.accept()

    def test_ci_requires_exact_revision(self):
        from unittest.mock import patch

        for value in ("", "invalid", "a" * 39, "g" * 40):
            with self.subTest(value=value):
                with patch.dict("os.environ", {
                    "GITHUB_ACTIONS": "true",
                    "GITHUB_SHA": value,
                }, clear=True):
                    with self.assertRaisesRegex(ValueError, "CI requires an exact revision"):
                        shards.revision()

    def test_ci_accepts_exact_revision(self):
        from unittest.mock import patch

        with patch.dict("os.environ", {
            "GITHUB_ACTIONS": "true",
            "GITHUB_SHA": self.rev,
        }, clear=True):
            self.assertEqual(shards.revision(), self.rev)
            self.assertEqual(self.accept()["status"], "pass")

    def test_complete_success_and_skips_preserved(self):
        self.assertEqual(self.accept()["status"], "pass")
        self.results[0]["skippedCount"] = 2
        self.results[0]["candidateCounts"]["ATest"]["skipped"] = 2
        self.assertEqual(self.accept()["skippedCount"], 2)

    def test_missing_prepare_and_every_failed_cancelled_or_skipped_lane(self):
        del self.dependencies["prepare"]
        with self.assertRaises(ValueError):
            self.accept()
        self.dependencies["prepare"] = {"result": "success"}
        for lane in gate.LANES:
            original = self.dependencies[lane]
            for status in ("failure", "cancelled", "skipped", ""):
                with self.subTest(lane=lane, status=status):
                    self.dependencies[lane] = dict(original, result=status)
                    with self.assertRaises(ValueError):
                        self.accept()
            self.dependencies[lane] = original

    def test_missing_shard_serial_or_all_artifacts(self):
        original = copy.deepcopy(self.results)
        for index in range(3):
            self.results = original[:index] + original[index+1:]
            with self.subTest(index=index), self.assertRaises(ValueError):
                self.accept()
        self.results = []
        with self.assertRaises(ValueError):
            self.accept()

    def test_duplicate_and_unexpected_shards(self):
        self.results.append(copy.deepcopy(self.results[0]))
        with self.assertRaises(ValueError):
            self.accept()
        self.results[-1]["shardIndex"] = 3
        with self.assertRaises(ValueError):
            self.accept()

    def test_failed_evidence_and_concealed_maven_failure(self):
        for change in (dict(status="fail"), dict(mavenExitCode=1), dict(failureCount=1),
                       dict(errorCount=1), dict(testCount=0), dict(skippedCount=-1)):
            original = copy.deepcopy(self.results)
            self.results[0].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.accept()
            self.results = original

    def test_revision_digest_assignment_and_observed_mismatch(self):
        for change in (dict(revision="b"*40), dict(planDigest="bad"),
                       dict(assignedClasses=[]), dict(assignedClasses=["ATest", "ATest"]),
                       dict(assignedClasses=["SerialTest"]), dict(observedClasses=["UnexpectedTest"]),
                       dict(unresolvedCandidates=["ATest"]), dict(reportedCandidates=[]),
                       dict(schema="unknown")):
            original = copy.deepcopy(self.results)
            self.results[0].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.accept()
            self.results = original
        self.rev = "c" * 40
        with self.assertRaises(ValueError):
            self.accept()

    def test_malformed_and_false_success(self):
        for evidence in (None, {}, {"schema": shards.RESULT_SCHEMA}):
            self.results[0] = evidence
            with self.assertRaises((ValueError, KeyError)):
                self.accept()

    def test_false_execution_claim_with_no_observed_classes(self):
        self.results[0]["observedClasses"] = []
        with self.assertRaises(ValueError):
            self.accept()
        # A fabricated skipped total cannot explain an executing candidate.
        self.results[0]["skippedCount"] = 1
        with self.assertRaises(ValueError):
            self.accept()

    def test_plan_union_duplicates_and_serial_overlap(self):
        for key, values in (("candidateInventory", ["ATest", "SerialTest"]),
                            ("parallelInventory", ["ATest", "ATest", "BTest"]),
                            ("serialInventory", ["ATest", "SerialTest"])):
            original = copy.deepcopy(self.plan)
            self.plan[key] = values
            self.plan["digest"] = shards.digest(self.plan)
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.accept()
            self.plan = original

    def test_missing_artifact_cli_fails_and_writes_summary(self):
        from unittest.mock import patch
        directory = Path(self.temporary.name)
        output, summary = directory / "result.json", directory / "summary.md"
        argv = ["aggregate", *self.interop_cli(), "--plan", str(directory / "missing.json"), "--results", str(directory),
                "--dependencies", json.dumps(self.dependencies), "--revision", self.rev,
                "--protos-plan", str(directory / "missing-protos.json"),
                "--protos-results", str(directory), "--protos-shard-count", "4",
                "--output", str(output), "--summary", str(summary)]
        with patch.object(sys, "argv", argv):
            self.assertEqual(gate.main(), 1)
        self.assertEqual(json.loads(output.read_text())["status"], "fail")
        self.assertIn("Acceptance: **fail**", summary.read_text())


    # Protos Case evidence: coverage counts stay separate from Java.

    def reject(self, pattern=None):
        if pattern is None:
            with self.assertRaises((ValueError, KeyError, TypeError)):
                self.accept()
        else:
            with self.assertRaisesRegex(ValueError, pattern):
                self.accept()

    def test_protos_four_disjoint_partitions_accepted_separately(self):
        accepted = self.accept()
        self.assertEqual(accepted["assignedCandidateCount"], 3)
        self.assertEqual(accepted["protos"]["plannedCaseCount"], 7)
        self.assertEqual(accepted["protos"]["passedCaseCount"], 7)
        self.assertEqual([s["plannedCaseCount"] for s in accepted["protos"]["shards"]], [2, 2, 2, 1])
        self.assertEqual(accepted["dependencies"]["protos-plan"], "success")
        text = gate.summary(dict(accepted), self.dependencies)
        self.assertIn("Java candidates: 3 assigned", text)
        self.assertIn("Protos Cases: 7 planned across 4 shards (2 workers each); 7 passed; 0 failed.", text)
        self.assertIn("| protos-plan | success |", text)

    def test_protos_empty_partitions_accepted(self):
        self.refs = ["only-a", "only-b"]
        self.rebind_protos()
        accepted = self.accept()
        self.assertEqual([s["plannedCaseCount"] for s in accepted["protos"]["shards"]], [1, 1, 0, 0])
        self.assertEqual(self.protos_results[3]["cases"], [])
        self.assertEqual(self.protos_results[3]["status"], "pass")

    def test_protos_missing_repeated_or_out_of_range_indices(self):
        original = copy.deepcopy(self.protos_results)
        for index in range(4):
            self.protos_results = original[:index] + original[index + 1:]
            with self.subTest(missing=index + 1):
                self.reject("missing Protos shard result")
        self.protos_results = original + [copy.deepcopy(original[0])]
        self.reject("unexpected or duplicate Protos result")
        for bad in (0, 5, "1", None):
            self.protos_results = copy.deepcopy(original)
            self.protos_results[0]["shardIndex"] = bad
            with self.subTest(index=bad):
                self.reject("unexpected or duplicate Protos result")
        self.protos_results = []
        self.reject("missing Protos shard result")

    def test_protos_missing_unexpected_or_duplicated_case_refs(self):
        for label, cases, pattern in (
                ("missing", ["case-1"], "incomplete Protos Case coverage"),
                ("unexpected", ["case-1", "case-5", "case-99"], "unexpected CaseRef"),
                ("within", ["case-1", "case-1", "case-5"], "duplicate CaseRef within partition"),
                ("across", ["case-1", "case-5", "case-2"], "overlapping CaseRefs across partitions")):
            original = copy.deepcopy(self.protos_results)
            self.protos_results[0]["cases"] = cases
            self.protos_results[0]["passedCount"] = self.protos_results[0]["completedCount"] = len(cases)
            with self.subTest(label=label):
                self.reject(pattern)
            self.protos_results = original

    def test_protos_incorrect_ordering_or_assignment(self):
        for label, first, second in (
                ("reordered", ["case-5", "case-1"], None),
                ("swapped", ["case-2", "case-6"], ["case-1", "case-5"]),
                ("contiguous", ["case-1", "case-2"], ["case-5", "case-6"])):
            original = copy.deepcopy(self.protos_results)
            self.protos_results[0]["cases"] = first
            if second is not None:
                self.protos_results[1]["cases"] = second
            with self.subTest(label=label):
                self.reject("round-robin")
            self.protos_results = original

    def test_protos_revision_identity_and_count_mismatches(self):
        for key, value, pattern in (("revision", "b" * 40, "identity mismatch"),
                                    ("planDigest", "0" * 64, "identity mismatch"),
                                    ("shardCount", 3, "configuration mismatch"),
                                    ("jobs", 1, "configuration mismatch")):
            original = copy.deepcopy(self.protos_results)
            self.protos_results[2][key] = value
            with self.subTest(key=key):
                self.reject(pattern)
            self.protos_results = original
        self.protos_count = 3
        self.reject("Protos shard count mismatch")
        self.protos_count = 4
        stale = copy.deepcopy(self.protos_plan)
        stale["revision"] = "b" * 40
        stale["digest"] = shards.digest(stale)
        self.protos_plan = stale
        self.reject("Protos plan revision mismatch")

    def test_protos_plan_tampering_and_schema(self):
        original = copy.deepcopy(self.protos_plan)
        for change in (dict(schema="unknown"), dict(cases=self.refs[:-1]), dict(cases=[]),
                       dict(cases=self.refs + [self.refs[0]]), dict(jobs=0), dict(shardCount=0)):
            self.protos_plan = copy.deepcopy(original)
            self.protos_plan.update(change)
            self.protos_plan["digest"] = shards.digest(self.protos_plan)
            with self.subTest(change=change):
                self.reject()
        self.protos_plan = copy.deepcopy(original)
        self.protos_plan["cases"] = list(reversed(self.refs))
        with self.subTest(change="digest not recomputed"):
            self.reject("Protos plan digest mismatch")
        for evidence in (None, {}, {"schema": protos.RESULT_SCHEMA}, dict(original)):
            self.protos_plan = copy.deepcopy(original)
            self.protos_results = copy.deepcopy(self.protos_results)
            self.protos_results[0] = evidence
            with self.subTest(evidence=evidence):
                self.reject()

    def test_protos_failed_aborted_and_concealed_failures(self):
        for change in (dict(exitStatus=2), dict(outcome="infrastructure-aborted"),
                       dict(failedCount=1), dict(passedCount=1), dict(completedCount=3),
                       dict(status="fail"), dict(reasons=["nonzero process exit status 2"]),
                       dict(exitStatus=-1), dict(passedCount="2"), dict(shardCount=4.0), dict(jobs=2.0)):
            original = copy.deepcopy(self.protos_results)
            self.protos_results[0].update(change)
            with self.subTest(change=change):
                self.reject()
            self.protos_results = original

    def test_protos_plan_dependency_required(self):
        del self.dependencies["protos-plan"]
        self.reject("missing or unexpected workflow dependencies")
        for status in ("failure", "cancelled", "skipped"):
            self.dependencies["protos-plan"] = {"result": status}
            with self.subTest(status=status):
                self.reject("failed, cancelled, skipped or missing dependency result")

    def test_protos_cli_reads_downloaded_evidence(self):
        from unittest.mock import patch
        directory = Path(self.temporary.name)
        shards.write_json(directory / "plan.json", self.plan)
        for result in self.results:
            shards.write_json(directory / "java" / ("%s-%s" % (result["lane"], result["shardIndex"]))
                              / "result.json", result)
        shards.write_json(directory / "protos-plan.json", self.protos_plan)
        (directory / "listing.json").write_text(listing(self.refs), encoding="utf-8")
        for result in self.protos_results:
            artifact = directory / "protos" / ("protos-evidence-suite-%s" % result["shardIndex"])
            evidence = artifact / "protos-test-evidence"
            shards.write_json(evidence / "protos-result.json", result)
            (evidence / "complete-listing.json").write_text(listing(self.refs), encoding="utf-8")
            (evidence / "shard-listing.json").write_text(listing(result["cases"]), encoding="utf-8")
            logs = artifact / "ci-logs"
            logs.mkdir()
            (logs / "protos-suite.log").write_text("%s passed, 0 failed\n" % len(result["cases"]), encoding="utf-8")
            (logs / "protos-suite.exit").write_text("0\n", encoding="utf-8")
        output, summary = directory / "aggregate.json", directory / "summary.md"
        argv = ["aggregate", *self.interop_cli(), "--plan", str(directory / "plan.json"), "--results", str(directory / "java"),
                "--dependencies", json.dumps(self.dependencies), "--revision", self.rev,
                "--protos-plan", str(directory / "protos-plan.json"),
                "--protos-results", str(directory / "protos"), "--protos-shard-count", "4",
                "--output", str(output), "--summary", str(summary)]
        with patch.object(sys, "argv", argv):
            self.assertEqual(gate.main(), 0)
        self.assertEqual(json.loads(output.read_text())["protos"]["passedCaseCount"], 7)
        # GITHUB029: the legacy unscoped path rejects scope-specific counts.
        for extra in (["--protos-core-shard-count", "2"], ["--protos-libraries-shard-count", "6"],
                      ["--protos-library-shard-count", "4"]):
            with self.subTest(extra=extra), patch.object(sys, "argv", argv + extra):
                self.assertEqual(gate.main(), 1)
        without_count = [a for a in argv if a not in ("--protos-shard-count",)]
        without_count.remove("4")
        with patch.object(sys, "argv", without_count):
            self.assertEqual(gate.main(), 1)
        # The same complete legacy evidence is never acceptable for a pull request.
        summary.unlink()
        with patch.object(sys, "argv", argv + ["--event", "pull_request"]):
            self.assertEqual(gate.main(), 1)
        failure = json.loads(output.read_text())
        self.assertEqual("fail", failure["status"])
        self.assertIn("pull request requires exhaustive validation", failure["reason"])
        self.assertTrue(summary.read_text(encoding="utf-8"))
        evidence = directory / "protos" / "protos-evidence-suite-3" / "protos-test-evidence"
        raw_paths = [directory / "listing.json", evidence / "complete-listing.json",
                     evidence / "shard-listing.json", evidence.parent / "ci-logs" / "protos-suite.log",
                     evidence.parent / "ci-logs" / "protos-suite.exit"]
        for path in raw_paths:
            original = path.read_text(encoding="utf-8")
            with self.subTest(missing=path.name):
                path.unlink()
                with patch.object(sys, "argv", argv):
                    self.assertEqual(gate.main(), 1)
            path.write_text(original, encoding="utf-8")
            malformed = "1" if path.suffix == ".exit" else "{}"
            with self.subTest(malformed=path.name):
                path.write_text(malformed, encoding="utf-8")
                with patch.object(sys, "argv", argv):
                    self.assertEqual(gate.main(), 1)
            path.write_text(original, encoding="utf-8")
        result_path = evidence / "protos-result.json"
        original = result_path.read_text(encoding="utf-8")
        result_path.write_text(original.replace('"exitStatus": 0', '"exitStatus": 1, "exitStatus": 0'),
                               encoding="utf-8")
        with patch.object(sys, "argv", argv):
            self.assertEqual(gate.main(), 1)
        self.assertIn("duplicate JSON", json.loads(output.read_text())["reason"])
        result_path.write_text(original, encoding="utf-8")
        (evidence / "protos-result.json").unlink()
        with patch.object(sys, "argv", argv):
            self.assertEqual(gate.main(), 1)
        self.assertEqual(json.loads(output.read_text())["reason"], "missing Protos shard result")

    # GITHUB029: static scope-specific counts (core, libraries, library).
    CONFIGURED_COUNTS = (2, 6, 4)

    def scoped_fixture(self, libraries, case_count=None, overlap=False):
        """Revision-bound requirements with per-scope plans and passing results.

        case_count maps a scope to its Case total (default: one more than its
        shard count, so the last shards hold fewer Cases); overlap shares the
        first Core CaseRef with every library scope.
        """
        profile = "FULL" if libraries == "all" else "CORE" if libraries == "none" else "SELECTIVE"
        requirements = dict(protos.impact.Selection(profile, "ALL", "fixture", profile != "FULL", libraries).to_dict(),
                            revision=self.rev)
        requirements["scopes"] = protos.impact.required_scopes(requirements)
        requirements["shardCounts"] = protos.impact.scope_shard_counts(requirements, *self.CONFIGURED_COUNTS)
        plans, results = [], []
        for scope in requirements["scopes"]:
            count = requirements["shardCounts"][scope]
            total = (case_count or {}).get(scope, count + 1)
            refs = ["%s:case-%s" % (scope, n) for n in range(1, total + 1)]
            if overlap and scope != "core":
                refs[0] = "core:case-1"
            plans.append(protos.make_plan(listing(refs), count, 2, self.rev, scope))
            for index in range(1, count + 1):
                retained = refs[index - 1::count]
                results.append(protos.shard_result(count, index, 2, listing(refs), listing(retained),
                               "%s passed, 0 failed\n" % len(retained), 0, self.rev, scope))
        return requirements, plans, results

    def accept_scoped(self, requirements, plans, results, require_exhaustive=False, configured=None):
        return gate.scoped_aggregate(self.plan, self.results, self.dependencies, self.rev,
                                     requirements, plans, results,
                                     self.CONFIGURED_COUNTS if configured is None else configured,
                                     require_exhaustive=require_exhaustive,
                                     interop_results=self.interop_path, foreign_results=self.foreign_path,
                              run_id=123, attempt=self.aggregate_attempt)

    def scope_results(self, results, scope):
        return [r for r in results if r["scope"] == scope]

    def test_static_scope_specific_shard_counts_accepted(self):
        for libraries, expected in (("all", {"core": 2, "libraries": 6}), ("none", {"core": 2}),
                                    (["semver", "toml"], {"core": 2, "library:semver": 4, "library:toml": 4})):
            requirements, plans, results = self.scoped_fixture(libraries)
            with self.subTest(libraries=libraries):
                self.assertEqual(expected, requirements["shardCounts"])
                self.assertEqual(sum(expected.values()), len(results))
                for scope, count in expected.items():
                    self.assertEqual(list(range(1, count + 1)),
                                     [r["shardIndex"] for r in self.scope_results(results, scope)])
                accepted = self.accept_scoped(requirements, plans, results)
                self.assertEqual(list(expected), accepted["requiredScopes"])
                self.assertEqual(expected, {c["scope"]: c["shardCount"] for c in accepted["protosScopes"]})
                if libraries != "all":
                    self.assertNotIn("libraries", accepted["requiredScopes"])
                text = gate.summary(accepted, self.dependencies)
                for scope, count in expected.items():
                    self.assertIn("Scope %s:" % scope, text)
                    self.assertIn("across %s shards." % count, text)

    def test_scoped_valid_empty_shards_accepted(self):
        requirements, plans, results = self.scoped_fixture(
            "all", case_count={"core": 1, "libraries": 3})
        accepted = self.accept_scoped(requirements, plans, results)
        libraries = [c for c in accepted["protosScopes"] if c["scope"] == "libraries"][0]
        self.assertEqual([1, 1, 1, 0, 0, 0], [s["plannedCaseCount"] for s in libraries["shards"]])
        self.assertEqual([], self.scope_results(results, "core")[1]["cases"])

    def test_requirements_shard_counts_must_match_configuration(self):
        requirements, plans, results = self.scoped_fixture("all")
        mappings = (
            ("missing scope", {"core": 2}),
            ("unexpected scope", {"core": 2, "libraries": 6, "library:toml": 4}),
            ("zero", {"core": 0, "libraries": 6}),
            ("negative", {"core": 2, "libraries": -6}),
            ("boolean", {"core": True, "libraries": 6}),
            ("string", {"core": "2", "libraries": 6}),
            ("float", {"core": 2, "libraries": 6.0}),
            ("differing", {"core": 2, "libraries": 4}),
            ("uniform", {"core": 4, "libraries": 4}),
            ("not a mapping", [2, 6]),
        )
        for label, counts in mappings:
            with self.subTest(label=label), self.assertRaises(ValueError):
                self.accept_scoped(dict(requirements, shardCounts=counts), plans, results)
        missing = dict(requirements)
        del missing["shardCounts"]
        with self.assertRaisesRegex(ValueError, "missing requirements shard counts"):
            self.accept_scoped(missing, plans, results)
        for scalar in (4, 6):
            with self.subTest(scalar=scalar), \
                    self.assertRaisesRegex(ValueError, "obsolete scalar shard count"):
                self.accept_scoped(dict(requirements, shardCount=scalar), plans, results)

    def test_independent_configuration_is_required(self):
        requirements, plans, results = self.scoped_fixture("all")
        for configured in ((2, 4, 4), (4, 6, 4), (4, 4, 4), (2, 6), (), (True, 6, 4),
                           (2, 6, 0), (2, "6", 4)):
            with self.subTest(configured=configured), self.assertRaises(ValueError):
                self.accept_scoped(requirements, plans, results, configured=configured)
        # The individual-library count binds only selected library scopes.
        selective = self.scoped_fixture(["toml"])
        with self.assertRaisesRegex(ValueError, "requirements shard count mismatch"):
            self.accept_scoped(*selective, configured=(2, 6, 3))

    def test_scoped_plan_or_result_with_wrong_count(self):
        requirements, plans, results = self.scoped_fixture("all")
        refs = plans[1]["cases"]
        wrong_plans = [plans[0], protos.make_plan(listing(refs), 4, 2, self.rev, "libraries")]
        with self.assertRaisesRegex(ValueError, "Protos shard count mismatch"):
            self.accept_scoped(requirements, wrong_plans, results)
        altered = copy.deepcopy(results)
        self.scope_results(altered, "libraries")[2]["shardCount"] = 4
        with self.assertRaisesRegex(ValueError, "configuration mismatch"):
            self.accept_scoped(requirements, plans, altered)

    def test_scoped_missing_duplicate_and_out_of_range_library_shards(self):
        requirements, plans, results = self.scoped_fixture("all")
        sixth = self.scope_results(results, "libraries")[5]
        self.assertEqual(6, sixth["shardIndex"])
        with self.assertRaisesRegex(ValueError, "missing Protos shard result"):
            self.accept_scoped(requirements, plans, [r for r in results if r is not sixth])
        with self.assertRaisesRegex(ValueError, "unexpected or duplicate Protos result"):
            self.accept_scoped(requirements, plans, results + [copy.deepcopy(sixth)])
        for bad in (0, 7):
            altered = copy.deepcopy(results)
            self.scope_results(altered, "libraries")[5]["shardIndex"] = bad
            with self.subTest(index=bad), \
                    self.assertRaisesRegex(ValueError, "unexpected or duplicate Protos result"):
                self.accept_scoped(requirements, plans, altered)

    def test_scoped_case_ref_integrity(self):
        requirements, plans, results = self.scoped_fixture("all", case_count={"libraries": 12})
        libraries = self.scope_results(results, "libraries")
        first, second = libraries[0]["cases"], libraries[1]["cases"]
        for label, change in (
                ("duplicate within", {0: [first[0], first[0]]}),
                ("overlap across shards", {0: [first[0], second[0]]}),
                ("round-robin swap", {0: [second[0], first[1]], 1: [first[0], second[1]]}),
                ("contiguous", {0: [first[0], second[0]], 1: [first[1], second[1]]})):
            altered = copy.deepcopy(results)
            target = self.scope_results(altered, "libraries")
            for index, cases in change.items():
                target[index]["cases"] = cases
            with self.subTest(label=label), self.assertRaises(ValueError):
                self.accept_scoped(requirements, plans, altered)
        with self.assertRaisesRegex(ValueError, "overlapping CaseRefs across repository scopes"):
            self.accept_scoped(*self.scoped_fixture("all", overlap=True))

    def test_scoped_stale_revision_rejected(self):
        requirements, plans, results = self.scoped_fixture("all")
        with self.assertRaisesRegex(ValueError, "validation requirements revision mismatch"):
            self.accept_scoped(dict(requirements, revision="b" * 40), plans, results)
        altered = copy.deepcopy(results)
        self.scope_results(altered, "libraries")[3]["revision"] = "b" * 40
        with self.assertRaises(ValueError):
            self.accept_scoped(requirements, plans, altered)

    def write_scoped_artifacts(self, requirements, plans, results):
        """Lay out downloaded artifacts exactly as the scoped aggregate job does."""
        directory = Path(self.temporary.name) / "scoped"
        shards.write_json(directory / "plan.json", self.plan)
        for result in self.results:
            shards.write_json(directory / "java" / ("%s-%s" % (result["lane"], result["shardIndex"]))
                              / "result.json", result)
        shards.write_json(directory / "requirements.json", requirements)
        for scope_index, plan in enumerate(plans):
            artifact = directory / "protos-plans" / ("protos-plan-%s" % scope_index)
            shards.write_json(artifact / "plan.json", plan)
            (artifact / "listing.json").write_text(listing(plan["cases"]), encoding="utf-8")
            for result in self.scope_results(results, plan["scope"]):
                root = directory / "protos" / ("protos-evidence-suite-%s-%s" % (scope_index, result["shardIndex"]))
                evidence = root / "protos-test-evidence"
                shards.write_json(evidence / "protos-result.json", result)
                (evidence / "complete-listing.json").write_text(listing(plan["cases"]), encoding="utf-8")
                (evidence / "shard-listing.json").write_text(listing(result["cases"]), encoding="utf-8")
                logs = root / "ci-logs"
                logs.mkdir()
                (logs / "protos-suite.log").write_text("%s passed, 0 failed\n" % len(result["cases"]),
                                                       encoding="utf-8")
                (logs / "protos-suite.exit").write_text("0\n", encoding="utf-8")
        return directory

    def test_scoped_cli_requires_independent_scope_counts(self):
        from unittest.mock import patch
        requirements, plans, results = self.scoped_fixture("all")
        directory = self.write_scoped_artifacts(requirements, plans, results)
        output, summary = directory / "aggregate.json", directory / "summary.md"
        base = ["aggregate", *self.interop_cli(), "--plan", str(directory / "plan.json"), "--results", str(directory / "java"),
                "--dependencies", json.dumps(self.dependencies), "--revision", self.rev,
                "--requirements", str(directory / "requirements.json"),
                "--protos-plan", str(directory / "protos-plans"),
                "--protos-results", str(directory / "protos"),
                "--output", str(output), "--summary", str(summary)]
        counts = ["--protos-core-shard-count", "2", "--protos-libraries-shard-count", "6",
                  "--protos-library-shard-count", "4"]

        def run(arguments):
            with patch.object(sys, "argv", base + arguments):
                return gate.main()

        self.assertEqual(0, run(counts))
        accepted = json.loads(output.read_text())
        self.assertEqual({"core": 2, "libraries": 6},
                         {c["scope"]: c["shardCount"] for c in accepted["protosScopes"]})
        self.assertEqual(0, run(counts + ["--event", "pull_request"]))
        self.assertTrue(json.loads(output.read_text())["exhaustive"])
        rejected = [
            ("missing core", counts[2:]),
            ("missing libraries", counts[:2] + counts[4:]),
            ("missing library", counts[:4]),
            ("none", []),
            ("legacy scalar only", ["--protos-shard-count", "4"]),
            ("mixed with legacy scalar", counts + ["--protos-shard-count", "4"]),
            ("incorrect core", ["--protos-core-shard-count", "4"] + counts[2:]),
            ("incorrect libraries", counts[:2] + ["--protos-libraries-shard-count", "4"] + counts[4:]),
            ("zero library", counts[:4] + ["--protos-library-shard-count", "0"]),
        ]
        for label, arguments in rejected:
            with self.subTest(label=label):
                self.assertEqual(1, run(arguments))
                self.assertEqual("fail", json.loads(output.read_text())["status"])
        # Raw evidence stays authoritative under the scope-specific counts.
        log = directory / "protos" / "protos-evidence-suite-1-6" / "ci-logs" / "protos-suite.log"
        original = log.read_text(encoding="utf-8")
        log.write_text("0 passed, 0 failed\n", encoding="utf-8")
        self.assertEqual(1, run(counts))
        log.write_text(original, encoding="utf-8")
        missing = directory / "protos" / "protos-evidence-suite-1-6"
        missing.rename(directory / "removed-sixth")
        self.assertEqual(1, run(counts))
        self.assertEqual("missing Protos shard result", json.loads(output.read_text())["reason"])

    def test_scoped_cli_rejects_scalar_requirements_document(self):
        from unittest.mock import patch
        requirements, plans, results = self.scoped_fixture("all")
        legacy = dict(requirements, shardCount=4)
        del legacy["shardCounts"]
        directory = self.write_scoped_artifacts(legacy, plans, results)
        output, summary = directory / "aggregate.json", directory / "summary.md"
        argv = ["aggregate", *self.interop_cli(), "--plan", str(directory / "plan.json"), "--results", str(directory / "java"),
                "--dependencies", json.dumps(self.dependencies), "--revision", self.rev,
                "--requirements", str(directory / "requirements.json"),
                "--protos-plan", str(directory / "protos-plans"),
                "--protos-results", str(directory / "protos"),
                "--protos-core-shard-count", "2", "--protos-libraries-shard-count", "6",
                "--protos-library-shard-count", "4",
                "--output", str(output), "--summary", str(summary)]
        with patch.object(sys, "argv", argv):
            self.assertEqual(1, gate.main())
        self.assertIn("obsolete scalar shard count", json.loads(output.read_text())["reason"])

    def test_pull_request_rejects_valid_narrow_evidence(self):
        for libraries in ("none", ["toml"]):
            requirements, plans, results = self.scoped_fixture(libraries)
            self.accept_scoped(requirements, plans, results)
            with self.subTest(libraries=libraries), \
                    self.assertRaisesRegex(ValueError, "pull request requires exhaustive validation"):
                self.accept_scoped(requirements, plans, results, require_exhaustive=True)

    def test_pull_request_accepts_only_complete_full_evidence(self):
        requirements, plans, results = self.scoped_fixture("all")
        accepted = self.accept_scoped(requirements, plans, results, require_exhaustive=True)
        self.assertTrue(accepted["exhaustive"])
        with self.assertRaises((ValueError, KeyError)):
            self.accept_scoped(requirements, plans[:1],
                               [r for r in results if r["scope"] == plans[0]["scope"]],
                               require_exhaustive=True)
        for libraries in ("none", ["toml"]):
            with self.subTest(libraries=libraries), self.assertRaises(ValueError):
                self.accept_scoped(dict(requirements, library_validation=libraries), plans, results,
                                   require_exhaustive=True)

    def test_required_repository_scope_profiles(self):
        for libraries in ("none", ["toml"], ["http", "toml"], "all"):
            requirements, plans, results = self.scoped_fixture(libraries)
            accepted = self.accept_scoped(requirements, plans, results)
            self.assertEqual(accepted["exhaustive"], libraries == "all")
            self.assertEqual(accepted["requiredScopes"], requirements["scopes"])
            if libraries != "all":
                self.assertEqual("NOT SELECTED", accepted["unselectedLibraries"])

    def test_missing_failed_and_incorrect_scoped_evidence(self):
        requirements, plans, results = self.scoped_fixture(["toml"])
        for bad_plans, bad_results in ((plans[:1], results), (plans, results[:-1]),
                                      (plans + plans[:1], results), (plans, results + results[:1])):
            with self.assertRaises((ValueError, KeyError)):
                self.accept_scoped(requirements, bad_plans, bad_results)
        for patch in (dict(scope="library:uri"), dict(revision="b" * 40), dict(exitStatus=1),
                      dict(planDigest="0" * 64), dict(status="fail")):
            altered = copy.deepcopy(results)
            altered[-1].update(patch)
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                self.accept_scoped(requirements, plans, altered)
        for lane in ("compilerability", "protos-foreign", "native-image", "java-serial"):
            original = self.dependencies[lane]
            self.dependencies[lane] = dict(result="skipped")
            with self.assertRaises(ValueError):
                self.accept_scoped(requirements, plans, results)
            self.dependencies[lane] = original

    def test_requirements_cannot_change_revision_or_claim_exhaustive(self):
        requirements, plans, results = self.scoped_fixture("none")
        for patch in (dict(revision="b" * 40), dict(validation_impact="FULL"),
                      dict(scopes=["core", "libraries"]), dict(shardCount=3)):
            bad = dict(requirements, **patch)
            with self.assertRaises(ValueError):
                self.accept_scoped(bad, plans, results)

    def test_interoperability_required_scoped_and_unscoped(self):
        scoped = self.scoped_fixture(["toml"])
        for accept in (self.accept, lambda: self.accept_scoped(*scoped)):
            for profile in ("jvm", "native"):
                lane = "interoperability-" + profile

                for status in ("failure", "cancelled", "skipped"):
                    self.dependencies[lane]["result"] = status
                    with self.subTest(profile=profile, status=status):
                        with self.assertRaises(ValueError):
                            accept()

                self.dependencies[lane]["result"] = "success"
                original = self.dependencies.pop(lane)
                try:
                    with self.assertRaises(ValueError):
                        accept()
                finally:
                    self.dependencies[lane] = original

                path = self.interop_path / profile / "result.json"
                saved = path.with_suffix(".saved")
                path.rename(saved)
                try:
                    with self.assertRaises(ValueError):
                        accept()
                finally:
                    saved.rename(path)

    def test_interoperability_output_contract(self):
        original = copy.deepcopy(self.dependencies)
        consumer_keys = ("artifact_id", "consumer_attempt", "result_sha256")
        producer_keys = (
            "interop_artifact_id", "interop_manifest_sha256",
            "interop_producer_attempt",
        )

        for lane, keys in (
                ("interoperability-jvm", consumer_keys),
                ("interoperability-native", consumer_keys),
                ("prepare", producer_keys),
                ("native-image", producer_keys)):
            for key in keys:
                self.dependencies = copy.deepcopy(original)
                del self.dependencies[lane]["outputs"][key]
                with self.subTest(lane=lane, key=key), self.assertRaises(ValueError):
                    self.accept()

            self.dependencies = copy.deepcopy(original)
            del self.dependencies[lane]["outputs"]
            with self.subTest(lane=lane), self.assertRaises(ValueError):
                self.accept()

        for profile in ("jvm", "native"):
            self.dependencies = copy.deepcopy(original)
            self.dependencies["interoperability-" + profile]["outputs"]["result_sha256"] = "0" * 64
            with self.subTest(profile=profile), self.assertRaisesRegex(ValueError, "hash mismatch"):
                self.accept()

        self.dependencies = original

    def write_interop_result(self, profile, data):
        path = self.interop_path / profile / "result.json"
        path.write_bytes(data)
        self.dependencies["interoperability-" + profile]["outputs"]["result_sha256"] = gate.interop.sha256(path)

    def test_interoperability_profiles_tampering_and_malformed_evidence(self):
        originals = {
            profile: (self.interop_path / profile / "result.json").read_bytes()
            for profile in ("jvm", "native")
        }
        scoped = self.scoped_fixture(["toml"])

        for profile in ("jvm", "native"):
            other = "native" if profile == "jvm" else "jvm"
            original = originals[profile]

            for change in (
                    dict(result=None),
                    dict(status="FAIL"),
                    dict(profile=other),
                    dict(producer=gate.interop.decode(originals[other])["producer"]),
                    dict(result=gate.interop.decode(originals[other])["result"])):
                document = gate.interop.decode(original)
                document.update(change)
                self.write_interop_result(profile, gate.interop.canonical(document))
                for accept in (self.accept, lambda: self.accept_scoped(*scoped)):
                    with self.subTest(profile=profile, change=change):
                        with self.assertRaises(ValueError):
                            accept()

            self.write_interop_result(profile, originals[other])
            with self.assertRaises(ValueError):
                self.accept()

            self.write_interop_result(profile, b'{"schema":NaN}')
            with self.assertRaises(ValueError):
                self.accept()

            self.write_interop_result(profile, original)

        for lane in ("prepare", "native-image"):
            outputs = self.dependencies[lane]["outputs"]
            original = outputs["interop_artifact_id"]
            outputs["interop_artifact_id"] = "999"
            with self.subTest(lane=lane), self.assertRaisesRegex(ValueError, "artifact ID"):
                self.accept()
            outputs["interop_artifact_id"] = original

        self.assertEqual("pass", self.accept()["status"])

    def test_duplicate_artifact_ids_and_extra_evidence_rejected(self):
        original = copy.deepcopy(self.dependencies)
        for lane, key, identity in (
                ("interoperability-native", "artifact_id", "103"),
                ("interoperability-jvm", "artifact_id", "101"),
                ("native-image", "interop_artifact_id", "101")):
            self.dependencies = copy.deepcopy(original)
            self.dependencies[lane]["outputs"][key] = identity
            with self.subTest(lane=lane, identity=identity), self.assertRaisesRegex(
                    ValueError, "duplicated interoperability artifact identity"):
                self.accept()

        self.dependencies = original
        unexpected = self.interop_path / "duplicate/result.json"
        unexpected.parent.mkdir()
        unexpected.write_bytes((self.interop_path / "jvm/result.json").read_bytes())
        with self.assertRaisesRegex(ValueError, "unexpected interoperability evidence"):
            self.accept()

    def foreign_result_path(self, partition):
        return self.foreign_path / (
            f"foreign-evidence-{partition}-{self.rev}-123"
        ) / "result.json"

    def test_foreign_complete_coverage_scoped_and_unscoped(self):
        scoped = self.scoped_fixture(["toml"])

        for accepted in (
                self.accept(), self.accept_scoped(*scoped)):
            result = accepted["foreignProvider"]

            self.assertEqual("PASS", result["status"])
            self.assertEqual(9, result["partitionCount"])
            self.assertEqual(136 + len(gate.interop.foreign_runner.I211_KEYS) + len(gate.interop.foreign_runner.I214_KEYS) + 1 + len(gate.interop.foreign_runner.I213_COLOR_KEYS) + len(gate.interop.foreign_runner.I216_CURSOR_KEYS), result["plannedCaseCount"])
            self.assertEqual(135 + len(gate.interop.foreign_runner.I211_KEYS) + len(gate.interop.foreign_runner.I214_KEYS) + 1 + len(gate.interop.foreign_runner.I213_COLOR_KEYS) + len(gate.interop.foreign_runner.I216_CURSOR_KEYS), result["passedCaseCount"])
            self.assertEqual(1, result["unsupportedCaseCount"])

            self.assertEqual(
                set(gate.interop.foreign_runner.RESULT_KEYS),
                set(result["results"]),
            )

            self.assertEqual(
                accepted["interoperability"]["jvm"]["producer"],
                result["producer"],
            )

            text = gate.summary(accepted, self.dependencies)
            self.assertIn(f"Foreign-provider: {136 + len(gate.interop.foreign_runner.I211_KEYS) + len(gate.interop.foreign_runner.I214_KEYS) + 1 + len(gate.interop.foreign_runner.I213_COLOR_KEYS) + len(gate.interop.foreign_runner.I216_CURSOR_KEYS)} planned", text)

    def test_foreign_missing_and_extra_partitions_are_rejected(self):
        scoped = self.scoped_fixture(["toml"])
        path = self.foreign_result_path("ffi")

        saved = self.foreign_path.parent / "saved-foreign"
        path.parent.rename(saved)

        try:
            for accept in (
                    self.accept,
                    lambda: self.accept_scoped(*scoped)):
                with self.assertRaises(ValueError):
                    accept()
        finally:
            saved.rename(path.parent)

        extra = self.foreign_path / "duplicate"
        extra.mkdir()
        (extra / "result.json").write_bytes(path.read_bytes())

        try:
            with self.assertRaises(ValueError):
                self.accept()
        finally:
            (extra / "result.json").unlink()
            extra.rmdir()

        self.assertEqual("pass", self.accept()["status"])

    def test_foreign_invalid_case_evidence_is_rejected(self):
        path = self.foreign_result_path("providers-cli")
        original = path.read_bytes()
        scoped = self.scoped_fixture(["toml"])

        mutations = (
            lambda d: d["result"]["cases"].pop(),
            lambda d: d["result"]["cases"].append(
                copy.deepcopy(d["result"]["cases"][0])),
            lambda d: d["result"]["cases"][0].update(id="wrong:1"),
            lambda d: d["result"]["cases"][0].update(status="FAIL"),
            lambda d: d["result"]["cases"][0].update(
                status="UNSUPPORTED", executed=False),
            lambda d: d["result"]["cases"][0].update(executed=False),
            lambda d: d["result"]["cases"][0].update(executed=1),
            lambda d: d["result"]["setup"].pop("EXTERNAL_JAR_COMPILE"),
            lambda d: d["result"]["setup"].update(
                EXTERNAL_JAR_COMPILE="FAIL"),
            lambda d: d["result"].update(partition="ffi"),
            lambda d: d["result"].update(archiveSha256="0" * 64),
            lambda d: d["result"].update(providerSha256="0" * 64),
            lambda d: d["producer"].update(artifactId=999),
            lambda d: d["producer"].update(manifestSha256="0" * 64),
            lambda d: d["producer"]["manifest"].update(
                producerAttempt=2),
            lambda d: d.update(revision="b" * 40),
            lambda d: d.update(runId=124),
            lambda d: d.update(consumerAttempt=2),
            lambda d: d.update(status="FAIL"),
        )

        try:
            for index, mutate in enumerate(mutations):
                document = gate.interop.decode(original)
                mutate(document)
                path.write_bytes(gate.interop.canonical(document))

                for accept in (
                        self.accept,
                        lambda: self.accept_scoped(*scoped)):
                    with self.subTest(mutation=index):
                        with self.assertRaises(ValueError):
                            accept()

            for malformed in (
                    b'{"schema":NaN}',
                    b'{"schema":"x","schema":"y"}',
                    original + b" "):
                path.write_bytes(malformed)
                with self.assertRaises(ValueError):
                    self.accept()
        finally:
            path.write_bytes(original)

        self.assertEqual("pass", self.accept()["status"])

    def test_foreign_transport_identity_differs_from_validated_revision(self):
        transport = "b" * 40

        def accept(candidate):
            return gate.foreign_coverage(
                self.dependencies, self.rev, self.foreign_path,
                123, 2, event_candidate=candidate)

        with self.assertRaises(ValueError):
            accept(transport)

        for partition in gate.interop.foreign_runner.FOREIGN_PARTITIONS:
            original = self.foreign_result_path(partition).parent
            destination = self.foreign_path / (
                f"foreign-evidence-{partition}-{transport}-123")
            original.rename(destination)

        accepted = accept(transport)
        self.assertEqual("PASS", accepted["status"])
        self.assertEqual(9, accepted["partitionCount"])

        for wrong in (self.rev, "c" * 40, "invalid"):
            with self.subTest(candidate=wrong), self.assertRaises(ValueError):
                accept(wrong)

        path = self.foreign_path / (
            f"foreign-evidence-ffi-{transport}-123") / "result.json"

        original = path.read_bytes()
        document = gate.interop.decode(original)
        document["revision"] = transport
        path.write_bytes(gate.interop.canonical(document))

        with self.assertRaises(ValueError):
            accept(transport)

        path.write_bytes(original)
        self.assertEqual("PASS", accept(transport)["status"])

    def test_foreign_partial_retry_accepts_same_producer_only(self):
        self.aggregate_attempt = 3

        path = self.foreign_result_path("tui-control")
        document = gate.interop.read_json(path)

        document["consumerAttempt"] = 3
        path.write_bytes(gate.interop.canonical(document))

        accepted = self.accept()["foreignProvider"]

        attempts = {
            item["partition"]: item["consumerAttempt"]
            for item in accepted["partitions"]
        }

        self.assertEqual(3, attempts["tui-control"])
        self.assertEqual(
            {1},
            {
                value for key, value in attempts.items()
                if key != "tui-control"
            },
        )

        # A self-consistent manifest for another producer is still invalid.
        document["producer"]["manifest"]["producerAttempt"] = 2
        document["producer"]["manifestSha256"] = (
            gate.interop.document_hash(
                document["producer"]["manifest"])
        )

        path.write_bytes(gate.interop.canonical(document))

        with self.assertRaises(ValueError):
            self.accept()

    def test_foreign_optional_compositor_pass_is_accepted(self):
        path = self.foreign_result_path("clipboard")
        document = gate.interop.read_json(path)

        for case in document["result"]["cases"]:
            if case["key"] == "I205_CLIPBOARD_COMPOSITOR":
                case.update(status="PASS", executed=True)

        path.write_bytes(gate.interop.canonical(document))

        result = self.accept()["foreignProvider"]

        self.assertEqual(136 + len(gate.interop.foreign_runner.I211_KEYS) + len(gate.interop.foreign_runner.I214_KEYS) + 1 + len(gate.interop.foreign_runner.I213_COLOR_KEYS) + len(gate.interop.foreign_runner.I216_CURSOR_KEYS), result["passedCaseCount"])
        self.assertEqual(0, result["unsupportedCaseCount"])

    def test_foreign_failed_lane_never_accepts_previous_evidence(self):
        for status in ("failure", "cancelled", "skipped"):
            self.dependencies["protos-foreign"]["result"] = status

            with self.subTest(status=status), self.assertRaises(ValueError):
                self.accept()

        self.dependencies["protos-foreign"]["result"] = "success"
        self.assertEqual("pass", self.accept()["status"])

    def test_native_regressions_is_an_independent_mandatory_lane(self):
        for status in ("failure", "cancelled", "skipped"):
            self.dependencies["native-regressions"]["result"] = status

            with self.subTest(status=status), self.assertRaises(ValueError):
                self.accept()

        self.dependencies["native-regressions"]["result"] = "success"
        self.assertEqual("pass", self.accept()["status"])


    def test_mixed_attempts_and_both_summary_paths(self):
        self.interop_path = aggregate_fixture(
            Path(self.temporary.name), self.dependencies,
            jvm_attempt=2, native_attempt=1,
            jvm_consumer_attempt=3, native_consumer_attempt=1,
        )
        self.aggregate_attempt = 4

        for accepted in (self.accept(), self.accept_scoped(*self.scoped_fixture(["toml"]))):
            text = gate.summary(accepted, self.dependencies)
            self.assertIn("Interoperability JVM: PASS", text)
            self.assertIn("Interoperability NATIVE: PASS", text)
            self.assertIn("Producer attempt: 2. Consumer attempt: 3.", text)
            self.assertIn("Producer attempt: 1. Consumer attempt: 1.", text)
            self.assertEqual(3, accepted["interoperability"]["jvm"]["consumerAttempt"])
            self.assertEqual(1, accepted["interoperability"]["native"]["consumerAttempt"])

    def test_independent_attempt_order_is_mandatory(self):
        for attempts in (
                dict(jvm_attempt=2, jvm_consumer_attempt=1),
                dict(native_attempt=2, native_consumer_attempt=1),
                dict(jvm_consumer_attempt=5),
                dict(native_consumer_attempt=5)):
            self.interop_path = aggregate_fixture(
                Path(self.temporary.name), self.dependencies, **attempts)
            self.aggregate_attempt = 4
            with self.subTest(attempts=attempts), self.assertRaises(ValueError):
                self.accept()



class IntegrationIdentityTests(unittest.TestCase):
    """GITHUB034: passing evidence names the exact validated Git identities.

    A pull request FULL run validates the never-published prospective commit
    of its exact base and substantive head; the GitHub event candidate is
    recorded separately and never confused with it.
    """

    def setUp(self):
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from test_merge_metadata import Repository
        import finalize
        self.finalize = finalize
        self.repo = Repository(self)
        self.base = self.repo.base
        self.head = self.repo.substantive()
        self.candidate = self.repo.candidate(self.base, self.head)
        _, self.validated, self.tree = finalize.prospective_commit(self.repo.root, self.base, self.head)
        self.repo.checkout(self.validated)
        self.pull = {"number": "1510", "base": self.base, "head": self.head}
        self.result = {"status": "pass", "validationProfile": "FULL"}

    def identity(self, event="pull_request", rev=None, pull="default", run_id=5, attempt=2,
                 candidate=None, classification=None):
        pull = self.pull if pull == "default" else pull
        return gate.integration_identity(self.result, event, rev or self.validated,
                                         run_id, attempt, pull, root=self.repo.root,
                                         event_candidate=candidate or self.candidate,
                                         classification=classification)

    def test_pull_request_identity_is_the_prospective_commit(self):
        identity = self.identity()
        self.assertEqual("protos.ci.integration-identity/v2", identity["schema"])
        self.assertEqual("prospective", identity["mode"])
        self.assertEqual("guillermomolina/protos", identity["repository"])
        self.assertEqual((5, 2), (identity["runId"], identity["runAttempt"]))
        self.assertEqual(self.validated, identity["validatedCommit"])
        self.assertNotEqual(self.candidate, identity["validatedCommit"])
        self.assertEqual(self.tree, identity["validatedTree"])
        self.assertEqual([self.head], identity["validatedParents"])
        self.assertEqual({"commit": self.candidate,
                          "tree": self.repo.git("rev-parse", self.head + "^{tree}"),
                          "parents": [self.base, self.head]}, identity["eventCandidate"])
        self.assertEqual({"number": 1510, "base": self.base, "head": self.head},
                         identity["pullRequest"])
        self.assertEqual("0.4.289-SNAPSHOT", identity["implementationVersion"])
        self.assertEqual(("FULL", "pass"), (identity["validationProfile"], identity["verdict"]))

    def test_propagated_classification_must_match(self):
        classified = self.finalize.classify(self.repo.root, "pull_request", self.base,
                                            self.head, self.candidate)
        encoded = self.finalize.encode_identity(classified)
        self.assertEqual(self.validated, self.identity(classification=encoded)["validatedCommit"])
        forged = self.finalize.encode_identity(dict(classified, validatedTree=self.base))
        with self.assertRaises((ValueError, RuntimeError)):
            self.identity(classification=forged)

    def test_rejected_pull_request_identities(self):
        finalized = self.repo.finalize(self.base, self.head)
        self.repo.checkout(self.validated)
        cases = [
            ("environment revision only", dict(rev=self.candidate)),
            ("base", dict(pull=dict(self.pull, base=self.head))),
            ("head", dict(pull=dict(self.pull, head=self.base))),
            ("pr", dict(pull=dict(self.pull, number="x"))),
            ("missing pr", dict(pull=None)),
            ("event candidate", dict(candidate=self.head)),
            ("finalized head", dict(pull=dict(self.pull, head=finalized),
                                    candidate=self.repo.candidate(self.base, finalized))),
        ]
        for label, arguments in cases:
            with self.subTest(label=label), self.assertRaises((ValueError, RuntimeError)):
                self.identity(**arguments)
        # The checkout, not the declared revision, decides the evidence.
        self.repo.checkout(self.candidate)
        with self.assertRaises((ValueError, RuntimeError)):
            self.identity()

    def test_manual_and_scheduled_runs_keep_actual_revision(self):
        self.repo.checkout(self.head)
        for event in ("workflow_dispatch", "schedule"):
            identity = self.identity(event, rev=self.head, pull=None, candidate=self.head)
            self.assertIsNone(identity["pullRequest"])
            self.assertEqual("revision", identity["mode"])
            self.assertIsNone(identity["eventCandidate"])
            self.assertEqual(self.head, identity["validatedCommit"])
            self.assertEqual("FULL", identity["validationProfile"])
        with self.assertRaises(ValueError):
            self.identity("workflow_dispatch", rev=self.head, candidate=self.head)
        self.result["validationProfile"] = "SELECTIVE"
        self.assertEqual("SELECTIVE", self.identity("schedule", rev=self.head, pull=None,
                                                    candidate=self.head)["validationProfile"])

    def test_repository_must_be_canonical(self):
        with patch.dict("os.environ", {"GITHUB_REPOSITORY": "someone/protos"}), \
                self.assertRaises(ValueError):
            self.identity()


if __name__ == "__main__":
    unittest.main()
