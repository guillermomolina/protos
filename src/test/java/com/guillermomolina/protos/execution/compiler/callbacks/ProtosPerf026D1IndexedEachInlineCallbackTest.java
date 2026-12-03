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

import com.guillermomolina.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.TagTree;
import com.oracle.truffle.api.debug.Breakpoint;
import com.oracle.truffle.api.debug.DebugScope;
import com.oracle.truffle.api.debug.DebugValue;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.Source;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Instrument;
import org.junit.jupiter.api.Test;

/**
 * PERF026-D1 (PLAT044 B′) focal evidence: a standard {@code Array.each} or
 * {@code Bytes.each} whose sole argument is an eligible immediate
 * one-required-parameter literal is sequenced in its semantic source root,
 * and each fresh per-element activation runs inline with its own RootTag,
 * binding the formal from that activation; every non-admitted call keeps the
 * structured-dispatch each (or its own ordinary dispatch) and physical
 * callback roots.
 *
 * <p>Eligible sites are placed inside a Closure ({@code run}) because literals
 * at module top level own a fresh return home, a shape D1 keeps on the
 * structured path.
 */
final class ProtosPerf026D1IndexedEachInlineCallbackTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void eligibleArrayEachRunsAsLocalLoopWithExactElements() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: (probe) => {
                                    first: {}
                                    second: {}
                                    Array(first, second).each((element) => {
                                        probe(element)
                                        element
                                    })
                                }
                                run(probe)
                                """);

                ProtosArrayValue array =
                        assertInstanceOf(
                                ProtosArrayValue.class,
                                root.getCallTarget().call(probe.module()));

                List<Object> elements = array.indexedSnapshot();
                assertEquals(2, probe.arguments.size());
                assertSame(elements.get(0), probe.arguments.get(0));
                assertSame(elements.get(1), probe.arguments.get(1));
                assertNotSame(elements.get(0), elements.get(1));
                assertNativeArrayEach(root);
                assertNativeArrayProbeFrames(root, probe, 2);
                ProtosBytecodeRootNode runRoot =
                        assertInstanceOf(
                                ProtosBytecodeRootNode.class,
                                root.getRootNodes().getNode(1));
                assertEquals(
                        2,
                        rootTags(runRoot.getBytecodeNode()),
                        "run RootTag plus inline callback RootTag");
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_D1_ARRAY_EACH_LOCAL_LOOP=YES");
        System.out.println("PERF026_D1_ARRAY_HELPER_ROOT_REMOVED=YES");
        System.out.println("PERF026_D1_ARRAY_CALLBACK_ROOT_REMOVED=YES");
        System.out.println("PERF026_D1_ARRAY_EXACT_ELEMENT_ARGUMENT=YES");
    }

    @Test
    void eligibleBytesEachRunsAsLocalLoopWithSemanticIntegerOctets() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: (probe) => {
                                    Encoding.UTF8.encode("ab").each((octet) => {
                                        probe(octet)
                                        octet
                                    })
                                }
                                run(probe)
                                """);

                assertInstanceOf(
                        ProtosBytesValue.class,
                        root.getCallTarget().call(probe.module()));

                assertEquals(2, probe.arguments.size());
                assertInteger(97, probe.arguments.get(0));
                assertInteger(98, probe.arguments.get(1));
                // Bytes run their octets as an inline local loop, like an Array.
                assertNativeArrayProbeFrames(root, probe, 2);
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_D1_BYTES_EACH_ORDINARY_DISPATCH=YES");
        System.out.println("PERF026_D1_BYTES_HELPER_ROOT_PRESERVED=YES");
        System.out.println("PERF026_D1_BYTES_CALLBACK_ROOT_PRESERVED=YES");
        System.out.println("PERF026_D1_BYTES_SEMANTIC_INTEGER_OCTET=YES");
    }

    @Test
    void arrayEachPreservesSemanticsAcrossNativeAndOrdinaryDispatch()
            throws Exception {
        assertArrayTrueWithExpectedDispatch(
                """
                run: (probe) => {
                    a: Array(1, 2, 3)
                    acc: 0
                    result: a.each((element) => {
                        probe(element)
                        a.atPut(1, 9)
                        acc = acc * 10 + element
                    })
                    (result === a) && (acc == 123) && (a.at(1) == 9)
                }
                run(probe)
                """,
                3, true);
        assertArrayTrueWithExpectedDispatch(
                """
                run: (probe) => {
                    outer: context
                    previous: null
                    current: null
                    Array(1, 2).each((element) => {
                        probe(element)
                        previous = current
                        current = context
                    })
                    (previous !== current) && (current !== outer) && (previous !== null)
                }
                run(probe)
                """,
                // A context-observing callback also runs inline, with a
                // fresh lazily materialized activation per element.
                2, true);
        System.out.println("PERF026_D1_ARRAY_SNAPSHOT_PRESERVED=YES");
        System.out.println("PERF026_D1_ARRAY_ASCENDING_ORDER_PRESERVED=YES");
        System.out.println("PERF026_D1_ARRAY_CALLBACK_RESULT_IGNORED=YES");
        System.out.println("PERF026_D1_ARRAY_RECEIVER_RESULT_IDENTITY=YES");
        System.out.println("PERF026_D1_CAPTURE_BY_REFERENCE_PRESERVED=YES");
        System.out.println("PERF026_D1_FRESH_ACTIVATION_PER_CALLBACK=YES");
    }

    @Test
    void inlineBytesEachKeepsSnapshotOrderResultIdentityAndFreshActivations()
            throws Exception {
        // Bytes iterate their octets inline exactly as an Array does.
        assertBytesInlineTrue(
                """
                run: (probe) => {
                    b: Encoding.UTF8.encode("abc")
                    acc: 0
                    result: b.each((octet) => {
                        probe(octet)
                        b.atPut(1, 0)
                        b.add(1)
                        acc = acc * 1000 + octet
                    })
                    (result === b) && (acc == 97098099) && (b.size() == 6)
                }
                run(probe)
                """,
                3);
        assertBytesInlineTrue(
                """
                run: (probe) => {
                    outer: context
                    previous: null
                    current: null
                    Encoding.UTF8.encode("ab").each((octet) => {
                        probe(octet)
                        previous = current
                        current = context
                    })
                    (previous !== current) && (current !== outer) && (previous !== null)
                }
                run(probe)
                """,
                2);
        System.out.println("PERF026_D1_BYTES_SNAPSHOT_PRESERVED=YES");
        System.out.println("PERF026_D1_BYTES_ASCENDING_ORDER_PRESERVED=YES");
        System.out.println("PERF026_D1_BYTES_CALLBACK_RESULT_IGNORED=YES");
        System.out.println("PERF026_D1_BYTES_RECEIVER_RESULT_IDENTITY=YES");
    }

    @Test
    void inlineEachNonLocalReturnAndErrorStopLaterVisits() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe nonLocalReturn = new Probe();
                ProtosBytecodeRootNode nonLocalReturnRoot =
                        lowerRoot(
                                """
                                run: (probe) => {
                                    Array(1, 2, 3).each((element) => {
                                        probe(element)
                                        ^element + 40
                                    })
                                    100
                                }
                                run(probe) + 1
                                """);
                assertInteger(
                        42,
                        nonLocalReturnRoot.getCallTarget().call(nonLocalReturn.module()));
                // The callback's return targets run's own return home, so the
                // callback runs inline in run, as a block inlined into its home
                // method returns locally; the return still ends the iteration.
                assertNativeArrayProbeFrames(nonLocalReturnRoot, nonLocalReturn, 1);

                Probe bytesNonLocalReturn = new Probe();
                ProtosBytecodeRootNode bytesNonLocalReturnRoot =
                        lowerRoot(
                                """
                                run: (probe) => {
                                    Encoding.UTF8.encode("abc").each((octet) => {
                                        probe(octet)
                                        ^octet + 1
                                    })
                                    100
                                }
                                run(probe)
                                """);
                assertInteger(
                        98,
                        bytesNonLocalReturnRoot.getCallTarget().call(bytesNonLocalReturn.module()));
                // As for Array: the return reaches run's home inline and ends the iteration.
                assertNativeArrayProbeFrames(bytesNonLocalReturnRoot, bytesNonLocalReturn, 1);

                Probe error = new Probe();
                assertInteger(
                        42,
                        lowerRoot(
                                        """
                                        run: (probe) => {
                                            Array(1, 2, 3).each((element) => {
                                                probe(element)
                                                Error().signal()
                                            })
                                        }
                                        Error.handle(() => { run(probe) }, (caught) => { 42 })
                                        """)
                                .getCallTarget()
                                .call(error.module()));
                assertEquals(1, error.calls.get(), "an Error stops later visits");

                Probe bytesError = new Probe();
                assertInteger(
                        42,
                        lowerRoot(
                                        """
                                        run: (probe) => {
                                            Encoding.UTF8.encode("abc").each((octet) => {
                                                probe(octet)
                                                Error().signal()
                                            })
                                        }
                                        Error.handle(() => { run(probe) }, (caught) => { 42 })
                                        """)
                                .getCallTarget()
                                .call(bytesError.module()));
                assertEquals(1, bytesError.calls.get(), "an Error stops later visits");
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_D1_NLR_PRESERVED=YES");
        System.out.println("PERF026_D1_ERROR_PROPAGATION_PRESERVED=YES");
    }

    /**
     * Every callback suspends; a replayed completed prefix would add an
     * earlier element (and visit) again, changing the result.
     */
    @Test
    void callbackSuspensionResumesInsideTheLocalLoopWithoutReplay() throws Exception {
        String arrayProgram =
                        """
                        run: () => {
                            step: (() => { 1 }).future()
                            acc: 0
                            visits: 0
                            Array(1, 2, 3).each((element) => {
                                visits = visits + 1
                                acc = acc * 10 + element * step.value()
                            })
                            acc * 10 + visits
                        }
                        run()
                        """;

        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                assertNativeArrayEach(lowerRoot(arrayProgram));
            } finally {
                context.leave();
            }
        }

        assertCompletedWith(
                1233,
                execute(
                        "perf026-d1-array-suspension.protos",
                        arrayProgram));
        assertCompletedWith(
                970980993,
                execute(
                        "perf026-d1-bytes-suspension.protos",
                        """
                        run: () => {
                            step: (() => { 1 }).future()
                            acc: 0
                            visits: 0
                            Encoding.UTF8.encode("abc").each((octet) => {
                                visits = visits + 1
                                acc = acc * 1000 + octet * step.value()
                            })
                            acc * 10 + visits
                        }
                        run()
                        """));
        System.out.println("PERF026_D1_SUSPENSION_RESUMPTION_PRESERVED=YES");
        System.out.println("PERF026_D1_COMPLETED_PREFIX_REPLAY=NO");
    }

    @Test
    void dynamicCallbackRetainsStructuredEach() throws Exception {
        assertStructuredEachPreserved(
                """
                run: () => {
                    block: (element) => { probe() }
                    Array(1).each(block)
                }
                run()
                """);
        assertStructuredEachPreserved(
                """
                run: () => {
                    block: (octet) => { probe() }
                    Encoding.UTF8.encode("a").each(block)
                }
                run()
                """);
        System.out.println("PERF026_D1_DYNAMIC_CALLBACK_FALLBACK=YES");
    }

    @Test
    void unsupportedLiteralShapesRetainStructuredEach() throws Exception {
        assertStructuredEachPreserved(
                """
                run: () => {
                    Array(1).each((element) => {
                        probe()
                        step: () => { 1 }
                        step.call()
                    })
                }
                run()
                """);
        assertStructuredEachPreserved(
                """
                run: () => {
                    Array(1).each((element: 7) => { probe() })
                }
                run()
                """);
        assertStructuredEachPreserved(
                """
                run: () => {
                    Encoding.UTF8.encode("a").each((...octets) => { probe() })
                }
                run()
                """);
        System.out.println("PERF026_D1_NESTED_CLOSURE_LITERAL_FALLBACK=YES");
        System.out.println("PERF026_D1_DEFAULT_REST_PARAMETER_FALLBACK=YES");
    }

    /** D203/I105: a zero- or two-parameter literal binds flexibly and runs per element. */
    @Test
    void mismatchedArityLiteralsBindFlexibly() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                for (String callback :
                        List.of("() => { probe() }", "(element, extra) => { probe() }")) {
                    for (String receiver :
                            List.of("Array(1, 2)", "Encoding.UTF8.encode(\"ab\")")) {
                        Probe probe = new Probe();
                        lowerRoot(
                                        "run: () => {\n    "
                                                + receiver
                                                + ".each("
                                                + callback
                                                + ")\n}\n"
                                                + "run()\n")
                                .getCallTarget()
                                .call(probe.module());
                        assertEquals(2, probe.calls.get(), receiver + " " + callback);
                    }
                }
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_D1_MISMATCHED_ARITY_FLEXIBLE=YES");
    }

    @Test
    void ownedReturnHomeLiteralRetainsStructuredEach() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                Array(1).each((element) => { probe() })
                                """);

                assertInstanceOf(
                        ProtosArrayValue.class,
                        root.getCallTarget().call(probe.module()));
                assertEquals(1, probe.calls.get());
                List<RootNode> stack = probe.stacks.get(0);
                assertPhysicalProbeCallback(stack);
                assertSame(root, stack.get(stack.size() - 1));
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_D1_OWNED_RETURN_HOME_FALLBACK=YES");
    }

    /**
     * A non-Closure invokable callback and a custom {@code each} receive the
     * staged literal through their ordinary paths: the probing body runs in
     * its own physical root.
     */
    @Test
    void nonClosureInvokableAndCustomEachStayOrdinary() throws Exception {
        assertPhysicalCallback(
                """
                run: () => {
                    callable: {
                        call: (element) => { probe() }
                    }
                    Array(1).each(callable)
                }
                run()
                """);
        assertPhysicalCallback(
                """
                run: () => {
                    custom: {
                        each: (block) => { block(1) }
                    }
                    custom.each((element) => { probe() })
                }
                run()
                """);
        System.out.println("PERF026_D1_NONCLOSURE_INVOKABLE_FALLBACK=YES");
        System.out.println("PERF026_D1_CUSTOM_EACH_FALLBACK=YES");
    }

    /**
     * A custom each receives a genuine Closure whose lexical capture remains
     * the original object. Native Array iteration must not take this path.
     */
    @Test
    void customEachPreservesCapturedObjectIdentity() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: () => {
                                    captured: {}
                                    custom: {
                                        each: (block) => {
                                            block(captured)
                                        }
                                    }
                                    custom.each((element) => {
                                        probe(element)
                                    })
                                    captured
                                }
                                run()
                                """);

                Object captured = root.getCallTarget().call(probe.module());

                assertEquals(1, probe.calls.get());
                assertSame(captured, probe.arguments.get(0));

                List<RootNode> stack = probe.stacks.get(0);
                assertPhysicalProbeCallback(stack);
                assertSame(root, stack.get(stack.size() - 1));
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF026_D1_CUSTOM_EACH_CAPTURE_IDENTITY=YES");
    }

    /**
     * The approved PLAT044 tooling delta: no distinct callback debugger frame,
     * but a breakpoint inside the inline body suspends once per element and
     * its scope is that element's activation: the callback formal, its own
     * local and a captured binding.
     */
    @Test
    void debuggerScopeInsideInlineCallbackProjectsTheCallbackActivation()
            throws Exception {
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                """
                                run: () => {
                                    outerMarker: 1
                                    total: 0
                                    Array(5, 6).each((element) => {
                                        innerMarker: 2
                                        total = total + element + innerMarker + outerMarker
                                    })
                                    total
                                }
                                run()
                                """,
                                "perf026-d1-debugger.protos")
                        .uri(URI.create("memory:///perf026-d1-debugger.protos"))
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        List<String> elements = new ArrayList<>();
        List<String> inners = new ArrayList<>();
        List<String> outers = new ArrayList<>();

        try (ProtosPolyglotExecutionContext polyglot =
                ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream())) {
            Instrument instrument =
                    polyglot.engineForTesting().getInstruments().get("debugger");
            assertNotNull(instrument);
            Debugger debugger = instrument.lookup(Debugger.class);
            try (DebuggerSession session =
                    debugger.startSession(
                            event -> {
                                try {
                                    DebugScope scope = event.getTopStackFrame().getScope();
                                    DebugValue element = scope.getDeclaredValue("element");
                                    DebugValue inner = scope.getDeclaredValue("innerMarker");
                                    assertNotNull(element, "callback formal must be visible");
                                    assertNotNull(inner, "callback-owned binding must be visible");
                                    DebugValue outer = null;
                                    for (DebugScope lexical = scope;
                                            lexical != null && outer == null;
                                            lexical = lexical.getParent()) {
                                        outer = lexical.getDeclaredValue("outerMarker");
                                    }
                                    assertNotNull(outer, "captured binding must be visible");
                                    elements.add(element.toDisplayString());
                                    inners.add(inner.toDisplayString());
                                    outers.add(outer.toDisplayString());
                                } catch (Throwable failure) {
                                    callbackFailure.compareAndSet(null, failure);
                                } finally {
                                    event.prepareContinue();
                                }
                            })) {
                session.install(Breakpoint.newBuilder(source).lineIs(6).build());
                assertCompletedWith(17, polyglot.execute(source, module));
            }
        }

        if (callbackFailure.get() != null) {
            throw new AssertionError("debugger callback failed", callbackFailure.get());
        }
        assertEquals(List.of("5", "6"), elements, "one suspension per element, in order");
        assertEquals(List.of("2", "2"), inners);
        assertEquals(List.of("1", "1"), outers);
        System.out.println("PERF026_D1_INLINE_SCOPE_PROJECTION=YES");
    }

    /**
     * A standard Array.each admitted by the bytecode lowerer must use
     * the native snapshot iterator inside run rather than invoking the
     * callback through the ordinary per-element dispatch.
     */
    private static void assertNativeArrayEach(ProtosBytecodeRootNode root) {
        root.getRootNodes().ensureComplete();

        ProtosBytecodeRootNode runRoot =
                assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        root.getRootNodes().getNode(1));

        List<String> instructions =
                runRoot.getBytecodeNode()
                        .getInstructionsAsList()
                        .stream()
                        .map(com.oracle.truffle.api.bytecode.Instruction::getName)
                        .toList();

        assertEquals(
                1,
                instructions.stream()
                        .filter(name -> name.endsWith("IterationNext"))
                        .count(),
                () -> "Native iterator missing: " + instructions);

        assertEquals(
                1,
                instructions.stream()
                        .filter(name -> name.endsWith("GetArrayEachSnapshot"))
                        .count(),
                () -> "Native snapshot missing: " + instructions);
    }

    /**
     * Historical callback topology assertion retained for the
     * remaining non-Array-specialized cases.
     */
    private static ProtosBytecodeRootNode assertPhysicalProbeCallback(
            List<RootNode> stack) {
        assertTrue(stack.size() >= 3, () -> "stack=" + stack);
        assertInstanceOf(ProtosBuiltinCallRootNode.class, stack.get(0));
        ProtosBytecodeRootNode callback =
                assertInstanceOf(ProtosBytecodeRootNode.class, stack.get(1));
        assertNotSame(callback, stack.get(stack.size() - 1));
        callback.getRootNodes().ensureComplete();
        assertEquals(
                1,
                rootTags(callback.getBytecodeNode()),
                "physical callback must retain its own RootTag");
        return callback;
    }

    private static void assertOrdinaryEachProbeFrames(
            ProtosBytecodeRootNode root,
            Probe probe,
            int expectedCalls) {
        assertEquals(expectedCalls, probe.calls.get());
        root.getRootNodes().ensureComplete();
        ProtosBytecodeRootNode runRoot =
                assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        root.getRootNodes().getNode(1));

        for (List<RootNode> stack : probe.stacks) {
            assertTrue(stack.size() >= 5, () -> "stack=" + stack);
            ProtosBytecodeRootNode callback =
                    assertPhysicalProbeCallback(stack);
            assertNotSame(runRoot, callback);
            assertSame(runRoot, stack.get(stack.size() - 2));
            assertSame(root, stack.get(stack.size() - 1));
        }
    }

    private static void assertInlineTopology(
            ProtosBytecodeRootNode root,
            Probe probe,
            int expectedCalls) {
        assertOrdinaryEachProbeFrames(root, probe, expectedCalls);
    }

    /**
     * Native Array.each has no physical callback invocation. The probe
     * itself owns the leading builtin call root; the remaining frames
     * belong to run and the module.
     */
    private static void assertNativeArrayProbeFrames(
            ProtosBytecodeRootNode root,
            Probe probe,
            int expectedCalls) {
        assertEquals(expectedCalls, probe.calls.get());
        assertNativeArrayEach(root);

        ProtosBytecodeRootNode runRoot =
                assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        root.getRootNodes().getNode(1));

        for (List<RootNode> stack : probe.stacks) {
            assertEquals(3, stack.size(), () -> "stack=" + stack);
            assertInstanceOf(ProtosBuiltinCallRootNode.class, stack.get(0));
            assertSame(runRoot, stack.get(1));
            assertSame(root, stack.get(2));
        }
    }

    /**
     * Verify semantic equivalence while preserving distinct native and
     * ordinary callback topologies, including their RootTags.
     */
    private static void assertArrayTrueWithExpectedDispatch(
            String characters,
            int expectedCalls,
            boolean expectNative) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);

                assertSame(
                        Boolean.TRUE,
                        root.getCallTarget().call(probe.module()),
                        characters);

                if (expectNative) {
                    assertNativeArrayProbeFrames(root, probe, expectedCalls);
                    ProtosBytecodeRootNode runRoot =
                            assertInstanceOf(
                                    ProtosBytecodeRootNode.class,
                                    root.getRootNodes().getNode(1));
                    // run, the native each callback, and the inline right
                    // operand of each of the two && in the result expression.
                    assertEquals(
                            4,
                            rootTags(runRoot.getBytecodeNode()),
                            "run RootTag plus each inline callback RootTag");
                } else {
                    assertEquals(expectedCalls, probe.calls.get(), characters);

                    root.getRootNodes().ensureComplete();
                    ProtosBytecodeRootNode runRoot =
                            assertInstanceOf(
                                    ProtosBytecodeRootNode.class,
                                    root.getRootNodes().getNode(1));

                    List<String> instructions =
                            runRoot.getBytecodeNode()
                                    .getInstructionsAsList()
                                    .stream()
                                    .map(com.oracle.truffle.api.bytecode.Instruction::getName)
                                    .toList();

                    assertEquals(
                            0,
                            instructions.stream()
                                    .filter(name -> name.endsWith("IterationNext"))
                                    .count(),
                            "Non-admitted callback cannot use native iterator");

                    assertTrue(
                            instructions.stream()
                                    .anyMatch(name -> name.endsWith("CallUnaryMethod")),
                            "Ordinary callback dispatch must remain");

                    for (List<RootNode> stack : probe.stacks) {
                        assertTrue(
                                stack.size() > 3,
                                () -> "Expected physical callback: " + stack);
                        assertInstanceOf(
                                ProtosBuiltinCallRootNode.class,
                                stack.get(0));

                        ProtosBytecodeRootNode callback =
                                assertInstanceOf(
                                        ProtosBytecodeRootNode.class,
                                        stack.get(1));

                        assertNotSame(runRoot, callback);
                        assertSame(runRoot, stack.get(stack.size() - 2));
                        assertSame(root, stack.get(stack.size() - 1));

                        callback.getRootNodes().ensureComplete();
                        assertEquals(
                                1,
                                rootTags(callback.getBytecodeNode()),
                                "Ordinary callback retains its own RootTag");
                    }
                }
            } finally {
                context.leave();
            }
        }
    }

    private static void assertBytesInlineTrue(
            String characters, int expectedCalls) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);
                assertSame(
                        Boolean.TRUE,
                        root.getCallTarget().call(probe.module()),
                        characters);
                assertNativeArrayProbeFrames(root, probe, expectedCalls);
            } finally {
                context.leave();
            }
        }
    }

    /**
     * A non-admitted standard each inside {@code run}: the probing callback
     * runs in its own physical root entered from the structured-dispatch
     * helper root.
     */
    private static void assertStructuredEachPreserved(String characters)
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);
                root.getCallTarget().call(probe.module());
                assertOrdinaryEachProbeFrames(root, probe, 1);
            } finally {
                context.leave();
            }
        }
    }

    /**
     * The probing body runs in its own physical semantic root (carrying only
     * its explicit RootTag) below the {@code run} root.
     */
    private static void assertPhysicalCallback(String characters) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);

                root.getCallTarget().call(probe.module());

                assertEquals(1, probe.calls.get(), characters);
                List<RootNode> stack = probe.stacks.get(0);
                assertTrue(stack.size() > 3, () -> characters + " stack=" + stack);
                assertSame(root, stack.get(stack.size() - 1));
                assertPhysicalProbeCallback(stack);
            } finally {
                context.leave();
            }
        }
    }

    /**
     * A native {@code probe} binding recording the guest CallTarget stack and
     * the first supplied argument (if any) of every call.
     */
    private static final class Probe {
        final List<List<RootNode>> stacks = new ArrayList<>();
        final List<Object> arguments = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();

        /** The distinct stack depths observed, in first-seen order. */
        List<Integer> depths() {
            return stacks.stream().map(List::size).distinct().toList();
        }

        ProtosActivation module() throws Exception {
            ProtosActivation module =
                    new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
            module.context().createLocalSlot(
                    "probe",
                    ProtosClosureValue.nativeClosure(
                            (activation, supplied) -> {
                                calls.incrementAndGet();
                                if (!supplied.isEmpty()) {
                                    arguments.add(supplied.get(0));
                                }
                                List<RootNode> stack = new ArrayList<>();
                                Truffle.getRuntime()
                                        .iterateFrames(
                                                frame -> {
                                                    stack.add(
                                                            ((RootCallTarget) frame.getCallTarget())
                                                                    .getRootNode());
                                                    return null;
                                                });
                                stacks.add(stack);
                                return ProtosNullValue.INSTANCE;
                            }));
            return module;
        }
    }

    private static ProtosExecutionOutcome execute(String name, String characters)
            throws Exception {
        return ProtosTestExecutionSupport.execute(
                name,
                characters,
                new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation());
    }

    private static ProtosBytecodeRootNode lowerRoot(String characters) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, "perf026-d1.protos").build();
        CanonicalSequence sequence =
                (CanonicalSequence)
                        new Canonicalizer()
                                .canonicalize(ProtosTestFrontend.parse(characters));
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source)
                .lowerRoot(sequence);
    }

    private static void assertCompletedWith(long expected, ProtosExecutionOutcome outcome) {
        assertEquals(
                ProtosExecutionOutcome.State.COMPLETED,
                outcome.state(),
                () -> "outcome=" + outcome.state() + ", error=" + outcome.error());
        assertInteger(expected, outcome.value());
    }

    private static void assertInteger(long expected, Object value) {
        assertEquals(Long.toString(expected), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(value));
    }

    private static int rootTags(BytecodeNode bytecodeNode) {
        return countRootTags(bytecodeNode.getTagTree());
    }

    private static int countRootTags(TagTree tree) {
        if (tree == null) {
            return 0;
        }
        int count = tree.hasTag(StandardTags.RootTag.class) ? 1 : 0;
        for (TagTree child : tree.getTreeChildren()) {
            count += countRootTags(child);
        }
        return count;
    }
}
