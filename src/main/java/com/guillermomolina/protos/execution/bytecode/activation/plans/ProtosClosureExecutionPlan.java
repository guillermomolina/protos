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
     * A plan rebuilt from prepared code, around the root of a group whose
     * creation has completed. It holds no canonical definition or binding
     * analysis; its projection into another Context goes through that
     * Context's rebuilt groups of the same prepared code.
     */
    static ProtosClosureExecutionPlan prepared(
            DefinitionMetadata definitionMetadata,
            List<String> capturedCellNames,
            List<Integer> creatorCellIndices,
            ProtosLanguage language,
            Source source,
            ProtosBytecodeRootNode bodyRoot,
            boolean mayObserveReturnHome,
            ProtosPreparedCode.Member preparedMember) {
        return new ProtosClosureExecutionPlan(
                new ProtosBytecodeClosureExecutionPlan(
                        definitionMetadata,
                        capturedCellNames,
                        creatorCellIndices,
                        language,
                        source,
                        bodyRoot,
                        mayObserveReturnHome,
                        preparedMember));
    }

    /** The prepared code member of a rebuilt plan; null for a plan lowered from its definition. */
    ProtosPreparedCode.Member preparedMemberOrNull() {
        return bytecodePlan.preparedMember();
    }

    CanonicalBindingAnalysis bytecodeBindingAnalysisForTesting() {
        return bytecodePlan.bindingAnalysisForTesting();
    }

    java.util.List<String> capturedCellNamesForTooling() {
        return bytecodePlan.capturedCellNamesForTooling();
    }

    java.util.List<Integer> creatorCellIndicesForTooling() {
        return bytecodePlan.creatorCellIndicesForTooling();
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
        return !bytecodePlan.mayObserveReturnHome();
    }

    /**
     * Context-local executable projection of this plan's semantic definition for the destination
     * Context's {@code language}. PLAT067-B: the projection uses the same single lowering as the
     * template; only the language instance (and thus the owning Context) differs.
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
     * from. A stored fact; nothing is recomputed or reanalyzed. Kept for the
     * ordinary rematerialization of a plan in another Context; signature,
     * source and capture facts are read from {@link
     * #definitionMetadataForRuntime()} instead. Null for a plan rebuilt from
     * prepared code.
     */
    public CanonicalClosure definitionForRuntime() {
        return bytecodePlan.definition();
    }

    /** The definition metadata prepared once with this plan; never rebuilt. */
    public DefinitionMetadata definitionMetadataForRuntime() {
        return bytecodePlan.definitionMetadata();
    }

    Optional<ProtosLanguage> language() {
        return Optional.of(bytecodePlan.language());
    }

    Optional<Source> source() {
        return Optional.of(bytecodePlan.source());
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
