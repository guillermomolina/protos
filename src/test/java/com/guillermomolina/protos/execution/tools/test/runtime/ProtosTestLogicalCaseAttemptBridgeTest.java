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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtosTestLogicalCaseAttemptBridgeTest {
    private static final Path CORE =
            Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY =
            Path.of("protos", "lib");
    private static final Path TOOL_ROOT =
            Path.of("protos", "tools", "test");
    private static final Path SHARED_ROOT =
            Path.of("protos", "tools", "shared");
    private static final Path PACKAGE_TOOL_ROOT =
            Path.of("protos", "tools", "package");
    private static final Path RESOLUTION_INPUT_LOCK_CORPUS =
            Path.of(
                    "protos",
                    "tests",
                    "package-tool",
                    "resolution-input-lock");

    @Test
    void executesExactlySelectedCaseAfterExactRematerialization(
            @TempDir Path root) throws Exception {
        Path suite = root.resolve("suite.protos");

        String source =
                """
                TestValue: import("std:test/test")
                Assertions: import("std:test/assertions")

                Assertions.signals(Error, () => { process })
                Assertions.signals(Error, () => { filesystem })
                Assertions.signals(Error, () => { network })
                Assertions.signals(Error, () => { resources })

                authorityFree: true

                tests: Array(
                    TestValue("first", () => {
                        Error().signal()
                    }),
                    TestValue("second", () => {
                        Assertions.require(authorityFree)
                        22
                    })
                )
                """;

        Files.writeString(
                suite,
                source,
                StandardCharsets.UTF_8);

        ProtosBundledToolModuleResolver fallback =
                fallbackResolver();

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallback,
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result result =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suite,
                                    List.of("first", "second"),
                                    "second"));

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.CASE_EXECUTION,
                    result.phase());
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    result.outcome().state());

            Long value =
                    (Long) result.outcome().value();

            assertEquals(String.valueOf("22"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(value));

            assertEquals(0, result.stdout().length);
            assertEquals(0, result.stderr().length);

            assertEquals(
                    0,
                    runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void classifiesSignatureMismatchAsRematerializationErrorWithoutRunningCase(
            @TempDir Path root) throws Exception {
        Path suite = root.resolve("suite.protos");

        String source =
                """
                TestValue: import("std:test/test")

                tests: Array(
                    TestValue("second", () => {
                        Error().signal()
                    }),
                    TestValue("first", () => {
                        Error().signal()
                    })
                )
                """;

        Files.writeString(
                suite,
                source,
                StandardCharsets.UTF_8);

        ProtosBundledToolModuleResolver fallback =
                fallbackResolver();

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallback,
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result result =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suite,
                                    List.of("first", "second"),
                                    "second"));

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.REMATERIALIZATION_ERROR,
                    result.phase());
            assertEquals(
                    ProtosExecutionOutcome.State.FAILED,
                    result.outcome().state());

            assertEquals(
                    0,
                    runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void classifiesUnknownSelectorAsRematerializationError(
            @TempDir Path root) throws Exception {
        Path suite = root.resolve("suite.protos");

        String source =
                """
                TestValue: import("std:test/test")

                tests: Array(
                    TestValue("first", () => {
                        Error().signal()
                    })
                )
                """;

        Files.writeString(
                suite,
                source,
                StandardCharsets.UTF_8);

        ProtosBundledToolModuleResolver fallback =
                fallbackResolver();

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallback,
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result result =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suite,
                                    List.of("first"),
                                    "missing"));

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.REMATERIALIZATION_ERROR,
                    result.phase());
            assertEquals(
                    ProtosExecutionOutcome.State.FAILED,
                    result.outcome().state());

            assertEquals(
                    0,
                    runtimeHost.activeContextCountForTesting());
        }
    }

    // An inline minimal suite with no self: imports, isolating whether
    // projectTreeFilesystem is visible to a selected Test's call() when
    // project-tree provisioning is active, independent of any real fixture's
    // own module dependencies.
    @Test
    void minimalInlineSuiteSeesProjectTreeFilesystem(
            @TempDir Path root) throws Exception {
        Path casesRoot =
                RESOLUTION_INPUT_LOCK_CORPUS.resolve("cases");
        Path authorityRoot = casesRoot.resolve("fresh");

        try (ProtosNioReadOnlyTreeFilesystemBackend probe =
                new ProtosNioReadOnlyTreeFilesystemBackend(authorityRoot)) {
            assumeTrue(
                    probe.secureConfinementAvailable(),
                    "host provider has no SecureDirectoryStream");
        }

        Path fixture =
                root.resolve("inline.protos");

        String source =
                """
                Assertions: import("std:test/assertions")
                Test: import("std:test/test")

                tests: [
                    Test("fresh", () => {
                        Assertions.require(projectTreeFilesystem !== null)
                    })
                ]
                tests.freeze()
                """;

        Files.writeString(
                fixture,
                source,
                StandardCharsets.UTF_8);

        ProtosModuleResolver fallback = packageFallbackResolver();

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallback,
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result result =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    fixture,
                                    List.of("fresh"),
                                    "fresh",
                                    casesRoot,
                                    "fresh"));

            String diagnostic =
                    "phase="
                            + result.phase()
                            + " state="
                            + result.outcome().state()
                            + " stdout="
                            + new String(
                                    result.stdout(),
                                    StandardCharsets.UTF_8)
                            + " stderr="
                            + new String(
                                    result.stderr(),
                                    StandardCharsets.UTF_8)
                            + " errorSlots="
                            + (result.outcome().error() == null
                                    ? "null"
                                    : result.outcome()
                                            .error()
                                            .localSlotsSnapshot())
                            + "; trace="
                            + result.outcome().failureDiagnosticTrace();

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.CASE_EXECUTION,
                    result.phase(),
                    diagnostic);
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    result.outcome().state(),
                    diagnostic);
        }
    }

    // TOOL009 Package Non-TOML Publication 2: proves the merged project-tree
    // adapter end to end against the real "fresh" project-tree authority and
    // the real (now suite-native) fresh.protos fixture, in one fresh Process.
    @Test
    void projectTreeAuthorityIsVisibleToSelectedTestInSameProcess()
            throws Exception {
        Path casesRoot =
                RESOLUTION_INPUT_LOCK_CORPUS.resolve("cases");
        Path authorityRoot = casesRoot.resolve("fresh");

        try (ProtosNioReadOnlyTreeFilesystemBackend probe =
                new ProtosNioReadOnlyTreeFilesystemBackend(authorityRoot)) {
            assumeTrue(
                    probe.secureConfinementAvailable(),
                    "host provider has no SecureDirectoryStream");
        }

        Path fixture =
                RESOLUTION_INPUT_LOCK_CORPUS
                        .resolve("fixtures")
                        .resolve("fresh.protos");

        String source =
                Files.readString(
                        fixture,
                        StandardCharsets.UTF_8);

        ProtosModuleResolver fallback = packageFallbackResolver();

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallback,
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result result =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    fixture,
                                    List.of("fresh"),
                                    "fresh",
                                    casesRoot,
                                    "fresh"));

            String diagnostic =
                    "phase="
                            + result.phase()
                            + " state="
                            + result.outcome().state()
                            + " stdout="
                            + new String(
                                    result.stdout(),
                                    StandardCharsets.UTF_8)
                            + " stderr="
                            + new String(
                                    result.stderr(),
                                    StandardCharsets.UTF_8)
                            + " errorSlots="
                            + (result.outcome().error() == null
                                    ? "null"
                                    : result.outcome()
                                            .error()
                                            .localSlotsSnapshot())
                            + "; trace="
                            + result.outcome().failureDiagnosticTrace();

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.CASE_EXECUTION,
                    result.phase(),
                    diagnostic);
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED,
                    result.outcome().state(),
                    diagnostic);
        }
    }

    /**
     * PERF018: one bridge bootstraps Core once and serves every Case attempt from that Prelude,
     * while each attempt still gets a fresh Process/Context with its own module resolver. Two
     * suites share the same entry and local-import file names but different contents, so any
     * cross-Case resolver or module-cache sharing would surface as a wrong value.
     */
    @Test
    void reusesOneCorePreludeWhileEachCaseKeepsItsOwnLocalModuleResolver(
            @TempDir Path root) throws Exception {
        Path suiteA = writeSuiteWithHelper(root.resolve("a"), 11);
        Path suiteB = writeSuiteWithHelper(root.resolve("b"), 22);

        try (ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(
                            CORE,
                            fallbackResolver(),
                            runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result first =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suiteA, List.of("only"), "only"));
            ProtosTestLogicalCaseAttemptBridge.Result second =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suiteB, List.of("only"), "only"));
            ProtosTestLogicalCaseAttemptBridge.Result firstAgain =
                    bridge.execute(
                            new ProtosTestLogicalCaseAttemptBridge.Request(
                                    suiteA, List.of("only"), "only"));

            assertEquals(String.valueOf("11"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(first.outcome().value()));
            assertEquals(String.valueOf("22"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(second.outcome().value()));
            assertEquals(String.valueOf("11"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(firstAgain.outcome().value()));

            assertSame(first.sourcePrelude(), second.sourcePrelude());
            assertSame(first.sourcePrelude(), firstAgain.sourcePrelude());
            assertEquals(
                    0,
                    runtimeHost.activeContextCountForTesting());
        }
    }

    // External project route: prepared package resolver, exact SOURCE entry and the Case
    // environment, through the same bridge attempt as repository Cases.
    private static final Path WORKSPACE_CASE =
            Path.of("protos", "tests", "package-tool", "execution-plan", "cases", "workspace");
    private static final String PROJECT_SOURCE = "tests/CaseTest.protos";
    private static final String PROJECT_CASES =
            """
            TestValue: import("std:test/test")

            report: (environment, text) => {
                TextWriter(environment.stdout, Encoding.UTF8).writeLine(text).value()
            }

            tests: Array(
                TestValue("second", (environment) => {
                    report(environment, "BODY-second")
                }),
                TestValue("first", (environment) => {
                    report(environment, "BODY-first")
                }),
                TestValue("fixture", (environment) => {
                    Files: import("std:io/files")
                    report(
                        environment,
                        Files.readAllText(
                            environment.filesystem,
                            Path.relative().child("data.txt"),
                            Encoding.UTF8
                        ).value()
                    )
                })
            )
            tests.freeze()
            """;

    private static ProtosPackageRunDriver.Prepared prepareProject(Path project) throws Exception {
        try (var paths = Files.walk(WORKSPACE_CASE)) {
            for (Path current : paths.toList()) {
                Path destination = project.resolve(WORKSPACE_CASE.relativize(current).toString());
                if (Files.isDirectory(current)) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(current, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        Files.createDirectories(project.resolve("Main"));
        Files.writeString(project.resolve("Main/module.protos"), "this.name: \"main\"\n");
        Files.createDirectories(project.resolve("libs/a/internal/Thing"));
        Files.writeString(
                project.resolve("libs/a/internal/Thing/module.protos"), "this.value: 42\n");
        Files.createDirectories(project.resolve("tests/fixtures"));
        Files.writeString(project.resolve("tests/fixtures/data.txt"), "inside");
        Files.writeString(project.resolve(PROJECT_SOURCE), PROJECT_CASES);
        return ProtosPackageRunDriver.prepare(
                CORE,
                PACKAGE_TOOL_ROOT,
                project,
                new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY),
                fallbackResolver(),
                identity -> {
                    throw new java.io.IOException("workspace-only project has no external package");
                });
    }

    private static ProtosTestLogicalCaseAttemptBridge.Request projectRequest(
            Path project,
            ProtosPackageRunDriver.Prepared prepared,
            List<String> signature,
            String selector,
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture)
            throws Exception {
        return projectRequest(
                project, prepared, PROJECT_SOURCE, signature, selector, fixture, false, false);
    }

    private static ProtosTestLogicalCaseAttemptBridge.Request projectRequest(
            Path project,
            ProtosPackageRunDriver.Prepared prepared,
            String source,
            List<String> signature,
            String selector,
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture,
            boolean network,
            boolean resolver)
            throws Exception {
        return ProtosTestLogicalCaseAttemptBridge.Request.project(
                project.resolve(source),
                signature,
                selector,
                prepared.entrySource(source),
                fixture,
                false,
                network,
                resolver);
    }

    // Network and Resolver Case grants: real loopback TCP on an automatically allocated port and
    // resolution of the host-controlled local name; no public network is used.
    private static final String NETWORK_SOURCE = "tests/NetworkCaseTest.protos";
    private static final List<String> NETWORK_SIGNATURE =
            List.of("grants", "exchange", "lookup", "fails", "abandon");
    private static final String NETWORK_CASES =
            """
            TestValue: import("std:test/test")
            IpAddress: import("std:network/ip_addresses").IpAddress
            IpEndpoint: import("std:network/ip_endpoints").IpEndpoint

            loopback: IpAddress(4, 2130706433)
            declared: context.hasSlot("network") || context.hasSlot("resolver") ||
                context.hasSlot("caseNetwork") || context.hasSlot("caseResolver")

            report: (environment, text) => {
                TextWriter(environment.stdout, Encoding.UTF8).writeLine(text).value()
            }

            flag: (value) => {
                answer: "0"
                if(value) { answer = "1" }
                answer
            }

            listen: (network) => {
                network.listenTcp(ipVersion: 4, address: loopback, port: null).value()
            }

            exchange: (network) => {
                listener: listen(network)
                accepting: listener.accept()
                connection: network.connectTcp(IpEndpoint(loopback, listener.localPort())).value()
                peer: accepting.value()
                connection.write(Encoding.Latin1.encode("p")).value()
                received: peer.read(1).value()
                peer.close().value()
                connection.close().value()
                listener.close().value()
                Encoding.Latin1.decode(received)
            }

            tests: Array(
                TestValue("grants", (environment) => {
                    report(environment, "grants " +
                        flag(environment.hasSlot("network")) +
                        flag(environment.hasSlot("resolver")) +
                        flag(declared))
                }),
                TestValue("exchange", (environment) => {
                    report(environment, "exchange " + exchange(environment.network))
                }),
                TestValue("lookup", (environment) => {
                    addresses: environment.resolver.lookupAddresses("localhost").value()
                    report(environment, "lookup " + flag(addresses.size() >= 1))
                }),
                TestValue("fails", (environment) => {
                    listener: listen(environment.network)
                    listener.accept()
                    environment.resolver.lookupAddresses("localhost").value()
                    Error().signal()
                }),
                TestValue("abandon", (environment) => {
                    listener: listen(environment.network)
                    listener.accept()
                    pending: environment.network.connectTcp(
                        IpEndpoint(loopback, listener.localPort()))
                    pending.cancel()
                    environment.resolver.lookupAddresses("localhost").cancel()
                    report(environment, "abandoned")
                })
            )
            tests.freeze()
            """;

    private static ProtosTestLogicalCaseAttemptBridge.Result networkCase(
            ProtosTestLogicalCaseAttemptBridge bridge,
            Path project,
            ProtosPackageRunDriver.Prepared prepared,
            String selector,
            boolean network,
            boolean resolver)
            throws Exception {
        return bridge.execute(
                projectRequest(
                        project, prepared, NETWORK_SOURCE, NETWORK_SIGNATURE, selector, null,
                        network, resolver));
    }

    private static String stdout(ProtosTestLogicalCaseAttemptBridge.Result result) {
        return new String(result.stdout(), StandardCharsets.UTF_8);
    }

    @Test
    void networkAndResolverGrantsAreProvisionedIndependentlyPerCase(@TempDir Path root)
            throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            Files.writeString(project.resolve(NETWORK_SOURCE), NETWORK_CASES);
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);

            // No grants: neither slot exists and the host provisions nothing.
            assertEquals(
                    "grants 000\n",
                    stdout(networkCase(bridge, project, prepared, "grants", false, false)));
            assertFalse(runtimeHost.networkProvisionedForTesting());
            assertEquals(0, runtimeHost.provisionedResolverCountForTesting());

            // Resolver only never initializes the networking plane.
            assertEquals(
                    "grants 010\n",
                    stdout(networkCase(bridge, project, prepared, "grants", false, true)));
            assertEquals(
                    "lookup 1\n",
                    stdout(networkCase(bridge, project, prepared, "lookup", false, true)));
            assertFalse(runtimeHost.networkProvisionedForTesting());

            // Network only: an authentic capability performs a real loopback exchange.
            assertEquals(
                    "grants 100\n",
                    stdout(networkCase(bridge, project, prepared, "grants", true, false)));
            assertNull(runtimeHost.networkPollerForTesting(), "an unused grant starts no poller");
            assertEquals(
                    "exchange p\n",
                    stdout(networkCase(bridge, project, prepared, "exchange", true, false)));
            assertNotNull(runtimeHost.networkPollerForTesting());

            // Both, independently published; the declaration never observes either.
            assertEquals(
                    "grants 110\n",
                    stdout(networkCase(bridge, project, prepared, "grants", true, true)));

            // Each terminated Case retired its own Resolver: custody holds only the live one.
            networkCase(bridge, project, prepared, "lookup", false, true);
            assertEquals(1, runtimeHost.provisionedResolverCountForTesting());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void networkSignatureMismatchNeverPublishesTheCaseAuthority(@TempDir Path root)
            throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            Files.writeString(project.resolve(NETWORK_SOURCE), NETWORK_CASES);
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);

            ProtosTestLogicalCaseAttemptBridge.Result mismatch =
                    bridge.execute(
                            projectRequest(
                                    project, prepared, NETWORK_SOURCE,
                                    List.of("exchange", "grants", "lookup", "fails", "abandon"),
                                    "exchange", null, true, true));
            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.REMATERIALIZATION_ERROR,
                    mismatch.phase());
            assertEquals(0, mismatch.stdout().length);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            // The rejected attempt's Process retired its Resolver before the next one.
            networkCase(bridge, project, prepared, "lookup", false, true);
            assertEquals(1, runtimeHost.provisionedResolverCountForTesting());
        }
    }

    @Test
    void failuresAfterAcquisitionRetireOnlyTheFailedCaseResources(@TempDir Path root)
            throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            Files.writeString(project.resolve(NETWORK_SOURCE), NETWORK_CASES);
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);

            // An assertion failure after acquiring a listener, a pending accept and a lookup.
            ProtosTestLogicalCaseAttemptBridge.Result failed =
                    networkCase(bridge, project, prepared, "fails", true, true);
            assertEquals(ProtosTestLogicalCaseAttemptBridge.Phase.CASE_EXECUTION, failed.phase());
            assertEquals(ProtosExecutionOutcome.State.FAILED, failed.outcome().state());
            assertEquals(0, runtimeHost.activeContextCountForTesting());

            // Pending connect and lookup cancelled, listener and accept left live at termination.
            assertEquals(
                    "abandoned\n",
                    stdout(networkCase(bridge, project, prepared, "abandon", true, true)));
            assertEquals(0, runtimeHost.activeContextCountForTesting());

            // Partial preparation failure: the authorized fixture root is replaced after both
            // Network and Resolver grants were prepared, so provisioning the fixture fails.
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture =
                    ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                            project, "tests/fixtures");
            Files.move(project.resolve("tests/fixtures"), project.resolve("tests/moved"));
            symbolicLinkOrSkip(project.resolve("tests/fixtures"), project.resolve("tests/moved"));
            ProtosTestLogicalCaseAttemptBridge.Request partial =
                    projectRequest(
                            project, prepared, NETWORK_SOURCE, NETWORK_SIGNATURE, "grants",
                            fixture, true, true);
            assertThrows(java.io.IOException.class, () -> bridge.execute(partial));
            assertEquals(0, runtimeHost.activeContextCountForTesting());

            // The shared host keeps serving later Cases; every earlier Resolver was retired.
            assertEquals(
                    "exchange p\n",
                    stdout(networkCase(bridge, project, prepared, "exchange", true, true)));
            networkCase(bridge, project, prepared, "lookup", false, true);
            assertEquals(1, runtimeHost.provisionedResolverCountForTesting());
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void concurrentCasesKeepIndependentNetworkAndResolverCustody(@TempDir Path root)
            throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            Files.writeString(project.resolve(NETWORK_SOURCE), NETWORK_CASES);
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);

            ExecutorService executor = Executors.newFixedThreadPool(4);
            try {
                ArrayList<Future<ProtosTestLogicalCaseAttemptBridge.Result>> results =
                        new ArrayList<>();
                // Exchanging Cases run beside Cases that abandon or fail with live resources;
                // terminating one never invalidates another Case's capabilities.
                for (String selector :
                        List.of("exchange", "abandon", "exchange", "fails", "exchange", "lookup")) {
                    Callable<ProtosTestLogicalCaseAttemptBridge.Result> attempt =
                            () -> networkCase(bridge, project, prepared, selector, true, true);
                    results.add(executor.submit(attempt));
                }
                for (int index = 0; index < results.size(); index++) {
                    ProtosTestLogicalCaseAttemptBridge.Result completed =
                            results.get(index).get(60, TimeUnit.SECONDS);
                    if (index == 3) {
                        assertEquals(
                                ProtosExecutionOutcome.State.FAILED, completed.outcome().state());
                    } else {
                        assertEquals(
                                ProtosExecutionOutcome.State.COMPLETED,
                                completed.outcome().state());
                    }
                }
            } finally {
                executor.shutdownNow();
            }
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            assertEquals(
                    "exchange p\n",
                    stdout(networkCase(bridge, project, prepared, "exchange", true, false)));
        }
    }

    @Test
    void repositoryRequestsRejectProjectEnvironmentGrants() {
        Path source = Path.of("suite.protos");
        for (boolean[] grants : new boolean[][] {{true, false}, {false, true}}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new ProtosTestLogicalCaseAttemptBridge.Request(
                            source, List.of("a"), "a", null, null, null, null, false,
                            grants[0], grants[1]));
        }
    }

    private static void symbolicLinkOrSkip(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | java.io.IOException unsupported) {
            assumeTrue(false, "symbolic links are unavailable");
        }
    }

    @Test
    void projectSignatureMismatchNeverInvokesTheBodyOrProvisionsTheEnvironment(
            @TempDir Path root) throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);

            // The authorized fixture root is then replaced by a link, so any provisioning would
            // fail; a normal rematerialization result proves that no fixture grant was made.
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection unusable =
                    ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                            project, "tests/fixtures");
            Files.move(project.resolve("tests/fixtures"), project.resolve("tests/moved"));
            symbolicLinkOrSkip(project.resolve("tests/fixtures"), project.resolve("tests/moved"));

            ProtosTestLogicalCaseAttemptBridge.Result mismatch =
                    bridge.execute(
                            projectRequest(
                                    project,
                                    prepared,
                                    List.of("first", "second", "fixture"),
                                    "second",
                                    unusable));

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.REMATERIALIZATION_ERROR,
                    mismatch.phase());
            assertEquals(ProtosExecutionOutcome.State.FAILED, mismatch.outcome().state());
            assertEquals(0, mismatch.stdout().length);
            assertEquals(0, mismatch.stderr().length);
            assertEquals(0, runtimeHost.activeContextCountForTesting());

            // An unknown selector with an otherwise valid signature is the same classification.
            ProtosTestLogicalCaseAttemptBridge.Result unknown =
                    bridge.execute(
                            projectRequest(
                                    project,
                                    prepared,
                                    List.of("second", "first", "fixture"),
                                    "missing",
                                    unusable));

            assertEquals(
                    ProtosTestLogicalCaseAttemptBridge.Phase.REMATERIALIZATION_ERROR,
                    unknown.phase());
            assertEquals(0, unknown.stdout().length);
            assertEquals(0, runtimeHost.activeContextCountForTesting());

            // The invocation-owned prepared resolver remains usable for the next Case.
            ProtosTestLogicalCaseAttemptBridge.Result selected =
                    bridge.execute(
                            projectRequest(
                                    project,
                                    prepared,
                                    List.of("second", "first", "fixture"),
                                    "first",
                                    null));

            assertEquals(ProtosTestLogicalCaseAttemptBridge.Phase.CASE_EXECUTION, selected.phase());
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, selected.outcome().state());
            assertEquals("BODY-first\n", new String(selected.stdout(), StandardCharsets.UTF_8));
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void projectFixtureIsAnExplicitOrdinaryGrantAndRejectsAReplacedDirectory(
            @TempDir Path root) throws Exception {
        Path project = root.resolve("project");
        Path outside = Files.createDirectories(root.resolve("outside"));
        Files.writeString(outside.resolve("data.txt"), "outside");

        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture =
                    ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                            project, "tests/fixtures");
            assertEquals(project.resolve("tests/fixtures").toAbsolutePath().normalize(),
                    fixture.base());

            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);
            List<String> signature = List.of("second", "first", "fixture");

            ProtosTestLogicalCaseAttemptBridge.Result granted =
                    bridge.execute(projectRequest(project, prepared, signature, "fixture", fixture));
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, granted.outcome().state());
            assertEquals("inside\n", new String(granted.stdout(), StandardCharsets.UTF_8));

            // Live contents: a later Case observes the changed file.
            Files.writeString(project.resolve("tests/fixtures/data.txt"), "changed");
            ProtosTestLogicalCaseAttemptBridge.Result changed =
                    bridge.execute(projectRequest(project, prepared, signature, "fixture", fixture));
            assertEquals("changed\n", new String(changed.stdout(), StandardCharsets.UTF_8));

            // Replace the authorized directory with a symlink to an outside directory.
            Files.move(project.resolve("tests/fixtures"), project.resolve("tests/moved"));
            symbolicLinkOrSkip(project.resolve("tests/fixtures"), outside);

            ProtosTestLogicalCaseAttemptBridge.Request replacedRequest =
                    projectRequest(project, prepared, signature, "fixture", fixture);
            java.io.IOException rejected =
                    assertThrows(java.io.IOException.class, () -> bridge.execute(replacedRequest));
            assertTrue(rejected.getMessage() == null || !rejected.getMessage().contains("outside"));
            // Failed provisioning leaves no live Process or Context behind.
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void fixtureSelectionAcceptsOnlyExactOrdinaryDirectoriesInsideTheProject(
            @TempDir Path root) throws Exception {
        Path project = Files.createDirectories(root.resolve("project"));
        Path fixtures = Files.createDirectories(project.resolve("tests/fixtures"));
        Path outside = Files.createDirectories(root.resolve("outside"));

        // Root-at-project and descendant roots, relative and absolute-within-project locators.
        assertEquals(project.toAbsolutePath().normalize(),
                ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(project, ".").base());
        assertEquals(fixtures.toAbsolutePath().normalize(),
                ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        project, "tests/fixtures").base());
        assertEquals(fixtures.toAbsolutePath().normalize(),
                ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        project, fixtures.toAbsolutePath().toString()).base());
        assertEquals(project.toAbsolutePath().normalize(),
                ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        project, project.toAbsolutePath().toString()).base());

        // Outside the project, empty, missing and non-directory roots are rejected.
        Files.writeString(project.resolve("file.txt"), "x");
        for (String locator :
                List.of("..", "../outside", outside.toString(), "", "missing", "file.txt")) {
            assertThrows(
                    java.io.IOException.class,
                    () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                            project, locator),
                    locator);
        }

        // Final root and intermediate link indirection are rejected, also for aliased roots.
        symbolicLinkOrSkip(project.resolve("alias"), fixtures);
        symbolicLinkOrSkip(project.resolve("route"), project.resolve("tests"));
        Path projectAlias = root.resolve("project-alias");
        symbolicLinkOrSkip(projectAlias, project);
        assertThrows(java.io.IOException.class,
                () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(project, "alias"));
        assertThrows(java.io.IOException.class,
                () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        project, "route/fixtures"));
        assertThrows(java.io.IOException.class,
                () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(projectAlias, "."));
        // A linked project anchor is rejected for descendant fixture roots too, whether the
        // locator is relative or absolute beneath the aliased anchor.
        assertThrows(
                java.io.IOException.class,
                () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        projectAlias, "tests/fixtures"));
        assertThrows(
                java.io.IOException.class,
                () -> ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                        projectAlias,
                        projectAlias.resolve("tests/fixtures").toAbsolutePath().toString()));
    }

    @Test
    void parallelCasesProvisionIndependentFixtureCustody(@TempDir Path root) throws Exception {
        Path project = root.resolve("project");
        try (ProtosPackageRunDriver.Prepared prepared = prepareProject(project);
                ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture =
                    ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                            project, "tests/fixtures");
            ProtosTestLogicalCaseAttemptBridge bridge =
                    new ProtosTestLogicalCaseAttemptBridge(CORE, prepared.resolver(), runtimeHost);
            List<String> signature = List.of("second", "first", "fixture");

            ExecutorService executor = Executors.newFixedThreadPool(4);
            try {
                ArrayList<Future<ProtosTestLogicalCaseAttemptBridge.Result>> results =
                        new ArrayList<>();
                for (int index = 0; index < 4; index++) {
                    Callable<ProtosTestLogicalCaseAttemptBridge.Result> attempt =
                            () -> bridge.execute(
                                    projectRequest(project, prepared, signature, "fixture", fixture));
                    results.add(executor.submit(attempt));
                }
                for (Future<ProtosTestLogicalCaseAttemptBridge.Result> result : results) {
                    ProtosTestLogicalCaseAttemptBridge.Result completed =
                            result.get(60, TimeUnit.SECONDS);
                    assertEquals(ProtosExecutionOutcome.State.COMPLETED,
                            completed.outcome().state());
                    assertEquals("inside\n",
                            new String(completed.stdout(), StandardCharsets.UTF_8));
                }
            } finally {
                executor.shutdownNow();
            }
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            // Each Case revoked only its own custody: the authorization stays usable.
            try (ProtosOrdinaryTreeFilesystemBackend custody = fixture.provision()) {
                assertFalse(custody.writableAuthority());
            }
        }
    }

    private static Path writeSuiteWithHelper(Path directory, int value)
            throws Exception {
        Files.createDirectories(directory);
        Files.writeString(
                directory.resolve("helper.protos"),
                "answer: " + value + "\n",
                StandardCharsets.UTF_8);
        Path suite = directory.resolve("suite.protos");
        Files.writeString(
                suite,
                """
                TestValue: import("std:test/test")
                Helper: import("./helper.protos")

                tests: Array(
                    TestValue("only", () => {
                        Helper.answer
                    })
                )
                """,
                StandardCharsets.UTF_8);
        return suite;
    }

    private static ProtosBundledToolModuleResolver fallbackResolver() {
        return new ProtosBundledToolModuleResolver(
                "test",
                TOOL_ROOT,
                SHARED_ROOT,
                new ProtosStandardLibraryModuleResolver(
                        STANDARD_LIBRARY));
    }

    /**
     * D242 test-only resolver for one externally selected logical Case.
     *
     * <p>The host admits exactly two Package Tool SOURCE entrances from the
     * Case. Every transitive import is resolved and loaded by the owning
     * bundled Package Tool resolver, which enforces its physical root and
     * exact SOURCE identity. Test Tool and Standard Library imports retain
     * their ordinary resolvers. No production overlay policy is changed.
     */
    private static ProtosModuleResolver packageFallbackResolver() {
        ProtosModuleResolver standard =
                new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY);

        ProtosBundledToolModuleResolver testResolver =
                new ProtosBundledToolModuleResolver(
                        "test", TOOL_ROOT, SHARED_ROOT, standard);

        ProtosBundledToolModuleResolver packageResolver =
                new ProtosBundledToolModuleResolver(
                        "package",
                        PACKAGE_TOOL_ROOT,
                        PACKAGE_TOOL_ROOT.resolveSibling("shared"),
                        standard);

        return new ProtosModuleResolver() {
            @Override
            public ProtosModuleKey resolve(
                    String specifier,
                    java.util.Optional<ProtosModuleKey> importer)
                    throws Exception {
                // I151_B49_OWNER_ROUTING: the host authorizes exactly two
                // entrances from its external Case SOURCE into Package Tool.
                boolean versionEntry =
                        specifier.equals(
                                "tool-source:package/ReleaseVersion.protos");
                boolean lockEntry =
                        specifier.equals(
                                "tool-source:package/LockFile.protos");

                if (versionEntry || lockEntry) {
                    // D242: these are two exact SOURCE entrances authorized
                    // by this Case-specific host resolver. A Test body may
                    // execute with a different currentModuleKey from its
                    // declaring SOURCE; that key is not the authority grant.
                    // No arbitrary Package Tool file is selectable here.
                    return ProtosBundledToolModuleResolver.toolSourceKey(
                            "package",
                            versionEntry ? "ReleaseVersion" : "LockFile");
                }

                // Once imported, the Package Tool owns all its transitive
                // relative SOURCE imports. Do not route them through an
                // exact-entry overlay or through the external Case root.
                if (importer.isPresent()) {
                    ProtosModuleKey origin = importer.orElseThrow();
                    if (!origin.isForeign()
                            && origin.canonicalId()
                                    .startsWith("bundled-tool:package/")) {
                        return packageResolver.resolve(specifier, importer);
                    }
                }

                return testResolver.resolve(specifier, importer);
            }

            @Override
            public ProtosModuleSource loadSource(ProtosModuleKey key)
                    throws Exception {
                if (!key.isForeign()
                        && key.canonicalId()
                                .startsWith("bundled-tool:package/")) {
                    return packageResolver.loadSource(key);
                }
                return testResolver.loadSource(key);
            }
        };
    }
}
