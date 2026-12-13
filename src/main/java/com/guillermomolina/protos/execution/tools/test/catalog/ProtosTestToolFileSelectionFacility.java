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
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Invocation-local host resolver for Test Tool source selection.
 *
 * <p>The installed bootstrap-local closures translate user-supplied file and
 * directory locators into authorized logical corpus/source associations.
 * Physical paths terminate at this boundary.
 */
public final class ProtosTestToolFileSelectionFacility {
    public static final String BOOTSTRAP_SLOT = "fileSourceResolver";
    public static final String DIRECTORY_BOOTSTRAP_SLOT =
            "directorySourceResolver";

    private ProtosTestToolFileSelectionFacility() {}

    public record CorpusSourceRoot(String corpusId, Path root) {
        public CorpusSourceRoot {
            Objects.requireNonNull(corpusId, "corpusId");
            Objects.requireNonNull(root, "root");
            if (corpusId.isEmpty()) {
                throw new IllegalArgumentException("corpusId must not be empty");
            }
            root = root.toAbsolutePath().normalize();
        }
    }

    public static void install(
            ProtosActivation activation,
            Path invocationWorkingDirectory,
            List<CorpusSourceRoot> sourceRoots) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(sourceRoots, "sourceRoots");

        Path capturedWorkingDirectory =
                Objects.requireNonNull(
                                invocationWorkingDirectory,
                                "invocationWorkingDirectory")
                        .toAbsolutePath()
                        .normalize();

        ArrayList<CorpusSourceRoot> capturedRoots =
                new ArrayList<>(sourceRoots.size());
        for (CorpusSourceRoot sourceRoot : sourceRoots) {
            capturedRoots.add(
                    Objects.requireNonNull(sourceRoot, "sourceRoot"));
        }
        List<CorpusSourceRoot> immutableRoots =
                List.copyOf(capturedRoots);

        if (activation.context().hasLocalSlot(BOOTSTRAP_SLOT)
                || activation
                        .context()
                        .hasLocalSlot(DIRECTORY_BOOTSTRAP_SLOT)) {
            throw new IllegalStateException(
                    "source selection bootstrap slot already exists");
        }

        activation.context().createLocalSlot(
                BOOTSTRAP_SLOT,
                fileSelector(capturedWorkingDirectory, immutableRoots));

