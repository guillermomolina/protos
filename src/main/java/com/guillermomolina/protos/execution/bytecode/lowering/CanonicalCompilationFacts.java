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


import com.guillermomolina.protos.semantic.ast.CanonicalAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalCall;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalCompose;
import com.guillermomolina.protos.semantic.ast.CanonicalCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalDerivedInequality;
import com.guillermomolina.protos.semantic.ast.CanonicalExpression;
import com.guillermomolina.protos.semantic.ast.CanonicalIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalIndexedAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalIntrinsic;
import com.guillermomolina.protos.semantic.ast.CanonicalLiteral;
import com.guillermomolina.protos.semantic.ast.CanonicalLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalMapConstruction;
import com.guillermomolina.protos.semantic.ast.CanonicalMember;
import com.guillermomolina.protos.semantic.ast.CanonicalMultipleCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalNamedArgument;
import com.guillermomolina.protos.semantic.ast.CanonicalNotIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalObject;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.guillermomolina.protos.semantic.ast.CanonicalReturn;
import com.guillermomolina.protos.semantic.ast.CanonicalSend;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.guillermomolina.protos.semantic.ast.CanonicalSpread;
import com.guillermomolina.protos.semantic.ast.CanonicalSuperSend;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * I106 (PLAT061-B): compilation-unit-local owner of the canonical proofs the
 * Bytecode lowerer reuses. It is owned by exactly one {@link
 * CanonicalToBytecodeLowerer}, and therefore by that lowerer's compilation
 * unit and retained Bytecode parser; it is never shared between lowerers or
 * Contexts.
 *
 * <p>It answers these families of questions:
 * <ol>
 *   <li>the isolated lexical analysis of one Closure definition;</li>
 *   <li>whether a root must install persistent frame authority ({@link
 *       RootFacts});</li>
 *   <li>whether a Closure definition may observe its ReturnHome;</li>
 *   <li>the static binding Closure-call candidates of one Closure root;</li>
 *   <li>I107: non-suspension proofs ({@link CanonicalNonSuspensionAnalysis})
 *       for the independent subjects canonical body, effective emitted root,
 *       complete invocation and guarded call site.</li>
 *   <li>I115: whether creating a Closure must capture its creator's
 *       execution context ({@link #capturesCreatorContext}).</li>
 * </ol>
 *
 * <p>Validity scopes are kept apart. The isolated analysis and ReturnHome
 * observability belong to the exact {@link CanonicalClosure} identity. Root
 * facts and call candidates belong to the exact {@link
 * CanonicalBindingAnalysis} and {@link CanonicalLexicalScope} they were
 * proven under: the same definition analyzed in the whole lexical tree and in
 * isolation receives two distinct answers, and neither substitutes for the
 * other.
 *
 * <p>Non-suspension facts follow one small contract: a phase {@link
 * #queryNonSuspension queries}, {@link #publishNonSuspension publishes} a
 * contribution (refining UNKNOWN with new evidence), {@link
 * #consumeNonSuspension consumes} an immutable result, or {@link
 * #invalidateNonSuspension invalidates} one. A consumed result is never
 * silently replaced, and two positive contributions with different
 * preconditions for the same subject are rejected as incompatible. Canonical
 * body facts are produced before the lowerer opens a builder; effective-root
 * facts are keyed by an {@link EffectiveRoot} identity distinct from the
 * canonical body, so a lowerer transformation never reuses the proof of the
 * body it replaced. Physical state (layout, carriers, {@code
 * BytecodeLocal}s, CallTargets) is never stored here.
 *
 * <p>Every key is an AST node, analysis or scope compared by identity, so two
 * structurally equal definitions, or a reparsed definition, never share a
 * proof.
 */
final class CanonicalCompilationFacts {

    /**
     * Immutable canonical proof about one root, valid only for the exact
     * analysis and scope it names. It carries no physical, runtime or
     * invocation-dependent state.
     */
    record RootFacts(
            CanonicalBindingAnalysis bindingAnalysis,
            CanonicalLexicalScope scope,
            boolean requiresPersistentFrameAuthority,
            boolean admitsLazyFrameAuthority) {

        /**
         * I115 lazy-context experiment: {@code requiresPersistentFrameAuthority}
         * states that the root may need durable lexical state;
         * {@code admitsLazyFrameAuthority} states that it may nevertheless
         * start frame-native and install that state on demand. The second is
         * only ever true together with the first.
         */
        RootFacts {
            if (admitsLazyFrameAuthority && !requiresPersistentFrameAuthority) {
                throw new IllegalArgumentException(
                        "a lazy frame authority proof requires a persistent-authority root");
            }
        }

        RootFacts(
                CanonicalBindingAnalysis bindingAnalysis,
                CanonicalLexicalScope scope,
                boolean requiresPersistentFrameAuthority) {
            this(bindingAnalysis, scope, requiresPersistentFrameAuthority, false);
        }
    }

    private record CallCandidates(
            CanonicalLexicalScope scope,
            Map<CanonicalCall, CanonicalClosure> candidates) {}

    /**
     * I107: identity of one effective emitted root: the canonical root
     * ({@code definition}, or the module body) emitted under one analysis
     * and scope. Compared by Java identity; one instance per root, analysis
     * and scope.
     */
    static final class EffectiveRoot {
        private final Object canonicalRoot;

        private EffectiveRoot(Object canonicalRoot) {
            this.canonicalRoot = canonicalRoot;
        }

        Object canonicalRoot() { return canonicalRoot; }
    }

    /** Outcome of a contribution to the non-suspension facts. */
    enum Publication {
        RECORDED,
        UNCHANGED,
        REFINED,
        INVALIDATED,
        REJECTED_INCOMPATIBLE,
        REJECTED_CONSUMED,
        REJECTED_INVALIDATED
    }

    /** Identity key of one non-suspension subject. */
    private static final class FactKey {
        private final CanonicalNonSuspensionAnalysis.Subject subject;
        private final Object identity;
        private final CanonicalBindingAnalysis analysis;
        private final CanonicalLexicalScope scope;

        FactKey(CanonicalNonSuspensionAnalysis.Subject subject, Object identity,
                CanonicalBindingAnalysis analysis, CanonicalLexicalScope scope) {
            this.subject = subject;
            this.identity = identity;
            this.analysis = analysis;
            this.scope = scope;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof FactKey key
                    && key.subject == subject
                    && key.identity == identity
                    && key.analysis == analysis
                    && key.scope == scope;
        }

        @Override
        public int hashCode() {
            int hash = subject.hashCode();
            hash = 31 * hash + System.identityHashCode(identity);
            hash = 31 * hash + System.identityHashCode(analysis);
            return 31 * hash + System.identityHashCode(scope);
        }
    }

    private static final class FactEntry {
        CanonicalNonSuspensionAnalysis.Result result;
        boolean consumed;
        boolean invalidated;

        FactEntry(CanonicalNonSuspensionAnalysis.Result result) {
            this.result = result;
        }
    }

    private final java.util.HashMap<FactKey, FactEntry> nonSuspensionFacts =
            new java.util.HashMap<>();
    private final java.util.HashMap<FactKey, EffectiveRoot> effectiveRoots =
            new java.util.HashMap<>();

    private final IdentityHashMap<CanonicalClosure, CanonicalBindingAnalysis>
            isolatedClosureAnalyses = new IdentityHashMap<>();
    private final IdentityHashMap<CanonicalClosure, Boolean> returnHomeObservability =
            new IdentityHashMap<>();
    private final IdentityHashMap<
                    CanonicalBindingAnalysis, IdentityHashMap<CanonicalClosure, RootFacts>>
            closureRootFacts = new IdentityHashMap<>();
    private final IdentityHashMap<CanonicalSequence, RootFacts> moduleRootFacts =
            new IdentityHashMap<>();
    private final IdentityHashMap<
                    CanonicalBindingAnalysis, IdentityHashMap<CanonicalClosure, CallCandidates>>
            closureCallCandidates = new IdentityHashMap<>();

    /**
     * The analysis of {@code definition} with no statically known enclosing
     * scope. It never stands in for a whole-tree analysis that knows the
     * owners of the definition's captured references.
     */
    CanonicalBindingAnalysis isolatedClosureAnalysis(CanonicalClosure definition) {
        return isolatedClosureAnalyses.computeIfAbsent(
                definition, CanonicalBindingAnalyzer::analyzeClosure);
    }

    /**
     * Whether {@code definition} may observe its ReturnHome ({@link
     * CanonicalReturnHomeAnalysis}). The answer belongs to the canonical
     * definition, not to an emitted root or a compilation profile.
     */
    boolean mayObserveReturnHome(CanonicalClosure definition) {
        return returnHomeObservability.computeIfAbsent(
                definition, CanonicalReturnHomeAnalysis::mayObserveReturnHome);
    }

    /**
     * The canonical facts of the root whose body is {@code body}, lowered as
     * the activation of {@code definition} ({@code null} for a module root)
     * under {@code analysis} and {@code scope}. A repeated query for the same
     * definition, analysis and scope returns the same instance.
     *
     * <p>Missing proof is conservative: a module root, an unknown analysis or
     * scope, a definition whose own scope in {@code analysis} is not
     * {@code scope}, or a {@code body} other than the definition's own always
     * requires persistent frame authority.
     */
    RootFacts rootFacts(
            CanonicalSequence body,
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        if (analysis == null || scope == null) {
            return new RootFacts(analysis, scope, true);
        }
        if (definition == null) {
            RootFacts cached = moduleRootFacts.get(body);
            if (cached != null
                    && cached.bindingAnalysis() == analysis
                    && cached.scope() == scope) {
                return cached;
            }
            RootFacts facts = new RootFacts(analysis, scope, true);
            moduleRootFacts.put(body, facts);
            return facts;
        }
        // A query outside the definition's own body and scope proves nothing.
        if (analysis.scopeOf(definition).orElse(null) != scope
                || body != definition.body()) {
            return new RootFacts(analysis, scope, true);
        }
        IdentityHashMap<CanonicalClosure, RootFacts> byDefinition =
                closureRootFacts.computeIfAbsent(analysis, ignored -> new IdentityHashMap<>());
        RootFacts cached = byDefinition.get(definition);
        if (cached != null) {
            return cached;
        }
        boolean requiresPersistent =
                requiresPersistentFrameAuthority(body, definition, analysis, scope, false);
        RootFacts facts =
                new RootFacts(
                        analysis,
                        scope,
                        requiresPersistent,
                        requiresPersistent
                                && admitsLazyFrameAuthority(body, definition, analysis, scope));
        byDefinition.put(definition, facts);
        return facts;
    }

    /**
     * I096-B1 (PLAT057-B) candidate bodies of the root of {@code definition}
     * under {@code analysis} and {@code scope}, memoized for that exact triple
     * so a Bytecode reparse reuses the same immutable identity-keyed map. A
     * candidate only states which body a site may expect; the called value is
     * still decided at run time by the guarded carrier admission.
     */
    Map<CanonicalCall, CanonicalClosure> bindingClosureCallCandidates(
            CanonicalSequence body,
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        // No candidate is proven outside the definition's own body and scope.
        if (body == null
                || definition == null
                || analysis == null
                || scope == null
                || body != definition.body()
                || analysis.scopeOf(definition).orElse(null) != scope) {
            return Map.of();
        }
        IdentityHashMap<CanonicalClosure, CallCandidates> byDefinition =
                closureCallCandidates.computeIfAbsent(
                        analysis, ignored -> new IdentityHashMap<>());
        CallCandidates cached = byDefinition.get(definition);
        if (cached != null) {
            return cached.candidates();
        }
        Map<CanonicalCall, CanonicalClosure> candidates =
                Collections.unmodifiableMap(
                        new IdentityHashMap<>(collectCandidates(body, analysis, scope)));
        byDefinition.put(definition, new CallCandidates(scope, candidates));
        return candidates;
    }

    /**
     * I107 producer that runs before any builder opens: the {@link
     * CanonicalNonSuspensionAnalysis.Subject#CANONICAL_BODY} proof of {@code
     * body} under {@code analysis} and {@code scope}, published once and
     * returned unchanged by every later query (including a reparse of the
     * same canonical tree). A body outside its definition's own scope proves
     * nothing.
     */
    CanonicalNonSuspensionAnalysis.Result canonicalBodyNonSuspension(
            CanonicalSequence body,
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        CanonicalNonSuspensionAnalysis.Subject subject =
                CanonicalNonSuspensionAnalysis.Subject.CANONICAL_BODY;
        if (analysis == null
                || scope == null
                || (definition != null
                        && (body != definition.body()
                                || analysis.scopeOf(definition).orElse(null) != scope))) {
            return CanonicalNonSuspensionAnalysis.Result.unknown(
                    subject, body, analysis, scope, "incompatible body or scope");
        }
        FactKey key = new FactKey(subject, body, analysis, scope);
        FactEntry existing = nonSuspensionFacts.get(key);
        if (existing != null) {
            return existing.result;
        }
        CanonicalNonSuspensionAnalysis.Result result =
                newAnalysis(analysis, scope, definition,
                        CanonicalNonSuspensionAnalysis.SendSelection.NONE)
                        .proveBody(body, definition);
        publishNonSuspension(result);
        return result;
    }

    /**
     * The analysis of one root's subjects. Own creations and assignments
     * count as direct only when the root keeps its bindings in frame locals
     * ({@link RootFacts}); selected callback bodies are analyzed under their
     * isolated analysis, which the NORMAL inline control lowering uses too.
     */
    CanonicalNonSuspensionAnalysis newAnalysis(
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            CanonicalClosure definition,
            CanonicalNonSuspensionAnalysis.SendSelection selection) {
        boolean direct = definition != null
                && !rootFacts(definition.body(), definition, analysis, scope)
                        .requiresPersistentFrameAuthority();
        return new CanonicalNonSuspensionAnalysis(
                analysis, scope, direct, selection, this::callbackScope);
    }

    private CanonicalNonSuspensionAnalysis.CallbackScope callbackScope(
            CanonicalClosure callback) {
        CanonicalBindingAnalysis isolated = isolatedClosureAnalysis(callback);
        CanonicalLexicalScope callbackScope = isolated.scopeOf(callback).orElse(null);
        if (callbackScope == null) {
            return null;
        }
        return new CanonicalNonSuspensionAnalysis.CallbackScope(
                isolated,
                callbackScope,
                !rootFacts(callback.body(), callback, isolated, callbackScope)
                        .requiresPersistentFrameAuthority());
    }

    /**
     * The identity of the effective root of {@code canonicalRoot} under
     * {@code analysis} and {@code scope}: the same instance for the same key,
     * so repeated lookups and reparses reuse its facts.
     */
    EffectiveRoot effectiveRoot(
            Object canonicalRoot,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        FactKey key = new FactKey(
                CanonicalNonSuspensionAnalysis.Subject.EFFECTIVE_ROOT,
                canonicalRoot, analysis, scope);
        EffectiveRoot existing = effectiveRoots.get(key);
        if (existing != null) {
            return existing;
        }
        EffectiveRoot created = new EffectiveRoot(canonicalRoot);
        effectiveRoots.put(key, created);
        return created;
    }

    /** The current result of one subject, without consuming it. */
    Optional<CanonicalNonSuspensionAnalysis.Result> queryNonSuspension(
            CanonicalNonSuspensionAnalysis.Subject subject,
            Object identity,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        FactEntry entry = nonSuspensionFacts.get(new FactKey(subject, identity, analysis, scope));
        return entry == null ? Optional.empty() : Optional.of(entry.result);
    }

    /**
     * Publishes one phase's contribution. UNKNOWN never replaces a proof
     * (absence of proof is not counter-evidence); a proof refines UNKNOWN
     * unless that UNKNOWN was already consumed or invalidated; an identical
     * proof is idempotent; a proof under different preconditions is
     * rejected.
     */
    Publication publishNonSuspension(CanonicalNonSuspensionAnalysis.Result contribution) {
        FactKey key = new FactKey(
                contribution.subject(),
                contribution.identity(),
                contribution.analysis(),
                contribution.scope());
        FactEntry entry = nonSuspensionFacts.get(key);
        if (entry == null) {
            nonSuspensionFacts.put(key, new FactEntry(contribution));
            return Publication.RECORDED;
        }
        if (!contribution.proven()) {
            return Publication.UNCHANGED;
        }
        if (entry.invalidated) {
            return Publication.REJECTED_INVALIDATED;
        }
        if (entry.result.proven()) {
            return entry.result.preconditions().equals(contribution.preconditions())
                    ? Publication.UNCHANGED
                    : Publication.REJECTED_INCOMPATIBLE;
        }
        if (entry.consumed) {
            return Publication.REJECTED_CONSUMED;
        }
        entry.result = contribution;
        return Publication.REFINED;
    }

    /**
     * Consumes the immutable current result of one subject (UNKNOWN when no
     * phase contributed). Once consumed, the result is never replaced.
     */
    CanonicalNonSuspensionAnalysis.Result consumeNonSuspension(
            CanonicalNonSuspensionAnalysis.Subject subject,
            Object identity,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        FactKey key = new FactKey(subject, identity, analysis, scope);
        FactEntry entry = nonSuspensionFacts.computeIfAbsent(
                key,
                ignored -> new FactEntry(CanonicalNonSuspensionAnalysis.Result.unknown(
                        subject, identity, analysis, scope, "no contribution")));
        entry.consumed = true;
        return entry.result;
    }

    /**
     * Invalidates an unconsumed result: it becomes UNKNOWN and rejects every
     * later positive contribution. A consumed result cannot be invalidated.
     */
    Publication invalidateNonSuspension(
            CanonicalNonSuspensionAnalysis.Subject subject,
            Object identity,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            String reason) {
        FactKey key = new FactKey(subject, identity, analysis, scope);
        FactEntry entry = nonSuspensionFacts.get(key);
        if (entry != null && entry.consumed) {
            return Publication.REJECTED_CONSUMED;
        }
        FactEntry invalidated = new FactEntry(CanonicalNonSuspensionAnalysis.Result.unknown(
                subject, identity, analysis, scope, "invalidated: " + reason));
        invalidated.invalidated = true;
        nonSuspensionFacts.put(key, invalidated);
        return Publication.INVALIDATED;
    }

    /**
     * I096-B1 (PLAT057-B) static discovery of candidate bodies for ordinary
     * calls through a lexical binding, restricted to the expressions of one
     * genuine root sequence: a target-less {@code CanonicalCreate} whose
     * value is a Closure literal and whose binding identity is owned by
     * {@code scope} declares a candidate, and a call in a later expression
     * whose receiver lookup is {@link CanonicalBindingResolution.Resolved}
     * to that exact identity is associated with it, whether it is the
     * expression itself or one of its operands evaluated by this same
     * activation ({@link #collectBindingClosureCallCandidates}). Identities,
     * never names, decide membership. An identity created more than once in
     * the sequence keeps no candidate after its second creation, so each site
     * has at most one.
     */
    private static IdentityHashMap<CanonicalCall, CanonicalClosure> collectCandidates(
            CanonicalSequence sequence,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        IdentityHashMap<CanonicalBindingIdentity, CanonicalClosure> definitions =
                new IdentityHashMap<>();
        Set<CanonicalBindingIdentity> recreated =
                Collections.newSetFromMap(new IdentityHashMap<>());
        IdentityHashMap<CanonicalCall, CanonicalClosure> candidates =
                new IdentityHashMap<>();

        for (CanonicalExpression expression : sequence.expressions()) {
            collectBindingClosureCallCandidates(
                    expression, analysis, definitions, candidates);

            if (expression instanceof CanonicalCreate create
                    && create.target().isEmpty()) {
                CanonicalBindingIdentity identity =
                        analysis.identityOf(create).orElse(null);
                if (identity == null || identity.owner() != scope) {
                    continue;
                }
                if (create.value() instanceof CanonicalClosure closure
                        && !definitions.containsKey(identity)
                        && !recreated.contains(identity)) {
                    definitions.put(identity, closure);
                } else {
                    definitions.remove(identity);
                    recreated.add(identity);
                }
            }
        }
        return candidates;
    }

    /**
     * Associates every ordinary call of {@code expression} whose receiver
     * lookup resolves to an identity with a current candidate definition.
     * Only operand positions evaluated by this same activation are visited:
     * a nested Closure or Object body, a sequence, and any other
     * scope-introducing or vector-staging form is not entered, so no call is
     * associated across a heterogeneous scope.
     */
    private static void collectBindingClosureCallCandidates(
            CanonicalExpression expression,
            CanonicalBindingAnalysis analysis,
            Map<CanonicalBindingIdentity, CanonicalClosure> definitions,
            Map<CanonicalCall, CanonicalClosure> candidates) {
        List<CanonicalExpression> operands = switch (expression) {
            case CanonicalCall call -> {
                if (call.receiver() instanceof CanonicalLookup lookup
                        && analysis.resolutionOf(lookup).orElse(null)
                                instanceof CanonicalBindingResolution.Resolved resolved) {
                    CanonicalClosure definition = definitions.get(resolved.identity());
                    if (definition != null) {
                        candidates.put(call, definition);
                    }
                }
                List<CanonicalExpression> callOperands =
                        new java.util.ArrayList<>(call.arguments());
                callOperands.add(0, call.receiver());
                yield callOperands;
            }
            case CanonicalSend send -> {
                List<CanonicalExpression> sendOperands =
                        new java.util.ArrayList<>(send.arguments());
                sendOperands.add(0, send.receiver());
                yield sendOperands;
            }
            case CanonicalNamedArgument named ->
                    List.of(named.expression());
            case CanonicalCreate create -> java.util.stream.Stream.concat(
                            create.target().stream(), java.util.stream.Stream.of(create.value()))
                    .toList();
            case CanonicalAssign assign -> java.util.stream.Stream.concat(
                            assign.target().stream(), java.util.stream.Stream.of(assign.value()))
                    .toList();
            case CanonicalIndexedAssign indexed ->
                    List.of(indexed.receiver(), indexed.index(), indexed.value());
            case CanonicalMember member -> List.of(member.receiver());
            case CanonicalIdentity identity ->
                    List.of(identity.left(), identity.right());
            case CanonicalNotIdentity identity ->
                    List.of(identity.left(), identity.right());
            case CanonicalDerivedInequality inequality ->
                    List.of(inequality.left(), inequality.right());
            case CanonicalReturn returnExpression -> List.of(returnExpression.value());
            default -> List.of();
        };
        for (CanonicalExpression operand : operands) {
            collectBindingClosureCallCandidates(operand, analysis, definitions, candidates);
        }
    }

    /**
     * PERF025 / I115-E1: conservative lowering decision on whether
     * a genuine root requires durable, escape-safe frame authority,
     * or may keep its statically proven current bindings in ordinary
     * frame locals for the lifetime of its live frame.
     *
     * <p>Only a Closure root can avoid the authority: a top-level/module root
     * may share its activation with later roots (REPL/module persistence and
     * the I072-C authority handoff), so it must install durable authority
     * no later than its first admitted frame-native binding creation.
     * A Closure root
     * avoids it only when nothing in its own parameters or body can make its
     * current execution context observable or capturable, or reach a current
     * binding other than through its static identity:
     * <ul>
     *   <li>no nested Closure (including inline literal callbacks and Closure
     *       defaults) that captures the current context by reference ({@link
     *       #capturesCreatorContext}); a Closure classified as not capturing
     *       it is admitted;</li>
     *   <li>no Object construction, whose construction activation captures it;</li>
     *   <li>no {@code context} intrinsic and no {@code compose}, which observe
     *       or populate it as a guest Context;</li>
     *   <li>every bare read or write of a name this root declares is {@code
     *       Resolved} to this root's own scope (never {@code Candidate} or
     *       {@code Dynamic}), and every target-less creation is proven to
     *       establish a binding of this root's own scope.</li>
     * </ul>
     * Any unrecognized form keeps the authority. A root that is admitted but
     * whose activation is nonetheless observed at run time takes the
     * in-frame transition of {@link
     * ProtosFrameLocalBindings#createCurrentFrameBinding}.
     */
    private static boolean requiresPersistentFrameAuthority(
            CanonicalSequence body,
            CanonicalClosure activationDefinition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            boolean ownBindingsOnly) {
        if (activationDefinition == null || analysis == null || scope == null) {
            return true;
        }
        for (CanonicalParameter parameter : activationDefinition.parameters()) {
            if (analysis.identityOf(parameter)
                            .map(identity -> identity.owner() != scope)
                            .orElse(true)
                    || (parameter.defaultValue().isPresent()
                            && demandsPersistentFrame(
                                    parameter.defaultValue().orElseThrow(),
                                    analysis, scope, ownBindingsOnly, false, null))) {
                return true;
            }
        }
        return demandsPersistentFrame(body, analysis, scope, ownBindingsOnly, false, null);
    }

    /**
     * Whether the body of {@code definition}, executed inline in a physical
     * root, still requires a persistent frame authority. Its nested callbacks
     * that {@code inline} also runs in that root create no context and are
     * analyzed as part of the same region, so their accesses to this
     * region's bindings demand nothing; every other demand is as in
     * {@link #requiresPersistentFrameAuthority}.
     */
    static boolean inlineBodyRequiresPersistentFrameAuthority(
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            CanonicalInlineStoragePlan.InlinePolicy inline) {
        if (definition == null || analysis == null || scope == null) {
            return true;
        }
        for (CanonicalParameter parameter : definition.parameters()) {
            if (analysis.identityOf(parameter)
                            .map(identity -> identity.owner() != scope)
                            .orElse(true)
                    || (parameter.defaultValue().isPresent()
                            && demandsPersistentFrame(
                                    parameter.defaultValue().orElseThrow(),
                                    analysis, scope, false, false, null))) {
                return true;
            }
        }
        return demandsPersistentFrame(definition.body(), analysis, scope, false, false, inline);
    }

    /**
     * I115 lazy-context experiment (EXPERIMENTAL, see
     * docs/design/I115_LAZY_CONTEXT_EXPERIMENT.md): whether an ordinary
     * Closure root that {@link #requiresPersistentFrameAuthority requires a
     * persistent frame authority} may nevertheless start frame-native and
     * install that authority only while its frame is live, immediately before
     * the first operation that publishes or observes its execution context.
     *
     * <p>The proof is the same traversal with exactly two forms reclassified
     * as promotion points instead of demands: a nested Closure that {@link
     * #capturesCreatorContext captures its creator}, and the {@code context}
     * intrinsic. The lowerer emits the promotion before each of them. Every
     * other demand still fails closed: Object construction and {@code
     * compose} (their construction/composition activations keep the existing
     * prologue in this slice), a {@code Candidate} or {@code Dynamic}
     * reference to a name this root declares, a creation whose identity is
     * not owned by this scope, an unknown form, a missing analysis or scope,
     * and every parameter default. Module roots (no definition) are never
     * admitted.
     */
    private static boolean admitsLazyFrameAuthority(
            CanonicalSequence body,
            CanonicalClosure activationDefinition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        if (activationDefinition == null
                || analysis == null
                || scope == null
                || analysis.scopeOf(activationDefinition).orElse(null) != scope
                || body != activationDefinition.body()) {
            return false;
        }
        for (CanonicalParameter parameter : activationDefinition.parameters()) {
            if (parameter.defaultValue().isPresent()
                    || analysis.identityOf(parameter)
                            .map(identity -> identity.owner() != scope)
                            .orElse(true)) {
                return false;
            }
        }
        return !demandsPersistentFrame(body, analysis, scope, false, true, null);
    }

    /**
     * I115 / PLAT066-C: whether creating {@code definition} must capture the
     * creating execution context, i.e. whether it has free cell bindings. A
     * Closure that does not ({@code false}) is created from its creator's
     * own captured environment, without materializing or publishing the
     * creator's activation, and receives no cell array.
     *
     * <p>The classification is the strict form of {@link
     * #requiresPersistentFrameAuthority}: every parameter, default and body
     * expression is a recognized form, there is no {@code context} intrinsic,
     * {@code compose}, Object construction or nested Closure that itself
     * captures, and every bare read or write of <em>any</em> name (not only
     * the names this scope declares) is {@code Resolved} to the Closure's own
     * scope. A {@code Candidate}, {@code Dynamic} or {@code CapturedResolved}
     * resolution, a reference to an outer or Prelude binding, an unknown
     * analysis or scope, and every unrecognized form keep the capture. Its
     * receiver, {@code methodHome}, ReturnHome and Prelude are preserved
     * independently of the lexical environment.
     *
     * <p>Accepted by the project owner as an unobservable representation:
     * {@code CALLABLES.md} §1 and {@code EXECUTION_AND_CONTROL.md} §4 state
     * that every Closure captures its genuine lexical execution context by
     * reference. A Closure classified here performs no lexical traversal
     * that could reach the omitted creator context (every bare reference
     * resolves in its own scope, and it does not observe {@code context}),
     * so receiving the creator's lexical parent instead is not observable by
     * guest code.
     */
    static boolean capturesCreatorContext(
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis) {
        if (analysis == null) {
            return true;
        }
        CanonicalLexicalScope scope = analysis.scopeOf(definition).orElse(null);
        return scope == null
                || requiresPersistentFrameAuthority(
                        definition.body(), definition, analysis, scope, true);
    }

    /**
     * Whether this definition or any descendant may need the inherited lexical
     * chain. This proof is independent of creator-context and ReturnHome needs.
     * Only references proven to belong inside the complete subtree can discard
     * that chain; candidate presence and dynamic lookup remain conservative.
     */
    static boolean requiresInheritedLexicalEnvironment(
            CanonicalClosure definition, CanonicalBindingAnalysis analysis) {
        CanonicalLexicalScope scope = analysis == null
                ? null : analysis.scopeOf(definition).orElse(null);
        return scope == null || dependsOnInheritedEnvironment(definition, analysis, scope);
    }

    /**
     * Conservative proof that the effective body of {@code definition},
     * emitted as the root of {@code effectiveRoot}, executes without reading
     * or observing the Task received from its caller. Independent of the
     * non-suspension proof: neither implies the other.
     *
     * <p>Admitted: a definition whose analysis, scope and effective root all
     * match by identity; ordinary parameters (no default, no rest) owned by
     * that scope; and a body made only of side-effect-free literals, reads of
     * those parameters {@code Resolved} to that scope with {@code DIRECT}
     * access (never presence-checked or selected), guest identity
     * comparisons of admitted operands, and sequences of them. Every other
     * form (calls, sends, member access, nested Closures, construction,
     * intrinsics, returns, assignments, creations, indexing, spreads,
     * Candidate, Dynamic or captured resolutions, any unknown form) and any
     * missing analysis fail closed.
     */
    static boolean provesNoTaskObservation(
            EffectiveRoot effectiveRoot,
            CanonicalSequence body,
            CanonicalClosure definition,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope) {
        if (effectiveRoot == null
                || definition == null
                || analysis == null
                || scope == null
                || effectiveRoot.canonicalRoot() != definition
                || body != definition.body()
                || analysis.scopeOf(definition).orElse(null) != scope) {
            return false;
        }
        java.util.Set<CanonicalBindingIdentity> parameters =
                java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (CanonicalParameter parameter : definition.parameters()) {
            if (parameter.rest() || parameter.defaultValue().isPresent()) {
                return false;
            }
            CanonicalBindingIdentity identity = analysis.identityOf(parameter).orElse(null);
            if (identity == null || identity.owner() != scope) {
                return false;
            }
            parameters.add(identity);
        }
        return observesNoTask(body, analysis, scope, parameters);
    }

    private static boolean observesNoTask(
            CanonicalExpression expression,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            java.util.Set<CanonicalBindingIdentity> parameters) {
        return switch (expression) {
            case CanonicalLiteral literal -> true;
            case CanonicalLookup lookup ->
                    analysis.resolutionOf(lookup).orElse(null)
                                    instanceof CanonicalBindingResolution.Resolved resolved
                            && resolved.identity().owner() == scope
                            && parameters.contains(resolved.identity())
                            && analysis.accessOf(lookup)
                                    == CanonicalBindingAnalysis.LexicalAccess.DIRECT;
            case CanonicalSequence sequence -> {
                for (CanonicalExpression child : sequence.expressions()) {
                    if (!observesNoTask(child, analysis, scope, parameters)) {
                        yield false;
                    }
                }
                yield true;
            }
            // The Identity operation compares representations only; it runs
            // no guest code and reads no execution state.
            case CanonicalIdentity identity ->
                    observesNoTask(identity.left(), analysis, scope, parameters)
                            && observesNoTask(identity.right(), analysis, scope, parameters);
            case CanonicalNotIdentity identity ->
                    observesNoTask(identity.left(), analysis, scope, parameters)
                            && observesNoTask(identity.right(), analysis, scope, parameters);
            default -> false;
        };
    }

    private static boolean dependsOnInheritedEnvironment(
            CanonicalExpression expression,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope subtreeRoot) {
        java.util.function.Predicate<CanonicalExpression> depends =
                child -> dependsOnInheritedEnvironment(child, analysis, subtreeRoot);
        return switch (expression) {
            case CanonicalLiteral literal -> false;
            case CanonicalIntrinsic intrinsic -> true;
            case CanonicalLookup lookup ->
                    !bindingInsideSubtree(analysis.resolutionOf(lookup), subtreeRoot);
            case CanonicalClosure closure ->
                    analysis.scopeOf(closure).isEmpty()
                            || closure.parameters().stream().anyMatch(parameter ->
                                    parameter.defaultValue().map(depends::test).orElse(false))
                            || depends.test(closure.body());
            case CanonicalSequence sequence -> sequence.expressions().stream().anyMatch(depends);
            case CanonicalAssign assign ->
                    (assign.target().isPresent()
                            ? depends.test(assign.target().orElseThrow())
                            : !bindingInsideSubtree(analysis.resolutionOf(assign), subtreeRoot))
                            || depends.test(assign.value());
            case CanonicalCreate create ->
                    create.target().map(depends::test).orElse(false) || depends.test(create.value());
            case CanonicalMultipleCreate create -> depends.test(create.value());
            case CanonicalCall call ->
                    depends.test(call.receiver()) || call.arguments().stream().anyMatch(depends);
            case CanonicalSend send ->
                    depends.test(send.receiver()) || send.arguments().stream().anyMatch(depends);
            case CanonicalSuperSend send -> true;
            case CanonicalMember member -> depends.test(member.receiver());
            case CanonicalReturn returning -> depends.test(returning.value());
            case CanonicalSpread spread -> depends.test(spread.expression());
            case CanonicalNamedArgument named -> depends.test(named.expression());
            case CanonicalIdentity identity -> depends.test(identity.left()) || depends.test(identity.right());
            case CanonicalNotIdentity identity -> depends.test(identity.left()) || depends.test(identity.right());
            case CanonicalDerivedInequality inequality ->
                    depends.test(inequality.left()) || depends.test(inequality.right());
            case CanonicalIndexedAssign assign -> depends.test(assign.receiver())
                    || depends.test(assign.index()) || depends.test(assign.value());
            case CanonicalMapConstruction map -> depends.test(map.factory())
                    || map.entries().stream().anyMatch(entry ->
                            depends.test(entry.key()) || depends.test(entry.value()));
            // Construction/composition can expose lexical authority indirectly.
            case CanonicalObject object -> true;
            case CanonicalCompose compose -> true;
            default -> true;
        };
    }

    private static boolean bindingInsideSubtree(
            Optional<CanonicalBindingResolution> resolution, CanonicalLexicalScope subtreeRoot) {
        CanonicalBindingResolution reference = resolution.orElse(null);
        CanonicalLexicalScope owner;
        if (reference instanceof CanonicalBindingResolution.Resolved resolved) {
            owner = resolved.identity().owner();
        } else if (reference instanceof CanonicalBindingResolution.CapturedResolved captured) {
            owner = captured.identity().owner();
        } else {
            // Candidate and Dynamic do not prove independence of the chain.
            return false;
        }
        for (CanonicalLexicalScope scope = owner; scope != null; scope = scope.outwardScope()) {
            if (scope == subtreeRoot) {
                return true;
            }
        }
        return false;
    }

    private static boolean demandsPersistentFrame(
            CanonicalExpression expression,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            boolean ownBindingsOnly,
            boolean promotable,
            CanonicalInlineStoragePlan.InlinePolicy inline) {
        if (expression instanceof CanonicalLiteral) {
            return false;
        }
        if (expression instanceof CanonicalClosure closure) {
            // PLAT087 A2: a Closure created in an inline region captures only
            // the region's scope frame; the root frame stays virtual.
            if (inline != null) {
                return false;
            }
            // I115 lazy context: a capture is a promotion point, not a demand.
            return !promotable && capturesCreatorContext(closure, analysis);
        }
        if (expression instanceof CanonicalObject
                || expression instanceof CanonicalCompose) {
            return true;
        }
        if (expression instanceof CanonicalIntrinsic intrinsic) {
            // I115 lazy context: observing the context is a promotion point.
            // An inline callback region publishes its own activation's
            // context lazily, so observing it demands nothing of the frame.
            return !promotable
                    && inline == null
                    && intrinsic.kind() == CanonicalIntrinsic.Kind.CONTEXT;
        }
        if (expression instanceof CanonicalLookup lookup) {
            return (ownBindingsOnly || scope.declaresName(lookup.name()))
                    && !resolvedInScope(analysis.resolutionOf(lookup), scope)
                    && !capturedFromInlineRegion(analysis.resolutionOf(lookup), scope, inline)
                    && !(ownBindingsOnly
                            && transportedFreeCell(analysis.resolutionOf(lookup), scope)
                            && analysis.accessOf(lookup)
                                    != CanonicalBindingAnalysis.LexicalAccess.SELECTED);
        }
        if (expression instanceof CanonicalAssign assign) {
            if (assign.target().isPresent()) {
                return demandsPersistentFrame(assign.target().orElseThrow(), analysis, scope, ownBindingsOnly, promotable, inline)
                        || demandsPersistentFrame(assign.value(), analysis, scope, ownBindingsOnly, promotable, inline);
            }
            return ((ownBindingsOnly || scope.declaresName(assign.name()))
                            && !resolvedInScope(analysis.resolutionOf(assign), scope)
                            && !capturedFromInlineRegion(analysis.resolutionOf(assign), scope, inline)
                            && !(ownBindingsOnly
                                    && transportedFreeCell(analysis.resolutionOf(assign), scope)
                                    && analysis.accessOf(assign)
                                            != CanonicalBindingAnalysis.LexicalAccess.SELECTED))
                    || demandsPersistentFrame(assign.value(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalCreate create) {
            if (create.target().isPresent()) {
                return demandsPersistentFrame(create.target().orElseThrow(), analysis, scope, ownBindingsOnly, promotable, inline)
                        || demandsPersistentFrame(create.value(), analysis, scope, ownBindingsOnly, promotable, inline);
            }
            return analysis.identityOf(create)
                            .map(identity -> identity.owner() != scope)
                            .orElse(true)
                    || demandsPersistentFrame(create.value(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalMultipleCreate create) {
            return analysis.identitiesOf(create)
                            .map(identities -> identities.size() != create.names().size()
                                    || identities.stream()
                                            .anyMatch(identity -> identity.owner() != scope))
                            .orElse(true)
                    || demandsPersistentFrame(create.value(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalSequence sequence) {
            return anyDemandsPersistentFrame(sequence.expressions(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalCall call) {
            return demandsPersistentFrame(call.receiver(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || anyDemandsPersistentFrame(call.arguments(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalSend send) {
            // Contextual operands are ordinary Closure boundaries for
            // lexical capture and persistent-frame analysis, except a
            // callback that the same inline policy runs in this region.
            if (operandDemandsPersistentFrame(send, 0, send.receiver(),
                    analysis, scope, ownBindingsOnly, promotable, inline)) {
                return true;
            }
            for (int index = 0; index < send.arguments().size(); index++) {
                if (operandDemandsPersistentFrame(send, index + 1, send.arguments().get(index),
                        analysis, scope, ownBindingsOnly, promotable, inline)) {
                    return true;
                }
            }
            return false;
        }
        if (expression instanceof CanonicalSuperSend superSend) {
            return anyDemandsPersistentFrame(superSend.arguments(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalMember member) {
            return demandsPersistentFrame(member.receiver(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalIdentity identity) {
            return demandsPersistentFrame(identity.left(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || demandsPersistentFrame(identity.right(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalNotIdentity identity) {
            return demandsPersistentFrame(identity.left(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || demandsPersistentFrame(identity.right(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalDerivedInequality inequality) {
            return demandsPersistentFrame(inequality.left(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || demandsPersistentFrame(inequality.right(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalIndexedAssign indexed) {
            return demandsPersistentFrame(indexed.receiver(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || demandsPersistentFrame(indexed.index(), analysis, scope, ownBindingsOnly, promotable, inline)
                    || demandsPersistentFrame(indexed.value(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalMapConstruction map) {
            if (demandsPersistentFrame(map.factory(), analysis, scope, ownBindingsOnly, promotable, inline)) {
                return true;
            }
            for (CanonicalMapConstruction.Entry entry : map.entries()) {
                if (demandsPersistentFrame(entry.key(), analysis, scope, ownBindingsOnly, promotable, inline)
                        || demandsPersistentFrame(entry.value(), analysis, scope, ownBindingsOnly, promotable, inline)) {
                    return true;
                }
            }
            return false;
        }
        if (expression instanceof CanonicalReturn returnExpression) {
            return demandsPersistentFrame(returnExpression.value(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        if (expression instanceof CanonicalSpread spread) {
            return demandsPersistentFrame(spread.expression(), analysis, scope, ownBindingsOnly, promotable, inline);
        }
        return true;
    }

    private static boolean anyDemandsPersistentFrame(
            List<CanonicalExpression> expressions,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            boolean ownBindingsOnly,
            boolean promotable,
            CanonicalInlineStoragePlan.InlinePolicy inline) {
        for (CanonicalExpression expression : expressions) {
            if (demandsPersistentFrame(expression, analysis, scope, ownBindingsOnly, promotable, inline)) {
                return true;
            }
        }
        return false;
    }

    /*
     * An inline callback creates no execution context: its body runs in the
     * region being analyzed, under the same site-aware admission the storage
     * plan and the emission apply. When ordinary dispatch can also create the
     * callback as a genuine Closure, that branch keeps its own demand. Any
     * other operand keeps its ordinary demand.
     */
    private static boolean operandDemandsPersistentFrame(
            CanonicalSend send,
            int position,
            CanonicalExpression operand,
            CanonicalBindingAnalysis analysis,
            CanonicalLexicalScope scope,
            boolean ownBindingsOnly,
            boolean promotable,
            CanonicalInlineStoragePlan.InlinePolicy inline) {
        if (inline != null
                && operand instanceof CanonicalClosure closure
                && inline.admitsInlineCallback(send, position, closure)) {
            return inline.materializesInlineCallback(send, position)
                    && demandsPersistentFrame(
                            closure, analysis, scope, ownBindingsOnly, promotable, inline);
        }
        return demandsPersistentFrame(
                operand, analysis, scope, ownBindingsOnly, promotable, inline);
    }

    /*
     * A reference to an enclosing CELL binding that this Closure's scope
     * carries among its free cells: the Closure captures the scope frame
     * holding it when it is created, so reading or assigning it never needs
     * the creator's execution context.
     */
    private static boolean transportedFreeCell(
            Optional<CanonicalBindingResolution> resolution,
            CanonicalLexicalScope scope) {
        if (resolution.isEmpty()) {
            return false;
        }
        CanonicalBindingIdentity identity;
        if (resolution.orElseThrow() instanceof CanonicalBindingResolution.Resolved resolved) {
            identity = resolved.identity();
        } else if (resolution.orElseThrow()
                instanceof CanonicalBindingResolution.CapturedResolved captured) {
            identity = captured.identity();
        } else {
            return false;
        }
        return CanonicalBindingAnalysis.storageOf(identity) == CanonicalLexicalScope.Storage.CELL
                && CanonicalBindingAnalysis.freeCellsOf(scope).contains(identity);
    }

    /*
     * Inside an inline region, a nested callback that the same policy runs
     * inline reaches a binding of the region by its exact identity, through
     * the region's own BytecodeLocal: no execution context is needed.
     */
    private static boolean capturedFromInlineRegion(
            Optional<CanonicalBindingResolution> resolution,
            CanonicalLexicalScope scope,
            CanonicalInlineStoragePlan.InlinePolicy inline) {
        return inline != null
                && resolution.isPresent()
                && resolution.orElseThrow()
                        instanceof CanonicalBindingResolution.CapturedResolved captured
                && captured.identity().owner() == scope;
    }

    private static boolean resolvedInScope(
            Optional<CanonicalBindingResolution> resolution,
            CanonicalLexicalScope scope) {
        return resolution.isPresent()
                && resolution.orElseThrow() instanceof CanonicalBindingResolution.Resolved resolved
                && resolved.identity().owner() == scope;
    }
}
