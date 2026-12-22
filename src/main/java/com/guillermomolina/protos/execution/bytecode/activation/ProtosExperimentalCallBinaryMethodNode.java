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

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.ForceQuickening;
import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Exclusive;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.object.PropertyGetter;
import com.oracle.truffle.api.object.Shape;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;

/**
 * Fixed-arity Protos Bytecode DSL call operation.
 *
 * Ordinary CALL2 receives two positional arguments. Immediate SEND1
 * receives an independently transported receiver and one positional
 * argument. Both use the existing B5 frame layout and dispatcher family.
 *
 * <p>SEND1 invokes the callable GetMethod already selected: a raw source
 * Closure through the identity-keyed {@link #callDirectSourceSend}, then
 * {@link #callSourceSendOverflow}; every other callable through
 * {@link #callGenericSend}. Both share one CallNode and neither replaces the
 * direct PIC, so a native or foreign invocation at a site never prevents a
 * later source method from specializing.
 */
@GenerateUncached
@GenerateInline(false)
@ConstantOperand(type = boolean.class, name = "terminal")
@ConstantOperand(type = boolean.class, name = "methodSend")
@OperationProxy.Proxyable(allowUncached = true, storeBytecodeIndex = true)
abstract class ProtosExperimentalCallBinaryMethodNode extends Node {

    static PropertyGetter callSlotGetter(Shape shape) {
        return ProtosFunctionCallDispatchers.callSlotGetter(shape);
    }

    abstract Object execute(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            Object callable,
            Object a0,
            Object a1);

    @ForceQuickening
    @Specialization(
            guards = {
                    "methodSend",
                    "isSourceFunction(callable)",
                    "isSingleContext()",
                    "callable == cachedCallable",
                    "callNode != null",
                    "phaseAdmissible(calleeRootOrNull(callNode))"
            },
            assumptions = {"cachedCallable.codeStableAssumptionForRuntime()", "calleeRootOrNull(callNode).callerNeedsStability()"},
            excludeForUncached = true,
            limit = "3")
    static Object callDirectSourceSend(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            ProtosClosureValue callable,
            Object receiver,
            Object a0,
            @Bind Node inliningTarget,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Cached(value = "callable", weak = true)
                    ProtosClosureValue cachedCallable,
            @Cached("createDirectCallNodeOrNull(singleContextTargetOrNull(cachedCallable, rootOf($node)))")
                    DirectCallNode callNode,
            @Bind("calleeRootOrNull(callNode)")
                    ProtosBytecodeRootNode cachedCallee,
            @Cached("classifyMethodReturnHome(cachedCallable, calleeRootOrNull(callNode))")
                    ProtosFunctionCallDispatchers.ReturnHomeMode cachedHomeMode,
            @Exclusive @Cached ProtosFunctionCallDispatchers.FunctionDirectInvokeNode invoke,
            @Exclusive @Cached ProtosFunctionCallDispatchers.PrepareInvocationTaskNode prepareTask,
            @Exclusive @Cached InlinedConditionProfile suspensionPresence) {
        Object[] arguments = ProtosFrameArguments.dispatchedCall1(
                null, receiver, receiverHomeOrNull(receiver),
                null, null, a0);
        Object outcome = ProtosFunctionCallDispatchers.invokeCachedClosure(
                frame, inliningTarget, cachedHomeMode, prepareTask, suspensionPresence, invoke,
                callNode, cachedCallee, callable, arguments, null);
        // The cached effective root's compilation-final proof: a proven body
        // never yields a suspended outcome, so no terminal classification.
        if (cachedCallee.provablyNonSuspendingBody()) {
            return outcome;
        }
        return outcome;
    }

    static ProtosFunctionCallDispatchers.ReturnHomeMode classifyReturnHome(
            ProtosClosureValue closure, ProtosBytecodeRootNode callee) {
        return ProtosFunctionCallDispatchers.classifyReturnHome(closure, callee);
    }

