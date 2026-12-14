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
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosIndexedSnapshot;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.lookup.ProtosSlotLookupResult;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import java.util.List;
import java.util.Objects;

public final class ProtosStandardArrayProtocol {
    private static final ProtosNativeClosureBody STANDARD_EACH_BODY =
            ProtosStandardArrayProtocol::each;
    private static final ProtosClosureValue STANDARD_EACH =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_EACH, STANDARD_EACH_BODY);
    private static final class StandardMatchBody implements ProtosNativeClosureBody {
        @Override
        public Object execute(ProtosActivation activation, List<?> arguments) {
            return match(activation, arguments);
        }
    }

    private static final ProtosNativeClosureBody STANDARD_MATCH_BODY =
            new StandardMatchBody();
    private static final ProtosClosureValue STANDARD_MATCH =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_MATCH, STANDARD_MATCH_BODY);

    /*
     * I115: the standard indexed behaviors are shared constants, like
     * STANDARD_EACH, so the Bytecode DSL indexed operations can admit
     * their direct Array path only when the behavior actually selected on
     * the receiver is exactly this standard one.
     */
    private static final ProtosClosureValue STANDARD_AT =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_AT, ProtosStandardArrayProtocol::at);
    private static final ProtosClosureValue STANDARD_AT_PUT =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_AT_PUT, ProtosStandardArrayProtocol::atPut);
    private static final ProtosClosureValue STANDARD_SIZE =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_SIZE, ProtosStandardArrayProtocol::size);

    /*
     * The standard Array construct body. Its identity, together with the
     * canonical Array prototype it was installed on, lets the Bytecode DSL
     * construction admission recognize exactly this installed behavior.
     */
    private static final class StandardConstructBody implements ProtosNativeClosureBody {
        private final ProtosObjectValue arrayPrototype;

        StandardConstructBody(ProtosObjectValue arrayPrototype) {
            this.arrayPrototype = arrayPrototype;
        }

        @Override
        public Object execute(ProtosActivation activation, List<?> supplied) {
            Object receiver = activation.receiver();
            if (!(receiver instanceof ProtosObjectValue prototype)
                    || !delegatesTo(prototype, arrayPrototype)) {
                throw invalid(activation);
            }
            return new ProtosArrayValue(prototype, supplied);
        }
    }

    private ProtosStandardArrayProtocol() {}

    /**
     * Whether {@code behavior}, selected for {@code construct} with the
     * actual owner {@code home}, is the original standard Array construct
     * installed on the canonical Array prototype of {@code prelude}. A
     * copied, rebound or redefined construct is never canonical. Observes
     * identity only; never invokes it.
     */
    static boolean isCanonicalStandardConstructSelection(
            Object behavior,
            ProtosObjectValue home,
            com.guillermomolina.protos.runtime.ProtosPrelude prelude) {
        return prelude != null
                && isInstalledStandardConstruct(behavior, home)
                && prelude.arrayPrototype() == home;
    }

    /**
     * Prelude-independent part of {@link #isCanonicalStandardConstructSelection}:
     * {@code behavior} is the standard construct installed on {@code home}.
     */
    static boolean isInstalledStandardConstruct(
            Object behavior,
            ProtosObjectValue home) {
        return behavior instanceof ProtosClosureValue closure
                && closure.nativeBodyOrNullForRuntime() instanceof StandardConstructBody body
                && body.arrayPrototype == home;
    }

    /**
     * I115: whether {@code behavior} is the standard Array behavior of the
     * indexed selector {@code at}, {@code atPut} or {@code size}.
     */
    public static boolean isStandardIndexedBehavior(String selector, Object behavior) {
        return switch (selector) {
            case "at" -> behavior == STANDARD_AT;
            case "atPut" -> behavior == STANDARD_AT_PUT;
            case "size" -> behavior == STANDARD_SIZE;
            default -> false;
        };
    }

    private static Object at(ProtosActivation activation, List<?> supplied) {
        int count = supplied.size();
        return at(activation.receiver(), activation.preludeOrNullForRuntime(),
                count, count == 1 ? supplied.get(0) : null);
    }

    private static Object atPut(ProtosActivation activation, List<?> supplied) {
        int count = supplied.size();
        return atPut(activation.receiver(), activation.preludeOrNullForRuntime(),
                count,
                count == 2 ? supplied.get(0) : null,
                count == 2 ? supplied.get(1) : null);
    }

    private static Object size(ProtosActivation activation, List<?> supplied) {
        return size(activation.receiver(), activation.preludeOrNullForRuntime(),
                supplied.size());
    }

    private static Object at(
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object index) {
        ProtosArrayValue array = requireArrayReceiver(candidate, prelude);
        if (suppliedCount != 1) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return array.indexedAtNormalized(
                requireExistingIndex(prelude, index, array.indexedSize()));
    }

    private static Object atPut(
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object index, Object value) {
        ProtosArrayValue array = requireArrayReceiver(candidate, prelude);
        if (array.isFrozen()) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        if (suppliedCount != 2) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return array.indexedPutNormalized(
                requireExistingIndex(prelude, index, array.indexedSize()), value);
    }

    private static Object size(
            Object candidate, ProtosPrelude prelude, int suppliedCount) {
        ProtosArrayValue array = requireArrayReceiver(candidate, prelude);
        if (suppliedCount != 0) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return ProtosNumericValueSupport.integer(array.indexedSize());
    }

    @GenerateNodeFactory
    abstract static class AtNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doAt(VirtualFrame frame, ProtosNativeClosureBody body) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return at(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count, count == 1 ? argument(arguments, 0) : null);
        }
    }

    @GenerateNodeFactory
    abstract static class AtPutNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doAtPut(VirtualFrame frame, ProtosNativeClosureBody body) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return atPut(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 2 ? argument(arguments, 0) : null,
                    count == 2 ? argument(arguments, 1) : null);
        }
    }

    @GenerateNodeFactory
    abstract static class SizeNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doSize(VirtualFrame frame, ProtosNativeClosureBody body) {
            Object[] arguments = frame.getArguments();
            return size(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    argumentCount(arguments));
        }
    }

    /**
     * Whether {@code behavior} is exactly the installed standard Array
     * {@code each} behavior. Observes identity only; never invokes it.
     */
    public static boolean isStandardEachBehavior(Object behavior) {
        return behavior == STANDARD_EACH;
    }

    static boolean isStandardEachImplementation(ProtosClosureValue closure) {
        return closure.nativeBody().orElse(null) == STANDARD_EACH_BODY;
    }

    static boolean isStandardMatchImplementation(ProtosNativeClosureBody body) {
        return body instanceof StandardMatchBody;
    }

    static boolean isCanonicalStandardEachSelection(
            ProtosClosureValue behavior,
            ProtosObjectValue home,
            ProtosActivation caller) {
        return behavior == STANDARD_EACH
                && caller.prelude()
                        .map(prelude -> prelude.arrayPrototype() == home)
                        .orElse(false);
    }

    static boolean isCanonicalStandardMatchSelection(
            ProtosClosureValue behavior,
            ProtosObjectValue home,
            ProtosActivation caller) {
        return behavior == STANDARD_MATCH
                && caller.prelude()
                        .map(prelude -> prelude.arrayPrototype() == home)
                        .orElse(false);
    }

    public static void install(ProtosObjectValue arrayPrototype) {
        Objects.requireNonNull(arrayPrototype, "arrayPrototype");

        if (arrayPrototype.hasLocalSlot("recognizes")) {
            throw new IllegalStateException(
                    "Core Array already defines a local recognizes slot");
        }
        arrayPrototype.createLocalSlot(
                "recognizes",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_RECOGNIZES,
                        ProtosStandardRecognition.body(
                                arrayPrototype,
                                ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_RECOGNIZES)));

        if (arrayPrototype.hasLocalSlot("construct")) {
            throw new IllegalStateException("Core Array already defines a local construct slot");
        }

        /*
         * D239-C1: Array(...) reaches this specialized construct through the
         * inherited standard Object.call; Array.call is no longer local.
         */
        arrayPrototype.createLocalSlot(
                "construct",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_CONSTRUCT,
                        new StandardConstructBody(arrayPrototype)));

        arrayPrototype.createLocalSlot("at", STANDARD_AT);
        arrayPrototype.createLocalSlot("atPut", STANDARD_AT_PUT);
        arrayPrototype.createLocalSlot("size", STANDARD_SIZE);

        arrayPrototype.createLocalSlot("each", STANDARD_EACH);
        arrayPrototype.createLocalSlot("match", STANDARD_MATCH);
    }

    private static Object match(
            ProtosActivation activation,
            List<?> supplied) {
        ProtosArrayValue matcher = requireArrayReceiver(activation);
        if (supplied.size() != 1) {
            throw invalid(activation);
        }

        Object subjectValue = supplied.get(0);
        if (!(subjectValue instanceof ProtosArrayValue subject)) {
            return Boolean.FALSE;
        }

        List<Object> matcherSnapshot = matcher.indexedSnapshot();
        List<Object> subjectSnapshot = subject.indexedSnapshot();

        if (matcherSnapshot.size() != subjectSnapshot.size()) {
            return Boolean.FALSE;
        }

        ProtosCaptureArrayBuilder captures = null;

        for (int index = 0; index < matcherSnapshot.size(); index++) {
            Object outcome =
                    ProtosInvocation.invokeMessage(
                            matcherSnapshot.get(index),
                            "match",
                            List.of(subjectSnapshot.get(index)),
                            activation);

            if (outcome == Boolean.FALSE) {
                return Boolean.FALSE;
            }

            if (outcome == Boolean.TRUE) {
                continue;
            }

            if (outcome instanceof ProtosArrayValue childCaptures) {
                ProtosIndexedSnapshot observedCaptures =
                        childCaptures.indexedGenerationSnapshot();
                if (observedCaptures.length() == 0) {
                    throw invalid(activation);
                }
                if (captures == null) {
                    captures = new ProtosCaptureArrayBuilder();
                }
                for (int captureIndex = 0; captureIndex < observedCaptures.length(); captureIndex++) {
                    captures.add(observedCaptures.at(captureIndex));
                }
                continue;
            }

            throw invalid(activation);
        }

        if (captures == null || captures.isEmpty()) {
            return Boolean.TRUE;
        }

        return ProtosArrayValue.FromArrayNode.getUncached().execute(
                activation.prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "standard Array.match requires an owning Core prelude"))
                        .arrayPrototype(),
                captures.toObjectArray());
    }

    private static Object each(ProtosActivation activation, List<?> supplied) {
        ProtosArrayValue array = requireArrayReceiver(activation);
        if (supplied.size() != 1) {
            throw invalid(activation);
        }
        Object block = supplied.get(0);
        requireInvokableForStructured(block, activation);
        List<Object> snapshot = array.indexedSnapshot();
        for (Object element : snapshot) {
            ProtosInvocation.invoke(block, List.of(element), activation);
        }
        return array;
    }

    static void requireInvokableForStructured(
            Object candidate,
            ProtosActivation activation) {
        com.guillermomolina.protos.runtime.ProtosPrelude prelude = activation.prelude().orElse(null);
        if (prelude == null) {
            throw new IllegalStateException("standard Array.each requires an owning Core prelude");
        }
        ProtosSlotLookupResult selected;
        try {
            selected = ProtosValueLookup.lookup(candidate, "call", prelude).orElse(null);
            if (selected == null) {
                throw invalid(activation);
            }
        } catch (UnsupportedOperationException unsupportedRepresentation) {
            throw invalid(activation);
        }
        if (!(selected.value() instanceof ProtosClosureValue)) {
            throw invalid(activation);
        }
    }

    private static int requireExistingIndex(
            ProtosPrelude prelude, Object value, int size) {
        if (!ProtosNumericValueSupport.isIntegerInIntRange(value)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        int index = ProtosNumericValueSupport.exactInt(value);
        if (index < 0 || index >= size) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return index;
    }

    private static ProtosArrayValue requireArrayReceiver(
            ProtosActivation activation) {
        return requireArrayReceiver(
                activation.receiver(), activation.preludeOrNullForRuntime());
    }

    private static ProtosArrayValue requireArrayReceiver(
            Object candidate, ProtosPrelude prelude) {
        if (!(candidate instanceof ProtosArrayValue array)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return array;
    }

    private static boolean delegatesTo(
            ProtosObjectValue receiver,
            ProtosObjectValue expectedAncestor) {
        Object current = receiver;
        while (current instanceof ProtosObjectValue ordinary) {
            if (ordinary == expectedAncestor) {
                return true;
            }
            current = ordinary.parent().orElse(null);
        }
        return false;
    }

    private static ProtosSignalException invalid(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
