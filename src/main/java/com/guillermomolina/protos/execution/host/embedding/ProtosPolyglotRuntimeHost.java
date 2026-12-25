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

import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosResolverCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosClockCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;

/**
 * Explicit host owner of one shareable Truffle Engine and its Process-scoped Contexts.
 *
 * <p>This object is not a Protos Node or another semantic runtime entity. Its lifetime is selected
 * by the embedding driver; A4B2 deliberately does not make it a global singleton or decide the
 * permanent number of Engines per JVM.
 */
public final class ProtosPolyglotRuntimeHost implements AutoCloseable {
    private final Engine engine;
    private final ProtosGraalDapReadinessAdapter debugReadiness;
    private final ProtosForeignProviderRegistry foreignProviders;
    /** Class loader of external provider plugins, or null when none were configured. */
    private final URLClassLoader foreignProviderLoader;
    /**
     * Whether this standalone host explicitly authorized {@code std:inspect} for the Contexts it
     * creates (CLI010); fixed at construction.
     */
    private final boolean inspectionAuthorized;
    private final int actorCarrierParallelism;
    /**
     * Open execution Contexts of this host: hosted Process Contexts and private logical Case
     * discovery Contexts. Each is counted until its effective close.
     */
    private final AtomicInteger activeExecutionContexts = new AtomicInteger();
    /**
     * Active Process Contexts of this host whose close was refused while their external children
     * were still in host custody; each stays counted in {@link #activeExecutionContexts} until its
     * real close. Guarded by this.
     */
    private final java.util.Set<ProtosPolyglotProcessContext> refusedProcessContexts =
            new java.util.LinkedHashSet<>();
    private final AtomicInteger actorCarrierThreadSequence = new AtomicInteger();
    private final AtomicReference<Throwable> contextCloseFailure = new AtomicReference<>();
    private ExecutorService actorCarrierExecutor;
    private ProtosPasswordKdfExecutor passwordKdfExecutor;
    private ProtosActorScheduler actorScheduler;
    private ProtosEmbeddedNetworkCustody networkCustody;
    /** Host custody of every provisioned, not yet retired Resolver capability. */
    private final List<ProtosResolverCapabilityValue> resolverCapabilities = new ArrayList<>();
    private boolean resolversRetired;
    /** D243-C: independent custody of live Entropy grants. */
    private final List<ProtosEntropyCapabilityValue> entropyCapabilities =
            new ArrayList<>();
    private boolean entropyRetired;
    private final List<ProtosClockCapabilityValue> clockCapabilities = new ArrayList<>();
    private boolean clockRetired;
    /** Independent custody of provisioned Timing grants, each with its own temporal domain. */
    private final List<ProtosTimingCapabilityValue> timingCapabilities = new ArrayList<>();
    private boolean timingRetired;
    /**
     * Host custody of provisioned, not yet retired external execution grants. Each grant's
     * launcher is bound to the one Process Context that hosts its Process; nothing is shared
     * between Contexts. Each value is the native process provider selected with its grant.
     */
    private final Map<ProtosExternalExecutionCapabilityValue, ProtosPosixProcessHandler>
            executionCapabilities = new IdentityHashMap<>();
    private boolean executionRetired;
    /**
     * D248-B host custody of standalone Filesystem backends, keyed by their exact owning Process.
     * Guarded by this. A backend leaves this map exactly once: at its Process's termination or
     * when this host closes.
     */
    private final Map<ProtosProcessRuntime, AutoCloseable> processFilesystems =
            new IdentityHashMap<>();
    private boolean closed;

    private ProtosPolyglotRuntimeHost(
            Engine engine,
            ProtosGraalDapReadinessAdapter debugReadiness,
            ProtosForeignProviderRegistry foreignProviders) {
        this(engine, debugReadiness, foreignProviders, null);
    }

    private ProtosPolyglotRuntimeHost(
            Engine engine,
            ProtosGraalDapReadinessAdapter debugReadiness,
            ProtosForeignProviderRegistry foreignProviders,
            URLClassLoader foreignProviderLoader) {
        this(engine, debugReadiness, foreignProviders, foreignProviderLoader, false);
    }

