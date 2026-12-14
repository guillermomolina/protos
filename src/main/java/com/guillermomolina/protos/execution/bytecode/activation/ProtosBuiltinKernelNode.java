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

import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.Node;

/**
 * The execution contract of a concrete builtin kernel: one specialized node per builtin
 * declaration, created through the declaration's NodeFactory and adopted once by the builtin root.
 * It receives the invocation's own native body, which carries the installation state, and the
 * invocation's frame. A kernel obtains an activation only when its operation
 * requires one. The kernel itself retains no guest state.
 */
abstract class ProtosBuiltinKernelNode extends Node {
    abstract Object execute(VirtualFrame frame, ProtosNativeClosureBody body);

    static int argumentCount(Object[] arguments) {
        return ProtosFrameArguments.hasPublishedActivation(arguments)
                ? ProtosFrameArguments.publishedActivation(arguments)
                        .suppliedArgumentCountForRuntime()
                : ProtosFrameArguments.compactSuppliedArgumentCount(arguments);
    }

    static Object argument(Object[] arguments, int index) {
        return ProtosFrameArguments.hasPublishedActivation(arguments)
                ? ProtosFrameArguments.publishedActivation(arguments)
                        .suppliedArgumentForRuntime(index)
                : ProtosNumericValueSupport.guestValue(
                        ProtosFrameArguments.compactSuppliedArgumentWithinCount(
                                arguments, index));
    }

    static Object[] argumentArray(Object[] arguments) {
        if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
            return ProtosFrameArguments.publishedActivation(arguments)
                    .suppliedArgumentArrayForRuntime();
        }
        int count = ProtosFrameArguments.compactSuppliedArgumentCount(arguments);
        Object[] supplied = new Object[count];
        for (int index = 0; index < count; index++) {
            supplied[index] = ProtosNumericValueSupport.guestValue(
                    ProtosFrameArguments.compactSuppliedArgumentWithinCount(
                            arguments, index));
        }
        return supplied;
    }

    static ProtosSignalException error(ProtosPrelude prelude) {
        return error(prelude, ProtosCoreErrors.StandardError.ERROR);
    }

    @InliningCutoff
    static ProtosSignalException error(
            ProtosPrelude prelude, ProtosCoreErrors.StandardError kind) {
        if (prelude == null) {
            throw new IllegalStateException(
                    "standard Error taxonomy is unavailable before Core prelude bootstrap");
        }
        return new ProtosSignalException(
                ProtosCoreErrors.newOccurrence(prelude, kind));
    }
}
