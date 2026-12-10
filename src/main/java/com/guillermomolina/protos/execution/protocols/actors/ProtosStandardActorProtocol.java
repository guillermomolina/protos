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
import com.guillermomolina.protos.runtime.ProtosActorRefValue;
import com.guillermomolina.protos.runtime.ProtosActorRequest;
import com.guillermomolina.protos.runtime.ProtosActorScheduler;
import com.guillermomolina.protos.runtime.ProtosSendOperationControl;
import com.guillermomolina.protos.runtime.ProtosSendOperationValue;
import com.guillermomolina.protos.runtime.ProtosActorValueTransfer;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosGroupRefValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosModuleReferenceSupport;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/** Installs the Core v0.1 public Actor entry object over the existing Actor runtime layers. */
public final class ProtosStandardActorProtocol {
    private final ProtosModuleRuntime moduleRuntime;
    private final ProtosActorBootstrap actorBootstrap;
    private final ProtosActorScheduler actorScheduler;
    private final ProtosObjectValue sendOperationPrototype;
    private final ProtosObjectValue actorRefPrototype;
    private ProtosObjectValue groupRefPrototype;

    public ProtosStandardActorProtocol(
            ProtosModuleRuntime moduleRuntime,
            ProtosObjectValue actorRefPrototype,
            ProtosObjectValue sendOperationPrototype) {
        this(
                moduleRuntime,
                new ProtosActorScheduler(),
                actorRefPrototype,
                sendOperationPrototype);
    }

    /**
     * Runtime/test constructor. The executor is internal carrier machinery and is never exposed to
     * Protos. The injected form intentionally uses one scheduler worker for deterministic tests.
     */
    public ProtosStandardActorProtocol(
            ProtosModuleRuntime moduleRuntime,
            Executor bootstrapExecutor,
            ProtosObjectValue actorRefPrototype,
            ProtosObjectValue sendOperationPrototype) {
        this(
                moduleRuntime,
                new ProtosActorScheduler(bootstrapExecutor, 1),
                actorRefPrototype,
                sendOperationPrototype);
    }

    private ProtosStandardActorProtocol(
            ProtosModuleRuntime moduleRuntime,
            ProtosActorScheduler actorScheduler,
            ProtosObjectValue actorRefPrototype,
            ProtosObjectValue sendOperationPrototype) {
        this.moduleRuntime = Objects.requireNonNull(moduleRuntime, "moduleRuntime");
        this.actorBootstrap = new ProtosActorBootstrap(moduleRuntime);
        this.actorScheduler = Objects.requireNonNull(actorScheduler, "actorScheduler");
        validateSourcePrototype(actorRefPrototype, "ActorRef");
        validateSourcePrototype(sendOperationPrototype, "SendOperation");
        this.actorRefPrototype = installActorRefPrototype(actorRefPrototype);
        this.sendOperationPrototype = installSendOperationPrototype(sendOperationPrototype);
    }

