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
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosIoLifecycle;
import com.guillermomolina.protos.runtime.ProtosHostCompletionThread;
import com.guillermomolina.protos.runtime.ProtosIoOperation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPathValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow.Profile;

/**
 * I021-A host-neutral asynchronous Filesystem namespace-mutation substrate.
 *
 * <p>Each invocation owns an independent operation lifecycle so unrelated namespace operations do
 * not acquire a Filesystem-wide sequencing lock. A backend that is ready to publish one indivisible
 * namespace effect supplies that effect to {@link MutationCompletion#commitPortableEffect}. The
 * effect and the Protos commitment transition execute under the same per-operation lifecycle lock:
 * pre-commit cancellation therefore prevents the effect, while a successful atomic effect becomes
 * committed before cancellation can observe an intermediate state.
 *
 * <p>The backend effect itself must satisfy the D041 all-or-nothing namespace contract. An effect
 * that throws is treated as an uncommitted {@code IOError}; a backend must not expose an effect
 * implementation that can throw after publishing a partial or uncertain namespace transition.
 */
public final class ProtosFilesystemNamespaceMutationFlow {
    @FunctionalInterface
    public interface Cancellation {
        void cancel();
    }

    @FunctionalInterface
    public interface NamespaceEffect {
        void run() throws Exception;
    }

    public interface MutationCompletion {
        /**
         * Executes one failure-atomic namespace effect and commits it as one cancellation cutover.
         *
         * <p>A false result means cancellation or another terminal outcome already won and the
         * supplied effect was not executed. If the supplied effect throws, this method establishes a
         * failed {@code IOError} Future and returns false.
         */
        boolean commitPortableEffect(NamespaceEffect effect);

        /** Completes a successful namespace no-op, such as replace of one entry by itself. */
        void succeeded();

        /** Reports an ordinary uncommitted backend/namespace failure. */
        void failed();
    }

    @FunctionalInterface
    public interface ReplaceBackend {
        Cancellation replace(
                ProtosPathComponents sourcePath,
                ProtosPathComponents targetPath,
                MutationCompletion completion);
    }

    @FunctionalInterface
    public interface RemoveBackend {
        Cancellation remove(ProtosPathComponents path, MutationCompletion completion);
    }

    /**
     * One exclusive single-directory creation effect. It answers {@code true} when the directory
     * was created and {@code false} only when the platform authoritatively reported that the exact
     * name is already occupied; every other failure throws.
     */
    @FunctionalInterface
    public interface DirectoryCreationEffect {
        boolean create() throws Exception;
    }

    public interface DirectoryCreationCompletion {
        /**
         * Executes the creation effect under the same per-operation commitment section as {@link
         * MutationCompletion#commitPortableEffect}. A created directory resolves the private result
         * {@code true}; an occupied name resolves {@code false} without claiming any namespace
         * effect; a thrown effect fails the operation with an uncommitted {@code IOError}. A false
         * result means cancellation or another terminal outcome won before the effect ran, or the
         * effect threw.
         */
        boolean commitDirectoryCreation(DirectoryCreationEffect effect);

        /** Reports an ordinary uncommitted backend/namespace failure. */
        void failed();
    }

    @FunctionalInterface
    public interface CreateDirectoryBackend {
        Cancellation createDirectory(
                ProtosPathComponents path, DirectoryCreationCompletion completion);
    }

    /** Initial acquisition identity; a committed mkdir may have no provable initial profile. */
    public record PrivateDirectoryResult(boolean created, Profile profile) {}

    @FunctionalInterface
    public interface PrivateDirectoryEffect {
        PrivateDirectoryResult create() throws Exception;
    }

    public interface PrivateDirectoryCompletion {
        boolean commitDirectoryCreation(PrivateDirectoryEffect effect);

        void failed();
    }

    @FunctionalInterface
    public interface PrivateDirectoryBackend {
        Cancellation create(ProtosPathComponents path, Profile parent,
                PrivateDirectoryCompletion completion);
    }

    /** Inert exact bindings captured in the owner before any worker operation. */
    public record StagingBinding(
            ProtosPathComponents directory, Profile directoryProfile,
            ProtosPathComponents parent, Profile parentProfile) {
        public StagingBinding {
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(directoryProfile, "directoryProfile");
            Objects.requireNonNull(parent, "parent");
            Objects.requireNonNull(parentProfile, "parentProfile");
        }
    }

    @FunctionalInterface
    public interface CommitBackend {
        Cancellation commit(StagingBinding binding, ProtosPathComponents source, Profile selected,
                ProtosPathComponents target, Profile original, MutationCompletion completion);
    }

    @FunctionalInterface
    public interface RemoveOwnedBackend {
        Cancellation remove(ProtosPathComponents path, Profile selected,
                ProtosPathComponents parent, Profile parentProfile, MutationCompletion completion);
    }

