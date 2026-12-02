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
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Actor termination (the explicit TIMING.md §7 exception), host revocation and retirement. */
final class ProtosTimingLifecycleTest {
    @Test
    void actorTerminationCancelsPendingAndSelectedButUnpublishedOperations() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActor worker = x.worker();
            ProtosActivation local = x.activation(worker);
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            ProtosFutureValue pending = future(x, delegated, "atNanoseconds", local, 100);
            ProtosFutureValue selected = future(x, delegated, "atNanoseconds", local, 50);
            ProtosFutureValue published = future(x, delegated, "atNanoseconds", local, 10);
            ProtosFutureValue source = x.pending(local);
            ProtosFutureValue observation = assertInstanceOf(ProtosFutureValue.class, x.send(
                    delegated, "observeUntil", local, source, ProtosNumericValueSupport.integer(100)));
            x.provider.at(10);
            deliverAll(x.provider);
            assertEquals(1, x.publish(local));
            x.assertResolvedNull(published);
            x.provider.at(50);
            deliverAll(x.provider);
            assertTrue(selected.isPending(), "selected internally, not yet published");

            worker.requestTerminationForRuntime();

            assertEquals(ProtosFutureValue.State.CANCELLED, pending.state());
            assertEquals(ProtosFutureValue.State.CANCELLED, selected.state());
            assertEquals(ProtosFutureValue.State.CANCELLED, observation.state());
            x.assertResolvedNull(published);
            assertTrue(source.isPending(), "retiring an observer never touches its source");
            assertEquals(0, source.timedObservationCountForTesting());
            assertEquals(0, x.publish(local));
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
            assertFalse(x.timing.retiredForRuntime(), "one Actor's termination never revokes the grant");
            assertTrue(x.at(100).isPending());
        }
    }

    @Test
    void lateNotificationAfterTerminationRunsNoPublication() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActor worker = x.worker();
            ProtosActivation local = x.activation(worker);
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            ProtosFutureValue timer = future(x, delegated, "atNanoseconds", local, 100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            worker.requestTerminationForRuntime();
            x.provider.at(100);
            notification.deliver();
            assertEquals(0, x.publish(local));
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void terminationRacingAnActivePublicationLeavesOneTerminalOutcome() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            for (int round = 0; round < 32; round++) {
                ProtosActor worker = x.worker();
                ProtosActivation local = x.activation(worker);
                ProtosTimingCapabilityValue delegated = x.delegate(local);
                x.provider.at(10L * round);
                ProtosFutureValue timer = future(x, delegated, "atNanoseconds", local, 10L * round + 10);
                x.provider.at(10L * round + 10);
                deliverAll(x.provider);
                java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
                Thread terminator = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    worker.requestTerminationForRuntime();
                });
                terminator.start();
                start.countDown();
                x.publish(local);
                terminator.join(5_000);
                assertFalse(terminator.isAlive());
                assertFalse(timer.isPending());
                assertTrue(timer.state() == ProtosFutureValue.State.RESOLVED
                        || timer.state() == ProtosFutureValue.State.CANCELLED);
                assertEquals(0, x.timing.liveRegistrationCountForTesting());
            }
        }
    }

    @Test
    void hostRevocationPreservesSelectedOutcomesAndFailsTheRest() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue selected = x.at(10);
            ProtosFutureValue expired = x.at(20);
            ProtosFutureValue remaining = x.at(100);
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.at(10);
            x.provider.scheduled.get(0).deliver();
            x.provider.at(20);

            x.timing.retireForRuntime();
            x.timing.retireForRuntime();

            assertEquals(1, x.provider.retirements.get());
            assertEquals(4, x.publish());
            x.assertResolvedNull(selected);
            x.assertResolvedNull(expired);
            x.assertFailed(remaining, "IOLifecycleError");
            x.assertFailed(observation, "IOLifecycleError");
            assertTrue(source.isPending());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            x.assertFailed(x.at(1), "IOLifecycleError");
            x.assertFailed(x.observe(source, 200), "IOLifecycleError");
            x.assertSignals("IOLifecycleError", x::sample);
        }
    }

    @Test
    void processTerminationRetiresTheGrantAndCancelsPendingFutures() throws Exception {
        ProtosTimingTestProvider.Fixture x = new ProtosTimingTestProvider.Fixture();
        ProtosFutureValue timer = x.at(100);
        x.process.requestTerminationForRuntime();
        x.process.rootActorForRuntime().executionDomain().dispatchUntilIdle();
        assertTrue(x.timing.retiredForRuntime());
        assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
        assertEquals(1, x.provider.retirements.get());
        assertEquals(0, x.timing.liveRegistrationCountForTesting());
        x.process.requestTerminationForRuntime();
        x.timing.retireForRuntime();
        assertEquals(1, x.provider.retirements.get());
    }

    @Test
    void failedBootstrapAndReuseRetireOnlyUnownedGrants() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(ProtosTimingTestProvider.CORE);
        ProtosTimingTestProvider provider = new ProtosTimingTestProvider();
        ProtosTimingCapabilityValue aborted = new ProtosTimingCapabilityValue(prelude, provider);
        assertThrows(NullPointerException.class, () -> ProtosStandaloneProcessBootstrap.create(
                prelude, null, ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN, List.of(),
                null, null, null, null, null, null, null, null, null, null, null, null, aborted));
        assertTrue(aborted.retiredForRuntime());

        ProtosTimingCapabilityValue foreign = new ProtosTimingCapabilityValue(
                new ProtosCoreBootstrap().bootstrap(ProtosTimingTestProvider.CORE), provider);
        assertThrows(IllegalArgumentException.class, () -> bootstrap(prelude, foreign));
        assertTrue(foreign.retiredForRuntime());

        ProtosTimingCapabilityValue granted = new ProtosTimingCapabilityValue(prelude, provider);
        var first = bootstrap(prelude, granted);
        try {
            assertSame(granted, first.activation().context().readLocalSlot("timing").orElseThrow());
            assertTrue(first.activation().context().readLocalSlot("clock").isEmpty());
            assertThrows(IllegalArgumentException.class, () -> bootstrap(prelude, granted));
            assertFalse(granted.retiredForRuntime(), "failed reuse preserves the existing owner");
        } finally {
            first.process().requestTerminationForRuntime();
        }
        assertTrue(granted.retiredForRuntime());

        var denied = bootstrap(prelude, null);
        try {
            assertFalse(denied.activation().context().hasLocalSlot("timing"));
        } finally {
            denied.process().requestTerminationForRuntime();
        }
    }

    @Test
    void hostCloseRevokesOnlyItsOwnCustody() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(ProtosTimingTestProvider.CORE);
        ProtosTimingCapabilityValue independent =
                new ProtosTimingCapabilityValue(prelude, new ProtosTimingTestProvider());
        ProtosTimingCapabilityValue owned;
        try (ProtosPolyglotRuntimeHost host = ProtosPolyglotRuntimeHost.open()) {
            owned = host.provisionHostTiming(prelude);
            assertFalse(owned.retiredForRuntime());
        }
        assertTrue(owned.retiredForRuntime());
        assertFalse(independent.retiredForRuntime());
    }

    @Test
    void hostBackendUsesWrapSafeElapsedCoordinatesAndALazyService() {
        AtomicLong counter = new AtomicLong(Long.MAX_VALUE - 5);
        ProtosHostTimingBackend backend = new ProtosHostTimingBackend(counter::get);
        assertEquals(0, backend.sample().longValueExact());
        counter.addAndGet(10);
        assertEquals(10, backend.sample().longValueExact());
        counter.addAndGet(-20);
        assertThrows(IllegalStateException.class, backend::sample);
        assertFalse(backend.serviceStartedForTesting());
        Runnable cancellation = backend.schedule(ProtosHostTimingBackend.MAXIMUM_DELAY_NANOS, () -> {
            throw new AssertionError("a withdrawn notification never runs");
        });
        assertTrue(backend.serviceStartedForTesting());
        cancellation.run();
        cancellation.run();
        backend.retire();
        backend.retire();
        assertFalse(backend.serviceStartedForTesting());
        assertThrows(IllegalStateException.class, () -> backend.schedule(1, () -> {}));
    }

    @Test
    void terminationWhileSchedulingInstallationIsOutstandingCancelsAndReconcilesCapacity()
            throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActor worker = x.worker();
            ProtosActivation local = x.activation(worker);
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            x.provider.duringSchedule = () -> {
                entered.countDown();
                try {
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            };
            java.util.concurrent.atomic.AtomicReference<ProtosFutureValue> timer =
                    new java.util.concurrent.atomic.AtomicReference<>();
            Thread admitting = new Thread(() -> timer.set(future(x, delegated, "atNanoseconds", local, 100)));
            admitting.start();
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            worker.requestTerminationForRuntime();
            assertEquals(1, x.timing.liveRegistrationCountForTesting(), "installation still owns the slot");
            release.countDown();
            admitting.join(5_000);
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.get().state());
            assertEquals(0, x.provider.liveNotifications());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void terminationCancelsWithoutATemporalReading() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActor worker = x.worker();
            ProtosActivation local = x.activation(worker);
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            ProtosFutureValue timer = future(x, delegated, "atNanoseconds", local, 100);
            x.provider.sampleFailure = new IllegalStateException("host detail");
            worker.requestTerminationForRuntime();
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void terminationRacingMirroredValueAndErrorPublicationNeverRewritesOrLeavesPending()
            throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            for (int round = 0; round < 32; round++) {
                ProtosActor worker = x.worker();
                ProtosActivation local = x.activation(worker);
                ProtosTimingCapabilityValue delegated = x.delegate(local);
                ProtosFutureValue source = x.pending(local);
                ProtosFutureValue observation = assertInstanceOf(ProtosFutureValue.class, x.send(
                        delegated, "observeUntil", local, source, ProtosNumericValueSupport.integer(1L << 40)));
                Object value = ProtosNumericValueSupport.integer(round);
                com.guillermomolina.protos.runtime.ProtosObjectValue failure =
                        com.guillermomolina.protos.runtime.ProtosCoreErrors.newError(local);
                if (round % 2 == 0) {
                    source.resolve(value, local);
                } else {
                    source.fail(failure);
                }
                Thread terminator = new Thread(worker::requestTerminationForRuntime);
                terminator.start();
                x.publish(local);
                terminator.join(5_000);
                switch (observation.state()) {
                    case RESOLVED -> assertSame(value, observation.resolvedValue().orElseThrow());
                    case FAILED -> assertSame(failure, observation.failedError().orElseThrow());
                    case CANCELLED -> { }
                    case PENDING -> fail("no temporal Future survives its Actor's termination");
                }
                assertFalse(source.isPending());
                assertEquals(0, x.timing.liveRegistrationCountForTesting());
            }
        }
    }

    @Test
    void retirementDecidesAtItsFrontierEvenWhenTheCoordinateAdvancesDuringRetirement()
            throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.at(80);
            x.provider.duringRetire = () -> x.provider.at(130);
            x.timing.retireForRuntime();
            assertEquals(2, x.publish());
            x.assertFailed(timer, "IOLifecycleError");
            x.assertFailed(observation, "IOLifecycleError");
            assertTrue(source.isPending());
            assertEquals(0, source.timedObservationCountForTesting());
        }
    }

    @Test
    void expiryEstablishedAtTheRetirementFrontierWins() throws Exception {
        for (boolean finalSampleFails : new boolean[] {false, true}) {
            try (var x = new ProtosTimingTestProvider.Fixture()) {
                ProtosFutureValue timer = x.at(100);
                ProtosFutureValue observation = x.observe(x.pending(), 100);
                x.provider.at(100);
                if (finalSampleFails) {
                    // The last coordinate established before the cutover establishes expiry.
                    x.sample();
                    x.provider.sampleFailure = new IllegalStateException("host detail");
                }
                x.timing.retireForRuntime();
                assertEquals(2, x.publish());
                x.assertResolvedNull(timer);
                x.assertFailed(observation, "DeadlineExceeded");
            }
        }
    }

    @Test
    void retirementSamplesOnceAndLaterEventsUseItsRetainedReading() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            x.provider.at(50);
            x.timing.retireForRuntime();
            int samples = x.provider.samples.get();
            x.provider.at(500);
            timer.cancelRequest();
            source.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            notification.deliver();
            x.provider.sampleFailure = new IllegalStateException("host detail");
            assertEquals(samples, x.provider.samples.get(), "no provider sample after the cutover");
            assertEquals(2, x.publish());
            x.assertFailed(timer, "IOLifecycleError");
            x.assertFailed(observation, "IOLifecycleError");
            assertEquals(ProtosFutureValue.State.RESOLVED, source.state());
            x.assertSignals("IOLifecycleError", x::sample);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    private static ProtosFutureValue future(ProtosTimingTestProvider.Fixture x,
            ProtosTimingCapabilityValue timing, String selector, ProtosActivation caller, long deadline) {
        return assertInstanceOf(ProtosFutureValue.class,
                x.send(timing, selector, caller, ProtosNumericValueSupport.integer(deadline)));
    }

    private static void deliverAll(ProtosTimingTestProvider provider) {
        List<ProtosTimingTestProvider.Scheduled> entries;
        synchronized (provider.scheduled) {
            entries = List.copyOf(provider.scheduled);
        }
        for (ProtosTimingTestProvider.Scheduled entry : entries) {
            if (!entry.cancelled && !entry.delivered) {
                entry.deliver();
            }
        }
    }

    private static ProtosStandaloneProcessBootstrap.Result bootstrap(
            ProtosPrelude prelude, ProtosTimingCapabilityValue timing) {
        return ProtosStandaloneProcessBootstrap.create(prelude, List.of(),
                ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN, List.of(),
                null, null, null, null, null, null, null, null, null, null, null, null, timing);
    }
}
