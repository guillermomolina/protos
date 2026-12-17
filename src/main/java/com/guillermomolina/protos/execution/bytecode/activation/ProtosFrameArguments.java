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
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosDynamicControlState;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosIoReleaseExecution;
import com.guillermomolina.protos.runtime.ProtosLexicalCell;
import com.guillermomolina.protos.runtime.ProtosLexicalEnvironment;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;
import java.util.List;
import java.util.Objects;

final class ProtosFrameArguments {
    /* Single ordinary Closure-call ABI:
     * [0] invoked Closure or published activation
     * [1] receiver or direct-call marker
     * [2] selected method home, null for a direct Closure call
     * [3] null or exact caller Activation, by callee need or the
     *     suspension seal at the yielding source frame (sealSuspendedCaller)
     * [4] return home
     * [5] independently transported Task, or null
     * [6] effective Prelude, or null
     * [7] effective module key used for module resolution, or null
     * [8] ActorModuleState
     * [9] ExecutionDomain
     * [10] Task-free direct ProtosDynamicControlState, or null
     * [11] Task-free deferred ProtosIoOperation, or null
     * [12] Task-free deferred ProtosIoReleaseExecution, or null
     * [13...] supplied positional arguments
     * Slots 6 to 12 are the invocation's own execution authorities, written
     * before the effective callee is entered; they are never recovered from
     * another invocation. No invocation argument array or wrapper is
     * retained by another invocation. Publication of this invocation
     * replaces only its own slot 0.
     */
    private static final int CLOSURE_INDEX = 0;
    private static final int RECEIVER_INDEX = 1;
    private static final int METHOD_HOME_INDEX = 2;
    private static final int CALLER_INDEX = 3;
    private static final int RETURN_HOME_INDEX = 4;
    private static final int TASK_INDEX = 5;
    private static final int PRELUDE_INDEX = 6;
    private static final int MODULE_KEY_INDEX = 7;
    private static final int ACTOR_MODULE_STATE_INDEX = 8;
    private static final int EXECUTION_DOMAIN_INDEX = 9;
    private static final int DIRECT_DYNAMIC_CONTROL_INDEX = 10;
    private static final int DEFERRED_OPERATION_INDEX = 11;
    private static final int DEFERRED_RELEASE_INDEX = 12;
    static final int HEADER_LENGTH = 13;
    static final int SUPPLIED_ARGUMENT_OFFSET = HEADER_LENGTH;

    /** Private kind marker; never a guest value, so never a method receiver. */
    private static final Object DIRECT_CLOSURE_CALL = new Object();

    private static final java.util.function.Function<Object[], ProtosActivation>
            COMPACT_CAPTURE_OWNER = ProtosFrameArguments::activation;

    private ProtosFrameArguments() {}


    static Object[] compactImmediateMethodCall(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            Object[] supplied) {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(methodHome, "methodHome");
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(supplied, "supplied");
        return compactImmediateMethodCall(
                closure,
                receiver,
                methodHome,
                caller,
                ProtosClosureCallPreparation.invocationHomeForColdEntry(closure, true),
                supplied);
    }

    /**
     * PERF038-D: {@link #compactImmediateMethodCall} with the invocation
     * return home already obtained from {@code closure} by the caller
     * (exactly {@link ProtosClosureValue#invocationReturnHomeForRuntime}).
     *
     * <p>PERF038-E: the only caller is a guarded ordinary send whose
     * specialization already established every header value: the Closure and
     * method home are its cached selection (non-null by construction), the
     * receiver is its identity-guarded cached receiver, and the caller is an
     * activation the DSL type check or provenance guard produced. The header is
     * therefore written without repeating the null validation of the general
     * form.
     */
    static Object[] compactImmediateMethodCall(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object[] supplied) {
        bindOwnedReturnHome(closure, returnHome, caller.taskForRuntime(), true);
        return headerWithSupplied(
                closure, receiver, methodHome, caller, returnHome, null, supplied);
    }

    /** PERF038-H: guarded Send0, without supplied argument vector. */
    static Object[] compactImmediateMethodCallZero(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome) {
        bindOwnedReturnHome(closure, returnHome, caller.taskForRuntime(), true);
        return withAuthoritiesOf(
                new Object[] {
                    closure, receiver, methodHome, caller, returnHome,
                    null, null, null, null, null, null, null, null
                },
                caller);
    }

    /**
     * PERF038-H: guarded Send1, with the supplied value placed
     * directly into the final frame array.
     */
    static Object[] compactImmediateMethodCallOne(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object supplied0) {
        bindOwnedReturnHome(closure, returnHome, caller.taskForRuntime(), true);
        return withAuthoritiesOf(
                new Object[] {
                    closure, receiver, methodHome, caller, returnHome,
                    null, null, null, null, null, null, null, null, supplied0
                },
                caller);
    }

