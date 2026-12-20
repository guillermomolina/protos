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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosReplSelectorObservation;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.process.ProtosProcessExecutionHost;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.concurrent.locks.ReentrantLock;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Value;

/**
 * Current Truffle hosting placement for one semantic Protos Process.
 *
 * <p>Object identity here is deliberately not Process identity. The semantic Process remains the
 * supplied {@link ProtosProcessRuntime}; this wrapper only routes its host execution through one
 * multithread Polyglot Context and closes that Context after semantic Process termination. It
 * also owns the Process-local lazy foreign provider lifecycle; no foreign compartment or session
 * exists until an internal caller acquires one.
 */
public final class ProtosPolyglotProcessContext implements ProtosProcessExecutionHost {
    private final ProtosPolyglotRuntimeHost runtimeHost;
    private final ProtosProcessRuntime process;
    private final ProtosPolyglotExecutionContext context;
    private final ProtosForeignProviderProcessLifecycle foreignProviders;
    private volatile Throwable foreignCleanupFailure;
    /** The refusal recorded while external children of the Process are still in host custody. */
    private volatile Throwable externalCustodyRefusal;

    private final ProtosPasswordKdfCustody passwordKdfCustody;



    /**
     * D227-A1: admission shared by standalone persistent RootActor
     * evaluation and its completion observation. Not a cross-Actor lock.
     */
    private final ReentrantLock persistentRootActorGate =
            new ReentrantLock();

    /**
     * D228-A1: RootActor direct entries ({@code execute}, {@code executeFile},
     * {@code executeModuleSource}) currently in progress. Guarded by
     * {@link #persistentRootActorGate}, which is held only to update or read
     * it, never across execution. It is an observation barrier, not a
     * scheduling mechanism: direct entries are not serialized.
     */
    private int activeDirectRootEntries;

    /**
     * The scheduler the persistent CLI REPL attached this Process's RootActor to, or null when
     * this Process is not in persistent REPL placement. Written once under the gate.
     */
    private volatile ProtosActorScheduler replScheduler;

    /** Inert host presentation of one REPL submitted unit's terminal outcome. */
    public record ReplPresentation(String text, boolean guestError) {
        public ReplPresentation {
            Objects.requireNonNull(text, "text");
        }
    }

    ProtosPolyglotProcessContext(
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosProcessRuntime process,
            ProtosPolyglotExecutionContext context) {
        this.runtimeHost = Objects.requireNonNull(runtimeHost, "runtimeHost");
        this.process = Objects.requireNonNull(process, "process");
        this.passwordKdfCustody = ProtosPasswordKdfCustody.shared(
                this.process, runtimeHost::passwordKdfExecutorForRuntime);
        this.context = Objects.requireNonNull(context, "context");
        this.foreignProviders =
                new ProtosForeignProviderProcessLifecycle(
                        runtimeHost.foreignProvidersForRuntime(), process);
    }

    public ProtosExecutionOutcome execute(Source source, ProtosActivation activation) {
        return execute(source, activation, null);
    }

    /** Forwards an optional association of the initial application RootTask. */
    public ProtosExecutionOutcome execute(
            Source source, ProtosActivation activation, Consumer<ProtosTask> association) {
        Objects.requireNonNull(source, "source");
        requireActivationProcess(activation);
        boolean registered = beginDirectRootEntry(activation);
        try {
            return context.execute(source, activation, association);
        } finally {
            if (registered) {
                endDirectRootEntry();
            }
        }
    }

