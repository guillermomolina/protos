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

import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.math.BigInteger;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Host temporal domain of one Timing grant.
 *
 * <p>Coordinates are the exact elapsed nanoseconds of the host monotonic counter since the origin
 * captured when this backend is constructed, which happens when a host provisions a grant at
 * runtime and never during Core bootstrap, class initialization or image generation. The elapsed
 * value is the wrap-safe difference of two counter readings, so an ordinary counter wrap is not a
 * rollback; a difference that is negative cannot be established and is reported as a provider
 * failure instead of a coordinate.
 *
 * <p>Host notifications use one lazily created scheduled service per temporal domain: sampling,
 * an already elapsed deadline and a grant without pending operations create no thread. Every
 * notification is one-shot and a cancelled one is removed from the service queue. The service is
 * retired with its temporal domain. A notification never runs guest code.
 */
public final class ProtosHostTimingBackend implements ProtosTimingCapabilityValue.Provider {
    /** Bounded single host wait; a more distant deadline is re-established after each wait. */
    public static final long MAXIMUM_DELAY_NANOS = TimeUnit.HOURS.toNanos(24);

    private static final AtomicInteger THREAD_SEQUENCE = new AtomicInteger();

    private final LongSupplier counter;
    private final long origin;
    private ScheduledThreadPoolExecutor service;
    private boolean retired;

    public ProtosHostTimingBackend() {
        this(System::nanoTime);
    }

    /** Trusted hosts may supply a deterministic counter; its first reading becomes the origin. */
    public ProtosHostTimingBackend(LongSupplier counter) {
        this.counter = Objects.requireNonNull(counter, "counter");
        this.origin = counter.getAsLong();
    }

    @Override
    @TruffleBoundary
    public BigInteger sample() {
        long elapsed = counter.getAsLong() - origin;
        if (elapsed < 0) {
            throw new IllegalStateException("host monotonic counter cannot establish the elapsed interval");
        }
        return BigInteger.valueOf(elapsed);
    }

    @Override
    public long maximumDelayNanos() {
        return MAXIMUM_DELAY_NANOS;
    }

    @Override
    @TruffleBoundary
    public synchronized Runnable schedule(long delayNanos, Runnable notification) {
        Objects.requireNonNull(notification, "notification");
        if (retired) {
            throw new IllegalStateException("Timing provider is retired");
        }
        if (service == null) {
            service = newService();
        }
        ScheduledFuture<?> scheduled =
                service.schedule(notification, Math.max(0L, delayNanos), TimeUnit.NANOSECONDS);
        return () -> scheduled.cancel(false);
    }

    @Override
    @TruffleBoundary
    public void retire() {
        ScheduledThreadPoolExecutor stopped;
        synchronized (this) {
            retired = true;
            stopped = service;
            service = null;
        }
        if (stopped != null) {
            stopped.shutdownNow();
        }
    }

    synchronized boolean serviceStartedForTesting() {
        return service != null;
    }

    private static ScheduledThreadPoolExecutor newService() {
        ScheduledThreadPoolExecutor created =
                new ScheduledThreadPoolExecutor(
                        1,
                        command -> {
                            Thread thread =
                                    new Thread(
                                            command,
                                            "protos-timing-" + THREAD_SEQUENCE.incrementAndGet());
                            thread.setDaemon(true);
                            return thread;
                        });
        created.setRemoveOnCancelPolicy(true);
        created.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return created;
    }
}
