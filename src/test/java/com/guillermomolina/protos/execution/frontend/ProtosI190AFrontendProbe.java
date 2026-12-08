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

import com.guillermomolina.protos.execution.bootstrap.generated.GeneratedFrontendSeed;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.TruffleSafepoint;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.SourceElement;
import com.oracle.truffle.api.debug.SuspensionFilter;

/**
 * Maintenance and acceptance probe of the production Protos compiler frontend, shared by JVM
 * acceptance (in-process or in a fresh JVM) and by the separate test-only Native executable
 * {@code protos-i190-a-probe}.
 *
 * <p>Usage: {@code ProtosI190AFrontendProbe <case> [arguments]}. Every line printed is {@code
 * PASS <case> <detail>}, {@code FAIL <case> <detail>} or {@code OBSERVED <case> <key>=<value>};
 * the exit status is nonzero when any {@code FAIL} line was printed. Observations never decide
 * acceptance. Cases that need an unpublished shared Object root must be the first operation of a
 * fresh process.
 *
 * <p>Cases: {@code bootstrap}, {@code self-parse}, {@code parity}, {@code embedding},
 * {@code isolation}, {@code regenerate <repository>}, {@code maintenance <repository>},
 * {@code close-idle}, {@code cancel-parse}, {@code cancel-init} (fresh process),
 * {@code root <scenario>} (fresh process), {@code absence} and {@code public-prepared}. Every
 * Context of the other cases uses the implicit Polyglot Engine, exactly as an ordinary
 * embedding. The {@code parity} phase uses inert typed canonical expectations captured
 * independently before the Java recognizer was retired.
 *
 * <p>{@code public-prepared} witnesses the admission of public Standard Library imports to
 * prepared code. Its first two owners share one explicit Engine, specifically so that the reuse
 * of one physical prepared executable across Contexts of one language instance can be observed;
 * an owner on its own implicit Engine is the independent control. Prepared execution is never
 * inferred from a correct guest result: the language-owned prepared groups are inspected
 * reflectively, in test code only, exactly as {@code ProtosPreparedBootstrapTest} does. The case
 * also covers guest module and error-state isolation with the program of {@code
 * ProtosSourceAnalysisModuleTest}, a non-inventory control, a selected external CoreRoot
 * library and the refusal of a damaged payload after a valid admission, through a temporary
 * test-only replacement of the owner's admission built from in-memory copies of the packaged
 * resources; packaged files are never changed.
 *
 * <p>Overlap and cancellation witnesses stop an actual recognition at a selected guest root with
 * a Truffle {@link DebuggerSession} armed for one thread; every wait is bounded and every
 * synchronization aid lives in this test code.
 */
public final class ProtosI190AFrontendProbe {
    static final String OBJECT = "protos/lib/core/Object.protos";
    static final String SEED_FILE =
            "src/build/java/com/guillermomolina/protos/execution/host/embedding/generated/"
                    + "GeneratedFrontendSeed.java";
    static final ProtosModuleKey SEED_EMITTER =
            ProtosModuleKey.source("std:source/internal/bootstrap/SeedEmitter.protos");
    static final List<String> ROOT_SCENARIOS = List.of(
            "packaged", "identical", "comments", "structural", "missing-object", "malformed-object",
            "changed-other", "invalid-core-root", "frozen-structural", "frozen-comments",
            "parse-only-invalid", "syntax-first");

    /** Bounded structural-parity corpus shared by JVM and Native acceptance. */
    static final List<String> PARITY_SOURCES = List.of(
            "",
            "   \t \r\n  ",
            "// line comment\n/* block\n comment */\nx",
            "a\n\nb\r\nc\rd; e",
            "été: 1\n𐐷: '😀'\ncafé.日()",
            "0x1F; 0b1010; 0o17; 1_000; 1.50; 2e3; 6.02e-23; 123456789012345678901234567890",
            "'a\\n\\t\\u{1F600}\\\\'; \"q\\\"\"; \"\"\"\n  triple\n    indented\n  \"\"\"",
            "p: { ...base; x: 1; y: 2 }\nq: animal { name: 'Rex' }\n{ ...a; ...b }",
            "f(a, b: 1, ...rest)\n(x, y: 2, ...more) => x\n[a, ...items, b]",
            "x => x * 2\n(a, b) => { a + b }\n() => {}\nx => y => x + y",
            "list.each() { item }\nf(a) { b }\nobj.method(1) { x => x }",
            "if(a) { b }\nif(a) { b } else { c }\nwhile(x < 10) { x = x + 1 }",
            "{ step() } until(done)\nfor(i in xs) { i }\nfor(i, 0, 10) { i }\nfor(i, 0, 10, 2) { i }",
            "match(v) { 0: 'zero'; Any: { other } }\n%{ k: v; 'a': 1 }",
            "super.init(a, b: 1)\nsuper.foo()",
            "^x\nreturn x + 1\nreturn (y)",
            "a.b.c(d)[e].f = g\nthis.x: 1\ncontext",
            "((((((((((((((((((((((((((((((x))))))))))))))))))))))))))))))",
            "f(",
            "a b",
            "a @",
            "'unterminated",
            "x: (",
            "{ a: 1",
            "/* unterminated");

    /** The acceptance contract this probe implements; the launcher rejects any other. */
    static final String CONTRACT =
            "protos-frontend-acceptance-4 production-route execution-gate-1 std-source-layout-1 historical-reference-1"
                    + " public-prepared-1";
    /** Bound of every wait inside an overlap or cancellation witness. */
    static final long WAIT_SECONDS = 120;

