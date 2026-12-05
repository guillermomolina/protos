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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.source.Source;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * The prepared bootstrap artifact the build generated into {@code target/generated-bootstrap}:
 * its index covers the exact admitted inventory in manifest order, every payload is present
 * with its recorded digest and is admitted for its exact source, and each prepared projection
 * of an Object Closure corresponds to exactly one planned member of the initial Object code.
 * Nothing here executes a payload or depends on the generator classes.
 */
final class ProtosPreparedBootstrapArtifactTest {
    private static final Path TRUSTED_ROOT = Path.of("protos");
    private static final Path ARTIFACT = Path.of("target", "generated-bootstrap");
    private static final int OBJECT_SOURCE_CLOSURES = 7;

    private record SourceEntry(int ordinal, String identity, String sourceSha, String payload, String payloadSha) {}

    private record Projection(int group, int member, String payload, String payloadSha) {}

    @Test
    void theGeneratedArtifactIsCompleteIntactAndPathFree() throws Exception {
        assertTrue(Files.isDirectory(ARTIFACT), "process-classes generates " + ARTIFACT);
        assertFalse(Files.exists(Path.of("target", "generated-bootstrap.staging")), "no staging remains");
        ProtosBootstrapArtifactGenerator.SeedAdmission admitted =
                ProtosBootstrapArtifactGenerator.SeedAdmission.admit(TRUSTED_ROOT);
        byte[] manifest = Files.readAllBytes(TRUSTED_ROOT.resolve(ProtosCompilerFrontend.MANIFEST));
        List<String> inventory = List.of(new String(manifest, StandardCharsets.UTF_8).split("\n"));

        byte[] indexBytes = Files.readAllBytes(ARTIFACT.resolve("index"));
        String index = new String(indexBytes, StandardCharsets.UTF_8);
        assertTrue(index.endsWith("end\n"), "a complete index");
        List<String> lines = List.of(index.split("\n"));
        assertEquals("protos-prepared-bootstrap 1", lines.get(0));
        assertTrue(lines.get(1).matches("graalvm \\S+"), lines.get(1));
        assertEquals("manifest " + ProtosCompilerFrontend.sha256(manifest), lines.get(2));

        List<SourceEntry> sources = new ArrayList<>();
        List<Projection> projections = new ArrayList<>();
        for (String line : lines.subList(3, lines.size() - 1)) {
            String[] fields = line.split(" ");
            switch (fields[0]) {
                case "source" -> {
                    assertEquals(6, fields.length, line);
                    assertTrue(projections.isEmpty(), "sources precede projections");
                    sources.add(new SourceEntry(
                            Integer.parseInt(fields[1]), fields[2], fields[3], fields[4], fields[5]));
                }
                case "object-projection" -> {
                    assertEquals(5, fields.length, line);
                    projections.add(new Projection(
                            Integer.parseInt(fields[1]), Integer.parseInt(fields[2]), fields[3], fields[4]));
                }
                default -> throw new AssertionError("unknown index line " + line);
            }
        }

        assertEquals(inventory.size(), sources.size(), "complete inventory");
        Set<String> payloads = new HashSet<>();
        for (int ordinal = 0; ordinal < sources.size(); ordinal++) {
            SourceEntry entry = sources.get(ordinal);
            assertEquals(ordinal, entry.ordinal());
            assertEquals(inventory.get(ordinal), entry.identity(), "manifest order");
            assertTrue(entry.identity().startsWith(ProtosCompilerFrontend.IDENTITY_PREFIX), entry.identity());
            assertEquals(ProtosCompilerFrontend.sha256(admitted.exactBytes(entry.identity())), entry.sourceSha());
            assertTrue(payloads.add(entry.payload()), "distinct payload " + entry.payload());
            assertPayload(entry.payload(), entry.payloadSha());
        }
        assertEquals(OBJECT_SOURCE_CLOSURES, projections.size(), "one projection per Object source Closure");
        Set<Integer> members = new HashSet<>();
        for (Projection projection : projections) {
            assertEquals(0, projection.group(), "projections refer to the initial Object group");
            assertTrue(members.add(projection.member()), "one projection per member");
            assertTrue(payloads.add(projection.payload()), "distinct payload " + projection.payload());
            assertPayload(projection.payload(), projection.payloadSha());
        }
        try (Stream<Path> files = Files.list(ARTIFACT)) {
            Set<String> present = new HashSet<>();
            files.forEach(file -> present.add(file.getFileName().toString()));
            payloads.add("index");
            assertEquals(payloads, present, "exactly the indexed files");
        }

        String root = TRUSTED_ROOT.toAbsolutePath().normalize().toString();
        String checkout = Path.of("").toAbsolutePath().normalize().toString();
        for (String forbidden : List.of(root, checkout)) {
            assertFalse(index.contains(forbidden), "the index names no absolute path");
            for (String payload : payloads) {
                byte[] bytes = Files.readAllBytes(ARTIFACT.resolve(payload));
                assertFalse(contains(bytes, forbidden.getBytes(StandardCharsets.UTF_8)), payload);
                assertFalse(contains(bytes, forbidden.getBytes(StandardCharsets.UTF_16BE)), payload);
            }
        }

        SourceEntry object = sources.stream()
                .filter(entry -> entry.identity().equals(ProtosCompilerFrontend.STANDARD_OBJECT))
                .findFirst()
                .orElseThrow();
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                for (SourceEntry entry : sources) {
                    ProtosPreparedCode code = read(admitted, entry.identity(), entry.payload());
                    assertTrue(code.groupCount() >= 1, entry.identity());
                }
                ProtosPreparedCode initial = read(admitted, object.identity(), object.payload());
                ProtosPreparedCode.LocalGroups initialGroups = groups(initial);
                for (Projection projection : projections) {
                    ProtosClosureExecutionPlan original = initialGroups.plan(
                            new ProtosPreparedCode.Member(initial, projection.group(), projection.member()));
                    assertNotNull(original, "member " + projection.member() + " is a planned Closure");
                    ProtosPreparedCode prepared = read(admitted, object.identity(), projection.payload());
                    ProtosPreparedCode.LocalGroups groups = groups(prepared);
                    ProtosClosureExecutionPlan plan = groups.entryPlan();
                    assertNull(plan.definitionForRuntime(), "no canonical definition");
                    assertEquals(original.definitionMetadataForRuntime().span(),
                            plan.definitionMetadataForRuntime().span(), "member " + projection.member());
                    assertEquals(original.definitionMetadataForRuntime().parameters(),
                            plan.definitionMetadataForRuntime().parameters(), "member " + projection.member());
                    assertEquals(original.capturedCellNamesForTooling(), plan.capturedCellNamesForTooling());
                    assertEquals(original.creatorCellIndicesForTooling(), plan.creatorCellIndicesForTooling());
                    assertEquals(original.returnHomeProvenUnobservableForRuntime(),
                            plan.returnHomeProvenUnobservableForRuntime());
                    initialGroups.rootNodes(0).ensureSourceInformation();
                    groups.rootNodes(0).ensureSourceInformation();
                    assertEquals(original.bytecodeActivationRootForTesting().getSourceSection().getCharIndex(),
                            plan.bytecodeActivationRootForTesting().getSourceSection().getCharIndex());
                    assertEquals(original.bytecodeActivationRootForTesting().getSourceSection().getCharLength(),
                            plan.bytecodeActivationRootForTesting().getSourceSection().getCharLength());
                }
            } finally {
                context.leave();
            }
        }
    }

    private static void assertPayload(String payload, String sha) throws Exception {
        assertFalse(payload.contains("/") || payload.contains("\\"), "a flat payload name " + payload);
        Path file = ARTIFACT.resolve(payload);
        assertTrue(Files.isRegularFile(file), "payload present " + payload);
        assertEquals(sha, ProtosCompilerFrontend.sha256(Files.readAllBytes(file)), "payload digest " + payload);
    }

    private static ProtosPreparedCode read(
            ProtosBootstrapArtifactGenerator.SeedAdmission admitted, String identity, String payload) throws Exception {
        String characters = new String(admitted.exactBytes(identity), StandardCharsets.UTF_8);
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, identity).build();
        return ProtosPreparedCode.read(Files.readAllBytes(ARTIFACT.resolve(payload)), source);
    }

    private static ProtosPreparedCode.LocalGroups groups(ProtosPreparedCode code) {
        return ProtosLanguageContext.current().preparedCodeGroups(code);
    }

    private static boolean contains(byte[] bytes, byte[] part) {
        for (int start = 0; start + part.length <= bytes.length; start++) {
            if (Arrays.equals(bytes, start, start + part.length, part, 0, part.length)) {
                return true;
            }
        }
        return false;
    }
}
