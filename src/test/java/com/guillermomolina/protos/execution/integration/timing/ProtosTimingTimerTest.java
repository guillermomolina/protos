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

import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Exact monotonic observations and absolute one-shot timers against a deterministic provider. */
final class ProtosTimingTimerTest {
    @Test
    void coreBootstrapAndProcessCreationNeverObserveTheProvider() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            assertEquals(0, x.provider.samples.get());
            assertTrue(x.provider.scheduled.isEmpty());
            assertSame(x.process, x.timing.ownerForRuntime().orElseThrow());
        }
    }

    @Test
    void monotonicSamplesAreExactNondecreasingIntegersWithoutNotificationService() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            assertEquals("0", ProtosNumericValueSupport.integerDecimalText(x.sample()));
            x.provider.at(5);
            assertEquals("5", ProtosNumericValueSupport.integerDecimalText(x.sample()));
            assertEquals("5", ProtosNumericValueSupport.integerDecimalText(x.sample()));
            BigInteger large = BigInteger.TWO.pow(80).add(BigInteger.ONE);
            x.provider.now.set(large);
            Object value = x.sample();
            assertTrue(ProtosNumericValueSupport.isLargeInteger(value));
            assertEquals(large.toString(), ProtosNumericValueSupport.integerDecimalText(value));
            assertEquals(4, x.provider.samples.get());
            assertTrue(x.provider.scheduled.isEmpty());
        }
    }

    @Test
    void invalidDecreasingAndFailingProviderObservationsSignalFreshIoErrors() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.provider.at(10);
            x.sample();
            x.provider.at(9);
            x.assertSignals("IOError", x::sample);
            x.provider.at(10);
            x.provider.invalidSample = true;
            x.assertSignals("IOError", x::sample);
            x.provider.invalidSample = false;
            x.provider.now.set(BigInteger.valueOf(-1));
            x.assertSignals("IOError", x::sample);
            x.provider.sampleFailure = new IllegalStateException("private provider detail");
            ProtosSignalException first = x.assertSignals("IOError", x::sample);
            ProtosSignalException second = x.assertSignals("IOError", x::sample);
            assertNotSame(first.error(), second.error());
        }
    }

    @Test
    void invalidArgumentsFailBeforeAnyObservation() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.assertSignals("InvalidIOArgument",
                    () -> x.send(x.timing, "monotonicNanoseconds", x.owner, ProtosNumericValueSupport.integer(1)));
            List<Object> invalid = List.of(
                    ProtosNumericValueSupport.integer(-1),
                    1.5d,
                    new ProtosStringValue("1"),
                    x.prelude.bindings());
            for (Object deadline : invalid) {
                x.assertFailed(x.at(deadline), "InvalidIOArgument");
            }
            x.assertFailed(assertInstanceOf(ProtosFutureValue.class,
                    x.send(x.timing, "atNanoseconds", x.owner)), "InvalidIOArgument");
            assertEquals(0, x.provider.samples.get());
        }
    }

    @Test
    void elapsedDeadlinesResolveImmediatelyWithoutRegistration() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.provider.at(10);
            ProtosFutureValue zero = x.at(0);
            ProtosFutureValue equal = x.at(10);
            x.assertResolvedNull(zero);
            x.assertResolvedNull(equal);
            assertNotSame(zero, equal);
            assertTrue(x.provider.scheduled.isEmpty());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void earlyNotificationRearmsAndExactEqualityResolvesThroughTargetedPublication() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            assertTrue(timer.isPending());
            assertEquals(1, x.timing.liveRegistrationCountForTesting());
            assertEquals(100, x.provider.last().delayNanos);
            x.provider.at(50);
            x.provider.last().deliver();
            assertTrue(timer.isPending());
            assertEquals(0, x.publish());
            assertEquals(50, x.provider.last().delayNanos);
            x.provider.at(100);
            x.provider.last().deliver();
            assertTrue(timer.isPending(), "selection is published by the owning Actor only");
            assertEquals(1, x.publish());
            x.assertResolvedNull(timer);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
        }
    }

    @Test
    void delayedDuplicateAndLateNotificationsPublishOnce() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            x.provider.at(130);
            notification.deliver();
            notification.deliver();
            assertEquals(1, x.publish());
            x.assertResolvedNull(timer);
            notification.deliver();
            assertEquals(0, x.publish());
            x.assertResolvedNull(timer);
        }
    }

    @Test
    void cancellationBeforeTheDeadlineWinsAndWithdrawsTheNotification() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            x.provider.at(99);
            x.send(timer, "cancel", x.owner);
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
            assertTrue(notification.cancelled);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            x.provider.at(100);
            notification.deliver();
            assertEquals(0, x.publish());
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
        }
    }

    @Test
    void cancellationAtOrAfterExpiryCannotWinMerelyBecauseNotificationIsLate() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue atDeadline = x.at(100);
            ProtosFutureValue afterDeadline = x.at(100);
            x.provider.at(100);
            atDeadline.cancelRequest();
            x.provider.at(150);
            afterDeadline.cancelRequest();
            x.assertResolvedNull(atDeadline);
            x.assertResolvedNull(afterDeadline);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
        }
    }

    @Test
    void signedLongExceedingDeadlineWaitsInBoundedStepsWithoutTruncation() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.provider.maximumDelayNanos = 1_000;
            BigInteger deadline = BigInteger.TWO.pow(70);
            ProtosFutureValue timer = x.at(ProtosNumericValueSupport.integerFromHost(deadline, x.prelude));
            assertTrue(timer.isPending());
            assertEquals(1_000, x.provider.last().delayNanos);
            x.provider.at(1_000);
            x.provider.last().deliver();
            assertTrue(timer.isPending());
            assertEquals(1_000, x.provider.last().delayNanos);
            x.provider.now.set(deadline.subtract(BigInteger.ONE));
            x.provider.last().deliver();
            assertEquals(0, x.publish());
            assertEquals(1, x.provider.last().delayNanos);
            x.provider.now.set(deadline);
            x.provider.last().deliver();
            assertEquals(1, x.publish());
            x.assertResolvedNull(timer);
        }
    }

    @Test
    void notificationBeforeHandleInstallationIsReconciled() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            List<ProtosTimingTestProvider.Scheduled> captured = new ArrayList<>();
            x.provider.duringSchedule = () -> {
                captured.add(x.provider.last());
                x.provider.at(100);
                x.provider.last().deliver();
            };
            ProtosFutureValue timer = x.at(100);
            assertEquals(1, captured.size());
            assertTrue(captured.get(0).cancelled || x.provider.liveNotifications() == 0);
            assertEquals(1, x.publish());
            x.assertResolvedNull(timer);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void revocationDuringRegistrationNeverLeavesAnInstalledNotification() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.provider.duringSchedule = x.timing::retireForRuntime;
            ProtosFutureValue timer = x.at(100);
            assertEquals(0, x.provider.liveNotifications());
            assertEquals(1, x.publish());
            x.assertFailed(timer, "IOLifecycleError");
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void schedulingFailureFailsOnlyThatTimerWithIoError() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.provider.scheduleFailure = new IllegalStateException("host detail");
            ProtosFutureValue timer = x.at(100);
            assertEquals(1, x.publish());
            x.assertFailed(timer, "IOError");
            x.provider.scheduleFailure = null;
            assertTrue(x.at(100).isPending());
        }
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            // Active authority: the coordinate passes the deadline before the failure is
            // reconciled, but a failed scheduling never becomes a resolved timer.
            x.provider.beforeSchedule = () -> {
                x.provider.at(150);
                x.provider.scheduleFailure = new IllegalStateException("host detail");
            };
            ProtosFutureValue timer = x.at(100);
            assertEquals(1, x.publish());
            x.assertFailed(timer, "IOError");
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
        }
        for (long frontier : new long[] {50, 100}) {
            try (var x = new ProtosTimingTestProvider.Fixture()) {
                // Retirement wins before the refused scheduling is reconciled.
                x.provider.beforeSchedule = () -> {
                    x.provider.at(frontier);
                    x.timing.retireForRuntime();
                    x.provider.scheduleFailure = new IllegalStateException("host detail");
                };
                ProtosFutureValue timer = x.at(100);
                assertEquals(1, x.publish());
                if (frontier >= 100) {
                    x.assertResolvedNull(timer);
                } else {
                    x.assertFailed(timer, "IOLifecycleError");
                }
                assertEquals(0, x.timing.liveRegistrationCountForTesting());
                assertEquals(0, x.provider.liveNotifications());
            }
        }
    }

    @Test
    void registrationAdmissionIsBoundedAndReleasedAfterEveryOutcome() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            List<ProtosFutureValue> admitted = new ArrayList<>();
            for (int index = 0; index < ProtosTimingCapabilityValue.MAX_REGISTRATIONS; index++) {
                admitted.add(x.at(1_000));
            }
            assertEquals(ProtosTimingCapabilityValue.MAX_REGISTRATIONS,
                    x.timing.liveRegistrationCountForTesting());
            x.assertFailed(x.at(1_000), "IOCapacityExhausted");
            x.provider.at(10);
            x.assertResolvedNull(x.at(5));
            admitted.get(0).cancelRequest();
            assertTrue(x.at(1_000).isPending());
            for (ProtosFutureValue timer : admitted) {
                timer.cancelRequest();
            }
            x.provider.at(1_000);
            synchronized (x.provider.scheduled) {
                for (ProtosTimingTestProvider.Scheduled entry : List.copyOf(x.provider.scheduled)) {
                    entry.deliver();
                }
            }
            x.publish();
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
        }
    }

    @Test
    void revocationDuringOutstandingInstallationKeepsCapacityUntilReconciled() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            int[] liveDuringInstallation = new int[1];
            x.provider.duringSchedule = () -> {
                x.timing.retireForRuntime();
                liveDuringInstallation[0] = x.timing.liveRegistrationCountForTesting();
            };
            ProtosFutureValue timer = x.at(100);
            assertEquals(1, liveDuringInstallation[0], "an outstanding installation keeps its slot");
            assertEquals(0, x.provider.liveNotifications(), "the late handle is cancelled");
            assertEquals(1, x.timing.liveRegistrationCountForTesting(), "publication still pending");
            assertEquals(1, x.publish());
            x.assertFailed(timer, "IOLifecycleError");
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
        }
    }

    @Test
    void cancellationWhoseReadingFailsFailsWithIoErrorInsteadOfCancelling() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            x.provider.sampleFailure = new IllegalStateException("host detail");
            timer.cancelRequest();
            assertTrue(timer.isPending(), "the failure is published by the owning Actor");
            assertEquals(1, x.publish());
            x.assertFailed(timer, "IOError");
            timer.cancelRequest();
            x.assertFailed(timer, "IOError");
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.provider.liveNotifications());
        }
    }

    @Test
    void lateHandleWithdrawalKeepsCapacityUntilItCompletes() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            java.util.concurrent.CountDownLatch withdrawing = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            x.provider.duringSchedule = () -> {
                // The outcome is selected before the handle is returned, so the handle is late.
                x.provider.at(100);
                x.provider.last().deliver();
                x.provider.duringCancel = () -> {
                    withdrawing.countDown();
                    ProtosTimingTestProvider.await(release);
                };
            };
            java.util.concurrent.atomic.AtomicReference<ProtosFutureValue> timer =
                    new java.util.concurrent.atomic.AtomicReference<>();
            Thread admitting = new Thread(() -> timer.set(x.at(100)));
            try {
                admitting.start();
                ProtosTimingTestProvider.await(withdrawing);
                assertEquals(1, x.publish());
                assertEquals(1, x.timing.liveRegistrationCountForTesting(),
                        "an outstanding withdrawal keeps the registration accounted");
            } finally {
                release.countDown();
                admitting.join(5_000);
            }
            x.assertResolvedNull(timer.get());
            assertEquals(0, x.provider.liveNotifications());
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertTrue(x.at(1_000).isPending(), "capacity is reusable");
        }
    }

    @Test
    void installedHandleWithdrawalKeepsCapacityUntilItCompletes() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosFutureValue timer = x.at(100);
            ProtosTimingTestProvider.Scheduled notification = x.provider.last();
            java.util.concurrent.CountDownLatch withdrawing = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            x.provider.duringCancel = () -> {
                withdrawing.countDown();
                ProtosTimingTestProvider.await(release);
            };
            Thread cancelling = new Thread(timer::cancelRequest);
            try {
                cancelling.start();
                ProtosTimingTestProvider.await(withdrawing);
                assertEquals(1, x.timing.liveRegistrationCountForTesting());
                notification.deliver();
                assertTrue(timer.isPending(), "a notification racing its withdrawal is inert");
            } finally {
                release.countDown();
                cancelling.join(5_000);
            }
            assertEquals(ProtosFutureValue.State.CANCELLED, timer.state());
            assertTrue(notification.cancelled);
            assertEquals(0, x.timing.liveRegistrationCountForTesting());
            assertEquals(0, x.publish());
        }
    }
}
