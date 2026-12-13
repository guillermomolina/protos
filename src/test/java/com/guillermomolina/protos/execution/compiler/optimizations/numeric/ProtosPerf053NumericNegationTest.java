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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.SourceElement;
import com.oracle.truffle.api.debug.SuspensionFilter;
import com.oracle.truffle.api.source.SourceSection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Instrument;
import org.junit.jupiter.api.Test;

/**
 * PERF053: prefix minus and the explicit zero-argument {@code negated}
 * message lower to the {@code NumberNegative} operation. While the certified
 * source-backed Integer or Float negation is the selected behavior, and its
 * own arithmetic selections are standard, the operation computes the exact
 * result without entering that method's root; every other selection is
 * invoked as the ordinary send.
 */
final class ProtosPerf053NumericNegationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path OUTPUT = Path.of("target", "perf053-numeric-negation");
    private static final String OPERATION = "c.NumberNegative";
    private static final String INTEGER_NEGATED_BODY = "0 - this";
    private static final String FLOAT_NEGATED_BODY = "(0.0 - 1.0) * this";

    private static final String SOURCE = """
            prefix: (x) => { -x }
            message: (x) => { x.negated() }
            literal: () => { -5 }
            literalFloat: () => { -2.5 }
            negativeZeroLiteral: () => { -0.0 }
            positiveZeroFromNegative: () => {
                z: 0.0 / (0.0 - 1.0)
                -z
            }
            nested: (a, b) => { -(a * b) + -a }
            assigned: (x) => {
                r: 0
                r = -x
                r
            }
            discarded: (x) => { -x; 0 }
            initialized: (x) => {
                r: -x
                r + 1
            }
            capturedCell: (x) => {
                r: 0
                read: () => { r }
                r = -x
                read()
            }
            capturedOperand: (x) => {
                v: x
                f: () => { -v }
                f()
            }
            defaulted: (x, y: -x) => { y }
            signals: (body) => {
                caught: false
                Error.handle(body, (error) => {
                    caught = true
                    error
                })
                caught
            }
            runIntegers: () => {
                ok: (prefix(5) == -5) && (prefix(-5) == 5) && (prefix(0) == 0)
                ok = ok && (message(7) == -7) && (message(-7) == 7) && (message(0) === 0)
                ok = ok && (literal() == 0 - 5) && (prefix(9223372036854775807) == -9223372036854775807)
                ok = ok && (prefix(-9223372036854775807 - 1) == 9223372036854775808)
                ok = ok && BigInteger.recognizes(prefix(-9223372036854775807 - 1))
                ok = ok && SmallInteger.recognizes(prefix(9223372036854775808))
                ok = ok && (prefix(9223372036854775808) == -9223372036854775807 - 1)
                ok = ok && (prefix(18446744073709551616) == 0 - 18446744073709551616)
                ok = ok && (prefix(0 - 18446744073709551616) == 18446744073709551616)
                ok = ok && (message(18446744073709551616) == 0 - 18446744073709551616)
                ok = ok && (nested(3, 4) == -15) && (assigned(6) == -6) && (discarded(6) == 0)
                ok = ok && (initialized(6) == -5) && (capturedCell(8) == -8)
                ok = ok && (capturedOperand(9) == -9) && (defaulted(4) == -4)
                ok && (defaulted(4, 1) == 1)
            }
            runFloats: () => {
                negativeZero: 0.0 / (0.0 - 1.0)
                infinity: 1.0 / 0.0
                nan: 0.0 / 0.0
                tiny: 4.9e-324
                ok: (prefix(2.5) == literalFloat()) && (message(-2.5) == 2.5)
                ok = ok && (prefix(0.0) === negativeZero) && (message(negativeZero) === 0.0)
                ok = ok && !(prefix(0.0) === 0.0)
                ok = ok && (prefix(tiny) === (0.0 - tiny)) && (prefix(0.0 - tiny) === tiny)
                ok = ok && (prefix(infinity) == (0.0 - infinity)) && (prefix(0.0 - infinity) == infinity)
                ok = ok && (prefix(nan) === nan) && !(prefix(nan) == prefix(nan))
                ok && (nested(1.5, 2.0) == -4.5)
            }
            runSameSite: () => {
                ok: true
                i: 0
                while(i < 40) {
                    ok = ok && (prefix(i) == 0 - i) && (prefix(i + 0.5) == 0.0 - (i + 0.5))
                    ok = ok && (prefix(18446744073709551616 + i) == 0 - (18446744073709551616 + i))
                    ok = ok && (prefix(i * 2) == 0 - (i * 2))
                    i = i + 1
                }
                ok
            }
            runCustom: () => {
                count: 0
                box: {
                    negated: () => {
                        count = count + 1
                        "box"
                    }
                }
                ok: (prefix(box) == "box") && (message(box) == "box") && (prefix(3) == -3)
                box.negated = () => { "changed" }
                ok = ok && (prefix(box) == "changed") && (count == 2)
                child: Integer { negated: () => { "child" } }
                ok = ok && (prefix(child) == "child") && (prefix(3) == -3)
                fraction: 1 / 2
                ok = ok && (prefix(fraction) == 0 - fraction)
                ok = ok && signals(() => prefix("text")) && signals(() => prefix(true))
                failing: { negated: () => { Error().signal() } }
                ok && signals(() => prefix(failing)) && (prefix(4) == -4)
            }
            runOnce: () => {
                evaluations: 0
                operand: () => {
                    evaluations = evaluations + 1
                    6
                }
                r: -(operand())
                (r == -6) && (evaluations == 1)
            }
            standardOnly: () => {
                (prefix(5) == -5) && (message(2.5) == -2.5) && (literal() == -5)
            }
            inheritedSelection: () => {
                child: Integer { }
                signals(() => prefix(child))
            }
            """;

    private static final Map<String, Long> OPERATIONS_PER_ROOT = Map.ofEntries(
            Map.entry("prefix", 1L), Map.entry("message", 1L),
            Map.entry("literal", 1L), Map.entry("literalFloat", 1L),
            Map.entry("negativeZeroLiteral", 1L), Map.entry("positiveZeroFromNegative", 1L),
            Map.entry("nested", 2L), Map.entry("assigned", 1L),
            Map.entry("discarded", 1L), Map.entry("initialized", 1L));

    @Test
    void prefixAndMessageSyntaxEmitTheDirectOperation() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            for (Map.Entry<String, Long> entry : OPERATIONS_PER_ROOT.entrySet()) {
                List<String> instructions = names(rootOf(session, entry.getKey()));
                assertEquals(entry.getValue(), count(instructions, OPERATION),
                        entry.getKey() + ": " + instructions);
                assertEquals(0L, count(instructions, "c.GetMethod"),
                        entry.getKey() + " keeps a method selection: " + instructions);
                assertEquals(0L, count(instructions, "c.CallNilaryMethod"),
                        entry.getKey() + " keeps a nilary call: " + instructions);
            }
        }
    }

    /* The captured destination keeps its ordinary call of read, not a negation dispatch. */
    @Test
    void capturedCellDestinationUsesTheDirectOperation() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            List<String> instructions = names(rootOf(session, "capturedCell"));
            assertEquals(1L, count(instructions, OPERATION), instructions.toString());
            assertEquals(0L, count(instructions, "c.GetMethod"), instructions.toString());
        }
    }

    @Test
    void negationComputesExactResultsAtEveryDestination() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            for (String function : List.of(
                    "runIntegers", "runFloats", "runSameSite", "runCustom", "runOnce")) {
                // Repeated execution keeps each site's specialized state.
                for (int round = 0; round < 3; round++) {
                    assertTrue(session.prepareTopLevel(function).executable().execute()
                            .asBoolean(), function + " round " + round);
                }
            }
        }
    }

    @Test
    void floatZeroResultsKeepTheirSign() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            for (int round = 0; round < 3; round++) {
                assertEquals(-2.5d, session.prepareTopLevel("literalFloat").executable()
                        .execute().asDouble());
                assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(
                        session.prepareTopLevel("negativeZeroLiteral").executable()
                                .execute().asDouble()));
                assertEquals(Double.doubleToRawLongBits(0.0d), Double.doubleToRawLongBits(
                        session.prepareTopLevel("positiveZeroFromNegative").executable()
                                .execute().asDouble()));
            }
        }
    }

    /*
     * A stepping debugger observes every statement executed, internal Core
     * sources included. The admitted standard negations never execute the
     * body of the source-backed Integer or Float negated method; a receiver
     * that is not a standard Integer still selects and enters that method,
     * which proves the observation reaches it.
     */
    @Test
    void standardNegationNeverEntersTheSourceBackedMethodRoot() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            // Warm every site so the observation covers specialized execution.
            for (int round = 0; round < 3; round++) {
                session.prepareTopLevel("standardOnly").executable().execute();
            }
            List<String> standard = steppedStatements(session, "standardOnly");
            assertTrue(standard.stream().noneMatch(text -> text.contains(INTEGER_NEGATED_BODY)
                            || text.contains(FLOAT_NEGATED_BODY)),
                    standard.toString());

            List<String> inherited = steppedStatements(session, "inheritedSelection");
            assertTrue(inherited.stream().anyMatch(text -> text.contains(INTEGER_NEGATED_BODY)),
                    "the observation must reach the source-backed method: " + inherited);
        }
    }

    @Test
    void certifiedNegationAdmissionFollowsTheActualSelection() throws Exception {
        ProtosPrelude core = new ProtosCoreBootstrap().bootstrap(CORE);
        var integerSelection = ProtosNumericSelectionNode.selectNumeric(
                core.smallIntegerPrototype(), "negated");
        var floatSelection = ProtosNumericSelectionNode.selectNumeric(
                core.floatPrototype(), "negated");

        assertTrue(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(core,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), false));
        assertTrue(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(core,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), true));
        assertTrue(core.isStandardIntegerNegatedForRuntime(integerSelection.read()));
        assertTrue(core.isStandardFloatNegatedForRuntime(floatSelection.read()));
        assertTrue(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                5L, integerSelection, core));
        assertTrue(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                2.5d, floatSelection, core));
        // The certified method of one family never certifies the other.
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                2.5d, integerSelection, core));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                5L, floatSelection, core));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                "text", integerSelection, core));

        // A synthetic Prelude certifies no source-backed method.
        ProtosPrelude synthetic = new ProtosPrelude(core.bindings(), core.contextPrototype());
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(synthetic,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), false));
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(synthetic,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), true));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                5L, integerSelection, synthetic));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                2.5d, floatSelection, synthetic));
        assertEquals(-5L, ProtosTestExecutionSupport.evaluate(
                "-5", synthetic.newModuleActivation()));
        assertEquals(-2.5d, ProtosTestExecutionSupport.evaluate(
                "-2.5", synthetic.newModuleActivation()));

        // A Prelude certifying only Integer negation keeps Float on the selected method.
        ProtosPrelude integerOnly = prelude(core, "SmallInteger",
                core.smallIntegerPrototype(), false);
        assertTrue(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(integerOnly,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), false));
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(integerOnly,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), true));
        assertTrue(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                5L, integerSelection, integerOnly));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                2.5d, floatSelection, integerOnly));
    }

    @Test
    void changedArithmeticSelectionDisablesTheDirectNegation() throws Exception {
        ProtosPrelude core = new ProtosCoreBootstrap().bootstrap(CORE);

        ProtosObjectValue integer = new ProtosObjectValue(core.smallIntegerPrototype());
        integer.createLocalSlot("-", ProtosClosureValue.externalClosure(
                (activation, supplied) -> 91L));
        integer.freeze();
        ProtosPrelude customInteger = prelude(core, "SmallInteger", integer, true);
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(customInteger,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), false));
        var integerSelection = ProtosNumericSelectionNode.selectNumeric(integer, "negated");
        assertTrue(customInteger.isStandardIntegerNegatedForRuntime(integerSelection.read()));
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                5L, integerSelection, customInteger));

        for (String selector : List.of("-", "*")) {
            ProtosObjectValue floating = new ProtosObjectValue(core.floatPrototype());
            floating.createLocalSlot(selector, ProtosClosureValue.externalClosure(
                    (activation, supplied) -> 91.0d));
            floating.freeze();
            ProtosPrelude customFloat = prelude(core, "Float", floating, true);
            assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(customFloat,
                    ProtosNumericSelectionNode.primitiveOperatorBit("negated"), true));
            var floatSelection = ProtosNumericSelectionNode.selectNumeric(floating, "negated");
            assertTrue(customFloat.isStandardFloatNegatedForRuntime(floatSelection.read()));
            assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(
                    2.5d, floatSelection, customFloat),
                    "the source-backed negation must not elide custom " + selector);
        }
    }

    @Test
    void reducedPreludesLeaveUnprovableFamiliesUncertified() throws Exception {
        ProtosPrelude core = new ProtosCoreBootstrap().bootstrap(CORE);
        for (String missing : List.of("Number", "Integer", "SmallInteger", "Float")) {
            ProtosObjectValue bindings = new ProtosObjectValue(core.contextPrototype());
            core.bindings().localSlotsSnapshot().forEach((name, value) -> {
                if (!name.equals(missing)) {
                    bindings.createLocalSlot(name, value);
                }
            });
            bindings.freeze();
            ProtosPrelude reduced = new ProtosPrelude(bindings, core.contextPrototype());
            if (!missing.equals("Float")) {
                assertEquals(0L, reduced.frozenSmallIntegerOperatorsForRuntime(), missing);
            }
            if (missing.equals("Number") || missing.equals("Float")) {
                assertEquals(0L, reduced.frozenFloatOperatorsForRuntime(), missing);
            }
        }
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(null, 1L, false));
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(core, 0L, true));
        assertEquals(0L, ProtosNumericSelectionNode.primitiveOperatorBit(null));
        assertEquals(0L, ProtosNumericSelectionNode.primitiveOperatorBit("unknown"));
    }

    @Test
    void frozenFloatFlagsFollowEverySelectedOperator() throws Exception {
        ProtosPrelude core = new ProtosCoreBootstrap().bootstrap(CORE);
        for (String selector : List.of("+", "-", "*", "/", "<", "<=", ">", ">=", "==", "negated")) {
            long bit = ProtosNumericSelectionNode.primitiveOperatorBit(selector);
            assertTrue(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(core, bit, true), selector);
            AtomicInteger calls = new AtomicInteger();
            ProtosObjectValue floating = new ProtosObjectValue(core.floatPrototype());
            boolean comparison = List.of("<", "<=", ">", ">=", "==").contains(selector);
            Object expected = comparison ? (Object) true : (Object) 91.0d;
            floating.createLocalSlot(selector, ProtosClosureValue.externalClosure((activation, supplied) -> {
                calls.incrementAndGet();
                return expected;
            }));
            floating.freeze();
            ProtosPrelude custom = prelude(core, "Float", floating, true);
            assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(custom, bit, true), selector);
            String expression = selector.equals("negated") ? "x.negated()" : "x " + selector + " 0.5";
            assertEquals(expected, ProtosTestExecutionSupport.evaluate(
                    "x: 2.5\n" + expression, custom.newModuleActivation()), selector);
            assertEquals(1, calls.get(), selector);
        }
    }

    @Test
    void changedNegatedSelectionIsInvoked() throws Exception {
        ProtosPrelude core = new ProtosCoreBootstrap().bootstrap(CORE);
        AtomicInteger calls = new AtomicInteger();
        ProtosObjectValue integer = new ProtosObjectValue(core.smallIntegerPrototype());
        integer.createLocalSlot("negated", ProtosClosureValue.externalClosure(
                (activation, supplied) -> {
                    calls.incrementAndGet();
                    return 91L;
                }));
        integer.freeze();
        ProtosPrelude custom = prelude(core, "SmallInteger", integer, true);
        assertFalse(ProtosNumericSelectionNode.hasFrozenPrimitiveOperator(custom,
                ProtosNumericSelectionNode.primitiveOperatorBit("negated"), false));
        var selection = ProtosNumericSelectionNode.selectNumeric(integer, "negated");
        assertFalse(ProtosNumericSelectionNode.frozenSourceBackedNegated(5L, selection, custom));

        assertEquals(91L, ProtosTestExecutionSupport.evaluate(
                "x: 5\n-x", custom.newModuleActivation()));
        assertEquals(91L, ProtosTestExecutionSupport.evaluate(
                "x: 5\nx.negated()", custom.newModuleActivation()));
        assertEquals(2, calls.get());
        // The standard Prelude is unaffected by another Prelude's selection.
        assertEquals(-5L, ProtosTestExecutionSupport.evaluate(
                "x: 5\n-x", core.newModuleActivation()));
        assertEquals(2, calls.get());
    }

    @Test
    void independentSessionsKeepTheirOwnSelections() throws Exception {
        try (ProtosStandaloneHostedSession first = open();
                ProtosStandaloneHostedSession second = open()) {
            for (int round = 0; round < 3; round++) {
                assertTrue(first.prepareTopLevel("runCustom").executable().execute().asBoolean());
                assertTrue(second.prepareTopLevel("runIntegers").executable().execute()
                        .asBoolean());
                assertTrue(second.prepareTopLevel("runFloats").executable().execute().asBoolean());
                assertTrue(first.prepareTopLevel("runIntegers").executable().execute().asBoolean());
            }
        }
    }

    /* A selected behavior that suspends resumes exactly once, without re-evaluation. */
    @Test
    void suspendingSelectedNegationInNonTerminalPosition() throws Exception {
        ProtosI115NumericOverloadContinuationTest.Harness h =
                new ProtosI115NumericOverloadContinuationTest.Harness();
        ProtosFutureValue result = h.task(SUSPENDING_BOX + """
                nonTerminal: (b) => {
                    r: -b
                    log.after = log.after + 1
                    (r * 2) + -3
                }
                (() => nonTerminal(box)).future()
                """);
        h.idle();
        assertEquals(ProtosFutureValue.State.PENDING, result.state());
        h.assertLog(1, 0);
        h.open(h.gate, 5L);
        // r = 5 + 1 = 6; 6 * 2 + -3 = 9.
        ProtosI115NumericOverloadContinuationTest.assertResolved(result, "9");
        h.assertLog(1, 1);
    }

    @Test
    void suspendingSelectedNegationInTerminalPosition() throws Exception {
        ProtosI115NumericOverloadContinuationTest.Harness h =
                new ProtosI115NumericOverloadContinuationTest.Harness();
        ProtosFutureValue result = h.task(SUSPENDING_BOX + """
                terminal: (b) => { -b }
                (() => {
                    before: terminal(8)
                    r: terminal(box)
                    after: terminal(3.5)
                    (before == -8) && (r == 6) && (after == -3.5)
                }).future()
                """);
        h.idle();
        assertEquals(ProtosFutureValue.State.PENDING, result.state());
        h.assertLog(1, 0);
        h.open(h.gate, 5L);
        assertEquals(ProtosFutureValue.State.RESOLVED, result.state());
        assertEquals(Boolean.TRUE, result.resolvedValue().orElseThrow());
        h.assertLog(1, 0);
    }

    private static final String SUSPENDING_BOX = """
            log: {
                calls: 0
                after: 0
            }
            box: {
                negated: () => {
                    log.calls = log.calls + 1
                    gate.value() + 1
                }
            }
            """;

    /*
     * Retain the real bootstrap certificates while replacing one numeric
     * prototype binding; the Float certificate is supplied only when asked.
     */
    private static ProtosPrelude prelude(
            ProtosPrelude core, String binding, ProtosObjectValue prototype,
            boolean certifyFloat) {
        ProtosObjectValue bindings = new ProtosObjectValue(core.contextPrototype());
        core.bindings().localSlotsSnapshot().forEach((name, value) ->
                bindings.createLocalSlot(name, name.equals(binding) ? prototype : value));
        bindings.freeze();
        ProtosObjectValue any = (ProtosObjectValue) core.bindings().readLocalSlot("Any")
                .orElseThrow();
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        return new ProtosPrelude(bindings, core.contextPrototype(),
                null, null, null, null, null, null, Map.of(), List.of(), Map.of(),
                null, null, null, null, null,
                any, (ProtosClosureValue) any.readLocalSlot("match").orElseThrow(),
                (ProtosClosureValue) root.readLocalSlot("match").orElseThrow(),
                (ProtosClosureValue) root.readLocalSlot("==").orElseThrow(),
                (ProtosClosureValue) core.integerPrototype().readLocalSlot("negated")
                        .orElseThrow(),
                (ProtosClosureValue) core.integerPrototype().readLocalSlot("%").orElseThrow(),
                null,
                certifyFloat
                        ? (ProtosClosureValue) core.floatPrototype().readLocalSlot("negated")
                                .orElseThrow()
                        : null);
    }

    /* The source text of every statement a stepping debugger suspends at. */
    private static List<String> steppedStatements(
            ProtosStandaloneHostedSession session, String function) throws Exception {
        Instrument instrument =
                session.runtimeHostForTesting().engineForTesting().getInstruments().get("debugger");
        assertNotNull(instrument);
        Debugger debugger = instrument.lookup(Debugger.class);
        assertNotNull(debugger);
        List<String> statements = new ArrayList<>();
        try (DebuggerSession debug = debugger.startSession(event -> {
            SourceSection section = event.getSourceSection();
            if (section != null && section.isAvailable()) {
                statements.add(section.getCharacters().toString());
            }
            event.prepareStepInto(1);
        }, SourceElement.STATEMENT)) {
            debug.setSteppingFilter(SuspensionFilter.newBuilder().includeInternal(true).build());
            debug.suspendNextExecution();
            session.prepareTopLevel(function).executable().execute();
        }
        return statements;
    }

    private static long count(List<String> instructions, String prefix) {
        return instructions.stream().filter(name -> name.startsWith(prefix)).count();
    }

    private static ProtosBytecodeRootNode rootOf(
            ProtosStandaloneHostedSession session, String function) throws Exception {
        return (ProtosBytecodeRootNode) session.prepareTopLevel(function)
                .hostExecutableForTesting().target.getRootNode();
    }

    private static List<String> names(ProtosBytecodeRootNode root) {
        return root.getBytecodeNode().getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of).toList();
    }

    private static ProtosStandaloneHostedSession open() throws Exception {
        Files.createDirectories(OUTPUT);
        Path file = OUTPUT.resolve("numeric-negation.protos");
        Files.writeString(file, SOURCE, StandardCharsets.UTF_8);
        ProtosStandaloneHostedSession session = ProtosStandaloneHostedSession.open(CORE, file);
        if (session.initialOutcome().state() != ProtosExecutionOutcome.State.COMPLETED) {
            session.close();
            throw new AssertionError("Module initialization failed");
        }
        return session;
    }
}
