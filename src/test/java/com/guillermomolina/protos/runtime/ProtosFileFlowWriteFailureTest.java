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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * I156: File write failures by phase. An ordinary backend failure reports the exact accepted
 * prefix and the cursor advances by it; an unexpected failure with unknown progress invents no
 * prefix. A committed write keeps its commitment against later cancellation; a second report is
 * inert.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
final class ProtosFileFlowWriteFailureTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @Test
    void aKnownPartialPrefixKeepsTheRealNumberOfBytes() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2, 3, 4);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());

        pending.completion.failed(2);

        assertIoError(x, write);
        x.write(5);
        assertEquals(2L, x.resource.lastPosition(), "the cursor advanced by the real prefix");
    }

    @Test
    void unknownProgressAfterCommitmentInventsNoPrefix() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2, 3, 4);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());

        pending.completion.failedWithUnknownProgress();

        assertIoError(x, write);
        assertIoError(x, x.flow.position(x.activation));
        assertIoError(
                x,
                x.flow.seekBy(x.activation, ProtosNumericValueSupport.integer(1L)));

        int before = x.resource.positions.size();
        assertIoError(x, x.write(5));
        assertEquals(
                before,
                x.resource.positions.size(),
                "unknown cursor must not dispatch another positioned write");
    }

    @Test
    void absoluteSeekRecoversUnknownWritePosition() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue first = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());
        pending.completion.failedWithUnknownProgress();
        assertIoError(x, first);

        ProtosFutureValue seek =
                x.flow.seek(x.activation, ProtosNumericValueSupport.integer(17L));
        assertEquals(ProtosFutureValue.State.RESOLVED, seek.state());
        assertEquals(
                ProtosFutureValue.State.RESOLVED,
                x.flow.position(x.activation).state());

        x.write(4);
        assertEquals(17L, x.resource.lastPosition());
    }

    @Test
    void seekToEndRecoversUnknownWritePosition() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue first = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());
        pending.completion.failedWithUnknownProgress();
        assertIoError(x, first);

        ProtosFutureValue seek = x.flow.seekToEnd(x.activation);
        assertEquals(ProtosFutureValue.State.RESOLVED, seek.state());

        x.write(4);
        assertEquals(23L, x.resource.lastPosition());
    }

    @Test
    void duplicateCompletionCannotRestoreAnUnknownCursor() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue first = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());

        pending.completion.failedWithUnknownProgress();
        Object error = first.failedError().orElseThrow();
        pending.completion.succeeded();
        pending.completion.failed(3);

        assertSame(error, first.failedError().orElseThrow());
        assertIoError(x, x.flow.position(x.activation));
    }

    @Test
    void independentOperationsRemainAvailableWithUnknownCursor() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue first = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();

        assertTrue(pending.completion.commitFirstContribution());
        pending.completion.failedWithUnknownProgress();
        assertIoError(x, first);

        assertIoError(x, x.flow.position(x.activation));

        assertEquals(
                ProtosFutureValue.State.RESOLVED,
                x.flow.size(x.activation).state());

        assertEquals(
                ProtosFutureValue.State.RESOLVED,
                x.flow.sync(x.activation).state());

        assertEquals(
                ProtosFutureValue.State.RESOLVED,
                x.flow.truncate(
                                x.activation,
                                ProtosNumericValueSupport.integer(12L))
                        .state());

        // Position-independent operations do not invent a cursor.
        assertIoError(x, x.flow.position(x.activation));
    }

    @Test
    void unknownProgressBeforeCommitmentIsAZeroEffectFailure() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2);
        Pending pending = x.resource.writes.pollFirst();

        pending.completion.failedWithUnknownProgress();

        assertIoError(x, write);
        assertTrue(!pending.completion.commitFirstContribution(), "no contribution after the failure");
        x.write(9);
        assertEquals(0L, x.resource.lastPosition(), "proven zero effect retains the cursor");
    }

    @Test
    void cancellationBeforeCommitmentWinsOverALaterUnexpectedFailure() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2);
        Pending pending = x.resource.writes.pollFirst();

        assertTrue(write.cancelRequest());
        pending.completion.failedWithUnknownProgress();

        assertEquals(ProtosFutureValue.State.CANCELLED, write.state());
        assertTrue(!pending.completion.commitFirstContribution(), "a cancelled write never commits");
    }

    @Test
    void cancellationAfterCommitmentCannotReplaceTheFailure() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());

        write.cancelRequest();
        assertEquals(ProtosFutureValue.State.PENDING, write.state(), "a committed write is not cancelled");
        pending.completion.failedWithUnknownProgress();

        assertIoError(x, write);
    }

    @Test
    void aDuplicateReportAfterTheFailureIsInert() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());
        pending.completion.failed(1);
        Object error = write.failedError().orElseThrow();

        pending.completion.failedWithUnknownProgress();
        pending.completion.failed(3);
        pending.completion.succeeded();

        assertSame(error, write.failedError().orElseThrow(), "the first outcome stands");
        x.write(9);
        assertEquals(1L, x.resource.lastPosition(), "the cursor moved once, by the real prefix");
    }

    @Test
    void closeRacingAnUnexpectedFailureLeavesNothingPending() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue write = x.write(1, 2);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());

        ProtosFutureValue closing = x.flow.close(x.activation);
        pending.completion.failedWithUnknownProgress();

        assertIoError(x, write);
        assertTrue(closing.state() != ProtosFutureValue.State.PENDING, "the File still closes");
    }

    @Test
    void setTimesNeedsNoKnownCursorAndNeverRestoresIt() throws Exception {
        Fixture x = Fixture.create();
        ProtosFutureValue first = x.write(1, 2, 3);
        Pending pending = x.resource.writes.pollFirst();
        assertTrue(pending.completion.commitFirstContribution());
        pending.completion.failedWithUnknownProgress();
        assertIoError(x, first);

        ProtosFutureValue times = x.flow.setTimes(x.activation, -2L, 999_999_999L, 0L, 1L);
        assertEquals(ProtosFutureValue.State.RESOLVED, times.state());
        assertSame(x.receiver, times.resolvedValue().orElseThrow(), "the exact receiver");
        assertEquals(List.of(-2L, 999_999_999L, 0L, 1L), x.resource.times);
        assertIoError(x, x.flow.position(x.activation));
    }

    @Test
    void setTimesBackendFailuresPropagateAsIoErrors() throws Exception {
        Fixture x = Fixture.create();
        x.resource.failTimesAfterCommit = true;
        ProtosFutureValue committed = x.flow.setTimes(x.activation, 1L, 0L, 1L, 0L);
        assertIoError(x, committed);

        x.resource.failTimesAfterCommit = false;
        x.resource.throwOnTimes = true;
        assertIoError(x, x.flow.setTimes(x.activation, 1L, 0L, 1L, 0L));

        // The queue still advances after both failures.
        x.write(7);
        assertEquals(0L, x.resource.lastPosition());
    }

    @Test
    void setTimesOnAClosedFileFailsWithoutReachingTheBackend() throws Exception {
        Fixture x = Fixture.create();
        x.flow.close(x.activation);
        ProtosFutureValue late = x.flow.setTimes(x.activation, 1L, 0L, 1L, 0L);
        assertEquals(ProtosFutureValue.State.FAILED, late.state());
        assertTrue(x.resource.times.isEmpty());
    }

    private static void assertIoError(Fixture x, ProtosFutureValue future) {
        assertEquals(ProtosFutureValue.State.FAILED, future.state());
        assertSame(
                x.prelude.standardErrorPrototype("IOError"),
                future.failedError().orElseThrow().parent().orElseThrow());
    }

    @Test
    void privateProfileAndModeShareTheFileQueueAndCommittedModeDelaysClose() throws Exception {
        Fixture x = Fixture.create();
        var profile = new com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow.Profile(
                com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR,
                1L, 2L, 1000L, 1000L, 1L, 0600L, 3L, 1000L);
        x.resource.profile = profile;
        var binding = new com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow.StagingBinding(
                new com.guillermomolina.protos.runtime.io.ProtosPathComponents(List.of("stage")), profile,
                new com.guillermomolina.protos.runtime.io.ProtosPathComponents(List.of()), profile);
        var write = x.write(1, 2, 3);
        var pending = x.resource.writes.removeFirst();
        assertTrue(pending.completion.commitFirstContribution());
        var observed = x.flow.profile(x.activation, selected -> {
            assertSame(profile, selected);
            return x.receiver;
        });
        var mode = x.flow.setStagedMode(x.activation, x.resource, binding, profile, 0640L);
        assertEquals(0, x.resource.profileCalls);
        assertEquals(null, x.resource.modeCompletion);
        pending.completion.succeeded();
        assertEquals(ProtosFutureValue.State.RESOLVED, write.state());
        assertEquals(ProtosFutureValue.State.RESOLVED, observed.state());
        assertEquals(1, x.resource.profileCalls);
        assertTrue(x.resource.modeCompletion.commitChange());
        mode.cancelRequest();
        var closing = x.flow.close(x.activation);
        assertEquals(0, x.resource.closes);
        assertEquals(ProtosFutureValue.State.PENDING, closing.state());
        x.resource.modeCompletion.succeeded();
        assertEquals(ProtosFutureValue.State.RESOLVED, mode.state());
        assertEquals(ProtosFutureValue.State.RESOLVED, closing.state());
        assertEquals(1, x.resource.closes);
    }

    private record Pending(long position, ProtosFileFlow.WriteCompletion completion) {}

    /** A writable resource whose completions the test delivers itself. */
    private static final class ControlledResource
            implements ProtosFileFlow.WritableResource,
                    ProtosFileFlow.SeekableResource,
                    ProtosFileFlow.SizedResource,
                    ProtosFileFlow.TruncatableResource,
                    ProtosFileFlow.SyncableResource,
                    ProtosFileFlow.TimestampResource,
                    ProtosFileFlow.ProfileResource,
                    ProtosFileFlow.StagedModeResource {
        final ArrayDeque<Pending> writes = new ArrayDeque<>();
        final List<Long> positions = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        volatile boolean failTimesAfterCommit;
        volatile boolean throwOnTimes;
        com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow.Profile profile;
        int profileCalls;
        int closes;
        ProtosFileFlow.ChangeCompletion modeCompletion;

        @Override
        public ProtosFileFlow.Cancellation profile(ProtosFileFlow.ProfileCompletion completion) {
            profileCalls++;
            completion.succeeded(profile);
            return () -> {};
        }

        @Override
        public boolean acceptsStagedMode(Object authority,
                com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow.StagingBinding binding) {
            return authority == this;
        }

        @Override
        public ProtosFileFlow.Cancellation setStagedMode(Object authority,
                com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow.StagingBinding binding,
                com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow.Profile selected,
                long mode, ProtosFileFlow.ChangeCompletion completion) {
            modeCompletion = completion;
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation setTimes(
                long accessedSeconds,
                long accessedNanoseconds,
                long modifiedSeconds,
                long modifiedNanoseconds,
                ProtosFileFlow.ChangeCompletion completion) {
            if (throwOnTimes) {
                throw new IllegalStateException("backend failure before any effect");
            }
            times.addAll(
                    List.of(accessedSeconds, accessedNanoseconds, modifiedSeconds, modifiedNanoseconds));
            if (!completion.commitChange()) {
                completion.failed();
            } else if (failTimesAfterCommit) {
                completion.failed();
            } else {
                completion.succeeded();
            }
            return () -> {};
        }

        @Override
        public synchronized ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            positions.add(position);
            writes.addLast(new Pending(position, completion));
            return () -> {};
        }

        synchronized long lastPosition() {
            return positions.get(positions.size() - 1);
        }

        @Override
        public ProtosFileFlow.Cancellation endPosition(
                ProtosFileFlow.IntegerCompletion completion) {
            completion.succeeded(23L);
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation size(
                ProtosFileFlow.IntegerCompletion completion) {
            completion.succeeded(23L);
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation truncate(
                long size, ProtosFileFlow.ChangeCompletion completion) {
            if (completion.commitChange()) {
                completion.succeeded();
            } else {
                completion.failed();
            }
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation sync(
                ProtosFileFlow.SyncCompletion completion) {
            if (completion.commitDurability()) {
                completion.succeeded();
            } else {
                completion.failed();
            }
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            closes++;
            completion.succeeded();
        }
    }

    private record Fixture(
            ProtosPrelude prelude,
            ProtosActivation activation,
            ControlledResource resource,
            ProtosObjectValue receiver,
            ProtosFileFlow flow) {
        static Fixture create() throws Exception {
            ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
            ProtosActivation activation = prelude.newModuleActivation();
            ControlledResource resource = new ControlledResource();
            ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
            ProtosFileFlow flow =
                    new ProtosFileFlow(
                            receiver,
                            new ProtosObjectValue(ProtosObjectValue.rootObject()),
                            activation,
                            resource,
                            new ProtosFileFlow.Capabilities(false, true, true, true, true, true));
            return new Fixture(prelude, activation, resource, receiver, flow);
        }

        ProtosFutureValue write(int... octets) {
            ProtosBytesValue bytes = new ProtosBytesValue(ProtosObjectValue.rootObject());
            for (int octet : octets) {
                bytes.indexedAdd(ProtosNumericValueSupport.octet(octet));
            }
            return flow.write(activation, bytes);
        }
    }
}
