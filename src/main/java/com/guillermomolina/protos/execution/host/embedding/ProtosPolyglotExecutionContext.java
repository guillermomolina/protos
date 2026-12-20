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
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Value;

/**
 * One host-owned Polyglot context that may be entered by multiple Protos carrier threads.
 *
 * <p>This is implementation machinery, not a Protos semantic context, Process, Actor, Task, or
 * carrier identity. Each execution enters and leaves the Polyglot context on the current carrier.
 * A per-context read/write lifecycle lock allows executions to overlap while preventing close from
 * racing an in-flight guest segment; it is not a global execution lock or language-level GIL.
 * Semantic execution state remains explicit in {@link ProtosActivation}.
 */
public final class ProtosPolyglotExecutionContext implements AutoCloseable {
    private final Context context;
    private final ProtosSourceReadabilityAuthority sourceReadability;
    private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock(true);
    private final Lock executionLock = lifecycle.readLock();
    private final Lock closeLock = lifecycle.writeLock();
    private final Runnable closedCallback;
    /** True only when this host built the Context with its native POSIX process handler. */
    private final boolean nativeProcessProvider;
    private volatile boolean closeRequested;
    private volatile boolean closed;
    /** A close disposition exists: an attempt finished, or the close was refused before one. */
    private volatile boolean closeTerminal;
    /**
     * The disposition is a refusal recorded before {@link Context#close()} was ever called, so a
     * later attempt is a genuine first close. A failed {@link Context#close()} is never retried:
     * the Polyglot Context may already be closed when it reports a live sub-process.
     */
    private boolean closeRefused;
    private Throwable closeFailure;
    /** The language state of this Context, bound once when it opens. */
    private volatile ProtosLanguageContext languageContext;

    private ProtosPolyglotExecutionContext(
            Context context,
            ProtosSourceReadabilityAuthority sourceReadability,
            Runnable closedCallback,
            boolean nativeProcessProvider) {
        this.context = Objects.requireNonNull(context, "context");
        this.nativeProcessProvider = nativeProcessProvider;
        this.sourceReadability = Objects.requireNonNull(sourceReadability, "sourceReadability");
        this.closedCallback = Objects.requireNonNull(closedCallback, "closedCallback");
    }

