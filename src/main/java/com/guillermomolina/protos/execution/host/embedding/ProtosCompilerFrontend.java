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

import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.ToolingProjection;
import com.guillermomolina.protos.execution.bootstrap.generated.GeneratedFrontendSeed;
import com.guillermomolina.protos.lexer.LexicalError;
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
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The Protos-native compiler frontend owned by one requesting language Context.
 *
 * <p>On the first recognition demand the owner creates one private inner Truffle Context of the
 * same language, without I/O, thread, process or native permission and with null streams. Inside
 * it the ordinary Core is bootstrapped by the single {@link ProtosCoreBootstrap}; every bootstrap
 * source is compiled from an admitted generated seed factory through the single
 * compile-from-Surface tail, and the private {@code Frontend} source of the Standard Library
 * source tooling is loaded through the ordinary module runtime with a confined resolver. From
 * then on every source of the owner is recognized by that Protos frontend and projected to inert
 * typed host data while the private Context is entered; no guest value ever leaves it.
 *
 * <p>The private Context hosts no Process, RootActor, Task or carrier and never owns a frontend
 * of its own: it is bound to this owner before it compiles any source. Coordination is
 * owner-local: one interruptible reentrant lock serializes overlapping use of one owner, and
 * independent owners share nothing. An initialization failure is terminal for the owner; an
 * ordinary lexical or syntax failure of a source leaves a ready owner usable.
 */
final class ProtosCompilerFrontend {
    private enum State {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        CLOSED,
        FAILED
    }

    /** A structural or lexical resource bound of the Protos frontend was exceeded. */
    static final class ResourceLimitException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String limit;
        private final long maximum;

