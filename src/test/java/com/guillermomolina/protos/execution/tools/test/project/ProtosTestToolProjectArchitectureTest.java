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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Source-structure assertions for external project testing: one logical Case execution bridge,
 * one admission path, one runner/submission mechanism, one package preparation sequence, no
 * direct-file fallback for projects, no guest-visible authority before signature validation,
 * explicit ordinary fixture authorization independent of secure project custody and lazy
 * repository provisioning.
 */
final class ProtosTestToolProjectArchitectureTest {
    private static final Path MAIN_JAVA =
            Path.of("src", "main", "java", "com", "guillermomolina", "protos");
    private static final Path CASES = MAIN_JAVA.resolve("execution/tools/test/cases");

    private static String read(Path path) throws Exception {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int index = source.indexOf(needle); index >= 0;
                index = source.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        assertTrue(from >= 0, start);
        int to = source.indexOf(end, from + start.length());
        assertTrue(to > from, end);
        return source.substring(from, to);
    }

    @Test
    void bothInvocationModesShareOneLogicalCaseAttempt() throws Exception {
        String bridge = read(CASES.resolve("ProtosTestLogicalCaseAttemptBridge.java"));

        assertEquals(1, occurrences(bridge, "runtimeHost.hostProcess("));
        assertEquals(1, occurrences(bridge, "ProtosCanonicalInitialModuleExecution.execute("));
        assertEquals(1, occurrences(bridge, "processContext.bindModuleResolver("));
        assertEquals(1, occurrences(bridge, "process.awaitTerminationForRuntime();"));
        assertEquals(1, occurrences(bridge, "private Result executeWithinProcess("));
        // One definition and exactly two convergent call sites (project and repository).
        assertEquals(3, occurrences(bridge, "executeWithinProcess("));
        assertFalse(bridge.contains("executeProject"));
        assertTrue(bridge.contains("ProtosModuleResolver resolver,\n            ProtosModuleKey entry,"));

        // Direct-file resolution exists only in the repository preparation, before convergence.
        String common = between(bridge, "private Result executeWithinProcess(", "private static ProtosFilesystemValue readOnlyFilesystem(");
        assertFalse(common.contains("ProtosDirectFileModuleResolver"));
        assertFalse(common.contains("entryModule()"));

        // No guest-visible Case authority before the complete signature was validated.
        int validation = common.indexOf("selectionSource(helper)");
        assertTrue(validation > 0);
        for (String authority :
                new String[] {"\"caseStdout\"", "\"caseStderr\"", "\"caseTiming\"",
                    "\"caseFilesystem\"", ".provision()"}) {
            assertTrue(common.indexOf(authority) > validation, authority);
        }

        // Each selected Case provisions its own custody from the explicit ordinary authorization
        // and binds it through the existing standard Filesystem capability creation.
        assertEquals(1, occurrences(common, "request.projectFixture().provision()"));
        assertTrue(common.contains("readOnlyFilesystem(prelude, selectionActivation, fixtureBackend)"));
        assertEquals(1, occurrences(bridge, "ProtosStandardFilesystemProtocol.createCapability("));
        assertFalse(bridge.contains("openSubtree("));
        assertFalse(bridge.contains("new ProtosNioReadOnlyTreeFilesystemBackend(request.projectFixture"));
        // Fixture custody is revoked at the existing cleanup boundary, after Process termination.
        String cleanup = common.substring(common.indexOf("process.awaitTerminationForRuntime();"));
        assertTrue(cleanup.contains("fixtureBackend.close();"));
        // The official repository CaseAuthority path is unchanged.
        assertTrue(bridge.contains("installProjectTreeFilesystem("));
        assertTrue(bridge.contains("!projectTreeBackend.secureConfinementAvailable()"));
    }

