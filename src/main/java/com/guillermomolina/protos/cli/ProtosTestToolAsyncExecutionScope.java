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
package com.guillermomolina.protos.cli;

import com.guillermomolina.protos.execution.ProtosAsyncExactExecutionFacility;
import com.guillermomolina.protos.execution.ProtosAsyncProcessSnapshotExecutionFacility;
import com.guillermomolina.protos.execution.ProtosModuleResolver;
import com.guillermomolina.protos.execution.ProtosPolyglotRuntimeHost;
import com.guillermomolina.protos.execution.ProtosProcessSnapshotLogicalCaseExecutionFacility;
import com.guillermomolina.protos.execution.ProtosTestLogicalCaseDiscoveryFacility;
import com.guillermomolina.protos.execution.ProtosTestLogicalCaseExecutionFacility;
import com.guillermomolina.protos.execution.ProtosTestResourceExecutionScope;
import com.guillermomolina.protos.execution.ProtosTestToolFileSelectionFacility;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Production Test Tool ownership scope for PLAT023 async exact execution.
 *
 * <p>Bundled Protos owns admission through D069/H2B. This host scope transports only already
 * admitted exact executions, using one fresh named platform Thread per accepted execution. It
 * deliberately has no pool size, queue capacity, TestPlan policy or relationship to the Actor
 * carrier substrate.
 */
final class ProtosTestToolAsyncExecutionScope implements AutoCloseable {
    /**
     * TOOL009-C Slice 3 infrastructure: the bootstrap slot for the Actor-flavored
     * suite-native logical Case execution route, distinct from the ordinary
     * {@link ProtosTestLogicalCaseExecutionFacility#BOOTSTRAP_SLOT} so both routes
     * can be installed side by side in the same activation.
     */
    static final String ACTOR_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT =
            "actorLogicalCaseExecutionAsync";

    /**
     * TOOL009-C Slice 4 infrastructure: the bootstrap slot for the Group-flavored
     * suite-native logical Case execution route, distinct from both
     * {@link ProtosTestLogicalCaseExecutionFacility#BOOTSTRAP_SLOT} and
     * {@link #ACTOR_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT} so all three routes can
     * be installed side by side in the same activation.
     */
    static final String GROUP_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT =
            "groupLogicalCaseExecutionAsync";

    /**
     * TOOL009 Package Tool infrastructure: the bootstrap slot for the Package-flavored
     * suite-native logical Case execution route, distinct from
     * {@link ProtosTestLogicalCaseExecutionFacility#BOOTSTRAP_SLOT},
     * {@link #ACTOR_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT} and
     * {@link #GROUP_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT} so all four routes can be
     * installed side by side in the same activation.
     */
    static final String PACKAGE_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT =
            "packageLogicalCaseExecutionAsync";

    private final PlatformThreadPerTaskSubmission submission;
    private final List<ProtosAsyncExactExecutionFacility> facilities;
    private final ProtosTestResourceExecutionScope resourceExecutionScope;
    private ProtosTestLogicalCaseExecutionFacility logicalCaseExecutionFacility;
    private ProtosTestLogicalCaseExecutionFacility actorLogicalCaseExecutionFacility;
    private ProtosTestLogicalCaseExecutionFacility groupLogicalCaseExecutionFacility;
    private ProtosTestLogicalCaseExecutionFacility packageLogicalCaseExecutionFacility;
    private ProtosProcessSnapshotLogicalCaseExecutionFacility
            processSnapshotLogicalCaseExecutionFacility;
    private boolean closed;

    private ProtosTestToolAsyncExecutionScope(
            PlatformThreadPerTaskSubmission submission,
            List<ProtosAsyncExactExecutionFacility> facilities,
            ProtosTestResourceExecutionScope resourceExecutionScope) {
        this.submission = Objects.requireNonNull(submission, "submission");
        this.facilities = List.copyOf(facilities);
        this.resourceExecutionScope = resourceExecutionScope;
    }

