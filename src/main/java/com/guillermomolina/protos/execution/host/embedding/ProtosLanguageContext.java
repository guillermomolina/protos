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

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleFile;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** Host-side state owned by one initialized Polyglot Protos context. */
final class ProtosLanguageContext {
    private static final TruffleLanguage.ContextReference<ProtosLanguageContext> REFERENCE =
            TruffleLanguage.ContextReference.create(ProtosLanguage.class);

    private final ProtosLanguage language;
    private final TruffleLanguage.Env env;
    private volatile ProtosModuleResolver boundModuleResolver;
    /*
     * PERF033-A: the host wrapper owning this Context, bound once when the wrapper opens. It
     * replaces a per-entry thread-local marker so framework-owned entry (Value.execute) observes
     * the same Context-local platform services as wrapper-owned entry.
     */
    private volatile ProtosPolyglotExecutionContext hostExecutionContext;
    /*
     * PLAT054 standard Polyglot embedding. The scope exists from Context creation but is only a
     * view; the Process is created by the first host evaluation and never replaced afterwards.
     * standardEmbedding marks that this Context's Process is placed by the Context itself rather
     * than by a ProtosPolyglotExecutionContext host wrapper.
     */
    private final ProtosHostBindingsScope hostBindingsScope = new ProtosHostBindingsScope(this);
    private final Object embeddedProcessLock = new Object();
    private volatile boolean standardEmbedding;
    private volatile ProtosEmbeddedProcess embeddedProcess;
    /*
     * I115 LONG-6: PFactory-style numeric constructor associated with the
     * entered language Context, not with a call frame. It is established
     * once, by the first Core bootstrap or root entry. Alternative caller Core prototypes do
     * not redirect arithmetic promotion at individual call sites.
     */
    private volatile ProtosPrelude numericFactoryPrelude;

    void bindNumericFactoryPreludeForRuntime(ProtosPrelude prelude) {
        Objects.requireNonNull(prelude, "prelude");
        if (numericFactoryPrelude == null) {
            synchronized (this) {
                if (numericFactoryPrelude == null) {
                    numericFactoryPrelude = prelude;
                }
            }
        }
    }

    ProtosPrelude numericFactoryPreludeForRuntime() {
        ProtosPrelude selected = numericFactoryPrelude;
        if (selected == null) {
            throw new IllegalStateException(
                    "I115 LONG-6: numeric factory was not initialized by a root entry");
        }
        return selected;
    }
    /*
     * PLAT055 application module catalog: immutable, installed at most once, and only before the
     * Process bootstrap begins. Guarded by embeddedProcessLock, which the bootstrap also holds, so
     * installation is atomic with respect to it; null when the host installed no catalog.
     */
    private Map<String, String> applicationModules;
    /*
     * The Protos compiler frontend owned by this requesting Context, created on the first
     * recognition demand. A private compiler Context instead serves exactly one owner, bound
     * before it compiles any source; it never allocates a frontend of its own and hosts no
     * Process, yet may bootstrap Core and execute its confined modules while entered.
     */
    private ProtosCompilerFrontend compilerFrontend;
    private volatile ProtosCompilerFrontend servedFrontend;

    ProtosLanguageContext(ProtosLanguage language, TruffleLanguage.Env env) {
        this.language = Objects.requireNonNull(language, "language");
        this.env = Objects.requireNonNull(env, "env");
    }

    /**
     * D205 (LIB022-B): whether the host authorized {@code std:inspect} for this Context. Options are
     * fixed for the life of the Context, so no copy is retained here.
     */
    boolean inspectEnabledForRuntime() {
        return env.getOptions().get(ProtosLanguage.INSPECT);
    }

    ProtosHostBindingsScope hostBindingsScope() {
        return hostBindingsScope;
    }

    ProtosEmbeddedProcess embeddedProcessOrNull() {
        return embeddedProcess;
    }

    boolean isStandardEmbeddingForRuntime() {
        return standardEmbedding;
    }