    /** Production recognizer classes that must be absent from the product artifact. */
    static final List<String> REMOVED_RECOGNIZERS = List.of(
            "com.guillermomolina.protos.lexer.ProtosLexer",
            "com.guillermomolina.protos.parser.ProtosParser",
            "com.guillermomolina.protos.parser.TokenCursor");

    private final List<String> out = new ArrayList<>();
    private final String name;

    private ProtosI190AFrontendProbe(String name) {
        this.name = name;
    }

    public static void main(String[] arguments) {
        if (arguments.length == 0) {
            System.out.println("FAIL usage missing case");
            System.exit(2);
        }
        if ("contract".equals(arguments[0])) {
            // Answered before any Engine, Context or Core exists.
            System.out.println("PROBE_CONTRACT=" + CONTRACT);
            System.exit(0);
        }
        List<String> lines;
        try {
            lines = run(arguments);
        } catch (Throwable failure) {
            lines = List.of("FAIL " + arguments[0] + " uncaught " + describe(failure));
        }
        lines.forEach(System.out::println);
        System.out.flush();
        System.exit(lines.stream().anyMatch(line -> line.startsWith("FAIL ")) ? 1 : 0);
    }

    /** Runs one case and answers its result lines. */
    static List<String> run(String... arguments) throws Exception {
        ProtosI190AFrontendProbe probe = new ProtosI190AFrontendProbe(arguments[0]);
        switch (arguments[0]) {
            case "bootstrap" -> probe.bootstrap();
            case "self-parse" -> probe.selfParse();
            case "parity" -> probe.parity();
            case "embedding" -> probe.embedding();
            case "isolation" -> probe.isolation();
            case "regenerate" -> probe.regenerate(Path.of(arguments[1]));
            case "maintenance" -> {
                probe.selfParse();
                probe.regenerate(Path.of(arguments[1]));
            }
            case "close-idle" -> probe.closeIdle();
            case "cancel-parse" -> probe.cancelParse();
            case "cancel-init" -> probe.cancelInit();
            case "root" -> probe.root(arguments[1]);
            case "absence" -> probe.absence();
            case "public-prepared" -> probe.publicPrepared();
            default -> probe.fail("unknown case " + arguments[0]);
        }
        return List.copyOf(probe.out);
    }

    static String describe(Throwable failure) {
        String message = failure.getMessage();
        return failure.getClass().getSimpleName() + (message == null ? "" : ": " + message.replace('\n', ' '));
    }

    static Context newContext(Map<String, String> options) {
        Context.Builder builder = Context.newBuilder(ProtosLanguage.ID);
        options.forEach(builder::option);
        return builder.build();
    }

