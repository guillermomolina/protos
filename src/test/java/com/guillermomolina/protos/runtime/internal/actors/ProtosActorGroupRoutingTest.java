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
package com.guillermomolina.protos.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class ProtosActorGroupRoutingTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    /** Failure-guard bound for latch waits and worker joins; never an ordering mechanism. */
    private static final long GUARD_SECONDS = 10;

    @Test
    void groupIdentitySurvivesEmptyAndCompletelyReplacedMembership() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        UUID identity = group.groupIdentityForRuntime();
        ProtosActor first = readyActor();
        ProtosActor second = readyActor();

        assertEquals(0, group.memberCountForTesting());
        assertTrue(group.selectEligibleMemberForRuntime().isEmpty());
        assertTrue(group.addMemberForRuntime(first));
        assertSame(first, group.selectEligibleMemberForRuntime().orElseThrow());
        assertTrue(group.removeMemberForRuntime(first));
        assertTrue(group.selectEligibleMemberForRuntime().isEmpty());
        assertTrue(group.addMemberForRuntime(second));
        assertSame(second, group.selectEligibleMemberForRuntime().orElseThrow());
        assertEquals(identity, group.groupIdentityForRuntime());
    }

    @Test
    void routingEligibilityRequiresReadyMembershipAndNeverStartsInitializingActor() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosActor initializing = new ProtosActor(actorRefPrototype());
        ProtosActor ready = readyActor();
        ProtosActor stopping = readyActor();
        stopping.requestTerminationForRuntime();

        group.addMemberForRuntime(initializing);
        group.addMemberForRuntime(stopping);
        assertTrue(group.selectEligibleMemberForRuntime().isEmpty());

        group.addMemberForRuntime(ready);
        for (int i = 0; i < 20; i++) {
            assertSame(ready, group.selectEligibleMemberForRuntime().orElseThrow());
        }
    }

    @Test
    void selectionAmongEligibleMembersIsInternalAndDoesNotChangeMembership() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosActor first = readyActor();
        ProtosActor second = readyActor();
        group.addMemberForRuntime(first);
        group.addMemberForRuntime(second);

        assertSame(first, group.selectEligibleMemberForRuntime().orElseThrow());
        assertSame(second, group.selectEligibleMemberForRuntime().orElseThrow());
        assertSame(first, group.selectEligibleMemberForRuntime().orElseThrow());
        assertEquals(2, group.memberCountForTesting());
    }

    @Test
    void boundGroupRefsHaveIndependentReferenceIdentityAndSameStableGroupTarget() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosObjectValue prototype = groupRefPrototype();
        UUID restriction = UUID.fromString("77777777-7777-7777-7777-777777777777");
        ProtosGroupRefValue first = group.acquireReferenceForRuntime(prototype, restriction);
        ProtosGroupRefValue second = group.acquireReferenceForRuntime(prototype, restriction);
        ProtosGroupRefValue transferred = first.rematerializeForActorTransfer();

        assertFalse(ProtosIdentity.identical(first, second));
        assertTrue(ProtosIdentity.identical(first, transferred));
        assertEquals(group.groupIdentityForRuntime(), first.groupIdentityForRuntime());
        assertSame(group, first.localGroupForRuntime().orElseThrow());
        assertSame(group, transferred.localGroupForRuntime().orElseThrow());
        assertSame(prototype, first.representedDelegationParent(prelude));
    }

    @Test
    void groupTerminationDoesNotStopMembersAndNeverRetargetsExistingReference() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosActor member = readyActor();
        group.addMemberForRuntime(member);
        ProtosGroupRefValue reference =
                group.acquireReferenceForRuntime(
                        groupRefPrototype(),
                        UUID.fromString("88888888-8888-8888-8888-888888888888"));
        UUID identity = reference.groupIdentityForRuntime();

        assertTrue(group.markTerminatedForRuntime());
        assertFalse(group.markTerminatedForRuntime());
        assertEquals(ProtosActorGroupRuntime.LifecycleState.TERMINATED, group.lifecycleState());
        assertEquals(ProtosActor.LifecycleState.READY, member.lifecycleState());
        assertTrue(group.selectEligibleMemberForRuntime().isEmpty());
        assertEquals(identity, reference.groupIdentityForRuntime());
        assertSame(group, reference.localGroupForRuntime().orElseThrow());
        assertThrows(
                IllegalStateException.class,
                () -> group.acquireReferenceForRuntime(groupRefPrototype(), UUID.randomUUID()));
    }

    /** Records Group callbacks; optionally equal to every other instance of this class. */
    private static final class RecordingOperation
            implements ProtosActorGroupRuntime.RoutingOperation {
        private final String name;
        private final java.util.List<String> log;
        private final boolean equalToAll;
        private final RoutingProbe probe;
        private final RouteCallback callback;
        private final AtomicInteger routes = new AtomicInteger();

        RecordingOperation(String name, java.util.List<String> log, boolean equalToAll) {
            this(name, log, equalToAll, null, null);
        }

        RecordingOperation(
                String name,
                java.util.List<String> log,
                boolean equalToAll,
                RoutingProbe probe,
                RouteCallback callback) {
            this.name = name;
            this.log = log;
            this.equalToAll = equalToAll;
            this.probe = probe;
            this.callback = callback;
        }

        int routeCount() {
            return routes.get();
        }

        @Override
        public void routeToForRuntime(ProtosActorRefValue member) {
            int attempt = routes.incrementAndGet();
            log.add(name + ":route");
            if (probe == null) {
                return;
            }
            probe.enter();
            try {
                if (callback != null) {
                    callback.onRoute(this, member, attempt);
                }
            } catch (Throwable t) {
                probe.fail(t);
            } finally {
                probe.exit();
            }
        }

        @Override
        public void memberBecameIneligibleForRuntime(ProtosActorRefValue member) {
            log.add(name + ":ineligible");
        }

        @Override
        public void groupTerminatedBeforeAcceptanceForRuntime() {
            log.add(name + ":terminated");
        }

        @Override
        public boolean equals(Object other) {
            return equalToAll ? other instanceof RecordingOperation : this == other;
        }

        @Override
        public int hashCode() {
            return equalToAll ? 1 : System.identityHashCode(this);
        }
    }

    @Test
    void activeRoutingMembershipIsByIdentityAndPreservesSubmissionOrder() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation first = new RecordingOperation("first", log, true);
        RecordingOperation second = new RecordingOperation("second", log, true);

        // No eligible member: both stay pending and active, distinct despite equality.
        group.submitRoutingForRuntime(first);
        group.submitRoutingForRuntime(second);
        assertEquals(2, group.pendingOperationCountForTesting());

        assertTrue(group.markTerminatedForRuntime());
        assertEquals(java.util.List.of("first:terminated", "second:terminated"), log);
        assertEquals(0, group.pendingOperationCountForTesting());
        assertFalse(group.markTerminatedForRuntime());
        assertEquals(2, log.size());
    }

    @Test
    void cancellationBeforeAcceptanceAndTerminalRemovalFollowTheExactOperation() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation cancelled = new RecordingOperation("cancelled", log, false);
        RecordingOperation kept = new RecordingOperation("kept", log, false);
        RecordingOperation never = new RecordingOperation("never", log, false);

        group.submitRoutingForRuntime(cancelled);
        group.submitRoutingForRuntime(kept);
        assertFalse(group.cancelRoutingBeforeAcceptanceForRuntime(never));

        // Cancellation leaves pending routing but keeps the operation active until it finishes.
        assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(cancelled));
        assertEquals(1, group.pendingOperationCountForTesting());
        assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(cancelled));

        group.operationFinishedForRuntime(cancelled);
        assertFalse(group.cancelRoutingBeforeAcceptanceForRuntime(cancelled));
        assertFalse(group.requeueAfterPreacceptFailureForRuntime(cancelled));
        group.operationFinishedForRuntime(cancelled);

        // A finished operation is no longer notified; the remaining one is notified once.
        assertTrue(group.markTerminatedForRuntime());
        assertEquals(java.util.List.of("kept:terminated"), log);
    }

    @Test
    void resubmittingTheSameOperationKeepsOneActiveEntry() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation operation = new RecordingOperation("only", log, false);

        group.submitRoutingForRuntime(operation);
        group.submitRoutingForRuntime(operation);
        assertEquals(1, group.pendingOperationCountForTesting());
        assertTrue(group.requeueAfterPreacceptFailureForRuntime(operation));
        assertEquals(1, group.pendingOperationCountForTesting());

        assertTrue(group.markTerminatedForRuntime());
        assertEquals(java.util.List.of("only:terminated"), log);
    }

    @Test
    void cancellingAnEqualButDistinctOperationLeavesTheFirstPending() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation first = new RecordingOperation("first", log, true);
        RecordingOperation second = new RecordingOperation("second", log, true);
        assertEquals(first, second);

        group.submitRoutingForRuntime(first);
        group.submitRoutingForRuntime(second);
        assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(second));
        assertEquals(1, group.pendingOperationCountForTesting());

        // Only the exact remaining instance is routed once a member becomes eligible.
        assertTrue(group.addMemberForRuntime(readyActor()));
        assertEquals(java.util.List.of("first:route"), log);
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @Test
    void finishingAnOperationNeverRetiresAnEqualButDistinctOne() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation first = new RecordingOperation("first", log, true);
        RecordingOperation second = new RecordingOperation("second", log, true);

        group.submitRoutingForRuntime(first);
        group.submitRoutingForRuntime(second);
        group.operationFinishedForRuntime(second);
        assertEquals(1, group.pendingOperationCountForTesting());
        assertFalse(group.cancelRoutingBeforeAcceptanceForRuntime(second));

        assertTrue(group.markTerminatedForRuntime());
        assertEquals(java.util.List.of("first:terminated"), log);
    }

    @Test
    void requeueChecksPendingByExactInstanceAndKeepsFifoOrder() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation first = new RecordingOperation("first", log, true);
        RecordingOperation second = new RecordingOperation("second", log, true);

        group.submitRoutingForRuntime(first);
        group.submitRoutingForRuntime(second);
        assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(first));
        assertEquals(1, group.pendingOperationCountForTesting());

        // An equal but distinct pending entry must not suppress requeueing the exact instance.
        assertTrue(group.requeueAfterPreacceptFailureForRuntime(first));
        assertEquals(2, group.pendingOperationCountForTesting());
        assertTrue(group.requeueAfterPreacceptFailureForRuntime(first));
        assertEquals(2, group.pendingOperationCountForTesting());

        assertTrue(group.addMemberForRuntime(readyActor()));
        assertEquals(java.util.List.of("second:route", "first:route"), log);
    }

    @Test
    void pendingRoutingDrainsInSubmissionOrder() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation first = new RecordingOperation("first", log, true);
        RecordingOperation second = new RecordingOperation("second", log, true);
        RecordingOperation third = new RecordingOperation("third", log, false);

        group.submitRoutingForRuntime(first);
        group.submitRoutingForRuntime(second);
        group.submitRoutingForRuntime(third);
        assertTrue(group.addMemberForRuntime(readyActor()));
        assertEquals(java.util.List.of("first:route", "second:route", "third:route"), log);
    }

    @Test
    void repeatedMembershipAcquisitionKeepsOneMemberPerIncarnation() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosActor actor = readyActor();

        assertTrue(group.addMemberForRuntime(actor));
        assertFalse(group.addMemberForRuntime(actor));
        assertFalse(group.addInitialMemberReferenceForRuntime(actor.reference()));
        assertEquals(1, group.memberCountForTesting());

        assertTrue(group.removeMemberForRuntime(actor));
        assertFalse(group.removeMemberForRuntime(actor));
        assertEquals(0, group.memberCountForTesting());

        assertTrue(group.addMemberForRuntime(actor));
        assertEquals(1, group.memberCountForTesting());
        assertSame(actor, group.selectEligibleMemberForRuntime().orElseThrow());
    }

    @Test
    void removingAMemberPreservesTheOrderOfTheRemainingMembers() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        ProtosActor first = readyActor();
        ProtosActor second = readyActor();
        ProtosActor third = readyActor();
        ProtosActor outsider = readyActor();
        group.addMemberForRuntime(first);
        group.addMemberForRuntime(second);
        group.addMemberForRuntime(third);

        assertFalse(group.removeMemberForRuntime(outsider));
        assertTrue(group.removeMemberForRuntime(second));
        assertEquals(2, group.memberCountForTesting());
        assertSame(first, group.selectEligibleMemberForRuntime().orElseThrow());
        assertSame(third, group.selectEligibleMemberForRuntime().orElseThrow());
        assertSame(first, group.selectEligibleMemberForRuntime().orElseThrow());

        assertTrue(group.addMemberForRuntime(second));
        assertEquals(3, group.memberCountForTesting());
    }

    @Test
    void submissionAfterTerminationIsRejectedBeforeAcceptanceWithoutRegistration() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        java.util.List<String> log = new java.util.ArrayList<>();
        RecordingOperation late = new RecordingOperation("late", log, false);
        assertTrue(group.markTerminatedForRuntime());

        group.submitRoutingForRuntime(late);
        assertEquals(java.util.List.of("late:terminated"), log);
        assertFalse(group.cancelRoutingBeforeAcceptanceForRuntime(late));
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @FunctionalInterface
    private interface RouteCallback {
        void onRoute(RecordingOperation operation, ProtosActorRefValue member, int attempt)
                throws Exception;
    }

    /** Observes routing callbacks: monitor not held, no overlap, and failures inside callbacks. */
    private static final class RoutingProbe {
        private final ProtosActorGroupRuntime group;
        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicInteger maxInFlight = new AtomicInteger();
        private final java.util.List<Throwable> failures =
                java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        RoutingProbe(ProtosActorGroupRuntime group) {
            this.group = group;
        }

        void enter() {
            if (Thread.holdsLock(group)) {
                fail(new AssertionError("routing callback entered while holding the Group monitor"));
            }
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
        }

        void exit() {
            inFlight.decrementAndGet();
        }

        void fail(Throwable failure) {
            failures.add(failure);
        }

        void assertClean() {
            synchronized (failures) {
                if (!failures.isEmpty()) {
                    AssertionError error = new AssertionError("routing callback failure");
                    for (Throwable failure : failures) {
                        error.addSuppressed(failure);
                    }
                    throw error;
                }
            }
            assertEquals(0, inFlight.get());
            assertTrue(maxInFlight.get() <= 1, "routing callbacks overlapped for one Group");
        }
    }

    /** Test thread whose failure is rethrown on the JUnit thread. */
    private static final class Worker {
        private final Thread thread;
        private volatile Throwable failure;

        Worker(String name, ThrowingRunnable body) {
            thread =
                    new Thread(
                            () -> {
                                try {
                                    body.run();
                                } catch (Throwable t) {
                                    failure = t;
                                }
                            },
                            name);
            thread.setDaemon(true);
            thread.start();
        }

        void join() throws Exception {
            thread.join(TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
            assertFalse(thread.isAlive(), thread.getName() + " did not finish");
            if (failure != null) {
                throw new AssertionError(thread.getName() + " failed", failure);
            }
        }

        void joinQuietly() throws InterruptedException {
            thread.join(TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void await(CountDownLatch latch, String what) throws InterruptedException {
        assertTrue(latch.await(GUARD_SECONDS, TimeUnit.SECONDS), "timed out waiting for " + what);
    }

    /** Callback that blocks on its first attempt until released. */
    private static RouteCallback blockFirst(CountDownLatch entered, CountDownLatch release) {
        return (operation, member, attempt) -> {
            if (attempt == 1) {
                entered.countDown();
                if (!release.await(GUARD_SECONDS, TimeUnit.SECONDS)) {
                    throw new AssertionError("blocked routing callback was never released");
                }
            }
        };
    }

    private static java.util.List<String> syncLog() {
        return java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    }

    @Test
    void routingSubmittedDuringDrainDoesNotRemainPending() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        RecordingOperation second = new RecordingOperation("second", log, false, probe, null);
        RecordingOperation first =
                new RecordingOperation(
                        "first", log, false, probe,
                        (operation, member, attempt) -> group.submitRoutingForRuntime(second));
        assertTrue(group.addMemberForRuntime(readyActor()));

        group.submitRoutingForRuntime(first);

        probe.assertClean();
        assertEquals(1, first.routeCount());
        assertEquals(1, second.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @Test
    void concurrentSubmissionDuringFinalRoutingCallbackDoesNotRemainPending() throws Exception {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingOperation first =
                new RecordingOperation("first", log, false, probe, blockFirst(entered, release));
        RecordingOperation second = new RecordingOperation("second", log, false, probe, null);
        assertTrue(group.addMemberForRuntime(readyActor()));

        Worker drainer = null;
        Worker submitter = null;
        try {
            drainer = new Worker("drainer", () -> group.submitRoutingForRuntime(first));
            await(entered, "first routing callback");
            // Budget of the only pass (one operation, one member) is consumed now.
            submitter = new Worker("submitter", () -> group.submitRoutingForRuntime(second));
            submitter.join();
            assertEquals(0, second.routeCount());
            assertEquals(1, group.pendingOperationCountForTesting());
        } finally {
            release.countDown();
            if (drainer != null) {
                drainer.joinQuietly();
            }
            if (submitter != null) {
                submitter.joinQuietly();
            }
        }
        drainer.join();

        probe.assertClean();
        assertEquals(1, first.routeCount());
        assertEquals(1, second.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @Test
    void readyNotificationDuringDrainIsNotLost() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        ProtosActor ready = readyActor();
        ProtosActor initializing = new ProtosActor(actorRefPrototype());
        assertTrue(group.addMemberForRuntime(ready));
        assertTrue(group.addMemberForRuntime(initializing));
        int ceiling = 6;
        // Initial pass budget: one operation times two members.
        int initialBudget = 2;
        AtomicInteger reachedInitializing = new AtomicInteger();
        RecordingOperation operation =
                new RecordingOperation(
                        "op", log, false, probe,
                        (self, member, attempt) -> {
                            if (attempt > ceiling) {
                                throw new AssertionError("routing spun: attempt " + attempt);
                            }
                            if (member.incarnationIdentityForRuntime()
                                    == initializing.incarnationIdentityForRuntime()) {
                                reachedInitializing.incrementAndGet();
                                return;
                            }
                            if (attempt == initialBudget) {
                                // Out of pending: the READY notification must be retained.
                                assertTrue(
                                        initializing.completeInitialization(
                                                new ProtosObjectValue(ProtosObjectValue.rootObject())));
                            }
                            assertTrue(group.requeueAfterPreacceptFailureForRuntime(self));
                        });

        group.submitRoutingForRuntime(operation);

        probe.assertClean();
        assertEquals(1, reachedInitializing.get());
        assertTrue(operation.routeCount() > initialBudget);
        assertTrue(operation.routeCount() <= ceiling);
        assertEquals(0, group.pendingOperationCountForTesting());
        group.operationFinishedForRuntime(operation);
        assertTrue(group.markTerminatedForRuntime());
        assertFalse(log.contains("op:terminated"));
    }

    @Test
    void synchronousPreacceptRequeueDoesNotRenewDrainBudget() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        AtomicInteger allowed = new AtomicInteger(1);
        RecordingOperation operation =
                new RecordingOperation(
                        "op", log, false, probe,
                        (self, member, attempt) -> {
                            if (attempt > allowed.get()) {
                                throw new AssertionError("unexpected routing attempt " + attempt);
                            }
                            assertTrue(group.requeueAfterPreacceptFailureForRuntime(self));
                        });
        assertTrue(group.addMemberForRuntime(readyActor()));

        group.submitRoutingForRuntime(operation);
        probe.assertClean();
        assertEquals(1, operation.routeCount());
        assertEquals(1, group.pendingOperationCountForTesting());

        // A genuine membership event allows exactly one more bounded pass (one op, two members).
        allowed.set(3);
        assertTrue(group.addMemberForRuntime(readyActor()));
        probe.assertClean();
        assertEquals(3, operation.routeCount());
        assertEquals(1, group.pendingOperationCountForTesting());

        assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(operation));
        group.operationFinishedForRuntime(operation);
        assertEquals(0, group.pendingOperationCountForTesting());
        assertEquals(3, operation.routeCount());
    }

    @Test
    void concurrentPreacceptRequeueRequestsAnotherPass() throws Exception {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingOperation operation =
                new RecordingOperation("op", log, false, probe, blockFirst(entered, release));
        assertTrue(group.addMemberForRuntime(readyActor()));

        Worker drainer = null;
        Worker requeuer = null;
        try {
            drainer = new Worker("drainer", () -> group.submitRoutingForRuntime(operation));
            await(entered, "first routing callback");
            requeuer =
                    new Worker(
                            "requeuer",
                            () -> assertTrue(group.requeueAfterPreacceptFailureForRuntime(operation)));
            requeuer.join();
            assertEquals(1, operation.routeCount());
            assertEquals(1, group.pendingOperationCountForTesting());
        } finally {
            release.countDown();
            if (drainer != null) {
                drainer.joinQuietly();
            }
            if (requeuer != null) {
                requeuer.joinQuietly();
            }
        }
        drainer.join();

        probe.assertClean();
        assertEquals(2, operation.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @Test
    void requeueOfDifferentOperationDuringCallbackIsNotSuppressed() {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        RecordingOperation first = new RecordingOperation("first", log, false, probe, null);
        RecordingOperation second =
                new RecordingOperation(
                        "second", log, false, probe,
                        (self, member, attempt) ->
                                assertTrue(group.requeueAfterPreacceptFailureForRuntime(first)));
        assertTrue(group.addMemberForRuntime(readyActor()));

        group.submitRoutingForRuntime(first);
        assertEquals(1, first.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());

        group.submitRoutingForRuntime(second);

        probe.assertClean();
        assertEquals(1, second.routeCount());
        assertEquals(2, first.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    @Test
    void terminationDuringDrainDiscardsDeferredActivation() throws Exception {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingOperation first =
                new RecordingOperation("first", log, false, probe, blockFirst(entered, release));
        RecordingOperation second = new RecordingOperation("second", log, false, probe, null);
        assertTrue(group.addMemberForRuntime(readyActor()));

        Worker drainer = null;
        try {
            drainer = new Worker("drainer", () -> group.submitRoutingForRuntime(first));
            await(entered, "first routing callback");
            group.submitRoutingForRuntime(second);
            assertEquals(1, group.pendingOperationCountForTesting());
            assertTrue(group.markTerminatedForRuntime());
        } finally {
            release.countDown();
            if (drainer != null) {
                drainer.joinQuietly();
            }
        }
        drainer.join();

        probe.assertClean();
        assertEquals(0, second.routeCount());
        assertEquals(1, java.util.Collections.frequency(log, "second:terminated"));
        assertEquals(0, group.pendingOperationCountForTesting());
        assertEquals(ProtosActorGroupRuntime.LifecycleState.TERMINATED, group.lifecycleState());
        assertFalse(group.markTerminatedForRuntime());
        assertFalse(group.requeueAfterPreacceptFailureForRuntime(second));
        assertEquals(0, second.routeCount());
    }

    @Test
    void cancellationDuringDrainDoesNotResurrectPendingOperation() throws Exception {
        ProtosActorGroupRuntime group = new ProtosActorGroupRuntime();
        RoutingProbe probe = new RoutingProbe(group);
        java.util.List<String> log = syncLog();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingOperation first =
                new RecordingOperation("first", log, false, probe, blockFirst(entered, release));
        RecordingOperation second = new RecordingOperation("second", log, false, probe, null);
        assertTrue(group.addMemberForRuntime(readyActor()));

        Worker drainer = null;
        try {
            drainer = new Worker("drainer", () -> group.submitRoutingForRuntime(first));
            await(entered, "first routing callback");
            group.submitRoutingForRuntime(second);
            assertTrue(group.cancelRoutingBeforeAcceptanceForRuntime(second));
            group.operationFinishedForRuntime(second);
            assertEquals(0, group.pendingOperationCountForTesting());
        } finally {
            release.countDown();
            if (drainer != null) {
                drainer.joinQuietly();
            }
        }
        drainer.join();

        probe.assertClean();
        assertEquals(1, first.routeCount());
        assertEquals(0, second.routeCount());
        assertEquals(0, group.pendingOperationCountForTesting());
    }

    private static ProtosActor readyActor() {
        ProtosActor actor = new ProtosActor(actorRefPrototype());
        assertTrue(actor.completeInitialization(new ProtosObjectValue(ProtosObjectValue.rootObject())));
        return actor;
    }

    private static ProtosObjectValue actorRefPrototype() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject()).freeze();
    }

    private static ProtosObjectValue groupRefPrototype() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject()).freeze();
    }
}
