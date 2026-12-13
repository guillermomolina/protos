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
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.io.ProtosEntropyFlow;
import java.util.List;
import java.util.Optional;

/**
 * Private Core bridge for the source-backed D243-C Entropy protocol.
 *
 * <p>Portable arity and semantic Integer recognition live in Entropy.protos.
 * This bridge authenticates the grant and performs only host-specific work.
 */
public final class ProtosEntropyHostFacility {
    public static final String BOOTSTRAP_SLOT = "_coreEntropyBridge";

    private ProtosEntropyHostFacility() {}

    public static ProtosObjectValue createBridge() {
        ProtosObjectValue bridge =
                new ProtosObjectValue(ProtosObjectValue.rootObject());

        operation(bridge, "failed", ProtosBuiltinDeclaration.ENTROPY_HOST_FACILITY_FAILED, 1, ProtosHttpAsyncFacility::failed);
        operation(bridge, "generate", ProtosBuiltinDeclaration.ENTROPY_HOST_FACILITY_GENERATE, 2, ProtosEntropyHostFacility::generate);
        operation(bridge, "close", ProtosBuiltinDeclaration.ENTROPY_HOST_FACILITY_CLOSE, 1, ProtosEntropyHostFacility::close);

        return bridge.freeze();
    }

    private static void operation(
            ProtosObjectValue receiver,
            String name, ProtosBuiltinDeclaration declaration,
            int arity,
            ProtosNativeClosureBody body) {
        receiver.createLocalSlot(
                name,
                ProtosClosureValue.nativeClosure(declaration, (activation, supplied) -> {
                    if (activation.receiver() != receiver
                            || supplied.size() != arity) {
                        throw new ProtosSignalException(
                                ProtosCoreErrors.newError(activation));
                    }
                    return body.execute(activation, supplied);
                }));
    }

    private static Object generate(
            ProtosActivation activation, List<?> supplied) {
        ProtosEntropyCapabilityValue entropy =
                grantedOrNull(activation, supplied.get(0));

        if (entropy == null
                || !(supplied.get(1) instanceof Long count)) {
            return invalidArgument(activation);
        }

        long requested = count.longValue();
        if (requested < 0
                || requested > com.guillermomolina.protos.runtime.io
                        .ProtosEntropyBackend.MAX_BYTES) {
            return invalidArgument(activation);
        }

        return ProtosEntropyFlow.generate(
                entropy, activation, (int) requested);
    }

    private static Object close(
            ProtosActivation activation, List<?> supplied) {
        ProtosEntropyCapabilityValue entropy =
                grantedOrNull(activation, supplied.get(0));

        if (entropy == null) {
            return invalidArgument(activation);
        }

        return entropy.lifecycleForRuntime(activation).close(activation);
    }

    /**
     * Host-only semantic authenticity of an Entropy grant for private Standard Library bridges:
     * the actual represented capability, owned by the exact current Process and reached from
     * its original RootActor. Retirement is operational availability, not authenticity: a
     * genuine retired grant is still recognized and fails its own operations normally.
     */
    static boolean isAuthenticForRuntime(ProtosActivation activation, Object value) {
        ProtosEntropyCapabilityValue entropy = grantedOrNull(activation, value);
        return entropy != null && ownedByCurrentRootActor(activation, entropy);
    }

    /** Whether {@code entropy} belongs to the current Process and its original RootActor. */
    static boolean ownedByCurrentRootActor(
            ProtosActivation activation, ProtosEntropyCapabilityValue entropy) {
        Optional<ProtosActor> actor = activation.executionDomain().currentActorForRuntime();
        if (actor.isEmpty()) {
            return false;
        }
        Optional<ProtosProcessRuntime> process = actor.orElseThrow().processForRuntime();
        if (process.isEmpty()) {
            return false;
        }
        ProtosProcessRuntime owner = process.orElseThrow();
        return actor.orElseThrow() == owner.rootActorForRuntime()
                && entropy.ownerForRuntime().orElse(null) == owner;
    }

    private static ProtosEntropyCapabilityValue grantedOrNull(
            ProtosActivation activation, Object receiver) {
        ProtosPrelude prelude = activation.prelude().orElseThrow();

        if (!(receiver instanceof ProtosEntropyCapabilityValue entropy)) {
            return null;
        }

        if (entropy.representedDelegationParent(prelude)
                != prelude.entropyPrototypeForRuntime()) {
            return null;
        }

        return entropy;
    }

    private static ProtosFutureValue invalidArgument(
            ProtosActivation activation) {
        ProtosFutureValue future = new ProtosFutureValue(
                activation.prelude().orElseThrow().futurePrototype(),
                activation.executionDomain());

        future.fail(ProtosCoreErrors.newOccurrence(
                activation,
                ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT));

        return future;
    }
}
