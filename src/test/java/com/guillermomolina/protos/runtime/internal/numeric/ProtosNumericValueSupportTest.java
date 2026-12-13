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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** I091-B1: current numeric semantics and transfer boundary regressions. */
final class ProtosNumericValueSupportTest {

    @Test
    void onlyCurrentGuestNumericCarriersAreAdmitted() {
        assertTrue(ProtosNumericValueSupport.isCurrentInteger(
                Long.valueOf(42L)));
        assertTrue(ProtosNumericValueSupport.isCurrentFloat(
                new ProtosFloatValue(42.0)));
        assertTrue(ProtosNumericValueSupport.isCurrentNumber(
                Long.valueOf(42L)));

        assertTrue(ProtosNumericValueSupport.isCurrentNumber(42L));
        // I115: a Java double is the canonical guest Float.
        assertTrue(ProtosNumericValueSupport.isCurrentNumber(42.0));
        assertFalse(ProtosNumericValueSupport.isCurrentNumber(BigInteger.TEN));
        assertFalse(ProtosNumericValueSupport.isCurrentNumber(
                new ProtosObjectValue(ProtosObjectValue.rootObject())));

        assertEquals(Long.valueOf(42L), ProtosNumericValueSupport.requireCurrentInteger(42L));
        assertEquals(42.0, ProtosNumericValueSupport.currentFloatValue(42.0));
    }

    @Test
    void structuralShapesDistinguishNumericRepresentationsWithoutAuthenticatingFamilies()
            throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"));

        ProtosObjectValue prototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        Object marker = new Object();
        prototype.createLocalSlot("structuralProbe", marker);
        prototype.freeze();

        ProtosObjectValue ordinary = new ProtosObjectValue(prototype);
        ordinary.freeze();

        ProtosLargeIntegerValue large = new ProtosLargeIntegerValue(
                prototype, BigInteger.ONE.shiftLeft(130));

        Object family = new Object();
        ProtosSealedValue sealed = ProtosSealedValue.seal(
                family, ordinary, new Object());

        ProtosObjectValue fraction = assertInstanceOf(
                ProtosObjectValue.class,
                ProtosNumericValueSupport.divideIntegersExactly(
                        1L, 3L, prelude));

        ProtosObjectValue complex = assertInstanceOf(
                ProtosObjectValue.class,
                ProtosComplexNumericSupport.normalize(1L, 2L, prelude));

        assertTrue(ProtosNumericValueSupport.isCurrentNumber(large));
        assertTrue(ProtosNumericValueSupport.isFraction(fraction));
        assertTrue(ProtosComplexNumericSupport.isComplex(complex));
        assertFalse(ProtosNumericValueSupport.isCurrentNumber(sealed));
        assertFalse(ProtosNumericValueSupport.isCurrentNumber(ordinary));

        assertNotSame(ordinary.getShape(), large.getShape());
        assertNotSame(ordinary.getShape(), sealed.getShape());
        assertNotSame(large.getShape(), sealed.getShape());
        assertSame(sealed.getShape(), fraction.getShape());
        assertSame(sealed.getShape(), complex.getShape());

        var ordinarySelection =
                ProtosValueLookup.selectStructural(ordinary, "structuralProbe");
        assertNotNull(ordinarySelection);

        var ordinaryShared = ordinarySelection.withoutOwners();
        assertSame(prototype, ordinaryShared.liveHomeOrNull(ordinary));
        assertSame(marker, ordinaryShared.readFrom(prototype));

        assertNull(ordinaryShared.liveHomeOrNull(large));
        assertNull(ordinaryShared.liveHomeOrNull(fraction));
        assertNull(ordinaryShared.liveHomeOrNull(complex));

        var sealedSelection =
                ProtosValueLookup.selectStructural(sealed, "structuralProbe");
        assertNotNull(sealedSelection);

        var sealedShared = sealedSelection.withoutOwners();
        assertSame(prototype, sealedShared.liveHomeOrNull(sealed));
        assertSame(marker, sealedShared.readFrom(prototype));

        // Matching sealed Shapes never authenticate numeric family membership.
        assertNull(sealedShared.liveHomeOrNull(fraction));
        assertNull(sealedShared.liveHomeOrNull(complex));