        ResourceLimitException(String limit, long maximum) {
            super("Protos frontend resource limit exceeded: " + limit + " " + maximum);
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

    /** The generated Surface constructor contract this owner admits. */
    static final String CONTRACT = "protos-surface-ast 1";
    static final String IDENTITY_PREFIX = "protos/";
    static final String MANIFEST =
            ProtosCoreResource.LIBRARY_DIRECTORY + "/source/internal/bootstrap/sources.txt";
    static final String STANDARD_OBJECT = IDENTITY_PREFIX + "lib/core/Object.protos";
    static final ProtosModuleKey PARSER = ProtosStandardLibraryModuleResolver.moduleKey("source/parser");
    static final ProtosModuleKey LEXER = ProtosStandardLibraryModuleResolver.moduleKey("source/lexer");
    static final ProtosModuleKey FRONTEND = ProtosModuleKey.source("std:source/internal/Frontend.protos");

    /**
     * Compiler-owned state retained after readiness. It is published as one value and released
     * as one value, so a terminated owner keeps no reference to any guest object.
     */
    private record Compiler(
            TruffleContext context,
            ProtosActivation activation,
            ProtosClosureValue parseSource,
            ProtosClosureValue parseTooling,
            ProtosClosureValue lexSource,
            ProtosClosureValue sameObjectSource,
            Object parseErrorPrototype,
            Object parserLimitPrototype,
            Object lexicalErrorPrototype,
            Object lexerLimitPrototype) {}

    private final ProtosLanguageContext owner;
    private final ReentrantLock lock = new ReentrantLock();

    private volatile State state = State.UNINITIALIZED;
    private volatile String failure;
    private volatile Compiler compiler;
    /** The private Context while it is being bootstrapped; released once the owner is terminal. */
    private volatile TruffleContext initializing;
    /** The admitted packaged inventory; its seed factories are dropped at readiness. */
    private volatile SeedAdmission admission;

    ProtosCompilerFrontend(ProtosLanguageContext owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    // Recognition operations of the owner -------------------------------------------------------

    /** The written Surface tree of {@code source} for compilation in the owner Context. */
    @TruffleBoundary
    SurfaceSequence recognize(Source source) {
        Objects.requireNonNull(source, "source");
        return recognizeText(source.getCharacters());
    }

    /** The strictly recognized written Surface tree of {@code characters}. */
    @TruffleBoundary
    SurfaceSequence recognizeText(CharSequence characters) {
        String admitted = admitHostSource(characters);
        return withCompilerEntered(() -> parseEntered(admitted));
    }

    /** The strict tooling projection of {@code characters}: Program, pieces and source facts. */
    @TruffleBoundary
    ToolingProjection recognizeTooling(String characters) {
        String admitted = admitHostSource(characters);
        return withCompilerEntered(() -> {
            Object answer = invokeTranslating(
                    current().parseTooling(), admitted, boundedArguments(admitted, null));
            return ProtosGuestSurfaceProjection.projectTooling(answer, admitted);
        });
    }

    /** The strict lexical partition of {@code characters}: grammar tokens and trivia. */
    @TruffleBoundary
    LexicalProjection recognizeLexical(String characters) {
        String admitted = admitHostSource(characters);
        return withCompilerEntered(() -> {
            long scalars = admitted.codePointCount(0, admitted.length());
            Object answer = invokeTranslating(
                    current().lexSource(),
                    admitted,
                    List.of(new ProtosStringValue(admitted), Boolean.FALSE,
                            scalars, scalars + 1, Boolean.TRUE));
            if (!(answer instanceof ProtosObjectValue result)) {
                throw new IllegalStateException("Protos lexer answered no result record");
            }
            return ProtosGuestSurfaceProjection.projectLexical(
                    result.readLocalSlot("pieces").orElse(null), admitted);
        });
    }

    /**
     * Requires the {@code Object.protos} of the selected application Core directory to have the
     * written tree of the distribution-defined standard Object. The exact admitted packaged file
     * is accepted on its admitted evidence; any other file is compared with {@code
     * Frontend.sameObjectSource} in the private Context. Nothing is canonicalized or executed.
     *
     * @throws IOException when the selected Object is unreadable, is not strict UTF-8, or is
     *     structurally incompatible with the standard Object
     */
    @TruffleBoundary
    void requireCompatibleObject(Path selectedCoreDirectory) throws IOException {
        Path selected = selectedCoreDirectory.resolve("Object.protos").toAbsolutePath().normalize();
        byte[] selectedBytes = Files.readAllBytes(selected);
        String selectedText = strictUtf8(selectedBytes);
        boolean same = withCompilerEntered(() -> {
            SeedAdmission admitted = admission;
            Path standardPath = admitted.pathOf(STANDARD_OBJECT);
            byte[] standardBytes = admitted.exactBytes(STANDARD_OBJECT);
            if (selected.equals(standardPath) && Arrays.equals(standardBytes, selectedBytes)) {
                return true;
            }
            String standardText = strictUtf8Unchecked(standardBytes);
            Object answer = invokeTranslating(
                    current().sameObjectSource(),
                    selectedText,
                    List.of(new ProtosStringValue(standardText), new ProtosStringValue(selectedText)));
            if (!(answer instanceof Boolean result)) {
                throw new IllegalStateException("Protos Object comparison answered no Boolean");
            }
            return result;
        });
        if (!same) {
            throw new IOException("selected Core Object.protos is incompatible with the"
                    + " distribution-defined standard Object: " + selected);
        }
    }

    /**
     * Runs {@code action} with the compiler ready and its private Context entered, under the
     * owner-local lock. A recursive initialization of this owner fails closed.
     */
    <T> T withCompilerEntered(Supplier<T> action) {
        if (lock.isHeldByCurrentThread() && state == State.INITIALIZING) {
            throw new IllegalStateException("recursive Protos compiler frontend initialization");
        }
        TruffleSafepoint.setBlockedThreadInterruptible(null, ReentrantLock::lockInterruptibly, lock);
        try {
            ensureReady();
            TruffleContext context = current().context();
            Object previous = context.enter(null);
            try {
                return action.get();
            } finally {
                context.leave(null, previous);
            }
        } catch (RuntimeException | Error failed) {
            TruffleContext context = contextOrNull();
            if (context != null && (context.isCancelling() || context.isClosed())) {
                release(State.FAILED, "compiler Context cancelled or closed");
            }
            throw failed;
        } finally {
            lock.unlock();
        }
    }

    private Compiler current() {
        Compiler ready = compiler;
        if (ready == null) {
            throw new IllegalStateException(
                    "Protos compiler frontend is " + state + (failure == null ? "" : ": " + failure));
        }
        return ready;
    }

    private TruffleContext contextOrNull() {
        Compiler ready = compiler;
        return ready != null ? ready.context() : initializing;
    }

    private void ensureReady() {
        switch (state) {
            case READY -> { }
            case UNINITIALIZED -> initialize();
            case INITIALIZING -> throw new IllegalStateException(
                    "recursive Protos compiler frontend initialization");
            default -> throw new IllegalStateException(
                    "Protos compiler frontend is " + state + (failure == null ? "" : ": " + failure));
        }
    }

    // Initialization -------------------------------------------------------------------------

    private void initialize() {
        state = State.INITIALIZING;
        TruffleContext created = null;
        try {
            Path root = ProtosCoreResource.unpackedRootForRuntime(owner.env());
            admission = SeedAdmission.admit(root);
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
            initializing = created;
            Compiler ready;
            Object previous = created.enter(null);
            try {
                ready = bootstrapEntered(created, root);
            } finally {
                created.leave(null, previous);
            }
            admission = admission.withoutFactories();
            compiler = ready;
            initializing = null;
            state = State.READY;
        } catch (IOException unavailable) {
            release(State.FAILED, "trusted resources unavailable: " + unavailable.getMessage());
            IllegalStateException failed =
                    new IllegalStateException("Protos compiler frontend: " + failure, unavailable);
            closeAfterFailedInitialization(created, failed);
            throw failed;
        } catch (RuntimeException | Error failed) {
            boolean cancelled = created != null && (created.isCancelling() || created.isClosed());
            release(State.FAILED, cancelled ? "initialization cancelled" : "initialization failed: " + failed);
            closeAfterFailedInitialization(created, failed);
            throw failed;
        }
    }

    /**
     * Closes the private Context of a failed initialization. A cancelled Context completes its
     * own closure and an active one cannot be closed normally; both close with the requesting
     * Context. Any other close failure is kept with the initialization failure.
     */
    private static void closeAfterFailedInitialization(TruffleContext created, Throwable failed) {
        if (created == null || created.isClosed() || created.isCancelling() || created.isActive()) {
            return;
        }
        try {
            created.close();
        } catch (RuntimeException | Error closeFailure) {
            failed.addSuppressed(closeFailure);
        }
    }

    /** Runs only while the new private Context is entered. */
    private Compiler bootstrapEntered(TruffleContext created, Path root) throws IOException {
        ProtosLanguageContext compilerContext = ProtosLanguageContext.current();
        if (compilerContext == owner) {
            throw new IllegalStateException("the private compiler Context must not be its owner");
        }
        compilerContext.bindCompilerOwnerForRuntime(this);
        ProtosPrelude prelude = new ProtosCoreBootstrap()
                .bootstrap(root.resolve(ProtosCoreResource.LIBRARY_DIRECTORY).resolve("core"),
                        new ConfinedResolver(root));
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue parserModule = loadModule(PARSER, activation);
        ProtosObjectValue lexerModule = loadModule(LEXER, activation);
        ProtosObjectValue frontend = loadModule(FRONTEND, activation);
        return new Compiler(
                created,
                activation,
                closure(frontend, "parseSource"),
                closure(frontend, "parseTooling"),
                closure(frontend, "lexSource"),
                closure(frontend, "sameObjectSource"),
                slot(parserModule, "ParseError"),
                slot(parserModule, "ParserLimitError"),
                slot(lexerModule, "LexicalError"),
                slot(lexerModule, "LexerLimitError"));
    }

    private static ProtosObjectValue loadModule(ProtosModuleKey key, ProtosActivation activation) {
        return ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(key, activation);
    }

    private static Object slot(ProtosObjectValue object, String name) {
        return object.readLocalSlot(name)
                .orElseThrow(() -> new IllegalStateException("Protos frontend module has no " + name));
    }

    private static ProtosClosureValue closure(ProtosObjectValue module, String name) {
        if (slot(module, name) instanceof ProtosClosureValue operation) {
            return operation;
        }
        throw new IllegalStateException("Protos frontend operation " + name + " is not a Closure");
    }

    // Recognition inside the private Context ---------------------------------------------------

    /**
     * Recognition of the private Context itself. Before readiness only an exact trusted
     * inventory source with matching content selects its generated factory; afterwards only
     * trusted packaged sources are recognized, by the Protos frontend of this same Context, and
     * no factory is ever selected again.
     */
    @TruffleBoundary
    SurfaceSequence recognizeInCompiler(Source source) {
        Objects.requireNonNull(source, "source");
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("the private compiler Context is used outside its owner");
        }
        SeedAdmission admitted = admission;
        Path path = sourcePath(source);
        String identity = path == null ? null : admitted.trustedIdentity(path);
        if (identity == null) {
            throw new IllegalStateException("the private compiler Context compiles trusted sources only");
        }
        String characters = admitHostSource(source.getCharacters());
        if (state == State.INITIALIZING) {
            return admitted.seedSurface(identity, characters);
        }
        return parseEntered(characters);
    }

    private static Path sourcePath(Source source) {
        URI uri = source.getURI();
        if (uri == null || !"file".equals(uri.getScheme())) {
            return null;
        }
        return Path.of(uri).toAbsolutePath().normalize();
    }

    /** Recognizes {@code characters} with the private parser; the compiler must be entered. */
    private SurfaceSequence parseEntered(String characters) {
        List<Object> arguments = boundedArguments(characters, Boolean.FALSE);
        Object answer = invokeTranslating(current().parseSource(), characters, arguments);
        if (!(answer instanceof ProtosObjectValue result)) {
            throw new IllegalStateException("Protos parser answered no result record");
        }
        return ProtosGuestSurfaceProjection.project(result.readLocalSlot("root").orElse(null), characters);
    }

    /**
     * Arguments bounded by the source itself rather than by the public tooling defaults: every
     * piece but EOF holds at least one scalar, and every record needs a token or a single
     * wrapped child. A non-null {@code retain} selects the {@code parseSource} shape with host
     * diagnostics; {@code null} selects {@code parseTooling}.
     */
    private static List<Object> boundedArguments(String characters, Boolean retain) {
        long scalars = characters.codePointCount(0, characters.length());
        long bound = 4 * scalars + 8;
        ProtosStringValue text = new ProtosStringValue(characters);
        if (retain == null) {
            return List.of(text, scalars, scalars + 1, bound, bound);
        }
        return List.of(text, retain, scalars, scalars + 1, bound, bound, Boolean.TRUE);
    }

    private Object invokeTranslating(ProtosClosureValue operation, String characters, List<Object> arguments) {
        try {
            return ProtosClosureInvoker.invoke(operation, arguments, current().activation());
        } catch (ProtosSignalException signal) {
            throw translate(signal, characters);
        }
    }

    /**
     * Translates the established lexical, syntax and resource-limit failure families into inert
     * host diagnostics while the private Context is entered, from the private host diagnostic
     * detail the frontend attaches. A missing or invalid detail, and any other guest failure, is
     * an internal frontend failure rather than a source diagnostic.
     */
    RuntimeException translate(ProtosSignalException signal, String characters) {
        Compiler ready = current();
        ProtosObjectValue error = signal.error();
        Object family = error.parent().orElse(null);
        if (family == ready.parseErrorPrototype() || family == ready.lexicalErrorPrototype()) {
            try {
                String code = stringSlot(error, "code");
                int[] offsets = ProtosGuestSurfaceProjection.utf16Offsets(characters);
                long start = longSlot(error, "start");
                long end = longSlot(error, "end");
                if (start < 0 || start > end || end >= offsets.length) {
                    return new IllegalStateException("Protos frontend diagnostic has a malformed range");
                }
                if (code.isEmpty()) {
                    return new IllegalStateException("Protos frontend diagnostic has an empty code");
                }
                String message = stringSlot(error, "hostMessage");
                if (family == ready.lexicalErrorPrototype()) {
                    long hostOffset = longSlot(error, "hostOffset");
                    if (hostOffset < 0 || hostOffset >= offsets.length) {
                        return new IllegalStateException(
                                "Protos frontend diagnostic has a malformed host offset");
                    }
                    int position = offsets[(int) hostOffset];
                    return new LexicalError(message + " at UTF-16 source offset " + position, position);
                }
                SourceSpan span = new SourceSpan(offsets[(int) start], offsets[(int) end]);
                return "UNEXPECTED_EOF".equals(code)
                        ? ParseError.unexpectedEndOfSource(message, span)
                        : new ParseError(message, span);
            } catch (IllegalStateException malformed) {
                return malformed;
            }
        }
        if (family == ready.parserLimitPrototype() || family == ready.lexerLimitPrototype()) {
            return new ResourceLimitException(stringSlot(error, "limit"), longSlot(error, "maximum"));
        }
        return new IllegalStateException("Protos compiler frontend: unexpected guest failure");
    }

    private static String stringSlot(ProtosObjectValue object, String name) {
        if (object.readLocalSlot(name).orElse(null) instanceof ProtosStringValue string) {
            return string.value();
        }
        throw new IllegalStateException("Protos frontend diagnostic has no String " + name);
    }

    private static long longSlot(ProtosObjectValue object, String name) {
        if (object.readLocalSlot(name).orElse(null) instanceof Long value) {
            return value;
        }
        throw new IllegalStateException("Protos frontend diagnostic has no Integer " + name);
    }

    // Host source admission ------------------------------------------------------------------

    /**
     * Admits host source characters into a Protos String. Malformed UTF-16 is rejected at this
     * encoding boundary, reporting the first unpaired surrogate; it is never substituted.
     */
    static String admitHostSource(CharSequence characters) {
        String text = characters.toString();
        int unpaired = firstUnpairedSurrogate(text);
        if (unpaired >= 0) {
            throw new LexicalError(
                    "Source contains an unpaired UTF-16 surrogate at UTF-16 source offset " + unpaired,
                    unpaired);
        }
        return text;
    }

    private static int firstUnpairedSurrogate(String text) {
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (Character.isHighSurrogate(current)) {
                if (index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1))) {
                    index++;
                    continue;
                }
                return index;
            }
            if (Character.isLowSurrogate(current)) {
                return index;
            }
        }
        return -1;
    }

    private static String strictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private static String strictUtf8Unchecked(byte[] bytes) {
        try {
            return strictUtf8(bytes);
        } catch (CharacterCodingException malformed) {
            throw new IllegalStateException("trusted packaged source is not strict UTF-8", malformed);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    // Termination ----------------------------------------------------------------------------

    /**
     * Closes the private Context of a requesting Context that is closing normally, then releases
     * the compiler references. A failing close propagates and keeps the references, so the only
     * handle of the still open Context is never discarded. A cancelling Context is left to its
     * own closure, which completes with its parent. A terminal classification is preserved.
     */
    void close() {
        TruffleContext context = contextOrNull();
        if (context != null && !context.isClosed() && !context.isCancelling()) {
            context.close();
        }
        release(State.CLOSED, null);
    }

    /**
     * Releases compiler-owned references once the requesting Context is being disposed; Truffle
     * closes the private Context as a child of the requesting Context.
     */
    void dispose() {
        release(State.CLOSED, null);
    }

    /** Makes this owner terminal and releases every reference to compiler-owned state. */
    private void release(State terminal, String reason) {
        if (state != State.CLOSED && state != State.FAILED) {
            failure = reason;
            state = terminal;
        }
        compiler = null;
        initializing = null;
    }

    // Trusted seed admission ------------------------------------------------------------------

    /**
     * Exact admission of the trusted packaged bootstrap inventory. The packaged inventory bytes
     * must have the generated digest and equal the LF-ended sequence of generated entry
     * identities; every entry must carry the admitted contract and a unique identity below the
     * trusted root. A factory is selected only for an exact trusted path whose strict UTF-8
     * content has the generated digest, and only before readiness: {@link #withoutFactories()}
     * keeps the generated entries but makes every selection fail.
     *
     * <p>Every file read is physically confined: as in the Standard Library resolver, the real
     * path of the file must lie below the real path of the trusted root, so a symbolic link
     * escaping the root is refused whatever its content digest.
     */
    static final class SeedAdmission {
        private final Path root;
        private final Path realRoot;
        private final Map<String, GeneratedFrontendSeed.Entry> entries;
        private final boolean factories;

        private SeedAdmission(
                Path root, Path realRoot, Map<String, GeneratedFrontendSeed.Entry> entries, boolean factories) {
            this.root = root;
            this.realRoot = realRoot;
            this.entries = entries;
            this.factories = factories;
        }

        static SeedAdmission admit(Path trustedRoot) throws IOException {
            Path root = trustedRoot.toAbsolutePath().normalize();
            Path realRoot = root.toRealPath();
            if (!CONTRACT.equals(GeneratedFrontendSeed.CONTRACT)) {
                throw new IllegalStateException("generated frontend seed has a stale contract");
            }
            byte[] manifest = Files.readAllBytes(confined(realRoot, root.resolve(MANIFEST)));
            if (!GeneratedFrontendSeed.MANIFEST_SHA256.equals(sha256(manifest))) {
                throw new IllegalStateException("packaged frontend inventory differs from the generated seed");
            }
            Map<String, GeneratedFrontendSeed.Entry> entries = new LinkedHashMap<>();
            StringBuilder canonical = new StringBuilder();
            for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
                if (!CONTRACT.equals(entry.contract())) {
                    throw new IllegalStateException("stale seed contract for " + entry.identity());
                }
                if (entries.put(entry.identity(), entry) != null) {
                    throw new IllegalStateException("duplicate seed identity " + entry.identity());
                }
                canonical.append(entry.identity()).append('\n');
            }
            byte[] generated = canonical.toString().getBytes(StandardCharsets.UTF_8);
            if (!GeneratedFrontendSeed.MANIFEST_SHA256.equals(sha256(generated))
                    || !Arrays.equals(generated, manifest)) {
                throw new IllegalStateException("generated seed entries differ from the packaged inventory");
            }
            SeedAdmission admission = new SeedAdmission(root, realRoot, Map.copyOf(entries), true);
            for (String identity : entries.keySet()) {
                if (!identity.equals(admission.trustedIdentity(admission.pathOf(identity)))) {
                    throw new IllegalStateException("seed identity outside the trusted root " + identity);
                }
            }
            return admission;
        }

        SeedAdmission withoutFactories() {
            return new SeedAdmission(root, realRoot, entries, false);
        }

        /**
         * The identity of a trusted packaged file, or {@code null} when the file lies outside the
         * trusted root lexically or physically.
         */
        String trustedIdentity(Path path) {
            Path exact = path.toAbsolutePath().normalize();
            if (!exact.startsWith(root) || exact.equals(root)) {
                return null;
            }
            if (Files.exists(exact)) {
                try {
                    confined(realRoot, exact);
                } catch (IOException outside) {
                    return null;
                }
            }
            return IDENTITY_PREFIX + root.relativize(exact).toString().replace('\\', '/');
        }

        /** The real path of {@code path}, required to lie below {@code realRoot}. */
        private static Path confined(Path realRoot, Path path) throws IOException {
            Path real = path.toRealPath();
            if (!real.startsWith(realRoot) || real.equals(realRoot)) {
                throw new IOException("trusted source outside the trusted root: " + path);
            }
            return real;
        }

        Path pathOf(String identity) {
            if (!identity.startsWith(IDENTITY_PREFIX)) {
                throw new IllegalStateException("not a trusted identity " + identity);
            }
            return root.resolve(identity.substring(IDENTITY_PREFIX.length())).toAbsolutePath().normalize();
        }

        /** The exact bytes of an admitted inventory source whose content has its generated digest. */
        byte[] exactBytes(String identity) {
            GeneratedFrontendSeed.Entry entry = entries.get(identity);
            if (entry == null) {
                throw new IllegalStateException("unexpected trusted source " + identity);
            }
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(confined(realRoot, pathOf(identity)));
            } catch (IOException unavailable) {
                throw new IllegalStateException(
                        "missing or unconfined trusted source " + identity, unavailable);
            }
            if (!entry.sha256().equals(sha256(bytes))) {
                throw new IllegalStateException("changed trusted source " + identity);
            }
            return bytes;
        }

        SurfaceSequence seedSurface(String identity, String characters) {
            if (!factories) {
                throw new IllegalStateException("no seed factory is selectable after readiness");
            }
            if (!strictUtf8Unchecked(exactBytes(identity)).equals(characters)) {
                throw new IllegalStateException("trusted source content differs from its admitted bytes " + identity);
            }
            return Objects.requireNonNull(entries.get(identity).factory().get(), "seed factory result");
        }
    }

    // Confined module resolution --------------------------------------------------------------

    /**
     * The existing Standard Library resolver over the trusted packaged library, narrowed to
     * canonical {@code std:} identities and relative SOURCE imports. Only trusted packaged files
     * are loaded, and only inventory sources before readiness; {@code app:}, {@code dep:},
     * foreign, project and arbitrary filesystem sources are rejected.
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
                throw new IOException("Protos compiler imports are confined: " + exactSpecifier);
            }
            return delegate.resolve(exactSpecifier, importingModule);
        }

        @Override
        public ProtosModuleSource loadSource(ProtosModuleKey key) throws Exception {
            ProtosModuleSource source = delegate.loadSource(key);
            Path path = source.physicalPath()
                    .orElseThrow(() -> new IOException("Protos compiler sources are physical"));
            SeedAdmission admitted = admission;
            String identity = admitted.trustedIdentity(path);
            if (identity == null || (state == State.INITIALIZING && !admitted.entries.containsKey(identity))) {
                throw new IOException("unexpected Protos compiler dependency " + key.canonicalId());
            }
            return source;
        }
    }
}
