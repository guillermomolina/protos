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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import com.guillermomolina.protos.runtime.ProtosIndexedSnapshot;
import com.guillermomolina.protos.runtime.ProtosMatrixValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosVectorValue;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Representation-preserving indexed snapshots: octet, Integer, Float, Boolean
 * and reference generations, their primitive accessors and their independence
 * from later writes of Vector and Matrix sources.
 */
final class ProtosPerf047IndexedSnapshotTest {

    @Test
    void octetSnapshotReadsTheUnsignedRange() {
        byte[] octets = {0, 127, (byte) 128, (byte) 255};
        ProtosIndexedSnapshot snapshot = ProtosIndexedSnapshot.octetElements(octets);

        assertTrue(snapshot.isOctetStorage());
        assertFalse(snapshot.isLongStorage());
        assertFalse(snapshot.isObjectElementStorage());
        assertEquals(4, snapshot.length());
        assertEquals(0L, snapshot.longAt(0));
        assertEquals(127L, snapshot.longAt(1));
        assertEquals(128L, snapshot.longAt(2));
        assertEquals(255L, snapshot.longAt(3));
        assertEquals(Long.valueOf(255L), snapshot.at(3));
        assertThrows(IllegalStateException.class, () -> snapshot.doubleAt(0));
        assertThrows(IndexOutOfBoundsException.class, () -> snapshot.longAt(4));
    }

