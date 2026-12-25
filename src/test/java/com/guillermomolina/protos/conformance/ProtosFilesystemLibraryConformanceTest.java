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
package com.guillermomolina.protos.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.execution.ProtosNioReadOnlyTreeFilesystemBackend;
import com.guillermomolina.protos.execution.ProtosLinuxConfinedReadWriteTreeFilesystemBackend;
import com.guillermomolina.protos.execution.ProtosRootTaskExecution;
import com.guillermomolina.protos.execution.ProtosSourceCompiler;
import com.guillermomolina.protos.execution.ProtosStandardFilesystemProtocol;
import com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution;
import com.guillermomolina.protos.execution.ProtosStandaloneProcessBootstrap;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.io.ProtosEntropyBackend;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * LIB004-A1/A2/A3/B/C integration harness.
 *
 * <p>The behavior assertions live in Protos source. Java is restricted to provisioning the
 * confined Filesystem/standard-library resolver and inspecting the host fixture or exact Core
 * Error category where that boundary is not source-constructible.
 */
final class ProtosFilesystemLibraryConformanceTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path CASE_ROOT =
            Path.of("protos", "tests", "conformance", "library", "io");

    private static ProtosPrelude prelude;

    @BeforeAll
    static void bootstrapCore() throws Exception {
        prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                CORE,
                                new ProtosStandardLibraryModuleResolver(
                                        STANDARD_LIBRARY));
    }

    @TempDir Path authorityRoot;

    @Test
    void publicPublicationUsesExplicitlyAssuredConfinedFilesystem() throws Exception {
        assumeTrue(System.getProperty("os.name", "").equalsIgnoreCase("linux"),
                "the initial publication provider requires Linux");
        Files.writeString(authorityRoot.resolve("original"), "old");
        Files.createSymbolicLink(authorityRoot.resolve("linked"), Path.of("original"));
        Files.createDirectory(authorityRoot.resolve("directory"));
        Files.createLink(authorityRoot.resolve("hardlinked"), authorityRoot.resolve("original"));
        Files.writeString(authorityRoot.resolve("special"), "old");
        Files.setAttribute(authorityRoot.resolve("special"), "unix:mode", 04700);
        Files.writeString(authorityRoot.resolve("mode"), "old");
        Files.setAttribute(authorityRoot.resolve("mode"), "unix:mode", 0640);
        // Distinct ownership can be provisioned only on a host that authorizes chown.
        // The guest witnesses below use actual ownership, never fabricated provider results.
        boolean ownerMismatchAvailable = false;
        boolean groupMismatchAvailable = false;
        Path foreignOwner = Files.writeString(authorityRoot.resolve("foreign-owner"), "old");
        Path foreignGroup = Files.writeString(authorityRoot.resolve("foreign-group"), "old");
        try {
            int uid = ((Number) Files.getAttribute(foreignOwner, "unix:uid")).intValue();
            Files.setAttribute(foreignOwner, "unix:uid", uid + 1);
            ownerMismatchAvailable = true;
        } catch (IOException | UnsupportedOperationException denied) {
            // Host cannot construct this witness; the controlled guest policy still covers it.
        }
        try {
            int gid = ((Number) Files.getAttribute(foreignGroup, "unix:gid")).intValue();
            Files.setAttribute(foreignGroup, "unix:gid", gid + 1);
            groupMismatchAvailable = true;
        } catch (IOException | UnsupportedOperationException denied) {
            // As above, do not simulate native success or claim the unavailable witness.
        }
        try (TemporaryFixture x = temporaryFixture("publication", TemporaryMode.NORMAL, List.of(ZERO_OCTETS));
                var assured = com.guillermomolina.protos.execution.ProtosLinuxConfinedFilesystemTestSupport
                        .provisionWithOrdinaryAccessProfile(authorityRoot);
                var unassured = ProtosLinuxConfinedReadWriteTreeFilesystemBackend.provision(authorityRoot);
                var readOnly = new ProtosNioReadOnlyTreeFilesystemBackend(authorityRoot)) {
            ProtosActivation activation = x.process().activation();
            activation.context().createLocalSlot("assured", ProtosStandardFilesystemProtocol.createCapability(
                    prelude.bytesPrototypeForRuntime(), activation, assured));
            activation.context().createLocalSlot("unassured", ProtosStandardFilesystemProtocol.createCapability(
                    prelude.bytesPrototypeForRuntime(), activation, unassured));
            activation.context().createLocalSlot("readOnly", ProtosStandardFilesystemProtocol.createCapability(
                    prelude.bytesPrototypeForRuntime(), activation, readOnly));
            activation.context().createLocalSlot("ownerMismatchAvailable", ownerMismatchAvailable);
            activation.context().createLocalSlot("groupMismatchAvailable", groupMismatchAvailable);
            ProtosObjectValue control = (ProtosObjectValue) activation.context().readLocalSlot("control").orElseThrow();
            control.createLocalSlot("entropyRequests", ProtosClosureValue.externalClosure((current, args) ->
                    (long) x.entropy().requests.size()));
            assertSame(Boolean.TRUE, execute("publication/publish-bytes-public.protos", activation));
            assertEquals("done", Files.readString(authorityRoot.resolve("published")));
            assertEquals(0600, ((Number) Files.getAttribute(authorityRoot.resolve("published"), "unix:mode")).intValue() & 07777);
            assertEquals("old", Files.readString(authorityRoot.resolve("original")));
            assertEquals("new", Files.readString(authorityRoot.resolve("mode")));
            assertEquals(0640, ((Number) Files.getAttribute(authorityRoot.resolve("mode"), "unix:mode")).intValue() & 07777);
            try (var entries = Files.list(authorityRoot)) {
                assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith(".protos-publish-")));
            }
        }
    }

    /**
     * D280-P2: the portable ordinary grant never asserts the access-profile assurance, so the
     * unchanged I207 policy refuses publication before entropy or any Filesystem effect.
     */
    @Test
    void portableGrantRefusesPublicationWithoutEntropyOrEffect() throws Exception {
        try (TemporaryFixture x = temporaryFixture("publication", TemporaryMode.NORMAL, List.of(ZERO_OCTETS));
                var portable = com.guillermomolina.protos.execution.ProtosOrdinaryTreeFilesystemBackend
                        .provisionWritable(authorityRoot)) {
            ProtosActivation activation = x.process().activation();
            activation.context().createLocalSlot("portable", ProtosStandardFilesystemProtocol.createCapability(
                    prelude.bytesPrototypeForRuntime(), activation, portable));
            ProtosObjectValue control = (ProtosObjectValue) activation.context().readLocalSlot("control").orElseThrow();
            control.createLocalSlot("entropyRequests", ProtosClosureValue.externalClosure((current, args) ->
                    (long) x.entropy().requests.size()));
            ProtosExecutionOutcome outcome =
                    com.guillermomolina.protos.execution.ProtosTestExecutionSupport.execute(
                            """
                            Assertions: import("std:test/assertions")
                            Files: import("std:io/files")
                            path: Path.relative().child("published")
                            refused: Files.publishBytes(portable, path, entropy, null, Encoding.Latin1.encode("x"), 1)
                            initial: refused.outcome()
                            Assertions.require(!initial.published && (initial.stagingPath === null))
                            Assertions.signals(IOError, () => { refused.completion.value() })
                            Assertions.require(control.entropyRequests() == 0)
                            true
                            """,
                            activation);
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state(),
                    () -> "guest assertions failed: " + outcome.error());
            assertSame(Boolean.TRUE, outcome.value());
        }
        try (var entries = Files.list(authorityRoot)) {
            assertEquals(0, entries.count(), "publication left no Filesystem effect");
        }
    }

    @Test
    void privatePublicationPolicyExercisesActualGuestComposition() throws Exception {
        ProtosActivation activation = publicationActivation();
        ExecutorService executor = daemonExecutor();
        try {
            CompletableFuture<Object> execution =
                    CompletableFuture.supplyAsync(() -> {
                        try {
                            return executePublication("publish-bytes-policy.protos", activation);
                        } catch (IOException failure) {
                            throw new CompletionException(failure);
                        }
                    }, executor);
            assertSame(Boolean.TRUE, execution.get(30, TimeUnit.SECONDS));
        } finally {
            shutdown(executor);
        }
        assertEquals(0, activation.executionDomain().liveTaskCount());
    }

    @Test
    void privatePublicationCancellationRetainsExactProducerAndCleanupCustody() throws Exception {
        for (String boundary : List.of(
                "beforeStart", "directoryCreate", "directoryProfile", "targetOpen",
                "stageOpen", "stageDescriptor", "write", "sync", "stageClose",
                "commit", "sourceRemove", "directoryRemove", "targetProfile",
                "targetDescriptor", "targetClose", "parentProfile", "entropy",
                "stagePathProfile", "mode", "read")) {
            for (boolean ready : List.of(false, true)) {
                publicationCancellationCase(boundary, ready, false, false, "", "");
            }
        }
        publicationCancellationCase("directoryCreate", false, true, false, "", "");
        publicationCancellationCase("commit", false, true, false, "", "");
        publicationCancellationCase("targetOpen", false, true, false, "", "");
        publicationCancellationCase("stageOpen", false, true, false, "", "");
        publicationCancellationCase("mode", false, true, false, "", "");
        publicationCancellationCase("commit", false, false, true, "", "");
        publicationCancellationCase("commit", true, false, true, "", "");
        publicationCancellationCase("directoryRemove", false, false, true, "", "");
        // Cancellation interrupts normal cleanup of an already handled Error;
        // the outer ensure must resume the same close rather than issue it again.
        publicationCancellationCase("stageClose", false, false, false, "sync", "");
        publicationCancellationCase("write", false, false, false, "", "sourceRemove");
        publicationCancellationCase("sync", false, false, false, "", "directoryRemove");
        publicationCancellationCase("directoryCreate", false, false, false, "", "", true);
        publicationCancellationCase("directoryCreate", true, false, false, "", "", true);
    }

    @Test
    void standaloneRootCancellationPreservesPublicationReceiptAndIndependentCommittedProducer()
            throws Exception {
        for (boolean beforeEffect : List.of(true, false)) {
            ProtosActivation activation = publicationActivation();
            ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
            AtomicReference<ProtosFutureValue> producer = new AtomicReference<>();
            AtomicReference<Object> produced = new AtomicReference<>();
            AtomicInteger cancellations = new AtomicInteger();
            control.createLocalSlot("pending", ProtosClosureValue.externalClosure((current, supplied) -> {
                ProtosFutureValue operation = new ProtosFutureValue(
                        prelude.futurePrototype(), activation.executionDomain());
                operation.attachCancellationProducer(() -> {
                    cancellations.incrementAndGet();
                    if (beforeEffect) operation.cancelTerminal();
                });
                producer.set(operation);
                produced.set(supplied.get(0));
                return operation;
            }));
            activation.context().createLocalSlot("control", control);
            String source = Files.readString(CASE_ROOT.resolve("publication/fixtures.protos")) + "\n"
                    + "f: fixture()\nf.config.pauseAt = \"commit\"\n"
                    + "f.config.beforeEffect = " + beforeEffect + "\n"
                    + "root: (() => {\n"
                    + "  receipt: f.publish(null, bytes(\"new\"), 3)\n"
                    + "  control.receipt: receipt\n"
                    + "  receipt.completion.value()\n"
                    + "}).future()\nroot\n";
            ProtosFutureValue root = assertInstanceOf(ProtosFutureValue.class,
                    evaluateStandalonePublication("setup", source, activation));
            Class<?> policyClass = Class.forName(
                    "com.guillermomolina.protos.cli.ProtosCli$StandaloneInterruption");
            var constructor = policyClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object policy = constructor.newInstance();
            var associate = policyClass.getDeclaredMethod("associate", com.guillermomolina.protos.runtime.ProtosTask.class);
            var request = policyClass.getDeclaredMethod("request", int.class);
            associate.setAccessible(true);
            request.setAccessible(true);
            var applicationTask = root.producerTask().orElseThrow();
            associate.invoke(policy, applicationTask);
            var domain = activation.executionDomain();
            try {
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
                ProtosObjectValue receipt = assertInstanceOf(ProtosObjectValue.class,
                        control.readLocalSlot("receipt").orElseThrow());
                ProtosFutureValue completion = assertInstanceOf(ProtosFutureValue.class,
                        receipt.readLocalSlot("completion").orElseThrow());
                var publicationTask = completion.producerTask().orElseThrow();
                assertSame(applicationTask, publicationTask.parent().orElseThrow());
                assertTrue(producer.get().producerTask().isEmpty());
                assertTrue(producer.get().isPending());
                request.invoke(policy, 130);
                request.invoke(policy, 130);
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
                if (!beforeEffect) {
                    assertTrue(producer.get().isPending(), "committed producer custody must remain observable");
                    assertTrue(root.isPending(), "structured cancellation must await committed outcome cleanup");
                    assertTrue(completion.isPending());
                    assertTrue(producer.get().resolve(produced.get(), activation));
                    com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
                    assertEquals(ProtosFutureValue.State.RESOLVED, producer.get().state());
                    assertSame(produced.get(), producer.get().resolvedValue().orElseThrow());
                } else {
                    assertEquals(ProtosFutureValue.State.CANCELLED, producer.get().state());
                }
                assertSame(receipt, control.readLocalSlot("receipt").orElseThrow());
                assertSame(completion, receipt.readLocalSlot("completion").orElseThrow());
                assertSame(publicationTask, completion.producerTask().orElseThrow());
                assertEquals(com.guillermomolina.protos.runtime.ProtosTask.State.CANCELLED, applicationTask.state());
                assertEquals(com.guillermomolina.protos.runtime.ProtosTask.State.CANCELLED, publicationTask.state());
                assertEquals(ProtosFutureValue.State.CANCELLED, root.state());
                assertEquals(ProtosFutureValue.State.CANCELLED, completion.state());
                List<String> checks = List.of(
                        "control.receipt.outcome().published == " + !beforeEffect,
                        beforeEffect
                                ? "f.state.publishedContent === null"
                                : "f.state.publishedContent.size() == 3",
                        beforeEffect
                                ? "f.state.publishedContent === null"
                                : "f.state.publishedContent[0] == 110",
                        beforeEffect
                                ? "f.state.publishedContent === null"
                                : "f.state.publishedContent[1] == 101",
                        beforeEffect
                                ? "f.state.publishedContent === null"
                                : "f.state.publishedContent[2] == 119",
                        "control.receipt.outcome().cleanupError === null",
                        "control.receipt.outcome().stagingPath === null",
                        "!f.state.sourceExists && !f.state.directoryExists",
                        "f.state.commits == 1",
                        "f.state.stageCloses == 1",
                        "f.state.targetCloses == 0",
                        "f.state.directoryAttempts == 1",
                        "f.state.entropyRequests == 1",
                        "f.state.directoryRemovals == 1",
                        "f.state.sourceRemovals == 1");
                org.junit.jupiter.api.Assertions.assertAll(
                        "Publication beforeEffect=" + beforeEffect,
                        checks.stream().map(expression ->
                                (org.junit.jupiter.api.function.Executable) () ->
                                        assertSame(Boolean.TRUE,
                                                evaluateStandalonePublication(
                                                        expression, expression, activation),
                                                expression)));
                assertEquals(1, cancellations.get(), "no retry or duplicate cancellation of publication producer");
                assertEquals(0, producer.get().waiterCountForTesting());
                assertEquals(0, domain.liveTaskCount());
            } finally {
                ProtosFutureValue outstanding = producer.get();
                if (outstanding != null && outstanding.isPending()) {
                    outstanding.resolve(produced.get(), activation);
                }
                applicationTask.requestCancellation();
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
                var seal = policyClass.getDeclaredMethod("seal");
                seal.setAccessible(true);
                seal.invoke(policy);
                ((AutoCloseable) policy).close();
            }
        }
    }

    private static Object evaluateStandalonePublication(
            String phase, String source, ProtosActivation activation) {
        try {
            return com.guillermomolina.protos.execution.ProtosTestExecutionSupport
                    .evaluate(source, activation);
        } catch (ProtosSignalException signal) {
            Object message = signal.error()
                    .readLocalSlot("message").orElse(null);
            String detail = message instanceof ProtosStringValue string
                    ? string.value()
                    : String.valueOf(message);
            throw new AssertionError(
                    "Publication " + phase + " failed: " + detail
                            + "; trace=" + signal.terminalDiagnosticTrace(),
                    signal);
        }
    }

    private static ProtosActivation publicationActivation() {
        ProtosActivation owner = prelude.newModuleActivation();
        return prelude.newModuleActivation(
                owner.actorModuleState(),
                ProtosModuleKey.source("std:io/files/PublicationHarness.protos"),
                owner.context(),
                owner.executionDomain());
    }

    private static Object executePublication(String file, ProtosActivation activation)
            throws IOException {
        Path directory = CASE_ROOT.resolve("publication");
        String source =
                Files.readString(directory.resolve("fixtures.protos"), StandardCharsets.UTF_8)
                        + "\n"
                        + Files.readString(directory.resolve(file), StandardCharsets.UTF_8);
        ProtosExecutionOutcome outcome =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.execute(
                        directory.resolve(file).toString(), source, activation);
        return switch (outcome.state()) {
            case COMPLETED -> outcome.value();
            case FAILED -> throw new ProtosSignalException(outcome.error());
            case CANCELLED -> throw new AssertionError("publication harness root cancelled");
        };
    }

    private static void publicationCancellationCase(
            String boundary,
            boolean ready,
            boolean beforeEffect,
            boolean replacement,
            String failureAt,
            String cleanupFailureAt) throws Exception {
        publicationCancellationCase(boundary, ready, beforeEffect, replacement,
                failureAt, cleanupFailureAt, false);
    }

    private static void publicationCancellationCase(
            String boundary, boolean ready, boolean beforeEffect, boolean replacement,
            String failureAt, String cleanupFailureAt, boolean missingInitialIdentity) throws Exception {
        ProtosActivation activation = publicationActivation();
        ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosFutureValue gate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        ProtosFutureValue custodyGate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        boolean waitForCustody =
                !ready && !beforeEffect
                        && List.of("directoryCreate", "targetOpen", "stageOpen", "mode", "commit")
                                .contains(boundary);
        AtomicReference<ProtosFutureValue> pending = new AtomicReference<>();
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger producerCancellations = new AtomicInteger();
        control.createLocalSlot(
                "pending",
                ProtosClosureValue.externalClosure((current, arguments) -> {
                    assertEquals(1, starts.incrementAndGet(), boundary);
                    ProtosFutureValue operation =
                            new ProtosFutureValue(
                                    prelude.futurePrototype(), activation.executionDomain());
                    operation.attachCancellationProducer(() -> {
                        producerCancellations.incrementAndGet();
                        if (beforeEffect) {
                            operation.cancelTerminal();
                        }
                        custodyGate.resolve(ProtosNullValue.INSTANCE, activation);
                    });
                    pending.set(operation);
                    result.set(arguments.get(0));
                    gate.resolve(ProtosNullValue.INSTANCE, current);
                    return operation;
                }));
        control.createLocalSlot(
                "complete",
                ProtosClosureValue.externalClosure((current, arguments) -> {
                    if (waitForCustody) {
                        assertEquals(ProtosFutureValue.State.PENDING, pending.get().state(), boundary);
                        assertEquals(1, pending.get().waiterCountForTesting(), boundary);
                        ProtosObjectValue receipt =
                                assertInstanceOf(
                                        ProtosObjectValue.class,
                                        control.readLocalSlot("receipt").orElseThrow());
                        ProtosFutureValue completion =
                                assertInstanceOf(
                                        ProtosFutureValue.class,
                                        receipt.readLocalSlot("completion").orElseThrow());
                        assertEquals(ProtosFutureValue.State.PENDING, completion.state(), boundary);
                    }
                    assertTrue(pending.get().resolve(result.get(), current), boundary);
                    return ProtosNullValue.INSTANCE;
                }));
        activation.context().createLocalSlot("control", control);
        activation.context().createLocalSlot("gate", gate);
        activation.context().createLocalSlot("custodyGate", custodyGate);
        activation.context().createLocalSlot("waitForCustody", waitForCustody);
        activation.context().createLocalSlot("pauseAt", new ProtosStringValue(boundary));
        activation.context().createLocalSlot("readyBeforeCancel", ready);
        activation.context().createLocalSlot("beforeEffect", beforeEffect);
        activation.context().createLocalSlot("missingInitialIdentity", missingInitialIdentity);
        activation.context().createLocalSlot(
                "existing",
                replacement || List.of(
                                "targetOpen", "targetProfile", "targetDescriptor",
                                "targetClose", "mode", "read")
                        .contains(boundary));
        activation.context().createLocalSlot("failureAt", new ProtosStringValue(failureAt));
        activation.context().createLocalSlot("cleanupFailureAt", new ProtosStringValue(cleanupFailureAt));
        ExecutorService executor = daemonExecutor();
        try {
            CompletableFuture<Object> execution =
                    CompletableFuture.supplyAsync(() -> {
                        try {
                            return executePublication("publish-bytes-cancellation.protos", activation);
                        } catch (IOException failure) {
                            throw new CompletionException(failure);
                        }
                    }, executor);
            assertSame(Boolean.TRUE, execution.get(30, TimeUnit.SECONDS), boundary);
        } finally {
            ProtosFutureValue outstanding = pending.get();
            if (outstanding != null && outstanding.isPending()) {
                outstanding.resolve(result.get(), activation);
            }
            gate.resolve(ProtosNullValue.INSTANCE, activation);
            custodyGate.resolve(ProtosNullValue.INSTANCE, activation);
            shutdown(executor);
        }
        ProtosObjectValue receipt =
                assertInstanceOf(
                        ProtosObjectValue.class, control.readLocalSlot("receipt").orElseThrow());
        ProtosFutureValue completion =
                assertInstanceOf(
                        ProtosFutureValue.class, receipt.readLocalSlot("completion").orElseThrow());
        assertTrue(completion.producerTask().isPresent(), boundary);
        assertEquals(ProtosFutureValue.State.CANCELLED, completion.state(), boundary);
        if (boundary.equals("beforeStart")) {
            assertEquals(0, starts.get());
        } else {
            assertEquals(1, starts.get());
            assertTrue(pending.get().producerTask().isEmpty(), boundary);
            assertEquals(
                    beforeEffect ? ProtosFutureValue.State.CANCELLED : ProtosFutureValue.State.RESOLVED,
                    pending.get().state(), boundary);
            if (beforeEffect) {
                assertEquals(1, producerCancellations.get(), boundary);
            }
            if (waitForCustody) {
                assertEquals(1, producerCancellations.get(), boundary);
            }
        }
        assertEquals(0, activation.executionDomain().liveTaskCount(), boundary);
    }

    @Test
    void readAllBytesReturnsFreshFutureAndFreshOpenBytesForEmptyFile() throws Exception {
        Files.write(authorityRoot.resolve("empty.bin"), new byte[0]);

        try (Fixture fixture = fixture()) {
            assertSame(
                    Boolean.TRUE,
                    execute("read-all-bytes-empty.protos", fixture.activation()));
        }
    }

    @Test
    void readAllBytesPreservesOrderedContentAcrossMultipleReadWindows() throws Exception {
        byte[] content = new byte[131089];
        Arrays.fill(content, 0, 65536, (byte) 65);
        Arrays.fill(content, 65536, 131072, (byte) 66);
        Arrays.fill(content, 131072, content.length, (byte) 67);
        Files.write(authorityRoot.resolve("multi.bin"), content);

        try (Fixture fixture = fixture()) {
            assertSame(
                    Boolean.TRUE,
                    execute("read-all-bytes-multichunk.protos", fixture.activation()));
        }
    }

    @Test
    void readAllBytesPropagatesOpenFailureAsTheExistingCoreIoError() throws Exception {
        try (Fixture fixture = fixture()) {
            ProtosSignalException signal =
                    assertThrows(
                            ProtosSignalException.class,
                            () ->
                                    execute(
                                            "read-all-bytes-open-error.protos",
                                            fixture.activation()));

            assertSame(
                    ProtosCoreErrors.prototype(
                            fixture.activation(), ProtosCoreErrors.StandardError.I_O_ERROR),
                    signal.error().parent().orElseThrow());
        }
    }


    @Test
    void readAllBytesCancellationAfterAcquiredReadClosesBeforeTerminalCancellation()
            throws Exception {
        ControlledFixture fixture = controlledFixture(ReadMode.PENDING);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("read-all-bytes-cancel-after-acquire.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue helperFuture = helperFuture(fixture);

            assertEquals(ProtosFutureValue.State.PENDING, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertEquals(1, fixture.resource().readStarts());
            assertEquals(1, fixture.resource().readCancellations());
            assertEquals(1, fixture.resource().closeStarts());
            assertEquals(0, fixture.backend().untransferredReleases());

            fixture.resource().succeedClose();
            ProtosObjectValue result =
                    assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS));

            assertSame(Boolean.TRUE, result.readLocalSlot("sameCancelResult").orElseThrow());
            assertSame(Boolean.TRUE, result.readLocalSlot("cancelled").orElseThrow());
            assertSame(helperFuture, result.readLocalSlot("future").orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
            assertEquals(1, fixture.resource().readStarts());
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }

    @Test
    void readAllBytesReadFailureWaitsForSuspendingCleanupBeforePropagation()
            throws Exception {
        ControlledFixture fixture = controlledFixture(ReadMode.FAIL_FIRST_THEN_PENDING);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("read-all-bytes-observe-io-error.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue helperFuture = helperFuture(fixture);

            assertEquals(ProtosFutureValue.State.PENDING, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertEquals(2, fixture.resource().readStarts());
            assertEquals(1, fixture.resource().readCancellations());
            assertEquals(1, fixture.resource().closeStarts());

            fixture.resource().succeedClose();
            ProtosObjectValue result =
                    assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS));

            assertObservedIoFailure(fixture, result, helperFuture);
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }

    @Test
    void readAllBytesCloseFailureAfterSuccessfulReadFailsOnlyAfterCleanupCompletes()
            throws Exception {
        ControlledFixture fixture = controlledFixture(ReadMode.EOF);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("read-all-bytes-observe-io-error.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue helperFuture = helperFuture(fixture);

            assertEquals(ProtosFutureValue.State.PENDING, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertTrue(fixture.resource().readStarts() > 0);
            assertEquals(1, fixture.resource().closeStarts());

            fixture.resource().failClose();
            ProtosObjectValue result =
                    assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS));

            assertObservedIoFailure(fixture, result, helperFuture);
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }

    @Test
    void readAllBytesLaterCloseFailureComposesWithEarlierReadFailurePrecedence()
            throws Exception {
        ControlledFixture fixture = controlledFixture(ReadMode.FAIL_FIRST_THEN_PENDING);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("read-all-bytes-observe-io-error.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue helperFuture = helperFuture(fixture);

            // The body has already established a read failure, but D043 cleanup is
            // still active and the helper cannot expose a terminal result before
            // the later close outcome is known.
            assertEquals(ProtosFutureValue.State.PENDING, helperFuture.state());
            assertEquals(2, fixture.resource().readStarts());
            assertEquals(1, fixture.resource().readCancellations());

            fixture.resource().failClose();
            ProtosObjectValue result =
                    assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS));

            assertObservedIoFailure(fixture, result, helperFuture);
            assertEquals(1, fixture.resource().closeStarts());
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }


    @Test
    void readAllBytesCancellationDuringPendingOpenReleasesLateUntransferredAcquisition()
            throws Exception {
        PendingOpenFixture fixture = pendingOpenFixture();
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync(
                        "read-all-bytes-cancel-pending-open.protos",
                        fixture.activation(),
                        executor);
        try {
            assertTrue(
                    fixture.backend().awaitOpenCancellation(),
                    "pending Filesystem.open cancellation was not requested");

            ProtosObjectValue result =
                    assertInstanceOf(
                            ProtosObjectValue.class,
                            execution.get(5, TimeUnit.SECONDS));
            ProtosFutureValue helperFuture =
                    assertInstanceOf(
                            ProtosFutureValue.class,
                            fixture.control().readLocalSlot("future").orElseThrow());

            assertSame(
                    Boolean.TRUE,
                    result.readLocalSlot("sameCancelResult").orElseThrow());
            assertSame(
                    Boolean.TRUE,
                    result.readLocalSlot("cancelled").orElseThrow());
            assertSame(helperFuture, result.readLocalSlot("future").orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertEquals(1, fixture.backend().openCancellations());
            assertEquals(0, fixture.backend().untransferredReleases());
            assertEquals(0, fixture.resource().readStarts());
            assertEquals(0, fixture.resource().closeStarts());

            // A backend result that arrives after pre-commit cancellation cannot
            // transfer a File to the already-cancelled helper. The standard open
            // flow owns that untransferred result and releases it exactly once.
            fixture.backend().succeedLate();
            assertEquals(1, fixture.backend().untransferredReleases());
            assertEquals(0, fixture.resource().readStarts());
            assertEquals(0, fixture.resource().closeStarts());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
        } finally {
            fixture.backend().succeedLateIfPending();
            shutdown(executor);
        }
    }



    @Test
    void boundedReadAdmissionCompletesBeforeAnyAcquisition() throws Exception {
        ControlledFixture fixture = controlledFixture(
                ReadMode.DATA, ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                new byte[0], 65536);
        assertSame(Boolean.TRUE,
                execute("bounded-reads/read-bounded-bytes-invalid-before-io.protos", fixture.activation()));
        assertEquals(0, fixture.backend().openCount());
        assertEquals(0, fixture.resource().readStarts());
        assertEquals(0, fixture.resource().closeStarts());
    }

    @Test
    void boundedReadsRequestOnlyTheRemainingBudgetAndOneDetectionOctet() throws Exception {
        runBoundedReadCase(0, 0, 65536, false, List.of(1));
        runBoundedReadCase(0, 1, 65536, false, List.of(1));
        runBoundedReadCase(4, 4, 65536, false, List.of(5, 1));
        runBoundedReadCase(4, 4, 2, false, List.of(5, 3, 1));
        runBoundedReadCase(5, 4, 2, false, List.of(6, 4, 2));
        runBoundedReadCase(4, 5, 2, false, List.of(5, 3, 1));
        runBoundedReadCase(65535, 65536, 65536, false, List.of(65536));
        runBoundedReadCase(65536, 65536, 65536, false, List.of(65536, 1));
        runBoundedReadCase(65536, 65537, 65536, false, List.of(65536, 1));
        runBoundedReadCase(131075, 131075, 65536, false, List.of(65536, 65536, 4, 1));
        runBoundedReadCase(131075, 131076, 65536, false, List.of(65536, 65536, 4));
    }

    @Test
    void boundedReadSuccessAndExcessBothWaitForCloseAndPropagateCloseFailure() throws Exception {
        runBoundedReadCase(0, 0, 65536, true, List.of(1));
        runBoundedReadCase(4, 4, 2, true, List.of(5, 3, 1));
        // The over-limit IOError is established before asynchronous close fails.
        runBoundedReadCase(4, 5, 2, true, List.of(5, 3, 1));
    }

    private void runBoundedReadCase(
            int bound, int size, int deliveryLimit, boolean closeFails, List<Integer> requests)
            throws Exception {
        byte[] content = new byte[size];
        for (int index = 0; index < size; index++) {
            content[index] = (byte) ((index * 31L + 7L) & 0xffL);
        }
        ControlledFixture fixture = controlledFixture(
                ReadMode.DATA, ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                content, deliveryLimit);
        fixture.resource().boundedBudget = bound;
        fixture.activation().context().createLocalSlot("bound", (long) bound);
        fixture.activation().context().createLocalSlot("expectedSize", (long) size);
        boolean fails = size > bound || closeFails;
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution = executeAsync(
                fails ? "bounded-reads/read-bounded-bytes-observe-io-error.protos"
                        : "bounded-reads/read-bounded-bytes-content.protos",
                fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue future = helperFuture(fixture);
            assertEquals(ProtosFutureValue.State.PENDING, future.state());
            assertFalse(execution.isDone(), "the result escaped before close completion");
            assertDefaultReadOpen(fixture.backend());
            assertEquals(requests, fixture.resource().requests());
            assertTrue(requests.stream().allMatch(request -> request > 0 && request <= 65536));
            assertTrue(fixture.resource().delivered.get() <= (long) bound + 1);
            assertEquals(size <= bound ? 1 : 0, fixture.resource().eofCompletions.get());
            assertEquals(1, fixture.resource().closeStarts());
            if (closeFails) {
                fixture.resource().failClose();
            } else {
                fixture.resource().succeedClose();
            }
            // A liveness bound, not a speed bound: after close the guest still verifies every
            // octet (up to 131075) in interpreted code, as the publication cases above do.
            Object result = execution.get(30, TimeUnit.SECONDS);
            if (fails) {
                assertObservedIoFailure(fixture, assertInstanceOf(ProtosObjectValue.class, result), future);
            } else {
                assertSame(Boolean.TRUE, result);
                assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
            }
            // Neither EOF, excess detection nor cleanup may issue another read.
            assertEquals(requests, fixture.resource().requests());
            assertEquals(0, fixture.resource().readCancellations());
            assertEquals(0, fixture.backend().untransferredReleases());
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }

    @Test
    void boundedReadFailureWaitsForCleanupWithExistingErrorPrecedence() throws Exception {
        for (boolean closeFails : List.of(false, true)) {
            ControlledFixture fixture = controlledFixture(
                    ReadMode.FAIL_FIRST_THEN_PENDING,
                    ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                    new byte[0], 65536);
            fixture.activation().context().createLocalSlot("bound", 4L);
            ExecutorService executor = daemonExecutor();
            CompletableFuture<Object> execution = executeAsync(
                    "bounded-reads/read-bounded-bytes-observe-io-error.protos", fixture.activation(), executor);
            try {
                assertTrue(fixture.resource().awaitCloseStarted());
                ProtosFutureValue future = helperFuture(fixture);
                assertEquals(ProtosFutureValue.State.PENDING, future.state());
                assertFalse(execution.isDone());
                assertDefaultReadOpen(fixture.backend());
                assertEquals(List.of(5), fixture.resource().requests());
                if (closeFails) {
                    fixture.resource().failClose();
                } else {
                    fixture.resource().succeedClose();
                }
                assertObservedIoFailure(fixture,
                        assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS)),
                        future);
                assertEquals(List.of(5), fixture.resource().requests());
                assertEquals(1, fixture.resource().closeStarts());
            } finally {
                fixture.resource().succeedCloseIfPending();
                shutdown(executor);
            }
        }
    }

    @Test
    void boundedReadCancellationDuringReadClosesBeforeTerminalCancellation()
            throws Exception {
        ControlledFixture fixture = controlledFixture(
                ReadMode.PENDING, ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS,
                new byte[0], 65536);
        fixture.activation().context().createLocalSlot("bound", 4L);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("bounded-reads/read-bounded-bytes-cancel-after-acquire.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            ProtosFutureValue helperFuture = helperFuture(fixture);

            assertEquals(ProtosFutureValue.State.PENDING, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertEquals(1, fixture.resource().readStarts());
            assertEquals(1, fixture.resource().readCancellations());
            assertEquals(1, fixture.resource().closeStarts());
            assertEquals(0, fixture.backend().untransferredReleases());

            fixture.resource().succeedClose();
            ProtosObjectValue result =
                    assertInstanceOf(ProtosObjectValue.class, execution.get(5, TimeUnit.SECONDS));

            assertSame(Boolean.TRUE, result.readLocalSlot("sameCancelResult").orElseThrow());
            assertSame(Boolean.TRUE, result.readLocalSlot("cancelled").orElseThrow());
            assertSame(helperFuture, result.readLocalSlot("future").orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
            assertEquals(1, fixture.resource().readStarts());
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }

    @Test
    void boundedReadPrecommitCancellationReleasesLateUntransferredAcquisition()
            throws Exception {
        PendingOpenFixture fixture = pendingOpenFixture(true, false);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync(
                        "bounded-reads/read-bounded-bytes-cancel-pending-open.protos",
                        fixture.activation(),
                        executor);
        try {
            assertTrue(
                    fixture.backend().awaitOpenCancellation(),
                    "pending Filesystem.open cancellation was not requested");

            ProtosObjectValue result =
                    assertInstanceOf(
                            ProtosObjectValue.class,
                            execution.get(5, TimeUnit.SECONDS));
            ProtosFutureValue helperFuture =
                    assertInstanceOf(
                            ProtosFutureValue.class,
                            fixture.control().readLocalSlot("future").orElseThrow());

            assertSame(
                    Boolean.TRUE,
                    result.readLocalSlot("sameCancelResult").orElseThrow());
            assertSame(
                    Boolean.TRUE,
                    result.readLocalSlot("cancelled").orElseThrow());
            assertSame(helperFuture, result.readLocalSlot("future").orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
            assertDefaultReadOpen(fixture.backend());
            assertEquals(1, fixture.backend().openCancellations());
            assertEquals(0, fixture.backend().untransferredReleases());
            assertEquals(0, fixture.resource().readStarts());
            assertEquals(0, fixture.resource().closeStarts());

            // A backend result that arrives after pre-commit cancellation cannot
            // transfer a File to the already-cancelled helper. The standard open
            // flow owns that untransferred result and releases it exactly once.
            fixture.backend().succeedLate();
            assertEquals(1, fixture.backend().untransferredReleases());
            assertEquals(0, fixture.resource().readStarts());
            assertEquals(0, fixture.resource().closeStarts());
            assertEquals(ProtosFutureValue.State.CANCELLED, helperFuture.state());
        } finally {
            fixture.backend().succeedLateIfPending();
            shutdown(executor);
        }
    }



    @Test
    void boundedReadCommittedPendingAcquisitionIsClosedAfterCancellation() throws Exception {
        PendingOpenFixture fixture = pendingOpenFixture(true, true);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution = executeAsync(
                "bounded-reads/read-bounded-bytes-cancel-pending-open.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.backend().awaitOpenCancellation());
            assertDefaultReadOpen(fixture.backend());
            ProtosFutureValue future = assertInstanceOf(ProtosFutureValue.class,
                    fixture.control().readLocalSlot("future").orElseThrow());
            assertEquals(ProtosFutureValue.State.PENDING, future.state());
            assertEquals(0, fixture.resource().readStarts());
            assertEquals(0, fixture.resource().closeStarts());
            fixture.backend().succeedLate();
            assertBoundedAcquisitionCancelled(fixture, execution.get(5, TimeUnit.SECONDS));
        } finally {
            fixture.backend().succeedLateIfPending();
            shutdown(executor);
        }
    }

    @Test
    void boundedReadCancellationAfterAcquisitionCompletionBeforeConsumerResumeClosesOnce()
            throws Exception {
        for (boolean committed : List.of(false, true)) {
            PendingOpenFixture fixture = pendingOpenFixture(true, committed);
            assertBoundedAcquisitionCancelled(fixture,
                    execute("bounded-reads/read-bounded-bytes-cancel-ready-open.protos", fixture.activation()));
            assertDefaultReadOpen(fixture.backend());
        }
    }

    private static void assertBoundedAcquisitionCancelled(PendingOpenFixture fixture, Object value) {
        ProtosObjectValue result = assertInstanceOf(ProtosObjectValue.class, value);
        ProtosFutureValue future = assertInstanceOf(ProtosFutureValue.class,
                fixture.control().readLocalSlot("future").orElseThrow());
        assertSame(Boolean.TRUE, result.readLocalSlot("sameCancelResult").orElseThrow());
        assertSame(Boolean.TRUE, result.readLocalSlot("cancelled").orElseThrow());
        assertSame(future, result.readLocalSlot("future").orElseThrow());
        assertEquals(ProtosFutureValue.State.CANCELLED, future.state());
        assertEquals(0, fixture.resource().readStarts());
        assertEquals(1, fixture.resource().closeStarts());
        assertEquals(0, fixture.backend().untransferredReleases());
    }

    @Test
    void writeAllBytesBehaviorIsDrivenByProtosCases() throws Exception {
        WriteFixture snapshot =
                runWriteCase(
                        "write-all-bytes-snapshot.protos",
                        WriteMode.SUCCESS,
                        new byte[0],
                        0,
                        0);
        assertWriteOpen(snapshot.backend());
        assertEquals(1, snapshot.resource().writeStarts());
        assertEquals(3, snapshot.resource().maxWriteLength());

        WriteFixture empty =
                runWriteCase(
                        "write-all-bytes-truncate-empty.protos",
                        WriteMode.SUCCESS,
                        "stale".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertWriteOpen(empty.backend());
        assertEquals(0, empty.resource().writeStarts());

        WriteFixture large =
                runWriteCase(
                        "write-all-bytes-large-bounded.protos",
                        WriteMode.SUCCESS,
                        new byte[0],
                        0,
                        131089);
        assertWriteOpen(large.backend());
        assertEquals(3, large.resource().writeStarts());
        assertTrue(large.resource().maxWriteLength() <= 65536);

        WriteFixture prefixFailure =
                runWriteCase(
                        "write-all-bytes-prefix-failure.protos",
                        WriteMode.FAIL_PREFIX,
                        new byte[0],
                        3,
                        0);
        assertWriteOpen(prefixFailure.backend());
        assertEquals(1, prefixFailure.resource().writeStarts());

        WriteFixture closeFailure =
                runWriteCase(
                        "write-all-bytes-close-failure.protos",
                        WriteMode.CLOSE_FAILURE,
                        new byte[0],
                        0,
                        0);
        assertWriteOpen(closeFailure.backend());
        assertEquals(1, closeFailure.resource().closeStarts());

        WriteFixture pendingWrite =
                runWriteCase(
                        "write-all-bytes-cancel-pending-write.protos",
                        WriteMode.PENDING_UNCOMMITTED_WRITE,
                        "old".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertWriteOpen(pendingWrite.backend());
        assertEquals(1, pendingWrite.resource().writeStarts());
        assertEquals(1, pendingWrite.resource().writeCancellations());
        assertEquals(1, pendingWrite.resource().closeStarts());

        WriteFixture invalid =
                runWriteCase(
                        "write-all-bytes-invalid-before-io.protos",
                        WriteMode.SUCCESS,
                        "unchanged".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertEquals(0, invalid.backend().writeOpenCount());
        assertEquals(0, invalid.resource().writeStarts());

        WriteFixture openFailure =
                runWriteCase(
                        "write-all-bytes-open-failure.protos",
                        WriteMode.OPEN_FAILURE,
                        "unchanged".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertWriteOpen(openFailure.backend());
        assertEquals(0, openFailure.resource().writeStarts());
    }

    @Test
    void writeAllBytesCommittedPendingOpenCustodyIsDrivenByProtosCase() throws Exception {
        WriteFixture fixture =
                writeFixture(
                        WriteMode.COMMITTED_PENDING_OPEN,
                        "stale".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync(
                        "write-all-bytes-cancel-committed-open.protos",
                        fixture.activation(),
                        executor);
        try {
            assertTrue(
                    fixture.backend().awaitCommittedOpenCancellation(),
                    "committed pending Filesystem.open cancellation was not requested");
            assertWriteOpen(fixture.backend());
            assertEquals(0, fixture.resource().writeStarts());
            assertEquals(0, fixture.resource().closeStarts());
            assertEquals(0, fixture.backend().untransferredReleases());

            fixture.backend().completeCommittedOpen();
            assertSame(
                    Boolean.TRUE,
                    execution.get(5, TimeUnit.SECONDS));

            assertEquals(0, fixture.resource().writeStarts());
            assertEquals(1, fixture.resource().closeStarts());
            assertEquals(0, fixture.backend().untransferredReleases());
            assertEquals(0, fixture.backend().contentSnapshot().length);
        } finally {
            fixture.backend().completeCommittedOpenIfPending();
            shutdown(executor);
        }
    }




    @Test
    void wholeTextHelpersBehaviorIsDrivenByProtosCases() throws Exception {
        runWriteCase(
                "read-all-text-latin1.protos",
                WriteMode.SUCCESS,
                new byte[] {99, 97, 102, (byte) 0xe9},
                0,
                0);
        runWriteCase(
                "read-all-text-utf8-strict-error.protos",
                WriteMode.SUCCESS,
                new byte[] {(byte) 0xc3, 0x28},
                0,
                0);
        runWriteCase(
                "read-all-text-no-default-encoding.protos",
                WriteMode.SUCCESS,
                "unchanged".getBytes(StandardCharsets.ISO_8859_1),
                0,
                0);

        WriteFixture write =
                runWriteCase(
                        "write-all-text-utf16be.protos",
                        WriteMode.SUCCESS,
                        "stale".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertWriteOpen(write.backend());

        WriteFixture encodingFailure =
                runWriteCase(
                        "write-all-text-encoding-error-before-io.protos",
                        WriteMode.SUCCESS,
                        "unchanged".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertEquals(0, encodingFailure.backend().writeOpenCount());

        WriteFixture missingEncoding =
                runWriteCase(
                        "write-all-text-no-default-encoding.protos",
                        WriteMode.SUCCESS,
                        "unchanged".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertEquals(0, missingEncoding.backend().writeOpenCount());

        WriteFixture cancelled =
                runWriteCase(
                        "write-all-text-cancel-pending-write.protos",
                        WriteMode.PENDING_UNCOMMITTED_WRITE,
                        "old".getBytes(StandardCharsets.ISO_8859_1),
                        0,
                        0);
        assertEquals(1, cancelled.resource().writeCancellations());

        WriteFixture closeFailure =
                runWriteCase(
                        "write-all-text-close-failure.protos",
                        WriteMode.CLOSE_FAILURE,
                        new byte[0],
                        0,
                        0);
        assertEquals(1, closeFailure.resource().closeStarts());
    }

    @Test
    void readAllTextCloseFailureIsObservedByProtosCase() throws Exception {
        ControlledFixture fixture = controlledFixture(ReadMode.EOF);
        ExecutorService executor = daemonExecutor();
        CompletableFuture<Object> execution =
                executeAsync("read-all-text-close-failure.protos", fixture.activation(), executor);
        try {
            assertTrue(fixture.resource().awaitCloseStarted(), "File close did not start");
            fixture.resource().failClose();
            assertSame(Boolean.TRUE, execution.get(5, TimeUnit.SECONDS));
        } finally {
            fixture.resource().succeedCloseIfPending();
            shutdown(executor);
        }
    }


    private Fixture fixture() throws Exception {
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosNioReadOnlyTreeFilesystemBackend backend =
                new ProtosNioReadOnlyTreeFilesystemBackend(authorityRoot);
        if (!backend.secureConfinementAvailable()) {
            backend.close();
            assumeTrue(false, "host provider has no SecureDirectoryStream");
        }

        ProtosObjectValue rawFilesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(), activation, backend);
        ProtosFilesystemValue filesystem =
                org.junit.jupiter.api.Assertions.assertInstanceOf(
                        ProtosFilesystemValue.class, rawFilesystem);
        activation.context().createLocalSlot("filesystem", filesystem);
        return new Fixture(activation, backend);
    }


    private ControlledFixture controlledFixture(ReadMode readMode) throws Exception {
        return controlledFixture(readMode, ProtosStandardFilesystemProtocol.LibrarySupport.NONE,
                new byte[0], Integer.MAX_VALUE);
    }

    private ControlledFixture controlledFixture(
            ReadMode readMode,
            ProtosStandardFilesystemProtocol.LibrarySupport support,
            byte[] content,
            int deliveryLimit) throws Exception {
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosFutureValue gate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        ControlledReadableResource resource =
                new ControlledReadableResource(readMode, gate, activation, content, deliveryLimit);
        ControlledBackend backend = new ControlledBackend(resource, support);
        ProtosFilesystemValue filesystem =
                assertInstanceOf(
                        ProtosFilesystemValue.class,
                        ProtosStandardFilesystemProtocol.createCapability(
                                prelude.bytesPrototypeForRuntime(), activation, backend));

        activation.context().createLocalSlot("filesystem", filesystem);
        activation.context().createLocalSlot("control", control);
        activation.context().createLocalSlot("gate", gate);
        return new ControlledFixture(activation, prelude, control, backend, resource);
    }


    private PendingOpenFixture pendingOpenFixture() throws Exception {
        return pendingOpenFixture(false, false);
    }

    private PendingOpenFixture pendingOpenFixture(boolean strictReads, boolean committed)
            throws Exception {
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosFutureValue gate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        LateReadableResource resource = new LateReadableResource();
        PendingOpenBackend backend =
                new PendingOpenBackend(resource, gate, activation, strictReads, committed);
        ProtosFilesystemValue filesystem =
                assertInstanceOf(
                        ProtosFilesystemValue.class,
                        ProtosStandardFilesystemProtocol.createCapability(
                                prelude.bytesPrototypeForRuntime(), activation, backend));

        activation.context().createLocalSlot("filesystem", filesystem);
        activation.context().createLocalSlot("control", control);
        activation.context().createLocalSlot("gate", gate);
        if (strictReads) {
            // Complete in the parent guest turn, before the child can resume value().
            control.createLocalSlot(
                    "completeAcquisition",
                    ProtosClosureValue.externalClosure((ignoredActivation, arguments) -> {
                        backend.succeedLate();
                        return ProtosNullValue.INSTANCE;
                    }));
        }
        return new PendingOpenFixture(activation, control, backend, resource);
    }



    private WriteFixture runWriteCase(
            String file,
            WriteMode mode,
            byte[] initialContent,
            int failurePrefix,
            int injectedPayloadSize)
            throws Exception {
        WriteFixture fixture =
                writeFixture(mode, initialContent, failurePrefix, injectedPayloadSize);
        try {
            assertSame(Boolean.TRUE, execute(file, fixture.activation()), file);
        } catch (ProtosSignalException signal) {
            throw new AssertionError("Protos conformance case signalled unexpectedly: " + file, signal);
        }
        return fixture;
    }

    private WriteFixture writeFixture(
            WriteMode mode,
            byte[] initialContent,
            int failurePrefix,
            int injectedPayloadSize)
            throws Exception {
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosFutureValue gate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        ControlledWritableResource resource =
                new ControlledWritableResource(mode, failurePrefix, gate, activation);
        ControlledWriteBackend backend =
                new ControlledWriteBackend(
                        mode, initialContent, gate, activation, resource);
        ProtosFilesystemValue filesystem =
                assertInstanceOf(
                        ProtosFilesystemValue.class,
                        ProtosStandardFilesystemProtocol.createCapability(
                                prelude.bytesPrototypeForRuntime(), activation, backend));

        activation.context().createLocalSlot("filesystem", filesystem);
        activation.context().createLocalSlot("control", control);
        activation.context().createLocalSlot("gate", gate);
        if (injectedPayloadSize > 0) {
            activation.context().createLocalSlot(
                    "largePayload",
                    patternedBytes(prelude, injectedPayloadSize));
        }
        return new WriteFixture(activation, control, backend, resource);
    }


    private static CompletableFuture<Object> executeAsync(
            String file, ProtosActivation activation, ExecutorService executor) {
        return CompletableFuture.supplyAsync(
                () -> {
                    try {
                        return execute(file, activation);
                    } catch (IOException failure) {
                        throw new CompletionException(failure);
                    }
                },
                executor);
    }

    private static ExecutorService daemonExecutor() {
        return Executors.newSingleThreadExecutor(
                runnable -> {
                    Thread thread = new Thread(runnable, "lib004-a2-controlled-execution");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    private static void shutdown(ExecutorService executor) throws InterruptedException {
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
    }

    private static ProtosFutureValue helperFuture(ControlledFixture fixture) {
        return assertInstanceOf(
                ProtosFutureValue.class,
                fixture.control().readLocalSlot("future").orElseThrow());
    }

    private static void assertObservedIoFailure(
            ControlledFixture fixture,
            ProtosObjectValue result,
            ProtosFutureValue helperFuture) {
        assertSame(Boolean.TRUE, result.readLocalSlot("failed").orElseThrow());
        assertSame(helperFuture, result.readLocalSlot("future").orElseThrow());
        assertEquals(ProtosFutureValue.State.FAILED, helperFuture.state());
        ProtosObjectValue error = helperFuture.failedError().orElseThrow();
        assertSame(error, result.readLocalSlot("observedError").orElseThrow());
        assertSame(
                ProtosCoreErrors.prototype(
                        fixture.activation(), ProtosCoreErrors.StandardError.I_O_ERROR),
                error.parent().orElseThrow());
    }

    private static void assertDefaultReadOpen(ControlledBackend backend) {
        assertEquals(0, backend.namespaceMutations.get());
        ProtosFilesystemOpenOptions options = backend.options().get();
        assertTrue(options.readAccess());
        assertFalse(options.writeAccess());
        assertEquals(ProtosFilesystemOpenOptions.Creation.EXISTING, options.creation());
        assertFalse(options.truncateInitialContent());
        assertEquals(1, backend.openCount());
        assertEquals(0, backend.openCancellations());
    }

    private static void assertDefaultReadOpen(PendingOpenBackend backend) {
        assertEquals(0, backend.namespaceMutations.get());
        ProtosFilesystemOpenOptions options = backend.options().get();
        assertTrue(options.readAccess());
        assertFalse(options.writeAccess());
        assertEquals(ProtosFilesystemOpenOptions.Creation.EXISTING, options.creation());
        assertFalse(options.truncateInitialContent());
        assertEquals(1, backend.openCount());
    }



    private static void assertWriteOpen(ControlledWriteBackend backend) {
        ProtosFilesystemOpenOptions options = backend.writeOptions().get();
        assertFalse(options.readAccess());
        assertTrue(options.writeAccess());
        assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE, options.creation());
        assertTrue(options.truncateInitialContent());
        assertEquals(1, backend.writeOpenCount());
    }

    private static ProtosBytesValue patternedBytes(ProtosPrelude prelude, int size) {
        ProtosBytesValue result = new ProtosBytesValue(prelude.bytesPrototypeForRuntime());
        for (int index = 0; index < size; index++) {
            result.indexedAdd(
                    Long.valueOf((index * 31L + 7L) & 0xffL));
        }
        return result;
    }


    // ----- std:io/files temporary resources (D276-L2-R1) -----

    private static final Path TEMPORARY_CASE =
            Path.of("protos", "tests", "filesystem", "library", "files-temporary-custody.protos");
    private static final byte[] ZERO_OCTETS = new byte[16];
    private static final byte[] KNOWN_OCTETS = {
        0x00, 0x01, 0x7f, (byte) 0x80, (byte) 0xab, (byte) 0xff, 0x10, 0x20,
        0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f, 0x5a, (byte) 0xa5
    };
    private static final String ZERO_HEX = "0".repeat(32);
    private static final String KNOWN_HEX = "00017f80abff10200a0b0c0d0e0f5aa5";

    @Test
    void temporaryNamesUseSixteenExplicitEntropyOctetsAndKeepLeadingZeroes() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture(
                        "names",
                        TemporaryMode.NORMAL,
                        List.of(ZERO_OCTETS, KNOWN_OCTETS, ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertEquals(List.of(16, 16, 16), x.entropy().requests);
            assertEquals(
                    List.of(
                            List.of("staging", "tmp-" + ZERO_HEX),
                            List.of("staging", "a-" + ZERO_HEX + ".tmp")),
                    x.backend().opens);
            assertEquals(List.of(List.of("staging", KNOWN_HEX + ".d")), x.backend().directories);
            assertEquals(2, x.backend().resources.size());
            assertEquals(1, x.backend().resources.get(0).writes.get(), "the File stayed writable");
            for (TemporaryResource resource : x.backend().resources) {
                assertEquals(1, resource.closes.get(), "closed once, by the caller");
            }
            assertEquals(0, x.backend().untransferredReleases.get());
            assertEquals(0, x.backend().removals.get());
        }
    }

    @Test
    void invalidTemporaryArgumentsConsumeNoEntropyAndHaveNoEffect() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("invalid", TemporaryMode.NORMAL, List.of(ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertTrue(x.entropy().requests.isEmpty());
            assertTrue(x.backend().opens.isEmpty());
            assertTrue(x.backend().directories.isEmpty());
        }
    }

    @Test
    void unsupportedProvidersConsumeNoEntropyAndHaveNoEffect() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("unsupported", TemporaryMode.UNSUPPORTED, List.of(ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertTrue(x.entropy().requests.isEmpty());
            assertTrue(x.backend().opens.isEmpty());
            assertTrue(x.backend().directories.isEmpty());
        }
    }

    @Test
    void aCollisionIsOneExclusiveAttemptThatNeverOverwrites() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("collision", TemporaryMode.COLLISION, List.of(ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertEquals(List.of(16, 16), x.entropy().requests);
            assertEquals(List.of(List.of("staging", "tmp-" + ZERO_HEX)), x.backend().opens);
            assertEquals(List.of(List.of("staging", "tmp-" + ZERO_HEX)), x.backend().directories);
            assertTrue(x.backend().resources.isEmpty(), "the existing entry was never acquired");
            assertEquals(0, x.backend().removals.get());
        }
    }

    @Test
    void anEntropyFailureHasNoFilesystemEffect() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("entropyFailure", TemporaryMode.ENTROPY_FAILURE, List.of())) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertEquals(List.of(16, 16), x.entropy().requests);
            assertTrue(x.backend().opens.isEmpty());
            assertTrue(x.backend().directories.isEmpty());
        }
    }

    @Test
    void retiredEntropyIsAuthenticButUnavailableWithoutAnyFilesystemEffect() throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("retiredEntropy", TemporaryMode.NORMAL, List.of(ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertTrue(x.entropy().requests.isEmpty());
            assertTrue(x.backend().opens.isEmpty());
            assertTrue(x.backend().directories.isEmpty());
        }
    }

    @Test
    void cancellationDuringACommittedPendingAcquisitionClosesTheLateFileOnce() throws Exception {
        ExecutorService executor = daemonExecutor();
        try (TemporaryFixture x =
                temporaryFixture("cancelPending", TemporaryMode.PENDING, List.of(ZERO_OCTETS))) {
            CompletableFuture<Object> execution =
                    CompletableFuture.supplyAsync(() -> executeTemporary(x), executor);
            try {
                assertTrue(
                        x.backend().pendingCancellation.await(5, TimeUnit.SECONDS),
                        "the pending acquisition was not cancelled");
                assertTrue(x.backend().resources.isEmpty());

                x.backend().completePendingOpen();
                assertSame(Boolean.TRUE, execution.get(5, TimeUnit.SECONDS));

                assertEquals(1, x.backend().resources.size());
                TemporaryResource late = x.backend().resources.get(0);
                assertEquals(1, late.closes.get(), "the late File is closed exactly once");
                assertEquals(0, late.writes.get());
                assertEquals(0, x.backend().untransferredReleases.get());
                assertEquals(0, x.backend().removals.get(), "no pathname is deleted");
                assertEquals(List.of(List.of("staging", "tmp-" + ZERO_HEX)), x.backend().opens);
            } finally {
                x.backend().completePendingOpenIfNeeded();
            }
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void cancellationBeforeAcquisitionCommitmentReleasesAnyUntransferredLateResult()
            throws Exception {
        ExecutorService executor = daemonExecutor();
        try (TemporaryFixture x =
                temporaryFixture("cancelPending", TemporaryMode.PRECOMMIT, List.of(ZERO_OCTETS))) {
            CompletableFuture<Object> execution =
                    CompletableFuture.supplyAsync(() -> executeTemporary(x), executor);
            try {
                assertTrue(x.backend().pendingCancellation.await(5, TimeUnit.SECONDS));
                assertSame(Boolean.TRUE, execution.get(5, TimeUnit.SECONDS));
                assertTrue(x.backend().resources.isEmpty());
                x.backend().completePendingOpen();
                assertEquals(1, x.backend().untransferredReleases.get());
                assertEquals(0, x.backend().resources.get(0).closes.get());
                assertEquals(0, x.backend().removals.get());
                assertEquals(1, x.backend().opens.size());
            } finally {
                x.backend().completePendingOpenIfNeeded();
            }
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void cancellationAfterAcquisitionCompletionBeforeConsumerResumeClosesTheFileOnce()
            throws Exception {
        try (TemporaryFixture x =
                temporaryFixture("cancelReady", TemporaryMode.PENDING, List.of(ZERO_OCTETS))) {
            assertSame(Boolean.TRUE, executeTemporary(x));
            assertEquals(1, x.backend().resources.size());
            assertEquals(1, x.backend().resources.get(0).closes.get());
            assertEquals(0, x.backend().resources.get(0).writes.get());
            assertEquals(0, x.backend().untransferredReleases.get());
            assertEquals(0, x.backend().removals.get());
        }
    }

    private enum TemporaryMode {
        NORMAL,
        UNSUPPORTED,
        COLLISION,
        ENTROPY_FAILURE,
        PENDING,
        PRECOMMIT
    }

    private record TemporaryFixture(
            ProtosStandaloneProcessBootstrap.Result process,
            TemporaryBackend backend,
            DeterministicEntropy entropy)
            implements AutoCloseable {
        @Override
        public void close() {
            process.process().requestTerminationForRuntime();
        }
    }

    /**
     * A genuine Entropy grant owned by a bootstrapped Process, whose backend answers the given
     * octet sequences in order; its RootActor activation executes the fixture.
     */
    private static TemporaryFixture temporaryFixture(
            String scenario, TemporaryMode mode, List<byte[]> octets) {
        DeterministicEntropy entropy =
                new DeterministicEntropy(octets, mode == TemporaryMode.ENTROPY_FAILURE);
        ProtosEntropyCapabilityValue grant = new ProtosEntropyCapabilityValue(prelude, entropy);
        ProtosStandaloneProcessBootstrap.Result process =
                ProtosStandaloneProcessBootstrap.create(
                        prelude,
                        List.of(),
                        ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN,
                        List.of(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        grant);
        ProtosActivation activation = process.activation();
        ProtosFutureValue gate =
                new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        TemporaryBackend backend = new TemporaryBackend(mode, gate, activation);
        activation.context().createLocalSlot(
                "filesystem",
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(), activation, backend));
        activation.context().createLocalSlot("scenario", new ProtosStringValue(scenario));
        ProtosObjectValue control = new ProtosObjectValue(ProtosObjectValue.rootObject());
        // Test-only owner-domain completion: the parent Task makes acquisition ready before
        // cancelling its suspended child, without letting that child cross its resume boundary.
        control.createLocalSlot(
                "completeAcquisition",
                ProtosClosureValue.externalClosure( (ignoredActivation, arguments) -> {
                    backend.completePendingOpen();
                    return ProtosNullValue.INSTANCE;
                }));
        activation.context().createLocalSlot("control", control);
        activation.context().createLocalSlot("gate", gate);
        return new TemporaryFixture(process, backend, entropy);
    }

    private static Object executeTemporary(TemporaryFixture x) {
        String source;
        try {
            source = Files.readString(TEMPORARY_CASE, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new CompletionException(failure);
        }
        ProtosExecutionOutcome outcome =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.execute(
                        TEMPORARY_CASE.toString(), source, x.process().activation());
        return switch (outcome.state()) {
            case COMPLETED -> outcome.value();
            case FAILED -> throw new ProtosSignalException(outcome.error());
            case CANCELLED -> throw new AssertionError("temporary custody root unexpectedly cancelled");
        };
    }

    /** Deterministic test Entropy backend; never a public deterministic mode. */
    private static final class DeterministicEntropy implements ProtosEntropyBackend {
        private final List<byte[]> octets;
        private final boolean fail;
        private final List<Integer> requests = new ArrayList<>();

        DeterministicEntropy(List<byte[]> octets, boolean fail) {
            this.octets = octets;
            this.fail = fail;
        }

        @Override
        public synchronized Cancellation generate(int count, Completion completion) {
            requests.add(count);
            if (fail || octets.isEmpty()) {
                completion.failed();
            } else {
                completion.succeeded(octets.get((requests.size() - 1) % octets.size()).clone());
            }
            return () -> {};
        }

        @Override
        public void close() {
            // Nothing is held.
        }
    }

    /** Controlled provider of exclusive creation; records every effect that reaches it. */
    private static final class TemporaryBackend
            implements ProtosStandardFilesystemProtocol.Backend {
        @Override
        public boolean writableAuthority() {
            return true;
        }
        private final TemporaryMode mode;
        private final ProtosFutureValue gate;
        private final ProtosActivation activation;
        private final List<List<String>> opens = new ArrayList<>();
        private final List<List<String>> directories = new ArrayList<>();
        private final List<TemporaryResource> resources = new ArrayList<>();
        private final AtomicInteger removals = new AtomicInteger();
        private final AtomicInteger untransferredReleases = new AtomicInteger();
        private final CountDownLatch pendingCancellation = new CountDownLatch(1);
        private final AtomicReference<ProtosStandardFilesystemProtocol.OpenCompletion> pending =
                new AtomicReference<>();
        private final AtomicBoolean pendingCompleted = new AtomicBoolean();

        TemporaryBackend(TemporaryMode mode, ProtosFutureValue gate, ProtosActivation activation) {
            this.mode = mode;
            this.gate = gate;
            this.activation = activation;
        }

        @Override
        public synchronized ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            assertFalse(options.readAccess());
            assertTrue(options.writeAccess());
            assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE_NEW, options.creation());
            assertFalse(options.truncateInitialContent());
            opens.add(path.components());
            if (mode == TemporaryMode.COLLISION) {
                completion.failed();
                return () -> {};
            }
            if (mode == TemporaryMode.PRECOMMIT) {
                pending.set(completion);
                gate.resolve(ProtosNullValue.INSTANCE, activation);
                return pendingCancellation::countDown;
            }
            if (!completion.commitPortableEffect()) {
                return () -> {};
            }
            if (mode == TemporaryMode.PENDING) {
                pending.set(completion);
                gate.resolve(ProtosNullValue.INSTANCE, activation);
                return pendingCancellation::countDown;
            }
            succeed(completion);
            return () -> {};
        }

        private synchronized void succeed(
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            TemporaryResource resource = new TemporaryResource();
            resources.add(resource);
            completion.succeeded(
                    resource,
                    new ProtosFileFlow.Capabilities(false, true, false, false, false, false),
                    untransferredReleases::incrementAndGet);
        }

        private void completePendingOpen() {
            if (!pendingCompleted.compareAndSet(false, true)) {
                throw new IllegalStateException("pending open already completed");
            }
            succeed(pending.get());
        }

        private void completePendingOpenIfNeeded() {
            if (pending.get() != null && pendingCompleted.compareAndSet(false, true)) {
                succeed(pending.get());
            }
        }

        @Override
        public synchronized ProtosFilesystemNamespaceMutationFlow.Cancellation createDirectory(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.DirectoryCreationCompletion completion) {
            directories.add(path.components());
            completion.commitDirectoryCreation(() -> mode != TemporaryMode.COLLISION);
            return () -> {};
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation remove(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            removals.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
            return mode == TemporaryMode.UNSUPPORTED
                    ? ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS
                    : ProtosStandardFilesystemProtocol.LibrarySupport.MUTATIONS;
        }
    }

    /** One acquired temporary File resource; counts writes and closes. */
    private static final class TemporaryResource implements ProtosFileFlow.WritableResource {
        private final AtomicInteger writes = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            writes.incrementAndGet();
            if (completion.commitFirstContribution()) {
                completion.succeeded();
            }
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            closes.incrementAndGet();
            completion.succeeded();
        }
    }

    private static Object execute(String file, ProtosActivation activation) throws IOException {
        String source =
                Files.readString(CASE_ROOT.resolve(file), StandardCharsets.UTF_8);
        ProtosExecutionOutcome outcome =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.execute(
source,
activation);

        return switch (outcome.state()) {
            case COMPLETED -> outcome.value();
            case FAILED -> throw new ProtosSignalException(outcome.error());
            case CANCELLED -> throw new AssertionError(
                    "LIB004-A1 conformance root unexpectedly cancelled");
        };
    }



    private enum ReadMode {
        PENDING,
        FAIL_FIRST_THEN_PENDING,
        EOF,
        DATA
    }

    private record ControlledFixture(
            ProtosActivation activation,
            ProtosPrelude prelude,
            ProtosObjectValue control,
            ControlledBackend backend,
            ControlledReadableResource resource) {}

    private static final class ControlledBackend
            implements ProtosStandardFilesystemProtocol.Backend {
        private final ControlledReadableResource resource;
        private final AtomicInteger openCount = new AtomicInteger();
        private final AtomicInteger namespaceMutations = new AtomicInteger();
        private final AtomicInteger openCancellations = new AtomicInteger();
        private final AtomicInteger untransferredReleases = new AtomicInteger();
        private final AtomicReference<ProtosFilesystemOpenOptions> options =
                new AtomicReference<>();

        private final ProtosStandardFilesystemProtocol.LibrarySupport support;

        private ControlledBackend(
                ControlledReadableResource resource,
                ProtosStandardFilesystemProtocol.LibrarySupport support) {
            this.resource = resource;
            this.support = support;
        }

        @Override
        public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
            return support;
        }

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions capturedOptions,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            openCount.incrementAndGet();
            if (!options.compareAndSet(null, capturedOptions)) {
                throw new IllegalStateException("LIB004-A2 expected exactly one open");
            }
            completion.succeeded(
                    resource,
                    new ProtosFileFlow.Capabilities(
                            true, false, false, false, false, false),
                    untransferredReleases::incrementAndGet);
            return openCancellations::incrementAndGet;
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation replace(
                ProtosPathComponents source, ProtosPathComponents target,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation remove(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation createDirectory(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.DirectoryCreationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        private AtomicReference<ProtosFilesystemOpenOptions> options() {
            return options;
        }

        private int openCount() {
            return openCount.get();
        }

        private int openCancellations() {
            return openCancellations.get();
        }

        private int untransferredReleases() {
            return untransferredReleases.get();
        }
    }

    private static final class ControlledReadableResource
            implements ProtosFileFlow.ReadableResource {
        private final ReadMode readMode;
        private final byte[] content;
        private final int deliveryLimit;
        private final List<Integer> requests = new ArrayList<>();
        private final AtomicInteger eofCompletions = new AtomicInteger();
        private final AtomicInteger delivered = new AtomicInteger();
        private Integer boundedBudget;
        private final ProtosFutureValue gate;
        private final ProtosActivation activation;
        private final AtomicInteger readStarts = new AtomicInteger();
        private final AtomicInteger readCancellations = new AtomicInteger();
        private final AtomicInteger closeStarts = new AtomicInteger();
        private final AtomicReference<ProtosFileFlow.CloseCompletion> closeCompletion =
                new AtomicReference<>();
        private final AtomicBoolean closeCompleted = new AtomicBoolean();
        private final CountDownLatch closeStarted = new CountDownLatch(1);

        private ControlledReadableResource(
                ReadMode readMode, ProtosFutureValue gate, ProtosActivation activation,
                byte[] content, int deliveryLimit) {
            this.readMode = readMode;
            this.gate = gate;
            this.activation = activation;
            this.content = content.clone();
            this.deliveryLimit = deliveryLimit;
        }

        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position,
                int maxBytes,
                ProtosFileFlow.ReadCompletion completion) {
            if (boundedBudget != null) {
                assertTrue(maxBytes > 0 && maxBytes <= 65536);
                assertTrue(position <= boundedBudget);
                assertTrue(maxBytes <= (long) boundedBudget - position + 1);
            }
            synchronized (requests) {
                requests.add(maxBytes);
            }
            int invocation = readStarts.incrementAndGet();
            if (invocation == 1) {
                gate.resolve(ProtosNullValue.INSTANCE, activation);
            }

            if (readMode == ReadMode.DATA) {
                if (position >= content.length) {
                    eofCompletions.incrementAndGet();
                    completion.eof();
                } else {
                    int start = Math.toIntExact(position);
                    int size = Math.min(Math.min(maxBytes, deliveryLimit), content.length - start);
                    delivered.addAndGet(size);
                    completion.data(Arrays.copyOfRange(content, start, start + size));
                }
                return () -> {};
            }
            if (readMode == ReadMode.EOF) {
                eofCompletions.incrementAndGet();
                completion.eof();
                return () -> {};
            }
            if (readMode == ReadMode.FAIL_FIRST_THEN_PENDING && invocation == 1) {
                completion.failed();
                return () -> {};
            }
            return readCancellations::incrementAndGet;
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            if (!closeCompletion.compareAndSet(null, completion)) {
                throw new IllegalStateException("File resource close started more than once");
            }
            closeStarts.incrementAndGet();
            closeStarted.countDown();
        }

        private List<Integer> requests() {
            synchronized (requests) {
                return List.copyOf(requests);
            }
        }

        private boolean awaitCloseStarted() throws InterruptedException {
            return closeStarted.await(5, TimeUnit.SECONDS);
        }

        private void succeedClose() {
            completeClose(false);
        }

        private void failClose() {
            completeClose(true);
        }

        private void succeedCloseIfPending() {
            ProtosFileFlow.CloseCompletion completion = closeCompletion.get();
            if (completion != null && closeCompleted.compareAndSet(false, true)) {
                completion.succeeded();
            }
        }

        private void completeClose(boolean fail) {
            ProtosFileFlow.CloseCompletion completion = closeCompletion.get();
            if (completion == null) {
                throw new IllegalStateException("File close has not started");
            }
            if (!closeCompleted.compareAndSet(false, true)) {
                throw new IllegalStateException("File close already completed");
            }
            if (fail) {
                completion.failed();
            } else {
                completion.succeeded();
            }
        }

        private int readStarts() {
            return readStarts.get();
        }

        private int readCancellations() {
            return readCancellations.get();
        }

        private int closeStarts() {
            return closeStarts.get();
        }
    }




    private enum WriteMode {
        SUCCESS,
        FAIL_PREFIX,
        CLOSE_FAILURE,
        PENDING_UNCOMMITTED_WRITE,
        COMMITTED_PENDING_OPEN,
        OPEN_FAILURE
    }

    private record WriteFixture(
            ProtosActivation activation,
            ProtosObjectValue control,
            ControlledWriteBackend backend,
            ControlledWritableResource resource) {}

    private static final class ControlledWriteBackend
            implements ProtosStandardFilesystemProtocol.Backend {
        private final WriteMode mode;
        private final ProtosFutureValue gate;
        private final ProtosActivation activation;
        private final ControlledWritableResource writeResource;
        private final java.util.ArrayList<Byte> content = new java.util.ArrayList<>();
        private final AtomicReference<ProtosFilesystemOpenOptions> writeOptions =
                new AtomicReference<>();
        private final AtomicReference<ProtosStandardFilesystemProtocol.OpenCompletion>
                committedOpenCompletion = new AtomicReference<>();
        private final AtomicInteger writeOpenCount = new AtomicInteger();
        private final AtomicInteger readOpenCount = new AtomicInteger();
        private final AtomicInteger openCancellations = new AtomicInteger();
        private final AtomicInteger untransferredReleases = new AtomicInteger();
        private final CountDownLatch committedOpenCancellation = new CountDownLatch(1);
        private final AtomicBoolean committedOpenCompleted = new AtomicBoolean();

        private ControlledWriteBackend(
                WriteMode mode,
                byte[] initialContent,
                ProtosFutureValue gate,
                ProtosActivation activation,
                ControlledWritableResource writeResource) {
            this.mode = mode;
            this.gate = gate;
            this.activation = activation;
            this.writeResource = writeResource;
            replaceContent(initialContent);
            writeResource.attachContent(this);
        }

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            if (isWriteAllBytesOpen(options)) {
                writeOpenCount.incrementAndGet();
                if (!writeOptions.compareAndSet(null, options)) {
                    throw new IllegalStateException("LIB004-B expected exactly one write open");
                }
                if (mode == WriteMode.OPEN_FAILURE) {
                    completion.failed();
                    return () -> {};
                }
                if (!completion.commitPortableEffect()) {
                    return () -> {};
                }
                truncateContent();

                if (mode == WriteMode.COMMITTED_PENDING_OPEN) {
                    if (!committedOpenCompletion.compareAndSet(null, completion)) {
                        throw new IllegalStateException("committed pending open already installed");
                    }
                    gate.resolve(ProtosNullValue.INSTANCE, activation);
                    return () -> {
                        openCancellations.incrementAndGet();
                        committedOpenCancellation.countDown();
                    };
                }

                completion.succeeded(
                        writeResource,
                        new ProtosFileFlow.Capabilities(
                                false, true, false, false, false, false),
                        () -> {
                            untransferredReleases.incrementAndGet();
                            writeResource.releaseSilently();
                        });
                return openCancellations::incrementAndGet;
            }

            if (isDefaultReadOpen(options)) {
                readOpenCount.incrementAndGet();
                SnapshotReadableResource resource =
                        new SnapshotReadableResource(contentSnapshot());
                completion.succeeded(
                        resource,
                        new ProtosFileFlow.Capabilities(
                                true, false, false, false, false, false),
                        resource::releaseSilently);
                return () -> {};
            }

            completion.failed();
            return () -> {};
        }

        private boolean awaitCommittedOpenCancellation() throws InterruptedException {
            return committedOpenCancellation.await(5, TimeUnit.SECONDS);
        }

        private void completeCommittedOpen() {
            if (!committedOpenCompleted.compareAndSet(false, true)) {
                throw new IllegalStateException("committed pending open already completed");
            }
            ProtosStandardFilesystemProtocol.OpenCompletion completion =
                    committedOpenCompletion.get();
            if (completion == null) {
                throw new IllegalStateException("committed pending open has not started");
            }
            completion.succeeded(
                    writeResource,
                    new ProtosFileFlow.Capabilities(
                            false, true, false, false, false, false),
                    () -> {
                        untransferredReleases.incrementAndGet();
                        writeResource.releaseSilently();
                    });
        }

        private void completeCommittedOpenIfPending() {
            if (committedOpenCompletion.get() != null
                    && committedOpenCompleted.compareAndSet(false, true)) {
                committedOpenCompletion.get()
                        .succeeded(
                                writeResource,
                                new ProtosFileFlow.Capabilities(
                                        false, true, false, false, false, false),
                                () -> {
                                    untransferredReleases.incrementAndGet();
                                    writeResource.releaseSilently();
                                });
            }
        }

        private static boolean isWriteAllBytesOpen(ProtosFilesystemOpenOptions options) {
            return !options.readAccess()
                    && options.writeAccess()
                    && options.creation() == ProtosFilesystemOpenOptions.Creation.CREATE
                    && options.truncateInitialContent();
        }

        private static boolean isDefaultReadOpen(ProtosFilesystemOpenOptions options) {
            return options.readAccess()
                    && !options.writeAccess()
                    && options.creation() == ProtosFilesystemOpenOptions.Creation.EXISTING
                    && !options.truncateInitialContent();
        }

        private synchronized void replaceContent(byte[] bytes) {
            content.clear();
            for (byte value : bytes) {
                content.add(value);
            }
        }

        private synchronized void truncateContent() {
            content.clear();
        }

        private synchronized void contribute(long position, byte[] bytes, int length) {
            int start = Math.toIntExact(position);
            while (content.size() < start) {
                content.add((byte) 0);
            }
            for (int index = 0; index < length; index++) {
                int target = start + index;
                if (target < content.size()) {
                    content.set(target, bytes[index]);
                } else {
                    content.add(bytes[index]);
                }
            }
        }

        private synchronized byte[] contentSnapshot() {
            byte[] result = new byte[content.size()];
            for (int index = 0; index < content.size(); index++) {
                result[index] = content.get(index);
            }
            return result;
        }

        private AtomicReference<ProtosFilesystemOpenOptions> writeOptions() {
            return writeOptions;
        }

        private int writeOpenCount() {
            return writeOpenCount.get();
        }

        private int untransferredReleases() {
            return untransferredReleases.get();
        }
    }

    private static final class ControlledWritableResource
            implements ProtosFileFlow.WritableResource {
        private final WriteMode mode;
        private final int failurePrefix;
        private final ProtosFutureValue gate;
        private final ProtosActivation activation;
        private final AtomicInteger writeStarts = new AtomicInteger();
        private final AtomicInteger writeCancellations = new AtomicInteger();
        private final AtomicInteger closeStarts = new AtomicInteger();
        private final AtomicInteger maxWriteLength = new AtomicInteger();
        private ControlledWriteBackend contentOwner;

        private ControlledWritableResource(
                WriteMode mode,
                int failurePrefix,
                ProtosFutureValue gate,
                ProtosActivation activation) {
            this.mode = mode;
            this.failurePrefix = failurePrefix;
            this.gate = gate;
            this.activation = activation;
        }

        private void attachContent(ControlledWriteBackend owner) {
            this.contentOwner = owner;
        }

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position,
                byte[] bytes,
                ProtosFileFlow.WriteCompletion completion) {
            writeStarts.incrementAndGet();
            maxWriteLength.accumulateAndGet(bytes.length, Math::max);

            if (mode == WriteMode.PENDING_UNCOMMITTED_WRITE) {
                gate.resolve(ProtosNullValue.INSTANCE, activation);
                return writeCancellations::incrementAndGet;
            }

            if (!completion.commitFirstContribution()) {
                return writeCancellations::incrementAndGet;
            }

            if (mode == WriteMode.FAIL_PREFIX) {
                int contributed = Math.min(failurePrefix, bytes.length);
                contentOwner.contribute(position, bytes, contributed);
                completion.failed(contributed);
                return () -> {};
            }

            contentOwner.contribute(position, bytes, bytes.length);
            completion.succeeded();
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            closeStarts.incrementAndGet();
            if (mode == WriteMode.CLOSE_FAILURE) {
                completion.failed();
            } else {
                completion.succeeded();
            }
        }

        private void releaseSilently() {
            // The controlled backend has no native resource beyond this object.
        }

        private int writeStarts() {
            return writeStarts.get();
        }

        private int writeCancellations() {
            return writeCancellations.get();
        }

        private int closeStarts() {
            return closeStarts.get();
        }

        private int maxWriteLength() {
            return maxWriteLength.get();
        }
    }

    private static final class SnapshotReadableResource
            implements ProtosFileFlow.ReadableResource {
        private final byte[] content;

        private SnapshotReadableResource(byte[] content) {
            this.content = content.clone();
        }

        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position,
                int maxBytes,
                ProtosFileFlow.ReadCompletion completion) {
            int start = Math.toIntExact(position);
            if (start >= content.length) {
                completion.eof();
                return () -> {};
            }
            int end = Math.min(content.length, start + maxBytes);
            completion.data(Arrays.copyOfRange(content, start, end));
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }

        private void releaseSilently() {
            // Immutable in-memory fixture; nothing native to release.
        }
    }


    private record PendingOpenFixture(
            ProtosActivation activation,
            ProtosObjectValue control,
            PendingOpenBackend backend,
            LateReadableResource resource) {}

    private static final class PendingOpenBackend
            implements ProtosStandardFilesystemProtocol.Backend {
        private final LateReadableResource resource;
        private final boolean strictReads;
        private final boolean committed;
        private final ProtosFutureValue gate;
        private final ProtosActivation activation;
        private final AtomicInteger openCount = new AtomicInteger();
        private final AtomicInteger namespaceMutations = new AtomicInteger();
        private final AtomicInteger openCancellations = new AtomicInteger();
        private final AtomicInteger untransferredReleases = new AtomicInteger();
        private final AtomicReference<ProtosFilesystemOpenOptions> options =
                new AtomicReference<>();
        private final AtomicReference<ProtosStandardFilesystemProtocol.OpenCompletion> completion =
                new AtomicReference<>();
        private final CountDownLatch openCancellation = new CountDownLatch(1);
        private final AtomicBoolean lateCompleted = new AtomicBoolean();

        private PendingOpenBackend(
                LateReadableResource resource,
                ProtosFutureValue gate,
                ProtosActivation activation,
                boolean strictReads,
                boolean committed) {
            this.strictReads = strictReads;
            this.committed = committed;
            this.resource = resource;
            this.gate = gate;
            this.activation = activation;
        }

        @Override
        public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
            return strictReads
                    ? ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS
                    : ProtosStandardFilesystemProtocol.LibrarySupport.NONE;
        }

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions capturedOptions,
                ProtosStandardFilesystemProtocol.OpenCompletion openCompletion) {
            openCount.incrementAndGet();
            if (!options.compareAndSet(null, capturedOptions)
                    || !completion.compareAndSet(null, openCompletion)) {
                throw new IllegalStateException("LIB004-A3 expected exactly one pending open");
            }
            if (committed && !openCompletion.commitPortableEffect()) {
                throw new AssertionError("controlled acquisition did not commit");
            }
            gate.resolve(ProtosNullValue.INSTANCE, activation);
            return () -> {
                openCancellations.incrementAndGet();
                openCancellation.countDown();
            };
        }

        private boolean awaitOpenCancellation() throws InterruptedException {
            return openCancellation.await(5, TimeUnit.SECONDS);
        }

        private void succeedLate() {
            if (!lateCompleted.compareAndSet(false, true)) {
                throw new IllegalStateException("pending open already completed");
            }
            ProtosStandardFilesystemProtocol.OpenCompletion openCompletion = completion.get();
            if (openCompletion == null) {
                throw new IllegalStateException("pending open has not started");
            }
            openCompletion.succeeded(
                    resource,
                    new ProtosFileFlow.Capabilities(
                            true, false, false, false, false, false),
                    untransferredReleases::incrementAndGet);
        }

        private void succeedLateIfPending() {
            if (completion.get() != null && lateCompleted.compareAndSet(false, true)) {
                completion.get()
                        .succeeded(
                                resource,
                                new ProtosFileFlow.Capabilities(
                                        true, false, false, false, false, false),
                                untransferredReleases::incrementAndGet);
            }
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation replace(
                ProtosPathComponents source, ProtosPathComponents target,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation remove(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFilesystemNamespaceMutationFlow.Cancellation createDirectory(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.DirectoryCreationCompletion completion) {
            namespaceMutations.incrementAndGet();
            completion.failed();
            return () -> {};
        }

        private AtomicReference<ProtosFilesystemOpenOptions> options() {
            return options;
        }

        private int openCount() {
            return openCount.get();
        }

        private int openCancellations() {
            return openCancellations.get();
        }

        private int untransferredReleases() {
            return untransferredReleases.get();
        }
    }

    private static final class LateReadableResource
            implements ProtosFileFlow.ReadableResource {
        private final AtomicInteger readStarts = new AtomicInteger();
        private final AtomicInteger closeStarts = new AtomicInteger();

        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position,
                int maxBytes,
                ProtosFileFlow.ReadCompletion completion) {
            readStarts.incrementAndGet();
            completion.eof();
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            closeStarts.incrementAndGet();
            completion.succeeded();
        }

        private int readStarts() {
            return readStarts.get();
        }

        private int closeStarts() {
            return closeStarts.get();
        }
    }

    private record Fixture(
            ProtosActivation activation,
            ProtosNioReadOnlyTreeFilesystemBackend backend)
            implements AutoCloseable {
        @Override
        public void close() throws IOException {
            backend.close();
        }
    }
}
