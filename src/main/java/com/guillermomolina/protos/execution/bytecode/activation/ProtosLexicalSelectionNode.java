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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.execution.ProtosFrameLocalBindings.ResolvedLexicalWriteTarget;
import com.guillermomolina.protos.execution.ProtosBytecodeRootNode.LexicalFrameLayout;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosLexicalEnvironment;
import com.guillermomolina.protos.runtime.ProtosModuleBindingLocation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.object.Shape;
import java.util.Optional;

/**
 * The single runtime implementation of live lexical name
 * selection, for every bare read or assignment whose actual nearest binding
 * is not already proven by its physical binding identity (a {@code Dynamic}
 * name, a {@code Candidate} or removable binding found ABSENT, a site behind
 * a Context that may hold a nearer dynamic binding, an inline
 * object-construction body).
 *
 * <p>The semantic traversal (EXECUTION_AND_CONTROL.md §§6-7) is:
 * <ol>
 *   <li>the current genuine execution context's own bindings (its Context,
 *       or the frame-backed view of its frame while the Context is
 *       deferred);</li>
 *   <li>the captured lexical scopes, nearest to outermost, each with only its
 *       own bindings, read through the scope's live owner and never
 *       materializing a deferred Context;</li>
 *   <li>for a read only: ordinary member lookup and delegation of the current
 *       receiver, with the Prelude of the activation (exactly as every other
 *       receiver lookup);</li>
 *   <li>otherwise the standard {@code SlotNotFound}.</li>
 * </ol>
 * A PRESENT guest {@code null} is selected like any other value.
 *
 * <p>Read selection returns the selected value. Write-target selection
 * returns the exact writable destination ({@link ResolvedLexicalWriteTarget})
 * and never consults receiver delegation, only the receiver's own local slot;
 * the caller selects it before the right-hand side evaluates and assigns
 * through it without selecting again.
 *
 * <p>Selection is specialized:
 * {@link #readCachedCompactStableAbsentScope} derives the captured
 * environment from an admitted compact Closure identity.
 * {@link #readCachedStableAbsentScope} proves continued absence in a known
 * nearer store using installation, Shape validity and property assumptions.
 * {@link #readCachedAbsentScope} retains the missing-property Shape guard
 * when stable property speculation is unavailable.
 * Both use the same owner read in {@link #readCachedOwner}.
 * {@link #readCachedOwner} and {@link #selectWriteCachedOwner} cache the
 * captured lexical chain's identity and the exact owning scope node found when
 * they specialized (with its module {@link ProtosModuleBindingLocation} when
 * the owner is the module context). Each execution validates only live
 * membership: the current scope and every nearer scope still hold no storage
 * or no binding of the name (an exploded loop over the cached depth that
 * skips scopes without storage), and the owner still holds it. The selected
 * write destination is cached too, so the fast path allocates nothing.
 * {@link #readCachedReceiver} caches lexical exhaustion while validating live
 * absence in every captured scope, leaving only the receiver lookup. The generic
 * specializations implement the same order for genuinely dynamic situations
 * (megamorphic chains, a current scope with storage, a cache miss); only
 * their name traversal runs behind a Truffle boundary.
 * An unpublished compact read skips current-local selection only when the
 * executing frame's physical layout excludes the name and the invoked Closure
 * has its own Prelude. Generic selection then reads the live captured chain
 * and actual invocation receiver without publishing the invocation or
 * materializing deferred Contexts. Missing proofs or a compact miss request
 * exact-activation resolution; later publication restores current-local
 * authority before captured and receiver lookup.
 */
@GenerateUncached
@GenerateInline(false)
abstract class ProtosLexicalSelectionNode extends Node {

    /**
     * Selects from an exact activation or the running root's admitted B5 arguments.
     * A Java null result requests the existing full activation-based resolution;
     * guest null is a non-null value. Without the executing root's physical
     * layout, a compact state always requests full resolution. Returns the value
     * for a read, the {@link ResolvedLexicalWriteTarget} for {@code write}.
     */
    final Object execute(Object activation, String name, boolean write) {
        return execute(activation, name, write, null);
    }

