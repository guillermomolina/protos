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
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFileValue;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPathValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * I016-D1 / I021-A / I024-B host/resource bridge for one provisioned Filesystem authority
 * capability.
 *
 * <p>The returned object is deliberately not installed in the Core prelude and there is no Protos
 * constructor for it. Process/bootstrap policy may provision zero or more capabilities later under
 * I017.
 *
 * <p>The backend is bound to one authority capability. For every accepted open it owns complete
 * race-safe path resolution and confinement, including parent traversal, symlink/reparse/alias/mount
 * indirection and concurrent namespace changes. If confinement inside that capability cannot be
 * established, the backend must fail instead of using uncertain authority. It also owns race-free
 * existing/create/createNew selection, empty-file creation, failure-atomic truncate-on-open, and
 * acquisition of a stable selected resource that later File operations do not re-resolve by Path.
 *
 * <p>Any create/truncate effect crosses the portable open commitment handshake immediately before
 * the effect becomes observable. I021 namespace replacement/removal instead uses the dedicated
 * per-operation atomic effect/commit cutover so cancellation cannot split a successful namespace
 * transition from its Future outcome. I024-B reuses the host-neutral tree-observation flow for
 * {@code entries}. D171 retired the public {@code captureTree} selector: host/runtime custody
 * (PLAT012) captures trees internally, and captured backends are structurally adapted as read-only
 * Filesystem authorities that never acquire a public {@code close} or capture surface.
 * File capability descriptors must exactly match the captured read/write authority; optional
 * seek/size/truncate/sync surfaces may be advertised only when the selected backend resource
 * implements their complete standard contracts.
 */
public final class ProtosStandardFilesystemProtocol {
    private ProtosStandardFilesystemProtocol() {}

    public interface OpenCompletion {
        boolean commitPortableEffect();

        /**
         * I156 native effect commitment: runs one indivisible creation/truncation effect inside
         * the open's commitment boundary; see {@link
         * ProtosFilesystemOpenFlow.OpenCompletion#commitPortableEffect(
         * ProtosFilesystemOpenFlow.OpenEffect)}. Existing backends keep using {@link
         * #commitPortableEffect()}.
         */
        default ProtosFilesystemOpenFlow.EffectOutcome commitPortableEffect(
                ProtosFilesystemOpenFlow.OpenEffect effect) {
            throw new UnsupportedOperationException(
                    "this open completion has no native effect commitment boundary");
        }

        void succeeded(
                ProtosFileFlow.Resource resource,
                ProtosFileFlow.Capabilities capabilities,
                Runnable releaseIfUntransferred);

        void failed();
    }

    /**
     * Internal backend marker for one completed immutable captured tree.
     *
     * <p>This is implementation machinery, not a Protos-visible Directory or resource-lifetime
     * family. Materialization wraps it as a structurally read-only standard Filesystem: mutation
     * never delegates and write/create/truncate opens fail before this backend is exercised.
     */
    public interface CapturedBackend extends Backend {
        /**
         * Host-only immutable read of one exact regular resource (PLAT012).
         *
         * <p>This projection needs no Activation, Filesystem capability, Process, Actor or
         * Context, never follows links and never exposes backing representation. Each call
         * returns a fresh detached copy and holds no shared cursor, so independent reads may
         * proceed concurrently. A backend without host read support fails closed.
         *
         * @throws IOException when the backing is released or the name does not denote an exact
         *     captured regular resource
         */
        default byte[] readRegularResource(ProtosPackageResourceName name) throws IOException {
            Objects.requireNonNull(name, "name");
            throw new IOException("captured backend has no host-only resource read projection");
        }
    }

    @FunctionalInterface
    public interface Backend {
        /** Actual writable namespace/resource authority, independent of library support. */
        default boolean writableAuthority() {
            return false;
        }

        /** All private publication operations plus explicit host assurance for this exact grant. */
        default boolean supportsPublication() {
            return false;
        }

