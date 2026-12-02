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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorValueTransfer;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deterministic trusted Timing provider for runtime tests. The current coordinate, notification
 * eligibility, delivery, failures and revocation are controlled separately; nothing sleeps and
 * nothing is reachable from guest code.
 */
final class ProtosTimingTestProvider implements ProtosTimingCapabilityValue.Provider {
    static final Path CORE = Path.of("protos", "lib", "core");

    /** One requested host notification; delivered only when the test says so. */
    static final class Scheduled {
        final long delayNanos;
        final Runnable notification;
        volatile boolean cancelled;
        volatile boolean delivered;

        Scheduled(long delayNanos, Runnable notification) {
            this.delayNanos = delayNanos;
            this.notification = notification;
        }

        void deliver() {
            delivered = true;
            notification.run();
        }
    }

    final AtomicReference<BigInteger> now = new AtomicReference<>(BigInteger.ZERO);
    final AtomicInteger samples = new AtomicInteger();
    final AtomicInteger retirements = new AtomicInteger();
    final List<Scheduled> scheduled = Collections.synchronizedList(new ArrayList<>());
    volatile RuntimeException sampleFailure;
    volatile boolean invalidSample;
    volatile RuntimeException scheduleFailure;
    volatile long maximumDelayNanos = Long.MAX_VALUE;
    /** Runs once at the start of {@link #schedule}, before any configured failure applies. */
    volatile Runnable beforeSchedule;
    /** Runs inside {@link #schedule} before the cancellation handle is returned. */
    volatile Runnable duringSchedule;
    /** Runs once inside a notification handle's withdrawal, before it takes effect. */
    volatile Runnable duringCancel;
    /** Runs inside {@link #retire}, e.g. to advance the coordinate or fail later samples. */
    volatile Runnable duringRetire;

    @Override
    public BigInteger sample() {
        samples.incrementAndGet();
        RuntimeException failure = sampleFailure;
        if (failure != null) {
            throw failure;
        }
        return invalidSample ? null : now.get();
    }

    @Override
    public Runnable schedule(long delayNanos, Runnable notification) {
        Runnable before = beforeSchedule;
        if (before != null) {
            beforeSchedule = null;
            before.run();
        }
        RuntimeException failure = scheduleFailure;
        if (failure != null) {
            throw failure;
        }
        Scheduled entry = new Scheduled(delayNanos, notification);
        scheduled.add(entry);
        Runnable hook = duringSchedule;
        if (hook != null) {
            duringSchedule = null;
            hook.run();
        }
        return () -> {
            Runnable cancelHook = duringCancel;
            if (cancelHook != null) {
                duringCancel = null;
                cancelHook.run();
            }
            entry.cancelled = true;
        };
    }

    @Override
    public long maximumDelayNanos() {
        return maximumDelayNanos;
    }

    @Override
    public void retire() {
        retirements.incrementAndGet();
        Runnable hook = duringRetire;
        if (hook != null) {
            hook.run();
        }
    }

    /** A bounded test barrier wait; fails instead of hanging. */
    static void await(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("test barrier was not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    void at(long coordinate) {
        now.set(BigInteger.valueOf(coordinate));
    }

    Scheduled last() {
        synchronized (scheduled) {
            return scheduled.get(scheduled.size() - 1);
        }
    }

    long liveNotifications() {
        synchronized (scheduled) {
            return scheduled.stream().filter(entry -> !entry.cancelled && !entry.delivered).count();
        }
    }

    /** One Process whose RootActor holds a Timing grant over this provider. */
    static final class Fixture implements AutoCloseable {
        final ProtosTimingTestProvider provider;
        final ProtosPrelude prelude;
        final ProtosTimingCapabilityValue timing;
        final ProtosProcessRuntime process;
        final ProtosActivation owner;

        Fixture() throws Exception {
            this(new ProtosTimingTestProvider());
        }

        Fixture(ProtosTimingTestProvider provider) throws Exception {
            this.provider = provider;
            prelude = new ProtosCoreBootstrap().bootstrap(CORE);
            timing = new ProtosTimingCapabilityValue(prelude, provider);
            process = new ProtosProcessRuntime(
                    prelude.actorRefPrototypeForRuntime(),
                    null, null, null, null, null, null, null, timing);
            owner = activation(process.rootActorForRuntime());
        }

        ProtosActivation activation(ProtosActor actor) {
            return prelude.newModuleActivation(
                    actor.moduleState(), null, prelude.newExecutionContext(), actor.executionDomain());
        }

        ProtosActor worker() {
            return process.createHostedActorForRuntime(prelude.actorRefPrototypeForRuntime());
        }

        /** Explicit Actor.spawn provisioning: spawn snapshot, then destination materialization. */
        ProtosTimingCapabilityValue delegate(ProtosActivation destination) {
            List<Object> snapshot =
                    ProtosActorValueTransfer.snapshotSpawnArguments(List.of(timing), owner);
            return assertInstanceOf(
                    ProtosTimingCapabilityValue.class,
                    ProtosActorValueTransfer.materializeArguments(snapshot, destination).get(0));
        }

        Object send(Object receiver, String selector, ProtosActivation caller, Object... arguments) {
            return ProtosInvocation.invokeMessage(receiver, selector, List.of(arguments), caller);
        }

        Object sample() {
            return send(timing, "monotonicNanoseconds", owner);
        }

        ProtosFutureValue at(Object deadline) {
            return assertInstanceOf(ProtosFutureValue.class, send(timing, "atNanoseconds", owner, deadline));
        }

        ProtosFutureValue at(long deadline) {
            return at(ProtosNumericValueSupport.integer(deadline));
        }

        ProtosFutureValue observe(Object source, long deadline) {
            return assertInstanceOf(
                    ProtosFutureValue.class,
                    send(timing, "observeUntil", owner, source, ProtosNumericValueSupport.integer(deadline)));
        }

        ProtosFutureValue pending() {
            return pending(owner);
        }

        ProtosFutureValue pending(ProtosActivation activation) {
            return new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
        }

        /** Runs the owning Actor's queued targeted completions; answers how many ran. */
        int publish() {
            return publish(owner);
        }

        int publish(ProtosActivation activation) {
            int count = 0;
            while (activation.executionDomain().dispatchTargetedRuntimeCompletionWithoutHandoffForRuntime()) {
                count++;
            }
            return count;
        }

        Object error(String name) {
            return prelude.bindings().readLocalSlot(name).orElseThrow();
        }

        void assertFailed(ProtosFutureValue future, String name) {
            assertEquals(ProtosFutureValue.State.FAILED, future.state());
            assertSame(error(name), future.failedError().orElseThrow().parent().orElseThrow());
        }

        void assertResolvedNull(ProtosFutureValue future) {
            assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
            assertSame(ProtosNullValue.INSTANCE, future.resolvedValue().orElseThrow());
        }

        ProtosSignalException assertSignals(String name, org.junit.jupiter.api.function.Executable action) {
            ProtosSignalException failure = assertThrows(ProtosSignalException.class, action);
            assertSame(error(name), failure.error().parent().orElseThrow());
            return failure;
        }

        @Override
        public void close() {
            process.requestTerminationForRuntime();
        }
    }
}
