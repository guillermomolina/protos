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
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosBundledToolModuleResolver;
import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.execution.ProtosRootTaskExecution;
import com.guillermomolina.protos.execution.ProtosSourceCompiler;
import com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

final class ProtosTestToolI8D5CPublicCutoverTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "test");
    private static final Path SHARED_ROOT = Path.of("protos", "tools", "shared");
    private static final Path FIXTURE =
            Path.of(
                    "protos",
                    "tests",
                    "tooling",
                    "results-reporting/tool002-i8d5c-public-cutover.protos");
    private static final Path MAIN = TOOL_ROOT.resolve("Main.protos");

    @Test
    void bundledProtosOwnsNPlanAggregationAndD114AbortProjection() throws Exception {
        ProtosBundledToolModuleResolver resolver =
                new ProtosBundledToolModuleResolver(
                        "test",
                        TOOL_ROOT,
                        SHARED_ROOT,
                        new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, resolver);

        ProtosExecutionOutcome outcome =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.execute(
Files.readString(FIXTURE, StandardCharsets.UTF_8),
com.guillermomolina.protos.execution.ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test"));

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () ->
                        "I8D5C fixture outcome="
                                + outcome.state()
                                + ", error="
                                + outcome.error());
        assertSame(Boolean.TRUE, outcome.value());
    }

    @Test
    void publicMainIsLogicalOnlyAndReturnsOneFinalOutcome() throws Exception {
        String main = Files.readString(MAIN, StandardCharsets.UTF_8);

        int requirementsJoin =
                main.indexOf("ResourceRequirements.loadFromCorpus(");
        int progressBinding =
                main.indexOf("suiteProgress:");
        int progressStart =
                main.indexOf("startProgress(", progressBinding);

        assertTrue(
                main.contains(
                        "ResourceRequirements: import(\"./ResourceRequirements.protos\")"));
        assertTrue(
                main.contains(
                        "resourceRequirementsApplies: planLoader === \"manifest\""));
        assertTrue(
                main.contains(
                        "if(planLoader === \"package-toml\") {"));
        assertTrue(requirementsJoin >= 0);
        assertTrue(progressBinding > requirementsJoin);
        assertTrue(progressStart > progressBinding);

        // TOOL009-B: repository production is logical-only. There is no
        // legacy D108 repository branch, no mixed legacy/suite-native
        // partition and no legacy/logical outcome merge left in Main.protos.
        assertEquals(0, occurrences(main, "Runner.runD108WithResources("));
        assertEquals(0, occurrences(main, "LogicalCaseMigration"));
        assertEquals(0, occurrences(main, "Runner.runBounded("));
        assertEquals(
                0,
                occurrences(main, "Runner.testRunOutcomeCompletedAcrossRuns("));
        assertEquals(
                0,
                occurrences(
                        main,
                        "Runner.testRunOutcomeInfrastructureAbortedAcrossInvocation("));

        assertTrue(main.contains("LogicalCaseDispatch.logicalCaseExecutorAsync("));
        assertTrue(
                main.contains(
                        "(Manifest.caseExpectation(spec) == \"suite-native\").ifFalse(() => {"));
        assertTrue(main.contains("SuiteGraph.flattenLeaves(RepositorySuite.root)"));
        assertTrue(main.contains("invocation.executionRequirementBindings.slotValue(requirement)"));
        assertTrue(main.contains("LogicalCaseResult.exitCode(logicalResults)"));
        assertTrue(main.trim().endsWith("finalOutcome"));
    }

    @Test
    void javaConsumesOnlyBundledProtosSelectedExitClassification() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

        ProtosArrayValue completed0 =
                array(
                        prelude,
                        new ProtosStringValue("completed"),
                        ProtosNullValue.INSTANCE,
                        ProtosNullValue.INSTANCE,
                        Long.valueOf(0L));
        ProtosArrayValue completed1 =
                array(
                        prelude,
                        new ProtosStringValue("completed"),
                        ProtosNullValue.INSTANCE,
                        ProtosNullValue.INSTANCE,
                        Long.valueOf(1L));

        ProtosArrayValue attempts =
                array(prelude, new ProtosStringValue("infra-a"));
        ProtosArrayValue cutover =
                array(
                        prelude,
                        new ProtosStringValue("later-a"),
                        new ProtosStringValue("later-b"));
        ProtosArrayValue abortPayload =
                array(
                        prelude,
                        array(prelude),
                        Long.valueOf(0L),
                        attempts,
                        cutover,
                        Long.valueOf(1L));
        ProtosArrayValue aborted =
                array(
                        prelude,
                        new ProtosStringValue("infrastructure-aborted"),
                        ProtosNullValue.INSTANCE,
                        abortPayload,
                        Long.valueOf(3));

        assertEquals(0, ProtosCli.testToolExitCodeForRuntime(completed0, err));
        assertEquals(1, ProtosCli.testToolExitCodeForRuntime(completed1, err));
        assertEquals(3, ProtosCli.testToolExitCodeForRuntime(aborted, err));

        String report = errBytes.toString(StandardCharsets.UTF_8);
        assertTrue(report.contains("Test infrastructure aborted"));
        assertTrue(report.contains("infrastructure attempts: 1"));
        assertTrue(report.contains("cutover not admitted: 2"));
        assertTrue(report.contains("retained unsafe reservations: 1"));
    }

    @Test
    void javaConsumesStoppedClassificationWithoutRequestingInterruption() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        for (long code : new long[] {130L, 3L}) {
            ProtosArrayValue outcome = array(prelude, new ProtosStringValue("stopped"),
                    ProtosNullValue.INSTANCE, ProtosNullValue.INSTANCE, Long.valueOf(code));
            assertEquals(code, ProtosCli.testToolExitCodeForRuntime(outcome, err));
        }
        for (long code : new long[] {0L, 1L, 70L}) {
            ProtosArrayValue outcome = array(prelude, new ProtosStringValue("stopped"),
                    ProtosNullValue.INSTANCE, ProtosNullValue.INSTANCE, Long.valueOf(code));
            assertThrows(IllegalStateException.class,
                    () -> ProtosCli.testToolExitCodeForRuntime(outcome, err));
        }
        assertEquals("", errBytes.toString(StandardCharsets.UTF_8));
    }

    @Test
    void javaAcceptsInfrastructureAbortWithoutLegacyD108Evidence()
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE);

        ByteArrayOutputStream errBytes =
                new ByteArrayOutputStream();
        PrintStream err =
                new PrintStream(
                        errBytes,
                        true,
                        StandardCharsets.UTF_8);

        ProtosArrayValue aborted =
                array(
                        prelude,
                        new ProtosStringValue(
                                "infrastructure-aborted"),
                        ProtosNullValue.INSTANCE,
                        ProtosNullValue.INSTANCE,
                        Long.valueOf(3));

        assertEquals(
                3,
                ProtosCli.testToolExitCodeForRuntime(
                        aborted,
                        err));

        assertEquals(
                "Test infrastructure aborted"
                        + System.lineSeparator(),
                errBytes.toString(
                        StandardCharsets.UTF_8));
    }

    private static ProtosArrayValue array(ProtosPrelude prelude, Object... values) {
        ProtosArrayValue array = prelude.newArray(List.of(values));
        array.freeze();
        return array;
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
