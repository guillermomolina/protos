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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * Prepared code written from the groups of a real compilation, read back from
 * its bytes alone and rebuilt in a Context without the canonical tree: the
 * rebuilt roots execute through the ordinary invocation path, keep their
 * static facts and plan identities, and project into another Context by
 * rebuilding, never by lowering.
 */
final class ProtosPreparedCodeRoundTripTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final String NAME = "prepared-code-round-trip.protos";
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
            incA: p[0]
            incB: p[1]
            first() * 1000 + second() + incA() * 0 + incB() * 0
            """;

    private static final String SHARED_CAPTURE = """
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

    private static final String REST_AND_DEFAULTS = """
            f: (a, b: 2, c: a + 1, ...rest) => {
                rest.size() * 1000 + c * 10 + b
            }
            f(5) * 100000 + f(1, 3, 4, 7, 8)
            """;

    private static final String CONTROL = """
            early: (x) => {
                each: (g) => g()
                each(() => { ^ (x + 1) })
                0
            }
            obj: {
                v: 40
                make: () => { () => v + 2 }
            }
            made: obj.make()
            early(41) * 1000 + made()
            """;

    // ---------------------------------------------------------------- round trip and execution

    @Test
    void writtenCodeIsReadBackAndRebuilt() throws Exception {
        byte[] bytes = inContext(() -> capture(MAKE_AND_PAIR));
        ProtosPreparedCode code = ProtosPreparedCode.read(bytes, source(MAKE_AND_PAIR));
        assertTrue(code.groupCount() >= 1);
        inContext(() -> {
            ProtosPreparedCode.LocalGroups groups = groups(code);
            ProtosBytecodeRootNode entry = groups.entryRoot();
            assertTrue(entry.isSemanticActivationRoot());
            assertTrue(groups.isRestored(0));
            return null;
        });
    }

    @Test
    void rebuiltRootsExecuteNestedClosures() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        inContext(() -> {
            ProtosActivation module = module();
            assertInteger(2101L, groups(code).entryRoot().getCallTarget().call(module));
            return null;
        });
    }

    @Test
    void sharedCapturesAreObservedByEveryClosure() throws Exception {
        ProtosPreparedCode code = prepared(SHARED_CAPTURE);
        inContext(() -> {
            ProtosActivation module = module();
            assertInteger(1L * 10000L + 11L * 100L + 12L,
                    groups(code).entryRoot().getCallTarget().call(module));
            ProtosClosureValue incA = closure(module, "incA");
            ProtosClosureValue incB = closure(module, "incB");
            int countA = incA.executionPlan().orElseThrow().capturedCellNamesForTooling().indexOf("count");
            int countB = incB.executionPlan().orElseThrow().capturedCellNamesForTooling().indexOf("count");
            assertTrue(countA >= 0 && countB >= 0);
            assertSame(incA.capturedCellsForRuntime()[countA], incB.capturedCellsForRuntime()[countB]);
            return null;
        });
    }

    @Test
    void rebuiltClosuresHaveMetadataButNoCanonicalDefinition() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        inContext(() -> {
            ProtosActivation module = module();
            groups(code).entryRoot().getCallTarget().call(module);
            for (String name : List.of("make", "pair", "first", "second", "incA", "incB")) {
                ProtosClosureValue closure = closure(module, name);
                ProtosClosureExecutionPlan plan = closure.executionPlan().orElseThrow();
                assertNull(closure.definition(), name);
                assertNull(plan.definitionForRuntime(), name);
                assertTrue(closure.hasSourceDefinitionForRuntime(), name);
                assertSame(plan.definitionMetadataForRuntime(), closure.definitionMetadataForRuntime(), name);
                assertNotNull(plan.preparedMemberOrNull(), name);
                assertSame(code, plan.preparedMemberOrNull().code(), name);
            }
            return null;
        });
    }

    @Test
    void rebuiltPlansHoldNoBindingAnalysisOrSyntaxTree() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        inContext(() -> {
            ProtosActivation module = module();
            groups(code).entryRoot().getCallTarget().call(module);
            ProtosClosureExecutionPlan plan = closure(module, "first").executionPlan().orElseThrow();
            assertNull(plan.bytecodeBindingAnalysisForTesting());
            assertNull(plan.templateForRuntime().definition());
            assertNull(plan.templateForRuntime().bindingAnalysis());
            Field inner = ProtosClosureExecutionPlan.class.getDeclaredField("bytecodePlan");
            inner.setAccessible(true);
            Object bytecodePlan = inner.get(plan);
            for (Field field : bytecodePlan.getClass().getDeclaredFields()) {
                if (CanonicalClosure.class.isAssignableFrom(field.getType())
                        || CanonicalBindingAnalysis.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    assertNull(field.get(bytecodePlan), field.toString());
                }
            }
            return null;
        });
    }

    @Test
    void everyPlannedMemberHasOneCellOnePlanAndNoRedundantRoot() throws Exception {
        String program = MAKE_AND_PAIR;
        int[] generatorRoots = new int[1];
        byte[] bytes = inContext(() -> {
            module();
            ProtosBytecodeRootNode entry = lower(program, source(program));
            generatorRoots[0] = entry.getRootNodes().count();
            return ProtosPreparedCode.capture(entry, source(program));
        });
        ProtosPreparedCode code = ProtosPreparedCode.read(bytes, source(program));
        inContext(() -> {
            ProtosPreparedCode.LocalGroups groups = groups(code);
            BytecodeRootNodes<ProtosBytecodeRootNode> nodes = groups.rootNodes(0);
            assertEquals(generatorRoots[0], nodes.count());
            ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(0);
            Set<Object> plans = identitySet();
            for (int member = 0; member < cells.length; member++) {
                if (cells[member] == null) {
                    continue;
                }
                ProtosClosureExecutionPlan plan = cells[member].plan();
                assertTrue(plans.add(plan), "one plan per cell");
                assertSame(nodes.getNode(member), plan.bytecodeActivationRootForTesting());
                assertSame(plan, groups.plan(plan.preparedMemberOrNull()));
            }
            Constants constants = Constants.of(nodes);
            assertEquals(plans.size(), constants.cells.size(), "every cell is an operand");
            for (ProtosClosureExecutionPlanCell cell : constants.cells) {
                assertTrue(java.util.Arrays.asList(cells).contains(cell));
            }
            return null;
        });
    }

    @Test
    void sourceAndTagReparseKeepRootsPlansCellsAndHolders() throws Exception {
        for (String program : List.of(MAKE_AND_PAIR, SELECTED_CALLBACK)) {
            ProtosPreparedCode code = prepared(program);
            inContext(() -> {
                ProtosActivation module = module();
                ProtosPreparedCode.LocalGroups groups = groups(code);
                ProtosBytecodeRootNode entry = groups.entryRoot();
                BytecodeRootNodes<ProtosBytecodeRootNode> nodes = groups.rootNodes(0);
                List<ProtosBytecodeRootNode> roots = List.copyOf(nodes.getNodes());
                ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(0);
                List<ProtosClosureExecutionPlan> plans = new ArrayList<>();
                for (ProtosClosureExecutionPlanCell cell : cells) {
                    plans.add(cell == null ? null : cell.plan());
                }
                Constants before = Constants.of(nodes);

                nodes.ensureSourceInformation();
                nodes.ensureComplete();

                Constants after = Constants.of(nodes);
                for (int index = 0; index < roots.size(); index++) {
                    assertSame(roots.get(index), nodes.getNode(index));
                    if (cells[index] != null) {
                        assertSame(plans.get(index), cells[index].plan());
                    }
                }
                assertEquals(before.cells.size(), after.cells.size());
                for (int index = 0; index < before.cells.size(); index++) {
                    assertSame(before.cells.get(index), after.cells.get(index));
                }
                assertEquals(before.holders.size(), after.holders.size());
                for (int index = 0; index < before.holders.size(); index++) {
                    assertSame(before.holders.get(index), after.holders.get(index));
                }
                SourceSection section = entry.getSourceSection();
                assertNotNull(section);
                assertSame(code.source(), section.getSource());
                entry.getCallTarget().call(module);
                return null;
            });
        }
    }

    @Test
    void selectedCallbacksRunTheirRebuiltPreparedGroup() throws Exception {
        ProtosPreparedCode code = prepared(SELECTED_CALLBACK);
        assertTrue(code.groupCount() >= 2, "the callback is an independent group");
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode.LocalGroups groups = groups(code);
            assertInteger(4242L, groups.entryRoot().getCallTarget().call(module));
            ProtosClosureValue kept = (ProtosClosureValue)
                    ((ProtosObjectValue) module.context().readLocalSlot("custom").orElseThrow())
                            .readLocalSlot("kept").orElseThrow();
            ProtosClosureExecutionPlan keptPlan = kept.executionPlan().orElseThrow();
            ProtosPreparedCode.Member member = keptPlan.preparedMemberOrNull();
            assertNotNull(member, "never lowered");
            assertNull(keptPlan.definitionForRuntime());
            assertNull(keptPlan.bytecodeBindingAnalysisForTesting());
            assertTrue(member.group() > 0);
            boolean held = false;
            for (ProtosSelectedCallbackPlan holder : groups.selectedCallbacksForTesting()) {
                held |= holder != null && holder.preparedPlan() == keptPlan;
            }
            assertTrue(held, "the holder carries the rebuilt plan");
            return null;
        });
    }

    @Test
    void twoCreationsOfOneDefinitionAreDistinctClosures() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        inContext(() -> {
            ProtosActivation module = module();
            groups(code).entryRoot().getCallTarget().call(module);
            ProtosClosureValue first = closure(module, "first");
            ProtosClosureValue second = closure(module, "second");
            assertNotSame(first, second);
            assertSame(first.executionPlan().orElseThrow(), second.executionPlan().orElseThrow());
            assertNotSame(first.capturedCellsForRuntime(), second.capturedCellsForRuntime());
            return null;
        });
    }

    @Test
    void staticRootFactsAndLexicalLayoutsAreRestored() throws Exception {
        for (String program : List.of(MAKE_AND_PAIR, REST_AND_DEFAULTS, CONTROL)) {
            List<ProtosBytecodeRootNode> generator = new ArrayList<>();
            byte[] bytes = inContext(() -> {
                module();
                ProtosBytecodeRootNode entry = lower(program, source(program));
                generator.addAll(groupOf(entry).getNodes());
                return ProtosPreparedCode.capture(entry, source(program));
            });
            ProtosPreparedCode code = ProtosPreparedCode.read(bytes, source(program));
            inContext(() -> {
                List<ProtosBytecodeRootNode> rebuilt = groups(code).rootNodes(0).getNodes();
                assertEquals(generator.size(), rebuilt.size());
                for (int index = 0; index < rebuilt.size(); index++) {
                    ProtosBytecodeRootNode expected = generator.get(index);
                    ProtosBytecodeRootNode actual = rebuilt.get(index);
                    String where = program + " root " + index;
                    assertEquals(expected.isSemanticActivationRoot(), actual.isSemanticActivationRoot(), where);
                    assertEquals(expected.provablyNonSuspendingBody(), actual.provablyNonSuspendingBody(), where);
                    assertEquals(expected.taskObservationProvenAbsent(),
                            actual.taskObservationProvenAbsent(), where);
                    assertEquals(expected.returnHomeProvenUnobservable(),
                            actual.returnHomeProvenUnobservable(), where);
                    assertSameLayout(expected.lexicalFrameLayoutOrNull(), actual.lexicalFrameLayoutOrNull(), where);
                }
                return null;
            });
        }
    }

    @Test
    void restAndDefaultArgumentsKeepTheirBehavior() throws Exception {
        ProtosPreparedCode code = prepared(REST_AND_DEFAULTS);
        inContext(() -> {
            ProtosActivation module = module();
            assertInteger(62L * 100000L + 2043L,
                    groups(code).entryRoot().getCallTarget().call(module));
            ProtosClosureValue f = closure(module, "f");
            assertEquals(List.of(
                    new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter("a", false, false),
                    new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter("b", false, true),
                    new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter("c", false, true),
                    new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter("rest", true, false)),
                    f.definitionMetadataForRuntime().parameters());
            return null;
        });
    }

    @Test
    void aRestRootDeclaresItsPreludeNeedStatically() throws Exception {
        ProtosPreparedCode code = prepared(REST_AND_DEFAULTS);
        inContext(() -> {
            module();
            ProtosPreparedCode.LocalGroups groups = groups(code);
            groups.entryRoot();
            ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(0);
            boolean found = false;
            for (ProtosClosureExecutionPlanCell cell : cells) {
                if (cell == null) {
                    continue;
                }
                ProtosClosureExecutionPlan plan = cell.plan();
                boolean rest = plan.definitionMetadataForRuntime().parameters().stream()
                        .anyMatch(ProtosClosureExecutionPlan.DefinitionMetadata.Parameter::rest);
                if (rest) {
                    found = true;
                    assertTrue(plan.bytecodeActivationRootForTesting()
                            .hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
                }
            }
            assertTrue(found, "the fixture has a rest root");
            return null;
        });
    }

    @Test
    void nonLocalReturnAndMethodHomeKeepTheirBehavior() throws Exception {
        ProtosPreparedCode code = prepared(CONTROL);
        inContext(() -> {
            ProtosActivation module = module();
            assertInteger(42042L, groups(code).entryRoot().getCallTarget().call(module));
            return null;
        });
    }

    // ---------------------------------------------------------------- Context ownership

    @Test
    void distinctLanguagesRebuildDistinctRootsTargetsAndPlans() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        List<Object> first = new ArrayList<>();
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode.LocalGroups groups = groups(code);
            groups.entryRoot().getCallTarget().call(module);
            ProtosClosureExecutionPlan plan = closure(module, "first").executionPlan().orElseThrow();
            first.add(groups.entryRoot());
            first.add(plan);
            first.add(plan.bytecodeActivationTargetForComposition());
            return null;
        });
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode.LocalGroups groups = groups(code);
            assertNotSame(first.get(0), groups.entryRoot());
            ProtosClosureExecutionPlan template = (ProtosClosureExecutionPlan) first.get(1);
            ProtosClosureExecutionPlan projected = ProtosLanguageContext.current()
                    .bytecodeExecutionPlanForDefinition(null, template);
            assertNotSame(template, projected);
            assertNotSame(first.get(2), projected.bytecodeActivationTargetForComposition());
            assertSame(template.preparedMemberOrNull(), projected.preparedMemberOrNull());
            assertSame(template.templateForRuntime(), projected.templateForRuntime());
            assertSame(template.definitionMetadataForRuntime(), projected.definitionMetadataForRuntime());
            groups.entryRoot().getCallTarget().call(module);
            return null;
        });
    }

    @Test
    void aLanguageReusesItsRebuiltGroupAndMember() throws Exception {
        ProtosPreparedCode code = prepared(SELECTED_CALLBACK);
        inContext(() -> {
            module();
            ProtosLanguageContext context = ProtosLanguageContext.current();
            ProtosPreparedCode.LocalGroups groups = context.preparedCodeGroups(code);
            assertSame(groups, context.preparedCodeGroups(code));
            ProtosBytecodeRootNode entry = groups.entryRoot();
            assertSame(entry, groups.entryRoot());
            assertSame(groups.rootNodes(0), groups.rootNodes(0));
            for (int group = 1; group < code.groupCount(); group++) {
                assertTrue(groups.isRestored(group), "a dependency of the entry group");
            }
            ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(0);
            for (ProtosClosureExecutionPlanCell cell : cells) {
                if (cell != null) {
                    ProtosPreparedCode.Member member = cell.plan().preparedMemberOrNull();
                    assertSame(cell.plan(), groups.plan(member));
                    assertSame(cell.plan(), context.bytecodeExecutionPlanForDefinition(null, cell.plan()));
                }
            }
            return null;
        });
    }

    @Test
    void rebuiltCodeUsesTheAdmittedSource() throws Exception {
        Source admitted = source(MAKE_AND_PAIR);
        byte[] bytes = inContext(() -> capture(MAKE_AND_PAIR));
        ProtosPreparedCode code = ProtosPreparedCode.read(bytes, admitted);
        assertSame(admitted, code.source());
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode.LocalGroups groups = groups(code);
            groups.rootNodes(0).ensureSourceInformation();
            for (ProtosBytecodeRootNode root : groups.rootNodes(0).getNodes()) {
                assertSame(admitted, root.getSourceSection().getSource());
            }
            groups.entryRoot().getCallTarget().call(module);
            assertSame(admitted, closure(module, "first").executionPlan().orElseThrow().source().orElseThrow());
            return null;
        });
    }

    @Test
    void preparedCodeIsReadFromItsBytesAlone() throws Exception {
        byte[] bytes = inContext(() -> capture(CONTROL));
        // The compiling Context is closed; only the bytes remain.
        ProtosPreparedCode code = ProtosPreparedCode.read(bytes.clone(), source(CONTROL));
        for (Field field : ProtosPreparedCode.class.getDeclaredFields()) {
            Class<?> type = field.getType();
            assertFalse(ProtosBytecodeRootNode.class.isAssignableFrom(type), field.toString());
            assertFalse(CanonicalToBytecodeLowerer.class.isAssignableFrom(type), field.toString());
            assertFalse(ProtosLanguageContext.class.isAssignableFrom(type), field.toString());
        }
        inContext(() -> {
            ProtosActivation module = module();
            assertInteger(42042L, groups(code).entryRoot().getCallTarget().call(module));
            return null;
        });
    }

    @Test
    void aParallelProjectionKeepsMetadataAndRebuildsInTheDestination() throws Exception {
        ProtosPreparedCode code = prepared(MAKE_AND_PAIR);
        List<ProtosClosureValue> source = new ArrayList<>();
        inContext(() -> {
            ProtosActivation module = module();
            groups(code).entryRoot().getCallTarget().call(module);
            source.add(closure(module, "first"));
            return null;
        });
        inContext(() -> {
            ProtosActivation module = module();
            ProtosClosureValue first = source.get(0);
            ProtosClosureExecutionPlan template = first.executionPlan().orElseThrow();
            ProtosClosureValue projection = first.parallelProjectionDeferred(
                    List.of(),
                    first.capturedReceiver(),
                    module.prelude().orElseThrow(),
                    () -> ProtosLanguageContext.current()
                            .bytecodeExecutionPlanForDefinition(null, template));
            assertTrue(projection.hasSourceDefinitionForRuntime());
            assertSame(first.definitionMetadataForRuntime(), projection.definitionMetadataForRuntime());
            ProtosClosureExecutionPlan rematerialized = projection.executionPlanForRuntimeInvocation();
            assertNotSame(template, rematerialized);
            assertSame(template.preparedMemberOrNull(), rematerialized.preparedMemberOrNull());
            assertSame(ProtosLanguageContext.current().languageForRuntime(),
                    rematerialized.language().orElseThrow());
            return null;
        });
    }

    private static final String INDEPENDENT_ENTRY = """
            f: (a, b: 2, c: a + 1, ...rest) => {
                rest.size() * 1000 + c * 10 + b
            }
            pair: (seed) => {
                count: seed
                incA: () => { count = count + 1; count }
                incA
            }
            inc: pair(0)
            0
            """;

    /**
     * An independently lowered Closure plan is the entry root of its own group and no cell of
     * that group refers to it: its captured prepared code still rebuilds the entry member with
     * its plan, its metadata and captures, without the canonical definition, and executes in the
     * destination Context.
     */
    @Test
    void anIndependentClosurePlanIsCapturedAsThePlannedEntryOfItsGroup() throws Exception {
        String program = INDEPENDENT_ENTRY;
        List<Object> generator = new ArrayList<>();
        inContext(() -> {
            ProtosActivation module = module();
            lower(program, source(program)).getCallTarget().call(module);
            for (String name : List.of("f", "inc")) {
                ProtosClosureExecutionPlan template = closure(module, name).executionPlan().orElseThrow();
                ProtosClosureExecutionPlan independent = template.rebuildBytecodeForLanguage(
                        template.definitionForRuntime(), LANGUAGE_REF.get(null));
                assertNotSame(groupOf(template.bytecodeActivationRootForTesting()),
                        groupOf(independent.bytecodeActivationRootForTesting()));
                generator.add(ProtosPreparedCode.capture(independent));
                generator.add(independent);
                generator.add(independent.bytecodeActivationTargetForComposition());
            }
            return null;
        });
        inContext(() -> {
            ProtosActivation module = module();
            lower(program, source(program)).getCallTarget().call(module);
            for (int index = 0; index < 2; index++) {
                ProtosClosureExecutionPlan original = (ProtosClosureExecutionPlan) generator.get(index * 3 + 1);
                ProtosPreparedCode code = ProtosPreparedCode.read((byte[]) generator.get(index * 3), source(program));
                ProtosPreparedCode.LocalGroups groups = groups(code);
                ProtosClosureExecutionPlan plan = groups.entryPlan();

                assertNotNull(plan.preparedMemberOrNull(), "the entry member has a plan");
                assertSame(code, plan.preparedMemberOrNull().code());
                assertEquals(0, plan.preparedMemberOrNull().group());
                assertSame(plan, groups.plan(plan.preparedMemberOrNull()));
                assertSame(groups.entryRoot(), plan.bytecodeActivationRootForTesting());
                assertNull(plan.definitionForRuntime(), "no canonical definition");
                assertNull(plan.bytecodeBindingAnalysisForTesting(), "no binding analysis");

                BytecodeRootNodes<ProtosBytecodeRootNode> nodes = groups.rootNodes(0);
                List<ProtosBytecodeRootNode> roots = List.copyOf(nodes.getNodes());
                ProtosClosureExecutionPlanCell[] cells = groups.cellsForTesting(0);
                List<ProtosClosureExecutionPlan> cellPlans = new ArrayList<>();
                for (ProtosClosureExecutionPlanCell cell : cells) {
                    cellPlans.add(cell == null ? null : cell.plan());
                }
                nodes.ensureSourceInformation();
                nodes.ensureComplete();
                for (int member = 0; member < roots.size(); member++) {
                    assertSame(roots.get(member), nodes.getNode(member), "root identity on reparse");
                    if (cells[member] != null) {
                        assertSame(cellPlans.get(member), cells[member].plan(), "cell plan on reparse");
                    }
                }
                assertSame(plan, groups.entryPlan());

                assertEquals(original.definitionMetadataForRuntime().span(),
                        plan.definitionMetadataForRuntime().span());
                SourceSection written = original.bytecodeActivationRootForTesting().getSourceSection();
                SourceSection rebuilt = plan.bytecodeActivationRootForTesting().getSourceSection();
                assertEquals(written.getCharIndex(), rebuilt.getCharIndex(), "entry position");
                assertEquals(written.getCharLength(), rebuilt.getCharLength(), "entry position");
                assertEquals(original.returnHomeProvenUnobservableForRuntime(),
                        plan.returnHomeProvenUnobservableForRuntime());
                assertEquals(original.definitionMetadataForRuntime().parameters(),
                        plan.definitionMetadataForRuntime().parameters());
                assertEquals(original.capturedCellNamesForTooling(), plan.capturedCellNamesForTooling());
                assertEquals(original.creatorCellIndicesForTooling(), plan.creatorCellIndicesForTooling());

                assertSame(ProtosLanguageContext.current().languageForRuntime(), plan.language().orElseThrow());
                assertNotSame(generator.get(index * 3 + 2), plan.bytecodeActivationTargetForComposition());
            }
            assertTrue(((ProtosClosureExecutionPlan) generator.get(4)).capturedCellNamesForTooling().contains("count"),
                    "the captured member keeps its capture");

            ProtosPreparedCode code = ProtosPreparedCode.read((byte[]) generator.get(0), source(program));
            ProtosClosureExecutionPlan plan = groups(code).entryPlan();
            ProtosClosureValue f = closure(module, "f");
            ProtosClosureValue candidate = f.parallelProjectionDeferred(
                    List.of(), f.capturedReceiver(), module.prelude().orElseThrow(), () -> plan);
            module.context().createLocalSlot("candidate", candidate);
            String call = "candidate(5) * 100000 + candidate(1, 3, 4, 7, 8)";
            assertInteger(6202043L, lower(call, source(call)).getCallTarget().call(module));
            assertSame(plan, candidate.executionPlanForRuntimeInvocation());
            return null;
        });
    }

    // ---------------------------------------------------------------- admission

    @Test
    void invalidBytesAreRejectedAndNothingIsPublished() throws Exception {
        byte[] bytes = inContext(() -> capture(MAKE_AND_PAIR));
        Source source = source(MAKE_AND_PAIR);

        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(java.util.Arrays.copyOf(bytes, bytes.length - 1), source));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(java.util.Arrays.copyOf(bytes, bytes.length / 2), source));
        byte[] longer = java.util.Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(IllegalArgumentException.class, () -> ProtosPreparedCode.read(longer, source));

        byte[] version = bytes.clone();
        version[7] ^= 0x7F;
        assertThrows(IllegalArgumentException.class, () -> ProtosPreparedCode.read(version, source));

        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(bytes, source(MAKE_AND_PAIR + " ")));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(bytes, Source.newBuilder(
                        ProtosLanguage.ID, MAKE_AND_PAIR.replace("seed", "SEED"), NAME).build()));

        byte[] unknownTag = bytes.clone();
        int sourceConstant = constantOffset(unknownTag, ProtosPreparedCode.TAG_SOURCE);
        unknownTag[sourceConstant] = 0x7F;
        ProtosPreparedCode withUnknownTag = ProtosPreparedCode.read(unknownTag, source);

        byte[] invalidCell = bytes.clone();
        int cellConstant = constantOffset(invalidCell, ProtosPreparedCode.TAG_PLAN_CELL);
        invalidCell[cellConstant + 1] = 0x7F;
        ProtosPreparedCode withInvalidCell = ProtosPreparedCode.read(invalidCell, source);

        inContext(() -> {
            module();
            for (ProtosPreparedCode code : List.of(withUnknownTag, withInvalidCell)) {
                ProtosPreparedCode.LocalGroups groups = groups(code);
                assertThrows(IllegalArgumentException.class, groups::entryRoot);
                assertFalse(groups.isRestored(0), "a failed group is never published");
                assertThrows(IllegalArgumentException.class, groups::entryRoot);
            }
            return null;
        });
    }

    @Test
    void writtenBytesAreDeterministic() throws Exception {
        for (String program : List.of(MAKE_AND_PAIR, SELECTED_CALLBACK, CONTROL)) {
            byte[] first = inContext(() -> capture(program));
            byte[] second = inContext(() -> capture(program));
            assertArrayEquals(first, second, program);
            byte[] again = inContext(() -> {
                module();
                ProtosBytecodeRootNode entry = lower(program, source(program));
                byte[] once = ProtosPreparedCode.capture(entry, source(program));
                assertArrayEquals(once, ProtosPreparedCode.capture(entry, source(program)), program);
                return once;
            });
            assertArrayEquals(first, again, program);
        }
    }

    // ---------------------------------------------------------------- support

    /** Plan cells and selected callback holders among the constants of a group, in order. */
    private static final class Constants {
        final List<ProtosClosureExecutionPlanCell> cells = new ArrayList<>();
        final List<ProtosSelectedCallbackPlan> holders = new ArrayList<>();

        static Constants of(BytecodeRootNodes<ProtosBytecodeRootNode> nodes) {
            Constants constants = new Constants();
            Set<Object> seen = identitySet();
            for (ProtosBytecodeRootNode root : nodes.getNodes()) {
                for (Instruction instruction : root.getBytecodeNode().getInstructionsAsList()) {
                    if (instruction.isInstrumentation()) {
                        continue;
                    }
                    for (Instruction.Argument argument : instruction.getArguments()) {
                        if (argument.getKind() != Instruction.Argument.Kind.CONSTANT) {
                            continue;
                        }
                        Object constant = argument.asConstant();
                        if (constant instanceof ProtosClosureExecutionPlanCell cell && seen.add(cell)) {
                            constants.cells.add(cell);
                        } else if (constant instanceof ProtosSelectedCallbackPlan holder && seen.add(holder)) {
                            constants.holders.add(holder);
                        }
                    }
                }
            }
            return constants;
        }
    }

    /** The offset of the first tag byte of a constant written with {@code tag}. */
    private static int constantOffset(byte[] bytes, byte tag) {
        for (int index = 0; index + 2 < bytes.length; index++) {
            if (bytes[index] == (byte) 0xFF && bytes[index + 1] == (byte) 0xFC && bytes[index + 2] == tag) {
                return index + 2;
            }
        }
        throw new AssertionError("no constant with tag " + tag);
    }

    private static void assertSameLayout(
            ProtosBytecodeRootNode.LexicalFrameLayout expected,
            ProtosBytecodeRootNode.LexicalFrameLayout actual,
            String where) {
        if (expected == null) {
            assertNull(actual, where);
            return;
        }
        assertNotNull(actual, where);
        assertEquals(expected.size(), actual.size(), where);
        assertEquals(expected.region(), actual.region(), where);
        for (int index = 0; index < expected.size(); index++) {
            assertEquals(expected.name(index), actual.name(index), where);
            assertEquals(expected.isCell(index), actual.isCell(index), where);
            assertEquals(expected.isParameter(index), actual.isParameter(index), where);
            assertEquals(expected.ordinal(index), actual.ordinal(index), where);
        }
    }

    @SuppressWarnings("unchecked")
    private static BytecodeRootNodes<ProtosBytecodeRootNode> groupOf(ProtosBytecodeRootNode root) {
        return (BytecodeRootNodes<ProtosBytecodeRootNode>) root.getRootNodes();
    }

    private static Set<Object> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    /** Prepared code of {@code program}, written in one Context that is closed before it is read. */
    private static ProtosPreparedCode prepared(String program) throws Exception {
        byte[] bytes = inContext(() -> capture(program));
        return ProtosPreparedCode.read(bytes, source(program));
    }

    /** Must run in an entered Context. */
    private static byte[] capture(String program) throws Exception {
        module();
        Source source = source(program);
        return ProtosPreparedCode.capture(lower(program, source), source);
    }

    private static ProtosPreparedCode.LocalGroups groups(ProtosPreparedCode code) {
        return ProtosLanguageContext.current().preparedCodeGroups(code);
    }

    private static Source source(String characters) {
        return Source.newBuilder(ProtosLanguage.ID, characters, NAME).build();
    }

    private static ProtosBytecodeRootNode lower(String characters, Source source) {
        CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                .canonicalize(ProtosTestFrontend.parse(characters));
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
    }

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosClosureValue closure(ProtosActivation module, String name) {
        return (ProtosClosureValue) module.context().readLocalSlot(name).orElseThrow();
    }

    private static void assertInteger(long expected, Object actual) {
        assertEquals(Long.toString(expected), ProtosNumericValueSupport.integerDecimalText(actual));
    }

    private static <T> T inContext(Check<T> check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                return check.run();
            } finally {
                context.leave();
            }
        }
    }

    @FunctionalInterface
    private interface Check<T> {
        T run() throws Exception;
    }
}
