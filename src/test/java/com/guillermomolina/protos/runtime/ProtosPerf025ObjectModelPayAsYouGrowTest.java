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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.object.DynamicObject;
import java.lang.reflect.Field;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * PERF025 structural evidence for the ordinary object-model pay-as-you-grow
 * representation. These assertions verify physical representation invariants;
 * they do not measure performance.
 */
final class ProtosPerf025ObjectModelPayAsYouGrowTest {
    @Test
    void emptyOrdinaryObjectsShareStorageFreeAuthorityUntilFirstBinding()
            throws Exception {
        ProtosObjectValue first =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue second =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        Object firstEmpty = lexicalAuthority(first);
        Object secondEmpty = lexicalAuthority(second);

        assertSame(firstEmpty, secondEmpty);
        assertFalse(first.hasLocalBindingsForRuntime());
        assertFalse(second.hasLocalBindingsForRuntime());
        assertTrue(first.localSlotsSnapshot().isEmpty());

        Object value = new Object();
        first.createLocalSlot("value", value);

        Object promoted = lexicalAuthority(first);
        ProtosMapBackedLexicalBindingAuthority mapAuthority =
                assertInstanceOf(
                        ProtosMapBackedLexicalBindingAuthority.class,
                        promoted);
        assertNotSame(firstEmpty, promoted);
        assertSame(secondEmpty, lexicalAuthority(second));
        assertTrue(first.hasLocalBindingsForRuntime());
        assertFalse(second.hasLocalBindingsForRuntime());
        assertSame(value, first.readLocalSlot("value").orElseThrow());
        assertSame(first, mapAuthority.storage());
        assertEquals(1, first.getShape().getPropertyCount());
        assertNotNull(first.getShape().getProperty("value"));

        assertSame(value, first.removeLocalSlot("value"));
        assertFalse(first.hasLocalBindingsForRuntime());
        assertSame(first, mapAuthority.storage());
        assertEquals(0, first.getShape().getPropertyCount(),
                "removing the final binding leaves no physical properties");
    }

    /*
     * Slot creation and freezing through caller-supplied DynamicObject nodes
     * establish the same single object authority, the same physical
     * properties and the same observable state as the general operations.
     */
    @Test
    void cachedSlotCreationAndFreezeKeepTheSingleObjectAuthority()
            throws Exception {
        ProtosObjectValue cached =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue general =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        assertTrue(cached.isOpen());
        Object sharedEmpty = lexicalAuthority(cached);
        assertSame(sharedEmpty, lexicalAuthority(general));
        assertTrue(cached.usesObjectStorageForRuntime());

        DynamicObject.GetNode getNode = DynamicObject.GetNode.getUncached();
        DynamicObject.PutNode putNode = DynamicObject.PutNode.getUncached();
        DynamicObject.SetShapeFlagsNode flagsNode =
                DynamicObject.SetShapeFlagsNode.getUncached();
        Object first = new Object();
        Object second = new Object();

        cached.createLocalSlot("first", first, getNode, putNode);
        ProtosMapBackedLexicalBindingAuthority authority =
                assertInstanceOf(
                        ProtosMapBackedLexicalBindingAuthority.class,
                        lexicalAuthority(cached));
        assertNotSame(sharedEmpty, authority);
        assertSame(cached, authority.storage());

        cached.createLocalSlot("second", second, getNode, putNode);
        assertSame(authority, lexicalAuthority(cached),
                "later creations reuse the installed authority");
        assertSame(cached, authority.storage());
        assertTrue(cached.usesObjectStorageForRuntime());
        assertEquals(2, cached.getShape().getPropertyCount());
        assertNotNull(cached.getShape().getProperty("first"));
        assertNotNull(cached.getShape().getProperty("second"));

        assertSame(first, cached.readLocalSlot("first").orElseThrow());
        assertSame(second, cached.readLocalSlot("second").orElseThrow());
        assertTrue(cached.hasLocalSlot("first"));
        assertEquals(List.of("first", "second"),
                List.copyOf(cached.localSlotsSnapshot().keySet()));
        assertSame(first, cached.localSlotsSnapshot().get("first"));
        assertSame(second, cached.localSlotsSnapshot().get("second"));

        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> cached.createLocalSlot("first", new Object(), getNode, putNode));
        assertEquals("local slot already exists: first", duplicate.getMessage());
        assertSame(first, cached.readLocalSlot("first").orElseThrow());
        assertEquals(2, cached.getShape().getPropertyCount());

        assertSame(cached, cached.freeze(flagsNode));
        assertTrue(cached.isFrozen());
        assertFalse(cached.isClosed());
        assertEquals(ProtosObjectValue.MutationState.FROZEN, cached.mutationState());

