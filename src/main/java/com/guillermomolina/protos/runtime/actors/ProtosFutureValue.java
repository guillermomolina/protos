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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Actor-domain Future state machine. Terminal state and waiter registration share one monitor. */
public final class ProtosFutureValue extends ProtosObjectValue {
    public enum State { PENDING, RESOLVED, FAILED, CANCELLED }

    @FunctionalInterface
    public interface Observer { void terminal(ProtosFutureValue future); }

    /** Producer-side cancellation bridge for pending work that is not backed by a Task. */
    @FunctionalInterface
    public interface CancellationProducer { void cancellationRequested(); }

    static final class RuntimeHandoffCandidate {
        private final Waiter waiter;

        private RuntimeHandoffCandidate(Waiter waiter) {
            this.waiter = Objects.requireNonNull(waiter, "waiter");
        }

        ProtosTask task() {
            return waiter.task;
        }

        ProtosTask.WaitDependency dependency() {
            return waiter;
        }

        boolean readyForHandoff() {
            return waiter.soleTerminalWaiter && waiter.resumeAccepted;
        }
    }

    private final ProtosActorExecutionDomain domain;
    private State state = State.PENDING;
    private Object value;
    private ProtosObjectValue error;
    private ProtosTask producerTask;
    private ProtosActivation producerActivation;
    private CancellationProducer cancellationProducer;
    private ProtosFutureValue adoptedSource;
    private Observer adoptedObserver;
    private final List<Waiter> waiters = new ArrayList<>();
    private final ArrayList<Observer> observers = new ArrayList<>();
    /**
     * Pending Timing deadline observations of this Future, allocated only when one is admitted.
     * They are decided under this monitor at the original terminal transition.
     */
    private ArrayList<ProtosTimingCapabilityValue.Operation> timedObservations;

    public ProtosFutureValue(ProtosObjectValue futurePrototype, ProtosActorExecutionDomain domain) {
        super(Objects.requireNonNull(futurePrototype, "futurePrototype"));
        this.domain = Objects.requireNonNull(domain, "domain");
    }

    public ProtosActorExecutionDomain domain() { return domain; }
    public synchronized State state() { return state; }
    public synchronized boolean isPending() { return state == State.PENDING; }
    public synchronized Optional<Object> resolvedValue() { return state == State.RESOLVED ? Optional.of(value) : Optional.empty(); }
    public synchronized Optional<ProtosObjectValue> failedError() { return state == State.FAILED ? Optional.of(error) : Optional.empty(); }
    public synchronized Optional<ProtosTask> producerTask() { return Optional.ofNullable(producerTask); }

    public synchronized void attachProducerTask(ProtosTask task, ProtosActivation activation) {
        Objects.requireNonNull(task, "task");
        if (task.owner() != domain) throw new IllegalArgumentException("Future producer belongs to another Actor domain");
        if (producerTask != null && producerTask != task) throw new IllegalStateException("Future already has a producer task");
        producerTask = task;
        producerActivation = Objects.requireNonNull(activation, "activation");
    }

    public synchronized void attachCancellationProducer(CancellationProducer producer) {
        Objects.requireNonNull(producer, "producer");
        if (producerTask != null) throw new IllegalStateException("Task-backed Future already owns cancellation");
        if (cancellationProducer != null && cancellationProducer != producer)
            throw new IllegalStateException("Future already has a cancellation producer");
        cancellationProducer = producer;
    }

    public synchronized ProtosActivation producerActivation() {
        if (producerActivation == null) throw new IllegalStateException("Future has no producer activation");
        return producerActivation;
    }

    /** First-terminal-wins ordinary-value resolution, including canonical semantic null. */
    public boolean resolve(Object result, ProtosActivation activation) {
        Objects.requireNonNull(result, "result");
        if (result instanceof ProtosFutureValue source) return adopt(source, activation);
        return transition(State.RESOLVED, result, null);
    }

    /** Runtime-only non-adopting completion used by lifecycle observations. */
    boolean resolveRuntimeValue(Object result) {
        Objects.requireNonNull(result, "result");
        if (result instanceof ProtosFutureValue) {
            throw new IllegalArgumentException("runtime lifecycle result cannot adopt a Future");
        }
        return transition(State.RESOLVED, result, null);
    }

    public boolean fail(ProtosObjectValue failure) {
        return transition(State.FAILED, null, Objects.requireNonNull(failure, "failure"));
    }

    public boolean cancelRequest() {
        ProtosTask producer;
        CancellationProducer cancellation;
        synchronized (this) {
            if (state != State.PENDING) return false;
            producer = producerTask;
            cancellation = cancellationProducer;
        }
        if (producer != null) {
            producer.requestCancellation();
            return true;
        }
        if (cancellation != null) {
            cancellation.cancellationRequested();
            return true;
        }
        return transition(State.CANCELLED, null, null);
    }

