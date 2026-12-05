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

package com.guillermomolina.protos.runtime;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.api.strings.TruffleStringBuilder;
import com.oracle.truffle.api.strings.TruffleStringBuilderUTF32;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.util.List;
import java.util.Objects;

@ExportLibrary(InteropLibrary.class)
public final class ProtosStringValue implements ProtosRepresentedValue {
    /** Logical encoding of every validated guest String representation. */
    public static final TruffleString.Encoding UTF_32 = TruffleString.Encoding.UTF_32;
    private final TruffleString text;

    /**
     * Forms a semantic String from arbitrary host text.
     *
     * <p>This is the validating ingress boundary: the complete host representation is checked for
     * the Unicode-scalar-sequence invariant before transcoding.
     */
    public ProtosStringValue(String value) {
        Objects.requireNonNull(value, "value");

        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= value.length()
                        || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw new IllegalArgumentException(
                            "String value contains an unpaired high surrogate");
                }
                index++;
            } else if (Character.isLowSurrogate(current)) {
                throw new IllegalArgumentException(
                        "String value contains an unpaired low surrogate");
            }
        }

        this.text = TruffleString.fromJavaStringUncached(value, UTF_32);
    }

    /** Only scalar-preserving operations on existing validated text may enter here. */
    private ProtosStringValue(TruffleString text) {
        this.text = Objects.requireNonNull(text, "text");
    }

    /**
     * Forms a semantic String from complete encoded octets, or answers {@code null} when they are
     * not a valid sequence in {@code encoding}.
     *
     * <p>{@code owned} MUST be a fresh snapshot exclusively owned by the caller that is never
     * mutated or exposed afterward: it is adopted without copying and may back the result. A
     * mutable guest Bytes backing array must never reach this operation. Validity is established
     * before transcoding, so the canonical conversion never substitutes replacement text.
     */
    static ProtosStringValue fromOwnedEncodedOctetsForRuntime(
            byte[] owned, int offset, int length, TruffleString.Encoding encoding,
            TruffleString.FromByteArrayNode fromBytes,
            TruffleString.IsValidNode isValid,
            TruffleString.SwitchEncodingNode switchEncoding) {
        TruffleString encoded = fromBytes.execute(owned, offset, length, encoding, false);
        if (!isValid.execute(encoded, encoding)) {
            return null;
        }
        return new ProtosStringValue(switchEncoding.execute(encoded, UTF_32));
    }

    /** Returns the immutable canonical text without transcoding or copying. */
    public TruffleString textForRuntime() {
        return text;
    }

    public String value() {
        return text.toJavaStringUncached();
    }

    public int scalarCountForRuntime() {
        return scalarCountForRuntime(TruffleString.CodePointLengthNode.getUncached());
    }

    public int scalarCountForRuntime(TruffleString.CodePointLengthNode lengthNode) {
        return lengthNode.execute(text, UTF_32);
    }

    public ProtosStringValue copyForRuntime() {
        return new ProtosStringValue(text);
    }

    public ProtosStringValue scalarAtForRuntime(int wanted) {
        if (wanted < 0 || wanted >= scalarCountForRuntime()) {
            return null;
        }

        return scalarAtForRuntime(wanted, TruffleString.SubstringNode.getUncached());
    }

    /** Extracts one scalar at an already bounds-validated physical index. */
    public ProtosStringValue scalarAtForRuntime(int wanted, TruffleString.SubstringNode substringNode) {
        return new ProtosStringValue(substringNode.execute(text, wanted, 1, UTF_32, false));
    }

    public static ProtosStringValue concatenateForRuntime(
            ProtosStringValue left, ProtosStringValue right) {
        return concatenateForRuntime(left, right, TruffleString.ConcatNode.getUncached());
    }

    public static ProtosStringValue concatenateForRuntime(
            ProtosStringValue left, ProtosStringValue right, TruffleString.ConcatNode concatNode) {
        return new ProtosStringValue(concatNode.execute(left.text, right.text, UTF_32, false));
    }

    public static ProtosStringValue concatenateAllForRuntime(
            ProtosStringValue receiver, List<?> supplied) {
        return concatenateAllForRuntime(receiver, supplied,
                TruffleStringBuilder.AppendStringNode.getUncached(),
                TruffleStringBuilder.ToStringNode.getUncached());
    }

    public static ProtosStringValue concatenateAllForRuntime(
            ProtosStringValue receiver, List<?> supplied,
            TruffleStringBuilder.AppendStringNode appendNode,
            TruffleStringBuilder.ToStringNode toStringNode) {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(supplied, "supplied");
        return concatenateAllForRuntime(receiver, supplied.toArray(), appendNode, toStringNode);
    }

    /** Positional invocation storage keeps host collection implementations out of executable kernels. */
    public static ProtosStringValue concatenateAllForRuntime(
            ProtosStringValue receiver, Object[] supplied,
            TruffleStringBuilder.AppendStringNode appendNode,
            TruffleStringBuilder.ToStringNode toStringNode) {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(supplied, "supplied");

        TruffleStringBuilderUTF32 result = TruffleStringBuilder.createUTF32();
        appendNode.execute(result, receiver.text);
        for (Object value : supplied) {
            if (!(value instanceof ProtosStringValue string)) {
                throw new IllegalArgumentException(
                        "String concatenation requires ProtosStringValue arguments");
            }
            appendNode.execute(result, string.text);
        }
        return new ProtosStringValue(toStringNode.execute(result));
    }

    @Override
    public Object representedDelegationParent(ProtosPrelude prelude) {
        return ProtosRepresentedValue.requirePrelude(prelude, "String").stringPrototype();
    }

    @ExportMessage
    boolean isString() {
        return true;
    }

    @ExportMessage
    String asString(@Cached TruffleString.ToJavaStringNode toJavaStringNode) {
        return toJavaStringNode.execute(text);
    }

    @ExportMessage
    TruffleString asTruffleString() {
        return text;
    }

    @ExportMessage
    String toDisplayString(@SuppressWarnings("unused") boolean allowSideEffects) {
        return value();
    }
}
