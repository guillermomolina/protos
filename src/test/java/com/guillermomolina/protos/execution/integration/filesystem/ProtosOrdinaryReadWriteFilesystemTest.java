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

import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.options;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.path;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.read;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.readFails;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.readText;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.size;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.truncate;
import static com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.Opened;
import com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport.Written;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I194 (D280-P2) portable ordinary controlled-namespace writable Filesystem custody.
 *
 * <p>Library semantics are asserted by guest {@code std:io/files} and Core code running against
 * an authentic capability over the ordinary backend. Java drives the host fixture and the open
 * cases that need a deterministic commitment interleaving: a competing creator is injected inside
 * the commitment boundary, never by timing. These cases depend only on the host's default
 * provider, never on the reinforced Linux primitives; POSIX-only fixtures (links, FIFOs,
 * permissions) are explicit admissions.
 */
final class ProtosOrdinaryReadWriteFilesystemTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");

    private static final String PRELUDE =
            """
            Assertions: import("std:test/assertions")
            Files: import("std:io/files")
            Paths: import("std:io/paths")
            p: (text) => { Paths.parse(text) }
            ioError: (body) => {
                failure: Assertions.signals(IOError, body)
                Assertions.require(failure.parent() === IOError)
                null
            }
            """;

    private static ProtosPrelude prelude;

    @TempDir Path root;

    @BeforeAll
    static void bootstrapCore() throws Exception {
        prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(CORE, new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
    }

    private ProtosOrdinaryTreeFilesystemBackend provision() throws IOException {
        return ProtosOrdinaryTreeFilesystemBackend.provisionWritable(root);
    }

    private static ProtosActivation bind(
            String slot,
            ProtosStandardFilesystemProtocol.Backend backend,
            ProtosActivation activation) {
        ProtosFilesystemValue filesystem =
                assertInstanceOf(
                        ProtosFilesystemValue.class,
                        ProtosStandardFilesystemProtocol.createCapability(
                                prelude.bytesPrototypeForRuntime(), activation, backend));
        activation.context().createLocalSlot(slot, filesystem);
        return activation;
    }

    private static void requireCompleted(
            String body, ProtosStandardFilesystemProtocol.Backend backend) {
        ProtosActivation activation = bind("filesystem", backend, prelude.newModuleActivation());
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(PRELUDE + body + "\ntrue\n", activation);
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "guest assertions failed: " + outcome.error());
        assertSame(Boolean.TRUE, outcome.value());
    }

    private static boolean posix() {
        return Path.of("").getFileSystem().getSeparator().equals("/");
    }

    private static boolean symbolicLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            return false;
        }
    }

    private static boolean mkfifo(Path fifo) {
        try {
            Process process = new ProcessBuilder("mkfifo", fifo.toString()).start();
            return process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException unavailable) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Synchronous open through the ordinary backend with the shared recording completion. */
    private static Opened open(
            ProtosOrdinaryTreeFilesystemBackend backend,
            ProtosFilesystemOpenOptions options,
            Opened completion,
            String... components) {
        backend.open(path(components), options, completion);
        return completion.awaited();
    }

    private static Opened open(
            ProtosOrdinaryTreeFilesystemBackend backend,
            ProtosFilesystemOpenOptions options,
            String... components) {
        return open(backend, options, new Opened(true), components);
    }

    /** Commits like {@link Opened}, after running {@code competitor} inside the boundary. */
    private static final class Competing extends Opened {
        private final Runnable competitor;
        int effects;

        Competing(Runnable competitor) {
            super(true);
            this.competitor = competitor;
        }

        @Override
        public ProtosFilesystemOpenFlow.EffectOutcome commitPortableEffect(
                ProtosFilesystemOpenFlow.OpenEffect effect) {
            if (effects++ == 0) {
                competitor.run();
            }
            return super.commitPortableEffect(effect);
        }
    }

    private static String observe(ProtosOrdinaryTreeFilesystemBackend backend, String... names) {
        String[] outcome = new String[1];
        backend.metadata(
                new ProtosPathComponents(List.of(names)),
                new ProtosFilesystemTreeObservationFlow.MetadataCompletion() {
                    @Override
                    public void succeeded(ProtosFilesystemTreeObservationFlow.Metadata metadata) {
                        outcome[0] = metadata.kind().name();
                    }

                    @Override
                    public void absent() {
                        outcome[0] = "absent";
                    }

                    @Override
                    public void failed() {
                        outcome[0] = "failed";
                    }
                });
        assertNotNull(outcome[0]);
        return outcome[0];
    }

    // ----- authority -----

    @Test
    void writableGrantDeclaresMutationsButNeverPublication() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assertTrue(backend.writableAuthority());
            assertSame(ProtosStandardFilesystemProtocol.LibrarySupport.MUTATIONS,
                    backend.librarySupport());
            assertFalse(backend.supportsPublication(), "no publication assurance exists");
            String[] profile = new String[1];
            backend.pathProfile(
                    path("x"),
                    new ProtosFilesystemTreeObservationFlow.ProfileCompletion() {
                        @Override
                        public void succeeded(ProtosFilesystemTreeObservationFlow.Profile ignored) {
                            profile[0] = "succeeded";
                        }

                        @Override
                        public void failed() {
                            profile[0] = "failed";
                        }
                    });
            assertEquals("failed", profile[0]);
        }
    }

    @Test
    void rootAdmissionRefusesInvalidRoots() throws Exception {
        assertThrows(IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(root.resolve("missing")));
        Path file = Files.writeString(root.resolve("file"), "x");
        assertThrows(IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(file));
        assertThrows(IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(Path.of("relative")));
        assertThrows(IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(
                        Path.of(root + "/./nested")));
        Path directory = Files.createDirectories(root.resolve("real"));
        Path link = root.resolve("root-link");
        assumeTrue(symbolicLink(link, directory), "host cannot create symlink fixture");
        assertThrows(IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(link));
        assertFalse(Files.exists(root.resolve("missing")), "the root is never created");
    }

    @Test
    void rootAdmissionRejectsIntermediateSymbolicLinks() throws Exception {
        Path real = Files.createDirectories(root.resolve("actual"));
        Files.createDirectory(real.resolve("nested"));

        Path link = root.resolve("alias");
        assumeTrue(symbolicLink(link, real), "host cannot create symlink fixture");

        assertThrows(
                IOException.class,
                () -> ProtosOrdinaryTreeFilesystemBackend.provisionWritable(
                        link.resolve("nested")));
    }

    // ----- acquisition -----

    @Test
    void existingAcquisitionPublishesExactlyTheRequestedAccess() throws Exception {
        Files.writeString(root.resolve("data.txt"), "data");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened readOnly = open(backend, options(true, false, null, false), "data.txt");
            assertTrue(readOnly.succeeded());
            assertFalse(readOnly.committed, "an existing open commits no effect");
            assertEquals(
                    new ProtosFileFlow.Capabilities(true, false, true, true, false, false),
                    readOnly.capabilities);
            assertEquals("data", readText(readOnly));

            Opened writeOnly = open(backend, options(false, true, null, false), "data.txt");
            assertEquals(
                    new ProtosFileFlow.Capabilities(false, true, true, true, true, false),
                    writeOnly.capabilities);
            Opened readWrite = open(backend, options(true, true, null, false), "data.txt");
            assertEquals(
                    new ProtosFileFlow.Capabilities(true, true, true, true, true, false),
                    readWrite.capabilities);
            assertTrue(write(readWrite, 0, "DA").succeeded);
            assertEquals("DAta", readText(readWrite));
            assertEquals(3, backend.openResourceCountForTesting());

            assertTrue(open(backend, options(true, false, null, false), "missing.txt").failed);
            Files.createDirectories(root.resolve("directory"));
            assertTrue(open(backend, options(true, false, null, false), "directory").failed);
        }
    }

    @Test
    void exclusiveCreationCreatesAnEmptyFileAndRefusesAnExistingEntry() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            // Host creation needs WRITE, but the File keeps the requested read-only authority.
            Opened created = open(backend, options(true, false, "createNew", false), "new.txt");
            assertTrue(created.succeeded());
            assertTrue(created.committed);
            assertFalse(created.capabilities.writable());
            assertEquals(0, size(created));
            assertTrue(Files.isRegularFile(root.resolve("new.txt"), LinkOption.NOFOLLOW_LINKS));

            Opened again = open(backend, options(true, true, "createNew", false), "new.txt");
            assertTrue(again.failed);
            assertFalse(again.committed, "an existing target creates no effect");

            Opened missingParent =
                    open(backend, options(true, true, "createNew", false), "absent", "x.txt");
            assertTrue(missingParent.failed);
            assertFalse(Files.exists(root.resolve("absent")));
        }
    }

    @Test
    void concurrentExclusiveCreatorsHaveExactlyOneWinner() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend first = provision();
                ProtosOrdinaryTreeFilesystemBackend second = provision()) {
            Opened[] inner = new Opened[1];
            Competing outer =
                    new Competing(
                            () -> inner[0] =
                                    open(second, options(true, true, "createNew", false), "race.txt"));
            open(first, options(true, true, "createNew", false), outer, "race.txt");
            assertTrue(inner[0].succeeded(), "the competitor created the file first");
            assertTrue(outer.failed, "the later exclusive creator is refused");
            assertFalse(outer.committed);
        }
    }

    @Test
    void openOrCreateReselectsTheEntryOfACompetingCreator() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Competing opened =
                    new Competing(
                            () -> {
                                try {
                                    Files.writeString(root.resolve("shared.txt"), "competitor");
                                } catch (IOException failure) {
                                    throw new AssertionError(failure);
                                }
                            });
            open(backend, options(true, true, "create", false), opened, "shared.txt");
            assertTrue(opened.succeeded(), "CREATE re-selects the then-existing target");
            assertFalse(opened.committed, "re-selection commits no creation effect");
            assertEquals("competitor", readText(opened));

            Opened plain = open(backend, options(true, true, "create", false), "fresh.txt");
            assertTrue(plain.succeeded());
            assertTrue(plain.committed);
            Opened existing = open(backend, options(true, true, "create", false), "fresh.txt");
            assertTrue(existing.succeeded());
            assertFalse(existing.committed);
        }
    }

    @Test
    void truncateOnOpenTruncatesTheSelectedFileOnlyWhenNonEmpty() throws Exception {
        Files.writeString(root.resolve("full.txt"), "content");
        Files.writeString(root.resolve("empty.txt"), "");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened full = open(backend, options(true, true, null, true), "full.txt");
            assertTrue(full.succeeded());
            assertTrue(full.committed, "truncation is the open's effect");
            assertEquals(0, size(full));

            Opened empty = open(backend, options(true, true, null, true), "empty.txt");
            assertTrue(empty.succeeded());
            assertFalse(empty.committed, "an empty file is a no-op");

            Opened created = open(backend, options(true, true, "create", true), "made.txt");
            assertTrue(created.succeeded());
            assertTrue(created.committed);
            assertEquals(0, size(created));
        }
        assertEquals("", Files.readString(root.resolve("full.txt")));
    }

    @Test
    void cancellationBeforeCommitmentLeavesNoEffect() throws Exception {
        Files.writeString(root.resolve("kept.txt"), "kept");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened creation =
                    open(backend, options(true, true, "createNew", false), new Opened(false), "c.txt");
            assertTrue(creation.cancelled);
            assertFalse(creation.succeeded() || creation.failed);
            assertFalse(Files.exists(root.resolve("c.txt"), LinkOption.NOFOLLOW_LINKS));

            Opened truncation =
                    open(backend, options(true, true, null, true), new Opened(false), "kept.txt");
            assertTrue(truncation.cancelled);
            assertFalse(truncation.succeeded());
            assertEquals(0, backend.openResourceCountForTesting(), "nothing is retained");
        }
        assertEquals("kept", Files.readString(root.resolve("kept.txt")));
    }

    // ----- selected File resource -----

    @Test
    void selectedFileIdentitySurvivesReplacementAndRemoval() throws Exception {
        Files.writeString(root.resolve("a.txt"), "first");
        Files.writeString(root.resolve("b.txt"), "second");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened selected = open(backend, options(true, true, null, false), "a.txt");
            requireCompleted("filesystem.replace(p(\"b.txt\"), p(\"a.txt\")).value()", backend);
            assertEquals("first", readText(selected), "the File is not retargeted");
            assertEquals("second", Files.readString(root.resolve("a.txt")));
            assumeTrue(posix(), "removal of an open file is provider-specific");
            requireCompleted("filesystem.remove(p(\"a.txt\")).value()", backend);
            assertEquals("first", readText(selected));
            assertTrue(write(selected, 5, "!").succeeded);
            assertEquals("first!", readText(selected));
        }
    }

    @Test
    void positionedWritesGrowWithZerosAndReportExactPrefixes() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened file = open(backend, options(true, true, "createNew", false), "gap.bin");
            assertTrue(write(file, 4, "ab").succeeded);
            assertEquals(6, size(file));
            assertArrayEquals(new byte[] {0, 0, 0, 0, 'a', 'b'}, read(file, 0, 64));
            assertTrue(write(file, 1, "Z").succeeded);
            assertArrayEquals(new byte[] {0, 'Z', 0, 0, 'a', 'b'}, read(file, 0, 64));
            assertEquals(null, read(file, 6, 64), "end of file");
            assertTrue(truncate(file, 2));
            assertEquals(2, size(file));
            assertTrue(truncate(file, 10), "a larger size is a no-op");
            assertEquals(2, size(file));

            // A write the selected channel cannot accept contributes nothing and grows nothing.
            Opened readOnly = open(backend, options(true, false, null, false), "gap.bin");
            Written refused = write(readOnly, 8, "xyz");
            assertFalse(refused.succeeded);
            assertEquals(0, refused.prefix);
            assertEquals(2, size(file));
        }
    }

    @Test
    void positionedGrowthPreservesIndependentFileContributions() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened first = open(
                    backend, options(true, true, "createNew", false), "shared.txt");
            Opened second = open(
                    backend, options(true, true, null, false), "shared.txt");

            assertTrue(first.succeeded());
            assertTrue(second.succeeded());

            Written result = new Written();

            ((ProtosFileFlow.WritableResource) first.resource)
                    .writeAt(
                            8,
                            new byte[] {'X'},
                            new ProtosFileFlow.WriteCompletion() {
                                @Override
                                public boolean commitFirstContribution() {
                                    assertTrue(write(second, 0, "ABCDEFGH").succeeded);
                                    return true;
                                }

                                @Override
                                public void succeeded() {
                                    result.succeeded();
                                }

                                @Override
                                public void failed(int contributedPrefix) {
                                    result.failed(contributedPrefix);
                                }

                                @Override
                                public void failedWithUnknownProgress() {
                                    result.failedWithUnknownProgress();
                                }
                            });

            assertTrue(result.succeeded);
            assertEquals("ABCDEFGHX", readText(first));
            assertEquals("ABCDEFGHX", readText(second));
        }
    }

    @Test
    void revocationReleasesFilesAndRefusesLaterOperations() throws Exception {
        Files.writeString(root.resolve("data.txt"), "data");
        ProtosOrdinaryTreeFilesystemBackend backend = provision();
        Opened retained = open(backend, options(true, true, null, false), "data.txt");
        ProtosOrdinaryTreeFilesystemBackend other = provision();
        Opened independent = open(other, options(true, false, null, false), "data.txt");
        backend.close();
        backend.close();
        assertTrue(readFails(retained), "a revoked File fails");
        assertEquals(0, backend.openResourceCountForTesting());
        assertTrue(open(backend, options(true, true, "create", false), "late.txt").failed);
        assertFalse(Files.exists(root.resolve("late.txt")));
        assertEquals("failed", observe(backend, "data.txt"), "revocation is never absence");
        assertEquals("data", readText(independent), "other grants stay operational");
        other.close();
    }

    @Test
    void lateUntransferredResultIsReleased() throws Exception {
        Files.writeString(root.resolve("data.txt"), "data");
        Runnable[] release = new Runnable[1];
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            backend.open(
                    path("data.txt"),
                    options(true, true, null, false),
                    new Opened(true) {
                        @Override
                        public void succeeded(
                                ProtosFileFlow.Resource selected,
                                ProtosFileFlow.Capabilities capabilities,
                                Runnable releaseIfUntransferred) {
                            release[0] = releaseIfUntransferred;
                            super.succeeded(selected, capabilities, releaseIfUntransferred);
                        }
                    });
            assertEquals(1, backend.openResourceCountForTesting());
            release[0].run();
            assertEquals(0, backend.openResourceCountForTesting());
            release[0].run();
        }
    }

    // ----- observation -----

    @Test
    void metadataDistinguishesProvenAbsenceFromFailure() throws Exception {
        Files.writeString(root.resolve("data.txt"), "data");
        Files.createDirectories(root.resolve("nested"));
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assertEquals("DIRECTORY", observe(backend));
            assertEquals("REGULAR", observe(backend, "data.txt"));
            assertEquals("DIRECTORY", observe(backend, "nested"));
            assertEquals("absent", observe(backend, "missing"));
            assertEquals("absent", observe(backend, "missing", "child"), "necessary ancestor");
            assertEquals("failed", observe(backend, "data.txt", "child"), "file is no ancestor");
            for (String invalid : List.of("", ".", "..", "a/b", "a" + (char) 0 + "b")) {
                assertEquals("failed", observe(backend, invalid), invalid);
            }
            requireCompleted(
                    """
                    m: Files.metadata(filesystem, p("data.txt")).value()
                    Assertions.require(m.kind == "regular" && m.size == 4)
                    Assertions.require(Integer.recognizes(m.modifiedEpochNanoseconds))
                    Assertions.require(Files.metadata(filesystem, p("missing")).value() === null)
                    Assertions.require(Files.isDirectory(filesystem, p("nested")).value())
                    """,
                    backend);
        }
    }

    @Test
    void deniedObservationIsAFailureNotAbsence() throws Exception {
        assumeTrue(posix(), "POSIX permission fixture");
        Path locked = Files.createDirectories(root.resolve("locked"));
        Files.writeString(locked.resolve("inside.txt"), "x");
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assumeTrue(!Files.isReadable(locked), "the host user bypasses permissions");
            assertEquals("failed", observe(backend, "locked", "inside.txt"));
            assertTrue(open(backend, options(true, false, null, false), "locked", "inside.txt").failed);
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void linksAreObservedRemovedAsEntriesAndNeverTraversed() throws Exception {
        Path outside = Files.createDirectories(root.resolveSibling(root.getFileName() + "-outside"));
        Files.writeString(outside.resolve("secret.txt"), "secret");
        Path grant = Files.createDirectories(root.resolve("grant"));
        assumeTrue(symbolicLink(grant.resolve("dir-link"), outside), "host cannot create links");
        assumeTrue(symbolicLink(grant.resolve("file-link"), outside.resolve("secret.txt")),
                "host cannot create links");
        try (ProtosOrdinaryTreeFilesystemBackend backend =
                ProtosOrdinaryTreeFilesystemBackend.provisionWritable(grant)) {
            assertEquals("LINK", observe(backend, "dir-link"));
            assertEquals("failed", observe(backend, "dir-link", "secret.txt"));
            assertTrue(open(backend, options(true, false, null, false), "file-link").failed);
            assertTrue(open(backend, options(true, true, "create", false), "file-link").failed);
            assertTrue(
                    open(backend, options(true, true, "createNew", false), "dir-link", "x").failed);
            requireCompleted(
                    """
                    ioError(() => { Files.readAllText(filesystem, p("dir-link/secret.txt"), Encoding.UTF8).value() })
                    ioError(() => { Files.writeNewText(filesystem, p("dir-link/new.txt"), "x", Encoding.UTF8).value() })
                    filesystem.remove(p("file-link")).value()
                    filesystem.remove(p("dir-link")).value()
                    """,
                    backend);
        }
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
        try (var entries = Files.list(outside)) {
            assertEquals(List.of(outside.resolve("secret.txt")), entries.toList());
        }
        assertFalse(Files.exists(grant.resolve("file-link"), LinkOption.NOFOLLOW_LINKS));
    }

    @Test
    void knownSpecialEntriesAreObservedButNeverOpened() throws Exception {
        assumeTrue(mkfifo(root.resolve("fifo")), "the host cannot create a FIFO");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assertEquals("OTHER", observe(backend, "fifo"));
            assertTrue(open(backend, options(true, true, "create", false), "fifo").failed);
            assertTrue(open(backend, options(false, true, null, true), "fifo").failed);
        }
    }

    // ----- namespace mutations through the Protos library -----

    @Test
    void libraryMutationsUseTheOrdinaryWritableProvider() throws Exception {
        Files.writeString(root.resolve("existing.txt"), "kept");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            requireCompleted(
                    """
                    fs: filesystem
                    Files.createDirectory(fs, p("made")).value()
                    ioError(() => { Files.createDirectory(fs, p("made")).value() })
                    Files.createDirectory(fs, p("made"), existOk: true).value()
                    ioError(() => { Files.createDirectory(fs, p("absent/child")).value() })
                    Files.createDirectories(fs, p("deep/er/est")).value()
                    Files.writeNewText(fs, p("deep/er/est/leaf.txt"), "leaf", Encoding.UTF8).value()
                    ioError(() => { Files.writeNewText(fs, p("existing.txt"), "x", Encoding.UTF8).value() })
                    Assertions.require(Files.readAllText(fs, p("deep/er/est/leaf.txt"), Encoding.UTF8).value() == "leaf")
                    Assertions.require(Encoding.UTF8.decode(Files.readBoundedBytes(fs, p("existing.txt"), 4).value()) == "kept")
                    ioError(() => { Files.readBoundedBytes(fs, p("existing.txt"), 3).value() })

                    Files.writeAllText(fs, p("replacement.txt"), "replacement", Encoding.UTF8).value()
                    fs.replace(p("replacement.txt"), p("made/target.txt")).value()
                    Assertions.require(Files.exists(fs, p("replacement.txt")).value() === false)
                    fs.replace(p("made/target.txt"), p("made/target.txt")).value()
                    Assertions.require(Files.readAllText(fs, p("made/target.txt"), Encoding.UTF8).value() == "replacement")

                    Assertions.require(Files.copy(fs, p("existing.txt"), fs, p("copy.txt")).value() == 4)
                    Files.copyTree(fs, p("deep"), fs, p("tree")).value()
                    Assertions.require(Files.readAllText(fs, p("tree/er/est/leaf.txt"), Encoding.UTF8).value() == "leaf")
                    visited: 0
                    Files.walk(fs, p("tree"), (path, kind) => { visited = visited + 1; true }).value()
                    Assertions.require(visited > 0)
                    Assertions.require(Files.glob(fs, p("tree/er/est"), "*.txt").value().size() == 1)

                    ioError(() => { fs.remove(p("deep")).value() })
                    fs.remove(p("made/target.txt")).value()
                    Files.removeTree(fs, p("tree")).value()
                    Files.removeTree(fs, p("deep")).value()
                    """,
                    backend);
        }
        assertEquals("kept", Files.readString(root.resolve("existing.txt")));
        assertEquals("kept", Files.readString(root.resolve("copy.txt")));
        assertTrue(Files.isDirectory(root.resolve("made")));
        assertFalse(Files.exists(root.resolve("tree")));
        assertFalse(Files.exists(root.resolve("deep")));
    }

    @Test
    void portableFilesNeverAdvertiseDurabilityOrTimestamps() throws Exception {
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            requireCompleted(
                    """
                    file: filesystem.open(p("t.txt"), write: true, create: true).value()
                    Assertions.require(!file.hasSlot("sync"))
                    Assertions.signals(Error, () => { Files.setTimes(file, 0, 0).value() })
                    file.close().value()
                    """,
                    backend);
        }
    }

    @Test
    void independentGrantsHaveIndependentCustody() throws Exception {
        Path first = Files.createDirectories(root.resolve("first"));
        Path second = Files.createDirectories(root.resolve("second"));
        try (ProtosOrdinaryTreeFilesystemBackend a =
                        ProtosOrdinaryTreeFilesystemBackend.provisionWritable(first);
                ProtosOrdinaryTreeFilesystemBackend b =
                        ProtosOrdinaryTreeFilesystemBackend.provisionWritable(second)) {
            assertTrue(open(a, options(true, true, "createNew", false), "only-a.txt").succeeded());
            assertEquals("absent", observe(b, "only-a.txt"));
            assertEquals(1, a.openResourceCountForTesting());
            assertEquals(0, b.openResourceCountForTesting());
            assertEquals("failed", observe(a, ".."), "the parent of a grant is never named");
        }
    }
}