    /*
     * A raw source-method SEND is statically an immediate method invocation:
     * it owns its effective home and never runs under the captured one.
     */
    static ProtosFunctionCallDispatchers.ReturnHomeMode classifyMethodReturnHome(
            ProtosClosureValue closure, ProtosBytecodeRootNode callee) {
        return ProtosFunctionCallDispatchers.classifyReturnHome(closure, callee, true);
    }

    /*
     * Ordinary CALL2 of a source function: identity-keyed direct-call
     * cache. The canonical `call` selection is checked before the cached
     * target is used.
     */
    @ForceQuickening
    @ForceQuickening("callSelection")
    @Specialization(
            guards = {
                    "!methodSend",
                    "isSourceFunction(callable)",
                    "isSingleContext()",
                    "canonicalCallSelected(callable, rootSelection, cachedShape, cachedLocalCallGetter)",
                    "callable == cachedCallable",
                    "callNode != null",
                    "phaseAdmissible(calleeRootOrNull(callNode))"
            },
            assumptions = {"cachedCallable.codeStableAssumptionForRuntime()", "calleeRootOrNull(callNode).callerNeedsStability()"},
            excludeForUncached = true,
            limit = "3")
    static Object callCachedClosure(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            ProtosClosureValue callable,
            Object a0,
            Object a1,
            @Bind Node inliningTarget,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Cached(value = "callable", weak = true)
                    ProtosClosureValue cachedCallable,
            @Exclusive @Cached(value = "rootCallSelection()", allowUncached = true)
                    ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
            @Exclusive @Cached(value = "callable.getShape()", allowUncached = true)
                    Shape cachedShape,
            @Exclusive @Cached(
                    value = "callSlotGetter(cachedShape)",
                    allowUncached = true)
                    PropertyGetter cachedLocalCallGetter,
            @Cached("createDirectCallNodeOrNull(singleContextTargetOrNull(cachedCallable, rootOf($node)))")
                    DirectCallNode callNode,
            @Bind("calleeRootOrNull(callNode)")
                    ProtosBytecodeRootNode cachedCallee,
            @Cached("classifyReturnHome(cachedCallable, calleeRootOrNull(callNode))")
                    ProtosFunctionCallDispatchers.ReturnHomeMode cachedHomeMode,
            @Exclusive @Cached ProtosFunctionCallDispatchers.FunctionDirectInvokeNode invoke,
            @Exclusive @Cached ProtosFunctionCallDispatchers.PrepareInvocationTaskNode prepareTask,
            @Exclusive @Cached InlinedConditionProfile suspensionPresence) {
        Object[] arguments = ProtosFrameArguments.dispatchedCall2(
                null, ProtosFrameArguments.functionCallMarker(),
                null, null, null, a0, a1);
        Object outcome = ProtosFunctionCallDispatchers.invokeCachedClosure(
                frame, inliningTarget, cachedHomeMode, prepareTask, suspensionPresence, invoke,
                callNode, cachedCallee, callable, arguments, null);
        // The cached effective root's compilation-final proof: a proven body
        // never yields a suspended outcome, so no terminal classification.
        if (cachedCallee.provablyNonSuspendingBody()) {
            return outcome;
        }
        return outcome;
    }

    /*
     * CALL2 of source Closures past the identity cache whose `call` selection is canonical: the
     * shared CallNode, which keeps the target-keyed and megamorphic tiers, replacing the
     * identity entries. A Closure with another `call` behavior takes the generic call and
     * leaves them installed.
     */
    @ForceQuickening("callSelection")
    @Specialization(
            guards = {
                    "!methodSend",
                    "isSourceFunction(callable)",
                    "hasCanonicalCallSelection(callable, rootSelection)"
            },
            replaces = "callCachedClosure")
    @InliningCutoff
    static Object callSourceOverflow(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            ProtosClosureValue callable,
            Object a0,
            Object a1,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Exclusive @Cached(value = "rootCallSelection()", allowUncached = true)
                    ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
            @Shared("callNode") @Cached ProtosFunctionCallDispatchers.CallNode call) {
        Object outcome = call.execute(
                frame, terminal, callable,
                ProtosFrameArguments.dispatchedCall2(
                        null, ProtosFrameArguments.functionCallMarker(),
                        null, null, null, a0, a1),
                null, root);
        return outcome;
    }

