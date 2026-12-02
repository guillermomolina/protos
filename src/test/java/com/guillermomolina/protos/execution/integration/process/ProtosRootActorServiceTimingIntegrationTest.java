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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.execution.ProtosRootActorServiceBootstrapIntegrationTest.ServiceOutput;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ClockGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.EntropyGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ResolverGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.TimingGrant;
import com.guillermomolina.protos.execution.ProtosWorkspacePackageApplicationExecution.NetworkGrant;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Message-service bootstrap with Timing: the RootActor explicitly provisions a spawned Actor,
 * which observes the same temporal domain; ordinary messages cannot carry the capability.
 */
@Timeout(value = 15, unit = TimeUnit.SECONDS)
final class ProtosRootActorServiceTimingIntegrationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static final String GRANTED_SERVICE =
            """
            ProcessStreams: import("std:io/process_streams")
            out: ProcessStreams.stdoutWriter(process)
            rootHadTiming: context.hasSlot("timing")
            service: () => {
                self: Actor.current()
                client: Actor.spawn("./timing-client.protos", "start", timing, timing)
                client.send("run", self)
                {
                    rootSample: () => {
                        timing.monotonicNanoseconds()
                    }
                    attemptGrantTransfer: (target) => {
                        NonTransferableValue.handle(
                            () => {
                                target.send("leak", timing)
                                false
                            },
                            (error) => { true }
                        )
                    }
                    rootHasTiming: () => {
                        rootHadTiming
                    }
                    report: (line) => {
                        out.writeLine(line).value()
                        null
                    }
                }
            }
            """;

    private static final String CLIENT =
            """
            ambientTiming: context.hasSlot("timing")
            start: (local, alias) => {
                {
                    run: (service) => {
                        before: service.request("rootSample").value()
                        mine: local.monotonicNanoseconds()
                        waited: local.atNanoseconds(mine + 1000000).value() === null
                        done: local.atNanoseconds(0)
                        mirrored: local.observeUntil(done, mine + 1000000000).value() === null
                        distant: local.atNanoseconds(mine + 3600000000000)
                        expired: DeadlineExceeded.handle(
                            () => { local.observeUntil(distant, mine).value(); false },
                            (error) => { true }
                        )
                        distant.cancel()
                        denied: service.request("attemptGrantTransfer", Actor.current()).value()
                        correct: !ambientTiming &&
                            (local === alias) &&
                            (mine >= before) &&
                            waited && mirrored && expired && denied &&
                            service.request("rootHasTiming").value()
                        result: "failed"
                        if(correct) {
                            result = "ok"
                        }
                        service.send("report", "timing-worker " + result)
                        null
                    }
                    probe: (service) => {
                        result: "failed"
                        if(!ambientTiming && !service.request("rootHasTiming").value()) {
                            result = "ok"
                        }
                        service.send("report", "timing-denied " + result)
                        null
                    }
                    leak: (grant) => {
                        Error().signal()
                    }
                }
            }
            """;

    private static final String DENIED_SERVICE =
            """
            ProcessStreams: import("std:io/process_streams")
            out: ProcessStreams.stdoutWriter(process)
            rootHadTiming: context.hasSlot("timing")
            service: () => {
                self: Actor.current()
                client: Actor.spawn("./timing-client.protos", "start", null, null)
                client.send("probe", self)
                {
                    rootHasTiming: () => {
                        rootHadTiming
                    }
                    report: (line) => {
                        out.writeLine(line).value()
                        null
                    }
                }
            }
            """;

    @TempDir Path directory;

    @Test
    void rootExplicitlyProvisionsASpawnedWorkerSharingItsTemporalDomain() throws Exception {
        Path entry = write("service.protos", GRANTED_SERVICE);
        write("timing-client.protos", CLIENT);
        ServiceOutput output = new ServiceOutput();
        ProtosTimingCapabilityValue grant;
        try (ProtosRootActorServiceSession session = open(entry, output, TimingGrant.HOST_TIMING)) {
            grant = session.processForTesting().rootTimingForRuntime().orElseThrow();
            assertTrue(session.processForTesting().rootClockForRuntime().isEmpty());
            assertEquals("timing-worker ok", output.awaitLine("timing-worker "));
            assertFalse(grant.retiredForRuntime());
        }
        assertTrue(grant.retiredForRuntime());
        assertEquals(0, grant.liveRegistrationCountForTesting());
    }

    @Test
    void serviceModeDoesNotImplyTiming() throws Exception {
        Path entry = write("service.protos", DENIED_SERVICE);
        write("timing-client.protos", CLIENT);
        ServiceOutput output = new ServiceOutput();
        try (ProtosRootActorServiceSession session = open(entry, output, TimingGrant.NONE)) {
            assertTrue(session.processForTesting().rootTimingForRuntime().isEmpty());
            assertEquals("timing-denied ok", output.awaitLine("timing-denied "));
        }
    }

    private ProtosRootActorServiceSession open(Path entry, OutputStream output, TimingGrant timing)
            throws Exception {
        return ProtosRootActorServiceSession.open(
                CORE, entry, "service", List.of(), InputStream.nullInputStream(), output,
                OutputStream.nullOutputStream(), NetworkGrant.NONE, ResolverGrant.NONE,
                EntropyGrant.NONE, ClockGrant.NONE, ExecutionGrant.NONE, timing);
    }

    private Path write(String name, String contents) throws Exception {
        Path file = directory.resolve(name);
        Files.writeString(file, contents, StandardCharsets.UTF_8);
        return file;
    }
}
