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

import com.guillermomolina.protos.execution.ProtosWorkspacePackageApplicationExecution.NetworkGrant;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosResolverCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosClockCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosProcessStandardStreamBinding;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosHostPathsValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Shared standalone hosted-execution authority for the CLI and JVM embedders.
 *
 * <p>It owns the standalone sequence Core bootstrap, standalone Process bootstrap, Process-scoped
 * Polyglot Context binding and canonical initial-module execution, together with the host
 * Environment/stream/UTF-8 provisioning that sequence needs. The supported embedding contracts are
 * {@link #executeFile} (one-shot) and {@link ProtosStandaloneHostedSession} (reusable session,
 * which {@code executeFile} itself is built on), plus the explicitly opted-in D225-B1 {@link
 * ProtosRootActorServiceSession} built on {@link #bootstrapRootActorService}. The remaining public
 * members are the building
 * blocks the CLI composes around its own Session (it lives in another package); they are shared
 * support, not an embedding contract, and embedders should not need them.
 *
 * <p>Embedded execution provisions no CLI conveniences: there is no {@code print} binding.
 * A source communicates its result through its terminal expression, which is carried by the
 * returned {@link ProtosExecutionOutcome}.
 */
public final class ProtosStandaloneHostedExecution {
    /**
     * Host stack budget of a guest carrier thread. Guest recursion consumes substantial host stack
     * per level, most of all while the host JVM is still warming up. The fixed 64 MiB lets the
     * retained 10,000-deep recursive drivers complete even when neither the guest compiler nor the
     * optimizing host compiler has reduced the interpreter's frames; it is not a claimed minimum. The
     * guest carriers that own this budget (the CLI and the Test Tool) never depend on the ambient
     * stack size of whichever thread happens to call in. A
     * {@link ProtosStandaloneHostedSession}, and therefore {@link #executeFile}, instead runs guest
     * work on the calling thread. The budget remains a stable, recorded part of this reference
     * runtime's execution identity; see {@code protos/benchmarks/README.md}.
     */
    public static final long GUEST_CALL_STACK_SIZE_BYTES = 64L * 1024 * 1024;

    private ProtosStandaloneHostedExecution() {}

    /**
     * Executes one standalone Protos source file with normal standalone direct-file semantics and
     * returns its terminal outcome.
     *
     * <p>The file is the entry module: explicit {@code ./} and {@code ../} specifiers resolve
     * relative to it inside its directory tree, and Core and {@code std:} modules resolve from
     * {@code coreRoot}. The call runs the guest on a dedicated carrier thread and closes the
     * Process, its Polyglot Context and the runtime host before returning or throwing. Guest
     * failure is reported as a {@code FAILED} outcome; unreadable sources, unparsable sources and
     * host failures surface as exceptions.
     *
     * @param coreRoot the {@code protos/lib/core} directory of the Protos distribution
     * @param sourceFile the entry source file, read as UTF-8
     * @param applicationArguments the Process {@code args()} snapshot
     * @param in backing stream of the Process standard input
     * @param out backing stream of the Process standard output
     * @param err backing stream of the Process standard error
     */
    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err)
            throws IOException {
        return executeFile(
                coreRoot, sourceFile, applicationArguments, in, out, err, NetworkGrant.NONE);
    }

    /**
     * As {@link #executeFile(Path, Path, List, InputStream, OutputStream, OutputStream)}, under
     * the embedder's explicit Network selection; the other overloads select {@link
     * NetworkGrant#NONE}. The selection is applied by {@link ProtosStandaloneHostedSession#open(
     * Path, Path, List, InputStream, OutputStream, OutputStream, NetworkGrant)}.
     */
    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err,
            NetworkGrant networkGrant)
            throws IOException {
        try (ProtosStandaloneHostedSession session =
                ProtosStandaloneHostedSession.open(
                        coreRoot, sourceFile, applicationArguments, in, out, err, networkGrant)) {
            return session.initialOutcome();
        }
    }

    /** D243-C one-shot entry with an independent Entropy selection. */
    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant)
            throws IOException {
        return executeFile(coreRoot, sourceFile, applicationArguments, in, out, err, networkGrant, entropyGrant, ClockGrant.NONE);
    }

    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant)
            throws IOException {
        return executeFile(
                coreRoot,
                sourceFile,
                applicationArguments,
                in,
                out,
                err,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant)
            throws IOException {
        return executeFile(
                coreRoot,
                sourceFile,
                applicationArguments,
                in,
                out,
                err,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome executeFile(
            Path coreRoot,
            Path sourceFile,
            List<String> applicationArguments,
            InputStream in,
            OutputStream out,
            OutputStream err,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        try (ProtosStandaloneHostedSession session =
                ProtosStandaloneHostedSession.open(
                        coreRoot, sourceFile, applicationArguments, in, out, err,
                        networkGrant, entropyGrant, clockGrant, executionGrant, timingGrant)) {
            return session.initialOutcome();
        }
    }

    /** Convenience form: no application arguments, empty stdin, discarded stdout and stderr. */
    public static ProtosExecutionOutcome executeFile(Path coreRoot, Path sourceFile)
            throws IOException {
        return executeFile(
                coreRoot,
                sourceFile,
                List.of(),
                InputStream.nullInputStream(),
                OutputStream.nullOutputStream(),
                OutputStream.nullOutputStream());
    }

    /**
     * Bootstraps Core and one standalone Process whose standard streams use UTF-8. The Process
     * receives no Network authority: its initial {@code network} slot is absent.
     */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend)
            throws IOException {
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                NetworkGrant.NONE,
                null);
    }

    /**
     * Bootstraps Core and one standalone Process, as {@link #bootstrapProcess(Path,
     * ProtosModuleResolver, List, ProtosProcessStandardStreamBinding.ReadableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend)}, under the owning host's explicit
     * Network selection (D047/D173).
     *
     * <p>{@code runtimeHost} must be the live RuntimeHost that will afterwards host this Process
     * and that stays open for the Process's whole lifetime. With {@link NetworkGrant#HOST_NETWORK}
     * the capability is provisioned on it from the exact Prelude created here, so it delegates to
     * this application's Network prototype and cannot outlive its host. {@link NetworkGrant#NONE}
     * provisions nothing and leaves the host's Network plane uninitialized. This method neither
     * hosts the Process nor closes {@code runtimeHost}; on failure the caller still owns the host.
     */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(runtimeHost, "runtimeHost");
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                runtimeHost);
    }

    /**
     * Explicit host selection of the optional D223-A1 Resolver grant. It is independent of
     * {@link NetworkGrant}: {@link #NONE} leaves the initial {@code resolver} slot absent whatever
     * Network grant is selected, and no CLI or default policy selects {@link #HOST_RESOLVER}.
     */
    public enum ResolverGrant {
        NONE,
        HOST_RESOLVER
    }

    /** Independent, explicit wall-clock authorization; default denial. */
    public enum ClockGrant {
        NONE,
        HOST_CLOCK
    }

    /**
     * Independent, explicit external OS execution authorization (EXTERNAL_PROCESS.md §1); default
     * denial. {@link #HOST_EXECUTION} widens neither Filesystem, Network, Resolver, Entropy nor
     * Clock authority, and every overload without this selection denies it.
     */
    public enum ExecutionGrant {
        NONE,
        /** Loads the native process provider before guest execution; failure refuses the start. */
        HOST_EXECUTION,
        /**
         * The same authority for a grant the user did not request explicitly: the native process
         * provider is loaded by the first launch, which fails if the load does.
         */
        HOST_EXECUTION_LOADED_ON_FIRST_START
    }

    /**
     * Independent, explicit monotonic Timing authorization (TIMING.md); default denial. No other
     * selection implies {@link #HOST_TIMING}, and every overload without this selection denies it.
     */
    public enum TimingGrant {
        NONE,
        HOST_TIMING
    }

    /** D243-C independent host entropy selection; existing entry points default to NONE. */
    public enum EntropyGrant {
        NONE,
        HOST_ENTROPY
    }

    /**
     * As {@link #bootstrapProcess(Path, ProtosModuleResolver, List,
     * ProtosProcessStandardStreamBinding.ReadableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend, NetworkGrant, ProtosPolyglotRuntimeHost)},
     * additionally applying the embedder's independent Resolver selection. With {@link
     * ResolverGrant#HOST_RESOLVER} the capability is provisioned on {@code runtimeHost} from the
     * exact Prelude created here.
     */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(runtimeHost, "runtimeHost");
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                runtimeHost);
    }

    /**
     * Explicit host selection of the optional D248-B standalone Filesystem grant: one existing
     * host directory whose recursive namespace becomes the RootActor's bootstrap-local {@code
     * filesystem}. It is independent of {@link NetworkGrant} and {@link ResolverGrant}; {@link
     * #NONE} leaves the initial {@code filesystem} slot absent. The host root is never published
     * to guest code.
     *
     * <p>The provider policy is fixed by the host at construction and selected exactly once at
     * provisioning, never by fallback: the existing constructors, {@link #directory} and {@link
     * #directoryWithOrdinaryAccessProfile} select the reinforced Linux provider, as before; only
     * {@link #portableDirectory} selects the portable ordinary controlled-namespace provider
     * (D280-P2), which relies on a host-controlled namespace and is not reinforced confinement.
     *
     * @param authorizedRoot the absolute host directory, or {@code null} for {@link #NONE}
     * @param ordinaryAccessProfileAssured explicit host assertion of the ordinary access profile
     *     and protected bindings documented by {@link FilesystemGrant#directoryWithOrdinaryAccessProfile(Path)}
     * @param portable whether the portable ordinary provider was explicitly selected
     * @param unavailable receives the reason when an optional grant cannot be provisioned and is
     *     therefore omitted, or {@code null} for a grant whose failure refuses the bootstrap
     * @param hostPathsBase the absolute launch directory of an independent {@code hostPaths}
     *     grant, or {@code null} when that capability is not granted
     */
    public record FilesystemGrant(
            Path authorizedRoot,
            boolean ordinaryAccessProfileAssured,
            boolean portable,
            Consumer<String> unavailable,
            Path hostPathsBase) {
        public static final FilesystemGrant NONE = new FilesystemGrant(null);

        public FilesystemGrant(
                Path authorizedRoot, boolean ordinaryAccessProfileAssured, boolean portable) {
            this(authorizedRoot, ordinaryAccessProfileAssured, portable, null, null);
        }

        public FilesystemGrant(Path authorizedRoot) {
            this(authorizedRoot, false);
        }

        /** The reinforced grant form, unchanged. */
        public FilesystemGrant(Path authorizedRoot, boolean ordinaryAccessProfileAssured) {
            this(authorizedRoot, ordinaryAccessProfileAssured, false);
        }

        public FilesystemGrant {
            if (authorizedRoot == null && ordinaryAccessProfileAssured) {
                throw new IllegalArgumentException("ordinary access assurance requires a Filesystem root");
            }
            if (authorizedRoot == null && portable) {
                throw new IllegalArgumentException("a portable Filesystem mode requires a Filesystem root");
            }
            if (portable && ordinaryAccessProfileAssured) {
                throw new IllegalArgumentException(
                        "a portable Filesystem grant cannot assert the ordinary access profile");
            }
            if (authorizedRoot == null && unavailable != null) {
                throw new IllegalArgumentException("an optional Filesystem grant requires a Filesystem root");
            }
            if (authorizedRoot != null && !authorizedRoot.isAbsolute()) {
                throw new IllegalArgumentException("authorized Filesystem root must be absolute");
            }
            if (hostPathsBase != null && !hostPathsBase.isAbsolute()) {
                throw new IllegalArgumentException("host paths base must be absolute");
            }
        }

        /** The reinforced Linux grant of one directory, unchanged. */
        public static FilesystemGrant directory(Path authorizedRoot) {
            return new FilesystemGrant(Objects.requireNonNull(authorizedRoot, "authorizedRoot"));
        }

        /**
         * Explicit portable ordinary controlled-namespace grant of one directory (D280-P2). The
         * host keeps the root, its ancestors, mounts and entry types stable during dependent
         * operations. It never asserts the ordinary access profile, so safe publication stays
         * unavailable, and it never falls back to or from the reinforced provider.
         */
        public static FilesystemGrant portableDirectory(Path authorizedRoot) {
            return new FilesystemGrant(
                    Objects.requireNonNull(authorizedRoot, "authorizedRoot"), false, true);
        }

        /**
         * As {@link #portableDirectory}, for a grant the user did not request explicitly: when the
         * directory cannot be provisioned, the program starts without {@code filesystem} and
         * {@code unavailable} receives the reason once, before guest execution.
         */
        public static FilesystemGrant portableDirectoryIfAvailable(
                Path authorizedRoot, Consumer<String> unavailable) {
            return new FilesystemGrant(
                    Objects.requireNonNull(authorizedRoot, "authorizedRoot"),
                    false,
                    true,
                    Objects.requireNonNull(unavailable, "unavailable"),
                    null);
        }

        /**
         * This selection plus the independent {@code hostPaths} capability, whose relative text
         * starts at {@code base}. The base is not observed here: an unusable one only makes the
         * location of relative text fail.
         */
        public FilesystemGrant withHostPaths(Path base) {
            return new FilesystemGrant(
                    authorizedRoot,
                    ordinaryAccessProfileAssured,
                    portable,
                    unavailable,
                    Objects.requireNonNull(base, "base"));
        }

        /**
         * Asserts an ordinary POSIX access profile for this grant: no relevant ACL, default ACL
         * or security metadata, stable access metadata, and protected staging and parent bindings
         * throughout publication and cleanup. The host must establish these conditions; the
         * runtime neither discovers nor proves them from the selected directory or its mode.
         */
        public static FilesystemGrant directoryWithOrdinaryAccessProfile(Path authorizedRoot) {
            return new FilesystemGrant(
                    Objects.requireNonNull(authorizedRoot, "authorizedRoot"), true);
        }

        public boolean granted() {
            return authorizedRoot != null;
        }

        public boolean hostPathsGranted() {
            return hostPathsBase != null;
        }
    }

    /**
     * Expected host provisioning failure of a {@link FilesystemGrant}: the selected root is
     * absent, not a directory, a final symbolic link, or cannot be confined by the host provider.
     * It is raised before any guest source executes and is an application bootstrap failure, not
     * an internal runtime defect.
     */
    public static final class FilesystemGrantProvisioningException extends IOException {
        private static final long serialVersionUID = 1L;

        FilesystemGrantProvisioningException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Expected host provisioning failure of an {@link ExecutionGrant}: the native process provider
     * cannot be loaded. Like {@link FilesystemGrantProvisioningException}, it is raised before any
     * guest source executes and is an application bootstrap failure.
     */
    public static final class ExecutionGrantProvisioningException extends IOException {
        private static final long serialVersionUID = 1L;

        ExecutionGrantProvisioningException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Process-local provisioning of the optional Filesystem and {@code hostPaths} grants. {@link
     * #marker()} and {@link #hostPaths()} are passed to {@link
     * ProtosStandaloneProcessBootstrap#create}; {@link #bind} then installs the operations on the
     * new RootActor activation and transfers the custody of both to {@code runtimeHost} for
     * exactly that Process. Until that transfer {@link #close()}
     * releases the backend; afterwards it does nothing.
     */
    static final class FilesystemProvisioning implements AutoCloseable {
        private static final FilesystemProvisioning NONE =
                new FilesystemProvisioning(null, null, null, null);

        private final ProtosStandardFilesystemProtocol.Backend backend;
        /** The same object as {@link #backend}, through its revocation custody. */
        private final AutoCloseable custody;
        private final ProtosFilesystemValue marker;
        private final Path hostPathsBase;
        private final ProtosHostPathsValue hostPaths;
        private final ProtosOrdinaryTreeFilesystemBackend hostPathsCustody;
        private boolean transferred;

        private FilesystemProvisioning(
                ProtosStandardFilesystemProtocol.Backend backend,
                AutoCloseable custody,
                ProtosFilesystemValue marker,
                Path hostPathsBase) {
            this.backend = backend;
            this.custody = custody;
            this.marker = marker;
            this.hostPathsBase = hostPathsBase;
            this.hostPaths = hostPathsBase == null ? null : new ProtosHostPathsValue();
            this.hostPathsCustody =
                    hostPathsBase == null
                            ? null
                            : ProtosOrdinaryTreeFilesystemBackend.custodyForLocatedDirectories(
                                    hostPathsBase);
        }

        /**
         * Selects the grant's provider exactly once: the portable ordinary provider for an
         * explicitly portable grant, otherwise the unchanged reinforced Linux provider. A provider
         * failure refuses the grant, or omits an optional one after reporting it; no other provider
         * is ever attempted.
         */
        static FilesystemProvisioning provision(FilesystemGrant grant)
                throws FilesystemGrantProvisioningException {
            Objects.requireNonNull(grant, "filesystemGrant");
            if (!grant.granted()) {
                return withoutFilesystem(grant);
            }
            try {
                if (grant.portable()) {
                    ProtosOrdinaryTreeFilesystemBackend portable =
                            ProtosOrdinaryTreeFilesystemBackend.provisionWritable(
                                    grant.authorizedRoot());
                    return new FilesystemProvisioning(
                            portable,
                            portable,
                            new ProtosFilesystemValue(),
                            grant.hostPathsBase());
                }
                ProtosLinuxConfinedReadWriteTreeFilesystemBackend reinforced =
                        ProtosLinuxConfinedReadWriteTreeFilesystemBackend.provision(
                                grant.authorizedRoot(), grant.ordinaryAccessProfileAssured());
                return new FilesystemProvisioning(
                        reinforced,
                        reinforced,
                        new ProtosFilesystemValue(),
                        grant.hostPathsBase());
            } catch (IOException | RuntimeException failure) {
                String reason =
                        "cannot authorize Filesystem root "
                                + grant.authorizedRoot()
                                + ": "
                                + failure.getMessage();
                if (grant.unavailable() != null) {
                    grant.unavailable().accept(reason);
                    return withoutFilesystem(grant);
                }
                throw new FilesystemGrantProvisioningException(reason, failure);
            }
        }

        private static FilesystemProvisioning withoutFilesystem(FilesystemGrant grant) {
            return grant.hostPathsGranted()
                    ? new FilesystemProvisioning(null, null, null, grant.hostPathsBase())
                    : NONE;
        }

        /** The uninitialized Filesystem marker, or {@code null} when none was granted. */
        ProtosFilesystemValue marker() {
            return marker;
        }

        /** The uninitialized {@code hostPaths} marker, or {@code null} when it was not granted. */
        ProtosHostPathsValue hostPaths() {
            return hostPaths;
        }

        /**
         * Binds the markers to the exact RootActor bootstrap activation, before any guest source
         * runs, and transfers backend custody to {@code runtimeHost} for this Process only.
         */
        void bind(
                ProtosStandaloneProcessBootstrap.Result bootstrap,
                ProtosPrelude prelude,
                ProtosPolyglotRuntimeHost runtimeHost) {
            if (backend == null && hostPaths == null) {
                return;
            }
            Objects.requireNonNull(runtimeHost, "runtimeHost");
            if (backend != null) {
                ProtosStandardFilesystemProtocol.installOperations(
                        marker,
                        prelude.bytesPrototypeForRuntime(),
                        bootstrap.activation(),
                        backend);
            }
            if (hostPaths != null) {
                ProtosHostPathsHostFacility.install(
                        hostPaths, prelude, bootstrap.activation(), hostPathsBase, hostPathsCustody);
            }
            runtimeHost.attachProcessFilesystemForRuntime(
                    bootstrap.process(), hostPaths == null ? custody : this::revoke);
            transferred = true;
        }

        /** Revokes both grants, the Filesystem one even when releasing a located File fails. */
        private void revoke() throws Exception {
            try {
                hostPathsCustody.close();
            } finally {
                if (custody != null) {
                    custody.close();
                }
            }
        }

        @Override
        public void close() {
            if (custody == null || transferred) {
                return;
            }
            // Revocation of an untransferred backend publishes no Protos-visible result.
            try {
                custody.close();
            } catch (Exception revocationFailure) {
                // The backend refuses every operation either way; startup reports its own outcome.
            }
        }
    }

    /**
     * As {@link #bootstrapProcess(Path, ProtosModuleResolver, List,
     * ProtosProcessStandardStreamBinding.ReadableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend,
     * ProtosProcessStandardStreamBinding.WritableBackend, NetworkGrant, ResolverGrant,
     * ProtosPolyglotRuntimeHost)}, additionally applying the host's independent D248-B Filesystem
     * selection. A granted root is securely provisioned after Core bootstrap and before the
     * Process exists; its backend is then owned by {@code runtimeHost} for this Process and is
     * revoked at Process termination or when {@code runtimeHost} closes.
     *
     * @throws FilesystemGrantProvisioningException when the granted root cannot be provisioned;
     *     no Process was created and nothing remains open
     */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                ClockGrant.NONE,
                filesystemGrant,
                runtimeHost);
    }

    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                filesystemGrant,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                filesystemGrant,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(filesystemGrant, "filesystemGrant");
        Objects.requireNonNull(runtimeHost, "runtimeHost");
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                filesystemGrant,
                runtimeHost);
    }

    /** D243-C source compatibility: no Filesystem grant. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot, ProtosModuleResolver moduleResolver, List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant, ResolverGrant resolverGrant, EntropyGrant entropyGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                ClockGrant.NONE,
                runtimeHost);
    }

    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot, ProtosModuleResolver moduleResolver, List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant, ResolverGrant resolverGrant, EntropyGrant entropyGrant, ClockGrant clockGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot, ProtosModuleResolver moduleResolver, List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant, ResolverGrant resolverGrant, EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return bootstrapProcess(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot, ProtosModuleResolver moduleResolver, List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant, ResolverGrant resolverGrant, EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return bootstrapProcess(coreRoot, moduleResolver, applicationArguments,
                stdinBackend, stdoutBackend, stderrBackend, networkGrant, resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant, FilesystemGrant.NONE, runtimeHost);
    }

    /** D248-B source compatibility: no Entropy grant. */
    public static ProtosStandaloneProcessBootstrap.Result bootstrapProcess(
            Path coreRoot, ProtosModuleResolver moduleResolver, List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant, ResolverGrant resolverGrant, FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return bootstrapProcess(coreRoot, moduleResolver, applicationArguments,
                stdinBackend, stdoutBackend, stderrBackend, networkGrant, resolverGrant,
                EntropyGrant.NONE, filesystemGrant, runtimeHost);
    }

    /** {@code runtimeHost} is consulted only for a HOST grant. */
    private static ProtosStandaloneProcessBootstrap.Result bootstrapProcessWithGrant(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                ResolverGrant.NONE,
                runtimeHost);
    }

    private static ProtosStandaloneProcessBootstrap.Result bootstrapProcessWithGrant(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                EntropyGrant.NONE,
                FilesystemGrant.NONE,
                runtimeHost);
    }

    private static ProtosStandaloneProcessBootstrap.Result bootstrapProcessWithGrant(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return bootstrapProcessWithGrant(
                coreRoot,
                moduleResolver,
                applicationArguments,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                networkGrant,
                resolverGrant,
                entropyGrant,
                ClockGrant.NONE, ExecutionGrant.NONE, TimingGrant.NONE,
                filesystemGrant,
                runtimeHost);
    }

    private static ProtosStandaloneProcessBootstrap.Result bootstrapProcessWithGrant(
            Path coreRoot,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(coreRoot, moduleResolver);
        ProtosEncodingValue utf8 = utf8(prelude);
        ProtosNetworkCapabilityValue network =
                switch (networkGrant) {
                    case NONE -> null;
                    case HOST_NETWORK -> runtimeHost.provisionHostNetwork(prelude);
                };
        ProtosResolverCapabilityValue resolver =
                switch (resolverGrant) {
                    case NONE -> null;
                    case HOST_RESOLVER -> runtimeHost.provisionHostResolver(prelude);
                };
        try (FilesystemProvisioning filesystem = FilesystemProvisioning.provision(filesystemGrant)) {
            ProtosEntropyCapabilityValue entropy =
                    switch (entropyGrant) {
                        case NONE -> null;
                        case HOST_ENTROPY -> runtimeHost.provisionHostEntropy(prelude);
                    };
            ProtosClockCapabilityValue clock = null;
            ProtosTimingCapabilityValue timing = null;
            ProtosExternalExecutionCapabilityValue execution = null;
            ProtosStandaloneProcessBootstrap.Result bootstrap;
            try {
                clock = clockGrant == ClockGrant.HOST_CLOCK
                        ? runtimeHost.provisionHostClock(prelude) : null;
                timing = timingGrant == TimingGrant.HOST_TIMING
                        ? runtimeHost.provisionHostTiming(prelude) : null;
                // Bound to the Process Context that later hosts this Process; never widens other
                // authority and is withdrawn if that Context cannot create processes.
                execution = executionGrant == ExecutionGrant.NONE
                        ? null
                        : runtimeHost.provisionHostExecution(
                                prelude,
                                HOST_ENVIRONMENT_NAME_DOMAIN,
                                executionGrant
                                        == ExecutionGrant.HOST_EXECUTION_LOADED_ON_FIRST_START);
                bootstrap = ProtosStandaloneProcessBootstrap.create(
                        prelude,
                        applicationArguments,
                        HOST_ENVIRONMENT_NAME_DOMAIN,
                        hostEnvironmentEntries(),
                        stdinBackend,
                        stdoutBackend,
                        stderrBackend,
                        // An absent stdin has no Encoding association either.
                        stdinBackend == null ? null : utf8,
                        utf8,
                        utf8,
                        filesystem.marker(),
                        network,
                        resolver,
                        entropy, clock, execution, timing, filesystem.hostPaths());
            } catch (IOException | RuntimeException | Error failure) {
                if (execution != null) execution.retireForRuntime();
                if (clock != null) clock.retireForRuntime();
                if (timing != null) timing.retireForRuntime();
                if (entropy != null) {
                    entropy.retireForRuntime();
                }
                throw failure;
            }
            boolean bound = false;
            try {
                // Bind the confined Filesystem before the initial source can run.
                filesystem.bind(bootstrap, prelude, runtimeHost);
                bound = true;
            } finally {
                if (!bound) {
                    bootstrap.process().requestTerminationForRuntime();
                }
            }
            return bootstrap;
        }
    }

    /**
     * Binds the bootstrapped Process to a Process-scoped Polyglot Context of {@code runtimeHost}.
     * On failure the Process is terminated and the runtime host closed, so the caller owns neither.
     */
    public static ProtosPolyglotProcessContext bindProcess(
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosPolyglotRuntimeHost runtimeHost,
            InputStream in,
            OutputStream out,
            OutputStream err) {
        boolean bound = false;
        try {
            ProtosPolyglotProcessContext processContext =
                    runtimeHost.hostProcess(bootstrap.process(), in, out, err);
            bound = true;
            return processContext;
        } finally {
            if (!bound) {
                bootstrap.process().requestTerminationForRuntime();
                runtimeHost.close();
            }
        }
    }

    /**
     * Executes the direct-file entry module in the bootstrapped, already hosted Process and
     * returns its terminal outcome.
     */
    public static ProtosExecutionOutcome executeDirectFile(
            ProtosDirectFileModuleResolver resolver, ProtosActivation activation)
            throws IOException {
        return executeDirectFile(resolver, activation, null);
    }

    /** Executes the initial SOURCE with an optional exact RootTask association. */
    public static ProtosExecutionOutcome executeDirectFile(
            ProtosDirectFileModuleResolver resolver, ProtosActivation activation,
            Consumer<ProtosTask> association) throws IOException {
        ProtosPrelude prelude =
                activation
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "direct-file entry requires an owning Core prelude"));
        return ProtosCanonicalInitialModuleExecution.execute(
                prelude, resolver, resolver.entryModule(), activation, null, association);
    }

    /**
     * D225-B1 explicit host opt-in: runs the RootActor message-service bootstrap of the
     * bootstrapped, already hosted Process instead of a direct-file entry, and waits for its
     * outcome.
     *
     * <p>The existing RootActor loads {@code entryModule} once as its canonical initial module,
     * with exactly the bootstrap-local slots the Process was provisioned with, invokes the local
     * slot {@code bootstrapBinding} and installs its result as its behavior at the single READY
     * cutover; the RootActor then serves ordinary Actor messages. Nothing is parsed per message and
     * no behavior is created here. This method neither closes nor terminates a Process that
     * reached READY.
     *
     * @return true when the RootActor reached READY with its initial behavior; false when
     *     initialization failed with a Protos Error, which terminated the Process
     * @throws IOException when a host failure prevented initialization; the Process is terminated
     */
    public static boolean bootstrapRootActorService(
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosModuleKey entryModule,
            String bootstrapBinding)
            throws IOException {
        return bootstrapRootActorService(bootstrap, entryModule, bootstrapBinding, Map.of());
    }

    /**
     * As the overload without host locals, additionally giving the RootActor's initial module the
     * local slots {@code hostLocals}. A name that is already a bootstrap-local slot is a host
     * failure.
     */
    static boolean bootstrapRootActorService(
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosModuleKey entryModule,
            String bootstrapBinding,
            Map<String, ?> hostLocals)
            throws IOException {
        Objects.requireNonNull(bootstrap, "bootstrap");
        Objects.requireNonNull(entryModule, "entryModule");
        Objects.requireNonNull(bootstrapBinding, "bootstrapBinding");
        ProtosProcessRuntime process = bootstrap.process();
        ProtosPrelude prelude =
                bootstrap.activation()
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "RootActor service bootstrap requires an owning Core prelude"));
        CompletableFuture<Boolean> outcome =
                ProtosActorBootstrap.startRootService(
                        process, prelude, entryModule, bootstrapBinding, hostLocals);
        /*
         * I158 / D251-A1: synchronous for the host only. The guest initialization may suspend in
         * pending Future.value() calls; it then holds no scheduler carrier, and this host thread
         * (never a carrier) waits for the real terminal outcome: READY, initialization failure or
         * termination. A suspension never completes this Future provisionally.
         */
        boolean ready;
        try {
            ready = outcome.join();
        } catch (CompletionException hostFailure) {
            throw new IOException("RootActor service bootstrap failed", hostFailure.getCause());
        }
        // READY is a historical bootstrap outcome, not a promise that the
        // Actor remains alive while the host observes the result.
        return ready;
    }

    static ProtosEncodingValue utf8(ProtosPrelude prelude) {
        Object value =
                prelude.encodingPrototype()
                        .readLocalSlot("UTF8")
                        .orElseThrow(
                                () -> new IllegalStateException("Core Encoding.UTF8 is missing"));
        if (!(value instanceof ProtosEncodingValue encoding)) {
            throw new IllegalStateException("Core Encoding.UTF8 is not an Encoding descriptor");
        }
        return encoding;
    }

    public static List<ProtosEnvironmentValue.NativeEntry> hostEnvironmentEntries() {
        ArrayList<ProtosEnvironmentValue.NativeEntry> entries = new ArrayList<>();
        for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
            entries.add(
                    new ProtosEnvironmentValue.NativeEntry(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(entries);
    }

    /**
     * Use the JDK's native ProcessBuilder environment map itself as the probe for native
     * environment-name representability and name identity. This avoids inventing a POSIX/Windows
     * Unicode case-folding policy in Core and does not mutate this JVM's real environment.
     */
    public static final ProtosEnvironmentValue.NativeNameDomain HOST_ENVIRONMENT_NAME_DOMAIN =
            new ProtosEnvironmentValue.NativeNameDomain() {
                @Override
                public boolean sameCapturedName(String left, String right) {
                    return nativeEnvironmentNameMatches(left, right);
                }

                @Override
                public boolean isQueryRepresentable(String name) {
                    Map<String, String> probe = new ProcessBuilder().environment();
                    probe.clear();
                    try {
                        probe.put(name, "");
                        return probe.size() == 1 && probe.containsKey(name);
                    } catch (IllegalArgumentException | NullPointerException invalid) {
                        return false;
                    }
                }

                @Override
                public boolean matchesQuery(String captured, String query) {
                    return nativeEnvironmentNameMatches(captured, query);
                }
            };

    private static boolean nativeEnvironmentNameMatches(String captured, String query) {
        Map<String, String> probe = new ProcessBuilder().environment();
        probe.clear();
        try {
            probe.put(captured, "");
            return probe.containsKey(query);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return false;
        }
    }

    public static ProtosProcessStandardStreamBinding.ReadableBackend readableBackend(
            InputStream in) {
        return (maxBytes, completion) -> {
            Thread worker =
                    Thread.ofVirtual()
                            .name("protos-stdin-read")
                            .start(
                                    () -> {
                                        ByteArrayOutputStream captured =
                                                new ByteArrayOutputStream(
                                                        Math.min(maxBytes, 8192));
                                        try {
                                            int first = in.read();
                                            if (first < 0) {
                                                completion.eof();
                                                return;
                                            }
                                            captured.write(first);

                                            while (captured.size() < maxBytes) {
                                                int available = in.available();
                                                if (available <= 0) break;
                                                int wanted =
                                                        Math.min(
                                                                maxBytes - captured.size(),
                                                                available);
                                                byte[] more = in.readNBytes(wanted);
                                                if (more.length == 0) break;
                                                captured.write(more, 0, more.length);
                                            }
                                            completion.data(captured.toByteArray());
                                        } catch (IOException failure) {
                                            /*
                                             * Preserve any already consumed prefix as progress.
                                             * If cancellation has already won, the Process-stream
                                             * binding will put that prefix back in its semantic
                                             * unread buffer instead of committing it.
                                             */
                                            if (captured.size() > 0) {
                                                completion.data(captured.toByteArray());
                                            } else {
                                                completion.failed();
                                            }
                                        }
                                    });
            return worker::interrupt;
        };
    }

    public static ProtosProcessStandardStreamBinding.WritableBackend writableBackend(
            OutputStream stream) {
        return (bytes, completion) -> {
            try {
                /*
                 * Keep the portable write commitment synchronous with this call. Writing to the
                 * stream does not imply an explicit Protos flush operation.
                 */
                stream.write(bytes, 0, bytes.length);
                completion.succeeded();
            } catch (IOException | RuntimeException failure) {
                completion.failed(0);
            }
            return () -> {};
        };
    }
}
