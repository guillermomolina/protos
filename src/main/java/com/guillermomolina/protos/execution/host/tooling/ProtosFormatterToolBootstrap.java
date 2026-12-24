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

import com.guillermomolina.protos.analysis.ProtosSourceLayoutView;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Exact bundled TOOL010 bootstrap without project package-resolution authority.
 *
 * <p>This class owns only host execution mechanics: it selects the configured formatter
 * distribution root through {@link ProtosBundledToolModuleResolver}, creates one fresh tool
 * Process, and invokes fixed bundled-formatter operations. It owns no indentation, spacing,
 * wrapping, comment, line-width, or other formatter policy.
 *
 * <p>No project root, user module resolver, package graph, user Filesystem, or user source
 * execution authority is supplied to the bootstrap.
 */
public final class ProtosFormatterToolBootstrap {

    private static final String TOOL_NAME = "formatter";
    private static final String EXPECTED_TOOL_ID = "TOOL010";
    private static final String SOURCE_LAYOUT_SLOT =
            "formatterSourceLayout";
    private static final String ORIGINAL_LAYOUT_SLOT =
            "formatterOriginalLayout";
    private static final String CANDIDATE_LAYOUT_SLOT =
            "formatterCandidateLayout";

    /** D242 bundled formatter SOURCE entry {@code Verify.protos}. */
    private static final String VERIFY_SOURCE = "Verify";

    /** D242 bundled formatter SOURCE entry {@code AcceptSourceLayout.protos}. */
    private static final String ACCEPT_SOURCE_LAYOUT_SOURCE = "AcceptSourceLayout";

    /** D242 bundled formatter SOURCE entry {@code FormatStructural.protos}. */
    private static final String FORMAT_STRUCTURAL_SOURCE = "FormatStructural";

    /** Bundled formatter SOURCE entry {@code PreservesSource.protos}. */
    private static final String PRESERVES_SOURCE_SOURCE = "PreservesSource";

    private ProtosFormatterToolBootstrap() {}

