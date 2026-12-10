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
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * TOOL009 asynchronous execution boundary for one discovered logical Case.
 *
 * <p>The physical source path is an execution locator only and is not logical Case identity.
 * Callers supply the authoritative discovery signature and one local selector. Host execution
 * retains only the bridge completion until a caller-domain runtime completion action
 * rematerializes the ordinary observation.
 *
 * <p>This facility owns no scheduling topology, Test pass/fail interpretation, exit policy,
 * retry, fixture lifecycle, CaseId encoding or Case environment policy.
 */
public final class ProtosTestLogicalCaseExecutionFacility implements AutoCloseable {
    public static final String BOOTSTRAP_SLOT = "logicalCaseExecutionAsync";

    private final ProtosTestLogicalCaseAttemptBridge bridge;
    private final List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
            sourceRoots;
    private final Map<String, Path> projectTreeCasesRootByCorpusId;
    private final ProtosAsyncExactExecutionFacility.Submission submission;
    private final ProjectExecution project;
    private final ArrayList<Operation> outstanding = new ArrayList<>();
    private boolean closed;

    /**
     * Immutable association of one explicitly selected external project invocation: its registered
     * sources and prepared package resolver, plus the host-fixed Case environment grants. None of
     * it is ever supplied by a CaseRef or a source association. A fixture grant is the explicit
     * ordinary read-only authorization (selected base and provider), never a live backend: each
     * selected Case provisions its own custody from it. The Timing, Network and Resolver grants are
     * independent authorization flags; no live capability exists before a Case is admitted.
     */
    public record ProjectExecution(
            ProtosTestToolFileSelectionFacility.ProjectSources sources,
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture,
            boolean timing,
            boolean network,
            boolean resolver) {
        public ProjectExecution {
            Objects.requireNonNull(sources, "sources");
        }
    }

    private ProtosTestLogicalCaseExecutionFacility(
            Path core,
            ProtosModuleResolver fallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    sourceRoots,
            Map<String, Path> projectTreeCasesRootByCorpusId,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        this(
                core,
                fallbackResolver,
                sourceRoots,
                projectTreeCasesRootByCorpusId,
                null,
                runtimeHost,
                submission);
    }

    private ProtosTestLogicalCaseExecutionFacility(
            Path core,
            ProtosModuleResolver fallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    sourceRoots,
            Map<String, Path> projectTreeCasesRootByCorpusId,
            ProjectExecution project,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        this.project = project;
        this.bridge =
                new ProtosTestLogicalCaseAttemptBridge(
                        Objects.requireNonNull(core, "core"),
                        Objects.requireNonNull(
                                fallbackResolver,
                                "fallbackResolver"),
                        Objects.requireNonNull(
                                runtimeHost,
                                "runtimeHost"));
        this.sourceRoots =
                List.copyOf(
                        Objects.requireNonNull(
                                sourceRoots,
                                "sourceRoots"));
        this.projectTreeCasesRootByCorpusId =
                Map.copyOf(
                        Objects.requireNonNull(
                                projectTreeCasesRootByCorpusId,
                                "projectTreeCasesRootByCorpusId"));
        this.submission =
                Objects.requireNonNull(
                        submission,
                        "submission");
    }

    public static ProtosTestLogicalCaseExecutionFacility install(
            ProtosActivation activation,
            Path core,
            ProtosModuleResolver fallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    sourceRoots,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        return install(
                activation,
                BOOTSTRAP_SLOT,
                core,
                fallbackResolver,
                sourceRoots,
                runtimeHost,
                submission);
    }

    public static ProtosTestLogicalCaseExecutionFacility install(
            ProtosActivation activation,
            String slotName,
            Path core,
            ProtosModuleResolver fallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    sourceRoots,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        return install(
                activation,
                slotName,
                core,
                fallbackResolver,
                sourceRoots,
                Map.of(),
                runtimeHost,
                submission);
    }

