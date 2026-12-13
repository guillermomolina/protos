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
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.List;

/**
 * Private asynchronous bridge of {@code std:http/server} (D215, LIB025).
 *
 * <p>Every HTTP rule (request parsing, body framing, error classification, response validation
 * and serialization, emission policy, session state, limits) lives in the Protos sources {@code
 * lib/http/server/module.protos} and {@code lib/http/internal/*.protos}. This frozen facility supplies
 * only the integration that the public Future protocol cannot express without creating Tasks:
 *
 * <ul>
 *   <li>{@code failed(error)} and {@code resolved(value)} answer fresh, already terminal, non-Task
 *       Futures of the caller's Actor. They give invalid admission its failed Future without a
 *       Task (HTTP.md §2.4) and give the private framed source behind {@code request.body} its
 *       per-read results; the public body itself is a borrowing standard {@code BufferedReader}
 *       over that source, whose operation-owned C-prime execution runs the Protos framer without
 *       a Task per read (§6, §8).
 *   <li>{@code provides(value, selector)}, {@code closable(value)},
 *       {@code ordinaryObject(value)} and {@code isBytes(value)} are read-only
 *       representation probes used by admission and response validation;
 *       they never invoke guest code.
 *   <li>{@code startService(body)} creates the one service Task (§2.3) as a structured child of
 *       the invoker's Task, or of the Actor root scope, and answers its Future. The Task enters
 *       {@code body} even when cancelled before its first ordinary instruction.
 *   <li>{@code enterService()}, called by {@code body} as its first instruction inside its own
 *       {@code ensure} scope, turns such a pre-start cancellation into the ordinary cancellation
 *       unwind of that scope, so session retirement and the owning close complete before the
 *       service Future becomes terminal (§9.2, §9.5). The session calls it a second time
 *       immediately before the owning close, inside a nested {@code ensure} whose cleanup is that
 *       close: an already-requested cancellation of the current service Task (for example the
 *       Actor-termination cancellation of a handler's {@code Actor.current().stop()}) is then
 *       observed and delivered through the existing Task cancellation unwind, so the close runs as
 *       the D121 cancellation cleanup of that {@code ensure} (ACTORS.md §24A). It never cancels a
 *       different Task or an upstream Future, and grants no lifecycle-close authority beyond the
 *       generated {@code ensure} cancellation-cleanup extent.
 * </ul>
 *
 * <p>Like {@code ProtosRuntimeMetadataFacility}, the facility is a deferred standard initial
 * member of exactly its modules: it is created only when an Actor-local instance of a module
 * initializes, is captured lexically by the module source, and its bootstrap slot is removed, so
 * it is never module surface or a Prelude binding. It retains no Actor, Task or session state.
 *
 * <p>I126 (D216, HTTP.md §15): the same facility, with no additional operation, is also a deferred
 * member of {@code std:http/host}, whose construction validates options and limits with {@code
 * ordinaryObject} and whose lifecycle runs its completion Task with {@code startService} and
 * {@code enterService}, so that its cleanup also runs when cancelled before starting, and of
 * {@code std:http/internal/host_worker}, whose Worker bootstrap uses
 * {@code provides(handler, "call")} to validate the resolved handler binding.
 *
 * <p>I127 (D218-B, HTTP.md §16): the same facility, with no additional operation, is also a
 * deferred member of {@code std:http/client}. Its single-exchange session uses {@code failed},
 * {@code resolved}, the probes, {@code startService} and {@code enterService} exactly as the
 * server session does; every client rule lives in {@code lib/http/client/module.protos} and {@code
 * lib/http/internal/Client*.protos}.
 *
 * <p>LIB026 (D222-C, HTTP.md §17-§18): the same facility, with no additional operation, is also
 * a deferred member of {@code std:http/router}, which uses only {@code ordinaryObject} and {@code
 * provides}, and of {@code std:http/url_client}, which uses {@code failed}, the probes, {@code
 * startService} and {@code enterService} for its one outer service Task. Every routing and URL
 * rule lives in {@code lib/http/router/module.protos}, {@code lib/http/url_client/module.protos} and their
 * {@code lib/http/internal} helpers; network, resolution and TLS stay with their own facilities.
 *
 * <p>I130-B (D220–S12): the operations are package-visible so that {@link
 * ProtosTlsBackendFacility} publishes the same eight operations to {@code std:tls/client} without
 * a second implementation; the HTTP facility surface is unchanged.
 */
public final class ProtosHttpAsyncFacility {
    public static final ProtosModuleKey MODULE_KEY = ProtosModuleKey.module("std:http/server");
    public static final ProtosModuleKey HOST_MODULE_KEY = ProtosModuleKey.module("std:http/host");
    public static final ProtosModuleKey HOST_WORKER_MODULE_KEY =
            ProtosModuleKey.module("std:http/internal/host_worker");
    public static final ProtosModuleKey CLIENT_MODULE_KEY =
            ProtosModuleKey.module("std:http/client");
    public static final ProtosModuleKey ROUTER_MODULE_KEY =
            ProtosModuleKey.module("std:http/router");
    public static final ProtosModuleKey URL_CLIENT_MODULE_KEY =
            ProtosModuleKey.module("std:http/url_client");
    public static final String BOOTSTRAP_SLOT = "_httpAsyncFacility";