    public static void verifyAvailable(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver)
            throws IOException {
        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            verifyAvailable(
                    coreRoot,
                    formatterToolRoot,
                    standardLibraryResolver,
                    ignored -> {},
                    runtimeHost);
        }
    }

    static void verifyAvailable(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        ProtosExecutionOutcome outcome =
                execute(
                        coreRoot,
                        formatterToolRoot,
                        standardLibraryResolver,
                        VERIFY_SOURCE,
                        Map.of(),
                        processObserver,
                        runtimeHost);

        if (outcome.state()
                        != ProtosExecutionOutcome.State.COMPLETED
                || !(outcome.value()
                        instanceof ProtosStringValue toolId)
                || !EXPECTED_TOOL_ID.equals(toolId.value())) {
            throw new IOException(
                    "bundled TOOL010 formatter bootstrap identity mismatch");
        }
    }

    static void acceptSourceLayout(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            ProtosSourceLayoutView sourceLayout,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(sourceLayout, "sourceLayout");

        ProtosExecutionOutcome outcome =
                execute(
                        coreRoot,
                        formatterToolRoot,
                        standardLibraryResolver,
                        ACCEPT_SOURCE_LAYOUT_SOURCE,
                        Map.of(SOURCE_LAYOUT_SLOT, sourceLayout),
                        processObserver,
                        runtimeHost);

        if (outcome.state()
                != ProtosExecutionOutcome.State.COMPLETED) {
            throw new IOException(
                    "bundled TOOL010 source-layout operation did not complete"
                            + "; state="
                            + outcome.state()
                            + "; error="
                            + outcome.error()
                            + "; trace="
                            + outcome
                                    .failureDiagnosticTrace()
                                    .orElse(null));
        }
    }

    static String formatStructural(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            ProtosSourceLayoutView sourceLayout,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(sourceLayout, "sourceLayout");

        ProtosExecutionOutcome outcome =
                execute(
                        coreRoot,
                        formatterToolRoot,
                        standardLibraryResolver,
                        FORMAT_STRUCTURAL_SOURCE,
                        Map.of(SOURCE_LAYOUT_SLOT, sourceLayout),
                        processObserver,
                        runtimeHost);

        if (outcome.state()
                        != ProtosExecutionOutcome.State.COMPLETED
                || !(outcome.value()
                        instanceof ProtosStringValue formatted)) {
            throw new IOException(
                    "bundled TOOL010 structural formatter did not return String"
                            + "; state="
                            + outcome.state()
                            + "; value="
                            + outcome.value()
                            + "; error="
                            + outcome.error()
                            + "; trace="
                            + outcome
                                    .failureDiagnosticTrace()
                                    .orElse(null));
        }

        return formatted.value();
    }

    /**
     * Asks the bundled preservation policy whether {@code candidate} keeps every source fact of
     * {@code original}. A policy that cannot decide is a failure, never a negative answer.
     */
    static boolean preservesSource(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            ProtosSourceLayoutView original,
            ProtosSourceLayoutView candidate,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(candidate, "candidate");

        ProtosExecutionOutcome outcome =
                execute(
                        coreRoot,
                        formatterToolRoot,
                        standardLibraryResolver,
                        PRESERVES_SOURCE_SOURCE,
                        Map.of(
                                ORIGINAL_LAYOUT_SLOT, original,
                                CANDIDATE_LAYOUT_SLOT, candidate),
                        processObserver,
                        runtimeHost);

        if (outcome.state()
                        != ProtosExecutionOutcome.State.COMPLETED
                || !(outcome.value() instanceof Boolean preserved)) {
            throw new IOException(
                    "bundled TOOL010 preservation policy did not return Boolean"
                            + "; state="
                            + outcome.state()
                            + "; value="
                            + outcome.value()
                            + "; error="
                            + outcome.error()
                            + "; trace="
                            + outcome
                                    .failureDiagnosticTrace()
                                    .orElse(null));
        }

        return preserved;
    }

    private static ProtosExecutionOutcome execute(
            Path coreRoot,
            Path formatterToolRoot,
            ProtosModuleResolver standardLibraryResolver,
            String operationSource,
            Map<String, ProtosSourceLayoutView> layouts,
            Consumer<ProtosProcessRuntime> processObserver,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        Objects.requireNonNull(coreRoot, "coreRoot");
        Objects.requireNonNull(
                formatterToolRoot,
                "formatterToolRoot");
        Objects.requireNonNull(
                standardLibraryResolver,
                "standardLibraryResolver");
        Objects.requireNonNull(
                operationSource,
                "operationSource");
        Objects.requireNonNull(layouts, "layouts");
        Objects.requireNonNull(
                processObserver,
                "processObserver");
        Objects.requireNonNull(
                runtimeHost,
                "runtimeHost");

        ProtosBundledToolModuleResolver toolResolver =
                new ProtosBundledToolModuleResolver(
                        TOOL_NAME,
                        formatterToolRoot,
                        formatterToolRoot.resolveSibling("shared"),
                        standardLibraryResolver);

        ProtosPrelude toolPrelude =
                new ProtosCoreBootstrap().bootstrap(
                        coreRoot,
                        toolResolver);

        ProtosStandaloneProcessBootstrap.Result bootstrap =
                ProtosStandaloneProcessBootstrap.create(
                        toolPrelude,
                        List.of(),
                        emptyEnvironmentDomain(),
                        List.of(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);

        ProtosProcessRuntime process = bootstrap.process();

        try {
            // The hosted Process context executes the explicit SOURCE entry below.
                    runtimeHost.hostProcess(
                            process,
                            InputStream.nullInputStream(),
                            OutputStream.nullOutputStream(),
                            OutputStream.nullOutputStream());

            processObserver.accept(process);

            for (Map.Entry<String, ProtosSourceLayoutView> layout : layouts.entrySet()) {
                if (bootstrap.activation()
                        .context()
                        .hasLocalSlot(layout.getKey())) {
                    throw new IOException(
                            "TOOL010 source-layout bootstrap slot already exists");
                }

                bootstrap.activation()
                        .context()
                        .createLocalSlot(
                                layout.getKey(),
                                ProtosSourceLayoutToolBridge.project(
                                        layout.getValue(),
                                        toolPrelude));
            }

            // D242: the host selects the exact SOURCE entry identity; the entry imports the
            // published formatter MODULE through its own bundled-tool provenance.
            ProtosExecutionOutcome outcome =
                    ProtosCanonicalInitialModuleExecution.execute(
                            toolPrelude,
                            toolResolver,
                            toolResolver.entryModule(operationSource),
                            bootstrap.activation());

            return outcome;
        } catch (IOException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new IOException(
                    "bundled TOOL010 formatter operation failed",
                    failure);
        } finally {
            process.requestTerminationForRuntime();
        }
    }

    private static ProtosEnvironmentValue.NativeNameDomain
            emptyEnvironmentDomain() {
        return new ProtosEnvironmentValue.NativeNameDomain() {
            @Override
            public boolean sameCapturedName(
                    String left,
                    String right) {
                return left.equals(right);
            }

            @Override
            public boolean isQueryRepresentable(String name) {
                return !name.contains("=")
                        && name.indexOf('\0') < 0;
            }

            @Override
            public boolean matchesQuery(
                    String captured,
                    String query) {
                return captured.equals(query);
            }
        };
    }
}
