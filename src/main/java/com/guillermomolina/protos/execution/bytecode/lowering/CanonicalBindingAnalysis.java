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

import com.guillermomolina.protos.semantic.ast.CanonicalAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalMultipleCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalObject;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * PLAT036 Candidate D, Slice 1 immutable result of one {@link
 * CanonicalBindingAnalyzer} run: the discovered {@link CanonicalLexicalScope}
 * tree plus every reference/declaration site's binding metadata for the
 * analyzed canonical subtree.
 *
 * <p>All node-keyed lookups use identity, never the canonical AST records'
 * generated structural {@code equals}/{@code hashCode}, because two
 * structurally identical nodes at different source positions (or two
 * genuinely distinct occurrences) must never be conflated. Callers must key
 * by the exact canonical AST node instance obtained from the same
 * compilation.
 */
final class CanonicalBindingAnalysis {
    private final CanonicalLexicalScope topScope;
    private final Map<CanonicalClosure, CanonicalLexicalScope> closureScopes;
    private final Map<CanonicalObject, CanonicalLexicalScope> objectScopes;
    private final Map<CanonicalLookup, CanonicalBindingResolution> lookupResolutions;
    private final Map<CanonicalAssign, CanonicalBindingResolution> assignResolutions;
    private final Map<CanonicalCreate, CanonicalBindingIdentity> createIdentities;
    private final Map<CanonicalMultipleCreate, List<CanonicalBindingIdentity>> multipleCreateIdentities;
    private final Map<CanonicalParameter, CanonicalBindingIdentity> parameterIdentities;
    private final Map<CanonicalLookup, LexicalAccess> lookupAccesses;
    private final Map<CanonicalAssign, LexicalAccess> assignAccesses;
    private final Set<Object> presenceCheckedCreates;
    private final Map<CanonicalLookup, CanonicalLexicalScope> lookupSites;
    private final Map<CanonicalAssign, CanonicalLexicalScope> assignSites;
    private final Map<CanonicalLookup, CanonicalBindingResolution.CapturedResolved> enclosingBindings;

    /**
     * I115-S1c-L: how a bare read or assignment site accesses its binding at
     * run time, decided once after the complete analysis walk from the site's
     * static resolution and the final per-scope facts. It is a property of
     * the site's physical access, never a second semantic resolution: the
     * {@link CanonicalBindingResolution} remains the binding identity.
     */
    enum LexicalAccess {
        /**
         * The owner's binding is the actual nearest binding and is PRESENT
         * whenever the site executes: an established binding whose owner's
         * Context can never be observed, reached through no scope whose
         * Context can be observed. The site accesses the physical storage
         * directly ({@code LoadLocal}/{@code StoreLocal}, the plain cell
         * operations, or the module {@code ReadGlobal}/{@code WriteGlobal},
         * which observe module membership themselves).
         */
        DIRECT,
        /**
         * The owner's binding is the nearest possible binding, but it may be
         * ABSENT at run time (a {@code Candidate}, or a binding of a scope
         * whose Context can be observed): the site accesses the physical
         * storage while it is PRESENT and otherwise continues with live
         * lexical selection.
         */
        PRESENCE_CHECKED,
        /**
         * The actual nearest binding is not proven by any physical binding
         * identity (a {@code Dynamic} name, or a scope between the site and
         * the owner whose Context can be observed and may hold a dynamically
         * created nearer binding): the site uses live lexical selection.
         */
        SELECTED
    }

    CanonicalBindingAnalysis(
            CanonicalLexicalScope topScope,
            Map<CanonicalClosure, CanonicalLexicalScope> closureScopes,
            Map<CanonicalObject, CanonicalLexicalScope> objectScopes,
            Map<CanonicalLookup, CanonicalBindingResolution> lookupResolutions,
            Map<CanonicalAssign, CanonicalBindingResolution> assignResolutions,
            Map<CanonicalCreate, CanonicalBindingIdentity> createIdentities,
            Map<CanonicalMultipleCreate, List<CanonicalBindingIdentity>> multipleCreateIdentities,
            Map<CanonicalParameter, CanonicalBindingIdentity> parameterIdentities,
            Map<CanonicalLookup, LexicalAccess> lookupAccesses,
            Map<CanonicalAssign, LexicalAccess> assignAccesses,
            Set<Object> presenceCheckedCreates,
            Map<CanonicalLookup, CanonicalLexicalScope> lookupSites,
            Map<CanonicalAssign, CanonicalLexicalScope> assignSites,
            Map<CanonicalLookup, CanonicalBindingResolution.CapturedResolved> enclosingBindings) {
        this.topScope = Objects.requireNonNull(topScope, "topScope");
        this.closureScopes = copyOfIdentity(closureScopes);
        this.objectScopes = copyOfIdentity(objectScopes);
        this.lookupResolutions = copyOfIdentity(lookupResolutions);
        this.assignResolutions = copyOfIdentity(assignResolutions);
        this.createIdentities = copyOfIdentity(createIdentities);
        this.multipleCreateIdentities = copyOfIdentity(multipleCreateIdentities);
        this.parameterIdentities = copyOfIdentity(parameterIdentities);
        this.lookupAccesses = copyOfIdentity(lookupAccesses);
        this.assignAccesses = copyOfIdentity(assignAccesses);
        Set<Object> checked = Collections.newSetFromMap(new IdentityHashMap<>());
        checked.addAll(Objects.requireNonNull(presenceCheckedCreates, "presenceCheckedCreates"));
        this.presenceCheckedCreates = Collections.unmodifiableSet(checked);
        this.lookupSites = copyOfIdentity(lookupSites);
        this.assignSites = copyOfIdentity(assignSites);
        this.enclosingBindings = copyOfIdentity(enclosingBindings);
    }

    /**
     * The enclosing Closure or module binding a member read of an object body
     * selects while the member is ABSENT, or {@code null} when that binding is
     * not proven established and nearest, and the read uses live lexical
     * selection. A name no enclosing scope declares yields its possible module
     * binding, which may be ABSENT and is not among the declared names of the
     * module scope.
     */
    CanonicalBindingResolution.CapturedResolved enclosingBindingOrNull(CanonicalLookup lookup) {
        return enclosingBindings.get(lookup);
    }

