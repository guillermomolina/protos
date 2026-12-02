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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * I190-A bounded regression battery of the Protos-native frontend bootstrap candidate.
 *
 * <p>Explicitly selected only: it runs when the system property {@value #ENABLE} is {@code true}
 * (set by {@code scripts/i190-a.py accept --phase focused}) and needs the maintainer-generated
 * seed. It holds the bounded witnesses of A01, A04-A06, A08 and A10 plus a bounded A02 sample.
 * One shared initialized owner serves every check whose subject is not independent ownership,
 * initialization or termination. The exhaustive self-parse, regeneration (A02, A03) and the
 * fresh-process CoreRoot matrix (A07) are maintenance acceptance run by the launcher through
 * {@link ProtosI190AFrontendProbe}, never as ordinary test-suite workloads. A fresh process is
 * used only where the process-wide Object root must still be unpublished. The production frontend
 * is used only as the independent A04 baseline, never as a fallback.
 */
@EnabledIfSystemProperty(named = ProtosI190AFrontendTest.ENABLE, matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(value = 10, unit = TimeUnit.MINUTES)
final class ProtosI190AFrontendTest {
    static final String ENABLE = "protos.i190a";
    /** Upper bound of one fresh probe process. */
    static final long FRESH_PROCESS_MINUTES = 5;
    /** Bounded A02 regression sample; the whole inventory is maintenance acceptance. */
    static final List<String> SELF_PARSE_SAMPLE = List.of(
            ProtosI190AFrontendProbe.OBJECT, "protos/lib/source/parser/module.protos");

    @TempDir Path temporary;

    private Context sharedContext;
    private ProtosI190AFrontend sharedFrontend;

    /** The one initialized owner shared by checks that do not test ownership itself. */
    private synchronized ProtosI190AFrontend shared() {
        if (sharedFrontend == null) {
            sharedContext = ProtosI190AFrontendProbe.newContext(Map.of());
            sharedFrontend = ProtosI190AFrontend.installOn(sharedContext);
            ProtosI190AFrontendProbe.recognize(sharedContext, sharedFrontend, "x");
            assertEquals(ProtosI190AFrontend.State.READY, sharedFrontend.state(), sharedFrontend.failure());
        }
        return sharedFrontend;
    }

    @AfterAll
    void closeShared() {
        if (sharedFrontend != null) {
            sharedFrontend.close();
        }
        if (sharedContext != null) {
            sharedContext.close();
        }
        sharedFrontend = null;
        sharedContext = null;
    }

    // Shared helpers -------------------------------------------------------------------------

    /** Stack of the A04 witness thread: the independent recursive baseline parses deep nesting. */
    static final long WITNESS_STACK_BYTES = 256L * 1024 * 1024;

    /**
     * Runs {@code witness} on a dedicated thread with an explicit stack. The independent Java
     * baseline parser is recursive and overflowed the default worker stack on the deep-nesting
     * witness; the witness, not the parser, establishes the stack it needs. The wait is bounded.
     */
    private static List<String> onWitnessStack(java.util.concurrent.Callable<List<String>> witness)
            throws Exception {
        java.util.concurrent.atomic.AtomicReference<Object> result =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                result.set(witness.call());
            } catch (Throwable failed) {
                result.set(failed);
            }
        }, "i190-a-witness", WITNESS_STACK_BYTES);
        thread.start();
        thread.join(TimeUnit.MINUTES.toMillis(FRESH_PROCESS_MINUTES));
        if (thread.isAlive()) {
            thread.interrupt();
            throw new AssertionError("A04 witness exceeded " + FRESH_PROCESS_MINUTES + " minutes");
        }
        if (result.get() instanceof Throwable failed) {
            throw new AssertionError("A04 witness failed", failed);
        }
        @SuppressWarnings("unchecked")
        List<String> lines = (List<String>) result.get();
        return lines;
    }

    private static void requireAllPass(List<String> lines) {
        lines.stream().filter(line -> line.startsWith("OBSERVED ")).forEach(System.out::println);
        List<String> failures = lines.stream().filter(line -> line.startsWith("FAIL ")).toList();
        assertTrue(failures.isEmpty(), String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("PASS ")), "no witness executed");
    }

    /**
     * Runs one probe case in a fresh host JVM (unpublished shared root). Output goes to a file, so
     * the child can never block on a full pipe, and the timeout bounds the whole execution: a
     * child (and its descendants) still running at the deadline is killed and reaped.
     */
    static List<String> runFresh(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("--enable-native-access=ALL-UNNAMED");
        command.add("--sun-misc-unsafe-memory-access=allow");
        command.add("-Dpolyglot.engine.WarnInterpreterOnly=false");
        String cache = System.getProperty("polyglot.engine.userResourceCache");
        if (cache != null) {
            command.add("-Dpolyglot.engine.userResourceCache=" + cache);
        }
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(ProtosI190AFrontendProbe.class.getName());
        command.addAll(List.of(arguments));
        Path log = Files.createTempFile("i190-a-probe-", ".log");
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            process.getOutputStream().close();
            boolean finished = false;
            try {
                finished = process.waitFor(FRESH_PROCESS_MINUTES, TimeUnit.MINUTES);
            } finally {
                // Deadline expired or the waiting thread was interrupted: no child survives.
                if (!finished) {
                    killAndReap(process);
                }
            }
            String output = Files.readString(log, StandardCharsets.UTF_8);
            assertTrue(finished, "fresh probe " + List.of(arguments) + " exceeded "
                    + FRESH_PROCESS_MINUTES + " minutes and was killed\n" + output);
            return checkedLines(process.exitValue(), output);
        } finally {
            Files.deleteIfExists(log);
        }
    }

    /** Kills {@code process} and its descendants and waits for its exit, preserving interrupts. */
    private static void killAndReap(Process process) {
        List<ProcessHandle> descendants = process.descendants().toList();
        process.destroyForcibly();
        descendants.forEach(ProcessHandle::destroyForcibly);
        boolean interrupted = Thread.interrupted();
        while (true) {
            try {
                process.waitFor();
                break;
            } catch (InterruptedException again) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> checkedLines(int exitValue, String output) {
        List<String> lines = output.lines().toList();
        boolean failed = lines.stream().anyMatch(line -> line.startsWith("FAIL "));
        assertEquals(failed ? 1 : 0, exitValue, "probe exit status\n" + output);
        return lines;
    }

    private static Path packagedRoot() throws IOException {
        return ProtosI190AFrontendProbe.packagedRoot();
    }

    /** Installs an owner on a fresh Context and triggers initialization; answers the owner. */
    private static ProtosI190AFrontend initialized(
            Context context, Path root, List<ProtosI190AFrontend.SeedEntry> seed) {
        ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context, root, seed);
        try {
            ProtosI190AFrontendProbe.recognize(context, frontend, "x");
        } catch (IllegalStateException failed) {
            // The owner reports the failure through its state.
        }
        return frontend;
    }

    private Path copiedRoot(String name) throws IOException {
        Path copy = temporary.resolve(name);
        ProtosI190AFrontendProbe.copyTree(packagedRoot(), copy);
        return copy;
    }

    private static List<ProtosI190AFrontend.SeedEntry> seedWithout(String identity) {
        return ProtosI190AFrontend.generatedSeed().stream()
                .filter(entry -> !entry.identity().equals(identity))
                .toList();
    }

    private static void writeManifest(Path root, List<String> lines) throws IOException {
        Files.writeString(root.resolve(ProtosI190AFrontend.MANIFEST),
                String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
    }

    // A01 -------------------------------------------------------------------------------------

    @Test
    void a01SeedOnlyBootstrapInAFreshProcess() throws Exception {
        for (ProtosI190AFrontend.SeedEntry entry : ProtosI190AFrontend.generatedSeed()) {
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> {
                assertTrue(entry.factory().get() != null);
            }, entry.identity());
        }
        requireAllPass(runFresh("bootstrap"));
    }

    @Test
    void a01SeedAdmissionFailsClosed() throws Exception {
        Map<String, Function<Context, ProtosI190AFrontend>> cases = new LinkedHashMap<>();
        cases.put("missing seed entry", context -> initialized(
                context, null, seedWithout("protos/lib/core/Range.protos")));
        Path changed = copiedRoot("changed");
        Files.writeString(changed.resolve("lib/core/Range.protos"), "\n// changed\n",
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        cases.put("changed source", context -> initialized(
                context, changed, ProtosI190AFrontend.generatedSeed()));
        String dependency = "protos/lib/collections/internal/ArrayBulk.protos";
        Path unknown = copiedRoot("unknown");
        List<String> manifest = new ArrayList<>(Files.readAllLines(
                unknown.resolve(ProtosI190AFrontend.MANIFEST), StandardCharsets.UTF_8));
        manifest.remove(dependency);
        writeManifest(unknown, manifest);
        cases.put("unknown dependency", context -> initialized(context, unknown, seedWithout(dependency)));
        Path stale = copiedRoot("stale");
        List<String> reordered = new ArrayList<>(Files.readAllLines(
                stale.resolve(ProtosI190AFrontend.MANIFEST), StandardCharsets.UTF_8));
        java.util.Collections.swap(reordered, 0, 1);
        writeManifest(stale, reordered);
        cases.put("stale manifest", context -> initialized(
                context, stale, ProtosI190AFrontend.generatedSeed()));
        Path corrupt = copiedRoot("corrupt");
        Files.writeString(corrupt.resolve(ProtosI190AFrontend.MANIFEST), "protos/lib/core/Object.protos\r\n",
                StandardCharsets.UTF_8);
        cases.put("corrupt manifest", context -> initialized(
                context, corrupt, ProtosI190AFrontend.generatedSeed()));
        cases.put("stale contract", context -> initialized(context, null,
                ProtosI190AFrontend.generatedSeed().stream()
                        .map(entry -> new ProtosI190AFrontend.SeedEntry(
                                entry.identity(), entry.sha256(), "protos-surface-ast 0", entry.factory()))
                        .toList()));
        for (Map.Entry<String, Function<Context, ProtosI190AFrontend>> entry : cases.entrySet()) {
            try (Context context = ProtosI190AFrontendProbe.newContext(Map.of())) {
                ProtosI190AFrontend frontend = entry.getValue().apply(context);
                assertEquals(ProtosI190AFrontend.State.FAILED, frontend.state(), entry.getKey());
                assertTrue(frontend.innerClosedForTesting(), entry.getKey() + " closes its Context");
                assertFalse(frontend.retainsCompilerStateForTesting(),
                        entry.getKey() + " retains only inert diagnostics");
                assertThrows(IllegalStateException.class,
                        () -> ProtosI190AFrontendProbe.recognize(context, frontend, "y"),
                        entry.getKey() + " never falls back");
                System.out.println("OBSERVED a01 " + entry.getKey() + " failure=" + frontend.failure());
            }
        }
    }

    // A02 (bounded sample) ---------------------------------------------------------------------

    @Test
    void a02TheInitializedParserParsesASampleOfItsOwnSeedSources() {
        ProtosI190AFrontend frontend = shared();
        for (String identity : SELF_PARSE_SAMPLE) {
            ProtosI190AFrontend.SelfParse result =
                    frontend.selfParse(frontend.trustedText(identity), identity);
            assertTrue(result.guestRecords(), identity + " answered guest records");
            assertEquals("Program", result.rootKind(), identity);
            assertEquals(frontend.seedEntry(identity).factory().get(), result.surface(),
                    identity + " equals its seed factory");
        }
    }

    // A04 -------------------------------------------------------------------------------------

    @Test
    void a04SurfaceAndCanonicalParityWithTheIndependentBaseline() throws Exception {
        ProtosI190AFrontend frontend = shared();
        List<String> sources = new ArrayList<>(ProtosI190AFrontendProbe.PARITY_SOURCES);
        sources.addAll(ProtosI189ParserDifferentialTest.VALID);
        sources.addAll(ProtosI189ParserDifferentialTest.INVALID);
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            deep.append("f(");
        }
        deep.append('x');
        deep.append(")".repeat(200));
        sources.add(deep.toString());
        Context context = sharedContext;
        requireAllPass(onWitnessStack(() -> ProtosI190AFrontendProbe.runParity(context, frontend, sources)));
    }

    // A05 -------------------------------------------------------------------------------------

    @Test
    void a05LazyStandardEmbedding() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("embedding"));
    }

    // A06 -------------------------------------------------------------------------------------

    @Test
    void a06OwnershipAndIsolation() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("isolation"));
    }

    // A08 -------------------------------------------------------------------------------------

    @Test
    void a08CancellationDuringParsing() throws Exception {
        requireAllPass(ProtosI190AFrontendProbe.run("cancel-parse"));
    }

    @Test
    void a08CancellationBeforeAndAfterSeedModulesInitialize() throws Exception {
        // The fresh-owner retry after a cancelled owner is witnessed once, after the second case.
        requireAllPass(ProtosI190AFrontendProbe.run(
                "cancel-init", "protos/lib/core/Context.protos", "no-retry"));
        requireAllPass(ProtosI190AFrontendProbe.run(
                "cancel-init", "protos/lib/source/internal/Unicode.protos"));
    }

    @Test
    void a08CancellationDuringRootPublicationInAFreshProcess() throws Exception {
        requireAllPass(runFresh("cancel-root"));
    }

    @Test
    void a08PostReadinessFailureEvictsTheModuleAndKeepsTheOwner() throws Exception {
        Path root = copiedRoot("broken-emitter");
        Files.writeString(root.resolve("lib/source/internal/bootstrap/SeedEmitter.protos"), "broken: (\n",
                StandardCharsets.UTF_8);
        try (Context context = ProtosI190AFrontendProbe.newContext(Map.of())) {
            ProtosI190AFrontend frontend = initialized(context, root, ProtosI190AFrontend.generatedSeed());
            assertEquals(ProtosI190AFrontend.State.READY, frontend.state());
            assertThrows(IllegalStateException.class, frontend::regenerateSeed);
            assertTrue(frontend.moduleEvicted(ProtosI190AFrontend.SEED_EMITTER),
                    "failed module initialization is evicted");
            assertEquals(ProtosI190AFrontend.State.READY, frontend.state(),
                    "a module failure after readiness is recoverable for the owner");
            SurfaceSequence later = ProtosI190AFrontendProbe.recognize(context, frontend, "z: 1");
            assertTrue(ProtosI190AFrontendProbe.inert(later));
            frontend.close();
            assertEquals(ProtosI190AFrontend.State.CLOSED, frontend.state());
            assertTrue(frontend.innerClosedForTesting(), "closure is confirmed");
            assertFalse(frontend.retainsCompilerStateForTesting(), "closed owner releases compiler state");
            assertThrows(IllegalStateException.class,
                    () -> ProtosI190AFrontendProbe.recognize(context, frontend, "w"));
        }
    }

    // A10 -------------------------------------------------------------------------------------

    @Test
    void a10SelectedRoutesAreExplicit() throws Exception {
        ProtosI190AFrontend frontend = shared();
        sharedContext.eval(ProtosI190AFrontendProbe.polyglotSource(
                "Arrays: import(\"std:collections/array\")\nArrays.reverse([1, 2])[0]", "routes.protos"));
        List<ProtosI190AFrontend.Compilation> routes = frontend.compilationsSnapshot();
        for (ProtosI190AFrontend.Compilation compilation : routes) {
            if (compilation.route() == ProtosI190AFrontend.Route.SEED) {
                assertTrue(frontend.manifest().contains(compilation.identity()),
                        "only inventory sources use the seed route: " + compilation);
            }
        }
        assertTrue(routes.stream().anyMatch(c -> c.identity().equals("application:routes.protos")
                && c.route() == ProtosI190AFrontend.Route.GUEST), "ordinary source route");
        assertTrue(routes.stream().anyMatch(c -> c.identity().startsWith("application:")
                && c.identity().endsWith("collections/array/module.protos")
                && c.route() == ProtosI190AFrontend.Route.GUEST), "application module import route");
        assertFalse(routes.stream().anyMatch(c -> c.identity().startsWith("application:")
                && c.route() == ProtosI190AFrontend.Route.SEED), "application sources never use the seed");
    }
}