    public ProtosExecutionOutcome executeFile(
            Path path,
            CharSequence characters,
            ProtosActivation activation) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(characters, "characters");
        requireActivationProcess(activation);
        boolean registered = beginDirectRootEntry(activation);
        try {
            return context.executeFile(path, characters, activation);
        } finally {
            if (registered) {
                endDirectRootEntry();
            }
        }
    }

    public ProtosExecutionOutcome executeModuleSource(
            ProtosModuleSource source,
            ProtosActivation activation) {
        Objects.requireNonNull(source, "source");
        requireActivationProcess(activation);
        boolean registered = beginDirectRootEntry(activation);
        try {
            return context.executeModuleSource(source, activation);
        } finally {
            if (registered) {
                endDirectRootEntry();
            }
        }
    }

    /** Persistent top-level evaluation for REPL-like drivers inside this exact Process Context. */
    public Object evaluatePersistent(Source source, ProtosActivation activation) {
        Objects.requireNonNull(source, "source");
        requireActivationProcess(activation);
        requireNotReplPlaced();

        // Other Actors keep their existing independent execution path.
        if (activation.executionDomain()
                .currentActorForRuntime().orElse(null)
                != process.rootActorForRuntime()) {
            return context.evaluatePersistent(source, activation);
        }

        persistentRootActorGate.lock();
        try {
            return context.evaluatePersistent(source, activation);
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    /**
     * Places this Process in persistent CLI REPL mode before its first input: attaches the exact
     * RootActor once to the RuntimeHost's existing Actor scheduler, which then runs the
     * RootActor's eligible Tasks and runtime completions while the REPL awaits input. No carrier
     * starts until runnable work exists.
     */
    public void beginPersistentReplForRuntime(ProtosActivation activation) {
        requireActivationProcess(activation);
        ProtosActor root = process.rootActorForRuntime();
        if (activation.executionDomain().currentActorForRuntime().orElse(null) != root) {
            throw new IllegalArgumentException("REPL activation does not belong to the RootActor");
        }
        persistentRootActorGate.lock();
        try {
            if (replScheduler != null) {
                throw new IllegalStateException("Process is already in persistent REPL placement");
            }
            if (activeDirectRootEntries != 0
                    || root.bootstrapCustodyForRuntime().isPresent()
                    || !eligibleForPersistentLexicalObservation(activation)) {
                throw new IllegalStateException(
                        "RootActor is not available for persistent REPL placement");
            }
            ProtosActorScheduler scheduler = runtimeHost.actorSchedulerForRuntime();
            scheduler.attach(root);
            replScheduler = scheduler;
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    /** Whether {@link #beginPersistentReplForRuntime} placed this Process. */
    public boolean persistentReplPlacedForRuntime() {
        return replScheduler != null;
    }

    /**
     * Evaluates one persistent CLI REPL submitted unit. The persistent gate is its submission
     * custody until the final result, final guest Error or abandonment; it is not execution
     * authority, which each guest segment obtains from the scheduler. {@code render} and {@code
     * renderError} run under the final segment's admission in the entered Context and must
     * return inert text.
     */
    public ReplPresentation evaluatePersistentReplUnit(
            Source source,
            ProtosActivation activation,
            Function<Object, String> render,
            Function<ProtosSignalException, String> renderError) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(render, "render");
        Objects.requireNonNull(renderError, "renderError");
        requireActivationProcess(activation);
        ProtosActorScheduler scheduler = replScheduler;
        if (scheduler == null) {
            throw new IllegalStateException("Process is not in persistent REPL placement");
        }
        ProtosActor root = process.rootActorForRuntime();
        persistentRootActorGate.lock();
        try {
            return context.evaluatePersistentReplUnit(
                    source,
                    activation,
                    root,
                    scheduler,
                    value -> new ReplPresentation(render.apply(value), false),
                    error -> new ReplPresentation(renderError.apply(error), true),
                    this::replUnitMayContinue);
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    /**
     * Ends persistent REPL placement after the Process terminated and the RootActor holds no
     * more execution or cleanup custody; detaches it from the scheduler.
     */
    public void endPersistentReplForRuntime() {
        ProtosActorScheduler scheduler = replScheduler;
        if (scheduler != null) {
            scheduler.detach(process.rootActorForRuntime());
        }
    }

    private boolean replUnitMayContinue() {
        ProtosActor.LifecycleState state = process.rootActorForRuntime().lifecycleState();
        return process.lifecycleState() == ProtosProcessRuntime.LifecycleState.RUNNING
                && state != ProtosActor.LifecycleState.TERMINATING
                && state != ProtosActor.LifecycleState.TERMINATED;
    }

    private void requireNotReplPlaced() {
        if (replScheduler != null) {
            throw new IllegalStateException(
                    "a persistent REPL Process admits only its own submitted units");
        }
    }

    /**
     * D227-A1: read-only live lexical names for the standalone REPL.
     *
     * <p>The calling path must already own this REPL's activation.
     * Concurrent RootActor evaluation, Process termination and unavailable
     * Polyglot Contexts fail closed, without evaluating guest expressions.
     * No values, delegated names or other Actors are inspected.</p>
     */
    public List<String> tryObservePersistentLexicalNamesForRuntime(
            ProtosActivation activation) {
        if (activation == null || !persistentRootActorGate.tryLock()) {
            return List.of();
        }
        try {
            if (activeDirectRootEntries != 0
                    || !eligibleForPersistentLexicalObservation(activation)) {
                return List.of();
            }
            Optional<ProtosActorScheduler> scheduler = actorSchedulerForRuntime();
            if (scheduler.isEmpty()) {
                return List.of();
            }
            Optional<ProtosActorScheduler.ObservationPermit> admitted =
                    scheduler.orElseThrow().tryAcquireObservation(process.rootActorForRuntime());
            if (admitted.isEmpty()) {
                return List.of();
            }
            try (ProtosActorScheduler.ObservationPermit permit = admitted.orElseThrow()) {
                return context.callEntered(() -> {
                    if (!eligibleForPersistentLexicalObservation(activation)) {
                        return List.<String>of();
                    }
                    List<String> names = activation.observeCurrentLexicalNamesForRuntime();
                    return eligibleForPersistentLexicalObservation(activation)
                            ? names : List.<String>of();
                });
            }
        } catch (RuntimeException unavailable) {
            return List.of();
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    /**
     * D228-A1: names-only selector candidates for one parser-proven REPL receiver.
     *
     * <p>Both admissions are required and neither waits: the D227 persistent gate excludes
     * persistent RootActor evaluation, and the scheduler's exclusive observation permit excludes
     * RootActor segments. Inside the entered Context only the receiver binding is read; no guest
     * code is executed and no guest value escapes. Any failure yields an empty list.</p>
     */
    public List<ProtosReplSelectorObservation.Candidate> tryObservePersistentSelectorNamesForRuntime(
            ProtosActivation activation,
            ProtosReplSelectorObservation.Receiver receiver) {
        if (activation == null || receiver == null
                || !persistentRootActorGate.tryLock()) {
            return List.of();
        }
        try {
            if (activeDirectRootEntries != 0
                    || !eligibleForPersistentLexicalObservation(activation)) {
                return List.of();
            }
            Optional<ProtosActorScheduler> scheduler = actorSchedulerForRuntime();
            if (scheduler.isEmpty()) {
                return List.of();
            }
            Optional<ProtosActorScheduler.ObservationPermit> admitted =
                    scheduler.orElseThrow().tryAcquireObservation(process.rootActorForRuntime());
            if (admitted.isEmpty()) {
                return List.of();
            }
            try (ProtosActorScheduler.ObservationPermit permit = admitted.orElseThrow()) {
                return context.callEntered(() -> {
                    if (!eligibleForPersistentLexicalObservation(activation)) {
                        return List.<ProtosReplSelectorObservation.Candidate>of();
                    }
                    List<ProtosReplSelectorObservation.Candidate> candidates =
                            ProtosReplSelectorObservation.observe(activation, receiver);
                    return eligibleForPersistentLexicalObservation(activation)
                            ? candidates
                            : List.<ProtosReplSelectorObservation.Candidate>of();
                });
            }
        } catch (RuntimeException unavailable) {
            return List.of();
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    /**
     * Registers a RootActor direct entry; other Actors neither count nor take
     * the gate. The gate is held only for the update, so a running observation
     * delays the start of an entry only for its own bounded duration.
     *
     * @return whether exactly one registration was added
     */
    private boolean beginDirectRootEntry(ProtosActivation activation) {
        if (activation.executionDomain().currentActorForRuntime().orElse(null)
                != process.rootActorForRuntime()) {
            return false;
        }
        requireNotReplPlaced();
        persistentRootActorGate.lock();
        try {
            if (activeDirectRootEntries == Integer.MAX_VALUE) {
                throw new IllegalStateException("too many concurrent RootActor direct entries");
            }
            activeDirectRootEntries++;
            return true;
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    private void endDirectRootEntry() {
        persistentRootActorGate.lock();
        try {
            if (activeDirectRootEntries <= 0) {
                throw new IllegalStateException("unbalanced RootActor direct entry");
            }
            activeDirectRootEntries--;
        } finally {
            persistentRootActorGate.unlock();
        }
    }

    private boolean eligibleForPersistentLexicalObservation(
            ProtosActivation activation) {
        return process.lifecycleState()
                        == ProtosProcessRuntime.LifecycleState.RUNNING
                && process.rootActorForRuntime().lifecycleState()
                        == ProtosActor.LifecycleState.INITIALIZING
                && activation.executionDomain()
                        .currentActorForRuntime().orElse(null)
                        == process.rootActorForRuntime();
    }

    /**
     * Binds the module resolver private to this Process; consumed by {@link
     * ProtosContextBoundModuleResolver}. Must precede any guest execution that resolves modules.
     */
    void bindModuleResolver(ProtosModuleResolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        callForRuntime(
                () -> {
                    ProtosLanguageContext.current().bindModuleResolverForRuntime(resolver);
                    return null;
                });
    }

    private void requireActivationProcess(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        ProtosProcessRuntime activationProcess =
                activation.executionDomain()
                        .currentActorForRuntime()
                        .flatMap(actor -> actor.processForRuntime())
                        .orElse(null);
        if (activationProcess != process) {
            throw new IllegalArgumentException(
                    "entry activation belongs to another or unhosted Protos Process");
        }
    }

    /**
     * Internal PLAT053 boundary: returns the live session of the exact Actor/provider pair in this
     * Process, opening the Process compartment and the Actor session lazily on first use.
     */
    ProtosForeignProviderSessionBinding foreignSessionForRuntime(
            ProtosActor actor, ProtosForeignProviderId providerId) {
        return foreignProviders.sessionForRuntime(actor, providerId);
    }

    /** The immutable foreign provider registry of the RuntimeHost hosting this Process. */
    ProtosForeignProviderRegistry foreignProviderRegistryForRuntime() {
        return runtimeHost.foreignProvidersForRuntime();
    }

    /**
     * PERF033-A: prepares, inside this Process Context, the host executable presentation of an
     * exact source-backed Closure. {@link #asValueForRuntime} then binds it once as a {@link
     * Value} of this Context, so repeated {@code Value.execute()} crosses only the framework
     * host-to-guest boundary.
     */
    ProtosHostExecutableClosure prepareHostExecutableForRuntime(
            ProtosClosureValue closure, ProtosActivation caller) {
        return callForRuntime(() -> ProtosHostExecutableClosure.prepareForRuntime(closure, caller));
    }

    Value asValueForRuntime(ProtosHostExecutableClosure executable) {
        return context.asValueForRuntime(executable);
    }

    @Override
    public <T> T callForRuntime(Supplier<T> action) {
        return context.callEntered(Objects.requireNonNull(action, "action"));
    }

    @Override
    public Optional<ProtosActorScheduler> actorSchedulerForRuntime() {
        return Optional.of(runtimeHost.actorSchedulerForRuntime());
    }

    /**
     * The Task threads of this Process's Context. Only guest execution of this Process asks for
     * them, so the entered Context is its own.
     */
    @Override
    public Optional<ProtosTaskThreads> taskThreadsForRuntime() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        if (entered == null || entered.hostExecutionContextOrNullForRuntime() != context) {
            return Optional.empty();
        }
        return entered.hostedTaskThreadsForRuntime();
    }


    /**
     * I160: private per-Process admission to the host-owned KDF executor.
     *
     * <p>Actor identity is verified before admission. The Process retains
     * cancellation tickets only, never a public cryptographic capability.
     * The callback is a host-only handoff, not guest publication.
     */
    @Override
    public PasswordKdfAdmission submitPasswordKdfForRuntime(
            ProtosActor owner,
            byte[] normalizedPassword,
            byte[] salt,
            byte[] expectedTag,
            PasswordKdfCompletion completion) {
        return passwordKdfCustody.submitForRuntime(
                owner, normalizedPassword, salt, expectedTag, completion);
    }

    @Override
    public void actorTerminatedForRuntime(ProtosActor actor) {
        passwordKdfCustody.cancelActorForRuntime(actor);
        foreignProviders.actorTerminatedForRuntime(actor);
    }

    @Override
    public void processTerminatedForRuntime() {
        passwordKdfCustody.retireForRuntime();

        // D248-B: the Process-owned standalone Filesystem is revoked first, so no File of this
        // Process stays usable after its terminal boundary.
        Throwable filesystemFailure = runtimeHost.releaseProcessFilesystemForRuntime(process);
        // Process-owned provider resources disappear before the Process Context is released.
        Throwable foreignFailure = foreignProviders.closeForRuntime();
        if (filesystemFailure != null && foreignFailure != null) {
            filesystemFailure.addSuppressed(foreignFailure);
        }
        foreignCleanupFailure = filesystemFailure != null ? filesystemFailure : foreignFailure;
        // EXTERNAL_PROCESS.md §8: the Context refuses to close while a child it created is alive.
        // Committed launches are awaited, then every child still in custody (live, or exited
        // with endpoint handles still owned) is reclaimed with a bounded wait on this host
        // thread, outside every Actor turn and Process monitor. Without a grant nothing runs.
        // When reclamation is not established (a launch still committed, a child not reaped or
        // a handle release uncertain) the Process keeps its host custody and the Context is not
        // closed at all: Context.close would close it before reporting a live child, so a
        // refusal is recorded instead. Waiters observe it, the Context stays counted as active by
        // its host, and retryTerminalCloseForRuntime performs the real close once the custody is
        // discharged.
        if (!externalCustodyDischarged()) {
            IllegalStateException refusal =
                    new IllegalStateException(
                            "external children of the Process are still in host custody");
            if (context.refuseCloseForRuntime(refusal)) {
                externalCustodyRefusal = refusal;
                runtimeHost.registerRefusedProcessContextForRuntime(this);
                return;
            }
        }
        try {
            context.requestClose();
        } catch (RuntimeException | Error failure) {
            runtimeHost.recordContextCloseFailure(failure);
        }
    }

    private boolean externalCustodyDischarged() {
        return process.rootExecutionForRuntime().isEmpty()
                || process.reclaimExternalChildrenForHostClose(
                        ProtosProcessRuntime.HOST_CLOSE_CHILD_GRACE_MILLIS);
    }

    /**
     * Retries a close refused because of external custody: reclaims again with a bounded wait
     * and, only when every launch, child and transport is discharged, performs the first real
     * close of the Context. Runs on a host closing thread, never in an Actor turn.
     *
     * @return true when the Context is really closed
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    boolean retryTerminalCloseForRuntime() {
        if (context.closedForRuntime()) {
            return true;
        }
        Throwable refusal = externalCustodyRefusal;
        if (refusal == null || !externalCustodyDischarged()) {
            return false;
        }
        Throwable failure = context.closeAfterRefusalForRuntime();
        if (failure != null) {
            if (failure != refusal) {
                // Context.close itself failed after the custody was discharged: final.
                runtimeHost.recordContextCloseFailure(failure);
                runtimeHost.unregisterRefusedProcessContextForRuntime(this);
            }
            return false;
        }
        externalCustodyRefusal = null;
        runtimeHost.unregisterRefusedProcessContextForRuntime(this);
        return true;
    }

    /** True while the close is refused because external custody is outstanding. */
    boolean closeRefusedForExternalCustodyForRuntime() {
        return externalCustodyRefusal != null;
    }

    @Override
    public void awaitTerminalDispositionForRuntime() {
        Throwable failure = context.awaitCloseDispositionForRuntime();
        // A custody refusal belongs to this Context, which stays active and retryable; it is
        // reported to the caller but never recorded as a host-wide close failure.
        if (failure != null && failure != externalCustodyRefusal) {
            runtimeHost.recordContextCloseFailure(failure);
        }
        Throwable foreignFailure = foreignCleanupFailure;
        if (failure == null) {
            failure = foreignFailure;
        } else if (foreignFailure != null
                && !Arrays.asList(failure.getSuppressed()).contains(foreignFailure)) {
            failure.addSuppressed(foreignFailure);
        }
        if (failure != null) {
            throw new IllegalStateException(
                    "Polyglot Process Context failed to reach clean terminal disposition",
                    failure);
        }
    }

    Engine engineForTesting() {
        return context.engineForTesting();
    }

    ProtosLanguageContext currentLanguageContextForTesting() {
        return callForRuntime(ProtosLanguageContext::current);
    }

    int foreignProviderCompartmentCountForTesting() {
        return foreignProviders.compartmentCountForTesting();
    }

    int foreignProviderSessionCountForTesting() {
        return foreignProviders.sessionCountForTesting();
    }

    boolean isClosedForTesting() {
        return context.isClosedForTesting();
    }
}
