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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.callables.ProtosSuspensionCapableNativeClosureBody;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006B3CSuspensionCapableNativeLeafTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    static final class Dependency implements ProtosTask.WaitDependency {}

    @Test
    void capabilityProvenanceSurvivesOrdinaryMethodBinding() {
        ProtosClosureValue closure =
                ProtosClosureValue.suspensionCapableExternalClosure(
                        (activation, supplied) -> ProtosNullValue.INSTANCE,
                        (activation, supplied) -> ProtosNullValue.INSTANCE);
        Object receiver =
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());
        ProtosObjectValue home =
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());

        ProtosClosureValue bound =
                closure.bindMethod(
                        receiver,
                        home);

        Object originalBody =
                closure.nativeBody().orElseThrow();
        Object reboundBody =
                bound.nativeBody().orElseThrow();
        assertSame(
                originalBody,
                reboundBody,
                "method binding must preserve exact native implementation provenance");
        assertInstanceOf(
                ProtosSuspensionCapableNativeClosureBody.class,
                reboundBody);

        System.out.println(
                "PERF006_B3C_CAPABILITY_PROVENANCE_REBINDING=PASS");
    }

    @Test
    void nonTaskBytecodeInvocationUsesOnlyOrdinaryNativeEntry()
            throws Exception {
        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosObjectValue ordinaryValue =
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject());
                ProtosObjectValue continuationValue =
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject());
                AtomicInteger ordinaryCalls = new AtomicInteger();
                AtomicInteger continuationCalls = new AtomicInteger();

                ProtosClosureValue leaf =
                        ProtosClosureValue.suspensionCapableExternalClosure(
                                (activation, supplied) -> {
                                    ordinaryCalls.incrementAndGet();
                                    return ordinaryValue;
                                },
                                (activation, supplied) -> {
                                    continuationCalls.incrementAndGet();
                                    return continuationValue;
                                });
                module.context().createLocalSlot(
                        "leaf",
                        leaf);

                Object result =
                        lowerRoot(
                                        language,
                                        "leaf()",
                                        "perf006-b3c-nontask.protos")
                                .getCallTarget()
                                .call(module);

                assertSame(
                        ordinaryValue,
                        result);
                assertEquals(
                        1,
                        ordinaryCalls.get());
                assertEquals(
                        0,
                        continuationCalls.get());
            } finally {
                context.leave();
            }
        }

        System.out.println(
                "PERF006_B3C_NON_TASK_NATIVE_FAST_PATH=PASS");
    }

    @Test
    void taskBackedCapabilityMayCompleteSynchronouslyWithoutYield()
            throws Exception {
        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosTask task = attachTaskIdentity(module);
                ProtosObjectValue value =
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject());
                AtomicInteger ordinaryCalls = new AtomicInteger();
                AtomicInteger continuationCalls = new AtomicInteger();
                AtomicReference<ProtosTask> seenTask =
                        new AtomicReference<>();

                ProtosClosureValue leaf =
                        ProtosClosureValue.suspensionCapableExternalClosure(
                                (activation, supplied) -> {
                                    ordinaryCalls.incrementAndGet();
                                    return ProtosNullValue.INSTANCE;
                                },
                                (activation, supplied) -> {
                                    continuationCalls.incrementAndGet();
                                    seenTask.set(
                                            activation.task().orElseThrow());
                                    return value;
                                });
                module.context().createLocalSlot(
                        "leaf",
                        leaf);

                Object result =
                        lowerRoot(
                                        language,
                                        "leaf()",
                                        "perf006-b3c-task-immediate.protos")
                                .getCallTarget()
                                .call(module);

                assertSame(
                        value,
                        result);
                assertSame(
                        task,
                        seenTask.get());
                assertEquals(
                        0,
                        ordinaryCalls.get());
                assertEquals(
                        1,
                        continuationCalls.get());
            } finally {
                context.leave();
            }
        }

        System.out.println(
                "PERF006_B3C_TASK_CAPABILITY_SYNCHRONOUS_FAST_PATH=PASS");
    }

    @Test
    void taskBackedNativeSuspensionBecomesCPrimeLeafAndResumesWithoutReplay()
            throws Exception {
        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosTask task = attachTaskIdentity(module);
                Dependency dependency = new Dependency();
                ProtosObjectValue completed =
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject());
                AtomicInteger ordinaryCalls = new AtomicInteger();
                AtomicInteger continuationCalls = new AtomicInteger();
                AtomicInteger resumerCalls = new AtomicInteger();
                AtomicReference<ProtosTask> seenTask =
                        new AtomicReference<>();
                AtomicReference<ProtosNativeSuspension> descriptor =
                        new AtomicReference<>();

                ProtosClosureValue leaf =
                        ProtosClosureValue.suspensionCapableExternalClosure(
                                (activation, supplied) -> {
                                    ordinaryCalls.incrementAndGet();
                                    return ProtosNullValue.INSTANCE;
                                },
                                (activation, supplied) -> {
                                    continuationCalls.incrementAndGet();
                                    seenTask.set(
                                            activation.task().orElseThrow());
                                    ProtosNativeSuspension pending =
                                            ProtosNativeSuspension.pending(
                                                    dependency,
                                                    () -> {
                                                        resumerCalls.incrementAndGet();
                                                        return completed;
                                                    });
                                    descriptor.set(pending);
                                    return pending;
                                });
                module.context().createLocalSlot(
                        "leaf",
                        leaf);

                Object first =
                        lowerRoot(
                                        language,
                                        // I112: a final call is terminal; keep the composed chain.
                                        "result: leaf()\nresult",
                                        "perf006-b3c-leaf-suspension.protos")
                                .getCallTarget()
                                .call(module);

                ContinuationResult continuation =
                        assertInstanceOf(
                                ContinuationResult.class,
                                first);
                ProtosNativeSuspension yielded =
                        assertInstanceOf(
                                ProtosNativeSuspension.class,
                                terminalContinuationResult(continuation));
                assertSame(
                        descriptor.get(),
                        yielded);
                assertSame(
                        dependency,
                        yielded.dependency());
                assertSame(
                        task,
                        seenTask.get());
                assertEquals(
                        0,
                        ordinaryCalls.get());
                assertEquals(
                        1,
                        continuationCalls.get());
                assertEquals(
                        0,
                        resumerCalls.get());

                Object result =
                        continuation.continueWith(
                                ProtosNullValue.INSTANCE);

                assertSame(
                        completed,
                        result);
                assertEquals(
                        1,
                        continuationCalls.get(),
                        "resume must not re-enter the native capability body");
                assertEquals(
                        1,
                        resumerCalls.get());
                assertThrows(
                        IllegalStateException.class,
                        yielded::resume);
            } finally {
                context.leave();
            }
        }

        System.out.println(
                "PERF006_B3C_NATIVE_SUSPENSION_CPRIME_LEAF=PASS");
        System.out.println(
                "PERF006_B3C_NATIVE_JAVA_ACTIVATION_REPLAY=NO");
        System.out.println(
                "PERF006_B3C_NATIVE_RESUMER_ONE_SHOT=PASS");
    }

    @Test
    void nestedSourceCallPropagatesNativeLeafThroughCompleteCPrimeChain()
            throws Exception {
        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosActivation module = moduleActivation();
                ProtosTask task = attachTaskIdentity(module);
                Dependency dependency = new Dependency();
                ProtosObjectValue completed =
                        new ProtosObjectValue(
                                ProtosObjectValue.rootObject());
                AtomicInteger capabilityCalls = new AtomicInteger();
                AtomicInteger resumerCalls = new AtomicInteger();
                AtomicReference<ProtosTask> leafTask =
                        new AtomicReference<>();

                ProtosClosureValue leaf =
                        ProtosClosureValue.suspensionCapableExternalClosure(
                                (activation, supplied) -> ProtosNullValue.INSTANCE,
                                (activation, supplied) -> {
                                    capabilityCalls.incrementAndGet();
                                    leafTask.set(
                                            activation.task().orElseThrow());
                                    return ProtosNativeSuspension.pending(
                                            dependency,
                                            () -> {
                                                resumerCalls.incrementAndGet();
                                                return completed;
                                            });
                                });
                module.context().createLocalSlot(
                        "leaf",
                        leaf);

                ProtosClosureValue middle =
                        bytecodeClosure(
                                language,
                                module,
                                // I112: a final call is terminal; keep the composed chain.
                                "() => { result: leaf()\nresult }",
                                "perf006-b3c-middle.protos");
                module.context().createLocalSlot(
                        "entry",
                        middle);

                Object first =
                        lowerRoot(
                                        language,
                                        // I112: a final call is terminal; keep the composed chain.
                                        "result: entry()\nresult",
                                        "perf006-b3c-top.protos")
                                .getCallTarget()
                                .call(module);

                ContinuationResult top =
                        assertInstanceOf(
                                ContinuationResult.class,
                                first);
                ContinuationResult middleContinuation =
                        assertInstanceOf(
                                ContinuationResult.class,
                                top.getResult());
                ProtosNativeSuspension yielded =
                        assertInstanceOf(
                                ProtosNativeSuspension.class,
                                terminalContinuationResult(middleContinuation));

                assertSame(
                        dependency,
                        yielded.dependency());
                assertSame(
                        task,
                        leafTask.get());
                assertEquals(
                        1,
                        capabilityCalls.get());
                assertEquals(
                        0,
                        resumerCalls.get());

                Object result =
                        top.continueWith(
                                ProtosNullValue.INSTANCE);

                assertSame(
                        completed,
                        result);
                assertEquals(
                        1,
                        capabilityCalls.get(),
                        "the native leaf must not be replayed through nested callers");
                assertEquals(
                        1,
                        resumerCalls.get());
            } finally {
                context.leave();
            }
        }

        System.out.println(
                "PERF006_B3C_NESTED_NATIVE_SUSPENSION_CPRIME_CHAIN=PASS");
        System.out.println(
                "PERF006_B3C_NESTED_CALLER_REPLAY=NO");
    }

    /*
     * Two independent external suspension-capable callbacks with their own ordinary
     * and continuation bodies, both carried by the shared suspension wrapper class.
     */
    static ProtosClosureValue measureLeaf(
            ProtosObjectValue ordinary,
            Dependency dependency,
            ProtosObjectValue completed,
            AtomicInteger capabilityCalls,
            AtomicInteger resumerCalls) {
        return ProtosClosureValue.suspensionCapableExternalClosure(
                (activation, supplied) -> ordinary,
                (activation, supplied) -> {
                    capabilityCalls.incrementAndGet();
                    return ProtosNativeSuspension.pending(
                            dependency,
                            () -> {
                                resumerCalls.incrementAndGet();
                                return completed;
                            });
                });
    }

    static ProtosClosureValue labelLeaf(
            ProtosObjectValue ordinary,
            Dependency dependency,
            ProtosObjectValue completed,
            AtomicInteger capabilityCalls,
            AtomicInteger resumerCalls) {
        return ProtosClosureValue.suspensionCapableExternalClosure(
                (activation, supplied) -> {
                    assertEquals(0, supplied.size());
                    return ordinary;
                },
                (activation, supplied) -> {
                    capabilityCalls.incrementAndGet();
                    assertEquals(0, supplied.size());
                    return ProtosNativeSuspension.pending(
                            dependency,
                            () -> {
                                resumerCalls.incrementAndGet();
                                return completed;
                            });
                });
    }

    @Test
    void oneCallSiteSuspendsAndResumesEachExternalCallbackThroughTheSharedWrapper()
            throws Exception {
        try (Context context =
                Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguage language = LANGUAGE_REF.get(null);
                ProtosBytecodeRootNode directSite = lowerRoot(
                        language, "result: leaf()\nresult", "perf006-b3c-shared-direct.protos");
                ProtosBytecodeRootNode nestedSite = lowerRoot(
                        language, "result: entry()\nresult", "perf006-b3c-shared-nested.protos");
                for (boolean nested : new boolean[] {false, true}) {
                    ProtosObjectValue[] ordinary = new ProtosObjectValue[3];
                    ProtosObjectValue[] completed = new ProtosObjectValue[3];
                    Dependency[] dependencies = new Dependency[3];
                    AtomicInteger[] capabilityCalls = new AtomicInteger[3];
                    AtomicInteger[] resumerCalls = new AtomicInteger[3];
                    for (int index = 0; index < 3; index++) {
                        ordinary[index] = new ProtosObjectValue(ProtosObjectValue.rootObject());
                        completed[index] = new ProtosObjectValue(ProtosObjectValue.rootObject());
                        dependencies[index] = new Dependency();
                        capabilityCalls[index] = new AtomicInteger();
                        resumerCalls[index] = new AtomicInteger();
                    }
                    ProtosClosureValue[] leaves = {
                        measureLeaf(ordinary[0], dependencies[0], completed[0],
                                capabilityCalls[0], resumerCalls[0]),
                        labelLeaf(ordinary[1], dependencies[1], completed[1],
                                capabilityCalls[1], resumerCalls[1]),
                        // A second installation of the measure declaration with its own state.
                        measureLeaf(ordinary[2], dependencies[2], completed[2],
                                capabilityCalls[2], resumerCalls[2])
                    };
                    assertNotSame(leaves[0].nativeBodyOrNullForRuntime(),
                            leaves[1].nativeBodyOrNullForRuntime());
                    assertNotSame(leaves[0].nativeBodyOrNullForRuntime(),
                            leaves[2].nativeBodyOrNullForRuntime());
                    for (ProtosClosureValue leaf : leaves) {
                        assertSame(ProtosBuiltinDeclaration.EXTERNAL_SUSPENSION_CAPABLE_CALLABLE,
                                leaf.builtinDeclarationOrNullForRuntime());
                    }
                    assertSame(
                            leaves[0].nativeBodyOrNullForRuntime().getClass(),
                            leaves[1].nativeBodyOrNullForRuntime().getClass());
                    RootCallTarget measureTarget = language.builtinCallTarget(leaves[0].builtinDeclarationOrNullForRuntime());
                    RootCallTarget labelTarget = language.builtinCallTarget(leaves[1].builtinDeclarationOrNullForRuntime());
                    assertSame(measureTarget, labelTarget);
                    assertSame(measureTarget, language.builtinCallTarget(leaves[2].builtinDeclarationOrNullForRuntime()));
                    assertEquals(ProtosBuiltinDeclaration.EXTERNAL_SUSPENSION_CAPABLE_CALLABLE.diagnosticName(),
                            measureTarget.getRootNode().getName());
                    assertEquals(ProtosBuiltinDeclaration.EXTERNAL_SUSPENSION_CAPABLE_CALLABLE.diagnosticName(),
                            labelTarget.getRootNode().getName());

                    // Each activation owns its environment; callbacks remain guest values.
                    for (int round = 0; round < 2; round++) {
                        for (int index = 0; index < leaves.length; index++) {
                            ProtosActivation plain = moduleActivation();
                            plain.context().createLocalSlot("leaf", leaves[index]);
                            assertSame(ordinary[index], directSite.getCallTarget().call(plain));
                            assertEquals(0, capabilityCalls[index].get());
                            assertEquals(0, resumerCalls[index].get());
                        }
                    }
                    for (int index = 0; index < leaves.length; index++) {
                        ProtosActivation tasked = moduleActivation();
                        ProtosTask task = attachTaskIdentity(tasked);
                        tasked.context().createLocalSlot("leaf", leaves[index]);
                        ProtosBytecodeRootNode site = directSite;
                        if (nested) {
                            ProtosClosureValue middle = bytecodeClosure(
                                    language, tasked, "() => { result: leaf()\nresult }",
                                    "perf006-b3c-shared-middle.protos");
                            tasked.context().createLocalSlot("entry", middle);
                            site = nestedSite;
                        }
                        ContinuationResult top = assertInstanceOf(
                                ContinuationResult.class, site.getCallTarget().call(tasked));
                        ContinuationResult pending = nested
                                ? assertInstanceOf(ContinuationResult.class, top.getResult()) : top;
                        ProtosNativeSuspension yielded = assertInstanceOf(
                                ProtosNativeSuspension.class, terminalContinuationResult(pending));
                        assertSame(dependencies[index], yielded.dependency());
                        assertEquals(1, capabilityCalls[index].get());
                        assertEquals(0, resumerCalls[index].get());
                        assertSame(task, tasked.task().orElseThrow());
                        assertSame(completed[index], top.continueWith(ProtosNullValue.INSTANCE));
                        assertEquals(1, capabilityCalls[index].get(),
                                "resume must not re-enter the native capability body");
                        assertEquals(1, resumerCalls[index].get());
                        assertSame(task, tasked.task().orElseThrow());
                    }
                }
            } finally {
                context.leave();
            }
        }
    }

    static ProtosTask attachTaskIdentity(
            ProtosActivation activation) {
        ProtosTask task =
                activation.executionDomain()
                        .createTask(
                                null,
                                current ->
                                        current.complete(
                                                ProtosNullValue.INSTANCE));
        activation.attachTask(task);
        return task;
    }

    static ProtosBytecodeRootNode lowerRoot(
            ProtosLanguage language,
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
                .lowerRoot(
                        canonicalize(characters));
    }

    private static ProtosClosureValue bytecodeClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            String characters,
            String sourceName)
            throws Exception {
        Source source =
                Source.newBuilder(
                                ProtosLanguage.ID,
                                characters,
                                sourceName)
                        .build();
        CanonicalClosure definition =
                closureDefinition(characters);
        ProtosClosureExecutionPlan plan =
                ProtosClosureExecutionPlan.bytecode(
                        definition,
                        language,
                        source);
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
        CanonicalSequence sequence =
                canonicalize(characters);
        assertEquals(
                1,
                sequence.expressions().size());
        return (CanonicalClosure)
                sequence.expressions().get(0);
    }

    private static CanonicalSequence canonicalize(
            String characters) {
        return (CanonicalSequence)
                new Canonicalizer()
                        .canonicalize(
                                new ProtosParser(characters)
                                        .parseProgram());
    }

    static ProtosActivation moduleActivation() {
        synchronized (ProtosObjectValue.rootObject()) {
            ProtosStandardObjectProtocol.install();
        }
        ProtosObjectValue contextPrototype =
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());
        ProtosObjectValue bindings =
                new ProtosObjectValue(
                        contextPrototype);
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

    /*
     * The pending chain may include terminal-call transports
     * (ProtosTailCallContinuation) between Truffle continuations; the leaf is
     * found through both without consuming either, so the no-replay
     * guarantees below still observe the original native suspension.
     */
    static Object terminalContinuationResult(ContinuationResult continuation) {
        Object result = continuation.getResult();
        int depth = 0;
        while (ProtosTailCallContinuation.isPending(result)) {
            depth++;
            if (depth > 32) {
                throw new AssertionError("unexpectedly deep Bytecode continuation composition");
            }
            result = result instanceof ContinuationResult nested
                    ? nested.getResult()
                    : ProtosTailCallContinuation.suspensionLeaf(result);
        }
        return result;
    }

}
