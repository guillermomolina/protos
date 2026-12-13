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
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.BytecodeTier;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.oracle.truffle.api.RootCallTarget;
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
            unicodeText: "é漢😀"
            unicodeCopy: "é" + "漢😀"
            differentText: "e漢😀"
            stringMaps: () => {
                m: Map()
                m[unicodeText] = 7
                m[unicodeCopy] = 11
                m[differentText] = 23
                m[unicodeText] + m[unicodeCopy] + m[differentText] + m.size()
            }
            stringMatch: (left, right) => { left.match(right) }
            stringCases: (value) => {
                choices: Map()
                choices[unicodeText] = () => 31
                choices[Any] = () => 47
                value.caseOf(choices)
            }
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
            Arrays: import("std:collections/array")
            ordered: (collection) => {
                seen: []
                collection.each((v) => {
                    seen = Arrays.append(seen, v)
                })
                seen
            }
            orderedText: "xyz"
            orderedArray: [3, 1, 2]
            orderedBytes: Encoding.UTF8.encode("az")
            orderedVector: Vector(4, 5, 6)
            orderedMatrix: Matrix(2, 2, 7, 8, 9, 10)
            orderedMap: () => {
                m: Map()
                m[2] = 20
                m[1] = 10
                m
            }
            orderedIdentityMap: () => {
                im: IdentityMap()
                im[5] = 50
                im[6] = 60
                im
            }
            stringEquality: (left, right) => { left == right }
            textA: "a"
            textB: "b"
            textAgain: "a"
            redefinedEquality: { equals: (other) => 42 }.alias("equals", "==")
            stringKeys: (key) => {
                m: Map()
                m["a"] = 1
                m["b"] = 2
                m["a"] = m["a"] + 10
                (m[key] * 10) + m.size()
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
                    array.createLocalSlot("each", ProtosClosureValue.externalClosure( (activation, supplied) -> 991L));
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
                    bytes.createLocalSlot("each", ProtosClosureValue.externalClosure( (activation, supplied) -> 992L));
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
                        collection.createLocalSlot("each", ProtosClosureValue.externalClosure( (activation, supplied) -> 993L));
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
    void sharedStringAndBooleanEqualityStayInternalAtOneSite() throws Exception {
        withSharedContexts((engine, first, second) -> {
            String[][] cases = {
                {"unicodeText", "unicodeCopy", "true"},
                {"trueValue", "trueValue", "true"},
                {"unicodeText", "differentText", "false"},
                {"falseValue", "trueValue", "false"},
                {"unicodeCopy", "unicodeText", "true"},
                {"trueText", "trueValue", "false"},
                {"trueValue", "trueText", "false"}
            };
            for (String[] pair : cases) {
                assertInternal(engine, first, second, "booleanEquality",
                        value -> assertEquals(Boolean.parseBoolean(pair[2]), value.asBoolean()),
                        context -> call(context, "booleanEquality",
                                context.getBindings(ProtosLanguage.ID).getMember(pair[0]),
                                context.getBindings(ProtosLanguage.ID).getMember(pair[1])));
            }
            first.enter();
            try {
                ProtosObjectValue custom = new ProtosObjectValue(ProtosObjectValue.rootObject());
                custom.createLocalSlot("==", ProtosClosureValue.externalClosure((activation, supplied) -> 913L));
                ProtosLanguageContext.current().embeddedProcessOrNull()
                        .selectedModuleContext().orElseThrow().createLocalSlot("customEquality", custom);
            } finally {
                first.leave();
            }
            assertEquals(913L, call(first, "booleanEquality",
                    first.getBindings(ProtosLanguage.ID).getMember("customEquality"),
                    first.getBindings(ProtosLanguage.ID).getMember("trueValue")).asLong());
            assertInternal(engine, first, second, "booleanEquality",
                    value -> assertTrue(value.asBoolean()),
                    context -> call(context, "booleanEquality",
                            context.getBindings(ProtosLanguage.ID).getMember("unicodeText"),
                            context.getBindings(ProtosLanguage.ID).getMember("unicodeCopy")));
        });
    }

    @Test
    void sharedStringMapKeysAndMatchingPreserveEquality() throws Exception {
        withSharedContexts((engine, first, second) -> {
            assertNoCoreSourceEntered(engine, first, second, "stringMaps",
                    value -> assertEquals(47L, value.asLong()));
            for (Context context : List.of(first, second)) {
                var bindings = context.getBindings(ProtosLanguage.ID);
                for (int round = 0; round < WARMUP; round++) {
                    assertTrue(call(context, "stringMatch", bindings.getMember("unicodeText"),
                            bindings.getMember("unicodeCopy")).asBoolean());
                    assertFalse(call(context, "stringMatch", bindings.getMember("unicodeText"),
                            bindings.getMember("differentText")).asBoolean());
                    assertEquals(31L, call(context, "stringCases", bindings.getMember("unicodeCopy")).asLong());
                    assertEquals(47L, call(context, "stringCases", bindings.getMember("differentText")).asLong());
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

    /*
     * One generic each site in both Contexts sees every indexed and association cursor class,
     * including the String, Vector and Matrix variants of the value cursor, interleaved so the
     * site turns polymorphic. Each call snapshots once, visits each position exactly once in
     * order and answers the collected callback arguments. The Environment cursor has its own
     * shared-Context evidence in the PERF026-D3 Environment each test.
     */
    @Test
    void oneSharedEachSiteVisitsIndexedAndAssociationCursorsInOrder() throws Exception {
        Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put("orderedText", "[x, y, z]");
        expected.put("orderedArray", "[3, 1, 2]");
        expected.put("orderedBytes", "[97, 122]");
        expected.put("orderedVector", "[4, 5, 6]");
        expected.put("orderedMatrix", "[7, 8, 9, 10]");
        withSharedContexts((engine, first, second) -> {
            var root = functionRoot(first, "ordered");
            assertSame(root, functionRoot(second, "ordered"));
            root.getBytecodeNode().setUncachedThreshold(0);
            for (int round = 0; round < 3; round++) {
                for (Context context : List.of(first, second)) {
                    Value bindings = context.getBindings(ProtosLanguage.ID);
                    for (Map.Entry<String, String> entry : expected.entrySet()) {
                        Value result = assertDoesNotThrow(
                                () -> call(context, "ordered", bindings.getMember(entry.getKey())),
                                entry.getKey());
                        assertEquals(entry.getValue(),
                                elements(result),
                                entry.getKey());
                    }
                    assertEquals("[2, 1]",
                            elements(call(context, "ordered", call(context, "orderedMap"))), "Map keys");
                    assertEquals("[5, 6]",
                            elements(call(context, "ordered", call(context, "orderedIdentityMap"))),
                            "IdentityMap keys");
                }
            }
            assertEquals(BytecodeTier.CACHED, root.getBytecodeNode().getTier());
        });
    }

    /*
     * The shared equality site classifies String and Boolean operands dynamically: standard
     * String equality and inequality, standard Boolean equality, and a receiver whose
     * redefined equality must be selected ordinarily, interleaved in both Contexts.
     */
    @Test
    void sharedStringAndBooleanEqualityClassifyDynamicSelections() throws Exception {
        withSharedContexts((engine, first, second) -> {
            for (int round = 0; round < 3; round++) {
                for (Context context : List.of(first, second)) {
                    Value bindings = context.getBindings(ProtosLanguage.ID);
                    assertTrue(call(context, "stringEquality",
                            bindings.getMember("textA"), bindings.getMember("textAgain")).asBoolean());
                    assertFalse(call(context, "stringEquality",
                            bindings.getMember("textA"), bindings.getMember("textB")).asBoolean());
                    assertTrue(call(context, "stringEquality",
                            bindings.getMember("trueValue"), bindings.getMember("trueValue")).asBoolean());
                    assertFalse(call(context, "stringEquality",
                            bindings.getMember("falseValue"), bindings.getMember("trueValue")).asBoolean());
                    assertFalse(call(context, "stringEquality",
                            bindings.getMember("textA"), bindings.getMember("trueValue")).asBoolean());
                    assertEquals(42L, call(context, "stringEquality",
                            bindings.getMember("redefinedEquality"), bindings.getMember("textA")).asLong(),
                            "the redefined equality is selected");
                }
            }
            assertInternal(engine, first, second, "stringEquality",
                    value -> assertTrue(value.asBoolean()),
                    context -> call(context, "stringEquality",
                            context.getBindings(ProtosLanguage.ID).getMember("textA"),
                            context.getBindings(ProtosLanguage.ID).getMember("textAgain")));
            assertInternal(engine, first, second, "stringEquality",
                    value -> assertFalse(value.asBoolean()),
                    context -> call(context, "stringEquality",
                            context.getBindings(ProtosLanguage.ID).getMember("textA"),
                            context.getBindings(ProtosLanguage.ID).getMember("textB")));
            assertInternal(engine, first, second, "stringEquality",
                    value -> assertTrue(value.asBoolean()),
                    context -> call(context, "stringEquality",
                            context.getBindings(ProtosLanguage.ID).getMember("falseValue"),
                            context.getBindings(ProtosLanguage.ID).getMember("falseValue")));
            // The warmed shared site still selects the redefined behavior in both Contexts.
            for (Context context : List.of(first, second)) {
                Value bindings = context.getBindings(ProtosLanguage.ID);
                assertEquals(42L, call(context, "stringEquality",
                        bindings.getMember("redefinedEquality"), bindings.getMember("textA")).asLong(),
                        "the redefined equality is selected after warming");
                assertTrue(call(context, "stringEquality",
                        bindings.getMember("textA"), bindings.getMember("textAgain")).asBoolean());
            }
            assertSame(functionRoot(first, "stringKeys"), functionRoot(second, "stringKeys"),
                    "stringKeys is one physical executable in both Contexts");
            assertInternal(engine, first, second, "stringKeys",
                    value -> assertEquals(112L, value.asLong()),
                    context -> call(context, "stringKeys",
                            context.getBindings(ProtosLanguage.ID).getMember("textA")));
            assertInternal(engine, first, second, "stringKeys",
                    value -> assertEquals(22L, value.asLong()),
                    context -> call(context, "stringKeys",
                            context.getBindings(ProtosLanguage.ID).getMember("textB")));
        });
    }

    private static String elements(Value array) {
        List<String> values = new ArrayList<>();
        for (long index = 0; index < array.getArraySize(); index++) {
            values.add(text(array.getArrayElement(index)));
        }
        return values.toString();
    }

    private static String text(Value element) {
        if (element.isString()) {
            return element.asString();
        }
        if (element.fitsInLong()) {
            return Long.toString(element.asLong());
        }
        return element.toString();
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

    private static final Source BUILTIN_SITES = Source.newBuilder(ProtosLanguage.ID, """
            invoke: (f, value) => { f(value) }
            send: (o, value) => { o.probe(value) }
            invokeProbe0: (value) => { invoke(probe0, value) }
            invokeProbe1: (value) => { invoke(probe1, value) }
            invokeProbe2: (value) => { invoke(probe2, value) }
            invokeProbe3: (value) => { invoke(probe3, value) }
            invokeProbe4: (value) => { invoke(probe4, value) }
            invokeProbe5: (value) => { invoke(probe5, value) }
            sendNative: (value) => { send(nativeHolder, value) }
            sendNativeError: () => {
                Error.handle(() => {
                    sendNative("x")
                    false
                }, (caught) => true)
            }
            sendRedefined: (value) => { send(redefined, value) }
            redefined: { probe: (v) => { v * 100 } }
            0
            """, "i115-builtin-sites.protos").buildLiteral();

    /* External callback state stays in each Closure; the wrapper has one code identity. */
    private static ProtosClosureValue probe(ProtosObjectValue receiver, long offset) {
        return ProtosClosureValue.externalClosure((activation, supplied) -> {
            assertSame(receiver, activation.receiver(), "native holder comes from this guest module");
            // Compact roots may supply JVM primitive integers.
            if (supplied.size() != 1
                    || !(supplied.get(0) instanceof Long || supplied.get(0) instanceof Integer)) {
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }
            return Long.valueOf(((Number) supplied.get(0)).longValue() + offset);
        });
    }

    private static void install(Context context, String slot, Object value) {
        context.enter();
        try {
            ProtosLanguageContext.current().embeddedProcessOrNull()
                    .selectedModuleContext().orElseThrow()
                    .createLocalSlot(slot, value);
        } finally {
            context.leave();
        }
    }

    private static RootCallTarget implementationTarget(Context context, String slot) {
        context.enter();
        try {
            ProtosClosureValue closure = assertInstanceOf(ProtosClosureValue.class,
                    ProtosLanguageContext.current().embeddedProcessOrNull()
                            .selectedModuleContext().orElseThrow()
                            .readLocalSlot(slot).orElseThrow());
            return ProtosLanguageContext.current().builtinCallTarget(closure);
        } finally {
            context.leave();
        }
    }

    private static void prepareBuiltinSites(Context context, int probes) {
        context.eval(BUILTIN_SITES);
        String[] selectors = {"+", "-", "*", "div", "mod", "bitXor"};
        context.enter();
        try {
            var integer = ProtosLanguageContext.current().numericFactoryPreludeForRuntime()
                    .integerPrototype();
            for (int index = 0; index < probes; index++) {
                ProtosClosureValue operation = (ProtosClosureValue)
                        integer.readLocalSlot(selectors[index]).orElseThrow();
                install(context, "probe" + index, operation.bindMethod(12L, integer));
            }
        } finally {
            context.leave();
        }
    }

    private static void warmInvoke(List<Context> contexts, int probes) {
        for (int round = 0; round < WARMUP; round++) {
            for (Context context : contexts) {
                for (int index = 0; index < probes; index++) {
                    long[] expected = {22L, 2L, 120L, 1L, 2L, 6L};
                    assertEquals(expected[index],
                            call(context, "invokeProbe" + index, 10L).asLong());
                }
            }
        }
    }

    private static void assertSingleBuiltinSite(Context context, String function, String operation) {
        List<String> names = instructions(context, function);
        assertEquals(1L, names.stream().filter(name -> name.startsWith("c." + operation)).count(),
                () -> function + " must contain one physical " + operation + " site: " + names);
    }

    private static void assertDirectBuiltinTargets(
            ProtosBytecodeRootNode site, List<RootCallTarget> direct, List<RootCallTarget> published) {
        ProtosLanguage language = site.getLanguage(ProtosLanguage.class);
        java.util.Set<ProtosBuiltinDeclaration> observed = new java.util.HashSet<>();
        java.util.Set<ProtosBuiltinDeclaration> expected = new java.util.HashSet<>();
        for (RootCallTarget target : published) {
            var root = assertInstanceOf(ProtosBuiltinCallRootNode.class, target.getRootNode());
            expected.add(root.declarationForTesting());
            assertSame(target, language.builtinCallTarget(root.declarationForTesting()),
                    "expected targets must be the Language's published targets");
        }
        java.util.Set<RootCallTarget> physical = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        for (RootCallTarget target : direct) {
            var root = assertInstanceOf(ProtosBuiltinCallRootNode.class, target.getRootNode());
            assertSame(language, root.getLanguage(ProtosLanguage.class));
            assertTrue(expected.contains(root.declarationForTesting()), direct::toString);
            RootCallTarget original = language.builtinCallTarget(root.declarationForTesting());
            assertTrue(published.contains(original), "a split target must retain a published declaration");
            if (target != original) {
                assertNotSame(original.getRootNode(), root, "splitting creates a distinct physical root");
                assertSame(((ProtosBuiltinCallRootNode) original.getRootNode()).declarationForTesting(),
                        root.declarationForTesting());
            }
            physical.add(target);
            observed.add(root.declarationForTesting());
        }
        assertEquals(expected, observed, "every concrete builtin must have a direct entry");
        assertTrue(physical.size() >= published.size(), "distinct builtins need distinct physical targets");
    }

    /*
     * Different builtin implementations reached from one physical call site in two compatible
     * Contexts: each enters its own implementation executable directly, shared by both Contexts.
     */
    @Test
    void oneSharedSiteEntersEachBuiltinImplementationsOwnTarget() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            prepareBuiltinSites(first, 2);
            prepareBuiltinSites(second, 2);
            ProtosBytecodeRootNode root = functionRoot(first, "invoke");
            assertSame(root, functionRoot(second, "invoke"));
            root.getBytecodeNode().setUncachedThreshold(0);
            assertSingleBuiltinSite(first, "invoke", "CallUnaryMethod");
            warmInvoke(List.of(first, second), 2);
            RootCallTarget zero = implementationTarget(first, "probe0");
            RootCallTarget one = implementationTarget(first, "probe1");
            assertNotSame(zero, one);
            assertSame(zero, implementationTarget(second, "probe0"));
            assertSame(one, implementationTarget(second, "probe1"));
            assertEquals(ProtosBuiltinDeclaration.INTEGER_ADD.diagnosticName(), zero.getRootNode().getName());
            assertEquals(ProtosBuiltinDeclaration.INTEGER_SUBTRACT.diagnosticName(), one.getRootNode().getName());
            List<RootCallTarget> direct = ProtosI115BDeferredCallerTest.siteTargets(root, "CallUnaryMethod");
            assertDirectBuiltinTargets(root, direct, List.of(zero, one));
            assertFalse(ProtosI115BDeferredCallerTest.hasIndirectEntry(root, "CallUnaryMethod"));
        }
    }

    /* Single-context mode: the same site still enters each implementation's own target. */
    @Test
    void singleContextSiteEntersEachBuiltinImplementationsOwnTarget() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE).build()) {
            prepareBuiltinSites(context, 2);
            ProtosBytecodeRootNode root = functionRoot(context, "invoke");
            root.getBytecodeNode().setUncachedThreshold(0);
            assertSingleBuiltinSite(context, "invoke", "CallUnaryMethod");
            warmInvoke(List.of(context), 2);
            RootCallTarget zero = implementationTarget(context, "probe0");
            RootCallTarget one = implementationTarget(context, "probe1");
            assertNotSame(zero, one);
            List<RootCallTarget> direct = ProtosI115BDeferredCallerTest.siteTargets(root);
            assertDirectBuiltinTargets(root, direct, List.of(zero, one));
        }
    }

    /* More implementations than the PIC admits: the megamorphic entry keeps every result exact. */
    @Test
    void megamorphicBuiltinSiteKeepsEveryImplementationExact() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            int probes = 6;
            prepareBuiltinSites(first, probes);
            prepareBuiltinSites(second, probes);
            ProtosBytecodeRootNode root = functionRoot(first, "invoke");
            root.getBytecodeNode().setUncachedThreshold(0);
            assertSame(root, functionRoot(second, "invoke"));
            assertSingleBuiltinSite(first, "invoke", "CallUnaryMethod");
            warmInvoke(List.of(first, second), probes);
            assertTrue(ProtosI115BDeferredCallerTest.hasIndirectEntry(root, "CallUnaryMethod"),
                    "more implementations than the PIC limit reach the megamorphic entry");
            java.util.Set<RootCallTarget> distinct = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<>());
            for (int index = 0; index < probes; index++) {
                RootCallTarget published = implementationTarget(first, "probe" + index);
                assertSame(published, implementationTarget(second, "probe" + index));
                distinct.add(published);
            }
            assertEquals(probes, distinct.size());
            warmInvoke(List.of(second, first), probes);
        }
    }

    /*
     * One method site sends to a native implementation and to a redefined source behavior: the
     * redefinition is selected and executed as an ordinary message; ordinary Errors of the native
     * implementation propagate and leave the site usable.
     */
    @Test
    void sharedMethodSiteKeepsRedefinitionsAndErrorsSemantic() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            for (Context context : List.of(first, second)) {
                prepareBuiltinSites(context, 1);
                ProtosObjectValue holder = new ProtosObjectValue(ProtosObjectValue.rootObject());
                context.enter();
                try {
                    holder.createLocalSlot("probe", probe(holder, 1));
                } finally {
                    context.leave();
                }
                install(context, "nativeHolder", holder);
            }
            assertSame(functionRoot(first, "send"), functionRoot(second, "send"));
            assertSingleBuiltinSite(first, "send", "CallBinaryMethod");
            functionRoot(first, "send").getBytecodeNode().setUncachedThreshold(0);
            for (int round = 0; round < WARMUP; round++) {
                for (Context context : List.of(first, second)) {
                    assertEquals(8L, call(context, "sendNative", 7L).asLong());
                    assertEquals(700L, call(context, "sendRedefined", 7L).asLong());
                }
            }
            assertTrue(call(first, "sendNativeError").asBoolean(),
                    "the native Error is caught within the guest Process");
            assertEquals(8L, call(first, "sendNative", 7L).asLong());
            assertEquals(8L, call(second, "sendNative", 7L).asLong());
        }
    }

    /*
     * One physical lowered root runs in two compatible Contexts of one Engine with two
     * different external suspension-capable callbacks bound at its single call site: without a
     * Task each uses its ordinary entry; with a Task each suspends to a native leaf and resumes
     * once without replay. The site directly enters their shared wrapper target.
     */
    @Test
    void sharedSiteSuspendsAndResumesIndependentExternalCallbacks() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.initialize(ProtosLanguage.ID);
            second.initialize(ProtosLanguage.ID);
            ProtosBytecodeRootNode site;
            first.enter();
            try {
                site = ProtosPerf006B3CSuspensionCapableNativeLeafTest.lowerRoot(
                        ProtosLanguageContext.current().languageForRuntime(),
                        // A final call is terminal; keep the composed chain.
                        "result: leaf()\nresult",
                        "i115-shared-suspension.protos");
            } finally {
                first.leave();
            }
            site.getBytecodeNode().setUncachedThreshold(0);
            List<RootCallTarget> implementations = new ArrayList<>();
            for (int round = 0; round < 3; round++) {
                for (Context context : List.of(first, second)) {
                    for (boolean measure : new boolean[] {true, false}) {
                        context.enter();
                        try {
                            ProtosObjectValue ordinary = new ProtosObjectValue(ProtosObjectValue.rootObject());
                            ProtosObjectValue completed = new ProtosObjectValue(ProtosObjectValue.rootObject());
                            var dependency = new ProtosPerf006B3CSuspensionCapableNativeLeafTest.Dependency();
                            java.util.concurrent.atomic.AtomicInteger capability =
                                    new java.util.concurrent.atomic.AtomicInteger();
                            java.util.concurrent.atomic.AtomicInteger resumes =
                                    new java.util.concurrent.atomic.AtomicInteger();
                            ProtosClosureValue leaf = measure
                                    ? ProtosPerf006B3CSuspensionCapableNativeLeafTest.measureLeaf(
                                            ordinary, dependency, completed, capability, resumes)
                                    : ProtosPerf006B3CSuspensionCapableNativeLeafTest.labelLeaf(
                                            ordinary, dependency, completed, capability, resumes);
                            RootCallTarget target =
                                    ProtosLanguageContext.current().builtinCallTarget(leaf);
                            if (!implementations.contains(target)) {
                                implementations.add(target);
                            }

                            var plain = ProtosPerf006B3CSuspensionCapableNativeLeafTest.moduleActivation();
                            plain.context().createLocalSlot("leaf", leaf);
                            assertSame(ordinary, site.getCallTarget().call(plain));
                            assertEquals(0, capability.get());

                            var tasked = ProtosPerf006B3CSuspensionCapableNativeLeafTest.moduleActivation();
                            ProtosPerf006B3CSuspensionCapableNativeLeafTest.attachTaskIdentity(tasked);
                            tasked.context().createLocalSlot("leaf", leaf);
                            com.oracle.truffle.api.bytecode.ContinuationResult continuation =
                                    assertInstanceOf(
                                            com.oracle.truffle.api.bytecode.ContinuationResult.class,
                                            site.getCallTarget().call(tasked));
                            ProtosNativeSuspension yielded = assertInstanceOf(
                                    ProtosNativeSuspension.class,
                                    ProtosPerf006B3CSuspensionCapableNativeLeafTest
                                            .terminalContinuationResult(continuation));
                            assertSame(dependency, yielded.dependency());
                            assertEquals(1, capability.get());
                            assertSame(completed, continuation.continueWith(
                                    com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE));
                            assertEquals(1, capability.get(), "resume must not replay the leaf");
                            assertEquals(1, resumes.get());
                        } finally {
                            context.leave();
                        }
                    }
                }
            }
            // Both callbacks share wrapper code; their state and resumptions remain independent.
            assertEquals(1, implementations.size());
            assertEquals(ProtosBuiltinDeclaration.EXTERNAL_SUSPENSION_CAPABLE_CALLABLE.diagnosticName(),
                    implementations.get(0).getRootNode().getName());
            List<RootCallTarget> direct = ProtosI115BDeferredCallerTest.siteTargets(site, "Call");
            assertTrue(direct.containsAll(implementations), direct::toString);
            assertTrue(direct.stream().allMatch(implementations::contains), direct::toString);
        }
    }
}