        default ProtosFilesystemTreeObservationFlow.Cancellation pathProfile(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.ProfileCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemNamespaceMutationFlow.Cancellation createPrivateDirectory(
                ProtosPathComponents path, ProtosFilesystemTreeObservationFlow.Profile parent,
                ProtosFilesystemNamespaceMutationFlow.PrivateDirectoryCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemNamespaceMutationFlow.Cancellation commitPublication(
                ProtosFilesystemNamespaceMutationFlow.StagingBinding binding,
                ProtosPathComponents source, ProtosFilesystemTreeObservationFlow.Profile selected,
                ProtosPathComponents target, ProtosFilesystemTreeObservationFlow.Profile original,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemNamespaceMutationFlow.Cancellation removeOwned(
                ProtosPathComponents path, ProtosFilesystemTreeObservationFlow.Profile selected,
                ProtosPathComponents parent, ProtosFilesystemTreeObservationFlow.Profile parentProfile,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemOpenFlow.Cancellation openPrivateFile(
                ProtosFilesystemNamespaceMutationFlow.StagingBinding binding,
                ProtosPathComponents source, OpenCompletion completion) {
            completion.failed();
            return () -> {};
        }

        ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                OpenCompletion completion);

        default ProtosFilesystemNamespaceMutationFlow.Cancellation replace(
                ProtosPathComponents sourcePath,
                ProtosPathComponents targetPath,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemNamespaceMutationFlow.Cancellation remove(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
            completion.failed();
            return () -> {};
        }

        default ProtosFilesystemTreeObservationFlow.Cancellation entries(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
            completion.failed();
            return () -> {};
        }

        /** Exclusive creation of one directory for the {@code std:io/files} library. */
        default ProtosFilesystemNamespaceMutationFlow.Cancellation createDirectory(
                ProtosPathComponents path,
                ProtosFilesystemNamespaceMutationFlow.DirectoryCreationCompletion completion) {
            completion.failed();
            return () -> {};
        }

        /** No-follow metadata of one exact entry for the {@code std:io/files} library. */
        default ProtosFilesystemTreeObservationFlow.Cancellation metadata(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
            completion.failed();
            return () -> {};
        }

        /**
         * Which stronger {@code std:io/files} contracts this backend itself implements. Nothing is
         * inferred: a backend that does not declare support gets none.
         */
        default LibrarySupport librarySupport() {
            return LibrarySupport.NONE;
        }
    }

    /**
     * Internal recognition of a backend able to satisfy the stronger {@code std:io/files}
     * operation contracts. It is not a guest permission flag or a new authority model.
     */
    public enum LibrarySupport {
        /** Only the existing Core Filesystem operations. */
        NONE,
        /** Confined no-follow metadata, strict existing-file reads and entry observation. */
        STRICT_READS,
        /** Strict reads plus exclusive directory/file creation and confined removal. */
        MUTATIONS
    }

    /** Private bootstrap member of the {@code std:io/files} library bridge. */
    public static final String LIBRARY_BRIDGE_SLOT = "_filesystemLibraryBridge";

    /** Private bootstrap-local anchor of the Core Filesystem open bridge (D241-B). */
    public static final String OPEN_BRIDGE_SLOT = "_coreFilesystemOpenBridge";

    private enum Operation {
        REPLACE(ProtosBuiltinDeclaration.FILESYSTEM_REPLACE),
        REMOVE(ProtosBuiltinDeclaration.FILESYSTEM_REMOVE),
        ENTRIES(ProtosBuiltinDeclaration.FILESYSTEM_ENTRIES);

        private final ProtosBuiltinDeclaration declaration;

        Operation(ProtosBuiltinDeclaration declaration) {
            this.declaration = declaration;
        }
    }

    public static ProtosObjectValue createCapability(
            ProtosObjectValue bytesPrototype,
            ProtosActivation constructionActivation,
            Backend backend) {
        ProtosFilesystemValue filesystem = new ProtosFilesystemValue();
        installOperations(filesystem, bytesPrototype, constructionActivation, backend);
        return filesystem;
    }

    /**
     * Installs the standard operations on an already-allocated, still-empty Filesystem marker.
     *
     * <p>Used when the marker must exist before the Actor domain that owns its operations, such as
     * a default Filesystem handed to a Process before its RootActor's bootstrap activation exists.
     * The caller must install the operations before any guest code can reach the marker.
     */
    static void installOperations(
            ProtosFilesystemValue filesystem,
            ProtosObjectValue bytesPrototype,
            ProtosActivation constructionActivation,
            Backend backend) {
        Objects.requireNonNull(filesystem, "filesystem");
        Objects.requireNonNull(bytesPrototype, "bytesPrototype");
        Objects.requireNonNull(constructionActivation, "constructionActivation");
        Objects.requireNonNull(backend, "backend");

        ProtosFilesystemOpenFlow flow =
                new ProtosFilesystemOpenFlow(
                        filesystem,
                        constructionActivation,
                        (path, options, completion) ->
                                backend.open(
                                        path,
                                        options,
                                        openCompletion(bytesPrototype, constructionActivation,
                                                options, completion)),
                        (binding, source, completion) -> backend.openPrivateFile(
                                binding, source, openCompletion(bytesPrototype, constructionActivation,
                                        ProtosFilesystemOpenOptions.capture(exclusiveWriteOptions()), completion)));

        ProtosFilesystemNamespaceMutationFlow namespaceMutationFlow =
                new ProtosFilesystemNamespaceMutationFlow(
                        filesystem,
                        constructionActivation,
                        backend::replace,
                        backend::remove,
                        backend::createDirectory,
                        backend::createPrivateDirectory,
                        result -> {
                            ProtosObjectValue value = new ProtosObjectValue(ProtosObjectValue.rootObject());
                            value.createLocalSlot("created", result.created());
                            value.createLocalSlot("profile", result.profile() == null
                                    ? com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE
                                    : materializeProfile(result.profile()));
                            return value.freeze();
                        },
                        backend::commitPublication,
                        backend::removeOwned);

        ProtosFilesystemTreeObservationFlow treeObservationFlow =
                new ProtosFilesystemTreeObservationFlow(
                        filesystem,
                        constructionActivation,
                        backend::entries,
                        entries -> materializeEntries(constructionActivation, entries),
                        backend::metadata,
                        metadata -> materializeMetadata(constructionActivation, metadata),
                        backend::pathProfile,
                        ProtosStandardFilesystemProtocol::materializeProfile);

        // D241-B: the public open is the Prelude-retained source Closure bound to this one
        // capability; the private Core bridge reaches this capability's own flow only.
        ProtosClosureValue openMethod =
                constructionActivation
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Filesystem capability construction requires a Core prelude"))
                        .filesystemOpenMethodForRuntime();
        filesystem.bindOpenFlowForRuntime(flow);
        LibrarySupport support = Objects.requireNonNull(backend.librarySupport(), "support");
        filesystem.bindLibraryForRuntime(
                new ProtosFilesystemValue.LibraryBinding(
                        namespaceMutationFlow,
                        treeObservationFlow,
                        support != LibrarySupport.NONE,
                        support == LibrarySupport.MUTATIONS,
                        backend.writableAuthority(),
                        backend.supportsPublication(),
                        backend));

        filesystem.createLocalSlot("open", openMethod.bindMethod(filesystem, filesystem));
        filesystem.createLocalSlot(
                "replace",
                operationClosure(
                        filesystem,
                        namespaceMutationFlow,
                        treeObservationFlow,
                        Operation.REPLACE));
        filesystem.createLocalSlot(
                "remove",
                operationClosure(
                        filesystem,
                        namespaceMutationFlow,
                        treeObservationFlow,
                        Operation.REMOVE));
        filesystem.createLocalSlot(
                "entries",
                operationClosure(
                        filesystem,
                        namespaceMutationFlow,
                        treeObservationFlow,
                        Operation.ENTRIES));
    }

    /** Host-internal rematerialization of one captured backend in a chosen Actor domain. */
    static ProtosFilesystemValue createCapturedCapability(
            ProtosActivation constructionActivation, CapturedBackend capturedBackend) {
        Objects.requireNonNull(constructionActivation, "constructionActivation");
        Objects.requireNonNull(capturedBackend, "capturedBackend");
        ProtosPrelude prelude =
                constructionActivation
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "captured Filesystem materialization requires a Core prelude"));
        return (ProtosFilesystemValue)
                createCapability(
                        prelude.bytesPrototypeForRuntime(),
                        constructionActivation,
                        readOnlyCapturedBackend(capturedBackend));
    }

    /**
     * Creates the frozen private Core Filesystem open bridge (D241-B).
     *
     * <p>The bridge is a bootstrap-local lexical anchor of the source-backed {@code open} method,
     * never a Prelude binding, module member or capability slot. Its single internal operation
     * {@code open(receiver, path, options)} admits only a genuine host-provisioned Filesystem
     * capability whose open flow was installed, and delegates to that capability's own flow, which
     * keeps its Actor-domain check and remains the single validator of the internal option tuple.
     * Knowing the bridge or copying the method therefore confers no Filesystem authority.
     */
    public static ProtosObjectValue createOpenBridge() {
        ProtosObjectValue bridge = new ProtosObjectValue(ProtosObjectValue.rootObject());
        bridge.createLocalSlot(
                "open",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_FILESYSTEM_PROTOCOL_OPEN,
                        (activation, arguments) -> {
                            if (activation.receiver() != bridge
                                    || arguments.size() != 3
                                    || !(arguments.get(0) instanceof ProtosFilesystemValue filesystem)) {
                                return invalid(activation);
                            }
                            ProtosFilesystemOpenFlow openFlow = filesystem.openFlowForRuntime();
                            if (openFlow == null) {
                                return invalid(activation);
                            }
                            return openFlow.open(activation, arguments.get(1), arguments.get(2));
                        }));
        return bridge.freeze();
    }

