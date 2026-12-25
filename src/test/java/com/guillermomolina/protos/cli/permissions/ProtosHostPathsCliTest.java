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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I222 / D310-G: {@code hostPaths.locate} turns host path text into a Filesystem and a Path. */
@org.junit.jupiter.api.parallel.Isolated
final class ProtosHostPathsCliTest {
    /**
     * For each argument, prints the content of {@code here.txt} in the located directory and the
     * located Path, or the category of the failure. A leading {@code follow:} selects
     * {@code followLink}.
     */
    private static final String LOCATE =
            """
            Files: import("std:io/files")
            Paths: import("std:io/paths")
            describe: (text, follow) => {
                IOError.handle(() => {
                    InvalidIOArgument.handle(() => {
                        source: hostPaths.locate(text, followLink: follow).value()
                        marker: Path.relative().child("here.txt")
                        Files.readAllText(source.filesystem, marker, Encoding.UTF8).value() +
                            "|" + Paths.format(source.path)
                    }, (error) => { "invalid" })
                }, (error) => { "io-error" })
            }
            follow: false
            for(text in process.args()) {
                if(text == "follow:") {
                    follow = true
                } else {
                    print(describe(text, follow))
                }
            }
            """;

    @TempDir Path temporary;
    private Path root;

    private record Result(int code, String stdout, String stderr) {}

    @BeforeEach
    void createTree() throws Exception {
        assumeTrue(File.separatorChar == '/', "the fixture uses POSIX paths and links");
        root = temporary.toRealPath();
        for (String name : List.of("a", "target", "target/inner")) {
            Path directory = Files.createDirectories(root.resolve(name));
            Files.writeString(directory.resolve("here.txt"), directory.getFileName().toString());
        }
        Files.writeString(root.resolve("here.txt"), "root");
        Files.writeString(root.resolve("target/file.txt"), "content");
        Files.createSymbolicLink(root.resolve("a/link"), Path.of("../target/inner"));
        Files.createSymbolicLink(root.resolve("a/file-link"), Path.of("../target/file.txt"));
        Files.createSymbolicLink(root.resolve("a/broken"), Path.of("missing"));
    }