    public static ProtosPolyglotExecutionContext open(
            InputStream in, OutputStream out, OutputStream err) {
        return open(null, in, out, err, () -> {});
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static ProtosPolyglotExecutionContext open(
            Engine engine,
            InputStream in,
            OutputStream out,
            OutputStream err,
            Runnable closedCallback) {
        return open(engine, in, out, err, closedCallback, false);
    }

    /**
     * Opens a Context that additionally sets {@code protos.Inspect=true} when {@code
     * inspectionAuthorized} is true (CLI010). When false the option is deliberately left unset so
     * an embedder-supplied Engine option is never overwritten.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static ProtosPolyglotExecutionContext open(
            Engine engine,
            InputStream in,
            OutputStream out,
            OutputStream err,
            Runnable closedCallback,
            boolean inspectionAuthorized) {
        return open(engine, in, out, err, closedCallback, inspectionAuthorized, false);
    }

    /**
     * As above; {@code processCreationAuthorized} additionally permits native process creation
     * in this Context only, for a Process that holds an explicitly selected execution grant. It
     * does not widen the source-readability IO access, all access or any other permission. Every
     * Context opened here permits thread creation, for the stack-preserving Task threads.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    static ProtosPolyglotExecutionContext open(
            Engine engine,
            InputStream in,
            OutputStream out,
            OutputStream err,
            Runnable closedCallback,
            boolean inspectionAuthorized,
            boolean processCreationAuthorized) {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");
        Objects.requireNonNull(closedCallback, "closedCallback");

        ProtosSourceReadabilityAuthority sourceReadability =
                new ProtosSourceReadabilityAuthority();
        Context.Builder builder =
                Context.newBuilder(ProtosLanguage.ID)
                        .in(in)
                        .out(out)
                        .err(err)
                        .allowIO(sourceReadability.ioAccess())
                        // The standalone host is its own embedder: its Tasks wait in place on
                        // their own threads. Thread creation confers no guest authority.
                        .allowCreateThread(true);
        if (engine != null) {
            builder.engine(engine);
        }
        if (inspectionAuthorized) {
            builder.option("protos.Inspect", "true");
        }
        if (processCreationAuthorized) {
            try {
                builder.processHandler(new ProtosPosixProcessHandler());
            } catch (IOException unavailable) {
                throw new IllegalStateException("the authorized Process has no native process provider", unavailable);
            }
            builder.allowCreateProcess(true);
        }
        Context context = builder.build();
        boolean initialized = false;
        try {
            context.initialize(ProtosLanguage.ID);
            ProtosPolyglotExecutionContext host =
                    new ProtosPolyglotExecutionContext(
                            context, sourceReadability, closedCallback, processCreationAuthorized);
            /*
             * The wrapper is bound to its Context's ProtosLanguageContext once, so bounded
             * Context-local platform services such as PLAT022 admission reach this wrapper on any
             * entry, including framework-owned Value execution. It is not Protos Process, Actor,
             * Task, or semantic Context identity and carries no guest state.
             */
            context.enter();
            try {
                ProtosLanguageContext bound = ProtosLanguageContext.current();
                bound.bindHostExecutionContextForRuntime(host);
                host.languageContext = bound;
            } finally {
                context.leave();
            }
            initialized = true;
            return host;
        } finally {
            if (!initialized) {
                context.close();
            }
        }
    }

    /**
     * Parses through the registered public Protos language and runs one semantic root task.
     *
     * <p>The current carrier enters only for the bounded parse/execution extent. Concurrent calls
     * share this same Context and may execute simultaneously. The returned value is the existing
     * inert {@link ProtosExecutionOutcome}; I026-D still owns any Polyglot-visible value model.
     */
    public ProtosExecutionOutcome execute(Source source, ProtosActivation activation) {
        return execute(source, activation, null);
    }

    /** Forwards an optional association of the initial application RootTask. */
    public ProtosExecutionOutcome execute(
            Source source, ProtosActivation activation, Consumer<ProtosTask> association) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(activation, "activation");
        return callEntered(
                () -> {
                    // An arbitrary host Source keeps Truffle's ordinary source cache.
                    CallTarget target = ProtosLanguageContext.current().parsePublic(source);
                    return ProtosRootTaskExecution.execute(target, activation, association);
                });
    }

    ProtosExecutionOutcome executeFile(
            Path path,
            CharSequence characters,
            ProtosActivation activation) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(characters, "characters");
        Objects.requireNonNull(activation, "activation");
        return callEntered(
                () -> {
                    ProtosLanguageContext languageContext = ProtosLanguageContext.current();
                    Source source = languageContext.materializeFileSource(path, characters);
                    CallTarget target = languageContext.compileAdmittedSource(source);
                    return ProtosRootTaskExecution.execute(target, activation);
                });
    }

    ProtosExecutionOutcome executeModuleSource(
            ProtosModuleSource moduleSource,
            ProtosActivation activation) {
        return executeModuleSource(moduleSource, activation, null);
    }

    ProtosExecutionOutcome executeModuleSource(
            ProtosModuleSource moduleSource,
            ProtosActivation activation, Consumer<ProtosTask> association) {
        Objects.requireNonNull(moduleSource, "moduleSource");
        Objects.requireNonNull(activation, "activation");
        return callEntered(
                () -> {
                    ProtosLanguageContext languageContext = ProtosLanguageContext.current();
                    Source source = languageContext.materializeModuleSource(moduleSource);
                    CallTarget target = languageContext.compileAdmittedSource(source);
                    return ProtosRootTaskExecution.execute(target, activation, association);
                });
    }

    /**
     * Parses and evaluates one persistent top-level unit without manufacturing a new RootActor task.
     *
     * <p>The caller owns the persistent activation contract (currently the REPL). Guest execution
     * still occurs only while this Process Context is entered.
     */
    Object evaluatePersistent(Source source, ProtosActivation activation) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(activation, "activation");
        return callEntered(
                () -> {
                    CallTarget target = preparePersistent(source, activation);
                    try {
                        return target.call(activation);
                    } catch (ProtosSignalException escaped) {
                        /*
                         * CLI008-C1: this unit has no Task, so the escaping occurrence is its
                         * terminal failure. Project it while the Context is still entered.
                         */
                        escaped.attachTerminalDiagnosticTraceForRuntime(
                                ProtosDiagnosticTraceCapture.capture(escaped));
                        throw escaped;
                    }
                });
    }

    /**
     * Evaluates one persistent CLI REPL submitted unit in the scheduler-attached RootActor of
     * this Process ({@code FUTURES_AND_TASKS.md} §29, Persistent CLI REPL execution and
     * suspension). Parsing precedes any reservation, so incomplete or invalid input executes no
     * guest code. The unit then holds a Task-free execution reservation of {@code actor} until it
     * completed or was abandoned, and runs every guest segment under scheduler admission through
     * the canonical target and its C-prime continuation.
     */
    <R> R evaluatePersistentReplUnit(
            Source source,
            ProtosActivation activation,
            ProtosActor actor,
            ProtosActorScheduler scheduler,
            Function<Object, R> project,
            Function<ProtosSignalException, R> projectError,
            BooleanSupplier live) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(activation, "activation");
        return callEntered(
                () -> {
                    CallTarget target = preparePersistent(source, activation);
                    if (!actor.tryReserveTaskFreeExecutionForRuntime()) {
                        throw new IllegalStateException("the REPL RootActor is terminating");
                    }
                    try {
                        return ProtosHostEntrySuspension.drivePersistentUnit(
                                scheduler,
                                actor,
                                () -> target.call(activation),
                                project,
                                projectError,
                                live);
                    } finally {
                        actor.executionDomain().finishTaskFreeExecutionReservationForRuntime();
                    }
                });
    }

    /** Shared persistent-source preparation: numeric Prelude binding and ordinary parsing. */
    private static CallTarget preparePersistent(Source source, ProtosActivation activation) {
        ProtosLanguageContext languageContext = ProtosLanguageContext.current();
        activation.prelude().ifPresent(languageContext::bindNumericFactoryPreludeForRuntime);
        // REPL inputs are not import sources; they keep Truffle's ordinary cache.
        return languageContext.parsePublic(source);
    }

    <T> T callEntered(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        executionLock.lock();
        try {
            requireOpen();
            context.enter();
            Throwable failure = null;
            try {
                return action.get();
            } catch (RuntimeException | Error executionFailure) {
                failure = executionFailure;
                throw executionFailure;
            } finally {
                try {
                    context.leave();
                } catch (RuntimeException | Error leaveFailure) {
                    if (failure != null) {
                        failure.addSuppressed(leaveFailure);
                    } else {
                        throw leaveFailure;
                    }
                }
            }
        } finally {
            executionLock.unlock();
            finishRequestedClose();
        }
    }

    /**
     * True when the current entered Polyglot Context places a Protos Process: it is owned by a
     * Protos host wrapper, or it is a PLAT054 standard embedding placing its own Process.
     */
    static boolean hasEnteredContextForRuntime() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        return entered != null
                && (entered.hostExecutionContextOrNullForRuntime() != null
                        || entered.isStandardEmbeddingForRuntime());
    }

    /**
     * I190-A: whether the entered Context is an explicitly authorized private compiler Context.
     * Deliberately distinct from {@link #hasEnteredContextForRuntime()}: such a Context hosts no
     * Process and is accepted only at the Core bootstrap and source-loading boundaries.
     */
    static boolean hasEnteredCompilerContextForRuntime() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        return entered != null && entered.isCompilerContextForRuntime();
    }

    private static ProtosPolyglotExecutionContext enteredHostOrNull() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        return entered == null ? null : entered.hostExecutionContextOrNullForRuntime();
    }

    /**
     * PERF033-A: wraps a guest interop object as a {@link Value} bound to this Context, for
     * framework-owned host-to-guest execution. No Context entry is performed here.
     */
    Value asValueForRuntime(Object guestObject) {
        Objects.requireNonNull(guestObject, "guestObject");
        requireOpen();
        return context.asValue(guestObject);
    }

    static void admitPhysicalSourceForRuntime(Path path) {
        ProtosPolyglotExecutionContext current = enteredHostOrNull();
        if (current == null) {
            throw new IllegalStateException(
                    "physical Source admission requires an entered Protos Process Context");
        }
        current.sourceReadability.admit(path);
    }

    private void requireOpen() {
        if (closeRequested || closed) {
            throw new IllegalStateException("Polyglot Protos execution context is closed");
        }
    }

    /**
     * Requests platform cleanup after semantic Process termination.
     *
     * <p>If invoked from an entered carrier, actual Context.close is deferred until that carrier
     * leaves. New entries fail immediately after the request. Calls from other threads may wait for
     * already-entered carriers through the existing exclusive close side. A thread entered in
     * this Context by other means, such as a Task thread, never closes the Context itself: a
     * carrier that leaves, or the host thread awaiting the close disposition, closes it.
     */
    void requestClose() {
        closeRequested = true;
        if (lifecycle.getReadHoldCount() != 0 || enteredInThisContext()) {
            return;
        }
        finishRequestedClose();
    }

    /**
     * Shuts down and joins the Process's Task threads before the Context closes. An abandoned
     * execution unwinds on its own thread, entered in this Context, and the Context cannot close
     * while any thread is still entered. The Process is already terminated, so no guest code runs.
     */
    private void closeTaskThreadsBeforeClose() {
        ProtosLanguageContext bound = languageContext;
        if (bound != null) {
            bound.closeHostedTaskThreads();
        }
    }

    private boolean enteredInThisContext() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        return entered != null && entered.hostExecutionContextOrNullForRuntime() == this;
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private void finishRequestedClose() {
        if (!closeRequested || closed || closeTerminal || lifecycle.getReadHoldCount() != 0) {
            return;
        }
        closeLock.lock();
        try {
            if (closed || closeTerminal) {
                return;
            }
            Throwable failure = null;
            try {
                closeTaskThreadsBeforeClose();
                context.close();
                closed = true;
                closedCallback.run();
            } catch (RuntimeException | Error closeFailure) {
                failure = closeFailure;
                throw closeFailure;
            } finally {
                synchronized (this) {
                    this.closeFailure = failure;
                    closeTerminal = true;
                    notifyAll();
                }
            }
        } finally {
            closeLock.unlock();
        }
    }

    /**
     * Records that the host refused to close this Context, without calling {@link
     * Context#close()}, because resources the Context created are still in host custody. New
     * entries fail at once and waiters observe {@code reason} as the close disposition. Never
     * waits and takes no lifecycle lock, so an entered carrier may call it.
     *
     * @return false when a close disposition already existed, so nothing was refused
     */
    boolean refuseCloseForRuntime(Throwable reason) {
        Objects.requireNonNull(reason, "reason");
        synchronized (this) {
            if (closed || closeTerminal) {
                return false;
            }
            closeRequested = true;
            closeRefused = true;
            closeFailure = reason;
            closeTerminal = true;
            notifyAll();
            return true;
        }
    }

    /**
     * Performs the first real close after a refusal, once the caller established that the host
     * custody which caused the refusal is discharged. The callback runs once, only after a
     * successful close. A failure keeps the refusal reason as a suppressed exception, so the
     * error its waiters observed is never silently dropped, and is final.
     *
     * @return null when the Context is really closed, otherwise the close disposition
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    Throwable closeAfterRefusalForRuntime() {
        if (lifecycle.getReadHoldCount() != 0) {
            throw new IllegalStateException(
                    "Polyglot Protos execution context cannot close from an executing carrier");
        }
        closeLock.lock();
        try {
            Throwable refusal;
            synchronized (this) {
                if (closed) {
                    return null;
                }
                if (!closeRefused) {
                    return closeFailure;
                }
                closeRefused = false;
                refusal = closeFailure;
            }
            try {
                closeTaskThreadsBeforeClose();
                context.close();
            } catch (RuntimeException | Error failure) {
                if (refusal != null && refusal != failure) {
                    failure.addSuppressed(refusal);
                }
                synchronized (this) {
                    closeFailure = failure;
                    notifyAll();
                }
                return failure;
            }
            synchronized (this) {
                closed = true;
                closeFailure = null;
                notifyAll();
            }
            closedCallback.run();
            return null;
        } finally {
            closeLock.unlock();
        }
    }

    Throwable awaitCloseDispositionForRuntime() {
        // A close requested on a thread that could not close the Context is finished here.
        if (closeRequested && lifecycle.getReadHoldCount() == 0 && !enteredInThisContext()) {
            try {
                finishRequestedClose();
            } catch (RuntimeException | Error recorded) {
                // Recorded as the close disposition, which is returned below.
            }
        }
        boolean interrupted = false;
        Throwable failure;
        synchronized (this) {
            while (!closeTerminal) {
                try {
                    wait();
                } catch (InterruptedException interruption) {
                    interrupted = true;
                }
            }
            failure = closeFailure;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return failure;
    }

    /**
     * Binds {@code grant}'s launcher to this Context's own process builder, capturing the
     * Context's current working directory as the grant's stable default. This Context's
     * source-readability file system denies that query, so the host's absolute invocation
     * directory, captured here once, is the default instead; IO access is not widened. Runs on
     * the host thread that hosts the Process, before any guest code of that Process.
     *
     * @throws IllegalStateException when this Context does not permit process creation
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    void bindExecutionLauncherForRuntime(ProtosExternalExecutionCapabilityValue grant) {
        Objects.requireNonNull(grant, "grant");
        context.enter();
        try {
            TruffleLanguage.Env env = ProtosLanguageContext.current().env();
            if (!env.isCreateProcessAllowed()) {
                throw new IllegalStateException(
                        "Process Context does not permit native process creation");
            }
            grant.bindLauncherForRuntime(
                    ProtosExternalExecutionHostFacility.hostLauncher(
                            env,
                            Path.of("").toAbsolutePath().toString(),
                            nativeProcessProvider));
        } finally {
            context.leave();
        }
    }

    Engine engineForTesting() {
        return context.getEngine();
    }

    boolean isClosedForTesting() {
        return closed;
    }

    /** True once {@link Context#close()} completed successfully. */
    boolean closedForRuntime() {
        return closed;
    }

    @Override
    public void close() {
        if (lifecycle.getReadHoldCount() != 0) {
            throw new IllegalStateException(
                    "Polyglot Protos execution context cannot close from an executing carrier");
        }
        closeRequested = true;
        finishRequestedClose();
    }
}
