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
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ProtosCoreSourceNamingArchitectureTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static final Set<String> CANONICAL_ONE_OWNER_SOURCES =
            Set.of(
                    "Object.protos",
                    "Context.protos",
                    "Number.protos",
                    "Integer.protos",
                    "SmallInteger.protos",
                    "BigInteger.protos",
                    "Fraction.protos",
                    "Float.protos",
                    "Complex.protos",
                    "Error.protos",
                    "InvalidReturn.protos",
                    "Array.protos",
                    "Any.protos",
                    "Capture.protos",
                    "String.protos",
                    "Encoding.protos",
                    "Map.protos",
                    "IdentityMap.protos",
                    "Path.protos",
                    "IpAddress.protos",
                    "IpEndpoint.protos",
                    "Network.protos",
                    "TcpConnection.protos",
                    "TcpListener.protos",
                    "TcpAcceptor.protos",
                    "Resolver.protos",
                    "Future.protos",
                    "Actor.protos",
                    "Process.protos",
                    "TextReader.protos",
                    "TextWriter.protos",
                    "Bytes.protos",
                    "Entropy.protos",
                    "Clock.protos",
                    "Timing.protos",
                    "Execution.protos",
                    "ChildProcess.protos",
                    "ExitStatus.protos",
                    "ChildStdin.protos",
                    "ChildOutput.protos");

    private static final Set<String> EXECUTION_SOURCE_NAMES =
            Set.of(
                    "Execution.protos",
                    "ChildProcess.protos",
                    "ExitStatus.protos",
                    "ChildStdin.protos",
                    "ChildOutput.protos");

    private static final Set<String> REVIEWED_RESPONSIBILITY_SOURCES =
            Set.of(
                    "error_taxonomy.protos",
                    "import.protos",
                    "prelude.protos",
                    // D235-B1-F: one paired owner of Range and InvertedRange.
                    "Range.protos",
                    // D241-B / I148: the private source Filesystem open method; it owns no
                    // prototype and is bound per host-provisioned capability.
                    "filesystem/Open.protos",
                    // I222: the private source hostPaths locate method, bound the same way.
                    "filesystem/HostPaths.protos");

    private static final Set<String> NETWORK_SOURCE_NAMES =
            Set.of(
                    "IpAddress.protos",
                    "IpEndpoint.protos",
                    "Network.protos",
                    "TcpConnection.protos",
                    "TcpListener.protos",
                    "TcpAcceptor.protos",
                    "Resolver.protos");

    private static Path sourcePath(String name) {
        // D243-C: Entropy is a one-owner Core source in its own directory.
        if (name.equals("Clock.protos")) {
            return CORE.resolve("clock").resolve(name);
        }
        if (name.equals("Timing.protos")) {
            return CORE.resolve("timing").resolve(name);
        }
        if (EXECUTION_SOURCE_NAMES.contains(name)) {
            return CORE.resolve("execution").resolve(name);
        }
        if (name.equals("Entropy.protos")) {
            return CORE.resolve("entropy").resolve(name);
        }
        return NETWORK_SOURCE_NAMES.contains(name)
                ? CORE.resolve("network").resolve(name)
                : CORE.resolve(name);
    }

    @Test
    void everyCoreSourceNameIsEitherCanonicalOneOwnerOrExplicitlyReviewed()
            throws IOException {
        Set<String> expected = new HashSet<>();
        for (String name : CANONICAL_ONE_OWNER_SOURCES) {
            expected.add(CORE.relativize(sourcePath(name)).toString());
        }
        expected.addAll(REVIEWED_RESPONSIBILITY_SOURCES);

        Set<String> actual;
        try (var paths = Files.walk(CORE)) {
            actual =
                    paths.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".protos"))
                            .map(path -> CORE.relativize(path).toString())
                            .collect(Collectors.toSet());
        }

        assertEquals(expected, actual);
    }

    @Test
    void oneOwnerSourcesCarryTheRequiredPartFiveNotice() throws IOException {
        String required =
                "// THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE";
        for (String name : CANONICAL_ONE_OWNER_SOURCES) {
            String source = Files.readString(sourcePath(name), StandardCharsets.UTF_8);
            assertTrue(source.startsWith(required), name);
        }
    }
}
