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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * A genuine binary round trip of every source of the admitted bootstrap
 * inventory: the exact admitted Object before its publication, then, once
 * the existing bootstrap has published Object, every other inventory source.
 * Each source is compiled from its seed Surface through the single
 * compile-from-Surface tail, written, read back from its bytes alone and
 * rebuilt; no module is executed.
 *
 * <p>Object is a process-global root that is never unfrozen, so this test
 * must run in a test JVM where no earlier test has published it.
 */
final class ProtosPreparedBootstrapRoundTripTest {
    private static final Path TRUSTED_ROOT = Path.of("protos");
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void theAdmittedInventoryRoundTripsAcrossObjectPublication() throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(
                System.getProperty("java.home"), "bin", "java").toString());
        command.add("-ea");
        command.add("--enable-native-access=ALL-UNNAMED");
        command.add("--sun-misc-unsafe-memory-access=allow");
        command.add("-cp");
        command.add(System.getProperty(
                "surefire.test.class.path",
                System.getProperty("java.class.path")));
        command.add(ProtosPreparedBootstrapRoundTripTest.class.getName());

        Process child = new ProcessBuilder(command)
                .inheritIO()
                .start();

        try {
            assertTrue(
                    child.waitFor(600, java.util.concurrent.TimeUnit.SECONDS),
                    "bootstrap round trip JVM timed out");
            assertEquals(0, child.exitValue(), "bootstrap round trip JVM");
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly().waitFor();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        roundTripInventory();
    }

    private static void roundTripInventory() throws Exception {
        ProtosBootstrapArtifactGenerator.SeedAdmission admitted =
                ProtosBootstrapArtifactGenerator.SeedAdmission.admit(TRUSTED_ROOT);
        List<String> inventory = Files.readAllLines(
                TRUSTED_ROOT.resolve(ProtosCompilerFrontend.MANIFEST), StandardCharsets.UTF_8);
        assertTrue(inventory.contains(ProtosCompilerFrontend.STANDARD_OBJECT));

        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosObjectValue object = ProtosObjectValue.rootObject();
                assertFalse(object.isFrozen(), "Object must still be unpublished in this JVM");
                roundTrip(admitted, ProtosCompilerFrontend.STANDARD_OBJECT);

                ProtosLanguageContext owner = ProtosLanguageContext.current();
                owner.compilerFrontendForRuntime().requireCompatibleObject(CORE);
                assertTrue(object.isFrozen(), "the existing bootstrap publishes Object");
                assertTrue(owner.embeddedProcessOrNull() == null,
                        "the requesting Context remains process-free");

                int others = 0;
                for (String identity : inventory) {
                    if (!identity.equals(ProtosCompilerFrontend.STANDARD_OBJECT)) {
                        roundTrip(admitted, identity);
                        others++;
                    }
                }
                assertEquals(inventory.size() - 1, others);
            } finally {
                context.leave();
            }
        }
    }

    private static void roundTrip(ProtosBootstrapArtifactGenerator.SeedAdmission admitted, String identity) {
        try {
            String characters = new String(admitted.exactBytes(identity), StandardCharsets.UTF_8);
            Path path = admitted.pathOf(identity);
            SurfaceSequence surface = admitted.seedSurface(identity, characters);
            Source compiled = source(characters, path);
            ProtosBytecodeRootNode entry = compile(compiled, surface);
            List<BytecodeRootNodes<ProtosBytecodeRootNode>> generator = reachableGroups(entry);

            byte[] bytes = ProtosPreparedCode.capture(entry, compiled);
            Source destination = source(characters, path);
            ProtosPreparedCode code = ProtosPreparedCode.read(bytes, destination);
            assertSame(destination, code.source());
            assertEquals(generator.size(), code.groupCount(), "group count");

            ProtosPreparedCode.LocalGroups groups =
                    ProtosLanguageContext.current().preparedCodeGroups(code);
            List<Integer> generatorSizes = new ArrayList<>();
            for (BytecodeRootNodes<ProtosBytecodeRootNode> group : generator) {
                generatorSizes.add(group.count());
            }
            List<Integer> rebuiltSizes = new ArrayList<>();
            for (int group = 0; group < code.groupCount(); group++) {
                rebuiltSizes.add(verifyGroup(groups, group));
            }
            assertEquals(generatorSizes.get(0), rebuiltSizes.get(0), "entry group roots");
            Collections.sort(generatorSizes);
            Collections.sort(rebuiltSizes);
            assertEquals(generatorSizes, rebuiltSizes, "roots per group");

            List<ProtosBytecodeRootNode> expected = generator.get(0).getNodes();
            List<ProtosBytecodeRootNode> actual = groups.rootNodes(0).getNodes();
            for (int index = 0; index < expected.size(); index++) {
                String where = "entry group root " + index;
                ProtosBytecodeRootNode original = expected.get(index);
                ProtosBytecodeRootNode rebuilt = actual.get(index);
                assertEquals(original.isSemanticActivationRoot(), rebuilt.isSemanticActivationRoot(), where);
                assertEquals(original.provablyNonSuspendingBody(), rebuilt.provablyNonSuspendingBody(), where);
                assertEquals(original.taskObservationProvenAbsent(),
                        rebuilt.taskObservationProvenAbsent(), where);
                assertEquals(original.returnHomeProvenUnobservable(),
                        rebuilt.returnHomeProvenUnobservable(), where);
                assertEquals(original.lexicalFrameLayoutOrNull() == null,
                        rebuilt.lexicalFrameLayoutOrNull() == null, where);
            }
        } catch (AssertionError | RuntimeException failure) {
            throw new AssertionError("prepared round trip of " + identity + ": " + failure.getMessage(), failure);
        }
    }

    /** Checks one rebuilt group and answers its root count. */
    private static int verifyGroup(ProtosPreparedCode.LocalGroups groups, int group) {
        String where = "group " + group;
        BytecodeRootNodes<ProtosBytecodeRootNode> nodes = groups.rootNodes(group);
        List<ProtosBytecodeRootNode> roots = List.copyOf(nodes.getNodes());
        ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(group);
        assertEquals(roots.size(), cells.length, where);
        Set<Object> plans = identitySet();
        for (int member = 0; member < cells.length; member++) {
            if (cells[member] == null) {
                continue;
            }
            ProtosClosureExecutionPlan plan = cells[member].plan();
            assertTrue(plans.add(plan), where + " plan per cell");
            assertSame(roots.get(member), plan.bytecodeActivationRootForTesting(), where + " member " + member);
            assertSame(plan, groups.plan(plan.preparedMemberOrNull()), where + " member " + member);
            assertTrue(plan.preparedMemberOrNull().member() == member, where + " member " + member);
            assertTrue(plan.definitionForRuntime() == null, where + " has no canonical definition");
        }
        List<Object> operands = planOperands(nodes);
        for (Object operand : operands) {
            if (operand instanceof ProtosClosureExecutionPlanCell cell) {
                assertTrue(java.util.Arrays.asList(cells).contains(cell), where + " cell operand of this group");
            }
        }

        nodes.ensureSourceInformation();
        nodes.ensureComplete();
        for (int member = 0; member < roots.size(); member++) {
            assertSame(roots.get(member), nodes.getNode(member), where + " root identity on reparse");
        }
        List<Object> reparsed = planOperands(nodes);
        assertEquals(operands.size(), reparsed.size(), where + " operands on reparse");
        for (int index = 0; index < operands.size(); index++) {
            assertSame(operands.get(index), reparsed.get(index), where + " operand identity on reparse");
        }
        return roots.size();
    }

    /** Plan cells and selected callback holders among the constants, in order, once each. */
    private static List<Object> planOperands(BytecodeRootNodes<ProtosBytecodeRootNode> nodes) {
        List<Object> operands = new ArrayList<>();
        Set<Object> seen = identitySet();
        for (ProtosBytecodeRootNode root : nodes.getNodes()) {
            for (Instruction instruction : root.getBytecodeNode().getInstructionsAsList()) {
                if (instruction.isInstrumentation()) {
                    continue;
                }
                for (Instruction.Argument argument : instruction.getArguments()) {
                    if (argument.getKind() == Instruction.Argument.Kind.CONSTANT) {
                        Object constant = argument.asConstant();
                        if ((constant instanceof ProtosClosureExecutionPlanCell
                                        || constant instanceof ProtosSelectedCallbackPlan)
                                && seen.add(constant)) {
                            operands.add(constant);
                        }
                    }
                }
            }
        }
        return operands;
    }

    /** The compiled groups reachable from {@code entry} through selected callback holders. */
    private static List<BytecodeRootNodes<ProtosBytecodeRootNode>> reachableGroups(ProtosBytecodeRootNode entry) {
        List<BytecodeRootNodes<ProtosBytecodeRootNode>> groups = new ArrayList<>();
        Set<Object> seen = identitySet();
        ArrayDeque<BytecodeRootNodes<ProtosBytecodeRootNode>> pending = new ArrayDeque<>();
        pending.add(groupOf(entry));
        while (!pending.isEmpty()) {
            BytecodeRootNodes<ProtosBytecodeRootNode> group = pending.removeFirst();
            if (!seen.add(group)) {
                continue;
            }
            groups.add(group);
            for (Object operand : planOperands(group)) {
                if (operand instanceof ProtosSelectedCallbackPlan holder) {
                    pending.add(groupOf(holder.preparedPlan().bytecodeActivationRootForTesting()));
                }
            }
        }
        return groups;
    }

    /** Uses the same compiler entry as ordinary source compilation. */
    private static ProtosBytecodeRootNode compile(Source source, SurfaceSequence surface) {
        return ProtosSourceCompilerTest.compileSurfaceForTesting(
                source, LANGUAGE_REF.get(null), surface);
    }

    private static Source source(String characters, Path path) {
        return Source.newBuilder(ProtosLanguage.ID, characters, path.getFileName().toString())
                .uri(path.toUri())
                .build();
    }

    @SuppressWarnings("unchecked")
    private static BytecodeRootNodes<ProtosBytecodeRootNode> groupOf(ProtosBytecodeRootNode root) {
        return (BytecodeRootNodes<ProtosBytecodeRootNode>) root.getRootNodes();
    }

    private static Set<Object> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }
}