    /**
     * PERF025 compact direct source-backed Closure call. {@code task} is the
     * exact owning Task of a Task-owned entry, or {@code null} for a guest call
     * whose callee inherits the caller's Task/dynamic-control state.
     */
    static Object[] compactDirectClosureCall(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosTask task,
            Object[] supplied) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(supplied, "supplied");
        ProtosReturnHome returnHome = ProtosClosureCallPreparation.invocationHomeForColdEntry(closure);
        bindOwnedReturnHome(
                closure, returnHome, task != null ? task : caller.taskForRuntime());
        return headerWithSupplied(
                closure, DIRECT_CLOSURE_CALL, null, caller, returnHome, task, supplied);
    }

    /**
     * PERF038-H: admitted direct Call0 with an already-selected return home.
     * There is no explicit Task on an ordinary guest call.
     */
    static Object[] compactDirectClosureCallZeroPrepared(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosReturnHome returnHome) {
        bindOwnedReturnHome(closure, returnHome, caller.taskForRuntime());
        return withAuthoritiesOf(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, caller, returnHome,
                    null, null, null, null, null, null, null, null
                },
                caller);
    }

    /**
     * PERF038-H: admitted direct Call1 with an already-selected home.
     * The supplied value is placed directly in the final frame.
     */
    static Object[] compactDirectClosureCallOnePrepared(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object supplied0) {
        bindOwnedReturnHome(closure, returnHome, caller.taskForRuntime());
        return withAuthoritiesOf(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, caller, returnHome,
                    null, null, null, null, null, null, null, null, supplied0
                },
                caller);
    }

    /**
     * PERF038-H: one-argument direct Closure invocation.
     * No intermediate supplied-argument array is constructed.
     */
    static Object[] compactDirectClosureCallOne(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosTask task,
            Object supplied0) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        ProtosReturnHome returnHome = ProtosClosureCallPreparation.invocationHomeForColdEntry(closure);
        bindOwnedReturnHome(
                closure, returnHome, task != null ? task : caller.taskForRuntime());
        Object[] arguments = new Object[] {
            closure, DIRECT_CLOSURE_CALL, null, caller, returnHome,
            task, null, null, null, null, null, null, null, supplied0
        };
        return withAuthoritiesOf(arguments, caller);
    }

    /*
     * PLAT070: a compact invocation whose Closure captured no home owns the materialized home in
     * its header; that home is bound to the invocation's known Task (the explicit Task of a
     * Task-owned entry, otherwise the exact caller's Task) before the callee body can create a
     * Closure capturing it. A captured home, a shared unobservable marker or an unknown Task
     * (Task-free invocation) is never bound. Ordinary-call cost: one field read and, for a fresh
     * home, one write; no activation, Context or caller chain is materialized.
     */
    static void bindOwnedReturnHome(
            ProtosClosureValue closure, ProtosReturnHome returnHome, ProtosTask task) {
        bindOwnedReturnHome(closure, returnHome, task, false);
    }

    /*
     * The same ownership rule in an explicit invocation role: an immediate method invocation
     * owns the effective home in its header even when its Closure captured another one, which
     * belongs to the creating invocation and is never bound here.
     */
    static void bindOwnedReturnHome(
            ProtosClosureValue closure,
            ProtosReturnHome returnHome,
            ProtosTask task,
            boolean methodInvocation) {
        if (task != null && returnHome.isMaterialized()
                && closure.ownsInvocationReturnHomeForRuntime(methodInvocation)) {
            returnHome.bindOwnerTaskForRuntime(task);
        }
    }

    /**
     * PLAT070: binds the home owned by the compact or published invocation in {@code arguments}
     * to {@code task} before a Task-owned entry runs it, without materializing an activation.
     */
    static void bindOwnedReturnHomeForTaskEntry(Object[] arguments, ProtosTask task) {
        Object first = arguments[CLOSURE_INDEX];
        if (first instanceof ProtosActivation published) {
            published.attachTask(task);
            return;
        }
        if (first instanceof ProtosClosureValue closure
                && arguments.length > RETURN_HOME_INDEX
                && arguments[RETURN_HOME_INDEX] instanceof ProtosReturnHome home) {
            requireCompactCall(arguments);
            ProtosTask entryTask = inheritInvocationTask(arguments, task);
            if (!isFunctionCall(arguments) && task != null && entryTask != task) {
                throw new IllegalArgumentException("method Task entry requires its exact owning Task");
            }
            bindOwnedReturnHome(closure, home, entryTask, !isFunctionCall(arguments));
        }
    }

    /**
     * PERF038-H: direct Call0 frame after a guarded proof that this
     * invocation has no observable ReturnHome; the home slot holds the
     * identity-stable unobservable marker.
     */
    static Object[] compactDirectClosureCallZeroNoHome(
            ProtosClosureValue closure,
            ProtosActivation caller) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        return withAuthoritiesOf(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, caller, ProtosReturnHome.unobservable(),
                    null, null, null, null, null, null, null, null
                },
                caller);
    }

    /**
     * PERF038-H: complete direct Call1 ABI without allocating an
     * intermediate supplied-argument array.
     */
    static Object[] compactDirectClosureCallOneNoHome(
            ProtosClosureValue closure,
            ProtosActivation caller,
            Object supplied0) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        return withAuthoritiesOf(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, caller,
                    ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(),
                    null, null, null, null, null, null, null, null, supplied0
                },
                caller);
    }

    /**
     * Validated Call1 construction. Slot 3 accepts exactly null or the exact
     * {@link ProtosActivation}; the source dispatcher transports the exact
     * caller only when the effective callee root requested it. The execution
     * authorities are written separately (see {@link
     * #establishExecutionAuthorities}); an exact caller supplies them here.
     * No caller frame arguments or wrapper are retained. Cold exact recovery
     * requires an active guest caller; a synthetic off-stack header cannot
     * supply it.
     */
    static Object[] compactDirectClosureCallOneNoHome(
            ProtosClosureValue closure,
            Object callerReference,
            Object supplied0) {
        Objects.requireNonNull(closure, "closure");
        if (callerReference != null && !(callerReference instanceof ProtosActivation)) {
            throw new IllegalArgumentException(
                    "Invalid direct Closure-call caller payload");
        }
        return compactAdmittedTerminalClosureCallOneNoHome(
                closure, callerReference, supplied0);
    }


    /**
     * Trusted construction after direct-call admission. The caller payload is
     * already null or an exact Activation, according to callee needs. This
     * skips validation but does not broaden the legal ABI. No caller
     * publication or copy occurs here; no ancestral argument array is stored.
     * The Object-overload retains validation for untrusted inputs.
     */
    static Object[] compactAdmittedTerminalClosureCallOneNoHome(
            ProtosClosureValue closure,
            Object callerReference,
            Object supplied0) {
        return withAuthoritiesOfCaller(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, callerReference,
                    ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(),
                    null, null, null, null, null, null, null, null, supplied0
                },
                callerReference);
    }

    /**
     * Direct source-call header with an exact invocation ReturnHome.
     *
     * The caller is transported without publication. The invocation
     * home is selected once by the caller and retained by identity.
     */
    static Object[] compactDispatchedClosureCallOne(
            ProtosClosureValue closure,
            Object callerReference,
            ProtosReturnHome returnHome,
            Object supplied0) {
        return withAuthoritiesOfCaller(
                new Object[] {
                    closure, DIRECT_CLOSURE_CALL, null, callerReference, returnHome,
                    null, null, null, null, null, null, null, null, supplied0
                },
                callerReference);
    }

    /*
     * The single construction of every call entered through
     * ProtosFunctionCallDispatchers. A function call writes the direct-call
     * marker and no methodHome; a selected method writes its receiver and
     * methodHome. The caller is transported as is (exact or deferred) and the
     * ReturnHome is the exact object selected by the dispatcher: captured,
     * freshly owned, or the unobservable marker. The Task and execution
     * authority positions stay empty here; the dispatcher establishes them
     * before entering the effective callee.
     */
    static Object[] dispatchedCall0(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome) {
        return new Object[] {
            closure, receiverSlot, methodHomeSlot, callerReference, returnHome,
            null, null, null, null, null, null, null, null
        };
    }

    static Object[] dispatchedCall1(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome, Object a0) {
        return new Object[] {
            closure, receiverSlot, methodHomeSlot, callerReference, returnHome,
            null, null, null, null, null, null, null, null, a0
        };
    }

    static Object[] dispatchedCall2(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome, Object a0, Object a1) {
        return new Object[] {
            closure, receiverSlot, methodHomeSlot, callerReference, returnHome,
            null, null, null, null, null, null, null, null, a0, a1
        };
    }

    static Object[] dispatchedCall3(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome,
            Object a0, Object a1, Object a2) {
        return new Object[] {
            closure, receiverSlot, methodHomeSlot, callerReference, returnHome,
            null, null, null, null, null, null, null, null, a0, a1, a2
        };
    }

    static Object[] dispatchedCall4(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome,
            Object a0, Object a1, Object a2, Object a3) {
        return new Object[] {
            closure, receiverSlot, methodHomeSlot, callerReference, returnHome,
            null, null, null, null, null, null, null, null, a0, a1, a2, a3
        };
    }

    static Object[] dispatchedCallN(
            ProtosClosureValue closure, Object receiverSlot, Object methodHomeSlot,
            Object callerReference, ProtosReturnHome returnHome, Object[] supplied) {
        Object[] arguments = new Object[HEADER_LENGTH + supplied.length];
        arguments[CLOSURE_INDEX] = closure;
        arguments[RECEIVER_INDEX] = receiverSlot;
        arguments[METHOD_HOME_INDEX] = methodHomeSlot;
        arguments[CALLER_INDEX] = callerReference;
        arguments[RETURN_HOME_INDEX] = returnHome;
        System.arraycopy(supplied, 0, arguments, SUPPLIED_ARGUMENT_OFFSET, supplied.length);
        return arguments;
    }

    /** A function-call array with the dispatcher-owned slots still empty. */
    static Object[] functionCallArguments(Object[] supplied) {
        return dispatchedCallN(null, DIRECT_CLOSURE_CALL, null, null, null, supplied);
    }

    /** {@link #functionCallArguments(Object[])} of no positional argument. */
    static Object[] functionCallArguments0() {
        return dispatchedCall0(null, DIRECT_CLOSURE_CALL, null, null, null);
    }

    /** {@link #functionCallArguments(Object[])} of exactly one positional argument. */
    static Object[] functionCallArguments1(Object a0) {
        return dispatchedCall1(null, DIRECT_CLOSURE_CALL, null, null, null, a0);
    }

    /** {@link #functionCallArguments(Object[])} of exactly two positional arguments. */
    static Object[] functionCallArguments2(Object a0, Object a1) {
        return dispatchedCall2(null, DIRECT_CLOSURE_CALL, null, null, null, a0, a1);
    }

    /** A method-call array with the dispatcher-owned slots still empty. */
    static Object[] methodCallArguments(
            Object receiver, ProtosObjectValue methodHome, Object[] supplied) {
        return dispatchedCallN(null, receiver, methodHome, null, null, supplied);
    }

    /**
     * A Task-owned function call (task entry): slot 5 carries
     * the exact owning Task.
     */
    static Object[] taskFunctionCallArguments(ProtosTask task, Object[] supplied) {
        Object[] arguments =
                dispatchedCallN(null, DIRECT_CLOSURE_CALL, null, null, null, supplied);
        arguments[TASK_INDEX] = task;
        return arguments;
    }

    /** The current receiver, without publishing the invocation's activation. */
    static Object currentReceiver(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).receiver();
        }
        return isDirectClosureCall(arguments)
                ? compactClosure(arguments).capturedReceiver()
                : arguments[RECEIVER_INDEX];
    }

    /** The selected method home, without publishing the invocation. */
    static ProtosObjectValue compactMethodHome(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).methodHomeOrNullForRuntime();
        }
        return isFunctionCall(arguments) ? compactClosure(arguments).methodHome().orElse(null)
                : (ProtosObjectValue) arguments[METHOD_HOME_INDEX];
    }

    /** Whether a invocation header array built for the dispatcher is an unbound function call. */
    static boolean isFunctionCall(Object[] arguments) {
        return arguments[RECEIVER_INDEX] == DIRECT_CLOSURE_CALL;
    }

    /**
     * Transports Task identity independently of the invocation role,
     * caller, method home and return home, through the dedicated Task
     * position. An explicitly assigned Task takes precedence and is never
     * overwritten by the inherited one.
     */
    static ProtosTask inheritInvocationTask(
            Object[] arguments, ProtosTask inherited) {
        Object explicit = arguments[TASK_INDEX];
        if (explicit != null && !(explicit instanceof ProtosTask)) {
            throw new IllegalArgumentException(
                    "Task slot has an invalid representation");
        }
        ProtosTask task = explicit instanceof ProtosTask assigned
                ? assigned : inherited;

        arguments[TASK_INDEX] = task;

        if (task != null) {
            arguments[DIRECT_DYNAMIC_CONTROL_INDEX] = null;
            arguments[DEFERRED_OPERATION_INDEX] = null;
            arguments[DEFERRED_RELEASE_INDEX] = null;
        }
        return task;
    }

    /** Writes the receiver and methodHome of a selected method. */
    static void bindMethod(Object[] arguments, Object receiver, ProtosObjectValue methodHome) {
        arguments[RECEIVER_INDEX] = receiver;
        arguments[METHOD_HOME_INDEX] = methodHome;
    }

    /** Writes the dispatcher-owned header slots. */
    static void completeDispatchedHeader(
            Object[] arguments,
            ProtosClosureValue closure,
            Object callerReference,
            ProtosReturnHome returnHome) {
        arguments[CLOSURE_INDEX] = closure;
        arguments[CALLER_INDEX] = callerReference;
        arguments[RETURN_HOME_INDEX] = Objects.requireNonNull(returnHome, "returnHome");
    }

    /**
     * Establishes the execution authorities of the invocation in {@code
     * arguments} before its effective callee is entered. The inherited state
     * comes from the authoritative explicit caller Activation when one is
     * supplied, otherwise from the current caller frame's own arguments (its
     * published Activation or its transported authority positions); a
     * resumer frame never substitutes for an explicit caller. The selected
     * Closure's own Prelude and defining module key take precedence over the
     * inherited ones, independently. ActorModuleState and ExecutionDomain are
     * the inherited identities. Nothing is published, allocated or recovered
     * from another invocation; with no source the positions stay empty.
     */
    static void prepareExecutionAuthorities(
            Object[] arguments,
            ProtosClosureValue closure,
            Object[] callerFrameArgumentsOrNull,
            Object explicitCaller) {
        if (explicitCaller instanceof ProtosActivation caller) {
            establishExecutionAuthorities(arguments, closure, caller);
        } else if (callerFrameArgumentsOrNull != null) {
            inheritExecutionAuthorities(arguments, closure, callerFrameArgumentsOrNull);
        }
    }

    /** Writes the authorities inherited from the exact {@code source} execution. */
    static void establishExecutionAuthorities(
            Object[] arguments, ProtosClosureValue closure, ProtosActivation source) {
        ProtosPrelude own = closure.preludeOrNullForRuntime();
        arguments[PRELUDE_INDEX] = own != null ? own : source.preludeOrNullForRuntime();
        ProtosModuleKey origin = closure.definingModuleKeyOrNullForRuntime();
        arguments[MODULE_KEY_INDEX] =
                origin != null ? origin : source.currentModuleKeyOrNullForRuntime();
        arguments[ACTOR_MODULE_STATE_INDEX] = source.actorModuleState();
        arguments[EXECUTION_DOMAIN_INDEX] = source.executionDomain();
        writeTaskFreeControl(arguments, source);
    }

    private static void inheritExecutionAuthorities(
            Object[] arguments, ProtosClosureValue closure, Object[] callerArguments) {
        if (callerArguments.length > CLOSURE_INDEX
                && callerArguments[CLOSURE_INDEX] instanceof ProtosActivation published) {
            establishExecutionAuthorities(arguments, closure, published);
            return;
        }
        if (callerArguments.length < HEADER_LENGTH
                || !(callerArguments[CLOSURE_INDEX] instanceof ProtosClosureValue)) {
            return;
        }
        ProtosPrelude own = closure.preludeOrNullForRuntime();
        arguments[PRELUDE_INDEX] = own != null ? own : callerArguments[PRELUDE_INDEX];
        ProtosModuleKey origin = closure.definingModuleKeyOrNullForRuntime();
        arguments[MODULE_KEY_INDEX] =
                origin != null ? origin : callerArguments[MODULE_KEY_INDEX];
        arguments[ACTOR_MODULE_STATE_INDEX] = callerArguments[ACTOR_MODULE_STATE_INDEX];
        arguments[EXECUTION_DOMAIN_INDEX] = callerArguments[EXECUTION_DOMAIN_INDEX];
        arguments[DIRECT_DYNAMIC_CONTROL_INDEX] = callerArguments[DIRECT_DYNAMIC_CONTROL_INDEX];
        arguments[DEFERRED_OPERATION_INDEX] = callerArguments[DEFERRED_OPERATION_INDEX];
        arguments[DEFERRED_RELEASE_INDEX] = callerArguments[DEFERRED_RELEASE_INDEX];
    }

    /*
     * Fixed-shape producers given the exact caller: the Task and execution
     * authorities are those an invocation made by that caller inherits.
     */
    private static Object[] withAuthoritiesOf(Object[] arguments, ProtosActivation caller) {
        establishExecutionAuthorities(
                arguments, (ProtosClosureValue) arguments[CLOSURE_INDEX], caller);
        inheritInvocationTask(arguments, caller.taskForRuntime());
        return arguments;
    }

    /*
     * Writes the Task-free dynamic-control authorities of {@code source}, each
     * in its own position; a Task-owned invocation carries none of them.
     */
    @TruffleBoundary
    private static void writeTaskFreeControl(
            Object[] arguments, ProtosActivation source) {
        arguments[DIRECT_DYNAMIC_CONTROL_INDEX] = null;
        arguments[DEFERRED_OPERATION_INDEX] = null;
        arguments[DEFERRED_RELEASE_INDEX] = null;

        if (source.taskForRuntime() != null
                || arguments[TASK_INDEX] != null) {
            return;
        }

        ProtosIoReleaseExecution release =
                source.deferredCPrimeReleaseForRuntime().orElse(null);
        if (release != null) {
            arguments[DEFERRED_RELEASE_INDEX] = release;
            return;
        }

        ProtosIoOperation operation =
                source.deferredCPrimeOperationForRuntime().orElse(null);
        if (operation != null) {
            arguments[DEFERRED_OPERATION_INDEX] = operation;
            return;
        }

        arguments[DIRECT_DYNAMIC_CONTROL_INDEX] =
                source.dynamicControlStateIfPresent().orElse(null);
    }

    /*
     * Without an exact caller only the selected Closure's own authorities
     * are known: its Prelude and defining module key.
     */
    private static Object[] withAuthoritiesOfCaller(Object[] arguments, Object callerReference) {
        if (callerReference instanceof ProtosActivation caller) {
            return withAuthoritiesOf(arguments, caller);
        }
        ProtosClosureValue closure = (ProtosClosureValue) arguments[CLOSURE_INDEX];
        arguments[PRELUDE_INDEX] = closure.preludeOrNullForRuntime();
        arguments[MODULE_KEY_INDEX] = closure.definingModuleKeyOrNullForRuntime();
        return arguments;
    }

    /** The receiver slot value of an unbound function call. */
    static Object functionCallMarker() {
        return DIRECT_CLOSURE_CALL;
    }

    /**
     * The materialized ReturnHome this
     * activation owns, or {@code null} when its home is captured from an
     * outer activation by an ordinary invocation, is the unobservable marker,
     * or the arguments are not a invocation header Closure header. An immediate method
     * invocation owns the home in its header even when its Closure captured
     * another one. Read from the header, so the identity is exactly the one
     * the dispatcher wrote.
     */
    static ProtosReturnHome ownedReturnHomeOrNull(Object[] arguments) {
        if (arguments.length < HEADER_LENGTH) {
            return null;
        }
        Object owner = arguments[CLOSURE_INDEX];
        ProtosReturnHome home;
        if (owner instanceof ProtosActivation activation) {
            if (!activation.ownsReturnHome()) {
                return null;
            }
            home = activation.returnHomeOrNullForRuntime();
        } else if (owner instanceof ProtosClosureValue closure
                && arguments[RETURN_HOME_INDEX] instanceof ProtosReturnHome slot) {
            if (!closure.ownsInvocationReturnHomeForRuntime(!isFunctionCall(arguments))) {
                return null;
            }
            home = slot;
        } else {
            return null;
        }
        return home != null && home.isMaterialized() ? home : null;
    }

    /**
     * PERF038-I: trusted invocation header construction for the admitted direct tier of
     * InvokeMethodOneTail: an immediate method call (slots 1 and 2 hold the
     * receiver and the selected method home) whose caller slot carries the
     * demand-selected null or exact Activation. The guarded selection proved
     * a source Closure with an unobservable ReturnHome; the primitive-result
     * accepting marker lets the callee return a numeric carrier, which the
     * caller root's return epilogue projects. No validation, caller
     * publication or intermediate array occurs here.
     */
    static Object[] compactAdmittedTerminalMethodCallOneNoHome(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            Object callerReference,
            Object supplied0) {
        return withAuthoritiesOfCaller(
                new Object[] {
                    closure, receiver, methodHome, callerReference,
                    ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(),
                    null, null, null, null, null, null, null, null, supplied0
                },
                callerReference);
    }

    /**
     * Returns an already transported exact caller Activation unchanged.
     * A null payload is rejected here, as are arrays and wrappers. Cold
     * recovery is performed
     * by {@link #resolveCallerSlot} only while the guest caller is active;
     * it registers exact-activation demand for later calls.
     */
    static ProtosActivation resolveExactCaller(Object callerReference) {
        if (callerReference instanceof ProtosActivation activation) {
            return activation;
        }
        throw new IllegalStateException(
                "I115: exact caller activation was not transported");
    }



    static ProtosActivation resolveAdmittedCaller(Object callerReference) {
        return resolveExactCaller(callerReference);
    }





    /**
     * Resolves this invocation's caller identity for a genuine caller
     * observation. An exact Activation answers directly; null requires cold
     * active-stack recovery of the single requested caller, which records
     * NEEDS_EXACT_ACTIVATION on the callee. The current frame's arguments
     * identify the invocation in that walk and are never retained by another
     * invocation. Execution authorities are never obtained this way.
     */
    private static ProtosActivation resolveCallerSlot(Object[] arguments) {
        Object callerReference = arguments[CALLER_INDEX];
        if (callerReference == null) {
            return ProtosReadCallerFrameNode.resolve(arguments, true);
        }
        return resolveExactCaller(callerReference);
    }

    /**
     * Whether the yielding source frame whose arguments are {@code arguments}
     * still lacks its exact caller: an unpublished compact invocation whose
     * caller slot is empty. A published activation already carries its
     * provenance and an exact caller is kept, so repeated suspension does
     * nothing.
     */
    static boolean needsSuspendedCallerSeal(Object[] arguments) {
        return arguments.length >= HEADER_LENGTH
                && arguments[CLOSURE_INDEX] instanceof ProtosClosureValue
                && !(arguments[CALLER_INDEX] instanceof ProtosActivation);
    }

    /**
     * Suspension-boundary caller seal, performed on the actual retained
     * source frame of the yielding invocation before its continuation result
     * is created. The caller is still on the active stack; once resumed, the
     * original caller frame has returned and the resumer can never stand in
     * for it. The single requested caller is recovered without registering a
     * caller need, because a suspension alone is no caller observation, and
     * its exact Activation is written into this invocation's own caller slot.
     * No other slot is touched.
     */
    @TruffleBoundary
    static void sealSuspendedCaller(Object[] arguments) {
        if (!needsSuspendedCallerSeal(arguments) || !isCompactCall(arguments)) {
            return;
        }
        arguments[CALLER_INDEX] = ProtosReadCallerFrameNode.resolve(arguments, false);
    }

    /**
     * Admitted Send0 with a proven unobservable ReturnHome. The caller
     * payload is null or an exact Activation, as selected by the producer
     * from callee demand. Construction does not publish a caller.
     */
    static Object[] compactImmediateMethodCallZeroNoHome(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            Object callerReference) {
        return withAuthoritiesOfCaller(
                new Object[] {
                    closure, receiver, methodHome, callerReference,
                    ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(),
                    null, null, null, null, null, null, null, null
                },
                callerReference);
    }

    /**
     * I102: the invocation header frame arguments of an ordinary Closure entry whose exact
     * activation already exists (the generic, rich invocation path). The
     * activation is published in argument 0 from the start, so every reader
     * takes its published path and that activation remains the invocation's
     * single identity.
     *
     * <p>No caller, receiver or return home is synthesized. Slots 1 and 2
     * carry the activation's own receiver and method home when it has a method
     * home, otherwise the direct-call tag and no method home.
     * Slot 5 carries the activation's Task and slots 6 to 10 its execution
     * authorities. The caller slot is {@code null}:
     * the activation
     * already holds every provenance field, so no caller is ever consulted in
     * published state. The return-home slot is the activation's exact home,
     * and the supplied values follow at {@link #SUPPLIED_ARGUMENT_OFFSET}.
     *
     * <p>Published-state contract: the caller slot is read only behind an
     * "argument 0 is still the Closure" guard ({@link
     * #isUnmaterializedCompactCall} or the full {@link #hasCompactHeader}
     * validation), so {@code null} there is never taken for a caller nor
     * dereferenced; prelude, Task, receiver, method home and arguments of a
     * published invocation are read from its activation. Copying the supplied
     * values reads the activation's deferred value list (or its existing
     * guest Array) and never creates the guest Array or the Context.
     *
     * <p>preparation registers a published physical ReturnHome
     * owner with the root of {@code effectiveTarget} before the target may
     * execute, so a proven no-home root switches to owned-home completion.
     */
    static Object[] publishedInvocation(
            ProtosActivation activation,
            RootCallTarget effectiveTarget) {
        Objects.requireNonNull(activation, "activation");
        /*
         * Every Closure invocation activation receives its home from
         * ProtosClosureValue#invocationReturnHomeForRuntime (never null) or
         * from a validated compact header; only non-invocation activations
         * (module, bootstrap, top-level) have none, and they never enter
         * through this ABI.
         */
        ProtosReturnHome returnHome =
                activation.returnHome()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "ordinary Closure entry requires the invocation's"
                                                        + " return home; this activation is not a"
                                                        + " Closure invocation"));
        ProtosBytecodeRootNode effectiveRoot =
                ProtosFunctionCallDispatchers.calleeRootOrNull(effectiveTarget);
        if (effectiveRoot != null) {
            effectiveRoot.admitPublishedPhysicalOwner(activation);
        }
        List<?> supplied = activation.suppliedArgumentsForRuntime();
        Object[] arguments = new Object[SUPPLIED_ARGUMENT_OFFSET + supplied.size()];
        arguments[CLOSURE_INDEX] = activation;
        ProtosObjectValue methodHome = activation.methodHome().orElse(null);
        if (methodHome != null) {
            arguments[RECEIVER_INDEX] = activation.receiver();
            arguments[METHOD_HOME_INDEX] = methodHome;
        } else {
            arguments[RECEIVER_INDEX] = DIRECT_CLOSURE_CALL;
        }
        arguments[RETURN_HOME_INDEX] = returnHome;
        arguments[TASK_INDEX] = activation.taskForRuntime();
        arguments[PRELUDE_INDEX] = activation.preludeOrNullForRuntime();
        arguments[MODULE_KEY_INDEX] = activation.currentModuleKeyOrNullForRuntime();
        arguments[ACTOR_MODULE_STATE_INDEX] = activation.actorModuleState();
        arguments[EXECUTION_DOMAIN_INDEX] = activation.executionDomain();
        writeTaskFreeControl(arguments, activation);
        for (int index = 0; index < supplied.size(); index++) {
            arguments[SUPPLIED_ARGUMENT_OFFSET + index] = supplied.get(index);
        }
        return arguments;
    }

    private static Object[] headerWithSupplied(
            ProtosClosureValue closure,
            Object kindOrReceiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            ProtosTask task,
            Object[] supplied) {
        Object[] arguments = new Object[SUPPLIED_ARGUMENT_OFFSET + supplied.length];
        arguments[CLOSURE_INDEX] = closure;
        arguments[RECEIVER_INDEX] = kindOrReceiver;
        arguments[METHOD_HOME_INDEX] = methodHome;
        arguments[CALLER_INDEX] = caller;
        arguments[RETURN_HOME_INDEX] = returnHome;
        arguments[TASK_INDEX] = task;
        System.arraycopy(supplied, 0, arguments, SUPPLIED_ARGUMENT_OFFSET, supplied.length);
        return withAuthoritiesOf(arguments, caller);
    }

    static boolean hasActivation(Frame frame) {
        if (frame == null) {
            return false;
        }
        return hasActivation(frame.getArguments());
    }

    static boolean hasActivation(Object[] arguments) {
        return arguments.length > 0
                && (arguments[0] instanceof ProtosActivation
                        || isCompactCall(arguments));
    }

    static ProtosActivation activation(Frame frame) {
        if (frame == null) {
            throw new IllegalStateException(
                    "Execution node requires Protos frame arguments");
        }
        return activation(frame.getArguments());
    }

    /**
     * PERF038-C: true when argument 0 already holds the exact activation of
     * this invocation (a published invocation header entry, or a compact call whose
     * activation was published by {@link #materializeCompactActivation}).
     * Exactly the first branch of {@link #activation(Object[])}, so a caller
     * that guards on it may read {@link #publishedActivation} without the
     * materialization path.
     */
    static boolean hasPublishedActivation(Object[] arguments) {
        return arguments.length > CLOSURE_INDEX
                && arguments[CLOSURE_INDEX] instanceof ProtosActivation;
    }

    /** The activation already published in argument 0; see {@link #hasPublishedActivation}. */
    static ProtosActivation publishedActivation(Object[] arguments) {
        return (ProtosActivation) arguments[CLOSURE_INDEX];
    }

    /**
     * Returns the exact activation of a target-argument array, materializing
     * and publishing it into argument 0 when it is still in compact form.
     */
    static ProtosActivation activation(Object[] arguments) {
        if (arguments.length > 0
                && arguments[0] instanceof ProtosActivation activation) {
            return activation;
        }
        return materializeCompactActivation(arguments);
    }

    /*
     * TEST009-E: materializing a compact call's activation is the rare path of
     * activation(Object[]) and is host-side object construction with no
     * partial-evaluation value; inlined, it was expanded into every operation
     * that may consult the current activation (several hundred nodes per site).
     *
     * The activation is built from this invocation's own Closure, receiver,
     * method home, supplied range and ReturnHome, and from the execution
     * authorities transported in its own arguments. No caller is resolved and
     * no other invocation is materialized; publication changes only this
     * invocation's slot 0.
     */
    @TruffleBoundary
    private static ProtosActivation materializeCompactActivation(Object[] arguments) {
        if (!isCompactCall(arguments)) {
            throw new IllegalStateException(
                    "Execution node requires a Protos activation or compact source-call ABI");
        }
        ProtosClosureValue closure =
                (ProtosClosureValue) arguments[CLOSURE_INDEX];
        ProtosActorModuleState actorModuleState =
                (ProtosActorModuleState) arguments[ACTOR_MODULE_STATE_INDEX];
        ProtosActorExecutionDomain executionDomain =
                (ProtosActorExecutionDomain) arguments[EXECUTION_DOMAIN_INDEX];
        if (actorModuleState == null || executionDomain == null) {
            throw new IllegalStateException(
                    "invocation was entered without its execution authorities");
        }
        ProtosPrelude prelude = (ProtosPrelude) arguments[PRELUDE_INDEX];
        ProtosModuleKey moduleKey = (ProtosModuleKey) arguments[MODULE_KEY_INDEX];
        ProtosReturnHome returnHome = normalizedReturnHome(arguments[RETURN_HOME_INDEX]);
        /*
         * The supplied values stay backed by this frame-argument array: the
         * user-argument range is written once by its constructor and never
         * mutated, so the activation adopts it as a read-only view rather
         * than copying it.
         */
        List<?> supplied =
                ProtosActivation.frameBackedSuppliedArgumentsForRuntime(
                        arguments, SUPPLIED_ARGUMENT_OFFSET);

        ProtosActivation materialized;
        if (isDirectClosureCall(arguments)) {
            materialized =
                    ProtosActivation.forDirectClosureInvocationWithReturnHomeForRuntime(
                            closure,
                            supplied,
                            prelude,
                            actorModuleState,
                            moduleKey,
                            executionDomain,
                            returnHome);
        } else {
            materialized =
                    ProtosActivation.forImmediateMethodInvocationWithReturnHomeForRuntime(
                            closure,
                            supplied,
                            arguments[RECEIVER_INDEX],
                            (ProtosObjectValue) arguments[METHOD_HOME_INDEX],
                            prelude,
                            actorModuleState,
                            moduleKey,
                            executionDomain,
                            returnHome);
        }

        // The transported Task takes precedence over Task-free dynamic control.
        ProtosTask task = explicitTask(arguments);

        if (task != null) {
            materialized.attachTask(task);
        } else {
            ProtosIoReleaseExecution release =
                    (ProtosIoReleaseExecution)
                            arguments[DEFERRED_RELEASE_INDEX];

            ProtosIoOperation operation =
                    (ProtosIoOperation)
                            arguments[DEFERRED_OPERATION_INDEX];

            ProtosDynamicControlState state =
                    (ProtosDynamicControlState)
                            arguments[DIRECT_DYNAMIC_CONTROL_INDEX];

            if (release != null) {
                materialized.attachDeferredCPrimeReleaseForRuntime(release);
            } else if (operation != null) {
                materialized.attachDeferredCPrimeOperationForRuntime(operation);
            } else if (state != null) {
                materialized.inheritDirectDynamicControlState(state);
            }
        }

        /*
         * Debugger/NodeLibrary observation may request the activation before
         * the semantic helper operation does. Publish the exact materialized
         * activation back into this frame so every observer and the helper
         * share one fresh guest execution-context identity.
         */
        arguments[CLOSURE_INDEX] = materialized;
        return materialized;
    }

    /**
     * Capture by a compact root. A creator capture publishes its exact
     * activation while caller provenance is still available, but leaves its
     * guest Context deferred. An inherited-only capture reuses the existing
     * lexical chain without publishing this root.
     *
     * <p>when this invocation's exact activation is already
     * published (for example because its frame was bound to a frame-backed
     * lexical view), that activation is reused as the one owner: the Closure
     * captures its lexical environment node, so it reaches the same live
     * physical bindings as the creator, and keeps its receiver, method home,
     * ReturnHome, Prelude and module key. No second owner is reconstructed.
     *
     * <p>PLAT066-C: when {@code capturesCreatorContext} is false the
     * lowering classified {@code definition} as not capturing its creator's
     * execution context, and the new Closure receives the creator's own
     * captured environment (the invoked Closure's, invocation header argument 0) unchanged:
     * no deferred owner of this invocation is created, so nothing retains the
     * frame or its arguments. A recorded divergence from the unconditional
     * capture of {@code CALLABLES.md}, pending an owner decision.
     *
     * <p>: when the definition also cannot observe its
     * ReturnHome and needs no inherited environment, such a Closure is the
     * lightweight {@link ProtosClosureValue#experimentalNonCapturing}
     * representation; it retains only the creator's admitted Prelude, and
     * the creator's environment, receiver, methodHome and ReturnHome are not
     * consulted. A definition that
     * may observe its ReturnHome (for example {@code (value) => { ^value }})
     * keeps the construction with the creator's ReturnHome.
     */
    static ProtosClosureValue materializeCompactClosure(
            Object[] arguments,
            CanonicalClosure definition,
            ProtosClosureExecutionPlanCell executionPlanCell,
            boolean capturesCreatorContext,
            boolean requiresInheritedLexicalEnvironment,
            boolean mayObserveReturnHome,
            ProtosLexicalCell[] capturedCells) {
        if (!capturesCreatorContext && !requiresInheritedLexicalEnvironment && !mayObserveReturnHome) {
            return ProtosClosureValue.experimentalNonCapturing(
                    definition,
                    executionPlanCell.plan(),
                    definingModuleKeyForClosureCreation(arguments),
                    creatorPreludeForClosureCreation(arguments),
                    capturedCells);
        }
        if (hasPublishedActivation(arguments)) {
            ProtosActivation owner = publishedActivation(arguments);
            return new ProtosClosureValue(
                    definition,
                    capturesCreatorContext
                            ? owner.lexicalEnvironmentForClosureCapture()
                            : owner.capturedLexicalEnvironmentForRuntime(),
                    owner.receiver(),
                    owner.methodHomeOrNullForRuntime(),
                    owner.returnHomeOrNullForRuntime(),
                    owner.preludeOrNullForRuntime(),
                    executionPlanCell.plan(),
                    owner.definingModuleKeyForClosureCreation(),
                    capturedCells);
        }
        ProtosClosureValue currentClosure = compactClosure(arguments);
        boolean direct = isDirectClosureCall(arguments);
        Object receiver = direct
                ? currentClosure.capturedReceiver()
                : arguments[RECEIVER_INDEX];
        ProtosObjectValue methodHome = direct
                ? currentClosure.methodHome().orElse(null)
                : (ProtosObjectValue) arguments[METHOD_HOME_INDEX];
        ProtosLexicalEnvironment environment = capturesCreatorContext
                ? ProtosLexicalEnvironment.deferredCompactOwner(
                        arguments,
                        COMPACT_CAPTURE_OWNER)
                : currentClosure.capturedLexicalEnvironmentForRuntime();
        return new ProtosClosureValue(
                definition,
                environment,
                receiver,
                methodHome,
                compactReturnHome(arguments),
                preludeOrNull(arguments),
                executionPlanCell.plan(),
                currentClosure.definingModuleKeyOrNullForRuntime(),
                capturedCells);
    }

    /** The lexical module origin of a Closure created in this invocation. */
    static ProtosModuleKey definingModuleKeyForClosureCreation(
            Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments)
                    .definingModuleKeyForClosureCreation();
        }
        return compactClosure(arguments)
                .definingModuleKeyOrNullForRuntime();
    }

    /**
     * The lexical module origin of a Closure created from a invocation header header the
     * Bytecode DSL root has already admitted. Argument 0 alone discriminates
     * the published activation from the compact Closure (see {@link
     * #isUnmaterializedCompactCall}), so the header is neither revalidated nor
     * materialized, mutated or registered as a caller need.
     */
    static ProtosModuleKey admittedDefiningModuleKeyForClosureCreation(
            Object[] arguments) {
        Object first = arguments[CLOSURE_INDEX];
        if (first instanceof ProtosActivation activation) {
            return activation.definingModuleKeyForClosureCreation();
        }
        return ((ProtosClosureValue) first).definingModuleKeyOrNullForRuntime();
    }

    /**
     * The compact creator Closure of an admitted Bytecode DSL root, or
     * {@code null} once its activation has been published.
     *
     * <p>Precondition: {@code arguments} are the invocation header frame arguments of a
     * Closure root whose header the root has already admitted (see {@link
     * #isUnmaterializedCompactCall}); argument 0 is then either the invoked
     * Closure or its published activation. Only argument 0 is read: the
     * header is not revalidated, no caller is looked up, nothing is
     * materialized, the array is not written, no caller need is registered,
     * and the Task and ReturnHome are untouched. Arrays without that
     * precondition must use the general accessors instead.
     */
    static ProtosClosureValue admittedCompactCreatorOrNull(Object[] arguments) {
        return arguments[CLOSURE_INDEX] instanceof ProtosClosureValue closure
                ? closure
                : null;
    }

    /**
     * PERF025-H1: true while {@code arguments} are still in compact
     * source-call form, i.e. no rich activation has been materialized and
     * published for this invocation yet. The invocation's execution context
     * is then necessarily unobserved and has no lexical-binding authority
     * installed, so the root's frame locals are the only store of its
     * frame-native bindings.
     *
     * <p>PERF038-B: this is the compact/materialized discriminator of an
     * already admitted Closure-root (or inline-callback carrier) argument
     * array, not an ABI validator. Every such array is a invocation header array whose
     * argument 0 is either the invoked Closure or the published activation,
     * built by one of this class's constructors and validated by its
     * call carrier
     * before entry; the only later write of argument 0 is {@link
     * #materializeCompactActivation}, which replaces the Closure with the
     * published activation. Argument 0 alone therefore distinguishes the two
     * states, and the full header re-validation is not repeated at every
     * root-level frame operation. The materialization slow path still runs
     * the full validation.
     */
    static boolean isUnmaterializedCompactCall(Object[] arguments) {
        return arguments.length > CLOSURE_INDEX
                && arguments[CLOSURE_INDEX] instanceof ProtosClosureValue;
    }

    /**
     * PERF034-D: the compact/materialized discriminator of a scalar-local
     * lane. It is not an ABI validator: an arbitrary array whose argument 0
     * is a {@link ProtosClosureValue} (for example {@code {closure}}) yields
     * {@code true}.
     *
     * <p>Precondition: {@code arguments} are the invocation header frame arguments of a
     * Closure root admitted by the PERF034-C scalar-local lowering. It is
     * re-read at every use so a materialization between two instructions is
     * observed. Since PERF038-B this is the same discriminator as {@link
     * #isUnmaterializedCompactCall}, under the same precondition.
     */
    static boolean isUnmaterializedCompactScalarLocalCall(Object[] arguments) {
        return isUnmaterializedCompactCall(arguments);
    }

    /**
     * PERF037-B: the captured lexical chain the activation of a
     * still-unmaterialized compact call has (or would have once
     * materialized): the invoked Closure's own, for both invocation kinds.
     * Precondition: {@link #isUnmaterializedCompactCall}.
     */
    static ProtosLexicalEnvironment compactCapturedLexicalEnvironment(Object[] arguments) {
        return ((ProtosClosureValue) arguments[CLOSURE_INDEX])
                .capturedLexicalEnvironmentForRuntime();
    }

    /**
     * Live chain for selection from an admitted root, including later publication.
     * This accessor says nothing about LOCAL/CELL storage in the current frame;
     * compact selection must separately prove absence using the root's layout.
     */
    static ProtosLexicalEnvironment lexicalSelectionEnvironment(Object[] arguments) {
        return hasPublishedActivation(arguments)
                ? publishedActivation(arguments).capturedLexicalEnvironmentForRuntime()
                : compactCapturedLexicalEnvironment(arguments);
    }



    /**
     * The Prelude a new Closure retains from its creator: the creator's
     * effective Prelude, read from its published activation or its effective
     * Prelude position without publishing an activation, registering caller
     * needs or writing the header.
     */
    static ProtosPrelude creatorPreludeForClosureCreation(Object[] arguments) {
        return admittedPreludeOrNull(arguments);
    }

    /** The effective Prelude of a published or compact invocation, possibly null. */
    static ProtosPrelude preludeOrNull(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).preludeOrNullForRuntime();
        }
        requireCompactCall(arguments);
        return (ProtosPrelude) arguments[PRELUDE_INDEX];
    }

    /**
     * Reads the running root's admitted arguments without publishing an
     * activation: the published activation's Prelude, otherwise the
     * effective Prelude position. Null means the invocation has none. Any
     * other header leaves compiled code for the general accessor.
     */
    static ProtosPrelude admittedPreludeOrNull(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).preludeOrNullForRuntime();
        }
        if (arguments.length >= HEADER_LENGTH
                && arguments[CLOSURE_INDEX] instanceof ProtosClosureValue) {
            return (ProtosPrelude) arguments[PRELUDE_INDEX];
        }
        CompilerDirectives.transferToInterpreter();
        return preludeOrNull(arguments);
    }

    /**
     * The running compact invocation's own Closure, or {@code null} when the
     * arguments are not an invocation header or the invocation already
     * published its activation. Callers that cache this identity may derive
     * the Closure's captured Prelude once from its final field; a null answer
     * leaves the Prelude to {@link #admittedPreludeOrNull}. Nothing is
     * published, materialized or sent.
     */
    static ProtosClosureValue capturedClosureForSelectionOrNull(
            Object[] arguments) {
        if (arguments.length < HEADER_LENGTH) {
            return null;
        }
        Object first = arguments[CLOSURE_INDEX];
        return first instanceof ProtosClosureValue closure ? closure : null;
    }

    /**
     * Supplied positional argument count of a invocation header call, before or after
     * publication: the length never changes and the supplied values always
     * start at {@link #SUPPLIED_ARGUMENT_OFFSET}.
     */
    static int compactSuppliedArgumentCount(Object[] arguments) {
        return arguments.length - SUPPLIED_ARGUMENT_OFFSET;
    }

    /**
     * PERF038-E: {@link #compactSuppliedArgument} for an {@code index} already
     * proven below {@link #compactSuppliedArgumentCount} of the same array by
     * the caller's guard.
     */
    static Object compactSuppliedArgumentWithinCount(Object[] arguments, int index) {
        return arguments[SUPPLIED_ARGUMENT_OFFSET + index];
    }

    /**
     * PERF038-F: exactly {@code index < compactSuppliedArgumentCount(arguments)}
     * for a non-negative {@code index}.
     */
    static boolean compactHasSuppliedArgument(Object[] arguments, int index) {
        return arguments.length > SUPPLIED_ARGUMENT_OFFSET + index;
    }

    /**
     * PERF038-F: exactly {@code compactSuppliedArgumentCount(arguments) <=
     * maximum} for a non-negative {@code maximum}.
     */
    static boolean compactSuppliedArgumentCountAtMost(Object[] arguments, int maximum) {
        return arguments.length <= SUPPLIED_ARGUMENT_OFFSET + maximum;
    }

    /**
     * D203: supplied positional argument {@code index} of a invocation header call, or
     * canonical null when the call supplied fewer arguments. The invocation header header is
     * unchanged; only the supplied suffix length is consulted.
     */
    static Object compactSuppliedArgumentOrNull(Object[] arguments, int index) {
        return arguments.length > SUPPLIED_ARGUMENT_OFFSET + index
                ? arguments[SUPPLIED_ARGUMENT_OFFSET + index]
                : ProtosNullValue.INSTANCE;
    }

    /**
     * the number of supplied positional arguments of a invocation header call, in
     * either state (publication never changes the supplied suffix).
     */
    static int suppliedArgumentCount(Object[] arguments) {
        return arguments.length - SUPPLIED_ARGUMENT_OFFSET;
    }

    /**
     * D237 / presence of a supplied formal parameter.
     *
     * Positional compact calls retain the invocation header suffix-count test.
     * Published named calls use their association presence mask;
     * an explicitly supplied canonical null is still present.
     */
    static boolean hasSuppliedParameter(
            Object[] arguments, int index) {
        if (index < 0) {
            throw new IllegalArgumentException(
                    "negative formal parameter index");
        }

        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments)
                    .hasSuppliedParameterForRuntime(index);
        }

        return suppliedArgumentCount(arguments) > index;
    }

    /**
     * the value of a rest parameter, read from the invocation header supplied suffix:
     * the frozen Array of the supplied arguments after the first {@code
     * positionalParametersBeforeRest}, as guest values.
     */
    @TruffleBoundary
    static Object restArgumentArray(Object[] arguments, int positionalParametersBeforeRest) {
        int count = suppliedArgumentCount(arguments);
        java.util.ArrayList<Object> rest = new java.util.ArrayList<>();
        for (int index = positionalParametersBeforeRest; index < count; index++) {
            rest.add(ProtosNumericValueSupport.guestValue(
                    arguments[SUPPLIED_ARGUMENT_OFFSET + index]));
        }
        ProtosPrelude prelude = preludeOrNull(arguments);
        if (prelude == null) {
            throw new IllegalStateException(
                    "parameter binding requires an owning Core prelude");
        }
        return prelude.newFrozenArray(rest);
    }

    /** Supplied positional argument {@code index} of a invocation header call. */
    static Object compactSuppliedArgument(Object[] arguments, int index) {
        if (index < 0) {
            /* Never expose a header slot as a guest argument. */
            throw new ArrayIndexOutOfBoundsException(index);
        }
        return arguments[SUPPLIED_ARGUMENT_OFFSET + index];
    }

    /** The callee Closure of a compact source call that is still unmaterialized. */
    /**
     * the captured cells of the invoked Closure, read once at root
     * entry from argument 0: the invoked Closure of a compact call, or the
     * published activation, which
     * refers to the same array. Called only by
     * roots whose scope declares free cells; each such root copies the cells
     * into its own Bytecode locals, so no later access reads this header.
     */
    static ProtosLexicalCell[] capturedCells(Object[] arguments) {
        Object invocation = arguments[CLOSURE_INDEX];
        if (invocation instanceof ProtosClosureValue closure) {
            return closure.capturedCellsForRuntime();
        }
        if (invocation instanceof ProtosActivation activation) {
            return activation.capturedCellsForRuntime();
        }
        throw CompilerDirectives.shouldNotReachHere(
                "I115 cell-capturing root entered without its Closure");
    }

    static ProtosClosureValue compactClosure(Object[] arguments) {
        requireCompactCall(arguments);
        return (ProtosClosureValue) arguments[CLOSURE_INDEX];
    }

    /**
     * PERF025 slice 3: the compact caller of a still-unmaterialized direct
     * Closure call (or, since PERF038-D, compact immediate method call) whose
     * callee would inherit every provenance field from it, or {@code null}.
     * {@link #activation(Object[])} materializes such a call with exactly this
     * caller's prelude (the Closure has none of its own, or the same one),
     * actor module state, current module key, execution domain and effective
     * Task or dynamic-control state. A child invocation prepared
     * with this caller therefore materializes exactly as it would with the
     * not-yet-materialized callee activation as its caller.
     *
     * <p>Both invocation roles may transport a Task independently.
     * Reusing an exact caller requires that any transported Task agree
     * with the caller's Task identity.
     */
    static ProtosActivation compactInheritedProvenanceCaller(Object[] arguments) {
        if (!isCompactCall(arguments)) {
            return null;
        }
        return callerIfPreludeInherited(arguments);
    }

    /**
     * The exact caller when the activation of the invoked Closure has the
     * caller's prelude (the Closure has none of its own, or the same one),
     * else {@code null}. PERF038-E: reads the nullable prelude directly, so
     * no {@code Optional} is built. Only an exact Activation in slot 3
     * answers this relation, and only when the transported Task and
     * effective Prelude are that caller's; a null payload returns null
     * without attempting cold recovery.
     */
    private static ProtosActivation callerIfPreludeInherited(
            Object[] arguments) {
        Object caller = arguments[CALLER_INDEX];
        if (!(caller instanceof ProtosActivation activation)) {
            return null;
        }
        if (arguments[TASK_INDEX] != activation.taskForRuntime()
                || arguments[PRELUDE_INDEX] != activation.preludeOrNullForRuntime()) {
            return null;
        }
        return activation;
    }


    /**
     * PERF038-D: exactly {@link #compactInheritedProvenanceCaller} for the
     * still-unmaterialized frame arguments of an admitted Closure root (the
     * {@link #isUnmaterializedCompactCall} precondition), decided by the
     * fixed invocation header slots instead of re-validating the ABI. A transported Task
     * must agree with the exact caller's Task before provenance is reused.
     */
    static ProtosActivation unmaterializedInheritedProvenanceCaller(Object[] arguments) {
        return callerIfPreludeInherited(arguments);
    }

    /**
     * PERF038-F: true when the frame arguments of an admitted Closure root
     * are still unmaterialized and their effective Task or dynamic-control
     * state agrees with caller provenance. Together with {@link
     * #unmaterializedFullHeaderOwnPrelude} {@code ==} the caller's prelude,
     * this is exactly the non-null case of {@link
     * #unmaterializedInheritedProvenanceCaller}, decided without re-deriving
     * the ABI.
     */
    static boolean isUnmaterializedInheritingFullHeader(Object[] arguments) {
        return isUnmaterializedCompactCall(arguments)
                && (!(arguments[CALLER_INDEX] instanceof ProtosActivation activation)
                        || arguments[TASK_INDEX] == activation.taskForRuntime());
    }

    /**
     * PERF038-F: the caller slot of a invocation header header. Precondition: {@link
     * #isUnmaterializedInheritingFullHeader}; every such header was built
     * with a caller payload rewritten only by the suspension seal. An exact
     * Activation answers directly; a null payload requires cold recovery
     * from the active guest stack.
     */
    static ProtosActivation unmaterializedFullHeaderCaller(Object[] arguments) {
        Object caller = arguments[CALLER_INDEX];
        if (caller instanceof ProtosActivation activation) {
            return activation;
        }
        return resolveCallerSlot(arguments);
    }

    /**
     * PERF038-F: the invoked Closure's own (final) prelude, or {@code null}.
     * Precondition: {@link #isUnmaterializedInheritingFullHeader}.
     */
    static ProtosPrelude unmaterializedFullHeaderOwnPrelude(Object[] arguments) {
        return ((ProtosClosureValue) arguments[CLOSURE_INDEX]).preludeOrNullForRuntime();
    }

    /**
     * The invocation's exact return home, read from the fixed home slot. The
     * slot survives publication, so this is valid before and after it.
     */
    static ProtosReturnHome compactReturnHome(Object[] arguments) {
        return normalizedReturnHome(arguments[RETURN_HOME_INDEX]);
    }

    /* Only the primitive-result ABI marker is normalized. Missing home
     * information is never a certificate for a completed invocation. */
    private static ProtosReturnHome normalizedReturnHome(Object home) {
        return home == ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime()
                ? ProtosReturnHome.unobservable()
                : (ProtosReturnHome) Objects.requireNonNull(home, "invocation returnHome");
    }

    /**
     * I091: whether the caller of this invocation accepts a primitive numeric
     * result. Only a fused direct source call or send writes the private
     * marker into the home slot; argument 0 publication keeps it. The length
     * test admits the frame arguments of non-Closure roots, whose entry
     * contracts are not invocation header.
     */
    static boolean acceptsPrimitiveResult(Object[] arguments) {
        return arguments.length > RETURN_HOME_INDEX
                && arguments[RETURN_HOME_INDEX]
                        == ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime();
    }

    static boolean compactOwnsReturnHome(Object[] arguments) {
        requireCompactCall(arguments);
        return ((ProtosClosureValue) arguments[CLOSURE_INDEX])
                .ownsInvocationReturnHomeForRuntime(!isFunctionCall(arguments));
    }

    /**
     * The exact caller of this invocation. Slot 3 holds null or an exact
     * Activation; only the latter answers directly. Cold recovery for a null
     * payload requires an active guest stack and registers the callee's
     * exact-activation demand. No linked argument arrays are followed.
     */
    static ProtosActivation compactCaller(Object[] arguments) {
        return resolveCallerSlot(arguments);
    }

    /**
     * Reads the invocation's Task without materialization. A published
     * activation answers directly; otherwise the dedicated Task position is
     * the invocation's Task, or {@code null} for a Task-free invocation. No
     * caller and no ancestral frame arrays are consulted.
     */
    static ProtosTask compactTask(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).taskForRuntime();
        }
        requireCompactCall(arguments);
        return explicitTask(arguments);
    }

    /**
     * Compiled-path form of {@link #compactTask}: a published activation
     * answers its exact Task; an unpublished admitted header answers its
     * typed Task position. Any other header leaves compiled code for the
     * general accessor.
     */
    static ProtosTask admittedCompactTask(Object[] arguments) {
        return admittedCompactTask(arguments, null, null, null);
    }

    static ProtosTask admittedCompactTask(
            Object[] arguments,
            Node inliningTarget,
            InlinedConditionProfile publishedActivationPresence,
            InlinedConditionProfile closureHeaderPresence) {
        boolean published = hasPublishedActivation(arguments);
        if (publishedActivationPresence != null
                ? publishedActivationPresence.profile(inliningTarget, published)
                : published) {
            return publishedActivation(arguments).taskForRuntime();
        }
        if (arguments.length >= HEADER_LENGTH) {
            Object first = arguments[CLOSURE_INDEX];
            boolean sourceClosure = first instanceof ProtosClosureValue;
            if (closureHeaderPresence != null
                    ? closureHeaderPresence.profile(inliningTarget, sourceClosure)
                    : sourceClosure) {
                return explicitTask(arguments);
            }
        }
        CompilerDirectives.transferToInterpreter();
        return compactTask(arguments);
    }


    /**
     * The invocation's dynamic-control state, or null, read without
     * materialization: a published activation answers directly; otherwise
     * the transported Task and Task-free authorities, with the precedence of
     * the materialized activation. No caller is consulted.
     */
    @TruffleBoundary
    static ProtosDynamicControlState dynamicControlStateOrNull(Object[] arguments) {
        if (hasPublishedActivation(arguments)) {
            return publishedActivation(arguments).dynamicControlStateIfPresent().orElse(null);
        }
        requireCompactCall(arguments);
        return ProtosActivation.dynamicControlStateIfPresentForRuntime(
                        explicitTask(arguments),
                        (ProtosIoOperation) arguments[DEFERRED_OPERATION_INDEX],
                        (ProtosIoReleaseExecution) arguments[DEFERRED_RELEASE_INDEX],
                        (ProtosDynamicControlState) arguments[DIRECT_DYNAMIC_CONTROL_INDEX])
                .orElse(null);
    }

    /**
     * Signals the fresh standard Error of the running invocation from its own
     * effective Prelude and dynamic-control state. Neither this invocation
     * nor its caller is materialized or published.
     */
    @TruffleBoundary
    static ProtosSignalException signalNewError(Object[] arguments) {
        return ProtosCoreErrors.signalNewError(
                preludeOrNull(arguments), dynamicControlStateOrNull(arguments));
    }

    /** The independently transported Task, or {@code null}. */
    private static ProtosTask explicitTask(Object[] arguments) {
        return (ProtosTask) arguments[TASK_INDEX];
    }

    private static boolean isCompactCall(Object[] arguments) {
        return isCompactImmediateMethodCall(arguments)
                || isDirectClosureCall(arguments);
    }

    private static boolean isCompactImmediateMethodCall(Object[] arguments) {
        return hasCompactHeader(arguments)
                && arguments[RECEIVER_INDEX] != null
                && arguments[RECEIVER_INDEX] != DIRECT_CLOSURE_CALL
                && arguments[METHOD_HOME_INDEX] instanceof ProtosObjectValue;
    }

    private static boolean isDirectClosureCall(Object[] arguments) {
        return hasCompactHeader(arguments)
                && arguments[RECEIVER_INDEX] == DIRECT_CLOSURE_CALL
                && arguments[METHOD_HOME_INDEX] == null;
    }

    /**
     * Full validation of an unpublished invocation header (slow and carrier
     * paths only). The caller slot must be null or an exact Activation, and
     * each authority position null or of its own type. Structural validation
     * does not attempt cold stack recovery.
     */
    private static boolean hasCompactHeader(Object[] arguments) {
        return arguments != null
                && arguments.length >= HEADER_LENGTH
                && arguments[CLOSURE_INDEX] instanceof ProtosClosureValue
                && (arguments[CALLER_INDEX] == null
                        || arguments[CALLER_INDEX] instanceof ProtosActivation)
                && (arguments[RETURN_HOME_INDEX] == null
                        || arguments[RETURN_HOME_INDEX] instanceof ProtosReturnHome)
                && (arguments[TASK_INDEX] == null
                        || arguments[TASK_INDEX] instanceof ProtosTask)
                && (arguments[PRELUDE_INDEX] == null
                        || arguments[PRELUDE_INDEX] instanceof ProtosPrelude)
                && (arguments[MODULE_KEY_INDEX] == null
                        || arguments[MODULE_KEY_INDEX] instanceof ProtosModuleKey)
                && (arguments[ACTOR_MODULE_STATE_INDEX] == null
                        || arguments[ACTOR_MODULE_STATE_INDEX] instanceof ProtosActorModuleState)
                && (arguments[EXECUTION_DOMAIN_INDEX] == null
                        || arguments[EXECUTION_DOMAIN_INDEX]
                                instanceof ProtosActorExecutionDomain)
                && (arguments[DIRECT_DYNAMIC_CONTROL_INDEX] == null
                        || arguments[DIRECT_DYNAMIC_CONTROL_INDEX]
                                instanceof ProtosDynamicControlState)
                && (arguments[DEFERRED_OPERATION_INDEX] == null
                        || arguments[DEFERRED_OPERATION_INDEX] instanceof ProtosIoOperation)
                && (arguments[DEFERRED_RELEASE_INDEX] == null
                        || arguments[DEFERRED_RELEASE_INDEX] instanceof ProtosIoReleaseExecution);
    }




    private static void requireCompactCall(Object[] arguments) {
        if (!isCompactCall(arguments)) {
            throw new IllegalStateException(
                    "Invalid compact ordinary source-call frame arguments");
        }
    }
}
