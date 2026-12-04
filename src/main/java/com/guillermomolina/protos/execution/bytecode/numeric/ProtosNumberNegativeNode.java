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

import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.LocalAccessor;
import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.bytecode.StoreBytecodeIndex;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.strings.TruffleString;

/**
 * The zero-argument {@code negated} message, the canonical form of prefix
 * minus. The primitive specializations execute only while the behavior
 * selected for the original receiver under the caller's Prelude is the
 * certified source-backed standard Integer or Float {@code negated}, whose
 * own arithmetic selections are proven standard as well; they compute the
 * same exact value as that method without entering its root.
 *
 * <p>A signed-64 receiver other than {@code Long.MIN_VALUE} negates in the
 * host word; {@code Long.MIN_VALUE} and large Integers use the exact Integer
 * subtraction kernel with zero as the left operand, exactly as the standard
 * {@code 0 - this}. A Float receiver flips its sign, which preserves both
 * zeros, subnormals, both infinities and semantic NaN.
 *
 * <p>When the standard selection is not proven, the behavior actually
 * selected for the receiver is invoked as an ordinary zero-argument send:
 * {@code GetMethod} binds the original receiver and its methodHome and the
 * shared nilary call dispatches it, so Errors, non-local control transfers
 * and suspensions are those of the ordinary send.
 *
 * <p>The operation writes its result to the constant {@code outcome}
 * local and answers whether that result is a suspended invocation that the
 * site must compose.
 */
@GenerateUncached
@GenerateInline(false)
@ConstantOperand(type = LocalAccessor.class, name = "outcome")
@OperationProxy.Proxyable(allowUncached = true, storeBytecodeIndex = false)
abstract class ProtosNumberNegativeNode extends Node {
    static final String SELECTOR = "negated";

    abstract boolean execute(VirtualFrame frame, LocalAccessor outcome, Object operand);

    @Specialization(guards = {"operand != MIN_VALUE", "selection.execute(frame, SELECTOR, operand)"})
    static boolean doLong(VirtualFrame frame, LocalAccessor outcome, long operand,
            @Shared("selection") @Cached ProtosNumericSelectionNode selection,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode) {
        outcome.setLong(bytecode, frame, -operand);
        return false;
    }

    @Specialization(guards = "selection.execute(frame, SELECTOR, operand)")
    static boolean doDouble(VirtualFrame frame, LocalAccessor outcome, double operand,
            @Shared("selection") @Cached ProtosNumericSelectionNode selection,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode) {
        outcome.setDouble(bytecode, frame, -operand);
        return false;
    }

    @Fallback
    @StoreBytecodeIndex
    @InliningCutoff
    static boolean doGeneric(VirtualFrame frame, LocalAccessor outcome, Object operand,
            @Bind Node node,
            @Shared("selection") @Cached ProtosNumericSelectionNode selection,
            @Cached ProtosExperimentalGetMethodNode getMethod,
            @Cached ProtosCallNilaryMethodNode call,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode) {
        if (ProtosNumericValueSupport.isCurrentInteger(operand)
                && selection.execute(frame, SELECTOR, operand)) {
            return ProtosBytecodeRootNode.StoreAndTestContinuation.storeResult(
                    outcome,
                    ProtosNumberFactory.subtract(
                            ProtosNumberFactory.prelude(node, frame), 0L, operand),
                    frame, bytecode);
        }
        Object method = getMethod.execute(
                frame, SELECTOR_NAME, false, ProtosNumericValueSupport.guestValue(operand));
        return ProtosBytecodeRootNode.StoreAndTestContinuation.storeResult(
                outcome, call.execute(frame, false, method), frame, bytecode);
    }

    static final long MIN_VALUE = Long.MIN_VALUE;

    static final TruffleString SELECTOR_NAME =
            TruffleString.fromJavaStringUncached(SELECTOR, TruffleString.Encoding.UTF_16);

    /* The bytecode node executing this operation, resolved from the proxied node. */
    static BytecodeNode bytecodeOf(Node node) {
        return BytecodeNode.get(node);
    }
}
