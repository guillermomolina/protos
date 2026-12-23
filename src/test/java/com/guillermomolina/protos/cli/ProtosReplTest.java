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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

final class ProtosReplTest {
    private R repl(String source) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = new ProtosCli().run(
                new String[0],
                new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out),
                new PrintStream(err));
        return new R(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void replCommandCatalogPreservesExactExistingInputs() {
        assertEquals(
                List.of(":help", ":quit", ":exit"),
                ProtosCli.REPL_COMMANDS);

        R result = repl(String.join(System.lineSeparator(), ":help", ":exit", "1 + )", ""));
        assertEquals(0, result.c);
        assertTrue(result.o.contains(":help  show help"), result.o);
        assertTrue(result.o.contains(":quit  exit"), result.o);
        assertTrue(result.o.contains(":exit  exit"), result.o);
        assertTrue(result.e.isBlank(), result.e);
    }

    @Test
    void persistenceCommandsEofAndRecovery() {
        R r = repl("x: 10\nx\n:help\nmissingName\n1 + 1\n:quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("10\nprotos> 10\n"));
        assertTrue(r.o.contains(":help"));
        assertTrue(r.o.contains("Arrow keys"));
        assertTrue(r.o.contains("Tab completes REPL commands and eligible Protos identifiers."));
        assertTrue(r.o.contains("2\n"));
        assertFalse(r.e.isBlank());
        assertEquals(0, repl("").c);
    }

    @Test
    void printUsesCliStdoutAndReplStillDisplaysTheReturnedNull() {
        R r = repl("print(\"hello\")\n:quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> hello\nnull\nprotos> "), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void multiplePrintsReturnNullAtTopLevelAndInsideATask() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            int mark = s.stdout().length();
            s.enter("print(\"TOP_FIRST\"); print(\"TOP_SECOND\")");
            assertEquals("TOP_FIRST\nTOP_SECOND\nnull\nprotos> ",
                    s.stdout().substring(mark), s.evidence());
            mark = s.stdout().length();
            s.enter("(() => { print(\"TASK_FIRST\"); print(\"TASK_SECOND\") }).future().value()");
            assertEquals("TASK_FIRST\nTASK_SECOND\nnull\nprotos> ",
                    s.stdout().substring(mark), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void multilineClosureDeclarationPersistsTopLevelContext() {
        R r = repl("identity: (value) => {\n"
                + "    value\n"
                + "}\n"
                + "identity(7)\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 7\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void contextualReturnInMultilineInputLeavesTheHomeInvocation() {
        R r = repl("find: (items) => {\n"
                + "    items.each((item) => {\n"
                + "        (item > 1).ifTrue() {\n"
                + "            return item * 10\n"
                + "        }\n"
                + "    })\n"
                + "    0\n"
                + "}\n"
                + "find([1, 2, 3])\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 20\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void nestedClosureMultilineInputExecutesOnlyWhenComplete() {
        R r = repl("outer: () => {\n"
                + "    () => {\n"
                + "        42\n"
                + "    }\n"
                + "}\n"
                + "inner: outer()\n"
                + "inner()\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 42\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void multilineCounterClosureIncrementsAcrossCalls() {
        R r = repl("makeCounter: () => {\n"
                + "    count: 0\n"
                + "    () => {\n"
                + "        count = count + 1\n"
                + "        count\n"
                + "    }\n"
                + "}\n"
                + "counter: makeCounter()\n"
                + "counter()\n"
                + "counter()\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 1\nprotos> 2\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void multilineStreamReplInputWaitsForCompleteUnit() {
        R r = repl("answer: () => {\n"
                + "    21 + 21\n"
                + "}\n"
                + "answer()\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 42\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void blankLinesRemainInsideIncompleteMultilineInput() {
        R r = repl("value: () => {\n"
                + "\n"
                + "    9\n"
                + "\n"
                + "}\n"
                + "value()\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 9\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void multilineObjectInputIsAccumulated() {
        R r = repl("holder: {\n"
                + "    answer: 42\n"
                + "}\n"
                + "holder.answer\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 42\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void invalidSyntaxDoesNotPoisonNextReplInput() {
        R r = repl("1 + )\n1 + 1\n:quit\n");
        assertEquals(0, r.c);
        assertTrue(r.e.contains("Syntax error:"), r.e);
        assertTrue(r.o.contains("protos> 2\n"), r.o);
    }

    @Test
    void bracketedPastePayloadExecutesAsOneCompilationUnit() throws Exception {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var cli = new ProtosCli();
        Method sessionMethod = ProtosCli.class.getDeclaredMethod("session");
        sessionMethod.setAccessible(true);
        Object session = sessionMethod.invoke(cli);
        Method method = ProtosCli.class.getDeclaredMethod(
                "processReturnedInput", String.class, session.getClass(), PrintStream.class, PrintStream.class);
        method.setAccessible(true);

        try {
            Object result = method.invoke(
                    cli,
                    "x: 10\nx\nx + 5",
                    session,
                    new PrintStream(out),
                    new PrintStream(err));

            assertEquals("COMPLETE", result.toString());
            assertEquals("15\n", out.toString(StandardCharsets.UTF_8));
            assertTrue(err.toString(StandardCharsets.UTF_8).isBlank());
        } finally {
            terminateSession(session);
        }
    }

    @Test
    void bracketedPasteSupportsNestedMultilineClosureAsOneUnit() throws Exception {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var cli = new ProtosCli();
        Method sessionMethod = ProtosCli.class.getDeclaredMethod("session");
        sessionMethod.setAccessible(true);
        Object session = sessionMethod.invoke(cli);
        Method method = ProtosCli.class.getDeclaredMethod(
                "processReturnedInput", String.class, session.getClass(), PrintStream.class, PrintStream.class);
        method.setAccessible(true);

        try {
            Object result = method.invoke(
                    cli,
                    "make: () => {\n    () => {\n        5\n    }\n}\ninner: make()\ninner()",
                    session,
                    new PrintStream(out),
                    new PrintStream(err));

            assertEquals("COMPLETE", result.toString());
            assertEquals("5\n", out.toString(StandardCharsets.UTF_8));
            assertTrue(err.toString(StandardCharsets.UTF_8).isBlank());
        } finally {
            terminateSession(session);
        }
    }

    @Test
    void multilineRecursiveFactorialUsesStandardNumberOrderingAcrossEvaluations() {
        R r = repl("factorial: (n) => {\n"
                + "    result: 1\n"
                + "\n"
                + "    (n > 1).ifTrue() {\n"
                + "        result = n * factorial(n - 1)\n"
                + "    }\n"
                + "\n"
                + "    result\n"
                + "}\n"
                + "factorial(10)\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 3628800\n"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }


    @Test
    void diagnosticInspectionIsSeparatedFromPrintAndShowsLocalObjectState() {
        R r =
                repl(
                        "\"hello\"\n"
                                + "print(\"hello\")\n"
                                + "holder: {\n"
                                + "    name: \"Alice\"\n"
                                + "    age: 42\n"
                                + "}\n"
                                + "holder\n"
                                + "print(holder)\n"
                                + ":quit\n");

        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> \"hello\"\nprotos> hello\nnull\n"), r.o);
        assertTrue(r.o.contains("Object {name: \"Alice\", age: 42}"), r.o);
        assertTrue(r.o.contains("protos> <object>\nnull\nprotos> "), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }    @Test
    void processArgumentsRenderAsOrdinaryArray() {
        R r = repl("process.args()\n:quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> []\nprotos> "), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void fractionAndComplexResultsAreShownInTheRepl() {
        R r = repl("0\n"
                + "1/5\n"
                + "(1/5)+(4/5)\n"
                + "a: Complex(0,1)\n"
                + "a\n"
                + "Complex(1/2, -0.0)\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> 0\n"
                + "protos> 1/5\n"
                + "protos> 1\n"
                + "protos> Complex(0, 1)\n"
                + "protos> Complex(0, 1)\n"
                + "protos> Complex(1/2, -0.0)\n"), r.o);
        assertFalse(r.o.contains("<value>"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void numericValuesNestedInReplCollectionsRenderExactly() {
        R r = repl("[1/5, Complex(0,1)]\n"
                + "%{\"ratio\": 1/5; \"point\": Complex(0,1)}\n"
                + ":quit\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("protos> [1/5, Complex(0, 1)]\n"), r.o);
        assertTrue(r.o.contains("\"ratio\": 1/5"), r.o);
        assertTrue(r.o.contains("\"point\": Complex(0, 1)"), r.o);
        assertFalse(r.o.contains("<value>"), r.o);
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void ordinaryNetworkAndUriObjectsKeepStructuralInspection() {
        R r = repl("IpAddress: import(\"std:network/ip_addresses\").IpAddress\n"
                + "IpEndpoint: import(\"std:network/ip_endpoints\").IpEndpoint\n"
                + "Uri: import(\"std:uri\")\n"
                + "\"BUG031_VALUES_START\"\n"
                + "address: IpAddress(4, 2130706433)\n"
                + "endpoint: IpEndpoint(address, 8080)\n"
                + "reference: Uri.parse(\"https://example.org/a?x=1\")\n"
                + "\"https://example.org/a?x=1\"\n"
                + ":quit\n");
        assertEquals(0, r.c);
        // Only the constructed values are under test; module bindings are out of scope.
        String marker = "protos> \"BUG031_VALUES_START\"\n";
        int start = r.o.indexOf(marker);
        assertTrue(start >= 0, r.o);
        String values = r.o.substring(start + marker.length());
        assertTrue(values.contains("version: 4"), values);
        assertTrue(values.contains("bits: 2130706433"), values);
        assertTrue(values.contains("address: Object {"), values);
        assertTrue(values.contains("port: 8080"), values);
        for (String slot : new String[] {
                "scheme: ", "userInfo: ", "host: ", "port: ", "path: ", "query: ", "fragment: "}) {
            assertTrue(values.contains(slot), slot + " in " + values);
        }
        assertTrue(values.contains("scheme: \"https\""), values);
        assertTrue(values.contains("host: \"example.org\""), values);
        assertTrue(values.contains("protos> \"https://example.org/a?x=1\"\n"), values);
        assertFalse(values.contains("com.guillermomolina"), values);
        assertFalse(values.contains("<value>"), values);
        assertTrue(r.e.isBlank(), r.e);
    }

    private static void terminateSession(Object session) throws Exception {
        Method terminate = session.getClass().getDeclaredMethod("terminate");
        terminate.setAccessible(true);
        terminate.invoke(session);
    }

    @Test
    void historySplitsMultilineInputIntoIndependentEntries() {
        var history = new ProtosCli.ReplHistory();
        history.add(Instant.EPOCH, "m: Map()\nm.atPut(\"a\", 10)\nm.at(\"no-existe\")\n1 + 1");
        assertEquals(4, history.size());
        assertEquals("m: Map()", history.get(history.first()));
        assertEquals("m.atPut(\"a\", 10)", history.get(history.first() + 1));
        assertEquals("m.at(\"no-existe\")", history.get(history.first() + 2));
        assertEquals("1 + 1", history.get(history.last()));
    }

    @Test
    void streamFallbackDoesNotRequireATerminal() {
        R r = repl("1 + 1\n");
        assertEquals(0, r.c);
        assertTrue(r.o.contains("2\n"));
        assertTrue(r.e.isBlank(), r.e);
    }

    @Test
    void standaloneFuturePositiveControl() throws Exception {
        try (StagedRepl s = new StagedRepl(
                new String[] {"src/test/resources/bug057/standalone-control.protos"})) {
            s.normalExit();
            assertEquals("42", s.stdout().trim(), s.evidence());
        }
    }

    @Test
    void stagedPersistentSynchronousControl() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("x: 41");
            s.enter("x + 1");
            assertTrue(s.stdout().contains("protos> 42\n"), s.evidence());
            s.enter("x === 41");
            assertTrue(s.stdout().contains("protos> true\n"), s.evidence());
            s.quit();
        }
    }

    @Test
    void producerProgressWhilePersistentReplAwaitsInput() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("f: (() => { print(\"TASK_EXECUTED\"); 42 }).future()");
            assertTrue(s.stdout().contains("<future>"), () -> "Future creation not observed\n" + s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            // enter has observed the next input request, independently of Future rendering.
            s.require(() -> s.stdout().contains("TASK_EXECUTED\n"),
                    "entry returned; producer never executed while awaiting input; completion unknown");
            assertFalse(s.exit.isDone(), s.evidence());
            s.quit();
        }
    }

    @Test
    void completedFutureObservationAfterIndependentProducerWitness() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("f: (() => { print(\"PRODUCER_EXECUTED\"); 42 }).future(); f.then((v) => print(\"FUTURE_COMPLETED\"))");
            s.require(() -> s.stdout().contains("PRODUCER_EXECUTED\n"), "producer execution absent");
            // then runs only after the original Future resolves; the producer marker alone
            // cannot prove that. Neither wait supplies another REPL entry.
            s.require(() -> s.stdout().contains("FUTURE_COMPLETED\n"), "producer ran; terminal Future not observed");
            int mark = s.stdout().length();
            s.enter("f.value()");
            assertEquals("42\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertEquals(1, s.stdout().split("PRODUCER_EXECUTED\n", -1).length - 1, s.evidence());
            assertEquals(1, s.stdout().split("FUTURE_COMPLETED\n", -1).length - 1, s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void persistentProducerExecutesOnceAndRetainsObjectState() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("box: { count: 0 }");
            s.enter("original: box");
            s.enter("f: (() => { box.count = box.count + 1; print(\"ONCE_EXECUTED\"); 42 }).future(); f.then((v) => print(\"ONCE_COMPLETED\"))");
            s.require(() -> s.stdout().contains("ONCE_EXECUTED\n"), "producer execution absent");
            s.require(() -> s.stdout().contains("ONCE_COMPLETED\n"), "producer ran; terminality unknown");
            s.enter("print(f.value()); print(f.value()); print(box === original); print(box.count)");
            assertTrue(s.stdout().contains("42\n42\ntrue\n1\n"), s.evidence());
            assertEquals(1, s.stdout().split("ONCE_EXECUTED\n", -1).length - 1, s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void persistentLexicalObjectClosureAndFutureIdentityControl() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("box: { count: 0 }");
            s.enter("capture: () => box");
            s.enter("originalClosure: capture");
            s.enter("make: () => (() => capture()).future()");
            s.enter("f: make()");
            s.enter("originalFuture: f");
            s.enter("box.count = 7");
            s.enter("print(capture === originalClosure); print(capture() === box); print(f === originalFuture); print(capture().count)");
            assertTrue(s.stdout().contains("true\ntrue\ntrue\n7\n"), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // D298-C2-R1 Q2: a pending observation suspends the submitted unit and resumes it with the result.
    // The Future is created and observed in one unit, so its producer cannot have run yet.
    @Test
    void pendingPersistentObservationDiagnosticWitness() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            int mark = s.stdout().length();
            s.enter("(() => { 42 }).future().value()");
            assertEquals("42\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // Q2: two separate pending observations, each of a Future created just before it in the unit.
    @Test
    void multipleSuspensionPointsInOneSubmittedUnit() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            int mark = s.stdout().length();
            s.enter("a: (() => { print(\"FIRST_PRODUCER\"); 20 }).future(); x: a.value(); "
                    + "print(\"BETWEEN\"); b: (() => { print(\"SECOND_PRODUCER\"); 22 }).future(); x + b.value()");
            assertEquals("FIRST_PRODUCER\nBETWEEN\nSECOND_PRODUCER\n42\nprotos> ",
                    s.stdout().substring(mark), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void suspendedUnitEffectsBeforeAndAfterSuspensionHappenOnce() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            int mark = s.stdout().length();
            s.enter("print(\"BEFORE\"); f: (() => { print(\"PRODUCER\"); 42 }).future(); v: f.value(); print(\"AFTER\"); v");
            assertEquals("BEFORE\nPRODUCER\nAFTER\n42\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void persistentIdentityIsPreservedAcrossSuspension() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("box: { count: 0 }");
            s.enter("capture: () => box");
            s.enter("originalClosure: capture; originalBox: box; x: 41");
            int mark = s.stdout().length();
            s.enter("f: (() => { box.count = box.count + 1; box }).future(); r: f.value(); "
                    + "print(r === box); print(r === f.value()); print(capture === originalClosure); "
                    + "print(capture() === originalBox); print(box.count); x + 1");
            assertEquals("true\ntrue\ntrue\ntrue\n1\n42\nprotos> ", s.stdout().substring(mark), s.evidence());
            mark = s.stdout().length();
            s.enter("print(box.count); print(r === originalBox); x");
            assertEquals("1\ntrue\n41\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void failedPendingObservationResignalsToGuestHandler() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("g: (() => { Error().signal() }).future(); Error.handle(() => { g.value(); \"value\" }, (error) => { \"FAILED_OBSERVED\" })");
            assertTrue(s.stdout().contains("protos> \"FAILED_OBSERVED\"\n"), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    @Test
    void cancelledPendingObservationSignalsCancelled() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            // The producer cannot run before cancel() in the same unit, so the Future is pending.
            s.enter("c: (() => { print(\"CANCELLED_PRODUCER_RAN\"); 42 }).future(); c.cancel(); "
                    + "Cancelled.handle(() => { c.value(); \"value\" }, (error) => { \"CANCELLED_OBSERVED\" })");
            assertTrue(s.stdout().contains("protos> \"CANCELLED_OBSERVED\"\n"), s.evidence());
            s.enter("Cancelled.handle(() => { c.value(); \"value\" }, (error) => { \"CANCELLED_AGAIN\" })");
            assertTrue(s.stdout().contains("protos> \"CANCELLED_AGAIN\"\n"), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // ACTORS §24C bounded recovery boundary after a resumed observation.
    @Test
    void replRecoversAfterErrorFromResumedObservation() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("keep: 21");
            s.enter("print(\"BEFORE_FAILURE\"); (() => { Error().signal() }).future().value(); print(\"UNREACHED\")");
            assertTrue(s.stderr().startsWith("Error: "), s.evidence());
            assertFalse(s.stderr().contains("Runtime error:"), s.evidence());
            assertTrue(s.stdout().contains("BEFORE_FAILURE\n"), s.evidence());
            assertFalse(s.stdout().contains("UNREACHED"), s.evidence());
            s.enter("keep + keep");
            assertTrue(s.stdout().contains("protos> 42\n"), s.evidence());
            s.submit(":quit");
            s.require(s.exit::isDone, "session termination after recovery timed out");
            assertEquals(0, s.exit.get(10, TimeUnit.SECONDS), s.evidence());
        }
    }

    // Q1: a Future returned from a unit stays pending; the unit does not wait for it.
    @Test
    void returnedPendingFutureIsNotImplicitlyAwaited() throws Exception {
        try (StagedRepl s = timedRepl()) {
            int mark = s.stdout().length();
            s.enter("timing.atNanoseconds(timing.monotonicNanoseconds() + 60000000000)");
            assertEquals("<future>\nprotos> ", s.stdout().substring(mark).replaceAll("<future[^>]*>", "<future>"),
                    s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // Q1: a root-scope then() continuation runs between input requests without further input.
    @Test
    void rootScopeContinuationProgressesBetweenInputRequests() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("f: (() => { 41 }).future(); f.then((v) => { print(\"CONTINUATION\"); print(v + 1) })");
            int requestsAfterEntry = s.requests();
            // §29 does not order writing the unit's result or the next prompt against output from later
            // segments, so either may appear between the continuation's two lines.
            s.require(() -> {
                String stdout = s.stdout();
                int first = stdout.indexOf("CONTINUATION\n");
                return first >= 0 && stdout.indexOf("42\n", first) >= 0;
            }, "continuation did not run to completion while awaiting input");
            assertEquals(requestsAfterEntry, s.requests(), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // Q1: a timer completing later reactivates a suspended Task with no further REPL input.
    @Test
    void laterTimerCompletionReactivatesTaskWithoutInput() throws Exception {
        try (StagedRepl s = timedRepl()) {
            s.enter("w: (() => { print(\"WAITER_ADMITTED\"); "
                    + "timing.atNanoseconds(timing.monotonicNanoseconds() + 200000000).value(); "
                    + "print(\"WAITER_REACTIVATED\"); 42 }).future()");
            int requestsAfterEntry = s.requests();
            s.require(() -> s.stdout().contains("WAITER_ADMITTED\n"), "waiter never admitted");
            s.require(() -> s.stdout().contains("WAITER_REACTIVATED\n"), "timer completion never reactivated the waiter");
            assertEquals(requestsAfterEntry, s.requests(), s.evidence());
            int mark = s.stdout().length();
            s.enter("w.value()");
            assertEquals("42\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertEquals(1, s.stdout().split("WAITER_ADMITTED\n", -1).length - 1, s.evidence());
            assertEquals(1, s.stdout().split("WAITER_REACTIVATED\n", -1).length - 1, s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // Cancelling a genuinely pending prerequisite reaches the guest handler of a suspended Task's observer.
    @Test
    void cancelledPendingTimerObservationIsHandled() throws Exception {
        try (StagedRepl s = timedRepl()) {
            s.enter("slow: timing.atNanoseconds(timing.monotonicNanoseconds() + 60000000000)");
            s.enter("w: (() => { print(\"OBSERVER_ADMITTED\"); slow.value(); print(\"UNREACHED_SUCCESS\") }).future()");
            s.require(() -> s.stdout().contains("OBSERVER_ADMITTED\n"), "observer never admitted");
            int mark = s.stdout().length();
            s.enter("slow.cancel(); Cancelled.handle(() => { w.value(); \"value\" }, (error) => { \"CANCELLED_OBSERVED\" })");
            assertEquals("\"CANCELLED_OBSERVED\"\nprotos> ", s.stdout().substring(mark), s.evidence());
            assertEquals(1, s.stdout().split("OBSERVER_ADMITTED\n", -1).length - 1, s.evidence());
            assertFalse(s.stdout().contains("UNREACHED_SUCCESS"), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // R1: guest stdin is absent in the persistent REPL and stays absent.
    @Test
    void replGuestStdinIsStablyAbsent() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            for (int attempt = 0; attempt < 2; attempt++) {
                s.enter("Error.handle(() => { process.stdin(); \"present\" }, (error) => { \"STDIN_ABSENT\" })");
                s.enter("Error.handle(() => { process.stdinEncoding(); \"present\" }, (error) => { \"ENCODING_ABSENT\" })");
            }
            assertEquals(2, s.stdout().split("protos> \"STDIN_ABSENT\"\n", -1).length - 1, s.evidence());
            assertEquals(2, s.stdout().split("protos> \"ENCODING_ABSENT\"\n", -1).length - 1, s.evidence());
            // Delegated and Task-side access to the same Process does not recover the channel.
            s.enter("view: process; (() => { Error.handle(() => { view.stdin(); \"present\" }, "
                    + "(error) => { \"DELEGATED_ABSENT\" }) }).future().value()");
            assertTrue(s.stdout().contains("protos> \"DELEGATED_ABSENT\"\n"), s.evidence());
            s.enter("x: 21; x + x");
            assertTrue(s.stdout().contains("protos> 42\n"), s.evidence());
            assertTrue(s.stderr().isBlank(), s.evidence());
            s.quit();
        }
    }

    // R1: unhandled acquisition errors are ordinary guest Errors; the REPL keeps its streams.
    @Test
    void replRecoversAfterUnavailableStdinErrors() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("process.stdin()");
            String afterStdin = s.stderr();
            assertTrue(afterStdin.startsWith("Error: "), s.evidence());
            assertFalse(afterStdin.contains("Syntax error:") || afterStdin.contains("Runtime error:"), s.evidence());
            s.enter("process.stdinEncoding()");
            String afterEncoding = s.stderr().substring(afterStdin.length());
            assertTrue(afterEncoding.startsWith("Error: "), s.evidence());
            assertFalse(afterEncoding.contains("Syntax error:") || afterEncoding.contains("Runtime error:"), s.evidence());
            int mark = s.stdout().length();
            s.enter("print(\"STDOUT_STILL_WORKS\")");
            assertTrue(s.stdout().substring(mark).startsWith("STDOUT_STILL_WORKS\n"), s.evidence());
            int errMark = s.stderr().length();
            s.enter("ProcessStreams: import(\"std:io/process_streams\")");
            s.enter("ProcessStreams.stderrWriter(process).writeText(\"STDERR_STILL_WORKS\\n\").value(); 21 + 21");
            assertEquals("STDERR_STILL_WORKS\n", s.stderr().substring(errMark), s.evidence());
            assertTrue(s.stdout().contains("protos> 42\n"), s.evidence());
            s.submit(":quit");
            s.require(s.exit::isDone, "session termination after recovery timed out");
            assertEquals(0, s.exit.get(10, TimeUnit.SECONDS), s.evidence());
        }
    }

    // R1 positive control: standalone -e keeps ordinary guest stdin.
    @Test
    void standaloneExpressionKeepsGuestStdin() throws Exception {
        try (StagedRepl s = new StagedRepl(new String[] {"-e",
                "process.stdin(); process.stdinEncoding(); print(\"STDIN_AVAILABLE\")"})) {
            s.normalExit();
            assertEquals("STDIN_AVAILABLE", s.stdout().trim(), s.evidence());
            assertEquals("STDIN_AVAILABLE\n", s.stdout(), s.evidence());
        }
    }

    // R1 positive control: -e consumes actual bytes, then EOF (null), which is not absence.
    @Test
    void standaloneExpressionReadsStdinBytesThenEof() throws Exception {
        try (StagedRepl s = new StagedRepl(new String[] {"-e",
                "ProcessStreams: import(\"std:io/process_streams\"); r: ProcessStreams.stdinReader(process); "
                        + "print(r.readLine().value()); print(r.readLine().value() === null)"})) {
            s.submit("PAYLOAD");
            s.eof();
            s.normalExit();
            assertEquals("PAYLOAD\ntrue", s.stdout().trim(), s.evidence());
        }
    }

    private static StagedRepl timedRepl() throws Exception {
        StagedRepl s = new StagedRepl(new String[] {"--allow-timing"});
        s.require(() -> s.requests() > 0, "initial REPL admission absent");
        return s;
    }
    @Test
    void stagedSynchronousErrorPreservesReplRecovery() throws Exception {
        try (StagedRepl s = new StagedRepl()) {
            s.enter("missingName");
            assertTrue(s.stderr().contains("Error:"), s.evidence());
            s.enter("21 + 21");
            assertTrue(s.stdout().contains("protos> 42\n"), s.evidence());
            s.submit(":quit");
            s.require(s.exit::isDone, "session termination after recovery timed out");
            assertEquals(0, s.exit.get(10, TimeUnit.SECONDS), s.evidence());
        }
    }

    // Admission and timely exit are CLI witnesses. Cleanup has a separate retained-state
    // integration witness: Process stdout is unavailable once termination revokes I/O authority.
    @Test
    void pendingWorkTerminatesWithQuit() throws Exception {
        try (StagedRepl s = timedRepl()) {
            s.enter(SUSPENDED_PRODUCER);
            s.require(() -> s.stdout().contains("PRODUCER_ADMITTED\n"), "producer never admitted");
            s.quit();
            assertFalse(s.stdout().contains("UNREACHED_SUCCESS"), s.evidence());
            assertEquals(1, s.stdout().split("PRODUCER_ADMITTED\n", -1).length - 1, s.evidence());
        }
    }

    @Test
    void pendingWorkTerminatesWithEof() throws Exception {
        try (StagedRepl s = timedRepl()) {
            s.enter(SUSPENDED_PRODUCER);
            s.require(() -> s.stdout().contains("PRODUCER_ADMITTED\n"), "producer never admitted");
            s.eof();
            s.normalExit();
            assertFalse(s.stdout().contains("UNREACHED_SUCCESS"), s.evidence());
            assertEquals(1, s.stdout().split("PRODUCER_ADMITTED\n", -1).length - 1, s.evidence());
        }
    }

    private static final String SUSPENDED_PRODUCER =
            "p: (() => { (() => { print(\"PRODUCER_ADMITTED\"); "
                    + "timing.atNanoseconds(timing.monotonicNanoseconds() + 60000000000).value(); "
                    + "print(\"UNREACHED_SUCCESS\") }).ensure(() => { null }) }).future()";

    @Test
    void nativeReproductionInputCharacterization() throws Exception {
        try (StagedRepl s = new StagedRepl();
                InputStream resource = ProtosReplTest.class.getResourceAsStream("/bug057/repl-future-progress.txt")) {
            assertNotNull(resource);
            s.submit(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
            s.require(s.exit::isDone, "reproduction session did not terminate");
            assertEquals(0, s.exit.get(10, TimeUnit.SECONDS), s.evidence());
            System.out.println("batch reproduction characterization\n" + s.evidence());
        }
    }

    /** One real stream REPL; input requests prove entry return without evaluating guest probes. */
    private static final class StagedRepl implements AutoCloseable {
        private static final long WAIT_SECONDS = 10;
        final Object changed = new Object();
        final ArrayDeque<Integer> bytes = new ArrayDeque<>();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final CompletableFuture<Integer> exit = new CompletableFuture<>();
        volatile Integer exitCode;
        volatile Throwable failure;
        final Thread runner;
        boolean ended;
        int inputRequests;

        StagedRepl() throws Exception {
            this(new String[0]);
        }

        StagedRepl(String[] arguments) throws Exception {
            InputStream input = new InputStream() {
                @Override
                public int read() throws IOException {
                    synchronized (changed) {
                        if (bytes.isEmpty() && !ended) {
                            inputRequests++;
                            changed.notifyAll();
                        }
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
                        while (bytes.isEmpty() && !ended) {
                            long remaining = deadline - System.nanoTime();
                            if (remaining <= 0) throw new IOException("staged input safety timeout");
                            try {
                                TimeUnit.NANOSECONDS.timedWait(changed, remaining);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new IOException("controlled REPL interruption", interrupted);
                            }
                        }
                        return bytes.isEmpty() ? -1 : bytes.removeFirst();
                    }
                }

                @Override
                public int read(byte[] destination, int offset, int length) throws IOException {
                    if (length == 0) return 0;
                    int first = read();
                    if (first < 0) return -1;
                    destination[offset] = (byte) first;
                    int count = 1;
                    synchronized (changed) {
                        while (count < length && !bytes.isEmpty()) {
                            destination[offset + count++] = (byte) (int) bytes.removeFirst();
                        }
                    }
                    return count;
                }
            };
            runner = new Thread(() -> {
                try {
                    exitCode = new ProtosCli().run(arguments, input, capture(out), capture(err));
                    exit.complete(exitCode);
                } catch (Throwable caught) {
                    failure = caught;
                    exit.completeExceptionally(caught);
                } finally {
                    synchronized (changed) { changed.notifyAll(); }
                }
            }, "staged-repl");
            runner.setDaemon(true);
            runner.start();
            try {
                if (arguments.length == 0) require(() -> requests() > 0, "initial REPL admission absent");
            } catch (Throwable initializationFailure) {
                close();
                throw initializationFailure;
            }
        }

        PrintStream capture(ByteArrayOutputStream target) {
            return new PrintStream(new OutputStream() {
                @Override
                public void write(int value) {
                    synchronized (changed) {
                        target.write(value);
                        changed.notifyAll();
                    }
                }
            }, true, StandardCharsets.UTF_8);
        }

        int requests() { synchronized (changed) { return inputRequests; } }
        String stdout() { synchronized (changed) { return out.toString(StandardCharsets.UTF_8); } }
        String stderr() { synchronized (changed) { return err.toString(StandardCharsets.UTF_8); } }
        String evidence() {
            return "inputRequests=" + requests() + "; exitCode=" + exitCode + "; failure=" + failure
                    + "; thread=" + runner.getState() + "\nstdout:\n" + stdout() + "\nstderr:\n" + stderr();
        }

        void submit(String source) {
            synchronized (changed) {
                for (byte value : (source + "\n").getBytes(StandardCharsets.UTF_8)) bytes.add(value & 255);
                changed.notifyAll();
            }
        }

        void enter(String source) throws Exception {
            int next = requests() + 1;
            submit(source);
            require(() -> requests() >= next, "entry did not return to input: " + source);
        }

        boolean await(BooleanSupplier condition) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            synchronized (changed) {
                while (!condition.getAsBoolean()) {
                    long remaining = deadline - System.nanoTime();
                    // The session may end between the check above and this one: recheck.
                    if (remaining <= 0 || exit.isDone()) return condition.getAsBoolean();
                    TimeUnit.NANOSECONDS.timedWait(changed, remaining);
                }
                return true;
            }
        }

        void require(BooleanSupplier condition, String stage) throws Exception {
            if (!await(condition)) {
                String atDeadline = evidence();
                try {
                    close();
                } catch (Exception | AssertionError cleanupFailure) {
                    throw new AssertionError(stage + "\nat observation deadline:\n" + atDeadline
                            + "\nafter controlled cleanup:\n" + evidence(), cleanupFailure);
                }
                fail(stage + "\nat observation deadline:\n" + atDeadline
                        + "\nafter controlled cleanup:\n" + evidence());
            }
        }

        void eof() { synchronized (changed) { ended = true; changed.notifyAll(); } }
        void quit() throws Exception { submit(":quit"); normalExit(); }
        void normalExit() throws Exception {
            require(exit::isDone, "session termination timed out");
            assertEquals(0, exit.get(WAIT_SECONDS, TimeUnit.SECONDS), evidence());
            assertTrue(stderr().isBlank(), evidence());
        }

        @Override
        public void close() throws Exception {
            eof();
            runner.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            if (runner.isAlive()) {
                runner.interrupt();
                runner.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            }
            assertFalse(runner.isAlive(), () -> "incomplete teardown\n" + evidence());
            System.out.println("staged CLI final diagnostics\n" + evidence());
        }
    }

    private record R(int c, String o, String e) {}
}
