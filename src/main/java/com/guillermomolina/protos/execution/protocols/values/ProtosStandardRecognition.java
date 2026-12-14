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
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import java.util.List;
import java.util.function.Predicate;

/**
 * The standard exact-owner recognition operation.
 * Installation authority belongs to the invoked body, while the
 * adopted executable consumes only the receiver and supplied value.
 */
final class ProtosStandardRecognition {

    private ProtosStandardRecognition() {}

    static ProtosNativeClosureBody body(
            ProtosObjectValue owner, Predicate<Object> member) {
        return new Body(owner, member);
    }

    private static final class Body implements ProtosNativeClosureBody {
        private final ProtosObjectValue owner;
        private final Predicate<Object> member;

        private Body(
                ProtosObjectValue owner,
                Predicate<Object> member) {
            this.owner = owner;
            this.member = member;
        }

        private boolean recognize(
                Object receiver,
                ProtosPrelude prelude,
                int suppliedCount,
                Object value) {
            if (receiver != owner || suppliedCount != 1) {
                throw ProtosBuiltinKernelNode.error(prelude);
            }

            return member.test(value);
        }

        @Override
        public Object execute(
                ProtosActivation activation, List<?> supplied) {
            int count = supplied.size();

            return recognize(
                    activation.receiver(),
                    activation.preludeOrNullForRuntime(),
                    count,
                    count == 1 ? supplied.get(0) : null);
        }
    }

    @GenerateNodeFactory
    abstract static class RecognizesNode extends ProtosBuiltinKernelNode {

        @Specialization
        static boolean doRecognizes(
                VirtualFrame frame,
                ProtosNativeClosureBody body) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);

            return ((Body) body).recognize(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 1 ? argument(arguments, 0) : null);
        }
    }
}
