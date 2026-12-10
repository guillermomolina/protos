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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosFloatValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProtosStandardStringProtocolTest {
    @Test
    void directAdmissionRequiresExactBehaviorHomeAndPreludeProof() throws IOException {
        ProtosPrelude prelude = corePrelude();
        ProtosStringValue text = new ProtosStringValue("😀");
        Object size = prelude.stringPrototype().readLocalSlot("size").orElseThrow();
        Object at = prelude.stringPrototype().readLocalSlot("at").orElseThrow();
        Object equal = ProtosObjectValue.rootObject().readLocalSlot("==").orElseThrow();
        assertTrue(ProtosNumericSelectionNode.standard("size", text, size, prelude.stringPrototype(), prelude));
        assertTrue(ProtosNumericSelectionNode.standard("at", text, at, prelude.stringPrototype(), prelude));
        assertTrue(ProtosNumericSelectionNode.standard("==", text, equal, ProtosObjectValue.rootObject(), prelude));
        assertFalse(ProtosNumericSelectionNode.standard("size", text, size, ProtosObjectValue.rootObject(), prelude));
        assertFalse(ProtosNumericSelectionNode.standard("at", text, at, prelude.stringPrototype(), null));
        assertFalse(ProtosNumericSelectionNode.standard("==", text, equal, prelude.stringPrototype(), prelude));
        Object custom = com.guillermomolina.protos.runtime.ProtosClosureValue.externalClosure( (activation, supplied) -> true);
        assertFalse(ProtosNumericSelectionNode.standard("==", text, custom, ProtosObjectValue.rootObject(), prelude));
        var equalityCall = ProtosNumericSelectionNode.rootEqualityCall("==");
        assertTrue(equalityCall != null && equalityCall.isOwnerFree());
        assertTrue(ProtosNumericSelectionNode.standardLive("==", text, equal,
                ProtosObjectValue.rootObject(), prelude, equalityCall));
        assertTrue(ProtosNumericSelectionNode.standardLive("==", true, equal,
                ProtosObjectValue.rootObject(), prelude, equalityCall));
        assertFalse(ProtosNumericSelectionNode.standardLive("==", text, equal,
                ProtosObjectValue.rootObject(), prelude, null));
        assertFalse(ProtosNumericSelectionNode.standardLive("==", text, equal,
                ProtosObjectValue.rootObject(), null, equalityCall));
        assertFalse(ProtosNumericSelectionNode.standardLive("==", text, equal,
                prelude.stringPrototype(), prelude, equalityCall));
        assertFalse(ProtosNumericSelectionNode.standardLive("==", text, custom,
                ProtosObjectValue.rootObject(), prelude, equalityCall));
        ProtosObjectValue incompatible = new ProtosObjectValue(ProtosObjectValue.rootObject());
        incompatible.createLocalSlot("call", 1L);
        assertFalse(ProtosBytecodeRootNode.AdmitsStandardLongMatch.liveCanonicalCall(
                equalityCall, incompatible));
        assertFalse(ProtosNumericSelectionNode.standard("at", text, custom, prelude.stringPrototype(), prelude));
        assertFalse(ProtosStandardStringProtocol.isStandardSizeBehavior(custom));
        assertFalse(ProtosStandardStringProtocol.isStandardAtBehavior(custom));
    }

    @Test
    void primitiveBodiesPreserveValidationAndConstructionEquivalence() throws IOException {
        ProtosPrelude prelude = corePrelude();
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosStringValue text = new ProtosStringValue("Aé水😀e\u0301");
        for (String selector : List.of("size", "at", "+", "concat")) {
            Object behavior = prelude.stringPrototype().readLocalSlot(selector).orElseThrow();
            ProtosObjectValue invalid = new ProtosObjectValue(prelude.stringPrototype());
            assertThrows(ProtosSignalException.class,
                    () -> ProtosInvocation.invokeMessage(invalid, selector, List.of(), activation));
            if (!selector.equals("concat")) {
                assertThrows(ProtosSignalException.class, () -> ProtosInvocation.invokeMessage(
                        text, selector, List.of(text, text), activation));
            }
            if (selector.equals("size")) assertTrue(ProtosStandardStringProtocol.isStandardSizeBehavior(behavior));
            if (selector.equals("at")) assertTrue(ProtosStandardStringProtocol.isStandardAtBehavior(behavior));
        }
        assertEquals(text.value(), ((ProtosStringValue) ProtosInvocation.invokeMessage(
                text, "concat", List.of(), activation)).value());
        ProtosStringValue tail = new ProtosStringValue("😀");
        Object binary = ProtosInvocation.invokeMessage(text, "+", List.of(tail), activation);
        Object aggregate = ProtosInvocation.invokeMessage(text, "concat", List.of(tail), activation);
        assertTrue(com.guillermomolina.protos.runtime.ProtosIdentity.identical(binary, aggregate));
        assertEquals(ProtosStandardHashSupport.stringHash((ProtosStringValue) binary),
                ProtosInvocation.invokeMessage(aggregate, "hash", List.of(), activation));
        assertThrows(ProtosSignalException.class,
                () -> ProtosInvocation.invokeMessage(text, "hash", List.of(1L), activation));
        assertThrows(ProtosSignalException.class,
                () -> ProtosInvocation.invokeMessage(text, "concat", List.of(tail, 1L), activation));
        assertThrows(ProtosSignalException.class,
                () -> ProtosInvocation.invokeMessage(text, "+", List.of(1L), activation));
    }

    // Deliberately Java-side: this verifies frozen-prelude/bootstrap topology,
    // not observable String message semantics.
    @Test
    void stringPrototypeIsFrozenPreludeBindingDelegatingDirectlyToObject()
            throws IOException {
        ProtosPrelude prelude = corePrelude();

        assertSame(
                ProtosObjectValue.rootObject(),
                prelude.stringPrototype().parent().orElseThrow());
        assertTrue(prelude.bindings().isFrozen());
        Object each = prelude.stringPrototype().readLocalSlot("each").orElseThrow();
        assertTrue(ProtosStandardStringProtocol.isStandardEachImplementation(
                (com.guillermomolina.protos.runtime.ProtosClosureValue) each));
        assertTrue(prelude.stringPrototype().isFrozen());
        assertSame(
                prelude.stringPrototype(),
                prelude.bindings().readLocalSlot("String").orElseThrow());
    }

    @Test
    void unicode17GraphemeSegmentationRemainsAvailableBehindInternalBoundary() {
        assertEquals(1, ProtosUnicodeGraphemeSegmentation.count("e\u0301"));
        assertEquals(
                "e\u0301",
                ProtosUnicodeGraphemeSegmentation.at("e\u0301", 0));

        assertEquals(1, ProtosUnicodeGraphemeSegmentation.count("👨‍👩‍👧‍👦"));
        assertEquals(
                "👨‍👩‍👧‍👦",
                ProtosUnicodeGraphemeSegmentation.at("👨‍👩‍👧‍👦", 0));
    }

    // I091: String indices are exact Integer Unicode-scalar positions; size counts scalars.
    @Test
    void indicesAreExactScalarPositionsAndSizeCountsScalars() throws IOException {
        ProtosPrelude prelude = corePrelude();
        ProtosActivation a = prelude.newModuleActivation();
        ProtosStringValue ascii = new ProtosStringValue("abc");
        // U+1F600 occupies two UTF-16 units but one scalar position.
        ProtosStringValue mixed = new ProtosStringValue("a\uD83D\uDE00b");

        assertEquals("a", at(ascii, 0, a));
        assertEquals("c", at(ascii, 2, a));
        assertEquals("\uD83D\uDE00", at(mixed, 1, a));
        assertEquals("b", at(mixed, 2, a));
        Object size = ProtosInvocation.invokeMessage(mixed, "size", List.of(), a);
        assertTrue(ProtosNumericValueSupport.isIntegerInLongRange(size));
        assertEquals(String.valueOf("3"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(size));

        ProtosStringValue joined =
                (ProtosStringValue) ProtosInvocation.invokeMessage(ascii, "+", List.of(mixed), a);
        assertEquals("abca\uD83D\uDE00b", joined.value());
        assertEquals("\uD83D\uDE00", at(joined, 4, a));
    }

    @Test
    void invalidIndicesSignalWithoutTruncation() throws IOException {
        ProtosPrelude prelude = corePrelude();
        ProtosActivation a = prelude.newModuleActivation();
        ProtosStringValue mixed = new ProtosStringValue("a\uD83D\uDE00b");
        Object[] invalid = {
            Long.valueOf(-1),
            Long.valueOf(3),
            Long.valueOf(4),
            Long.valueOf((1L << 32) + 1),
            Long.valueOf(Long.MAX_VALUE),
            Long.valueOf(Long.MIN_VALUE),
            com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64), prelude),
            com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE), prelude),
            new ProtosFloatValue(1.0d),
        };
        for (Object bad : invalid) {
            assertThrows(
                    ProtosSignalException.class,
                    () -> ProtosInvocation.invokeMessage(mixed, "at", List.of(bad), a),
                    String.valueOf(bad));
        }
    }

    private static String at(ProtosStringValue string, long index, ProtosActivation a) {
        return ((ProtosStringValue)
                        ProtosInvocation.invokeMessage(
                                string, "at", List.of(Long.valueOf(index)), a))
                .value();
    }

    private static ProtosPrelude corePrelude() throws IOException {
        return new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"));
    }
}
