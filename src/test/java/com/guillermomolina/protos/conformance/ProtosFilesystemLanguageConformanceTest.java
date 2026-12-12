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
package com.guillermomolina.protos.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.cli.ProtosCli;
import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import com.guillermomolina.protos.execution.ProtosNioConfinedFilesystemBackend;
import com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver;
import com.guillermomolina.protos.execution.ProtosTestExecutionSupport;
import com.guillermomolina.protos.execution.ProtosStandardFilesystemProtocol;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtosFilesystemLanguageConformanceTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path CASE_ROOT =
            Path.of("protos", "tests", "filesystem");

    @TempDir Path authorityRoot;

    @Test
    void replaceIsVisibleThroughOrdinaryProtosAndResolvesToTheExactFilesystem() throws Exception {
        Path source = Files.writeString(
                authorityRoot.resolve("source"), "new", StandardCharsets.UTF_8);
        Path target = authorityRoot.resolve("target");

        try (Fixture fixture = fixture(Set.of("source", "target"))) {
            assertSame(
                    Boolean.TRUE,
                    execute("replace-resolves-exact-receiver.protos", fixture.activation()));

            assertTrue(Files.notExists(source, LinkOption.NOFOLLOW_LINKS));
            assertEquals("new", Files.readString(target, StandardCharsets.UTF_8));
        }
    }

    @Test
    void removeIsVisibleThroughOrdinaryProtosAndResolvesToTheExactFilesystem() throws Exception {
        Path entry = Files.writeString(
                authorityRoot.resolve("entry"), "x", StandardCharsets.UTF_8);

        try (Fixture fixture = fixture(Set.of("entry"))) {
            assertSame(
                    Boolean.TRUE,
                    execute("remove-resolves-exact-receiver.protos", fixture.activation()));

            assertTrue(Files.notExists(entry, LinkOption.NOFOLLOW_LINKS));
        }
    }

    @Test
    void distinctNamespaceInvocationsProduceFreshFutureIdentitiesFromProtos() throws Exception {
        Path first = Files.writeString(
                authorityRoot.resolve("first"), "1", StandardCharsets.UTF_8);
        Path second = Files.writeString(
                authorityRoot.resolve("second"), "2", StandardCharsets.UTF_8);

        try (Fixture fixture = fixture(Set.of("first", "second"))) {
            assertSame(
                    Boolean.TRUE,
                    execute("fresh-namespace-futures.protos", fixture.activation()));

            assertTrue(Files.notExists(first, LinkOption.NOFOLLOW_LINKS));
            assertTrue(Files.notExists(second, LinkOption.NOFOLLOW_LINKS));
        }
    }

    @Test
    void mutableAuthorityRejectionSurfacesAsStandardIOErrorWithoutEffect() throws Exception {
        Path forbidden = Files.writeString(
                authorityRoot.resolve("forbidden"), "keep", StandardCharsets.UTF_8);

        try (Fixture fixture = fixture(Set.of("allowed"))) {
            ProtosSignalException signal =
                    assertThrows(
                            ProtosSignalException.class,
                            () -> execute("forbidden-remove-io-error.protos", fixture.activation()));

            assertSame(
                    ProtosCoreErrors.prototype(
                            fixture.activation(), ProtosCoreErrors.StandardError.I_O_ERROR),
                    signal.error().parent().orElseThrow());
            assertEquals("keep", Files.readString(forbidden, StandardCharsets.UTF_8));
        }
    }

    @Test
    void hardLinkAliasesRemainANamespaceNoOpThroughTheProtosSurface() throws Exception {
        Path source = Files.writeString(
                authorityRoot.resolve("source"), "same", StandardCharsets.UTF_8);
        Path target = authorityRoot.resolve("target");
        try {
            Files.createLink(target, source);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            assumeTrue(false, "host cannot create hard-link alias fixture");
        }

        try (Fixture fixture = fixture(Set.of("source", "target"))) {
            assertSame(
                    Boolean.TRUE,
                    execute("hardlink-alias-noop.protos", fixture.activation()));

            assertTrue(Files.exists(source, LinkOption.NOFOLLOW_LINKS));
            assertTrue(Files.exists(target, LinkOption.NOFOLLOW_LINKS));
            assertTrue(Files.isSameFile(source, target));
        }
    }

    @Test
    void finalSymlinkSourceIsMovedAsItsEntryRatherThanFollowedThroughProtos() throws Exception {
        Path outside = Files.createTempFile("protos-i021c-outside-", ".txt");
        try {
            Files.writeString(outside, "outside", StandardCharsets.UTF_8);
            Path source = authorityRoot.resolve("source");
            Path target = authorityRoot.resolve("target");
            try {
                Files.createSymbolicLink(source, outside.toAbsolutePath());
            } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
                assumeTrue(false, "host cannot create symlink fixture");
            }

            try (Fixture fixture = fixture(Set.of("source", "target"))) {
                assertSame(
                        Boolean.TRUE,
                        execute("symlink-source-not-followed.protos", fixture.activation()));

                assertTrue(Files.notExists(source, LinkOption.NOFOLLOW_LINKS));
                assertTrue(Files.isSymbolicLink(target));
                assertEquals(outside.toAbsolutePath(), Files.readSymbolicLink(target));
                assertEquals("outside", Files.readString(outside, StandardCharsets.UTF_8));
            }
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void nonRecursiveRemovalFailureSurfacesAsIOErrorAndPreservesDescendants() throws Exception {
        Path directory = Files.createDirectory(authorityRoot.resolve("directory"));
        Path child =
                Files.writeString(directory.resolve("child"), "x", StandardCharsets.UTF_8);

        try (Fixture fixture = fixture(Set.of("directory"))) {
            ProtosSignalException signal =
                    assertThrows(
                            ProtosSignalException.class,
                            () -> execute("nonrecursive-remove-io-error.protos", fixture.activation()));

            assertSame(
                    ProtosCoreErrors.prototype(
                            fixture.activation(), ProtosCoreErrors.StandardError.I_O_ERROR),
                    signal.error().parent().orElseThrow());
            assertTrue(Files.exists(directory, LinkOption.NOFOLLOW_LINKS));
            assertEquals("x", Files.readString(child, StandardCharsets.UTF_8));
        }
    }

    // ----- std:io/files (D276-L2-R1) through actual Protos source -----

    @Test
    void filesLibraryRefusesProvidersWithoutStrongerGuaranteesBeforeAnyEffect() throws Exception {
        Files.writeString(authorityRoot.resolve("existing.txt"), "kept", StandardCharsets.UTF_8);
        try (Fixture fixture = fixture(
                Set.of("existing.txt"),
                Set.of("new.bin", "new.txt", "copy.txt"),
                Set.of("existing.txt", "made", "new.bin", "new.txt", "copy.txt", "tree"))) {
            assertSame(
                    Boolean.TRUE,
                    ProtosTestExecutionSupport.executeFileValue(
                            CASE_ROOT.resolve("library/files-unsupported-provider.protos"),
                            fixture.activation()));
        }
        assertEquals("kept", Files.readString(authorityRoot.resolve("existing.txt")));
        for (String absent : List.of("made", "new.bin", "new.txt", "copy.txt", "tree")) {
            assertTrue(Files.notExists(authorityRoot.resolve(absent), LinkOption.NOFOLLOW_LINKS));
        }
    }

    @Test
    void filesLibraryOperationsOverTheConfinedGrant() throws Exception {
        Path root = Files.createDirectories(authorityRoot.resolve("grant"));
        Files.writeString(root.resolve("existing.txt"), "kept", StandardCharsets.UTF_8);
        Path outside = Files.createDirectories(authorityRoot.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "secret", StandardCharsets.UTF_8);
        createSymlinkOrSkip(root.resolve("outside-link"), outside);
        CliResult result = runGranted(root, "files-operations.protos");
        assertEquals(0, result.code(), result.stderr());
        assertEquals("ok\n", result.stdout());
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
        try (Stream<Path> entries = Files.list(outside)) {
            assertEquals(List.of(outside.resolve("secret.txt")), entries.toList());
        }
        assertEquals("kept", Files.readString(root.resolve("existing.txt")));
    }

    /**
     * D280-P2: the same {@code std:io/files} program over the portable ordinary grant. The
     * library algorithms are the Protos ones; only the authorized host backend differs, and the
     * link below the grant is still never traversed.
     */
    @Test
    void filesLibraryOperationsOverThePortableGrant() throws Exception {
        Path root = Files.createDirectories(authorityRoot.resolve("portable"));
        Files.writeString(root.resolve("existing.txt"), "kept", StandardCharsets.UTF_8);
        Path outside = Files.createDirectories(authorityRoot.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "secret", StandardCharsets.UTF_8);
        createSymlinkOrSkip(root.resolve("outside-link"), outside);
        CliResult result = runPortable(root, "files-operations.protos");
        assertEquals(0, result.code(), result.stderr());
        assertEquals("ok\n", result.stdout());
        assertEquals("", result.stderr(), "an explicit mode prints no migration notice");
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
        try (Stream<Path> entries = Files.list(outside)) {
            assertEquals(List.of(outside.resolve("secret.txt")), entries.toList());
        }
        assertEquals("kept", Files.readString(root.resolve("existing.txt")));
    }

    @Test
    void decodedArchiveExtractionUsesNestedAndExclusiveCreation() throws Exception {
        Path root = Files.createDirectories(authorityRoot.resolve("grant"));
        Path outside = Files.createDirectories(authorityRoot.resolve("outside"));
        createSymlinkOrSkip(root.resolve("outside-link"), outside);
        CliResult result = runGranted(root, "files-zip-extraction.protos");
        assertEquals(0, result.code(), result.stderr());
        assertEquals("ok\n", result.stdout());
        try (Stream<Path> entries = Files.list(outside)) {
            assertEquals(0, entries.count(), "nothing was extracted through the link");
        }
        assertTrue(Files.notExists(authorityRoot.resolve("escape.txt")));
        assertEquals("hello", Files.readString(root.resolve("out/readme.txt")));
    }

    @Test
    void filesLibraryTemporaryResourcesAndTimestampsOverTheConfinedGrant() throws Exception {
        Path root = Files.createDirectories(authorityRoot.resolve("grant"));
        Files.createDirectories(root.resolve("staging"));
        Path outside = Files.createDirectories(authorityRoot.resolve("outside"));
        createSymlinkOrSkip(root.resolve("outside-link"), outside);
        // Independent host probes decide what the provider must store exactly.
        Path probes = Files.createDirectories(authorityRoot.resolve("probes"));
        if (hostStoresExactly(
                probes,
                java.time.Instant.ofEpochSecond(1_000_000_000L, 123_456_789L),
                java.time.Instant.ofEpochSecond(2_000_000_000L, 987_654_321L))) {
            Files.writeString(root.resolve("exact-times"), "");
        }
        if (hostStoresExactly(
                probes,
                java.time.Instant.ofEpochSecond(-1L, 999_999_999L),
                java.time.Instant.ofEpochSecond(-2L, 999_999_999L))) {
            Files.writeString(root.resolve("pre-epoch-times"), "");
        }
        CliResult result = runGranted(root, "files-temporary-and-times.protos", "--allow-entropy");
        assertEquals(0, result.code(), result.stderr());
        assertEquals("ok\n", result.stdout());
        try (Stream<Path> entries = Files.list(outside)) {
            assertEquals(0, entries.count(), "nothing was created through the link");
        }
        try (Stream<Path> entries = Files.list(root.resolve("staging"))) {
            assertEquals(0, entries.count(), "the caller removed every temporary entry");
        }
    }

    /** Independent host timestamp probe shared with the Linux backend tests. */
    private static boolean hostStoresExactly(
            Path directory, java.time.Instant accessed, java.time.Instant modified) {
        return com.guillermomolina.protos.execution
                .ProtosLinuxConfinedFilesystemTestSupport.hostStoresExactly(
                        directory, accessed, modified);
    }

    @Test
    void filesLibraryComposesAndDecomposesExactIntegerTimestamps() throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE, new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue filesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(), activation, new SyntheticMetadata());
        RecordingTimes times = new RecordingTimes();
        ProtosObjectValue file =
                com.guillermomolina.protos.execution.ProtosStandardFileProtocol.create(
                        prelude.bytesPrototypeForRuntime(),
                        activation,
                        times,
                        new ProtosFileFlow.Capabilities(false, true, false, false, false, false));
        activation.context().createLocalSlot("filesystem", filesystem);
        activation.context().createLocalSlot("file", file);

        assertSame(
                Boolean.TRUE,
                ProtosTestExecutionSupport.executeFileValue(
                        CASE_ROOT.resolve("library/files-timestamp-decomposition.protos"),
                        activation));
        assertEquals(
                List.of(
                        List.of(0L, 0L, -1L, 999_999_999L),
                        List.of(-1L, 999_999_999L, 0L, 0L),
                        List.of(-1L, 0L, -2L, 999_999_999L),
                        List.of(-2L, 999_999_999L, -1L, 0L),
                        List.of(9_223_372_036L, 854_775_808L, 0L, 0L),
                        List.of(0L, 0L, 9_223_372_036L, 854_775_808L),
                        List.of(Long.MIN_VALUE, 0L, Long.MAX_VALUE, 999_999_999L)),
                times.received,
                "only representable timestamps reach the resource, decomposed exactly");
    }

    /** Strict-read provider whose metadata is synthetic native timespec components. */
    private static final class SyntheticMetadata
            implements ProtosStandardFilesystemProtocol.Backend {
        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemTreeObservationFlow.Cancellation metadata(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
            ProtosFilesystemTreeObservationFlow.EntryKind regular =
                    ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR;
            switch (path.components().get(0)) {
                case "negative" ->
                        completion.succeeded(
                                new ProtosFilesystemTreeObservationFlow.Metadata(
                                        regular, 0L, null, null, -1L, 999_999_999L));
                case "large" ->
                        completion.succeeded(
                                new ProtosFilesystemTreeObservationFlow.Metadata(
                                        regular,
                                        0L,
                                        Long.MIN_VALUE,
                                        0L,
                                        9_223_372_036L,
                                        854_775_808L));
                case "unavailable" ->
                        completion.succeeded(
                                new ProtosFilesystemTreeObservationFlow.Metadata(
                                        regular, 0L, null, null, null, null));
                default -> completion.absent();
            }
            return () -> {};
        }

        @Override
        public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
            return ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS;
        }
    }

    /** Writable timestamp resource recording the exact native components it receives. */
    private static final class RecordingTimes
            implements ProtosFileFlow.WritableResource, ProtosFileFlow.TimestampResource {
        private final List<List<Long>> received = new ArrayList<>();

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            completion.failed(0);
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation setTimes(
                long accessedSeconds,
                long accessedNanoseconds,
                long modifiedSeconds,
                long modifiedNanoseconds,
                ProtosFileFlow.ChangeCompletion completion) {
            received.add(
                    List.of(accessedSeconds, accessedNanoseconds, modifiedSeconds, modifiedNanoseconds));
            if (completion.commitChange()) {
                completion.succeeded();
            } else {
                completion.failed();
            }
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }

    private record CliResult(int code, String stdout, String stderr) {}

    private static final String REINFORCED_MODE = "--filesystem-mode=reinforced";

    /** Runs one library fixture under the explicitly selected portable ordinary grant. */
    private static CliResult runPortable(Path root, String file) {
        return runCli(
                "--allow-filesystem=" + root,
                "--filesystem-mode=portable",
                CASE_ROOT.resolve("library").resolve(file).toAbsolutePath().toString());
    }

    /**
     * Runs one library fixture under the explicitly selected reinforced kernel-confined grant, or
     * reports an admission skip.
     */
    private static CliResult runGranted(Path root, String file, String... grants) {
        CliResult probe =
                runCli("--allow-filesystem=" + root, REINFORCED_MODE, "-e", "null");
        assumeTrue(
                probe.code() == 0,
                "ADMISSION: host cannot provide the confinement primitives: " + probe.stderr());
        List<String> arguments = new ArrayList<>();
        arguments.add("--allow-filesystem=" + root);
        arguments.add(REINFORCED_MODE);
        arguments.addAll(List.of(grants));
        arguments.add(CASE_ROOT.resolve("library").resolve(file).toAbsolutePath().toString());
        return runCli(arguments.toArray(String[]::new));
    }

    private static CliResult runCli(String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                arguments,
                                new ByteArrayInputStream(new byte[0]),
                                new PrintStream(out),
                                new PrintStream(err));
        return new CliResult(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void createSymlinkOrSkip(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            assumeTrue(false, "host cannot create symlink fixture");
        }
    }

    private Fixture fixture(Set<String> mutableDirectChildren) throws Exception {
        return fixture(Set.of(), Set.of(), mutableDirectChildren);
    }

    private Fixture fixture(
            Set<String> readableDirectChildren,
            Set<String> writableDirectChildren,
            Set<String> mutableDirectChildren) throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                CORE,
                                new ProtosStandardLibraryModuleResolver(
                                        STANDARD_LIBRARY));
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosNioConfinedFilesystemBackend backend =
                new ProtosNioConfinedFilesystemBackend(
                        authorityRoot,
                        readableDirectChildren,
                        writableDirectChildren,
                        mutableDirectChildren);
        if (!backend.secureNamespaceConfinementAvailable()) {
            backend.close();
            assumeTrue(false, "host provider has no SecureDirectoryStream");
        }

        ProtosObjectValue rawFilesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(), activation, backend);
        ProtosFilesystemValue filesystem =
                assertInstanceOf(ProtosFilesystemValue.class, rawFilesystem);
        activation.context().createLocalSlot("filesystem", filesystem);
        return new Fixture(activation, backend);
    }

    private static Object execute(String file, ProtosActivation activation) throws IOException {
        return ProtosTestExecutionSupport.evaluateFile(CASE_ROOT.resolve(file), activation);
    }

    private record Fixture(
            ProtosActivation activation, ProtosNioConfinedFilesystemBackend backend)
            implements AutoCloseable {
        @Override
        public void close() throws IOException {
            backend.close();
        }
    }
}