    /**
     * Returns the embedded Process of this Context, bootstrapping it on the first valid host
     * evaluation. A failed bootstrap leaves no Process, so a later evaluation may bootstrap again;
     * once created, the Process is never recreated, even after it terminates. A Context owned by a
     * Protos host driver (CLI, Test Tool, hosted session) has its Process placed by that driver and
     * rejects standard host evaluation.
     */
    @TruffleBoundary
    ProtosEmbeddedProcess embeddedProcessForHostEntry() {
        ProtosEmbeddedProcess existing = embeddedProcess;
        if (existing != null) {
            return existing;
        }
        synchronized (embeddedProcessLock) {
            if (embeddedProcess == null) {
                if (hostExecutionContext != null) {
                    throw new ProtosEmbeddingException(
                            "this Context hosts a driver-owned Protos Process; standard host"
                                    + " evaluation is not available");
                }
                standardEmbedding = true;
                embeddedProcess = ProtosEmbeddedProcess.bootstrap(this);
            }
            return embeddedProcess;
        }
    }

    /**
     * Installs the application module catalog ({@link ProtosEmbeddedModules}). Bootstrap marks
     * {@code standardEmbedding} under the same lock before it starts, so a catalog is either fully
     * seen by the bootstrap or rejected; a failed bootstrap also closes installation.
     */
    @TruffleBoundary
    void installApplicationModules(Map<String, String> catalog) {
        Objects.requireNonNull(catalog, "catalog");
        synchronized (embeddedProcessLock) {
            synchronized (this) {
                if (applicationModules != null) {
                    throw new IllegalStateException(
                            "application modules are already installed in this Context");
                }
                if (standardEmbedding || embeddedProcess != null) {
                    throw new IllegalStateException(
                            "application modules must be installed before the Protos Process"
                                    + " of this Context starts");
                }
                if (hostExecutionContext != null) {
                    throw new IllegalStateException(
                            "this Context hosts a driver-owned Protos Process; application"
                                    + " modules are not available");
                }
                applicationModules = catalog;
            }
        }
    }

    /**
     * Binds this newly created private compiler Context to the frontend {@code owner} that created
     * it. Bound at most once, before any source is compiled and before any Process exists.
     */
    @TruffleBoundary
    void bindCompilerOwnerForRuntime(ProtosCompilerFrontend owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (embeddedProcessLock) {
            synchronized (this) {
                if (servedFrontend != null || compilerFrontend != null) {
                    throw new IllegalStateException("this Context already has a compiler frontend");
                }
                if (standardEmbedding || embeddedProcess != null || hostExecutionContext != null) {
                    throw new IllegalStateException(
                            "a private compiler Context must not host a Protos Process");
                }
                servedFrontend = owner;
            }
        }
    }

    /** Whether this is a private compiler Context serving the frontend of another Context. */
    boolean isCompilerContextForRuntime() {
        return servedFrontend != null;
    }

    /**
     * The compiler frontend owned by this requesting Context, created lazily on first use. It
     * creates no Process. A private compiler Context has none of its own.
     */
    @TruffleBoundary
    ProtosCompilerFrontend compilerFrontendForRuntime() {
        if (servedFrontend != null) {
            throw new IllegalStateException(
                    "a private compiler Context cannot own another compiler frontend");
        }
        synchronized (this) {
            if (compilerFrontend == null) {
                compilerFrontend = new ProtosCompilerFrontend(this);
            }
            return compilerFrontend;
        }
    }

    /**
     * The written Surface tree of {@code source} for compilation in this Context: recognized by
     * this Context's own frontend, or, in a private compiler Context, by the frontend it serves.
     */
    @TruffleBoundary
    SurfaceSequence recognizeForCompilation(Source source) {
        ProtosCompilerFrontend served = servedFrontend;
        if (served != null) {
            return served.recognizeInCompiler(source);
        }
        return compilerFrontendForRuntime().recognize(source);
    }

    /**
     * The prepared code selected for {@code source} before its recognition, or {@code null}. Only
     * a private compiler Context selects prepared code, through the frontend it serves.
     */
    @TruffleBoundary
    RootCallTarget preparedCodeForCompilation(Source source) {
        ProtosCompilerFrontend served = servedFrontend;
        return served == null ? null : served.preparedInCompiler(this, source);
    }

