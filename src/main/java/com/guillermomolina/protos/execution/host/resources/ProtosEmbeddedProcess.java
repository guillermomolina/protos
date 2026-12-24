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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain.HostEntryExtent;
import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosTaskThreads;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosExecutionAbandoned;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosClockCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.process.ProtosProcessExecutionHost;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.TruffleSafepoint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * PLAT054 standard Polyglot embedding: the at-most-one Protos Process of one Polyglot Context.
 *
 * <p>It is created lazily by the first valid host evaluation ({@code PROCESS_IO.md}, Standard
 * Polyglot embedding bootstrap and authority) and reuses the ordinary standalone bootstrap: Core
 * from the resolved Core root (see {@link #resolveCoreRoot}), {@link ProtosStandaloneProcessBootstrap} for the Process and its
 * RootActor, and arguments, environment, and standard streams taken from the embedding {@link
 * TruffleLanguage.Env}. It grants the default Filesystem only when the Context effectively allows
 * file access, through a {@link ProtosEmbeddedFilesystemCustody} based on the Context working
 * directory within the configured provider (an unsafe base aborts the bootstrap), and the default
 * Network only when the Context effectively allows socket access, through a lazily activated
 * {@link ProtosEmbeddedNetworkCustody}; both are retired with the Process and the Context. It is
 * its own {@link
 * ProtosProcessExecutionHost}: the Polyglot Context the host already owns is the only execution
 * placement, so entering never opens another Context.
 *
 * <p>Host entries ({@link #evaluate}, binding reads, and host Closure execution) are RootActor
 * turns. An unsafe concurrent entry is rejected by {@link #enterRootActor} instead of waiting: no
 * universal call gate serializes host calls. An unhandled Error that ends an outermost entry fails
 * the RootActor and therefore terminates the Process ({@code ACTORS.md} §24C/§32); the Process is
 * never recreated in the same Context.
 *
 * <p>Host evaluations have no importable module identity. The module resolver serves {@code std:}
 * modules and, when the host installed one through {@link ProtosEmbeddedModules}, the {@code app:}
 * entries of the Context's application module catalog (PLAT055); the same resolver serves both
 * {@code import} and {@code Actor.spawn}.
 * Actor carriers are polyglot threads: when the Context does not allow thread creation, a spawned
 * Actor is terminated after its creation cutover rather than failing {@code spawn}.
 */
final class ProtosEmbeddedProcess implements ProtosProcessExecutionHost {
    /** Distribution layout below a Protos home: the same convention as {@code PROTOS_HOME}. */
    private static final String HOME_CORE_DIRECTORY = "protos/lib/core";

    private static final String CORE_MARKER = "Context.protos";

    private final ProtosLanguageContext owner;
    private final ProtosProcessRuntime process;
    private final ProtosPrelude prelude;
    private final ProtosActor rootActor;
    private final Path coreRoot;
    /* Present exactly when the initial module received the default Filesystem. */
    private final ProtosEmbeddedFilesystemCustody filesystemCustody;
    /* Present exactly when the initial module received the default Network. */
    private final ProtosEmbeddedNetworkCustody networkCustody;
    private final AtomicReference<Thread> entryOwner = new AtomicReference<>();
    /* Written only by the thread that holds entryOwner. */
    private int entryDepth;
    /* The first entry consumes the bootstrap activation; later entries get fresh moduleContexts. */
    private ProtosActivation pendingInitialActivation;
    private volatile ProtosObjectValue selectedModuleContext;
    /*
     * Set once the Process stops admitting host entries (a fatal entry, Process termination, or
     * Context finalization). A plain volatile read keeps the per-call liveness check off the
     * Process monitor.
     */
    private volatile boolean stopped;
    private ProtosEmbeddedCarrierPool actorCarrierPool;
    private ProtosTaskThreads taskThreads;
    private ProtosEmbeddedParallelCarriers parallelCarriers;
    private ProtosActorScheduler actorScheduler;
    private final ProtosPasswordKdfCustody passwordKdfCustody;

    private ProtosEmbeddedProcess(
            ProtosLanguageContext owner,
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosPrelude prelude,
            Path coreRoot,
            ProtosEmbeddedFilesystemCustody filesystemCustody,
            ProtosEmbeddedNetworkCustody networkCustody) {
        this.owner = owner;
        this.coreRoot = coreRoot;
        this.filesystemCustody = filesystemCustody;
        this.networkCustody = networkCustody;
        this.process = bootstrap.process();
        this.passwordKdfCustody = ProtosPasswordKdfCustody.owned(this.process);
        this.prelude = prelude;
        this.rootActor = process.rootActorForRuntime();
        // A suspendible entry waits in place on its own host thread.
        rootActor
                .executionDomain()
                .swapHostEntryWaitForRuntime(ProtosHostEntrySuspension.embeddedEntryWait(this));
        this.pendingInitialActivation = bootstrap.activation();
    }

    /**
     * Bootstraps Core, the Process, and its RootActor inside the entered owning Context. Must be
     * called with the owning Context entered; a failure leaves no Process behind.
     */
    @TruffleBoundary
    static ProtosEmbeddedProcess bootstrap(ProtosLanguageContext owner) {
        Objects.requireNonNull(owner, "owner");
        TruffleLanguage.Env env = owner.env();
        /*
         * Embedding filesystem grant and base: the effective file authorization is the grant, and
         * an unsafe base aborts here, before anything else is created. Socket and thread
         * permissions are deliberately not consulted. Provisioning holds only the base.
         */
        ProtosEmbeddedFilesystemCustody filesystemCustody =
                ProtosEmbeddedFilesystemCustody.provisionOrNull(env);
        Path coreRoot = resolveCoreRoot(owner);
        ProtosModuleResolver resolver =
                ProtosApplicationModuleResolver.over(
                        owner.applicationModulesForBootstrap(),
                        new ProtosStandardLibraryModuleResolver(coreRoot.getParent()));
        ProtosPrelude prelude;
        try {
            prelude = new ProtosCoreBootstrap().bootstrap(coreRoot, resolver);
        } catch (IOException failure) {
            throw new ProtosEmbeddingException(
                    "Protos Core bootstrap failed from " + coreRoot + ": " + failure.getMessage());
        }
        ProtosEncodingValue utf8 = ProtosStandaloneHostedExecution.utf8(prelude);
        /*
         * HOST-NET-1: the effective socket authorization, after every Context restriction, is the
         * grant. Truffle's socket permission is all-or-nothing, which the NIO backend represents
         * exactly. Thread-creation and file permissions are deliberately not consulted (HOST-NET-2).
         */
        /*
         * D223-A1: the standard embedding defines no Resolver grant. Socket authorization and every
         * other Context permission deliberately confer none, so the initial resolver slot stays
         * absent and no Resolver custody exists to retire.
         */
        ProtosEmbeddedNetworkCustody networkCustody =
                env.isSocketIOAllowed() ? new ProtosEmbeddedNetworkCustody(prelude) : null;
        ProtosNetworkCapabilityValue network =
                networkCustody == null
                        ? null
                        : new ProtosNetworkCapabilityValue(prelude, networkCustody);
        // D243-C: unlike Network and Filesystem, Entropy is authorized
        // exclusively by the explicit protos.AllowEntropy Context option.
        // A granted but unused backend creates neither workers nor a CSPRNG.
        ProtosEntropyCapabilityValue entropy =
                env.getOptions().get(ProtosLanguage.ALLOW_ENTROPY)
                        ? new ProtosEntropyCapabilityValue(
                                prelude, new ProtosHostEntropyBackend())
                        : null;

        ProtosClockCapabilityValue clock = env.getOptions().get(ProtosLanguage.ALLOW_CLOCK)
                ? new ProtosClockCapabilityValue(prelude, new ProtosHostClockBackend()) : null;

        // TIMING.md: only protos.AllowTiming provisions Timing. The temporal origin is captured
        // here, at runtime; no notification service exists until a pending operation needs one.
        ProtosTimingCapabilityValue timing = env.getOptions().get(ProtosLanguage.ALLOW_TIMING)
                        && prelude.retainsTimingPrototypeForRuntime()
                ? new ProtosTimingCapabilityValue(prelude, new ProtosHostTimingBackend()) : null;

        // EXTERNAL_PROCESS.md §1: provisioned only by protos.AllowExecution, and only when the
        // host permits native process creation (Env.newProcessBuilder requires only that). Guest
        // Filesystem authority is independent: the launcher passes an explicit working directory
        // by path, so this grant neither requires nor confers file access. When the Context file
        // system denies the current-directory query, the host directory captured here, before any
        // guest code runs, is the grant's stable default. The selection never
        // widens any permission. An unselected or unprovisionable grant creates no launcher,
        // thread or custody state.
        ProtosExternalExecutionCapabilityValue execution =
                env.getOptions().get(ProtosLanguage.ALLOW_EXECUTION)
                                && env.isCreateProcessAllowed()
                                && prelude.retainsExecutionProtocolsForRuntime()
                        ? new ProtosExternalExecutionCapabilityValue(
                                prelude,
                                ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN,
                                ProtosExternalExecutionHostFacility.hostLauncher(
                                        env, Path.of("").toAbsolutePath().toString()))
                        : null;

        // The marker precedes the RootActor; its operations are bound to the RootActor below.
        ProtosFilesystemValue filesystem =
                filesystemCustody == null ? null : new ProtosFilesystemValue();
        ProtosStandaloneProcessBootstrap.Result bootstrap = null;
        try {
            bootstrap = ProtosStandaloneProcessBootstrap.create(
                    prelude,
                    List.of(env.getApplicationArguments()),
                    ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN,
                    environmentEntries(env),
                    ProtosStandaloneHostedExecution.readableBackend(env.in()),
                    ProtosStandaloneHostedExecution.writableBackend(env.out()),
                    ProtosStandaloneHostedExecution.writableBackend(env.err()),
                    utf8,
                    utf8,
                    utf8,
                    filesystem,
                    network,
                    null,
                    entropy, clock, execution, timing);

            if (filesystem != null) {
                // No guest source has executed yet.
                ProtosStandardFilesystemProtocol.installOperations(
                        filesystem,
                        prelude.bytesPrototypeForRuntime(),
                        bootstrap.activation(),
                        filesystemCustody);
            }

            ProtosEmbeddedProcess embedded =
                    new ProtosEmbeddedProcess(
                            owner,
                            bootstrap,
                            prelude,
                            coreRoot,
                            filesystemCustody,
                            networkCustody);

            bootstrap.process().bindExecutionHostForRuntime(embedded);
            owner.bindModuleResolverForRuntime(resolver);
            return embedded;
        } catch (RuntimeException | Error failure) {
            // No capability acquired during a failed bootstrap may
            // survive an initialization that never reached the guest.
            if (bootstrap != null) {
                try {
                    bootstrap.process().requestTerminationForRuntime();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            if (execution != null) execution.retireForRuntime();
            if (clock != null) clock.retireForRuntime();
            if (timing != null) timing.retireForRuntime();
            if (entropy != null) {
                try {
                    entropy.retireForRuntime();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            if (networkCustody != null) {
                try {
                    networkCustody.close();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            if (filesystemCustody != null) {
                try {
                    filesystemCustody.close();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
    }

    /**
     * Core root precedence: the explicit {@code protos.CoreRoot} override, then the Core of the
     * Protos language home, then the Core packaged in the Protos JAR ({@link ProtosCoreResource}).
     * An override that does not name a Core directory fails explicitly and never falls back to
     * another origin; a language home without a Core directory is not a Core origin. Core sources
     * are read as implementation resources; doing so grants the guest no filesystem authority.
     */
    private static Path resolveCoreRoot(ProtosLanguageContext owner) {
        String override = owner.env().getOptions().get(ProtosLanguage.CORE_ROOT);
        if (!override.isEmpty()) {
            Path explicit = coreDirectoryOrNull(override);
            if (explicit == null) {
                throw new ProtosEmbeddingException(
                        "protos.CoreRoot does not name a Protos Core directory: " + override);
            }
            return explicit;
        }
        String home = owner.languageForRuntime().languageHomeForRuntime();
        if (home != null && !home.isEmpty()) {
            Path homeCore = coreDirectoryOrNull(home + "/" + HOME_CORE_DIRECTORY);
            if (homeCore != null) {
                return homeCore;
            }
        }
        return packagedCoreRoot(owner.env());
    }

    /**
     * The Core of the JAR's internal resource, unpacked by Truffle on first use. A JAR that lacks
     * the resource (for example a build that skipped packaging) fails explicitly.
     */
    private static Path packagedCoreRoot(TruffleLanguage.Env env) {
        String unpacked;
        try {
            unpacked =
                    env.getInternalResource(ProtosCoreResource.class)
                            .getAbsoluteFile()
                            .getPath();
        } catch (IOException | SecurityException failure) {
            throw new ProtosEmbeddingException(
                    "no Protos Core library is available: the packaged Core resource cannot be"
                            + " loaded ("
                            + failure.getMessage()
                            + "); set the protos.CoreRoot option or install Protos with a"
                            + " language home");
        }
        Path packaged =
                coreDirectoryOrNull(
                        unpacked + "/" + ProtosCoreResource.LIBRARY_DIRECTORY + "/core");
        if (packaged == null) {
            throw new ProtosEmbeddingException(
                    "the packaged Protos Core resource contains no Core directory");
        }
        return packaged;
    }

    private static Path coreDirectoryOrNull(String spelling) {
        try {
            Path candidate = Path.of(spelling).toAbsolutePath().normalize();
            return Files.isRegularFile(candidate.resolve(CORE_MARKER)) ? candidate : null;
        } catch (InvalidPathException invalid) {
            return null;
        }
    }

    private static List<ProtosEnvironmentValue.NativeEntry> environmentEntries(
            TruffleLanguage.Env env) {
        ArrayList<ProtosEnvironmentValue.NativeEntry> entries = new ArrayList<>();
        for (Map.Entry<String, String> entry : env.getEnvironment().entrySet()) {
            entries.add(new ProtosEnvironmentValue.NativeEntry(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(entries);
    }

    /**
     * Executes one host evaluation as a direct RootActor entry ({@code MODULES.md}, Host-initiated
     * evaluations in an embedded RootActor). The first entry initializes the initial module with
     * its bootstrap slots; every later entry has no {@code ModuleKey} and gets a distinct fresh
     * standalone {@code moduleContext}. Only a normal completion changes the binding selection.
     *
     * <p>Like a host Closure execution, the entry creates no Task: work it starts belongs to the
     * RootActor's root asynchronous scope, and returning neither waits for it nor cancels it
     * ({@code FUTURES_AND_TASKS.md} §29, Suspendible host-initiated RootActor entries).
     */
    @TruffleBoundary
    Object evaluate(RootCallTarget bytecodeTarget) {
        Thread token = enterRootActor();
        HostEntryExtent previous = beginHostEntryExtent(token);
        try {
            ProtosActivation activation = nextEntryActivation();
            Object result =
                    ProtosNumericValueSupport.guestValue(
                            Objects.requireNonNull(
                                    bytecodeTarget.call(activation),
                                    "host evaluation returned null"));
            selectedModuleContext = activation.context();
            return result;
        } catch (ProtosSignalException failure) {
            outermostEntryFailed(token, failure);
            throw failure;
        } catch (ProtosExecutionAbandoned abandoned) {
            throw suspendedEntryTerminated();
        } finally {
            endHostEntryExtent(previous);
            exitRootActor(token);
        }
    }

    private ProtosActivation nextEntryActivation() {
        ProtosActivation initial = pendingInitialActivation;
        if (initial != null) {
            pendingInitialActivation = null;
            return initial;
        }
        return prelude.newModuleActivation(
                rootActor.moduleState(),
                null,
                prelude.newExecutionContext(),
                rootActor.executionDomain());
    }

    /**
     * I115 temporary fast-entry policy.
     *
     * This is deliberately not an atomic admission operation.
     * Concurrent fast entries may overlap each other, or race
     * with a conventional RootActor entry.
     *
     * The semantic deviation must remain documented until an
     * equivalent pay-as-you-grow admission is implemented.
     */
    boolean permitsUnadmittedNonSuspendingHostEntry() {
        return !stopped && entryOwner.get() == null;
    }

    /**
     * Admits one host entry into the RootActor. Returns the entering thread for an outermost
     * entry, or {@code null} for a nested same-thread re-entry (whose escaping Error still has an
     * enclosing guest handler boundary). A concurrent entry from another thread is rejected, never
     * queued; a terminated Process admits nothing.
     *
     * <p>An outermost entry is a new RootActor turn, so none begins once RootActor termination has
     * begun, even while the Process still runs ({@code ACTORS.md} §24A). A nested entry belongs to
     * a turn that was already executing, which termination does not preempt.
     */
    @TruffleBoundary
    Thread enterRootActor() {
        Thread token = enterForBindingRead();
        if (token != null && !hostEntryMayRun()) {
            exitRootActor(token);
            throw rootActorTerminating();
        }
        return token;
    }

    /**
     * Takes the RootActor custody of {@link #enterRootActor} for a host read of the binding scope.
     * It executes no guest code, so a terminating RootActor of a live Process still admits it.
     */
    @TruffleBoundary
    Thread enterForBindingRead() {
        Thread current = Thread.currentThread();
        if (entryOwner.get() == current) {
            requireLive();
            entryDepth++;
            return null;
        }
        if (!entryOwner.compareAndSet(null, current)) {
            throw concurrentEntryRejected();
        }
        entryDepth = 1;
        if (stopped) {
            entryDepth = 0;
            entryOwner.set(null);
            throw terminated();
        }
        return current;
    }

    /**
     * Leaves an entry admitted by {@link #enterRootActor} or {@link #enterForBindingRead}; {@code
     * token} is its result.
     */
    @TruffleBoundary
    void exitRootActor(Thread token) {
        if (--entryDepth == 0) {
            entryOwner.set(null);
        }
    }

    /**
     * An Error escaped an entry. Only for an outermost entry ({@code token} non-null) did it escape
     * the outermost handler boundary of the RootActor turn; that fails the RootActor and thereby
     * terminates the Process. A nested entry's Error propagates to its enclosing guest code.
     */
    @TruffleBoundary
    void outermostEntryFailed(Thread token, ProtosSignalException failure) {
        if (token != null) {
            stopped = true;
            rootActor.failForRuntime(failure.error());
        }
    }

    /**
     * Fatal Error from an I115 unadmitted outermost host entry.
     * No artificial admission token is manufactured.
     */
    @TruffleBoundary
    void fastHostEntryFailed(ProtosSignalException failure) {
        stopped = true;
        rootActor.failForRuntime(failure.error());
    }

    boolean isLive() {
        return !stopped;
    }

    ProtosActorExecutionDomain rootExecutionDomain() {
        return rootActor.executionDomain();
    }

    /**
     * Opens the {@link HostEntryExtent} of a host evaluation or Closure execution admitted with
     * {@code token}. Only an outermost entry has no foreign frames between it and the host and may
     * suspend; a nested same-thread entry is a callback inside a synchronous foreign operation
     * ({@code FUTURES_AND_TASKS.md}, Synchronous foreign callbacks and the current Task). Returns
     * the extent {@link #endHostEntryExtent} restores.
     */
    @TruffleBoundary
    HostEntryExtent beginHostEntryExtent(Thread token) {
        return rootActor
                .executionDomain()
                .swapHostEntryExtentForRuntime(
                        token != null ? HostEntryExtent.SUSPENDIBLE : HostEntryExtent.SYNCHRONOUS);
    }

    @TruffleBoundary
    void endHostEntryExtent(HostEntryExtent previous) {
        rootActor.executionDomain().swapHostEntryExtentForRuntime(previous);
    }

    /**
     * Whether an outermost host entry may begin ({@code ACTORS.md} §24A) or, once suspended, resume
     * guest code ({@code FUTURES_AND_TASKS.md} §29 rule 5).
     */
    boolean hostEntryMayRun() {
        if (stopped) {
            return false;
        }
        ProtosActor.LifecycleState state = rootActor.lifecycleState();
        return state != ProtosActor.LifecycleState.TERMINATING
                && state != ProtosActor.LifecycleState.TERMINATED;
    }

    @TruffleBoundary
    ProtosEmbeddingException suspendedEntryTerminated() {
        return new ProtosEmbeddingException(
                "the Protos Process of this Context terminated while a host entry was suspended");
    }

    /** Stops admission and wakes a suspended host entry so it observes the terminal boundary. */
    private void stop() {
        stopped = true;
        rootActor.executionDomain().wakeHostEntryWaiterForRuntime();
    }

    private void requireLive() {
        if (stopped) {
            throw terminated();
        }
    }

    @TruffleBoundary
    private static ProtosEmbeddingException concurrentEntryRejected() {
        return new ProtosEmbeddingException(
                "the Protos RootActor is executing another host entry; concurrent entry is"
                        + " rejected");
    }

    @TruffleBoundary
    private static ProtosEmbeddingException terminated() {
        return new ProtosEmbeddingException(
                "the Protos Process of this Context has terminated; it is not recreated");
    }

    @TruffleBoundary
    private static ProtosEmbeddingException rootActorTerminating() {
        return new ProtosEmbeddingException(
                "the Protos RootActor of this Context is terminating or has terminated; it admits"
                        + " no new host entry");
    }

    /**
     * The own local slots of the selected {@code moduleContext}, or empty before the first normal
     * completion and after the Process stops running.
     */
    Optional<ProtosObjectValue> selectedModuleContext() {
        ProtosObjectValue selected = selectedModuleContext;
        return selected == null || !isLive() ? Optional.empty() : Optional.of(selected);
    }

    /**
     * Host read of one own local slot of {@code moduleContext}. A Closure value is extracted
     * receiver-bound exactly as an ordinary member read ({@code CALLABLES.md} §11): each read yields
     * a fresh extraction with the module context as receiver and {@code methodHome}, presented to
     * the host as an executable that retains exactly that extraction.
     */
    Object readSelectedMember(ProtosObjectValue moduleContext, Object value) {
        if (!(value instanceof ProtosClosureValue closure)) {
            return value;
        }
        ProtosClosureValue extracted = closure.bindMethod(moduleContext, moduleContext);
        // Task-free provenance: module state, Actor domain, and dynamic control of the RootActor.
        ProtosActivation caller =
                prelude.newModuleActivation(
                        rootActor.moduleState(), null, moduleContext, rootActor.executionDomain());
        return ProtosHostExecutableClosure.prepareForEmbeddingRuntime(extracted, caller, this);
    }

    @Override
    public <T> T callForRuntime(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        if (ProtosLanguageContext.currentIfEnteredForRuntime() != owner) {
            /*
             * Every carrier of this placement is a polyglot thread of the owning Context (see
             * actorSchedulerForRuntime) or a host thread the framework already entered.
             */
            throw new IllegalStateException(
                    "embedded Protos Process execution requires its entered owning Context");
        }
        return action.get();
    }

    /**
     * Lazily creates the normal-Actor scheduler on polyglot threads of the owning Context, so Actor
     * carriers are entered for their lifetime and are joined before the Context is disposed. No
     * carrier thread exists until a program first schedules an Actor.
     */
    @Override
    public synchronized Optional<ProtosActorScheduler> actorSchedulerForRuntime() {
        if (actorScheduler == null) {
            int parallelism = Math.max(1, Runtime.getRuntime().availableProcessors());
            actorCarrierPool = newCarrierPool(parallelism, "protos-actor-carrier-");
            actorScheduler = new ProtosActorScheduler(actorCarrierPool, parallelism);
        }
        return Optional.of(actorScheduler);
    }

    /** An empty pool whose carriers are polyglot threads of the owning Context. */
    private ProtosEmbeddedCarrierPool newCarrierPool(int parallelism, String namePrefix) {
        TruffleLanguage.Env env = owner.env();
        return new ProtosEmbeddedCarrierPool(
                parallelism,
                (body, number) -> {
                    // Throws when the Context forbids thread creation.
                    Thread carrier = env.newTruffleThreadBuilder(body).build();
                    carrier.setName(namePrefix + number);
                    carrier.setDaemon(true);
                    return carrier;
                },
                take ->
                        TruffleSafepoint.setBlockedThreadInterruptibleFunction(
                                null, ProtosEmbeddedCarrierPool.InterruptibleTake::take, take),
                () -> env.getContext().isCancelling() || env.getContext().isExiting());
    }

    /** Lazily creates the parallel carriers when the owning Context allows thread creation. */
    @Override
    public synchronized Optional<ParallelCarriers> parallelCarriersForRuntime() {
        if (parallelCarriers == null) {
            if (!permitsGuestThreadsForRuntime()) {
                return Optional.empty();
            }
            parallelCarriers =
                    new ProtosEmbeddedParallelCarriers(
                            newCarrierPool(
                                    ProtosParallelRuntime.configuredCarrierLimit(),
                                    "protos-parallel-carrier-"));
        }
        return Optional.of(parallelCarriers);
    }

    @Override
    public boolean permitsGuestThreadsForRuntime() {
        return owner.env().isCreateThreadAllowed();
    }

    /** Lazily creates the Task threads when the owning Context allows thread creation. */
    @Override
    public synchronized Optional<ProtosTaskThreads> taskThreadsForRuntime() {
        if (taskThreads == null) {
            TruffleLanguage.Env env = owner.env();
            if (!env.isCreateThreadAllowed()) {
                return Optional.empty();
            }
            taskThreads = new ProtosTaskThreads(env);
        }
        return Optional.of(taskThreads);
    }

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
    }

    @Override
    public void processTerminatedForRuntime() {
        // The Polyglot Context belongs to the host; Process termination does not close it.
        stop();
        passwordKdfCustody.close();
        // Termination revokes Process-local authority and retires its host resources.
        process.retireClockForRuntime();
        process.retireTimingForRuntime();
        closeFilesystem();
        closeNetwork();
        closeEntropy();
        process.retireExecutionForRuntime();
    }

    /**
     * Context finalization: terminates the Process (revoking its Process-local authority) and
     * joins its Actor carriers while the Context can still be entered, so no guest callback runs
     * after the terminal boundary. A cancelled or exiting Context already stopped its threads,
     * possibly in the middle of a turn that will never end, so Process terminality is then not
     * awaited.
     */
    @TruffleBoundary
    void finalizeForContextClose() {
        stop();
        process.requestTerminationForRuntime();
        if (!owner.env().getContext().isCancelling() && !owner.env().getContext().isExiting()) {
            // The hosted RootActor has no independent carrier.
            // Termination makes suspended Tasks runnable so they can
            // observe cancellation and complete their cleanup.
            // Drive those Actor-owned segments until the RootActor is TERMINATED: cleanup
            // may wait for host I/O whose completion only this thread can dispatch.
            rootActor.executionDomain().dispatchEnteredUntilActorTerminated();
            process.awaitTerminationForRuntime();
        }
        passwordKdfCustody.close();
        process.retireClockForRuntime();
        process.retireTimingForRuntime();
        closeFilesystem();
        closeNetwork();
        closeEntropy();
        // Bounded reclamation of external children, also covering exited children whose endpoint
        // handles are still owned or whose pumps are alive, and committed launches. An
        // unestablished reclamation leaves the children in the Process registry, so custody is
        // never lost; the disposal path observes the registry again. No retry of the embedding
        // Context close is attempted. Runs on the closing host thread, never in an Actor turn.
        reclaimExternalChildren();
        joinCarriers();
    }

    /**
     * Context disposal, reached also when a cancelled or exiting close skipped finalization: admits
     * no further entry, requests Process termination (idempotent) without awaiting it, and joins
     * the carriers. After an ordinary finalization this changes nothing.
     */
    @TruffleBoundary
    void abandonForContextDisposal() {
        stop();
        process.requestTerminationForRuntime();
        passwordKdfCustody.close();
        process.retireClockForRuntime();
        process.retireTimingForRuntime();
        closeFilesystem();
        closeNetwork();
        closeEntropy();
        // Bounded reclamation of external children, also covering exited children whose endpoint
        // handles are still owned or whose pumps are alive, and committed launches. An
        // unestablished reclamation leaves the children in the Process registry, so custody is
        // never lost; the disposal path observes the registry again. No retry of the embedding
        // Context close is attempted. Runs on the closing host thread, never in an Actor turn.
        reclaimExternalChildren();
        joinCarriers();
    }

    /**
     * Bounded host reclamation of external children; a Process without a grant has nothing to
     * do. Its outcome is held by the Process registry itself, which keeps every child whose
     * reclamation was not established; guest authority stays revoked and no guest code runs.
     */
    private void reclaimExternalChildren() {
        if (process.rootExecutionForRuntime().isPresent()) {
            process.reclaimExternalChildrenForHostClose(
                    ProtosProcessRuntime.HOST_CLOSE_CHILD_GRACE_MILLIS);
        }
    }

    /**
     * Revokes the Filesystem custody, if granted, and closes every File still open: idempotent,
     * never waits on guest work, and also reached on a cancelled or exiting close.
     */
    private void closeFilesystem() {
        if (filesystemCustody != null) {
            filesystemCustody.close();
        }
    }

    /**
     * Closes the Network custody, if granted: idempotent, never waits on guest work, and is also
     * reached on a cancelled or exiting close whose Process termination was not awaited, so no
     * Network resource outlives the Context.
     */
    private void closeNetwork() {
        if (networkCustody != null) {
            networkCustody.close();
        }
    }

    /**
     * D243-C: independently revoke this Context's Entropy authority.
     * Process termination normally performs the same retirement; the
     * explicit Context close path is idempotent and covers disposal.
     */
    private void closeEntropy() {
        process.retireEntropyForRuntime();
    }

    /**
     * Joins every carrier, as Truffle requires before disposal. The join cannot wait on guest
     * work: on an ordinary close the Process is already terminated, so carriers are idle and leave
     * when the pool closes; on a cancelled or exiting close Truffle has already waited for every
     * thread to leave the Context, which an idle carrier does because its wait is a
     * Truffle-interruptible blocked region. Truffle runs finalization and disposal outside its
     * Context monitor, and never on a carrier (a carrier joining itself fails explicitly).
     */
    private void joinCarriers() {
        ProtosEmbeddedCarrierPool pool;
        ProtosTaskThreads tasks;
        ProtosEmbeddedParallelCarriers parallel;
        synchronized (this) {
            parallel = parallelCarriers;
            pool = actorCarrierPool;
            tasks = taskThreads;
        }
        if (parallel != null) {
            // Cancelled jobs still unwind on their Task threads.
            parallel.closeAndJoin();
        }
        if (tasks != null) {
            // Parked Tasks hold no carrier; shut them down before the carriers leave.
            tasks.closeAndJoin();
        }
        if (pool != null) {
            pool.closeAndJoin();
        }
    }

    ProtosEmbeddedFilesystemCustody filesystemCustodyForTesting() {
        return filesystemCustody;
    }

    ProtosEmbeddedNetworkCustody networkCustodyForTesting() {
        return networkCustody;
    }

    Path coreRootForTesting() {
        return coreRoot;
    }

    ProtosProcessRuntime processForTesting() {
        return process;
    }

    synchronized boolean actorCarrierSubstrateInitializedForTesting() {
        return actorScheduler != null;
    }

    synchronized ProtosTaskThreads taskThreadsForTesting() {
        return taskThreads;
    }

    synchronized ProtosEmbeddedParallelCarriers parallelCarriersForTesting() {
        return parallelCarriers;
    }

    synchronized ProtosEmbeddedCarrierPool actorCarrierPoolForTesting() {
        return actorCarrierPool;
    }

    /** Carrier threads started and still alive; 0 before the substrate exists. */
    int actorCarrierThreadCountForTesting() {
        ProtosEmbeddedCarrierPool pool = actorCarrierPoolForTesting();
        return pool == null
                ? 0
                : (int) pool.carriersForTesting().stream().filter(Thread::isAlive).count();
    }

    /** Whether every carrier thread ever started has actually ended (not only the pool state). */
    boolean actorCarriersTerminatedForTesting() {
        return actorCarrierThreadCountForTesting() == 0;
    }
}
