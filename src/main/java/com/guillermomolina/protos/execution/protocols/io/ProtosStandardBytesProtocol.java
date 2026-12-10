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
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.lookup.ProtosSlotLookupResult;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import java.util.List;
import java.util.Objects;

public final class ProtosStandardBytesProtocol {
    private static final ProtosNativeClosureBody STANDARD_EACH_BODY =
            ProtosStandardBytesProtocol::each;
    private static final ProtosClosureValue STANDARD_EACH =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_EACH, STANDARD_EACH_BODY);

    /*
     * I115: the standard indexed behaviors are shared constants, like
     * STANDARD_EACH, so the Bytecode DSL indexed operations can admit
     * their direct Bytes path only when the behavior actually selected on
     * the receiver is exactly this standard one.
     */
    private static final ProtosClosureValue STANDARD_SIZE =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_SIZE, ProtosStandardBytesProtocol::size);
    private static final ProtosClosureValue STANDARD_AT =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_AT, ProtosStandardBytesProtocol::at);
    private static final ProtosClosureValue STANDARD_AT_PUT =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_AT_PUT, ProtosStandardBytesProtocol::atPut);

    private static final ProtosClosureValue STANDARD_ADD =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_ADD, ProtosStandardBytesProtocol::add);

    private ProtosStandardBytesProtocol() {}

    public static boolean isStandardAddBehavior(Object behavior) {
        return behavior == STANDARD_ADD;
    }

    private static Object add(ProtosActivation activation, List<?> supplied) {
        ProtosBytesValue bytes = requireBytesReceiver(activation);
        if (!bytes.isOpen()) {
            return fail(activation);
        }
        if (supplied.size() != 1) {
            return fail(activation);
        }
        requireOctet(supplied.get(0), activation);
        return bytes.indexedAdd(supplied.get(0));
    }

    /**
     * I115: whether {@code behavior} is the standard Bytes behavior of the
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

    private static Object size(ProtosActivation activation, List<?> supplied) {
        ProtosBytesValue bytes = requireBytesReceiver(activation);
        if (!supplied.isEmpty()) {
            return fail(activation);
        }
        return ProtosNumericValueSupport.integer(bytes.indexedSize());
    }

    private static Object at(ProtosActivation activation, List<?> supplied) {
        ProtosBytesValue bytes = requireBytesReceiver(activation);
        if (supplied.size() != 1) {
            return fail(activation);
        }
        int index =
                requireExistingIndex(
                        supplied.get(0), bytes.indexedSize(), activation);
        return bytes.indexedAt(index);
    }

    private static Object atPut(ProtosActivation activation, List<?> supplied) {
        ProtosBytesValue bytes = requireBytesReceiver(activation);
        if (bytes.isFrozen()) {
            return fail(activation);
        }
        if (supplied.size() != 2) {
            return fail(activation);
        }
        int index =
                requireExistingIndex(
                        supplied.get(0), bytes.indexedSize(), activation);
        requireOctet(supplied.get(1), activation);
        return bytes.indexedPut(index, supplied.get(1));
    }

    static boolean isStandardEachImplementation(ProtosClosureValue closure) {
        return closure.nativeBody().orElse(null) == STANDARD_EACH_BODY;
    }

    static boolean isCanonicalStandardEachSelection(
            ProtosClosureValue behavior,
            ProtosObjectValue home,
            ProtosActivation caller) {
        if (behavior != STANDARD_EACH) {
            return false;
        }
        return caller.prelude()
                .map(
                        prelude -> {
                            try {
                                return prelude.bytesPrototypeForRuntime() == home;
                            } catch (IllegalStateException missingRuntimeBytes) {
                                return false;
                            }
                        })
                .orElse(false);
    }

    public static void install(ProtosObjectValue bytesFactory) {
        Objects.requireNonNull(bytesFactory, "bytesFactory");
        for (String selector :
                List.of("construct", "size", "at", "atPut", "each", "add", "removeAt")) {
            if (bytesFactory.hasLocalSlot(selector)) {
                throw new IllegalStateException(
                        "standard Bytes factory already defines local " + selector);
            }
        }

        bytesFactory.createLocalSlot(
                "construct",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_CONSTRUCT,
                        (activation, supplied) -> {
                            Object receiver = activation.receiver();
                            if (!(receiver instanceof ProtosObjectValue prototype)
                                    || !delegatesTo(prototype, bytesFactory)) {
                                return fail(activation);
                            }
                            if (!supplied.isEmpty()) {
                                return fail(activation);
                            }
                            return new ProtosBytesValue(prototype);
                        }));

        bytesFactory.createLocalSlot("size", STANDARD_SIZE);
        bytesFactory.createLocalSlot("at", STANDARD_AT);
        bytesFactory.createLocalSlot("atPut", STANDARD_AT_PUT);

        bytesFactory.createLocalSlot("each", STANDARD_EACH);

        bytesFactory.createLocalSlot("add", STANDARD_ADD);

        bytesFactory.createLocalSlot(
                "removeAt",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_REMOVE_AT,
                        (activation, supplied) -> {
                            ProtosBytesValue bytes = requireBytesReceiver(activation);
                            if (!bytes.isOpen()) {
                                return fail(activation);
                            }
                            if (supplied.size() != 1) {
                                return fail(activation);
                            }
                            int index =
                                    requireExistingIndex(
                                            supplied.get(0), bytes.indexedSize(), activation);
                            return bytes.indexedRemoveAt(index);
                        }));
    }

    private static Object each(ProtosActivation activation, List<?> supplied) {
        ProtosBytesValue bytes = requireBytesReceiver(activation);
        if (supplied.size() != 1) {
            return fail(activation);
        }
        Object block = supplied.get(0);
        requireInvokableForStructured(block, activation);
        byte[] snapshot = bytes.octetSnapshot();
        for (byte octet : snapshot) {
            ProtosInvocation.invoke(
                    block, List.of(ProtosNumericValueSupport.octet(octet & 0xff)), activation);
        }
        return bytes;
    }

    private static ProtosBytesValue requireBytesReceiver(ProtosActivation activation) {
        if (!(activation.receiver() instanceof ProtosBytesValue bytes)) {
            fail(activation);
        }
        return (ProtosBytesValue) activation.receiver();
    }

    private static int requireExistingIndex(
            Object candidate, int size, ProtosActivation activation) {
        if (!ProtosNumericValueSupport.isIntegerInIntRange(candidate)) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        int index = ProtosNumericValueSupport.exactInt(candidate);
        if (index < 0 || index >= size) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        return index;
    }

    private static void requireOctet(
            Object candidate, ProtosActivation activation) {
        if (!ProtosNumericValueSupport.isIntegerInIntRange(candidate)) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        int value = ProtosNumericValueSupport.exactInt(candidate);
        if (value < 0 || value > 255) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
    }

    static void requireInvokableForStructured(
            Object candidate,
            ProtosActivation activation) {
        ProtosPrelude prelude = activation.prelude().orElse(null);
        if (prelude == null) {
            throw new IllegalStateException("standard Bytes.each requires an owning Core prelude");
        }
        ProtosSlotLookupResult selected;
        try {
            selected = ProtosValueLookup.lookup(candidate, "call", prelude).orElse(null);
            if (selected == null) {
                throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
            }
        } catch (UnsupportedOperationException unsupportedRepresentation) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
        if (!(selected.value() instanceof ProtosClosureValue)) {
            fail(activation);
        }
    }

    private static boolean delegatesTo(
            ProtosObjectValue receiver, ProtosObjectValue expectedAncestor) {
        Object current = receiver;
        while (current instanceof ProtosObjectValue ordinary) {
            if (ordinary == expectedAncestor) {
                return true;
            }
            current = ordinary.parent().orElse(null);
        }
        return false;
    }

    private static Object fail(ProtosActivation activation) {
        throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
