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

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.math.BigInteger;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Ordinary-object JVM representation of one Timing capability (TIMING.md).
 *
 * <p>The authority is one shared temporal domain: its provider, exact Process incarnation,
 * revocation state and bounded registration accounting. The root grant and every Actor-local
 * representation materialized by explicit {@code Actor.spawn} provisioning share it; each
 * representation is owned by exactly one Actor execution domain. None of this state lives in
 * Protos slots, and inherited structural operations never touch it.
 *
 * <p>Every pending timer or deadline observation is one {@link Operation}. Its outcome is selected
 * at most once under one arbitration monitor: its own for a timer, the source Future's existing
 * terminal-publication monitor for an observation, so admission, the source's original terminal
 * transition, expiry, cancellation and revocation are decided against each other there. A
 * selected outcome is published by the owning Actor through its targeted runtime completion;
 * host notifications only sample the temporal domain and select, and never run guest code.
 */
public final class ProtosTimingCapabilityValue extends ProtosObjectValue {
    /**
     * This implementation's bound on simultaneously retained registrations of one temporal domain
     * (TIMING.md §6). It is not a portable minimum or a language-visible constant.
     */
    public static final int MAX_REGISTRATIONS = 4096;

    /**
     * Host provider of one temporal domain. Trusted hosts may inject deterministic providers.
     * Implementations never run guest code.
     */
    public interface Provider {
        /** Exact elapsed nanoseconds since this domain's origin; null or negative is invalid. */
        BigInteger sample();

        /**
         * Requests one host notification after about {@code delayNanos} and answers its idempotent
         * cancellation. The notification may arrive early or late; it is always re-checked.
         */
        Runnable schedule(long delayNanos, Runnable notification);

        /** Largest single wait; a more distant deadline is re-established after each wait. */
        long maximumDelayNanos();

        /** Withdraws every host notification resource; idempotent. */
        void retire();
    }

    /**
     * Host-only inert spawn-delegation descriptor. It carries only the shared temporal domain and
     * the exact owning Process incarnation: no source Actor domain, slot or structural state. It
     * is not a Protos value and never reaches guest execution.
     */
    public static final class SpawnDelegation {
        private final Domain temporal;
        private final ProtosProcessRuntime process;

        private SpawnDelegation(Domain temporal, ProtosProcessRuntime process) {
            this.temporal = temporal;
            this.process = process;
        }
    }

    /** Failure selected before an operation exists or while deciding one; carries no trace. */
    public static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final ProtosCoreErrors.StandardError category;

        Refusal(ProtosCoreErrors.StandardError category) {
            super(null, null, false, false);
            this.category = category;
        }

