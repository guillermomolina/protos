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

import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosIndexedSnapshot;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * PERF025 focal evidence for generation-backed shallow Array snapshots.
 *
 * <p>Snapshot publication must not copy the complete indexed sequence.
 * A generation that has been exposed as a snapshot is immutable from that
 * point onward; the first later replacement detaches the live Array to a new
 * generation, leaving every established snapshot stable.
 */
final class ProtosPerf025ArraySnapshotGenerationTest {
    private static final Path ARRAY_SOURCE =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/runtime/values/"
                            + "ProtosArrayValue.java");

    @Test
    void generalizedConstructionPreservesPrimitiveStorageAndOwnership() {
        Object parent = ProtosObjectValue.rootObject();
        Object marker = new Object();
        Object other = new Object();

        for (ProtosArrayValue.FromArrayNode node :
                new ProtosArrayValue.FromArrayNode[] {
                    ProtosArrayValue.FromArrayNode.create(),
                    ProtosArrayValue.FromArrayNode.getUncached()
                }) {

            ProtosArrayValue initial = node.execute(
                    parent, new Object[] {1L, 2L});
            assertFalse(initial.requiresTransferPopulationForRuntime());
            assertEquals(List.of(1L, 2L), initial.indexedSnapshot());

            ProtosArrayValue mixed = node.execute(
                    parent, new Object[] {1L, marker});
            assertTrue(mixed.requiresTransferPopulationForRuntime());
            assertEquals(List.of(1L, marker), mixed.indexedSnapshot());

            // Exercise the stable non-primitive first-family profile.
            for (int repeat = 0; repeat < 16; repeat++) {
                Object first = repeat % 2 == 0 ? marker : other;
                Object[] supplied = {first, 7L};

                ProtosArrayValue array = node.execute(parent, supplied);
                assertTrue(array.requiresTransferPopulationForRuntime());
                assertSame(parent, array.parent().orElseThrow());

                supplied[0] = new Object();
                supplied[1] = 99L;

                assertEquals(List.of(first, 7L), array.indexedSnapshot());
            }

            // A generalized construction site must still recover each
            // primitive storage representation when its values permit it.
            Object[][] homogeneous = {
                {3L, 4L},
                {1.5d, 2.5d},
                {true, false},
                {Integer.valueOf(8), Integer.valueOf(9)}
            };

            List<?> expected = List.of(
                    List.of(3L, 4L),
                    List.of(1.5d, 2.5d),
                    List.of(true, false),
                    List.of(8L, 9L));

            for (int family = 0; family < homogeneous.length; family++) {
                ProtosArrayValue array = node.execute(
                        parent, homogeneous[family]);

                assertFalse(array.requiresTransferPopulationForRuntime());
                assertEquals(expected.get(family), array.indexedSnapshot());

                ProtosArrayValue destination =
                        ProtosArrayValue.transferShellForRuntime(parent, array);

                assertFalse(destination.requiresTransferPopulationForRuntime());
                assertEquals(array.indexedSnapshot(), destination.indexedSnapshot());
            }

            ProtosArrayValue heterogeneous = node.execute(
                    parent, new Object[] {3L, true, 4.5d, marker});

            assertTrue(heterogeneous.requiresTransferPopulationForRuntime());
            assertEquals(
                    List.of(3L, true, 4.5d, marker),
                    heterogeneous.indexedSnapshot());

            ProtosArrayValue empty = node.execute(parent, new Object[0]);
            assertEquals(List.of(), empty.indexedSnapshot());

            assertEquals(List.of(1L, 2L), initial.indexedSnapshot());
            assertEquals(List.of(1L, marker), mixed.indexedSnapshot());
        }
    }

    @Test
    void unpublishedArrayReplacesInPlaceAndRepeatedSnapshotsReuseGeneration()
            throws Exception {
        Object first = new Object();
        Object replacement = new Object();

        ProtosArrayValue array =
                new ProtosArrayValue(
                        ProtosObjectValue.rootObject(),
                        List.of(first));

        Object initialGeneration = indexedGeneration(array);

        assertSame(
                replacement,
                array.indexedPut(0, replacement));
        assertSame(
                initialGeneration,
                indexedGeneration(array),
                "ordinary replacement before snapshot publication must not copy storage");

        List<Object> firstSnapshot = array.indexedSnapshot();

        assertSame(replacement, firstSnapshot.get(0));
        assertSame(initialGeneration, indexedGeneration(array));
        assertSame(
                firstSnapshot,
                array.indexedSnapshot(),
                "repeated snapshots without mutation must reuse the published generation view");
    }

    @Test
    void firstReplacementAfterPublicationDetachesAndPreservesEveryOldSnapshot()
            throws Exception {
        Object first = new Object();
        Object second = new Object();
        Object third = new Object();

        ProtosArrayValue array =
                new ProtosArrayValue(
                        ProtosObjectValue.rootObject(),
                        List.of(first));

        List<Object> firstSnapshot = array.indexedSnapshot();
        Object firstGeneration = indexedGeneration(array);

        assertSame(second, array.indexedPut(0, second));

        Object secondGeneration = indexedGeneration(array);
        assertNotSame(
                firstGeneration,
                secondGeneration,
                "first write after publication must detach the live Array");
        assertSame(first, firstSnapshot.get(0));
        assertSame(second, array.indexedAt(0));

        List<Object> secondSnapshot = array.indexedSnapshot();
        assertSame(second, secondSnapshot.get(0));
        assertSame(secondSnapshot, array.indexedSnapshot());

        assertSame(third, array.indexedPut(0, third));

        Object thirdGeneration = indexedGeneration(array);
        assertNotSame(
                secondGeneration,
                thirdGeneration,
                "each published generation must detach before a later write");
        assertSame(first, firstSnapshot.get(0));
        assertSame(second, secondSnapshot.get(0));
        assertSame(third, array.indexedSnapshot().get(0));
    }

    @Test
    void snapshotViewIsReadOnlyAndStateBoundariesKeepExistingOrdering()
            throws Exception {
        Object first = new Object();
        Object replacement = new Object();

        ProtosArrayValue closed =
                new ProtosArrayValue(
                        ProtosObjectValue.rootObject(),
                        List.of(first));
        List<Object> closedSnapshot = closed.indexedSnapshot();

        assertThrows(
                UnsupportedOperationException.class,
                () -> closedSnapshot.set(0, replacement));

        closed.close();
        assertSame(
                replacement,
                closed.indexedPut(0, replacement));
        assertSame(first, closedSnapshot.get(0));
        assertSame(replacement, closed.indexedAt(0));

        ProtosArrayValue frozen =
                new ProtosArrayValue(
                        ProtosObjectValue.rootObject(),
                        List.of(first));
        List<Object> frozenSnapshot = frozen.indexedSnapshot();
        Object frozenGeneration = indexedGeneration(frozen);
        frozen.freeze();

        assertThrows(
                IllegalStateException.class,
                () ->
                        frozen.indexedPut(
                                99,
                                replacement));

        assertSame(
                frozenGeneration,
                indexedGeneration(frozen),
                "a rejected frozen write must not detach storage");
        assertSame(frozenSnapshot, frozen.indexedSnapshot());
        assertSame(first, frozenSnapshot.get(0));
    }

    @Test
    void constructorIsolationAndSourceFreezeCowInsteadOfEagerSnapshotCopy()
            throws Exception {
        Object first = new Object();
        Object externalReplacement = new Object();

        ArrayList<Object> supplied = new ArrayList<>();
        supplied.add(first);

        ProtosArrayValue array =
                new ProtosArrayValue(
                        ProtosObjectValue.rootObject(),
                        supplied);

        supplied.set(0, externalReplacement);

        assertSame(first, array.indexedAt(0));
        assertSame(first, array.indexedSnapshot().get(0));

        String source = Files.readString(ARRAY_SOURCE);

        // A published generation is shared by both snapshot forms; only a later write
        // detaches a fresh indexed backing.
        assertTrue(source.contains("ProtosIndexedSnapshot.elements(elements, elements.length)"));
        assertTrue(source.contains("new IndexedGeneration(elements.clone())"));
        assertFalse(
                source.contains("return List.copyOf(elements);"),
                "indexedSnapshot must not return to an eager O(n) element-reference copy");
    }

    @Test
    void elementsSnapshotBoundsUsePrimitiveRangeChecks() {
        Object first = new Object();
        Object second = new Object();
        Object[] values = {first, second};

        ProtosIndexedSnapshot empty = ProtosIndexedSnapshot.elements(values, 0);
        assertEquals(0, empty.length());

        ProtosIndexedSnapshot prefix = ProtosIndexedSnapshot.elements(values, 1);
        assertEquals(1, prefix.length());
        assertSame(first, prefix.at(0));

        ProtosIndexedSnapshot full = ProtosIndexedSnapshot.elements(values, values.length);
        assertEquals(2, full.length());
        assertSame(first, full.at(0));
        assertSame(second, full.at(1));
        assertNotSame(prefix, full);

        assertThrows(
                IndexOutOfBoundsException.class,
                () -> ProtosIndexedSnapshot.elements(values, -1));
        assertThrows(
                IndexOutOfBoundsException.class,
                () -> ProtosIndexedSnapshot.elements(values, values.length + 1));
    }

    private static Object indexedGeneration(ProtosArrayValue array)
            throws Exception {
        Field field =
                ProtosArrayValue.class.getDeclaredField("indexedGeneration");
        field.setAccessible(true);
        return field.get(array);
    }

    @Test
    void indexedSnapshotRejectsNegativeAndLengthIndexes() {
        ProtosIndexedSnapshot elements =
                ProtosIndexedSnapshot.elements(new Object[] {"a", "b"}, 2);
        assertThrows(IndexOutOfBoundsException.class, () -> elements.at(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> elements.at(2));
        ProtosIndexedSnapshot associations =
                ProtosIndexedSnapshot.associations(new Object[] {"k", "v"}, 1);
        assertThrows(IndexOutOfBoundsException.class, () -> associations.keyAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> associations.keyAt(1));
        assertThrows(IndexOutOfBoundsException.class, () -> associations.valueAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> associations.valueAt(1));
    }

    @Test
    void emptyIndexedSnapshotsHaveNoPositions() {
        ProtosIndexedSnapshot elements = ProtosIndexedSnapshot.elements(new Object[0], 0);
        assertEquals(0, elements.length());
        assertThrows(IndexOutOfBoundsException.class, () -> elements.at(0));
        ProtosIndexedSnapshot associations =
                ProtosIndexedSnapshot.associations(new Object[0], 0);
        assertEquals(0, associations.length());
        assertThrows(IndexOutOfBoundsException.class, () -> associations.keyAt(0));
    }

    @Test
    void associationSnapshotReadsInterleavedKeysAndValues() {
        Object firstValue = new Object();
        Object secondValue = new Object();
        ProtosIndexedSnapshot snapshot =
                ProtosIndexedSnapshot.associations(
                        new Object[] {"a", firstValue, "b", secondValue}, 2);
        assertEquals(2, snapshot.length());
        assertEquals("a", snapshot.keyAt(0));
        assertSame(firstValue, snapshot.valueAt(0));
        assertEquals("b", snapshot.keyAt(1));
        assertSame(secondValue, snapshot.valueAt(1));
        assertThrows(IllegalStateException.class, () -> snapshot.at(0));
    }

    @Test
    void associationSnapshotRejectsInvalidLengths() {
        Object[] storage = new Object[] {"a", 1L, "b"};
        assertThrows(
                IndexOutOfBoundsException.class,
                () -> ProtosIndexedSnapshot.associations(storage, -1));
        assertThrows(
                IndexOutOfBoundsException.class,
                () -> ProtosIndexedSnapshot.associations(storage, 2));
    }

    @Test
    void publishedIndexedSnapshotsAreIndependentOfLaterArrayMutation() {
        Object first = new Object();
        Object replacement = new Object();
        ProtosArrayValue array =
                new ProtosArrayValue(ProtosObjectValue.rootObject(), List.of(first));
        List<Object> published = array.indexedSnapshot();
        array.indexedPut(0, replacement);
        assertSame(first, published.get(0));
        assertSame(replacement, array.indexedSnapshot().get(0));
    }

    @Test
    void primitiveTransferGenerationsShareOnlyProtectedPayloads() throws Exception {
        Object parent = ProtosObjectValue.rootObject();
        long nanBits = 0x7ff8000000000042L;
        ProtosArrayValue[] sources = {
            new ProtosArrayValue(parent, new long[] {1, 2}),
            new ProtosArrayValue(parent, new double[] {-0.0d, Double.longBitsToDouble(nanBits)}),
            new ProtosArrayValue(parent, new boolean[] {true, false})
        };
        String[] payloads = {"longElements", "doubleElements", "booleanElements"};
        for (int family = 0; family < sources.length; family++) {
            ProtosArrayValue source = sources[family];
            Object generation = indexedGeneration(source);
            ProtosArrayValue destination = ProtosArrayValue.transferShellForRuntime(parent, source);
            Object transferred = indexedGeneration(destination);
            assertNotSame(source, destination);
            assertNotSame(generation, transferred);
            assertSame(generationField(generation, payloads[family]),
                    generationField(transferred, payloads[family]));
            assertEquals(true, generationField(generation, "published"));
            assertEquals(true, generationField(transferred, "published"));
            assertEquals(null, generationField(transferred, "snapshotView"));
            assertEquals(null, generationField(transferred, "indexedView"));
            assertFalse(destination.requiresTransferPopulationForRuntime());
            List<Object> sourceSnapshot = source.indexedSnapshot();
            List<Object> destinationSnapshot = destination.indexedSnapshot();
            source.indexedGenerationSnapshot();
            destination.indexedGenerationSnapshot();
            assertNotSame(generationField(generation, "snapshotView"),
                    generationField(transferred, "snapshotView"));
            assertNotSame(generationField(generation, "indexedView"),
                    generationField(transferred, "indexedView"));
            ProtosArrayValue repeated = ProtosArrayValue.transferShellForRuntime(parent, source);
            assertNotSame(transferred, indexedGeneration(repeated));
            assertSame(generationField(generation, payloads[family]),
                    generationField(indexedGeneration(repeated), payloads[family]));
            if (family == 0) {
                source.indexedLongPutNormalized(0, 7L);
                destination.indexedLongPutNormalized(1, 8L);
                assertEquals(1L, destination.indexedLongAtNormalized(0));
                assertEquals(2L, source.indexedLongAtNormalized(1));
                assertTrue(destination.hasLongStorageForRuntime());
            } else if (family == 1) {
                assertEquals(nanBits, Double.doubleToRawLongBits(destination.indexedDoubleAtNormalized(1)));
                assertEquals(Double.doubleToRawLongBits(-0.0d),
                        Double.doubleToRawLongBits(destination.indexedDoubleAtNormalized(0)));
                source.indexedDoublePutNormalized(0, 7.0d);
                destination.indexedDoublePutNormalized(1, 8.0d);
                assertEquals(nanBits, Double.doubleToRawLongBits(source.indexedDoubleAtNormalized(1)));
                assertEquals(Double.doubleToRawLongBits(-0.0d),
                        Double.doubleToRawLongBits(destination.indexedDoubleAtNormalized(0)));
                assertTrue(destination.hasDoubleStorageForRuntime());
            } else {
                source.indexedBooleanPutNormalized(0, false);
                destination.indexedBooleanPutNormalized(1, true);
                assertTrue(destination.indexedBooleanAtNormalized(0));
                assertFalse(source.indexedBooleanAtNormalized(1));
                assertTrue(destination.hasBooleanStorageForRuntime());
            }
            assertNotSame(generation, indexedGeneration(source));
            assertNotSame(transferred, indexedGeneration(destination));
            assertNotSame(generationField(indexedGeneration(source), payloads[family]),
                    generationField(indexedGeneration(destination), payloads[family]));
            assertEquals(sourceSnapshot, destinationSnapshot);
            assertEquals(sourceSnapshot, repeated.indexedSnapshot());
            source.indexedPut(0, new Object());
            assertTrue(source.requiresTransferPopulationForRuntime());
            assertFalse(destination.requiresTransferPopulationForRuntime());
            assertFalse(repeated.requiresTransferPopulationForRuntime());
        }
    }

    @Test
    void referenceTransferShellOwnsPlaceholdersAndRequiresPopulation() throws Exception {
        Object parent = ProtosObjectValue.rootObject();
        Object element = new Object();
        ProtosArrayValue source = new ProtosArrayValue(parent, List.of(1L, element));
        source.freeze();
        ProtosArrayValue destination = ProtosArrayValue.transferShellForRuntime(parent, source);
        assertTrue(destination.requiresTransferPopulationForRuntime());
        assertNotSame(generationField(indexedGeneration(source), "elements"),
                generationField(indexedGeneration(destination), "elements"));
        assertSame(com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE, destination.indexedAt(0));
        assertSame(com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE, destination.indexedAt(1));
        destination.indexedPut(1, element);
        assertSame(element, source.indexedAt(1));
        ProtosArrayValue empty = new ProtosArrayValue(parent, List.of());
        assertTrue(ProtosArrayValue.transferShellForRuntime(parent, empty)
                .requiresTransferPopulationForRuntime());
    }

    private static Object generationField(Object generation, String name) throws Exception {
        Field field = generation.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(generation);
    }

    @Test
    void longElementSnapshotPreservesPrimitiveStorage() throws Exception {
        long[] storage = new long[] {7L, -3L};
        ProtosIndexedSnapshot snapshot = ProtosIndexedSnapshot.longElements(storage);
        assertEquals(2, snapshot.length());
        assertEquals(Long.valueOf(7L), snapshot.at(0));
        assertEquals(Long.valueOf(-3L), snapshot.at(1));
        assertThrows(IllegalStateException.class, () -> snapshot.keyAt(0));
        Field longs = ProtosIndexedSnapshot.class.getDeclaredField("longs");
        longs.setAccessible(true);
        assertSame(storage, longs.get(snapshot));
    }
}
