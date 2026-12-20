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
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosExecutionAbandoned;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.RootCallTarget;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.Objects;

/** Core module semantics layered over the host-defined resolver boundary. */
public final class ProtosModuleRuntime {
    private final ProtosModuleResolver resolver;

    public ProtosModuleRuntime(ProtosModuleResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * Backend-private PLAT025 lifecycle state for one exact standard import.
     *
     * <p>This is deliberately not a continuation. The child Bytecode root owns
     * all resumable interpreter state through the ordinary C-prime
     * ContinuationResult. This carrier only remembers how to commit or discard
     * the exact Actor-local module record when that child truly terminates.</p>
     */
    static final class PreparedModuleInitialization {
        private final ProtosModuleKey key;
        private final ProtosActorModuleState actorState;
        private final ProtosActorModuleState.ModuleRecord record;
        private final ProtosObjectValue instance;
        private final RootCallTarget bodyTarget;
        private final ProtosActivation activation;
        private final ProtosActivation caller;
        private final boolean ownsInitialization;
        private boolean finalized;

        private PreparedModuleInitialization(
                ProtosModuleKey key,
                ProtosActorModuleState actorState,
                ProtosActorModuleState.ModuleRecord record,
                ProtosObjectValue instance,
                RootCallTarget bodyTarget,
                ProtosActivation activation,
                ProtosActivation caller,
                boolean ownsInitialization) {
            this.key = Objects.requireNonNull(key, "key");
            this.actorState = Objects.requireNonNull(actorState, "actorState");
            this.record = Objects.requireNonNull(record, "record");
            this.instance = Objects.requireNonNull(instance, "instance");
            this.bodyTarget = bodyTarget;
            this.activation = Objects.requireNonNull(activation, "activation");
            this.caller = Objects.requireNonNull(caller, "caller");
            this.ownsInitialization = ownsInitialization;
            if (ownsInitialization != (bodyTarget != null)) {
                throw new IllegalArgumentException(
                        "module lifecycle ownership must match child-root presence");
            }
        }

        static PreparedModuleInitialization cached(
                ProtosModuleKey key,
                ProtosActorModuleState actorState,
                ProtosActorModuleState.ModuleRecord record,
                ProtosActivation caller) {
            return new PreparedModuleInitialization(
                    key,
                    actorState,
                    record,
                    record.instance(),
                    null,
                    caller,
                    caller,
                    false);
        }

        static PreparedModuleInitialization initializing(
                ProtosModuleKey key,
                ProtosActorModuleState actorState,
                ProtosActorModuleState.ModuleRecord record,
                ProtosObjectValue instance,
                RootCallTarget bodyTarget,
                ProtosActivation activation,
                ProtosActivation caller) {
            return new PreparedModuleInitialization(
                    key,
                    actorState,
                    record,
                    instance,
                    Objects.requireNonNull(bodyTarget, "bodyTarget"),
                    activation,
                    caller,
                    true);
        }

        boolean isImmediate() {
            return !ownsInitialization;
        }

        RootCallTarget bodyTarget() {
            return bodyTarget;
        }

        ProtosActivation activation() {
            return activation;
        }

        ProtosObjectValue immediateResult() {
            if (!isImmediate()) {
                throw new IllegalStateException(
                        "initializing module has a child root");
            }
            return instance;
        }

        Object finish(@SuppressWarnings("unused") Object bodyResult) {
            if (!ownsInitialization) {
                return instance;
            }
            if (finalized) {
                throw new IllegalStateException(
                        "module initialization lifecycle already finalized");
            }
            record.markReady();
            finalized = true;
            return instance;
        }

        void fail() {
            if (!ownsInitialization || finalized) {
                return;
            }
            actorState.removeIfSame(key, record);
            finalized = true;
        }

        RuntimeException mapUnexpectedHostFailure(RuntimeException failure) {
            Objects.requireNonNull(failure, "failure");
            if (!ownsInitialization) {
                return failure;
            }
            fail();
            if (failure instanceof ProtosExecutionAbandoned) {
                // An abandoned execution runs no further guest code: never a guest Error.
                return failure;
            }
            return new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
    }

    /**
     * D242 activation frame of one source-backed import.
     *
     * <p>MODULE: {@code importResult} is a fresh ordinary public object and {@code lexicalContext}
     * a distinct private initializer Context; runtime-provisioned Standard Library facilities are
     * installed only into the private Context. SOURCE: both are the same complete source Context,
     * exactly as before D242. The import result is cached before the initializer executes and is
     * never replaced by the initializer's final value.
     */
    private record ModuleFrame(ProtosObjectValue importResult, ProtosObjectValue lexicalContext) {
        static ModuleFrame allocate(ProtosPrelude prelude, ProtosModuleKey key) {
            if (key.isModule()) {
                ProtosObjectValue publicModule = prelude.newPublicModuleObject();
                ProtosObjectValue privateContext = prelude.newExecutionContext();
                prelude.installStandardModuleMembersForRuntime(key, privateContext);
                return new ModuleFrame(publicModule, privateContext);
            }
            if (!key.isSource()) {
                throw new IllegalStateException("source-backed import requires MODULE or SOURCE");
            }
            ProtosObjectValue sourceContext = prelude.newExecutionContext();
            prelude.installStandardModuleMembersForRuntime(key, sourceContext);
            return new ModuleFrame(sourceContext, sourceContext);
        }

        ProtosActivation activation(
                ProtosPrelude prelude,
                ProtosActorModuleState actorState,
                ProtosModuleKey key,
                ProtosActorExecutionDomain domain) {
            if (importResult == lexicalContext) {
                return prelude.newModuleActivation(actorState, key, lexicalContext, domain);
            }
            return prelude.newModuleInitializerActivation(
                    actorState, key, lexicalContext, importResult, domain);
        }
    }

    /**
     * I158 / D251-A1: prepares the initial MODULE/SOURCE of one Actor initialization for the
     * Task-free bootstrap C-prime root instead of executing it synchronously.
     *
     * <p>This is the same prepared-import algorithm used by standard Bytecode imports: authority is
     * checked before any record exists, the MODULE/SOURCE frame is allocated, RootActor bootstrap
     * locals are installed only into the private MODULE initializer Context (or the complete
     * SOURCE Context, never the public MODULE object), the record is inserted INITIALIZING before
     * any code executes, and the compiled body plus its activation are returned. The returned
     * {@link PreparedModuleInitialization} owns the single {@code finish()} (READY) or {@code
     * fail()} (cache removal) of the record, so a suspended body keeps its key, record and objects
     * and a resumption is never a second initialization attempt. No Task is attached.
     *
     * <p>An existing record is the ordinary cache-hit result for a spawned Actor; for a RootActor
     * initial module with bootstrap authority it is an internal invariant violation, exactly as for
     * the synchronous loader.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    PreparedModuleInitialization prepareActorInitialModule(
            ProtosModuleKey key,
            ProtosActivation bootstrapActivation,
            Map<String, ?> bootstrapLocals) {
        Objects.requireNonNull(bootstrapLocals, "bootstrapLocals");
        return prepareBytecodeCanonicalModule(
                key, bootstrapActivation, null, bootstrapLocals, !bootstrapLocals.isEmpty());
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private RootCallTarget compileUncachedModuleBody(ProtosModuleKey key) throws Exception {
        ProtosModuleSource source =
                Objects.requireNonNull(resolver.loadSource(key), "module source")
                        .requireKey(key);
        ProtosLanguageContext languageContext = ProtosLanguageContext.current();
        /*
         * The single admitted-source entry: the module body target may be shared by compatible
         * Contexts, while its activation, module instance and Actor-local record stay fresh.
         * An installed I190-A recognizer still selects recognition for this Context.
         */
        return (RootCallTarget)
                languageContext.compileAdmittedSource(
                        languageContext.materializeModuleSource(source));
    }

    private PreparedModuleInitialization prepareBytecodeCanonicalModule(
            ProtosModuleKey key,
            ProtosActivation caller,
            ProtosTask task,
            Map<String, ?> bootstrapLocals,
            boolean initialBootstrap) {
        ProtosActorModuleState.ModuleRecord existing = authorizedRecordOrNull(key, caller);
        if (existing != null) {
            if (initialBootstrap) {
                throw new IllegalStateException(
                        "RootActor initial module was cached before bootstrap-local provisioning");
            }
            return PreparedModuleInitialization.cached(
                    key, caller.actorModuleState(), existing, caller);
        }
        return prepareFreshInitialization(key, caller, task, bootstrapLocals, initialBootstrap);
    }

    /**
     * Authority check followed by the Actor-local cache observation for one canonical key.
     *
     * <p>LIB022-B: authority of the entered Context is checked before any cached instance is
     * observed. Answers the READY or INITIALIZING record, or {@code null} on a miss.
     */
    ProtosActorModuleState.ModuleRecord authorizedRecordOrNull(
            ProtosModuleKey key, ProtosActivation caller) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caller, "caller");
        ProtosInspectFacility.requireAuthorizedImport(key, caller);
        return caller.actorModuleState().lookup(key).orElse(null);
    }

    /**
     * PLAT075 experiment: prepares a new initialization after the caller (the source-backed Core
     * import policy) has already decided that the Actor holds no record for {@code key}.
     *
     * <p>Authority is re-checked and the absence of a record is verified defensively; neither is a
     * second cache-decision algorithm. The returned lifecycle handle is the same {@link
     * PreparedModuleInitialization} the standard import produces.
     *
     * <p>It is invoked only when the structured experimental {@code execute} claims its token,
     * never by {@code begin}: this is where the INITIALIZING record is inserted, before the
     * initializer body or FOREIGN acquisition runs, and from here on completion and exact eviction
     * belong to the structured import protocol.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    PreparedModuleInitialization prepareDecidedCacheMiss(
            ProtosModuleKey key, ProtosActivation caller) {
        if (authorizedRecordOrNull(key, caller) != null) {
            throw new IllegalStateException(
                    "module initialization requested for a key that is already cached");
        }
        return prepareFreshInitialization(
                key, caller, caller.task().orElse(null), Map.of(), false);
    }

    private PreparedModuleInitialization prepareFreshInitialization(
            ProtosModuleKey key,
            ProtosActivation caller,
            ProtosTask task,
            Map<String, ?> bootstrapLocals,
            boolean initialBootstrap) {
        ProtosActorModuleState actorState = caller.actorModuleState();
        if (ProtosForeignModuleKey.owns(key)) {
            if (initialBootstrap) {
                throw new IllegalStateException("RootActor initial module must be source-backed");
            }
            // Foreign initialization is provider acquisition with no Protos child root: it
            // completes (or evicts its record) during preparation, so the result is immediate.
            return PreparedModuleInitialization.cached(
                    key, actorState, initializeForeignModule(key, caller, actorState), caller);
        }

        ProtosPrelude prelude =
                caller.prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "module import requires an owning Core prelude"));
        ModuleFrame frame = ModuleFrame.allocate(prelude, key);
        ProtosObjectValue moduleInstance = frame.importResult();
        if (initialBootstrap) {
            // D242: bootstrap grants are private initializer authority, never public exports.
            installBootstrapLocalsForRuntime(frame.lexicalContext(), bootstrapLocals);
        }
        ProtosActorModuleState.ModuleRecord record =
                new ProtosActorModuleState.ModuleRecord(moduleInstance);
        actorState.put(key, record); // normative cache-before-execute point

        try {
            ProtosActivation moduleActivation =
                    frame.activation(prelude, actorState, key, caller.executionDomain());
            if (task != null) {
                moduleActivation.attachTask(task);
            } else {
                moduleActivation.inheritDynamicControlState(caller);
            }

            RootCallTarget bodyTarget =
                    compileUncachedModuleBody(key);
            return PreparedModuleInitialization.initializing(
                    key,
                    actorState,
                    record,
                    moduleInstance,
                    bodyTarget,
                    moduleActivation,
                    caller);
        } catch (ProtosSignalException signal) {
            actorState.removeIfSame(key, record);
            throw signal;
        } catch (Exception hostOrCompilerFailure) {
            actorState.removeIfSame(key, record);
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
    }

    /** Resolves one exact semantic String in the caller's module-resolution environment. */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    public ProtosModuleKey resolveModuleKey(Object specifier, ProtosActivation caller) {
        Objects.requireNonNull(caller, "caller");
        if (!(specifier instanceof ProtosStringValue semanticString)) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }

        try {
            ProtosModuleKey foreign =
                    ProtosForeignModuleImports.resolveOrNull(semanticString.value(), caller);
            if (foreign != null) {
                return foreign;
            }
            ProtosModuleKey key =
                    Objects.requireNonNull(
                            resolver.resolve(semanticString.value(), caller.currentModuleKey()),
                            "module resolver returned null ModuleKey");
            if (ProtosForeignModuleKey.owns(key)) {
                // The foreign key domain is exclusive; a source key can never alias a foreign one.
                throw new IllegalStateException(
                        "source module resolver returned a foreign ModuleKey");
            }
            return key;
        } catch (ProtosSignalException signal) {
            throw signal;
        } catch (Exception hostFailure) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
    }

    /**
     * Loads one already-canonical module identity in the caller's Actor-local module state.
     *
     * <p>This deliberately bypasses specifier resolution. Actor bootstrap resolves in the creator
     * before the creation cutover and the destination consumes only the resulting ModuleKey.
     */
    public ProtosObjectValue loadCanonicalModule(
            ProtosModuleKey key, ProtosActivation caller) {
        return loadCanonicalModuleInternal(key, caller, null);
    }

    /**
     * PLAT051-A2 destination-local Standard Library access: loads one already-canonical module in
     * {@code caller}'s Actor-local module state through the Process module runtime installed behind
     * the caller Prelude's standard import facility. No global registry is consulted.
     */
    public static ProtosObjectValue loadCanonicalModuleThroughPreludeForRuntime(
            ProtosModuleKey key, ProtosActivation caller) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caller, "caller");
        ProtosPrelude prelude =
                caller.prelude()
                        .orElseThrow(
                                () -> new IllegalStateException("module loading requires a Core prelude"));
        ProtosModuleRuntime runtime = ProtosStandardImportProtocol.runtimeForPrelude(prelude);
        if (runtime == null) {
            throw new IllegalStateException("Core prelude has no standard import facility");
        }
        return runtime.loadCanonicalModule(key, caller);
    }

    /**
     * Loads one already-canonical module as {@link #loadCanonicalModuleThroughPreludeForRuntime}
     * does, inside the explicitly supplied Context: import authority, the Actor-local lookup and
     * the module body all run entered in {@code executionContext}, whose Engine owns the compiled
     * executable. The selection applies to this one operation only; no other Context is opened.
     */
    static ProtosObjectValue loadCanonicalModuleThroughPreludeForRuntime(
            ProtosModuleKey key,
            ProtosActivation caller,
            ProtosPolyglotExecutionContext executionContext) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(executionContext, "executionContext");
        return executionContext.callEntered(
                () -> {
                    ProtosPrelude prelude =
                            caller.prelude()
                                    .orElseThrow(
                                            () ->
                                                    new IllegalStateException(
                                                            "module loading requires a Core prelude"));
                    ProtosLanguageContext.current().bindNumericFactoryPreludeForRuntime(prelude);
                    ProtosModuleRuntime runtime =
                            ProtosStandardImportProtocol.runtimeForPrelude(prelude);
                    if (runtime == null) {
                        throw new IllegalStateException(
                                "Core prelude has no standard import facility");
                    }
                    return runtime.loadCanonicalModuleInternal(key, caller, executionContext);
                });
    }

    /**
     * Initializes one foreign module absent from the Actor cache, translating every host or
     * provider failure that crosses the import boundary into an ordinary Core Error.
     */
    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ProtosActorModuleState.ModuleRecord initializeForeignModule(
            ProtosModuleKey key,
            ProtosActivation caller,
            ProtosActorModuleState actorState) {
        try {
            return ProtosForeignModuleImports.initialize(key, caller, actorState);
        } catch (ProtosSignalException signal) {
            throw signal;
        } catch (Exception hostOrProviderFailure) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
    }

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private void installBootstrapLocalsForRuntime(
            ProtosObjectValue moduleInstance,
            Map<String, ?> bootstrapLocals) {
        for (Map.Entry<String, ?> entry : bootstrapLocals.entrySet()) {
            String name = Objects.requireNonNull(entry.getKey(), "bootstrap local name");
            Object value = Objects.requireNonNull(entry.getValue(), "bootstrap local value");
            if (moduleInstance.hasLocalSlot(name)) {
                throw new IllegalStateException(
                        "duplicate RootActor bootstrap local: " + name);
            }
            moduleInstance.createLocalSlot(name, value);
        }
    }

    /*
     * Direct synchronous loading for callers outside the I158 suspendible Actor bootstrap. The
     * RootActor initial module with bootstrap-local authority is prepared only through
     * prepareActorInitialModule, so this path never provisions bootstrap locals.
     */
    private ProtosObjectValue loadCanonicalModuleInternal(
            ProtosModuleKey key,
            ProtosActivation caller,
            ProtosPolyglotExecutionContext executionContext) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caller, "caller");
        // LIB022-B: authority of the entered Context is checked before any cached instance.
        ProtosInspectFacility.requireAuthorizedImport(key, caller);

        ProtosActorModuleState actorState = caller.actorModuleState();
        ProtosActorModuleState.ModuleRecord existing = actorState.lookup(key).orElse(null);
        if (existing != null) {
            return existing.instance();
        }
        if (ProtosForeignModuleKey.owns(key)) {
            return initializeForeignModule(key, caller, actorState).instance();
        }

        ProtosPrelude prelude =
                caller.prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "module import requires an owning Core prelude"));
        ModuleFrame frame = ModuleFrame.allocate(prelude, key);
        ProtosObjectValue moduleInstance = frame.importResult();
        ProtosActorModuleState.ModuleRecord record =
                new ProtosActorModuleState.ModuleRecord(moduleInstance);
        actorState.put(key, record); // normative cache-before-execute point

        try {
            ProtosModuleSource source =
                    Objects.requireNonNull(resolver.loadSource(key), "module source")
                            .requireKey(key);
            ProtosActivation moduleActivation =
                    frame.activation(prelude, actorState, key, caller.executionDomain());
            executeModuleSource(source, moduleActivation, executionContext);
            record.markReady();
            return moduleInstance;
        } catch (ProtosSignalException signal) {
            actorState.removeIfSame(key, record);
            throw signal;
        } catch (Exception hostOrCompilerFailure) {
            actorState.removeIfSame(key, record);
            throw new ProtosSignalException(ProtosCoreErrors.newError(caller));
        }
    }

    /**
     * Executes one resolved module in the owning Process Context when that Process is hosted.
     *
     * <p>Module identity, Actor-local cache state and cache-before-execute remain entirely outside
     * this implementation placement helper. Process-backed production drivers bind their Process
     * before guest execution and therefore use public parse. Deliberately unhosted/non-Process
     * Java semantic harnesses enter a fresh host-owned Polyglot context and use the same
     * Bytecode-backed public parse path while preserving direct signal propagation. An explicitly
     * selected Context is already entered by the caller and executes the body synchronously.
     */
    private Object executeModuleSource(
            ProtosModuleSource source,
            ProtosActivation activation,
            ProtosPolyglotExecutionContext selectedContext) {
        if (selectedContext != null) {
            ProtosLanguageContext languageContext = ProtosLanguageContext.current();
            return languageContext
                    .compileAdmittedSource(languageContext.materializeModuleSource(source))
                    .call(activation);
        }
        ProtosProcessRuntime process =
                activation.executionDomain()
                        .currentActorForRuntime()
                        .flatMap(actor -> actor.processForRuntime())
                        .orElse(null);
        if (process == null) {
            /*
             * I190-A: an explicitly authorized private compiler Context is already entered and
             * hosts no Process; its confined modules execute in it rather than in a temporary
             * host Context opened per import.
             */
            ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
            if (entered != null && entered.isCompilerContextForRuntime()) {
                return entered.compileAdmittedSource(
                                entered.materializeModuleSource(source))
                        .call(activation);
            }
        }
        if (process == null || process.executionHostForRuntime().isEmpty()) {
            try (ProtosPolyglotExecutionContext executionContext =
                    ProtosPolyglotExecutionContext.open(
                            InputStream.nullInputStream(),
                            OutputStream.nullOutputStream(),
                            OutputStream.nullOutputStream())) {
                return executionContext.callEntered(
                        () -> {
                            ProtosLanguageContext languageContext =
                                    ProtosLanguageContext.current();
                            return languageContext
                                    .compileAdmittedSource(
                                            languageContext.materializeModuleSource(source))
                                    .call(activation);
                        });
            }
        }
        return process.callInExecutionHostForRuntime(
                () -> {
                    ProtosLanguageContext languageContext = ProtosLanguageContext.current();
                    return languageContext
                            .compileAdmittedSource(
                                    languageContext.materializeModuleSource(source))
                            .call(activation);
                });
    }
}
