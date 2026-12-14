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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.runtime.lookup.ProtosSlotLookupResult;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Exclusive;
import com.oracle.truffle.api.dsl.GenerateCached;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.ImportStatic;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.ReportPolymorphism;
import com.oracle.truffle.api.dsl.ReportPolymorphism.Megamorphic;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.object.PropertyGetter;
import com.oracle.truffle.api.object.Shape;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;

/**
 * The single callable dispatcher of Protos
 * ({@code CallNode} and {@code CallDispatchers}).
 *
 * <p>Every call enters {@link CallNode} with an already evaluated callable and
 * a B5 argument array whose receiver/methodHome slots ({@code [1]}, {@code
 * [2]}) and positional arguments ({@code [5..]}) were written by the call
 * operation; the dispatcher writes the Closure ({@code [0]}), the caller
 * reference ({@code [3]}) and the exact invocation home ({@code [4]})
 * on direct and indirect calls. That array is the callee frame's
 * arguments: no intermediate array exists.
 *
 * <ul>
 *   <li>{@code functionCall}: a source Closure, selected by representation
 *       only, through {@link FunctionCachedCallNode}. Its local {@code call}
 *       selection is checked before direct execution.
 *   <li>{@code builtinFunctionCall} / {@code builtinMethodCall}: a native
 *       Closure through the language-owned {@link ProtosBuiltinCallRootNode}
 *       of its implementation.
 *   <li>{@code boundMethodCall}: a {@link ProtosBoundMethod} selected by
 *       {@code GetMethod}; its receiver and methodHome are written and its
 *       callable is dispatched.
 *   <li>{@code doGeneric}: any other object; its {@code call} behavior is
 *       selected by ordinary lookup and invoked as a method on the object.
 * </ul>
 *
 * <p>Direct and indirect invocations preserve their result representation.
 * The owning bytecode call operation attaches terminal suspension provenance;
 * numeric carriers are projected only at the actual consumer boundary.
 */
final class ProtosFunctionCallDispatchers {
    private ProtosFunctionCallDispatchers() {}

    @NeverDefault
    static DirectCallNode createBuiltinDirectCallNode(RootCallTarget target) {
        DirectCallNode callNode = DirectCallNode.create(target);
        if (target.getRootNode() instanceof ProtosBuiltinCallRootNode builtin
                && callNode.isCallTargetCloningAllowed()
                && builtin.shouldAlwaysClone()) {
            callNode.cloneCallTarget();
        }
        return callNode;
    }

    /*
     * A source function may bypass method selection only while ordinary
     * `call` lookup would select the standard Object.call behavior: the
     * inherited canonical selection, or a nearer local slot holding that same
     * standard implementation, whose Closure branch executes this Closure's
     * own body. Dispatch is keyed by the selected behavior's identity, not by
     * the object that owns it. An already-selected method has a separate
     * invocation contract.
     */
    static boolean hasCanonicalCallSelection(
            ProtosClosureValue closure,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection) {
        return selection != null
                && selection.isValid()
                && (!closure.hasLocalCallSlotForRuntime()
                        || localCallIsStandardCall(closure));
    }

    /** The ordinary slot name whose selection defines invocation. */
    static final String CALL_SLOT_NAME = "call";

    /**
     * The property getter for the local {@code call} slot of {@code shape},
     * or {@code null} when that Shape has no local {@code call} property.
     */
    public static PropertyGetter callSlotGetter(Shape shape) {
        return ProtosValueLookup.propertyGetterWithFinalAssumption(
                shape, CALL_SLOT_NAME);
    }

    /**
     * The canonical selection test specialized on a call-site cached
     * {@link Shape} and its cached {@link PropertyGetter} for {@code call}
     * ({@code null} when that Shape has no local {@code call} property).
     *
     * <p>A Closure always stores its slots as properties of its own object,
     * so its exact Shape proves which local slots exist: a cached Shape
     * without {@code call} proves the absence of a local {@code call}, and
     * selection is then the inherited root selection, admitted only while it
     * remains valid. A cached Shape with {@code call} obliges reading the
     * slot's current value on every execution, because assignment may change
     * it without a Shape change; only the standard implementation is
     * admitted. A different Shape rejects the cached entry, and the getter,
     * made from the exact cached Shape, is used only after
     * {@link Shape#check} succeeds. Every rejection falls back to ordinary
     * selection. Execution-context values are not Closures and are never
     * admitted here.
     */
    static boolean hasCanonicalCallSelectionForShape(
            ProtosClosureValue closure,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection,
            Shape cachedShape,
            PropertyGetter cachedLocalCallGetter) {
        if (selection == null || !selection.isValid()) {
            return false;
        }
        if (!cachedShape.check(closure)) {
            return false;
        }
        if (cachedLocalCallGetter == null) {
            return true;
        }
        Object localCall = cachedLocalCallGetter.get(closure);
        return localCall instanceof ProtosClosureValue selected
                && ProtosStandardObjectProtocol
                        .isStandardCallImplementation(selected);
    }

    @TruffleBoundary
    private static boolean localCallIsStandardCall(ProtosClosureValue closure) {
        return closure.readLocalSlot("call").orElse(null)
                        instanceof ProtosClosureValue local
                && ProtosStandardObjectProtocol.isStandardCallImplementation(local);
    }


    /** {@code CallNode}. */
    @GenerateUncached
    @GenerateInline(false)
    abstract static class CallNode extends Node {

        static PropertyGetter callSlotGetter(Shape shape) {
            return ProtosFunctionCallDispatchers.callSlotGetter(shape);
        }

    static ProtosStandardObjectProtocol.CanonicalRootCallSelection
            rootCallSelection() {
        return ProtosStandardObjectProtocol
                .canonicalRootCallSelectionOrNullForRuntime();
    }

        // The cached Shape proves only slot presence; a present `call` slot
        // may be reassigned, so its value is read on every execution.
        @NonIdempotent
        static boolean hasCanonicalCallSelectionForShape(
                ProtosClosureValue closure,
                ProtosStandardObjectProtocol.CanonicalRootCallSelection
                        selection,
                Shape cachedShape,
                PropertyGetter cachedLocalCallGetter) {
            return ProtosFunctionCallDispatchers
                    .hasCanonicalCallSelectionForShape(
                            closure, selection, cachedShape,
                            cachedLocalCallGetter);
        }

        /**
         * @param frame the caller frame, or {@code null} for a host-side call
         * @param terminal whether a suspended result is returned in a terminal transport
         * @param callable the evaluated callable
         * @param arguments the B5 array described in the class comment
         * @param callerReference optional explicit host/native caller;
         *     source call sites supply null
         * @param root the calling Bytecode root, or {@code null} for a host-side call
         */
        abstract Object execute(
                VirtualFrame frame,
                boolean terminal,
                Object callable,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root);

        @Specialization(limit = "3", guards = {
                "isSourceFunction(callable)",
                "!isFunctionCall(arguments) || hasCanonicalCallSelectionForShape(callable, rootSelection, cachedShape, cachedLocalCallGetter)"
        })
        static Object functionCall(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue callable,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Bind Node inliningTarget,
                @Exclusive @Cached(value = "rootCallSelection()", allowUncached = true)
                    ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
                @Exclusive @Cached(value = "callable.getShape()", allowUncached = true)
                    Shape cachedShape,
                @Exclusive @Cached(
                        value = "callSlotGetter(cachedShape)",
                        allowUncached = true)
                    PropertyGetter cachedLocalCallGetter,
                @Cached FunctionCachedCallNode cachedCall) {
            return cachedCall.execute(
                    frame, inliningTarget, terminal, callable, arguments,
                    callerReference, root, currentContext(inliningTarget));
        }

        @Specialization(limit = "3", guards = {
                "isBuiltin(callable)",
                "isFunctionCall(arguments)",
                "hasCanonicalCallSelectionForShape(callable, rootSelection, cachedShape, cachedLocalCallGetter)"
        })
        static Object builtinFunctionCall(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue callable,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Bind Node inliningTarget,
                @Exclusive @Cached(value = "rootCallSelection()", allowUncached = true)
                    ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
                @Exclusive @Cached(value = "callable.getShape()", allowUncached = true)
                    Shape cachedShape,
                @Exclusive @Cached(
                        value = "callSlotGetter(cachedShape)",
                        allowUncached = true)
                    PropertyGetter cachedLocalCallGetter,
                @Cached BuiltinFunctionCachedCallNode cachedCall) {
            return cachedCall.execute(
                    frame, inliningTarget, terminal, callable, arguments,
                    callerReference,
                    currentContext(inliningTarget));
        }

