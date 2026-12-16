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
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosComplexNumericSupport;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import java.util.List;

/**
 * The standard exact-owner recognition operation.
 * Installation authority belongs to the invoked body, while the
 * adopted executable consumes only the receiver and supplied value.
 */
final class ProtosStandardRecognition {

    private ProtosStandardRecognition() {}

    static ProtosNativeClosureBody body(ProtosObjectValue owner) {
        return new Body(owner);
    }

    private static final class Body implements ProtosNativeClosureBody {
        private final ProtosObjectValue owner;

        private Body(ProtosObjectValue owner) {
            this.owner = owner;
        }

        @Override
        public Object execute(
                ProtosActivation activation, List<?> supplied) {
            var declaration = activation.invokedClosureOrNullForRuntime()
                    .builtinDeclarationOrNullForRuntime();
            var node = (RecognizesNode) declaration.kernelFactoryOrNull()
                    .getUncachedInstance();
            int count = supplied.size();

            return node.executeWithCount(
                    this,
                    activation.receiver(),
                    activation.preludeOrNullForRuntime(),
                    count,
                    count == 1 ? supplied.get(0) : null);
        }
    }

    abstract static class RecognizesNode extends ProtosBuiltinKernelNode {

        @Override
        final Object execute(
                VirtualFrame frame, ProtosNativeClosureBody body) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);

            return executeWithCount(
                    (Body) body,
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 1 ? argument(arguments, 0) : null);
        }

        final boolean executeWithCount(
                Body body,
                Object receiver,
                ProtosPrelude prelude,
                int suppliedCount,
                Object value) {
            if (receiver != body.owner || suppliedCount != 1) {
                throw ProtosBuiltinKernelNode.error(prelude);
            }

            return executeRecognition(value);
        }

        abstract boolean executeRecognition(Object value);
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class StringNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return value instanceof ProtosStringValue;
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class IntegerNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosNumericValueSupport.isCurrentInteger(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class SmallIntegerNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosNumericValueSupport.isIntegerInLongRange(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class BigIntegerNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosNumericValueSupport.isLargeInteger(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class FractionNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosNumericValueSupport.isFraction(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class FloatNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosNumericValueSupport.isCurrentFloat(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class ComplexNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return ProtosComplexNumericSupport.isComplex(value);
        }
    }

    @GenerateNodeFactory
    @GenerateUncached
    abstract static class ArrayNode extends RecognizesNode {

        @Specialization
        static boolean doRecognizes(Object value) {
            return value instanceof ProtosArrayValue;
        }
    }
}
