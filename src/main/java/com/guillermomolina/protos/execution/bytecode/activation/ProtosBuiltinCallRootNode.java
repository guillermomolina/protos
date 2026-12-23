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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.callables.ProtosSuspensionCapableNativeClosureBody;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import java.util.List;
import java.util.Objects;

/**
 * The Truffle root of one statically declared builtin implementation, or of
 * the external-callable wrapper. Entered with the same B5 header as a source
 * function: Closure, receiver or function marker, methodHome, caller and
 * ReturnHome, then the supplied arguments. Each language owns one root per
 * declaration, indexed by the declaration
 * ({@link ProtosLanguage#builtinCallTarget}); the root retains no native body,
 * Context or guest object. A declaration with a kernel factory executes its
 * concrete kernel node, adopted once; any other declaration executes the
 * actual body of the invocation's current Closure, with that body's own
 * authority.
 *
 * <p>Standard Integer arithmetic consumes the B5 operands directly. Other native
 * bodies materialize their activation only when their body requires one. A suspension-capable body running under a Task, a
 * deferred I/O operation or a suspendible host entry may return a
 * suspension leaf; the leaf is returned in a terminal transport so the
 * caller composes it as any pending callee result. A structured standard
 * native (ensure, Error handle, loops, collection iteration, Boolean
 * control, Object.call, import) enters the declaration-specific structured-protocol
 * root, whose pending results compose the same way. No callback dispatch is
 * implemented here: callbacks re-enter {@link ProtosFunctionCallDispatchers}.
 */
final class ProtosBuiltinCallRootNode extends RootNode {
    /** The host entry convention {@code (activation, closure)}; never a B5 header. */
    static final int PUBLISHED_ENTRY_LENGTH = 2;

    private final ProtosBuiltinDeclaration declaration;
    private final ProtosBytecodeRootNode.CallerNeeds callerNeeds;
    /* Classified once from the declaration; see StructuredNativeInvocation.mayBeStructured. */
    private final boolean mayBeStructured;
    /* Whether the declaration can carry a canonical Integer arithmetic body. */
    private final boolean mayBeCanonicalArithmetic;
    @Child private ProtosBuiltinKernelNode kernel;
    @Child private StructuredCallNode structuredCall;

    ProtosBuiltinCallRootNode(ProtosLanguage language, ProtosBuiltinDeclaration declaration) {
        super(language);
        this.declaration = Objects.requireNonNull(declaration, "declaration");
        this.mayBeStructured =
                ProtosPreparedCalls.StructuredNativeInvocation.mayBeStructured(declaration);
        this.mayBeCanonicalArithmetic =
                ProtosStandardIntegerProtocol.declaresCanonicalArithmetic(declaration);
        this.callerNeeds = declaration.kernelFactoryOrNull() == null
                ? null
                : new ProtosBytecodeRootNode.CallerNeeds();
    }

