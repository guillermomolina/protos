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
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006B2D4BComposedSendReceiverTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void laterArgumentReplacesMethodBeforeSuspendingWithoutReplayingOperands() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                List<String> order = new ArrayList<>();
                ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
                Object a = new ProtosObjectValue(ProtosObjectValue.rootObject());
                Object b = new ProtosObjectValue(ProtosObjectValue.rootObject());
                receiver.createLocalSlot("capture", ProtosClosureValue.externalClosure((activation, supplied) -> {
                    throw new AssertionError("Selected the replaced method");
                }));
                ProtosClosureValue replacement = ProtosClosureValue.externalClosure((activation, supplied) -> {
                    order.add("replacement");
                    assertSame(receiver, activation.receiver());
                    assertSame(a, supplied.get(0));
                    assertSame(b, supplied.get(1));
                    return b;
                });
                module.context().createLocalSlot("entry", ProtosClosureValue.externalClosure((activation, supplied) -> {
                    order.add("receiver");
                    return receiver;
                }));
                module.context().createLocalSlot("first", ProtosClosureValue.externalClosure((activation, supplied) -> {
                    order.add("first");
                    return a;
                }));
                module.context().createLocalSlot("replace", ProtosClosureValue.externalClosure((activation, supplied) -> {
                    order.add("replace");
                    receiver.assignLocalSlot("capture", replacement);
                    return ProtosNullValue.INSTANCE;
                }));
                module.context().createLocalSlot("pause", yieldingClosure(language, module, b,
                        "late-selection-pause.protos", 1));
                Object pending = execute(language, module,
                        "entry().capture(first(), (() => { replace(); pause() })())",
                        "late-selection-suspension.protos");
                assertTrue(ProtosTailCallContinuation.isSuspended(pending));
                assertEquals(List.of("receiver", "first", "replace"), order);
                assertSame(b, ProtosTailCallContinuation.resume(pending, ProtosNullValue.INSTANCE));
                assertEquals(List.of("receiver", "first", "replace", "replacement"), order);
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void laterArgumentErrorPreventsMethodSelectionAfterItsEffect() {
        String core = java.nio.file.Path.of("protos", "lib", "core").toAbsolutePath().toString();
        try (Context context = Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", core).build()) {
            assertTrue(context.eval(ProtosLanguage.ID, """
                    expected: Error()
                    state: { receiver: 0; first: 0; later: 0; calls: 0 }
                    receiver: { capture: (a, b) => { state.calls = state.calls + 1 } }
                    entry: () => { state.receiver = state.receiver + 1; receiver }
                    first: () => { state.first = state.first + 1; {} }
                    later: () => {
                        state.later = state.later + 1
                        receiver.removeSlot("capture")
                        expected.signal()
                    }
                    caught: Error.handle(() => { entry().capture(first(), later()); null }, (e) => e)
                    (caught === expected) && (state.receiver == 1) && (state.first == 1) && (state.later == 1) && (state.calls == 0)
                    """).asBoolean());
        }
    }

    @Test
    void callResultCanBecomeMessageReceiver()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());

                receiver.createLocalSlot(
                        "pick",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> marker));
                module.context().createLocalSlot(
                        "entry",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> receiver));

                Object result =
                        execute(
                                language,
                                module,
                                "entry().pick()",
                                "perf006-b2d4b-call-derived-receiver.protos");

                assertSame(marker, result);
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_RECEIVER_FROM_CALL=PASS");
    }

    @Test
    void sendResultCanBecomeMessageReceiver()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue holder =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());

                receiver.createLocalSlot(
                        "pick",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> marker));
                holder.createLocalSlot(
                        "make",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> receiver));
                module.context().createLocalSlot("holder", holder);

                Object result =
                        execute(
                                language,
                                module,
                                "holder.make().pick()",
                                "perf006-b2d4b-send-derived-receiver.protos");

                assertSame(marker, result);
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_RECEIVER_FROM_SEND=PASS");
    }

    @Test
    void receiverEvaluatesBeforeArgumentsStrictlyOnce()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                List<String> order = new ArrayList<>();

                receiver.createLocalSlot(
                        "capture",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    order.add("invoke");
                                    return supplied.get(0);
                                }));
                module.context().createLocalSlot(
                        "entry",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    order.add("receiver");
                                    return receiver;
                                }));
                module.context().createLocalSlot(
                        "argument",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    order.add("argument");
                                    return marker;
                                }));

                Object result =
                        execute(
                                language,
                                module,
                                "entry().capture(argument())",
                                "perf006-b2d4b-order.protos");

                assertSame(marker, result);
                assertEquals(
                        List.of("receiver", "argument", "invoke"),
                        order);
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_RECEIVER_BEFORE_ARGUMENTS=PASS");
        System.out.println("PERF006_B2D4B_RECEIVER_ARGUMENTS_EXACTLY_ONCE=PASS");
    }

    @Test
    void laterArgumentSuspensionDoesNotReplayCompletedReceiver()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                AtomicInteger receiverCount = new AtomicInteger();
                AtomicInteger methodCount = new AtomicInteger();

                receiver.createLocalSlot(
                        "capture",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    methodCount.incrementAndGet();
                                    return supplied.get(0);
                                }));
                module.context().createLocalSlot(
                        "entry",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    receiverCount.incrementAndGet();
                                    return receiver;
                                }));
                module.context().createLocalSlot(
                        "argument",
                        yieldingClosure(
                                language,
                                module,
                                marker,
                                "perf006-b2d4b-suspending-argument.protos",
                                1));

                Object first =
                        execute(
                                language,
                                module,
                                "entry().capture(argument())",
                                "perf006-b2d4b-no-replay.protos");

                ContinuationResult continuation =
                        assertInstanceOf(
                                ContinuationResult.class,
                                first);
                assertEquals(1, receiverCount.get());
                assertEquals(0, methodCount.get());

                Object completed =
                        continuation.continueWith(
                                ProtosNullValue.INSTANCE);

                assertSame(marker, completed);
                assertEquals(1, receiverCount.get());
                assertEquals(1, methodCount.get());
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_RECEIVER_NO_REPLAY_ACROSS_ARGUMENT_SUSPENSION=PASS");
    }

    @Test
    void repeatedReceiverSuspensionKeepsSameReceiverActivation()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());

                receiver.createLocalSlot(
                        "pick",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> marker));
                module.context().createLocalSlot(
                        "entry",
                        yieldingClosure(
                                language,
                                module,
                                receiver,
                                "perf006-b2d4b-yielding-receiver.protos",
                                2));

                Object first =
                        execute(
                                language,
                                module,
                                "entry().pick()",
                                "perf006-b2d4b-receiver-suspension.protos");
                ContinuationResult outer1 =
                        assertInstanceOf(
                                ContinuationResult.class,
                                first);
                ContinuationResult receiver1 =
                        assertInstanceOf(
                                ContinuationResult.class,
                                outer1.getResult());
                ProtosActivation activation =
                        activationOf(receiver1);

                Object second =
                        outer1.continueWith(
                                ProtosNullValue.INSTANCE);
                ContinuationResult outer2 =
                        assertInstanceOf(
                                ContinuationResult.class,
                                second);
                ContinuationResult receiver2 =
                        assertInstanceOf(
                                ContinuationResult.class,
                                outer2.getResult());

                assertSame(
                        activation,
                        activationOf(receiver2));

                Object completed =
                        outer2.continueWith(
                                ProtosNullValue.INSTANCE);

                assertSame(marker, completed);
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_RECEIVER_SUSPENSION_COMPOSED=PASS");
        System.out.println("PERF006_B2D4B_RECEIVER_ACTIVATION_IDENTITY_NO_REPLAY=PASS");
    }

    @Test
    void defaultCanUseComposedMessageReceiver()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue marker =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue receiver =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());

                receiver.createLocalSlot(
                        "pick",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> marker));
                module.context().createLocalSlot(
                        "entry",
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> receiver));

                String characters =
                        "(value: entry().pick()) => { value }";
                Source source =
                        Source.newBuilder(
                                        ProtosLanguage.ID,
                                        characters,
                                        "perf006-b2d4b-default.protos")
                                .build();
                CanonicalClosure definition =
                        closureDefinition(characters);
                ProtosClosureValue owner =
                        semanticClosure(
                                definition,
                                ProtosClosureExecutionPlan.bytecode(
                                        definition,
                                        language,
                                        source),
                                module);
                ProtosActivation invocation =
                        ProtosActivation.forClosureInvocation(
                                owner,
                                List.of(),
                                module.prelude().orElseThrow(),
                                module.actorModuleState(),
                                module.currentModuleKey().orElse(null),
                                module.executionDomain());

                Object result =
                        new ProtosBytecodeClosureExecutionPlan(
                                        definition,
                                        language,
                                        source)
                                .executeActivation(invocation);

                assertSame(marker, result);
                // The body `{ value }` returns the default-bound value, which is
                // the guest evidence; the unobserved invocation Context keeps
                // its bindings frame-native and is not read from Java.
            } finally {
                context.leave();
            }
        }

        System.out.println("PERF006_B2D4B_DEFAULT_COMPOSED_SEND_RECEIVER=PASS");
    }

    @Test
    void defaultSendSpreadLowersAfterMigration()
            throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                String characters =
                        "(value: holder.capture(...items)) => { value }";
                CanonicalClosure definition =
                        closureDefinition(characters);
                Source source =
                        Source.newBuilder(
                                        ProtosLanguage.ID,
                                        characters,
                                        "perf006-b2d4b-default-send-spread-deferred.protos")
                                .build();

                new ProtosBytecodeClosureExecutionPlan(
                                                definition,
                                                language,
                                                source);
            } finally {
                context.leave();
            }
        }

        System.out.println(
                "PERF006_B2D4B_DEFAULT_SEND_SPREAD_LOWERING=PASS");
    }

    private static Object execute(
            ProtosLanguage language,
            ProtosActivation module,
            String characters,
            String sourceName)
            throws Exception {
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                characters,
                                sourceName)
                        .build();
        return new CanonicalToBytecodeLowerer(
                        language,
                        source)
                .lowerRoot(canonicalize(characters))
                .getCallTarget()
                .call(module);
    }

    private static ProtosClosureValue yieldingClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            Object finalValue,
            String sourceName,
            int yields)
            throws Exception {
        String characters = "() => { null }";
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                characters,
                                sourceName)
                        .build();
        CanonicalClosure definition =
                closureDefinition(characters);
        ProtosBytecodeRootNode root =
                yieldingRoot(
                        language,
                        source,
                        definition.body().span(),
                        finalValue,
                        yields);
        return semanticClosure(
                definition,
                ProtosClosureExecutionPlan.bytecode(
                        definition,
                        language,
                        source,
                        root),
                creator);
    }

    private static ProtosBytecodeRootNode yieldingRoot(
            ProtosLanguage language,
            Source source,
            SourceSpan span,
            Object finalValue,
            int yields) {
        boolean afterPublication = ProtosObjectValue.rootObject().isFrozen();
        BytecodeRootNodes<ProtosBytecodeRootNode> roots =
                ProtosBytecodeRootNodeGen.create(
                        language,
                        BytecodeConfig.DEFAULT,
                        builder -> {
                            builder.beginSource(source);
                            builder.beginSourceSection(
                                    span.startOffset(),
                                    span.length());
                            builder.beginRoot();
                            for (int i = 0; i < yields; i++) {
                                builder.beginYield();
                                builder.emitLoadArgument(0);
                                builder.endYield();
                            }
                            builder.beginReturn();
                            builder.emitLoadConstant(finalValue);
                            builder.endReturn();
                            builder.endRoot();
                            builder.endSourceSection();
                            builder.endSource();
                        });
        ProtosBytecodeRootNode root = roots.getNode(0);
        root.recordLoweredAfterStandardPublication(afterPublication);
        return root;
    }

    private static ProtosActivation activationOf(
            ContinuationResult continuation) {
        /*
         * Frame argument 0 holds the invocation's Closure header until its
         * activation is demanded; the runtime accessor publishes it once into
         * that same frame, so repeated reads after each suspension observe the
         * exact invocation identity without a fresh activation.
         */
        Object[] arguments = continuation.getFrame().getArguments();
        assertTrue(arguments.length > 0, "ContinuationResult frame has no invocation header");
        return ProtosFrameArguments.activation(arguments);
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

    private static CanonicalClosure closureDefinition(
            String characters) {
        return assertInstanceOf(
                CanonicalClosure.class,
                canonicalize(characters)
                        .expressions()
                        .get(0));
    }

    private static CanonicalSequence canonicalize(
            String characters) {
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
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());
        ProtosObjectValue bindings =
                new ProtosObjectValue(contextPrototype);
        bindings.createLocalSlot(
                "Context",
                contextPrototype);
        bindings.createLocalSlot(
                "Error",
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject()));
        bindings.createLocalSlot(
                "Array",
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject()));
        bindings.freeze();
        return new ProtosPrelude(
                        bindings,
                        contextPrototype)
                .newModuleActivation();
    }
}
