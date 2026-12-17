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
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.nodes.ControlFlowException;
import java.util.Objects;

/**
 * I115 test support: entries into a source Closure's CallTarget with exactly
 * the invocation header {@link ProtosFunctionCallDispatchers} writes
 * (Closure, function marker or receiver/methodHome, the exact caller
 * Activation when one is given, the ReturnHome the dispatcher selects, the
 * transported Task and the execution authorities inherited from the given
 * caller Activation or caller header), so tests can inspect the header
 * before and after the callee runs. Rich entries use the published-activation
 * header.
 */
public final class ProtosDispatchTestSupport {
    private ProtosDispatchTestSupport() {}

    /** A CallTarget and the exact frame arguments it is entered with. */
    public record DirectEntry(RootCallTarget target, Object[] targetArguments) {
        public DirectEntry {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(targetArguments, "targetArguments");
        }
    }

    /** The effective CallTarget of {@code closure} in the entered Context. */
    public static RootCallTarget target(ProtosClosureValue closure) {
        return ProtosClosureCallPreparation.functionCallTarget(
                closure, ProtosLanguageContext.currentIfEnteredForRuntime());
    }

    /**
     * A function call of {@code closure} by {@code caller}: an exact caller
     * Activation, transported in the caller slot, or the caller's own header,
     * whose authorities are inherited without transporting a caller.
     */
    public static DirectEntry direct(ProtosClosureValue closure, Object caller, Object... supplied) {
        RootCallTarget target = target(closure);
        Object[] arguments = ProtosFrameArguments.functionCallArguments(supplied);
        complete(arguments, closure, target, caller, caller instanceof ProtosActivation ? caller : null);
        return new DirectEntry(target, arguments);
    }

    /**
     * A function call of {@code closure} whose execution authorities and Task
     * are those {@code authority} transmits, while the caller slot stays
     * empty: an untransported caller, as the dispatcher leaves it for a
     * callee without a registered caller need.
     */
    public static DirectEntry directWithoutCaller(
            ProtosClosureValue closure, ProtosActivation authority, Object... supplied) {
        RootCallTarget target = target(closure);
        Object[] arguments = ProtosFrameArguments.functionCallArguments(supplied);
        complete(arguments, closure, target, authority, null);
        return new DirectEntry(target, arguments);
    }

    /** A selected method call, with receiver and methodHome in the header. */
    public static DirectEntry method(
            ProtosClosureValue closure,
            Object receiver,
            ProtosObjectValue methodHome,
            Object caller,
            Object... supplied) {
        RootCallTarget target = target(closure);
        Object[] arguments = ProtosFrameArguments.methodCallArguments(receiver, methodHome, supplied);
        complete(arguments, closure, target, caller, caller instanceof ProtosActivation ? caller : null);
        return new DirectEntry(target, arguments);
    }

    /** An entry whose activation is already materialized and published. */
    public static DirectEntry rich(RootCallTarget target, ProtosActivation activation) {
        return new DirectEntry(target, ProtosFrameArguments.publishedInvocation(activation, target));
    }

    /** Enters the CallTarget; the result is projected to the guest domain. */
    public static Object enter(DirectEntry entry) {
        return ProtosNumericValueSupport.guestValue(
                enterRaw(entry));
    }

    /** As {@link #enter}, without projecting the raw callee result. */
    public static Object enterRaw(DirectEntry entry) {
        ProtosReturnHome owned =
                ProtosFrameArguments.ownedReturnHomeOrNull(entry.targetArguments());
        if (owned == null) {
            return entry.target().call(entry.targetArguments());
        }
        try {
            return entry.target().call(entry.targetArguments());
        } catch (ControlFlowException transfer) {
            return ProtosFunctionCallDispatchers.completeOwnedTransfer(owned, transfer);
        }
    }

    /*
     * The dispatcher's preparation (ProtosFunctionCallDispatchers): caller
     * slot, ReturnHome selection, execution authorities and Task, all before
     * the callee is entered.
     */
    private static void complete(
            Object[] arguments,
            ProtosClosureValue closure,
            RootCallTarget target,
            Object source,
            Object transportedCaller) {
        ProtosBytecodeRootNode root = ProtosFunctionCallDispatchers.calleeRootOrNull(target);
        ProtosReturnHome home = closure.invocationReturnHomeUnderTemplateProofForRuntime(
                root != null && root.returnHomeProvenUnobservable());
        var task = source instanceof ProtosActivation activation
                ? activation.taskForRuntime()
                : source instanceof Object[] callerArguments
                        ? ProtosFrameArguments.admittedCompactTask(callerArguments) : null;
        ProtosFrameArguments.completeDispatchedHeader(arguments, closure, transportedCaller, home);
        // An Object[] source is only the caller's arguments; an Activation is the explicit caller.
        ProtosFrameArguments.prepareExecutionAuthorities(
                arguments,
                closure,
                source instanceof Object[] callerArguments ? callerArguments : null,
                source instanceof ProtosActivation ? source : null);
        ProtosFrameArguments.inheritInvocationTask(arguments, task);
        ProtosFrameArguments.bindOwnedReturnHome(closure, home, task);
    }
}
