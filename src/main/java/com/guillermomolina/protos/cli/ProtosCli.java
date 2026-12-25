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
package com.guillermomolina.protos.cli;

import com.guillermomolina.protos.execution.ProtosBuiltinDeclaration;
import com.guillermomolina.protos.execution.ProtosPosixProcessHandler;

import com.guillermomolina.protos.analysis.ProtosDocumentSnapshot;
import com.guillermomolina.protos.analysis.ProtosStaticMemberCompletionSite;
import com.guillermomolina.protos.execution.*;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.EntropyGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ClockGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ExecutionGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.TimingGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.FilesystemGrant;
import com.guillermomolina.protos.execution.ProtosStandaloneHostedExecution.ResolverGrant;
import com.guillermomolina.protos.lsp.ProtosLanguageServerMain;
import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.runtime.*;
import com.guillermomolina.protos.runtime.diagnostics.ProtosDiagnosticTrace;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.source.Source;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.graalvm.nativeimage.ImageInfo;
import org.jline.reader.*;
import org.jline.reader.impl.history.DefaultHistory;
import org.jline.terminal.*;

public final class ProtosCli {
    /**
     * Launcher-to-payload transport for the Native distribution identity. The
     * distribution launcher sets it from SOURCE.txt; Native Image has no JAR
     * manifest, so the package implementation version is absent there.
     */
    static final String IMPLEMENTATION_VERSION_ENV = "PROTOS_IMPLEMENTATION_VERSION";

    static final String REPL_HELP_COMMAND = ":help";
    static final String REPL_QUIT_COMMAND = ":quit";
    static final String REPL_EXIT_COMMAND = ":exit";
    static final List<String> REPL_COMMANDS =
            List.of(REPL_HELP_COMMAND, REPL_QUIT_COMMAND, REPL_EXIT_COMMAND);

    private static final Set<String> SUBCOMMANDS =
            Set.of("language-server", "debug", "run", "package", "test", "format", "lint");
    private static final Set<String> PACKAGE_METADATA_FILES =
            Set.of("package.toml", "protos.lock");
    private static final Set<String> PACKAGE_METADATA_STAGING_FILES =
            Set.of(".package.toml.stage", ".protos.lock.stage");
    private static final Set<String> PACKAGE_METADATA_MUTABLE_FILES =
            Set.of("package.toml", "protos.lock", ".package.toml.stage", ".protos.lock.stage");

    private final ExactPackageMaterializationProviderFactory
            exactPackageMaterializationProviderFactory;
    private final ProtosValueRenderer renderer = new ProtosValueRenderer();
    private final ProtosDiagnosticInspector diagnosticInspector = new ProtosDiagnosticInspector();
    /**
     * External foreign provider paths the user explicitly authorized for this invocation
     * (I085-A); empty unless {@code --foreign-provider-path} preceded a file, {@code -e}, or REPL
     * execution.
     */
    private List<Path> foreignProviderPaths = List.of();
    /**
     * Native libraries the host explicitly authorized for this invocation, as logical alias to
     * exact load name or absolute path; empty unless {@code --allow-library} preceded a file,
     * {@code -e}, or REPL execution. It is handed only to the {@code protos-ffm} provider.
     */
    private Map<String, String> allowedLibraries = Map.of();
    /**
     * Whether this invocation explicitly authorized {@code std:inspect} (CLI010); {@code false}
     * unless {@code --inspect} preceded a file, {@code -e}, or REPL execution.
     */
    private boolean inspectionAuthorized = false;

    /** Host Network grant of this application invocation only, selected or by default. */
    private boolean networkAuthorized = false;
    private boolean resolverAuthorized = false;

    /** Host Entropy grant of this application invocation only, selected or by default. */
    private boolean entropyAuthorized = false;
    private boolean clockAuthorized = false;
    private boolean timingAuthorized = false;
    private boolean executionAuthorized = false;
    /** The execution grant comes only from the default, so its provider loads on first use. */
    private boolean executionGrantedByDefault = false;
    /**
     * Host Filesystem grant of this application invocation only, selected or by default; reset by
     * every dispatch, so it never persists into another {@link #run} invocation.
     */
    private FilesystemGrant filesystemGrant = FilesystemGrant.NONE;

    private static final String ALLOW_FILESYSTEM_OPTION = "--allow-filesystem";
    private static final String ALLOW_FILESYSTEM_PREFIX = "--allow-filesystem=";
    private static final String FILESYSTEM_MODE_OPTION = "--filesystem-mode";
    private static final String FILESYSTEM_MODE_PREFIX = "--filesystem-mode=";
    private static final String FILESYSTEM_MODE_PORTABLE = "portable";
    private static final String FILESYSTEM_MODE_REINFORCED = "reinforced";
    private static final String FILESYSTEM_ASSURANCE_OPTION =
            "--assure-filesystem-ordinary-access-profile";
    private static final String FILESYSTEM_ASSURANCE_PREFIX =
            FILESYSTEM_ASSURANCE_OPTION + "=";
    private static final String ALLOW_HOST_PATHS_OPTION = "--allow-host-paths";
    /** Replaces the default application grants with only those the invocation selects. */
    private static final String RESTRICTED_OPTION = "--restricted";
    private static final String RESTRICTED_PREFIX = RESTRICTED_OPTION + "=";
    private static final String FILESYSTEM_DEFAULT_MIGRATION_WARNING =
            "protos: --allow-filesystem now selects portable confinement by default; use"
                    + " --filesystem-mode=reinforced to retain reinforced confinement."
                    + " Portable mode requires a host-controlled namespace.";

    public ProtosCli() {
        this(ProtosLocalExactPackageMaterializationProvider::forDistributionRoot);
    }

    ProtosCli(ExactPackageMaterializationProviderFactory exactPackageMaterializationProviderFactory) {
        this.exactPackageMaterializationProviderFactory =
                Objects.requireNonNull(
                        exactPackageMaterializationProviderFactory,
                        "exactPackageMaterializationProviderFactory");
    }

    @FunctionalInterface
    interface ExactPackageMaterializationProviderFactory {
        ProtosExactPackageMaterializationProvider create(Path distributionRoot);
    }

    /**
     * Stack budget of the dedicated guest carrier thread (BUG008); the value and its rationale
     * are owned by {@link ProtosStandaloneHostedExecution#GUEST_CALL_STACK_SIZE_BYTES}, shared
     * with JVM embedders, and reused by every other host thread in this package that drives guest
     * execution, such as {@link ProtosTestToolAsyncExecutionScope} per-Case carriers.
     */
    static final long GUEST_CALL_STACK_SIZE_BYTES =
            ProtosStandaloneHostedExecution.GUEST_CALL_STACK_SIZE_BYTES;

    static final String ALLOW_LIBRARY_OPTION = "--allow-library";
    private static final String FFM_PROVIDER_ID = "protos-ffm";

    /** The Test Tool's explicit interactive presentation selector. */
    static final String TEST_TOOL_PRESENTATION_OPTION = "--tui";

    /** Test Tool options whose next argument is always a literal operand. */
    private static final Set<String> TEST_TOOL_OPERAND_OPTIONS =
            Set.of(
                    "--jobs",
                    "--shard-count",
                    "--shard-run",
                    "--resource-catalog",
                    "--file",
                    "--directory",
                    "--case",
                    "--project",
                    "--group",
                    "--fixtures");

    /**
     * The fixed native library aliases of the interactive Test Tool's own Screen. They are
     * provider options of the Tool's RuntimeHost only, never invocation-wide permissions.
     */
    private static final Map<String, String> TEST_TOOL_PRESENTATION_LIBRARIES =
            Map.of(
                    "library.ncursesw", "libncursesw.so.6",
                    "library.libc", "libc.so.6");
    private static final Pattern LIBRARY_ALIAS =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");

    /**
     * Set only by the executable entry. Only then may an explicitly selected interactive Test
     * Tool invocation temporarily own the process-wide interrupt handler; programmatic
     * {@link #run} invocations never mutate it.
     */
    private boolean executableEntry;

    public static void main(String[] args) {
        ProtosCli cli = new ProtosCli();
        cli.executableEntry = true;
        int code = cli.run(args, System.in, System.out, System.err);
        if (code != 0) System.exit(code);
    }

    /**
     * The stream that guest writes to {@code stream} use. {@link System#out} and
     * {@link System#err} are PrintStreams, which suppress the IOException of a failed write, so the
     * executable writes guest output directly to their file descriptors. Programmatic
     * {@link #run} invocations keep the streams they supply.
     */
    private OutputStream guestStream(PrintStream stream) {
        if (executableEntry && stream == System.out) {
            return new FileOutputStream(FileDescriptor.out);
        }
        if (executableEntry && stream == System.err) {
            return new FileOutputStream(FileDescriptor.err);
        }
        return stream;
    }