        @Specialization(guards = {"isBuiltin(callable)", "!isFunctionCall(arguments)"})
        static Object builtinMethodCall(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue callable,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Bind Node inliningTarget,
                @Cached BuiltinMethodCachedCallNode cachedCall) {
            return cachedCall.execute(
                    frame, inliningTarget, terminal, callable, arguments,
                    callerReference,
                    currentContext(inliningTarget));
        }

        @Specialization
        static Object boundMethodCall(
                VirtualFrame frame,
                boolean terminal,
                ProtosBoundMethod method,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Exclusive @Cached CallNode selectedCall) {
            ProtosFrameArguments.bindMethod(arguments, method.receiver(), method.methodHome());
            return selectedCall.execute(
                    frame, terminal, method.callable(), arguments, callerReference, root);
        }

        /*
         * Generic callable selection: the callable behavior of any other
         * object, or of a Closure whose `call` selection is not canonical,
         * is its ordinary `call` slot, invoked as a method on it. A selected
         * method already has its receiver and methodHome and never reaches
         * this path. Declared last and unguarded: the ordinary selection
         * is also correct for a canonical Closure past the Shape-keyed
         * function caches.
         */
        @Specialization
        @InliningCutoff
        static Object doGeneric(
                VirtualFrame frame,
                boolean terminal,
                Object callable,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Exclusive @Cached CallNode selectedCall) {
            Object receiver = ProtosNumericValueSupport.guestValue(callable);
            ProtosSlotLookupResult selected = selectCall(
                    receiver,
                    frame == null ? callerReference : frame.getArguments(),
                    root);
            ProtosFrameArguments.bindMethod(
                    arguments, receiver, (ProtosObjectValue) selected.home());
            return selectedCall.execute(
                    frame, terminal, selected.value(), arguments, callerReference, root);
        }

        /* Classification only: a source body, whatever the state of its plan. */
        static boolean isSourceFunction(ProtosClosureValue callable) {
            return !callable.hasNativeBody() && callable.definition() != null;
        }

        static boolean isBuiltin(ProtosClosureValue callable) {
            return callable.hasNativeBody();
        }

        static boolean isFunctionCall(Object[] arguments) {
            return ProtosFrameArguments.isFunctionCall(arguments);
        }
    }

    /**
     * D237 / cold name-bearing entry to the shared dispatcher.
     *
     * The caller's source expressions and spreads have already been
     * evaluated. Selection uses the actual callable, then association
     * uses the selected implementation's declared source formals.
     *
     * Positional-only Call*Method sites never enter this route.
     */
    @TruffleBoundary
    static Object callNamed(
            Object callable,
            ProtosPreparedCalls.PreparedArgumentVector vector,
            ProtosActivation caller) {
        java.util.Objects.requireNonNull(vector, "prepared arguments");
        // The immutable packet is materialized once, inside this boundary.
        ProtosPreparedCalls.NamedArgumentPacket packet = vector.namedPacket();
        return callNamedPacket(callable, packet, caller);
    }

    /**
     * Shared selection and association for an already materialized
     * named packet; also re-entered for standard call/construct/init
     * forwarding.
     */
    private static Object callNamedPacket(
            Object callable,
            ProtosPreparedCalls.NamedArgumentPacket packet,
            ProtosActivation caller) {
        java.util.Objects.requireNonNull(packet, "named packet");
        java.util.Objects.requireNonNull(caller, "caller");

        if (callable instanceof ProtosBoundMethod bound) {
            return invokeSelectedNamed(
                    bound.callable(),
                    bound.receiver(),
                    bound.methodHome(),
                    true,
                    packet,
                    caller);
        }

        // D237: a name-bearing invocation selects the actual D013
        // `call` behavior even when its receiver is a Closure.
        // Standard Object.call subsequently forwards directly to
        // that Closure, without repeating the lookup.
        if (callable instanceof ProtosClosureValue closure) {
            ProtosSlotLookupResult selected =
                    selectCall(closure, caller, null);

            return invokeSelectedNamed(
                    (ProtosClosureValue) selected.value(),
                    closure,
                    selected.home(),
                    true,
                    packet,
                    caller);
        }

        // All other values use ordinary dynamic `call` lookup.
        Object receiver = ProtosNumericValueSupport.guestValue(callable);
        ProtosSlotLookupResult selected =
                selectCall(receiver, caller, null);

        return invokeSelectedNamed(
                (ProtosClosureValue) selected.value(),
                receiver,
                selected.home(),
                true,
                packet,
                caller);
    }

    /**
     * Invoke the exact selected implementation with the P,K packet.
     *
     * Only the actual executable standard Object.call/construct bodies
     * forward names transparently. Other native implementations have
     * no declared Protos named signature and reject the packet.
     *
     * {@code methodInvocation} is the explicit invocation role: an
     * already-selected method (including a selected custom {@code call})
     * is an immediate method invocation that owns its effective home; the
     * standard Object.call forwarding to a Closure's own body is an
     * ordinary invocation, even when that Closure carries method-home
     * metadata.
     */
    private static Object invokeSelectedNamed(
            ProtosClosureValue selected,
            Object receiver,
            ProtosObjectValue methodHome,
            boolean methodInvocation,
            ProtosPreparedCalls.NamedArgumentPacket packet,
            ProtosActivation caller) {
        ProtosNamedArgumentAssociation.SelectedBinding binding =
                ProtosNamedArgumentAssociation.classifySelectedImplementation(
                        selected,
                        packet.positional(),
                        packet.named());

        if (binding == null) {
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(caller));
        }

