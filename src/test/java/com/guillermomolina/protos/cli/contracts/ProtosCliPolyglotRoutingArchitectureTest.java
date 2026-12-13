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
package com.guillermomolina.protos.cli.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class ProtosCliPolyglotRoutingArchitectureTest {
    @Test
    void ordinaryCliReplAndBundledToolsUseProcessScopedPolyglotEntry()
            throws Exception {
        String source =
                Files.readString(
                        Path.of(
                                "src",
                                "main",
                                "java",
                                "com",
                                "guillermomolina",
                                "protos",
                                "cli",
                                "ProtosCli.java"));

        assertTrue(source.contains("ProtosPolyglotRuntimeHost.open()"));
        assertTrue(source.contains("ProtosStandaloneHostedExecution.bindProcess("));
        assertTrue(source.contains("processContext.execute("));
        assertTrue(source.contains("processContext.evaluatePersistent("));
        assertTrue(source.matches(
                "(?s).*ProtosExecutionOutcome outcome = "
                        + "session\\.executeModuleSource\\(source\\);"
                        + "\\s*if \\(acceptedInterruptionExit\\(interruption, outcome\\.state\\(\\)\\)\\) \\{"
                        + "\\s*return INTERRUPTED_EXIT_CODE;"
                        + "\\s*\\}"
                        + "\\s*return bundledToolOutcomeExitCode\\("
                        + "toolName, diagnosticName, outcome, err\\);.*"));
        assertTrue(
                source.matches(
                        "(?s).*ProtosTestToolAsyncExecutionScope\\.installWithProjectTreeAuthorities\\("
                                + "\\s*session\\.activation,"
                                + "\\s*resources\\.caseRuntimeHost\\(session\\.runtimeHost\\),"
                                + ".*"));
        assertFalse(source.contains("legacyToolSession("));
        assertFalse(source.contains("ProtosSourceCompiler"));
        assertTrue(source.contains("implements AutoCloseable"));
        // The Session retires before the interruption policy restores its handler.
        assertTrue(source.contains("try (interruption; Session session = session("));
        assertTrue(source.contains("try (interruption; ProtosDirectFileModuleResolver resolver ="));
        assertFalse(source.contains("s.compiler.compile(input).call"));
        assertFalse(source.contains("s.compiler.compile(src)"));
        assertTrue(source.contains("Source.newBuilder(ProtosLanguage.ID"));
        assertTrue(source.contains("ProtosDirectFileModuleResolver"));
        assertTrue(source.contains("ProtosStandaloneHostedExecution.executeDirectFile("));
        assertFalse(source.contains("processContext.executeFile("));
        assertTrue(source.contains("processContext.executeModuleSource("));

        // Both CLI termination routes preserve their own execution custody.
        int terminationStart = source.indexOf("        void terminate() {");
        assertTrue(terminationStart >= 0);
        int terminationEnd = source.indexOf(
                "        @Override\n        public void close()",
                terminationStart);
        assertTrue(terminationEnd > terminationStart);

        String termination =
                source.substring(terminationStart, terminationEnd);

        int standaloneStart =
                termination.indexOf("if (processContext != null\n");
        assertTrue(standaloneStart >= 0);

        String replTermination =
                termination.substring(0, standaloneStart);
        String standaloneTermination =
                termination.substring(standaloneStart);

        // The persistent REPL uses its attached scheduler.
        assertTrue(source.contains("processContext.evaluatePersistentReplUnit("));
        assertTrue(source.contains("try (Session s = replSession(out, err))"));
        assertTrue(replTermination.matches(
                "(?s).*if \\(processContext != null && "
                        + "processContext\\.persistentReplPlacedForRuntime\\(\\)\\)"
                        + ".*process\\.requestTerminationForRuntime\\(\\);"
                        + ".*requestSchedulerWakeupForRuntime\\(\\);"
                        + ".*process\\.awaitTerminationForRuntime\\(\\);"
                        + ".*processContext\\.awaitTerminalDispositionForRuntime\\(\\);"
                        + ".*processContext\\.endPersistentReplForRuntime\\(\\);"
                        + ".*runtimeHost\\.close\\(\\);"
                        + ".*return;.*"));
        assertFalse(replTermination.contains("dispatchUntilIdle"));
        assertFalse(replTermination.contains("callForRuntime"));

        // TEST009-W: preserve the standalone termination cutover and
        // cooperative cancellation drainage before Context and host close.
        assertTrue(
                standaloneTermination.matches(
                        "(?s)if \\(processContext != null"
                                + "\\s*&& process\\.lifecycleState\\(\\)"
                                + "\\s*!= ProtosProcessRuntime\\.LifecycleState\\.TERMINATED\\)"
                                + ".*processContext\\.callForRuntime\\("
                                + ".*process\\.requestTerminationForRuntime\\(\\);"
                                + ".*process\\.rootActorForRuntime\\(\\)"
                                + "\\s*\\.executionDomain\\(\\)"
                                + "\\s*\\.dispatchUntilIdle\\(\\);"
                                + ".*process\\.awaitTerminationForRuntime\\(\\);"
                                + ".*processContext\\.awaitTerminalDispositionForRuntime\\(\\);"
                                + ".*runtimeHost\\.close\\(\\);"
                                + ".*"));

        assertFalse(source.contains("private static Source sourceFromPath("));
        assertFalse(source.contains(".uri(exact.toUri())"));

        // D247: applications explicitly select HOST_NETWORK, while the separate
        // bundled-Tool session route continues to select NONE.
        assertTrue(source.contains("NetworkGrant.HOST_NETWORK"));
        // D243-C: explicit Entropy selection remains independent.
        assertTrue(source.contains("EntropyGrant.HOST_ENTROPY"));
        assertTrue(source.contains("ClockGrant.HOST_CLOCK"));
        // Timing is selected independently of Clock and every other grant.
        assertTrue(source.contains("TimingGrant.HOST_TIMING"));
        assertTrue(source.contains("applicationExecutionGrant(), applicationTimingGrant()"));
        assertTrue(source.contains("networkGrant, EntropyGrant.NONE, FilesystemGrant.NONE"));
        assertTrue(source.matches("(?s).*applicationEntropyGrant\\(\\),\\s*applicationClockGrant\\(\\).*"));
        assertTrue(source.contains("entropyGrant, clockGrant,"));
        assertTrue(
                source.matches(
                        "(?s).*private Session createSession\\(.*?NetworkGrant networkGrant\\).*"));
        assertTrue(
                source.matches(
                        "(?s).*private Session createDebugSession\\("
                                + ".*?NetworkGrant networkGrant,\\s*EntropyGrant entropyGrant\\).*"));
        assertEquals(
                1,
                source.split("NetworkGrant\\.NONE\\)", -1).length - 1,
                "bundled-Tool NONE seam caller");
        assertEquals(
                2,
                source.split("bootstrapProcess\\(", -1).length - 1,
                "host-aware bootstrap call sites");

        String shared =
                Files.readString(
                        Path.of(
                                "src",
                                "main",
                                "java",
                                "com",
                                "guillermomolina",
                                "protos",
                                "execution", "host", "embedding", "ProtosStandaloneHostedExecution.java"));
        assertTrue(shared.contains("runtimeHost.hostProcess("));
        assertTrue(shared.contains("ProtosCanonicalInitialModuleExecution.execute("));
    }
}