    /**
     * TOOL009 Package Non-TOML Publication 2: installs this facility additionally aware of
     * project-tree CaseAuthority corpora. {@code projectTreeCasesRootByCorpusId} maps a corpusId to
     * its trusted physical {@code cases/} root; a corpusId absent from the map never accepts a
     * project-tree logical Case, exactly like the other three installations of this same facility
     * (ordinary, Actor-flavored, Group-flavored), which continue to pass an empty map through the
     * overload above and so never accept a project-tree authority descriptor.
     */
    public static ProtosTestLogicalCaseExecutionFacility install(
            ProtosActivation activation,
            String slotName,
            Path core,
            ProtosModuleResolver fallbackResolver,
            List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                    sourceRoots,
            Map<String, Path> projectTreeCasesRootByCorpusId,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(slotName, "slotName");

        if (slotName.isEmpty()) {
            throw new IllegalArgumentException(
                    "logical Case execution bootstrap slot name must not be empty");
        }

        if (activation.context().hasLocalSlot(slotName)) {
            throw new IllegalStateException(
                    "logical Case execution bootstrap slot already exists: "
                            + slotName);
        }

        ProtosTestLogicalCaseExecutionFacility facility =
                new ProtosTestLogicalCaseExecutionFacility(
                        core,
                        fallbackResolver,
                        sourceRoots,
                        projectTreeCasesRootByCorpusId,
                        runtimeHost,
                        submission);

        activation
                .context()
                .createLocalSlot(
                        slotName,
                        ProtosExactExecutionFacility.exactExecutionBootstrapClosure(
                                ProtosBuiltinDeclaration.TEST_LOGICAL_CASE_EXECUTION_FACILITY_INSTALL,
                                (caller, arguments) ->
                                        facility.execute(
                                                caller,
                                                arguments)));

        return facility;
    }

    /**
     * Creates the logical Case execution facility of one external project invocation, with the
     * same three-argument protocol, async admission, Future, cancellation and terminal handling as
     * every installed instance. Its closure is published only through the project's
     * execution-requirement binding, never as a bootstrap slot. The prepared package resolver is
     * the Case Processes' module resolver.
     */
    public static ProtosTestLogicalCaseExecutionFacility createProject(
            Path core,
            ProjectExecution project,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosAsyncExactExecutionFacility.Submission submission) {
        Objects.requireNonNull(project, "project");
        return new ProtosTestLogicalCaseExecutionFacility(
                core,
                project.sources().resolver(),
                List.of(),
                Map.of(),
                project,
                runtimeHost,
                submission);
    }

    /** The ordinary logical Case execution closure of this facility. */
    public ProtosClosureValue closure() {
        return ProtosExactExecutionFacility.exactExecutionBootstrapClosure(ProtosBuiltinDeclaration.TEST_LOGICAL_CASE_EXECUTION_FACILITY_CLOSURE, this::execute);
    }

    private Object execute(
            ProtosActivation caller,
            List<?> arguments) {
        if (arguments.size() != 3
                || !(arguments.get(0)
                        instanceof ProtosArrayValue sourceAssociation)
                || !(arguments.get(1)
                        instanceof ProtosArrayValue signature)
                || !(arguments.get(2)
                        instanceof ProtosStringValue selector)) {
            throw ProtosExactExecutionFacility.ordinaryError(caller);
        }

        List<Object> association =
                sourceAssociation.indexedSnapshot();

        if ((association.size() != 2 && association.size() != 3)
                || !(association.get(0)
                        instanceof ProtosStringValue corpusId)
                || !(association.get(1)
                        instanceof ProtosStringValue sourcePath)
                || corpusId.value().isEmpty()
                || sourcePath.value().isEmpty()) {
            throw ProtosExactExecutionFacility.ordinaryError(caller);
        }

        ArrayList<String> expectedSignature = new ArrayList<>();

        for (Object value : signature.indexedSnapshot()) {
            if (!(value instanceof ProtosStringValue name)
                    || name.value().isEmpty()) {
                throw ProtosExactExecutionFacility.ordinaryError(caller);
            }

            expectedSignature.add(name.value());
        }

        final ProtosTestLogicalCaseAttemptBridge.Request request;
        try {
            request =
                    project == null
                            ? repositoryRequest(
                                    caller,
                                    association,
                                    corpusId,
                                    sourcePath,
                                    expectedSignature,
                                    selector)
                            : projectRequest(
                                    association,
                                    corpusId,
                                    sourcePath,
                                    expectedSignature,
                                    selector);
        } catch (IOException | IllegalArgumentException failure) {
            throw ProtosExactExecutionFacility.ordinaryError(caller);
        }

        return start(
                caller,
                request,
                corpusId.value(),
                sourcePath.value());
    }

