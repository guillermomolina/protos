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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosClosureExecutionPlan.DefinitionMetadata;
import com.guillermomolina.protos.execution.ProtosClosureExecutionPlan.DefinitionMetadata.Parameter;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosLexicalCell;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * Prepared Closure definition metadata: one immutable description per plan,
 * shared by every Closure created from that plan and consumed instead of the
 * canonical definition, and Closure creation whose only definition operand is
 * the prepared plan cell.
 */
final class ProtosPreparedClosureMetadataTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    private static final String MAKE_AND_PAIR = """
            make: (seed) => {
                () => { seed = seed + 1; seed }
            }
            pair: (seed) => {
                count: seed
                incA: () => { count = count + 1; count }
                incB: () => { count = count + 10; count }
                Array(incA, incB)
            }
            first: make(1)
            second: make(100)
            p: pair(0)
            first() * 1000 + second()
            """;

    private static final String SELECTED_CALLBACK = """
            custom: {
                kept: null
                ifTrue: (callback) => {
                    this.kept = callback
                    callback()
                }
            }
            run: (flag) => {
                flag.ifTrue(() => { ^ 42 })
                0
            }
            run(true) * 100 + run(custom)
            """;

    // ---------------------------------------------------------------- identity

    @Test
    void materializationsOfOneDefinitionShareThePlanAndItsMetadata() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(MAKE_AND_PAIR);
            assertInteger(2101L, entry.getCallTarget().call(module));
            ProtosClosureValue first = closure(module, "first");
            ProtosClosureValue second = closure(module, "second");
            assertNotSame(first, second);
            ProtosClosureExecutionPlan plan = first.executionPlan().orElseThrow();
            assertSame(plan, second.executionPlan().orElseThrow());
            DefinitionMetadata metadata = plan.definitionMetadataForRuntime();
            assertSame(metadata, plan.definitionMetadataForRuntime(), "prepared once per plan");
            assertSame(metadata, first.definitionMetadataForRuntime());
            assertSame(metadata, second.definitionMetadataForRuntime());
            assertNotSame(first.capturedCellsForRuntime(), second.capturedCellsForRuntime());
        });
    }

    @Test
    void definitionsWithIdenticalSignaturesKeepDistinctPlans() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    p: (a, b) => a + b
                    q: (a, b) => a + b
                    p(1, 2) * 10 + q(3, 4)
                    """);
            assertInteger(37L, entry.getCallTarget().call(module));
            ProtosClosureExecutionPlan p = closure(module, "p").executionPlan().orElseThrow();
            ProtosClosureExecutionPlan q = closure(module, "q").executionPlan().orElseThrow();
            assertNotSame(p, q);
            assertNotSame(p.definitionMetadataForRuntime(), q.definitionMetadataForRuntime());
            assertNotEquals(p.definitionMetadataForRuntime(), q.definitionMetadataForRuntime(),
                    "metadata identity is instance identity, never a structural key");
            assertEquals(p.definitionMetadataForRuntime().parameters(),
                    q.definitionMetadataForRuntime().parameters());
            assertNotSame(p.definitionForRuntime(), q.definitionForRuntime());
        });
    }

    // ---------------------------------------------------------------- content

    @Test
    void parametersKeepNamesOrderRestAndDefaultPresence() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    f: (a, b: 2, c: a + 1, ...rest) => a
                    f(5)
                    """);
            assertInteger(5L, entry.getCallTarget().call(module));
            ProtosClosureExecutionPlan plan = closure(module, "f").executionPlan().orElseThrow();
            DefinitionMetadata metadata = plan.definitionMetadataForRuntime();
            assertEquals(List.of(
                    new Parameter("a", false, false),
                    new Parameter("b", false, true),
                    new Parameter("c", false, true),
                    new Parameter("rest", true, false)), metadata.parameters());
            CanonicalClosure definition = plan.definitionForRuntime();
            assertEquals(definition.span(), metadata.span());
            assertTrue(metadata.span().length() > 0);
        });
    }

    @Test
    void metadataHoldsNoSyntaxTreeAnalysisOrRuntimeObjects() throws Exception {
        for (Field field : DefinitionMetadata.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertTrue(Modifier.isFinal(field.getModifiers()), field.toString());
            if (field.getType() == List.class) {
                assertSame(Parameter.class,
                        ((ParameterizedType) field.getGenericType())
                                .getActualTypeArguments()[0],
                        field.toString());
            } else {
                assertSame(SourceSpan.class, field.getType(), field.toString());
            }
        }
        for (RecordComponent component : Parameter.class.getRecordComponents()) {
            assertTrue(component.getType() == String.class
                            || component.getType() == boolean.class,
                    component.toString());
        }
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    f: (a, b: () => a, ...rest) => b()
                    f(9)
                    """);
            assertInteger(9L, entry.getCallTarget().call(module));
            DefinitionMetadata metadata = closure(module, "f").definitionMetadataForRuntime();
            for (Field field : DefinitionMetadata.class.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                Object value = field.get(metadata);
                if (value instanceof List<?> list) {
                    for (Object element : list) {
                        assertSame(Parameter.class, element.getClass());
                    }
                } else {
                    assertSame(SourceSpan.class, value.getClass());
                }
            }
        });
    }

    @Test
    void capturedCellNamesAndCreatorIndicesFollowTheOriginalAnalysis() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    outer: () => {
                        a: 1
                        b: 2
                        c: 3
                        inner: () => { c * 100 + a * 10 + b }
                        inner
                    }
                    kept: outer()
                    kept()
                    """);
            assertInteger(312L, entry.getCallTarget().call(module));
            ProtosClosureExecutionPlan plan =
                    closure(module, "kept").executionPlan().orElseThrow();
            CanonicalLexicalScope scope = plan.bytecodeBindingAnalysisForTesting()
                    .scopeOf(plan.definitionForRuntime()).orElseThrow();
            List<String> names = new ArrayList<>();
            List<Integer> creatorIndices = new ArrayList<>();
            int index = 0;
            for (CanonicalBindingIdentity binding : scope.freeCells()) {
                names.add(binding.name());
                if (binding.owner() == scope.lexicalParent()) {
                    creatorIndices.add(index);
                }
                index++;
            }
            assertFalse(names.isEmpty(), "the fixture captures cells");
            assertEquals(names, plan.capturedCellNamesForTooling());
            assertEquals(creatorIndices, plan.creatorCellIndicesForTooling());
            assertSame(plan.capturedCellNamesForTooling(), plan.capturedCellNamesForTooling(),
                    "prepared once per plan");
            assertSame(plan.creatorCellIndicesForTooling(), plan.creatorCellIndicesForTooling(),
                    "prepared once per plan");
        });
    }

    // ---------------------------------------------------------------- captures

    @Test
    void closuresCapturingOneCellObserveEachOthersWrites() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    pair: (seed) => {
                        count: seed
                        incA: () => { count = count + 1; count }
                        incB: () => { count = count + 10; count }
                        Array(incA, incB)
                    }
                    p: pair(0)
                    incA: p[0]
                    incB: p[1]
                    incA() * 10000 + incB() * 100 + incA()
                    """);
            assertInteger(1L * 10000L + 11L * 100L + 12L, entry.getCallTarget().call(module));
            ProtosClosureValue incA = closure(module, "incA");
            ProtosClosureValue incB = closure(module, "incB");
            assertSame(cell(incA, "count"), cell(incB, "count"));
            assertNotSame(incA.definitionMetadataForRuntime(), incB.definitionMetadataForRuntime());
        });
    }

    @Test
    void deferredProjectionAnswersItsSignatureWithoutRematerializing() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(MAKE_AND_PAIR);
            entry.getCallTarget().call(module);
            ProtosClosureValue first = closure(module, "first");
            int[] rematerializations = {0};
            ProtosClosureValue projection = first.parallelProjectionDeferred(
                    List.of(),
                    first.capturedReceiver(),
                    module.prelude().orElseThrow(),
                    () -> {
                        rematerializations[0]++;
                        throw new AssertionError("signature queries never rematerialize");
                    });
            assertTrue(projection.hasSourceDefinitionForRuntime());
            assertSame(first.definitionMetadataForRuntime(),
                    projection.definitionMetadataForRuntime());
            assertEquals(List.of(), projection.definitionMetadataForRuntime().parameters());
            assertNotNull(projection.definitionMetadataForRuntime().span());
            assertNull(projection.preparedExecutionPlanOrNullForRuntime());
            assertEquals(0, rematerializations[0]);

            ProtosClosureValue prepared = first.parallelProjection(
                    List.of(), first.capturedReceiver(), module.prelude().orElseThrow(),
                    first.executionPlan().orElseThrow());
            assertSame(first.definitionMetadataForRuntime(),
                    prepared.definitionMetadataForRuntime());
        });
    }

    @Test
    void nativeClosuresHaveNoSourceMetadata() {
        ProtosClosureValue nativeClosure =
                ProtosClosureValue.nativeClosure((activation, supplied) -> ProtosNullValue.INSTANCE);
        assertFalse(nativeClosure.hasSourceDefinitionForRuntime());
        assertNull(nativeClosure.definitionMetadataForRuntime());
        assertNull(nativeClosure.definition());
        ProtosClosureValue bound = nativeClosure.bindMethod(
                ProtosObjectValue.rootObject(), ProtosObjectValue.rootObject());
        assertFalse(bound.hasSourceDefinitionForRuntime());
        assertNull(bound.definitionMetadataForRuntime());
    }

    @Test
    void methodBindingKeepsMetadataReceiverHomeAndSlots() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(MAKE_AND_PAIR);
            entry.getCallTarget().call(module);
            ProtosClosureValue first = closure(module, "first");
            first.createLocalSlot("tag", 7L);
            ProtosObjectValue receiver = module.context();
            ProtosObjectValue home = ProtosObjectValue.rootObject();
            ProtosClosureValue bound = first.bindMethod(receiver, home);
            assertNotSame(first, bound);
            assertSame(first.definitionMetadataForRuntime(), bound.definitionMetadataForRuntime());
            assertSame(first.executionPlan().orElseThrow(), bound.executionPlan().orElseThrow());
            assertSame(receiver, bound.capturedReceiver());
            assertSame(home, bound.methodHome().orElseThrow());
            assertSame(first.capturedCellsForRuntime(), bound.capturedCellsForRuntime());
            assertInteger(7L, bound.readLocalSlot("tag").orElseThrow());
        });
    }

    // ---------------------------------------------------------------- behavior

    @Test
    void namedRestAndDefaultArgumentsKeepTheirBehavior() throws Exception {
        assertSame(Boolean.TRUE, ProtosTestExecutionSupport.evaluate("""
                f: (a, b: a + 1, c: b * 10, ...rest) => {
                    (rest[0] + rest[1]) * 1000 + c + b
                }
                g: (a, b: a + 1, c: b * 10) => c * 100 + b
                h: (a, b: 5) => b === null
                spread: f(1, 2, 3, 4, 5) == 9005
                dependent: g(1) == 2002
                named: g(c: 7, a: 4) == 705
                mixed: g(4, b: 1) == 1001
                explicitNamedNull: h(1, b: null)
                absent: h(1) == false
                explicitNull: h(1, null)
                spread && dependent && named && mixed && explicitNamedNull && absent && explicitNull
                """, module()));
    }

    @Test
    void compactAndPublishedCreationsKeepTheirBehavior() throws Exception {
        assertEquals(7L, execute("""
                make: () => { () => 7 }
                make()()
                """));
        assertEquals(42L, execute("""
                make: (seed) => { () => seed + 1 }
                make(41)()
                """));
        assertEquals(42L, execute("""
                early: (x) => {
                    each: (g) => g()
                    each(() => { ^ (x + 1) })
                    0
                }
                early(41)
                """));
        assertEquals(42L, execute("""
                obj: {
                    v: 40
                    make: () => { () => v + 2 }
                }
                obj.make()()
                """));
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower("""
                    plain: () => { () => 7 }
                    capturing: (seed) => { () => seed + 1 }
                    obj: {
                        v: 40
                        make: () => { () => v + 2 }
                    }
                    a: plain()
                    b: capturing(41)
                    c: obj.make()
                    a() + b() + c()
                    """);
            assertInteger(91L, entry.getCallTarget().call(module));
            for (String name : List.of("a", "b", "c")) {
                ProtosClosureValue created = closure(module, name);
                assertTrue(created.hasSourceDefinitionForRuntime(), name);
                assertSame(created.executionPlan().orElseThrow().definitionMetadataForRuntime(),
                        created.definitionMetadataForRuntime(), name);
            }
        });
    }

    // ---------------------------------------------------------------- structure

    @Test
    void sourceAndTagMaterializationKeepPlansCellsAndMetadata() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(MAKE_AND_PAIR);
            GroupScan before = GroupScan.inspect(entry);
            assertFalse(before.cells.isEmpty());
            List<ProtosClosureExecutionPlan> plans = new ArrayList<>();
            List<DefinitionMetadata> metadata = new ArrayList<>();
            for (ProtosClosureExecutionPlanCell cell : before.cells) {
                plans.add(cell.plan());
                metadata.add(cell.plan().definitionMetadataForRuntime());
            }

            entry.getRootNodes().ensureSourceInformation();
            entry.getRootNodes().ensureComplete();
            GroupScan after = GroupScan.inspect(entry);
            after.assertPreparedCellIsTheOnlyDefinitionOperand();
            assertEquals(before.cells.size(), after.cells.size());
            for (int index = 0; index < before.cells.size(); index++) {
                ProtosClosureExecutionPlanCell cell = after.cells.get(index);
                assertSame(before.cells.get(index), cell, "cell at " + index);
                assertSame(plans.get(index), cell.plan(), "plan at " + index);
                assertSame(metadata.get(index), cell.plan().definitionMetadataForRuntime(),
                        "metadata at " + index);
            }
            assertInteger(2101L, entry.getCallTarget().call(module));
            assertSame(closure(module, "first").definitionMetadataForRuntime(),
                    closure(module, "second").definitionMetadataForRuntime());
        });
    }

    @Test
    void selectedCallbacksMaterializeFromTheirPreparedCode() throws Exception {
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry = lower(SELECTED_CALLBACK);
            GroupScan scan = GroupScan.inspect(entry);
            assertFalse(scan.holders.isEmpty(), "the fixture selects a callback dynamically");
            assertInteger(4242L, entry.getCallTarget().call(module));
            ProtosClosureValue kept = (ProtosClosureValue)
                    ((ProtosObjectValue) module.context().readLocalSlot("custom").orElseThrow())
                            .readLocalSlot("kept").orElseThrow();
            ProtosClosureExecutionPlan keptPlan = kept.executionPlan().orElseThrow();
            boolean prepared = false;
            for (ProtosSelectedCallbackPlan holder : scan.holders) {
                ProtosClosureExecutionPlan code = selectedPlan(holder);
                GroupScan.inspect(code.bytecodeActivationRootForTesting())
                        .assertPreparedCellIsTheOnlyDefinitionOperand();
                prepared |= code == keptPlan;
            }
            assertTrue(prepared, "the callback runs the code prepared during compilation");
            assertSame(keptPlan.definitionMetadataForRuntime(), kept.definitionMetadataForRuntime());
        });
    }

    @Test
    void closureCreationsCarryNoCanonicalDefinitionOperand() throws Exception {
        inContext(() -> {
            module();
            for (String program : List.of(MAKE_AND_PAIR, SELECTED_CALLBACK, """
                    obj: {
                        v: 40
                        make: () => { () => v + 2 }
                    }
                    early: (x) => {
                        each: (g) => g()
                        each(() => { ^ (x + 1) })
                        0
                    }
                    obj.make()() + early(1)
                    """)) {
                ProtosBytecodeRootNode entry = lower(program);
                GroupScan scan = GroupScan.inspect(entry);
                assertTrue(scan.materializations > 0, program);
                scan.assertPreparedCellIsTheOnlyDefinitionOperand();
                for (ProtosSelectedCallbackPlan holder : scan.holders) {
                    GroupScan.inspect(selectedPlan(holder).bytecodeActivationRootForTesting())
                            .assertPreparedCellIsTheOnlyDefinitionOperand();
                }
            }
        });
    }

    // ---------------------------------------------------------------- inspection

    /** Identity view of the plan cells and Closure creations of one Bytecode group. */
    private static final class GroupScan {
        final List<ProtosClosureExecutionPlanCell> cells = new ArrayList<>();
        final List<ProtosSelectedCallbackPlan> holders = new ArrayList<>();
        int canonicalClosureOperands;
        int materializations;
        int materializationsWithoutPreparedCell;

        static GroupScan inspect(ProtosBytecodeRootNode entry) {
            GroupScan scan = new GroupScan();
            Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (var node : entry.getRootNodes().getNodes()) {
                Instruction previous = null;
                for (Instruction instruction :
                        ((ProtosBytecodeRootNode) node).getBytecodeNode().getInstructionsAsList()) {
                    String name = instruction.getName();
                    if (name.contains("MaterializeClosure")
                            || name.contains("MaterializeCurrentClosure")) {
                        scan.materializations++;
                        if (previous == null || !carriesPlanCell(previous)) {
                            scan.materializationsWithoutPreparedCell++;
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
                            scan.canonicalClosureOperands++;
                        } else if (constant instanceof ProtosClosureExecutionPlanCell cell
                                && seen.add(cell)) {
                            scan.cells.add(cell);
                        } else if (constant instanceof ProtosSelectedCallbackPlan holder
                                && seen.add(holder)) {
                            scan.holders.add(holder);
                        }
                    }
                }
            }
            return scan;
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

        void assertPreparedCellIsTheOnlyDefinitionOperand() {
            assertEquals(0, canonicalClosureOperands, "canonical Closure constants");
            assertEquals(0, materializationsWithoutPreparedCell,
                    "creations without a prepared plan cell operand, of " + materializations);
        }
    }

    private static ProtosClosureExecutionPlan selectedPlan(ProtosSelectedCallbackPlan holder)
            throws ReflectiveOperationException {
        Field field = ProtosSelectedCallbackPlan.class.getDeclaredField("plan");
        field.setAccessible(true);
        return (ProtosClosureExecutionPlan) field.get(holder);
    }

    private static ProtosLexicalCell cell(ProtosClosureValue closure, String name) {
        ProtosClosureExecutionPlan plan = closure.executionPlan().orElseThrow();
        int index = plan.capturedCellNamesForTooling().indexOf(name);
        assertTrue(index >= 0, name + " in " + plan.capturedCellNamesForTooling());
        return closure.capturedCellsForRuntime()[index];
    }

    // ---------------------------------------------------------------- support

    private static long execute(String program) throws Exception {
        ProtosExecutionOutcome outcome = ProtosTestExecutionSupport.execute(
                "prepared-closure-metadata.protos", program, module());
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
        Source source = Source.newBuilder(
                ProtosLanguage.ID, characters, "prepared-closure-metadata.protos").build();
        CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                .canonicalize(ProtosTestFrontend.parse(characters));
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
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
