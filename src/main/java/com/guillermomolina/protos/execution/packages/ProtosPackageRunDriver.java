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
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosTask;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * CLI-neutral host driver for one package-backed application run with external package support
 * (PLAT048 B′).
 *
 * <p>The Package Tool first derives the complete exact external requirements. When there are none
 * the run is exactly the generation-1 {@link ProtosWorkspaceRunDriver} route: the materialization
 * provider is never consulted and no capture, V2 plan, resource scope or mixed resolver exists.
 *
 * <p>Otherwise, in requirement order, the host-supplied provider selects one root per complete
 * exact identity, F2E2 captures and verifies it once, F2E3 plans the mixed V2 graph over the
 * verified custodies, F2E4 detaches the plan and reconciles a run-owned resource scope, and one
 * fresh application Process executes over the mixed resolver. The Process is TERMINATED before the
 * scope is closed. The application receives no provider, selected root, Package Tool Process or
 * custody Filesystem; only the resolver reads external resources, and only through the scope.
 *
 * <p>Network authority is never implied (D047/D173). The application receives a Network grant
 * only when the owning host explicitly selects {@link
 * ProtosWorkspacePackageApplicationExecution.NetworkGrant#HOST_NETWORK}; the selection reaches
 * only the application Process, provisioned from that Process's exact Prelude on the RuntimeHost
 * that hosts it. Requirement derivation, verification, planning and the resource scope never
 * receive Network, and selecting a grant never consults the provider for workspace-only runs.
 * The D248-B Filesystem grant of the request follows the same rule: it reaches only the final
 * application Process, never preflight, planning, the resolver or the materialization provider.
 *
 * <p>This driver owns no CLI spelling, current-directory policy, default materialization backend
 * or diagnostic text.
 */
public final class ProtosPackageRunDriver {
    private static final Stages PRODUCTION_STAGES = new Stages() {};

    private ProtosPackageRunDriver() {}

    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider)
            throws IOException {
        return execute(
                request, provider, ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant)
            throws IOException {
        return execute(
                request, provider, networkGrant, EntropyGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant)
            throws IOException {
        return execute(request, provider, networkGrant, entropyGrant, ClockGrant.NONE);
    }

    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        return execute(
                request, provider, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant);
    }

    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        return execute(
                request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                ProtosPolyglotRuntimeHost::open);
    }

    /**
     * Ordinary run whose application RuntimeHost is acquired from {@code runtimeHostFactory}
     * exactly once: for the workspace-only route it hosts preflight and the application, for the
     * external-package route it hosts only the final application Process. The driver owns and
     * closes the acquired host; the factory is never invoked before requirement derivation or
     * after a failed materialization.
     */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                runtimeHostFactory);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                runtimeHostFactory);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, runtimeHostFactory, null, null, null);
    }

    /**
     * Forwards optional launcher actions only to the final application extent. Start follows
     * preflight and provisioning; terminal observation precedes Process and resource retirement.
     * Null actions preserve the ordinary application route without allocating policy callbacks.
     */
    public static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal)
            throws IOException {
        return execute(
                request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                PRODUCTION_STAGES, runtimeHostFactory, applicationStart, association, applicationTerminal);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            Stages stages)
            throws IOException {
        return execute(
                request,
                provider,
                ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE,
                stages);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            Stages stages)
            throws IOException {
        return execute(
                request, provider, networkGrant, EntropyGrant.NONE, stages);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            Stages stages)
            throws IOException {
        return execute(request, provider, networkGrant, entropyGrant, ClockGrant.NONE, stages);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            Stages stages)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                stages);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            Stages stages)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                stages);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages)
            throws IOException {
        return execute(
                request, provider, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant, stages);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            Stages stages)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                stages);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            Stages stages)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                stages);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages)
            throws IOException {
        return execute(
                request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, stages,
                ProtosPolyglotRuntimeHost::open);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            Stages stages,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                stages,
                runtimeHostFactory);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            Stages stages,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                stages,
                runtimeHostFactory);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return execute(request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant, stages, runtimeHostFactory, null, null, null);
    }

    static ProtosExecutionOutcome execute(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(stages, "stages");
        Objects.requireNonNull(runtimeHostFactory, "runtimeHostFactory");

        List<ProtosExactExternalPackageIdentity> requirements =
                ProtosExactExternalRequirementsPreflight.derive(
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver());
        if (requirements.isEmpty()) {
            try (ProtosPolyglotRuntimeHost runtimeHost = runtimeHostFactory.get()) {
                return ProtosWorkspaceRunDriver.execute(
                        request, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                        runtimeHost, applicationStart, association, applicationTerminal);
            }
        }

        Materialized materialized =
                materialize(
                        requirements,
                        provider,
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver(),
                        stages,
                        request);
        ProtosPackageExecutionPlanV2 plan = materialized.plan();
        ProtosExternalPackageResourceScope scope = materialized.scope();

        try (scope) {
            return executeApplication(
                    request, plan, scope, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                    stages, runtimeHostFactory, applicationStart, association, applicationTerminal);
        }
    }

    /**
     * D247: a long-lived root-package MODULE service. External materialization
     * remains borrowed by its resolver until the application Process has
     * terminated and its Context has reached terminal disposition.
     */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request, provider, networkGrant,
                EntropyGrant.NONE, serviceBinding);
    }

    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            String serviceBinding)
            throws IOException {
        return executeService(request, provider, networkGrant, entropyGrant, ClockGrant.NONE, serviceBinding);
    }

    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                serviceBinding);
    }

    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request,
                provider,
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
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding)
            throws IOException {
        return executeService(
                request, provider, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                serviceBinding, ProtosPolyglotRuntimeHost::open);
    }

    /**
     * Service counterpart of the factory-selected {@code execute}: the service RuntimeHost is
     * acquired from {@code runtimeHostFactory} exactly once and closed by this driver after the
     * service Process has terminated and before any external resource scope is closed.
     */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            String serviceBinding,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                ExecutionGrant.NONE,
                serviceBinding,
                runtimeHostFactory);
    }

    /** As the overload without an execution selection, with an explicit {@link ExecutionGrant}. */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            String serviceBinding,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        return executeService(
                request,
                provider,
                networkGrant,
                resolverGrant,
                entropyGrant,
                clockGrant,
                executionGrant,
                TimingGrant.NONE,
                serviceBinding,
                runtimeHostFactory);
    }

    /** As the overload without a Timing selection, with an explicit {@link TimingGrant}. */
    public static boolean executeService(
            ProtosWorkspaceRunDriver.Request request,
            ProtosExactPackageMaterializationProvider provider,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            String serviceBinding,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory)
            throws IOException {
        Objects.requireNonNull(resolverGrant, "resolverGrant");
        Objects.requireNonNull(entropyGrant, "entropyGrant");
        Objects.requireNonNull(clockGrant, "clockGrant");
        Objects.requireNonNull(executionGrant, "executionGrant");
        Objects.requireNonNull(timingGrant, "timingGrant");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(networkGrant, "networkGrant");
        Objects.requireNonNull(serviceBinding, "serviceBinding");
        Objects.requireNonNull(runtimeHostFactory, "runtimeHostFactory");

        List<ProtosExactExternalPackageIdentity> requirements =
                ProtosExactExternalRequirementsPreflight.derive(
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver());

        if (requirements.isEmpty()) {
            try (ProtosPolyglotRuntimeHost runtimeHost = runtimeHostFactory.get()) {
                return ProtosWorkspaceRunDriver.executeService(
                        request, networkGrant, resolverGrant, entropyGrant, clockGrant, executionGrant, timingGrant,
                        serviceBinding, runtimeHost);
            }
        }

        Stages stages = PRODUCTION_STAGES;
        Materialized materialized =
                materialize(
                        requirements,
                        provider,
                        request.coreRoot(),
                        request.packageToolRoot(),
                        request.projectRoot(),
                        request.standardLibraryResolver(),
                        stages,
                        request);
        ProtosPackageExecutionPlanV2 plan = materialized.plan();
        ProtosExternalPackageResourceScope scope = materialized.scope();

        try (scope) {
            ProtosPackageExecutionPlanV2ModuleResolver resolver =
                    new ProtosPackageExecutionPlanV2ModuleResolver(
                            request.projectRoot(),
                            plan,
                            scope,
                            request.standardLibraryResolver());

            ProtosModuleKey entryKey =
                    resolver.entryModule(request.entryLogicalModule());

            try (ProtosPolyglotRuntimeHost runtimeHost = runtimeHostFactory.get()) {
                return ProtosWorkspacePackageApplicationExecution.executeServiceEntry(
                        request.coreRoot(),
                        resolver,
                        entryKey,
                        new ProtosWorkspacePackageApplicationExecution.ApplicationAuthority(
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
                        networkGrant,
                        resolverGrant,
                        entropyGrant, clockGrant, executionGrant, timingGrant,
                        serviceBinding,
                        stages::applicationProcessHosted,
                        runtimeHost);
            }
        }
    }

    private static ProtosExecutionOutcome executeApplication(
            ProtosWorkspaceRunDriver.Request request,
            ProtosPackageExecutionPlanV2 plan,
            ProtosExternalPackageResourceScope scope,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            Stages stages)
            throws IOException {
        return executeApplication(
                request,
                plan,
                scope,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE,
                ExecutionGrant.NONE, TimingGrant.NONE,
                stages);
    }

    private static ProtosExecutionOutcome executeApplication(
            ProtosWorkspaceRunDriver.Request request,
            ProtosPackageExecutionPlanV2 plan,
            ProtosExternalPackageResourceScope scope,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages)
            throws IOException {
        return executeApplication(
                request, plan, scope, networkGrant, ResolverGrant.NONE, entropyGrant, clockGrant, executionGrant, timingGrant,
                stages, ProtosPolyglotRuntimeHost::open, null, null, null);
    }

    private static ProtosExecutionOutcome executeApplication(
            ProtosWorkspaceRunDriver.Request request,
            ProtosPackageExecutionPlanV2 plan,
            ProtosExternalPackageResourceScope scope,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            Stages stages,
            Supplier<ProtosPolyglotRuntimeHost> runtimeHostFactory,
            Runnable applicationStart, Consumer<ProtosTask> association, Runnable applicationTerminal)
            throws IOException {
        ProtosPackageExecutionPlanV2ModuleResolver resolver =
                new ProtosPackageExecutionPlanV2ModuleResolver(
                        request.projectRoot(), plan, scope, request.standardLibraryResolver());
        ProtosModuleKey entryKey = resolver.entryModule(request.entryLogicalModule());

        try (ProtosPolyglotRuntimeHost runtimeHost = runtimeHostFactory.get()) {
            // Termination is awaited, not only requested: hosted Actors may still be loading
            // external modules through the scope while the Process unwinds (PLAT012).
            return ProtosWorkspacePackageApplicationExecution.executeEntry(
                    request.coreRoot(),
                    resolver,
                    entryKey,
                    new ProtosWorkspacePackageApplicationExecution.ApplicationAuthority(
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
                    networkGrant,
                    resolverGrant,
                    entropyGrant, clockGrant, executionGrant, timingGrant,
                    true,
                    "package application Process failed",
                    stages::applicationProcessHosted,
                    runtimeHost, applicationStart, association, applicationTerminal);
        }
    }

    /**
     * Prepares the validated package execution plan of one explicitly selected project without
     * executing any application entry: the same exact requirement derivation, workspace preflight,
     * materialization selection, F2E2 capture/verification, F2E3 planning, F2E4 detach/reconcile
     * and resolver construction as {@code execute}. The workspace-only route never consults the
     * provider.
     *
     * <p>{@code standardLibraryResolver} serves preflight, verification and planning exactly as in
     * a run. {@code sourceDelegate} is the prepared resolver's existing non-package delegate: it
     * receives only {@code std:} resolution, Standard-Library-relative resolution and the loading
     * of non-package keys; guest import rules are unchanged. The returned carrier owns the external
     * resource scope, if any, until it is closed.
     */
    public static Prepared prepare(
            Path coreRoot,
            Path packageToolRoot,
            Path projectRoot,
            ProtosModuleResolver standardLibraryResolver,
            ProtosModuleResolver sourceDelegate,
            ProtosExactPackageMaterializationProvider provider)
            throws IOException {
        Objects.requireNonNull(coreRoot, "coreRoot");
        Objects.requireNonNull(packageToolRoot, "packageToolRoot");
        Objects.requireNonNull(projectRoot, "projectRoot");
        Objects.requireNonNull(standardLibraryResolver, "standardLibraryResolver");
        Objects.requireNonNull(sourceDelegate, "sourceDelegate");
        Objects.requireNonNull(provider, "provider");

        List<ProtosExactExternalPackageIdentity> requirements =
                ProtosExactExternalRequirementsPreflight.derive(
                        coreRoot, packageToolRoot, projectRoot, standardLibraryResolver);
        if (requirements.isEmpty()) {
            ProtosPackageExecutionPlan plan =
                    ProtosWorkspacePackagePreflight.build(
                            coreRoot, packageToolRoot, projectRoot, standardLibraryResolver);
            ProtosWorkspacePackageModuleResolver resolver =
                    new ProtosWorkspacePackageModuleResolver(projectRoot, plan, sourceDelegate);
            return new Prepared(resolver.rootPackageId(), resolver, null);
        }

        Materialized materialized =
                materialize(
                        requirements,
                        provider,
                        coreRoot,
                        packageToolRoot,
                        projectRoot,
                        standardLibraryResolver,
                        PRODUCTION_STAGES,
                        null);
        try {
            ProtosPackageExecutionPlanV2ModuleResolver resolver =
                    new ProtosPackageExecutionPlanV2ModuleResolver(
                            projectRoot, materialized.plan(), materialized.scope(), sourceDelegate);
            return new Prepared(resolver.rootPackageId(), resolver, materialized.scope());
        } catch (Throwable failure) {
            try {
                materialized.scope().close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    /**
     * Host-only carrier of one prepared package execution: the validated root PackageId, the
     * existing package resolver and, for external dependencies, the resource scope that keeps every
     * verified custody alive. It is never a guest value.
     */
    public static final class Prepared implements AutoCloseable {
        private final String rootPackageId;
        private final ProtosModuleResolver resolver;
        private final ProtosExternalPackageResourceScope scope;

        private Prepared(
                String rootPackageId,
                ProtosModuleResolver resolver,
                ProtosExternalPackageResourceScope scope) {
            this.rootPackageId = Objects.requireNonNull(rootPackageId, "rootPackageId");
            this.resolver = Objects.requireNonNull(resolver, "resolver");
            this.scope = scope;
        }

        public String rootPackageId() {
            return rootPackageId;
        }

        public ProtosModuleResolver resolver() {
            return resolver;
        }

        /** Exact root-package SOURCE identity of one registered package-relative source path. */
        public ProtosModuleKey entrySource(String registeredSourcePath) throws IOException {
            if (resolver instanceof ProtosWorkspacePackageModuleResolver workspace) {
                return workspace.entrySource(registeredSourcePath);
            }
            return ((ProtosPackageExecutionPlanV2ModuleResolver) resolver)
                    .entrySource(registeredSourcePath);
        }

        @Override
        public void close() {
            if (scope != null) {
                scope.close();
            }
        }
    }

    private record Materialized(
            ProtosPackageExecutionPlanV2 plan, ProtosExternalPackageResourceScope scope) {}

    /**
     * The exact external materialization sequence shared by every package-backed host route:
     * select, capture and verify each requirement in order, plan, detach and reconcile. A run
     * supplies its {@code request} so the (overridable) {@link Stages} verify and plan it; project
     * preparation has no application request and uses the same production operations. Until
     * reconcile succeeds this driver owns every verified custody; a failed reconcile transfers
     * nothing. After success the scope is the sole owner and nothing here closes an individual
     * custody again.
     */
    private static Materialized materialize(
            List<ProtosExactExternalPackageIdentity> requirements,
            ProtosExactPackageMaterializationProvider provider,
            Path coreRoot,
            Path packageToolRoot,
            Path projectRoot,
            ProtosModuleResolver standardLibraryResolver,
            Stages stages,
            ProtosWorkspaceRunDriver.Request request)
            throws IOException {
        List<ProtosCapturedFilesystemCustody> owned = new ArrayList<>(requirements.size());
        try {
            List<ProtosExternalPackagePlanningPreflight.VerifiedExternalPackage> verified =
                    new ArrayList<>(requirements.size());
            for (ProtosExactExternalPackageIdentity identity : requirements) {
                Path selectedRoot = provider.select(identity);
                if (selectedRoot == null) {
                    throw new IOException("no materialization selected for exact external package");
                }
                ProtosCapturedFilesystemCustody custody =
                        request != null
                                ? stages.verify(request, identity, selectedRoot)
                                : verifySelected(
                                        coreRoot,
                                        packageToolRoot,
                                        standardLibraryResolver,
                                        identity,
                                        selectedRoot);
                owned.add(custody);
                verified.add(
                        ProtosExternalPackagePlanningPreflight.VerifiedExternalPackage
                                .fromIdentity(identity, custody));
            }
            Object rawPlan =
                    request != null
                            ? stages.plan(request, verified)
                            : planVerified(
                                    coreRoot,
                                    packageToolRoot,
                                    projectRoot,
                                    standardLibraryResolver,
                                    verified);
            ProtosPackageExecutionPlanV2 plan = stages.detach(rawPlan, projectRoot);
            return new Materialized(plan, stages.reconcile(plan, verified));
        } catch (Throwable failure) {
            closeAll(owned, failure);
            throw failure;
        }
    }

    private static ProtosCapturedFilesystemCustody verifySelected(
            Path coreRoot,
            Path packageToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            ProtosExactExternalPackageIdentity identity,
            Path selectedRoot)
            throws IOException {
        ProtosPackageContentIdentity content = identity.content();
        return ProtosPackageContentVerification.captureAndVerify(
                coreRoot,
                packageToolRoot,
                selectedRoot,
                standardLibraryResolver,
                content.method(),
                content.algorithm(),
                content.hex());
    }

    private static Object planVerified(
            Path coreRoot,
            Path packageToolRoot,
            Path projectRoot,
            ProtosModuleResolver standardLibraryResolver,
            List<ProtosExternalPackagePlanningPreflight.VerifiedExternalPackage> verified)
            throws IOException {
        return ProtosExternalPackagePlanningPreflight.buildRaw(
                coreRoot, packageToolRoot, projectRoot, standardLibraryResolver, verified);
    }

    private static void closeAll(
            List<ProtosCapturedFilesystemCustody> custodies, Throwable failure) {
        for (ProtosCapturedFilesystemCustody custody : custodies) {
            try {
                custody.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
        }
    }

    /**
     * The composed F2E2-F2E4 operations. Production uses the defaults unchanged; tests override
     * single stages to observe ownership or force a failure between verification and
     * reconciliation without inventing guest semantics.
     */
    interface Stages {
        default ProtosCapturedFilesystemCustody verify(
                ProtosWorkspaceRunDriver.Request request,
                ProtosExactExternalPackageIdentity identity,
                Path selectedRoot)
                throws IOException {
            return verifySelected(
                    request.coreRoot(),
                    request.packageToolRoot(),
                    request.standardLibraryResolver(),
                    identity,
                    selectedRoot);
        }

        default Object plan(
                ProtosWorkspaceRunDriver.Request request,
                List<ProtosExternalPackagePlanningPreflight.VerifiedExternalPackage> verified)
                throws IOException {
            return planVerified(
                    request.coreRoot(),
                    request.packageToolRoot(),
                    request.projectRoot(),
                    request.standardLibraryResolver(),
                    verified);
        }

        default ProtosPackageExecutionPlanV2 detach(Object rawPlan, Path projectRoot)
                throws IOException {
            return ProtosPackageExecutionPlanV2Adapter.detach(rawPlan, projectRoot);
        }

        default ProtosExternalPackageResourceScope reconcile(
                ProtosPackageExecutionPlanV2 plan,
                List<ProtosExternalPackagePlanningPreflight.VerifiedExternalPackage> verified)
                throws IOException {
            return ProtosExternalPackageResourceScope.reconcile(plan, verified);
        }

        default void applicationProcessHosted(ProtosProcessRuntime process) {}
    }
}
