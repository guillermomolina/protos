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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.bytecode.LocalVariable;
import com.oracle.truffle.api.bytecode.TagTree;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.source.Source;
import java.io.DataOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * Structural evidence that every Closure definition is emitted physically once per parse of its
 * Bytecode group, that every additional reference reuses the same plan cell, and that reparses
 * replay the same roots without rebuilding frozen plans. No timing thresholds, no runtime hooks.
 */
final class ProtosPerf061ClosureRootEmissionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path SCANNER =
            Path.of("protos", "lib", "source", "internal", "Scanner.protos");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    /** Non-inline right operands of {@code &&}/{@code ||}, dynamic and custom receivers. */
    private static final String BOOLEAN_FIXTURE = """
            n: 0
            bump: () => {
                n = n + 1
                true
            }
            custom: {
                and: (rhs) => { rhs() + 100 }
                or: (rhs) => { 3 }
            }
            f: (b) => {
                r: b && (() => {
                    bump()
                    ^ 7
                })()
                9
            }
            g: (b) => {
                r: b || (() => {
                    bump()
                    ^ 8
                })()
                9
            }
            total: f(true) * 100000 + f(false) * 10000 + g(false) * 1000 + g(true) * 100 + f(custom) * 10 + g(custom)
            total * 10 + n
            """;
    private static final long BOOLEAN_RESULT = 7989793L;

    private static final String IF_TRUE_FIXTURE = """
            custom: {
                ifTrue: (callback) => callback()
            }
            run: (flag) => {
                flag.ifTrue(() => { ^42 })
                0
            }
            run(true) * 10000 + run(false) * 100 + run(custom)
            """;

    // ---------------------------------------------------------------- structure

    @Test
    void booleanOperatorsWithNonInlineRhsEmitEachDefinitionOnce() throws Exception {
        inContext(() -> {
            ProtosActivation activation = module();
            ProtosBytecodeRootNode entry = lower(BOOLEAN_FIXTURE);
            GroupGraph graph = GroupGraph.inspect(entry);
            graph.assertOneRootPerDefinition();
            assertInteger(BOOLEAN_RESULT, entry.getCallTarget().call(activation));
        });
    }

    @Test
    void dynamicIfTrueWithNonLocalReturnEmitsEachDefinitionOnce() throws Exception {
        inContext(() -> {
            ProtosActivation activation = module();
            ProtosBytecodeRootNode entry = lower(IF_TRUE_FIXTURE);
            GroupGraph graph = GroupGraph.inspect(entry);
            graph.assertOneRootPerDefinition();
            for (GroupGraph standalone : standaloneGraphs(entry)) {
                standalone.assertOneRootPerDefinition();
            }
            assertInteger(420042L, entry.getCallTarget().call(activation));
        });
    }

    @Test
    void nestedDynamicSelectionsDoNotExpandRecursively() throws Exception {
        for (int depth = 1; depth <= 4; depth++) {
            int levels = depth;
            inContext(() -> {
                ProtosActivation activation = module();
                ProtosBytecodeRootNode entry = lower(nestedFixture(levels));
                GroupGraph graph = GroupGraph.inspect(entry);
                graph.assertOneRootPerDefinition();
                assertTrue(graph.hasRepeatedCell(),
                        "depth " + levels + " must reference a plan cell repeatedly: "
                                + graph.operandCounts());
                for (GroupGraph standalone : standaloneGraphs(entry)) {
                    standalone.assertOneRootPerDefinition();
                }
                long expected = (10L + levels) * 10000L + 9L * 100L + (20L + levels);
                assertInteger(expected, entry.getCallTarget().call(activation));
            });
        }
    }

    @Test
    void structurallyEqualDefinitionsAreNeverMerged() throws Exception {
        inContext(() -> {
            module();
            String p = """
                    p: (b) => {
                        r: b && (() => { ^ 1 })()
                        0
                    }
                    """;
            String q = p.replace("p: (b)", "q: (b)");
            GroupGraph single = GroupGraph.inspect(lower(p + "p(true)\n"));
            GroupGraph both = GroupGraph.inspect(lower(p + q + "p(true) + q(true)\n"));
            single.assertOneRootPerDefinition();
            both.assertOneRootPerDefinition();
            assertEquals(2 * single.definitionCount(), both.definitionCount());
            assertEquals(2 * single.referencedRoots.size(), both.referencedRoots.size());
        });
    }

    @Test
    void reparseReplaysTheSameRootsCellsAndPlans() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(nestedFixture(3));
            GroupGraph original = GroupGraph.inspect(entry);
            original.assertOneRootPerDefinition();
            Snapshot before = original.snapshot();

            entry.getRootNodes().ensureSourceInformation();
            GroupGraph withSources = GroupGraph.inspect(entry);
            withSources.assertOneRootPerDefinition();
            before.assertSameAs(withSources.snapshot());

            entry.getRootNodes().ensureComplete();
            GroupGraph complete = GroupGraph.inspect(entry);
            complete.assertOneRootPerDefinition();
            before.assertSameAs(complete.snapshot());

            for (ProtosBytecodeRootNode root : complete.roots) {
                BytecodeNode bytecode = root.getBytecodeNode();
                assertNotNull(bytecode.getSourceSection(), "every replayed root has a source");
                TagTree tags = bytecode.getTagTree();
                assertNotNull(tags, "every replayed root has a tag tree");
                assertTrue(rootTags(tags) >= 1, "every replayed root carries its root tag");
            }
            assertInteger(13L * 10000L + 900L + 23L, entry.getCallTarget().call(module));
            before.assertSameAs(GroupGraph.inspect(entry).snapshot());
        });
    }

    @Test
    void serializerReplayTraversesTheGroupAndPreservesIdentities() throws Exception {
        inContext(() -> {
            ProtosActivation activation = module();
            ProtosBytecodeRootNode entry = lower(nestedFixture(4));
            GroupGraph graph = GroupGraph.inspect(entry);
            graph.assertOneRootPerDefinition();
            Snapshot before = graph.snapshot();
            // Exercises the generated serializer traversal only: the bytes are
            // deliberately meaningless and never deserialized.
            try (DataOutputStream output = new DataOutputStream(OutputStream.nullOutputStream())) {
                entry.getRootNodes().serialize(output, (context, buffer, object) -> {
                    buffer.writeByte(0);
                });
            }
            GroupGraph after = GroupGraph.inspect(entry);
            after.assertOneRootPerDefinition();
            before.assertSameAs(after.snapshot());
            assertInteger(14L * 10000L + 900L + 24L, entry.getCallTarget().call(activation));
        });
    }

    @Test
    void scannerGroupEmitsEachDefinitionOnce() throws Exception {
        String characters = Files.readString(SCANNER);
        inContext(() -> {
            module();
            ProtosBytecodeRootNode entry = lower(characters, SCANNER.toString());
            GroupGraph main = GroupGraph.inspect(entry);
            main.report("SCANNER");
            main.assertOneRootPerDefinition();
            assertTrue(main.hasRepeatedCell(),
                    "Scanner must exercise repeated plan cell references");
            assertEquals(0, main.rootsOutsideObservedGraph());
            assertSerializerReplay(main);
            System.out.println("SCANNER_SERIALIZER_REPLAY=PASS");
            int index = 0;
            for (GroupGraph standalone : standaloneGraphs(entry)) {
                standalone.report("SCANNER_SELECTED_CALLBACK_" + index++);
                standalone.assertOneRootPerDefinition();
                assertEquals(0, standalone.rootsOutsideObservedGraph());
                assertSerializerReplay(standalone);
            }
            System.out.println("SCANNER_SELECTED_CALLBACK_REPLAY=PASS");
        });
    }

    private static void assertSerializerReplay(GroupGraph graph)
            throws Exception {
        Snapshot before = graph.snapshot();
        try (DataOutputStream output =
                new DataOutputStream(OutputStream.nullOutputStream())) {
            graph.group.serialize(output, (context, buffer, object) -> {
                buffer.writeByte(0);
            });
        }
        GroupGraph after = GroupGraph.inspect(graph.entry);
        after.assertOneRootPerDefinition();
        before.assertSameAs(after.snapshot());
    }

    // ---------------------------------------------------------------- semantics

    @Test
    void freshClosuresShareCodeAndKeepIndependentCaptures() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    pair: (seed) => {
                        count: seed
                        incA: () => { count = count + 1; count }
                        incB: () => { count = count + 10; count }
                        Array(incA, incB)
                    }
                    make: (seed) => {
                        () => { seed = seed + 1; seed }
                    }
                    first: make(1)
                    second: make(100)
                    first()
                    first()
                    second()
                    p: pair(0)
                    p[0]()
                    p[1]()
                    first() * 1000000 + second() * 1000 + p[0]()
                    """);
            GroupGraph graph = GroupGraph.inspect(entry);
            graph.assertOneRootPerDefinition();
            assertInteger(4102012L, entry.getCallTarget().call(module));
            ProtosClosureValue first = closure(module, "first");
            ProtosClosureValue second = closure(module, "second");
            assertNotSame(first, second);
            ProtosClosureExecutionPlan code = first.executionPlan().orElseThrow();
            assertSame(code, second.executionPlan().orElseThrow());
            assertTrue(graph.plans().contains(code), "escaped Closures use the group's plan");
            assertSame(entry.getRootNodes(),
                    code.bytecodeActivationRootForTesting().getRootNodes());
        });
    }

    @Test
    void defaultsCreatingNestedClosuresAreEvaluatedPerInvocation() throws Exception {
        inContext(() -> {
            ProtosActivation activation = module();
            ProtosBytecodeRootNode entry = lower("""
                    f: (x, g: () => { () => x }) => g
                    h: (a, b: a + 1, c: () => b) => c()
                    counter: 0
                    next: () => { counter = counter + 1; counter }
                    k: (v: next(), w: () => v) => w()
                    f(42)()() * 1000000 + h(5) * 1000 + k() * 10 + k()
                    """);
            GroupGraph.inspect(entry).assertOneRootPerDefinition();
            assertInteger(42006012L, entry.getCallTarget().call(activation));
        });
        assertEquals(192L, execute("""
                custom: { ifTrue: (callback) => callback }
                run: (flag) => {
                    count: 0
                    next: () => { count = count + 1; count }
                    callback: flag.ifTrue((value: next()) => value)
                    callback() * 100 + callback(9) * 10 + callback()
                }
                run(custom)
                """));
    }

    @Test
    void nonLocalReturnsKeepTheirLexicalHome() throws Exception {
        assertEquals(420042L, execute(IF_TRUE_FIXTURE));
        assertEquals(BOOLEAN_RESULT, execute(BOOLEAN_FIXTURE));
        assertEquals(50705L, execute("""
                custom: {
                    ifTrue: (callback) => callback()
                }
                outer: (flag) => {
                    inner: (g) => g()
                    inner(() => {
                        flag.ifTrue(() => { ^ 5 })
                        6
                    })
                    7
                }
                outer(true) * 10000 + outer(false) * 100 + outer(custom)
                """));
        assertEquals(42L, execute("""
                factory: {
                    make: (base) => { (delta) => { base + delta } }
                }
                adder: factory.make(40)
                adder(2)
                """));
    }

    @Test
    void methodHomeReceiverAndSuperSurviveSharedClosureCode() throws Exception {
        assertEquals(50L, execute("""
                custom: {
                    and: (rhs) => { rhs() + 100 }
                }
                base: {
                    value: 1
                    read: (delta) => { value + delta }
                }
                child: base {
                    read: (delta, flag) => {
                        parent: super.read(delta)
                        me: this
                        adjust: (flag) => {
                            r: flag && (() => { ^ (parent + me.value + 10) })()
                            0
                        }
                        adjust(flag)
                    }
                }
                leaf: child { value: 7 }
                leaf.read(1, true) + leaf.read(1, custom)
                """));
    }

    @Test
    void realSuspensionInsideRepeatedlyReferencedClosureResumesExactly() throws Exception {
        String body = """
                run: (flag) => {
                    hook(1)
                    r: flag && (() => {
                        hook(2)
                        gate.value()
                        hook(3)
                        ^ 42
                    })()
                    0
                }
                """;
        ProtosPerf045RangeEachInlineTest.assertSuspendedRun(
                body + "run(true)\n", List.of(1L, 2L), List.of(1L, 2L, 3L), "42");
        ProtosPerf045RangeEachInlineTest.assertSuspendedRun(
                "custom: {\n    and: (rhs) => { rhs() }\n}\n" + body + "run(custom)\n",
                List.of(1L, 2L), List.of(1L, 2L, 3L), "42");
    }

    @Test
    void independentContextsNeverShareRootsCellsPlansOrCaptures() throws Exception {
        String program = """
                make: (seed) => {
                    () => { seed = seed + 1; seed }
                }
                kept: make(1)
                kept()
                """;
        List<GroupGraph> graphs = new ArrayList<>();
        List<ProtosClosureValue> kept = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            inContext(() -> {
                ProtosActivation module = module();
                ProtosBytecodeRootNode entry = lower(program);
                GroupGraph graph = GroupGraph.inspect(entry);
                graph.assertOneRootPerDefinition();
                assertInteger(2L, entry.getCallTarget().call(module));
                graphs.add(graph);
                kept.add(closure(module, "kept"));
            });
        }
        GroupGraph a = graphs.get(0);
        GroupGraph b = graphs.get(1);
        assertNotSame(a.group, b.group);
        assertDisjoint(a.roots, b.roots);
        assertDisjoint(a.cells, b.cells);
        assertDisjoint(a.plans(), b.plans());
        assertNotSame(kept.get(0), kept.get(1));
        assertNotSame(kept.get(0).executionPlan().orElseThrow(),
                kept.get(1).executionPlan().orElseThrow());
    }

    @Test
    void specializedArithmeticIndexingAndIterationStayInTheOwner() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    run: () => {
                        values: Array(4, 5)
                        total: 0
                        values.each(element => { total = total + values[0] + element })
                        total
                    }
                    run()
                    """);
            GroupGraph.inspect(entry).assertOneRootPerDefinition();
            assertInteger(17L, entry.getCallTarget().call(module));
            List<String> names = names(closure(module, "run").executionPlan()
                    .orElseThrow().bytecodeActivationRootForTesting());
            assertContains(names, "IterationNext");
            assertContains(names, "BinarySubscript");
            assertContains(names, "NumberAdd");
            assertContains(names, "branch.backward");
            assertFalse(names.stream().anyMatch(name ->
                    name.contains("PublishInlineCallbackContext")
                            || name.contains("MaterializeInlineCallbackActivation")
                            || name.contains("CallNilaryMethod")), names.toString());
        });
    }

    // ---------------------------------------------------------------- fixtures

    /**
     * Each level combines a dynamic conditional, a physical Closure whose
     * non-local return keeps it from being inline-admissible, nested Closures,
     * repeated references to the same code through {@code &&}, and a custom
     * selection path.
     */
    private static String nestedFixture(int depth) {
        String body = "^ (x + s)";
        for (int level = 0; level < depth; level++) {
            body = "flag.ifTrue(() => {\n"
                    + "s = s + 1\n"
                    + "r: flag && (() => {\n" + body + "\n})()\n"
                    + "r\n"
                    + "})";
        }
        return "custom: {\n"
                + "    ifTrue: (callback) => callback()\n"
                + "    and: (rhs) => rhs()\n"
                + "}\n"
                + "run: (flag, x) => {\n"
                + "s: 0\n"
                + body + "\n"
                + "x - 1\n"
                + "}\n"
                + "run(true, 10) * 10000 + run(false, 10) * 100 + run(custom, 20)\n";
    }

    // ---------------------------------------------------------------- inspection

    /** Identity snapshot of a group: roots in order, cells, plans and CallTargets. */
    private record Snapshot(
            List<ProtosBytecodeRootNode> roots,
            List<ProtosClosureExecutionPlanCell> cells,
            List<ProtosClosureExecutionPlan> plans,
            List<RootCallTarget> targets) {

        void assertSameAs(Snapshot other) {
            assertSameElements(roots, other.roots);
            assertSameElements(cells, other.cells);
            assertSameElements(plans, other.plans);
            assertSameElements(targets, other.targets);
        }
    }

    /** Identity-based view of the plan cells referenced from every root of one group. */
    private static final class GroupGraph {
        final ProtosBytecodeRootNode entry;
        final BytecodeRootNodes<?> group;
        final List<ProtosBytecodeRootNode> roots = new ArrayList<>();
        final List<ProtosClosureExecutionPlanCell> cells = new ArrayList<>();
        final Map<ProtosClosureExecutionPlanCell, Integer> operands = new IdentityHashMap<>();
        final Map<CanonicalClosure, ProtosClosureExecutionPlanCell> cellByDefinition =
                new IdentityHashMap<>();
        final Map<CanonicalClosure, ProtosClosureExecutionPlan> planByDefinition =
                new IdentityHashMap<>();
        final Map<ProtosClosureExecutionPlanCell, ProtosClosureExecutionPlan> planByCell =
                new IdentityHashMap<>();
        final Map<ProtosClosureExecutionPlan, ProtosBytecodeRootNode> rootByPlan =
                new IdentityHashMap<>();
        final Map<ProtosBytecodeRootNode, CanonicalClosure> definitionByRoot =
                new IdentityHashMap<>();
        final Set<ProtosBytecodeRootNode> referencedRoots = identitySet();
        final Map<ProtosBytecodeRootNode, Set<ProtosBytecodeRootNode>> edges =
                new IdentityHashMap<>();
        final List<ProtosSelectedCallbackPlan> holders = new ArrayList<>();
        int planCellOperands;
        int canonicalClosureOperands;
        int closureMaterializations;
        int materializationsWithoutPreparedCell;
        long instructions;
        long visibleLocalRanges;
        long distinctLocalOffsets;
        long distinctLocalIndices;

        private GroupGraph(ProtosBytecodeRootNode entry) {
            this.entry = entry;
            this.group = entry.getRootNodes();
        }

        static GroupGraph inspect(ProtosBytecodeRootNode entry) {
            GroupGraph graph = new GroupGraph(entry);
            Set<ProtosSelectedCallbackPlan> seenHolders = identitySet();
            for (var node : graph.group.getNodes()) {
                graph.roots.add((ProtosBytecodeRootNode) node);
            }
            for (ProtosBytecodeRootNode root : graph.roots) {
                Set<ProtosBytecodeRootNode> outgoing = identitySet();
                graph.edges.put(root, outgoing);
                BytecodeNode bytecode = root.getBytecodeNode();
                List<Instruction> instructions = bytecode.getInstructionsAsList();
                graph.instructions += instructions.size();
                List<LocalVariable> locals = bytecode.getLocals();
                graph.visibleLocalRanges += locals.size();
                Set<Integer> offsets = new java.util.HashSet<>();
                Set<Integer> indices = new java.util.HashSet<>();
                for (LocalVariable local : locals) {
                    offsets.add(local.getLocalOffset());
                    indices.add(local.getLocalIndex());
                }
                graph.distinctLocalOffsets += offsets.size();
                graph.distinctLocalIndices += indices.size();
                Instruction previous = null;
                for (Instruction instruction : instructions) {
                    if (isClosureMaterialization(instruction)) {
                        graph.closureMaterializations++;
                        if (previous == null || !carriesPlanCell(previous)) {
                            graph.materializationsWithoutPreparedCell++;
                        }
                    }
                    if (!instruction.isInstrumentation()) {
                        previous = instruction;
                    }
                    for (Instruction.Argument argument : instruction.getArguments()) {
                        if (argument.getKind() != Instruction.Argument.Kind.CONSTANT) {
                            continue;
                        }
                        Object constant = argument.asConstant();
                        if (constant instanceof CanonicalClosure) {
                            graph.canonicalClosureOperands++;
                        }
                        if (constant instanceof ProtosClosureExecutionPlanCell cell) {
                            outgoing.add(graph.attributeCell(cell));
                        } else if (constant instanceof ProtosClosureExecutionPlan plan
                                && plan.bytecodeActivationRootForTesting().getRootNodes()
                                        == graph.group) {
                            outgoing.add(graph.attributePlan(plan));
                        } else if (constant instanceof RootCallTarget target
                                && target.getRootNode() instanceof ProtosBytecodeRootNode other
                                && other.getRootNodes() == graph.group
                                && other != entry) {
                            graph.referencedRoots.add(other);
                            outgoing.add(other);
                        } else if (constant instanceof ProtosBytecodeRootNode other
                                && other.getRootNodes() == graph.group
                                && other != entry) {
                            graph.referencedRoots.add(other);
                            outgoing.add(other);
                        } else if (constant instanceof ProtosSelectedCallbackPlan holder
                                && seenHolders.add(holder)) {
                            graph.holders.add(holder);
                        }
                    }
                }
            }
            return graph;
        }

        private static boolean isClosureMaterialization(Instruction instruction) {
            String name = instruction.getName();
            return name.contains("MaterializeClosure")
                    || name.contains("MaterializeCurrentClosure");
        }

        private static boolean carriesPlanCell(Instruction instruction) {
            for (Instruction.Argument argument : instruction.getArguments()) {
                if (argument.getKind() == Instruction.Argument.Kind.CONSTANT
                        && argument.asConstant() instanceof ProtosClosureExecutionPlanCell) {
                    return true;
                }
            }
            return false;
        }

        /*
         * Closure creation carries the prepared plan cell as its only
         * definition operand: no canonical Closure is loaded as a constant,
         * and each creation's last operand is the load of a plan cell.
         */
        void assertPreparedCellIsTheOnlyDefinitionOperand() {
            assertEquals(0, canonicalClosureOperands,
                    "canonical Closure constants reached the Bytecode group");
            assertEquals(0, materializationsWithoutPreparedCell,
                    "Closure creations not fed by a prepared plan cell, of "
                            + closureMaterializations);
        }

        private ProtosBytecodeRootNode attributeCell(
                ProtosClosureExecutionPlanCell cell) {
            planCellOperands++;
            if (operands.merge(cell, 1, Integer::sum) == 1) {
                cells.add(cell);
            }
            ProtosClosureExecutionPlan plan = cell.plan();
            ProtosClosureExecutionPlan previousPlan = planByCell.putIfAbsent(cell, plan);
            assertSame(previousPlan == null ? plan : previousPlan, plan,
                    "one cell resolves to one frozen plan");
            CanonicalClosure definition = plan.definitionForRuntime();
            ProtosClosureExecutionPlanCell previousCell =
                    cellByDefinition.putIfAbsent(definition, cell);
            assertSame(previousCell == null ? cell : previousCell, cell,
                    "one physical definition of the group corresponds to one cell");
            ProtosBytecodeRootNode root = attributePlan(plan);
            assertSame(group, root.getRootNodes(), "the plan's root belongs to the group");
            return root;
        }

        private ProtosBytecodeRootNode attributePlan(ProtosClosureExecutionPlan plan) {
            CanonicalClosure definition = plan.definitionForRuntime();
            assertNotNull(definition);
            ProtosClosureExecutionPlan previousPlan =
                    planByDefinition.putIfAbsent(definition, plan);
            assertSame(previousPlan == null ? plan : previousPlan, plan,
                    "one definition resolves to one plan");
            ProtosBytecodeRootNode root = plan.bytecodeActivationRootForTesting();
            assertNotNull(root);
            assertNotNull(plan.bytecodeActivationTargetForComposition());
            ProtosBytecodeRootNode previousRoot = rootByPlan.putIfAbsent(plan, root);
            assertSame(previousRoot == null ? root : previousRoot, root,
                    "one plan resolves to one physical root");
            CanonicalClosure previousDefinition = definitionByRoot.putIfAbsent(root, definition);
            assertSame(previousDefinition == null ? definition : previousDefinition, definition,
                    "one physical root belongs to one definition");
            assertNotSame(entry, root, "the entry root needs no cell");
            referencedRoots.add(root);
            return root;
        }

        void assertOneRootPerDefinition() {
            assertSame(entry, roots.getFirst(), "the entry root opens the group");
            assertEquals(roots.size(), group.count());
            assertFalse(referencedRoots.contains(entry));
            assertEquals(1 + referencedRoots.size(), group.count(),
                    "every root but the entry is a referenced definition root; operands: "
                            + operandCounts());
            assertEquals(definitionByRoot.size(), cellOrPlanRootCount());
            assertEquals(planByDefinition.size(), rootByPlan.size());
            assertEquals(0, rootsOutsideObservedGraph(),
                    "roots outside the observed entry-reachable graph");
            for (ProtosBytecodeRootNode root : roots) {
                assertTrue(root == entry || referencedRoots.contains(root),
                        "root " + root + " is attributed to a physical reference");
            }
            assertPreparedCellIsTheOnlyDefinitionOperand();
        }

        private int cellOrPlanRootCount() {
            Set<ProtosBytecodeRootNode> distinct = identitySet();
            distinct.addAll(rootByPlan.values());
            return distinct.size();
        }

        boolean hasRepeatedCell() {
            return operands.values().stream().anyMatch(count -> count > 1);
        }

        String operandCounts() {
            return operands.values().toString();
        }

        int definitionCount() {
            return planByDefinition.size();
        }

        Set<ProtosBytecodeRootNode> reachableRoots() {
            Set<ProtosBytecodeRootNode> reached = identitySet();
            List<ProtosBytecodeRootNode> pending = new ArrayList<>();
            reached.add(entry);
            pending.add(entry);
            for (int i = 0; i < pending.size(); i++) {
                ProtosBytecodeRootNode root = pending.get(i);
                for (ProtosBytecodeRootNode target :
                        edges.getOrDefault(root, Set.of())) {
                    if (reached.add(target)) {
                        pending.add(target);
                    }
                }
            }
            return reached;
        }

        int rootsOutsideObservedGraph() {
            Set<ProtosBytecodeRootNode> reached = reachableRoots();
            int outside = 0;
            for (ProtosBytecodeRootNode root : roots) {
                if (!reached.contains(root)) {
                    outside++;
                }
            }
            return outside;
        }

        Set<ProtosClosureExecutionPlan> plans() {
            Set<ProtosClosureExecutionPlan> plans = identitySet();
            plans.addAll(planByDefinition.values());
            return plans;
        }

        Snapshot snapshot() {
            List<ProtosClosureExecutionPlan> plans = new ArrayList<>();
            List<RootCallTarget> targets = new ArrayList<>();
            for (ProtosClosureExecutionPlanCell cell : cells) {
                plans.add(planByCell.get(cell));
            }
            for (ProtosBytecodeRootNode root : roots) {
                targets.add(root.getCallTarget());
            }
            return new Snapshot(List.copyOf(roots), List.copyOf(cells), plans, targets);
        }

        void report(String label) {
            System.out.println(label + " ROOTS=" + group.count());
            System.out.println(label + " PLAN_CELL_OPERANDS=" + planCellOperands);
            System.out.println(label + " UNIQUE_CELLS=" + cells.size());
            System.out.println(label + " UNIQUE_DEFINITIONS=" + planByDefinition.size());
            System.out.println(label + " REFERENCED_ROOTS=" + referencedRoots.size());
            System.out.println(label + " REACHABLE_ROOTS=" + reachableRoots().size());
            System.out.println(label + " TOTAL_LOCALS visibleRanges=" + visibleLocalRanges
                    + " distinctOffsets=" + distinctLocalOffsets
                    + " distinctIndices=" + distinctLocalIndices);
            System.out.println(label + " TOTAL_INSTRUCTIONS=" + instructions);
            System.out.println(label + " CLOSURE_MATERIALIZATIONS=" + closureMaterializations);
            System.out.println(label + " ROOTS_OUTSIDE_OBSERVED_GRAPH="
                    + rootsOutsideObservedGraph());
        }
    }

    /** Independent groups of selected-callback plans, inspected separately from their owner. */
    private static List<GroupGraph> standaloneGraphs(ProtosBytecodeRootNode owner)
            throws ReflectiveOperationException {
        List<GroupGraph> graphs = new ArrayList<>();
        collectStandalone(GroupGraph.inspect(owner), identitySet(), graphs);
        return graphs;
    }

    private static void collectStandalone(
            GroupGraph graph, Set<ProtosClosureExecutionPlan> seen, List<GroupGraph> out)
            throws ReflectiveOperationException {
        for (ProtosSelectedCallbackPlan holder : graph.holders) {
            ProtosClosureExecutionPlan code = selectedPlan(holder);
            if (seen.add(code)) {
                ProtosBytecodeRootNode root = code.bytecodeActivationRootForTesting();
                assertNotSame(graph.group, root.getRootNodes(),
                        "selected callback code owns an independent group");
                GroupGraph standalone = GroupGraph.inspect(root);
                out.add(standalone);
                collectStandalone(standalone, seen, out);
            }
        }
    }

    private static ProtosClosureExecutionPlan selectedPlan(ProtosSelectedCallbackPlan holder)
            throws ReflectiveOperationException {
        Field field = ProtosSelectedCallbackPlan.class.getDeclaredField("plan");
        field.setAccessible(true);
        return (ProtosClosureExecutionPlan) field.get(holder);
    }

    // ---------------------------------------------------------------- support

    private static long execute(String program) throws Exception {
        ProtosExecutionOutcome outcome = ProtosTestExecutionSupport.execute(
                "closure-root-emission.protos", program, module());
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state(),
                String.valueOf(outcome.error()));
        return Long.parseLong(ProtosNumericValueSupport.integerDecimalText(outcome.value()));
    }

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosClosureValue closure(ProtosActivation module, String name) {
        return (ProtosClosureValue) module.context().readLocalSlot(name).orElseThrow();
    }

    private static ProtosBytecodeRootNode lower(String characters) {
        return lower(characters, "closure-root-emission.protos");
    }

    private static ProtosBytecodeRootNode lower(String characters, String name) {
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, name).build();
        CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                .canonicalize(ProtosTestFrontend.parse(characters));
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
    }

    private static <T> Set<T> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static <T> void assertSameElements(List<T> expected, List<T> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertSame(expected.get(i), actual.get(i), "identity at position " + i);
        }
    }

    private static <T> void assertDisjoint(Iterable<T> first, Iterable<T> second) {
        Set<T> seen = identitySet();
        first.forEach(seen::add);
        for (T element : second) {
            assertFalse(seen.contains(element), "shared across Contexts: " + element);
        }
    }

    private static List<String> names(ProtosBytecodeRootNode root) {
        return root.getBytecodeNode().getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of).toList();
    }

    private static void assertContains(List<String> names, String operation) {
        assertTrue(names.stream().anyMatch(name -> name.contains(operation)), names.toString());
    }

    private static int rootTags(TagTree tree) {
        int count = tree.hasTag(StandardTags.RootTag.class) ? 1 : 0;
        for (TagTree child : tree.getTreeChildren()) {
            count += rootTags(child);
        }
        return count;
    }

    private static void assertInteger(long expected, Object actual) {
        assertEquals(Long.toString(expected), ProtosNumericValueSupport.integerDecimalText(actual));
    }

    private static void inContext(Check check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                check.run();
            } finally {
                context.leave();
            }
        }
    }

    @FunctionalInterface
    private interface Check {
        void run() throws Exception;
    }
}