    /** The layout is the executing root's existing layout, never another owner's. */
    abstract Object execute(
            Object activation, String name, boolean write, LexicalFrameLayout currentLayout);

    /*
     * A compact invocation's Closure owns a final captured environment.
     * Cache that environment when the Closure identity is admitted.
     * Publication is observed through the live invocation header.
     */
    @Specialization(
            guards = {
                "isSingleContext()",
                "!write",
                "name == cachedName",
                "closure != null",
                "closure == cachedClosure",
                "cachedDepth == 1",
                "absence != null",
                "missingShape != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)"
            },
            assumptions = {"installationStable", "shapeValid", "propertyStable"},
            excludeForUncached = true,
            limit = "3")
    static Object readCachedCompactStableAbsentScope(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Bind("compactClosure(activation)") ProtosClosureValue closure,
            @Cached("name") String cachedName,
            @Cached("closure") ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.capturedLexicalEnvironmentForRuntime()")
                    ProtosLexicalEnvironment cachedEnvironment,
            @Cached("ownerDepth(cachedEnvironment, cachedName)") int cachedDepth,
            @Cached("absentScopeLocationOrNull(cachedEnvironment, cachedDepth, cachedName)")
                    ProtosModuleBindingLocation absence,
            @Cached("missingShapeOrNull(absence)") Shape missingShape,
            @Cached("storageInstallationAssumption(absence)") Assumption installationStable,
            @Cached("shapeValidityAssumption(missingShape)") Assumption shapeValid,
            @Cached("missingPropertyAssumption(absence, missingShape)") Assumption propertyStable,
            @Cached("ownerOrNull(cachedEnvironment, cachedDepth)") ProtosLexicalEnvironment cachedOwner,
            @Cached("frozenOwnerValueOrNull(cachedOwner, cachedName)") Object cachedFrozenValue,
            @Cached("moduleLocationOrNull(cachedOwner, cachedName)") ProtosModuleBindingLocation location,
            @Cached DynamicObject.GetNode getNode) {
        return readCachedOwner(activation, name, write, currentLayout, cachedName,
                cachedEnvironment, cachedDepth, cachedOwner, cachedFrozenValue, location, getNode);
    }

    /*
     * A known nearer store can prove continued absence through native
     * assumptions without repeatedly reading its current Shape.
     */
    @Specialization(
            guards = {
                "isSingleContext()",
                "!write",
                "name == cachedName",
                "capturedEnvironment(activation) == cachedEnvironment",
                "cachedDepth == 1",
                "absence != null",
                "missingShape != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)"
            },
            assumptions = {"installationStable", "shapeValid", "propertyStable"},
            excludeForUncached = true,
            limit = "3")
    static Object readCachedStableAbsentScope(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Cached("name") String cachedName,
            @Cached("capturedEnvironment(activation)") ProtosLexicalEnvironment cachedEnvironment,
            @Cached("ownerDepth(cachedEnvironment, cachedName)") int cachedDepth,
            @Cached("absentScopeLocationOrNull(cachedEnvironment, cachedDepth, cachedName)")
                    ProtosModuleBindingLocation absence,
            @Cached("missingShapeOrNull(absence)") Shape missingShape,
            @Cached("storageInstallationAssumption(absence)") Assumption installationStable,
            @Cached("shapeValidityAssumption(missingShape)") Assumption shapeValid,
            @Cached("missingPropertyAssumption(absence, missingShape)") Assumption propertyStable,
            @Cached("ownerOrNull(cachedEnvironment, cachedDepth)") ProtosLexicalEnvironment cachedOwner,
            @Cached("frozenOwnerValueOrNull(cachedOwner, cachedName)") Object cachedFrozenValue,
            @Cached("moduleLocationOrNull(cachedOwner, cachedName)") ProtosModuleBindingLocation location,
            @Cached DynamicObject.GetNode getNode) {
        return readCachedOwner(activation, name, write, currentLayout, cachedName,
                cachedEnvironment, cachedDepth, cachedOwner, cachedFrozenValue, location, getNode);
    }

