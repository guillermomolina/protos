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

import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosResolverCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosClockCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ResolverGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.EntropyGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ClockGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.TimingGrant;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosProcessStandardStreamBinding;
import com.guillermomolina.protos.runtime.ProtosTask;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Wires one detached workspace package plan into one fresh application Process.
 *
 * <p>This boundary owns application Process construction/lifecycle only. It receives no Package
 * Tool Process, activation, Filesystem or mutable Protos plan. The package resolver is reconstructed
 * from the detached DTO and the canonical initial module is executed through C2A.
 *
 * <p>The application Process receives no Network authority unless the owning host explicitly
 * selects {@link NetworkGrant#HOST_NETWORK} (D047/D173). The capability is then provisioned from
 * the exact application Prelude on the same live {@link ProtosPolyglotRuntimeHost} that hosts the
 * Process, so it can neither delegate to another Prelude's Network prototype nor outlive its host.
 */
public final class ProtosWorkspacePackageApplicationExecution {
    private ProtosWorkspacePackageApplicationExecution() {}

    /**
     * Hosting-level selection of whether the owning host grants the application Process its
     * initial {@code network} binding. This selection is policy-neutral: it carries no CLI,
     * manifest or environment spelling, and the resulting capability is never created by the
     * selecting caller but only here, for the exact application Prelude.
     */
    public enum NetworkGrant {
        /** No Network authority; the initial {@code network} slot is absent. */
        NONE,
        /** Provision one host Network capability on the RuntimeHost hosting the Process. */
        HOST_NETWORK
    }

    public record Request(
            Path coreRoot,
            Path projectRoot,
            ProtosPackageExecutionPlan plan,
            ProtosModuleResolver standardLibraryResolver,
            String entryLogicalModule,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            String stdinEncodingBinding,
            String stdoutEncodingBinding,
            String stderrEncodingBinding,
            ProtosStandaloneHostedExecution.FilesystemGrant filesystemGrant) {
        /** Request without a D248-B Filesystem grant. */
        public Request(
                Path coreRoot,
                Path projectRoot,
                ProtosPackageExecutionPlan plan,
                ProtosModuleResolver standardLibraryResolver,
                String entryLogicalModule,
                List<String> applicationArguments,
                ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
                List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
                ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
                ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
                ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
                String stdinEncodingBinding,
                String stdoutEncodingBinding,
                String stderrEncodingBinding) {
            this(
                    coreRoot,
                    projectRoot,
                    plan,
                    standardLibraryResolver,
                    entryLogicalModule,
                    applicationArguments,
                    environmentNameDomain,
                    environmentEntries,
                    stdinBackend,
                    stdoutBackend,
                    stderrBackend,
                    stdinEncodingBinding,
                    stdoutEncodingBinding,
                    stderrEncodingBinding,
                    ProtosStandaloneHostedExecution.FilesystemGrant.NONE);
        }

        public Request {
            Objects.requireNonNull(filesystemGrant, "filesystemGrant");
            Objects.requireNonNull(coreRoot, "coreRoot");
            Objects.requireNonNull(projectRoot, "projectRoot");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(standardLibraryResolver, "standardLibraryResolver");
            Objects.requireNonNull(entryLogicalModule, "entryLogicalModule");
            Objects.requireNonNull(applicationArguments, "applicationArguments");
            Objects.requireNonNull(environmentNameDomain, "environmentNameDomain");
            Objects.requireNonNull(environmentEntries, "environmentEntries");
            applicationArguments = List.copyOf(applicationArguments);
            environmentEntries = List.copyOf(environmentEntries);
            requireNonEmptyEncodingBinding(stdinEncodingBinding, "stdinEncodingBinding");
            requireNonEmptyEncodingBinding(stdoutEncodingBinding, "stdoutEncodingBinding");
            requireNonEmptyEncodingBinding(stderrEncodingBinding, "stderrEncodingBinding");
        }

        ApplicationAuthority authority() {
            return new ApplicationAuthority(
                    applicationArguments,
                    environmentNameDomain,
                    environmentEntries,
                    stdinBackend,
                    stdoutBackend,
                    stderrBackend,
                    stdinEncodingBinding,
                    stdoutEncodingBinding,
                    stderrEncodingBinding,
                    filesystemGrant);
        }
    }

    public static ProtosExecutionOutcome execute(Request request) throws IOException {
        Objects.requireNonNull(request, "request");
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            return execute(request, ignored -> {}, NetworkGrant.NONE, runtimeHost);
        }
    }

    static ProtosExecutionOutcome execute(
            Request request, NetworkGrant networkGrant, ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(request, ignored -> {}, networkGrant, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request, Consumer<ProtosProcessRuntime> processObserver) throws IOException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(processObserver, "processObserver");
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            return execute(request, processObserver, NetworkGrant.NONE, runtimeHost);
        }
    }

    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request, processObserver, networkGrant,
                EntropyGrant.NONE, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(request, processObserver, networkGrant, entropyGrant, ClockGrant.NONE, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request,
                processObserver,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request,
                processObserver,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request,
                processObserver,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request,
                processObserver,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(
                request,
                processObserver,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return execute(request, processObserver, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, runtimeHost, null, null, null);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            Consumer<ProtosProcessRuntime> processObserver,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal) throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(processObserver, "processObserver");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(runtimeHost, "runtimeHost");

        ProtosWorkspacePackageModuleResolver resolver =
                new ProtosWorkspacePackageModuleResolver(
                        request.projectRoot(),
                        request.plan(),
                        request.standardLibraryResolver());
        ProtosModuleKey entryKey = resolver.entryModule(request.entryLogicalModule());
        return executeEntry(
                request.coreRoot(),
                resolver,
                entryKey,
                request.authority(),
                networkGrant,
                resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                false,
                "workspace package application Process failed",
                processObserver,
                runtimeHost, applicationStart, association, applicationTerminal);
    }

    /**
     * Explicit application bootstrap authority shared by every package-backed application route:
     * arguments, environment, standard-stream backends, exact Encoding bindings and the optional
     * D248-B Filesystem grant. The grant is the CLI-selected host directory, never the project
     * root, and it reaches only the application Process bootstrapped from this authority.
     */
    record ApplicationAuthority(
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            String stdinEncodingBinding,
            String stdoutEncodingBinding,
            String stderrEncodingBinding,
            ProtosStandaloneHostedExecution.FilesystemGrant filesystemGrant) {
        ApplicationAuthority(
                List<String> applicationArguments,
                ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
                List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
                ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
                ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
                ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
                String stdinEncodingBinding,
                String stdoutEncodingBinding,
                String stderrEncodingBinding) {
            this(
                    applicationArguments,
                    environmentNameDomain,
                    environmentEntries,
                    stdinBackend,
                    stdoutBackend,
                    stderrBackend,
                    stdinEncodingBinding,
                    stdoutEncodingBinding,
                    stderrEncodingBinding,
                    ProtosStandaloneHostedExecution.FilesystemGrant.NONE);
        }

        ApplicationAuthority {
            Objects.requireNonNull(filesystemGrant, "filesystemGrant");
            Objects.requireNonNull(applicationArguments, "applicationArguments");
            Objects.requireNonNull(environmentNameDomain, "environmentNameDomain");
            Objects.requireNonNull(environmentEntries, "environmentEntries");
            applicationArguments = List.copyOf(applicationArguments);
            environmentEntries = List.copyOf(environmentEntries);
            requireNonEmptyEncodingBinding(stdinEncodingBinding, "stdinEncodingBinding");
            requireNonEmptyEncodingBinding(stdoutEncodingBinding, "stdoutEncodingBinding");
            requireNonEmptyEncodingBinding(stderrEncodingBinding, "stderrEncodingBinding");
        }
    }

    /**
     * Bootstraps one fresh application Process over {@code resolver} and executes the canonical
     * initial module {@code entryKey}. Termination of the Process is always requested before
     * return; with {@code awaitTermination} this method also waits until the Process is
     * TERMINATED, so a caller may release resources the resolver borrows immediately afterwards.
     *
     * <p>With {@link NetworkGrant#HOST_NETWORK} the Network capability is provisioned from the
     * Prelude created here on {@code runtimeHost}, which also hosts the Process; the caller keeps
     * that host open until after this method returns.
     */
    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot, resolver, entryKey, authority,
                networkGrant, EntropyGrant.NONE, awaitTermination,
                failureMessage, processObserver, runtimeHost);
    }

    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                awaitTermination,
                failureMessage,
                processObserver,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost) throws IOException {
        return executeEntry(coreRoot, resolver, entryKey, authority, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, awaitTermination, failureMessage, processObserver, runtimeHost, null, null, null);
    }

    static ProtosExecutionOutcome executeEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal) throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(coreRoot, resolver);

        ProtosEncodingValue stdinEncoding =
                requireEncoding(prelude, authority.stdinEncodingBinding());
        ProtosEncodingValue stdoutEncoding =
                requireEncoding(prelude, authority.stdoutEncodingBinding());
        ProtosEncodingValue stderrEncoding =
                requireEncoding(prelude, authority.stderrEncodingBinding());
        ProtosNetworkCapabilityValue network =
                switch (networkGrant) {
                    case NONE -> null;
                    case HOST_NETWORK -> runtimeHost.provisionHostNetwork(prelude);
                };

        ProtosResolverCapabilityValue resolverCapability =
                switch (resolverGrant) {
                    case NONE -> null;
                    case HOST_RESOLVER -> runtimeHost.provisionHostResolver(prelude);
                };
        boolean resolverHandedToProcess = false;
        try {
            try (ProtosStandaloneHostedExecution.FilesystemProvisioning filesystem =
                    ProtosStandaloneHostedExecution.FilesystemProvisioning.provision(
                            authority.filesystemGrant())) {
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
                    execution = executionGrant == ExecutionGrant.NONE
                            ? null
                            : runtimeHost.provisionHostExecution(
                                    prelude,
                                    authority.environmentNameDomain(),
                                    executionGrant
                                            == ExecutionGrant
                                                    .HOST_EXECUTION_LOADED_ON_FIRST_START);
                    bootstrap = createApplicationProcess(
                            prelude, authority, stdinEncoding, stdoutEncoding, stderrEncoding,
                            filesystem, network, resolverCapability, entropy, clock, execution,
                            timing);
                    resolverHandedToProcess = true;
                } catch (IOException | RuntimeException | Error failure) {
                    if (execution != null) execution.retireForRuntime();
                    if (clock != null) clock.retireForRuntime();
                    if (timing != null) timing.retireForRuntime();
                    if (entropy != null) {
                        entropy.retireForRuntime();
                    }
                    throw failure;
                }
                return executeBootstrappedEntry(
                        prelude, resolver, entryKey, bootstrap, filesystem,
                        awaitTermination, failureMessage, processObserver, runtimeHost, applicationStart, association, applicationTerminal);
            }
        } finally {
            if (!resolverHandedToProcess && resolverCapability != null) {
                resolverCapability.retireForRuntime();
            }
        }
    }

    private static ProtosStandaloneProcessBootstrap.Result createApplicationProcess(
            ProtosPrelude prelude,
            ApplicationAuthority authority,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosStandaloneHostedExecution.FilesystemProvisioning filesystem,
            ProtosNetworkCapabilityValue network,
            ProtosResolverCapabilityValue resolverCapability,
            ProtosEntropyCapabilityValue entropy, ProtosClockCapabilityValue clock,
            ProtosExternalExecutionCapabilityValue execution,
            ProtosTimingCapabilityValue timing) {
        return ProtosStandaloneProcessBootstrap.create(
                prelude,
                authority.applicationArguments(),
                authority.environmentNameDomain(),
                authority.environmentEntries(),
                authority.stdinBackend(),
                authority.stdoutBackend(),
                authority.stderrBackend(),
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                filesystem.marker(),
                network,
                resolverCapability,
                entropy, clock, execution, timing, filesystem.hostPaths());
    }

    private static ProtosExecutionOutcome executeBootstrappedEntry(
            ProtosPrelude prelude,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosStandaloneHostedExecution.FilesystemProvisioning filesystem,
            boolean awaitTermination,
            String failureMessage,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal) throws IOException {
        ProtosProcessRuntime process = bootstrap.process();
        ProtosPolyglotProcessContext processContext = null;
        Throwable executionFailure = null;

        try {
            // Same marker/bootstrap/operation binding as a standalone SOURCE entry; the Process is
            // terminated below if binding fails, before any guest source runs.
            filesystem.bind(bootstrap, prelude, runtimeHost);
            processContext =
                    runtimeHost.hostProcess(
                            process,
                            InputStream.nullInputStream(),
                            OutputStream.nullOutputStream(),
                            OutputStream.nullOutputStream());
            processObserver.accept(process);
            if (applicationStart != null) applicationStart.run();
            return ProtosCanonicalInitialModuleExecution.execute(
                    prelude,
                    resolver,
                    entryKey,
                    bootstrap.activation(), null, association);
        } catch (IOException failure) {
            executionFailure = failure;
            throw failure;
        } catch (RuntimeException failure) {
            IOException wrapped = new IOException(failureMessage, failure);
            executionFailure = wrapped;
            throw wrapped;
        } catch (Error failure) {
            executionFailure = failure;
            throw failure;
        } finally {
            try {
                Throwable sealingFailure = null;
                try {
                    if (applicationTerminal != null) applicationTerminal.run();
                } catch (RuntimeException | Error failure) {
                    sealingFailure = failure;
                    throw failure;
                } finally {
                    try {
                        process.requestTerminationForRuntime();
                        if (awaitTermination && processContext != null) {
                            process.awaitTerminationForRuntime();
                            processContext.awaitTerminalDispositionForRuntime();
                        }
                    } catch (RuntimeException | Error retirementFailure) {
                        if (sealingFailure != null) {
                            if (sealingFailure != retirementFailure) sealingFailure.addSuppressed(retirementFailure);
                        } else throw retirementFailure;
                    }
                }
            } catch (RuntimeException | Error retirementFailure) {
                if (executionFailure != null) {
                    if (executionFailure != retirementFailure) executionFailure.addSuppressed(retirementFailure);
                } else throw retirementFailure;
            }
        }
    }


    /**
     * Executes the exported RootActor MODULE service binding. Unlike
     * executeEntry, this method never closes a READY service merely because
     * bootstrap returned. The borrowed resolver, runtime host and any external
     * package custody must remain alive until Process termination.
     *
     * @return true for normal service termination, false for a failed
     *     bootstrap or fatal RootActor failure
     */
    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot, resolver, entryKey, authority,
                networkGrant, EntropyGrant.NONE, serviceBinding,
                processObserver, runtimeHost);
    }

    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeServiceEntry(
                coreRoot,
                resolver,
                entryKey,
                authority,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding,
                processObserver,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static boolean executeServiceEntry(
            Path coreRoot,
            ProtosModuleResolver resolver,
            ProtosModuleKey entryKey,
            ApplicationAuthority authority,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(entryKey, "entryKey");
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(serviceBinding, "serviceBinding");
        Objects.requireNonNull(processObserver, "processObserver");
        Objects.requireNonNull(runtimeHost, "runtimeHost");

        if (!entryKey.isModule()) {
            throw new IOException("RootActor package service requires a MODULE entry");
        }

        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(coreRoot, resolver);
        ProtosEncodingValue stdinEncoding =
                requireEncoding(prelude, authority.stdinEncodingBinding());
        ProtosEncodingValue stdoutEncoding =
                requireEncoding(prelude, authority.stdoutEncodingBinding());
        ProtosEncodingValue stderrEncoding =
                requireEncoding(prelude, authority.stderrEncodingBinding());

        ProtosNetworkCapabilityValue network =
                switch (networkGrant) {
                    case NONE -> null;
                    case HOST_NETWORK -> runtimeHost.provisionHostNetwork(prelude);
                };

        ProtosResolverCapabilityValue resolverCapability =
                switch (resolverGrant) {
                    case NONE -> null;
                    case HOST_RESOLVER -> runtimeHost.provisionHostResolver(prelude);
                };
        boolean resolverHandedToProcess = false;
        try {
            try (ProtosStandaloneHostedExecution.FilesystemProvisioning filesystem =
                    ProtosStandaloneHostedExecution.FilesystemProvisioning.provision(
                            authority.filesystemGrant())) {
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
                    execution = executionGrant == ExecutionGrant.NONE
                            ? null
                            : runtimeHost.provisionHostExecution(
                                    prelude,
                                    authority.environmentNameDomain(),
                                    executionGrant
                                            == ExecutionGrant
                                                    .HOST_EXECUTION_LOADED_ON_FIRST_START);
                    bootstrap = createApplicationProcess(
                            prelude, authority, stdinEncoding, stdoutEncoding, stderrEncoding,
                            filesystem, network, resolverCapability, entropy, clock, execution,
                            timing);
                    resolverHandedToProcess = true;
                } catch (IOException | RuntimeException | Error failure) {
                    if (execution != null) execution.retireForRuntime();
                    if (clock != null) clock.retireForRuntime();
                    if (timing != null) timing.retireForRuntime();
                    if (entropy != null) {
                        entropy.retireForRuntime();
                    }
                    throw failure;
                }
                return executeBootstrappedService(
                        prelude, entryKey, bootstrap, filesystem, serviceBinding,
                        processObserver, runtimeHost);
            }
        } finally {
            if (!resolverHandedToProcess && resolverCapability != null) {
                resolverCapability.retireForRuntime();
            }
        }
    }

    private static boolean executeBootstrappedService(
            ProtosPrelude prelude,
            ProtosModuleKey entryKey,
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosStandaloneHostedExecution.FilesystemProvisioning filesystem,
            String serviceBinding,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        ProtosProcessRuntime process = bootstrap.process();
        ProtosPolyglotProcessContext processContext = null;

        try {
            // The backend stays live past READY and is revoked only at Process termination.
            filesystem.bind(bootstrap, prelude, runtimeHost);
            processContext =
                    runtimeHost.hostProcess(
                            process,
                            InputStream.nullInputStream(),
                            OutputStream.nullOutputStream(),
                            OutputStream.nullOutputStream());
            processObserver.accept(process);

            // The D225-B1 bootstrap performs exact MODULE-local public
            // binding lookup and installs the behavior at RootActor READY.
            boolean ready =
                    ProtosStandaloneHostedExecution.bootstrapRootActorService(
                            bootstrap, entryKey, serviceBinding);
            if (!ready) {
                return false;
            }

            // The service may end by graceful RootActor self-stop without
            // requesting Process termination. Its owner closes the Process
            // in finally, before external package custody can be released.
            process.awaitRootActorTerminationForRuntime();
            return !process.failedFromRootForRuntime();
        } catch (IOException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new IOException("package RootActor service Process failed", failure);
        } finally {
            process.requestTerminationForRuntime();
            process.awaitTerminationForRuntime();
            if (processContext != null) {
                processContext.awaitTerminalDispositionForRuntime();
            }
        }
    }

    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request, networkGrant, EntropyGrant.NONE,
                serviceBinding, runtimeHost);
    }

    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(request, networkGrant, entropyGrant, ClockGrant.NONE, serviceBinding, runtimeHost);
    }

    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                serviceBinding,
                runtimeHost);
    }

    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding,
                runtimeHost);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static boolean executeService(
            Request request,
            NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        ProtosWorkspacePackageModuleResolver resolver =
                new ProtosWorkspacePackageModuleResolver(
                        request.projectRoot(),
                        request.plan(),
                        request.standardLibraryResolver());
        return executeServiceEntry(
                request.coreRoot(),
                resolver,
                resolver.entryModule(request.entryLogicalModule()),
                request.authority(),
                networkGrant,
                resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                serviceBinding,
                ignored -> {},
                runtimeHost);
    }

    private static ProtosEncodingValue requireEncoding(
            ProtosPrelude prelude, String exactBinding) throws IOException {
        if (exactBinding == null) {
            return null;
        }
        Object value =
                prelude.encodingPrototype()
                        .readLocalSlot(exactBinding)
                        .orElseThrow(
                                () ->
                                        new IOException(
                                                "unknown application stream Encoding binding"));
        if (!(value instanceof ProtosEncodingValue encoding)) {
            throw new IOException("application stream Encoding binding has wrong value family");
        }
        return encoding;
    }

    private static void requireNonEmptyEncodingBinding(String binding, String field) {
        if (binding != null && binding.isEmpty()) {
            throw new IllegalArgumentException(field + " must be null or a non-empty exact binding");
        }
    }
}
