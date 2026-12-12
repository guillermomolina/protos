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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I193 (D280-P1) ordinary controlled-namespace live read-only Filesystem custody.
 *
 * <p>Public semantics are asserted by guest {@code std:io/files} and Core code running against an
 * authentic capability over the ordinary backend. Java drives only the host fixture, and the File
 * lifecycle cases where a deterministic interleaving with host revocation is required.
 */
final class ProtosNioOrdinaryReadOnlyFilesystemTest {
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

    private void populate() throws IOException {
        Files.writeString(root.resolve("data.txt"), "fixture-data\n");
        Files.createDirectories(root.resolve("nested"));
        Files.writeString(root.resolve("nested/leaf.txt"), "nested-data\n");
    }

    private ProtosOrdinaryTreeFilesystemBackend provision() throws IOException {
        return ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(root, List.of())
                .provision();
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

    private static void requireCompleted(String body, ProtosActivation activation) {
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(PRELUDE + body + "\ntrue\n", activation);
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "guest assertions failed: " + outcome.error());
        assertSame(Boolean.TRUE, outcome.value());
    }

    private static void requireCompleted(
            String body, ProtosStandardFilesystemProtocol.Backend backend) {
        requireCompleted(body, bind("filesystem", backend, prelude.newModuleActivation()));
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

    private static long epochNanoseconds(FileTime time) {
        Instant instant = time.toInstant();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }

    // 1-3, 6-8, 13: ordinary metadata, timestamps, absence and direct children; no links needed.
    @Test
    void metadataObservesOrdinaryEntriesTimestampsAndAbsence() throws Exception {
        populate();
        Files.setLastModifiedTime(
                root.resolve("data.txt"),
                FileTime.from(Instant.parse("2001-02-03T04:05:06.123456789Z")));
        // A negative timestamp with a nanosecond fraction: floor seconds -2, fraction 0.5 s.
        Files.setLastModifiedTime(
                root.resolve("nested/leaf.txt"),
                FileTime.from(Instant.ofEpochSecond(-2, 500_000_000)));
        BasicFileAttributes data =
                Files.readAttributes(
                        root.resolve("data.txt"),
                        BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
        BasicFileAttributes leaf =
                Files.readAttributes(
                        root.resolve("nested/leaf.txt"),
                        BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);

        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assertSame(
                    ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                    backend.librarySupport());
            assertThrows(
                    NoSuchMethodException.class,
                    () -> backend.getClass().getMethod("secureConfinementAvailable"));
            requireCompleted(
                    """
                    fs: filesystem
                    rootData: Files.metadata(fs, Path.relative()).value()
                    Assertions.require(rootData.kind == "directory" && rootData.size === null)
                    data: Files.metadata(fs, p("data.txt")).value()
                    Assertions.require(data.slotNames().size() == 4)
                    Assertions.require(data.kind == "regular" && data.size == 13)
                    Assertions.require(data.modifiedEpochNanoseconds == %d)
                    Assertions.require(data.accessedEpochNanoseconds == %d)
                    leaf: Files.metadata(fs, p("nested/leaf.txt")).value()
                    Assertions.require(leaf.modifiedEpochNanoseconds == %d)
                    nested: Files.metadata(fs, p("nested")).value()
                    Assertions.require(nested.kind == "directory" && nested.size === null)
                    Assertions.require(Files.isFile(fs, p("data.txt")).value() === true)
                    Assertions.require(Files.isDirectory(fs, p("nested")).value() === true)
                    Assertions.require(Files.metadata(fs, p("missing.txt")).value() === null)
                    Assertions.require(Files.metadata(fs, p("missing/child.txt")).value() === null)
                    Assertions.require(Files.exists(fs, p("missing/child.txt")).value() === false)
                    ioError(() => { Files.metadata(fs, p("data.txt/child")).value() })
                    entries: fs.entries(Path.relative()).value()
                    Assertions.require(entries.size() == 2)
                    for(entry in entries) {
                        if(entry.name == "data.txt") { Assertions.require(entry.kind == "regular") }
                        if(entry.name == "nested") { Assertions.require(entry.kind == "directory") }
                    }
                    ioError(() => { fs.entries(p("data.txt")).value() })
                    visits: 0
                    Files.walk(fs, Path.relative(), (path, kind) => {
                        visits = visits + 1
                        true
                    }).value()
                    Assertions.require(visits == 4)
                    Assertions.require(Files.glob(fs, Path.relative(), "**/*.txt").value().size() == 2)
                    Assertions.require(Files.readAllText(fs, p("data.txt"), Encoding.UTF8).value() == "fixture-data\\n")
                    """
                            .formatted(
                                    epochNanoseconds(data.lastModifiedTime()),
                                    epochNanoseconds(data.lastAccessTime()),
                                    epochNanoseconds(leaf.lastModifiedTime())),
                    backend);
        }
    }

    // 4, 5, 9: final links and dangling links are observed; intermediate links fail.
    @Test
    void linksAreObservedWithoutFollowingAndFailAsIntermediates() throws Exception {
        populate();
        Path outside = Files.createDirectories(root.resolveSibling(root.getFileName() + "-outside"));
        Files.writeString(outside.resolve("secret.txt"), "outside-secret\n");
        assumeTrue(symbolicLink(root.resolve("file-link"), root.resolve("data.txt")),
                "the host cannot create symbolic links");
        assertTrue(symbolicLink(root.resolve("dir-link"), outside));
        assertTrue(symbolicLink(root.resolve("dangling-link"), outside.resolve("missing")));

        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            requireCompleted(
                    """
                    fs: filesystem
                    Assertions.require(Files.metadata(fs, p("file-link")).value().kind == "link")
                    Assertions.require(Files.metadata(fs, p("file-link")).value().size === null)
                    Assertions.require(Files.metadata(fs, p("dir-link")).value().kind == "link")
                    Assertions.require(Files.metadata(fs, p("dangling-link")).value().kind == "link")
                    Assertions.require(Files.exists(fs, p("dangling-link")).value() === true)
                    Assertions.require(Files.isLink(fs, p("dir-link")).value() === true)
                    Assertions.require(Files.isDirectory(fs, p("dir-link")).value() === false)
                    Assertions.require(Files.isFile(fs, p("file-link")).value() === false)
                    ioError(() => { Files.metadata(fs, p("dir-link/secret.txt")).value() })
                    ioError(() => { Files.metadata(fs, p("dangling-link/child")).value() })
                    ioError(() => { fs.entries(p("dir-link")).value() })
                    ioError(() => { Files.readAllText(fs, p("file-link"), Encoding.UTF8).value() })
                    for(path in Array(p("file-link"), p("dir-link/secret.txt"), p("dangling-link"))) {
                        ioError(() => { Files.readBoundedBytes(fs, path, 4096).value() })
                    }
                    ioError(() => { Files.readAllBytes(fs, p("dangling-link")).value() })
                    links: 0
                    Files.walk(fs, Path.relative(), (path, kind) => {
                        if(kind == "link") { links = links + 1 }
                        true
                    }).value()
                    Assertions.require(links == 3)
                    Assertions.require(fs.entries(Path.relative()).value().size() == 5)
                    """,
                    backend);
        }
    }