    /*
     * Caches a missing property's physical storage Shape and the
     * installation assumption of that store before continuing the existing
     * outer-owner read.
     * Only one materialized, map-backed nearer scope is admitted.
     */
    @Specialization(
            guards = {
                "isSingleContext()",
                "!write",
                "name == cachedName",
                "capturedEnvironment(activation) == cachedEnvironment",
                "cachedDepth == 1",
                "absence != null",
                "missingShape != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "absence.hasStorageShape(missingShape)"
            },
            assumptions = "installationStable",
            excludeForUncached = true,
            limit = "3")
    static Object readCachedAbsentScope(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Cached("name") String cachedName,
            @Cached("capturedEnvironment(activation)") ProtosLexicalEnvironment cachedEnvironment,
            @Cached("ownerDepth(cachedEnvironment, cachedName)") int cachedDepth,
            @Cached("absentScopeLocationOrNull(cachedEnvironment, cachedDepth, cachedName)")
                    ProtosModuleBindingLocation absence,
            @Cached("missingShapeOrNull(absence)") Shape missingShape,
            @Cached("storageInstallationAssumption(absence)") Assumption installationStable,
            @Cached("ownerOrNull(cachedEnvironment, cachedDepth)") ProtosLexicalEnvironment cachedOwner,
            @Cached("frozenOwnerValueOrNull(cachedOwner, cachedName)") Object cachedFrozenValue,
            @Cached("moduleLocationOrNull(cachedOwner, cachedName)") ProtosModuleBindingLocation location,
            @Cached DynamicObject.GetNode getNode) {
        return readCachedOwner(activation, name, write, currentLayout, cachedName,
                cachedEnvironment, cachedDepth, cachedOwner, cachedFrozenValue, location, getNode);
    }

    @Specialization(
            guards = {
                "isSingleContext()",
                "!write",
                "name == cachedName",
                "capturedEnvironment(activation) == cachedEnvironment",
                "cachedOwner != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerScopesLackBinding(cachedEnvironment, cachedDepth, cachedName)"
            },
            excludeForUncached = true,
            limit = "3")
    static Object readCachedOwner(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Cached(value = "name", uncached = "name") String cachedName,
            @Cached(value = "capturedEnvironment(activation)", uncached = "capturedEnvironment(activation)")
                    ProtosLexicalEnvironment cachedEnvironment,
            @Cached(value = "ownerDepth(cachedEnvironment, cachedName)", uncached = "ownerDepth(cachedEnvironment, cachedName)")
                    int cachedDepth,
            @Cached(value = "ownerOrNull(cachedEnvironment, cachedDepth)", uncached = "ownerOrNull(cachedEnvironment, cachedDepth)")
                    ProtosLexicalEnvironment cachedOwner,
            @Cached(value = "frozenOwnerValueOrNull(cachedOwner, cachedName)", uncached = "null")
                    Object cachedFrozenValue,
            @Cached(value = "moduleLocationOrNull(cachedOwner, cachedName)", uncached = "moduleLocationOrNull(cachedOwner, cachedName)")
                    ProtosModuleBindingLocation location,
            @Cached DynamicObject.GetNode getNode) {
        if (cachedFrozenValue != null) {
            return cachedFrozenValue;
        }
        Object value = location != null && location.hasCurrentStorage()
                ? location.readOrNull(getNode)
                : readOwnerOrNull(cachedOwner, cachedName);
        if (value != null) {
            return value;
        }
        // The cached owner lost the binding: continue the ordinary order.
        return read(activation, name, false, currentLayout);
    }

    @Specialization(
            guards = {
                "isSingleContext()",
                "!write",
                "name == cachedName",
                "capturedEnvironment(activation) == cachedEnvironment",
                "cachedDepth < 0",
                "hasReceiverPrelude(activation)",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerScopesLackBinding(cachedEnvironment, cachedChainLength, cachedName)"
            },
            excludeForUncached = true,
            limit = "3")
    static Object readCachedReceiver(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Cached(value = "name", uncached = "name") String cachedName,
            @Cached(value = "capturedEnvironment(activation)", uncached = "capturedEnvironment(activation)")
                    ProtosLexicalEnvironment cachedEnvironment,
            @Cached(value = "ownerDepth(cachedEnvironment, cachedName)", uncached = "ownerDepth(cachedEnvironment, cachedName)")
                    int cachedDepth,
            @Cached(value = "chainLength(cachedEnvironment)", uncached = "chainLength(cachedEnvironment)")
                    int cachedChainLength) {
        return readReceiverOrThrow(activation, name);
    }