    private ProtosHttpAsyncFacility() {}

    public static ProtosObjectValue createFacility() {
        ProtosObjectValue facility = new ProtosObjectValue(ProtosObjectValue.rootObject());
        operation(facility, "failed", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_FAILED, 1, ProtosHttpAsyncFacility::failed);
        operation(facility, "resolved", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_RESOLVED, 1, ProtosHttpAsyncFacility::resolved);
        operation(facility, "provides", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_PROVIDES, 2, ProtosHttpAsyncFacility::provides);
        operation(facility, "closable", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_CLOSABLE, 1, ProtosHttpAsyncFacility::closable);
        operation(facility, "ordinaryObject", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_ORDINARY_OBJECT, 1, ProtosHttpAsyncFacility::ordinaryObject);
        operation(facility, "isBytes", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_IS_BYTES, 1, ProtosHttpAsyncFacility::isBytes);
        operation(facility, "startService", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_START_SERVICE, 1, ProtosHttpAsyncFacility::startService);
        operation(facility, "enterService", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_ENTER_SERVICE, 0, ProtosHttpAsyncFacility::enterService);
        return facility.freeze();
    }

    /**
     * Reuses terminal Future construction and D121 admission for source-owned synchronous
     * lifecycles. No service Task, native resource, authority or library policy is introduced.
     * The caller must perform its first-close cutover and complete release without suspension;
     * an admitted parent close owns its dependent release sequence.
     */
    static ProtosObjectValue createTerminalFacility() {
        ProtosObjectValue facility = new ProtosObjectValue(ProtosObjectValue.rootObject());
        operation(facility, "failed", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_FAILED, 1, ProtosHttpAsyncFacility::failed);
        operation(facility, "resolved", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_RESOLVED, 1, ProtosHttpAsyncFacility::resolved);
        operation(facility, "closeAllowed", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_CLOSE_ALLOWED, 0, ProtosHttpAsyncFacility::closeAllowed);
        return facility.freeze();
    }

    /**
     * The exact ordinary-object recognition operation, for std:ffi prototype association, and
     * the canonical reflective-selection admission of its ordinary object snapshots. It carries
     * no authority and retains no runtime state.
     */
    static ProtosObjectValue createObjectRecognitionFacility() {
        ProtosObjectValue facility = new ProtosObjectValue(ProtosObjectValue.rootObject());
        operation(facility, "ordinaryObject", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_ORDINARY_OBJECT, 1, ProtosHttpAsyncFacility::ordinaryObject);
        operation(facility, "selectsCanonicalObjectMethod", ProtosBuiltinDeclaration.HTTP_ASYNC_FACILITY_SELECTS_CANONICAL_OBJECT_METHOD, 2,
                ProtosHttpAsyncFacility::selectsCanonicalObjectMethod);
        return facility.freeze();
    }

    /** D121 provenance check for a first, non-suspending source close. */
    private static Object closeAllowed(ProtosActivation activation, List<?> supplied) {
        ProtosActor actor = activation.executionDomain().currentActorForRuntime().orElse(null);
        if (actor == null) return Boolean.TRUE;
        return bool(switch (actor.lifecycleState()) {
            case INITIALIZING, READY -> true;
            case TERMINATING -> activation.terminationCleanupAuthorizedForRuntime();
            case TERMINATED -> false;
        });
    }

    private static void operation(
            ProtosObjectValue facility, String name, ProtosBuiltinDeclaration declaration, int arity, ProtosNativeClosureBody body) {
        facility.createLocalSlot(
                name,
                ProtosClosureValue.nativeClosure(
                        declaration,
                        (activation, supplied) -> {
                            if (activation.receiver() != facility || supplied.size() != arity) {
                                throw invalid(activation);
                            }
                            return body.execute(activation, supplied);
                        }));
    }

    static Object failed(ProtosActivation activation, List<?> supplied) {
        if (!(supplied.get(0) instanceof ProtosObjectValue error)) {
            throw invalid(activation);
        }
        ProtosFutureValue future = freshFuture(activation);
        future.fail(error);
        return future;
    }

    static Object resolved(ProtosActivation activation, List<?> supplied) {
        Object value = supplied.get(0);
        if (value instanceof ProtosFutureValue) {
            // Adoption would make the result depend on another producer.
            throw invalid(activation);
        }
        ProtosFutureValue future = freshFuture(activation);
        future.resolve(value, activation);
        return future;
    }

    @TruffleBoundary
    static Object provides(ProtosActivation activation, List<?> supplied) {
        if (!(supplied.get(1) instanceof ProtosStringValue selector)) {
            throw invalid(activation);
        }
        return bool(hasCallable(supplied.get(0), selector.value(), activation));
    }