        activation.context().createLocalSlot(
                DIRECTORY_BOOTSTRAP_SLOT,
                directorySelector(capturedWorkingDirectory, immutableRoots));
    }

    /**
     * The existing file selector bound to exactly {@code sourceRoots}, as an ordinary closure value
     * rather than an installed bootstrap slot. Relative locators stay relative to the invocation
     * working directory.
     */
    public static ProtosClosureValue fileSelector(
            Path invocationWorkingDirectory,
            List<CorpusSourceRoot> sourceRoots) {
        Path capturedWorkingDirectory =
                Objects.requireNonNull(invocationWorkingDirectory, "invocationWorkingDirectory")
                        .toAbsolutePath()
                        .normalize();
        List<CorpusSourceRoot> immutableRoots = List.copyOf(sourceRoots);
        return ProtosClosureValue.nativeClosure(
                ProtosBuiltinDeclaration.TEST_TOOL_FILE_SELECTION_FACILITY_FILE_SELECTOR,
                (callActivation, supplied) ->
                        resolveFile(
                                callActivation,
                                supplied,
                                capturedWorkingDirectory,
                                immutableRoots));
    }

    /** Directory counterpart of {@link #fileSelector}. */
    public static ProtosClosureValue directorySelector(
            Path invocationWorkingDirectory,
            List<CorpusSourceRoot> sourceRoots) {
        Path capturedWorkingDirectory =
                Objects.requireNonNull(invocationWorkingDirectory, "invocationWorkingDirectory")
                        .toAbsolutePath()
                        .normalize();
        List<CorpusSourceRoot> immutableRoots = List.copyOf(sourceRoots);
        return ProtosClosureValue.nativeClosure(
                ProtosBuiltinDeclaration.TEST_TOOL_FILE_SELECTION_FACILITY_DIRECTORY_SELECTOR,
                (callActivation, supplied) ->
                        resolveDirectory(
                                callActivation,
                                supplied,
                                capturedWorkingDirectory,
                                immutableRoots));
    }

    /**
     * Source authority of one explicitly selected external project.
     *
     * <p>Source existence and registration authority stay separate: the project root is the only
     * physical root, but a logical source is authorized only after the Test Tool registered it from
     * the validated {@code tests.toml} descriptor, together with the canonical project CorpusId the
     * Test Tool derived from the validated PackageId. Registration reuses the exact-path, canonical
     * spelling, regular-source and symlink-alias checks of {@link #resolveAuthorizedSource} and
     * additionally requires the prepared package resolver's exact root-package SOURCE entry, so a
     * path crossing an owned package boundary is rejected even when it lies physically beneath the
     * project root. The pinned project backend serves source selection and captured-tree
     * verification only; fixture authority is authorized separately.
     */
    public static final class ProjectSources {
        private final Path projectRoot;
        private final ProtosNioReadOnlyTreeFilesystemBackend projectBackend;
        private final ProtosPackageRunDriver.Prepared prepared;
        private CorpusSourceRoot sourceRoot;
        private Set<String> registered;

        public ProjectSources(
                Path projectRoot,
                ProtosNioReadOnlyTreeFilesystemBackend projectBackend,
                ProtosPackageRunDriver.Prepared prepared) {
            this.projectRoot =
                    Objects.requireNonNull(projectRoot, "projectRoot").toAbsolutePath().normalize();
            this.projectBackend = Objects.requireNonNull(projectBackend, "projectBackend");
            this.prepared = Objects.requireNonNull(prepared, "prepared");
        }

        public String packageId() {
            return prepared.rootPackageId();
        }

        public Path projectRoot() {
            return projectRoot;
        }

        public synchronized String corpusId() {
            if (sourceRoot == null) {
                throw new IllegalStateException("project sources are not registered");
            }
            return sourceRoot.corpusId();
        }

        public synchronized List<CorpusSourceRoot> sourceRoots() {
            if (sourceRoot == null) {
                throw new IllegalStateException("project sources are not registered");
            }
            return List.of(sourceRoot);
        }

        public ProtosModuleResolver resolver() {
            return prepared.resolver();
        }

        /**
         * Registers the complete descriptor source set exactly once under the Tool-derived
         * CorpusId, validating every entry before any is authorized.
         */
        synchronized void register(String corpusId, List<String> sourcePaths) throws IOException {
            if (registered != null) {
                throw new IOException("project sources are already registered");
            }
            CorpusSourceRoot root = new CorpusSourceRoot(corpusId, projectRoot);
            LinkedHashSet<String> accepted = new LinkedHashSet<>();
            for (String sourcePath : sourcePaths) {
                if (!accepted.add(sourcePath)) {
                    throw new IOException("duplicate registered project source");
                }
                resolveAuthorizedSource(List.of(root), corpusId, sourcePath);
                prepared.entrySource(sourcePath);
            }
            sourceRoot = root;
            registered = Set.copyOf(accepted);
        }

        /** Physical locator of one registered source of this invocation's project corpus. */
        public synchronized Path requireRegistered(String corpusId, String sourcePath)
                throws IOException {
            if (registered == null
                    || !sourceRoot.corpusId().equals(corpusId)
                    || !registered.contains(sourcePath)) {
                throw new IOException("source is not registered in the selected project");
            }
            return resolveAuthorizedSource(List.of(sourceRoot), corpusId, sourcePath);
        }

        /** Exact root-package SOURCE identity of one registered source. */
        public ProtosModuleKey entrySource(String sourcePath) throws IOException {
            return prepared.entrySource(sourcePath);
        }
    }

    /**
     * The invocation's one-shot project source registration operation, private to the bundled
     * Test Tool. It accepts the Tool-derived canonical CorpusId String and one Array of canonical
     * relative source path Strings, validates the complete set before any declaration is
     * evaluated, and answers the project's bindings as built by {@code bindings} for the now
     * registered sources. Every rejection is an ordinary Error.
     */
    public static ProtosClosureValue sourceRegistration(
            ProjectSources sources,
            java.util.function.Function<ProjectSources, Object> bindings) {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(bindings, "bindings");
        return ProtosClosureValue.nativeClosure(
                ProtosBuiltinDeclaration.TEST_TOOL_FILE_SELECTION_FACILITY_SOURCE_REGISTRATION,
                (callActivation, supplied) ->
                        registerSources(callActivation, supplied, sources, bindings));
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static Object registerSources(
            ProtosActivation activation,
            List<?> supplied,
            ProjectSources sources,
            java.util.function.Function<ProjectSources, Object> bindings) {
        if (supplied.size() != 2
                || !(supplied.get(0) instanceof ProtosStringValue corpusId)
                || corpusId.value().isEmpty()
                || !(supplied.get(1) instanceof ProtosArrayValue paths)) {
            throw toolError(activation);
        }
        ArrayList<String> sourcePaths = new ArrayList<>();
        for (Object value : paths.indexedSnapshot()) {
            if (!(value instanceof ProtosStringValue path) || path.value().isEmpty()) {
                throw toolError(activation);
            }
            sourcePaths.add(path.value());
        }
        try {
            sources.register(corpusId.value(), sourcePaths);
        } catch (IOException | RuntimeException rejected) {
            throw toolError(activation);
        }
        return bindings.apply(sources);
    }

    /**
     * Resolves one fixture directory locator against the selected project root into an explicit
     * ordinary controlled-namespace read-only authorization.
     *
     * <p>A relative locator is resolved against the project root and an absolute one must name a
     * directory at or beneath it; the lexical confinement check is unchanged. The project root is
     * the trusted anchor and every component below it, including the final fixture root, must be
     * an ordinary directory observed without following links: a final or intermediate link,
     * junction or reparse indirection is rejected, and the corpus-root alias exception of the
     * source directory selection deliberately does not apply. This is a separately authorized ordinary
     * route, never a fallback from the secure project custody, which remains reserved for source
     * selection and captured-tree verification. The selection retains the selected base and
     * provider; each Case provisions its own independent custody from it.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection
            resolveFixtureDirectory(Path projectRoot, String locator) throws IOException {
        Objects.requireNonNull(projectRoot, "projectRoot");
        Objects.requireNonNull(locator, "locator");
        Path root = projectRoot.toAbsolutePath().normalize();
        final Path candidate;
        try {
            Path parsed = Path.of(locator);
            candidate =
                    (parsed.isAbsolute() ? parsed : root.resolve(parsed))
                            .toAbsolutePath()
                            .normalize();
        } catch (InvalidPathException invalid) {
            throw new IOException("invalid fixture directory locator", invalid);
        }
        if (locator.isEmpty() || !candidate.startsWith(root)) {
            throw new IOException("fixture directory escapes the selected project");
        }
        Path relative = root.relativize(candidate);
        ArrayList<String> components = new ArrayList<>();
        for (Path component : relative) {
            if (!component.toString().isEmpty()) {
                components.add(component.toString());
            }
        }
        return ProtosNioReadOnlyTreeFilesystemBackend.authorizeOrdinaryReadOnly(root, components);
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static Object resolveFile(
            ProtosActivation activation,
            List<?> supplied,
            Path invocationWorkingDirectory,
            List<CorpusSourceRoot> sourceRoots) {
        Path selectedPath =
                resolveSelectedPath(
                        activation,
                        supplied,
                        invocationWorkingDirectory);

        ProtosPrelude prelude =
                activation
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "file selection requires caller Core prelude"));

        ArrayList<Object> associations = new ArrayList<>();

        for (CorpusSourceRoot sourceRoot : sourceRoots) {
            Path root = sourceRoot.root();

            if (!selectedPath.startsWith(root)
                    || selectedPath.equals(root)) {
                continue;
            }

            Path relative = root.relativize(selectedPath);
            if (!isExactRegularSource(root, relative, selectedPath)) {
                continue;
            }

            ProtosArrayValue association =
                    prelude.newFrozenArray(
                            List.of(
                                    new ProtosStringValue(
                                            sourceRoot.corpusId()),
                                    new ProtosStringValue(
                                            logicalRelativePath(relative))));
            associations.add(association);
        }

        return prelude.newFrozenArray(associations);
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static Object resolveDirectory(
            ProtosActivation activation,
            List<?> supplied,
            Path invocationWorkingDirectory,
            List<CorpusSourceRoot> sourceRoots) {
        Path selectedPath =
                resolveSelectedPath(
                        activation,
                        supplied,
                        invocationWorkingDirectory);

        ProtosPrelude prelude =
                activation
                        .prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "directory selection requires caller Core prelude"));

        ArrayList<Object> associations = new ArrayList<>();

        for (CorpusSourceRoot sourceRoot : sourceRoots) {
            Path root = sourceRoot.root();

            if (!selectedPath.startsWith(root)) {
                continue;
            }

            Path relative = root.relativize(selectedPath);
            if (!isExactDirectory(root, relative, selectedPath)) {
                continue;
            }

            ProtosArrayValue association =
                    prelude.newFrozenArray(
                            List.of(
                                    new ProtosStringValue(
                                            sourceRoot.corpusId()),
                                    new ProtosStringValue(
                                            logicalRelativeDirectoryPath(
                                                    relative))));
            associations.add(association);
        }

        return prelude.newFrozenArray(associations);
    }

    private static Path resolveSelectedPath(
            ProtosActivation activation,
            List<?> supplied,
            Path invocationWorkingDirectory) {
        if (supplied.size() != 1
                || !(supplied.get(0)
                        instanceof ProtosStringValue selectedLocator)) {
            throw toolError(activation);
        }

        try {
            Path parsed = Path.of(selectedLocator.value());
            return (parsed.isAbsolute()
                            ? parsed
                            : invocationWorkingDirectory.resolve(parsed))
                    .toAbsolutePath()
                    .normalize();
        } catch (InvalidPathException failure) {
            throw toolError(activation);
        }
    }

    /**
     * Resolves one already-authorized logical corpus/source association back to
     * its exact physical source locator.
     *
     * <p>This is the inverse host-side operation of file selection. Physical
     * paths remain inside the host boundary; callers supply only the canonical
     * CorpusId and corpus-relative source path.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public static Path resolveAuthorizedSource(
            List<CorpusSourceRoot> sourceRoots,
            String corpusId,
            String sourcePath)
            throws IOException {
        Objects.requireNonNull(sourceRoots, "sourceRoots");
        Objects.requireNonNull(corpusId, "corpusId");
        Objects.requireNonNull(sourcePath, "sourcePath");

        if (corpusId.isEmpty() || sourcePath.isEmpty()) {
            throw new IOException(
                    "logical source association must not be empty");
        }

        Path resolved = null;

        for (CorpusSourceRoot sourceRoot : sourceRoots) {
            if (!sourceRoot.corpusId().equals(corpusId)) {
                continue;
            }

            if (resolved != null) {
                throw new IOException(
                        "duplicate Test Tool corpus source root: "
                                + corpusId);
            }

            final Path parsed;
            try {
                parsed = Path.of(sourcePath);
            } catch (InvalidPathException failure) {
                throw new IOException(
                        "invalid logical source path",
                        failure);
            }

            if (parsed.isAbsolute()) {
                throw new IOException(
                        "logical source path must be relative");
            }

            Path root = sourceRoot.root();
            Path candidate =
                    root.resolve(parsed)
                            .toAbsolutePath()
                            .normalize();

            if (!candidate.startsWith(root)
                    || candidate.equals(root)) {
                throw new IOException(
                        "logical source path escapes corpus root");
            }

            Path relative =
                    root.relativize(candidate);

            if (!logicalRelativePath(relative)
                    .equals(sourcePath)) {
                throw new IOException(
                        "logical source path is not canonical");
            }

            if (!isExactRegularSource(
                    root,
                    relative,
                    candidate)) {
                throw new IOException(
                        "logical source does not resolve to an exact regular source");
            }

            resolved = candidate;
        }

        if (resolved == null) {
            throw new IOException(
                    "unknown Test Tool corpus source association");
        }

        return resolved;
    }

    private static boolean isExactDirectory(
            Path root,
            Path relative,
            Path selectedPath) {
        try {
            /*
             * The configured corpus root itself is trusted host authority and
             * may be reached through an aliased installation path.
             */
            if (selectedPath.equals(root)) {
                return Files.isDirectory(selectedPath)
                        && Files.isReadable(selectedPath);
            }

            if (!Files.isDirectory(
                            selectedPath,
                            LinkOption.NOFOLLOW_LINKS)
                    || !Files.isReadable(selectedPath)) {
                return false;
            }

            Path realRoot = root.toRealPath();
            Path expectedReal =
                    realRoot.resolve(relative).normalize();
            Path selectedReal = selectedPath.toRealPath();

            return selectedReal.equals(expectedReal);
        } catch (IOException | SecurityException failure) {
            return false;
        }
    }

    private static boolean isExactRegularSource(
            Path root,
            Path relative,
            Path selectedPath) {
        try {
            if (!Files.isRegularFile(
                            selectedPath,
                            LinkOption.NOFOLLOW_LINKS)
                    || !Files.isReadable(selectedPath)) {
                return false;
            }

            /*
             * D151 generation 1 does not accept symlink/reparse aliases.
             *
             * The corpus root itself is host authority and may have been
             * reached through an aliased installation path. What must remain
             * exact is the selected path below that root.
             */
            Path realRoot = root.toRealPath();
            Path expectedReal =
                    realRoot.resolve(relative).normalize();
            Path selectedReal = selectedPath.toRealPath();

            return selectedReal.equals(expectedReal);
        } catch (IOException | SecurityException failure) {
            return false;
        }
    }

    private static String logicalRelativePath(Path relative) {
        String result = logicalPath(relative);

        if (result.isEmpty()) {
            throw new IllegalArgumentException(
                    "relative source path must not be empty");
        }

        return result;
    }

    private static String logicalRelativeDirectoryPath(Path relative) {
        return logicalPath(relative);
    }

    private static String logicalPath(Path relative) {
        StringBuilder result = new StringBuilder();

        for (Path component : relative) {
            if (!result.isEmpty()) {
                result.append('/');
            }
            result.append(component);
        }

        return result.toString();
    }

    private static ProtosSignalException toolError(
            ProtosActivation activation) {
        return new ProtosSignalException(
                ProtosCoreErrors.newError(activation));
    }
}
