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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.BytecodeTier;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.management.ExecutionListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * I115 internal specialized execution under one explicit shared Engine: two compatible Contexts
 * evaluate the same program Source, so every function below runs through the same physical
 * Bytecode root in both, while each Context owns its own Core installation (Prelude, standard
 * prototypes, Closures). Only multi-context (shared) specializations can apply.
 *
 * <p>Source-backed call elimination is demonstrated structurally, not by result equality: an execution
 * listener on the shared Engine records every guest root entered while a warmed function runs.
 * An admitted internal operation enters no Core source root (Range, Integer, Object, ...) and,
 * for inline callbacks and case actions, no callback root of the program; the ordinary send of
 * the same operation would enter them. Every event must execute in the function's own physical
 * root, shared by both Contexts. Inline RootTags may report multiple events in that root. Absence of
 * Core source roots does not independently exclude native builtin message sends; native
 * admission requires the separate node-level selection and snapshot evidence.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
final class ProtosI115SharedEngineInternalExecutionTest {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();
    private static final String PROGRAM_NAME = "i115-shared.protos";
    /* Beyond the uncached interpreter threshold, so cached shared specializations are active. */
    private static final int WARMUP = 8;
    private static final int MAX_WARMUP = 256;

    /*
     * The actual Bytecode root of a module function of {@code context}, through the existing
     * hosted test support (the selected module context of the embedded Process).
     */
    static ProtosBytecodeRootNode functionRoot(Context context, String function) {
        context.enter();
        try {
            ProtosClosureValue closure = assertInstanceOf(ProtosClosureValue.class,
                    ProtosLanguageContext.current().embeddedProcessOrNull()
                            .selectedModuleContext().orElseThrow()
                            .readLocalSlot(function).orElseThrow());
            return ProtosClosureCallPreparation.effectiveExecutionPlan(
                    closure, ProtosLanguageContext.current().languageForRuntime())
                    .bytecodeActivationRootForTesting();
        } finally {
            context.leave();
        }
    }

