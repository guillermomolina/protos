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
import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * I190-A experimental owner of one private Protos-native compiler frontend.
 *
 * <p>One instance belongs to exactly one outer language Context (its parsing owner) and is
 * installed there as that Context's owner-local recognizer. On the first actual parsing demand it
 * creates one compiler-only inner Truffle Context of the same language, without I/O, thread,
 * process or native permission and with real null streams; inside it the ordinary Core is
 * bootstrapped by the single {@code ProtosCoreBootstrap} implementation, every bootstrap source
 * being compiled from the generated seed factories (never by the Java lexer or parser) through
 * the single compile-from-Surface tail, and the ordinary {@code std:source/parser} module is
 * initialized through the ordinary module runtime with a confined resolver. From then on every
 * source of the owner (and every post-readiness source of the compiler Context) is recognized by
 * that Parser, executed through {@link ProtosClosureInvoker} in an ordinary module activation of
 * the compiler Prelude, and projected to inert Surface records by {@link
 * ProtosI190AGuestSurfaceProjection} while the compiler Context is entered. No guest value ever
 * leaves it.
 *
 * <p>The production frontend stays authoritative in A and is never a fallback: once installed,
 * every failure of this owner fails closed. Coordination is owner-local only: one bounded
 * reentrant lock serializes overlapping use of one owner; independent owners share nothing.
 *
 * <p>Upstream lifecycle counterpart: Espresso {@code EspressoLanguage.initializeContext}
 * (same-language inner Context, creator initialized, enter / leave in finally, close); the
 * compile-from-syntax tail follows GraalPy {@code BuiltinFunctions.CompileNode.generic()}.
 */
final class ProtosI190AFrontend implements AutoCloseable {
    /** Lifecycle of the private compiler Context. */
    enum State {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        CLOSED,
        FAILED
    }

    /** Recognition route of one compiled source. */
    enum Route {
        SEED,
        GUEST
    }

    /** One compilation decided by this owner: an exact identity or source name and its route. */
    record Compilation(String identity, Route route) {}

    /** One trusted seed entry, as generated or as deliberately altered by a witness. */
    record SeedEntry(
            String identity, String sha256, String contract, Supplier<SurfaceSequence> factory) {}

    /** A structural or lexical resource bound of the Protos frontend was exceeded. */
    static final class ResourceLimitException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String limit;
        private final long maximum;

        ResourceLimitException(String limit, long maximum) {
            super("I190-A frontend resource limit exceeded: " + limit + " " + maximum);
            this.limit = limit;
            this.maximum = maximum;
        }

        String limit() {
            return limit;
        }