    /*
     * PLAT084-C shared form of the depth-one stable-absent specializations (compact and
     * published invocations alike, through capturedEnvironment): the nearer scope's actual
     * current map-backed store must still have the cached Shape, which lacks the name, so its
     * absence is proven on that actual store (never through another store's assumption); the
     * actual outer owner's current binding is then read. No store, environment or value is
     * retained, and a mismatch or an absent binding fails the guard.
     */
    @Specialization(
            guards = {
                "!write",
                "name == cachedName",
                "missingShape != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerStoreShape(environment) == missingShape",
                "value != null"
            },
            excludeForUncached = true,
            limit = "3")
    static Object readSharedAbsentScope(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Bind("capturedEnvironment(activation)") ProtosLexicalEnvironment environment,
            @Cached("name") String cachedName,
            @Cached("missingNearerShapeOrNull(environment, cachedName)") Shape missingShape,
            @Cached DynamicObject.GetNode getNode,
            @Bind("outerValueOrNull(environment, cachedName, getNode)") Object value) {
        return value;
    }

    /*
     * PLAT084-C shared execution: the actual current captured environment of the invocation,
     * with only the name and the owner depth observed at specialization cached. Live nearer-scope
     * absence is validated and the owner's actual binding is bound on every execution; a depth
     * mismatch, a missing owner or a removed binding fails the guard so another entry or the
     * generic selection applies. No environment, owner, target, module location or frozen value
     * is retained.
     */
    @Specialization(
            guards = {
                "!write",
                "name == cachedName",
                "cachedDepth >= 0",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerScopesLackBinding(environment, cachedDepth, cachedName)",
                "value != null"
            },
            excludeForUncached = true,
            limit = "3")
    static Object readSharedOwner(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Bind("capturedEnvironment(activation)") ProtosLexicalEnvironment environment,
            @Cached("name") String cachedName,
            @Cached("ownerDepth(environment, cachedName)") int cachedDepth,
            @Cached DynamicObject.GetNode getNode,
            @Bind("ownerValueOrNull(environment, cachedDepth, cachedName, getNode)") Object value) {
        return value;
    }

    /* Shared lexical exhaustion: every actual captured scope is validated live. */
    @Specialization(
            guards = {
                "!write",
                "name == cachedName",
                "cachedDepth < 0",
                "hasReceiverPrelude(activation)",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "chainEndsWithin(environment, cachedChainLength)",
                "nearerScopesLackBinding(environment, cachedChainLength, cachedName)"
            },
            excludeForUncached = true,
            limit = "3")
    static Object readSharedReceiver(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Bind("capturedEnvironment(activation)") ProtosLexicalEnvironment environment,
            @Cached("name") String cachedName,
            @Cached("ownerDepth(environment, cachedName)") int cachedDepth,
            @Cached("chainLength(environment)") int cachedChainLength) {
        return readReceiverOrThrow(activation, name);
    }

    @Specialization(guards = "!write", replaces = {"readCachedCompactStableAbsentScope", "readCachedStableAbsentScope",
                    "readCachedAbsentScope", "readCachedOwner", "readCachedReceiver",
                    "readSharedAbsentScope", "readSharedOwner", "readSharedReceiver"})
    static Object read(
            Object activation, String name, boolean write, LexicalFrameLayout currentLayout) {
        ProtosActivation published = publishedActivationOrNull(activation);
        if (published != null) {
            return readOrThrow(published, name);
        }
        if (!(activation instanceof Object[] arguments)
                || !ProtosFrameArguments.isUnmaterializedCompactCall(arguments)
                || !hasNoCurrentScopeStorage(arguments, name, currentLayout)
                || !hasReceiverPrelude(arguments)) {
            return null;
        }
        return readOrEmpty(arguments, name).orElse(null);
    }

