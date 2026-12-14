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

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.GenerateUncached;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.Node;

/**
 * Answers whether the behavior actually selected for a numeric or String
 * operator selector on an evaluated receiver, under the caller's Prelude, is
 * exactly the standard behavior. Nothing is invoked.
 *
 * <p>Primitive entries in shared and uncached execution read immutable operator flags from the
 * admitted caller's Prelude. Construction establishes these flags using the same frozen
 * selection proofs as the single-context entries, without retaining owners in shared nodes.
 * Uncertified selections continue through the structural and dynamic entries.
 *
 * <p>The single-context cached entries (at most three) are keyed by the selector, the
 * Prelude identity and the identity of the receiver's selection origin (its
 * delegation prototype, or the receiver itself when it is an object), and
 * guarded by the structural selection of the selector along that chain. A
 * structural change anywhere along the chain invalidates the selection and
 * misses the entry. A chain whose owners are all FROZEN cannot change its
 * selected behavior while the selection stays valid, so its classification
 * is cached; a mutable chain reads and classifies the current slot value on
 * every execution, so a reassignment that keeps every Shape is observed.
 *
 * <p>A {@code long} (SmallInteger) or {@code double} (Float) receiver has
 * typed entries that resolve the Prelude prototype only when the entry is
 * installed, through the Prelude's own local prototype binding, which must be
 * FROZEN. Such an entry is keyed by the selector and the Prelude identity.
 * When every owner along the operator chain is FROZEN as well, the
 * classification is proven at installation and returned without any
 * structural check. Otherwise the entry is guarded by the structural
 * selection of the operator along the prototype's chain and by the selected
 * location's final-value assumption: a reassignment of the selected slot that
 * keeps every Shape and any structural change along the chain invalidate the
 * entry, so its cached classification is never reused after the selected
 * behavior could have changed. When that assumption is no longer valid the
 * typed entry is not installed and the general entries apply.
 *
 * <p>Each receiver type has two families of entries with the same guards and
 * invalidation. The captured family binds the running compact invocation's
 * own Closure and caches its identity, deriving the Prelude once from the
 * Closure's final field when the entry is installed; it binds null once the
 * invocation published its activation, and never applies when the Closure
 * captured no Prelude. The general family
 * binds the Prelude admitted by the invocation's arguments, which keeps
 * caller inheritance, and serves every invocation the captured family does
 * not.
 *
 * <p>A receiver that is neither a real Number nor a String, or a frame
 * without an admitted Prelude, is never standard.
 */
@GenerateUncached
@GenerateInline(false)
public abstract class ProtosNumericSelectionNode extends Node {

    abstract boolean execute(VirtualFrame frame, String selector, Object receiver);

    static final String SMALL_INTEGER_BINDING = "SmallInteger";
    static final String FLOAT_BINDING = "Float";

