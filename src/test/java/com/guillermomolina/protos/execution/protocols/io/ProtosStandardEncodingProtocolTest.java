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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosFloatValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class ProtosStandardEncodingProtocolTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    // Deliberately Java-side: physical bootstrap representation, exact local-slot
    // inventory, internal portable descriptor kind, and represented parent are
    // implementation-owned checks rather than source-level conversion behavior.
    @Test
    void bootstrapExposesFrozenEncodingFactoryAndExactlyFourPortableDescriptors()
            throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosObjectValue encoding = prelude.encodingPrototype();

        assertSame(ProtosObjectValue.rootObject(), encoding.parent().orElseThrow());
        assertTrue(encoding.isFrozen());
        assertEquals(
                Set.of("UTF8", "UTF16LE", "UTF16BE", "Latin1", "encode", "decode"),
                encoding.localSlotsSnapshot().keySet());

        assertPortable(encoding, "UTF8", ProtosEncodingValue.PortableKind.UTF8);
        assertPortable(encoding, "UTF16LE", ProtosEncodingValue.PortableKind.UTF16LE);
        assertPortable(encoding, "UTF16BE", ProtosEncodingValue.PortableKind.UTF16BE);
        assertPortable(encoding, "Latin1", ProtosEncodingValue.PortableKind.LATIN1);
        assertFalse(encoding.hasLocalSlot("call"));
    }

    // I091: decode admits exactly the Integers 0..255 as octets; encode yields shared octets.
    @Test
    void decodeAdmitsOnlyExactOctetIntegers() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        Object latin1 = descriptor(prelude, "Latin1");
        ProtosObjectValue bytesPrototype = bytesPrototype(prelude, a);

        assertEquals(
                "\u0000\u00ff",
                decode(latin1, bytes(bytesPrototype, Long.valueOf(0), Long.valueOf(255)), a));

        Object[] invalid = {
            Long.valueOf(-1),
            Long.valueOf(256),
            Long.valueOf((1L << 32) + 65),
            com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64), prelude),
            com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(65)), prelude),
            new ProtosFloatValue(65.0d),
        };
        for (Object bad : invalid) {
            // A malformed octet can never enter Bytes, so decode only ever sees exact octets.
            ProtosBytesValue bytes = bytes(bytesPrototype, Long.valueOf(65));
            assertThrows(IllegalArgumentException.class, () -> bytes.indexedAdd(bad), String.valueOf(bad));
            assertEquals("A", decode(latin1, bytes, a));
        }
    }

    @Test
    void binaryOctetsRoundTripThroughLatin1() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        Object latin1 = descriptor(prelude, "Latin1");
        ProtosObjectValue bytesPrototype = bytesPrototype(prelude, a);
        ProtosBytesValue binary =
                bytes(bytesPrototype, Long.valueOf(0), Long.valueOf(0x7f), Long.valueOf(0x80), Long.valueOf(0xff));
        String text = decode(latin1, binary, a);
        assertEquals("\u0000\u007f\u0080\u00ff", text);
        ProtosBytesValue encoded =
                assertInstanceOf(
                        ProtosBytesValue.class,
                        ProtosInvocation.invokeMessage(latin1, "encode", List.of(new ProtosStringValue(text)), a));
        assertArrayEquals(new byte[] {0, 0x7f, (byte) 0x80, (byte) 0xff}, encoded.octetSnapshot());
        assertEquals(
                List.of("0", "127", "128", "255"),
                encoded.indexedSnapshot().stream()
                        .map(com.guillermomolina.protos.runtime.ProtosNumericValueSupport::integerDecimalText)
                        .toList());
    }

    @Test
    void hostOctetBuffersAreNeverSharedWithBytes() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        Object latin1 = descriptor(prelude, "Latin1");
        byte[] source = {0x41, (byte) 0xff};
        ProtosBytesValue bytes = new ProtosBytesValue(bytesPrototype(prelude, a), source);
        source[0] = 0x42;
        assertEquals("A\u00ff", decode(latin1, bytes, a));
        byte[] snapshot = bytes.octetSnapshot();
        snapshot[1] = 0x43;
        assertEquals("A\u00ff", decode(latin1, bytes, a));
        assertArrayEquals(new byte[] {0x41, (byte) 0xff}, bytes.octetSnapshot());
    }

    @Test
    void portableEncodingsRoundTripAndMalformedTextIsAnEncodingError() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        String text = "a\u00e9\uD83D\uDE00";
        for (String name : List.of("UTF8", "UTF16LE", "UTF16BE")) {
            Object encoding = descriptor(prelude, name);
            ProtosBytesValue encoded =
                    assertInstanceOf(
                            ProtosBytesValue.class,
                            ProtosInvocation.invokeMessage(
                                    encoding, "encode", List.of(new ProtosStringValue(text)), a));
            for (Object octet : encoded.indexedSnapshot()) {
                assertTrue((octet instanceof java.lang.Long compact && compact.longValue() >= 0 && compact.longValue() <= 255), name);
            }
            assertEquals(text, decode(encoding, encoded, a), name);
        }
        ProtosBytesValue utf8 =
                (ProtosBytesValue)
                        ProtosInvocation.invokeMessage(
                                descriptor(prelude, "UTF8"), "encode", List.of(new ProtosStringValue("\uD83D\uDE00")), a);
        assertEquals(
                List.of("240", "159", "152", "128"),
                utf8.indexedSnapshot().stream().map(com.guillermomolina.protos.runtime.ProtosNumericValueSupport::integerDecimalText).toList());

        ProtosBytesValue malformed =
                bytes(bytesPrototype(prelude, a), Long.valueOf(0xc3), Long.valueOf(0x28));
        assertEncodingError(
                a, () -> ProtosInvocation.invokeMessage(descriptor(prelude, "UTF8"), "decode", List.of(malformed), a));
        assertEncodingError(
                a,
                () ->
                        ProtosInvocation.invokeMessage(
                                descriptor(prelude, "Latin1"), "encode", List.of(new ProtosStringValue("\u20ac")), a));
    }

    @Test
    void portableEncodingProducesExactOctetsForEveryScalarClass() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        String text = "A\u00e9\u20ac\uD83D\uDE00";
        assertArrayEquals(
                new byte[] {0x41, (byte) 0xc3, (byte) 0xa9, (byte) 0xe2, (byte) 0x82, (byte) 0xac,
                    (byte) 0xf0, (byte) 0x9f, (byte) 0x98, (byte) 0x80},
                encode(descriptor(prelude, "UTF8"), text, a).octetSnapshot());
        assertArrayEquals(
                new byte[] {0x41, 0, (byte) 0xe9, 0, (byte) 0xac, 0x20,
                    0x3d, (byte) 0xd8, 0x00, (byte) 0xde},
                encode(descriptor(prelude, "UTF16LE"), text, a).octetSnapshot());
        assertArrayEquals(
                new byte[] {0, 0x41, 0, (byte) 0xe9, 0x20, (byte) 0xac,
                    (byte) 0xd8, 0x3d, (byte) 0xde, 0x00},
                encode(descriptor(prelude, "UTF16BE"), text, a).octetSnapshot());
        for (String name : List.of("UTF8", "UTF16LE", "UTF16BE", "Latin1")) {
            Object encoding = descriptor(prelude, name);
            assertEquals(0, encode(encoding, "", a).indexedSize(), name);
            assertEquals("", decode(encoding, octets(bytesPrototype(prelude, a)), a), name);
            assertEquals("Az", decode(encoding, encode(encoding, "Az", a), a), name);
        }
        // An initial U+FEFF in text is ordinary text, never a suppressed BOM.
        assertArrayEquals(
                new byte[] {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 0x41},
                encode(descriptor(prelude, "UTF8"), "\ufeffA", a).octetSnapshot());
    }

    @Test
    void latin1CoversAllOctetsAndRejectsWiderScalars() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        Object latin1 = descriptor(prelude, "Latin1");
        byte[] all = new byte[256];
        StringBuilder text = new StringBuilder();
        for (int octet = 0; octet < 256; octet++) {
            all[octet] = (byte) octet;
            text.append((char) octet);
        }
        assertEquals(text.toString(), decode(latin1, new ProtosBytesValue(bytesPrototype(prelude, a), all), a));
        assertArrayEquals(all, encode(latin1, text.toString(), a).octetSnapshot());
        for (String unrepresentable : List.of("\u0100", "a\u20ac", "\uD83D\uDE00")) {
            assertEncodingError(a, () -> encode(latin1, unrepresentable, a));
        }
    }

    @Test
    void encodedBytesAreFreshAndIndependent() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        for (String name : List.of("UTF8", "UTF16LE", "UTF16BE", "Latin1")) {
            Object encoding = descriptor(prelude, name);
            ProtosBytesValue emptyFirst = encode(encoding, "", a);
            ProtosBytesValue emptySecond = encode(encoding, "", a);
            assertNotSame(emptyFirst, emptySecond, name);
            emptyFirst.indexedAdd(Long.valueOf(1));
            assertEquals(0, emptySecond.indexedSize(), name);

            ProtosBytesValue first = encode(encoding, "ab", a);
            ProtosBytesValue second = encode(encoding, "ab", a);
            assertNotSame(first, second, name);
            byte[] expected = second.octetSnapshot();
            first.indexedPut(0, Long.valueOf(0x7a));
            first.indexedAdd(Long.valueOf(0x7a));
            assertArrayEquals(expected, second.octetSnapshot(), name);
        }
    }

    @Test
    void decodedStringsAreCanonicalAndDetachedFromInputBytes() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        String text = "k\u00e9\u20ac\uD83D\uDE00";
        ProtosStringValue literal = new ProtosStringValue(text);
        for (String name : List.of("UTF8", "UTF16LE", "UTF16BE")) {
            Object encoding = descriptor(prelude, name);
            ProtosBytesValue source = encode(encoding, text, a);
            ProtosStringValue decoded = decodeValue(encoding, source, a);
            source.indexedPut(0, Long.valueOf(0x21));
            source.indexedAdd(Long.valueOf(0x21));
            assertEquals(text, decoded.value(), name);
            assertTrue(decoded.textForRuntime().isCompatibleToUncached(ProtosStringValue.UTF_32), name);
            assertEquals(literal.textForRuntime(), decoded.textForRuntime(), name);
            assertEquals(literal.textForRuntime().hashCode(), decoded.textForRuntime().hashCode(), name);
        }
    }

    @Test
    void strictMalformedPortableInputIsAnEncodingError() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        ProtosObjectValue prototype = bytesPrototype(prelude, a);
        int[][] utf8 = {
            {0xc0, 0xaf}, {0xe0, 0x80, 0xaf}, {0xf0, 0x80, 0x80, 0xaf},
            {0xed, 0xa0, 0x80}, {0xed, 0xbf, 0xbf},
            {0xf4, 0x90, 0x80, 0x80}, {0xf5, 0x80, 0x80, 0x80},
            {0x80}, {0x41, 0xbf},
            {0xc3}, {0xe2, 0x82}, {0xf0, 0x9f, 0x98},
        };
        for (int[] octets : utf8) {
            assertEncodingError(a, () -> decode(descriptor(prelude, "UTF8"), octets(prototype, octets), a));
        }
        int[][] utf16le = {{0x41}, {0x41, 0x00, 0x42}, {0x3d, 0xd8}, {0x00, 0xde}, {0x3d, 0xd8, 0x41, 0x00}};
        int[][] utf16be = {{0x41}, {0x00, 0x41, 0x42}, {0xd8, 0x3d}, {0xde, 0x00}, {0xd8, 0x3d, 0x00, 0x41}};
        for (int[] octets : utf16le) {
            assertEncodingError(a, () -> decode(descriptor(prelude, "UTF16LE"), octets(prototype, octets), a));
        }
        for (int[] octets : utf16be) {
            assertEncodingError(a, () -> decode(descriptor(prelude, "UTF16BE"), octets(prototype, octets), a));
        }
    }

    @Test
    void initialMatchingBomIsConsumedOnceAndInteriorBomIsText() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        ProtosObjectValue prototype = bytesPrototype(prelude, a);
        Object utf8 = descriptor(prelude, "UTF8");
        assertEquals("A", decode(utf8, octets(prototype, 0xef, 0xbb, 0xbf, 0x41), a));
        assertEquals("", decode(utf8, octets(prototype, 0xef, 0xbb, 0xbf), a));
        assertEquals("\ufeffA", decode(utf8, octets(prototype, 0xef, 0xbb, 0xbf, 0xef, 0xbb, 0xbf, 0x41), a));
        assertEquals("A\ufeff", decode(utf8, octets(prototype, 0x41, 0xef, 0xbb, 0xbf), a));
        Object le = descriptor(prelude, "UTF16LE");
        assertEquals("A", decode(le, octets(prototype, 0xff, 0xfe, 0x41, 0x00), a));
        assertEquals("", decode(le, octets(prototype, 0xff, 0xfe), a));
        assertEquals("\ufeff", decode(le, octets(prototype, 0xff, 0xfe, 0xff, 0xfe), a));
        // A BOM of the other byte order never switches the selected Encoding.
        assertEquals("\ufffe", decode(le, octets(prototype, 0xfe, 0xff), a));
        Object be = descriptor(prelude, "UTF16BE");
        assertEquals("A", decode(be, octets(prototype, 0xfe, 0xff, 0x00, 0x41), a));
        assertEquals("A\ufeff", decode(be, octets(prototype, 0x00, 0x41, 0xfe, 0xff), a));
        // Latin1 has no BOM: the octets are ordinary text.
        assertEquals("\u00ef\u00bb\u00bf", decode(descriptor(prelude, "Latin1"), octets(prototype, 0xef, 0xbb, 0xbf), a));
    }

    @Test
    void invalidReceiverArgumentAndArityRemainOrdinaryErrors() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
        ProtosActivation a = prelude.newModuleActivation();
        Object utf8 = descriptor(prelude, "UTF8");
        ProtosBytesValue octets = octets(bytesPrototype(prelude, a), 0x41);
        ProtosStringValue text = new ProtosStringValue("A");

        ProtosObjectValue copied = new ProtosObjectValue(ProtosObjectValue.rootObject());
        copied.createLocalSlot("encode", prelude.encodingPrototype().readLocalSlot("encode").orElseThrow());
        copied.createLocalSlot("decode", prelude.encodingPrototype().readLocalSlot("decode").orElseThrow());
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(copied, "encode", List.of(text), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(copied, "decode", List.of(octets), a));

        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "encode", List.of(octets), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "decode", List.of(text), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "encode", List.of(), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "decode", List.of(), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "encode", List.of(text, text), a));
        assertOrdinaryError(a, () -> ProtosInvocation.invokeMessage(utf8, "decode", List.of(octets, octets), a));
    }

    private static ProtosBytesValue encode(Object encoding, String text, ProtosActivation a) {
        return assertInstanceOf(
                ProtosBytesValue.class,
                ProtosInvocation.invokeMessage(encoding, "encode", List.of(new ProtosStringValue(text)), a));
    }

    private static ProtosStringValue decodeValue(Object encoding, ProtosBytesValue bytes, ProtosActivation a) {
        return assertInstanceOf(
                ProtosStringValue.class, ProtosInvocation.invokeMessage(encoding, "decode", List.of(bytes), a));
    }

    private static ProtosBytesValue octets(ProtosObjectValue prototype, int... octets) {
        ProtosBytesValue bytes = new ProtosBytesValue(prototype);
        for (int octet : octets) {
            bytes.indexedAdd(Long.valueOf(octet));
        }
        return bytes;
    }

    private static void assertOrdinaryError(ProtosActivation a, Runnable operation) {
        ProtosSignalException signal = assertThrows(ProtosSignalException.class, operation::run);
        assertSame(
                ProtosCoreErrors.prototype(a, ProtosCoreErrors.StandardError.ERROR),
                signal.error().parent().orElseThrow());
    }

    private static Object descriptor(ProtosPrelude prelude, String name) {
        return prelude.encodingPrototype().readLocalSlot(name).orElseThrow();
    }

    private static ProtosObjectValue bytesPrototype(ProtosPrelude prelude, ProtosActivation a) {
        Object encoded =
                ProtosInvocation.invokeMessage(
                        descriptor(prelude, "UTF8"), "encode", List.of(new ProtosStringValue("")), a);
        return (ProtosObjectValue) ((ProtosBytesValue) encoded).parent().orElseThrow();
    }

    private static ProtosBytesValue bytes(ProtosObjectValue prototype, Object... octets) {
        ProtosBytesValue bytes = new ProtosBytesValue(prototype);
        for (Object octet : octets) {
            bytes.indexedAdd(octet);
        }
        return bytes;
    }

    private static String decode(Object encoding, ProtosBytesValue bytes, ProtosActivation a) {
        return ((ProtosStringValue) ProtosInvocation.invokeMessage(encoding, "decode", List.of(bytes), a))
                .value();
    }

    private static void assertEncodingError(ProtosActivation a, Runnable operation) {
        ProtosSignalException signal = assertThrows(ProtosSignalException.class, operation::run);
        assertSame(
                ProtosCoreErrors.prototype(a, ProtosCoreErrors.StandardError.ENCODING_ERROR),
                signal.error().parent().orElseThrow());
    }

    private static void assertPortable(
            ProtosObjectValue encoding,
            String slot,
            ProtosEncodingValue.PortableKind kind) {
        ProtosEncodingValue descriptor =
                assertInstanceOf(
                        ProtosEncodingValue.class,
                        encoding.readLocalSlot(slot).orElseThrow());
        assertSame(encoding, descriptor.representedDelegationParent(null));
        assertTrue(descriptor.isPortableForRuntime());
        assertEquals(kind, descriptor.portableKindForRuntime());
    }

}
