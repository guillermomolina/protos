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

import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;

/**
 * I190-A acceptance probe: the same candidate witnesses for JVM acceptance (in-process or in a
 * fresh JVM) and for the separate test-only Native executable {@code protos-i190-a-probe}.
 *
 * <p>Usage: {@code ProtosI190AFrontendProbe <case> [arguments]}. Every line printed is {@code
 * PASS <case> <detail>}, {@code FAIL <case> <detail>} or {@code OBSERVED <case> <key>=<value>};
 * the exit status is nonzero when any {@code FAIL} line was printed. Observations record
 * feasibility evidence (for example a baseline/candidate compatibility difference) and never
 * decide acceptance. Cases that need an unpublished shared Object root must be the first
 * operation of a fresh process.
 *
 * <p>Cases: {@code bootstrap}, {@code self-parse}, {@code parity}, {@code embedding},
 * {@code isolation}, {@code regenerate <repository>}, {@code cancel-parse}, {@code cancel-init},
 * {@code cancel-root}, {@code root <scenario> <baseline|candidate>}, {@code poison}, and the
 * explicitly selected exhaustive maintenance case {@code maintenance <repository>}, which runs
 * the self-parse and regeneration witnesses over one initialized owner (the individual cases
 * stay available for isolated diagnosis).
 *
 * <p>Engine selection: by default every Context uses the implicit Polyglot Engine, exactly as an
 * ordinary embedding. Only the explicitly selected diagnostic mode {@code
 * -Dprotos.i190a.explicitEngine=true} shares one explicit Engine for the process; its result is a
 * diagnostic and never substitutes for implicit-Engine acceptance.
 */
public final class ProtosI190AFrontendProbe {
    static final String OBJECT = "protos/lib/core/Object.protos";
    static final String UNICODE_DATA = "protos/lib/source/internal/UnicodeData.protos";
    static final String SEED_FILE =
            "src/main/java/com/guillermomolina/protos/execution/host/embedding/generated/"
                    + "GeneratedFrontendSeed.java";
    static final List<String> ROOT_SCENARIOS = List.of(
            "compiler-first", "application-first", "identical", "comments", "structural",
            "missing", "malformed", "independent", "close-first-owner");

    /** Bounded structural-parity corpus shared by JVM and Native acceptance. */
    static final List<String> PARITY_SOURCES = List.of(
            "",
            "   \t \r\n  ",
            "// line comment\n/* block\n comment */\nx",
            "a\n\nb\r\nc\rd; e",
            "été: 1\n𐐷: '😀'\ncafé.日()",
            "0x1F; 0b1010; 0o17; 1_000; 1.50; 2e3; 6.02e-23; 123456789012345678901234567890",
            "'a\\n\\t\\u{1F600}\\\\'; \"q\\\"\"; \"\"\"\n  triple\n    indented\n  \"\"\"",
            "'\\u{5C}u0041'; \"\\\\u0041\"",
            "p: { ...base; x: 1; y: 2 }\nq: animal { name: 'Rex' }\n{ ...a; ...b }",
            "f(a, b: 1, ...rest)\n(x, y: 2, ...more) => x\n[a, ...items, b]",
            "x => x * 2\n(a, b) => { a + b }\n() => {}\nx => y => x + y",
            "list.each() { item }\nf(a) { b }\nobj.method(1) { x => x }",
            "if(a) { b }\nif(a) { b } else { c }\nwhile(x < 10) { x = x + 1 }",
            "{ step() } until(done)\nfor(i in xs) { i }\nfor(i, 0, 10) { i }\nfor(i, 0, 10, 2) { i }",
            "match(v) { 0: 'zero'; Any: { other } }\n%{ k: v; 'a': 1 }",
            "super.init(a, b: 1)\nsuper.foo()",
            "(a, b): pair\n(x, y, z): triple()",
            "^x\nreturn x + 1\nreturn (y)",
            "a.b.c(d)[e].f = g\nthis.x: 1\ncontext",
            "-a; !b; ~c; a ** b",
            "((((((((((((((((((((((((((((((x))))))))))))))))))))))))))))))",
            "a + b * c - d / e % f << g >> h & i | j ~ k && l || m == n != o < p <= q > r >= s",
            "f(",
            "a b",
            "a @",
            "'unterminated",
            "x: (",
            "{ a: 1",
            "/* unterminated");

    /** Explicitly selected test-only diagnostic: one explicit Engine for the whole process. */
    static final String EXPLICIT_ENGINE = "protos.i190a.explicitEngine";

    /**
     * The acceptance contract this probe implements: the combined maintenance case, the
     * strengthened cancellation witnesses, the reference-release witnesses and the Standard
     * Library {@code std:source} bootstrap layout. The launcher rejects executables answering
     * any other contract before running acceptance.
     */
    static final String CONTRACT =
            "i190-a-acceptance-3 maintenance cancellation-witness-3 reference-release-1 bounded-isolation"
                    + " std-source-layout-1";
    /** Bound of every wait inside a cancellation witness. */
    static final long WITNESS_WAIT_MILLIS = 120_000;