    // Authorized hardlink aliases are part of the selected namespace.
    @Test
    void hardlinkAliasesBelongToTheNamespace() throws Exception {
        populate();
        try {
            Files.createLink(root.resolve("alias.txt"), root.resolve("data.txt"));
        } catch (UnsupportedOperationException | IOException unavailable) {
            assumeTrue(false, "the host cannot create hard links");
        }
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            requireCompleted(
                    """
                    Assertions.require(Files.metadata(filesystem, p("alias.txt")).value().kind == "regular")
                    Assertions.require(Files.readAllText(filesystem, p("alias.txt"), Encoding.UTF8).value() == "fixture-data\\n")
                    """,
                    backend);
        }
    }

    // A linked anchor is rejected even when the selected root is a descendant below it.
    @Test
    void aliasedAnchorIsRejectedForDescendantRoots() throws Exception {
        populate();
        Path alias = root.resolveSibling(root.getFileName() + "-alias");
        assumeTrue(symbolicLink(alias, root), "the host cannot create symbolic links");
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        alias, List.of()));
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        alias, List.of("nested")));
        assertEquals(root.resolve("nested"),
                ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("nested")).base());
    }

    // Windows-only: reserved names are never admitted and junctions are never ordinary.
    @Test
    void windowsReservedNamesAndJunctionsAreRejected() throws Exception {
        assumeTrue(root.getFileSystem().getSeparator().equals("\\"), "requires a Windows host");
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            for (String reserved :
                    List.of("CON", "con.txt", "NUL .txt", "COM1", "LPT\u00b9", "name.", "name ",
                            "data.txt:stream", "a*b")) {
                assertEquals("failed", observe(backend, reserved), reserved);
            }
        }
        Path junction = root.resolve("junction");
        Process process =
                new ProcessBuilder("cmd", "/c", "mklink", "/J", junction.toString(),
                                root.resolve("nested").toString())
                        .start();
        assumeTrue(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0,
                "the host cannot create a junction");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            String observed = observe(backend, "junction");
            assertTrue(observed.equals("LINK") || observed.equals("failed"), observed);
            assertEquals("failed", observe(backend, "junction", "leaf.txt"));
        }
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("junction")));
    }

    // 11: permission denial is a failure, never absence.
    @Test
    void permissionDenialIsDistinguishedFromAbsence() throws Exception {
        Path locked = Files.createDirectories(root.resolve("locked"));
        Files.writeString(locked.resolve("inside.txt"), "x");
        try {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        } catch (UnsupportedOperationException notPosix) {
            assumeTrue(false, "the host provider has no POSIX permissions");
        }
        try {
            // A privileged host bypasses directory permissions and cannot produce a denial.
            assumeTrue(!Files.isExecutable(locked), "the host cannot deny directory search");
            try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
                requireCompleted(
                        """
                        ioError(() => { Files.readBoundedBytes(filesystem, p("locked/inside.txt"), 4096).value() })
                        ioError(() => { Files.metadata(filesystem, p("locked/inside.txt")).value() })
                        ioError(() => { Files.metadata(filesystem, p("locked/missing.txt")).value() })
                        ioError(() => { Files.readAllText(filesystem, p("locked/inside.txt"), Encoding.UTF8).value() })
                        """,
                        backend);
            }
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }

    // 12, 30: an unsupported provider fails library observations; no ordinary fallback exists.
    @Test
    void secureRouteNeverFallsBackToOrdinaryCustody() throws Exception {
        populate();
        try (ProtosNioReadOnlyTreeFilesystemBackend secure =
                new ProtosNioReadOnlyTreeFilesystemBackend(root)) {
            assertSame(ProtosStandardFilesystemProtocol.LibrarySupport.NONE, secure.librarySupport());
            requireCompleted(
                    """
                    ioError(() => { Files.readBoundedBytes(filesystem, p("data.txt"), 4096).value() })
                    ioError(() => { Files.metadata(filesystem, p("data.txt")).value() })
                    ioError(() => { Files.walk(filesystem, Path.relative(), (path, kind) => { true }).value() })
                    """,
                    secure);
        }
        // The ordinary custody is its own type: it has no secure subtree or capture surface and
        // never gains writable authority from the read-only fixture route.
        try (ProtosOrdinaryTreeFilesystemBackend ordinary = provision()) {
            assertFalse(ordinary.writableAuthority());
            assertFalse(ordinary.supportsPublication());
            assertSame(ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                    ordinary.librarySupport());
        }
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("missing")));
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("data.txt")));
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("..")));
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        root, List.of("nested/..")));
        assertThrows(IOException.class,
                () -> ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(
                        Path.of("relative"), List.of()));
    }

    // 14: a known special entry is observed as "other" and never opened as a regular file.
    @Test
    void knownSpecialEntriesAreObservedButNeverOpened() throws Exception {
        assumeTrue(mkfifo(root.resolve("fifo")), "the host cannot create a FIFO");
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            // Opening a FIFO would block; rejection before acquisition keeps this immediate.
            requireCompleted(
                    """
                    Assertions.require(Files.metadata(filesystem, p("fifo")).value().kind == "other")
                    Assertions.require(Files.isFile(filesystem, p("fifo")).value() === false)
                    ioError(() => { Files.readBoundedBytes(filesystem, p("fifo"), 4096).value() })
                    ioError(() => { Files.readAllText(filesystem, p("fifo"), Encoding.UTF8).value() })
                    ioError(() => { filesystem.open(p("fifo")).value() })
                    """,
                    backend);
        }
    }

    // 15-22: strict read-only existing opens; every mutation is rejected.
    @Test
    void readOnlyExistingOpensSucceedAndEveryMutationFails() throws Exception {
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            requireCompleted(
                    """
                    fs: filesystem
                    file: fs.open(p("data.txt")).value()
                    Assertions.require(file.slotNames().size() == 2 && !file.hasSlot("write"))
                    file.close().value()
                    Assertions.require(Files.readAllText(fs, p("nested/leaf.txt"), Encoding.UTF8).value() == "nested-data\\n")
                    ioError(() => { fs.open(p("data.txt"), write: true).value() })
                    ioError(() => { fs.open(p("data.txt"), read: false, write: true).value() })
                    ioError(() => { fs.open(p("created.txt"), create: true).value() })
                    ioError(() => { fs.open(p("data.txt"), create: true).value() })
                    ioError(() => { fs.open(p("created-new.txt"), createNew: true).value() })
                    ioError(() => { fs.open(p("data.txt"), write: true, truncate: true).value() })
                    ioError(() => { fs.open(p("missing.txt")).value() })
                    ioError(() => { fs.open(p("nested")).value() })
                    ioError(() => { fs.replace(p("data.txt"), p("moved.txt")).value() })
                    ioError(() => { fs.remove(p("data.txt")).value() })
                    ioError(() => { Files.removeTree(fs, p("nested")).value() })
                    ioError(() => { Files.createDirectory(fs, p("made")).value() })
                    ioError(() => { Files.createDirectories(fs, p("made/deeper")).value() })
                    ioError(() => { Files.writeNewText(fs, p("new.txt"), "x", Encoding.UTF8).value() })
                    ioError(() => { Files.writeAllText(fs, p("data.txt"), "x", Encoding.UTF8).value() })
                    timed: fs.open(p("data.txt")).value()
                    Assertions.signals(Error, () => { Files.setTimes(timed, 0, 0).value() })
                    timed.close().value()
                    ioError(() => { Files.copy(fs, p("data.txt"), fs, p("copy.txt")).value() })
                    """,
                    backend);
        }
        assertEquals("fixture-data\n", Files.readString(root.resolve("data.txt")));
        assertTrue(Files.isDirectory(root.resolve("nested")));
        for (String absent :
                List.of("created.txt", "created-new.txt", "moved.txt", "made", "new.txt", "copy.txt")) {
            assertFalse(Files.exists(root.resolve(absent), LinkOption.NOFOLLOW_LINKS), absent);
        }
    }

    @Test
    void boundedReadsUseStrictReadOnlyAuthorityAndFailClosedAfterRevocation() throws Exception {
        populate();
        ProtosOrdinaryTreeFilesystemBackend backend = provision();
        try {
            assertSame(ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                    backend.librarySupport());
            requireCompleted(
                    """
                    bytes: Files.readBoundedBytes(filesystem, p("data.txt"), 13).value()
                    Assertions.require(Encoding.UTF8.decode(bytes) == "fixture-data\\n")
                    Assertions.require(bytes.size() == 13)
                    Assertions.require(filesystem.slotNames().size() == 4)
                    Assertions.require(!filesystem.hasSlot("readBoundedBytes"))
                    ioError(() => { Files.readBoundedBytes(filesystem, p("data.txt"), 12).value() })
                    ioError(() => { Files.readBoundedBytes(filesystem, p("nested"), 4096).value() })
                    ioError(() => { Files.readBoundedBytes(filesystem, Path.relative(), 4096).value() })
                    Assertions.require(Files.metadata(filesystem, p("missing.txt")).value() === null)
                    ioError(() => { Files.readBoundedBytes(filesystem, p("missing.txt"), 13).value() })
                    ioError(() => { Files.readBoundedBytes(filesystem, p("data.txt/child"), 13).value() })
                    ioError(() => { Files.writeNewBytes(filesystem, p("new.bin"), bytes).value() })
                    ioError(() => { filesystem.remove(p("data.txt")).value() })
                    """,
                    backend);
            backend.close();
            requireCompleted(
                    """
                    ioError(() => { Files.readBoundedBytes(filesystem, p("data.txt"), 13).value() })
                    ioError(() => { Files.readBoundedBytes(filesystem, p("missing.txt"), 13).value() })
                    """,
                    backend);
        } finally {
            backend.close();
        }
        assertEquals("fixture-data\n", Files.readString(root.resolve("data.txt")));
        assertFalse(Files.exists(root.resolve("new.bin")));
    }

    // 23: an ordinary fixture is a copy source; it is never a copy destination.
    @Test
    void ordinaryFixtureIsACopySourceOnly() throws Exception {
        populate();
        Path target = Files.createDirectories(root.resolveSibling(root.getFileName() + "-target"));
        try (ProtosOrdinaryTreeFilesystemBackend source = provision();
                ProtosLinuxConfinedReadWriteTreeFilesystemBackend writable =
                        ProtosLinuxConfinedFilesystemTestSupport.provision(target)) {
            ProtosActivation activation = bind("filesystem", source, prelude.newModuleActivation());
            bind("target", writable, activation);
            requireCompleted(
                    """
                    Assertions.require(Files.copy(filesystem, p("data.txt"), target, p("copy.txt")).value() == 13)
                    Assertions.require(Files.copyTree(filesystem, p("nested"), target, p("tree")).value() === target)
                    ioError(() => { Files.copy(target, p("copy.txt"), filesystem, p("back.txt")).value() })
                    """,
                    activation);
        }
        assertEquals("fixture-data\n", Files.readString(target.resolve("copy.txt")));
        assertEquals("nested-data\n", Files.readString(target.resolve("tree/leaf.txt")));
        assertFalse(Files.exists(root.resolve("back.txt")));
    }

    // 24: contents are live, not a snapshot.
    @Test
    void contentsAreLive() throws Exception {
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            // One custody observed by two root executions, each in its own fresh activation.
            requireCompleted(
                    "Assertions.require(Files.readAllText(filesystem, p(\"data.txt\"), Encoding.UTF8).value() == \"fixture-data\\n\")",
                    backend);
            Files.writeString(root.resolve("data.txt"), "changed");
            Files.writeString(root.resolve("added.txt"), "added");
            requireCompleted(
                    """
                    Assertions.require(Files.readAllText(filesystem, p("data.txt"), Encoding.UTF8).value() == "changed")
                    Assertions.require(Files.isFile(filesystem, p("added.txt")).value())
                    """,
                    backend);
        }
    }

    // 25: the selected channel is the File identity across same-kind replacement.
    @Test
    void selectedChannelSurvivesRegularFileReplacement() throws Exception {
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened opened = open(backend, "data.txt");
            Files.writeString(root.resolve("replacement.tmp"), "replacement");
            Files.move(root.resolve("replacement.tmp"), root.resolve("data.txt"),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            assertEquals("fixture-data\n", read(opened.resource()));
            assertEquals("replacement", read(open(backend, "data.txt").resource()));
        }
    }

    // Lifecycle 1-2: an acquired result stays usable until released untransferred.
    @Test
    void untransferredAcquisitionIsReleasedByItsReleaseAction() throws Exception {
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            Opened untransferred = open(backend, "data.txt");
            assertEquals("fixture-data\n", read(untransferred.resource()));
            untransferred.release().run();
            assertNull(read(untransferred.resource()), "a released result is retired");
            untransferred.release().run();
            assertTrue(close(untransferred.resource()), "close after release is idempotent");
        }
    }

    // Lifecycle 3, 5: revocation retires a retained File; closing it stays idempotent.
    @Test
    void revocationRetiresRetainedFiles() throws Exception {
        populate();
        ProtosOrdinaryTreeFilesystemBackend backend = provision();
        Opened retained = open(backend, "data.txt");
        backend.close();
        backend.close();
        assertNull(read(retained.resource()), "a revoked File fails");
        assertTrue(close(retained.resource()));
        assertTrue(close(retained.resource()), "close is idempotent");
    }

    // Lifecycle 4: revoked custody acquires nothing later.
    @Test
    void revokedCustodyRefusesLaterAcquisition() throws Exception {
        populate();
        ProtosOrdinaryTreeFilesystemBackend backend = provision();
        backend.close();
        assertNull(open(backend, "data.txt"), "revoked custody acquires nothing");
    }

    // Lifecycle 6 and 29: retiring one Case's custody leaves another's Files operational.
    @Test
    void independentCustodySurvivesAnotherRevocation() throws Exception {
        populate();
        ProtosOrdinaryTreeFilesystemBackend first = provision();
        try (ProtosOrdinaryTreeFilesystemBackend second = provision()) {
            Opened firstFile = open(first, "data.txt");
            Opened secondFile = open(second, "nested/leaf.txt");
            first.close();
            assertNull(read(firstFile.resource()));
            assertEquals("nested-data\n", read(secondFile.resource()));
            assertEquals("fixture-data\n", read(open(second, "data.txt").resource()));
            assertTrue(close(secondFile.resource()));
        }
    }

    // Common ordinary implementation reuse: the fixture route and the portable writable route
    // are the same custody type, provisioned independently with fixed read-only authority.
    @Test
    void fixtureRouteReusesTheCommonOrdinaryCustodyReadOnly() throws Exception {
        populate();
        Path writableRoot =
                Files.createDirectories(root.resolveSibling(root.getFileName() + "-portable"));
        try (ProtosOrdinaryTreeFilesystemBackend fixture = provision();
                ProtosOrdinaryTreeFilesystemBackend portable =
                        ProtosOrdinaryTreeFilesystemBackend.provisionWritable(writableRoot)) {
            assertSame(ProtosOrdinaryTreeFilesystemBackend.class, fixture.getClass());
            assertSame(fixture.getClass(), portable.getClass());
            assertFalse(fixture.writableAuthority());
            assertTrue(portable.writableAuthority());
            assertSame(ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                    fixture.librarySupport());
            Opened file = open(fixture, "data.txt");
            assertEquals(1, fixture.openResourceCountForTesting());
            assertEquals(0, portable.openResourceCountForTesting());
            assertEquals("fixture-data\n", read(file.resource()));
            assertTrue(close(file.resource()));
            assertEquals(0, fixture.openResourceCountForTesting());
        }
    }

    private record Opened(ProtosFileFlow.ReadableResource resource, Runnable release) {}

    private static Opened open(ProtosOrdinaryTreeFilesystemBackend backend, String path) {
        Opened[] opened = new Opened[1];
        boolean[] failed = new boolean[1];
        backend.open(
                new ProtosPathComponents(List.of(path.split("/"))),
                ProtosFilesystemOpenOptions.defaults(),
                new ProtosStandardFilesystemProtocol.OpenCompletion() {
                    @Override
                    public boolean commitPortableEffect() {
                        throw new AssertionError("a strict read commits no portable effect");
                    }

                    @Override
                    public void succeeded(
                            ProtosFileFlow.Resource resource,
                            ProtosFileFlow.Capabilities capabilities,
                            Runnable releaseIfUntransferred) {
                        assertTrue(capabilities.readable() && !capabilities.writable());
                        // The shared selected-channel resource exposes only this restricted
                        // fixture descriptor: no optional File operation is advertised.
                        assertFalse(capabilities.seekable() || capabilities.sized()
                                || capabilities.truncatable() || capabilities.syncable());
                        opened[0] =
                                new Opened(
                                        assertInstanceOf(
                                                ProtosFileFlow.ReadableResource.class, resource),
                                        releaseIfUntransferred);
                    }

                    @Override
                    public void failed() {
                        failed[0] = true;
                    }
                });
        assertTrue(failed[0] != (opened[0] != null));
        return opened[0];
    }

    /** Reads the whole resource, or answers {@code null} when a read fails. */
    private static String read(ProtosFileFlow.ReadableResource resource) {
        StringBuilder text = new StringBuilder();
        boolean[] state = new boolean[2];
        long position = 0;
        while (true) {
            byte[][] data = new byte[1][];
            state[0] = false;
            state[1] = false;
            resource.readAt(
                    position,
                    4096,
                    new ProtosFileFlow.ReadCompletion() {
                        @Override
                        public void data(byte[] bytes) {
                            data[0] = bytes;
                        }

                        @Override
                        public void eof() {
                            state[0] = true;
                        }

                        @Override
                        public void failed() {
                            state[1] = true;
                        }
                    });
            if (state[1]) {
                return null;
            }
            if (state[0]) {
                return text.toString();
            }
            assertNotNull(data[0]);
            text.append(new String(data[0], StandardCharsets.UTF_8));
            position += data[0].length;
        }
    }

    private static boolean close(ProtosFileFlow.Resource resource) {
        boolean[] succeeded = new boolean[1];
        resource.close(
                new ProtosFileFlow.CloseCompletion() {
                    @Override
                    public void succeeded() {
                        succeeded[0] = true;
                    }

                    @Override
                    public void failed() {}
                });
        return succeeded[0];
    }

    /** One direct metadata observation: the kind, {@code "absent"} or {@code "failed"}. */
    private static String observe(ProtosOrdinaryTreeFilesystemBackend backend, String... path) {
        String[] outcome = new String[1];
        backend.metadata(
                new ProtosPathComponents(List.of(path)),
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

    // 10: the complete component sequence is validated before any observation.
    @Test
    void invalidComponentsFailBeforeAnyObservation() throws Exception {
        populate();
        try (ProtosOrdinaryTreeFilesystemBackend backend = provision()) {
            assertEquals("absent", observe(backend, "missing", "child"));
            for (String invalid : List.of("", ".", "..", "a/b", "a" + (char) 0 + "b")) {
                assertEquals("failed", observe(backend, "missing", invalid), invalid);
                assertEquals("failed", observe(backend, invalid), invalid);
            }
            // Valid POSIX names that Windows reserves stay valid on a POSIX provider.
            if (root.getFileSystem().getSeparator().equals("/")) {
                Files.writeString(root.resolve("CON.txt"), "posix");
                Files.writeString(root.resolve("trailing."), "posix");
                assertEquals("REGULAR", observe(backend, "CON.txt"));
                assertEquals("REGULAR", observe(backend, "trailing."));
                assertEquals("absent", observe(backend, "name:stream"));
            }
            backend.close();
            assertEquals("failed", observe(backend, "data.txt"), "revoked custody fails");
            assertEquals("failed", observe(backend, "missing"), "revocation is never absence");
        }
    }
}
