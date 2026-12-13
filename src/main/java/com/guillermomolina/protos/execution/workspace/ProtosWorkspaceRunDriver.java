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

import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ResolverGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.EntropyGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ClockGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.TimingGrant;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosProcessStandardStreamBinding;
import com.guillermomolina.protos.runtime.ProtosTask;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * CLI-neutral host driver for one workspace-only package-backed application run.
 *
 * <p>The request makes toolchain roots, selected project root, logical entry and application
 * bootstrap authority explicit. The driver performs only the already-closed C1 read-only Package
 * Tool preflight followed by the already-closed C2B separately-authorized application execution.
 * It owns no CLI spelling, current-directory policy, default entry convention or diagnostic text.
 *
 * <p>One RuntimeHost owns the whole run: the Package Tool preflight Process, any explicitly
 * selected Network grant and the application Process. Preflight never receives Network; the
 * application receives it only through {@link #execute(Request,
 * ProtosWorkspacePackageApplicationExecution.NetworkGrant)}, never by default. A D248-B
 * {@link Request#filesystemGrant()} likewise reaches only the application Process; preflight never
 * receives it.
 */
public final class ProtosWorkspaceRunDriver {
    private ProtosWorkspaceRunDriver() {}

    public record Request(
            Path coreRoot,
            Path packageToolRoot,
            Path projectRoot,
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
                Path packageToolRoot,
                Path projectRoot,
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
                    packageToolRoot,
                    projectRoot,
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
            Objects.requireNonNull(packageToolRoot, "packageToolRoot");
            Objects.requireNonNull(projectRoot, "projectRoot");
            Objects.requireNonNull(standardLibraryResolver, "standardLibraryResolver");
            Objects.requireNonNull(entryLogicalModule, "entryLogicalModule");
            Objects.requireNonNull(applicationArguments, "applicationArguments");
            Objects.requireNonNull(environmentNameDomain, "environmentNameDomain");
            Objects.requireNonNull(environmentEntries, "environmentEntries");
            applicationArguments = List.copyOf(applicationArguments);
            environmentEntries = List.copyOf(environmentEntries);
        }
    }

    public static ProtosExecutionOutcome execute(Request request) throws IOException {
        return execute(request, ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            Request request, ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant)
            throws IOException {
        return execute(request, networkGrant, EntropyGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant)
            throws IOException {
        return execute(request, networkGrant, entropyGrant, ClockGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant)
            throws IOException {
        return execute(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                TimingGrant.NONE);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant)
            throws IOException {
        return execute(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        return execute(
                request, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant);
    }

    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant)
            throws IOException {
        return execute(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant)
            throws IOException {
        return execute(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(networkGrant, "networkGrant");

        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            return execute(request, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, runtimeHost);
        }
    }

    /** D247: a workspace-only RootActor service, retaining its RuntimeHost. */
    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request, networkGrant, EntropyGrant.NONE, serviceBinding);
    }

    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            String serviceBinding)
            throws IOException {
        return executeService(request, networkGrant, entropyGrant, ClockGrant.NONE, serviceBinding);
    }

    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant, serviceBinding);
    }

    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(serviceBinding, "serviceBinding");

        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            return executeService(
                    request, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                    serviceBinding, runtimeHost);
        }
    }

    /**
     * Workspace-only RootActor service over a caller-supplied RuntimeHost. Preflight and the
     * service application share that host; the caller that opened it owns and closes it.
     */
    static boolean executeService(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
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
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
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
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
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
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(serviceBinding, "serviceBinding");
        Objects.requireNonNull(runtimeHost, "runtimeHost");

        ProtosPackageExecutionPlan plan =
                ProtosWorkspacePackagePreflight.build(
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver(),
                        runtimeHost);

        ProtosWorkspacePackageApplicationExecution.Request application =
                new ProtosWorkspacePackageApplicationExecution.Request(
                        request.coreRoot(),
                        request.projectRoot(),
                        plan,
                        request.standardLibraryResolver(),
                        request.entryLogicalModule(),
                        request.applicationArguments(),
                        request.environmentNameDomain(),
                        request.environmentEntries(),
                        request.stdinBackend(),
                        request.stdoutBackend(),
                        request.stderrBackend(),
                        request.stdinEncodingBinding(),
                        request.stdoutEncodingBinding(),
                        request.stderrEncodingBinding(),
                        request.filesystemGrant());

        return ProtosWorkspacePackageApplicationExecution.executeService(
                application, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                serviceBinding, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request, networkGrant, EntropyGrant.NONE, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(request, networkGrant, entropyGrant, ClockGrant.NONE, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                runtimeHost);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request,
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
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant, runtimeHost);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request,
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
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(
                request,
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
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        return execute(request, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, runtimeHost, null, null, null);
    }

    static ProtosExecutionOutcome execute(
            Request request,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            ProtosPolyglotRuntimeHost runtimeHost,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(runtimeHost, "runtimeHost");

        ProtosPackageExecutionPlan plan =
                ProtosWorkspacePackagePreflight.build(
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver(),
                        runtimeHost);

        return ProtosWorkspacePackageApplicationExecution.execute(
                new ProtosWorkspacePackageApplicationExecution.Request(
                        request.coreRoot(),
                        request.projectRoot(),
                        plan,
                        request.standardLibraryResolver(),
                        request.entryLogicalModule(),
                        request.applicationArguments(),
                        request.environmentNameDomain(),
                        request.environmentEntries(),
                        request.stdinBackend(),
                        request.stdoutBackend(),
                        request.stderrBackend(),
                        request.stdinEncodingBinding(),
                        request.stdoutEncodingBinding(),
                        request.stderrEncodingBinding(),
                        request.filesystemGrant()),
                ignored -> {},
                networkGrant,
                resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                runtimeHost, applicationStart, association, applicationTerminal);
    }
}