    static Source polyglotSource(String text, String sourceName) {
        return Source.newBuilder(ProtosLanguage.ID, text, sourceName).buildLiteral();
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target);
                }
            }
        }
    }

    private void check(boolean condition, String detail) {
        out.add((condition ? "PASS " : "FAIL ") + name + " " + detail);
    }

    private void fail(String detail) {
        out.add("FAIL " + name + " " + detail);
    }

    private void observe(String key, Object value) {
        out.add("OBSERVED " + name + " " + key + "=" + value);
    }

    // Ordinary embedding -----------------------------------------------------------------------

    private void bootstrap() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            check(!owner.isReady() && !owner.isTerminal(), "the frontend is lazy");
            Value value = owner.context().eval(polyglotSource("1 + 2", "bootstrap.protos"));
            check(value.asLong() == 3, "ordinary evaluation compiles through the Protos frontend");
            check(owner.isReady(), "the first compilation made the owner ready: " + owner.failure());
            check(owner.inOwner(() -> !owner.owner().isCompilerContextForRuntime()),
                    "the requesting Context is not a compiler Context");
        }
    }

    private void embedding() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            Value parsed = owner.context().parse(polyglotSource("x: 40\nx + 2", "embedding.protos"));
            check(owner.isReady(), "Context.parse recognizes through the frontend");
            check(owner.owner().embeddedProcessOrNull() == null, "parsing establishes no Process");
            check(parsed.execute().asLong() == 42, "the parsed source executes");
            try {
                owner.context().parse(polyglotSource("f(", "broken.protos"));
                fail("a syntax error is reported");
            } catch (PolyglotException syntax) {
                check(syntax.isSyntaxError() && !syntax.isInternalError() && syntax.isIncompleteSource(),
                        "a syntax error is a source failure: " + describe(syntax));
            }
            check(owner.isReady(), "a source failure keeps the owner ready");
        }
    }

    /**
     * Stops the first entry of a guest root whose source name ends with {@code sourceSuffix} on
     * the armed thread, until released (or, when cancellable, until its Context is cancelled).
     */
    static final class Gate implements AutoCloseable {
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Throwable> observed = new AtomicReference<>();
        volatile Thread armed;
        private final DebuggerSession session;

        Gate(Context context, String sourceSuffix, boolean cancellable) {
            session = Debugger.find(context.getEngine()).startSession(event -> {
                        if (Thread.currentThread() != armed) {
                            return;
                        }
                        armed = null;
                        reached.countDown();
                        if (!cancellable) {
                            awaitLatch(release);
                            return;
                        }
                        try {
                            TruffleSafepoint.setBlockedThreadInterruptible(null, latch -> {
                                if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("gate was never cancelled");
                                }
                            }, release);
                        } catch (RuntimeException | Error cancelled) {
                            observed.set(cancelled);
                            throw cancelled;
                        }
                    }, SourceElement.ROOT);
            session.setSteppingFilter(SuspensionFilter.newBuilder()
                    .includeInternal(true)
                    .ignoreLanguageContextInitialization(false)
                    .sourceIs(source -> source.getName().endsWith(sourceSuffix))
                    .build());
        }

        void arm(Thread thread) {
            armed = thread;
            session.suspend(thread);
        }

        @Override
        public void close() {
            release.countDown();
            session.close();
        }
    }

    static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static boolean join(Thread thread) {
        try {
            thread.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return !thread.isAlive();
    }

    static boolean awaitCondition(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.onSpinWait();
        }
        return true;
    }

    private static Object outcome(java.util.function.Supplier<?> action) {
        try {
            return action.get();
        } catch (Throwable failed) {
            return failed;
        }
    }

    private void isolation() {
        try (ProtosFrontendTestOwner first = ProtosFrontendTestOwner.open();
                ProtosFrontendTestOwner second = ProtosFrontendTestOwner.open()) {
            SurfaceSequence a = first.recognize("a + 1");
            SurfaceSequence b = second.recognize("a + 1");
            check(first.frontend() != second.frontend(), "independent Contexts own independent frontends");
            check(a.equals(b) && a != b, "equal written trees are independent host values");

            AtomicReference<Object> active = new AtomicReference<>();
            AtomicReference<Object> queued = new AtomicReference<>();
            try (Gate gate = new Gate(first.context(), "ParserEngine.protos", false)) {
                Thread holder = new Thread(() -> {
                    gate.arm(Thread.currentThread());
                    active.set(outcome(() -> first.recognize("p + 1")));
                });
                holder.start();
                check(awaitLatch(gate.reached), "an admitted recognition of the first owner is active");
                check(second.recognize("q + 2").expressions().size() == 1,
                        "another owner progresses while the first owner recognizes");
                Thread contender = new Thread(() -> queued.set(outcome(() -> first.recognize("r + 3"))));
                contender.start();
                check(awaitCondition(() -> first.waitsForOwner(contender)),
                        "overlapping recognition of the same owner waits for its exclusion");
                check(queued.get() == null, "the overlapping recognition has not run");
                gate.release.countDown();
                check(join(holder) && join(contender), "both recognitions finished within the bound");
            }
            check(active.get() instanceof SurfaceSequence && queued.get() instanceof SurfaceSequence,
                    "both overlapping recognitions completed: " + active.get() + " " + queued.get());
            for (ProtosFrontendTestOwner owner : List.of(first, second)) {
                try {
                    owner.recognize("a b");
                    fail("syntax failure");
                } catch (ParseError expected) {
                    check(owner.isReady(), "a source failure poisons no owner");
                }
            }
            first.close();
            check(second.recognize("c").expressions().size() == 1, "closing one owner leaves the other usable");
        }
    }

    /** Ordinary close of an idle ready parent: a lifetime check, not a cancellation witness. */
    private void closeIdle() {
        ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open();
        owner.recognize("x");
        check(owner.isReady(), "ready before close");
        TruffleContext child = owner.privateContext();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread closer = new Thread(() -> {
            try {
                owner.context().close();
            } catch (Throwable failed) {
                failure.set(failed);
            }
        });
        closer.start();
        check(join(closer) && failure.get() == null,
                "the parent close completed without failure: " + failure.get());
        check(child.isClosed(), "the private compiler Context closed with its parent");
        check(owner.isTerminal() && !owner.retainsCompilerState(),
                "closing the parent releases compiler custody: " + owner.state());
        check(outcome(() -> owner.recognize("y")) instanceof IllegalStateException,
                "a closed owner recognizes nothing more");
    }

    /** Cancels the parent while one recognition is active at a selected guest root. */
    private void cancelParse() {
        ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open();
        owner.recognize("x");
        cancellationWitness(owner, owner.privateContext(), "ParserEngine.protos", "a + b");
    }

    /**
     * Cancels the first initialization of an owner while its private Context executes the
     * standard Object during root publication; needs a fresh process with an unpublished root.
     */
    private void cancelInit() {
        if (ProtosObjectValue.rootObject().isFrozen()) {
            fail("cancel-init requires a fresh process");
            return;
        }
        ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open();
        cancellationWitness(owner, null, "Object.protos", "x");
        check(!ProtosObjectValue.rootObject().isFrozen(), "no partially initialized root was published");
        try (ProtosFrontendTestOwner later = ProtosFrontendTestOwner.open()) {
            check(later.context().eval(polyglotSource("({}).init() !== null", "later.protos")).asBoolean(),
                    "a later ordinary bootstrap publishes the root");
        }
        check(ProtosObjectValue.rootObject().isFrozen(), "the shared root is fully frozen after publication");
    }

    private void cancellationWitness(
            ProtosFrontendTestOwner owner, TruffleContext readyChild, String sourceSuffix, String text) {
        AtomicReference<Object> recognized = new AtomicReference<>();
        AtomicReference<Throwable> cancelFailure = new AtomicReference<>();
        TruffleContext parent = owner.inOwner(
                () -> owner.owner().env().getContext());
        TruffleContext child = readyChild;
        try (Gate gate = new Gate(owner.context(), sourceSuffix, true)) {
            Thread recognizer = new Thread(() -> {
                gate.arm(Thread.currentThread());
                recognized.set(outcome(() -> owner.recognize(text)));
            });
            recognizer.start();
            check(awaitLatch(gate.reached), "the recognition reached the selected execution point " + sourceSuffix);
            if (child == null) {
                child = owner.privateContext();
            }
            Thread canceller = new Thread(() -> {
                try {
                    owner.context().close(true);
                } catch (Throwable failed) {
                    cancelFailure.set(failed);
                }
            });
            canceller.start();
            boolean finished = join(canceller) & join(recognizer);
            check(finished, "recognizer and canceller finished within the bound");
            check(cancelFailure.get() == null, "the canceller did not fail: " + cancelFailure.get());
            check(gate.observed.get() != null, "the active recognition observed the cancellation");
            Object result = recognized.get();
            check(result instanceof Throwable && !(result instanceof ParseError) && !(result instanceof LexicalError),
                    "the recognition ended by cancellation, not as a source diagnostic: " + result);
        }
        check(child != null && child.isClosed(), "the private compiler Context is closed");
        Object afterEval = outcome(
                () -> owner.context().eval(polyglotSource("1", "after.protos")));
        check(parent.isClosed() && rejectsClosedContext(afterEval),
                "the requesting Context is closed: " + afterEval);
        check(owner.isTerminal() && !owner.retainsCompilerState(),
                "compiler references are released: " + owner.state());
        Object afterRecognition = outcome(() -> owner.recognize("y"));
        check(parent.isClosed() && rejectsClosedContext(afterRecognition),
                "a cancelled owner recognizes nothing more: " + afterRecognition);
    }

    private static boolean rejectsClosedContext(Object result) {
        return result instanceof IllegalStateException
                || (result instanceof PolyglotException failure && failure.isCancelled());
    }

    // Inventory maintenance ------------------------------------------------------------------

    private void selfParse() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            int parsed = 0;
            int equal = 0;
            for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
                SurfaceSequence surface = owner.recognize(owner.trustedText(entry.identity()));
                parsed++;
                if (surface.equals(entry.factory().get())) {
                    equal++;
                } else {
                    fail("self-parse differs from the seed for " + entry.identity());
                }
            }
            check(parsed == owner.manifest().size() && parsed == equal,
                    "every inventory source self-parses to its seed tree (" + equal + "/" + parsed + ")");
        }
    }

    private void regenerate(Path repository) throws IOException {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            List<String> identities = owner.manifest();
            List<String> texts = new ArrayList<>();
            for (String identity : identities) {
                texts.add(owner.trustedText(identity));
            }
            owner.recognize("x");
            String regenerated = owner.withCompilerEntered(() -> {
                ProtosPrelude prelude = owner.preludeEntered();
                List<Object> identityValues = new ArrayList<>();
                List<Object> textValues = new ArrayList<>();
                for (int index = 0; index < identities.size(); index++) {
                    identityValues.add(new ProtosStringValue(identities.get(index)));
                    textValues.add(new ProtosStringValue(texts.get(index)));
                }
                Object emitted = owner.invokeEntered(SEED_EMITTER, "emit", List.of(
                        prelude.newArray(identityValues), prelude.newArray(textValues)));
                return emitted instanceof ProtosStringValue java ? java.value() : null;
            });
            String checkedIn = Files.readString(repository.resolve(SEED_FILE), StandardCharsets.UTF_8);
            check(checkedIn.equals(regenerated), "regeneration reproduces the checked-in seed exactly");
        }
    }

    // Differential parity ------------------------------------------------------------------------

    private record Outcome(String status, Object canonical) {}

    private static Outcome production(ProtosFrontendTestOwner owner, String text) {
        try {
            return new Outcome("OK", canonical(owner.recognize(text)));
        } catch (LexicalError lexical) {
            return new Outcome("LEXICAL", lexical.offset());
        } catch (ParseError syntax) {
            return new Outcome("SYNTAX", syntax.span());
        }
    }

    private static Object canonical(SurfaceSequence surface) {
        return new Canonicalizer().canonicalize(surface);
    }

    private void parity() {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            check(PARITY_SOURCES.size() == ProtosI190CanonicalReferences.COUNT,
                    "all 25 independent canonical cases are selected");
            for (int i = 0; i < PARITY_SOURCES.size(); i++) {
                String text = PARITY_SOURCES.get(i);
                ProtosI190CanonicalReferences.Expected captured = ProtosI190CanonicalReferences.at(i);
                if (!captured.source().equals(text)) {
                    fail("canonical reference source binding " + i);
                    continue;
                }
                Outcome expected = new Outcome(captured.status(), captured.canonical());
                Outcome actual = production(owner, text);
                check(expected.equals(actual), "parity " + text.replace('\n', ' ')
                        + " oracle=" + expected.status() + " production=" + actual.status());
            }
            check(owner.isReady(), "rejections keep the owner ready");
        }
    }

    // CoreRoot and standard Object compatibility --------------------------------------------

    /** One CoreRoot scenario in a fresh process with an unpublished root. */
    private void root(String scenario) throws Exception {
        if (ProtosObjectValue.rootObject().isFrozen()) {
            fail("root scenario requires a fresh process");
            return;
        }
        Path packagedCore;
        try (ProtosFrontendTestOwner probe = ProtosFrontendTestOwner.open()) {
            packagedCore = probe.trustedRoot().resolve("lib").resolve("core");
        }
        Path temporary = Files.createTempDirectory("protos-frontend-root-");
        Path core = temporary.resolve("core");
        copyTree(packagedCore, core);
        Path object = core.resolve("Object.protos");
        String text = Files.readString(object, StandardCharsets.UTF_8);
        String structural = text.replace("if(this === null) { block() } else { this }",
                "if(this === null) { block() } else { \"structurally-changed\" }");
        Map<String, String> selected = Map.of("protos.CoreRoot", core.toString());
        String program = "1.ifNull(() => 0)";
        switch (scenario) {
            case "packaged" -> expectValue(Map.of(), program, "packaged Core is accepted");
            case "identical" -> expectValue(selected, program, "an identical Object is accepted");
            case "comments" -> {
                Files.writeString(object, "// layout only\n" + text.replace("\n\n", "\n\n\n"),
                        StandardCharsets.UTF_8);
                expectValue(selected, program, "a comments/layout-only Object is accepted");
            }
            case "structural" -> {
                check(!structural.equals(text), "the structural fixture changes Object");
                Files.writeString(object, structural, StandardCharsets.UTF_8);
                expectFailure(selected, program, "incompatible", "a structurally different Object is refused");
            }
            case "missing-object" -> {
                Files.delete(object);
                expectFailure(selected, program, "Object.protos", "a missing Object.protos is refused");
            }
            case "malformed-object" -> {
                Files.writeString(object, text + "\n)(\n", StandardCharsets.UTF_8);
                expectFailure(selected, program, "", "a malformed Object.protos is refused");
            }
            case "changed-other" -> {
                Path other = core.resolve("Any.protos");
                Files.writeString(other, Files.readString(other, StandardCharsets.UTF_8) + "\n// changed\n",
                        StandardCharsets.UTF_8);
                expectValue(selected, program, "a changed non-Object Core source keeps its selected origin");
            }
            case "invalid-core-root" -> expectFailure(
                    Map.of("protos.CoreRoot", temporary.resolve("absent").toString()), program,
                    "CoreRoot", "an explicitly invalid CoreRoot is refused without fallback");
            case "frozen-structural" -> {
                expectValue(Map.of(), program, "the packaged Core publishes the root");
                Files.writeString(object, structural, StandardCharsets.UTF_8);
                expectFailure(selected, program, "incompatible",
                        "an incompatible Object is refused although the root is frozen");
            }
            case "frozen-comments" -> {
                expectValue(Map.of(), program, "the packaged Core publishes the root");
                Files.writeString(object, "// layout only\n" + text, StandardCharsets.UTF_8);
                expectValue(selected, program, "a layout-equivalent Object is accepted with a frozen root");
            }
            case "parse-only-invalid" -> {
                Files.writeString(object, structural, StandardCharsets.UTF_8);
                try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(selected)) {
                    owner.context().parse(polyglotSource(program, "parse-only.protos"));
                    check(owner.owner().embeddedProcessOrNull() == null,
                            "parse-only succeeds without bootstrap or Process");
                }
            }
            case "syntax-first" -> {
                Files.writeString(object, structural, StandardCharsets.UTF_8);
                expectFailure(selected, "f(", "", "a syntax failure precedes application bootstrap");
            }
            default -> fail("unknown root scenario " + scenario);
        }
    }

    private void expectValue(Map<String, String> options, String program, String detail) {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
            Value value = owner.context().eval(polyglotSource(program, "root.protos"));
            check(value.asLong() == 1, detail);
        } catch (PolyglotException failed) {
            fail(detail + ": " + describe(failed));
        }
    }

    private void expectFailure(Map<String, String> options, String program, String fragment, String detail) {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
            try {
                owner.context().eval(polyglotSource(program, "root.protos"));
                fail(detail + ": evaluation succeeded");
            } catch (PolyglotException failed) {
                observe("failure", describe(failed));
                check(String.valueOf(failed.getMessage()).contains(fragment)
                                && owner.owner().embeddedProcessOrNull() == null,
                        detail + " and no Process is established");
            }
        }
    }

    // Public prepared Standard Library ----------------------------------------------------------

    static final String LEXER_MODULE = "lib/source/lexer/module.protos";
    static final String PARSER_MODULE = "lib/source/parser/module.protos";
    static final String HIGHLIGHT_MODULE = "lib/source/highlight/module.protos";
    static final String BASE64URL_MODULE = "lib/text/base64url/module.protos";
    static final String BASE64URL_IDENTITY = "protos/" + BASE64URL_MODULE;

    /**
     * The guest program of {@code ProtosSourceAnalysisModuleTest} up to and including the
     * restoration of the original Lexer operation; each use appends one final expression.
     */
    static final String LEXER_REPLACEMENT = """
            Lexer: import("std:source/lexer")
            Parser: import("std:source/parser")
            Highlight: import("std:source/highlight")
            lexical: Lexer.LexicalError.handle(() => { Parser.parse("@"); false },
                (error) => { true })
            limited: Lexer.LexerLimitError.handle(() => {
                Highlight.runs("x", maxPieces: 1); false
            }, (error) => { true })
            parserLimited: Lexer.LexerLimitError.handle(() => {
                Parser.parse("x", maxPieces: 1); false
            }, (error) => { true })
            originalLex: Lexer.slotValue("lex")
            occurrence: Lexer.LexerLimitError { limit: "maxPieces"; maximum: 1 }
            Lexer.lex = (source, recover: false, maxScalars: 262144, maxPieces: 262145) => {
                occurrence.signal()
            }
            fromParser: Lexer.LexerLimitError.handle(() => { Parser.parse("x") },
                (error) => { error })
            fromHighlight: Lexer.LexerLimitError.handle(() => { Highlight.runs("x") },
                (error) => { error })
            Lexer.lex = originalLex
            """;

    /** One physical prepared group of a language: its entry target and admitted Source. */
    private record Prepared(
            RootCallTarget target, com.oracle.truffle.api.source.Source source, boolean sectionMatches) {}

    @FunctionalInterface
    private interface Witness {
        void run() throws Exception;
    }

    /** Runs one independent part; an unexpected throwable fails it without hiding later parts. */
    private void part(String label, Witness witness) {
        try {
            witness.run();
        } catch (Throwable failure) {
            fail(label + " uncaught " + describe(failure));
        }
    }

    private void publicPrepared() {
        part("shared-engine", this::sharedEnginePreparedReuse);
        part("selected-core-root", this::selectedCoreRootPrepared);
        part("damaged-payload", this::damagedPayloadAfterAdmission);
    }

    /**
     * The prepared group of the owner's language whose admitted Source is the physical file
     * {@code path} with the given internal flag, or {@code null}; the same test-only inspection
     * as {@code ProtosPreparedBootstrapTest.preparedTarget}.
     */
    @SuppressWarnings("unchecked")
    private static Prepared preparedGroup(ProtosFrontendTestOwner owner, Path path, boolean internal) {
        return owner.inOwner(() -> {
            try {
                Field field = ProtosLanguage.class.getDeclaredField("preparedCodeGroups");
                field.setAccessible(true);
                Map<ProtosPreparedCode, ProtosPreparedCode.LocalGroups> groups =
                        (Map<ProtosPreparedCode, ProtosPreparedCode.LocalGroups>)
                                field.get(owner.owner().languageForRuntime());
                for (var entry : groups.entrySet()) {
                    com.oracle.truffle.api.source.Source source = entry.getKey().source();
                    if (path.toAbsolutePath().normalize().toUri().equals(source.getURI())
                            && source.isInternal() == internal) {
                        var root = entry.getValue().entryRoot();
                        root.getRootNodes().ensureSourceInformation();
                        var section = root.getSourceSection();
                        return new Prepared(root.getCallTarget(), source,
                                section != null && source.equals(section.getSource()));
                    }
                }
                return null;
            } catch (ReflectiveOperationException unavailable) {
                throw new IllegalStateException(unavailable);
            }
        });
    }

    private static boolean evalBoolean(ProtosFrontendTestOwner owner, String text, String sourceName) {
        return owner.context().eval(polyglotSource(text, sourceName)).asBoolean();
    }

    private static CallTarget selectedTarget(
            ProtosFrontendTestOwner owner, String name) throws IOException {
        var resolver = new ProtosStandardLibraryModuleResolver(
                owner.trustedRoot().resolve("lib"));
        var module = resolver.loadSource(
                ProtosStandardLibraryModuleResolver.moduleKey(name));
        return owner.inOwner(() -> owner.owner().compileAdmittedSource(module));
    }

    /** A1, A2 and A3: two owners of one explicit Engine and an independent-Engine control. */
    private void sharedEnginePreparedReuse() throws IOException {
        try (Engine engine = Engine.create();
                ProtosFrontendTestOwner first = ProtosFrontendTestOwner.open(engine);
                ProtosFrontendTestOwner second = ProtosFrontendTestOwner.open(engine)) {
            check(first.context().eval(polyglotSource(
                            "Lexer: import(\"std:source/lexer\")\n"
                                    + "Lexer.preparedProbe: 41\n"
                                    + "Lexer.lex(\"a\").pieces.size()",
                            "first-public-import.protos")).asLong() == 2,
                    "the first owner imports and runs the public Lexer");
            check(evalBoolean(first, "import(\"std:source/lexer\") === import(\"std:source/lexer\") "
                            + "    && import(\"std:source/lexer\").preparedProbe == 41",
                            "repeated-public-import.protos"),
                    "repeated imports in one actor retain the existing module instance");
            check(!evalBoolean(second, "import(\"std:source/lexer\").hasSlot(\"preparedProbe\")",
                            "second-public-import.protos"),
                    "a public Lexer mutation in one owner does not reach the other owner");
            check(second.context().eval(polyglotSource("import(\"std:source/lexer\").lex(\"a\").pieces.size()",
                            "second-public-lex.protos")).asLong() == 2,
                    "the second owner imports and runs the public Lexer");
            check(first.withCompilerEntered(() -> !first.moduleEntered(ProtosCompilerFrontend.LEXER)
                            .hasLocalSlot("preparedProbe")),
                    "a public Lexer mutation does not reach the private compiler Lexer");

            Path lexer = first.trustedRoot().resolve(LEXER_MODULE);
            Prepared publicFirst = preparedGroup(first, lexer, false);
            Prepared publicSecond = preparedGroup(second, lexer, false);
            Prepared privateLexer = preparedGroup(first, lexer, true);
            check(publicFirst != null && publicSecond != null,
                    "both public Lexer imports have physical prepared groups");
            CallTarget selectedFirst = selectedTarget(first, "source/lexer");
            CallTarget selectedSecond = selectedTarget(second, "source/lexer");
            check(publicFirst != null && publicSecond != null
                            && publicFirst.target() == publicSecond.target()
                            && selectedFirst == publicFirst.target()
                            && selectedSecond == publicSecond.target(),
                    "both owners of the shared Engine reuse one public prepared RootCallTarget");
            check(privateLexer != null, "the private compiler Lexer has its prepared target");
            check(privateLexer != null && publicFirst != null && privateLexer.target() != publicFirst.target(),
                    "the private compiler target is distinct from the public target");
            check(publicFirst != null && !publicFirst.source().isInternal()
                            && lexer.toAbsolutePath().normalize().toUri().equals(publicFirst.source().getURI()),
                    "the public prepared Source has the physical Lexer URI and is not internal");
            check(privateLexer != null && privateLexer.source().isInternal(),
                    "the private compiler Source remains internal");
            check(publicFirst != null && publicSecond != null && privateLexer != null
                            && publicFirst.sectionMatches() && publicSecond.sectionMatches()
                            && privateLexer.sectionMatches(),
                    "every prepared root source section retains its admitted Source");

            try (ProtosFrontendTestOwner independent = ProtosFrontendTestOwner.open()) {
                check(independent.context().eval(polyglotSource(
                                "import(\"std:source/lexer\").lex(\"a\").pieces.size()",
                                "independent-public-lex.protos")).asLong() == 2,
                        "an owner of an independent Engine imports and runs the public Lexer");
                Prepared other = preparedGroup(independent, independent.trustedRoot().resolve(LEXER_MODULE), false);
                check(other != null && publicFirst != null
                                && selectedTarget(independent, "source/lexer") == other.target()
                                && other.target() != publicFirst.target(),
                        "an independent Engine does not reuse the shared Engine's prepared target");
            }

            for (ProtosFrontendTestOwner owner : List.of(first, second)) {
                check(evalBoolean(owner, LEXER_REPLACEMENT + "lexical && limited && parserLimited\n",
                                "lexer-errors.protos"),
                        "public Lexer, Parser and Highlight report the importing Lexer error families");
                check(evalBoolean(owner, LEXER_REPLACEMENT + "fromParser === occurrence\n",
                                "parser-replacement.protos"),
                        "public Parser observes the replaced Lexer operation and its error identity");
                check(evalBoolean(owner, LEXER_REPLACEMENT + "fromHighlight === occurrence\n",
                                "highlight-replacement.protos"),
                        "public Highlight observes the replaced Lexer operation and its error identity");
                check(evalBoolean(owner, LEXER_REPLACEMENT + "Lexer.slotValue(\"lex\") === originalLex\n",
                                "lexer-restoration.protos"),
                        "the original public Lexer operation is restored");
                check(evalBoolean(owner, "import(\"std:source/lexer\").lex(\"a\").pieces.size() == 2 "
                                + "    && import(\"std:source/parser\").parse(\"x + 1\") !== null",
                                "restored-public-use.protos"),
                        "the restored public Lexer and Parser remain usable");
            }
            check(first.withCompilerEntered(() -> !first.moduleEntered(ProtosCompilerFrontend.LEXER)
                            .hasLocalSlot("preparedProbe")),
                    "the private compiler Lexer stays unaffected by public mutations");

            Path parser = first.trustedRoot().resolve(PARSER_MODULE);
            Prepared parserFirst = preparedGroup(first, parser, false);
            Prepared parserSecond = preparedGroup(second, parser, false);
            check(parserFirst != null && parserSecond != null
                            && parserFirst.target() == parserSecond.target()
                            && selectedTarget(first, "source/parser") == parserFirst.target()
                            && selectedTarget(second, "source/parser") == parserSecond.target(),
                    "the public Parser import reuses one shared prepared target");
            check(evalBoolean(first, "import(\"std:source/highlight\").runs(\"a + b\").runs.size() > 0",
                            "public-highlight.protos"),
                    "the public Highlight import executes");
            Path highlight = first.trustedRoot().resolve(HIGHLIGHT_MODULE);
            check(preparedGroup(first, highlight, false) == null && preparedGroup(first, highlight, true) == null
                            && preparedGroup(second, highlight, false) == null,
                    "the non-inventory Highlight module initializer has no prepared group");
        }
    }

    /** A4: a selected external CoreRoot library, identical and then changed. */
    private void selectedCoreRootPrepared() throws IOException {
        Path temporary = Files.createTempDirectory("protos-public-prepared-");
        try {
            Path packagedRoot;
            String characters;
            try (ProtosFrontendTestOwner probe = ProtosFrontendTestOwner.open()) {
                packagedRoot = probe.trustedRoot();
                characters = probe.trustedText(BASE64URL_IDENTITY);
            }
            Path core = temporary.resolve("lib").resolve("core");
            copyTree(packagedRoot.resolve("lib").resolve("core"), core);
            Path module = temporary.resolve(BASE64URL_MODULE);
            Files.createDirectories(module.getParent());
            Files.writeString(module, characters, StandardCharsets.UTF_8);
            Path packaged = packagedRoot.resolve(BASE64URL_MODULE);
            Map<String, String> options = Map.of("protos.CoreRoot", core.toString());

            try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
                check(evalBoolean(owner, "import(\"std:text/base64url\").hasSlot(\"encode\")",
                                "identical-library.protos"),
                        "the identical selected external Base64url import executes");
                Prepared external = preparedGroup(owner, module, false);
                check(external != null, "the identical selected external Base64url source acquires prepared code");
                check(external != null && external.sectionMatches()
                                && module.toAbsolutePath().normalize().toUri().equals(external.source().getURI()),
                        "the prepared group's Source identifies the selected external file");
                check(preparedGroup(owner, packaged, false) == null,
                        "no public prepared group identifies the packaged Base64url file");
            }

            Files.writeString(module, characters + "\nthis.preparedAdmissionMarker: 41\n", StandardCharsets.UTF_8);
            try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open(options)) {
                check(owner.context().eval(polyglotSource("import(\"std:text/base64url\").preparedAdmissionMarker",
                                "changed-library.protos")).asLong() == 41,
                        "the changed external Base64url import exposes its marker");
                check(preparedGroup(owner, module, false) == null && preparedGroup(owner, packaged, false) == null,
                        "the changed external Base64url source acquires no prepared group");
                check(owner.isReady(), "the owner remains ready after importing the changed external source: "
                        + owner.failure());
            }
        } finally {
            deleteTree(temporary);
        }
    }

    /** A5: a damaged payload is refused even after the valid executable was admitted and cached. */
    private void damagedPayloadAfterAdmission() throws Exception {
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            check(owner.context().eval(polyglotSource("1", "prepared-admission-owner.protos")).asLong() == 1
                            && owner.isReady(),
                    "the admission owner is ready: " + owner.failure());
            Path root = owner.trustedRoot();
            var resolver = new ProtosStandardLibraryModuleResolver(root.resolve("lib"));
            var module = resolver.loadSource(ProtosStandardLibraryModuleResolver.moduleKey("text/base64url"));
            CallTarget warmed = owner.inOwner(() -> owner.owner().compileAdmittedSource(module));
            Prepared valid = preparedGroup(owner, root.resolve(BASE64URL_MODULE), false);
            check(warmed != null && valid != null && warmed == valid.target(),
                    "the valid public Base64url prepared executable is admitted and cached first");

            Map<String, byte[]> artifact = packagedArtifact();
            String payload = index(artifact).lines()
                    .filter(line -> line.startsWith("source ") && line.split(" ")[2].equals(BASE64URL_IDENTITY))
                    .map(line -> line.split(" ")[4])
                    .findFirst().orElse(null);
            check(payload != null && artifact.containsKey(payload),
                    "the Base64url payload is located by its source identity");
            if (payload == null || !artifact.containsKey(payload)) {
                return;
            }
            Map<String, byte[]> corrupt = new HashMap<>(artifact);
            byte[] bytes = corrupt.get(payload).clone();
            bytes[bytes.length - 1] ^= 1;
            corrupt.put(payload, bytes);
            Map<String, byte[]> missing = new HashMap<>(artifact);
            missing.remove(payload);

            Field field = ProtosCompilerFrontend.class.getDeclaredField("admission");
            field.setAccessible(true);
            Object original = field.get(owner.frontend());
            try {
                for (Map<String, byte[]> invalid : List.of(corrupt, missing)) {
                    field.set(owner.frontend(), ProtosCompilerFrontend.PreparedAdmission.admit(root, resources(invalid)));
                    Object result = outcome(() -> owner.inOwner(() -> owner.owner().compileAdmittedSource(module)));
                    String expected = invalid == corrupt
                            ? "prepared bootstrap payload differs from its digest"
                            : "missing prepared bootstrap payload";
                    String label = invalid == corrupt
                            ? "a corrupt payload fails with its digest diagnostic after admission"
                            : "an absent payload fails with its missing-payload diagnostic after admission";
                    String seen = result instanceof Throwable thrown ? describe(thrown) : String.valueOf(result);
                    check(result instanceof IllegalStateException failure
                                    && String.valueOf(failure.getMessage()).contains(expected),
                            label + ": " + seen);
                }
            } finally {
                field.set(owner.frontend(), original);
            }
            check(field.get(owner.frontend()) == original, "the original admission is restored");
            Object restored = outcome(() -> owner.inOwner(() -> owner.owner().compileAdmittedSource(module)));
            check(warmed != null && restored == warmed,
                    "the intact admission remains usable after restoration: "
                            + (restored instanceof Throwable thrown ? describe(thrown) : "ok"));
            check(evalBoolean(owner, "import(\"std:text/base64url\").hasSlot(\"encode\")",
                            "restored-admission-import.protos"),
                    "a public Base64url import succeeds after restoration");
        }
    }

    /** The packaged artifact as a private in-memory fixture, by flat resource name. */
    private static Map<String, byte[]> packagedArtifact() throws IOException {
        Map<String, byte[]> resources = new HashMap<>();
        for (String name : List.of("index", "index.sha256", "graalvm")) {
            resources.put(name, packaged(name));
        }
        for (String line : new String(resources.get("index"), StandardCharsets.UTF_8).split("\n")) {
            String[] fields = line.split(" ");
            if (fields[0].equals("source")) {
                resources.put(fields[4], packaged(fields[4]));
            } else if (fields[0].equals("object-projection")) {
                resources.put(fields[3], packaged(fields[3]));
            }
        }
        return resources;
    }

    private static byte[] packaged(String name) throws IOException {
        try (InputStream in = ProtosCompilerFrontend.class.getResourceAsStream(
                ProtosCompilerFrontend.PreparedAdmission.RESOURCES + name)) {
            if (in == null) {
                throw new IOException("missing packaged prepared resource " + name);
            }
            return in.readAllBytes();
        }
    }

    private static String index(Map<String, byte[]> artifact) {
        return new String(artifact.get("index"), StandardCharsets.UTF_8);
    }

    private static Function<String, byte[]> resources(Map<String, byte[]> artifact) {
        return name -> artifact.get(name) == null ? null : artifact.get(name).clone();
    }

    static void deleteTree(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    // Production artifact --------------------------------------------------------------------

    private void absence() {
        for (String removed : REMOVED_RECOGNIZERS) {
            boolean absent;
            try {
                Class.forName(removed, false, ProtosLanguage.class.getClassLoader());
                absent = false;
            } catch (ClassNotFoundException expected) {
                absent = true;
            }
            check(absent, "no handwritten recognizer is loadable " + removed);
        }
        try (ProtosFrontendTestOwner owner = ProtosFrontendTestOwner.open()) {
            Value parsed = owner.context().parse(polyglotSource(
                    "Arrays: import(\"std:collections/array\")\nArrays.reverse([1, 2, 3])[0]", "absence.protos"));
            check(parsed.execute().asLong() == 3,
                    "Core, application source and module imports compile through the Protos frontend");
        }
    }
}