    private static Engine diagnosticEngine;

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
        try (Engine engine = Boolean.getBoolean(EXPLICIT_ENGINE)
                ? Engine.newBuilder().build() : null) {
            diagnosticEngine = engine;
            System.out.println("OBSERVED engine mode="
                    + (engine == null ? "implicit" : "explicit"));
            lines = run(arguments);
        } catch (Throwable failure) {
            lines = List.of("FAIL " + arguments[0] + " uncaught " + describe(failure));
        } finally {
            // The diagnostic Engine belongs to the scope above only.
            diagnosticEngine = null;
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
            case "parity" -> probe.parity(PARITY_SOURCES);
            case "embedding" -> probe.embedding();
            case "isolation" -> probe.isolation();
            case "regenerate" -> probe.regenerate(Path.of(arguments[1]));
            case "maintenance" -> probe.maintenance(Path.of(arguments[1]));
            case "cancel-parse" -> probe.cancelParse();
            case "cancel-init" -> probe.cancelInit(
                    arguments.length > 1 ? arguments[1] : "protos/lib/source/internal/Unicode.protos",
                    !(arguments.length > 2 && "no-retry".equals(arguments[2])));
            case "cancel-root" -> probe.cancelRoot();
            case "root" -> probe.root(arguments[1], arguments[2]);
            case "poison" -> probe.poison();
            default -> probe.fail("unknown case " + arguments[0]);
        }
        return List.copyOf(probe.out);
    }

    /**
     * A04 over an explicit bounded corpus with an already initialized owner of {@code context}
     * (the JVM suite adds the I189 fixtures and shares its owner).
     */
    static List<String> runParity(Context context, ProtosI190AFrontend frontend, List<String> sources) {
        ProtosI190AFrontendProbe probe = new ProtosI190AFrontendProbe("parity");
        probe.parityWitness(context, frontend, sources);
        return List.copyOf(probe.out);
    }

    // Result lines ---------------------------------------------------------------------------

    private void check(boolean condition, String detail) {
        out.add((condition ? "PASS " : "FAIL ") + name + " " + detail);
    }

    private void fail(String detail) {
        check(false, detail);
    }

    private void observe(String key, Object value) {
        out.add("OBSERVED " + name + " " + key + "=" + String.valueOf(value).replace('\n', ' '));
    }

    static String describe(Throwable failure) {
        String message = failure.getMessage();
        return failure.getClass().getSimpleName()
                + (message == null ? "" : ":" + message.lines().findFirst().orElse(""));
    }

    // Shared helpers -------------------------------------------------------------------------

    static Context newContext(Map<String, String> options) {
        return newContext(options, diagnosticEngine);
    }

    static Context newContext(Map<String, String> options, Engine engine) {
        Context.Builder builder = Context.newBuilder(ProtosLanguage.ID)
                .out(OutputStream.nullOutputStream())
                .err(OutputStream.nullOutputStream());
        if (engine != null) {
            builder.engine(engine);
        }
        options.forEach(builder::option);
        return builder.build();
    }

    static org.graalvm.polyglot.Source polyglotSource(String text, String sourceName) {
        return org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, text, sourceName)
                .cached(false)
                .buildLiteral();
    }

    static com.oracle.truffle.api.source.Source truffleSource(String text, String sourceName) {
        return com.oracle.truffle.api.source.Source.newBuilder(ProtosLanguage.ID, text, sourceName)
                .cached(false)
                .build();
    }

    static ProtosLanguageContext languageContext(Context context) {
        context.initialize(ProtosLanguage.ID);
        context.enter();
        try {
            return ProtosLanguageContext.current();
        } finally {
            context.leave();
        }
    }

    /** Recognizes {@code text} with the candidate owner while its Context is entered. */
    static SurfaceSequence recognize(Context context, ProtosI190AFrontend frontend, String text) {
        context.enter();
        try {
            return frontend.recognize(truffleSource(text, "probe.protos"));
        } finally {
            context.leave();
        }
    }

    /** The unpacked packaged trusted root, through the existing internal-resource mechanism. */
    static Path packagedRoot() throws IOException {
        try (Context context = newContext(Map.of())) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                return ProtosCoreResource.unpackedRootForRuntime(ProtosLanguageContext.current().env());
            } finally {
                context.leave();
            }
        }
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.sorted(Comparator.naturalOrder()).toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target);
                }
            }
        }
    }

    static Set<String> seededIdentities(ProtosI190AFrontend frontend) {
        Set<String> seeded = new LinkedHashSet<>();
        for (ProtosI190AFrontend.Compilation compilation : frontend.compilationsSnapshot()) {
            if (compilation.route() == ProtosI190AFrontend.Route.SEED) {
                seeded.add(compilation.identity());
            }
        }
        return seeded;
    }

    /** Whether a projected tree reaches only inert host values (no guest object). */
    static boolean inert(Object root) {
        if (root == null) {
            return true;
        }
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            Object value = pending.pop();
            if (value == null || value instanceof String || value instanceof Boolean
                    || value instanceof Number || value instanceof Enum<?>) {
                continue;
            }
            if (value instanceof Optional<?> optional) {
                optional.ifPresent(pending::push);
            } else if (value instanceof Collection<?> collection) {
                for (Object element : collection) {
                    if (element != null) {
                        pending.push(element);
                    }
                }
            } else if (value instanceof Record record
                    && (record.getClass().getName().startsWith("com.guillermomolina.protos.parser.ast.")
                            || record.getClass().getName().startsWith("com.guillermomolina.protos.source."))) {
                for (RecordComponent component : record.getClass().getRecordComponents()) {
                    try {
                        Object member = component.getAccessor().invoke(record);
                        if (member != null) {
                            pending.push(member);
                        }
                    } catch (ReflectiveOperationException inaccessible) {
                        return false;
                    }
                }
            } else {
                return false;
            }
        }
        return true;
    }

    // A01 -------------------------------------------------------------------------------------

    private void bootstrap() throws Exception {
        boolean rootPublished = ProtosObjectValue.rootObject().isFrozen();
        observe("rootPublishedBefore", rootPublished);
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            context.getBindings(ProtosLanguage.ID);
            check(frontend.state() == ProtosI190AFrontend.State.UNINITIALIZED,
                    "context creation and scope queries do not initialize the frontend");
            Value parsed = context.parse(polyglotSource("x: 1 + 2\nx * 2", "bootstrap.protos"));
            check(frontend.state() == ProtosI190AFrontend.State.READY, "first parse initializes");
            Set<String> expected = new LinkedHashSet<>(frontend.manifest());
            if (rootPublished) {
                expected.remove(OBJECT);
            }
            Set<String> seeded = seededIdentities(frontend);
            Set<String> missing = new LinkedHashSet<>(expected);
            missing.removeAll(seeded);
            Set<String> unexpected = new LinkedHashSet<>(seeded);
            unexpected.removeAll(expected);
            check(missing.isEmpty() && unexpected.isEmpty(),
                    "seed closure is exactly the inventory missing=" + missing + " unexpected=" + unexpected);
            check(frontend.admissionFailures.isEmpty(), "no admission failure " + frontend.admissionFailures);
            check(frontend.manifest().containsAll(frontend.modulesLoaded),
                    "every initialized dependency is an inventory source " + frontend.modulesLoaded);
            check(frontend.manifest().size() == 68, "inventory size " + frontend.manifest().size());
            observe("seededSources", seeded.size());
            observe("initializedModules", new LinkedHashSet<>(frontend.modulesLoaded));
            boolean hashesMatch = true;
            for (String identity : frontend.manifest()) {
                String actual = ProtosI190AFrontend.sha256(
                        Files.readAllBytes(frontend.trustedRoot().resolve(identity.substring(7))));
                hashesMatch &= actual.equals(frontend.seedEntry(identity).sha256());
            }
            check(hashesMatch, "seed hashes equal the exact packaged source bytes");
            check(frontend.innerContextsCreated.get() == 1 && frontend.coreBootstraps.get() == 1,
                    "one compiler Context and one Core bootstrap");
            check(frontend.enteredDetectionWitness(),
                    "currentIfEnteredForRuntime detects the entered inner compiler Context");
            ProtosLanguageContext compiler = frontend.compilerContextForTesting();
            check(compiler.isCompilerContextForRuntime() && !frontend.ownerForTesting().isCompilerContextForRuntime(),
                    "only the private Context is a compiler Context");
            check(compiler.numericFactoryPreludeForRuntime() == frontend.compilerPreludeForTesting(),
                    "compiler numeric factory is the compiler Prelude");
            check(ProtosObjectValue.rootObject().isFrozen(), "shared root is published frozen");
            check(frontend.ownerForTesting().embeddedProcessOrNull() == null,
                    "parse-only creates no application Process");
            Value result = parsed.execute();
            check(result.fitsInLong() && result.asLong() == 6, "parsed program executes: " + result);
            boolean seedBeforeGuest = true;
            boolean guestSeen = false;
            for (ProtosI190AFrontend.Compilation compilation : frontend.compilationsSnapshot()) {
                guestSeen |= compilation.route() == ProtosI190AFrontend.Route.GUEST;
                seedBeforeGuest &= !(guestSeen && compilation.route() == ProtosI190AFrontend.Route.SEED);
            }
            check(seedBeforeGuest, "no seed compilation after readiness");
            check(frontend.compilationsSnapshot().contains(new ProtosI190AFrontend.Compilation(
                            "application:bootstrap.protos", ProtosI190AFrontend.Route.GUEST)),
                    "the application source is recognized by the Protos parser");
            observe("guestParses", frontend.guestParses.get());
        }
    }

    // A02 -------------------------------------------------------------------------------------

    private void selfParse() throws Exception {
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            recognize(context, frontend, "x");
            selfParseWitness(frontend);
        }
    }

    /** A02 body over an already initialized owner. */
    private void selfParseWitness(ProtosI190AFrontend frontend) {
        int parsed = 0;
        for (String identity : frontend.manifest()) {
            ProtosI190AFrontend.SelfParse result =
                    frontend.selfParse(frontend.trustedText(identity), identity);
            boolean seedEqual = result.surface().equals(frontend.seedEntry(identity).factory().get());
            check(result.guestRecords() && "Program".equals(result.rootKind()) && seedEqual,
                    "self-parse " + identity + " guest=" + result.guestRecords() + " seedEqual=" + seedEqual);
            parsed++;
        }
        check(parsed == frontend.manifest().size(), "every inventory source parsed, UnicodeData included");
    }

    // Exhaustive maintenance (A02 + A03) --------------------------------------------------------

    /**
     * Runs the exhaustive self-parse and regeneration witnesses over one initialized owner. Only
     * scenarios that need no unpublished process-wide Object root are combined here.
     */
    private void maintenance(Path repository) throws Exception {
        String checkedIn = Files.readString(repository.resolve(SEED_FILE), StandardCharsets.UTF_8);
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            recognize(context, frontend, "x");
            selfParseWitness(frontend);
            regenerateWitness(frontend, checkedIn);
            check(frontend.innerContextsCreated.get() == 1 && frontend.coreBootstraps.get() == 1,
                    "both witnesses used one initialized frontend");
        }
    }

    // A04 -------------------------------------------------------------------------------------

    /** Outcome of one frontend: an accepted tree or a classified rejection. */
    record Outcome(String family, SurfaceSequence surface, Object diagnostic) {}

    static Outcome baseline(String text) {
        try {
            return new Outcome("OK", new ProtosParser(text).parseProgram(), null);
        } catch (ProtosLexer.LexicalError lexical) {
            return new Outcome("LEXICAL", null, lexical.offset().orElse(-1));
        } catch (ParseError syntax) {
            return new Outcome("SYNTAX", null, syntax.isUnexpectedEndOfSource());
        }
    }

    static Outcome candidate(Context context, ProtosI190AFrontend frontend, String text) {
        try {
            return new Outcome("OK", recognize(context, frontend, text), null);
        } catch (ProtosLexer.LexicalError lexical) {
            return new Outcome("LEXICAL", null, lexical.offset().orElse(-1));
        } catch (ParseError syntax) {
            return new Outcome("SYNTAX", null, syntax.isUnexpectedEndOfSource());
        } catch (ProtosI190AFrontend.ResourceLimitException limit) {
            return new Outcome("LIMIT", null, limit.limit());
        }
    }

    void parity(List<String> sources) throws Exception {
        try (Context context = newContext(Map.of())) {
            parityWitness(context, ProtosI190AFrontend.installOn(context), sources);
        }
    }

    /** A04 body over the owner of {@code context}. */
    private void parityWitness(Context context, ProtosI190AFrontend frontend, List<String> sources) {
        int index = 0;
        for (String text : sources) {
            compare(context, frontend, index++, text);
        }
        // Exact candidate diagnostics fixed by the Protos parser contract.
        check(candidateSyntax(context, frontend, "f(", true, 2, 2), "unexpected EOF located");
        check(candidateSyntax(context, frontend, "a b", false, 2, 3), "unexpected token located");
        Outcome lexical = candidate(context, frontend, "a @");
        check("LEXICAL".equals(lexical.family()) && Integer.valueOf(2).equals(lexical.diagnostic()),
                "lexical failure located " + lexical);
        String boundary = "x".repeat(300_000);
        Outcome large = candidate(context, frontend, boundary);
        check("OK".equals(large.family()),
                "no new maximum source size: " + boundary.length() + " scalars accepted");
        check(frontend.state() == ProtosI190AFrontend.State.READY, "rejections keep the owner ready");
        check(context.eval(polyglotSource("40 + 2", "after.protos")).asLong() == 42,
                "candidate-compiled program executes after rejections");
    }

    private boolean candidateSyntax(
            Context context, ProtosI190AFrontend frontend, String text, boolean eof, int start, int end) {
        try {
            recognize(context, frontend, text);
            return false;
        } catch (ParseError syntax) {
            return syntax.isUnexpectedEndOfSource() == eof
                    && syntax.span().startOffset() == start
                    && syntax.span().endOffset() == end;
        }
    }

    private void compare(Context context, ProtosI190AFrontend frontend, int index, String text) {
        Outcome expected = baseline(text);
        Outcome actual = candidate(context, frontend, text);
        String label = "parity " + index;
        if (!expected.family().equals(actual.family())) {
            fail(label + " family baseline=" + expected.family() + " candidate=" + actual.family());
            return;
        }
        if (!"OK".equals(expected.family())) {
            check(true, label + " both " + expected.family());
            if (!expected.diagnostic().equals(actual.diagnostic())) {
                observe(label + ".diagnostic", "baseline=" + expected.diagnostic()
                        + " candidate=" + actual.diagnostic());
            }
            return;
        }
        boolean surfaceEqual = expected.surface().equals(actual.surface());
        Object baselineCanonical = canonical(expected.surface());
        Object candidateCanonical = canonical(actual.surface());
        boolean canonicalEqual = baselineCanonical.equals(candidateCanonical);
        check(surfaceEqual && canonicalEqual && inert(actual.surface()),
                label + " surface=" + surfaceEqual + " canonical=" + canonicalEqual);
    }

    /**
     * The canonical tree after the existing binding analysis, or the class of the failure of the
     * existing canonicalizer or binding analysis (which may reject a written form).
     */
    private static Object canonical(SurfaceSequence surface) {
        try {
            CanonicalSequence canonical = (CanonicalSequence) new Canonicalizer().canonicalize(surface);
            CanonicalBindingAnalyzer.analyzeModule(canonical);
            return canonical;
        } catch (RuntimeException rejected) {
            return "rejected:" + rejected.getClass().getName();
        }
    }

    // A05 -------------------------------------------------------------------------------------

    private void embedding() throws Exception {
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            ProtosLanguageContext owner = languageContext(context);
            context.getBindings(ProtosLanguage.ID).getMemberKeys();
            check(frontend.state() == ProtosI190AFrontend.State.UNINITIALIZED && owner.embeddedProcessOrNull() == null,
                    "construction and bindings do not initialize frontend or Process");
            Value parsed = context.parse(polyglotSource("import(\"app:m\").v + 41", "main.protos"));
            check(frontend.state() == ProtosI190AFrontend.State.READY && owner.embeddedProcessOrNull() == null,
                    "parse-only initializes the frontend without a Process or RootActor");
            ProtosEmbeddedModules.install(context, Map.of("app:m", "v: 1\n"));
            check(true, "application catalog installation remains legal after parse-only");
            try {
                context.parse(polyglotSource("f(", "broken.protos"));
                fail("syntax error accepted");
            } catch (PolyglotException rejected) {
                check(owner.embeddedProcessOrNull() == null, "syntax error does not initialize the Process");
            }
            check(parsed.execute().asLong() == 42, "catalog import compiled by the candidate executes");
        }
        for (String mode : List.of("baseline", "candidate")) {
            try (Context context = newContext(Map.of("protos.CoreRoot", "/nonexistent/i190-a/core"))) {
                ProtosI190AFrontend frontend =
                        "candidate".equals(mode) ? ProtosI190AFrontend.installOn(context) : null;
                String parse;
                try {
                    context.parse(polyglotSource("1 + 1", "missing-core.protos"));
                    parse = "OK";
                } catch (PolyglotException failed) {
                    parse = "FAIL";
                }
                String evaluation;
                try {
                    context.eval(polyglotSource("1 + 1", "missing-core-eval.protos"));
                    evaluation = "OK";
                } catch (PolyglotException failed) {
                    evaluation = "FAIL";
                }
                observe("missingCoreRoot." + mode, "parse=" + parse + " eval=" + evaluation);
                check("OK".equals(parse) && "FAIL".equals(evaluation),
                        mode + " missing CoreRoot keeps recognition and error precedence");
                if (frontend != null) {
                    check(frontend.state() == ProtosI190AFrontend.State.READY,
                            "candidate recognition is independent of the application CoreRoot");
                }
            }
        }
    }

    // A06 -------------------------------------------------------------------------------------

    private void isolation() throws Exception {
        try (Engine engine = Engine.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
                Context first = newContext(Map.of(), engine);
                Context second = newContext(Map.of(), engine)) {
            ProtosI190AFrontend a = ProtosI190AFrontend.installOn(first);
            ProtosI190AFrontend b = ProtosI190AFrontend.installOn(second);
            ProtosEmbeddedModules.install(first, Map.of("app:secret", "v: 1\n"));
            SurfaceSequence fromA = recognize(first, a, "x: 1");
            recognize(second, b, "y: 2");
            recognize(first, a, "import(\"std:collections/array\")");
            recognize(first, a, "z: 3");
            check(a.compilerContextForTesting() != b.compilerContextForTesting()
                    && a.compilerContextForTesting() != a.ownerForTesting(), "distinct compiler Contexts");
            check(a.compilerPreludeForTesting() != b.compilerPreludeForTesting()
                    && a.parserModuleForTesting() != b.parserModuleForTesting(),
                    "distinct compiler Preludes and module instances");
            check(a.compilerContextForTesting().numericFactoryPreludeForRuntime() == a.compilerPreludeForTesting()
                    && b.compilerContextForTesting().numericFactoryPreludeForRuntime() == b.compilerPreludeForTesting(),
                    "Context-local numeric factory binding");
            check(a.compilerContextForTesting().applicationModulesForBootstrap() == null
                    && a.compilerContextForTesting().embeddedProcessOrNull() == null
                    && a.compilerContextForTesting().hostExecutionContextOrNullForRuntime() == null,
                    "no application catalog, Process or capability in the compiler Context");
            check(inert(fromA), "no guest AST reference crosses Contexts");
            long unicodeSeeds = a.compilationsSnapshot().stream()
                    .filter(c -> c.identity().equals(UNICODE_DATA)).count();
            check(a.innerContextsCreated.get() == 1 && a.coreBootstraps.get() == 1 && unicodeSeeds == 1,
                    "no repeated Core or Unicode initialization per source or import");

            // Independent progress of another owner while one owner is blocked mid-parse.
            CountDownLatch inParse = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicBoolean armed = new AtomicBoolean(true);
            a.beforeGuestParse = () -> {
                if (armed.getAndSet(false)) {
                    inParse.countDown();
                    if (!awaitLatch(release)) {
                        throw new IllegalStateException(
                                "isolation release deadline exceeded");
                    }
                }
            };
            AtomicReference<Throwable> firstFailure = new AtomicReference<>();
            Thread blocked = new Thread(() -> {
                try {
                    recognize(first, a, "blocked: 1");
                } catch (Throwable failed) {
                    firstFailure.set(failed);
                }
            });
            AtomicReference<Throwable> independentFailure =
                    new AtomicReference<>();
            Thread independent = new Thread(() -> {
                try {
                    recognize(second, b, "independent: 2");
                } catch (Throwable failed) {
                    independentFailure.set(failed);
                }
            });

            AtomicReference<Throwable> secondFailure =
                    new AtomicReference<>();
            Thread overlapping = new Thread(() -> {
                try {
                    recognize(first, a, "overlapping: 3");
                } catch (Throwable failed) {
                    secondFailure.set(failed);
                }
            });

            blocked.setDaemon(true);
            independent.setDaemon(true);
            overlapping.setDaemon(true);

            boolean reached = false;
            boolean independentProgress = false;
            boolean queued = false;

            blocked.start();
            try {
                reached = awaitLatch(inParse);
                check(reached, "first owner reached the selected parse callback");

                if (reached) {
                    independent.start();
                    independentProgress = joinBounded(independent)
                            && independentFailure.get() == null;

                    check(independentProgress,
                            "another owner progresses while one owner is blocked (no engine-global lock)");

                    if (independentProgress) {
                        overlapping.start();
                        queued = awaitCondition(
                                () -> a.lockHasQueuedThread(overlapping));

                        check(queued,
                                "overlapping recognition reached the owner-local lock");
                    }
                }
            } finally {
                release.countDown();
            }

            boolean blockedEnded = joinBounded(blocked);
            boolean independentEnded = joinBounded(independent);
            boolean overlappingEnded = joinBounded(overlapping);

            boolean completed = blockedEnded && independentEnded
                    && overlappingEnded;

            check(completed, "isolation workers finished within the bound");

            boolean isolated = reached && independentProgress && queued
                    && completed && firstFailure.get() == null
                    && independentFailure.get() == null
                    && secondFailure.get() == null;

            check(isolated,
                    "overlapping use of one owner is serialized owner-locally");

            if (!isolated) {
                return;
            }
            a.beforeGuestParse = () -> { };
            check(first.eval(polyglotSource(
                                    "sum: 0\ni: 0\nwhile(i < 100) { sum = sum + i; i = i + 1 }\nsum",
                                    "loop.protos"))
                            .asLong() == 4950
                    && first.eval(polyglotSource("f: (x) => x * 2\nf(21)", "closure.protos")).asLong() == 42,
                    "application Task activation and execution paths are preserved");
            check(languageContext(first).numericFactoryPreludeForRuntime() != a.compilerPreludeForTesting(),
                    "application numeric factory is independent of the compiler Prelude");
        }
    }

    static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(
                    WITNESS_WAIT_MILLIS,
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // A03 -------------------------------------------------------------------------------------

    private void regenerate(Path repository) throws Exception {
        String checkedIn = Files.readString(repository.resolve(SEED_FILE), StandardCharsets.UTF_8);
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            recognize(context, frontend, "x");
            regenerateWitness(frontend, checkedIn);
        }
    }

    /** A03 body over an already initialized owner; inspects only its own compilations. */
    private void regenerateWitness(ProtosI190AFrontend frontend, String checkedIn) throws Exception {
        int firstCompilation = frontend.compilationsSnapshot().size();
        String regenerated = frontend.regenerateSeed();
        if (regenerated.equals(checkedIn)) {
            check(true, "regenerated seed is byte-for-byte identical");
        } else {
            List<String> left = regenerated.lines().toList();
            List<String> right = checkedIn.lines().toList();
            int line = 0;
            while (line < Math.min(left.size(), right.size()) && left.get(line).equals(right.get(line))) {
                line++;
            }
            fail("regenerated seed differs at line " + (line + 1));
        }
        List<String> entries = frontend.manifest();
        List<String> generatedOrder = new ArrayList<>();
        for (ProtosI190AFrontend.SeedEntry entry : ProtosI190AFrontend.generatedSeed()) {
            generatedOrder.add(entry.identity());
        }
        check(entries.equals(generatedOrder), "seed metadata keeps inventory order");
        boolean exactBytes = true;
        for (String identity : entries) {
            byte[] bytes = Files.readAllBytes(frontend.trustedRoot().resolve(identity.substring(7)));
            exactBytes &= new String(bytes, StandardCharsets.UTF_8).equals(frontend.trustedText(identity));
        }
        check(exactBytes, "generator inputs are the exact bytes (line endings preserved)");
        List<ProtosI190AFrontend.Compilation> all = frontend.compilationsSnapshot();
        List<ProtosI190AFrontend.Compilation> own = all.subList(firstCompilation, all.size());
        boolean guestOnly = own.stream()
                .filter(c -> c.identity().equals("protos/lib/source/internal/bootstrap/SeedEmitter.protos")
                        || c.identity().equals("protos/lib/crypto/sha256/module.protos"))
                .allMatch(c -> c.route() == ProtosI190AFrontend.Route.GUEST);
        boolean emitterParsed = own.stream()
                .anyMatch(c -> c.identity().equals("protos/lib/source/internal/bootstrap/SeedEmitter.protos"));
        check(guestOnly && emitterParsed, "the generator is compiled by the candidate parser");
    }

    // A08 -------------------------------------------------------------------------------------

    /** Waits for {@code condition} at most {@link #WITNESS_WAIT_MILLIS}; answers whether it held. */
    static boolean awaitCondition(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + WITNESS_WAIT_MILLIS * 1_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                return false;
            }
            try {
                Thread.sleep(1);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** Joins {@code thread} at most {@link #WITNESS_WAIT_MILLIS}; answers whether it ended. */
    static boolean joinBounded(Thread thread) throws InterruptedException {
        thread.join(WITNESS_WAIT_MILLIS);
        return !thread.isAlive();
    }

    /**
     * Observes cancellation while the compiler Context is entered.
     * Do not sleep here: cancellation may interrupt a blocking wait
     * before it records the cancelling state.
     */
    private static boolean awaitCancellation(ProtosI190AFrontend frontend) {
        long deadline = System.nanoTime() + WITNESS_WAIT_MILLIS * 1_000_000L;
        while (!frontend.isInnerCancelling()) {
            if (System.nanoTime() - deadline >= 0) {
                return false;
            }
            Thread.onSpinWait();
        }
        return true;
    }

    private void cancelParse() throws Exception {
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            Value program = context.parse(polyglotSource("1 + 1", "warm.protos"));
            check(program.execute().asLong() == 2, "application Process runs before cancellation");
            CountDownLatch reached = new CountDownLatch(1);
            AtomicBoolean armed = new AtomicBoolean(true);
            AtomicBoolean observedCancelling = new AtomicBoolean();
            frontend.beforeGuestParse = () -> {
                if (armed.getAndSet(false)) {
                    reached.countDown();
                    observedCancelling.set(awaitCancellation(frontend));
                }
            };
            AtomicReference<Throwable> outcome = new AtomicReference<>();
            Thread parser = new Thread(() -> {
                try {
                    recognize(context, frontend, "cancelled: 1");
                } catch (Throwable failed) {
                    outcome.set(failed);
                }
            });
            parser.setDaemon(true);
            parser.start();
            boolean callback = reached.await(WITNESS_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
            check(callback, "cancellation callback reached during guest parse");
            AtomicBoolean issued = new AtomicBoolean();
            AtomicReference<Throwable> cancellerFailure = new AtomicReference<>();
            Thread canceller = new Thread(() -> {
                try {
                    issued.set(true);
                    frontend.cancel();
                } catch (Throwable failed) {
                    cancellerFailure.set(failed);
                }
            });
            canceller.setDaemon(true);
            if (callback) {
                canceller.start();
            }
            boolean parserEnded = joinBounded(parser);
            boolean cancellerEnded = !callback || joinBounded(canceller);
            boolean ended = parserEnded && cancellerEnded;
            check(ended, "parser and canceller finished within the bound");
            check(issued.get() && observedCancelling.get()
                            && cancellerFailure.get() == null,
                    "cancellation issued without canceller failure " + cancellerFailure.get());
            check(outcome.get() instanceof IllegalStateException, "parse cancelled: " + outcome.get());
            check(frontend.state() == ProtosI190AFrontend.State.FAILED
                            && "compiler Context cancelled or closed".equals(frontend.failure()),
                    "parse cancellation classified state=" + frontend.state()
                            + " failure=" + frontend.failure());
            if (!ended) {
                return;
            }
            check(awaitCondition(frontend::innerClosedForTesting), "closure confirmed");
            check(frontend.state() == ProtosI190AFrontend.State.FAILED && frontend.innerClosedForTesting(),
                    "owner failed closed and its compiler Context closure is confirmed");
            check(!frontend.retainsCompilerStateForTesting() && !frontend.innerRetainedForTesting(),
                    "terminal owner retains only inert diagnostics");
            try {
                recognize(context, frontend, "again: 1");
                fail("use after cancellation accepted");
            } catch (IllegalStateException closed) {
                check(true, "no fallback and no use after close");
            }
            check(program.execute().asLong() == 2,
                    "application Process and its compiled code survive the compiler failure");
            frontend.close();
        }
    }

    /**
     * Cancels initialization exactly when the seed compilation of {@code identity} is reached and
     * checks every cancellation and cleanup condition. A failure of any other kind, or one before
     * the selected point (for example unavailable packaged resources), never satisfies it.
     */
    private boolean seedCancellationWitness(Context context, ProtosI190AFrontend frontend, String identity)
            throws InterruptedException {
        AtomicBoolean armed = new AtomicBoolean(true);
        AtomicBoolean reached = new AtomicBoolean();
        AtomicBoolean issued = new AtomicBoolean();
        AtomicBoolean observedCancelling = new AtomicBoolean();
        AtomicReference<Throwable> cancellerFailure = new AtomicReference<>();
        AtomicReference<Thread> canceller = new AtomicReference<>();
        frontend.beforeSeedCompilation = seen -> {
            if (seen.equals(identity) && armed.getAndSet(false)) {
                reached.set(true);
                Thread thread = new Thread(() -> {
                    try {
                        issued.set(true);
                        frontend.cancel();
                    } catch (Throwable failed) {
                        cancellerFailure.set(failed);
                    }
                });
                thread.setDaemon(true);
                canceller.set(thread);
                thread.start();
                observedCancelling.set(awaitCancellation(frontend));
            }
        };
        Throwable outcome = null;
        try {
            recognize(context, frontend, "x");
        } catch (Throwable failed) {
            outcome = failed;
        }
        // The compiler Context has been left here; cancellation may still be completing.
        Thread thread = canceller.get();
        boolean cancellerEnded = thread == null || joinBounded(thread);
        boolean ok = true;
        ok &= record(reached.get(), "cancellation callback reached at " + identity
                + (reached.get() ? "" : " (initialization ended earlier: " + frontend.failure() + ")"));
        ok &= record(issued.get() && observedCancelling.get(), "cancellation issued and observed");
        ok &= record(cancellerEnded && cancellerFailure.get() == null,
                "canceller finished without failure " + cancellerFailure.get());
        ok &= record(outcome instanceof IllegalStateException, "initialization cancelled at " + identity
                + " outcome=" + (outcome == null ? "none" : describe(outcome)));
        ok &= record(frontend.state() == ProtosI190AFrontend.State.FAILED
                        && "initialization cancelled".equals(frontend.failure()),
                "cancellation classified state=" + frontend.state() + " failure=" + frontend.failure());
        ok &= record(awaitCondition(frontend::innerClosedForTesting), "closure confirmed");
        ok &= record(!frontend.retainsCompilerStateForTesting() && !frontend.innerRetainedForTesting(),
                "compiler references released");
        try {
            recognize(context, frontend, "x");
            ok &= record(false, "failed owner retried implicitly");
        } catch (IllegalStateException closed) {
            ok &= record(true, "a failed owner never falls back or retries implicitly");
        }
        return ok;
    }

    private boolean record(boolean condition, String detail) {
        check(condition, detail);
        return condition;
    }

    private void cancelInit(String identity, boolean retry) throws Exception {
        boolean cancelled;
        try (Context context = newContext(Map.of())) {
            cancelled = seedCancellationWitness(
                    context, ProtosI190AFrontend.installOn(context), identity);
        }
        if (!cancelled || !retry) {
            return;
        }
        try (Context again = newContext(Map.of())) {
            ProtosI190AFrontend fresh = ProtosI190AFrontend.installOn(again);
            check(recognize(again, fresh, "y: 2") != null, "a new owner initializes after a cancelled one");
        }
    }

    private void cancelRoot() throws Exception {
        if (ProtosObjectValue.rootObject().isFrozen()) {
            fail("cancel-root requires a fresh process");
            return;
        }
        boolean cancelled;
        try (Context context = newContext(Map.of())) {
            cancelled = seedCancellationWitness(context, ProtosI190AFrontend.installOn(context), OBJECT);
        }
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        observe("rootFrozenAfterCancel", root.isFrozen());
        observe("rootSlotsAfterCancel", root.localSlotsSnapshot().keySet());
        check(cancelled && !root.isFrozen(), "root unfrozen after the witnessed cancellation");
        if (!cancelled || root.isFrozen()) {
            return;
        }
        try (Context context = newContext(Map.of())) {
            Value value = context.eval(polyglotSource("1.ifNull(() => 0) + 1", "after-cancel.protos"));
            check(value.asLong() == 2, "a later ordinary bootstrap publishes and uses the root");
        } catch (PolyglotException failed) {
            observe("laterBootstrap", describe(failed));
            fail("a later ordinary bootstrap could not publish the root");
        }
        check(root == ProtosObjectValue.rootObject() && root.isFrozen(),
                "the shared root is fully frozen after publication");
    }

    // A07 -------------------------------------------------------------------------------------

    /** One CoreRoot/Object witness, in a fresh process; prints its observation and hard checks. */
    private void root(String scenario, String mode) throws Exception {
        if (ProtosObjectValue.rootObject().isFrozen()) {
            fail("root scenario requires a fresh process");
            return;
        }
        boolean candidate = "candidate".equals(mode);
        Path packagedCore = packagedRoot().resolve("lib").resolve("core");
        Path temporary = Files.createTempDirectory("i190-a-root-");
        Map<String, String> options = switch (scenario) {
            case "identical", "comments", "structural", "malformed", "independent" -> {
                Path core = temporary.resolve("core");
                copyTree(packagedCore, core);
                Path object = core.resolve("Object.protos");
                String text = Files.readString(object, StandardCharsets.UTF_8);
                if (scenario.equals("comments")) {
                    text = "// I190-A comment-only change\n" + text.replace("\n\n", "\n\n\n");
                } else if (scenario.equals("structural")) {
                    text = text.replace("if(this === null) { block() } else { this }",
                            "if(this === null) { block() } else { \"structurally-changed\" }");
                } else if (scenario.equals("malformed")) {
                    text = text + "\n)(\n";
                }
                Files.writeString(object, text, StandardCharsets.UTF_8);
                yield Map.of("protos.CoreRoot", core.toString());
            }
            case "missing" -> Map.of("protos.CoreRoot", temporary.resolve("absent").toString());
            default -> Map.of();
        };
        String program = "1.ifNull(() => 0)";
        if (scenario.equals("application-first")) {
            try (Context first = newContext(Map.of())) {
                observe("applicationFirst", first.eval(polyglotSource("1 + 1", "first.protos")).asLong());
            }
        }
        String result;
        try (Context context = newContext(options)) {
            ProtosI190AFrontend frontend = candidate ? ProtosI190AFrontend.installOn(context) : null;
            result = evaluate(context, program);
            if (scenario.equals("independent")) {
                try (Context other = newContext(Map.of())) {
                    if (candidate) {
                        ProtosI190AFrontend.installOn(other);
                    }
                    result = result + " other=" + evaluate(other, program);
                }
            }
            if (scenario.equals("close-first-owner") && frontend != null) {
                frontend.close();
            }
        }
        if (scenario.equals("close-first-owner")) {
            try (Context later = newContext(Map.of())) {
                result = result + " later=" + evaluate(later, "({}).init() !== null");
            }
        }
        observe("outcome." + scenario + "." + mode, result + " rootFrozen=" + ProtosObjectValue.rootObject().isFrozen());
        // Hard invariants: one root, fully frozen whenever any evaluation succeeded, and usable by
        // an independent Context through its own executable projection.
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        if (result.contains("value:")) {
            check(root.isFrozen(), "root fully frozen after publication");
            try (Context independent = newContext(Map.of())) {
                check(independent.eval(polyglotSource("({}).init() !== null", "independent.protos")).asBoolean(),
                        "root behavior executes in an independent Context");
            }
        } else {
            check(!root.isFrozen() || root.readLocalSlot("init").isPresent(),
                    "no partially published frozen root");
        }
        check(root == ProtosObjectValue.rootObject(), "single delegation root");
    }

    private static String evaluate(Context context, String program) {
        try {
            Value value = context.eval(polyglotSource(program, "observe.protos"));
            return "value:" + value;
        } catch (PolyglotException failed) {
            return "error:" + describe(failed);
        }
    }

    // A10 -------------------------------------------------------------------------------------

    private void poison() throws Exception {
        boolean parserPoisoned;
        try {
            new ProtosParser("x").parseProgram();
            parserPoisoned = false;
        } catch (AssertionError poisoned) {
            parserPoisoned = String.valueOf(poisoned.getMessage()).contains("I190-A poison");
        }
        boolean lexerPoisoned;
        try {
            new ProtosLexer("x").tokenizeOccurrences();
            lexerPoisoned = false;
        } catch (AssertionError poisoned) {
            lexerPoisoned = String.valueOf(poisoned.getMessage()).contains("I190-A poison");
        }
        check(parserPoisoned && lexerPoisoned, "legacy Java parser and lexer entries fail immediately");
        if (!(parserPoisoned && lexerPoisoned)) {
            return;
        }
        try (Context context = newContext(Map.of())) {
            ProtosI190AFrontend frontend = ProtosI190AFrontend.installOn(context);
            Value parsed = context.parse(polyglotSource(
                    "Arrays: import(\"std:collections/array\")\nArrays.reverse([1, 2, 3])[0]", "poison.protos"));
            check(parsed.execute().asLong() == 3,
                    "seed bootstrap, application Core, ordinary source and module imports avoid the legacy frontend");
            check(frontend.selfParse(frontend.trustedText(UNICODE_DATA), UNICODE_DATA).guestRecords(),
                    "self-parse avoids the legacy frontend");
            observe("routes", frontend.compilationsSnapshot().stream()
                    .map(c -> c.route().name()).distinct().toList());
        }
    }
}