    /**
     * External project scope: one {@link PlatformThreadPerTaskSubmission} and the ordinary logical
     * Case execution facility bound to the prepared project. No repository Actor, Group,
     * package-test, process-snapshot or resource execution binding is activated. {@link #close}
     * awaits every admitted Case before the submission closes, so project resources released after
     * this scope are never released while an admitted Case can still reach them.
     */
    static ProtosTestToolAsyncExecutionScope openProject(
            ProtosPolyglotRuntimeHost runtimeHost,
            Path core,
            ProtosTestLogicalCaseExecutionFacility.ProjectExecution project) {
        Objects.requireNonNull(runtimeHost, "runtimeHost");
        Objects.requireNonNull(core, "core");
        Objects.requireNonNull(project, "project");

        PlatformThreadPerTaskSubmission submission = new PlatformThreadPerTaskSubmission();
        ProtosTestToolAsyncExecutionScope scope =
                new ProtosTestToolAsyncExecutionScope(submission, List.of(), null);
        try {
            scope.logicalCaseExecutionFacility =
                    ProtosTestLogicalCaseExecutionFacility.createProject(
                            core, project, runtimeHost, submission);
            return scope;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    /** The project logical Case execution closure of a scope created by {@link #openProject}. */
    Object projectLogicalCaseExecution() {
        if (logicalCaseExecutionFacility == null) {
            throw new IllegalStateException("project logical Case execution is unavailable");
        }
        return logicalCaseExecutionFacility.closure();
    }

    static ProtosTestToolAsyncExecutionScope install(
            ProtosActivation activation,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosPrelude actorPrelude,
            ProtosPrelude groupPrelude,
            ProtosPrelude packagePrelude) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(runtimeHost, "runtimeHost");
        Objects.requireNonNull(actorPrelude, "actorPrelude");
        Objects.requireNonNull(groupPrelude, "groupPrelude");
        Objects.requireNonNull(packagePrelude, "packagePrelude");

        PlatformThreadPerTaskSubmission submission = new PlatformThreadPerTaskSubmission();
        ArrayList<ProtosAsyncExactExecutionFacility> facilities = new ArrayList<>();
        ProtosTestResourceExecutionScope resourceExecutionScope = null;
        try {
            facilities.add(
                    ProtosAsyncExactExecutionFacility.install(
                            activation, runtimeHost, submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.installInspection(
                            activation, runtimeHost, submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.install(
                            activation,
                            "actorExecutionAsync",
                            actorPrelude,
                            runtimeHost,
                            submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.installInspection(
                            activation,
                            "actorExecutionInspectAsync",
                            actorPrelude,
                            runtimeHost,
                            submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.install(
                            activation,
                            "groupExecutionAsync",
                            groupPrelude,
                            runtimeHost,
                            submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.installInspection(
                            activation,
                            "groupExecutionInspectAsync",
                            groupPrelude,
                            runtimeHost,
                            submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.install(
                            activation,
                            "packageExecutionAsync",
                            packagePrelude,
                            runtimeHost,
                            submission));
            facilities.add(
                    ProtosAsyncExactExecutionFacility.installInspection(
                            activation,
                            "packageExecutionInspectAsync",
                            packagePrelude,
                            runtimeHost,
                            submission));
            ProtosPrelude primaryPrelude =
                    activation
                            .prelude()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "Test Tool async scope requires Core prelude"));

            facilities.add(
                    ProtosAsyncProcessSnapshotExecutionFacility.install(
                            activation,
                            primaryPrelude,
                            runtimeHost,
                            submission));

            resourceExecutionScope =
                    ProtosTestResourceExecutionScope.installEmpty(
                            activation,
                            runtimeHost,
                            submission,
                            primaryPrelude,
                            actorPrelude,
                            groupPrelude,
                            packagePrelude);
            return new ProtosTestToolAsyncExecutionScope(
                    submission,
                    facilities,
                    resourceExecutionScope);
        } catch (RuntimeException | Error failure) {
            if (resourceExecutionScope != null) {
                resourceExecutionScope.close();
            }
            closeFacilities(facilities);
            submission.close();
            throw failure;
        }
    }

    static ProtosTestToolAsyncExecutionScope installWithProjectTreeAuthorities(
            ProtosActivation activation,
            ProtosPolyglotRuntimeHost runtimeHost,
            Path core,
            ProtosModuleResolver logicalCaseFallbackResolver,
            ProtosModuleResolver actorLogicalCaseFallbackResolver,
            ProtosModuleResolver groupLogicalCaseFallbackResolver,
            ProtosModuleResolver packageLogicalCaseFallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    logicalCaseSourceRoots,
            ProtosPrelude actorPrelude,
            ProtosPrelude groupPrelude,
            ProtosPrelude packagePrelude,
            Path contentIdentityCases,
            Path resolutionInputLockCases,
            Path resolutionRootCases,
            Path executionPlanCases,
            Path projectProjectionCases) {
        return installWithProjectTreeAuthorities(
                activation,
                runtimeHost,
                core,
                logicalCaseFallbackResolver,
                actorLogicalCaseFallbackResolver,
                groupLogicalCaseFallbackResolver,
                packageLogicalCaseFallbackResolver,
                logicalCaseSourceRoots,
                actorPrelude,
                groupPrelude,
                packagePrelude,
                contentIdentityCases,
                resolutionInputLockCases,
                resolutionRootCases,
                executionPlanCases,
                projectProjectionCases,
                System.err);
    }

    /** BUG021: {@code discoveryDiagnostics} receives logical Case discovery failure reports. */
    static ProtosTestToolAsyncExecutionScope installWithProjectTreeAuthorities(
            ProtosActivation activation,
            ProtosPolyglotRuntimeHost runtimeHost,
            Path core,
            ProtosModuleResolver logicalCaseFallbackResolver,
            ProtosModuleResolver actorLogicalCaseFallbackResolver,
            ProtosModuleResolver groupLogicalCaseFallbackResolver,
            ProtosModuleResolver packageLogicalCaseFallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    logicalCaseSourceRoots,
            ProtosPrelude actorPrelude,
            ProtosPrelude groupPrelude,
            ProtosPrelude packagePrelude,
            Path contentIdentityCases,
            Path resolutionInputLockCases,
            Path resolutionRootCases,
            Path executionPlanCases,
            Path projectProjectionCases,
            PrintStream discoveryDiagnostics) {
        ProtosTestToolAsyncExecutionScope scope =
                install(
                        activation,
                        runtimeHost,
                        actorPrelude,
                        groupPrelude,
                        packagePrelude);

        try {
            ProtosTestLogicalCaseDiscoveryFacility.install(
                    activation,
                    runtimeHost,
                    core,
                    logicalCaseFallbackResolver,
                    logicalCaseSourceRoots,
                    discoveryDiagnostics);

            scope.logicalCaseExecutionFacility =
                    ProtosTestLogicalCaseExecutionFacility.install(
                            activation,
                            core,
                            logicalCaseFallbackResolver,
                            logicalCaseSourceRoots,
                            runtimeHost,
                            scope.submission);

            // TOOL009-C Slice 3 infrastructure: a second instance of the same
            // suite-native logical Case execution facility, installed under its
            // own bootstrap slot and reusing the Actor-flavored fallback resolver
            // (workers overlay) so Actor.spawn resolves inside a selected Test
            // body, exactly as the legacy actorExecutionAsync facility resolves it
            // through actorPrelude. This does not introduce a parallel Case
            // authority: it is the same ProtosTestLogicalCaseExecutionFacility/
            // ProtosTestLogicalCaseAttemptBridge machinery, parameterized
            // differently, giving each Case a fresh Process/Prelude per attempt.
            scope.actorLogicalCaseExecutionFacility =
                    ProtosTestLogicalCaseExecutionFacility.install(
                            activation,
                            ACTOR_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT,
                            core,
                            actorLogicalCaseFallbackResolver,
                            logicalCaseSourceRoots,
                            runtimeHost,
                            scope.submission);

            // TOOL009-C Slice 4 infrastructure: a third instance of the same
            // suite-native logical Case execution facility, installed under its own
            // bootstrap slot and reusing the Group-flavored fallback resolver
            // (workers overlay) so Actor.spawn/Actor.group resolve inside a
            // selected Test body exactly as the legacy groupExecutionAsync facility
            // resolves them through groupPrelude. This does not introduce a
            // parallel Case authority: it is the same
            // ProtosTestLogicalCaseExecutionFacility/ProtosTestLogicalCaseAttemptBridge
            // machinery, parameterized differently, giving each Case a fresh
            // Process/Prelude per attempt.
            scope.groupLogicalCaseExecutionFacility =
                    ProtosTestLogicalCaseExecutionFacility.install(
                            activation,
                            GROUP_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT,
                            core,
                            groupLogicalCaseFallbackResolver,
                            logicalCaseSourceRoots,
                            runtimeHost,
                            scope.submission);

            // TOOL009 Package Tool infrastructure: a fourth instance of the same
            // suite-native logical Case execution facility, installed under its own
            // bootstrap slot and reusing the Package-flavored fallback resolver so a
            // selected Test body resolves inside the Package Tool bootstrap boundary.
            // This does not introduce a parallel Case authority: it is the same
            // ProtosTestLogicalCaseExecutionFacility/ProtosTestLogicalCaseAttemptBridge
            // machinery, parameterized differently, giving each Case a fresh
            // Process/Prelude per attempt. The legacy packageExecutionAsync facility
            // and its own packagePrelude bootstrap are untouched.
            //
            // TOOL009 Package Non-TOML Publication 2: this instance additionally maps
            // each project-tree Package Tool corpus to its already-trusted physical
            // cases/ root. A selected Test whose sourceAssociation carries the D133
            // project-tree descriptor is provisioned and executed inside this one
            // fresh Process.
            Map<String, Path> packageProjectTreeCasesRootByCorpusId =
                    Map.of(
                            "protos/corpus/package-tool/content-identity",
                            contentIdentityCases,
                            "protos/corpus/package-tool/resolution-input-lock",
                            resolutionInputLockCases,
                            "protos/corpus/package-tool/resolution-root",
                            resolutionRootCases,
                            "protos/corpus/package-tool/execution-plan",
                            executionPlanCases,
                            "protos/corpus/package-tool/project-projection",
                            projectProjectionCases);

            scope.packageLogicalCaseExecutionFacility =
                    ProtosTestLogicalCaseExecutionFacility.install(
                            activation,
                            PACKAGE_LOGICAL_CASE_EXECUTION_BOOTSTRAP_SLOT,
                            core,
                            packageLogicalCaseFallbackResolver,
                            logicalCaseSourceRoots,
                            packageProjectTreeCasesRootByCorpusId,
                            runtimeHost,
                            scope.submission);

            ProtosPrelude primaryPrelude =
                    activation
                            .prelude()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "Test Tool async scope requires Core"
                                                            + " prelude"));
            scope.processSnapshotLogicalCaseExecutionFacility =
                    ProtosProcessSnapshotLogicalCaseExecutionFacility.install(
                            activation,
                            primaryPrelude,
                            logicalCaseSourceRoots,
                            scope.submission);

            return scope;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    private static void closeFacilities(List<ProtosAsyncExactExecutionFacility> facilities) {
        for (ProtosAsyncExactExecutionFacility facility : facilities) {
            facility.close();
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (logicalCaseExecutionFacility != null) {
            logicalCaseExecutionFacility.close();
        }
        if (actorLogicalCaseExecutionFacility != null) {
            actorLogicalCaseExecutionFacility.close();
        }
        if (groupLogicalCaseExecutionFacility != null) {
            groupLogicalCaseExecutionFacility.close();
        }
        if (packageLogicalCaseExecutionFacility != null) {
            packageLogicalCaseExecutionFacility.close();
        }
        if (processSnapshotLogicalCaseExecutionFacility != null) {
            processSnapshotLogicalCaseExecutionFacility.close();
        }
        if (resourceExecutionScope != null) {
            resourceExecutionScope.close();
        }
        closeFacilities(facilities);
        submission.close();
    }

    /** PLAT023 mechanism: no executor/pool; each accepted task receives a fresh platform Thread. */
    static final class PlatformThreadPerTaskSubmission
            implements ProtosAsyncExactExecutionFacility.Submission, AutoCloseable {
        private static final int QUEUED = 0;
        private static final int RUNNING = 1;
        private static final int CANCELLED = 2;
        private static final int DONE = 3;

        private final AtomicLong nextCarrierId = new AtomicLong();
        private final Set<Thread> activeCarriers = new LinkedHashSet<>();
        private boolean closed;

        @Override
        public ProtosAsyncExactExecutionFacility.Submitted submit(Runnable work) {
            Objects.requireNonNull(work, "work");
            Job job = new Job(work);
            Thread carrier =
                    Thread.ofPlatform()
                            .name("protos-test-exact-" + nextCarrierId.incrementAndGet())
                            // BUG008: this carrier can independently drive guest Protos
                            // execution (a Case's isolated Process), so it needs the same
                            // stack budget as ProtosCli's own guest dispatch carrier.
                            .stackSize(ProtosCli.GUEST_CALL_STACK_SIZE_BYTES)
                            .unstarted(
                                    () -> {
                                        try {
                                            job.runAccepted();
                                        } finally {
                                            carrierFinished(Thread.currentThread());
                                        }
                                    });

            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("Test Tool async execution scope is closed");
                }
                activeCarriers.add(carrier);
                try {
                    carrier.start();
                } catch (RuntimeException | Error failure) {
                    activeCarriers.remove(carrier);
                    notifyAll();
                    throw failure;
                }
            }
            return job;
        }

        private synchronized void carrierFinished(Thread carrier) {
            activeCarriers.remove(carrier);
            notifyAll();
        }

        synchronized int activeCarrierCountForTest() {
            return activeCarriers.size();
        }

        @Override
        public void close() {
            boolean interrupted = false;
            synchronized (this) {
                closed = true;
                while (!activeCarriers.isEmpty()) {
                    try {
                        wait();
                    } catch (InterruptedException interruption) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private static final class Job implements ProtosAsyncExactExecutionFacility.Submitted {
            private final Runnable work;
            private final AtomicInteger state = new AtomicInteger(QUEUED);

            private Job(Runnable work) {
                this.work = work;
            }

            private void runAccepted() {
                if (!state.compareAndSet(QUEUED, RUNNING)) {
                    return;
                }
                try {
                    work.run();
                } finally {
                    state.set(DONE);
                }
            }

            @Override
            public boolean cancelIfNotStarted() {
                return state.compareAndSet(QUEUED, CANCELLED);
            }
        }
    }
}
