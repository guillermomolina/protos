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
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.semantic.ast.CanonicalAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalMultipleCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalDerivedInequality;
import com.guillermomolina.protos.semantic.ast.CanonicalExpression;
import com.guillermomolina.protos.semantic.ast.CanonicalIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalIndexedAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalIntrinsic;
import com.guillermomolina.protos.semantic.ast.CanonicalLiteral;
import com.guillermomolina.protos.semantic.ast.CanonicalLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalMember;
import com.guillermomolina.protos.semantic.ast.CanonicalNotIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalObject;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.guillermomolina.protos.semantic.ast.CanonicalReturn;
import com.guillermomolina.protos.semantic.ast.CanonicalCall;
import com.guillermomolina.protos.semantic.ast.CanonicalSend;
import com.guillermomolina.protos.semantic.ast.CanonicalSuperSend;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.Objects;

/**
 * Internal Bytecode DSL execution plan for the first Closure migration seam.
 *
 * <p>PERF006-B2D2 keeps one Bytecode Closure activation root and extends
 * call/send composition recursively through argument expressions in both the
 * ordinary body and default-parameter paths. Supplied arguments still suppress
 * defaults, argument evaluation remains left-to-right/exactly-once, and completed
 * argument/default effects are not replayed across Bytecode suspension.</p>
 */
final class ProtosBytecodeClosureExecutionPlan {
    private final CanonicalClosure definition;
    private final ProtosLanguage language;
    private final Source source;
    private final CanonicalBindingAnalysis bindingAnalysis;
    private final ProtosBytecodeRootNode activationRoot;
    private final RootCallTarget activationTarget;
    /** PERF025: see {@link CanonicalReturnHomeAnalysis}; fixed per definition. */
    private final boolean mayObserveReturnHome;
    /*
     * Static definition and capture facts, prepared once from the definition
     * and the binding analysis this plan received, so runtime consumers never
     * consult the canonical definition or the analysis for them.
     */
    private final ProtosClosureExecutionPlan.DefinitionMetadata definitionMetadata;
    private final java.util.List<String> capturedCellNames;
    private final java.util.List<Integer> creatorCellIndices;
    /*
     * The prepared code member this plan was rebuilt from, or null for a plan
     * lowered from its canonical definition. A rebuilt plan has neither a
     * canonical definition nor a binding analysis.
     */
    private final ProtosPreparedCode.Member preparedMember;

    ProtosBytecodeClosureExecutionPlan(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source) {
        this(
                definition,
                language,
                source,
                CanonicalBindingAnalyzer.analyzeClosure(
                        Objects.requireNonNull(definition, "definition")));
    }

    ProtosBytecodeClosureExecutionPlan(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis) {
        this(
                definition,
                language,
                source,
                Objects.requireNonNull(bindingAnalysis, "bindingAnalysis"),
                new CanonicalToBytecodeLowerer(
                                Objects.requireNonNull(language, "language"),
                                Objects.requireNonNull(source, "source"),
                                bindingAnalysis)
                        .lowerClosureActivationRoot(
                                Objects.requireNonNull(
                                        definition,
                                        "definition")));
    }

    ProtosBytecodeClosureExecutionPlan(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            ProtosBytecodeRootNode activationRoot) {
        this(
                definition,
                language,
                source,
                CanonicalBindingAnalyzer.analyzeClosure(
                        Objects.requireNonNull(definition, "definition")),
                activationRoot);
    }

    /**
     * PERF013 Slice A: exposed (widened from {@code private}) so a lexically
     * nested Closure root built by the shared-group lowering path
     * (backend-private grouping metadata proves the exact whole-tree {@link
     * CanonicalBindingAnalysis} at lowering time) can be wrapped without
     * re-deriving that analysis in isolation, which would lose captured
     * owner/depth metadata (see {@link CanonicalToBytecodeLowerer
     * #bindingAnalysisForNestedClosure}). The {@code (definition, language,
     * source, activationRoot)} overload above intentionally keeps its
     * isolated re-analysis for callers (e.g. focused tests) that hand in a
     * standalone root with no outer lexical context to lose.
     */
    ProtosBytecodeClosureExecutionPlan(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis,
            ProtosBytecodeRootNode activationRoot) {
        this(
                definition,
                language,
                source,
                bindingAnalysis,
                activationRoot,
                CanonicalReturnHomeAnalysis.mayObserveReturnHome(
                        Objects.requireNonNull(definition, "definition")));
    }

