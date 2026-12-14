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

"""Fail-closed distributed CI evidence acceptance; never executes tests."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from ci_java_test_shards import check_plan, require, revision, write_json, RESULT_SCHEMA
import ci_protos_test_shards as protos_shards
from ci_interop import artifacts as interop

LANES = ("prepare", "compilerability", "java-parallel", "java-serial",
         "protos-plan", "protos-suite", "protos-foreign", "native-image",
         "native-regressions", "interoperability-jvm", "interoperability-native")


def check_dependencies(dependencies):
    require(isinstance(dependencies, dict), "malformed dependency evidence")
    require(set(dependencies) == set(LANES), "missing or unexpected workflow dependencies")
    require(all(isinstance(dependencies[name], dict) and dependencies[name].get("result") == "success" for name in LANES),
            "failed, cancelled, skipped or missing dependency result")


def producer_identity(dependencies, producer_lane):
    outputs = dependencies[producer_lane].get("outputs")

    require(
        isinstance(outputs, dict),
        "missing interoperability producer outputs",
    )

    return (
        interop.identifier(outputs.get("interop_artifact_id")),
        interop.hex_value(outputs.get("interop_manifest_sha256"), 64),
        interop.identifier(outputs.get("interop_producer_attempt")),
    )


def interoperability(dependencies, rev, directory, run_id, attempt):
    directory = Path(directory)
    expected_paths = {
        directory / profile / "result.json"
        for profile in interop.PRODUCERS
    }
    observed_paths = set(directory.rglob("result.json"))
    require(observed_paths == expected_paths,
            "missing or unexpected interoperability evidence files")

    image_id = interop.locked_image()["imageId"]
    evidence = {}
    artifact_ids = set()

    for profile, producer_lane in interop.PRODUCERS.items():
        producer = producer_identity(dependencies, producer_lane)

        consumer_lane = "interoperability-" + profile
        outputs = dependencies[consumer_lane].get("outputs")
        require(isinstance(outputs, dict),
                "missing interoperability consumer outputs")

        artifact_id = interop.identifier(outputs.get("artifact_id"))
        consumer_attempt = interop.identifier(outputs.get("consumer_attempt"))
        result_hash = interop.hex_value(outputs.get("result_sha256"), 64)

        for identity in (producer[0], artifact_id):
            require(identity not in artifact_ids,
                    "duplicated interoperability artifact identity")
            artifact_ids.add(identity)

        document = interop.verify_result_file(
            directory / profile / "result.json",
            result_hash,
            revision=rev,
            run_id=run_id,
            aggregate_attempt=attempt,
            profile=profile,
            producer=producer,
            consumer_attempt=consumer_attempt,
            image_id=image_id,
        )

        evidence[profile] = dict(
            environment=document["environment"],
            result=document["result"],
            producer=document["producer"],
            consumerAttempt=consumer_attempt,
            artifactId=artifact_id,
            resultSha256=result_hash,
        )

    return evidence


def foreign_coverage(dependencies, rev, directory, run_id, attempt, *, event_candidate=None):
    """Accept complete foreign-provider evidence for one exact JVM producer."""
    foreign = interop.foreign_runner
    directory = Path(directory)

    interop.hex_value(rev, 40)
    interop.positive(run_id)
    interop.positive(attempt)

    producer = producer_identity(dependencies, interop.PRODUCERS["jvm"])

    require(
        directory.is_dir() and not directory.is_symlink(),
        "missing or invalid foreign evidence directory",
    )

    transport_revision = interop.hex_value(
        rev if event_candidate is None else event_candidate, 40)
    expected_names = {
        partition: f"foreign-evidence-{partition}-{transport_revision}-{run_id}"
        for partition in foreign.FOREIGN_PARTITIONS
    }

    require(
        bool(expected_names),
        "empty foreign partition inventory",
    )

    require(
        {entry.name for entry in directory.iterdir()}
        == set(expected_names.values()),
        "missing, duplicate or unexpected foreign partition artifacts",
    )

    statuses = {
        foreign.PASS: 0,
        foreign.UNSUPPORTED: 1,
        foreign.FAIL: 2,
    }

    results = {}
    case_ids = set()
    partitions = []
    common_producer = None

    def record(key, status):
        require(
            key in foreign.RESULT_KEYS and status in statuses,
            "unknown foreign result key or status",
        )

        previous = results.get(key)

        if previous is None or statuses[status] > statuses[previous]:
            results[key] = status

    for partition, name in expected_names.items():
        artifact = directory / name

        require(
            artifact.is_dir() and not artifact.is_symlink(),
            "invalid foreign partition artifact directory",
        )

        require(
            {entry.name for entry in artifact.iterdir()} == {"result.json"},
            "unexpected or missing foreign partition evidence files",
        )

        document = interop.verify_foreign_partition_file(
            artifact / "result.json",
            revision=rev,
            run_id=run_id,
            aggregate_attempt=attempt,
            partition=partition,
            producer=producer,
        )

        if common_producer is None:
            common_producer = document["producer"]
        else:
            require(
                document["producer"] == common_producer,
                "incompatible foreign partition producers",
            )

        result = document["result"]

        for key, status in result["setup"].items():
            record(key, status)

        for case in result["cases"]:
            identity = case["id"]

            require(
                identity not in case_ids,
                "duplicate foreign case identity: " + identity,
            )

            case_ids.add(identity)
            record(case["key"], case["status"])

        cases = result["cases"]

        partitions.append({
            "partition": partition,
            "consumerAttempt": document["consumerAttempt"],
            "resultSha256": interop.document_hash(document),
            "plannedCaseCount": len(cases),
            "passedCaseCount": sum(
                case["executed"] and case["status"] == foreign.PASS
                for case in cases
            ),
            "unsupportedCaseCount": sum(
                case["status"] == foreign.UNSUPPORTED
                for case in cases
            ),
        })

    expected_case_ids = {
        f"{key}:{ordinal}"
        for partition in foreign.FOREIGN_PARTITIONS
        for key, ordinal in foreign.expected_partition_cases(partition)
    }

    expected_case_count = sum(
        len(keys) for keys in foreign.FOREIGN_PARTITIONS.values()
    )

    require(
        len(expected_case_ids) == expected_case_count,
        "duplicate case identity in authoritative foreign inventory",
    )

    require(
        case_ids == expected_case_ids,
        "incomplete foreign case coverage",
    )

    require(
        set(results) == set(foreign.RESULT_KEYS),
        "incomplete foreign result-key coverage",
    )

    require(
        all(status != foreign.FAIL for status in results.values()),
        "foreign-provider result failed",
    )

    require(
        all(
            status == foreign.PASS or key == foreign.OPTIONAL_COMPOSITOR
            for key, status in results.items()
        ),
        "unexpected unsupported foreign result",
    )

    require(
        all(
            results.get(key) == foreign.PASS
            for key in foreign.REQUIRED_CI_RESULTS
        ),
        "required foreign-provider result is not PASS",
    )

    planned = sum(item["plannedCaseCount"] for item in partitions)
    passed = sum(item["passedCaseCount"] for item in partitions)
    unsupported = sum(item["unsupportedCaseCount"] for item in partitions)

    require(
        planned == expected_case_count and passed + unsupported == planned,
        "foreign completion quantity mismatch",
    )

    return {
        "status": foreign.PASS,
        "producer": common_producer,
        "partitionCount": len(partitions),
        "plannedCaseCount": planned,
        "passedCaseCount": passed,
        "unsupportedCaseCount": unsupported,
        "results": results,
        "partitions": partitions,
    }


def aggregate(plan, results, dependencies, rev, protos_plan, protos_results, protos_shard_count,
              *, interop_results, foreign_results, run_id, attempt, event_candidate=None):
    """Java and Protos evidence are accepted independently and reported separately."""
    check_dependencies(dependencies)
    java = java_coverage(plan, results, rev)
    protos = protos_shards.check_results(protos_plan, protos_results, rev, protos_shard_count)
    return dict(java, dependencies={n: dependencies[n]["result"] for n in LANES}, protos=protos,
                interoperability=interoperability(dependencies, rev, interop_results, run_id, attempt),
                foreignProvider=foreign_coverage(
                    dependencies, rev, foreign_results, run_id, attempt,
                    event_candidate=event_candidate))


def scoped_aggregate(plan, results, dependencies, rev, requirements, protos_plans,
                     protos_results, configured_counts, require_exhaustive=False,
                     *, interop_results, foreign_results, run_id, attempt, event_candidate=None):
    """Accept exactly the scopes selected for this immutable candidate.

    configured_counts is the independently configured (core, libraries,
    library) shard-count triple (GITHUB029); the requirements document must
    agree with it exactly rather than being trusted on its own.
    """
    check_dependencies(dependencies)
    protos_shards.impact.validate_requirements(requirements)
    if require_exhaustive:
        require(requirements["validation_impact"] == "FULL", "pull request requires exhaustive validation")
    require(requirements.get("revision") == rev, "validation requirements revision mismatch")
    require(isinstance(configured_counts, (tuple, list)) and len(configured_counts) == 3,
            "missing configured Protos shard counts")
    expected_counts = protos_shards.impact.scope_shard_counts(requirements, *configured_counts)
    require("shardCount" not in requirements, "obsolete scalar shard count in scoped requirements")
    counts = requirements.get("shardCounts")
    require(isinstance(counts, dict), "missing requirements shard counts")
    require(set(counts) == set(expected_counts), "requirements shard count scopes mismatch")
    require(all(type(value) is int and value > 0 for value in counts.values()),
            "invalid requirements shard count")
    require(counts == expected_counts, "requirements shard count mismatch")
    scopes = protos_shards.impact.required_scopes(requirements)
    require(requirements.get("scopes") == scopes, "contradictory required scopes")
    require(isinstance(protos_plans, list), "malformed scoped plans")
    by_scope = {}
    for item in protos_plans:
        scope = protos_shards.repository_scope(item["scope"])
        require(scope in scopes and scope not in by_scope, "unexpected or duplicate Protos scope")
        by_scope[scope] = item
    require(set(by_scope) == set(scopes), "missing required library or core plan")
    for item in protos_results:
        require(item.get("scope") in scopes, "unexpected Protos result scope")
    assigned_refs = set()
    for scope in scopes:
        refs = set(by_scope[scope]["cases"])
        require(not assigned_refs.intersection(refs), "overlapping CaseRefs across repository scopes")
        assigned_refs.update(refs)
    coverage = [protos_shards.check_results(by_scope[scope],
                [r for r in protos_results if r["scope"] == scope], rev, expected_counts[scope])
                for scope in scopes]
    result = java_coverage(plan, results, rev)
    result.update(schema="protos.ci.validation-result/v2",
                  dependencies={n: dependencies[n]["result"] for n in LANES},
                  validationProfile=requirements["validation_impact"], requiredScopes=scopes,
                  exhaustive=requirements["validation_impact"] == "FULL",
                  unselectedLibraries="NOT SELECTED" if requirements["library_validation"] != "all" else "none",
                  protosScopes=coverage)
    result["interoperability"] = interoperability(dependencies, rev, interop_results, run_id, attempt)
    result["foreignProvider"] = foreign_coverage(
        dependencies, rev, foreign_results, run_id, attempt,
        event_candidate=event_candidate)
    return result


def java_coverage(plan, results, rev):
    check_plan(plan)
    require(plan["revision"] == rev, "revision mismatch")
    expected = {("parallel", s["index"]): s["classes"] for s in plan["shards"]}
    expected[("serial", 1)] = plan["serialInventory"]
    seen, assigned_union, observed_union = set(), set(), set()
    totals = dict(testCount=0, failureCount=0, errorCount=0, skippedCount=0)
    for result in results:
        require(isinstance(result, dict) and result.get("schema") == RESULT_SCHEMA, "malformed evidence")
        require(isinstance(result["lane"], str) and type(result["shardIndex"]) is int,
                "malformed lane identity")
        key = (result["lane"], result["shardIndex"])
        require(key in expected and key not in seen, "unexpected or duplicate Java result")
        seen.add(key)
        require(result["revision"] == rev and result["planDigest"] == plan["digest"], "evidence identity mismatch")
        require(result["assignedClasses"] == expected[key], "assignment mismatch")
        assigned = set(expected[key])
        require(not assigned_union.intersection(assigned), "overlapping assignments")
        assigned_union.update(assigned)
        require(result["status"] == "pass" and type(result["mavenExitCode"]) is int
                and result["mavenExitCode"] == 0, "failed Java invocation")
        require(result["unresolvedCandidates"] == [], "unresolved execution coverage")
        reported = result["reportedCandidates"]
        require(reported == sorted(assigned), "incomplete execution evidence")
        observed = result["observedClasses"]
        require(isinstance(observed, list) and observed == sorted(set(observed)), "invalid observed classes")
        owners = set()
        for cls in observed:
            require(isinstance(cls, str) and cls.split("$", 1)[0] in assigned, "unexpected observed class")
            owners.add(cls.split("$", 1)[0])
        candidate_counts = result["candidateCounts"]
        require(isinstance(candidate_counts, dict) and set(candidate_counts) == assigned,
                "missing candidate execution evidence")
        for candidate, counts in candidate_counts.items():
            require(isinstance(counts, dict) and set(counts) == {"executed", "skipped"},
                    "malformed candidate evidence")
            require(all(type(v) is int and v >= 0 for v in counts.values()), "invalid candidate counts")
            require(counts["executed"] + counts["skipped"] > 0, "unreconciled candidate")
            require((counts["executed"] > 0) == (candidate in owners), "false observed execution claim")
        require(sum(c["executed"] for c in candidate_counts.values()) == result["testCount"]
                and sum(c["skipped"] for c in candidate_counts.values()) == result["skippedCount"],
                "candidate totals mismatch")
        observed_union.update(owners)
        for name in totals:
            value = result[name]
            require(type(value) is int and value >= 0, "invalid execution counts")
            totals[name] += value
        require(result["testCount"] > 0 and result["failureCount"] == 0 and result["errorCount"] == 0,
                "failed or empty Java execution")
        require(len(observed) <= result["testCount"], "inconsistent execution count")
        # Missing execution is explained only by actual Surefire skipped testcases.
        require(len(assigned - owners) <= result["skippedCount"], "false execution coverage claim")
    require(seen == set(expected), "missing Java execution result")
    require(assigned_union == set(plan["candidateInventory"]), "incomplete candidate coverage")
    return dict(schema="protos.ci.validation-result/v1", revision=rev, planDigest=plan["digest"],
                status="pass", assignedCandidateCount=len(assigned_union), observedCandidateCount=len(observed_union),
                unresolvedCandidateCount=0, **totals)


def summary(result, dependencies):
    lines = ["## Distributed CI", "", "| Lane | Status |", "| --- | --- |"]
    for name in LANES:
        dependency = dependencies.get(name)
        status = dependency.get("result", "missing") if isinstance(dependency, dict) else "missing"
        lines.append("| %s | %s |" % (name, status))
    lines += ["", "Acceptance: **%s**" % result["status"]]
    if result["status"] == "pass":

        foreign = result["foreignProvider"]

        lines += [
            "",
            "Foreign-provider: %s planned; %s passed; %s unsupported across %s partitions."
            % (
                foreign["plannedCaseCount"],
                foreign["passedCaseCount"],
                foreign["unsupportedCaseCount"],
                foreign["partitionCount"],
            ),
            "Foreign producer attempt: %s."
            % foreign["producer"]["manifest"]["producerAttempt"],
            "",
            "| Foreign partition | Planned | Passed | Unsupported | Consumer attempt |",
            "| --- | --- | --- | --- | --- |",
        ]

        for item in foreign["partitions"]:
            lines.append(
                "| %s | %s | %s | %s | %s |"
                % (
                    item["partition"],
                    item["plannedCaseCount"],
                    item["passedCaseCount"],
                    item["unsupportedCaseCount"],
                    item["consumerAttempt"],
                )
            )

        lines.append(
            "Foreign evidence covers individual case identities and exact JVM producer identity."
        )

        evidence = result["interoperability"]
        for profile in interop.PRODUCERS:
            item = evidence[profile]
            lines += [
                "",
                "Interoperability %s: PASS (%s)." %
                (profile.upper(), item["environment"]["id"]),
                "Producer attempt: %s. Consumer attempt: %s." %
                (item["producer"]["manifest"]["producerAttempt"],
                 item["consumerAttempt"]),
            ]
        lines += ["", "Java candidates: %s assigned; %s observed executing; 0 unresolved." %
                  (result["assignedCandidateCount"], result["observedCandidateCount"]),
                  "Java executed invocations: %s; skipped: %s; failures: %s; errors: %s." %
                  tuple(result[k] for k in ("testCount", "skippedCount", "failureCount", "errorCount"))]
        if "protosScopes" in result:
            lines += ["", "Validation profile: " + result["validationProfile"],
                      "Exhaustive validation: " + ("PASS" if result["exhaustive"] else "NOT SELECTED"),
                      "Libraries outside selected scope: " + result["unselectedLibraries"]]
            for scope in result["protosScopes"]:
                lines.append("Scope %s: %s planned; %s passed across %s shards." %
                             (scope["scope"], scope["plannedCaseCount"], scope["passedCaseCount"], scope["shardCount"]))
            lines.append("Evidence binds assigned CaseRefs and terminal completion quantities.")
            return "\n".join(lines) + "\n"
        protos = result["protos"]
        lines += ["", "Protos Cases: %s planned across %s shards (%s workers each); %s passed; %s failed." %
                  (protos["plannedCaseCount"], protos["shardCount"], protos["jobs"],
                   protos["passedCaseCount"], protos["failedCaseCount"]),
                  "Protos evidence covers planned CaseRef identity and terminal completion counts.",
                  "", "| Protos shard | Planned | Passed |", "| --- | --- | --- |"]
        lines += ["| %s | %s | %s |" % (s["index"], s["plannedCaseCount"], s["passedCaseCount"])
                  for s in protos["shards"]]
    else:
        lines += ["", result["reason"]]
    return "\n".join(lines) + "\n"


CANONICAL_REPOSITORY = "guillermomolina/protos"
INTEGRATION_SCHEMA = "protos.ci.integration-identity/v2"


def git_object(root, expression):
    result = subprocess.run(["git", "rev-parse", "--verify", expression], cwd=root,
                            capture_output=True, text=True)
    require(result.returncode == 0, "cannot inspect Git object " + expression)
    value = result.stdout.strip()
    require(bool(re.fullmatch(r"[0-9a-f]{40}", value)), "invalid Git object " + expression)
    return value


def commit_parents(root, commit):
    return subprocess.run(["git", "rev-list", "--parents", "-n", "1", commit], cwd=root,
                          capture_output=True, text=True).stdout.split()[1:]


def integration_identity(result, event, rev, run_id, attempt, pull_request, root=Path("."),
                         event_candidate=None, classification=None):
    """Bind a passing result to the actual checked-out validated commit (GITHUB034).

    Commit, tree and parents come from Git object inspection of the actual
    checkout, never from an environment value alone. A PR run must have
    tested the independently reconstructed prospective commit of its exact
    base and substantive head; its GitHub event candidate is recorded
    separately. The classification computed in this job must equal the one
    propagated to every lane. Manual and scheduled runs keep their actual
    revision and claim no PR.
    """
    require(os.environ.get("GITHUB_REPOSITORY", CANONICAL_REPOSITORY) == CANONICAL_REPOSITORY,
            "evidence repository is not canonical")
    commit = git_object(root, "HEAD^{commit}")
    require(not rev or commit == rev.lower(), "checked-out commit differs from the validated revision")
    sys.path.insert(0, str(Path(__file__).resolve().parent / "merge_metadata"))
    import finalize
    candidate = event_candidate or os.environ.get("GITHUB_SHA", commit)
    if event == "pull_request":
        require(pull_request is not None and all(pull_request.values()),
                "pull request evidence requires PR number, base and head")
        number = pull_request["number"]
        require(re.fullmatch(r"[1-9][0-9]*", str(number)) is not None, "invalid PR number")
        classified = finalize.classify(Path(root), event, pull_request["base"],
                                       pull_request["head"], candidate)
        require(classified["mode"] == finalize.PROSPECTIVE,
                "a pull request FULL run must validate a prospective candidate")
        pull = {"number": int(number), "base": pull_request["base"], "head": pull_request["head"]}
        mode = finalize.PROSPECTIVE
        event_identity = {"commit": candidate, "tree": git_object(root, candidate + "^{tree}"),
                          "parents": commit_parents(root, candidate)}
    else:
        require(pull_request is None or not any(pull_request.values()),
                "non-PR evidence must not claim a pull request")
        classified = finalize.classify(Path(root), event, "", "", commit)
        pull, mode, event_identity = None, finalize.REVISION, None
    require(classified["validatedCommit"] == commit,
            "checked-out commit is not the classified validated commit")
    if classification is not None:
        require(json.loads(classification) == classified,
                "propagated classification differs from the independent classification")
    return {
        "schema": INTEGRATION_SCHEMA,
        "repository": CANONICAL_REPOSITORY,
        "event": event,
        "mode": mode,
        "runId": run_id,
        "runAttempt": attempt,
        "pullRequest": pull,
        "eventCandidate": event_identity,
        "validatedCommit": commit,
        "validatedTree": git_object(root, commit + "^{tree}"),
        "validatedParents": commit_parents(root, commit),
        "implementationVersion": classified["version"],
        "validationProfile": result.get("validationProfile", "UNSCOPED"),
        "verdict": result["status"],
    }


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=protos_shards.unique_object)


def read_protos_evidence(plan_path, results_path, rev):
    """Reconcile derived evidence with the retained public output, fail closed.

    upload-artifact preserves the common target/ root for shard evidence, so
    each protos-test-evidence directory has its matching ci-logs sibling.
    """
    plan = read_json(plan_path)
    complete_text = (plan_path.parent / "listing.json").read_text(encoding="utf-8")
    expected_plan = protos_shards.make_plan(complete_text, plan["shardCount"], plan["jobs"], rev, plan["scope"])
    require(plan == expected_plan, "Protos plan disagrees with authoritative listing")
    results = []
    for path in sorted(results_path.rglob("protos-result.json")):
        result = read_json(path)
        require(isinstance(result, dict), "malformed Protos result artifact")
        if result.get("scope") != plan["scope"]:
            continue
        logs = path.parent.parent / "ci-logs"
        status = (logs / "protos-suite.exit").read_text(encoding="utf-8").strip()
        require(bool(re.fullmatch(r"[0-9]+", status)), "invalid recorded exit status")
        expected = protos_shards.shard_result(
            result["shardCount"], result["shardIndex"], result["jobs"],
            (path.parent / "complete-listing.json").read_text(encoding="utf-8"),
            (path.parent / "shard-listing.json").read_text(encoding="utf-8"),
            (logs / "protos-suite.log").read_text(encoding="utf-8"), int(status), rev, result["scope"])
        require(result == expected, "Protos result disagrees with authoritative output")
        results.append(result)
    return plan, results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plan", required=True, type=Path)
    parser.add_argument("--results", required=True, type=Path)
    parser.add_argument("--dependencies", required=True)
    parser.add_argument("--protos-plan", required=True, type=Path)
    parser.add_argument("--protos-results", required=True, type=Path)
    parser.add_argument("--protos-shard-count", type=int,
                        help="legacy unscoped aggregation only")
    parser.add_argument("--protos-core-shard-count", type=int)
    parser.add_argument("--protos-libraries-shard-count", type=int)
    parser.add_argument("--protos-library-shard-count", type=int)
    parser.add_argument("--revision")
    parser.add_argument("--requirements", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--summary", required=True, type=Path)
    parser.add_argument("--event", help="CI triggering event; pull_request requires FULL evidence")
    parser.add_argument("--interop-results", type=Path, required=True)
    parser.add_argument("--foreign-results", type=Path, required=True)
    parser.add_argument("--run-id", type=int)
    parser.add_argument("--attempt", type=int)
    parser.add_argument("--pr-number", default="")
    parser.add_argument("--pr-base", default="")
    parser.add_argument("--pr-head", default="")
    parser.add_argument("--event-candidate", default="")
    parser.add_argument("--classification", default="")
    args = parser.parse_args()
    require_exhaustive = args.event == "pull_request"
    dependencies = {}
    try:
        require(args.requirements or not require_exhaustive,
                "pull request requires exhaustive validation requirements")
        dependencies = json.loads(args.dependencies, object_pairs_hook=protos_shards.unique_object)
        require(isinstance(dependencies, dict), "invalid dependency evidence")
        plan = read_json(args.plan)
        files = sorted(args.results.rglob("result.json"))
        results = [read_json(file) for file in files]
        rev = revision(args.revision)
        event_candidate = interop.hex_value(args.event_candidate or rev, 40)
        run_id, attempt = interop.run_identity(args.run_id, args.attempt)
        configured = (args.protos_core_shard_count, args.protos_libraries_shard_count,
                      args.protos_library_shard_count)
        if args.requirements:
            require(args.protos_shard_count is None,
                    "scoped aggregation rejects the legacy uniform Protos shard count")
            require(all(count is not None for count in configured),
                    "scoped aggregation requires core, libraries and library Protos shard counts")
            requirements = read_json(args.requirements)
            protos_plans, protos_results = [], []
            for path in sorted(args.protos_plan.rglob("plan.json")):
                scoped_plan, scoped_results = read_protos_evidence(path, args.protos_results, rev)
                protos_plans.append(scoped_plan)
                protos_results.extend(scoped_results)
            # Reject extraneous results rather than silently ignoring them.
            expected_scopes = protos_shards.impact.required_scopes(requirements)
            for path in args.protos_results.rglob("protos-result.json"):
                artifact = read_json(path)
                require(isinstance(artifact, dict) and artifact.get("scope") in expected_scopes,
                        "unexpected scope artifact")
            result = scoped_aggregate(plan, results, dependencies, rev, requirements,
                                      protos_plans, protos_results, configured,
                                      require_exhaustive=require_exhaustive,
                                      interop_results=args.interop_results,
                                      foreign_results=args.foreign_results,
                                      run_id=run_id, attempt=attempt,
                               event_candidate=event_candidate)
        else:
            require(all(count is None for count in configured),
                    "unscoped aggregation rejects scope-specific Protos shard counts")
            require(args.protos_shard_count is not None,
                    "unscoped aggregation requires the Protos shard count")
            protos_plan, protos_results = read_protos_evidence(args.protos_plan, args.protos_results, rev)
            result = aggregate(plan, results, dependencies, rev,
                               protos_plan, protos_results, args.protos_shard_count,
                               interop_results=args.interop_results,
                               foreign_results=args.foreign_results,
                               run_id=run_id, attempt=attempt,
                               event_candidate=event_candidate)
        if result.get("status") == "pass":
            pull_request = {"number": args.pr_number, "base": args.pr_base, "head": args.pr_head}
            if not any(pull_request.values()):
                pull_request = None
            result["integration"] = integration_identity(
                result, args.event, rev, run_id, attempt, pull_request,
                event_candidate=event_candidate,
                classification=args.classification or None)
    except (ValueError, TypeError, KeyError, OSError, RuntimeError) as error:
        result = dict(schema="protos.ci.validation-result/v1", status="fail", reason=str(error))
    if result["status"] != "pass":
        print("CI validation failed: " + result["reason"], file=sys.stderr)
    write_json(args.output, result)
    args.summary.parent.mkdir(parents=True, exist_ok=True)
    with args.summary.open("a", encoding="utf-8") as stream:
        stream.write(summary(result, dependencies if isinstance(dependencies, dict) else {}))
    return 0 if result["status"] == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
