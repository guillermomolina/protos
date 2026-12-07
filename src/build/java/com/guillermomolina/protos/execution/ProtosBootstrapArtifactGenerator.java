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

import com.guillermomolina.protos.execution.bootstrap.generated.GeneratedFrontendSeed;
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
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;

/**
 * Build-time producer of the prepared bootstrap artifact: the prepared code of every source of
 * the admitted bootstrap inventory, the prepared post-publication projections of the source-backed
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

    /** The generated Surface constructor contract the build admits. */
    static final String SURFACE_CONTRACT = "protos-surface-ast 1";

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

        SeedAdmission admitted =
                SeedAdmission.admit(trustedRoot);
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
        private final SeedAdmission admitted;
        private final ProtosSourceCompiler compiler = new ProtosSourceCompiler();
        private final ProtosLanguageContext context = ProtosLanguageContext.current();

        Generation(SeedAdmission admitted) {
            this.admitted = admitted;
        }

        /**
         * Publishes Object through the existing publication, supplied with Object code compiled
         * here and captured before it runs, then prepares the post-publication projections of the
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
            Map<String, ProtosClosureExecutionPlan> initialPlans =
                    new TreeMap<>();
            new ProtosCoreBootstrap(new ProtosSourceFileLoader()).publishStandardRoot(() -> {
                if (object.isFrozen()) {
                    throw new IllegalStateException("Object was published before its code was captured");
                }
                RootCallTarget target = compiler.compileSurface(source, context.languageForRuntime(), surface);
                entry[0] = (ProtosBytecodeRootNode) target.getRootNode();
                initial[0] = ProtosPreparedCode.capture(entry[0], source);
                return target;
            }, unpublished -> {
                for (String selector : OBJECT_SOURCE_CLOSURES) {
                    initialPlans.put(selector, templatePlan(unpublished, selector));
                }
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
                ProtosClosureExecutionPlan template =
                        Objects.requireNonNull(initialPlans.get(selector),
                                "missing initial Object plan");
                ProtosClosureValue published =
                        (ProtosClosureValue) object.readLocalSlot(selector).orElseThrow();

                if (!published.isPublishedWithoutPhysicalPlanForRuntime()
                        || published.preparedExecutionPlanOrNullForRuntime() != null
                        || published.executionTemplateOrNullForRuntime()
                                != template.templateForRuntime()
                        || template.loweredAfterStandardPublication()) {
                    throw new IllegalStateException(
                            "invalid publication of Object." + selector);
                }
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
                if (!projection.loweredAfterStandardPublication()) {
                    throw new IllegalStateException(
                            "invalid post-publication phase of Object." + selector);
                }
                requireSameDefinition(selector, template, projection);
                byte[] bytes = ProtosPreparedCode.capture(projection);
                requireReadBack(selector, template, bytes, source);
                if (projections.put(member, bytes) != null) {
                    throw new IllegalStateException("two Object Closures share member " + member);
                }
            }
            initialPlans.clear();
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

    // Trusted seed admission ------------------------------------------------------------------

    /**
     * Build-time exact admission of the trusted bootstrap inventory and its generated seed. The
     * inventory bytes must have the generated digest and equal the LF-ended sequence of generated
     * entry identities; every entry must carry the admitted contract and a unique identity below
     * the trusted root. A factory is selected only for an exact trusted path whose strict UTF-8
     * content has the generated digest.
     *
     * <p>Every file read is physically confined: as in the Standard Library resolver, the real
     * path of the file must lie below the real path of the trusted root, so a symbolic link
     * escaping the root is refused whatever its content digest.
     */
    static final class SeedAdmission {
        private final Path root;
        private final Path realRoot;
        private final Map<String, GeneratedFrontendSeed.Entry> entries;

        private SeedAdmission(Path root, Path realRoot, Map<String, GeneratedFrontendSeed.Entry> entries) {
            this.root = root;
            this.realRoot = realRoot;
            this.entries = entries;
        }

        static SeedAdmission admit(Path trustedRoot) throws IOException {
            Path root = trustedRoot.toAbsolutePath().normalize();
            Path realRoot = root.toRealPath();
            if (!SURFACE_CONTRACT.equals(GeneratedFrontendSeed.CONTRACT)) {
                throw new IllegalStateException("generated frontend seed has a stale contract");
            }
            byte[] manifest = Files.readAllBytes(confined(realRoot, root.resolve(ProtosCompilerFrontend.MANIFEST)));
            if (!GeneratedFrontendSeed.MANIFEST_SHA256.equals(ProtosCompilerFrontend.sha256(manifest))) {
                throw new IllegalStateException("packaged frontend inventory differs from the generated seed");
            }
            Map<String, GeneratedFrontendSeed.Entry> entries = new LinkedHashMap<>();
            StringBuilder canonical = new StringBuilder();
            for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
                if (!SURFACE_CONTRACT.equals(entry.contract())) {
                    throw new IllegalStateException("stale seed contract for " + entry.identity());
                }
                if (entries.put(entry.identity(), entry) != null) {
                    throw new IllegalStateException("duplicate seed identity " + entry.identity());
                }
                canonical.append(entry.identity()).append('\n');
            }
            byte[] generated = canonical.toString().getBytes(StandardCharsets.UTF_8);
            if (!GeneratedFrontendSeed.MANIFEST_SHA256.equals(ProtosCompilerFrontend.sha256(generated))
                    || !Arrays.equals(generated, manifest)) {
                throw new IllegalStateException("generated seed entries differ from the packaged inventory");
            }
            SeedAdmission admission = new SeedAdmission(root, realRoot, Map.copyOf(entries));
            for (String identity : entries.keySet()) {
                if (!identity.equals(admission.trustedIdentity(admission.pathOf(identity)))) {
                    throw new IllegalStateException("seed identity outside the trusted root " + identity);
                }
            }
            return admission;
        }

        /**
         * The identity of a trusted file, or {@code null} when the file lies outside the trusted
         * root lexically or physically.
         */
        String trustedIdentity(Path path) {
            Path exact = path.toAbsolutePath().normalize();
            if (!exact.startsWith(root) || exact.equals(root)) {
                return null;
            }
            if (Files.exists(exact)) {
                try {
                    confined(realRoot, exact);
                } catch (IOException outside) {
                    return null;
                }
            }
            return ProtosCompilerFrontend.IDENTITY_PREFIX + root.relativize(exact).toString().replace('\\', '/');
        }

        /** The real path of {@code path}, required to lie below {@code realRoot}. */
        private static Path confined(Path realRoot, Path path) throws IOException {
            Path real = path.toRealPath();
            if (!real.startsWith(realRoot) || real.equals(realRoot)) {
                throw new IOException("trusted source outside the trusted root: " + path);
            }
            return real;
        }

        Path pathOf(String identity) {
            if (!identity.startsWith(ProtosCompilerFrontend.IDENTITY_PREFIX)) {
                throw new IllegalStateException("not a trusted identity " + identity);
            }
            return root.resolve(identity.substring(ProtosCompilerFrontend.IDENTITY_PREFIX.length()))
                    .toAbsolutePath().normalize();
        }

        /** The exact bytes of an admitted inventory source whose content has its generated digest. */
        byte[] exactBytes(String identity) {
            GeneratedFrontendSeed.Entry entry = entries.get(identity);
            if (entry == null) {
                throw new IllegalStateException("unexpected trusted source " + identity);
            }
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(confined(realRoot, pathOf(identity)));
            } catch (IOException unavailable) {
                throw new IllegalStateException(
                        "missing or unconfined trusted source " + identity, unavailable);
            }
            if (!entry.sha256().equals(ProtosCompilerFrontend.sha256(bytes))) {
                throw new IllegalStateException("changed trusted source " + identity);
            }
            return bytes;
        }

        /** The generated Surface tree of an admitted source whose characters are its admitted bytes. */
        SurfaceSequence seedSurface(String identity, String characters) {
            if (!ProtosCompilerFrontend.strictUtf8Unchecked(exactBytes(identity)).equals(characters)) {
                throw new IllegalStateException("trusted source content differs from its admitted bytes " + identity);
            }
            return Objects.requireNonNull(entries.get(identity).factory().get(), "seed factory result");
        }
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