    /*
     * Ordinary CALL2 of any other callable, bound methods included: the same CallNode,
     * which performs the complete ordinary `call` selection. It leaves the source
     * identity entries installed.
     */
    @ForceQuickening("callSelection")
    @Specialization(guards = "!methodSend")
    @InliningCutoff
    static Object call(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            Object callable,
            Object a0,
            Object a1,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Shared("callNode") @Cached ProtosFunctionCallDispatchers.CallNode call) {
        Object outcome = call.execute(
                frame, terminal, callable,
                ProtosFrameArguments.dispatchedCall2(
                        null, ProtosFrameArguments.functionCallMarker(),
                        null, null, null, a0, a1),
                null, root);
        return outcome;
    }

    @ForceQuickening
    @Specialization(guards = {"methodSend", "isStandardBytesAdd(method)"})
    static long callStandardBytesAdd(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            ProtosBoundMethod method,
            Object receiver,
            long value,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root) {
        // Immediate append cannot suspend, so terminal completion is the value itself.
        return appendStandardBytes(frame, root, method, value);
    }

    static boolean isStandardBytesAdd(ProtosBoundMethod method) {
        return method.receiver() instanceof ProtosBytesValue
                && ProtosStandardBytesProtocol.isStandardAddBehavior(method.callable());
    }

    static long appendStandardBytes(
            VirtualFrame frame, ProtosBytecodeRootNode root,
            ProtosBoundMethod method, long value) {
        ProtosBytesValue bytes = (ProtosBytesValue) method.receiver();
        // Read mutable state on every invocation; selection has already happened.
        if (!bytes.isOpen() || value < 0 || value > 255) {
            throw new ProtosSignalException(ProtosCoreErrors.newOccurrence(
                    ProtosCoreErrors.requireBootstrappedPrelude(
                            ProtosFrameArguments.admittedPreludeOrNull(frame.getArguments())),
                    ProtosCoreErrors.StandardError.ERROR));
        }
        return bytes.indexedAddLong(value);
    }

    /*
     * SEND1 of a raw source method the direct PIC does not admit (past its limit, a
     * multi-Context engine, or a Closure without a single-Context target): the CallNode
     * shared with the generic SEND1, which invokes the already selected method without
     * repeating selection. It does not replace the installed direct PIC entries.
     */
    @Specialization(guards = {"methodSend", "isSourceFunction(callable)"})
    @InliningCutoff
    static Object callSourceSendOverflow(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            ProtosClosureValue callable,
            Object receiver,
            Object a0,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Shared("sendNode") @Cached ProtosFunctionCallDispatchers.CallNode call) {
        Object[] arguments = ProtosFrameArguments.dispatchedCall1(
                null, receiver, receiverHomeOrNull(receiver),
                null, null, a0);
        Object outcome = call.execute(
                frame, terminal, callable, arguments,
                null, root);
        return outcome;
    }

