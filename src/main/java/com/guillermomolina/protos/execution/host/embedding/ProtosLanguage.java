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

import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.Option;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.debug.DebuggerTags;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.instrumentation.ProvidedTags;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.Source;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import org.graalvm.options.OptionCategory;
import org.graalvm.options.OptionDescriptors;
import org.graalvm.options.OptionKey;
import org.graalvm.options.OptionStability;
import org.graalvm.options.OptionValues;

/**
 * Truffle language identity and per-polyglot-context entry boundary for Protos.
 *
 * <p>PLAT054: a standard Polyglot {@code Context.eval} executes a {@link ProtosHostEvalRootNode}
 * that places the module body in the Context's lazily created Protos Process, and {@code
 * Context.getBindings} returns the Context's read-only {@link ProtosHostBindingsScope}.
 */
@ProvidedTags({
    StandardTags.StatementTag.class,
    StandardTags.ExpressionTag.class,
    StandardTags.CallTag.class,
    StandardTags.RootTag.class,
    // I115-H4-B EXPERIMENTAL: required by default Bytecode DSL root body tagging.
    StandardTags.RootBodyTag.class,
    DebuggerTags.AlwaysHalt.class
})
@TruffleLanguage.Registration(
        id = ProtosLanguage.ID,
        name = "Protos",
        defaultMimeType = ProtosLanguage.MIME_TYPE,
        characterMimeTypes = ProtosLanguage.MIME_TYPE,
        contextPolicy = TruffleLanguage.ContextPolicy.SHARED)
@Option.Group(ProtosLanguage.ID)
public final class ProtosLanguage extends TruffleLanguage<ProtosLanguageContext> {
    public static final String ID = "protos";
    public static final String MIME_TYPE = "application/x-protos";