    /**
     * The prepared code of the Core source {@code relative} of the selected Core directory {@code
     * coreDirectory}, materialized as {@code source}, for the real Core bootstrap; {@code null}
     * when that source is compiled ordinarily.
     */
    @TruffleBoundary
    RootCallTarget preparedCoreCodeOrNull(Path coreDirectory, String relative, Source source) {
        ProtosCompilerFrontend served = servedFrontend;
        if (served != null) {
            return served.preparedInCompiler(this, source);
        }
        return compilerFrontendForRuntime().preparedForCore(this, coreDirectory, relative, source);
    }

    /** The prepared code of the standard Object for its single publication in this Context. */
    @TruffleBoundary
    RootCallTarget preparedStandardObjectForRuntime() {
        ProtosCompilerFrontend served = servedFrontend;
        return (served != null ? served : compilerFrontendForRuntime()).preparedObject(this);
    }

    /** Closes this Context's compiler frontend, if one was created, while it can still close. */
    void finalizeCompilerFrontend() {
        ProtosCompilerFrontend existing;
        synchronized (this) {
            existing = compilerFrontend;
        }
        if (existing != null) {
            existing.close();
        }
    }

    /**
     * Releases this Context's compiler frontend references at disposal, reached also after a
     * cancelled or exiting close; the private Context closes with this Context as its child.
     */
    void disposeCompilerFrontend() {
        ProtosCompilerFrontend existing;
        synchronized (this) {
            existing = compilerFrontend;
        }
        if (existing != null) {
            existing.dispose();
        }
    }

    /** The installed catalog, or {@code null}; read by the bootstrap under embeddedProcessLock. */
    Map<String, String> applicationModulesForBootstrap() {
        return applicationModules;
    }

    void finalizeEmbeddedProcess() {
        ProtosEmbeddedProcess existing = embeddedProcess;
        if (existing != null) {
            existing.finalizeForContextClose();
        }
    }

    void disposeEmbeddedProcess() {
        ProtosEmbeddedProcess existing = embeddedProcess;
        if (existing != null) {
            existing.abandonForContextDisposal();
        }
    }

    static ProtosLanguageContext current() {
        return REFERENCE.get(null);
    }

    static ProtosLanguageContext current(Node node) {
        return REFERENCE.get(node);
    }

    /**
     * Runtime/host acquisition for callers without a Node. TEST009-K: a host boundary so the
     * Polyglot entered-Context probe is not expanded by partial evaluation; Node-owned paths use
     * {@link #current(Node)}.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static ProtosLanguageContext currentIfEnteredForRuntime() {
        try {
            org.graalvm.polyglot.Context.getCurrent();
        } catch (IllegalStateException noEnteredContext) {
            return null;
        }
        return REFERENCE.get(null);
    }

    /**
     * Binds the module resolver private to the Process hosted by this Context; see {@link
     * ProtosContextBoundModuleResolver}. A Context is bound at most once.
     */
    void bindModuleResolverForRuntime(ProtosModuleResolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        synchronized (this) {
            if (boundModuleResolver != null) {
                throw new IllegalStateException("Process module resolver is already bound");
            }
            boundModuleResolver = resolver;
        }
    }

    void bindHostExecutionContextForRuntime(ProtosPolyglotExecutionContext host) {
        Objects.requireNonNull(host, "host");
        synchronized (this) {
            // A driver-owned Process would silently ignore an installed catalog.
            if (hostExecutionContext != null || standardEmbedding || applicationModules != null) {
                throw new IllegalStateException("host execution context is already bound");
            }
            hostExecutionContext = host;
        }
    }

    ProtosPolyglotExecutionContext hostExecutionContextOrNullForRuntime() {
        return hostExecutionContext;
    }

    ProtosModuleResolver boundModuleResolverForRuntime() {
        return boundModuleResolver;
    }