        if (ProtosStandardObjectProtocol
                .isStandardCallImplementation(selected)) {

            if (receiver instanceof ProtosClosureValue closure) {
                // Standard Object.call executes the receiver Closure
                // directly, retaining its captured receiver/home.
                return invokeSelectedNamed(
                        closure,
                        closure.capturedReceiver(),
                        closure.methodHome().orElse(null),
                        false,
                        packet,
                        caller);
            }

            if (!ProtosStandardObjectProtocol
                    .isOrdinaryConstructionReceiver(receiver)) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(caller));
            }

            // D239-C1: ordinary construct lookup on the original
            // receiver, after all source arguments were evaluated.
            Object construct =
                    ProtosExperimentalGetMethodNode.select(
                            receiver, "construct", null, caller);

            return callNamedPacket(construct, packet, caller);
        }

        if (ProtosStandardObjectProtocol
                .isStandardConstructImplementation(selected)) {

            if (!ProtosStandardObjectProtocol
                    .isOrdinaryConstructionReceiver(receiver)) {
                throw new ProtosSignalException(
                        ProtosCoreErrors.newError(caller));
            }

            ProtosObjectValue instance =
                    new ProtosObjectValue((ProtosObjectValue) receiver);

            // D239-C1: select init on the fresh child, preserving
            // its actual receiver and methodHome.
            Object initializer =
                    ProtosExperimentalGetMethodNode.select(
                            instance, "init", null, caller);

            Object initialized =
                    callNamedPacket(initializer, packet, caller);

            // A suspended init must finish before construct returns.
            // Its normal return value is ignored; the instance wins.
            return ProtosTailCallContinuation.afterSuccessfulChild(
                    initialized, instance);
        }

        if (!(binding instanceof
                ProtosNamedArgumentAssociation.SourceBinding source)) {
            throw new IllegalStateException(
                    "named source binding classification was not consumed");
        }

        ProtosNamedArgumentAssociation.Association association =
                source.association();

        java.util.List<Object> supplied =
                association.boundSuppliedArgumentsForRuntime();

        ProtosActivation activation;
        if (!methodInvocation) {
            activation = ProtosActivation.forClosureInvocation(
                    selected,
                    supplied,
                    caller.prelude().orElse(null),
                    caller.actorModuleState(),
                    caller.currentModuleKey().orElse(null),
                    caller.executionDomain());
        } else {
            activation = ProtosActivation.forImmediateMethodInvocation(
                    selected,
                    supplied,
                    receiver,
                    methodHome,
                    caller.prelude().orElse(null),
                    caller.actorModuleState(),
                    caller.currentModuleKey().orElse(null),
                    caller.executionDomain());
        }

        activation.installNamedParameterPresenceForRuntime(
                association.parameterPresenceForRuntime());

        if (caller.task().isPresent()) {
            activation.attachTask(caller.task().orElseThrow());
        } else {
            activation.inheritDynamicControlState(caller);
        }

        // The same Context-local source CallTarget used by ,
        // entered with an already published exact activation.
        return callPublishedUncached(selected, activation);
    }

    /**
     * Execution of a Closure whose own body is already the selected behavior:
     * its function CallTarget is invoked directly and {@code call} is never
     * looked up again.
     */
    @GenerateUncached
    @GenerateInline(false)
    abstract static class SelectedBodyCallNode extends Node {

        abstract Object execute(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root);

        @Specialization(guards = "isSourceFunction(closure)")
        static Object sourceBody(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Bind Node inliningTarget,
                @Cached FunctionCachedCallNode cachedCall) {
            return cachedCall.execute(
                    frame, inliningTarget, terminal, closure, arguments,
                    callerReference, root, currentContext(inliningTarget));
        }

        @Specialization(guards = "isBuiltin(closure)")
        static Object builtinBody(
                VirtualFrame frame,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                @Bind Node inliningTarget,
                @Cached BuiltinFunctionCachedCallNode cachedCall) {
            return cachedCall.execute(
                    frame, inliningTarget, terminal, closure, arguments,
                    callerReference,
                    currentContext(inliningTarget));
        }

        static boolean isSourceFunction(ProtosClosureValue closure) {
            return CallNode.isSourceFunction(closure);
        }

        static boolean isBuiltin(ProtosClosureValue closure) {
            return CallNode.isBuiltin(closure);
        }
    }

    /** Host-side execution of an already selected Closure body. */
    static Object callSelectedBodyUncached(
            ProtosClosureValue closure, Object[] arguments, ProtosActivation caller) {
        Object outcome = ProtosFunctionCallDispatchersFactory.SelectedBodyCallNodeGen.getUncached()
                .execute(null, false, closure, arguments, caller, null);
        return projectForCaller(outcome, false);
    }

    /** {@code CallDispatchers.FunctionCachedCallNode}. */
    @GenerateInline
    @GenerateCached(false)
    @GenerateUncached
    @ReportPolymorphism
    abstract static class FunctionCachedCallNode extends Node {

        @NonIdempotent
        static boolean phaseAdmissible(ProtosBytecodeRootNode callee) {
            return ProtosFunctionCallDispatchers.phaseAdmissible(callee);
        }

        abstract Object execute(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                ProtosLanguageContext enteredContext);

        /*
         * Closure identity is a valid key only in single-context mode: a multi-context root is
         * shared by compatible Contexts, whose Closures and captures must never be retained by
         * it. The weak Closure reference and the code-stability assumption remain.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure == cachedClosure",
                    "methodInvocation == cachedMethodInvocation",
                    "cachedTarget != null",
                    "phaseAdmissible(cachedCallee)"
                },
                assumptions = {
                    "cachedClosure.codeStableAssumptionForRuntime()"
                },
                limit = "3")
        static Object callFunctionCached(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                ProtosLanguageContext enteredContext,
                @Bind("isMethodInvocation(arguments)") boolean methodInvocation,
                @Cached(value = "closure", weak = true)
                        ProtosClosureValue cachedClosure,
                @Cached("methodInvocation") boolean cachedMethodInvocation,
                @Cached("functionCallTarget(cachedClosure, enteredContext)")
                        RootCallTarget cachedTarget,
                @Cached("createDirectCallNodeOrNull(cachedTarget)") DirectCallNode callNode,
                @Cached(value = "calleeRootOrNull(cachedTarget)", adopt = false)
                        ProtosBytecodeRootNode cachedCallee,
                @Cached("classifyReturnHome(cachedClosure, cachedCallee, cachedMethodInvocation)")
                        ReturnHomeMode cachedHomeMode,
                @Exclusive @Cached FunctionDirectInvokeNode invoke,
                @Exclusive @Cached PrepareInvocationTaskNode prepareTask,
                @Exclusive @Cached InlinedConditionProfile suspensionPresence) {
            return invokeCachedClosure(
                    frame, inliningTarget, cachedHomeMode, prepareTask, suspensionPresence, invoke,
                    callNode, cachedCallee, closure, arguments, callerReference);
        }

        static ReturnHomeMode classifyReturnHome(
                ProtosClosureValue closure,
                ProtosBytecodeRootNode effectiveRoot,
                boolean methodInvocation) {
            return ProtosFunctionCallDispatchers.classifyReturnHome(
                    closure, effectiveRoot, methodInvocation);
        }

        /*
         * The B5 invocation role is part of the identity cache key: the same
         * Closure and CallTarget reached as an immediate method owns its home,
         * while an ordinary invocation may run under the captured one.
         */
        static boolean isMethodInvocation(Object[] arguments) {
            return !ProtosFrameArguments.isFunctionCall(arguments);
        }

        /*
         * Once the closure-identity PIC saturates (and always in multi-context mode), different
         * Closure values and compatible Contexts may share one effective executable target.
         * Cache that target, never the Closure, its captures or the Context.
         *
         * The effective target belongs to the current language: only a same-language prepared
         * plan of an admissible phase is read here, directly from the actual plan. A foreign or
         * published-template plan takes the template-keyed tier, so a foreign target never enters
         * this direct node. A deferred plan takes the general resolver; no rematerialization
         * runs in a guard.
         *
         * Closures sharing this target may capture different homes and arrive in either
         * invocation role, so no ReturnHome mode is cached here; the general invocation selects
         * the home per call from the actual Closure and B5 arguments.
         */
        @Specialization(
                guards = {
                    "effectiveTarget != null",
                    "effectiveTarget == cachedTarget",
                    "phaseAdmissible(cachedCallee)"
                },
                limit = "3",
                replaces = "callFunctionCached")
        static Object callFunctionCachedCt(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                ProtosLanguageContext enteredContext,
                @Bind("effectiveTargetForAdmissionOrNull(closure, enteredContext)")
                        RootCallTarget effectiveTarget,
                @Cached("effectiveTarget") RootCallTarget cachedTarget,
                @Cached("createDirectCallNodeOrNull(cachedTarget)") DirectCallNode callNode,
                @Cached(value = "calleeRootOrNull(cachedTarget)", adopt = false)
                        ProtosBytecodeRootNode cachedCallee,
                @Exclusive @Cached FunctionDirectInvokeNode invoke,
                @Exclusive @Cached PrepareInvocationTaskNode prepareTask,
                @Exclusive @Cached InlinedConditionProfile suspensionPresence) {
            return invokeSharedTarget(
                    frame, inliningTarget, prepareTask, suspensionPresence, invoke, callNode,
                    cachedCallee, closure, arguments, callerReference);
        }

        /*
         * A published template or a foreign/inadmissible prepared plan: keyed by the immutable
         * template identity and the owning language, so a hit enters the cached projection with
         * no language-cache lookup. Initialization resolves it through the language cache. The
         * Closure, its captures, a foreign plan and the Context are never cached.
         */
        @Specialization(
                guards = {
                    "template != null",
                    "template == cachedTemplate",
                    "enteredContext.languageForRuntime() == cachedLanguage",
                    "cachedTarget != null",
                    "phaseAdmissible(cachedCallee)"
                },
                limit = "3",
                replaces = "callFunctionCached")
        static Object callFunctionCachedTemplate(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                ProtosLanguageContext enteredContext,
                @Bind("projectionTemplateOrNull(closure, enteredContext)")
                        ProtosClosureExecutionPlan.Template template,
                @Cached("template") ProtosClosureExecutionPlan.Template cachedTemplate,
                @Cached("enteredContext.languageForRuntime()") ProtosLanguage cachedLanguage,
                @Cached("templateTarget(cachedTemplate, cachedLanguage)") RootCallTarget cachedTarget,
                @Cached("createDirectCallNodeOrNull(cachedTarget)") DirectCallNode callNode,
                @Cached(value = "calleeRootOrNull(cachedTarget)", adopt = false)
                        ProtosBytecodeRootNode cachedCallee,
                @Exclusive @Cached FunctionDirectInvokeNode invoke,
                @Exclusive @Cached PrepareInvocationTaskNode prepareTask,
                @Exclusive @Cached InlinedConditionProfile suspensionPresence) {
            return invokeSharedTarget(
                    frame, inliningTarget, prepareTask, suspensionPresence, invoke, callNode,
                    cachedCallee, closure, arguments, callerReference);
        }

        static ProtosClosureExecutionPlan.Template projectionTemplateOrNull(
                ProtosClosureValue closure, ProtosLanguageContext enteredContext) {
            return ProtosClosureCallPreparation.projectionTemplateOrNull(
                    closure, enteredContext.languageForRuntime());
        }

        static RootCallTarget templateTarget(
                ProtosClosureExecutionPlan.Template template, ProtosLanguage language) {
            return ProtosClosureCallPreparation.templateTarget(template, language);
        }

        /* Last resort: different effective targets beyond the secondary PICs. */
        @Specialization(
                replaces = {"callFunctionCached", "callFunctionCachedCt", "callFunctionCachedTemplate"})
        @Megamorphic
        @InliningCutoff
        static Object callFunctionMegamorphic(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosBytecodeRootNode root,
                ProtosLanguageContext enteredContext,
                @Cached FunctionIndirectInvokeNode invoke) {
            RootCallTarget target = functionCallTarget(closure, enteredContext);
            if (target == null) {
                // A source Closure has an effective target once its plan exists.
                throw CompilerDirectives.shouldNotReachHere(
                        "source function without an effective CallTarget");
            }
            return invoke.execute(
                    frame, inliningTarget, target,
                    calleeRootOrNull(target.getRootNode()),
                    closure, arguments, callerReference);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static RootCallTarget effectiveTargetForAdmissionOrNull(
                ProtosClosureValue closure,
                ProtosLanguageContext enteredContext) {
            return ProtosClosureCallPreparation.effectiveTargetForAdmissionOrNull(
                    closure, enteredContext.languageForRuntime());
        }

        static RootCallTarget functionCallTarget(
                ProtosClosureValue closure,
                ProtosLanguageContext enteredContext) {
            return ProtosClosureCallPreparation.functionCallTarget(
                    closure, enteredContext);
        }

        static DirectCallNode createDirectCallNodeOrNull(RootCallTarget target) {
            return ProtosFunctionCallDispatchers.createDirectCallNodeOrNull(target);
        }

        static ProtosBytecodeRootNode calleeRootOrNull(RootCallTarget target) {
            return ProtosFunctionCallDispatchers.calleeRootOrNull(target);
        }

        static ProtosBytecodeRootNode calleeRootOrNull(RootNode rootNode) {
            return ProtosFunctionCallDispatchers.calleeRootOrNull(rootNode);
        }

    }

    /**
     * {@code CallDispatchers.BuiltinFunctionCachedCallNode}: a native
     * Closure called as a function, keyed by the identity of its builtin root.
     */
    @GenerateInline
    @GenerateCached(false)
    @GenerateUncached
    @ImportStatic(ProtosFunctionCallDispatchers.class)
    abstract static class BuiltinFunctionCachedCallNode extends Node {

        abstract Object execute(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext);

        /*
         * Closure identity is a valid key only in single-context mode; the Closure is cached
         * weakly and its native body and declaration are immutable, so the cached target is the
         * target of its declaration's root.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure == cachedClosure"
                },
                limit = "3")
        static Object callBuiltinCached(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                @Cached(value = "closure", weak = true) ProtosClosureValue cachedClosure,
                @Cached("createBuiltinDirectCallNode(builtinCallTarget(cachedClosure, enteredContext))")
                        DirectCallNode callNode,
                @Exclusive @Cached FunctionDirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget, callNode, null,
                    closure, arguments, callerReference);
        }

        /*
         * Keyed by the identity of the effective builtin root (indexed by the Closure's static
         * declaration in the owning language), never by a Closure, body, Context or guest object,
         * so compatible Contexts reuse it.
         */
        @Specialization(
                guards = {
                    "enteredContext.languageForRuntime() == cachedLanguage",
                    "builtinRoot(cachedLanguage, closure) == cachedRoot"
                },
                limit = "3",
                replaces = "callBuiltinCached")
        static Object callBuiltinCachedCt(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                // The root's owning language, never a Context: no foreign root is entered.
                @Cached("enteredContext.languageForRuntime()") ProtosLanguage cachedLanguage,
                @Cached("builtinRoot(cachedLanguage, closure)") RootNode cachedRoot,
                @Cached("createBuiltinDirectCallNode(cachedRoot.getCallTarget())")
                        DirectCallNode callNode,
                @Exclusive @Cached FunctionDirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget, callNode, null,
                    closure, arguments, callerReference);
        }

        @Specialization(replaces = {"callBuiltinCached", "callBuiltinCachedCt"})
        @Megamorphic
        @InliningCutoff
        static Object callBuiltinMegamorphic(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                @Exclusive @Cached FunctionIndirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget,
                    builtinCallTarget(closure, enteredContext), null,
                    closure, arguments, callerReference);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static RootNode builtinRoot(ProtosLanguage language, ProtosClosureValue closure) {
            return ProtosFunctionCallDispatchers.builtinRoot(language, closure);
        }

        static RootCallTarget builtinCallTarget(
                ProtosClosureValue closure, ProtosLanguageContext enteredContext) {
            return ProtosFunctionCallDispatchers.builtinCallTarget(closure, enteredContext);
        }
    }

    /**
     * {@code CallDispatchers.BuiltinMethodCachedCallNode}: a native
     * Closure selected as a method; the receiver and methodHome are already
     * in the arguments. Keyed by the identity of its builtin root.
     */
    @GenerateInline
    @GenerateCached(false)
    @GenerateUncached
    @ImportStatic(ProtosFunctionCallDispatchers.class)
    abstract static class BuiltinMethodCachedCallNode extends Node {

        abstract Object execute(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext);

        /*
         * Closure identity is a valid key only in single-context mode; the Closure is cached
         * weakly and its native body and declaration are immutable, so the cached target is the
         * target of its declaration's root.
         */
        @Specialization(
                guards = {
                    "isSingleContext()",
                    "closure == cachedClosure"
                },
                limit = "3")
        static Object callBuiltinMethodCached(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                @Cached(value = "closure", weak = true) ProtosClosureValue cachedClosure,
                @Cached("createBuiltinDirectCallNode(builtinCallTarget(cachedClosure, enteredContext))")
                        DirectCallNode callNode,
                @Exclusive @Cached FunctionDirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget, callNode, null,
                    closure, arguments, callerReference);
        }

        /*
         * Keyed by the identity of the effective builtin root (indexed by the Closure's static
         * declaration in the owning language), never by a Closure, body, Context or guest object,
         * so compatible Contexts reuse it.
         */
        @Specialization(
                guards = {
                    "enteredContext.languageForRuntime() == cachedLanguage",
                    "builtinRoot(cachedLanguage, closure) == cachedRoot"
                },
                limit = "3",
                replaces = "callBuiltinMethodCached")
        static Object callBuiltinMethodCachedCt(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                // The root's owning language, never a Context: no foreign root is entered.
                @Cached("enteredContext.languageForRuntime()") ProtosLanguage cachedLanguage,
                @Cached("builtinRoot(cachedLanguage, closure)") RootNode cachedRoot,
                @Cached("createBuiltinDirectCallNode(cachedRoot.getCallTarget())")
                        DirectCallNode callNode,
                @Exclusive @Cached FunctionDirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget, callNode, null,
                    closure, arguments, callerReference);
        }

        @Specialization(replaces = {"callBuiltinMethodCached", "callBuiltinMethodCachedCt"})
        @Megamorphic
        @InliningCutoff
        static Object callBuiltinMethodMegamorphic(
                VirtualFrame frame,
                Node inliningTarget,
                boolean terminal,
                ProtosClosureValue closure,
                Object[] arguments,
                Object callerReference,
                ProtosLanguageContext enteredContext,
                @Exclusive @Cached FunctionIndirectInvokeNode invoke) {
            return invoke.execute(
                    frame, inliningTarget,
                    builtinCallTarget(closure, enteredContext), null,
                    closure, arguments, callerReference);
        }

        @Idempotent
        static boolean isSingleContext() {
            return ProtosFunctionCallDispatchers.isSingleContext();
        }

        static RootNode builtinRoot(ProtosLanguage language, ProtosClosureValue closure) {
            return ProtosFunctionCallDispatchers.builtinRoot(language, closure);
        }

        static RootCallTarget builtinCallTarget(
                ProtosClosureValue closure, ProtosLanguageContext enteredContext) {
            return ProtosFunctionCallDispatchers.builtinCallTarget(closure, enteredContext);
        }
    }

    /**
     * select only the caller state requested by the effective
     * callee root. The ordinary source-call case transports null.
     *
     * NEEDS_CALLER_PRELUDE transports a Prelude; NEEDS_EXACT_ACTIVATION
     * transports the exact Activation. Callee slot 3 never contains arrays.
     * Frame-null host entry retains its explicit caller, as does entry
     * without a source Bytecode callee root.
     *
     * A selected source Closure without its own Prelude inherits the
     * observing caller's admitted Prelude. It is transported even before
     * the effective root has registered NEEDS_CALLER_PRELUDE, so the first
     * invocation never depends on an older physical caller frame (a resumed
     * caller has none). Nothing is published to obtain it.
     */
    private static Object prepareCallerForCallee(
            VirtualFrame frame,
            ProtosBytecodeRootNode callee,
            ProtosClosureValue closure,
            Object explicitCaller) {

        if (frame == null || callee == null) {
            return explicitCaller;
        }

        /*
         * A structured call request (CallRequest.perform) supplies its
         * authoritative caller explicitly. The current frame may be a
         * continuation or resumer frame, never a substitute for it.
         */
        if (explicitCaller instanceof ProtosActivation) {
            return explicitCaller;
        }

        if (callee.hasCallerNeed(
                ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION)) {
            return ProtosFrameArguments.exactCallerPayload(
                    frame.getArguments());
        }

        if (callee.hasCallerNeed(
                ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE)) {
            return ProtosFrameArguments.provenanceCallerPayload(
                    frame.getArguments());
        }

        boolean needsPrelude =
                callee.hasCallerNeed(
                        ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE)
                || inheritsCallerPrelude(closure);

        if (callee.hasCallerNeed(
                ProtosBytecodeRootNode.NEEDS_FRAME_REFERENCE)) {
            return ProtosFrameArguments.referenceCallerPayload(
                    frame.getArguments(), needsPrelude);
        }

        if (needsPrelude) {
            return ProtosFrameArguments.admittedPreludeOrNull(
                    frame.getArguments());
        }

        return null;
    }

    private static boolean defersBuiltinCaller(
            VirtualFrame frame,
            Node inliningTarget,
            ProtosBuiltinCallRootNode builtin,
            Object explicitCaller) {
        return builtin != null
                && builtin.admitsDeferredCaller()
                && frame != null
                && !(explicitCaller instanceof ProtosActivation)
                && inliningTarget != null
                && inliningTarget.getRootNode() instanceof ProtosBytecodeRootNode callerRoot
                && callerRoot.isSemanticActivationRoot()
                && frame.getFrameDescriptor() == callerRoot.getFrameDescriptor();
    }

    private static Object prepareCallerForBuiltin(
            VirtualFrame frame,
            Node inliningTarget,
            ProtosBuiltinCallRootNode builtin,
            ProtosClosureValue closure,
            Object explicitCaller,
            boolean methodInvocation,
            boolean deferredCaller) {
        if (frame == null || explicitCaller instanceof ProtosActivation) {
            return explicitCaller;
        }

        if (deferredCaller) {
            if (builtin.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE)) {
                return ProtosFrameArguments.provenanceCallerPayload(
                        frame.getArguments());
            }

            boolean needsPrelude =
                    builtin.hasCallerNeed(
                            ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE)
                    || inheritsCallerPrelude(closure);

            if (builtin.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_FRAME_REFERENCE)) {
                return ProtosFrameArguments.referenceCallerPayload(
                        frame.getArguments(), needsPrelude);
            }

            if (!needsPrelude) {
                return null;
            }
            ProtosBytecodeRootNode callerRoot =
                    (ProtosBytecodeRootNode) inliningTarget.getRootNode();
            ProtosPrelude prelude =
                    admittedCallerPrelude(callerRoot, frame.getArguments());
            if (prelude != null) {
                return prelude;
            }

            // Missing admitted provenance requires the exact caller.
            return ProtosFrameArguments.exactCallerPayload(
                    frame.getArguments());
        }

        if (methodInvocation
                && ProtosStandardIntegerProtocol.isCanonicalArithmetic(closure)) {
            return ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments());
        }

        return ProtosFrameArguments.exactCallerPayload(
                    frame.getArguments());
    }

    /** The selected Closure owns no Prelude, so it inherits its caller's. */
    private static boolean inheritsCallerPrelude(ProtosClosureValue closure) {
        return closure != null && closure.preludeOrNullForRuntime() == null;
    }

    /**
     * Select from the actual executable, never a cached Closure's plan, in
     * the actual invocation role: an immediate method never runs under its
     * Closure's captured home.
     */
    private static ProtosReturnHome invocationHome(
            ProtosClosureValue closure,
            ProtosBytecodeRootNode effectiveRoot,
            boolean methodInvocation) {
        if ((methodInvocation || closure.capturedReturnHomeOrNullForRuntime() == null)
                && closure.hasNativeBody()
                && ProtosStandardIntegerProtocol.isCanonicalArithmetic(closure)) {
            return ProtosReturnHome.unobservable();
        }
        return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                !closure.hasNativeBody()
                        && effectiveRoot != null
                        && effectiveRoot.returnHomeProvenUnobservable(),
                methodInvocation);
    }

    /**
     * how the identity PIC entry of one exact Closure and its
     * effective callee root treats the invocation's ReturnHome. Only stable
     * data decides it: the Closure's final captured home and the proof the
     * lowering recorded once on the effective root. It is never derived from
     * the Task, the caller or the lifecycle state of a home.
     */
    enum ReturnHomeMode {
        /** The shared non-materialized marker; no lifecycle, no transfer target. */
        UNOBSERVABLE,
        /** A home captured from, and owned by, another invocation. */
        CAPTURED,
        /** A fresh physical home owned by this invocation. */
        OWNED_PHYSICAL
    }

    /**
     * pure classification, the same precedence as {@link
     * #invocationHome}: a captured canonical marker, then any other captured
     * home (exact identity retained), then the effective root's proof. It
     * never creates a home, prepares a plan or consults a Context; {@code
     * effectiveRoot} must be the root of the cached effective CallTarget.
     */
    static ReturnHomeMode classifyReturnHome(
            ProtosClosureValue closure, ProtosBytecodeRootNode effectiveRoot) {
        return classifyReturnHome(closure, effectiveRoot, false);
    }

    /**
     * The same classification in an explicit invocation role. An immediate
     * method invocation ignores the captured home, which belongs to the
     * invocation that created the Closure: it is never CAPTURED, and its
     * mode follows only the native canonical-arithmetic and effective-root
     * proofs.
     */
    static ReturnHomeMode classifyReturnHome(
            ProtosClosureValue closure,
            ProtosBytecodeRootNode effectiveRoot,
            boolean methodInvocation) {
        if (!methodInvocation) {
            ProtosReturnHome captured = closure.capturedReturnHomeOrNullForRuntime();
            if (captured == ProtosReturnHome.unobservable()) {
                return ReturnHomeMode.UNOBSERVABLE;
            }
            if (captured != null) {
                return ReturnHomeMode.CAPTURED;
            }
        }
        if (closure.hasNativeBody()
                && ProtosStandardIntegerProtocol.isCanonicalArithmetic(closure)) {
            return ReturnHomeMode.UNOBSERVABLE;
        }
        if (!closure.hasNativeBody()
                && closure.definition() != null
                && effectiveRoot != null
                && effectiveRoot.returnHomeProvenUnobservable()) {
            return ReturnHomeMode.UNOBSERVABLE;
        }
        return ReturnHomeMode.OWNED_PHYSICAL;
    }

    /**
     * Shared entry of every identity-keyed direct-call cache. The mode is a
     * per-entry constant of the cache, so partial evaluation keeps exactly
     * one of the three routes.
     */
    static Object invokeCachedClosure(
            VirtualFrame frame,
            Node inliningTarget,
            ReturnHomeMode homeMode,
            PrepareInvocationTaskNode prepareTask,
            InlinedConditionProfile suspensionPresence,
            FunctionDirectInvokeNode invoke,
            DirectCallNode callNode,
            ProtosBytecodeRootNode callee,
            ProtosClosureValue closure,
            Object[] arguments,
            Object explicitCaller) {
        if (homeMode == ReturnHomeMode.UNOBSERVABLE) {
            return invokeUnobservableHome(
                    frame, inliningTarget, prepareTask, suspensionPresence,
                    callNode, callee, closure, arguments, explicitCaller);
        }
        if (homeMode == ReturnHomeMode.CAPTURED) {
            return invokeCapturedHome(
                    frame, inliningTarget, prepareTask, suspensionPresence,
                    callNode, callee, closure, arguments, explicitCaller);
        }
        return invoke.execute(
                frame, inliningTarget, callNode, callee,
                closure, arguments, explicitCaller);
    }

    /**
     * Admission guard of the single-context direct-call caches. It reads the
     * language's single-context state once, when a cache entry is created.
     */
    /*
     * The single phase rule on a cached callee root: a cached entry never keeps entering a root
     * whose lowering phase no longer matches the standard Object publication state.
     */
    @NonIdempotent
    static boolean phaseAdmissible(ProtosBytecodeRootNode callee) {
        return callee == null || callee.admissibleForCurrentStandardPublication();
    }

    @Idempotent
    static boolean isSingleContext() {
        CompilerAsserts.neverPartOfCompilation();
        return ProtosLanguageContext.current()
                .languageForRuntime()
                .isSingleContextForRuntime();
    }

    /**
     * Only a prepared plan belonging to the caller root's language can enter
     * a single-context direct cache. A deferred, foreign or published-template
     * plan takes the language-aware dispatcher.
     */
    static RootCallTarget singleContextTargetOrNull(
            ProtosClosureValue callable,
            ProtosBytecodeRootNode callerRoot) {
        ProtosClosureExecutionPlan plan =
                callable.preparedExecutionPlanOrNullForRuntime();

        if (plan == null
                || plan.languageForRuntime() != callerRoot.getLanguage(ProtosLanguage.class)
                || !plan.admissibleForCurrentStandardPublication()) {
            return null;
        }

        return plan.bytecodeActivationTargetForComposition();
    }

    /**
     * UNOBSERVABLE route: no physical home exists, so nothing is bound,
     * closed or consumed here and no non-local return handler is installed;
     * transfers crossing the CallTarget propagate unchanged. The Task is
     * inherited unless the effective callee root admits omitting its transport
     * (see omitsTaskTransport), and a Task-free invocation may still suspend
     * and is sealed.
     */
    static Object invokeUnobservableHome(
            VirtualFrame frame,
            Node inliningTarget,
            PrepareInvocationTaskNode prepareTask,
            InlinedConditionProfile suspensionPresence,
            DirectCallNode callNode,
            ProtosBytecodeRootNode callee,
            ProtosClosureValue closure,
            Object[] arguments,
            Object explicitCaller) {
        ProtosBytecodeRootNode effectiveCallee =
                calleeRootOrNull(callNode.getCurrentRootNode());
        Object caller = prepareCallerForCallee(
                frame, effectiveCallee, closure, explicitCaller);
        ProtosFrameArguments.completeDispatchedHeader(
                arguments, closure, caller, ProtosReturnHome.unobservable());
        if (!omitsTaskTransport(frame, effectiveCallee, explicitCaller)) {
            prepareTask.execute(frame, inliningTarget, arguments, explicitCaller);
        }
        Object outcome = callNode.call(arguments);
        if (callee != null && callee.provablyNonSuspendingBody()) {
            return outcome;
        }
        return sealIfSuspended(
                frame, arguments, explicitCaller, outcome,
                inliningTarget, suspensionPresence);
    }

    /**
     * CAPTURED route (ordinary invocations only; an immediate method never
     * runs under a captured home): B5[4] carries the exact captured home. Its owner
     * invocation binds its Task and closes it; a return targeting it is
     * consumed only by that owner, after PLAT070 unwinds intermediate ensure
     * regions, so this boundary neither binds, closes nor catches anything.
     */
    static Object invokeCapturedHome(
            VirtualFrame frame,
            Node inliningTarget,
            PrepareInvocationTaskNode prepareTask,
            InlinedConditionProfile suspensionPresence,
            DirectCallNode callNode,
            ProtosBytecodeRootNode callee,
            ProtosClosureValue closure,
            Object[] arguments,
            Object explicitCaller) {
        ProtosBytecodeRootNode effectiveCallee =
                calleeRootOrNull(callNode.getCurrentRootNode());
        Object caller = prepareCallerForCallee(
                frame, effectiveCallee, closure, explicitCaller);
        ProtosFrameArguments.completeDispatchedHeader(
                arguments, closure, caller,
                closure.capturedReturnHomeOrNullForRuntime());
        prepareTask.execute(frame, inliningTarget, arguments, explicitCaller);
        Object outcome = callNode.call(arguments);
        if (callee != null && callee.provablyNonSuspendingBody()) {
            return outcome;
        }
        return sealIfSuspended(
                frame, arguments, explicitCaller, outcome,
                inliningTarget, suspensionPresence);
    }

    /**
     * Invocation through a cached executable shared by several Closures. The
     * ReturnHome route is selected from the current Closure on every call,
     * because Closures sharing one target may capture different homes: an
     * ordinary invocation's captured home travels with its exact identity;
     * an immediate method invocation never uses the captured home; a source
     * invocation whose effective root proves its home unobservable uses the
     * shared marker, and every other case owns a fresh physical home.
     */
    static Object invokeSharedTarget(
            VirtualFrame frame,
            Node inliningTarget,
            PrepareInvocationTaskNode prepareTask,
            InlinedConditionProfile suspensionPresence,
            FunctionDirectInvokeNode invoke,
            DirectCallNode callNode,
            ProtosBytecodeRootNode callee,
            ProtosClosureValue closure,
            Object[] arguments,
            Object explicitCaller) {
        if (ProtosFrameArguments.isFunctionCall(arguments)
                && closure.capturedReturnHomeOrNullForRuntime() != null) {
            return invokeCapturedHome(
                    frame, inliningTarget, prepareTask, suspensionPresence,
                    callNode, callee, closure, arguments, explicitCaller);
        }
        if (!closure.hasNativeBody()
                && closure.definition() != null
                && callee != null
                && callee.returnHomeProvenUnobservable()) {
            return invokeUnobservableHome(
                    frame, inliningTarget, prepareTask, suspensionPresence,
                    callNode, callee, closure, arguments, explicitCaller);
        }
        return invoke.execute(
                frame, inliningTarget, callNode, callee,
                closure, arguments, explicitCaller);
    }

    /*
     * Task demand of the effective callee root. Its static capability and
     * adaptive caller needs are read from the actual direct CallTarget.
     * Compiled consumers deoptimize when an exact activation becomes needed,
     * without discarding the cached executable identity. Only a guest
     * caller frame without an explicit caller Activation qualifies: then
     * the Task the callee would have inherited is exactly the Task of the
     * caller that cold recovery finds on the active stack, so a later
     * materialization observes the same Task. An explicit Task already in
     * B5[2] is never replaced and a method's B5[2] methodHome is untouched.
     */
    private static boolean omitsTaskTransport(
            VirtualFrame frame, ProtosBytecodeRootNode callee, Object explicitCaller) {
        return callee != null
                && callee.admitsTaskTransportOmission()
                && frame != null
                && !(explicitCaller instanceof ProtosActivation);
    }


    /**
     * Prepares invocation Task provenance before entering
     * the callee.
     */
    @GenerateInline
    @GenerateUncached
    @GenerateCached(false)
    abstract static class PrepareInvocationTaskNode extends Node {

        abstract void execute(
                VirtualFrame frame,
                Node inliningTarget,
                Object[] arguments,
                Object explicitCaller);

        @Specialization
        static void prepare(
                VirtualFrame frame,
                Node inliningTarget,
                Object[] arguments,
                Object explicitCaller,
                @Cached InlinedConditionProfile taskPresence,
                @Cached InlinedConditionProfile explicitTaskPresence,
                @Cached InlinedConditionProfile publishedActivationPresence,
                @Cached InlinedConditionProfile closureHeaderPresence,
                @Cached InlinedConditionProfile callerActivationPresence) {
            prepareInvocationTask(
                    frame, arguments, explicitCaller, true, inliningTarget,
                    taskPresence, explicitTaskPresence,
                    publishedActivationPresence, closureHeaderPresence,
                    callerActivationPresence);
        }
    }

    /**
     * Preserve the invocation's Task and owning ReturnHome.
     * A kernel with deferred caller transport resolves its exact
     * invocation state before any operation requiring an activation.
     */
    private static ProtosTask prepareInvocationTask(
            VirtualFrame frame, Object[] arguments, Object explicitCaller,
            boolean transportMethodCaller,
            Node inliningTarget,
            InlinedConditionProfile taskPresence,
            InlinedConditionProfile explicitTaskPresence,
            InlinedConditionProfile publishedActivationPresence,
            InlinedConditionProfile closureHeaderPresence,
            InlinedConditionProfile callerActivationPresence) {
        ProtosTask inherited =
                explicitCaller instanceof ProtosActivation activation
                        ? activation.taskForRuntime()
                        : frame != null
                                ? ProtosFrameArguments.admittedCompactTask(
                                        frame.getArguments(),
                                        inliningTarget,
                                        explicitTaskPresence,
                                        publishedActivationPresence,
                                        closureHeaderPresence,
                                        callerActivationPresence)
                                : null;
        ProtosTask task = ProtosFrameArguments.inheritInvocationTask(arguments, inherited);
        if (transportMethodCaller
                && taskPresence.profile(inliningTarget, task != null)
                && !ProtosFrameArguments.isFunctionCall(arguments)) {
            // Methods use slot 2 for methodHome. An invocation requiring
            // eager Task provenance retains the exact caller in slot 3.
            ProtosTask transported =
                    ProtosFrameArguments.transportedCallerTask(
                            arguments[3]);
            if (transported != task) {
                arguments[3] =
                        explicitCaller instanceof ProtosActivation
                                ? explicitCaller
                                : frame != null
                                        ? ProtosFrameArguments.taskCallerPayload(
                                                frame.getArguments(), task)
                                        : explicitCaller;
            }
        }
        return task;
    }

    /**
     * Cold departure from an invocation that owns a physical home. Captured
     * homes must never be passed here. PLAT070 unwinds finally regions before
     * this boundary consumes a return; unrelated transfers retain identity.
     */
    static Object completeOwnedTransfer(
            ProtosReturnHome owned, ControlFlowException transfer) {
        if (owned != null && owned.isMaterialized()) {
            if (transfer instanceof ProtosNonLocalReturnException returned
                    && returned.target() == owned && owned.isActive()) {
                owned.closeOwned();
                return returned.value();
            }
            owned.closeOwned();
        }
        throw transfer;
    }

    /**
     * a suspended outcome leaves this boundary with the callee's B5
     * header retained by the pending continuation. The caller is still
     * live here, so its exact provenance is sealed into the callee's B5[3]
     * before the pending outcome is returned: the guest caller frame's
     * header when one exists, otherwise the explicit caller of a host entry.
     * Ordinary results are returned first and unchanged, without reading
     * the header or publishing the caller; exceptional transfers propagate.
     * The seal itself is the cold boundary.
     */
    private static Object sealIfSuspended(
            VirtualFrame frame,
            Object[] arguments,
            Object explicitCaller,
            Object outcome,
            Node inliningTarget,
            InlinedConditionProfile suspensionPresence) {
        if (frame == null) {
            return sealHostSuspension(arguments, explicitCaller, outcome);
        }
        boolean suspended = ProtosTailCallContinuation.isSuspended(outcome);
        if (!suspensionPresence.profile(inliningTarget, suspended)) {
            return outcome;
        }
        ProtosFrameArguments.sealSuspendedCaller(
                arguments, frame.getArguments(), explicitCaller);
        return outcome;
    }

    /** Host entry without a guest frame: the explicit caller is sealed. */
    @TruffleBoundary
    private static Object sealHostSuspension(
            Object[] arguments, Object explicitCaller, Object outcome) {
        if (ProtosTailCallContinuation.isSuspended(outcome)) {
            ProtosFrameArguments.sealSuspendedCaller(arguments, null, explicitCaller);
        }
        return outcome;
    }

    /** {@code CallDispatchers.FunctionDirectInvokeNode}. */
    @GenerateInline
    @GenerateCached(false)
    @GenerateUncached
    abstract static class FunctionDirectInvokeNode extends Node {

        abstract Object execute(
                VirtualFrame frame,
                Node inliningTarget,
                DirectCallNode callNode,
                ProtosBytecodeRootNode callee,
                ProtosClosureValue closure,
                Object[] arguments,
                Object explicitCaller);

        @Specialization
        static Object invoke(
                VirtualFrame frame,
                Node inliningTarget,
                DirectCallNode callNode,
                ProtosBytecodeRootNode callee,
                ProtosClosureValue closure,
                Object[] arguments,
                Object explicitCaller,
                @Cached InlinedConditionProfile taskPresence,
                @Cached InlinedConditionProfile explicitTaskPresence,
                @Cached InlinedConditionProfile publishedActivationPresence,
                @Cached InlinedConditionProfile closureHeaderPresence,
                @Cached InlinedConditionProfile callerActivationPresence,
                @Cached InlinedConditionProfile suspensionPresence) {
            boolean methodInvocation = !ProtosFrameArguments.isFunctionCall(arguments);
            RootNode effectiveRoot = callNode.getCurrentRootNode();
            ProtosBytecodeRootNode effectiveCallee = calleeRootOrNull(effectiveRoot);
            ProtosBuiltinCallRootNode builtin =
                    effectiveRoot instanceof ProtosBuiltinCallRootNode effective
                            ? effective : null;
            boolean deferredCaller =
                    defersBuiltinCaller(frame, inliningTarget, builtin, explicitCaller);
            Object caller = builtin == null
                    ? prepareCallerForCallee(frame, effectiveCallee, closure, explicitCaller)
                    : prepareCallerForBuiltin(
                            frame, inliningTarget, builtin, closure, explicitCaller,
                            methodInvocation, deferredCaller);
            ProtosReturnHome home = invocationHome(closure, callee, methodInvocation);
            ProtosFrameArguments.completeDispatchedHeader(arguments, closure, caller, home);
            ProtosTask task = prepareInvocationTask(
                    frame, arguments, explicitCaller, !deferredCaller,
                    inliningTarget, taskPresence, explicitTaskPresence,
                    publishedActivationPresence, closureHeaderPresence, callerActivationPresence);
            ProtosFrameArguments.bindOwnedReturnHome(closure, home, task, methodInvocation);

            Object outcome;
            try {
                outcome = callNode.call(arguments);
            } catch (ControlFlowException transfer) {
                if (home.isMaterialized()
                        && closure.ownsInvocationReturnHomeForRuntime(methodInvocation)) {
                    return completeOwnedTransfer(home, transfer);
                }
                throw transfer;
            }
            if (callee != null && callee.provablyNonSuspendingBody()) {
                return outcome;
            }
            return sealIfSuspended(
                    frame, arguments, explicitCaller, outcome,
                    inliningTarget, suspensionPresence);
        }
    }

    /** {@code CallDispatchers.FunctionIndirectInvokeNode}. */
    @GenerateInline
    @GenerateCached(false)
    @GenerateUncached
    abstract static class FunctionIndirectInvokeNode extends Node {

        abstract Object execute(
                VirtualFrame frame,
                Node inliningTarget,
                RootCallTarget target,
                ProtosBytecodeRootNode callee,
                ProtosClosureValue closure,
                Object[] arguments,
                Object explicitCaller);

        @Specialization
        static Object invoke(
                VirtualFrame frame,
                Node inliningTarget,
                RootCallTarget target,
                ProtosBytecodeRootNode callee,
                ProtosClosureValue closure,
                Object[] arguments,
                Object explicitCaller,
                @Cached(inline = false) IndirectCallNode callNode,
                @Cached InlinedConditionProfile taskPresence,
                @Cached InlinedConditionProfile explicitTaskPresence,
                @Cached InlinedConditionProfile publishedActivationPresence,
                @Cached InlinedConditionProfile closureHeaderPresence,
                @Cached InlinedConditionProfile callerActivationPresence,
                @Cached InlinedConditionProfile suspensionPresence) {
            boolean methodInvocation = !ProtosFrameArguments.isFunctionCall(arguments);
            ProtosBuiltinCallRootNode builtin =
                    callee == null
                            && target.getRootNode() instanceof ProtosBuiltinCallRootNode effective
                            ? effective : null;
            boolean deferredCaller =
                    defersBuiltinCaller(frame, inliningTarget, builtin, explicitCaller);
            Object caller = builtin == null
                    ? prepareCallerForCallee(frame, callee, closure, explicitCaller)
                    : prepareCallerForBuiltin(
                            frame, inliningTarget, builtin, closure, explicitCaller,
                            methodInvocation, deferredCaller);
            ProtosReturnHome home = invocationHome(closure, calleeRootOrNull(target), methodInvocation);
            ProtosFrameArguments.completeDispatchedHeader(arguments, closure, caller, home);
            ProtosTask task = prepareInvocationTask(
                    frame, arguments, explicitCaller, !deferredCaller,
                    inliningTarget, taskPresence, explicitTaskPresence,
                    publishedActivationPresence, closureHeaderPresence, callerActivationPresence);
            ProtosFrameArguments.bindOwnedReturnHome(closure, home, task, methodInvocation);

            Object outcome;
            try {
                outcome = callNode.call(target, arguments);
            } catch (ControlFlowException transfer) {
                if (home.isMaterialized()
                        && closure.ownsInvocationReturnHomeForRuntime(methodInvocation)) {
                    return completeOwnedTransfer(home, transfer);
                }
                throw transfer;
            }
            return sealIfSuspended(
                    frame, arguments, explicitCaller, outcome,
                    inliningTarget, suspensionPresence);
        }
    }

    /*
     * Host-side guest-value projection only. Internal source invocations
     * return their exact results to the consuming Bytecode DSL operation.
     */
    private static Object projectForCaller(Object outcome, boolean acceptsCarrier) {
        if (acceptsCarrier || ProtosTailCallContinuation.isSuspended(outcome)) {
            return outcome;
        }
        return ProtosNumericValueSupport.guestValue(outcome);
    }

    /*
     * Callable method lookup for the generic path: the ordinary `call` slot of
     * the receiver; a missing or non-Closure behavior is an Error. Selection
     * reads only the caller's admitted Prelude; the exact caller activation is
     * demanded only to construct a signaled Error.
     */
    @TruffleBoundary
    static ProtosSlotLookupResult selectCall(
            Object receiver, Object callerReference, ProtosBytecodeRootNode root) {
        ProtosPrelude prelude = admittedCallerPrelude(root, callerReference);
        if (prelude == null) {
            prelude =
                    exactCaller(root, callerReference)
                            .prelude()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "polymorphic invocation requires an owning Core prelude"));
        }
        java.util.Optional<ProtosSlotLookupResult> found;
        try {
            found = ProtosValueLookup.lookup(receiver, "call", prelude);
        } catch (UnsupportedOperationException unsupportedRepresentation) {
            throw callSelectionError(root, callerReference);
        }
        if (found.isEmpty() || !(found.get().value() instanceof ProtosClosureValue)) {
            throw callSelectionError(root, callerReference);
        }
        return found.get();
    }

    private static ProtosSignalException callSelectionError(
            ProtosBytecodeRootNode root, Object callerReference) {
        return new ProtosSignalException(
                ProtosCoreErrors.newError(exactCaller(root, callerReference)));
    }

    /**
     * Host-side entry (Tasks, callbacks from Java, embedding): the same
     * dispatch through the uncached nodes. {@code caller} is the exact
     * calling activation.
     */
    static Object callUncached(Object callable, Object[] arguments, ProtosActivation caller) {
        ProtosClosureValue closure = callable instanceof ProtosClosureValue source
                ? source : callable instanceof ProtosBoundMethod method ? method.callable() : null;
        if (closure != null && closure.isPublishedWithoutPhysicalPlanForRuntime()
                && ProtosLanguageContext.currentIfEnteredForRuntime() == null) {
            throw new UnsupportedOperationException(
                    "a published source Closure requires an entered Protos Context");
        }
        // This host-side entry is an observable guest-value boundary, unlike
        // an admitted direct/indirect guest call whose caller may accept carriers.
        // The callee epilogue and internal dispatcher return carriers unchanged.
        Object outcome = ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                .execute(null, false, callable, arguments, caller, null);
        return projectForCaller(outcome, false);
    }

    /**
     * A one-argument send from a numeric generic route: GetMethod selection
     * and the shared dispatcher. A non-terminal route cannot compose a
     * suspension, which is rejected with an Error.
     */
    /**
     * Cold generic path for one-argument operators. The caller must compose
     * the returned continuation with emitDispatchedContinuationComposition.
     * In particular, do not reject a suspended outcome as sendOne(false) does.
     */
    @TruffleBoundary
    static Object sendOneComposable(
            ProtosBytecodeRootNode root,
            Object caller,
            Object receiver,
            String selector,
            Object argument) {
        ProtosActivation activation = exactCaller(root, caller);
        Object method = ProtosExperimentalGetMethodNode.select(
                ProtosNumericValueSupport.guestValue(receiver), selector, root, activation);
        return callFunctionUncached(
                method,
                new Object[] {ProtosNumericValueSupport.guestValue(argument)},
                activation);
    }

    @TruffleBoundary
    static Object sendOne(
            ProtosBytecodeRootNode root,
            Object caller,
            boolean terminal,
            Object receiver,
            String selector,
            Object argument) {
        ProtosActivation activation = exactCaller(root, caller);
        Object method =
                ProtosExperimentalGetMethodNode.select(
                        ProtosNumericValueSupport.guestValue(receiver), selector, root, activation);
        Object outcome =
                callFunctionUncached(
                        method,
                        new Object[] {ProtosNumericValueSupport.guestValue(argument)},
                        activation);
        if (ProtosTailCallContinuation.isSuspended(outcome)) {
            if (terminal) {
                return ProtosTailCallContinuation.defer(outcome);
            }
            ProtosTailCallContinuation.abandon(outcome);
            throw ProtosCoreErrors.signal(activation, ProtosCoreErrors.newError(activation));
        }
        return outcome;
    }

    /** {@link #callUncached} for a function call with {@code supplied} positional arguments. */
    static Object callFunctionUncached(
            Object callable, Object[] supplied, ProtosActivation caller) {
        return callUncached(callable, ProtosFrameArguments.functionCallArguments(supplied), caller);
    }

    /** {@link #callUncached} for a method already selected on {@code receiver}. */
    static Object callMethodUncached(
            ProtosClosureValue method,
            Object receiver,
            ProtosObjectValue methodHome,
            Object[] supplied,
            ProtosActivation caller) {
        return callUncached(
                method,
                ProtosFrameArguments.methodCallArguments(receiver, methodHome, supplied),
                caller);
    }

    /**
     * Host-side entry with no calling activation (embedding, tooling): the
     * callee activation is already materialized and published in argument
     * 0, and the same CallTargets as {@link CallNode} are entered.
     */
    @TruffleBoundary
    static Object callPublishedUncached(ProtosClosureValue closure, ProtosActivation activation) {
        ProtosLanguageContext context = ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException("Closure invocation requires an entered Protos Context");
        }

        if (closure.nativeBody().isPresent()) {
            return context.builtinCallTarget(closure).call(activation, closure);
        }
        RootCallTarget target = functionCallTargetOrFail(closure, context);
        Object[] arguments = ProtosFrameArguments.publishedInvocation(activation, target);
        ProtosReturnHome owned = ProtosFrameArguments.ownedReturnHomeOrNull(arguments);
        if (owned == null) {
            return target.call(arguments);
        }
        try {
            return target.call(arguments);
        } catch (ControlFlowException transfer) {
            return completeOwnedTransfer(owned, transfer);
        }

    }

    private static RootCallTarget functionCallTargetOrFail(
            ProtosClosureValue closure, ProtosLanguageContext context) {
        RootCallTarget target = ProtosClosureCallPreparation.functionCallTarget(closure, context);
        if (target == null) {
            throw new UnsupportedOperationException(
                    "source-less Closure cannot execute through the Bytecode-only runtime");
        }
        return target;
    }

    /**
     * Observes the exact activation of the caller. An argument array here
     * is the running caller root's own current header: publishing it records
     * NEEDS_EXACT_ACTIVATION. It is never retained in a callee's B5[3], whose
     * payload is only null, Prelude, or exact Activation. Frame-null host
     * entry retains its explicit caller instead of recovering a source frame.
     */
    static ProtosActivation exactCaller(ProtosBytecodeRootNode root, Object caller) {
        if (caller instanceof ProtosActivation activation) {
            return activation;
        }
        if (caller instanceof Object[] currentFrameArguments) {
            return ProtosFrameArguments.activation(currentFrameArguments);
        }
        return ProtosFrameArguments.resolveAdmittedCaller(caller);
    }


    /**
     * Reads a transported Prelude or exact Activation, or the running
     * caller root's own admitted header. That array is current-frame input
     * to this helper, never a callee's B5[3] payload. An untransported
     * inherited Prelude registers NEEDS_CALLER_PRELUDE once so subsequent
     * calls transport it; this read itself publishes no activation.
     */
    static ProtosPrelude admittedCallerPrelude(ProtosBytecodeRootNode root, Object caller) {
        if (caller instanceof ProtosPrelude prelude) {
            return prelude;
        }
        if (caller instanceof ProtosActivation.Reference reference) {
            return reference.getPrelude();
        }

        ProtosActivation activation =
                ProtosFrameArguments.transportedCallerActivation(caller);
        if (activation != null) {
            return activation.preludeOrNullForRuntime();
        }
        if (caller instanceof Object[] currentFrameArguments) {
            if (root != null
                    && ProtosFrameArguments.inheritsUntransportedCallerPrelude(
                            currentFrameArguments)) {
                root.requestCallerNeed(
                        ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
            }
            return ProtosFrameArguments.admittedPreludeOrNull(currentFrameArguments);
        }
        return null;
    }


    /** The prelude a caller reference denotes, without publishing anything. */
    static ProtosPrelude callerPrelude(Object caller) {
        if (caller instanceof ProtosPrelude prelude) {
            return prelude;
        }
        if (caller instanceof ProtosActivation.Reference reference) {
            return reference.getPrelude();
        }

        ProtosActivation activation =
                ProtosFrameArguments.transportedCallerActivation(caller);
        if (activation != null) {
            return activation.preludeOrNullForRuntime();
        }
        return caller instanceof Object[] currentFrameArguments
                ? ProtosFrameArguments.preludeOrNull(currentFrameArguments)
                : null;
    }


    static RootCallTarget builtinCallTarget(
            ProtosClosureValue closure, ProtosLanguageContext enteredContext) {
        return enteredContext.builtinCallTarget(closure);
    }

    /** The builtin root of the declaration {@code closure} carries, by indexed read. */
    static RootNode builtinRoot(ProtosLanguage language, ProtosClosureValue closure) {
        return language.builtinRoot(closure.builtinDeclarationOrNullForRuntime());
    }

    @NonIdempotent
    static ProtosLanguageContext currentContext(Node node) {
        ProtosLanguageContext context = ProtosLanguageContext.current(node);
        if (context == null) {
            throw CompilerDirectives.shouldNotReachHere("call dispatch requires an entered Context");
        }
        return context;
    }

    static DirectCallNode createDirectCallNodeOrNull(RootCallTarget target) {
        return target == null ? null : DirectCallNode.create(target);
    }

    static ProtosBytecodeRootNode calleeRootOrNull(RootCallTarget target) {
        return target == null ? null : calleeRootOrNull(target.getRootNode());
    }

    static ProtosBytecodeRootNode calleeRootOrNull(RootNode rootNode) {
        return rootNode instanceof ProtosBytecodeRootNode callee ? callee : null;
    }
}