    private static Result run(String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                arguments,
                                new ByteArrayInputStream(new byte[0]),
                                new PrintStream(out),
                                new PrintStream(err));
        return new Result(
                code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void assertOutput(String expected, Result result) {
        assertEquals(0, result.code(), result.stderr());
        assertEquals(expected, result.stdout(), result.stderr());
    }

    private static Result locate(String... texts) {
        List<String> arguments = new ArrayList<>(List.of("-e", LOCATE));
        arguments.addAll(List.of(texts));
        return run(arguments.toArray(String[]::new));
    }

    @Test
    void absoluteTextNamesAnEntryOfItsRealParent() {
        assertOutput(
                "target|file.txt\na|absent.txt\ninner|x\ntarget|x\nroot|a\n",
                locate(
                        root + "/target/file.txt",
                        root + "/a/absent.txt",
                        root + "/a/link/x",
                        // The parent of the link's target, not the directory that holds the link.
                        root + "/a/link/../x",
                        root + "/a/../a"));
    }

    @Test
    void relativeTextStartsAtTheLaunchDirectory() throws Exception {
        var result =
                ProtosI211StandaloneInterruptionTest.executable(
                        root.resolve("a"),
                        "-e",
                        LOCATE,
                        "here.txt",
                        "../target/file.txt",
                        "..",
                        ".",
                        "link/../file.txt",
                        "~");
        assertEquals(0, result.code(), result.stderr());
        assertEquals(
                "a|here.txt\ntarget|file.txt\nroot|\na|\ntarget|file.txt\na|~\n",
                result.stdout());
    }

    @Test
    void textWithoutAFinalNameIsTheDirectoryItself() {
        assertOutput(
                "target|\ninner|\ntarget|\na|\nio-error\nio-error\n",
                locate(
                        root + "/target/",
                        root + "/a/link/",
                        root + "/a/link/..",
                        root + "/a/.",
                        root + "/target/file.txt/",
                        root + "/absent/"));
        assertOutput(
                "true\n",
                run("-e", "print(hostPaths.locate(\"/\").value().path == Path.relative())"));
    }

    @Test
    void aFinalLinkIsFollowedOnlyWhenRequested() {
        assertOutput(
                "a|file-link\na|link\na|broken\n"
                        + "target|file.txt\ntarget|inner\nio-error\ntarget|file.txt\na|absent\n",
                locate(
                        root + "/a/file-link",
                        root + "/a/link",
                        root + "/a/broken",
                        "follow:",
                        root + "/a/file-link",
                        root + "/a/link",
                        root + "/a/broken",
                        root + "/target/file.txt",
                        root + "/a/absent"));
    }

    @Test
    void failuresDistinguishArgumentsFromTheHost() {
        assertOutput(
                "io-error\nio-error\ninvalid\n",
                locate(root + "/absent/x", root + "/target/file.txt/x", ""));
        assertOutput(
                "invalid\ninvalid\ninvalid\n",
                run(
                        "-e",
                        """
                        attempt: (body) => {
                            InvalidIOArgument.handle(() => { body().value() }, (error) => { "invalid" })
                        }
                        print(attempt(() => { hostPaths.locate(1) }))
                        print(attempt(() => { hostPaths.locate("/", followLink: 1) }))
                        print(attempt(() => { hostPaths.locate("/a\\u{0}b") }))
                        """));
        assertTrue(Files.notExists(root.resolve("absent")));
    }

    @Test
    void locatedFilesystemsWorkWithTheFilesLibrary() throws Exception {
        assertOutput(
                "content\ntrue\ntrue\n",
                run(
                        "-e",
                        """
                        Files: import("std:io/files")
                        base: process.args().at(0)
                        source: hostPaths.locate(base + "/target").value()
                        copy: hostPaths.locate(base + "/a/copy").value()
                        Files.copyTree(source.filesystem, source.path, copy.filesystem, copy.path).value()
                        file: hostPaths.locate(base + "/a/copy/file.txt").value()
                        print(Files.readAllText(file.filesystem, file.path, Encoding.UTF8).value())
                        created: hostPaths.locate(base + "/a/new.txt").value()
                        Files.writeNewText(created.filesystem, created.path, "new", Encoding.UTF8).value()
                        print(Error.handle(() => { created.path = null; false }, (error) => { true }))
                        print(source.filesystem !== copy.filesystem)
                        """,
                        root.toString()));
        assertEquals("inner", Files.readString(root.resolve("a/copy/inner/here.txt")));
        assertEquals("new", Files.readString(root.resolve("a/new.txt")));
    }

    @Test
    void theCapabilityDoesNotReachActorsOrParallelWork() throws Exception {
        Files.writeString(
                root.resolve("worker.protos"),
                "worker: () => { { echo: (value) => { null } } }\nnull\n");
        Path main =
                Files.writeString(
                        root.resolve("main.protos"),
                        """
                        worker: Actor.spawn("./worker.protos", "worker")
                        located: hostPaths.locate("/").value()
                        for(value in [hostPaths, located]) {
                            print(NonTransferableValue.handle(
                                () => { worker.request("echo", value).value(); "sent" },
                                (error) => { "refused" }))
                            print(NonParallelValue.handle(
                                () => { ((item) => { null }).parallel(value).value(); "sent" },
                                (error) => { "refused" }))
                        }
                        worker.stop()
                        """);
        assertOutput("refused\nrefused\nrefused\nrefused\n", run(main.toString()));
    }

    @Test
    void theOptionIsValuelessGivenOnceAndOnlyForApplications() {
        for (String[] arguments :
                new String[][] {
                    {"--allow-host-paths=/", "-e", "1"},
                    {"--allow-host-paths", "--allow-host-paths", "-e", "1"},
                    {"--allow-host-paths", "run", "--allow-host-paths", "Main"},
                    {"--allow-host-paths", "test"},
                    {"package", "--allow-host-paths"},
                    {"--allow-host-paths", "lint"},
                    {"lint", "--allow-host-paths"},
                    {"--allow-host-paths", "--help"}
                }) {
            Result result = run(arguments);
            assertEquals(2, result.code(), String.join(" ", arguments));
            assertEquals("", result.stdout(), String.join(" ", arguments));
        }
    }

    @Test
    void theExplicitOptionGrantsTheCapabilityAlone() {
        Result result =
                run("--allow-host-paths", "-e", LOCATE, root + "/target/file.txt");
        assertOutput("target|file.txt\n", result);
        assertFalse(result.stderr().contains("protos:"), result.stderr());
    }
}
