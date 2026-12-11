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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.guillermomolina.protos.runtime.ProtosPathValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtosCapturedFilesystemCustodyTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @TempDir Path selectedRoot;

    @Test
    void selectedRootIsCapturedOnceAndRematerializedAcrossActorDomains() throws Exception {
        Files.writeString(
                selectedRoot.resolve("package.toml"),
                "manifest-version = 1\n[package]\nid = \"pkg\"\nversion = \"1.0.0\"\n",
                StandardCharsets.UTF_8);
        Path payload = selectedRoot.resolve("Payload.protos");
        Files.writeString(payload, "before", StandardCharsets.UTF_8);

        try (ProtosNioReadOnlyTreeFilesystemBackend probe =
                new ProtosNioReadOnlyTreeFilesystemBackend(selectedRoot)) {
            assumeTrue(
                    probe.secureConfinementAvailable(),
                    "host provider has no SecureDirectoryStream");
        }

        ProtosPrelude toolPrelude = core();
        ProtosActivation toolActivation = toolPrelude.newModuleActivation();
        ProtosPrelude applicationPrelude = core();
        ProtosActivation applicationActivation = applicationPrelude.newModuleActivation();
        assertNotSame(toolActivation.executionDomain(), applicationActivation.executionDomain());

        ProtosCapturedFilesystemCustody custody =
                ProtosCapturedFilesystemCustody.captureSelectedRoot(selectedRoot);
        try {
            ProtosFilesystemValue toolView = custody.materialize(toolActivation);

            Files.delete(payload);

            ProtosFilesystemValue applicationView = custody.materialize(applicationActivation);
            assertNotSame(toolView, applicationView);
            // D171: host-provisioned captured views are ordinary read-only Filesystems that
            // cannot mint further captures.
            assertEquals(
                    Set.of("open", "replace", "remove", "entries"),
                    toolView.localSlotsSnapshot().keySet());
            assertFalse(applicationView.hasLocalSlot("captureTree"));
            // D241-B: each captured view binds the source open to its own Actor-local flow.
            for (ProtosFilesystemValue view : List.of(toolView, applicationView)) {
                com.guillermomolina.protos.runtime.ProtosClosureValue open =
                        assertInstanceOf(
                                com.guillermomolina.protos.runtime.ProtosClosureValue.class,
                                view.readLocalSlot("open").orElseThrow());
                assertTrue(open.nativeBody().isEmpty(), "captured open is source-backed");
                assertTrue(open.definition() != null, "captured open keeps its definition");
            }
            assertNotSame(toolView.openFlowForRuntime(), applicationView.openFlowForRuntime());
            ProtosFutureValue writeOpen =
                    (ProtosFutureValue)
                            ProtosInvocation.invokeMessage(
                                    toolView,
                                    "open",
                                    List.of(
                                            path(toolPrelude, "Payload.protos"),
                                            Boolean.FALSE,
                                            Boolean.TRUE,
                                            Boolean.FALSE,
                                            Boolean.FALSE,
                                            Boolean.FALSE),
                                    toolActivation);
            assertTrue(
                    writeOpen.state() != ProtosFutureValue.State.RESOLVED,
                    "a captured view never gains write authority");
            assertEquals("before", readText(toolView, toolPrelude, toolActivation, "Payload.protos"));
            assertEquals(
                    "before",
                    readText(
                            applicationView,
                            applicationPrelude,
                            applicationActivation,
                            "Payload.protos"));
        } finally {
            custody.close();
        }

        assertThrows(
                IllegalStateException.class,
                () -> custody.materialize(applicationActivation));
    }

    @Test
    void hostCapturedFilesystemIsReadOnlySourceIndependentAndVerifyUseStableThroughProtos()
            throws Exception {
        Files.writeString(selectedRoot.resolve("stable.txt"), "before", StandardCharsets.UTF_8);
        Path nested = Files.createDirectory(selectedRoot.resolve("nested"));
        Files.writeString(nested.resolve("child.txt"), "nested-before", StandardCharsets.UTF_8);
        Path outside = Files.createTempFile("protos-i064-capture-link-", ".txt");
        try {
            try {
                Files.createSymbolicLink(selectedRoot.resolve("opaque-link"), outside);
            } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
                assumeTrue(false, "host cannot create symlink fixture");
            }
            try (ProtosNioReadOnlyTreeFilesystemBackend probe =
                    new ProtosNioReadOnlyTreeFilesystemBackend(selectedRoot)) {
                assumeTrue(
                        probe.secureConfinementAvailable(),
                        "host provider has no SecureDirectoryStream");
            }

            try (ProtosCapturedFilesystemCustody custody =
                    ProtosCapturedFilesystemCustody.captureSelectedRoot(selectedRoot)) {
                Files.writeString(
                        selectedRoot.resolve("stable.txt"), "after", StandardCharsets.UTF_8);
                Files.writeString(
                        nested.resolve("child.txt"), "nested-after", StandardCharsets.UTF_8);
                Files.delete(selectedRoot.resolve("opaque-link"));
                Files.writeString(
                        selectedRoot.resolve("after-only.txt"),
                        "after-only",
                        StandardCharsets.UTF_8);

                ProtosActivation activation =
                        new ProtosCoreBootstrap()
                                .bootstrap(
                                        CORE,
                                        new ProtosStandardLibraryModuleResolver(Path.of("protos", "lib")))
                                .newModuleActivation();
                activation.context().createLocalSlot("captured", custody.materialize(activation));
                assertSame(
                        Boolean.TRUE,
                        ProtosTestExecutionSupport.executeFileValueWithFreshModuleActivation(
                                Path.of("protos", "tests", "filesystem", "tree-capture-verify.protos"),
                                activation));
            }
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void rematerializedViewsUseSameCapturedBackendAndCloseReleasesExactlyOnce()
            throws Exception {
        RecordingCapturedBackend backend = new RecordingCapturedBackend();
        AtomicInteger releases = new AtomicInteger();
        ProtosCapturedFilesystemCustody custody =
                new ProtosCapturedFilesystemCustody(backend, releases::incrementAndGet);

        ProtosPrelude firstPrelude = core();
        ProtosActivation firstActivation = firstPrelude.newModuleActivation();
        ProtosPrelude secondPrelude = core();
        ProtosActivation secondActivation = secondPrelude.newModuleActivation();

        ProtosFilesystemValue first = custody.materialize(firstActivation);
        ProtosFilesystemValue second = custody.materialize(secondActivation);
        assertNotSame(first, second);

        assertResolved(
                ProtosInvocation.invokeMessage(
                        first,
                        "entries",
                        List.of(rootPath(firstPrelude)),
                        firstActivation));
        assertResolved(
                ProtosInvocation.invokeMessage(
                        second,
                        "entries",
                        List.of(rootPath(secondPrelude)),
                        secondActivation));
        assertEquals(2, backend.entriesCalls.get());

        custody.close();
        custody.close();
        assertEquals(1, releases.get());
        assertThrows(IllegalStateException.class, () -> custody.materialize(firstActivation));
    }

    @Test
    void capturedViewsObserveCapturedSizeButNoTimestampsOrMutations() throws Exception {
        Files.writeString(selectedRoot.resolve("five.txt"), "12345", StandardCharsets.UTF_8);
        Path nested = Files.createDirectory(selectedRoot.resolve("nested"));
        Files.writeString(nested.resolve("empty.txt"), "", StandardCharsets.UTF_8);
        try (ProtosNioReadOnlyTreeFilesystemBackend probe =
                new ProtosNioReadOnlyTreeFilesystemBackend(selectedRoot)) {
            assumeTrue(
                    probe.secureConfinementAvailable(),
                    "host provider has no SecureDirectoryStream");
        }
        ProtosPrelude prelude = core();
        ProtosActivation activation = prelude.newModuleActivation();
        try (ProtosCapturedFilesystemCustody custody =
                ProtosCapturedFilesystemCustody.captureSelectedRoot(selectedRoot)) {
            // Growth of the source after capture is never observed.
            Files.writeString(selectedRoot.resolve("five.txt"), "123456789", StandardCharsets.UTF_8);
            ProtosFilesystemValue view = custody.materialize(activation);
            ProtosFilesystemValue.LibraryBinding binding = view.libraryBindingForRuntime();
            assertTrue(binding.strictReads());
            assertFalse(binding.mutations(), "a captured tree never supports mutations");
            assertEquals(
                    Set.of("open", "replace", "remove", "entries"),
                    view.localSlotsSnapshot().keySet(),
                    "no public Filesystem surface is added");

            List<Object> file = rawMetadata(binding, activation, prelude, "five.txt");
            assertEquals(6, file.size());
            assertEquals("regular", ((com.guillermomolina.protos.runtime.ProtosStringValue) file.get(0)).value());
            assertEquals(5L, file.get(1));
            for (int index = 2; index < 6; index++) {
                assertSame(Boolean.FALSE, file.get(index), "captured timestamps are unavailable");
            }
            assertEquals(0L, rawMetadata(binding, activation, prelude, "nested", "empty.txt").get(1));
            List<Object> directory = rawMetadata(binding, activation, prelude, "nested");
            assertEquals("directory", ((com.guillermomolina.protos.runtime.ProtosStringValue) directory.get(0)).value());
            assertSame(Boolean.FALSE, directory.get(1));
            assertEquals("directory", ((com.guillermomolina.protos.runtime.ProtosStringValue) rawMetadata(binding, activation, prelude).get(0)).value());
            assertTrue(rawMetadata(binding, activation, prelude, "missing").isEmpty());

            // A regular file used as an intermediate component is a failure, not absence.
            ProtosFutureValue throughFile =
                    binding.observationFlow()
                            .metadata(
                                    activation,
                                    new ProtosPathValue(
                                            prelude.pathPrototype(), List.of("five.txt", "x")));
            assertEquals(ProtosFutureValue.State.FAILED, throughFile.state());
        }
    }

    private static List<Object> rawMetadata(
            ProtosFilesystemValue.LibraryBinding binding,
            ProtosActivation activation,
            ProtosPrelude prelude,
            String... components) {
        ProtosFutureValue future =
                binding.observationFlow()
                        .metadata(
                                activation,
                                new ProtosPathValue(prelude.pathPrototype(), List.of(components)));
        com.guillermomolina.protos.runtime.ProtosArrayValue array =
                assertInstanceOf(
                        com.guillermomolina.protos.runtime.ProtosArrayValue.class,
                        assertResolved(future).resolvedValue().orElseThrow());
        java.util.ArrayList<Object> values = new java.util.ArrayList<>();
        for (int index = 0; index < array.indexedSize(); index++) {
            values.add(array.indexedAt(index));
        }
        return values;
    }

    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE);
    }

    private static String readText(
            ProtosFilesystemValue filesystem,
            ProtosPrelude prelude,
            ProtosActivation activation,
            String name) {
        ProtosFutureValue opened =
                assertResolved(
                        ProtosInvocation.invokeMessage(
                                filesystem,
                                "open",
                                List.of(path(prelude, name)),
                                activation));
        ProtosObjectValue file =
                assertInstanceOf(ProtosObjectValue.class, opened.resolvedValue().orElseThrow());

        ProtosFutureValue read =
                assertResolved(
                        ProtosInvocation.invokeMessage(
                                file,
                                "read",
                                List.of(Long.valueOf(4096)),
                                activation));
        ProtosBytesValue bytes =
                assertInstanceOf(ProtosBytesValue.class, read.resolvedValue().orElseThrow());
        byte[] raw = new byte[bytes.indexedSize()];
        for (int index = 0; index < raw.length; index++) {
            long octet = org.junit.jupiter.api.Assertions.assertInstanceOf(
                    Long.class, bytes.indexedAt(index)).longValue();
            raw[index] = (byte) octet;
        }

        assertResolved(ProtosInvocation.invokeMessage(file, "close", List.of(), activation));
        return new String(raw, StandardCharsets.UTF_8);
    }

    private static ProtosFutureValue assertResolved(Object value) {
        ProtosFutureValue future = assertInstanceOf(ProtosFutureValue.class, value);
        assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
        return future;
    }

    private static ProtosPathValue rootPath(ProtosPrelude prelude) {
        return new ProtosPathValue(prelude.pathPrototype(), List.of());
    }

    private static ProtosPathValue path(ProtosPrelude prelude, String name) {
        return new ProtosPathValue(
                prelude.pathPrototype(), List.of(name));
    }

    private static final class RecordingCapturedBackend
            implements ProtosStandardFilesystemProtocol.CapturedBackend {
        private final AtomicInteger entriesCalls = new AtomicInteger();

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemTreeObservationFlow.Cancellation entries(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
            entriesCalls.incrementAndGet();
            completion.succeeded(List.of());
            return () -> {};
        }
    }
}