    /**
     * A resource {@code close}: the inherited structural {@code Object.close} is not the
     * {@code Closable} capability, as for the standard I/O wrappers.
     */
    @TruffleBoundary
    static Object closable(ProtosActivation activation, List<?> supplied) {
        try {
            return bool(
                    ProtosValueLookup.lookup(
                                    supplied.get(0), "close", activation.prelude().orElseThrow())
                            .filter(result -> result.home() != ProtosObjectValue.rootObject())
                            .filter(result -> result.value() instanceof ProtosClosureValue)
                            .isPresent());
        } catch (UnsupportedOperationException unsupported) {
            return Boolean.FALSE;
        }
    }

    /** An ordinary object: no standard value family, collection, Closure, or resource. */
    static Object ordinaryObject(ProtosActivation activation, List<?> supplied) {
        Object value = supplied.get(0);
        return bool(value != null && value.getClass() == ProtosObjectValue.class);
    }

    /**
     * Whether the ordinary lookup of a reflective selector ({@code createSlot}, {@code slotValue}
     * or {@code parent}) from an exact ordinary object selects the exact Closure stored in the
     * canonical root {@code Object}. The stored selection is compared by identity before any
     * bound extraction; no Closure is executed and nothing is answered but a Boolean. An absent
     * or shadowing selection answers false; the result is never cached, so a later prototype
     * mutation is observed by the next admission.
     */
    private static Object selectsCanonicalObjectMethod(
            ProtosActivation activation, List<?> supplied) {
        Object receiver = supplied.get(0);
        if (ordinaryObject(activation, supplied) != Boolean.TRUE
                || !(supplied.get(1) instanceof ProtosStringValue selector)) {
            throw invalid(activation);
        }
        String name = selector.value();
        if (!name.equals("createSlot") && !name.equals("slotValue") && !name.equals("parent")) {
            throw invalid(activation);
        }
        ProtosObjectValue root = ProtosObjectValue.rootObject();
        Object canonical = root.readLocalSlot(name).orElse(null);
        ProtosPrelude prelude = activation.prelude().orElseThrow(() -> invalid(activation));
        return bool(
                canonical != null
                        && ProtosValueLookup.lookupOrdinaryChain(receiver, name, prelude)
                                .filter(result -> result.home() == root)
                                .filter(result -> result.value() == canonical)
                                .isPresent());
    }

    static Object isBytes(ProtosActivation activation, List<?> supplied) {
        return bool(supplied.get(0) instanceof ProtosBytesValue);
    }

    static Object startService(ProtosActivation activation, List<?> supplied) {
        if (!(supplied.get(0) instanceof ProtosClosureValue body)) {
            throw invalid(activation);
        }
        ProtosActorExecutionDomain domain = activation.executionDomain();
        ProtosFutureValue result = freshFuture(activation);
        ProtosTask parent = activation.task().orElse(null);
        ProtosTask task =
                domain.createTask(
                        parent,
                        result,
                        current ->
                                ProtosClosureInvoker.executeInTaskForRuntime(
                                        body, List.of(), activation, current));
        // The invoker still owns the Actor: the fresh Task cannot have been dispatched yet.
        task.enterBodyBeforePreStartCancellationForRuntime();
        result.attachProducerTask(task, activation);
        return result;
    }

    /**
     * Observes an already-requested cancellation of the current service Task at one of its two
     * cancellation-observation boundaries: the first instruction of the service body, or the
     * entry of the nested {@code ensure} guarding the owning close. The cancellation is delivered
     * through the existing Task cancellation unwind; no other Task or upstream Future is
     * cancelled, and no close authority is granted beyond the {@code ensure} cleanup extent that
     * unwind crosses. Answers {@code null} when no cancellation is pending, including while the
     * Task is already unwinding.
     */
    static Object enterService(ProtosActivation activation, List<?> supplied) {
        ProtosTask task = activation.task().orElseThrow(() -> invalid(activation));
        if (task.cancellationRequested()) {
            if (!task.beginContinuationCancellationUnwindForRuntime()) {
                throw new IllegalStateException(
                        "requested service cancellation was not observable");
            }
            throw new ProtosTaskCancellationException();
        }
        return ProtosNullValue.INSTANCE;
    }

    static ProtosFutureValue freshFuture(ProtosActivation activation) {
        ProtosPrelude prelude = activation.prelude().orElseThrow(() -> invalid(activation));
        return new ProtosFutureValue(prelude.futurePrototype(), activation.executionDomain());
    }

    private static boolean hasCallable(
            Object receiver, String selector, ProtosActivation activation) {
        try {
            return ProtosValueLookup.lookup(
                            receiver, selector, activation.prelude().orElseThrow())
                    .filter(result -> result.value() instanceof ProtosClosureValue)
                    .isPresent();
        } catch (UnsupportedOperationException unsupported) {
            return false;
        }
    }

    private static Boolean bool(boolean value) {
        return value ? Boolean.TRUE : Boolean.FALSE;
    }

    private static ProtosSignalException invalid(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
