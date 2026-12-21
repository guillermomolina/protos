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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.Objects;
import java.util.Optional;

/**
 * The physical executable of one source Closure definition for one {@link ProtosLanguage}
 * instance.
 *
 * <p>PLAT084-C separates the inert {@link Template} (canonical definition, source, binding
 * analysis, ReturnHome fact and lexical tooling metadata) from the physical plan (language,
 * activation root and CallTarget). A template never retains a language, root, CallTarget,
 * Context, activation or guest value, so it may be referenced by globally published Closures and
 * used as a language executable-cache key without retaining a foreign Engine. Rebuilding a
 * physical plan for another language keeps the same template identity.
 */
public final class ProtosClosureExecutionPlan {
    private final ProtosBytecodeClosureExecutionPlan bytecodePlan;

    /**
     * Language-independent definition information of one emitted source Closure. Identity is the
     * definition identity: independently emitted definitions are never merged, even when their
     * syntax, span or text are equal.
     */
    public static final class Template {
        private final CanonicalClosure definition;
        private final Source source;
        private final CanonicalBindingAnalysis bindingAnalysis;
        private final boolean mayObserveReturnHome;

        Template(
                CanonicalClosure definition,
                Source source,
                CanonicalBindingAnalysis bindingAnalysis,
                boolean mayObserveReturnHome) {
            this.definition = Objects.requireNonNull(definition, "definition");
            this.source = Objects.requireNonNull(source, "source");
            this.bindingAnalysis = Objects.requireNonNull(bindingAnalysis, "bindingAnalysis");
            this.mayObserveReturnHome = mayObserveReturnHome;
        }

        CanonicalClosure definition() {
            return definition;
        }

        Source source() {
            return source;
        }

        CanonicalBindingAnalysis bindingAnalysis() {
            return bindingAnalysis;
        }

        boolean mayObserveReturnHome() {
            return mayObserveReturnHome;
        }

        /** PERF025 definition-level proof; never prepares executable code. */
        public boolean returnHomeProvenUnobservableForRuntime() {
            return !mayObserveReturnHome;
        }

        /**
         * The captured bindings this Closure reaches, each with its depth from
         * the Closure's declaration scope frame and its slot there.
         */
        java.util.List<CapturedBindingForTooling> capturedBindingsForTooling() {
            return bindingAnalysis.scopeOf(definition)
                    .map(scope -> scope.freeCells().stream()
                            .map(binding -> new CapturedBindingForTooling(
                                    binding.name(),
                                    scope.declarationScopeDepth(binding),
                                    binding.owner().scopeSlotOf(binding.name())))
                            .toList())
                    .orElse(java.util.List.of());
        }

        /** Whether the Closure's declaration scope frame is owned by its immediate lexical creator. */
        boolean declaredInCreatorScopeForTooling() {
            var scope = bindingAnalysis.scopeOf(definition).orElse(null);
            return scope != null
                    && scope.lexicalParent() != null
                    && scope.enclosingScopeFrameOwner() == scope.lexicalParent();
        }
    }

    private ProtosClosureExecutionPlan(
            ProtosBytecodeClosureExecutionPlan bytecodePlan) {
        this.bytecodePlan =
                Objects.requireNonNull(bytecodePlan, "bytecodePlan");
    }

