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

    static ProtosNativeClosureBody body(
            ProtosObjectValue owner,
            ProtosBuiltinDeclaration declaration) {
        return switch (declaration) {
            case INTEGER_RECOGNIZES -> new IntegerBody(owner);
            case SMALL_INTEGER_RECOGNIZES -> new SmallIntegerBody(owner);
            case BIG_INTEGER_RECOGNIZES -> new BigIntegerBody(owner);
            case STANDARD_FLOAT_PROTOCOL_RECOGNIZES -> new FloatBody(owner);
            case STANDARD_FRACTION_PROTOCOL_RECOGNIZES -> new FractionBody(owner);
            case COMPLEX_RECOGNIZES -> new ComplexBody(owner);
            case STANDARD_STRING_PROTOCOL_RECOGNIZES -> new StringBody(owner);
            case STANDARD_ARRAY_PROTOCOL_RECOGNIZES -> new ArrayBody(owner);
            default -> throw new IllegalArgumentException(
                    "Not a standard recognition declaration: " + declaration);
        };
    }

    abstract static class Body implements ProtosNativeClosureBody {
        private final ProtosObjectValue owner;

        private Body(ProtosObjectValue owner) {
            this.owner = owner;
        }

        final Object checkedValue(
                Object receiver,
                ProtosPrelude prelude,
                int suppliedCount,
                Object value) {
            if (receiver != owner || suppliedCount != 1) {
                throw ProtosBuiltinKernelNode.error(prelude);
            }

            return value;
        }

        abstract boolean matches(Object value);

        @Override
        public final Object execute(
                ProtosActivation activation, List<?> supplied) {
            int count = supplied.size();

            return matches(checkedValue(
                    activation.receiver(),
                    activation.preludeOrNullForRuntime(),
                    count,
                    count == 1 ? supplied.get(0) : null));
        }
    }

    static final class IntegerBody extends Body {
        private IntegerBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosNumericValueSupport.isCurrentInteger(value);
        }
    }

    static final class SmallIntegerBody extends Body {
        private SmallIntegerBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosNumericValueSupport.isIntegerInLongRange(value);
        }
    }

    static final class BigIntegerBody extends Body {
        private BigIntegerBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosNumericValueSupport.isLargeInteger(value);
        }
    }

    static final class FloatBody extends Body {
        private FloatBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosNumericValueSupport.isCurrentFloat(value);
        }
    }

    static final class FractionBody extends Body {
        private FractionBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosNumericValueSupport.isFraction(value);
        }
    }

    static final class ComplexBody extends Body {
        private ComplexBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return ProtosComplexNumericSupport.isComplex(value);
        }
    }

    static final class StringBody extends Body {
        private StringBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return value instanceof ProtosStringValue;
        }
    }

    static final class ArrayBody extends Body {
        private ArrayBody(ProtosObjectValue owner) {
            super(owner);
        }

        @Override
        boolean matches(Object value) {
            return value instanceof ProtosArrayValue;
        }
    }

    @GenerateNodeFactory
    abstract static class RecognizesNode extends ProtosBuiltinKernelNode {

        private static Object checkedValue(
                VirtualFrame frame,
                Body body) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);

            return body.checkedValue(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 1 ? argument(arguments, 0) : null);
        }

        @Specialization
        static boolean doInteger(
                VirtualFrame frame,
                IntegerBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doSmallInteger(
                VirtualFrame frame,
                SmallIntegerBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doBigInteger(
                VirtualFrame frame,
                BigIntegerBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doFloat(
                VirtualFrame frame,
                FloatBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doFraction(
                VirtualFrame frame,
                FractionBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doComplex(
                VirtualFrame frame,
                ComplexBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doString(
                VirtualFrame frame,
                StringBody body) {
            return body.matches(checkedValue(frame, body));
        }

        @Specialization
        static boolean doArray(
                VirtualFrame frame,
                ArrayBody body) {
            return body.matches(checkedValue(frame, body));
        }
    }
}
