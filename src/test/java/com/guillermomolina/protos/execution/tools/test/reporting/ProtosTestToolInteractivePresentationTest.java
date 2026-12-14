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

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Executes the private interactive Test Tool presentation fixtures against the production
 * {@code InteractiveProgress}, {@code InteractiveScreen} and {@code CapturedOutput} sources. Test
 * doubles for the Screen and Timing exist only in the fixtures; the Screen lifetime is also
 * exercised over the actual Core Timing facility with the deterministic test provider.
 */
final class ProtosTestToolInteractivePresentationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "test");
    private static final Path SHARED_ROOT = Path.of("protos", "tools", "shared");
    private static final Path FIXTURES = Path.of("src", "test", "resources", "i202-test-tool");

    private static ProtosPrelude prelude() throws Exception {
        ProtosBundledToolModuleResolver resolver =
                new ProtosBundledToolModuleResolver(
                        "test",
                        TOOL_ROOT,
                        SHARED_ROOT,
                        new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
        return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
    }

    private static void completed(ProtosExecutionOutcome outcome, String description) {
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> description + ": " + outcome.error()
                        + "\nGuest trace: " + outcome.failureDiagnosticTrace()
                                .map(Object::toString).orElse("unavailable"));
    }

    private static String fixture(String filename, boolean doubles) throws Exception {
        String source = Files.readString(FIXTURES.resolve(filename), StandardCharsets.UTF_8);
        if (!doubles) {
            return source;
        }
        return Files.readString(FIXTURES.resolve("PresentationDoubles.protos"), StandardCharsets.UTF_8)
                + "\n"
                + source;
    }

    private static void verify(String filename, long expected) throws Exception {
        verify(filename, expected, false);
    }

    private static void verify(String filename, long expected, boolean doubles) throws Exception {
        String source = fixture(filename, doubles);
        ProtosPrelude prelude = prelude();

        ProtosExecutionOutcome discovery =
                ProtosTestExecutionSupport.execute(
                        source + "\ntests.size()\n",
                        ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test"));
        completed(discovery, filename + " discovery");
        assertEquals(Long.valueOf(expected), discovery.value());

        // Independent cases all run; their assertion failures are reported together.
        List<Executable> cases = new ArrayList<>();
        for (long index = 0; index < expected; index++) {
            long current = index;
            cases.add(() -> {
                // Each case receives a fresh Actor-local module state.
                ProtosExecutionOutcome outcome =
                        ProtosTestExecutionSupport.execute(
                                source + "\ntests[" + current + "].call()\ntrue\n",
                                ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test"));
                completed(outcome, filename + " case " + current);
                assertSame(Boolean.TRUE, outcome.value(), filename + " case " + current);
            });
        }
        assertAll(filename, cases);
    }

    @Test
    void capturedOutputPages() throws Exception {
        verify("CapturedOutputPageTest.protos", 13L);
    }

    @Test
    void interactiveProgressModel() throws Exception {
        verify("InteractiveProgressTest.protos", 20L);
    }

    @Test
    void interactiveScreenLifetime() throws Exception {
        verify("InteractiveScreenTest.protos", 59L, true);
    }

    @Test
    void interactiveAdmissionUsesExistingLogicalLanes() throws Exception {
        verify("AdmissionControlTest.protos", 11L, true);
    }

    @Test
    void partialProgressRetainsExistingResultAndSummaryContracts() throws Exception {
        verify("PartialProgressTest.protos", 3L, true);
    }

    /**
     * Runs one Test of the real-Timing fixture on the RootActor of a Process whose Timing grant
     * uses a fresh deterministic provider, configured by {@code configure} before execution.
     */
    private static ProtosTimingTestProvider runWithRealTiming(
            long index, Consumer<ProtosTimingTestProvider> configure) throws Exception {
        String source = fixture("InteractiveScreenTimingTest.protos", true);
        ProtosPrelude prelude = prelude();
        ProtosTimingTestProvider provider = new ProtosTimingTestProvider();
        configure.accept(provider);
        ProtosTimingCapabilityValue timing = new ProtosTimingCapabilityValue(prelude, provider);
        ProtosProcessRuntime process =
                new ProtosProcessRuntime(
                        prelude.actorRefPrototypeForRuntime(),
                        null, null, null, null, null, null, null, timing);
        ProtosActor root = process.rootActorForRuntime();
        ProtosActivation activation =
                prelude.newModuleActivation(
                        root.moduleState(),
                        ProtosModuleKey.source("bundled-tool:test/I151ToolHarness.protos"),
                        prelude.newExecutionContext(),
                        root.executionDomain());
        activation.context().createLocalSlot("timing", timing);
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(
                        source + "\ntests[" + index + "].call()\ntrue\n", activation);
        completed(outcome, "InteractiveScreenTimingTest.protos case " + index);
        assertSame(Boolean.TRUE, outcome.value());
        return provider;
    }

    @Test
    void realTimingFixtureDeclaresEveryScenario() throws Exception {
        ProtosExecutionOutcome discovery =
                ProtosTestExecutionSupport.execute(
                        fixture("InteractiveScreenTimingTest.protos", true) + "\ntests.size()\n",
                        ProtosTestExecutionSupport.toolHarnessActivation(prelude(), "test"));
        completed(discovery, "InteractiveScreenTimingTest.protos discovery");
        assertEquals(Long.valueOf(5L), discovery.value());
    }

    @Test
    void realPendingTimerIsTheOnlyOutstandingTimerAndRetirementWithdrawsIt() throws Exception {
        ProtosTimingTestProvider provider = runWithRealTiming(0, configured -> {});
        assertEquals(1, provider.scheduled.size());
        assertEquals(0, provider.liveNotifications());
    }

    @Test
    void realDeadlineThatWonBeforeRetirementResolves() throws Exception {
        ProtosTimingTestProvider provider =
                runWithRealTiming(
                        1,
                        configured ->
                                configured.duringSchedule = () -> configured.at(1_000_000_000L));
        assertEquals(1, provider.scheduled.size());
    }

    @Test
    void realReadingFailureDuringRetirementIsLatchedOnce() throws Exception {
        ProtosTimingTestProvider provider =
                runWithRealTiming(
                        2,
                        configured ->
                                configured.duringSchedule =
                                        () ->
                                                configured.sampleFailure =
                                                        new IllegalStateException(
                                                                "reading failed"));
        assertEquals(1, provider.scheduled.size());
    }

    @Test
    void realSchedulingFailureIsLatchedAndRestoredByTheChild() throws Exception {
        ProtosTimingTestProvider provider =
                runWithRealTiming(
                        3,
                        configured ->
                                configured.scheduleFailure =
                                        new IllegalStateException("scheduling failed"));
        assertEquals(0, provider.scheduled.size());
    }

    @Test
    void realAdaptiveCompositionAddsNoTimerOrWait() throws Exception {
        ProtosTimingTestProvider provider = runWithRealTiming(4, configured -> {});
        assertEquals(1, provider.scheduled.size());
        assertEquals(0, provider.liveNotifications());
    }

    @Test
    void presentationModulesKeepTheirAuthorityBoundaries() throws Exception {
        String model = Files.readString(TOOL_ROOT.resolve("interactive/InteractiveProgress.protos"));
        String presentation = Files.readString(TOOL_ROOT.resolve("interactive/InteractiveScreen.protos"));
        String inspection = Files.readString(TOOL_ROOT.resolve("interactive/InteractiveInspection.protos"));
        String main = Files.readString(TOOL_ROOT.resolve("Main.protos"));
        String progress = Files.readString(TOOL_ROOT.resolve("Progress.protos"));

        // The model holds presentation data only.
        assertFalse(model.contains("std:terminal"));
        assertFalse(model.contains("timing."));
        assertFalse(model.contains("process."));
        assertFalse(model.contains("Progress.inFlightSnapshot("));
        assertTrue(model.contains("Progress.inFlightAt(model.lifecycle, index)"));

        // One cooperative child, one one-shot deadline, no race or deadline observation.
        assertEquals(1, occurrences(presentation, ".future()"));
        assertEquals(1, occurrences(presentation, "timing.atNanoseconds("));
        assertFalse(presentation.contains("Future.race"));
        assertFalse(presentation.contains("observeUntil"));
        assertFalse(presentation.contains("mouse"));
        assertTrue(presentation.contains("import(\"std:ui\")"));
        assertTrue(presentation.contains("import(\"std:ui/terminal\")"));
        assertFalse(presentation.contains("showModal("));
        assertTrue(presentation.contains("intervalNanoseconds: 250000000"));
        assertTrue(presentation.contains("eventsPerTick: 8"));
        assertTrue(presentation.contains("screen.nextEvent(0)"));
        assertTrue(presentation.contains("screen.present(forceRedraw: true)"));

        // The Screen is imported only on the explicitly selected path, and the single runner
        // invocation keeps its executor, jobs and observers.
        // Both presentation modules are loaded only on the explicitly selected path.
        assertEquals(1, occurrences(main, "import(\"./interactive/InteractiveScreen.protos\")"));
        assertEquals(1, occurrences(main, "import(\"./interactive/InteractiveProgress.protos\")"));
        int selected = main.indexOf(
                "if(tui) {\n    InteractiveProgress = import(\"./interactive/InteractiveProgress.protos\")\n"
                        + "    InteractiveScreen = import(\"./interactive/InteractiveScreen.protos\")\n"
                        + "    AdmissionControl = import(\"./AdmissionControl.protos\")\n}");
        assertTrue(selected > main.indexOf("tui: options[15]"));
        // Inside the invocation cleanup scope, the RootTask registers its private interruption
        // observation before the Screen is acquired; an accepted interrupt acquires nothing.
        int registered =
                main.indexOf(
                        "    if(tui) {\n        interruption = testToolInterruption\n"
                                + "        acquired = !interruption()\n"
                                + "        if(acquired) {\n"
                                + "            presentation = InteractiveScreen.open()\n"
                                + "        }\n    }\n    if(acquired) {\n        invocationBody()\n    }\n"
                                + "}).ensure(() => {");
        assertTrue(registered > main.indexOf("invocationBody: () => {"));
        assertEquals(1, occurrences(main, "testToolInterruption"));
        assertEquals(1, occurrences(main, "InteractiveScreen.open()"));
        assertEquals(1, occurrences(main, "InteractiveScreen.inspect(presentation, interruption)"));
        // Inspection observes interruption around every bounded wait; no key is reserved for it.
        assertTrue(presentation.contains("inspect: (presentation, interrupted) => {"));
        assertEquals(4, occurrences(presentation, "interrupted()"));
        assertEquals(1, occurrences(presentation, "screen.nextEvent(inspectionTimeoutMs)"));
        assertFalse(presentation.contains("ctrl"));
        assertFalse(main.contains("InteractiveProgress: import("));
        assertFalse(main.contains("std:terminal"));
        // One runner invocation; a source comment also names LogicalCaseRunner.run().
        assertEquals(1, occurrences(main, "LogicalCaseRunner.run(\n"));
        assertTrue(main.contains("live: !tui"));
        assertEquals(1, occurrences(main, "LogicalCaseResult.project(completion)"));
        assertFalse(main.contains("LogicalCaseResult.projectAll("));
        // Exactly three paths escape their text once each: putText, the empty list
        // message and the omitted-reference summary. Already escaped reference and
        // captured-output fragments are written unchanged.
        assertEquals(3, occurrences(presentation, "CapturedOutput.escapedText("));
        assertTrue(inspection.contains("putEscaped(screen, size, row, line.text, foreground: foreground)"));
        assertFalse(inspection.contains(".future()"));
        assertFalse(inspection.contains("nextEvent("));
        assertFalse(inspection.contains("openControlling("));
        assertTrue(main.trim().endsWith("finalOutcome"));

        // Live emission is controllable; final summaries are always emitted.
        assertTrue(progress.contains("begin: (phaseName, total, emitLine, live: true) => {"));
        assertTrue(progress.contains("finishPhase: (state, infrastructureAborted, stopped: false) => {"));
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
}
