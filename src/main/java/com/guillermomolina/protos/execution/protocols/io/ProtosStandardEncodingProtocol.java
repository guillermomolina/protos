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

import com.guillermomolina.protos.runtime.*;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import java.util.List;
import java.util.Objects;

/** Installs the standard Encoding semantic-family one-shot conversion boundary. */
public final class ProtosStandardEncodingProtocol {
    /*
     * Concrete kernels of the standard Encoding builtins. The Bytes prototype of an encode
     * result is read from the invocation's own body; no kernel node retains it.
     */
    @GenerateNodeFactory
    abstract static class EncodeNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doEncode(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.SwitchEncodingNode switchEncoding,
                @Cached TruffleString.CopyToByteArrayNode toBytes,
                @Cached TruffleString.GetCodeRangeNode codeRange) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return encode(body,
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count, count == 1 ? argument(arguments, 0) : null,
                    switchEncoding, toBytes, codeRange);
        }
    }

    @GenerateNodeFactory
    abstract static class DecodeNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doDecode(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.FromByteArrayNode fromBytes,
                @Cached TruffleString.IsValidNode isValid,
                @Cached TruffleString.SwitchEncodingNode switchEncoding) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return decode(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count, count == 1 ? argument(arguments, 0) : null,
                    fromBytes, isValid, switchEncoding);
        }
    }

    /** The encode body of one installation; it carries that installation's Bytes prototype. */
    private static final class EncodeBody implements ProtosNativeClosureBody {
        private final ProtosObjectValue bytesPrototype;

        private EncodeBody(ProtosObjectValue bytesPrototype) {
            this.bytesPrototype = bytesPrototype;
        }

        @Override
        public Object execute(ProtosActivation activation, List<?> supplied) {
            int count = supplied.size();
            return encode(this,
                    activation.receiver(), activation.preludeOrNullForRuntime(),
                    count, count == 1 ? supplied.get(0) : null,
                    TruffleString.SwitchEncodingNode.getUncached(),
                    TruffleString.CopyToByteArrayNode.getUncached(),
                    TruffleString.GetCodeRangeNode.getUncached());
        }
    }

    private static final ProtosNativeClosureBody STANDARD_DECODE_BODY =
            (activation, supplied) -> {
                int count = supplied.size();
                return decode(
                        activation.receiver(), activation.preludeOrNullForRuntime(),
                        count, count == 1 ? supplied.get(0) : null,
                        TruffleString.FromByteArrayNode.getUncached(),
                        TruffleString.IsValidNode.getUncached(),
                        TruffleString.SwitchEncodingNode.getUncached());
            };

    private ProtosStandardEncodingProtocol() {}


    /** The transport operand is inspected only after receiver and arity validation. */
    private static Object encode(
            ProtosNativeClosureBody body,
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object argument,
            TruffleString.SwitchEncodingNode switchEncoding,
            TruffleString.CopyToByteArrayNode copyToBytes,
            TruffleString.GetCodeRangeNode codeRange) {
        ProtosEncodingValue encoding = requireReceiver(candidate, prelude);
        if (suppliedCount != 1 || !(argument instanceof ProtosStringValue text)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        try {
            return encoding.encodeForRuntime(text, ((EncodeBody) body).bytesPrototype,
                    switchEncoding, copyToBytes, codeRange);
        } catch (ProtosEncodingValue.ConversionFailure failure) {
            throw ProtosBuiltinKernelNode.error(
                    prelude, ProtosCoreErrors.StandardError.ENCODING_ERROR);
        }
    }

    /** The transport operand is inspected only after receiver and arity validation. */
    private static Object decode(
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object argument,
            TruffleString.FromByteArrayNode fromBytes,
            TruffleString.IsValidNode isValid,
            TruffleString.SwitchEncodingNode switchEncoding) {
        ProtosEncodingValue encoding = requireReceiver(candidate, prelude);
        if (suppliedCount != 1 || !(argument instanceof ProtosBytesValue bytes)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        try {
            return encoding.decodeForRuntime(bytes, fromBytes, isValid, switchEncoding);
        } catch (ProtosEncodingValue.ConversionFailure failure) {
            throw ProtosBuiltinKernelNode.error(
                    prelude, ProtosCoreErrors.StandardError.ENCODING_ERROR);
        }
    }

    public static void install(
            ProtosObjectValue encodingPrototype, ProtosObjectValue bytesPrototype) {
        Objects.requireNonNull(encodingPrototype, "encodingPrototype");
        Objects.requireNonNull(bytesPrototype, "bytesPrototype");
        for (String selector :
                List.of("UTF8", "UTF16LE", "UTF16BE", "Latin1", "encode", "decode")) {
            if (encodingPrototype.hasLocalSlot(selector)) {
                throw new IllegalStateException(
                        "standard Encoding already defines local " + selector);
            }
        }

        encodingPrototype.createLocalSlot(
                "UTF8",
                ProtosEncodingValue.portableForRuntime(
                        encodingPrototype, ProtosEncodingValue.PortableKind.UTF8));
        encodingPrototype.createLocalSlot(
                "UTF16LE",
                ProtosEncodingValue.portableForRuntime(
                        encodingPrototype, ProtosEncodingValue.PortableKind.UTF16LE));
        encodingPrototype.createLocalSlot(
                "UTF16BE",
                ProtosEncodingValue.portableForRuntime(
                        encodingPrototype, ProtosEncodingValue.PortableKind.UTF16BE));
        encodingPrototype.createLocalSlot(
                "Latin1",
                ProtosEncodingValue.portableForRuntime(
                        encodingPrototype, ProtosEncodingValue.PortableKind.LATIN1));

        encodingPrototype.createLocalSlot(
                "encode", ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ENCODING_PROTOCOL_ENCODE, new EncodeBody(bytesPrototype)));
        encodingPrototype.createLocalSlot(
                "decode", ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_ENCODING_PROTOCOL_DECODE, STANDARD_DECODE_BODY));

        encodingPrototype.freeze();
    }

    private static ProtosEncodingValue requireReceiver(
            Object candidate, ProtosPrelude prelude) {
        if (!(candidate instanceof ProtosEncodingValue encoding)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return encoding;
    }
}