    @Test
    void primitiveSnapshotsExposeTheirCarrier() {
        ProtosIndexedSnapshot longs = ProtosIndexedSnapshot.longElements(new long[] {Long.MIN_VALUE, 7L});
        ProtosIndexedSnapshot doubles = ProtosIndexedSnapshot.doubleElements(new double[] {-0.0, 2.5});
        ProtosIndexedSnapshot booleans = ProtosIndexedSnapshot.booleanElements(new boolean[] {true, false});

        assertTrue(longs.isLongStorage());
        assertEquals(Long.MIN_VALUE, longs.longAt(0));
        assertEquals(7L, longs.longAt(1));
        assertTrue(doubles.isDoubleStorage());
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(doubles.doubleAt(0)));
        assertEquals(2.5, doubles.doubleAt(1));
        assertTrue(booleans.isBooleanStorage());
        assertTrue(booleans.booleanAt(0));
        assertFalse(booleans.booleanAt(1));
        assertThrows(IllegalStateException.class, () -> booleans.longAt(0));
        assertThrows(IndexOutOfBoundsException.class, () -> doubles.doubleAt(-1));
    }

    @Test
    void referenceAndEmptySnapshots() {
        Object first = new Object();
        ProtosIndexedSnapshot objects = ProtosIndexedSnapshot.elements(new Object[] {first, "x"}, 2);
        assertTrue(objects.isObjectElementStorage());
        assertSame(first, objects.at(0));
        assertThrows(IllegalStateException.class, () -> objects.longAt(0));

        for (ProtosIndexedSnapshot empty : List.of(
                ProtosIndexedSnapshot.octetElements(new byte[0]),
                ProtosIndexedSnapshot.longElements(new long[0]),
                ProtosIndexedSnapshot.doubleElements(new double[0]),
                ProtosIndexedSnapshot.booleanElements(new boolean[0]),
                ProtosIndexedSnapshot.elements(new Object[0], 0))) {
            assertEquals(0, empty.length());
            assertThrows(IndexOutOfBoundsException.class, () -> empty.at(0));
        }

        ProtosIndexedSnapshot associations =
                ProtosIndexedSnapshot.associations(new Object[] {"k", "v"}, 1);
        assertTrue(associations.isAssociations());
        assertFalse(associations.isObjectElementStorage());
        assertThrows(IllegalStateException.class, () -> associations.longAt(0));
    }

    @Test
    void vectorSnapshotsKeepRepresentationAndIndependence() {
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        ProtosVectorValue integers = new ProtosVectorValue(parent, List.of(1L, 2L));
        ProtosVectorValue floats = new ProtosVectorValue(parent, List.of(1.5, 2.5));
        ProtosVectorValue mixed = new ProtosVectorValue(parent, List.of(1L, 2.5));

        ProtosIndexedSnapshot integerSnapshot = integers.indexedGenerationSnapshot();
        ProtosIndexedSnapshot floatSnapshot = floats.indexedGenerationSnapshot();
        ProtosIndexedSnapshot mixedSnapshot = mixed.indexedGenerationSnapshot();
        integers.indexedPut(0L, 2.5);
        floats.indexedPut(0L, 9.0);

        assertTrue(integerSnapshot.isLongStorage());
        assertEquals(1L, integerSnapshot.longAt(0));
        assertTrue(floatSnapshot.isDoubleStorage());
        assertEquals(1.5, floatSnapshot.doubleAt(0));
        assertTrue(mixedSnapshot.isObjectElementStorage());
        assertEquals(1L, mixedSnapshot.at(0));
        assertEquals(2.5, mixedSnapshot.at(1));
    }

    @Test
    void matrixSnapshotsKeepRowMajorRepresentationAndIndependence() {
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        ProtosMatrixValue integers = new ProtosMatrixValue(parent, 1L, 3L, List.of(1L, 2L, 3L));
        ProtosMatrixValue objects = new ProtosMatrixValue(parent, 1L, 2L, List.of(1L, 2.5));

        ProtosIndexedSnapshot integerSnapshot = integers.indexedGenerationSnapshot();
        ProtosIndexedSnapshot objectSnapshot = objects.indexedGenerationSnapshot();

        assertTrue(integerSnapshot.isLongStorage());
        assertEquals(3, integerSnapshot.length());
        assertEquals(1L, integerSnapshot.longAt(0));
        assertEquals(3L, integerSnapshot.longAt(2));
        assertTrue(objectSnapshot.isObjectElementStorage());
        assertEquals(2.5, objectSnapshot.at(1));
    }

    @Test
    void mixedReferenceSnapshotKeepsTheExactLargeInteger() throws Exception {
        Object big = largeInteger();
        assertTrue(ProtosNumericValueSupport.isLargeInteger(big));
        Object[] values = {big, 7L, 2.5, Boolean.TRUE};
        ProtosIndexedSnapshot snapshot = ProtosIndexedSnapshot.elements(values, values.length);

        assertTrue(snapshot.isObjectElementStorage());
        assertSame(big, snapshot.at(0));
        assertEquals(7L, snapshot.at(1));
        assertEquals(2.5, snapshot.at(2));
        assertSame(Boolean.TRUE, snapshot.at(3));
        assertEquals("9223372036854775808", ProtosNumericValueSupport.integerDecimalText(snapshot.at(0)));
        assertThrows(IllegalStateException.class, () -> snapshot.longAt(1));
    }

    @Test
    void vectorAndMatrixWithLargeIntegerUseReferenceStorage() throws Exception {
        Object big = largeInteger();
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        ProtosVectorValue vector = new ProtosVectorValue(parent, List.of(1L, big, 2.5));
        ProtosMatrixValue matrix = new ProtosMatrixValue(parent, 2L, 2L, List.of(1L, big, 3L, 4L));

        ProtosIndexedSnapshot vectorSnapshot = vector.indexedGenerationSnapshot();
        ProtosIndexedSnapshot matrixSnapshot = matrix.indexedGenerationSnapshot();

        assertTrue(vectorSnapshot.isObjectElementStorage());
        assertEquals(3, vectorSnapshot.length());
        assertEquals(1L, vectorSnapshot.at(0));
        assertSame(big, vectorSnapshot.at(1));
        assertEquals(2.5, vectorSnapshot.at(2));
        assertTrue(matrixSnapshot.isObjectElementStorage());
        assertEquals(4, matrixSnapshot.length());
        assertSame(big, matrixSnapshot.at(1));
        assertEquals(4L, matrixSnapshot.at(3));
    }

    @Test
    void vectorSnapshotsAreIndependentOfSameRepresentationAndGeneralizingWrites() {
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        ProtosVectorValue vector = new ProtosVectorValue(parent, List.of(1L, 2L, 3L));

        ProtosIndexedSnapshot before = vector.indexedGenerationSnapshot();
        vector.indexedPut(0L, 10L);
        ProtosIndexedSnapshot afterSameRepresentation = vector.indexedGenerationSnapshot();
        vector.indexedPut(1L, 2.5);
        ProtosIndexedSnapshot afterGeneralization = vector.indexedGenerationSnapshot();
        vector.indexedPut(2L, 30L);

        assertTrue(before.isLongStorage());
        assertEquals(List.of(1L, 2L, 3L), List.of(before.longAt(0), before.longAt(1), before.longAt(2)));
        assertTrue(afterSameRepresentation.isLongStorage());
        assertEquals(10L, afterSameRepresentation.longAt(0));
        assertEquals(2L, afterSameRepresentation.longAt(1));
        assertEquals(3L, afterSameRepresentation.longAt(2));
        assertTrue(afterGeneralization.isObjectElementStorage());
        assertEquals(10L, afterGeneralization.at(0));
        assertEquals(2.5, afterGeneralization.at(1));
        assertEquals(3L, afterGeneralization.at(2));
    }

    @Test
    void matrixSnapshotsAreIndependentOfSameRepresentationAndGeneralizingWrites() {
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        ProtosMatrixValue matrix = new ProtosMatrixValue(parent, 2L, 2L, List.of(1L, 2L, 3L, 4L));

        ProtosIndexedSnapshot before = matrix.indexedGenerationSnapshot();
        matrix.indexedPut(0L, 0L, 10L);
        ProtosIndexedSnapshot afterSameRepresentation = matrix.indexedGenerationSnapshot();
        matrix.indexedPut(1L, 1L, 2.5);
        ProtosIndexedSnapshot afterGeneralization = matrix.indexedGenerationSnapshot();
        matrix.indexedPut(0L, 1L, 20L);

        assertTrue(before.isLongStorage());
        assertEquals(1L, before.longAt(0));
        assertEquals(4L, before.longAt(3));
        assertTrue(afterSameRepresentation.isLongStorage());
        assertEquals(10L, afterSameRepresentation.longAt(0));
        assertEquals(2L, afterSameRepresentation.longAt(1));
        assertTrue(afterGeneralization.isObjectElementStorage());
        assertEquals(10L, afterGeneralization.at(0));
        assertEquals(2L, afterGeneralization.at(1));
        assertEquals(2.5, afterGeneralization.at(3));
    }

    private static Object largeInteger() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        return ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(63), prelude);
    }
}