    /*
     * Every other SEND1: bound methods (source or native), native methods, foreign
     * callables and any other callable value, through the same CallNode. Its guard
     * excludes raw source methods, so a native or bound send at the site never prevents
     * a later raw source method from installing a direct PIC entry. Its B5 suffix still
     * contains exactly one supplied positional argument.
     */
    @Specialization(guards = {"methodSend", "!isRawSourceMethod(callable)"})
    @InliningCutoff
    static Object callGenericSend(
            VirtualFrame frame,
            boolean terminal,
            boolean methodSend,
            Object callable,
            Object receiver,
            Object a0,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode,
            @Bind("bytecode.getBytecodeIndex(frame)") int bytecodeIndex,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Shared("sendNode") @Cached ProtosFunctionCallDispatchers.CallNode call) {
        Object[] arguments = ProtosFrameArguments.dispatchedCall1(
                null, receiver, receiverHomeOrNull(receiver),
                null, null, a0);

        if (callable instanceof ProtosBoundMethod method) {
            ProtosFrameArguments.bindMethod(
                    arguments, method.receiver(), method.methodHome());
        }

        Object outcome = call.execute(
                frame, terminal, callable, arguments,
                null, root);
        return outcome;
    }

    /*
     * Local DSL expression entry points shared with the unary source PIC.
     * They retain its admission and target-selection contract.
     */
    @NonIdempotent
    static boolean phaseAdmissible(ProtosBytecodeRootNode callee) {
        return ProtosFunctionCallDispatchers.phaseAdmissible(callee);
    }

    @Idempotent
    static boolean isSingleContext() {
        return ProtosFunctionCallDispatchers.isSingleContext();
    }

    static RootCallTarget singleContextTargetOrNull(
            ProtosClosureValue callable,
            ProtosBytecodeRootNode root) {
        return ProtosFunctionCallDispatchers.singleContextTargetOrNull(
                callable, root);
    }

    static DirectCallNode createDirectCallNodeOrNull(
            RootCallTarget target) {
        return ProtosFunctionCallDispatchers.createDirectCallNodeOrNull(
                target);
    }

    static ProtosBytecodeRootNode calleeRootOrNull(
            DirectCallNode callNode) {
        return ProtosFunctionCallDispatchers.calleeRootOrNull(
                callNode == null
                        ? null
                        : (RootCallTarget) callNode.getCallTarget());
    }

    static ProtosObjectValue receiverHomeOrNull(Object receiver) {
        return receiver instanceof ProtosObjectValue object ? object : null;
    }


    static ProtosStandardObjectProtocol.CanonicalRootCallSelection
            rootCallSelection() {
        return ProtosStandardObjectProtocol
                .canonicalRootCallSelectionOrNullForRuntime();
    }

    // The cached Shape proves only local `call` slot presence; a present
    // slot may be reassigned, so its value is checked on every execution.
    @NonIdempotent
    static boolean canonicalCallSelected(
            ProtosClosureValue callable,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection,
            Shape cachedShape,
            PropertyGetter cachedLocalCallGetter) {
        return ProtosFunctionCallDispatchers.hasCanonicalCallSelectionForShape(
                callable, selection, cachedShape, cachedLocalCallGetter);
    }

    /*
     * The canonical `call` selection without a Shape-keyed cache: past the identity cache a
     * source Closure leaves it only while ordinary `call` selection would run its own body.
     * Observes the current selection, so it is evaluated on every execution.
     */
    @NonIdempotent
    static boolean hasCanonicalCallSelection(
            ProtosClosureValue callable,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection) {
        return ProtosFunctionCallDispatchers.hasCanonicalCallSelection(callable, selection);
    }

    /* A raw source Closure: the callables the direct PIC and its overflow own. */
    static boolean isRawSourceMethod(Object callable) {
        return callable instanceof ProtosClosureValue closure && isSourceFunction(closure);
    }

    static boolean isSourceFunction(ProtosClosureValue callable) {
        return ProtosFunctionCallDispatchers.CallNode.isSourceFunction(callable);
    }

    // Proxy nodes bind through their operation node. The interpreter stores
    // this call site's index in its frame before entering the proxy.
    static BytecodeNode bytecodeOf(Node node) {
        return BytecodeNode.get(node);
    }

    static ProtosBytecodeRootNode rootOf(Node node) {
        return (ProtosBytecodeRootNode)
                BytecodeNode.get(node).getBytecodeRootNode();
    }
}