    private ProtosPolyglotRuntimeHost(
            Engine engine,
            ProtosGraalDapReadinessAdapter debugReadiness,
            ProtosForeignProviderRegistry foreignProviders,
            URLClassLoader foreignProviderLoader,
            boolean inspectionAuthorized) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.debugReadiness = debugReadiness;
        this.foreignProviders = Objects.requireNonNull(foreignProviders, "foreignProviders");
        this.foreignProviderLoader = foreignProviderLoader;
        this.inspectionAuthorized = inspectionAuthorized;
        this.actorCarrierParallelism =
                Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost open() {
        return new ProtosPolyglotRuntimeHost(
                Engine.create(ProtosLanguage.ID), null, ProtosForeignProviderRegistry.EMPTY);
    }

    /**
     * Opens a normal host without DAP or foreign providers whose Process Contexts explicitly
     * authorize {@code std:inspect} through the existing {@code protos.Inspect} Context option
     * (CLI010). Lowering, compilation, and every other Context authority are unchanged.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openWithInspection() {
        return new ProtosPolyglotRuntimeHost(
                Engine.create(ProtosLanguage.ID),
                null,
                ProtosForeignProviderRegistry.EMPTY,
                null,
                true);
    }

    /**
     * Opens a normal host whose only foreign provider is the restricted host-Java provider of the
     * {@code java:} scheme over exactly {@code catalogue} (I082-G). The provider configuration is
     * fixed for the life of the host; {@link #open()} configures no Java authority at all.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openWithHostJava(ProtosHostJavaCatalogue catalogue) {
        return new ProtosPolyglotRuntimeHost(
                Engine.create(ProtosLanguage.ID),
                null,
                ProtosForeignProviderRegistry.of(
                        List.of(ProtosHostJavaProvider.descriptor(catalogue))));
    }

    /**
     * Opens a normal host whose foreign providers are exactly the external plugins discovered on
     * the explicitly configured provider paths (I085-A), fixed for the life of the host. An empty
     * configuration behaves exactly like {@link #open()}: no discovery and no class loader.
     * Plugins are registered without initializing any foreign runtime or session. In a Native
     * Image, host-authorized {@code protos-ffm} libraries without a path register the generic
     * provider integrated in the image; on the JVM such options alone register nothing.
     *
     * @throws IllegalArgumentException when a path, plugin, identity, or scheme is invalid or
     *     duplicated
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openWithForeignProviders(
            ProtosForeignProviderConfiguration configuration) {
        return openWithForeignProviders(configuration, false);
    }

    /**
     * Variant of {@link #openWithForeignProviders(ProtosForeignProviderConfiguration)} whose
     * Process Contexts additionally authorize {@code std:inspect} when {@code
     * inspectionAuthorized} is true (CLI010). An empty configuration behaves exactly like {@link
     * #open()} or {@link #openWithInspection()} respectively.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openWithForeignProviders(
            ProtosForeignProviderConfiguration configuration, boolean inspectionAuthorized) {
        Objects.requireNonNull(configuration, "configuration");
        ProtosExternalProviderPluginLoader.Loaded loaded = loadProviders(configuration);
        if (loaded == null) {
            return inspectionAuthorized ? openWithInspection() : open();
        }
        try {
            return new ProtosPolyglotRuntimeHost(
                    Engine.create(ProtosLanguage.ID),
                    null,
                    ProtosForeignProviderRegistry.of(loaded.descriptors()),
                    loaded.classLoader(),
                    inspectionAuthorized);
        } catch (RuntimeException | Error failure) {
            closeAfterFailedOpen(null, loaded.classLoader(), failure);
            throw failure;
        }
    }

    /**
     * The one provider registration policy shared by normal and debug hosts: explicit provider
     * paths load external plugins; a Native Image with host-authorized libraries and no path
     * registers the integrated generic provider; anything else registers no provider.
     */
    private static ProtosExternalProviderPluginLoader.Loaded loadProviders(
            ProtosForeignProviderConfiguration configuration) {
        if (!configuration.providerPaths().isEmpty()) {
            return ProtosExternalProviderPluginLoader.load(configuration);
        }
        if (ProtosExternalProviderPluginLoader.selectsIntegrated(configuration)) {
            return ProtosExternalProviderPluginLoader.loadIntegrated(configuration);
        }
        return null;
    }