    /** Repository Case: the existing corpus source authority and optional D133 descriptor. */
    private ProtosTestLogicalCaseAttemptBridge.Request repositoryRequest(
            ProtosActivation caller,
            List<Object> association,
            ProtosStringValue corpusId,
            ProtosStringValue sourcePath,
            List<String> expectedSignature,
            ProtosStringValue selector)
            throws IOException {
        // TOOL009 Package Non-TOML Publication 2: a third sourceAssociation element carries the
        // D133 project-tree CaseAuthority descriptor. This stays the ordinary 4-argument logical
        // Case protocol; the descriptor travels inside the single sourceAssociation argument
        // rather than widening the protocol's arity.
        Path projectTreeCasesRoot = null;
        String projectTreeFixtureIdentity = null;

        if (association.size() == 3) {
            if (!(association.get(2) instanceof ProtosArrayValue descriptor)) {
                throw ProtosExactExecutionFacility.ordinaryError(caller);
            }

            projectTreeFixtureIdentity =
                    ProtosTestLogicalCaseAttemptBridge.fixtureIdentity(
                            descriptor,
                            caller);

            projectTreeCasesRoot =
                    projectTreeCasesRootByCorpusId.get(corpusId.value());

            if (projectTreeCasesRoot == null) {
                throw ProtosExactExecutionFacility.ordinaryError(caller);
            }
        }

        Path physicalPath =
                ProtosTestToolFileSelectionFacility.resolveAuthorizedSource(
                        sourceRoots,
                        corpusId.value(),
                        sourcePath.value());

        return new ProtosTestLogicalCaseAttemptBridge.Request(
                physicalPath,
                expectedSignature,
                selector.value(),
                projectTreeCasesRoot,
                projectTreeFixtureIdentity);
    }

    /**
     * External project Case: never a project-tree CaseAuthority, and its source must be registered
     * in this invocation's project corpus. The grants come only from the host invocation.
     */
    private ProtosTestLogicalCaseAttemptBridge.Request projectRequest(
            List<Object> association,
            ProtosStringValue corpusId,
            ProtosStringValue sourcePath,
            List<String> expectedSignature,
            ProtosStringValue selector)
            throws IOException {
        if (association.size() != 2) {
            throw new IOException("external project source association has a descriptor");
        }

        Path physicalPath =
                project.sources().requireRegistered(corpusId.value(), sourcePath.value());
        ProtosModuleKey entry = project.sources().entrySource(sourcePath.value());

        return ProtosTestLogicalCaseAttemptBridge.Request.project(
                physicalPath,
                expectedSignature,
                selector.value(),
                entry,
                project.fixture(),
                project.timing(),
                project.network(),
                project.resolver());
    }