    @Specialization(
            guards = {
                "isSingleContext()",
                "write",
                "name == cachedName",
                "capturedEnvironment(activation) == cachedEnvironment",
                "cachedTarget != null",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerScopesLackBinding(cachedEnvironment, cachedDepth, cachedName)"
            },
            excludeForUncached = true,
            limit = "3")
    static Object selectWriteCachedOwner(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Cached(value = "name", uncached = "name") String cachedName,
            @Cached(value = "capturedEnvironment(activation)", uncached = "capturedEnvironment(activation)")
                    ProtosLexicalEnvironment cachedEnvironment,
            @Cached(value = "ownerDepth(cachedEnvironment, cachedName)", uncached = "ownerDepth(cachedEnvironment, cachedName)")
                    int cachedDepth,
            @Cached(value = "ownerTargetOrNull(cachedEnvironment, cachedDepth, cachedName)", uncached = "ownerTargetOrNull(cachedEnvironment, cachedDepth, cachedName)")
                    ResolvedLexicalWriteTarget cachedTarget,
            @Cached(value = "ownerOrNull(cachedEnvironment, cachedDepth)", uncached = "ownerOrNull(cachedEnvironment, cachedDepth)")
                    ProtosLexicalEnvironment cachedOwner) {
        if (ownerHolds(cachedOwner, cachedName)) {
            return cachedTarget;
        }
        return selectWrite(activation, name, true, currentLayout);
    }

    /*
     * Shared write-target selection on the actual current environment: a fresh,
     * invocation-local destination that is never cached.
     */
    @Specialization(
            guards = {
                "write",
                "name == cachedName",
                "cachedDepth >= 0",
                "hasNoCurrentScopeStorage(activation, name, currentLayout)",
                "nearerScopesLackBinding(environment, cachedDepth, cachedName)",
                "owner != null",
                "ownerHolds(owner, cachedName)"
            },
            excludeForUncached = true,
            limit = "3")
    static Object selectWriteSharedOwner(
            Object activation,
            String name,
            boolean write,
            LexicalFrameLayout currentLayout,
            @Bind("capturedEnvironment(activation)") ProtosLexicalEnvironment environment,
            @Cached("name") String cachedName,
            @Cached("ownerDepth(environment, cachedName)") int cachedDepth,
            @Bind("ownerOrNull(environment, cachedDepth)") ProtosLexicalEnvironment owner) {
        // A fresh destination of this invocation, kept by the caller across the RHS.
        return ResolvedLexicalWriteTarget.environment(owner, cachedName);
    }

    @Specialization(guards = "write", replaces = {"selectWriteCachedOwner", "selectWriteSharedOwner"})
    static Object selectWrite(
            Object activation, String name, boolean write, LexicalFrameLayout currentLayout) {
        ProtosActivation published = publishedActivationOrNull(activation);
        return published == null ? null : writeTargetOrThrow(published, name);
    }

    // ---- Guards and specialization-time helpers ----------------------------------

    @Idempotent
    static boolean isSingleContext() {
        return ProtosFunctionCallDispatchers.isSingleContext();
    }

    /* Whether the actual chain has at most {@code length} scopes. */
    @NonIdempotent
    @ExplodeLoop
    static boolean chainEndsWithin(ProtosLexicalEnvironment environment, int length) {
        ProtosLexicalEnvironment node = environment;
        for (int step = 0; step < length; step++) {
            if (node == null) {
                return true;
            }
            node = node.outer();
        }
        return node == null;
    }

    /* Specialization time only: the Shape of a nearer map-backed store lacking name. */
    static Shape missingNearerShapeOrNull(ProtosLexicalEnvironment environment, String name) {
        CompilerAsserts.neverPartOfCompilation();
        Shape shape = nearerStoreShape(environment);
        return shape == null || shape.hasProperty(name) ? null : shape;
    }

    /* The actual nearer scope's current store Shape, or null when it has no such store. */
    @NonIdempotent
    static Shape nearerStoreShape(ProtosLexicalEnvironment environment) {
        if (environment == null) {
            return null;
        }
        ProtosObjectValue context = environment.materializedContextOrNullForRuntime();
        DynamicObject store =
                context == null ? null : ProtosModuleBindingLocation.mapBackedStorageOrNull(context);
        return store == null ? null : store.getShape();
    }

