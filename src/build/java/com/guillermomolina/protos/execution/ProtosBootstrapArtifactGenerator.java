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

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;

/**
 * Build-time producer of the prepared bootstrap artifact: the prepared code of every source of
 * the admitted bootstrap inventory, the prepared Context-local projections of the source-backed
 * Closures the standard Object publishes, and one private index of them.
 *
 * <p>Runs in its own JVM during the build, in one new Context. Object is published there by the
 * single existing publication procedure, supplied with Object code this producer compiled and
 * captured; every other inventory source is compiled and captured, never executed. Every source
 * is recognized from its generated seed Surface and compiled through the single
 * compile-from-Surface tail; every payload is written by the generated serialization of its
 * groups. No Process, Task or private compiler Context is created.
 *
 * <p>The output directory is written completely in a staging directory and published only once
 * every payload and check succeeded; any failure fails the generation and leaves no artifact.
 */
public final class ProtosBootstrapArtifactGenerator {
    /** The contract of the artifact layout and of its index. */
    static final String CONTRACT = "protos-prepared-bootstrap 1";
    static final String INDEX = "index";

    /** The slots of the source-backed Closures Object publishes; used only to obtain them. */
    static final List<String> OBJECT_SOURCE_CLOSURES =
            List.of("init", "==", "match", "createSlot", "updateSlot", "ifNull", "ifNotNull");

    private ProtosBootstrapArtifactGenerator() {}

    /**
     * Arguments: the trusted source root, the output directory and the exact GraalVM/Truffle
     * version of the build.
     */
    public static void main(String[] arguments) throws IOException {
        if (arguments.length != 3) {
            throw new IllegalArgumentException(
                    "usage: ProtosBootstrapArtifactGenerator <trusted-root> <output> <graalvm-version>");
        }
        generate(Path.of(arguments[0]), Path.of(arguments[1]), arguments[2]);
    }

