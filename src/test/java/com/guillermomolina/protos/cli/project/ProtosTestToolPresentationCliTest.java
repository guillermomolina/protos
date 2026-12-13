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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Launcher admission of the explicit interactive Test Tool presentation selector: exact
 * placement, literal operands, list incompatibility, the narrow provider-path admission and the
 * unchanged rejection of every other bundled Tool permission, all before any RuntimeHost,
 * Screen, corpus or Case exists.
 */
final class ProtosTestToolPresentationCliTest {
    private static final String BOOTSTRAP_MARKER = "Protos test tool bootstrap";

    private record Result(int code, String out, String err) {}

    private static Result run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                args,
                                new ByteArrayInputStream(new byte[0]),
                                new PrintStream(out),
                                new PrintStream(err));
        return new Result(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** An unrelated launcher usage error or prohibited application option: exit 2. */
    private static void assertRejectedBeforeAcquisition(Result result, String message) {
        assertEquals(2, result.code(), result.err());
        assertTrue(result.err().contains(message), result.err());
        assertFalse(result.err().contains("Test tool error:"), result.err());
        assertFalse(result.out().contains(BOOTSTRAP_MARKER), result.out());
    }

    /** A presentation-specific preflight failure: the Test Tool's exit 1, never usage. */
    private static void assertPresentationPreflightFailure(Result result, String message) {
        assertEquals(1, result.code(), result.err());
        assertTrue(result.err().contains("Test tool error: " + message), result.err());
        assertFalse(result.err().contains("Try 'protos --help'"), result.err());
        assertFalse(result.out().contains(BOOTSTRAP_MARKER), result.out());
    }

    @Test
    void helpDescribesAdmissionControlsAndPagedEvidence() {
        Result result = run("--help");
        assertEquals(0, result.code(), result.err());
        for (String text : new String[] {
                "p pauses admission", "r resumes", "Admitted Cases drain normally",
                "Stop exits 130", "3 on infrastructure failure", "y confirms Stop",
                "n rejects", "v for Raw/Readable", "left/right for evidence blocks",
                "Runs without failures close automatically", "after the Screen closes"
        }) {
            assertTrue(result.out().contains(text), text);
        }
        assertFalse(result.out().contains("Live progress is read-only"));
    }

    @Test
    void selectorAdmissionMatrix() {
        assertNull(ProtosCli.testToolPresentationSelectorError(new String[] {"test"}));
        assertNull(ProtosCli.testToolPresentationSelectorError(new String[] {"test", "--tui"}));
        assertNull(
                ProtosCli.testToolPresentationSelectorError(
                        new String[] {"test", "--tui", "--project", ".", "--group", "g"}));
        for (String option :
                new String[] {
                    "--jobs", "--shard-count", "--shard-run", "--resource-catalog", "--file",
                    "--directory", "--case", "--project", "--group", "--fixtures"
                }) {
            for (String literal : new String[] {"--tui", "--tui=1", "--list-cases"}) {
                String[] args = {"test", "--tui", option, literal};
                assertNull(ProtosCli.testToolPresentationSelectorError(args), option + literal);
                assertTrue(ProtosCli.testToolPresentationSelected(args));
                assertNull(
                        ProtosCli.testToolPresentationSelectorError(
                                new String[] {"test", option, literal}));
                assertFalse(
                        ProtosCli.testToolPresentationSelected(
                                new String[] {"test", option, literal}));
            }
        }
        String[][] rejected = {
            {"test", "--jobs", "2", "--tui"},
            {"test", "--tui", "--tui"},
            {"test", "--tui=1"},
            {"test", "--tui="},
            {"test", "--jobs", "2", "--tui=yes"},
            {"test", "--tui", "--list-cases"},
            {"test", "--tui", "--file", "a.protos", "--list-cases"},
            {"test", "--project", ".", "--tui"},
        };
        for (String[] args : rejected) {
            assertTrue(
                    ProtosCli.testToolPresentationSelectorError(args) != null,
                    String.join(" ", args));
        }
        assertFalse(
                ProtosCli.testToolPresentationSelected(new String[] {"test", "--jobs", "--tui"}));
    }

    @Test
    void invalidSelectorsArePresentationPreflightFailuresBeforeAcquisition() {
        assertPresentationPreflightFailure(
                run("test", "--jobs", "2", "--tui"), "--tui must be the first argument after test");
        assertPresentationPreflightFailure(
                run("test", "--tui", "--tui"), "--tui must be the first argument after test");
        assertPresentationPreflightFailure(run("test", "--tui=1"), "--tui accepts no value");
        assertPresentationPreflightFailure(
                run("test", "--tui", "--list-cases"), "--tui cannot be combined with --list-cases");
        assertPresentationPreflightFailure(
                run("test", "--tui", "--project", ".", "--list-cases"),
                "--tui cannot be combined with --list-cases");
    }

    @Test
    void bundledToolPermissionsStayUnavailableWithTheSelector() throws Exception {
        assertRejectedBeforeAcquisition(
                run("--inspect", "test", "--tui"), "--inspect applies only");
        assertRejectedBeforeAcquisition(
                run("--allow-library", "ncursesw=libncursesw.so.6", "test", "--tui"),
                "--allow-library applies only");
        assertRejectedBeforeAcquisition(
                run("--allow-timing", "test", "--tui"),
                "application permissions and service mode are not available to bundled Tools");
        assertRejectedBeforeAcquisition(
                run("test", "--tui", "--allow-library", "ncursesw=libncursesw.so.6"),
                "application permissions and service mode are not available to bundled Tools");
    }

    @Test
    void providerPathsRemainRejectedForNonInteractiveTestTool() throws Exception {
        Path providers = Files.createTempDirectory("protos-tui-providers-");
        try {
            assertRejectedBeforeAcquisition(
                    run("--foreign-provider-path", providers.toString(), "test"),
                    "--foreign-provider-path applies only");
            assertRejectedBeforeAcquisition(
                    run("--foreign-provider-path", providers.toString(), "test", "--jobs", "2"),
                    "--foreign-provider-path applies only");
            // A misplaced selector never admits the provider path.
            assertPresentationPreflightFailure(
                    run("--foreign-provider-path", providers.toString(), "test", "--jobs", "1",
                            "--tui"),
                    "--tui must be the first argument after test");
        } finally {
            Files.deleteIfExists(providers);
        }
    }

    @Test
    void portableProviderPathIsAdmittedOnlyForInteractivePresentation() throws Exception {
        // An admitted provider path without the presentation provider fails presentation
        // acquisition with exit 1 before any Case runs; it is never a usage error.
        Path providers = Files.createTempDirectory("protos-tui-providers-");
        try {
            Result result =
                    run("--foreign-provider-path", providers.toString(), "test", "--tui",
                            "--jobs", "2");
            assertEquals(1, result.code(), result.err());
            assertFalse(result.err().contains("applies only"), result.err());
            assertFalse(result.out().contains(BOOTSTRAP_MARKER), result.out());
        } finally {
            Files.deleteIfExists(providers);
        }
    }

    @Test
    void presentationAuthorityStaysOnTheToolHost() throws Exception {
        String cli =
                Files.readString(
                        Path.of(
                                "src/main/java/com/guillermomolina/protos/cli/ProtosCli.java"),
                        StandardCharsets.UTF_8);
        // Both Case execution seams receive the selected Case host, never the Tool host.
        assertEquals(2, occurrences(cli, "resources.caseRuntimeHost(session.runtimeHost)"));
        // Exactly one separate Case host opener, only when the presentation is selected.
        assertEquals(1, occurrences(cli, "new TestToolInvocationResources("));
        assertTrue(cli.contains("interactive ? this::openApplicationRuntimeHost : null"));
        // The fixed aliases are provider options of the Tool host only; invocation-wide
        // library authorizations are never mutated to carry them.
        assertEquals(2, occurrences(cli, "TEST_TOOL_PRESENTATION_LIBRARIES"));
        assertFalse(cli.contains("allowedLibraries = TEST_TOOL_PRESENTATION_LIBRARIES"));
        // Host Timing: the application grant and the interactive Tool Process only.
        assertEquals(2, occurrences(cli, "TimingGrant.HOST_TIMING"));
        // The Case host is retired after its execution scope drained.
        int scope = cli.indexOf("scope.close();", cli.indexOf("void closeExecution()"));
        int host = cli.indexOf("host.close();", scope);
        assertTrue(scope > 0 && host > scope);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = text.indexOf(needle);
        while (index >= 0) {
            count++;
            index = text.indexOf(needle, index + needle.length());
        }
        return count;
    }

    @Test
    void programmaticInterruptionStateNeverOwnsTheProcessHandler() {
        ProtosCli.TestToolInterruption interruption = new ProtosCli.TestToolInterruption(false);
        assertFalse(interruption.requested());
        // An explicitly owned request without any retained Task only records itself.
        interruption.request();
        interruption.request();
        assertTrue(interruption.requested());
        assertFalse(interruption.handlerInstalled());
        interruption.restore();
        assertFalse(interruption.handlerInstalled());
    }

    @Test
    void onlyAnAcceptedInterruptOfAToolThatDidNotFailExitsWith130() {
        assertEquals(130, ProtosCli.INTERRUPTED_EXIT_CODE);
        ProtosCli.TestToolInterruption quiet = new ProtosCli.TestToolInterruption(false);
        ProtosCli.TestToolInterruption interrupted = new ProtosCli.TestToolInterruption(false);
        interrupted.request();
        for (ProtosExecutionOutcome.State state : ProtosExecutionOutcome.State.values()) {
            // Without the presentation, or without an accepted interrupt, every outcome,
            // an unrelated cancellation included, keeps its existing mapping.
            assertFalse(ProtosCli.acceptedInterruptionExit(null, state));
            assertFalse(ProtosCli.acceptedInterruptionExit(quiet, state));
            assertEquals(
                    state != ProtosExecutionOutcome.State.FAILED,
                    ProtosCli.acceptedInterruptionExit(interrupted, state),
                    state.name());
        }
    }

    @Test
    void interactiveTestToolRetainsItsPrivateExecutableOnlyInterruptHandler()
            throws Exception {
        String cli =
                Files.readString(
                        Path.of(
                                "src/main/java/com/guillermomolina/protos/cli/ProtosCli.java"),
                        StandardCharsets.UTF_8);
        // Each separate executable policy installs and restores within its own invocation state.
        assertEquals(4, occurrences(cli, "sun.misc.Signal.handle("));
        int state = cli.indexOf("static final class TestToolInterruption");
        int stateEnd = cli.indexOf("static final String REPOSITORY_TEST_ACQUISITION_SLOT", state);
        assertTrue(state > 0 && stateEnd > state);
        String toolState = cli.substring(state, stateEnd);
        assertEquals(2, occurrences(toolState, "sun.misc.Signal.handle("));
        // Only main() marks the executable entry; programmatic run() never does.
        assertEquals(1, occurrences(cli, "cli.executableEntry = true;"));
        assertTrue(
                cli.indexOf("cli.executableEntry = true;")
                        < cli.indexOf("public int run(String[] args"));
        // Only the explicitly selected presentation creates interrupt state or its Closure.
        assertEquals(1, occurrences(cli, "new TestToolInterruption("));
        assertTrue(
                cli.contains(
                        "interactive ? new TestToolInterruption(executableEntry) : null"));
        assertEquals(1, occurrences(cli, "installTestToolInterruption(session, interruption, err)"));
        // The handler never enters guest code, touches the Screen or ends the process.
        int handler = cli.indexOf("void request() {", state);
        int end = cli.indexOf("synchronized boolean requested()", handler);
        String body = cli.substring(handler, end);
        assertTrue(body.contains("target.requestCancellation();"));
        assertFalse(body.contains("System.exit"));
        assertFalse(body.contains("close("));
        assertFalse(body.contains("execute"));
        // Restoration happens after every invocation resource was released.
        int closeAcquired = cli.indexOf("resources.closeAcquired();");
        assertTrue(cli.indexOf("interruption.restore();", closeAcquired) > closeAcquired);
    }

    @Test
    void unavailablePresentationFailsWithoutFallback() {
        // Without the presentation provider there is no Screen, and no plain-progress fallback.
        Result result = run("test", "--tui", "--file", "does-not-exist.protos");
        assertEquals(1, result.code(), result.err());
        assertFalse(result.out().contains(BOOTSTRAP_MARKER), result.out());
        assertFalse(result.err().contains("] 0/"), result.err());
    }
}