    /**
     * A concrete kernel can enter with compact caller transport.
     * Any operation requiring an activation resolves the exact
     * caller before observing invocation-owned state.
     */
    final boolean admitsDeferredCaller() {
        return callerNeeds != null
                && callerNeeds.lacks(
                        ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
    }

    /**
     * Whether a Closure entering this root can satisfy {@link
     * ProtosStandardIntegerProtocol#isCanonicalArithmetic}; a false answer
     * spares every other builtin that per-call test.
     */
    final boolean mayBeCanonicalArithmetic() {
        return mayBeCanonicalArithmetic;
    }

    final void requestCallerNeed(int need) {
        if (callerNeeds != null) {
            callerNeeds.request(need);
        }
    }

    final Assumption callerNeedsStability() {
        return callerNeeds == null ? null : callerNeeds.stability();
    }

    ProtosBuiltinDeclaration declarationForTesting() {
        return declaration;
    }

    ProtosBuiltinKernelNode kernelForTesting() {
        return kernel;
    }

    @Override
    public Object execute(VirtualFrame frame) {
        Object[] arguments = frame.getArguments();
        ProtosClosureValue closure;
        if (arguments.length == PUBLISHED_ENTRY_LENGTH) {
            // Host entry without a caller: (activation, closure).
            closure = (ProtosClosureValue) arguments[1];
        } else {
            closure = ProtosFrameArguments.compactClosure(arguments);
            if (mayBeCanonicalArithmetic
                    && !ProtosFrameArguments.isFunctionCall(arguments)
                    && ProtosStandardIntegerProtocol.isCanonicalArithmetic(closure)) {
                ProtosPrelude prelude = ProtosFrameArguments.admittedPreludeOrNull(arguments);
                var operation = ProtosStandardIntegerProtocol.canonicalOperationForSelection(
                        closure, ProtosFrameArguments.compactMethodHome(arguments), prelude);
                if (operation != null) {
                    return executeInteger(arguments, operation, prelude);
                }
            }
        }
        Object result;
        try {
            result = executeBody(closure, frame);
        } catch (ControlFlowException transfer) {
            return ProtosFunctionCallDispatchers.completeOwnedTransfer(
                    ownedHome(arguments), transfer);
        } catch (RuntimeException | Error failure) {
            closeOwnedHome(arguments);
            throw failure;
        }
        closeOwnedHome(arguments);
        return result;
    }

    /** A proven native numeric body needs only its B5 operands and owning Core. */
    private static Object executeInteger(Object[] arguments,
            ProtosStandardIntegerProtocol.CanonicalIntegerOperation operation,
            ProtosPrelude prelude) {
        Object result = null;
        try {
            if (ProtosFrameArguments.compactSuppliedArgumentCount(arguments) == 1) {
                result = ProtosStandardIntegerProtocol.tryExecuteCanonicalOperationOne(
                        operation, ProtosFrameArguments.currentReceiver(arguments),
                        ProtosFrameArguments.compactSuppliedArgumentWithinCount(arguments, 0), prelude);
            }
            if (result == null) {
                ProtosActivation caller = ProtosFrameArguments.compactCaller(arguments);
                throw ProtosCoreErrors.signal(caller, ProtosCoreErrors.newError(caller));
            }
            return result;
        } catch (ArithmeticException invalidArithmetic) {
            ProtosActivation caller = ProtosFrameArguments.compactCaller(arguments);
            throw ProtosCoreErrors.signal(caller, ProtosCoreErrors.newError(caller));
        } finally {
            ProtosReturnHome owned = ProtosFrameArguments.ownedReturnHomeOrNull(arguments);
            if (owned != null) owned.closeOwned();
        }
    }

    private Object executeBody(ProtosClosureValue closure, VirtualFrame frame) {
        // The actual body of this invocation; the shared wrapper never retains one.
        ProtosNativeClosureBody body = closure.nativeBodyOrNullForRuntime();

        if (declaration.kernelFactoryOrNull() != null
                && (!mayBeStructured
                        || !ProtosPreparedCalls.StructuredNativeInvocation.isStructuredBody(closure, body))) {
            if (kernel == null) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                kernel = insert(initializeKernel());
            }
            return kernel.execute(frame, body);
        }

        ProtosActivation activation = ProtosFrameArguments.activation(frame);
        ProtosPreparedCalls.StructuredNativeInvocation structured = mayBeStructured
                ? ProtosPreparedCalls.StructuredNativeInvocation.forBodyOrNull(
                        closure,
                        activation)
                : null;
        if (structured != null) {
            if (structuredCall == null) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                structuredCall = insert(ProtosBuiltinCallRootNodeFactory.StructuredCallNodeGen.create());
            }
            return structuredCall.execute(
                    ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(structured.declaration()),
                    new Object[] {activation, structured});
        }
        List<?> supplied = activation.suppliedArgumentsForRuntime();
        if (body instanceof ProtosSuspensionCapableNativeClosureBody suspensionCapable
                && suspendible(activation)) {
            return executeForContinuation(suspensionCapable, activation, supplied);
        }
        return executeNative(body, activation, supplied);
    }

    abstract static class StructuredCallNode extends Node {
        static final int LIMIT = 3;

        abstract Object execute(CallTarget callTarget, Object[] arguments);

        @NeverDefault
        static DirectCallNode createStructuredDirectCallNode(CallTarget target) {
            DirectCallNode callNode = DirectCallNode.create(target);
            if (callNode.isCallTargetCloningAllowed()) {
                callNode.cloneCallTarget();
            }
            return callNode;
        }

        @Specialization(guards = "callTarget == cachedCallTarget", limit = "LIMIT")
        static Object directCall(
                CallTarget callTarget,
                Object[] arguments,
                @Cached("callTarget") CallTarget cachedCallTarget,
                @Cached("createStructuredDirectCallNode(cachedCallTarget)") DirectCallNode directCallNode) {
            return directCallNode.call(arguments);
        }

        @Specialization
        static Object indirectCall(
                CallTarget callTarget,
                Object[] arguments,
                @Cached IndirectCallNode indirectCallNode) {
            return indirectCallNode.call(callTarget, arguments);
        }
    }

    /*
     * Opaque Java bodies retain their existing boundary. Concrete guest kernels execute
     * through the adopted node above; remaining Java bodies are not specialized by this wrapper.
     * Guest Errors and non-local transfers propagate without invalidating the caller.
     */
    @TruffleBoundary(transferToInterpreterOnException = false)
    private static Object executeNative(
            ProtosNativeClosureBody body, ProtosActivation activation, List<?> supplied) {
        return ProtosNumericValueSupport.guestValue(body.execute(activation, supplied));
    }

    @TruffleBoundary(transferToInterpreterOnException = false)
    private static Object executeForContinuation(
            ProtosSuspensionCapableNativeClosureBody body,
            ProtosActivation activation,
            List<?> supplied) {
        return body.executeForBytecodeContinuation(activation, supplied);
    }

    @TruffleBoundary
    private static boolean suspendible(ProtosActivation activation) {
        return activation.taskForRuntime() != null
                || activation.deferredCPrimeOperationForRuntime().isPresent()
                || activation.deferredCPrimeReleaseForRuntime().isPresent()
                || ProtosHostEntrySuspension.suspendible(activation)
                // Task-free Actor initialization: only Future.value() may suspend it.
                || ProtosActorBootstrapSuspension.admitsNativeContinuation(activation);
    }

    private static ProtosReturnHome ownedHome(Object[] arguments) {
        if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
            ProtosActivation activation =
                    ProtosFrameArguments.publishedActivation(arguments);
            return activation.ownsReturnHome()
                    ? activation.returnHomeOrNullForRuntime()
                    : null;
        }
        return ProtosFrameArguments.ownedReturnHomeOrNull(arguments);
    }

    private static void closeOwnedHome(Object[] arguments) {
        ProtosReturnHome owned = ownedHome(arguments);
        if (owned != null) {
            owned.closeOwned();
        }
    }

    /* The concrete kernel of this declaration, created by its NodeFactory. */
    @InliningCutoff
    private ProtosBuiltinKernelNode initializeKernel() {
        return declaration.kernelFactoryOrNull().createNode();
    }

    @Override
    public String getName() {
        return declaration.diagnosticName();
    }

    @Override
    public String toString() {
        if (ProtosDiagnosticRootIdentity.ENABLED) {
            CompilerAsserts.neverPartOfCompilation();
            return "protos-builtin:" + declaration.name()
                    + "@" + Integer.toHexString(System.identityHashCode(this));
        }
        return super.toString();
    }

    /*
     * A clone is a new root of the same declaration: it keeps only the inert declaration and
     * starts without adopted kernel or adaptive children. Truffle decides
     * when to clone and owns the resulting targets; clones are never published in the
     * language cache.
     */
    final boolean shouldAlwaysClone() {
        return ProtosTaskCPrimeEntryExecution.isStructuredDeclaration(declaration);
    }

    @Override
    public boolean isCloningAllowed() {
        return true;
    }

    @Override
    protected boolean isCloneUninitializedSupported() {
        return true;
    }

    @Override
    protected RootNode cloneUninitialized() {
        return new ProtosBuiltinCallRootNode(getLanguage(ProtosLanguage.class), declaration);
    }

    @Override
    public boolean isInternal() {
        return true;
    }
}