    /* The actual outer owner's current value of name (depth one), or null. */
    @NonIdempotent
    static Object outerValueOrNull(
            ProtosLexicalEnvironment environment, String name, DynamicObject.GetNode getNode) {
        ProtosLexicalEnvironment owner = environment == null ? null : environment.outer();
        return owner == null ? null : readEnvironmentOrNull(owner, name, getNode);
    }

    /* The actual owner's current value of name at depth, or null on any mismatch. */
    @NonIdempotent
    static Object ownerValueOrNull(
            ProtosLexicalEnvironment environment,
            int depth,
            String name,
            DynamicObject.GetNode getNode) {
        ProtosLexicalEnvironment owner = ownerOrNull(environment, depth);
        return owner == null ? null : readEnvironmentOrNull(owner, name, getNode);
    }

    /*
     * The live value of name in the actual owner scope, or null when absent: a materialized
     * map-backed context, or an ordinary object whose slots are its own properties, is read
     * through the access node, any other scope through its owner.
     */
    static Object readEnvironmentOrNull(
            ProtosLexicalEnvironment owner, String name, DynamicObject.GetNode getNode) {
        ProtosObjectValue context = owner.materializedContextOrNullForRuntime();
        DynamicObject store =
                context == null ? null : ProtosModuleBindingLocation.mapBackedStorageOrNull(context);
        if (store != null) {
            return ProtosModuleBindingLocation.readStorageOrNull(store, name, getNode);
        }
        if (context != null && context.usesObjectStorageForRuntime()) {
            return ProtosModuleBindingLocation.readStorageOrNull(context, name, getNode);
        }
        return readOwnerOrNull(owner, name);
    }

    static ProtosModuleBindingLocation absentScopeLocationOrNull(
            ProtosLexicalEnvironment environment, int depth, String name) {
        CompilerAsserts.neverPartOfCompilation();
        if (depth != 1 || environment == null) {
            return null;
        }
        ProtosObjectValue context = environment.materializedContextOrNullForRuntime();
        return context == null ? null : ProtosModuleBindingLocation.storageLocationOrNull(context, name);
    }

    static Assumption storageInstallationAssumption(
            ProtosModuleBindingLocation location) {
        CompilerAsserts.neverPartOfCompilation();
        return location == null
                ? Assumption.NEVER_VALID
                : location.storageInstallationAssumption();
    }

    static Assumption shapeValidityAssumption(Shape shape) {
        CompilerAsserts.neverPartOfCompilation();
        return shape == null
                ? Assumption.NEVER_VALID
                : shape.getValidAssumption();
    }

    static Assumption missingPropertyAssumption(
            ProtosModuleBindingLocation location, Shape shape) {
        CompilerAsserts.neverPartOfCompilation();
        return location == null
                ? Assumption.NEVER_VALID
                : location.storageMissingPropertyAssumption(shape);
    }

    static Shape missingShapeOrNull(ProtosModuleBindingLocation location) {
        CompilerAsserts.neverPartOfCompilation();
        return location == null ? null : location.storageShapeIfMissing();
    }

    /*
     * An unpublished invocation can still own LOCAL/CELL bindings. Only its
     * existing physical layout can exclude the searched name. Publication is
     * re-read on each execution, because Context or frame authority may appear.
     */
    @NonIdempotent
    static boolean hasNoCurrentScopeStorage(
            Object state, String name, LexicalFrameLayout currentLayout) {
        ProtosActivation activation = publishedActivationOrNull(state);
        if (activation != null) {
            return activation.materializedContextOrNullForRuntime() == null
                    && activation.publishedClosureLexicalAuthorityForRuntime() == null;
        }
        return currentLayout != null && currentLayout.indexOf(name) < 0;
    }

    @NonIdempotent
    static ProtosActivation publishedActivationOrNull(Object state) {
        if (state instanceof ProtosActivation activation) {
            return activation;
        }
        Object[] arguments = (Object[]) state;
        return ProtosFrameArguments.hasPublishedActivation(arguments)
                ? ProtosFrameArguments.publishedActivation(arguments)
                : null;
    }

