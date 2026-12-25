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

import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedCaseOfCall;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedEnsureCall;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedErrorHandlerCall;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedStandardImportCall;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedStandardObjectCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedArrayMatchCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedIdentityMapAtIfAbsentCall;
import com.guillermomolina.protos.execution.ProtosStructuredMapQueryCalls.PreparedMapMatchCall;
import com.guillermomolina.protos.execution.ProtosStructuredMapQueryCalls.PreparedMapReadLookupCall;
import com.guillermomolina.protos.execution.ProtosStructuredMapUpdateCalls.PreparedMapAtPutCall;
import com.guillermomolina.protos.execution.ProtosStructuredMapUpdateCalls.PreparedMapRemoveCall;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosIdentity;
import com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosTask;
import java.util.List;
import com.guillermomolina.protos.execution.ProtosPreparedCalls.PreparedArgumentVector;
import com.guillermomolina.protos.execution.ProtosPreparedCalls.StructuredNativeInvocation;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedBooleanCall;
import com.guillermomolina.protos.execution.ProtosStructuredControlCalls.PreparedLoopCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedIndexedEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedArrayEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedBytesEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedEnvironmentEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedIdentityMapEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedMapEachCall;
import com.guillermomolina.protos.execution.ProtosStructuredEachCalls.PreparedValueEachCall;
import com.oracle.truffle.api.strings.TruffleString;
import com.guillermomolina.protos.execution.ProtosStructuredMapUpdateCalls.PreparedMapInitialDefinition;
import com.guillermomolina.protos.execution.ProtosFrameLocalBindings.ResolvedLexicalWriteTarget;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosBytesValue;

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosModuleBindingLocation;
import com.guillermomolina.protos.runtime.ProtosLexicalEnvironment;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosMapValue;
import com.guillermomolina.protos.runtime.ProtosExecutionContextValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.runtime.lookup.ProtosSlotLookupResult;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalIntrinsic;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.BytecodeLocation;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.LocalAccessor;
import com.oracle.truffle.api.bytecode.LocalRangeAccessor;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.bytecode.ContinuationRootNode;
import com.oracle.truffle.api.bytecode.EpilogExceptional;
import com.oracle.truffle.api.bytecode.EpilogReturn;
import com.oracle.truffle.api.bytecode.ForceQuickening;
import com.oracle.truffle.api.bytecode.GenerateBytecode;
import com.oracle.truffle.api.bytecode.Instrumentation;
import com.oracle.truffle.api.bytecode.Operation;
import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.bytecode.Prolog;
import com.oracle.truffle.api.bytecode.StoreBytecodeIndex;
import com.oracle.truffle.api.bytecode.Variadic;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.Cached.Exclusive;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.exception.AbstractTruffleException;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotTypeException;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.profiles.ConditionProfile;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.object.PropertyGetter;
import com.oracle.truffle.api.object.Shape;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.Source;

/**
 * The single Protos Bytecode DSL interpreter (I111-B / PLAT065-A).
 *
 * <p>It serves two kinds of physical roots. A genuine guest-semantic
 * top-level, module or Closure activation produced by {@link
 * CanonicalToBytecodeLowerer} is marked {@link #isSemanticActivationRoot()}.
 * Auxiliary structured-dispatch ({@link
 * ProtosStructuredDispatchLowerer}), Task C-prime entry and I/O C-prime roots
 * are created by their own builders and are unmarked, so they never appear
 * as guest frames. Automatic RootTag/RootBodyTag
 * tagging is enabled and applies to every physical root of this single
 * configuration, auxiliary roots included; the lowerer no longer emits an
 * explicit physical-root RootTag. Inline Closure
 * callbacks retain their nested semantic RootTag regions. The generated
 * interpreter does not infer guest identity from the mere existence of a
 * physical root. Object bodies are lowered inline
 * and never become roots. Lexically nested Closure roots are created in the same
 * {@code BytecodeRootNodes} parse as their owner. A captured Closure
 * binding is a shared cell held in a local of each root that reaches it, so
 * no root reads another root's frame.
 *
 * <p>Structured standard natives are not executed inside a semantic root. {@link
 * ProtosBuiltinCallRootNode} enters the auxiliary structured/C-prime root
 * of the Task C-prime entry plan once per such invocation and the semantic
 * root composes the returned C-prime continuation (PLAT014).
 *
 * <p>Each operation owns its implementation. Every call goes through
 * {@link ProtosFunctionCallDispatchers} (the {@code Call*Method}, {@code
 * GetMethod} and {@code CallRequest} operations); structured protocol state
 * lives with its domain owners ({@link ProtosPreparedCalls}, the structured
 * state families and {@link ProtosFrameLocalBindings}). The operations used only by auxiliary roots are
 * declared last.
 */
/*
 * Automatic physical root/body tags, root-scoped locals, materialized local
 * accesses and stored bytecode indices support tooling without a second
 * execution representation. Uninitialized locals retain their cleared state.
 * Runtime fields remain transient and are re-established by lowering or
 * execution; this interpreter has no BytecodeSerializer.
 */
@GenerateBytecode(
        languageClass = ProtosLanguage.class,
        enableYield = true,
        enableTagInstrumentation = true,
        enableBlockScoping = false,
        // a slow-path callback reads the root frame it was created over.
        enableMaterializedLocalAccesses = true,
        enableSerialization = true,
        storeBytecodeIndexInFrame = true,
        defaultUncachedThreshold = "4",
        enableTailCallHandlers = true,
        enableUncachedInterpreter = true,
        boxingEliminationTypes = {long.class, double.class},
        sourceContentSupplier = "loadSourceContent",
        tagTreeNodeLibrary = ProtosBytecodeTagTreeNodeExports.class,
        /*
         * PLAT070: internal Protos control transfers unwind directly through
         * generated frames. Active TryFinally cleanup runs for them; guest
         * TryCatch handlers never see them.
         */
        unwindExceptions = {
            ProtosNonLocalReturnException.class,
            ProtosTaskCancellationException.class
        })
@OperationProxy(value = ProtosNumberDivideNode.class, name = "NumberDivide")
@OperationProxy(value = ProtosIntegerBitwiseNode.class, name = "IntegerBitwise")
@OperationProxy(value = ProtosNumberNegativeNode.class, name = "NumberNegative")
@OperationProxy(value = ProtosRichCompareLtNode.class, name = "RichCompareLt")
@OperationProxy(value = ProtosRichCompareEqNode.class, name = "RichCompareEq")
@OperationProxy(value = ProtosRichCompareLeNode.class, name = "RichCompareLe")
@OperationProxy(value = ProtosRichCompareGtNode.class, name = "RichCompareGt")
@OperationProxy(value = ProtosRichCompareGeNode.class, name = "RichCompareGe")
@OperationProxy(value = ProtosExperimentalReadGlobalNode.class, name = "ReadGlobal")
@OperationProxy(value = ProtosExperimentalWriteGlobalNode.class, name = "SelectWriteGlobal")
// Fixed-arity calls and numeric operations shared by every source root.
@OperationProxy(value = ProtosCallNilaryMethodNode.class, name = "CallNilaryMethod")
@OperationProxy(value = ProtosCallUnaryMethodNode.class, name = "CallUnaryMethod", forceCached = true)
@OperationProxy(value = ProtosExperimentalGetMethodNode.class, name = "GetMethod")
@OperationProxy(value = ProtosExperimentalCallBinaryMethodNode.class, name = "CallBinaryMethod")
@OperationProxy(value = ProtosCallTernaryMethodNode.class, name = "CallTernaryMethod")
@OperationProxy(value = ProtosCallQuaternaryMethodNode.class, name = "CallQuaternaryMethod")
@OperationProxy(value = ProtosCallVarargsMethodNode.class, name = "CallVarargsMethod")
@OperationProxy(value = ProtosCallNamedMethodNode.class, name = "CallNamedMethod")
@OperationProxy(value = ProtosNumberAddNode.class, name = "NumberAdd")
@OperationProxy(value = ProtosNumberSubtractNode.class, name = "NumberSubtract")
@OperationProxy(value = ProtosNumberMultiplyNode.class, name = "NumberMultiply")
abstract class ProtosBytecodeRootNode extends RootNode implements BytecodeRootNode {
    protected ProtosBytecodeRootNode(
            ProtosLanguage language,
            FrameDescriptor frameDescriptor) {
        super(language, frameDescriptor);
    }

    /*
     * I111-B / PLAT065-A: whether this physical root is a genuine guest
     * semantic activation (module, top-level or Closure). False by default, so every auxiliary structured,
     * Task or I/O C-prime root of this single generated interpreter is
     * non-semantic without any global registry. Set once by
     * CanonicalToBytecodeLowerer#emitRootBody after endRoot(); a reparse
     * replays that lowering and re-establishes the same value.
     */
    @CompilationFinal private transient boolean semanticActivationRoot;

    final void markSemanticActivationRoot() {
        this.semanticActivationRoot = true;
    }

    final boolean isSemanticActivationRoot() {
        return semanticActivationRoot;
    }

    /**
     * (needsTraceAndProfileInstrumentation):
     * whether the internal trace probe is enabled. The JVM-start value of
     * {@link ProtosExperimentalTraceHooks#ENABLED}; false by default.
     */
    @NonIdempotent
    public final boolean needsTraceAndProfileInstrumentation() {
        return ProtosExperimentalTraceHooks.ENABLED;
    }

    /*: records ROOT_RETURN; the value is unchanged. */
    @InliningCutoff
    private void traceOrProfileReturn(VirtualFrame frame, BytecodeNode location, Object value) {
        ProtosExperimentalTraceHooks.record(
                ProtosExperimentalTraceHooks.Event.ROOT_RETURN,
                this,
                location.getBytecodeIndex(frame),
                value);
    }

    /*: records ROOT_EXCEPTION; the exception is unchanged. */
    @InliningCutoff
    private void traceOrProfileException(
            VirtualFrame frame, BytecodeNode location, AbstractTruffleException exception) {
        ProtosExperimentalTraceHooks.record(
                ProtosExperimentalTraceHooks.Event.ROOT_EXCEPTION,
                this,
                location.getBytecodeIndex(frame),
                exception);
    }

    /**
     * (InstrumentCall): records CALL after the
     * last argument of the experimental Call1 and returns it unchanged.
     * Present only in a BytecodeConfig that adds it.
     */
    @Instrumentation(storeBytecodeIndex = true)
    public static final class InstrumentCall {
        @Specialization
        public static Object perform(
                VirtualFrame frame,
                Object value,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecodeNode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            ProtosExperimentalTraceHooks.record(
                    ProtosExperimentalTraceHooks.Event.CALL, root, bytecodeIndex, value);
            return value;
        }
    }

    /**
     * (InstrumentCallReturn): records
     * CALL_RETURN for the experimental Call1 result and returns it unchanged.
     * Present only in a BytecodeConfig that adds it.
     */
    @Instrumentation(storeBytecodeIndex = true)
    public static final class InstrumentCallReturn {
        @Specialization
        public static Object perform(
                VirtualFrame frame,
                Object result,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecodeNode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            ProtosExperimentalTraceHooks.record(
                    ProtosExperimentalTraceHooks.Event.CALL_RETURN, root, bytecodeIndex, result);
            return result;
        }
    }

    /**
     *: the Bytecode DSL source content supplier. A
     * Source that already has characters or bytes is returned unchanged.
     * ProtosLanguage provides no content-recovery mechanism, so a Source
     * without content is also returned unchanged; no content is invented.
     */
    static Source loadSourceContent(ProtosLanguage language, Source source) {
        return source;
    }

    /**
     * Root exception interception shared by every root of the generated
     * Protos interpreter: genuine semantic activation roots and auxiliary
     * structured/C-prime roots must select Error handlers identically.
     */
    private static AbstractTruffleException interceptGuestException(
            AbstractTruffleException exception,
            VirtualFrame frame) {
        if (exception instanceof ProtosSignalException transfer) {
            selectGuestHandlerOnRootCrossing(transfer, frame == null ? null : frame.getArguments());
        }
        return exception;
    }

    /*
     * TEST009-E: the Error-path work of interceptGuestException, behind a host
     * boundary (it receives the frame-argument array, never the frame). Inlined,
     * the activation probing and handler selection were expanded
     * into the exception path of every compiled handler site.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static void selectGuestHandlerOnRootCrossing(
            ProtosSignalException transfer,
            Object[] frameArguments) {
        /*
         * An already selected transfer needs no further handler search.
         * Do not publish an activation merely to discover that selection
         * has already completed.
         */
        if (transfer.selectedHandlerFrame().isPresent()) {
            return;
        }

        if (frameArguments != null && ProtosFrameArguments.hasActivation(frameArguments)) {
            /*
             * Selection is semantic authority and must happen before the
             * Bytecode EH table starts crossed TryFinally cleanup. Repeated
             * root crossings are idempotent because the exact transfer
             * remembers the one selected handler token. The crossed
             * invocation's own dynamic-control state is read without
             * materializing its activation.
             */
            ProtosCoreErrors.selectHandlerIfNeeded(
                    ProtosFrameArguments.dynamicControlStateOrNull(frameArguments),
                    transfer);
        }
    }

    /**
     * Immutable reserved local-slot names of a composition item, carried as a
     * Bytecode constant operand of {@link ComposeLocalSlots}. A non-generic
     * carrier keeps the DSL-generated operand read a checked cast; a
     * parameterized {@code List<String>} operand forces an erased unchecked
     * cast in the generated interpreter.
     */
    public static final class ComposeReservedNames {
        private final java.util.List<String> names;
        private final String[] indexedNames;

        public ComposeReservedNames(java.util.List<String> names) {
            this.names = java.util.List.copyOf(names);
            this.indexedNames = this.names.toArray(new String[0]);
        }

        public java.util.List<String> names() {
            return names;
        }

        /** Internal read-only view for composition; consumers never write it. */
        String[] indexedNamesForComposition() {
            return indexedNames;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ComposeReservedNames that
                    && names.equals(that.names);
        }

        @Override
        public int hashCode() {
            return names.hashCode();
        }

        @Override
        public String toString() {
            return "ComposeReservedNames[names=" + names + "]";
        }
    }

    /**
     * Immutable binding metadata, independent of the generated physical accessors.
     * Root bindings follow allocation order; inline bindings retain semantic name
     * order and identify an ordinal in either the parameter or own-local range.
     */
    static final class LexicalFrameLayout {
        @CompilationFinal(dimensions = 1) private final String[] names;
        /* The scope-frame slot of a captured binding, else -1 (an ordinary local). */
        @CompilationFinal(dimensions = 1) private final int[] scopeSlots;
        @CompilationFinal(dimensions = 1) private final boolean[] parameters;
        @CompilationFinal(dimensions = 1) private final int[] ordinals;
        private final int region;
        private volatile int[] localOffsets;

        LexicalFrameLayout(String[] names, int[] scopeSlots) {
            this(names, scopeSlots, -1, new boolean[names.length], rootOrdinals(names.length));
        }

        LexicalFrameLayout(
                String[] names, int[] scopeSlots, int region,
                boolean[] parameters, int[] ordinals) {
            if (names.length != scopeSlots.length || names.length != parameters.length
                    || names.length != ordinals.length) {
                throw new IllegalArgumentException("inconsistent lexical frame layout");
            }
            this.names = names.clone();
            this.scopeSlots = scopeSlots.clone();
            this.region = region;
            this.parameters = parameters.clone();
            this.ordinals = ordinals.clone();
        }

        private static int[] rootOrdinals(int count) {
            int[] ordinals = new int[count];
            for (int index = 0; index < count; index++) {
                ordinals[index] = index;
            }
            return ordinals;
        }

        int size() {
            return names.length;
        }

        String name(int index) {
            return names[index];
        }

        /** The scope-frame slot of a captured binding, else -1. */
        int scopeSlot(int index) {
            return scopeSlots[index];
        }

        int region() {
            return region;
        }

        boolean isParameter(int index) {
            return parameters[index];
        }

        int ordinal(int index) {
            return ordinals[index];
        }

        /** Shares immutable coordinates, never a frame or an invocation's values. */
        @TruffleBoundary
        int[] localOffsets(BytecodeNode bytecode) {
            int[] offsets = localOffsets;
            if (offsets == null) {
                offsets = ProtosBytecodeLexicalFrameView.resolveLocalOffsets(bytecode, this);
                // Concurrent first observations may resolve the same layout independently.
                localOffsets = offsets;
            }
            return offsets;
        }

        /** The layout index of {@code name}, or {@code -1} for a name outside the layout. */
        @ExplodeLoop
        int indexOf(String name) {
            for (int index = 0; index < names.length; index++) {
                if (names[index].equals(name)) {
                    return index;
                }
            }
            return -1;
        }
    }

    static final LexicalFrameLayout EMPTY_LEXICAL_FRAME_LAYOUT =
            new LexicalFrameLayout(new String[0], new int[0]);

    @CompilationFinal private transient volatile LocalRangeAccessor lexicalFrameRange;

    final LocalRangeAccessor lexicalFrameRangeOrNull() {
        return lexicalFrameRange;
    }

    /** Publishes immutable coordinates once; invocation storage stays in each frame. */
    private synchronized void publishLexicalFrameRange(LocalRangeAccessor locals) {
        if (lexicalFrameRange != null) {
            return;
        }
        if (lexicalFrameLayout == null || locals.getLength() != lexicalFrameLayout.size()) {
            throw new IllegalStateException("inconsistent lexical frame range");
        }
        CompilerDirectives.transferToInterpreterAndInvalidate();
        lexicalFrameRange = locals;
    }

    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalRangeAccessor.class)
    public static final class BindLexicalFrameRange {
        @Specialization
        public static void perform(LocalRangeAccessor locals, @Bind ProtosBytecodeRootNode root) {
            if (root.lexicalFrameRange == null) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                root.publishLexicalFrameRange(locals);
            }
        }
    }

    /* The layout of a genuine Closure root, or null for any other root. */
    @CompilationFinal private transient LexicalFrameLayout lexicalFrameLayout;

    @CompilationFinal private transient boolean lexicalFrameEverEscaped;
    private final ConditionProfile escapedClosureFrameProfile =
            ConditionProfile.create();

    /*
     * TEST009-V: the exact root span, recorded by the lowerer only while the diagnostic stable
     * root identity is enabled, so a compiled root has a cross-run name without materializing
     * (reparsing) its lazy source information. Never read by guest execution.
     */
    private transient ProtosDiagnosticRootIdentity.Span diagnosticRootSpan;

    final void recordDiagnosticRootSpan(ProtosDiagnosticRootIdentity.Span span) {
        this.diagnosticRootSpan = span;
    }

    final ProtosDiagnosticRootIdentity.Span diagnosticRootSpan() {
        return diagnosticRootSpan;
    }

    /**
     * The default Truffle text unless {@link ProtosDiagnosticRootIdentity#PROPERTY} is set; then
     * the stable diagnostic target name that {@code engine.CompileOnly} can select across runs.
     */
    @Override
    public String toString() {
        if (ProtosDiagnosticRootIdentity.ENABLED && semanticActivationRoot) {
            return ProtosDiagnosticRootIdentity.targetName(diagnosticRootSpan);
        }
        return super.toString();
    }

    /* PERF038-C: set once, when the first guest exception crosses this root. */
    @CompilationFinal private transient boolean guestExceptionCrossed;

    /* demand-driven caller transport. An effective callee root
     * requests an optional exact caller Activation. Callers read the current
     * needs on every call; compiled callers fold them and are invalidated
     * when they change, while their inline cache entries stay. No
     * ancestral B5 array is retained.
     */
    static final int NEEDS_EXACT_ACTIVATION = 1;

    private final CallerNeeds callerNeeds = new CallerNeeds();

    /**
     * requests {@code need} for this root; see {@link CallerNeeds}.
     * Constant-folded to nothing once the need is registered.
     */
    final void requestCallerNeed(int need) {
        callerNeeds.request(need);
    }

    /** test and diagnostic access: whether {@code need} is registered. */
    final boolean hasCallerNeed(int need) {
        return callerNeeds.has(need);
    }

    /** the Assumption that the registered caller needs do not change. */
    final Assumption callerNeedsStability() {
        return callerNeeds.stability();
    }

    static final class CallerNeeds {
        @CompilationFinal private volatile int registered;
        @CompilationFinal private volatile Assumption stable =
                com.oracle.truffle.api.Truffle.getRuntime()
                        .createAssumption("Protos root caller needs");

        boolean has(int need) {
            return (current() & need) == need;
        }

        /* Whether no part of {@code need} was ever registered. */
        boolean lacks(int need) {
            return (current() & need) == 0;
        }

        /*
         * The registered needs. Compiled code that folds them depends on the
         * stability Assumption. A replaced Assumption is seen here only when
         * the compilation races with a registration, and is then retried.
         */
        private int current() {
            if (CompilerDirectives.inCompiledCode()
                    && CompilerDirectives.isPartialEvaluationConstant(this)
                    && !stable.isValid()) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
            }
            return registered;
        }

        Assumption stability() {
            return stable;
        }

        void request(int need) {
            if (!has(need)) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                register(need);
            }
        }

        /*
         * Interpreter only. The new state is complete before the previous
         * Assumption is invalidated, so code compiled against the new
         * Assumption always observes the registered need.
         */
        private synchronized void register(int need) {
            if ((registered & need) == need && stable.isValid()) {
                return;
            }
            registered |= need;
            Assumption previous = stable;
            stable = com.oracle.truffle.api.Truffle.getRuntime()
                    .createAssumption("Protos root caller needs");
            previous.invalidate();
        }
    }

    /*
     * PERF038-H / I107: conservative source-root execution capability. It is
     * the consumed EFFECTIVE_ROOT non-suspension proof of this emitted root
     * (CanonicalCompilationFacts): parameter binding, every default that may
     * be evaluated and the effective body after authorized lowerer
     * transformations, never the canonical body alone. It does not prove a
     * complete invocation: receiver evaluation, Object.call selection,
     * Context and ReturnHome remain the run-time guards of its consumers.
     * Recorded once per parse, before the root is published, and immutable
     * afterwards; never recomputed per call. Because it is compilation-final,
     * specialized direct call sites that cache this exact root consume it as
     * a compilation constant to omit suspension classification of the
     * outcome; an unproven root keeps every suspension check.
     */
    @CompilationFinal private transient boolean provablyNonSuspendingBody;

    final void recordProvablyNonSuspendingBody(boolean proven) {
        this.provablyNonSuspendingBody = proven;
    }

    final boolean provablyNonSuspendingBody() {
        return provablyNonSuspendingBody;
    }

    /*
     * Conservative static capability of this emitted root: its effective
     * body binds only ordinary parameters and evaluates only literals, reads
     * of those parameters and identity comparisons, so it never reads the
     * Task received from its caller. Recorded once per parse with the
     * non-suspension proof, immutable afterwards and never recomputed per
     * call. Missing evidence is false.
     */
    @CompilationFinal private transient boolean taskObservationProvenAbsent;

    final void recordTaskObservationProvenAbsent(boolean proven) {
        this.taskObservationProvenAbsent = proven;
    }

    final boolean taskObservationProvenAbsent() {
        return taskObservationProvenAbsent;
    }

    /*
     * Whether a direct call site that cached this exact root may leave the
     * caller's Task untransported. Requires the static capability together
     * with the non-suspension and unobservable-ReturnHome proofs of this
     * same root, no registered exact-activation caller need (compiled
     * consumers depend on callerNeedsStability(), so a later publication or
     * materialization deoptimizes them before the next omitted transport) and no enabled
     * trace probe. A materialized activation of an invocation entered this
     * way still recovers its exact caller, and therefore the caller's Task,
     * through the ordinary cold caller recovery.
     */
    final boolean admitsTaskTransportOmission() {
        return taskObservationProvenAbsent
                && provablyNonSuspendingBody
                && returnHomeProvenUnobservable
                && !needsTraceAndProfileInstrumentation()
                && callerNeeds.lacks(NEEDS_EXACT_ACTIVATION);
    }

    /*
     * a closure's whole lexical subtree (including defaults and nested
     * closures) cannot target this invocation's return home. The lowering
     * records the proof once on the physical callee root, so a cached direct
     * call does not inspect a closure's execution plan at runtime.
     */
    @CompilationFinal private transient boolean returnHomeProvenUnobservable;

    /*
     * valid while no published invocation owning a materialized
     * physical ReturnHome has been admitted to this proven no-home root.
     * Created once; invalidation is monotonic and the Assumption is never
     * recreated, so a reparse or repeated lowering cannot restore it.
     */
    @CompilationFinal private transient Assumption noPublishedPhysicalOwnerAssumption;

    /*
     * The standard Object publication state captured by the lowerer that emitted this root (the
     * same fact that selected generic or postpublication lowering). Recorded once per group
     * before any plan wraps the root; never resampled afterwards.
     */
    @CompilationFinal private transient boolean loweredAfterStandardPublication;

    final void recordLoweredAfterStandardPublication(boolean afterPublication) {
        loweredAfterStandardPublication = afterPublication;
    }

    final boolean loweredAfterStandardPublication() {
        return loweredAfterStandardPublication;
    }

    /**
     * The single executable phase rule: this root may run only while the standard Object
     * publication state equals the state its lowering observed. Publication is monotonic, so a
     * prepublication root is replaced by its postpublication projection once publication
     * happened, and a postpublication root can never run before publication.
     */
    final boolean admissibleForCurrentStandardPublication() {
        return declaredOverMaterializedFrame
                || loweredAfterStandardPublication == ProtosObjectValue.rootObject().isFrozen();
    }

    /*
     * the root of a callback literal declared over the
     * materialized frame of its declaring root. It reads that root's locals
     * through LoadDeclaredLocal, whose coordinates its template does not
     * hold, so it is never lowered again from its template alone. Its
     * prepublication lowering keeps the ordinary sends, which remain correct
     * after publication.
     */
    @CompilationFinal private transient boolean declaredOverMaterializedFrame;

    final void markDeclaredOverMaterializedFrame() {
        declaredOverMaterializedFrame = true;
    }

    final boolean declaredOverMaterializedFrame() {
        return declaredOverMaterializedFrame;
    }

    final void recordReturnHomeProvenUnobservable(boolean proven) {
        returnHomeProvenUnobservable = proven;
        if (proven && noPublishedPhysicalOwnerAssumption == null) {
            noPublishedPhysicalOwnerAssumption =
                    com.oracle.truffle.api.Truffle.getRuntime()
                            .createAssumption("Protos no published physical ReturnHome owner");
        }
    }

    final boolean returnHomeProvenUnobservable() {
        return returnHomeProvenUnobservable;
    }

    /**
     * cold entry admission of a published invocation. When the
     * activation owns a materialized physical ReturnHome, this proven no-home
     * root permanently switches its epilogues to the ordinary owned-home
     * completion. Never creates, binds, completes or closes a home.
     */
    final void admitPublishedPhysicalOwner(ProtosActivation activation) {
        if (!returnHomeProvenUnobservable()) {
            return;
        }
        if (!activation.ownsReturnHome()) {
            return;
        }
        ProtosReturnHome home = activation.returnHomeOrNullForRuntime();
        if (home == null || !home.isMaterialized()) {
            return;
        }
        Assumption assumption = noPublishedPhysicalOwnerAssumption;
        if (assumption != null) {
            assumption.invalidate();
        }
    }

    /**
     * whether the epilogues must run the owned physical-home
     * completion. Missing state fails conservatively.
     */
    final boolean needsPhysicalHomeCompletionInEpilogue() {
        if (!returnHomeProvenUnobservable()) {
            return true;
        }
        Assumption assumption = noPublishedPhysicalOwnerAssumption;
        return assumption == null || !assumption.isValid();
    }

    // Removed per-root numeric return-projection state.

    /**
     * records the physical layout of this genuine Closure root,
     * once per parse, before the root is published. A Closure root without
     * declared bindings records the empty layout, so its escaped frame still
     * has one frame-backed authority (for dynamically created names).
     */
    final void recordLexicalFrameLayout(LexicalFrameLayout layout) {
        this.lexicalFrameLayout = layout == null ? EMPTY_LEXICAL_FRAME_LAYOUT : layout;
    }

    /** The recorded layout, or {@code null} when this is not a genuine Closure root. */
    final LexicalFrameLayout lexicalFrameLayoutOrNull() {
        return lexicalFrameLayout;
    }

    /** Associates a debugger's original materialized frame with its exact Closure activation. */
    @TruffleBoundary
    final void ensureToolingLexicalFrameView(
            MaterializedFrame frame,
            BytecodeNode bytecode,
            int bytecodeIndex,
            ProtosActivation activation) {
        LexicalFrameLayout layout = lexicalFrameLayout;
        if (layout != null && activation.publishedClosureLexicalAuthorityForRuntime() == null) {
            installLexicalFrameView(frame, bytecode, bytecodeIndex, activation, layout);
        }
    }

    /*
     * a Java/Truffle internal failure that leaves this activation without
     * crossing EpilogForException still definitively abandons it.
     */
    @Override
    public Throwable interceptInternalException(
            Throwable t,
            VirtualFrame frame,
            BytecodeNode bytecodeNode,
            int bytecodeIndex) {
        closeOwnedReturnHome(frame, null);
        return t;
    }

    @Override
    public AbstractTruffleException interceptTruffleException(
            AbstractTruffleException exception,
            VirtualFrame frame,
            BytecodeNode bytecodeNode,
            int bytecodeIndex) {
        /*
         * PERF038-C: a root no guest exception has crossed yet compiles this
         * interception as a deoptimization; the first crossing invalidates
         * that code once and every crossing then runs the unchanged work.
         */
        if (!guestExceptionCrossed) {
            CompilerDirectives.transferToInterpreterAndInvalidate();
            guestExceptionCrossed = true;
        }
        /*
         * CLI008-C1: Protos exceptions carry no location node, so the guest stack trace has no
         * bytecode index for the frame they are raised in. Record the first semantic crossing on
         * the occurrence itself; this runs only while an exception is already unwinding.
         * I111-B: an auxiliary root is never that semantic crossing.
         */
        if (semanticActivationRoot) {
            ProtosDiagnosticTraceCapture.recordOrigin(exception, frame, bytecodeNode, bytecodeIndex);
        }
        return interceptGuestException(exception, frame);
    }

    /**
     * PERF025-H1 sole operand seam for "the current activation" of a semantic source root (see
     * {@code CanonicalToBytecodeLowerer#emitCurrentActivation}). A guarded ordinary send, a stable
     * direct Closure call, or a Task-owned direct source Closure entry enters the root with a
     * compact source-call ABI and no rich activation. The root has no activation prologue: the
     * exact activation is materialized only when an operation that actually needs it executes,
     * at most once, and is published into frame argument 0 (see {@link
     * ProtosFrameArguments#activation}), so the body, root exception interception and debugger
     * scopes all observe one activation identity. A frame that already carries an activation
     * returns it unchanged.
     */
    /**
     * root entry does not install a materialized-frame
     * lexical authority.
     *
     * Admitted module bindings use the existing frame-native creation
     * transition. The first establishment installs durable authority
     * while the executing frame is live. Before any establishment,
     * there is no frame-owned lexical state to preserve on exit,
     * exception or suspension.
     *
     * Keeping the Prolog preserves the Bytecode DSL root shape.
     *
     * (EnterCalleeContext): every source root is entered with
     * the same B5 invocation header and runs the same empty prologue. No
     * ProtosActivation is materialized and no Object.call, ReturnHome, Task
     * or suspension check runs.
     */
    @Prolog(storeBytecodeIndex = false)
    public static final class EnterRoot {
        @Specialization
        public static void perform() {
            // No eager activation or compilation-profile state.
        }
    }

    /** The normal-return epilogue of a source root. */
    @EpilogReturn(storeBytecodeIndex = true)
    public static final class EpilogForReturn {
        /*
         * the primitive Boolean carrier of a native comparison or
         * Boolean selection never escapes the physical root; the externally
         * observable result is canonical true/false.
         */
        @Specialization
        public static Object doBoolean(
                boolean value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecodeNode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            return perform(Boolean.valueOf(value), frame, root, bytecodeNode, bytecodeIndex);
        }

        @Specialization(replaces = "doBoolean")
        public static Object perform(
                Object value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecodeNode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            root.retainPublishedClosureFrameOnExit(frame, bytecodeNode, bytecodeIndex);
            if (root.needsTraceAndProfileInstrumentation()) {
                root.traceOrProfileReturn(frame, bytecodeNode, value);
            }
            // A suspended invocation retains its owned ReturnHome.
            // Normal completion closes only the home owned by this root.
            if (root.needsPhysicalHomeCompletionInEpilogue()) {
                closeOwnedReturnHome(frame, value);
            }
            return value;
        }
    }

    /**
     * The exceptional root epilogue preserves published lexical state,
     * records diagnostics and completes the root's owned return home.
     * The original guest exception propagates unchanged.
     */
    @EpilogExceptional(storeBytecodeIndex = true)
    public static final class EpilogForException {
        @Specialization
        public static void perform(
                AbstractTruffleException exception,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecodeNode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            root.retainPublishedClosureFrameOnExit(frame, bytecodeNode, bytecodeIndex);
            if (root.needsTraceAndProfileInstrumentation()) {
                root.traceOrProfileException(frame, bytecodeNode, exception);
            }
            // A guest Error definitively leaves this invocation.
            // Captured ReturnHomes remain owned by their outer roots.
            if (root.needsPhysicalHomeCompletionInEpilogue()) {
                closeOwnedReturnHome(frame, null);
            }
        }
    }

    /*
     * Closes the materialized ReturnHome
     * this activation owns when it terminates. A Bytecode DSL suspension is
     * not a termination; captured homes
     * and the unobservable marker are never owned; closing is idempotent.
     */
    static void closeOwnedReturnHome(VirtualFrame frame, Object result) {
        ProtosReturnHome owned =
                ProtosFrameArguments.ownedReturnHomeOrNull(frame.getArguments());
        if (owned == null) {
            return;
        }
        if (result instanceof ContinuationResult) {
            // The release root's own Yield is not a termination.
            return;
        }
        owned.closeOwned();
    }

    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "callerReference")
    public static final class CurrentActivation {
        /*
         * PERF038-C: the already-published activation and the unpublished
         * state are separate specializations, so a site that has only ever
         * seen one state compiles no path for the other. The guard is
         * re-evaluated on every execution.
         *
         * I113: with {@code callerReference} (PERF038-D, the former
         * CurrentCallerReference) an unpublished frame answers its compact
         * arguments instead of materializing; otherwise both specializations
         * return exactly what ProtosFrameArguments.activation returns.
         *
         * a resumed continuation frame reads the caller its
         * dispatcher sealed into B5[3] at suspension; it never relies on
         * active-stack recovery of a returned caller frame.
         */
        @Specialization(guards = "hasPublishedActivation(frame)")
        public static Object published(boolean callerReference, @Bind VirtualFrame frame) {
            return ProtosFrameArguments.publishedActivation(frame.getArguments());
        }

        @Specialization(guards = "!hasPublishedActivation(frame)")
        public static Object unpublished(
                boolean callerReference,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            if (callerReference) {
                /*
                 * every caller-reference consumer is a send or call
                 * selection that reads this root's effective Prelude from
                 * its own arguments.
                 */
                return frame.getArguments();
            }
            // publishing this root's own activation is a caller need.
            root.requestCallerNeed(NEEDS_EXACT_ACTIVATION);
            return ProtosFrameArguments.activation(frame);
        }

        @NonIdempotent
        static boolean hasPublishedActivation(VirtualFrame frame) {
            return ProtosFrameArguments.hasPublishedActivation(frame.getArguments());
        }
    }

    // ---- Closure parameter binding -------------------------------------------------

    /*
     * parameter operations. Supplied positional values keep their B5
     * offsets after publication, so a parameter is read from the frame
     * arguments in every state and stored immediately in its local or cell by
     * the lowering; no activation is materialized to bind a parameter. D203:
     * a position the call did not supply reads canonical null; no
     * Closure-binding operation signals an argument-count Error.
     */

    /** Supplied positional argument {@code index}, or canonical null (D203). */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = int.class, name = "index")
    public static final class LoadSuppliedArgument {
        @Specialization
        public static Object perform(int index, @Bind VirtualFrame frame) {
            return ProtosFrameArguments.compactSuppliedArgumentOrNull(frame.getArguments(), index);
        }
    }


    /**
     * experimental grouped positional parameter initialization.
     *
     * The supplied B5 argument suffix is copied directly into the
     * consecutively allocated parameter locals. Missing arguments
     * retain the canonical Protos null value. No activation or
     * lexical context is materialized by this operation.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalRangeAccessor.class, name = "locals")
    public static final class CopySuppliedArguments {
        @Specialization
        @ExplodeLoop
        public static void perform(
                LocalRangeAccessor locals,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecodeNode) {
            for (int index = 0; index < locals.getLength(); index++) {
                locals.setObject(
                        bytecodeNode,
                        frame,
                        index,
                        ProtosFrameArguments.compactSuppliedArgumentOrNull(
                                frame.getArguments(), index));
            }
        }
    }

    /** Whether the call supplied positional argument {@code index}. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = int.class, name = "index")
    public static final class HasSuppliedArgument {
        @Specialization
        public static boolean perform(int index, @Bind VirtualFrame frame) {
            return ProtosFrameArguments.hasSuppliedParameter(
                    frame.getArguments(), index);
        }
    }

    /**
     * The frozen Array of the supplied arguments after the first {@code
     * positionalParametersBeforeRest}, the value of a rest parameter.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = int.class, name = "positionalParametersBeforeRest")
    public static final class LoadRestArguments {
        @Specialization
        public static Object perform(int positionalParametersBeforeRest, @Bind VirtualFrame frame) {
            return ProtosFrameArguments.restArgumentArray(
                    frame.getArguments(), positionalParametersBeforeRest);
        }
    }

    /**
     * the rest parameter of a callback that runs inline: the frozen
     * Array of the values the construct supplies beyond the positional
     * parameters, exactly as {@link LoadRestArguments} builds it for a
     * genuine invocation.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class InlineRestArguments {
        @Specialization
        public static Object perform(@Variadic Object[] values, @Bind VirtualFrame frame) {
            return build(values, ProtosFrameArguments.preludeOrNull(frame.getArguments()));
        }

        @TruffleBoundary
        static Object build(Object[] values, ProtosPrelude prelude) {
            java.util.ArrayList<Object> rest = new java.util.ArrayList<>(values.length);
            for (Object value : values) {
                rest.add(ProtosNumericValueSupport.guestValue(value));
            }
            if (prelude == null) {
                throw new IllegalStateException("parameter binding requires an owning Core prelude");
            }
            return prelude.newFrozenArray(rest);
        }
    }

    // ---- captured bindings in scope frames -------------------------------------

    /*
     * A binding captured by a nested Closure lives in the scope frame of the
     * activation that owns it: one fresh materialized frame per Closure
     * activation, or per invocation of an inline callback, holding only its
     * captured bindings. Slot 0 is the parent scope (the next enclosing scope
     * frame, or null); slots 1..n are the bindings, Java null when ABSENT. A
     * Closure captures the innermost scope frame of its creator, never the
     * creator's own frame, which stays virtual.
     *
     * Every root keeps its innermost scope in a root local: its own scope
     * frame, or else the scope it was declared in. A captured binding is
     * reached from that local by following the parent link {@code depth}
     * times. A missing scope (a P projection) behaves exactly as an ABSENT
     * binding.
     */

    static final int PARENT_SCOPE_SLOT = 0;

    /**
     * The local info of the scope-frame local of an inline callback region:
     * its region and the names of its captured bindings in slot order, so
     * tooling can project them by name.
     */
    record InlineScopeFrameInfo(int region, java.util.List<String> names) {}

    /** The scope the invoked Closure was declared in; null when it has none. */
    @Operation(storeBytecodeIndex = false)
    public static final class DeclarationScope {
        @Specialization
        public static Object perform(@Bind VirtualFrame frame) {
            return ProtosFrameArguments.declarationFrame(frame.getArguments());
        }
    }

    /** No scope: the operand of a Closure creation that captures no binding. */
    @Operation(storeBytecodeIndex = false)
    public static final class NoScope {
        @Specialization
        public static Object perform() {
            return null;
        }
    }

    /**
     * A fresh scope frame for one activation (or one inline invocation), with
     * every binding ABSENT and {@code parent} as its parent scope. It shares
     * the owner's frame arguments, so the owner's activation, once published,
     * is reachable from it.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = FrameDescriptor.class, name = "descriptor")
    public static final class CreateScopeFrame {
        @Specialization
        @ExplodeLoop
        public static Object perform(
                FrameDescriptor descriptor,
                Object parent,
                @Bind VirtualFrame frame) {
            MaterializedFrame scope =
                    Truffle.getRuntime()
                            .createVirtualFrame(frame.getArguments(), descriptor)
                            .materialize();
            scope.setObject(PARENT_SCOPE_SLOT, parent);
            for (int slot = PARENT_SCOPE_SLOT + 1; slot < descriptor.getNumberOfSlots(); slot++) {
                scope.setObject(slot, null);
            }
            return scope;
        }
    }

    /** The scope frame {@code depth} parent links out of {@code base}, or null. */
    @ExplodeLoop
    static MaterializedFrame scopeAt(
            LocalAccessor base, int depth, BytecodeNode bytecode, VirtualFrame frame) {
        MaterializedFrame current = scopeOrNull(base.getObject(bytecode, frame));
        for (int level = 0; level < depth; level++) {
            if (current == null) {
                return null;
            }
            current = scopeOrNull(current.getObject(PARENT_SCOPE_SLOT));
        }
        return current;
    }

    /* The value of a scope binding, or null when it is ABSENT. */
    static Object scopeValueOrNull(MaterializedFrame scope, int slot) {
        return scope == null ? null : scope.getObject(slot);
    }

    /*
     * The guest Context of the activation owning {@code scope} when it already
     * exists, else null. Never publishes or materializes anything.
     */
    static ProtosObjectValue scopeContextOrNull(MaterializedFrame scope) {
        Object[] arguments = scope.getArguments();
        return ProtosFrameArguments.hasPublishedActivation(arguments)
                ? ProtosFrameArguments.publishedActivation(arguments)
                        .materializedContextOrNullForRuntime()
                : null;
    }

    /**
     * The value of a captured binding the lowering proved PRESENT (an
     * established binding whose owner's Context can never be observed). An
     * ABSENT binding here is an internal invariant violation, answered with
     * the unqualified-lookup Error; every other read uses {@link
     * LoadLexicalScoped}.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "base")
    @ConstantOperand(type = int.class, name = "depth")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class LoadScoped {
        @Specialization
        public static Object perform(
                LocalAccessor base,
                int depth,
                int slot,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            Object value = scopeValueOrNull(scopeAt(base, depth, bytecode, frame), slot);
            if (value == null) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                throw uninitializedCellError(frame.getArguments());
            }
            return value;
        }
    }

    @TruffleBoundary
    static ProtosSignalException uninitializedCellError(Object[] arguments) {
        return new ProtosSignalException(
                ProtosCoreErrors.newUnqualifiedLookupError(
                        ProtosFrameArguments.activation(arguments)));
    }

    /**
     * Stores the guest value {@code value} into a captured binding: its
     * establishment by its owner, or an assignment the lowering proved
     * admissible. Without a scope (a P projection) the store signals the
     * absent-binding Error.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "base")
    @ConstantOperand(type = int.class, name = "depth")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class StoreScoped {
        @Specialization
        public static void perform(
                LocalAccessor base,
                int depth,
                int slot,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            MaterializedFrame scope = scopeAt(base, depth, bytecode, frame);
            if (scope == null) {
                throw uninitializedCellError(frame.getArguments());
            }
            scope.setObject(slot, ProtosNumericValueSupport.guestValue(value));
        }
    }

    // ---- lexical frame publication and presence-aware access ------------

    /*
     * (fast locals versus frame-locals materialization).
     * The common unobserved path keeps LoadLocal/StoreLocal and the plain cell
     * operations. A root whose frame must survive (its Context is observed, or
     * a nested Closure may need to select one of its bindings by name) binds
     * its materialized frame to its exact activation once, through
     * ProtosBytecodeLexicalFrameView. Sites whose binding may be ABSENT use the
     * presence-aware operations below: the direct physical access while the
     * binding is PRESENT, and ProtosLexicalSelectionNode otherwise.
     */

    /*
     * The activation of this frame for a cold lexical miss, an error or a
     * publication: the published one, or this compact frame's own activation,
     * published exactly as CurrentActivation does (a caller need of this root).
     */
    static ProtosActivation lexicalActivation(VirtualFrame frame, ProtosBytecodeRootNode root) {
        Object[] arguments = frame.getArguments();
        if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
            return ProtosFrameArguments.publishedActivation(arguments);
        }
        root.requestCallerNeed(NEEDS_EXACT_ACTIVATION);
        return ProtosFrameArguments.activation(frame);
    }

    /*
     * The guest Context of this frame's activation when it already exists,
     * else null. A compact frame has no activation, hence no Context: it is
     * OPEN and unfrozen. Never publishes or materializes anything.
     */
    static ProtosObjectValue observedContextOrNull(VirtualFrame frame) {
        Object[] arguments = frame.getArguments();
        return ProtosFrameArguments.hasPublishedActivation(arguments)
                ? ProtosFrameArguments.publishedActivation(arguments)
                        .materializedContextOrNullForRuntime()
                : null;
    }

    /*
     * Whether an owned LOCAL binding is PRESENT: its local is neither cleared
     * (a removal) nor still holding the uninitialized Java null of a local
     * whose binding point has not executed. A guest null is a PRESENT value.
     */
    @NonIdempotent
    public static boolean localBindingPresent(LocalAccessor local, BytecodeNode bytecode, VirtualFrame frame) {
        return !local.isCleared(bytecode, frame) && local.getObject(bytecode, frame) != null;
    }

    @TruffleBoundary
    static ProtosSignalException lexicalMutationError(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }

    /*
     * Binds the original frame to its exact activation and this root's
     * physical layout, once. The VirtualFrame is materialized here, before
     * crossing the boundary, so it never escapes as a VirtualFrame.
     */
    final void ensureLexicalFrameView(
            VirtualFrame frame,
            BytecodeNode bytecode,
            int bytecodeIndex,
            ProtosActivation activation) {
        LexicalFrameLayout layout = lexicalFrameLayout;
        if (layout == null || activation.publishedClosureLexicalAuthorityForRuntime() != null) {
            return;
        }
        if (!lexicalFrameEverEscaped) {
            CompilerDirectives.transferToInterpreterAndInvalidate();
            lexicalFrameEverEscaped = true;
        }
        installLexicalFrameView(frame.materialize(), bytecode, bytecodeIndex, activation, layout);
    }

    /**
     * The lexical scope of a published Closure activation can outlive its
     * physical root. Preserve its live frame on normal or exceptional
     * departure only when that scope has escaped: an activation published
     * just to carry this invocation's state to a callee leaves no reader of
     * its bindings, so its frame stays unmaterialized, like a compact call's.
     */
    private void retainPublishedClosureFrameOnExit(
            VirtualFrame frame,
            BytecodeNode bytecode,
            int bytecodeIndex) {
        if (lexicalFrameLayout == null) {
            return;
        }
        Object[] arguments = frame.getArguments();
        if (escapedClosureFrameProfile.profile(
                ProtosFrameArguments.hasPublishedActivation(arguments)
                        && ProtosFrameArguments.publishedActivation(arguments)
                                .lexicalScopeEscapedForRuntime())) {
            retainEscapedClosureFrame(
                    frame,
                    bytecode,
                    bytecodeIndex,
                    ProtosFrameArguments.publishedActivation(arguments));
        }
    }

    @InliningCutoff
    private void retainEscapedClosureFrame(
            VirtualFrame frame,
            BytecodeNode bytecode,
            int bytecodeIndex,
            ProtosActivation activation) {
        ensureLexicalFrameView(frame, bytecode, bytecodeIndex, activation);
    }

    @TruffleBoundary
    private void installLexicalFrameView(
            MaterializedFrame frame,
            BytecodeNode bytecode,
            int bytecodeIndex,
            ProtosActivation activation,
            LexicalFrameLayout layout) {
        ProtosBytecodeLexicalFrameView view =
                new ProtosBytecodeLexicalFrameView(
                        frame, bytecode.getBytecodeLocation(bytecodeIndex), layout, this);
        activation.installPublishedClosureLexicalAuthorityForRuntime(view);
    }

    /**
     * Binds this Closure frame to its activation before a capture or escape
     * that requires its bindings to stay selectable by name. Idempotent.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class EnsureCurrentClosureLexicalView {
        @Specialization
        public static void perform(
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            root.ensureLexicalFrameView(
                    frame, bytecode, bytecodeIndex, lexicalActivation(frame, root));
        }
    }

    /**
     * The {@code context} intrinsic of a genuine Closure root: binds the frame
     * first, then answers the activation's single guest Context, created
     * directly with the frame-backed authority when it does not exist yet.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class PublishCurrentClosureContext {
        @Specialization
        public static ProtosObjectValue perform(
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            ProtosActivation activation = lexicalActivation(frame, root);
            root.ensureLexicalFrameView(frame, bytecode, bytecodeIndex, activation);
            return activation.context();
        }
    }

    /**
     * The {@code context} intrinsic inside a callback that runs inline in
     * this root. The first observation in one inline invocation creates that
     * invocation's genuine activation, as the callback's own invocation would:
     * its Closure is created over this root's activation, whose frame is bound
     * to its live view first, and its own bindings are the live view of the
     * inline region's locals in this same frame. Later observations in the
     * same invocation answer that activation's single Context; the next
     * invocation starts with an empty cache and gets a fresh one.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "activationCache")
    @ConstantOperand(type = LocalRangeAccessor.class, name = "parameters")
    @ConstantOperand(type = LocalRangeAccessor.class, name = "ownLocals")
    @ConstantOperand(type = LexicalFrameLayout.class, name = "layout")
    @ConstantOperand(type = CanonicalClosure.class, name = "definition")
    @ConstantOperand(type = ProtosClosureExecutionPlanCell.class, name = "executionPlanCell")
    public static final class PublishInlineCallbackContext {
        @Specialization
        public static ProtosObjectValue perform(
                LocalAccessor activationCache,
                LocalRangeAccessor parameters,
                LocalRangeAccessor ownLocals,
                LexicalFrameLayout layout,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                ProtosActivation creator,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            return PublishInlineCallbackActivation.perform(
                    activationCache, parameters, ownLocals, layout, definition,
                    executionPlanCell, creator, frame, root, bytecode, bytecodeIndex).context();
        }
    }

    /**
     * the genuine activation of the current inline invocation of a
     * callback region, as {@link PublishInlineCallbackContext} creates it,
     * for an object construction inside the region whose body may select the
     * region bindings by name. {@code creator} is the activation the region
     * is declared in: the enclosing region's inline activation, or this
     * root's.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "activationCache")
    @ConstantOperand(type = LocalRangeAccessor.class, name = "parameters")
    @ConstantOperand(type = LocalRangeAccessor.class, name = "ownLocals")
    @ConstantOperand(type = LexicalFrameLayout.class, name = "layout")
    @ConstantOperand(type = CanonicalClosure.class, name = "definition")
    @ConstantOperand(type = ProtosClosureExecutionPlanCell.class, name = "executionPlanCell")
    public static final class PublishInlineCallbackActivation {
        @Specialization
        public static ProtosActivation perform(
                LocalAccessor activationCache,
                LocalRangeAccessor parameters,
                LocalRangeAccessor ownLocals,
                LexicalFrameLayout layout,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                ProtosActivation creator,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            if (!activationCache.isCleared(bytecode, frame)
                    && activationCache.getObject(bytecode, frame) instanceof ProtosActivation inline) {
                return inline;
            }
            root.ensureLexicalFrameView(frame, bytecode, bytecodeIndex, lexicalActivation(frame, root));
            MaterializedFrame declaration = frame.materialize();
            ProtosActivation inline = PublishInlineCallbackContextSupport.materialize(
                    declaration, bytecode.getBytecodeLocation(bytecodeIndex),
                    layout, parameters, ownLocals,
                    MaterializeClosure.create(
                            definition, executionPlanCell.planDeclaredOver(root), creator,
                            declaration),
                    creator);
            activationCache.setObject(bytecode, frame, inline);
            return inline;
        }
    }

    static final class PublishInlineCallbackContextSupport {
        private PublishInlineCallbackContextSupport() {}

        @TruffleBoundary
        static ProtosActivation materialize(
                MaterializedFrame frame,
                BytecodeLocation location,
                LexicalFrameLayout layout,
                LocalRangeAccessor parameters,
                LocalRangeAccessor ownLocals,
                ProtosClosureValue closure,
                ProtosActivation creator) {
            ProtosActivation inline = ProtosActivation.forClosureInvocation(
                    closure,
                    java.util.List.of(),
                    creator.preludeOrNullForRuntime(),
                    creator.actorModuleState(),
                    creator.currentModuleKeyOrNullForRuntime(),
                    creator.executionDomain());
            ProtosBytecodeLexicalFrameView view =
                    new ProtosBytecodeLexicalFrameView(frame, location, layout, parameters, ownLocals);
            inline.installPublishedClosureLexicalAuthorityForRuntime(view);
            return inline;
        }
    }

    /**
     * Ends the previous inline invocation of a context-observing callback
     * before its region locals are reused: an activation materialized by that
     * invocation keeps its bindings as values of its own, so its Context no
     * longer observes the locals of a later invocation.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "activationCache")
    public static final class DetachInlineCallbackActivation {
        @Specialization
        public static void perform(
                LocalAccessor activationCache,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            if (!activationCache.isCleared(bytecode, frame)
                    && activationCache.getObject(bytecode, frame) instanceof ProtosActivation previous) {
                detach(previous);
            }
        }

        @TruffleBoundary
        static void detach(ProtosActivation previous) {
            if (previous.publishedClosureLexicalAuthorityForRuntime()
                    instanceof ProtosBytecodeLexicalFrameView view) {
                view.detach();
            }
        }
    }

    /**
     * DeleteLocal-style reset of a physical callback local.
     * Root scoping remains enabled; a fresh semantic callback activation
     * must not inherit PRESENT bindings from an earlier invocation.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "local")
    public static final class ResetInlineCallbackLocal {
        @Specialization
        public static void perform(
                LocalAccessor local,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecodeNode) {
            local.clear(bytecodeNode, frame);
        }
    }

    /** Reset a contiguous range of fresh callback bindings. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalRangeAccessor.class, name = "locals")
    public static final class ResetInlineCallbackLocals {
        @Specialization
        @ExplodeLoop
        public static void perform(
                LocalRangeAccessor locals,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecodeNode) {
            for (int index = 0; index < locals.getLength(); index++) {
                locals.clear(bytecodeNode, frame, index);
            }
        }
    }

    /**
     * Presence-aware read of an owned LOCAL binding (checked fast
     * local load). Presence is the state of this activation's own local only:
     * a removal in one activation never affects another activation or the
     * specialization of this site. {@link #present} is the plain local read;
     * {@link #absent} (a cleared or never-written local) continues with live
     * lexical selection and is only compiled once some activation misses.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "local")
    public static final class LoadLexicalLocal {
        @NonIdempotent
        static boolean localPresent(
                LocalAccessor local,
                BytecodeNode bytecode,
                VirtualFrame frame) {
            return ProtosBytecodeRootNode.localBindingPresent(
                    local, bytecode, frame);
        }

        @Specialization(guards = "localPresent(local, bytecode, frame)")
        public static Object present(
                String name,
                LocalAccessor local,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            return local.getObject(bytecode, frame);
        }

        @Specialization(guards = "!localPresent(local, bytecode, frame)")
        public static Object absent(
                String name,
                LocalAccessor local,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosLexicalSelectionNode selection) {
            return selection.execute(lexicalActivation(frame, root), name, false);
        }
    }

    /**
     * Presence-aware read of a captured binding: its value in its scope frame
     * while it is PRESENT, else live lexical selection, which may reach a
     * further outer binding or the receiver. Presence belongs to the scope
     * slot itself, so a removal is observed by every Closure reaching it.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "base")
    @ConstantOperand(type = int.class, name = "depth")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class LoadLexicalScoped {
        @NonIdempotent
        static boolean scopedPresent(
                LocalAccessor base, int depth, int slot, BytecodeNode bytecode, VirtualFrame frame) {
            return scopeValueOrNull(scopeAt(base, depth, bytecode, frame), slot) != null;
        }

        @Specialization(guards = "scopedPresent(base, depth, slot, bytecode, frame)")
        public static Object present(
                String name,
                LocalAccessor base,
                int depth,
                int slot,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            return scopeValueOrNull(scopeAt(base, depth, bytecode, frame), slot);
        }

        @Specialization(guards = "!scopedPresent(base, depth, slot, bytecode, frame)")
        public static Object absent(
                String name,
                LocalAccessor base,
                int depth,
                int slot,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosLexicalSelectionNode selection) {
            return selection.execute(lexicalActivation(frame, root), name, false);
        }
    }

    /**
     * Write-target selection of a bare assignment to an owned LOCAL binding,
     * before its right-hand side: the binding's own local while it is
     * PRESENT, else the destination selected by live lexical selection.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "local")
    public static final class SelectLexicalLocalWrite {
        @Specialization
        public static Object perform(
                String name,
                LocalAccessor local,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosLexicalSelectionNode selection) {
            if (localBindingPresent(local, bytecode, frame)) {
                return ResolvedLexicalWriteTarget.ownPhysicalBinding();
            }
            return selection.execute(lexicalActivation(frame, root), name, true);
        }
    }

    /**
     * The assignment through a destination selected by {@link
     * SelectLexicalLocalWrite}; never selects again. The own local must still
     * be PRESENT and its Context not FROZEN, exactly as an assignment through
     * the Context; otherwise the assignment Error is signaled.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "local")
    public static final class AssignLexicalLocal {
        @Specialization
        public static Object perform(
                String name,
                LocalAccessor local,
                Object destination,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root) {
            ResolvedLexicalWriteTarget target = (ResolvedLexicalWriteTarget) destination;
            if (!target.isOwnPhysicalBinding()) {
                return ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                        lexicalActivation(frame, root), target, name, value);
            }
            ProtosObjectValue context = observedContextOrNull(frame);
            if (!localBindingPresent(local, bytecode, frame)
                    || (context != null && context.isFrozen())) {
                throw lexicalMutationError(lexicalActivation(frame, root));
            }
            local.setObject(bytecode, frame, value);
            return value;
        }
    }

    /**
     * Write-target selection of a bare assignment to a captured binding,
     * before its right-hand side: its scope frame while the binding is
     * PRESENT, else the destination selected by live lexical selection.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "base")
    @ConstantOperand(type = int.class, name = "depth")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class SelectLexicalScopedWrite {
        @Specialization
        public static Object perform(
                String name,
                LocalAccessor base,
                int depth,
                int slot,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosLexicalSelectionNode selection) {
            MaterializedFrame scope = scopeAt(base, depth, bytecode, frame);
            if (scopeValueOrNull(scope, slot) != null) {
                return scope;
            }
            return selection.execute(lexicalActivation(frame, root), name, true);
        }
    }

    /**
     * The assignment through a destination selected by {@link
     * SelectLexicalScopedWrite}; never selects again. A selected scope frame
     * must still hold the binding PRESENT and its owner's Context must not be
     * FROZEN.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class AssignLexicalScoped {
        @Specialization
        public static Object perform(
                String name,
                int slot,
                Object destination,
                Object value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            if (destination instanceof MaterializedFrame scope) {
                ProtosObjectValue context = scopeContextOrNull(scope);
                if (scope.getObject(slot) == null
                        || (context != null && context.isFrozen())) {
                    throw lexicalMutationError(lexicalActivation(frame, root));
                }
                scope.setObject(slot, ProtosNumericValueSupport.guestValue(value));
                return value;
            }
            return ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                    lexicalActivation(frame, root),
                    (ResolvedLexicalWriteTarget) destination,
                    name,
                    value);
        }
    }

    /**
     * A target-less creation of a captured binding in its owner's scope frame
     * that may find it PRESENT (a duplicate creation) or the owner's Context
     * CLOSED/FROZEN: the ordinary {@code :} rules, then the store into the
     * same slot, which every capturing Closure keeps sharing.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "base")
    @ConstantOperand(type = int.class, name = "slot")
    public static final class CreateLexicalScoped {
        @Specialization
        public static Object perform(
                String name,
                LocalAccessor base,
                int slot,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root) {
            MaterializedFrame scope = scopeAt(base, 0, bytecode, frame);
            ProtosObjectValue context = observedContextOrNull(frame);
            if (scopeValueOrNull(scope, slot) != null
                    || (context != null && !context.isOpen())) {
                throw lexicalMutationError(lexicalActivation(frame, root));
            }
            scope.setObject(slot, ProtosNumericValueSupport.guestValue(value));
            return value;
        }
    }

    /**
     * A target-less creation of an owned LOCAL binding that may find it
     * PRESENT (a duplicate creation) or its Context CLOSED/FROZEN: the
     * ordinary {@code :} rules, then the store into the same local.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = LocalAccessor.class, name = "local")
    public static final class CreateLexicalLocal {
        @Specialization
        public static Object perform(
                String name,
                LocalAccessor local,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind ProtosBytecodeRootNode root) {
            ProtosObjectValue context = observedContextOrNull(frame);
            if ((context != null && !context.isOpen())
                    || localBindingPresent(local, bytecode, frame)) {
                throw lexicalMutationError(lexicalActivation(frame, root));
            }
            local.setObject(bytecode, frame, value);
            return value;
        }
    }

    /*
     * validated host index of a standard Bytes receiver; an index
     * outside 0..size-1 (including any outside the int range) signals
     * the standard guest Error.
     */
    private static int existingBytesIndex(
            ProtosBytesValue bytes, long index, VirtualFrame frame,
            Node inliningTarget, InlinedBranchProfile errorProfile) {
        if (Long.compareUnsigned(index, bytes.indexedSize()) >= 0) {
            errorProfile.enter(inliningTarget);
            throw indexedError(frame);
        }
        return (int) index;
    }

    /*
     * validated host index of an Array BinarySubscript receiver;
     * an index outside 0..size-1 signals the standard guest Error.
     */
    private static int existingArrayIndex(
            ProtosArrayValue array, long index, VirtualFrame frame,
            Node inliningTarget, InlinedBranchProfile errorProfile) {
        if (Long.compareUnsigned(index, array.indexedSize()) >= 0) {
            errorProfile.enter(inliningTarget);
            throw indexedError(frame);
        }
        return (int) index;
    }

    /*
     * validated host index of a standard Array atPut: FROZEN first,
     * then the signed long index against the current size, exactly as the
     * standard Array atPut behavior, before any narrowing to a host int.
     */
    private static int writableArrayIndex(
            ProtosArrayValue array, long index, VirtualFrame frame,
            Node inliningTarget, InlinedBranchProfile errorProfile) {
        if (array.isFrozen()) {
            errorProfile.enter(inliningTarget);
            throw indexedError(frame);
        }
        return existingArrayIndex(
                array, index, frame, inliningTarget, errorProfile);
    }

    /*
     * Standard indexed Error shared by the Array and Bytes operations; kept
     * out of the ordinary indexed fast path.
     */
    @InliningCutoff
    private static ProtosSignalException indexedError(
            VirtualFrame frame) {
        return indexedErrorOf(frame.getArguments());
    }

    /*
     * The cold activation recovery, Error construction and signaling of
     * indexedError. Only the frame arguments cross this boundary; handler
     * selection only records the selected frame and invokes no guest
     * behavior.
     */
    @TruffleBoundary
    private static ProtosSignalException indexedErrorOf(
            Object[] arguments) {
        ProtosActivation activation =
                ProtosFrameArguments.activation(arguments);
        return ProtosCoreErrors.signal(
                activation,
                ProtosCoreErrors.newError(activation));
    }

    /*
     * Selection of the standard Array/Bytes at, atPut and size.
     *
     * Protos is prototype-based, so a Java receiver type alone never proves
     * that the standard behavior is selected: an Array or Bytes receiver may
     * own, or inherit, an overriding at/atPut/size. This node answers whether
     * the behavior actually selected for {@code selector} on the receiver is
     * exactly the standard Array/Bytes behavior. It guards the standard
     * specializations of BinarySubscript, SetItem and GetLen, whose generic
     * path invokes any other selection. Nothing is invoked here.
     *
     * The cached path is the shared inherited structural selection used by
     * ReadMember: the receiver's Shape proves it owns no such slot, and the
     * selection guards every Shape along the delegation chain, so a later
     * override, removal or reassignment misses the cache. A chain whose
     * owners are all FROZEN caches its classification; a mutable chain reads
     * and classifies the selected slot on every execution, so a reassignment
     * that keeps every Shape is observed.
     */
    @GenerateUncached
    @GenerateInline(false)
    abstract static class StandardIndexedSelectionNode extends Node {

        abstract boolean execute(VirtualFrame frame, String selector, Object receiver);

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "selector == cachedSelector",
                    "isStandardIndexedValue(receiver)",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doCached(
                VirtualFrame frame,
                String selector,
                ProtosObjectValue receiver,
                @Cached("selector") String cachedSelector,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, receiverShape, selector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, selector, receiver, selection)")
                        boolean frozenStandard) {
            if (frozen) {
                return frozenStandard;
            }
            return isStandardIndexedBehavior(selector, receiver, selection.read());
        }

        /*
         * PLAT084-C shared form: the receiver Shape (proving no own slot), the selector and the
         * owner-free inherited selection are cached; the actual chain is validated and the actual
         * owner's current behavior is classified on every execution. A mismatch fails the guard.
         */
        @Specialization(
                guards = {
                    "selector == cachedSelector",
                    "isStandardIndexedValue(receiver)",
                    "receiverShape.check(receiver)",
                    "home != null"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doShared(
                VirtualFrame frame,
                String selector,
                ProtosObjectValue receiver,
                @Cached("selector") String cachedSelector,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, receiverShape, selector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("liveInheritedHomeOrNull(shared, receiver)")
                        ProtosObjectValue home) {
            return isStandardIndexedBehavior(cachedSelector, receiver, shared.readFrom(home));
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return ReadMember.liveInheritedHomeOrNull(shared, receiver);
        }

        /*
         * The generic selection. It replaces no cached entry, so a site
         * that also sees an overriding or uncached receiver keeps its
         * standard entries eligible.
         */
        @Specialization(guards = "isStandardIndexedValue(receiver)")
        @InliningCutoff
        static boolean doGeneric(
                VirtualFrame frame,
                String selector,
                ProtosObjectValue receiver) {
            return selectsStandard(selector, receiver, frame.getArguments());
        }

        /* Receivers outside the Array/Bytes domain are never standard. */
        @Specialization(guards = "!isStandardIndexedValue(receiver)")
        static boolean doOther(VirtualFrame frame, String selector, Object receiver) {
            return false;
        }

        static boolean allOwnersFrozen(
                ProtosValueLookup.StructuralSelection selection) {
            return selection != null && selection.allOwnersFrozen();
        }

        /*
         * Specialization-time classification of a chain whose owners are
         * all FROZEN: while the selection stays valid its selected behavior
         * cannot change. A mutable chain is never classified here.
         */
        static boolean frozenStandard(
                boolean frozen,
                String selector,
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return frozen
                    && isStandardIndexedBehavior(
                            selector, receiver, selection.read());
        }

        static boolean isStandardIndexedValue(Object receiver) {
            return receiver instanceof ProtosArrayValue
                    || receiver instanceof ProtosBytesValue;
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        /*
         * Specialization-time only: null when the receiver owns the slot.
         * The admitted receivers are the final Array and Bytes values, which
         * never replace their lexical-binding authority, so their local
         * slots always live in their own Shape.
         */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectInherited(
                ProtosObjectValue receiver, Shape receiverShape, String selector) {
            if (ProtosValueLookup.hasProperty(receiverShape, selector)) {
                return null;
            }
            Object parent = receiver.parent().orElse(null);
            if (parent == null) {
                return null;
            }
            return ProtosValueLookup.selectStructural(parent, selector);
        }

        static boolean isStandardIndexedBehavior(
                String selector, Object receiver, Object behavior) {
            if (receiver instanceof ProtosArrayValue) {
                return ProtosStandardArrayProtocol.isStandardIndexedBehavior(
                        selector, behavior);
            }
            if (receiver instanceof ProtosBytesValue) {
                return ProtosStandardBytesProtocol.isStandardIndexedBehavior(
                        selector, behavior);
            }
            return false;
        }

        /*
         * The complete selection, observed without invoking anything. A
         * receiver outside the Array/Bytes domain, or a missing or
         * unsupported selection, is not standard: the selected invocation
         * then raises its own Error.
         */
        @TruffleBoundary
        static boolean selectsStandard(
                String selector, Object receiver, Object[] frameArguments) {
            if (!isStandardIndexedValue(receiver)) {
                return false;
            }
            try {
                return ProtosValueLookup.lookup(
                                receiver, selector,
                                ProtosFrameArguments.admittedPreludeOrNull(frameArguments))
                        .map(found -> isStandardIndexedBehavior(
                                selector, receiver, found.value()))
                        .orElse(false);
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                return false;
            }
        }
    }

    /*
     * The complete send selection of an indexed operation. The cached entry
     * reuses the method selected for the receiver, as an ordinary send does.
     */
    @GenerateUncached
    @GenerateInline(false)
    abstract static class IndexedMethodSelectionNode extends Node {

        abstract Object execute(
                VirtualFrame frame, String selector, Object receiver, ProtosBytecodeRootNode root);

        @Specialization(
                guards = "selector == cachedSelector",
                limit = "1",
                excludeForUncached = true)
        static Object doCached(
                VirtualFrame frame,
                String selector,
                Object receiver,
                ProtosBytecodeRootNode root,
                @Cached("selector") String cachedSelector,
                @Cached("toTruffleString(cachedSelector)") TruffleString cachedName,
                @Cached ProtosExperimentalGetMethodNode getMethod) {
            return getMethod.execute(frame, cachedName, false, receiver);
        }

        @Specialization(replaces = "doCached")
        @InliningCutoff
        static Object doGeneric(
                VirtualFrame frame,
                String selector,
                Object receiver,
                ProtosBytecodeRootNode root) {
            return ProtosExperimentalGetMethodNode.select(
                    receiver, selector, root, frame.getArguments());
        }

        static TruffleString toTruffleString(String selector) {
            return TruffleString.fromJavaStringUncached(selector, TruffleString.Encoding.UTF_16);
        }
    }

    /*
     * The generic path of BinarySubscript, SetItem and GetLen. When the
     * selected behavior is the standard one, the operands lie outside its
     * admitted lanes and the standard indexed Error is signaled. Otherwise
     * the complete send selection chooses the behavior and the shared call
     * dispatcher invokes it exactly as an ordinary send, over the operands
     * already evaluated once in Protos order: receiver, methodHome, caller,
     * Prelude, ReturnHome, guest Errors, non-local control transfers and
     * suspensions are those of that selection and dispatcher. A suspended
     * result is returned unchanged; the enclosing bytecode composes it.
     */
    @InliningCutoff
    private static Object invokeSelectedIndexed(
            VirtualFrame frame,
            String selector,
            Object receiver,
            Object[] callArguments,
            ProtosBytecodeRootNode root,
            IndexedMethodSelectionNode methodSelection,
            ProtosFunctionCallDispatchers.CallNode call) {
        Object[] frameArguments = frame.getArguments();
        if (StandardIndexedSelectionNode.isStandardIndexedValue(receiver)
                && StandardIndexedSelectionNode.selectsStandard(
                        selector, receiver, frameArguments)) {
            throw indexedErrorOf(frameArguments);
        }
        Object method = methodSelection.execute(
                frame, selector, ProtosNumericValueSupport.guestValue(receiver), root);
        return call.execute(frame, false, method, callArguments, null, root);
    }

    /**
     * Whether the behavior selected for {@code selector} on the evaluated
     * receiver under the caller's Prelude is the standard numeric or String
     * operator. The classification and its structural caches are owned by
     * {@link ProtosNumericSelectionNode}.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = String.class, name = "selector")
    public static final class IsStandardNumericSelection {
        @Specialization
        public static boolean perform(
                String selector, Object receiver,
                @Bind VirtualFrame frame,
                @Cached ProtosNumericSelectionNode selection) {
            return selection.execute(frame, selector, receiver);
        }
    }

    /**
     * Exact truncating Integer quotient {@code div}. The primitive
     * specialization executes only while the standard {@code div} is the
     * behavior selected for the original receiver; the generic
     * specialization completes a standard selection with the existing
     * kernel and invokes any other selected implementation through
     * {@link ProtosNumericOverloadNode}.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "terminal")
    public static final class NumberQuotient {
        static final String SELECTOR = "div";

        static boolean fitsLong(long left, long right) {
            return right != 0L && (left != Long.MIN_VALUE || right != -1L);
        }

        @Specialization(guards = {"fitsLong(left, right)",
                "selection.execute(frame, SELECTOR, left)"})
        public static long small(boolean terminal, long left, long right,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached ProtosNumericSelectionNode selection) {
            return left / right;
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static Object exact(boolean terminal, Object left, Object right,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Shared("selection") @Cached ProtosNumericSelectionNode selection,
                @Cached ProtosNumericOverloadNode overload) {
            if (selection.execute(frame, SELECTOR, left)) {
                return ProtosNumericOperationSupport.arithmetic(root, frame, left, SELECTOR, right);
            }
            return overload.execute(frame, terminal, SELECTOR, left, right, root);
        }
    }

    /**
     * Exact truncating Integer remainder {@code mod}, with the same
     * selection discipline as {@link NumberQuotient}.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = String.class, name = "selector")
    @ConstantOperand(type = boolean.class, name = "terminal")
    public static final class NumberRemainder {
        @Specialization(guards = {"right != 0",
                "selection.execute(frame, selector, left)"})
        public static long small(String selector, boolean terminal,
                long left, long right,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached ProtosNumericSelectionNode selection) {
            return left % right;
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static Object exact(String selector, boolean terminal,
                Object left, Object right,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Shared("selection") @Cached ProtosNumericSelectionNode selection,
                @Cached ProtosNumericOverloadNode overload) {
            if ("mod".equals(selector)
                    && selection.execute(frame, selector, left)) {
                return ProtosNumericOperationSupport.arithmetic(root, frame, left, selector, right);
            }
            return overload.execute(frame, terminal, selector, left, right, root);
        }
    }

    /**
     * The single association snapshot of a standard Map, IdentityMap or
     * Environment {@code each}, taken when the iteration starts, exactly as
     * the standard behavior takes it, and stored in the constant
     * {@code snapshot} local.
     *
     * <p>The snapshot is taken only when {@code each} on the receiver
     * selects that receiver's standard behavior at its canonical home and
     * the root {@code call} selection is canonical; the operation then
     * answers true. Any other receiver or selection stores nothing and
     * answers false, and the lowering keeps ordinary selection. Nothing is
     * invoked here.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "snapshot")
    public static final class GetAssociationEachSnapshot {
        /*
         * Map and IdentityMap receivers use the inherited structural
         * selection of the indexed iterations: a later override, removal or
         * reassignment along a mutable chain, or of the root {@code call},
         * misses the cache. The implementation of an all-FROZEN chain is
         * classified once; the canonical home is checked against the
         * admitted Prelude on every execution.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isMapFamilyValue(receiver)",
                    "receiver.getClass() == receiverClass",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "frozen || selection.isValid()",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCached(
                LocalAccessor snapshot,
                ProtosObjectValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getClass()") Class<?> receiverClass,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, receiverShape)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenImplementation(frozen, receiver, selection)")
                        boolean frozenImplementation,
                @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            Object[] arguments = frame.getArguments();
            if (frozen
                    ? !frozenImplementation
                    : !isEachImplementation(receiver, selection.read())) {
                return false;
            }
            if (!isCanonicalHome(
                    receiver, selection.home(), ProtosFrameArguments.admittedPreludeOrNull(arguments))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver, arguments));
            return true;
        }

        /*
         * Shared form for compatible Contexts: the receiver class and Shape (proving no own
         * each) and the owner-free inherited selection are cached; the actual inherited owner
         * is validated live, and the actual selected behavior and its actual home are
         * classified against the Prelude of this invocation. A structural mismatch fails the
         * guard; no Map, prototype, Prelude or Closure is retained.
         */
        @Specialization(
                guards = {
                    "isMapFamilyValue(receiver)",
                    "receiver.getClass() == receiverClass",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "home != null",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doShared(
                LocalAccessor snapshot,
                ProtosObjectValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getClass()") Class<?> receiverClass,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, receiverShape))")
                        ProtosValueLookup.StructuralSelection selection,
                @Bind("liveInheritedHomeOrNull(selection, receiver)") ProtosObjectValue home,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            Object behavior = selection.readFrom(home);
            if (!isEachImplementation(receiver, behavior)) {
                return false;
            }
            Object[] arguments = frame.getArguments();
            if (!isCanonicalHome(receiver, home, ProtosFrameArguments.admittedPreludeOrNull(arguments))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver, arguments));
            return true;
        }

        @Specialization
        public static boolean perform(
                LocalAccessor snapshot,
                Object receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            Object[] arguments = frame.getArguments();
            if (!selectsStandard(receiver, ProtosFrameArguments.admittedPreludeOrNull(arguments))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver, arguments));
            return true;
        }

        @TruffleBoundary
        static boolean selectsStandard(Object receiver, ProtosPrelude prelude) {
            if (!(receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue
                            || receiver instanceof com.guillermomolina.protos.runtime.ProtosIdentityMapValue
                            || receiver instanceof com.guillermomolina.protos.runtime.ProtosEnvironmentValue)
                    || ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime() == null) {
                return false;
            }
            try {
                return ProtosValueLookup.lookup(receiver, "each", prelude)
                        .map(found -> found.value() instanceof ProtosClosureValue closure
                                && isStandardEachOf(receiver, closure, found.home(), prelude))
                        .orElse(false);
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                return false;
            }
        }

        static boolean isMapFamilyValue(Object receiver) {
            return receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue
                    || receiver instanceof com.guillermomolina.protos.runtime.ProtosIdentityMapValue;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return ReadMember.liveInheritedHomeOrNull(shared, receiver);
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        static ProtosStandardObjectProtocol.CanonicalRootCallSelection rootCallSelection() {
            return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
        }

        static boolean allOwnersFrozen(ProtosValueLookup.StructuralSelection selection) {
            return selection != null && selection.allOwnersFrozen();
        }

        /* Specialization-time only: null when the receiver owns the slot. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectInherited(
                ProtosObjectValue receiver, Shape receiverShape) {
            if (!receiver.usesObjectStorageForRuntime()
                    || ProtosValueLookup.hasProperty(receiverShape, "each")) {
                return null;
            }
            Object parent = receiver.parent().orElse(null);
            if (parent == null) {
                return null;
            }
            return ProtosValueLookup.selectStructural(parent, "each");
        }

        /* The standard implementation of the receiver's family, by identity. */
        static boolean isEachImplementation(Object receiver, Object behavior) {
            if (!(behavior instanceof ProtosClosureValue closure)) {
                return false;
            }
            return receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue
                    ? ProtosStandardMapProtocol.isStandardEachImplementation(closure)
                    : ProtosStandardIdentityMapProtocol.isStandardEachImplementation(closure);
        }

        /* Specialization time only: the implementation classification of an all-FROZEN chain. */
        static boolean frozenImplementation(
                boolean frozen, ProtosObjectValue receiver, ProtosValueLookup.StructuralSelection selection) {
            return frozen && isEachImplementation(receiver, selection.read());
        }

        /* The canonical family prototype of the admitted Prelude. */
        @TruffleBoundary
        static boolean isCanonicalHome(Object receiver, ProtosObjectValue home, ProtosPrelude prelude) {
            if (prelude == null) {
                return false;
            }
            return receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue
                    ? prelude.bindings().readLocalSlot("Map").orElse(null) == home
                    : prelude.identityMapPrototype() == home;
        }

        /* The standard behavior at its canonical home; a copy homed elsewhere is not. */
        private static boolean isStandardEachOf(
                Object receiver, ProtosClosureValue closure, ProtosObjectValue home, ProtosPrelude prelude) {
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue) {
                return ProtosStandardMapProtocol.isStandardEachImplementation(closure)
                        && prelude != null
                        && prelude.bindings().readLocalSlot("Map").orElse(null) == home;
            }
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosIdentityMapValue) {
                return ProtosStandardIdentityMapProtocol.isStandardEachImplementation(closure)
                        && prelude != null
                        && prelude.identityMapPrototype() == home;
            }
            return ProtosStandardEnvironmentProtocol.isStandardEachImplementation(closure)
                    && ProtosStandardEnvironmentProtocol.isCanonicalStandardEachHome(receiver, home);
        }

        /*
         * The published association generation of the receiver; the
         * Environment shares the structured preparation of its portable
         * pairs, so both paths validate and order it identically.
         */
        @TruffleBoundary
        static AssociationEachSnapshot snapshot(Object receiver, Object[] arguments) {
            com.guillermomolina.protos.runtime.ProtosIndexedSnapshot associations;
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosMapValue map) {
                associations = map.associationIndexedSnapshot();
            } else if (receiver instanceof com.guillermomolina.protos.runtime.ProtosIdentityMapValue identityMap) {
                associations = identityMap.associationIndexedSnapshot();
            } else {
                associations = ProtosStructuredEachCalls.PreparedEnvironmentEachCall.portableSnapshot(
                        (com.guillermomolina.protos.runtime.ProtosEnvironmentValue) receiver,
                        ProtosFrameArguments.activation(arguments));
            }
            return new AssociationEachSnapshot(associations);
        }
    }
    /**
     * One step of a native standard association {@code each}: stores the next
     * snapshot key and value, in snapshot order, directly into the locals of
     * the inline callback's two parameters and answers whether an association
     * was stored.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "key")
    @ConstantOperand(type = LocalAccessor.class, name = "value")
    public static final class AssociationEachNext {
        @Specialization
        public static boolean perform(
                LocalAccessor key,
                LocalAccessor value,
                AssociationEachSnapshot snapshot,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            if (!snapshot.hasNext()) {
                return false;
            }
            key.setObject(bytecode, frame, snapshot.key());
            value.setObject(bytecode, frame, snapshot.value());
            snapshot.advance();
            return true;
        }
    }

    /**
     * The iteration state of one native standard association {@code each}.
     * Held only in a Bytecode DSL local of the iterating root, so it survives
     * that root's suspensions and is never a guest value.
     */
    public static final class AssociationEachSnapshot {
        /* One published association generation: indexed key and value reads, no copy. */
        private final com.guillermomolina.protos.runtime.ProtosIndexedSnapshot associations;
        private int index;

        AssociationEachSnapshot(com.guillermomolina.protos.runtime.ProtosIndexedSnapshot associations) {
            this.associations = associations;
        }

        boolean hasNext() {
            return index < associations.length();
        }

        Object key() {
            return associations.keyAt(index);
        }

        Object value() {
            return associations.valueAt(index);
        }

        void advance() {
            index++;
        }
    }

    /**
     * The iteration state of one native standard {@code each}: the single
     * shallow snapshot established at its start and the position of the
     * next element to visit. The state belongs to the physical activation and
     * survives its suspensions; it is held in a Bytecode DSL local read by
     * the iteration operation. It is never a guest value.
     */
    public static final class ArrayEachSnapshot {
        /* One published indexed generation: known length, indexed reads, no copy. */
        private final com.guillermomolina.protos.runtime.ProtosIndexedSnapshot elements;
        private int next;

        ArrayEachSnapshot(com.guillermomolina.protos.runtime.ProtosIndexedSnapshot elements) {
            this.elements = elements;
        }

        /* Integer elements stored as {@code long[]} or as octets. */
        boolean isIntegerStorage() {
            return elements.isLongStorage() || elements.isOctetStorage();
        }

        boolean isDoubleStorage() {
            return elements.isDoubleStorage();
        }

        boolean isBooleanStorage() {
            return elements.isBooleanStorage();
        }

        boolean isObjectStorage() {
            return elements.isObjectElementStorage();
        }

        @NonIdempotent
        boolean nextIsLong() {
            return next < elements.length() && elements.at(next) instanceof Long;
        }

        boolean hasNext() {
            return next < elements.length();
        }

        Object advance() {
            return elements.at(next++);
        }

        long advanceLong() {
            return elements.longAt(next++);
        }

        double advanceDouble() {
            return elements.doubleAt(next++);
        }

        boolean advanceBoolean() {
            return elements.booleanAt(next++);
        }
    }

    /** A forward scalar cursor over an immutable String, private to one iteration. */
    public static final class StringEachCursor {
        private final ProtosStringValue text;
        private final int length;
        private int next;

        StringEachCursor(ProtosStringValue text, int length) {
            this.text = text;
            this.length = length;
        }

        boolean hasNext() {
            return next < length;
        }

        ProtosStringValue advance(TruffleString.SubstringNode substring) {
            return text.scalarAtForRuntime(next++, substring);
        }
    }

    /**
     * The shallow snapshot of an indexed collection, or forward cursor of a
     * String, stored in the constant {@code snapshot} local.
     *
     * <p>The operation specializes on the behavior actually selected for
     * {@code each}: it stores the snapshot and answers true only when that
     * selection is exactly the standard Array (or Bytes) behavior and the
     * root Object's inherited {@code call} selection is the canonical
     * {@code Object.call}, so a fresh Closure literal argument would pass the
     * standard callability validation and its ordinary invocation would reach
     * its own body. Any other receiver or selection stores nothing and
     * answers false; the lowering then selects {@code each} with GetMethod
     * and dispatches it. Nothing is invoked here.
     *
     * <p>The cached path uses the same inherited structural selection as
     * {@link StandardIndexedSelectionNode}: a later override, removal or
     * reassignment of {@code each} along a mutable delegation chain, or of
     * the root {@code call}, misses the cache. A chain whose owners are all
     * FROZEN is classified once, when the entry is installed.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "snapshot")
    public static final class GetArrayEachSnapshot {
        @Specialization
        public static boolean doString(
                LocalAccessor snapshot,
                ProtosStringValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached ProtosNumericSelectionNode selection,
                @Cached TruffleString.CodePointLengthNode length,
                @Cached(value = "rootCallSelection()", allowUncached = true)
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            if (callSelection == null || !callSelection.isValid()
                    || !selection.execute(frame, "each", receiver)) {
                return false;
            }
            snapshot.setObject(bytecode, frame,
                    new StringEachCursor(receiver, receiver.scalarCountForRuntime(length)));
            return true;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "frozen || selection.isValid()",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCached(
                LocalAccessor snapshot,
                ProtosArrayValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, receiverShape)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandardEach(frozen, selection)") boolean frozenStandard,
                @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            if (frozen
                    ? !frozenStandard
                    : !ProtosStandardArrayProtocol.isStandardEachBehavior(selection.read())) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver));
            return true;
        }

        /*
         * Shared form for compatible Contexts: the receiver Shape and the owner-free inherited
         * each selection are cached; the actual owner is validated live and its current
         * behavior classified. The snapshot is the actual receiver's published generation.
         */
        @Specialization(
                guards = {
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "home != null",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doShared(
                LocalAccessor snapshot,
                ProtosArrayValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, receiverShape))")
                        ProtosValueLookup.StructuralSelection selection,
                @Bind("liveInheritedHomeOrNull(selection, receiver)") ProtosObjectValue home,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            if (!ProtosStandardArrayProtocol.isStandardEachBehavior(selection.readFrom(home))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver));
            return true;
        }

        /*
         * The generic selection. It replaces no cached entry, so a site that
         * also sees an overriding or uncached receiver keeps its standard
         * entries.
         */
        @Specialization
        @InliningCutoff
        public static boolean doGeneric(
                LocalAccessor snapshot,
                ProtosArrayValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            if (!selectsStandard(
                    receiver,
                    ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments()))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, snapshot(receiver));
            return true;
        }

        /*
         * Bytes, Vector and Matrix share the inherited structural selection of
         * Array. The implementation identity of an all-FROZEN chain is
         * classified once; the real home of the selection is checked against
         * the admitted Prelude on every execution, so a copy homed elsewhere
         * is never admitted.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isIndexedFamilyValue(receiver)",
                    "receiver.getClass() == receiverClass",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "frozen || selection.isValid()",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCachedFamily(
                LocalAccessor snapshot,
                ProtosObjectValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getClass()") Class<?> receiverClass,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, receiverShape)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenFamilyImplementation(frozen, receiver, selection)")
                        boolean frozenImplementation,
                @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            if (frozen
                    ? !frozenImplementation
                    : !isFamilyEachImplementation(receiver, selection.read())) {
                return false;
            }
            if (!isCanonicalFamilyHome(
                    receiver,
                    selection.home(),
                    ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments()))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, familySnapshot(receiver));
            return true;
        }

        /*
         * Shared form of the Bytes, Vector and Matrix entry: only the receiver class, its Shape
         * and the owner-free each selection are cached. The actual selected implementation and
         * its actual home are classified against the Prelude of this invocation.
         */
        @Specialization(
                guards = {
                    "isIndexedFamilyValue(receiver)",
                    "receiver.getClass() == receiverClass",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "home != null",
                    "callSelection != null",
                    "callSelection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedFamily(
                LocalAccessor snapshot,
                ProtosObjectValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("receiver.getClass()") Class<?> receiverClass,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, receiverShape))")
                        ProtosValueLookup.StructuralSelection selection,
                @Bind("liveInheritedHomeOrNull(selection, receiver)") ProtosObjectValue home,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection) {
            if (!isFamilyEachImplementation(receiver, selection.readFrom(home))) {
                return false;
            }
            if (!isCanonicalFamilyHome(
                    receiver, home, ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments()))) {
                return false;
            }
            snapshot.setObject(bytecode, frame, familySnapshot(receiver));
            return true;
        }

        /*
         * The generic selection of Bytes, Vector and Matrix. It replaces no
         * cached entry, so a site that also sees an overriding or uncached
         * receiver keeps its standard entries. Bytes iterate their octets
         * exactly as an Array iterates its elements.
         */
        @Specialization(guards = "isIndexedFamilyValue(receiver)")
        @InliningCutoff
        public static boolean doFamilyGeneric(
                LocalAccessor snapshot,
                ProtosObjectValue receiver,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            ProtosPrelude prelude = ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
            boolean standard = receiver instanceof com.guillermomolina.protos.runtime.ProtosBytesValue bytes
                    ? selectsStandardBytes(bytes, prelude)
                    : selectsStandardLinearAlgebra(receiver, prelude);
            if (!standard) {
                return false;
            }
            snapshot.setObject(bytecode, frame, familySnapshot(receiver));
            return true;
        }

        @Specialization(guards = "!isArrayOrIndexedFamilyValue(receiver)")
        public static boolean doOther(LocalAccessor snapshot, Object receiver) {
            return false;
        }

        static boolean isArrayOrIndexedFamilyValue(Object receiver) {
            return receiver instanceof ProtosArrayValue
                    || receiver instanceof ProtosStringValue
                    || isIndexedFamilyValue(receiver);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return ReadMember.liveInheritedHomeOrNull(shared, receiver);
        }

        static boolean isIndexedFamilyValue(Object receiver) {
            return receiver instanceof com.guillermomolina.protos.runtime.ProtosBytesValue
                    || receiver instanceof com.guillermomolina.protos.runtime.ProtosVectorValue
                    || receiver instanceof com.guillermomolina.protos.runtime.ProtosMatrixValue;
        }

        static ArrayEachSnapshot familySnapshot(ProtosObjectValue receiver) {
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosBytesValue bytes) {
                return bytesSnapshot(bytes);
            }
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosVectorValue vector) {
                return new ArrayEachSnapshot(vector.indexedGenerationSnapshot());
            }
            return new ArrayEachSnapshot(((com.guillermomolina.protos.runtime.ProtosMatrixValue) receiver).indexedGenerationSnapshot());
        }

        /* The standard implementation of the receiver's family, by identity. */
        static boolean isFamilyEachImplementation(Object receiver, Object behavior) {
            if (!(behavior instanceof ProtosClosureValue closure)) {
                return false;
            }
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosBytesValue) {
                return ProtosStandardBytesProtocol.isStandardEachImplementation(closure);
            }
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosVectorValue) {
                return ProtosStandardLinearAlgebraProtocol.isStandardVectorEachImplementation(closure);
            }
            return ProtosStandardLinearAlgebraProtocol.isStandardMatrixEachImplementation(closure);
        }

        /* Specialization time only: the implementation classification of an all-FROZEN chain. */
        static boolean frozenFamilyImplementation(
                boolean frozen, ProtosObjectValue receiver, ProtosValueLookup.StructuralSelection selection) {
            return frozen && isFamilyEachImplementation(receiver, selection.read());
        }

        /*
         * The canonical home of the family: the Bytes prototype of the
         * admitted Prelude, or a standard module member registered in it for
         * Vector and Matrix. Registration is consulted without importing.
         */
        @TruffleBoundary
        static boolean isCanonicalFamilyHome(
                ProtosObjectValue receiver, ProtosObjectValue home, ProtosPrelude prelude) {
            if (prelude == null) {
                return false;
            }
            if (receiver instanceof com.guillermomolina.protos.runtime.ProtosBytesValue) {
                try {
                    return home == prelude.bytesPrototypeForRuntime();
                } catch (IllegalStateException unavailable) {
                    return false;
                }
            }
            return prelude.isStandardModuleMemberForRuntime(home);
        }

        /*
         * The complete selection of a Vector or Matrix {@code each}, observed
         * without invoking anything: the family's standard implementation at
         * a registered standard member home, with the canonical root
         * {@code call}.
         */
        @TruffleBoundary
        static boolean selectsStandardLinearAlgebra(ProtosObjectValue receiver, ProtosPrelude prelude) {
            if (prelude == null
                    || ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime() == null) {
                return false;
            }
            try {
                return ProtosValueLookup.lookup(receiver, "each", prelude)
                        .map(found -> isFamilyEachImplementation(receiver, found.value())
                                && prelude.isStandardModuleMemberForRuntime(found.home()))
                        .orElse(false);
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }

        static ArrayEachSnapshot snapshot(ProtosArrayValue receiver) {
            return new ArrayEachSnapshot(receiver.indexedGenerationSnapshot());
        }

        /* One independent copy of the octets, kept primitive until each advance. */
        static ArrayEachSnapshot bytesSnapshot(com.guillermomolina.protos.runtime.ProtosBytesValue receiver) {
            return new ArrayEachSnapshot(
                    com.guillermomolina.protos.runtime.ProtosIndexedSnapshot.octetElements(
                            receiver.octetSnapshot()));
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        static ProtosStandardObjectProtocol.CanonicalRootCallSelection rootCallSelection() {
            return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
        }

        static boolean allOwnersFrozen(ProtosValueLookup.StructuralSelection selection) {
            return selection != null && selection.allOwnersFrozen();
        }

        /* Specialization time only: the classification of an all-FROZEN chain. */
        static boolean frozenStandardEach(
                boolean frozen, ProtosValueLookup.StructuralSelection selection) {
            return frozen && ProtosStandardArrayProtocol.isStandardEachBehavior(selection.read());
        }

        /* Specialization-time only: null when the receiver owns the slot. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectInherited(
                ProtosObjectValue receiver, Shape receiverShape) {
            if (!receiver.usesObjectStorageForRuntime()
                    || ProtosValueLookup.hasProperty(receiverShape, "each")) {
                return null;
            }
            Object parent = receiver.parent().orElse(null);
            if (parent == null) {
                return null;
            }
            return ProtosValueLookup.selectStructural(parent, "each");
        }

        @TruffleBoundary
        static boolean selectsStandardBytes(
                com.guillermomolina.protos.runtime.ProtosBytesValue receiver, ProtosPrelude prelude) {
            if (prelude == null
                    || ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime() == null) {
                return false;
            }
            try {
                ProtosObjectValue canonicalHome = prelude.bytesPrototypeForRuntime();
                return ProtosValueLookup.lookup(receiver, "each", prelude)
                        .map(found -> found.value() instanceof ProtosClosureValue closure
                                && ProtosStandardBytesProtocol.isStandardEachImplementation(closure)
                                && found.home() == canonicalHome)
                        .orElse(false);
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }

        /*
         * The complete selections, observed without invoking anything. A
         * missing or unsupported selection is not standard: the dispatched
         * GetMethod then raises its own Error.
         */
        @TruffleBoundary
        static boolean selectsStandard(ProtosArrayValue receiver, ProtosPrelude prelude) {
            if (ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime() == null) {
                return false;
            }
            try {
                return ProtosValueLookup.lookup(receiver, "each", prelude)
                        .map(found -> ProtosStandardArrayProtocol
                                .isStandardEachBehavior(found.value()))
                        .orElse(false);
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                return false;
            }
        }
    }
    /**
     * Advances an admitted Array snapshot or Range cursor before executing the
     * callback, writing its parameter through a {@link LocalAccessor}. Array
     * and Range long specializations use primitive {@code long} local storage;
     * the object specializations preserve other Array values and exact Range
     * Integers, including values beyond signed-64 bounds. The boolean result
     * controls the enclosing While: false means exhausted, true means one
     * element was stored. Suspension resumes the current callback without
     * advancing the snapshot or cursor twice.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "element")
    @ConstantOperand(type = LocalAccessor.class, name = "cursor")
    public static final class IterationNext {
        @Specialization(guards = "isString(iteration)")
        public static boolean doString(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration,
                @Cached TruffleString.SubstringNode substring) {
            StringEachCursor state = (StringEachCursor) iteration;
            if (!state.hasNext()) {
                return false;
            }
            element.setObject(bytecode, frame, state.advance(substring));
            return true;
        }

        /*
         * The cursor is read inside the operation from its constant local, so
         * no separate cursor load is executed per advance, and each iteration
         * family stays an independently profiled specialization.
         */
        /*
         * A primitive cursor whose step is 1 or -1 never overflows: the
         * advance runs only after next < stop (ascending) or next > stop
         * (descending) held, so next + step is at most stop or at least
         * stop and stays inside the signed long domain.
         */
        @Specialization(guards = "isRangeUnitStep(iteration)")
        public static boolean doRangeUnitStep(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            RangeIterationState state = (RangeIterationState) iteration;
            if (!state.hasNextUnitStep()) {
                return false;
            }
            element.setLong(bytecode, frame, state.advanceUnitStep());
            return true;
        }

        @Specialization(guards = "isRangeLong(iteration)")
        public static boolean doRangeLong(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            RangeIterationState state = (RangeIterationState) iteration;
            if (!state.hasNext()) {
                return false;
            }
            element.setLong(bytecode, frame, state.advance());
            return true;
        }

        @Specialization(guards = "isRangeExact(iteration)")
        public static boolean doRangeExact(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            Object current = ((RangeIterationState) iteration).advanceExactOrNull();
            if (current == null) {
                return false;
            }
            element.setObject(bytecode, frame, current);
            return true;
        }

        /*
         * Homogeneous primitive generations: the storage proves the carrier,
         * so no element is inspected before it is read.
         */
        @Specialization(guards = "isArrayIntegerStorage(iteration)")
        public static boolean doArrayIntegerStorage(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            ArrayEachSnapshot snapshot = (ArrayEachSnapshot) iteration;
            if (!snapshot.hasNext()) {
                return false;
            }
            element.setLong(bytecode, frame, snapshot.advanceLong());
            return true;
        }

        @Specialization(guards = "isArrayDoubleStorage(iteration)")
        public static boolean doArrayDoubleStorage(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            ArrayEachSnapshot snapshot = (ArrayEachSnapshot) iteration;
            if (!snapshot.hasNext()) {
                return false;
            }
            element.setDouble(bytecode, frame, snapshot.advanceDouble());
            return true;
        }

        @Specialization(guards = "isArrayBooleanStorage(iteration)")
        public static boolean doArrayBooleanStorage(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            ArrayEachSnapshot snapshot = (ArrayEachSnapshot) iteration;
            if (!snapshot.hasNext()) {
                return false;
            }
            element.setBoolean(bytecode, frame, snapshot.advanceBoolean());
            return true;
        }

        /*
         * One binder over a standard association snapshot: only the key of
         * the reached association is read and stored.
         */
        @Specialization(guards = "isAssociation(iteration)")
        public static boolean doAssociationKey(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            AssociationEachSnapshot snapshot = (AssociationEachSnapshot) iteration;
            if (!snapshot.hasNext()) {
                return false;
            }
            element.setObject(bytecode, frame, snapshot.key());
            snapshot.advance();
            return true;
        }

        @Specialization(guards = "isArrayLong(iteration)")
        public static boolean doArrayLong(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            element.setLong(bytecode, frame, (Long) ((ArrayEachSnapshot) iteration).advance());
            return true;
        }

        @Specialization(guards = "isArrayObject(iteration)")
        public static boolean doArrayObject(
                LocalAccessor element,
                LocalAccessor cursor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("cursor.getObject(bytecode, frame)") Object iteration) {
            ArrayEachSnapshot snapshot = (ArrayEachSnapshot) iteration;
            if (!snapshot.hasNext()) {
                return false;
            }
            element.setObject(bytecode, frame, snapshot.advance());
            return true;
        }

        static boolean isRangeUnitStep(Object iteration) {
            return iteration instanceof RangeIterationState state && !state.isExact() && state.isUnitStep();
        }

        static boolean isRangeLong(Object iteration) {
            return iteration instanceof RangeIterationState state && !state.isExact() && !state.isUnitStep();
        }

        static boolean isRangeExact(Object iteration) {
            return iteration instanceof RangeIterationState state && state.isExact();
        }

        static boolean isAssociation(Object iteration) {
            return iteration instanceof AssociationEachSnapshot;
        }

        static boolean isString(Object iteration) {
            return iteration instanceof StringEachCursor;
        }

        static boolean isArrayIntegerStorage(Object iteration) {
            return iteration instanceof ArrayEachSnapshot snapshot && snapshot.isIntegerStorage();
        }

        static boolean isArrayDoubleStorage(Object iteration) {
            return iteration instanceof ArrayEachSnapshot snapshot && snapshot.isDoubleStorage();
        }

        static boolean isArrayBooleanStorage(Object iteration) {
            return iteration instanceof ArrayEachSnapshot snapshot && snapshot.isBooleanStorage();
        }

        static boolean isArrayLong(Object iteration) {
            return iteration instanceof ArrayEachSnapshot snapshot
                    && snapshot.isObjectStorage()
                    && snapshot.nextIsLong();
        }

        static boolean isArrayObject(Object iteration) {
            return iteration instanceof ArrayEachSnapshot snapshot
                    && snapshot.isObjectStorage()
                    && !snapshot.nextIsLong();
        }
    }

    /**
     * The internal iteration of a standard {@code Range} or
     * {@code InvertedRange} {@code each} ({@code stepped} false) or
     * {@code eachStep} ({@code stepped} true) send whose receiver and
     * operands are already evaluated: stores the cursor in the constant
     * {@code cursor} local and answers true, or stores nothing and answers
     * false.
     *
     * <p>The cursor is established only when the receiver is a FROZEN direct
     * child of the exact {@code Range} or {@code InvertedRange} binding of
     * the admitted Prelude, that FROZEN prototype owns the selected
     * {@code each} and {@code eachStep} (so the {@code this.eachStep}
     * delegation of {@code each} selects the same canonical source-backed
     * behavior), the receiver owns neither selector, its bounds are
     * Integers, an explicit step is an Integer of the direction of the
     * prototype, the {@code Integer.recognizes} selection is FROZEN, the
     * SmallInteger {@code <}, {@code >} and {@code +} selections are the
     * standard ones and the root {@code call} selection is canonical. When a
     * bound or the step is a large Integer, or the cursor may leave the
     * signed-64 range, the {@code <}, {@code >} and {@code +} selections of
     * the large Integer family must also be FROZEN and standard, because the
     * canonical loop then compares and advances large receivers. Every other
     * receiver, representation or step answers false, and the lowering
     * invokes the ordinarily selected behavior with the same already
     * evaluated operands, which signals any step Error in its source order.
     * Nothing is invoked here.
     *
     * <p>The cursor starts at the start bound, ends before the exclusive stop
     * bound and advances by the step: for {@code each}, {@code +1} when the
     * selected canonical prototype is {@code Range} and {@code -1} when it is
     * {@code InvertedRange}, exactly as the inherited source methods delegate
     * to {@code eachStep}; for {@code eachStep}, the explicit step. The order
     * of the bounds never chooses the direction; it only decides whether the
     * traversal is empty. Signed-64 operands establish the primitive cursor;
     * any large bound or step establishes the exact cursor, which keeps the
     * published Integer representations of every visited value.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "stepped")
    @ConstantOperand(type = LocalAccessor.class, name = "cursor")
    public static final class PrepareRangeIteration {
        static final String START = "start";
        static final String STOP = "stop";

        static final String LESS = "<";
        static final String GREATER = ">";
        static final String PLUS = "+";

        /*
         * The cached iteration of a FROZEN receiver Shape that owns neither
         * selector, whose immutable parent is the exact canonical prototype
         * of the cached Prelude. That prototype owns the canonical each and
         * eachStep, the Integer.recognizes selection is FROZEN and, for
         * frozenLongIterationOperators, the signed-64 operator chains are
         * FROZEN and standard, all proven when the entry is installed; the
         * root call selection is an assumption. Signed-64 operands whose
         * cursor stays in the signed-64 range therefore initialize the
         * primitive cursor directly from the bounds read through the
         * receiver Shape. Any other operand takes the complete selection.
         *
         * The captured entry derives the same facts from the Prelude read
         * once, from the final field of the compact invocation's own
         * Closure, when it is installed; it binds null once the invocation
         * published its activation, and never applies when the Closure
         * captured no Prelude. The general entry below serves every other
         * invocation and keeps caller inheritance.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "receiverShape.check(receiver)",
                    "eachSelection != null",
                    "hasSelectionParent(receiver, eachSelection)",
                    "callSelection != null",
                    "callSelection.isValid()",
                    "frozenLongIterationOperators"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCaptured(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectCanonicalEach(receiver, receiverShape, cachedPrelude)")
                        ProtosValueLookup.StructuralSelection eachSelection,
                @Cached("isAscending(eachSelection, cachedPrelude)") boolean ascending,
                @Cached("boundGetter(receiverShape, START)") PropertyGetter startGetter,
                @Cached("boundGetter(receiverShape, STOP)") PropertyGetter stopGetter,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection,
                @Cached("frozenStandardLongOperators(cachedPrelude, LESS, GREATER, PLUS)")
                        boolean frozenLongIterationOperators) {
            return prepareCanonical(stepped, cursor, receiver, step, ascending,
                    startGetter, stopGetter, cachedPrelude, frame, bytecode);
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "prelude == cachedPrelude",
                    "receiverShape.check(receiver)",
                    "eachSelection != null",
                    "hasSelectionParent(receiver, eachSelection)",
                    "callSelection != null",
                    "callSelection.isValid()",
                    "frozenLongIterationOperators"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCached(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectCanonicalEach(receiver, receiverShape, cachedPrelude)")
                        ProtosValueLookup.StructuralSelection eachSelection,
                @Cached("isAscending(eachSelection, cachedPrelude)") boolean ascending,
                @Cached("boundGetter(receiverShape, START)") PropertyGetter startGetter,
                @Cached("boundGetter(receiverShape, STOP)") PropertyGetter stopGetter,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection,
                @Cached("frozenStandardLongOperators(cachedPrelude, LESS, GREATER, PLUS)")
                        boolean frozenLongIterationOperators) {
            return prepareCanonical(stepped, cursor, receiver, step, ascending,
                    startGetter, stopGetter, cachedPrelude, frame, bytecode);
        }

        /*
         * Shared form for compatible Contexts. Installation establishes, through the complete
         * selectCanonicalEach proof, only owner-free structural facts: the FROZEN receiver Shape
         * (bounds present, neither selector owned), its bound getters, the Range, InvertedRange
         * and Integer bindings, the FROZEN each and eachStep chains owned by the receiver's
         * parent and the FROZEN Integer.recognizes chain. Every execution validates them on the
         * actual receiver and the actual Prelude of this invocation: the actual parent must be
         * the current Range or InvertedRange binding (which also chooses the direction) and the
         * actual owner of both selected Closures. The signed-64 less, greater and plus proof
         * keeps the FROZEN obligations of frozenStandardLongOperators: their FROZEN binding and
         * operator chains are validated live and their actual selections classified.
         */
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "receiver.usesObjectStorageForRuntime()",
                    "receiverShape.check(receiver)",
                    "eachSelection != null",
                    "callSelection != null",
                    "callSelection.isValid()",
                    "direction != 0",
                    "liveFrozenLongOperators(prelude, smallInteger, less, greater, plus)"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doShared(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("sharedCanonicalSelection(receiver, receiverShape, prelude, EACH)")
                        ProtosValueLookup.StructuralSelection eachSelection,
                @Cached("sharedCanonicalSelection(receiver, receiverShape, prelude, EACH_STEP)")
                        ProtosValueLookup.StructuralSelection eachStepSelection,
                @Cached("sharedBinding(eachSelection, prelude, RANGE)")
                        ProtosValueLookup.StructuralSelection rangeBinding,
                @Cached("sharedBinding(eachSelection, prelude, INVERTED_RANGE)")
                        ProtosValueLookup.StructuralSelection invertedBinding,
                @Cached("sharedBinding(eachSelection, prelude, INTEGER)")
                        ProtosValueLookup.StructuralSelection integerBinding,
                @Cached("sharedRecognizes(eachSelection, prelude)")
                        ProtosValueLookup.StructuralSelection recognizes,
                @Cached("boundGetter(receiverShape, START)") PropertyGetter startGetter,
                @Cached("boundGetter(receiverShape, STOP)") PropertyGetter stopGetter,
                @Cached.Exclusive @Cached("rootCallSelection()")
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection callSelection,
                @Bind("liveDirection(receiver, prelude, eachSelection, eachStepSelection, rangeBinding, invertedBinding, integerBinding, recognizes)")
                        int direction,
                @Cached("sharedLongBinding(eachSelection, prelude)")
                        ProtosValueLookup.StructuralSelection smallInteger,
                @Cached("sharedLongOperator(eachSelection, prelude, LESS)")
                        ProtosValueLookup.StructuralSelection less,
                @Cached("sharedLongOperator(eachSelection, prelude, GREATER)")
                        ProtosValueLookup.StructuralSelection greater,
                @Cached("sharedLongOperator(eachSelection, prelude, PLUS)")
                        ProtosValueLookup.StructuralSelection plus) {
            return prepareCanonical(stepped, cursor, receiver, step, direction > 0,
                    startGetter, stopGetter, prelude, frame, bytecode);
        }

        static final String EACH = "each";
        static final String EACH_STEP = "eachStep";
        static final String RANGE = "Range";
        static final String INVERTED_RANGE = "InvertedRange";
        static final String INTEGER = "Integer";

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static boolean isOrdinaryObject(Object receiver) {
            return ProtosValueLookup.isOrdinaryObject(receiver);
        }

        /*
         * Installation only: the owner-free FROZEN selection of {@code selector} owned by the
         * receiver's direct parent, established only when the complete canonical proof of
         * selectCanonicalEach holds for this receiver and Prelude; null otherwise.
         */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection sharedCanonicalSelection(
                ProtosObjectValue receiver, Shape receiverShape, ProtosPrelude prelude, String selector) {
            if (selectCanonicalEach(receiver, receiverShape, prelude) == null) {
                return null;
            }
            Object parent = receiver.parent().orElse(null);
            ProtosValueLookup.StructuralSelection selection =
                    ProtosValueLookup.selectStructural(parent, selector);
            return selection != null
                            && selection.home() == parent
                            && selection.allOwnersFrozen()
                            && selection.read() instanceof ProtosClosureValue
                    ? selection.withoutOwners()
                    : null;
        }

        /* Installation only: the owner-free local Prelude binding {@code name}. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection sharedBinding(
                ProtosValueLookup.StructuralSelection admitted, ProtosPrelude prelude, String name) {
            if (admitted == null) {
                return null;
            }
            ProtosValueLookup.StructuralSelection binding =
                    ProtosNumericSelectionNode.selectBinding(prelude, name);
            return binding == null ? null : binding.withoutOwners();
        }

        /* Installation only: the FROZEN SmallInteger binding of the operator proof. */
        static ProtosValueLookup.StructuralSelection sharedLongBinding(
                ProtosValueLookup.StructuralSelection admitted, ProtosPrelude prelude) {
            return admitted == null ? null : ProtosNumericSelectionNode.sharedFrozenLongBinding(prelude);
        }

        /* Installation only: one FROZEN standard SmallInteger operator chain. */
        static ProtosValueLookup.StructuralSelection sharedLongOperator(
                ProtosValueLookup.StructuralSelection admitted, ProtosPrelude prelude, String selector) {
            return admitted == null
                    ? null
                    : ProtosNumericSelectionNode.sharedFrozenLongOperator(prelude, selector);
        }

        /*
         * frozenStandardLongOperators(prelude, <, >, +) on the actual Prelude: the FROZEN binding
         * and operator chains observed at installation, validated live, selecting the standard
         * operators at their actual owners.
         */
        @NonIdempotent
        static boolean liveFrozenLongOperators(
                ProtosPrelude prelude,
                ProtosValueLookup.StructuralSelection smallInteger,
                ProtosValueLookup.StructuralSelection less,
                ProtosValueLookup.StructuralSelection greater,
                ProtosValueLookup.StructuralSelection plus) {
            return ProtosNumericSelectionNode.liveFrozenLongOperator(prelude, smallInteger, less, LESS)
                    && ProtosNumericSelectionNode.liveFrozenLongOperator(prelude, smallInteger, greater, GREATER)
                    && ProtosNumericSelectionNode.liveFrozenLongOperator(prelude, smallInteger, plus, PLUS);
        }

        /* Installation only: the owner-free FROZEN Integer.recognizes selection. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection sharedRecognizes(
                ProtosValueLookup.StructuralSelection admitted, ProtosPrelude prelude) {
            if (admitted == null) {
                return null;
            }
            try {
                ProtosValueLookup.StructuralSelection recognizes =
                        ProtosValueLookup.selectStructural(prelude.integerPrototype(), "recognizes");
                return recognizes != null && recognizes.allOwnersFrozen()
                        ? recognizes.withoutOwners()
                        : null;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                return null;
            }
        }

        /*
         * The selectCanonicalEach obligations on the actual receiver and Prelude: 1 when the
         * actual parent is the current Range binding, -1 when it is the current InvertedRange
         * binding, 0 otherwise. The actual parent must own the selected each and eachStep
         * Closures over chains with the FROZEN installation Shapes, and the current Integer
         * prototype must select recognizes over its FROZEN installation chain. The receiver
         * Shape (FROZEN, bounds present, neither selector owned) is checked by the guard.
         */
        @NonIdempotent
        static int liveDirection(
                ProtosObjectValue receiver,
                ProtosPrelude prelude,
                ProtosValueLookup.StructuralSelection eachSelection,
                ProtosValueLookup.StructuralSelection eachStepSelection,
                ProtosValueLookup.StructuralSelection rangeBinding,
                ProtosValueLookup.StructuralSelection invertedBinding,
                ProtosValueLookup.StructuralSelection integerBinding,
                ProtosValueLookup.StructuralSelection recognizes) {
            if (prelude == null || eachSelection == null || eachStepSelection == null
                    || recognizes == null) {
                return 0;
            }
            ProtosObjectValue parent = eachSelection.liveInheritedHomeOrNull(receiver);
            if (parent == null
                    || eachStepSelection.liveInheritedHomeOrNull(receiver) != parent
                    || !(eachSelection.readFrom(parent) instanceof ProtosClosureValue)
                    || !(eachStepSelection.readFrom(parent) instanceof ProtosClosureValue)) {
                return 0;
            }
            ProtosObjectValue integer =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, integerBinding);
            if (integer == null || recognizes.liveHomeOrNull(integer) == null) {
                return 0;
            }
            if (parent == ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, rangeBinding)) {
                return 1;
            }
            return parent == ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, invertedBinding)
                    ? -1
                    : 0;
        }

        /*
         * The cursor of a receiver whose canonical iteration and signed-64
         * operators were proven when its entry was installed: signed-64
         * bounds read through the cached getters initialize the primitive
         * cursor directly.
         */
        private static boolean prepareCanonical(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                boolean ascending,
                PropertyGetter startGetter,
                PropertyGetter stopGetter,
                ProtosPrelude cachedPrelude,
                VirtualFrame frame,
                BytecodeNode bytecode) {
            Object start = startGetter.get(receiver);
            Object stop = stopGetter.get(receiver);
            if (start instanceof Long first
                    && stop instanceof Long last
                    && (!stepped || step instanceof Long)) {
                long delta = stepped ? (Long) step : (ascending ? 1L : -1L);
                if (ascending ? delta <= 0 : delta >= 0) {
                    return false;
                }
                if (staysSigned64(last, delta)) {
                    cursor.setObject(bytecode, frame, new RangeIterationState(first, last, delta));
                    return true;
                }
            }
            // A large bound or step, or a cursor that may leave the signed-64
            // range: the signed-64 operators are already proven; only the
            // large operand selections remain, behind the exact boundary.
            return prepareExact(stepped, cursor, receiver, step, cachedPrelude, frame, bytecode);
        }

        /*
         * Any other receiver or Prelude. It replaces no cached entry, so a
         * site that also sees a custom receiver keeps its standard entries.
         */
        @Specialization
        @InliningCutoff
        public static boolean doObject(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached ProtosNumericSelectionNode less,
                @Cached ProtosNumericSelectionNode greater,
                @Cached ProtosNumericSelectionNode plus) {
            return prepareSelected(
                    stepped, cursor, receiver, step, admittedPrelude(frame),
                    frame, bytecode, less, greater, plus);
        }

        @Fallback
        public static boolean doOther(
                boolean stepped, LocalAccessor cursor, Object receiver, Object step) {
            return false;
        }

        /*
         * The cold exact path of a cached canonical receiver: the complete
         * selection decides the step and any large operand selections, whose
         * signed-64 operators the cached entry already proved standard.
         */
        private static boolean prepareExact(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                ProtosPrelude prelude,
                VirtualFrame frame,
                BytecodeNode bytecode) {
            if (!selectsStandard(stepped, receiver, step, prelude)) {
                return false;
            }
            cursor.setObject(bytecode, frame, prepare(stepped, receiver, step, prelude));
            return true;
        }

        /*
         * The complete selection over the evaluated operands, then the general
         * or exact cursor. Arbitrary precision stays behind the boundaries of
         * selectsStandard and prepare.
         */
        private static boolean prepareSelected(
                boolean stepped,
                LocalAccessor cursor,
                ProtosObjectValue receiver,
                Object step,
                ProtosPrelude prelude,
                VirtualFrame frame,
                BytecodeNode bytecode,
                ProtosNumericSelectionNode less,
                ProtosNumericSelectionNode greater,
                ProtosNumericSelectionNode plus) {
            if (!selectsStandard(stepped, receiver, step, prelude)
                    || !less.execute(frame, LESS, 0L)
                    || !greater.execute(frame, GREATER, 0L)
                    || !plus.execute(frame, PLUS, 0L)) {
                return false;
            }
            cursor.setObject(bytecode, frame, prepare(stepped, receiver, step, prelude));
            return true;
        }

        /*
         * Whether a signed-64 cursor advancing by {@code delta} toward the
         * exclusive {@code stop} stays in the signed-64 range for every value
         * the canonical loop compares.
         */
        static boolean staysSigned64(long stop, long delta) {
            return delta > 0
                    ? stop <= Long.MAX_VALUE - delta + 1
                    : stop >= Long.MIN_VALUE - delta - 1;
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
        }

        /*
         * The compact invocation's own Closure, or null once it published its
         * activation.
         */
        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return ProtosNumericSelectionNode.capturedClosure(frame);
        }

        /* Specialization time only: the FROZEN standard signed-64 operator proof. */
        static boolean frozenStandardLongOperators(
                ProtosPrelude prelude, String less, String greater, String plus) {
            return ProtosNumericSelectionNode.frozenStandardLongOperators(prelude, less, greater, plus);
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        static ProtosStandardObjectProtocol.CanonicalRootCallSelection rootCallSelection() {
            return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
        }

        static PropertyGetter boundGetter(Shape receiverShape, String name) {
            return ProtosValueLookup.propertyGetterWithFinalAssumption(receiverShape, name);
        }

        /*
         * Specialization-time only: the FROZEN structural selection of each
         * starting at the receiver's parent, or null. Non-null only when the
         * receiver Shape is FROZEN, describes both bounds and owns neither
         * selector, the parent is the exact Range or InvertedRange binding of
         * the Prelude, that FROZEN prototype owns the canonical each and
         * eachStep, and the Integer.recognizes selection is FROZEN. A FROZEN
         * Shape and FROZEN owners cannot change, so these facts hold for every
         * receiver passing the Shape and parent guards.
         */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectCanonicalEach(
                ProtosObjectValue receiver, Shape receiverShape, ProtosPrelude prelude) {
            if (prelude == null
                    || !ProtosValueLookup.isOrdinaryObject(receiver)
                    || !receiver.usesObjectStorageForRuntime()
                    || !ProtosObjectValue.isFrozenShape(receiverShape)
                    || !ProtosValueLookup.hasProperty(receiverShape, "start")
                    || !ProtosValueLookup.hasProperty(receiverShape, "stop")
                    || ProtosValueLookup.hasProperty(receiverShape, "each")
                    || ProtosValueLookup.hasProperty(receiverShape, "eachStep")) {
                return null;
            }
            try {
                Object parent = receiver.parent().orElse(null);
                Object range = prelude.bindings().readLocalSlot("Range").orElse(null);
                Object inverted = prelude.bindings().readLocalSlot("InvertedRange").orElse(null);
                if (parent == null || (parent != range && parent != inverted)) {
                    return null;
                }
                ProtosObjectValue prototype = (ProtosObjectValue) parent;
                if (!selectsCanonicalMethod(receiver, "each", prototype)
                        || !selectsCanonicalMethod(receiver, "eachStep", prototype)) {
                    return null;
                }
                ProtosValueLookup.StructuralSelection recognizes =
                        ProtosValueLookup.selectStructural(prelude.integerPrototype(), "recognizes");
                if (recognizes == null || !recognizes.allOwnersFrozen()) {
                    return null;
                }
                ProtosValueLookup.StructuralSelection each =
                        ProtosValueLookup.selectStructural(prototype, "each");
                return each != null && each.allOwnersFrozen() ? each : null;
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return null;
            }
        }

        /* Specialization-time only: whether the selected prototype is Range. */
        @TruffleBoundary
        static boolean isAscending(
                ProtosValueLookup.StructuralSelection eachSelection, ProtosPrelude prelude) {
            return eachSelection != null
                    && prelude != null
                    && eachSelection.origin()
                            == prelude.bindings().readLocalSlot("Range").orElse(null);
        }

        @TruffleBoundary
        static boolean selectsStandard(
                boolean stepped, ProtosObjectValue receiver, Object step, ProtosPrelude prelude) {
            if (prelude == null
                    || !ProtosValueLookup.isOrdinaryObject(receiver)
                    || !receiver.isFrozen()
                    || ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime() == null) {
                return false;
            }
            try {
                Object parent = receiver.parent().orElse(null);
                Object range = prelude.bindings().readLocalSlot("Range").orElse(null);
                Object inverted = prelude.bindings().readLocalSlot("InvertedRange").orElse(null);
                boolean ascending;
                if (parent != null && parent == range) {
                    ascending = true;
                } else if (parent != null && parent == inverted) {
                    ascending = false;
                } else {
                    return false;
                }
                ProtosObjectValue prototype = (ProtosObjectValue) parent;
                if (!selectsCanonicalMethod(receiver, "each", prototype)
                        || !selectsCanonicalMethod(receiver, "eachStep", prototype)) {
                    return false;
                }
                Object start = receiver.readLocalSlot("start").orElse(null);
                Object stop = receiver.readLocalSlot("stop").orElse(null);
                if (!ProtosNumericValueSupport.isCurrentInteger(start)
                        || !ProtosNumericValueSupport.isCurrentInteger(stop)) {
                    return false;
                }
                Object increment = ascending ? 1L : -1L;
                if (stepped) {
                    if (!ProtosNumericValueSupport.isCurrentInteger(step)) {
                        return false;
                    }
                    int sign = ProtosNumericValueSupport.integerSignum(step);
                    if (ascending ? sign <= 0 : sign >= 0) {
                        return false;
                    }
                    increment = step;
                }
                ProtosValueLookup.StructuralSelection recognizes =
                        ProtosValueLookup.selectStructural(prelude.integerPrototype(), "recognizes");
                if (recognizes == null || !recognizes.allOwnersFrozen()) {
                    return false;
                }
                Object large = largeOperandOrNull(start, stop, increment, prelude);
                return large == null || selectsStandardLargeOperators(large, prelude);
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }

        /*
         * A large Integer whose {@code <}, {@code >} and {@code +} selections
         * the canonical loop observes, or null when every compared and added
         * value stays signed-64: a large bound or step itself, or a
         * representative large Integer when the signed-64 cursor may advance
         * past the signed-64 range before the exclusive stop ends the loop
         * (the canonical source then compares that large cursor). Every
         * large Integer delegates to the same Prelude prototype, so one
         * representative proves the selection for all of them.
         */
        private static Object largeOperandOrNull(
                Object start, Object stop, Object increment, ProtosPrelude prelude) {
            for (Object operand : new Object[] {start, stop, increment}) {
                if (ProtosNumericValueSupport.isLargeInteger(operand)) {
                    return operand;
                }
            }
            if (staysSigned64((Long) stop, (Long) increment)) {
                return null;
            }
            return ProtosNumericValueSupport.addIntegers(Long.MAX_VALUE, 1L, prelude);
        }

        /*
         * Whether the {@code <}, {@code >} and {@code +} selections of the
         * large Integer {@code large} are owned by FROZEN chains and are the
         * standard Integer operations. The structural selection starts at
         * the delegation parent, because a numeric value is never itself a
         * structural lookup origin.
         */
        private static boolean selectsStandardLargeOperators(Object large, ProtosPrelude prelude) {
            Object origin = ProtosValueLookup.delegationParent(large, prelude).orElse(null);
            if (!(origin instanceof ProtosObjectValue)) {
                return false;
            }
            for (String selector : new String[] {LESS, GREATER, PLUS}) {
                ProtosValueLookup.StructuralSelection selection =
                        ProtosValueLookup.selectStructural(origin, selector);
                if (selection == null
                        || !selection.allOwnersFrozen()
                        || !ProtosNumericSelectionNode.standard(
                                selector, large, selection.read(), selection.home(), prelude)) {
                    return false;
                }
            }
            return true;
        }

        /*
         * Whether the complete selection of {@code selector} on the receiver
         * is owned by {@code prototype}, the exact Prelude binding, over a
         * chain whose every examined object is FROZEN, and selects a Closure.
         * A FROZEN chain can change neither its slots nor its parents, so the
         * selected Closure is the one the canonical source installed in that
         * binding. The {@code eachStep} selection is the one that the
         * {@code this.eachStep} delegation of the canonical {@code each}
         * observes on the same receiver.
         */
        private static boolean selectsCanonicalMethod(
                ProtosObjectValue receiver, String selector, ProtosObjectValue prototype) {
            ProtosValueLookup.StructuralSelection selection =
                    ProtosValueLookup.selectStructural(receiver, selector);
            return selection != null
                    && selection.home() == prototype
                    && selection.allOwnersFrozen()
                    && selection.read() instanceof ProtosClosureValue;
        }

        /* The general and exact cursor; arbitrary precision is cold. */
        @TruffleBoundary
        static RangeIterationState prepare(
                boolean stepped, ProtosObjectValue receiver, Object step, ProtosPrelude prelude) {
            Object start = receiver.readLocalSlot("start").orElseThrow();
            Object stop = receiver.readLocalSlot("stop").orElseThrow();
            Object increment = stepped
                    ? step
                    : (receiver.parent().orElse(null)
                            == prelude.bindings().readLocalSlot("Range").orElse(null) ? 1L : -1L);
            if (start instanceof Long first && stop instanceof Long last
                    && increment instanceof Long delta) {
                return new RangeIterationState(first, last, delta);
            }
            return new RangeIterationState(start, stop, increment, prelude);
        }
    }


    /**
     * The cursor of one admitted standard Range iteration. Its direction is
     * the sign of the step chosen from the selected canonical prototype, not
     * the order of the bounds. Held only in a
     * Bytecode DSL local of the iterating root, so it survives that root's
     * suspensions and is never a guest value.
     */
    public static final class RangeIterationState {
        private long next;
        private final long stop;
        private final long step;
        private boolean exhausted;
        /* The exact cursor, used only when a bound or the step is a large Integer. */
        private final boolean exact;
        private Object exactNext;
        private final Object exactStop;
        private final Object exactStep;
        private final boolean ascending;
        private final ProtosPrelude prelude;

        RangeIterationState(long start, long stop, long step) {
            this.next = start;
            this.stop = stop;
            this.step = step;
            this.exact = false;
            this.exactNext = null;
            this.exactStop = null;
            this.exactStep = null;
            this.ascending = step > 0;
            this.prelude = null;
        }

        RangeIterationState(Object start, Object stop, Object step, ProtosPrelude prelude) {
            this.stop = 0L;
            this.step = 0L;
            this.exact = true;
            this.exactNext = start;
            this.exactStop = stop;
            this.exactStep = step;
            this.ascending = ProtosNumericValueSupport.integerSignum(step) > 0;
            this.prelude = prelude;
        }

        boolean isExact() {
            return exact;
        }

        /*
         * The exact cursor before the stop bound, after advancing it by the
         * step, or null once the stop bound is reached. Arbitrary-precision
         * comparison and addition are cold relative to the primitive cursor.
         */
        @TruffleBoundary
        Object advanceExactOrNull() {
            int order = ProtosNumericValueSupport.compareIntegers(exactNext, exactStop);
            if (ascending ? order >= 0 : order <= 0) {
                return null;
            }
            Object current = exactNext;
            exactNext = ProtosNumericValueSupport.addIntegers(current, exactStep, prelude);
            return current;
        }

        boolean isUnitStep() {
            return !exact && (step == 1L || step == -1L);
        }

        /*
         * Termination of a unit-step primitive cursor. Such a cursor is never
         * marked exhausted, because its advance cannot overflow.
         */
        boolean hasNextUnitStep() {
            return step == 1L ? next < stop : next > stop;
        }

        /*
         * Advances a unit-step primitive cursor; called only after
         * hasNextUnitStep() answered true. Then next < stop <= Long.MAX_VALUE
         * (step 1) or next > stop >= Long.MIN_VALUE (step -1), so next + step
         * cannot overflow.
         */
        long advanceUnitStep() {
            long current = next;
            next = current + step;
            return current;
        }

        boolean hasNext() {
            return !exhausted && (step > 0 ? next < stop : next > stop);
        }

        long advance() {
            long current = next;
            long following = current + step;
            if (((current ^ following) & (step ^ following)) < 0) {
                exhausted = true;
            } else {
                next = following;
            }
            return current;
        }
    }

    /**
     * The internal construction of a call of the evaluated {@code factory}
     * with the two evaluated bounds {@code start} and {@code stop}, the
     * single producer of its site's value: the completed value is stored in
     * the constant {@code outcome} local and the operation answers whether it
     * is a suspended invocation that the lowering must compose; a terminal
     * site keeps a suspended selected factory in its terminal transport
     * instead.
     *
     * <p>The Range is constructed only when the factory is exactly the
     * {@code Range} or {@code InvertedRange} binding of the admitted Prelude
     * and the complete source-backed construction would run, without
     * signaling, through only standard selections: both canonical prototypes
     * are FROZEN ordinary objects whose immediate parent is the root Object,
     * each owns its source-backed {@code construct} and {@code init} and owns
     * no {@code call}, {@code parent} or {@code freeze}; the root Object
     * selects the standard {@code call}, {@code construct}, {@code parent}
     * and {@code freeze}; the {@code Integer.recognizes} selection and the
     * Array {@code size} and {@code at} selections over the forwarded
     * argument Array are FROZEN standard selections; both bounds are
     * Integers; and the SmallInteger {@code ==} and the {@code <}, {@code >},
     * {@code <=} and {@code >=} selections of the start bound's family are
     * the standard ones. Any other factory, bound or selection invokes the
     * selected factory here with the same evaluated operands, in the B5
     * packet of CallBinaryMethod, which produces its own result or Error in
     * source order.
     *
     * <p>The constructed Range is a fresh ordinary object whose immediate
     * parent is the factory when the bounds are in its direction, and the
     * opposite canonical prototype otherwise ({@code Range}: start &lt;=
     * stop; {@code InvertedRange}: start &gt;= stop; equal bounds keep the
     * factory), with exactly the local slots {@code start} and {@code stop}
     * holding the supplied Integers unchanged, then FROZEN, through the same
     * object mutation path as the source initialization.
     *
     * <p>The cached entry specializes on the selected callable: the exact
     * factory identity and the identity of the compact invocation's own
     * Closure, or of the admitted Prelude. Every FROZEN fact is proven
     * when the entry is installed; a mutable root is guarded by its
     * structural selections and reads and classifies the selected slots on
     * every execution, so a reassignment that preserves the Shape is
     * observed.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "terminal")
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class MakeRange {
        static final String CALL = "call";
        static final String CONSTRUCT = "construct";
        static final String PARENT = "parent";
        static final String FREEZE = "freeze";

        static final String EQUAL = "==";
        static final String LESS = "<";
        static final String GREATER = ">";
        static final String LESS_EQUAL = "<=";
        static final String GREATER_EQUAL = ">=";

        /*
         * Signed-64 bounds of a cached canonical factory. Every fact of the
         * canonical construction (canonical prototypes, FROZEN standard root
         * call, construct, parent and freeze, FROZEN standard signed-64
         * comparisons) is classified once, when the entry is installed; a
         * FROZEN chain keeps it for good. Only the factory and Prelude
         * identities are compared, then the bounds choose the prototype and
         * the Range is constructed through cached object operations.
         *
         * The captured entry reads the Prelude once, from the final field of
         * the compact invocation's own Closure, when it is installed; it binds
         * null once the invocation published its activation, and never
         * applies when the Closure captured no Prelude.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "opposite != null",
                    "standard"
                },
                limit = "2",
                excludeForUncached = true)
        public static boolean doCapturedLong(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                long start,
                long stop,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("oppositeOrNull(cachedFactory, cachedPrelude)") ProtosObjectValue opposite,
                @Cached("isRange(cachedFactory, cachedPrelude)") boolean ascending,
                @Cached("frozenStandardConstruction(cachedFactory, cachedPrelude)") boolean standard,
                @Shared("startGet") @Cached DynamicObject.GetNode startGet,
                @Shared("startPut") @Cached DynamicObject.PutNode startPut,
                @Shared("stopGet") @Cached DynamicObject.GetNode stopGet,
                @Shared("stopPut") @Cached DynamicObject.PutNode stopPut,
                @Shared("freeze") @Cached DynamicObject.SetShapeFlagsNode freeze) {
            boolean keep = ascending ? start <= stop : start >= stop;
            outcome.setObject(bytecode, frame, construct(keep ? cachedFactory : opposite, start, stop,
                    startGet, startPut, stopGet, stopPut, freeze));
            return false;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "opposite != null",
                    "standard"
                },
                limit = "2",
                excludeForUncached = true)
        public static boolean doLong(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                long start,
                long stop,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("oppositeOrNull(cachedFactory, cachedPrelude)") ProtosObjectValue opposite,
                @Cached("isRange(cachedFactory, cachedPrelude)") boolean ascending,
                @Cached("frozenStandardConstruction(cachedFactory, cachedPrelude)") boolean standard,
                @Shared("startGet") @Cached DynamicObject.GetNode startGet,
                @Shared("startPut") @Cached DynamicObject.PutNode startPut,
                @Shared("stopGet") @Cached DynamicObject.GetNode stopGet,
                @Shared("stopPut") @Cached DynamicObject.PutNode stopPut,
                @Shared("freeze") @Cached DynamicObject.SetShapeFlagsNode freeze) {
            boolean keep = ascending ? start <= stop : start >= stop;
            outcome.setObject(bytecode, frame, construct(keep ? cachedFactory : opposite, start, stop,
                    startGet, startPut, stopGet, stopPut, freeze));
            return false;
        }

        /*
         * Shared typed construction for compatible Contexts. Installation requires the complete
         * frozenStandardConstruction proof for the first factory and Prelude and retains only
         * its owner-free structural facts. Every execution validates them on the actual
         * factory, the actual Range and InvertedRange bindings of this invocation's Prelude and
         * the actual owners they reach, so no factory, opposite prototype or Prelude is cached.
         * The FROZEN signed-64 comparison chains are part of the proof and validated likewise.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "direction != 0"
                },
                limit = "2",
                excludeForUncached = true)
        public static boolean doSharedLong(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                long start,
                long stop,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("sharedConstructionProof(factory, prelude)") SharedConstructionProof proof,
                @Bind("liveDirection(proof, factory, prelude)") int direction,
                @Shared("startGet") @Cached DynamicObject.GetNode startGet,
                @Shared("startPut") @Cached DynamicObject.PutNode startPut,
                @Shared("stopGet") @Cached DynamicObject.GetNode stopGet,
                @Shared("stopPut") @Cached DynamicObject.PutNode stopPut,
                @Shared("freeze") @Cached DynamicObject.SetShapeFlagsNode freeze) {
            boolean ascending = direction > 0;
            ProtosObjectValue opposite = ascending
                    ? ProtosNumericSelectionNode.liveBoundPrototypeOrNull(
                            prelude, proof.invertedBinding)
                    : ProtosNumericSelectionNode.liveBoundPrototypeOrNull(
                            prelude, proof.rangeBinding);
            boolean keep = ascending ? start <= stop : start >= stop;
            outcome.setObject(bytecode, frame, construct(keep ? factory : opposite, start, stop,
                    startGet, startPut, stopGet, stopPut, freeze));
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        /**
         * Owner-free structural facts of the canonical Range construction proof: the Prelude
         * bindings it reads, for each canonical prototype the selections proving its FROZEN
         * Shape, its immediate root parent and its owned source-backed construct and init, the
         * Integer.recognizes, SmallInteger equality and comparison chains, the Array size/at
         * chains and the root Object's call, construct, parent and freeze chains. Every observed
         * Shape except those of the Range, InvertedRange, Integer and Array bindings was FROZEN,
         * so a live Shape match proves a FROZEN live owner. It is passive metadata: it retains
         * no guest object and the actual owners and values are read on each execution.
         */
        static final class SharedConstructionProof {
            final ProtosValueLookup.StructuralSelection rangeBinding;
            final ProtosValueLookup.StructuralSelection invertedBinding;
            final ProtosValueLookup.StructuralSelection rangeRootCall;
            final ProtosValueLookup.StructuralSelection rangeConstruct;
            final ProtosValueLookup.StructuralSelection rangeInit;
            final ProtosValueLookup.StructuralSelection invertedRootCall;
            final ProtosValueLookup.StructuralSelection invertedConstruct;
            final ProtosValueLookup.StructuralSelection invertedInit;
            final ProtosValueLookup.StructuralSelection integerBinding;
            final ProtosValueLookup.StructuralSelection recognizes;
            final ProtosValueLookup.StructuralSelection smallIntegerBinding;
            final ProtosValueLookup.StructuralSelection equality;
            final ProtosValueLookup.StructuralSelection less;
            final ProtosValueLookup.StructuralSelection greater;
            final ProtosValueLookup.StructuralSelection lessEqual;
            final ProtosValueLookup.StructuralSelection greaterEqual;
            final ProtosValueLookup.StructuralSelection arrayBinding;
            final ProtosValueLookup.StructuralSelection size;
            final ProtosValueLookup.StructuralSelection at;
            final ProtosValueLookup.StructuralSelection call;
            final ProtosValueLookup.StructuralSelection construct;
            final ProtosValueLookup.StructuralSelection parent;
            final ProtosValueLookup.StructuralSelection freeze;

            SharedConstructionProof(
                    ProtosValueLookup.StructuralSelection rangeBinding,
                    ProtosValueLookup.StructuralSelection invertedBinding,
                    ProtosValueLookup.StructuralSelection rangeRootCall,
                    ProtosValueLookup.StructuralSelection rangeConstruct,
                    ProtosValueLookup.StructuralSelection rangeInit,
                    ProtosValueLookup.StructuralSelection invertedRootCall,
                    ProtosValueLookup.StructuralSelection invertedConstruct,
                    ProtosValueLookup.StructuralSelection invertedInit,
                    ProtosValueLookup.StructuralSelection integerBinding,
                    ProtosValueLookup.StructuralSelection recognizes,
                    ProtosValueLookup.StructuralSelection smallIntegerBinding,
                    ProtosValueLookup.StructuralSelection equality,
                    ProtosValueLookup.StructuralSelection less,
                    ProtosValueLookup.StructuralSelection greater,
                    ProtosValueLookup.StructuralSelection lessEqual,
                    ProtosValueLookup.StructuralSelection greaterEqual,
                    ProtosValueLookup.StructuralSelection arrayBinding,
                    ProtosValueLookup.StructuralSelection size,
                    ProtosValueLookup.StructuralSelection at,
                    ProtosValueLookup.StructuralSelection call,
                    ProtosValueLookup.StructuralSelection construct,
                    ProtosValueLookup.StructuralSelection parent,
                    ProtosValueLookup.StructuralSelection freeze) {
                this.rangeBinding = rangeBinding;
                this.invertedBinding = invertedBinding;
                this.rangeRootCall = rangeRootCall;
                this.rangeConstruct = rangeConstruct;
                this.rangeInit = rangeInit;
                this.invertedRootCall = invertedRootCall;
                this.invertedConstruct = invertedConstruct;
                this.invertedInit = invertedInit;
                this.integerBinding = integerBinding;
                this.recognizes = recognizes;
                this.smallIntegerBinding = smallIntegerBinding;
                this.equality = equality;
                this.less = less;
                this.greater = greater;
                this.lessEqual = lessEqual;
                this.greaterEqual = greaterEqual;
                this.arrayBinding = arrayBinding;
                this.size = size;
                this.at = at;
                this.call = call;
                this.construct = construct;
                this.parent = parent;
                this.freeze = freeze;
            }
        }

        /*
         * Installation only: the owner-free facts when the complete frozenStandardConstruction
         * proof (including the FROZEN signed-64 comparisons) holds for this factory and Prelude;
         * null otherwise.
         */
        @TruffleBoundary
        static SharedConstructionProof sharedConstructionProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            if (!frozenStandardConstruction(factory, prelude)) {
                return null;
            }
            try {
                ProtosObjectValue range =
                        (ProtosObjectValue) prelude.bindings().readLocalSlot("Range").orElseThrow();
                ProtosObjectValue inverted =
                        (ProtosObjectValue) prelude.bindings().readLocalSlot("InvertedRange").orElseThrow();
                ProtosObjectValue root = ProtosObjectValue.rootObject();
                ProtosObjectValue array = prelude.arrayPrototype();
                Object smallInteger = ProtosValueLookup.delegationParent(0L, prelude).orElse(null);
                SharedConstructionProof proof = new SharedConstructionProof(
                        bindingFact(prelude, "Range"),
                        bindingFact(prelude, "InvertedRange"),
                        frozenFact(range, CALL),
                        frozenFact(range, CONSTRUCT),
                        frozenFact(range, "init"),
                        frozenFact(inverted, CALL),
                        frozenFact(inverted, CONSTRUCT),
                        frozenFact(inverted, "init"),
                        bindingFact(prelude, "Integer"),
                        frozenFact(prelude.integerPrototype(), "recognizes"),
                        ProtosNumericSelectionNode.sharedFrozenLongBinding(prelude),
                        frozenFact(smallInteger, EQUAL),
                        ProtosNumericSelectionNode.sharedFrozenLongOperator(prelude, LESS),
                        ProtosNumericSelectionNode.sharedFrozenLongOperator(prelude, GREATER),
                        ProtosNumericSelectionNode.sharedFrozenLongOperator(prelude, LESS_EQUAL),
                        ProtosNumericSelectionNode.sharedFrozenLongOperator(prelude, GREATER_EQUAL),
                        bindingFact(prelude, "Array"),
                        frozenFact(array, "size"),
                        frozenFact(array, "at"),
                        frozenFact(root, CALL),
                        frozenFact(root, CONSTRUCT),
                        frozenFact(root, PARENT),
                        frozenFact(root, FREEZE));
                return isComplete(proof) ? proof : null;
            } catch (IllegalArgumentException
                    | IllegalStateException
                    | UnsupportedOperationException
                    | ClassCastException
                    | java.util.NoSuchElementException unavailable) {
                return null;
            }
        }

        /* Installation only: an owner-free FROZEN chain, or null. */
        private static ProtosValueLookup.StructuralSelection frozenFact(Object origin, String selector) {
            ProtosValueLookup.StructuralSelection selection =
                    ProtosValueLookup.selectStructural(origin, selector);
            return selection != null && selection.allOwnersFrozen() ? selection.withoutOwners() : null;
        }

        /* Installation only: an owner-free local Prelude binding, read live; or null. */
        private static ProtosValueLookup.StructuralSelection bindingFact(ProtosPrelude prelude, String name) {
            ProtosValueLookup.StructuralSelection binding =
                    ProtosNumericSelectionNode.selectBinding(prelude, name);
            return binding == null ? null : binding.withoutOwners();
        }

        private static boolean isComplete(SharedConstructionProof proof) {
            for (ProtosValueLookup.StructuralSelection fact : new ProtosValueLookup.StructuralSelection[] {
                proof.rangeBinding, proof.invertedBinding, proof.rangeRootCall, proof.rangeConstruct,
                proof.rangeInit, proof.invertedRootCall, proof.invertedConstruct, proof.invertedInit,
                proof.integerBinding, proof.recognizes, proof.smallIntegerBinding, proof.equality,
                proof.less, proof.greater, proof.lessEqual, proof.greaterEqual, proof.arrayBinding,
                proof.size, proof.at, proof.call, proof.construct, proof.parent, proof.freeze
            }) {
                if (fact == null) {
                    return false;
                }
            }
            return true;
        }

        /*
         * The canonicalFactoryOrNull and standard root obligations on the actual factory and
         * the actual objects reached from this invocation's Prelude: 1 when the factory is the
         * current Range binding, -1 when it is the current InvertedRange binding, 0 otherwise.
         */
        @NonIdempotent
        static int liveDirection(
                SharedConstructionProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            if (proof == null || prelude == null) {
                return 0;
            }
            ProtosObjectValue range =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.rangeBinding);
            ProtosObjectValue inverted =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.invertedBinding);
            if (range == null || inverted == null || (factory != range && factory != inverted)) {
                return 0;
            }
            if (!liveCanonicalPrototype(range, proof.rangeRootCall, proof.rangeConstruct, proof.rangeInit)
                    || !liveCanonicalPrototype(
                            inverted, proof.invertedRootCall, proof.invertedConstruct, proof.invertedInit)) {
                return 0;
            }
            ProtosObjectValue integer =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.integerBinding);
            if (integer == null || proof.recognizes.liveHomeOrNull(integer) == null) {
                return 0;
            }
            ProtosObjectValue smallInteger =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.smallIntegerBinding);
            ProtosObjectValue equalityHome =
                    smallInteger == null ? null : proof.equality.liveHomeOrNull(smallInteger);
            if (equalityHome == null
                    || !ProtosStandardNumberEqualityProtocol.isCanonicalStandardEqualitySelection(
                            proof.equality.readFrom(equalityHome), equalityHome, prelude)) {
                return 0;
            }
            if (!ProtosNumericSelectionNode.liveFrozenLongOperator(
                            prelude, proof.smallIntegerBinding, proof.less, LESS)
                    || !ProtosNumericSelectionNode.liveFrozenLongOperator(
                            prelude, proof.smallIntegerBinding, proof.greater, GREATER)
                    || !ProtosNumericSelectionNode.liveFrozenLongOperator(
                            prelude, proof.smallIntegerBinding, proof.lessEqual, LESS_EQUAL)
                    || !ProtosNumericSelectionNode.liveFrozenLongOperator(
                            prelude, proof.smallIntegerBinding, proof.greaterEqual, GREATER_EQUAL)) {
                return 0;
            }
            ProtosObjectValue array =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.arrayBinding);
            ProtosObjectValue sizeHome = array == null ? null : proof.size.liveHomeOrNull(array);
            ProtosObjectValue atHome = array == null ? null : proof.at.liveHomeOrNull(array);
            if (sizeHome == null || atHome == null
                    || !ProtosStandardArrayProtocol.isStandardIndexedBehavior(
                            "size", proof.size.readFrom(sizeHome))
                    || !ProtosStandardArrayProtocol.isStandardIndexedBehavior(
                            "at", proof.at.readFrom(atHome))) {
                return 0;
            }
            ProtosObjectValue root = ProtosObjectValue.rootObject();
            ProtosObjectValue callHome = proof.call.liveHomeOrNull(root);
            ProtosObjectValue constructHome = proof.construct.liveHomeOrNull(root);
            ProtosObjectValue parentHome = proof.parent.liveHomeOrNull(root);
            ProtosObjectValue freezeHome = proof.freeze.liveHomeOrNull(root);
            if (callHome == null || constructHome == null || parentHome == null || freezeHome == null
                    || !standardRoot(
                            proof.call.readFrom(callHome), callHome,
                            proof.construct.readFrom(constructHome), constructHome,
                            proof.parent.readFrom(parentHome), parentHome,
                            proof.freeze.readFrom(freezeHome), freezeHome)) {
                return 0;
            }
            return factory == range ? 1 : -1;
        }

        /*
         * isCanonicalPrototype on an actual prototype: its FROZEN installation Shape (no call,
         * parent or freeze slot) is matched by the call chain, whose next examined object must
         * be the actual root Object, and it owns source-backed construct and init.
         */
        private static boolean liveCanonicalPrototype(
                ProtosObjectValue prototype,
                ProtosValueLookup.StructuralSelection rootCall,
                ProtosValueLookup.StructuralSelection construct,
                ProtosValueLookup.StructuralSelection init) {
            return ProtosValueLookup.isOrdinaryObject(prototype)
                    && rootCall.liveHomeOrNull(prototype) == ProtosObjectValue.rootObject()
                    && liveOwnsSourceMethod(prototype, construct)
                    && liveOwnsSourceMethod(prototype, init);
        }

        /* ownsSourceMethod on an actual prototype and its FROZEN installation chain. */
        private static boolean liveOwnsSourceMethod(
                ProtosObjectValue prototype, ProtosValueLookup.StructuralSelection selection) {
            return selection.liveHomeOrNull(prototype) == prototype
                    && selection.readFrom(prototype) instanceof ProtosClosureValue closure
                    && closure.nativeBodyOrNullForRuntime() == null;
        }

        /*
         * Any other factory or bounds, including large Integer bounds of a
         * canonical factory, whose exact comparison is cold. It replaces no
         * cached entry, so a site that also sees another factory keeps its
         * cached entries eligible. Any representation other than an exact
         * ordinary object or Integer bounds skips the complete selection.
         * The standard construction completes here, including exact Integer
         * bounds; any other selected behavior is invoked here.
         */
        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static boolean doGeneric(
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                Object start,
                Object stop,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Cached ProtosNumericSelectionNode less,
                @Cached ProtosNumericSelectionNode greater,
                @Cached ProtosNumericSelectionNode lessEqual,
                @Cached ProtosNumericSelectionNode greaterEqual,
                @Shared("startGet") @Cached DynamicObject.GetNode startGet,
                @Shared("startPut") @Cached DynamicObject.PutNode startPut,
                @Shared("stopGet") @Cached DynamicObject.GetNode stopGet,
                @Shared("stopPut") @Cached DynamicObject.PutNode stopPut,
                @Shared("freeze") @Cached DynamicObject.SetShapeFlagsNode freeze) {
            if (ProtosValueLookup.isOrdinaryObject(factory)
                    && ProtosNumericValueSupport.isCurrentInteger(start)
                    && ProtosNumericValueSupport.isCurrentInteger(stop)) {
                ProtosObjectValue candidate = (ProtosObjectValue) factory;
                ProtosPrelude prelude = admittedPrelude(frame);
                if (selectsStandard(candidate, prelude)
                        && standardComparisons(frame, start, less, greater, lessEqual, greaterEqual)) {
                    outcome.setObject(bytecode, frame, construct(
                            exactPrototype(candidate, start, stop, prelude), start, stop,
                            startGet, startPut, stopGet, stopPut, freeze));
                    return false;
                }
            }
            Object result = call.execute(
                    frame, terminal, factory,
                    ProtosFrameArguments.dispatchedCall2(
                            null, ProtosFrameArguments.functionCallMarker(),
                            null, null, null, start, stop),
                    null, root);
            return StoreAndTestContinuation.storeResult(
                    outcome,
                    result,
                    frame, bytecode);
        }

        /*
         * The compact invocation's own Closure, or null once it published its
         * activation.
         */
        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return ProtosNumericSelectionNode.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
        }

        private static ProtosObjectValue construct(
                ProtosObjectValue prototype,
                Object start,
                Object stop,
                DynamicObject.GetNode startGet,
                DynamicObject.PutNode startPut,
                DynamicObject.GetNode stopGet,
                DynamicObject.PutNode stopPut,
                DynamicObject.SetShapeFlagsNode freeze) {
            ProtosObjectValue instance = new ProtosObjectValue(prototype);
            instance.createLocalSlotCanonical("start", ProtosNumericValueSupport.guestValue(start),
                    startGet, startPut);
            instance.createLocalSlotCanonical("stop", ProtosNumericValueSupport.guestValue(stop),
                    stopGet, stopPut);
            return instance.freeze(freeze);
        }

        /*
         * Specialization time only: whether the factory is canonical and the
         * root call, construct, parent and freeze selections and the
         * signed-64 comparisons are FROZEN standard selections.
         */
        @TruffleBoundary
        static boolean frozenStandardConstruction(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (canonicalFactoryOrNull(factory, prelude) == null) {
                return false;
            }
            ProtosValueLookup.StructuralSelection call = selectRoot(factory, CALL);
            ProtosValueLookup.StructuralSelection construct = selectRoot(factory, CONSTRUCT);
            ProtosValueLookup.StructuralSelection parent = selectRoot(factory, PARENT);
            ProtosValueLookup.StructuralSelection freeze = selectRoot(factory, FREEZE);
            return frozenStandard(
                            allOwnersFrozen(call, construct, parent, freeze),
                            call, construct, parent, freeze)
                    && frozenStandardLongOperators(
                            prelude, LESS, GREATER, LESS_EQUAL, GREATER_EQUAL);
        }

        /* Specialization time only: the FROZEN standard signed-64 operator proof. */
        static boolean frozenStandardLongOperators(
                ProtosPrelude prelude, String less, String greater, String lessEqual, String greaterEqual) {
            return ProtosNumericSelectionNode.frozenStandardLongOperators(
                    prelude, less, greater, lessEqual, greaterEqual);
        }

        /*
         * Arity equality is proven on its frozen chain with the factory;
         * every bound comparison has the start bound as its
         * receiver, so the selections of its own family are the ones the
         * source construction observes.
         */
        private static boolean standardComparisons(
                VirtualFrame frame,
                Object start,
                ProtosNumericSelectionNode less,
                ProtosNumericSelectionNode greater,
                ProtosNumericSelectionNode lessEqual,
                ProtosNumericSelectionNode greaterEqual) {
            return less.execute(frame, LESS, start)
                    && greater.execute(frame, GREATER, start)
                    && lessEqual.execute(frame, LESS_EQUAL, start)
                    && greaterEqual.execute(frame, GREATER_EQUAL, start);
        }

        static ProtosValueLookup.StructuralSelection selectRoot(
                ProtosObjectValue factory, String selector) {
            return factory == null
                    ? null
                    : ProtosValueLookup.selectStructural(ProtosObjectValue.rootObject(), selector);
        }

        static boolean allOwnersFrozen(
                ProtosValueLookup.StructuralSelection callSelection,
                ProtosValueLookup.StructuralSelection constructSelection,
                ProtosValueLookup.StructuralSelection parentSelection,
                ProtosValueLookup.StructuralSelection freezeSelection) {
            return callSelection != null
                    && constructSelection != null
                    && parentSelection != null
                    && freezeSelection != null
                    && callSelection.allOwnersFrozen()
                    && constructSelection.allOwnersFrozen()
                    && parentSelection.allOwnersFrozen()
                    && freezeSelection.allOwnersFrozen();
        }

        static boolean frozenStandard(
                boolean frozen,
                ProtosValueLookup.StructuralSelection callSelection,
                ProtosValueLookup.StructuralSelection constructSelection,
                ProtosValueLookup.StructuralSelection parentSelection,
                ProtosValueLookup.StructuralSelection freezeSelection) {
            return frozen && standardRoot(
                    callSelection, constructSelection, parentSelection, freezeSelection);
        }

        /* Whether the root Object currently selects the four standard behaviors. */
        static boolean standardRoot(
                ProtosValueLookup.StructuralSelection callSelection,
                ProtosValueLookup.StructuralSelection constructSelection,
                ProtosValueLookup.StructuralSelection parentSelection,
                ProtosValueLookup.StructuralSelection freezeSelection) {
            return standardRoot(
                    callSelection.read(), callSelection.home(),
                    constructSelection.read(), constructSelection.home(),
                    parentSelection.read(), parentSelection.home(),
                    freezeSelection.read(), freezeSelection.home());
        }

        /* The same classification of actual selected values at their actual owners. */
        static boolean standardRoot(
                Object call, ProtosObjectValue callHome,
                Object construct, ProtosObjectValue constructHome,
                Object parent, ProtosObjectValue parentHome,
                Object freeze, ProtosObjectValue freezeHome) {
            return ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(call, callHome)
                    && ProtosStandardObjectProtocol.isCanonicalStandardConstructSelection(
                            construct, constructHome)
                    && ProtosStandardObjectProtocol.isCanonicalStandardParentSelection(
                            parent, parentHome)
                    && ProtosStandardObjectProtocol.isCanonicalStandardFreezeSelection(
                            freeze, freezeHome);
        }

        /*
         * Specialization-time only: the factory when it is the exact Range or
         * InvertedRange binding of the Prelude and every FROZEN fact of the
         * canonical construction holds, or null. FROZEN objects can change
         * neither their slots nor their parents, so a proven fact holds for
         * as long as the identity is cached.
         */
        @TruffleBoundary
        static ProtosObjectValue canonicalFactoryOrNull(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null || !ProtosValueLookup.isOrdinaryObject(factory)) {
                return null;
            }
            try {
                Object range = prelude.bindings().readLocalSlot("Range").orElse(null);
                Object inverted = prelude.bindings().readLocalSlot("InvertedRange").orElse(null);
                if (factory != range && factory != inverted) {
                    return null;
                }
                if (!isCanonicalPrototype(range) || !isCanonicalPrototype(inverted)) {
                    return null;
                }
                ProtosValueLookup.StructuralSelection recognizes =
                        ProtosValueLookup.selectStructural(prelude.integerPrototype(), "recognizes");
                if (recognizes == null || !recognizes.allOwnersFrozen()) {
                    return null;
                }
                // The source compares args.size() with 2 using Number equality,
                // which is distinct from the arithmetic and ordering protocol.
                Object smallInteger = ProtosValueLookup.delegationParent(0L, prelude).orElse(null);
                ProtosValueLookup.StructuralSelection equality =
                        ProtosValueLookup.selectStructural(smallInteger, EQUAL);
                if (equality == null
                        || !equality.allOwnersFrozen()
                        || !ProtosStandardNumberEqualityProtocol.isCanonicalStandardEqualitySelection(
                                equality.read(), equality.home(), prelude)) {
                    return null;
                }
                for (String selector : new String[] {"size", "at"}) {
                    ProtosValueLookup.StructuralSelection indexed =
                            ProtosValueLookup.selectStructural(prelude.arrayPrototype(), selector);
                    if (indexed == null
                            || !indexed.allOwnersFrozen()
                            || !ProtosStandardArrayProtocol.isStandardIndexedBehavior(
                                    selector, indexed.read())) {
                        return null;
                    }
                }
                return factory;
            } catch (IllegalStateException
                    | UnsupportedOperationException
                    | java.util.NoSuchElementException unavailable) {
                return null;
            }
        }

        /*
         * A FROZEN ordinary prototype whose immediate parent is the root
         * Object, which owns its source-backed construct and init, and which
         * owns no call, parent or freeze, so those are selected from the root.
         */
        private static boolean isCanonicalPrototype(Object candidate) {
            if (!ProtosValueLookup.isOrdinaryObject(candidate)) {
                return false;
            }
            ProtosObjectValue prototype = (ProtosObjectValue) candidate;
            Shape shape = prototype.getShape();
            if (!prototype.usesObjectStorageForRuntime()
                    || !ProtosObjectValue.isFrozenShape(shape)
                    || !(prototype.parent().orElse(null) instanceof ProtosObjectValue parent)
                    || !parent.isRootObject()
                    || ProtosValueLookup.hasProperty(shape, "call")
                    || ProtosValueLookup.hasProperty(shape, "parent")
                    || ProtosValueLookup.hasProperty(shape, "freeze")) {
                return false;
            }
            return ownsSourceMethod(prototype, "construct") && ownsSourceMethod(prototype, "init");
        }

        private static boolean ownsSourceMethod(ProtosObjectValue prototype, String selector) {
            ProtosValueLookup.StructuralSelection selection =
                    ProtosValueLookup.selectStructural(prototype, selector);
            return selection != null
                    && selection.home() == prototype
                    && selection.allOwnersFrozen()
                    && selection.read() instanceof ProtosClosureValue closure
                    && closure.nativeBody().isEmpty();
        }

        /* The complete selection, observed without invoking anything. */
        @TruffleBoundary
        static boolean selectsStandard(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (canonicalFactoryOrNull(factory, prelude) == null) {
                return false;
            }
            ProtosObjectValue root = ProtosObjectValue.rootObject();
            ProtosValueLookup.StructuralSelection call = ProtosValueLookup.selectStructural(root, "call");
            ProtosValueLookup.StructuralSelection construct =
                    ProtosValueLookup.selectStructural(root, "construct");
            ProtosValueLookup.StructuralSelection parent =
                    ProtosValueLookup.selectStructural(root, "parent");
            ProtosValueLookup.StructuralSelection freeze =
                    ProtosValueLookup.selectStructural(root, "freeze");
            return call != null && construct != null && parent != null && freeze != null
                    && standardRoot(call, construct, parent, freeze);
        }

        @TruffleBoundary
        static ProtosObjectValue oppositeOrNull(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null) {
                return null;
            }
            Object range = prelude.bindings().readLocalSlot("Range").orElse(null);
            Object inverted = prelude.bindings().readLocalSlot("InvertedRange").orElse(null);
            if (factory == range && inverted instanceof ProtosObjectValue other) {
                return other;
            }
            if (factory == inverted && range instanceof ProtosObjectValue other) {
                return other;
            }
            return null;
        }

        @TruffleBoundary
        static boolean isRange(ProtosObjectValue factory, ProtosPrelude prelude) {
            return prelude != null
                    && factory == prelude.bindings().readLocalSlot("Range").orElse(null);
        }

        @TruffleBoundary
        static ProtosObjectValue exactPrototype(
                ProtosObjectValue factory, Object start, Object stop, ProtosPrelude prelude) {
            int order = ProtosNumericValueSupport.compareIntegers(start, stop);
            boolean keep = isRange(factory, prelude) ? order <= 0 : order >= 0;
            return keep ? factory : oppositeOrNull(factory, prelude);
        }
    }

    /*
     * BinarySubscript / SetItem / GetLen model.
     *
     * Each operation owns the complete selection of its at, atPut or size
     * over operands already evaluated once, in Protos order (receiver,
     * arguments). Its standard specializations execute only while the
     * behavior selected on the receiver is the standard Array/Bytes one,
     * proven by the shared StandardIndexedSelectionNode; the built-in Array
     * path specializes primitive long, double and boolean storage. Every
     * other case reaches the fallback, which signals the standard Error for
     * an operand outside the standard lanes (a non-Integer or large Integer
     * index) and otherwise invokes the selected behavior through the shared
     * call dispatcher. The fallback replaces no standard specialization, so a
     * site that alternates between standard and redefined selections keeps
     * its standard entries. Each operation stores its result in the constant
     * outcome local, typed for a primitive carrier, and answers whether that
     * result must be composed as a continuation: only a suspended selected
     * invocation answers true, and the enclosing bytecode composes it.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class BinarySubscript {
        static final String SELECTOR = "at";

        @Specialization(guards = "stringSelection.execute(frame, SELECTOR, string)", limit = "1")
        public static boolean doString(LocalAccessor outcome, ProtosStringValue string, long index,
                @Bind VirtualFrame frame,
                @Cached ProtosNumericSelectionNode stringSelection,
                @Cached TruffleString.CodePointLengthNode length,
                @Cached TruffleString.SubstringNode substring,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            int size = string.scalarCountForRuntime(length);
            if (Long.compareUnsigned(index, size) >= 0) {
                errorProfile.enter(inliningTarget);
                throw indexedError(frame);
            }
            outcome.setObject(bytecode, frame, string.scalarAtForRuntime((int) index, substring));
            return false;
        }

        @Specialization(guards = {"array.hasLongStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doLongStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(bytecode, frame, array.indexedLongAtNormalized(
                    existingArrayIndex(array, index, frame,
                            inliningTarget, errorProfile)));
            return false;
        }

        @Specialization(guards = {"array.hasDoubleStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doDoubleStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            outcome.setDouble(bytecode, frame, array.indexedDoubleAtNormalized(
                    existingArrayIndex(array, index, frame,
                            inliningTarget, errorProfile)));
            return false;
        }

        @Specialization(guards = {"array.hasBooleanStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doBooleanStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            outcome.setBoolean(bytecode, frame, array.indexedBooleanAtNormalized(
                    existingArrayIndex(array, index, frame,
                            inliningTarget, errorProfile)));
            return false;
        }

        /* Every storage representation, read as its exact guest value. */
        @Specialization(guards = "selection.execute(frame, SELECTOR, array)",
                replaces = {"doLongStorage", "doDoubleStorage", "doBooleanStorage"})
        public static boolean doArray(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            return StoreAndTestContinuation.storeResult(
                    outcome, array.indexedAtNormalized(
                    existingArrayIndex(array, index, frame,
                            inliningTarget, errorProfile)), frame, bytecode);
        }

        /*
         * Standard Bytes indexed read, mirroring the Bytes at protocol:
         * the long index is validated against the current size before
         * it is narrowed to a host index.
         */
        @Specialization(guards = "selection.execute(frame, SELECTOR, bytes)")
        public static boolean doBytes(
                LocalAccessor outcome,
                ProtosBytesValue bytes,
                long index,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(
                    bytecode,
                    frame,
                    bytes.indexedLongAt(
                            existingBytesIndex(
                                    bytes,
                                    index,
                                    frame,
                                    inliningTarget,
                                    errorProfile)));
            return false;
        }

        @Fallback
        @InliningCutoff
        public static boolean doSelected(
                LocalAccessor outcome,
                Object receiver,
                Object index,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Cached IndexedMethodSelectionNode methodSelection,
                @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Bind BytecodeNode bytecode) {
            return StoreAndTestContinuation.storeResult(
                    outcome, invokeSelectedIndexed(
                    frame, SELECTOR, receiver,
                    ProtosFrameArguments.dispatchedCall1(
                            null, ProtosFrameArguments.functionCallMarker(),
                            null, null, null,
                            ProtosNumericValueSupport.guestValue(index)),
                    root, methodSelection, call), frame, bytecode);
        }
    }

    /*
     * The standard atPut result is the inserted value; a redefined atPut
     * answers the result of its invocation. Indexed assignment discards this
     * result and answers its own RHS.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class SetItem {
        static final String SELECTOR = "atPut";

        /*
         * Standard Array indexed write, mirroring the Array atPut
         * protocol: FROZEN first, then the signed long index is validated
         * against the current size before it is narrowed to a host index,
         * so no host exception escapes as an implementation error.
         */
        @Specialization(guards = {"array.hasLongStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doLongStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                long value,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            array.indexedLongStoragePutNormalized(
                    writableArrayIndex(array, index, frame,
                            inliningTarget, errorProfile), value);
            outcome.setLong(bytecode, frame, value);
            return false;
        }

        @Specialization(guards = {"array.hasDoubleStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doDoubleStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                double value,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            array.indexedDoubleStoragePutNormalized(
                    writableArrayIndex(array, index, frame,
                            inliningTarget, errorProfile), value);
            outcome.setDouble(bytecode, frame, value);
            return false;
        }

        @Specialization(guards = {"array.hasBooleanStorageForRuntime()",
                "selection.execute(frame, SELECTOR, array)"})
        public static boolean doBooleanStorage(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                boolean value,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            array.indexedBooleanStoragePutNormalized(
                    writableArrayIndex(array, index, frame,
                            inliningTarget, errorProfile), value);
            outcome.setBoolean(bytecode, frame, value);
            return false;
        }

        /* Every storage; an incompatible value promotes primitive storage. */
        @Specialization(guards = "selection.execute(frame, SELECTOR, array)",
                replaces = {"doLongStorage", "doDoubleStorage", "doBooleanStorage"})
        public static boolean doArray(
                LocalAccessor outcome,
                ProtosArrayValue array,
                long index,
                Object value,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            array.indexedPutNormalized(
                    writableArrayIndex(array, index, frame,
                            inliningTarget, errorProfile),
                    ProtosNumericValueSupport.guestValue(value));
            return StoreAndTestContinuation.storeResult(
                    outcome, value, frame, bytecode);
        }

        /*
         * Standard Bytes indexed write, mirroring the Bytes atPut
         * protocol: FROZEN first, then index, then octet 0..255.
         */
        @Specialization(guards = "selection.execute(frame, SELECTOR, bytes)")
        public static boolean doBytes(
                LocalAccessor outcome,
                ProtosBytesValue bytes,
                long index,
                Object value,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind Node inliningTarget,
                @Shared("indexError") @Cached InlinedBranchProfile errorProfile,
                @Bind BytecodeNode bytecode) {
            if (bytes.isFrozen()) {
                errorProfile.enter(inliningTarget);
                throw indexedError(frame);
            }
            int hostIndex = existingBytesIndex(bytes, index, frame,
                    inliningTarget, errorProfile);
            Object octet = ProtosNumericValueSupport.guestValue(value);
            if (!ProtosNumericValueSupport.isUnsignedIntegerWithin(
                    octet, Byte.SIZE)) {
                errorProfile.enter(inliningTarget);
                throw indexedError(frame);
            }
            bytes.indexedPut(hostIndex, octet);
            return StoreAndTestContinuation.storeResult(
                    outcome, value, frame, bytecode);
        }

        @Fallback
        @InliningCutoff
        public static boolean doSelected(
                LocalAccessor outcome,
                Object receiver,
                Object index,
                Object value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Cached IndexedMethodSelectionNode methodSelection,
                @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Bind BytecodeNode bytecode) {
            return StoreAndTestContinuation.storeResult(
                    outcome, invokeSelectedIndexed(
                    frame, SELECTOR, receiver,
                    ProtosFrameArguments.dispatchedCall2(
                            null, ProtosFrameArguments.functionCallMarker(),
                            null, null, null,
                            ProtosNumericValueSupport.guestValue(index),
                            ProtosNumericValueSupport.guestValue(value)),
                    root, methodSelection, call), frame, bytecode);
        }
    }

    /*
     * Constant signed-64 Array construction, the single producer of its
     * site's value. The completed value is stored in the constant outcome
     * local and the operation answers whether it is a suspended invocation
     * that the lowering must compose; a terminal site keeps a suspended
     * selected factory in its terminal transport instead.
     *
     * The operation specializes on the evaluated factory. A factory whose
     * call and construct selections are FROZEN and standard (the canonical
     * root Object.call reaching the original Array construct of the cached
     * Prelude's Array prototype) is classified once, when its entry is
     * installed, and afterwards only its identity and the identity of the
     * compact invocation's own Closure, or of the admitted Prelude, are
     * compared. The standard construction is a fresh Array and always a
     * normal completion. Any other factory takes the complete selection:
     * the standard construction is still performed here, and every other
     * selected behavior is invoked here with the boxed constant elements as
     * its supplied arguments, in source order, its own result becoming the
     * outcome. The compiler-owned long[] constant is never mutated: the
     * Array constructor copies it once.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = long[].class, dimensions = 0)
    @ConstantOperand(type = boolean.class, name = "terminal")
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class MakeConstantLongArray {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCapturedStandard(
                long[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doStandard(
                long[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        /*
         * PLAT084-C shared form: the owner-free call/construct proof of the actual current
         * factory and Prelude, validated live; the fresh array's parent is the actual factory
         * and its storage is built exactly as in the identity entries.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "liveFactory(proof, factory, prelude)"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedStandard(
                long[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("factoryProof(factory, prelude)")
                        MakeArray.SharedFactoryProof proof) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static MakeArray.SharedFactoryProof factoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.sharedFactoryProof(factory, prelude, false);
        }

        @NonIdempotent
        static boolean liveFactory(
                MakeArray.SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.liveStandardFactory(proof, factory, prelude);
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static boolean doSelected(
                long[] values,
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosFunctionCallDispatchers.CallNode call) {
            if (MakeArray.selectsStandardFactory(factory, frame)) {
                outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
                return false;
            }
            Object[] supplied = new Object[values.length];
            for (int index = 0; index < values.length; index++) {
                supplied[index] = values[index];
            }
            return MakeArray.invokeFactory(
                    terminal, outcome, factory, supplied,
                    frame, root, bytecode, bytecodeIndex, call);
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        static boolean frozenStandardFactory(ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.frozenStandardFactory(factory, prelude);
        }
    }

    /*
     * Constant Float Array construction, with the producer contract and
     * factory specialization of MakeConstantLongArray. The double[]
     * constant is copied once per evaluation.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = double[].class, dimensions = 0)
    @ConstantOperand(type = boolean.class, name = "terminal")
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class MakeConstantDoubleArray {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCapturedStandard(
                double[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doStandard(
                double[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        /*
         * PLAT084-C shared form: the owner-free call/construct proof of the actual current
         * factory and Prelude, validated live; the fresh array's parent is the actual factory
         * and its storage is built exactly as in the identity entries.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "liveFactory(proof, factory, prelude)"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedStandard(
                double[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("factoryProof(factory, prelude)")
                        MakeArray.SharedFactoryProof proof) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static MakeArray.SharedFactoryProof factoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.sharedFactoryProof(factory, prelude, false);
        }

        @NonIdempotent
        static boolean liveFactory(
                MakeArray.SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.liveStandardFactory(proof, factory, prelude);
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static boolean doSelected(
                double[] values,
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosFunctionCallDispatchers.CallNode call) {
            if (MakeArray.selectsStandardFactory(factory, frame)) {
                outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
                return false;
            }
            Object[] supplied = new Object[values.length];
            for (int index = 0; index < values.length; index++) {
                supplied[index] = values[index];
            }
            return MakeArray.invokeFactory(
                    terminal, outcome, factory, supplied,
                    frame, root, bytecode, bytecodeIndex, call);
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        static boolean frozenStandardFactory(ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.frozenStandardFactory(factory, prelude);
        }
    }

    /*
     * Constant Boolean Array construction, with the producer contract and
     * factory specialization of MakeConstantLongArray. The boolean[]
     * constant is copied once per evaluation.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean[].class, dimensions = 0)
    @ConstantOperand(type = boolean.class, name = "terminal")
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class MakeConstantBooleanArray {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCapturedStandard(
                boolean[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doStandard(
                boolean[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(cachedFactory, values));
            return false;
        }

        /*
         * PLAT084-C shared form: the owner-free call/construct proof of the actual current
         * factory and Prelude, validated live; the fresh array's parent is the actual factory
         * and its storage is built exactly as in the identity entries.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "liveFactory(proof, factory, prelude)"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedStandard(
                boolean[] values,
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("factoryProof(factory, prelude)")
                        MakeArray.SharedFactoryProof proof) {
            outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static MakeArray.SharedFactoryProof factoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.sharedFactoryProof(factory, prelude, false);
        }

        @NonIdempotent
        static boolean liveFactory(
                MakeArray.SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.liveStandardFactory(proof, factory, prelude);
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static boolean doSelected(
                boolean[] values,
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosFunctionCallDispatchers.CallNode call) {
            if (MakeArray.selectsStandardFactory(factory, frame)) {
                outcome.setObject(bytecode, frame, new ProtosArrayValue(factory, values));
                return false;
            }
            Object[] supplied = new Object[values.length];
            for (int index = 0; index < values.length; index++) {
                supplied[index] = values[index];
            }
            return MakeArray.invokeFactory(
                    terminal, outcome, factory, supplied,
                    frame, root, bytecode, bytecodeIndex, call);
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        static boolean frozenStandardFactory(ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.frozenStandardFactory(factory, prelude);
        }
    }

    /*
     * Positional Array construction over the already evaluated argument
     * vector (CollectClosureCallArguments or SnapshotClosureCallArguments),
     * with the producer contract and factory specialization of
     * MakeConstantLongArray: the standard construction makes the factory
     * the delegation parent and the values its shallow elements,
     * materialized as guest values; any other selected behavior is invoked
     * with the same vector.
     *
     * It also owns the factory classification shared by the constant
     * constructions: a cached entry is installed only for a factory whose
     * call and construct selections are FROZEN and standard, which a FROZEN
     * chain keeps for good; a factory with a mutable chain, a Closure or any
     * other representation is selected completely on every execution, so a
     * reassignment that preserves the Shape is observed.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "terminal")
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class MakeArray {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doCapturedStandard(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                Object[] values,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            outcome.setObject(bytecode, frame, fromArray.execute(cachedFactory, values));
            return false;
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doStandard(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                Object[] values,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            outcome.setObject(bytecode, frame, fromArray.execute(cachedFactory, values));
            return false;
        }

        /*
         * PLAT084-C shared form: the owner-free call/construct proof of the actual current
         * factory and Prelude, validated live; the fresh array's parent is the actual factory
         * and its storage is built exactly as in the identity entries.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "liveFactory(proof, factory, prelude)"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedStandard(
                boolean terminal,
                LocalAccessor outcome,
                ProtosObjectValue factory,
                Object[] values,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("factoryProof(factory, prelude)")
                        MakeArray.SharedFactoryProof proof,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            outcome.setObject(bytecode, frame, fromArray.execute(factory, values));
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static MakeArray.SharedFactoryProof factoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.sharedFactoryProof(factory, prelude, false);
        }

        @NonIdempotent
        static boolean liveFactory(
                MakeArray.SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.liveStandardFactory(proof, factory, prelude);
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static boolean doSelected(
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                Object[] values,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            if (selectsStandardFactory(factory, frame)) {
                outcome.setObject(bytecode, frame, fromArray.execute(factory, values));
                return false;
            }
            return invokeFactory(
                    terminal, outcome, factory, values,
                    frame, root, bytecode, bytecodeIndex, call);
        }

        /*
         * The ordinary call of any other selected factory with the supplied
         * positional arguments, in the B5 packet of CallVarargsMethod, its
         * result stored in outcome and classified as every producer's.
         */
        static boolean invokeFactory(
                boolean terminal,
                LocalAccessor outcome,
                Object factory,
                Object[] supplied,
                VirtualFrame frame,
                ProtosBytecodeRootNode root,
                BytecodeNode bytecode,
                int bytecodeIndex,
                ProtosFunctionCallDispatchers.CallNode call) {
            Object result = call.execute(
                    frame, terminal, factory,
                    ProtosFrameArguments.dispatchedCallN(
                            null, ProtosFrameArguments.functionCallMarker(),
                            null, null, null, supplied),
                    null, root);
            return StoreAndTestContinuation.storeResult(
                    outcome,
                    result,
                    frame, bytecode);
        }

        /*
         * The compact invocation's own Closure, or null once it published its
         * activation; its Prelude is read from the Closure's final field.
         */
        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return ProtosNumericSelectionNode.capturedClosure(frame);
        }

        /* The caller's Prelude may differ between executions of one site. */
        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
        }

        /*
         * Exactly an ordinary object: a Closure takes the Closure branch of
         * Object.call, and other representations are never admitted here.
         */
        static boolean isOrdinaryFactory(Object factory) {
            return ProtosValueLookup.isOrdinaryObject(factory)
                    && ((ProtosObjectValue) factory).usesObjectStorageForRuntime();
        }

        /*
         * Specialization time only: whether the factory's call and construct
         * selections are owned by FROZEN chains and select the canonical
         * Object.call and the original standard construct of the Prelude's
         * Array prototype. A FROZEN chain can change neither its slots nor
         * its parents, so the classification holds for the cached identity.
         */
        @TruffleBoundary
        static boolean frozenStandardFactory(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null || !isOrdinaryFactory(factory)) {
                return false;
            }
            try {
                ProtosValueLookup.StructuralSelection call =
                        ProtosValueLookup.selectStructural(factory, "call");
                ProtosValueLookup.StructuralSelection construct =
                        ProtosValueLookup.selectStructural(factory, "construct");
                return call != null
                        && construct != null
                        && call.allOwnersFrozen()
                        && construct.allOwnersFrozen()
                        && ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                                call.read(), call.home())
                        && ProtosStandardArrayProtocol.isInstalledStandardConstruct(
                                construct.read(), construct.home())
                        && prelude.arrayPrototype() == construct.home();
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }

        /**
         * Owner-free facts of the standard factory proof: the call and construct selections
         * of the factory. The actual Prelude supplies the identity of the standard prototype.
         * It retains no factory, Prelude, prototype or owner.
         */
        static final class SharedFactoryProof {
            final ProtosValueLookup.StructuralSelection call;
            final ProtosValueLookup.StructuralSelection construct;
            final boolean map;

            SharedFactoryProof(
                    ProtosValueLookup.StructuralSelection call,
                    ProtosValueLookup.StructuralSelection construct,
                    boolean map) {
                this.call = call;
                this.construct = construct;
                this.map = map;
            }
        }

        /*
         * Installation only: the owner-free facts when the existing frozen standard factory proof
         * holds for this factory and Prelude (FROZEN chains, so a live Shape match proves frozen
         * live owners); null otherwise.
         */
        @TruffleBoundary
        static SharedFactoryProof sharedFactoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude, boolean map) {
            boolean standard = map
                    ? MakeMap.frozenStandardFactory(factory, prelude)
                    : frozenStandardFactory(factory, prelude);
            if (!standard) {
                return null;
            }
            ProtosValueLookup.StructuralSelection call =
                    ProtosValueLookup.selectStructural(factory, "call");
            ProtosValueLookup.StructuralSelection construct =
                    ProtosValueLookup.selectStructural(factory, "construct");
            if (call == null || construct == null) {
                return null;
            }
            return new SharedFactoryProof(
                    call.withoutOwners(), construct.withoutOwners(), map);
        }

        /*
         * The standard factory proof on the actual live factory and Prelude: canonical
         * Object.call, the installed standard construct, homed at the current Prelude's
         * standard prototype.
         */
        @NonIdempotent
        static boolean liveStandardFactory(
                SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null || !ProtosValueLookup.isOrdinaryObject(factory)) {
                return false;
            }
            ProtosObjectValue callHome = proof.call.liveHomeOrNull(factory);
            if (callHome == null
                    || !ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                            proof.call.readFrom(callHome), callHome)) {
                return false;
            }
            ProtosObjectValue constructHome = proof.construct.liveHomeOrNull(factory);
            if (constructHome == null
                    || !(proof.map
                            ? prelude.isMapPrototypeForRuntime(constructHome)
                            : prelude.isArrayPrototypeForRuntime(constructHome))) {
                return false;
            }
            Object construct = proof.construct.readFrom(constructHome);
            return proof.map
                    ? ProtosStandardMapProtocol.isStandardConstructBehavior(construct)
                    : ProtosStandardArrayProtocol.isInstalledStandardConstruct(
                            construct, constructHome);
        }

        /* The complete selection of any other factory. */
        static boolean selectsStandardFactory(Object factory, VirtualFrame frame) {
            return isOrdinaryFactory(factory)
                    && selectsStandard(
                            (ProtosObjectValue) factory, admittedPrelude(frame));
        }

        /*
         * The complete selections, observed without invoking anything. A
         * missing or unsupported selection is not standard: the selected
         * factory is then invoked and produces its own outcome.
         */
        @TruffleBoundary
        static boolean selectsStandard(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null) {
                return false;
            }
            try {
                ProtosSlotLookupResult call =
                        ProtosValueLookup.lookup(factory, "call", prelude).orElse(null);
                if (call == null
                        || !ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                                call.value(), call.home())) {
                    return false;
                }
                ProtosSlotLookupResult construct =
                        ProtosValueLookup.lookup(factory, "construct", prelude).orElse(null);
                return construct != null
                        && ProtosStandardArrayProtocol.isCanonicalStandardConstructSelection(
                                construct.value(), construct.home(), prelude);
            } catch (IllegalStateException
                    | UnsupportedOperationException
                    | java.util.NoSuchElementException unavailable) {
                return false;
            }
        }
    }


    /*
     * Reads the length of a standard Array or Bytes directly while the
     * standard size is the selected behavior; any other receiver or
     * selection invokes the selected size.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class GetLen {
        static final String SELECTOR = "size";

        @Specialization(guards = "stringSelection.execute(frame, SELECTOR, string)", limit = "1")
        public static boolean doString(LocalAccessor outcome, ProtosStringValue string,
                @Bind VirtualFrame frame,
                @Shared("stringSelection") @Cached ProtosNumericSelectionNode stringSelection,
                @Cached TruffleString.CodePointLengthNode length,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(bytecode, frame, string.scalarCountForRuntime(length));
            return false;
        }

        @Specialization(
                guards = "!stringSelection.execute(frame, SELECTOR, string)",
                limit = "1")
        @InliningCutoff
        public static boolean doNonStandardString(
                LocalAccessor outcome,
                ProtosStringValue string,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Shared("stringSelection") @Cached ProtosNumericSelectionNode stringSelection,
                @Shared("selectedMethod") @Cached IndexedMethodSelectionNode methodSelection,
                @Shared("selectedCall") @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Bind BytecodeNode bytecode) {
            return doSelected(outcome, string, frame, root, methodSelection, call, bytecode);
        }

        @Specialization(guards = "selection.execute(frame, SELECTOR, array)")
        public static boolean doArray(
                LocalAccessor outcome,
                ProtosArrayValue array,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(bytecode, frame, array.indexedSize());
            return false;
        }

        /* Direct standard Bytes length, as primitive long. */
        @Specialization(guards = "selection.execute(frame, SELECTOR, bytes)")
        public static boolean doBytes(
                LocalAccessor outcome,
                ProtosBytesValue bytes,
                @Bind VirtualFrame frame,
                @Shared("selection") @Cached StandardIndexedSelectionNode selection,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(bytecode, frame, bytes.indexedSize());
            return false;
        }

        @Fallback
        @InliningCutoff
        public static boolean doSelected(
                LocalAccessor outcome,
                Object receiver,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Shared("selectedMethod") @Cached IndexedMethodSelectionNode methodSelection,
                @Shared("selectedCall") @Cached ProtosFunctionCallDispatchers.CallNode call,
                @Bind BytecodeNode bytecode) {
            return StoreAndTestContinuation.storeResult(
                    outcome, invokeSelectedIndexed(
                    frame, SELECTOR, receiver,
                    ProtosFrameArguments.dispatchedCall0(
                            null, ProtosFrameArguments.functionCallMarker(),
                            null, null, null),
                    root, methodSelection, call), frame, bytecode);
        }
    }

    /*
     * Reads a temporary local at its last use and clears it in the same
     * operation, so the value does not stay live in the frame.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class)
    public static final class LoadAndClearTempLocal {
        @Specialization
        public static Object doObject(
                LocalAccessor accessor,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            Object value = accessor.getObject(bytecode, frame);
            accessor.clear(bytecode, frame);
            return value;
        }
    }

    // ---- Lexical lookup and frame-backed bindings ----------------------------------

    /**
     * I113 / a name-keyed lexical access, selected by the
     * builder-fixed {@link ProtosNamedLexicalAccess}: read selection, or
     * write-target selection (which stays separate from its assignment).
     * Both are performed by the single {@link ProtosLexicalSelectionNode}.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = ProtosNamedLexicalAccess.class, name = "access")
    @ConstantOperand(type = String.class, name = "name")
    public static final class AccessNamedLexicalCurrent {
        @Specialization
        public static Object compact(
                ProtosNamedLexicalAccess access,
                String name,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex,
                @Cached ProtosLexicalSelectionNode selection) {
            Object[] arguments = frame.getArguments();
            LexicalFrameLayout layout = root.lexicalFrameLayoutOrNull();
            if (!access.write() && layout != null && layout.indexOf(name) < 0) {
                // A read outside the physical layout needs only the existing
                // lexical authority, not publication of unrelated frame locals.
                // One selection serves a compact and a published invocation.
                Object selected = selection.execute(arguments, name, false, layout);
                return selected != null
                        ? selected
                        : ProtosLexicalSelectionNode.readOrThrow(
                                lexicalActivation(frame, root), name);
            }
            if (ProtosFrameArguments.isUnmaterializedCompactCall(arguments)) {
                Object selected = selection.execute(
                        arguments, name, access.write(), layout);
                if (selected != null) {
                    return selected;
                }
            }
            ProtosActivation activation = lexicalActivation(frame, root);
            root.ensureLexicalFrameView(frame, bytecode, bytecodeIndex, activation);
            return selection.execute(activation, name, access.write());
        }
    }

    /**
     * A bare read in an object body of a member that may still be ABSENT: the
     * member of the object under construction while it is PRESENT, else the
     * enclosing lexical binding, whose value is the second operand.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = String.class, name = "name")
    public static final class LoadMemberOrEnclosing {
        @Specialization
        public static Object perform(
                String name,
                ProtosActivation construction,
                Object enclosing,
                @Cached DynamicObject.GetNode getNode) {
            ProtosObjectValue object = construction.context();
            Object member = object.usesObjectStorageForRuntime()
                    ? getNode.execute(object, name, null)
                    : independentMemberOrNull(object, name);
            return member == null ? enclosing : ProtosNumericValueSupport.guestValue(member);
        }

        @TruffleBoundary
        private static Object independentMemberOrNull(ProtosObjectValue object, String name) {
            return object.readLocalSlot(name).orElse(null);
        }
    }

    /**
     * A bare read in an object body whose nearest enclosing lexical binding
     * is a module binding or a binding outside the module: the member of the
     * object under construction while it is PRESENT, else the binding of the
     * actual module context at the physical {@code lexicalDepth} of the
     * running root, else that of the scopes outside the module, such as the
     * Prelude. When all are ABSENT, live lexical selection from the
     * construction activation completes the lookup.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    @ConstantOperand(type = int.class, name = "lexicalDepth")
    public static final class LoadMemberOrGlobal {
        @Specialization
        public static Object perform(
                String name,
                int lexicalDepth,
                ProtosActivation construction,
                @Bind VirtualFrame frame,
                @Cached DynamicObject.GetNode getMemberNode,
                @Cached DynamicObject.GetNode getGlobalNode,
                @Cached DynamicObject.GetNode getOuterNode) {
            ProtosObjectValue object = construction.context();
            Object member = object.usesObjectStorageForRuntime()
                    ? getMemberNode.execute(object, name, null)
                    : LoadMemberOrEnclosing.independentMemberOrNull(object, name);
            if (member != null) {
                return ProtosNumericValueSupport.guestValue(member);
            }
            Object global = ProtosExperimentalReadGlobalNode.readStorageOrOuterOrNull(
                    frame.getArguments(), name, lexicalDepth, getGlobalNode, getOuterNode);
            return global != null
                    ? global
                    : ProtosLexicalSelectionNode.readOrThrow(construction, name);
        }
    }

    /** Lexical selection from an explicitly evaluated activation. */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = ProtosNamedLexicalAccess.class, name = "access")
    @ConstantOperand(type = String.class, name = "name")
    public static final class AccessNamedLexical {
        @Specialization
        public static Object perform(
                ProtosNamedLexicalAccess access,
                String name,
                ProtosActivation activation,
                @Cached ProtosLexicalSelectionNode selection) {
            return selection.execute(activation, name, access.write());
        }
    }

    /**
     * the assignment of a statically classified module (ROOT) NAME
     * binding through the destination {@code SelectWriteGlobal} selected
     * before the right-hand side ran. The value is stored through the
     * module context's authoritative assignment and is the operation's
     * result. A destination made unwritable meanwhile (a frozen context or a
     * removed binding) signals the assignment Error, exactly as the generic
     * NAME assignment does; no other owner is searched.
     *
     * <p>when the module binding was not the selected binding,
     * the destination is the one live lexical selection chose before the
     * right-hand side; it is assigned without selecting again.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class WriteGlobal {
        @Specialization
        public static Object perform(
                ProtosModuleBindingLocation destination,
                Object value,
                @Bind VirtualFrame frame) {
            assignGlobal(frame.getArguments(), destination, value);
            return value;
        }

        @Specialization
        public static Object selected(
                ResolvedLexicalWriteTarget destination,
                Object value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            return ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                    lexicalActivation(frame, root), destination, destination.nameForRuntime(), value);
        }

        @TruffleBoundary
        private static void assignGlobal(
                Object[] arguments, ProtosModuleBindingLocation destination, Object value) {
            try {
                destination.assign(value);
            } catch (IllegalStateException invalidMutation) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(ProtosFrameArguments.activation(arguments)));
            }
        }
    }

    /*
     * PERF030-I / multiple creation of LOCAL/CELL bindings. The lowerer
     * splits it into one prefix observation, which observes the complete
     * fixed source prefix before any binding is created, followed by one
     * store per name, in source order, into that binding's own storage.
     */

    /** The observed prefix of a multiple creation. */
    @Operation(storeBytecodeIndex = true)
    public static final class ObserveMultipleCreatePrefix {
        @Specialization
        public static Object[] perform(
                int required,
                Object source,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            java.util.List<Object> observed =
                    ProtosFrameLocalBindings.multipleCreatePrefixOrNull(required, source);
            if (observed == null) {
                throw lexicalMutationError(lexicalActivation(frame, root));
            }
            return observed.toArray();
        }
    }

    /** Element {@code index} of an observed multiple-creation prefix. */
    @Operation
    public static final class ObservedMultipleCreateValue {
        @Specialization
        public static Object perform(Object[] observed, int index) {
            return observed[index];
        }
    }

    // ---- Slot creation/assignment, members, identity, intrinsics -------------------

    /**
     * StoreGlobal-style fused operation for a discarded, module-owned
     * lexical creation. Its single value operand is evaluated before
     * creation, just as in CreateCurrentLocalSlot.
     *
     * No activation is published on the fast emission path merely to
     * pass it as a separate bytecode operand. Runtime creation uses
     * exactly the existing authority, presence and mutability checks.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    public static final class CreateDiscardedModuleBinding {
        @Specialization
        public static void perform(
                String name,
                Object value,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            Object[] arguments = frame.getArguments();
            if (!ProtosFrameArguments.hasPublishedActivation(arguments)) {
                root.requestCallerNeed(NEEDS_EXACT_ACTIVATION);
            }
            ProtosActivation activation =
                    ProtosFrameArguments.activation(frame);
            CreateCurrentLocalSlot.createGeneral(activation, name, value);
        }
    }

    @Operation
    @ConstantOperand(type = String.class, name = "name")
    public static final class CreateCurrentLocalSlot {
        /*
         * The name is canonicalized when the bytecode is built, so the
         * cached property nodes see the same key at every execution. Each
         * binding storage state has its own specialization, so a site
         * compiles only the states it has observed.
         */
        @Specialization(guards = "activation.hasDeferredFrameLexicalAuthorityForRuntime()")
        public static Object deferredFrameAuthority(
                String name,
                ProtosActivation activation,
                Object value) {
            try {
                activation.createDeferredFrameLocalSlotForRuntime(name, value);
            } catch (IllegalStateException invalidMutation) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(activation));
            }
            return value;
        }

        @Specialization(guards = {
            "context != null",
            "context.hasOwnLexicalBindingStorageForRuntime()"
        })
        public static Object ownStorage(
                String name,
                ProtosActivation activation,
                Object value,
                @Bind("activation.materializedContextForRuntime()") ProtosObjectValue context,
                @Cached @Shared DynamicObject.PutNode putNode) {
            try {
                context.createOwnStorageLocalSlotCanonical(name, value, putNode);
            } catch (IllegalStateException invalidMutation) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(activation));
            }
            return value;
        }

        @Specialization(guards = {
            "context != null",
            "context.hasNoLexicalBindingsForRuntime()"
        })
        public static Object firstSlot(
                String name,
                ProtosActivation activation,
                Object value,
                @Bind("activation.materializedContextForRuntime()") ProtosObjectValue context,
                @Cached @Shared DynamicObject.PutNode putNode) {
            try {
                context.createFirstLocalSlotCanonical(name, value, putNode);
            } catch (IllegalStateException invalidMutation) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(activation));
            }
            return value;
        }

        /**
         * Context materialization and every other binding authority: the
         * general creation, outside compiled code.
         */
        @Specialization
        public static Object general(String name, ProtosActivation activation, Object value) {
            return createGeneralBoundary(activation, name, value);
        }

        @TruffleBoundary(transferToInterpreterOnException = false)
        private static Object createGeneralBoundary(
                ProtosActivation activation, String name, Object value) {
            return createGeneral(activation, name, value);
        }

        /** The general creation, for callers outside this operation. */
        static Object createGeneral(ProtosActivation activation, String name, Object value) {
            try {
                activation.createCurrentLocalSlotForRuntime(name, value);
            } catch (IllegalStateException invalidMutation) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(activation));
            }
            return value;
        }
    }

    /**
     * The multiple creation counterpart of {@link CreateCurrentLocalSlot}:
     * the names are fixed when the bytecode is built.
     */
    @Operation
    @ConstantOperand(type = String[].class, name = "names", dimensions = 0)
    public static final class CreateCurrentLocalSlots {
        /**
         * I113 (former MultipleCreateLocalSlots): the generic multiple creation.
         * The complete required prefix is observed first, then each binding is
         * created in source order; the first invalid creation signals its Error.
         */
        @Specialization
        public static Object multiple(String[] names, ProtosActivation activation, Object source) {
            int required = names.length;
            List<Object> observed =
                    ProtosFrameLocalBindings.observeMultipleCreatePrefix(activation, required, source);

            for (int index = 0; index < required; index++) {
                try {
                    activation.createCurrentLocalSlotForRuntime(
                            names[index],
                            observed.get(index));
                } catch (IllegalStateException invalidMutation) {
                    /*
                     * Deliberately no rollback: D143 applies ordinary ':'
                     * creation semantics left-to-right after extraction.
                     */
                    throw new ProtosSignalException(
                            ProtosCoreErrors.newError(activation));
                }
            }

            return source;
        }
    }

    /**
     * I113: a local slot mutation selected by the builder-fixed
     * {@link ProtosSlotMutation}: assignment through a resolved
     * lexical write target only. Explicit object attributes use
     * SetAttribute and CreateAttribute instead.
     */
    @Operation
    @ConstantOperand(type = ProtosSlotMutation.class, name = "mutation")
    public static final class MutateLocalSlot {
        /** {@link ProtosSlotMutation#ASSIGN_RESOLVED}. */
        @Specialization
        public static Object resolvedTarget(
                ProtosSlotMutation mutation,
                ProtosActivation activation,
                ResolvedLexicalWriteTarget destination,
                String name,
                Object value) {
            return ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                    activation, destination, name, value);
        }
    }

    /**
     * Physical assignment to an existing local slot. The shape guard proves
     * both property presence and mutation admission. Expression-result and
     * evaluation-order preservation belong to the lowerer.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    public static final class SetAttribute {
        @ForceQuickening
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "!isRootCallAssignment(name, receiver)",
                    "cachedShape.check(receiver)",
                    "propertyPresent",
                    "isWritableShape(cachedShape)"
                },
                limit = "3")
        public static void direct(
                String name,
                Object value,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape cachedShape,
                @Cached("hasProperty(cachedShape, name)") boolean propertyPresent,
                @Cached DynamicObject.PutNode putNode) {
            putNode.execute(receiver, name, value);
        }

        @Specialization(replaces = "direct")
        public static void generic(
                String name,
                Object value,
                Object receiver,
                @Bind VirtualFrame frame) {
            if (receiver instanceof ProtosObjectValue object
                    && !ProtosNumericValueSupport.isCurrentNumber(receiver)) {
                try {
                    object.assignLocalSlot(
                            name, ProtosNumericValueSupport.guestValue(value));
                    return;
                } catch (IllegalStateException invalidMutation) {
                    // Resolve the activation only on the error path.
                }
            }
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(
                            ProtosFrameArguments.activation(
                                    frame.getArguments())));
        }

        static boolean isOrdinaryObject(Object receiver) {
            return ProtosValueLookup.isOrdinaryObject(receiver);
        }

        static boolean hasProperty(Shape shape, String name) {
            return ProtosValueLookup.hasProperty(shape, name);
        }

        @Idempotent
        static boolean isWritableShape(Shape shape) {
            return !ProtosObjectValue.isFrozenShape(shape);
        }

        /**
         * Whether the assignment targets the root {@code call} slot, whose
         * mutation must go through the lexical binding authority so the
         * canonical call selection is invalidated.
         */
        public static boolean isRootCallAssignment(String name, ProtosObjectValue receiver) {
            return receiver.isRootObject() && "call".equals(name);
        }
    }

    /**
     * explicit creation of a local attribute on a receiver.
     *
     * The creation is not an assignment: duplicate local slots must fail.
     * The slot is established through the authoritative creation path, as a
     * property of the receiver itself.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    public static final class CreateAttribute {
        @Specialization
        public static void perform(
                String name,
                Object value,
                Object receiver,
                @Bind VirtualFrame frame) {
            if (receiver instanceof ProtosObjectValue object
                    && !ProtosNumericValueSupport.isCurrentNumber(receiver)) {
                try {
                    object.createLocalSlot(
                            name, ProtosNumericValueSupport.guestValue(value));
                    return;
                } catch (IllegalStateException invalidMutation) {
                    // Resolve the activation only on the error path.
                }
            }
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(
                            ProtosFrameArguments.activation(
                                    frame.getArguments())));
        }
    }

    /**
     * Consumes an evaluated expression whose value is not the Sequence
     * result. The child still executes, including errors and effects.
     */
    @Operation
    public static final class DiscardValue {
        @Specialization
        public static void perform(Object ignored) {
        }
    }

    /**
     * Attribute read, with a signed-64 {@code long} specialization.
     *
     * The cached specializations read the receiver's own property through a
     * {@link PropertyGetter} of the cached {@code Shape}, shared by every exact
     * ordinary object with that {@code Shape}. The value always comes from
     * the current physical location; a Closure is extracted freshly.
     * Inherited members of exact ordinary receivers use the shared
     * structural selection of {@link ReadMember}; other representations and
     * absent members use {@link #doGeneric}.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = String.class, name = "name")
    public static final class GetAttribute {
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "cachedShape.check(receiver)",
                    "getter != null",
                    "getter.accepts(receiver)"
                },
                rewriteOn = UnexpectedResultException.class,
                limit = "3")
        public static long doLong(
                String name,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape cachedShape,
                @Cached("propertyGetter(cachedShape, name)") PropertyGetter getter,
                @Bind Node inliningTarget,
                @Cached InlinedBranchProfile closureProfile)
                throws UnexpectedResultException {
            return getter.getLong(receiver);
        }

        @ForceQuickening
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "cachedShape.check(receiver)",
                    "getter != null",
                    "getter.accepts(receiver)"
                },
                replaces = "doLong",
                limit = "3")
        public static Object doObjectCached(
                String name,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape cachedShape,
                @Cached("propertyGetter(cachedShape, name)") PropertyGetter getter,
                @Bind Node inliningTarget,
                @Cached InlinedBranchProfile closureProfile) {
            Object value = getter.get(receiver);
            if (value instanceof ProtosClosureValue closure) {
                closureProfile.enter(inliningTarget);
                return closure.bindMethod(receiver, receiver);
            }
            return value;
        }

        /*
         * Inherited member of an exact ordinary receiver, through the same
         * shared structural selection as ReadMember: the receiver's Shape
         * proves it owns no such slot, the selection guards every Shape
         * along the delegation chain, and the real owner's current value is
         * read on every execution.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isOrdinaryObject(receiver)",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "selection.isValid()"
                },
                limit = "3")
        public static Object doInherited(
                String name,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, name)")
                        ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.extractMember(
                    receiver, selection.home(), selection.read());
        }

        /*
         * PLAT084-C shared form: only the observed Shapes and property access are cached; the
         * actual chain from the receiver's parent is validated and its actual owner is read.
         */
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "receiverShape.check(receiver)",
                    "shared != null",
                    "home != null"
                },
                limit = "3")
        public static Object doInheritedShared(
                String name,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, name))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("liveInheritedHomeOrNull(shared, receiver)")
                        ProtosObjectValue home) {
            return ProtosValueLookup.extractMember(receiver, home, shared.readFrom(home));
        }

        /*
         * Execution context whose bindings live in independent storage, such
         * as an imported module: its own binding is read from the current
         * storage through a cached property node; an absent binding takes the
         * general lookup through the delegation chain.
         */
        @Specialization(guards = "storage != null")
        public static Object doContextBinding(
                String name,
                ProtosExecutionContextValue receiver,
                @Bind("receiver.independentLexicalStorageForRuntime()") DynamicObject storage,
                @Bind Node inliningTarget,
                @Cached DynamicObject.GetNode getNode,
                @Cached InlinedConditionProfile absent,
                @Bind VirtualFrame frame) {
            Object value = getNode.execute(storage, name, null);
            if (absent.profile(inliningTarget, value == null)) {
                return doGeneric(name, receiver, frame);
            }
            return ProtosValueLookup.extractMember(receiver, receiver, value);
        }

        @Specialization(replaces = {
            "doLong", "doObjectCached", "doInherited", "doInheritedShared", "doContextBinding"
        })
        @StoreBytecodeIndex
        @InliningCutoff
        public static Object doGeneric(
                String name,
                Object receiver,
                @Bind VirtualFrame frame) {
            Object[] arguments = frame.getArguments();
            Object value = ReadMember.readMemberOrNull(
                    receiver,
                    name,
                    ProtosFrameArguments.preludeOrNull(arguments));
            if (value != null) {
                return value;
            }
            return ReadMember.performForActivation(
                    ProtosFrameArguments.activation(arguments),
                    receiver,
                    name);
        }

        static boolean isOrdinaryObject(Object receiver) {
            return ProtosValueLookup.isOrdinaryObject(receiver);
        }

        static PropertyGetter propertyGetter(Shape shape, String name) {
            return ProtosValueLookup.propertyGetterWithFinalAssumption(shape, name);
        }

        static ProtosValueLookup.StructuralSelection selectInherited(
                Object receiver, String name) {
            return ReadMember.selectInherited(receiver, name);
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return ReadMember.liveInheritedHomeOrNull(shared, receiver);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }
    }

    /**
     * Ordinary member read. Local reads of an exact ordinary receiver use its
     * cached {@code Shape} and a {@link PropertyGetter} of the receiver's own
     * property; inherited reads share a structural selection of the delegation
     * chain among receivers with the same {@code Shape} and direct parent and
     * read the real owner's current property. No value is cached: the current
     * value is read through the {@code PropertyGetter} and, when it is a
     * Closure, extracted freshly with its receiver and real owner.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "name")
    public static final class ReadMember {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isOrdinaryObject(receiver)",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "selection.isValid()"
                },
                limit = "3")
        public static Object guardedSharedInherited(
                String name,
                ProtosActivation activation,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, name)")
                        ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.extractMember(
                    receiver, selection.home(), selection.read());
        }

        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "cachedShape.check(receiver)",
                    "getter != null",
                    "getter.accepts(receiver)"
                },
                limit = "3")
        public static Object guardedExactReceiver(
                String name,
                ProtosActivation activation,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape cachedShape,
                @Cached("propertyGetter(cachedShape, name)") PropertyGetter getter) {
            return ProtosValueLookup.extractMember(
                    receiver, receiver, getter.get(receiver));
        }

        /*
         * PLAT084-C: the inherited selection of executable roots shared by compatible Contexts.
         * Only the observed Shapes and property access are cached; the actual chain from the
         * receiver's parent is validated and its actual owner is read and becomes the home.
         */
        @Specialization(
                guards = {
                    "isOrdinaryObject(receiver)",
                    "receiverShape.check(receiver)",
                    "shared != null",
                    "home != null"
                },
                limit = "3")
        public static Object guardedLiveInherited(
                String name,
                ProtosActivation activation,
                ProtosObjectValue receiver,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, name))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("liveInheritedHomeOrNull(shared, receiver)") ProtosObjectValue home) {
            return ProtosValueLookup.extractMember(receiver, home, shared.readFrom(home));
        }

        @Specialization(
                replaces = {
                    "guardedSharedInherited", "guardedExactReceiver", "guardedLiveInherited"
                })
        public static Object perform(
                String name,
                ProtosActivation activation,
                Object receiver) {
            return ReadMember.performForActivation(
                    activation,
                    receiver,
                    name);
        }

        static boolean isOrdinaryObject(Object receiver) {
            return ProtosValueLookup.isOrdinaryObject(receiver);
        }

        static PropertyGetter propertyGetter(Shape shape, String name) {
            return ProtosValueLookup.propertyGetterWithFinalAssumption(shape, name);
        }

        static ProtosValueLookup.StructuralSelection selectInherited(
                Object receiver, String name) {
            return ProtosValueLookup.selectInheritedStructural(receiver, name);
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return selection == null ? null : selection.withoutOwners();
        }

        /* The actual live owner of a shared inherited selection, or null on a mismatch. */
        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return shared == null ? null : shared.liveInheritedHomeOrNull(receiver);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        public static Object performForActivation(
                ProtosActivation activation,
                Object receiver,
                String name) {
            ProtosPrelude prelude = activation.preludeOrNullForRuntime();
            try {
                Object result = ProtosValueLookup.readMember(
                        receiver, name, prelude).orElse(null);
                if (result == null) {
                    throw new ProtosSignalException(
                            ProtosCoreErrors.newSlotNotFound(activation));
                }
                return result;
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }
        }

        /**
         * The successful generic read of {@link #perform} through {@code
         * prelude}, or {@code null} when it would raise the absent-member or
         * unsupported-representation Error.
         */
        static Object readMemberOrNull(Object receiver, String name, ProtosPrelude prelude) {
            try {
                return ProtosValueLookup.readMember(receiver, name, prelude).orElse(null);
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                return null;
            }
        }
    }

    /** Guest identity ({@code ===}), or its negation when {@code negated}. */
    @Operation
    @ConstantOperand(type = boolean.class, name = "negated")
    public static final class Identity {
        @Specialization
        public static Object strings(boolean negated, ProtosStringValue left, ProtosStringValue right,
                @Cached TruffleString.EqualNode equal) {
            return equal.execute(left.textForRuntime(), right.textForRuntime(), ProtosStringValue.UTF_32) != negated
                    ? Boolean.TRUE : Boolean.FALSE;
        }

        @Specialization
        public static Object perform(boolean negated, Object left, Object right) {
            return ProtosIdentity.identical(left, right) != negated
                    ? Boolean.TRUE
                    : Boolean.FALSE;
        }
    }

    @Operation
    public static final class ComplementEqualityResult {
        @Specialization
        public static Object perform(ProtosActivation activation, Object equalityResult) {
            Object validated =
                    ProtosStandardBooleanProtocol.requireBooleanResult(
                            equalityResult,
                            activation);
            return validated == Boolean.TRUE
                    ? Boolean.FALSE
                    : Boolean.TRUE;
        }
    }

    /** Reads the invocation receiver directly from its ordinary call header. */
    @Operation(storeBytecodeIndex = false)
    public static final class LoadCurrentReceiver {
        @Specialization
        public static Object perform(@Bind VirtualFrame frame) {
            return ProtosFrameArguments.currentReceiver(frame.getArguments());
        }
    }

    @Operation
    public static final class LoadIntrinsic {
        @Specialization
        public static Object perform(ProtosActivation activation, CanonicalIntrinsic.Kind kind) {
            return switch (kind) {
                case THIS -> activation.receiver();
                case CONTEXT -> activation.context();
            };
        }
    }

    /**
     * Whether a return written in this root leaves the running invocation itself: the invocation
     * owns its return home, and that home is active and belongs to the executing Task. The return
     * then completes the root as an ordinary one. Ownership depends on how the Closure was
     * invoked, so it is read from the invocation header. Every other return, including an invalid
     * one, is raised by {@link RaiseNonLocalReturn}.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class ReturnsFromCurrentInvocation {
        @Specialization
        public static boolean perform(@Bind VirtualFrame frame) {
            Object[] arguments = frame.getArguments();
            ProtosReturnHome owned = ProtosFrameArguments.ownedReturnHomeOrNull(arguments);
            return owned != null
                    && owned.isActive()
                    && owned.ownerTaskForRuntime()
                            == ProtosFrameArguments.admittedCompactTask(arguments);
        }
    }

    /**
     * Raises a non-local return (PLAT070). An inactive or missing home signals InvalidReturn. An
     * active home is reachable only from the Task that owns it (CALLABLES.md section 14, D177):
     * the owner registered on the home when its invocation was established is compared by
     * identity with the executing Task ({@code null} on both sides for Task-free execution). A
     * mismatch signals the ordinary guest InvalidReturn here, at the {@code ^}; a match throws
     * the original {@link ProtosNonLocalReturnException}, which unwinds directly through
     * generated frames. A valid return performs no stack inspection and attaches nothing.
     *
     * <p>The invocation operand is the exact activation when the lowering
     * holds one (a published invocation, or a declared-callback region's
     * carrier), otherwise this invocation's own compact header. The home,
     * the owning Task, the executing Task and the Prelude are read from
     * either form without materializing the invocation or registering a
     * caller need.
     */
    @Operation
    public static final class RaiseNonLocalReturn {
        @Specialization
        public static Object perform(Object invocation, Object value) {
            ProtosReturnHome target;
            ProtosTask task;
            ProtosPrelude prelude;
            if (invocation instanceof ProtosActivation activation) {
                target = activation.returnHome().orElse(null);
                task = activation.taskForRuntime();
                prelude = activation.preludeOrNullForRuntime();
            } else {
                Object[] arguments = (Object[]) invocation;
                /*
                 * (TruffleSqueak): a finished, unreachable or unobservable
                 * destination is an InvalidReturn Error; the target identity
                 * is never replaced while propagating.
                 */
                target = ProtosFrameArguments.compactReturnHome(arguments);
                task = ProtosFrameArguments.admittedCompactTask(arguments);
                prelude = ProtosFrameArguments.preludeOrNull(arguments);
            }
            if (target == null || !target.isMaterialized() || !target.isActive()
                    || target.ownerTaskForRuntime() != task) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newOccurrence(
                                ProtosCoreErrors.requireBootstrappedPrelude(prelude),
                                ProtosCoreErrors.StandardError.INVALID_RETURN));
            }
            throw new ProtosNonLocalReturnException(target, value);
        }
    }

    // ---- Number literals ------------------------------------------------------------

    /**
     * I091 / PLAT056 Candidate C: an Integer literal outside the signed-64 range. Its value is an
     * ordinary guest object owned by the executing Prelude, so it is minted on evaluation with
     * that Prelude's BigInteger prototype rather than embedded as a constant shared by every
     * execution domain that runs this code. Signed-64 literals remain primitive constants.
     *
     * <p>{@code value} is the literal's lowering-time exact descriptor, never a guest value. Each
     * evaluation mints a fresh Integer, so no domain shares the object of another. A caller
     * without a Prelude cannot own the value; that is an internal failure, never a guest null.
     */
    @Operation
    public static final class LargeIntegerLiteral {
        @Specialization
        @TruffleBoundary
        public static Object perform(Object caller, java.math.BigInteger value) {
            ProtosPrelude prelude = ProtosFunctionCallDispatchers.callerPrelude(caller);
            if (prelude == null) {
                throw new IllegalStateException(
                        "a large Integer literal requires the executing Core prelude");
            }
            return ProtosNumericValueSupport.integerFromHost(value, prelude);
        }
    }

    // ---- Closure literals and inline Object construction ---------------------------

    /**
     * the genuine Closure of a callback literal
     * that this root runs as an inline region, created only on the slow path,
     * when the receiver of the standard construct selects another behavior.
     * Its declaration frame is this root's own frame, materialized here
     *; the Closure's root is lowered on first use, and reads and
     * writes this root's locals and inline-region locals through it with
     * {@link LoadDeclaredLocal}/{@link StoreDeclaredLocal}. The
     * frame is first bound to its frame-backed view so sites that select a
     * binding by name reach the same locals. Never executed while the
     * standard behavior is selected.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = CanonicalClosure.class, name = "definition")
    @ConstantOperand(type = ProtosClosureExecutionPlanCell.class, name = "executionPlanCell")
    public static final class MaterializeDeclaredCallback {
        @Specialization
        public static ProtosClosureValue perform(
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Bind BytecodeNode bytecode,
                @Bind("$bytecodeIndex") int bytecodeIndex) {
            root.ensureLexicalFrameView(frame, bytecode, bytecodeIndex, activation);
            return MaterializeClosure.create(
                    definition, executionPlanCell.planDeclaredOver(root), activation,
                    frame.materialize());
        }
    }

    /**
     * The frame {@code depth} declaration links out of this activation: depth
     * 1 is the frame the invoked Closure was declared in.
     */
    @ExplodeLoop
    static MaterializedFrame declarationFrame(int depth, VirtualFrame frame) {
        MaterializedFrame declaration =
                ProtosFrameArguments.declarationFrame(frame.getArguments());
        for (int link = 1; link < depth; link++) {
            declaration = ProtosFrameArguments.declarationFrame(declaration.getArguments());
        }
        return declaration;
    }

    /**
     * Reads local {@code offset} of the declaration frame {@code depth} links
     * out, whose layout {@code owner} defines. Locals have no block scoping,
     * so any bytecode index selects the same slot.
     *
     * <p>Split copies of the owner share its frame layout but not the slot
     * kinds each has observed. Compiled code trusts the kind this owner
     * recorded; when the frame disagrees, the read settles on the frame's own
     * kind.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = ProtosBytecodeRootNode.class, name = "owner")
    @ConstantOperand(type = int.class, name = "offset")
    @ConstantOperand(type = int.class, name = "depth")
    public static final class LoadDeclaredLocal {
        @Specialization(rewriteOn = FrameSlotTypeException.class)
        public static Object doRecordedKind(
                ProtosBytecodeRootNode owner, int offset, int depth, @Bind VirtualFrame frame)
                throws FrameSlotTypeException {
            MaterializedFrame declaration = declarationFrame(depth, frame);
            BytecodeNode bytecode = owner.getBytecodeNode();
            boolean compiled = CompilerDirectives.inCompiledCode();
            Object value = bytecode.getLocalValue(0, declaration, offset);
            if (value == null || (compiled && CompilerDirectives.inInterpreter())) {
                // Nothing recorded, or the read left compiled code on another kind.
                CompilerDirectives.transferToInterpreterAndInvalidate();
                throw new FrameSlotTypeException();
            }
            if (CompilerDirectives.inInterpreter()) {
                // Records the observed kind for compiled code.
                bytecode.setLocalValue(0, declaration, offset, value);
            }
            return value;
        }

        @Specialization(replaces = "doRecordedKind")
        public static Object doFrameKind(
                ProtosBytecodeRootNode owner, int offset, int depth, @Bind VirtualFrame frame) {
            return readFrameKind(owner, offset, declarationFrame(depth, frame));
        }

        /* Outside compiled code, the read selects by the frame's own kind. */
        @TruffleBoundary
        private static Object readFrameKind(
                ProtosBytecodeRootNode owner, int offset, MaterializedFrame declaration) {
            BytecodeNode bytecode = owner.getBytecodeNode();
            return bytecode.getLocalValue(0, declaration, offset);
        }
    }

    /** Writes the local that {@link LoadDeclaredLocal} reads. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = ProtosBytecodeRootNode.class, name = "owner")
    @ConstantOperand(type = int.class, name = "offset")
    @ConstantOperand(type = int.class, name = "depth")
    public static final class StoreDeclaredLocal {
        @Specialization
        public static void perform(
                ProtosBytecodeRootNode owner, int offset, int depth, Object value,
                @Bind VirtualFrame frame) {
            BytecodeNode bytecode = owner.getBytecodeNode();
            bytecode.setLocalValue(0, declarationFrame(depth, frame), offset, value);
        }
    }

    /*
     * The scope frame a Closure created here captures: the innermost scope
     * frame of the creating activation (its own, an inline invocation's, or
     * the one it was itself declared in), or none. The operand is the Java
     * null of a scope-holding local that holds no scope.
     */
    static MaterializedFrame scopeOrNull(Object declarationScope) {
        return declarationScope instanceof MaterializedFrame scope ? scope : null;
    }

    @Operation
    @ConstantOperand(type = CanonicalClosure.class, name = "definition")
    @ConstantOperand(type = ProtosClosureExecutionPlanCell.class, name = "executionPlanCell")
    public static final class MaterializeClosure {
        @Specialization
        public static ProtosClosureValue perform(
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                ProtosActivation activation,
                Object declarationScope) {
            return create(
                    definition, executionPlanCell.plan(), activation, scopeOrNull(declarationScope));
        }

        static ProtosClosureValue create(
                CanonicalClosure definition,
                ProtosClosureExecutionPlan executionPlan,
                ProtosActivation activation,
                MaterializedFrame declarationFrame) {
            return new ProtosClosureValue(
                    definition,
                    activation.lexicalEnvironmentForClosureCapture(),
                    activation.receiver(),
                    activation.methodHomeOrNullForRuntime(),
                    activation.returnHomeOrNullForRuntime(),
                    activation.preludeOrNullForRuntime(),
                    executionPlan,
                    activation.currentModuleKeyOrNullForRuntime(),
                    declarationFrame);
        }
    }

    /**
     * root-level
     * Closure creation. The creator's receiver, homes, Prelude and module are
     * read from this root's frame arguments, published or still compact,
     * without publishing an activation. Captured bindings travel in the
     * declaration scope frame. {@code capturesCreatorContext} is the
     * lowering's classification: only a Closure whose body may
     * select its creator's bindings by name keeps the creator's activation in
     * its lexical environment (deferred while the creator stays compact);
     * every other Closure inherits the creator's own captured environment.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = boolean.class, name = "capturesCreatorContext")
    @ConstantOperand(type = boolean.class, name = "requiresInheritedLexicalEnvironment")
    @ConstantOperand(type = boolean.class, name = "mayObserveReturnHome")
    @ConstantOperand(type = CanonicalClosure.class, name = "definition")
    @ConstantOperand(type = ProtosClosureExecutionPlanCell.class, name = "executionPlanCell")
    public static final class CreateClosure {
        /*
         * A definition that captures nothing of its creator (no creator
         * context, no inherited lexical chain, no observable ReturnHome) is
         * the lightweight representation: only the creator's Prelude and
         * module key, read from the frame header without publishing it.
         */
        @Specialization(guards = {
                "!capturesCreatorContext",
                "!requiresInheritedLexicalEnvironment",
                "!mayObserveReturnHome"})
        public static ProtosClosureValue lightweight(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                Object declarationScope,
                @Bind VirtualFrame frame) {
            return ProtosClosureValue.experimentalNonCapturing(
                    definition, executionPlanCell.plan(),
                    ProtosFrameArguments.admittedDefiningModuleKeyForClosureCreation(
                            frame.getArguments()),
                    ProtosFrameArguments.creatorPreludeForClosureCreation(
                            frame.getArguments()),
                    scopeOrNull(declarationScope));
        }

        @Specialization(guards = {
                "!capturesCreatorContext",
                "requiresInheritedLexicalEnvironment || mayObserveReturnHome",
                "hasPublishedActivation(frame)"})
        public static ProtosClosureValue publishedInherited(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                Object declarationScope,
                @Bind VirtualFrame frame) {
            ProtosActivation activation =
                    ProtosFrameArguments.publishedActivation(frame.getArguments());
            return create(definition, executionPlanCell, activation,
                    activation.capturedLexicalEnvironmentForRuntime(), declarationScope);
        }

        @Specialization(guards = {
                "capturesCreatorContext",
                "hasPublishedActivation(frame)",
                "hasMaterializedCaptureContext(frame)"})
        public static ProtosClosureValue publishedMaterialized(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                Object declarationScope,
                @Bind VirtualFrame frame) {
            ProtosActivation activation =
                    ProtosFrameArguments.publishedActivation(frame.getArguments());
            return create(definition, executionPlanCell, activation,
                    activation.lexicalEnvironmentForMaterializedContextCaptureForRuntime(),
                    declarationScope);
        }

        @Specialization(guards = {
                "capturesCreatorContext",
                "hasPublishedActivation(frame)",
                "!hasMaterializedCaptureContext(frame)"})
        public static ProtosClosureValue publishedCapturing(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                Object declarationScope,
                @Bind VirtualFrame frame) {
            ProtosActivation activation =
                    ProtosFrameArguments.publishedActivation(frame.getArguments());
            return create(definition, executionPlanCell, activation,
                    activation.lexicalEnvironmentForClosureCapture(), declarationScope);
        }

        @Specialization(guards = {
                "capturesFromCreator(capturesCreatorContext, requiresInheritedLexicalEnvironment, mayObserveReturnHome)",
                "!hasPublishedActivation(frame)"})
        public static ProtosClosureValue compact(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome,
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                Object declarationScope,
                @Bind VirtualFrame frame) {
            return ProtosFrameArguments.materializeCompactClosure(
                    frame.getArguments(), definition, executionPlanCell,
                    capturesCreatorContext, requiresInheritedLexicalEnvironment,
                    mayObserveReturnHome, scopeOrNull(declarationScope));
        }

        private static ProtosClosureValue create(
                CanonicalClosure definition,
                ProtosClosureExecutionPlanCell executionPlanCell,
                ProtosActivation activation,
                ProtosLexicalEnvironment environment,
                Object declarationScope) {
            return new ProtosClosureValue(
                    definition,
                    environment,
                    activation.receiver(),
                    activation.methodHomeOrNullForRuntime(),
                    activation.returnHomeOrNullForRuntime(),
                    activation.preludeOrNullForRuntime(),
                    executionPlanCell.plan(),
                    activation.currentModuleKeyOrNullForRuntime(),
                    scopeOrNull(declarationScope));
        }

        /* Whether the definition retains anything of its creator beyond Prelude and module. */
        @Idempotent
        static boolean capturesFromCreator(
                boolean capturesCreatorContext,
                boolean requiresInheritedLexicalEnvironment,
                boolean mayObserveReturnHome) {
            return capturesCreatorContext || requiresInheritedLexicalEnvironment || mayObserveReturnHome;
        }

        @NonIdempotent
        static boolean hasMaterializedCaptureContext(VirtualFrame frame) {
            ProtosActivation activation =
                    ProtosFrameArguments.publishedActivation(frame.getArguments());
            return activation.canCaptureMaterializedContextForRuntime();
        }

        @NonIdempotent
        static boolean hasPublishedActivation(VirtualFrame frame) {
            return ProtosFrameArguments.hasPublishedActivation(frame.getArguments());
        }
    }

    @Operation
    public static final class NewConstructedObject {
        @Specialization
        public static ProtosObjectValue perform(Object parent) {
            return new ProtosObjectValue(parent);
        }
    }

    @Operation
    public static final class NewObjectConstructionActivation {
        @Specialization
        public static ProtosActivation perform(ProtosActivation enclosing, ProtosObjectValue object) {
            return ProtosActivation.forObjectConstruction(object, enclosing);
        }
    }

    @Operation
    public static final class ComposeLocalSlots {
        @Specialization
        public static ProtosObjectValue perform(
                ProtosActivation activation,
                Object sourceValue,
                ComposeReservedNames reservedNames) {
            if (!(sourceValue instanceof ProtosObjectValue source)
                    || ProtosNumericValueSupport.isCurrentNumber(sourceValue)) {
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }

            ProtosObjectValue target = activation.context();
            try {
                target.composeLocalSlotsFrom(
                        source, reservedNames.indexedNamesForComposition());
            } catch (IllegalStateException failure) {
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }
            return target;
        }
    }

    // ---- Map construction ----------------------------------------------------------

    /**
     * Constructs the Map of a %{...} literal directly from its evaluated
     * factory, with the organization of MakeArray: D239-C1 requires the
     * factory to select exactly the standard Object.call and the standard
     * Map.construct whose home is the observing Prelude's canonical Map
     * binding, and the new empty Map has the actual factory as its parent.
     * No guest call is made and no CallRequest is prepared.
     *
     * A cached entry is installed only for an ordinary factory whose call and
     * construct selections are owned by FROZEN chains and are standard for
     * the cached Prelude; a FROZEN chain keeps that classification, and the
     * Prelude bindings, including Map, are FROZEN. Every other factory is
     * selected completely on every execution. Unlike MakeArray, an
     * incompatible factory is never invoked: it raises the ordinary Error,
     * with the authentic activation obtained only on that path.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class MakeMap {
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure != null",
                    "closure == cachedClosure",
                    "cachedPrelude != null",
                    "factory == cachedFactory",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static ProtosMapValue doCapturedStandard(
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            return ProtosStandardMapProtocol.newStandardMap(cachedFactory);
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "factory == cachedFactory",
                    "prelude == cachedPrelude",
                    "standard"
                },
                limit = "3",
                excludeForUncached = true)
        public static ProtosMapValue doStandard(
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenStandardFactory(cachedFactory, cachedPrelude)") boolean standard) {
            return ProtosStandardMapProtocol.newStandardMap(cachedFactory);
        }

        /*
         * PLAT084-C shared form: the owner-free call/construct proof of the actual current
         * factory and Prelude, validated live; the fresh Map's parent is the actual factory.
         */
        @Specialization(
                guards = {
                    "proof != null",
                    "liveFactory(proof, factory, prelude)"
                },
                limit = "3",
                excludeForUncached = true)
        public static ProtosMapValue doSharedStandard(
                ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("factoryProof(factory, prelude)")
                        MakeArray.SharedFactoryProof proof) {
            return ProtosStandardMapProtocol.newStandardMap(factory);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static MakeArray.SharedFactoryProof factoryProof(
                ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.sharedFactoryProof(factory, prelude, true);
        }

        @NonIdempotent
        static boolean liveFactory(
                MakeArray.SharedFactoryProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            return MakeArray.liveStandardFactory(proof, factory, prelude);
        }

        @Specialization
        @StoreBytecodeIndex
        @InliningCutoff
        public static ProtosMapValue doSelected(
                Object factory,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root) {
            ProtosMapValue constructed =
                    ProtosStandardMapProtocol.standardMapConstructionOrNull(
                            factory, admittedPrelude(frame));
            if (constructed != null) {
                return constructed;
            }
            return ProtosStandardMapProtocol.constructStandardForMapConstruction(
                    factory, lexicalActivation(frame, root));
        }

        /* As MakeArray.capturedClosure. */
        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        /* As MakeArray.admittedPrelude. */
        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        /*
         * Specialization time only: whether the ordinary factory's call and
         * construct selections are owned by FROZEN chains, select the
         * canonical Object.call and the standard Map.construct homed at the
         * Prelude's canonical Map binding. The construct chain runs from the
         * factory to that home, so the factory delegates to it.
         */
        @TruffleBoundary
        static boolean frozenStandardFactory(ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null || !MakeArray.isOrdinaryFactory(factory)) {
                return false;
            }
            try {
                ProtosValueLookup.StructuralSelection call =
                        ProtosValueLookup.selectStructural(factory, "call");
                ProtosValueLookup.StructuralSelection construct =
                        ProtosValueLookup.selectStructural(factory, "construct");
                return call != null
                        && construct != null
                        && call.allOwnersFrozen()
                        && construct.allOwnersFrozen()
                        && ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                                call.read(), call.home())
                        && ProtosStandardMapProtocol.isCanonicalStandardConstructSelection(
                                construct.read(), construct.home(), prelude);
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }
    }

    @Operation
    public static final class PrepareMapInitialDefinition {
        @Specialization
        public static PreparedMapInitialDefinition perform(
                ProtosActivation activation,
                Object map,
                Object key,
                Object value) {
            return new PreparedMapInitialDefinition(
                    map,
                    key,
                    value,
                    activation);
        }
    }

    /*
     * I113: the comparison phases shared by every prepared Map protocol. Each
     * specialization delegates to its concrete state type; the builder fixes
     * the phase constant, so every site stays monomorphic.
     */

    // ---- Supplied argument vectors -------------------------------------------------

    @Operation
    public static final class CreateSuppliedArgumentVector {
        @Specialization
        public static PreparedArgumentVector perform() {
            return new PreparedArgumentVector();
        }
    }

    @Operation
    public static final class AppendSuppliedArgument {
        @Specialization
        public static void perform(PreparedArgumentVector vector, Object value) {
            vector.append(value);
        }
    }

    /**
     * I143: append an already evaluated named argument.
     * The label is a source-fixed constant, not a guest expression.
     * Parameter association occurs after callee selection.
     */
    @Operation
    @ConstantOperand(type = String.class, name = "name")
    public static final class AppendNamedSuppliedArgument {
        @Specialization
        public static void perform(
                String name,
                PreparedArgumentVector vector,
                Object value) {
            vector.appendNamed(name, value);
        }
    }

    @Operation
    public static final class AppendSpreadSuppliedArgument {
        @Specialization
        public static void perform(
                PreparedArgumentVector vector,
                Object value,
                Object caller) {
            if (!vector.appendSpreadArrayOrFalse(value)) {
                ProtosActivation exactCaller =
                        ProtosFunctionCallDispatchers.exactCaller(null, caller);
                throw new com.guillermomolina.protos.runtime.ProtosSignalException(
                        com.guillermomolina.protos.runtime.ProtosCoreErrors
                                .newError(exactCaller));
            }
        }

        public static void performForActivation(
                PreparedArgumentVector vector,
                Object value,
                ProtosActivation caller) {
            vector.appendSpread(value, caller);
        }
}


    /**
     * Cold name-aware call with a spread, after operand evaluation.
     *
     * The argument vector retains both positional values and source
     * labels. Only this operation freezes the P,K packet. Ordinary
     * positional Call*Method operations are unaffected.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class CallNamedSpreadMethod {
        @Specialization
        public static Object perform(
                Object callable,
                PreparedArgumentVector supplied,
                @Bind VirtualFrame frame) {
            return ProtosFunctionCallDispatchers.callNamed(
                    callable,
                    supplied,
                    ProtosFrameArguments.activation(frame));
        }
    }

    // ---- Call arguments ------------------------------------------------------------

    /** I108-B: positional arguments, already evaluated left to right. */
    @Operation
    public static final class CollectClosureCallArguments {
        @Specialization
        public static Object[] perform(@Variadic Object[] arguments) {
            return arguments;
        }
    }

    /** I108-B: completed spread expansion, without repeating evaluation. */
    @Operation
    public static final class SnapshotClosureCallArguments {
        @Specialization
        public static Object[] perform(PreparedArgumentVector vector) {
            return vector.positionalArray();
        }
    }


    /**
     * I115: the BufferedWriter C-prime step gate. The gate produces a Boolean
     * carrier; any other value is an internal protocol violation.
     */
    @Operation
    public static final class IsBufferedByteWriterStepRequired {
        @Specialization
        public static boolean doBoolean(boolean required) {
            return required;
        }

        @Fallback
        public static boolean doInvalid(Object value) {
            throw new IllegalStateException(
                    "BufferedWriter C-prime step gate produced a non-Boolean value");
        }
    }

    /**
     * I115: whether the TextReader C-prime advance needs lower input. The
     * advance produces an {@link ProtosTextReaderCPrimeExecution.Advance}
     * carrier; any other value is an internal protocol violation.
     */
    @Operation
    public static final class IsTextReaderNeedInput {
        @Specialization
        public static boolean doAdvance(ProtosTextReaderCPrimeExecution.Advance state) {
            return state.needsInput();
        }

        @Fallback
        public static boolean doInvalid(Object value) {
            throw new IllegalStateException(
                    "TextReader C-prime advance produced an invalid carrier");
        }
    }

    /*
     * Structured-protocol admission and preparation. Each protocol owns one
     * concrete admission operation and one concrete preparation operation;
     * the builder emits the operation of the protocol it lowers, so every
     * site delegates directly to that protocol's capability.
     */

    /** Whether {@code prepared} is the structured Boolean protocol. */
    @Operation
    public static final class IsStructuredBoolean {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredBoolean();
        }
    }

    /** Prepares the structured Boolean state; precondition {@code IsStructuredBoolean}. */
    @Operation
    public static final class PrepareStructuredBoolean {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredBoolean();
        }
    }

    /** Whether {@code prepared} is the structured CaseOf protocol. */
    @Operation
    public static final class IsStructuredCaseOf {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredCaseOf();
        }
    }

    /** Prepares the structured CaseOf state; precondition {@code IsStructuredCaseOf}. */
    @Operation
    public static final class PrepareStructuredCaseOf {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredCaseOf();
        }
    }

    /** Physical equality, reachable only after ordinary matching selection is admitted. */
    @Operation(storeBytecodeIndex = false)
    public static final class CaseLongEquals {
        @Specialization
        public static boolean compare(long left, long right) {
            return left == right;
        }
    }

    /**
     * Ordering of two compiler-owned Map entry ordinals of one written Map
     * construction. Never a guest numeric operation: no selection, lookup,
     * messaging, conversion or allocation.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class MapEntryIndexLessThan {
        @Specialization
        public static boolean compare(long left, long right) {
            return left < right;
        }
    }

    /** Compare an admitted literal key with the evaluated subject. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = long.class, name = "key")
    @ConstantOperand(type = LocalAccessor.class, name = "subject")
    public static final class LiteralCaseLongEquals {
        @Specialization
        public static boolean compare(
                long key,
                LocalAccessor subject,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            try {
                return CaseLongEquals.compare(
                        key, subject.getLong(bytecode, frame));
            } catch (UnexpectedResultException notLong) {
                throw CompilerDirectives.shouldNotReachHere(notLong);
            }
        }
    }

    /** Pure selection proof shared by standalone and table-driven Integer matching. */
    @Operation(storeBytecodeIndex = false)
    public static final class AdmitsStandardLongMatch {
        @Specialization(
                guards = {"isSingleContext()", "closure != null", "closure == cachedClosure",
                        "cachedPrelude != null", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doCaptured(
                long matcher, long subject,
                @Bind VirtualFrame frame,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("frozenLongMatch(cachedPrelude)") boolean standard) {
            return true;
        }

        @Specialization(
                guards = {"isSingleContext()", "prelude == cachedPrelude", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doAdmitted(
                long matcher, long subject,
                @Bind VirtualFrame frame,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("frozenLongMatch(cachedPrelude)") boolean standard) {
            return true;
        }

        /*
         * Shared form for compatible Contexts: the owner-free facts of frozenLongMatch are
         * validated on the actual objects reached from this invocation's Prelude, and the
         * actual selected match and equality are certified by that Prelude.
         */
        @Specialization(
                guards = {"proof != null", "liveLongMatch(proof, prelude)"},
                limit = "3", excludeForUncached = true)
        public static boolean doShared(
                long matcher, long subject,
                @Bind VirtualFrame frame,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("sharedLongMatch(prelude)") SharedLongMatchProof proof) {
            return true;
        }

        @Specialization
        public static boolean doOther(Object matcher, Object subject) {
            return false;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        /**
         * Owner-free facts of frozenLongMatch: the FROZEN SmallInteger binding, the FROZEN match
         * and equality chains from its prototype, and the FROZEN canonical call chains of the
         * selected match, the selected equality and the global Object. Live Shape matches prove
         * FROZEN live owners; no Prelude, prototype or Closure is retained.
         */
        static final class SharedLongMatchProof {
            final ProtosValueLookup.StructuralSelection binding;
            final ProtosValueLookup.StructuralSelection match;
            final ProtosValueLookup.StructuralSelection equality;
            final ProtosValueLookup.StructuralSelection matchCall;
            final ProtosValueLookup.StructuralSelection equalityCall;
            final ProtosValueLookup.StructuralSelection rootCall;

            SharedLongMatchProof(
                    ProtosValueLookup.StructuralSelection binding,
                    ProtosValueLookup.StructuralSelection match,
                    ProtosValueLookup.StructuralSelection equality,
                    ProtosValueLookup.StructuralSelection matchCall,
                    ProtosValueLookup.StructuralSelection equalityCall,
                    ProtosValueLookup.StructuralSelection rootCall) {
                this.binding = binding;
                this.match = match;
                this.equality = equality;
                this.matchCall = matchCall;
                this.equalityCall = equalityCall;
                this.rootCall = rootCall;
            }
        }

        /* Installation only: the owner-free facts when frozenLongMatch holds; null otherwise. */
        @TruffleBoundary
        static SharedLongMatchProof sharedLongMatch(ProtosPrelude prelude) {
            if (!frozenLongMatch(prelude)) {
                return null;
            }
            ProtosValueLookup.StructuralSelection binding = ProtosNumericSelectionNode.selectBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING);
            ProtosValueLookup.StructuralSelection match = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "match");
            ProtosValueLookup.StructuralSelection equal = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "==");
            ProtosValueLookup.StructuralSelection matchCall = sharedCanonicalCall(match.read());
            ProtosValueLookup.StructuralSelection equalityCall = sharedCanonicalCall(equal.read());
            ProtosValueLookup.StructuralSelection rootCall =
                    sharedCanonicalCall(ProtosObjectValue.rootObject());
            if (binding == null || matchCall == null || equalityCall == null || rootCall == null) {
                return null;
            }
            return new SharedLongMatchProof(
                    binding.withoutOwners(), match.withoutOwners(), equal.withoutOwners(),
                    matchCall, equalityCall, rootCall);
        }

        /* The frozenLongMatch obligations on the actual objects reached from {@code prelude}. */
        @NonIdempotent
        static boolean liveLongMatch(SharedLongMatchProof proof, ProtosPrelude prelude) {
            ProtosObjectValue smallInteger =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.binding);
            if (smallInteger == null) {
                return false;
            }
            ProtosObjectValue root = ProtosObjectValue.rootObject();
            ProtosObjectValue matchHome = proof.match.liveHomeOrNull(smallInteger);
            if (matchHome != root) {
                return false;
            }
            Object match = proof.match.readFrom(matchHome);
            if (!prelude.isStandardObjectMatchForRuntime(match)) {
                return false;
            }
            ProtosObjectValue equalityHome = proof.equality.liveHomeOrNull(smallInteger);
            if (equalityHome == null) {
                return false;
            }
            Object equality = proof.equality.readFrom(equalityHome);
            return StandardKeySelectionNode.standardLive("==", 0L, equality, equalityHome, prelude, null)
                    && liveCanonicalCall(proof.matchCall, match)
                    && liveCanonicalCall(proof.equalityCall, equality)
                    && liveCanonicalCall(proof.rootCall, root);
        }

        /*
         * Installation only: the owner-free call chain of {@code receiver} when
         * frozenCanonicalCall holds for it; null otherwise.
         */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection sharedCanonicalCall(Object receiver) {
            if (!frozenCanonicalCall(receiver)) {
                return null;
            }
            return ProtosValueLookup.selectStructural(receiver, "call").withoutOwners();
        }

        /*
         * frozenCanonicalCall on an actual receiver: its call chain has the FROZEN installation
         * Shapes and the actual owner selects the canonical Object.call.
         */
        static boolean liveCanonicalCall(ProtosValueLookup.StructuralSelection call, Object receiver) {
            ProtosObjectValue home = call == null ? null : call.liveHomeOrNull(receiver);
            return home != null
                    && ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                            call.readFrom(home), home);
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        static boolean frozenCanonicalCall(Object receiver) {
            ProtosValueLookup.StructuralSelection call =
                    ProtosValueLookup.selectStructural(receiver, "call");
            return call != null && call.allOwnersFrozen()
                    && ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                            call.read(), call.home());
        }

        /* Classified once per immutable Prelude and shared by every literal key. */
        @TruffleBoundary
        static boolean frozenLongMatch(ProtosPrelude prelude) {
            if (prelude == null) {
                return false;
            }
            ProtosValueLookup.StructuralSelection match = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "match");
            ProtosValueLookup.StructuralSelection equal = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "==");
            return match != null && match.allOwnersFrozen()
                    && match.home() == ProtosObjectValue.rootObject()
                    && prelude.isStandardObjectMatchForRuntime(match.read())
                    && equal != null && equal.allOwnersFrozen()
                    && StandardKeySelectionNode.standard("==", 0L, equal, prelude)
                    && frozenCanonicalCall(match.read())
                    && frozenCanonicalCall(equal.read())
                    && frozenCanonicalCall(ProtosObjectValue.rootObject());
        }
    }

    /** Admission precedes the elision of construction, hashing and action materialization. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = boolean.class, name = "negatedKeys")
    @ConstantOperand(type = LocalAccessor.class, name = "evaluatedFactory")
    @ConstantOperand(type = LocalAccessor.class, name = "subject")
    public static final class AdmitsDirectLongCaseOf {
        @Specialization(
                guards = {"isSingleContext()", "isLongSubject(subject, frame, bytecode)",
                        "closure != null", "closure == cachedClosure",
                        "cachedPrelude != null", "factory == cachedFactory", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doCaptured(
                boolean negatedKeys, LocalAccessor evaluatedFactory, LocalAccessor subject, ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenTable(cachedFactory, cachedPrelude, negatedKeys)") boolean standard) {
            evaluatedFactory.setObject(bytecode, frame, factory);
            return true;
        }

        @Specialization(
                guards = {"isSingleContext()", "isLongSubject(subject, frame, bytecode)",
                        "prelude == cachedPrelude", "factory == cachedFactory", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doAdmitted(
                boolean negatedKeys, LocalAccessor evaluatedFactory, LocalAccessor subject, ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("factory") ProtosObjectValue cachedFactory,
                @Cached("frozenTable(cachedFactory, cachedPrelude, negatedKeys)") boolean standard) {
            evaluatedFactory.setObject(bytecode, frame, factory);
            return true;
        }

        /*
         * Shared form for compatible Contexts: the owner-free facts of frozenTable are validated
         * on the actual factory and on the actual objects reached from this invocation's
         * Prelude. Nothing is invoked; the evaluated factory is staged exactly as above.
         */
        @Specialization(
                guards = {"isLongSubject(subject, frame, bytecode)",
                        "proof != null", "liveTable(proof, factory, prelude)"},
                limit = "3", excludeForUncached = true)
        public static boolean doShared(
                boolean negatedKeys, LocalAccessor evaluatedFactory, LocalAccessor subject, ProtosObjectValue factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("sharedTable(factory, prelude, negatedKeys)") SharedTableProof proof) {
            evaluatedFactory.setObject(bytecode, frame, factory);
            return true;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        /**
         * Owner-free facts of frozenTable: the Map factory proof, the long match proof, the
         * FROZEN SmallInteger caseOf and hash chains with their canonical call chains and, for
         * negated keys, the FROZEN SmallInteger and BigInteger negated chains with their
         * canonical call chains and the FROZEN SmallInteger subtraction chain.
         */
        static final class SharedTableProof {
            final MakeArray.SharedFactoryProof factory;
            final AdmitsStandardLongMatch.SharedLongMatchProof match;
            final ProtosValueLookup.StructuralSelection caseOf;
            final ProtosValueLookup.StructuralSelection caseOfCall;
            final ProtosValueLookup.StructuralSelection hash;
            final ProtosValueLookup.StructuralSelection hashCall;
            /* Present only for negated keys. */
            final ProtosValueLookup.StructuralSelection bigIntegerBinding;
            final ProtosValueLookup.StructuralSelection smallNegated;
            final ProtosValueLookup.StructuralSelection smallNegatedCall;
            final ProtosValueLookup.StructuralSelection bigNegated;
            final ProtosValueLookup.StructuralSelection bigNegatedCall;
            final ProtosValueLookup.StructuralSelection minus;

            SharedTableProof(
                    MakeArray.SharedFactoryProof factory,
                    AdmitsStandardLongMatch.SharedLongMatchProof match,
                    ProtosValueLookup.StructuralSelection caseOf,
                    ProtosValueLookup.StructuralSelection caseOfCall,
                    ProtosValueLookup.StructuralSelection hash,
                    ProtosValueLookup.StructuralSelection hashCall,
                    ProtosValueLookup.StructuralSelection bigIntegerBinding,
                    ProtosValueLookup.StructuralSelection smallNegated,
                    ProtosValueLookup.StructuralSelection smallNegatedCall,
                    ProtosValueLookup.StructuralSelection bigNegated,
                    ProtosValueLookup.StructuralSelection bigNegatedCall,
                    ProtosValueLookup.StructuralSelection minus) {
                this.factory = factory;
                this.match = match;
                this.caseOf = caseOf;
                this.caseOfCall = caseOfCall;
                this.hash = hash;
                this.hashCall = hashCall;
                this.bigIntegerBinding = bigIntegerBinding;
                this.smallNegated = smallNegated;
                this.smallNegatedCall = smallNegatedCall;
                this.bigNegated = bigNegated;
                this.bigNegatedCall = bigNegatedCall;
                this.minus = minus;
            }
        }

        /* Installation only: the owner-free facts when frozenTable holds; null otherwise. */
        @TruffleBoundary
        static SharedTableProof sharedTable(
                ProtosObjectValue factory, ProtosPrelude prelude, boolean negatedKeys) {
            if (!frozenTable(factory, prelude, negatedKeys)) {
                return null;
            }
            MakeArray.SharedFactoryProof factoryProof = MakeArray.sharedFactoryProof(factory, prelude, true);
            AdmitsStandardLongMatch.SharedLongMatchProof match =
                    AdmitsStandardLongMatch.sharedLongMatch(prelude);
            String small = StandardKeySelectionNode.SMALL_INTEGER_BINDING;
            ProtosValueLookup.StructuralSelection caseOf =
                    StandardKeySelectionNode.selectFromBinding(prelude, small, "caseOf");
            ProtosValueLookup.StructuralSelection hash =
                    StandardKeySelectionNode.selectFromBinding(prelude, small, "hash");
            ProtosValueLookup.StructuralSelection caseOfCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(caseOf.read());
            ProtosValueLookup.StructuralSelection hashCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(hash.read());
            if (factoryProof == null || match == null || caseOfCall == null || hashCall == null) {
                return null;
            }
            if (!negatedKeys) {
                return new SharedTableProof(factoryProof, match,
                        caseOf.withoutOwners(), caseOfCall, hash.withoutOwners(), hashCall,
                        null, null, null, null, null, null);
            }
            // frozenNegation proved these selections present and FROZEN.
            ProtosValueLookup.StructuralSelection bigBinding =
                    ProtosNumericSelectionNode.selectBinding(prelude, "BigInteger");
            ProtosValueLookup.StructuralSelection smallNegated =
                    StandardKeySelectionNode.selectFromBinding(prelude, small, "negated");
            ProtosValueLookup.StructuralSelection bigNegated =
                    StandardKeySelectionNode.selectFromBinding(prelude, "BigInteger", "negated");
            ProtosValueLookup.StructuralSelection minus =
                    StandardKeySelectionNode.selectFromBinding(prelude, small, "-");
            ProtosValueLookup.StructuralSelection smallNegatedCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(smallNegated.read());
            ProtosValueLookup.StructuralSelection bigNegatedCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(bigNegated.read());
            if (bigBinding == null || minus == null || !minus.allOwnersFrozen()
                    || smallNegatedCall == null || bigNegatedCall == null) {
                return null;
            }
            return new SharedTableProof(factoryProof, match,
                    caseOf.withoutOwners(), caseOfCall, hash.withoutOwners(), hashCall,
                    bigBinding.withoutOwners(), smallNegated.withoutOwners(), smallNegatedCall,
                    bigNegated.withoutOwners(), bigNegatedCall, minus.withoutOwners());
        }

        /* The frozenTable obligations on the actual factory and the actual Prelude objects. */
        @NonIdempotent
        static boolean liveTable(
                SharedTableProof proof, ProtosObjectValue factory, ProtosPrelude prelude) {
            if (prelude == null
                    || !MakeArray.liveStandardFactory(proof.factory, factory, prelude)
                    || !AdmitsStandardLongMatch.liveLongMatch(proof.match, prelude)) {
                return false;
            }
            ProtosObjectValue smallInteger =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.match.binding);
            if (smallInteger == null) {
                return false;
            }
            ProtosObjectValue caseOfHome = proof.caseOf.liveHomeOrNull(smallInteger);
            ProtosObjectValue hashHome = proof.hash.liveHomeOrNull(smallInteger);
            if (caseOfHome == null || hashHome == null) {
                return false;
            }
            Object caseOf = proof.caseOf.readFrom(caseOfHome);
            Object hash = proof.hash.readFrom(hashHome);
            if (!ProtosStandardObjectProtocol.isCanonicalStandardCaseOfSelection(caseOf, caseOfHome)
                    || !StandardKeySelectionNode.standardLive("hash", 0L, hash, hashHome, prelude, null)
                    || !AdmitsStandardLongMatch.liveCanonicalCall(proof.hashCall, hash)
                    || !AdmitsStandardLongMatch.liveCanonicalCall(proof.caseOfCall, caseOf)) {
                return false;
            }
            return proof.smallNegated == null || liveNegation(proof, smallInteger, prelude);
        }

        /* The frozenNegation obligations on the actual SmallInteger and BigInteger prototypes. */
        private static boolean liveNegation(
                SharedTableProof proof, ProtosObjectValue smallInteger, ProtosPrelude prelude) {
            ProtosObjectValue bigInteger =
                    ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, proof.bigIntegerBinding);
            if (bigInteger == null
                    || !liveNegated(proof.smallNegated, proof.smallNegatedCall, smallInteger, prelude)
                    || !liveNegated(proof.bigNegated, proof.bigNegatedCall, bigInteger, prelude)) {
                return false;
            }
            ProtosObjectValue minusHome = proof.minus.liveHomeOrNull(smallInteger);
            return minusHome != null
                    && ProtosNumericSelectionNode.standardLive(
                            "-", 0L, proof.minus.readFrom(minusHome), minusHome, prelude, null);
        }

        private static boolean liveNegated(
                ProtosValueLookup.StructuralSelection negated,
                ProtosValueLookup.StructuralSelection call,
                ProtosObjectValue prototype,
                ProtosPrelude prelude) {
            ProtosObjectValue home = negated.liveHomeOrNull(prototype);
            if (home == null) {
                return false;
            }
            Object behavior = negated.readFrom(home);
            return prelude.isStandardIntegerNegatedForRuntime(behavior)
                    && AdmitsStandardLongMatch.liveCanonicalCall(call, behavior);
        }

        @Specialization
        public static boolean doOther(
                boolean negatedKeys, LocalAccessor evaluatedFactory, LocalAccessor subject, Object factory,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            evaluatedFactory.setObject(bytecode, frame, factory);
            return false;
        }

        @NonIdempotent
        static boolean isLongSubject(
                LocalAccessor subject,
                VirtualFrame frame,
                BytecodeNode bytecode) {
            try {
                subject.getLong(bytecode, frame);
                return true;
            } catch (UnexpectedResultException notLong) {
                return false;
            }
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        @TruffleBoundary
        static boolean frozenNegation(ProtosPrelude prelude) {
            for (String name : new String[] {StandardKeySelectionNode.SMALL_INTEGER_BINDING, "BigInteger"}) {
                ProtosValueLookup.StructuralSelection negated =
                        StandardKeySelectionNode.selectFromBinding(prelude, name, "negated");
                if (negated == null || !negated.allOwnersFrozen()
                        || !prelude.isStandardIntegerNegatedForRuntime(negated.read())
                        || !AdmitsStandardLongMatch.frozenCanonicalCall(negated.read())) {
                    return false;
                }
            }
            return ProtosNumericSelectionNode.frozenStandardLongOperators(prelude, "-");
        }

        @TruffleBoundary
        static boolean frozenTable(ProtosObjectValue factory, ProtosPrelude prelude, boolean negatedKeys) {
            if (!MakeMap.frozenStandardFactory(factory, prelude)
                    || !AdmitsStandardLongMatch.frozenLongMatch(prelude)
                    || (negatedKeys && !frozenNegation(prelude))) {
                return false;
            }
            ProtosValueLookup.StructuralSelection caseOf = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "caseOf");
            ProtosValueLookup.StructuralSelection hash = StandardKeySelectionNode.selectFromBinding(
                    prelude, StandardKeySelectionNode.SMALL_INTEGER_BINDING, "hash");
            return caseOf != null && caseOf.allOwnersFrozen() && GetCaseOfSnapshot.isStandard(caseOf)
                    && hash != null && hash.allOwnersFrozen()
                    && StandardKeySelectionNode.standard("hash", 0L, hash, prelude)
                    && AdmitsStandardLongMatch.frozenCanonicalCall(hash.read())
                    && AdmitsStandardLongMatch.frozenCanonicalCall(caseOf.read());
        }
    }

    /** The evaluated lexical value, never the identifier spelling, certifies Any. */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "rejectedValue")
    @ConstantOperand(type = LocalAccessor.class, name = "evaluatedFactory")
    public static final class AdmitsStandardCaseAny {
        @Specialization(
                guards = {"isSingleContext()", "closure != null", "closure == cachedClosure",
                        "cachedPrelude != null", "value == cachedValue", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doCaptured(
                LocalAccessor rejectedValue, LocalAccessor evaluatedFactory,
                ProtosObjectValue value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("capturedClosure(frame)") ProtosClosureValue closure,
                @Cached("closure") ProtosClosureValue cachedClosure,
                @Cached("cachedClosure.preludeOrNullForRuntime()") ProtosPrelude cachedPrelude,
                @Cached("value") ProtosObjectValue cachedValue,
                @Cached("frozenAny(cachedValue, cachedPrelude)") boolean standard) {
            evaluatedFactory.clear(bytecode, frame);
            return true;
        }

        @Specialization(
                guards = {"isSingleContext()", "prelude == cachedPrelude", "value == cachedValue", "standard"},
                limit = "3", excludeForUncached = true)
        public static boolean doAdmitted(
                LocalAccessor rejectedValue, LocalAccessor evaluatedFactory,
                ProtosObjectValue value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("value") ProtosObjectValue cachedValue,
                @Cached("frozenAny(cachedValue, cachedPrelude)") boolean standard) {
            evaluatedFactory.clear(bytecode, frame);
            return true;
        }

        /*
         * Shared form for compatible Contexts: the actual evaluated value must be certified as
         * Any by this invocation's Prelude, and the owner-free facts of frozenAny are validated
         * on it and on the actual owners its chains reach. The Any object is never cached.
         */
        @Specialization(
                guards = {"proof != null", "liveAny(proof, value, prelude)"},
                limit = "3", excludeForUncached = true)
        public static boolean doShared(
                LocalAccessor rejectedValue, LocalAccessor evaluatedFactory,
                ProtosObjectValue value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("admittedPrelude(frame)") ProtosPrelude prelude,
                @Cached("sharedAny(value, prelude)") SharedAnyProof proof) {
            evaluatedFactory.clear(bytecode, frame);
            return true;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        /**
         * Owner-free facts of frozenAny: the FROZEN match chain owned by the value itself, the
         * FROZEN hash and equality chains from it, and the FROZEN canonical call chains of the
         * three selected behaviors.
         */
        static final class SharedAnyProof {
            final ProtosValueLookup.StructuralSelection match;
            final ProtosValueLookup.StructuralSelection hash;
            final ProtosValueLookup.StructuralSelection equality;
            final ProtosValueLookup.StructuralSelection matchCall;
            final ProtosValueLookup.StructuralSelection hashCall;
            final ProtosValueLookup.StructuralSelection equalityCall;

            SharedAnyProof(
                    ProtosValueLookup.StructuralSelection match,
                    ProtosValueLookup.StructuralSelection hash,
                    ProtosValueLookup.StructuralSelection equality,
                    ProtosValueLookup.StructuralSelection matchCall,
                    ProtosValueLookup.StructuralSelection hashCall,
                    ProtosValueLookup.StructuralSelection equalityCall) {
                this.match = match;
                this.hash = hash;
                this.equality = equality;
                this.matchCall = matchCall;
                this.hashCall = hashCall;
                this.equalityCall = equalityCall;
            }
        }

        /* Installation only: the owner-free facts when frozenAny holds; null otherwise. */
        @TruffleBoundary
        static SharedAnyProof sharedAny(ProtosObjectValue value, ProtosPrelude prelude) {
            if (!frozenAny(value, prelude)) {
                return null;
            }
            ProtosValueLookup.StructuralSelection match = ProtosValueLookup.selectStructural(value, "match");
            ProtosValueLookup.StructuralSelection hash = ProtosValueLookup.selectStructural(value, "hash");
            ProtosValueLookup.StructuralSelection equal = ProtosValueLookup.selectStructural(value, "==");
            ProtosValueLookup.StructuralSelection matchCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(match.read());
            ProtosValueLookup.StructuralSelection hashCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(hash.read());
            ProtosValueLookup.StructuralSelection equalityCall =
                    AdmitsStandardLongMatch.sharedCanonicalCall(equal.read());
            if (matchCall == null || hashCall == null || equalityCall == null) {
                return null;
            }
            return new SharedAnyProof(
                    match.withoutOwners(), hash.withoutOwners(), equal.withoutOwners(),
                    matchCall, hashCall, equalityCall);
        }

        /* The frozenAny obligations on the actual value and this invocation's Prelude. */
        @NonIdempotent
        static boolean liveAny(SharedAnyProof proof, ProtosObjectValue value, ProtosPrelude prelude) {
            if (prelude == null || !prelude.isStandardAnyForRuntime(value)) {
                return false;
            }
            if (proof.match.liveHomeOrNull(value) != value) {
                return false;
            }
            Object match = proof.match.readFrom(value);
            ProtosObjectValue hashHome = proof.hash.liveHomeOrNull(value);
            ProtosObjectValue equalityHome = proof.equality.liveHomeOrNull(value);
            if (hashHome == null || equalityHome != ProtosObjectValue.rootObject()
                    || !prelude.isStandardAnyMatchForRuntime(match)) {
                return false;
            }
            Object hash = proof.hash.readFrom(hashHome);
            Object equality = proof.equality.readFrom(equalityHome);
            return ProtosStandardHashSupport.isCanonicalStandardHashSelection(value, hash, hashHome, prelude)
                    && prelude.isStandardObjectEqualsForRuntime(equality)
                    && AdmitsStandardLongMatch.liveCanonicalCall(proof.matchCall, match)
                    && AdmitsStandardLongMatch.liveCanonicalCall(proof.hashCall, hash)
                    && AdmitsStandardLongMatch.liveCanonicalCall(proof.equalityCall, equality);
        }

        @Specialization
        public static boolean doOther(
                LocalAccessor rejectedValue, LocalAccessor evaluatedFactory,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            rejectedValue.setObject(bytecode, frame, value);
            return false;
        }

        @NonIdempotent
        static ProtosClosureValue capturedClosure(VirtualFrame frame) {
            return MakeArray.capturedClosure(frame);
        }

        @NonIdempotent
        static ProtosPrelude admittedPrelude(VirtualFrame frame) {
            return MakeArray.admittedPrelude(frame);
        }

        @TruffleBoundary
        static boolean frozenAny(ProtosObjectValue value, ProtosPrelude prelude) {
            if (prelude == null || !prelude.isStandardAnyForRuntime(value)) {
                return false;
            }
            ProtosValueLookup.StructuralSelection match = ProtosValueLookup.selectStructural(value, "match");
            ProtosValueLookup.StructuralSelection hash = ProtosValueLookup.selectStructural(value, "hash");
            ProtosValueLookup.StructuralSelection equal = ProtosValueLookup.selectStructural(value, "==");
            // Ordinary identity equality cannot duplicate any preceding Integer key.
            return match != null && match.allOwnersFrozen() && match.home() == value
                    && prelude.isStandardAnyMatchForRuntime(match.read())
                    && hash != null && hash.allOwnersFrozen()
                    && ProtosStandardHashSupport.isCanonicalStandardHashSelection(
                            value, hash.read(), hash.home(), prelude)
                    && equal != null && equal.allOwnersFrozen()
                    && equal.home() == ProtosObjectValue.rootObject()
                    && prelude.isStandardObjectEqualsForRuntime(equal.read())
                    && AdmitsStandardLongMatch.frozenCanonicalCall(match.read())
                    && AdmitsStandardLongMatch.frozenCanonicalCall(hash.read())
                    && AdmitsStandardLongMatch.frozenCanonicalCall(equal.read());
        }
    }

    /** Preserve the ordinary no-selection Error while keeping activation off successful paths. */
    @Operation(storeBytecodeIndex = true)
    public static final class CaseOfNoSelection {
        @Specialization
        @InliningCutoff
        public static Object fail(@Bind VirtualFrame frame, @Bind ProtosBytecodeRootNode root) {
            ProtosActivation activation = lexicalActivation(frame, root);
            throw ProtosCoreErrors.signal(activation, ProtosCoreErrors.newError(activation));
        }
    }

    /**
     * The ordinary {@code caseOf} send of an already evaluated subject and
     * case argument, run in the enclosing root. When the behavior selected
     * for {@code caseOf} on the subject is the standard Object.caseOf body and
     * the argument is a Map, the insertion-ordered association snapshot is
     * established in {@code state} and the operation answers true; the
     * lowering then selects and invokes each reached matcher and the
     * committed action through the ordinary specialized invocation
     * operations. Any other selection or argument stores nothing and answers
     * false, and the lowering keeps the ordinary send, which signals every
     * argument Error itself. Nothing is invoked here.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = LocalAccessor.class, name = "state")
    public static final class GetCaseOfSnapshot {
        /*
         * An ordinary object subject that does not own caseOf: the inherited
         * structural selection is cached per receiver Shape and shared by
         * every receiver with the same direct parent, exactly as the
         * standard Array each selection. An all-FROZEN chain is classified
         * once; otherwise the selected value is re-read and classified on
         * each execution, so an in-place slot rewrite is observed.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "subject.usesObjectStorageForRuntime()",
                    "subjectShape.check(subject)",
                    "selection != null",
                    "hasSelectionParent(subject, selection)",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doObject(
                LocalAccessor state,
                ProtosObjectValue subject,
                ProtosMapValue cases,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("subject.getShape()") Shape subjectShape,
                @Cached("selectInherited(subject, subjectShape)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, selection)") boolean frozenStandard) {
            if (frozen ? !frozenStandard : !isStandard(selection)) {
                return false;
            }
            state.setObject(bytecode, frame, new PreparedCaseOfCall(subject, cases, activation));
            return true;
        }

        /*
         * A primitive carrier subject (Integer, Float or Boolean). The
         * selection from its delegation parent is cached per carrier class
         * and Prelude, and is used only while that Prelude still delegates
         * the carrier to the same parent object and the selection chain is
         * valid, so a rebound prototype binding is observed.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isPrimitiveCarrier(subject)",
                    "subject.getClass() == subjectClass",
                    "prelude == cachedPrelude",
                    "selection != null",
                    "boundParent(subjectClass, binding, selection)",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doPrimitive(
                LocalAccessor state,
                Object subject,
                ProtosMapValue cases,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("preludeOf(frame)") ProtosPrelude prelude,
                @Cached("subject.getClass()") Class<?> subjectClass,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("selectFromCarrierParent(subject, cachedPrelude)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("carrierBinding(subject, cachedPrelude)")
                        ProtosValueLookup.StructuralSelection binding,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, selection)") boolean frozenStandard) {
            if (frozen ? !frozenStandard : !isStandard(selection)) {
                return false;
            }
            state.setObject(bytecode, frame, new PreparedCaseOfCall(subject, cases, activation));
            return true;
        }

        /*
         * Shared object form for compatible Contexts: the subject Shape (proving no own caseOf)
         * and the owner-free inherited selection are cached; the actual owner is validated live
         * and the actual selected behavior at it is classified.
         */
        @Specialization(
                guards = {
                    "subject.usesObjectStorageForRuntime()",
                    "subjectShape.check(subject)",
                    "selection != null",
                    "home != null"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedObject(
                LocalAccessor state,
                ProtosObjectValue subject,
                ProtosMapValue cases,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Cached("subject.getShape()") Shape subjectShape,
                @Cached("withoutOwners(selectInherited(subject, subjectShape))")
                        ProtosValueLookup.StructuralSelection selection,
                @Bind("liveInheritedHomeOrNull(selection, subject)") ProtosObjectValue home) {
            if (!ProtosStandardObjectProtocol.isCanonicalStandardCaseOfSelection(
                    selection.readFrom(home), home)) {
                return false;
            }
            state.setObject(bytecode, frame, new PreparedCaseOfCall(subject, cases, activation));
            return true;
        }

        /*
         * Shared primitive carrier form: the carrier class, the owner-free Prelude binding that
         * delegates it (none for a Boolean, whose parent is the global Object) and the
         * owner-free caseOf selection from that parent are cached. The actual parent is
         * resolved from this invocation's Prelude and the actual owner is validated live.
         */
        @Specialization(
                guards = {
                    "isPrimitiveCarrier(subject)",
                    "subject.getClass() == subjectClass",
                    "selection != null",
                    "home != null"
                },
                limit = "3",
                excludeForUncached = true)
        public static boolean doSharedPrimitive(
                LocalAccessor state,
                Object subject,
                ProtosMapValue cases,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Bind("preludeOf(frame)") ProtosPrelude prelude,
                @Cached("subject.getClass()") Class<?> subjectClass,
                @Cached("withoutOwners(carrierBinding(subject, prelude))")
                        ProtosValueLookup.StructuralSelection binding,
                @Cached("withoutOwners(selectFromCarrierParent(subject, prelude))")
                        ProtosValueLookup.StructuralSelection selection,
                @Bind("liveCarrierHomeOrNull(subjectClass, binding, selection, prelude)")
                        ProtosObjectValue home) {
            if (!ProtosStandardObjectProtocol.isCanonicalStandardCaseOfSelection(
                    selection.readFrom(home), home)) {
                return false;
            }
            state.setObject(bytecode, frame, new PreparedCaseOfCall(subject, cases, activation));
            return true;
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue subject) {
            return ReadMember.liveInheritedHomeOrNull(shared, subject);
        }

        /*
         * boundParent on actual objects: a Boolean delegates to the global Object; an Integer or
         * Float carrier to the prototype its actual Prelude binding currently selects (an
         * absent binding never admits). Returns the actual caseOf owner, or null.
         */
        @NonIdempotent
        static ProtosObjectValue liveCarrierHomeOrNull(
                Class<?> subjectClass,
                ProtosValueLookup.StructuralSelection binding,
                ProtosValueLookup.StructuralSelection selection,
                ProtosPrelude prelude) {
            if (selection == null) {
                return null;
            }
            ProtosObjectValue parent = subjectClass == Boolean.class
                    ? ProtosObjectValue.rootObject()
                    : ProtosNumericSelectionNode.liveBoundPrototypeOrNull(prelude, binding);
            return parent == null ? null : selection.liveHomeOrNull(parent);
        }

        /*
         * Every other subject representation, and sites past the cached
         * limit: the complete ordinary selection. It replaces no cached
         * entry.
         */
        @Specialization
        @InliningCutoff
        public static boolean doGeneric(
                LocalAccessor state,
                Object subject,
                ProtosMapValue cases,
                ProtosActivation activation,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            if (!selectsStandard(subject, preludeOf(frame))) {
                return false;
            }
            state.setObject(bytecode, frame, new PreparedCaseOfCall(subject, cases, activation));
            return true;
        }

        /* A non-Map argument keeps the ordinary send, which signals its Error. */
        @Fallback
        public static boolean doOther(
                LocalAccessor state, Object subject, Object cases, Object activation) {
            return false;
        }

        /* The caller's Prelude is observed from the frame on each execution. */
        @NonIdempotent
        static ProtosPrelude preludeOf(VirtualFrame frame) {
            return ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
        }

        /*
         * Specialization time only: the structural selection of the Prelude
         * binding that delegates an Integer or Float carrier to its
         * prototype, as the standard numeric operator selection observes it;
         * null for a Boolean, whose parent is the fixed root Object.
         */
        static ProtosValueLookup.StructuralSelection carrierBinding(
                Object subject, ProtosPrelude prelude) {
            if (subject instanceof Boolean) {
                return null;
            }
            return ProtosNumericSelectionNode.selectBinding(
                    prelude,
                    subject instanceof Long
                            ? ProtosNumericSelectionNode.SMALL_INTEGER_BINDING
                            : ProtosNumericSelectionNode.FLOAT_BINDING);
        }

        /*
         * Whether the carrier's prototype binding still selects the origin
         * of the cached caseOf selection: a Boolean's parent is fixed;
         * otherwise the binding chain must be unchanged and bound to that
         * prototype. Reads one slot; invokes nothing.
         */
        @NonIdempotent
        static boolean boundParent(
                Class<?> subjectClass,
                ProtosValueLookup.StructuralSelection binding,
                ProtosValueLookup.StructuralSelection selection) {
            if (subjectClass == Boolean.class) {
                return selection.origin() == ProtosObjectValue.rootObject();
            }
            // An absent Integer or Float prototype binding never admits.
            return binding != null
                    && binding.isValid()
                    && binding.read() == selection.origin();
        }

        static boolean isPrimitiveCarrier(Object subject) {
            return subject instanceof Long
                    || subject instanceof Double
                    || subject instanceof Boolean;
        }

        static boolean hasSelectionParent(
                ProtosObjectValue subject,
                ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(subject, selection);
        }

        static boolean allOwnersFrozen(ProtosValueLookup.StructuralSelection selection) {
            return selection != null && selection.allOwnersFrozen();
        }

        static boolean isStandard(ProtosValueLookup.StructuralSelection selection) {
            return ProtosStandardObjectProtocol.isCanonicalStandardCaseOfSelection(
                    selection.read(), selection.home());
        }

        /* Specialization time only: the classification of an all-FROZEN chain. */
        static boolean frozenStandard(
                boolean frozen, ProtosValueLookup.StructuralSelection selection) {
            return frozen && isStandard(selection);
        }

        /* Specialization time only: null when the subject owns caseOf. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectInherited(
                ProtosObjectValue subject, Shape subjectShape) {
            if (!subject.usesObjectStorageForRuntime()
                    || ProtosValueLookup.hasProperty(subjectShape, "caseOf")) {
                return null;
            }
            Object parent = subject.parent().orElse(null);
            return parent == null ? null : ProtosValueLookup.selectStructural(parent, "caseOf");
        }

        /* Specialization time only: null without an observing Prelude. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectFromCarrierParent(
                Object subject, ProtosPrelude prelude) {
            if (prelude == null) {
                return null;
            }
            try {
                return ProtosValueLookup.delegationParent(subject, prelude)
                        .map(parent -> ProtosValueLookup.selectStructural(parent, "caseOf"))
                        .orElse(null);
            } catch (RuntimeException unavailable) {
                return null;
            }
        }

        @TruffleBoundary
        static boolean selectsStandard(Object subject, ProtosPrelude prelude) {
            try {
                return ProtosValueLookup.lookup(subject, "caseOf", prelude)
                        .map(found -> ProtosStandardObjectProtocol
                                .isCanonicalStandardCaseOfSelection(found.value(), found.home()))
                        .orElse(false);
            } catch (UnsupportedOperationException unsupportedRepresentation) {
                return false;
            }
        }
    }

    /**
     * The matcher of the current caseOf association, read directly from the
     * observed snapshot. A source root sends it {@code match} through
     * {@code GetMethod} and {@code CallUnaryMethod}; no call request is
     * prepared.
     */
    @Operation
    public static final class StructuredMatcher {
        @Specialization
        public static Object caseOf(PreparedCaseOfCall prepared) {
            return prepared.currentMatcher();
        }

    }

    /**
     * The action committed by a caseOf selection. With no successful matcher
     * the ordinary no-selection Error is signalled here.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class CaseOfSelectedAction {
        @Specialization
        public static Object perform(PreparedCaseOfCall prepared) {
            return prepared.selectedAction();
        }
    }

    /** Whether a caseOf matcher has succeeded, committing its action. */
    @Operation
    public static final class CaseOfCommitted {
        @Specialization
        public static boolean perform(PreparedCaseOfCall prepared) {
            return prepared.committed();
        }
    }

    /**
     * Whether the committed caseOf action receives exactly {@code count}
     * consumed captures.
     */
    @Operation
    @ConstantOperand(type = int.class, name = "count")
    public static final class CaseOfSelectedCaptureCount {
        @Specialization
        public static boolean perform(int count, PreparedCaseOfCall prepared) {
            return prepared.selectedCaptureCount() == count;
        }
    }

    /**
     * The consumed capture at {@code position} of a committed caseOf action
     * whose capture count the emitted code has already established.
     */
    @Operation
    @ConstantOperand(type = int.class, name = "position")
    public static final class CaseOfSelectedCapture {
        @Specialization
        public static Object perform(int position, PreparedCaseOfCall prepared) {
            return prepared.selectedCapture(position);
        }
    }

    /**
     * Whether the committed caseOf {@code action} is exactly the Closure
     * {@code retained} that this root created for a written case entry, and
     * invoking it would run that Closure's own source body through the
     * canonical standard Closure call: so that body, emitted in this root by
     * the compiler, may run in its place, binding exactly the {@code count}
     * captures its fixed parameters receive. It never invokes anything and
     * signals nothing; a false answer keeps the ordinary invocation.
     *
     * <p>The Closure definition is final, so identity with the retained
     * value proves the emitted source definition. The canonical {@code call}
     * selection is the established one of the nilary call site: a cached
     * Shape proves only the presence of a local {@code call} slot, whose
     * value is checked on every execution.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = int.class, name = "count")
    public static final class IsInlineCaseAction {
        @Specialization(
                guards = {
                    "action == retained",
                    "isSourceFunction(retained)",
                    "!retained.isPublishedWithoutPhysicalPlanForRuntime()",
                    "cachedShape.check(retained)"
                },
                limit = "2")
        public static boolean doCached(
                int count,
                PreparedCaseOfCall prepared,
                ProtosClosureValue action,
                ProtosClosureValue retained,
                @Cached(value = "rootCallSelection()", allowUncached = true)
                        ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
                @Cached(value = "retained.getShape()", allowUncached = true)
                        Shape cachedShape,
                @Cached(value = "callSlotGetter(cachedShape)", allowUncached = true)
                        PropertyGetter cachedLocalCallGetter) {
            return prepared.selectedCaptureCount() == count
                    && ProtosFunctionCallDispatchers.hasCanonicalCallSelectionForShape(
                            retained, rootSelection, cachedShape, cachedLocalCallGetter);
        }

        /* Another committed action (a dynamic or reassociated one) is never inlined. */
        @Specialization(guards = "action != retained")
        public static boolean doDistinct(
                int count, PreparedCaseOfCall prepared, Object action, Object retained) {
            return false;
        }

        @Specialization(replaces = "doCached")
        public static boolean doGeneric(
                int count, PreparedCaseOfCall prepared, Object action, Object retained) {
            return action == retained
                    && prepared.selectedCaptureCount() == count
                    && retained instanceof ProtosClosureValue closure
                    && isSourceFunction(closure)
                    && !closure.isPublishedWithoutPhysicalPlanForRuntime()
                    && ProtosFunctionCallDispatchers.hasCanonicalCallSelection(
                            closure, rootCallSelection());
        }

        static boolean isSourceFunction(ProtosClosureValue closure) {
            return ProtosFunctionCallDispatchers.CallNode.isSourceFunction(closure);
        }

        static ProtosStandardObjectProtocol.CanonicalRootCallSelection rootCallSelection() {
            return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
        }

        static PropertyGetter callSlotGetter(Shape shape) {
            return ProtosFunctionCallDispatchers.callSlotGetter(shape);
        }
    }

    /** The captures the committed caseOf action receives, in order. */
    @Operation
    public static final class CaseOfSelectedArguments {
        @Specialization
        public static Object[] perform(PreparedCaseOfCall prepared) {
            return prepared.selectedArguments();
        }
    }

    /** Whether {@code prepared} is the structured ObjectCall protocol. */
    @Operation
    public static final class IsStructuredObjectCall {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredObjectCall();
        }
    }

    /** Prepares the structured ObjectCall state; precondition {@code IsStructuredObjectCall}. */
    @Operation
    public static final class PrepareStructuredObjectCall {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredObjectCall();
        }
    }

    /** Whether {@code prepared} is the structured ImportCall protocol. */
    @Operation
    public static final class IsStructuredImportCall {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredImportCall();
        }
    }

    /** Prepares the structured ImportCall state; precondition {@code IsStructuredImportCall}. */
    @Operation
    public static final class PrepareStructuredImportCall {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredImportCall();
        }
    }

    /** Whether {@code prepared} is the structured Ensure protocol. */
    @Operation
    public static final class IsStructuredEnsure {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredEnsure();
        }
    }

    /** Prepares the structured Ensure state; precondition {@code IsStructuredEnsure}. */
    @Operation
    public static final class PrepareStructuredEnsure {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredEnsure();
        }
    }

    /** Whether {@code prepared} is the structured ForeignEach protocol. */
    @Operation
    public static final class IsStructuredForeignEach {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredForeignEach();
        }
    }

    /** Prepares the structured ForeignEach state; precondition {@code IsStructuredForeignEach}. */
    @Operation
    public static final class PrepareStructuredForeignEach {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredForeignEach();
        }
    }

    /** Whether {@code prepared} is the structured IdentityMapAtIfAbsent protocol. */
    @Operation
    public static final class IsStructuredIdentityMapAtIfAbsent {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredIdentityMapAtIfAbsent();
        }
    }

    /** Prepares the structured IdentityMapAtIfAbsent state; precondition {@code IsStructuredIdentityMapAtIfAbsent}. */
    @Operation
    public static final class PrepareStructuredIdentityMapAtIfAbsent {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredIdentityMapAtIfAbsent();
        }
    }

    /** Whether {@code prepared} is the structured MapMatch protocol. */
    @Operation
    public static final class IsStructuredMapMatch {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredMapMatch();
        }
    }

    /** Prepares the structured MapMatch state; precondition {@code IsStructuredMapMatch}. */
    @Operation
    public static final class PrepareStructuredMapMatch {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredMapMatch();
        }
    }

    /** Whether {@code prepared} is the structured MapReadLookup protocol. */
    @Operation
    public static final class IsStructuredMapReadLookup {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredMapReadLookup();
        }
    }

    /** Prepares the structured MapReadLookup state; precondition {@code IsStructuredMapReadLookup}. */
    @Operation
    public static final class PrepareStructuredMapReadLookup {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredMapReadLookup();
        }
    }

    /** Whether {@code prepared} is the structured MapAtPut protocol. */
    @Operation
    public static final class IsStructuredMapAtPut {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredMapAtPut();
        }
    }

    /** Prepares the structured MapAtPut state; precondition {@code IsStructuredMapAtPut}. */
    @Operation
    public static final class PrepareStructuredMapAtPut {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredMapAtPut();
        }
    }

    /** Whether {@code prepared} is the structured MapRemove protocol. */
    @Operation
    public static final class IsStructuredMapRemove {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredMapRemove();
        }
    }

    /** Prepares the structured MapRemove state; precondition {@code IsStructuredMapRemove}. */
    @Operation
    public static final class PrepareStructuredMapRemove {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredMapRemove();
        }
    }

    /** Whether {@code prepared} is the structured ErrorHandler protocol. */
    @Operation
    public static final class IsStructuredErrorHandler {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredErrorHandler();
        }
    }

    /** Prepares the structured ErrorHandler state; precondition {@code IsStructuredErrorHandler}. */
    @Operation
    public static final class PrepareStructuredErrorHandler {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.prepareStructuredErrorHandler();
        }
    }

    /** Whether the authenticated invocation owns the emitted local each protocol. */
    @Operation
    @ConstantOperand(type = ProtosBuiltinDeclaration.class, name = "declaration")
    public static final class IsStructuredLocalEach {
        @Specialization
        public static boolean perform(
                ProtosBuiltinDeclaration declaration,
                StructuredNativeInvocation prepared) {
            return switch (declaration) {
                case STANDARD_ARRAY_PROTOCOL_STANDARD_EACH,
                        STANDARD_BYTES_PROTOCOL_STANDARD_EACH,
                        STANDARD_STRING_PROTOCOL_STANDARD_EACH,
                        VECTOR_EACH,
                        MATRIX_EACH,
                        STANDARD_ENVIRONMENT_PROTOCOL_STANDARD_EACH,
                        STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH,
                        STANDARD_MAP_PROTOCOL_STANDARD_EACH
                        -> prepared.declaration() == declaration;
                default -> false;
            };
        }
    }

    /** Prepares exactly the local each protocol selected by the emitted constant. */
    @Operation
    @ConstantOperand(type = ProtosBuiltinDeclaration.class, name = "declaration")
    public static final class PrepareStructuredLocalEach {
        @Specialization
        public static Object perform(
                ProtosBuiltinDeclaration declaration,
                StructuredNativeInvocation prepared,
                @Cached TruffleString.CodePointLengthNode length) {
            if (prepared.declaration() != declaration) {
                throw new IllegalStateException(
                        "Mismatched structured local each declaration");
            }
            return switch (declaration) {
                case STANDARD_ARRAY_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredArrayEach();
                case STANDARD_BYTES_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredBytesEach();
                case STANDARD_STRING_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredStringEach(length);
                case VECTOR_EACH ->
                        prepared.prepareStructuredVectorEach();
                case MATRIX_EACH ->
                        prepared.prepareStructuredMatrixEach();
                case STANDARD_ENVIRONMENT_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredEnvironmentEach();
                case STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredIdentityMapEach();
                case STANDARD_MAP_PROTOCOL_STANDARD_EACH ->
                        prepared.prepareStructuredMapEach();
                default -> throw new IllegalStateException(
                        "Not a structured local each declaration");
            };
        }
    }

    /** Whether {@code prepared} is Array.match or a standard Closure loop, both driven as a child-outcome sequence. */
    @Operation
    public static final class IsStructuredChildOutcomeSequence {
        @Specialization
        public static boolean perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredArrayMatch() || prepared.isStructuredLoop();
        }
    }

    /** Prepares the admitted loop or Array.match; precondition {@code IsStructuredChildOutcomeSequence}. */
    @Operation
    public static final class PrepareStructuredChildOutcomeSequence {
        @Specialization
        public static Object perform(StructuredNativeInvocation prepared) {
            return prepared.isStructuredLoop()
                    ? prepared.prepareStructuredLoop()
                    : prepared.prepareStructuredArrayMatch();
        }
    }


    /*
     * I113: structured-protocol phases shared across protocols. Every
     * specialization is typed on a protocol's concrete final state carrier,
     * so each builder-emitted site can specialize on the actual iteration
     * state and delegate directly to its protocol method. No phase spans a guest call: each lowered guest
     * child invocation still sits between two of these instructions.
     */

    /**
     * A structured protocol state query, by the builder-fixed phase:
     * {@code STEP} whether it has a further position, requirement or
     * lifecycle release step; {@code CHILD} whether its optional guest child
     * (callback, matcher or fallback) must run; {@code EQUALITY} whether a Map
     * protocol needs its guest equality call. A protocol takes only the
     * phases it has.
     */
    @Operation
    @ConstantOperand(type = ProtosStructuredPhase.class, name = "phase")
    public static final class StructuredHasNext {
        @Specialization
        public static boolean loop(
                ProtosStructuredPhase phase,
                PreparedLoopCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean arrayEach(
                ProtosStructuredPhase phase,
                PreparedArrayEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean valueEach(
                ProtosStructuredPhase phase,
                PreparedValueEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean bytesEach(
                ProtosStructuredPhase phase,
                PreparedBytesEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean environmentEach(
                ProtosStructuredPhase phase,
                PreparedEnvironmentEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean identityMapEach(
                ProtosStructuredPhase phase,
                PreparedIdentityMapEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean mapEach(
                ProtosStructuredPhase phase,
                PreparedMapEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean arrayMatch(
                ProtosStructuredPhase phase,
                PreparedArrayMatchCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean foreignEach(
                ProtosStructuredPhase phase,
                ProtosForeignEachCall prepared) {
            return prepared.hasNext();
        }

        @Specialization
        public static boolean mapMatch(ProtosStructuredPhase phase, PreparedMapMatchCall prepared) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                return prepared.needsEquality();
            }
            return phase == ProtosStructuredPhase.CHILD
                    ? prepared.hasChildMatcher()
                    : prepared.hasRequirement();
        }

        @Specialization
        public static boolean ioRelease(
                ProtosStructuredPhase phase,
                ProtosIoReleaseCPrimeExecution.Sequence sequence) {
            return sequence.hasNextStep();
        }

        @Specialization
        public static boolean booleanCall(
                ProtosStructuredPhase phase,
                PreparedBooleanCall prepared) {
            return prepared.hasCallback();
        }

        @Specialization
        public static boolean caseOf(ProtosStructuredPhase phase, PreparedCaseOfCall prepared) {
            return prepared.needsMatcher();
        }

        @Specialization
        public static boolean identityMapAtIfAbsent(
                ProtosStructuredPhase phase,
                PreparedIdentityMapAtIfAbsentCall prepared) {
            return prepared.needsFallback();
        }

        @Specialization
        public static boolean mapReadLookup(
                ProtosStructuredPhase phase,
                PreparedMapReadLookupCall prepared) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                return prepared.needsEquality();
            }
            return prepared.needsFallback();
        }

        @Specialization
        public static boolean mapInitialDefinition(
                ProtosStructuredPhase phase,
                PreparedMapInitialDefinition prepared) {
            return prepared.needsEquality();
        }

        @Specialization
        public static boolean mapAtPut(ProtosStructuredPhase phase, PreparedMapAtPutCall prepared) {
            return prepared.needsEquality();
        }

        @Specialization
        public static boolean mapRemove(
                ProtosStructuredPhase phase,
                PreparedMapRemoveCall prepared) {
            return prepared.needsEquality();
        }
    }

    /**
     * Prepares a structured protocol's guest child call, by the builder-fixed
     * phase: {@code CHILD} the primary child (Boolean callback, caseOf
     * matcher, current each/match element, fallback, child matcher,
     * Object/import child, handler or ensure body, while condition);
     * {@code SECONDARY_CHILD} the selected caseOf action, ensure cleanup or
     * while body; {@code HASH}/{@code EQUALITY} a Map protocol's guest hash or
     * equality call. A protocol takes only the phases it has.
     */
    @Operation
    @ConstantOperand(type = ProtosStructuredPhase.class, name = "phase")
    public static final class StructuredPrepareChildCall {
        @Specialization(guards = "prepared.isString()")
        public static ProtosCallRequest stringEach(ProtosStructuredPhase phase,
                PreparedValueEachCall prepared, @Cached TruffleString.SubstringNode substring) {
            return prepared.prepareCurrent(substring);
        }

        @Specialization
        public static ProtosCallRequest loop(
                ProtosStructuredPhase phase,
                PreparedLoopCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest booleanCall(
                ProtosStructuredPhase phase,
                PreparedBooleanCall prepared) {
            return prepared.prepareCallback();
        }

        @Specialization
        public static ProtosCallRequest caseOf(
                ProtosStructuredPhase phase,
                PreparedCaseOfCall prepared) {
            return phase == ProtosStructuredPhase.SECONDARY_CHILD
                    ? prepared.prepareSelectedAction()
                    : prepared.prepareMatcher();
        }

        @Specialization
        public static ProtosCallRequest arrayMatch(
                ProtosStructuredPhase phase,
                PreparedArrayMatchCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest arrayEach(
                ProtosStructuredPhase phase,
                PreparedArrayEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization(guards = "!prepared.isString()")
        public static ProtosCallRequest valueEach(
                ProtosStructuredPhase phase,
                PreparedValueEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest bytesEach(
                ProtosStructuredPhase phase,
                PreparedBytesEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest environmentEach(
                ProtosStructuredPhase phase,
                PreparedEnvironmentEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest identityMapEach(
                ProtosStructuredPhase phase,
                PreparedIdentityMapEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest mapEach(
                ProtosStructuredPhase phase,
                PreparedMapEachCall prepared) {
            return prepared.prepareCurrent();
        }

        @Specialization
        public static ProtosCallRequest foreignEach(
                ProtosStructuredPhase phase,
                ProtosForeignEachCall prepared) {
            return ProtosCallRequest.call(
                    prepared.callback(), new Object[] {prepared.current()}, prepared.activation());
        }

        @Specialization
        public static ProtosCallRequest identityMapAtIfAbsent(
                ProtosStructuredPhase phase,
                PreparedIdentityMapAtIfAbsentCall prepared) {
            return prepared.prepareFallback();
        }

        @Specialization
        public static ProtosCallRequest mapReadLookup(
                ProtosStructuredPhase phase,
                PreparedMapReadLookupCall prepared) {
            if (phase == ProtosStructuredPhase.HASH) {
                return prepared.prepareHash();
            }
            if (phase == ProtosStructuredPhase.EQUALITY) {
                return prepared.prepareEquality();
            }
            return prepared.prepareFallback();
        }

        @Specialization
        public static ProtosCallRequest mapMatch(
                ProtosStructuredPhase phase,
                PreparedMapMatchCall prepared) {
            if (phase == ProtosStructuredPhase.HASH) {
                return prepared.prepareHash();
            }
            if (phase == ProtosStructuredPhase.EQUALITY) {
                return prepared.prepareEquality();
            }
            return prepared.prepareChildMatcher();
        }

        @Specialization
        public static ProtosCallRequest standardObject(
                ProtosStructuredPhase phase,
                PreparedStandardObjectCall prepared) {
            return prepared.child();
        }

        @Specialization
        public static ProtosPreparedCalls.ModuleInitializationCall standardImport(
                ProtosStructuredPhase phase,
                PreparedStandardImportCall prepared) {
            return prepared.child();
        }

        @Specialization
        public static ProtosCallRequest errorHandler(
                ProtosStructuredPhase phase,
                PreparedErrorHandlerCall prepared) {
            return prepared.body();
        }

        @Specialization
        public static ProtosCallRequest ensure(
                ProtosStructuredPhase phase,
                PreparedEnsureCall prepared) {
            return phase == ProtosStructuredPhase.SECONDARY_CHILD
                    ? prepared.cleanup()
                    : prepared.body();
        }

        @Specialization
        public static ProtosCallRequest mapInitialDefinition(
                ProtosStructuredPhase phase,
                PreparedMapInitialDefinition prepared) {
            return phase == ProtosStructuredPhase.EQUALITY
                    ? prepared.prepareEquality()
                    : prepared.prepareHash();
        }

        @Specialization
        public static ProtosCallRequest mapAtPut(
                ProtosStructuredPhase phase,
                PreparedMapAtPutCall prepared) {
            return phase == ProtosStructuredPhase.EQUALITY
                    ? prepared.prepareEquality()
                    : prepared.prepareHash();
        }

        @Specialization
        public static ProtosCallRequest mapRemove(
                ProtosStructuredPhase phase,
                PreparedMapRemoveCall prepared) {
            return phase == ProtosStructuredPhase.EQUALITY
                    ? prepared.prepareEquality()
                    : prepared.prepareHash();
        }
    }


    /**
     * The query key of a prepared Map protocol: the receiver of both its
     * {@code hash} and its {@code ==} send.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class StructuredComparisonKey {
        @Specialization
        public static Object mapInitialDefinition(PreparedMapInitialDefinition prepared) {
            return prepared.comparisonKey();
        }

        @Specialization
        public static Object mapReadLookup(PreparedMapReadLookupCall prepared) {
            return prepared.comparisonKey();
        }

        @Specialization
        public static Object mapAtPut(PreparedMapAtPutCall prepared) {
            return prepared.comparisonKey();
        }

        @Specialization
        public static Object mapRemove(PreparedMapRemoveCall prepared) {
            return prepared.comparisonKey();
        }

        @Specialization
        public static Object mapMatch(PreparedMapMatchCall prepared) {
            return prepared.comparisonKey();
        }
    }

    /**
     * The representative key of a prepared Map protocol's current candidate:
     * the argument of its {@code ==} send. Its recorded hash is reused.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class StructuredComparisonCandidate {
        @Specialization
        public static Object mapInitialDefinition(PreparedMapInitialDefinition prepared) {
            return prepared.candidateKey();
        }

        @Specialization
        public static Object mapReadLookup(PreparedMapReadLookupCall prepared) {
            return prepared.candidateKey();
        }

        @Specialization
        public static Object mapAtPut(PreparedMapAtPutCall prepared) {
            return prepared.candidateKey();
        }

        @Specialization
        public static Object mapRemove(PreparedMapRemoveCall prepared) {
            return prepared.candidateKey();
        }

        @Specialization
        public static Object mapMatch(PreparedMapMatchCall prepared) {
            return prepared.candidateKey();
        }
    }

    /**
     * The exact semantic caller retained by a prepared Map protocol, never
     * the physical structured-root frame's activation.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class StructuredComparisonCaller {
        @Specialization
        public static ProtosActivation mapInitialDefinition(PreparedMapInitialDefinition prepared) {
            return prepared.comparisonCaller();
        }

        @Specialization
        public static ProtosActivation mapReadLookup(PreparedMapReadLookupCall prepared) {
            return prepared.comparisonCaller();
        }

        @Specialization
        public static ProtosActivation mapAtPut(PreparedMapAtPutCall prepared) {
            return prepared.comparisonCaller();
        }

        @Specialization
        public static ProtosActivation mapRemove(PreparedMapRemoveCall prepared) {
            return prepared.comparisonCaller();
        }

        @Specialization
        public static ProtosActivation mapMatch(PreparedMapMatchCall prepared) {
            return prepared.comparisonCaller();
        }
    }

    /**
     * Attempts a Map protocol's key {@code hash} ({@code HASH} phase) or
     * {@code ==} ({@code EQUALITY} phase) directly, without a guest call.
     *
     * <p>The operation is admitted only when the behavior actually selected
     * for the phase's selector on the query key, under the Prelude of the
     * prepared protocol's exact semantic caller, is a standard behavior:
     * the root Object, Number or String hash at its standard home and for
     * its receiver domain ({@link ProtosStandardHashSupport}), or the
     * standard Number equality at the Prelude's Number prototype
     * ({@link ProtosStandardNumberEqualityProtocol}). Then the exact result
     * of that behavior, a semantic Integer hash or a canonical Boolean, is
     * stored in {@code result} and the operation answers true; the
     * protocol's acceptance validates and consumes it exactly as an invoked
     * result. The answer is the admission, never the guest equality result.
     *
     * <p>Any other selection, including a copied or rebound standard body
     * and the source Object equality, answers false without invoking
     * anything, storing anything or changing the prepared state; the
     * lowering then prepares and dispatches the ordinary send. The
     * {@code argument} operand is the candidate key in the {@code EQUALITY}
     * phase and is ignored in the {@code HASH} phase.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = ProtosStructuredPhase.class, name = "phase")
    @ConstantOperand(type = LocalAccessor.class, name = "result")
    public static final class StructuredTryStandardKeyOperation {
        @Specialization
        public static boolean doString(ProtosStructuredPhase phase, LocalAccessor result,
                ProtosStringValue receiver, Object argument, ProtosActivation caller,
                @Bind VirtualFrame frame, @Bind BytecodeNode bytecode,
                @Shared("selection") @Cached StandardKeySelectionNode selection,
                @Cached TruffleString.HashCodeNode hash, @Cached TruffleString.EqualNode equal) {
            if (!selection.execute(selector(phase), receiver, caller.preludeOrNullForRuntime())) {
                return false;
            }
            if (phase == ProtosStructuredPhase.HASH) {
                result.setLong(bytecode, frame, ProtosStandardHashSupport.stringHash(receiver, hash));
            } else {
                result.setBoolean(bytecode, frame, argument instanceof ProtosStringValue string
                        && equal.execute(receiver.textForRuntime(), string.textForRuntime(), ProtosStringValue.UTF_32));
            }
            return true;
        }

        /* A SmallInteger key: its standard hash is the key itself. */
        @Specialization
        public static boolean doLong(
                ProtosStructuredPhase phase,
                LocalAccessor result,
                long receiver,
                Object argument,
                ProtosActivation caller,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Shared("selection") @Cached StandardKeySelectionNode selection) {
            ProtosPrelude prelude = caller.preludeOrNullForRuntime();
            if (!selection.execute(selector(phase), receiver, prelude)) {
                return false;
            }
            if (phase == ProtosStructuredPhase.HASH) {
                result.setLong(bytecode, frame, receiver);
            } else if (argument instanceof Long other) {
                result.setBoolean(bytecode, frame, receiver == other.longValue());
            } else {
                result.setBoolean(bytecode, frame,
                        ProtosRichCompareEqNode.standardEquals(receiver, argument));
            }
            return true;
        }

        /* A Float key: the shared Float normal hash; binary64 equality between Floats. */
        @Specialization
        public static boolean doDouble(
                ProtosStructuredPhase phase,
                LocalAccessor result,
                double receiver,
                Object argument,
                ProtosActivation caller,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Shared("selection") @Cached StandardKeySelectionNode selection) {
            ProtosPrelude prelude = caller.preludeOrNullForRuntime();
            if (!selection.execute(selector(phase), receiver, prelude)) {
                return false;
            }
            if (phase == ProtosStructuredPhase.HASH) {
                result.setObject(bytecode, frame,
                        ProtosCurrentNumericRelations.floatNormalHash(receiver, prelude));
            } else if (argument instanceof Double other) {
                result.setBoolean(bytecode, frame, receiver == other.doubleValue());
            } else {
                result.setBoolean(bytecode, frame,
                        ProtosRichCompareEqNode.standardEquals(receiver, argument));
            }
            return true;
        }

        /*
         * Every other key representation. An admitted hash is computed by the
         * helper of the standard body the admission proved for the key's
         * domain; an admitted equality uses that domain's shared equality kernel.
         */
        @Specialization
        public static boolean doOther(
                ProtosStructuredPhase phase,
                LocalAccessor result,
                Object receiver,
                Object argument,
                ProtosActivation caller,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode,
                @Shared("selection") @Cached StandardKeySelectionNode selection) {
            ProtosPrelude prelude = caller.preludeOrNullForRuntime();
            if (!selection.execute(selector(phase), receiver, prelude)) {
                return false;
            }
            if (phase == ProtosStructuredPhase.HASH) {
                result.setObject(bytecode, frame, standardHash(receiver, prelude));
            } else {
                result.setBoolean(bytecode, frame,
                        ProtosRichCompareEqNode.standardEquals(receiver, argument));
            }
            return true;
        }

        static String selector(ProtosStructuredPhase phase) {
            return phase == ProtosStructuredPhase.HASH
                    ? ProtosStandardHashSupport.SELECTOR
                    : ProtosRichCompareEqNode.SELECTOR;
        }

        /* The result of the admitted standard hash for the key's domain. */
        static Object standardHash(Object receiver, ProtosPrelude prelude) {
            if (ProtosNumericValueSupport.isCurrentNumber(receiver)) {
                return numberHash(receiver, prelude);
            }
            if (receiver instanceof ProtosStringValue string) {
                return ProtosStandardHashSupport.stringHash(string);
            }
            return ProtosStandardHashSupport.objectHash(receiver);
        }

        /* Fraction, Complex and large Integer hashing stays off the compiled path. */
        @TruffleBoundary
        static Object numberHash(Object receiver, ProtosPrelude prelude) {
            return ProtosCurrentNumericRelations.normalHash(receiver, prelude);
        }
    }

    /*
     * Whether the behavior actually selected for a Map key {@code hash} or
     * {@code ==} on an evaluated receiver, under an explicitly supplied
     * observing Prelude, is a standard behavior whose result the structured
     * key operation computes directly. Nothing is invoked.
     *
     * Cached entries are keyed by the selector and the Prelude identity, and
     * guarded by the structural selection of the selector from the
     * receiver's actual delegation origin: the FROZEN SmallInteger, Float or
     * String binding's prototype of that Prelude for a primitive or String
     * key, root Object for a Boolean or null key, and the direct parent of an
     * ordinary object key that does not own the slot (its Shape proves it
     * owns none). A structural change anywhere along the chain misses the
     * entry. An all-FROZEN chain caches its classification; a mutable chain
     * re-reads and classifies the selected slot on every execution, so an
     * in-place reassignment that keeps every Shape is observed.
     *
     * Every other receiver, and sites past the cached limits, use the
     * complete ordinary lookup, which replaces no cached entry.
     */
    @GenerateUncached
    @GenerateInline(false)
    abstract static class StandardKeySelectionNode extends Node {
        static final String SMALL_INTEGER_BINDING = ProtosNumericSelectionNode.SMALL_INTEGER_BINDING;
        static final String FLOAT_BINDING = ProtosNumericSelectionNode.FLOAT_BINDING;
        static final String STRING_BINDING = "String";

        abstract boolean execute(String selector, Object receiver, ProtosPrelude prelude);

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "selector == cachedSelector",
                    "prelude == cachedPrelude",
                    "selection != null",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doLong(
                String selector,
                long receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("selectFromBinding(cachedPrelude, SMALL_INTEGER_BINDING, cachedSelector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)")
                        boolean frozenStandard) {
            return frozen
                    ? frozenStandard
                    : standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude, null);
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "selector == cachedSelector",
                    "prelude == cachedPrelude",
                    "selection != null",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doDouble(
                String selector,
                double receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("selectFromBinding(cachedPrelude, FLOAT_BINDING, cachedSelector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)")
                        boolean frozenStandard) {
            return frozen
                    ? frozenStandard
                    : standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude, null);
        }

        @Specialization(
                guards = {
                    "isSingleContext()",
                    "selector == cachedSelector",
                    "prelude == cachedPrelude",
                    "selection != null",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doString(
                String selector,
                ProtosStringValue receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("selectFromBinding(cachedPrelude, STRING_BINDING, cachedSelector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)")
                        boolean frozenStandard,
                @Cached("rootEqualityCall(cachedSelector)")
                        ProtosValueLookup.StructuralSelection equalityCall) {
            return frozen
                    ? frozenStandard
                    : standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude, equalityCall);
        }

        /* A Boolean or null key delegates directly to the fixed root Object. */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "isRootDelegated(receiver)",
                    "selector == cachedSelector",
                    "prelude == cachedPrelude",
                    "selection != null",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doRootDelegated(
                String selector,
                Object receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("selectFromRoot(cachedSelector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)")
                        boolean frozenStandard) {
            return frozen
                    ? frozenStandard
                    : standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude, null);
        }

        /*
         * An ordinary object key that does not own the selector: the
         * inherited selection is shared by every receiver with this Shape
         * and the same direct parent; its real owner is the selection home.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "receiver.usesObjectStorageForRuntime()",
                    "selector == cachedSelector",
                    "prelude == cachedPrelude",
                    "receiverShape.check(receiver)",
                    "selection != null",
                    "hasSelectionParent(receiver, selection)",
                    "frozen || selection.isValid()"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doObject(
                String selector,
                ProtosObjectValue receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("prelude") ProtosPrelude cachedPrelude,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("selectInherited(receiver, cachedSelector)")
                        ProtosValueLookup.StructuralSelection selection,
                @Cached("allOwnersFrozen(selection)") boolean frozen,
                @Cached("frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)")
                        boolean frozenStandard) {
            return frozen
                    ? frozenStandard
                    : standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude, null);
        }

        /*
         * PLAT084-C shared counterparts: the selector and owner-free structural facts are
         * cached; the actual current prototype (from the actual Prelude, the global Object or the
         * actual receiver's parent) is validated live, and the actual selected behavior at its
         * actual owner is classified by the existing standard classification. A structural
         * mismatch fails the guard; no Prelude, prototype, owner or classification is retained.
         */
        @Specialization(
                guards = {"selector == cachedSelector", "home != null"},
                limit = "3",
                excludeForUncached = true)
        static boolean doLongShared(
                String selector,
                long receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("withoutOwners(selectBinding(prelude, SMALL_INTEGER_BINDING))")
                        ProtosValueLookup.StructuralSelection binding,
                @Cached("withoutOwners(selectFromBinding(prelude, SMALL_INTEGER_BINDING, cachedSelector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("livePreludeHomeOrNull(prelude, binding, shared)")
                        ProtosObjectValue home) {
            return standardLive(cachedSelector, receiver, shared.readFrom(home), home, prelude, null);
        }

        @Specialization(
                guards = {"selector == cachedSelector", "home != null"},
                limit = "3",
                excludeForUncached = true)
        static boolean doDoubleShared(
                String selector,
                double receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("withoutOwners(selectBinding(prelude, FLOAT_BINDING))")
                        ProtosValueLookup.StructuralSelection binding,
                @Cached("withoutOwners(selectFromBinding(prelude, FLOAT_BINDING, cachedSelector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("livePreludeHomeOrNull(prelude, binding, shared)")
                        ProtosObjectValue home) {
            return standardLive(cachedSelector, receiver, shared.readFrom(home), home, prelude, null);
        }

        @Specialization(
                guards = {"selector == cachedSelector", "home != null"},
                limit = "3",
                excludeForUncached = true)
        static boolean doStringShared(
                String selector,
                ProtosStringValue receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("withoutOwners(selectBinding(prelude, STRING_BINDING))")
                        ProtosValueLookup.StructuralSelection binding,
                @Cached("withoutOwners(selectFromBinding(prelude, STRING_BINDING, cachedSelector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Cached("rootEqualityCall(cachedSelector)")
                        ProtosValueLookup.StructuralSelection equalityCall,
                @Bind("livePreludeHomeOrNull(prelude, binding, shared)")
                        ProtosObjectValue home) {
            return standardLive(cachedSelector, receiver, shared.readFrom(home), home, prelude, equalityCall);
        }

        @Specialization(
                guards = {"isRootDelegated(receiver)", "selector == cachedSelector", "home != null"},
                limit = "3",
                excludeForUncached = true)
        static boolean doRootDelegatedShared(
                String selector,
                Object receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("withoutOwners(selectFromRoot(cachedSelector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("liveRootHomeOrNull(shared)")
                        ProtosObjectValue home) {
            return standardLive(cachedSelector, receiver, shared.readFrom(home), home, prelude, null);
        }

        @Specialization(
                guards = {
                    "receiver.usesObjectStorageForRuntime()",
                    "selector == cachedSelector",
                    "receiverShape.check(receiver)",
                    "home != null"
                },
                limit = "3",
                excludeForUncached = true)
        static boolean doObjectShared(
                String selector,
                ProtosObjectValue receiver,
                ProtosPrelude prelude,
                @Cached("selector") String cachedSelector,
                @Cached("receiver.getShape()") Shape receiverShape,
                @Cached("withoutOwners(selectInherited(receiver, cachedSelector))")
                        ProtosValueLookup.StructuralSelection shared,
                @Bind("liveInheritedHomeOrNull(shared, receiver)")
                        ProtosObjectValue home) {
            return standardLive(cachedSelector, receiver, shared.readFrom(home), home, prelude, null);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        @NonIdempotent
        static ProtosObjectValue liveRootHomeOrNull(ProtosValueLookup.StructuralSelection shared) {
            return ProtosNumericSelectionNode.liveHomeOrNull(shared, ProtosObjectValue.rootObject());
        }

        static ProtosObjectValue livePreludeHomeOrNull(
                ProtosPrelude prelude,
                ProtosValueLookup.StructuralSelection binding,
                ProtosValueLookup.StructuralSelection shared) {
            return ProtosNumericSelectionNode.livePreludeHomeOrNull(prelude, binding, shared);
        }

        static ProtosValueLookup.StructuralSelection selectBinding(
                ProtosPrelude prelude, String name) {
            return ProtosNumericSelectionNode.selectBinding(prelude, name);
        }

        static ProtosValueLookup.StructuralSelection withoutOwners(
                ProtosValueLookup.StructuralSelection selection) {
            return ReadMember.withoutOwners(selection);
        }

        static ProtosObjectValue liveInheritedHomeOrNull(
                ProtosValueLookup.StructuralSelection shared, ProtosObjectValue receiver) {
            return ReadMember.liveInheritedHomeOrNull(shared, receiver);
        }

        /*
         * The complete selection, separate from the cached entries and
         * replacing none of them.
         */
        @Specialization
        @InliningCutoff
        static boolean doGeneric(String selector, Object receiver, ProtosPrelude prelude) {
            return selectsStandard(selector, receiver, prelude);
        }

        static boolean isRootDelegated(Object receiver) {
            return receiver instanceof Boolean || receiver == ProtosNullValue.INSTANCE;
        }

        static boolean hasSelectionParent(
                ProtosObjectValue receiver, ProtosValueLookup.StructuralSelection selection) {
            return ProtosValueLookup.hasSelectionParent(receiver, selection);
        }

        static boolean allOwnersFrozen(ProtosValueLookup.StructuralSelection selection) {
            return selection != null && selection.allOwnersFrozen();
        }

        /* Specialization time only: the classification of an all-FROZEN chain. */
        static boolean frozenStandard(
                boolean frozen,
                String selector,
                Object receiver,
                ProtosValueLookup.StructuralSelection selection,
                ProtosPrelude prelude) {
            return frozen
                    && selection.isValid()
                    && standard(selector, receiver, selection, prelude);
        }

        /* The current selected slot value and owner, classified; requires a valid selection. */
        static boolean standard(
                String selector,
                Object receiver,
                ProtosValueLookup.StructuralSelection selection,
                ProtosPrelude prelude) {
            return standard(selector, receiver, selection.read(), selection.home(), prelude);
        }

        /* Installation or uncached semantic lookup only. */
        static boolean standard(
                String selector,
                Object receiver,
                Object behavior,
                ProtosObjectValue home,
                ProtosPrelude prelude) {
            if (ProtosRichCompareEqNode.SELECTOR.equals(selector)
                    && receiver instanceof ProtosStringValue) {
                return ProtosNumericSelectionNode.standardStringEquality(receiver, behavior, home, prelude);
            }
            return standardLive(selector, receiver, behavior, home, prelude, null);
        }

        static boolean standardLive(
                String selector,
                Object receiver,
                Object behavior,
                ProtosObjectValue home,
                ProtosPrelude prelude,
                ProtosValueLookup.StructuralSelection equalityCall) {
            if (ProtosStandardHashSupport.SELECTOR.equals(selector)) {
                return ProtosStandardHashSupport.isCanonicalStandardHashSelection(
                        receiver, behavior, home, prelude);
            }
            return ProtosRichCompareEqNode.SELECTOR.equals(selector)
                    && ((receiver instanceof ProtosStringValue
                            && ProtosNumericSelectionNode.standardLive(
                                    selector, receiver, behavior, home, prelude, equalityCall))
                        || (ProtosNumericValueSupport.isCurrentNumber(receiver)
                            && ProtosStandardNumberEqualityProtocol.isCanonicalStandardEqualitySelection(
                                    behavior, home, prelude)));
        }

        static ProtosValueLookup.StructuralSelection rootEqualityCall(String selector) {
            return ProtosNumericSelectionNode.rootEqualityCall(selector);
        }

        /*
         * Specialization time only: the selection of {@code selector} from the
         * prototype of the Prelude's own FROZEN binding {@code name}, exactly
         * as the standard numeric operator selection observes it; null when
         * the Prelude is absent or the binding is not FROZEN.
         */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectFromBinding(
                ProtosPrelude prelude, String name, String selector) {
            ProtosObjectValue prototype = ProtosNumericSelectionNode.frozenBoundPrototype(
                    ProtosNumericSelectionNode.selectBinding(prelude, name));
            return prototype == null
                    ? null
                    : ProtosValueLookup.selectStructural(prototype, selector);
        }

        /* Specialization time only. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectFromRoot(String selector) {
            return ProtosValueLookup.selectStructural(ProtosObjectValue.rootObject(), selector);
        }

        /* Specialization time only: null when the receiver owns the slot. */
        @TruffleBoundary
        static ProtosValueLookup.StructuralSelection selectInherited(
                ProtosObjectValue receiver, String selector) {
            return ProtosValueLookup.selectInheritedStructural(receiver, selector);
        }

        /*
         * The complete selection, observed without invoking anything. A
         * missing or unsupported selection is not standard: the ordinary
         * send then raises its own Error.
         */
        @TruffleBoundary
        static boolean selectsStandard(String selector, Object receiver, ProtosPrelude prelude) {
            if (prelude == null) {
                return false;
            }
            try {
                return ProtosValueLookup.lookup(receiver, selector, prelude)
                        .map(found -> standard(
                                selector, receiver, found.value(), found.home(), prelude))
                        .orElse(false);
            } catch (IllegalStateException | UnsupportedOperationException unavailable) {
                return false;
            }
        }
    }

    /**
     * Accepts the result of a structured protocol's guest child, by the
     * builder-fixed phase: {@code CHILD} the matcher or lower outcome;
     * {@code HASH}/{@code EQUALITY} a Map protocol's guest hash or equality
     * result.
     */
    @Operation
    @ConstantOperand(type = ProtosStructuredPhase.class, name = "phase")
    public static final class StructuredAcceptChildOutcome {
        @Specialization
        public static void loop(
                ProtosStructuredPhase phase,
                PreparedLoopCall prepared,
                Object outcome) {
            prepared.acceptCurrent(outcome);
        }

        @Specialization
        public static void caseOf(
                ProtosStructuredPhase phase,
                PreparedCaseOfCall prepared,
                Object outcome) {
            prepared.acceptMatcher(outcome);
        }

        @Specialization
        public static void arrayMatch(
                ProtosStructuredPhase phase,
                PreparedArrayMatchCall prepared,
                Object outcome) {
            prepared.acceptCurrent(outcome);
        }

        @Specialization
        public static void mapMatch(
                ProtosStructuredPhase phase,
                PreparedMapMatchCall prepared,
                Object outcome) {
            if (phase == ProtosStructuredPhase.HASH) {
                prepared.acceptHash(outcome);
                return;
            }
            if (phase == ProtosStructuredPhase.EQUALITY) {
                prepared.acceptEquality(outcome);
                return;
            }
            prepared.acceptChildOutcome(outcome);
        }

        @Specialization
        public static void ioRelease(
                ProtosStructuredPhase phase,
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                Object outcome) {
            if (!(outcome
                    instanceof ProtosIoReleaseCPrimeExecution.LowerOutcome
                            lowerOutcome)) {
                throw new IllegalStateException(
                        "lifecycle release C-prime lower wait produced an invalid carrier");
            }
            sequence.applyOutcome(lowerOutcome);
        }

        @Specialization
        public static void mapReadLookup(
                ProtosStructuredPhase phase,
                PreparedMapReadLookupCall prepared,
                Object outcome) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                prepared.acceptEquality(outcome);
            } else {
                prepared.acceptHash(outcome);
            }
        }

        @Specialization
        public static void mapInitialDefinition(
                ProtosStructuredPhase phase,
                PreparedMapInitialDefinition prepared,
                Object outcome) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                prepared.acceptEquality(outcome);
            } else {
                prepared.acceptHash(outcome);
            }
        }

        @Specialization
        public static void mapAtPut(
                ProtosStructuredPhase phase,
                PreparedMapAtPutCall prepared,
                Object outcome) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                prepared.acceptEquality(outcome);
            } else {
                prepared.acceptHash(outcome);
            }
        }

        @Specialization
        public static void mapRemove(
                ProtosStructuredPhase phase,
                PreparedMapRemoveCall prepared,
                Object outcome) {
            if (phase == ProtosStructuredPhase.EQUALITY) {
                prepared.acceptEquality(outcome);
            } else {
                prepared.acceptHash(outcome);
            }
        }
    }

    /** Produces the protocol's result from its last guest child result. */
    @Operation
    public static final class StructuredFinishWithChildResult {
        @Specialization
        public static Object booleanCall(PreparedBooleanCall prepared, Object result) {
            return prepared.finishCallback(result);
        }

        @Specialization
        public static Object identityMapAtIfAbsent(PreparedIdentityMapAtIfAbsentCall prepared, Object result) {
            return prepared.finishFallback(result);
        }

        @Specialization
        public static Object mapReadLookup(PreparedMapReadLookupCall prepared, Object result) {
            return prepared.finishFallback(result);
        }

        @Specialization
        public static Object standardObject(PreparedStandardObjectCall prepared, Object result) {
            return prepared.finish(result);
        }

        @Specialization
        public static Object standardImport(PreparedStandardImportCall prepared, Object result) {
            return prepared.finish(result);
        }
    }

    /** Produces the protocol's result without a further guest child result. */
    @Operation
    public static final class StructuredFinish {
        @Specialization
        public static Object loop(PreparedLoopCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object arrayEach(PreparedArrayEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object valueEach(PreparedValueEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object bytesEach(PreparedBytesEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object environmentEach(PreparedEnvironmentEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object identityMapEach(PreparedIdentityMapEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object mapEach(PreparedMapEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object arrayMatch(
                PreparedArrayMatchCall prepared,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            return prepared.finish(fromArray);
        }

        @Specialization
        public static Object foreignEach(ProtosForeignEachCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object identityMapAtIfAbsent(PreparedIdentityMapAtIfAbsentCall prepared) {
            return prepared.finishPresent();
        }

        @Specialization
        public static Object mapMatch(
                PreparedMapMatchCall prepared,
                @Exclusive @Cached ProtosArrayValue.FromArrayNode fromArray) {
            return prepared.finish(fromArray);
        }

        @Specialization
        public static Object mapReadLookup(PreparedMapReadLookupCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object mapAtPut(PreparedMapAtPutCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object mapRemove(PreparedMapRemoveCall prepared) {
            return prepared.finish();
        }

        @Specialization
        public static Object booleanCall(PreparedBooleanCall prepared) {
            return prepared.immediateResult();
        }

        @Specialization
        public static Object ioRelease(ProtosIoReleaseCPrimeExecution.Sequence sequence) {
            return sequence.finish();
        }
    }

    /**
     * A structured protocol state transition without a result, by the
     * builder-fixed phase: {@code STEP} the next each position or Map match
     * requirement, the end of a Map initial definition, or leaving an error
     * handler frame; {@code ENTER_COMPARISON}/{@code LEAVE_COMPARISON} a Map
     * protocol's guest comparison scope.
     */
    @Operation
    @ConstantOperand(type = ProtosStructuredPhase.class, name = "phase")
    public static final class StructuredAdvance {
        @Specialization
        public static void arrayEach(
                ProtosStructuredPhase phase,
                PreparedArrayEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void valueEach(
                ProtosStructuredPhase phase,
                PreparedValueEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void bytesEach(
                ProtosStructuredPhase phase,
                PreparedBytesEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void environmentEach(
                ProtosStructuredPhase phase,
                PreparedEnvironmentEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void identityMapEach(
                ProtosStructuredPhase phase,
                PreparedIdentityMapEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void mapEach(
                ProtosStructuredPhase phase,
                PreparedMapEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void foreignEach(
                ProtosStructuredPhase phase,
                ProtosForeignEachCall prepared) {
            prepared.advance();
        }

        @Specialization
        public static void mapMatch(ProtosStructuredPhase phase, PreparedMapMatchCall prepared) {
            if (phase == ProtosStructuredPhase.ENTER_COMPARISON) {
                prepared.enterComparison();
                return;
            }
            if (phase == ProtosStructuredPhase.LEAVE_COMPARISON) {
                prepared.leaveComparison();
                return;
            }
            prepared.finishRequirement();
        }

        @Specialization
        public static void mapInitialDefinition(
                ProtosStructuredPhase phase,
                PreparedMapInitialDefinition prepared) {
            if (phase == ProtosStructuredPhase.ENTER_COMPARISON) {
                prepared.enterComparison();
                return;
            }
            if (phase == ProtosStructuredPhase.LEAVE_COMPARISON) {
                prepared.leaveComparison();
                return;
            }
            prepared.finish();
        }

        @Specialization
        public static void errorHandler(
                ProtosStructuredPhase phase,
                PreparedErrorHandlerCall prepared) {
            prepared.leave();
        }

        @Specialization
        public static void mapReadLookup(
                ProtosStructuredPhase phase,
                PreparedMapReadLookupCall prepared) {
            if (phase == ProtosStructuredPhase.LEAVE_COMPARISON) {
                prepared.leaveComparison();
            } else {
                prepared.enterComparison();
            }
        }

        @Specialization
        public static void mapAtPut(ProtosStructuredPhase phase, PreparedMapAtPutCall prepared) {
            if (phase == ProtosStructuredPhase.LEAVE_COMPARISON) {
                prepared.leaveComparison();
            } else {
                prepared.enterComparison();
            }
        }

        @Specialization
        public static void mapRemove(ProtosStructuredPhase phase, PreparedMapRemoveCall prepared) {
            if (phase == ProtosStructuredPhase.LEAVE_COMPARISON) {
                prepared.leaveComparison();
            } else {
                prepared.enterComparison();
            }
        }
    }

    // ---- PLAT044 B′ inline literal callback (PERF026-B1) ----------------------------
    //
    // After ordinary selection and PLAT043 preparation, an eligible immediate
    // literal callback runs its body inline in this root under the prepared
    // child's own fresh activation (see CanonicalToBytecodeLowerer
    // #emitInlineLiteralCallback). Eligibility is owned by PreparedBooleanCall.


    // ---- PLAT057-B inline ordinary Closure-literal call (I096-A) ------------------
    //
    // An ordinary positional call (exact arity up to
    // CanonicalToBytecodeLowerer#MAX_INLINE_CLOSURE_CALL_ARGUMENTS) whose
    // receiver is the site's own staged Closure literal (I096-A), or a
    // binding with a candidate literal body (I096-B1),
    // is prepared through the PLAT044 B′ carrier seam (one ordinary
    // call selection) and admitted only when the carrier's effective body
    // target is that literal's own plan target with an unobservable
    // ReturnHome (see CanonicalToBytecodeLowerer#emitInlineClosureLiteralCall).


    /**
     * the single validation of a canonical control condition
     * (ifTrue, ifFalse, ifTrueIfFalse and the standard loops). It accepts
     * exactly canonical {@code true} or {@code false} and yields the
     * primitive decision {@code value == polarity}, so the lowering inverts
     * ifFalse and the false-polarity loops without a {@code not()} send. Any
     * other value (no truthiness, no Future await/adoption) signals the
     * fresh standard Error; the exact activation is resolved only on that
     * error path, so the success path allocates nothing.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = boolean.class, name = "polarity")
    public static final class CanonicalControlCondition {
        /* A guest Boolean is a Java boolean: it is consumed directly. */
        @Specialization
        public static boolean doBoolean(boolean polarity, boolean value) {
            return value == polarity;
        }

        @Fallback
        public static boolean doOther(
                boolean polarity,
                Object value,
                @Bind VirtualFrame frame) {
            throw ProtosFrameArguments.signalNewError(frame.getArguments());
        }
    }

    /**
     * whether a staged {@code not}/{@code and}/{@code or} receiver is
     * exactly canonical {@code true} or {@code false} (or the primitive
     * Boolean carrier of a native comparison), so the frozen standard
     * Boolean behavior is the one ordinary lookup selects. Any other
     * receiver keeps ordinary method selection. Sends nothing.
     */
    @Operation
    public static final class IsCanonicalBooleanOperand {
        @Specialization
        public static boolean doBoolean(boolean value) {
            return true;
        }

        @Fallback
        public static boolean doOther(Object value) {
            return false;
        }
    }

    /**
     * Whether ordinary lookup of a standard loop selector on a loop receiver
     * selects the standard Closure loop: the receiver is a semantic Closure
     * and has no nearer slot of that selector (every Closure delegates to the
     * standard Object, whose loop slots are frozen). Any other receiver keeps
     * ordinary selection. Sends nothing.
     */
    @Operation
    @ConstantOperand(type = String.class, name = "selector")
    public static final class IsStandardLoopReceiver {
        /*
         * while no Closure has its
         * own slot of this selector, the receiver kind is the whole guard. The
         * first such slot invalidates the Assumption and deoptimizes the site.
         */
        @Specialization(assumptions = "selectorAbsent", excludeForUncached = true)
        public static boolean doUnoverridden(
                String selector,
                ProtosClosureValue value,
                @Cached("closureLoopSelectorAbsent($node, selector)") Assumption selectorAbsent) {
            return true;
        }

        @Specialization(replaces = "doUnoverridden")
        public static boolean doClosure(String selector, ProtosClosureValue value) {
            return !value.hasLocalSlot(selector);
        }

        static Assumption closureLoopSelectorAbsent(Node node, String selector) {
            return ProtosLanguage.get(node).coreMethodAssumptions().closureLoopSelectorAbsent(selector);
        }

        @Fallback
        public static boolean doOther(String selector, Object value) {
            return false;
        }
    }

    /**
     * The Closure-domain validation of a standard loop operand, performed
     * after every operand is evaluated and before either Closure is
     * activated. A value that is not a semantic Closure signals the fresh
     * standard Error; an invokable non-Closure is not accepted.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class RequireLoopClosure {
        @Specialization
        public static ProtosClosureValue doClosure(ProtosClosureValue value) {
            return value;
        }

        @Fallback
        @StoreBytecodeIndex
        public static Object doOther(
                Object value,
                @Bind VirtualFrame frame) {
            throw ProtosFrameArguments.signalNewError(frame.getArguments());
        }
    }

    /**
     * the strict result check of standard {@code and}/{@code or}
     * (VALUES_AND_COLLECTIONS §16). A selected RHS result must be exactly
     * canonical {@code true} or {@code false}; the primitive carrier of a
     * native comparison is accepted and yields the canonical guest value,
     * so no Java Boolean escapes. Any other result (no truthiness, no
     * Future await/adoption) signals the fresh standard Error after the
     * callback completed.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class RequireCanonicalBooleanResult {
        @Specialization
        public static boolean doBoolean(boolean value) {
            return value;
        }

        @Fallback
        @StoreBytecodeIndex
        public static Object doOther(
                Object value,
                @Bind VirtualFrame frame) {
            throw ProtosFrameArguments.signalNewError(frame.getArguments());
        }
    }


    // ---- PLAT044 B′ inline literal standard each (PERF026-D1/D2/D3) ------------------
    //
    // A selected standard Array.each or Bytes.each whose sole argument is
    // exactly the send site's staged one-parameter literal, or a selected
    // standard Map.each, IdentityMap.each or Environment.each whose sole
    // argument is exactly the staged two-parameter literal, is sequenced
    // locally in this root; every other each keeps the structured-dispatch
    // root. Validation, the snapshot, the cursor and every per-position
    // activation stay owned by the prepared each calls of
    // ProtosStructuredEachCalls.


    /** I091-C2: an internal Long must never be observed as a guest Number. */
    @Operation
    @ConstantOperand(type = boolean.class, name = "carrierPermitted")
    public static final class MaterializePrimitiveNumericCarrier {
        @Specialization
        public static Object perform(boolean carrierPermitted, Object value) {
            return carrierPermitted
                    ? ProtosNumericValueSupport.guestValue(value)
                    : value;
        }
    }

    /**
     * Stores an already-produced operation result into {@code outcome} and
     * answers whether it must be composed as a continuation. Primitive
     * results are ordinary completions; every other result is written
     * unchanged and classified exactly as {@link IsContinuation#perform}.
     */
    @Operation(storeBytecodeIndex = false)
    @ConstantOperand(type = LocalAccessor.class, name = "outcome")
    public static final class StoreAndTestContinuation {
        @Specialization
        public static boolean doLong(
                LocalAccessor outcome,
                long value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            outcome.setLong(bytecode, frame, value);
            return false;
        }

        @Specialization
        public static boolean doDouble(
                LocalAccessor outcome,
                double value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            outcome.setDouble(bytecode, frame, value);
            return false;
        }

        @Specialization
        public static boolean doBoolean(
                LocalAccessor outcome,
                boolean value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            outcome.setBoolean(bytecode, frame, value);
            return false;
        }

        @Fallback
        public static boolean doObject(
                LocalAccessor outcome,
                Object value,
                @Bind VirtualFrame frame,
                @Bind BytecodeNode bytecode) {
            return storeResult(outcome, value, frame, bytecode);
        }

        /**
         * Stores one completed producer result into {@code outcome} and
         * answers whether it must be composed as a continuation. A Long,
         * Double or Boolean carrier is stored typed and is an ordinary
         * completion; every other value is stored unchanged and classified
         * exactly as {@link IsContinuation#perform}. Producer operations
         * that own their result destination complete through this method.
         */
        static boolean storeResult(
                LocalAccessor outcome,
                Object value,
                VirtualFrame frame,
                BytecodeNode bytecode) {
            if (value instanceof Long carrier) {
                outcome.setLong(bytecode, frame, carrier);
                return false;
            }
            if (value instanceof Double carrier) {
                outcome.setDouble(bytecode, frame, carrier);
                return false;
            }
            if (value instanceof Boolean carrier) {
                outcome.setBoolean(bytecode, frame, carrier);
                return false;
            }
            outcome.setObject(bytecode, frame, value);
            // I217: a result is always complete.
            return false;
        }
    }

    /**
     * Whether one result value is a continuation or suspension the caller
     * must compose.
     */
    @Operation(storeBytecodeIndex = false)
    public static final class IsContinuation {
        /*
         * PERF038-F: an ordinary call site observes a small, stable set of
         * result classes, none of them a continuation. Profiling the exact
         * result class replaces the four suspension type tests of every
         * ordinary result with one class comparison; the answer is decided
         * once per class from the same type tests, so continuation results
         * keep their resumption path unchanged. A site seeing more classes
         * than the limit (and the uncached interpreter) takes the generic
         * form.
         */
        @Specialization(
                guards = {
                    "value != null",
                    "value.getClass() == cachedClass"
                },
                limit = "3")
        public static boolean continuationClassProfiled(
                Object value,
                @Cached("value.getClass()") Class<?> cachedClass,
                @Cached("isContinuationClass(cachedClass)") boolean continuation) {
            return continuation;
        }

        @Specialization(replaces = "continuationClassProfiled")
        public static boolean perform(Object value) {
            /*
             * I217: only the I/O step drivers and the release driver still classify a wait: an
             * I/O operation or release leaf, or the release root's own continuation.
             */
            return value instanceof ContinuationResult
                    || value instanceof ProtosIoOperationSuspension
                    || value instanceof ProtosIoReleaseSuspension;
        }

        /** Exactly {@link IsContinuation#perform} for every instance of {@code type}. */
        static boolean isContinuationClass(Class<?> type) {
            return ContinuationResult.class.isAssignableFrom(type)
                    || ProtosIoOperationSuspension.class.isAssignableFrom(type)
                    || ProtosIoReleaseSuspension.class.isAssignableFrom(type);
        }
    }


    // ---- Actor bootstrap using the shared call paths ---------------------------

    @Operation
    public static final class PrepareActorBootstrapModule {
        @Specialization
        public static ProtosPreparedCalls.ModuleInitializationCall perform(Object sequence) {
            return ProtosActorBootstrap.Sequence.prepareModuleForRuntime(sequence);
        }
    }

    @Operation
    public static final class FinishActorBootstrapModule {
        @Specialization
        public static Object perform(
                ProtosPreparedCalls.ModuleInitializationCall module,
                Object result) {
            return module.finish(result);
        }
    }

    @Operation
    public static final class PrepareActorBootstrapBinding {
        @Specialization
        public static ProtosCallRequest perform(Object sequence, Object module) {
            return ProtosActorBootstrap.Sequence.prepareBindingForRuntime(sequence, module);
        }
    }

    /**
     * performs a {@link ProtosCallRequest} produced by a structured
     * protocol, Task or I/O state through the shared dispatcher. The request
     * already carries its callable, B5 arguments and calling activation.
     * A semantic Closure operand denotes its already-selected body with no
     * supplied arguments; it is activated without selecting {@code call}.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = boolean.class, name = "terminal")
    public static final class CallRequest {
        @Specialization
        public static Object perform(
                boolean terminal,
                ProtosCallRequest request,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosFunctionCallDispatchers.CallNode callNode,
                @Cached ProtosFunctionCallDispatchers.SelectedBodyCallNode selectedBody) {
            if (request.selectedBody()) {
                return selectedBody.execute(
                        frame, terminal, (ProtosClosureValue) request.callable(),
                        request.arguments(), request.caller(), root);
            }
            return callNode.execute(
                    frame, terminal, request.callable(), request.arguments(),
                    request.caller(), root);
        }

        @Specialization
        public static Object closureBody(
                boolean terminal,
                ProtosClosureValue closure,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosFunctionCallDispatchers.SelectedBodyCallNode selectedBody) {
            return selectedBody.execute(
                    frame, terminal, closure,
                    ProtosFrameArguments.functionCallArguments0(),
                    null, root);
        }
    }

    /**
     * Release calls use the shared dispatcher. Only a transfer escaping a mandatory
     * finalizer during transfer cleanup is held so the next finalizer can run.
     */
    @Operation(storeBytecodeIndex = true)
    public static final class IoReleaseCallRequest {
        @Specialization
        public static Object perform(
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                ProtosCallRequest request,
                @Bind VirtualFrame frame,
                @Bind ProtosBytecodeRootNode root,
                @Cached ProtosFunctionCallDispatchers.CallNode callNode,
                @Cached ProtosFunctionCallDispatchers.SelectedBodyCallNode selectedBody) {
            try {
                return CallRequest.perform(false, request, frame, root, callNode, selectedBody);
            } catch (ControlFlowException transfer) {
                return sequence.finalizerTransfer(transfer);
            }
        }
    }

    /** the structured-protocol root is entered only for structured natives. */
    @Operation
    public static final class RejectUnstructuredInvocation {
        @Specialization
        public static Object perform(Object invocation) {
            throw CompilerDirectives.shouldNotReachHere(
                    "structured-protocol root entered for an unstructured invocation");
        }
    }

    /**
     * The {@code TryFinally} handler of a structured import: a module body that
     * left its composition without completing it fails its initialization record.
     */
    @Operation
    public static final class FailModuleInitializationUnlessCompleted {
        @Specialization
        public static void perform(
                ProtosPreparedCalls.ModuleInitializationCall module,
                boolean completed) {
            if (!completed) {
                fail(module);
            }
        }

        @TruffleBoundary
        private static void fail(ProtosPreparedCalls.ModuleInitializationCall module) {
            module.failIfModuleInitialization();
        }
    }

    /** runs the module body of a structured standard import. */
    @Operation(storeBytecodeIndex = true)
    public static final class RunModuleInitialization {
        @Specialization
        public static Object perform(
                ProtosPreparedCalls.ModuleInitializationCall module,
                @Cached IndirectCallNode callNode) {
            return module.run(callNode);
        }
    }

    /**
     * ({@code super().method}): the super-send selection,
     * starting at the parent of the current methodHome; the result is a
     * {@link ProtosBoundMethod} on the current receiver.
     */
    @Operation(storeBytecodeIndex = true)
    @ConstantOperand(type = String.class, name = "selector")
    public static final class GetSuperMethod {
        @Specialization
        public static Object perform(
                String selector,
                @Bind VirtualFrame frame) {
            return ProtosExperimentalGetMethodNode.selectSuperFromHeader(
                    selector, frame.getArguments());
        }
    }

    /*
     * I111-B: the operations below were declared by the former untagged
     * structured-dispatch/C-prime interpreter. They are emitted only by
     * auxiliary roots (ProtosStructuredDispatchLowerer, the Task C-prime
     * entry plan and the I/O C-prime executions).
     */

    /**
     * Snapshots, on entry to an {@code ensure} cleanup, whether a delivered cancellation is
     * unwinding through it. Only then is the cleanup also published as its Task's D121
     * termination-cleanup extent, left by {@link ExitCancellationCleanupExtent}; a cleanup entered
     * by any other transfer materializes nothing.
     */
    @Operation
    public static final class BeginEnsureCleanup {
        @Specialization
        public static boolean perform(ProtosActivation activation) {
            ProtosTask task = activation.taskForRuntime();
            if (task == null
                    || task.cancellationPhase()
                            != ProtosTask.CancellationPhase.UNWINDING) {
                return false;
            }
            task.enterCancellationCleanupExtentForRuntime();
            return true;
        }
    }

    /** Leaves the extent opened by {@link BeginEnsureCleanup} on every cleanup exit. */
    @Operation
    public static final class ExitCancellationCleanupExtent {
        @Specialization
        public static void perform(
                ProtosActivation activation,
                boolean cancellationWasUnwindingBeforeCleanup) {
            if (cancellationWasUnwindingBeforeCleanup) {
                activation.task()
                        .orElseThrow(
                                () -> new IllegalStateException(
                                        "cancellation cleanup requires a task"))
                        .exitCancellationCleanupExtentForRuntime();
            }
        }
    }

    /**
     * PLAT070: on every exit of an {@code ensure} cleanup invocation, supersedes the cancellation
     * that was already unwinding on entry to cleanup when the cleanup did not complete normally,
     * i.e. a later Error, non-local return or cancellation is escaping it. A normal completion,
     * including one after a transfer handled inside cleanup, supersedes nothing.
     */
    @Operation
    public static final class SupersedeCancellationUnwindIfActive {
        @Specialization
        public static void perform(
                ProtosActivation activation,
                boolean cancellationWasUnwindingBeforeCleanup,
                boolean cleanupCompletedNormally) {
            if (cleanupCompletedNormally || !cancellationWasUnwindingBeforeCleanup) {
                return;
            }
            ProtosTask task = activation.taskForRuntime();
            if (task == null
                    || task.cancellationPhase()
                            != ProtosTask.CancellationPhase.UNWINDING) {
                return;
            }
            if (!task.supersedeCancellationUnwind()) {
                throw new IllegalStateException(
                        "escaping cleanup transfer could not supersede cancellation unwind");
            }
        }
    }

    @Operation
    public static final class PrepareSelectedStructuredErrorHandlerCall {
        @Specialization
        public static ProtosCallRequest perform(
                PreparedErrorHandlerCall prepared,
                AbstractTruffleException exception) {
            return prepared.selectHandler(exception);
        }
    }

    /*
     * I113: the shared C-prime I/O phases. Each specialization is typed on
     * the protocol's own state carrier, so a builder-emitted site stays
     * monomorphic and delegates exactly to that protocol's method.
     */

    /**
     * Prepares the protocol's single (or first) lower target call; with
     * {@code flush} (builder-fixed) the BufferedWriter flush call.
     */
    @Operation
    @ConstantOperand(type = boolean.class, name = "flush")
    public static final class IoPrepareTargetCall {
        @Specialization
        public static ProtosCallRequest bufferedReader(
                boolean flush,
                ProtosBufferedByteReaderCPrimeExecution.CallState state,
                ProtosActivation activation) {
            return ProtosCallRequest.send(
                    state.target(),
                    "read",
                    activation,
                    state.arguments());
        }

        @Specialization
        public static ProtosCallRequest bufferedWriterFirst(
                boolean flush,
                ProtosBufferedByteWriterCPrimeExecution.CallState state,
                ProtosActivation activation) {
            if (flush) {
                return ProtosCallRequest.send(
                        state.target(),
                        "flush",
                        activation,
                        new Object[0]);
            }
            return ProtosCallRequest.send(
                    state.target(),
                    state.firstSelector(),
                    activation,
                    state.firstArguments());
        }

        @Specialization
        public static ProtosCallRequest ioRelease(
                boolean flush,
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                ProtosActivation activation) {
            return ProtosCallRequest.send(
                    sequence.target(),
                    sequence.selector(),
                    activation,
                    sequence.arguments());
        }

        @Specialization
        public static ProtosCallRequest textWriter(
                boolean flush,
                ProtosTextWriterCPrimeExecution.CallState state,
                ProtosActivation activation) {
            return ProtosCallRequest.send(
                    state.target(),
                    state.selector(),
                    activation,
                    state.arguments());
        }

        @Specialization
        public static ProtosCallRequest textReader(
                boolean flush,
                ProtosTextReaderCPrimeExecution.CallState state,
                ProtosActivation activation) {
            return ProtosCallRequest.send(
                    state.source(),
                    "read",
                    activation,
                    state.arguments());
        }
    }

    /**
     * The successful lower invocation result, or with {@code await}
     * (builder-fixed) the await of the invocation carrier's lower Future.
     */
    @Operation
    @ConstantOperand(type = boolean.class, name = "await")
    public static final class IoInvocationSucceeded {
        @Specialization
        public static Object bufferedReader(
                boolean await,
                ProtosBufferedByteReaderCPrimeExecution.CallState state,
                Object value) {
            if (!await) {
                return state.invocationSucceeded(value);
            }
            if (!(value
                    instanceof ProtosBufferedByteReaderCPrimeExecution.TargetInvocation
                            targetInvocation)) {
                throw new IllegalStateException(
                        "BufferedReader C-prime invocation produced an invalid carrier");
            }
            return state.awaitTargetFuture(targetInvocation);
        }

        @Specialization
        public static Object bufferedWriter(
                boolean await,
                ProtosBufferedByteWriterCPrimeExecution.CallState state,
                Object value) {
            if (!await) {
                return state.invocationSucceeded(value);
            }
            if (!(value
                    instanceof ProtosBufferedByteWriterCPrimeExecution.TargetInvocation
                            targetInvocation)) {
                throw new IllegalStateException(
                        "BufferedWriter C-prime invocation produced an invalid carrier");
            }
            return state.awaitTargetFuture(targetInvocation);
        }

        @Specialization
        public static Object ioRelease(
                boolean await,
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                Object value) {
            if (!await) {
                return sequence.invocationSucceeded(value);
            }
            if (!(value
                    instanceof ProtosIoReleaseCPrimeExecution.TargetInvocation
                            targetInvocation)) {
                throw new IllegalStateException(
                        "lifecycle release C-prime invocation produced an invalid carrier");
            }
            return sequence.awaitTargetFuture(targetInvocation);
        }

        @Specialization
        public static Object textWriter(
                boolean await,
                ProtosTextWriterCPrimeExecution.CallState state,
                Object value) {
            if (!await) {
                return state.invocationSucceeded(value);
            }
            if (!(value
                    instanceof ProtosTextWriterCPrimeExecution.TargetInvocation targetInvocation)) {
                throw new IllegalStateException(
                        "TextWriter C-prime invocation produced an invalid carrier");
            }
            return state.awaitTargetFuture(targetInvocation);
        }

        @Specialization
        public static Object textReader(
                boolean await,
                ProtosTextReaderCPrimeExecution.CallState state,
                Object value) {
            if (!await) {
                return state.invocationSucceeded(value);
            }
            if (!(value
                    instanceof ProtosTextReaderCPrimeExecution.SourceInvocation sourceInvocation)) {
                throw new IllegalStateException(
                        "TextReader C-prime invocation produced an invalid carrier");
            }
            return state.awaitSourceFuture(sourceInvocation);
        }
    }

    /**
     * The failure phase of the protocols whose failure takes no argument;
     * TextReader keeps {@link TextReaderSourceInvocationFailed}.
     */
    /**
     * PLAT070: the {@code TryFinally} handler of an I/O C-prime root (see {@code
     * ProtosIoCPrimeTransferAccounting}). When the root body neither completed nor left through a
     * guest Error, an internal control transfer is crossing it: the protocol records it with its
     * own failed-invocation bookkeeping. The transfer is not observed, caught or replaced here.
     */
    @Operation
    public static final class IoAccountEscapingTransfer {
        @Specialization
        public static void bufferedReader(
                ProtosBufferedByteReaderCPrimeExecution.CallState state,
                boolean completedOrSignalled) {
            if (!completedOrSignalled) {
                escaped(state::transferEscaped);
            }
        }

        @Specialization
        public static void bufferedWriter(
                ProtosBufferedByteWriterCPrimeExecution.CallState state,
                boolean completedOrSignalled) {
            if (!completedOrSignalled) {
                escaped(state::transferEscaped);
            }
        }

        @Specialization
        public static void textReader(
                ProtosTextReaderCPrimeExecution.CallState state,
                boolean completedOrSignalled) {
            if (!completedOrSignalled) {
                escaped(state::transferEscaped);
            }
        }

        @Specialization
        public static void textWriter(
                ProtosTextWriterCPrimeExecution.CallState state,
                boolean completedOrSignalled) {
            if (!completedOrSignalled) {
                escaped(state::transferEscaped);
            }
        }

        @TruffleBoundary
        private static void escaped(Runnable accounting) {
            accounting.run();
        }
    }

    /**
     * PLAT070: in the lifecycle-release root's finally handler, answers whether an internal
     * control transfer is leaving the release body; if so, the interrupted step is accounted and
     * pending mandatory finalizers are left for the transfer cleanup step loop.
     */
    @Operation
    public static final class IoReleaseBeginTransferCleanup {
        @Specialization
        @TruffleBoundary
        public static boolean perform(
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                boolean completedOrSignalled) {
            return sequence.beginTransferCleanup(completedOrSignalled);
        }
    }

    /** PLAT070: terminalizes the release after transfer cleanup ran its mandatory finalizers. */
    @Operation
    public static final class IoReleaseFinishTransferCleanup {
        @Specialization
        @TruffleBoundary
        public static void perform(ProtosIoReleaseCPrimeExecution.Sequence sequence) {
            sequence.finishTransferCleanup();
        }
    }

    /** PLAT070: accounts a later transfer escaping a mandatory finalizer during transfer cleanup. */
    @Operation
    public static final class IoReleaseAbandonTransferCleanup {
        @Specialization
        @TruffleBoundary
        public static void perform(
                ProtosIoReleaseCPrimeExecution.Sequence sequence,
                boolean cleanupCompleted) {
            sequence.abandonTransferCleanup(cleanupCompleted);
        }
    }

    /** Rethrows the exact guest Error caught by an I/O C-prime accounting extent. */
    @Operation
    public static final class RethrowTruffleException {
        @Specialization
        public static void perform(AbstractTruffleException exception) {
            throw exception;
        }
    }

    @Operation
    public static final class IoInvocationFailed {
        @Specialization
        public static Object bufferedReader(
                ProtosBufferedByteReaderCPrimeExecution.CallState state) {
            return state.invocationFailed();
        }

        @Specialization
        public static Object bufferedWriter(
                ProtosBufferedByteWriterCPrimeExecution.CallState state) {
            return state.invocationFailed();
        }

        @Specialization
        public static Object ioRelease(
                ProtosIoReleaseCPrimeExecution.Sequence sequence) {
            return sequence.invocationFailed();
        }

        @Specialization
        public static Object textWriter(
                ProtosTextWriterCPrimeExecution.CallState state) {
            return state.invocationFailed();
        }
    }

    /**
     * Resumes an ordinary {@link ProtosIoOperationSuspension} lower-Future
     * wait. The four protocols share this exact contract; {@code family} is
     * the builder-fixed protocol name used only by the invariant
     * diagnostics. The lifecycle release wait keeps
     * {@link ResumeIoReleaseTargetFutureWait}, whose suspension type and
     * authority differ.
     */
    @Operation
    @ConstantOperand(type = String.class, name = "family")
    public static final class IoResumeOperationFutureWait {
        @Specialization
        public static Object perform(
                String family,
                ProtosActivation activation,
                Object yielded,
                Object resumeValue) {
            if (!(yielded instanceof ProtosIoOperationSuspension suspension)) {
                throw new IllegalStateException(
                        family + " lower-Future wait yielded an invalid carrier");
            }
            ProtosIoOperation operation =
                    activation.deferredCPrimeOperationForRuntime().orElse(null);
            if (operation == null) {
                throw new IllegalStateException(
                        family + " lower-Future wait requires an operation-owned activation");
            }
            if (suspension.operation() != operation) {
                throw new IllegalStateException(
                        family + " lower-Future wait belongs to another operation");
            }
            if (resumeValue != ProtosNullValue.INSTANCE) {
                throw new IllegalStateException(
                        family + " lower-Future wait received unsupported resume transport");
            }
            return suspension.resume();
        }
    }

    @Operation
    public static final class BeginBufferedByteWriterFirstEffect {
        @Specialization
        public static boolean perform(
                ProtosBufferedByteWriterCPrimeExecution.CallState state) {
            return state.beginFirstEffectAttempt();
        }
    }

    /** Applies the BufferedWriter first, or with {@code followup} follow-up flush, outcome. */
    @Operation
    @ConstantOperand(type = boolean.class, name = "followup")
    public static final class ApplyBufferedByteWriterOutcome {
        @Specialization
        public static boolean perform(
                boolean followup,
                ProtosBufferedByteWriterCPrimeExecution.CallState state,
                Object outcome) {
            if (!(outcome
                    instanceof ProtosBufferedByteWriterCPrimeExecution.LowerOutcome
                            lowerOutcome)) {
                throw new IllegalStateException(
                        followup
                                ? "BufferedWriter followup lower wait produced an invalid carrier"
                                : "BufferedWriter first lower wait produced an invalid carrier");
            }
            return followup
                    ? state.applyFollowupFlushOutcome(lowerOutcome)
                    : state.applyFirstOutcome(lowerOutcome);
        }
    }

    @Operation
    public static final class ResumeIoReleaseTargetFutureWait {
        @Specialization
        public static Object perform(
                ProtosActivation activation,
                Object yielded,
                Object resumeValue) {
            return ProtosStandardFutureProtocol.resumeIoReleaseFutureWaitForRuntime(
                    activation,
                    yielded,
                    resumeValue);
        }
    }

    @Operation
    public static final class TextReaderSourceInvocationFailed {
        @Specialization
        public static Object perform(
                ProtosTextReaderCPrimeExecution.CallState state,
                AbstractTruffleException failure) {
            return state.invocationFailed(failure);
        }
    }

    @Operation
    public static final class ApplyTextReaderLowerOutcome {
        @Specialization
        public static Object perform(
                ProtosTextReaderCPrimeExecution.CallState state,
                Object outcome) {
            if (!(outcome instanceof ProtosTextReaderCPrimeExecution.LowerOutcome lowerOutcome)) {
                throw new IllegalStateException(
                        "TextReader C-prime lower wait produced an invalid carrier");
            }
            return state.applyLowerOutcome(lowerOutcome);
        }
    }

    /** Applies the resumed BufferedWriter wait to the phase that waited; answers the follow-up gate. */
    @Operation
    public static final class ApplyResumedBufferedByteWriterOutcome {
        @Specialization
        public static boolean perform(
                ProtosBufferedByteWriterCPrimeExecution.CallState state, Object outcome) {
            if (!(outcome
                    instanceof ProtosBufferedByteWriterCPrimeExecution.LowerOutcome lowerOutcome)) {
                throw new IllegalStateException(
                        "BufferedWriter resumed lower wait produced an invalid carrier");
            }
            return state.applyResumedOutcome(lowerOutcome);
        }
    }

    /** Whether the previous step of a runtime I/O driver returned a wait this step resumes. */
    @Operation
    public static final class IsIoStepResumed {
        @Specialization
        public static boolean perform(ProtosIoStepWait.State state) {
            return state.stepWait().isRetained();
        }
    }

    /** Resumes the lower wait the previous driver step returned. */
    @Operation
    public static final class ResumeIoStepWait {
        @Specialization
        public static Object perform(ProtosIoStepWait.State state) {
            return state.stepWait().resume();
        }
    }

    /** Keeps a pending lower wait for the next driver step; the root then returns it. */
    @Operation
    public static final class RetainIoStepWait {
        @Specialization
        public static Object perform(ProtosIoStepWait.State state, Object wait) {
            return state.stepWait().retain(wait);
        }
    }
}
