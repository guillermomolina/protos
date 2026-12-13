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

import com.guillermomolina.protos.runtime.ProtosBinary64Rounding;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFloatValue;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosComplexArithmetic;
import com.guillermomolina.protos.runtime.ProtosComplexNumericSupport;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

public final class ProtosStandardIntegerProtocol {
    private ProtosStandardIntegerProtocol() {}

    public static void install(ProtosObjectValue integerPrototype) {
        Objects.requireNonNull(integerPrototype, "integerPrototype");
        requireSourceBackedClosure(integerPrototype, "negated");

        installRecognizer(
                integerPrototype, "Integer", ProtosBuiltinDeclaration.INTEGER_RECOGNIZES, ProtosNumericValueSupport::isCurrentInteger);

        installCanonical(integerPrototype, CanonicalIntegerOperation.ADD);
        installCanonical(integerPrototype, CanonicalIntegerOperation.SUBTRACT);
        installCanonical(integerPrototype, CanonicalIntegerOperation.MULTIPLY);
        installCanonical(integerPrototype, CanonicalIntegerOperation.EXACT_DIVIDE);
        installCanonical(integerPrototype, CanonicalIntegerOperation.QUOTIENT);
        installCanonical(integerPrototype, CanonicalIntegerOperation.REMAINDER);
        installSourceBackedSelector(integerPrototype, "_coreIntegerPercent", "%");
        installCanonical(integerPrototype, CanonicalIntegerOperation.AND);
        installCanonical(integerPrototype, CanonicalIntegerOperation.OR);
        installCanonical(integerPrototype, CanonicalIntegerOperation.XOR);
        installBitNot(integerPrototype);
        installCanonical(integerPrototype, CanonicalIntegerOperation.SHIFT_LEFT);
        installCanonical(integerPrototype, CanonicalIntegerOperation.SHIFT_RIGHT);
    }

