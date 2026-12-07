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

import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.object.Shape;
import java.util.Objects;

/**
 * The physical location of one NAME binding in a map-backed execution context,
 * resolved once when a read or write site specializes. A lexical read can
 * also use the location's storage Shape to prove a nearer name absent.
 *
 * <p>It is only an address: the execution context, the single storage of its
 * independent durable authority and the binding's interned key. No value is
 * copied here, so every legal assignment stays observable. A module's store
 * instance is fixed for the lifetime of the context, so its address stays valid
 * across removal and recreation of the binding: a removed binding reads
 * as absent ({@code null}), and the caller then takes its unspecialized NAME
 * access over the same storage. Other execution contexts can hand authority
 * to a frame; callers must validate {@link #hasCurrentStorage()} before using
 * a cached location for selection.
 */
public final class ProtosModuleBindingLocation {
    /* Private absence marker of a store read; never a stored value. */
    private static final Object ABSENT = new Object();

    private final ProtosObjectValue context;
    private final DynamicObject store;
    private final String key;

    private ProtosModuleBindingLocation(
            ProtosObjectValue context, DynamicObject store, String key) {
        this.context = Objects.requireNonNull(context, "context");
        this.store = Objects.requireNonNull(store, "store");
        this.key = Objects.requireNonNull(key, "key");
    }

    /**
     * The location of the PRESENT binding {@code name} of the execution
     * context {@code context}, or {@code null} when it is not a map-backed
     * execution context holding {@code name}. Specialization time only.
     */
    @TruffleBoundary
    public static ProtosModuleBindingLocation ofOrNull(ProtosObjectValue context, String name) {
        if (!(context instanceof ProtosExecutionContextValue executionContext)
                || !(executionContext.lexicalBindingAuthorityForRuntime()
                        instanceof ProtosMapBackedLexicalBindingAuthority mapBacked)) {
            return null;
        }
        return mapBacked.containsBinding(name)
                ? new ProtosModuleBindingLocation(context, mapBacked.storage(), name.intern())
                : null;
    }

    /**
     * An address in the existing map-backed store, even when the name is absent.
     * Specialization time only; frame-backed authorities are never admitted.
     * This address alone proves no absence: callers must establish both
     * continued storage installation and continued absence of the binding.
     */
    public static ProtosModuleBindingLocation storageLocationOrNull(ProtosObjectValue context, String name) {
        CompilerAsserts.neverPartOfCompilation();
        if (!(context instanceof ProtosExecutionContextValue executionContext)
                || !(executionContext.lexicalBindingAuthorityForRuntime()
                        instanceof ProtosMapBackedLexicalBindingAuthority mapBacked)) {
            return null;
        }
        return new ProtosModuleBindingLocation(context, mapBacked.storage(), name.intern());
    }

    /**
     * Proves absence on the physical binding store, never on the Context container.
     * Specialization time only; a non-null result must be guarded at execution.
     */
    public Shape storageShapeIfMissing() {
        CompilerAsserts.neverPartOfCompilation();
        Shape shape = store.getShape();
        return shape.hasProperty(key) ? null : shape;
    }

    /**
     * Speculates on the continued absence of this binding in the known
     * physical store. The caller must independently prove the installation
     * of the store and the validity of the supplied Shape.
     */
    @TruffleBoundary
    public Assumption storageMissingPropertyAssumption(Shape shape) {
        if (shape == null
                || !hasStorageShape(shape)
                || shape.hasProperty(key)) {
            return Assumption.NEVER_VALID;
        }
        Assumption stable = shape.getPropertyAssumption(key);
        return hasStorageShape(shape) ? stable : Assumption.NEVER_VALID;
    }

    /** Live Shape identity check on this address's physical store. */
    @NonIdempotent
    public boolean hasStorageShape(Shape shape) {
        return store.getShape() == shape;
    }

    /** Whether this location's physical store is still authoritative for its context. */
    @NonIdempotent
    public boolean hasCurrentStorage() {
        return context instanceof ProtosExecutionContextValue executionContext
                && executionContext.lexicalBindingAuthorityForRuntime()
                        instanceof ProtosMapBackedLexicalBindingAuthority mapBacked
                && mapBacked.storage() == store;
    }

    /**
     * Specialization-time proof that this independent physical store
     * remains installed as the Context's lexical authority.
     *
     * The proof says nothing about the presence or value of a binding.
     * Its Shape and the actual binding contents remain independently live.
     */
    @TruffleBoundary
    public Assumption storageInstallationAssumption() {
        if (!(store instanceof ProtosMapBackedLexicalBindingAuthority.Store independent)
                || !hasCurrentStorage()) {
            return Assumption.NEVER_VALID;
        }
        return independent.installationAssumption();
    }

    /**
     * PLAT084-C shared execution: the physical map-backed binding store of the actual current
     * {@code context}, or {@code null} when it is not a map-backed execution context. Nothing is
     * resolved or retained; a shared executable root reads it again on every invocation.
     */
    public static DynamicObject mapBackedStorageOrNull(ProtosObjectValue context) {
        return context instanceof ProtosExecutionContextValue executionContext
                        && executionContext.lexicalBindingAuthorityForRuntime()
                                instanceof ProtosMapBackedLexicalBindingAuthority mapBacked
                ? mapBacked.storage()
                : null;
    }

    /**
     * The current guest value of the binding {@code key} (an interned name) in the actual
     * {@code store}, or {@code null} when it is absent.
     */
    public static Object readStorageOrNull(
            DynamicObject store, String key, DynamicObject.GetNode getNode) {
        Object stored = getNode.execute(store, key, null);
        return stored instanceof Long integer
                ? ProtosNumericValueSupport.integer(integer.longValue())
                : stored;
    }

    /**
     * A fresh, invocation-local location of the PRESENT binding {@code key} (an interned name)
     * of the actual {@code context} and its current {@code store}, or {@code null} when absent.
     * Shared executable roots never cache the result.
     */
    public static ProtosModuleBindingLocation presentInStorageOrNull(
            ProtosObjectValue context,
            DynamicObject store,
            String key,
            DynamicObject.GetNode getNode) {
        return getNode.execute(store, key, ABSENT) != ABSENT
                ? new ProtosModuleBindingLocation(context, store, key)
                : null;
    }

    /** The current guest value of the binding, or {@code null} when it is absent. */
    public Object readOrNull(DynamicObject.GetNode getNode) {
        Object stored = getNode.execute(store, key, null);
        return stored instanceof Long integer
                ? ProtosNumericValueSupport.integer(integer.longValue())
                : stored;
    }

    /** Whether the binding is currently present at this location. */
    public boolean isPresent(DynamicObject.GetNode getNode) {
        return getNode.execute(store, key, ABSENT) != ABSENT;
    }

    /**
     * Assigns {@code value} to the binding at this fixed location through
     * the context's authoritative assignment, so the stored representation
     * (an internal {@code long} for a signed-64 Integer), the frozen-context
     * rule and the slot-presence rule are exactly those of every other
     * assignment of the binding. No other store or owner is consulted and the name is never
     * resolved again: when the binding was removed, or the context frozen,
     * after this location was selected (for example by the right-hand side
     * of the assignment), the assignment fails instead of being redirected or
     * creating a binding.
     *
     * @throws IllegalStateException when the context is frozen or the
     *     binding is absent, as {@link ProtosObjectValue#assignLocalSlot}
     */
    @TruffleBoundary
    public void assign(Object value) {
        context.assignLocalSlot(key, value);
    }
}
