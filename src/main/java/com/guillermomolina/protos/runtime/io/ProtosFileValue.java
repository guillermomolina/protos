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

package com.guillermomolina.protos.runtime.io;

import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import java.util.Objects;

/**
 * Runtime representation marker for one live standard File authority capability.
 *
 * <p>The marker adds no Protos-visible selector or constructor. Language-visible behavior remains
 * ordinary Closure-valued slots installed by the standard File protocol. Its purpose is to make
 * live resource authority explicit to isolation/transfer machinery before ordinary object-graph
 * traversal could accidentally copy the wrapper.
 */
public final class ProtosFileValue extends ProtosObjectValue {
    /*
     * The exact operation flow installed when this File was constructed. It is host-only custody
     * for the private Standard Library bridge, never a Protos-visible slot.
     */
    private ProtosFileFlow flow;

    public ProtosFileValue() {
        super(ProtosObjectValue.rootObject());
    }

    /**
     * Runtime-only, one-time binding of this File's operation flow during File construction. A
     * second binding is rejected: an existing File's flow is never replaced.
     */
    public synchronized void bindFlowForRuntime(ProtosFileFlow fileFlow) {
        Objects.requireNonNull(fileFlow, "fileFlow");
        if (flow != null) {
            throw new IllegalStateException("File flow is already bound");
        }
        flow = fileFlow;
    }

    /** Runtime-only read of the bound flow; {@code null} when none was installed. */
    public synchronized ProtosFileFlow flowForRuntime() {
        return flow;
    }
}