    @Test
    void ordinaryFixtureAuthorizationIsExplicitAndNeverASecureFallback() throws Exception {
        String selection =
                read(MAIN_JAVA.resolve(
                        "execution/tools/test/catalog/ProtosTestToolFileSelectionFacility.java"));
        String resolve =
                between(selection, "resolveFixtureDirectory(Path projectRoot, String locator)",
                        "private static Object resolveFile(");
        assertTrue(resolve.contains("ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly("));
        assertFalse(resolve.contains("openSubtree("));
        assertFalse(resolve.contains("isExactDirectory("));
        assertFalse(resolve.contains("catch (IOException"));

        Path backendPath = MAIN_JAVA.resolve("execution/host/io/ProtosNioReadOnlyTreeFilesystemBackend.java");
        String backend = read(backendPath);
        // One standard Polyglot read-only provider over the host provider; no other route to it.
        assertEquals(1, occurrences(backend,
                "FileSystem.newReadOnlyFileSystem(FileSystem.newDefaultFileSystem())"));
        String secureConstructor =
                between(backend, "public ProtosNioReadOnlyTreeFilesystemBackend(Path authorityRoot)",
                        "private ProtosNioReadOnlyTreeFilesystemBackend(\n            Path authorityRoot");
        assertTrue(secureConstructor.contains("this.ordinaryProvider = null;"));
        assertFalse(secureConstructor.contains("newReadOnlyFileSystem"));
        String subtree = between(backend, "public ProtosNioReadOnlyTreeFilesystemBackend openSubtree(",
                "public boolean secureConfinementAvailable()");
        assertFalse(subtree.contains("ordinaryProvider") || subtree.contains("authorizeOrdinaryReadOnly("));
        String secureFlag =
                between(backend, "public boolean secureConfinementAvailable()", "}");
        assertTrue(secureFlag.contains("secureRoot != null"));
        assertFalse(secureFlag.contains("ordinaryProvider"));
        // Ordinary custody advertises strict reads only, never mutations.
        assertFalse(backend.contains("LibrarySupport.MUTATIONS"));
        // No worker, executor or scheduler is introduced for Case custody.
        for (String forbidden :
                new String[] {"new Thread(", "Executors.", "ExecutorService", "ScheduledExecutor"}) {
            assertFalse(backend.contains(forbidden), forbidden);
        }

        // Package and source providers are not widened for fixtures.
        String readability =
                read(MAIN_JAVA.resolve("execution/modules/ProtosSourceReadabilityAuthority.java"));
        assertFalse(readability.contains("OrdinaryReadOnlySelection")
                || readability.contains("authorizeOrdinaryReadOnly("));
        String embedded =
                read(MAIN_JAVA.resolve("execution/host/resources/ProtosEmbeddedFilesystemCustody.java"));
        assertFalse(embedded.contains("OrdinaryReadOnlySelection")
                || embedded.contains("ProtosNioReadOnlyTreeFilesystemBackend"));

        // The Standard Library keeps one provider admission and no Test Tool branch.
        String files = read(Path.of("protos", "lib", "io", "files", "module.protos"));
        assertTrue(files.contains("requireProvider: (filesystem, level) => {"));
        assertEquals(1, occurrences(files, "requireProvider: (filesystem, level) => {"));
        assertFalse(files.contains("std:test/") || files.contains("caseFilesystem"));
    }

    @Test
    void admissionAndDiscoveryConvergeOnTheirExistingPaths() throws Exception {
        String execution = read(CASES.resolve("ProtosTestLogicalCaseExecutionFacility.java"));
        assertEquals(1, occurrences(execution, "return start("));
        assertEquals(1, occurrences(execution, "expectedSignature.add(name.value());"));
        assertFalse(execution.contains("executeProject"));

        String discovery = read(CASES.resolve("ProtosTestLogicalCaseDiscoveryFacility.java"));
        assertFalse(discovery.contains("executeProject"));
        assertEquals(1, occurrences(discovery, "private static Object execute("));
        assertEquals(1, occurrences(discovery, "\"Error signalled while discovering Test declarations\""));
        String project = between(discovery, "private static Object discoverProject(", "private static void reportDiscoveryFailure(");
        assertFalse(project.contains("ProtosDirectFileModuleResolver"));
        assertTrue(project.contains("sources.resolver()"));
    }

    @Test
    void packagePreparationAndSchedulingAreNotDuplicated() throws Exception {
        String driver = read(MAIN_JAVA.resolve("execution/packages/ProtosPackageRunDriver.java"));
        assertEquals(1, occurrences(driver, "provider.select(identity)"));
        assertEquals(1, occurrences(driver, "stages.reconcile(plan, verified)"));
        assertEquals(1, occurrences(driver, "ProtosPackageContentVerification.captureAndVerify("));

        String scope = read(MAIN_JAVA.resolve("cli/ProtosTestToolAsyncExecutionScope.java"));
        assertEquals(1, occurrences(scope, "class PlatformThreadPerTaskSubmission"));
        assertTrue(scope.contains("ProtosTestLogicalCaseExecutionFacility.createProject("));

        String main = read(Path.of("protos", "tools", "test", "Main.protos"));
        assertEquals(1, occurrences(main, "logicalCompletions:"));
    }

    @Test
    void repositoryProvisioningStaysLazyAndProjectIdentityStaysInProtos() throws Exception {
        String cli = read(MAIN_JAVA.resolve("cli/ProtosCli.java"));
        String entry = between(cli, "private int runBundledTestTool(", "private ProtosObjectValue acquireRepositoryTestTool(");
        assertFalse(entry.contains("ProtosTestCorpusRegistry.install("));
        assertFalse(entry.contains("new ProtosNioReadOnlyTreeFilesystemBackend("));
        assertFalse(entry.contains("installWithProjectTreeAuthorities("));
        assertFalse(cli.contains("\"project/corpus/\""));

        String suite = read(Path.of("protos", "tools", "test", "ProjectSuite.protos"));
        assertTrue(suite.contains("corpusPrefix: \"project/corpus/\""));
        assertTrue(suite.contains("acquisition.registerSources("));
    }
}
