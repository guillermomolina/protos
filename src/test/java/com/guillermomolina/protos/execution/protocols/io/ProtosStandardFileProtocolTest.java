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

import com.guillermomolina.protos.runtime.*;

import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.io.ProtosFileValue;
import com.guillermomolina.protos.runtime.ProtosHostCompletionThread;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProtosStandardFileProtocolTest {
    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
    }

    private static Long integer(long value) {
        return Long.valueOf(value);
    }

    private static ProtosBytesValue bytes(ProtosObjectValue prototype, int... octets) {
        ProtosBytesValue value = new ProtosBytesValue(prototype);
        for (int octet : octets) {
            value.indexedAdd(integer(octet));
        }
        return value;
    }

    private static Fixture fixture() throws Exception {
        ProtosPrelude prelude = core();
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue bytesPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosStandardBytesProtocol.install(bytesPrototype);
        TestResource resource = new TestResource();
        ProtosFileFlow.Capabilities capabilities =
                new ProtosFileFlow.Capabilities(true, true, true, true, true, true);
        ProtosObjectValue file =
                ProtosStandardFileProtocol.create(
                        bytesPrototype, activation, resource, capabilities);
        return new Fixture(prelude, activation, bytesPrototype, resource, file);
    }

    @Test
    void capabilityShapeIsStableAndDoesNotInventFlushable() throws Exception {
        ProtosPrelude prelude = core();
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue bytesPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosStandardBytesProtocol.install(bytesPrototype);
        TestResource resource = new TestResource();
        ProtosObjectValue file =
                ProtosStandardFileProtocol.create(
                        bytesPrototype,
                        activation,
                        resource,
                        new ProtosFileFlow.Capabilities(true, false, false, false, false, false));

        assertTrue(file.hasLocalSlot("read"));
        assertTrue(file.hasLocalSlot("close"));
        for (String absent :
                List.of(
                        "write",
                        "position",
                        "seek",
                        "seekBy",
                        "seekToEnd",
                        "size",
                        "truncate",
                        "sync",
                        "flush")) {
            assertFalse(file.hasLocalSlot(absent), absent);
        }
    }

    @Test
    void positionedReadAndWriteUseRuntimeLogicalCursorAndInvocationOrdering() throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue read =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "read", List.of(integer(4)), fixture.activation);
        ProtosFutureValue positionAfterRead =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);

        assertEquals(0L, fixture.resource.readPositions.remove());
        assertEquals(ProtosFutureValue.State.PENDING, positionAfterRead.state());

        fixture.resource.readCompletions.remove().data(new byte[] {1, 2});
        assertEquals(ProtosFutureValue.State.RESOLVED, read.state());
        assertEquals(String.valueOf("2"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(positionAfterRead.resolvedValue().orElseThrow()));

        ProtosFutureValue write =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file,
                                "write",
                                List.of(bytes(fixture.bytesPrototype, 7, 8, 9)),
                                fixture.activation);
        assertEquals(2L, fixture.resource.writePositions.remove());
        ProtosFileFlow.WriteCompletion completion = fixture.resource.writeCompletions.remove();
        assertTrue(completion.commitFirstContribution());
        completion.succeeded();
        assertSame(fixture.file, write.resolvedValue().orElseThrow());

        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("5"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow()));
    }

    @Test
    void cancellationAndFailedWritePrefixHaveExactPositionAftermath() throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue read =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "read", List.of(integer(3)), fixture.activation);
        assertTrue(read.cancelRequest());
        assertEquals(1, fixture.resource.cancellations.get());
        fixture.resource.readCompletions.remove().data(new byte[] {1, 2, 3});

        ProtosFutureValue zero =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("0"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(zero.resolvedValue().orElseThrow()));

        ProtosFutureValue write =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file,
                                "write",
                                List.of(bytes(fixture.bytesPrototype, 10, 11, 12)),
                                fixture.activation);
        ProtosFileFlow.WriteCompletion completion = fixture.resource.writeCompletions.remove();
        assertTrue(completion.commitFirstContribution());
        completion.failed(2);
        assertEquals(ProtosFutureValue.State.FAILED, write.state());

        ProtosFutureValue two =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("2"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(two.resolvedValue().orElseThrow()));
    }

    @Test
    void seekSizeTruncateAndSyncPreservePositionAndCommitment() throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue seek =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "seek", List.of(integer(10)), fixture.activation);
        assertEquals(String.valueOf("10"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(seek.resolvedValue().orElseThrow()));

        ProtosFutureValue invalidRelative =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "seekBy", List.of(integer(-11)), fixture.activation);
        assertEquals(ProtosFutureValue.State.FAILED, invalidRelative.state());

        ProtosFutureValue end =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "seekToEnd", List.of(), fixture.activation);
        fixture.resource.endCompletions.remove().succeeded(6);
        assertEquals(String.valueOf("6"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(end.resolvedValue().orElseThrow()));

        ProtosFutureValue size =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "size", List.of(), fixture.activation);
        fixture.resource.sizeCompletions.remove().succeeded(20);
        assertEquals(String.valueOf("20"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(size.resolvedValue().orElseThrow()));

        ProtosFutureValue truncate =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "truncate", List.of(integer(4)), fixture.activation);
        ProtosFileFlow.ChangeCompletion change = fixture.resource.truncateCompletions.remove();
        assertTrue(change.commitChange());
        change.succeeded();
        assertSame(fixture.file, truncate.resolvedValue().orElseThrow());

        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("6"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow()));

        ProtosFutureValue sync =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "sync", List.of(), fixture.activation);
        ProtosFileFlow.SyncCompletion durability = fixture.resource.syncCompletions.remove();
        assertTrue(durability.commitDurability());
        assertTrue(sync.cancelRequest());
        assertEquals(ProtosFutureValue.State.PENDING, sync.state());
        durability.succeeded();
        assertSame(fixture.file, sync.resolvedValue().orElseThrow());
    }

    @Test
    void seekToEndThenWriteIsAnOrdinaryPositionedWriteAtTheObservedEnd() throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue end =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "seekToEnd", List.of(), fixture.activation);
        ProtosFutureValue write =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file,
                                "write",
                                List.of(bytes(fixture.bytesPrototype, 1, 2)),
                                fixture.activation);
        assertTrue(fixture.resource.writePositions.isEmpty());

        fixture.resource.endCompletions.remove().succeeded(6);
        assertEquals(String.valueOf("6"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(end.resolvedValue().orElseThrow()));

        // The write uses the File's own logical position; it does not re-select the end.
        assertEquals(6L, fixture.resource.writePositions.remove());
        ProtosFileFlow.WriteCompletion completion = fixture.resource.writeCompletions.remove();
        assertTrue(completion.commitFirstContribution());
        completion.succeeded();
        assertSame(fixture.file, write.resolvedValue().orElseThrow());
        assertTrue(fixture.resource.endCompletions.isEmpty());

        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("8"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow()));
    }

    @Test
    void closeCutoverCancelsBackendBeforeReleaseAndKeepsStableLifecycleOutcome()
            throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue read =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "read", List.of(integer(2)), fixture.activation);
        ProtosFutureValue close =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "close", List.of(), fixture.activation);

        assertEquals(ProtosFutureValue.State.FAILED, read.state());
        assertSame(
                fixture.prelude.bindings().readLocalSlot("IOLifecycleError").orElseThrow(),
                read.failedError().orElseThrow().parent().orElseThrow());
        assertEquals(1, fixture.resource.cancellations.get());
        assertEquals(1, fixture.resource.closeStarts.get());
        assertEquals(ProtosFutureValue.State.PENDING, close.state());

        fixture.resource.closeCompletion.succeeded();
        assertSame(fixture.file, close.resolvedValue().orElseThrow());

        ProtosFutureValue repeated =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "close", List.of(), fixture.activation);
        assertNotSame(close, repeated);
        assertSame(fixture.file, repeated.resolvedValue().orElseThrow());
        assertEquals(1, fixture.resource.closeStarts.get());

        ProtosFutureValue late =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "read", List.of(integer(1)), fixture.activation);
        assertEquals(ProtosFutureValue.State.FAILED, late.state());
    }

    @Test
    void actorTerminationUsesOrdinaryPreCommitIoCancellation() throws Exception {
        Fixture fixture = fixture();

        ProtosFutureValue read =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "read", List.of(integer(2)), fixture.activation);
        fixture.activation.executionDomain().actorTerminated();

        assertEquals(ProtosFutureValue.State.CANCELLED, read.state());
        assertEquals(1, fixture.resource.cancellations.get());

        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        assertEquals(String.valueOf("0"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow()));
    }

    private static ProtosFutureValue setTimes(
            Fixture fixture, long accessed, long accessedNanos, long modified, long modifiedNanos) {
        return ((ProtosFileValue) fixture.file)
                .flowForRuntime()
                .setTimes(fixture.activation, accessed, accessedNanos, modified, modifiedNanos);
    }

    private static ProtosFutureValue write(Fixture fixture, int... octets) {
        return (ProtosFutureValue)
                ProtosInvocation.invokeMessage(
                        fixture.file,
                        "write",
                        List.of(bytes(fixture.bytesPrototype, octets)),
                        fixture.activation);
    }

    private static String position(Fixture fixture) {
        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "position", List.of(), fixture.activation);
        return ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow());
    }

    @Test
    void setTimesIsOrderedAfterAPendingWriteAndLaterOperationsCannotOvertakeIt()
            throws Exception {
        Fixture fixture = fixture();
        ProtosFutureValue write = write(fixture, 1, 2, 3);
        ProtosFutureValue times = setTimes(fixture, -1L, 999_999_999L, 7L, 5L);
        ProtosFutureValue sync =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "sync", List.of(), fixture.activation);
        ProtosFutureValue laterWrite = write(fixture, 4);
        assertTrue(fixture.resource.timesRequests.isEmpty(), "queued behind the pending write");

        ProtosFileFlow.WriteCompletion first = fixture.resource.writeCompletions.remove();
        assertTrue(first.commitFirstContribution());
        first.succeeded();
        assertSame(fixture.file, write.resolvedValue().orElseThrow());
        assertArrayEquals(
                new long[] {-1L, 999_999_999L, 7L, 5L}, fixture.resource.timesRequests.remove());

        ProtosFileFlow.ChangeCompletion change = fixture.resource.timesCompletions.remove();
        assertTrue(change.commitChange());
        assertTrue(fixture.resource.syncCompletions.isEmpty(), "sync cannot overtake");
        assertTrue(fixture.resource.writeCompletions.isEmpty(), "write cannot overtake");
        change.succeeded();
        assertSame(fixture.file, times.resolvedValue().orElseThrow(), "the exact File");

        ProtosFileFlow.SyncCompletion durability = fixture.resource.syncCompletions.remove();
        assertTrue(durability.commitDurability());
        durability.succeeded();
        assertSame(fixture.file, sync.resolvedValue().orElseThrow());
        assertEquals(List.of(0L, 3L), List.copyOf(fixture.resource.writePositions));
        ProtosFileFlow.WriteCompletion second = fixture.resource.writeCompletions.remove();
        assertTrue(second.commitFirstContribution());
        second.succeeded();
        assertSame(fixture.file, laterWrite.resolvedValue().orElseThrow());
        assertEquals("4", position(fixture), "setTimes never moves the cursor");
    }

    @Test
    void setTimesCancellationBeforeCommitmentPreventsTheMutation() throws Exception {
        Fixture fixture = fixture();
        ProtosFutureValue times = setTimes(fixture, 1L, 2L, 3L, 4L);
        ProtosFileFlow.ChangeCompletion change = fixture.resource.timesCompletions.remove();

        assertTrue(times.cancelRequest());
        assertEquals(ProtosFutureValue.State.CANCELLED, times.state());
        assertEquals(1, fixture.resource.cancellations.get());
        assertFalse(change.commitChange(), "a cancelled request never commits");

        ProtosFutureValue next = write(fixture, 9);
        assertEquals(1, fixture.resource.writeCompletions.size(), "the queue advanced");
        fixture.resource.writeCompletions.remove().succeeded();
        assertSame(fixture.file, next.resolvedValue().orElseThrow());
    }

    @Test
    void setTimesCommittedOutcomeSurvivesCancellationAndBlocksTheQueue() throws Exception {
        Fixture fixture = fixture();
        ProtosFutureValue succeeded = setTimes(fixture, 1L, 2L, 3L, 4L);
        ProtosFileFlow.ChangeCompletion change = fixture.resource.timesCompletions.remove();
        assertTrue(change.commitChange());
        succeeded.cancelRequest();
        assertEquals(ProtosFutureValue.State.PENDING, succeeded.state());
        ProtosFutureValue next = write(fixture, 9);
        assertTrue(fixture.resource.writeCompletions.isEmpty(), "no overtaking after commitment");
        change.succeeded();
        assertSame(fixture.file, succeeded.resolvedValue().orElseThrow());
        assertEquals(1, fixture.resource.writeCompletions.size());
        fixture.resource.writeCompletions.remove().succeeded();
        assertSame(fixture.file, next.resolvedValue().orElseThrow());

        ProtosFutureValue failed = setTimes(fixture, 1L, 2L, 3L, 4L);
        ProtosFileFlow.ChangeCompletion failing = fixture.resource.timesCompletions.remove();
        assertTrue(failing.commitChange());
        failed.cancelRequest();
        failing.failed();
        assertEquals(ProtosFutureValue.State.FAILED, failed.state());
        assertSame(
                fixture.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                failed.failedError().orElseThrow().parent().orElseThrow(),
                "the real backend failure is kept");
        assertEquals("1", position(fixture));
    }

    @Test
    void setTimesHostCompletionIsDeliveredInsideTheOwningActor() throws Exception {
        Fixture fixture = fixture();
        ProtosFutureValue times = setTimes(fixture, 10L, 0L, 20L, 0L);
        ProtosFileFlow.ChangeCompletion change = fixture.resource.timesCompletions.remove();
        CountDownLatch committed = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        AtomicBoolean commitResult = new AtomicBoolean();
        Throwable[] failure = new Throwable[1];
        Thread host =
                new Thread(
                        () -> {
                            try {
                                ProtosHostCompletionThread.markCurrent();
                                commitResult.set(change.commitChange());
                                committed.countDown();
                                assertTrue(cancelled.await(5, TimeUnit.SECONDS));
                                change.succeeded();
                            } catch (Throwable t) {
                                failure[0] = t;
                            }
                        },
                        "file-times-host-callback");
        host.start();
        assertTrue(committed.await(5, TimeUnit.SECONDS));
        assertTrue(commitResult.get());
        // Cancellation from the owner, concurrently with the committing host thread.
        times.cancelRequest();
        cancelled.countDown();
        host.join();
        assertNull(failure[0], "host callback failed");
        assertEquals(ProtosFutureValue.State.PENDING, times.state(), "published by the owner");
        while (fixture.activation.executionDomain().dispatchOne()) {
            // Owner-domain delivery of the queued host completion.
        }
        assertSame(fixture.file, times.resolvedValue().orElseThrow());
    }

    @Test
    void closeCancelsAnUncommittedSetTimesAndLaterRequestsFail() throws Exception {
        Fixture fixture = fixture();
        ProtosFutureValue times = setTimes(fixture, 1L, 2L, 3L, 4L);
        ProtosFileFlow.ChangeCompletion change = fixture.resource.timesCompletions.remove();

        assertArrayEquals(
                new long[] {1L, 2L, 3L, 4L},
                fixture.resource.timesRequests.remove());
        ProtosFutureValue close =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                fixture.file, "close", List.of(), fixture.activation);
        assertEquals(ProtosFutureValue.State.FAILED, times.state());
        assertSame(
                fixture.prelude.bindings().readLocalSlot("IOLifecycleError").orElseThrow(),
                times.failedError().orElseThrow().parent().orElseThrow());
        assertFalse(change.commitChange());
        fixture.resource.closeCompletion.succeeded();
        assertSame(fixture.file, close.resolvedValue().orElseThrow());

        ProtosFutureValue late = setTimes(fixture, 1L, 2L, 3L, 4L);
        assertEquals(ProtosFutureValue.State.FAILED, late.state());
        assertTrue(fixture.resource.timesRequests.isEmpty());
    }

    private record Fixture(
            ProtosPrelude prelude,
            ProtosActivation activation,
            ProtosObjectValue bytesPrototype,
            TestResource resource,
            ProtosObjectValue file) {}

    private static final class TestResource
            implements ProtosFileFlow.ReadableResource,
                    ProtosFileFlow.WritableResource,
                    ProtosFileFlow.SeekableResource,
                    ProtosFileFlow.SizedResource,
                    ProtosFileFlow.TruncatableResource,
                    ProtosFileFlow.SyncableResource,
                    ProtosFileFlow.TimestampResource {
        private final ArrayDeque<long[]> timesRequests = new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.ChangeCompletion> timesCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<Long> readPositions = new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.ReadCompletion> readCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<Long> writePositions = new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.WriteCompletion> writeCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.IntegerCompletion> endCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.IntegerCompletion> sizeCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.ChangeCompletion> truncateCompletions =
                new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.SyncCompletion> syncCompletions =
                new ArrayDeque<>();
        private final AtomicInteger cancellations = new AtomicInteger();
        private final AtomicInteger closeStarts = new AtomicInteger();
        private ProtosFileFlow.CloseCompletion closeCompletion;

        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position, int maxBytes, ProtosFileFlow.ReadCompletion completion) {
            readPositions.add(position);
            readCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            writePositions.add(position);
            writeCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation endPosition(
                ProtosFileFlow.IntegerCompletion completion) {
            endCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation size(ProtosFileFlow.IntegerCompletion completion) {
            sizeCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation truncate(
                long size, ProtosFileFlow.ChangeCompletion completion) {
            truncateCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation sync(ProtosFileFlow.SyncCompletion completion) {
            syncCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public ProtosFileFlow.Cancellation setTimes(
                long accessedSeconds,
                long accessedNanoseconds,
                long modifiedSeconds,
                long modifiedNanoseconds,
                ProtosFileFlow.ChangeCompletion completion) {
            timesRequests.add(
                    new long[] {
                        accessedSeconds, accessedNanoseconds, modifiedSeconds, modifiedNanoseconds
                    });
            timesCompletions.add(completion);
            return cancellations::incrementAndGet;
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            assertTrue(
                    cancellations.get() > 0,
                    "close release must start only after uncommitted backend cancellation hook");
            closeStarts.incrementAndGet();
            closeCompletion = completion;
        }
    }
}
