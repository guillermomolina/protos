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
import com.oracle.truffle.api.source.SourceSection;

/**
 * The standard binary Integer bitwise and shift operations {@code bitAnd},
 * {@code bitOr}, {@code bitXor}, {@code shiftLeft} and {@code shiftRight},
 * named by the constant {@code selector}. The primitive specialization
 * executes only while the standard operation is the behavior selected for
 * the original receiver under the caller's Prelude and its exact result is a
 * signed-64 value. The generic specialization re-checks the selection: a
 * standard selection completes with the exact Integer kernels; any other
 * selection invokes the selected implementation through
 * {@link ProtosNumericOverloadNode}, whose result (including a suspended
 * invocation) is the exact result of this operation.
 *
 * <p>Shift counts are never reduced modulo the host word width: the
 * primitive specialization admits only counts in {@code [0, 63]}, and every
 * other count takes the exact path.
 *
 * <p>The operation writes a completed result to its constant destination.
 * A pending result is retained in the private {@code outcome} local;
 * the operation answers whether continuation composition is required.
 */
@GenerateUncached
@GenerateInline(false)
@ConstantOperand(type = String.class, name = "selector")
@ConstantOperand(type = boolean.class, name = "terminal")
@ConstantOperand(type = LocalAccessor.class, name = "outcome")
@ConstantOperand(type = LocalAccessor.class, name = "commitDestination")
@ConstantOperand(type = boolean.class, name = "commitToCell")
@ConstantOperand(type = SourceSection.class, name = "assignmentSection")
@OperationProxy.Proxyable(allowUncached = true, storeBytecodeIndex = false)
abstract class ProtosIntegerBitwiseNode extends Node {
    static final String AND = "bitAnd";
    static final String OR = "bitOr";
    static final String XOR = "bitXor";
    static final String SHIFT_LEFT = "shiftLeft";
    static final String SHIFT_RIGHT = "shiftRight";

    abstract boolean execute(VirtualFrame frame, String selector, boolean terminal,
            LocalAccessor outcome, LocalAccessor commitDestination, boolean commitToCell,
            SourceSection assignmentSection, Object left, Object right);

    @Specialization(guards = {"selection.execute(frame, selector, left)",
            "isPrimitiveResult(selector, left, right)"})
    @StoreBytecodeIndex
    static boolean doLL(VirtualFrame frame, String selector, boolean terminal,
            LocalAccessor outcome, LocalAccessor commitDestination, boolean commitToCell,
            SourceSection assignmentSection, long left, long right,
            @Shared("selection") @Cached ProtosNumericSelectionNode selection,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode) {
        long result = primitiveResult(selector, left, right);
        if (commitToCell) {
            outcome.setLong(bytecode, frame, result);
            ProtosBytecodeRootNode.StoreAndTestContinuation.commitCompletedCell(
                    commitDestination, outcome, assignmentSection, frame, bytecode);
        } else {
            commitDestination.setLong(bytecode, frame, result);
        }
        return false;
    }

    @Fallback
    @StoreBytecodeIndex
    @InliningCutoff
    static boolean doGeneric(VirtualFrame frame, String selector, boolean terminal,
            LocalAccessor outcome, LocalAccessor commitDestination, boolean commitToCell,
            SourceSection assignmentSection, Object left, Object right,
            @Bind Node node,
            @Bind("rootOf($node)") ProtosBytecodeRootNode root,
            @Shared("selection") @Cached ProtosNumericSelectionNode selection,
            @Cached ProtosNumericOverloadNode overload,
            @Bind("bytecodeOf($node)") BytecodeNode bytecode) {
        if (!selection.execute(frame, selector, left)) {
            return ProtosBytecodeRootNode.StoreAndTestContinuation.storeResultAndCommit(
                    outcome, commitDestination, commitToCell, assignmentSection,
                    overload.execute(frame, terminal, selector, left, right,
                    root, bytecode, bytecode.getBytecodeIndex(frame)), frame, bytecode);
        }
        return ProtosBytecodeRootNode.StoreAndTestContinuation.storeResultAndCommit(
                outcome, commitDestination, commitToCell, assignmentSection,
                ProtosNumericOperationSupport.bitwise(root, frame, left, selector, right),
                frame, bytecode);
    }

    /**
     * Whether the exact result of the selected operation on two signed-64
     * operands is itself a signed-64 value computed by the host operator.
     * A shift requires a count in {@code [0, 63]}; a left shift additionally
     * requires that the arithmetic reverse shift recovers the operand.
     */
    static boolean isPrimitiveResult(String selector, long left, long right) {
        if (SHIFT_LEFT.equals(selector)) {
            return 0L <= right && right < Long.SIZE && ((left << right) >> right) == left;
        }
        if (SHIFT_RIGHT.equals(selector)) {
            return 0L <= right && right < Long.SIZE;
        }
        return true;
    }

    /* The host result of an operation admitted by isPrimitiveResult. */
    private static long primitiveResult(String selector, long left, long right) {
        if (AND.equals(selector)) {
            return left & right;
        }
        if (OR.equals(selector)) {
            return left | right;
        }
        if (XOR.equals(selector)) {
            return left ^ right;
        }
        if (SHIFT_LEFT.equals(selector)) {
            return left << right;
        }
        return left >> right;
    }

    static ProtosBytecodeRootNode rootOf(Node node) {
        return (ProtosBytecodeRootNode) BytecodeNode.get(node).getBytecodeRootNode();
    }

    /* The bytecode node executing this operation, resolved from the proxied node. */
    static BytecodeNode bytecodeOf(Node node) {
        return BytecodeNode.get(node);
    }
}
