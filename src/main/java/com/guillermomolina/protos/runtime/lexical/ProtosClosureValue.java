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

package com.guillermomolina.protos.runtime;

import com.guillermomolina.protos.execution.ProtosClosureExecutionPlan;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.callables.ProtosSuspensionCapableNativeClosureBody;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.execution.ProtosBuiltinDeclaration;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.List;
import java.util.Objects;

public final class ProtosClosureValue extends ProtosObjectValue {
    private final CanonicalClosure definition;
    private final ProtosLexicalEnvironment capturedEnvironment;
    private final Object capturedReceiver;
    private final ProtosObjectValue methodHome;
    private final ProtosReturnHome returnHome;
    private final ProtosPrelude prelude;
    private final ProtosModuleKey definingModuleKey;
    private volatile ProtosClosureExecutionPlan executionPlan;
    private final java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer;
    private final ProtosNativeClosureBody nativeBody;
    /*
     * Inert static declaration of the implementation a native Closure carries: a builtin
     * declaration, or the wrapper declaration of an externally supplied host callable. It names
     * code, never the slot the Closure was read from, and survives aliasing, extraction,
     * projection and rebinding. Null for source Closures.
     */
    private final ProtosBuiltinDeclaration builtinDeclaration;
    /*
     * PLAT084-C: the inert definition information of a source Closure whose physical plan was
     * detached when it became globally published (the standard Object root graph). Such a
     * Closure obtains its executable from the entered language on each invocation and never
     * installs a resolved physical plan back into its own state. Null for every other Closure.
     */
    private volatile ProtosClosureExecutionPlan.Template publishedTemplate;

    /*
     * The materialized frame of the activation that created this Closure,
     * or null when the Closure captures no binding of an enclosing Closure
     * activation (or is a P projection, whose captures never cross). Outer
     * bindings are read and written in that frame at a depth fixed by the
     * lowering; values are never copied here.
     */
    private final MaterializedFrame declarationFrame;

    /*
     * I115-H4-B EXPERIMENTAL (code stability assumption):
     * stability of this instance's executable target. Allocated only if a direct-call cache
     * requests it; invalidated when a plan that changes the executable
     * target is installed. Object.call, ReturnHome and Prelude changes do
     * not invalidate it.
     */
    private Assumption codeStableAssumption;