    public boolean cancelTerminal() { return transition(State.CANCELLED, null, null); }

    public Object observeValue(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);

        State snapshot;
        Object resolved;
        ProtosObjectValue failed;
        synchronized (this) {
            snapshot = state;
            resolved = value;
            failed = error;
        }

        if (snapshot == State.PENDING) {
            if (activation.task().isEmpty()
                    && domain.hostEntryExtentForRuntime()
                            == ProtosActorExecutionDomain.HostEntryExtent.SYNCHRONOUS) {
                /*
                 * PLAT054-3E2: a foreign callback inside a host entry rejects an actual
                 * suspension before any wait is installed (FUTURES_AND_TASKS.md, Synchronous
                 * foreign callbacks and the current Task).
                 */
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }
            throw new IllegalStateException(
                    "pending Future.value() requires the C-prime continuation entry");
        }
        return observedTerminalValue(
                activation,
                snapshot,
                resolved,
                failed);
    }

    /**
     * Runtime-only PLAT019 observation entry for a Task-backed C-prime caller.
     *
     * <p>This preserves the same Future monitor, private {@link Waiter}, terminal
     * transition and Error rules as {@link #observeValue(ProtosActivation)}. If
     * the Future is terminal, the result/Error is observed synchronously. If it
     * is pending, exactly one ordinary Waiter is registered atomically with the
     * pending-state observation and handed to the supplied backend factory
     * together with a logical resumer. The factory may package those two values
     * into the backend-private suspension transport selected by PLAT019.
     *
     * <p>The logical resumer re-observes only this exact registered waiter. It
     * never creates a second waiter and never re-enters the original native
     * Java activation.
     */
    public Object observeValueForContinuationForRuntime(
            ProtosActivation activation,
            BiFunction<
                            ProtosTask.WaitDependency,
                            Supplier<Object>,
                            Object>
                    pendingFactory) {
        Objects.requireNonNull(
                activation,
                "activation");
        Objects.requireNonNull(
                pendingFactory,
                "pendingFactory");
        requireDomain(activation);

        State snapshot;
        Object resolved;
        ProtosObjectValue failed;
        Waiter pendingWaiter = null;

        synchronized (this) {
            snapshot = state;
            resolved = value;
            failed = error;
            if (snapshot == State.PENDING) {
                ProtosTask task =
                        activation.task()
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "pending Future.value() continuation requires an Actor-local task execution"));
                pendingWaiter =
                        new Waiter(
                                this,
                                task);
                waiters.add(pendingWaiter);
            }
        }

        if (pendingWaiter == null) {
            return observedTerminalValue(
                    activation,
                    snapshot,
                    resolved,
                    failed);
        }

        Waiter registeredWaiter = pendingWaiter;
        try {
            return Objects.requireNonNull(
                    pendingFactory.apply(
                            registeredWaiter,
                            () ->
                                    resumeValueAfterContinuationWaitForRuntime(
                                            activation,
                                            registeredWaiter)),
                    "pending Future.value() continuation factory returned null");
        } catch (RuntimeException | Error factoryFailure) {
            synchronized (this) {
                waiters.remove(registeredWaiter);
            }
            throw factoryFailure;
        }
    }

    private Object resumeValueAfterContinuationWaitForRuntime(
            ProtosActivation activation,
            Waiter waiter) {
        Objects.requireNonNull(
                activation,
                "activation");
        Objects.requireNonNull(
                waiter,
                "waiter");
        requireDomain(activation);

        ProtosTask task =
                activation.task()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Future.value() continuation resumed without an Actor-local task"));

        State snapshot;
        Object resolved;
        ProtosObjectValue failed;
        synchronized (this) {
            if (waiter.future != this
                    || waiter.task != task) {
                throw new IllegalStateException(
                        "Future.value() continuation waiter does not belong to this observation");
            }

            /*
             * A normal terminal transition already cleared this waiter before
             * making it ready. Removal is intentionally idempotent so the same
             * code also covers an implementation-visible ready-before-capture
             * race.
             */
            waiters.remove(waiter);
            snapshot = state;
            resolved = value;
            failed = error;
        }

        if (snapshot == State.PENDING) {
            throw new IllegalStateException(
                    "Future.value() continuation resumed before Future terminalization");
        }
        return observedTerminalValue(
                activation,
                snapshot,
                resolved,
                failed);
    }

    private static Object observedTerminalValue(
            ProtosActivation activation,
            State snapshot,
            Object resolved,
            ProtosObjectValue failed) {
        return switch (snapshot) {
            case RESOLVED -> resolved;
            case FAILED -> throw ProtosCoreErrors.signal(
                    activation,
                    failed);
            case CANCELLED -> throw ProtosCoreErrors.signal(
                    activation,
                    ProtosCoreErrors.newOccurrence(
                            activation,
                            ProtosCoreErrors.StandardError.CANCELLED));
            case PENDING -> throw new AssertionError(
                    "pending Future observation reached terminal projection");
        };
    }

    public void observe(Observer observer) {
        Objects.requireNonNull(observer, "observer");
        boolean callNow;
        synchronized (this) {
            callNow = state != State.PENDING;
            if (!callNow) observers.add(observer);
        }
        if (callNow) observer.terminal(this);
    }

    /** Registered, not yet notified observers; test evidence that waits release their observer. */
    public synchronized int observerCountForTesting() {
        return observers.size();
    }

    /** Registered, not yet woken waiters; test evidence that waits release their waiter. */
    public synchronized int waiterCountForTesting() {
        return waiters.size();
    }

    public synchronized void removeObserver(Observer observer) {
        for (int index = 0; index < observers.size(); index++) {
            if (observers.get(index) == observer) {
                observers.remove(index);
                return;
            }
        }
    }

    /**
     * Runtime-only Timing admission. Under this Future's monitor the observation reads the current
     * state and either selects its outcome or is registered atomically with the observed pending
     * state, so a concurrent terminal transition accounts for it exactly once.
     *
     * @return the admission coordinate when the observation was registered on this pending
     *     Future, or null when its outcome was selected immediately
     */
    java.math.BigInteger admitTimedObservationForRuntime(
            ProtosTimingCapabilityValue.Operation observation) {
        Objects.requireNonNull(observation, "observation");
        synchronized (this) {
            java.math.BigInteger admitted = observation.admitUnderSourceMonitor(state, value, error);
            if (admitted != null) {
                if (timedObservations == null) {
                    timedObservations = new ArrayList<>(1);
                }
                timedObservations.add(observation);
            }
            return admitted;
        }
    }

    /** Removes exactly one registered Timing observation; other observers are untouched. */
    synchronized void removeTimedObservationForRuntime(ProtosTimingCapabilityValue.Operation observation) {
        if (timedObservations == null) {
            return;
        }
        for (int index = 0; index < timedObservations.size(); index++) {
            if (timedObservations.get(index) == observation) {
                timedObservations.remove(index);
                break;
            }
        }
        if (timedObservations.isEmpty()) {
            timedObservations = null;
        }
    }

    /** Registered, undecided Timing observations; test evidence of registration release. */
    public synchronized int timedObservationCountForTesting() {
        return timedObservations == null ? 0 : timedObservations.size();
    }

    /**
     * Runtime-only publication of a Timing outcome by its owning Actor domain. The terminal state
     * is selected only while that Actor (or, without a bound Actor, its execution domain) has not
     * begun termination, under the existing lifecycle monitor that orders the termination cutover,
     * so the lifecycle check and the state selection are one atomic step. A refused publication
     * leaves this Future pending with its cancellation producer for the cutover to cancel.
     */
    boolean settleUnlessTerminatingForRuntime(
            State terminal, Object resolved, ProtosObjectValue failed) {
        requireRuntimeTerminal(terminal, resolved);
        ProtosActor actor = domain.currentActorForRuntime().orElse(null);
        return transition(actor != null ? actor : domain, terminal, resolved, failed);
    }

    /** Runtime-only, non-adopting terminal transition of a still-private Timing result. */
    boolean settleRuntimeForRuntime(State terminal, Object resolved, ProtosObjectValue failed) {
        requireRuntimeTerminal(terminal, resolved);
        return transition(terminal, resolved, failed);
    }

    private static void requireRuntimeTerminal(State terminal, Object resolved) {
        if (terminal == State.PENDING) {
            throw new IllegalArgumentException("a pending state is not terminal");
        }
        if (resolved instanceof ProtosFutureValue) {
            throw new IllegalArgumentException("runtime Timing result cannot adopt a Future");
        }
    }

    public void requireDomain(ProtosActivation activation) {
        if (activation.executionDomain() != domain) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
    }

    private boolean adopt(ProtosFutureValue source, ProtosActivation activation) {
        Objects.requireNonNull(source, "source");
        requireDomain(activation);
        if (source.domain != domain) throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        if (source == this || source.adoptionReaches(this)) {
            return fail(ProtosCoreErrors.newOccurrence(activation, ProtosCoreErrors.StandardError.FUTURE_RESOLUTION_CYCLE));
        }
        synchronized (this) {
            if (state != State.PENDING) return false;
            adoptedSource = source;
        }
        Observer observer = ignored -> mirrorAdopted(source);
        synchronized (this) { if (state == State.PENDING) adoptedObserver = observer; }
        source.observe(observer);
        synchronized (this) {
            if (state != State.PENDING) source.removeObserver(observer);
        }
        return true;
    }

    private boolean adoptionReaches(ProtosFutureValue target) {
        // Visited chain compared by identity only; a revisit means the chain is cyclic.
        ArrayList<ProtosFutureValue> seen = new ArrayList<>();
        ProtosFutureValue current = this;
        while (current != null && !visitedByIdentity(seen, current)) {
            seen.add(current);
            if (current == target) return true;
            synchronized (current) { current = current.adoptedSource; }
        }
        return false;
    }

    private static boolean visitedByIdentity(ArrayList<ProtosFutureValue> seen, ProtosFutureValue candidate) {
        for (int i = 0; i < seen.size(); i++) {
            if (seen.get(i) == candidate) return true;
        }
        return false;
    }

    private void mirrorAdopted(ProtosFutureValue source) {
        State s; Object v; ProtosObjectValue e;
        synchronized (source) { s=source.state; v=source.value; e=source.error; }
        switch (s) {
            case RESOLVED -> transition(State.RESOLVED, v, null);
            case FAILED -> transition(State.FAILED, null, e);
            case CANCELLED -> transition(State.CANCELLED, null, null);
            case PENDING -> { }
        }
    }

    synchronized RuntimeHandoffCandidate targetedHandoffCandidateForRuntime() {
        if (state != State.PENDING || waiters.size() != 1) {
            return null;
        }
        return new RuntimeHandoffCandidate(waiters.get(0));
    }

    private boolean transition(State terminal, Object resolved, ProtosObjectValue failed) {
        return transition(this, terminal, resolved, failed);
    }

    /**
     * The single authoritative terminal transition. {@code lifecycle} is this Future for an
     * ordinary transition (the outer monitor is then reentrant), or the owning Actor, or an
     * Actor-less execution domain, whose existing monitor orders the termination cutover for a
     * Timing publication. Registered Timing observations are decided immediately at the state
     * change, before notification snapshots are prepared; every notification runs afterwards,
     * outside every monitor.
     */
    private boolean transition(
            Object lifecycle, State terminal, Object resolved, ProtosObjectValue failed) {
        Waiter[] wake;
        Observer[] notify;
        ProtosFutureValue adoptionSource;
        Observer adoptionObserver;
        ProtosTimingCapabilityValue.Operation[] timed = null;
        synchronized (lifecycle) {
            if (lifecycle != this && terminationBegun(lifecycle)) return false;
            synchronized (this) {
                if (state != State.PENDING) return false;
                state = terminal;
                value = resolved;
                error = failed;
                // A terminal Future retains no producer, so no completed operation is kept alive.
                cancellationProducer = null;
                if (timedObservations != null) {
                    timed = ProtosTimingCapabilityValue.selectAtSourceTerminal(
                            timedObservations, terminal, resolved, failed);
                    timedObservations = null;
                }
                adoptionSource = adoptedSource;
                adoptionObserver = adoptedObserver;
                adoptedSource = null;
                adoptedObserver = null;
                wake = new Waiter[waiters.size()];
                for (int index = 0; index < wake.length; index++) {
                    wake[index] = waiters.get(index);
                }
                waiters.clear();
                notify = new Observer[observers.size()];
                for (int index = 0; index < notify.length; index++) {
                    notify[index] = observers.get(index);
                }
                observers.clear();
            }
        }
        if (adoptionSource != null && adoptionObserver != null) adoptionSource.removeObserver(adoptionObserver);
        boolean soleWaiter = wake.length == 1;
        for (Waiter waiter : wake) waiter.ready(soleWaiter);
        for (Observer observer : notify) observer.terminal(this);
        if (timed != null) {
            for (ProtosTimingCapabilityValue.Operation observation : timed) observation.afterSelection();
        }
        return true;
    }

    private static boolean terminationBegun(Object lifecycle) {
        if (lifecycle instanceof ProtosActor actor) {
            ProtosActor.LifecycleState current = actor.lifecycleState();
            return current == ProtosActor.LifecycleState.TERMINATING
                    || current == ProtosActor.LifecycleState.TERMINATED;
        }
        return ((ProtosActorExecutionDomain) lifecycle).actorTerminationBegunForRuntime();
    }

    private static final class Waiter implements ProtosTask.WaitDependency {
        private final ProtosFutureValue future;
        private final ProtosTask task;
        private volatile boolean ready;
        private volatile boolean soleTerminalWaiter;
        private volatile boolean resumeAccepted;

        private Waiter(ProtosFutureValue future, ProtosTask task) {
            this.future = future;
            this.task = task;
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        void ready(boolean soleTerminalWaiter) {
            ready = true;
            this.soleTerminalWaiter = soleTerminalWaiter;
            resumeAccepted = task.resume(this);
        }

        @Override
        public void waitingTaskCancelled(ProtosTask cancelled) {
            synchronized (future) {
                future.waiters.remove(this);
            }
        }
    }
}
