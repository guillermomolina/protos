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

import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.frame.MaterializedFrame;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class ProtosActivation {
    private ProtosObjectValue context;
    /*
     * The frame-backed lexical authority of a genuine Closure
     * activation whose frame escaped, installed at most once. It is the
     * authority of the guest Context when that Context exists, and answers
     * lexical membership while the Context is still deferred. Never a copy of
     * any binding value.
     */
    private ProtosLexicalBindingAuthority frameLexicalAuthority;
    private final ProtosLexicalEnvironment capturedEnvironment;
    private ProtosLexicalEnvironment currentEnvironment;
    private final Object receiver;
    private final ProtosPrelude prelude;
    private final ProtosArrayValue arguments;
    private final DeferredSuppliedArguments deferredSuppliedArguments;
    private final ProtosReturnHome returnHome;
    private final ProtosObjectValue methodHome;
    private final boolean ownsReturnHome;
    private final boolean construction;
    private final ProtosActorModuleState actorModuleState;
    private final ProtosModuleKey currentModuleKey;
    private final ProtosActorExecutionDomain executionDomain;
    /*
     * The single owner of this execution's dynamic control: its ProtosTask, its deferred
     * ProtosIoOperation, its deferred ProtosIoReleaseExecution or its direct
     * ProtosDynamicControlState; null when none is attached. Only a Task may replace another
     * owner, and only a direct state.
     */
    private Object dynamicControlOwner;
    private MaterializedFrame declarationFrame;
    private ProtosClosureValue invokedClosure;

    /*
     * I143: allocated only for a name-bearing invocation. It describes
     * declared non-rest formal positions, not the source argument order.
     * Null means the established D203 positional count semantics.
     */
    private boolean[] namedParameterPresence;

    private static final class DeferredSuppliedArguments {
        private final List<?> values;
        /*
         * The same supplied values as one array range: the adopted compact
         * frame-argument array (whose primitive carriers are observed as guest
         * values) or the array of the owned copy. Internal readers index it
         * directly instead of dispatching through the List view.
         */
        private final Object[] storage;
        private final int offset;
        private final boolean frameBacked;
        private ProtosArrayValue guestArray;

        private DeferredSuppliedArguments(List<?> values) {
            Objects.requireNonNull(values, "values");
            if (values instanceof FrameBackedSuppliedArguments frame) {
                this.values = frame;
                this.storage = frame.frameArguments;
                this.offset = frame.offset;
                this.frameBacked = true;
            } else {
                List<?> owned = List.copyOf(values);
                this.values = owned;
                this.storage = owned.toArray();
                this.offset = 0;
                this.frameBacked = false;
            }
        }

        private int size() {
            return storage.length - offset;
        }

        private Object get(int index) {
            Objects.checkIndex(index, size());
            Object value = storage[offset + index];
            return frameBacked ? ProtosNumericValueSupport.guestValue(value) : value;
        }

        private List<?> values() {
            return values;
        }

        private synchronized ProtosArrayValue guestArray(ProtosPrelude prelude) {
            if (guestArray == null) {
                guestArray =
                        Objects.requireNonNull(prelude, "prelude")
                                .newFrozenArray(values);
            }
            return guestArray;
        }
    }

    /**
     * PERF025 read-only view of the supplied-argument range of a compact
     * source-call frame-argument array, adopted by a materialized activation
     * without copying. Valid only because that range is written once when the
     * call is prepared and never mutated afterwards.
     */
    private static final class FrameBackedSuppliedArguments
            extends java.util.AbstractList<Object>
            implements java.util.RandomAccess {
        private final Object[] frameArguments;
        private final int offset;

        private FrameBackedSuppliedArguments(Object[] frameArguments, int offset) {
            this.frameArguments = frameArguments;
            this.offset = offset;
        }

        @Override
        public Object get(int index) {
            Objects.checkIndex(index, size());
            // I091: a compact caller may pass a primitive carrier; observers see the guest value.
            return ProtosNumericValueSupport.guestValue(frameArguments[offset + index]);
        }

        @Override
        public int size() {
            return frameArguments.length - offset;
        }
    }

    /**
     * Internal PERF025 seam: the supplied values of a compact source-call
     * frame-argument array starting at {@code offset}, as a read-only view the
     * deferred invocation factories adopt without copying. The caller
     * guarantees that range is never mutated.
     */
    public static List<?> frameBackedSuppliedArgumentsForRuntime(
            Object[] frameArguments, int offset) {
        Objects.requireNonNull(frameArguments, "frameArguments");
        Objects.checkFromToIndex(offset, frameArguments.length, frameArguments.length);
        return new FrameBackedSuppliedArguments(frameArguments, offset);
    }

    public ProtosActivation(
            ProtosObjectValue context,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object receiver) {
        this(context, capturedLexicalContexts, receiver, null, null, null, null, false, false,
                new ProtosActorModuleState(), null, new ProtosActorExecutionDomain());
    }

    static ProtosActivation withPrelude(
            ProtosObjectValue context,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object receiver,
            ProtosPrelude prelude) {
        return new ProtosActivation(
                context,
                capturedLexicalContexts,
                receiver,
                Objects.requireNonNull(prelude, "prelude"),
                null,
                null,
                null,
                false,
                false,
                new ProtosActorModuleState(),
                null,
                new ProtosActorExecutionDomain());
    }

    static ProtosActivation withPreludeAndModuleState(
            ProtosObjectValue context,
            ProtosLexicalEnvironment capturedEnvironment,
            Object receiver,
            ProtosPrelude prelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain) {
        return new ProtosActivation(
                context, capturedEnvironment, receiver,
                Objects.requireNonNull(prelude, "prelude"), null, null, null, false, false,
                Objects.requireNonNull(actorModuleState, "actorModuleState"), currentModuleKey,
                Objects.requireNonNull(executionDomain, "executionDomain"));
    }

    public static ProtosActivation withReturnHome(
            ProtosObjectValue context,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object receiver,
            ProtosReturnHome returnHome) {
        return new ProtosActivation(
                context,
                capturedLexicalContexts,
                receiver,
                null,
                null,
                Objects.requireNonNull(returnHome, "returnHome"),
                null,
                false,
                false,
                new ProtosActorModuleState(),
                null,
                new ProtosActorExecutionDomain());
    }

    public static ProtosActivation withMethodHome(
            ProtosObjectValue context,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object receiver,
            ProtosObjectValue methodHome) {
        return new ProtosActivation(
                context,
                capturedLexicalContexts,
                receiver,
                null,
                null,
                null,
                Objects.requireNonNull(methodHome, "methodHome"),
                false,
                false,
                new ProtosActorModuleState(),
                null,
                new ProtosActorExecutionDomain());
    }

    /** D242: imports within a source Closure belong to its defining file. */
    private static ProtosModuleKey lexicalInvocationModuleKey(
            ProtosClosureValue closure, ProtosModuleKey callerModuleKey) {
        ProtosModuleKey origin = closure.definingModuleKeyOrNullForRuntime();
        return origin == null ? callerModuleKey : origin;
    }

    public static ProtosActivation forClosureInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied) {
        return forClosureInvocation(closure, supplied, null);
    }

    public static ProtosActivation forClosureInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            ProtosPrelude fallbackPrelude) {
        return forClosureInvocation(closure, supplied, fallbackPrelude, new ProtosActorModuleState(), null,
                new ProtosActorExecutionDomain());
    }

    public static ProtosActivation forClosureInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey) {
        return forClosureInvocation(closure, supplied, fallbackPrelude, actorModuleState, currentModuleKey,
                new ProtosActorExecutionDomain());
    }

    public static ProtosActivation forClosureInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(supplied, "supplied");
        Objects.requireNonNull(actorModuleState, "actorModuleState");

        ProtosPrelude prelude = closure.prelude().orElse(fallbackPrelude);
        if (prelude == null) {
            throw new IllegalStateException("Closure invocation requires an owning Core prelude");
        }
        boolean ownsReturnHome = closure.ownsInvocationReturnHomeForRuntime(false);
        ProtosReturnHome invocationHome = richInvocationReturnHome(closure, false);

        return withDeclarationFrame(
                new ProtosActivation(
                        prelude.newExecutionContext(),
                        closure.capturedLexicalEnvironmentForRuntime(),
                        closure.capturedReceiver(),
                        prelude,
                        prelude.newFrozenArray(supplied),
                        invocationHome,
                        closure.methodHome().orElse(null),
                        ownsReturnHome,
                        false,
                        actorModuleState,
                        lexicalInvocationModuleKey(closure, currentModuleKey),
                        Objects.requireNonNull(executionDomain, "executionDomain")),
                closure);
    }

    /**
     * Deferred preparation belongs to rich entry, before publication. An
     * ordinary invocation with a captured home runs under it; an immediate
     * method invocation always selects its own home under the effective
     * plan's proof.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ProtosReturnHome richInvocationReturnHome(
            ProtosClosureValue closure, boolean methodInvocation) {
        if ((!methodInvocation && closure.returnHome().isPresent())
                || closure.hasNativeBody()
                || closure.definition() == null) {
            return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                    false, methodInvocation);
        }
        var template = closure.executionTemplateOrNullForRuntime();
        if (template == null && closure.executionPlanRematerializerForParallelRuntime().isPresent()) {
            template = closure.executionPlanForRuntimeInvocation().templateForRuntime();
        }
        // The ReturnHome proof is a definition fact, identical for every language projection.
        return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                template != null && template.returnHomeProvenUnobservableForRuntime(),
                methodInvocation);
    }

    public static ProtosActivation forImmediateMethodInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(supplied, "supplied");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(methodHome, "methodHome");
        Objects.requireNonNull(actorModuleState, "actorModuleState");

        ProtosPrelude prelude = closure.prelude().orElse(fallbackPrelude);
        if (prelude == null) {
            throw new IllegalStateException("Closure invocation requires an owning Core prelude");
        }
        boolean ownsReturnHome = closure.ownsInvocationReturnHomeForRuntime(true);
        ProtosReturnHome invocationHome = richInvocationReturnHome(closure, true);

        return withDeclarationFrame(
                new ProtosActivation(
                        prelude.newExecutionContext(),
                        closure.capturedLexicalEnvironmentForRuntime(),
                        receiver,
                        prelude,
                        prelude.newFrozenArray(supplied),
                        invocationHome,
                        methodHome,
                        ownsReturnHome,
                        false,
                        actorModuleState,
                        lexicalInvocationModuleKey(closure, currentModuleKey),
                        Objects.requireNonNull(executionDomain, "executionDomain")),
                closure);
    }

    /**
     * Internal PLAT040 frame-ABI materialization seam.
     *
     * <p>The invocation home is established before the Truffle call boundary so the
     * caller can retain exact non-local-return completion semantics. The rich
     * activation carrier is created only after target entry; its fresh guest
     * execution context and supplied guest Array remain deferred until semantics
     * actually observe them.
     */
    public static ProtosActivation forImmediateMethodInvocationWithReturnHomeForRuntime(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain,
            ProtosReturnHome invocationHome) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(methodHome, "methodHome");
        return deferredInvocation(
                closure,
                supplied,
                receiver,
                methodHome,
                fallbackPrelude,
                actorModuleState,
                currentModuleKey,
                executionDomain,
                invocationHome,
                true);
    }

    /**
     * Internal PERF025 frame-ABI materialization seam for a direct source-backed
     * Closure invocation.
     *
     * <p>Exactly the activation {@link #forClosureInvocation} would build (the
     * Closure's captured receiver, captured method home, captured lexical
     * contexts and return-home ownership), except that it is created after
     * target entry with the fresh guest execution context and supplied guest
     * Array deferred until semantics observe them.
     */
    public static ProtosActivation forDirectClosureInvocationWithReturnHomeForRuntime(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain,
            ProtosReturnHome invocationHome) {
        Objects.requireNonNull(closure, "closure");
        return deferredInvocation(
                closure,
                supplied,
                closure.capturedReceiver(),
                closure.methodHome().orElse(null),
                fallbackPrelude,
                actorModuleState,
                currentModuleKey,
                executionDomain,
                invocationHome,
                false);
    }

    /**
     * An ordinary invocation runs under the Closure's captured home when one
     * exists, and the supplied home must be exactly that capture. An
     * immediate method invocation owns the supplied home, which need not be
     * (and normally is not) the captured one.
     */
    private static ProtosActivation deferredInvocation(
            ProtosClosureValue closure,
            java.util.List<?> supplied,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosPrelude fallbackPrelude,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain,
            ProtosReturnHome invocationHome,
            boolean methodInvocation) {
        Objects.requireNonNull(supplied, "supplied");
        Objects.requireNonNull(actorModuleState, "actorModuleState");
        Objects.requireNonNull(invocationHome, "invocationHome");

        ProtosPrelude prelude = closure.prelude().orElse(fallbackPrelude);
        if (prelude == null) {
            throw new IllegalStateException("Closure invocation requires an owning Core prelude");
        }

        ProtosReturnHome capturedHome = closure.capturedReturnHomeOrNullForRuntime();
        boolean ownsReturnHome = closure.ownsInvocationReturnHomeForRuntime(methodInvocation);
        if (!ownsReturnHome && capturedHome != invocationHome) {
            throw new IllegalArgumentException(
                    "compact invocation return home does not match the Closure capture");
        }

        return withDeclarationFrame(
                new ProtosActivation(
                        null,
                        closure.capturedLexicalEnvironmentForRuntime(),
                        receiver,
                        prelude,
                        null,
                        invocationHome,
                        methodHome,
                        ownsReturnHome,
                        false,
                        actorModuleState,
                        lexicalInvocationModuleKey(closure, currentModuleKey),
                        Objects.requireNonNull(executionDomain, "executionDomain"),
                        new DeferredSuppliedArguments(supplied)),
                closure);
    }

    private ProtosActivation(
            ProtosObjectValue context,
            List<ProtosObjectValue> capturedLexicalContexts,
            Object receiver,
            ProtosPrelude prelude,
            ProtosArrayValue arguments,
            ProtosReturnHome returnHome,
            ProtosObjectValue methodHome,
            boolean ownsReturnHome,
            boolean construction,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain) {
        this(
                context,
                ProtosLexicalEnvironment.ofContexts(Objects.requireNonNull(
                        capturedLexicalContexts, "capturedLexicalContexts")),
                receiver,
                prelude,
                arguments,
                returnHome,
                methodHome,
                ownsReturnHome,
                construction,
                actorModuleState,
                currentModuleKey,
                executionDomain,
                null);
    }

    private ProtosActivation(
            ProtosObjectValue context,
            ProtosLexicalEnvironment capturedEnvironment,
            Object receiver,
            ProtosPrelude prelude,
            ProtosArrayValue arguments,
            ProtosReturnHome returnHome,
            ProtosObjectValue methodHome,
            boolean ownsReturnHome,
            boolean construction,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain) {
        this(
                context,
                capturedEnvironment,
                receiver,
                prelude,
                arguments,
                returnHome,
                methodHome,
                ownsReturnHome,
                construction,
                actorModuleState,
                currentModuleKey,
                executionDomain,
                null);
    }

    private ProtosActivation(
            ProtosObjectValue context,
            ProtosLexicalEnvironment capturedEnvironment,
            Object receiver,
            ProtosPrelude prelude,
            ProtosArrayValue arguments,
            ProtosReturnHome returnHome,
            ProtosObjectValue methodHome,
            boolean ownsReturnHome,
            boolean construction,
            ProtosActorModuleState actorModuleState,
            ProtosModuleKey currentModuleKey,
            ProtosActorExecutionDomain executionDomain,
            DeferredSuppliedArguments deferredSuppliedArguments) {
        if (context == null
                && (prelude == null || deferredSuppliedArguments == null)) {
            throw new NullPointerException(
                    "context may be deferred only for a compact invocation");
        }
        this.context = context;
        this.capturedEnvironment = capturedEnvironment;
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.prelude = prelude;
        this.arguments = arguments;
        this.deferredSuppliedArguments = deferredSuppliedArguments;
        this.returnHome = returnHome;
        this.methodHome = methodHome;
        this.ownsReturnHome = ownsReturnHome;
        this.construction = construction;
        this.actorModuleState = Objects.requireNonNull(actorModuleState, "actorModuleState");
        this.currentModuleKey = currentModuleKey;
        this.executionDomain = Objects.requireNonNull(executionDomain, "executionDomain");
    }

    /*
     * The activation of a Closure invocation refers to the invoked Closure's
     * declaration frame (the same frame, never a copy), so a root entered
     * with a published activation reaches its outer bindings exactly as a
     * compact entry reaches them through the Closure.
     */
    private static ProtosActivation withDeclarationFrame(
            ProtosActivation activation, ProtosClosureValue closure) {
        activation.declarationFrame = closure.declarationFrameOrNullForRuntime();
        activation.invokedClosure = closure;
        return activation;
    }

    /** The invoked Closure's declaration frame; null for other activations. */
    public MaterializedFrame declarationFrameOrNullForRuntime() {
        return declarationFrame;
    }

    /** The invoked Closure; null for non-invocation activations. */
    public ProtosClosureValue invokedClosureOrNullForRuntime() {
        return invokedClosure;
    }

    public static ProtosActivation forObjectConstruction(
            ProtosObjectValue object,
            ProtosActivation enclosing) {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(enclosing, "enclosing");
        ProtosActivation construction = new ProtosActivation(
                object,
                enclosing.lexicalEnvironmentForClosureCapture(),
                object,
                enclosing.prelude,
                enclosing.arguments,
                enclosing.returnHome,
                enclosing.methodHome,
                false,
                true,
                enclosing.actorModuleState,
                enclosing.currentModuleKey,
                enclosing.executionDomain,
                enclosing.deferredSuppliedArguments);
        ProtosTask enclosingTask = enclosing.taskForRuntime();
        if (enclosingTask != null) {
            construction.attachTask(enclosingTask);
        } else {
            construction.inheritDynamicControlState(enclosing);
        }
        return construction;
    }

    /**
     * The single guest execution context, materialized on first observation.
     * When the frame-backed lexical authority of a Closure activation is
     * already installed, the Context is created directly with it, so its
     * LOCAL and CELL bindings are those of the live frame.
     */
    public ProtosObjectValue context() {
        if (context == null) {
            context = frameLexicalAuthority == null
                    ? prelude.newExecutionContext()
                    : prelude.newExecutionContextForRuntime(frameLexicalAuthority);
        }
        return context;
    }

    /**
     * Installs the frame-backed lexical authority of this genuine
     * Closure activation without materializing its guest Context. Idempotent
     * for the identical authority; a conflicting authority is rejected. An
     * already existing Context keeps its identity and hands its bindings over
     * once to the frame-backed authority.
     */
    public void installPublishedClosureLexicalAuthorityForRuntime(
            ProtosLexicalBindingAuthority authority) {
        Objects.requireNonNull(authority, "authority");
        if (frameLexicalAuthority == authority) {
            return;
        }
        if (frameLexicalAuthority != null || construction) {
            throw new IllegalStateException("conflicting Closure lexical authority");
        }
        if (context != null) {
            if (!(context instanceof ProtosExecutionContextValue executionContext)) {
                throw new IllegalStateException("a Closure activation requires an execution context");
            }
            executionContext.installFrameLexicalBindingAuthority(authority);
        }
        frameLexicalAuthority = authority;
    }

    /** The installed frame-backed lexical authority, or {@code null}; never materializes. */
    public ProtosLexicalBindingAuthority publishedClosureLexicalAuthorityForRuntime() {
        return frameLexicalAuthority;
    }

    /**
     * PERF037-D: this activation's guest Context when it already exists,
     * else {@code null}; never materializes it.
     */
    public ProtosObjectValue materializedContextOrNullForRuntime() {
        return context;
    }

    /**
     * True when the current lexical scope is semantically a genuine execution
     * context even if its guest object has not been materialized yet.
     */
    public boolean hasGenuineExecutionContextForRuntime() {
        return context == null || context instanceof ProtosExecutionContextValue;
    }

    /**
     * Reads current lexical membership without materializing the guest Context.
     */
    public boolean currentContextHasLocalSlotForRuntime(String name) {
        Objects.requireNonNull(name, "name");
        if (context != null) {
            return context.hasLocalSlot(name);
        }
        return frameLexicalAuthority != null && frameLexicalAuthority.containsBinding(name);
    }

    /**
     * Names-only observation of the current scope; never materializes a Context
     * or visits captured contexts. An exceeded budget discards the entire result.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public List<String> observeCurrentLexicalNamesForRuntime() {
        ArrayList<String> names = new ArrayList<>();
        int budget = ProtosReplSelectorObservation.MAX_EXAMINED_NAMES;
        boolean complete = context != null
                ? context.appendLocalBindingNamesToBounded(names, budget)
                : frameLexicalAuthority == null
                        || frameLexicalAuthority.appendBindingNamesToBounded(names, budget);
        if (!complete) {
            return List.of();
        }
        names.sort(ProtosReplSelectorObservation::compareScalarValues);
        return List.copyOf(names);
    }

    /**
     * Reads the current lexical scope's FROZEN state without materializing the
     * guest Context. Guest code can only freeze a materialized Context, so an
     * unmaterialized execution context is necessarily not FROZEN.
     */
    public boolean currentContextIsFrozenForRuntime() {
        return context != null && context.isFrozen();
    }

    /**
     * Reads a current lexical binding without materializing the guest
     * Context: the Context's own binding, else the frame-backed authority's.
     */
    public Optional<Object> readCurrentLocalSlotForRuntime(String name) {
        Objects.requireNonNull(name, "name");
        if (context != null) {
            return context.readLocalSlot(name);
        }
        return frameLexicalAuthority != null
                ? frameLexicalAuthority.readBinding(name)
                : Optional.empty();
    }

    /** Establishes a current NAME binding in its existing lexical authority. */
    public void createCurrentLocalSlotForRuntime(
            String name,
            Object value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");

        ProtosLexicalBindingAuthority authority = frameLexicalAuthority;
        if (context == null && authority != null) {
            /*
             * A deferred Context is OPEN and unfrozen. Its installed
             * authority already owns the bindings, so creation needs
             * only the ordinary absence check and the authoritative write.
             */
            if (ProtosLexicalBindingAuthorityCalls.contains(authority, name)) {
                throw new IllegalStateException("local slot already exists: " + name);
            }
            ProtosLexicalBindingAuthorityCalls.put(authority, name, value);
            return;
        }

        context().createLocalSlot(name, value);
    }

    /**
     * Whether the current bindings belong to the installed frame-backed
     * authority of a Context that is not materialized.
     */
    public boolean hasDeferredFrameLexicalAuthorityForRuntime() {
        return context == null && frameLexicalAuthority != null;
    }

    /** The materialized guest Context, or {@code null}; never materializes. */
    public ProtosObjectValue materializedContextForRuntime() {
        return context;
    }

    /**
     * {@link #createCurrentLocalSlotForRuntime(String, Object)} while
     * {@link #hasDeferredFrameLexicalAuthorityForRuntime()}: the ordinary
     * absence check and the authoritative write.
     */
    public void createDeferredFrameLocalSlotForRuntime(String name, Object value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        ProtosLexicalBindingAuthority authority = frameLexicalAuthority;
        if (context != null || authority == null) {
            throw new IllegalStateException("no deferred Closure lexical authority");
        }
        if (ProtosLexicalBindingAuthorityCalls.contains(authority, name)) {
            throw new IllegalStateException("local slot already exists: " + name);
        }
        ProtosLexicalBindingAuthorityCalls.put(authority, name, value);
    }

    public void assignCurrentLocalSlotForRuntime(
            String name,
            Object value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");

        if (context == null && frameLexicalAuthority != null) {
            /*
             * A deferred Context is OPEN and unfrozen, so only presence
             * restricts the assignment; the Context is not materialized.
             */
            if (!frameLexicalAuthority.containsBinding(name)) {
                throw new IllegalStateException("local slot does not exist: " + name);
            }
            frameLexicalAuthority.putBinding(name, value);
            return;
        }
        context().assignLocalSlot(name, value);
    }

    /**
     * Cold compatibility projection of the captured lexical chain as context
     * objects; materializes every captured context. Runtime lookup paths use
     * {@link #capturedLexicalEnvironmentForRuntime()} instead.
     */
    public List<ProtosObjectValue> capturedLexicalContexts() {
        return ProtosLexicalEnvironment.contextsOf(capturedEnvironment);
    }

    /** Innermost captured lexical scope, or {@code null} when none is captured. */
    public ProtosLexicalEnvironment capturedLexicalEnvironmentForRuntime() {
        return capturedEnvironment;
    }

    public Object receiver() {
        return receiver;
    }

    public Optional<ProtosPrelude> prelude() {
        return Optional.ofNullable(prelude);
    }

    public ProtosPrelude preludeOrNullForRuntime() {
        return prelude;
    }

    public ProtosActorModuleState actorModuleState() { return actorModuleState; }

    public Optional<ProtosModuleKey> currentModuleKey() { return Optional.ofNullable(currentModuleKey); }

    /** The current module key, or {@code null}; never allocates an Optional. */
    public ProtosModuleKey currentModuleKeyOrNullForRuntime() { return currentModuleKey; }

    public ProtosActorExecutionDomain executionDomain() { return executionDomain; }

    /** Internal execution context used only by cooperative Actor-local task evaluation. */
    public Optional<ProtosTask> task() {
        return Optional.ofNullable(taskForRuntime());
    }

    /** PLAT070: the attached Task, or {@code null}, without Optional allocation. */
    public ProtosTask taskForRuntime() {
        return dynamicControlOwner instanceof ProtosTask task ? task : null;
    }

    /** PLAT029 private owner for non-Task deferred C-prime operation execution. */
    public Optional<ProtosIoOperation> deferredCPrimeOperationForRuntime() {
        return dynamicControlOwner instanceof ProtosIoOperation operation
                ? Optional.of(operation) : Optional.empty();
    }

    /** PLAT030 private owner for non-Task lifecycle-release C-prime execution. */
    public Optional<ProtosIoReleaseExecution> deferredCPrimeReleaseForRuntime() {
        return dynamicControlOwner instanceof ProtosIoReleaseExecution release
                ? Optional.of(release) : Optional.empty();
    }

    /**
     * D121 authority is provenance-scoped, never inferred from TERMINATING alone.
     *
     * <p>A protocol {@code ensure} publishes its cancellation cleanup as a dynamic-control frame; a
     * Bytecode-lowered {@code ensure} publishes the same exact extent on its Task while its
     * generated cleanup runs. Neither is inherited by another Task.
     */
    public boolean terminationCleanupAuthorizedForRuntime() {
        if (dynamicControlOwner instanceof ProtosIoReleaseExecution) return true;
        if (!(dynamicControlOwner instanceof ProtosTask task)) return false;
        if (task.inCancellationCleanupExtentForRuntime()) return true;
        return task.dynamicControlStateIfPresent()
                .map(ProtosDynamicControlState::hasActiveCancellationEnsureCleanupForRuntime)
                .orElse(false);
    }

    public synchronized ProtosDynamicControlState dynamicControlState() {
        if (dynamicControlOwner instanceof ProtosTask task) {
            return task.dynamicControlState();
        }
        if (dynamicControlOwner instanceof ProtosIoOperation operation) {
            return operation.deferredCPrimeDynamicControlStateForRuntime();
        }
        if (dynamicControlOwner instanceof ProtosIoReleaseExecution release) {
            return release.deferredCPrimeDynamicControlStateForRuntime();
        }
        if (dynamicControlOwner == null) {
            dynamicControlOwner = new ProtosDynamicControlState();
        }
        return (ProtosDynamicControlState) dynamicControlOwner;
    }

    public synchronized Optional<ProtosDynamicControlState> dynamicControlStateIfPresent() {
        return dynamicControlStateIfPresentForRuntime(dynamicControlOwnerForRuntime());
    }

    /**
     * The single owner of this execution's dynamic-control state: its Task,
     * otherwise its deferred I/O operation, deferred release or direct state,
     * or {@code null}. At most one Task-free owner is ever attached.
     *
     * <p>Read without a monitor by the thread running this execution, on
     * every send from it. The owner is attached before the execution can
     * observe it, and an execution moves between threads only through its own
     * blocking handoff, so the monitor orders nothing here; the attaching
     * writers do not take it either.
     */
    public Object dynamicControlOwnerForRuntime() {
        return dynamicControlOwner;
    }

    /**
     * The dynamic-control state of an owner returned by
     * {@link #dynamicControlOwnerForRuntime}, read when it is needed.
     */
    public static Optional<ProtosDynamicControlState> dynamicControlStateIfPresentForRuntime(
            Object owner) {
        if (owner instanceof ProtosTask ownerTask) {
            return ownerTask.dynamicControlStateIfPresent();
        }
        if (owner instanceof ProtosIoOperation operation) {
            return operation.deferredCPrimeDynamicControlStateIfPresentForRuntime();
        }
        if (owner instanceof ProtosIoReleaseExecution release) {
            return release.deferredCPrimeDynamicControlStateIfPresentForRuntime();
        }
        return Optional.ofNullable((ProtosDynamicControlState) owner);
    }

    /*
     * TEST009-E: host boundary. Inheriting the enclosing dynamic control state reads
     * monitor-guarded Task/I-O state; it has no partial-evaluation value and, inlined,
     * its synchronized reads were expanded into every compiled call preparation.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public void inheritDynamicControlState(ProtosActivation enclosing) {
        Objects.requireNonNull(enclosing, "enclosing");
        Optional<ProtosIoReleaseExecution> inheritedRelease =
                enclosing.deferredCPrimeReleaseForRuntime();
        if (inheritedRelease.isPresent()) {
            attachDeferredCPrimeReleaseForRuntime(inheritedRelease.orElseThrow());
            return;
        }
        Optional<ProtosIoOperation> inheritedOperation =
                enclosing.deferredCPrimeOperationForRuntime();
        if (inheritedOperation.isPresent()) {
            attachDeferredCPrimeOperationForRuntime(inheritedOperation.orElseThrow());
            return;
        }
        Optional<ProtosDynamicControlState> inherited =
                enclosing.dynamicControlStateIfPresent();
        if (inherited.isEmpty()) {
            return;
        }
        synchronized (this) {
            if (dynamicControlOwner != null
                    && !(dynamicControlOwner instanceof ProtosDynamicControlState)) {
                // A Task, operation or release already owns this execution's dynamic control.
                return;
            }
            ProtosDynamicControlState state = inherited.orElseThrow();
            if (dynamicControlOwner != null && dynamicControlOwner != state) {
                throw new IllegalStateException(
                        "activation already belongs to another direct dynamic-control flow");
            }
            dynamicControlOwner = state;
        }
    }

    /** Attaches this activation to exactly one Actor-local task. */
    public void attachTask(ProtosTask task) {
        Objects.requireNonNull(task, "task");
        if (dynamicControlOwner instanceof ProtosIoOperation) {
            throw new IllegalStateException(
                    "operation-owned C-prime activation cannot acquire Task identity");
        }
        if (dynamicControlOwner instanceof ProtosIoReleaseExecution) {
            throw new IllegalStateException(
                    "release-owned C-prime activation cannot acquire Task identity");
        }
        if (dynamicControlOwner instanceof ProtosTask attached && attached != task) {
            throw new IllegalStateException("activation already belongs to another task");
        }
        /*
         * PLAT070: the invocation that owns a materialized home establishes its owning Task. A
         * captured home (ownsReturnHome false) is never rebound. Bound before the owner is
         * published, so a rejected binding leaves the activation unchanged.
         */
        if (ownsReturnHome && returnHome != null) {
            returnHome.bindOwnerTaskForRuntime(task);
        }
        dynamicControlOwner = task;
    }

    /** Attaches this activation to exactly one non-Task PLAT029 I/O operation. */
    public void attachDeferredCPrimeOperationForRuntime(ProtosIoOperation operation) {
        Objects.requireNonNull(operation, "operation");
        if (dynamicControlOwner instanceof ProtosTask) {
            throw new IllegalStateException(
                    "Task-owned activation cannot acquire operation C-prime identity");
        }
        if (dynamicControlOwner instanceof ProtosIoReleaseExecution) {
            throw new IllegalStateException(
                    "release-owned C-prime activation cannot acquire operation C-prime identity");
        }
        if (operation.origin().executionDomain() != executionDomain) {
            throw new IllegalArgumentException(
                    "deferred C-prime operation belongs to another Actor execution domain");
        }
        if (dynamicControlOwner instanceof ProtosIoOperation attached && attached != operation) {
            throw new IllegalStateException(
                    "activation already belongs to another deferred C-prime operation");
        }
        if (dynamicControlOwner instanceof ProtosDynamicControlState) {
            throw new IllegalStateException(
                    "direct dynamic-control activation cannot become operation-owned");
        }
        dynamicControlOwner = operation;
    }

    /** Attaches this activation to exactly one non-Task PLAT030 lifecycle release. */
    public void attachDeferredCPrimeReleaseForRuntime(ProtosIoReleaseExecution release) {
        Objects.requireNonNull(release, "release");
        if (dynamicControlOwner instanceof ProtosTask) throw new IllegalStateException("Task-owned activation cannot acquire release C-prime identity");
        if (dynamicControlOwner instanceof ProtosIoOperation) throw new IllegalStateException("operation-owned C-prime activation cannot acquire release C-prime identity");
        if (release.origin().executionDomain() != executionDomain) throw new IllegalArgumentException("deferred C-prime release belongs to another Actor execution domain");
        if (dynamicControlOwner instanceof ProtosIoReleaseExecution attached && attached != release) throw new IllegalStateException("activation already belongs to another deferred C-prime release");
        if (dynamicControlOwner instanceof ProtosDynamicControlState) throw new IllegalStateException("direct dynamic-control activation cannot become release-owned");
        dynamicControlOwner = release;
    }

    public Optional<ProtosArrayValue> arguments() {
        if (arguments != null) {
            return Optional.of(arguments);
        }
        if (deferredSuppliedArguments == null) {
            return Optional.empty();
        }
        return Optional.of(deferredSuppliedArguments.guestArray(prelude));
    }

    public List<?> suppliedArgumentsForRuntime() {
        if (deferredSuppliedArguments != null) {
            return deferredSuppliedArguments.values();
        }
        if (arguments != null) {
            return arguments.indexedSnapshot();
        }
        throw new IllegalStateException(
                "parameter binding requires an invocation activation");
    }

    /**
     * Supplied argument {@code index} of this invocation activation, read by
     * index from its argument storage without a collection view.
     */
    public Object suppliedArgumentForRuntime(int index) {
        if (deferredSuppliedArguments != null) {
            return deferredSuppliedArguments.get(index);
        }
        if (arguments != null) {
            return arguments.indexedAt(index);
        }
        throw new IllegalStateException(
                "parameter binding requires an invocation activation");
    }

    /**
     * The supplied arguments of this invocation activation as one fresh
     * positional {@code Object[]}, owned by the caller: the prepared
     * positional arguments of an internal call.
     */
    public Object[] suppliedArgumentArrayForRuntime() {
        int count = suppliedArgumentCountForRuntime();
        Object[] supplied = new Object[count];
        for (int index = 0; index < count; index++) {
            supplied[index] = suppliedArgumentForRuntime(index);
        }
        return supplied;
    }

    /**
     * PERF032-G6: the number of supplied arguments of this invocation
     * activation, read without snapshotting them.
     */
    public int suppliedArgumentCountForRuntime() {
        if (deferredSuppliedArguments != null) {
            return deferredSuppliedArguments.size();
        }
        if (arguments != null) {
            return arguments.indexedSize();
        }
        throw new IllegalStateException(
                "parameter binding requires an invocation activation");
    }

    /**
     * I143: install the exact parameter-presence result of the already
     * selected source Closure's successful name association.
     *
     * <p>May be installed once, before entering the Closure body.
     * Positional-only invocations never install this optional sidecar.
     */
    public void installNamedParameterPresenceForRuntime(
            boolean[] presence) {
        Objects.requireNonNull(presence, "presence");

        if (namedParameterPresence != null) {
            throw new IllegalStateException(
                    "named parameter presence already installed");
        }

        if (presence.length > suppliedArgumentCountForRuntime()) {
            throw new IllegalArgumentException(
                    "presence exceeds supplied binding positions");
        }

        namedParameterPresence = presence.clone();
    }

    /**
     * Whether formal position index was actually supplied.
     *
     * <p>In ordinary calls the established D203 positional count wins.
     * A named invocation reads its exact association mask instead,
     * independently of the value at that position.
     */
    public boolean hasSuppliedParameterForRuntime(int index) {
        if (index < 0) {
            throw new IllegalArgumentException(
                    "negative formal parameter index");
        }

        boolean[] presence = namedParameterPresence;
        if (presence != null) {
            return index < presence.length && presence[index];
        }

        return index < suppliedArgumentCountForRuntime();
    }

    public Optional<ProtosReturnHome> returnHome() {
        return Optional.ofNullable(returnHome);
    }

    /**
     * Backend-private nullable return home for Closure creation.
     * Equivalent to returnHome().orElse(null), without Optional allocation.
     */
    public ProtosReturnHome returnHomeOrNullForRuntime() {
        return returnHome;
    }

    public Optional<ProtosObjectValue> methodHome() {
        return Optional.ofNullable(methodHome);
    }

    /**
     * Backend-private nullable method home for Closure creation.
     * Equivalent to methodHome().orElse(null), without Optional allocation.
     */
    public ProtosObjectValue methodHomeOrNullForRuntime() {
        return methodHome;
    }

    public boolean ownsReturnHome() {
        return ownsReturnHome;
    }

    /**
     * Whether this activation can capture its already materialized
     * genuine lexical context without using the deferred-context path.
     *
     * <p>Object construction is excluded because its Closures capture
     * the enclosing lexical environment, not the construction context.
     */
    public boolean canCaptureMaterializedContextForRuntime() {
        return !construction && context != null;
    }

    /**
     * PERF025: the lexical environment a Closure materialized in this
     * activation captures, by reference and without materializing any guest
     * context. All Closures created here share the same node, so they observe
     * one context identity once anything does observe it.
     *
     * <p>An object body is not a lexical capture scope
     * ({@code EXECUTION_AND_CONTROL.md} §4): a construction activation hands
     * on its enclosing environment unchanged.
     *
     * <p>I115-S1c-L: while the Context is deferred, the node names this exact
     * activation as its owner, so a capturing Closure reaches the
     * frame-backed authority installed here, before or after the capture,
     * without materializing the Context.
     */
    public ProtosLexicalEnvironment lexicalEnvironmentForClosureCapture() {
        if (construction) {
            return capturedEnvironment;
        }
        ProtosLexicalEnvironment current = currentEnvironment;
        if (current == null) {
            current = context != null
                    ? ProtosLexicalEnvironment.materialized(context, capturedEnvironment)
                    : ProtosLexicalEnvironment.deferred(this, capturedEnvironment);
            currentEnvironment = current;
        }
        return current;
    }

    /**
     * Fast path for a non-construction activation whose genuine
     * execution context is already materialized.
     *
     * <p>The caller must first establish
     * {@link #canCaptureMaterializedContextForRuntime()}. Reuses exactly the
     * same activation-owned lexical environment as
     * {@link #lexicalEnvironmentForClosureCapture()}.
     */
    public ProtosLexicalEnvironment lexicalEnvironmentForMaterializedContextCaptureForRuntime() {
        ProtosLexicalEnvironment current = currentEnvironment;
        if (current == null) {
            current = ProtosLexicalEnvironment.materialized(context, capturedEnvironment);
            currentEnvironment = current;
        }
        return current;
    }

    /**
     * Cold compatibility projection of {@link #lexicalEnvironmentForClosureCapture()}
     * as context objects; materializes the whole chain.
     */
    public List<ProtosObjectValue> lexicalContextsForClosureCapture() {
        return ProtosLexicalEnvironment.contextsOf(
                lexicalEnvironmentForClosureCapture());
    }

}