    /** Operations of the private {@code std:io/files} library bridge. */
    private static OpenCompletion openCompletion(
            ProtosObjectValue bytesPrototype, ProtosActivation constructionActivation,
            ProtosFilesystemOpenOptions options, ProtosFilesystemOpenFlow.OpenCompletion completion) {
        return new OpenCompletion() {
            @Override
            public boolean commitPortableEffect() {
                return completion.commitPortableEffect();
            }

            @Override
            public ProtosFilesystemOpenFlow.EffectOutcome commitPortableEffect(
                    ProtosFilesystemOpenFlow.OpenEffect effect) {
                return completion.commitPortableEffect(effect);
            }

            @Override
            public void succeeded(ProtosFileFlow.Resource resource,
                    ProtosFileFlow.Capabilities capabilities, Runnable releaseIfUntransferred) {
                materialize(bytesPrototype, constructionActivation, options, resource,
                        capabilities, releaseIfUntransferred, completion);
            }

            @Override
            public void failed() {
                completion.failed();
            }
        };
    }

    /** Operations of the private {@code std:io/files} library bridge. */
    private enum LibraryOperation {
        SUPPORT(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_SUPPORT),
        IS_PATH(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_IS_PATH),
        METADATA(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_METADATA),
        ENTRIES(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_ENTRIES),
        OPEN_EXISTING(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_OPEN_EXISTING),
        CREATE_DIRECTORY(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_CREATE_DIRECTORY),
        OPEN_NEW(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_OPEN_NEW),
        REMOVE(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_REMOVE),
        IS_ENTROPY(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_IS_ENTROPY),
        IS_FILE_CAPABILITY(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_IS_FILE_CAPABILITY),
        SET_TIMES(5, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_SET_TIMES),
        IS_WRITABLE_FILESYSTEM(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_IS_WRITABLE_FILESYSTEM),
        SUPPORTS_PUBLICATION(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_SUPPORTS_PUBLICATION),
        PATH_PROFILE(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_PATH_PROFILE),
        CREATE_PRIVATE_DIRECTORY(3, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_CREATE_PRIVATE_DIRECTORY),
        OPEN_PRIVATE_FILE(6, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_OPEN_PRIVATE_FILE),
        OPEN_WRITABLE_EXISTING(2, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_OPEN_WRITABLE_EXISTING),
        FILE_PROFILE(1, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_FILE_PROFILE),
        SET_STAGED_MODE(8, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_SET_STAGED_MODE),
        COMMIT(9, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_COMMIT),
        REMOVE_OWNED(5, ProtosBuiltinDeclaration.FILESYSTEM_LIBRARY_REMOVE_OWNED);