    static ProtosClosureExecutionPlan bytecode(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definition,
                        language,
                        source));
    }

    static ProtosClosureExecutionPlan bytecode(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definition,
                        language,
                        source,
                        bindingAnalysis));
    }

    static ProtosClosureExecutionPlan bytecode(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            ProtosBytecodeRootNode bodyRoot) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definition,
                        language,
                        source,
                        bodyRoot));
    }

    /**
     * PERF013 Slice A: variant for a Closure root built by the shared-group
     * lowering path, which already proved the exact whole-tree {@code
     * bindingAnalysis} while lowering {@code bodyRoot} and must not have it
     * re-derived in isolation.
     */
    static ProtosClosureExecutionPlan bytecode(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis,
            ProtosBytecodeRootNode bodyRoot) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definition,
                        language,
                        source,
                        bindingAnalysis,
                        bodyRoot));
    }

    /**
     * I106 (PLAT061-B): as above, with the ReturnHome observability of
     * {@code definition} already proven by the lowering unit.
     */
    static ProtosClosureExecutionPlan bytecode(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis,
            ProtosBytecodeRootNode bodyRoot,
            boolean mayObserveReturnHome) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definition,
                        language,
                        source,
                        bindingAnalysis,
                        bodyRoot,
                        mayObserveReturnHome));
    }

    CanonicalBindingAnalysis bytecodeBindingAnalysisForTesting() {
        return bytecodePlan.bindingAnalysisForTesting();
    }

    /** One captured binding of a Closure, as tooling reads it live from its scope frame. */
    record CapturedBindingForTooling(String name, int depth, int slot) {}

    /** The inert definition information of this plan; identical across language rebuilds. */
    public Template templateForRuntime() {
        return bytecodePlan.template();
    }

    /**
     * Whether this plan was lowered after the standard Object root was published. Postpublication
     * lowering may rely on the frozen standard selections; prepublication code never does.
     */
    boolean loweredAfterStandardPublication() {
        return bytecodePlan.loweredAfterStandardPublication();
    }

    /**
     * Whether this already-built plan may execute now; the single phase rule of {@link
     * ProtosBytecodeRootNode#admissibleForCurrentStandardPublication}, applied to its root.
     */
    boolean admissibleForCurrentStandardPublication() {
        return bytecodePlan.activationRootForTesting().admissibleForCurrentStandardPublication();
    }

    /*
     * I218: whether this plan's root is a callback literal declared over its
     * declaring root's materialized frame; such a plan is never lowered again
     * from its template.
     */
    boolean declaredOverMaterializedFrame() {
        return bytecodePlan.activationRootForTesting().declaredOverMaterializedFrame();
    }

    /**
     * Lowers {@code template} for {@code language} through the single existing lowerer, with the
     * exact stored binding analysis. Used by the language executable cache on a projection miss.
     */
    static ProtosClosureExecutionPlan lowerForLanguage(Template template, ProtosLanguage language) {
        return new ProtosClosureExecutionPlan(
                ProtosBytecodeClosureExecutionPlan.lowerForLanguage(template, language));
    }

    /**
     * The effective executable of a Closure published with only its inert {@code template}, in
     * the currently entered language. It is never installed back into the published Closure.
     */
    public static ProtosClosureExecutionPlan projectionForEnteredLanguage(Template template) {
        Objects.requireNonNull(template, "template");
        ProtosLanguageContext context = ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException(
                    "a published source Closure requires an entered Protos Context to execute");
        }
        return context.languageForRuntime().executionPlanForTemplate(template);
    }

    Object executeBytecodeActivationForTesting(
            com.guillermomolina.protos.runtime.ProtosActivation activation) {
        return bytecodePlan.executeActivation(activation);
    }

    ProtosBytecodeRootNode bytecodeActivationRootForTesting() {
        return bytecodePlan.activationRootForTesting();
    }

    /**
     * D205 (LIB022-B): the physical activation root of this already-built plan, for explicit
     * {@code std:inspect} diagnostics only. It neither calls the target nor prepares an
     * activation, and the root never becomes a guest value.
     */
    ProtosBytecodeRootNode bytecodeActivationRootForInspection() {
        return bytecodePlan.activationRootForTesting();
    }

    RootCallTarget bytecodeActivationTargetForComposition() {
        return bytecodePlan.activationTargetForComposition();
    }

    /**
     * PERF025: true only when the source definition is statically proven to
     * never let a non-local return target the return home an owning
     * invocation establishes, so that home need not be materialized.
     */
    public boolean returnHomeProvenUnobservableForRuntime() {
        return !bytecodePlan.template().mayObserveReturnHome();
    }

    /**
     * Executable projection of this plan's semantic definition for {@code language}. PLAT067-B:
     * the projection uses the same single lowering; only the language instance differs. The same
     * definition keeps the same inert template identity.
     */
    ProtosClosureExecutionPlan rebuildBytecodeForLanguage(
            CanonicalClosure definition,
            ProtosLanguage language) {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(language, "language");
        return new ProtosClosureExecutionPlan(
                bytecodePlan.rebuildForLanguage(definition, language));
    }

    /**
     * I115-A: the semantic definition this already-built plan was lowered
     * from. A stored fact; nothing is recomputed or reanalyzed.
     */
    CanonicalClosure definitionForRuntime() {
        return bytecodePlan.template().definition();
    }

    Optional<ProtosLanguage> language() {
        return Optional.of(bytecodePlan.language());
    }

    /** Allocation-free owning language of this physical plan. */
    ProtosLanguage languageForRuntime() {
        return bytecodePlan.language();
    }

    Optional<Source> source() {
        return Optional.of(bytecodePlan.template().source());
    }

    public void bind(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        bytecodePlan.bind(activation);
    }

    public Object executeBody(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        return bytecodePlan.executeActivation(activation);
    }
}
