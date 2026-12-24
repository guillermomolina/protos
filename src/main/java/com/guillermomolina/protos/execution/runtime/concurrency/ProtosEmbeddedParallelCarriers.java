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

import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.process.ProtosProcessExecutionHost;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The isolated parallel jobs of one embedded Process, on carriers of its owning Context.
 *
 * <p>Closing requests the ordinary cooperative cancellation of every running job and joins the
 * carriers. A job that reaches no cancellation boundary delays the close until it ends, exactly
 * like an Actor turn.
 */
final class ProtosEmbeddedParallelCarriers implements ProtosProcessExecutionHost.ParallelCarriers {
    private final ProtosEmbeddedCarrierPool pool;
    /* Guarded by this. */
    private final Set<ProtosTask> running = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean closed;

    ProtosEmbeddedParallelCarriers(ProtosEmbeddedCarrierPool pool) {
        this.pool = Objects.requireNonNull(pool, "pool");
    }

    @Override
    public void execute(Runnable job) {
        pool.execute(job);
    }

    @Override
    public Runnable pollQueued() {
        return pool.pollQueued();
    }

    @Override
    public void begin(ProtosTask root) {
        boolean cancel;
        synchronized (this) {
            running.add(root);
            cancel = closed;
        }
        if (cancel) {
            root.requestCancellation();
        }
    }

    @Override
    public synchronized void end(ProtosTask root) {
        running.remove(root);
    }

    /** Must precede closing the Task threads, on which a cancelled job still unwinds. */
    void closeAndJoin() {
        List<ProtosTask> snapshot;
        synchronized (this) {
            closed = true;
            snapshot = List.copyOf(running);
        }
        // Outside the monitor: cancellation takes Task and domain monitors.
        snapshot.forEach(ProtosTask::requestCancellation);
        pool.closeAndJoin();
    }

    List<Thread> carriersForTesting() {
        return pool.carriersForTesting();
    }
}
