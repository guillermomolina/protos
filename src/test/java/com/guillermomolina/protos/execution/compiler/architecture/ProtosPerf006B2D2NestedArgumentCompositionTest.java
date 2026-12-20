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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006B2D2NestedArgumentCompositionTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void nestedBodyArgumentsEvaluateLeftToRightExactlyOnce() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue firstValue =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue secondValue =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue recorder =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                List<String> order = new ArrayList<>();
                AtomicReference<List<?>> captured = new AtomicReference<>();

                recorder.createLocalSlot(
                        "first",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    order.add("first");
                                    return firstValue;
                                }));
                recorder.createLocalSlot(
                        "second",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    order.add("second");
                                    return secondValue;
                                }));
                receiver.createLocalSlot(
                        "capture",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    captured.set(List.copyOf(supplied));
                                    return supplied.get(1);
                                }));
                module.context().createLocalSlot("recorder", recorder);
                module.context().createLocalSlot("receiver", receiver);
                module.context().createLocalSlot(
                        "first",
                        sourceClosure(
                                language,
                                module,
                                "() => { recorder.first() }",
                                "perf006-b2d2-first.protos"));
                module.context().createLocalSlot(
                        "second",
                        sourceClosure(
                                language,
                                module,
                                "() => { recorder.second() }",
                                "perf006-b2d2-second.protos"));

                Object result =
                        execute(
                                language,
                                module,
                                "receiver.capture(first(), second())",
                                "perf006-b2d2-order.protos");

                assertSame(secondValue, result);
                assertEquals(List.of("first", "second"), order);
                assertEquals(2, captured.get().size());
                assertSame(firstValue, captured.get().get(0));
                assertSame(secondValue, captured.get().get(1));
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D2_NESTED_ARGUMENTS=PASS");
        System.out.println("PERF006_B2D2_ARGUMENT_ORDER_EXACTLY_ONCE=PASS");
    }




    @Test
    void composedDiscardKeepsEffectsErrorsAndNonNumericResults() {
        String core = java.nio.file.Path.of("protos", "lib", "core").toAbsolutePath().toString();
        try (Context context = Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", core).build()) {
            assertTrue(context.eval(ProtosLanguage.ID, """
                    marker: {}
                    state: { reads: 0; calls: 0 }
                    receiver: { consume: (value) => {
                        state.calls = state.calls + 1
                        value
                    } }
                    values: { at: (index) => { state.reads = state.reads + 1; marker } }
                    run: () => { receiver.consume(values[0]); null }
                    run()
                    ok: (state.reads == 1) && (state.calls == 1)
                    result: receiver.consume(values[0])
                    ok = ok && (result === marker) && (state.reads == 2) && (state.calls == 2)
                    values.at = (index) => { state.reads = state.reads + 1; Error().signal() }
                    failed: Error.handle(() => { run(); false }, (caught) => true)
                    ok = ok && failed && (state.reads == 3) && (state.calls == 2)
                    values.at = (index) => { state.reads = state.reads + 1; marker }
                    receiver.consume = (value) => { state.calls = state.calls + 1; Error().signal() }
                    failed = Error.handle(() => { run(); false }, (caught) => true)
                    ok && failed && (state.reads == 4) && (state.calls == 3)
                    """).asBoolean());
        }
    }

    private static Object execute(
            ProtosLanguage language,
            ProtosActivation module,
            String characters,
            String sourceName)
            throws Exception {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, sourceName)
                        .build();
        return new CanonicalToBytecodeLowerer(language, source)
                .lowerRoot(canonicalize(characters))
                .getCallTarget()
                .call(module);
    }


    @Test
    void generalCallLaterArgumentErrorPreventsInvocation() {
        String core = java.nio.file.Path.of("protos", "lib", "core").toAbsolutePath().toString();
        try (Context context = Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", core).build()) {
            assertTrue(context.eval(ProtosLanguage.ID, """
                    expected: Error()
                    state: { effects: 0; calls: 0 }
                    target: (a, b, c) => { state.calls = state.calls + 1 }
                    first: () => { state.effects = state.effects + 1; {} }
                    later: () => { state.effects = state.effects + 1; expected.signal() }
                    caught: Error.handle(() => { target(first(), later(), first()); null }, (e) => e)
                    (caught === expected) && (state.effects == 2) && (state.calls == 0)
                    """).asBoolean());
        }
    }


    private static ProtosClosureValue sourceClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            String characters,
            String sourceName)
            throws Exception {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, sourceName)
                        .build();
        CanonicalClosure definition = closureDefinition(characters);
        return semanticClosure(
                definition,
                ProtosClosureExecutionPlan.bytecode(
                        definition,
                        language,
                        source),
                creator);
    }



    private static ProtosClosureValue semanticClosure(
            CanonicalClosure definition,
            ProtosClosureExecutionPlan plan,
            ProtosActivation creator) {
        return new ProtosClosureValue(
                definition,
                creator.lexicalContextsForClosureCapture(),
                creator.receiver(),
                creator.methodHome().orElse(null),
                creator.returnHome().orElse(null),
                creator.prelude().orElseThrow(),
                plan);
    }

    private static CanonicalClosure closureDefinition(String characters) {
        return assertInstanceOf(
                CanonicalClosure.class,
                canonicalize(characters).expressions().get(0));
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer()
                        .canonicalize(
                                new ProtosParser(characters)
                                        .parseProgram());
    }

    private static ProtosActivation moduleActivation() {
        synchronized (ProtosObjectValue.rootObject()) {
            ProtosStandardObjectProtocol.install();
        }
        ProtosObjectValue contextPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue bindings =
                new ProtosObjectValue(contextPrototype);
        bindings.createLocalSlot("Context", contextPrototype);
        bindings.createLocalSlot(
                "Error",
                new ProtosObjectValue(ProtosObjectValue.rootObject()));
        bindings.createLocalSlot(
                "Array",
                new ProtosObjectValue(ProtosObjectValue.rootObject()));
        bindings.freeze();
        return new ProtosPrelude(bindings, contextPrototype)
                .newModuleActivation();
    }
}
