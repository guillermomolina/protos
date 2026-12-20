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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosMapValue;
import com.guillermomolina.protos.runtime.numeric.ProtosNumericHashKey;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

final class ProtosPerf006Plat028MapAtPutCallbackTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void absentAtPutHashSuspensionUsesOneHashAndSameHashForInsertion() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosMapValue map = new ProtosMapValue(prelude.mapPrototype());
            ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosObjectValue query = key();
            ProtosObjectValue marker = key();
            ProtosObjectValue conflictingKey = key();
            AtomicInteger hashCalls = new AtomicInteger();

            module.context().createLocalSlot("map", map);
            module.context().createLocalSlot("gate", gate);
            module.context().createLocalSlot("query", query);
            module.context().createLocalSlot("marker", marker);
            module.context().createLocalSlot("conflictingKey", conflictingKey);
            module.context().createLocalSlot(
                    "hashProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                hashCalls.incrementAndGet();
                                return ProtosNullValue.INSTANCE;
                            }));
            query.createLocalSlot(
                    "hash",
                    sourceClosure(
                            scope.language(),
                            module,
                            "() => { hashProbe()\ngate.value()\n7 }",
                            "perf006-plat028-map-atput-hash.protos"));
            query.createLocalSlot(
                    "==",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> Boolean.FALSE));

            ProtosTask put =
                    execute(
                            domain,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(query, marker)",
                                    "perf006-plat028-map-atput-absent.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, put.state());
            assertTrue(map.comparisonActive());
            assertEquals(1, hashCalls.get());
            assertEquals(0, map.keyedSize());

            ProtosActivation conflictModule = siblingActivation(module);
            ProtosTask conflict =
                    execute(
                            domain,
                            conflictModule,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(conflictingKey, 99)",
                                    "perf006-plat028-map-atput-conflict.protos"));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.FAILED, conflict.state());
            assertEquals(0, map.keyedSize());
            assertTrue(map.comparisonActive());

            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.COMPLETED, put.state());
            assertSame(marker, put.result().orElseThrow());
            assertEquals(1, hashCalls.get());
            assertEquals(1, map.keyedSize());
            ProtosMapValue.Entry inserted = map.keyedSnapshot().get(0);
            assertSame(query, inserted.key());
            assertEquals(ProtosNumericHashKey.ofLong(7), inserted.recordedHash());
            assertSame(marker, inserted.value());
            assertFalse(map.comparisonActive());
        }

        System.out.println("PERF006_PLAT028_MAP_ATPUT_HASH_SUSPENSION=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_HASH_SINGLE_INVOCATION=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_RECORDED_HASH_REUSE=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_SAME_MAP_CONFLICT=ERROR");
    }

    @Test
    void replacementEqualitySuspensionKeepsRepresentativeAndWorksWhenClosed() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosMapValue map = new ProtosMapValue(prelude.mapPrototype());
            ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosObjectValue stored = key();
            ProtosObjectValue query = key();
            ProtosObjectValue oldValue = key();
            ProtosObjectValue newValue = key();
            AtomicInteger queryEqualityCalls = new AtomicInteger();
            AtomicInteger storedEqualityCalls = new AtomicInteger();

            stored.createLocalSlot(
                    "==",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                storedEqualityCalls.incrementAndGet();
                                return Boolean.FALSE;
                            }));
            map.append(stored, ProtosNumericHashKey.ofLong(7), oldValue);
            map.close();

            module.context().createLocalSlot("map", map);
            module.context().createLocalSlot("gate", gate);
            module.context().createLocalSlot("stored", stored);
            module.context().createLocalSlot("query", query);
            module.context().createLocalSlot("newValue", newValue);
            module.context().createLocalSlot(
                    "equalityProbe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                queryEqualityCalls.incrementAndGet();
                                assertSame(stored, supplied.get(0));
                                return ProtosNullValue.INSTANCE;
                            }));
            query.createLocalSlot(
                    "hash",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) ->
                                    Long.valueOf(7)));
            query.createLocalSlot(
                    "==",
                    sourceClosure(
                            scope.language(),
                            module,
                            "(other) => { equalityProbe(other)\ngate.value()\nother === stored }",
                            "perf006-plat028-map-atput-equality.protos"));

            ProtosTask put =
                    execute(
                            domain,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(query, newValue)",
                                    "perf006-plat028-map-atput-replace.protos"));

            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, put.state());
            assertTrue(map.comparisonActive());
            assertEquals(1, queryEqualityCalls.get());
            assertEquals(0, storedEqualityCalls.get());
            assertSame(oldValue, map.keyedSnapshot().get(0).value());

            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.COMPLETED, put.state());
            assertSame(newValue, put.result().orElseThrow());
            assertEquals(1, map.keyedSize());
            ProtosMapValue.Entry retained = map.keyedSnapshot().get(0);
            assertSame(stored, retained.key());
            assertEquals(ProtosNumericHashKey.ofLong(7), retained.recordedHash());
            assertSame(newValue, retained.value());
            assertEquals(1, queryEqualityCalls.get());
            assertEquals(0, storedEqualityCalls.get());
            assertFalse(map.comparisonActive());
        }

        System.out.println("PERF006_PLAT028_MAP_ATPUT_EQUALITY_SUSPENSION=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_EQUALITY_DIRECTION=QUERY_TO_STORED");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_REPRESENTATIVE_KEY_RETAINED=YES");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_CLOSED_REPLACEMENT=PASS");
    }

    @Test
    void frozenFailsBeforeHashWhileClosedAbsentFailsAfterSearch() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation frozenModule = activation(prelude, domain);
            ProtosMapValue frozen = new ProtosMapValue(prelude.mapPrototype());
            ProtosObjectValue frozenKey = key();
            ProtosObjectValue frozenValue = key();
            AtomicInteger frozenHashCalls = new AtomicInteger();
            frozenModule.context().createLocalSlot("map", frozen);
            frozenModule.context().createLocalSlot("query", frozenKey);
            frozenModule.context().createLocalSlot("value", frozenValue);
            frozenKey.createLocalSlot(
                    "hash",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                frozenHashCalls.incrementAndGet();
                                return Long.valueOf(1L);
                            }));
            frozen.freeze();

            ProtosTask frozenTask =
                    execute(
                            domain,
                            frozenModule,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(query, value)",
                                    "perf006-plat028-map-atput-frozen.protos"));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.FAILED, frozenTask.state());
            assertEquals(0, frozenHashCalls.get());
            assertEquals(0, frozen.keyedSize());

            ProtosActivation closedModule = activation(prelude, domain);
            ProtosMapValue closed = new ProtosMapValue(prelude.mapPrototype());
            ProtosObjectValue closedKey = key();
            ProtosObjectValue closedValue = key();
            AtomicInteger closedHashCalls = new AtomicInteger();
            closedModule.context().createLocalSlot("map", closed);
            closedModule.context().createLocalSlot("query", closedKey);
            closedModule.context().createLocalSlot("value", closedValue);
            closedKey.createLocalSlot(
                    "hash",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                closedHashCalls.incrementAndGet();
                                return Long.valueOf(1L);
                            }));
            closed.close();

            ProtosTask closedTask =
                    execute(
                            domain,
                            closedModule,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(query, value)",
                                    "perf006-plat028-map-atput-closed-absent.protos"));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.FAILED, closedTask.state());
            assertEquals(1, closedHashCalls.get());
            assertEquals(0, closed.keyedSize());
            assertFalse(closed.comparisonActive());
        }

        System.out.println("PERF006_PLAT028_MAP_ATPUT_FROZEN_FAILURE_BEFORE_CALLBACK=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_CLOSED_ABSENT_SEARCH_THEN_ERROR=PASS");
    }

    @Test
    void cancellationDuringEqualityReleasesScopeAndDoesNotMutate() throws Exception {
        try (LanguageScope scope = languageScope()) {
            ProtosPrelude prelude = core();
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation module = activation(prelude, domain);
            ProtosMapValue map = new ProtosMapValue(prelude.mapPrototype());
            ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
            ProtosObjectValue stored = key();
            ProtosObjectValue query = key();
            ProtosObjectValue oldValue = key();
            ProtosObjectValue newValue = key();
            map.append(stored, ProtosNumericHashKey.ofLong(7), oldValue);

            module.context().createLocalSlot("map", map);
            module.context().createLocalSlot("gate", gate);
            module.context().createLocalSlot("query", query);
            module.context().createLocalSlot("newValue", newValue);
            query.createLocalSlot(
                    "hash",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) ->
                                    Long.valueOf(7)));
            query.createLocalSlot(
                    "==",
                    sourceClosure(
                            scope.language(),
                            module,
                            "(other) => { gate.value()\ntrue }",
                            "perf006-plat028-map-atput-cancel-equality.protos"));

            Execution execution =
                    executeWithFuture(
                            domain,
                            prelude,
                            module,
                            lowerRoot(
                                    scope.language(),
                                    "map.atPut(query, newValue)",
                                    "perf006-plat028-map-atput-cancel.protos"));
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.SUSPENDED, execution.task().state());
            assertTrue(map.comparisonActive());
            assertSame(oldValue, map.keyedSnapshot().get(0).value());

            assertTrue(execution.future().cancelRequest());
            assertEquals(ProtosTask.State.RUNNABLE, execution.task().state());
            assertTrue(domain.dispatchOne());
            assertEquals(ProtosTask.State.CANCELLED, execution.task().state());
            assertEquals(ProtosFutureValue.State.CANCELLED, execution.future().state());
            assertFalse(map.comparisonActive());
            assertSame(oldValue, map.keyedSnapshot().get(0).value());

            assertTrue(gate.resolve(ProtosNullValue.INSTANCE, module));
            assertFalse(domain.dispatchOne());
        }

        System.out.println("PERF006_PLAT028_MAP_ATPUT_CANCEL_UNWIND=PASS");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_CANCEL_MUTATION=NO");
        System.out.println("PERF006_PLAT028_MAP_ATPUT_COMPARISON_SCOPE_LEAK=NO");
    }

    @Test
    void canonicalRecognitionKeepsAtPutBoundToExactStandardHome() throws Exception {
        ProtosPrelude prelude = core();
        ProtosObjectValue canonicalHome = prelude.mapPrototype();
        ProtosActivation caller = prelude.newModuleActivation();
        ProtosClosureValue atPut =
                (ProtosClosureValue) canonicalHome.readLocalSlot("atPut").orElseThrow();
        ProtosObjectValue aliasHome = new ProtosObjectValue(canonicalHome);
        aliasHome.createLocalSlot("atPut", atPut);
        ProtosClosureValue copied =
                ProtosClosureValue.nativeClosure(atPut.builtinDeclarationOrNullForRuntime(), atPut.nativeBody().orElseThrow());

        assertTrue(ProtosStandardMapProtocol.isStandardAtPutImplementation(atPut));
        assertTrue(ProtosStandardMapProtocol.isStandardAtPutImplementation(copied));
        assertTrue(
                ProtosStandardMapProtocol.isCanonicalStandardAtPutSelection(
                        atPut, canonicalHome, caller));
        assertFalse(
                ProtosStandardMapProtocol.isCanonicalStandardAtPutSelection(
                        atPut, aliasHome, caller));
        assertFalse(
                ProtosStandardMapProtocol.isCanonicalStandardAtPutSelection(
                        copied, canonicalHome, caller));
    }

    private static ProtosObjectValue key() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject());
    }

    private static ProtosClosureValue sourceClosure(
            ProtosLanguage language,
            ProtosActivation creator,
            String characters,
            String sourceName)
            throws Exception {
        CanonicalClosure definition = closureDefinition(characters);
        ProtosClosureExecutionPlan plan =
                ProtosClosureExecutionPlan.bytecode(
                        definition,
                        language,
                        source(characters, sourceName));
        return new ProtosClosureValue(
                definition,
                creator.lexicalContextsForClosureCapture(),
                creator.receiver(),
                creator.methodHome().orElse(null),
                creator.returnHome().orElse(null),
                creator.prelude().orElseThrow(),
                plan);
    }

    private static ProtosActivation siblingActivation(ProtosActivation module) {
        return module.prelude().orElseThrow().newModuleActivation(
                module.actorModuleState(),
                module.currentModuleKey().orElse(null),
                module.context(),
                module.executionDomain());
    }

    private static ProtosTask execute(
            ProtosActorExecutionDomain domain,
            ProtosActivation activation,
            ProtosBytecodeRootNode root) {
        return domain.createTask(
                null,
                current ->
                        ProtosBytecodeTaskExecution.execute(
                                current, root.getCallTarget(), activation));
    }

    private static Execution executeWithFuture(
            ProtosActorExecutionDomain domain,
            ProtosPrelude prelude,
            ProtosActivation activation,
            ProtosBytecodeRootNode root) {
        ProtosFutureValue future = new ProtosFutureValue(prelude.futurePrototype(), domain);
        ProtosTask task =
                domain.createTask(
                        null,
                        future,
                        current ->
                                ProtosBytecodeTaskExecution.execute(
                                        current,
                                        root.getCallTarget(),
                                        activation));
        future.attachProducerTask(task, activation);
        return new Execution(task, future);
    }

    private static LanguageScope languageScope() {
        Context context = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).build();
        context.initialize(ProtosLanguage.ID);
        context.enter();
        return new LanguageScope(context, LANGUAGE_REF.get(null));
    }

    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
    }

    private static ProtosActivation activation(
            ProtosPrelude prelude,
            ProtosActorExecutionDomain domain) {
        return prelude.newModuleActivation(
                new ProtosActorModuleState(),
                null,
                prelude.newExecutionContext(),
                domain);
    }

    private static CanonicalClosure closureDefinition(String characters) {
        CanonicalSequence sequence = canonicalize(characters);
        assertEquals(1, sequence.expressions().size());
        return (CanonicalClosure) sequence.expressions().get(0);
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer()
                        .canonicalize(new ProtosParser(characters).parseProgram());
    }

    private static Source source(String characters, String name) throws Exception {
        return Source.newBuilder(ProtosLanguage.ID, characters, name).build();
    }

    private static ProtosBytecodeRootNode lowerRoot(
            ProtosLanguage language,
            String characters,
            String sourceName)
            throws Exception {
        Source source = source(characters, sourceName);
        return new CanonicalToBytecodeLowerer(language, source)
                .lowerRoot(canonicalize(characters));
    }

    private record Execution(ProtosTask task, ProtosFutureValue future) {}

    private record LanguageScope(Context context, ProtosLanguage language)
            implements AutoCloseable {
        @Override
        public void close() {
            context.leave();
            context.close();
        }
    }
}
