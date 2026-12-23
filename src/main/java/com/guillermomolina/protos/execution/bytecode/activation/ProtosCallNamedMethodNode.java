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

import com.guillermomolina.protos.execution.ProtosNamedArgumentAssociation.Placement;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Exclusive;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.object.PropertyGetter;
import com.oracle.truffle.api.object.Shape;

/**
 * The {@code CallNamedMethod} operation: a call of an evaluated callable with
 * at least one named argument and no spread. {@code supplied} holds every
 * argument value in source order; {@code labels} is parallel to it, with null
 * for a positional argument.
 *
 * <p>Where each value goes depends only on the labels of the site and the
 * parameters of the selected definition, so it is computed once per
 * definition. The placed arguments are then those of an ordinary call. An
 * association that is invalid, a custom {@code call}, a construction and a
 * native callable take the general entry, which selects and associates on
 * every call and signals the Errors.
 */
@GenerateUncached
@GenerateInline(false)
@ConstantOperand(type = String[].class, name = "labels")
@OperationProxy.Proxyable(allowUncached = true, storeBytecodeIndex = true)
abstract class ProtosCallNamedMethodNode extends Node {

    abstract Object execute(
            VirtualFrame frame, String[] labels, Object callable, Object[] supplied);

    /* A Closure whose `call` selection is the standard one runs its own body. */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSourceFunction(callable)",
                "callable.definition() == cachedDefinition",
                "placement != null",
                "hasCanonicalCallSelectionForShape(callable, rootSelection, cachedShape, cachedLocalCallGetter)"
            },
            limit = "3")
    static Object callFunction(
            VirtualFrame frame,
            String[] labels,
            ProtosClosureValue callable,
            Object[] supplied,
            @Bind Node inliningTarget,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Cached("callable.definition()") CanonicalClosure cachedDefinition,
            @Cached("placementOrNull(labels, cachedDefinition)") Placement placement,
            @Cached("rootCallSelection()")
                    ProtosStandardObjectProtocol.CanonicalRootCallSelection rootSelection,
            @Cached("callable.getShape()") Shape cachedShape,
            @Cached("callSlotGetter(cachedShape)") PropertyGetter cachedLocalCallGetter,
            @Exclusive @Cached ProtosFunctionCallDispatchers.FunctionCachedCallNode call) {
        return call.execute(
                frame, inliningTarget, false, callable,
                ProtosFrameArguments.functionCallArguments(placement.place(supplied)),
                null, root, ProtosFunctionCallDispatchers.currentContext(inliningTarget));
    }

    /* A method is already selected, so no `call` selection applies. */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSourceFunction(method.callable())",
                "method.callable().definition() == cachedDefinition",
                "placement != null"
            },
            limit = "3")
    static Object callMethod(
            VirtualFrame frame,
            String[] labels,
            ProtosBoundMethod method,
            Object[] supplied,
            @Bind Node inliningTarget,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Cached("method.callable().definition()") CanonicalClosure cachedDefinition,
            @Cached("placementOrNull(labels, cachedDefinition)") Placement placement,
            @Exclusive @Cached ProtosFunctionCallDispatchers.FunctionCachedCallNode call) {
        return call.execute(
                frame, inliningTarget, false, method.callable(),
                ProtosFrameArguments.methodCallArguments(
                        method.receiver(), method.methodHome(), placement.place(supplied)),
                null, root, ProtosFunctionCallDispatchers.currentContext(inliningTarget));
    }

    @Specialization
    @InliningCutoff
    static Object callGeneral(
            VirtualFrame frame, String[] labels, Object callable, Object[] supplied) {
        return ProtosFunctionCallDispatchers.callNamed(
                callable, labels, supplied, ProtosFrameArguments.activation(frame));
    }

    static boolean isSourceFunction(ProtosClosureValue callable) {
        return ProtosFunctionCallDispatchers.CallNode.isSourceFunction(callable);
    }

    static Placement placementOrNull(String[] labels, CanonicalClosure definition) {
        return Placement.ofOrNull(labels, definition.parameters());
    }

    static ProtosStandardObjectProtocol.CanonicalRootCallSelection rootCallSelection() {
        return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
    }

    static PropertyGetter callSlotGetter(Shape shape) {
        return ProtosFunctionCallDispatchers.callSlotGetter(shape);
    }

    // The cached Shape proves only slot presence; a present `call` slot may
    // be reassigned, so its value is read on every execution.
    @NonIdempotent
    static boolean hasCanonicalCallSelectionForShape(
            ProtosClosureValue closure,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection,
            Shape cachedShape,
            PropertyGetter cachedLocalCallGetter) {
        return ProtosFunctionCallDispatchers.hasCanonicalCallSelectionForShape(
                closure, selection, cachedShape, cachedLocalCallGetter);
    }

    static ProtosBytecodeRootNode rootOf(Node node) {
        return ProtosCallVarargsMethodNode.rootOf(node);
    }
}