    /* I115-S1c-L: the scope of each bare read site (rematerialization). */
    Map<CanonicalLookup, CanonicalLexicalScope> lookupSiteScopes() {
        return lookupSites;
    }

    /* I115-S1c-L: the scope of each bare assignment site (rematerialization). */
    Map<CanonicalAssign, CanonicalLexicalScope> assignSiteScopes() {
        return assignSites;
    }

    private static <K, V> Map<K, V> copyOfIdentity(Map<K, V> source) {
        Objects.requireNonNull(source, "source");
        return Collections.unmodifiableMap(new IdentityHashMap<>(source));
    }

    /*
     * I095-B1: an activation-transparent inline body cannot
     * contain lexical binding sites belonging to the callback.
     * Analyze the callback in isolation; do not accidentally
     * include sites belonging to its enclosing module/root.
     *
     * This is a conservative whole-block eligibility proof,
     * not a classification of expression or message types.
     */
    /*
     * I095-B4: this callback may read the direct enclosing root
     * without its own physical activation only when every lookup
     * is statically captured from that exact root, at depth one.
     *
     * The isolated analysis supplies precisely this callback's
     * lookup sites. The enclosing whole-tree analysis supplies
     * their real lexical owners.
     *
     * Dynamic reads are admitted (live selection by name). All writes,
     * creations, parameters and unproven resolutions keep the Closure.
     */
    boolean admitsDirectParentCaptures(
            CanonicalBindingAnalysis enclosing,
            CanonicalLexicalScope parentScope,
            java.util.Set<String> parentFrameNames,
            boolean parentHasFrameLayout,
            java.util.Set<CanonicalLexicalScope> inlineRegions) {
        if (!createIdentities.isEmpty()
                || !multipleCreateIdentities.isEmpty()
                || !parameterIdentities.isEmpty()) {
            return false;
        }

        if (lookupResolutions.isEmpty()
                && assignResolutions.isEmpty()) {
            return true;
        }

        if (enclosing == null || parentScope == null) {
            return false;
        }

        /*
         * A Dynamic read is a live lexical selection by name from the
         * executing activation. The eliminated callback activation declares
         * no binding of that name and cannot be observed, so the selection
         * from the physical parent selects the same binding. Such a read
         * uses no parent storage, so a body made only of Dynamic reads needs
         * no parent frame layout when that parent is a Closure activation.
         * A module-level callback keeps its own root.
         */
        if (parentScope.kind() == CanonicalLexicalScope.Kind.CLOSURE
                && assignResolutions.isEmpty()
                && lookupResolutions.keySet().stream().allMatch(
                        lookup -> enclosing.resolutionOf(lookup).orElse(null)
                                instanceof CanonicalBindingResolution.Dynamic)) {
            return true;
        }

        // Module bindings live in their Context, not the parent's frame.
        // Each remaining access must still prove its lexical owner and depth.

        for (CanonicalLookup lookup : lookupResolutions.keySet()) {
            CanonicalBindingResolution resolution =
                    enclosing.resolutionOf(lookup).orElse(null);

            if (resolution instanceof CanonicalBindingResolution.Dynamic) {
                continue;
            }
            if (resolution instanceof CanonicalBindingResolution.Candidate candidate
                    && admittedInlineCandidateRead(candidate, parentScope)) {
                // The physical parent performs the regular presence-aware
                // named lexical lookup. Never claim that Candidate is PRESENT.
                continue;
            }

            if (!(resolution
                    instanceof CanonicalBindingResolution.CapturedResolved
                            captured)) {
                return false;
            }

            if (admittedInlineGlobalAccess(captured, parentScope, inlineRegions.size())
                    || admittedInlineCarriedCell(captured, parentScope, inlineRegions.size())) {
                // The callback is removed physically: the enclosing root's
                // global read uses the same lexical owner at depth minus one.
                continue;
            }
            if (!directParentCapture(
                    resolution, parentScope, parentFrameNames)
                    && !inlineRegionRead(enclosing, lookup, captured, inlineRegions)) {
                return false;
            }
        }

        for (CanonicalAssign assign : assignResolutions.keySet()) {
            if (assign.target().isPresent()) {
                return false;
            }

            CanonicalBindingResolution resolution =
                    enclosing.resolutionOf(assign).orElse(null);

            if (!(resolution
                    instanceof CanonicalBindingResolution.CapturedResolved
                            captured)) {
                return false;
            }

            if (!admittedInlineGlobalAccess(captured, parentScope, inlineRegions.size())
                    && !admittedInlineCarriedCell(captured, parentScope, inlineRegions.size())
                    && !directParentCapture(
                            resolution, parentScope, parentFrameNames)
                    && !inlineRegionWrite(enclosing, assign, captured, inlineRegions)) {
                return false;
            }
        }

        return true;
    }