        private final ProtosBuiltinDeclaration declaration;

        private final int arity;

        LibraryOperation(int arity, ProtosBuiltinDeclaration declaration) {
            this.arity = arity;
            this.declaration = declaration;
        }
    }

    /**
     * Creates the frozen private {@code std:io/files} library bridge.
     *
     * <p>Like {@link #createOpenBridge()}, it is a lexical anchor captured once by the library
     * module, never a Prelude binding, public module member or capability slot, and it confers no
     * authority. Filesystem operations admit only a genuine capability whose library binding
     * was installed and refuse unsupported providers before reaching their Actor-local flows.
     * File timestamp operations use the exact installed File flow; Entropy recognition only
     * authenticates an explicitly supplied grant. Library policy stays in Protos source:
     *
     * <ul>
     *   <li>{@code support(filesystem)}: {@code -1} for a non-capability, {@code 0} for Core
     *       operations only, {@code 1} for strict reads, {@code 2} for strict reads and
     *       mutations;
     *   <li>{@code isPath(value)}: whether {@code value} is a genuine Path;
     *   <li>{@code metadata}, {@code entries}, {@code openExisting} (strict reads);
     *   <li>{@code createDirectory}, {@code openNew}, {@code remove} (mutations);
     *   <li>{@code isEntropy(value)}: whether {@code value} is an authentic Entropy grant of the
     *       current Process and RootActor; it acquires no entropy and confers no authority;
     *   <li>{@code isFileCapability(value)}: whether {@code value} is a genuine File with its
     *       installed File flow;
     *   <li>{@code setTimes(file, accessedSeconds, accessedNanoseconds, modifiedSeconds,
     *       modifiedNanoseconds)}: one ordered descriptor-based timestamp mutation through that
     *       File's own installed flow, never through a guest-overridable File slot.
     * </ul>
     */
    public static ProtosObjectValue createLibraryBridge() {
        ProtosObjectValue bridge = new ProtosObjectValue(ProtosObjectValue.rootObject());
        for (LibraryOperation operation : LibraryOperation.values()) {
            bridge.createLocalSlot(
                    librarySelector(operation),
                    ProtosClosureValue.nativeClosure(
                            operation.declaration,
                            (activation, arguments) -> {
                                if (activation.receiver() != bridge
                                        || arguments.size() != operation.arity) {
                                    return invalid(activation);
                                }
                                return libraryOperation(activation, operation, arguments);
                            }));
        }
        return bridge.freeze();
    }

