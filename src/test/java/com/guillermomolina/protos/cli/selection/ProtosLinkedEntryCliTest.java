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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** D319-B1: a direct entry selected through a symbolic link imports from its real directory. */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
final class ProtosLinkedEntryCliTest {
    private record Result(int code, String out, String err) {}

    @TempDir Path directory;
    private Path bin;
    private Path project;
    private Path main;

    @BeforeEach
    void layout() throws Exception {
        bin = Files.createDirectory(directory.resolve("bin"));
        project = Files.createDirectory(directory.resolve("project"));
        main = project.resolve("main.protos");
        Files.writeString(project.resolve("util.protos"), "value: \"real\"\n");
        Files.writeString(bin.resolve("util.protos"), "value: \"beside the link\"\n");
    }

    @Test
    void importsStartFromTheRealFileThroughAChainOfRelativeLinks() throws Exception {
        Files.writeString(main, "print(import(\"./util.protos\").value)\n");
        link(bin.resolve("first"), Path.of("..", "project", "main.protos"));
        Path chained = link(directory.resolve("second"), Path.of("bin", "first"));

        assertOutput("real\n", run(chained.toString()));
    }

    @Test
    void importingTheRealFileReturnsTheInitialInstance() throws Exception {
        Files.writeString(
                main,
                """
                print("main")
                marker: Object()
                Peer: import("./peer.protos")
                print(Peer.entryMarker === marker)
                """);
        Files.writeString(
                project.resolve("peer.protos"),
                "Main: import(\"./main.protos\")\nentryMarker: Main.marker\n");

        for (Path directoryOfLink : new Path[] {bin, project}) {
            Path entry = link(directoryOfLink.resolve("start"), main);
            assertOutput("main\ntrue\n", run(entry.toString()));
        }
    }

    @Test
    void anEntryBelowALinkedDirectoryIsNotALinkedEntry() throws Exception {
        Files.writeString(main, "print(import(\"./util.protos\").value)\n");
        Path linkedDirectory = link(directory.resolve("linked"), project);

        assertOutput("real\n", run(linkedDirectory.resolve("main.protos").toString()));
    }

    @Test
    void linksInImportsAndPathsOutsideTheRealRootAreStillRejected() throws Exception {
        link(project.resolve("alias.protos"), Path.of("util.protos"));
        Path entry = link(bin.resolve("start"), main);

        for (String specifier : new String[] {"./alias.protos", "../bin/util.protos"}) {
            Files.writeString(main, "import(\"" + specifier + "\")\n");
            Result result = run(entry.toString());
            assertEquals(1, result.code(), specifier);
            assertTrue(result.err().startsWith("Error:"), result.err());
        }
    }

    @Test
    void diagnosticsShowTheLinkForTheEntry() throws Exception {
        Files.writeString(main, "Boom: import(\"./boom.protos\")\nBoom.fail()\n");
        Files.writeString(
                project.resolve("boom.protos"), "fail: () => { Error().signal() }\n");
        Path entry = link(bin.resolve("start"), main);

        Result result = run(entry.toString());

        assertEquals(1, result.code());
        assertTrue(result.err().contains("boom.protos:1"), result.err());
        assertTrue(result.err().contains("start:2"), result.err());
        assertFalse(result.err().contains("main.protos"), result.err());
    }

    @Test
    void brokenAndCircularLinksAreReadErrorsBeforeExecution() throws Exception {
        Path broken = link(bin.resolve("broken"), Path.of("missing.protos"));
        Path circular = link(bin.resolve("circular"), Path.of("circular"));

        for (Path entry : new Path[] {broken, circular}) {
            Result direct = run(entry.toString());
            assertEquals(1, direct.code());
            assertTrue(direct.err().startsWith("protos: cannot read " + entry), direct.err());

            Result debug = run("debug", entry.toString());
            assertEquals(1, debug.code());
            assertEquals("", debug.out());
            assertTrue(debug.err().startsWith("protos debug: cannot read " + entry), debug.err());

            Result service = run("--service=service", entry.toString());
            assertEquals(1, service.code());
            assertTrue(service.err().startsWith("protos service: "), service.err());
        }
    }

    /** An open file that was deleted has a link in /proc, but no real location. */
    @Test
    void anEntryWithoutARealLocationRunsAndItsRelativeImportsFail() throws Exception {
        Path descriptors = Path.of("/proc/self/fd");
        assumeTrue(Files.isDirectory(descriptors));
        Files.writeString(main, "print(\"ran\")\nimport(\"./util.protos\")\n");

        try (InputStream held = Files.newInputStream(main)) {
            Files.delete(main);
            Result result = run(descriptorOfDeleted(descriptors, main).toString());

            assertEquals(1, result.code());
            assertEquals("ran\n", result.out());
            assertTrue(result.err().startsWith("Error:"), result.err());
        }
    }

    @Test
    void serviceImportsFromTheRealDirectory() throws Exception {
        Files.writeString(
                main,
                """
                Util: import("./util.protos")
                service: () => {
                    behavior: {
                        finish: () => {
                            writer: TextWriter(process.stdout(), process.stdoutEncoding())
                            writer.writeLine(Util.value).value()
                            Actor.current().stop()
                            null
                        }
                    }
                    Actor.current().send("finish")
                    behavior
                }
                """);
        Path entry = link(bin.resolve("start"), main);

        assertOutput("real\n", run("--service=service", entry.toString()));
    }

    private static Path descriptorOfDeleted(Path descriptors, Path deleted) throws IOException {
        String expected =
                deleted.subpath(deleted.getNameCount() - 3, deleted.getNameCount())
                        + " (deleted)";
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(descriptors)) {
            for (Path entry : entries) {
                try {
                    if (Files.readSymbolicLink(entry).toString().endsWith(expected)) {
                        return entry;
                    }
                } catch (NoSuchFileException closedMeanwhile) {
                    // Another descriptor of this JVM closed while the directory was listed.
                }
            }
        }
        throw new AssertionError("no open descriptor for " + deleted);
    }

    private static Path link(Path link, Path target) {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            assumeTrue(false, "symbolic links unavailable: " + unavailable);
            return link;
        }
    }

    private static void assertOutput(String expected, Result result) {
        assertEquals(0, result.code(), result.err());
        assertEquals(expected, result.out());
        assertTrue(result.err().isBlank(), result.err());
    }

    private static Result run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                args,
                                InputStream.nullInputStream(),
                                new PrintStream(out),
                                new PrintStream(err));
        return new Result(
                code,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }
}
