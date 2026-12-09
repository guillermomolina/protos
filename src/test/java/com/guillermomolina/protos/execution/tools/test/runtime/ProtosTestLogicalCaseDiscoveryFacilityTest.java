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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtosTestLogicalCaseDiscoveryFacilityTest {
    private static final Path CORE =
            Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY =
            Path.of("protos", "lib");
    private static final Path TOOL_ROOT =
            Path.of("protos", "tools", "test");
    private static final Path SHARED_ROOT =
            Path.of("protos", "tools", "shared");

    @Test
    void discoversDetachedInertProjectionWithoutInvokingBodies(
            @TempDir Path root)
            throws Exception {
        ProtosBundledToolModuleResolver resolver =
                new ProtosBundledToolModuleResolver(
                        "test",
                        TOOL_ROOT,
                        SHARED_ROOT,
                        new ProtosStandardLibraryModuleResolver(
                                STANDARD_LIBRARY));

        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                CORE,
                                resolver);

        var activation =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test");

        String suiteSource =
                """
                TestValue: import("std:test/test")

                tests: Array(
                    TestValue("first", () => {
                        Error().signal()
                    }),
                    TestValue("second", () => {
                        Error().signal()
                    })
                )
                """;

        Path suite =
                root.resolve("suite.protos");
        Files.writeString(
                suite,
                suiteSource,
                StandardCharsets.UTF_8);

        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseDiscoveryFacility.install(
                    activation,
                    runtimeHost,
                    CORE,
                    resolver,
                    List.of(
                            new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                    "test-corpus",
                                    root)));

            activation.context()
                    .createLocalSlot(
                            "sourceAssociation",
                            prelude.newFrozenArray(
                                    List.of(
                                            new ProtosStringValue(
                                                    "test-corpus"),
                                            new ProtosStringValue(
                                                    "suite.protos"))));

            activation.context()
                    .createLocalSlot(
                            "suiteSource",
                            new ProtosStringValue(
                                    suiteSource));

            ProtosExecutionOutcome outcome =
                    ProtosTestExecutionSupport.execute(
                            """
                            Discovery:
                                import("./Discovery.protos")
                            CasePlan:
                                import("./LogicalCasePlan.protos")

                            projection:
                                logicalCaseDiscovery(
                                    sourceAssociation,
                                    suiteSource
                                )

                            signature:
                                Discovery.projectionSignature(
                                    projection
                                )

                            plan:
                                Discovery.projectionPlan(
                                    projection
                                )

                            (signature.size() == 2) &&
                                (signature[0] == "first") &&
                                (signature[1] == "second") &&
                                (plan.size() == 2) &&
                                (
                                    CasePlan.sourceAssociation(
                                        plan[0]
                                    )[0] == "test-corpus"
                                ) &&
                                (
                                    CasePlan.sourceAssociation(
                                        plan[0]
                                    )[1] == "suite.protos"
                                ) &&
                                (
                                    CasePlan.selector(
                                        plan[0]
                                    ) == "first"
                                ) &&
                                (
                                    CasePlan.sourceAssociation(
                                        plan[1]
                                    )[0] == "test-corpus"
                                ) &&
                                (
                                    CasePlan.sourceAssociation(
                                        plan[1]
                                    )[1] == "suite.protos"
                                ) &&
                                (
                                    CasePlan.selector(
                                        plan[1]
                                    ) == "second"
                                )
                            """,
                            activation);

            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    outcome.state(),
                    () ->
                            "TOOL009 discovery facility outcome="
                                    + outcome.state()
                                    + ", error="
                                    + outcome.error());

            assertSame(
                    Boolean.TRUE,
                    outcome.value());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void hostErrorDuringDiscoveryFailsCallerWithSourceDiagnostic(
            @TempDir Path root)
            throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        // BUG021: stands in for a Native Image host Error (for example
        // MissingReflectionRegistrationError) raised while a suite declaration loads.
        ProtosModuleResolver failing =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier,
                            Optional<ProtosModuleKey> importingModule)
                            throws Exception {
                        if (exactSpecifier.equals("bug021:linkage")) {
                            throw new LinkageError("BUG021 simulated discovery failure");
                        }
                        return bundled.resolve(exactSpecifier, importingModule);
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key)
                            throws Exception {
                        return bundled.loadSource(key);
                    }
                };

        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosExecutionOutcome outcome =
                    discover(
                            runtimeHost,
                            root,
                            bundled,
                            failing,
                            diagnostics,
                            """
                            Broken: import("bug021:linkage")

                            tests: Array()
                            """);

            assertEquals(
                    ProtosExecutionOutcome.State.FAILED,
                    outcome.state());
            String report = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(
                    report.contains(
                            "Test tool discovery error: test-corpus:suite.protos: "
                                    + "java.lang.LinkageError: BUG021 simulated discovery failure"),
                    report);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            assertDiscoversTwoCases(runtimeHost, root, bundled);
        }
    }

    @Test
    void signalledDiscoveryFailureNamesSource(
            @TempDir Path root)
            throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosExecutionOutcome outcome =
                    discover(
                            runtimeHost,
                            root,
                            bundled,
                            bundled,
                            diagnostics,
                            """
                            notTests: Array()
                            """);

            assertEquals(
                    ProtosExecutionOutcome.State.FAILED,
                    outcome.state());
            String report = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(
                    report.contains(
                            "Test tool discovery error: test-corpus:suite.protos: "
                                    + "Error signalled while discovering Test declarations"),
                    report);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            assertDiscoversTwoCases(runtimeHost, root, bundled);
        }
    }

    /**
     * A suite whose bodies would fail if run, whose declaration promotes past long, and whose
     * declaration signals unless it sees no Process, Filesystem, print or Network authority.
     */
    private static final String PROMOTING_SUITE =
            """
            TestValue: import("std:test/test")

            missing: (body) => {
                failed: false
                Error.handle(
                    () => {
                        body()
                        null
                    },
                    (error) => {
                        failed = true
                        null
                    }
                )
                failed
            }
            authorityFree:
                missing(() => { process }) &&
                missing(() => { filesystem }) &&
                missing(() => { print }) &&
                missing(() => { network })
            if(authorityFree == false) { Error().signal() }

            big: 9223372036854775807 + 1
            if(big <= 9223372036854775807) { Error().signal() }

            tests: Array(
                TestValue("first", () => {
                    Error().signal()
                }),
                TestValue("second", () => {
                    Error().signal()
                })
            )
            """;

    /** Discovers through the installed Closure and checks the exact inert plan. */
    private static String planCheck(String sourcePath, String... selectors) {
        StringBuilder check =
                new StringBuilder(
                        """
                        Discovery: import("./Discovery.protos")
                        CasePlan: import("./LogicalCasePlan.protos")
                        projection: logicalCaseDiscovery(sourceAssociation, suiteSource)
                        signature: Discovery.projectionSignature(projection)
                        plan: Discovery.projectionPlan(projection)
                        """);
        check.append("(signature.size() == ").append(selectors.length).append(")");
        check.append(" && (plan.size() == ").append(selectors.length).append(")");
        for (int index = 0; index < selectors.length; index++) {
            check.append(" && (signature[").append(index).append("] == \"")
                    .append(selectors[index]).append("\")");
            check.append(" && (CasePlan.selector(plan[").append(index).append("]) == \"")
                    .append(selectors[index]).append("\")");
            check.append(" && (CasePlan.sourceAssociation(plan[").append(index)
                    .append("])[0] == \"test-corpus\")");
            check.append(" && (CasePlan.sourceAssociation(plan[").append(index)
                    .append("])[1] == \"").append(sourcePath).append("\")");
        }
        return check.append("\n").toString();
    }

    /**
     * What the real resolver observed while loading: the effectively entered Context, its Engine
     * captured while the Context was open, its numeric factory, its process permission and the
     * exact source the delegate returned.
     */
    private record Observation(
            ProtosModuleKey key,
            ProtosPolyglotExecutionContext host,
            org.graalvm.polyglot.Engine engine,
            ProtosPrelude numericFactory,
            boolean createProcessAllowed,
            ProtosModuleSource source) {}

    private static final List<String> HELPERS = List.of("Discovery", "Declaration", "LogicalCasePlan");

    /** Delegates to the real resolver and records the Context entered while each source loads. */
    private static ProtosModuleResolver observing(
            ProtosModuleResolver delegate, List<Observation> observations) {
        ProtosModuleKey discoveryHelper =
                ProtosBundledToolModuleResolver.toolSourceKey("test", "Discovery");
        return new ProtosModuleResolver() {
            @Override
            public ProtosModuleKey resolve(
                    String exactSpecifier, Optional<ProtosModuleKey> importingModule)
                    throws Exception {
                return delegate.resolve(exactSpecifier, importingModule);
            }

            @Override
            public ProtosModuleSource loadSource(ProtosModuleKey key) throws Exception {
                ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
                ProtosPolyglotExecutionContext host =
                        entered == null ? null : entered.hostExecutionContextOrNullForRuntime();
                ProtosModuleSource source = delegate.loadSource(key);
                observations.add(
                        new Observation(
                                key,
                                host,
                                host == null ? null : host.engineForTesting(),
                                entered != null && key.equals(discoveryHelper)
                                        ? entered.numericFactoryPreludeForRuntime()
                                        : null,
                                entered != null && entered.env().isCreateProcessAllowed(),
                                source));
                return source;
            }
        };
    }

    private static Observation observation(List<Observation> observations, String helper) {
        ProtosModuleKey key = ProtosBundledToolModuleResolver.toolSourceKey("test", helper);
        List<Observation> matching =
                observations.stream().filter(o -> o.key().equals(key)).toList();
        assertEquals(1, matching.size(), helper + " loads exactly once per discovered source");
        return matching.get(0);
    }

    /**
     * The existing language-owned entry for the exact observed helper source. A missing entry
     * fails: the compile function is never allowed to run.
     */
    private static com.oracle.truffle.api.CallTarget existingTarget(
            ProtosPolyglotRuntimeHost runtimeHost, ProtosModuleSource source) {
        try (ProtosPolyglotExecutionContext probe = runtimeHost.openDiscoveryContext()) {
            return probe.callEntered(
                    () -> {
                        ProtosLanguageContext current = ProtosLanguageContext.current();
                        return current.languageForTesting()
                                .cachedImportSourceTarget(
                                        current.materializeModuleSource(source),
                                        missing -> {
                                            throw new AssertionError(
                                                    "no shared executable for " + missing.getName());
                                        });
                    });
        }
    }

    private static void assertAuthorityFreePrivateContexts(
            ProtosPolyglotRuntimeHost runtimeHost, List<Observation> observations) {
        for (Observation observation : observations) {
            assertNotNull(observation.host(), "loaded outside a hosted Context: " + observation.key());
            assertSame(runtimeHost.engineForTesting(), observation.engine(),
                    "implicit Engine while loading " + observation.key());
            assertTrue(observation.host().isClosedForTesting(),
                    "private Context left open: " + observation.key());
            assertFalse(observation.createProcessAllowed(), "discovery Context may create processes");
        }
    }

    @Test
    void consecutiveDiscoveriesShareTheHostEngineInIndependentPrivateContexts(
            @TempDir Path root)
            throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        List<Observation> observations = new java.util.concurrent.CopyOnWriteArrayList<>();
        ProtosModuleResolver observed = observing(bundled, observations);
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosPrelude firstCaller = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
            ProtosExecutionOutcome first =
                    discoverIn(runtimeHost, firstCaller, root, observed, new ByteArrayOutputStream(),
                            PROMOTING_SUITE, planCheck("suite.protos", "first", "second"));
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, first.state(),
                    () -> "first discovery error=" + first.error());
            assertSame(Boolean.TRUE, first.value());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            List<Observation> firstObservations = List.copyOf(observations);
            observations.clear();

            java.util.Map<String, com.oracle.truffle.api.CallTarget> firstTargets =
                    new java.util.HashMap<>();
            for (String helper : HELPERS) {
                firstTargets.put(
                        helper,
                        existingTarget(runtimeHost, observation(firstObservations, helper).source()));
            }
            int afterFirst = importTargetCount(runtimeHost);

            ProtosPrelude secondCaller = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
            ProtosExecutionOutcome second =
                    discoverIn(runtimeHost, secondCaller, root, observed, new ByteArrayOutputStream(),
                            PROMOTING_SUITE.replace("\"second\"", "\"third\""),
                            planCheck("suite.protos", "first", "third"));
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, second.state(),
                    () -> "second discovery error=" + second.error());
            assertSame(Boolean.TRUE, second.value());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            List<Observation> secondObservations = List.copyOf(observations);

            // Primary evidence: the second source's helpers resolve to the very same executables.
            for (String helper : HELPERS) {
                assertSame(firstTargets.get(helper),
                        existingTarget(runtimeHost, observation(secondObservations, helper).source()),
                        helper + " was not physically reused");
            }
            // Complementary: only the changed suite may add an entry.
            assertTrue(importTargetCount(runtimeHost) <= afterFirst + 1,
                    "second discovery recompiled shared executables");

            assertAuthorityFreePrivateContexts(runtimeHost, firstObservations);
            assertAuthorityFreePrivateContexts(runtimeHost, secondObservations);
            Observation firstHelper = observation(firstObservations, "Discovery");
            Observation secondHelper = observation(secondObservations, "Discovery");
            assertNotSame(firstHelper.host(), secondHelper.host());
            // Each discovery binds its own fresh Prelude as the helper Context's numeric factory.
            assertNotNull(firstHelper.numericFactory());
            assertNotNull(secondHelper.numericFactory());
            assertNotSame(firstHelper.numericFactory(), secondHelper.numericFactory());
            for (ProtosPrelude caller : List.of(firstCaller, secondCaller)) {
                assertNotSame(caller, firstHelper.numericFactory());
                assertNotSame(caller, secondHelper.numericFactory());
            }
            assertEquals(0, runtimeHost.processFilesystemCountForTesting());
        }
    }

    @Test
    void mutableImportedModuleStateDoesNotCrossDiscoveredSources(@TempDir Path root)
            throws Exception {
        Files.writeString(
                root.resolve("state.protos"),
                """
                counter: 0

                next: () => {
                    counter = counter + 1
                    counter
                }
                """,
                StandardCharsets.UTF_8);
        String suite =
                """
                TestValue: import("std:test/test")
                State: import("./state.protos")

                if(State.next() != 1) { Error().signal() }
                if(State.next() != 2) { Error().signal() }

                tests: Array(
                    TestValue("NAME", () => {
                        Error().signal()
                    })
                )
                """;
        String firstSuite = suite.replace("NAME", "firstCase");
        String secondSuite = suite.replace("NAME", "secondCase");
        Files.writeString(root.resolve("first.protos"), firstSuite, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("second.protos"), secondSuite, StandardCharsets.UTF_8);

        ProtosModuleResolver bundled = bundledResolver();
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
            var activation = ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test");
            ProtosTestLogicalCaseDiscoveryFacility.install(
                    activation,
                    runtimeHost,
                    CORE,
                    bundled,
                    List.of(new ProtosTestToolFileSelectionFacility.CorpusSourceRoot("test-corpus", root)),
                    new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
            activation.context().createLocalSlot(
                    "firstAssociation",
                    prelude.newFrozenArray(List.of(
                            new ProtosStringValue("test-corpus"), new ProtosStringValue("first.protos"))));
            activation.context().createLocalSlot(
                    "secondAssociation",
                    prelude.newFrozenArray(List.of(
                            new ProtosStringValue("test-corpus"), new ProtosStringValue("second.protos"))));
            activation.context().createLocalSlot("firstSource", new ProtosStringValue(firstSuite));
            activation.context().createLocalSlot("secondSource", new ProtosStringValue(secondSuite));

            ProtosExecutionOutcome outcome =
                    ProtosTestExecutionSupport.execute(
                            """
                            Discovery: import("./Discovery.protos")
                            CasePlan: import("./LogicalCasePlan.protos")
                            first: Discovery.projectionPlan(logicalCaseDiscovery(firstAssociation, firstSource))
                            second: Discovery.projectionPlan(logicalCaseDiscovery(secondAssociation, secondSource))
                            (first.size() == 1) && (second.size() == 1) &&
                                (CasePlan.selector(first[0]) == "firstCase") &&
                                (CasePlan.selector(second[0]) == "secondCase") &&
                                (CasePlan.sourceAssociation(first[0])[1] == "first.protos") &&
                                (CasePlan.sourceAssociation(second[0])[1] == "second.protos")
                            """,
                            activation);
            // The second declaration signals unless its own State module starts at counter 0, and
            // any executed Case body would signal: COMPLETED proves both independences.
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state(),
                    () -> "error=" + outcome.error());
            assertSame(Boolean.TRUE, outcome.value());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void discoveryPreservesTheEnteredCallerContext(@TempDir Path root) throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        List<Observation> observations = new java.util.concurrent.CopyOnWriteArrayList<>();
        ProtosModuleResolver observed = observing(bundled, observations);
        Files.writeString(root.resolve("suite.protos"), PROMOTING_SUITE, StandardCharsets.UTF_8);
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotExecutionContext caller = runtimeHost.openDiscoveryContext()) {
            caller.callEntered(
                    () -> {
                        ProtosPrelude prelude;
                        try {
                            prelude = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
                        } catch (java.io.IOException failure) {
                            throw new java.io.UncheckedIOException(failure);
                        }
                        ProtosLanguageContext before = ProtosLanguageContext.current();
                        assertSame(prelude, before.numericFactoryPreludeForRuntime());
                        var activation = ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test");
                        ProtosTestLogicalCaseDiscoveryFacility.install(
                                activation,
                                runtimeHost,
                                CORE,
                                observed,
                                List.of(new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "test-corpus", root)),
                                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
                        activation.context().createLocalSlot(
                                "sourceAssociation",
                                prelude.newFrozenArray(List.of(
                                        new ProtosStringValue("test-corpus"),
                                        new ProtosStringValue("suite.protos"))));
                        activation.context().createLocalSlot(
                                "suiteSource", new ProtosStringValue(PROMOTING_SUITE));

                        ProtosExecutionOutcome discovered =
                                ProtosRootTaskExecution.execute(
                                        before.parsePublic(callerSource(
                                                planCheck("suite.protos", "first", "second"))),
                                        activation);
                        assertEquals(ProtosExecutionOutcome.State.COMPLETED, discovered.state(),
                                () -> "error=" + discovered.error());
                        assertSame(Boolean.TRUE, discovered.value());

                        assertSame(before, ProtosLanguageContext.current());
                        assertSame(prelude, before.numericFactoryPreludeForRuntime());
                        assertEquals(1, runtimeHost.activeContextCountForTesting(),
                                "only the caller Context stays open");
                        assertFalse(observations.isEmpty());
                        for (Observation observation : observations) {
                            assertNotSame(caller, observation.host());
                        }
                        assertAuthorityFreePrivateContexts(runtimeHost, observations);

                        ProtosExecutionOutcome promoted =
                                ProtosRootTaskExecution.execute(
                                        before.parsePublic(callerSource("9223372036854775807 + 1\n")),
                                        prelude.newModuleActivation());
                        assertEquals(ProtosExecutionOutcome.State.COMPLETED, promoted.state());
                        assertEquals("9223372036854775808",
                                com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                                        .integerDecimalText(promoted.value()));
                        return null;
                    });
        }
    }

    private static com.oracle.truffle.api.source.Source callerSource(String characters) {
        return com.oracle.truffle.api.source.Source.newBuilder(
                        ProtosLanguage.ID, characters, "discovery-caller.protos")
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    @Test
    void helperImportFailureReleasesContextsAndKeepsTheHostUsable(
            @TempDir Path root)
            throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        ProtosModuleKey helper = ProtosBundledToolModuleResolver.toolSourceKey("test", "Discovery");
        ProtosModuleResolver failing =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String exactSpecifier, Optional<ProtosModuleKey> importingModule)
                            throws Exception {
                        return bundled.resolve(exactSpecifier, importingModule);
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key) throws Exception {
                        if (key.equals(helper)) {
                            throw new java.io.IOException("simulated helper load failure");
                        }
                        return bundled.loadSource(key);
                    }
                };
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosExecutionOutcome outcome =
                    discover(runtimeHost, root, bundled, failing, diagnostics, PROMOTING_SUITE);
            assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
            String report = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(report.contains(
                            "Test tool discovery error: test-corpus:suite.protos: "
                                    + "Error signalled while discovering Test declarations"),
                    report);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            assertDiscoversTwoCases(runtimeHost, root, bundled);
        }
    }

    @Test
    void projectionFailureReleasesContextsAndKeepsTheHostUsable(
            @TempDir Path root)
            throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            // A valid declaration whose duplicate selectors fail only the projection's signature.
            ProtosExecutionOutcome outcome =
                    discover(runtimeHost, root, bundled, bundled, diagnostics,
                            """
                            TestValue: import("std:test/test")

                            tests: Array(
                                TestValue("duplicate", () => { true }),
                                TestValue("duplicate", () => { true })
                            )
                            """);
            assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
            String report = diagnostics.toString(StandardCharsets.UTF_8);
            assertTrue(report.contains(
                            "Test tool discovery error: test-corpus:suite.protos: "
                                    + "Error signalled while discovering Test declarations"),
                    report);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            assertDiscoversTwoCases(runtimeHost, root, bundled);
        }
    }

    @Test
    void closedRuntimeHostRejectsDiscovery(@TempDir Path root) throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open();
        runtimeHost.close();
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        ProtosExecutionOutcome outcome =
                discover(runtimeHost, root, bundled, bundled, diagnostics, PROMOTING_SUITE);
        assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
        assertTrue(diagnostics.toString(StandardCharsets.UTF_8)
                .contains("Polyglot runtime host is closed"));
        assertEquals(0, runtimeHost.activeContextCountForTesting());
    }

    @Test
    void installationRequiresARuntimeHost() throws Exception {
        ProtosModuleResolver bundled = bundledResolver();
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
        var activation = ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test");
        assertThrows(NullPointerException.class,
                () -> ProtosTestLogicalCaseDiscoveryFacility.install(
                        activation, null, CORE, bundled, List.of()));
        assertFalse(activation.context().hasLocalSlot(
                ProtosTestLogicalCaseDiscoveryFacility.BOOTSTRAP_SLOT));
    }

    private static int importTargetCount(ProtosPolyglotRuntimeHost runtimeHost) {
        try (ProtosPolyglotExecutionContext probe = runtimeHost.openDiscoveryContext()) {
            return probe.callEntered(
                    () -> ProtosLanguageContext.current()
                            .languageForTesting()
                            .importSourceTargetCountForTesting());
        }
    }

    /** A later discovery on the same host yields exactly the two expected Cases in order. */
    private static void assertDiscoversTwoCases(
            ProtosPolyglotRuntimeHost runtimeHost, Path root, ProtosModuleResolver bundled)
            throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE, bundled);
        ProtosExecutionOutcome recovered =
                discoverIn(runtimeHost, prelude, root, bundled, new ByteArrayOutputStream(),
                        PROMOTING_SUITE, planCheck("suite.protos", "first", "second"));
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, recovered.state(),
                () -> "discovery after failure error=" + recovered.error());
        assertSame(Boolean.TRUE, recovered.value());
        assertEquals(0, runtimeHost.activeContextCountForTesting());
    }

    private static ProtosModuleResolver bundledResolver() {
        return new ProtosBundledToolModuleResolver(
                "test",
                TOOL_ROOT,
                SHARED_ROOT,
                new ProtosStandardLibraryModuleResolver(
                        STANDARD_LIBRARY));
    }

    private static ProtosExecutionOutcome discover(
            ProtosPolyglotRuntimeHost runtimeHost,
            Path root,
            ProtosModuleResolver toolResolver,
            ProtosModuleResolver discoveryFallback,
            ByteArrayOutputStream diagnostics,
            String suiteSource)
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                CORE,
                                toolResolver);
        return discoverIn(
                runtimeHost,
                prelude,
                root,
                discoveryFallback,
                diagnostics,
                suiteSource,
                """
                logicalCaseDiscovery(
                    sourceAssociation,
                    suiteSource
                )
                """);
    }

    private static ProtosExecutionOutcome discoverIn(
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosPrelude prelude,
            Path root,
            ProtosModuleResolver discoveryFallback,
            ByteArrayOutputStream diagnostics,
            String suiteSource,
            String callerProgram)
            throws Exception {
        var activation =
                com.guillermomolina.protos.execution.ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test");

        Files.writeString(
                root.resolve("suite.protos"),
                suiteSource,
                StandardCharsets.UTF_8);

        ProtosTestLogicalCaseDiscoveryFacility.install(
                activation,
                runtimeHost,
                CORE,
                discoveryFallback,
                List.of(
                        new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                "test-corpus",
                                root)),
                new PrintStream(diagnostics, true, StandardCharsets.UTF_8));

        activation.context()
                .createLocalSlot(
                        "sourceAssociation",
                        prelude.newFrozenArray(
                                List.of(
                                        new ProtosStringValue(
                                                "test-corpus"),
                                        new ProtosStringValue(
                                                "suite.protos"))));
        activation.context()
                .createLocalSlot(
                        "suiteSource",
                        new ProtosStringValue(
                                suiteSource));

        return ProtosTestExecutionSupport.execute(callerProgram, activation);
    }
}
