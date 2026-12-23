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
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.frame.FrameInstance;
import com.oracle.truffle.api.frame.FrameInstanceVisitor;
import com.oracle.truffle.api.nodes.RootNode;

/**
 * Cold recovery of an invocation's exact caller.
 *
 * The ordinary dispatcher leaves the caller slot empty until the
 * effective callee requests it. On first demand, a Truffle stack walk
 * recovers the active caller and registers the callee's caller need.
 * Subsequent calls use the existing demand-driven B5 transport.
 *
 * FrameInstance observations and the temporary Frame remain confined to
 * this cold recovery operation while the caller is on the active stack.
 * Only the returned exact ProtosActivation may be retained by the invocation;
 * no frame or wrapper escapes into a B5 caller slot. Escaping captures resolve
 * their owner before returning; this fallback cannot recover a completed frame.
 * The ordinary direct-call
 * path gains no persistent frame, wrapper, or allocation.
 *
 * <p>A semantic invocation never leaves the stack while it is suspended: its
 * Task thread keeps every frame, so the active stack identifies its caller.
 * The one root that yields, the lifecycle release driver, passes its exact
 * activation to every call it makes and never needs this walk. There is no
 * synthetic-frame, module, registry or thread-local fallback.
 */
final class ProtosReadCallerFrameNode {

    private record LocatedCaller(
            Frame frame,
            RootNode calleeRoot) {}

    private ProtosReadCallerFrameNode() {}

    @TruffleBoundary
    static ProtosActivation resolve(Object[] calleeArguments) {
        LocatedCaller located = Truffle.getRuntime().iterateFrames(
                new FrameInstanceVisitor<LocatedCaller>() {
                    private boolean foundCallee;
                    private RootNode calleeRoot;

                    @Override
                    public LocatedCaller visitFrame(
                            FrameInstance instance) {
                        /*
                         * The fallback runtime's READ_ONLY frame wraps getArguments()
                         * with a clone. Caller recovery requires identity with the
                         * original callee B5 array, not a read-only copy.
                         * This cold @TruffleBoundary walk does not mutate frame locals.
                         */
                        Frame frame = instance.getFrame(
                                FrameInstance.FrameAccess.READ_WRITE);
                        RootNode root = ((RootCallTarget)
                                instance.getCallTarget()).getRootNode();

                        if (!foundCallee) {
                            if (frame.getArguments() == calleeArguments) {
                                foundCallee = true;
                                calleeRoot = root;
                            }
                            return null;
                        }

                        boolean sourceRoot =
                                root instanceof ProtosBytecodeRootNode semantic
                                        && semantic.isSemanticActivationRoot();
                        boolean builtinRoot =
                                root instanceof ProtosBuiltinCallRootNode;

                        if ((sourceRoot || builtinRoot)
                                && ProtosFrameArguments.hasActivation(frame)) {
                            return new LocatedCaller(frame, calleeRoot);
                        }

                        return null;
                    }
                });

        if (located == null) {
            throw new IllegalStateException(
                    "I115: caller frame unavailable for stack recovery");
        }

        ProtosActivation caller =
                ProtosFrameArguments.activation(located.frame());

        /*
         * Register the missing caller dependency and invalidate
         * incoming direct-call assumptions for subsequent calls.
         */
        if (located.calleeRoot() instanceof ProtosBytecodeRootNode source) {
            source.requestCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
        } else if (located.calleeRoot() instanceof ProtosBuiltinCallRootNode builtin) {
            builtin.requestCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
        }

        return caller;
    }
}