    @NonIdempotent
    static ProtosClosureValue compactClosure(Object state) {
        return state instanceof Object[] arguments
                ? ProtosFrameArguments.capturedClosureForSelectionOrNull(arguments)
                : null;
    }

    static ProtosLexicalEnvironment capturedEnvironment(Object state) {
        return state instanceof ProtosActivation activation
                ? activation.capturedLexicalEnvironmentForRuntime()
                : ProtosFrameArguments.lexicalSelectionEnvironment((Object[]) state);
    }

    @NonIdempotent
    static boolean hasReceiverPrelude(Object state) {
        return publishedActivationOrNull(state) != null
                || ProtosFrameArguments.admittedCompactCreatorOrNull((Object[]) state)
                        .preludeOrNullForRuntime() != null;
    }

    /*
     * Live membership of the nearer scopes: none of the first {@code depth}
     * captured scopes holds the name. A scope without any storage is skipped
     * by field reads alone; only a scope that can hold bindings is queried.
     * The depth is a cached constant, so the loop is exploded. A nearer
     * binding may be created or removed at any time, so the guard is
     * re-evaluated on every execution.
     */
    @NonIdempotent
    @ExplodeLoop
    static boolean nearerScopesLackBinding(
            ProtosLexicalEnvironment environment, int depth, String name) {
        ProtosLexicalEnvironment node = environment;
        for (int step = 0; step < depth; step++) {
            if (node == null) {
                return true;
            }
            if (node.mayHoldBindingsForRuntime() && ownerHolds(node, name)) {
                return false;
            }
            node = node.outer();
        }
        return true;
    }

    @TruffleBoundary
    static boolean ownerHolds(ProtosLexicalEnvironment owner, String name) {
        return owner.hasLocalSlotForRuntime(name);
    }

    @TruffleBoundary
    static Object readOwnerOrNull(ProtosLexicalEnvironment owner, String name) {
        return owner.readLocalSlotForRuntime(name).orElse(null);
    }

    /* Specialization time only: the depth of the nearest scope holding name, or -1. */
    @TruffleBoundary
    static int ownerDepth(ProtosLexicalEnvironment environment, String name) {
        int depth = 0;
        for (ProtosLexicalEnvironment node = environment; node != null; node = node.outer(), depth++) {
            if (node.hasLocalSlotForRuntime(name)) {
                return depth;
            }
        }
        return -1;
    }

    /* Specialization time only: the number of captured scopes. */
    @TruffleBoundary
    static int chainLength(ProtosLexicalEnvironment environment) {
        int length = 0;
        for (ProtosLexicalEnvironment node = environment; node != null; node = node.outer()) {
            length++;
        }
        return length;
    }

    static ProtosLexicalEnvironment ownerOrNull(ProtosLexicalEnvironment environment, int depth) {
        return depth < 0 ? null : ProtosLexicalEnvironment.at(environment, depth);
    }

    /*
     * Specialization time only: an ordinary frozen owner's local binding cannot
     * change authority or value. Freezing is shallow: retain the stored reference.
     */
    static Object frozenOwnerValueOrNull(ProtosLexicalEnvironment owner, String name) {
        CompilerAsserts.neverPartOfCompilation();
        if (owner == null) {
            return null;
        }
        ProtosObjectValue context = owner.materializedContextOrNullForRuntime();
        if (context == null || context.getClass() != ProtosObjectValue.class
                || !context.isFrozen() || !context.usesObjectStorageForRuntime()) {
            return null;
        }
        return context.readLocalSlot(name).orElse(null);
    }

    /*
     * Specialization time only: the location of name in a materialized module
     * context owner. A module context never changes authority, so the location
     * stays the binding's address; a Closure owner is read through its scope.
     */
    @TruffleBoundary
    static ProtosModuleBindingLocation moduleLocationOrNull(
            ProtosLexicalEnvironment owner, String name) {
        if (owner == null || owner.outer() != null) {
            return null;
        }
        ProtosObjectValue context = owner.materializedContextOrNullForRuntime();
        return context == null ? null : ProtosModuleBindingLocation.ofOrNull(context, name);
    }