    /*
     * PLAT084-C: the C-prime executable plans are owned by the language and shared by its
     * compatible Contexts. Each invocation still carries its own Task, Actor, operation, buffers
     * and continuation state.
     */
    ProtosTaskCPrimeEntryExecution.Plan taskCPrimeEntryPlanForRuntime() {
        return language.taskCPrimeEntryPlanForRuntime();
    }

    ProtosActorBootstrapCPrimeExecution.Plan actorBootstrapCPrimePlanForRuntime() {
        return language.actorBootstrapCPrimePlanForRuntime();
    }

    ProtosTextWriterCPrimeExecution.Plan textWriterCPrimePlanForRuntime() {
        return language.textWriterCPrimePlanForRuntime();
    }

    ProtosTextReaderCPrimeExecution.Plan textReaderCPrimePlanForRuntime() {
        return language.textReaderCPrimePlanForRuntime();
    }

    ProtosBufferedByteReaderCPrimeExecution.Plan bufferedByteReaderCPrimePlanForRuntime() {
        return language.bufferedByteReaderCPrimePlanForRuntime();
    }

    ProtosBufferedByteWriterCPrimeExecution.Plan bufferedByteWriterCPrimePlanForRuntime() {
        return language.bufferedByteWriterCPrimePlanForRuntime();
    }

    ProtosIoReleaseCPrimeExecution.Plan ioReleaseCPrimePlanForRuntime() {
        return language.ioReleaseCPrimePlanForRuntime();
    }

    ProtosClosureExecutionPlan bytecodeExecutionPlanForEnteredClosure(
            ProtosClosureValue closure, ProtosClosureExecutionPlan template) {
        Objects.requireNonNull(closure, "closure");
        return bytecodeExecutionPlanForDefinition(closure.definition(), template);
    }

    /**
     * The effective executable of one semantic Closure definition/plan in this Context's language.
     *
     * <p>PLAT084-C: executable ownership is the language's. A plan already owned by this language
     * and admissible for the current publication phase is reused; otherwise the language's
     * executable cache resolves the plan's inert template. The entered Context does not take part
     * in the decision, so compatible Contexts share the executable while every semantic capture
     * stays with the invocation's own Closure.
     */
    ProtosClosureExecutionPlan bytecodeExecutionPlanForDefinition(
            CanonicalClosure definition, ProtosClosureExecutionPlan template) {
        Objects.requireNonNull(template, "template");
        if (definition != template.definitionForRuntime()) {
            throw new IllegalArgumentException(
                    "executable projection requires the template's own definition");
        }
        return language.effectiveExecutionPlan(template);
    }

    /** The prepared executable groups of this Context's language. */
    ProtosPreparedCode.LocalGroups preparedCodeGroups(ProtosPreparedCode code) {
        return language.preparedCodeGroups(code);
    }

    int projectedBytecodeExecutionPlanCountForTesting() {
        return language.projectedBytecodeExecutionPlanCountForTesting();
    }

    /** The language-owned builtin wrapper target of {@code body}'s executable kind. */
    RootCallTarget builtinCallTarget(
            com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody body) {
        return language.builtinCallTarget(ProtosBuiltinCallRootNode.kindOf(body));
    }

    ProtosLanguage languageForRuntime() {
        return language;
    }

    ProtosLanguage languageForTesting() {
        return languageForRuntime();
    }

    Source materializeModuleSource(ProtosModuleSource source) {
        Objects.requireNonNull(source, "source");
        Path physicalPath = source.physicalPath().orElse(null);
        if (physicalPath != null) {
            return materializeFileSource(physicalPath, source.characters());
        }
        return source.literalSource();
    }

