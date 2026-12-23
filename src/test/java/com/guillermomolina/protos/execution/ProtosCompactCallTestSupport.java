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

package com.guillermomolina.protos.execution;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.oracle.truffle.api.RootCallTarget;
import java.util.Objects;

/**
 * Unpublished invocation headers with an exact caller, for tests that enter a
 * call target or read a header directly. They are written by the operations
 * the call dispatchers use, so a test never depends on a second header layout.
 */
final class ProtosCompactCallTestSupport {
    private static final int RETURN_HOME_INDEX = 4;

    private ProtosCompactCallTestSupport() {}

    /** A method call that selects its own return home. */
    static Object[] compactImmediateMethodCall(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            Object[] supplied) {
        Objects.requireNonNull(closure, "closure");
        return compactImmediateMethodCall(
                closure, receiver, methodHome, caller,
                invocationHome(closure, true), supplied);
    }

    static Object[] compactImmediateMethodCall(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object[] supplied) {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(methodHome, "methodHome");
        Objects.requireNonNull(caller, "caller");
        ProtosFrameArguments.bindOwnedReturnHome(
                closure, returnHome, caller.taskForRuntime(), true);
        return header(closure, receiver, methodHome, caller, returnHome, supplied);
    }

    static Object[] compactImmediateMethodCallOne(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object supplied) {
        return compactImmediateMethodCall(
                closure, receiver, methodHome, caller, returnHome, new Object[] {supplied});
    }

    /**
     * A function call that selects its own return home. {@code task} is the
     * exact owning Task of a Task-owned entry, or {@code null}.
     */
    static Object[] compactDirectClosureCall(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosTask task,
            Object[] supplied) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        ProtosReturnHome returnHome = invocationHome(closure, false);
        ProtosFrameArguments.bindOwnedReturnHome(
                closure, returnHome, task != null ? task : caller.taskForRuntime(), false);
        return functionHeader(closure, task, caller, returnHome, supplied);
    }

    static Object[] compactDirectClosureCallOne(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosTask task,
            Object supplied) {
        return compactDirectClosureCall(closure, caller, task, new Object[] {supplied});
    }

    /** A function call with an already selected return home. */
    static Object[] compactDirectClosureCallOnePrepared(
            ProtosClosureValue closure,
            ProtosActivation caller,
            ProtosReturnHome returnHome,
            Object supplied) {
        ProtosFrameArguments.bindOwnedReturnHome(
                closure, returnHome, caller.taskForRuntime(), false);
        return functionHeader(closure, null, caller, returnHome, supplied);
    }

    static Object[] compactDirectClosureCallZeroNoHome(
            ProtosClosureValue closure, ProtosActivation caller) {
        Objects.requireNonNull(closure, "closure");
        Objects.requireNonNull(caller, "caller");
        return functionHeader(closure, null, caller, ProtosReturnHome.unobservable());
    }

    static Object[] compactDirectClosureCallOneNoHome(
            ProtosClosureValue closure, ProtosActivation caller, Object supplied) {
        Objects.requireNonNull(caller, "caller");
        return compactDirectClosureCallOneNoHome(closure, (Object) caller, supplied);
    }

    /** Accepts the two legal caller payloads: null or an exact Activation. */
    static Object[] compactDirectClosureCallOneNoHome(
            ProtosClosureValue closure, Object callerReference, Object supplied) {
        Objects.requireNonNull(closure, "closure");
        if (callerReference != null && !(callerReference instanceof ProtosActivation)) {
            throw new IllegalArgumentException("Invalid direct Closure-call caller payload");
        }
        return functionHeader(
                closure, null, callerReference,
                ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(), supplied);
    }

    /** Whether the return-home position holds the primitive-result marker. */
    static boolean acceptsPrimitiveResult(Object[] arguments) {
        return arguments[RETURN_HOME_INDEX]
                == ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime();
    }

    /** Whether the unpublished invocation owns the return home in its header. */
    static boolean compactOwnsReturnHome(Object[] arguments) {
        return ProtosFrameArguments.compactClosure(arguments)
                .ownsInvocationReturnHomeForRuntime(
                        !ProtosFrameArguments.isFunctionCall(arguments));
    }

    private static Object[] functionHeader(
            ProtosClosureValue closure,
            ProtosTask task,
            Object callerReference,
            ProtosReturnHome returnHome,
            Object... supplied) {
        Object[] arguments = header(
                closure, ProtosFrameArguments.functionCallMarker(), task,
                callerReference, returnHome, supplied);
        if (task != null) {
            // An explicit Task is also the dynamic-control owner.
            ProtosFrameArguments.inheritInvocationTask(arguments, task);
        }
        return arguments;
    }

    private static Object[] header(
            ProtosClosureValue closure,
            Object receiverSlot,
            Object methodHomeSlot,
            Object callerReference,
            ProtosReturnHome returnHome,
            Object[] supplied) {
        Object[] arguments = ProtosFrameArguments.dispatchedCallN(
                null, receiverSlot, methodHomeSlot, null, null, supplied);
        ProtosFrameArguments.completeDispatchedHeader(
                arguments, closure, callerReference, returnHome);
        ProtosFrameArguments.prepareExecutionAuthorities(
                arguments, closure, null, callerReference);
        return arguments;
    }

    /** The return home the invocation of {@code closure} would select. */
    private static ProtosReturnHome invocationHome(
            ProtosClosureValue closure, boolean methodInvocation) {
        if ((!methodInvocation && closure.capturedReturnHomeOrNullForRuntime() != null)
                || closure.hasNativeBody()) {
            return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                    false, methodInvocation);
        }
        RootCallTarget target = ProtosClosureCallPreparation.functionCallTarget(
                closure, ProtosLanguageContext.currentIfEnteredForRuntime());
        ProtosBytecodeRootNode root = ProtosFunctionCallDispatchers.calleeRootOrNull(target);
        return closure.invocationReturnHomeUnderTemplateProofForRuntime(
                root != null && root.returnHomeProvenUnobservable(), methodInvocation);
    }
}