    private static String librarySelector(LibraryOperation operation) {
        return switch (operation) {
            case SUPPORT -> "support";
            case IS_PATH -> "isPath";
            case METADATA -> "metadata";
            case ENTRIES -> "entries";
            case OPEN_EXISTING -> "openExisting";
            case CREATE_DIRECTORY -> "createDirectory";
            case OPEN_NEW -> "openNew";
            case REMOVE -> "remove";
            case IS_ENTROPY -> "isEntropy";
            case IS_FILE_CAPABILITY -> "isFileCapability";
            case SET_TIMES -> "setTimes";
            case IS_WRITABLE_FILESYSTEM -> "isWritableFilesystem";
            case SUPPORTS_PUBLICATION -> "supportsPublication";
            case PATH_PROFILE -> "pathProfile";
            case CREATE_PRIVATE_DIRECTORY -> "createPrivateDirectory";
            case OPEN_PRIVATE_FILE -> "openPrivateFile";
            case OPEN_WRITABLE_EXISTING -> "openWritableExisting";
            case FILE_PROFILE -> "fileProfile";
            case SET_STAGED_MODE -> "setStagedMode";
            case COMMIT -> "commit";
            case REMOVE_OWNED -> "removeOwned";
        };
    }

    private static Object libraryOperation(
            ProtosActivation activation, LibraryOperation operation, List<?> arguments) {
        switch (operation) {
            case IS_PATH -> {
                return arguments.get(0) instanceof ProtosPathValue;
            }
            case IS_ENTROPY -> {
                return ProtosEntropyHostFacility.isAuthenticForRuntime(
                        activation, arguments.get(0));
            }
            case IS_FILE_CAPABILITY -> {
                return arguments.get(0) instanceof ProtosFileValue file
                        && file.flowForRuntime() != null;
            }
            case SET_TIMES -> {
                return setTimes(activation, arguments);
            }
            case FILE_PROFILE -> {
                if (!(arguments.get(0) instanceof ProtosFileValue file)
                        || file.flowForRuntime() == null
                        || !file.flowForRuntime().isOwnedBy(activation)) {
                    return invalid(activation);
                }
                return file.flowForRuntime().profile(activation,
                        ProtosStandardFilesystemProtocol::materializeProfile);
            }
            default -> {
                // Filesystem operations follow.
            }
        }
        ProtosFilesystemValue.LibraryBinding binding =
                arguments.get(0) instanceof ProtosFilesystemValue filesystem
                        ? filesystem.libraryBindingForRuntime()
                        : null;
        ProtosFilesystemOpenFlow openFlow =
                arguments.get(0) instanceof ProtosFilesystemValue filesystem
                        ? filesystem.openFlowForRuntime()
                        : null;
        if (operation == LibraryOperation.SUPPORT) {
            if (binding == null || openFlow == null) {
                return -1L;
            }
            return binding.mutations() ? 2L : binding.strictReads() ? 1L : 0L;
        }
        if (operation == LibraryOperation.IS_WRITABLE_FILESYSTEM
                || operation == LibraryOperation.SUPPORTS_PUBLICATION) {
            return binding != null && openFlow != null && openFlow.isOwnedBy(activation)
                    && (operation == LibraryOperation.IS_WRITABLE_FILESYSTEM
                            ? binding.writableAuthority() : binding.supportsPublication());
        }
        if (binding == null || openFlow == null) {
            return invalid(activation);
        }
        if (!openFlow.isOwnedBy(activation)) {
            return invalid(activation);
        }
        if (operation == LibraryOperation.PATH_PROFILE
                || operation == LibraryOperation.CREATE_PRIVATE_DIRECTORY
                || operation == LibraryOperation.OPEN_PRIVATE_FILE
                || operation == LibraryOperation.OPEN_WRITABLE_EXISTING
                || operation == LibraryOperation.SET_STAGED_MODE
                || operation == LibraryOperation.COMMIT
                || operation == LibraryOperation.REMOVE_OWNED) {
            if (!binding.supportsPublication()) {
                return unsupported(activation);
            }
            try {
                return publicationOperation(activation, operation, arguments, binding, openFlow);
            } catch (IllegalArgumentException invalidProfile) {
                return invalid(activation);
            }
        }
        boolean mutation =
                operation == LibraryOperation.CREATE_DIRECTORY
                        || operation == LibraryOperation.OPEN_NEW
                        || operation == LibraryOperation.REMOVE;
        if (!binding.strictReads() || (mutation && !binding.mutations())) {
            return unsupported(activation);
        }
        Object path = arguments.get(1);
        return switch (operation) {
            case METADATA -> binding.observationFlow().metadata(activation, path);
            case ENTRIES -> binding.observationFlow().entries(activation, path);
            // The default option tuple is exactly read, existing, no truncation.
            case OPEN_EXISTING -> openFlow.open(activation, path);
            case CREATE_DIRECTORY -> binding.namespaceFlow().createDirectory(activation, path);
            case OPEN_NEW -> openFlow.open(activation, path, exclusiveWriteOptions());
            case REMOVE -> binding.namespaceFlow().remove(activation, path);
            case SUPPORT, IS_PATH, IS_ENTROPY, IS_FILE_CAPABILITY, SET_TIMES ->
                    throw new AssertionError(operation);
            default -> throw new AssertionError(operation);
        };
    }