        /** The standard Error category the caller reports. */
        public ProtosCoreErrors.StandardError category() {
            return category;
        }
    }

    /**
     * The shared temporal domain of one grant, guarded by its own monitor. Retirement and every
     * decision reading are serialized here, so retirement is one cutover: a reading either
     * precedes it, or reports it.
     */
    private static final class Domain {
        /** One temporal reading taken atomically with the retirement state; null if unestablished. */
        private record Reading(boolean retired, BigInteger sample) {}

        private final Provider provider;
        private final Set<Operation> live = new LinkedHashSet<>();
        private ProtosProcessRuntime owner;
        private boolean retired;
        private BigInteger last = BigInteger.ZERO;
        /** The single reading established at the retirement cutover; every later read answers it. */
        private Reading retirement;

        private Domain(Provider provider) {
            this.provider = provider;
        }

        /** An observation for a new admission or the synchronous operation; refused once retired. */
        synchronized BigInteger sample() {
            if (retired) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR);
            }
            BigInteger sample = sampleLocked();
            if (sample == null) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_ERROR);
            }
            return sample;
        }

        /**
         * A reading deciding an admitted operation. Before retirement it samples the provider;
         * after the cutover it answers the retained retirement reading without sampling again, so
         * every undecided operation is decided at the same frontier.
         */
        synchronized Reading read() {
            return retired ? retirement : new Reading(false, sampleLocked());
        }

        /**
         * One provider sample, under this monitor. Successive valid samples are nondecreasing; a
         * negative, decreasing, missing or failed sample cannot be established and answers null.
         */
        @TruffleBoundary
        private BigInteger sampleLocked() {
            BigInteger sample;
            try {
                sample = provider.sample();
            } catch (RuntimeException providerFailure) {
                sample = null;
            }
            if (sample != null && (sample.signum() < 0 || sample.compareTo(last) < 0)) {
                sample = null;
            }
            if (sample != null) {
                last = sample;
            }
            return sample;
        }

        synchronized void admit(Operation operation) {
            if (retired) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR);
            }
            if (live.size() >= MAX_REGISTRATIONS) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_CAPACITY_EXHAUSTED);
            }
            live.add(operation);
        }

        synchronized void release(Operation operation) {
            live.remove(operation);
        }

        @TruffleBoundary
        Runnable schedule(long delayNanos, Runnable notification) {
            synchronized (this) {
                if (retired) {
                    throw new Refusal(ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR);
                }
            }
            Runnable cancellation;
            try {
                cancellation = provider.schedule(delayNanos, notification);
            } catch (RuntimeException providerFailure) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_ERROR);
            }
            if (cancellation == null) {
                throw new Refusal(ProtosCoreErrors.StandardError.I_O_ERROR);
            }
            return cancellation;
        }

        long maximumDelayNanos() {
            long maximum;
            try {
                maximum = provider.maximumDelayNanos();
            } catch (RuntimeException providerFailure) {
                maximum = 0;
            }
            return maximum > 0 ? maximum : 1_000_000_000L;
        }

        synchronized boolean retired() {
            return retired;
        }

        /**
         * Host revocation. The irreversible cutover and its retained reading are established under
         * this monitor; when a final sample cannot be established, the last valid coordinate is
         * retained instead. The provider is withdrawn and the still-undecided operations decided
         * afterwards, outside it, because deciding an observation takes its source's monitor.
         */
        @TruffleBoundary
        void retire() {
            Operation[] remaining;
            synchronized (this) {
                if (retired) {
                    return;
                }
                BigInteger sample = sampleLocked();
                retirement = new Reading(true, sample != null ? sample : last);
                retired = true;
                remaining = live.toArray(new Operation[0]);
            }
            try {
                provider.retire();
            } catch (RuntimeException ignored) {
                // Revocation is unconditional; a failing provider cannot keep authority alive.
            }
            for (Operation operation : remaining) {
                operation.revoked();
            }
        }

        synchronized int liveCountForTesting() {
            return live.size();
        }
    }

    private final Domain temporal;
    /** Owning Actor domain of a delegated representation; null for the root grant. */
    private final ProtosActorExecutionDomain delegatedDomain;

    /** A root grant with a fresh temporal domain; it is bound to one Process before guest code. */
    public ProtosTimingCapabilityValue(ProtosPrelude prelude, Provider provider) {
        this(prelude, new Domain(Objects.requireNonNull(provider, "provider")), null);
    }

    private ProtosTimingCapabilityValue(
            ProtosPrelude prelude, Domain temporal, ProtosActorExecutionDomain delegatedDomain) {
        super(Objects.requireNonNull(prelude, "prelude").timingPrototypeForRuntime());
        this.temporal = temporal;
        this.delegatedDomain = delegatedDomain;
    }

    /** One-time host binding, before any initial guest expression. */
    void bindOwnerForRuntime(ProtosProcessRuntime process) {
        Objects.requireNonNull(process, "process");
        if (delegatedDomain != null) {
            throw new IllegalArgumentException("a delegated Timing representation cannot become a root grant");
        }
        synchronized (temporal) {
            if (temporal.retired || temporal.owner != null) {
                throw new IllegalArgumentException("Timing capability is retired or already owned");
            }
            temporal.owner = process;
        }
    }

    public Optional<ProtosProcessRuntime> ownerForRuntime() {
        synchronized (temporal) {
            return Optional.ofNullable(temporal.owner);
        }
    }

    /** Host revocation of the shared temporal domain, for every representation; idempotent. */
    public void retireForRuntime() {
        temporal.retire();
    }

    public boolean retiredForRuntime() {
        return temporal.retired();
    }

    /** Whether this representation is a root grant rather than an Actor-local derivation. */
    public boolean rootGrantForRuntime() {
        return delegatedDomain == null;
    }

    /** Side-effect-free test that {@code activation} runs in this representation's Actor domain. */
    public boolean ownedByForRuntime(ProtosActivation activation) {
        if (activation == null) {
            return false;
        }
        ProtosActorExecutionDomain owning = delegatedDomain;
        if (owning == null) {
            ProtosProcessRuntime owner = ownerForRuntime().orElse(null);
            owning = owner == null ? null : owner.rootActorForRuntime().executionDomain();
        }
        return owning != null && activation.executionDomain() == owning;
    }

    /** Synchronous observation; throws a {@link Refusal} naming the standard Error to signal. */
    public BigInteger sampleForRuntime() {
        requireLive();
        return temporal.sample();
    }

    /**
     * Admits {@code timing.atNanoseconds(deadline)}. An elapsed deadline answers an already
     * resolved Future without a registration; a pending one registers and arms one notification.
     */
    public ProtosFutureValue atForRuntime(ProtosActivation activation, BigInteger deadline) {
        requireLive();
        BigInteger now = temporal.sample();
        Operation timer = new Operation(temporal, activation, null, deadline);
        if (now.compareTo(deadline) >= 0) {
            timer.result.resolveRuntimeValue(ProtosNullValue.INSTANCE);
            return timer.result;
        }
        // From here the operation owns one registration slot and its release obligation.
        temporal.admit(timer);
        timer.start(now);
        return timer.result;
    }

    /**
     * Admits {@code timing.observeUntil(source, deadline)} under the source Future's monitor.
     * An immediately decidable observation answers an already terminal Future.
     */
    public ProtosFutureValue observeForRuntime(
            ProtosActivation activation, ProtosFutureValue source, BigInteger deadline) {
        requireLive();
        Operation observation = new Operation(temporal, activation, source, deadline);
        BigInteger now = source.admitTimedObservationForRuntime(observation);
        if (now != null) {
            observation.start(now);
        } else {
            observation.publishImmediately();
        }
        return observation.result;
    }

    private void requireLive() {
        ProtosProcessRuntime owner = ownerForRuntime().orElse(null);
        if (temporal.retired()
                || owner == null
                || owner.lifecycleState() != ProtosProcessRuntime.LifecycleState.RUNNING) {
            throw new Refusal(ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR);
        }
    }

    /**
     * Actor.spawn source stage: extracts the shared temporal domain into a fresh inert descriptor.
     * Reads no slot or structural state and never mutates this representation; a retired grant
     * or a domain or Process mismatch is rejected for the snapshot boundary.
     */
    public SpawnDelegation prepareSpawnDelegationForRuntime(ProtosActivation source) {
        if (!ownedByForRuntime(source)) {
            throw new IllegalArgumentException("Timing delegation belongs to another Actor domain");
        }
        if (source.executionDomain().currentActorForRuntime().isEmpty()) {
            throw new IllegalArgumentException("Timing delegation requires a source Actor");
        }
        ProtosProcessRuntime process =
                ProtosIoLifecycle.hostingProcessForRuntime(source.executionDomain()).orElse(null);
        if (process == null || process != ownerForRuntime().orElse(null)) {
            throw new IllegalArgumentException("Timing delegation crosses a Process boundary");
        }
        if (temporal.retired()) {
            throw new IllegalArgumentException("Timing capability is retired");
        }
        return new SpawnDelegation(temporal, process);
    }

    /**
     * Actor.spawn destination stage: one fresh slotless representation parented by the
     * destination Prelude's canonical Timing prototype, owned by the destination domain and
     * sharing the original temporal domain. Fails closed on a Process mismatch.
     */
    public static ProtosTimingCapabilityValue materializeSpawnDelegationForRuntime(
            SpawnDelegation descriptor, ProtosActivation destination) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(destination, "destination");
        if (destination.executionDomain().currentActorForRuntime().isEmpty()) {
            throw new IllegalStateException("Timing delegation requires a destination Actor");
        }
        ProtosProcessRuntime process =
                ProtosIoLifecycle.hostingProcessForRuntime(destination.executionDomain()).orElse(null);
        ProtosProcessRuntime owner;
        synchronized (descriptor.temporal) {
            owner = descriptor.temporal.owner;
        }
        if (process == null || process != descriptor.process || process != owner) {
            throw new IllegalStateException("Timing delegation crosses a Process boundary");
        }
        ProtosPrelude prelude =
                destination.prelude()
                        .orElseThrow(
                                () -> new IllegalStateException(
                                        "Timing delegation requires an owning Core prelude"));
        return new ProtosTimingCapabilityValue(
                prelude, descriptor.temporal, destination.executionDomain());
    }

    /** Retained registrations of the shared temporal domain; test evidence of release. */
    public int liveRegistrationCountForTesting() {
        return temporal.liveCountForTesting();
    }

    /**
     * Selects, under the source Future's monitor and immediately at its original terminal
     * transition, the outcome of every still-undecided observation registered on it. Each temporal
     * domain is read once, so observations sharing a domain see one publication coordinate. A
     * provider failure fails only the affected observations; a reading reporting retirement
     * applies the retirement rule. Answers the selected observations, whose publication is
     * requested after the monitor is released.
     */
    @TruffleBoundary
    static Operation[] selectAtSourceTerminal(
            List<Operation> observations,
            ProtosFutureValue.State terminal,
            Object value,
            ProtosObjectValue error) {
        Operation[] selected = new Operation[observations.size()];
        Domain[] domains = new Domain[observations.size()];
        Domain.Reading[] readings = new Domain.Reading[observations.size()];
        int read = 0;
        int count = 0;
        for (Operation observation : observations) {
            if (observation.state != Operation.PENDING) {
                continue;
            }
            Domain.Reading reading = null;
            for (int index = 0; index < read && reading == null; index++) {
                if (domains[index] == observation.temporal) {
                    reading = readings[index];
                }
            }
            if (reading == null) {
                reading = observation.temporal.read();
                domains[read] = observation.temporal;
                readings[read++] = reading;
            }
            int outcome = observation.decide(reading, Operation.MIRROR);
            if (outcome == Operation.MIRROR) {
                observation.selectMirrorLocked(terminal, value, error);
            } else {
                observation.selectLocked(outcome, null, null);
            }
            selected[count++] = observation;
        }
        if (count == selected.length) {
            return selected;
        }
        Operation[] trimmed = new Operation[count];
        System.arraycopy(selected, 0, trimmed, 0, count);
        return trimmed;
    }

    /**
     * One timer or deadline observation. Decision state, payload, notification handle and
     * registration custody are guarded by {@link #monitor()}. Its registration slot is released
     * exactly once, and only when both the outcome has been published, refused or discarded and
     * no host registration installation is outstanding.
     */
    static final class Operation {
        static final int PENDING = 0;
        static final int SELECTED = 1;
        static final int FINISHED = 2;

        /** Decision codes; NONE keeps waiting, MIRROR mirrors the source's terminal state. */
        static final int NONE = 0;
        static final int RESOLVE = 1;
        static final int FAIL = 2;
        static final int CANCEL = 3;
        static final int EXPIRE = 4;
        static final int PROVIDER_FAILURE = 5;
        static final int RETIRED = 6;
        static final int MIRROR = 7;

        private final Domain temporal;
        private final ProtosActivation activation;
        private final ProtosActorExecutionDomain actorDomain;
        private final ProtosFutureValue result;
        /** The observed Future, or null for a timer. */
        private final ProtosFutureValue source;
        private final BigInteger deadline;
        private int state = PENDING;
        private int outcome;
        private Object value;
        private ProtosObjectValue error;
        private Runnable notificationCancellation;
        private int generation;
        /** Outstanding host installations and withdrawals; the slot is retained until zero. */
        private int installing;
        private boolean custodyEnded;
        private boolean released;

        private Operation(
                Domain temporal,
                ProtosActivation activation,
                ProtosFutureValue source,
                BigInteger deadline) {
            this.temporal = temporal;
            this.activation = activation;
            this.actorDomain = activation.executionDomain();
            this.source = source;
            this.deadline = deadline;
            this.result = new ProtosFutureValue(
                    activation.prelude().orElseThrow().futurePrototype(), actorDomain);
            // Installed while the result is still private, so no cancellation can be lost; the
            // terminal transition clears it, so a completed result never retains this operation.
            result.attachCancellationProducer(this::cancellationRequested);
        }

        private Object monitor() {
            return source != null ? source : this;
        }

        /**
         * Classifies a reading: established expiry first, then retirement, then an unestablished
         * reading as provider failure; otherwise the caller's ordinary outcome.
         */
        int decide(Domain.Reading reading, int ordinary) {
            if (reading.sample() != null && reading.sample().compareTo(deadline) >= 0) {
                return source == null ? RESOLVE : EXPIRE;
            }
            if (reading.retired()) {
                return RETIRED;
            }
            return reading.sample() == null ? PROVIDER_FAILURE : ordinary;
        }

        /**
         * Called under the source Future's monitor with its current state. Answers the admission
         * coordinate when the observation must be registered on the pending source (its slot is
         * then owned); otherwise its outcome is selected and null is answered.
         */
        BigInteger admitUnderSourceMonitor(
                ProtosFutureValue.State sourceState, Object sourceValue, ProtosObjectValue sourceError) {
            BigInteger now = temporal.sample();
            if (now.compareTo(deadline) >= 0) {
                selectLocked(EXPIRE, null, null);
                return null;
            }
            if (sourceState != ProtosFutureValue.State.PENDING) {
                selectMirrorLocked(sourceState, sourceValue, sourceError);
                return null;
            }
            temporal.admit(this);
            return now;
        }

        void selectLocked(int selectedOutcome, Object selectedValue, ProtosObjectValue selectedError) {
            state = SELECTED;
            outcome = selectedOutcome;
            value = selectedValue;
            error = selectedError;
        }

        void selectMirrorLocked(
                ProtosFutureValue.State terminal, Object sourceValue, ProtosObjectValue sourceError) {
            switch (terminal) {
                case RESOLVED -> selectLocked(RESOLVE, sourceValue, null);
                case FAILED -> selectLocked(FAIL, null, sourceError);
                case CANCELLED -> selectLocked(CANCEL, null, null);
                case PENDING -> throw new IllegalStateException("a pending source cannot be mirrored");
            }
        }

        private void removeFromSourceLocked() {
            if (source != null) {
                source.removeTimedObservationForRuntime(this);
            }
        }

        /**
         * Registers the admitted pending result with its Actor, reconciles a termination cutover
         * already established (also for a domain without a bound Actor), then arms host work.
         */
        void start(BigInteger now) {
            actorDomain.registerActorNonTaskFutureForRuntime(result);
            if (actorTerminating()) {
                terminated();
                return;
            }
            arm(now);
        }

        private void arm(BigInteger now) {
            int armed;
            synchronized (monitor()) {
                if (state != PENDING) {
                    return;
                }
                armed = ++generation;
                installing++;
            }
            boolean selected = false;
            try {
                long delay =
                        deadline.subtract(now)
                                .min(BigInteger.valueOf(temporal.maximumDelayNanos()))
                                .longValue();
                Runnable cancellation = null;
                boolean refused = false;
                try {
                    cancellation = temporal.schedule(delay, () -> notified(armed));
                } catch (Refusal failure) {
                    refused = true;
                }
                boolean withdraw = false;
                synchronized (monitor()) {
                    if (refused) {
                        // Reconciled against the retirement frontier without a new sample: a lost
                        // race with retirement follows the retained retirement reading; an active
                        // failure is IOError. A stale generation never selects a failure for a
                        // newer registration.
                        if (state == PENDING && armed == generation) {
                            Domain.Reading retirement;
                            synchronized (temporal) {
                                retirement = temporal.retired ? temporal.retirement : null;
                            }
                            selectLocked(
                                    retirement != null ? decide(retirement, RETIRED) : PROVIDER_FAILURE,
                                    null,
                                    null);
                            removeFromSourceLocked();
                            selected = true;
                        }
                    } else if (state == PENDING && armed == generation) {
                        notificationCancellation = cancellation;
                    } else {
                        withdraw = true;
                    }
                }
                if (withdraw) {
                    cancelSafely(cancellation);
                }
            } finally {
                synchronized (monitor()) {
                    installing--;
                }
            }
            if (selected) {
                afterSelection();
            }
            releaseIfComplete();
        }

        /** Host notification: re-establishes the exact deadline before selecting or rearming. */
        @TruffleBoundary
        private void notified(int armed) {
            int selected;
            BigInteger now;
            synchronized (monitor()) {
                if (state != PENDING || armed != generation) {
                    return; // duplicate, stale or late notification
                }
                notificationCancellation = null;
                Domain.Reading reading = temporal.read();
                now = reading.sample();
                selected = decide(reading, NONE);
                if (selected != NONE) {
                    selectLocked(selected, null, null);
                    removeFromSourceLocked();
                }
            }
            if (selected != NONE) {
                afterSelection();
            } else {
                arm(now);
            }
        }

        /** Host revocation for an undecided operation: expiry if established, else IOLifecycleError. */
        void revoked() {
            synchronized (monitor()) {
                if (state != PENDING) {
                    return;
                }
                selectLocked(decide(temporal.read(), RETIRED), null, null);
                removeFromSourceLocked();
            }
            afterSelection();
        }

        /**
         * Producer side of ordinary cancellation and of the Actor termination cutover. Ordinary
         * cancellation needs an established reading; a failed one fails the operation with IOError.
         * Outcomes without an Error are settled at once; the others go through targeted publication.
         */
        @TruffleBoundary
        private void cancellationRequested() {
            if (actorTerminating()) {
                terminated();
                return;
            }
            int selected;
            synchronized (monitor()) {
                if (state != PENDING) {
                    return; // an irreversibly selected outcome is preserved
                }
                selected = decide(temporal.read(), CANCEL);
                selectLocked(selected, null, null);
                removeFromSourceLocked();
            }
            if (selected == CANCEL || selected == RESOLVE) {
                withdrawNotification();
                publish();
            } else {
                afterSelection();
            }
        }

        private boolean actorTerminating() {
            if (actorDomain.actorTerminationBegunForRuntime()) {
                return true;
            }
            ProtosActor actor = actorDomain.currentActorForRuntime().orElse(null);
            if (actor == null) {
                return false;
            }
            ProtosActor.LifecycleState lifecycle = actor.lifecycleState();
            return lifecycle == ProtosActor.LifecycleState.TERMINATING
                    || lifecycle == ProtosActor.LifecycleState.TERMINATED;
        }

        /**
         * Actor termination cutover: the still-pending result is cancelled even when an outcome
         * was already selected but not yet published, without any temporal reading; a terminal
         * result is never rewritten and the observed source is never touched.
         */
        private void terminated() {
            synchronized (monitor()) {
                if (state == PENDING) {
                    removeFromSourceLocked();
                }
                state = FINISHED;
                value = null;
                error = null;
            }
            withdrawNotification();
            result.cancelTerminal();
            endCustody();
        }

        /** After a host-side or source-side selection: withdraw the notification, then publish. */
        @TruffleBoundary
        void afterSelection() {
            withdrawNotification();
            try {
                actorDomain.enqueueTargetedFutureCompletionForRuntime(
                        result, this::publish, this::endCustody);
            } catch (IllegalStateException terminatingActor) {
                // The terminating Actor cancels the still-pending result through its producer.
                endCustody();
            }
        }

        /**
         * Invalidates the current notification generation and withdraws its installed handle. The
         * withdrawal is a host obligation: the slot stays accounted until it has completed.
         */
        private void withdrawNotification() {
            Runnable cancellation;
            synchronized (monitor()) {
                cancellation = notificationCancellation;
                notificationCancellation = null;
                generation++;
                if (cancellation != null) {
                    installing++;
                }
            }
            if (cancellation == null) {
                return;
            }
            try {
                cancelSafely(cancellation);
            } finally {
                synchronized (monitor()) {
                    installing--;
                }
            }
            releaseIfComplete();
        }

        /** Publishes an outcome selected at admission into the still-private fresh result. */
        void publishImmediately() {
            int selected;
            Object selectedValue;
            ProtosObjectValue selectedError;
            synchronized (monitor()) {
                state = FINISHED;
                selected = outcome;
                selectedValue = value;
                selectedError = error;
                value = null;
                error = null;
            }
            settle(selected, selectedValue, selectedError, false);
        }

        /**
         * Publishes the selected outcome. The payload is captured once under the monitor; the
         * Future's terminal state is then selected atomically with the Actor termination cutover.
         */
        private boolean publish() {
            int selected;
            Object selectedValue;
            ProtosObjectValue selectedError;
            synchronized (monitor()) {
                if (state != SELECTED) {
                    return false;
                }
                state = FINISHED;
                selected = outcome;
                selectedValue = value;
                selectedError = error;
                value = null;
                error = null;
            }
            boolean published = settle(selected, selectedValue, selectedError, true);
            endCustody();
            return published;
        }

        private boolean settle(
                int selected, Object selectedValue, ProtosObjectValue selectedError, boolean guarded) {
            ProtosFutureValue.State terminal;
            Object resolved = null;
            ProtosObjectValue failed = null;
            switch (selected) {
                case RESOLVE -> {
                    terminal = ProtosFutureValue.State.RESOLVED;
                    resolved = selectedValue == null ? ProtosNullValue.INSTANCE : selectedValue;
                }
                case CANCEL -> terminal = ProtosFutureValue.State.CANCELLED;
                case FAIL -> {
                    terminal = ProtosFutureValue.State.FAILED;
                    failed = selectedError;
                }
                default -> {
                    terminal = ProtosFutureValue.State.FAILED;
                    failed = ProtosCoreErrors.newOccurrence(activation, switch (selected) {
                        case EXPIRE -> ProtosCoreErrors.StandardError.DEADLINE_EXCEEDED;
                        case RETIRED -> ProtosCoreErrors.StandardError.I_O_LIFECYCLE_ERROR;
                        default -> ProtosCoreErrors.StandardError.I_O_ERROR;
                    });
                }
            }
            return guarded
                    ? result.settleUnlessTerminatingForRuntime(terminal, resolved, failed)
                    : result.settleRuntimeForRuntime(terminal, resolved, failed);
        }

        /** The outcome was published, refused or discarded; release once installation is idle. */
        private void endCustody() {
            synchronized (monitor()) {
                custodyEnded = true;
            }
            releaseIfComplete();
        }

        private void releaseIfComplete() {
            boolean release;
            synchronized (monitor()) {
                release = custodyEnded && installing == 0 && !released;
                if (release) {
                    released = true;
                }
            }
            if (release) {
                temporal.release(this);
            }
        }

        private static void cancelSafely(Runnable cancellation) {
            try {
                cancellation.run();
            } catch (RuntimeException ignored) {
                // Cancellation is best effort; a late notification is discarded by generation.
            }
        }
    }
}