    /* The instruction names of a function's physical root (the existing census technique). */
    static List<String> instructions(Context context, String function) {
        return functionRoot(context, function).getBytecodeNode().getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of)
                .toList();
    }

    static void assertLowered(Context context, String function, String... operations) {
        List<String> names = instructions(context, function);
        for (String operation : operations) {
            assertTrue(names.stream().anyMatch(name -> name.startsWith("c." + operation)),
                    () -> function + " lowers " + operation + ": " + names);
        }
    }

    private static final Source PROGRAM = Source.newBuilder(ProtosLanguage.ID, """
            bits: (a, b) => {
                ((a & b) | (a ~ b)) + ((a << 2) >> 1)
            }
            numbers: () => {
                a: 17
                b: 5
                ((a + b) * (a - b)) + (a % b) + a.negated()
            }
            reals: () => {
                x: 2.5
                y: 0.5
                (x * y) + (x - y) + x.negated()
            }
            represented: () => {
                big: 9223372036854775807 + 1
                big.negated() < 0
            }
            control: () => {
                a: 3
                b: 4
                (a < b) && (b > a) && (a <= 3) && (b >= 4) && (a == 3)
            }
            indexed: () => {
                xs: [10, 20, 30]
                xs[1] = 25
                bytes: Encoding.UTF8.encode("ab")
                bytes[0] = 120
                xs[0] + xs[1] + xs.size() + bytes[0] + bytes.size()
            }
            constants: () => {
                longs: [1, 2, 3]
                reals: [1.5, 2.5]
                flags: [true, false]
                flags[0] && (reals[1] > 2.0) && ((longs[2] + longs.size() + reals.size() + flags.size()) == 10)
            }
            iterate: () => {
                count: 0
                [1, 2, 3].each((v) => {
                    count = count + v
                })
                [true, false].each((v) => {
                    count = count + 1
                })
                [1.5, 2.5].each((v) => {
                    count = count + 1
                })
                bytes: Encoding.UTF8.encode("ab")
                bytes.each((v) => {
                    count = count + v
                })
                m: Map()
                m[1] = 10
                m[2] = 20
                m.each((k, v) => {
                    count = count + v
                })
                im: IdentityMap()
                im[3] = 30
                im.each((k, v) => {
                    count = count + v
                })
                count
            }
            maps: () => {
                m: Map()
                m[1] = 7
                m[2] = 8
                m[1] + m[2] + m.size()
            }
            ranges: () => {
                total: 0
                Range(0, 5).each((i) => {
                    total = total + i
                })
                Range(5, 0).each((i) => {
                    total = total + i
                })
                Range(0, 10).eachStep(3, (i) => {
                    total = total + i
                })
                InvertedRange(10, 0).eachStep(-4, (i) => {
                    total = total + i
                })
                total
            }
            largeRange: () => {
                count: 0
                Range(9223372036854775806, 9223372036854775809).each((i) => {
                    count = count + 1
                })
                count
            }
            rejectedStep: () => {
                Range(0, 4).eachStep(-1, (i) => {
                    i
                })
            }
            checkRejectedStep: () => {
                Error.handle(() => {
                    rejectedStep()
                    false
                }, (error) => true)
            }
            standaloneMatch: () => {
                s: 3
                s.match(3) && (s.match(4) == false)
            }
            booleanEquality: (left, right) => { left == right }
            trueValue: true
            falseValue: false
            integerZero: 0
            integerOne: 1
            floatZero: 0.0
            floatHalf: 0.5
            floatTwoAndHalf: 2.5
            trueText: "true"
            nothing: null
            plainObject: {}
            literalCases: (value) => {
                value.caseOf(%{
                    -1: () => 100
                    0: () => 200
                    1: () => 300
                    Any: () => 400
                })
            }
            table: %{
                0: () => 1
                Any: () => 2
            }
            customMatcher: { match: (subject) => { subject == 9 } }
            customMatch: customMatcher.match
            useCustomTable: () => {
                table = %{
                    customMatcher: () => 7
                    Any: () => 2
                }
            }
            structuredCases: (value) => {
                value.caseOf(table)
            }
            LA: import("std:math/linear_algebra")
            Vector: LA.Vector
            Matrix: LA.Matrix
            linearAlgebra: () => {
                count: 0
                Vector(1, 2, 3).each((v) => {
                    count = count + v
                })
                Matrix(1, 3, 1, 2, 3).each((v) => {
                    count = count + v
                })
                count
            }
            visit: (collection) => {
                count: 0
                collection.each((v) => {
                    count = count + 1
                })
                count
            }
            threeValues: [1, 2, 3]
            twoValues: [4, 5]
            custom: [1, 2]
            overrideCustom: () => { custom.each: (block) => { 0 } }
            odd: {
                negated: () => 77
                match: (s) => s + 910
            }
            negate: (n) => {
                n.negated()
            }
            matchThree: (s) => {
                s.match(3)
            }
            objectCases: () => {
                subject: { a: 1 }
                subject.caseOf(%{
                    Any: () => 5
                })
            }
            0
            """, PROGRAM_NAME).buildLiteral();

    private static Context.Builder builder(Engine engine) {
        return Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", CORE).engine(engine);
    }

    /* Semantic root events retain the physical target and its body for failure diagnostics. */
    private record Entry(String source, CallTarget target, String body) {}

    private static ExecutionListener observe(Engine engine, List<Entry> entries) {
        return ExecutionListener.newBuilder().roots(true)
                .onEnter(event -> {
                    var target = Truffle.getRuntime().iterateFrames(frame -> frame.getCallTarget());
                    var section = ((com.oracle.truffle.api.RootCallTarget) target).getRootNode().getSourceSection();
                    entries.add(new Entry(
                            event.getLocation() == null ? "?" : event.getLocation().getSource().getName(),
                            target,
                            section == null || !section.isAvailable() ? "?" : section.getCharacters().toString()));
                })
                .attach(engine);
    }

    private static Value call(Context context, String function, Object... arguments) {
        return context.getBindings(ProtosLanguage.ID).getMember(function).execute(arguments);
    }

    /*
     * Warms {@code function} in both Contexts, then records the roots entered by one more call
     * in each. Answers the per-Context entries after checking each result.
     */
    private static Map<Context, List<Entry>> warmedEntries(
            Engine engine, Context first, Context second, String function, Consumer<Value> check,
            Function<Context, Value> invocation) {
        ProtosBytecodeRootNode root = functionRoot(first, function);
        assertSame(root, functionRoot(second, function),
                function + " is one physical executable in both Contexts");
        root.getBytecodeNode().setUncachedThreshold(0);
        // Warm until the shared root runs its cached tier; the cached shared entries apply.
        for (int round = 0; round < MAX_WARMUP
                && (round < WARMUP || root.getBytecodeNode().getTier() != BytecodeTier.CACHED); round++) {
            check.accept(invocation.apply(first));
            check.accept(invocation.apply(second));
        }
        assertEquals(BytecodeTier.CACHED, root.getBytecodeNode().getTier(), function);
        Map<Context, List<Entry>> observed = new HashMap<>();
        for (Context context : List.of(first, second)) {
            List<Entry> entries = new ArrayList<>();
            try (ExecutionListener listener = observe(engine, entries)) {
                check.accept(invocation.apply(context));
            }
            observed.put(context, entries);
        }
        return observed;
    }

    /*
     * Every event runs in the function's physical CallTarget, including the semantic RootTags
     * of inline callbacks and actions. A separate Core, callback or action executable fails this
     * check. Native builtin sends require separate evidence.
     */
    private static void assertInternal(
            Engine engine, Context first, Context second, String function, Consumer<Value> check,
            Object... arguments) {
        assertInternal(engine, first, second, function, check,
                context -> call(context, function, arguments));
    }

    private static void assertInternal(
            Engine engine, Context first, Context second, String function, Consumer<Value> check,
            Function<Context, Value> invocation) {
        Map<Context, List<Entry>> observed = warmedEntries(engine, first, second, function, check, invocation);
        List<Entry> inFirst = observed.get(first);
        List<Entry> inSecond = observed.get(second);
        CallTarget expected = functionRoot(first, function).getCallTarget();
        for (List<Entry> entries : List.of(inFirst, inSecond)) {
            assertFalse(entries.isEmpty(), function);
            assertTrue(entries.stream().allMatch(entry -> entry.target() == expected
                            && PROGRAM_NAME.equals(entry.source())),
                    () -> function + " entered another physical executable: " + entries);
        }
    }

    /* Any number of program roots may be entered (ordinary actions), but no Core source root. */
    private static void assertNoCoreSourceEntered(
            Engine engine, Context first, Context second, String function, Consumer<Value> check,
            Object... arguments) {
        Map<Context, List<Entry>> observed = warmedEntries(engine, first, second, function, check,
                context -> call(context, function, arguments));
        CallTarget expected = functionRoot(first, function).getCallTarget();
        for (List<Entry> entries : observed.values()) {
            assertFalse(entries.isEmpty(), function);
            assertTrue(entries.stream().anyMatch(entry -> entry.target() == expected),
                    () -> function + " did not enter its expected executable: " + entries);
            assertTrue(entries.stream().allMatch(entry -> PROGRAM_NAME.equals(entry.source())),
                    () -> function + " entered a Core source root: " + entries);
        }
    }

    private static void withSharedContexts(TestBody body) throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(PROGRAM);
            second.eval(PROGRAM);
            body.run(engine, first, second);
        }
    }

    @FunctionalInterface
    private interface TestBody {
        void run(Engine engine, Context first, Context second) throws Exception;
    }

    @Test
    void sharedBitwiseOperatorsStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertLowered(first, "bits", "IntegerBitwise");
            assertLowered(second, "bits", "IntegerBitwise");
            assertInternal(engine, first, second, "bits",
                    value -> assertEquals(55L, value.asLong()), 17L, 5L);
        });
    }

    @Test
    void sharedArithmeticPercentAndNegatedStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "numbers",
                    value -> assertEquals(249L, value.asLong()));
            assertInternal(engine, first, second, "reals",
                    value -> assertEquals(0.75d, value.asDouble()));
        });
    }

    @Test
    void sharedRepresentedNegationAndComparisonsStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "represented",
                    value -> assertTrue(value.asBoolean()));
            assertInternal(engine, first, second, "control",
                    value -> assertTrue(value.asBoolean()));
        });
    }

    @Test
    void sharedIndexedAccessAndConstantArraysStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "indexed",
                    value -> assertEquals(160L, value.asLong()));
            assertInternal(engine, first, second, "maps",
                    value -> assertEquals(17L, value.asLong()));
            assertInternal(engine, first, second, "constants",
                    value -> assertTrue(value.asBoolean()));
        });
    }

    @Test
    void sharedEachOfEveryStandardFamilyRunsInlineCallbacks() throws Exception {
        withSharedContexts((engine, first, second) -> assertInternal(
                engine, first, second, "iterate",
                value -> assertEquals(265L, value.asLong())));
    }

    @Test
    void snapshotAdmissionUsesActualCollectionsAndSurvivesLocalOverrides() throws Exception {
        withSharedContexts((engine, first, second) -> {
            for (Context context : List.of(first, second, first, second)) {
                context.enter();
                try {
                    var prelude = ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                    var array = prelude.newArray(List.of(19L, 23L));
                    assertTrue(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandard(array, prelude));
                    var snapshot = ProtosBytecodeRootNode.GetArrayEachSnapshot.snapshot(array);
                    assertTrue(snapshot.hasNext());
                    assertEquals(19L, snapshot.advance());
                    assertTrue(snapshot.hasNext());
                    assertEquals(23L, snapshot.advance());
                    assertFalse(snapshot.hasNext());
                    array.createLocalSlot("each", ProtosClosureValue.nativeClosure((activation, supplied) -> 991L));
                    assertFalse(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandard(array, prelude));
                    array.removeLocalSlot("each");
                    assertTrue(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandard(array, prelude));
                    var bytes = new com.guillermomolina.protos.runtime.ProtosBytesValue(prelude.bytesPrototypeForRuntime());
                    bytes.indexedAdd(65L);
                    assertTrue(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandardBytes(bytes, prelude));
                    var octets = ProtosBytecodeRootNode.GetArrayEachSnapshot.bytesSnapshot(bytes);
                    assertTrue(octets.hasNext());
                    assertEquals(65L, octets.advance());
                    assertFalse(octets.hasNext());
                    bytes.createLocalSlot("each", ProtosClosureValue.nativeClosure((activation, supplied) -> 992L));
                    assertFalse(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandardBytes(bytes, prelude));
                    bytes.removeLocalSlot("each");
                    assertTrue(ProtosBytecodeRootNode.GetArrayEachSnapshot.selectsStandardBytes(bytes, prelude));
                    var caller = prelude.newModuleActivation();
                    for (String family : List.of("Map", "IdentityMap")) {
                        var collection = (com.guillermomolina.protos.runtime.ProtosObjectValue)
                                ProtosInvocation.invokeMessage(prelude.bindings().readLocalSlot(family).orElseThrow(),
                                        "call", List.of(), caller);
                        ProtosInvocation.invokeMessage(collection, "atPut", List.of(7L, 31L), caller);
                        assertTrue(ProtosBytecodeRootNode.GetAssociationEachSnapshot.selectsStandard(collection, prelude));
                        var associations = ProtosBytecodeRootNode.GetAssociationEachSnapshot.snapshot(
                                collection, new Object[] {caller});
                        assertTrue(associations.hasNext());
                        assertEquals(7L, associations.key());
                        assertEquals(31L, associations.value());
                        associations.advance();
                        assertFalse(associations.hasNext());
                        collection.createLocalSlot("each", ProtosClosureValue.nativeClosure((activation, supplied) -> 993L));
                        assertFalse(ProtosBytecodeRootNode.GetAssociationEachSnapshot.selectsStandard(collection, prelude));
                        collection.removeLocalSlot("each");
                        assertTrue(ProtosBytecodeRootNode.GetAssociationEachSnapshot.selectsStandard(collection, prelude));
                    }
                } finally {
                    context.leave();
                }
            }
            // The same physical local loops still admit both Contexts. The listener observes
            // no ordinary callback Closure root, and the census locates the snapshot operations.
            assertLowered(first, "iterate", "GetArrayEachSnapshot", "GetAssociationEachSnapshot", "IterationNext");
            assertInternal(engine, first, second, "iterate", value -> assertEquals(265L, value.asLong()));
        });
    }

    @Test
    void sharedRangeConstructionAndIterationStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "ranges",
                    value -> assertEquals(61L, value.asLong()));
            // The large-Integer transition keeps the internal exact cursor.
            assertInternal(engine, first, second, "largeRange",
                    value -> assertEquals(3L, value.asLong()));
        });
    }

    @Test
    void sharedRejectedStepDirectionSignalsThroughTheSelectedSource() throws Exception {
        withSharedContexts((engine, first, second) -> {
            for (int round = 0; round < WARMUP; round++) {
                for (Context context : List.of(first, second)) {
                    List<Entry> entries = new ArrayList<>();
                    try (ExecutionListener listener = observe(engine, entries)) {
                        assertTrue(call(context, "checkRejectedStep").asBoolean(),
                                "the invalid step signals Error before returning");
                    }
                    assertTrue(entries.stream().anyMatch(entry -> entry.source().endsWith("/Range.protos")),
                            () -> "the rejected direction enters the selected source: " + entries);
                }
            }
            // The other Context keeps its internal iteration after the rejection.
            assertInternal(engine, first, second, "ranges",
                    value -> assertEquals(61L, value.asLong()));
        });
    }

    @Test
    void sharedMatchingAndLiteralCaseTablesStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "standaloneMatch",
                    value -> assertTrue(value.asBoolean()));
            long[][] cases = {{-1, 100}, {0, 200}, {1, 300}, {7, 400}};
            for (long[] pair : cases) {
                assertInternal(engine, first, second, "literalCases",
                        value -> assertEquals(pair[1], value.asLong()), pair[0]);
            }
        });
    }

    @Test
    void sharedBooleanEqualityStaysInternalIncludingMixedArguments() throws Exception {
        withSharedContexts((engine, first, second) -> {
            for (boolean left : new boolean[] {false, true}) {
                for (boolean right : new boolean[] {false, true}) {
                    assertInternal(engine, first, second, "booleanEquality",
                            value -> assertEquals(left == right, value.asBoolean()),
                            context -> call(context, "booleanEquality",
                                    context.getBindings(ProtosLanguage.ID).getMember(left ? "trueValue" : "falseValue"),
                                    context.getBindings(ProtosLanguage.ID).getMember(right ? "trueValue" : "falseValue")));
                }
                for (String right : List.of("integerZero", "integerOne", "floatZero", "trueText", "nothing", "plainObject")) {
                    assertInternal(engine, first, second, "booleanEquality",
                            value -> assertFalse(value.asBoolean()),
                            context -> call(context, "booleanEquality",
                                    context.getBindings(ProtosLanguage.ID).getMember(left ? "trueValue" : "falseValue"),
                                    context.getBindings(ProtosLanguage.ID).getMember(right)));
                }
            }
        });
    }

    @Test
    void sharedStructuredCaseOfNeverEntersTheSourceCaseOf() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertNoCoreSourceEntered(engine, first, second, "structuredCases",
                    value -> assertEquals(1L, value.asLong()), 0L);
            assertNoCoreSourceEntered(engine, first, second, "structuredCases",
                    value -> assertEquals(2L, value.asLong()), 9L);
            assertNoCoreSourceEntered(engine, first, second, "objectCases",
                    value -> assertEquals(5L, value.asLong()));
            call(first, "useCustomTable");
            CallTarget custom = functionRoot(first, "customMatch").getCallTarget();
            List<Entry> entries = new ArrayList<>();
            try (ExecutionListener listener = observe(engine, entries)) {
                assertEquals(7L, call(first, "structuredCases", 9L).asLong());
            }
            assertTrue(entries.stream().anyMatch(entry -> entry.target() == custom),
                    () -> "the selected custom matcher executes: " + entries);
            assertEquals(2L, call(first, "structuredCases", 8L).asLong(),
                    "a rejected custom matcher reaches standard Any");
            assertEquals(2L, call(second, "structuredCases", 9L).asLong(),
                    "the other Context keeps its standard table");
        });
    }

    @Test
    void internalOperationsAreLoweredInTheSharedRoots() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertLowered(first, "iterate", "GetArrayEachSnapshot", "GetAssociationEachSnapshot", "IterationNext");
            assertLowered(first, "ranges", "MakeRange", "PrepareRangeIteration", "IterationNext");
            assertLowered(first, "indexed", "BinarySubscript", "SetItem");
            assertLowered(first, "standaloneMatch", "AdmitsStandardLongMatch");
            assertLowered(first, "literalCases", "AdmitsDirectLongCaseOf", "AdmitsStandardCaseAny");
            assertLowered(first, "structuredCases", "GetCaseOfSnapshot");
        });
    }

    @Test
    void sharedVectorAndMatrixEachStayInternal() throws Exception {
        withSharedContexts((engine, first, second) -> assertInternal(
                engine, first, second, "linearAlgebra",
                value -> assertEquals(12L, value.asLong())));
    }

    /*
     * One physical each site sees standard collections from both Contexts and an overriding
     * collection from the first Context only. The override runs only where it is selected;
     * standard admission at the same site continues in both Contexts afterwards.
     */
    @Test
    void oneSharedEachSiteAdmitsStandardAndSelectsOverridesPerContext() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "visit",
                    value -> assertEquals(3L, value.asLong()),
                    context -> call(context, "visit", context.getBindings(ProtosLanguage.ID).getMember("threeValues")));
            call(first, "overrideCustom");
            List<Entry> overridden = new ArrayList<>();
            try (ExecutionListener listener = observe(engine, overridden)) {
                assertEquals(0L, call(first, "visit", first.getBindings(ProtosLanguage.ID).getMember("custom")).asLong(),
                        "the override is selected");
            }
            assertTrue(overridden.size() > 1, () -> "the selected override root runs: " + overridden);
            assertEquals(2L, call(second, "visit", second.getBindings(ProtosLanguage.ID).getMember("custom")).asLong(),
                    "the other Context's collection keeps standard each");
            assertInternal(engine, first, second, "visit",
                    value -> assertEquals(2L, value.asLong()),
                    context -> call(context, "visit", context.getBindings(ProtosLanguage.ID).getMember("twoValues")));
        });
    }

    /* The same physical negated and match sites under a custom selection in one Context. */
    @Test
    void sourceBackedSitesKeepStandardAdmissionBesideCustomSelections() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertInternal(engine, first, second, "negate",
                    value -> assertEquals(-5L, value.asLong()), 5L);
            assertInternal(engine, first, second, "matchThree",
                    value -> assertTrue(value.asBoolean()), 3L);
            assertInternal(engine, first, second, "negate",
                    value -> assertEquals(-2.5d, value.asDouble()),
                    context -> call(context, "negate",
                            context.getBindings(ProtosLanguage.ID).getMember("floatTwoAndHalf")));
            Value odd = first.getBindings(ProtosLanguage.ID).getMember("odd");
            assertEquals(77L, call(first, "negate", odd).asLong());
            assertEquals(913L, call(first, "matchThree", odd).asLong(),
                    "the override at the shared match site differs from ordinary Boolean matching");
            assertInternal(engine, first, second, "negate",
                    value -> assertEquals(-0.5d, value.asDouble()),
                    context -> call(context, "negate",
                            context.getBindings(ProtosLanguage.ID).getMember("floatHalf")));
            assertEquals(77L, call(first, "negate", odd).asLong());
            assertInternal(engine, first, second, "negate",
                    value -> assertEquals(-6L, value.asLong()), 6L);
            assertInternal(engine, first, second, "matchThree",
                    value -> assertTrue(value.asBoolean()), 3L);
            assertInternal(engine, first, second, "matchThree",
                    value -> assertFalse(value.asBoolean()), 4L);
        });
    }
}