    private static Object publicationOperation(ProtosActivation activation, LibraryOperation operation,
            List<?> arguments, ProtosFilesystemValue.LibraryBinding binding,
            ProtosFilesystemOpenFlow openFlow) {
        ProtosPathValue path = pathArgument(arguments.get(1));
        return switch (operation) {
            case PATH_PROFILE -> binding.observationFlow().profile(activation, path);
            case CREATE_PRIVATE_DIRECTORY -> binding.namespaceFlow().createPrivateDirectory(
                    activation, path, captureProfile(arguments.get(2)));
            case OPEN_WRITABLE_EXISTING -> openFlow.open(activation, path, writableExistingOptions());
            case OPEN_PRIVATE_FILE -> openFlow.openPrivateFile(activation,
                    pathArgument(arguments.get(3)), stagingBinding(arguments, 1, 2, 4, 5),
                    ProtosFilesystemOpenOptions.capture(exclusiveWriteOptions()));
            case SET_STAGED_MODE -> {
                if (!(arguments.get(3) instanceof ProtosFileValue file)
                        || file.flowForRuntime() == null || !(arguments.get(5) instanceof Long mode)) {
                    yield invalid(activation);
                }
                yield file.flowForRuntime().setStagedMode(activation, binding.backendIdentity(),
                        stagingBinding(arguments, 1, 2, 6, 7), captureProfile(arguments.get(4)), mode);
            }
            case COMMIT -> binding.namespaceFlow().commit(activation,
                    stagingBinding(arguments, 1, 2, 7, 8), pathArgument(arguments.get(3)),
                    captureProfile(arguments.get(4)), pathArgument(arguments.get(5)),
                    arguments.get(6) == com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE
                            ? null : captureProfile(arguments.get(6)));
            case REMOVE_OWNED -> binding.namespaceFlow().removeOwned(activation, path,
                    captureProfile(arguments.get(2)), pathArgument(arguments.get(3)),
                    captureProfile(arguments.get(4)));
            default -> throw new AssertionError(operation);
        };
    }

    private static ProtosFilesystemNamespaceMutationFlow.StagingBinding stagingBinding(
            List<?> arguments, int directory, int profile, int parent, int parentProfile) {
        return new ProtosFilesystemNamespaceMutationFlow.StagingBinding(
                new ProtosPathComponents(pathArgument(arguments.get(directory)).components()),
                captureProfile(arguments.get(profile)),
                new ProtosPathComponents(pathArgument(arguments.get(parent)).components()),
                captureProfile(arguments.get(parentProfile)));
    }

    private static ProtosPathValue pathArgument(Object value) {
        if (!(value instanceof ProtosPathValue path)) {
            throw new IllegalArgumentException("publication requires a genuine Path");
        }
        return path;
    }

    /** Snapshots only ordinary local data, without guest lookup or worker-side allocation. */
    private static ProtosFilesystemTreeObservationFlow.Profile captureProfile(Object value) {
        if (value == null || value.getClass() != ProtosObjectValue.class) {
            throw new IllegalArgumentException("publication requires an ordinary profile");
        }
        java.util.Map<String, Object> slots = ((ProtosObjectValue) value).localSlotsSnapshot();
        if (!(slots.get("kind") instanceof ProtosStringValue kind)) {
            throw new IllegalArgumentException("invalid profile kind");
        }
        ProtosFilesystemTreeObservationFlow.EntryKind entryKind = switch (kind.value()) {
            case "regular" -> ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR;
            case "directory" -> ProtosFilesystemTreeObservationFlow.EntryKind.DIRECTORY;
            case "link" -> ProtosFilesystemTreeObservationFlow.EntryKind.LINK;
            case "other" -> ProtosFilesystemTreeObservationFlow.EntryKind.OTHER;
            default -> throw new IllegalArgumentException("invalid profile kind");
        };
        return new ProtosFilesystemTreeObservationFlow.Profile(entryKind,
                profileLong(slots, "device"), profileLong(slots, "inode"), profileLong(slots, "uid"),
                profileLong(slots, "gid"), profileLong(slots, "links"), profileLong(slots, "mode"),
                profileLong(slots, "size"), profileLong(slots, "effectiveUid"));
    }

    private static long profileLong(java.util.Map<String, Object> slots, String name) {
        if (!(slots.get(name) instanceof Long value)) {
            throw new IllegalArgumentException("invalid profile field: " + name);
        }
        return value;
    }

