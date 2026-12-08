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
import com.oracle.truffle.api.RootCallTarget;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Protos-native compiler frontend owned by one requesting language Context.
 *
 * <p>On the first recognition demand the owner creates one private inner Truffle Context of the
 * same language, without I/O, thread, process or native permission and with null streams. Inside
 * it the ordinary Core is bootstrapped by the single {@link ProtosCoreBootstrap}, and the private
 * {@code Frontend} source of the Standard Library source tooling is loaded through the ordinary
 * module runtime with a confined resolver. Every bootstrap source runs the prepared code the
 * build produced for it, admitted from the private artifact packaged with the product; nothing of
 * the bootstrap is recognized or lowered. Exact admitted standard-library imports may also
 * restore their prepared executable code for the requesting Context's Source. Other sources
 * are recognized by the Protos frontend and projected to inert typed host data while the
 * private Context is entered; no guest value ever leaves it.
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
    /** The admitted prepared bootstrap artifact; inert metadata only. */
    private volatile PreparedAdmission admission;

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
            PreparedAdmission admitted = admission;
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
            admission = PreparedAdmission.admit(root);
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
     * Recognition of the private Context itself, after readiness only: a trusted packaged source
     * outside the prepared inventory is recognized by the Protos frontend of this same Context.
     * Inventory sources never reach recognition: {@link #preparedInCompiler} selects their
     * prepared code first.
     */
    @TruffleBoundary
    SurfaceSequence recognizeInCompiler(Source source) {
        Objects.requireNonNull(source, "source");
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("the private compiler Context is used outside its owner");
        }
        if (state != State.READY) {
            throw new IllegalStateException("the private compiler Context recognizes no source while " + state);
        }
        Path path = sourcePath(source);
        if (path == null || admission.trustedIdentity(path) == null) {
            throw new IllegalStateException("the private compiler Context compiles trusted sources only");
        }
        return parseEntered(admitHostSource(source.getCharacters()));
    }

    /**
     * The prepared code of a source compiled in the private Context, selected before any
     * recognition: only for a trusted physical file of the admitted inventory whose bytes have
     * the admitted digest and whose characters are exactly those bytes, while the owner lock is
     * held. During initialization every source must be such an entry; after readiness a trusted
     * source outside the inventory answers {@code null} and is recognized ordinarily. The standard
     * Object is selected only by its publication.
     */
    @TruffleBoundary
    RootCallTarget preparedInCompiler(ProtosLanguageContext compilerContext, Source source) {
        Objects.requireNonNull(source, "source");
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("the private compiler Context is used outside its owner");
        }
        State current = state;
        if (current != State.INITIALIZING && current != State.READY) {
            throw new IllegalStateException("the private compiler Context compiles no source while " + current);
        }
        PreparedAdmission admitted = admission;
        Path path = sourcePath(source);
        String identity = path == null ? null : admitted.trustedIdentity(path);
        if (identity == null) {
            throw new IllegalStateException("the private compiler Context compiles trusted sources only");
        }
        if (!admitted.contains(identity)) {
            if (current == State.INITIALIZING) {
                throw new IllegalStateException("no prepared bootstrap code for " + identity);
            }
            return null;
        }
        if (STANDARD_OBJECT.equals(identity)) {
            throw new IllegalStateException("the standard Object is prepared only for its publication");
        }
        String characters = admitHostSource(source.getCharacters());
        if (!strictUtf8Unchecked(admitted.exactBytes(identity)).equals(characters)) {
            throw new IllegalStateException("trusted source content differs from its admitted bytes " + identity);
        }
        return entryTarget(
                compilerContext,
                admitted.prepared(
                        identity, source, compilerContext.languageForRuntime()));
    }

    /**
     * Selects prepared code for an already resolved physical standard-library
     * source. The selected origin, exact characters and destination Source
     * remain authoritative; only executable construction is reused.
     */
    @TruffleBoundary
    RootCallTarget preparedForStandardModule(
            ProtosLanguageContext context, ProtosModuleKey key, Source source) {
        Path path = sourcePath(source);
        if (path == null || !ProtosStandardLibraryModuleResolver.owns(key)) {
            return null;
        }
        if (state != State.READY) {
            withCompilerEntered(() -> null);
        }
        if (state != State.READY) {
            throw new IllegalStateException(
                    "Protos compiler frontend is " + state
                            + (failure == null ? "" : ": " + failure));
        }

        PreparedAdmission admitted = admission;
        String relative = key.canonicalId().substring("std:".length());
        if (key.isModule()) {
            relative += "/" + ProtosStandardLibraryModuleResolver.MODULE_INITIALIZER;
        }
        String identity = IDENTITY_PREFIX
                + ProtosCoreResource.LIBRARY_DIRECTORY + "/" + relative;

        if (relative.startsWith("core/")
                || !admitted.contains(identity)
                || !path.endsWith(Path.of(relative))) {
            return null;
        }

        String characters = admitHostSource(source.getCharacters());
        byte[] bytes = characters.getBytes(StandardCharsets.UTF_8);
        boolean matches = admitted.sourceDigest(identity).equals(sha256(bytes));

        if (path.equals(admitted.pathOf(identity))) {
            if (!matches
                    || !identity.equals(admitted.trustedIdentity(path))
                    || !Arrays.equals(admitted.exactBytes(identity), bytes)) {
                throw new IllegalStateException(
                        "packaged library source differs from its prepared code " + identity);
            }
        } else if (!matches) {
            return null;
        }

        return entryTarget(
                context,
                admitted.prepared(identity, source, context.languageForRuntime()));
    }

    /**
     * The prepared code of the Core source {@code relative} of the selected application Core
     * directory, selected by the real bootstrap of the owner Context once this frontend is ready.
     * The identity is the standard Core identity of {@code relative}; content is compared before
     * any prepared code is read. A source of the packaged trusted Core must match its admitted
     * entry exactly. A source of another selected Core that differs from, or has no, standard entry
     * answers {@code null} and is compiled ordinarily; a matching one runs the prepared code. A
     * failure to read admitted prepared code fails the bootstrap and never selects recognition.
     */
    @TruffleBoundary
    RootCallTarget preparedForCore(
            ProtosLanguageContext context, Path coreDirectory, String relative, Source source) {
        if (state != State.READY) {
            throw new IllegalStateException(
                    "Protos compiler frontend is " + state + (failure == null ? "" : ": " + failure));
        }
        PreparedAdmission admitted = admission;
        String identity = IDENTITY_PREFIX + ProtosCoreResource.LIBRARY_DIRECTORY + "/core/"
                + relative.replace('\\', '/');
        if (STANDARD_OBJECT.equals(identity)) {
            throw new IllegalStateException("the standard Object is prepared only for its publication");
        }
        byte[] bytes = admitHostSource(source.getCharacters()).getBytes(StandardCharsets.UTF_8);
        boolean matches = admitted.contains(identity) && admitted.sourceDigest(identity).equals(sha256(bytes));
        if (admitted.isPackagedCore(coreDirectory)) {
            Path path = sourcePath(source);
            if (!matches || path == null || !identity.equals(admitted.trustedIdentity(path))
                    || !Arrays.equals(admitted.exactBytes(identity), bytes)) {
                throw new IllegalStateException("packaged Core source differs from its prepared code " + identity);
            }
        } else if (!matches) {
            return null;
        }
        return entryTarget(
                context,
                admitted.prepared(
                        identity, source, context.languageForRuntime()));
    }

    /**
     * The prepared code of the distribution-defined standard Object for its single publication in
     * {@code context}: the packaged trusted Object with its admitted Context-local projections.
     * Only the private Context while it initializes, or a ready owner, obtains it.
     */
    @TruffleBoundary
    RootCallTarget preparedObject(ProtosLanguageContext context) {
        boolean compiling = context.isCompilerContextForRuntime();
        if (compiling ? !lock.isHeldByCurrentThread() || state != State.INITIALIZING : state != State.READY) {
            throw new IllegalStateException("the standard Object is prepared only for its publication");
        }
        PreparedAdmission admitted = admission;
        byte[] bytes = admitted.exactBytes(STANDARD_OBJECT);
        Source source = context.materializeFileSource(
                admitted.pathOf(STANDARD_OBJECT), strictUtf8Unchecked(bytes));
        return entryTarget(
                context,
                admitted.preparedObject(
                        source, context.languageForRuntime()));
    }

    /** The prepared entry executable owned by the entered Context's language. */
    private static RootCallTarget entryTarget(ProtosLanguageContext context, ProtosPreparedCode code) {
        try {
            ProtosBytecodeRootNode root =
                    context.preparedCodeGroups(code).entryRoot();
            if (!root.admissibleForCurrentStandardPublication()) {
                throw new IllegalStateException(
                        "prepared bootstrap root has an inadmissible publication phase");
            }
            return root.getCallTarget();
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("invalid prepared bootstrap code", invalid);
        }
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

    static String strictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    static String strictUtf8Unchecked(byte[] bytes) {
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

    // Prepared bootstrap admission ------------------------------------------------------------

    /**
     * Exact admission of the prepared bootstrap artifact packaged with the product, as private
     * class resources below {@value #RESOURCES}. The authority is the packaged index: its bytes
     * must have the packaged digest, carry the known contract and the GraalVM/Truffle version of
     * the build, and name the SHA-256 of the trusted inventory, which must lie physically below
     * the trusted root and equal, in order, the LF-ended sequence of the indexed identities. Every
     * source line carries its consecutive ordinal, a unique identity, the digest of the source
     * bytes, a unique flat payload name and its digest; every Object projection line names an
     * initial Object member with a unique payload. Nothing else may follow before the exact end.
     *
     * <p>Only metadata is retained. A payload is read from its class resource and checked
     * against its digest each time it is required; it is then read as inert prepared code for
     * the destination Source. A missing, changed or unreadable payload is a terminal failure.
     *
     * <p>Every trusted file read is physically confined: as in the Standard Library resolver, the
     * real path of the file must lie below the real path of the trusted root, so a symbolic link
     * escaping the root is refused whatever its content digest.
     */
    static final class PreparedAdmission {
        static final String CONTRACT = "protos-prepared-bootstrap 1";
        static final String RESOURCES = "/META-INF/protos/bootstrap/";
        static final String INDEX = "index";
        static final String INDEX_DIGEST = "index.sha256";
        static final String EXPECTED_GRAALVM = "graalvm";
        /** The source-backed Closures of the standard Object, each with one admitted projection. */
        static final int OBJECT_PROJECTIONS = 7;

        private static final java.util.regex.Pattern DIGEST =
                java.util.regex.Pattern.compile("[0-9a-f]{64}");
        private static final java.util.regex.Pattern NUMBER =
                java.util.regex.Pattern.compile("0|[1-9][0-9]{0,8}");
        private static final java.util.regex.Pattern PAYLOAD =
                java.util.regex.Pattern.compile("[a-z0-9][a-z0-9-]*\\.code");

        private record Entry(String identity, String sourceSha256, String payload, String payloadSha256) {}

        private record Projection(int member, String payload, String payloadSha256) {}

        private final Path root;
        private final Path realRoot;
        private final Map<String, Entry> entries;
        private final List<Projection> projections;
        private final Function<String, byte[]> resources;

        private PreparedAdmission(
                Path root,
                Path realRoot,
                Map<String, Entry> entries,
                List<Projection> projections,
                Function<String, byte[]> resources) {
            this.root = root;
            this.realRoot = realRoot;
            this.entries = entries;
            this.projections = projections;
            this.resources = resources;
        }

        /** Admits the artifact packaged with the product for the trusted root {@code trustedRoot}. */
        static PreparedAdmission admit(Path trustedRoot) throws IOException {
            return admit(trustedRoot, PreparedAdmission::packagedResource);
        }

        /**
         * Admits the artifact whose resources {@code resources} answers by flat name, {@code null}
         * for an absent resource. The product always admits its packaged class resources.
         */
        static PreparedAdmission admit(Path trustedRoot, Function<String, byte[]> resources)
                throws IOException {
            Path root = trustedRoot.toAbsolutePath().normalize();
            Path realRoot = root.toRealPath();
            byte[] indexBytes = required(resources, INDEX);
            if (!singleLine(required(resources, INDEX_DIGEST)).equals(sha256(indexBytes))) {
                throw new IllegalStateException("prepared bootstrap index differs from its packaged digest");
            }
            String expectedVersion = singleLine(required(resources, EXPECTED_GRAALVM));
            String index = strictUtf8Unchecked(indexBytes);
            if (!index.endsWith("\n")) {
                throw new IllegalStateException("prepared bootstrap index is not terminated");
            }
            String[] lines = index.substring(0, index.length() - 1).split("\n", -1);
            int at = 0;
            requireLine(lines, at++, CONTRACT, "unknown prepared bootstrap contract");
            requireLine(lines, at++, "graalvm " + expectedVersion,
                    "prepared bootstrap code of another GraalVM version");
            String[] manifestLine = fields(lines, at++, "manifest", 2);
            String manifestDigest = digest(manifestLine[1]);
            byte[] manifest = Files.readAllBytes(confined(realRoot, root.resolve(MANIFEST)));
            if (!manifestDigest.equals(sha256(manifest))) {
                throw new IllegalStateException("packaged bootstrap inventory differs from the prepared index");
            }

            Map<String, Entry> entries = new LinkedHashMap<>();
            Set<String> payloads = new HashSet<>();
            StringBuilder inventory = new StringBuilder();
            while (at < lines.length && lines[at].startsWith("source ")) {
                String[] source = fields(lines, at++, "source", 6);
                if (number(source[1]) != entries.size()) {
                    throw new IllegalStateException("prepared bootstrap ordinals are not consecutive");
                }
                String identity = source[2];
                Entry entry = new Entry(identity, digest(source[3]), payload(source[4]), digest(source[5]));
                if (!identity.startsWith(IDENTITY_PREFIX) || entries.put(identity, entry) != null) {
                    throw new IllegalStateException("invalid or duplicate prepared identity " + identity);
                }
                if (!payloads.add(entry.payload())) {
                    throw new IllegalStateException("duplicate prepared payload " + entry.payload());
                }
                inventory.append(identity).append('\n');
            }
            if (!Arrays.equals(inventory.toString().getBytes(StandardCharsets.UTF_8), manifest)) {
                throw new IllegalStateException("prepared bootstrap sources differ from the packaged inventory");
            }
            if (!entries.containsKey(STANDARD_OBJECT)) {
                throw new IllegalStateException("prepared bootstrap artifact has no standard Object");
            }

            List<Projection> projections = new ArrayList<>();
            Set<Integer> members = new HashSet<>();
            while (at < lines.length && lines[at].startsWith("object-projection ")) {
                String[] projection = fields(lines, at++, "object-projection", 5);
                if (number(projection[1]) != 0) {
                    throw new IllegalStateException("Object projection outside the initial Object group");
                }
                int member = number(projection[2]);
                Projection admitted = new Projection(member, payload(projection[3]), digest(projection[4]));
                if (!members.add(member)) {
                    throw new IllegalStateException("duplicate Object projection member " + member);
                }
                if (!payloads.add(admitted.payload())) {
                    throw new IllegalStateException("duplicate prepared payload " + admitted.payload());
                }
                projections.add(admitted);
            }
            if (projections.size() != OBJECT_PROJECTIONS) {
                throw new IllegalStateException("prepared bootstrap artifact has an incomplete Object");
            }
            requireLine(lines, at, "end", "unknown prepared bootstrap index entry");
            if (at != lines.length - 1) {
                throw new IllegalStateException("prepared bootstrap index continues after its end");
            }

            PreparedAdmission admission = new PreparedAdmission(
                    root, realRoot, Collections.unmodifiableMap(entries), List.copyOf(projections), resources);
            for (String identity : entries.keySet()) {
                if (!identity.equals(admission.trustedIdentity(admission.pathOf(identity)))) {
                    throw new IllegalStateException("prepared identity outside the trusted root " + identity);
                }
            }
            return admission;
        }

        private static byte[] packagedResource(String name) {
            try (InputStream in = ProtosCompilerFrontend.class.getResourceAsStream(RESOURCES + name)) {
                return in == null ? null : in.readAllBytes();
            } catch (IOException unreadable) {
                throw new IllegalStateException("unreadable prepared bootstrap resource " + name, unreadable);
            }
        }

        private static byte[] required(Function<String, byte[]> resources, String name) {
            byte[] bytes = resources.apply(name);
            if (bytes == null) {
                throw new IllegalStateException("missing prepared bootstrap resource " + name);
            }
            return bytes;
        }

        /** The single LF-terminated line of a small metadata resource. */
        private static String singleLine(byte[] bytes) {
            String text = strictUtf8Unchecked(bytes);
            if (!text.endsWith("\n") || text.indexOf('\n') != text.length() - 1 || text.length() == 1) {
                throw new IllegalStateException("malformed prepared bootstrap metadata");
            }
            return text.substring(0, text.length() - 1);
        }

        private static void requireLine(String[] lines, int at, String expected, String failure) {
            if (at >= lines.length || !lines[at].equals(expected)) {
                throw new IllegalStateException(failure);
            }
        }

        private static String[] fields(String[] lines, int at, String kind, int count) {
            String[] fields = at < lines.length ? lines[at].split(" ", -1) : new String[0];
            if (fields.length != count || !fields[0].equals(kind)) {
                throw new IllegalStateException("malformed prepared bootstrap index entry " + (at + 1));
            }
            return fields;
        }

        private static String digest(String text) {
            if (!DIGEST.matcher(text).matches()) {
                throw new IllegalStateException("malformed prepared bootstrap digest");
            }
            return text;
        }

        private static int number(String text) {
            if (!NUMBER.matcher(text).matches()) {
                throw new IllegalStateException("malformed prepared bootstrap number " + text);
            }
            return Integer.parseInt(text);
        }

        private static String payload(String name) {
            if (!PAYLOAD.matcher(name).matches()) {
                throw new IllegalStateException("malformed prepared payload name " + name);
            }
            return name;
        }

        /** Whether {@code identity} is a source of the admitted inventory. */
        boolean contains(String identity) {
            return entries.containsKey(identity);
        }

        /** The admitted digest of the bytes of the inventory source {@code identity}. */
        String sourceDigest(String identity) {
            return entry(identity).sourceSha256();
        }

        /** Whether {@code coreDirectory} is the Core directory of the packaged trusted root. */
        boolean isPackagedCore(Path coreDirectory) {
            return coreDirectory.toAbsolutePath().normalize()
                    .equals(root.resolve(ProtosCoreResource.LIBRARY_DIRECTORY).resolve("core"));
        }

        private Entry entry(String identity) {
            Entry entry = entries.get(identity);
            if (entry == null) {
                throw new IllegalStateException("unexpected trusted source " + identity);
            }
            return entry;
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

        /** The exact bytes of an admitted inventory source whose content has its admitted digest. */
        byte[] exactBytes(String identity) {
            Entry entry = entry(identity);
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(confined(realRoot, pathOf(identity)));
            } catch (IOException unavailable) {
                throw new IllegalStateException(
                        "missing or unconfined trusted source " + identity, unavailable);
            }
            if (!entry.sourceSha256().equals(sha256(bytes))) {
                throw new IllegalStateException("changed trusted source " + identity);
            }
            return bytes;
        }

        private byte[] payloadBytes(String name, String digest) {
            byte[] bytes = resources.apply(name);
            if (bytes == null) {
                throw new IllegalStateException("missing prepared bootstrap payload " + name);
            }
            if (!digest.equals(sha256(bytes))) {
                throw new IllegalStateException("prepared bootstrap payload differs from its digest " + name);
            }
            return bytes;
        }

        /** The inert prepared code of the inventory source {@code identity} for {@code source}. */
        ProtosPreparedCode prepared(String identity, Source source) {
            return prepared(identity, source, null);
        }

        ProtosPreparedCode prepared(
                String identity, Source source, ProtosLanguage language) {
            Entry entry = entry(identity);
            byte[] bytes = payloadBytes(entry.payload(), entry.payloadSha256());
            try {
                return language == null
                        ? ProtosPreparedCode.read(bytes, source)
                        : language.admitPreparedCode(
                                source,
                                entry.payloadSha256(),
                                Map.of(),
                                () -> ProtosPreparedCode.read(bytes, source));
            } catch (IllegalArgumentException invalid) {
                throw new IllegalStateException("invalid prepared bootstrap code of " + identity, invalid);
            }
        }

        /**
         * The inert prepared code of the standard Object for {@code source}, associated with its
         * admitted post-publication projections by initial member.
         */
        ProtosPreparedCode preparedObject(Source source) {
            return preparedObject(source, null);
        }

        ProtosPreparedCode preparedObject(
                Source source, ProtosLanguage language) {
            Entry entry = entry(STANDARD_OBJECT);
            Map<Integer, byte[]> variants = new TreeMap<>();
            Map<Integer, String> variantDigests = new TreeMap<>();
            for (Projection projection : projections) {
                variants.put(projection.member(),
                        payloadBytes(projection.payload(), projection.payloadSha256()));
                variantDigests.put(
                        projection.member(), projection.payloadSha256());
            }
            byte[] initial = payloadBytes(entry.payload(), entry.payloadSha256());
            try {
                return language == null
                        ? ProtosPreparedCode.readObject(initial, variants, source)
                        : language.admitPreparedCode(
                                source,
                                entry.payloadSha256(),
                                variantDigests,
                                () -> ProtosPreparedCode.readObject(
                                        initial, variants, source));
            } catch (IllegalArgumentException invalid) {
                throw new IllegalStateException("invalid prepared bootstrap code of the standard Object", invalid);
            }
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
            PreparedAdmission admitted = admission;
            String identity = admitted.trustedIdentity(path);
            if (identity == null || (state == State.INITIALIZING && !admitted.contains(identity))) {
                throw new IOException("unexpected Protos compiler dependency " + key.canonicalId());
            }
            return source;
        }
    }
}
