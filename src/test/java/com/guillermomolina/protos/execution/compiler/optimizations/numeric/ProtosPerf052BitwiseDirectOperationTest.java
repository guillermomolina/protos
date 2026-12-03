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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosFutureValue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * PERF052: the standard binary Integer bitwise and shift messages, in operator
 * and explicit message syntax, lower to the shared {@code IntegerBitwise}
 * operation, which computes admitted signed-64 operands directly, completes
 * every other standard operand pair exactly, and invokes any other selected
 * behavior through the existing numeric overload and continuation machinery.
 */
final class ProtosPerf052BitwiseDirectOperationTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path OUTPUT = Path.of("target", "perf052-bitwise-direct-operation");
    private static final String OPERATION = "c.IntegerBitwise";
    private static final List<String> EXTERNAL_SELECTION_AND_DISPATCH = List.of(
            "c.IsStandardNumericSelection",
            "c.TryPrimitiveNumeric",
            "c.IsPrimitiveNumericSendMiss",
            "c.MaterializePrimitiveNumericCarrier",
            "c.GetMethod",
            "c.CallUnaryMethod",
            "c.CallBinaryMethod");
    private static final String SOURCE = """
            opAnd: (x, y) => { x & y }
            opOr: (x, y) => { x | y }
            opXor: (x, y) => { x ~ y }
            opLeft: (x, y) => { x << y }
            opRight: (x, y) => { x >> y }
            sendAnd: (x, y) => { x.bitAnd(y) }
            sendOr: (x, y) => { x.bitOr(y) }
            sendXor: (x, y) => { x.bitXor(y) }
            sendLeft: (x, y) => { x.shiftLeft(y) }
            sendRight: (x, y) => { x.shiftRight(y) }
            nested: (x, m) => { ((x >> 7) | ((x << 25) & m)) ~ (x >> 3) }
            nonTerminal: (x, y) => {
                r: x & y
                r + 1
            }
            discarded: (x, y) => { x | y; 0 }
            scalarLocal: (x, y) => {
                r: 0
                r = x ~ y
                r
            }
            capturedCell: (x, y) => {
                r: 0
                read: () => { r }
                r = x << y
                read()
            }
            signals: (body) => {
                caught: false
                Error.handle(body, (error) => {
                    caught = true
                    error
                })
                caught
            }
            runValues: () => {
                ok: (opAnd(12, 10) == 8) && (opOr(12, 10) == 14) && (opXor(12, 10) == 6)
                ok = ok && (opLeft(3, 4) == 48) && (opRight(-8, 1) == -4)
                ok = ok && (sendAnd(-12, 10) == 0) && (sendOr(-12, 10) == -2)
                ok = ok && (sendXor(-12, 10) == -2) && (sendLeft(-1, 63) == -9223372036854775808)
                ok = ok && (sendRight(-9223372036854775808, 63) == -1)
                ok = ok && (nested(1779033703, 4294967295) == 1779033703.shiftRight(7)
                        .bitOr(1779033703.shiftLeft(25).bitAnd(4294967295))
                        .bitXor(1779033703.shiftRight(3)))
                ok = ok && (nonTerminal(12, 10) == 9) && (discarded(12, 10) == 0)
                ok = ok && (scalarLocal(12, 10) == 6) && (capturedCell(3, 2) == 12)
                ok && (capturedCell(1, 64) == 18446744073709551616)
            }
            runExact: () => {
                big: 18446744073709551616
                ok: BigInteger.recognizes(opLeft(1, 63)) && (opLeft(1, 64) == big)
                ok = ok && SmallInteger.recognizes(opLeft(-1, 63))
                ok = ok && (opLeft(0, 100000000000000000000) == 0)
                ok = ok && (opRight(5, 64) == 0) && (opRight(-5, 64) == -1)
                ok = ok && (opRight(-5, 100000000000000000000) == -1)
                ok = ok && (opRight(big, 64) == 1) && (opAnd(big + 7, 255) == 7)
                ok = ok && (opOr(big, 1) == big + 1) && (opXor(big, big) == 0)
                ok && SmallInteger.recognizes(opAnd(big, 1))
            }
            runInvalid: () => {
                ok: signals(() => opLeft(1, -1)) && signals(() => opLeft(0, -1))
                ok = ok && signals(() => opRight(1, -1)) && signals(() => opAnd(1, 1.5))
                ok = ok && signals(() => opOr(1, true)) && signals(() => opXor(1, "1"))
                ok = ok && signals(() => opAnd(1.5, 1)) && signals(() => sendLeft(1, 1 / 2))
                ok && signals(() => nonTerminal(1, null))
            }
            runSameSite: () => {
                ok: true
                i: 0
                while(i < 40) {
                    ok = ok && (opLeft(i, 3) == i * 8)
                    ok = ok && (opLeft(i + 1, 64) == (i + 1) * 18446744073709551616)
                    ok = ok && (opLeft(i, 2) == i * 4)
                    ok = ok && (opAnd(i, 7) == i.mod(8))
                    ok = ok && (opAnd(18446744073709551616 + i, 255) == i)
                    ok = ok && (opAnd(i, 3) == i.mod(4))
                    i = i + 1
                }
                ok
            }
            runUserDefined: () => {
                box: {
                    bitAnd: (other) => { other + 100 }
                    shiftLeft: (count) => { count + 300 }
                }
                ok: (opAnd(box, 1) == 101) && (opAnd(12, 10) == 8)
                ok = ok && (opLeft(box, -1) == 299) && (opLeft(1, 4) == 16)
                box.bitAnd = (other) => { other + 200 }
                ok = ok && (opAnd(box, 1) == 201) && (opAnd(12, 10) == 8)
                child: Integer { bitXor: (other) => { "child" } }
                ok && (opXor(child, 1) == "child") && (opXor(12, 10) == 6)
            }
            """;

    private static final Map<String, Long> OPERATIONS_PER_ROOT = Map.ofEntries(
            Map.entry("opAnd", 1L), Map.entry("opOr", 1L), Map.entry("opXor", 1L),
            Map.entry("opLeft", 1L), Map.entry("opRight", 1L),
            Map.entry("sendAnd", 1L), Map.entry("sendOr", 1L), Map.entry("sendXor", 1L),
            Map.entry("sendLeft", 1L), Map.entry("sendRight", 1L),
            Map.entry("nested", 6L), Map.entry("nonTerminal", 1L),
            Map.entry("discarded", 1L), Map.entry("scalarLocal", 1L));

    @Test
    void operatorAndMessageSyntaxEmitOneDirectOperationPerOccurrence() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            for (Map.Entry<String, Long> entry : OPERATIONS_PER_ROOT.entrySet()) {
                List<String> instructions = names(rootOf(session, entry.getKey()));
                assertEquals(entry.getValue(), count(instructions, OPERATION),
                        entry.getKey() + ": " + instructions);
                for (String absent : EXTERNAL_SELECTION_AND_DISPATCH) {
                    assertTrue(instructions.stream().noneMatch(name -> name.startsWith(absent)),
                            entry.getKey() + " keeps " + absent + ": " + instructions);
                }
            }
        }
    }

    @Test
    void capturedCellDestinationUsesTheDirectOperation() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            List<String> instructions = names(rootOf(session, "capturedCell"));
            assertEquals(1L, count(instructions, OPERATION), instructions.toString());
            assertTrue(instructions.stream().noneMatch(name ->
                            name.startsWith("c.CallBinaryMethod")
                                    || name.startsWith("c.IsStandardNumericSelection")
                                    || name.startsWith("c.TryPrimitiveNumeric")),
                    instructions.toString());
        }
    }

    @Test
    void directOperationsComputeExactResultsAtEveryDestination() throws Exception {
        try (ProtosStandaloneHostedSession session = open()) {
            for (String function : List.of("runValues", "runExact", "runInvalid",
                    "runSameSite", "runUserDefined")) {
                // Repeated execution keeps each site's specialized state.
                for (int round = 0; round < 3; round++) {
                    assertTrue(session.prepareTopLevel(function).executable().execute()
                            .asBoolean(), function + " round " + round);
                }
            }
        }
    }

    /* Non-canonical selected behavior suspends and resumes exactly once. */
    @Test
    void suspendingSelectedBitwiseBehaviorInTerminalPosition() throws Exception {
        ProtosI115NumericOverloadContinuationTest.Harness h =
                new ProtosI115NumericOverloadContinuationTest.Harness();
        ProtosFutureValue result = h.task(SUSPENDING_BOX + """
                terminal: (b, n) => { b & n }
                (() => {
                    before: terminal(12, 10)
                    r: terminal(box, 1)
                    after: terminal(12, 6)
                    (before == 8) && (r == 6) && (after == 4)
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

    @Test
    void suspendingSelectedBitwiseBehaviorInNonTerminalPosition() throws Exception {
        ProtosI115NumericOverloadContinuationTest.Harness h =
                new ProtosI115NumericOverloadContinuationTest.Harness();
        ProtosFutureValue result = h.task(SUSPENDING_BOX + """
                nonTerminal: (b, n) => {
                    r: b & n
                    log.after = log.after + 1
                    (r << 1) | (n >> 1)
                }
                (() => nonTerminal(box, 2)).future()
                """);
        h.idle();
        assertEquals(ProtosFutureValue.State.PENDING, result.state());
        h.assertLog(1, 0);
        h.open(h.gate, 5L);
        // r = 5 + 2 = 7; (7 << 1) | (2 >> 1) = 15.
        ProtosI115NumericOverloadContinuationTest.assertResolved(result, "15");
        h.assertLog(1, 1);
    }

    private static final String SUSPENDING_BOX = """
            log: {
                calls: 0
                after: 0
            }
            box: {
                bitAnd: (other) => {
                    log.calls = log.calls + 1
                    gate.value() + other
                }
            }
            """;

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
        Path file = OUTPUT.resolve("bitwise-direct-operation.protos");
        Files.writeString(file, SOURCE, StandardCharsets.UTF_8);
        ProtosStandaloneHostedSession session = ProtosStandaloneHostedSession.open(CORE, file);
        if (session.initialOutcome().state() != ProtosExecutionOutcome.State.COMPLETED) {
            session.close();
            throw new AssertionError("Module initialization failed");
        }
        return session;
    }
}
