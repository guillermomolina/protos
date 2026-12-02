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
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import org.junit.jupiter.api.Test;

/**
 * Exact deadline observation: the decisive event is the source's original terminal transition,
 * compared with the deadline under the source Future's monitor, never notification time.
 */
final class ProtosTimingObservationTest {
    @Test
    void ordinaryFuturesAndTimingOperationsPayNoHiddenTaskOrObservation() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue ordinary = x.pending();
            assertEquals(0, ordinary.timedObservationCountForTesting());
            ordinary.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            assertEquals(0, x.provider.samples.get(), "no temporal observation without observers");
            ProtosFutureValue source = x.pending();
            x.at(100);
            x.observe(source, 100);
            x.observe(ordinary, 100);
            assertEquals(0, x.owner.executionDomain().liveTaskCount(), "no auxiliary Task");
            assertEquals(2, x.provider.scheduled.size(), "one notification per pending operation");
            source.resolve(ProtosNumericValueSupport.integer(2), x.owner);
            assertEquals(0, x.owner.executionDomain().liveTaskCount());
        }
    }

    @Test
    void alreadyTerminalSourcesAreMirroredExactlyWithoutRegistration() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            Object value = ProtosNumericValueSupport.integer(7);
            ProtosFutureValue resolved = x.pending();
            resolved.resolve(value, x.owner);
            ProtosObjectValue error = ProtosCoreErrors.newError(x.owner);
            ProtosFutureValue failed = x.pending();
            failed.fail(error);
            ProtosFutureValue cancelled = x.pending();
            cancelled.cancelTerminal();

            ProtosFutureValue first = x.observe(resolved, 100);
            assertEquals(ProtosFutureValue.State.RESOLVED, first.state());
            assertSame(value, first.resolvedValue().orElseThrow());
            ProtosFutureValue second = x.observe(failed, 100);
            assertSame(error, second.failedError().orElseThrow());
            assertSame(second.failedError().orElseThrow(), second.failedError().orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, x.observe(cancelled, 100).state());
            assertTrue(x.provider.scheduled.isEmpty());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void admissionAtOrBeyondTheDeadlineExpiresEvenForATerminalSource() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue resolved = x.pending();
            resolved.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            x.provider.at(100);
            ProtosFutureValue atDeadline = x.observe(resolved, 100);
            ProtosFutureValue pastDeadline = x.observe(x.pending(), 40);
            x.assertFailed(atDeadline, "DeadlineExceeded");
            x.assertFailed(pastDeadline, "DeadlineExceeded");
            assertNotSame(atDeadline.failedError().orElseThrow(), pastDeadline.failedError().orElseThrow());
            Object deadlineExceeded = x.error("DeadlineExceeded");
            assertSame(x.prelude.errorPrototype(),
                    ((ProtosObjectValue) deadlineExceeded).parent().orElseThrow());
            assertTrue(x.provider.scheduled.isEmpty());
        }
    }

    @Test
    void sourcePublicationImmediatelyBeforeTheDeadlineIsMirrored() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            assertEquals(1, source.timedObservationCountForTesting());
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            x.provider.at(99);
            Object value = ProtosNumericValueSupport.integer(42);
            source.resolve(value, x.owner);
            assertEquals(0, source.timedObservationCountForTesting());
            assertTrue(notification.cancelled);
            assertEquals(1, x.publish());
            assertSame(value, observation.resolvedValue().orElseThrow());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void sourcePublicationExactlyAtOrAfterTheDeadlineExpires() throws Exception {
        for (long publishedAt : new long[] {100, 101}) {
            try (var x = new ProtosTimingTestProvider.Fixture()) {
                ProtosFutureValue source = x.pending();
                ProtosFutureValue observation = x.observe(source, 100);
                x.provider.at(publishedAt);
                source.resolve(ProtosNumericValueSupport.integer(1), x.owner);
                assertEquals(ProtosFutureValue.State.RESOLVED, source.state());
                assertEquals(1, x.publish());
                x.assertFailed(observation, "DeadlineExceeded");
            }
        }
    }

    @Test
    void delayedNotificationAfterAPreDeadlinePublicationCannotChangeTheWinner() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            x.provider.at(80);
            Object value = ProtosNumericValueSupport.integer(80);
            source.resolve(value, x.owner);
            x.provider.at(130);
            notification.deliver();
            assertEquals(1, x.publish());
            assertSame(value, observation.resolvedValue().orElseThrow());
        }
    }

    @Test
    void expiryBeforeAPendingSourcePublishesAndALaterSourceTransitionIsIgnored() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.at(100);
            x.provider.last().deliver();
            assertEquals(0, source.timedObservationCountForTesting());
            source.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            assertEquals(1, x.publish());
            x.assertFailed(observation, "DeadlineExceeded");
            assertEquals(ProtosFutureValue.State.RESOLVED, source.state());
        }
    }

    @Test
    void sourceFailureAndCancellationBeforeTheDeadlineAreMirrored() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue failing = x.pending();
            ProtosFutureValue cancelling = x.pending();
            ProtosFutureValue failedObservation = x.observe(failing, 100);
            ProtosFutureValue cancelledObservation = x.observe(cancelling, 100);
            ProtosObjectValue error = ProtosCoreErrors.newError(x.owner);
            failing.fail(error);
            cancelling.cancelTerminal();
            assertEquals(2, x.publish());
            assertSame(error, failedObservation.failedError().orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, cancelledObservation.state());
        }
    }

    @Test
    void observerCancellationNeverCancelsOrDetachesTheSourceOrOtherObservers() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue first = x.observe(source, 100);
            ProtosFutureValue second = x.observe(source, 200);
            assertNotSame(first, second);
            assertEquals(2, source.timedObservationCountForTesting());
            x.send(first, "cancel", x.owner);
            assertEquals(ProtosFutureValue.State.CANCELLED, first.state());
            assertTrue(source.isPending());
            assertEquals(1, source.timedObservationCountForTesting());
            x.provider.at(150);
            Object value = ProtosNumericValueSupport.integer(3);
            source.resolve(value, x.owner);
            assertEquals(1, x.publish());
            assertSame(value, second.resolvedValue().orElseThrow());
            assertEquals(ProtosFutureValue.State.CANCELLED, first.state());
        }
    }

    @Test
    void independentDeadlinesOfOneSourceShareOnePublicationCoordinate() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue early = x.observe(source, 50);
            ProtosFutureValue late = x.observe(source, 150);
            int before = x.provider.samples.get();
            x.provider.at(100);
            source.resolve(ProtosNumericValueSupport.integer(9), x.owner);
            assertEquals(before + 1, x.provider.samples.get(), "one sample per temporal domain");
            assertEquals(2, x.publish());
            x.assertFailed(early, "DeadlineExceeded");
            assertEquals(ProtosFutureValue.State.RESOLVED, late.state());
        }
    }

    @Test
    void providerFailureFailsOnlyTheObservationAndNeverTheSource() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.sampleFailure = new IllegalStateException("host detail");
            Object value = ProtosNumericValueSupport.integer(5);
            source.resolve(value, x.owner);
            assertSame(value, source.resolvedValue().orElseThrow());
            assertEquals(1, x.publish());
            x.assertFailed(observation, "IOError");
        }
    }

    @Test
    void invalidAndForeignDomainSourcesFailBeforeObservation() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActivation foreign = x.activation(x.worker());
            x.assertFailed(x.observe(new ProtosStringValue("source"), 100), "InvalidIOArgument");
            x.assertFailed(x.observe(new ProtosObjectValue(x.prelude.futurePrototype()), 100), "InvalidIOArgument");
            x.assertFailed(x.observe(x.pending(foreign), 100), "InvalidIOArgument");
            x.assertFailed(assertInstanceOf(ProtosFutureValue.class, x.send(x.timing, "observeUntil", x.owner,
                    x.pending(), ProtosNumericValueSupport.integer(-1))), "InvalidIOArgument");
            assertEquals(0, x.provider.samples.get());
        }
    }

    @Test
    void adoptedSourceIsObservedAtItsOwnTerminalTransitionWithoutObserverAdoption() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue inner = x.pending();
            ProtosFutureValue source = x.pending();
            source.resolve(inner, x.owner);
            assertTrue(source.isPending());
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.at(10);
            Object value = ProtosNumericValueSupport.integer(11);
            inner.resolve(value, x.owner);
            assertSame(value, source.resolvedValue().orElseThrow());
            assertEquals(1, x.publish());
            assertSame(value, observation.resolvedValue().orElseThrow());
            assertFalse(observation.resolvedValue().orElseThrow() instanceof ProtosFutureValue);
        }
    }

    @Test
    void observingAnObservationMirrorsItsRecordedDeadlineError() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            ProtosFutureValue inner = x.observe(source, 100);
            ProtosTimingTestProvider.Scheduled innerNotification = x.provider.last();
            ProtosFutureValue outer = x.observe(inner, 200);
            x.provider.at(100);
            innerNotification.deliver();
            assertEquals(2, x.publish());
            x.assertFailed(inner, "DeadlineExceeded");
            assertSame(inner.failedError().orElseThrow(), outer.failedError().orElseThrow());
            assertTrue(source.isPending());
            assertEquals(0, source.timedObservationCountForTesting());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void sourceSelectionBeforeRegistrationInstallationCompletesIsPublishedOnce() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            x.provider.duringSchedule = () -> {
                entered.countDown();
                await(release);
            };
            java.util.concurrent.atomic.AtomicReference<ProtosFutureValue> observation =
                    new java.util.concurrent.atomic.AtomicReference<>();
            Thread admitting = new Thread(() -> observation.set(x.observe(source, 100)));
            admitting.start();
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            Object value = ProtosNumericValueSupport.integer(17);
            source.resolve(value, x.owner);
            assertEquals(1, x.timing.liveRegistrationCountForTesting(), "installation still outstanding");
            release.countDown();
            admitting.join(5_000);
            assertEquals(1, x.publish());
            assertSame(value, observation.get().resolvedValue().orElseThrow());
            assertEquals(0, x.provider.liveNotifications());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void revocationBeforeSourcePublicationWinsAndSourcePublicationBeforeRevocationIsPreserved()
            throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue first = x.pending();
            ProtosFutureValue second = x.pending();
            ProtosFutureValue preserved = x.observe(first, 100);
            ProtosFutureValue revoked = x.observe(second, 100);
            Object value = ProtosNumericValueSupport.integer(4);
            first.resolve(value, x.owner);
            x.timing.retireForRuntime();
            second.resolve(ProtosNumericValueSupport.integer(5), x.owner);
            assertEquals(2, x.publish());
            assertSame(value, preserved.resolvedValue().orElseThrow());
            x.assertFailed(revoked, "IOLifecycleError");
            assertEquals(ProtosFutureValue.State.RESOLVED, second.state());
        }
    }

    @Test
    void delayedOrdinaryObserverNotificationCannotMoveThePublicationCoordinate() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            source.observe(ignored -> x.provider.at(500));
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.at(50);
            Object value = ProtosNumericValueSupport.integer(50);
            source.resolve(value, x.owner);
            assertEquals(1, x.publish());
            assertSame(value, observation.resolvedValue().orElseThrow());
        }
    }

    @Test
    void cancellationWithProviderFailureFailsOnlyTheObservation() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue source = x.pending();
            int[] notified = new int[1];
            source.observe(ignored -> notified[0]++);
            ProtosFutureValue observation = x.observe(source, 100);
            x.provider.sampleFailure = new IllegalStateException("host detail");
            observation.cancelRequest();
            assertEquals(1, x.publish());
            x.assertFailed(observation, "IOError");
            assertTrue(source.isPending());
            assertEquals(0, source.timedObservationCountForTesting());
            assertEquals(1, source.observerCountForTesting(), "ordinary observers are untouched");
            source.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            assertEquals(1, notified[0]);
        }
    }

    @Test
    void completedTimingResultsRetainNoCancellationProducer() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            java.lang.reflect.Field producer =
                    ProtosFutureValue.class.getDeclaredField("cancellationProducer");
            producer.setAccessible(true);
            ProtosFutureValue source = x.pending();
            ProtosFutureValue observation = x.observe(source, 100);
            ProtosFutureValue timer = x.at(100);
            assertNotNull(producer.get(observation));
            source.resolve(ProtosNumericValueSupport.integer(1), x.owner);
            timer.cancelRequest();
            x.publish();
            assertNull(producer.get(observation));
            assertNull(producer.get(timer));
            x.provider.at(10);
            assertNull(producer.get(x.at(5)), "an immediate result retains no producer");
        }
    }

    @Test
    void ordinaryTerminalTransitionsAllocateNoPublicationCarrier() throws Exception {
        String future = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src", "main", "java", "com", "guillermomolina", "protos", "runtime", "actors",
                "ProtosFutureValue.java"));
        assertFalse(future.contains("new Publication("), "ordinary transitions stay allocation-free");
        assertFalse(future.contains("record Publication"));
        assertTrue(future.contains("if (timedObservations != null)"),
                "temporal selection is conditional on registered observations");
    }

    private static void await(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("test barrier was not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
