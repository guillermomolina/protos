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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosIoLifecycle;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPathValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * I016-A host-neutral asynchronous Filesystem.open acquisition substrate.
 *
 * <p>This class deliberately does not install a public Filesystem capability or construct a File.
 * A later I016 slice may expose the language-level surface only when the returned File can satisfy
 * its complete access/lifecycle/position contract. This slice owns the normative preflight,
 * invocation-time semantic snapshot, cancellation, commitment, result-custody, and independent-open
 * acquisition behavior.
 */
public final class ProtosFilesystemOpenFlow {
    @FunctionalInterface
    public interface Cancellation {
        void cancel();
    }

    /**
     * Backend completion handshake for one already-preflighted open.
     *
     * <p>The backend must call {@link #commitPortableEffect()} immediately before publishing the
     * first irreversible namespace/content effect attributable to this open. A false result means
     * cancellation already won and that effect must not be published.
     */
    /**
     * One indivisible native open effect (creation or truncation), executed by {@link
     * OpenCompletion#commitPortableEffect(OpenEffect)} inside the open's commitment boundary.
     *
     * <p>Returns true only when the effect was published. Returns false when the native operation
     * failed without any effect; the backend may then choose another selection branch or fail.
     * The effect must not throw after publishing; a throw is treated as "not published".
     */
    @FunctionalInterface
    public interface OpenEffect {
        boolean publish();
    }

    /** Outcome of {@link OpenCompletion#commitPortableEffect(OpenEffect)}. */
    public enum EffectOutcome {
        /** Cancellation won; the effect was not published and the backend must stop silently. */
        CANCELLED,
        /** The effect failed without effect; the open is still uncommitted. */
        NOT_PUBLISHED,
        /** The effect was published and the open is committed; cancellation can no longer win. */
        COMMITTED
    }

    public interface OpenCompletion {
        boolean commitPortableEffect();

        /**
         * Runs one indivisible native open effect inside the commitment boundary (I156).
         *
         * <p>If cancellation already won, the effect is not run ({@link EffectOutcome#CANCELLED}).
         * Otherwise the effect runs while cancellation is deferred, without holding any lock
         * shared with other opens. A published effect commits the open before cancellation can
         * win ({@link EffectOutcome#COMMITTED}); an unpublished one leaves it uncommitted ({@link
         * EffectOutcome#NOT_PUBLISHED}) unless a cancellation deferred during the attempt now
         * wins ({@link EffectOutcome#CANCELLED}).
         *
         * <p>Unlike {@link #commitPortableEffect()}, an effect that fails without effect never
         * leaves the open falsely committed.
         */
        default EffectOutcome commitPortableEffect(OpenEffect effect) {
            throw new UnsupportedOperationException(
                    "this open completion has no native effect commitment boundary");
        }

        /**
         * Transfers a successfully acquired File result.
         *
         * <p>{@code releaseIfUntransferred} releases backend/native custody if cancellation won
         * before a result-only open could commit. It is not compensating rollback for a previously
         * committed portable creation/truncation effect.
         */
        void succeeded(ProtosObjectValue file, Runnable releaseIfUntransferred);

        /**
         * Transfers a successfully acquired result whose File is constructed by {@code file} only
         * inside the owning Actor execution, so a backend completing on a host thread hands over
         * inert custody only.
         *
         * <p>{@code file} runs at most once and only while the operation can still accept the
         * result; a throw reports an invalid backend result. {@code releaseIfUntransferred} runs
         * exactly once whenever no File is published, including when the owning Actor terminates
         * before the delivery runs.
         */
        void acquired(Supplier<ProtosObjectValue> file, Runnable releaseIfUntransferred);

        /** Reports an ordinary backend/open failure. */
        void failed();
    }

