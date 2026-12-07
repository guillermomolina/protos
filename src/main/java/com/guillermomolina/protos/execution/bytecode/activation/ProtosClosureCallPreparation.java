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
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.nodes.DirectCallNode;

/**
 * I115: CallTarget services of source Closures for the shared dispatcher
 * ({@link ProtosFunctionCallDispatchers}): resolution of the effective
 * Bytecode CallTarget, projection into the entered Context and deferred plan
 * materialization. It prepares no call, activation or ReturnHome and does no
 * {@code call} lookup.
 */
final class ProtosClosureCallPreparation {
    private ProtosClosureCallPreparation() {}

    /**
     * I115 / PLAT084-C: the effective CallTarget of a source Closure in the entered Context's
     * language, or null when there is none. Resolution order: an already prepared plan owned by
     * that language and admissible for the current publication phase; otherwise the language's
     * executable cache by the plan's inert template; a deferred plan is materialized once first.
     * A published template is projected without installing anything into the Closure. No
     * activation, prepared call, ReturnHome or {@code call} lookup is involved.
     */
    static RootCallTarget functionCallTarget(
            ProtosClosureValue closure,
            ProtosLanguageContext enteredContext) {
        if (closure == null
                || enteredContext == null
                || closure.hasNativeBody()
                || !closure.hasSourceExecutableDefinitionForRuntime()) {
            return null;
        }
        return effectiveExecutionPlan(closure, enteredContext.languageForRuntime())
                .bytecodeActivationTargetForComposition();
    }

    /** The effective executable plan of a source Closure in {@code language}; see above. */
    static ProtosClosureExecutionPlan effectiveExecutionPlan(
            ProtosClosureValue closure, ProtosLanguage language) {
        ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
        if (plan != null
                && plan.languageForRuntime() == language
                && plan.admissibleForCurrentStandardPublication()) {
            return plan;
        }
        return effectiveExecutionPlanSlowPath(closure, plan, language);
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ProtosClosureExecutionPlan effectiveExecutionPlanSlowPath(
            ProtosClosureValue closure, ProtosClosureExecutionPlan prepared, ProtosLanguage language) {
        if (prepared != null) {
            return language.effectiveExecutionPlan(prepared);
        }
        ProtosClosureExecutionPlan.Template published = closure.executionTemplateOrNullForRuntime();
        if (published != null) {
            return language.executionPlanForTemplate(published);
        }
        return language.effectiveExecutionPlan(materializedExecutionPlan(closure));
    }

    /**
     * The effective target of a source Closure for target-keyed dispatch admission when its
     * prepared plan is owned by {@code language} and admissible for the current publication
     * phase, read directly from the actual plan; otherwise null. A deferred plan is never
     * prepared here, and foreign or published-template plans take the template-keyed tier.
     */
    static RootCallTarget effectiveTargetForAdmissionOrNull(
            ProtosClosureValue closure, ProtosLanguage language) {
        ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
        if (plan != null
                && plan.languageForRuntime() == language
                && plan.admissibleForCurrentStandardPublication()) {
            return plan.bytecodeActivationTargetForComposition();
        }
        return null;
    }

    /**
     * The inert template whose projection in {@code language} is the effective executable of
     * {@code closure}: a published template, or the template of a prepared plan that is foreign
     * or of an inadmissible phase. Null for a same-language admissible plan, a native Closure or
     * a deferred plan, which is never prepared here. Immutable template identity is a valid
     * shared cache key: it retains no language, root, Context or guest value.
     */
    static ProtosClosureExecutionPlan.Template projectionTemplateOrNull(
            ProtosClosureValue closure, ProtosLanguage language) {
        ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
        if (plan == null) {
            return closure.isPublishedWithoutPhysicalPlanForRuntime()
                    ? closure.executionTemplateOrNullForRuntime()
                    : null;
        }
        if (plan.languageForRuntime() == language && plan.admissibleForCurrentStandardPublication()) {
            return null;
        }
        return plan.templateForRuntime();
    }

    /** Cache initialization only: the template's projection target in {@code language}. */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static RootCallTarget templateTarget(
            ProtosClosureExecutionPlan.Template template, ProtosLanguage language) {
        return template == null
                ? null
                : language.executionPlanForTemplate(template).bytecodeActivationTargetForComposition();
    }

    /** The deferred plan's rematerializer is not part of partial evaluation. */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ProtosClosureExecutionPlan materializedExecutionPlan(
            ProtosClosureValue closure) {
        return closure.executionPlanForRuntimeInvocation();
    }

    /**
     * Legacy rich/Task preparation resolves a deferred executable before it
     * chooses a home. Ordinary compact dispatcher nodes already hold that
     * target and never enter this cold preparation seam.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static com.guillermomolina.protos.runtime.control.ProtosReturnHome invocationHomeForColdEntry(
            ProtosClosureValue closure) {
        return invocationHomeForColdEntry(closure, false);
    }

    /**
     * The cold entry home in an explicit invocation role. An immediate method
     * invocation never selects the captured home; it resolves its effective
     * root and uses that root's observability proof.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static com.guillermomolina.protos.runtime.control.ProtosReturnHome invocationHomeForColdEntry(
            ProtosClosureValue closure,
            boolean methodInvocation) {
        if ((!methodInvocation && closure.capturedReturnHomeOrNullForRuntime() != null)
                || closure.hasNativeBody()) {
            return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                    false, methodInvocation);
        }
        RootCallTarget target = functionCallTarget(
                closure, ProtosLanguageContext.currentIfEnteredForRuntime());
        ProtosBytecodeRootNode root = ProtosFunctionCallDispatchers.calleeRootOrNull(target);
        return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                root != null && root.returnHomeProvenUnobservable(),
                methodInvocation);
    }

    static DirectCallNode createDirectCallNodeOrNull(RootCallTarget target) {
        return target == null ? null : DirectCallNode.create(target);
    }
}