    /** Produces the value a committed operation resolves with; it may throw before commitment. */
    @FunctionalInterface
    private interface CommittedResult {
        Object run() throws Exception;
    }

    @FunctionalInterface
    private interface BackendInvocation {
        Cancellation start(Publication publication);
    }

    private final ProtosObjectValue filesystemCapability;
    private final ProtosActorExecutionDomain domain;
    private final ProtosObjectValue futurePrototype;
    private final ReplaceBackend replaceBackend;
    private final RemoveBackend removeBackend;
    private final CreateDirectoryBackend createDirectoryBackend;
    private final PrivateDirectoryBackend privateDirectoryBackend;
    private final Function<PrivateDirectoryResult, ProtosObjectValue> privateDirectoryMaterializer;
    private final CommitBackend commitBackend;
    private final RemoveOwnedBackend removeOwnedBackend;

    public ProtosFilesystemNamespaceMutationFlow(
            ProtosObjectValue filesystemCapability,
            ProtosActivation bootstrapActivation,
            ReplaceBackend replaceBackend,
            RemoveBackend removeBackend) {
        this(
                filesystemCapability,
                bootstrapActivation,
                replaceBackend,
                removeBackend,
                (path, completion) -> {
                    // No directory-creation backend: fail closed before any effect.
                    completion.failed();
                    return () -> {};
                });
    }

    public ProtosFilesystemNamespaceMutationFlow(
            ProtosObjectValue filesystemCapability,
            ProtosActivation bootstrapActivation,
            ReplaceBackend replaceBackend,
            RemoveBackend removeBackend,
            CreateDirectoryBackend createDirectoryBackend) {
        this(filesystemCapability, bootstrapActivation, replaceBackend, removeBackend,
                createDirectoryBackend,
                (path, parent, completion) -> { completion.failed(); return () -> {}; },
                result -> { throw new IllegalStateException("no private directory materializer"); },
                (binding, source, selected, target, original, completion) -> {
                    completion.failed(); return () -> {};
                },
                (path, selected, parent, profile, completion) -> {
                    completion.failed(); return () -> {};
                });
    }

    public ProtosFilesystemNamespaceMutationFlow(
            ProtosObjectValue filesystemCapability,
            ProtosActivation bootstrapActivation,
            ReplaceBackend replaceBackend,
            RemoveBackend removeBackend,
            CreateDirectoryBackend createDirectoryBackend,
            PrivateDirectoryBackend privateDirectoryBackend,
            Function<PrivateDirectoryResult, ProtosObjectValue> privateDirectoryMaterializer,
            CommitBackend commitBackend,
            RemoveOwnedBackend removeOwnedBackend) {
        this.privateDirectoryBackend = Objects.requireNonNull(privateDirectoryBackend);
        this.privateDirectoryMaterializer = Objects.requireNonNull(privateDirectoryMaterializer);
        this.commitBackend = Objects.requireNonNull(commitBackend);
        this.removeOwnedBackend = Objects.requireNonNull(removeOwnedBackend);
        this.filesystemCapability =
                Objects.requireNonNull(filesystemCapability, "filesystemCapability");
        Objects.requireNonNull(bootstrapActivation, "bootstrapActivation");
        this.domain = bootstrapActivation.executionDomain();
        this.futurePrototype = bootstrapActivation.prelude().orElseThrow().futurePrototype();
        this.replaceBackend = Objects.requireNonNull(replaceBackend, "replaceBackend");
        this.removeBackend = Objects.requireNonNull(removeBackend, "removeBackend");
        this.createDirectoryBackend =
                Objects.requireNonNull(createDirectoryBackend, "createDirectoryBackend");
    }