    private ProtosObjectValue installActorRefPrototype(ProtosObjectValue prototype) {
        prototype.createLocalSlot("send", newSendClosure());
        prototype.createLocalSlot("request", newRequestClosure());
        prototype.createLocalSlot(
                "stop",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_STOP,
                        (activation, supplied) -> stop(activation, supplied)));
        prototype.createLocalSlot(
                "termination",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_TERMINATION,
                        (activation, supplied) -> termination(activation, supplied)));
        return prototype.freeze();
    }

    /** Installs the standard communication-only surface on one source-created GroupRef prototype. */
    public ProtosObjectValue installGroupRefPrototype(ProtosObjectValue prototype) {
        validateSourcePrototype(prototype, "GroupRef");
        prototype.createLocalSlot("send", newSendClosure());
        prototype.createLocalSlot("request", newRequestClosure());
        groupRefPrototype = prototype.freeze();
        return groupRefPrototype;
    }

    /*
     * These helpers are deliberately the same two audited native construction sites used by
     * ActorRef. Each call still creates a distinct Closure value, so installing GroupRef does not
     * manufacture observable Closure identity sharing between the two standard prototypes.
     */
    private ProtosClosureValue newSendClosure() {
        return ProtosClosureValue.nativeClosure(
                ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_NEW_SEND_CLOSURE,
                (activation, supplied) -> send(activation, supplied));
    }

    private ProtosClosureValue newRequestClosure() {
        return ProtosClosureValue.nativeClosure(
                ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_NEW_REQUEST_CLOSURE,
                (activation, supplied) -> request(activation, supplied));
    }

    private static ProtosObjectValue installSendOperationPrototype(
            ProtosObjectValue prototype) {
        prototype.createLocalSlot(
                "cancel",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_CANCEL,
                        (activation, supplied) -> cancelSendOperation(activation, supplied)));
        prototype.createLocalSlot(
                "retry",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_RETRY,
                        (activation, supplied) -> retrySendOperation(activation, supplied)));
        return prototype.freeze();
    }

    private static void validateSourcePrototype(
            ProtosObjectValue prototype, String standardName) {
        Objects.requireNonNull(prototype, standardName + " prototype");
        if (prototype.parent().orElse(null) != ProtosObjectValue.rootObject()) {
            throw new IllegalArgumentException(
                    "Core " + standardName + " prototype must delegate directly to Object");
        }
        if (!prototype.isOpen() || !prototype.localSlotsSnapshot().isEmpty()) {
            throw new IllegalArgumentException(
                    "source-created Core " + standardName
                            + " prototype must begin open and without local slots");
        }
    }

    /** Installs host-backed Actor entry operations on the exact source-created Core object. */
    public ProtosObjectValue installActorObject(ProtosObjectValue actorObject) {
        Objects.requireNonNull(actorObject, "actorObject");
        if (actorObject.parent().orElse(null) != ProtosObjectValue.rootObject()) {
            throw new IllegalArgumentException(
                    "Core Actor object must delegate directly to Object");
        }
        if (!actorObject.isOpen() || !actorObject.localSlotsSnapshot().isEmpty()) {
            throw new IllegalArgumentException(
                    "source-created Core Actor object must begin open and without local slots");
        }

        actorObject.createLocalSlot(
                "spawn",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_SPAWN,
                        (activation, supplied) -> spawn(activation, supplied)));
        actorObject.createLocalSlot(
                "current",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_CURRENT,
                        (activation, supplied) -> current(activation, supplied)));
        actorObject.createLocalSlot(
                "group",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_ACTOR_PROTOCOL_GROUP,
                        (activation, supplied) -> group(activation, supplied)));
        return actorObject.freeze();
    }

    private Object spawn(ProtosActivation activation, List<?> supplied) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(supplied, "supplied");
        if (supplied.size() < 2) {
            throw error(activation);
        }

        Object moduleSpecifier = supplied.get(0);
        Object bindingValue = supplied.get(1);
        if (!(bindingValue instanceof ProtosStringValue)
                || (!(moduleSpecifier instanceof ProtosStringValue)
                        && !ProtosModuleReferenceSupport.isReference(moduleSpecifier))) {
            throw error(activation);
        }

        ProtosPrelude prelude =
                activation.prelude()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Actor.spawn requires an owning Core prelude"));
        ProtosModuleKey moduleKey;
        if (moduleSpecifier instanceof ProtosStringValue) {
            moduleKey = moduleRuntime.resolveModuleKey(moduleSpecifier, activation);
        } else {
            try {
                moduleKey = ProtosModuleReferenceSupport.requireSpawnKey(moduleSpecifier, activation);
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                throw error(activation);
            }
        }
        String bindingName = ((ProtosStringValue) bindingValue).value();
        List<Object> transferredArguments =
                ProtosActorValueTransfer.snapshotSpawnArguments(
                        supplied.subList(2, supplied.size()), activation);

        // Semantic creation cutover: nothing above this point creates an Actor or ActorRef.
        ProtosActor creator =
                activation.executionDomain()
                        .currentActorForRuntime()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Actor.spawn requires execution inside an Actor incarnation"));
        ProtosActor actor = creator.createHostedActorForRuntime(actorRefPrototype);
        ProtosActorRefValue reference = actor.reference();
        ProtosActorScheduler scheduler = schedulerFor(actor);
        /*
         * I158 / D251-A1: the control turn starts the single suspendible initialization. A
         * suspension of the destination releases its carrier and never delays this creator, which
         * has already passed the creation cutover. An unhandled initialization Error already
         * terminalized this same incarnation (I011-3); Core exposes no implicit remote Error
         * channel for it. A host failure terminates the incarnation inside the sequence.
         */
        Runnable bootstrap =
                actorBootstrap.controlTurn(
                        actor,
                        scheduler,
                        prelude,
                        moduleKey,
                        bindingName,
                        transferredArguments,
                        null);
        try {
            scheduler.attach(actor);
            scheduler.submitControl(actor, bootstrap);
        } catch (RuntimeException admissionFailure) {
            // Scheduler/carrier failure is after the semantic creation cutover and therefore cannot
            // retroactively fail spawn. Preserve the fixed incarnation and make it terminal.
            scheduler.detach(actor);
            terminateAfterCutover(actor);
        }
        return reference;
    }

    private ProtosActorScheduler schedulerFor(ProtosActor actor) {
        ProtosProcessRuntime process = actor.processForRuntime().orElse(null);
        if (process == null) {
            return actorScheduler;
        }
        return process.executionHostForRuntime()
                .flatMap(host -> host.actorSchedulerForRuntime())
                .orElse(actorScheduler);
    }

    private Object group(ProtosActivation activation, List<?> supplied) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(supplied, "supplied");
        if (supplied.isEmpty()) {
            throw error(activation);
        }

        // D039: validate the complete evaluated vector before creating either identity.
        List<ProtosActorRefValue> initialMembers = new ArrayList<>(supplied.size());
        for (Object suppliedMember : supplied) {
            if (!(suppliedMember instanceof ProtosActorRefValue reference)) {
                throw error(activation);
            }
            initialMembers.add(reference);
        }

        ProtosObjectValue installedGroupRefPrototype = groupRefPrototype;
        if (installedGroupRefPrototype == null) {
            throw new IllegalStateException("Actor.group requires the installed Core GroupRef prototype");
        }

        ProtosActor creator =
                activation.executionDomain()
                        .currentActorForRuntime()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Actor.group requires execution inside an Actor incarnation"));
        ProtosProcessRuntime owningProcess =
                creator.processForRuntime()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Actor.group requires the caller Actor's Process"));
        return owningProcess.createActorGroupForRuntime(
                installedGroupRefPrototype, initialMembers);
    }

    private Object send(ProtosActivation activation, List<?> supplied) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(supplied, "supplied");
        Object destination = activation.receiver();
        if ((!(destination instanceof ProtosActorRefValue)
                        && !(destination instanceof ProtosGroupRefValue))
                || supplied.isEmpty()) {
            throw error(activation);
        }
        Object selectorValue = supplied.get(0);
        if (!(selectorValue instanceof ProtosStringValue selector)) {
            throw error(activation);
        }

        // Snapshot formation is synchronous and atomic before either routing/admission path exists.
        List<Object> snapshot =
                ProtosActorValueTransfer.snapshotArguments(
                        supplied.subList(1, supplied.size()), activation);
        ProtosActorRefValue sender =
                activation.executionDomain()
                        .currentActorReference()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "send requires execution inside an Actor incarnation"));
        if (destination instanceof ProtosActorRefValue actorDestination) {
            return ProtosSendOperationValue.begin(
                    sendOperationPrototype,
                    actorDestination,
                    sender,
                    selector.value(),
                    snapshot);
        }
        return ((ProtosGroupRefValue) destination)
                .beginSendForRuntime(
                        sendOperationPrototype, sender, selector.value(), snapshot);
    }

    private Object request(ProtosActivation activation, List<?> supplied) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(supplied, "supplied");
        Object destination = activation.receiver();
        if ((!(destination instanceof ProtosActorRefValue)
                        && !(destination instanceof ProtosGroupRefValue))
                || supplied.isEmpty()) {
            throw error(activation);
        }
        Object selectorValue = supplied.get(0);
        if (!(selectorValue instanceof ProtosStringValue selector)) {
            throw error(activation);
        }

        // Request shares send's synchronous whole-graph snapshot before routing/admission.
        List<Object> snapshot =
                ProtosActorValueTransfer.snapshotArguments(
                        supplied.subList(1, supplied.size()), activation);
        ProtosActorRefValue sender =
                activation.executionDomain()
                        .currentActorReference()
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "request requires execution inside an Actor incarnation"));
        if (destination instanceof ProtosActorRefValue actorDestination) {
            return ProtosActorRequest.begin(
                    actorDestination, sender, selector.value(), snapshot, activation);
        }
        return ((ProtosGroupRefValue) destination)
                .beginRequestForRuntime(sender, selector.value(), snapshot, activation);
    }

    private static Object stop(ProtosActivation activation, List<?> supplied) {
        if (!(activation.receiver() instanceof ProtosActorRefValue reference)
                || !supplied.isEmpty()) {
            throw error(activation);
        }
        reference.requestStopForRuntime();
        return com.guillermomolina.protos.runtime.ProtosNullValue.INSTANCE;
    }

    private static Object termination(ProtosActivation activation, List<?> supplied) {
        if (!(activation.receiver() instanceof ProtosActorRefValue reference)
                || !supplied.isEmpty()) {
            throw error(activation);
        }
        ProtosObjectValue futurePrototype =
                activation.prelude().orElseThrow(
                        () -> new IllegalStateException(
                                "ActorRef.termination requires an owning Core prelude"))
                        .futurePrototype();
        return reference.observeTerminationForRuntime(
                futurePrototype, activation.executionDomain());
    }

    private static Object cancelSendOperation(
            ProtosActivation activation, List<?> supplied) {
        if (!(activation.receiver() instanceof ProtosSendOperationControl operation)
                || !supplied.isEmpty()) {
            throw error(activation);
        }
        return operation.cancelBeforeAcceptance()
                ? Boolean.TRUE
                : Boolean.FALSE;
    }

    private static Object retrySendOperation(
            ProtosActivation activation, List<?> supplied) {
        if (!(activation.receiver() instanceof ProtosSendOperationControl operation)
                || !supplied.isEmpty()) {
            throw error(activation);
        }
        ProtosObjectValue retry = operation.retryAfterFailure();
        if (retry == null) {
            throw error(activation);
        }
        return retry;
    }

    private static Object current(ProtosActivation activation, List<?> supplied) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(supplied, "supplied");
        if (!supplied.isEmpty()) {
            throw error(activation);
        }
        return activation.executionDomain()
                .currentActorReference()
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Actor.current requires execution inside an Actor incarnation"));
    }

    private static void terminateAfterCutover(ProtosActor actor) {
        actor.requestTerminationForRuntime();
    }

    private static ProtosSignalException error(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