    private static ProtosObjectValue writableExistingOptions() {
        ProtosObjectValue options = new ProtosObjectValue(ProtosObjectValue.rootObject());
        options.createLocalSlot("read", Boolean.FALSE);
        options.createLocalSlot("write", Boolean.TRUE);
        options.createLocalSlot("create", Boolean.FALSE);
        options.createLocalSlot("createNew", Boolean.FALSE);
        options.createLocalSlot("truncate", Boolean.FALSE);
        return options.freeze();
    }

    /*
     * Admits only a genuine File with its installed flow and four exact native longs, then
     * delegates to that flow, which owns ordering, capability and nanosecond-range checks.
     */
    private static Object setTimes(ProtosActivation activation, List<?> arguments) {
        if (!(arguments.get(0) instanceof ProtosFileValue file)
                || !(arguments.get(1) instanceof Long accessedSeconds)
                || !(arguments.get(2) instanceof Long accessedNanoseconds)
                || !(arguments.get(3) instanceof Long modifiedSeconds)
                || !(arguments.get(4) instanceof Long modifiedNanoseconds)) {
            return invalid(activation);
        }
        ProtosFileFlow flow = file.flowForRuntime();
        if (flow == null) {
            return invalid(activation);
        }
        return flow.setTimes(
                activation,
                accessedSeconds,
                accessedNanoseconds,
                modifiedSeconds,
                modifiedNanoseconds);
    }

    /** The ordinary option tuple of one exclusive, write-only regular-file creation. */
    private static ProtosObjectValue exclusiveWriteOptions() {
        ProtosObjectValue options = new ProtosObjectValue(ProtosObjectValue.rootObject());
        options.createLocalSlot("read", Boolean.FALSE);
        options.createLocalSlot("write", Boolean.TRUE);
        options.createLocalSlot("create", Boolean.FALSE);
        options.createLocalSlot("createNew", Boolean.TRUE);
        options.createLocalSlot("truncate", Boolean.FALSE);
        return options.freeze();
    }

    private static ProtosClosureValue operationClosure(
            ProtosObjectValue filesystem,
            ProtosFilesystemNamespaceMutationFlow namespaceMutationFlow,
            ProtosFilesystemTreeObservationFlow treeObservationFlow,
            Operation operation) {
        return ProtosClosureValue.nativeClosure(
                operation.declaration,
                (activation, arguments) -> {
                    if (activation.receiver() != filesystem) {
                        return invalid(activation);
                    }
                    return switch (operation) {
                        case REPLACE ->
                                arguments.size() == 2
                                        ? namespaceMutationFlow.replace(
                                                activation,
                                                arguments.get(0),
                                                arguments.get(1))
                                        : invalid(activation);
                        case REMOVE ->
                                arguments.size() == 1
                                        ? namespaceMutationFlow.remove(
                                                activation, arguments.get(0))
                                        : invalid(activation);
                        case ENTRIES ->
                                arguments.size() == 1
                                        ? treeObservationFlow.entries(
                                                activation, arguments.get(0))
                                        : invalid(activation);
                    };
                });
    }

    private static ProtosObjectValue materializeEntries(
            ProtosActivation constructionActivation,
            List<ProtosFilesystemTreeObservationFlow.Entry> entries) {
        Objects.requireNonNull(entries, "entries");
        ProtosPrelude prelude = constructionActivation.prelude().orElseThrow();
        ArrayList<ProtosObjectValue> descriptors = new ArrayList<>(entries.size());
        for (ProtosFilesystemTreeObservationFlow.Entry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            ProtosObjectValue descriptor =
                    new ProtosObjectValue(ProtosObjectValue.rootObject());
            descriptor.createLocalSlot("name", new ProtosStringValue(entry.name()));
            descriptor.createLocalSlot("kind", new ProtosStringValue(semanticKind(entry.kind())));
            descriptor.freeze();
            descriptors.add(descriptor);
        }
        return prelude.newArray(descriptors);
    }

    /**
     * Owner-side raw metadata: an empty Array for proven absence, otherwise {@code kind, size,
     * modifiedSeconds, modifiedNanoseconds, accessedSeconds, accessedNanoseconds} with {@code
     * false} marking an unavailable field. The library composes the public record.
     */
    private static ProtosObjectValue materializeMetadata(
            ProtosActivation constructionActivation,
            ProtosFilesystemTreeObservationFlow.Metadata metadata) {
        ProtosPrelude prelude = constructionActivation.prelude().orElseThrow();
        if (metadata == null) {
            return prelude.newArray(List.of());
        }
        return prelude.newArray(
                List.of(
                        new ProtosStringValue(semanticKind(metadata.kind())),
                        orFalse(metadata.size()),
                        orFalse(metadata.modifiedSeconds()),
                        orFalse(metadata.modifiedNanoseconds()),
                        orFalse(metadata.accessedSeconds()),
                        orFalse(metadata.accessedNanoseconds())));
    }