        IllegalStateException frozenCreate = assertThrows(
                IllegalStateException.class,
                () -> cached.createLocalSlot("third", new Object(), getNode, putNode));
        assertEquals("object is frozen", frozenCreate.getMessage());
        IllegalStateException frozenGeneralCreate = assertThrows(
                IllegalStateException.class,
                () -> cached.createLocalSlot("third", new Object()));
        assertEquals("object is frozen", frozenGeneralCreate.getMessage());
        IllegalStateException frozenAssign = assertThrows(
                IllegalStateException.class,
                () -> cached.assignLocalSlot("first", new Object()));
        assertEquals("object is frozen", frozenAssign.getMessage());
        assertSame(first, cached.readLocalSlot("first").orElseThrow());
        assertSame(authority, lexicalAuthority(cached));
        assertEquals(2, cached.getShape().getPropertyCount());

        general.createLocalSlot("first", first);
        general.createLocalSlot("second", second);
        general.freeze();
        assertEquals(general.localSlotsSnapshot(), cached.localSlotsSnapshot());
        assertEquals(general.mutationState(), cached.mutationState());
        assertSame(general.getShape(), cached.getShape(),
                "both paths reach the same Shape transition");
        assertSame(general, ((ProtosMapBackedLexicalBindingAuthority)
                lexicalAuthority(general)).storage());
    }

    @Test
    void storageShapeCertifiesTheInstalledAuthority() {
        ProtosObjectValue owner =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosExecutionContextValue context =
                new ProtosExecutionContextValue(ProtosObjectValue.rootObject());

        assertTrue(owner.usesObjectStorageForRuntime());
        assertFalse(context.usesObjectStorageForRuntime());
        assertNotSame(owner.getShape(), context.getShape());

        Object value = new Object();
        owner.createLocalSlot("value", value);
        assertTrue(owner.usesObjectStorageForRuntime());

        ProtosValueLookup.StructuralSelection selection =
                ProtosValueLookup.selectStructural(owner, "value");
        assertNotNull(selection);

        ProtosValueLookup.StructuralSelection shared =
                selection.withoutOwners();

        assertSame(owner, shared.liveHomeOrNull(owner));
        assertSame(value, shared.readFrom(owner));
        assertTrue(selection.isValid());

        var previousShape = owner.getShape();
        ProtosLexicalBindingAuthority independent =
                ProtosLexicalBindingAuthority.newMapBackedForRuntime();

        owner.replaceLexicalBindingAuthorityPreservingBindings(independent);

        assertFalse(owner.usesObjectStorageForRuntime());
        assertNotSame(previousShape, owner.getShape());
        assertFalse(selection.isValid());
        assertNull(shared.liveHomeOrNull(owner));
        assertNull(ProtosValueLookup.selectStructural(owner, "value"));
        assertSame(value, owner.readLocalSlot("value").orElseThrow());

        owner.close();
        assertTrue(owner.isClosed());
        assertFalse(owner.usesObjectStorageForRuntime());

        owner.freeze();
        assertTrue(owner.isFrozen());
        assertFalse(owner.usesObjectStorageForRuntime());
        assertSame(value, owner.readLocalSlot("value").orElseThrow());
    }

    @Test
    void independentAuthorityHandoffPreservesStorageClassification() {
        ProtosExecutionContextValue context =
                new ProtosExecutionContextValue(ProtosObjectValue.rootObject());

        Object value = new Object();
        context.createLocalSlot("value", value);

        var previousShape = context.getShape();
        ProtosLexicalBindingAuthority replacement =
                ProtosLexicalBindingAuthority.newMapBackedForRuntime();

        context.installFrameLexicalBindingAuthority(replacement);

        assertSame(replacement, context.lexicalBindingAuthorityForRuntime());
        assertFalse(context.usesObjectStorageForRuntime());
        assertSame(previousShape, context.getShape());
        assertSame(value, context.readLocalSlot("value").orElseThrow());
        assertNull(ProtosValueLookup.selectStructural(context, "value"));
    }

    @Test
    void cachedSlotCreationRejectsAnIndependentAuthority() {
        ProtosMapBackedLexicalBindingAuthority authority =
                new ProtosMapBackedLexicalBindingAuthority();
        ProtosExecutionContextValue context =
                new ProtosExecutionContextValue(
                        ProtosObjectValue.rootObject(),
                        authority);

        assertThrows(IllegalStateException.class,
                () -> context.createLocalSlot("x", new Object(),
                        DynamicObject.GetNode.getUncached(),
                        DynamicObject.PutNode.getUncached()));
        assertFalse(context.hasLocalSlot("x"));
        assertEquals(0, authority.storage().getShape().getPropertyCount());
        assertSame(authority, context.lexicalBindingAuthorityForRuntime());

        int contextProperties = context.getShape().getPropertyCount();
        IllegalStateException canonical = assertThrows(
                IllegalStateException.class,
                () -> context.createLocalSlotCanonical("start", new Object(),
                        DynamicObject.GetNode.getUncached(),
                        DynamicObject.PutNode.getUncached()));
        assertEquals("cached slot creation requires the object authority",
                canonical.getMessage());
        assertFalse(context.hasLocalSlot("start"));
        assertNull(context.getShape().getProperty("start"));
        assertEquals(contextProperties, context.getShape().getPropertyCount());
        assertEquals(0, authority.storage().getShape().getPropertyCount());
        assertSame(authority, context.lexicalBindingAuthorityForRuntime());

        assertMutationStateTakesPrecedence(true, "object is frozen");
        assertMutationStateTakesPrecedence(false, "object is closed");
    }

    private static void assertMutationStateTakesPrecedence(
            boolean frozen, String message) {
        ProtosMapBackedLexicalBindingAuthority authority =
                new ProtosMapBackedLexicalBindingAuthority();
        ProtosExecutionContextValue context =
                new ProtosExecutionContextValue(
                        ProtosObjectValue.rootObject(),
                        authority);
        if (frozen) {
            context.freeze();
        } else {
            context.close();
        }
        int contextProperties = context.getShape().getPropertyCount();

        IllegalStateException cached = assertThrows(
                IllegalStateException.class,
                () -> context.createLocalSlot("x", new Object(),
                        DynamicObject.GetNode.getUncached(),
                        DynamicObject.PutNode.getUncached()));
        assertEquals(message, cached.getMessage());
        IllegalStateException canonical = assertThrows(
                IllegalStateException.class,
                () -> context.createLocalSlotCanonical("x", new Object(),
                        DynamicObject.GetNode.getUncached(),
                        DynamicObject.PutNode.getUncached()));
        assertEquals(message, canonical.getMessage());
        IllegalStateException general = assertThrows(
                IllegalStateException.class,
                () -> context.createLocalSlot("x", new Object()));
        assertEquals(general.getMessage(), cached.getMessage());

        assertFalse(context.hasLocalSlot("x"));
        assertTrue(context.localSlotsSnapshot().isEmpty());
        assertEquals(0, authority.storage().getShape().getPropertyCount());
        assertEquals(contextProperties, context.getShape().getPropertyCount());
        assertNull(context.getShape().getProperty("x"));
        assertSame(authority, context.lexicalBindingAuthorityForRuntime());
    }

    @Test
    void cachedSlotCreationCanonicalizesEquivalentNames() throws Exception {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        DynamicObject.GetNode getNode = DynamicObject.GetNode.getUncached();
        DynamicObject.PutNode putNode = DynamicObject.PutNode.getUncached();
        String created = new String(new char[] {'s', 'l', 'o', 't'});
        String queried = new String(new char[] {'s', 'l', 'o', 't'});
        assertNotSame(created, queried);
        assertNotSame("slot", created);
        Object value = new Object();

        object.createLocalSlot(created, value, getNode, putNode);

        assertTrue(object.hasLocalSlot(queried));
        assertSame(value, object.readLocalSlot(queried).orElseThrow());
        assertSame(value, object.readLocalSlot(created).orElseThrow());
        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> object.createLocalSlot(queried, new Object(), getNode, putNode));
        assertEquals("local slot already exists: slot", duplicate.getMessage());
        assertSame(value, object.readLocalSlot(queried).orElseThrow());
        assertEquals(1, object.getShape().getPropertyCount());
        assertEquals(java.util.Set.of("slot"), object.localSlotsSnapshot().keySet());
        ProtosMapBackedLexicalBindingAuthority authority =
                assertInstanceOf(
                        ProtosMapBackedLexicalBindingAuthority.class,
                        lexicalAuthority(object));
        assertSame(object, authority.storage());
        object.createLocalSlot("other", new Object(), getNode, putNode);
        assertSame(authority, lexicalAuthority(object));
        assertSame(object, authority.storage());
    }

    @Test
    void canonicalSlotCreationKeepsTheSingleObjectAuthority() throws Exception {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue other =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        assertTrue(object.isOpen());
        Object sharedEmpty = lexicalAuthority(object);
        assertSame(sharedEmpty, lexicalAuthority(other));
        DynamicObject.GetNode getNode = DynamicObject.GetNode.getUncached();
        DynamicObject.PutNode putNode = DynamicObject.PutNode.getUncached();
        Object start = new Object();
        Object stop = new Object();

        object.createLocalSlotCanonical("start", start, getNode, putNode);
        ProtosMapBackedLexicalBindingAuthority authority =
                assertInstanceOf(
                        ProtosMapBackedLexicalBindingAuthority.class,
                        lexicalAuthority(object));
        assertNotSame(sharedEmpty, authority);
        assertSame(object, authority.storage());

        object.createLocalSlotCanonical("stop", stop, getNode, putNode);
        assertSame(authority, lexicalAuthority(object));
        assertSame(object, authority.storage());
        assertEquals(2, object.getShape().getPropertyCount());
        assertNotNull(object.getShape().getProperty("start"));
        assertNotNull(object.getShape().getProperty("stop"));
        assertSame(start, object.readLocalSlot("start").orElseThrow());
        assertSame(stop, object.readLocalSlot("stop").orElseThrow());
        assertEquals(List.of("start", "stop"),
                List.copyOf(object.localSlotsSnapshot().keySet()));

        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> object.createLocalSlotCanonical(
                        "start", new Object(), getNode, putNode));
        assertEquals("local slot already exists: start", duplicate.getMessage());
        assertSame(start, object.readLocalSlot("start").orElseThrow());
        assertEquals(2, object.getShape().getPropertyCount());

        assertSame(object, object.freeze(DynamicObject.SetShapeFlagsNode.getUncached()));
        assertTrue(object.isFrozen());
        IllegalStateException frozenCreate = assertThrows(
                IllegalStateException.class,
                () -> object.createLocalSlotCanonical(
                        "step", new Object(), getNode, putNode));
        assertEquals("object is frozen", frozenCreate.getMessage());
        IllegalStateException frozenAssign = assertThrows(
                IllegalStateException.class,
                () -> object.assignLocalSlot("start", new Object()));
        assertEquals("object is frozen", frozenAssign.getMessage());
        assertSame(start, object.readLocalSlot("start").orElseThrow());
        assertNull(object.getShape().getProperty("step"));
        assertEquals(2, object.getShape().getPropertyCount());
        assertSame(authority, lexicalAuthority(object));
    }

    @Test
    void canonicalAndGeneralCachedCreationShareOneKeySpace() throws Exception {
        DynamicObject.GetNode getNode = DynamicObject.GetNode.getUncached();
        DynamicObject.PutNode putNode = DynamicObject.PutNode.getUncached();

        ProtosObjectValue canonicalFirst =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        Object original = new Object();
        canonicalFirst.createLocalSlotCanonical("start", original, getNode, putNode);
        String equivalent = new String(new char[] {'s', 't', 'a', 'r', 't'});
        assertNotSame("start", equivalent);
        assertTrue(canonicalFirst.hasLocalSlot(equivalent));
        assertSame(original, canonicalFirst.readLocalSlot(equivalent).orElseThrow());
        Object shapeBefore = canonicalFirst.getShape();
        IllegalStateException generalDuplicate = assertThrows(
                IllegalStateException.class,
                () -> canonicalFirst.createLocalSlot(
                        equivalent, new Object(), getNode, putNode));
        assertEquals("local slot already exists: start", generalDuplicate.getMessage());
        assertSame(shapeBefore, canonicalFirst.getShape());
        assertSame(original, canonicalFirst.readLocalSlot("start").orElseThrow());
        assertEquals(1, canonicalFirst.getShape().getPropertyCount());

        ProtosObjectValue generalFirst =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        String dynamic = new String(new char[] {'s', 't', 'a', 'r', 't'});
        assertNotSame("start", dynamic);
        Object value = new Object();
        generalFirst.createLocalSlot(dynamic, value, getNode, putNode);
        ProtosMapBackedLexicalBindingAuthority authority =
                assertInstanceOf(
                        ProtosMapBackedLexicalBindingAuthority.class,
                        lexicalAuthority(generalFirst));
        IllegalStateException canonicalDuplicate = assertThrows(
                IllegalStateException.class,
                () -> generalFirst.createLocalSlotCanonical(
                        "start", new Object(), getNode, putNode));
        assertEquals(generalDuplicate.getMessage(), canonicalDuplicate.getMessage());
        assertSame(value, generalFirst.readLocalSlot("start").orElseThrow());
        assertEquals(1, generalFirst.getShape().getPropertyCount());
        assertEquals(java.util.Set.of("start"), generalFirst.localSlotsSnapshot().keySet());
        assertSame(authority, lexicalAuthority(generalFirst));
        assertSame(generalFirst, authority.storage());
    }

    /*
     * Structural selection reads object storage without promoting lexical
     * bindings or allocating a second authority.
     */
    @Test
    void structuralReadsKeepLexicalBindingsUncelled() throws Exception {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        Object unread = new Object();
        Object selected = new Object();
        object.createLocalSlot("unread", unread);
        object.createLocalSlot("selected", selected);

        var authority = assertInstanceOf(
                ProtosMapBackedLexicalBindingAuthority.class,
                lexicalAuthority(object));
        assertSame(object, authority.storage());

        var initialShape = object.getShape();
        assertNotNull(initialShape.getProperty("unread"));
        assertNotNull(initialShape.getProperty("selected"));

        var physicalRead =
                com.oracle.truffle.api.object.DynamicObject.GetNode.getUncached();
        assertSame(unread, physicalRead.execute(object, "unread", null));
        assertSame(selected, physicalRead.execute(object, "selected", null));
        assertSame(unread, object.readLocalSlot("unread").orElseThrow());
        assertSame(selected, object.readLocalSlot("selected").orElseThrow());

        var selectedSlot = ProtosValueLookup.selectStructural(object, "selected");
        assertNotNull(selectedSlot);
        assertTrue(selectedSlot.isValid());
        assertSame(selected, selectedSlot.read());
        assertSame(authority, lexicalAuthority(object));
        assertSame(object, authority.storage());
        assertSame(initialShape, object.getShape(),
                "structural reads must not transition the Shape");
        assertSame(unread, physicalRead.execute(object, "unread", null));
        assertSame(selected, physicalRead.execute(object, "selected", null));
        assertEquals(
                List.of("unread", "selected"),
                java.util.Arrays.asList(
                        com.oracle.truffle.api.object.DynamicObject
                                .GetKeyArrayNode.getUncached().execute(object)));
        assertSame(selected, object.readLocalSlot("selected").orElseThrow());
        assertSame(selected, object.localSlotsSnapshot().get("selected"));
    }


    /**
     * I115-H10-A: the first insertion must establish a genuine
     * primitive long Shape location, before any GetAttribute PIC
     * is selected. Reads and snapshots remain guest-facing.
     */

    private static long checkedLongLocation(
            ProtosValueLookup.StructuralSelection selection,
            String phase) {
        assertTrue(selection.isValid(), phase);
        var property = selection.home().getShape().getProperty("primitiveLongStorage");
        assertNotNull(property, phase);
        long current = assertInstanceOf(Long.class, selection.read(), phase).longValue();
        try {
            long stored = selection.home().getShape().makePropertyGetter("primitiveLongStorage")
                    .getLong(selection.home());
            assertEquals(current, stored, phase);
            return stored;
        } catch (com.oracle.truffle.api.nodes.UnexpectedResultException failure) {
            throw new AssertionError("Expected typed long storage during " + phase
                    + ": " + property.getLocation().getClass().getName(), failure);
        }
    }

    @Test
    void i115LongStorageStartsPrimitiveAndSurvivesUpdates() throws Exception {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        // An independent property transition keeps another test's generalized
        // "value" location from determining this first-insertion assertion.
        object.createLocalSlot(
                "primitiveLongStorage", ProtosNumericValueSupport.integer(1L));

        var selected = ProtosValueLookup.selectStructural(object, "primitiveLongStorage");

        assertNotNull(selected);
        assertEquals(
                1L,
                checkedLongLocation(selected, "INITIAL"));
        assertEquals(
                1L,
                assertInstanceOf(
                        Long.class,
                        object.readLocalSlot("primitiveLongStorage").orElseThrow())
                        .longValue());

        long wide = 1L << 42;
        object.assignLocalSlot(
                "primitiveLongStorage", ProtosNumericValueSupport.integer(wide));

        assertEquals(
                wide,
                checkedLongLocation(selected, "WIDE_UPDATE"));
        assertEquals(
                wide,
                assertInstanceOf(
                        Long.class,
                        object.localSlotsSnapshot().get("primitiveLongStorage"))
                        .longValue());

        object.assignLocalSlot(
                "primitiveLongStorage", ProtosNumericValueSupport.integer(Long.MIN_VALUE));

        assertEquals(
                Long.MIN_VALUE,
                checkedLongLocation(selected, "MIN_VALUE"));

        object.createLocalSlot("other", 2L);
        assertFalse(selected.isValid());
        selected = ProtosValueLookup.selectStructural(object, "primitiveLongStorage");
        assertNotNull(selected);
        Object other = new Object();
        object.assignLocalSlot("primitiveLongStorage", other);
        assertSame(other, object.readLocalSlot("primitiveLongStorage").orElseThrow());

        assertSame(other, object.removeLocalSlot("primitiveLongStorage"));
        assertFalse(selected.isValid());

        object.createLocalSlot(
                "primitiveLongStorage", ProtosNumericValueSupport.integer(Long.MAX_VALUE));

        var recreated = ProtosValueLookup.selectStructural(object, "primitiveLongStorage");

        assertNotNull(recreated);
        /*
         * A previously generalized Shape may retain ObjectLocation
         * after removal and recreation. The typed GetAttribute path
         * must then fall back to Object without truncating the value.
         */
        Object recreatedRaw =
                recreated.read();

        assertEquals(
                Long.MAX_VALUE,
                assertInstanceOf(Long.class, recreatedRaw).longValue());

        assertEquals(
                Long.MAX_VALUE,
                assertInstanceOf(
                        Long.class,
                        object.readLocalSlot("primitiveLongStorage").orElseThrow())
                        .longValue());

        System.out.println(
                "I115_H10_RECREATED_FALLBACK=PASS LOCATION="
                + recreated.home().getShape()
                        .getProperty("primitiveLongStorage")
                        .getLocation().getClass().getName());
    }

    @Test
    void singleOrderedMapPreservesCreateAssignRemoveRecreateHistory() {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        Object first = new Object();
        Object replacement = new Object();
        Object second = new Object();
        Object recreated = new Object();

        object.createLocalSlot("first", first);
        object.createLocalSlot("second", second);
        object.assignLocalSlot("first", replacement);

        assertEquals(
                List.of("first", "second"),
                List.copyOf(object.localSlotsSnapshot().keySet()));
        assertSame(
                replacement,
                object.localSlotsSnapshot().get("first"));

        assertSame(replacement, object.removeLocalSlot("first"));
        object.createLocalSlot("first", recreated);

        assertEquals(
                List.of("second", "first"),
                List.copyOf(object.localSlotsSnapshot().keySet()));
        assertSame(
                recreated,
                object.localSlotsSnapshot().get("first"));
    }

    @Test
    void directExecutionContextConstructionCanAttachDefinitiveAuthority()
            throws Exception {
        ProtosMapBackedLexicalBindingAuthority authority =
                new ProtosMapBackedLexicalBindingAuthority();
        ProtosExecutionContextValue context =
                new ProtosExecutionContextValue(
                        ProtosObjectValue.rootObject(),
                        authority);

        assertSame(authority, context.lexicalBindingAuthorityForRuntime());
        assertNotSame(context, authority.storage());
        assertEquals(0, authority.storage().getShape().getPropertyCount());

        Object value = new Object();
        context.createLocalSlot("x", value);

        assertSame(authority, context.lexicalBindingAuthorityForRuntime());
        assertSame(value, context.readLocalSlot("x").orElseThrow());
        assertNotNull(authority.storage().getShape().getProperty("x"));
        assertNull(context.getShape().getProperty("x"),
                "context bindings must remain in their dedicated authority");
    }

    @Test
    void emptyClosureBindingKeepsFreshIdentityWithoutLocalSlotStorage()
            throws Exception {
        ProtosClosureValue stored =
                ProtosClosureValue.externalClosure(
                        (activation, supplied) -> ProtosNullValue.INSTANCE);
        ProtosObjectValue receiver =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        assertFalse(stored.hasLocalBindingsForRuntime());

        ProtosClosureValue first =
                stored.bindMethod(receiver, receiver);
        ProtosClosureValue second =
                stored.bindMethod(receiver, receiver);

        assertNotSame(stored, first);
        assertNotSame(first, second);
        assertSame(receiver, first.capturedReceiver());
        assertSame(receiver, second.capturedReceiver());
        assertSame(receiver, first.methodHome().orElseThrow());
        assertSame(receiver, second.methodHome().orElseThrow());
        assertFalse(first.hasLocalBindingsForRuntime());
        assertFalse(second.hasLocalBindingsForRuntime());
        assertSame(
                lexicalAuthority(first),
                lexicalAuthority(second),
                "empty bound Closures keep the shared storage-free authority");
    }

    /*
     * I115-A: local call presence is a derived bit of the map-backed
     * authority and must always agree with the authoritative hasLocalSlot.
     */
    @Test
    void localCallPresenceTracksCreateAssignRemoveRecreate() {
        ProtosClosureValue closure = nativeClosure();
        assertCallPresence(closure, false);

        closure.createLocalSlot("alpha", 1L);
        closure.createLocalSlot("beta", 2L);
        closure.createLocalSlot("gamma", 3L);
        assertCallPresence(closure, false);

        closure.createLocalSlot("call", 10L);
        assertCallPresence(closure, true);

        closure.assignLocalSlot("call", 11L);
        assertCallPresence(closure, true);
        closure.assignLocalSlot("call", nativeClosure());
        assertCallPresence(closure, true);
        closure.assignLocalSlot("call", 12L);
        assertCallPresence(closure, true);

        closure.removeLocalSlot("call");
        assertCallPresence(closure, false);
        assertTrue(closure.hasLocalSlot("alpha"));
        assertTrue(closure.hasLocalSlot("beta"));
        assertTrue(closure.hasLocalSlot("gamma"));

        closure.createLocalSlot("call", 13L);
        assertCallPresence(closure, true);

        closure.removeLocalSlot("alpha");
        closure.removeLocalSlot("gamma");
        assertCallPresence(closure, true);
        closure.removeLocalSlot("call");
        closure.removeLocalSlot("beta");
        assertCallPresence(closure, false);
    }

    @Test
    void localCallPresenceSurvivesStructuralSelectionAndReplacement() {
        ProtosObjectValue object =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        object.createLocalSlot("call", 1L);
        var selection = ProtosValueLookup.selectStructural(object, "call");
        assertNotNull(selection);
        assertTrue(selection.isValid());
        assertEquals(1L, selection.read());
        assertCallPresence(object, true);
        object.assignLocalSlot("call", 2L);
        assertTrue(selection.isValid());
        assertEquals(2L, selection.read());
        assertCallPresence(object, true);
        object.removeLocalSlot("call");
        assertFalse(selection.isValid());
        assertCallPresence(object, false);
        object.createLocalSlot("call", 3L);
        assertCallPresence(object, true);
    }

    @Test
    void localCallPresenceFollowsCompositionAndReservedNames() {
        ProtosObjectValue withCall =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        withCall.createLocalSlot("alpha", 1L);
        withCall.createLocalSlot("call", 2L);
        ProtosObjectValue withoutCall =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        withoutCall.createLocalSlot("beta", 3L);

        ProtosClosureValue composedWithout = nativeClosure();
        composedWithout.composeLocalSlotsFrom(withoutCall, List.of());
        assertCallPresence(composedWithout, false);

        ProtosClosureValue composedWith = nativeClosure();
        composedWith.composeLocalSlotsFrom(withCall, List.of());
        assertCallPresence(composedWith, true);

        ProtosClosureValue composedReserved = nativeClosure();
        composedReserved.composeLocalSlotsFrom(withCall, List.of("call"));
        assertCallPresence(composedReserved, false);
        assertTrue(composedReserved.hasLocalSlot("alpha"));

        ProtosObjectValue without = withCall.withoutLocalSlot("call");
        assertCallPresence(without, false);
        assertCallPresence(withCall, true);
    }

    @Test
    void bindMethodCopiesLocalCallPresenceWithoutSharingStorage()
            throws Exception {
        ProtosClosureValue stored = nativeClosure();
        stored.createLocalSlot("call", 1L);
        stored.createLocalSlot("alpha", 2L);
        ProtosObjectValue receiver =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        ProtosClosureValue bound = stored.bindMethod(receiver, receiver);
        assertNotSame(stored, bound);
        assertNotSame(lexicalAuthority(stored), lexicalAuthority(bound));
        assertCallPresence(bound, true);

        bound.removeLocalSlot("call");
        assertCallPresence(bound, false);
        assertCallPresence(stored, true);

        ProtosClosureValue withoutCall = nativeClosure();
        withoutCall.createLocalSlot("alpha", 3L);
        assertCallPresence(withoutCall.bindMethod(receiver, receiver), false);
    }

    /*
     * A Closure's own Shape describes exactly its own slots, so its property count is the
     * presence of local bindings that bindMethod copies.
     */
    @Test
    void closurePropertyCountMatchesOwnSlotPresenceThroughBinding() {
        ProtosObjectValue receiver =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        ProtosClosureValue fresh = nativeClosure();
        assertClosureSlotCount(fresh, 0);
        assertClosureSlotCount(fresh.bindMethod(receiver, receiver), 0);

        ProtosClosureValue removed = nativeClosure();
        removed.createLocalSlot("alpha", 1L);
        removed.createLocalSlot("call", 2L);
        assertClosureSlotCount(removed, 2);
        removed.removeLocalSlot("alpha");
        removed.removeLocalSlot("call");
        assertClosureSlotCount(removed, 0);
        assertClosureSlotCount(removed.bindMethod(receiver, receiver), 0);

        for (ProtosObjectValue.MutationState state : ProtosObjectValue.MutationState.values()) {
            ProtosClosureValue stored = nativeClosure();
            stored.createLocalSlot("alpha", 3L);
            stored.createLocalSlot("call", 4L);
            if (state == ProtosObjectValue.MutationState.CLOSED) {
                stored.close();
            } else if (state == ProtosObjectValue.MutationState.FROZEN) {
                stored.freeze();
            }
            assertEquals(state, stored.mutationState());
            assertClosureSlotCount(stored, 2);

            ProtosClosureValue bound = stored.bindMethod(receiver, receiver);
            assertNotSame(stored, bound);
            assertSame(receiver, bound.capturedReceiver());
            assertEquals(state, bound.mutationState(), state.name());
            assertClosureSlotCount(bound, 2);
            assertEquals(3L, bound.readLocalSlot("alpha").orElseThrow());
            assertEquals(4L, bound.readLocalSlot("call").orElseThrow());
            assertCallPresence(bound, true);

            if (state == ProtosObjectValue.MutationState.OPEN) {
                bound.assignLocalSlot("alpha", 5L);
                bound.removeLocalSlot("call");
                assertEquals(3L, stored.readLocalSlot("alpha").orElseThrow());
                assertCallPresence(stored, true);
                assertClosureSlotCount(stored, 2);
                assertClosureSlotCount(bound, 1);
            }
        }
    }

    private static void assertClosureSlotCount(ProtosClosureValue closure, int expected) {
        assertTrue(closure.usesObjectStorageForRuntime());
        assertEquals(expected, closure.getShape().getPropertyCount());
        assertEquals(expected != 0, closure.hasLocalBindingsForRuntime());
    }

    @Test
    void methodBindingFollowsLiveLocalSlotShapeTransitions()
            throws Exception {
        ProtosClosureValue stored = nativeClosure();
        ProtosObjectValue receiver =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        assertTrue(stored.usesObjectStorageForRuntime());
        assertEquals(0, stored.getShape().getPropertyCount());
        assertFalse(stored.hasLocalBindingsForRuntime());

        ProtosClosureValue initiallyEmpty =
                stored.bindMethod(receiver, receiver);

        assertFalse(initiallyEmpty.hasLocalBindingsForRuntime());
        assertTrue(initiallyEmpty.localSlotsSnapshot().isEmpty());

        stored.createLocalSlot("alpha", 11L);
        stored.createLocalSlot("call", 22L);

        assertEquals(2, stored.getShape().getPropertyCount());
        assertTrue(stored.hasLocalBindingsForRuntime());

        ProtosClosureValue populated =
                stored.bindMethod(receiver, receiver);

        assertEquals(stored.localSlotsSnapshot(),
                populated.localSlotsSnapshot());
        assertNotSame(lexicalAuthority(stored),
                lexicalAuthority(populated));

        stored.removeLocalSlot("call");

        ProtosClosureValue oneSlot =
                stored.bindMethod(receiver, receiver);

        assertTrue(oneSlot.hasLocalBindingsForRuntime());
        assertEquals(1, oneSlot.getShape().getPropertyCount());
        assertEquals(11L,
                oneSlot.readLocalSlot("alpha").orElseThrow());
        assertFalse(oneSlot.hasLocalSlot("call"));
        assertTrue(populated.hasLocalSlot("call"));

        stored.removeLocalSlot("alpha");

        assertEquals(0, stored.getShape().getPropertyCount());
        assertFalse(stored.hasLocalBindingsForRuntime());

        ProtosClosureValue emptied =
                stored.bindMethod(receiver, receiver);

        assertFalse(emptied.hasLocalBindingsForRuntime());
        assertTrue(emptied.localSlotsSnapshot().isEmpty());
        assertSame(lexicalAuthority(initiallyEmpty),
                lexicalAuthority(emptied));

        stored.createLocalSlot("alpha", 33L);
        stored.freeze();

        ProtosClosureValue frozen =
                stored.bindMethod(receiver, receiver);

        assertTrue(frozen.isFrozen());
        assertTrue(frozen.hasLocalBindingsForRuntime());
        assertEquals(stored.localSlotsSnapshot(),
                frozen.localSlotsSnapshot());
        assertSame(receiver, frozen.capturedReceiver());
        assertSame(receiver, frozen.methodHome().orElseThrow());
        assertEquals(11L,
                populated.readLocalSlot("alpha").orElseThrow());
    }

    @Test
    void authorityTransferCarriesLocalCallPresenceOfTransferredBindings() {
        ProtosMapBackedLexicalBindingAuthority source =
                new ProtosMapBackedLexicalBindingAuthority();
        source.putBinding("alpha", 1L);
        source.putBinding("call", 2L);
        ProtosMapBackedLexicalBindingAuthority target =
                new ProtosMapBackedLexicalBindingAuthority();
        assertFalse(target.containsBinding("call"));

        ProtosLexicalBindingAuthorityCalls.transferAll(source, target);
        assertTrue(target.containsBinding("call"));
        assertEquals(2L, target.readBinding("call").orElseThrow());
        assertEquals(1L, target.readBinding("alpha").orElseThrow());

        ProtosMapBackedLexicalBindingAuthority withoutCall =
                new ProtosMapBackedLexicalBindingAuthority();
        withoutCall.putBinding("alpha", 1L);
        ProtosMapBackedLexicalBindingAuthority otherTarget =
                new ProtosMapBackedLexicalBindingAuthority();
        ProtosLexicalBindingAuthorityCalls.transferAll(withoutCall, otherTarget);
        assertFalse(otherTarget.containsBinding("call"));
        assertEquals(1L, otherTarget.readBinding("alpha").orElseThrow());
    }

    private static ProtosClosureValue nativeClosure() {
        return ProtosClosureValue.externalClosure(
                (activation, supplied) -> ProtosNullValue.INSTANCE);
    }

    private static void assertCallPresence(
            ProtosObjectValue object, boolean expected) {
        assertEquals(expected, object.hasLocalCallSlotForRuntime());
        assertEquals(expected, object.hasLocalSlot("call"));
    }

    private static Object lexicalAuthority(ProtosObjectValue object)
            throws ReflectiveOperationException {
        Field field =
                ProtosObjectValue.class.getDeclaredField(
                        "lexicalBindingAuthority");
        field.setAccessible(true);
        return field.get(object);
    }

    private static Object privateField(Object target, String name)
            throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
