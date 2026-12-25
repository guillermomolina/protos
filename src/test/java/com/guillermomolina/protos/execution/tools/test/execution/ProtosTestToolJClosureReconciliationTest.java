/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class ProtosTestToolJClosureReconciliationTest {
    @Test
    void ciWorkflowMatchesExplicitSuspensionOrActiveClosureContract() throws Exception {
        String workflow =
                Files.readString(
                        Path.of(".github", "workflows", "tests.yml"),
                        StandardCharsets.UTF_8);
        String makefile =
                Files.readString(
                        Path.of("Makefile"),
                        StandardCharsets.UTF_8);

        boolean suspended =
                workflow.contains("name: CI (suspended)")
                        || workflow.contains("GITHUB017 / #492");

        if (suspended) {
            assertTrue(
                    workflow.contains("name: CI (suspended)"),
                    "GITHUB017 suspension must be explicit in the workflow name");
            assertTrue(
                    workflow.contains("workflow_dispatch:"),
                    "the suspended workflow must remain manually inspectable");
            assertFalse(
                    workflow.contains("\n  push:\n"),
                    "GITHUB017 suspension must not retain an automatic push trigger");
            assertFalse(
                    workflow.contains("\n  pull_request:\n"),
                    "GITHUB017 suspension must not retain an automatic pull-request trigger");
            assertTrue(
                    workflow.contains("AUTOMATIC_TEST_CI=SUSPENDED"),
                    "the explanatory stub must publish the suspension state");
            assertTrue(
                    workflow.contains("BLOCKED_BY=TOOL005/#468"),
                    "the explanatory stub must retain the TOOL005 blocker authority");
            assertTrue(
                    workflow.contains("NO_TESTS_EXECUTED=YES"),
                    "the explanatory stub must not pretend to execute tests");
            assertFalse(
                    workflow.contains("- name: Run impact-aware tests"),
                    "suspended CI must not execute Java/runtime validation");
            assertFalse(
                    workflow.contains("- name: Build checkout CLI for Protos Test Tool"),
                    "suspended CI must not build the Test Tool checkout path");
            assertFalse(
                    workflow.contains("- name: Run Protos Test Tool directly"),
                    "suspended CI must not execute the public Test Tool");
            assertFalse(
                    workflow.contains("python3 scripts/publication_validation.py"),
                    "the suspended workflow must not invoke repository test validation");
            assertFalse(
                    workflow.contains("bin/protos test --jobs 2"),
                    "the suspended workflow must not run the public Test Tool");
            return;
        }

        // GITHUB037: the lanes live in the workflow called by CI.
        assertTrue(workflow.contains("    uses: ./.github/workflows/validation.yml\n"),
                "CI must call the serialized validation workflow");
        workflow =
                Files.readString(
                        Path.of(".github", "workflows", "validation.yml"),
                        StandardCharsets.UTF_8);

        // GITHUB026: independent lanes retain Makefile execution ownership.
        String[] requiredLanes = {
            "prepare", "compilerability", "java-parallel", "java-serial",
            "protos-plan", "protos-suite", "protos-foreign",
            "native-image", "native-regressions",
            "interoperability-jvm", "interoperability-native", "aggregate"
        };
        for (String lane : requiredLanes) {
            assertEquals(1, occurrences(workflow, "\n  " + lane + ":\n"),
                    "each distributed validation lane must occur exactly once: " + lane);
        }
        // Preparation owns the compiled JVM build. Compilerability owns the
        // quick-build TLS test image, while native-image owns the production
        // Native Image; native-regressions consumes both immutable distributions.
        String[][] laneTargets = {
            {"prepare-java-ci"},
            {"check-static", "test-native-tls-quick"},
            {"test-java-parallel"},
            {"test-java-serial"},
            {"verify-java-ci"},
            {"test-protos-suite"},
            {"test-protos-foreign-ci"},
            {"build-native-ci"},
            {"test-native-regressions"}
        };
        for (int index = 0; index < laneTargets.length; index++) {
            String laneBody = workflowLane(workflow, requiredLanes[index]);
            int previous = -1;
            for (String target : laneTargets[index]) {
                assertEquals(1, makeInvocations(laneBody, target),
                        "validation target must remain in its dedicated lane: " + target);
                assertEquals(1, makeInvocations(workflow, target),
                        "each validation target must execute exactly once: " + target);
                int position = makeInvocationIndex(laneBody, target);
                assertTrue(position > previous,
                        "lane validation targets must keep their order: " + target);
                previous = position;
            }
        }
        for (String target : new String[] {
                "check", "test-native", "build-native", "test-native-tls",
                "check-native-runtime-compilation", "test-native-ci",
                "prepare-java-test-shards", "prepare-protos-tests",
                "test-protos-foreign"}) {
            assertEquals(0, makeInvocations(workflow, target),
                    "CI must not duplicate Native Image work: " + target);
        }
        for (String target : new String[] {"test", "test-java", "test-protos"}) {
            assertEquals(0, occurrences(workflow, "make " + target + "\n")
                            + occurrences(workflow, "make " + target + " "),
                    "CI must not duplicate aggregate execution: " + target);
        }
        String[] jvmConsumers = {
            "compilerability", "java-parallel", "java-serial",
            "protos-plan", "protos-suite", "native-image"
        };
        assertEquals(jvmConsumers.length, makeInvocations(workflow, "restore-java-ci"),
                "only compiled JVM consumers may restore the shared build");
        for (String lane : jvmConsumers) {
            String body = workflowLane(workflow, lane);
            assertEquals(1, makeInvocations(body, "restore-java-ci"),
                    "each JVM consumer must restore exactly one build: " + lane);
            assertTrue(body.contains("    needs: prepare\n"),
                    "each JVM consumer must depend on the JVM producer: " + lane);
            assertTrue(body.contains("PROTOS_CI_JAVA_BUILD: \"1\""),
                    "CI must not use the local compilation path: " + lane);
            int download = body.indexOf(
                    "artifact-ids: ${{ needs.prepare.outputs.java_build_artifact_id }}");
            int restore = makeInvocationIndex(body, "restore-java-ci");
            assertTrue(download >= 0 && restore > download,
                    "exact JVM artifact selection must precede restoration: " + lane);
        }

        String foreign = workflowLane(workflow, "protos-foreign");
        assertTrue(foreign.contains(
                "partition: ${{ fromJSON(needs.prepare.outputs.foreign_partitions) }}"));
        assertTrue(foreign.contains("      fail-fast: false\n"));
        assertTrue(foreign.contains(
                "artifact-ids: ${{ needs.prepare.outputs.interop_artifact_id }}"));
        assertTrue(foreign.contains(
                "PROTOS_CI_FOREIGN_PARTITION: ${{ matrix.partition }}"));
        assertTrue(foreign.contains(
                "foreign-evidence-${{ matrix.partition }}-${{ github.sha }}-${{ github.run_id }}"));

        String nativeRegressions = workflowLane(workflow, "native-regressions");
        assertTrue(nativeRegressions.contains("    needs: [prepare, native-image]\n"));
        assertTrue(nativeRegressions.contains(
                "artifact-ids: ${{ needs.native-image.outputs.interop_artifact_id }}"));
        assertTrue(nativeRegressions.contains(
                "artifact-ids: ${{ needs.prepare.outputs.interop_artifact_id }}"));
        assertTrue(nativeRegressions.contains(
                "PROTOS_CI_JVM_BUNDLE: target/ci-interop-input/jvm"));
        assertTrue(nativeRegressions.contains(
                "PROTOS_CI_JVM_MANIFEST_SHA256: "
                + "${{ needs.prepare.outputs.interop_manifest_sha256 }}"));
        assertTrue(nativeRegressions.contains(
                "PROTOS_CI_JVM_PRODUCER_ATTEMPT: "
                + "${{ needs.prepare.outputs.interop_producer_attempt }}"));

        assertTrue(workflowLane(workflow, "interoperability-jvm")
                .contains("    needs: prepare\n"));
        assertTrue(workflowLane(workflow, "interoperability-native")
                .contains("    needs: native-image\n"));
        assertTrue(workflowLane(workflow, "aggregate")
                .contains("--foreign-results target/ci-foreign-results"));

        assertEquals(1, occurrences(workflow,
                "tools/ci_interop/artifacts.py produce-jvm"),
                "the JVM distribution and external provider must be produced once");
        assertEquals(1, occurrences(workflow,
                "tools/ci_interop/artifacts.py produce-native"),
                "the Native distribution must be produced once");
        assertEquals(1, occurrences(workflow,
                "tools/ci_interop/java_build.py pack"),
                "the compiled JVM build must be packaged once");

        assertTrue(workflow.contains("tools/ci_validation_aggregate.py"),
                "CI must verify distributed execution evidence");
        assertTrue(workflow.contains("JAVA_TEST_JOBS: \"2\""),
                "CI must retain bounded Java concurrency");
        assertTrue(workflow.contains("PROTOS_TEST_JOBS: \"2\""),
                "CI must retain bounded Protos concurrency");
        assertFalse(
                workflow.contains("make test-budget"),
                "active CI must not impose a fixed wall-clock budget");
        assertFalse(
                makefile.contains("test-budget:"),
                "the repository must not retain a fixed wall-clock validation target");
        for (String target : new String[] {"test", "test-all"}) {
            String recipe = targetRecipe(makefile, target);
            int javaPhase = recipe.indexOf("$(MAKE) --no-print-directory test-java\n");
            int preparation = recipe.indexOf("$(MAKE) --no-print-directory prepare-protos-tests\n");
            int protosPhase = recipe.indexOf("$(MAKE) --no-print-directory test-protos-integrated ");
            assertTrue(javaPhase >= 0 && preparation > javaPhase && protosPhase > preparation,
                    "functional validation must serialize Java, preparation and Protos: " + target);
            assertEquals(1, occurrences(recipe, "$(MAKE) --no-print-directory prepare-protos-tests\n"),
                    "functional validation must prepare the Protos artifact exactly once: " + target);
            assertTrue(recipe.contains("PROTOS_REPOSITORY_TEST_SCOPE=$(if $(filter test-all,$@),all,core)"),
                    "ordinary and exhaustive targets must retain their distinct repository scopes");
        }
        String integratedRecipe = targetRecipe(makefile, "test-protos-integrated");
        assertTrue(integratedRecipe.contains("test-protos-foreign || foreign=$$?"),
                "a foreign-provider failure must not suppress the Protos suite");
        assertTrue(integratedRecipe.contains("test-protos-suite || suite=$$?"),
                "the integrated phase must retain the Protos suite failure status");
        assertTrue(integratedRecipe.contains("[ $$foreign -eq 0 ] && [ $$suite -eq 0 ]"),
                "the integrated phase must reject failure of either independent Protos phase");
        assertTrue(
                makefile.contains("bin/protos test --jobs $(PROTOS_TEST_JOBS)"),
                "the Makefile must execute the public Protos Test Tool directly");
        assertFalse(
                workflow.contains("- name: Run impact-aware tests"),
                "active CI must not retain the superseded publication-validator test topology");
        assertFalse(
                workflow.contains("- name: Build checkout CLI for Protos Test Tool"),
                "active CI must not duplicate the Makefile checkout-build policy");
        assertFalse(
                workflow.contains("- name: Run Protos Test Tool directly"),
                "active CI must not duplicate Protos Test Tool execution outside the Makefile");
        assertFalse(
                workflow.contains("-Dprotos.testToolCheckpoint=true"),
                "CI must not route the complete Test Tool corpus through a JUnit property");
        assertFalse(
                workflow.contains(
                        "-Dtest=ProtosCliTest#testSubcommandRunsBundledProtosToolThroughCommonBootstrap"),
                "CI must not route the complete Test Tool corpus through ProtosCliTest");
    }

    @Test
    void bundledProtosRetainsInvocationPolicyAndJavaOnlyConsumesItsClassification()
            throws Exception {
        String main =
                Files.readString(
                        Path.of("protos", "tools", "test", "Main.protos"),
                        StandardCharsets.UTF_8);
        String cli =
                Files.readString(
                        Path.of(
                                "src",
                                "main",
                                "java",
                                "com",
                                "guillermomolina",
                                "protos",
                                "cli",
                                "ProtosCli.java"),
                        StandardCharsets.UTF_8);

        // TOOL009-B: repository production is logical-only; there is no
        // D108 repository branch and no across-runs/across-invocation legacy
        // aggregation left in Main.protos.
        assertEquals(0, occurrences(main, "Runner.runD108WithResources("));
        assertTrue(main.contains("SuiteGraph.flattenLeaves(RepositorySuite.root)"));
        assertTrue(main.contains("invocation.executionRequirementBindings.slotValue(requirement)"));
        assertFalse(main.contains("actorExecutionAsync"));
        assertFalse(main.contains("groupExecutionAsync"));
        assertFalse(main.contains("packageExecutionAsync"));
        assertFalse(main.contains("Runner.testRunOutcomeCompletedAcrossRuns("));
        assertFalse(main.contains("Runner.testRunOutcomeInfrastructureAbortedAcrossInvocation("));
        assertTrue(main.contains("LogicalCaseResult.exitCode(logicalResults)"));
        assertTrue(main.trim().endsWith("finalOutcome"));

        assertTrue(cli.contains("return testToolExitCodeForRuntime(toolResult, err);"));
        assertTrue(cli.contains("if (status.equals(\"completed\"))"));
        assertTrue(cli.contains("if (status.equals(\"stopped\"))"));
        assertTrue(cli.contains("exitCode != INTERRUPTED_EXIT_CODE && exitCode != 3"));
        assertTrue(cli.contains("if (!status.equals(\"infrastructure-aborted\") || exitCode != 3)"));
        assertFalse(cli.contains("Runner.testRunOutcomeCompletedAcrossRuns("));
        assertFalse(cli.contains("Runner.testRunOutcomeInfrastructureAbortedAcrossInvocation("));
    }

    private static String workflowLane(String workflow, String lane) {
        String header = "\n  " + lane + ":\n";
        int start = workflow.indexOf(header);
        assertTrue(start >= 0, "missing workflow lane: " + lane);
        return workflow.substring(start + header.length())
                .split("\n  [A-Za-z0-9_-]+:\n", 2)[0];
    }

    /** Invocations of exactly this Make target: complete command tokens, never prefixes. */
    private static int makeInvocations(String text, String target) {
        return occurrences(text, "make " + target + " ") + occurrences(text, "make " + target + "\n");
    }

    private static int makeInvocationIndex(String text, String target) {
        int spaced = text.indexOf("make " + target + " ");
        return spaced >= 0 ? spaced : text.indexOf("make " + target + "\n");
    }

    /** Locate a recipe even when several targets share its declaration. */
    private static String targetRecipe(String makefile, String target) {
        boolean collecting = false;
        StringBuilder recipe = new StringBuilder();
        for (String line : makefile.split("\n", -1)) {
            if (collecting) {
                if (!line.isEmpty() && !line.startsWith("\t")) {
                    break;
                }
                recipe.append(line).append('\n');
            } else if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))
                    && !line.startsWith("#") && line.contains(":")) {
                String targets = line.substring(0, line.indexOf(':'));
                collecting = java.util.Arrays.asList(targets.split("\\s+")).contains(target);
            }
        }
        assertTrue(collecting, "missing Makefile target: " + target);
        return recipe.toString();
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }
}