    /**
     * Backend boundary after semantic preflight.
     *
     * <p>Each invocation is independent; this flow adds no Filesystem-wide or Path-wide FIFO. The
     * backend owns race-free confined selection/acquisition and must not expose a File until it can
     * preserve the stable selected-resource binding required by FILESYSTEM.md.
     */
    @FunctionalInterface
    public interface Backend {
        Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                OpenCompletion completion);
    }

    @FunctionalInterface
    public interface PrivateFileBackend {
        Cancellation open(ProtosFilesystemNamespaceMutationFlow.StagingBinding binding,
                ProtosPathComponents source, OpenCompletion completion);
    }

    private final ProtosActorExecutionDomain domain;
    private final Backend backend;
    private final PrivateFileBackend privateFileBackend;
    private final ProtosIoLifecycle operationLifecycle;

    public ProtosFilesystemOpenFlow(
            ProtosObjectValue filesystemCapability,
            ProtosActivation bootstrapActivation,
            Backend backend) {
        this(filesystemCapability, bootstrapActivation, backend,
                (binding, source, completion) -> { completion.failed(); return () -> {}; });
    }

    public ProtosFilesystemOpenFlow(
            ProtosObjectValue filesystemCapability,
            ProtosActivation bootstrapActivation,
            Backend backend,
            PrivateFileBackend privateFileBackend) {
        Objects.requireNonNull(filesystemCapability, "filesystemCapability");
        Objects.requireNonNull(bootstrapActivation, "bootstrapActivation");
        this.domain = bootstrapActivation.executionDomain();
        this.backend = Objects.requireNonNull(backend, "backend");
        this.privateFileBackend = Objects.requireNonNull(privateFileBackend, "privateFileBackend");

        // Filesystem acquisition itself is not a Closable receiver. Reuse the established I/O
        // operation/Actor-termination commitment machinery without ever exposing this lifecycle's
        // close operation.
        this.operationLifecycle =
                new ProtosIoLifecycle(
                        filesystemCapability,
                        bootstrapActivation.prelude().orElseThrow().futurePrototype(),
                        domain,
                        completion -> completion.succeeded());
    }

    /** Host-only ownership admission for this capability's private library operations. */
    public boolean isOwnedBy(ProtosActivation activation) {
        return activation.executionDomain() == domain;
    }

    /** One-argument standard open semantic core. No public message is installed by I016-A. */
    public ProtosFutureValue open(ProtosActivation activation, Object pathValue) {
        return openCaptured(activation, pathValue, ProtosFilesystemOpenOptions.defaults());
    }

    /** Two-argument standard open semantic core. No public message is installed by I016-A. */
    public ProtosFutureValue open(
            ProtosActivation activation, Object pathValue, Object optionsValue) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);

        ProtosFilesystemOpenOptions captured;
        try {
            captured = ProtosFilesystemOpenOptions.capture(optionsValue);
        } catch (IllegalArgumentException invalid) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        return openCaptured(activation, pathValue, captured);
    }

    private ProtosFutureValue openCaptured(
            ProtosActivation activation,
            Object pathValue,
            ProtosFilesystemOpenOptions captured) {
        return openCaptured(activation, pathValue, captured, null);
    }

    /** Bound private acquisition; callers cannot supply a backend operation. */
    public ProtosFutureValue openPrivateFile(
            ProtosActivation activation, ProtosPathValue source,
            ProtosFilesystemNamespaceMutationFlow.StagingBinding binding,
            ProtosFilesystemOpenOptions options) {
        return openCaptured(activation, source, options, Objects.requireNonNull(binding));
    }

    private ProtosFutureValue openCaptured(
            ProtosActivation activation, Object pathValue, ProtosFilesystemOpenOptions captured,
            ProtosFilesystemNamespaceMutationFlow.StagingBinding binding) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);
        if (!(pathValue instanceof ProtosPathValue path)) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        ProtosPathComponents capturedPath = new ProtosPathComponents(path.components());

        // All semantic path/options validation owned by this slice has completed before this point.
        // The backend is therefore never exercised merely to discover an invalid supplied tuple.
        ProtosIoOperation operation = operationLifecycle.beginOperation(activation);
        if (!operation.future().isPending()) {
            return operation.future();
        }

        Invocation invocation = new Invocation(operation);
        operation.onCancellation(invocation::requestCancellation);

        OpenCompletion completion =
                new OpenCompletion() {
                    @Override
                    public boolean commitPortableEffect() {
                        return operation.commit();
                    }

                    @Override
                    public EffectOutcome commitPortableEffect(OpenEffect effect) {
                        Objects.requireNonNull(effect, "effect");
                        if (operation.committed()) {
                            return publishSafely(effect)
                                    ? EffectOutcome.COMMITTED
                                    : EffectOutcome.NOT_PUBLISHED;
                        }
                        // PLAT009 first-effect attempt: cancellation requested while the native
                        // effect runs is deferred, and settled by the effect's actual aftermath.
                        if (!operation.beginFirstEffectAttempt()) {
                            return EffectOutcome.CANCELLED;
                        }
                        boolean published;
                        try {
                            // false is reliable evidence that nothing was published.
                            published = effect.publish();
                        } catch (RuntimeException | Error unknownEffect) {
                            // The effect may or may not have happened. The attempt stays in flight
                            // (cancellation and close remain deferred) until the owning domain
                            // settles it as a failure with unknown effect; no guest Error is made
                            // on this thread. The backend stops silently.
                            invocation.deliver(
                                    () ->
                                            operation.failFirstEffectAttemptWithUnknownEffect(
                                                    ProtosCoreErrors.newOccurrence(
                                                            activation,
                                                            ProtosCoreErrors.StandardError.I_O_ERROR)),
                                    // A terminating owner refuses the delivery: apply only its
                                    // termination disposition, never leave the Future pending.
                                    operation::abandonFirstEffectAttemptAtOwnerTerminationForRuntime);
                            return EffectOutcome.CANCELLED;
                        }
                        boolean proceed = operation.finishFirstEffectAttempt(published);
                        if (published) {
                            return EffectOutcome.COMMITTED;
                        }
                        return proceed ? EffectOutcome.NOT_PUBLISHED : EffectOutcome.CANCELLED;
                    }

                    @Override
                    public void succeeded(
                            ProtosObjectValue file, Runnable releaseIfUntransferred) {
                        Objects.requireNonNull(file, "file");
                        acquired(() -> file, releaseIfUntransferred);
                    }

                    @Override
                    public void acquired(
                            Supplier<ProtosObjectValue> file, Runnable releaseIfUntransferred) {
                        Objects.requireNonNull(file, "file");
                        Objects.requireNonNull(
                                releaseIfUntransferred, "releaseIfUntransferred");

                        if (!operation.committed() && !operation.commit()) {
                            releaseSafely(releaseIfUntransferred);
                            return;
                        }
                        invocation.deliver(
                                () -> publish(activation, operation, file, releaseIfUntransferred),
                                releaseIfUntransferred);
                    }

                    @Override
                    public void failed() {
                        invocation.deliver(
                                () ->
                                        operation.fail(
                                                ProtosCoreErrors.newOccurrence(
                                                        activation,
                                                        ProtosCoreErrors.StandardError.I_O_ERROR)),
                                () -> {});
                    }
                };

        invocation.enterBackendCall();
        try {
            invocation.install(binding == null
                    ? backend.open(capturedPath, captured, completion)
                    : privateFileBackend.open(binding, capturedPath, completion));
        } catch (RuntimeException backendFailure) {
            operation.fail(
                    ProtosCoreErrors.newOccurrence(
                            activation, ProtosCoreErrors.StandardError.I_O_ERROR));
        } finally {
            invocation.exitBackendCall();
        }
        return operation.future();
    }

    /**
     * Owning-domain publication of one committed acquisition. The File is constructed only while
     * the operation can still accept it; otherwise, or when construction fails, backend custody is
     * released and no File is published.
     */
    private static boolean publish(
            ProtosActivation activation,
            ProtosIoOperation operation,
            Supplier<ProtosObjectValue> fileFactory,
            Runnable releaseIfUntransferred) {
        if (operation.terminal()) {
            // Defensive custody rule for a backend duplicate/late completion.
            releaseSafely(releaseIfUntransferred);
            return false;
        }
        ProtosObjectValue file;
        try {
            file = Objects.requireNonNull(fileFactory.get(), "file");
        } catch (RuntimeException invalidBackendResult) {
            releaseSafely(releaseIfUntransferred);
            return operation.fail(
                    ProtosCoreErrors.newOccurrence(
                            activation, ProtosCoreErrors.StandardError.I_O_ERROR));
        }
        if (!operation.resolve(file)) {
            releaseSafely(releaseIfUntransferred);
            return false;
        }
        return true;
    }

    private void requireDomain(ProtosActivation activation) {
        if (activation.executionDomain() != domain) {
            throw new IllegalArgumentException(
                    "Filesystem open flow belongs to another Actor domain");
        }
    }

    private ProtosFutureValue failedFuture(
            ProtosActivation activation, ProtosCoreErrors.StandardError error) {
        ProtosFutureValue future =
                new ProtosFutureValue(
                        activation.prelude().orElseThrow().futurePrototype(), domain);
        future.fail(ProtosCoreErrors.newOccurrence(activation, error));
        return future;
    }

    /** A throwing effect counts as unpublished: the effect contract forbids throwing after it. */
    private static boolean publishSafely(OpenEffect effect) {
        try {
            return effect.publish();
        } catch (RuntimeException unpublished) {
            return false;
        }
    }

    private static void releaseSafely(Runnable release) {
        try {
            release.run();
        } catch (RuntimeException ignored) {
            // The Future has already reached the only portable terminal outcome available here.
            // Backend/native cleanup failures remain implementation custody and cannot resurrect it.
        }
    }

    /**
     * Per-invocation host custody: cancellation racing backend registration, the owner's own
     * synchronous backend call, and completions that must still be delivered to the owning Actor.
     *
     * <p>A backend completion arriving outside that synchronous call is a host callback: it hands
     * over inert data only, and the guest-visible outcome (File or error occurrence) is built by a
     * targeted runtime completion of this operation's Future inside the owning Actor.
     */
    private final class Invocation {
        private final ProtosIoOperation operation;
        private final List<AtomicReference<Runnable>> pendingDeliveries = new ArrayList<>();
        private volatile Thread synchronousCaller;
        private Cancellation cancellation;
        private boolean cancellationRequested;

        Invocation(ProtosIoOperation operation) {
            this.operation = operation;
        }

        void enterBackendCall() {
            synchronousCaller = Thread.currentThread();
        }

        void exitBackendCall() {
            synchronousCaller = null;
        }

        /**
         * Runs {@code action} directly only inside the owner's synchronous backend call; otherwise
         * delivers it to the owning Actor. {@code releaseOnDrop} runs exactly once if a delivery
         * can never run because the owning Actor is terminating.
         */
        void deliver(BooleanSupplier action, Runnable releaseOnDrop) {
            if (synchronousCaller == Thread.currentThread()) {
                action.getAsBoolean();
                return;
            }
            AtomicReference<Runnable> pending = new AtomicReference<>(releaseOnDrop);
            synchronized (this) {
                pendingDeliveries.add(pending);
            }
            try {
                domain.enqueueTargetedFutureCompletionForRuntime(
                        operation.future(), () -> claim(pending) && action.getAsBoolean());
            } catch (IllegalStateException ownerTerminating) {
                if (claim(pending)) {
                    releaseSafely(releaseOnDrop);
                }
            }
        }

        private boolean claim(AtomicReference<Runnable> pending) {
            boolean claimed = pending.getAndSet(null) != null;
            synchronized (this) {
                pendingDeliveries.remove(pending);
            }
            return claimed;
        }

        /**
         * Operation cancellation hook. Actor termination discards queued targeted completions
         * before cancelling its I/O operations, so a delivery still pending then can never run
         * and its backend custody is released here.
         */
        void requestCancellation() {
            boolean ownerTerminating = ownerTerminating();
            Cancellation toCancel;
            List<AtomicReference<Runnable>> dropped = List.of();
            synchronized (this) {
                cancellationRequested = true;
                toCancel = cancellation;
                if (ownerTerminating) {
                    dropped = List.copyOf(pendingDeliveries);
                    pendingDeliveries.clear();
                }
            }
            if (toCancel != null) {
                toCancel.cancel();
            }
            for (AtomicReference<Runnable> pending : dropped) {
                Runnable release = pending.getAndSet(null);
                if (release != null) {
                    releaseSafely(release);
                }
            }
        }

        private boolean ownerTerminating() {
            ProtosActor owner = domain.currentActorForRuntime().orElse(null);
            if (owner == null) {
                return false;
            }
            ProtosActor.LifecycleState state = owner.lifecycleState();
            return state == ProtosActor.LifecycleState.TERMINATING
                    || state == ProtosActor.LifecycleState.TERMINATED;
        }

        void install(Cancellation installed) {
            boolean cancelNow;
            synchronized (this) {
                cancellation = installed;
                cancelNow = cancellationRequested && installed != null;
            }
            if (cancelNow) {
                installed.cancel();
            }
        }
    }
}