    private ProtosFutureValue start(
            ProtosActivation caller,
            ProtosTestLogicalCaseAttemptBridge.Request request,
            String diagnosticCorpusId,
            String diagnosticSourcePath) {
        ProtosPrelude callerPrelude =
                caller
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "logical Case completion requires caller Core prelude"));

        ProtosFutureValue future =
                new ProtosFutureValue(
                        callerPrelude.futurePrototype(),
                        caller.executionDomain());

        Operation operation =
                new Operation(
                        caller,
                        callerPrelude,
                        future,
                        request,
                        diagnosticCorpusId,
                        diagnosticSourcePath);

        registerOutstanding(operation);
        future.attachCancellationProducer(operation::requestCancellation);
        caller.executionDomain()
                .registerActorNonTaskFutureForRuntime(future);

        try {
            operation.submit();
        } catch (RuntimeException failure) {
            operation.submissionFailed();
            throw failure;
        }

        return future;
    }

    private synchronized void registerOutstanding(
            Operation operation) {
        if (closed) {
            throw new IllegalStateException(
                    "logical Case execution facility is closed");
        }

        Objects.requireNonNull(operation, "operation");
        if (indexOfOutstanding(operation) < 0) {
            outstanding.add(operation);
        }
    }

    private int indexOfOutstanding(Operation operation) {
        for (int index = 0; index < outstanding.size(); index++) {
            if (outstanding.get(index) == operation) return index;
        }
        return -1;
    }

    private void operationTerminal(Operation operation) {
        synchronized (this) {
            int index = indexOfOutstanding(operation);
            if (index >= 0) {
                outstanding.remove(index);
            }
            notifyAll();
        }
    }

    private static ProtosObjectValue rematerialize(
            ProtosTestLogicalCaseAttemptBridge.Result result,
            ProtosActivation caller,
            ProtosPrelude callerPrelude) {
        ProtosObjectValue envelope =
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());

        String phase =
                switch (result.phase()) {
                    case REMATERIALIZATION_ERROR ->
                            "rematerialization-error";
                    case CASE_EXECUTION ->
                            "case-execution";
                };

        envelope.createLocalSlot(
                "phase",
                new ProtosStringValue(phase));

        envelope.createLocalSlot(
                "observation",
                ProtosExactExecutionFacility.observation(
                        result.captured(),
                        caller,
                        callerPrelude,
                        result.sourcePrelude()));

        envelope.freeze();
        return envelope;
    }

    @Override
    public void close() {
        boolean interrupted = false;

        synchronized (this) {
            closed = true;

            while (!outstanding.isEmpty()) {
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

    private final class Operation {
        private final ProtosActivation caller;
        private final ProtosPrelude callerPrelude;
        private final ProtosFutureValue future;
        private final ProtosTestLogicalCaseAttemptBridge.Request request;
        private final String diagnosticCorpusId;
        private final String diagnosticSourcePath;
        private final ProtosTestToolPerf017Admission.OperationCorrelation diagnosticCorrelation;

        private ProtosAsyncExactExecutionFacility.Submitted submitted;
        private boolean cancellationRequested;
        private boolean running;
        private boolean hostTerminal;

        private Operation(
                ProtosActivation caller,
                ProtosPrelude callerPrelude,
                ProtosFutureValue future,
                ProtosTestLogicalCaseAttemptBridge.Request request,
                String diagnosticCorpusId,
                String diagnosticSourcePath) {
            this.caller =
                    Objects.requireNonNull(
                            caller,
                            "caller");
            this.callerPrelude =
                    Objects.requireNonNull(
                            callerPrelude,
                            "callerPrelude");
            this.future =
                    Objects.requireNonNull(
                            future,
                            "future");
            this.request =
                    Objects.requireNonNull(
                            request,
                            "request");
            this.diagnosticCorpusId =
                    Objects.requireNonNull(
                            diagnosticCorpusId,
                            "diagnosticCorpusId");
            this.diagnosticSourcePath =
                    Objects.requireNonNull(
                            diagnosticSourcePath,
                            "diagnosticSourcePath");
            this.diagnosticCorrelation =
                    ProtosTestToolPerf017Admission.operationCorrelation(caller);
        }

        private void emitAdmission(String phase) {
            ProtosTestToolPerf017Admission.emitOperation(
                    diagnosticCorrelation,
                    phase,
                    diagnosticCorpusId,
                    diagnosticSourcePath,
                    request.selector());
        }

        private void emitFutureTerminal(boolean transitioned) {
            if (transitioned) {
                emitAdmission(ProtosTestToolPerf017Admission.FUTURE_TERMINAL);
            }
        }

        private void submit() {
            synchronized (this) {
                if (cancellationRequested) {
                    finishHostWithoutStarting();
                    return;
                }
            }

            emitAdmission(ProtosTestToolPerf017Admission.SUBMIT_ENTER);
            ProtosAsyncExactExecutionFacility.Submitted accepted =
                    Objects.requireNonNull(
                            submission.submit(this::runHost),
                            "submission returned null handle");
            emitAdmission(ProtosTestToolPerf017Admission.SUBMIT_RETURN);

            boolean cancelAccepted;
            synchronized (this) {
                if (hostTerminal) {
                    return;
                }

                submitted = accepted;
                cancelAccepted =
                        cancellationRequested
                                && !running;
            }

            if (cancelAccepted
                    && cancelBeforeStart(accepted)) {
                finishHostWithoutStarting();
            }
        }

        private void runHost() {
            emitAdmission(ProtosTestToolPerf017Admission.CARRIER_RUN_BEGIN);
            boolean cancelledBeforeStart;

            synchronized (this) {
                if (hostTerminal) {
                    return;
                }

                cancelledBeforeStart =
                        cancellationRequested;

                if (!cancelledBeforeStart) {
                    running = true;
                }
            }

            if (cancelledBeforeStart) {
                finishHostWithoutStarting();
                return;
            }

            ProtosTestLogicalCaseAttemptBridge.Result result = null;
            Throwable hostFailure = null;

            try {
                result = bridge.execute(request);
            } catch (Exception | StackOverflowError failure) {
                // A stack overflow must complete the Case's Future rather than
                // strand the Test Tool waiting for an abandoned host worker.
                hostFailure = failure;
            }

            emitAdmission(ProtosTestToolPerf017Admission.HOST_CASE_DONE);
            enqueueCallerCompletion(
                    result,
                    hostFailure);
            finishHostAfterRun();
        }

        private void enqueueCallerCompletion(
                ProtosTestLogicalCaseAttemptBridge.Result result,
                Throwable hostFailure) {
            ProtosLogicalCaseCallerCompletion.enqueue(
                    caller,
                    future,
                    hostFailure,
                    () ->
                            rematerialize(
                                    Objects.requireNonNull(
                                            result,
                                            "logical Case completion"),
                                    caller,
                                    callerPrelude),
                    () ->
                            emitAdmission(
                                    ProtosTestToolPerf017Admission
                                            .COMPLETION_TASK_BEGIN),
                    this::emitFutureTerminal);
        }

        private void requestCancellation() {
            ProtosAsyncExactExecutionFacility.Submitted accepted;
            boolean mayWithdraw;

            synchronized (this) {
                if (cancellationRequested) {
                    return;
                }

                cancellationRequested = true;
                accepted = submitted;
                mayWithdraw =
                        !running
                                && !hostTerminal
                                && accepted != null;
            }

            emitFutureTerminal(future.cancelTerminal());

            if (mayWithdraw
                    && cancelBeforeStart(accepted)) {
                finishHostWithoutStarting();
            }
        }

        private boolean cancelBeforeStart(
                ProtosAsyncExactExecutionFacility.Submitted accepted) {
            try {
                return accepted.cancelIfNotStarted();
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        private void submissionFailed() {
            emitFutureTerminal(future.cancelTerminal());
            finishHostWithoutStarting();
        }

        private void finishHostWithoutStarting() {
            boolean terminalNow;

            synchronized (this) {
                terminalNow =
                        !hostTerminal
                                && !running;

                if (terminalNow) {
                    hostTerminal = true;
                }
            }

            if (terminalNow) {
                operationTerminal(this);
            }
        }

        private void finishHostAfterRun() {
            boolean terminalNow;

            synchronized (this) {
                running = false;
                terminalNow = !hostTerminal;

                if (terminalNow) {
                    hostTerminal = true;
                }
            }

            if (terminalNow) {
                operationTerminal(this);
            }
        }
    }
}
