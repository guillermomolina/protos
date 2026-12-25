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

import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.graalvm.polyglot.io.FileSystem;

/**
 * Ordinary controlled-namespace Filesystem custody ({@code FILESYSTEM.md} §20.1, §20.5) over one
 * explicitly host-authorized directory of one standard Polyglot provider.
 *
 * <p>Three host routes provision it. Two have independent custody: the read-only fixture route
 * ({@link ProtosNioReadOnlyTreeFilesystemBackend#authorizeOrdinaryReadOnly}), backed by the
 * standard read-only provider over the host provider, and the portable application grant
 * ({@link #provisionWritable}), backed by the host's default provider. Directories located by a
 * program ({@link #locatedDirectory}) share one custody. The read-only/read-write
 * distinction is fixed by the host at provisioning; a read-only custody is enforced by its
 * read-only provider, not only by this object.
 *
 * <p>Every resolution, observation, acquisition and namespace effect uses the one selected
 * provider below the one selected absolute root. Each component is validated as one exact native
 * name and every selected directory is observed without following links; no intermediate link is
 * traversed and a final link is never followed for File acquisition. The guarantees rest on the
 * host's controlled-namespace preconditions (stable root, ancestors, mounts and entry types during
 * dependent operations); this is not protection against hostile concurrent namespace replacement
 * and is not reinforced confinement. Preliminary classification never identifies an acquired
 * resource: the acquired channel is the File, retained for the File's lifetime and never reopened
 * by pathname.
 *
 * <p>Custody: Files are registered before they are published and are released, without waiting
 * on guest work, when this custody is closed. Operations run synchronously on the invoking Actor
 * thread. Safe publication is never supported here.
 */
