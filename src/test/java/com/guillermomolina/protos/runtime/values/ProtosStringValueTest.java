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

package com.guillermomolina.protos.runtime.values;

import com.guillermomolina.protos.runtime.ProtosStringValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import com.guillermomolina.protos.runtime.ProtosIdentity;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.api.strings.TruffleStringBuilder;

import java.util.List;
import org.junit.jupiter.api.Test;

final class ProtosStringValueTest {
    @Test
    void canonicalTextRoundTripsAndCopiesShareImmutableStorage() throws Exception {
        InteropLibrary interop = InteropLibrary.getUncached();
        for (String text : List.of("", "abc", "é", "水", "😀", "Aé水😀e\u0301")) {
            ProtosStringValue value = new ProtosStringValue(text);
            ProtosStringValue copy = value.copyForRuntime();
            assertNotSame(value, copy);
            assertSame(value.textForRuntime(), copy.textForRuntime());
            assertSame(value.textForRuntime(), interop.asTruffleString(value));
            assertEquals(text, interop.asString(value));
            assertEquals(text, interop.toDisplayString(value, false));
            assertEquals(value.scalarCountForRuntime(),
                    value.scalarCountForRuntime(TruffleString.CodePointLengthNode.getUncached()));
            assertTrue(ProtosIdentity.identical(value, copy));
            assertEquals(ProtosIdentity.identityHash(value), ProtosIdentity.identityHash(copy));
            assertNull(value.scalarAtForRuntime(-1));
            assertNull(value.scalarAtForRuntime(value.scalarCountForRuntime()));
            if (!text.isEmpty()) {
                assertEquals(value.scalarAtForRuntime(0).value(),
                        value.scalarAtForRuntime(0, TruffleString.SubstringNode.getUncached()).value());
                int last = value.scalarCountForRuntime() - 1;
                assertEquals(value.scalarAtForRuntime(last).value(),
                        value.scalarAtForRuntime(last, TruffleString.SubstringNode.getUncached()).value());
            }
        }
    }

    @Test
    void constructionHistoriesHaveCoherentContentAndHashWithoutNormalization() {
        ProtosStringValue left = new ProtosStringValue("Aé水");
        ProtosStringValue right = new ProtosStringValue("😀e\u0301");
        ProtosStringValue direct = new ProtosStringValue("Aé水😀e\u0301");
        List<ProtosStringValue> variants = List.of(direct, direct.copyForRuntime(),
                ProtosStringValue.concatenateForRuntime(left, right),
                ProtosStringValue.concatenateForRuntime(left, right, TruffleString.ConcatNode.getUncached()),
                ProtosStringValue.concatenateAllForRuntime(left, List.of(right)),
                ProtosStringValue.concatenateAllForRuntime(left, List.of(right),
                        TruffleStringBuilder.AppendStringNode.getUncached(),
                        TruffleStringBuilder.ToStringNode.getUncached()),
                ProtosStringValue.concatenateAllForRuntime(left, new Object[] {right},
                        TruffleStringBuilder.AppendStringNode.getUncached(),
                        TruffleStringBuilder.ToStringNode.getUncached()));
        for (ProtosStringValue variant : variants) {
            assertTrue(ProtosIdentity.identical(direct, variant));
            assertEquals(ProtosIdentity.identityHash(direct), ProtosIdentity.identityHash(variant));
            assertEquals(direct.textForRuntime().hashCodeUncached(ProtosStringValue.UTF_32),
                    TruffleString.HashCodeNode.getUncached().execute(variant.textForRuntime(), ProtosStringValue.UTF_32));
        }
        assertFalse(ProtosIdentity.identical(new ProtosStringValue("é"), new ProtosStringValue("e\u0301")));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosStringValue.concatenateAllForRuntime(left, List.of(1L)));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosStringValue.concatenateAllForRuntime(left, new Object[] {right, 1L},
                        TruffleStringBuilder.AppendStringNode.getUncached(), TruffleStringBuilder.ToStringNode.getUncached()));
    }

    @Test
    void validatesExactUnicodeScalarCountInOneSemanticValue() {
        assertScalarCount("", 0);
        assertScalarCount("abc", 3);
        assertScalarCount("e\u0301", 2);
        assertScalarCount("😀", 1);
        assertScalarCount("👨‍👩‍👧‍👦", 7);
    }

    @Test
    void acceptsExactUnicodeScalarSequencesIncludingSupplementaryScalars() {
        String value = "e\u0301😀";

        ProtosStringValue string = new ProtosStringValue(value);

        assertEquals(value, string.value());
        assertEquals(3, string.scalarCountForRuntime());
    }

    @Test
    void rejectsUnpairedHighSurrogate() {
        String value = Character.toString((char) 0xD800);

        assertThrows(IllegalArgumentException.class, () -> new ProtosStringValue(value));
    }

    @Test
    void rejectsUnpairedLowSurrogate() {
        String value = Character.toString((char) 0xDC00);

        assertThrows(IllegalArgumentException.class, () -> new ProtosStringValue(value));
    }

    @Test
    void derivedConcatenationComposesUnicodeProofAndScalarCountWithoutNormalization() {
        ProtosStringValue left = new ProtosStringValue("é😀");
        ProtosStringValue right = new ProtosStringValue("e\u0301");

        ProtosStringValue pair =
                ProtosStringValue.concatenateForRuntime(left, right);
        ProtosStringValue aggregate =
                ProtosStringValue.concatenateAllForRuntime(
                        left,
                        List.of(
                                new ProtosStringValue(""),
                                new ProtosStringValue("😀"),
                                right));

        assertEquals("é😀e\u0301", pair.value());
        assertEquals(4, pair.scalarCountForRuntime());

        assertEquals("é😀😀e\u0301", aggregate.value());
        assertEquals(5, aggregate.scalarCountForRuntime());
    }

    @Test
    void scalarExtractionAndRuntimeCopyPreserveEstablishedUnicodeProof() {
        ProtosStringValue source = new ProtosStringValue("Ae\u0301😀");
        ProtosStringValue combiningMark = source.scalarAtForRuntime(2);
        ProtosStringValue supplementary = source.scalarAtForRuntime(3);
        ProtosStringValue copied = source.copyForRuntime();

        assertEquals("\u0301", combiningMark.value());
        assertEquals(1, combiningMark.scalarCountForRuntime());
        assertEquals("😀", supplementary.value());
        assertEquals(1, supplementary.scalarCountForRuntime());
        assertNull(source.scalarAtForRuntime(4));

        assertNotSame(source, copied);
        assertEquals(source.value(), copied.value());
        assertEquals(source.scalarCountForRuntime(), copied.scalarCountForRuntime());
    }

    private static void assertScalarCount(String value, int expected) {
        assertEquals(expected, new ProtosStringValue(value).scalarCountForRuntime());
    }
}