    public int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        if (args.length > 0 && args[0].equals("lint")) {
            if (Arrays.stream(args).anyMatch(
                    value -> isCooperativeInterruptOption(value)
                            || value.equals("--allow-network")
                            || value.equals("--allow-resolver")
                            || value.startsWith("--allow-resolver=")
                            || value.equals("--allow-entropy")
                            || value.equals("--allow-clock")
                            || value.equals("--allow-timing")
                            || value.equals("--allow-execution")
                            || value.startsWith("--allow-execution=")
                            || isHostPathsOption(value)
                            || value.equals(ALLOW_LIBRARY_OPTION)
                            || isFilesystemOption(value)
                            || isRestrictedOption(value)
                            || value.equals("--service")
                            || value.startsWith("--service="))) {
                return usage(err, "application permissions and service mode are not available to bundled Tools");
            }
            // D195 lint is purely static: it runs on the calling thread without the guest
            // carrier, Polyglot Context, or Process that guest-executing commands need.
            try {
                return ProtosLintCommand.run(
                        Arrays.asList(args).subList(1, args.length), in, out, err);
            } catch (Throwable e) {
                return internalError(err, e);
            }
        }
        int[] exitCode = {70};
        Thread carrier =
                new Thread(
                        null,
                        () -> exitCode[0] = dispatchCommand(args, in, out, err),
                        "protos-cli-guest",
                        GUEST_CALL_STACK_SIZE_BYTES);
        carrier.start();
        try {
            carrier.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "protos CLI execution was interrupted", interrupted);
        }
        return exitCode[0];
    }

    /**
     * Resolves the public version identity: the packaged JVM manifest version
     * wins, then the Native distribution version, then {@code development}.
     */
    static String versionIdentity(String packageVersion, String distributionVersion) {
        return ProtosVersionIdentity.select(packageVersion, distributionVersion);
    }

    private int dispatchCommand(String[] args, InputStream in, PrintStream out, PrintStream err) {
        foreignProviderPaths = List.of();
        allowedLibraries = Map.of();
        inspectionAuthorized = false;
        networkAuthorized = false;
        resolverAuthorized = false;
        entropyAuthorized = false;
        clockAuthorized = false;
        timingAuthorized = false;
        executionAuthorized = false;
        executionGrantedByDefault = false;
        filesystemGrant = FilesystemGrant.NONE;
        try {
            // Relative grant roots resolve against the invocation directory, captured once here.
            Path invocationDirectory = Path.of("").toAbsolutePath();
            List<Path> providerPaths = new ArrayList<>();
            boolean providerPathsRequested = false;
            Map<String, String> libraries = new LinkedHashMap<>();
            boolean inspect = false;
            boolean cooperativeInterrupt = false;
            boolean allowNetwork = false;
            boolean allowResolver = false;
            boolean allowEntropy = false;
            boolean allowClock = false;
            boolean allowTiming = false;
            boolean allowExecution = false;
            boolean allowHostPaths = false;
            boolean restricted = false;
            Path grantedFilesystemRoot = null;
            // Provider-policy selection of the Filesystem grant; null means unspecified.
            String filesystemMode = null;
            // Explicit host assertion of the ordinary access profile; local to this invocation.
            boolean ordinaryAccessProfileAssured = false;
            String requestedService = null;
            int first = 0;
            while (first < args.length
                    && (isCooperativeInterruptOption(args[first])
                            || args[first].equals("--foreign-provider-path")
                            || args[first].equals(ALLOW_LIBRARY_OPTION)
                            || args[first].equals("--inspect")
                            || args[first].equals("--allow-network")
                            || args[first].equals("--allow-resolver")
                            || args[first].startsWith("--allow-resolver=")
                            || args[first].equals("--allow-entropy")
                            || args[first].equals("--allow-clock")
                            || args[first].equals("--allow-timing")
                            || args[first].equals("--allow-execution")
                            || args[first].startsWith("--allow-execution=")
                            || isHostPathsOption(args[first])
                            || isFilesystemOption(args[first])
                            || isRestrictedOption(args[first])
                            || args[first].equals("--service")
                            || args[first].startsWith("--service="))) {
                if (isRestrictedOption(args[first])) {
                    String invalid = restrictedOptionError(args[first], restricted);
                    if (invalid != null) {
                        return usage(err, invalid);
                    }
                    restricted = true;
                    first++;
                    continue;
                }
                if (args[first].startsWith(FILESYSTEM_ASSURANCE_PREFIX)) {
                    return usage(err, FILESYSTEM_ASSURANCE_OPTION + " does not accept a value");
                }
                if (args[first].equals(FILESYSTEM_ASSURANCE_OPTION)) {
                    if (ordinaryAccessProfileAssured) {
                        return usage(err, FILESYSTEM_ASSURANCE_OPTION + " may be given only once");
                    }
                    ordinaryAccessProfileAssured = true;
                    first++;
                    continue;
                }
                if (isCooperativeInterruptOption(args[first])) {
                    if (!args[first].equals("--cooperative-interrupt")) {
                        return usage(err, "--cooperative-interrupt accepts no value");
                    }
                    if (cooperativeInterrupt) {
                        return usage(err, "--cooperative-interrupt may be given only once");
                    }
                    if (!executableEntry) {
                        return usage(err, "--cooperative-interrupt is executable-only");
                    }
                    cooperativeInterrupt = true;
                    first++;
                    continue;
                }
                if (isFilesystemModeOption(args[first])) {
                    if (filesystemMode != null) {
                        return usage(err, "--filesystem-mode may be given only once");
                    }
                    try {
                        filesystemMode = filesystemMode(args[first]);
                    } catch (IllegalArgumentException invalid) {
                        return usage(err, invalid.getMessage());
                    }
                    first++;
                    continue;
                }
                if (isFilesystemGrantOption(args[first])) {
                    if (grantedFilesystemRoot != null) {
                        return usage(err, "--allow-filesystem may be given only once");
                    }
                    try {
                        grantedFilesystemRoot =
                                filesystemGrantRoot(args[first], invocationDirectory);
                    } catch (IllegalArgumentException invalid) {
                        return usage(err, invalid.getMessage());
                    }
                    first++;
                    continue;
                }
                if (args[first].equals("--service")
                        || args[first].startsWith("--service=")) {
                    if (requestedService != null) {
                        return usage(err, "--service may be given only once");
                    }
                    if (args[first].equals("--service")) {
                        return usage(err, "--service requires =<binding>");
                    }
                    requestedService =
                            args[first].substring("--service=".length());
                    if (!validServiceBinding(requestedService)) {
                        return usage(err, "invalid --service binding");
                    }
                    first++;
                    continue;
                }
                if (args[first].startsWith("--allow-resolver=")) {
                    return usage(err, "--allow-resolver accepts no value");
                }
                if (args[first].equals("--allow-resolver")) {
                    if (allowResolver) {
                        return usage(err, "--allow-resolver may be given only once");
                    }
                    allowResolver = true;
                    first++;
                    continue;
                }
                if (args[first].equals("--allow-network")) {
                    if (allowNetwork) {
                        return usage(err, "--allow-network may be given only once");
                    }
                    allowNetwork = true;
                    first++;
                    continue;
                }
                if (args[first].equals("--allow-entropy")) {
                    if (allowEntropy) {
                        return usage(err, "--allow-entropy may be given only once");
                    }
                    allowEntropy = true;
                    first++;
                    continue;
                }
                if (args[first].equals("--allow-timing")) {
                    if (allowTiming) {
                        return usage(err, "--allow-timing may be given only once");
                    }
                    allowTiming = true;
                    first++;
                    continue;
                }
                if (args[first].equals("--allow-clock")) {
                    if (allowClock) {
                        return usage(err, "--allow-clock may be given only once");
                    }
                    allowClock = true;
                    first++;
                    continue;
                }
                if (args[first].startsWith("--allow-execution=")) {
                    return usage(err, "--allow-execution accepts no value");
                }
                if (args[first].equals("--allow-execution")) {
                    if (allowExecution) {
                        return usage(err, "--allow-execution may be given only once");
                    }
                    allowExecution = true;
                    first++;
                    continue;
                }
                if (isHostPathsOption(args[first])) {
                    String invalid = hostPathsOptionError(args[first], allowHostPaths);
                    if (invalid != null) {
                        return usage(err, invalid);
                    }
                    allowHostPaths = true;
                    first++;
                    continue;
                }
                if (args[first].equals(ALLOW_LIBRARY_OPTION)) {
                    if (first + 1 >= args.length) {
                        return usage(err, ALLOW_LIBRARY_OPTION + " requires alias=target");
                    }
                    String invalid = addLibraryGrant(libraries, args[first + 1]);
                    if (invalid != null) {
                        return usage(err, invalid);
                    }
                    first += 2;
                    continue;
                }
                if (args[first].equals("--inspect")) {
                    if (inspect) {
                        return usage(err, "--inspect may be given only once");
                    }
                    inspect = true;
                    first += 1;
                    continue;
                }
                providerPathsRequested = true;
                String invalidProviderPath = addProviderPaths(providerPaths, args, first);
                if (invalidProviderPath != null) {
                    return usage(err, invalidProviderPath);
                }
                first += 2;
            }
            if (first > 0) {
                args = Arrays.copyOfRange(args, first, args.length);
                if (cooperativeInterrupt
                        && (args.length == 0
                                || (!args[0].equals("run") && !args[0].equals("-e")
                                        && (args[0].startsWith("-")
                                                || SUBCOMMANDS.contains(args[0]))))) {
                    return usage(err, "--cooperative-interrupt requires SOURCE, -e or ordinary run");
                }
                boolean notFileExecution =
                        args.length > 0
                                && !args[0].equals("-e")
                                && (args[0].startsWith("-") || SUBCOMMANDS.contains(args[0]));
                // Foreign provider paths and library authorizations also select the application
                // RuntimeHost of run and debug; --inspect does not.
                boolean applicationSubcommand =
                        args.length > 0 && (args[0].equals("run") || args[0].equals("debug"));
                // An explicitly selected interactive Test Tool presentation may load the
                // provider its own Screen needs; every other bundled Tool use stays rejected.
                boolean interactiveTestTool = false;
                if (args.length > 0 && args[0].equals("test")) {
                    String selectorError = testToolPresentationSelectorError(args);
                    if (selectorError != null) {
                        // A presentation preflight failure, not a launcher usage error.
                        err.println("Test tool error: " + selectorError);
                        return 1;
                    }
                    interactiveTestTool = testToolPresentationSelected(args);
                }
                boolean providerPathsRejected =
                        providerPathsRequested
                                && notFileExecution
                                && !applicationSubcommand
                                && !interactiveTestTool;
                if ((inspect || providerPathsRejected) && notFileExecution) {
                    return usage(
                            err,
                            (inspect && !providerPathsRejected
                                            ? "--inspect"
                                            : providerPathsRejected && !inspect
                                                    ? "--foreign-provider-path"
                                                    : "--inspect and --foreign-provider-path")
                                    + " applies only to file, -e, or REPL execution"
                                    + (providerPathsRejected && !inspect ? ", run or debug" : ""));
                }
                if (!libraries.isEmpty() && notFileExecution && !applicationSubcommand) {
                    return usage(
                            err,
                            ALLOW_LIBRARY_OPTION
                                    + " applies only to file, -e, REPL, run or debug execution");
                }
            }
            foreignProviderPaths = List.copyOf(providerPaths);
            allowedLibraries = Map.copyOf(libraries);
            inspectionAuthorized = inspect;
            networkAuthorized = allowNetwork;
            resolverAuthorized = allowResolver;
            entropyAuthorized = allowEntropy;
            clockAuthorized = allowClock;
            timingAuthorized = allowTiming;
            executionAuthorized = allowExecution;

            final boolean testToolCommand =
                    args.length > 0 && args[0].equals("test");

            if (args.length > 0
                    && SUBCOMMANDS.contains(args[0])
                    && !args[0].equals("debug")
                    && !args[0].equals("run")
                    && (allowResolver || allowNetwork
                            || allowEntropy || allowClock || allowTiming || allowExecution
                            || allowHostPaths
                            || restricted
                            || grantedFilesystemRoot != null
                            || filesystemMode != null
                            || ordinaryAccessProfileAssured
                            || requestedService != null
                            || Arrays.stream(args).anyMatch(
                                    value -> isCooperativeInterruptOption(value)
                                            || (!testToolCommand
                                                    && (value.equals("--allow-network")
                                                            || value.equals("--allow-resolver")
                                                            || value.startsWith("--allow-resolver=")))
                                            || value.equals("--allow-entropy")
                                            || value.equals("--allow-clock")
                                            || (!testToolCommand
                                                    && value.equals("--allow-timing"))
                                            || value.equals("--allow-execution")
                                            || value.startsWith("--allow-execution=")
                                            || isHostPathsOption(value)
                                            || value.equals(ALLOW_LIBRARY_OPTION)
                                            || isFilesystemOption(value)
                                            || isRestrictedOption(value)
                                            || value.equals("--service")
                                            || value.startsWith("--service=")))) {
                return usage(
                        err,
                        "application permissions and service mode are not available to bundled Tools");
            }

            if ((allowResolver || allowNetwork || allowEntropy || allowClock || allowTiming
                    || allowExecution
                    || allowHostPaths
                    || restricted
                    || grantedFilesystemRoot != null
                    || filesystemMode != null
                    || ordinaryAccessProfileAssured
                    || requestedService != null)
                    && args.length > 0
                    && (args[0].equals("--help")
                            || args[0].equals("-h")
                            || args[0].equals("--version")
                            || args[0].equals("-v"))) {
                return usage(err, "application options require application execution");
            }

            if (args.length == 0 || !(args[0].equals("run") || args[0].equals("debug"))) {
                // Outside run/debug the options before the input are the only option region.
                String assuranceError = filesystemAssuranceError(
                        ordinaryAccessProfileAssured, grantedFilesystemRoot, filesystemMode);
                if (assuranceError != null) {
                    return usage(err, assuranceError);
                }
                if (filesystemMode != null && grantedFilesystemRoot == null) {
                    return usage(err, "--filesystem-mode requires --allow-filesystem=<directory>");
                }
                filesystemGrant = filesystemGrant(
                        grantedFilesystemRoot, filesystemMode, ordinaryAccessProfileAssured, err);
                if (allowHostPaths) {
                    filesystemGrant = filesystemGrant.withHostPaths(invocationDirectory);
                }
                boolean applicationEntry =
                        args.length == 0
                                || args[0].equals("-e")
                                || (!args[0].startsWith("-") && !SUBCOMMANDS.contains(args[0]));
                if (applicationEntry && !restricted && requestedService == null) {
                    selectDefaultGrantsUnlessSelected(invocationDirectory, err);
                }
            }
            if (args.length == 0) {
                if (requestedService != null) {
                    return usage(err, "--service requires a source file");
                }
                return repl(in, out, err);
            }
            if (args.length == 1 && (args[0].equals("--help") || args[0].equals("-h"))) {
                help(out);
                return 0;
            }
            if (args.length == 1 && (args[0].equals("--version") || args[0].equals("-v"))) {
                out.println(
                        "Protos "
                                + versionIdentity(
                                        getClass().getPackage().getImplementationVersion(),
                                        System.getenv(IMPLEMENTATION_VERSION_ENV)));
                return 0;
            }
            if (args[0].equals("language-server")) {
                if (args.length != 1) {
                    return usage(err, "language-server accepts no arguments");
                }
                ProtosLanguageServerMain.run(in, out);
                return 0;
            }
            if (args[0].equals("debug") || args[0].equals("run")) {
                int entry = 1;
                while (entry < args.length
                        && (isCooperativeInterruptOption(args[entry])
                                || args[entry].equals("--foreign-provider-path")
                                || args[entry].equals(ALLOW_LIBRARY_OPTION)
                                || args[entry].equals("--allow-network")
                                || args[entry].equals("--allow-resolver")
                                || args[entry].startsWith("--allow-resolver=")
                                || args[entry].equals("--allow-entropy")
                                || args[entry].equals("--allow-clock")
                                || args[entry].equals("--allow-timing")
                                || args[entry].equals("--allow-execution")
                                || args[entry].startsWith("--allow-execution=")
                                || isHostPathsOption(args[entry])
                                || isFilesystemOption(args[entry])
                                || isRestrictedOption(args[entry])
                                || args[entry].equals("--service")
                                || args[entry].startsWith("--service="))) {
                    if (isCooperativeInterruptOption(args[entry])) {
                        if (!args[entry].equals("--cooperative-interrupt")) {
                            return usage(err, "--cooperative-interrupt accepts no value");
                        }
                        if (cooperativeInterrupt) {
                            return usage(err, "--cooperative-interrupt may be given only once");
                        }
                        if (!executableEntry) {
                            return usage(err, "--cooperative-interrupt is executable-only");
                        }
                        cooperativeInterrupt = true;
                    } else if (args[entry].equals("--foreign-provider-path")) {
                        String invalidProviderPath = addProviderPaths(providerPaths, args, entry);
                        if (invalidProviderPath != null) {
                            return usage(err, invalidProviderPath);
                        }
                        entry++;
                    } else if (args[entry].equals(ALLOW_LIBRARY_OPTION)) {
                        if (entry + 1 >= args.length) {
                            return usage(err, ALLOW_LIBRARY_OPTION + " requires alias=target");
                        }
                        String invalid = addLibraryGrant(libraries, args[entry + 1]);
                        if (invalid != null) {
                            return usage(err, invalid);
                        }
                        entry++;
                    } else if (isRestrictedOption(args[entry])) {
                        String invalid = restrictedOptionError(args[entry], restricted);
                        if (invalid != null) {
                            return usage(err, invalid);
                        }
                        restricted = true;
                    } else if (args[entry].startsWith(FILESYSTEM_ASSURANCE_PREFIX)) {
                        return usage(err, FILESYSTEM_ASSURANCE_OPTION + " does not accept a value");
                    } else if (args[entry].equals(FILESYSTEM_ASSURANCE_OPTION)) {
                        if (ordinaryAccessProfileAssured) {
                            return usage(err, FILESYSTEM_ASSURANCE_OPTION + " may be given only once");
                        }
                        ordinaryAccessProfileAssured = true;
                    } else if (isFilesystemModeOption(args[entry])) {
                        if (filesystemMode != null) {
                            return usage(err, "--filesystem-mode may be given only once");
                        }
                        try {
                            filesystemMode = filesystemMode(args[entry]);
                        } catch (IllegalArgumentException invalid) {
                            return usage(err, invalid.getMessage());
                        }
                    } else if (isFilesystemGrantOption(args[entry])) {
                        if (grantedFilesystemRoot != null) {
                            return usage(err, "--allow-filesystem may be given only once");
                        }
                        try {
                            grantedFilesystemRoot =
                                    filesystemGrantRoot(args[entry], invocationDirectory);
                        } catch (IllegalArgumentException invalid) {
                            return usage(err, invalid.getMessage());
                        }
                    } else if (args[entry].startsWith("--allow-resolver=")) {
                        return usage(err, "--allow-resolver accepts no value");
                    } else if (args[entry].equals("--allow-resolver")) {
                        if (allowResolver) {
                            return usage(err, "--allow-resolver may be given only once");
                        }
                        allowResolver = true;
                    } else if (args[entry].equals("--allow-network")) {
                        if (allowNetwork) {
                            return usage(err, "--allow-network may be given only once");
                        }
                        allowNetwork = true;
                    } else if (args[entry].equals("--allow-entropy")) {
                        if (allowEntropy) {
                            return usage(err, "--allow-entropy may be given only once");
                        }
                        allowEntropy = true;
                    } else if (args[entry].equals("--allow-clock")) {
                        if (allowClock) {
                            return usage(err, "--allow-clock may be given only once");
                        }
                        allowClock = true;
                    } else if (args[entry].equals("--allow-timing")) {
                        if (allowTiming) {
                            return usage(err, "--allow-timing may be given only once");
                        }
                        allowTiming = true;
                    } else if (args[entry].startsWith("--allow-execution=")) {
                        return usage(err, "--allow-execution accepts no value");
                    } else if (args[entry].equals("--allow-execution")) {
                        if (allowExecution) {
                            return usage(err, "--allow-execution may be given only once");
                        }
                        allowExecution = true;
                    } else if (isHostPathsOption(args[entry])) {
                        String invalid = hostPathsOptionError(args[entry], allowHostPaths);
                        if (invalid != null) {
                            return usage(err, invalid);
                        }
                        allowHostPaths = true;
                    } else {
                        if (requestedService != null) {
                            return usage(err, "--service may be given only once");
                        }
                        if (args[entry].equals("--service")) {
                            return usage(err, "--service requires =<binding>");
                        }
                        requestedService =
                                args[entry].substring("--service=".length());
                        if (!validServiceBinding(requestedService)) {
                            return usage(err, "invalid --service binding");
                        }
                    }
                    entry++;
                }

                if (entry >= args.length) {
                    return usage(
                            err,
                            args[0].equals("debug")
                                    ? "debug requires a source file"
                                    : "run requires a root-package logical entry");
                }
                if (args[entry].startsWith("-")) {
                    return usage(err, "unknown option: " + args[entry]);
                }

                if (cooperativeInterrupt
                        && (args[0].equals("debug") || requestedService != null)) {
                    return usage(err, "--cooperative-interrupt is unavailable to debug and services");
                }
                // Both option positions are merged before any RuntimeHost is opened.
                foreignProviderPaths = List.copyOf(providerPaths);
                allowedLibraries = Map.copyOf(libraries);
                networkAuthorized = allowNetwork;
                resolverAuthorized = allowResolver;
                entropyAuthorized = allowEntropy;
                clockAuthorized = allowClock;
                timingAuthorized = allowTiming;
                executionAuthorized = allowExecution;
                // Both option regions are merged before the mode is checked against the root.
                String assuranceError = filesystemAssuranceError(
                        ordinaryAccessProfileAssured, grantedFilesystemRoot, filesystemMode);
                if (assuranceError != null) {
                    return usage(err, assuranceError);
                }
                if (filesystemMode != null && grantedFilesystemRoot == null) {
                    return usage(err, "--filesystem-mode requires --allow-filesystem=<directory>");
                }
                filesystemGrant = filesystemGrant(
                        grantedFilesystemRoot, filesystemMode, ordinaryAccessProfileAssured, err);
                if (allowHostPaths) {
                    filesystemGrant = filesystemGrant.withHostPaths(invocationDirectory);
                }
                if (!restricted && requestedService == null) {
                    selectDefaultGrantsUnlessSelected(invocationDirectory, err);
                }
                if (args[0].equals("debug")) {
                    if (requestedService != null) {
                        return usage(err, "--service is not supported by debug");
                    }
                    return debugFile(
                            args[entry],
                            applicationArguments(args, entry + 1),
                            in,
                            out,
                            err);
                }
                return runWorkspaceApplication(
                        Path.of("").toAbsolutePath().normalize(),
                        args[entry],
                        applicationArguments(args, entry + 1),
                        in,
                        out,
                        err,
                        requestedService, filesystemGrant,
                        cooperativeInterrupt ? new StandaloneInterruption() : null);
            }
            if (args[0].equals("package")) {
                return runBundledPackageTool(args, in, out, err);
            }
            if (args[0].equals("test")) {
                return runBundledTestTool(args, in, out, err);
            }
            if (args[0].equals("format")) {
                if (args.length > 2) {
                    return usage(err, "format accepts at most one source file");
                }
                return formatDocument(args.length == 2 ? args[1] : null, in, out, err);
            }
            if (cooperativeInterrupt && requestedService != null) {
                return usage(err, "--cooperative-interrupt is unavailable to services");
            }
            if (args[0].equals("-e")) {
                if (requestedService != null) {
                    return usage(err, "--service is not supported by -e");
                }
                if (args.length < 2) return usage(err, "-e requires a source argument");
                return evalOneShot(
                        sourceFromCharacters(args[1], "<eval>"),
                        applicationArguments(args, 2),
                        in,
                        out,
                        err, cooperativeInterrupt ? new StandaloneInterruption() : null);
            }
            if (args[0].startsWith("-")) {
                return usage(err, "unknown option: " + args[0]);
            }

            Path sourcePath = Path.of(args[0]).toAbsolutePath().normalize();
            if (requestedService != null) {
                return evalFileService(
                        sourcePath,
                        requestedService,
                        applicationArguments(args, 1),
                        in,
                        out,
                        err);
            }
            Path entryFile;
            String src;
            try {
                entryFile = ProtosDirectFileModuleResolver.entryFile(sourcePath);
                src = Files.readString(entryFile, StandardCharsets.UTF_8);
            } catch (IOException e) {
                err.println(
                        "protos: cannot read "
                                + args[0]
                                + ": "
                                + e.getMessage());
                return 1;
            }
            return evalFileOneShot(
                    sourcePath,
                    entryFile,
                    src,
                    applicationArguments(args, 1),
                    in,
                    out,
                    err, cooperativeInterrupt ? new StandaloneInterruption() : null);
        } catch (ProtosStandaloneHostedExecution.FilesystemGrantProvisioningException
                | ProtosStandaloneHostedExecution.ExecutionGrantProvisioningException failure) {
            // Expected host provisioning failure before any guest source ran: application exit 1.
            err.println("protos: " + failure.getMessage());
            return 1;
        } catch (Throwable e) {
            return internalError(err, e);
        }
    }

    private static boolean isCooperativeInterruptOption(String value) {
        return value.equals("--cooperative-interrupt")
                || value.startsWith("--cooperative-interrupt=");
    }

    private static boolean isHostPathsOption(String value) {
        return value.equals(ALLOW_HOST_PATHS_OPTION)
                || value.startsWith(ALLOW_HOST_PATHS_OPTION + "=");
    }

    /** The usage diagnostic of one {@code --allow-host-paths}, or {@code null} when valid. */
    private static String hostPathsOptionError(String option, boolean alreadyGiven) {
        if (!option.equals(ALLOW_HOST_PATHS_OPTION)) {
            return ALLOW_HOST_PATHS_OPTION + " accepts no value";
        }
        return alreadyGiven ? ALLOW_HOST_PATHS_OPTION + " may be given only once" : null;
    }

    private static boolean isRestrictedOption(String value) {
        return value.equals(RESTRICTED_OPTION) || value.startsWith(RESTRICTED_PREFIX);
    }

    /** The usage diagnostic of one {@code --restricted} occurrence, or {@code null} when valid. */
    private static String restrictedOptionError(String option, boolean alreadyGiven) {
        if (!option.equals(RESTRICTED_OPTION)) {
            return RESTRICTED_OPTION + " accepts no value";
        }
        return alreadyGiven ? RESTRICTED_OPTION + " may be given only once" : null;
    }

    /**
     * Applies the default grants of a local application entry ({@code PROCESS_IO.md}, Standalone
     * CLI default application grants), unless this invocation selected any of those capabilities
     * itself. The set is closed: a new capability joins it only by changing the specification.
     * Callers exclude restricted invocations, services and bundled Tools.
     */
    private void selectDefaultGrantsUnlessSelected(Path invocationDirectory, PrintStream err) {
        if (networkAuthorized
                || resolverAuthorized
                || entropyAuthorized
                || clockAuthorized
                || timingAuthorized
                || executionAuthorized
                || filesystemGrant.granted()
                || filesystemGrant.hostPathsGranted()) {
            return;
        }
        networkAuthorized = true;
        resolverAuthorized = true;
        entropyAuthorized = true;
        clockAuthorized = true;
        timingAuthorized = true;
        String executionUnavailable = ProtosPosixProcessHandler.unavailableReason();
        if (executionUnavailable == null) {
            executionAuthorized = true;
            executionGrantedByDefault = true;
        } else {
            err.println(
                    "protos: default execution grant is unavailable: " + executionUnavailable);
        }
        filesystemGrant =
                FilesystemGrant.portableDirectoryIfAvailable(
                        invocationDirectory,
                        reason ->
                                err.println(
                                        "protos: default filesystem grant is unavailable: "
                                                + reason))
                        .withHostPaths(invocationDirectory);
    }

    private static boolean isFilesystemGrantOption(String value) {
        return value.equals(ALLOW_FILESYSTEM_OPTION) || value.startsWith(ALLOW_FILESYSTEM_PREFIX);
    }

    private static boolean isFilesystemModeOption(String value) {
        return value.equals(FILESYSTEM_MODE_OPTION) || value.startsWith(FILESYSTEM_MODE_PREFIX);
    }

    /**
     * The Filesystem grant root, its provider-policy selector or the ordinary access-profile
     * assertion. Valued forms of the assertion are recognized only to be rejected.
     */
    private static boolean isFilesystemOption(String value) {
        return isFilesystemGrantOption(value)
                || isFilesystemModeOption(value)
                || value.equals(FILESYSTEM_ASSURANCE_OPTION)
                || value.startsWith(FILESYSTEM_ASSURANCE_PREFIX);
    }

    /**
     * The usage diagnostic of a requested ordinary access-profile assertion whose explicit
     * root or explicit reinforced mode is missing, or {@code null} when none applies.
     */
    private static String filesystemAssuranceError(boolean assured, Path root, String mode) {
        if (!assured) {
            return null;
        }
        if (root == null) {
            return FILESYSTEM_ASSURANCE_OPTION + " requires --allow-filesystem=<directory>";
        }
        if (!FILESYSTEM_MODE_REINFORCED.equals(mode)) {
            return FILESYSTEM_ASSURANCE_OPTION + " requires --filesystem-mode=reinforced";
        }
        return null;
    }

    /**
     * Parses one {@code --filesystem-mode=portable|reinforced} option.
     *
     * @throws IllegalArgumentException with the usage diagnostic when the option is malformed
     */
    private static String filesystemMode(String option) {
        if (!option.startsWith(FILESYSTEM_MODE_PREFIX)) {
            throw new IllegalArgumentException("--filesystem-mode requires =portable or =reinforced");
        }
        String value = option.substring(FILESYSTEM_MODE_PREFIX.length());
        if (value.isEmpty()) {
            throw new IllegalArgumentException("--filesystem-mode requires =portable or =reinforced");
        }
        if (!value.equals(FILESYSTEM_MODE_PORTABLE) && !value.equals(FILESYSTEM_MODE_REINFORCED)) {
            throw new IllegalArgumentException("unknown --filesystem-mode: " + value);
        }
        return value;
    }

    /**
     * Parses one {@code --allow-filesystem=<directory>} option into an absolute host path,
     * resolving a relative value against the invocation directory. Only syntax is checked here;
     * existence, kind and secure acquisition are application bootstrap provisioning.
     *
     * @throws IllegalArgumentException with the usage diagnostic when the option is malformed
     */
    private static Path filesystemGrantRoot(String option, Path invocationDirectory) {
        if (!option.startsWith(ALLOW_FILESYSTEM_PREFIX)) {
            throw new IllegalArgumentException("--allow-filesystem requires =<directory>");
        }
        String value = option.substring(ALLOW_FILESYSTEM_PREFIX.length());
        if (value.isEmpty()) {
            throw new IllegalArgumentException("--allow-filesystem requires a non-empty directory");
        }
        try {
            return invocationDirectory.resolve(value).toAbsolutePath().normalize();
        } catch (InvalidPathException invalid) {
            throw new IllegalArgumentException("invalid --allow-filesystem directory: " + value);
        }
    }

    /**
     * The application Filesystem grant of one invocation (D280-P2): no root grants nothing; an
     * explicit reinforced mode selects the reinforced grant, which carries the host's explicit
     * ordinary access-profile assertion only when {@code ordinaryAccessProfileAssured} was given
     * and otherwise stays the unchanged reinforced grant; an explicit portable mode or no mode
     * selects the portable grant. An unqualified grant reports the changed default once, on the
     * diagnostic stream, before guest execution. No mode ever falls back to another, and the
     * assertion is never inferred from the root, its metadata or the mode.
     */
    private static FilesystemGrant filesystemGrant(
            Path root, String mode, boolean ordinaryAccessProfileAssured, PrintStream err) {
        if (root == null) {
            return FilesystemGrant.NONE;
        }
        if (FILESYSTEM_MODE_REINFORCED.equals(mode)) {
            return ordinaryAccessProfileAssured
                    ? FilesystemGrant.directoryWithOrdinaryAccessProfile(root)
                    : FilesystemGrant.directory(root);
        }
        if (mode == null) {
            err.println(FILESYSTEM_DEFAULT_MIGRATION_WARNING);
        }
        return FilesystemGrant.portableDirectory(root);
    }

    private static boolean validServiceBinding(String name) {
        try {
            List<TokenOccurrence> tokens =
                    new ProtosLexer(name).tokenizeOccurrences();
            return tokens.size() == 2
                    && tokens.get(0).token().type() == TokenType.IDENTIFIER
                    && tokens.get(0).span().startOffset() == 0
                    && tokens.get(0).span().endOffset() == name.length()
                    && tokens.get(1).token().type() == TokenType.EOF;
        } catch (ProtosLexer.LexicalError invalid) {
            return false;
        }
    }

    private int evalFileService(
            Path sourcePath,
            String binding,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        try (ProtosRootActorServiceSession service =
                ProtosRootActorServiceSession.openWithHost(
                        core(),
                        sourcePath,
                        binding,
                        applicationArguments,
                        in,
                        guestStream(out),
                        guestStream(err),
                        applicationNetworkGrant(),
                        applicationResolverGrant(),
                        applicationEntropyGrant(),
                        applicationClockGrant(),
                        applicationExecutionGrant(), applicationTimingGrant(),
                        filesystemGrant,
                        Map.of(),
                        this::openApplicationRuntimeHost,
                        (activation, process) ->
                                ProtosCliPrintFacility.install(
                                        activation, process, renderer))) {
            // D225-B1: READY is not termination and does not establish HTTP
            // listener readiness. The owning session remains alive.
            service.awaitRootActorTermination();
            if (service.failedFromRoot()) {
                err.println("Error: RootActor service terminated with an unhandled failure");
                return 1;
            }
            return 0;
        } catch (ProtosRootActorServiceSession.InitializationFailedException failure) {
            err.println("Error: " + failure.getMessage());
            return 1;
        } catch (IOException failure) {
            err.println("protos service: " + failure.getMessage());
            return 1;
        }
    }

    private static int internalError(PrintStream err, Throwable e) {
        err.println("Internal error: " + e);
        e.printStackTrace(err);
        return 70;
    }

    private int debugFile(
            String sourceArgument,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        Path sourcePath = Path.of(sourceArgument).toAbsolutePath().normalize();
        Path entryFile;
        String sourceText;
        try {
            entryFile = ProtosDirectFileModuleResolver.entryFile(sourcePath);
            sourceText = Files.readString(entryFile, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            err.println(
                    "protos debug: cannot read "
                            + sourceArgument
                            + ": "
                            + failure.getMessage());
            return 1;
        }

        Path core = core();
        try (ProtosDirectFileModuleResolver resolver =
                        new ProtosDirectFileModuleResolver(
                                sourcePath,
                                entryFile,
                                sourceText,
                                new ProtosStandardLibraryModuleResolver(core.getParent()));
                Session session =
                        debugSession(
                                core,
                                resolver,
                                applicationArguments,
                                in,
                                out,
                                err)) {
            return evalCanonicalDirectFile(resolver, session, err);
        } catch (IOException | RuntimeException failure) {
            err.println("protos debug: " + failure.getMessage());
            return 1;
        }
    }

    /**
     * D184 canonical formatter CLI adapter over {@link ProtosWholeDocumentFormatter}.
     *
     * <p>Reads one whole UTF-8 document from {@code sourceArgument}, or from stdin when it is
     * {@code null}, and never writes the filesystem. Input acquisition failures are reported
     * here with exit 1; genuine formatter/bootstrap failures propagate to the dispatch
     * internal-error boundary (exit 70) rather than being classified as invalid input.</p>
     */
    private int formatDocument(
            String sourceArgument,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        String documentId;
        String sourceText;
        try {
            if (sourceArgument == null) {
                documentId = "<stdin>";
                sourceText =
                        StandardCharsets.UTF_8
                                .newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(in.readAllBytes()))
                                .toString();
            } else {
                Path sourcePath = Path.of(sourceArgument).toAbsolutePath().normalize();
                if (!Files.exists(sourcePath)) {
                    throw new IOException("no such file");
                }
                if (!Files.isRegularFile(sourcePath)) {
                    throw new IOException("not a regular file");
                }
                documentId = sourcePath.toString();
                sourceText = Files.readString(sourcePath, StandardCharsets.UTF_8);
            }
        } catch (CharacterCodingException failure) {
            return formatInputFailure(sourceArgument, "malformed UTF-8 input", err);
        } catch (IOException | InvalidPathException failure) {
            return formatInputFailure(sourceArgument, failure.getMessage(), err);
        }

        Path core = core();
        ProtosWholeDocumentFormatter.Result result;
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            result =
                    ProtosWholeDocumentFormatter.format(
                            core,
                            ProtosToolchainRoots.formatterTool(core),
                            new ProtosStandardLibraryModuleResolver(core.getParent()),
                            new ProtosDocumentSnapshot(documentId, 0L, sourceText),
                            ignored -> {},
                            runtimeHost);
        }

        // The formatter owns the exact final newline; emit its characters verbatim.
        out.writeBytes(result.source().getBytes(StandardCharsets.UTF_8));
        out.flush();
        if (result.status() == ProtosWholeDocumentFormatter.Status.FAILURE) {
            err.println(
                    "protos format: "
                            + documentId
                            + ": source not formatted: "
                            + result.reason().orElseThrow());
            return 1;
        }
        return 0;
    }

    private static int formatInputFailure(
            String sourceArgument, String reason, PrintStream err) {
        err.println(
                "protos format: cannot read "
                        + (sourceArgument == null ? "<stdin>" : sourceArgument)
                        + ": "
                        + reason);
        return 1;
    }

    private Session debugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        Session session =
                createDebugSession(
                        core,
                        moduleResolver,
                        applicationArguments,
                        in,
                        out,
                        err,
                        applicationNetworkGrant(),
                        applicationResolverGrant(),
                        applicationEntropyGrant(),
                        applicationClockGrant(),
                        applicationExecutionGrant(), applicationTimingGrant(),
                        filesystemGrant);
        ProtosCliPrintFacility.install(
                session.activation(), session.process(), renderer);
        return session;
    }

    int runWorkspaceApplication(
            Path projectRoot,
            String entryLogicalModule,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err) {
        return runWorkspaceApplication(
                projectRoot, entryLogicalModule, applicationArguments,
                in, out, err, null);
    }

    int runWorkspaceApplication(
            Path projectRoot,
            String entryLogicalModule,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            String serviceBinding) {
        return runWorkspaceApplication(
                projectRoot,
                entryLogicalModule,
                applicationArguments,
                in,
                out,
                err,
                serviceBinding,
                filesystemGrant);
    }

    /**
     * Workspace application route under an explicit D248-B Filesystem grant. The grant reaches
     * only the final application Process; it is the selected host directory, never the project
     * root, and preflight, planning and package materialization never receive it.
     */
    int runWorkspaceApplication(
            Path projectRoot,
            String entryLogicalModule,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            String serviceBinding,
            FilesystemGrant applicationFilesystemGrant) {
        return runWorkspaceApplication(projectRoot, entryLogicalModule, applicationArguments,
                in, out, err, serviceBinding, applicationFilesystemGrant, null);
    }

    int runWorkspaceApplication(
            Path projectRoot,
            String entryLogicalModule,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            String serviceBinding,
            FilesystemGrant applicationFilesystemGrant,
            StandaloneInterruption interruption) {
        Objects.requireNonNull(applicationFilesystemGrant, "applicationFilesystemGrant");
        try (interruption) {
            try {
                Path core = core();
                Path distributionRoot = core.getParent().getParent();
                ProtosWorkspaceRunDriver.Request request =
                        new ProtosWorkspaceRunDriver.Request(
                                core,
                                distributionRoot.resolve("tools").resolve("package"),
                                projectRoot,
                                new ProtosStandardLibraryModuleResolver(core.getParent()),
                                entryLogicalModule,
                                applicationArguments,
                                ProtosStandaloneHostedExecution.HOST_ENVIRONMENT_NAME_DOMAIN,
                                ProtosStandaloneHostedExecution.hostEnvironmentEntries(),
                                ProtosStandaloneHostedExecution.readableBackend(in),
                                ProtosStandaloneHostedExecution.writableBackend(guestStream(out)),
                                ProtosStandaloneHostedExecution.writableBackend(guestStream(err)),
                                "UTF8",
                                "UTF8",
                                "UTF8",
                                applicationFilesystemGrant);
                ProtosExactPackageMaterializationProvider provider =
                        exactPackageMaterializationProviderFactory.create(distributionRoot);
                if (serviceBinding != null) {
                    boolean normal =
                            ProtosPackageRunDriver.executeService(
                                    request,
                                    provider,
                                    applicationNetworkGrant(),
                                    applicationResolverGrant(),
                                    applicationEntropyGrant(),
                                    applicationClockGrant(),
                                    applicationExecutionGrant(), applicationTimingGrant(),
                                    serviceBinding,
                                    this::openApplicationRuntimeHost);
                    if (!normal) {
                        err.println(
                                "Error: RootActor package service failed during bootstrap "
                                        + "or terminated with an unhandled failure");
                        return 1;
                    }
                    return 0;
                }

                ProtosProcessRuntime[] application = new ProtosProcessRuntime[1];
                ProtosExecutionOutcome outcome =
                        ProtosPackageRunDriver.execute(
                                request, provider, applicationNetworkGrant(),
                                applicationResolverGrant(),
                                applicationEntropyGrant(), applicationClockGrant(),
                                applicationExecutionGrant(), applicationTimingGrant(),
                                this::openApplicationRuntimeHost,
                                interruption == null ? null : interruption::install,
                                task -> application[0] = associateApplication(task, interruption),
                                interruption == null ? null : interruption::seal);

                return selectedExitCode(
                        interruption == null ? workspaceOutcomeExitCode(outcome, err)
                                : standaloneOutcomeExitCode(outcome, interruption, err),
                        application[0]);
            } catch (IOException failure) {
                reportRetainedGuestFailure(interruption, err);
                if (retainedHostFailure(interruption) != null
                        || (interruption != null && interruption.target() != null
                                && failure.getCause() instanceof RuntimeException cause
                                && !(cause instanceof ParseError) && !(cause instanceof ProtosSignalException))) {
                    return internalError(err, failure);
                }
                if (interruption != null) failure.printStackTrace(err);
                return workspaceHostFailureExitCode(failure, err);
            } catch (RuntimeException | Error failure) {
                reportRetainedGuestFailure(interruption, err);
                throw failure;
            } finally {
                if (interruption != null) interruption.seal();
            }
        } catch (RuntimeException | Error failure) {
            if (interruption != null && interruption.restorationFailed()) {
                return internalError(err, failure);
            }
            throw failure;
        }
    }

    /** Runs before the first guest instruction of an application that may select its exit code. */
    private static ProtosProcessRuntime associateApplication(
            ProtosTask rootTask, StandaloneInterruption interruption) {
        ProtosProcessRuntime process =
                rootTask.owner()
                        .currentActorForRuntime()
                        .flatMap(actor -> actor.processForRuntime())
                        .orElseThrow();
        process.admitExitCodeForRuntime(rootTask);
        if (interruption != null) interruption.associate(rootTask);
        return process;
    }

    /** The program's selection replaces only the launcher status of an ordinary completion. */
    private static int selectedExitCode(int launcherExitCode, ProtosProcessRuntime process) {
        return launcherExitCode == 0 ? process.exitCodeForRuntime() : launcherExitCode;
    }

    private int standaloneOutcomeExitCode(
            ProtosExecutionOutcome outcome, StandaloneInterruption interruption, PrintStream err) {
        if (outcome.state() == ProtosExecutionOutcome.State.FAILED) {
            reportUncaughtError(outcome, err);
            return 1;
        }
        if (interruption.requestedExitCode() != 0) return interruption.requestedExitCode();
        if (outcome.state() == ProtosExecutionOutcome.State.CANCELLED) {
            err.println("Runtime error: application root task was cancelled before entry completion");
            return 1;
        }
        return 0;
    }

    private static Throwable retainedHostFailure(StandaloneInterruption interruption) {
        ProtosTask task = interruption == null ? null : interruption.target();
        return task != null && task.state() == ProtosTask.State.FAILED
                && task.failure().orElse(null) instanceof Throwable failure ? failure : null;
    }

    /** Keep an already terminal guest failure visible if later host retirement fails. */
    private boolean reportRetainedGuestFailure(StandaloneInterruption interruption, PrintStream err) {
        ProtosTask task = interruption == null ? null : interruption.target();
        if (task != null && task.state() == ProtosTask.State.FAILED
                && task.failure().orElse(null) instanceof ProtosObjectValue error) {
            reportUncaughtError(ProtosExecutionOutcome.failed(
                    error, task.failureDiagnosticTraceForRuntime().orElse(null)), err);
            return true;
        }
        return false;
    }

    int workspaceOutcomeExitCode(
            ProtosExecutionOutcome outcome,
            PrintStream err) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(err, "err");

        return switch (outcome.state()) {
            case COMPLETED -> 0;
            case FAILED -> {
                reportUncaughtError(outcome, err);
                yield 1;
            }
            case CANCELLED -> {
                err.println(
                        "Runtime error: workspace application root task was cancelled "
                                + "before entry completion");
                yield 1;
            }
        };
    }

    static int workspaceHostFailureExitCode(
            IOException failure,
            PrintStream err) {
        Objects.requireNonNull(failure, "failure");
        Objects.requireNonNull(err, "err");

        err.println("protos run: " + failure.getMessage());
        return 1;
    }

    private int runBundledTestTool(
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws Exception {
        // Presentation selection is decided before any RuntimeHost, Screen or corpus exists.
        // The authoritative interpretation of every Test Tool option stays in the Tool.
        String selectorError = testToolPresentationSelectorError(args);
        if (selectorError != null) {
            // Presentation preflight failures share the Tool's exit 1 classification.
            err.println("Test tool error: " + selectorError);
            return 1;
        }
        boolean interactive = testToolPresentationSelected(args);
        Path invocationWorkingDirectory =
                Path.of("").toAbsolutePath().normalize();
        Path core = core();
        Path distributionRoot = core.getParent().getParent();
        Path testToolRoot = distributionRoot.resolve("tools").resolve("test");
        ProtosModuleResolver standardLibraryResolver =
                new ProtosStandardLibraryModuleResolver(core.getParent());
        ProtosModuleResolver logicalCaseFallbackResolver =
                new ProtosBundledToolModuleResolver(
                        "test",
                        testToolRoot,
                        testToolRoot.resolveSibling("shared"),
                        standardLibraryResolver);
        // With --tui the Tool host carries presentation-only native aliases, so Cases use one
        // separate shared host opened with the original non-interactive configuration.
        TestToolInvocationResources resources =
                new TestToolInvocationResources(
                        interactive ? this::openApplicationRuntimeHost : null);
        // Invocation-local interrupt state of the explicitly selected presentation only.
        TestToolInterruption interruption =
                interactive ? new TestToolInterruption(executableEntry) : null;
        Throwable primary = null;
        try {
            return runBundledTool(
                    "test",
                    "Test",
                    "Main",
                    interruption,
                    args,
                    in,
                    out,
                    err,
                    session -> {
                        if (interruption != null) {
                            installTestToolInterruption(session, interruption, err);
                        }
                        ProtosTestToolCatalogAcquisitionFacility.install(
                                session.activation,
                                invocationWorkingDirectory);
                        ProtosTestToolStalledCaseDiagnosticFacility stalledCaseDiagnostic =
                                ProtosTestToolStalledCaseDiagnosticFacility.install(
                                        session.activation, err);
                        boolean provisioned = false;
                        try {
                            // One invocation corpus is acquired lazily, after the bundled
                            // Test Tool parsed its options. Repository host provisioning happens
                            // only in repository mode; project preflight and project execution
                            // resources exist only in explicitly selected project mode.
                            installTestToolAcquisition(
                                    session,
                                    REPOSITORY_TEST_ACQUISITION_SLOT,
                                    resources,
                                    err,
                                    (caller, supplied) -> {
                                        if (!supplied.isEmpty()) {
                                            throw new ProtosSignalException(
                                                    ProtosCoreErrors.newError(caller));
                                        }
                                        return acquireRepositoryTestTool(
                                                session,
                                                core,
                                                distributionRoot,
                                                invocationWorkingDirectory,
                                                standardLibraryResolver,
                                                logicalCaseFallbackResolver,
                                                resources,
                                                err);
                                    });
                            installTestToolAcquisition(
                                    session,
                                    PROJECT_TEST_ACQUISITION_SLOT,
                                    resources,
                                    err,
                                    (caller, supplied) ->
                                            acquireProjectTestTool(
                                                    session,
                                                    caller,
                                                    supplied,
                                                    core,
                                                    distributionRoot,
                                                    invocationWorkingDirectory,
                                                    standardLibraryResolver,
                                                    logicalCaseFallbackResolver,
                                                    resources,
                                                    err));
                            provisioned = true;
                            return () -> {
                                try {
                                    stalledCaseDiagnostic.close();
                                } finally {
                                    resources.closeExecution();
                                }
                            };
                        } finally {
                            if (!provisioned) {
                                try {
                                    stalledCaseDiagnostic.close();
                                } finally {
                                    resources.closeExecution();
                                }
                            }
                        }
                    });
        } catch (Throwable failure) {
            primary = failure;
            throw failure;
        } finally {
            // The execution scope already awaited every admitted Case and the session retired its
            // runtime host; corpus filesystems and then verified dependency custody close now.
            try {
                resources.closeAcquired();
            } catch (Exception closeFailure) {
                if (primary == null) {
                    throw closeFailure;
                }
                primary.addSuppressed(closeFailure);
            } finally {
                // The interrupt handler stays owned until every invocation resource above was
                // released, Screen restoration and execution-scope drain included.
                if (interruption != null) {
                    try {
                        interruption.restore();
                    } catch (RuntimeException restoreFailure) {
                        if (primary == null) {
                            throw restoreFailure;
                        }
                        primary.addSuppressed(restoreFailure);
                    }
                }
            }
        }
    }

    /** Bootstrap slot of the interactive Test Tool's private interruption observation. */
    static final String TEST_TOOL_INTERRUPTION_SLOT = "testToolInterruption";

    /** The conventional exit status of a process ended by an interrupt (128 + SIGINT). */
    static final int INTERRUPTED_EXIT_CODE = 130;

    /**
     * Installs the private interruption observation of one interactive Test Tool invocation as a
     * bootstrap-local native Closure taking no arguments. The Tool's RootTask calls it before
     * acquiring the Screen: the first call retains that exact attached Task and, for the
     * executable entry only, installs the temporary interrupt handler; every call answers
     * whether an interrupt was accepted. A handler that cannot be installed is reported and
     * fails the caller as an ordinary Error, before any Screen exists.
     */
    private static void installTestToolInterruption(
            Session session, TestToolInterruption interruption, PrintStream err) {
        if (session.activation.context().hasLocalSlot(TEST_TOOL_INTERRUPTION_SLOT)) {
            throw new IllegalStateException(
                    "Test Tool interruption slot already exists: " + TEST_TOOL_INTERRUPTION_SLOT);
        }
        session.activation.context().createLocalSlot(
                TEST_TOOL_INTERRUPTION_SLOT,
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.CLI_INSTALL_TEST_TOOL_INTERRUPTION,
                        (caller, supplied) -> {
                            ProtosTask task = caller.taskForRuntime();
                            if (!supplied.isEmpty()
                                    || task == null
                                    || !interruption.admits(task)) {
                                throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
                            }
                            try {
                                return Boolean.valueOf(interruption.observe(task));
                            } catch (IllegalArgumentException unavailable) {
                                String message = unavailable.getMessage();
                                err.println(
                                        "Test tool error: interrupt handling unavailable"
                                                + (message == null ? "" : ": " + message));
                                err.flush();
                                throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
                            }
                        }));
    }

    /**
     * Whether a finished interactive Test Tool invocation reports an accepted interrupt: one was
     * requested and the Tool did not fail. A failure keeps its own diagnostic and exit status, and
     * an unrelated cancellation without an accepted interrupt keeps its existing mapping.
     */
    static boolean acceptedInterruptionExit(
            TestToolInterruption interruption, ProtosExecutionOutcome.State state) {
        Objects.requireNonNull(state, "state");
        return interruption != null
                && interruption.requested()
                && state != ProtosExecutionOutcome.State.FAILED;
    }

    /**
     * Invocation-local SIGINT and SIGTERM custody. The first accepted signal selects the exit
     * status and later ones change nothing. Requests and association share one monitor, while Task
     * cancellation runs outside it. Sealing precedes retirement; restoration follows retirement.
     */
    private static final class StandaloneInterruption implements AutoCloseable {
        private ProtosTask rootTask;
        /** The exit status of the first accepted signal; zero while none was accepted. */
        private int requestedExitCode;
        private boolean sealed;
        private boolean restorationFailed;
        private final Map<sun.misc.Signal, sun.misc.SignalHandler> previousHandlers =
                new LinkedHashMap<>();

        @TruffleBoundary
        synchronized void install() {
            if (!previousHandlers.isEmpty() || sealed) {
                throw new IllegalStateException("standalone interruption extent already started");
            }
            String architecture = System.getProperty("os.arch", "");
            if (!System.getProperty("os.name", "").equalsIgnoreCase("Linux")
                    || !(architecture.equals("amd64") || architecture.equals("x86_64"))) {
                throw new IllegalArgumentException(
                        "--cooperative-interrupt requires Linux x86-64");
            }
            registerHandlers("INT", "TERM");
        }

        /**
         * A refused registration propagates; closing then restores the handlers already replaced.
         * The host keeps a signal inherited as ignored in that state and reports no failure.
         */
        private synchronized void registerHandlers(String... signalNames) {
            for (String signalName : signalNames) {
                sun.misc.Signal signal = new sun.misc.Signal(signalName);
                previousHandlers.put(signal, sun.misc.Signal.handle(
                        signal, received -> request(128 + received.getNumber())));
            }
        }

        void associate(ProtosTask task) {
            boolean cancel;
            synchronized (this) {
                Objects.requireNonNull(task, "task");
                if (sealed || (rootTask != null && rootTask != task)) {
                    throw new IllegalStateException("standalone RootTask association is closed");
                }
                rootTask = task;
                cancel = requestedExitCode != 0;
            }
            if (cancel) task.requestCancellation();
        }

        void request(int exitCode) {
            ProtosTask target;
            synchronized (this) {
                if (sealed || requestedExitCode != 0) return;
                requestedExitCode = exitCode;
                target = rootTask;
            }
            if (target != null) target.requestCancellation();
        }

        synchronized void seal() {
            sealed = true;
        }

        synchronized int requestedExitCode() {
            return requestedExitCode;
        }

        synchronized boolean restorationFailed() {
            return restorationFailed;
        }

        synchronized ProtosTask target() {
            return rootTask;
        }

        /**
         * Retirement has finished; restore every exact handler once, including on failure and after
         * a partial registration. One failed restoration does not prevent the others.
         */
        @Override
        @TruffleBoundary
        public void close() {
            Map<sun.misc.Signal, sun.misc.SignalHandler> previous;
            synchronized (this) {
                sealed = true;
                previous = new LinkedHashMap<>(previousHandlers);
                previousHandlers.clear();
            }
            IllegalStateException failed = null;
            for (Map.Entry<sun.misc.Signal, sun.misc.SignalHandler> entry : previous.entrySet()) {
                try {
                    sun.misc.Signal.handle(entry.getKey(),
                            Objects.requireNonNull(entry.getValue(), "previous signal handler"));
                } catch (RuntimeException | Error failure) {
                    if (failed == null) {
                        failed = new IllegalStateException("cannot restore standalone "
                                + entry.getKey() + " handler", failure);
                    } else {
                        failed.addSuppressed(failure);
                    }
                }
            }
            synchronized (this) {
                rootTask = null;
                if (failed != null) restorationFailed = true;
            }
            if (failed != null) throw failed;
        }
    }

    /**
     * Interrupt state of exactly one interactive Test Tool invocation: whether an interrupt was
     * requested, the Tool's existing RootTask, and the interrupt handler replaced by the
     * executable entry, if any. The handler only records the first request and asks that RootTask
     * for cooperative cancellation, so the Tool's ordinary cleanup restores the Screen; it never
     * enters guest code, touches the Screen or ends the process, and a repeated interrupt during
     * that cleanup does nothing.
     */
    static final class TestToolInterruption {
        private final boolean ownsProcessHandler;
        private ProtosTask rootTask;
        private boolean requested;
        private boolean handlerInstalled;
        private sun.misc.SignalHandler previousHandler;

        TestToolInterruption(boolean ownsProcessHandler) {
            this.ownsProcessHandler = ownsProcessHandler;
        }

        /** Whether {@code task} is the retained RootTask, or none was retained yet. */
        synchronized boolean admits(ProtosTask task) {
            return rootTask == null || rootTask == task;
        }

        /**
         * Retains {@code task} on the first call, installing the handler when this invocation owns
         * it; answers whether an interrupt was requested.
         *
         * @throws IllegalArgumentException when the interrupt handler cannot be installed
         */
        synchronized boolean observe(ProtosTask task) {
            Objects.requireNonNull(task, "task");
            if (rootTask == null) {
                if (ownsProcessHandler) {
                    previousHandler =
                            sun.misc.Signal.handle(
                                    new sun.misc.Signal("INT"), signal -> request());
                    handlerInstalled = true;
                }
                rootTask = task;
            }
            return requested;
        }

        /**
         * Records the first interrupt request and requests cancellation of the retained RootTask;
         * later requests change nothing.
         */
        void request() {
            ProtosTask target;
            synchronized (this) {
                if (requested) {
                    return;
                }
                requested = true;
                target = rootTask;
            }
            if (target != null) {
                target.requestCancellation();
            }
        }

        synchronized boolean requested() {
            return requested;
        }

        synchronized boolean handlerInstalled() {
            return handlerInstalled;
        }

        /** Reinstalls the replaced handler, at most once. */
        void restore() {
            sun.misc.SignalHandler previous;
            synchronized (this) {
                if (!handlerInstalled) {
                    return;
                }
                handlerInstalled = false;
                previous = previousHandler;
                previousHandler = null;
            }
            sun.misc.Signal.handle(new sun.misc.Signal("INT"), previous);
        }
    }

    /** Bootstrap slot of the lazy official repository corpus acquisition. */
    static final String REPOSITORY_TEST_ACQUISITION_SLOT = "repositoryTestAcquisition";

    /** Bootstrap slot of the lazy explicitly selected external project acquisition. */
    static final String PROJECT_TEST_ACQUISITION_SLOT = "projectTestAcquisition";

    @FunctionalInterface
    private interface TestToolAcquisition {
        ProtosObjectValue acquire(ProtosActivation caller, List<?> supplied) throws IOException;
    }

    /**
     * Installs one invocation-scoped acquisition as a bootstrap-local native Closure. At most one
     * acquisition of either kind succeeds per invocation; a host failure is reported and fails the
     * Test Tool as an ordinary Error, never selecting another invocation corpus.
     */
    private static void installTestToolAcquisition(
            Session session,
            String slotName,
            TestToolInvocationResources resources,
            PrintStream err,
            TestToolAcquisition acquisition) {
        if (session.activation.context().hasLocalSlot(slotName)) {
            throw new IllegalStateException("Test Tool acquisition slot already exists: " + slotName);
        }
        session.activation.context().createLocalSlot(
                slotName,
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.CLI_TEST_TOOL_ACQUISITION,
                        (caller, supplied) -> {
                            if (!resources.beginAcquisition()) {
                                throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
                            }
                            try {
                                return acquisition.acquire(caller, supplied);
                            } catch (ProtosTaskCancellationException cancelled) {
                                throw cancelled;
                            } catch (ProtosSignalException signalled) {
                                throw signalled;
                            } catch (IOException | RuntimeException | Error failure) {
                                // A host failure must not leave the Tool root task non-terminal:
                                // report it and fail the caller as an ordinary Error.
                                String message = failure.getMessage();
                                err.println(
                                        "Test tool error: "
                                                + failure.getClass().getName()
                                                + (message == null ? "" : ": " + message));
                                err.flush();
                                throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
                            }
                        }));
    }

    /**
     * Official repository acquisition: the existing repository host provisioning, unchanged in
     * content and semantics, performed only when the repository corpus is selected.
     */
    private ProtosObjectValue acquireRepositoryTestTool(
            Session session,
            Path core,
            Path distributionRoot,
            Path invocationWorkingDirectory,
            ProtosModuleResolver standardLibraryResolver,
            ProtosModuleResolver logicalCaseFallbackResolver,
            TestToolInvocationResources resources,
            PrintStream err)
            throws IOException {
        Path testsRoot = distributionRoot.resolve("tests");
        Path conformanceRoot = testsRoot.resolve("conformance");
        Path processSnapshotRoot = conformanceRoot.resolve("process");
        Path libraryRoot = testsRoot.resolve("library");
        Path packageTomlRoot =
                testsRoot.resolve("package-tool").resolve("toml-syntax");
        Path packageToolVersionRoot =
                testsRoot.resolve("package-tool").resolve("version");
        Path packageToolLockRoot =
                testsRoot.resolve("package-tool").resolve("lock");
        Path packageToolResolutionInputRoot =
                testsRoot.resolve("package-tool").resolve("resolution-input");
        Path packageToolContentIdentityRoot =
                testsRoot.resolve("package-tool").resolve("content-identity");
        Path packageToolResolutionInputLockRoot =
                testsRoot.resolve("package-tool").resolve("resolution-input-lock");
        Path packageToolResolutionRootRoot =
                testsRoot.resolve("package-tool").resolve("resolution-root");
        Path packageToolExecutionPlanRoot =
                testsRoot.resolve("package-tool").resolve("execution-plan");
        Path packageToolProjectProjectionRoot =
                testsRoot.resolve("package-tool").resolve("project-projection");
        Path actorRoot = conformanceRoot.resolve("actor");
        Path actorModulesRoot = actorRoot.resolve("modules");
        Path groupRoot = conformanceRoot.resolve("group");
        Path groupModulesRoot = groupRoot.resolve("modules");

        List<ProtosTestToolFileSelectionFacility.CorpusSourceRoot>
                fileSelectionSourceRoots =
                        List.of(
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/conformance",
                                        conformanceRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/process-snapshot",
                                        processSnapshotRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/actor",
                                        actorRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/group",
                                        groupRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-toml",
                                        packageTomlRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/uri",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/csv",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/cli",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/math/integer",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/math/linear-algebra",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/crypto/sha256",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/ffi",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/crypto/hmac_sha256",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/text/base64url",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/crypto/password",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/auth/jwt",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/network/ip-addresses",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/network/ip-endpoints",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/network/resolvers",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/semver",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/datetime",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/regex",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/logging",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/http",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/tls",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/library/terminal",
                                        libraryRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/version",
                                        packageToolVersionRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/lock",
                                        packageToolLockRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/resolution-input",
                                        packageToolResolutionInputRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/content-identity",
                                        packageToolContentIdentityRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/resolution-input-lock",
                                        packageToolResolutionInputLockRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/resolution-root",
                                        packageToolResolutionRootRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/execution-plan",
                                        packageToolExecutionPlanRoot),
                                new ProtosTestToolFileSelectionFacility.CorpusSourceRoot(
                                        "protos/corpus/package-tool/project-projection",
                                        packageToolProjectProjectionRoot));

        Path packageToolRoot = distributionRoot.resolve("tools").resolve("package");
        ProtosModuleResolver actorLogicalCaseFallbackResolver =
                new ProtosExactModuleOverlayResolver(
                        Map.of(
                                "workers",
                                new ProtosExactModuleOverlayResolver.ExactModule(
                                        ProtosModuleKey.source("tool002-actor:workers"),
                                        actorModulesRoot.resolve("workers.protos"))),
                        logicalCaseFallbackResolver);
        // TOOL009-C Slice 4 infrastructure: the Group-flavored suite-native logical
        // Case route reuses the same ordinary bundled Test Tool fallback resolver,
        // overlaid with the Group-specific "workers" module exactly as groupPrelude
        // below does, so Actor.spawn("workers", ...)/Actor.group(...) inside a
        // selected Test body resolves the Group-flavored blueprint set instead of
        // falling back to the ordinary test resolver.
        ProtosModuleResolver groupLogicalCaseFallbackResolver =
                new ProtosExactModuleOverlayResolver(
                        Map.of(
                                "workers",
                                new ProtosExactModuleOverlayResolver.ExactModule(
                                        ProtosModuleKey.source("tool002-group:workers"),
                                        groupModulesRoot.resolve("workers.protos"))),
                        logicalCaseFallbackResolver);
        ProtosPrelude packagePrelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                core,
                                new ProtosBundledToolModuleResolver(
                                        "package",
                                        packageToolRoot, (packageToolRoot).resolveSibling("shared"),
                                        standardLibraryResolver));
        // I151_B56_PACKAGE_SOURCE_ROUTING:
        // The host grants exact SOURCE entrances to selected Package Cases.
        // Package-owned transitives are resolved by the Package resolver,
        // never by the Test Tool's external Case resolver or an exact overlay.
        ProtosBundledToolModuleResolver packageCaseSourceResolver =
                new ProtosBundledToolModuleResolver(
                        "package",
                        packageToolRoot,
                        packageToolRoot.resolveSibling("shared"),
                        standardLibraryResolver);

        Set<String> packageCaseEntrances = Set.of(
                        "tool-source:package/ContentIdentity.protos",
                        "tool-source:package/DependencyConstraint.protos",
                        "tool-source:package/ExecutionPlan.protos",
                        "tool-source:package/FreshVersionSelection.protos",
                        "tool-source:package/LockDocument.protos",
                        "tool-source:package/LockFile.protos",
                        "tool-source:package/LockSyntax.protos",
                        "tool-source:package/ManifestCommand.protos",
                        "tool-source:package/ManifestSchemaV1.protos",
                        "tool-source:package/MetadataPublication.protos",
                        "tool-source:package/ProjectDocument.protos",
                        "tool-source:package/ProjectFile.protos",
                        "tool-source:package/ProjectMetadata.protos",
                        "tool-source:package/ReleaseVersion.protos",
                        "tool-source:package/ResolutionInput.protos",
                        "tool-source:package/ResolutionRoot.protos",
                        "tool-source:package/RetainedVersionSelection.protos",
                        "tool-source:package/RuntimeNames.protos"
        );

        ProtosModuleResolver packageLogicalCaseFallbackResolver =
                new ProtosModuleResolver() {
                    @Override
                    public ProtosModuleKey resolve(
                            String specifier,
                            java.util.Optional<ProtosModuleKey> importer)
                            throws Exception {
                        if (packageCaseEntrances.contains(specifier)) {
                            String logicalName =
                                    specifier.substring(
                                            "tool-source:package/".length(),
                                            specifier.length() - ".protos".length());

                            return ProtosBundledToolModuleResolver.toolSourceKey(
                                    "package", logicalName);
                        }

                        if (importer.isPresent()) {
                            ProtosModuleKey origin = importer.orElseThrow();
                            if (origin.isSource()
                                    && origin.canonicalId()
                                            .startsWith("bundled-tool:package/")) {
                                return packageCaseSourceResolver.resolve(
                                        specifier, importer);
                            }
                        }

                        return logicalCaseFallbackResolver.resolve(
                                specifier, importer);
                    }

                    @Override
                    public ProtosModuleSource loadSource(ProtosModuleKey key)
                            throws Exception {
                        if (key.isSource()
                                && key.canonicalId()
                                        .startsWith("bundled-tool:package/")) {
                            return packageCaseSourceResolver.loadSource(key);
                        }

                        return logicalCaseFallbackResolver.loadSource(key);
                    }
                };
        ProtosPrelude actorPrelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                core,
                                new ProtosExactModuleOverlayResolver(
                                        Map.of(
                                                "workers",
                                                new ProtosExactModuleOverlayResolver.ExactModule(
                                                        ProtosModuleKey.source("tool002-actor:workers"),
                                                        actorModulesRoot.resolve("workers.protos"))),
                                        standardLibraryResolver));
        ProtosPrelude groupPrelude =
                new ProtosCoreBootstrap()
                        .bootstrap(
                                core,
                                new ProtosExactModuleOverlayResolver(
                                        Map.of(
                                                "workers",
                                                new ProtosExactModuleOverlayResolver.ExactModule(
                                                        ProtosModuleKey.source("tool002-group:workers"),
                                                        groupModulesRoot.resolve("workers.protos"))),
                                        standardLibraryResolver));
        ProtosNioReadOnlyTreeFilesystemBackend filesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(conformanceRoot));
        ProtosNioReadOnlyTreeFilesystemBackend processSnapshotFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(processSnapshotRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageTomlFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageTomlRoot));
        ProtosNioReadOnlyTreeFilesystemBackend actorFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(actorRoot));
        ProtosNioReadOnlyTreeFilesystemBackend groupFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(groupRoot));
        ProtosNioReadOnlyTreeFilesystemBackend libraryFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(libraryRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolVersionFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolVersionRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolLockFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolLockRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolResolutionInputFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolResolutionInputRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolContentIdentityFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolContentIdentityRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolResolutionInputLockFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolResolutionInputLockRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolResolutionRootFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolResolutionRootRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolExecutionPlanFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolExecutionPlanRoot));
        ProtosNioReadOnlyTreeFilesystemBackend packageToolProjectProjectionFilesystemBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(packageToolProjectProjectionRoot));
        resources.execution(
                ProtosTestToolAsyncExecutionScope.installWithProjectTreeAuthorities(
                        session.activation,
                        resources.caseRuntimeHost(session.runtimeHost),
                        core,
                        logicalCaseFallbackResolver,
                        actorLogicalCaseFallbackResolver,
                        groupLogicalCaseFallbackResolver,
                        packageLogicalCaseFallbackResolver,
                        fileSelectionSourceRoots,
                        actorPrelude,
                        groupPrelude,
                        packagePrelude,
                        packageToolContentIdentityRoot.resolve("cases"),
                        packageToolResolutionInputLockRoot.resolve("cases"),
                        packageToolResolutionRootRoot.resolve("cases"),
                        packageToolExecutionPlanRoot.resolve("cases"),
                        packageToolProjectProjectionRoot.resolve("cases"),
                        err));
        installBundledToolFilesystem(
                session, "filesystem", filesystemBackend);
        installBundledToolFilesystem(
                session,
                "processSnapshotFilesystem",
                processSnapshotFilesystemBackend);
        installBundledToolFilesystem(
                session, "actorFilesystem", actorFilesystemBackend);
        installBundledToolFilesystem(
                session, "groupFilesystem", groupFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageTomlFilesystem",
                packageTomlFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "libraryFilesystem",
                libraryFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolVersionFilesystem",
                packageToolVersionFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolLockFilesystem",
                packageToolLockFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolResolutionInputFilesystem",
                packageToolResolutionInputFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolContentIdentityFilesystem",
                packageToolContentIdentityFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolResolutionInputLockFilesystem",
                packageToolResolutionInputLockFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolResolutionRootFilesystem",
                packageToolResolutionRootFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolExecutionPlanFilesystem",
                packageToolExecutionPlanFilesystemBackend);
        installBundledToolFilesystem(
                session,
                "packageToolProjectProjectionFilesystem",
                packageToolProjectProjectionFilesystemBackend);
        ProtosTestCorpusRegistry.install(session.activation);
        ProtosTestExecutionRequirementRegistry.install(session.activation);
        ProtosTestToolFileSelectionFacility.install(
                session.activation,
                invocationWorkingDirectory,
                fileSelectionSourceRoots);

        ProtosObjectValue binding = new ProtosObjectValue(ProtosObjectValue.rootObject());
        binding.createLocalSlot(
                "corpusBindings",
                requiredBootstrapSlot(session, ProtosTestCorpusRegistry.REGISTRY_SLOT));
        binding.createLocalSlot(
                "executionRequirementBindings",
                requiredBootstrapSlot(session, ProtosTestExecutionRequirementRegistry.REGISTRY_SLOT));
        binding.createLocalSlot(
                "discovery",
                requiredBootstrapSlot(session, ProtosTestLogicalCaseDiscoveryFacility.BOOTSTRAP_SLOT));
        binding.createLocalSlot(
                "fileSourceResolver",
                requiredBootstrapSlot(session, ProtosTestToolFileSelectionFacility.BOOTSTRAP_SLOT));
        binding.createLocalSlot(
                "directorySourceResolver",
                requiredBootstrapSlot(
                        session, ProtosTestToolFileSelectionFacility.DIRECTORY_BOOTSTRAP_SLOT));
        binding.freeze();
        return binding;
    }

    private static Object requiredBootstrapSlot(Session session, String slotName) {
        return session.activation
                .context()
                .readLocalSlot(slotName)
                .orElseThrow(
                        () -> new IllegalStateException("missing Test Tool facility: " + slotName));
    }

    /**
     * Explicitly selected external project acquisition. The project root is resolved from the
     * invocation working directory without ancestor search; an invalid root fails instead of
     * selecting the repository corpus. The existing Package Tool validation and verified local
     * dependency materialization prepare the existing package resolver; nothing is installed,
     * downloaded, updated or newly resolved. The returned frozen binding exposes the validated
     * package ID, the read-only project planning Filesystem (to the Test Tool only) and the
     * existing discovery, source-selection and logical execution facilities bound to this project.
     */
    private ProtosObjectValue acquireProjectTestTool(
            Session session,
            ProtosActivation caller,
            List<?> supplied,
            Path core,
            Path distributionRoot,
            Path invocationWorkingDirectory,
            ProtosModuleResolver standardLibraryResolver,
            ProtosModuleResolver testToolResolver,
            TestToolInvocationResources resources,
            PrintStream err)
            throws IOException {
        if (supplied.size() != 5
                || !(supplied.get(0) instanceof ProtosStringValue projectLocator)
                || projectLocator.value().isEmpty()
                || !(supplied.get(1) instanceof ProtosStringValue
                        || supplied.get(1) == ProtosNullValue.INSTANCE)
                || !(supplied.get(2) instanceof Boolean allowTiming)
                || !(supplied.get(3) instanceof Boolean allowNetwork)
                || !(supplied.get(4) instanceof Boolean allowResolver)) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
        String fixturesLocator =
                supplied.get(1) instanceof ProtosStringValue fixtures ? fixtures.value() : null;

        final Path projectRoot;
        try {
            Path parsed = Path.of(projectLocator.value());
            projectRoot =
                    (parsed.isAbsolute() ? parsed : invocationWorkingDirectory.resolve(parsed))
                            .toAbsolutePath()
                            .normalize();
        } catch (InvalidPathException invalid) {
            throw new IOException("invalid project locator", invalid);
        }
        if (!Files.isDirectory(projectRoot)) {
            throw new IOException("selected project is not a directory: " + projectRoot);
        }
        if (rejectLegacyPackageManifest(projectRoot, err)) {
            throw new IOException("selected project carries a forbidden protos.toml");
        }
        for (String required : List.of("package.toml", "protos.lock", "tests.toml")) {
            if (!Files.isRegularFile(projectRoot.resolve(required), LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("selected project has no " + required);
            }
        }

        ProtosPackageRunDriver.Prepared prepared =
                resources.retain(
                        ProtosPackageRunDriver.prepare(
                                core,
                                distributionRoot.resolve("tools").resolve("package"),
                                projectRoot,
                                standardLibraryResolver,
                                testToolResolver,
                                exactPackageMaterializationProviderFactory.create(
                                        distributionRoot)));

        ProtosNioReadOnlyTreeFilesystemBackend projectBackend =
                resources.retain(new ProtosNioReadOnlyTreeFilesystemBackend(projectRoot));
        if (!projectBackend.secureConfinementAvailable()) {
            throw new IOException("secure project confinement is unavailable");
        }
        ProtosFilesystemValue planningFilesystem =
                bundledToolFilesystem(session, projectBackend);

        ProtosTestToolFileSelectionFacility.ProjectSources sources =
                new ProtosTestToolFileSelectionFacility.ProjectSources(
                        projectRoot, projectBackend, prepared);
        // Explicit ordinary controlled-namespace fixture authorization; it is independent of the
        // secure project custody above, which keeps serving source selection only.
        ProtosNioReadOnlyTreeFilesystemBackend.OrdinaryReadOnlySelection fixture =
                fixturesLocator == null
                        ? null
                        : ProtosTestToolFileSelectionFacility.resolveFixtureDirectory(
                                projectRoot, fixturesLocator);

        ProtosTestToolAsyncExecutionScope executionScope =
                resources.execution(
                        ProtosTestToolAsyncExecutionScope.openProject(
                                resources.caseRuntimeHost(session.runtimeHost),
                                core,
                                // Grants stay immutable authorization data here; live Network
                                // and Resolver capabilities exist only per admitted Case.
                                new ProtosTestLogicalCaseExecutionFacility.ProjectExecution(
                                        sources,
                                        fixture,
                                        allowTiming,
                                        allowNetwork,
                                        allowResolver)));
        Object logicalCaseExecution = executionScope.projectLogicalCaseExecution();

        // The CorpusId is derived by the Test Tool from the validated PackageId and supplied once
        // to the private registration Closure; the project bindings exist only afterwards.
        ProtosObjectValue binding = new ProtosObjectValue(ProtosObjectValue.rootObject());
        binding.createLocalSlot("packageId", new ProtosStringValue(prepared.rootPackageId()));
        binding.createLocalSlot("filesystem", planningFilesystem);
        binding.createLocalSlot(
                "registerSources",
                ProtosTestToolFileSelectionFacility.sourceRegistration(
                        sources,
                        registered ->
                                projectBindings(
                                        registered,
                                        session.runtimeHost,
                                        planningFilesystem,
                                        logicalCaseExecution,
                                        core,
                                        invocationWorkingDirectory,
                                        err)));
        binding.freeze();
        return binding;
    }

    /** The existing registry and facility shapes, bound to the registered project corpus. */
    private static ProtosObjectValue projectBindings(
            ProtosTestToolFileSelectionFacility.ProjectSources sources,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosFilesystemValue planningFilesystem,
            Object logicalCaseExecution,
            Path core,
            Path invocationWorkingDirectory,
            PrintStream err) {
        ProtosObjectValue binding = new ProtosObjectValue(ProtosObjectValue.rootObject());
        binding.createLocalSlot(
                "corpusBindings",
                ProtosTestCorpusRegistry.projectRegistry(sources.corpusId(), planningFilesystem));
        binding.createLocalSlot(
                "executionRequirementBindings",
                ProtosTestExecutionRequirementRegistry.projectRegistry(logicalCaseExecution));
        binding.createLocalSlot(
                "discovery",
                ProtosTestLogicalCaseDiscoveryFacility.projectDiscovery(
                        runtimeHost, core, sources, err));
        binding.createLocalSlot(
                "fileSourceResolver",
                ProtosTestToolFileSelectionFacility.fileSelector(
                        invocationWorkingDirectory, sources.sourceRoots()));
        binding.createLocalSlot(
                "directorySourceResolver",
                ProtosTestToolFileSelectionFacility.directorySelector(
                        invocationWorkingDirectory, sources.sourceRoots()));
        binding.freeze();
        return binding;
    }

    /**
     * Invocation-scoped host resources of the bundled Test Tool. The async execution scope closes
     * first, before the session terminates, awaiting every admitted Case; acquired corpus backends
     * and verified package custody close only afterwards.
     */
    private static final class TestToolInvocationResources {
        private final ArrayList<AutoCloseable> acquired = new ArrayList<>();
        /** Opens the separate Case host; null when Cases share the Tool session's host. */
        private final Supplier<ProtosPolyglotRuntimeHost> separateCaseHost;
        private ProtosPolyglotRuntimeHost caseHost;
        private ProtosTestToolAsyncExecutionScope execution;
        private boolean acquisitionStarted;

        TestToolInvocationResources(Supplier<ProtosPolyglotRuntimeHost> separateCaseHost) {
            this.separateCaseHost = separateCaseHost;
        }

        /**
         * The RuntimeHost of every Case discovery, rematerialization and execution: the Tool
         * session's own host, or exactly one separate shared host retained here until the
         * execution scope was closed and drained.
         */
        synchronized ProtosPolyglotRuntimeHost caseRuntimeHost(
                ProtosPolyglotRuntimeHost toolHost) {
            if (separateCaseHost == null) {
                return Objects.requireNonNull(toolHost, "toolHost");
            }
            if (caseHost == null) {
                caseHost = Objects.requireNonNull(separateCaseHost.get(), "caseHost");
            }
            return caseHost;
        }

        synchronized boolean beginAcquisition() {
            if (acquisitionStarted) {
                return false;
            }
            acquisitionStarted = true;
            return true;
        }

        synchronized <T extends AutoCloseable> T retain(T resource) {
            acquired.add(Objects.requireNonNull(resource, "resource"));
            return resource;
        }

        synchronized ProtosTestToolAsyncExecutionScope execution(
                ProtosTestToolAsyncExecutionScope scope) {
            if (execution != null) {
                scope.close();
                throw new IllegalStateException("Test Tool execution scope already exists");
            }
            execution = Objects.requireNonNull(scope, "scope");
            return scope;
        }

        /**
         * Closes and drains the execution scope, then retires the separate Case host. The Tool
         * session's host is never closed here, and a scope failure stays primary.
         */
        void closeExecution() {
            ProtosTestToolAsyncExecutionScope scope;
            ProtosPolyglotRuntimeHost host;
            synchronized (this) {
                scope = execution;
                host = caseHost;
            }
            try {
                if (scope != null) {
                    scope.close();
                }
            } catch (RuntimeException | Error failure) {
                if (host != null) {
                    try {
                        host.close();
                        synchronized (this) {
                            if (caseHost == host) {
                                caseHost = null;
                            }
                        }
                    } catch (RuntimeException | Error closeFailure) {
                        failure.addSuppressed(closeFailure);
                    }
                }
                throw failure;
            }
            if (host != null) {
                host.close();
                synchronized (this) {
                    if (caseHost == host) {
                        caseHost = null;
                    }
                }
            }
        }

        void closeAcquired() throws Exception {
            ArrayList<AutoCloseable> resources;
            synchronized (this) {
                resources = new ArrayList<>(acquired);
                acquired.clear();
            }
            Exception failure = null;
            for (int index = resources.size() - 1; index >= 0; index--) {
                try {
                    resources.get(index).close();
                } catch (Exception closeFailure) {
                    if (failure == null) {
                        failure = closeFailure;
                    } else {
                        failure.addSuppressed(closeFailure);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    static boolean rejectLegacyPackageManifest(
            Path projectDirectory, PrintStream err) throws IOException {
        Objects.requireNonNull(projectDirectory, "projectDirectory");
        Objects.requireNonNull(err, "err");

        // Observe the exact final entry without following symbolic links.
        try {
            Files.readAttributes(
                    projectDirectory.resolve("protos.toml"),
                    java.nio.file.attribute.BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return false;
        }

        err.println(
                "protos package: protos.toml is forbidden; use package.toml");
        return true;
    }

    private int runBundledPackageTool(
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws Exception {
        Path projectDirectory = Path.of("").toAbsolutePath().normalize();

        if (rejectLegacyPackageManifest(projectDirectory, err)) {
            return 1;
        }

        String entryModuleName =
                args.length == 2 && args[1].equals("manifest")
                        ? "ManifestMain"
                        : "Main";
        try (ProtosNioConfinedFilesystemBackend filesystemBackend =
                new ProtosNioConfinedFilesystemBackend(
                        projectDirectory,
                        PACKAGE_METADATA_FILES,
                        PACKAGE_METADATA_STAGING_FILES,
                        PACKAGE_METADATA_MUTABLE_FILES)) {
            return runBundledTool(
                    "package",
                    "Package",
                    entryModuleName,
                    args,
                    in,
                    out,
                    err,
                    session -> {
                        installBundledToolFilesystem(
                                session, "filesystem", filesystemBackend);
                        return NOOP_BUNDLED_TOOL_CLEANUP;
                    });
        }
    }

    private int runBundledTool(
            String toolName,
            String diagnosticName,
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws Exception {
        return runBundledTool(
                toolName, diagnosticName, args, in, out, err, session -> NOOP_BUNDLED_TOOL_CLEANUP);
    }

    private int runBundledTool(
            String toolName,
            String diagnosticName,
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err,
            BundledToolSessionProvisioner provisioner)
            throws Exception {
        return runBundledTool(
                toolName,
                diagnosticName,
                "Main",
                args,
                in,
                out,
                err,
                provisioner);
    }

    private int runBundledTool(
            String toolName,
            String diagnosticName,
            String entryModuleName,
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err,
            BundledToolSessionProvisioner provisioner)
            throws Exception {
        return runBundledTool(
                toolName,
                diagnosticName,
                entryModuleName,
                null,
                args,
                in,
                out,
                err,
                provisioner);
    }

    /**
     * A non-null {@code interruption} selects the explicitly requested interactive Test Tool
     * presentation: its Tool Process runs on a host carrying the fixed presentation library
     * aliases and holds the host Timing grant; every other grant stays NONE. An accepted
     * interrupt of a Tool that did not fail is reported with {@link #INTERRUPTED_EXIT_CODE}
     * once its outcome is known; the session cleanup below still runs first.
     */
    private int runBundledTool(
            String toolName,
            String diagnosticName,
            String entryModuleName,
            TestToolInterruption interruption,
            String[] args,
            InputStream in,
            PrintStream out,
            PrintStream err,
            BundledToolSessionProvisioner provisioner)
            throws Exception {
        Path core = core();
        Path toolRoot = core.getParent().getParent().resolve("tools").resolve(toolName);
        ProtosBundledToolModuleResolver resolver =
                new ProtosBundledToolModuleResolver(
                        toolName,
                        toolRoot,
                        toolRoot.resolveSibling("shared"),
                        new ProtosStandardLibraryModuleResolver(core.getParent()));
        Session session;
        if (interruption != null) {
            ProtosPolyglotRuntimeHost toolHost;
            try {
                toolHost = openInteractiveTestToolHost();
            } catch (IllegalArgumentException unsupported) {
                // Provider admission failure: no Tool Process, Screen or Case exists yet.
                err.println(diagnosticName + " tool error: " + unsupported.getMessage());
                return 1;
            }
            session =
                    createSession(
                            core,
                            resolver,
                            applicationArguments(args, 0),
                            in,
                            out,
                            err,
                            ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE,
                            ResolverGrant.NONE,
                            EntropyGrant.NONE,
                            ClockGrant.NONE,
                            ExecutionGrant.NONE,
                            TimingGrant.HOST_TIMING,
                            FilesystemGrant.NONE,
                            toolHost);
        } else {
            session =
                    session(
                            core,
                            resolver,
                            applicationArguments(args, 0),
                            in,
                            out,
                            err);
        }
        BundledToolSessionCleanup cleanup = NOOP_BUNDLED_TOOL_CLEANUP;
        try {
            cleanup =
                    Objects.requireNonNull(
                            provisioner.provision(session),
                            "bundled tool provisioner returned null cleanup");
            ProtosModuleKey entryModule = resolver.entryModule(entryModuleName);
            ProtosModuleSource source = resolver.loadSource(entryModule).requireKey(entryModule);
            ProtosExecutionOutcome outcome = session.executeModuleSource(source);
            if (acceptedInterruptionExit(interruption, outcome.state())) {
                return INTERRUPTED_EXIT_CODE;
            }
            return bundledToolOutcomeExitCode(toolName, diagnosticName, outcome, err);
        } catch (ParseError e) {
            err.println(diagnosticName + " tool syntax error: " + e.getMessage());
            return 1;
        } catch (ProtosSignalException e) {
            reportGuestError(diagnosticName + " tool error: ", e, err);
            return 1;
        } catch (RuntimeException e) {
            err.println(diagnosticName + " tool runtime error: " + e.getMessage());
            return toolName.equals("test") ? 70 : 1;
        } finally {
            try {
                cleanup.close();
            } finally {
                session.terminate();
            }
        }
    }

    /*
     * CLI008-D: a FAILED bundled Tool outcome is presented directly with its Tool-specific prefix
     * so the occurrence trace it carries is not lost behind executeStandaloneRootTask. COMPLETED
     * and CANCELLED keep the historical translation; a CANCELLED outcome still throws the
     * IllegalStateException that runBundledTool reports as a Tool runtime error.
     */
    int bundledToolOutcomeExitCode(
            String toolName,
            String diagnosticName,
            ProtosExecutionOutcome outcome,
            PrintStream err) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(err, "err");
        if (outcome.state() == ProtosExecutionOutcome.State.FAILED) {
            reportGuestError(
                    diagnosticName + " tool error: ",
                    outcome.error(),
                    outcome.failureDiagnosticTrace().orElse(null),
                    err);
            return 1;
        }
        Object toolResult = executeStandaloneRootTask(outcome);
        if (toolName.equals("test")) {
            return testToolExitCodeForRuntime(toolResult, err);
        }
        return 0;
    }

    static int testToolExitCodeForRuntime(Object value, PrintStream err) {
        Objects.requireNonNull(err, "err");
        if (!(value instanceof ProtosArrayValue outcome)) {
            throw new IllegalStateException("Test tool returned a non-TestRunOutcome value");
        }

        List<Object> fields = outcome.indexedSnapshot();
        if (fields.size() < 4
                || !(fields.get(0) instanceof ProtosStringValue statusValue)
                || !ProtosNumericValueSupport.isCurrentInteger(fields.get(3))) {
            throw new IllegalStateException("Test tool returned a malformed TestRunOutcome");
        }

        String status = statusValue.value();
        if (!ProtosNumericValueSupport.isIntegerInIntRange(fields.get(3))) {
            throw new IllegalStateException(
                    "Test tool returned a non-CLI exit classification");
        }
        final int exitCode = ProtosNumericValueSupport.exactInt(fields.get(3));

        if (status.equals("completed")) {
            if (exitCode != 0 && exitCode != 1) {
                throw new IllegalStateException(
                        "completed TestRunOutcome must select CLI exit 0 or 1");
            }
            return exitCode;
        }

        if (status.equals("stopped")) {
            if (exitCode != INTERRUPTED_EXIT_CODE && exitCode != 3) {
                throw new IllegalStateException(
                        "stopped TestRunOutcome must select CLI exit 130 or 3");
            }
            return exitCode;
        }

        if (!status.equals("infrastructure-aborted") || exitCode != 3) {
            throw new IllegalStateException(
                    "Test tool returned an unknown outcome classification");
        }

        err.println("Test infrastructure aborted");

        // Legacy D108 evidence remains presentation-compatible while the
        // replacement logical-Case path is not required to manufacture that
        // historical payload shape.
        if (fields.get(2) instanceof ProtosArrayValue abortPayload) {
            List<Object> abortFields = abortPayload.indexedSnapshot();
            if (abortFields.size() == 5
                    && abortFields.get(2) instanceof ProtosArrayValue attempts
                    && abortFields.get(3) instanceof ProtosArrayValue cutover
                    && ProtosNumericValueSupport.isCurrentInteger(abortFields.get(4))) {
                Object retained = abortFields.get(4);
                err.println(
                        "infrastructure attempts: "
                                + attempts.indexedSnapshot().size());
                err.println(
                        "cutover not admitted: "
                                + cutover.indexedSnapshot().size());
                err.println(
                        "retained unsafe reservations: "
                                + ProtosNumericValueSupport.integerDecimalText(retained));
            }
        }

        return 3;
    }

    private static void installBundledToolFilesystem(
            Session session,
            String slotName,
            ProtosStandardFilesystemProtocol.Backend filesystemBackend) {
        ProtosFilesystemValue filesystem = bundledToolFilesystem(session, filesystemBackend);
        if (session.activation.context().hasLocalSlot(slotName)) {
            throw new IllegalStateException(
                    "bundled tool Filesystem bootstrap slot already exists: " + slotName);
        }
        session.activation.context().createLocalSlot(slotName, filesystem);
    }

    private static ProtosFilesystemValue bundledToolFilesystem(
            Session session,
            ProtosStandardFilesystemProtocol.Backend filesystemBackend) {
        ProtosObjectValue rawFilesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        session.activation
                                .prelude()
                                .orElseThrow()
                                .bytesPrototypeForRuntime(),
                        session.activation,
                        filesystemBackend);
        if (!(rawFilesystem instanceof ProtosFilesystemValue filesystem)) {
            throw new IllegalStateException(
                    "standard Filesystem bridge returned the wrong value family");
        }
        return filesystem;
    }

    @FunctionalInterface
    private interface BundledToolSessionCleanup {
        void close();
    }

    private static final BundledToolSessionCleanup NOOP_BUNDLED_TOOL_CLEANUP = () -> {};

    @FunctionalInterface
    private interface BundledToolSessionProvisioner {
        BundledToolSessionCleanup provision(Session session);
    }

    private static List<String> applicationArguments(String[] args, int start) {
        return List.copyOf(
                Arrays.asList(Arrays.copyOfRange(args, start, args.length)));
    }

    private int evalOneShot(
            Source source,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err, StandaloneInterruption interruption)
            throws IOException {
        try (interruption; Session session = session(applicationArguments, in, out, err)) {
            return eval(source, session, err, interruption);
        } catch (RuntimeException | Error failure) {
            if (interruption != null && interruption.restorationFailed()) {
                return internalError(err, failure);
            }
            throw failure;
        } catch (IOException failure) {
            if (interruption == null) throw failure;
            if (interruption.restorationFailed()) return internalError(err, failure);
            err.println("Runtime error: " + failure.getMessage());
            return 1;
        }
    }

    private int evalFileOneShot(
            Path sourcePath,
            Path entryFile,
            String characters,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err, StandaloneInterruption interruption)
            throws IOException {
        Path core = core();
        try (interruption; ProtosDirectFileModuleResolver resolver =
                        new ProtosDirectFileModuleResolver(
                                sourcePath,
                                entryFile,
                                characters,
                                new ProtosStandardLibraryModuleResolver(core.getParent()));
                Session session =
                        createSession(
                                core,
                                resolver,
                                applicationArguments,
                                in,
                                out,
                                err,
                                applicationNetworkGrant(),
                                applicationResolverGrant(),
                                applicationEntropyGrant(),
                                applicationClockGrant(),
                                applicationExecutionGrant(), applicationTimingGrant(),
                                filesystemGrant)) {
            ProtosCliPrintFacility.install(
                    session.activation(), session.process(), renderer);
            return evalCanonicalDirectFile(resolver, session, err, interruption);
        } catch (RuntimeException | Error failure) {
            if (interruption != null && interruption.restorationFailed()) {
                return internalError(err, failure);
            }
            throw failure;
        } catch (IOException failure) {
            if (interruption == null) throw failure;
            if (interruption.restorationFailed()) return internalError(err, failure);
            err.println("Runtime error: " + failure.getMessage());
            return 1;
        }
    }

    private int repl(InputStream in, PrintStream out, PrintStream err) throws IOException {
        // The command input belongs to the REPL alone: the guest Process has no stdin.
        try (Session s = replSession(out, err)) {
            out.println("Protos REPL\nType :help for help, :quit to exit.");
            return in == System.in
                    ? interactiveRepl(s, out, err)
                    : streamRepl(in, s, out, err);
        }
    }

    private int interactiveRepl(Session s, PrintStream out, PrintStream err)
            throws IOException {
        try (Terminal terminal =
                TerminalBuilder.builder()
                        .system(true)
                        .streams(System.in, System.out)
                        .build()) {
            StringBuilder pending = new StringBuilder();
            LineReader reader =
                    LineReaderBuilder.builder()
                            .terminal(terminal)
                            .history(new ReplHistory())
                            .completer(new ProtosReplJLineCompleter(
                                    pending::toString,
                                    () -> s.processContext()
                                            .tryObservePersistentLexicalNamesForRuntime(
                                                    s.activation()),
                                    site -> observeSelectorNames(s, site)))
                            .option(LineReader.Option.BRACKETED_PASTE, true)
                            .option(LineReader.Option.COMPLETE_IN_WORD, true)
                            .option(LineReader.Option.COMPLETE_MATCHER_TYPO, false)
                            .build();
            for (;;) {
                try {
                    String input =
                            reader.readLine(
                                    pending.isEmpty()
                                            ? "protos> "
                                            : "...> ");
                    ReplInputResult result =
                            processInputChunk(input, pending, s, out, err);
                    if (result == ReplInputResult.EXIT) return 0;
                } catch (UserInterruptException e) {
                    pending.setLength(0);
                } catch (EndOfFileException e) {
                    out.println();
                    return 0;
                }
            }
        }
    }

    private int streamRepl(
            InputStream in, Session s, PrintStream out, PrintStream err)
            throws IOException {
        var reader =
                new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder pending = new StringBuilder();
        for (;;) {
            out.print(pending.isEmpty() ? "protos> " : "...> ");
            out.flush();
            String line = reader.readLine();
            if (line == null) {
                out.println();
                return 0;
            }
            ReplInputResult result =
                    processInputChunk(line, pending, s, out, err);
            if (result == ReplInputResult.EXIT) return 0;
        }
    }

    private ReplInputResult processInputChunk(
            String input,
            StringBuilder pending,
            Session s,
            PrintStream out,
            PrintStream err) {
        if (isExit(input)) {
            pending.setLength(0);
            return ReplInputResult.EXIT;
        }
        if (input.equals(REPL_HELP_COMMAND)) {
            processReturnedInput(input, s, out, err);
            return pending.isEmpty()
                    ? ReplInputResult.COMPLETE
                    : ReplInputResult.INCOMPLETE;
        }

        String source =
                pending.isEmpty() ? input : pending + "\n" + input;
        ReplInputResult result =
                processReturnedInput(source, s, out, err);
        pending.setLength(0);
        if (result == ReplInputResult.INCOMPLETE) pending.append(source);
        return result;
    }

    /** D228-A1: names-only selector observation for one parser-proven site. */
    private static List<ProtosReplSourceCompletion.MemberName> observeSelectorNames(
            Session s, ProtosStaticMemberCompletionSite site) {
        ProtosReplSelectorObservation.Receiver receiver =
                site.receiverKind() == ProtosStaticMemberCompletionSite.ReceiverKind.THIS
                        ? ProtosReplSelectorObservation.Receiver.thisReceiver()
                        : ProtosReplSelectorObservation.Receiver.lexicalName(
                                site.receiverName());
        List<ProtosReplSourceCompletion.MemberName> names = new ArrayList<>();
        for (ProtosReplSelectorObservation.Candidate candidate :
                s.processContext().tryObservePersistentSelectorNamesForRuntime(
                        s.activation(), receiver)) {
            names.add(new ProtosReplSourceCompletion.MemberName(
                    candidate.name(),
                    candidate.provenance() == ProtosReplSelectorObservation.Provenance.OWN));
        }
        return names;
    }

    private ReplInputResult processReturnedInput(
            String input, Session s, PrintStream out, PrintStream err) {
        if (input.isBlank()) return ReplInputResult.COMPLETE;
        if (isExit(input)) return ReplInputResult.EXIT;
        if (input.equals(REPL_HELP_COMMAND)) {
            out.println(
                    ":help  show help\n"
                            + ":quit  exit\n"
                            + ":exit  exit\n"
                            + "Arrow keys edit lines and navigate session history.\n"
                            + "Tab completes REPL commands and eligible Protos identifiers.\n"
                            + "After name. or this., Tab completes own and delegated slot names.\n"
                            + "Ctrl-A/Ctrl-E move to start/end; Ctrl-C cancels; Ctrl-D exits.\n"
                            + "Top-level context persists between evaluations.\n"
                            + "Futures progress while the REPL awaits input; value() waits.\n"
                            + "The REPL Process has an empty process.args() snapshot.\n"
                            + "REPL input is not guest stdin: process.stdin() and\n"
                            + "process.stdinEncoding() are unavailable; use a file or -e.");
            return ReplInputResult.COMPLETE;
        }
        try {
            ProtosPolyglotProcessContext.ReplPresentation presentation =
                    s.evaluateReplUnit(
                            sourceFromCharacters(input, "<repl>"),
                            diagnosticInspector::render,
                            this::renderUncaughtError);
            if (presentation.guestError()) {
                err.print(presentation.text());
                err.flush();
            } else {
                out.println(presentation.text());
            }
            return ReplInputResult.COMPLETE;
        } catch (ParseError e) {
            if (e.isUnexpectedEndOfSource()) {
                return ReplInputResult.INCOMPLETE;
            }
            err.println("Syntax error: " + e.getMessage());
            return ReplInputResult.COMPLETE;
        } catch (ProtosSignalException e) {
            reportUncaughtError(e, err);
            return ReplInputResult.COMPLETE;
        } catch (RuntimeException e) {
            err.println("Runtime error: " + e.getMessage());
            return ReplInputResult.COMPLETE;
        }
    }

    private static boolean isExit(String line) {
        return line.equals(REPL_QUIT_COMMAND) || line.equals(REPL_EXIT_COMMAND);
    }

    private ResolverGrant applicationResolverGrant() {
        return resolverAuthorized ? ResolverGrant.HOST_RESOLVER : ResolverGrant.NONE;
    }

    private ProtosWorkspacePackageApplicationExecution.NetworkGrant applicationNetworkGrant() {
        return networkAuthorized
                ? ProtosWorkspacePackageApplicationExecution.NetworkGrant.HOST_NETWORK
                : ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE;
    }

    /** D253-C1 independent selection for the initial application module only. */
    private ClockGrant applicationClockGrant() {
        return clockAuthorized ? ClockGrant.HOST_CLOCK : ClockGrant.NONE;
    }

    /** Independent of every other grant, Clock included; only --allow-timing selects it. */
    private TimingGrant applicationTimingGrant() {
        return timingAuthorized ? TimingGrant.HOST_TIMING : TimingGrant.NONE;
    }

    /** Independent of every other grant; --allow-execution or the default set selects it. */
    private ExecutionGrant applicationExecutionGrant() {
        if (!executionAuthorized) {
            return ExecutionGrant.NONE;
        }
        return executionGrantedByDefault
                ? ExecutionGrant.HOST_EXECUTION_LOADED_ON_FIRST_START
                : ExecutionGrant.HOST_EXECUTION;
    }

    /** D243-C independent selection; bundled Tools never select HOST_ENTROPY. */
    private EntropyGrant applicationEntropyGrant() {
        return entropyAuthorized
                ? EntropyGrant.HOST_ENTROPY
                : EntropyGrant.NONE;
    }

    /*
     * Kept for existing REPL reflection/conformance tests. Production entry paths use the
     * argument/stream-aware overload below.
     */
    private Session session() throws IOException {
        return replSession(
                new PrintStream(OutputStream.nullOutputStream()),
                new PrintStream(OutputStream.nullOutputStream()));
    }

    /** The persistent CLI REPL session: no guest stdin, RootActor placed on the scheduler. */
    private Session replSession(PrintStream out, PrintStream err) throws IOException {
        Session session = session(List.of(), null, out, err);
        boolean placed = false;
        try {
            session.processContext().beginPersistentReplForRuntime(session.activation());
            placed = true;
        } finally {
            if (!placed) {
                session.close();
            }
        }
        return session;
    }

    private Session session(
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        Path core = core();
        Session session =
                createSession(
                        core,
                        new ProtosStandardLibraryModuleResolver(core.getParent()),
                        applicationArguments,
                        in,
                        out,
                        err,
                        applicationNetworkGrant(),
                        applicationResolverGrant(),
                        applicationEntropyGrant(),
                        applicationClockGrant(),
                        applicationExecutionGrant(), applicationTimingGrant(),
                        filesystemGrant);
        ProtosCliPrintFacility.install(session.activation(), session.process(), renderer);
        return session;
    }

    private Session session(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err)
            throws IOException {
        return createSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                out,
                err,
                ProtosWorkspacePackageApplicationExecution.NetworkGrant.NONE);
    }

    /** Session seam without a Filesystem grant; bundled Tools always use this form. */
    private Session createSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant)
            throws IOException {
        return createSession(
                core, moduleResolver, applicationArguments, in, out, err,
                networkGrant, EntropyGrant.NONE, FilesystemGrant.NONE);
    }

    /**
     * All application permissions are independent; bundled Tools choose NONE.
     * Network and Entropy use the same hosting Prelude, while Filesystem is
     * provisioned and bound to exactly this Process before guest execution.
     */
    private Session createSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        return createSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                out,
                err,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE, ExecutionGrant.NONE, TimingGrant.NONE,
                filesystemGrant);
    }

    private Session createSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        return createSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                out,
                err,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                filesystemGrant);
    }

    private Session createSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        return createSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                out,
                err,
                networkGrant,
                resolverGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                filesystemGrant,
                openApplicationRuntimeHost());
    }

    /**
     * Bootstraps the Process on the explicitly selected {@code runtimeHost}, whose ownership
     * transfers to the returned Session; a failed bootstrap retires it.
     */
    private Session createSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream out,
            PrintStream err,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant,
            ProtosPolyglotRuntimeHost runtimeHost)
            throws IOException {
        ProtosStandaloneProcessBootstrap.Result bootstrap;
        boolean bootstrapped = false;
        try {
            bootstrap =
                    ProtosStandaloneHostedExecution.bootstrapProcess(
                            core,
                            moduleResolver,
                            applicationArguments,
                            // A null input is the persistent REPL: no guest stdin binding exists.
                            in == null ? null : ProtosStandaloneHostedExecution.readableBackend(in),
                            ProtosStandaloneHostedExecution.writableBackend(guestStream(out)),
                            ProtosStandaloneHostedExecution.writableBackend(guestStream(err)),
                            networkGrant,
                            resolverGrant,
                            entropyGrant, clockGrant, executionGrant, timingGrant,
                            filesystemGrant,
                            runtimeHost);
            bootstrapped = true;
        } finally {
            if (!bootstrapped) {
                runtimeHost.close();
            }
        }
        // The REPL command input stays with the REPL; the Context only gets an inert host stream.
        return bindStandaloneProcess(
                bootstrap, runtimeHost, in == null ? InputStream.nullInputStream() : in,
                guestStream(out), guestStream(err));
    }

    /**
     * Opens the application RuntimeHost with exactly the independently selected
     * inspection and foreign-provider permissions. Service and ordinary file
     * execution share this policy; bundled Tools do not select these flags.
     */
    private ProtosPolyglotRuntimeHost openApplicationRuntimeHost() {
        ProtosPolyglotRuntimeHost runtimeHost;
        if (!inspectionAuthorized) {
            runtimeHost =
                    foreignProviderPaths.isEmpty() && allowedLibraries.isEmpty()
                            ? ProtosPolyglotRuntimeHost.open()
                            : ProtosPolyglotRuntimeHost.openWithForeignProviders(
                                    foreignProviderConfiguration());
        } else {
            runtimeHost =
                    foreignProviderPaths.isEmpty() && allowedLibraries.isEmpty()
                            ? ProtosPolyglotRuntimeHost.openWithInspection()
                            : ProtosPolyglotRuntimeHost.openWithForeignProviders(
                                    foreignProviderConfiguration(), true);
        }
        return runtimeHost;
    }

    /**
     * The interactive Test Tool's own RuntimeHost: the explicitly supplied provider paths, unchanged,
     * plus exactly the fixed presentation library aliases for {@code protos-ffm}. Invocation-wide
     * library authorizations are neither consulted nor changed.
     *
     * @throws IllegalArgumentException when the provider configuration is not admitted
     */
    private ProtosPolyglotRuntimeHost openInteractiveTestToolHost() {
        return ProtosPolyglotRuntimeHost.openWithForeignProviders(
                ProtosForeignProviderConfiguration.trustedInProcess(foreignProviderPaths)
                        .withProviderOptions(FFM_PROVIDER_ID, TEST_TOOL_PRESENTATION_LIBRARIES));
    }

    /**
     * Admission of the Test Tool presentation selector, examined before any RuntimeHost, Screen
     * or corpus exists. {@code args[0]} is the test subcommand. {@code --tui} is admissible only
     * as {@code args[1]}; the operand of every separate-value Test Tool option is skipped
     * literally, so it never counts as a selector. Answers the diagnostic of a misplaced,
     * duplicate or attached-value selector, or for the selector combined with
     * {@code --list-cases}; null when admissible. All other option interpretation stays in the
     * Tool.
     */
    static String testToolPresentationSelectorError(String[] args) {
        boolean presentation = false;
        boolean listing = false;
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (TEST_TOOL_OPERAND_OPTIONS.contains(argument)) {
                index++;
            } else if (argument.startsWith(TEST_TOOL_PRESENTATION_OPTION + "=")) {
                return TEST_TOOL_PRESENTATION_OPTION + " accepts no value";
            } else if (argument.equals(TEST_TOOL_PRESENTATION_OPTION)) {
                if (index != 1) {
                    return TEST_TOOL_PRESENTATION_OPTION
                            + " must be the first argument after test";
                }
                presentation = true;
            } else if (argument.equals("--list-cases")) {
                listing = true;
            }
        }
        if (presentation && listing) {
            return TEST_TOOL_PRESENTATION_OPTION + " cannot be combined with --list-cases";
        }
        return null;
    }

    /** Whether an admitted Test Tool argument sequence selects interactive presentation. */
    static boolean testToolPresentationSelected(String[] args) {
        return args.length > 1 && args[1].equals(TEST_TOOL_PRESENTATION_OPTION);
    }

    /**
     * The explicitly loaded provider paths plus, only for {@code protos-ffm} and only when
     * {@code --allow-library} was given, the immutable {@code library.<alias>} options.
     */
    ProtosForeignProviderConfiguration foreignProviderConfiguration() {
        ProtosForeignProviderConfiguration configuration =
                ProtosForeignProviderConfiguration.trustedInProcess(foreignProviderPaths);
        if (allowedLibraries.isEmpty()) {
            return configuration;
        }
        Map<String, String> providerOptions = new LinkedHashMap<>();
        allowedLibraries.forEach(
                (alias, target) -> providerOptions.put("library." + alias, target));
        return configuration.withProviderOptions(FFM_PROVIDER_ID, Map.copyOf(providerOptions));
    }

    /** Current invocation's native library authorization, alias to exact target. */
    Map<String, String> allowedLibraries() {
        return allowedLibraries;
    }

    /**
     * Parses the platform-path-separated provider path list following the {@code
     * --foreign-provider-path} at {@code optionIndex} into {@code providerPaths}; returns a usage
     * message when the list is missing or names a nonexistent path, otherwise {@code null}.
     */
    private static String addProviderPaths(
            List<Path> providerPaths, String[] args, int optionIndex) {
        if (optionIndex + 1 >= args.length) {
            return "--foreign-provider-path requires a path list";
        }
        if (ImageInfo.inImageRuntimeCode()) {
            return "--foreign-provider-path is not available in the Native executable";
        }
        for (String entry : args[optionIndex + 1].split(File.pathSeparator, -1)) {
            Path path;
            try {
                path = Path.of(entry).toAbsolutePath().normalize();
            } catch (InvalidPathException invalid) {
                path = null;
            }
            if (entry.isEmpty() || path == null || !Files.exists(path)) {
                return "no such foreign provider path: " + entry;
            }
            providerPaths.add(path);
        }
        return null;
    }

    /**
     * Parses one {@code alias=target} assignment into {@code libraries}; returns a usage message
     * when it is malformed, relative, or a duplicate alias, otherwise {@code null}.
     */
    static String addLibraryGrant(Map<String, String> libraries, String assignment) {
        int separator = assignment.indexOf('=');
        if (separator < 0) {
            return ALLOW_LIBRARY_OPTION + " requires alias=target";
        }
        String alias = assignment.substring(0, separator);
        String target = assignment.substring(separator + 1);
        if (!LIBRARY_ALIAS.matcher(alias).matches()) {
            return ALLOW_LIBRARY_OPTION + " requires an alias matching [A-Za-z_][A-Za-z0-9_]{0,127}";
        }
        if (target.isEmpty() || target.indexOf('\0') >= 0) {
            return ALLOW_LIBRARY_OPTION + " requires a non-empty target";
        }
        if (target.indexOf('/') >= 0 && !target.startsWith("/")) {
            return ALLOW_LIBRARY_OPTION
                    + " target must be an exact load name or an absolute path";
        }
        if (libraries.containsKey(alias)) {
            return ALLOW_LIBRARY_OPTION + " alias may be given only once: " + alias;
        }
        libraries.put(alias, target);
        return null;
    }

    /** Debug session seam without a Filesystem grant. */
    private Session createDebugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream controlOut,
            PrintStream diagnostics,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant)
            throws IOException {
        return createDebugSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                controlOut,
                diagnostics,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE, ExecutionGrant.NONE, TimingGrant.NONE);
    }

    private Session createDebugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream controlOut,
            PrintStream diagnostics,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant, ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant)
            throws IOException {
        return createDebugSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                controlOut,
                diagnostics,
                networkGrant,
                entropyGrant, clockGrant, executionGrant, timingGrant,
                FilesystemGrant.NONE);
    }

    /**
     * Debug counterpart of {@link #createSession}: the debug RuntimeHost opens first, the Process
     * is bootstrapped against it under the explicitly selected {@code networkGrant} and {@code
     * filesystemGrant}, and readiness is published only once that bootstrap, including secure
     * Filesystem provisioning, succeeded.
     */
    private Session createDebugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream controlOut,
            PrintStream diagnostics,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        return createDebugSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                controlOut,
                diagnostics,
                networkGrant,
                entropyGrant,
                ClockGrant.NONE, ExecutionGrant.NONE, TimingGrant.NONE,
                filesystemGrant);
    }

    private Session createDebugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream controlOut,
            PrintStream diagnostics,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        return createDebugSession(
                core,
                moduleResolver,
                applicationArguments,
                in,
                controlOut,
                diagnostics,
                networkGrant,
                ResolverGrant.NONE,
                entropyGrant,
                clockGrant, executionGrant, timingGrant,
                filesystemGrant);
    }

    private Session createDebugSession(
            Path core,
            ProtosModuleResolver moduleResolver,
            List<String> applicationArguments,
            InputStream in,
            PrintStream controlOut,
            PrintStream diagnostics,
            ProtosWorkspacePackageApplicationExecution.NetworkGrant networkGrant,
            ResolverGrant resolverGrant,
            EntropyGrant entropyGrant,
            ClockGrant clockGrant,
            ExecutionGrant executionGrant,
            TimingGrant timingGrant,
            FilesystemGrant filesystemGrant)
            throws IOException {
        ProtosPolyglotRuntimeHost runtimeHost =
                ProtosPolyglotRuntimeHost.openDebug(
                        diagnostics, foreignProviderConfiguration());
        ProtosStandaloneProcessBootstrap.Result bootstrap = null;
        boolean handedToBinding = false;
        try {
            bootstrap =
                    ProtosStandaloneHostedExecution.bootstrapProcess(
                            core,
                            moduleResolver,
                            applicationArguments,
                            ProtosStandaloneHostedExecution.readableBackend(in),
                            ProtosPolyglotStandardStreamRouting.stdoutBackend(),
                            ProtosPolyglotStandardStreamRouting.stderrBackend(),
                            networkGrant,
                            resolverGrant,
                            entropyGrant, clockGrant, executionGrant, timingGrant,
                            filesystemGrant,
                            runtimeHost);
            publishDebugReadiness(controlOut, runtimeHost.debugEndpoint());
            handedToBinding = true;
            return bindStandaloneProcess(
                    bootstrap,
                    runtimeHost,
                    in,
                    OutputStream.nullOutputStream(),
                    OutputStream.nullOutputStream());
        } finally {
            if (!handedToBinding) {
                if (bootstrap != null) {
                    bootstrap.process().requestTerminationForRuntime();
                }
                runtimeHost.close();
            }
        }
    }

    private static Session bindStandaloneProcess(
            ProtosStandaloneProcessBootstrap.Result bootstrap,
            ProtosPolyglotRuntimeHost runtimeHost,
            InputStream in,
            OutputStream out,
            OutputStream err) {
        return new Session(
                bootstrap.activation(),
                bootstrap.process(),
                runtimeHost,
                ProtosStandaloneHostedExecution.bindProcess(
                        bootstrap, runtimeHost, in, out, err));
    }

    private static void publishDebugReadiness(
            PrintStream out,
            ProtosPolyglotRuntimeHost.DebugEndpoint endpoint)
            throws IOException {
        String record =
                "PROTOS_DEBUG_READY "
                        + "{\"version\":1,"
                        + "\"protocol\":\"dap\","
                        + "\"transport\":\"tcp\","
                        + "\"host\":\""
                        + endpoint.host()
                        + "\","
                        + "\"port\":"
                        + endpoint.port()
                        + "}";
        out.println(record);
        out.flush();
        if (out.checkError()) {
            throw new IOException(
                    "cannot publish debugger readiness on stdout");
        }
    }

    private int eval(Source source, Session s, PrintStream err) {
        return eval(source, s, err, null);
    }

    private int eval(Source source, Session s, PrintStream err,
            StandaloneInterruption interruption) {
        try {
            if (interruption != null) interruption.install();
            ProtosExecutionOutcome outcome = s.execute(
                    source, task -> associateApplication(task, interruption));
            if (interruption != null) {
                interruption.seal();
                return selectedExitCode(
                        standaloneOutcomeExitCode(outcome, interruption, err), s.process());
            }
            if (outcome.state() == ProtosExecutionOutcome.State.FAILED) {
                reportUncaughtError(outcome, err);
                return 1;
            }
            executeStandaloneRootTask(outcome);
            return selectedExitCode(0, s.process());
        } catch (ParseError e) {
            if (retainedHostFailure(interruption) != null) return internalError(err, e);
            err.println("Syntax error: " + e.getMessage());
            return 1;
        } catch (ProtosSignalException e) {
            if (retainedHostFailure(interruption) != null) return internalError(err, e);
            reportUncaughtError(e, err);
            return 1;
        } catch (RuntimeException e) {
            if (interruption != null) {
                reportRetainedGuestFailure(interruption, err);
                if (retainedHostFailure(interruption) != null
                        || !(e instanceof IllegalArgumentException && interruption.target() == null)) {
                    return internalError(err, e);
                }
            }
            err.println("Runtime error: " + e.getMessage());
            return 1;
        } catch (Error failure) {
            reportRetainedGuestFailure(interruption, err);
            throw failure;
        } finally {
            if (interruption != null) interruption.seal();
        }
    }

    private int evalCanonicalDirectFile(
            ProtosDirectFileModuleResolver resolver,
            Session s,
            PrintStream err) {
        return evalCanonicalDirectFile(resolver, s, err, null);
    }

    private int evalCanonicalDirectFile(
            ProtosDirectFileModuleResolver resolver, Session s, PrintStream err,
            StandaloneInterruption interruption) {
        try {
            if (interruption != null) interruption.install();
            ProtosExecutionOutcome outcome =
                    ProtosStandaloneHostedExecution.executeDirectFile(
                            resolver, s.activation(),
                            task -> associateApplication(task, interruption));
            if (interruption != null) {
                interruption.seal();
                return selectedExitCode(
                        standaloneOutcomeExitCode(outcome, interruption, err), s.process());
            }
            if (outcome.state() == ProtosExecutionOutcome.State.FAILED) {
                reportUncaughtError(outcome, err);
                return 1;
            }
            executeStandaloneRootTask(outcome);
            return selectedExitCode(0, s.process());
        } catch (IOException e) {
            if (retainedHostFailure(interruption) != null) return internalError(err, e);
            boolean guestReported = reportRetainedGuestFailure(interruption, err);
            Throwable cause = e.getCause();
            if (cause instanceof ParseError parseError) {
                err.println("Syntax error: " + parseError.getMessage());
            } else if (cause instanceof ProtosSignalException signal) {
                if (!guestReported) reportUncaughtError(signal, err);
            } else {
                if (interruption != null && interruption.target() != null
                        && cause instanceof RuntimeException) return internalError(err, e);
                err.println("Runtime error: " + e.getMessage());
            }
            return 1;
        } catch (ParseError e) {
            if (retainedHostFailure(interruption) != null) return internalError(err, e);
            err.println("Syntax error: " + e.getMessage());
            return 1;
        } catch (ProtosSignalException e) {
            if (retainedHostFailure(interruption) != null) return internalError(err, e);
            reportUncaughtError(e, err);
            return 1;
        } catch (RuntimeException e) {
            if (interruption != null) {
                reportRetainedGuestFailure(interruption, err);
                if (retainedHostFailure(interruption) != null
                        || !(e instanceof IllegalArgumentException && interruption.target() == null)) {
                    return internalError(err, e);
                }
            }
            err.println("Runtime error: " + e.getMessage());
            return 1;
        } catch (Error failure) {
            reportRetainedGuestFailure(interruption, err);
            throw failure;
        } finally {
            if (interruption != null) interruption.seal();
        }
    }

    /*
     * CLI policy translates the shared mechanical terminal outcome into the historical
     * standalone command behavior. The cooperative RootActor task execution itself is owned by
     * ProtosRootTaskExecution so test/tool consumers do not need a CLI-specific executor.
     */


    /*
     * CLI008-C1: a FAILED outcome is presented directly, so the inert trace of its terminal
     * occurrence is not lost behind a late, freshly constructed ProtosSignalException.
     */
    private void reportUncaughtError(ProtosExecutionOutcome outcome, PrintStream err) {
        reportGuestError(
                "Error: ", outcome.error(), outcome.failureDiagnosticTrace().orElse(null), err);
    }

    /*
     * CLI008-D: a signal that reaches a presenting boundary is shown with the terminal trace a
     * runtime boundary already attached to it, if any; the CLI never recaptures one.
     */
    void reportUncaughtError(ProtosSignalException signal, PrintStream err) {
        reportGuestError("Error: ", signal, err);
    }

    /** The exact {@link #reportUncaughtError} presentation as inert text. */
    private String renderUncaughtError(ProtosSignalException signal) {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        PrintStream target = new PrintStream(text, true, StandardCharsets.UTF_8);
        reportUncaughtError(signal, target);
        target.flush();
        return text.toString(StandardCharsets.UTF_8);
    }

    private void reportGuestError(String prefix, ProtosSignalException signal, PrintStream err) {
        reportGuestError(
                prefix, signal.error(), signal.terminalDiagnosticTrace().orElse(null), err);
    }

    private void reportGuestError(
            String prefix,
            ProtosObjectValue error,
            ProtosDiagnosticTrace trace,
            PrintStream err) {
        err.println(prefix + diagnosticInspector.render(error));
        ProtosGuestStackRenderer.render(trace, err);
    }

    private static Object executeStandaloneRootTask(ProtosExecutionOutcome outcome) {
        return switch (outcome.state()) {
            case COMPLETED -> outcome.value();
            case FAILED -> throw new ProtosSignalException(outcome.error());
            case CANCELLED ->
                    throw new IllegalStateException(
                            "standalone root task was cancelled before entry completion");
        };
    }

    private static Source sourceFromCharacters(String characters, String name) {
        Objects.requireNonNull(characters, "characters");
        Objects.requireNonNull(name, "name");
        return Source.newBuilder(ProtosLanguage.ID, characters, name)
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    private static Path core() throws IOException {
        return ProtosToolchainRoots.core();
    }

    static int usage(PrintStream err, String message) {
        err.println("protos: " + message + "\nTry 'protos --help'.");
        return 2;
    }

    private static void help(PrintStream out) {
        out.println(
                "Usage:\n"
                        + "  protos [--inspect] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--service=<binding>] <file> [args...]\n"
                        + "  protos [--inspect] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] -e <source> [args...]\n"
                        + "  protos debug [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] <file> [args...]\n"
                        + "  protos language-server\n"
                        + "  protos run [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--service=<binding>] <entry> [args...]\n"
                        + "  protos package [args...]\n"
                        + "  protos test [--jobs N] [args...]\n"
                        + "  protos [--foreign-provider-path <paths>] test --tui [--jobs N] [args...]\n"
                        + "  protos test --project <dir> [--group <name>] [--allow-timing] [--allow-network] [--allow-resolver] [--fixtures <dir>] [--show-output] [args...]\n"
                        + "  protos format [<file>]\n"
                        + "  protos lint [--output text|json] [--fail-on-warning] [<file>]\n"
                        + "  protos [--inspect] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths]\n"
                        + "  protos --allow-filesystem=<dir> <file> [args...]\n"
                        + "  protos --allow-filesystem=<dir> -e <source> [args...]\n"
                        + "  protos --allow-filesystem=<dir>\n"
                        + "  protos run --allow-filesystem=<dir> <entry> [args...]\n"
                        + "  protos debug --allow-filesystem=<dir> <file> [args...]\n"
                        + "  protos --allow-filesystem=<dir> --filesystem-mode=portable|reinforced <file> [args...]\n"
                        + "  protos run --allow-filesystem=<dir> --filesystem-mode=portable|reinforced <entry> [args...]\n"
                        + "  protos debug --allow-filesystem=<dir> --filesystem-mode=portable|reinforced <file> [args...]\n"
                        + "  protos run --allow-filesystem=<dir> --filesystem-mode=reinforced "
                        + "--assure-filesystem-ordinary-access-profile --allow-entropy <entry> [args...]\n"
                        + "  protos run [--foreign-provider-path <paths>] [--allow-library <alias>=<target>] <entry> [args...]\n"
                        + "  protos debug [--foreign-provider-path <paths>] [--allow-library <alias>=<target>] <file> [args...]\n"
                        + "  protos [--foreign-provider-path <paths>] [--allow-library <alias>=<target>] run|debug ...\n\n"
                        + "  protos --cooperative-interrupt <file> [args...]\n"
                        + "  protos --cooperative-interrupt -e <source> [args...]\n"
                        + "  protos --cooperative-interrupt run <entry> [args...]\n"
                        + "  protos run --cooperative-interrupt <entry> [args...]\n\n"
                        + "  protos --restricted [--allow-...] <file> [args...]\n\n"
                        + "Permissions:\n"
                        + "  A file, -e, REPL, run or debug program given no --allow-... capability option\n"
                        + "  receives network, resolver, entropy, clock, timing, execution, hostPaths, and\n"
                        + "  filesystem over the current directory, so run only code you trust with your user account.\n"
                        + "  Any such option replaces that default with exactly the capabilities listed.\n"
                        + "  --restricted starts from none. Neither is an operating-system sandbox.\n"
                        + "  Services (--service) and bundled Tools never receive the default.\n\n"
                        + "Options:\n"
                        + "  --cooperative-interrupt (default off; valueless; executable SOURCE, -e or ordinary run only)\n"
                        + "      Select once before entry; for run, before or after the subcommand.\n"
                        + "      After entry it is an application argument. Linux x86-64 JVM/Native SIGINT and SIGTERM.\n"
                        + "      Requests existing cooperative RootTask cancellation at existing boundaries;\n"
                        + "      grants no authority and cannot force CPU-bound execution or cleanup to end.\n"
                        + "      The first accepted signal returns 130 (SIGINT) or 143 (SIGTERM) unless\n"
                        + "      application/provision/cleanup failure prevails (1); usage is 2,\n"
                        + "      internal/handler restoration failure is 70. A program that reaches no\n"
                        + "      suspension then needs SIGKILL.\n"
                        + "      Unavailable to REPL, debug, services, Tools, help/version and programmatic CLI.\n"
                        + "  -e <source> [args...]\n"
                        + "  --foreign-provider-path <paths> (before <file>, -e, REPL, or the run/debug entry)\n"
                        + "  --allow-library <alias>=<target> (repeatable; before <file>, -e, REPL, or the run/debug entry)\n"
                        + "  --inspect (before <file>, -e, or REPL)\n"
                        + "  --restricted (no default capabilities; before <file>, -e, REPL or the run/debug\n"
                        + "      entry; valueless, once; combines with --allow-... options)\n"
                        + "  --allow-resolver (initial application RootActor module only; name resolution, no TCP)\n"
                        + "  --allow-network (application RootActor only; no DNS or filesystem)\n"
                        + "  --allow-entropy (application RootActor only; no other authority)\n"
                        + "  --allow-clock (initial application RootActor only; synchronous epoch nanoseconds)\n"
                        + "  --allow-timing (initial application RootActor only; monotonic nanoseconds,\n"
                        + "      one-shot timers and Future deadline observation; independent of --allow-clock)\n"
                        + "  --allow-execution (initial application RootActor only; direct OS child launch,\n"
                        + "      no shell, no Filesystem or other authority; before <file>, -e, REPL or the run/debug entry)\n"
                        + "  --allow-host-paths (initial application RootActor only; hostPaths.locate turns any\n"
                        + "      host path into a writable Filesystem over its directory; before <file>, -e,\n"
                        + "      REPL or the run/debug entry)\n"
                        + "  --allow-filesystem=<dir> (application RootActor only; one existing "
                        + "directory)\n"
                        + "  --filesystem-mode=portable|reinforced (with --allow-filesystem only; "
                        + "default portable)\n"
                        + "  --assure-filesystem-ordinary-access-profile (with --allow-filesystem and\n"
                        + "      explicit --filesystem-mode=reinforced only; host assertion, no value, once)\n"
                        + "  --service=<binding> (direct SOURCE message-service entry)\n"
                        + "  -h, --help\n"
                        + "  -v, --version\n\n"
                        + "Workspace run executes the explicit root-package logical <entry> "
                        + "from the current directory; neither 'run' nor <entry> is included "
                        + "in process.args().\n"
                        + "Debug executes one explicit file through the standard DAP debugger; "
                        + "its one PROTOS_DEBUG_READY JSON record is emitted on stdout before "
                        + "guest execution and guest output then travels through DAP.\n"
                        + "Language-server starts the toolchain-matched static service using "
                        + "standard LSP over stdin/stdout; stdout is protocol-only while active.\n"
                        + "Format writes the canonical form of one UTF-8 <file>, or of stdin "
                        + "when no <file> is given, to stdout; it never modifies files. "
                        + "Invalid source is echoed unchanged with a diagnostic and exit 1.\n"
                        + "Lint statically reports parser errors and lint warnings for one "
                        + "UTF-8 <file>, or stdin, on stdout without executing it; exit 1 "
                        + "on a parser error or, with --fail-on-warning, on any warning, "
                        + "2 on usage errors, and 3 when the source cannot be read.\n"
                        + "Test Tool --jobs N selects positive logical execution capacity; "
                        + "without --jobs the Test Tool uses jobs = 1.\n"
                        + "Test Tool --tui explicitly selects interactive presentation on the "
                        + "controlling terminal; it is valid only as the first argument after "
                        + "'test', at most once, without a value and never with --list-cases. "
                        + "It needs the protos-ffm provider with ncursesw: integrated in the "
                        + "Native executable, or loaded on the JVM with --foreign-provider-path "
                        + "before 'test' (otherwise unavailable to the Test Tool). There is no "
                        + "automatic fallback; a misplaced, repeated or valued --tui, or "
                        + "--tui with --list-cases, fails with exit 1 before any Case runs. "
                        + "Cases do not inherit the interactive Tool's native libraries or "
                        + "Timing; their own explicit grants stay independent. "
                        + "Live controls: p pauses admission, r resumes, s requests confirmed "
                        + "Stop, and i inspects available failures. Admitted Cases drain normally. "
                        + "Stop exits 130 if Cases remain unadmitted, or 3 on infrastructure failure. "
                        + "Use tab and enter/space for visible controls; y confirms Stop, n rejects. "
                        + "Inspection uses up/down, enter, escape/backspace, q, v for Raw/Readable "
                        + "and left/right for evidence blocks. Runs without failures close automatically. "
                        + "Summaries and --show-output "
                        + "are written after the Screen closes. A presentation failure turns "
                        + "an otherwise successful exit 0 into 1.\n"
                        + "Application arguments are available through process.args(); "
                        + "the file/source launcher identity is excluded.\n"
                        + "Direct file/debug execution resolves explicit ./ and ../ module "
                        + "specifiers relative to the importing source inside the selected "
                        + "entry-directory tree; there is no CWD fallback or implicit extension.\n"
                        + "The CLI provisions stdin/stdout/stderr as byte streams with "
                        + "UTF-8 host-selected Encoding associations.\n"
                        + "File and -e execution write only explicit program output; "
                        + "the interactive REPL also displays evaluation results.\n"
                        + "--foreign-provider-path loads external foreign provider plugins "
                        + "from exactly the listed JARs or directories (separated by the "
                        + "platform path separator; repeatable); they run trusted in process.\n"
                        + "--allow-library <alias>=<target> authorizes one native library for "
                        + "the protos-ffm provider: import(\"ffi:<alias>\") then loads exactly "
                        + "<target>, an exact load name (such as libsqlite3.so.0) or an absolute "
                        + "path, passed unchanged to the operating-system loader. It is "
                        + "repeatable with distinct case-sensitive aliases; duplicate aliases, "
                        + "relative paths and malformed assignments are usage errors. No "
                        + "library is authorized by default, and the provider itself must still "
                        + "be loaded with --foreign-provider-path. An authorized library runs "
                        + "trusted in process with every effect the operating-system process "
                        + "may produce (native file and network access, transitive "
                        + "dependencies and initializers, global state shared among Actors, "
                        + "blocking, memory corruption, process termination); it is not a "
                        + "sandbox and grants no Filesystem, Network or other Protos "
                        + "capability. It is not available to bundled Tools.\n"
                        + "For run and debug, --foreign-provider-path and --allow-library may "
                        + "precede the subcommand or follow it before the <entry> or <file>; "
                        + "both positions are combined and an alias may still be given only "
                        + "once. They select only the application RuntimeHost; after the entry "
                        + "they are ordinary process.args() elements. Package preflight and "
                        + "materialization are unchanged, and --inspect stays limited to file, "
                        + "-e, or REPL execution.\n"
                        + "--inspect is opt-in: it authorizes only the std:inspect module for "
                        + "this file, -e, or REPL invocation, which is denied by default; it "
                        + "may be given once and combined with --foreign-provider-path in any "
                        + "order before the input; arguments after the input are passed "
                        + "unchanged to process.args().\n"
                        + "--allow-filesystem=<dir> grants the application RootActor a "
                        + "filesystem capability over exactly one existing directory, "
                        + "recursively and confined to it; a relative <dir> resolves against "
                        + "the current directory, and the directory is never created. It "
                        + "may be given once, before the "
                        + "input; the same spelling after the input is an ordinary "
                        + "process.args() element. It is not available to bundled Tools and "
                        + "implies no Network, Resolver or inspection authority. "
                        + "--filesystem-mode selects the provider of that one grant, at most "
                        + "once, before the input (for run and debug, before or after the "
                        + "subcommand), in any order with --allow-filesystem: portable, the "
                        + "default, is the ordinary provider of the host filesystem, which "
                        + "requires the host to keep the directory, its ancestors and mounts "
                        + "under its control and is not a sandbox against concurrent hostile "
                        + "namespace changes; reinforced is the kernel-confined Linux provider "
                        + "and fails before guest execution where its platform requirements "
                        + "are not met. There is no fallback between modes. A grant without "
                        + "--filesystem-mode prints a migration notice on stderr; use "
                        + "--filesystem-mode=reinforced to keep the former default.\n"
                        + "--assure-filesystem-ordinary-access-profile is default-off and "
                        + "takes no value. It requires --allow-filesystem=<dir> and an explicit "
                        + "--filesystem-mode=reinforced, may be given once before the input "
                        + "(for run and debug, before or after the subcommand) and is not "
                        + "available to bundled Tools, help or version; after the input it is "
                        + "an ordinary process.args() element. It is the host's assertion that "
                        + "the granted directory meets the ordinary access profile and the "
                        + "access and protected-binding obligations of Files.publishBytes "
                        + "during publication and cleanup; Protos does not certify, detect or "
                        + "infer it. Reinforced mode alone does not enable safe publication. "
                        + "It grants no Entropy: publication still needs --allow-entropy.\n"
                        + "--allow-resolver is independent of --allow-network and "
                        + "all other grants, and grants no TCP. Give it once before a SOURCE, "
                        + "-e, REPL, run or debug application entry, including SOURCE and MODULE "
                        + "services. It is unavailable to Tools, help and version. After the "
                        + "entry it is an ordinary process.args() element.\n"
                        + "After 'test --project <dir>', --allow-network and --allow-resolver "
                        + "are independent default-off Test Tool options, each given at most "
                        + "once: they grant nothing to the Test Tool Process and authorize only "
                        + "admitted external project Cases, which receive the capabilities as "
                        + "environment.network and environment.resolver.\n"
                        + "Interactive REPL: arrow-key editing/history; Ctrl-D exits.");
    }

    static final class ReplHistory extends DefaultHistory {
        @Override
        public void add(Instant time, String input) {
            for (String line : input.split("\\R", -1)) {
                if (!line.isBlank()) super.add(time, line);
            }
        }
    }

    private enum ReplInputResult {
        COMPLETE,
        INCOMPLETE,
        EXIT
    }

    private record Session(
            ProtosActivation activation,
            ProtosProcessRuntime process,
            ProtosPolyglotRuntimeHost runtimeHost,
            ProtosPolyglotProcessContext processContext) implements AutoCloseable {
        ProtosExecutionOutcome execute(Source source) {
            return execute(source, null);
        }

        ProtosExecutionOutcome execute(Source source, Consumer<ProtosTask> association) {
            if (processContext == null) {
                throw new IllegalStateException(
                        "session is not bound to a Polyglot Process Context");
            }
            return processContext.execute(
                    Objects.requireNonNull(source, "source"), activation, association);
        }

        ProtosExecutionOutcome executeModuleSource(ProtosModuleSource source) {
            if (processContext == null) {
                throw new IllegalStateException(
                        "session is not bound to a Polyglot Process Context");
            }
            // D242: executable bundled-tool entries are SOURCE files, not ambient
            // MODULE roots. Keep the Process/Actor/Context/capabilities, but bind the
            // canonical source key so ./Helper.protos resolves from this entry.
            ProtosModuleSource selected = Objects.requireNonNull(source, "source");
            if (!selected.key().isSource()) {
                throw new IllegalArgumentException(
                        "bundled tool entry must be an exact SOURCE");
            }
            ProtosActivation sourceActivation =
                    activation.prelude().orElseThrow().newModuleActivation(
                            activation.actorModuleState(),
                            selected.key(),
                            activation.context(),
                            activation.executionDomain());
            return processContext.executeModuleSource(selected, sourceActivation);
        }

        Object evaluatePersistent(Source source) {
            if (processContext == null) {
                throw new IllegalStateException(
                        "session is not bound to a Polyglot Process Context");
            }
            return processContext.evaluatePersistent(
                    Objects.requireNonNull(source, "source"), activation);
        }

        ProtosPolyglotProcessContext.ReplPresentation evaluateReplUnit(
                Source source,
                java.util.function.Function<Object, String> render,
                java.util.function.Function<ProtosSignalException, String> renderError) {
            if (processContext == null) {
                throw new IllegalStateException(
                        "session is not bound to a Polyglot Process Context");
            }
            return processContext.evaluatePersistentReplUnit(
                    Objects.requireNonNull(source, "source"), activation, render, renderError);
        }

        void terminate() {
            if (processContext != null && processContext.persistentReplPlacedForRuntime()) {
                // The attached scheduler drives cancellation, unwind and committed cleanup of
                // the RootActor; this host thread only waits outside any Actor segment.
                process.requestTerminationForRuntime();
                process.rootActorForRuntime().executionDomain().requestSchedulerWakeupForRuntime();
                process.awaitTerminationForRuntime();
                processContext.awaitTerminalDispositionForRuntime();
                processContext.endPersistentReplForRuntime();
                if (runtimeHost != null) {
                    runtimeHost.close();
                }
                return;
            }
            if (processContext != null
                    && process.lifecycleState()
                            != ProtosProcessRuntime.LifecycleState.TERMINATED) {
                processContext.callForRuntime(
                        () -> {
                            process.requestTerminationForRuntime();
                            process.rootActorForRuntime()
                                    .executionDomain()
                                    .dispatchUntilIdle();
                            return null;
                        });
            } else {
                process.requestTerminationForRuntime();
            }
            process.awaitTerminationForRuntime();
            if (processContext != null) {
                processContext.awaitTerminalDispositionForRuntime();
            }
            if (runtimeHost != null) {
                runtimeHost.close();
            }
        }

        @Override
        public void close() {
            terminate();
        }
    }
}
