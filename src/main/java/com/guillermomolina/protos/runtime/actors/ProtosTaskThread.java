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

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.TruffleSafepoint.Interrupter;
import com.oracle.truffle.api.nodes.ControlFlowException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The stack-preserving thread of one resumable Task.
 *
 * <p>The Task's segments run on this thread, which keeps their Java stack while the Task is
 * suspended, so ordinary operations need no suspension protocol. Exactly one side runs at a time:
 * the resumer (a carrier or another entered thread) posts a message to this thread and blocks
 * until the Task parks or ends. The resumer therefore keeps its execution admission for the whole
 * segment, and a parked Task holds none.
 *
 * <p>Every message carries the reply queue of the thread that sent it, so a Task resumed by a
 * different carrier than the one that started it answers the right one. A message is posted while
 * still entered and only the wait runs unentered, so a wait that Truffle restarts after processing
 * a safepoint never repeats a message.
 */
public final class ProtosTaskThread {
    /** Reply: the Task parked; the resumer regains control. */
    private static final Object PARKED = new Object();
    /** Reply: the segment and the Task's execution on this thread ended normally. */
    private static final Object FINISHED = new Object();

    private record Start(Runnable segment, BlockingQueue<Object> reply) {}

    private record Resume(BlockingQueue<Object> reply) {}

    private enum Shutdown { INSTANCE }

    /** Unwinds a parked Task whose execution host is closing; never visible to guest code. */
    static final class ShutdownUnwind extends ControlFlowException {
        private static final long serialVersionUID = 1L;
    }

    private final ProtosTaskThreads owner;
    private final ProtosTask task;
    private final TruffleContext context;
    private final BlockingQueue<Object> messages = new LinkedBlockingQueue<>();
    private volatile Thread thread;

    /* Confined to this thread: the first message, the current resumer and the last reply. */
    private Start firstMessage;
    private BlockingQueue<Object> resumer;
    private Object lastReply;
    private boolean shuttingDown;

    ProtosTaskThread(ProtosTaskThreads owner, ProtosTask task, TruffleContext context) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.task = Objects.requireNonNull(task, "task");
        this.context = Objects.requireNonNull(context, "context");
    }

    /** Whether the calling thread is this Task's thread. */
    public boolean isCurrent() {
        return thread == Thread.currentThread();
    }

    void bind(Thread created) {
        thread = Objects.requireNonNull(created, "created");
    }

    Thread threadForRuntime() {
        return thread;
    }

    /**
     * Starts the Task's first segment on this thread and waits, unentered, until it parks or
     * ends. A failure that escaped the segment is rethrown on the calling thread.
     */
    @TruffleBoundary
    void startAndWait(Runnable segment) {
        BlockingQueue<Object> reply = new ArrayBlockingQueue<>(1);
        messages.add(new Start(Objects.requireNonNull(segment, "segment"), reply));
        thread.start();
        awaitReply(reply);
    }

    /** Resumes the parked Task and waits, unentered, until it parks again or ends. */
    @TruffleBoundary
    void resumeAndWait() {
        BlockingQueue<Object> reply = new ArrayBlockingQueue<>(1);
        messages.add(new Resume(reply));
        awaitReply(reply);
    }

    private void awaitReply(BlockingQueue<Object> reply) {
        Object outcome = context.leaveAndEnter(null, Interrupter.THREAD_INTERRUPT, BlockingQueue::take, reply);
        if (outcome instanceof Throwable failure) {
            throw sneakyThrow(failure);
        }
    }

    /**
     * Parks the running Task after its suspension capture began for {@code dependency}: publishes
     * the resumption of this thread as the Task's continuation, returns control to the resumer and
     * waits for the next resume. The caller then observes cancellation or consumes the resume.
     */
    @TruffleBoundary
    public void park(ProtosTask.WaitDependency dependency) {
        if (!isCurrent()) {
            throw new IllegalStateException("a Task parks only on its own thread");
        }
        // Read before publication: a resume may already arrive from another carrier.
        BlockingQueue<Object> current = resumer;
        task.publishSuspensionContinuation(dependency, resumed -> resumeAndWait());
        current.add(PARKED);
        Object message = context.leaveAndEnter(null, Interrupter.THREAD_INTERRUPT, BlockingQueue::take, messages);
        if (message instanceof Resume resume) {
            resumer = resume.reply();
            return;
        }
        if (message == Shutdown.INSTANCE) {
            shuttingDown = true;
            throw new ShutdownUnwind();
        }
        throw CompilerDirectives.shouldNotReachHere("unexpected Task thread message");
    }

    /** Posts the shutdown of a parked Task; called by the owner while closing. */
    void requestShutdown() {
        messages.add(Shutdown.INSTANCE);
    }

    /** Runs unentered before the thread first enters: waits for the first segment. */
    void beforeEnter() {
        try {
            firstMessage = (Start) messages.take();
        } catch (InterruptedException e) {
            throw CompilerDirectives.shouldNotReachHere("unexpected interrupt before Task thread entry");
        }
    }

    /** The entered body of this thread. */
    void main() {
        Start start = Objects.requireNonNull(firstMessage);
        firstMessage = null;
        resumer = start.reply();
        try {
            start.segment().run();
            lastReply = FINISHED;
        } catch (ShutdownUnwind unwind) {
            lastReply = null;
        } catch (RuntimeException failure) {
            lastReply = shuttingDown ? null : failure;
        } catch (Error failure) {
            // Includes Truffle cancellation: the waiting resumer observes it and this thread ends.
            lastReply = shuttingDown ? null : failure;
            throw failure;
        }
    }

    /** Runs after the thread left the Context: answers the last resumer and retires. */
    void afterLeave() {
        task.detachStackThreadForRuntime(this);
        owner.retired(this);
        if (lastReply != null) {
            resumer.add(lastReply);
            lastReply = null;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
