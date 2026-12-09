/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. See LICENSE.TXT.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class ProtosCanonicalInitialModuleExecutionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final ProtosModuleKey MAIN = ProtosModuleKey.source("test:Main");

    @Test
    void cachesBootstrapContextBeforeExecutingCanonicalEntry() throws Exception {
        ProtosModuleResolver resolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier, Optional<ProtosModuleKey> importingModule) {
                        if (!exactSpecifier.equals("self")) {
                            throw new IllegalArgumentException();
                        }
                        return MAIN;
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) {
                        return ProtosModuleSource.fromCharacters(
                                key,
                                "marker: Object()\n"
                                        + "Again: import(\"self\")\n"
                                        + "Again.marker === marker\n");
                    }
                };
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, resolver);

        try (ProtosHostedExecutionTestFixture hosted =
                ProtosHostedExecutionTestFixture.open(prelude)) {
            ProtosExecutionOutcome outcome =
                    ProtosCanonicalInitialModuleExecution.execute(
                            prelude, resolver, MAIN, hosted.activation());

            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            assertSame(Boolean.TRUE, outcome.value());
            ProtosActorModuleState.ModuleRecord record =
                    hosted.activation().actorModuleState().lookup(MAIN).orElseThrow();
            assertEquals(ProtosActorModuleState.InitializationState.READY, record.state());
            assertSame(hosted.activation().context(), record.instance());
        }
    }

    @Test
    void unhostedInitialModuleExecutesThroughBytecodeBoundary() throws Exception {
        ProtosModuleResolver resolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier,
                            Optional<ProtosModuleKey> importingModule) {
                        return MAIN;
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) {
                        return ProtosModuleSource.fromCharacters(
                                key,
                                "true\n");
                    }
                };
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, resolver);
        var activation = prelude.newModuleActivation();

        ProtosExecutionOutcome outcome =
                ProtosCanonicalInitialModuleExecution.execute(
                        prelude,
                        resolver,
                        MAIN,
                        activation);

        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
        assertSame(Boolean.TRUE, outcome.value());
        ProtosActorModuleState.ModuleRecord record =
                activation.actorModuleState().lookup(MAIN).orElseThrow();
        assertEquals(ProtosActorModuleState.InitializationState.READY, record.state());
        assertSame(activation.context(), record.instance());
    }

    @Test
    void failedInitialModuleIsRemovedFromCache() throws Exception {
        ProtosModuleResolver resolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier, Optional<ProtosModuleKey> importingModule) {
                        return MAIN;
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) {
                        return ProtosModuleSource.fromCharacters(key, "Error().signal()\n");
                    }
                };
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, resolver);

        try (ProtosHostedExecutionTestFixture hosted =
                ProtosHostedExecutionTestFixture.open(prelude)) {
            ProtosExecutionOutcome outcome =
                    ProtosCanonicalInitialModuleExecution.execute(
                            prelude, resolver, MAIN, hosted.activation());

            assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
            assertTrue(hosted.activation().actorModuleState().lookup(MAIN).isEmpty());
        }
    }

    /** Resolves every key to {@code characters} and records the host Context entered on load. */
    private static ProtosModuleResolver recording(
            String characters, List<ProtosPolyglotExecutionContext> entered) {
        return new ProtosModuleResolver() {
            @Override
            public ProtosModuleKey resolve(
                    String exactSpecifier, Optional<ProtosModuleKey> importingModule) {
                throw new IllegalArgumentException(exactSpecifier);
            }

            @Override
            public ProtosModuleSource loadSource(ProtosModuleKey key) {
                ProtosLanguageContext current = ProtosLanguageContext.currentIfEnteredForRuntime();
                entered.add(current == null ? null : current.hostExecutionContextOrNullForRuntime());
                return ProtosModuleSource.fromCharacters(key, characters);
            }
        };
    }

    private record Explicit(
            ProtosExecutionOutcome outcome,
            ProtosActivation activation,
            List<ProtosPolyglotExecutionContext> entered) {}

    private static Explicit executeExplicitly(
            ProtosPolyglotExecutionContext executionContext,
            ProtosModuleKey key,
            String characters)
            throws Exception {
        List<ProtosPolyglotExecutionContext> entered = new ArrayList<>();
        ProtosModuleResolver resolver = recording(characters, entered);
        ProtosPrelude prelude =
                executionContext.callEntered(
                        () -> {
                            try {
                                return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
                            } catch (IOException failure) {
                                throw new UncheckedIOException(failure);
                            }
                        });
        entered.clear(); // only the initial module's own loading is observed
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosExecutionOutcome outcome =
                ProtosCanonicalInitialModuleExecution.execute(
                        prelude, resolver, key, activation, executionContext);
        return new Explicit(outcome, activation, entered);
    }

    @Test
    void explicitSourceExecutesInTheSuppliedContext() throws Exception {
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            try (ProtosPolyglotExecutionContext executionContext =
                    runtimeHost.openDiscoveryContext()) {
                Explicit result = executeExplicitly(executionContext, MAIN, "true\n");
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, result.outcome().state());
                assertSame(Boolean.TRUE, result.outcome().value());
                assertEquals(List.of(executionContext), result.entered(),
                        "the exact source loads once, inside the supplied Context");
                ProtosActorModuleState.ModuleRecord record =
                        result.activation().actorModuleState().lookup(MAIN).orElseThrow();
                assertEquals(ProtosActorModuleState.InitializationState.READY, record.state());
                assertSame(result.activation().context(), record.instance());
                assertEquals(1, runtimeHost.activeContextCountForTesting(),
                        "no other Context was opened");
            }
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void explicitModuleKeepsPublicInstanceAndPrivateLexicalContext() throws Exception {
        ProtosModuleKey module = ProtosModuleKey.module("test:Module");
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext executionContext =
                        runtimeHost.openDiscoveryContext()) {
            Explicit result =
                    executeExplicitly(executionContext, module, "value: 1\n");
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, result.outcome().state(),
                    () -> "error=" + result.outcome().error());
            ProtosActorModuleState.ModuleRecord record =
                    result.activation().actorModuleState().lookup(module).orElseThrow();
            assertEquals(ProtosActorModuleState.InitializationState.READY, record.state());
            assertNotSame(result.activation().context(), record.instance(),
                    "a MODULE caches a distinct public object");
            assertEquals(List.of(executionContext), result.entered());
        }
    }

    @Test
    void explicitFailureIsRemovedFromCacheAndPreservesTheError() throws Exception {
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext executionContext =
                        runtimeHost.openDiscoveryContext()) {
            Explicit result =
                    executeExplicitly(executionContext, MAIN, "Error().signal()\n");
            assertEquals(ProtosExecutionOutcome.State.FAILED, result.outcome().state());
            assertNotNull(result.outcome().error());
            assertTrue(result.activation().actorModuleState().lookup(MAIN).isEmpty());
        }
    }

    @Test
    void explicitPreparationFailurePropagatesTheOriginalIOException() throws Exception {
        IOException expectedFailure = new IOException("selected source is unavailable");
        java.util.concurrent.atomic.AtomicBoolean failing = new java.util.concurrent.atomic.AtomicBoolean();
        ProtosModuleResolver resolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier, Optional<ProtosModuleKey> importingModule) {
                        throw new IllegalArgumentException(exactSpecifier);
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) throws IOException {
                        if (failing.get() && key.equals(MAIN)) {
                            throw expectedFailure;
                        }
                        return ProtosModuleSource.fromCharacters(key, "true\n");
                    }
                };
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext caller = runtimeHost.openDiscoveryContext()) {
            ProtosPolyglotExecutionContext executionContext = runtimeHost.openDiscoveryContext();
            try {
                ProtosPrelude prelude =
                        executionContext.callEntered(
                                () -> {
                                    try {
                                        return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
                                    } catch (IOException failure) {
                                        throw new UncheckedIOException(failure);
                                    }
                                });
                ProtosActivation activation = prelude.newModuleActivation();
                failing.set(true);
                caller.callEntered(
                        () -> {
                            ProtosLanguageContext callerState = ProtosLanguageContext.current();
                            IOException actualFailure =
                                    assertThrows(IOException.class,
                                            () -> ProtosCanonicalInitialModuleExecution.execute(
                                                    prelude, resolver, MAIN, activation,
                                                    executionContext));
                            assertSame(expectedFailure, actualFailure);
                            assertSame(callerState, ProtosLanguageContext.current(),
                                    "the caller Context is entered again on return");
                            return null;
                        });
                assertTrue(activation.actorModuleState().lookup(MAIN).isEmpty());
                assertFalse(executionContext.isClosedForTesting(),
                        "the explicit Context stays open until its owner closes it");
                assertEquals(2, runtimeHost.activeContextCountForTesting(), "no other Context opened");
            } finally {
                executionContext.close();
            }
            assertTrue(executionContext.isClosedForTesting());
            assertEquals(1, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void explicitEntryRejectsForeignKeysAndRequiresAContext() throws Exception {
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext executionContext =
                        runtimeHost.openDiscoveryContext()) {
            List<ProtosPolyglotExecutionContext> entered = new ArrayList<>();
            ProtosModuleResolver resolver = recording("true\n", entered);
            ProtosPrelude prelude =
                    executionContext.callEntered(
                            () -> {
                                try {
                                    return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
                                } catch (IOException failure) {
                                    throw new UncheckedIOException(failure);
                                }
                            });
            ProtosActivation activation = prelude.newModuleActivation();
            ProtosModuleKey foreign = ProtosModuleKey.foreign("test:foreign");
            assertThrows(IOException.class,
                    () -> ProtosCanonicalInitialModuleExecution.execute(
                            prelude, resolver, foreign, activation, executionContext));
            assertTrue(activation.actorModuleState().lookup(foreign).isEmpty());
            assertThrows(NullPointerException.class,
                    () -> ProtosCanonicalInitialModuleExecution.execute(
                            prelude, resolver, MAIN, activation, null));
        }
    }

    @Test
    void explicitEntryCachesBeforeExecutingCyclicSelfImport() throws Exception {
        List<ProtosPolyglotExecutionContext> entered = new ArrayList<>();
        ProtosModuleResolver resolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier, Optional<ProtosModuleKey> importingModule) {
                        if (!exactSpecifier.equals("self")) {
                            throw new IllegalArgumentException();
                        }
                        return MAIN;
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) {
                        ProtosLanguageContext current = ProtosLanguageContext.currentIfEnteredForRuntime();
                        entered.add(current == null ? null : current.hostExecutionContextOrNullForRuntime());
                        return ProtosModuleSource.fromCharacters(
                                key,
                                "marker: Object()\n"
                                        + "Again: import(\"self\")\n"
                                        + "Again.marker === marker\n");
                    }
                };
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext executionContext =
                        runtimeHost.openDiscoveryContext()) {
            ProtosPrelude prelude =
                    executionContext.callEntered(
                            () -> {
                                try {
                                    return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
                                } catch (IOException failure) {
                                    throw new UncheckedIOException(failure);
                                }
                            });
            entered.clear();
            ProtosActivation activation = prelude.newModuleActivation();
            ProtosExecutionOutcome outcome =
                    ProtosCanonicalInitialModuleExecution.execute(
                            prelude, resolver, MAIN, activation, executionContext);
            // The self-import observes the INITIALIZING record published before the body ran.
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state(),
                    () -> "error=" + outcome.error());
            assertSame(Boolean.TRUE, outcome.value());
            assertEquals(List.of(executionContext), entered, "the source loads once, explicitly");
            ProtosActorModuleState.ModuleRecord record =
                    activation.actorModuleState().lookup(MAIN).orElseThrow();
            assertEquals(ProtosActorModuleState.InitializationState.READY, record.state());
            assertSame(activation.context(), record.instance());
        }
    }
}
