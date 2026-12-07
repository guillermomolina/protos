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
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.List;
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
    /**
     * Static description of one source Closure definition, prepared once with
     * its plan: the definition's source span and its declared parameters in
     * order. It holds no syntax tree, default expression, binding analysis,
     * language, root, call target, activation, capture or guest value, so it
     * can be consulted without the canonical definition and without preparing
     * a deferred plan.
     *
     * <p>Identity is the instance identity: two different definitions with
     * the same signature and positions have distinct metadata, and this type
     * is never a key for plan identity.
     */
    public static final class DefinitionMetadata {
        /**
         * One declared parameter. {@code hasDefault} only describes whether
         * the declaration has a default; the default itself is evaluated by
         * the prepared code inside the invocation.
         */
        public record Parameter(String name, boolean rest, boolean hasDefault) {
            public Parameter {
                Objects.requireNonNull(name, "name");
            }
        }

        private final SourceSpan span;
        private final List<Parameter> parameters;

        private DefinitionMetadata(SourceSpan span, List<Parameter> parameters) {
            this.span = Objects.requireNonNull(span, "span");
            this.parameters = List.copyOf(parameters);
        }

        /** Projects the static description of {@code definition}; nothing of it is retained. */
        public static DefinitionMetadata fromCanonical(CanonicalClosure definition) {
            Objects.requireNonNull(definition, "definition");
            List<CanonicalParameter> declared = definition.parameters();
            Parameter[] parameters = new Parameter[declared.size()];
            for (int index = 0; index < parameters.length; index++) {
                CanonicalParameter parameter = declared.get(index);
                parameters[index] = new Parameter(
                        parameter.name(),
                        parameter.rest(),
                        parameter.defaultValue().isPresent());
            }
            return new DefinitionMetadata(definition.span(), List.of(parameters));
        }

        /** The description of a definition read from prepared code. */
        static DefinitionMetadata prepared(SourceSpan span, List<Parameter> parameters) {
            return new DefinitionMetadata(span, parameters);
        }

        public SourceSpan span() {
            return span;
        }

        /** Declared parameters in declaration order; immutable. */
        public List<Parameter> parameters() {
            return parameters;
        }
    }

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
        private final DefinitionMetadata definitionMetadata;
        private final List<String> capturedCellNames;
        private final List<Integer> creatorCellIndices;
        private final ProtosPreparedCode.Member preparedMember;

        Template(
                CanonicalClosure definition,
                Source source,
                CanonicalBindingAnalysis bindingAnalysis,
                boolean mayObserveReturnHome) {
            this.definition = Objects.requireNonNull(definition, "definition");
            this.source = Objects.requireNonNull(source, "source");
            this.bindingAnalysis = Objects.requireNonNull(bindingAnalysis, "bindingAnalysis");
            this.mayObserveReturnHome = mayObserveReturnHome;
            this.definitionMetadata = DefinitionMetadata.fromCanonical(definition);
            this.capturedCellNames = captureNames(definition, bindingAnalysis);
            this.creatorCellIndices = creatorIndices(definition, bindingAnalysis);
            this.preparedMember = null;
        }

        /**
         * Inert definition information of an admitted prepared member.
         * Neither the canonical tree nor any physical executable is retained.
         */
        Template(
                DefinitionMetadata definitionMetadata,
                List<String> capturedCellNames,
                List<Integer> creatorCellIndices,
                Source source,
                boolean mayObserveReturnHome,
                ProtosPreparedCode.Member preparedMember) {
            this.definition = null;
            this.bindingAnalysis = null;
            this.source = Objects.requireNonNull(source, "source");
            this.definitionMetadata =
                    Objects.requireNonNull(definitionMetadata, "definitionMetadata");
            this.capturedCellNames = List.copyOf(capturedCellNames);
            this.creatorCellIndices = List.copyOf(creatorCellIndices);
            this.mayObserveReturnHome = mayObserveReturnHome;
            this.preparedMember =
                    Objects.requireNonNull(preparedMember, "preparedMember");

            List<DefinitionMetadata.Parameter> parameters =
                    definitionMetadata.parameters();
            for (int index = 0; index < parameters.size(); index++) {
                if (parameters.get(index).rest()
                        && index != parameters.size() - 1) {
                    throw new IllegalArgumentException(
                            "rest parameter must be trailing");
                }
            }
        }

        DefinitionMetadata definitionMetadata() {
            return definitionMetadata;
        }

        ProtosPreparedCode.Member preparedMember() {
            return preparedMember;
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

        /** Names in the same order as the Closure's shared captured-cell array. */
        java.util.List<String> capturedCellNamesForTooling() {
            return capturedCellNames;
        }

        private static List<String> captureNames(
                CanonicalClosure definition,
                CanonicalBindingAnalysis bindingAnalysis) {
            return bindingAnalysis.scopeOf(definition)
                    .map(scope -> scope.freeCells().stream()
                            .map(CanonicalBindingIdentity::name).toList())
                    .orElse(java.util.List.of());
        }

        /** Cell positions whose canonical owner is the immediate lexical creator. */
        java.util.List<Integer> creatorCellIndicesForTooling() {
            return creatorCellIndices;
        }

        private static List<Integer> creatorIndices(
                CanonicalClosure definition,
                CanonicalBindingAnalysis bindingAnalysis) {
            var scope = bindingAnalysis.scopeOf(definition).orElse(null);
            if (scope == null || scope.lexicalParent() == null) {
                return java.util.List.of();
            }
            java.util.ArrayList<Integer> indices = new java.util.ArrayList<>();
            int index = 0;
            for (var binding : scope.freeCells()) {
                if (binding.owner() == scope.lexicalParent()) {
                    indices.add(index);
                }
                index++;
            }
            return java.util.List.copyOf(indices);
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

    /**
     * Physical executable reconstructed around a root of a complete
     * prepared Bytecode DSL group.
     */
    static ProtosClosureExecutionPlan prepared(
            Template template,
            ProtosLanguage language,
            ProtosBytecodeRootNode root) {
        return new ProtosClosureExecutionPlan(
                ProtosBytecodeClosureExecutionPlan.prepared(
                        template, language, root));
    }

    ProtosPreparedCode.Member preparedMemberOrNull() {
        return bytecodePlan.template().preparedMember();
    }

    public DefinitionMetadata definitionMetadataForRuntime() {
        return bytecodePlan.template().definitionMetadata();
    }

    CanonicalBindingAnalysis bytecodeBindingAnalysisForTesting() {
        return bytecodePlan.bindingAnalysisForTesting();
    }

    java.util.List<String> capturedCellNamesForTooling() {
        return bytecodePlan.template().capturedCellNamesForTooling();
    }

    java.util.List<Integer> creatorCellIndicesForTooling() {
        return bytecodePlan.template().creatorCellIndicesForTooling();
    }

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
        if (preparedMemberOrNull() != null) {
            throw new IllegalStateException(
                    "prepared code must be projected, never lowered");
        }
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(language, "language");
        return new ProtosClosureExecutionPlan(
                bytecodePlan.rebuildForLanguage(definition, language));
    }

    /**
     * I115-A: the semantic definition this already-built plan was lowered
     * from. A stored fact; nothing is recomputed or reanalyzed.
     */
    public CanonicalClosure definitionForRuntime() {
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