    /**
     * Releases what a failed host construction already acquired, recording every release failure
     * as suppressed by the original {@code failure}.
     */
    private static void closeAfterFailedOpen(
            Engine engine, URLClassLoader foreignProviderLoader, Throwable failure) {
        if (engine != null) {
            try {
                engine.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
        }
        if (foreignProviderLoader != null) {
            try {
                foreignProviderLoader.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
        }
    }

    /** Test-only hook: opens a normal host owning the supplied immutable provider registry. */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static ProtosPolyglotRuntimeHost openWithForeignProvidersForTesting(
            ProtosForeignProviderRegistry foreignProviders) {
        return new ProtosPolyglotRuntimeHost(
                Engine.create(ProtosLanguage.ID), null, foreignProviders);
    }

    /**
     * Opens one PLAT018 debug invocation using the real GraalVM DAP instrument.
     *
     * <p>The debugger binds only IPv4 loopback and asks the operating system for an ephemeral
     * port. Graal-specific startup text is captured by a version-bounded adapter rather than
     * becoming public launcher protocol. Normal {@link #open()} hosts do not enable DAP.
     *
     * <p>PLAT067-B: DAP is a host Engine facility, not a guest execution mode. Guest code is
     * lowered exactly as on every other host; Truffle materializes source, tag and instrumentation
     * information on demand, and executions eliminated by a valid optimization have no frame for
     * the debugger to observe.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openDebug(OutputStream diagnostics) {
        return openDebug(diagnostics, ProtosForeignProviderConfiguration.trustedInProcess(List.of()));
    }

    /**
     * Debug variant of {@link #openWithForeignProviders(ProtosForeignProviderConfiguration)}: the
     * same real DAP Engine as {@link #openDebug(OutputStream)}, owning exactly the external
     * plugins of {@code configuration}. An empty configuration registers no provider and creates
     * no class loader. Plugins are loaded before the Engine starts and registered without
     * initializing any foreign runtime, session or native library; when loading or construction
     * fails, the Engine and class loader acquired so far are closed and no debug host exists whose
     * readiness could be published.
     *
     * @throws IllegalArgumentException when a path, plugin, identity, or scheme is invalid or
     *     duplicated
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosPolyglotRuntimeHost openDebug(
            OutputStream diagnostics, ProtosForeignProviderConfiguration configuration) {
        Objects.requireNonNull(diagnostics, "diagnostics");
        Objects.requireNonNull(configuration, "configuration");
        ProtosExternalProviderPluginLoader.Loaded loaded = loadProviders(configuration);
        URLClassLoader foreignProviderLoader = loaded == null ? null : loaded.classLoader();
        Engine engine = null;
        try {
            ProtosForeignProviderRegistry foreignProviders =
                    loaded == null
                            ? ProtosForeignProviderRegistry.EMPTY
                            : ProtosForeignProviderRegistry.of(loaded.descriptors());
            ProtosGraalDapReadinessAdapter readiness =
                    new ProtosGraalDapReadinessAdapter(diagnostics);
            engine =
                    Engine.newBuilder(ProtosLanguage.ID)
                            .option("dap", "127.0.0.1:0")
                            .option("dap.Suspend", "false")
                            .option("dap.WaitAttached", "true")
                            .out(readiness)
                            .err(diagnostics)
                            .build();
            return new ProtosPolyglotRuntimeHost(
                    engine, readiness, foreignProviders, foreignProviderLoader);
        } catch (RuntimeException | Error failure) {
            closeAfterFailedOpen(engine, foreignProviderLoader, failure);
            throw failure;
        }
    }

    /**
     * Whether this host was opened by {@link #openDebug} with the real Graal DAP service. It
     * describes host tooling configuration only (D208-A): no guest execution mode exists, and code
     * runs on this host exactly as on any other.
     */
    public boolean isDebugMode() {
        return debugReadiness != null;
    }

    /**
     * Returns the real bound endpoint for this debug RuntimeHost.
     *
     * <p>The GraalVM DAP instrument publishes the endpoint while it is initialized during
     * Engine startup. Failing rather than guessing here protects D060 from an incompatible future
     * Graal readiness format.
     */
    public DebugEndpoint debugEndpoint() {
        if (debugReadiness == null) {
            throw new IllegalStateException("Polyglot runtime host is not debug-enabled");
        }
        return debugReadiness.requireEndpoint();
    }

    /** Stable implementation-neutral endpoint value consumed by later D060 launcher wiring. */
    public record DebugEndpoint(String host, int port) {
        public DebugEndpoint {
            host = Objects.requireNonNull(host, "host");
            if (host.isBlank()) {
                throw new IllegalArgumentException("debug endpoint host must not be blank");
            }
            if (port <= 0 || port > 65535) {
                throw new IllegalArgumentException("debug endpoint port is outside the TCP range");
            }
        }
    }

    public ProtosPolyglotProcessContext hostProcess(
            ProtosProcessRuntime process,
            InputStream in,
            OutputStream out,
            OutputStream err) {
        Objects.requireNonNull(process, "process");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Polyglot runtime host is closed");
            }
            activeExecutionContexts.incrementAndGet();
        }

        ProtosPolyglotExecutionContext context = null;
        // Native process creation is enabled only in the Context of a Process that holds an
        // execution grant; Contexts of tools and of every other Process never receive it.
        ProtosExternalExecutionCapabilityValue execution =
                process.rootExecutionForRuntime().orElse(null);
        try {
            context =
                    ProtosPolyglotExecutionContext.open(
                            engine,
                            in,
                            out,
                            err,
                            activeExecutionContexts::decrementAndGet,
                            inspectionAuthorized,
                            execution == null ? null : processProvider(execution));
            if (execution != null) {
                // Before any guest code of the Process runs; a Context that cannot create
                // processes fails hosting, which terminates the Process and retires the grant.
                context.bindExecutionLauncherForRuntime(execution);
            }
            ProtosPolyglotProcessContext hosted =
                    new ProtosPolyglotProcessContext(this, process, context);
            process.bindExecutionHostForRuntime(hosted);
            return hosted;
        } catch (RuntimeException | Error failure) {
            if (context != null) {
                try {
                    context.close();
                } catch (RuntimeException | Error closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            } else {
                activeExecutionContexts.decrementAndGet();
            }
            throw failure;
        }
    }

    /** The provider provisioned with {@code execution}; null for a grant of another host. */
    private synchronized ProtosPosixProcessHandler processProvider(
            ProtosExternalExecutionCapabilityValue execution) {
        return executionCapabilities.get(execution);
    }

    /**
     * Opens one private authority-free Context on this host's Engine for logical Case discovery.
     *
     * <p>The Context has null standard streams, no inspection authority and no native process
     * creation; it hosts no Process. It is counted with the hosted Process Contexts until its
     * effective close, so this host cannot close while it is open. Its owner closes it.
     */
    ProtosPolyglotExecutionContext openDiscoveryContext() {
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Polyglot runtime host is closed");
            }
            activeExecutionContexts.incrementAndGet();
        }
        try {
            return ProtosPolyglotExecutionContext.open(
                    engine,
                    InputStream.nullInputStream(),
                    OutputStream.nullOutputStream(),
                    OutputStream.nullOutputStream(),
                    activeExecutionContexts::decrementAndGet,
                    false,
                    null);
        } catch (RuntimeException | Error failure) {
            activeExecutionContexts.decrementAndGet();
            throw failure;
        }
    }

    /**
     * Returns the one normal-Actor scheduler owned by this RuntimeHost.
     *
     * <p>The fixed executor is created lazily so a host that never schedules a child Actor pays no
     * Actor-carrier thread cost. Its platform threads are shared across every local Process Context
     * hosted here; Process termination never owns this executor's lifetime.
     */
    /**
     * I160 / D245-C: host-owned bounded Argon2id execution substrate.
     *
     * <p>The executor is created only when password derivation is
     * requested. It is independent of Actor carriers and every
     * Network, Resolver and Filesystem worker.
     *
     * <p>Its numerical capacity is fixed by the private executor:
     * two active derivations and sixteen queued requests.
     */
    synchronized ProtosPasswordKdfExecutor passwordKdfExecutorForRuntime() {
        if (closed) {
            throw new IllegalStateException(
                    "Polyglot runtime host is closed");
        }

        if (passwordKdfExecutor == null) {
            passwordKdfExecutor = new ProtosPasswordKdfExecutor();
        }

        return passwordKdfExecutor;
    }

    synchronized ProtosActorScheduler actorSchedulerForRuntime() {
        if (closed) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        if (actorScheduler == null) {
            actorCarrierExecutor =
                    Executors.newFixedThreadPool(
                            actorCarrierParallelism,
                            command -> {
                                Thread carrier =
                                        new Thread(
                                                command,
                                                "protos-actor-carrier-"
                                                        + actorCarrierThreadSequence.incrementAndGet());
                                carrier.setDaemon(true);
                                return carrier;
                            });
            actorScheduler =
                    new ProtosActorScheduler(actorCarrierExecutor, actorCarrierParallelism);
        }
        return actorScheduler;
    }

    boolean actorCarrierSubstrateInitializedForTesting() {
        synchronized (this) {
            return actorScheduler != null;
        }
    }

    int actorCarrierParallelismForTesting() {
        return actorCarrierParallelism;
    }

    /**
     * Explicitly provisions one host Network capability for the supplied Prelude.
     *
     * <p>This operation does not install the capability into a Process or module. The caller owns
     * the existing B3 grant decision. The underlying NIO plane is shared by every capability
     * explicitly provisioned from this RuntimeHost and opens on the first acquisition through any
     * of them, so an unused grant creates no selector or poller thread.
     */
    public synchronized ProtosNetworkCapabilityValue provisionHostNetwork(ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (closed) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        // Throws IllegalStateException when the Prelude does not retain the canonical families.
        prelude.ipAddressPrototypeForRuntime();
        prelude.ipEndpointPrototypeForRuntime();
        if (networkCustody == null) {
            networkCustody = new ProtosEmbeddedNetworkCustody(prelude);
        }
        return new ProtosNetworkCapabilityValue(prelude, networkCustody);
    }

    /**
     * Explicitly provisions one host Resolver capability (D223-A1) for the supplied Prelude.
     *
     * <p>Independent of {@link #provisionHostNetwork}: neither implies the other. This operation
     * does not install the capability into a Process or module; the caller owns that grant
     * decision. Each capability owns its own backend instance, admission capacity, pending
     * request state and lifecycle; its bounded worker pool starts lazily at the first lookup. No
     * Protos-managed cache or result state is shared with any other capability; the host name
     * service behind the backend keeps its own caching policy (see {@link
     * ProtosHostResolverBackend}).
     *
     * <p>The host keeps custody of the capability itself, not only of its backend: closing this
     * host retires every capability it provisioned that is still live, whether unused, never
     * granted, or granted to a Process that has not terminated. A Process termination retires only
     * its own grant.
     */
    public synchronized ProtosResolverCapabilityValue provisionHostResolver(ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (closed || resolversRetired) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        // Throws IllegalStateException when the Prelude does not retain the Resolver family.
        prelude.resolverPrototypeForRuntime();
        prelude.ipAddressPrototypeForRuntime();
        // Custody stays bounded by the live capabilities: already-retired ones are released.
        resolverCapabilities.removeIf(ProtosResolverCapabilityValue::retiredForRuntime);
        ProtosResolverCapabilityValue capability =
                new ProtosResolverCapabilityValue(prelude, new ProtosHostResolverBackend());
        resolverCapabilities.add(capability);
        return capability;
    }

    /**
     * D243-C: provisions one independent host CSPRNG capability.
     *
     * <p>No permission is derived from Network, Resolver or inspection.
     * The backend creates neither a worker nor a SecureRandom until the
     * first admitted positive generation request.
     */
    public synchronized ProtosEntropyCapabilityValue provisionHostEntropy(
            ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (closed || entropyRetired) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        prelude.entropyPrototypeForRuntime();
        entropyCapabilities.removeIf(
                ProtosEntropyCapabilityValue::retiredForRuntime);

        ProtosEntropyCapabilityValue capability =
                new ProtosEntropyCapabilityValue(
                        prelude, new ProtosHostEntropyBackend());
        entropyCapabilities.add(capability);
        return capability;
    }

    /** Provisions authority only after the caller explicitly selects HOST_CLOCK. */
    public synchronized ProtosClockCapabilityValue provisionHostClock(ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (closed || clockRetired) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        clockCapabilities.removeIf(ProtosClockCapabilityValue::retiredForRuntime);
        ProtosClockCapabilityValue capability =
                new ProtosClockCapabilityValue(prelude, new ProtosHostClockBackend());
        clockCapabilities.add(capability);
        return capability;
    }

    /**
     * Provisions authority only after the caller explicitly selects HOST_TIMING. The temporal
     * origin is captured now, at runtime; no notification service exists until needed.
     */
    public synchronized ProtosTimingCapabilityValue provisionHostTiming(ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (closed || timingRetired) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        timingCapabilities.removeIf(ProtosTimingCapabilityValue::retiredForRuntime);
        ProtosTimingCapabilityValue capability =
                new ProtosTimingCapabilityValue(prelude, new ProtosHostTimingBackend());
        timingCapabilities.add(capability);
        return capability;
    }

    /**
     * Provisions authority only after the caller explicitly selects HOST_EXECUTION
     * (EXTERNAL_PROCESS.md §1). The grant has no launcher yet: {@link #hostProcess} binds it to
     * the Process Context that hosts its owning Process and enables native process creation in
     * that Context only. Until then, and if that Context cannot create processes, no launch can
     * occur. The selection widens neither Filesystem, Network, Resolver, Entropy nor Clock
     * authority and creates no thread.
     *
     * @throws ProtosStandaloneHostedExecution.ExecutionGrantProvisioningException when the native
     *     process provider cannot be loaded; no grant was created
     */
    public ProtosExternalExecutionCapabilityValue provisionHostExecution(
            ProtosPrelude prelude, ProtosEnvironmentValue.NativeNameDomain environmentNameDomain)
            throws ProtosStandaloneHostedExecution.ExecutionGrantProvisioningException {
        return provisionHostExecution(prelude, environmentNameDomain, false);
    }

    /**
     * As above; {@code providerLoadedOnFirstStart} leaves loading the native process provider to
     * the first launch, whose failure is then an ordinary launch failure (PROCESS_IO.md,
     * Standalone CLI default application grants).
     */
    synchronized ProtosExternalExecutionCapabilityValue provisionHostExecution(
            ProtosPrelude prelude,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            boolean providerLoadedOnFirstStart)
            throws ProtosStandaloneHostedExecution.ExecutionGrantProvisioningException {
        Objects.requireNonNull(prelude, "prelude");
        Objects.requireNonNull(environmentNameDomain, "environmentNameDomain");
        if (closed || executionRetired) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        // Throws IllegalStateException when the Prelude does not retain the execution protocols.
        prelude.executionProtocolsForRuntime();
        // A retired grant is forgotten only once it no longer custodies a launch or a child.
        executionCapabilities.keySet().removeIf(
                capability ->
                        capability.retiredForRuntime()
                                && capability.hostCustodyDischargedForRuntime());
        ProtosPosixProcessHandler provider;
        try {
            provider = providerLoadedOnFirstStart
                    ? ProtosPosixProcessHandler.loadingOnFirstStart(null)
                    : new ProtosPosixProcessHandler();
        } catch (IOException unavailable) {
            throw new ProtosStandaloneHostedExecution.ExecutionGrantProvisioningException(
                    "cannot load the native process provider: " + unavailable.getMessage(),
                    unavailable);
        }
        ProtosExternalExecutionCapabilityValue capability =
                new ProtosExternalExecutionCapabilityValue(prelude, environmentNameDomain, null);
        executionCapabilities.put(capability, provider);
        return capability;
    }

    /** Number of grants still retained by this host. */
    int provisionedEntropyCountForTesting() {
        synchronized (this) {
            return entropyCapabilities.size();
        }
    }


    /**
     * Transfers custody of one provisioned standalone Filesystem backend to this host for exactly
     * {@code process} (D248-B). The backend stays live while the Process lives, including a
     * message-service Process that outlives its entry source, and is revoked by {@link
     * #releaseProcessFilesystemForRuntime} at that Process's termination or by {@link #close()}.
     *
     * @throws IllegalStateException when this host is closed, the Process already owns a
     *     Filesystem backend, or the backend is already owned by another Process; custody is then
     *     not transferred and the caller still owns the backend
     */
    synchronized void attachProcessFilesystemForRuntime(
            ProtosProcessRuntime process, AutoCloseable backend) {
        Objects.requireNonNull(process, "process");
        Objects.requireNonNull(backend, "backend");
        if (closed) {
            throw new IllegalStateException("Polyglot runtime host is closed");
        }
        if (processFilesystems.containsKey(process)) {
            throw new IllegalStateException("Process already owns a standalone Filesystem");
        }
        if (processFilesystems.containsValue(backend)) {
            throw new IllegalStateException("Filesystem backend is owned by another Process");
        }
        processFilesystems.put(process, backend);
    }

    /**
     * Revokes the standalone Filesystem backend of exactly {@code process}, if any. Idempotent;
     * never touches another Process's backend.
     *
     * @return the revocation failure, or {@code null}
     */
    Throwable releaseProcessFilesystemForRuntime(ProtosProcessRuntime process) {
        AutoCloseable backend;
        synchronized (this) {
            backend = processFilesystems.remove(process);
        }
        return backend == null ? null : closeFilesystem(backend);
    }

    private static Throwable closeFilesystem(AutoCloseable backend) {
        try {
            backend.close();
            return null;
        } catch (Exception failure) {
            return failure;
        }
    }

    synchronized int processFilesystemCountForTesting() {
        return processFilesystems.size();
    }

    /** Capabilities provisioned by this host and still in its custody. */
    int provisionedResolverCountForTesting() {
        synchronized (this) {
            return resolverCapabilities.size();
        }
    }

    boolean networkProvisionedForTesting() {
        synchronized (this) {
            return networkCustody != null;
        }
    }

    /** The shared Network poller, or {@code null} before its first use and after close. */
    ProtosNioHostIoPoller networkPollerForTesting() {
        synchronized (this) {
            return networkCustody == null ? null : networkCustody.pollerForTesting();
        }
    }

    /** Returns the immutable host-supplied foreign provider registry fixed at construction. */
    ProtosForeignProviderRegistry foreignProvidersForRuntime() {
        return foreignProviders;
    }

    ClassLoader foreignProviderLoaderForTesting() {
        return foreignProviderLoader;
    }

    synchronized void registerRefusedProcessContextForRuntime(ProtosPolyglotProcessContext context) {
        refusedProcessContexts.add(Objects.requireNonNull(context, "context"));
    }

    synchronized void unregisterRefusedProcessContextForRuntime(ProtosPolyglotProcessContext context) {
        refusedProcessContexts.remove(context);
    }

    synchronized int refusedProcessContextCountForTesting() {
        return refusedProcessContexts.size();
    }

    /**
     * Retries the refused closes of this host's Process Contexts, each attributed to its own
     * Context: one whose custody is discharged is really closed, the others stay active.
     *
     * @return the number of Process Contexts still refused
     */
    public int retryRefusedProcessContextClosesForRuntime() {
        List<ProtosPolyglotProcessContext> refused;
        synchronized (this) {
            refused = new ArrayList<>(refusedProcessContexts);
        }
        for (ProtosPolyglotProcessContext context : refused) {
            context.retryTerminalCloseForRuntime();
        }
        synchronized (this) {
            return refusedProcessContexts.size();
        }
    }

    void recordContextCloseFailure(Throwable failure) {
        contextCloseFailure.compareAndSet(null, Objects.requireNonNull(failure, "failure"));
    }

    Engine engineForTesting() {
        return engine;
    }

    int activeContextCountForTesting() {
        return activeExecutionContexts.get();
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
        }
        // Refused Process Contexts are retried outside this monitor: reclamation waits a bounded
        // time on the operating system and must not block other users of this host meanwhile.
        retryRefusedProcessContextClosesForRuntime();
        closeOwnedResources();
    }

    private synchronized void closeOwnedResources() {
        if (closed) {
            return;
        }
        if (activeExecutionContexts.get() != 0) {
            throw new IllegalStateException(
                    "Polyglot runtime host cannot close while execution Contexts are active");
        }
        Throwable failure = contextCloseFailure.get();

        // Clock retirement cannot fail and precedes cleanup of independent host resources.
        clockRetired = true;
        for (ProtosClockCapabilityValue capability : clockCapabilities) {
            capability.retireForRuntime();
        }
        clockCapabilities.clear();
        // Timing revocation withdraws host notifications and runs no guest code.
        timingRetired = true;
        for (ProtosTimingCapabilityValue capability : timingCapabilities) {
            capability.retireForRuntime();
        }
        timingCapabilities.clear();
        // Guest authority is revoked at once. Host custody is released afterwards: a grant whose
        // launches or children are discharged loses its idle workers and is forgotten; one that
        // still custodies a child is retained, with its workers, for a later reclamation.
        executionRetired = true;
        for (ProtosExternalExecutionCapabilityValue capability : executionCapabilities.keySet()) {
            capability.retireForRuntime();
        }
        executionCapabilities.keySet().removeIf(
                capability -> {
                    if (!capability.hostCustodyDischargedForRuntime()) {
                        return false;
                    }
                    capability.retireWorkersForHostClose();
                    return true;
                });


        // I160: retire pending KDF admission before closing other
        // host resources. Retirement cannot execute guest code.
        if (passwordKdfExecutor != null) {
            passwordKdfExecutor.close();
            passwordKdfExecutor = null;
        }

        if (actorCarrierExecutor != null) {
            actorCarrierExecutor.close();
        }
        if (networkCustody != null) {
            networkCustody.close();
        }
        // Host-only retirement: drops queued host requests undelivered and joins no worker, so
        // no guest callback or Future settlement runs on this closing thread. Retirement is
        // idempotent, so a grant its Process already retired is not closed twice.
        resolversRetired = true;
        for (ProtosResolverCapabilityValue capability : resolverCapabilities) {
            capability.retireForRuntime();
        }
        resolverCapabilities.clear();
        // Withdraw only this host's remaining Entropy authority.
        // Running provider work is never joined and cannot publish guest
        // results after retirement.
        entropyRetired = true;
        for (ProtosEntropyCapabilityValue capability : entropyCapabilities) {
            capability.retireForRuntime();
        }
        entropyCapabilities.clear();
        // Backends whose Process never reached its termination callback, for example after a
        // failed Context binding, are revoked here; termination already released the others.
        // A handle-close failure leaves the backend revoked and must not keep the Engine open.
        for (AutoCloseable backend : processFilesystems.values()) {
            closeFilesystem(backend);
        }
        processFilesystems.clear();
        if (failure != null) {
            throw new IllegalStateException("A Process Context failed to close", failure);
        }
        engine.close();
        closed = true;
        if (foreignProviderLoader != null) {
            // Every Context that could reference plugin classes is closed by now.
            try {
                foreignProviderLoader.close();
            } catch (IOException closeFailure) {
                throw new UncheckedIOException(closeFailure);
            }
        }
    }
}
