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
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The stack-preserving thread of one resumable execution: a Task, or a Task-free unit such as an
 * Actor initialization.
 *
 * <p>The execution's segments run on this thread, which keeps their Java stack while it is
 * suspended, so ordinary operations need no suspension protocol. Exactly one side runs at a time:
 * the resumer (a carrier or another entered thread) posts a message to this thread and blocks
 * until the execution parks or ends. The resumer therefore keeps its execution admission for the
 * whole segment, and a parked execution holds none.
 *
 * <p>Every message carries the reply queue of the thread that sent it, so an execution resumed by
 * a different carrier than the one that started it answers the right one. A resumer posts its
 * message while still entered and only its wait runs unentered. This thread posts its park only
 * after leaving the Context, so a resumer never finds it still entered, and posts it once even
 * when Truffle restarts the wait after a safepoint. A message posted after this thread ended is
 * refused, and one still queued when it ends is answered, so no sender waits forever.
 */
public final class ProtosTaskThread {
    /** Reply: the execution parked; the resumer regains control. */
    private static final Object PARKED = new Object();
    /** Reply: the execution on this thread ended normally or was abandoned as requested. */
    private static final Object FINISHED = new Object();

    private record Start(Runnable segment, BlockingQueue<Object> reply) {}

    private record Resume(BlockingQueue<Object> reply) {}

    private record Abandon(BlockingQueue<Object> reply) {}

    private enum Shutdown { INSTANCE }

    private final ProtosTaskThreads owner;
    /* The Task this thread runs, or null for a Task-free unit. */
    private final ProtosTask task;
    private final TruffleContext context;
    private final BlockingQueue<Object> messages = new LinkedBlockingQueue<>();
    /* Guarded by this: once true, no message is accepted. */
    private boolean ended;
    private volatile Thread thread;

    /* Confined to this thread: the first message, the current resumer and the last reply. */
    private Start firstMessage;
    private BlockingQueue<Object> resumer;
    private Object lastReply;
    private boolean shuttingDown;
    private boolean abandoning;

    ProtosTaskThread(ProtosTaskThreads owner, ProtosTask task, TruffleContext context) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.task = task;
        this.context = Objects.requireNonNull(context, "context");
    }

    /** Whether the calling thread is this execution's thread. */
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
     * Starts the execution's first segment on this thread and waits, unentered, until it parks or
     * ends. A failure that escaped the segment is rethrown on the calling thread.
     */
    @TruffleBoundary
    public void startAndWait(Runnable segment) {
        BlockingQueue<Object> reply = new ArrayBlockingQueue<>(1);
        if (!post(new Start(Objects.requireNonNull(segment, "segment"), reply))) {
            throw new IllegalStateException("execution thread already ended");
        }
        thread.start();
        awaitReply(reply);
    }

    /** Resumes the parked execution and waits, unentered, until it parks again or ends. */
    @TruffleBoundary
    public void resumeAndWait() {
        BlockingQueue<Object> reply = new ArrayBlockingQueue<>(1);
        if (!post(new Resume(reply))) {
            throw new ProtosExecutionAbandoned();
        }
        awaitReply(reply);
    }

    /**
     * Abandons the parked execution: it unwinds from its park with {@link
     * ProtosExecutionAbandoned}, running no guest code, and this call waits until it ended.
     */
    @TruffleBoundary
    public void abandonAndWait() {
        BlockingQueue<Object> reply = new ArrayBlockingQueue<>(1);
        if (!post(new Abandon(reply))) {
            return;
        }
        awaitReply(reply);
    }

    /**
     * Abandons the parked execution without waiting, for a caller that may not be entered: it
     * unwinds from its park with {@link ProtosExecutionAbandoned} on its own, running no guest
     * code. A running execution observes its own termination instead.
     */
    @TruffleBoundary
    public void abandonWithoutWaiting() {
        post(new Abandon(new ArrayBlockingQueue<>(1)));
    }

    private synchronized boolean post(Object message) {
        if (ended) {
            return false;
        }
        messages.add(message);
        return true;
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
        if (task == null) {
            throw new IllegalStateException("a Task-free execution parks through parkInPlace");
        }
        requireCurrent();
        task.publishSuspensionContinuation(dependency, resumed -> resumeAndWait());
        parkInPlace();
    }

    /**
     * Parks the running execution, whose resumption its owner has already published, returns
     * control to the resumer and waits for {@link #resumeAndWait} or {@link #abandonAndWait}.
     *
     * @throws ProtosExecutionAbandoned when the execution is abandoned or its host closes
     */
    @TruffleBoundary
    public void parkInPlace() {
        requireCurrent();
        // Only this thread changes the resumer, so a resume may already be queued safely. The
        // resumer learns of the park only once this thread has left the Context, so a resumer that
        // goes on to close the Context never finds this thread still entered. A wait that Truffle
        // restarts after a safepoint does not post the park again.
        BlockingQueue<Object> parkedReply = resumer;
        boolean[] posted = {false};
        Object message =
                context.leaveAndEnter(
                        null,
                        Interrupter.THREAD_INTERRUPT,
                        queue -> {
                            if (!posted[0]) {
                                posted[0] = true;
                                parkedReply.add(PARKED);
                            }
                            return queue.take();
                        },
                        messages);
        if (message instanceof Resume resume) {
            resumer = resume.reply();
            return;
        }
        if (message instanceof Abandon abandon) {
            resumer = abandon.reply();
            abandoning = true;
            throw new ProtosExecutionAbandoned();
        }
        if (message == Shutdown.INSTANCE) {
            shuttingDown = true;
            throw new ProtosExecutionAbandoned();
        }
        throw CompilerDirectives.shouldNotReachHere("unexpected execution thread message");
    }

    private void requireCurrent() {
        if (!isCurrent()) {
            throw new IllegalStateException("an execution parks only on its own thread");
        }
    }

    /** Posts the shutdown of a parked execution; called by the owner while closing. */
    void requestShutdown() {
        post(Shutdown.INSTANCE);
    }

    /** Runs unentered before the thread first enters: waits for the first segment. */
    void beforeEnter() {
        try {
            firstMessage = (Start) messages.take();
        } catch (InterruptedException e) {
            throw CompilerDirectives.shouldNotReachHere("unexpected interrupt before thread entry");
        }
    }

    /** The entered body of this thread. */
    void main() {
        Start start = Objects.requireNonNull(firstMessage);
        firstMessage = null;
        resumer = start.reply();
        try {
            start.segment().run();
            lastReply = shuttingDown ? null : FINISHED;
        } catch (ProtosExecutionAbandoned abandoned) {
            lastReply = shuttingDown ? null : abandoning ? FINISHED : abandoned;
        } catch (RuntimeException failure) {
            lastReply = shuttingDown ? null : failure;
        } catch (Error failure) {
            // Includes Truffle cancellation: the waiting resumer observes it and this thread ends.
            lastReply = shuttingDown ? null : failure;
            throw failure;
        }
    }

    /** Runs after the thread left the Context: answers every waiting sender and retires. */
    void afterLeave() {
        if (task != null) {
            task.detachStackThreadForRuntime(this);
        }
        owner.retired(this);
        if (lastReply != null) {
            resumer.add(lastReply);
            lastReply = null;
        }
        synchronized (this) {
            ended = true;
        }
        Object queued;
        while ((queued = messages.poll()) != null) {
            if (queued instanceof Resume resume) {
                resume.reply().add(new ProtosExecutionAbandoned());
            } else if (queued instanceof Abandon abandon) {
                abandon.reply().add(FINISHED);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