    /* Specialization time only: the cached write destination of the owner. */
    static ResolvedLexicalWriteTarget ownerTargetOrNull(
            ProtosLexicalEnvironment environment, int depth, String name) {
        ProtosLexicalEnvironment owner = ownerOrNull(environment, depth);
        return owner == null ? null : ResolvedLexicalWriteTarget.environment(owner, name);
    }

    // ---- The semantic traversal --------------------------------------------------

    /**
     * Read selection: the currently selected value, including a PRESENT guest
     * {@code null}, or the standard unqualified lookup Error.
     */
    @TruffleBoundary
    static Object readOrThrow(ProtosActivation activation, String name) {
        Optional<Object> selected = readOrEmpty(activation, name);
        if (selected.isPresent()) {
            return selected.get();
        }
        throw new ProtosSignalException(ProtosCoreErrors.newUnqualifiedLookupError(activation));
    }

    /**
     * The selected value of {@code name}, including present guest null, or empty
     * when no binding exists. Compact callers must first prove current-local
     * absence from the executing layout and availability of an own Prelude.
     */
    @TruffleBoundary
    static Optional<Object> readOrEmpty(Object state, String name) {
        ProtosActivation activation = publishedActivationOrNull(state);
        if (activation != null) {
            Optional<Object> current = activation.readCurrentLocalSlotForRuntime(name);
            if (current.isPresent()) {
                return current;
            }
        }
        for (ProtosLexicalEnvironment lexical = capturedEnvironment(state);
                lexical != null;
                lexical = lexical.outer()) {
            Optional<Object> captured = lexical.readLocalSlotForRuntime(name);
            if (captured.isPresent()) {
                return captured;
            }
        }
        return readReceiver(state, name);
    }

    /*
     * The receiver phase alone, after proved lexical exhaustion. A compact
     * miss requests exact-activation Error construction by the operation.
     */
    @TruffleBoundary
    static Object readReceiverOrThrow(Object state, String name) {
        Optional<Object> member = readReceiver(state, name);
        if (member.isPresent()) {
            return member.get();
        }
        ProtosActivation activation = publishedActivationOrNull(state);
        if (activation == null) {
            // Error construction needs the exact activation, supplied by the operation.
            return null;
        }
        throw new ProtosSignalException(ProtosCoreErrors.newUnqualifiedLookupError(activation));
    }

    private static Optional<Object> readReceiver(Object state, String name) {
        ProtosActivation activation = publishedActivationOrNull(state);
        Object receiver;
        ProtosPrelude prelude;
        if (activation != null) {
            receiver = activation.receiver();
            prelude = activation.preludeOrNullForRuntime();
        } else {
            Object[] arguments = (Object[]) state;
            receiver = ProtosFrameArguments.currentReceiver(arguments);
            // The specialization proved an own Prelude: no inherited-caller demand.
            prelude = ProtosFrameArguments.admittedCompactCreatorOrNull(arguments)
                    .preludeOrNullForRuntime();
        }
        return ProtosValueLookup.readMember(receiver, name, prelude);
    }

    /**
     * Write-target selection: the exact writable destination of {@code name},
     * or the standard {@code SlotNotFound} Error. Never follows receiver
     * delegation and never materializes a deferred Context.
     */
    @TruffleBoundary
    static ResolvedLexicalWriteTarget writeTargetOrThrow(ProtosActivation activation, String name) {
        if (activation.currentContextHasLocalSlotForRuntime(name)) {
            return ResolvedLexicalWriteTarget.currentContext(name);
        }
        for (ProtosLexicalEnvironment lexical = activation.capturedLexicalEnvironmentForRuntime();
                lexical != null;
                lexical = lexical.outer()) {
            if (lexical.hasLocalSlotForRuntime(name)) {
                return ResolvedLexicalWriteTarget.environment(lexical, name);
            }
        }
        if (activation.receiver() instanceof ProtosObjectValue receiver
                && receiver.hasLocalSlot(name)) {
            return ResolvedLexicalWriteTarget.object(receiver, name);
        }
        throw new ProtosSignalException(ProtosCoreErrors.newSlotNotFound(activation));
    }
}
