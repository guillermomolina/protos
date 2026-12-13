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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.transfer.ProtosSemanticTransferPayload;
import java.math.BigInteger;
import java.util.List;
import java.nio.file.Path;
import com.guillermomolina.protos.execution.ProtosTestExecutionSupport;
import com.guillermomolina.protos.execution.ProtosCoreBootstrap;
import org.junit.jupiter.api.Test;

/**
 * I091 / PLAT056 Candidate C gate F1 (internal mechanism only): a value minted by an ordinary
 * semantic-transfer family is an ordinary FROZEN Protos object with ordinary delegation and
 * family-private state, keeps reference identity, and is never recognized as a numeric family.
 * Numeric value identity and hash coherence belong to the real numeric families and are covered
 * by their own tests. The fixture family is test-only.
 */
final class ProtosI091RichNumericFeasibilityTest {
    private static final RatioFixtureFamily RATIO =
            new RatioFixtureFamily("std:i091-fixture/Ratio");
    private static final RatioFixtureFamily OTHER =
            new RatioFixtureFamily("std:i091-fixture/OtherRatio");

    @Test
    void ordinaryDelegationAndImmutability() {
        ProtosObjectValue prototype = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosStringValue marker = new ProtosStringValue("ratio method");
        prototype.createLocalSlot("describe", marker);

        ProtosObjectValue half = RATIO.mint(prototype, BigInteger.ONE, BigInteger.TWO);

        assertSame(prototype, half.parent().orElseThrow());
        assertSame(marker,
                ProtosValueLookup.lookup(half, "describe", null).orElseThrow().value());
        assertTrue(half.isFrozen());
        assertThrows(RuntimeException.class,
                () -> half.createLocalSlot("mutated", ProtosNullValue.INSTANCE));
    }

    @Test
    void ordinaryTransferValuesKeepReferenceIdentity() {
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        ProtosObjectValue a = RATIO.mint(root, BigInteger.ONE, BigInteger.TWO);
        ProtosObjectValue b = RATIO.mint(root, BigInteger.ONE, BigInteger.TWO);

        assertTrue(ProtosIdentity.identical(a, a));
        assertFalse(ProtosIdentity.identical(a, b));
        assertFalse(ProtosIdentity.identical(b, a));
        assertEquals(ProtosIdentity.identityHash(a), ProtosIdentity.identityHash(a));
        assertEquals(Integer.toUnsignedLong(System.identityHashCode(a)),
                ProtosIdentity.identityHash(a));
    }

