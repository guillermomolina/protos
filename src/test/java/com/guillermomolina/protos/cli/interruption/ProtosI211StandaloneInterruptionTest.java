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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.execution.ProtosExecutionOutcome;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Host-only state tests never install a signal handler in the JUnit process. */
final class ProtosI211StandaloneInterruptionTest {
    private static final Class<?> POLICY;
    static {
        try {
            POLICY = Class.forName(ProtosCli.class.getName() + "$StandaloneInterruption");
        } catch (ClassNotFoundException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    static Object policy() throws Exception {
        var constructor = POLICY.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    static Object call(Object policy, String name, Object... args) {
        try {
            Method method = POLICY.getDeclaredMethod(name,
                    args.length == 0 ? new Class<?>[0]
                            : new Class<?>[] {args[0] instanceof Integer ? int.class : ProtosTask.class});
            method.setAccessible(true);
            return method.invoke(policy, args);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            if (failure.getCause() instanceof Error error) throw error;
            throw new AssertionError(failure.getCause());
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    /** Makes the later restoration of the SIGINT handler fail; other signals are unaffected. */
    @SuppressWarnings("unchecked")
    private static void loseInterruptHandler(Object policy) {
        try {
            var previous = POLICY.getDeclaredField("previousHandlers");
            previous.setAccessible(true);
            ((java.util.Map<sun.misc.Signal, sun.misc.SignalHandler>) previous.get(policy))
                    .replace(new sun.misc.Signal("INT"), null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    record ExecutableResult(int code, String stdout, String stderr) {}

    static ExecutableResult executable(Path directory, String... arguments) throws Exception {
        return executable(directory, java.util.List.of(), arguments);
    }

    static ExecutableResult executable(
            Path directory, java.util.List<String> jvmOptions, String... arguments) throws Exception {
        return execute(directory, command(jvmOptions, arguments));
    }

    static java.util.List<String> command(java.util.List<String> jvmOptions, String... arguments) {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin/java").toString());
        command.add("--enable-native-access=ALL-UNNAMED");
        command.add("--sun-misc-unsafe-memory-access=allow");
        command.addAll(jvmOptions);
        command.add("-cp");
        command.add(java.util.Arrays.stream(System.getProperty("surefire.test.class.path",
                        System.getProperty("java.class.path")).split(java.io.File.pathSeparator))
                .map(path -> Path.of(path).toAbsolutePath().toString())
                .collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator)));
        command.add(ProtosCli.class.getName());
        command.addAll(java.util.List.of(arguments));
        return command;
    }

    static ExecutableResult execute(Path directory, java.util.List<String> command) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path output = java.nio.file.Files.createTempFile("protos-executable-", ".out");
        Path error = java.nio.file.Files.createTempFile("protos-executable-", ".err");
        ProcessBuilder builder = new ProcessBuilder(command).directory(
                (directory == null ? root : directory).toFile())
                .redirectOutput(output.toFile()).redirectError(error.toFile());
        builder.environment().put("PROTOS_HOME", root.toString());
        Process child = builder.start();
        try {
            assertTrue(child.waitFor(180, TimeUnit.SECONDS), "executable probe timed out");
            return new ExecutableResult(child.exitValue(), java.nio.file.Files.readString(output),
                    java.nio.file.Files.readString(error));
        } finally {
            if (child.isAlive()) { child.destroyForcibly(); child.waitFor(5, TimeUnit.SECONDS); }
            java.nio.file.Files.deleteIfExists(output);
            java.nio.file.Files.deleteIfExists(error);
        }
    }

    private static int status(Object policy, ProtosExecutionOutcome outcome,
            ByteArrayOutputStream diagnostics) throws Exception {
        Method method = ProtosCli.class.getDeclaredMethod("standaloneOutcomeExitCode",
                ProtosExecutionOutcome.class, POLICY, PrintStream.class);
        method.setAccessible(true);
        return (int) method.invoke(new ProtosCli(), outcome, policy, new PrintStream(diagnostics));
    }

    @Test
    void earlyRequestUsesExactTaskFirstExecutionAndRepeatedRequestsAreIdempotent() throws Exception {
        Object policy = policy();
        call(policy, "request", 130);
        call(policy, "request", 130);
        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        ProtosTask root = domain.runFreshRootTaskDirectly(
                task -> fail("ordinary first instruction must not run"),
                task -> call(policy, "associate", task));
        assertSame(root, call(policy, "target"));
        assertEquals(ProtosTask.State.CANCELLED, root.state());
        assertEquals(130, status(policy, ProtosExecutionOutcome.cancelled(), new ByteArrayOutputStream()));
        assertEquals(0, domain.liveTaskCount());
        call(policy, "seal");
        call(policy, "close");
        assertNull(call(policy, "target"));
    }

    @Test
    void requestDuringAssociationCannotBeLost() throws Exception {
        Object policy = policy();
        CountDownLatch beforeAssociation = new CountDownLatch(1);
        CountDownLatch requested = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread sender = new Thread(() -> {
            try {
                assertTrue(beforeAssociation.await(5, TimeUnit.SECONDS));
                call(policy, "request", 130);
            } catch (Throwable problem) {
                failure.set(problem);
            } finally {
                requested.countDown();
            }
        });
        sender.start();
        try {
            ProtosTask root = new ProtosActorExecutionDomain().runFreshRootTaskDirectly(
                    task -> fail("pre-start cancellation was lost"), task -> {
                        beforeAssociation.countDown();
                        try {
                            assertTrue(requested.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException problem) {
                            throw new AssertionError(problem);
                        }
                        call(policy, "associate", task);
                    });
            assertEquals(ProtosTask.State.CANCELLED, root.state());
        } finally {
            beforeAssociation.countDown();
            sender.join(5000);
        }
        assertFalse(sender.isAlive());
        assertNull(failure.get());
    }

    @Test
    void requestAcceptedBeforeDirectAssociationReturnsPreventsOrdinaryFirstExecution() throws Exception {
        Object policy = policy();
        CountDownLatch associated = new CountDownLatch(1);
        CountDownLatch requested = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread sender = new Thread(() -> {
            try {
                assertTrue(associated.await(5, TimeUnit.SECONDS));
                call(policy, "request", 130);
            } catch (Throwable problem) { failure.set(problem); }
            finally { requested.countDown(); }
        });
        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        sender.start();
        try {
            ProtosTask task = domain.runFreshRootTaskDirectly(
                    current -> fail("ordinary first execution must not occur"), current -> {
                        call(policy, "associate", current);
                        associated.countDown();
                        try { assertTrue(requested.await(5, TimeUnit.SECONDS)); }
                        catch (InterruptedException problem) { throw new AssertionError(problem); }
                        assertSame(current, call(policy, "target"));
                        assertTrue(current.cancellationRequested());
                        assertEquals(0, domain.liveTaskCount());
                    });
            assertEquals(ProtosTask.State.CANCELLED, task.state());
            assertEquals(0, domain.liveTaskCount());
            assertFalse(domain.dispatchOne());
        } finally {
            associated.countDown();
            requested.countDown();
            sender.join(5000);
        }
        assertFalse(sender.isAlive());
        assertNull(failure.get());
    }

    @Test
    void concurrentAssociationAndFirstRequestDeliverCancellationRegardlessOfOrdering() throws Exception {
        Object policy = policy();
        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        ProtosTask task = domain.createTask(null, current -> fail("lost concurrent cancellation"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        java.util.List<Runnable> actions = java.util.List.of(
                () -> call(policy, "associate", task), () -> call(policy, "request", 130));
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        for (Runnable action : actions) {
            Thread thread = new Thread(() -> {
                ready.countDown();
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    action.run();
                } catch (Throwable problem) {
                    failure.compareAndSet(null, problem);
                }
            });
            threads.add(thread);
            thread.start();
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            for (Thread thread : threads) thread.join(5000);
        }
        for (Thread thread : threads) assertFalse(thread.isAlive());
        assertNull(failure.get());
        assertSame(task, call(policy, "target"));
        assertTrue(task.cancellationRequested());
        assertTrue(domain.dispatchOne());
        assertEquals(ProtosTask.State.CANCELLED, task.state());
        assertEquals(0, domain.liveTaskCount());
    }

    @Test
    void selectedEntryDoesNotCancelAnotherPolyglotContext() throws Exception {
        var prelude = new com.guillermomolina.protos.execution.ProtosCoreBootstrap().bootstrap(
                Path.of("protos/lib/core"),
                new com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver(Path.of("protos/lib")));
        Object policy = policy();
        call(policy, "request", 130);
        try (var first = com.guillermomolina.protos.execution.ProtosPolyglotExecutionContext.open(
                        java.io.InputStream.nullInputStream(), java.io.OutputStream.nullOutputStream(),
                        java.io.OutputStream.nullOutputStream());
                var other = com.guillermomolina.protos.execution.ProtosPolyglotExecutionContext.open(
                        java.io.InputStream.nullInputStream(), java.io.OutputStream.nullOutputStream(),
                        java.io.OutputStream.nullOutputStream())) {
            var source = com.oracle.truffle.api.source.Source.newBuilder(
                    com.guillermomolina.protos.execution.ProtosLanguage.ID,
                    "42", "independent-context.protos")
                    .mimeType(com.guillermomolina.protos.execution.ProtosLanguage.MIME_TYPE).build();
            assertEquals(ProtosExecutionOutcome.State.CANCELLED,
                    first.execute(source, prelude.newModuleActivation(),
                            task -> call(policy, "associate", task)).state());
            var unaffected = other.execute(source, prelude.newModuleActivation());
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, unaffected.state());
            assertEquals("42", com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                    .integerDecimalText(unaffected.value()));
        }
    }

    @Test
    void suspendedConsumerWakesWithoutCancellingProducerOrAnotherDomain() throws Exception {
        Object policy = policy();
        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
        ProtosTask.WaitDependency dependency = new ProtosTask.WaitDependency() {};
        ProtosTask producer = domain.createTask(null, task -> task.complete("producer"));
        ProtosTask unrelated = new ProtosActorExecutionDomain().createTask(null, task -> task.complete(7L));
        ProtosTask consumer = domain.runFreshRootTaskDirectly(task -> {
            assertTrue(task.beginSuspensionCapture(dependency));
            assertTrue(task.publishSuspensionContinuation(dependency, resumed -> {
                assertTrue(resumed.observeCancellation());
            }));
        }, task -> call(policy, "associate", task));
        assertEquals(ProtosTask.State.SUSPENDED, consumer.state());
        call(policy, "request", 130);
        call(policy, "request", 130);
        assertEquals(ProtosTask.State.RUNNABLE, consumer.state());
        domain.dispatchUntilTerminal(consumer, () -> false);
        assertEquals(ProtosTask.State.CANCELLED, consumer.state());
        assertEquals(ProtosTask.State.COMPLETED, producer.state());
        assertEquals("producer", producer.result().orElseThrow());
        assertEquals(ProtosTask.State.RUNNABLE, unrelated.state());
        assertTrue(unrelated.owner().dispatchOne());
        assertEquals(ProtosTask.State.COMPLETED, unrelated.state());
    }

    @Test
    void terminalRaceAffectsOnlyLauncherStatusAndSealingRejectsLaterRequests() throws Exception {
        Object policy = policy();
        ProtosTask completed = new ProtosActorExecutionDomain().runFreshRootTaskDirectly(
                task -> task.complete(42L), task -> call(policy, "associate", task));
        call(policy, "request", 130);
        call(policy, "seal");
        assertEquals(ProtosTask.State.COMPLETED, completed.state());
        assertEquals(42L, completed.result().orElseThrow());
        assertEquals(130, status(policy, ProtosExecutionOutcome.completed(42L), new ByteArrayOutputStream()));
        ProtosTask other = new ProtosActorExecutionDomain().runFreshRootTaskDirectly(task -> task.complete(7L));
        assertThrows(IllegalStateException.class, () -> call(policy, "associate", other));
        Object sealed = policy();
        call(sealed, "seal");
        call(sealed, "request", 130);
        assertEquals(0, call(sealed, "requestedExitCode"));
        assertEquals(0, status(sealed, ProtosExecutionOutcome.completed(7L), new ByteArrayOutputStream()));
        assertEquals(1, status(sealed, ProtosExecutionOutcome.cancelled(), new ByteArrayOutputStream()));
    }

    @Test
    void guestFailureAlwaysPrevailsAndRetainsItsDiagnostic() throws Exception {
        Object policy = policy();
        call(policy, "request", 130);
        ProtosObjectValue error = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        assertEquals(1, status(policy, ProtosExecutionOutcome.failed(error), diagnostics));
        assertTrue(diagnostics.toString().startsWith("Error:"));
    }

    /** I223: the child interrupts its parent, which is waiting for it with a status selected. */
    @Test
    void acceptedInterruptionPrevailsOverTheSelectedExitCode() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                java.nio.file.Files.isExecutable(Path.of("/bin/sh")), "/bin/sh is required");
        for (String signal : java.util.List.of("INT", "TERM")) {
            ExecutableResult result = executable(null, "--cooperative-interrupt", "-e", """
                process.setExitCode(5)
                child: execution.start("/bin/sh", ["-c", "kill -%s $PPID; /bin/sleep 20"], Map(), null).value()
                child.wait().value()
                """.formatted(signal));
            assertEquals(signal.equals("INT") ? 130 : 143, result.code(), result.stderr());
        }
    }

    @Test
    void repeatedRequestsCannotPierceSuspendingEnsureAndStructuredChildDrain() throws Exception {
        var prelude = new com.guillermomolina.protos.execution.ProtosCoreBootstrap().bootstrap(
                Path.of("protos/lib/core"),
                new com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver(Path.of("protos/lib")));
        var activation = prelude.newModuleActivation();
        var body = new com.guillermomolina.protos.runtime.ProtosFutureValue(
                prelude.futurePrototype(), activation.executionDomain());
        var cleanup = new com.guillermomolina.protos.runtime.ProtosFutureValue(
                prelude.futurePrototype(), activation.executionDomain());
        activation.context().createLocalSlot("bodyGate", body);
        activation.context().createLocalSlot("cleanupGate", cleanup);
        Object policy = policy();
        var future = (com.guillermomolina.protos.runtime.ProtosFutureValue)
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate("""
                    cleanupDone: false
                    childDone: false
                    root: (() => {
                        child: (() => {
                            (() => bodyGate.value()).ensure(() => { childDone = true })
                        }).future()
                        (() => bodyGate.value()).ensure(() => {
                            cleanupGate.value()
                            cleanupDone = true
                        })
                    }).future()
                    root
                    """, activation);
        ProtosTask root = future.producerTask().orElseThrow();
        call(policy, "associate", root);
        var domain = activation.executionDomain();
        com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
        assertEquals(2, body.waiterCountForTesting());
        call(policy, "request", 130);
        com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
        assertEquals(1, cleanup.waiterCountForTesting());
        call(policy, "request", 130);
        com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
        assertTrue(future.isPending());
        assertEquals(com.guillermomolina.protos.runtime.ProtosFutureValue.State.PENDING, body.state());
        assertEquals(false, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate("cleanupDone", activation));
        cleanup.resolve(com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE, activation);
        com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
        assertEquals(ProtosTask.State.CANCELLED, root.state());
        assertEquals(true, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate("cleanupDone && childDone", activation));
        assertTrue(body.isPending(), "consumer cancellation must leave the independent producer pending");
        assertEquals(0, body.waiterCountForTesting());
        assertEquals(0, domain.liveTaskCount());
    }

    @Test
    void requestDuringRunningGuestCalculationDoesNotPreemptItsDirectSegment() throws Exception {
        var prelude = new com.guillermomolina.protos.execution.ProtosCoreBootstrap().bootstrap(
                Path.of("protos/lib/core"),
                new com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver(Path.of("protos/lib")));
        var activation = prelude.newModuleActivation();
        Object policy = policy();
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch accepted = new CountDownLatch(1);
        AtomicReference<Throwable> senderFailure = new AtomicReference<>();
        activation.context().createLocalSlot("probe",
                com.guillermomolina.protos.runtime.ProtosClosureValue.externalClosure((current, args) -> {
                    assertEquals(ProtosTask.State.RUNNING, ((ProtosTask) call(policy, "target")).state());
                    running.countDown();
                    try { assertTrue(accepted.await(5, TimeUnit.SECONDS)); }
                    catch (InterruptedException failure) { throw new AssertionError(failure); }
                    return com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE;
                }));
        Thread sender = new Thread(() -> {
            try {
                assertTrue(running.await(5, TimeUnit.SECONDS));
                call(policy, "request", 130);
            } catch (Throwable failure) { senderFailure.set(failure); }
            finally { accepted.countDown(); }
        });
        sender.start();
        try (var context = com.guillermomolina.protos.execution.ProtosPolyglotExecutionContext.open(
                java.io.InputStream.nullInputStream(), java.io.OutputStream.nullOutputStream(),
                java.io.OutputStream.nullOutputStream())) {
            var source = com.oracle.truffle.api.source.Source.newBuilder(
                    com.guillermomolina.protos.execution.ProtosLanguage.ID,
                    "probe()\ncount: 0\nwhile(count < 10000) { count = count + 1 }\ncount", "cpu-witness").build();
            var outcome = context.execute(source, activation, task -> call(policy, "associate", task));
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
            assertEquals("10000", com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                    .integerDecimalText(outcome.value()));
            assertEquals(130, call(policy, "requestedExitCode"));
            assertEquals(ProtosTask.State.COMPLETED, ((ProtosTask) call(policy, "target")).state());
        } finally {
            running.countDown();
            accepted.countDown();
            sender.join(5000);
        }
        assertFalse(sender.isAlive());
        assertNull(senderFailure.get());
    }

    @Test
    void firstRequestDuringNormalCleanupIsDistinctFromShieldedCancellationCleanup() throws Exception {
        var prelude = new com.guillermomolina.protos.execution.ProtosCoreBootstrap().bootstrap(
                Path.of("protos/lib/core"),
                new com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver(Path.of("protos/lib")));
        var activation = prelude.newModuleActivation();
        var gate = new com.guillermomolina.protos.runtime.ProtosFutureValue(
                prelude.futurePrototype(), activation.executionDomain());
        activation.context().createLocalSlot("gate", gate);
        var future = (com.guillermomolina.protos.runtime.ProtosFutureValue)
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate("""
                    normalCleanupFinished: false
                    outerCleanupFinished: false
                    root: (() => {
                        (() => {
                            (() => 42).ensure(() => { gate.value(); normalCleanupFinished = true })
                        }).ensure(() => { outerCleanupFinished = true })
                    }).future()
                    root
                    """, activation);
        Object policy = policy();
        ProtosTask task = future.producerTask().orElseThrow();
        call(policy, "associate", task);
        var domain = activation.executionDomain();
        try {
            com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
            assertEquals(ProtosTask.State.SUSPENDED, task.state());
            assertEquals(ProtosTask.CancellationPhase.NONE, task.cancellationPhase());
            assertEquals(1, gate.waiterCountForTesting());
            call(policy, "request", 130);
            com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
            assertEquals(ProtosTask.State.CANCELLED, task.state());
            assertEquals(false, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate(
                    "normalCleanupFinished", activation));
            assertEquals(true, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.evaluate(
                    "outerCleanupFinished", activation));
            assertTrue(gate.isPending());
            assertEquals(0, gate.waiterCountForTesting());
        } finally {
            gate.resolve(com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE, activation);
            task.requestCancellation();
            com.guillermomolina.protos.execution.ProtosTestExecutionSupport.dispatchUntilIdle(domain);
        }
        assertEquals(0, domain.liveTaskCount());
    }

    @Test
    void actualSelectedLauncherFailureAndRestorationExtentsRunInAnIsolatedChild() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"));
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-Xss" + ProtosCli.GUEST_CALL_STACK_SIZE_BYTES,
                "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                getClass().getName(), "launcher-probes").redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(180, TimeUnit.SECONDS), "launcher failure probes timed out");
            String output = new String(child.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(0, child.exitValue(), output);
            assertTrue(output.contains("LAUNCHER-FAILURE-PROBES-PASS"), output);
        } finally {
            if (child.isAlive()) { child.destroyForcibly(); child.waitFor(5, TimeUnit.SECONDS); }
        }
    }

    private static void launcherFailureProbes() throws Exception {
        sun.misc.Signal signal = new sun.misc.Signal("INT");
        sun.misc.SignalHandler sentinel = ignored -> {};
        sun.misc.SignalHandler original = sun.misc.Signal.handle(signal, sentinel);
        try {
            for (String mode : java.util.List.of("completed", "cancelled", "failed")) {
                Object policy = policy();
                AtomicReference<ProtosTask> target = new AtomicReference<>();
                java.util.concurrent.atomic.AtomicBoolean observed = new java.util.concurrent.atomic.AtomicBoolean();
                PrintStream output = new PrintStream(new java.io.OutputStream() {
                    @Override public void write(int value) {
                        if (observed.compareAndSet(false, true)) {
                            target.set((ProtosTask) call(policy, "target"));
                            loseInterruptHandler(policy);
                            if (mode.equals("cancelled")) call(policy, "request", 130);
                        }
                    }
                });
                String body = switch (mode) {
                    case "failed" -> "print(\"probe\")\nError { message: \"original guest failure\" }.signal()";
                    case "cancelled" -> "print(\"probe\")\n(() => null).future().value()";
                    default -> "print(\"probe\")\n42";
                };
                var source = com.oracle.truffle.api.source.Source.newBuilder(
                        com.guillermomolina.protos.execution.ProtosLanguage.ID, body, "launcher-" + mode).build();
                ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
                Method eval = ProtosCli.class.getDeclaredMethod("evalOneShot",
                        com.oracle.truffle.api.source.Source.class, java.util.List.class,
                        java.io.InputStream.class, PrintStream.class, PrintStream.class, POLICY);
                eval.setAccessible(true);
                try {
                    assertEquals(70, eval.invoke(new ProtosCli(), source, java.util.List.of(),
                            java.io.InputStream.nullInputStream(), output, new PrintStream(diagnostics), policy));
                    String text = diagnostics.toString();
                    assertTrue(text.contains("cannot restore standalone SIGINT handler"), text);
                    assertNotNull(target.get());
                    assertNull(call(policy, "target"));
                    if (mode.equals("completed")) assertEquals(ProtosTask.State.COMPLETED, target.get().state());
                    if (mode.equals("cancelled")) assertEquals(ProtosTask.State.CANCELLED, target.get().state());
                    if (mode.equals("failed")) {
                        assertEquals(ProtosTask.State.FAILED, target.get().state());
                        assertInstanceOf(ProtosObjectValue.class, target.get().failure().orElseThrow());
                        assertTrue(text.contains("original guest failure"), text);
                        assertEquals(1, text.split("Error: ", -1).length - 1, text);
                    }

                } finally { sun.misc.Signal.handle(signal, sentinel); }
            }
            retainedUnexpectedFailureProbe(false);
            retainedUnexpectedFailureProbe(true);
            guestAndProvisioningProbes();
            // A primary host setup failure and a suppressed restore failure share the real
            // workspace launcher's resource extent, rather than a direct exit-helper invocation.
            Object policy = policy();
            call(policy, "install");
            loseInterruptHandler(policy);
            IllegalStateException primary = new IllegalStateException("primary setup failure");
            ProtosCli cli = new ProtosCli(ignored -> { throw primary; });
            Method workspace = ProtosCli.class.getDeclaredMethod("runWorkspaceApplication", Path.class,
                    String.class, java.util.List.class, java.io.InputStream.class, PrintStream.class,
                    PrintStream.class, String.class,
                    com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.FilesystemGrant.class, POLICY);
            workspace.setAccessible(true);
            ByteArrayOutputStream diagnostic = new ByteArrayOutputStream();
            assertEquals(70, workspace.invoke(cli, Path.of("."), "Main", java.util.List.of(),
                    java.io.InputStream.nullInputStream(), System.out, new PrintStream(diagnostic), null,
                    com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.FilesystemGrant.NONE, policy));
            assertEquals(1, primary.getSuppressed().length);
            assertTrue(diagnostic.toString().contains("primary setup failure"));
            assertTrue(diagnostic.toString().contains("Suppressed:"));
            assuranceDoesNotSelectInterruption();
            System.out.println("LAUNCHER-FAILURE-PROBES-PASS");
        } finally { sun.misc.Signal.handle(signal, original); }
    }

    private static void assuranceDoesNotSelectInterruption() throws Exception {
        Path directory = java.nio.file.Files.createTempDirectory("protos-assured-signal-");
        CountDownLatch received = new CountDownLatch(1);
        sun.misc.Signal signal = new sun.misc.Signal("INT");
        sun.misc.SignalHandler previous = sun.misc.Signal.handle(signal, ignored -> received.countDown());
        try {
            java.util.concurrent.atomic.AtomicBoolean sent = new java.util.concurrent.atomic.AtomicBoolean();
            PrintStream output = new PrintStream(new java.io.OutputStream() {
                @Override public void write(int value) {
                    if (sent.compareAndSet(false, true)) {
                        sun.misc.Signal.raise(signal);
                        try { assertTrue(received.await(5, TimeUnit.SECONDS)); }
                        catch (InterruptedException failure) { throw new AssertionError(failure); }
                    }
                }
            });
            ProtosCli cli = new ProtosCli();
            ByteArrayOutputStream diagnostic = new ByteArrayOutputStream();
            int code = cli.run(new String[] {"--allow-filesystem=" + directory,
                    "--filesystem-mode=reinforced", "--assure-filesystem-ordinary-access-profile",
                    "-e", "if(context.hasSlot(\"entropy\")) { Error().signal() }; print(\"assured\")"},
                    java.io.InputStream.nullInputStream(), output, new PrintStream(diagnostic));
            assertEquals(0, code, diagnostic.toString());
            assertEquals(0, received.getCount(), "the pre-existing handler must receive SIGINT");
            var grantField = ProtosCli.class.getDeclaredField("filesystemGrant");
            grantField.setAccessible(true);
            var grant = (com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.FilesystemGrant)
                    grantField.get(cli);
            assertTrue(grant.ordinaryAccessProfileAssured());
            assertFalse(grant.portable());
            assertEquals(directory.toAbsolutePath(), grant.authorizedRoot());
            // Executable selection is exercised only in this isolated child.
            ProtosCli selected = new ProtosCli();
            var executable = ProtosCli.class.getDeclaredField("executableEntry");
            executable.setAccessible(true);
            executable.setBoolean(selected, true);
            diagnostic.reset();
            assertEquals(0, selected.run(new String[] {"--cooperative-interrupt",
                    "--allow-filesystem=" + directory, "--filesystem-mode=reinforced",
                    "-e", "if(context.hasSlot(\"entropy\")) { Error().signal() }; null"},
                    java.io.InputStream.nullInputStream(), new PrintStream(new ByteArrayOutputStream()),
                    new PrintStream(diagnostic)), diagnostic.toString());
            var unassured = (com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.FilesystemGrant)
                    grantField.get(selected);
            assertFalse(unassured.ordinaryAccessProfileAssured());
            assertFalse(unassured.portable());
        } finally {
            sun.misc.Signal.handle(signal, previous);
            java.nio.file.Files.deleteIfExists(directory);
        }
    }

    private static void retainedUnexpectedFailureProbe(boolean canonical) throws Exception {
        ProtosCli cli = new ProtosCli();
        Method sessionMethod = ProtosCli.class.getDeclaredMethod(
                "session", java.util.List.class, java.io.InputStream.class,
                PrintStream.class, PrintStream.class);
        sessionMethod.setAccessible(true);
        Object session = sessionMethod.invoke(
                cli,
                java.util.List.of(),
                java.io.InputStream.nullInputStream(),
                new PrintStream(java.io.OutputStream.nullOutputStream()),
                new PrintStream(java.io.OutputStream.nullOutputStream()));
        var activationMethod = session.getClass().getDeclaredMethod("activation");
        activationMethod.setAccessible(true);
        var activation = (com.guillermomolina.protos.runtime.ProtosActivation) activationMethod.invoke(session);
        Object policy = policy();
        IllegalStateException original = new IllegalStateException("exact unexpected Task failure");
        activation.context().createLocalSlot("explode",
                com.guillermomolina.protos.runtime.ProtosClosureValue.externalClosure((current, args) -> { throw original; }));
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        Path file = java.nio.file.Files.createTempFile("protos-canonical-failure-", ".protos");
        try (AutoCloseable ignoredPolicy = (AutoCloseable) policy;
                AutoCloseable ignoredSession = (AutoCloseable) session) {
            Object code;
            if (canonical) {
                java.nio.file.Files.writeString(file, "explode()");
                try (var resolver = new com.guillermomolina.protos.execution.ProtosDirectFileModuleResolver(
                        file, "explode()", new com.guillermomolina.protos.execution.ProtosStandardLibraryModuleResolver(
                                Path.of("protos/lib")))) {
                    Method eval = ProtosCli.class.getDeclaredMethod("evalCanonicalDirectFile",
                            com.guillermomolina.protos.execution.ProtosDirectFileModuleResolver.class,
                            session.getClass(), PrintStream.class, POLICY);
                    eval.setAccessible(true);
                    code = eval.invoke(cli, resolver, session, new PrintStream(diagnostics), policy);
                }
            } else {
                var source = com.oracle.truffle.api.source.Source.newBuilder(
                        com.guillermomolina.protos.execution.ProtosLanguage.ID, "explode()", "unexpected-host").build();
                Method eval = ProtosCli.class.getDeclaredMethod("eval", com.oracle.truffle.api.source.Source.class,
                        session.getClass(), PrintStream.class, POLICY);
                eval.setAccessible(true);
                code = eval.invoke(cli, source, session, new PrintStream(diagnostics), policy);
            }
            assertEquals(70, code, diagnostics.toString());
            ProtosTask task = (ProtosTask) call(policy, "target");
            assertNotNull(task, diagnostics.toString());
            assertSame(original, task.failure().orElseThrow());
            assertEquals(ProtosTask.State.FAILED, task.state());
            assertTrue(diagnostics.toString().contains(original.getMessage()));
        } finally { java.nio.file.Files.deleteIfExists(file); }
    }

    private static void guestAndProvisioningProbes() throws Exception {
        ProtosCli cli = new ProtosCli();
        Method sessionMethod = ProtosCli.class.getDeclaredMethod(
                "session", java.util.List.class, java.io.InputStream.class,
                PrintStream.class, PrintStream.class);
        sessionMethod.setAccessible(true);
        for (boolean unavailable : new boolean[] {false, true}) {
            Object session = sessionMethod.invoke(
                cli,
                java.util.List.of(),
                java.io.InputStream.nullInputStream(),
                new PrintStream(java.io.OutputStream.nullOutputStream()),
                new PrintStream(java.io.OutputStream.nullOutputStream()));
            var accessor = session.getClass().getDeclaredMethod("activation");
            accessor.setAccessible(true);
            var activation = (com.guillermomolina.protos.runtime.ProtosActivation) accessor.invoke(session);
            var original = com.guillermomolina.protos.runtime.ProtosCoreErrors.newError(activation);
            original.createLocalSlot("message", new com.guillermomolina.protos.runtime.ProtosStringValue("exact guest error"));
            activation.context().createLocalSlot("wantedError", original);
            var source = com.oracle.truffle.api.source.Source.newBuilder(
                    com.guillermomolina.protos.execution.ProtosLanguage.ID,
                    "wantedError.signal()", "original-error-trace").build();
            Object policy = policy();
            String platform = System.getProperty("os.name");
            ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
            try (AutoCloseable ignoredPolicy = (AutoCloseable) policy;
                    AutoCloseable ignoredSession = (AutoCloseable) session) {
                if (unavailable) System.setProperty("os.name", "unsupported");
                Method eval = ProtosCli.class.getDeclaredMethod("eval", com.oracle.truffle.api.source.Source.class,
                        session.getClass(), PrintStream.class, POLICY);
                eval.setAccessible(true);
                Object code;
                try {
                    code = eval.invoke(cli, source, session, new PrintStream(diagnostics), policy);
                } finally { System.setProperty("os.name", platform); }
                assertEquals(1, code);
                if (unavailable) {
                    assertNull(call(policy, "target"));
                    assertTrue(diagnostics.toString().contains("requires Linux x86-64"));
                    assertFalse(diagnostics.toString().contains("exact guest error"));
                } else {
                    ProtosTask task = (ProtosTask) call(policy, "target");
                    assertNotNull(task, diagnostics.toString());
                    assertSame(original, task.failure().orElseThrow());
                    var trace = task.failureDiagnosticTraceForRuntime().orElseThrow();
                    assertTrue(diagnostics.toString().contains("exact guest error"));
                    assertSame(trace, task.failureDiagnosticTraceForRuntime().orElseThrow());
                    assertEquals(1, diagnostics.toString().split("Error: ", -1).length - 1);
                }
            } finally { System.setProperty("os.name", platform); }
        }
    }

    @Test
    void hostHandlerLifecycleIsTestedOnlyInAnIsolatedChild() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"));
        assumeTrue(System.getProperty("os.arch").matches("amd64|x86_64"));
        Process child = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), getClass().getName(), "handler")
                .redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS), "handler probe timed out");
            String output = new String(child.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(0, child.exitValue(), output);
            assertTrue(output.contains("HANDLER-LIFECYCLE-PASS"), output);
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    /** Test-only subprocess: any real process-wide handler mutation stays in this child. */
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("launcher-probes")) {
            launcherFailureProbes();
            return;
        }
        sun.misc.Signal signal = new sun.misc.Signal("INT");
        sun.misc.SignalHandler sentinel = ignored -> {};
        sun.misc.SignalHandler original = sun.misc.Signal.handle(signal, sentinel);
        sun.misc.Signal termination = new sun.misc.Signal("TERM");
        sun.misc.SignalHandler originalTermination = sun.misc.Signal.handle(termination, sentinel);
        try {
            Object policy = policy();
            call(policy, "install");
            call(policy, "close");
            call(policy, "close");
            if (sun.misc.Signal.handle(signal, sentinel) != sentinel) {
                throw new AssertionError("previous handler was not restored exactly");
            }
            assertSame(sentinel, sun.misc.Signal.handle(termination, sentinel));
            // The VM reserves SIGSEGV, so the host refuses the second registration.
            Object refused = policy();
            Method register = POLICY.getDeclaredMethod("registerHandlers", String[].class);
            register.setAccessible(true);
            var refusal = assertThrows(InvocationTargetException.class,
                    () -> register.invoke(refused, (Object) new String[] {"INT", "SEGV"}));
            assertInstanceOf(IllegalArgumentException.class, refusal.getCause());
            call(refused, "close");
            assertSame(sentinel, sun.misc.Signal.handle(signal, sentinel));
            String platform = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "unsupported");
                assertThrows(IllegalArgumentException.class, () -> call(policy(), "install"));
            } finally {
                System.setProperty("os.name", platform);
            }
            Object broken = policy();
            call(broken, "install");
            loseInterruptHandler(broken);
            ByteArrayOutputStream diagnostic = new ByteArrayOutputStream();
            assertEquals(1, status(broken, ProtosExecutionOutcome.failed(
                    new ProtosObjectValue(ProtosObjectValue.rootObject())), diagnostic));
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> call(broken, "close"));
            assertTrue(call(broken, "restorationFailed").equals(true));
            assertTrue(failure.getMessage().contains("cannot restore standalone SIGINT handler"));
            assertTrue(diagnostic.toString().startsWith("Error:"));
            assertSame(sentinel, sun.misc.Signal.handle(termination, sentinel),
                    "a failed SIGINT restoration must not prevent the SIGTERM one");
            call(broken, "close");
            System.out.println("HANDLER-LIFECYCLE-PASS");
        } finally {
            sun.misc.Signal.handle(termination, originalTermination);
            sun.misc.Signal.handle(signal, original);
        }
    }
}