public final class ProtosOrdinaryTreeFilesystemBackend
        implements ProtosStandardFilesystemProtocol.Backend, AutoCloseable {
    /** Bound on open-or-create re-selection when concurrent creators and removers keep racing. */
    private static final int MAX_CREATE_SELECTIONS = 16;

    private static final ProtosFilesystemOpenFlow.Cancellation NO_OPEN_CANCELLATION = () -> {};
    private static final ProtosFilesystemNamespaceMutationFlow.Cancellation
            NO_MUTATION_CANCELLATION = () -> {};
    private static final ProtosFilesystemTreeObservationFlow.Cancellation
            NO_OBSERVATION_CANCELLATION = () -> {};

    /** One grouped no-follow observation: classification, size and both timestamps. */
    private static final String OBSERVED_ATTRIBUTES =
            "basic:isSymbolicLink,isDirectory,isRegularFile,isOther,size,lastModifiedTime,"
                    + "lastAccessTime";

    private static final String CLASSIFICATION_ATTRIBUTES =
            "basic:isSymbolicLink,isDirectory,isRegularFile,isOther";

    /**
     * Characters a Windows name cannot contain: wildcards, quotes, separators, the pipe and the
     * colon that introduces an alternate data stream.
     */
    private static final String WINDOWS_RESERVED_CHARACTERS = "\"*:<>?|/\\";

    /** Reserved Windows device names, including the superscript-digit COM and LPT forms. */
    private static final Set<String> WINDOWS_RESERVED_NAMES = windowsReservedNames();

    private final FileSystem provider;
    private final Path authorityRoot;
    private final boolean writable;
    /* The custody that owns this directory's Files and revocation, or null when it is this one. */
    private final ProtosOrdinaryTreeFilesystemBackend custody;
    /* Guarded by this. */
    private boolean closed;
    /* Guarded by this; Files still open, created by the first acquisition. */
    private ArrayList<ProtosSelectedChannelResource> openResources;

    private ProtosOrdinaryTreeFilesystemBackend(
            FileSystem provider,
            Path authorityRoot,
            boolean writable,
            ProtosOrdinaryTreeFilesystemBackend custody) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.authorityRoot = Objects.requireNonNull(authorityRoot, "authorityRoot");
        this.writable = writable;
        this.custody = custody;
    }

    /**
     * Fresh read-only custody over an already authorized base of a read-only {@code provider}.
     * The base is observed again and must still be an ordinary directory; this is fail-closed
     * revalidation of the host precondition, not a race proof.
     */
    static ProtosOrdinaryTreeFilesystemBackend provisionReadOnly(FileSystem provider, Path base)
            throws IOException {
        requireOrdinaryDirectory(provider, base);
        return new ProtosOrdinaryTreeFilesystemBackend(provider, base, false, null);
    }

    /**
     * Portable writable custody of one host-authorized directory (D280-P2): the host's default
     * Polyglot provider, with {@code authorizedRoot} selected through the same exact-component
     * root admission as the read-only fixture route. Nothing is opened or retained beyond the
     * provider and the selected root.
     *
     * @throws IOException when the root is not one exact absolute ordinary directory of the
     *     provider; no custody exists in that case
     */
    @TruffleBoundary
    public static ProtosOrdinaryTreeFilesystemBackend provisionWritable(Path authorizedRoot)
            throws IOException {
        Objects.requireNonNull(authorizedRoot, "authorizedRoot");
        FileSystem provider = FileSystem.newDefaultFileSystem();
        return new ProtosOrdinaryTreeFilesystemBackend(
                provider, selectAbsoluteRoot(provider, authorizedRoot), true, null);
    }

    /**
     * Portable writable custody shared by the directories a program locates later. {@code base} is
     * retained without being observed, because locating an absolute directory does not need it.
     */
    static ProtosOrdinaryTreeFilesystemBackend custodyForLocatedDirectories(Path base) {
        return new ProtosOrdinaryTreeFilesystemBackend(
                FileSystem.newDefaultFileSystem(), base, true, null);
    }

    /**
     * Portable writable access to another real directory within this custody: its Files are
     * registered here and revoking this custody revokes it. Nothing is retained per directory.
     */
    @TruffleBoundary
    ProtosOrdinaryTreeFilesystemBackend locatedDirectory(Path directory) throws IOException {
        requireOpen();
        return new ProtosOrdinaryTreeFilesystemBackend(
                provider, selectAbsoluteRoot(provider, directory), true, this);
    }

    FileSystem provider() {
        return provider;
    }

    private static Path selectAbsoluteRoot(FileSystem provider, Path authorizedRoot)
            throws IOException {
        if (!authorizedRoot.isAbsolute()
                || !authorizedRoot.equals(authorizedRoot.normalize())) {
            throw new IOException("ordinary Filesystem root must be exact and absolute");
        }
        List<String> components = new ArrayList<>();
        for (Path component : authorizedRoot) {
            components.add(component.toString());
        }
        return selectRoot(provider, authorizedRoot.getRoot(), components);
    }

    /**
     * Exact-component selection of the ordinary directory {@code anchor/components...} of {@code
     * provider}.
     *
     * <p>{@code anchor} is the absolute, lexically normalized trusted host directory; only its own
     * ancestors are external bindings the host keeps stable. The anchor's final name and every
     * component are validated as exact native names before any observation. Then the anchor itself
     * and each selected component must be an unambiguously classified ordinary directory observed
     * without following links: a link, junction, unknown reparse entry, regular file or special
     * entry is rejected.
     */
    @TruffleBoundary
    static Path selectRoot(FileSystem provider, Path anchor, List<String> components)
            throws IOException {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(anchor, "anchor");
        List<String> names = List.copyOf(Objects.requireNonNull(components, "components"));
        Path current;
        try {
            current = provider.parsePath(anchor.toString());
        } catch (IllegalArgumentException | UnsupportedOperationException invalid) {
            throw new IOException("unrepresentable ordinary Filesystem root", invalid);
        }
        if (!current.isAbsolute()
                || !current.equals(current.normalize())
                || !current.toString().equals(anchor.toString())) {
            throw new IOException("ordinary Filesystem root is not one exact absolute directory");
        }
        // A filesystem root has no name; any other anchor's final name is a native component.
        Path anchorName = current.getFileName();
        if (anchorName != null && !ordinaryNativeComponent(provider, anchorName.toString())) {
            throw new IOException("invalid ordinary Filesystem root name");
        }
        for (String name : names) {
            if (name == null || !ordinaryNativeComponent(provider, name)) {
                throw new IOException("invalid ordinary Filesystem root component");
            }
        }
        // The anchor itself is selected without following a final link, whatever lies below it.
        requireOrdinaryDirectory(provider, current);
        for (String name : names) {
            current = current.resolve(provider.parsePath(name));
            requireOrdinaryDirectory(provider, current);
        }
        return current;
    }

    @Override
    public boolean writableAuthority() {
        return writable;
    }

    /**
     * Read-only custody implements every operation the strict-read library level requires under
     * the authorized namespace model. Writable custody also implements exclusive file and
     * directory creation, one atomic provider replacement and nonrecursive removal below the same
     * provider, so it declares the mutation level. Publication is never declared.
     */
    @Override
    public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
        return writable
                ? ProtosStandardFilesystemProtocol.LibrarySupport.MUTATIONS
                : ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS;
    }

    // ----- open -----

    @Override
    public ProtosFilesystemOpenFlow.Cancellation open(
            ProtosPathComponents path,
            ProtosFilesystemOpenOptions options,
            ProtosStandardFilesystemProtocol.OpenCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(completion, "completion");
        List<String> components = entryComponents(path);
        if (components == null || (!writable && !readOnlyExisting(options))) {
            completion.failed();
        } else {
            openOrdinary(components, options, completion);
        }
        return NO_OPEN_CANCELLATION;
    }

    /**
     * Acquires the File and publishes it with exactly the requested access. Read-only custody
     * keeps its restricted descriptor. Writable custody also advertises position, size and
     * truncation, which the selected channel itself implements; durability is never advertised,
     * because a generic provider channel does not establish it. A File acquired while custody is
     * revoked is released instead of published.
     */
    @TruffleBoundary
    private void openOrdinary(
            List<String> components,
            ProtosFilesystemOpenOptions options,
            ProtosStandardFilesystemProtocol.OpenCompletion completion) {
        SeekableByteChannel channel;
        try {
            requireOpen();
            channel = select(components, options, completion);
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return;
        }
        if (channel == null) {
            // Cancellation won before any effect was published; it owns the outcome.
            return;
        }
        ProtosSelectedChannelResource resource =
                new ProtosSelectedChannelResource(this::unregister, channel);
        if (!register(resource)) {
            resource.release();
            completion.failed();
            return;
        }
        ProtosFileFlow.Capabilities capabilities =
                writable
                        ? new ProtosFileFlow.Capabilities(
                                options.readAccess(),
                                options.writeAccess(),
                                true,
                                true,
                                options.writeAccess(),
                                false)
                        : new ProtosFileFlow.Capabilities(true, false, false, false, false, false);
        completion.succeeded(resource, capabilities, resource::release);
    }

    /**
     * Selects and acquires the final regular file; {@code null} when cancellation won.
     *
     * <p>{@code existing} classifies the final entry without following it and acquires it with
     * exactly the requested access and {@code NOFOLLOW_LINKS}; the controlled-namespace
     * precondition keeps the name from being substituted by a nonregular resource in between.
     * {@code createNew} is one {@code CREATE_NEW} + {@code NOFOLLOW_LINKS} acquisition run as the
     * open's effect. {@code create} tries the existing acquisition and, only on proven absence of
     * the final entry, the exclusive creation; a creation refused by a concurrent creator
     * re-selects the then-existing target. Truncate-on-open never happens by pathname: it is one
     * truncation of the already selected channel.
     */
    private SeekableByteChannel select(
            List<String> components,
            ProtosFilesystemOpenOptions options,
            ProtosStandardFilesystemProtocol.OpenCompletion completion)
            throws IOException {
        ProtosFilesystemOpenOptions.Creation creation = options.creation();
        Set<OpenOption> existingOptions = accessOptions(options);
        existingOptions.add(LinkOption.NOFOLLOW_LINKS);
        // Creation needs write access at the provider even when the File exposes only reading.
        Set<OpenOption> createOptions = accessOptions(options);
        createOptions.add(StandardOpenOption.WRITE);
        createOptions.add(StandardOpenOption.CREATE_NEW);
        createOptions.add(LinkOption.NOFOLLOW_LINKS);

        for (int selection = 0; selection < MAX_CREATE_SELECTIONS; selection++) {
            // Each selection rechecks the ordinary parent chain; an absent ancestor fails.
            Path entry = selectEntry(components);
            if (creation != ProtosFilesystemOpenOptions.Creation.CREATE_NEW) {
                SeekableByteChannel existing = null;
                try {
                    if (classifyOrdinary(provider, entry)
                            != ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR) {
                        throw new IOException("open selects only ordinary regular files");
                    }
                    existing = provider.newByteChannel(entry, existingOptions);
                } catch (NoSuchFileException absent) {
                    if (creation == ProtosFilesystemOpenOptions.Creation.EXISTING) {
                        throw absent;
                    }
                }
                if (existing != null) {
                    return options.truncateInitialContent()
                            ? truncateSelected(existing, completion)
                            : existing;
                }
            }
            if (!writable) {
                throw new IOException("read-only ordinary custody cannot create a File");
            }
            Path target = entry;
            SeekableByteChannel[] created = {null};
            boolean[] occupied = {false};
            ProtosFilesystemOpenFlow.EffectOutcome outcome =
                    completion.commitPortableEffect(
                            () -> {
                                if (isClosed()) {
                                    return false;
                                }
                                try {
                                    created[0] = provider.newByteChannel(target, createOptions);
                                    return true;
                                } catch (FileAlreadyExistsException exists) {
                                    occupied[0] = true;
                                    return false;
                                } catch (IOException | RuntimeException failure) {
                                    return false;
                                }
                            });
            if (outcome == ProtosFilesystemOpenFlow.EffectOutcome.COMMITTED) {
                // A newly created file is empty: truncate-on-open has nothing left to do.
                return created[0];
            }
            if (outcome == ProtosFilesystemOpenFlow.EffectOutcome.CANCELLED) {
                // Not published: the flow already settled the open without this channel.
                closeSilently(created[0]);
                return null;
            }
            if (creation != ProtosFilesystemOpenOptions.Creation.CREATE || !occupied[0]) {
                throw new IOException("exclusive creation failed without effect");
            }
            // A concurrent creator won: open-or-create re-selects the then-existing target.
        }
        throw new IOException("concurrent namespace changes prevented an open-or-create selection");
    }

    /**
     * Truncate-on-open of a selected channel: an empty file is a no-op; otherwise one {@code
     * truncate(0)} of that channel is the open's effect. A truncation the channel refuses is
     * reported as an uncommitted failure, never as success; nothing is restored or resized.
     */
    private SeekableByteChannel truncateSelected(
            SeekableByteChannel channel, ProtosStandardFilesystemProtocol.OpenCompletion completion)
            throws IOException {
        try {
            if (channel.size() == 0) {
                return channel;
            }
        } catch (IOException | RuntimeException failure) {
            closeSilently(channel);
            throw failure;
        }
        ProtosFilesystemOpenFlow.EffectOutcome outcome =
                completion.commitPortableEffect(
                        () -> {
                            if (isClosed()) {
                                return false;
                            }
                            try {
                                channel.truncate(0);
                                return true;
                            } catch (IOException | RuntimeException failure) {
                                return false;
                            }
                        });
        if (outcome == ProtosFilesystemOpenFlow.EffectOutcome.COMMITTED) {
            return channel;
        }
        closeSilently(channel);
        if (outcome == ProtosFilesystemOpenFlow.EffectOutcome.CANCELLED) {
            return null;
        }
        throw new IOException("truncate-on-open failed without effect");
    }

    private static Set<OpenOption> accessOptions(ProtosFilesystemOpenOptions options) {
        Set<OpenOption> result = new HashSet<>();
        if (options.readAccess()) {
            result.add(StandardOpenOption.READ);
        }
        if (options.writeAccess()) {
            result.add(StandardOpenOption.WRITE);
        }
        return result;
    }

    // ----- namespace mutations -----

    /**
     * Creates exactly one directory with one provider creation below the selected parent. Only
     * the provider's occupied-name refusal reports an existing entry; every other failure fails.
     */
    @Override
    @TruffleBoundary
    public ProtosFilesystemNamespaceMutationFlow.Cancellation createDirectory(
            ProtosPathComponents path,
            ProtosFilesystemNamespaceMutationFlow.DirectoryCreationCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");
        List<String> components = entryComponents(path);
        if (!writable || components == null) {
            completion.failed();
            return NO_MUTATION_CANCELLATION;
        }
        try {
            requireOpen();
            Path entry = selectEntry(components);
            completion.commitDirectoryCreation(
                    () -> {
                        requireOpen();
                        try {
                            provider.createDirectory(entry);
                            return true;
                        } catch (FileAlreadyExistsException occupied) {
                            return false;
                        }
                    });
        } catch (IOException | RuntimeException failure) {
            completion.failed();
        }
        return NO_MUTATION_CANCELLATION;
    }

    /**
     * One atomic provider move of the final source entry onto the final target entry. Both are
     * entries, never referents; a provider that cannot replace atomically fails, and nothing is
     * deleted, copied or staged instead.
     */
    @Override
    @TruffleBoundary
    public ProtosFilesystemNamespaceMutationFlow.Cancellation replace(
            ProtosPathComponents sourcePath,
            ProtosPathComponents targetPath,
            ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
        Objects.requireNonNull(sourcePath, "sourcePath");
        Objects.requireNonNull(targetPath, "targetPath");
        Objects.requireNonNull(completion, "completion");
        List<String> source = entryComponents(sourcePath);
        List<String> target = entryComponents(targetPath);
        if (!writable || source == null || target == null) {
            completion.failed();
            return NO_MUTATION_CANCELLATION;
        }
        try {
            requireOpen();
            Path from = selectEntry(source);
            Path to = selectEntry(target);
            completion.commitPortableEffect(
                    () -> {
                        requireOpen();
                        provider.move(
                                from,
                                to,
                                StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.ATOMIC_MOVE);
                    });
        } catch (IOException | RuntimeException failure) {
            completion.failed();
        }
        return NO_MUTATION_CANCELLATION;
    }

    /** One provider deletion of exactly the final entry: never recursive, never its referent. */
    @Override
    @TruffleBoundary
    public ProtosFilesystemNamespaceMutationFlow.Cancellation remove(
            ProtosPathComponents path,
            ProtosFilesystemNamespaceMutationFlow.MutationCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");
        List<String> components = entryComponents(path);
        if (!writable || components == null) {
            completion.failed();
            return NO_MUTATION_CANCELLATION;
        }
        try {
            requireOpen();
            Path entry = selectEntry(components);
            completion.commitPortableEffect(
                    () -> {
                        requireOpen();
                        provider.delete(entry);
                    });
        } catch (IOException | RuntimeException failure) {
            completion.failed();
        }
        return NO_MUTATION_CANCELLATION;
    }

    // ----- observation -----

    @Override
    public ProtosFilesystemTreeObservationFlow.Cancellation entries(
            ProtosPathComponents path,
            ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");
        List<String> components = directoryComponents(path);
        if (components == null) {
            completion.failed();
        } else {
            entriesOrdinary(components, completion);
        }
        return NO_OBSERVATION_CANCELLATION;
    }

    /** No-follow metadata of one exact entry. */
    @Override
    public ProtosFilesystemTreeObservationFlow.Cancellation metadata(
            ProtosPathComponents path,
            ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");
        List<String> components = directoryComponents(path);
        if (components == null) {
            completion.failed();
        } else {
            metadataOrdinary(components, completion);
        }
        return NO_OBSERVATION_CANCELLATION;
    }

    /**
     * One grouped no-follow observation of the selected entry. Only provider-reported absence of
     * the final entry or of a necessary validated ancestor is absence; the authorized root itself
     * is never reported absent, and every other failure, including invalid names, denial,
     * intermediate links or non-directories, ambiguous attributes and revocation, fails.
     */
    @TruffleBoundary
    private void metadataOrdinary(
            List<String> components,
            ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
        ProtosFilesystemTreeObservationFlow.Metadata observed;
        try {
            requireOpen();
            Path entry = components.isEmpty() ? authorityRoot : selectEntry(components);
            Map<String, Object> attributes;
            try {
                attributes =
                        provider.readAttributes(
                                entry, OBSERVED_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) {
                if (components.isEmpty()) {
                    throw new IOException("authorized ordinary root is unavailable", absent);
                }
                throw absent;
            }
            observed = ordinaryMetadata(provider, attributes);
            if (components.isEmpty()
                    && observed.kind() != ProtosFilesystemTreeObservationFlow.EntryKind.DIRECTORY) {
                throw new IOException("authorized ordinary root is no longer a directory");
            }
        } catch (NoSuchFileException absent) {
            completion.absent();
            return;
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return;
        }
        completion.succeeded(observed);
    }

    /** Finite exact-name direct-child observation; each child is classified without following. */
    @TruffleBoundary
    private void entriesOrdinary(
            List<String> components,
            ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
        ArrayList<ProtosFilesystemTreeObservationFlow.Entry> result = new ArrayList<>();
        try {
            requireOpen();
            Path directory = selectOrdinaryDirectory(components);
            HashSet<String> exactNames = new HashSet<>();
            try (DirectoryStream<Path> children =
                    provider.newDirectoryStream(directory, child -> true)) {
                for (Path observed : children) {
                    String name = exactChildName(observed);
                    if (!exactNames.add(name)) {
                        throw new IOException("duplicate exact direct-child name");
                    }
                    result.add(
                            new ProtosFilesystemTreeObservationFlow.Entry(
                                    name,
                                    classifyOrdinary(
                                            provider, directory.resolve(nativeComponent(name)))));
                }
            } catch (DirectoryIteratorException failure) {
                throw failure.getCause();
            }
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return;
        }
        completion.succeeded(List.copyOf(result));
    }

    // ----- selection and classification -----

    /** The final entry of a non-empty Path below its selected ordinary parent directory. */
    private Path selectEntry(List<String> components) throws IOException {
        return selectOrdinaryDirectory(components.subList(0, components.size() - 1))
                .resolve(nativeComponent(components.get(components.size() - 1)));
    }

    /**
     * Component-by-component selection of an ordinary directory below the authorized root. The
     * root and every selected component must be unambiguous ordinary directories observed without
     * following links. Provider-reported absence of a component propagates as {@link
     * NoSuchFileException}; absence of the root itself is a failure.
     */
    private Path selectOrdinaryDirectory(List<String> components) throws IOException {
        try {
            requireOrdinaryDirectory(provider, authorityRoot);
        } catch (NoSuchFileException lost) {
            throw new IOException("authorized ordinary root is unavailable", lost);
        }
        Path current = authorityRoot;
        for (String name : components) {
            current = current.resolve(nativeComponent(name));
            requireOrdinaryDirectory(provider, current);
        }
        return current;
    }

    private static void requireOrdinaryDirectory(FileSystem provider, Path directory)
            throws IOException {
        if (classifyOrdinary(provider, directory)
                != ProtosFilesystemTreeObservationFlow.EntryKind.DIRECTORY) {
            throw new IOException("selected component is not an ordinary directory");
        }
    }

    private static ProtosFilesystemTreeObservationFlow.EntryKind classifyOrdinary(
            FileSystem provider, Path entry) throws IOException {
        return classifyAttributes(
                provider,
                provider.readAttributes(
                        entry, CLASSIFICATION_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS));
    }

    /**
     * Exactly one classification must hold. A directory or regular file also reported as
     * {@code isOther} (for example a Windows junction or other reparse entry) is contradictory and
     * fails rather than being admitted as ordinary; missing attributes are failures. An entry
     * reported only as {@code isOther} is a known special entry on a POSIX provider, where that
     * flag denotes a FIFO, socket or device. On any other provider, notably a Windows one, the
     * flag alone may denote an unknown reparse object that these attributes cannot classify, so
     * the observation fails rather than presenting it as a known entry.
     */
    private static ProtosFilesystemTreeObservationFlow.EntryKind classifyAttributes(
            FileSystem provider, Map<String, Object> attributes) throws IOException {
        boolean link = requiredFlag(attributes, "isSymbolicLink");
        boolean directory = requiredFlag(attributes, "isDirectory");
        boolean regular = requiredFlag(attributes, "isRegularFile");
        boolean other = requiredFlag(attributes, "isOther");
        int classifications =
                (link ? 1 : 0) + (directory ? 1 : 0) + (regular ? 1 : 0) + (other ? 1 : 0);
        if (classifications != 1) {
            throw new IOException("ambiguous provider entry classification");
        }
        if (link) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.LINK;
        }
        if (directory) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.DIRECTORY;
        }
        if (regular) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR;
        }
        if (!provider.getSeparator().equals("/")) {
            throw new IOException("special entry classification is not established by the provider");
        }
        return ProtosFilesystemTreeObservationFlow.EntryKind.OTHER;
    }

    private static boolean requiredFlag(Map<String, Object> attributes, String name)
            throws IOException {
        if (!(attributes.get(name) instanceof Boolean flag)) {
            throw new IOException("provider attribute is unavailable: " + name);
        }
        return flag;
    }

    /** Metadata from one grouped observation; both timestamps come from that same observation. */
    private static ProtosFilesystemTreeObservationFlow.Metadata ordinaryMetadata(
            FileSystem provider, Map<String, Object> attributes) throws IOException {
        ProtosFilesystemTreeObservationFlow.EntryKind kind =
                classifyAttributes(provider, attributes);
        Long size = null;
        if (kind == ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR) {
            if (!(attributes.get("size") instanceof Long observed) || observed < 0) {
                throw new IOException("regular-file size is unavailable");
            }
            size = observed;
        }
        Instant accessed = timestamp(attributes.get("lastAccessTime"));
        Instant modified = timestamp(attributes.get("lastModifiedTime"));
        return new ProtosFilesystemTreeObservationFlow.Metadata(
                kind,
                size,
                accessed == null ? null : accessed.getEpochSecond(),
                accessed == null ? null : (long) accessed.getNano(),
                modified == null ? null : modified.getEpochSecond(),
                modified == null ? null : (long) modified.getNano());
    }

    /**
     * Floor epoch seconds and the nanosecond fraction of one exact FileTime, preserving negative
     * values. A FileTime outside the Instant range would saturate, so it fails instead.
     */
    private static Instant timestamp(Object value) throws IOException {
        if (value == null) {
            return null;
        }
        if (!(value instanceof FileTime time)) {
            throw new IOException("provider timestamp has an unexpected representation");
        }
        Instant instant = time.toInstant();
        if (instant.equals(Instant.MIN) || instant.equals(Instant.MAX)) {
            throw new IOException("provider timestamp is not representable");
        }
        return instant;
    }

    // ----- names -----

    private String exactChildName(Path observed) throws IOException {
        Path fileName = observed.getFileName();
        if (fileName == null) {
            throw new IOException("directory entry has no exact child name");
        }
        String name = fileName.toString();
        if (!ordinaryNativeComponent(provider, name)) {
            throw new IOException("directory entry is not one representable Path component");
        }
        return name;
    }

    /** Validated components of a directory or entry Path; the empty Path names the root. */
    private List<String> directoryComponents(ProtosPathComponents path) {
        ArrayList<String> result = new ArrayList<>(path.components().size());
        for (String name : path.components()) {
            if (!ordinaryNativeComponent(provider, name)) {
                return null;
            }
            result.add(name);
        }
        return List.copyOf(result);
    }

    /** Validated components of a Path naming a final entry; the root has no final entry. */
    private List<String> entryComponents(ProtosPathComponents path) {
        return path.components().isEmpty() ? null : directoryComponents(path);
    }

    private Path nativeComponent(String name) {
        return provider.parsePath(name);
    }

    /**
     * Exact one-name admission for the ordinary provider. Beyond the structural one-component
     * check (one exact native name, never rooted, never reinterpreted), NUL and every separator
     * are rejected. On a Windows provider (backslash separator) reserved names are rejected too:
     * reserved characters including control characters and the alternate-data-stream colon,
     * trailing spaces or dots that Windows would strip into another name, and reserved device
     * names with or without an extension. POSIX providers keep every other valid POSIX name.
     */
    static boolean ordinaryNativeComponent(FileSystem provider, String name) {
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.indexOf('\0') >= 0) {
            return false;
        }
        String separator = provider.getSeparator();
        if (name.indexOf('/') >= 0 || separator.isEmpty() || name.contains(separator)) {
            return false;
        }
        if (separator.equals("\\") && windowsReservedName(name)) {
            return false;
        }
        Path candidate;
        try {
            candidate = provider.parsePath(name);
        } catch (IllegalArgumentException | UnsupportedOperationException unrepresentable) {
            return false;
        }
        return !candidate.isAbsolute()
                && candidate.getRoot() == null
                && candidate.getNameCount() == 1
                && candidate.getParent() == null
                && candidate.toString().equals(name);
    }

    /** Whether Windows reserves one name other than {@code .} and {@code ..}. */
    private static boolean windowsReservedName(String name) {
        char last = name.charAt(name.length() - 1);
        if (last == '.' || last == ' ') {
            return true;
        }
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            if (character < 32 || WINDOWS_RESERVED_CHARACTERS.indexOf(character) >= 0) {
                return true;
            }
        }
        int dot = name.indexOf('.');
        String stem = dot < 0 ? name : name.substring(0, dot);
        int end = stem.length();
        while (end > 0 && stem.charAt(end - 1) == ' ') {
            end--;
        }
        return WINDOWS_RESERVED_NAMES.contains(stem.substring(0, end).toUpperCase(Locale.ROOT));
    }

    private static Set<String> windowsReservedNames() {
        HashSet<String> names =
                new HashSet<>(List.of("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$"));
        for (char digit : "123456789¹²³".toCharArray()) {
            names.add("COM" + digit);
            names.add("LPT" + digit);
        }
        return Set.copyOf(names);
    }

    private static boolean readOnlyExisting(ProtosFilesystemOpenOptions options) {
        return options.readAccess()
                && !options.writeAccess()
                && options.creation() == ProtosFilesystemOpenOptions.Creation.EXISTING
                && !options.truncateInitialContent();
    }

    // ----- custody -----

    private void requireOpen() throws IOException {
        if (isClosed()) {
            throw new IOException("ordinary Filesystem custody is revoked");
        }
    }

    private boolean isClosed() {
        if (custody != null) {
            return custody.isClosed();
        }
        synchronized (this) {
            return closed;
        }
    }

    private boolean register(ProtosSelectedChannelResource resource) {
        if (custody != null) {
            return custody.register(resource);
        }
        synchronized (this) {
            if (closed) {
                return false;
            }
            if (openResources == null) {
                openResources = new ArrayList<>();
            }
            openResources.add(resource);
            return true;
        }
    }

    private void unregister(ProtosSelectedChannelResource resource) {
        if (custody != null) {
            custody.unregister(resource);
            return;
        }
        synchronized (this) {
            if (openResources != null) {
                openResources.remove(resource);
            }
        }
    }

    synchronized int openResourceCountForTesting() {
        return openResources == null ? 0 : openResources.size();
    }

    private static void closeSilently(SeekableByteChannel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException | RuntimeException ignored) {
            // Failed acquisition retains no Protos-visible resource custody.
        }
    }

    /**
     * Revokes this custody. Idempotent. Files still open are released without waiting on an
     * in-flight operation, which then observes its closed channel as a failure.
     */
    @Override
    public void close() {
        ProtosSelectedChannelResource[] retired;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            retired =
                    openResources == null
                            ? new ProtosSelectedChannelResource[0]
                            : openResources.toArray(new ProtosSelectedChannelResource[0]);
            openResources = null;
        }
        for (ProtosSelectedChannelResource resource : retired) {
            resource.release();
        }
    }
}