    /*
     * A SmallInteger receiver of a compact invocation whose own Closure captured
     * its Prelude, read from the Closure's final field without the general
     * Prelude resolution. Once the invocation publishes its activation, or
     * when the Closure captured no Prelude, the bound Prelude is null and the
     * general entries resolve it, keeping caller inheritance. The frozen
     * classification is proven at installation for this Prelude identity.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "closure != null",
                "selector == cachedSelector",
                "closure == cachedClosure",
                "cachedPrelude != null",
                "frozen"
            },
            limit = "3")
    static boolean doCapturedFrozenLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("capturedClosure(frame)")
                    ProtosClosureValue closure,
            @Cached("selector") String cachedSelector,
            @Cached("closure")
                    ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.preludeOrNullForRuntime()")
                    ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, SMALL_INTEGER_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A SmallInteger receiver of a compact invocation whose own Closure captured
     * its Prelude, with a mutable owner along the operator chain. The
     * selection is checked structurally on each execution and the selected
     * location's final-value assumption invalidates the entry when the slot
     * is rewritten in place; an already invalid assumption is not installed.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "closure != null",
                "selector == cachedSelector",
                "closure == cachedClosure",
                "cachedPrelude != null",
                "selection != null",
                "selection.isValid()"
            },
            assumptions = "selectionAssumption",
            limit = "3")
    static boolean doCapturedMutableLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("capturedClosure(frame)")
                    ProtosClosureValue closure,
            @Cached("selector") String cachedSelector,
            @Cached("closure")
                    ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.preludeOrNullForRuntime()")
                    ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, SMALL_INTEGER_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("finalAssumption(selection)") Assumption selectionAssumption,
            @Cached(value = "stableStandard(cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A SmallInteger receiver under an observed Prelude whose local SmallInteger binding
     * and whose whole operator chain are FROZEN. Frozen objects never change
     * their slots, parents or Shapes, so the classification computed when the
     * entry is installed stays exact for this Prelude identity; only the
     * Prelude and the selector are checked on each execution.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "selector == cachedSelector",
                "prelude == cachedPrelude",
                "frozen"
            },
            limit = "3")
    static boolean doFrozenLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("prelude") ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, SMALL_INTEGER_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A SmallInteger receiver whose operator chain has a mutable owner. The
     * Prelude's SmallInteger binding is FROZEN, so the prototype it selects is
     * fixed for this Prelude identity; the operator selection is checked
     * structurally on each execution and the selected location's final-value
     * assumption invalidates the entry when the slot is rewritten in place.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "selector == cachedSelector",
                "prelude == cachedPrelude",
                "selection != null",
                "selection.isValid()"
            },
            assumptions = "selectionAssumption",
            limit = "3")
    static boolean doMutableLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("prelude") ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, SMALL_INTEGER_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("finalAssumption(selection)") Assumption selectionAssumption,
            @Cached(value = "stableStandard(cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A Float receiver of a compact invocation whose own Closure captured
     * its Prelude, read from the Closure's final field without the general
     * Prelude resolution. Once the invocation publishes its activation, or
     * when the Closure captured no Prelude, the bound Prelude is null and the
     * general entries resolve it, keeping caller inheritance. The frozen
     * classification is proven at installation for this Prelude identity.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "closure != null",
                "selector == cachedSelector",
                "closure == cachedClosure",
                "cachedPrelude != null",
                "frozen"
            },
            limit = "3")
    static boolean doCapturedFrozenDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("capturedClosure(frame)")
                    ProtosClosureValue closure,
            @Cached("selector") String cachedSelector,
            @Cached("closure")
                    ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.preludeOrNullForRuntime()")
                    ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, FLOAT_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A Float receiver of a compact invocation whose own Closure captured
     * its Prelude, with a mutable owner along the operator chain. The
     * selection is checked structurally on each execution and the selected
     * location's final-value assumption invalidates the entry when the slot
     * is rewritten in place; an already invalid assumption is not installed.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "closure != null",
                "selector == cachedSelector",
                "closure == cachedClosure",
                "cachedPrelude != null",
                "selection != null",
                "selection.isValid()"
            },
            assumptions = "selectionAssumption",
            limit = "3")
    static boolean doCapturedMutableDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("capturedClosure(frame)")
                    ProtosClosureValue closure,
            @Cached("selector") String cachedSelector,
            @Cached("closure")
                    ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.preludeOrNullForRuntime()")
                    ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, FLOAT_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("finalAssumption(selection)") Assumption selectionAssumption,
            @Cached(value = "stableStandard(cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A Float receiver under an observed Prelude whose local Float binding
     * and whose whole operator chain are FROZEN. Frozen objects never change
     * their slots, parents or Shapes, so the classification computed when the
     * entry is installed stays exact for this Prelude identity; only the
     * Prelude and the selector are checked on each execution.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "selector == cachedSelector",
                "prelude == cachedPrelude",
                "frozen"
            },
            limit = "3")
    static boolean doFrozenDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("prelude") ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, FLOAT_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A Float receiver whose operator chain has a mutable owner. The
     * Prelude's Float binding is FROZEN, so the prototype it selects is
     * fixed for this Prelude identity; the operator selection is checked
     * structurally on each execution and the selected location's final-value
     * assumption invalidates the entry when the slot is rewritten in place.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "selector == cachedSelector",
                "prelude == cachedPrelude",
                "selection != null",
                "selection.isValid()"
            },
            assumptions = "selectionAssumption",
            limit = "3")
    static boolean doMutableDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("prelude") ProtosPrelude cachedPrelude,
            @Cached("selectNumeric(frozenBoundPrototype(selectBinding(cachedPrelude, FLOAT_BINDING)), cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("finalAssumption(selection)") Assumption selectionAssumption,
            @Cached(value = "stableStandard(cachedSelector, receiver, selection, cachedPrelude)") boolean standard) {
        return standard;
    }

    /*
     * A String or other admitted receiver of a compact invocation whose own
     * Closure captured its Prelude. The entry and its classification follow
     * exactly the general cached entry: a FROZEN chain answers its installed
     * classification, a mutable chain classifies the selected slot's current
     * value on every execution.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "closure != null",
                "selector == cachedSelector",
                "closure == cachedClosure",
                "cachedPrelude != null",
                "prototype != null",
                "prototype == cachedPrototype",
                "selection != null",
                "selection.isValid()"
            },
            limit = "3")
    static boolean doCapturedGeneric(
            VirtualFrame frame,
            String selector,
            Object receiver,
            @Bind("capturedClosure(frame)")
                    ProtosClosureValue closure,
            @Cached("selector") String cachedSelector,
            @Cached("closure")
                    ProtosClosureValue cachedClosure,
            @Cached("cachedClosure.preludeOrNullForRuntime()")
                    ProtosPrelude cachedPrelude,
            @Bind("prototype(receiver, cachedPrelude)") ProtosObjectValue prototype,
            @Cached("prototype") ProtosObjectValue cachedPrototype,
            @Cached("selectNumeric(cachedPrototype, cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean frozenStandard,
            @Cached("rootEqualityCall(cachedSelector)")
                    ProtosValueLookup.StructuralSelection equalityCall) {
        if (frozen) {
            return frozenStandard;
        }
        return standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude,
                equalityCall);
    }

    @Specialization(
            excludeForUncached = true,
            guards = {
                "isSingleContext()",
                "prototype != null",
                "selector == cachedSelector",
                "prelude == cachedPrelude",
                "prototype == cachedPrototype",
                "selection != null",
                "selection.isValid()"
            },
            limit = "3")
    static boolean doCached(
            VirtualFrame frame,
            String selector,
            Object receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Bind("prototype(receiver, prelude)") ProtosObjectValue prototype,
            @Cached("selector") String cachedSelector,
            @Cached("prelude") ProtosPrelude cachedPrelude,
            @Cached("prototype") ProtosObjectValue cachedPrototype,
            @Cached("selectNumeric(cachedPrototype, cachedSelector)")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached(value = "allOwnersFrozen(selection)") boolean frozen,
            @Cached(value = "frozenStandard(frozen, cachedSelector, receiver, selection, cachedPrelude)") boolean frozenStandard,
            @Cached("rootEqualityCall(cachedSelector)")
                    ProtosValueLookup.StructuralSelection equalityCall) {
        if (frozen) {
            return frozenStandard;
        }
        return standardLive(cachedSelector, receiver, selection.read(), selection.home(), cachedPrelude,
                equalityCall);
    }

    /* Immutable Prelude facts are safe for cached and uncached shared execution alike. */
    @Specialization(guards = "hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), false)")
    static boolean doFrozenPrimitiveLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude) {
        return true;
    }

    @Specialization(guards = "hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), true)")
    static boolean doFrozenPrimitiveDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude) {
        return true;
    }

    /*
     * PLAT084-C shared structural entries. The single-context entries retain Closures, Preludes,
     * prototypes and frozen classifications. These shared entries cache
     * only the selector and owner-free structural facts (Shapes and property accesses) of the
     * Prelude bindings and operator chains. Every execution binds the actual live owner from the
     * actual current Prelude (or the receiver's actual prototype); a structural mismatch fails the
     * guard, so another entry or the generic selection applies. The actual selected behavior is
     * classified with the existing standard classification, and the source-backed percent and
     * negated proofs are established live with the same obligations as the frozen proofs, so the
     * existing primitive kernels are still selected internally under a shared Engine.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "!hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), false)",
                "selector == cachedSelector",
                "home != null",
                "proofStructure"
            },
            limit = "3")
    static boolean doSharedLong(
            VirtualFrame frame,
            String selector,
            long receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("withoutOwners(selectBinding(prelude, SMALL_INTEGER_BINDING))")
                    ProtosValueLookup.StructuralSelection binding,
            @Cached("withoutOwners(selectNumeric(boundPrototypeOrNull(selectBinding(prelude, SMALL_INTEGER_BINDING)), cachedSelector))")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("sourceBackedProof(prelude, cachedSelector, SMALL_INTEGER_BINDING)")
                    SourceBackedProof proof,
            @Cached("allShapesFrozen(selection, binding)") boolean chainFrozen,
            @Bind("livePreludeHomeOrNull(prelude, binding, selection)") ProtosObjectValue home,
            @Bind("sourceBackedAdmissible(cachedSelector, proof, prelude, home, selection)") boolean proofStructure) {
        return classifyLive(cachedSelector, receiver, prelude, home, selection, chainFrozen, proof, null);
    }

    @Specialization(
            excludeForUncached = true,
            guards = {
                "!hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), true)",
                "selector == cachedSelector",
                "home != null",
                "proofStructure"
            },
            limit = "3")
    static boolean doSharedDouble(
            VirtualFrame frame,
            String selector,
            double receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Cached("selector") String cachedSelector,
            @Cached("withoutOwners(selectBinding(prelude, FLOAT_BINDING))")
                    ProtosValueLookup.StructuralSelection binding,
            @Cached("withoutOwners(selectNumeric(boundPrototypeOrNull(selectBinding(prelude, FLOAT_BINDING)), cachedSelector))")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("sourceBackedProof(prelude, cachedSelector, FLOAT_BINDING)")
                    SourceBackedProof proof,
            @Cached("allShapesFrozen(selection, binding)") boolean chainFrozen,
            @Bind("livePreludeHomeOrNull(prelude, binding, selection)") ProtosObjectValue home,
            @Bind("sourceBackedAdmissible(cachedSelector, proof, prelude, home, selection)") boolean proofStructure) {
        return classifyLive(cachedSelector, receiver, prelude, home, selection, chainFrozen, proof, null);
    }

    /*
     * A represented receiver (String, large Integer or other real Number object). The receiver
     * family is cached with the owner-free selection, so the source-backed negated proof of the
     * Integer or Float family applies exactly as frozenSourceBackedNegated admits it in
     * single-context mode; percent stays limited to SmallInteger receivers by classifyLive.
     */
    @Specialization(
            excludeForUncached = true,
            guards = {
                "!hasFrozenPrimitiveReceiver(prelude, selector, receiver)",
                "prototype != null",
                "selector == cachedSelector",
                "family(receiver) == cachedFamily",
                "home != null",
                "proofStructure"
            },
            limit = "3")
    static boolean doSharedGeneric(
            VirtualFrame frame,
            String selector,
            Object receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude,
            @Bind("prototype(receiver, prelude)") ProtosObjectValue prototype,
            @Cached("selector") String cachedSelector,
            @Cached("family(receiver)") int cachedFamily,
            @Cached("withoutOwners(selectNumeric(prototype, cachedSelector))")
                    ProtosValueLookup.StructuralSelection selection,
            @Cached("representedProof(prelude, cachedSelector, cachedFamily)")
                    SourceBackedProof proof,
            @Cached("allShapesFrozen(selection)") boolean chainFrozen,
            @Cached("rootEqualityCall(cachedSelector)")
                    ProtosValueLookup.StructuralSelection equalityCall,
            @Bind("liveHomeOrNull(selection, prototype)") ProtosObjectValue home,
            @Bind("sourceBackedAdmissible(cachedSelector, proof, prelude, home, selection)") boolean proofStructure) {
        return classifyLive(cachedSelector, receiver, prelude, home, selection, chainFrozen, proof, equalityCall);
    }

    static final int OTHER_FAMILY = 0;
    static final int INTEGER_FAMILY = 1;
    static final int FLOAT_FAMILY = 2;

    /* The numeric family whose source-backed negation a represented receiver selects. */
    static int family(Object receiver) {
        if (ProtosNumericValueSupport.isCurrentInteger(receiver)) {
            return INTEGER_FAMILY;
        }
        return ProtosNumericValueSupport.isCurrentFloat(receiver) ? FLOAT_FAMILY : OTHER_FAMILY;
    }

    /* Installation only: the source-backed proof of a represented receiver's family. */
    static SourceBackedProof representedProof(ProtosPrelude prelude, String selector, int family) {
        if (family == INTEGER_FAMILY) {
            return sourceBackedProof(prelude, selector, SMALL_INTEGER_BINDING);
        }
        return family == FLOAT_FAMILY ? sourceBackedProof(prelude, selector, FLOAT_BINDING) : null;
    }

    /*
     * Installation only: whether every Shape of the selected chain, and of the Prelude binding
     * reaching its origin when there is one, is FROZEN. These are exactly the Shapes the entry
     * validates on every execution, so a live match proves FROZEN live owners.
     */
    static boolean allShapesFrozen(
            ProtosValueLookup.StructuralSelection selection) {
        return allShapesFrozen(selection, null);
    }

    static boolean allShapesFrozen(
            ProtosValueLookup.StructuralSelection selection,
            ProtosValueLookup.StructuralSelection binding) {
        return selection != null
                && selection.allShapesFrozen()
                && (binding == null || binding.allShapesFrozen());
    }

    /*
     * Whether the dependent structural observations of a source-backed proof match the actual
     * objects of this invocation: the method's home binding, the operator binding and operator
     * chains, under this Prelude and under the Prelude a selected Closure captured, and the
     * selected Closure's call chain. A mismatch fails the guard, so another entry is installed
     * for the actual structure or the generic selection applies; it is never answered as a
     * nonstandard selection. A selected value that is not a Closure is classified normally.
     */
    @NonIdempotent
    static boolean sourceBackedStructure(
            SourceBackedProof proof,
            ProtosPrelude prelude,
            ProtosObjectValue home,
            ProtosValueLookup.StructuralSelection selection) {
        if (proof == null || home == null) {
            return false;
        }
        if (liveBoundPrototypeOrNull(prelude, proof.homeBinding) == null
                || !liveOperatorStructure(prelude, proof)) {
            return false;
        }
        if (!(selection.readFrom(home) instanceof ProtosClosureValue closure)) {
            return true;
        }
        if (proof.call.liveHomeOrNull(closure) == null) {
            return false;
        }
        ProtosPrelude captured = closure.preludeOrNullForRuntime();
        return captured == null || captured == prelude || liveOperatorStructure(captured, proof);
    }

    /*
     * Ordinary selectors keep the live standard classification. A source-backed selector
     * (percent, negated) is admitted by a shared entry only with an applicable proof whose
     * structure matches this invocation; an entry installed without one never applies, so a
     * later standard receiver installs its own entry or takes the generic semantic path.
     */
    @NonIdempotent
    static boolean sourceBackedAdmissible(
            String selector,
            SourceBackedProof proof,
            ProtosPrelude prelude,
            ProtosObjectValue home,
            ProtosValueLookup.StructuralSelection selection) {
        if (!"%".equals(selector) && !"negated".equals(selector)) {
            return true;
        }
        return sourceBackedStructure(proof, prelude, home, selection);
    }

    @ExplodeLoop
    static boolean liveOperatorStructure(ProtosPrelude prelude, SourceBackedProof proof) {
        ProtosObjectValue prototype = liveBoundPrototypeOrNull(prelude, proof.operatorBinding);
        if (prototype == null) {
            return false;
        }
        for (int index = 0; index < proof.operators.length; index++) {
            if (proof.operators[index].liveHomeOrNull(prototype) == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Owner-free structural facts of the existing source-backed percent and negated proofs,
     * captured at installation: the standard prototype binding that must own the method
     * ({@code Integer} or {@code Float}), the FROZEN SmallInteger or Float binding whose
     * prototype selects the operators the method body uses, those FROZEN operator chains, and
     * the FROZEN canonical {@code call} chain of the method. It retains no Closure, Prelude,
     * prototype or owner; every fact is validated on the actual live objects of each execution.
     * The FROZEN state of the selected method's own chain is not part of the proof: each entry
     * derives it from the Shapes it validates itself.
     */
    static final class SourceBackedProof {
        final ProtosValueLookup.StructuralSelection homeBinding;
        final ProtosValueLookup.StructuralSelection operatorBinding;
        @CompilationFinal(dimensions = 1) final String[] operatorNames;
        @CompilationFinal(dimensions = 1) final ProtosValueLookup.StructuralSelection[] operators;
        final ProtosValueLookup.StructuralSelection call;

        SourceBackedProof(
                ProtosValueLookup.StructuralSelection homeBinding,
                ProtosValueLookup.StructuralSelection operatorBinding,
                String[] operatorNames,
                ProtosValueLookup.StructuralSelection[] operators,
                ProtosValueLookup.StructuralSelection call) {
            this.homeBinding = homeBinding;
            this.operatorBinding = operatorBinding;
            this.operatorNames = operatorNames;
            this.operators = operators;
            this.call = call;
        }
    }

    /*
     * Installation only: the owner-free proof facts for percent (signed-64 Integer, remainder via
     * + and mod) and negated (Integer via -, Float via - and *); null for any other selector or
     * when a fact cannot be observed, which leaves those selectors to the ordinary path.
     */
    @TruffleBoundary
    static SourceBackedProof sourceBackedProof(
            ProtosPrelude prelude, String selector, String bindingName) {
        String[] names;
        String homeName;
        if ("%".equals(selector) && SMALL_INTEGER_BINDING.equals(bindingName)) {
            names = new String[] {"+", "mod"};
            homeName = "Integer";
        } else if ("negated".equals(selector)) {
            boolean integer = SMALL_INTEGER_BINDING.equals(bindingName);
            names = integer ? new String[] {"-"} : new String[] {"-", "*"};
            homeName = integer ? "Integer" : FLOAT_BINDING;
        } else {
            return null;
        }
        ProtosValueLookup.StructuralSelection binding = selectBinding(prelude, bindingName);
        ProtosObjectValue prototype = frozenBoundPrototype(binding);
        ProtosValueLookup.StructuralSelection method = selectNumeric(prototype, selector);
        ProtosValueLookup.StructuralSelection homeBinding = selectBinding(prelude, homeName);
        if (prototype == null || method == null || !method.isValid() || homeBinding == null
                || !(method.read() instanceof ProtosClosureValue closure)) {
            return null;
        }
        ProtosValueLookup.StructuralSelection[] operators =
                new ProtosValueLookup.StructuralSelection[names.length];
        for (int index = 0; index < names.length; index++) {
            ProtosValueLookup.StructuralSelection operator = selectNumeric(prototype, names[index]);
            if (operator == null || !operator.allOwnersFrozen()) {
                return null;
            }
            operators[index] = operator.withoutOwners();
        }
        ProtosValueLookup.StructuralSelection call =
                ProtosValueLookup.selectStructural(closure, "call");
        if (call == null || !call.allOwnersFrozen()) {
            return null;
        }
        // frozenBoundPrototype proved the operator binding FROZEN.
        return new SourceBackedProof(
                homeBinding.withoutOwners(),
                binding.withoutOwners(),
                names,
                operators,
                call.withoutOwners());
    }

    /*
     * Live classification of the actual selected behavior at its actual owner. Percent and
     * negated additionally require the live source-backed proof; any failed obligation answers
     * false, so the actual guest behavior runs through the ordinary semantic path.
     */
    static boolean classifyLive(
            String selector,
            Object receiver,
            ProtosPrelude prelude,
            ProtosObjectValue home,
            ProtosValueLookup.StructuralSelection selection,
            boolean chainFrozen,
            SourceBackedProof proof,
            ProtosValueLookup.StructuralSelection equalityCall) {
        Object behavior = selection.readFrom(home);
        if ("%".equals(selector)) {
            return receiver instanceof Long
                    && proof != null
                    && behavior instanceof ProtosClosureValue closure
                    && prelude.isStandardIntegerPercentForRuntime(closure)
                    && liveSourceBacked(closure, home, prelude, chainFrozen, proof, 0L);
        }
        if ("negated".equals(selector)) {
            if (proof == null || !(behavior instanceof ProtosClosureValue closure)) {
                return false;
            }
            if (ProtosNumericValueSupport.isCurrentInteger(receiver)) {
                return prelude.isStandardIntegerNegatedForRuntime(closure)
                        && liveSourceBacked(closure, home, prelude, chainFrozen, proof, 0L);
            }
            return ProtosNumericValueSupport.isCurrentFloat(receiver)
                    && prelude.isStandardFloatNegatedForRuntime(closure)
                    && liveSourceBacked(closure, home, prelude, chainFrozen, proof, 0.0d);
        }
        return standardLive(selector, receiver, behavior, home, prelude, equalityCall);
    }

    /*
     * The obligations of frozenSourceBackedPercent/Negated on actual live objects: a frozen
     * selected chain (proven by the entry from the FROZEN Shapes it validated), the actual home
     * is the current Prelude's standard prototype, the dependent operators select their
     * standard implementations under this Prelude and under the Prelude the method captured,
     * and the method's call selection is canonical.
     */
    static boolean liveSourceBacked(
            ProtosClosureValue closure,
            ProtosObjectValue home,
            ProtosPrelude prelude,
            boolean chainFrozen,
            SourceBackedProof proof,
            Object sample) {
        if (!chainFrozen || home != liveBoundPrototypeOrNull(prelude, proof.homeBinding)) {
            return false;
        }
        if (!liveStandardOperators(prelude, proof, sample)) {
            return false;
        }
        ProtosObjectValue callHome = proof.call.liveHomeOrNull(closure);
        if (callHome == null
                || !ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                        proof.call.readFrom(callHome), callHome)) {
            return false;
        }
        ProtosPrelude captured = closure.preludeOrNullForRuntime();
        return captured == null
                || captured == prelude
                || liveStandardOperators(captured, proof, sample);
    }

    @ExplodeLoop
    static boolean liveStandardOperators(
            ProtosPrelude prelude,
            SourceBackedProof proof,
            Object sample) {
        ProtosObjectValue prototype = liveBoundPrototypeOrNull(prelude, proof.operatorBinding);
        if (prototype == null) {
            return false;
        }
        for (int index = 0; index < proof.operators.length; index++) {
            ProtosValueLookup.StructuralSelection operator = proof.operators[index];
            ProtosObjectValue owner = operator.liveHomeOrNull(prototype);
            // Installation proved every observed Shape FROZEN, so a live match proves a frozen owner.
            if (owner == null
                    || !standardLive(proof.operatorNames[index], sample,
                            operator.readFrom(owner), owner, prelude, null)) {
                return false;
            }
        }
        return true;
    }

    /* Ordinary objects and absent Preludes never select a standard operator. */
    @Specialization(guards = "prototype(receiver, prelude) == null")
    static boolean doNotNumeric(
            VirtualFrame frame,
            String selector,
            Object receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude) {
        return false;
    }

    /*
     * The generic selection, separate from the cached entries and replacing
     * none of them: a site that reaches it keeps its typed entries eligible.
     */
    @Specialization(guards = "!hasFrozenPrimitiveReceiver(prelude, selector, receiver)")
    @InliningCutoff
    static boolean doUncached(
            VirtualFrame frame,
            String selector,
            Object receiver,
            @Bind("prelude(frame, $node)") ProtosPrelude prelude) {
        if (prototype(receiver, prelude) == null) {
            return false;
        }
        return selectStandard(selector, receiver, prelude);
    }

    static long primitiveOperatorBit(String selector) {
        if (selector == null) {
            return 0L;
        }
        return switch (selector) {
            case "+" -> 1L << 0;
            case "-" -> 1L << 1;
            case "*" -> 1L << 2;
            case "/" -> 1L << 3;
            case "div" -> 1L << 4;
            case "mod" -> 1L << 5;
            case "bitAnd" -> 1L << 6;
            case "bitOr" -> 1L << 7;
            case "bitXor" -> 1L << 8;
            case "shiftLeft" -> 1L << 9;
            case "shiftRight" -> 1L << 10;
            case "<" -> 1L << 11;
            case "<=" -> 1L << 12;
            case ">" -> 1L << 13;
            case ">=" -> 1L << 14;
            case "==" -> 1L << 15;
            case "%" -> 1L << 16;
            case "negated" -> 1L << 17;
            default -> 0L;
        };
    }

    /** Certifies only immutable selections, without invoking or retaining guest behavior. */
    @TruffleBoundary
    public static long frozenPrimitiveOperatorFlags(ProtosPrelude prelude, boolean floating) {
        String bindingName = floating ? FLOAT_BINDING : SMALL_INTEGER_BINDING;
        ProtosObjectValue prototype = frozenBoundPrototype(selectBinding(prelude, bindingName));
        if (prototype == null || !hasPrimitiveProofBindings(prelude, floating)) {
            return 0L;
        }
        Object sample = floating ? (Object) 0.0d : (Object) 0L;
        String[] selectors = floating
                ? new String[] {"+", "-", "*", "/", "<", "<=", ">", ">=", "==", "negated"}
                : new String[] {"+", "-", "*", "/", "div", "mod", "bitAnd", "bitOr", "bitXor",
                        "shiftLeft", "shiftRight", "<", "<=", ">", ">=", "==", "%", "negated"};
        long flags = 0L;
        for (String selector : selectors) {
            ProtosValueLookup.StructuralSelection selection = selectNumeric(prototype, selector);
            if (selection != null && selection.isValid() && allOwnersFrozen(selection)
                    && frozenStandard(true, selector, sample, selection, prelude)) {
                flags |= primitiveOperatorBit(selector);
            }
        }
        return flags;
    }

    /* Reduced Preludes need not supply the canonical owners used by the existing proofs. */
    private static boolean hasPrimitiveProofBindings(ProtosPrelude prelude, boolean floating) {
        return frozenBoundPrototype(selectBinding(prelude, "Number")) != null
                && frozenBoundPrototype(selectBinding(prelude, floating ? FLOAT_BINDING : "Integer")) != null;
    }

    static boolean hasFrozenPrimitiveOperator(ProtosPrelude prelude, long bit, boolean floating) {
        return prelude != null && bit != 0L
                && ((floating ? prelude.frozenFloatOperatorsForRuntime()
                        : prelude.frozenSmallIntegerOperatorsForRuntime()) & bit) != 0L;
    }

    static boolean hasFrozenPrimitiveReceiver(ProtosPrelude prelude, String selector, Object receiver) {
        return (receiver instanceof Long
                        && hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), false))
                || (receiver instanceof Double
                        && hasFrozenPrimitiveOperator(prelude, primitiveOperatorBit(selector), true));
    }

    @Idempotent
    static boolean isSingleContext() {
        return ProtosFunctionCallDispatchers.isSingleContext();
    }

    /* Specialization time only. */
    static ProtosValueLookup.StructuralSelection withoutOwners(
            ProtosValueLookup.StructuralSelection selection) {
        return selection == null ? null : selection.withoutOwners();
    }

    /*
     * Specialization time only: the prototype currently selected by a local Prelude binding,
     * frozen or not; the shared entries validate the binding live on every execution.
     */
    static ProtosObjectValue boundPrototypeOrNull(ProtosValueLookup.StructuralSelection binding) {
        return binding != null && binding.isValid() && binding.read() instanceof ProtosObjectValue p
                ? p
                : null;
    }

    /* The prototype currently bound in the actual Prelude by an owner-free binding, or null. */
    static ProtosObjectValue liveBoundPrototypeOrNull(
            ProtosPrelude prelude, ProtosValueLookup.StructuralSelection binding) {
        if (prelude == null || binding == null) {
            return null;
        }
        ProtosObjectValue bindings = binding.liveHomeOrNull(prelude.bindings());
        return bindings != null && binding.readFrom(bindings) instanceof ProtosObjectValue prototype
                ? prototype
                : null;
    }

    /*
     * The actual live owner selected from the actual Prelude: its bindings object with the
     * observed Shape, the binding's current prototype, and the validated operator chain from it.
     */
    static ProtosObjectValue livePreludeHomeOrNull(
            ProtosPrelude prelude,
            ProtosValueLookup.StructuralSelection binding,
            ProtosValueLookup.StructuralSelection selection) {
        ProtosObjectValue prototype = liveBoundPrototypeOrNull(prelude, binding);
        return prototype == null || selection == null ? null : selection.liveHomeOrNull(prototype);
    }

    static ProtosObjectValue liveHomeOrNull(
            ProtosValueLookup.StructuralSelection selection, ProtosObjectValue origin) {
        return selection == null ? null : selection.liveHomeOrNull(origin);
    }

    /*
     * The caller's Prelude may differ between executions of one site. The
     * read goes through the dispatcher's admitted caller authority, so an
     * untransported inherited Prelude registers the executing root's caller
     * need exactly as ordinary method selection does.
     */
    @NonIdempotent
    static ProtosPrelude prelude(VirtualFrame frame, Node node) {
        return ProtosFunctionCallDispatchers.admittedCallerPrelude(
                executingRootOrNull(node), frame.getArguments());
    }

    /*
     * The semantic root owning this adopted selection, resolved through its
     * Bytecode DSL operation; a continuation shares its root's bytecode, so
     * this is never the physical continuation root. An uncached or
     * unadopted node has no directly accessible owner. A missing inherited
     * Prelude is recovered and registered through the active invocation.
     */
    static ProtosBytecodeRootNode executingRootOrNull(Node node) {
        if (node == null || !node.isAdoptable() || node.getParent() == null) {
            return null;
        }
        BytecodeNode bytecode = BytecodeNode.get(node);
        return bytecode != null
                        && bytecode.getBytecodeRootNode() instanceof ProtosBytecodeRootNode root
                ? root
                : null;
    }

    /*
     * The compact invocation's own Closure, or null.
     * Argument zero changes when the invocation publishes its activation.
     */
    @NonIdempotent
    static ProtosClosureValue capturedClosure(VirtualFrame frame) {
        return ProtosFrameArguments.capturedClosureForSelectionOrNull(
                frame.getArguments());
    }

    /* The origin of the receiver's selection, or null when it is not a standard operand. */
    static ProtosObjectValue prototype(Object receiver, ProtosPrelude prelude) {
        if (prelude == null || !(receiver instanceof ProtosStringValue || receiver instanceof Boolean
                || ProtosNumericValueSupport.isCurrentRealNumber(receiver))) {
            return null;
        }
        // Large Integers are minted frozen without own slots. Their actual delegation parent
        // supplies the structural lookup origin; numeric instances have no structural selection.
        if (receiver instanceof ProtosObjectValue object
                && !ProtosNumericValueSupport.isLargeInteger(receiver)) {
            return object;
        }
        return (ProtosObjectValue) ProtosValueLookup.delegationParent(receiver, prelude)
                .orElse(null);
    }

    /* Specialization time only: the structural selection of the selector. */
    @TruffleBoundary
    static ProtosValueLookup.StructuralSelection selectNumeric(
            ProtosObjectValue prototype, String selector) {
        if (prototype == null) {
            return null;
        }
        return ProtosValueLookup.selectStructural(prototype, selector);
    }

    /*
     * Specialization time only: the structural selection of the Prelude's
     * own local binding {@code name}, or null when the Prelude is absent or
     * the binding is not local to its bindings object (an inherited binding
     * is not the standard prototype binding).
     */
    @TruffleBoundary
    static ProtosValueLookup.StructuralSelection selectBinding(
            ProtosPrelude prelude, String name) {
        if (prelude == null) {
            return null;
        }
        ProtosValueLookup.StructuralSelection binding =
                ProtosValueLookup.selectStructural(prelude.bindings(), name);
        if (binding == null || binding.home() != binding.origin()) {
            return null;
        }
        return binding;
    }

    /*
     * Specialization time only: the ordinary prototype selected by a binding
     * whose owners are all FROZEN, or null. A FROZEN bindings object never
     * rebinds the prototype, so no per-execution check of the binding is
     * needed while the Prelude identity matches.
     */
    static ProtosObjectValue frozenBoundPrototype(ProtosValueLookup.StructuralSelection binding) {
        if (binding == null || !binding.isValid() || !binding.allOwnersFrozen()) {
            return null;
        }
        return binding.read() instanceof ProtosObjectValue prototype ? prototype : null;
    }

    /*
     * Specialization time only: the final-value assumption of the selected
     * location, which may already be invalid; an invalid one leaves the
     * selection to the general entries.
     */
    static Assumption finalAssumption(ProtosValueLookup.StructuralSelection selection) {
        return selection == null ? Assumption.NEVER_VALID : selection.finalAssumption();
    }

    /*
     * Specialization time only: the standard classification of a selection
     * whose value is protected by {@link #finalAssumption}.
     */
    static boolean stableStandard(String selector, Object receiver,
            ProtosValueLookup.StructuralSelection selection, ProtosPrelude prelude) {
        return selection != null && selection.isValid()
                && standard(selector, receiver, selection.read(), selection.home(), prelude);
    }

    /* Specialization time only: whether the whole selected chain is FROZEN. */
    static boolean allOwnersFrozen(ProtosValueLookup.StructuralSelection selection) {
        return selection != null && selection.allOwnersFrozen();
    }

    /*
     * Specialization time only: the standard classification of a FROZEN
     * selection; never computed for a chain that may still change.
     */
    static boolean frozenStandard(boolean frozen, String selector, Object receiver,
            ProtosValueLookup.StructuralSelection selection, ProtosPrelude prelude) {
        if (!frozen || !selection.isValid()) {
            return false;
        }
        if ("%".equals(selector)) {
            return receiver instanceof Long
                    && frozenSourceBackedPercent(selection, prelude);
        }
        if ("negated".equals(selector)) {
            return frozenSourceBackedNegated(receiver, selection, prelude);
        }
        return standard(selector, receiver, selection.read(), selection.home(), prelude);
    }

    /*
     * The source-backed Integer negation computes 0 - this and the Float
     * negation computes (0.0 - 1.0) * this. The direct operation is valid only
     * when the selected Closure is the certified method of the receiver's
     * standard family, owned by its standard prototype, called canonically,
     * and the arithmetic selections it makes, under this Prelude and under
     * the Prelude it captured, cannot change.
     */
    @TruffleBoundary
    static boolean frozenSourceBackedNegated(
            Object receiver,
            ProtosValueLookup.StructuralSelection selection,
            ProtosPrelude prelude) {
        if (prelude == null || selection == null
                || !selection.isValid() || !selection.allOwnersFrozen()
                || !(selection.read() instanceof ProtosClosureValue closure)) {
            return false;
        }
        String binding;
        String[] operators;
        if (ProtosNumericValueSupport.isCurrentInteger(receiver)) {
            if (!prelude.isStandardIntegerNegatedForRuntime(closure)
                    || selection.home() != prelude.integerPrototype()) {
                return false;
            }
            binding = SMALL_INTEGER_BINDING;
            operators = new String[] {"-"};
        } else if (ProtosNumericValueSupport.isCurrentFloat(receiver)) {
            if (!prelude.isStandardFloatNegatedForRuntime(closure)
                    || selection.home() != prelude.floatPrototype()) {
                return false;
            }
            binding = FLOAT_BINDING;
            operators = new String[] {"-", "*"};
        } else {
            return false;
        }
        if (!frozenStandardOperators(prelude, binding, operators)) {
            return false;
        }

        ProtosValueLookup.StructuralSelection call =
                ProtosValueLookup.selectStructural(closure, "call");
        if (call == null || !call.isValid() || !call.allOwnersFrozen()
                || !ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                        call.read(), call.home())) {
            return false;
        }

        ProtosPrelude captured = closure.preludeOrNullForRuntime();
        return captured == null || captured == prelude
                || frozenStandardOperators(captured, binding, operators);
    }

    /*
     * The source-backed Integer operation normalizes its receiver through
     * canonical addition and then selects canonical remainder. The primitive
     * specialization is valid only when those selections cannot change.
     */
    @TruffleBoundary
    static boolean frozenSourceBackedPercent(
            ProtosValueLookup.StructuralSelection selection,
            ProtosPrelude prelude) {
        if (prelude == null || selection == null
                || !selection.isValid() || !selection.allOwnersFrozen()
                || !(selection.read() instanceof ProtosClosureValue closure)
                || !prelude.isStandardIntegerPercentForRuntime(closure)
                || selection.home() != prelude.integerPrototype()
                || !frozenStandardLongOperators(prelude, "+", "mod")) {
            return false;
        }

        ProtosValueLookup.StructuralSelection call =
                ProtosValueLookup.selectStructural(closure, "call");
        if (call == null || !call.isValid() || !call.allOwnersFrozen()
                || !ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                        call.read(), call.home())) {
            return false;
        }

        ProtosPrelude captured = closure.preludeOrNullForRuntime();
        return captured == null || captured == prelude
                || frozenStandardLongOperators(captured, "+", "mod");
    }

    /* Installation or uncached semantic lookup only. */
    static boolean standard(String selector, Object receiver, Object behavior,
            ProtosObjectValue home, ProtosPrelude prelude) {
        if ("==".equals(selector)
                && (receiver instanceof Boolean || receiver instanceof ProtosStringValue)) {
            return standardRootEquality(behavior, home, prelude);
        }
        return standardLive(selector, receiver, behavior, home, prelude, null);
    }

    /* Classify the actual selected behavior using only installed structural observations. */
    static boolean standardLive(String selector, Object receiver, Object behavior,
            ProtosObjectValue home, ProtosPrelude prelude,
            ProtosValueLookup.StructuralSelection equalityCall) {
        if ("==".equals(selector)) {
            if (receiver instanceof Boolean || receiver instanceof ProtosStringValue) {
                return rootEqualityCandidate(behavior, home, prelude)
                        && ProtosBytecodeRootNode.AdmitsStandardLongMatch.liveCanonicalCall(
                                equalityCall, behavior);
            }
            // Only a receiver of the standard Number domain selecting the
            // installed Number equality at the Prelude's Number prototype.
            return ProtosNumericValueSupport.isCurrentNumber(receiver)
                    && ProtosStandardNumberEqualityProtocol.isCanonicalStandardEqualitySelection(
                            behavior, home, prelude);
        }
        if (receiver instanceof ProtosStringValue) {
            if ("+".equals(selector)) {
                return ProtosStandardStringProtocol.isStandardConcatenationBehavior(behavior);
            }
            return prelude != null && home == prelude.stringPrototype()
                    && (("size".equals(selector) && ProtosStandardStringProtocol.isStandardSizeBehavior(behavior))
                        || ("at".equals(selector) && ProtosStandardStringProtocol.isStandardAtBehavior(behavior)));
        }
        if (!(behavior instanceof ProtosClosureValue closure)) {
            return false;
        }
        switch (selector) {
            case "<", "<=", ">", ">=":
                return ProtosStandardNumberOrderingProtocol.canonicalRelationForSelection(
                        closure, home, selector, prelude) != null;
            default:
                break;
        }
        if (ProtosNumericValueSupport.isCurrentInteger(receiver)) {
            return ProtosStandardIntegerProtocol.canonicalOperationForSelection(
                    closure, home, selector, prelude) != null;
        }
        return ProtosNumericValueSupport.isCurrentFloat(receiver)
                && ProtosStandardFloatProtocol.canonicalOperationForSelection(
                        closure, home, selector, prelude) != null;
    }

    /** Installation-only String equality classification. */
    static boolean standardStringEquality(Object receiver, Object behavior,
            ProtosObjectValue home, ProtosPrelude prelude) {
        return receiver instanceof ProtosStringValue && standardRootEquality(behavior, home, prelude);
    }

    private static boolean standardRootEquality(Object behavior,
            ProtosObjectValue home, ProtosPrelude prelude) {
        CompilerAsserts.neverPartOfCompilation();
        return rootEqualityCandidate(behavior, home, prelude)
                && ProtosBytecodeRootNode.AdmitsStandardLongMatch.frozenCanonicalCall(behavior);
    }

    private static boolean rootEqualityCandidate(Object behavior,
            ProtosObjectValue home, ProtosPrelude prelude) {
        return prelude != null
                && home == ProtosObjectValue.rootObject()
                && prelude.isStandardObjectEqualsForRuntime(behavior);
    }

    /* The published root graph is frozen. Retain only the structural call facts;
     * the live classifier still checks the selected behavior and actual Prelude. */
    static ProtosValueLookup.StructuralSelection rootEqualityCall(String selector) {
        CompilerAsserts.neverPartOfCompilation();
        if (!"==".equals(selector)) {
            return null;
        }
        return ProtosBytecodeRootNode.AdmitsStandardLongMatch.sharedCanonicalCall(
                ProtosObjectValue.rootObject().readLocalSlot(selector).orElse(null));
    }

    /*
     * Specialization time only: whether, under this Prelude, the FROZEN local
     * SmallInteger binding selects a prototype whose chain for every given
     * selector is valid, entirely FROZEN and selects the standard operator.
     * Nothing is invoked. FROZEN owners never change their slots, parents or
     * Shapes, so a positive answer stays exact for this Prelude identity; any
     * selection that cannot be proven answers false and leaves the decision
     * to the dynamic entries.
     */
    @TruffleBoundary
    static boolean frozenStandardLongOperators(ProtosPrelude prelude, String... selectors) {
        return frozenStandardOperators(prelude, SMALL_INTEGER_BINDING, selectors);
    }

    /*
     * Specialization time only: as frozenStandardLongOperators, for the
     * prototype selected by the FROZEN local binding {@code bindingName}
     * (SmallInteger or Float), classified with a receiver of that family.
     */
    @TruffleBoundary
    static boolean frozenStandardOperators(
            ProtosPrelude prelude, String bindingName, String... selectors) {
        if (!hasPrimitiveProofBindings(prelude, FLOAT_BINDING.equals(bindingName))) {
            return false;
        }
        Object sample = FLOAT_BINDING.equals(bindingName) ? (Object) 0.0d : (Object) 0L;
        ProtosValueLookup.StructuralSelection binding =
                selectBinding(prelude, bindingName);
        ProtosObjectValue prototype = frozenBoundPrototype(binding);
        if (prototype == null) {
            return false;
        }
        for (String selector : selectors) {
            ProtosValueLookup.StructuralSelection selection = selectNumeric(prototype, selector);
            if (selection == null || !selection.isValid() || !selection.allOwnersFrozen()) {
                return false;
            }
            if (!standard(selector, sample, selection.read(), selection.home(), prelude)) {
                return false;
            }
        }
        return true;
    }

    /*
     * Installation only: the owner-free FROZEN chain of a SmallInteger operator, when the
     * frozenStandardLongOperators proof holds for it under this Prelude; null otherwise.
     */
    @TruffleBoundary
    static ProtosValueLookup.StructuralSelection sharedFrozenLongOperator(
            ProtosPrelude prelude, String selector) {
        if (!frozenStandardLongOperators(prelude, selector)) {
            return null;
        }
        return selectNumeric(
                        frozenBoundPrototype(selectBinding(prelude, SMALL_INTEGER_BINDING)), selector)
                .withoutOwners();
    }

    /* Installation only: the owner-free FROZEN SmallInteger binding, or null. */
    @TruffleBoundary
    static ProtosValueLookup.StructuralSelection sharedFrozenLongBinding(ProtosPrelude prelude) {
        ProtosValueLookup.StructuralSelection binding = selectBinding(prelude, SMALL_INTEGER_BINDING);
        return binding != null && binding.allOwnersFrozen() ? binding.withoutOwners() : null;
    }

    /*
     * The frozenStandardLongOperators obligation of one operator on actual objects: the actual
     * Prelude's SmallInteger binding and the operator chain match their FROZEN installation
     * Shapes, and the actual selected value at its actual owner is the standard operator.
     */
    static boolean liveFrozenLongOperator(
            ProtosPrelude prelude,
            ProtosValueLookup.StructuralSelection binding,
            ProtosValueLookup.StructuralSelection operator,
            String selector) {
        ProtosObjectValue prototype = liveBoundPrototypeOrNull(prelude, binding);
        ProtosObjectValue home =
                prototype == null || operator == null ? null : operator.liveHomeOrNull(prototype);
        return home != null && standardLive(selector, 0L, operator.readFrom(home), home, prelude, null);
    }

    /* The complete selection, observed without invoking anything. */
    @TruffleBoundary
    static boolean selectStandard(String selector, Object receiver, ProtosPrelude prelude) {
        return ProtosValueLookup.lookup(receiver, selector, prelude)
                .map(found -> standard(selector, receiver, found.value(), found.home(), prelude))
                .orElse(false);
    }
}