    /**
     * I106 (PLAT061-B): variant for a lowerer that already proved {@code
     * mayObserveReturnHome} for this exact {@code definition} ({@link
     * CanonicalCompilationFacts#mayObserveReturnHome}), so the definition fact
     * is not re-derived.
     */
    ProtosBytecodeClosureExecutionPlan(
            CanonicalClosure definition,
            ProtosLanguage language,
            Source source,
            CanonicalBindingAnalysis bindingAnalysis,
            ProtosBytecodeRootNode activationRoot,
            boolean mayObserveReturnHome) {
        this.definition =
                Objects.requireNonNull(definition, "definition");
        this.language =
                Objects.requireNonNull(language, "language");
        this.source =
                Objects.requireNonNull(source, "source");
        this.bindingAnalysis =
                Objects.requireNonNull(bindingAnalysis, "bindingAnalysis");

        for (int index = 0; index < definition.parameters().size(); index++) {
            CanonicalParameter parameter = definition.parameters().get(index);
            if (parameter.rest() && index != definition.parameters().size() - 1) {
                throw new IllegalArgumentException("rest parameter must be trailing");
            }
            if (parameter.defaultValue().isPresent()) {
                CanonicalExpression defaultExpression =
                        parameter.defaultValue().orElseThrow();
                if (!(defaultExpression instanceof CanonicalLiteral)
                        && !(defaultExpression instanceof CanonicalClosure)
                        && !(defaultExpression instanceof CanonicalObject)
                        && !(defaultExpression instanceof CanonicalLookup)
                        && !(defaultExpression instanceof CanonicalIntrinsic)
                        && !(defaultExpression instanceof CanonicalMember)
                        && !(defaultExpression instanceof CanonicalIdentity)
                        && !(defaultExpression instanceof CanonicalNotIdentity)
                        && !(defaultExpression instanceof CanonicalDerivedInequality)
                        && !(defaultExpression instanceof CanonicalCall)
                        && !(defaultExpression instanceof CanonicalSend)
                        && !(defaultExpression instanceof CanonicalReturn)
                        && !(defaultExpression instanceof CanonicalCreate)
                        && !(defaultExpression instanceof CanonicalMultipleCreate)
                        && !(defaultExpression instanceof CanonicalAssign)
                        && !(defaultExpression instanceof CanonicalIndexedAssign)
                        && !(defaultExpression instanceof CanonicalSuperSend)) {
                    throw new UnsupportedOperationException(
                            "PERF006-B2C3B3 default expression is not migrated: "
                                    + defaultExpression.getClass().getSimpleName());
                }
            }
        }

        this.activationRoot =
                Objects.requireNonNull(
                        activationRoot,
                        "activationRoot");
        /*
         * PLAT042 B′: the activation root is itself the tagged semantic
         * Closure root, so its CallTarget is entered directly (one CallTarget
         * per ordinary source Closure call).
         */
        this.activationTarget = activationRoot.getCallTarget();
        this.mayObserveReturnHome = mayObserveReturnHome;
        this.definitionMetadata =
                ProtosClosureExecutionPlan.DefinitionMetadata.fromCanonical(definition);
        this.capturedCellNames = capturedCellNames(definition, bindingAnalysis);
        this.creatorCellIndices = creatorCellIndices(definition, bindingAnalysis);
        this.preparedMember = null;
    }

    /**
     * A plan of prepared code rebuilt in {@code language}: every static fact
     * was prepared when the code was written, so nothing is analyzed,
     * canonicalized or lowered here. {@code activationRoot} belongs to a group
     * whose creation has completed.
     */
    ProtosBytecodeClosureExecutionPlan(
            ProtosClosureExecutionPlan.DefinitionMetadata definitionMetadata,
            java.util.List<String> capturedCellNames,
            java.util.List<Integer> creatorCellIndices,
            ProtosLanguage language,
            Source source,
            ProtosBytecodeRootNode activationRoot,
            boolean mayObserveReturnHome,
            ProtosPreparedCode.Member preparedMember) {
        this.definition = null;
        this.bindingAnalysis = null;
        this.language = Objects.requireNonNull(language, "language");
        this.source = Objects.requireNonNull(source, "source");
        this.definitionMetadata =
                Objects.requireNonNull(definitionMetadata, "definitionMetadata");
        java.util.List<ProtosClosureExecutionPlan.DefinitionMetadata.Parameter> parameters =
                definitionMetadata.parameters();
        for (int index = 0; index < parameters.size(); index++) {
            if (parameters.get(index).rest() && index != parameters.size() - 1) {
                throw new IllegalArgumentException("rest parameter must be trailing");
            }
        }
        this.capturedCellNames = java.util.List.copyOf(capturedCellNames);
        this.creatorCellIndices = java.util.List.copyOf(creatorCellIndices);
        this.activationRoot = Objects.requireNonNull(activationRoot, "activationRoot");
        this.activationTarget = activationRoot.getCallTarget();
        this.mayObserveReturnHome = mayObserveReturnHome;
        this.preparedMember = Objects.requireNonNull(preparedMember, "preparedMember");
    }

    /** The prepared code member of a rebuilt plan, or null for a lowered plan. */
    ProtosPreparedCode.Member preparedMember() {
        return preparedMember;
    }