    /** Generates the complete artifact into {@code output}, replacing any earlier artifact. */
    static void generate(Path trustedRoot, Path output, String graalVersion) throws IOException {
        Objects.requireNonNull(trustedRoot, "trustedRoot");
        Objects.requireNonNull(graalVersion, "graalVersion");
        if (graalVersion.isBlank() || graalVersion.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("invalid GraalVM version " + graalVersion);
        }
        Path target = output.toAbsolutePath().normalize();
        Path staging = target.resolveSibling(target.getFileName() + ".staging");
        deleteTree(target);
        deleteTree(staging);
        Files.createDirectories(staging);

        ProtosCompilerFrontend.SeedAdmission admitted =
                ProtosCompilerFrontend.SeedAdmission.admit(trustedRoot);
        byte[] manifest = Files.readAllBytes(
                trustedRoot.resolve(ProtosCompilerFrontend.MANIFEST));
        List<String> inventory = List.of(
                new String(manifest, StandardCharsets.UTF_8).split("\n"));
        if (!inventory.contains(ProtosCompilerFrontend.STANDARD_OBJECT)) {
            throw new IllegalStateException("the bootstrap inventory has no standard Object");
        }

        Map<String, byte[]> payloads = new TreeMap<>();
        StringBuilder index = new StringBuilder();
        index.append(CONTRACT).append('\n');
        index.append("graalvm ").append(graalVersion).append('\n');
        index.append("manifest ").append(ProtosCompilerFrontend.sha256(manifest)).append('\n');

        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Generation generation = new Generation(admitted);
                ObjectCode object = generation.publishObject();

                List<String> sourceLines = new ArrayList<>();
                for (int ordinal = 0; ordinal < inventory.size(); ordinal++) {
                    String identity = inventory.get(ordinal);
                    byte[] bytes = identity.equals(ProtosCompilerFrontend.STANDARD_OBJECT)
                            ? object.initial()
                            : generation.captureSource(identity);
                    String payload = String.format(java.util.Locale.ROOT, "source-%03d.code", ordinal);
                    payloads.put(payload, bytes);
                    sourceLines.add("source " + ordinal + " " + identity + " "
                            + ProtosCompilerFrontend.sha256(admitted.exactBytes(identity)) + " "
                            + payload + " " + ProtosCompilerFrontend.sha256(bytes));
                }
                for (String line : sourceLines) {
                    index.append(line).append('\n');
                }
                for (Map.Entry<Integer, byte[]> variant : object.projections().entrySet()) {
                    int member = variant.getKey();
                    String payload = String.format(java.util.Locale.ROOT, "object-projection-%03d.code", member);
                    payloads.put(payload, variant.getValue());
                    index.append("object-projection 0 ").append(member).append(' ')
                            .append(payload).append(' ')
                            .append(ProtosCompilerFrontend.sha256(variant.getValue())).append('\n');
                }
                if (ProtosLanguageContext.current().embeddedProcessOrNull() != null) {
                    throw new IllegalStateException("generation created an application Process");
                }
            } finally {
                context.leave();
            }
        }
        index.append("end\n");

        for (Map.Entry<String, byte[]> payload : payloads.entrySet()) {
            Files.write(staging.resolve(payload.getKey()), payload.getValue());
        }
        Files.writeString(staging.resolve(INDEX), index.toString(), StandardCharsets.UTF_8);
        Files.move(staging, target);
    }

    /** The prepared Object before its publication and its projections by initial member. */
    record ObjectCode(byte[] initial, Map<Integer, byte[]> projections) {}

    /** One generation inside the entered generator Context. */
    private static final class Generation {
        private final ProtosCompilerFrontend.SeedAdmission admitted;
        private final ProtosSourceCompiler compiler = new ProtosSourceCompiler();
        private final ProtosLanguageContext context = ProtosLanguageContext.current();

        Generation(ProtosCompilerFrontend.SeedAdmission admitted) {
            this.admitted = admitted;
        }

        /**
         * Publishes Object through the existing publication, supplied with Object code compiled
         * here and captured before it runs, then prepares the Context-local projections of the
         * Closures that publication installed.
         */
        ObjectCode publishObject() {
            ProtosObjectValue object = ProtosObjectValue.rootObject();
            if (object.isFrozen()) {
                throw new IllegalStateException("Object is already published in the generator JVM");
            }
            String identity = ProtosCompilerFrontend.STANDARD_OBJECT;
            String characters = characters(identity);
            SurfaceSequence surface = admitted.seedSurface(identity, characters);
            Source source = admittedSource(identity, characters);

            ProtosBytecodeRootNode[] entry = new ProtosBytecodeRootNode[1];
            byte[][] initial = new byte[1][];
            new ProtosCoreBootstrap(new ProtosSourceFileLoader()).publishStandardRoot(() -> {
                if (object.isFrozen()) {
                    throw new IllegalStateException("Object was published before its code was captured");
                }
                RootCallTarget target = compiler.compileSurface(source, context.languageForRuntime(), surface);
                entry[0] = (ProtosBytecodeRootNode) target.getRootNode();
                initial[0] = ProtosPreparedCode.capture(entry[0], source);
                return target;
            });
            if (entry[0] == null || initial[0] == null) {
                throw new IllegalStateException("the publication did not require Object code");
            }
            if (!object.isFrozen() || object != ProtosObjectValue.rootObject()) {
                throw new IllegalStateException("the publication did not freeze the same Object");
            }
            if (context.embeddedProcessOrNull() != null) {
                throw new IllegalStateException("Object publication created an application Process");
            }

            Map<Integer, byte[]> projections = new TreeMap<>();
            for (String selector : OBJECT_SOURCE_CLOSURES) {
                ProtosClosureExecutionPlan template = templatePlan(object, selector);
                ProtosBytecodeRootNode root = template.bytecodeActivationRootForInspection();
                if (root.getRootNodes() != entry[0].getRootNodes()) {
                    throw new IllegalStateException(
                            "Object." + selector + " is not a member of the initial Object group");
                }
                int member = memberOf(entry[0], root);
                ProtosClosureExecutionPlan projection =
                        template.rebuildBytecodeForLanguage(
                                template.definitionForRuntime(), context.languageForRuntime());
                /*
                 * Source information of a Bytecode DSL group is materialized lazily; the
                 * initial Object group already has it from its capture.
                 */
                projection.bytecodeActivationRootForInspection().getRootNodes().ensureSourceInformation();
                requireSameDefinition(selector, template, projection);
                byte[] bytes = ProtosPreparedCode.capture(projection);
                requireReadBack(selector, template, bytes, source);
                if (projections.put(member, bytes) != null) {
                    throw new IllegalStateException("two Object Closures share member " + member);
                }
            }
            return new ObjectCode(initial[0], projections);
        }

        /** The prepared code of an inventory source other than Object; nothing is executed. */
        byte[] captureSource(String identity) {
            String characters = characters(identity);
            SurfaceSequence surface = admitted.seedSurface(identity, characters);
            Source source = admittedSource(identity, characters);
            RootCallTarget target = compiler.compileSurface(source, context.languageForRuntime(), surface);
            return ProtosPreparedCode.capture((ProtosBytecodeRootNode) target.getRootNode(), source);
        }

        private Source admittedSource(String identity, String characters) {
            Path exact = admitted.pathOf(identity);
            return Source.newBuilder(
                            ProtosLanguage.ID, characters, exact.toString())
                    .uri(exact.toUri())
                    .mimeType(ProtosLanguage.MIME_TYPE)
                    .cached(false)
                    .internal(true)
                    .build();
        }

        private String characters(String identity) {
            return new String(admitted.exactBytes(identity), StandardCharsets.UTF_8);
        }

        /** Checks the projection read back from its bytes alone against its template. */
        private void requireReadBack(
                String selector, ProtosClosureExecutionPlan template, byte[] bytes, Source source) {
            ProtosPreparedCode.LocalGroups groups = ProtosPreparedCode.read(bytes, source)
                    .newLocalGroups(context.languageForRuntime());
            ProtosClosureExecutionPlan rebuilt = groups.entryPlan();
            groups.rootNodes(0).ensureSourceInformation();
            if (rebuilt.definitionForRuntime() != null) {
                throw new IllegalStateException("prepared Object." + selector + " retains its definition");
            }
            requireSameDefinition(selector, template, rebuilt);
        }
    }

    private static ProtosClosureExecutionPlan templatePlan(ProtosObjectValue object, String selector) {
        Object value = object.readLocalSlot(selector).orElse(null);
        if (!(value instanceof ProtosClosureValue closure)
                || !closure.hasSourceDefinitionForRuntime()
                || closure.nativeBody().isPresent()) {
            throw new IllegalStateException("Object." + selector + " is not a source-backed Closure");
        }
        ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
        if (plan == null || plan.preparedMemberOrNull() != null || plan.definitionForRuntime() == null) {
            throw new IllegalStateException("Object." + selector + " lost its ordinary plan");
        }
        return plan;
    }

    private static int memberOf(ProtosBytecodeRootNode entry, ProtosBytecodeRootNode root) {
        List<?> roots = entry.getRootNodes().getNodes();
        for (int member = 0; member < roots.size(); member++) {
            if (roots.get(member) == root) {
                return member;
            }
        }
        throw new IllegalStateException("root is not a member of the initial Object group");
    }

    /** Definition, signature, capture and position facts of {@code actual} equal those of {@code expected}. */
    static void requireSameDefinition(
            String selector, ProtosClosureExecutionPlan expected, ProtosClosureExecutionPlan actual) {
        ProtosClosureExecutionPlan.DefinitionMetadata left = expected.definitionMetadataForRuntime();
        ProtosClosureExecutionPlan.DefinitionMetadata right = actual.definitionMetadataForRuntime();
        String differing = null;
        if (left.span().startOffset() != right.span().startOffset()
                || left.span().endOffset() != right.span().endOffset()) {
            differing = "definition span";
        } else if (!left.parameters().equals(right.parameters())) {
            differing = "parameters";
        } else if (!expected.capturedCellNamesForTooling().equals(actual.capturedCellNamesForTooling())) {
            differing = "captured cell names";
        } else if (!expected.creatorCellIndicesForTooling().equals(actual.creatorCellIndicesForTooling())) {
            differing = "creator cell indices";
        } else if (expected.returnHomeProvenUnobservableForRuntime()
                != actual.returnHomeProvenUnobservableForRuntime()) {
            differing = "return home";
        } else if (!samePosition(
                expected.bytecodeActivationRootForInspection().getSourceSection(),
                actual.bytecodeActivationRootForInspection().getSourceSection())) {
            differing = "root position";
        }
        if (differing != null) {
            throw new IllegalStateException(
                    "projection of Object." + selector + " differs from its definition: " + differing);
        }
    }

    private static boolean samePosition(SourceSection left, SourceSection right) {
        return left != null && right != null
                && left.isAvailable() && right.isAvailable()
                && left.getCharIndex() == right.getCharIndex()
                && left.getCharLength() == right.getCharLength();
    }

    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> entries = Files.walk(path)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(entry);
            }
        }
    }
}
