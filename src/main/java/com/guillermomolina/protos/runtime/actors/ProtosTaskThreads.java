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
package com.guillermomolina.protos.runtime;

import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution;
import com.guillermomolina.protos.runtime.process.ProtosProcessExecutionHost;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleLanguage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The stack-preserving Task threads of one execution host.
 *
 * <p>Each started Task runs on its own lazily created platform Truffle thread, which holds its stack
 * while the Task is parked. Virtual threads are not used: the runtime does not support
 * materializing caller frames on them, which the dispatcher needs. Execution admission stays with the resumer that hands control to a Task, so the
 * number of threads executing guest code is still bounded by the carriers; parked Tasks hold no
 * admission.
 *
 * <p>Closing posts a shutdown to every parked Task and joins every Task thread, as Truffle requires
 * before disposal. Once closed, a new segment runs on its caller as before.
 */
public final class ProtosTaskThreads {
    private final TruffleLanguage.Env env;
    /* Guarded by this. */
    private final Set<ProtosTaskThread> live = new LinkedHashSet<>();
    /*
     * Guarded by this: every thread created here that may not have terminated yet. An execution
     * retires itself before its thread has fully ended, so closing joins these threads, not only
     * the live executions; Truffle requires every one of them to be complete before disposal.
     */
    private final Set<Thread> threads = new LinkedHashSet<>();
    private boolean closed;
    private long sequence;

    /** The Task threads of the execution host of {@code domain}'s Process, or {@code null}. */
    public static ProtosTaskThreads forDomainOrNull(ProtosActorExecutionDomain domain) {
        return domain.currentActorForRuntime()
                .flatMap(ProtosActor::processForRuntime)
                .flatMap(ProtosProcessRuntime::executionHostForRuntime)
                .flatMap(ProtosProcessExecutionHost::taskThreadsForRuntime)
                .orElse(null);
    }

    public ProtosTaskThreads(TruffleLanguage.Env env) {
        this.env = Objects.requireNonNull(env, "env");
    }

    /**
     * Runs the first segment of {@code task} on a new Task thread and waits until it parks or
     * ends. The calling thread must be entered in the owning Context. Once closed, the segment
     * runs on the caller.
     */
    @TruffleBoundary
    public void run(ProtosTask task, Runnable segment) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(segment, "segment");
        ProtosTaskThread created = create(task);
        if (created == null) {
            segment.run();
            return;
        }
        task.attachStackThreadForRuntime(created);
        created.startAndWait(segment);
    }

    /**
     * Creates the unstarted thread of one execution, of {@code task} or Task-free when it is
     * {@code null}; {@code null} once closed. The caller starts it with {@link
     * ProtosTaskThread#startAndWait}.
     */
    @TruffleBoundary
    public ProtosTaskThread create(ProtosTask task) {
        ProtosTaskThread created = new ProtosTaskThread(this, task, env.getContext());
        long number;
        synchronized (this) {
            if (closed) {
                return null;
            }
            live.add(created);
            number = ++sequence;
        }
        Thread thread;
        try {
            thread =
                    env.newTruffleThreadBuilder(created::main)
                            .beforeEnter(created::beforeEnter)
                            .afterLeave(created::afterLeave)
                            .virtual(false)
                            // The same guest call-stack budget as every other guest thread.
                            .stackSize(ProtosStandaloneHostedExecution.GUEST_CALL_STACK_SIZE_BYTES)
                            .build();
        } catch (RuntimeException refused) {
            retired(created);
            throw refused;
        }
        thread.setName("protos-task-" + number);
        thread.setDaemon(true);
        created.bind(thread);
        synchronized (this) {
            threads.removeIf(earlier -> earlier.getState() == Thread.State.TERMINATED);
            threads.add(thread);
        }
        return created;
    }

    void retired(ProtosTaskThread taskThread) {
        synchronized (this) {
            live.remove(taskThread);
            notifyAll();
        }
    }

    /**
     * Shuts down every parked Task and joins every Task thread. Must run on a thread that is not a
     * Task thread of this host.
     */
    @TruffleBoundary
    public void closeAndJoin() {
        List<ProtosTaskThread> snapshot;
        List<Thread> toJoin;
        synchronized (this) {
            closed = true;
            snapshot = new ArrayList<>(live);
            toJoin = new ArrayList<>(threads);
        }
        for (ProtosTaskThread taskThread : snapshot) {
            if (taskThread.isCurrent()) {
                throw new IllegalStateException("a Task thread cannot close its own host");
            }
            taskThread.requestShutdown();
        }
        boolean interrupted = false;
        for (Thread thread : toJoin) {
            if (thread == Thread.currentThread()) {
                throw new IllegalStateException("a Task thread cannot close its own host");
            }
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException interruption) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public synchronized int liveCountForTesting() {
        return live.size();
    }

    public synchronized long startedCountForTesting() {
        return sequence;
    }
}
