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

import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.graalvm.polyglot.io.FileSystem;

/**
 * Read-only NIO Filesystem backend confined to one complete directory tree.
 *
 * <p>I024-C adds D046 direct-child no-follow observation and recursive immutable capture; after
 * D171 capture is reachable only through host/runtime custody, never a guest selector. Source
 * traversal stays relative to pinned {@code SecureDirectoryStream} handles; regular bytes stream
 * into implementation-managed backing rather than accumulating the complete payload in heap.
 *
 * <p>Ordinary controlled-namespace custody ({@code FILESYSTEM.md} §20.1, §20.5) is a separate,
 * explicitly host-authorized route reached only through {@link #authorizeOrdinaryReadOnly}. It is
 * never a fallback of the secure route: it does not set {@link #secureConfinementAvailable()},
 * cannot select secure subtrees or captures, and is backed by one standard Polyglot read-only
 * provider over the host provider, used for every resolution, observation and acquisition. Its
 * guarantees rest on the host's controlled-namespace preconditions (stable root, ancestors,
 * mounts and entry types during dependent operations); it is not protection against hostile
 * concurrent namespace replacement. Its Files are registered with the backend and retired when
 * it is closed.
 */
public final class ProtosNioReadOnlyTreeFilesystemBackend
        implements ProtosStandardFilesystemProtocol.Backend, AutoCloseable {
    private static final int MAX_READ_CHUNK = 64 * 1024;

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

    private final Path authorityRoot;
    private final SecureDirectoryStream<Path> secureRoot;
    /** The explicitly selected ordinary provider, or {@code null} for every other route. */
    private final FileSystem ordinaryProvider;
    /* Guarded by this. */
    private boolean closed;
    /* Guarded by this; ordinary-route Files still open, created by the first acquisition. */
    private ArrayList<ReadOnlyResource> openResources;

    public ProtosNioReadOnlyTreeFilesystemBackend(Path authorityRoot) throws IOException {
        this.authorityRoot =
                Objects.requireNonNull(authorityRoot, "authorityRoot")
                        .toAbsolutePath()
                        .normalize();
        this.ordinaryProvider = null;
        DirectoryStream<Path> opened = Files.newDirectoryStream(this.authorityRoot);
        SecureDirectoryStream<Path> secure = secureDirectoryStream(opened);
        if (secure == null) {
            opened.close();
        }
        this.secureRoot = secure;
    }

    /** Adopts one already selected secure directory stream as the pinned root of a subtree. */
    private ProtosNioReadOnlyTreeFilesystemBackend(
            Path authorityRoot, SecureDirectoryStream<Path> adoptedRoot) {
        this.authorityRoot = authorityRoot;
        this.secureRoot = Objects.requireNonNull(adoptedRoot, "adoptedRoot");
        this.ordinaryProvider = null;
    }

    /** Independent ordinary custody over one already authorized base of {@code provider}. */
    private ProtosNioReadOnlyTreeFilesystemBackend(FileSystem provider, Path base) {
        this.authorityRoot = Objects.requireNonNull(base, "base");
        this.secureRoot = null;
        this.ordinaryProvider = Objects.requireNonNull(provider, "provider");
    }

    /**
     * Host authorization of one ordinary controlled-namespace read-only directory.
     *
     * <p>Holds only the selected standard read-only provider and the selected absolute base; it
     * carries no guest capability and no open resource, so one authorization may be retained by
     * immutable host data and provisioned independently for each consumer.
     */
    public static final class OrdinaryReadOnlySelection {
        private final FileSystem provider;
        private final Path base;

        private OrdinaryReadOnlySelection(FileSystem provider, Path base) {
            this.provider = provider;
            this.base = base;
        }

        /** The selected absolute base; it is retained rather than re-resolved from a locator. */
        public Path base() {
            return base;
        }

        /**
         * Fresh independent custody over the authorized base. The base is observed again through
         * the same provider and must still be an ordinary directory, never a link or reparse
         * entry; this is fail-closed revalidation of the host precondition, not a race proof.
         */
        @TruffleBoundary
        public ProtosNioReadOnlyTreeFilesystemBackend provision() throws IOException {
            requireOrdinaryDirectory(provider, base);
            return new ProtosNioReadOnlyTreeFilesystemBackend(provider, base);
        }
    }

    /**
     * Explicit host-only authorization of an ordinary controlled-namespace read-only directory
     * {@code anchor/components...}.
     *
     * <p>{@code anchor} is the absolute, lexically normalized trusted host directory the locator
     * was confined to; only its own ancestors are external bindings the host keeps stable. The
     * anchor's final name and every component are validated as exact native names before any
     * observation. Then the anchor itself and each selected component must be an unambiguously
     * classified ordinary directory observed without following links: a link, junction, unknown
     * reparse entry, regular file or special entry is rejected.
     * Resolution, observation and later acquisition all use the one standard Polyglot read-only
     * provider selected here over the host provider.
     */
    @TruffleBoundary
    public static OrdinaryReadOnlySelection authorizeOrdinaryReadOnly(
            Path anchor, List<String> components) throws IOException {
        Objects.requireNonNull(anchor, "anchor");
        List<String> names = List.copyOf(Objects.requireNonNull(components, "components"));
        FileSystem provider = FileSystem.newReadOnlyFileSystem(FileSystem.newDefaultFileSystem());
        Path current;
        try {
            current = provider.parsePath(anchor.toString());
        } catch (IllegalArgumentException | UnsupportedOperationException invalid) {
            throw new IOException("unrepresentable ordinary read-only root", invalid);
        }
        if (!current.isAbsolute()
                || !current.equals(current.normalize())
                || !current.toString().equals(anchor.toString())) {
            throw new IOException("ordinary read-only root is not one exact absolute directory");
        }
        // A filesystem root has no name; any other anchor's final name is a native component.
        Path anchorName = current.getFileName();
        if (anchorName != null
                && !ordinaryNativeComponent(provider, anchorName.toString())) {
            throw new IOException("invalid ordinary read-only root name");
        }
        for (String name : names) {
            if (name == null || !ordinaryNativeComponent(provider, name)) {
                throw new IOException("invalid ordinary read-only root component");
            }
        }
        // The anchor itself is selected without following a final link, whatever lies below it.
        requireOrdinaryDirectory(provider, current);
        for (String name : names) {
            current = current.resolve(provider.parsePath(name));
            requireOrdinaryDirectory(provider, current);
        }
        return new OrdinaryReadOnlySelection(provider, current);
    }

    /**
     * Host-only selection of a read-only subtree relative to this backend's pinned root.
     *
     * <p>Every component is traversed through the existing descriptor-relative
     * {@link #selectDirectory} without following symbolic links, so a component replaced by a
     * link is rejected and the physical pathname is never reopened. The returned backend
     * independently owns the final selected directory stream; intermediate handles are closed,
     * and every newly opened handle is closed on failure. An empty component list selects this
     * root. A backend without secure confinement fails closed.
     */
    public ProtosNioReadOnlyTreeFilesystemBackend openSubtree(List<String> components)
            throws IOException {
        Objects.requireNonNull(components, "components");
        if (isClosed() || secureRoot == null) {
            throw new IOException("secure read-only subtree selection is unavailable");
        }
        for (String name : components) {
            if (name == null || !portableNativeComponent(name)) {
                throw new IOException("invalid read-only subtree component");
            }
        }
        ArrayList<SecureDirectoryStream<Path>> openedDirectories = new ArrayList<>();
        SecureDirectoryStream<Path> selected;
        try {
            selected = selectDirectory(List.copyOf(components), openedDirectories);
        } catch (IOException | RuntimeException failure) {
            closeDirectories(openedDirectories);
            throw failure;
        }
        // Custody of the final stream transfers to the new backend; the others close now.
        openedDirectories.remove(openedDirectories.size() - 1);
        closeDirectories(openedDirectories);
        return new ProtosNioReadOnlyTreeFilesystemBackend(authorityRoot, selected);
    }

    public boolean secureConfinementAvailable() {
        return secureRoot != null;
    }

    @Override
    public ProtosFilesystemOpenFlow.Cancellation open(
            ProtosPathComponents path,
            ProtosFilesystemOpenOptions options,
            ProtosStandardFilesystemProtocol.OpenCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(completion, "completion");

        List<String> components = permittedRelativeComponents(path);
        if (ordinaryProvider != null) {
            if (components == null || !readOnlyExisting(options)) {
                completion.failed();
            } else {
                openOrdinary(components, completion);
            }
            return () -> {};
        }
        if (isClosed()
                || secureRoot == null
                || components == null
                || !readOnlyExisting(options)) {
            completion.failed();
            return () -> {};
        }

        SeekableByteChannel channel = null;
        ArrayList<SecureDirectoryStream<Path>> openedDirectories = new ArrayList<>();
        try {
            SecureDirectoryStream<Path> current = secureRoot;
            for (int index = 0; index < components.size() - 1; index++) {
                SecureDirectoryStream<Path> next =
                        current.newDirectoryStream(
                                nativeComponent(components.get(index)),
                                LinkOption.NOFOLLOW_LINKS);
                openedDirectories.add(next);
                current = next;
            }

            channel =
                    current.newByteChannel(
                            nativeComponent(components.get(components.size() - 1)),
                            Set.<OpenOption>of(
                                    StandardOpenOption.READ,
                                    LinkOption.NOFOLLOW_LINKS));

            ReadOnlyResource resource = new ReadOnlyResource(channel);
            channel = null;
            completion.succeeded(
                    resource,
                    new ProtosFileFlow.Capabilities(
                            true, false, false, false, false, false),
                    resource::closeSilently);
        } catch (IOException | RuntimeException failure) {
            closeSilently(channel);
            completion.failed();
        } finally {
            closeDirectories(openedDirectories);
        }
        return () -> {};
    }


    @Override
    public ProtosFilesystemTreeObservationFlow.Cancellation entries(
            ProtosPathComponents path,
            ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");

        List<String> components = permittedDirectoryComponents(path);
        if (ordinaryProvider != null) {
            if (components == null) {
                completion.failed();
            } else {
                entriesOrdinary(components, completion);
            }
            return () -> {};
        }
        if (isClosed() || secureRoot == null || components == null) {
            completion.failed();
            return () -> {};
        }

        ArrayList<SecureDirectoryStream<Path>> openedDirectories = new ArrayList<>();
        List<ProtosFilesystemTreeObservationFlow.Entry> result;
        try {
            SecureDirectoryStream<Path> directory =
                    selectDirectory(components, openedDirectories);
            result = observeEntries(directory);
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return () -> {};
        } finally {
            closeDirectories(openedDirectories);
        }

        completion.succeeded(result);
        return () -> {};
    }

    /**
     * No-follow metadata of one exact entry; implemented only by ordinary controlled-namespace
     * custody. Every other route keeps failing, as before.
     */
    @Override
    public ProtosFilesystemTreeObservationFlow.Cancellation metadata(
            ProtosPathComponents path,
            ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(completion, "completion");
        List<String> components =
                ordinaryProvider == null ? null : permittedDirectoryComponents(path);
        if (components == null) {
            completion.failed();
        } else {
            metadataOrdinary(components, completion);
        }
        return () -> {};
    }

    /**
     * Ordinary custody implements every operation the strict-read library level requires under
     * the authorized namespace model; it never gains mutations. Other routes declare nothing.
     */
    @Override
    public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
        return ordinaryProvider == null
                ? ProtosStandardFilesystemProtocol.LibrarySupport.NONE
                : ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS;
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
            if (isClosed()) {
                throw new IOException("ordinary read-only custody is revoked");
            }
            Path entry;
            if (components.isEmpty()) {
                entry = authorityRoot;
            } else {
                entry =
                        selectOrdinaryDirectory(components.subList(0, components.size() - 1))
                                .resolve(nativeComponent(components.get(components.size() - 1)));
            }
            Map<String, Object> attributes;
            try {
                attributes =
                        ordinaryProvider.readAttributes(
                                entry, OBSERVED_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) {
                if (components.isEmpty()) {
                    throw new IOException("authorized ordinary root is unavailable", absent);
                }
                throw absent;
            }
            observed = ordinaryMetadata(ordinaryProvider, attributes);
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
            if (isClosed()) {
                throw new IOException("ordinary read-only custody is revoked");
            }
            Path directory = selectOrdinaryDirectory(components);
            HashSet<String> exactNames = new HashSet<>();
            try (DirectoryStream<Path> children =
                    ordinaryProvider.newDirectoryStream(directory, child -> true)) {
                for (Path observed : children) {
                    String name = exactChildName(observed);
                    if (!exactNames.add(name)) {
                        throw new IOException("duplicate exact direct-child name");
                    }
                    result.add(
                            new ProtosFilesystemTreeObservationFlow.Entry(
                                    name,
                                    classifyOrdinary(
                                            ordinaryProvider,
                                            directory.resolve(nativeComponent(name)))));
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

    /**
     * Strict existing regular-file acquisition. The separate no-follow regular classification and
     * the {@code READ}+{@code NOFOLLOW_LINKS} acquisition rely on the controlled-namespace
     * precondition that the final name is never substituted by a nonregular resource in between;
     * the classification does not identify the acquired resource. The acquired channel is the
     * File identity: it is never reopened by pathname. A File acquired while custody is revoked is
     * released instead of published.
     */
    @TruffleBoundary
    private void openOrdinary(
            List<String> components,
            ProtosStandardFilesystemProtocol.OpenCompletion completion) {
        SeekableByteChannel channel = null;
        ReadOnlyResource resource;
        try {
            if (isClosed()) {
                throw new IOException("ordinary read-only custody is revoked");
            }
            Path entry =
                    selectOrdinaryDirectory(components.subList(0, components.size() - 1))
                            .resolve(nativeComponent(components.get(components.size() - 1)));
            if (classifyOrdinary(ordinaryProvider, entry)
                    != ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR) {
                throw new IOException("strict reads select only ordinary regular files");
            }
            channel =
                    ordinaryProvider.newByteChannel(
                            entry,
                            Set.<OpenOption>of(
                                    StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
            resource = new ReadOnlyResource(this, channel);
            channel = null;
        } catch (IOException | RuntimeException failure) {
            closeSilently(channel);
            completion.failed();
            return;
        }
        if (!register(resource)) {
            resource.closeSilently();
            completion.failed();
            return;
        }
        completion.succeeded(
                resource,
                new ProtosFileFlow.Capabilities(true, false, false, false, false, false),
                resource::closeSilently);
    }

    /**
     * Component-by-component selection of an ordinary directory below the authorized root. The
     * root and every selected component must be unambiguous ordinary directories observed without
     * following links. Provider-reported absence of a component propagates as {@link
     * NoSuchFileException}; absence of the root itself is a failure.
     */
    private Path selectOrdinaryDirectory(List<String> components) throws IOException {
        try {
            requireOrdinaryDirectory(ordinaryProvider, authorityRoot);
        } catch (NoSuchFileException lost) {
            throw new IOException("authorized ordinary root is unavailable", lost);
        }
        Path current = authorityRoot;
        for (String name : components) {
            current = current.resolve(nativeComponent(name));
            requireOrdinaryDirectory(ordinaryProvider, current);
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

    private synchronized boolean isClosed() {
        return closed;
    }

    private synchronized boolean register(ReadOnlyResource resource) {
        if (closed) {
            return false;
        }
        if (openResources == null) {
            openResources = new ArrayList<>();
        }
        openResources.add(resource);
        return true;
    }

    private synchronized void unregister(ReadOnlyResource resource) {
        if (openResources != null) {
            openResources.remove(resource);
        }
    }

    /** Host-only exact root capture used when custody must outlive the source backend. */
    ProtosNioCapturedTreeFilesystemBackend captureRootForHostCustody() throws IOException {
        if (isClosed() || secureRoot == null) {
            throw new IOException("secure selected-root capture unavailable");
        }
        return captureSelectedDirectory(List.of());
    }

    private ProtosNioCapturedTreeFilesystemBackend captureSelectedDirectory(
            List<String> components) throws IOException {
        ArrayList<SecureDirectoryStream<Path>> openedDirectories = new ArrayList<>();
        try (ProtosNioCapturedTreeFilesystemBackend.Builder builder =
                new ProtosNioCapturedTreeFilesystemBackend.Builder()) {
            SecureDirectoryStream<Path> directory =
                    selectDirectory(components, openedDirectories);
            ProtosNioCapturedTreeFilesystemBackend.DirectoryNode root =
                    captureDirectory(directory, builder);
            return builder.complete(root);
        } finally {
            closeDirectories(openedDirectories);
        }
    }

    private SecureDirectoryStream<Path> selectDirectory(
            List<String> components,
            List<SecureDirectoryStream<Path>> openedDirectories)
            throws IOException {
        SecureDirectoryStream<Path> current =
                secureRoot.newDirectoryStream(
                        nativeComponent("."), LinkOption.NOFOLLOW_LINKS);
        openedDirectories.add(current);
        for (String name : components) {
            SecureDirectoryStream<Path> next =
                    current.newDirectoryStream(nativeComponent(name), LinkOption.NOFOLLOW_LINKS);
            openedDirectories.add(next);
            current = next;
        }
        return current;
    }

    private List<ProtosFilesystemTreeObservationFlow.Entry> observeEntries(
            SecureDirectoryStream<Path> directory)
            throws IOException {
        ArrayList<ProtosFilesystemTreeObservationFlow.Entry> result = new ArrayList<>();
        HashSet<String> exactNames = new HashSet<>();
        try {
            for (Path observed : directory) {
                String name = exactChildName(observed);
                if (!exactNames.add(name)) {
                    throw new IOException("duplicate exact direct-child name");
                }
                result.add(
                        new ProtosFilesystemTreeObservationFlow.Entry(
                                name, classify(directory, name)));
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        return List.copyOf(result);
    }

    private ProtosNioCapturedTreeFilesystemBackend.DirectoryNode captureDirectory(
            SecureDirectoryStream<Path> root,
            ProtosNioCapturedTreeFilesystemBackend.Builder builder)
            throws IOException {
        Deque<CaptureFrame> stack = new ArrayDeque<>();
        stack.push(new CaptureFrame(root, null, false));
        try {
            while (!stack.isEmpty()) {
                CaptureFrame frame = stack.peek();
                if (frame.iterator().hasNext()) {
                    Path observed = frame.iterator().next();
                    String name = exactChildName(observed);
                    if (frame.children().containsKey(name)) {
                        throw new IOException("duplicate exact captured child name");
                    }

                    ProtosFilesystemTreeObservationFlow.EntryKind kind =
                            classify(frame.directory(), name);
                    switch (kind) {
                        case REGULAR -> {
                            try (SeekableByteChannel source =
                                    frame.directory()
                                            .newByteChannel(
                                                    nativeComponent(name),
                                                    Set.<OpenOption>of(
                                                            StandardOpenOption.READ,
                                                            LinkOption.NOFOLLOW_LINKS))) {
                                frame.children()
                                        .put(
                                                name,
                                                ProtosNioCapturedTreeFilesystemBackend.EntryNode
                                                        .regular(
                                                                builder.captureBlob(source)));
                            }
                        }
                        case DIRECTORY -> {
                            SecureDirectoryStream<Path> child =
                                    frame.directory()
                                            .newDirectoryStream(
                                                    nativeComponent(name),
                                                    LinkOption.NOFOLLOW_LINKS);
                            try {
                                stack.push(new CaptureFrame(child, name, true));
                            } catch (RuntimeException frameFailure) {
                                closeSilently(child);
                                throw frameFailure;
                            }
                        }
                        case LINK, OTHER ->
                                frame.children()
                                        .put(
                                                name,
                                                ProtosNioCapturedTreeFilesystemBackend.EntryNode
                                                        .opaque(kind));
                    }
                    continue;
                }

                ProtosNioCapturedTreeFilesystemBackend.DirectoryNode completed =
                        new ProtosNioCapturedTreeFilesystemBackend.DirectoryNode(
                                frame.children());
                stack.pop();
                if (frame.closeWhenDone()) {
                    closeSilently(frame.directory());
                }
                if (stack.isEmpty()) {
                    return completed;
                }
                stack.peek()
                        .children()
                        .put(
                                frame.nameInParent(),
                                ProtosNioCapturedTreeFilesystemBackend.EntryNode.directory(
                                        completed));
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        } finally {
            while (!stack.isEmpty()) {
                CaptureFrame frame = stack.pop();
                if (frame.closeWhenDone()) {
                    closeSilently(frame.directory());
                }
            }
        }
        throw new IOException("capture traversal ended without a root result");
    }

    private ProtosFilesystemTreeObservationFlow.EntryKind classify(
            SecureDirectoryStream<Path> directory, String name)
            throws IOException {
        BasicFileAttributeView view =
                directory.getFileAttributeView(
                        nativeComponent(name),
                        BasicFileAttributeView.class,
                        LinkOption.NOFOLLOW_LINKS);
        if (view == null) {
            throw new IOException("basic no-follow attributes unavailable");
        }
        BasicFileAttributes attributes = view.readAttributes();
        if (attributes.isSymbolicLink()) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.LINK;
        }
        if (attributes.isDirectory()) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.DIRECTORY;
        }
        if (attributes.isRegularFile()) {
            return ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR;
        }
        return ProtosFilesystemTreeObservationFlow.EntryKind.OTHER;
    }

    private String exactChildName(Path observed) throws IOException {
        Path fileName = observed.getFileName();
        if (fileName == null) {
            throw new IOException("directory entry has no exact child name");
        }
        String name = fileName.toString();
        if (!portableNativeComponent(name)) {
            throw new IOException("directory entry is not one representable Path component");
        }
        return name;
    }

    private List<String> permittedDirectoryComponents(ProtosPathComponents path) {
        ArrayList<String> result = new ArrayList<>(path.components().size());
        for (String name : path.components()) {
            if (!portableNativeComponent(name)) {
                return null;
            }
            result.add(name);
        }
        return List.copyOf(result);
    }

    private record CaptureFrame(
            SecureDirectoryStream<Path> directory,
            String nameInParent,
            boolean closeWhenDone,
            Iterator<Path> iterator,
            LinkedHashMap<String, ProtosNioCapturedTreeFilesystemBackend.EntryNode> children) {
        CaptureFrame(
                SecureDirectoryStream<Path> directory,
                String nameInParent,
                boolean closeWhenDone) {
            this(
                    Objects.requireNonNull(directory, "directory"),
                    nameInParent,
                    closeWhenDone,
                    directory.iterator(),
                    new LinkedHashMap<>());
        }
    }

    private static void closeSilently(SecureDirectoryStream<Path> directory) {
        if (directory == null) {
            return;
        }
        try {
            directory.close();
        } catch (IOException ignored) {
            // Source traversal handles remain implementation-owned acquisition machinery.
        }
    }

    /**
     * Revokes this custody. Idempotent. Ordinary-route Files still open are retired without
     * waiting on an in-flight operation, which then observes its closed channel as a failure.
     */
    @Override
    public void close() throws IOException {
        ReadOnlyResource[] retired;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            retired =
                    openResources == null
                            ? new ReadOnlyResource[0]
                            : openResources.toArray(new ReadOnlyResource[0]);
            openResources = null;
        }
        for (ReadOnlyResource resource : retired) {
            resource.closeSilently();
        }
        if (secureRoot != null) {
            secureRoot.close();
        }
    }

    private List<String> permittedRelativeComponents(ProtosPathComponents path) {
        return path.components().isEmpty() ? null : permittedDirectoryComponents(path);
    }

    private boolean portableNativeComponent(String name) {
        if (ordinaryProvider != null) {
            return ordinaryNativeComponent(ordinaryProvider, name);
        }
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            return false;
        }
        Path candidate = authorityRoot.getFileSystem().getPath(name);
        return !candidate.isAbsolute()
                && candidate.getNameCount() == 1
                && candidate.getParent() == null
                && candidate.toString().equals(name);
    }

    private Path nativeComponent(String name) {
        return ordinaryProvider != null
                ? ordinaryProvider.parsePath(name)
                : authorityRoot.getFileSystem().getPath(name);
    }

    /**
     * Exact one-name admission for the ordinary provider. Beyond the structural one-component
     * check (one exact native name, never rooted, never reinterpreted), NUL and every separator
     * are rejected. On a Windows provider (backslash separator) reserved names are rejected too:
     * reserved characters including control characters and the alternate-data-stream colon,
     * trailing spaces or dots that Windows would strip into another name, and reserved device
     * names with or without an extension. POSIX providers keep every other valid POSIX name.
     */
    private static boolean ordinaryNativeComponent(FileSystem provider, String name) {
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
        HashSet<String> names = new HashSet<>(List.of("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$"));
        for (char digit : "123456789\u00b9\u00b2\u00b3".toCharArray()) {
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

    private static SecureDirectoryStream<Path> secureDirectoryStream(
            DirectoryStream<Path> stream) {
        if (!(stream instanceof SecureDirectoryStream<?> secure)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        SecureDirectoryStream<Path> result = (SecureDirectoryStream<Path>) secure;
        return result;
    }

    private static void closeDirectories(List<SecureDirectoryStream<Path>> directories) {
        for (int index = directories.size() - 1; index >= 0; index--) {
            try {
                directories.get(index).close();
            } catch (IOException ignored) {
                // The selected File channel already owns its stable resource binding.
            }
        }
    }

    private static void closeSilently(SeekableByteChannel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException ignored) {
            // Failed acquisition retains no Protos-visible resource custody.
        }
    }

    private static final class ReadOnlyResource implements ProtosFileFlow.ReadableResource {
        /** Ordinary custody this File is registered with, or {@code null} on the secure route. */
        private final ProtosNioReadOnlyTreeFilesystemBackend custody;
        private final SeekableByteChannel channel;
        /* Guarded by this. */
        private boolean closed;

        ReadOnlyResource(SeekableByteChannel channel) {
            this(null, channel);
        }

        ReadOnlyResource(
                ProtosNioReadOnlyTreeFilesystemBackend custody, SeekableByteChannel channel) {
            this.custody = custody;
            this.channel = Objects.requireNonNull(channel, "channel");
        }

        @Override
        public synchronized ProtosFileFlow.Cancellation readAt(
                long position,
                int maxBytes,
                ProtosFileFlow.ReadCompletion completion) {
            Objects.requireNonNull(completion, "completion");
            if (closed
                    || position < 0
                    || maxBytes <= 0) {
                completion.failed();
                return () -> {};
            }

            int requested = Math.min(maxBytes, MAX_READ_CHUNK);
            ByteBuffer buffer = ByteBuffer.allocate(requested);
            try {
                channel.position(position);
                int read = channel.read(buffer);
                if (read < 0) {
                    completion.eof();
                } else if (read == 0) {
                    completion.failed();
                } else {
                    byte[] bytes = new byte[read];
                    buffer.flip();
                    buffer.get(bytes);
                    completion.data(bytes);
                }
            } catch (IOException | RuntimeException failure) {
                completion.failed();
            }
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            Objects.requireNonNull(completion, "completion");
            if (custody == null) {
                closeSelected(completion);
                return;
            }
            synchronized (this) {
                if (closed) {
                    completion.succeeded();
                    return;
                }
                closed = true;
            }
            custody.unregister(this);
            if (ProtosHostResourceClose.closePhysically(channel)) {
                completion.succeeded();
            } else {
                completion.failed();
            }
        }

        /** The secure route's explicit close, unchanged: one monitor-held idempotent close. */
        private synchronized void closeSelected(ProtosFileFlow.CloseCompletion completion) {
            if (closed) {
                completion.succeeded();
                return;
            }
            closed = true;
            if (ProtosHostResourceClose.closePhysically(channel)) {
                completion.succeeded();
            } else {
                completion.failed();
            }
        }

        /**
         * Release of an untransferred open result. On the secure route this is the unchanged
         * logical close. Ordinary custody also uses it for revocation: it unregisters and closes
         * the channel without taking this resource's monitor, so it never waits on an in-flight
         * read, which then fails; a later {@link #close} remains an idempotent success.
         */
        void closeSilently() {
            if (custody == null) {
                if (closed) {
                    return;
                }
                closed = true;
                try {
                    channel.close();
                } catch (IOException ignored) {
                    // Runtime cleanup cannot create a new portable File result.
                }
                return;
            }
            custody.unregister(this);
            try {
                channel.close();
            } catch (IOException | RuntimeException ignored) {
                // Runtime cleanup cannot create a new portable File result.
            }
        }
    }
}
