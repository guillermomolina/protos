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
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosResolverCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.source.Source;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * TOOL009 local bridge for one already-discovered logical Case.
 *
 * <p>The request contains only inert discovery data. Each attempt creates a fresh semantic Process,
 * re-materializes the source declaration before publishing any Case authority, validates the exact
 * discovery signature, resolves one local selector in Protos, and only then invokes the selected
 * Test value. Live Test/body values never cross a Process boundary.
 *
 * <p>TOOL009 Package Non-TOML Publication 2: when a request also carries a project-tree
 * CaseAuthority root and fixture identity, this bridge additionally provisions a fresh read-only
 * physical project-tree authority for the exact same Process, before the source declaration
 * executes, and installs it under the {@code projectTreeFilesystem} slot the declaration's module
 * scope closes over. Discovery, selection and the selected Test's {@code call()} then run in that
 * one Process, so the CaseAuthority provisioning and the suite-native selection authority are never
 * split across two Processes. {@link #resolveAuthorityRoot} and {@link #fixtureIdentity} own the
 * D133/D134 trusted-root confinement mechanics this bridge and {@link
 * ProtosTestLogicalCaseExecutionFacility} share; there is exactly one CaseAuthority model.
 *
 * <p>External project Cases supply the exact root-package SOURCE identity selected by the prepared
 * package resolver instead of a physical direct-file entry. Their fresh Process binds that same
 * resolver; the declaration is rematerialized and its complete signature validated before the
 * selected Test is invoked with one ordinary environment object. The environment is composed in
 * ordinary Protos from authentic capability values published only after successful selection:
 * independent captured {@code stdout}/{@code stderr} stream views and, when explicitly granted,
 * the Process-owned {@code timing}, {@code network} and {@code resolver} capabilities and a fresh
 * read-only {@code filesystem} whose custody is provisioned for this Case alone from the explicit
 * ordinary fixture authorization and revoked, with every File it still holds, at this attempt's
 * cleanup boundary.
 *
 * <p>This bridge owns no CaseId encoding, scheduling, retry, tags, result policy or resource
 * policy.
 */
final class ProtosTestLogicalCaseAttemptBridge {

    enum Phase {
        REMATERIALIZATION_ERROR,
        CASE_EXECUTION
    }

    record Request(
            Path sourcePath,
            List<String> expectedSignature,
            String selector,
            Path projectTreeCasesRoot,
            String projectTreeFixtureIdentity,
            ProtosModuleKey projectEntry,
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection projectFixture,
            boolean projectTiming,
            boolean projectNetwork,
            boolean projectResolver) {

        Request {
            sourcePath =
                    Objects.requireNonNull(sourcePath, "sourcePath")
                            .toAbsolutePath()
                            .normalize();
            expectedSignature =
                    List.copyOf(
                            Objects.requireNonNull(
                                    expectedSignature,
                                    "expectedSignature"));
            selector = Objects.requireNonNull(selector, "selector");

            if (selector.isEmpty()) {
                throw new IllegalArgumentException(
                        "logical Case selector must not be empty");
            }

            for (String name : expectedSignature) {
                if (name == null || name.isEmpty()) {
                    throw new IllegalArgumentException(
                            "declaration signature contains an invalid selector");
                }
            }

            if ((projectTreeCasesRoot == null) != (projectTreeFixtureIdentity == null)) {
                throw new IllegalArgumentException(
                        "project-tree CaseAuthority root and fixture identity must be supplied"
                                + " together");
            }

            if (projectTreeCasesRoot != null) {
                projectTreeCasesRoot = projectTreeCasesRoot.toAbsolutePath().normalize();

                if (projectTreeFixtureIdentity.isEmpty()) {
                    throw new IllegalArgumentException(
                            "project-tree CaseAuthority fixture identity must not be empty");
                }
            }

            if (projectEntry == null) {
                if (projectFixture != null
                        || projectTiming
                        || projectNetwork
                        || projectResolver) {
                    throw new IllegalArgumentException(
                            "Case environment grants require an external project entry");
                }
            } else if (projectTreeCasesRoot != null || !projectEntry.isSource()) {
                throw new IllegalArgumentException(
                        "external project entry must be one exact SOURCE identity");
            }
        }

        Request(
                Path sourcePath,
                List<String> expectedSignature,
                String selector) {
            this(sourcePath, expectedSignature, selector, null, null);
        }

        Request(
                Path sourcePath,
                List<String> expectedSignature,
                String selector,
                Path projectTreeCasesRoot,
                String projectTreeFixtureIdentity) {
            this(
                    sourcePath,
                    expectedSignature,
                    selector,
                    projectTreeCasesRoot,
                    projectTreeFixtureIdentity,
                    null,
                    null,
                    false,
                    false,
                    false);
        }

        /**
         * External project Case: {@code projectEntry} is the exact root-package SOURCE identity
         * selected by the prepared package resolver; the grants are fixed by the host invocation.
         * A fixture grant is the explicit ordinary read-only authorization; the Case-private
         * custody is provisioned from it only after successful selection.
         */
        static Request project(
                Path sourcePath,
                List<String> expectedSignature,
                String selector,
                ProtosModuleKey projectEntry,
                ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection projectFixture,
                boolean projectTiming,
                boolean projectNetwork,
                boolean projectResolver) {
            return new Request(
                    sourcePath,
                    expectedSignature,
                    selector,
                    null,
                    null,
                    Objects.requireNonNull(projectEntry, "projectEntry"),
                    projectFixture,
                    projectTiming,
                    projectNetwork,
                    projectResolver);
        }
    }

    record Result(
            Phase phase,
            ProtosCapturedProcessExecution.Result captured,
            ProtosPrelude sourcePrelude) {

        Result {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(captured, "captured");
            Objects.requireNonNull(sourcePrelude, "sourcePrelude");
        }

        ProtosExecutionOutcome outcome() {
            return captured.outcome();
        }

        byte[] stdout() {
            return captured.stdout();
        }

        byte[] stderr() {
            return captured.stderr();
        }
    }

    private final Path core;
    private final ProtosModuleResolver fallbackResolver;
    private final ProtosPolyglotRuntimeHost runtimeHost;
    private ProtosPrelude sharedPrelude;

    ProtosTestLogicalCaseAttemptBridge(
            Path core,
            ProtosModuleResolver fallbackResolver,
            ProtosPolyglotRuntimeHost runtimeHost) {
        this.core =
                Objects.requireNonNull(core, "core")
                        .toAbsolutePath()
                        .normalize();
        this.fallbackResolver =
                Objects.requireNonNull(
                        fallbackResolver,
                        "fallbackResolver");
        this.runtimeHost =
                Objects.requireNonNull(
                        runtimeHost,
                        "runtimeHost");
    }

    /**
     * Returns the Core Prelude shared by every Case attempt of this bridge, bootstrapping it on
     * first use.
     *
     * <p>Core bootstrap is independent of the Case: the per-Case source tree is supplied to each
     * Process through {@link ProtosPolyglotProcessContext#bindModuleResolver} and reached via
     * {@link ProtosContextBoundModuleResolver}. The Prelude's shared standard graph is frozen and
     * is already shared across concurrent Processes by the exact-execution facilities; genuinely
     * per-Case state (Process, Actor module state, Contexts, suite declaration) is still created
     * fresh for every attempt.
     */
    private synchronized ProtosPrelude sharedPrelude() throws IOException {
        if (sharedPrelude == null) {
            sharedPrelude =
                    new ProtosCoreBootstrap()
                            .bootstrap(
                                    core,
                                    new ProtosContextBoundModuleResolver(fallbackResolver));
        }
        return sharedPrelude;
    }

    Result execute(Request request) throws Exception {
        Objects.requireNonNull(request, "request");

        // External project Case: the prepared package resolver and the exact registered SOURCE.
        if (request.projectEntry() != null) {
            return executeWithinProcess(
                    request, fallbackResolver, request.projectEntry(), null);
        }

        // Repository Case: direct-file resolver construction stays exclusive to this mode.
        String source =
                Files.readString(
                        request.sourcePath(),
                        StandardCharsets.UTF_8);

        try (ProtosDirectFileModuleResolver resolver =
                new ProtosDirectFileModuleResolver(
                        request.sourcePath(),
                        source,
                        fallbackResolver)) {

            ProtosNioReadOnlyTreeFilesystemBackend projectTreeBackend =
                    request.projectTreeCasesRoot() == null
                            ? null
                            : new ProtosNioReadOnlyTreeFilesystemBackend(
                                    resolveAuthorityRoot(
                                            request.projectTreeCasesRoot(),
                                            request.projectTreeFixtureIdentity()));

            try {
                if (projectTreeBackend != null
                        && !projectTreeBackend.secureConfinementAvailable()) {
                    throw new IOException(
                            "secure project-tree CaseAuthority confinement is unavailable");
                }

                return executeWithinProcess(
                        request,
                        resolver,
                        resolver.entryModule(),
                        projectTreeBackend);
            } finally {
                if (projectTreeBackend != null) {
                    projectTreeBackend.close();
                }
            }
        }
    }

    /**
     * The single logical Case attempt of both invocation modes.
     *
     * <p>One fresh Process is hosted with captured stdout and stderr, the resolver is bound to its
     * Context, the declaration is rematerialized from {@code entry} in a fresh RootActor module
     * activation, and the complete discovery signature is validated before the selected Test is
     * resolved and invoked. Process termination and terminal Context disposition always complete
     * before this method returns.
     *
     * <p>A Timing grant binds to exactly one Process incarnation at construction; for an external
     * project Case it is that host-private representation, published to guest code only through
     * the Case environment after successful selection. No timer, observation or sample is
     * performed while preparing it. The declaration activation is an ordinary module activation,
     * never the standalone initial activation, so no Process, Filesystem or Timing slot reaches
     * the declaration's lexical context. Repository Cases keep the D133 project-tree authority and
     * zero-argument invocation; external project Cases never receive the D133 module slot and are
     * invoked with their environment.
     *
     * <p>Network and Resolver grants follow the same rule: each authorized attempt obtains its own
     * capability from the shared RuntimeHost (the Network capability is a view over the host's
     * shared networking plane and has no per-capability close; the Resolver owns its backend),
     * binds it to this fresh Process only, and publishes it only after successful selection. No
     * connect, listen or lookup is performed while preparing them. A failure before the Process
     * takes custody retires the Resolver and Timing grants this attempt acquired; afterwards the
     * Process termination cutover retires them and its existing custody releases every Network
     * resource the Case still holds. The shared RuntimeHost and its networking plane are never
     * closed by an attempt. Cleanup failures never replace the primary failure.
     */
    private Result executeWithinProcess(
            Request request,
            ProtosModuleResolver resolver,
            ProtosModuleKey entry,
            ProtosNioReadOnlyTreeFilesystemBackend projectTreeBackend)
            throws Exception {
        boolean externalProject = request.projectEntry() != null;
        ProtosPrelude prelude = sharedPrelude();

        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        ProtosTimingCapabilityValue timing = null;
        ProtosResolverCapabilityValue resolverCapability = null;
        ProtosNetworkCapabilityValue network = null;
        ProtosProcessRuntime process;
        try {
            timing = request.projectTiming() ? runtimeHost.provisionHostTiming(prelude) : null;
            resolverCapability =
                    request.projectResolver() ? runtimeHost.provisionHostResolver(prelude) : null;
            network = request.projectNetwork() ? runtimeHost.provisionHostNetwork(prelude) : null;

            process =
                    new ProtosProcessRuntime(
                            prelude.actorRefPrototypeForRuntime(),
                            null,
                            network,
                            null,
                            resolverCapability,
                            null,
                            null,
                            null,
                            timing);
        } catch (Exception | Error failure) {
            // No Process took custody: retire this attempt's own grants. They were provisioned
            // for this attempt alone, so no other Process can own them; retirement is idempotent.
            retireUnownedGrant(timing, resolverCapability, failure);
            throw failure;
        }

        ProtosPolyglotProcessContext processContext = null;
        ProtosNioReadOnlyTreeFilesystemBackend fixtureBackend = null;
        Throwable primary = null;

        try {
            var rootActor = process.rootActorForRuntime();

            ProtosActivation declarationActivation =
                    prelude.newModuleActivation(
                            rootActor.moduleState(),
                            null,
                            prelude.newExecutionContext(),
                            rootActor.executionDomain());

            processContext =
                    runtimeHost.hostProcess(
                            process,
                            InputStream.nullInputStream(),
                            stdout,
                            stderr);

            processContext.bindModuleResolver(resolver);

            process.establishStandardStreamsForRuntime(
                    ProtosStandardProcessStreamProtocol.createReadablePrototype(),
                    ProtosStandardProcessStreamProtocol.createWritablePrototype(),
                    prelude.bytesPrototypeForRuntime(),
                    null,
                    ProtosStandaloneHostedExecution.writableBackend(stdout),
                    ProtosStandaloneHostedExecution.writableBackend(stderr));

            ProtosExecutionOutcome declaration =
                    ProtosCanonicalInitialModuleExecution.execute(
                            prelude,
                            resolver,
                            entry,
                            declarationActivation);

            if (declaration.state()
                    != ProtosExecutionOutcome.State.COMPLETED) {
                return result(
                        Phase.REMATERIALIZATION_ERROR,
                        declaration,
                        stdout,
                        stderr,
                        prelude);
            }

            ProtosObjectValue module =
                    rootActor.moduleState()
                            .lookup(entry)
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "rematerialized suite module is not cached"))
                            .instance();

            if (projectTreeBackend != null) {
                installProjectTreeFilesystem(
                        module,
                        prelude,
                        declarationActivation,
                        projectTreeBackend);
            }

            // External project Processes admit only Standard-Library-only private helpers.
            String helper = externalProject ? "Declaration" : "Discovery";
            ProtosActivation selectionActivation =
                    selectionActivation(
                            prelude,
                            rootActor,
                            module,
                            request,
                            helper);

            try {
                processContext.evaluatePersistent(
                        selectionSource(helper),
                        selectionActivation);
            } catch (ProtosSignalException mismatch) {
                return result(
                        Phase.REMATERIALIZATION_ERROR,
                        ProtosExecutionOutcome.failed(
                                mismatch.error()),
                        stdout,
                        stderr,
                        prelude);
            }

            Source invocation = invocationSource();
            if (externalProject) {
                // Selection succeeded: only now do the Case environment authorities exist.
                ProtosObjectValue selectionContext = selectionActivation.context();
                selectionContext.createLocalSlot(
                        "caseStdout",
                        process.stdoutForRuntime()
                                .orElseThrow(
                                        () -> new IllegalStateException(
                                                "Case stdout is unavailable")));
                selectionContext.createLocalSlot(
                        "caseStderr",
                        process.stderrForRuntime()
                                .orElseThrow(
                                        () -> new IllegalStateException(
                                                "Case stderr is unavailable")));
                if (timing != null) {
                    selectionContext.createLocalSlot("caseTiming", timing);
                }
                if (network != null) {
                    selectionContext.createLocalSlot("caseNetwork", network);
                }
                if (resolverCapability != null) {
                    selectionContext.createLocalSlot("caseResolver", resolverCapability);
                }
                if (request.projectFixture() != null) {
                    fixtureBackend = request.projectFixture().provision();
                    selectionContext.createLocalSlot(
                            "caseFilesystem",
                            readOnlyFilesystem(prelude, selectionActivation, fixtureBackend));
                }
                invocation =
                        environmentInvocationSource(
                                timing != null,
                                network != null,
                                resolverCapability != null,
                                fixtureBackend != null);
            }

            ProtosExecutionOutcome body =
                    processContext.execute(
                            invocation,
                            selectionActivation);

            return result(
                    Phase.CASE_EXECUTION,
                    body,
                    stdout,
                    stderr,
                    prelude);
        } catch (Exception | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            retireAttempt(process, processContext, fixtureBackend, primary);
        }
    }

    /**
     * Retires grants acquired by an attempt whose Process never took custody of them. A Timing or
     * Resolver grant already bound to the failed Process construction was retired by it; repeating
     * the idempotent retirement is harmless. Secondary failures are suppressed into the primary.
     */
    private static void retireUnownedGrant(
            ProtosTimingCapabilityValue timing,
            ProtosResolverCapabilityValue resolverCapability,
            Throwable primary) {
        if (timing != null) {
            try {
                timing.retireForRuntime();
            } catch (RuntimeException | Error cleanupFailure) {
                primary.addSuppressed(cleanupFailure);
            }
        }
        if (resolverCapability != null) {
            try {
                resolverCapability.retireForRuntime();
            } catch (RuntimeException | Error cleanupFailure) {
                primary.addSuppressed(cleanupFailure);
            }
        }
    }

    /**
     * The attempt cleanup boundary. The Process owns every grant bound at construction, so its
     * existing termination cutover retires them and releases the Network resources it holds; the
     * hosted Context's terminal disposition is awaited only when hosting succeeded (an unhosted
     * Process is only requested to terminate, as the standalone bootstrap does). The Case-private
     * fixture backend is always closed. With a primary failure, cleanup failures are suppressed
     * into it; otherwise the first cleanup failure propagates.
     */
    private static void retireAttempt(
            ProtosProcessRuntime process,
            ProtosPolyglotProcessContext processContext,
            ProtosNioReadOnlyTreeFilesystemBackend fixtureBackend,
            Throwable primary)
            throws IOException {
        Throwable cleanup = null;
        try {
            process.requestTerminationForRuntime();
            if (processContext != null) {
                process.awaitTerminationForRuntime();
                processContext.awaitTerminalDispositionForRuntime();
            }
        } catch (RuntimeException | Error failure) {
            cleanup = failure;
        }
        if (fixtureBackend != null) {
            try {
                fixtureBackend.close();
            } catch (IOException | RuntimeException | Error failure) {
                if (cleanup == null) {
                    cleanup = failure;
                } else {
                    cleanup.addSuppressed(failure);
                }
            }
        }
        if (cleanup == null) {
            return;
        }
        if (primary != null) {
            primary.addSuppressed(cleanup);
            return;
        }
        if (cleanup instanceof IOException io) {
            throw io;
        }
        if (cleanup instanceof RuntimeException runtime) {
            throw runtime;
        }
        throw (Error) cleanup;
    }

    /**
     * Creates one authentic read-only Filesystem capability over a Case-private backend through the
     * existing standard Filesystem protocol, without installing it into any module.
     */
    private static ProtosFilesystemValue readOnlyFilesystem(
            ProtosPrelude prelude,
            ProtosActivation owner,
            ProtosStandardFilesystemProtocol.Backend backend) {
        ProtosObjectValue rawFilesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        prelude.bytesPrototypeForRuntime(),
                        owner,
                        backend);

        if (!(rawFilesystem instanceof ProtosFilesystemValue filesystem)) {
            throw new IllegalStateException(
                    "Case environment Filesystem has the wrong value family");
        }

        return filesystem;
    }

    /**
     * Installs the project-tree CaseAuthority Filesystem onto the already-declared module
     * instance, after {@link ProtosCanonicalInitialModuleExecution} has cached and executed it.
     *
     * <p>{@code ProtosCanonicalInitialModuleExecution.execute} caches the declaration
     * activation's own context as the module's instance before running the module's top-level
     * declarations ("the normative cache-before-execute point"); a pre-existing slot on that
     * object at that point is host contamination of the module's own declaration surface, not an
     * ambient capability. Installing the capability afterward, directly on the resulting module
     * instance, keeps declaration pristine while remaining visible to any Test Closure declared
     * during that same declaration: a Closure captures a live reference to its enclosing module
     * instance, not a snapshot, so a slot added immediately after declaration is still visible
     * when the selected Test later calls {@code call()}.
     */
    private static void installProjectTreeFilesystem(
            ProtosObjectValue module,
            ProtosPrelude prelude,
            ProtosActivation declarationActivation,
            ProtosNioReadOnlyTreeFilesystemBackend projectTreeBackend) {
        ProtosFilesystemValue filesystem =
                readOnlyFilesystem(prelude, declarationActivation, projectTreeBackend);

        if (module.hasLocalSlot("projectTreeFilesystem")) {
            throw new IllegalStateException(
                    "project-tree CaseAuthority slot already exists");
        }

        module.createLocalSlot("projectTreeFilesystem", filesystem);
    }

    private static Result result(
            Phase phase,
            ProtosExecutionOutcome outcome,
            ByteArrayOutputStream stdout,
            ByteArrayOutputStream stderr,
            ProtosPrelude sourcePrelude) {
        return new Result(
                phase,
                new ProtosCapturedProcessExecution.Result(
                        outcome,
                        stdout.toByteArray(),
                        stderr.toByteArray()),
                sourcePrelude);
    }

    private static ProtosActivation selectionActivation(
            ProtosPrelude prelude,
            com.guillermomolina.protos.runtime.ProtosActor rootActor,
            ProtosObjectValue module,
            Request request,
            String helperName) {

        ProtosObjectValue context =
                prelude.newExecutionContext();

        ArrayList<Object> selectors =
                new ArrayList<>(
                        request.expectedSignature().size());

        for (String selector : request.expectedSignature()) {
            selectors.add(new ProtosStringValue(selector));
        }

        context.createLocalSlot(
                "discoverySubject",
                module);
        context.createLocalSlot(
                "expectedSignature",
                prelude.newFrozenArray(selectors));
        context.createLocalSlot(
                "selectedSelector",
                new ProtosStringValue(request.selector()));

        ProtosActivation selection =
                prelude.newModuleActivation(
                        rootActor.moduleState(),
                        null,
                        context,
                        rootActor.executionDomain());
        // D242: the host selects the exact private helper SOURCE identity explicitly and binds its
        // Actor-local module instance; the snippet performs no ambient self: import. External
        // project Cases use Declaration, whose imports are Standard Library only.
        context.createLocalSlot(
                helperName,
                ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(
                        ProtosBundledToolModuleResolver.toolSourceKey("test", helperName),
                        selection));
        return selection;
    }

    /**
     * D133 project-tree CaseAuthority descriptor validation, shared with {@link
     * ProtosTestLogicalCaseExecutionFacility} so the async facility decodes a
     * sourceAssociation's optional third element with the exact same descriptor
     * shape this bridge provisions against.
     */
    static String fixtureIdentity(
            ProtosArrayValue descriptor,
            ProtosActivation caller) {
        if (descriptor.indexedSize() != 4) {
            throw ProtosExactExecutionFacility.ordinaryError(caller);
        }

        Object kind = descriptor.indexedAt(0);
        Object fixture = descriptor.indexedAt(1);
        Object isolation = descriptor.indexedAt(2);
        Object lifecycle = descriptor.indexedAt(3);

        if (!(kind instanceof ProtosStringValue kindValue)
                || !(fixture instanceof ProtosStringValue fixtureValue)
                || !(isolation instanceof ProtosStringValue isolationValue)
                || !(lifecycle instanceof ProtosStringValue lifecycleValue)
                || !kindValue.value().equals("project-tree")
                || !isolationValue.value().equals("case")
                || !lifecycleValue.value().equals("case")
                || fixtureValue.value().isEmpty()) {
            throw ProtosExactExecutionFacility.ordinaryError(caller);
        }

        return fixtureValue.value();
    }

    /**
     * D133/D134 trusted-root confinement: resolves one fixture's physical authority
     * root under {@code casesRoot}, rejecting an absolute or escaping fixture
     * identity before any Filesystem backend is opened against it.
     */
    static Path resolveAuthorityRoot(
            Path casesRoot,
            String fixtureIdentity) {
        Path logical = Path.of(fixtureIdentity);

        if (logical.isAbsolute()) {
            throw new IllegalArgumentException(
                    "CaseAuthority fixture identity must be relative");
        }

        Path resolved =
                casesRoot.toAbsolutePath().normalize().resolve(logical).normalize();

        if (!resolved.startsWith(casesRoot.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException(
                    "CaseAuthority fixture identity escapes cases root");
        }

        return resolved;
    }

    private static Source selectionSource(String helperName) {
        return source(
                "<tool009-logical-case-selection>",
                "selected:\n"
                        + "    " + helperName + ".resolveSelectedTest(\n"
                        + "        discoverySubject,\n"
                        + "        expectedSignature,\n"
                        + "        selectedSelector\n"
                        + "    )\n"
                        + "\n"
                        + "selected\n");
    }

    /**
     * Ordinary Protos composition of the selected Case environment from the authentic capability
     * values the host published after selection; absent grants install no slot.
     */
    private static Source environmentInvocationSource(
            boolean timing,
            boolean network,
            boolean resolver,
            boolean filesystem) {
        StringBuilder text = new StringBuilder();
        text.append("environment: {\n");
        text.append("    stdout: caseStdout\n");
        text.append("    stderr: caseStderr\n");
        if (timing) {
            text.append("    timing: caseTiming\n");
        }
        if (network) {
            text.append("    network: caseNetwork\n");
        }
        if (resolver) {
            text.append("    resolver: caseResolver\n");
        }
        if (filesystem) {
            text.append("    filesystem: caseFilesystem\n");
        }
        text.append("}\n");
        text.append("environment.freeze()\n");
        text.append("selected(environment)\n");
        text.append("null\n");
        return source("<logical-case-environment-body>", text.toString());
    }

    private static Source invocationSource() {
        return source(
                "<tool009-logical-case-body>",
                """
                selected()
                """);
    }

    private static Source source(
            String name,
            String characters) {
        return Source.newBuilder(
                        ProtosLanguage.ID,
                        characters,
                        name)
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }
}