    public ProtosFutureValue replace(
            ProtosActivation activation, Object sourcePathValue, Object targetPathValue) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);
        if (!(sourcePathValue instanceof ProtosPathValue sourcePath)
                || !(targetPathValue instanceof ProtosPathValue targetPath)) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        ProtosPathComponents capturedSource = new ProtosPathComponents(sourcePath.components());
        ProtosPathComponents capturedTarget = new ProtosPathComponents(targetPath.components());
        return invoke(
                activation,
                publication ->
                        replaceBackend.replace(
                                capturedSource, capturedTarget, publication.mutation()));
    }

    public ProtosFutureValue remove(ProtosActivation activation, Object pathValue) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);
        if (!(pathValue instanceof ProtosPathValue path)) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        ProtosPathComponents capturedPath = new ProtosPathComponents(path.components());
        return invoke(
                activation,
                publication -> removeBackend.remove(capturedPath, publication.mutation()));
    }

    /**
     * Private exclusive creation of one directory. The Future resolves {@code true} when the
     * directory was created and {@code false} when the exact name was authoritatively occupied; it
     * fails for every other outcome. This is library machinery, not a Filesystem operation.
     */
    public ProtosFutureValue createDirectory(ProtosActivation activation, Object pathValue) {
        Objects.requireNonNull(activation, "activation");
        requireDomain(activation);
        if (!(pathValue instanceof ProtosPathValue path)) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        ProtosPathComponents capturedPath = new ProtosPathComponents(path.components());
        return invoke(
                activation,
                publication ->
                        createDirectoryBackend.createDirectory(
                                capturedPath, publication.directoryCreation()));
    }

    private ProtosFutureValue invoke(
            ProtosActivation activation, BackendInvocation backendInvocation) {
        /*
         * Filesystem is not Closable. A fresh hidden lifecycle per namespace operation gives the
         * existing Actor-termination/Future-cancellation machinery a commitment lock without
         * serializing unrelated namespace operations through one Filesystem-wide lifecycle.
         */
        ProtosIoLifecycle lifecycle =
                new ProtosIoLifecycle(
                        filesystemCapability,
                        futurePrototype,
                        domain,
                        completion -> completion.succeeded());
        ProtosIoOperation operation = lifecycle.beginOperation(activation);
        if (!operation.future().isPending()) {
            return operation.future();
        }

        CancellationBridge cancellationBridge = new CancellationBridge();
        operation.onCancellation(cancellationBridge::requestCancellation);
        Publication publication = new Publication(activation, lifecycle, operation);

        try {
            cancellationBridge.install(backendInvocation.start(publication));
        } catch (RuntimeException backendFailure) {
            failUncommitted(operation, activation);
        }
        return operation.future();
    }

    public ProtosFutureValue createPrivateDirectory(
            ProtosActivation activation, ProtosPathValue path, Profile parent) {
        requireDomain(activation);
        ProtosPathComponents captured = new ProtosPathComponents(path.components());
        return invoke(activation, publication -> privateDirectoryBackend.create(
                captured, parent, publication.privateDirectory()));
    }

    public ProtosFutureValue commit(
            ProtosActivation activation, StagingBinding binding, ProtosPathValue source,
            Profile selected, ProtosPathValue target, Profile original) {
        requireDomain(activation);
        ProtosPathComponents from = new ProtosPathComponents(source.components());
        ProtosPathComponents to = new ProtosPathComponents(target.components());
        return invoke(activation, publication -> commitBackend.commit(
                binding, from, selected, to, original, publication.mutation()));
    }

    public ProtosFutureValue removeOwned(
            ProtosActivation activation, ProtosPathValue path, Profile selected,
            ProtosPathValue parent, Profile parentProfile) {
        requireDomain(activation);
        ProtosPathComponents entry = new ProtosPathComponents(path.components());
        ProtosPathComponents directory = new ProtosPathComponents(parent.components());
        return invoke(activation, publication -> removeOwnedBackend.remove(
                entry, selected, directory, parentProfile, publication.mutation()));
    }

    /** The operation-private outcome publication shared by every namespace operation kind. */
    private final class Publication {
        private final ProtosActivation activation;
        private final ProtosIoLifecycle lifecycle;
        private final ProtosIoOperation operation;
        private final OwnerDelivery delivery;

        Publication(
                ProtosActivation activation,
                ProtosIoLifecycle lifecycle,
                ProtosIoOperation operation) {
            this.activation = activation;
            this.lifecycle = lifecycle;
            this.operation = operation;
            this.delivery = new OwnerDelivery(operation);
        }

        MutationCompletion mutation() {
            return new MutationCompletion() {
                @Override
                public boolean commitPortableEffect(NamespaceEffect effect) {
                    Objects.requireNonNull(effect, "effect");
                    return commitEffect(
                            () -> {
                                effect.run();
                                return filesystemCapability;
                            });
                }

                @Override
                public void succeeded() {
                    delivery.deliver(
                            () -> {
                                synchronized (lifecycle) {
                                    if (operation.terminal()) {
                                        return false;
                                    }
                                    if (!operation.committed() && !operation.commit()) {
                                        return false;
                                    }
                                }
                                return operation.resolve(filesystemCapability);
                            });
                }

                @Override
                public void failed() {
                    delivery.deliver(() -> failUncommitted(operation, activation));
                }
            };
        }

        DirectoryCreationCompletion directoryCreation() {
            return new DirectoryCreationCompletion() {
                @Override
                public boolean commitDirectoryCreation(DirectoryCreationEffect effect) {
                    Objects.requireNonNull(effect, "effect");
                    // An occupied name settles the operation without any namespace effect.
                    return commitEffect(() -> effect.create() ? Boolean.TRUE : Boolean.FALSE);
                }

                @Override
                public void failed() {
                    delivery.deliver(() -> failUncommitted(operation, activation));
                }
            };
        }

        PrivateDirectoryCompletion privateDirectory() {
            return new PrivateDirectoryCompletion() {
                @Override
                public boolean commitDirectoryCreation(PrivateDirectoryEffect effect) {
                    return commitEffect(effect::create,
                            result -> privateDirectoryMaterializer.apply((PrivateDirectoryResult) result));
                }

                @Override
                public void failed() {
                    delivery.deliver(() -> failUncommitted(operation, activation));
                }
            };
        }

        /**
         * Runs one effect and its commitment as one cancellation cutover, then publishes the
         * produced value (or an uncommitted {@code IOError} when the effect threw).
         */
        private boolean commitEffect(CommittedResult effect) {
            return commitEffect(effect, Function.identity());
        }

        private boolean commitEffect(CommittedResult effect, Function<Object, Object> materialize) {
            boolean committed;
            Object result = null;
            /*
             * The effect runs on the backend's thread (for I156 the restricted grant worker) under
             * this operation-private lifecycle monitor; only the guest outcome is delivered to the
             * owning Actor afterwards.
             */
            synchronized (lifecycle) {
                if (operation.terminal() || operation.committed()) {
                    return false;
                }
                try {
                    result = Objects.requireNonNull(effect.run(), "committed result");
                    committed = true;
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    committed = false;
                }

                /*
                 * Cancellation uses this same lifecycle monitor. Because this lifecycle is private
                 * to this operation and never enters a close lifecycle, a successful effect cannot
                 * lose the immediately following commit.
                 */
                if (committed && !operation.commit()) {
                    throw new AssertionError(
                            "namespace effect completed without a commit cutover");
                }
                if (!ProtosHostCompletionThread.isCurrent()) {
                    // Direct publication stays under the commitment monitor, so a racing
                    // cancellation observes the terminal outcome.
                    if (committed) {
                        if (!operation.resolve(materialize.apply(result))) {
                            throw new AssertionError(
                                    "committed namespace effect did not resolve its Future");
                        }
                    } else {
                        failUncommitted(operation, activation);
                    }
                    return committed;
                }
            }
            if (committed) {
                // A committed operation can only resolve; late cancellation cannot win.
                Object published = result;
                delivery.deliver(() -> operation.resolve(materialize.apply(published)));
            } else {
                delivery.deliver(() -> failUncommitted(operation, activation));
            }
            return committed;
        }
    }

    private boolean failUncommitted(ProtosIoOperation operation, ProtosActivation activation) {
        return !operation.terminal() && operation.fail(ioError(activation));
    }

    /**
     * Publishes an outcome directly, unless it arrives on a marked host completion thread (the I156
     * Filesystem grant driver); then it runs as a targeted completion of the operation's Future in
     * the owning Actor, so no guest Error or Future resolution is produced on that host thread. A
     * delivery refused by a terminating owner is dropped: that Actor's termination already settles
     * its operations.
     */
    private final class OwnerDelivery {
        private final ProtosIoOperation operation;

        OwnerDelivery(ProtosIoOperation operation) {
            this.operation = operation;
        }

        void deliver(BooleanSupplier publication) {
            if (!ProtosHostCompletionThread.isCurrent()) {
                publication.getAsBoolean();
                return;
            }
            try {
                domain.enqueueTargetedFutureCompletionForRuntime(operation.future(), publication);
            } catch (IllegalStateException ownerTerminating) {
                // Host-only drop; no guest execution is attempted for a terminating owner.
            }
        }
    }

    private ProtosObjectValue ioError(ProtosActivation activation) {
        return ProtosCoreErrors.newOccurrence(
                activation, ProtosCoreErrors.StandardError.I_O_ERROR);
    }

    private void requireDomain(ProtosActivation activation) {
        if (activation.executionDomain() != domain) {
            throw new IllegalArgumentException(
                    "Filesystem namespace-mutation flow belongs to another Actor domain");
        }
    }

    private ProtosFutureValue failedFuture(
            ProtosActivation activation, ProtosCoreErrors.StandardError error) {
        ProtosFutureValue future = new ProtosFutureValue(futurePrototype, domain);
        future.fail(ProtosCoreErrors.newOccurrence(activation, error));
        return future;
    }

    /** Handles cancellation racing backend registration without losing the cancellation request. */
    private static final class CancellationBridge {
        private Cancellation cancellation;
        private boolean cancellationRequested;

        void requestCancellation() {
            Cancellation toCancel;
            synchronized (this) {
                cancellationRequested = true;
                toCancel = cancellation;
            }
            if (toCancel != null) {
                toCancel.cancel();
            }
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