        assertNull(ProtosValueLookup.selectStructural(large, "structuralProbe"));
        assertNull(ProtosValueLookup.selectStructural(fraction, "structuralProbe"));
        assertNull(ProtosValueLookup.selectStructural(complex, "structuralProbe"));

        assertTrue(sealed.belongsTo(family));
        assertFalse(sealed.belongsTo(new Object()));
    }

    @Test
    void currentNumericValueIdentityAndHashAreUnchanged() {
        Long first = Long.valueOf(42L);
        Long twin =
                Long.valueOf(42L);
        Long other = Long.valueOf(43L);

        assertTrue(ProtosNumericValueSupport.sameCurrentFamilyIdentity(first, twin));
        assertFalse(ProtosNumericValueSupport.sameCurrentFamilyIdentity(first, other));
        assertTrue(ProtosIdentity.identical(first, twin));
        assertEquals(
                ProtosNumericValueSupport.currentNumericIdentityHash(first),
                ProtosIdentity.identityHash(first));
        assertEquals(
                ProtosIdentity.identityHash(first),
                ProtosIdentity.identityHash(twin));

        ProtosFloatValue positiveZero = new ProtosFloatValue(0.0d);
        ProtosFloatValue negativeZero = new ProtosFloatValue(-0.0d);
        ProtosFloatValue nanOne = new ProtosFloatValue(Double.NaN);
        ProtosFloatValue nanTwo =
                new ProtosFloatValue(
                        Double.longBitsToDouble(0x7ff0000000000001L));

        assertFalse(ProtosIdentity.identical(positiveZero, negativeZero));
        assertNotEquals(
                ProtosIdentity.identityHash(positiveZero),
                ProtosIdentity.identityHash(negativeZero));
        assertTrue(ProtosIdentity.identical(nanOne, nanTwo));
        assertEquals(
                ProtosIdentity.identityHash(nanOne),
                ProtosIdentity.identityHash(nanTwo));

        assertFalse(ProtosIdentity.identical(first, new ProtosFloatValue(42.0)));
        assertThrows(
                IllegalArgumentException.class,
                () -> ProtosNumericValueSupport.currentNumericIdentityHash(
                        new ProtosObjectValue(ProtosObjectValue.rootObject())));
    }

    @Test
    void detachedNumberCopiesPreserveExactValuesAndIeeeBits() throws IOException {
        ProtosPrelude destination = new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        Long small = Long.valueOf(Long.MIN_VALUE);
        Object large = com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerWithPrototype(BigInteger.ONE.shiftLeft(130), com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject());
        ProtosFloatValue negativeZero = new ProtosFloatValue(-0.0d);

        Long smallCopy = assertInstanceOf(
                Long.class,
                ProtosNumericValueSupport.copyCurrentNumberOrNull(small, destination));
        ProtosLargeIntegerValue largeCopy = assertInstanceOf(
                ProtosLargeIntegerValue.class,
                ProtosNumericValueSupport.copyCurrentNumberOrNull(large, destination));
        ProtosFloatValue floatCopy = assertInstanceOf(
                ProtosFloatValue.class,
                ProtosNumericValueSupport.copyCurrentNumberOrNull(negativeZero, destination));

        assertSame(small, smallCopy);
        assertNotSame(large, largeCopy);
        // A Float is an immutable value: a copy may share it, bit for bit.
        assertEquals(Double.doubleToRawLongBits(negativeZero.value()),
                Double.doubleToRawLongBits(floatCopy.value()));

        assertEquals(Long.MIN_VALUE, smallCopy.longValue());
        assertEquals(com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(large), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(largeCopy));
        // I091: a large Integer is rematerialized with the destination's BigInteger prototype.
        assertSame(destination.bigIntegerPrototype(), largeCopy.parent().orElseThrow());
        assertTrue(largeCopy.isFrozen());
        assertTrue(ProtosIdentity.identical(large, largeCopy));
        assertEquals(ProtosIdentity.identityHash(large), ProtosIdentity.identityHash(largeCopy));
        assertEquals(
                Double.doubleToRawLongBits(negativeZero.value()),
                Double.doubleToRawLongBits(floatCopy.value()));

        assertEquals(Long.valueOf(12L), ProtosNumericValueSupport.copyCurrentNumberOrNull(12L, destination));
        assertNull(ProtosNumericValueSupport.copyCurrentNumberOrNull(
                Boolean.TRUE, destination));
    }
}
