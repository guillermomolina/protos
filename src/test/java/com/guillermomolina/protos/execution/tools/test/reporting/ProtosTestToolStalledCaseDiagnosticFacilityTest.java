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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** D176 host watchdog wiring: the guest observation boundary and the elapsed-time trigger. */
final class ProtosTestToolStalledCaseDiagnosticFacilityTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final String SLOT =
            ProtosTestToolStalledCaseDiagnosticFacility.BOOTSTRAP_SLOT;

    @Test
    void watchdogEmitsOneBoundedSnapshotWhenTerminalProgressStops() throws Exception {
        ProtosActivation activation = newActivation();
        LinkedBlockingQueue<String> snapshots = new LinkedBlockingQueue<>();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshots::add,
                        TimeUnit.MILLISECONDS.toNanos(50L),
                        System::nanoTime)) {
            observe(activation, "\"started\", 0, \"corpus:a.protos::first\"");
            observe(activation, "\"started\", 1, \"corpus:b.protos::second\"");

            String snapshot = snapshots.poll(30L, TimeUnit.SECONDS);
            assertNotNull(snapshot, "the watchdog never reported the stalled invocation");
            assertTrue(snapshot.startsWith("[stalled] no Case completed for "), snapshot);
            assertTrue(snapshot.contains("; 2 Cases in flight\n"), snapshot);
            assertTrue(snapshot.contains("[stalled] - corpus:a.protos::first\n"), snapshot);
            assertTrue(snapshot.contains("[stalled] - corpus:b.protos::second\n"), snapshot);

            observe(activation, "\"terminal\", 0, null");
            observe(activation, "\"terminal\", 1, null");
            assertEquals(0, facility.reporterForTest().inFlightCountForTest());
        }
    }

    @Test
    void anInvocationWithNothingInFlightIsNeverReported() throws Exception {
        ProtosActivation activation = newActivation();
        LinkedBlockingQueue<String> snapshots = new LinkedBlockingQueue<>();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshots::add,
                        TimeUnit.MILLISECONDS.toNanos(20L),
                        System::nanoTime)) {
            observe(activation, "\"started\", 0, \"corpus:a.protos::first\"");
            observe(activation, "\"terminal\", 0, null");

            assertNull(
                    snapshots.poll(300L, TimeUnit.MILLISECONDS),
                    "a disarmed diagnostic must stay silent");
            assertEquals(0, facility.reporterForTest().inFlightCountForTest());
        }
    }

    @Test
    void malformedObservationsBecomeToolErrorsRatherThanHostExceptions() throws Exception {
        ProtosActivation activation = newActivation();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshot -> {},
                        ProtosTestToolStalledCaseReporter.STALL_THRESHOLD_NANOS,
                        System::nanoTime)) {
            assertFails(activation, "\"started\", 0");
            assertFails(activation, "\"started\", 0, \"a\", \"b\"");
            assertFails(activation, "\"admitted\", 0, \"a\"");
            assertFails(activation, "\"started\", \"0\", \"a\"");
            assertFails(activation, "\"started\", -1, \"a\"");
            assertFails(activation, "\"started\", 0, null");
            assertFails(activation, "\"terminal\", 9, null");

            observe(activation, "\"started\", 0, \"corpus:a.protos::first\"");
            assertFails(activation, "\"started\", 0, \"corpus:a.protos::first\"");

            assertEquals(1, facility.reporterForTest().inFlightCountForTest());
        }
    }

    @Test
    void theBootstrapSlotIsInstalledExactlyOnce() throws Exception {
        ProtosActivation activation = newActivation();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshot -> {},
                        ProtosTestToolStalledCaseReporter.STALL_THRESHOLD_NANOS,
                        System::nanoTime)) {
            assertTrue(activation.context().hasLocalSlot(SLOT));
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            ProtosTestToolStalledCaseDiagnosticFacility.install(
                                    activation,
                                    SLOT,
                                    snapshot -> {},
                                    ProtosTestToolStalledCaseReporter.STALL_THRESHOLD_NANOS,
                                    System::nanoTime));
            assertNotNull(facility);
        }
    }

    @Test
    void closingTheFacilityStopsTheWatchdog() throws Exception {
        ProtosActivation activation = newActivation();
        ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshot -> {},
                        TimeUnit.MILLISECONDS.toNanos(10L),
                        System::nanoTime);

        observe(activation, "\"started\", 0, \"corpus:a.protos::first\"");
        facility.close();

        assertTrue(facility.reporterForTest().isClosed());
    }

    /** Logical watchdog threshold of the deterministic tests below. */
    private static final long LOGICAL_THRESHOLD = TimeUnit.MILLISECONDS.toNanos(50L);

    /**
     * The guest RootActor observes a start and then never yields: it spins synchronously until
     * the host has delivered the diagnostic or a bounded budget expires. The logical clock
     * reaches the threshold only at the synchronization point, the first spin, and the budget
     * starts there too, so setup and compilation never consume it. Only the independent host
     * watchdog can report: no guest rendering or presentation progress is involved.
     */
    @Test
    void watchdogReportsWhileTheGuestRootActorCannotAdvance() throws Exception {
        ProtosActivation activation = newActivation();
        LinkedBlockingQueue<String> snapshots = new LinkedBlockingQueue<>();
        AtomicLong clock = new AtomicLong();
        AtomicLong budget = new AtomicLong(Long.MIN_VALUE);

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation, SLOT, snapshots::add, LOGICAL_THRESHOLD, clock::get)) {
            activation.context().createLocalSlot(
                    "blocked",
                    ProtosClosureValue.externalClosure(
                            (caller, supplied) -> {
                                if (budget.compareAndSet(
                                        Long.MIN_VALUE,
                                        System.nanoTime() + TimeUnit.SECONDS.toNanos(20L))) {
                                    clock.set(LOGICAL_THRESHOLD);
                                }
                                return snapshots.isEmpty() && System.nanoTime() < budget.get();
                            }));
            ProtosTestExecutionSupport.evaluate(
                    SLOT + "(\"started\", 0, \"corpus:a.protos::blocked\")\n"
                            + "spins: 0\n"
                            + "while(blocked()) { spins = spins + 1 }\n"
                            + "spins",
                    activation);
            String snapshot = snapshots.poll(1L, TimeUnit.SECONDS);
            assertNotNull(snapshot, "no report while the guest RootActor was blocked");
            assertTrue(snapshot.contains("[stalled] - corpus:a.protos::blocked\n"), snapshot);
            assertEquals(1, facility.reporterForTest().inFlightCountForTest());
        }
    }

    /**
     * A presentation failure is ordinary guest Error handling inside the Tool; it never reaches
     * the host watchdog, which keeps reporting the running invocation to redirected stderr. Each
     * inactivity episode reports once; a terminal completion re-arms it.
     */
    @Test
    void presentationFailureNeitherDisablesNorRedirectsTheWatchdog() throws Exception {
        ProtosActivation activation = newActivation();
        ByteArrayOutputStream redirected = new ByteArrayOutputStream();
        PrintStream stderr = new PrintStream(redirected, true, StandardCharsets.UTF_8);
        LinkedBlockingQueue<String> delivered = new LinkedBlockingQueue<>();
        AtomicLong clock = new AtomicLong();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation,
                        SLOT,
                        snapshot -> {
                            stderr.print(snapshot);
                            stderr.flush();
                            delivered.add(snapshot);
                        },
                        LOGICAL_THRESHOLD,
                        clock::get)) {
            ProtosTestExecutionSupport.evaluate(
                    SLOT + "(\"started\", 0, \"corpus:a.protos::first\")\n"
                            + "PresentationFailure: Error {}\n"
                            + "Error.handle(() => {\n"
                            + "    failure: PresentationFailure {}\n"
                            + "    failure.signal()\n"
                            + "}, (error) => null)\n"
                            + "null",
                    activation);
            clock.set(LOGICAL_THRESHOLD);
            assertNotNull(delivered.poll(30L, TimeUnit.SECONDS), "watchdog disabled");
            String text = redirected.toString(StandardCharsets.UTF_8);
            assertTrue(text.startsWith("[stalled] no Case completed for "), text);
            assertTrue(text.contains("[stalled] - corpus:a.protos::first\n"), text);

            // A start inside the episode neither resets nor repeats it.
            observe(activation, "\"started\", 1, \"corpus:a.protos::second\"");
            clock.addAndGet(LOGICAL_THRESHOLD * 4L);
            // A terminal completion re-arms; the next full interval reports again, once.
            observe(activation, "\"terminal\", 0, null");
            assertTrue(delivered.isEmpty(), "one report per inactivity episode");
            clock.addAndGet(LOGICAL_THRESHOLD);
            String rearmed = delivered.poll(30L, TimeUnit.SECONDS);
            assertNotNull(rearmed, "a terminal completion must re-arm the diagnostic");
            assertTrue(rearmed.contains("[stalled] - corpus:a.protos::second\n"), rearmed);
            assertTrue(!rearmed.contains("corpus:a.protos::first"), rearmed);
        }
    }

    /** More in-flight Cases than displayed: bounded identities and the omitted count. */
    @Test
    void reportsAreBoundedWithTheOmittedCount() throws Exception {
        ProtosActivation activation = newActivation();
        LinkedBlockingQueue<String> snapshots = new LinkedBlockingQueue<>();
        AtomicLong clock = new AtomicLong();
        AtomicInteger references = new AtomicInteger();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation, SLOT, snapshots::add, LOGICAL_THRESHOLD, clock::get)) {
            // The logical coordinate stays below the threshold until all eleven are admitted.
            for (int token = 0; token < 11; token++) {
                observe(activation, "\"started\", " + token + ", \"corpus:c" + token + "\"");
            }
            assertEquals(11, facility.reporterForTest().inFlightCountForTest());
            assertTrue(snapshots.isEmpty());
            clock.set(LOGICAL_THRESHOLD);
            String snapshot = snapshots.poll(30L, TimeUnit.SECONDS);
            assertNotNull(snapshot);
            for (String line : snapshot.split("\n")) {
                if (line.startsWith("[stalled] - ")) {
                    references.incrementAndGet();
                }
            }
            assertEquals(ProtosTestToolStalledCaseReporter.MAX_DISPLAYED_REFERENCES, references.get());
            assertTrue(snapshot.contains("; 11 Cases in flight\n"), snapshot);
            assertTrue(snapshot.contains("[stalled] +3 more\n"), snapshot);
        }
    }

    /** The production installation keeps the 30-second threshold. */
    @Test
    void productionInstallationKeepsTheThirtySecondThreshold() throws Exception {
        assertEquals(30_000_000_000L, ProtosTestToolStalledCaseReporter.STALL_THRESHOLD_NANOS);
        ProtosActivation activation = newActivation();
        ByteArrayOutputStream redirected = new ByteArrayOutputStream();

        try (ProtosTestToolStalledCaseDiagnosticFacility facility =
                ProtosTestToolStalledCaseDiagnosticFacility.install(
                        activation, new PrintStream(redirected, true, StandardCharsets.UTF_8))) {
            observe(activation, "\"started\", 0, \"corpus:a.protos::first\"");
            assertEquals(1, facility.reporterForTest().inFlightCountForTest());
            assertEquals("", redirected.toString(StandardCharsets.UTF_8));
        }
    }

    private static void observe(ProtosActivation activation, String arguments) {
        ProtosTestExecutionSupport.evaluate(SLOT + "(" + arguments + ")", activation);
    }

    private static void assertFails(ProtosActivation activation, String arguments) {
        assertThrows(
                ProtosSignalException.class,
                () -> observe(activation, arguments),
                () -> "expected a Tool error for arguments: " + arguments);
    }

    private static ProtosActivation newActivation() throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                CORE,
                                new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
        return prelude.newModuleActivation();
    }
}