    @Test
    void bytecodeIdentityPreservesReferenceIdentityAtMixedSites() throws Exception {
        ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        ProtosActivation module = prelude.newModuleActivation();
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        module.context().createLocalSlot("plain", new ProtosObjectValue(root));
        module.context().createLocalSlot("other", new ProtosObjectValue(root));
        module.context().createLocalSlot("first", RATIO.mint(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot("twin", RATIO.mint(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot("third", RATIO.mint(root, BigInteger.ONE, BigInteger.valueOf(3)));
        module.context().createLocalSlot("foreign", OTHER.mint(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot("open", RATIO.mintOpen(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot("lookalike", new ProtosObjectValue(root).freeze());

        ProtosArrayValue results = assertInstanceOf(ProtosArrayValue.class,
                ProtosTestExecutionSupport.evaluate("rich-identity-selection.protos", """
                        same: (a, b) => { a === b }
                        different: (a, b) => { a !== b }
                        [same(plain, other), same(first, twin), same(first, third),
                         same(first, foreign), same(plain, plain), different(first, twin),
                         different(first, third), same(first, open), same(open, open),
                         same(first, lookalike)]
                        """, module));
        List<Boolean> expected = List.of(false, false, false, false, true,
                true, true, false, true, false);
        assertEquals(expected.size(), results.indexedSize());
        for (int index = 0; index < expected.size(); index++) {
            assertSame(expected.get(index), results.indexedAtNormalized(index), "identity case " + index);
        }
    }

    @Test
    void transferValuesRemainDistinctIdentityMapKeys()
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        ProtosActivation module = prelude.newModuleActivation();
        ProtosObjectValue root = ProtosObjectValue.rootObject();

        module.context().createLocalSlot(
                "first", RATIO.mint(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot(
                "twin", RATIO.mint(root, BigInteger.TWO, BigInteger.valueOf(4)));
        module.context().createLocalSlot(
                "third", RATIO.mint(root, BigInteger.ONE, BigInteger.valueOf(3)));
        module.context().createLocalSlot(
                "foreign", OTHER.mint(root, BigInteger.ONE, BigInteger.TWO));
        module.context().createLocalSlot(
                "plain", new ProtosObjectValue(root));
        module.context().createLocalSlot(
                "open", RATIO.mintOpen(root, BigInteger.ONE, BigInteger.TWO));

        ProtosArrayValue results = assertInstanceOf(
                ProtosArrayValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "rich-identity-map-selection.protos", """
                        map: IdentityMap()
                        put: (key, value) => { map[key] = value }
                        find: (key) => { map.atIfAbsent(key, () => 99) }

                        put(plain, 1)
                        put(first, 2)
                        put(twin, 3)
                        put(third, 4)
                        put(foreign, 5)
                        put(open, 6)

                        [first === twin,
                         first === foreign,
                         find(first),
                         find(twin),
                         find(third),
                         find(foreign),
                         find(plain),
                         find(open),
                         find({}),
                         map.size()]
                        """, module));

        List<Object> expected = List.of(
                false, false,
                2L, 3L, 4L, 5L, 1L, 6L, 99L, 6L);

        assertEquals(expected.size(), results.indexedSize());

        for (int index = 0; index < expected.size(); index++) {
            assertEquals(
                    expected.get(index),
                    results.indexedAtNormalized(index),
                    "mixed identity-map case " + index);
        }
    }

    @Test
    void identitySpecializationObservesLiveFreezeAndMixedRepresentations()
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));

        ProtosActivation module = prelude.newModuleActivation();
        ProtosObjectValue root = ProtosObjectValue.rootObject();

        module.context().createLocalSlot(
                "first", RATIO.mint(root, BigInteger.ONE, BigInteger.TWO));

        module.context().createLocalSlot(
                "open", RATIO.mintOpen(root, BigInteger.ONE, BigInteger.TWO));

        module.context().createLocalSlot(
                "openTwin", RATIO.mintOpen(root, BigInteger.ONE, BigInteger.TWO));

        ProtosArrayValue results = assertInstanceOf(
                ProtosArrayValue.class,
                ProtosTestExecutionSupport.evaluate(
                        "rich-identity-live-admission.protos", """
                        same: (a, b) => { a === b }
                        different: (a, b) => { a !== b }

                        beforeFreeze: same(first, open)
                        beforeOpenPair: same(open, openTwin)
                        beforeSelf: same(open, open)

                        open.freeze()

                        afterOne: same(first, open)
                        afterOnePair: same(open, openTwin)

                        openTwin.freeze()

                        [beforeFreeze, beforeOpenPair, beforeSelf,
                         afterOne, afterOnePair,
                         same(open, openTwin),
                         different(open, openTwin),
                         same(first, 1),
                         same(1, first),
                         same(first, null),
                         same("text", "text"),
                         same("text", first)]
                        """, module));

        List<Boolean> expected = List.of(
                false, false, true,
                false, false,
                false, true,
                false, false, false,
                true, false);

        assertEquals(expected.size(), results.indexedSize());

        for (int index = 0; index < expected.size(); index++) {
            assertSame(
                    expected.get(index),
                    results.indexedAtNormalized(index),
                    "live identity case " + index);
        }
    }

    @Test
    void reflectionSeesOnlyOrdinarySlotsAndNeverTheExactBacking() {
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        ProtosObjectValue half = RATIO.mint(root, BigInteger.ONE, BigInteger.TWO);

        assertTrue(half.localSlotsSnapshot().isEmpty());
        assertFalse(half.hasLocalSlot("numerator"));
        assertSame(root, half.parent().orElseThrow());
    }

    @Test
    void transferValuesAreNeverRecognizedAsNumbers() {
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        ProtosObjectValue minted = RATIO.mint(root, BigInteger.ONE, BigInteger.TWO);
        ProtosObjectValue open = RATIO.mintOpen(root, BigInteger.ONE, BigInteger.TWO);

        ProtosObjectValue lookalike = new ProtosObjectValue(root);
        lookalike.freeze();
        assertFalse(ProtosIdentity.identical(minted, lookalike));
        assertFalse(ProtosIdentity.identical(minted, open));

        // A minted value is never a current numeric family and never a primitive carrier.
        for (ProtosObjectValue value : new ProtosObjectValue[] {minted, open}) {
            assertFalse(ProtosNumericValueSupport.isCurrentNumber(value));
            assertFalse(ProtosNumericValueSupport.isFraction(value));
            assertFalse(ProtosComplexNumericSupport.isComplex(value));
            assertFalse(ProtosNumericValueSupport.sameCurrentFamilyIdentity(value, value));
            assertSame(value, ProtosNumericValueSupport.guestValue(value));
        }
    }

    /** Test-only semantic-transfer family; state is an immutable reduced pair. */
    private static final class RatioFixtureFamily extends ProtosSemanticTransferFamily {
        RatioFixtureFamily(String ownerModule) {
            super(ProtosModuleKey.source(ownerModule));
        }

        ProtosSemanticTransferValue mint(Object parent, BigInteger numerator, BigInteger denominator) {
            ProtosSemanticTransferValue value = mintOpen(parent, numerator, denominator);
            value.freeze();
            return value;
        }

        ProtosSemanticTransferValue mintOpen(
                Object parent, BigInteger numerator, BigInteger denominator) {
            BigInteger gcd = numerator.gcd(denominator);
            return newValue(parent, new BigInteger[] {numerator.divide(gcd), denominator.divide(gcd)});
        }

        @Override
        protected ProtosSemanticTransferPayload extract(ProtosSemanticTransferValue value) {
            BigInteger[] ratio = (BigInteger[]) familyState(value);
            return ProtosSemanticTransferPayload.of(ratio[0], ratio[1]);
        }

        @Override
        protected boolean acceptsPayload(ProtosSemanticTransferPayload payload) {
            return payload.size() == 2
                    && payload.get(0) instanceof BigInteger
                    && payload.get(1) instanceof BigInteger denominator
                    && denominator.signum() > 0;
        }

        @Override
        protected ProtosSemanticTransferValue materialize(
                ProtosSemanticTransferPayload payload,
                ProtosSemanticTransferDestination destination) {
            return mint(ProtosObjectValue.rootObject(),
                    (BigInteger) payload.get(0), (BigInteger) payload.get(1));
        }
    }
}
