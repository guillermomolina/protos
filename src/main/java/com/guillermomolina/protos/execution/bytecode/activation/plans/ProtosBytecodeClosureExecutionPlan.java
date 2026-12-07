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
    /** Inert definition information; shared by every language rebuild of this definition. */
    private final ProtosClosureExecutionPlan.Template template;
    private final ProtosLanguage language;
    private final ProtosBytecodeRootNode activationRoot;
    private final RootCallTarget activationTarget;
    /** Standard Object publication state observed when this physical root was lowered. */
    private final boolean loweredAfterStandardPublication;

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
        this(
                new ProtosClosureExecutionPlan.Template(
                        definition, source, bindingAnalysis, mayObserveReturnHome),
                language,
                activationRoot,
                Objects.requireNonNull(activationRoot, "activationRoot")
                        .loweredAfterStandardPublication());
    }

    private ProtosBytecodeClosureExecutionPlan(
            ProtosClosureExecutionPlan.Template template,
            ProtosLanguage language,
            ProtosBytecodeRootNode activationRoot,
            boolean loweredAfterStandardPublication) {
        this.template = Objects.requireNonNull(template, "template");
        this.language =
                Objects.requireNonNull(language, "language");
        CanonicalClosure definition = template.definition();

        for (int index = 0;
                definition != null && index < definition.parameters().size();
                index++) {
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
        this.loweredAfterStandardPublication = loweredAfterStandardPublication;
    }

    /**
     * A physical plan of {@code template} for {@code language}, lowered by the single existing
     * lowerer with the exact stored binding analysis. The template identity is preserved.
     */
    static ProtosBytecodeClosureExecutionPlan lowerForLanguage(
            ProtosClosureExecutionPlan.Template template, ProtosLanguage language) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(language, "language");
        if (template.preparedMember() != null) {
            throw new IllegalStateException(
                    "prepared executable cannot be lowered");
        }
        ProtosBytecodeRootNode root =
                new CanonicalToBytecodeLowerer(
                                language, template.source(), template.bindingAnalysis())
                        .lowerClosureActivationRoot(template.definition());
        return new ProtosBytecodeClosureExecutionPlan(
                template, language, root, root.loweredAfterStandardPublication());
    }

    /**
     * Wraps an existing prepared root without canonicalization,
     * binding analysis or lowering.
     */
    static ProtosBytecodeClosureExecutionPlan prepared(
            ProtosClosureExecutionPlan.Template template,
            ProtosLanguage language,
            ProtosBytecodeRootNode root) {
        if (template.preparedMember() == null) {
            throw new IllegalArgumentException(
                    "prepared executable requires a prepared member");
        }
        return new ProtosBytecodeClosureExecutionPlan(
                template,
                language,
                root,
                root.loweredAfterStandardPublication());
    }

    ProtosClosureExecutionPlan.Template template() {
        return template;
    }

    boolean loweredAfterStandardPublication() {
        return loweredAfterStandardPublication;
    }

    ProtosLanguage language() {
        return language;
    }

    ProtosBytecodeClosureExecutionPlan rebuildForLanguage(
            CanonicalClosure newDefinition,
            ProtosLanguage newLanguage) {
        CanonicalClosure requiredDefinition =
                Objects.requireNonNull(newDefinition, "newDefinition");
        if (requiredDefinition == template.definition()) {
            return lowerForLanguage(template, newLanguage);
        }
        // A reparsed definition is a different emitted definition and gets its own template.
        return new ProtosBytecodeClosureExecutionPlan(
                requiredDefinition,
                Objects.requireNonNull(newLanguage, "newLanguage"),
                template.source(),
                template.bindingAnalysis().rematerializeForReparsedClosure(requiredDefinition));
    }

    CanonicalBindingAnalysis bindingAnalysisForTesting() {
        return template.bindingAnalysis();
    }

    ProtosBytecodeRootNode activationRootForTesting() {
        return activationRoot;
    }

    RootCallTarget activationTargetForComposition() {
        return activationTarget;
    }

    void bind(ProtosActivation activation) {
        bindParameters(template.definitionMetadata().parameters(), activation);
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

    static void bindParameters(
            CanonicalClosure definition,
            ProtosActivation activation) {
        bindParameters(
                ProtosClosureExecutionPlan.DefinitionMetadata
                        .fromCanonical(definition).parameters(),
                activation);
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