    private static Object orFalse(Long value) {
        return value == null ? Boolean.FALSE : value;
    }

    private static ProtosObjectValue materializeProfile(
            ProtosFilesystemTreeObservationFlow.Profile profile) {
        ProtosObjectValue result = new ProtosObjectValue(ProtosObjectValue.rootObject());
        result.createLocalSlot("kind", new ProtosStringValue(semanticKind(profile.kind())));
        result.createLocalSlot("device", profile.device());
        result.createLocalSlot("inode", profile.inode());
        result.createLocalSlot("uid", profile.uid());
        result.createLocalSlot("gid", profile.gid());
        result.createLocalSlot("links", profile.links());
        result.createLocalSlot("mode", profile.mode());
        result.createLocalSlot("size", profile.size());
        result.createLocalSlot("effectiveUid", profile.effectiveUid());
        return result.freeze();
    }

    private static String semanticKind(ProtosFilesystemTreeObservationFlow.EntryKind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case REGULAR -> "regular";
            case DIRECTORY -> "directory";
            case LINK -> "link";
            case OTHER -> "other";
        };
    }

    private static Backend readOnlyCapturedBackend(CapturedBackend capturedBackend) {
        Objects.requireNonNull(capturedBackend, "capturedBackend");
        return new Backend() {
            @Override
            public ProtosFilesystemOpenFlow.Cancellation open(
                    ProtosPathComponents path,
                    ProtosFilesystemOpenOptions options,
                    OpenCompletion completion) {
                if (!readOnlyExisting(options)) {
                    completion.failed();
                    return () -> {};
                }
                return capturedBackend.open(path, options, completion);
            }

            @Override
            public ProtosFilesystemTreeObservationFlow.Cancellation entries(
                    ProtosPathComponents path,
                    ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
                return capturedBackend.entries(path, completion);
            }

            @Override
            public ProtosFilesystemTreeObservationFlow.Cancellation metadata(
                    ProtosPathComponents path,
                    ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
                return capturedBackend.metadata(path, completion);
            }

            /** A captured tree never gains mutations, whatever its backend declares. */
            @Override
            public LibrarySupport librarySupport() {
                return capturedBackend.librarySupport() == LibrarySupport.NONE
                        ? LibrarySupport.NONE
                        : LibrarySupport.STRICT_READS;
            }
        };
    }

    private static boolean readOnlyExisting(ProtosFilesystemOpenOptions options) {
        Objects.requireNonNull(options, "options");
        return options.readAccess()
                && !options.writeAccess()
                && options.creation() == ProtosFilesystemOpenOptions.Creation.EXISTING
                && !options.truncateInitialContent();
    }

    private static void materialize(
            ProtosObjectValue bytesPrototype,
            ProtosActivation constructionActivation,
            ProtosFilesystemOpenOptions options,
            ProtosFileFlow.Resource resource,
            ProtosFileFlow.Capabilities capabilities,
            Runnable releaseIfUntransferred,
            ProtosFilesystemOpenFlow.OpenCompletion completion) {
        try {
            Objects.requireNonNull(resource, "resource");
            Objects.requireNonNull(capabilities, "capabilities");
            Objects.requireNonNull(releaseIfUntransferred, "releaseIfUntransferred");

            if (capabilities.readable() != options.readAccess()
                    || capabilities.writable() != options.writeAccess()) {
                throw new IllegalArgumentException(
                        "backend File capability shape does not match captured open authority");
            }

        } catch (RuntimeException invalidBackendDescriptor) {
            releaseSafely(releaseIfUntransferred);
            completion.failed();
            return;
        }
        // I094: only inert backend custody crosses here; the guest File is constructed by the
        // open flow inside the owning Actor execution.
        completion.acquired(
                () ->
                        ProtosStandardFileProtocol.create(
                                bytesPrototype, constructionActivation, resource, capabilities),
                releaseIfUntransferred);
    }

    private static void releaseSafely(Runnable release) {
        if (release == null) {
            return;
        }
        try {
            release.run();
        } catch (RuntimeException ignored) {
            // Invalid backend descriptors are never exposed as standard Files.
        }
    }

    private static ProtosFutureValue unsupported(ProtosActivation activation) {
        ProtosFutureValue future =
                new ProtosFutureValue(
                        activation.prelude().orElseThrow().futurePrototype(),
                        activation.executionDomain());
        future.fail(
                ProtosCoreErrors.newOccurrence(
                        activation, ProtosCoreErrors.StandardError.I_O_ERROR));
        return future;
    }

    private static ProtosFutureValue invalid(ProtosActivation activation) {
        ProtosFutureValue future =
                new ProtosFutureValue(
                        activation.prelude().orElseThrow().futurePrototype(),
                        activation.executionDomain());
        future.fail(
                ProtosCoreErrors.newOccurrence(
                        activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT));
        return future;
    }
}