    CanonicalClosure definition() {
        return definition;
    }

    ProtosClosureExecutionPlan.DefinitionMetadata definitionMetadata() {
        return definitionMetadata;
    }

    /** Names in the same order as the Closure's shared captured-cell array. */
    java.util.List<String> capturedCellNamesForTooling() {
        return capturedCellNames;
    }

    /** Cell positions whose canonical owner is the immediate lexical creator. */
    java.util.List<Integer> creatorCellIndicesForTooling() {
        return creatorCellIndices;
    }

    private static java.util.List<String> capturedCellNames(
            CanonicalClosure definition,
            CanonicalBindingAnalysis bindingAnalysis) {
        return bindingAnalysis.scopeOf(definition)
                .map(scope -> scope.freeCells().stream()
                        .map(CanonicalBindingIdentity::name).toList())
                .orElse(java.util.List.of());
    }

    private static java.util.List<Integer> creatorCellIndices(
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

    ProtosLanguage language() {
        return language;
    }

    Source source() {
        return source;
    }

    ProtosBytecodeClosureExecutionPlan rebuildForLanguage(
            CanonicalClosure newDefinition,
            ProtosLanguage newLanguage) {
        if (preparedMember != null) {
            throw new IllegalStateException(
                    "a prepared plan is projected from its prepared code, never lowered");
        }
        CanonicalClosure requiredDefinition =
                Objects.requireNonNull(newDefinition, "newDefinition");
        CanonicalBindingAnalysis analysisForDefinition =
                requiredDefinition == definition
                        ? bindingAnalysis
                        : bindingAnalysis.rematerializeForReparsedClosure(
                                requiredDefinition);
        return new ProtosBytecodeClosureExecutionPlan(
                requiredDefinition,
                Objects.requireNonNull(newLanguage, "newLanguage"),
                source,
                analysisForDefinition);
    }

    CanonicalBindingAnalysis bindingAnalysisForTesting() {
        return bindingAnalysis;
    }

    ProtosBytecodeRootNode activationRootForTesting() {
        return activationRoot;
    }

    RootCallTarget activationTargetForComposition() {
        return activationTarget;
    }

    boolean mayObserveReturnHome() {
        return mayObserveReturnHome;
    }

    void bind(ProtosActivation activation) {
        bindParameters(definitionMetadata.parameters(), activation);
    }

    private static void bindParameters(
            java.util.List<ProtosClosureExecutionPlan.DefinitionMetadata.Parameter> parameters,
            ProtosActivation activation) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(activation, "activation");
        for (int parameterIndex = 0; parameterIndex < parameters.size(); parameterIndex++) {
            ProtosClosureExecutionPlan.DefinitionMetadata.Parameter parameter =
                    parameters.get(parameterIndex);
            if (parameter.hasDefault()) {
                throw new UnsupportedOperationException(
                        "PERF006-B2C3B2 direct Java bind helper does not execute default expressions");
            }
        }
        java.util.List<?> supplied =
                activation.suppliedArgumentsForRuntime();
        ProtosPrelude prelude =
                activation.prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "parameter binding requires an owning Core prelude"));

        int suppliedIndex = 0;
        for (int parameterIndex = 0; parameterIndex < parameters.size(); parameterIndex++) {
            ProtosClosureExecutionPlan.DefinitionMetadata.Parameter parameter =
                    parameters.get(parameterIndex);
            if (parameter.rest()) {
                ProtosArrayValue rest =
                        prelude.newFrozenArray(
                                supplied.subList(
                                        Math.min(suppliedIndex, supplied.size()),
                                        supplied.size()));
                createParameterSlot(
                        activation,
                        parameter.name(),
                        rest);
                suppliedIndex = supplied.size();
                continue;
            }

            // D203: an unsupplied position binds canonical null; excess is ignored.
            createParameterSlot(
                    activation,
                    parameter.name(),
                    suppliedIndex < supplied.size()
                            ? supplied.get(suppliedIndex)
                            : ProtosNullValue.INSTANCE);
            suppliedIndex++;
        }
    }

    private static void createParameterSlot(
            ProtosActivation activation,
            String name,
            Object value) {
        try {
            activation.createCurrentLocalSlotForRuntime(name, value);
        } catch (IllegalStateException invalidCreation) {
            throw new ProtosSignalException(
                    ProtosCoreErrors.newError(activation));
        }
    }

    /**
     * Execute through the PLAT060-B5 ordinary Closure-call ABI with the
     * exact invocation activation already published in frame argument 0
     * ({@link ProtosFrameArguments#publishedInvocation}).
     */
    Object executeActivation(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        // A control transfer leaving the call propagates as the original object.
        return ProtosNumericValueSupport.guestValue(
                activationTarget.call(
                        ProtosFrameArguments.publishedInvocation(activation, activationTarget)));
    }
}