    @Option(
            name = "CoreRoot",
            help =
                    "Directory of the Protos Core library (protos/lib/core) used by a standard"
                            + " Polyglot embedding. When set it takes precedence over the language"
                            + " home and the Core packaged in the Protos JAR, and must name a Core"
                            + " directory.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<String> CORE_ROOT = new OptionKey<>("");

    /*
     * D205 (LIB022-B): the only authority of std:inspect. D208-A: it is independent of host
     * debugging (DAP) and selects no lowering.
     */
    @Option(
            name = "Inspect",
            help =
                    "Allow explicit, implementation-specific runtime inspection in this Context."
                            + " Independent of debugging and fixed for the life of the Context.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> INSPECT = new OptionKey<>(false);

    /**
     * D243-C: independent explicit embedding authorization.
     * Other Polyglot host permissions never imply Entropy authority.
     */
    @Option(
            name = "AllowEntropy",
            help =
                    "Explicitly grant secure host entropy to the initial RootActor"
                            + " of this Context. Independent of allowIO, allowHostAccess,"
                            + " sockets, filesystem, native access and inspection.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_ENTROPY = new OptionKey<>(false);

    /** Independent of allowAllAccess, I/O, foreign access, inspection and Entropy. */
    @Option(
            name = "AllowClock",
            help = "Explicitly grant wall-clock observation to this Context's initial RootActor module.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_CLOCK = new OptionKey<>(false);

    /**
     * Independent of allowAllAccess, I/O, host thread creation, foreign access, inspection,
     * Clock and Entropy: only this option provisions the monotonic Timing grant.
     */
    @Option(
            name = "AllowTiming",
            help = "Explicitly grant monotonic Timing to this Context's initial RootActor module.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_TIMING = new OptionKey<>(false);

    /**
     * EXTERNAL_PROCESS.md §1: independent explicit embedding selection of external OS execution.
     * allowCreateProcess, allowAllAccess, allowIO and every other permission neither imply nor
     * replace it; the host's process-creation permission remains a separate precondition.
     */
    @Option(
            name = "AllowExecution",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE,
            help = "Explicitly grant external OS execution to the initial RootActor of this Context.")
    static final OptionKey<Boolean> ALLOW_EXECUTION = new OptionKey<>(false);

    private static final LanguageReference<ProtosLanguage> REFERENCE =
            LanguageReference.create(ProtosLanguage.class);

    private final ProtosSourceCompiler sourceCompiler = new ProtosSourceCompiler();

    /*
     * PLAT084-C: executable code is owned by this language instance and shared by every
     * compatible Context of its Engine. Semantic and platform state (Process, Actors, modules,
     * resources, authority) stays in ProtosLanguageContext; none of the caches below retains a
     * Context, activation, guest object or resource.
     */

    /** Import-source targets of multi-context mode, by exact source identity and phase. */
    private final ConcurrentHashMap<SourceTargetKey, SourceTarget> importSourceTargets =
            new ConcurrentHashMap<>();

    /**
     * Executable projections of inert Closure templates whose prepared plan is absent, foreign or
     * of an inadmissible phase. Keys never retain a foreign physical plan or Engine.
     */
    private final ConcurrentHashMap<ExecutionPlanKey, ProtosClosureExecutionPlan>
            sharedBytecodeExecutionPlans = new ConcurrentHashMap<>();

    /*
     * I190 prepared bootstrap admission. Equivalent admitted payloads of
     * compatible Contexts retain one inert code identity in this language.
     * Admission and authority checks happen before accessing this map.
     */
    private final ConcurrentHashMap<PreparedAdmissionKey, ProtosPreparedCode>
            admittedPreparedCode = new ConcurrentHashMap<>();

    /*
     * Physical Bytecode DSL groups, including foreign inert templates
     * projected into this language. No Context or frontend is retained.
     */
    private final ConcurrentHashMap<
                    ProtosPreparedCode, ProtosPreparedCode.LocalGroups>
            preparedCodeGroups = new ConcurrentHashMap<>();

    /** Builtin wrapper targets, keyed only by their executable kind. */
    private final AtomicReferenceArray<RootCallTarget> builtinCallTargets =
            new AtomicReferenceArray<>(ProtosBuiltinCallRootNode.Kind.values().length);

    private volatile ProtosTaskCPrimeEntryExecution.Plan taskCPrimeEntryPlan;
    /** I158: lazy root of Task-free suspendible Actor initialization. */
    private volatile ProtosActorBootstrapCPrimeExecution.Plan actorBootstrapCPrimePlan;
    private volatile ProtosTextWriterCPrimeExecution.Plan textWriterCPrimePlan;
    private volatile ProtosTextReaderCPrimeExecution.Plan textReaderCPrimePlan;
    private volatile ProtosBufferedByteReaderCPrimeExecution.Plan bufferedByteReaderCPrimePlan;
    private volatile ProtosBufferedByteWriterCPrimeExecution.Plan bufferedByteWriterCPrimePlan;
    private volatile ProtosIoReleaseCPrimeExecution.Plan ioReleaseCPrimePlan;

    /*
     * Single-context assumption: Truffle invalidates compiled single-context paths when another
     * Context is initialized for this language instance. A shared explicit Engine may initialize
     * multi-context mode before the first Context executes, so every multi-context
     * specialization must be valid from the first execution.
     */
    @CompilationFinal private boolean singleContext = true;

    @Idempotent
    boolean isSingleContextForRuntime() {
        return singleContext;
    }

    @Override
    protected void initializeMultipleContexts() {
        super.initializeMultipleContexts();
        singleContext = false;
    }

    /** The language of {@code node}'s root, or of the entered Context when {@code node} is null. */
    static ProtosLanguage get(Node node) {
        return REFERENCE.get(node);
    }

    /**
     * Contexts share this language instance only when every Protos option has the same effective
     * value. The options are fixed for the life of a Context; equality is deliberately
     * conservative.
     */
    @Override
    protected boolean areOptionsCompatible(OptionValues firstOptions, OptionValues newOptions) {
        return firstOptions.get(CORE_ROOT).equals(newOptions.get(CORE_ROOT))
                && firstOptions.get(INSPECT).equals(newOptions.get(INSPECT))
                && firstOptions.get(ALLOW_ENTROPY).equals(newOptions.get(ALLOW_ENTROPY))
                && firstOptions.get(ALLOW_CLOCK).equals(newOptions.get(ALLOW_CLOCK))
                && firstOptions.get(ALLOW_TIMING).equals(newOptions.get(ALLOW_TIMING))
                && firstOptions.get(ALLOW_EXECUTION).equals(newOptions.get(ALLOW_EXECUTION));
    }

    /*
     * Import-source identity: every Source property that distinguishes one admitted source from
     * another except its characters, plus the standard Object publication phase, so
     * prepublication code is never shared with a postpublication request.
     */
    private record SourceTargetKey(
            String name,
            String path,
            java.net.URI uri,
            String mimeType,
            boolean internal,
            boolean interactive,
            boolean afterStandardPublication) {}

    private record SourceTarget(String characters, CallTarget target) {}

    /**
     * Returns the language-owned target of an admitted internal import source, compiling it with
     * {@code compile} on a miss or when the characters of the same identity changed. A target is
     * published only after successful compilation; nothing of the supplying Context, resolver,
     * frontend, activation or module instance is retained.
     */
    @TruffleBoundary
    CallTarget cachedImportSourceTarget(Source source, Function<Source, CallTarget> compile) {
        SourceTargetKey requested = sourceTargetKey(source, ProtosObjectValue.rootObject().isFrozen());
        String characters = source.getCharacters().toString();
        CallTarget[] lowered = new CallTarget[1];
        // Atomic per identity: concurrent equal requests obtain one target, and a failed
        // compilation propagates without replacing a previously successful entry. A target whose
        // lowering observed the other publication phase is never recorded under this key.
        SourceTarget entry =
                importSourceTargets.compute(
                        requested,
                        (ignored, previous) -> {
                            if (previous != null && previous.characters().equals(characters)) {
                                return previous;
                            }
                            CallTarget target = compile.apply(source);
                            if (loweredPhaseOrRequested(target, requested.afterStandardPublication())
                                    != requested.afterStandardPublication()) {
                                lowered[0] = target;
                                return previous;
                            }
                            return new SourceTarget(characters, target);
                        });
        if (lowered[0] == null) {
            return entry.target();
        }
        // Publication happened between the request and the lowering: the target is recorded
        // under the phase its lowering actually observed.
        // The published winner under that phase is returned, never a second candidate.
        CallTarget target = lowered[0];
        return importSourceTargets
                .compute(
                        sourceTargetKey(source, !requested.afterStandardPublication()),
                        (ignored, previous) ->
                                previous != null && previous.characters().equals(characters)
                                        ? previous
                                        : new SourceTarget(characters, target))
                .target();
    }

    /*
     * The identity of an admitted source. Its URI is an identity fact: a physical source carries
     * its file URI, a virtual module source the URI of its canonical ModuleKey assigned at
     * materialization, and any other admitted Source the URI it was given or the one Truffle
     * derived for it.
     */
    private static SourceTargetKey sourceTargetKey(Source source, boolean afterPublication) {
        return new SourceTargetKey(
                source.getName(),
                source.getPath(),
                source.getURI(),
                source.getMimeType(),
                source.isInternal(),
                source.isInteractive(),
                afterPublication);
    }

    /* The publication phase recorded by the lowering of a canonical Bytecode target. */
    private static boolean loweredPhaseOrRequested(CallTarget target, boolean requested) {
        return target instanceof RootCallTarget root
                        && root.getRootNode() instanceof ProtosBytecodeRootNode bytecode
                ? bytecode.loweredAfterStandardPublication()
                : requested;
    }

    int importSourceTargetCountForTesting() {
        return importSourceTargets.size();
    }

    /*
     * The publication phase is encoded in the verified prepared payload.
     * Source visibility, URI and exact content remain part of admission.
     */
    private record PreparedAdmissionKey(
            SourceTargetKey source,
            String characters,
            String payloadDigest,
            Map<Integer, String> projectionDigests) {}

    @TruffleBoundary
    ProtosPreparedCode admitPreparedCode(
            Source source,
            String payloadDigest,
            Map<Integer, String> projectionDigests,
            Supplier<ProtosPreparedCode> read) {
        PreparedAdmissionKey key = new PreparedAdmissionKey(
                sourceTargetKey(source, false),
                source.getCharacters().toString(),
                Objects.requireNonNull(payloadDigest, "payloadDigest"),
                Map.copyOf(projectionDigests));
        return admittedPreparedCode.computeIfAbsent(
                key, ignored -> Objects.requireNonNull(read.get(), "prepared code"));
    }

    @TruffleBoundary
    ProtosPreparedCode.LocalGroups preparedCodeGroups(ProtosPreparedCode code) {
        Objects.requireNonNull(code, "code");
        return preparedCodeGroups.computeIfAbsent(
                code, admitted -> admitted.newLocalGroups(this));
    }

    private record ExecutionPlanKey(
            ProtosClosureExecutionPlan.Template template, boolean afterStandardPublication) {}

    /**
     * The effective executable of {@code template} in this language for the current standard
     * Object publication phase. A miss lowers an ordinary template or restores
     * its admitted prepared Bytecode DSL group, never both.
     */
    ProtosClosureExecutionPlan executionPlanForTemplate(
            ProtosClosureExecutionPlan.Template template) {
        Objects.requireNonNull(template, "template");
        ExecutionPlanKey key =
                new ExecutionPlanKey(template, ProtosObjectValue.rootObject().isFrozen());
        ProtosClosureExecutionPlan existing = existingExecutionPlan(key);
        if (existing != null) {
            return existing;
        }
        return executionPlanForTemplateMiss(key);
    }

    /** TEST009-K: the host ConcurrentHashMap lookup is not part of partial evaluation. */
    @TruffleBoundary
    private ProtosClosureExecutionPlan existingExecutionPlan(ExecutionPlanKey key) {
        return sharedBytecodeExecutionPlans.get(key);
    }

    @TruffleBoundary
    private synchronized ProtosClosureExecutionPlan executionPlanForTemplateMiss(
            ExecutionPlanKey key) {
        ProtosClosureExecutionPlan existing = sharedBytecodeExecutionPlans.get(key);
        if (existing != null) {
            return existing;
        }
        ProtosPreparedCode.Member member = key.template().preparedMember();
        ProtosClosureExecutionPlan lowered;
        if (member == null) {
            lowered = ProtosClosureExecutionPlan.lowerForLanguage(
                    key.template(), this);
        } else {
            ProtosPreparedCode projection =
                    key.afterStandardPublication()
                            ? member.code().objectProjectionOrNull(member)
                            : null;

            lowered = projection != null
                    ? preparedCodeGroups(projection).entryPlan()
                    : preparedCodeGroups(member.code()).plan(member);

            if (lowered == null
                    || lowered.languageForRuntime() != this
                    || lowered.loweredAfterStandardPublication()
                            != key.afterStandardPublication()) {
                throw new IllegalStateException(
                        "prepared executable has no admissible projection");
            }
        }
        // The phase actually captured by the lowering is the plan's key; if publication happened
        // between the request and the lowering, the plan is recorded under its real phase. A plan
        // already published under that key wins and is never overwritten.
        ProtosClosureExecutionPlan published =
                sharedBytecodeExecutionPlans.putIfAbsent(
                        new ExecutionPlanKey(key.template(), lowered.loweredAfterStandardPublication()),
                        lowered);
        return published != null ? published : lowered;
    }

    /**
     * The effective executable of a prepared or template plan in this language: an already
     * prepared plan owned by this language and admissible for the current publication phase is
     * reused; any other plan is resolved through this language's executable cache by its inert
     * template. The entered Context is never part of the decision.
     */
    ProtosClosureExecutionPlan effectiveExecutionPlan(ProtosClosureExecutionPlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (plan.languageForRuntime() == this && plan.admissibleForCurrentStandardPublication()) {
            return plan;
        }
        return executionPlanForTemplate(plan.templateForRuntime());
    }

    int projectedBytecodeExecutionPlanCountForTesting() {
        return sharedBytecodeExecutionPlans.size();
    }

    /** The shared builtin wrapper target of {@code kind}; it consumes the invocation's body. */
    RootCallTarget builtinCallTarget(ProtosBuiltinCallRootNode.Kind kind) {
        RootCallTarget existing = builtinCallTargets.get(kind.ordinal());
        if (existing != null) {
            return existing;
        }
        return createBuiltinCallTargetOnCacheMiss(kind);
    }

    @TruffleBoundary
    private synchronized RootCallTarget createBuiltinCallTargetOnCacheMiss(
            ProtosBuiltinCallRootNode.Kind kind) {
        RootCallTarget existing = builtinCallTargets.get(kind.ordinal());
        if (existing == null) {
            existing = new ProtosBuiltinCallRootNode(this, kind).getCallTarget();
            builtinCallTargets.set(kind.ordinal(), existing);
        }
        return existing;
    }

    ProtosTaskCPrimeEntryExecution.Plan taskCPrimeEntryPlanForRuntime() {
        ProtosTaskCPrimeEntryExecution.Plan existing = taskCPrimeEntryPlan;
        return existing != null ? existing : createTaskCPrimeEntryPlanOnCacheMiss();
    }

    /** Lazy language-owned plan construction; kept out of partial evaluation on cache miss. */
    @TruffleBoundary
    private synchronized ProtosTaskCPrimeEntryExecution.Plan createTaskCPrimeEntryPlanOnCacheMiss() {
        if (taskCPrimeEntryPlan == null) {
            taskCPrimeEntryPlan = ProtosTaskCPrimeEntryExecution.createPlan(this);
        }
        return taskCPrimeEntryPlan;
    }

    ProtosActorBootstrapCPrimeExecution.Plan actorBootstrapCPrimePlanForRuntime() {
        ProtosActorBootstrapCPrimeExecution.Plan existing = actorBootstrapCPrimePlan;
        return existing != null ? existing : createActorBootstrapCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosActorBootstrapCPrimeExecution.Plan
            createActorBootstrapCPrimePlanOnCacheMiss() {
        if (actorBootstrapCPrimePlan == null) {
            actorBootstrapCPrimePlan = ProtosActorBootstrapCPrimeExecution.createPlan(this);
        }
        return actorBootstrapCPrimePlan;
    }

    ProtosTextWriterCPrimeExecution.Plan textWriterCPrimePlanForRuntime() {
        ProtosTextWriterCPrimeExecution.Plan existing = textWriterCPrimePlan;
        return existing != null ? existing : createTextWriterCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosTextWriterCPrimeExecution.Plan createTextWriterCPrimePlanOnCacheMiss() {
        if (textWriterCPrimePlan == null) {
            textWriterCPrimePlan = ProtosTextWriterCPrimeExecution.createPlan(this);
        }
        return textWriterCPrimePlan;
    }

    ProtosTextReaderCPrimeExecution.Plan textReaderCPrimePlanForRuntime() {
        ProtosTextReaderCPrimeExecution.Plan existing = textReaderCPrimePlan;
        return existing != null ? existing : createTextReaderCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosTextReaderCPrimeExecution.Plan createTextReaderCPrimePlanOnCacheMiss() {
        if (textReaderCPrimePlan == null) {
            textReaderCPrimePlan = ProtosTextReaderCPrimeExecution.createPlan(this);
        }
        return textReaderCPrimePlan;
    }

    ProtosBufferedByteReaderCPrimeExecution.Plan bufferedByteReaderCPrimePlanForRuntime() {
        ProtosBufferedByteReaderCPrimeExecution.Plan existing = bufferedByteReaderCPrimePlan;
        return existing != null ? existing : createBufferedByteReaderCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosBufferedByteReaderCPrimeExecution.Plan
            createBufferedByteReaderCPrimePlanOnCacheMiss() {
        if (bufferedByteReaderCPrimePlan == null) {
            bufferedByteReaderCPrimePlan = ProtosBufferedByteReaderCPrimeExecution.createPlan(this);
        }
        return bufferedByteReaderCPrimePlan;
    }

    ProtosBufferedByteWriterCPrimeExecution.Plan bufferedByteWriterCPrimePlanForRuntime() {
        ProtosBufferedByteWriterCPrimeExecution.Plan existing = bufferedByteWriterCPrimePlan;
        return existing != null ? existing : createBufferedByteWriterCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosBufferedByteWriterCPrimeExecution.Plan
            createBufferedByteWriterCPrimePlanOnCacheMiss() {
        if (bufferedByteWriterCPrimePlan == null) {
            bufferedByteWriterCPrimePlan = ProtosBufferedByteWriterCPrimeExecution.createPlan(this);
        }
        return bufferedByteWriterCPrimePlan;
    }

    ProtosIoReleaseCPrimeExecution.Plan ioReleaseCPrimePlanForRuntime() {
        ProtosIoReleaseCPrimeExecution.Plan existing = ioReleaseCPrimePlan;
        return existing != null ? existing : createIoReleaseCPrimePlanOnCacheMiss();
    }

    @TruffleBoundary
    private synchronized ProtosIoReleaseCPrimeExecution.Plan createIoReleaseCPrimePlanOnCacheMiss() {
        if (ioReleaseCPrimePlan == null) {
            ioReleaseCPrimePlan = ProtosIoReleaseCPrimeExecution.createPlan(this);
        }
        return ioReleaseCPrimePlan;
    }

    @Override
    protected ProtosLanguageContext createContext(Env env) {
        return new ProtosLanguageContext(this, env);
    }

    @Override
    protected OptionDescriptors getOptionDescriptors() {
        return new ProtosLanguageOptionDescriptors();
    }

    /**
     * PLAT054 host binding scope. Querying it never creates the Process. A driver-owned Context
     * (CLI, Test Tool, hosted session, debug host) supports no standard host evaluation and keeps
     * having no language top scope, so debugger and tooling observation stay activation-local.
     */
    @Override
    protected Object getScope(ProtosLanguageContext context) {
        return context.hostExecutionContextOrNullForRuntime() == null
                ? context.hostBindingsScope()
                : null;
    }

    /**
     * Context close: terminates the embedded Process, if one was created, while the Context can
     * still be entered (PROCESS_IO.md §28 Process-Control Boundary), then closes the private
     * compiler Context of this Context's frontend, if one was created.
     */
    @Override
    protected void finalizeContext(ProtosLanguageContext context) {
        context.finalizeEmbeddedProcess();
        context.finalizeCompilerFrontend();
    }

    /**
     * Last close step, reached also when a cancelled or exiting close skips finalization: the
     * embedded Process admits nothing more and its carriers are stopped without waiting, and the
     * compiler frontend releases its references.
     */
    @Override
    protected void disposeContext(ProtosLanguageContext context) {
        context.disposeEmbeddedProcess();
        context.disposeCompilerFrontend();
    }

    String languageHomeForRuntime() {
        return getLanguageHome();
    }

    /**
     * Protos owns concurrency through its Actor/Task/P runtime rather than through carrier identity.
     * The language/context implementation state reached by Truffle is safe for concurrent external
     * carrier entry after the I026-A4B1 audit; semantic Actor/Task state remains explicit in
     * ProtosActivation and is not stored in a thread local.
     */
    @Override
    protected boolean isThreadAccessAllowed(Thread thread, boolean singleThreaded) {
        return true;
    }

    @Override
    protected CallTarget parse(ParsingRequest request) {
        if (!request.getArgumentNames().isEmpty()) {
            throw new IllegalArgumentException(
                    "Protos top-level parsing does not accept host argument names");
        }
        // PLAT067-B: every Context uses the one proof-optimized lowering. The entered Context's
        // own Protos compiler frontend recognizes the source.
        Source source = request.getSource();
        ProtosLanguageContext context = ProtosLanguageContext.current();
        boolean internal = context.hostExecutionContextOrNullForRuntime() != null
                || context.isCompilerContextForRuntime();
        try {
            return new ProtosHostEvalRootNode(this, sourceCompiler.compileFor(context, source))
                    .getCallTarget();
        } catch (ParseError error) {
            if (internal) {
                throw error;
            }
            throw new ProtosEmbeddingException(
                    error.getMessage(),
                    source.createSection(
                            error.span().startOffset(), error.span().length()),
                    error.isUnexpectedEndOfSource());
        } catch (LexicalError error) {
            if (internal) {
                throw error;
            }
            int offset = error.offset().orElse(-1);
            throw new ProtosEmbeddingException(
                    error.getMessage(),
                    offset >= 0 ? source.createSection(offset, 0) : source.createUnavailableSection(),
                    false);
        }
    }
}