    public ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver) {
        this(definition, capturedLexicalContexts, capturedReceiver, null, null, null, null, null, null);
    }

    public ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosReturnHome returnHome) {
        this(
                definition,
                capturedLexicalContexts,
                capturedReceiver,
                null,
                returnHome,
                null,
                null,
                null,
                null);
    }

    public ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude) {
        this(
                definition,
                capturedLexicalContexts,
                capturedReceiver,
                methodHome,
                returnHome,
                prelude,
                null,
                null,
                null);
    }

    public ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan) {
        this(definition, capturedLexicalContexts, capturedReceiver, methodHome, returnHome, prelude, executionPlan, null, null);
    }

    private ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosNativeClosureBody nativeBody,
            ProtosBuiltinDeclaration builtinDeclaration) {
        this(
                definition,
                capturedLexicalContexts,
                capturedReceiver,
                methodHome,
                returnHome,
                prelude,
                executionPlan,
                nativeBody,
                builtinDeclaration,
                null);
    }

    private ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosNativeClosureBody nativeBody,
            ProtosBuiltinDeclaration builtinDeclaration,
            java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer) {
        this(definition, capturedLexicalContexts, capturedReceiver, methodHome, returnHome,
                prelude, executionPlan, nativeBody, builtinDeclaration, executionPlanRematerializer, null, null);
    }

    private ProtosClosureValue(
            CanonicalClosure definition,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosNativeClosureBody nativeBody,
            ProtosBuiltinDeclaration builtinDeclaration,
            java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer,
            ProtosModuleKey definingModuleKey,
            MaterializedFrame declarationFrame) {
        this(
                definition,
                ProtosLexicalEnvironment.ofContexts(capturedLexicalContexts),
                capturedReceiver,
                methodHome,
                returnHome,
                prelude,
                executionPlan,
                nativeBody,
                builtinDeclaration,
                executionPlanRematerializer,
                definingModuleKey,
                declarationFrame);
    }

    /**
     * PERF025 Closure-literal materialization: captures the creating
     * activation's lexical environment by reference, without materializing
     * any guest context or copying the outer chain.
     */
    public ProtosClosureValue(
            CanonicalClosure definition,
            ProtosLexicalEnvironment capturedEnvironment,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan) {
        this(definition, capturedEnvironment, capturedReceiver, methodHome, returnHome,
                prelude, executionPlan, null, null, null);
    }

    /** D242: captures the lexical SOURCE/MODULE origin at closure creation. */
    public ProtosClosureValue(
            CanonicalClosure definition,
            ProtosLexicalEnvironment capturedEnvironment,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosModuleKey definingModuleKey) {
        this(definition, capturedEnvironment, capturedReceiver, methodHome, returnHome,
                prelude, executionPlan, definingModuleKey, null);
    }

    public ProtosClosureValue(
            CanonicalClosure definition,
            ProtosLexicalEnvironment capturedEnvironment,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosModuleKey definingModuleKey,
            MaterializedFrame declarationFrame) {
        this(definition, capturedEnvironment, capturedReceiver, methodHome, returnHome,
                prelude, executionPlan, null, null, null, definingModuleKey,
                declarationFrame);
    }

    private ProtosClosureValue(
            CanonicalClosure definition,
            ProtosLexicalEnvironment capturedEnvironment,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosNativeClosureBody nativeBody,
            ProtosBuiltinDeclaration builtinDeclaration,
            java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer) {
        this(definition, capturedEnvironment, capturedReceiver, methodHome, returnHome,
                prelude, executionPlan, nativeBody, builtinDeclaration, executionPlanRematerializer, null, null);
    }

    private ProtosClosureValue(
            CanonicalClosure definition,
            ProtosLexicalEnvironment capturedEnvironment,
            Object capturedReceiver,
            ProtosObjectValue methodHome,
            ProtosReturnHome returnHome,
            ProtosPrelude prelude,
            ProtosClosureExecutionPlan executionPlan,
            ProtosNativeClosureBody nativeBody,
            ProtosBuiltinDeclaration builtinDeclaration,
            java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer,
            ProtosModuleKey definingModuleKey,
            MaterializedFrame declarationFrame) {
        // Storage invariant: every Closure is built with the ordinary object
        // authority, so slots created later are properties of this same
        // object and its Shape describes them. No Closure construction path
        // installs an external lexical authority. A different representation
        // must use a separate admission path for shape-specialized call
        // selection instead of silently changing this contract.
        super(ProtosObjectValue.rootObject());
        this.definition = definition;
        this.capturedEnvironment = capturedEnvironment;
        this.capturedReceiver =
                Objects.requireNonNull(capturedReceiver, "capturedReceiver");
        this.methodHome = methodHome;
        this.returnHome = returnHome;
        this.prelude = prelude;
        this.executionPlan = executionPlan;
        this.executionPlanRematerializer = executionPlanRematerializer;
        this.nativeBody = nativeBody;
        this.builtinDeclaration = builtinDeclaration;
        this.definingModuleKey = definingModuleKey;
        this.declarationFrame = declarationFrame;
    }

    /**
     * I115-H (EXPERIMENTAL, PLAT066-C): minimal materialization of a source
     * Closure the lowering classified as not capturing its creator's context
     * ({@code capturesCreatorContext == false}): its definition and prepared
     * plan, the stable root receiver, its creator's Prelude, and no captured
     * lexical environment, methodHome, ReturnHome or plan rematerializer.
     * Never used for a capturing Closure, and other constructions keep their
     * contract.
     *
     * <p>The creator's Prelude is retained as a plain reference, like the
     * module globals every function value keeps, so an invocation without a
     * transporting caller (host entry, Task, embedding) still owns its Core.
     * It is {@code null} only when the creator itself had none admitted.
     *
     * <p>NORMATIVE DIVERGENCE (not an established equivalence): the creator's
     * receiver, methodHome and ReturnHome are not retained.
     */
    public static ProtosClosureValue experimentalNonCapturing(
            CanonicalClosure definition,
            ProtosClosureExecutionPlan executionPlan,
            ProtosModuleKey definingModuleKey,
            ProtosPrelude prelude) {
        return experimentalNonCapturing(
                definition, executionPlan, definingModuleKey, prelude,
                null);
    }

    public static ProtosClosureValue experimentalNonCapturing(
            CanonicalClosure definition,
            ProtosClosureExecutionPlan executionPlan,
            ProtosModuleKey definingModuleKey,
            ProtosPrelude prelude,
            MaterializedFrame declarationFrame) {
        return new ProtosClosureValue(
                Objects.requireNonNull(definition, "definition"),
                (ProtosLexicalEnvironment) null,
                ProtosObjectValue.rootObject(),
                null,
                null,
                prelude,
                Objects.requireNonNull(executionPlan, "executionPlan"),
                null,
                null,
                null,
                definingModuleKey,
                declarationFrame);
    }

    /**
     * Creates one native Closure of the statically declared builtin {@code declaration}; the
     * body carries the installation state of this installation.
     */
    public static ProtosClosureValue nativeClosure(
            ProtosBuiltinDeclaration declaration, ProtosNativeClosureBody body) {
        if (Objects.requireNonNull(declaration, "declaration").isExternalWrapper()) {
            throw new IllegalArgumentException("builtin declaration required: " + declaration);
        }
        return newNative(declaration, body);
    }

    /**
     * Creates one native Closure for a callable supplied by host code (embedding, tooling,
     * tests). Its executable is the external-callable wrapper; the callable itself is the
     * invocation's body. Never used to install a standard guest builtin.
     */
    public static ProtosClosureValue externalClosure(ProtosNativeClosureBody body) {
        return newNative(ProtosBuiltinDeclaration.EXTERNAL_CALLABLE, body);
    }

    /**
     * Creates one suspension-capable native Closure of the builtin {@code declaration}.
     *
     * <p>The ordinary body remains the established evaluator/non-Task entry. The continuation
     * body is reachable only through the Bytecode composed invocation path when an Actor-local
     * Task is present. Both entries are carried by one implementation object, so ordinary
     * extraction, aliasing, parallel projection and method rebinding preserve exact capability
     * provenance.
     */
    public static ProtosClosureValue suspensionCapableNativeClosure(
            ProtosBuiltinDeclaration declaration,
            ProtosNativeClosureBody ordinaryBody,
            ProtosNativeClosureBody continuationBody) {
        if (Objects.requireNonNull(declaration, "declaration").isExternalWrapper()) {
            throw new IllegalArgumentException("builtin declaration required: " + declaration);
        }
        return newNative(declaration, suspensionCapable(ordinaryBody, continuationBody));
    }

    /** As {@link #externalClosure}, for a host callable with a continuation entry. */
    public static ProtosClosureValue suspensionCapableExternalClosure(
            ProtosNativeClosureBody ordinaryBody,
            ProtosNativeClosureBody continuationBody) {
        return newNative(
                ProtosBuiltinDeclaration.EXTERNAL_SUSPENSION_CAPABLE_CALLABLE,
                suspensionCapable(ordinaryBody, continuationBody));
    }

    private static ProtosClosureValue newNative(
            ProtosBuiltinDeclaration declaration, ProtosNativeClosureBody body) {
        return new ProtosClosureValue(null, List.of(), ProtosObjectValue.rootObject(), null, null, null, null,
                Objects.requireNonNull(body, "body"), declaration);
    }

    private static ProtosSuspensionCapableNativeClosureBody suspensionCapable(
            ProtosNativeClosureBody ordinaryBody,
            ProtosNativeClosureBody continuationBody) {
        ProtosNativeClosureBody ordinary = Objects.requireNonNull(ordinaryBody, "ordinaryBody");
        ProtosNativeClosureBody continuation =
                Objects.requireNonNull(continuationBody, "continuationBody");
        return new ProtosSuspensionCapableNativeClosureBody() {
            @Override
            public Object execute(ProtosActivation activation, List<?> supplied) {
                return ordinary.execute(activation, supplied);
            }

            @Override
            public Object executeForBytecodeContinuation(
                    ProtosActivation activation, List<?> supplied) {
                return continuation.execute(activation, supplied);
            }
        };
    }

    /** Lexical import origin, or null for native/host-supplied Closures. */
    public ProtosModuleKey definingModuleKeyOrNullForRuntime() {
        return definingModuleKey;
    }

    public CanonicalClosure definition() {
        return definition;
    }

    /**
     * Cold compatibility projection of the captured lexical chain as context
     * objects; materializes every captured context.
     */
    public List<ProtosObjectValue> capturedLexicalContexts() {
        return ProtosLexicalEnvironment.contextsOf(capturedEnvironment);
    }

    /** Innermost captured lexical scope, or {@code null} when none is captured. */
    public ProtosLexicalEnvironment capturedLexicalEnvironmentForRuntime() {
        return capturedEnvironment;
    }

    public Object capturedReceiver() {
        return capturedReceiver;
    }

    public java.util.Optional<ProtosObjectValue> methodHome() {
        return java.util.Optional.ofNullable(methodHome);
    }

    /** The captured method home, or {@code null}; never allocates an Optional. */
    public ProtosObjectValue methodHomeOrNullForRuntime() {
        return methodHome;
    }

    public java.util.Optional<ProtosReturnHome> returnHome() {
        return java.util.Optional.ofNullable(returnHome);
    }

    /**
     * I115-A: exactly {@link #returnHome()}'s value, or {@code null} when this
     * Closure captured no home, without allocating an {@code Optional}. The
     * field is final, so call specialization may classify it once. This never
     * selects or creates a home, prepares a plan, consults a Context or
     * publishes an Activation; the identity is exact, including the internal
     * unobservable markers. A non-null answer is a captured home, owned by
     * another invocation, never one owned by an invocation of this Closure.
     */
    public ProtosReturnHome capturedReturnHomeOrNullForRuntime() {
        return returnHome;
    }

    /**
     * The return home an invocation of this Closure runs under: the captured
     * home when one is captured; otherwise a home the invocation owns. PERF025:
     * an owned home of a source-backed Closure whose prepared plan proves it
     * unobservable is the non-materialized {@link ProtosReturnHome#unobservable()}
     * marker. Native bodies are opaque to that proof, and a plan that is not
     * yet prepared is not consulted, so both keep a fresh physical home.
     */
    public ProtosReturnHome invocationReturnHomeForRuntime() {
        if (returnHome != null) {
            return returnHome;
        }
        ProtosClosureExecutionPlan.Template template = executionTemplateOrNullForRuntime();
        if (nativeBody == null
                && template != null
                && template.returnHomeProvenUnobservableForRuntime()) {
            return ProtosReturnHome.unobservable();
        }
        return new ProtosReturnHome();
    }

    /**
     * Selects a home under the proof of the exact executable selected by the
     * caller. This does not prepare a deferred plan or change lexical capture.
     * A missing proof is conservative, even if another plan was prepared.
     */
    public ProtosReturnHome invocationReturnHomeUnderTemplateProofForRuntime(
            boolean templateProvenUnobservable) {
        return invocationReturnHomeUnderTemplateProofForRuntime(
                templateProvenUnobservable, false);
    }

    /**
     * Selects the effective home of one invocation in an explicit invocation
     * role. An ordinary invocation runs under the captured home when one is
     * captured. An immediate method invocation always establishes its own home
     * (CALLABLES §§9–14): a captured home, which belongs to the invocation that
     * created this Closure, never overrides it, and it is neither inspected
     * nor replaced here.
     */
    public ProtosReturnHome invocationReturnHomeUnderTemplateProofForRuntime(
            boolean templateProvenUnobservable,
            boolean methodInvocation) {
        if (!methodInvocation && returnHome != null) {
            return returnHome;
        }
        if (nativeBody == null
                && definition != null
                && templateProvenUnobservable) {
            return ProtosReturnHome.unobservable();
        }
        return new ProtosReturnHome();
    }

    /**
     * PLAT070: whether an invocation of this Closure owns the home {@link
     * #invocationReturnHomeForRuntime} answers, i.e. the Closure captured none.
     */
    public boolean ownsInvocationReturnHomeForRuntime() {
        return returnHome == null;
    }

    /**
     * Whether an invocation of this Closure in the given role owns its
     * effective home: an immediate method invocation always does; an ordinary
     * invocation does only when the Closure captured none.
     */
    public boolean ownsInvocationReturnHomeForRuntime(boolean methodInvocation) {
        return methodInvocation || returnHome == null;
    }

    /**
     * I114: exactly {@code invocationReturnHomeForRuntime() ==
     * ProtosReturnHome.unobservable()}, without obtaining or constructing a
     * home and without rematerializing the execution plan. Admission decisions
     * use this so a rejected Closure never allocates a physical home.
     */
    public boolean hasUnobservableInvocationReturnHomeForRuntime() {
        if (returnHome != null) {
            return returnHome == ProtosReturnHome.unobservable();
        }
        if (nativeBody != null) {
            return false;
        }
        ProtosClosureExecutionPlan.Template template = executionTemplateOrNullForRuntime();
        return template != null && template.returnHomeProvenUnobservableForRuntime();
    }


    /**
     * I115-C: per-instance ReturnHome eligibility under an
     * already validated source executable template.
     *
     * The caller must have established that this Closure is
     * source-backed and uses the exact cached template.
     *
     * The template's non-observability proof is immutable.
     * The captured ReturnHome is final. Consequently the
     * caller needs no per-instance volatile execution-plan
     * lookup to classify this home.
     *
     * A real captured home always rejects the direct
     * unobservable-home route, even when the template itself
     * cannot observe a newly owned home.
     */
    public boolean hasUnobservableReturnHomeUnderTemplateProofForRuntime(
            boolean templateProvenUnobservable) {
        ProtosReturnHome capturedHome = returnHome;
        return capturedHome == ProtosReturnHome.unobservable()
                || (capturedHome == null && templateProvenUnobservable);
    }

    public java.util.Optional<ProtosPrelude> prelude() {
        return java.util.Optional.ofNullable(prelude);
    }

    /**
     * PERF038-E: exactly {@link #prelude()}'s value, or {@code null} when the
     * Closure captured none, without allocating an {@code Optional} on
     * compiled runtime paths. The prelude is final.
     */
    public ProtosPrelude preludeOrNullForRuntime() {
        return prelude;
    }

    public java.util.Optional<ProtosClosureExecutionPlan> executionPlan() {
        return java.util.Optional.ofNullable(executionPlan);
    }

    /**
     * I115-A: exactly the currently prepared execution plan, or {@code null}
     * when none is prepared yet. Never runs the rematerializer, synchronizes,
     * or projects to another Context, so reading it cannot make a deferred
     * plan eager.
     */
    @Override
    void localSlotCreated(String name) {
        com.guillermomolina.protos.execution.ProtosCoreMethodAssumptions
                .onClosureSlotCreated(this, name);
    }

    public ProtosClosureExecutionPlan preparedExecutionPlanOrNullForRuntime() {
        return executionPlan;
    }

    public java.util.Optional<java.util.function.Supplier<ProtosClosureExecutionPlan>>
            executionPlanRematerializerForParallelRuntime() {
        return java.util.Optional.ofNullable(executionPlanRematerializer);
    }

    /**
     * PLAT084-C: the inert definition information of this source Closure without preparing,
     * projecting or rematerializing executable code: the prepared plan's template, or the template
     * retained by a globally published Closure; {@code null} for a native Closure or a deferred
     * plan that was not prepared yet.
     */
    public ProtosClosureExecutionPlan.Template executionTemplateOrNullForRuntime() {
        ProtosClosureExecutionPlan plan = executionPlan;
        return plan != null ? plan.templateForRuntime() : publishedTemplate;
    }

    /**
     * Whether this Closure is source-backed with an executable definition: a prepared plan, a
     * published inert template or a deferred plan. Observation never prepares anything.
     */
    public boolean hasSourceExecutableDefinitionForRuntime() {
        return definition != null
                && nativeBody == null
                && (executionPlan != null
                        || publishedTemplate != null
                        || executionPlanRematerializer != null);
    }

    /** Whether this Closure retains only an inert template because it was globally published. */
    public boolean isPublishedWithoutPhysicalPlanForRuntime() {
        return publishedTemplate != null;
    }

    /**
     * PLAT084-C: detaches the physical executable plan of a prepared source Closure before the
     * Closure becomes globally visible through the published standard Object graph. Its inert
     * template is kept, so semantic identity and definition metadata are unchanged; every
     * invocation obtains the executable projection of the entered language instead.
     */
    public synchronized void detachExecutionPlanForGlobalPublicationForRuntime() {
        ProtosClosureExecutionPlan plan = executionPlan;
        if (definition == null || nativeBody != null || plan == null) {
            throw new IllegalStateException(
                    "global publication detaches only a prepared source-backed Closure plan");
        }
        publishedTemplate = plan.templateForRuntime();
        executionPlan = null;
        Assumption stability = codeStableAssumption;
        if (stability != null) {
            stability.invalidate();
        }
    }

    /**
     * I115-H4-B EXPERIMENTAL: lazily certifies that this Closure's executable
     * target does not change. Registration and plan installation use the
     * same monitor.
     */
    @TruffleBoundary
    public synchronized Assumption codeStableAssumptionForRuntime() {
        Assumption stability = codeStableAssumption;
        if (stability == null || !stability.isValid()) {
            stability = Truffle.getRuntime().createAssumption(
                    "Protos Closure code stable");
            codeStableAssumption = stability;
        }
        return stability;
    }

    /**
     * The plan an invocation runs: the prepared plan, the entered language's projection of a
     * published template (never installed back into this Closure), or the deferred plan, which is
     * prepared once here.
     */
    public ProtosClosureExecutionPlan executionPlanForRuntimeInvocation() {
        ProtosClosureExecutionPlan plan = executionPlan;
        if (plan != null) return plan;
        ProtosClosureExecutionPlan.Template published = publishedTemplate;
        if (published != null) {
            return projectPublishedTemplate(published);
        }
        java.util.function.Supplier<ProtosClosureExecutionPlan> rematerializer =
                executionPlanRematerializer;
        if (rematerializer == null) {
            throw new IllegalStateException("Closure invocation requires a prepared execution plan");
        }
        synchronized (this) {
            if (executionPlan == null) {
                executionPlan = Objects.requireNonNull(
                        invokeExecutionPlanRematerializer(rematerializer),
                        "executionPlanRematerializer returned null");
                // I115-H4-B EXPERIMENTAL: the executable target changed.
                Assumption stability = codeStableAssumption;
                if (stability != null) {
                    stability.invalidate();
                }
            }
            return executionPlan;
        }
    }


    @TruffleBoundary
    private static ProtosClosureExecutionPlan projectPublishedTemplate(
            ProtosClosureExecutionPlan.Template template) {
        return ProtosClosureExecutionPlan.projectionForEnteredLanguage(template);
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ProtosClosureExecutionPlan invokeExecutionPlanRematerializer(
            java.util.function.Supplier<ProtosClosureExecutionPlan> rematerializer) {
        return rematerializer.get();
    }

    /**
     * The creator's materialized frame, read by outer-binding accesses, or
     * null when there is none to read (no capture, or a P projection).
     */
    public MaterializedFrame declarationFrameOrNullForRuntime() {
        return declarationFrame;
    }

    /** Allocation-free native/source classification for Truffle dispatch. */
    public boolean hasNativeBody() {
        return nativeBody != null;
    }

    public java.util.Optional<ProtosNativeClosureBody> nativeBody() {
        return java.util.Optional.ofNullable(nativeBody);
    }

    /** Allocation-free nullable read of the installed native body for runtime dispatch. */
    public ProtosNativeClosureBody nativeBodyOrNullForRuntime() {
        return nativeBody;
    }

    /** Inert code declaration of a native Closure, or null for a source Closure. */
    public ProtosBuiltinDeclaration builtinDeclarationOrNullForRuntime() {
        return builtinDeclaration;
    }

    /*
     * P projections never share the source Actor's bindings: a projection
     * has no declaration frame, so checked outer reads continue lexical
     * lookup in the new P root and outer writes signal the absent-binding
     * Error, exactly as for a binding that is not PRESENT.
     */
    public ProtosClosureValue parallelProjection(java.util.List<ProtosObjectValue> roots,Object receiver,ProtosPrelude prelude,ProtosClosureExecutionPlan plan) {
        return new ProtosClosureValue(
                definition, roots, Objects.requireNonNull(receiver),
                null, null, Objects.requireNonNull(prelude), plan,
                nativeBody, builtinDeclaration, null, definingModuleKey,
                null);
    }

    public ProtosClosureValue parallelProjectionDeferred(
            java.util.List<ProtosObjectValue> roots,
            Object receiver,
            ProtosPrelude prelude,
            java.util.function.Supplier<ProtosClosureExecutionPlan> executionPlanRematerializer) {
        return new ProtosClosureValue(
                definition, roots, Objects.requireNonNull(receiver), null, null,
                Objects.requireNonNull(prelude), null, nativeBody, builtinDeclaration,
                executionPlanRematerializer, definingModuleKey,
                null);
    }

    public ProtosClosureValue bindMethod(
            Object receiver,
            ProtosObjectValue home) {
        ProtosClosureValue bound = newBound(receiver, home);
        // Every Closure has ordinary object authority, so its own Shape describes exactly its slots.
        if (getShape().getPropertyCount() != 0) {
            copyLocalBindingsTo(bound);
        }
        return finishBound(bound);
    }

    /**
     * {@link #bindMethod(Object, ProtosObjectValue)} for a read site that
     * profiles whether the Closure has its own slots, so a site that never
     * binds such a Closure does not compile the copy.
     */
    public ProtosClosureValue bindMethod(
            Object receiver,
            ProtosObjectValue home,
            Node inliningTarget,
            InlinedConditionProfile ownSlots) {
        ProtosClosureValue bound = newBound(receiver, home);
        if (ownSlots.profile(inliningTarget, getShape().getPropertyCount() != 0)) {
            copyLocalBindingsTo(bound);
        }
        return finishBound(bound);
    }

    private ProtosClosureValue newBound(Object receiver, ProtosObjectValue home) {
        ProtosClosureValue bound = new ProtosClosureValue(
                definition, capturedEnvironment, Objects.requireNonNull(receiver, "receiver"),
                Objects.requireNonNull(home, "home"), returnHome, prelude, executionPlan, nativeBody, builtinDeclaration,
                executionPlanRematerializer, definingModuleKey, declarationFrame);
        bound.publishedTemplate = publishedTemplate;
        return bound;
    }

    private void copyLocalBindingsTo(ProtosClosureValue bound) {
        java.util.ArrayList<String> localNames =
                new java.util.ArrayList<>();
        java.util.ArrayList<Object> localValues =
                new java.util.ArrayList<>();
        appendLocalBindingsTo(localNames, localValues);
        for (int index = 0; index < localNames.size(); index++) {
            bound.createLocalSlot(
                    localNames.get(index),
                    localValues.get(index));
        }
    }

    private ProtosClosureValue finishBound(ProtosClosureValue bound) {
        if (isFrozen()) {
            bound.freeze();
        } else if (isClosed()) {
            bound.close();
        }
        return bound;
    }
}