    /**
     * I095-B6b: a callback with its own local bindings may also reference
     * statically established names owned by its immediate physical parent.
     * Isolated analysis supplies callback-owned identities; enclosing analysis
     * supplies the exact capture owner. Neither name spelling nor a candidate
     * binding is sufficient evidence for the parent route.
     *
     * <p>The isolated analysis also contains the sites of Closures nested in
     * the callback. A site of such a descendant that reaches a binding owned
     * by this callback is a captured resolution in isolation, although the
     * descendant is admitted only when it runs inline in the same physical
     * root (the caller's recursive admission proves it). It is admitted as a
     * region access only when the whole-tree analysis resolves it to the
     * exact same owner, {@code ownWholeTreeScope}, with DIRECT access; an
     * assignment additionally needs a bare destination.
     */
    boolean admitsOwnBindingsAndDirectParentCaptures(
            CanonicalBindingAnalysis enclosing,
            CanonicalLexicalScope ownScope,
            CanonicalLexicalScope ownWholeTreeScope,
            CanonicalLexicalScope parentScope,
            java.util.Set<String> parentFrameNames,
            boolean parentHasFrameLayout,
            java.util.Set<CanonicalLexicalScope> inlineRegions) {
        if (enclosing == null
                || ownScope == null
                || parentScope == null
                || !parentHasFrameLayout
                || !ownsInlineMultipleCreations(ownScope)
                || parameterIdentities.values().stream()
                        .anyMatch(identity -> identity.owner() == ownScope)) {
            return false;
        }

        for (CanonicalBindingIdentity identity : createIdentities.values()) {
            if (identity.owner() != ownScope
                    && identity.owner().kind()
                            != CanonicalLexicalScope.Kind.CLOSURE) {
                return false;
            }
        }

        for (var entry : lookupResolutions.entrySet()) {
            CanonicalBindingResolution local = entry.getValue();
            if (local instanceof CanonicalBindingResolution.Resolved resolved
                    && resolved.identity().owner() == ownScope) {
                continue;
            }
            CanonicalBindingResolution parent =
                    enclosing.resolutionOf(entry.getKey()).orElse(null);
            if (descendantAccessOfSubtreeBinding(
                            enclosing, local, parent, ownScope, ownWholeTreeScope)
                    && enclosing.accessOf(entry.getKey()) == LexicalAccess.DIRECT) {
                continue;
            }
            if (parent instanceof CanonicalBindingResolution.Dynamic) {
                // Live selection by name, as in admitsDirectParentCaptures.
                continue;
            }
            if (parent instanceof CanonicalBindingResolution.Candidate candidate
                    && admittedInlineCandidateRead(candidate, parentScope)) {
                continue;
            }
            int siteRegionCount = inlineRegionCountAt(
                    enclosing.lookupSites.get(entry.getKey()),
                    ownWholeTreeScope,
                    inlineRegions.size());
            if (siteRegionCount < 0) {
                return false;
            }
            if (!(parent instanceof CanonicalBindingResolution.CapturedResolved captured)
                    || (!admittedInlineGlobalAccess(captured, parentScope, siteRegionCount)
                            && !admittedInlineCarriedCell(captured, parentScope, siteRegionCount)
                            && !directParentCapture(
                                    parent, parentScope, parentFrameNames)
                            && !inlineRegionRead(enclosing, entry.getKey(), captured, inlineRegions))) {
                return false;
            }
        }

        for (var entry : assignResolutions.entrySet()) {
            CanonicalBindingResolution local = entry.getValue();
            if (local instanceof CanonicalBindingResolution.Resolved resolved
                    && resolved.identity().owner() == ownScope) {
                continue;
            }
            CanonicalBindingResolution parent =
                    enclosing.resolutionOf(entry.getKey()).orElse(null);
            if (entry.getKey().target().isEmpty()
                    && descendantAccessOfSubtreeBinding(
                            enclosing, local, parent, ownScope, ownWholeTreeScope)
                    && enclosing.accessOf(entry.getKey()) == LexicalAccess.DIRECT) {
                continue;
            }
            int siteRegionCount = inlineRegionCountAt(
                    enclosing.assignSites.get(entry.getKey()),
                    ownWholeTreeScope,
                    inlineRegions.size());
            if (siteRegionCount < 0) {
                return false;
            }
            if (!(parent instanceof CanonicalBindingResolution.CapturedResolved captured)
                    || (!admittedInlineGlobalAccess(captured, parentScope, siteRegionCount)
                            && !admittedInlineCarriedCell(captured, parentScope, siteRegionCount)
                            && !directParentCapture(
                                    parent, parentScope, parentFrameNames)
                            && !inlineRegionWrite(enclosing, entry.getKey(), captured, inlineRegions))) {
                return false;
            }
        }
        return true;
    }

    /*
     * Match a binding inside the callback subtree to the same lexical
     * owner in the enclosing analysis. A nested Closure's own bindings
     * remain its own, independently of the physical root that executes it.
     */
    private boolean descendantAccessOfSubtreeBinding(
            CanonicalBindingAnalysis enclosing,
            CanonicalBindingResolution local,
            CanonicalBindingResolution parent,
            CanonicalLexicalScope ownScope,
            CanonicalLexicalScope ownWholeTreeScope) {
        if (ownWholeTreeScope == null) {
            return false;
        }

        boolean sameResolution =
                (local instanceof CanonicalBindingResolution.Resolved
                        && parent instanceof CanonicalBindingResolution.Resolved)
                || (local instanceof CanonicalBindingResolution.CapturedResolved isolated
                        && parent instanceof CanonicalBindingResolution.CapturedResolved wholeTree
                        && isolated.lexicalDepth() == wholeTree.lexicalDepth());

        if (!sameResolution) {
            return false;
        }

        CanonicalBindingIdentity isolated = local.staticIdentityOrNull();
        CanonicalBindingIdentity wholeTree = parent.staticIdentityOrNull();

        if (isolated == null || wholeTree == null) {
            return false;
        }

        CanonicalLexicalScope owner = isolated.owner();
        CanonicalLexicalScope wholeTreeOwner = null;

        if (owner == ownScope) {
            wholeTreeOwner = ownWholeTreeScope;
        } else {
            for (var entry : closureScopes.entrySet()) {
                if (entry.getValue() == owner) {
                    wholeTreeOwner =
                            enclosing.scopeOf(entry.getKey()).orElse(null);
                    break;
                }
            }
        }

        return wholeTreeOwner != null
                && wholeTree.owner() == wholeTreeOwner
                && wholeTreeOwner.declaresName(isolated.name())
                && wholeTree == wholeTreeOwner.identity(isolated.name());
    }

    /*
     * A descendant reference crosses the enclosing inline regions
     * of the callback and every intervening nested callback region.
     * Count those regions from the exact lexical site, without
     * changing its resolved binding or its access classification.
     */
    private static int inlineRegionCountAt(
            CanonicalLexicalScope site,
            CanonicalLexicalScope ownScope,
            int enclosingRegionCount) {
        if (site == null || ownScope == null) {
            return -1;
        }

        int count = enclosingRegionCount;
        CanonicalLexicalScope current = site;

        while (current != ownScope) {
            if (current == null
                    || current.kind() != CanonicalLexicalScope.Kind.CLOSURE) {
                return -1;
            }
            count++;
            current = current.lexicalParent();
        }

        return count;
    }