    Source materializeFileSource(Path path, CharSequence characters) {
        Path exact = Objects.requireNonNull(path, "path").toAbsolutePath().normalize();
        Objects.requireNonNull(characters, "characters");
        if (servedFrontend != null) {
            /*
             * The private compiler Context reads only trusted packaged implementation resources
             * and has no I/O permission. The Source keeps the exact identity and characters and is
             * never shared through the language's Source cache with an application Context. It is
             * an internal implementation Source, so tools that exclude internal sources do not
             * observe the private compiler's roots among application execution.
             */
            return Source.newBuilder(ProtosLanguage.ID, characters, exact.toString())
                    .uri(exact.toUri())
                    .mimeType(ProtosLanguage.MIME_TYPE)
                    .cached(false)
                    .internal(true)
                    .build();
        }
        if (hostExecutionContext == null && standardEmbedding) {
            /*
             * PLAT054: the host owns this Context's I/O policy, which Protos cannot widen. Core and
             * library characters were already read as implementation resources, so the Source is
             * built from them without a TruffleFile and the guest gains no filesystem authority.
             */
            return Source.newBuilder(ProtosLanguage.ID, characters, exact.toString())
                    .uri(exact.toUri())
                    .mimeType(ProtosLanguage.MIME_TYPE)
                    .build();
        }
        ProtosPolyglotExecutionContext.admitPhysicalSourceForRuntime(exact);
        TruffleFile file = env.getPublicTruffleFile(exact.toString());
        return Source.newBuilder(ProtosLanguage.ID, file)
                .canonicalizePath(false)
                .content(characters)
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    /**
     * Compiles the source supplied by the ordinary module resolver. Only a
     * resolved physical standard-library source can select the prepared
     * executable admission; the private compiler keeps its own admission path.
     */
    @TruffleBoundary
    CallTarget compileAdmittedSource(ProtosModuleSource moduleSource) {
        Source source = materializeModuleSource(moduleSource);
        if (!isCompilerContextForRuntime()
                && moduleSource.physicalPath().isPresent()
                && ProtosStandardLibraryModuleResolver.owns(moduleSource.key())) {
            RootCallTarget prepared = compilerFrontendForRuntime()
                    .preparedForStandardModule(this, moduleSource.key(), source);
            if (prepared != null) {
                return prepared;
            }
        }
        return compileAdmittedSource(source);
    }

    /**
     * The single internal compilation entry of an already admitted Protos {@link Source}: Core
     * loading, initial modules, synchronous imports, structured module initialization and host
     * driver sources all reach it after source admission and host-specific readability checks.
     *
     * <p>In multi-context mode a cached internal source is resolved through the language-owned
     * import cache, which compiles a miss through the ordinary public parse route with an
     * uncached copy of the admitted Source, so Truffle's own source cache holds no second copy.
     * Single-context mode, explicitly uncached sources and private compiler Contexts
     * never consult or populate the ordinary import cache. Admitted prepared code is
     * shared through its language-owned executable groups.
     */
    @TruffleBoundary
    CallTarget compileAdmittedSource(Source source) {
        Objects.requireNonNull(source, "source");
        if (!ProtosLanguage.ID.equals(source.getLanguage())) {
            throw new IllegalArgumentException("Source belongs to another language");
        }
        if (isCompilerContextForRuntime()) {
            return parsePublic(source.isCached() ? uncachedCopy(source) : source);
        }
        if (!source.isCached() || language.isSingleContextForRuntime()) {
            return parsePublic(source);
        }
        return language.cachedImportSourceTarget(
                source, admitted -> parsePublic(uncachedCopy(admitted)));
    }

    /** The same source identity, characters and visibility, excluded from Truffle's cache. */
    private static Source uncachedCopy(Source source) {
        return Source.newBuilder(source).cached(false).build();
    }

    /**
     * The ordinary Truffle public parse route of {@code source}, without the language import
     * cache. Production compilation enters through {@link #compileAdmittedSource}.
     */
    CallTarget parsePublic(Source source) {
        Objects.requireNonNull(source, "source");
        if (!ProtosLanguage.ID.equals(source.getLanguage())) {
            throw new IllegalArgumentException("Source belongs to another language");
        }
        CallTarget parsed = env.parsePublic(source);
        // Runtime execution always enters the canonical Bytecode root, never the host eval entry.
        if (parsed instanceof RootCallTarget root
                && root.getRootNode() instanceof ProtosHostEvalRootNode hostEntry) {
            return hostEntry.bytecodeTarget();
        }
        return parsed;
    }

    TruffleLanguage.Env env() {
        return env;
    }
}
