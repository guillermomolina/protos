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
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.math.BigInteger;
import java.util.List;

/**
 * Private Core bridge for the source-backed Timing protocol.
 *
 * <p>Portable arity and semantic Integer admission live in Timing.protos. This bridge only
 * authenticates the grant, its owning Actor and Process and, for an observation, the genuine
 * source Future of the current Actor domain, before any temporal observation; it then performs
 * the host observation or admission. Validation stays defensive even after the source-level
 * admission succeeded. Asynchronous failures use the existing failed-Future construction.
 */
public final class ProtosTimingHostFacility {
    public static final String BOOTSTRAP_SLOT = "_coreTimingBridge";

    private ProtosTimingHostFacility() {}

    public static ProtosObjectValue createBridge() {
        ProtosObjectValue bridge = new ProtosObjectValue(ProtosObjectValue.rootObject());
        operation(bridge, "failed", ProtosBuiltinDeclaration.TIMING_HOST_FACILITY_FAILED, 1, ProtosHttpAsyncFacility::failed);
        operation(bridge, "sample", ProtosBuiltinDeclaration.TIMING_HOST_FACILITY_SAMPLE, 1, ProtosTimingHostFacility::sample);
        operation(bridge, "at", ProtosBuiltinDeclaration.TIMING_HOST_FACILITY_AT, 2, ProtosTimingHostFacility::at);
        operation(bridge, "observe", ProtosBuiltinDeclaration.TIMING_HOST_FACILITY_OBSERVE, 3, ProtosTimingHostFacility::observe);
        return bridge.freeze();
    }

    private static void operation(
            ProtosObjectValue receiver, String name, ProtosBuiltinDeclaration declaration, int arity, ProtosNativeClosureBody body) {
        receiver.createLocalSlot(
                name,
                ProtosClosureValue.nativeClosure(declaration, (activation, supplied) -> {
                    if (activation.receiver() != receiver || supplied.size() != arity) {
                        throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
                    }
                    return body.execute(activation, supplied);
                }));
    }

    @TruffleBoundary
    private static Object sample(ProtosActivation activation, List<?> supplied) {
        ProtosTimingCapabilityValue timing = grantedOrNull(activation, supplied.get(0));
        if (timing == null) {
            throw signal(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        BigInteger coordinate;
        try {
            coordinate = timing.sampleForRuntime();
        } catch (ProtosTimingCapabilityValue.Refusal refused) {
            throw signal(activation, refused.category());
        }
        return ProtosNumericValueSupport.integerFromHost(
                coordinate, activation.prelude().orElseThrow());
    }

    @TruffleBoundary
    private static Object at(ProtosActivation activation, List<?> supplied) {
        ProtosTimingCapabilityValue timing = grantedOrNull(activation, supplied.get(0));
        BigInteger deadline = deadlineOrNull(supplied.get(1));
        if (timing == null || deadline == null) {
            return failed(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        try {
            return timing.atForRuntime(activation, deadline);
        } catch (ProtosTimingCapabilityValue.Refusal refused) {
            return failed(activation, refused.category());
        }
    }

    @TruffleBoundary
    private static Object observe(ProtosActivation activation, List<?> supplied) {
        ProtosTimingCapabilityValue timing = grantedOrNull(activation, supplied.get(0));
        BigInteger deadline = deadlineOrNull(supplied.get(2));
        if (timing == null
                || deadline == null
                || !(supplied.get(1) instanceof ProtosFutureValue source)
                || source.domain() != activation.executionDomain()) {
            return failed(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        try {
            return timing.observeForRuntime(activation, source, deadline);
        } catch (ProtosTimingCapabilityValue.Refusal refused) {
            return failed(activation, refused.category());
        }
    }

    /** A genuine representation of the canonical protocol, owned by the current Actor domain. */
    private static ProtosTimingCapabilityValue grantedOrNull(
            ProtosActivation activation, Object receiver) {
        ProtosPrelude prelude = activation.prelude().orElseThrow();
        if (!(receiver instanceof ProtosTimingCapabilityValue timing)
                || !prelude.retainsTimingPrototypeForRuntime()
                || timing.parent().orElse(null) != prelude.timingPrototypeForRuntime()
                || !timing.ownedByForRuntime(activation)) {
            return null;
        }
        return timing;
    }

    /** The exact nonnegative semantic Integer, never truncated or coerced. */
    private static BigInteger deadlineOrNull(Object candidate) {
        if (!ProtosNumericValueSupport.isCurrentInteger(candidate)
                || ProtosNumericValueSupport.compareIntegers(candidate, 0L) < 0) {
            return null;
        }
        Object exact = ProtosNumericValueSupport.hostInteger(candidate);
        return exact instanceof BigInteger large ? large : BigInteger.valueOf((Long) exact);
    }

    private static ProtosFutureValue failed(
            ProtosActivation activation, ProtosCoreErrors.StandardError category) {
        return (ProtosFutureValue) ProtosHttpAsyncFacility.failed(
                activation, List.of(ProtosCoreErrors.newOccurrence(activation, category)));
    }

    private static ProtosSignalException signal(
            ProtosActivation activation, ProtosCoreErrors.StandardError category) {
        return new ProtosSignalException(ProtosCoreErrors.newOccurrence(activation, category));
    }
}