    /** Multiple targets use owned locals without observable structural mutation. */
    private boolean ownsInlineMultipleCreations(CanonicalLexicalScope scope) {
        for (List<CanonicalBindingIdentity> identities : multipleCreateIdentities.values()) {
            for (CanonicalBindingIdentity identity : identities) {
                if (identity.owner() != scope) {
                    if (identity.owner().kind()
                            != CanonicalLexicalScope.Kind.CLOSURE) {
                        return false;
                    }
                    continue;
                }
                if (scope.observesContext()
                        || storageOf(identity) != CanonicalLexicalScope.Storage.LOCAL) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The parameterized counterpart of {@link
     * #admitsOwnBindingsAndDirectParentCaptures} for a callback whose
     * activation is eliminated while its caller iterates: every parameter
     * and every creation of this isolated analysis is a LOCAL binding owned
     * by {@code ownScope}; every other read or assignment is proven to reach
     * the immediate physical parent (or a module declaration, for a read)
     * by the enclosing analysis. Name spelling is never evidence.
     */
    boolean admitsParameterBindingsAndDirectParentCaptures(
            CanonicalBindingAnalysis enclosing,
            CanonicalLexicalScope ownScope,
            CanonicalLexicalScope parentScope,
            java.util.Set<String> parentFrameNames,
            boolean parentHasFrameLayout,
            java.util.Set<CanonicalLexicalScope> inlineRegions) {
        if (ownScope == null
                || parameterIdentities.isEmpty()
                || !ownsInlineMultipleCreations(ownScope)) {
            return false;
        }
        // A captured parameter lives in the invocation's scope frame.
        for (CanonicalBindingIdentity identity : parameterIdentities.values()) {
            if (identity.owner() != ownScope) {
                return false;
            }
        }
        // A captured creation lives in the invocation's scope frame.
        for (CanonicalBindingIdentity identity : createIdentities.values()) {
            if (identity.owner() != ownScope) {
                return false;
            }
        }
        boolean parentProvable =
                enclosing != null && parentScope != null && parentHasFrameLayout;

        for (var entry : lookupResolutions.entrySet()) {
            if (entry.getValue() instanceof CanonicalBindingResolution.Resolved resolved
                    && resolved.identity().owner() == ownScope) {
                continue;
            }
            if (enclosing != null
                    && parentScope != null
                    && parentScope.kind() == CanonicalLexicalScope.Kind.CLOSURE
                    && enclosing.resolutionOf(entry.getKey()).orElse(null)
                            instanceof CanonicalBindingResolution.Dynamic) {
                // Live selection by name, as in admitsDirectParentCaptures:
                // it uses no storage of the parent, so no frame layout either.
                continue;
            }
            if (!parentProvable) {
                return false;
            }
            CanonicalBindingResolution parent =
                    enclosing.resolutionOf(entry.getKey()).orElse(null);
            if (parent instanceof CanonicalBindingResolution.Candidate candidate
                    && admittedInlineCandidateRead(candidate, parentScope)) {
                continue;
            }
            if (!(parent instanceof CanonicalBindingResolution.CapturedResolved captured)
                    || (!admittedInlineGlobalAccess(captured, parentScope, inlineRegions.size())
                            && !admittedInlineCarriedCell(captured, parentScope, inlineRegions.size())
                            && !directParentCapture(
                                    parent, parentScope, parentFrameNames)
                            && !inlineRegionRead(enclosing, entry.getKey(), captured, inlineRegions))) {
                return false;
            }
        }

        for (var entry : assignResolutions.entrySet()) {
            if (entry.getKey().target().isPresent()) {
                return false;
            }
            if (entry.getValue() instanceof CanonicalBindingResolution.Resolved resolved
                    && resolved.identity().owner() == ownScope) {
                continue;
            }
            CanonicalBindingResolution parent =
                    enclosing.resolutionOf(entry.getKey()).orElse(null);
            if (!parentProvable
                    || !(parent instanceof CanonicalBindingResolution.CapturedResolved captured)
                    || (!admittedInlineCarriedCell(captured, parentScope, inlineRegions.size())
                            && !directParentCapture(
                                    parent, parentScope, parentFrameNames)
                            && !inlineRegionWrite(
                                    enclosing, entry.getKey(), captured, inlineRegions))) {
                return false;
            }
        }
        return true;
    }

    /**
     * An inline callback may access a module binding only when its exact
     * lexical owner is proven on the physical parent's outward chain. The
     * site may lie in {@code inlineRegionCount} enclosing inline regions of
     * the physical root, each exactly one lexical hop that the root does not
     * have, so its lexical depth must equal the parent's depth plus that
     * count. Reads and writes retain their existing global operations.
     */
    static boolean admittedInlineGlobalAccess(
            CanonicalBindingResolution.CapturedResolved captured,
            CanonicalLexicalScope parentScope,
            int inlineRegionCount) {
        if (parentScope == null
                || captured.identity().owner().kind() != CanonicalLexicalScope.Kind.ROOT
                || captured.lexicalDepth() < 1) {
            return false;
        }
        int depth = 1;
        for (CanonicalLexicalScope current = parentScope;
                current != null;
                current = current.outwardScope(), depth++) {
            if (current == captured.identity().owner()) {
                return captured.lexicalDepth() == depth + inlineRegionCount;
            }
        }
        return false;
    }

    /**
     * A callback eliminated into its physical parent may reach a binding
     * owned by an outer Closure when the parent already transports that
     * exact binding as a free cell. The captured identity and CELL storage
     * must agree, and the original lexical depth must equal the parent's
     * depth plus the {@code inlineRegionCount} enclosing inline regions of
     * the parent that lie between the site and the parent.
     */
    private static boolean admittedInlineCarriedCell(
            CanonicalBindingResolution.CapturedResolved captured,
            CanonicalLexicalScope parentScope,
            int inlineRegionCount) {
        CanonicalBindingIdentity identity = captured.identity();

        if (parentScope == null
                || parentScope.kind() != CanonicalLexicalScope.Kind.CLOSURE
                || storageOf(identity) != CanonicalLexicalScope.Storage.CELL
                || parentScope.freeCellIndex(identity) < 0) {
            return false;
        }

        long depth = 1L;

        for (CanonicalLexicalScope current = parentScope;
                current != null;
                current = current.outwardScope(), depth++) {
            if (current == identity.owner()) {
                return captured.lexicalDepth() == depth + inlineRegionCount;
            }
        }

        return false;
    }

    /**
     * I115: exact identity/depth proof for a Candidate read whose Closure
     * activation is eliminated. Candidate is NOT a PRESENT proof. The
     * physical enclosing root must execute the ordinary named lexical read
     * so runtime presence, shadowing and dynamic lookup remain authoritative.
     *
     * Depth is counted from the original callback: the physical parent's
     * depth to the owner is one less. Writes are intentionally excluded.
     */
    static boolean admittedInlineCandidateRead(
            CanonicalBindingResolution.Candidate candidate,
            CanonicalLexicalScope parentScope) {
        if (parentScope == null || candidate.lexicalDepth() < 1) {
            return false;
        }
        int depth = 1;
        for (CanonicalLexicalScope current = parentScope;
                current != null;
                current = current.outwardScope(), depth++) {
            if (current == candidate.identity().owner()) {
                return candidate.lexicalDepth() == depth
                        && current.declaresName(candidate.identity().name());
            }
        }
        return false;
    }

    /**
     * Whether every name this isolated Closure analysis does not resolve
     * itself is, under {@code enclosing}, unresolved, owned by {@code
     * rootScope} or owned by a module scope. Such a Closure, lowered
     * standalone, selects each of those names by name: the root's bindings
     * through its frame-backed view, module bindings through the module
     * Context. A binding of any other scope (for instance of an inline
     * region that has no place in the root's frame layout) is not reachable
     * that way.
     */
    boolean freeNamesSelectableFrom(
            CanonicalBindingAnalysis enclosing, CanonicalLexicalScope rootScope) {
        if (enclosing == null || rootScope == null) {
            return false;
        }
        for (var entry : lookupResolutions.entrySet()) {
            if (entry.getValue() instanceof CanonicalBindingResolution.Dynamic
                    && !selectableFrom(
                            enclosing.resolutionOf(entry.getKey()).orElse(null), rootScope)) {
                return false;
            }
        }
        for (var entry : assignResolutions.entrySet()) {
            if (entry.getValue() instanceof CanonicalBindingResolution.Dynamic
                    && !selectableFrom(
                            enclosing.resolutionOf(entry.getKey()).orElse(null), rootScope)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether this isolated Closure analysis, lowered as an ordinary nested
     * Closure of {@code rootScope}, reaches every name it does not resolve
     * itself. Each such name is either selectable by name as in {@link
     * #freeNamesSelectableFrom}, or is one of the exact CELL identities in
     * {@code transportedCells} that the creation installs explicitly in the
     * new Closure. This is not a claim that a transported cell is
     * selectable by name.
     */
    boolean freeNamesReachableWithTransportedCells(
            CanonicalBindingAnalysis enclosing,
            CanonicalLexicalScope rootScope,
            List<CanonicalBindingIdentity> transportedCells) {
        if (enclosing == null || rootScope == null) {
            return false;
        }
        for (var entry : lookupResolutions.entrySet()) {
            if (entry.getValue() instanceof CanonicalBindingResolution.Dynamic
                    && !reachableWithTransportedCells(
                            enclosing.resolutionOf(entry.getKey()).orElse(null),
                            rootScope, transportedCells)) {
                return false;
            }
        }
        for (var entry : assignResolutions.entrySet()) {
            if (entry.getValue() instanceof CanonicalBindingResolution.Dynamic
                    && !reachableWithTransportedCells(
                            enclosing.resolutionOf(entry.getKey()).orElse(null),
                            rootScope, transportedCells)) {
                return false;
            }
        }
        return true;
    }

    private static boolean reachableWithTransportedCells(
            CanonicalBindingResolution resolution,
            CanonicalLexicalScope rootScope,
            List<CanonicalBindingIdentity> transportedCells) {
        if (selectableFrom(resolution, rootScope)) {
            return true;
        }
        CanonicalBindingIdentity identity = resolution.staticIdentityOrNull();
        return storageOf(identity) == CanonicalLexicalScope.Storage.CELL
                && transportedCells.contains(identity);
    }

    private static boolean selectableFrom(
            CanonicalBindingResolution resolution, CanonicalLexicalScope rootScope) {
        CanonicalBindingIdentity identity =
                resolution == null ? null : resolution.staticIdentityOrNull();
        return identity == null
                || identity.owner() == rootScope
                || identity.owner().kind() == CanonicalLexicalScope.Kind.ROOT;
    }

    /**
     * Whether a read or bare assignment of this isolated analysis reaches,
     * under {@code enclosing}, a binding owned by one of {@code owners}.
     */
    boolean reachesBindingOwnedByAnyOf(
            CanonicalBindingAnalysis enclosing,
            java.util.Set<CanonicalLexicalScope> owners) {
        if (enclosing == null || owners.isEmpty()) {
            return false;
        }
        for (CanonicalLookup lookup : lookupResolutions.keySet()) {
            if (ownedByAnyOf(enclosing.resolutionOf(lookup).orElse(null), owners)) {
                return true;
            }
        }
        for (CanonicalAssign assign : assignResolutions.keySet()) {
            if (ownedByAnyOf(enclosing.resolutionOf(assign).orElse(null), owners)) {
                return true;
            }
        }
        return false;
    }

    private static boolean ownedByAnyOf(
            CanonicalBindingResolution resolution,
            java.util.Set<CanonicalLexicalScope> owners) {
        CanonicalBindingIdentity identity =
                resolution == null ? null : resolution.staticIdentityOrNull();
        return identity != null && owners.contains(identity.owner());
    }

    /*
     * A read of a binding owned by an enclosing inline region of the same
     * physical root: the region keeps its own bindings in BytecodeLocals of
     * that root, which the nested region reaches by the exact lexical
     * identity. The binding must be provably PRESENT: an absent region
     * local would continue live selection from the physical root, and a
     * site that needs live selection by name cannot see region locals.
     */
    private static boolean inlineRegionRead(
            CanonicalBindingAnalysis enclosing,
            CanonicalLookup lookup,
            CanonicalBindingResolution.CapturedResolved captured,
            java.util.Set<CanonicalLexicalScope> inlineRegions) {
        return inlineRegions.contains(captured.identity().owner())
                && enclosing.accessOf(lookup) == LexicalAccess.DIRECT;
    }

    /*
     * A bare assignment to a binding owned by an enclosing inline region of
     * the same physical root, whose destination is provably PRESENT.
     */
    private static boolean inlineRegionWrite(
            CanonicalBindingAnalysis enclosing,
            CanonicalAssign assign,
            CanonicalBindingResolution.CapturedResolved captured,
            java.util.Set<CanonicalLexicalScope> inlineRegions) {
        return assign.target().isEmpty()
                && inlineRegions.contains(captured.identity().owner())
                && enclosing.accessOf(assign) == LexicalAccess.DIRECT;
    }

    /*
     * A capture owned by the physical parent root at any lexical depth. The
     * admission is evaluated against that root only while every Closure
     * between the reference and the owner is itself emitted inline in the
     * root (a Closure that is not inline is lowered as its own root, whose
     * scope is then the parent scope), so each eliminated activation removes
     * one lexical hop and the access becomes a local or cell access of the
     * root. A nested Closure that is materialized instead captures the
     * binding as a cell, which the root reaches through the same cell local.
     */
    private static boolean directParentCapture(
            CanonicalBindingResolution resolution,
            CanonicalLexicalScope parentScope,
            java.util.Set<String> parentFrameNames) {
        return resolution
                        instanceof CanonicalBindingResolution.CapturedResolved captured
                && captured.identity().owner() == parentScope
                && (parentScope.kind() == CanonicalLexicalScope.Kind.ROOT
                        ? captured.lexicalDepth() == 1
                        : parentFrameNames.contains(captured.identity().name()));
    }

    int lexicalCreateSiteCount(CanonicalLexicalScope owner) {
        return Math.toIntExact(createIdentities.values().stream()
                .filter(identity -> identity.owner() == owner)
                .count());
    }

    CanonicalLexicalScope topScope() {
        return topScope;
    }

    Optional<CanonicalLexicalScope> scopeOf(CanonicalClosure closure) {
        return Optional.ofNullable(closureScopes.get(closure));
    }

    Optional<CanonicalLexicalScope> scopeOf(CanonicalObject object) {
        return Optional.ofNullable(objectScopes.get(object));
    }

    Optional<CanonicalBindingResolution> resolutionOf(CanonicalLookup lookup) {
        return Optional.ofNullable(lookupResolutions.get(lookup));
    }

    Optional<CanonicalBindingResolution> resolutionOf(CanonicalAssign assign) {
        return Optional.ofNullable(assignResolutions.get(assign));
    }

    Optional<CanonicalBindingIdentity> identityOf(CanonicalCreate create) {
        return Optional.ofNullable(createIdentities.get(create));
    }

    Optional<List<CanonicalBindingIdentity>> identitiesOf(CanonicalMultipleCreate create) {
        return Optional.ofNullable(multipleCreateIdentities.get(create));
    }

    Optional<CanonicalBindingIdentity> identityOf(CanonicalParameter parameter) {
        return Optional.ofNullable(parameterIdentities.get(parameter));
    }

    /**
     * I115-S1c-L: the run-time access of a bare read site of this analysis.
     * Every analyzed site has a recorded decision; a missing one is an
     * internal invariant failure, never an implicit {@code DIRECT} proof.
     */
    LexicalAccess accessOf(CanonicalLookup lookup) {
        return requireAccess(lookupAccesses.get(lookup), lookup.name());
    }

    /** I115-S1c-L: the run-time access of a bare assignment's destination. */
    LexicalAccess accessOf(CanonicalAssign assign) {
        return requireAccess(assignAccesses.get(assign), assign.name());
    }

    private static LexicalAccess requireAccess(LexicalAccess access, String name) {
        if (access == null) {
            throw new IllegalStateException(
                    "I115-S1c-L: lexical site without a recorded run-time access: " + name);
        }
        return access;
    }

    /**
     * I115-S1c-L: whether a target-less creation of a Closure-owned binding
     * may find its binding PRESENT or its Context CLOSED/FROZEN at run time
     * (the scope's Context may be observed, or the same scope already
     * established the name earlier), so it must apply the ordinary {@code :}
     * creation rules instead of storing directly. Normatively every
     * creation applies those rules; the direct store elsewhere is only the
     * proven-equivalent fast path, except for creations inside contextual
     * control operands, which are withheld as a known unresolved
     * implementation divergence (I115-S1c-D, see CanonicalBindingAnalyzer).
     */
    boolean requiresPresenceCheckedCreation(CanonicalCreate create) {
        return presenceCheckedCreates.contains(create);
    }

    /** I115-S1c-L: the multiple-creation counterpart of {@link #requiresPresenceCheckedCreation}. */
    boolean requiresPresenceCheckedCreation(CanonicalMultipleCreate create) {
        return presenceCheckedCreates.contains(create);
    }

    /** I115: the lowering-time storage of {@code identity}. */
    static CanonicalLexicalScope.Storage storageOf(CanonicalBindingIdentity identity) {
        return identity.owner().storageOf(identity.name());
    }

    /** I115: the lowering-time storage of {@code name} declared by {@code scope}. */
    static CanonicalLexicalScope.Storage storageOf(CanonicalLexicalScope scope, String name) {
        return scope.storageOf(name);
    }

    /** I115: the ordered names of {@code scope}'s own cell bindings. */
    static List<String> cellNamesOf(CanonicalLexicalScope scope) {
        return scope.cellNamesInDeclarationOrder();
    }

    /** I115: the ordered outer cells a Closure of {@code scope} carries. */
    static List<CanonicalBindingIdentity> freeCellsOf(CanonicalLexicalScope scope) {
        return scope.freeCells();
    }

    /**
     * I068 Slice 5 source/parser rematerialization seam.
     *
     * <p>Canonical AST maps are identity-keyed, so a reparsed Closure cannot
     * reuse this analysis directly. Re-analyze the new Closure normally, then
     * restore only capture sites that this analysis had already proven
     * CapturedResolved. Sites are matched by immutable source coordinates,
     * access kind and binding name.
     *
     * <p>The reconstructed CapturedResolved identity carries only a synthetic
     * copy of the owner's declared-name layout and cell classification. No
     * old AST node, runtime Context, Truffle Frame or Bytecode object becomes
     * semantic Closure state.
     *
     * <p>I115: the storage classification is carried over unchanged. Every
     * reparsed Closure scope receives the free-cell list of the original
     * scope at the same source coordinates, in the same order, with owners
     * remapped to the reparsed scope or to the portable owner copy, so a
     * reparse never changes a captured-cell index or a binding's storage.
     */
    CanonicalBindingAnalysis rematerializeForReparsedClosure(
            CanonicalClosure reparsedDefinition) {
        Objects.requireNonNull(
                reparsedDefinition,
                "reparsedDefinition");

        CanonicalBindingAnalysis reparsed =
                CanonicalBindingAnalyzer.analyzeClosure(
                        reparsedDefinition);

        Map<CapturedSiteKey, CanonicalBindingResolution.CapturedResolved>
                oldCapturedLookups = new java.util.HashMap<>();
        for (Map.Entry<CanonicalLookup, CanonicalBindingResolution> entry
                : lookupResolutions.entrySet()) {
            if (entry.getValue()
                    instanceof CanonicalBindingResolution.CapturedResolved captured) {
                oldCapturedLookups.put(
                        CapturedSiteKey.lookup(entry.getKey()),
                        captured);
            }
        }

        Map<CapturedSiteKey, CanonicalBindingResolution.CapturedResolved>
                oldCapturedAssigns = new java.util.HashMap<>();
        for (Map.Entry<CanonicalAssign, CanonicalBindingResolution> entry
                : assignResolutions.entrySet()) {
            if (entry.getValue()
                    instanceof CanonicalBindingResolution.CapturedResolved captured) {
                oldCapturedAssigns.put(
                        CapturedSiteKey.assign(entry.getKey()),
                        captured);
            }
        }

        IdentityHashMap<CanonicalLookup, CanonicalBindingResolution>
                remappedLookups =
                        new IdentityHashMap<>(
                                reparsed.lookupResolutions);
        IdentityHashMap<CanonicalAssign, CanonicalBindingResolution>
                remappedAssigns =
                        new IdentityHashMap<>(
                                reparsed.assignResolutions);

        IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope>
                portableOwnerLayouts =
                        new IdentityHashMap<>();
        IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope>
                reparsedByOriginal = reparsedScopesByOriginal(reparsed);

        /*
         * I115-S1c-L: a restored CapturedResolved site keeps the access the
         * original whole-tree analysis decided for it, because only that
         * analysis saw every scope between the site and its owner.
         */
        Map<CapturedSiteKey, LexicalAccess> oldLookupAccesses = new java.util.HashMap<>();
        for (CanonicalLookup lookup : lookupResolutions.keySet()) {
            oldLookupAccesses.put(CapturedSiteKey.lookup(lookup), accessOf(lookup));
        }
        Map<CapturedSiteKey, LexicalAccess> oldAssignAccesses = new java.util.HashMap<>();
        for (CanonicalAssign assign : assignResolutions.keySet()) {
            oldAssignAccesses.put(CapturedSiteKey.assign(assign), accessOf(assign));
        }
        IdentityHashMap<CanonicalLookup, LexicalAccess> remappedLookupAccesses =
                new IdentityHashMap<>(reparsed.lookupAccesses);
        Map<CanonicalLookup, CanonicalLexicalScope> reparsedLookupSites = reparsed.lookupSiteScopes();
        Map<CanonicalAssign, CanonicalLexicalScope> reparsedAssignSites = reparsed.assignSiteScopes();
        IdentityHashMap<CanonicalAssign, LexicalAccess> remappedAssignAccesses =
                new IdentityHashMap<>(reparsed.assignAccesses);

        for (CanonicalLookup lookup
                : reparsed.lookupResolutions.keySet()) {
            CanonicalBindingResolution.CapturedResolved previous =
                    oldCapturedLookups.get(
                            CapturedSiteKey.lookup(lookup));
            if (previous != null
                    && !reparsedByOriginal.containsKey(previous.identity().owner())) {
                remappedLookups.put(
                        lookup,
                        portableCapturedResolution(
                                previous,
                                portableOwnerLayouts));
                remappedLookupAccesses.put(
                        lookup,
                        revalidatedCapturedAccess(
                                oldLookupAccesses.get(CapturedSiteKey.lookup(lookup)),
                                previous.identity().owner(),
                                reparsedLookupSites.get(lookup),
                                lookup.name()));
            }
        }

        for (CanonicalAssign assign
                : reparsed.assignResolutions.keySet()) {
            CanonicalBindingResolution.CapturedResolved previous =
                    oldCapturedAssigns.get(
                            CapturedSiteKey.assign(assign));
            if (previous != null
                    && !reparsedByOriginal.containsKey(previous.identity().owner())) {
                remappedAssigns.put(
                        assign,
                        portableCapturedResolution(
                                previous,
                                portableOwnerLayouts));
                remappedAssignAccesses.put(
                        assign,
                        revalidatedCapturedAccess(
                                oldAssignAccesses.get(CapturedSiteKey.assign(assign)),
                                previous.identity().owner(),
                                reparsedAssignSites.get(assign),
                                assign.name()));
            }
        }

        /*
         * An enclosing binding outside the reparsed Closure is restored from
         * this analysis; one inside it was proven again by the reparse.
         */
        Map<CapturedSiteKey, CanonicalBindingResolution.CapturedResolved> oldEnclosingBindings =
                new java.util.HashMap<>();
        for (Map.Entry<CanonicalLookup, CanonicalBindingResolution.CapturedResolved> entry
                : enclosingBindings.entrySet()) {
            oldEnclosingBindings.put(CapturedSiteKey.lookup(entry.getKey()), entry.getValue());
        }
        IdentityHashMap<CanonicalLookup, CanonicalBindingResolution.CapturedResolved> remappedEnclosingBindings =
                new IdentityHashMap<>(reparsed.enclosingBindings);
        for (CanonicalLookup lookup : reparsed.lookupResolutions.keySet()) {
            CanonicalBindingResolution.CapturedResolved previous =
                    oldEnclosingBindings.get(CapturedSiteKey.lookup(lookup));
            if (previous != null && !reparsedByOriginal.containsKey(previous.identity().owner())) {
                remappedEnclosingBindings.put(
                        lookup, portableCapturedResolution(previous, portableOwnerLayouts));
            }
        }

        remapFreeCells(reparsedByOriginal, portableOwnerLayouts);

        return new CanonicalBindingAnalysis(
                reparsed.topScope,
                reparsed.closureScopes,
                reparsed.objectScopes,
                remappedLookups,
                remappedAssigns,
                reparsed.createIdentities,
                reparsed.multipleCreateIdentities,
                reparsed.parameterIdentities,
                remappedLookupAccesses,
                remappedAssignAccesses,
                reparsed.presenceCheckedCreates,
                reparsed.lookupSites,
                reparsed.assignSites,
                remappedEnclosingBindings);
    }

    /*
     * I115-S1c-L: a restored CapturedResolved site keeps the original
     * whole-tree access only while the facts behind it still hold. The
     * original owner's Context-observation fact is unchanged by a reparse;
     * the intervening scopes inside the reparsed Closure are re-checked
     * against their fresh analysis. A proof contradicted by either is an
     * internal invariant failure: the original lowering already relied on it
     * (for example by not binding outer frames to views), so silently
     * weakening or strengthening it here could not be made correct.
     */
    private static LexicalAccess revalidatedCapturedAccess(
            LexicalAccess original,
            CanonicalLexicalScope originalOwner,
            CanonicalLexicalScope reparsedSite,
            String name) {
        if (original == null || reparsedSite == null) {
            throw new IllegalStateException(
                    "I115-S1c-L: rematerialized captured site without its original access: " + name);
        }
        if (original == LexicalAccess.SELECTED) {
            return original;
        }
        boolean ownerMayRemove = originalOwner.kind() == CanonicalLexicalScope.Kind.CLOSURE
                && originalOwner.observesContext();
        if (ownerMayRemove && original == LexicalAccess.DIRECT) {
            throw new IllegalStateException(
                    "I115-S1c-L: direct access to a removable captured binding: " + name);
        }
        for (CanonicalLexicalScope scope = reparsedSite; scope != null; scope = scope.outwardScope()) {
            if (scope.kind() == CanonicalLexicalScope.Kind.CLOSURE && scope.observesContext()) {
                throw new IllegalStateException(
                        "I115-S1c-L: rematerialized scope observes its Context between a "
                                + "captured site and its owner: " + name);
            }
        }
        return original;
    }

    private IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope>
            reparsedScopesByOriginal(CanonicalBindingAnalysis reparsed) {
        Map<ClosureSiteKey, CanonicalLexicalScope> originalScopes = new java.util.HashMap<>();
        for (Map.Entry<CanonicalClosure, CanonicalLexicalScope> entry : closureScopes.entrySet()) {
            originalScopes.put(ClosureSiteKey.of(entry.getKey()), entry.getValue());
        }
        IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope> reparsedByOriginal =
                new IdentityHashMap<>();
        for (Map.Entry<CanonicalClosure, CanonicalLexicalScope> entry
                : reparsed.closureScopes.entrySet()) {
            CanonicalLexicalScope original = originalScopes.get(ClosureSiteKey.of(entry.getKey()));
            if (original != null) {
                reparsedByOriginal.put(original, entry.getValue());
            }
        }
        return reparsedByOriginal;
    }

    private static void remapFreeCells(
            IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope> reparsedByOriginal,
            IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope> portableOwnerLayouts) {
        for (Map.Entry<CanonicalLexicalScope, CanonicalLexicalScope> entry
                : reparsedByOriginal.entrySet()) {
            java.util.ArrayList<CanonicalBindingIdentity> remapped = new java.util.ArrayList<>();
            for (CanonicalBindingIdentity free : entry.getKey().freeCells()) {
                CanonicalLexicalScope reparsedOwner = reparsedByOriginal.get(free.owner());
                if (reparsedOwner != null) {
                    remapped.add(reparsedOwner.identity(free.name()));
                    continue;
                }
                CanonicalBindingIdentity portable =
                        portableOwner(free.owner(), portableOwnerLayouts).identity(free.name());
                remapped.add(portable);
                // Only the original whole-tree analysis saw the scope frames outside the reparsed Closure.
                entry.getValue().recordDeclarationScopeDepth(
                        portable, entry.getKey().declarationScopeDepth(free));
            }
            entry.getValue().replaceFreeCells(remapped);
        }
    }

    private static CanonicalLexicalScope portableOwner(
            CanonicalLexicalScope owner,
            IdentityHashMap<CanonicalLexicalScope, CanonicalLexicalScope> portableOwnerLayouts) {
        return portableOwnerLayouts.computeIfAbsent(
                owner,
                original -> {
                    CanonicalLexicalScope copy =
                            new CanonicalLexicalScope(original.kind(), null);
                    for (String name : original.declaredNames()) {
                        copy.declare(name);
                        if (original.needsCell(name)) {
                            copy.markCell(name);
                        }
                    }
                    // I115-S1c-L: the owner's physical facts are part of its layout.
                    if (original.observesContext()) {
                        copy.markObservesContext();
                    }
                    if (original.requiresLexicalView()) {
                        copy.markRequiresLexicalView();
                    }
                    return copy;
                });
    }

    private record ClosureSiteKey(int startOffset, int length) {
        static ClosureSiteKey of(CanonicalClosure closure) {
            return new ClosureSiteKey(closure.span().startOffset(), closure.span().length());
        }
    }

    private static CanonicalBindingResolution.CapturedResolved
            portableCapturedResolution(
                    CanonicalBindingResolution.CapturedResolved previous,
                    IdentityHashMap<
                                    CanonicalLexicalScope,
                                    CanonicalLexicalScope>
                            portableOwnerLayouts) {
        CanonicalLexicalScope previousOwner =
                previous.identity().owner();

        CanonicalLexicalScope portableOwner =
                portableOwner(previousOwner, portableOwnerLayouts);

        String name = previous.identity().name();
        return new CanonicalBindingResolution.CapturedResolved(
                portableOwner.declaresName(name)
                        ? portableOwner.identity(name)
                        : new CanonicalBindingIdentity(name, portableOwner),
                previous.lexicalDepth());
    }

    private record CapturedSiteKey(
            int startOffset,
            int length,
            String name) {
        private CapturedSiteKey {
            Objects.requireNonNull(name, "name");
        }

        static CapturedSiteKey lookup(
                CanonicalLookup lookup) {
            return new CapturedSiteKey(
                    lookup.span().startOffset(),
                    lookup.span().length(),
                    lookup.name());
        }

        static CapturedSiteKey assign(
                CanonicalAssign assign) {
            return new CapturedSiteKey(
                    assign.span().startOffset(),
                    assign.span().length(),
                    assign.name());
        }
    }
}