        long maximum() {
            return maximum;
        }
    }

    /** The AST-constructor contract this owner admits. */
    static final String CONTRACT = "protos-surface-ast 1";
    static final String IDENTITY_PREFIX = "protos/";
    static final String MANIFEST = ProtosCoreResource.LIBRARY_DIRECTORY
            + "/source/internal/bootstrap/sources.txt";
    static final ProtosModuleKey PARSER = ProtosStandardLibraryModuleResolver.moduleKey("source/parser");
    static final ProtosModuleKey LEXER = ProtosStandardLibraryModuleResolver.moduleKey("source/lexer");
    static final ProtosModuleKey SEED_EMITTER =
            ProtosModuleKey.source("std:source/internal/bootstrap/SeedEmitter.protos");

    private final ProtosLanguageContext owner;
    private final Path configuredRoot;
    private final List<SeedEntry> seed;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile State state = State.UNINITIALIZED;
    private volatile String failure;
    /**
     * The compiler Context handle. It is retained until its closure is confirmed by {@link
     * TruffleContext#isClosed()}: discarding the reference never counts as closing the Context.
     */
    private volatile TruffleContext inner;
    private volatile boolean innerClosureConfirmed;
    private volatile boolean compilerReady;
    private SeedAdmission admission;
    private ProtosLanguageContext compilerContext;
    private ProtosPrelude prelude;
    private ProtosActivation activation;
    private ProtosObjectValue parserModule;
    private ProtosClosureValue parse;
    private Object parseErrorPrototype;
    private Object parserLimitPrototype;
    private Object lexicalErrorPrototype;
    private Object lexerLimitPrototype;
    private volatile boolean enteredDetectionWitness;

    // Diagnostics used by the acceptance witnesses only.
    final AtomicInteger innerContextsCreated = new AtomicInteger();
    final AtomicInteger coreBootstraps = new AtomicInteger();
    final AtomicInteger guestParses = new AtomicInteger();
    final List<Compilation> compilations = Collections.synchronizedList(new ArrayList<>());
    final List<String> modulesLoaded = Collections.synchronizedList(new ArrayList<>());
    final List<String> admissionFailures = Collections.synchronizedList(new ArrayList<>());
    private static final Consumer<String> NO_SEED_HOOK = identity -> { };
    private static final Runnable NO_PARSE_HOOK = () -> { };
    /** Called with the identity before each seed compilation (test synchronization only). */
    volatile Consumer<String> beforeSeedCompilation = NO_SEED_HOOK;
    /** Called before each guest parse, while the compiler Context is entered. */
    volatile Runnable beforeGuestParse = NO_PARSE_HOOK;

    ProtosI190AFrontend(ProtosLanguageContext owner, Path trustedRoot, List<SeedEntry> seed) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.configuredRoot = trustedRoot == null ? null : trustedRoot.toAbsolutePath().normalize();
        this.seed = List.copyOf(Objects.requireNonNull(seed, "seed"));
    }

    /** The checked-in generated seed as trusted entries. */
    static List<SeedEntry> generatedSeed() {
        List<SeedEntry> entries = new ArrayList<>();
        for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
            entries.add(new SeedEntry(
                    entry.identity(), entry.sha256(), entry.contract(), entry.factory()));
        }
        return List.copyOf(entries);
    }

    /**
     * Installs a new owner on the standard Polyglot {@code context} (language Context only; no
     * Process is created) with the packaged trusted resources and the generated seed.
     */
    static ProtosI190AFrontend installOn(org.graalvm.polyglot.Context context) {
        return installOn(context, null, generatedSeed());
    }

    static ProtosI190AFrontend installOn(
            org.graalvm.polyglot.Context context, Path trustedRoot, List<SeedEntry> seed) {
        context.initialize(ProtosLanguage.ID);
        context.enter();
        try {
            ProtosLanguageContext languageContext = ProtosLanguageContext.current();
            ProtosI190AFrontend frontend = new ProtosI190AFrontend(languageContext, trustedRoot, seed);
            languageContext.installSourceRecognizerForExperiment(frontend::recognize, false);
            return frontend;
        } finally {
            context.leave();
        }
    }

    State state() {
        return state;
    }

    String failure() {
        return failure;
    }

    ProtosLanguageContext ownerForTesting() {
        return owner;
    }

    ProtosLanguageContext compilerContextForTesting() {
        return compilerContext;
    }

    ProtosPrelude compilerPreludeForTesting() {
        return prelude;
    }

    ProtosActivation compilerActivationForTesting() {
        return activation;
    }

    ProtosObjectValue parserModuleForTesting() {
        return parserModule;
    }

    boolean enteredDetectionWitness() {
        return enteredDetectionWitness;
    }

    /**
     * Whether the compiler Context is confirmed closed (or was never created). A handle whose
     * closure is still in progress is reported open; once closure is observed the handle is
     * released.
     */
    boolean innerClosedForTesting() {
        releaseInnerIfClosed();
        return innerClosureConfirmed || innerContextsCreated.get() == 0;
    }

    /** Whether the compiler Context handle is still retained (closure not yet confirmed). */
    boolean innerRetainedForTesting() {
        return inner != null;
    }

    /** Whether a terminal owner still references compiler-owned state other than the handle. */
    boolean retainsCompilerStateForTesting() {
        return compilerContext != null || prelude != null || activation != null
                || parserModule != null || parse != null || parseErrorPrototype != null
                || parserLimitPrototype != null || lexicalErrorPrototype != null
                || lexerLimitPrototype != null || beforeSeedCompilation != NO_SEED_HOOK
                || beforeGuestParse != NO_PARSE_HOOK;
    }

    boolean lockHasQueuedThread(Thread thread) {
        return lock.hasQueuedThread(thread);
    }

    boolean isInnerCancelling() {
        TruffleContext context = inner;
        return context != null && context.isCancelling();
    }

    List<Compilation> compilationsSnapshot() {
        synchronized (compilations) {
            return List.copyOf(compilations);
        }
    }

    Path trustedRoot() {
        SeedAdmission selected = admission;
        return selected == null ? configuredRoot : selected.root;
    }

    List<String> manifest() {
        return admission.manifest;
    }

    /** Exact characters of one trusted packaged source. */
    String trustedText(String identity) {
        return admission.exactText(identity);
    }

    /** The admitted seed entry of {@code identity}. */
    SeedEntry seedEntry(String identity) {
        for (SeedEntry entry : seed) {
            if (entry.identity().equals(identity)) {
                return entry;
            }
        }
        throw new IllegalArgumentException("no seed entry " + identity);
    }

    // Owner recognition ------------------------------------------------------------------------

    /**
     * The owner-local recognizer installed on the outer Context: answers the written Surface tree
     * of {@code source} as recognized by the private Protos parser.
     */
    SurfaceSequence recognize(Source source) {
        Objects.requireNonNull(source, "source");
        String characters = source.getCharacters().toString();
        String label = "application:" + source.getName();
        return withCompilerEntered(() -> parseEntered(characters, label));
    }

    /**
     * Runs {@code action} with the compiler ready and entered, under the owner-local lock. A
     * recursive initialization by the same owner fails closed instead of deadlocking or falling
     * back.
     */
    <T> T withCompilerEntered(Supplier<T> action) {
        if (lock.isHeldByCurrentThread() && state == State.INITIALIZING) {
            throw new IllegalStateException("I190-A recursive compiler frontend initialization");
        }
        lock.lock();
        try {
            ensureReady();
            TruffleContext context = inner;
            Object previous = context.enter(null);
            try {
                return action.get();
            } finally {
                context.leave(null, previous);
            }
        } catch (RuntimeException | Error failed) {
            throw settle(failed);
        } finally {
            lock.unlock();
        }
    }

    private void ensureReady() {
        switch (state) {
            case READY -> { }
            case UNINITIALIZED -> initialize();
            case INITIALIZING -> throw new IllegalStateException(
                    "I190-A recursive compiler frontend initialization");
            default -> throw new IllegalStateException(
                    "I190-A compiler frontend is " + state + (failure == null ? "" : ": " + failure));
        }
    }

    /**
     * Decides how a failure leaves this owner. A cancellation or closure of the compiler Context
     * is terminal for the owner; the cancellation of the owner's own Context propagates
     * unchanged; other failures keep a READY owner usable. Guest error objects are never carried
     * out: they belong to the compiler Context.
     */
    private RuntimeException settle(Throwable failed) {
        TruffleContext ownerContext = owner.env().getContext();
        if (ownerContext.isCancelling() || ownerContext.isExiting()) {
            sneakyThrow(failed);
        }
        if (state == State.FAILED) {
            return new IllegalStateException(
                    "I190-A compiler frontend failed: " + failure);
        }
        TruffleContext context = inner;
        if (context != null && (context.isCancelling() || context.isClosed())) {
            terminate(State.FAILED, "compiler Context cancelled or closed");
            return new IllegalStateException("I190-A compiler frontend cancelled");
        }
        if (failed instanceof ParseError
                || failed instanceof ProtosLexer.LexicalError
                || failed instanceof ResourceLimitException
                || failed instanceof IllegalStateException) {
            return (RuntimeException) failed;
        }
        if (failed instanceof ProtosSignalException) {
            return new IllegalStateException("I190-A compiler frontend: unexpected guest failure");
        }
        if (failed instanceof RuntimeException runtime) {
            return runtime;
        }
        terminate(State.FAILED, failed.getClass().getName());
        return new IllegalStateException("I190-A compiler frontend failed: " + failed.getClass().getName());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable failure) throws E {
        throw (E) failure;
    }

    private void initialize() {
        state = State.INITIALIZING;
        TruffleContext created = null;
        try {
            Path root = configuredRoot != null
                    ? configuredRoot
                    : ProtosCoreResource.unpackedRootForRuntime(owner.env());
            admission = new SeedAdmission(root, seed);
            created = owner.env()
                    .newInnerContextBuilder(ProtosLanguage.ID)
                    .initializeCreatorContext(true)
                    .inheritAllAccess(false)
                    .allowIO(false)
                    .allowCreateThread(false)
                    .allowCreateProcess(false)
                    .allowNativeAccess(false)
                    .in(InputStream.nullInputStream())
                    .out(OutputStream.nullOutputStream())
                    .err(OutputStream.nullOutputStream())
                    .build();
            inner = created;
            innerContextsCreated.incrementAndGet();
            Object previous = created.enter(null);
            try {
                bootstrapEntered(root);
            } finally {
                created.leave(null, previous);
            }
            state = State.READY;
        } catch (IOException missing) {
            terminate(State.FAILED, "trusted resources unavailable: " + missing.getMessage());
            throw new IllegalStateException("I190-A compiler frontend: " + failure);
        } catch (RuntimeException | Error failed) {
            if (state == State.INITIALIZING) {
                boolean cancelled = created != null && (created.isCancelling() || created.isClosed());
                String reason = admissionFailures.isEmpty()
                        ? failed.getClass().getName() + ": " + failed.getMessage()
                        : admissionFailures.get(admissionFailures.size() - 1);
                terminate(State.FAILED, cancelled
                        ? "initialization cancelled"
                        : "initialization failed: " + reason);
            }
            throw failed;
        }
    }

    /** Runs only while the new compiler Context is entered. */
    private void bootstrapEntered(Path root) {
        ProtosLanguageContext compiler = ProtosLanguageContext.current();
        // Witness of the existing runtime detection under an entered inner Truffle Context.
        enteredDetectionWitness = ProtosLanguageContext.currentIfEnteredForRuntime() == compiler;
        if (compiler == owner) {
            throw new IllegalStateException("I190-A compiler Context must not be its owner");
        }
        compiler.installSourceRecognizerForExperiment(this::recognizeInCompiler, true);
        compilerContext = compiler;
        try {
            prelude = new ProtosCoreBootstrap()
                    .bootstrap(root.resolve(ProtosCoreResource.LIBRARY_DIRECTORY).resolve("core"),
                            new ConfinedResolver(root));
        } catch (IOException failed) {
            throw new IllegalStateException("I190-A trusted Core unreadable: " + failed.getMessage());
        }
        coreBootstraps.incrementAndGet();
        activation = prelude.newModuleActivation();
        parserModule = loadModule(PARSER);
        ProtosObjectValue lexerModule = loadModule(LEXER);
        if (!(slot(parserModule, "parse") instanceof ProtosClosureValue closure)) {
            throw new IllegalStateException("I190-A Parser module exports no parse operation");
        }
        parse = closure;
        parseErrorPrototype = slot(parserModule, "ParseError");
        parserLimitPrototype = slot(parserModule, "ParserLimitError");
        lexicalErrorPrototype = slot(lexerModule, "LexicalError");
        lexerLimitPrototype = slot(lexerModule, "LexerLimitError");
        compilerReady = true;
    }

    private ProtosObjectValue loadModule(ProtosModuleKey key) {
        return ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(key, activation);
    }

    private static Object slot(ProtosObjectValue object, String name) {
        return object.readLocalSlot(name)
                .orElseThrow(() -> new IllegalStateException("I190-A module has no " + name));
    }

    /**
     * The recognizer of the compiler Context itself: generated seed factories before readiness,
     * only for exact trusted manifest identities with matching content; the Protos parser of
     * this same Context afterwards, only for trusted packaged sources.
     */
    private SurfaceSequence recognizeInCompiler(Source source) {
        Path path = sourcePath(source);
        String characters = source.getCharacters().toString();
        if (!compilerReady) {
            String identity = path == null ? null : admission.manifestIdentity(path);
            if (identity == null) {
                String reason = "unexpected dependency " + (path == null ? source.getName() : path);
                admissionFailures.add(reason);
                throw new IllegalStateException("I190-A seed admission: " + reason);
            }
            beforeSeedCompilation.accept(identity);
            SurfaceSequence surface;
            try {
                surface = admission.seedSurface(identity, characters);
            } catch (IllegalStateException rejected) {
                admissionFailures.add("changed source " + identity);
                throw rejected;
            }
            compilations.add(new Compilation(identity, Route.SEED));
            return surface;
        }
        String identity = path == null ? null : admission.trustedIdentity(path);
        if (identity == null) {
            throw new IllegalStateException("I190-A compiler Context compiles trusted sources only");
        }
        return parseEntered(characters, identity);
    }

    private static Path sourcePath(Source source) {
        URI uri = source.getURI();
        if (uri == null || !"file".equals(uri.getScheme())) {
            return null;
        }
        return Path.of(uri).toAbsolutePath().normalize();
    }

    /** Recognizes {@code characters} with the compiler's Parser; the compiler must be entered. */
    private SurfaceSequence parseEntered(String characters, String label) {
        beforeGuestParse.run();
        long scalars = characters.codePointCount(0, characters.length());
        // Bounds derived from the source, not the public tooling defaults: every piece but EOF
        // holds at least one scalar, and every record needs a token or a single wrapped child.
        long bound = 4 * scalars + 8;
        Object answer;
        try {
            answer = ProtosClosureInvoker.invoke(
                    parse,
                    List.of(new ProtosStringValue(characters), Boolean.FALSE,
                            scalars, scalars + 1, bound, bound),
                    activation);
        } catch (ProtosSignalException signal) {
            throw translate(signal, characters);
        }
        if (!(answer instanceof ProtosObjectValue result)) {
            throw new IllegalStateException("I190-A Parser answered no result record");
        }
        SurfaceSequence surface = ProtosI190AGuestSurfaceProjection.project(
                result.readLocalSlot("root").orElse(null), characters);
        guestParses.incrementAndGet();
        compilations.add(new Compilation(label, Route.GUEST));
        return surface;
    }

    /**
     * Translates the established lexical, syntax and resource-limit failure families into inert
     * host diagnostics while the compiler Context is entered. Any other guest failure is not a
     * source diagnostic.
     */
    private RuntimeException translate(ProtosSignalException signal, String characters) {
        ProtosObjectValue error = signal.error();
        Object family = error.parent().orElse(null);
        if (family == parseErrorPrototype || family == lexicalErrorPrototype) {
            String code = stringSlot(error, "code");
            int[] offsets = ProtosI190AGuestSurfaceProjection.utf16Offsets(characters);
            long start = longSlot(error, "start");
            long end = longSlot(error, "end");
            if (start < 0 || start > end || end >= offsets.length) {
                return new IllegalStateException("I190-A malformed diagnostic range");
            }
            SourceSpan span = new SourceSpan(offsets[(int) start], offsets[(int) end]);
            if (family == lexicalErrorPrototype) {
                return new ProtosLexer.LexicalError(
                        "Lexical error " + code + " at offset " + span.startOffset(),
                        span.startOffset());
            }
            String message = "Syntax error " + code;
            return "UNEXPECTED_EOF".equals(code)
                    ? ParseError.unexpectedEndOfSource(message, span)
                    : new ParseError(message, span);
        }
        if (family == parserLimitPrototype || family == lexerLimitPrototype) {
            return new ResourceLimitException(stringSlot(error, "limit"), longSlot(error, "maximum"));
        }
        return new IllegalStateException("I190-A compiler frontend: unexpected guest failure");
    }

    private static String stringSlot(ProtosObjectValue object, String name) {
        if (object.readLocalSlot(name).orElse(null) instanceof ProtosStringValue string) {
            return string.value();
        }
        throw new IllegalStateException("I190-A diagnostic has no String " + name);
    }

    private static long longSlot(ProtosObjectValue object, String name) {
        if (object.readLocalSlot(name).orElse(null) instanceof Long value) {
            return value;
        }
        throw new IllegalStateException("I190-A diagnostic has no Integer " + name);
    }

    // Witness operations -----------------------------------------------------------------------

    /** Self-parse witness result: whether the answer was a real guest record tree, and its tree. */
    record SelfParse(boolean guestRecords, String rootKind, SurfaceSequence surface) {}

    /** Parses {@code characters} and reports the guest answer shape before projecting it. */
    SelfParse selfParse(String characters, String label) {
        return withCompilerEntered(() -> {
            long scalars = characters.codePointCount(0, characters.length());
            long bound = 4 * scalars + 8;
            Object answer = ProtosClosureInvoker.invoke(
                    parse,
                    List.of(new ProtosStringValue(characters), Boolean.FALSE,
                            scalars, scalars + 1, bound, bound),
                    activation);
            Object root = answer instanceof ProtosObjectValue result
                    ? result.readLocalSlot("root").orElse(null)
                    : null;
            boolean guest = root instanceof ProtosObjectValue record
                    && !(root instanceof com.guillermomolina.protos.runtime.ProtosArrayValue)
                    && record.readLocalSlot("expressions").isPresent();
            String kind = root instanceof ProtosObjectValue record
                    && record.readLocalSlot("kind").orElse(null) instanceof ProtosStringValue text
                    ? text.value()
                    : null;
            SurfaceSequence surface = ProtosI190AGuestSurfaceProjection.project(root, characters);
            guestParses.incrementAndGet();
            compilations.add(new Compilation(label, Route.GUEST));
            return new SelfParse(guest, kind, surface);
        });
    }

    /**
     * A03: compiles the pure generator's own source with this frontend after readiness, executes
     * it in the ordinary compiler activation and answers the regenerated Java seed for exactly the
     * trusted inventory sources, in manifest order.
     */
    String regenerateSeed() {
        return withCompilerEntered(() -> {
            ProtosObjectValue emitter = loadModule(SEED_EMITTER);
            if (!(slot(emitter, "emit") instanceof ProtosClosureValue emit)) {
                throw new IllegalStateException("I190-A SeedEmitter has no emit operation");
            }
            List<Object> identities = new ArrayList<>();
            List<Object> texts = new ArrayList<>();
            for (String identity : admission.manifest) {
                identities.add(new ProtosStringValue(identity));
                texts.add(new ProtosStringValue(admission.exactText(identity)));
            }
            Object generated = ProtosClosureInvoker.invoke(
                    emit,
                    List.of(prelude.newArray(identities), prelude.newArray(texts)),
                    activation);
            if (!(generated instanceof ProtosStringValue java)) {
                throw new IllegalStateException("I190-A SeedEmitter answered no String");
            }
            return java.value();
        });
    }

    /** Whether {@code key} is absent from the compiler activation's module state. */
    boolean moduleEvicted(ProtosModuleKey key) {
        ProtosActivation current = activation;
        if (current == null) {
            throw new IllegalStateException("I190-A compiler frontend is " + state);
        }
        return current.actorModuleState().lookup(key).isEmpty();
    }

    /** Loads a module in the compiler activation (post-readiness failure witnesses). */
    void loadCompilerModule(ProtosModuleKey key) {
        withCompilerEntered(() -> loadModule(key));
    }

    /** Requests cancellation of the compiler Context from a thread not entered in it. */
    void cancel() {
        TruffleContext context = inner;
        if (context != null) {
            context.closeCancelled(null, "I190-A compiler frontend cancelled");
        }
    }

    /** Ends this owner and closes its compiler Context. Later use fails closed. */
    @Override
    public void close() {
        lock.lock();
        try {
            terminate(State.CLOSED, null);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Makes this owner terminal. Every reference to compiler-owned state (language Context,
     * Prelude, activation, Parser module and closure, guest error prototypes) and every test
     * callback is released; only inert diagnostics (state, failure text, identities, routes,
     * counters) remain. The owner's rejecting recognizer stays installed on the outer Context,
     * so the legacy parser never becomes a fallback. The compiler Context handle is released
     * only once its closure is confirmed: a cancelled Context may still be completing it.
     */
    private void terminate(State terminal, String reason) {
        if (state != State.CLOSED && state != State.FAILED) {
            state = terminal;
            failure = reason;
        }
        compilerReady = false;
        parse = null;
        parserModule = null;
        parseErrorPrototype = null;
        parserLimitPrototype = null;
        lexicalErrorPrototype = null;
        lexerLimitPrototype = null;
        activation = null;
        prelude = null;
        compilerContext = null;
        beforeSeedCompilation = NO_SEED_HOOK;
        beforeGuestParse = NO_PARSE_HOOK;
        TruffleContext context = inner;
        if (context != null && !context.isClosed() && !context.isEntered()) {
            try {
                context.close();
            } catch (RuntimeException alreadyClosing) {
                // A cancelled Context completes its own closure; the handle stays retained.
            }
        }
        releaseInnerIfClosed();
    }

    private void releaseInnerIfClosed() {
        TruffleContext context = inner;
        if (context != null && context.isClosed()) {
            innerClosureConfirmed = true;
            inner = null;
        }
    }

    // Trusted seed admission --------------------------------------------------------------------

    /**
     * Exact admission of trusted bootstrap sources: the packaged inventory must list exactly the
     * seed entries in order with the admitted contract, and a factory is selected only for an
     * exact physical path below the trusted root whose identity is listed and whose content has
     * the recorded SHA-256. A caller-controlled name never selects an entry.
     */
    static final class SeedAdmission {
        final Path root;
        final List<String> manifest;
        private final Map<String, SeedEntry> entries = new LinkedHashMap<>();

        SeedAdmission(Path root, List<SeedEntry> seed) throws IOException {
            this.root = root.toAbsolutePath().normalize();
            this.manifest = readManifest(this.root.resolve(MANIFEST));
            Set<String> unique = new HashSet<>(manifest);
            if (unique.size() != manifest.size()) {
                throw new IllegalStateException("I190-A corrupt manifest: duplicate identity");
            }
            for (SeedEntry entry : seed) {
                if (!CONTRACT.equals(entry.contract())) {
                    throw new IllegalStateException(
                            "I190-A stale seed contract for " + entry.identity());
                }
                if (entries.put(entry.identity(), entry) != null) {
                    throw new IllegalStateException("I190-A corrupt seed: duplicate entry");
                }
            }
            if (!manifest.equals(new ArrayList<>(entries.keySet()))) {
                throw new IllegalStateException(
                        "I190-A stale or corrupt manifest: inventory and seed differ");
            }
        }

        private static List<String> readManifest(Path path) throws IOException {
            byte[] bytes = Files.readAllBytes(path);
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (text.isEmpty() || !text.endsWith("\n") || text.indexOf('\r') >= 0) {
                throw new IllegalStateException("I190-A corrupt manifest: invalid line structure");
            }
            List<String> lines = List.of(text.substring(0, text.length() - 1).split("\n", -1));
            for (String line : lines) {
                if (!line.startsWith(IDENTITY_PREFIX) || !line.endsWith(".protos")
                        || line.contains("..") || line.contains("//") || line.contains("\\")) {
                    throw new IllegalStateException("I190-A corrupt manifest line: " + line);
                }
            }
            return lines;
        }

        /** The identity of a trusted packaged file, or {@code null} outside the trusted root. */
        String trustedIdentity(Path path) {
            Path exact = path.toAbsolutePath().normalize();
            if (!exact.startsWith(root) || exact.equals(root)) {
                return null;
            }
            return IDENTITY_PREFIX + root.relativize(exact).toString().replace('\\', '/');
        }

        /** The manifest identity of {@code path}, or {@code null}. */
        String manifestIdentity(Path path) {
            String identity = trustedIdentity(path);
            return identity != null && entries.containsKey(identity) ? identity : null;
        }

        Path pathOf(String identity) {
            return root.resolve(identity.substring(IDENTITY_PREFIX.length()));
        }

        /** Exact characters of a trusted source (UTF-8; an initial BOM and line ends are kept). */
        String exactText(String identity) {
            try {
                return new String(Files.readAllBytes(pathOf(identity)), StandardCharsets.UTF_8);
            } catch (IOException missing) {
                throw new IllegalStateException("I190-A missing trusted source " + identity);
            }
        }

        SurfaceSequence seedSurface(String identity, String characters) {
            SeedEntry entry = entries.get(identity);
            String actual = sha256(characters.getBytes(StandardCharsets.UTF_8));
            if (!actual.equals(entry.sha256())) {
                throw new IllegalStateException(
                        "I190-A seed admission: changed source " + identity);
            }
            return Objects.requireNonNull(entry.factory().get(), "seed factory result");
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    // Confined module resolution ----------------------------------------------------------------

    /**
     * The existing Standard Library resolver over the trusted packaged library: canonical {@code
     * std:} MODULE identities and confined relative SOURCE resolution from Standard Library
     * MODULE and SOURCE importers. Only trusted packaged files are ever loaded, and only manifest
     * sources before readiness; {@code app:}, {@code dep:}, foreign, project and arbitrary
     * filesystem sources are rejected by construction.
     */
    private final class ConfinedResolver implements ProtosModuleResolver {
        private final ProtosModuleResolver delegate;

        ConfinedResolver(Path root) {
            this.delegate = new ProtosStandardLibraryModuleResolver(
                    root.resolve(ProtosCoreResource.LIBRARY_DIRECTORY));
        }

        @Override
        public ProtosModuleKey resolve(String exactSpecifier, Optional<ProtosModuleKey> importingModule)
                throws Exception {
            if (!(exactSpecifier.startsWith("std:")
                    || exactSpecifier.startsWith("./") || exactSpecifier.startsWith("../"))) {
                admissionFailures.add("rejected import " + exactSpecifier);
                throw new IOException("I190-A compiler imports are confined");
            }
            return delegate.resolve(exactSpecifier, importingModule);
        }

        @Override
        public ProtosModuleSource loadSource(ProtosModuleKey key) throws Exception {
            ProtosModuleSource source = delegate.loadSource(key);
            Path path = source.physicalPath()
                    .orElseThrow(() -> new IOException("I190-A compiler sources are physical"));
            String identity = compilerReady
                    ? admission.trustedIdentity(path)
                    : admission.manifestIdentity(path);
            if (identity == null) {
                admissionFailures.add("unexpected dependency " + key.canonicalId());
                throw new IOException("I190-A unexpected compiler dependency " + key.canonicalId());
            }
            modulesLoaded.add(identity);
            return source;
        }
    }
}
