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
import java.util.List;
import java.util.Objects;

/** Installs the standard Encoding semantic-family one-shot conversion boundary. */
public final class ProtosStandardEncodingProtocol {
    /** The encode body of one installation; it carries that installation's Bytes prototype. */
    private static final class EncodeBody implements ProtosNativeClosureBody {
        private final ProtosObjectValue bytesPrototype;

        private EncodeBody(ProtosObjectValue bytesPrototype) {
            this.bytesPrototype = bytesPrototype;
        }

        @Override
        public Object execute(ProtosActivation activation, List<?> supplied) {
            int count = supplied.size();
            return encode(this, activation, count, count == 1 ? supplied.get(0) : null,
                    TruffleString.SwitchEncodingNode.getUncached(),
                    TruffleString.CopyToByteArrayNode.getUncached(),
                    TruffleString.GetCodeRangeNode.getUncached());
        }
    }

    private static final ProtosNativeClosureBody STANDARD_DECODE_BODY =
            (activation, supplied) -> {
                int count = supplied.size();
                return decode(activation, count, count == 1 ? supplied.get(0) : null,
                        TruffleString.FromByteArrayNode.getUncached(),
                        TruffleString.IsValidNode.getUncached(),
                        TruffleString.SwitchEncodingNode.getUncached());
            };

    private ProtosStandardEncodingProtocol() {}

    static boolean isEncodeBody(ProtosNativeClosureBody body) { return body instanceof EncodeBody; }
    static boolean isDecodeBody(ProtosNativeClosureBody body) { return body == STANDARD_DECODE_BODY; }

    /** The transport operand is inspected only after receiver and arity validation. */
    static Object encode(ProtosNativeClosureBody body, ProtosActivation activation,
            int suppliedCount, Object argument,
            TruffleString.SwitchEncodingNode switchEncoding,
            TruffleString.CopyToByteArrayNode copyToBytes,
            TruffleString.GetCodeRangeNode codeRange) {
        ProtosEncodingValue encoding = requireReceiver(activation);
        if (suppliedCount != 1 || !(argument instanceof ProtosStringValue text)) {
            throw invalid(activation);
        }
        try {
            return encoding.encodeForRuntime(text, ((EncodeBody) body).bytesPrototype,
                    switchEncoding, copyToBytes, codeRange);
        } catch (ProtosEncodingValue.ConversionFailure failure) {
            throw encodingError(activation);
        }
    }

    /** The transport operand is inspected only after receiver and arity validation. */
    static Object decode(ProtosActivation activation, int suppliedCount, Object argument,
            TruffleString.FromByteArrayNode fromBytes,
            TruffleString.IsValidNode isValid,
            TruffleString.SwitchEncodingNode switchEncoding) {
        ProtosEncodingValue encoding = requireReceiver(activation);
        if (suppliedCount != 1 || !(argument instanceof ProtosBytesValue bytes)) {
            throw invalid(activation);
        }
        try {
            return encoding.decodeForRuntime(bytes, fromBytes, isValid, switchEncoding);
        } catch (ProtosEncodingValue.ConversionFailure failure) {
            throw encodingError(activation);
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
                "encode", ProtosClosureValue.nativeClosure(new EncodeBody(bytesPrototype)));
        encodingPrototype.createLocalSlot(
                "decode", ProtosClosureValue.nativeClosure(STANDARD_DECODE_BODY));

        encodingPrototype.freeze();
    }

    private static ProtosEncodingValue requireReceiver(ProtosActivation activation) {
        if (!(activation.receiver() instanceof ProtosEncodingValue encoding)) {
            throw invalid(activation);
        }
        return encoding;
    }

    private static ProtosSignalException invalid(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }

    private static ProtosSignalException encodingError(ProtosActivation activation) {
        return new ProtosSignalException(
                ProtosCoreErrors.newOccurrence(
                        activation, ProtosCoreErrors.StandardError.ENCODING_ERROR));
    }
}
