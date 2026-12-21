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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * PLAT036 Candidate D, Slice 1 backend-private compile-time model of one
 * owning lexical scope: the module root, one Closure activation, or one
 * Object-construction body.
 *
 * <p>{@code OBJECT_BODY} scopes are tracked distinctly from {@code ROOT}/
 * {@code CLOSURE} scopes because, per {@code EXECUTION_AND_CONTROL.md}
 * ("Object Construction Is Not a Lexical Capture Scope"), an object literal's
 * own locally created slots are visible to bare references made directly in
 * its own body, but are never captured by a Closure literal nested inside
 * that body: such a Closure's own outward search skips over the intervening
 * {@code OBJECT_BODY} scope(s) and lands on the nearest enclosing genuine
 * execution context, matching {@link
 * com.guillermomolina.protos.runtime.ProtosActivation#lexicalEnvironmentForClosureCapture()}.
 *
 * <p>Binding declarations ({@link #declare(String)}) are order-independent
 * (a scope's complete static name set), while establishment ({@link
 * #markEstablished(String)}) is progressive and must be driven by a
 * left-to-right, evaluation-order walk of exactly this scope's own body, so
 * that {@link CanonicalBindingAnalyzer} can tell "declared somewhere in this
 * scope" (a legal future/late creation candidate) apart from "already
 * PRESENT at this exact program point". Under D179 C0, that compile-time fact
 * identifies the stable binding/layout but does not imply permanent runtime
 * presence: a later removeSlot may clear the binding again.
 *
 * <p>I115: the scope also carries the compile-time storage classification
 * of its own bindings ({@link Storage}) and, for a {@code CLOSURE} scope,
 * the ordered list of outer cell bindings its Closure value must carry
 * ({@link #freeCells()}). {@link CanonicalBindingAnalyzer} completes both
 * before any Bytecode is emitted; lowering only reads them.
 *
 * <p>I115-S1c-L: three distinct facts are kept apart. Static owner identity
 * ({@link #identity}) says which declaration a name refers to;
 * compile-time establishment ({@link #isEstablished}) is a property of a
 * program point during the analysis walk only; runtime membership is never
 * represented here. Two further compile-time facts drive the physical
 * frame layout and publication: whether the scope's own body may observe its
 * execution Context ({@link #observesContext()}), in which case its bindings
 * may be removed, recreated or shadowed by dynamically created names at run
 * time; and whether a nested site may have to select one of its bindings by
 * name ({@link #requiresLexicalView()}), in which case its frame is bound to
 * a frame-backed view before it creates a capturing Closure. Neither is a
 * runtime mutable binding table.
 */
final class CanonicalLexicalScope {
    enum Kind {
        ROOT,
        CLOSURE,
        OBJECT_BODY
    }

    /**
     * The single storage of one declared binding, fixed at lowering time.
     * {@code NAME} is the module context, {@code MEMBER} the object under
     * construction, {@code LOCAL} a Bytecode DSL local and {@code CELL} a
     * slot of the owning activation's scope frame, shared by every Closure
     * that captures it.
     */
    enum Storage {
        NAME,
        MEMBER,
        LOCAL,
        CELL
    }

    private final Kind kind;
    private final CanonicalLexicalScope lexicalParent;
    private final Map<String, CanonicalBindingIdentity> declared = new LinkedHashMap<>();
    private final Set<String> establishedSoFar = new HashSet<>();
    private final Set<String> cellNames = new HashSet<>();
    private final Set<CanonicalBindingIdentity> freeCells = new LinkedHashSet<>();
    private final Map<CanonicalBindingIdentity, Integer> declarationScopeDepths = new java.util.HashMap<>();
    private boolean observesContext;
    private boolean requiresLexicalView;
    private boolean requiresEnclosingFrameView;
    private boolean inlineRegion;
    private boolean requiresInlineActivation;

    CanonicalLexicalScope(Kind kind, CanonicalLexicalScope lexicalParent) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.lexicalParent = lexicalParent;
    }

    Kind kind() {
        return kind;
    }

    /*
     * I218 (A2): a CLOSURE scope that is the callback literal of a standard
     * construct, always run as an inline region of its enclosing root. It
     * is not a capture boundary: references through it never create cells.
     */
    void markInlineRegion() {
        if (kind != Kind.CLOSURE) {
            throw new IllegalStateException("only a Closure scope can be an inline region");
        }
        inlineRegion = true;
    }

    boolean inlineRegion() {
        return inlineRegion;
    }

    /*
     * I218: an inline region whose bindings an object construction inside it
     * may select by name: each inline invocation gets its genuine activation
     * over the region locals, as when the region observes its context.
     */
    void markRequiresInlineActivation() {
        if (!inlineRegion) {
            throw new IllegalStateException("only an inline region has an inline activation");
        }
        requiresInlineActivation = true;
    }

    boolean requiresInlineActivation() {
        return requiresInlineActivation;
    }

    /** A CLOSURE scope that owns a genuine activation (not an inline region). */
    boolean captureBoundary() {
        return kind == Kind.CLOSURE && !inlineRegion;
    }

    /**
     * The nearest enclosing scope reachable when a reference inside this
     * scope does not resolve locally, skipping non-authoritative {@code
     * OBJECT_BODY} scopes. Returns {@code null} when no further static
     * enclosing scope is known (the module root, or a scope analyzed in
     * isolation via {@link CanonicalBindingAnalyzer#analyzeClosure}).
     */
    /** The immediately enclosing scope, object construction scopes included. */
    CanonicalLexicalScope lexicalParent() {
        return lexicalParent;
    }

    CanonicalLexicalScope outwardScope() {
        CanonicalLexicalScope candidate = lexicalParent;
        while (candidate != null && candidate.kind == Kind.OBJECT_BODY) {
            candidate = candidate.lexicalParent;
        }
        return candidate;
    }

    CanonicalBindingIdentity declare(String name) {
        Objects.requireNonNull(name, "name");
        return declared.computeIfAbsent(name, n -> new CanonicalBindingIdentity(n, this));
    }

    boolean declaresName(String name) {
        return declared.containsKey(name);
    }

    /**
     * PLAT036 Candidate D: every name this scope ever declares,
     * order-independent (matching {@link #declare(String)}). Used by the
     * lowerer to size a genuine execution-context's Bytecode-local layout.
     * Since I068 Slice 4 this includes Closure parameters; semantic presence
     * still begins only at each parameter's sequential binding point.
     */
    Set<String> declaredNames() {
        return Collections.unmodifiableSet(declared.keySet());
    }

    CanonicalBindingIdentity identity(String name) {
        CanonicalBindingIdentity identity = declared.get(name);
        if (identity == null) {
            throw new IllegalStateException(
                    "binding identity requested for a name this scope never declares: " + name);
        }
        return identity;
    }

    void markEstablished(String name) {
        if (!declared.containsKey(name)) {
            throw new IllegalStateException("cannot establish a name this scope never declares: " + name);
        }
        establishedSoFar.add(name);
    }

    /**
     * Whether this scope has established {@code name} at the current point
     * of the analysis walk. A compile-time fact of one program point only:
     * never a claim of permanent runtime presence.
     */
    boolean isEstablished(String name) {
        return establishedSoFar.contains(name);
    }

    /**
     * I115-S1c-L: records that this scope's own body evaluates the
     * {@code context} intrinsic, so its execution Context may be observed.
     */
    void markObservesContext() {
        observesContext = true;
    }

    /**
     * I115-S1c-L: whether this scope's execution Context may be observed, so
     * that its bindings may be removed, recreated, frozen or shadowed by a
     * dynamically created name at run time.
     */
    boolean observesContext() {
        return observesContext;
    }

    /**
     * I115-S1c-L: records that a nested site may select one of this {@code
     * CLOSURE} scope's frame bindings by name.
     */
    void markRequiresLexicalView() {
        if (kind != Kind.CLOSURE) {
            throw new IllegalStateException("only Closure scopes own frame bindings");
        }
        requiresLexicalView = true;
    }

    /**
     * I115-S1c-L: whether this {@code CLOSURE} scope binds its frame to a
     * frame-backed view before creating a Closure that captures it.
     */
    boolean requiresLexicalView() {
        return requiresLexicalView;
    }

    /**
     * I115-S1c-L: records that a site in this {@code OBJECT_BODY} scope (or
     * in an object body nested in it) may select, by name, a binding of the
     * genuine Closure root in which this construction is emitted inline, so
     * that root's frame must be bound to its frame-backed view before the
     * construction activation captures the enclosing lexical environment.
     */
    void markRequiresEnclosingFrameView() {
        if (kind != Kind.OBJECT_BODY) {
            throw new IllegalStateException("only object construction scopes publish an enclosing frame");
        }
        requiresEnclosingFrameView = true;
    }

    /** I115-S1c-L: see {@link #markRequiresEnclosingFrameView()}. */
    boolean requiresEnclosingFrameView() {
        return requiresEnclosingFrameView;
    }

    /**
     * I115: marks a binding of this {@code CLOSURE} scope as referenced from
     * a nested Closure, so its storage is a shared cell. Module and object
     * body bindings never become cells.
     */
    void markCell(String name) {
        if (!declared.containsKey(name)) {
            throw new IllegalStateException("cannot mark an undeclared name as a cell: " + name);
        }
        if (kind != Kind.CLOSURE) {
            throw new IllegalStateException("only Closure bindings can be cells: " + name);
        }
        cellNames.add(name);
    }

    boolean needsCell(String name) {
        return cellNames.contains(name);
    }

    Storage storageOf(String name) {
        if (!declared.containsKey(name)) {
            throw new IllegalStateException("storage requested for an undeclared name: " + name);
        }
        return switch (kind) {
            case ROOT -> Storage.NAME;
            case OBJECT_BODY -> Storage.MEMBER;
            case CLOSURE -> cellNames.contains(name) ? Storage.CELL : Storage.LOCAL;
        };
    }

    /** I115: this scope's own cell bindings, in declaration order. */
    List<String> cellNamesInDeclarationOrder() {
        List<String> names = new ArrayList<>(cellNames.size());
        for (String name : declared.keySet()) {
            if (cellNames.contains(name)) {
                names.add(name);
            }
        }
        return Collections.unmodifiableList(names);
    }

    /**
     * I115: records an outer cell binding that this {@code CLOSURE} scope,
     * or a Closure nested in it, references. The insertion order is the
     * constant index of the cell in the Closure's captured-cell array.
     */
    void addFreeCell(CanonicalBindingIdentity identity) {
        Objects.requireNonNull(identity, "identity");
        if (kind != Kind.CLOSURE || identity.owner() == this) {
            throw new IllegalStateException("invalid free cell: " + identity.name());
        }
        freeCells.add(identity);
    }

    /** I115 rematerialization: replaces the free cells with an equivalent remapped list. */
    void replaceFreeCells(List<CanonicalBindingIdentity> identities) {
        freeCells.clear();
        for (CanonicalBindingIdentity identity : identities) {
            addFreeCell(identity);
        }
    }

    List<CanonicalBindingIdentity> freeCells() {
        return List.copyOf(freeCells);
    }

    /**
     * Whether an activation of this scope (a Closure root, or one invocation
     * of a callback emitted inline) owns a scope frame: exactly when a
     * nested Closure captures one of its bindings.
     */
    boolean ownsScopeFrame() {
        return kind == Kind.CLOSURE && !cellNames.isEmpty();
    }

    /** The scope-frame slot of a captured binding of this scope; slot 0 is the parent scope. */
    int scopeSlotOf(String name) {
        int slot = 1;
        for (String candidate : declared.keySet()) {
            if (cellNames.contains(candidate)) {
                if (candidate.equals(name)) {
                    return slot;
                }
                slot++;
            }
        }
        throw new IllegalStateException("not a captured binding of this scope: " + name);
    }

    /** The number of scope-frame slots, the parent slot included. */
    int scopeFrameSize() {
        return 1 + cellNames.size();
    }

    /**
     * The innermost scope owning a scope frame that encloses this one,
     * excluding this scope itself, or null. This is the scope a Closure of
     * this scope is declared in, and the parent of this scope's own frame.
     */
    CanonicalLexicalScope enclosingScopeFrameOwner() {
        for (CanonicalLexicalScope current = lexicalParent;
                current != null;
                current = current.lexicalParent) {
            if (current.ownsScopeFrame()) {
                return current;
            }
        }
        return null;
    }

    /**
     * The innermost scope owning a scope frame visible from this scope: this
     * scope itself when it owns one, else {@link #enclosingScopeFrameOwner()}.
     */
    CanonicalLexicalScope innermostScopeFrameOwner() {
        return ownsScopeFrame() ? this : enclosingScopeFrameOwner();
    }

    /**
     * The number of parent links from the innermost scope frame visible at
     * {@code site} to the scope frame owning {@code identity}. When the walk
     * leaves the analyzed tree through a Closure scope analyzed without its
     * enclosing scopes (a reparsed Closure), the remaining depth is the one
     * recorded for that Closure's declaration scope.
     */
    static int scopeDepth(CanonicalLexicalScope site, CanonicalBindingIdentity identity) {
        int depth = 0;
        for (CanonicalLexicalScope current = site; current != null; current = current.lexicalParent) {
            if (current.ownsScopeFrame()) {
                if (current == identity.owner()) {
                    return depth;
                }
                depth++;
            }
            if (current.lexicalParent == null) {
                Integer recorded = current.declarationScopeDepths.get(identity);
                if (recorded != null) {
                    return depth + recorded;
                }
            }
        }
        throw new IllegalStateException(
                "captured binding is not reachable through scope frames: " + identity.name());
    }

    /**
     * The depth of {@code identity}'s owner from the scope this Closure scope
     * is declared in: the number of parent links from that declaration scope
     * frame. Defined for every free cell of a Closure scope.
     */
    int declarationScopeDepth(CanonicalBindingIdentity identity) {
        Integer recorded = declarationScopeDepths.get(identity);
        if (recorded != null) {
            return recorded;
        }
        CanonicalLexicalScope declaration = enclosingScopeFrameOwner();
        if (declaration == null) {
            throw new IllegalStateException(
                    "free cell without a declaration scope: " + identity.name());
        }
        return scopeDepth(declaration, identity);
    }

    /**
     * Records the declaration-scope depth of a free cell of a Closure scope
     * analyzed without its enclosing scopes, as the original whole-tree
     * analysis computed it.
     */
    void recordDeclarationScopeDepth(CanonicalBindingIdentity identity, int depth) {
        declarationScopeDepths.put(Objects.requireNonNull(identity, "identity"), depth);
    }

    /** The constant captured-cell index of {@code identity}, or {@code -1}. */
    int freeCellIndex(CanonicalBindingIdentity identity) {
        int index = 0;
        for (CanonicalBindingIdentity candidate : freeCells) {
            if (candidate.equals(identity)) {
                return index;
            }
            index++;
        }
        return -1;
    }
}
