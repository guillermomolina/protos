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

import com.guillermomolina.protos.runtime.ProtosIoOperation;
import java.util.Objects;

/**
 * The lower wait one step of a runtime I/O driver returned, kept for the driver's next step.
 *
 * <p>A driver step that finds its lower Future pending returns the wait instead of suspending; the
 * operation's execution releases it once the Future is terminal and enters the driver's root
 * again, whose first action resumes the kept wait. Confined to the operation's domain owner.
 */
final class ProtosIoStepWait {
    /**
     * The step state of one driver call, carried as the root's entry state. The kept wait is read
     * through a final method, so the step operations shared by every driver call it directly.
     */
    abstract static class State {
        private final ProtosIoStepWait stepWait;

        State(ProtosIoOperation operation) {
            this.stepWait = new ProtosIoStepWait(operation);
        }

        final ProtosIoStepWait stepWait() {
            return stepWait;
        }
    }

    private final ProtosIoOperation operation;
    private ProtosIoOperationSuspension retained;

    ProtosIoStepWait(ProtosIoOperation operation) {
        this.operation = Objects.requireNonNull(operation, "operation");
    }

    /** Whether the previous step returned a wait this step must resume first. */
    boolean isRetained() {
        return retained != null;
    }

    /** Resumes the kept wait, whose wait relationship the execution already released. */
    Object resume() {
        ProtosIoOperationSuspension wait = retained;
        if (wait == null) {
            throw new IllegalStateException("driver step has no kept lower wait to resume");
        }
        retained = null;
        return wait.resume();
    }

    /** Keeps a pending lower wait for the next step and answers it as this step's result. */
    Object retain(Object wait) {
        if (!(wait instanceof ProtosIoOperationSuspension suspension)
                || suspension.operation() != operation) {
            throw new IllegalStateException("driver step returned an invalid lower wait");
        }
        if (retained != null) {
            throw new IllegalStateException("driver step already keeps a lower wait");
        }
        retained = suspension;
        return suspension;
    }
}