    /**
     * The standard unbounded two's-complement {@code bitNot}. It is an
     * ordinary native slot of the common Integer prototype, dispatched and overridable like
     * any other message; no guarded fast path admits it.
     */
    private static void installBitNot(ProtosObjectValue integerPrototype) {
        if (integerPrototype.hasLocalSlot("bitNot")) {
            throw new IllegalStateException("Core Integer already defines a local bitNot slot");
        }
        integerPrototype.createLocalSlot(
                "bitNot",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_INTEGER_PROTOCOL_BIT_NOT,
                        (activation, supplied) -> {
                            Object receiver = requireIntegerReceiver(activation);
                            if (!supplied.isEmpty()) {
                                throw new ProtosSignalException(
                                        ProtosCoreErrors.newError(activation));
                            }
                            ProtosPrelude prelude = activation.prelude().orElseThrow(
                                    () -> new IllegalStateException(
                                            "Integer bitwise operation requires Core prelude"));
                            return ProtosNumericValueSupport.bitNotInteger(receiver, prelude);
                        }));
    }

    /**
     * D197-C (I090): installs the trusted recognizers of the two concrete Integer families.
     * Membership is decided from the exact current representation alone (signed-64 versus large),
     * never by delegation or by sending a message to the candidate. The concrete prototypes
     * receive no arithmetic and no factory: they inherit the common Integer operations, whose
     * canonical home remains the common Integer prototype.
     */
    public static void installConcreteRecognizers(
            ProtosObjectValue smallIntegerPrototype,
            ProtosObjectValue bigIntegerPrototype) {
        Objects.requireNonNull(smallIntegerPrototype, "smallIntegerPrototype");
        Objects.requireNonNull(bigIntegerPrototype, "bigIntegerPrototype");
        installRecognizer(
                smallIntegerPrototype,
                "SmallInteger",
                ProtosBuiltinDeclaration.SMALL_INTEGER_RECOGNIZES, ProtosNumericValueSupport::isIntegerInLongRange);
        installRecognizer(
                bigIntegerPrototype, "BigInteger", ProtosBuiltinDeclaration.BIG_INTEGER_RECOGNIZES, ProtosNumericValueSupport::isLargeInteger);
    }

    private static void installRecognizer(
            ProtosObjectValue prototype, String familyName, ProtosBuiltinDeclaration declaration, Predicate<Object> member) {
        if (prototype.hasLocalSlot("recognizes")) {
            throw new IllegalStateException(
                    "Core " + familyName + " already defines a local recognizes slot");
        }
        prototype.createLocalSlot(
                "recognizes",
                ProtosClosureValue.nativeClosure(
                        declaration,
                        (activation, supplied) -> {
                            if (activation.receiver() != prototype
                                    || supplied.size() != 1) {
                                throw new ProtosSignalException(
                                        ProtosCoreErrors.newError(activation));
                            }
                            return Boolean.valueOf(member.test(supplied.get(0)));
                        }));
    }

    /**
     * PERF027 guarded-execution capability for the exact standard Integer
     * implementations installed by this protocol. Selector spelling is only
     * one member of the proof: admission additionally requires the exact
     * installed Closure, its private body provenance, the exact Integer
     * prototype home and the current Prelude.
     */
    enum CanonicalIntegerOperation {
        ADD("+", false, ProtosBuiltinDeclaration.INTEGER_ADD),
        SUBTRACT("-", false, ProtosBuiltinDeclaration.INTEGER_SUBTRACT),
        MULTIPLY("*", false, ProtosBuiltinDeclaration.INTEGER_MULTIPLY),
        /** D197-C: the canonical exact quotient, an Integer or a Fraction. */
        EXACT_DIVIDE("/", true, ProtosBuiltinDeclaration.INTEGER_EXACT_DIVIDE),
        QUOTIENT("div", true, ProtosBuiltinDeclaration.INTEGER_QUOTIENT),
        REMAINDER("mod", true, ProtosBuiltinDeclaration.INTEGER_REMAINDER),
        /** The unbounded two's-complement binary bitwise and shift messages. */
        AND("bitAnd", false, ProtosBuiltinDeclaration.INTEGER_AND),
        OR("bitOr", false, ProtosBuiltinDeclaration.INTEGER_OR),
        XOR("bitXor", false, ProtosBuiltinDeclaration.INTEGER_XOR),
        SHIFT_LEFT("shiftLeft", false, ProtosBuiltinDeclaration.INTEGER_SHIFT_LEFT),
        SHIFT_RIGHT("shiftRight", false, ProtosBuiltinDeclaration.INTEGER_SHIFT_RIGHT);

        private final String selector;
        private final boolean requiresNonZeroDivisor;
        private final ProtosBuiltinDeclaration declaration;

        CanonicalIntegerOperation(String selector, boolean requiresNonZeroDivisor, ProtosBuiltinDeclaration declaration) {
            this.selector = selector;
            this.requiresNonZeroDivisor = requiresNonZeroDivisor;
            this.declaration = declaration;
        }

        /** Whether this operation is one of the Integer-only bitwise or shift messages. */
        boolean isBitwise() {
            return switch (this) {
                case AND, OR, XOR, SHIFT_LEFT, SHIFT_RIGHT -> true;
                case ADD, SUBTRACT, MULTIPLY, EXACT_DIVIDE, QUOTIENT, REMAINDER -> false;
            };
        }

        /** Whether this operation is a shift, whose count must be nonnegative. */
        boolean isShift() {
            return this == SHIFT_LEFT || this == SHIFT_RIGHT;
        }

        String selector() {
            return selector;
        }

        boolean requiresNonZeroDivisor() {
            return requiresNonZeroDivisor;
        }
    }

    /**
     * One private implementation object is created for each canonical operation
     * in each bootstrapped Integer prototype. Retaining the exact Closure that
     * owns this body lets classification reject a different Closure that merely
     * wraps the same native body.
     */
    private static final class StandardIntegerBody implements ProtosNativeClosureBody {
        private final ProtosObjectValue home;
        private final CanonicalIntegerOperation operation;
        private ProtosClosureValue owner;

        StandardIntegerBody(
                ProtosObjectValue home,
                CanonicalIntegerOperation operation) {
            this.home = Objects.requireNonNull(home, "home");
            this.operation = Objects.requireNonNull(operation, "operation");
        }

        void bindOwner(ProtosClosureValue owner) {
            if (this.owner != null) {
                throw new IllegalStateException(
                        "standard Integer body already owns a Closure");
            }
            this.owner = Objects.requireNonNull(owner, "owner");
        }

        boolean isCanonicalSelection(
                ProtosClosureValue behavior,
                ProtosObjectValue selectedHome,
                String selector,
                ProtosPrelude prelude) {
            return owner != null
                    && behavior == owner
                    && selectedHome == home
                    && prelude != null
                    && selectedHome == prelude.integerPrototype()
                    && operation.selector().equals(selector);
        }

        @Override
        public Object execute(
                ProtosActivation activation,
                List<?> supplied) {
            return executeCanonicalWithActivation(
                    operation,
                    activation,
                    supplied);
        }
    }

    static CanonicalIntegerOperation canonicalOperationForSelection(
            ProtosClosureValue behavior,
            ProtosObjectValue home,
            String selector,
            ProtosPrelude prelude) {
        Objects.requireNonNull(behavior, "behavior");
        Objects.requireNonNull(home, "home");
        Objects.requireNonNull(selector, "selector");

        ProtosNativeClosureBody body = behavior.nativeBodyOrNullForRuntime();
        if (!(body instanceof StandardIntegerBody standard)
                || !standard.isCanonicalSelection(
                        behavior,
                        home,
                        selector,
                        prelude)) {
            return null;
        }
        return standard.operation;
    }

    /**
     * Stable proof that this exact installed native arithmetic body cannot observe a
     * return home. The bitwise operations are excluded: their invocation keeps the
     * ordinary native route, whose failure behavior differs from the compact
     * arithmetic route.
     */
    static boolean isCanonicalArithmetic(ProtosClosureValue closure) {
        return closure.nativeBodyOrNullForRuntime() instanceof StandardIntegerBody standard
                && standard.owner == closure
                && !standard.operation.isBitwise();
    }

    /** Classifies an already selected method without performing another lookup. */
    static CanonicalIntegerOperation canonicalOperationForSelection(
            ProtosClosureValue closure, ProtosObjectValue home, ProtosPrelude prelude) {
        if (!(closure.nativeBodyOrNullForRuntime() instanceof StandardIntegerBody standard)) {
            return null;
        }
        return canonicalOperationForSelection(closure, home, standard.operation.selector(), prelude);
    }

    /**
     * Executes only a proven canonical operation whose current operands already
     * satisfy the standard native body's successful domain. Null means that the
     * caller must preserve the ordinary native path so Error construction and
     * invocation state remain exactly authoritative there.
     */
    static Object tryExecuteCanonicalOperation(
            CanonicalIntegerOperation operation,
            Object receiver,
            Object[] supplied,
            ProtosPrelude prelude) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(supplied, "supplied");

        if (supplied.length != 1) {
            return null;
        }
        return tryExecuteCanonicalOperationOne(
                operation, receiver, supplied[0], prelude);
    }

    /**
     * PERF038-H: fixed-arity canonical Integer Send1.
     * No supplied argument vector or caller activation is needed
     * when the canonical operation accepts these exact operands.
     *
     * <p>I091: {@code prelude} owns a result outside the signed-64 range. When it is
     * null (a fast path without one), such a result answers null so the caller keeps the
     * ordinary native path, whose activation always supplies the Prelude.
     */
    static Object tryExecuteCanonicalOperationOne(
            CanonicalIntegerOperation operation,
            Object receiver,
            Object supplied0,
            ProtosPrelude prelude) {
        Objects.requireNonNull(operation, "operation");

        if (!ProtosNumericValueSupport.isCurrentInteger(receiver)) {
            return null;
        }

        if (operation.isBitwise()) {
            // Integer-only: no Boolean, Float, Fraction or Complex operand is coerced.
            if (!ProtosNumericValueSupport.isCurrentInteger(supplied0)
                    || (operation.isShift()
                            && ProtosNumericValueSupport.integerSignum(supplied0) < 0)) {
                return null;
            }
            return executeValidCanonicalOperation(operation, receiver, supplied0, prelude);
        }

        if (prelude != null && operation != CanonicalIntegerOperation.QUOTIENT
                && operation != CanonicalIntegerOperation.REMAINDER) {
            if (ProtosNumericValueSupport.isFraction(supplied0)) {
                return executeWithFraction(operation, receiver, supplied0, prelude);
            }
            if (ProtosComplexNumericSupport.isComplex(supplied0)) {
                return executeWithComplex(operation, receiver, supplied0, prelude);
            }
        }

        if (ProtosNumericValueSupport.isCurrentFloat(supplied0)) {
            return switch (operation) {
                case ADD, SUBTRACT, MULTIPLY, EXACT_DIVIDE ->
                        executeMixedFloatOperation(operation, receiver,
                                ProtosNumericValueSupport.currentFloatValue(supplied0));
                case QUOTIENT, REMAINDER, AND, OR, XOR, SHIFT_LEFT, SHIFT_RIGHT -> null;
            };
        }

        if (!ProtosNumericValueSupport.isCurrentInteger(supplied0)
                || (operation.requiresNonZeroDivisor()
                        && ProtosNumericValueSupport.integerSignum(supplied0) == 0)) {
            return null;
        }
        return executeValidCanonicalOperation(
                operation, receiver, supplied0, prelude);
    }

    private static Object executeCanonicalWithActivation(
            CanonicalIntegerOperation operation,
            ProtosActivation activation,
            List<?> supplied) {
        Object receiver = requireIntegerReceiver(activation);
        if (supplied.size() != 1) {
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(activation));
        }
        ProtosPrelude prelude = activation.prelude().orElseThrow(
                () -> new IllegalStateException("Integer arithmetic requires Core prelude"));
        Object result = tryExecuteCanonicalOperationOne(
                operation, receiver, supplied.get(0), prelude);
        if (result == null) {
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(activation));
        }
        return result;
    }

    /*
     * D197-C: an Integer operand is the exact rational i/1, so i op n/d is one exact rational
     * normalized once. It is computed here with exact Integer arithmetic rather than by sending
     * the Fraction source method: a native method cannot invoke guest code synchronously inside
     * a Task. div and mod stay Integer-only.
     */
    private static Object executeWithFraction(
            CanonicalIntegerOperation operation,
            Object integer,
            Object fraction,
            ProtosPrelude prelude) {
        Object n = ProtosNumericValueSupport.fractionNumerator(fraction);
        Object d = ProtosNumericValueSupport.fractionDenominator(fraction);
        Object scaled = ProtosNumericValueSupport.multiplyIntegers(integer, d, prelude);
        return switch (operation) {
            case ADD -> ProtosNumericValueSupport.normalizeExactRational(
                    ProtosNumericValueSupport.addIntegers(scaled, n, prelude), d, prelude);
            case SUBTRACT -> ProtosNumericValueSupport.normalizeExactRational(
                    ProtosNumericValueSupport.subtractIntegers(scaled, n, prelude), d, prelude);
            case MULTIPLY -> ProtosNumericValueSupport.normalizeExactRational(
                    ProtosNumericValueSupport.multiplyIntegers(integer, n, prelude), d, prelude);
            // n is never zero: a canonical Fraction is nonzero.
            case EXACT_DIVIDE -> ProtosNumericValueSupport.normalizeExactRational(scaled, n, prelude);
            case QUOTIENT, REMAINDER, AND, OR, XOR, SHIFT_LEFT, SHIFT_RIGHT ->
                    throw new IllegalArgumentException("Integer-only operation requires an Integer operand");
        };
    }

    /*
     * D198: Integer op Complex is standard Complex arithmetic, computed by the private Complex
     * kernel for the same reason as executeWithFraction. div and mod stay Integer-only.
     */
    private static Object executeWithComplex(
            CanonicalIntegerOperation operation,
            Object integer,
            Object complex,
            ProtosPrelude prelude) {
        ProtosComplexArithmetic.Operation complexOperation = switch (operation) {
            case ADD -> ProtosComplexArithmetic.Operation.ADD;
            case SUBTRACT -> ProtosComplexArithmetic.Operation.SUBTRACT;
            case MULTIPLY -> ProtosComplexArithmetic.Operation.MULTIPLY;
            case EXACT_DIVIDE -> ProtosComplexArithmetic.Operation.DIVIDE;
            case QUOTIENT, REMAINDER, AND, OR, XOR, SHIFT_LEFT, SHIFT_RIGHT ->
                    throw new IllegalArgumentException("Integer-only operation requires an Integer operand");
        };
        return ProtosComplexArithmetic.binary(complexOperation, integer, complex, prelude);
    }

    private static Object executeValidCanonicalOperation(
            CanonicalIntegerOperation operation,
            Object receiver,
            Object argument,
            ProtosPrelude prelude) {
        return switch (operation) {
            case ADD -> ProtosNumericValueSupport.addIntegers(receiver, argument, prelude);
            case SUBTRACT ->
                    ProtosNumericValueSupport.subtractIntegers(receiver, argument, prelude);
            case MULTIPLY ->
                    ProtosNumericValueSupport.multiplyIntegers(receiver, argument, prelude);
            case EXACT_DIVIDE ->
                    ProtosNumericValueSupport.divideIntegersExactly(receiver, argument, prelude);
            case QUOTIENT ->
                    ProtosNumericValueSupport.quotientIntegers(receiver, argument, prelude);
            case REMAINDER ->
                    ProtosNumericValueSupport.remainderIntegers(receiver, argument, prelude);
            case AND -> ProtosNumericValueSupport.bitAndIntegers(receiver, argument, prelude);
            case OR -> ProtosNumericValueSupport.bitOrIntegers(receiver, argument, prelude);
            case XOR -> ProtosNumericValueSupport.bitXorIntegers(receiver, argument, prelude);
            case SHIFT_LEFT ->
                    ProtosNumericValueSupport.shiftLeftInteger(receiver, argument, prelude);
            case SHIFT_RIGHT ->
                    ProtosNumericValueSupport.shiftRightInteger(receiver, argument, prelude);
        };
    }

    private static double executeMixedFloatOperation(
            CanonicalIntegerOperation operation,
            Object receiver,
            double right) {
        double left = ProtosBinary64Rounding.roundExactInteger(receiver);
        double result = switch (operation) {
            case ADD -> left + right;
            case SUBTRACT -> left - right;
            case MULTIPLY -> left * right;
            case EXACT_DIVIDE -> left / right;
            case QUOTIENT, REMAINDER, AND, OR, XOR, SHIFT_LEFT, SHIFT_RIGHT ->
                    throw new IllegalArgumentException(
                            "Integer-only operation cannot use a Float operand");
        };
        return result;
    }

    private static void installCanonical(
            ProtosObjectValue integerPrototype,
            CanonicalIntegerOperation operation) {
        String selector = operation.selector();
        if (integerPrototype.hasLocalSlot(selector)) {
            throw new IllegalStateException(
                    "Core Integer already defines a local " + selector + " slot");
        }

        StandardIntegerBody body =
                new StandardIntegerBody(
                        integerPrototype,
                        operation);
        ProtosClosureValue closure =
                ProtosClosureValue.nativeClosure(operation.declaration, body);
        body.bindOwner(closure);
        integerPrototype.createLocalSlot(selector, closure);
    }

    private static void installSourceBackedSelector(
            ProtosObjectValue prototype, String sourceName, String selector) {
        if (prototype.hasLocalSlot(selector)) {
            throw new IllegalStateException(
                    "Core Integer already defines a local " + selector + " slot");
        }
        ProtosClosureValue closure = requireSourceBackedClosure(prototype, sourceName);
        prototype.removeLocalSlot(sourceName);
        prototype.createLocalSlot(selector, closure);
    }

    private static ProtosClosureValue requireSourceBackedClosure(
            ProtosObjectValue prototype, String selector) {
        Object value =
                prototype
                        .readLocalSlot(selector)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core Integer source did not define " + selector));
        if (!(value instanceof ProtosClosureValue closure)
                || closure.definition() == null
                || closure.executionPlan().isEmpty()
                || closure.nativeBody().isPresent()) {
            throw new IllegalStateException(
                    "Core Integer." + selector + " must be installed from distributable Core source");
        }
        return closure;
    }

    private static Object requireIntegerReceiver(
            com.guillermomolina.protos.runtime.ProtosActivation activation) {
        Object receiver = activation.receiver();
        if (!ProtosNumericValueSupport.isCurrentInteger(receiver)) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        return receiver;
    }
}
