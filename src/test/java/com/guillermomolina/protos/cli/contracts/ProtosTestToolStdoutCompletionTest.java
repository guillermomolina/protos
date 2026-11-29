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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosBundledToolModuleResolver;
import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.execution.ProtosStandaloneProcessBootstrap;
import com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver;
import com.guillermomolina.protos.execution.ProtosTestExecutionSupport;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosByteIoFlow;
import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessStandardStreamBinding;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * DIST003-D1 regression for the Test Tool stdout contract.
 *
 * <p>The bundled Test Tool module must complete both stdout marker writes before it returns its
 * final outcome; otherwise the CLI terminates the session and the pending writes are lost. The
 * exact awaited statement shape is exercised below through the same host machinery the production
 * module uses without recursively executing the repository Protos corpus from the Java test lane.
 */
final class ProtosTestToolStdoutCompletionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "test");
    private static final Path SHARED_ROOT = Path.of("protos", "tools", "shared");

    /** The Process standard-stream single-write retained-byte admission capacity. */
    private static final int SINGLE_WRITE_ADMISSION_BYTES = 1_048_576;

    /*
     * PERF048-A: the fewest records whose serialized listing slightly exceeds the single-write
     * admission capacity while every encoded scalar (each ref) stays well below it.
     */
    private static final int LARGE_LISTING_RECORDS = 3;
    private static final int LARGE_SELECTOR_PADDING = 120_000;

    private static final String BOOTSTRAP_MARKER = "Protos test tool bootstrap";
    private static final String EXPECTED_STDOUT = BOOTSTRAP_MARKER + "\ntest\n";

    /*
     * The exact final statements of protos/tools/test/Main.protos: construct the stdout TextWriter,
     * await both marker writes, then yield the module value. Keeping the awaited write shape here
     * lets the completion and failure mechanics be exercised without rerunning the full corpus.
     */
    private static final String MARKER_TAIL =
            """
            writer: TextWriter(process.stdout(), process.stdoutEncoding())
            writer.writeLine("Protos test tool bootstrap").value()
            writer.writeLine(process.args()[0]).value()
            null
            """;

    private static final ProtosEnvironmentValue.NativeNameDomain EXACT_ENVIRONMENT_DOMAIN =
            new ProtosEnvironmentValue.NativeNameDomain() {
                @Override
                public boolean sameCapturedName(String left, String right) {
                    return left.equals(right);
                }

                @Override
                public boolean isQueryRepresentable(String name) {
                    return !name.contains("=") && name.indexOf('\0') < 0;
                }

                @Override
                public boolean matchesQuery(String captured, String query) {
                    return captured.equals(query);
                }
            };

    @Test
    void moduleCannotTerminateBeforeMarkerWritesComplete() throws Exception {
        GatedWriteBackend stdout = new GatedWriteBackend();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ProtosExecutionOutcome> pending =
                    executor.submit(() -> executeMarkerTail(stdout));

            assertTrue(
                    stdout.firstWriteStarted.await(30, TimeUnit.SECONDS),
                    "first marker write never reached the stdout backend");
            // Only the test holds the write completion: while it is pending, the module must
            // remain suspended in its awaited write and cannot return its final outcome.
            assertFalse(pending.isDone(), "module terminated before its marker writes completed");

            stdout.release();

            ProtosExecutionOutcome outcome = pending.get(30, TimeUnit.SECONDS);
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    outcome.state(),
                    () -> "marker tail outcome=" + outcome.state() + ", error=" + outcome.error());
            assertEquals(EXPECTED_STDOUT, stdout.captured(StandardCharsets.UTF_8));
        } finally {
            stdout.release();
            executor.shutdownNow();
        }
    }

    @Test
    void markerWriteFailureIsNotSilentlyDiscarded() throws Exception {
        ProtosExecutionOutcome outcome = executeMarkerTail(new FailingWriteBackend());

        assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
        assertNotNull(outcome.error(), "failed marker write must carry the stored Error");
    }

    /**
     * BUG043 / PERF048-A: the real {@code CaseSelection.writeListing} publishes a listing larger
     * than the single-write admission capacity completely through the real Process stdout binding
     * and {@code TextWriter}. References are independently constructed canonical V1 spellings
     * supplied as fixture data; CaseRef encoding correctness is owned by the small CaseSelection
     * component tests.
     */
    @Test
    void largeListingIsPublishedCompletelyThroughRealStdout() throws Exception {
        StringBuilder suite = new StringBuilder();
        StringBuilder references = new StringBuilder();
        StringBuilder expected =
                new StringBuilder("{\"schema\":\"protos.test.cases/v1\",\"cases\":[");
        String path = "large-listing.protos";
        String padding = "x".repeat(LARGE_SELECTOR_PADDING);
        List<String> displays = new ArrayList<>();
        for (int index = 0; index < LARGE_LISTING_RECORDS; index++) {
            String selector = "record " + index + " " + padding;
            String payload = "[[\"corpus\",\"" + path + "\"],\"" + selector + "\"]";
            String ref =
                    "v1." + HexFormat.of().formatHex(payload.getBytes(StandardCharsets.UTF_8));
            assertTrue(ref.length() < SINGLE_WRITE_ADMISSION_BYTES);
            String display = "corpus:" + path + "::" + selector;
            displays.add(display);
            if (index > 0) {
                suite.append(",\n");
                references.append(",\n");
                expected.append(',');
            }
            suite.append("TestValue(\"").append(selector).append("\", body)");
            references.append('"').append(ref).append('"');
            expected.append("{\"ref\":\"").append(ref)
                    .append("\",\"display\":\"").append(display).append("\"}");
        }
        expected.append("]}\n");
        byte[] expectedBytes = expected.toString().getBytes(StandardCharsets.UTF_8);
        assertTrue(expectedBytes.length > SINGLE_WRITE_ADMISSION_BYTES);

        String fixture =
                """
                Discovery: import("./Discovery.protos")
                Selection: import("./CaseSelection.protos")
                TestValue: import("std:test/test")
                calls: { value: 0 }
                body: () => {
                    calls.value = calls.value + 1
                    Error().signal()
                }
                projection: Discovery.projectionFromModule(Array("corpus", "%s"), {
                    tests: Array(
                %s
                    )
                })
                references: Array(
                %s
                )
                writer: TextWriter(process.stdout(), process.stdoutEncoding())
                Selection.writeListing(Array(projection), references, writer)
                writer.writeText("\\n").value()
                calls.value == 0
                """
                        .formatted(path, suite, references);

        GatedWriteBackend stdout = new GatedWriteBackend();
        stdout.release();
        ProtosExecutionOutcome outcome = executeBundledToolSource(fixture, stdout);

        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "large listing outcome=" + outcome.state() + ", error=" + outcome.error());
        assertEquals(Boolean.TRUE, outcome.value(), "a Test body was executed");
        byte[] actual = stdout.capturedBytes();
        assertTrue(stdout.writes() > 1, "listing must be published through several writes");
        org.junit.jupiter.api.Assertions.assertArrayEquals(expectedBytes, actual);
        String text = new String(actual, StandardCharsets.UTF_8);
        int previous = -1;
        for (String display : displays) {
            int position = text.indexOf("\"display\":\"" + display + "\"");
            assertTrue(position > previous, "listing record order");
            previous = position;
        }
        assertTrue(text.endsWith("]}\n"));
    }

    /**
     * Executes guest source as a bundled Test Tool SOURCE module over the real standalone Process
     * activation, keeping its context, Actor module state and execution domain, as the CLI does
     * for bundled-tool entries.
     */
    private static ProtosExecutionOutcome executeBundledToolSource(
            String source, ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend)
            throws IOException {
        ProtosBundledToolModuleResolver resolver =
                new ProtosBundledToolModuleResolver(
                        "test",
                        TOOL_ROOT,
                        SHARED_ROOT,
                        new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, resolver);
        ProtosActivation processActivation =
                createProcess(prelude, stdoutBackend).activation();
        ProtosActivation activation =
                prelude.newModuleActivation(
                        processActivation.actorModuleState(),
                        ProtosModuleKey.source("bundled-tool:test/PERF048LargeListing.protos"),
                        processActivation.context(),
                        processActivation.executionDomain());
        return ProtosTestExecutionSupport.execute(source, activation);
    }

    private static ProtosExecutionOutcome executeMarkerTail(
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend)
            throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        return ProtosTestExecutionSupport.execute(
                MARKER_TAIL, createProcess(prelude, stdoutBackend).activation());
    }

    private static ProtosStandaloneProcessBootstrap.Result createProcess(
            ProtosPrelude prelude,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend) {
        ProtosEncodingValue utf8 =
                (ProtosEncodingValue)
                        prelude.encodingPrototype()
                                .readLocalSlot("UTF8")
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "Core Encoding.UTF8 is missing"));
        return ProtosStandaloneProcessBootstrap.create(
                        prelude,
                        List.of("test"),
                        EXACT_ENVIRONMENT_DOMAIN,
                        List.of(),
                        null,
                        stdoutBackend,
                        null,
                        utf8,
                        utf8,
                        utf8,
                        null);
    }

    private static final class GatedWriteBackend
            implements ProtosProcessStandardStreamBinding.WritableBackend {
        private final Object lock = new Object();
        private final CountDownLatch firstWriteStarted = new CountDownLatch(1);
        private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        private final List<ProtosByteIoFlow.WriteCompletion> pending = new ArrayList<>();
        private boolean released;
        private int writes;

        @Override
        public ProtosByteIoFlow.Cancellation write(
                byte[] bytes, ProtosByteIoFlow.WriteCompletion completion) {
            firstWriteStarted.countDown();
            synchronized (lock) {
                captured.writeBytes(bytes);
                writes++;
                if (released) {
                    completion.succeeded();
                } else {
                    pending.add(completion);
                }
            }
            return () -> {};
        }

        void release() {
            synchronized (lock) {
                released = true;
                for (ProtosByteIoFlow.WriteCompletion completion : pending) {
                    completion.succeeded();
                }
                pending.clear();
            }
        }

        String captured(Charset charset) {
            synchronized (lock) {
                return captured.toString(charset);
            }
        }

        byte[] capturedBytes() {
            synchronized (lock) {
                return captured.toByteArray();
            }
        }

        int writes() {
            synchronized (lock) {
                return writes;
            }
        }
    }

    private static final class FailingWriteBackend
            implements ProtosProcessStandardStreamBinding.WritableBackend {
        @Override
        public ProtosByteIoFlow.Cancellation write(
                byte[] bytes, ProtosByteIoFlow.WriteCompletion completion) {
            completion.failed(0);
            return () -> {};
        }
    }
}
