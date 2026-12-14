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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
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
 * PERF026-C1 (PLAT044 B′) focal evidence: a standard {@code whileTrue} whose
 * condition receiver and body argument are both eligible immediate literals is
 * sequenced in its semantic source root, and each fresh condition/body
 * activation runs inline with its own RootTag and projected tooling scope;
 * every non-admitted pair keeps the structured-dispatch while and its physical
 * callback roots.
 *
 * <p>Eligible sites are placed inside a Closure ({@code run}) because literals
 * at module top level own a fresh return home, a shape C1 keeps on the
 * structured path.
 */
final class ProtosPerf026C1WhileInlineCallbackTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void eligibleLiteralPairRunsAsLocalLoopInItsSourceRoot() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: () => {
                                    n: 0
                                    (() => {
                                        probe()
                                        n < 3
                                    }).whileTrue() {
                                        probe()
                                        n = n + 1
                                    }
                                }
                                run()
                                """);

                // D201: the last body result is the value of its final assignment.
                assertInteger(3, root.getCallTarget().call(probe.module()));

                assertEquals(7, probe.calls.get(), "four conditions and three bodies");
                assertEquals(List.of(2), probe.depths(), () -> "stacks=" + probe.stacks);
                ProtosBytecodeRootNode runRoot =
                        assertInstanceOf(
                                ProtosBytecodeRootNode.class,
                                probe.stacks.get(0).get(0));
                for (List<RootNode> stack : probe.stacks) {
                    assertSame(runRoot, stack.get(0));
                    assertSame(root, stack.get(1));
                }

                runRoot.getRootNodes().ensureComplete();
                assertEquals(
                        3,
                        rootTags(runRoot.getBytecodeNode()),
                        "explicit RootTag of run plus the condition and body RootTags");
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_WHILE_HELPER_ROOT_REMOVED=YES");
        System.out.println("PERF026_C1_WHILE_CALLBACK_ROOTS_REMOVED=YES");
        System.out.println("PERF026_C1_WHILE_INLINE_ROOTTAGS=YES");
        System.out.println("D201_INLINE_WHILE_TRUE_RETURNS_LAST_BODY=YES");
    }

    @Test
    void eligibleLiteralPairOfStandardWhileTrueRunsLocallyAndKeepsLastBodyResult() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: () => {
                                    n: 0
                                    (() => {
                                        probe()
                                        n < 3
                                    }).whileTrue() {
                                        probe()
                                        n = n + 1
                                    }
                                }
                                run()
                                """);

                assertInteger(3, root.getCallTarget().call(probe.module()));
                assertEquals(7, probe.calls.get(), "four conditions and three bodies");
                assertEquals(List.of(2), probe.depths(), () -> "stacks=" + probe.stacks);
            } finally {
                context.leave();
            }
        }
        System.out.println("D210_INLINE_WHILE_TRUE_KEEPS_LAST_BODY_RESULT=YES");
    }

    /**
     * D210 path equivalence: the inline local loop, the structured-dispatch
     * loop (dynamic condition) and an inline loop containing a genuine
     * nested Closure produce the same normal
     * whileTrue results.
     */
    @Test
    void inlineStructuredAndFallbackLoopsAgreeOnWhileTrueResults() throws Exception {
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(
                        "d210-path-equivalence.protos",
                        """
                        run: () => {
                            box: {}
                            n: 0
                            inlineTrue: (() => { n < 2 }).whileTrue() {
                                n = n + 1
                                box
                            }
                            n = 0
                            condition: () => { n < 2 }
                            structuredTrue: condition.whileTrue() {
                                n = n + 1
                                box
                            }
                            n = 0
                            fallbackTrue: (() => { n < 2 }).whileTrue() {
                                step: () => { 1 }
                                n = n + step()
                                box
                            }
                            other: {}
                            n = 0
                            inlineOther: (() => { n < 2 }).whileTrue() {
                                n = n + 1
                                other
                            }
                            n = 0
                            structuredOther: condition.whileTrue() {
                                n = n + 1
                                other
                            }
                            n = 0
                            fallbackOther: (() => { n < 2 }).whileTrue() {
                                step: () => { 1 }
                                n = n + step()
                                other
                            }
                            zeroTrue: (() => { false }).whileTrue() { box }
                            ((inlineTrue === box) &&
                                (structuredTrue === box) &&
                                (fallbackTrue === box) &&
                                (inlineOther === other) &&
                                (structuredOther === other) &&
                                (fallbackOther === other) &&
                                (zeroTrue === null)).ifTrueIfFalse(() => { 1 }, () => { 0 })
                        }
                        run()
                        """,
                        new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation());
        assertCompletedWith(1, outcome);
        System.out.println("D210_INLINE_STRUCTURED_FALLBACK_RESULTS_EQUAL=YES");
    }

    /**
     * I117-B / D210-Q2: contextual {@code while(condition) { body }} lowers to
     * the same ordinary {@code whileTrue} send as the explicit spelling, so it
     * takes whichever path ordinary selection admits for that shape.
     */
    @Test
    void contextualWhileTakesTheSamePathAsExplicitWhileTrue() throws Exception {
        String explicit =
                """
                run: () => {
                    n: 0
                    (() => n < 3).whileTrue() {
                        probe()
                        n = n + 1
                    }
                }
                run()
                """;
        String contextual =
                """
                run: () => {
                    n: 0
                    while(n < 3) {
                        probe()
                        n = n + 1
                    }
                }
                run()
                """;
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe explicitProbe = new Probe();
                assertInteger(
                        3,
                        lowerRoot(explicit).getCallTarget().call(explicitProbe.module()));
                Probe contextualProbe = new Probe();
                assertInteger(
                        3,
                        lowerRoot(contextual).getCallTarget().call(contextualProbe.module()));

                assertEquals(3, explicitProbe.calls.get(), "three explicit bodies");
                assertEquals(3, contextualProbe.calls.get(), "three contextual bodies");
                assertEquals(
                        explicitProbe.depths(),
                        contextualProbe.depths(),
                        () -> "explicit=" + explicitProbe.stacks
                                + " contextual=" + contextualProbe.stacks);
            } finally {
                context.leave();
            }
        }
        System.out.println("I117B_CONTEXTUAL_WHILE_SAME_PATH_AS_WHILE_TRUE=YES");
    }

    @Test
    void contextualWhileMatchesExplicitWhileTrueEvaluationCountsAndResult() throws Exception {
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(
                        "i117b-contextual-while.protos",
                        """
                        run: () => {
                            box: {}
                            conditions: 0
                            bodies: 0
                            n: 0
                            check: () => {
                                conditions = conditions + 1
                                n < 3
                            }
                            explicitResult: (() => check()).whileTrue() {
                                bodies = bodies + 1
                                n = n + 1
                                box
                            }
                            explicitCounts: (conditions * 100) + (bodies * 10) + n
                            conditions = 0
                            bodies = 0
                            n = 0
                            contextualResult: while(check()) {
                                bodies = bodies + 1
                                n = n + 1
                                box
                            }
                            contextualCounts: (conditions * 100) + (bodies * 10) + n
                            zero: while(false) { box }
                            ((explicitResult === box) &&
                                (contextualResult === box) &&
                                (explicitCounts == 433) &&
                                (contextualCounts == 433) &&
                                (zero === null)).ifTrueIfFalse(() => { 1 }, () => { 0 })
                        }
                        run()
                        """,
                        new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation());
        assertCompletedWith(1, outcome);
        System.out.println("I117B_CONTEXTUAL_WHILE_COUNTS_AND_RESULT_EQUAL=YES");
    }

    @Test
    void dynamicConditionRetainsStructuredWhile() throws Exception {
        assertStructuredWhilePreserved(
                """
                run: () => {
                    n: 0
                    condition: () => {
                        probe()
                        n < 1
                    }
                    condition.whileTrue() {
                        n = n + 1
                    }
                }
                run()
                """);
        System.out.println("PERF026_C1_DYNAMIC_CONDITION_FALLBACK=YES");
    }

    @Test
    void dynamicBodyRetainsStructuredWhile() throws Exception {
        assertStructuredWhilePreserved(
                """
                run: () => {
                    n: 0
                    body: () => {
                        probe()
                        n = n + 1
                    }
                    (() => { n < 1 }).whileTrue(body)
                }
                run()
                """);
        System.out.println("PERF026_C1_DYNAMIC_BODY_FALLBACK=YES");
    }

    @Test
    void nestedClosureLiteralKeepsOnlyItsOwnPhysicalRoot() throws Exception {
        String characters = """
                run: () => {
                    n: 0
                    (() => { n < 1 }).whileTrue() {
                        probe()
                        step: () => { 1 }
                        n = n + step()
                    }
                }
                run()
                """;

        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);

                assertInteger(1, root.getCallTarget().call(probe.module()));
                assertEquals(1, probe.calls.get());

                List<RootNode> bodyStack = probe.stacks.get(0);
                assertEquals(2, bodyStack.size(), bodyStack::toString);

                ProtosBytecodeRootNode runRoot =
                        assertInstanceOf(
                                ProtosBytecodeRootNode.class,
                                bodyStack.get(0));

                assertSame(root, bodyStack.get(1));
                assertTrue(runRoot.isSemanticActivationRoot());

                runRoot.getRootNodes().ensureComplete();
                assertEquals(3, rootTags(runRoot.getBytecodeNode()));

                String literal = "() => { 1 }";
                int literalStart = characters.indexOf(literal);
                int literalEnd = literalStart + literal.length();

                assertTrue(literalStart >= 0);

                List<ProtosBytecodeRootNode> stepRoots =
                        root.getRootNodes().getNodes().stream()
                                .map(ProtosBytecodeRootNode.class::cast)
                                .filter(candidate -> candidate != root)
                                .filter(candidate -> candidate != runRoot)
                                .filter(candidate -> candidate.isSemanticActivationRoot())
                                .filter(candidate -> {
                                    var section = candidate.getBytecodeNode()
                                            .getSourceSection();
                                    return section != null
                                            && section.isAvailable()
                                            && section.getCharLength() > 0
                                            && section.getCharIndex() >= literalStart
                                            && section.getCharEndIndex() <= literalEnd
                                            && section.getCharacters().toString().contains("1");
                                })
                                .toList();

                assertEquals(1, stepRoots.size(), stepRoots::toString);

                ProtosBytecodeRootNode stepRoot = stepRoots.getFirst();
                assertNotSame(runRoot, stepRoot);
                assertEquals(1, rootTags(stepRoot.getBytecodeNode()));
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF080_WHILE_NESTED_CLOSURE_INLINE_BODY=YES");
        System.out.println("PERF080_WHILE_GENUINE_NESTED_ROOT=YES");
    }

    @Test
    void moduleLiteralsWithoutReturnInlineIntoModuleRoot() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                n: 0
                                (() => { n < 1 }).whileTrue() {
                                    probe()
                                    n = n + 1
                                }
                                """);

                assertInteger(1, root.getCallTarget().call(probe.module()));
                // Neither literal contains a return, so neither can observe a
                // ReturnHome; their module-binding accesses are statically
                // proven, so the loop and both bodies run in the module root.
                assertEquals(List.of(1), probe.depths(), () -> "stacks=" + probe.stacks);
                assertSame(root, probe.stacks.get(0).get(0));
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_MODULE_LITERAL_INLINE=YES");
    }

    @Test
    void nonWhileSelectionOfLiteralPairStaysOrdinary() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: () => {
                                    (() => {
                                        probe()
                                        1
                                    }).ensure(() => { 2 })
                                }
                                run()
                                """);

                assertInteger(1, root.getCallTarget().call(probe.module()));
                assertEquals(1, probe.calls.get());
                // callback, structured helper, the native ensure, run, module.
                assertEquals(List.of(5), probe.depths(), () -> "stacks=" + probe.stacks);
                assertFalse(
                        assertInstanceOf(ProtosBytecodeRootNode.class, probe.stacks.get(0).get(1))
                                .isSemanticActivationRoot());
                assertEquals(
                        "ProtosBuiltinCallRootNode",
                        probe.stacks.get(0).get(2).getClass().getSimpleName());
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_NON_WHILE_SELECTION_ORDINARY=YES");
    }

    @Test
    void inlineLoopKeepsCaptureNonLocalReturnAndFreshActivations() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe nonLocalReturn = new Probe();
                assertInteger(
                        42,
                        lowerRoot(
                                        """
                                        run: () => {
                                            (() => { true }).whileTrue() {
                                                probe()
                                                ^41
                                            }
                                            100
                                        }
                                        run() + 1
                                        """)
                                .getCallTarget()
                                .call(nonLocalReturn.module()));
                assertEquals(List.of(2), nonLocalReturn.depths());

                Probe capture = new Probe();
                assertInteger(
                        5,
                        lowerRoot(
                                        """
                                        run: () => {
                                            n: 0
                                            (() => { n < 5 }).whileTrue() {
                                                probe()
                                                n = n + 1
                                            }
                                            n
                                        }
                                        run()
                                        """)
                                .getCallTarget()
                                .call(capture.module()));
                assertEquals(5, capture.calls.get());
                assertEquals(List.of(2), capture.depths());

                Probe activation = new Probe();
                assertSame(
                        Boolean.TRUE,
                        lowerRoot(
                                        """
                                        run: () => {
                                            outer: context
                                            conditionContext: null
                                            previous: null
                                            current: null
                                            n: 0
                                            (() => {
                                                conditionContext = context
                                                n < 2
                                            }).whileTrue() {
                                                probe()
                                                previous = current
                                                current = context
                                                n = n + 1
                                            }
                                            (previous !== current) && (current !== outer) && (current !== conditionContext)
                                        }
                                        run()
                                        """)
                                .getCallTarget()
                                .call(activation.module()));
                assertEquals(List.of(2), activation.depths());
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_NLR_PRESERVED=YES");
        System.out.println("PERF026_C1_CAPTURE_BY_REFERENCE_PRESERVED=YES");
        System.out.println("PERF026_C1_FRESH_ACTIVATION_PER_ITERATION=YES");
    }

    @Test
    void strictConditionAndBodyErrorKeepLoopAuthority() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe nonBoolean = new Probe();
                assertInteger(
                        42,
                        lowerRoot(
                                        """
                                        run: () => {
                                            (() => { 1 }).whileTrue() {
                                                probe()
                                            }
                                        }
                                        Error.handle(() => { run() }, (caught) => { 42 })
                                        """)
                                .getCallTarget()
                                .call(nonBoolean.module()));
                assertEquals(0, nonBoolean.calls.get(), "invalid condition skips the body");

                Probe bodyError = new Probe();
                assertInteger(
                        42,
                        lowerRoot(
                                        """
                                        run: () => {
                                            (() => {
                                                probe()
                                                true
                                            }).whileTrue() {
                                                Error().signal()
                                            }
                                        }
                                        Error.handle(() => { run() }, (caught) => { 42 })
                                        """)
                                .getCallTarget()
                                .call(bodyError.module()));
                assertEquals(1, bodyError.calls.get(), "no condition activation after a body Error");
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_STRICT_BOOLEAN_CONDITION_PRESERVED=YES");
        System.out.println("PERF026_C1_BODY_ERROR_STOPS_LOOP=YES");
    }

    @Test
    void conditionAndBodySuspensionResumeInsideTheLocalLoop() throws Exception {
        ProtosExecutionOutcome outcome =
                ProtosTestExecutionSupport.execute(
                        "perf026-c1-suspension.protos",
                        """
                        run: () => {
                            limit: (() => { 3 }).future()
                            step: (() => { 1 }).future()
                            n: 0
                            (() => { n < limit.value() }).whileTrue() {
                                n = n + step.value()
                            }
                            n
                        }
                        run()
                        """,
                        new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation());
        assertCompletedWith(3, outcome);
        System.out.println("PERF026_C1_CONDITION_SUSPENSION_PRESERVED=YES");
        System.out.println("PERF026_C1_BODY_SUSPENSION_PRESERVED=YES");
    }

    /**
     * The approved PLAT044 tooling delta: no distinct callback debugger frame,
     * but a breakpoint inside the inline body suspends once per iteration and
     * its scope is the body activation (its own binding plus captured ones).
     */
    @Test
    void debuggerScopeInsideInlineBodyProjectsTheBodyActivation() throws Exception {
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                """
                                run: () => {
                                    outerMarker: 1
                                    n: 0
                                    (() => { n < 2 }).whileTrue() {
                                        innerMarker: 2
                                        n = n + innerMarker + outerMarker
                                    }
                                    n
                                }
                                run()
                                """,
                                "perf026-c1-debugger.protos")
                        .uri(URI.create("memory:///perf026-c1-debugger.protos"))
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        AtomicReference<String> inner = new AtomicReference<>();
        AtomicReference<String> outer = new AtomicReference<>();
        AtomicInteger suspensions = new AtomicInteger();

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
                                    suspensions.incrementAndGet();
                                    DebugScope scope = event.getTopStackFrame().getScope();
                                    DebugValue innerValue = scope.getDeclaredValue("innerMarker");
                                    DebugValue outerValue = scope.getDeclaredValue("outerMarker");
                                    assertNotNull(innerValue, "body-owned binding must be visible");
                                    assertNotNull(outerValue, "captured binding must be visible");
                                    inner.set(innerValue.toDisplayString());
                                    outer.set(outerValue.toDisplayString());
                                } catch (Throwable failure) {
                                    callbackFailure.compareAndSet(null, failure);
                                } finally {
                                    event.prepareContinue();
                                }
                            })) {
                session.install(Breakpoint.newBuilder(source).lineIs(6).build());
                assertCompletedWith(3, polyglot.execute(source, module));
            }
        }

        if (callbackFailure.get() != null) {
            throw new AssertionError("debugger callback failed", callbackFailure.get());
        }
        assertEquals(1, suspensions.get(), "one body iteration, one breakpoint suspension");
        assertEquals("2", inner.get());
        assertEquals("1", outer.get());
        System.out.println("PERF026_C1_WHILE_INLINE_SCOPE_PROJECTION=YES");
    }

    /**
     * Comparison and arithmetic share one root: every numeric operation keeps
     * its own temporaries, so a Boolean comparison result and a Long sum never
     * alias. One and eight iterations, with exact evaluation counts.
     */
    @Test
    void comparisonAndArithmeticShareOneInlineRoot() throws Exception {
        assertInlineNumericLoop(
                """
                run: () => {
                    i: 0
                    (() => {
                        probe()
                        i < 1
                    }).whileTrue() {
                        probe()
                        i = i + 1
                    }
                    i
                }
                run()
                """,
                1, 3, 3);
        assertInlineNumericLoop(
                """
                run: () => {
                    i: 0
                    (() => {
                        probe()
                        i < 8
                    }).whileTrue() {
                        probe()
                        i = i + 1
                    }
                    i
                }
                run()
                """,
                8, 17, 3);
        System.out.println("PERF026_C1_NUMERIC_TEMPORARIES_ONE_AND_EIGHT=YES");
    }

    @Test
    void consecutiveInlineLoopsReuseTheSameLexicalBindings() throws Exception {
        assertInlineNumericLoop(
                """
                run: () => {
                    n: 0
                    total: 0
                    (() => {
                        probe()
                        n < 2
                    }).whileTrue() {
                        probe()
                        total = total + n
                        n = n + 1
                    }
                    n = 0
                    (() => {
                        probe()
                        n < 3
                    }).whileTrue() {
                        probe()
                        total = total + n
                        n = n + 1
                    }
                    total
                }
                run()
                """,
                // 0 + 1, then 0 + 1 + 2; (3 + 2) and (4 + 3) evaluations.
                4, 12, 5);
        System.out.println("PERF026_C1_CONSECUTIVE_NUMERIC_LOOPS=YES");
    }

    @Test
    void nestedLoopsAccumulateArithmeticExactly() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root =
                        lowerRoot(
                                """
                                run: () => {
                                    i: 0
                                    acc: 0
                                    (() => { i < 3 }).whileTrue() {
                                        j: 0
                                        (() => { j < 2 }).whileTrue() {
                                            probe()
                                            acc = acc + i + j
                                            j = j + 1
                                        }
                                        i = i + 1
                                    }
                                    acc
                                }
                                run()
                                """);
                // (0 + 1) + (1 + 2) + (2 + 3)
                assertInteger(9, root.getCallTarget().call(probe.module()));
                assertEquals(6, probe.calls.get(), "three outer by two inner bodies");
            } finally {
                context.leave();
            }
        }
        System.out.println("PERF026_C1_NESTED_NUMERIC_LOOPS=YES");
    }

    @Test
    void conditionCountsItsEvaluationsAndTerminatesNormally() throws Exception {
        assertInlineNumericLoop(
                """
                run: () => {
                    evaluations: 0
                    n: 0
                    (() => {
                        evaluations = evaluations + 1
                        n < 4
                    }).whileTrue() {
                        probe()
                        n = n + 1
                    }
                    evaluations * 10 + n
                }
                run()
                """,
                54, 4, 3);
        System.out.println("PERF026_C1_CONDITION_EVALUATION_COUNT=YES");
    }

    @Test
    void lastBodyValueIsTheWhileTrueResult() throws Exception {
        assertInlineNumericLoop(
                """
                run: () => {
                    n: 0
                    r: (() => { n < 3 }).whileTrue() {
                        probe()
                        n = n + 1
                        n * 2
                    }
                    r
                }
                run()
                """,
                6, 3, 3);
        System.out.println("PERF026_C1_LAST_NUMERIC_BODY_VALUE=YES");
    }

    @Test
    void discardedBodyResultKeepsCounterReadableAfterTheLoop() throws Exception {
        assertInlineNumericLoop(
                """
                run: () => {
                    n: 0
                    count: 0
                    (() => { n < 5 }).whileTrue() {
                        probe()
                        count = count + 1
                        n = n + 1
                    }
                    count
                }
                run()
                """,
                5, 5, 3);
        System.out.println("PERF026_C1_DISCARDED_NUMERIC_BODY=YES");
    }

    /**
     * Every probe call sees run's own root directly below it (the inline
     * loop runs in its source root), and run's tag tree holds its own RootTag
     * plus one per inline condition and body.
     */
    private static void assertInlineNumericLoop(
            String characters, long expected, int probeCalls, int runRootTags)
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);

                assertInteger(expected, root.getCallTarget().call(probe.module()));
                assertEquals(probeCalls, probe.calls.get(), characters);
                assertEquals(List.of(2), probe.depths(), () -> characters + " stacks=" + probe.stacks);
                ProtosBytecodeRootNode runRoot =
                        assertInstanceOf(
                                ProtosBytecodeRootNode.class,
                                probe.stacks.get(0).get(0));
                for (List<RootNode> stack : probe.stacks) {
                    assertSame(runRoot, stack.get(0));
                    assertSame(root, stack.get(1));
                }
                runRoot.getRootNodes().ensureComplete();
                assertEquals(runRootTags, rootTags(runRoot.getBytecodeNode()), characters);
            } finally {
                context.leave();
            }
        }
    }

    /**
     * A non-admitted pair inside {@code run}: the probing callback runs in its
     * own physical root, invoked by the loop in run's own root.
     */
    private static void assertStructuredWhilePreserved(String characters) throws Exception {
        assertStructuredWhilePreserved(characters, 1);
    }

    /** As above; {@code callbackRootTags} counts the callback's own inline sites. */
    private static void assertStructuredWhilePreserved(
            String characters, int callbackRootTags) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosBytecodeRootNode root = lowerRoot(characters);

                // Every preserved shape runs exactly one body ending in n = 1 (D201).
                assertInteger(1, root.getCallTarget().call(probe.module()));

                // The loop runs in run's own bytecode, which invokes the
                // non-admitted callback directly: callback, run, module.
                assertEquals(List.of(3), probe.depths(), () -> characters + " stacks=" + probe.stacks);
                List<RootNode> stack = probe.stacks.get(0);
                ProtosBytecodeRootNode callback =
                        assertInstanceOf(ProtosBytecodeRootNode.class, stack.get(0));
                ProtosBytecodeRootNode loopRoot =
                        assertInstanceOf(ProtosBytecodeRootNode.class, stack.get(1));
                assertTrue(loopRoot.isSemanticActivationRoot(), characters);
                assertNotSame(callback, loopRoot, characters);
                assertSame(root, stack.get(2));

                callback.getRootNodes().ensureComplete();
                assertEquals(callbackRootTags, rootTags(callback.getBytecodeNode()), characters);
            } finally {
                context.leave();
            }
        }
    }

    /** A native {@code probe} binding recording, below its own native root, the guest CallTarget stack of every call. */
    private static final class Probe {
        final List<List<RootNode>> stacks = new ArrayList<>();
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
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                calls.incrementAndGet();
                                List<RootNode> stack = new ArrayList<>();
                                Truffle.getRuntime()
                                        .iterateFrames(
                                                frame -> {
                                                    stack.add(
                                                            ((RootCallTarget) frame.getCallTarget())
                                                                    .getRootNode());
                                                    return null;
                                                });
                                // The probe's own native root is the first physical
                                // frame; the guest stack below it is recorded.
                                assertEquals(
                                        "ProtosBuiltinCallRootNode",
                                        stack.get(0).getClass().getSimpleName(),
                                        () -> "stack=" + stack);
                                stacks.add(List.copyOf(stack.subList(1, stack.size())));
                                return ProtosNullValue.INSTANCE;
                            }));
            return module;
        }
    }

    private static ProtosBytecodeRootNode lowerRoot(String characters) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, "perf026-c1.protos").build();
        CanonicalSequence sequence =
                (CanonicalSequence)
                        new Canonicalizer()
                                .canonicalize(new ProtosParser(characters).parseProgram());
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
