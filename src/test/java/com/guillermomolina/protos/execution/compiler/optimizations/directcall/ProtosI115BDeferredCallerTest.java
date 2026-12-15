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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.Debugger;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosDynamicControlState;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.Source;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;

/**
 * B5[3] is exactly null, a transported Prelude, or the exact caller Activation.
 * Cold recovery can observe caller frames only while guest calls are active;
 * no invocation retains another invocation's argument array. Caller needs are
 * registered per root and their Assumptions converge after first observation.
 * Guest regressions retain captures, control, suspension and Context projection.
 */
final class ProtosI115BDeferredCallerTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final int PAST_CACHE_LIMITS = 12;

    @Test
    void selectedCallerPayloadNeverErasesTheInvocationHome() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation callerActivation = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            for (String body : List.of("() => { unused: () => ^42\n42 }", "() => 42")) {
                ProtosClosureValue selected = closure(body, module);
                RootCallTarget target = directTarget(selected);
                ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
                var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                        ProtosFrameArguments.publishedInvocation(
                                callerActivation, directTarget(callerClosure)),
                        com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
                for (int need : new int[] {0, ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE,
                        ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION}) {
                    if (need != 0) {
                        root.requestCallerNeed(need);
                    }
                    Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[0]);
                    assertInteger(42,
                            ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen.getUncached()
                                    .execute(frame, null,
                                            com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                                            root, selected, arguments, null));
                    assertSame(need == 0 ? null
                                    : need == ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE
                                            ? module.prelude().orElseThrow() : callerActivation,
                            arguments[3]);
                    ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, arguments[4]);
                    assertEquals(body.contains("^"), home.isMaterialized());
                    assertFalse(home.isActive());
                }
            }
            ProtosClosureValue nativeEntry = ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        assertTrue(activation.returnHome().orElseThrow().isActive());
                        return Long.valueOf(42);
                    });
            Object[] nativeArguments = ProtosFrameArguments.functionCallArguments(new Object[0]);
            assertInteger(42, ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                    .execute(null, false, nativeEntry, nativeArguments, module, null));
            assertSame(module, nativeArguments[3]);
            assertFalse(assertInstanceOf(ProtosReturnHome.class, nativeArguments[4]).isActive());
            ProtosActivation published = ProtosActivation.forClosureInvocation(
                    nativeEntry, List.of(), module.prelude().orElseThrow());
            ProtosReturnHome publishedHome = published.returnHome().orElseThrow();
            assertTrue(publishedHome.isMaterialized());
            assertTrue(publishedHome.isActive());
            assertInteger(42, ProtosFunctionCallDispatchers.callPublishedUncached(nativeEntry, published));
            assertSame(publishedHome, published.returnHome().orElseThrow());
            assertFalse(publishedHome.isActive());
        });
    }

    @Test
    void nestedTaskCallsRetainReturnHomeOwnershipWithDemandDrivenCallerMaterialization() throws Exception {
        for (boolean method : new boolean[] {false, true}) {
            withCore(module -> {
                var home = new java.util.concurrent.atomic.AtomicReference<ProtosReturnHome>();
                var expectedTask = new java.util.concurrent.atomic.AtomicReference<ProtosTask>();
                Object token = new ProtosObjectValue(ProtosObjectValue.rootObject());
                module.context().createLocalSlot("token", token);
                module.context().createLocalSlot("observeHome", ProtosClosureValue.externalClosure(
                        (activation, supplied) -> {
                            ProtosReturnHome observed = ((ProtosClosureValue) supplied.get(0))
                                    .returnHome().orElseThrow();
                            assertTrue(observed.isActive());
                            assertSame(expectedTask.get(), observed.ownerTaskForRuntime());
                            home.set(observed);
                            return ProtosNullValue.INSTANCE;
                        }));
                evaluate("""
                        third: () => {
                            escape: () => { ^token }
                            observeHome(escape)
                            escape()
                            null
                        }
                        second: () => { third() }
                        holder: { step: () => { third() } }
                        """, "i115-task-chain.protos", module);
                evaluate(method ? "first: () => { holder.step() }"
                                : "first: () => { second() }",
                        "i115-task-first.protos", module);
                ProtosClosureValue first = closure("first", module);
                ProtosBytecodeRootNode firstRoot = functionRoot("first", module);
                ProtosBytecodeRootNode middleRoot = method
                        ? closure("holder.step", module).executionPlan().orElseThrow()
                                .bytecodeActivationRootForTesting()
                        : functionRoot("second", module);
                assertFalse(middleRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
                assertFalse(firstRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                        "first initially has no caller-publication demand");
                ProtosTask task = module.executionDomain().createTask(null, current -> {
                    expectedTask.set(current);
                    ProtosCallRequest request = ProtosCallRequest.taskEntry(first, current, new Object[0], module);
                    assertFalse(firstRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                            "constructing the Task entry does not register caller-publication demand");
                    ProtosBytecodeTaskExecution.executeRequest(current, request);
                });
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertSame(token, task.result().orElseThrow());
                assertFalse(home.get().isActive());
                assertSame(null, home.get().ownerTaskForRuntime());
                // Guest execution may legitimately request its own exact activation
                // for lexical lookup or closure capture. That demand is independent
                // of constructing and transporting the Task entry.
            });
        }
    }

    @Test
    void explicitFunctionTaskWinsAndMethodHomeIsNeverOverwritten() throws Exception {
        withCore(module -> {
            ProtosTask explicit = module.executionDomain().createTask(null, current -> {});
            ProtosTask inherited = module.executionDomain().createTask(null, current -> {});
            Object[] function = ProtosFrameArguments.taskFunctionCallArguments(explicit, new Object[0]);
            assertSame(explicit, ProtosFrameArguments.inheritInvocationTask(function, inherited));
            assertSame(explicit, function[2]);
            ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
            ProtosObjectValue methodHome = new ProtosObjectValue(ProtosObjectValue.rootObject());
            Object[] method = ProtosFrameArguments.methodCallArguments(receiver, methodHome, new Object[0]);
            assertSame(inherited, ProtosFrameArguments.inheritInvocationTask(method, inherited));
            assertSame(methodHome, method[2]);
            assertSame(receiver, method[1]);
        });
    }

    private static final Object SUPPLIED = ProtosNullValue.INSTANCE;

    // ---- Legal B5 payloads and publication ----------------------------------------

    @Test
    void b6LayoutAcceptsExactlyTheFourCallerPayloadForms() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            Object[] callerHeader =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    callerHeader, directTarget(callee).getRootNode());

            ProtosActivation.Reference reference =
                    ProtosFrameArguments.getCurrentFrameInfo(callerHeader);

            assertNotNull(reference);
            assertNull(reference.getActivation());

            Object[] payloads = {
                    module, module.prelude().orElseThrow(), null, reference
            };
            for (Object payload : payloads) {
                Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        callee, payload, SUPPLIED);
                assertEquals(7, header.length);
                assertSame(callee, header[0]);
                assertSame(ProtosFrameArguments.compactDirectClosureCallOne(
                        callee, module, null, SUPPLIED)[1], header[1]);
                assertSame(null, header[2]);
                assertSame(payload, header[3]);
                assertSame(ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(), header[4]);
                assertNull(ProtosFrameArguments.getCurrentFrameInfo(header));
                assertSame(SUPPLIED,
                        header[ProtosFrameArguments.SUPPLIED_ARGUMENT_OFFSET]);
                assertTrue(ProtosFrameArguments.acceptsPrimitiveResult(header));
                assertUnpublished(header);
            }
            assertSame(module, ProtosFrameArguments.resolveExactCaller(module));
            Object[] valid = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    callee, (Object) module, SUPPLIED);
            for (Object invalid : new Object[] {"invalid", new Object(), new Object[0], valid}) {
                assertThrows(IllegalArgumentException.class,
                        () -> ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                callee, invalid, SUPPLIED));
            }
            for (Object unavailable : new Object[] {null, module.prelude().orElseThrow(), new Object[0]}) {
                assertThrows(IllegalStateException.class,
                        () -> ProtosFrameArguments.resolveExactCaller(unavailable));
            }
            assertUnpublished(valid);
        });
    }

    @Test
    void b6InvocationIdentitySurvivesCopiedArguments() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee =
                    closure("(value) => { value }", module);

            RootCallTarget target = directTarget(callee);

            Object[] first =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            Object[] second =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            assertNull(ProtosFrameArguments.getCurrentFrameInfo(first));
            assertNull(ProtosFrameArguments.getCurrentFrameInfo(second));

            assertSame(SUPPLIED, target.call(first));
            assertSame(SUPPLIED, target.call(second));

            ProtosActivation.Reference firstReference =
                    ProtosFrameArguments.getCurrentFrameInfo(first);

            ProtosActivation.Reference secondReference =
                    ProtosFrameArguments.getCurrentFrameInfo(second);

            assertNotNull(firstReference);
            assertNotNull(secondReference);
            assertNotSame(firstReference, secondReference);

            assertSame(firstReference,
                    ProtosFrameArguments.getCurrentFrameInfo(first.clone()));

            assertSame(secondReference,
                    ProtosFrameArguments.getCurrentFrameInfo(second.clone()));

            assertSame(target.getRootNode(), firstReference.getRootNode());
            assertSame(target.getRootNode(), secondReference.getRootNode());

            assertNull(firstReference.getActivation());
            assertNull(secondReference.getActivation());
            assertUnpublished(first);
            assertUnpublished(second);
        });
    }

    @Test
    void b6PublishedInvocationReferenceSurvivesArgumentCopies()
            throws Exception {
        withCore(module -> {
            ProtosClosureValue callee =
                    closure("(value) => { context.hasSlot(\"value\"); value }", module);

            RootCallTarget target = directTarget(callee);

            Object[] arguments =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            assertSame(SUPPLIED, target.call(arguments));

            ProtosActivation activation =
                    assertInstanceOf(ProtosActivation.class, arguments[0]);

            ProtosActivation.Reference reference =
                    ProtosFrameArguments.getCurrentFrameInfo(arguments);

            assertNotNull(reference);
            assertSame(activation, reference.getActivation());

            Object[] copied = arguments.clone();

            assertNotSame(arguments, copied);

            assertSame(reference,
                    ProtosFrameArguments.getCurrentFrameInfo(copied));

            assertSame(activation,
                    ProtosFrameArguments.activation(copied));

            assertSame(activation,
                    ProtosFrameArguments.activation(arguments));

            assertSameProvenance(module, activation);
        });
    }

    @Test
    void b6ReferenceOnlyTransportDoesNotPublishCaller() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee =
                    closure("(value) => { value }", module);

            RootCallTarget target = directTarget(callee);

            Object[] caller =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    caller, target.getRootNode());

            ProtosActivation.Reference callerReference =
                    ProtosFrameArguments.getCurrentFrameInfo(caller);

            assertSame(callerReference,
                    ProtosFrameArguments.referenceCallerPayload(caller));

            assertNull(callerReference.getActivation());

            Object[] child =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) callerReference, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    child, target.getRootNode());

            ProtosActivation.Reference childReference =
                    ProtosFrameArguments.getCurrentFrameInfo(child);

            assertNotSame(callerReference, childReference);
            assertSame(callerReference, childReference.getCallerInfo());

            assertNull(callerReference.getActivation());
            assertNull(childReference.getActivation());
            assertUnpublished(caller);
            assertUnpublished(child);
        });
    }

    @Test
    void b6ProvenanceTransportPublishesOnlyRequestedActivation()
            throws Exception {
        withCore(module -> {
            ProtosClosureValue callee =
                    closure("(value) => { value }", module);

            RootCallTarget target = directTarget(callee);

            Object[] caller =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) module, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    caller, target.getRootNode());

            ProtosActivation.Reference callerReference =
                    ProtosFrameArguments.getCurrentFrameInfo(caller);

            assertSame(callerReference,
                    ProtosFrameArguments.provenanceCallerPayload(caller));

            assertSame(callerReference,
                    ProtosFrameArguments.provenanceCallerPayload(caller));

            assertSame(module, callerReference.getProvenanceAuthority());
            assertNull(callerReference.getActivation());
            assertUnpublished(caller);

            Object[] child =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) callerReference, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    child, target.getRootNode());

            ProtosActivation.Reference childReference =
                    ProtosFrameArguments.getCurrentFrameInfo(child);

            ProtosActivation published =
                    ProtosFrameArguments.activation(child);

            assertSame(published, childReference.getActivation());
            assertSame(published, child[0]);
            assertSame(published, ProtosFrameArguments.activation(child));

            assertSame(callerReference, childReference.getCallerInfo());
            assertSame(module.actorModuleState(), published.actorModuleState());
            assertSame(module.executionDomain(), published.executionDomain());

            assertNull(callerReference.getActivation());
            assertUnpublished(caller);
        });
    }

    @Test
    void b6CombinedReferenceAndPreludeRetainsEffectivePrelude()
            throws Exception {
        withCore(module -> {
            ProtosClosureValue template =
                    closure("(value) => { value }", module);

            ProtosClosureValue callee = executablePreludeFree(template);
            RootCallTarget target = directTarget(callee);

            ProtosPrelude expected =
                    otherPreludeModule().prelude().orElseThrow();

            Object[] caller =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) expected, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    caller, target.getRootNode());

            ProtosActivation.Reference reference =
                    ProtosFrameArguments.getCurrentFrameInfo(caller);

            assertSame(reference,
                    ProtosFrameArguments.referenceCallerPayload(caller, true));

            assertSame(expected, reference.getPrelude());
            assertNull(reference.getActivation());

            Object[] child =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, (Object) reference, SUPPLIED);

            ProtosFrameArguments.enterCalleeContext(
                    child, target.getRootNode());

            assertSame(expected,
                    ProtosFrameArguments.preludeOrNull(child));

            assertSame(expected,
                    ProtosFrameArguments.admittedPreludeOrNull(child));

            assertFalse(
                    ProtosFrameArguments.inheritsUntransportedCallerPrelude(child));

            assertNull(reference.getActivation());
            assertUnpublished(caller);
            assertUnpublished(child);
        });
    }

    @Test
    void publishedExactCallerRetainsHeaderAndOneIdentity() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    callee, (Object) module, SUPPLIED);
            Object[] before = header.clone();
            ProtosActivation child = ProtosFrameArguments.activation(header);
            assertNotSame(module, child);
            assertSame(child, header[0]);
            assertSame(child, ProtosFrameArguments.activation(header));
            assertSame(child, ProtosFrameArguments.publishedActivation(header));
            assertSame(module, ProtosFrameArguments.compactCaller(header));
            for (int i = 1; i < header.length; i++) {
                assertSame(before[i], header[i]);
            }
            assertSameProvenance(module, child);
            assertSame(ProtosFrameArguments.compactReturnHome(header), child.returnHome().orElseThrow());
            assertNotNull(ProtosCoreErrors.newError(child));
            assertSame(child, ProtosFrameArguments.activation(header));
        });
    }

    @Test
    void admittedPreludeReadsPublishedActivationWithoutCompactHeader() throws Exception {
        withCore(module -> {
            ProtosPrelude expected = module.prelude().orElseThrow();

            Object[] arguments = {module};

            assertTrue(ProtosFrameArguments.hasPublishedActivation(arguments));
            assertSame(module, ProtosFrameArguments.publishedActivation(arguments));
            assertSame(expected, ProtosFrameArguments.preludeOrNull(arguments));
            assertSame(expected, ProtosFrameArguments.admittedPreludeOrNull(arguments));
            assertSame(module, arguments[0]);
            assertFalse(ProtosFrameArguments.inheritsUntransportedCallerPrelude(arguments));
        });
    }

    @Test
    void preludeOnlyHeaderIsReadWithoutPublishingExactCaller() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = preludeFree(closure("(value) => { value }\n", module));
            ProtosPrelude prelude = module.prelude().orElseThrow();
            Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    callee, (Object) prelude, SUPPLIED);
            assertSame(prelude, header[3]);
            assertSame(prelude, ProtosFrameArguments.preludeOrNull(header));
            assertSame(prelude, ProtosFrameArguments.admittedPreludeOrNull(header));
            assertSame(null, ProtosFrameArguments.compactTask(header));
            assertSame(null, ProtosFrameArguments.admittedCompactTask(header));
            assertFalse(ProtosFrameArguments.hasPublishedActivation(header));
        });
    }

    @Test
    void closureOwnPreludeTakesPrecedenceOverTransportedPrelude() throws Exception {
        withCore(module -> {
            ProtosClosureValue template = closure("(value) => { value }\n", module);
            ProtosPrelude own = module.prelude().orElseThrow();
            ProtosPrelude other = otherPreludeModule().prelude().orElseThrow();
            assertNotSame(own, other);
            Object[] owning = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    ownPrelude(template, own), (Object) other, SUPPLIED);
            Object[] inherited = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    preludeFree(template), (Object) other, SUPPLIED);
            Object[] absent = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    preludeFree(template), (Object) null, SUPPLIED);
            assertSame(own, ProtosFrameArguments.preludeOrNull(owning));
            assertSame(own, ProtosFrameArguments.admittedPreludeOrNull(owning));
            assertSame(other, inherited[3]);
            assertSame(other, ProtosFrameArguments.preludeOrNull(inherited));
            assertSame(other, ProtosFrameArguments.admittedPreludeOrNull(inherited));
            assertSame(null, ProtosFrameArguments.preludeOrNull(absent));
            assertSame(null, ProtosFrameArguments.admittedPreludeOrNull(absent));
            for (Object[] header : List.of(owning, inherited, absent)) {
                assertUnpublished(header);
            }
        });
    }

    @Test
    void admittedTaskReadsPublishedActivationWithoutCompactHeader() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosTask task = domain.createTask(null, current -> {});
            ProtosActivation owner = domainModule(module, domain);
            owner.attachTask(task);

            for (Object[] arguments : List.of(
                    new Object[] {owner},
                    new Object[] {owner, null, null, null, null})) {
                assertTrue(ProtosFrameArguments.hasPublishedActivation(arguments));
                assertSame(owner, ProtosFrameArguments.publishedActivation(arguments));
                assertSame(task, ProtosFrameArguments.compactTask(arguments));
                assertSame(task, ProtosFrameArguments.admittedCompactTask(arguments));
                assertSame(owner, arguments[0]);
            }
        });
    }

    @Test
    void singleArgumentPublishedEntryAdmitsPreludeAndTask() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation owner = domainModule(module, domain);
            ProtosPrelude prelude = owner.prelude().orElseThrow();
            Object[] arguments = {owner};

            assertTrue(ProtosFrameArguments.hasPublishedActivation(arguments));
            assertSame(prelude, ProtosFrameArguments.admittedPreludeOrNull(arguments));
            assertNull(ProtosFrameArguments.admittedCompactTask(arguments));

            ProtosTask task = domain.createTask(null, current -> {});
            owner.attachTask(task);

            assertSame(prelude, ProtosFrameArguments.admittedPreludeOrNull(arguments));
            assertSame(task, ProtosFrameArguments.admittedCompactTask(arguments));
            assertSame(owner, arguments[0]);
            assertEquals(1, arguments.length);
        });
    }

    @Test
    void explicitAndInheritedTaskStayExact() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosTask inherited = domain.createTask(null, current -> {});
            ProtosTask explicit = domain.createTask(null, current -> {});
            ProtosActivation owner = domainModule(module, domain);
            owner.attachTask(inherited);
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            for (ProtosTask supplied : new ProtosTask[] {null, explicit}) {
                Object[] header = ProtosFrameArguments.compactDirectClosureCallOne(
                        callee, owner, supplied, SUPPLIED);
                ProtosTask expected = supplied == null ? inherited : explicit;
                assertSame(owner, header[3]);
                assertSame(expected, ProtosFrameArguments.compactTask(header));
                assertSame(expected, ProtosFrameArguments.admittedCompactTask(header));
                assertUnpublished(header);
                assertSame(expected, ProtosFrameArguments.activation(header).task().orElseThrow());
                assertSame(owner, header[3]);
            }
        });
    }

    @Test
    void selectedErrorCrossingDoesNotPublishCompactActivation() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee =
                    closure("(value) => { value + 1 }", module);
            ProtosBytecodeRootNode root = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    directTarget(callee).getRootNode());

            ProtosObjectValue prototype = ProtosCoreErrors.prototype(
                    module, ProtosCoreErrors.StandardError.ERROR);
            ProtosObjectValue error = ProtosCoreErrors.newError(module);
            ProtosDynamicControlState state = module.dynamicControlState();

            var outer = state.enterHandlerFrame(
                    new Object(), prototype);
            var inner = state.enterHandlerFrame(
                    new Object(), prototype);

            try {
                ProtosSignalException transfer =
                        ProtosCoreErrors.signal(module, error);

                assertSame(inner,
                        transfer.selectedHandlerFrame().orElseThrow());
                assertFalse(inner.active());
                assertTrue(outer.active());

                for (Object caller : new Object[] {
                        module, module.prelude().orElseThrow(), null
                }) {
                    Object[] header =
                            ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                    callee, caller, SUPPLIED);
                    Object[] before = header.clone();

                    var frame = com.oracle.truffle.api.Truffle.getRuntime()
                            .createVirtualFrame(
                                    header, root.getFrameDescriptor());

                    for (int crossing = 0; crossing < 2; crossing++) {
                        assertSame(transfer,
                                root.interceptTruffleException(
                                        transfer, frame,
                                        root.getBytecodeNode(), -1));

                        assertSame(error, transfer.error());
                        assertSame(inner,
                                transfer.selectedHandlerFrame().orElseThrow());

                        assertSame(callee, header[0]);
                        assertUnpublished(header);

                        for (int index = 0; index < header.length; index++) {
                            assertSame(before[index], header[index]);
                        }

                        assertFalse(inner.active());
                        assertTrue(outer.active());
                    }
                }

                // Withdrawal by the foreign callback boundary permits
                // ordinary selection again on subsequent propagation.
                transfer.releaseHandlerSelectionForForeignCallbackForRuntime();

                assertTrue(transfer.selectedHandlerFrame().isEmpty());
                assertTrue(inner.active());

                Object[] header =
                        ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                callee, module, SUPPLIED);

                var frame = com.oracle.truffle.api.Truffle.getRuntime()
                        .createVirtualFrame(
                                header, root.getFrameDescriptor());

                assertSame(transfer,
                        root.interceptTruffleException(
                                transfer, frame,
                                root.getBytecodeNode(), -1));

                assertSame(error, transfer.error());
                assertSame(inner,
                        transfer.selectedHandlerFrame().orElseThrow());
                assertFalse(inner.active());
                assertTrue(outer.active());
            } finally {
                state.leaveFrame(inner);
                state.leaveFrame(outer);
            }
        });
    }

    @Test
    void unselectedErrorCrossingDoesNotCreateDynamicControlState()
            throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain =
                    new ProtosActorExecutionDomain();
            ProtosActivation caller = domainModule(module, domain);

            ProtosClosureValue callee =
                    closure("(value) => { value + 1 }", module);
            ProtosBytecodeRootNode root = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    directTarget(callee).getRootNode());

            ProtosObjectValue error = ProtosCoreErrors.newError(caller);
            ProtosSignalException transfer =
                    new ProtosSignalException(error);

            Object[] header =
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callee, caller, SUPPLIED);

            var frame = com.oracle.truffle.api.Truffle.getRuntime()
                    .createVirtualFrame(
                            header, root.getFrameDescriptor());

            assertTrue(caller.dynamicControlStateIfPresent().isEmpty());

            assertSame(transfer,
                    root.interceptTruffleException(
                            transfer, frame,
                            root.getBytecodeNode(), -1));

            assertSame(error, transfer.error());
            assertTrue(transfer.selectedHandlerFrame().isEmpty());
            assertTrue(caller.dynamicControlStateIfPresent().isEmpty());
        });
    }

    @Test
    void dynamicControlAndReturnHomeFollowExactActivation() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation owner = domainModule(module, domain);
            ProtosDynamicControlState state = owner.dynamicControlState();
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            Object[] first = ProtosFrameArguments.compactDirectClosureCallOne(
                    callee, owner, null, SUPPLIED);
            Object firstHome = first[4];
            ProtosActivation child = ProtosFrameArguments.activation(first);
            assertSame(state, child.dynamicControlStateIfPresent().orElseThrow());
            assertSame(firstHome, child.returnHome().orElseThrow());
            ProtosActivation unrelated = domainModule(module, domain);
            Object[] second = ProtosFrameArguments.compactDirectClosureCallOne(
                    callee, unrelated, null, SUPPLIED);
            ProtosActivation other = ProtosFrameArguments.activation(second);
            assertNotSame(child, other);
            assertTrue(other.dynamicControlStateIfPresent().isEmpty());
            assertSame(owner, first[3]);
            assertSame(unrelated, second[3]);
            assertSame(child, first[0]);
            assertSame(other, second[0]);
            assertSame(firstHome, first[4]);
        });
    }

    @Test
    void realGuestCallRegistersCallerProvenanceNeedOnlyOnce() throws Exception {
        withCore(module -> {
            evaluate("""
                    callee: (value) => { context.hasSlot("value"); value }
                    caller: (value) => { callee(value) }
                    """, "i115-exact-define.protos", module);
            ProtosBytecodeRootNode root = functionRoot("callee", module);
            enterCachedTier("caller", module);
            root.getBytecodeNode().setUncachedThreshold(0);
            int need = ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE;
            boolean alreadyNeeded = root.hasCallerNeed(need);
            var before = root.callerNeedsStability();
            assertInteger(9, evaluate("caller(9)\n", "i115-exact.protos", module));
            assertTrue(root.hasCallerNeed(need));
            assertFalse(root.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            var registered = root.callerNeedsStability();
            if (!alreadyNeeded) {
                assertFalse(before.isValid());
                assertNotSame(before, registered);
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(9, evaluate("caller(9)\n", "i115-exact-repeat.protos", module));
            }
            assertSame(registered, root.callerNeedsStability());
            assertTrue(registered.isValid());
        });
    }

    @Test
    void provenAndUnknownEntriesUseLegalCallerPayloads() throws Exception {
        withCore(module -> {
            evaluate("""
                    helper: (value) => { value }
                    proven: () => { (value) => { value } }
                    unknown: () => { (value) => { helper(value) } }
                    """, "i115-entry-payloads.protos", module);
            for (String maker : List.of("proven()\n", "unknown()\n")) {
                ProtosClosureValue callee = closure(maker, module);
                RootCallTarget target = directTarget(callee);
                assertEquals(maker.startsWith("proven"), provenNonSuspending(target));
                Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        callee, (Object) module, 6L);
                assertTrue(ProtosFrameArguments.acceptsPrimitiveResult(header));
                assertInteger(6, ProtosNumericValueSupport.guestValue(target.call(header)));
                assertSame(module, header[3]);
                assertUnpublished(header);
                ProtosActivation observed = ProtosFrameArguments.activation(header);
                assertSame(observed, ProtosFrameArguments.publishedActivation(header));
                assertSame(module, header[3]);
            }
        });
    }

    @Test
    void malformedPayloadIsRejectedBeforePublication() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            for (Object invalid : new Object[] {"invalid", new Object(), new Object[0]}) {
                assertThrows(IllegalArgumentException.class,
                        () -> ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                callee, invalid, SUPPLIED));
            }
            for (Object missing : new Object[] {null, module.prelude().orElseThrow(), new Object[0]}) {
                assertThrows(IllegalStateException.class,
                        () -> ProtosFrameArguments.resolveExactCaller(missing));
            }
        });
    }

    @Test
    void unknownTerminalEntryThatSuspendsResumesWithItsOwnState() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                ProtosFutureValue wait = new ProtosFutureValue(prelude.futurePrototype(), domain);
                ProtosObjectValue resolved = new ProtosObjectValue(ProtosObjectValue.rootObject());
                module.context().createLocalSlot("wait", wait);
                evaluate("""
                        waiter: (value) => {
                            result: wait.value()
                            keep: (other) => { result }
                            ^keep(value)
                        }
                        callOne: (f, value) => { f(value) }
                        """, "i115b-suspend-define.protos", module);
                enterCachedTier("callOne", module);
                CallTarget top = ProtosLanguageContext.current().parsePublic(
                        Source.newBuilder(ProtosLanguage.ID, "callOne(waiter, 0)\n", "i115b-suspend-top.protos")
                                .mimeType(ProtosLanguage.MIME_TYPE)
                                .build());

                ProtosTask task = domain.createTask(
                        null, current -> ProtosBytecodeTaskExecution.execute(current, top, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "really suspended");

                List<RootCallTarget> entries = tierEntries("callOne", module);
                assertEquals(1, entries.size());
                assertFalse(provenNonSuspending(entries.get(0)), "UNKNOWN entry");

                assertTrue(wait.resolve(resolved, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertSame(resolved, task.result().orElseThrow(), "exact resumed result");
            } finally {
                context.leave();
            }
        }
    }

    // ---- E, H, J. Guest terminal sites through both cache tiers ----------------------

    @Test
    void freshClosuresShareTheDefinitionTargetButKeepTheirCaptures() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: (seed) => { (value) => { seed + value } }
                    callOne: (f, value) => { f(value) }
                    """, "i115b-h-define.protos", module);
            enterCachedTier("callOne", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(11, evaluate("callOne(make(10), 1)\n", "i115b-h-ten.protos", module));
                assertInteger(21, evaluate("callOne(make(20), 1)\n", "i115b-h-twenty.protos", module));
            }
            // I115: one code-root entry serves every fresh Closure of the definition.
            List<RootCallTarget> entries = tierEntries("callOne", module);
            assertEquals(1, entries.size());
            RootCallTarget target = entries.get(0);
            ProtosClosureExecutionPlan template =
                    closure("make(10)\n", module).preparedExecutionPlanOrNullForRuntime();
            assertSame(template.bytecodeActivationTargetForComposition(), target);
            assertSame(target, directTarget(closure("make(20)\n", module)));
        });
    }

    @Test
    void identityTargetIsProvenAndEntersSynchronously() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    """, "i115b-j-define.protos", module);
            enterCachedTier("callOne", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(1, evaluate("callOne(make(), 1)\n", "i115b-j-run.protos", module));
            }
            // The saturated identity PIC need not retain a direct-call
            // entry. Verify the effective code target independently.
            ProtosClosureValue first = closure("make()\n", module);
            ProtosClosureValue second = closure("make()\n", module);
            assertNotSame(first, second);
            RootCallTarget target = directTarget(first);
            assertSame(target, directTarget(second));
            assertTrue(provenNonSuspending(target));
            assertTrue(bytecodeTarget(target));
        });
    }

    @Test
    void entryClassificationFollowsTheTargetsEffectiveRootProof() throws Exception {
        withCore(module -> {
            evaluate("""
                    helper: (value) => { value }
                    make: () => { (value) => { helper(value) } }
                    callOne: (f, value) => { f(value) }
                    """, "i115b-unknown-define.protos", module);
            enterCachedTier("callOne", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(5, evaluate("callOne(make(), 5)\n", "i115b-unknown-run.protos", module));
            }
            for (RootCallTarget target : tierEntries("callOne", module)) {
                ProtosBytecodeRootNode root =
                        assertInstanceOf(ProtosBytecodeRootNode.class, target.getRootNode());
                assertEquals(
                        root.provablyNonSuspendingBody(),
                        provenNonSuspending(target));
            }
        });
    }

    @Test
    void escapingClosureCreatedByTheCalleeKeepsItsCaptures() throws Exception {
        withCore(module -> {
            evaluate("""
                    wrap: (value) => { (other) => { value + other } }
                    callOne: (f, value) => { f(value) }
                    apply: (h, other) => { h(other) }
                    """, "i115b-e-define.protos", module);
            enterCachedTier("callOne", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(
                        3, evaluate("apply(callOne(wrap, 1), 2)\n", "i115b-e-run.protos", module));
                assertInteger(
                        30, evaluate("apply(callOne(wrap, 10), 20)\n", "i115b-e-escape.protos", module));
            }
        });
    }

    // ---- G. Direct source-function selection after operand evaluation --------------

    @Test
    void callCreatedWhileEvaluatingArgumentKeepsDirectFunctionTarget() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    late: make()
                    plain: () => { 7 }
                    arm: () => {
                        late.call: (value) => { 100 + value }
                        7
                    }
                    callWith: (f, g) => { f(g()) }
                    """, "i115b-g-define.protos", module);
            enterCachedTier("callWith", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callWith(make(), plain)\n", "i115b-g-warm.protos", module));
                assertInteger(7, evaluate("callWith(late, plain)\n", "i115b-g-late.protos", module));
            }
            for (int round = 0; round < 3; round++) {
                // CALLABLES.md: ordinary `call` lookup selects the override that
                // argument evaluation installed before dispatch.
                assertInteger(107, evaluate("callWith(late, arm)\n", "i115b-g-arm.protos", module));
                assertTrue(late(module).hasLocalCallSlotForRuntime());
                evaluate("late.removeSlot(\"call\")\n", "i115b-g-remove.protos", module);
                assertFalse(late(module).hasLocalCallSlotForRuntime());
                assertInteger(7, evaluate("callWith(late, plain)\n", "i115b-g-restored.protos", module));
                assertInteger(7, evaluate("callWith(make(), plain)\n", "i115b-g-fresh.protos", module));
            }
            /*
             * Argument evaluation installs a local call slot before dispatch,
             * so ordinary `call` lookup selects it (CALLABLES.md). Once it is
             * removed, the direct source-function entry applies again.
             */
        });
    }

    // ---- I, L. Two Contexts of one Engine; an attached debugger ----------------------

    /**
     * Compatible Contexts reuse their language's executable; separate Engines project it into
     * the destination language. Both directions preserve the originating Closure's plan.
     */
    @Test
    void terminalSiteReusesSharedExecutablesAndProjectsAcrossEngines() throws Exception {
        try (Engine engine = Engine.create();
                Harness first = new Harness(false, engine);
                Harness second = new Harness(false, engine)) {
            ProtosClosureValue fromFirst = first.call(Harness::identityClosure);
            ProtosClosureValue fromSecond = second.call(Harness::identityClosure);
            // Both directions use one physical call site and accumulate its admitted targets.
            java.util.Set<RootCallTarget> expected = new java.util.HashSet<>();
            assertProjectedTerminalCall(second, fromFirst, true, expected);
            assertProjectedTerminalCall(first, fromSecond, true, expected);
        }
        try (Harness first = new Harness(false, null);
                Harness second = new Harness(false, null)) {
            ProtosClosureValue fromFirst = first.call(Harness::identityClosure);
            ProtosClosureValue fromSecond = second.call(Harness::identityClosure);
            assertProjectedTerminalCall(second, fromFirst, false, new java.util.HashSet<>());
            assertProjectedTerminalCall(first, fromSecond, false, new java.util.HashSet<>());
        }
    }

    @Test
    void attachedDebuggerTerminalCallObservesOneCallerIdentity() throws Exception {
        try (Harness debug = new Harness(true, null)) {
            debug.call(module -> {
                evaluate("""
                        make: () => { (value) => { value } }
                        wrap: (value) => { (other) => { value + other } }
                        callOne: (f, value) => { f(value) }
                        apply: (h, other) => { h(other) }
                        """, "i115b-debug-define.protos", module);
                enterCachedTier("callOne", module);
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    assertInteger(4, evaluate("callOne(make(), 4)\n", "i115b-debug-run.protos", module));
                    assertInteger(
                            5,
                            evaluate("apply(callOne(wrap, 2), 3)\n", "i115b-debug-escape.protos", module));
                }
                return null;
            });
        }
    }

    private static void assertProjectedTerminalCall(
            Harness destination, ProtosClosureValue foreign, boolean sharesLanguage,
            java.util.Set<RootCallTarget> expectedTargets) throws Exception {
        ProtosClosureExecutionPlan template = foreign.preparedExecutionPlanOrNullForRuntime();
        assertNotNull(template);
        RootCallTarget foreignTarget = template.bytecodeActivationTargetForComposition();
        destination.call(module -> {
            evaluate("callOne: (f, value) => { f(value) }\n", "i115b-i-define.protos", module);
            module.context().createLocalSlot("foreign", foreign);
            enterCachedTier("callOne", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(foreign, 7)\n", "i115b-i-run.protos", module));
            }
            ProtosLanguageContext context = ProtosLanguageContext.current();
            ProtosClosureExecutionPlan effective =
                    context.bytecodeExecutionPlanForDefinition(foreign.definition(), template);
            RootCallTarget target = effective.bytecodeActivationTargetForComposition();
            expectedTargets.add(target);
            List<RootCallTarget> entries = tierEntries("callOne", module);
            assertEquals(expectedTargets, new java.util.HashSet<>(entries), entries::toString);
            assertSame(template, foreign.preparedExecutionPlanOrNullForRuntime());
            assertEquals(sharesLanguage, template.languageForRuntime() == context.languageForRuntime());
            if (sharesLanguage) {
                assertSame(foreignTarget, target);
            } else {
                assertNotSame(foreignTarget, target);
            }
            assertSame(context.languageForRuntime(), effective.language().orElseThrow());
            return null;
        });
    }

    @Test
    void provenTerminalCallPropagatesOnlyToAcceptingNumericCaller()
            throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    forwardInteger: (f) => { f(7) }
                    forwardFloat: (f) => { f(7.5) }
                    """, "i115d2-numeric-define.protos", module);

            enterCachedTier("forwardInteger", module);
            enterCachedTier("forwardFloat", module);

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(
                        7,
                        evaluate(
                                "forwardInteger(make())\n",
                                "i115d2-integer-warm.protos",
                                module));
                assertTrue(
                        ProtosNumericValueSupport.isCurrentFloat(
                                evaluate(
                                        "forwardFloat(make())\n",
                                        "i115d2-float-warm.protos",
                                        module)));
            }

            ProtosClosureValue inner = closure("make()\n", module);

            for (String name : List.of("forwardInteger", "forwardFloat")) {
                ProtosClosureValue forward = assertInstanceOf(
                        ProtosClosureValue.class,
                        module.context().readLocalSlot(name).orElseThrow());

                // PRUIBA DE I115, en algún momento esto volverá a funcionar
                // assertTrue(
                        // functionRoot(name, module)
                                // .epilogProjectsReturnCarrier());

                RootCallTarget target = directTarget(forward);

                // The inner terminal call is PROVEN.
                // An accepting B5+ caller receives the raw carrier.
                Object[] accepting =
                        ProtosFrameArguments
                                .compactAdmittedTerminalClosureCallOneNoHome(
                                        forward, module, inner);

                Object carrier = target.call(accepting);

                if (name.equals("forwardInteger")) {
                    assertEquals(7L, assertInstanceOf(Long.class, carrier));
                } else {
                    assertEquals(
                            7.5d,
                            assertInstanceOf(Double.class, carrier));
                }

                // A direct RootCallTarget invocation bypasses the call-site
                // dispatcher. The root epilogue returns the raw
                // outcome even when its header does not admit a carrier.
                Object[] ordinary =
                        ProtosFrameArguments.compactDirectClosureCallOne(
                                forward, module, null,
                                inner);
                Object internal = target.call(ordinary);
                if (name.equals("forwardInteger")) {
                    assertEquals(7L, assertInstanceOf(Long.class, internal));
                } else {
                    assertEquals(7.5d, assertInstanceOf(Double.class, internal));
                }

                // The observable boundary is the source-call dispatcher,
                // not RootCallTarget.call(): the callee epilogue stays raw,
                // and an ordinary caller receives a proper Protos value.
                Object[] dispatched =
                        ProtosFrameArguments.compactDirectClosureCallOne(
                                forward, module, null,
                                inner);
                Object guest = ProtosFunctionCallDispatchers.callUncached(
                        forward, dispatched, module);
                // Long is Protos' canonical Integer representation; the
                // internal-carrier classifier also recognizes Long, so it
                // cannot be used to reject an observable Integer result.
                if (name.equals("forwardInteger")) {
                    assertInteger(7, guest);
                } else {
                    // I115: Double is also the current semantic Float
                    // representation; verify both its value and family.
                    assertEquals(7.5d, assertInstanceOf(Double.class, guest));
                    assertTrue(ProtosNumericValueSupport.isCurrentFloat(guest));
                }
            }
        });
    }

    // ---- I115. Admitted B5 accessors ----------------------------------------------

    /**
     * Both source-entry classifications retain their exact caller, Prelude
     * and Task without changing the caller payload.
     */
    @Test
    void admittedAccessorsReadTheCallerOfProvenAndUnknownEntries() throws Exception {
        withCore(module -> {
            evaluate("""
                    helper: (value) => { value }
                    proven: () => { (value) => { value } }
                    unknown: () => { (value) => { helper(value) } }
                    """, "i115-entries-define.protos", module);
            for (String maker : List.of("proven()\n", "unknown()\n")) {
                ProtosClosureValue callee = closure(maker, module);
                RootCallTarget target = directTarget(callee);
                ((ProtosBytecodeRootNode) target.getRootNode()).getBytecodeNode()
                        .setUncachedThreshold(0);
                assertEquals(maker.startsWith("proven"),
                        provenNonSuspending(target), maker);
                Object[] calleeArguments = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        callee, (Object) module, evaluate("8\n", "i115-eight.protos", module));
                assertInteger(8, ProtosNumericValueSupport.guestValue(target.call(calleeArguments)));
                assertSame(module, calleeArguments[3]);
                assertSame(module.prelude().orElse(null),
                        ProtosFrameArguments.admittedPreludeOrNull(calleeArguments), maker);
                assertSame(module.task().orElse(null),
                        ProtosFrameArguments.admittedCompactTask(calleeArguments), maker);
                assertSame(module, calleeArguments[3]);
            }
        });
    }

    // ---- I115. Per-root caller needs -------------------------------------------------

    @Test
    void splitSourceCallerDemandControlsCallerAndTaskTransport()
            throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain =
                    new ProtosActorExecutionDomain();
            ProtosTask inherited = domain.createTask(null, current -> {});
            ProtosActivation owner = domainModule(module, domain);
            owner.attachTask(inherited);

            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue callee =
                    closure("(value) => { value }\n", module);

            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode original =
                    (ProtosBytecodeRootNode) target.getRootNode();

            int preludeNeed = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            int exactNeed = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

            assertTrue(original.admitsTaskTransportOmission());
            assertFalse(original.hasCallerNeed(exactNeed));
            original.requestCallerNeed(preludeNeed);

            var originalStability = original.callerNeedsStability();

            var firstCall =
                    com.oracle.truffle.api.nodes.DirectCallNode.create(target);
            var secondCall =
                    com.oracle.truffle.api.nodes.DirectCallNode.create(target);

            assertTrue(firstCall.isCallTargetCloningAllowed());
            assertTrue(secondCall.isCallTargetCloningAllowed());

            firstCall.cloneCallTarget();
            secondCall.cloneCallTarget();

            assertNotNull(firstCall.getClonedCallTarget());
            assertNotNull(secondCall.getClonedCallTarget());

            ProtosBytecodeRootNode first = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    firstCall.getCurrentRootNode());

            ProtosBytecodeRootNode second = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    secondCall.getCurrentRootNode());

            assertSame(target, firstCall.getCallTarget());
            assertSame(target, secondCall.getCallTarget());

            assertNotSame(original, first);
            assertNotSame(original, second);
            assertNotSame(first, second);

            assertNotSame(originalStability, first.callerNeedsStability());
            assertNotSame(originalStability, second.callerNeedsStability());
            assertNotSame(
                    first.callerNeedsStability(),
                    second.callerNeedsStability());

            assertFalse(first.hasCallerNeed(preludeNeed));
            assertFalse(first.hasCallerNeed(exactNeed));
            assertFalse(second.hasCallerNeed(preludeNeed));
            assertFalse(second.hasCallerNeed(exactNeed));

            assertTrue(first.admitsTaskTransportOmission());
            assertTrue(second.admitsTaskTransportOmission());

            var secondStability = second.callerNeedsStability();

            Object[] callerHeader =
                    ProtosFrameArguments.compactDirectClosureCallOne(
                            callerClosure, owner, null, SUPPLIED);

            ProtosActivation caller =
                    ProtosFrameArguments.activation(callerHeader);

            assertSame(inherited, caller.task().orElseThrow());

            var frame = com.oracle.truffle.api.Truffle.getRuntime()
                    .createVirtualFrame(
                            callerHeader,
                            com.oracle.truffle.api.frame.FrameDescriptor
                                    .newBuilder().build());

            ProtosPrelude prelude =
                    ProtosFrameArguments.admittedPreludeOrNull(callerHeader);

            assertNotNull(prelude);

            for (int need : new int[] {0, preludeNeed, exactNeed}) {
                var previous = first.callerNeedsStability();

                if (need != 0) {
                    first.requestCallerNeed(need);
                    assertFalse(previous.isValid());
                }

                var stable = first.callerNeedsStability();

                Object expectedCaller = need == exactNeed
                        ? caller : need == preludeNeed ? prelude : null;

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    Object[] general =
                            ProtosFrameArguments.functionCallArguments(
                                    new Object[] {SUPPLIED});

                    assertSame(
                            SUPPLIED,
                            ProtosFunctionCallDispatchersFactory
                                    .FunctionDirectInvokeNodeGen
                                    .getUncached()
                                    .execute(
                                            frame, null, firstCall,
                                            original, callee, general, null));

                    assertSame(expectedCaller, general[3]);

                    Object[] unobservable =
                            ProtosFrameArguments.functionCallArguments(
                                    new Object[] {SUPPLIED});

                    assertSame(
                            SUPPLIED,
                            ProtosFunctionCallDispatchers.invokeUnobservableHome(
                                    frame, null,
                                    ProtosFunctionCallDispatchersFactory
                                            .PrepareInvocationTaskNodeGen
                                            .getUncached(),
                                    com.oracle.truffle.api.profiles
                                            .InlinedConditionProfile.getUncached(),
                                    firstCall, original, callee,
                                    unobservable, null));

                    assertSame(expectedCaller, unobservable[3]);
                    assertSame(
                            need == exactNeed ? inherited : null,
                            unobservable[2]);
                    assertSame(
                            ProtosReturnHome.unobservable(),
                            unobservable[4]);

                    if (need != 0) {
                        first.requestCallerNeed(need);
                    }

                    assertSame(stable, first.callerNeedsStability());
                    assertTrue(stable.isValid());

                    assertSame(
                            originalStability,
                            original.callerNeedsStability());

                    assertSame(
                            secondStability,
                            second.callerNeedsStability());
                }
            }

            assertTrue(original.hasCallerNeed(preludeNeed));
            assertFalse(original.hasCallerNeed(exactNeed));

            assertTrue(first.hasCallerNeed(preludeNeed));
            assertTrue(first.hasCallerNeed(exactNeed));
            assertFalse(first.admitsTaskTransportOmission());

            assertFalse(second.hasCallerNeed(preludeNeed));
            assertFalse(second.hasCallerNeed(exactNeed));
            assertTrue(second.admitsTaskTransportOmission());

            assertTrue(originalStability.isValid());
            assertTrue(secondStability.isValid());

            Object[] sibling =
                    ProtosFrameArguments.functionCallArguments(
                            new Object[] {SUPPLIED});

            assertSame(
                    SUPPLIED,
                    ProtosFunctionCallDispatchers.invokeUnobservableHome(
                            frame, null,
                            ProtosFunctionCallDispatchersFactory
                                    .PrepareInvocationTaskNodeGen.getUncached(),
                            com.oracle.truffle.api.profiles
                                    .InlinedConditionProfile.getUncached(),
                            secondCall, original, callee, sibling, null));

            assertNull(sibling[2]);
            assertNull(sibling[3]);
        });
    }

    @Test
    void splitSourceDemandDoesNotReplaceInstalledDirectCallEntries()
            throws Exception {
        boolean verifyCompilation =
                Boolean.getBoolean("protos.plat084.splitCompilation");

        withSplitCompilationCore(verifyCompilation, module -> {
            evaluate("""
                    callee: (value) => { value }
                    first: (f, value) => { f(value) }
                    second: (f, value) => { f(value) }
                    """, "plat084-split-demand.protos", module);

            ProtosClosureValue callee = assertInstanceOf(
                    ProtosClosureValue.class,
                    module.context().readLocalSlot("callee").orElseThrow());

            ProtosClosureValue first = assertInstanceOf(
                    ProtosClosureValue.class,
                    module.context().readLocalSlot("first").orElseThrow());

            ProtosClosureValue second = assertInstanceOf(
                    ProtosClosureValue.class,
                    module.context().readLocalSlot("second").orElseThrow());

            RootCallTarget originalTarget = directTarget(callee);
            RootCallTarget firstTarget = directTarget(first);
            RootCallTarget secondTarget = directTarget(second);

            ProtosBytecodeRootNode original = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    originalTarget.getRootNode());

            ProtosBytecodeRootNode firstCaller = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    firstTarget.getRootNode());

            ProtosBytecodeRootNode secondCaller = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    secondTarget.getRootNode());

            firstCaller.getBytecodeNode().setUncachedThreshold(0);
            secondCaller.getBytecodeNode().setUncachedThreshold(0);

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(
                        SUPPLIED,
                        firstTarget.call(
                                ProtosFrameArguments.compactDirectClosureCall(
                                        first, module, null, new Object[] {callee, SUPPLIED})));

                assertSame(
                        SUPPLIED,
                        secondTarget.call(
                                ProtosFrameArguments.compactDirectClosureCall(
                                        second, module, null, new Object[] {callee, SUPPLIED})));
            }

            var firstCall = installedSourceDirectCall(
                    firstCaller, originalTarget);

            var secondCall = installedSourceDirectCall(
                    secondCaller, originalTarget);

            assertNotSame(firstCall, secondCall);

            if (firstCall.getClonedCallTarget() == null) {
                firstCall.cloneCallTarget();
            }

            if (secondCall.getClonedCallTarget() == null) {
                secondCall.cloneCallTarget();
            }

            assertNotNull(firstCall.getClonedCallTarget());
            assertNotNull(secondCall.getClonedCallTarget());

            ProtosBytecodeRootNode firstEffective = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    firstCall.getCurrentRootNode());

            ProtosBytecodeRootNode secondEffective = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    secondCall.getCurrentRootNode());

            assertNotSame(original, firstEffective);
            assertNotSame(original, secondEffective);
            assertNotSame(firstEffective, secondEffective);

            var secondStability = secondEffective.callerNeedsStability();

            int exactNeed = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            int preludeNeed = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;

            assertFalse(firstEffective.hasCallerNeed(exactNeed));
            assertFalse(secondEffective.hasCallerNeed(exactNeed));

            if (verifyCompilation) {
                firstEffective.getBytecodeNode().setUncachedThreshold(0);
                secondEffective.getBytecodeNode().setUncachedThreshold(0);

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    assertSame(
                            SUPPLIED,
                            firstTarget.call(
                                    ProtosFrameArguments.compactDirectClosureCall(
                                            first, module, null, new Object[] {callee, SUPPLIED})));

                    assertSame(
                            SUPPLIED,
                            secondTarget.call(
                                    ProtosFrameArguments.compactDirectClosureCall(
                                            second, module, null, new Object[] {callee, SUPPLIED})));
                }

                assertSame(
                        firstCall,
                        installedSourceDirectCall(firstCaller, originalTarget));

                assertSame(
                        secondCall,
                        installedSourceDirectCall(secondCaller, originalTarget));

                assertFalse(firstEffective.hasCallerNeed(exactNeed));
                assertFalse(secondEffective.hasCallerNeed(exactNeed));

                compileSplitCaller(firstTarget);
                compileSplitCaller(secondTarget);

                assertTrue(isSplitCallerCompiled(firstTarget));
                assertTrue(isSplitCallerCompiled(secondTarget));

                System.out.println(
                        "PLAT084_SPLIT_CALLERS_COMPILED=2");
            }

            var previousFirstStability =
                    firstEffective.callerNeedsStability();

            firstEffective.requestCallerNeed(exactNeed);

            assertFalse(previousFirstStability.isValid());

            if (verifyCompilation) {
                assertFalse(
                        isSplitCallerCompiled(firstTarget),
                        "the effective root invalidates its compiled consumer");

                assertTrue(
                        isSplitCallerCompiled(secondTarget),
                        "the sibling split consumer remains compiled");

                assertFalse(original.hasCallerNeed(preludeNeed));
            }

            var previousOriginalStability =
                    original.callerNeedsStability();

            original.requestCallerNeed(preludeNeed);

            if (verifyCompilation) {
                assertFalse(previousOriginalStability.isValid());

                assertTrue(
                        isSplitCallerCompiled(secondTarget),
                        "original-root demand does not invalidate a split consumer");

                System.out.println(
                        "PLAT084_EFFECTIVE_ROOT_INVALIDATION=PASS");

                System.out.println(
                        "PLAT084_SIBLING_COMPILATION_ISOLATION=PASS");

                System.out.println(
                        "PLAT084_ORIGINAL_ROOT_COMPILATION_ISOLATION=PASS");
            }

            var firstStability = firstEffective.callerNeedsStability();
            var originalStability = original.callerNeedsStability();

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(
                        SUPPLIED,
                        firstTarget.call(
                                ProtosFrameArguments.compactDirectClosureCall(
                                        first, module, null, new Object[] {callee, SUPPLIED})));

                assertSame(
                        SUPPLIED,
                        secondTarget.call(
                                ProtosFrameArguments.compactDirectClosureCall(
                                        second, module, null, new Object[] {callee, SUPPLIED})));

                assertSame(
                        firstCall,
                        installedSourceDirectCall(firstCaller, originalTarget));

                assertSame(
                        secondCall,
                        installedSourceDirectCall(secondCaller, originalTarget));

                assertSame(firstEffective, firstCall.getCurrentRootNode());
                assertSame(secondEffective, secondCall.getCurrentRootNode());

                assertSame(firstStability, firstEffective.callerNeedsStability());
                assertSame(secondStability, secondEffective.callerNeedsStability());
                assertSame(originalStability, original.callerNeedsStability());
            }

            assertTrue(firstEffective.hasCallerNeed(exactNeed));
            assertFalse(secondEffective.hasCallerNeed(exactNeed));
            assertFalse(original.hasCallerNeed(exactNeed));
            assertTrue(original.hasCallerNeed(preludeNeed));

            assertTrue(firstStability.isValid());
            assertTrue(secondStability.isValid());
            assertTrue(originalStability.isValid());

            if (verifyCompilation) {
                compileSplitCaller(firstTarget);

                assertTrue(isSplitCallerCompiled(firstTarget));
                assertTrue(isSplitCallerCompiled(secondTarget));

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    firstEffective.requestCallerNeed(exactNeed);
                    original.requestCallerNeed(preludeNeed);

                    assertTrue(isSplitCallerCompiled(firstTarget));
                    assertTrue(isSplitCallerCompiled(secondTarget));

                    assertSame(
                            SUPPLIED,
                            firstTarget.call(
                                    ProtosFrameArguments.compactDirectClosureCall(
                                            first, module, null, new Object[] {callee, SUPPLIED})));

                    assertSame(
                            SUPPLIED,
                            secondTarget.call(
                                    ProtosFrameArguments.compactDirectClosureCall(
                                            second, module, null, new Object[] {callee, SUPPLIED})));

                    assertSame(
                            firstCall,
                            installedSourceDirectCall(firstCaller, originalTarget));

                    assertSame(
                            secondCall,
                            installedSourceDirectCall(secondCaller, originalTarget));

                    assertSame(firstEffective, firstCall.getCurrentRootNode());
                    assertSame(secondEffective, secondCall.getCurrentRootNode());

                    assertSame(
                            firstStability,
                            firstEffective.callerNeedsStability());

                    assertSame(
                            secondStability,
                            secondEffective.callerNeedsStability());

                    assertSame(
                            originalStability,
                            original.callerNeedsStability());

                    assertTrue(isSplitCallerCompiled(firstTarget));
                    assertTrue(isSplitCallerCompiled(secondTarget));
                }

                System.out.println(
                        "PLAT084_SPLIT_RECOMPILATION=PASS");

                System.out.println(
                        "PLAT084_COMPILED_PIC_CONVERGENCE=PASS");
            }
        });
    }

    private static void withSplitCompilationCore(
            boolean verifyCompilation,
            CoreTest test) throws Exception {

        if (!verifyCompilation) {
            withCore(test);
            return;
        }

        try (Engine engine = Engine.newBuilder(ProtosLanguage.ID)
                        .allowExperimentalOptions(true)
                        .option("engine.BackgroundCompilation", "false")
                        .option("engine.TraceCompilation", "true")
                        .build();
                Harness harness = new Harness(false, engine)) {

            harness.call(module -> {
                test.run(module);
                return null;
            });
        }
    }

    private static void compileSplitCaller(RootCallTarget target)
            throws ReflectiveOperationException {

        var compile = target.getClass().getMethod(
                "compile", boolean.class);

        compile.setAccessible(true);

        assertEquals(
                Boolean.TRUE,
                compile.invoke(target, true),
                "synchronous last-tier compilation");

        var validLastTier =
                target.getClass().getMethod("isValidLastTier");

        validLastTier.setAccessible(true);

        assertEquals(
                Boolean.TRUE,
                validLastTier.invoke(target),
                "the requested last tier must be installed");
    }

    private static boolean isSplitCallerCompiled(RootCallTarget target)
            throws ReflectiveOperationException {

        var valid = target.getClass().getMethod("isValid");

        valid.setAccessible(true);

        return (Boolean) valid.invoke(target);
    }

    private static com.oracle.truffle.api.nodes.DirectCallNode
            installedSourceDirectCall(
                    ProtosBytecodeRootNode caller,
                    RootCallTarget originalTarget) throws Exception {

        var calls = siteDirectCalls(caller, "CallUnaryMethod");

        var matches = calls.stream()
                .filter(call -> call.getCallTarget() == originalTarget)
                .toList();

        assertEquals(
                1,
                matches.size(),
                () -> "one installed source direct call; installed targets: "
                        + calls.stream()
                                .map(call -> call.getCallTarget().toString())
                                .toList()
                        + "; expected target: " + originalTarget);

        return matches.get(0);
    }

    @Test
    void callerNeedsRegisterBothFlagsInEitherOrder() {
        int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
        int prelude = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
        int both = exact | prelude;

        for (int[] order : List.of(
                new int[] {exact, prelude},
                new int[] {prelude, exact})) {
            var needs = new ProtosBytecodeRootNode.CallerNeeds();
            var initial = needs.stability();

            assertTrue(initial.isValid());
            assertFalse(needs.has(exact));
            assertFalse(needs.has(prelude));
            assertTrue(needs.lacks(both));

            needs.request(0);
            assertSame(initial, needs.stability());

            needs.request(order[0]);
            var first = needs.stability();

            assertFalse(initial.isValid());
            assertNotSame(initial, first);
            assertTrue(first.isValid());
            assertTrue(needs.has(order[0]));
            assertFalse(needs.has(order[1]));
            assertFalse(needs.has(both));
            assertTrue(needs.lacks(order[1]));

            needs.request(order[0]);
            assertSame(first, needs.stability());
            assertTrue(first.isValid());

            needs.request(order[1]);
            var complete = needs.stability();

            assertFalse(first.isValid());
            assertNotSame(first, complete);
            assertTrue(complete.isValid());
            assertTrue(needs.has(both));
            assertFalse(needs.lacks(both));

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                needs.request(exact);
                needs.request(prelude);
                needs.request(both);
                needs.request(0);
                assertSame(complete, needs.stability());
                assertTrue(complete.isValid());
            }
        }

        var combined = new ProtosBytecodeRootNode.CallerNeeds();
        var initial = combined.stability();

        combined.request(both);
        var complete = combined.stability();

        assertFalse(initial.isValid());
        assertNotSame(initial, complete);
        assertTrue(complete.isValid());
        assertTrue(combined.has(both));

        combined.request(exact);
        combined.request(prelude);
        combined.request(both);

        assertSame(complete, combined.stability());
        assertTrue(complete.isValid());
    }

    @Test
    void callerNeedsConcurrentRegistrationsConverge() throws Exception {
        int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
        int prelude = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
        int both = exact | prelude;

        var workers = java.util.concurrent.Executors.newFixedThreadPool(2);

        try {
            for (int[] requests : List.of(
                    new int[] {exact, exact},
                    new int[] {prelude, prelude},
                    new int[] {both, both},
                    new int[] {exact, prelude},
                    new int[] {prelude, exact},
                    new int[] {both, exact},
                    new int[] {prelude, both})) {

                int expected = requests[0] | requests[1];

                for (int round = 0; round < 16; round++) {
                    var needs = new ProtosBytecodeRootNode.CallerNeeds();
                    var initial = needs.stability();
                    var start = new java.util.concurrent.CyclicBarrier(2);

                    var first = workers.submit(() -> {
                        start.await(
                                10, java.util.concurrent.TimeUnit.SECONDS);
                        needs.request(requests[0]);
                        return needs.stability();
                    });

                    var second = workers.submit(() -> {
                        start.await(
                                10, java.util.concurrent.TimeUnit.SECONDS);
                        needs.request(requests[1]);
                        return needs.stability();
                    });

                    var firstObserved = first.get(
                            15, java.util.concurrent.TimeUnit.SECONDS);
                    var secondObserved = second.get(
                            15, java.util.concurrent.TimeUnit.SECONDS);
                    var complete = needs.stability();

                    assertFalse(initial.isValid());
                    assertTrue(complete.isValid());
                    assertTrue(needs.has(expected));

                    assertEquals(
                            (expected & exact) == exact,
                            needs.has(exact));
                    assertEquals(
                            (expected & prelude) == prelude,
                            needs.has(prelude));

                    if (requests[0] == requests[1]) {
                        assertSame(complete, firstObserved);
                        assertSame(complete, secondObserved);
                    }

                    if (firstObserved != complete) {
                        assertFalse(firstObserved.isValid());
                    }
                    if (secondObserved != complete) {
                        assertFalse(secondObserved.isValid());
                    }

                    for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                        needs.request(expected);
                        needs.request(requests[0]);
                        needs.request(requests[1]);

                        assertSame(complete, needs.stability());
                        assertTrue(complete.isValid());
                    }
                }
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void callerNeedsAreMonotonicPerRootAndConverge() throws Exception {
        withCore(module -> {
            evaluate("""
                    first: (value) => { value }
                    second: (value) => { value }
                    """, "i115-needs-define.protos", module);
            ProtosBytecodeRootNode first = functionRoot("first", module);
            ProtosBytecodeRootNode second = functionRoot("second", module);
            assertNotSame(first, second);
            int need = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

            com.oracle.truffle.api.Assumption otherBefore = second.callerNeedsStability();
            boolean otherNeeded = second.hasCallerNeed(need);
            com.oracle.truffle.api.Assumption before = first.callerNeedsStability();
            boolean alreadyNeeded = first.hasCallerNeed(need);

            first.requestCallerNeed(need);
            assertTrue(first.hasCallerNeed(need));
            com.oracle.truffle.api.Assumption registered = first.callerNeedsStability();
            assertTrue(registered.isValid());
            if (!alreadyNeeded) {
                assertNotSame(before, registered, "a new need replaces the Assumption");
                assertFalse(before.isValid(), "the previous Assumption is invalidated");
            }

            // Convergence: the same need never invalidates again.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                first.requestCallerNeed(need);
            }
            assertSame(registered, first.callerNeedsStability());
            assertTrue(registered.isValid());

            // The state belongs to one root: the other root is unaffected.
            assertSame(otherBefore, second.callerNeedsStability());
            assertEquals(otherNeeded, second.hasCallerNeed(need));
        });
    }

    /**
     * A root that publishes its own still-compact activation (here for
     * {@code context}) registers NEEDS_EXACT_ACTIVATION with exactly one
     * Assumption replacement; later publications of new invocations of the
     * same root do not invalidate again.
     */
    @Test
    void publicationWithExplicitProvenanceKeepsCallerNeedsStable() throws Exception {
        withCore(module -> {
            evaluate("""
                    publishing: () => { (value) => {
                        context.hasSlot("value")
                        value
                    } }
                    """, "i115-needs-publish-define.protos", module);
            ProtosClosureValue callee = closure("publishing()\n", module);
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root =
                    assertInstanceOf(ProtosBytecodeRootNode.class, target.getRootNode());
            int need = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            assertFalse(root.hasCallerNeed(need), "a fresh root has no caller need");
            com.oracle.truffle.api.Assumption before = root.callerNeedsStability();

            Object[] first = ProtosFrameArguments.compactDirectClosureCallOne(
                    callee, module, null, SUPPLIED);
            target.call(first);
            ProtosActivation published = assertInstanceOf(ProtosActivation.class, first[0]);
            assertSameProvenance(module, published);
            assertFalse(root.hasCallerNeed(need));
            assertFalse(root.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE));

            assertSame(before, root.callerNeedsStability());
            assertTrue(before.isValid());

            com.oracle.truffle.api.Assumption registered =
                    root.callerNeedsStability();

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                Object[] next = ProtosFrameArguments.compactDirectClosureCallOne(
                        callee, module, null, SUPPLIED);
                target.call(next);
                ProtosActivation nextActivation =
                        assertInstanceOf(ProtosActivation.class, next[0]);

                assertSameProvenance(module, nextActivation);
                assertNotSame(published, nextActivation);
                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(
                        ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE));
            }
            assertSame(registered, root.callerNeedsStability(), "no repeated invalidation");
            assertTrue(registered.isValid());
        });
    }

    /**
     * An instance-local call override is selected by ordinary `call` lookup
     * (CALLABLES.md). Direct dispatch must not request an exact caller merely
     * because that override exists. Repeated calls keep the needs stable.
     */
    @Test
    void terminalSourceFunctionDoesNotFallbackForLocalCall() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    late: make()
                    late.call: (value) => { 100 + value }
                    callOne: (f, value) => { f(value) }
                    """, "i115-needs-fallback-define.protos", module);
            enterCachedTier("callOne", module);
            ProtosBytecodeRootNode root = functionRoot("callOne", module);
            int need = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(3, evaluate("callOne(make(), 3)\n", "i115-needs-warm.protos", module));
            }
            com.oracle.truffle.api.Assumption beforeOverride =
                    root.callerNeedsStability();
            boolean beforeExactNeed = root.hasCallerNeed(need);
            assertInteger(104, evaluate("callOne(late, 4)\n", "i115-needs-late.protos", module));
            assertTrue(late(module).hasLocalCallSlotForRuntime());
            // The selected override body is a different callee whose Prelude
            // use may notify this caller once (the callee-demand profile used by
            // caller-frame notification); it must never demand the
            // exact caller activation merely because the override exists.
            assertTrue(beforeOverride.isValid()
                            || root.callerNeedsStability() != beforeOverride,
                    "an invalidated caller-needs assumption must be replaced");
            assertEquals(beforeExactNeed, root.hasCallerNeed(need),
                    "local call override must not demand the exact caller activation");
            com.oracle.truffle.api.Assumption settled = root.callerNeedsStability();
            boolean registered = root.hasCallerNeed(need);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(105, evaluate("callOne(late, 5)\n", "i115-needs-late2.protos", module));
                assertInteger(6, evaluate("callOne(make(), 6)\n", "i115-needs-admitted.protos", module));
            }
            assertSame(settled, root.callerNeedsStability(), "no repeated invalidation");
            assertTrue(settled.isValid());
            assertEquals(registered, root.hasCallerNeed(need));
        });
    }

    // ---- Caller demand, transport and active guest recovery -----------------------

    @Test
    void callerNeedControlsLegalPayloadKindsInRealGuestCalls() throws Exception {
        withCore(module -> {
            evaluate("""
                    callee: (value) => { value }
                    caller: (value) => { callee(value) }
                    observer: (value) => { context.hasSlot("value"); value }
                    observe: (value) => { observer(value) }
                    """, "i115-need-kinds.protos", module);
            ProtosBytecodeRootNode callee = functionRoot("callee", module);
            int preludeNeed = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            int exactNeed = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            assertFalse(callee.hasCallerNeed(preludeNeed));
            assertFalse(callee.hasCallerNeed(exactNeed));
            assertInteger(11, evaluate("caller(11)\n", "i115-no-need.protos", module));
            var before = callee.callerNeedsStability();
            callee.requestCallerNeed(preludeNeed);
            assertFalse(before.isValid());
            assertInteger(11, evaluate("caller(11)\n", "i115-prelude-need.protos", module));
            ProtosClosureValue template = closure("callee\n", module);
            Object[] transported = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    preludeFree(template), (Object) module.prelude().orElseThrow(), SUPPLIED);
            assertSame(module.prelude().orElseThrow(),
                    ProtosFrameArguments.admittedPreludeOrNull(transported));
            var preludeStable = callee.callerNeedsStability();
            callee.requestCallerNeed(exactNeed);
            assertFalse(preludeStable.isValid());
            assertInteger(11, evaluate("caller(11)\n", "i115-exact-need.protos", module));
            assertInteger(13, evaluate("observe(13)\n", "i115-exact-observe.protos", module));
            ProtosBytecodeRootNode observer =
                    functionRoot("observer", module);

            assertTrue(observer.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE));

            assertFalse(observer.hasCallerNeed(exactNeed),
                    "observing the current context must not require"
                            + " publishing the caller activation");
            var stable = callee.callerNeedsStability();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(11, evaluate("caller(11)\n", "i115-needs-repeat.protos", module));
            }
            assertTrue(callee.hasCallerNeed(preludeNeed));
            assertTrue(callee.hasCallerNeed(exactNeed));
            assertSame(stable, callee.callerNeedsStability());
            assertTrue(stable.isValid());
        });
    }

    @Test
    void callerPreludeNeedPropagatesTransitivelyAndConverges() throws Exception {
        withCore(module -> {
            evaluate("""
                    a: (value) => { b(value) }
                    b: (value) => { c(value) }
                    c: (value) => { d(value) }
                    d: (value) => { value }
                    """, "i115-transitive.protos", module);
            List<ProtosBytecodeRootNode> roots = List.of(functionRoot("a", module),
                    functionRoot("b", module), functionRoot("c", module), functionRoot("d", module));
            int preludeNeed = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            int exactNeed = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            boolean[] preludeBefore = new boolean[4];
            boolean[] exactBefore = new boolean[4];
            for (int i = 0; i < roots.size(); i++) {
                preludeBefore[i] = roots.get(i).hasCallerNeed(preludeNeed);
                exactBefore[i] = roots.get(i).hasCallerNeed(exactNeed);
            }
            assertInteger(17, evaluate("a(17)\n", "i115-transitive-first.protos", module));
            for (int i = 0; i < roots.size(); i++) {
                assertTrue(!preludeBefore[i] || roots.get(i).hasCallerNeed(preludeNeed));
                assertTrue(!exactBefore[i] || roots.get(i).hasCallerNeed(exactNeed));
                preludeBefore[i] = roots.get(i).hasCallerNeed(preludeNeed);
                exactBefore[i] = roots.get(i).hasCallerNeed(exactNeed);
            }
            roots.get(3).requestCallerNeed(preludeNeed);
            assertInteger(17, evaluate("a(17)\n", "i115-transitive-request.protos", module));
            assertTrue(roots.get(3).hasCallerNeed(preludeNeed));
            List<com.oracle.truffle.api.Assumption> stable = new ArrayList<>();
            for (int i = 0; i < roots.size(); i++) {
                assertTrue(!preludeBefore[i] || roots.get(i).hasCallerNeed(preludeNeed));
                assertTrue(!exactBefore[i] || roots.get(i).hasCallerNeed(exactNeed));
                stable.add(roots.get(i).callerNeedsStability());
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(17, evaluate("a(17)\n", "i115-transitive-repeat.protos", module));
            }
            for (int i = 0; i < roots.size(); i++) {
                assertSame(stable.get(i), roots.get(i).callerNeedsStability());
                assertTrue(stable.get(i).isValid());
            }
        });
    }

    /**
     * Integration over real guest calls A → B → C → D: A is a module
     * function with its own prelude; B, C and D are non-capturing Closures
     * (no own prelude) and each of A, B and C fetches the next Closure by a
     * guarded source send (which, unlike a native send such as indexing,
     * does not publish the sender) and ends in an admitted terminal Call1. The callee root each terminal site caches is the root of the
     * target its DirectCallNode invokes, and the needs land on exactly
     * roots that genuinely request an inherited prelude. With the
     * cached H7 method selections, D does not request one, so C has
     * nothing to transport to D and B has nothing to transport to C.
     * Admitted Send0 selection does not require caller publication.
     * A does not request an inherited caller prelude. Once the needs
     * settle, later calls transport the requested Prelude without
     * repeated invalidation or unnecessary caller publication.
     */
    @Test
    void realChainAvoidsUnneededCallerPreludeAndConverges() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeB: () => { (k) => {
                        next: k.toC()
                        next(k)
                    } }
                    makeC: () => { (k) => {
                        next: k.toD()
                        next(k)
                    } }
                    makeD: () => { (k) => { k.identity(7) } }
                    b: makeB()
                    c: makeC()
                    d: makeD()
                    chain: {
                        identity: (value) => { value }
                        toB: () => { b }
                        toC: () => { c }
                        toD: () => { d }
                    }
                    a: (k) => {
                        next: k.toB()
                        next(k)
                    }
                    """, "i115-ref-chain-define.protos", module);
            ProtosBytecodeRootNode rootA = functionRoot("a", module);
            List<ProtosBytecodeRootNode> inherited = new ArrayList<>();
            for (String name : List.of("b", "c", "d")) {
                ProtosClosureValue closure = assertInstanceOf(ProtosClosureValue.class,
                        module.context().readLocalSlot(name).orElseThrow());
                // Owner decision: a non-capturing Closure retains its creator's
                // Prelude, so it never needs its caller to transport one.
                assertSame(module.prelude().orElseThrow(), closure.preludeOrNullForRuntime(),
                        name + ": non-capturing fixture retains its creator's prelude");
                inherited.add(assertInstanceOf(ProtosBytecodeRootNode.class,
                        directTarget(closure).getRootNode()));
            }
            ProtosBytecodeRootNode rootB = inherited.get(0);
            ProtosBytecodeRootNode rootC = inherited.get(1);
            ProtosBytecodeRootNode rootD = inherited.get(2);
            List<ProtosBytecodeRootNode> roots = List.of(rootA, rootB, rootC, rootD);
            java.util.Set<ProtosBytecodeRootNode> distinct =
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            distinct.addAll(roots);
            assertEquals(4, distinct.size(), "four distinct roots");
            for (ProtosBytecodeRootNode root : roots) {
                root.getBytecodeNode().setUncachedThreshold(0);
            }
            int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("a(chain)\n", "i115-ref-chain-warm.protos", module));
            }

            // Each terminal site's cached callee is the root its DirectCallNode invokes.
            assertSame(rootB, tailCallee(rootA));
            assertSame(rootC, tailCallee(rootB));
            assertSame(rootD, tailCallee(rootC));

            /*
             * I115-H7-R3 (RECORDED DIVERGENCE): D's only send is a cached H7
             * GetMethod selection, which reads no caller prelude, so D no
             * longer registers the need (formerly asserted true).
             */
            assertFalse(rootD.hasCallerNeed(need),
                    "D's cached H7 selection reads no inherited prelude");
            assertFalse(rootC.hasCallerNeed(need),
                    "C must not transport a prelude D did not request");
            assertFalse(rootB.hasCallerNeed(need),
                    "B must not transport a prelude C did not request");
            assertFalse(rootA.hasCallerNeed(need), "A owns its prelude");

            List<com.oracle.truffle.api.Assumption> settled = new ArrayList<>();
            for (ProtosBytecodeRootNode root : roots) {
                settled.add(root.callerNeedsStability());
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("a(chain)\n", "i115-ref-chain-again.protos", module));
            }
            for (int i = 0; i < roots.size(); i++) {
                assertSame(settled.get(i), roots.get(i).callerNeedsStability(),
                        "root " + i + ": no repeated invalidation");
                assertTrue(settled.get(i).isValid());
            }
        });
    }

    /**
     * I115-H7-R3: a compact H7 callee that requested nothing from its caller
     * receives a null caller slot from CallBinaryMethod. Neither the caller
     * activation is published nor caller information is requested.
     */
    @Test
    void directMethodCallWithoutCalleeNeedsTransportsNoCaller() throws Exception {
        withCore(module -> {
            evaluate("""
                    holder: { identity: (value) => { value } }
                    sender: (h) => { h.identity(7) }
                    """, "i115-h7r3-no-needs-define.protos", module);
            ProtosObjectValue holder = assertInstanceOf(ProtosObjectValue.class,
                    module.context().readLocalSlot("holder").orElseThrow());
            ProtosClosureValue identity = assertInstanceOf(ProtosClosureValue.class,
                    holder.readLocalSlot("identity").orElseThrow());
            ProtosBytecodeRootNode sender = functionRoot("sender", module);
            ProtosBytecodeRootNode callee = assertInstanceOf(ProtosBytecodeRootNode.class,
                    directTarget(identity).getRootNode());
            // I115: identity is an ordinary root of the single lowering.
            List<String> calleeNames = callee.getBytecodeNode().getInstructionsAsList().stream()
                    .map(ProtosInstructionNames::of)
                    .toList();
            // I115: grouped parameter initialization replaces individual loads.
            assertEquals(1L,
                    calleeNames.stream()
                            .filter(name -> name.startsWith("c.CopySuppliedArguments"))
                            .count(),
                    calleeNames::toString);
            assertTrue(calleeNames.stream()
                            .noneMatch(name -> name.startsWith("c.LoadSuppliedArgument")),
                    calleeNames::toString);
            assertTrue(calleeNames.stream().noneMatch(name -> name.contains("CopyArguments")
                            || name.contains("ReadGlobal")),
                    calleeNames::toString);
            sender.getBytecodeNode().setUncachedThreshold(0);
            callee.getBytecodeNode().setUncachedThreshold(0);

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("sender(holder)\n", "i115-h7r3-no-needs.protos", module));
            }
            assertFalse(callee.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            assertFalse(callee.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertFalse(sender.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                    "the sender never published its own activation");

            Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    identity, (Object) null, SUPPLIED);
            assertEquals(ProtosFrameArguments.HEADER_LENGTH + 1, header.length);
            assertSame(identity, header[0]);
            assertSame(null, header[3]);
            assertSame(SUPPLIED, header[ProtosFrameArguments.SUPPLIED_ARGUMENT_OFFSET]);
            assertSame(SUPPLIED, ProtosFrameArguments.compactSuppliedArgumentOrNull(header, 0));
            assertTrue(ProtosFrameArguments.hasActivation(header));
            assertFalse(ProtosFrameArguments.hasPublishedActivation(header));
            assertSame(SUPPLIED, ProtosNumericValueSupport.guestValue(directTarget(identity).call(header)));
            assertFalse(ProtosFrameArguments.hasPublishedActivation(header));
            assertSame(null, header[3]);
            assertFalse(callee.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            assertFalse(callee.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
        });
    }

    @Test
    void firstUntransportedPreludeReadRegistersTheNeedOnceAndRecovers() throws Exception {
        withCore(module -> {
            evaluate("""
                    first: (value) => { value }
                    caller: (value) => { first(value) }
                    """, "i115-first-prelude.protos", module);
            ProtosBytecodeRootNode root = functionRoot("first", module);
            ProtosClosureValue template = closure("first\n", module);
            int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            assertFalse(root.hasCallerNeed(need));
            var before = root.callerNeedsStability();
            // This is the observed root's own header, never a callee's slot 3.
            Object[] currentFrameArguments = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    preludeFree(template), (Object) null, SUPPLIED);
            assertSame(null, ProtosFunctionCallDispatchers.admittedCallerPrelude(root, currentFrameArguments));
            assertTrue(root.hasCallerNeed(need));
            assertFalse(before.isValid());
            var registered = root.callerNeedsStability();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(19, evaluate("caller(19)\n", "i115-prelude-entry.protos", module));
                assertSame(null,
                        ProtosFunctionCallDispatchers.admittedCallerPrelude(root, currentFrameArguments));
            }
            Object[] transported = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    preludeFree(template), (Object) module.prelude().orElseThrow(), SUPPLIED);
            assertSame(module.prelude().orElseThrow(),
                    ProtosFunctionCallDispatchers.admittedCallerPrelude(root, transported));
            assertSame(registered, root.callerNeedsStability());
            assertTrue(registered.isValid());
            assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertUnpublished(currentFrameArguments);
            assertUnpublished(transported);
        });
    }

    @Test
    void transportedPreludeAnswersWithoutWalkingAndKeepsPrecedence() throws Exception {
        withCore(module -> {
            ProtosClosureValue template = closure("(value) => { value }\n", module);
            ProtosPrelude own = module.prelude().orElseThrow();
            ProtosActivation other = otherPreludeModule();
            ProtosPrelude transported = other.prelude().orElseThrow();
            assertNotSame(own, transported);
            for (Object payload : new Object[] {transported, other}) {
                for (boolean owns : new boolean[] {false, true}) {
                    Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            owns ? ownPrelude(template, own) : preludeFree(template), payload, SUPPLIED);
                    ProtosPrelude expected = owns ? own : transported;
                    assertSame(expected, ProtosFrameArguments.preludeOrNull(header));
                    assertSame(expected, ProtosFrameArguments.admittedPreludeOrNull(header));
                    assertSame(payload, header[3]);
                    assertUnpublished(header);
                }
            }
        });
    }

    /**
     * Detached creator headers expose their available Prelude without
     * publishing an activation or modifying slot 3. Without an active
     * invocation, no missing provenance can be recovered or learned.
     *
     * <p>A published Activation without a Prelude is not constructed here:
     * the existing activation constructor requires the Prelude as a
     * precondition, so its absence is not a missing fallback to implement.
     */
    @Test
    void creatorPreludeUsesAdmittedHeaderWithoutPublishingCaller() throws Exception {
        withCore(module -> {
            ProtosClosureValue template = closure("(value) => { value }\n", module);
            ProtosBytecodeRootNode root =
                    template.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
            boolean preludeNeed = root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
            boolean exactNeed = root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            var stability = root.callerNeedsStability();
            ProtosPrelude own = module.prelude().orElseThrow();
            ProtosActivation other = otherPreludeModule();
            ProtosPrelude transported = other.prelude().orElseThrow();
            assertNotSame(own, transported);

            record Case(ProtosClosureValue callee, Object payload, ProtosPrelude expected) {}
            List<Case> compact = List.of(
                    new Case(ownPrelude(template, own), transported, own),
                    new Case(preludeFree(template), transported, transported),
                    new Case(preludeFree(template), other, transported),
                    new Case(preludeFree(template), null, null));
            for (Case test : compact) {
                Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        test.callee(), test.payload(), SUPPLIED);
                assertSame(test.expected(),
                        ProtosFrameArguments.creatorPreludeForClosureCreation(header));
                assertSame(test.payload(), header[3], "caller slot 3 is not overwritten");
                assertSame(test.callee(), header[0]);
                assertUnpublished(header);
            }

            Object[] published = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    template, (Object) module, SUPPLIED);
            ProtosActivation child = ProtosFrameArguments.activation(published);
            assertSame(child, published[0]);
            assertSame(child.preludeOrNullForRuntime(),
                    ProtosFrameArguments.creatorPreludeForClosureCreation(published));
            assertSame(own, ProtosFrameArguments.creatorPreludeForClosureCreation(published));
            assertSame(module, published[3]);

            assertEquals(preludeNeed, root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            assertEquals(exactNeed, root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertSame(stability, root.callerNeedsStability());
        });
    }

    @Test
    void independentHeadersPublishOnceAndKeepTaskAndReturnHome() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosActivation owner = domainModule(module, domain);
            ProtosTask task = domain.createTask(null, current -> {});
            owner.attachTask(task);
            ProtosDynamicControlState state = owner.dynamicControlState();
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            Object[] first = ProtosFrameArguments.compactDirectClosureCallOne(callee, owner, null, SUPPLIED);
            Object[] second = ProtosFrameArguments.compactDirectClosureCallOne(callee, owner, null, SUPPLIED);
            ProtosActivation firstActivation = ProtosFrameArguments.activation(first);
            assertUnpublished(second);
            ProtosActivation secondActivation = ProtosFrameArguments.activation(second);
            assertNotSame(firstActivation, secondActivation);
            for (Object[] header : List.of(first, second)) {
                ProtosActivation activation = ProtosFrameArguments.activation(header);
                assertSame(activation, ProtosFrameArguments.publishedActivation(header));
                assertSame(owner, header[3]);
                assertSame(owner, ProtosFrameArguments.resolveExactCaller(header[3]));
                assertSame(owner, ProtosFrameArguments.resolveAdmittedCaller(header[3]));
                assertSame(task, ProtosFrameArguments.compactTask(header));
                assertSame(task, ProtosFrameArguments.admittedCompactTask(header));
                assertSame(task, activation.task().orElseThrow());
                assertSame(header[4], activation.returnHome().orElseThrow());
                assertSame(state, activation.dynamicControlStateIfPresent().orElseThrow());
                assertSameProvenance(owner, activation);
            }
        });
    }

    @Test
    void deepRealGuestChainPreservesResultAndStableCallerNeeds() throws Exception {
        withCore(module -> {
            StringBuilder source = new StringBuilder();
            for (int i = 0; i < 64; i++) {
                source.append("hop").append(i).append(": (value) => { hop")
                        .append(i + 1).append("(value) }\n");
            }
            source.append("hop64: (value) => { value }\n");
            evaluate(source.toString(), "i115-deep-source.protos", module);
            int prelude = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            boolean[] previousPrelude = new boolean[65];
            boolean[] previousExact = new boolean[65];
            for (int run = 0; run < 2; run++) {
                assertInteger(37, evaluate("hop0(37)\n", "i115-deep-call.protos", module));
                for (int i = 0; i <= 64; i++) {
                    ProtosBytecodeRootNode root = functionRoot("hop" + i, module);
                    assertTrue(!previousPrelude[i] || root.hasCallerNeed(prelude));
                    assertTrue(!previousExact[i] || root.hasCallerNeed(exact));
                    previousPrelude[i] = root.hasCallerNeed(prelude);
                    previousExact[i] = root.hasCallerNeed(exact);
                }
            }
        });
    }

    @Test
    void illegalCallerPayloadsCannotBeConstructed() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            Object[] self = new Object[1];
            self[0] = self;
            Object[] valid = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    callee, (Object) module, SUPPLIED);
            for (Object invalid : new Object[] {self, valid, new Object[0], new Object(), "invalid"}) {
                assertThrows(IllegalArgumentException.class,
                        () -> ProtosFrameArguments.compactDirectClosureCallOneNoHome(callee, invalid, SUPPLIED));
                assertThrows(IllegalStateException.class,
                        () -> ProtosFrameArguments.resolveExactCaller(invalid));
            }
            assertThrows(IllegalStateException.class, () -> ProtosFrameArguments.resolveExactCaller(null));
            assertThrows(IllegalStateException.class,
                    () -> ProtosFrameArguments.resolveExactCaller(module.prelude().orElseThrow()));
            assertUnpublished(valid);
            assertSame(module, valid[3]);
        });
    }

    @Test
    void terminalSendRegistersTheCallerPreludeNeedOnceAndConverges() throws Exception {
        withCore(module -> {
            evaluate("""
                    receiver: { identity: (value) => { value } }
                    make: () => { (target) => { target.identity(7) } }
                    inner: make()
                    callInner: (target) => { inner(target) }
                    """, "i115-terminal-send.protos", module);
            ProtosClosureValue inner = closure("inner\n", module);
            // Owner decision: the non-capturing Closure retains its creator's Prelude.
            assertSame(module.prelude().orElseThrow(), inner.preludeOrNullForRuntime());
            ProtosBytecodeRootNode root = functionRoot("inner", module);
            root.getBytecodeNode().setUncachedThreshold(0);
            int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            assertFalse(root.hasCallerNeed(need));
            var before = root.callerNeedsStability();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callInner(receiver)\n", "i115-terminal-warm.protos", module));
            }
            assertFalse(root.hasCallerNeed(need));
            assertSame(before, root.callerNeedsStability());
            assertTrue(before.isValid());
            root.requestCallerNeed(need);
            assertTrue(root.hasCallerNeed(need));
            assertFalse(before.isValid());
            var stable = root.callerNeedsStability();
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callInner(receiver)\n", "i115-terminal-repeat.protos", module));
            }
            Object[] header = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                    inner, (Object) module.prelude().orElseThrow(), SUPPLIED);
            assertSame(module.prelude().orElseThrow(), header[3]);
            assertSame(module.prelude().orElseThrow(), ProtosFrameArguments.admittedPreludeOrNull(header));
            assertSame(stable, root.callerNeedsStability());
            assertTrue(stable.isValid());
        });
    }

    /** Registered caller demand preserves the real task suspension and resumed result. */
    @Test
    void transportedCallerSurvivesSuspensionAndResumption() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                ProtosFutureValue wait = new ProtosFutureValue(prelude.futurePrototype(), domain);
                ProtosObjectValue resolved = new ProtosObjectValue(ProtosObjectValue.rootObject());
                module.context().createLocalSlot("wait", wait);
                evaluate("""
                        make: () => { (future) => {
                            result: future.value()
                            result
                        } }
                        callOne: (f, value) => { f(value) }
                        """, "i115-ref-suspend-define.protos", module);
                ProtosClosureValue inner = closure("make()\n", module);
                // Owner decision: a non-capturing Closure retains its creator's
                // Prelude; the registered caller need below still makes the
                // call site transport the caller across the suspension.
                assertSame(prelude, inner.preludeOrNullForRuntime(),
                        "non-capturing fixture retains its creator's prelude");
                ProtosBytecodeRootNode innerRoot = assertInstanceOf(
                        ProtosBytecodeRootNode.class, directTarget(inner).getRootNode());
                innerRoot.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
                enterCachedTier("callOne", module);
                CallTarget top = ProtosLanguageContext.current().parsePublic(
                        Source.newBuilder(ProtosLanguage.ID, "callOne(make(), wait)\n",
                                        "i115-ref-suspend-top.protos")
                                .mimeType(ProtosLanguage.MIME_TYPE)
                                .build());

                ProtosTask task = domain.createTask(
                        null, current -> ProtosBytecodeTaskExecution.execute(current, top, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "really suspended");

                assertTrue(wait.resolve(resolved, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertSame(resolved, task.result().orElseThrow(), "exact resumed result");
            } finally {
                context.leave();
            }
        }
    }

    /**
     * I115-A: one warm call site mixes the three ReturnHome routes inside a
     * Task-owned invocation. The owner's physical home is bound to the Task,
     * shared by its sibling captures, never closed by the captured route,
     * crossed unchanged by the virtual route, and closed only by its owner.
     */
    @Test
    void identityRoutesKeepCapturedHomeTaskAndReturnOwnershipIndependent() throws Exception {
        withCore(module -> {
            List<ProtosReturnHome> observed = new ArrayList<>();
            var expectedTask = new java.util.concurrent.atomic.AtomicReference<ProtosTask>();
            module.context().createLocalSlot("observeHome", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        ProtosReturnHome home = ((ProtosClosureValue) supplied.get(0))
                                .capturedReturnHomeOrNullForRuntime();
                        assertTrue(home.isMaterialized());
                        assertTrue(home.isActive(), "the captured route never closes the owner's home");
                        assertSame(expectedTask.get(), home.ownerTaskForRuntime());
                        observed.add(home);
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    callOne: (f) => { f() }
                    plain: () => { 40 }
                    owner: () => {
                        escape: () => { ^(callOne(plain) + 2) }
                        callOne(() => { observeHome(escape) })
                        callOne(() => { observeHome(escape) })
                        callOne(escape)
                        0
                    }
                    """, "i115a-routes-define.protos", module);
            enterCachedTier("callOne", module);
            ProtosClosureValue owner = closure("owner", module);
            ProtosReturnHome previous = null;
            for (int round = 0; round < 4; round++) {
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current -> {
                    expectedTask.set(current);
                    ProtosBytecodeTaskExecution.executeRequest(
                            current, ProtosCallRequest.taskEntry(owner, current, new Object[0], module));
                });
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertInteger(42, task.result().orElseThrow());
                assertEquals(2, observed.size());
                ProtosReturnHome home = observed.get(0);
                assertSame(home, observed.get(1), "sibling captures share one home identity");
                assertNotSame(previous, home, "each owner invocation has its own home");
                assertFalse(home.isActive(), "the owner closed its home after consuming the return");
                assertSame(null, home.ownerTaskForRuntime(), "closing released the Task");
                previous = home;
            }
        });
    }

    /**
     * I115-A: a Closure dispatched through the captured route suspends while
     * its owner's physical home is live. Suspension neither closes that home
     * nor drops the Task, so after resumption its ^ still reaches the owner.
     */
    @Test
    void capturedRouteSuspensionKeepsTheOwnerHomeForTheResumedReturn() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                ProtosFutureValue wait = new ProtosFutureValue(prelude.futurePrototype(), domain);
                ProtosObjectValue resolved = new ProtosObjectValue(ProtosObjectValue.rootObject());
                module.context().createLocalSlot("wait", wait);
                evaluate("""
                        callOne: (f, value) => { f(value) }
                        owner: (future) => {
                            callOne((ignored) => {
                                result: future.value()
                                ^result
                            }, 0)
                            0
                        }
                        """, "i115a-captured-suspend-define.protos", module);
                enterCachedTier("callOne", module);
                CallTarget top = ProtosLanguageContext.current().parsePublic(
                        Source.newBuilder(ProtosLanguage.ID, "owner(wait)\n",
                                        "i115a-captured-suspend-top.protos")
                                .mimeType(ProtosLanguage.MIME_TYPE)
                                .build());

                ProtosTask task = domain.createTask(
                        null, current -> ProtosBytecodeTaskExecution.execute(current, top, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "really suspended");

                assertTrue(wait.resolve(resolved, module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(), () -> "failure=" + task.failure());
                assertSame(resolved, task.result().orElseThrow(),
                        "the resumed ^ reached the still-active owner home");
            } finally {
                context.leave();
            }
        }
    }

    /**
     * Past the identity cache, one CallUnaryMethod site admits distinct
     * Closures of one definition through their shared prepared target. Each
     * captures the home of a different owner invocation: the home travels
     * with its exact identity, its ^ reaches only that owner, the owner alone
     * closes it, and the Task stays the owner's.
     */
    @Test
    void sharedTargetClosuresKeepTheirOwnCapturedHomes() throws Exception {
        withCore(module -> {
            List<ProtosReturnHome> observed = new ArrayList<>();
            var expectedTask = new java.util.concurrent.atomic.AtomicReference<ProtosTask>();
            module.context().createLocalSlot("observeSharedHome", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        ProtosReturnHome home = ((ProtosClosureValue) supplied.get(0))
                                .capturedReturnHomeOrNullForRuntime();
                        assertTrue(home.isMaterialized());
                        assertTrue(home.isActive());
                        assertSame(expectedTask.get(), home.ownerTaskForRuntime());
                        observed.add(home);
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    callOne: (f, value) => { f(value) }
                    owner: (seed) => {
                        escape: (value) => { ^(seed + value) }
                        observeSharedHome(escape)
                        callOne(escape, 1)
                        0
                    }
                    """, "i115b-shared-homes-define.protos", module);
            enterCachedTier("callOne", module);
            RootCallTarget shared = null;
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                ProtosClosureValue owner = closure("owner", module);
                long seed = round * 10L;
                ProtosTask task = module.executionDomain().createTask(null, current -> {
                    expectedTask.set(current);
                    ProtosBytecodeTaskExecution.executeRequest(
                            current, ProtosCallRequest.taskEntry(
                                    owner, current, new Object[] {seed}, module));
                });
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(), () -> "failure=" + task.failure());
                assertInteger(seed + 1, task.result().orElseThrow());
                assertEquals(round + 1, observed.size());
                ProtosReturnHome home = observed.get(round);
                for (int earlier = 0; earlier < round; earlier++) {
                    assertNotSame(observed.get(earlier), home, "each owner has its own home");
                }
                assertFalse(home.isActive(), "only the owner closed its home");
                assertSame(null, home.ownerTaskForRuntime(), "closing released the Task");
            }
            String site = functionRoot("callOne", module).getBytecodeNode()
                    .getInstructionsAsList().stream()
                    .map(com.oracle.truffle.api.bytecode.Instruction::getName)
                    .filter(name -> name.startsWith("c.CallUnaryMethod"))
                    .findFirst().orElseThrow();
            assertEquals("c.CallUnaryMethod$CallPreparedTarget", site);
        });
    }

    /**
     * Shared-target Closures of an unproven root really suspend through the
     * captured route. Two owners are suspended at once and resumed in reverse
     * order: each sealed continuation returns through its own owner's home.
     */
    @Test
    void sharedTargetSuspensionKeepsEachOwnerHome() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                evaluate("""
                        callOne: (f, value) => { f(value) }
                        owner: (future) => {
                            callOne((ignored) => {
                                result: future.value()
                                ^result
                            }, 0)
                            0
                        }
                        """, "i115b-shared-suspend-define.protos", module);
                enterCachedTier("callOne", module);
                ProtosClosureValue owner = closure("owner", module);
                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    ProtosFutureValue first = new ProtosFutureValue(prelude.futurePrototype(), domain);
                    ProtosFutureValue second = new ProtosFutureValue(prelude.futurePrototype(), domain);
                    ProtosTask taskA = suspendedOwner(domain, module, owner, first);
                    ProtosTask taskB = suspendedOwner(domain, module, owner, second);
                    ProtosObjectValue resolvedA = new ProtosObjectValue(ProtosObjectValue.rootObject());
                    ProtosObjectValue resolvedB = new ProtosObjectValue(ProtosObjectValue.rootObject());

                    assertTrue(second.resolve(resolvedB, module));
                    assertTrue(domain.dispatchOne());
                    assertEquals(ProtosTask.State.COMPLETED, taskB.state(), () -> "failure=" + taskB.failure());
                    assertEquals(ProtosTask.State.SUSPENDED, taskA.state());
                    assertSame(resolvedB, taskB.result().orElseThrow());

                    assertTrue(first.resolve(resolvedA, module));
                    assertTrue(domain.dispatchOne());
                    assertEquals(ProtosTask.State.COMPLETED, taskA.state(), () -> "failure=" + taskA.failure());
                    assertSame(resolvedA, taskA.result().orElseThrow());
                }
            } finally {
                context.leave();
            }
        }
    }


    @Test
    void perf049IndirectSuspensionKeepsEachCapturedReturnHome() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(),
                                null,
                                prelude.newExecutionContext(),
                                domain);

                StringBuilder definitions = new StringBuilder("""
                        callOne: (f, value) => { f(value) }
                        owner: (future) => {
                            callOne((ignored) => {
                                result: future.value()
                                ^result
                            }, 0)
                            0
                        }
                        """);

                for (int index = 0; index < PAST_CACHE_LIMITS; index++) {
                    definitions.append("warm")
                            .append(index)
                            .append(": (value) => { value + ")
                            .append(index)
                            .append(" }\n");
                }

                evaluate(
                        definitions.toString(),
                        "perf049-indirect-suspend-define.protos",
                        module);
                enterCachedTier("callOne", module);

                for (int round = 0; round < 2; round++) {
                    for (int index = 0; index < PAST_CACHE_LIMITS; index++) {
                        assertInteger(
                                index + 10L,
                                evaluate(
                                        "callOne(warm" + index + ", 10)\n",
                                        "perf049-indirect-suspend-warm.protos",
                                        module));
                    }
                }

                ProtosBytecodeRootNode dispatcher =
                        functionRoot("callOne", module);
                assertTrue(
                        hasIndirectEntry(dispatcher, "CallUnaryMethod"),
                        "the suspension fixture must enter the indirect route");

                ProtosClosureValue owner = closure("owner", module);

                ProtosFutureValue first =
                        new ProtosFutureValue(prelude.futurePrototype(), domain);
                ProtosFutureValue second =
                        new ProtosFutureValue(prelude.futurePrototype(), domain);

                ProtosTask taskA =
                        suspendedOwner(domain, module, owner, first);
                ProtosTask taskB =
                        suspendedOwner(domain, module, owner, second);

                assertEquals(ProtosTask.State.SUSPENDED, taskA.state());
                assertEquals(ProtosTask.State.SUSPENDED, taskB.state());
                assertTrue(hasIndirectEntry(dispatcher, "CallUnaryMethod"));

                ProtosObjectValue resolvedA =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue resolvedB =
                        new ProtosObjectValue(ProtosObjectValue.rootObject());

                assertTrue(second.resolve(resolvedB, module));
                assertTrue(domain.dispatchOne());
                assertEquals(
                        ProtosTask.State.COMPLETED,
                        taskB.state(),
                        () -> "failure=" + taskB.failure());
                assertSame(resolvedB, taskB.result().orElseThrow());
                assertEquals(ProtosTask.State.SUSPENDED, taskA.state());

                assertTrue(first.resolve(resolvedA, module));
                assertTrue(domain.dispatchOne());
                assertEquals(
                        ProtosTask.State.COMPLETED,
                        taskA.state(),
                        () -> "failure=" + taskA.failure());
                assertSame(resolvedA, taskA.result().orElseThrow());

                assertTrue(hasIndirectEntry(dispatcher, "CallUnaryMethod"));
                assertInteger(
                        17,
                        evaluate(
                                "callOne(warm7, 10)\n",
                                "perf049-indirect-suspend-recovered.protos",
                                module));
            } finally {
                context.leave();
            }
        }
    }

    private static ProtosTask suspendedOwner(
            ProtosActorExecutionDomain domain,
            ProtosActivation module,
            ProtosClosureValue owner,
            ProtosFutureValue future) {
        ProtosTask task = domain.createTask(
                null,
                current -> ProtosBytecodeTaskExecution.executeRequest(
                        current,
                        ProtosCallRequest.taskEntry(
                                owner, current, new Object[] {future}, module)));
        assertTrue(domain.dispatchOne());
        assertEquals(ProtosTask.State.SUSPENDED, task.state(), "really suspended");
        return task;
    }

    /** Caller needs belong to one Context's root: registering in one leaves the other unchanged. */
    @Test
    void callerNeedsAreIsolatedBetweenContexts() throws Exception {
        String define = "make: () => { (value) => { value } }\n";
        try (Harness first = new Harness(false, null);
                Harness second = new Harness(false, null)) {
            ModuleAction<ProtosBytecodeRootNode> innerRoot = module -> {
                evaluate(define, "i115-ref-context-define.protos", module);
                return assertInstanceOf(ProtosBytecodeRootNode.class,
                        directTarget(closure("make()\n", module)).getRootNode());
            };
            ProtosBytecodeRootNode firstRoot = first.call(innerRoot);
            ProtosBytecodeRootNode secondRoot = second.call(innerRoot);
            assertNotSame(firstRoot, secondRoot);
            int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
            com.oracle.truffle.api.Assumption secondBefore = secondRoot.callerNeedsStability();
            boolean secondNeeded = secondRoot.hasCallerNeed(need);

            first.call(module -> {
                firstRoot.requestCallerNeed(need);
                return null;
            });
            assertTrue(firstRoot.hasCallerNeed(need));
            assertSame(secondBefore, secondRoot.callerNeedsStability());
            assertEquals(secondNeeded, secondRoot.hasCallerNeed(need));
        }
    }

    // ---- I115. Captured reads after the activation is published ---------------------

    /**
     * A captured read in a root whose activation was published (here by
     * {@code context}) keeps reading the owner frame, and abandons its
     * selection once the owner binding is removed and reads the recreated
     * binding of the same owner afterwards (D179 C0).
     */
    /**
     * D179: a captured binding of an observed Context is that Context's slot.
     * Removing it through the Context removes the binding the reader shares,
     * and recreating it is observed by the reader (the former experimental
     * divergence, where the cell stayed independent, is closed).
     */
    @Test
    void capturedCellFollowsTheObservedContextBinding()
            throws Exception {
        withCore(module -> {
            evaluate("""
                    make: (seed) => {
                        owner: context
                        middle: (unused) => {
                            (v) => {
                                context.hasSlot("v")
                                seed + v
                            }
                        }
                        reader: middle(0)
                        [reader, () => { owner.removeSlot("seed") }, () => { owner.seed: 30 }, owner]
                    }
                    pair: make(10)
                    read: pair[0]
                    drop: pair[1]
                    recreate: pair[2]
                    publishedOwner: pair[3]
                    """, "i115-captured-define.protos", module);

            ProtosClosureValue read = assertInstanceOf(
                    ProtosClosureValue.class,
                    module.context().readLocalSlot("read").orElseThrow());

            ProtosObjectValue publishedOwner = assertInstanceOf(
                    ProtosObjectValue.class,
                    module.context().readLocalSlot("publishedOwner").orElseThrow());

            read.executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting()
                    .getBytecodeNode().setUncachedThreshold(0);

            // `make` observes its Context (`owner: context`), so its binding
            // `seed` is a slot of that observed Context in guest terms; the
            // reader keeps sharing the same binding through its cell.
            assertTrue(publishedOwner.hasLocalSlot("seed"),
                    "an observed Context exposes its bindings");

            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(10 + i,
                        evaluate("read(" + i + ")\n",
                                "i115-captured-read.protos", module));
            }

            // Guest terms: the observed owner Context exposes `seed`, so
            // removing it removes the binding the reader shares; the reader
            // then finds no `seed` and signals the lookup failure.
            evaluate("drop()\n", "i115-captured-drop.protos", module);
            assertFalse(publishedOwner.hasLocalSlot("seed"));
            assertThrows(
                    com.guillermomolina.protos.runtime.ProtosSignalException.class,
                    () -> evaluate("read(1)\n", "i115-captured-after-drop.protos", module));

            // Recreating the slot recreates that same binding for the reader.
            evaluate("recreate()\n", "i115-captured-recreate.protos", module);
            assertTrue(publishedOwner.hasLocalSlot("seed"));
            assertInteger(30,
                    publishedOwner.readLocalSlot("seed").orElseThrow());
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(30 + i,
                        evaluate("read(" + i + ")\n",
                                "i115-captured-again.protos", module));
            }
        });
    }

    /**
     * The first invocation of a source Closure without its own Prelude
     * inherits the observing caller's actual Prelude through B5[3], before
     * its effective root has registered any caller need and without an
     * older physical caller frame to walk. Direct and indirect dispatch
     * transport the same authority, and nothing is published.
     */
    @Test
    void realCallerProvenanceChainLearnsWithoutManualRequests() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeB: () => { (k) => {
                        next: k.toC()
                        next(k)
                    } }
                    makeC: () => { (k) => {
                        next: k.toD()
                        next(k)
                    } }
                    makeD: () => { (k) => {
                        context.hasSlot("k")
                        7
                    } }
                    b: makeB()
                    c: makeC()
                    d: makeD()
                    chain: {
                        toB: () => { b }
                        toC: () => { c }
                        toD: () => { d }
                    }
                    a: (k) => {
                        next: k.toB()
                        next(k)
                    }
                    """, "plat084-exact-chain.protos", module);

            List<ProtosBytecodeRootNode> roots = List.of(
                    functionRoot("a", module),
                    functionRoot("b", module),
                    functionRoot("c", module),
                    functionRoot("d", module));

            int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;
            int provenance = ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE;
            int prelude = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;

            List<com.oracle.truffle.api.Assumption> initial =
                    new ArrayList<>();

            for (ProtosBytecodeRootNode root : roots) {
                root.getBytecodeNode().setUncachedThreshold(0);
                assertFalse(root.hasCallerNeed(exact));
                assertFalse(root.hasCallerNeed(provenance));
                assertFalse(root.hasCallerNeed(prelude));
                initial.add(root.callerNeedsStability());
            }

            assertInteger(7, evaluate(
                    "a(chain)\n",
                    "plat084-exact-chain-call.protos", module));

            for (int i = 1; i < roots.size(); i++) {
                assertTrue(roots.get(i).hasCallerNeed(provenance),
                        "missing caller provenance demand at root " + i);

                assertFalse(roots.get(i).hasCallerNeed(exact),
                        "provenance must not require exact caller publication at root " + i);
                assertFalse(initial.get(i).isValid(),
                        "new demand must invalidate root " + i);
            }

            List<com.oracle.truffle.api.Assumption> settled =
                    new ArrayList<>();

            for (ProtosBytecodeRootNode root : roots) {
                assertFalse(root.hasCallerNeed(prelude),
                        "own Prelude must not introduce inherited demand");
                settled.add(root.callerNeedsStability());
            }

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertInteger(7, evaluate(
                        "a(chain)\n",
                        "plat084-exact-chain-call.protos", module));

                for (int i = 0; i < roots.size(); i++) {
                    assertSame(settled.get(i),
                            roots.get(i).callerNeedsStability(),
                            "root " + i + " must converge");

                    assertTrue(settled.get(i).isValid());
                    assertFalse(roots.get(i).hasCallerNeed(prelude));
                    assertFalse(roots.get(i).hasCallerNeed(exact));

                    if (i > 0) {
                        assertTrue(roots.get(i).hasCallerNeed(provenance));
                    }
                }
            }
        });
    }

    @Test
    void preludeFreePrimitiveSelectionUsesActualTransportInBothTiers()
            throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();

            evaluate("""
                    invoke: (f, value) => { f(value) }
                    """, "plat084-tier-invoke.protos", module);

            for (boolean cached : new boolean[] {false, true}) {
                int limit = cached ? 43 : 42;

                ProtosClosureValue callee = executablePreludeFree(
                        closure("(x) => { x < " + limit + " }", module));

                RootCallTarget target = directTarget(callee);

                ProtosBytecodeRootNode root = assertInstanceOf(
                        ProtosBytecodeRootNode.class, target.getRootNode());

                root.getBytecodeNode().setUncachedThreshold(
                        cached ? 0 : Integer.MAX_VALUE);

                var expectedTier = cached
                        ? com.oracle.truffle.api.bytecode.BytecodeTier.CACHED
                        : com.oracle.truffle.api.bytecode.BytecodeTier.UNCACHED;

                String name = cached
                        ? "phaseBCachedLeaf" : "phaseBUncachedLeaf";

                module.context().createLocalSlot(name, callee);

                assertNull(callee.preludeOrNullForRuntime());

                int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
                int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));

                var initial = root.callerNeedsStability();

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    assertEquals(Boolean.TRUE,
                            ProtosNumericValueSupport.guestValue(
                                    evaluate("invoke(" + name + ", 41)\n",
                                            "plat084-tier-guest-" + name + ".protos",
                                            module)));

                    assertEquals(expectedTier,
                            root.getBytecodeNode().getTier());

                    assertFalse(root.hasCallerNeed(need));
                    assertFalse(root.hasCallerNeed(exact));
                    assertSame(initial, root.callerNeedsStability());
                    assertTrue(initial.isValid());
                }

                Object[] header =
                        ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                callee, (Object) prelude, 41L);

                var frame = com.oracle.truffle.api.Truffle.getRuntime()
                        .createVirtualFrame(
                                header,
                                root.getFrameDescriptor());

                var uncached = ProtosNumericSelectionNodeGen.getUncached();

                assertFalse(uncached.isAdoptable());
                assertTrue(uncached.execute(frame, "<", 41L));
                assertUnpublished(header);
                assertSame(prelude, header[3]);

                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));
                assertSame(initial, root.callerNeedsStability());
            }
        });
    }

    @Test
    void coldPreludeRecoveryLearnsOnTheExecutingRootInBothTiers()
            throws Exception {
        boolean verifyCompilation =
                Boolean.getBoolean("protos.plat084.splitCompilation");

        withSplitCompilationCore(verifyCompilation, module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();

            for (boolean cached : new boolean[] {false, true}) {
                int limit = cached ? 45 : 44;

                ProtosClosureValue callee = executablePreludeFree(
                        closure("(x) => { x < " + limit + " }", module));

                RootCallTarget originalTarget = directTarget(callee);

                ProtosBytecodeRootNode original = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        originalTarget.getRootNode());

                var firstCall =
                        com.oracle.truffle.api.nodes.DirectCallNode.create(
                                originalTarget);

                var secondCall =
                        com.oracle.truffle.api.nodes.DirectCallNode.create(
                                originalTarget);

                assertTrue(firstCall.isCallTargetCloningAllowed());
                assertTrue(secondCall.isCallTargetCloningAllowed());

                firstCall.cloneCallTarget();
                secondCall.cloneCallTarget();

                RootCallTarget target = assertInstanceOf(
                        RootCallTarget.class, firstCall.getClonedCallTarget());

                ProtosBytecodeRootNode root = assertInstanceOf(
                        ProtosBytecodeRootNode.class, target.getRootNode());

                ProtosBytecodeRootNode other = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        secondCall.getCurrentRootNode());

                assertNotSame(original, root);
                assertNotSame(other, root);

                root.getBytecodeNode().setUncachedThreshold(
                        cached ? 0 : Integer.MAX_VALUE);

                var expectedTier = cached
                        ? com.oracle.truffle.api.bytecode.BytecodeTier.CACHED
                        : com.oracle.truffle.api.bytecode.BytecodeTier.UNCACHED;

                int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
                int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

                var initial = root.callerNeedsStability();
                var originalStable = original.callerNeedsStability();
                var otherStable = other.callerNeedsStability();

                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));

                var transported = ProtosDispatchTestSupport.direct(
                        callee, prelude, 41L);

                var warm = new ProtosDispatchTestSupport.DirectEntry(
                        target, transported.targetArguments());

                assertEquals(Boolean.TRUE, ProtosDispatchTestSupport.enter(warm));
                assertUnpublished(warm.targetArguments());

                assertEquals(expectedTier, root.getBytecodeNode().getTier());
                assertSame(initial, root.callerNeedsStability());

                if (cached && verifyCompilation) {
                    compileSplitCaller(target);
                }

                /*
                 * Low-level cold-recovery oracle, not a claim that the
                 * ordinary guest dispatcher omits an inherited Prelude.
                 * The source target is entered under a real guest invocation
                 * using the standard test B5 constructor.
                 */
                String probe = cached
                        ? "phaseBRecoverCached" : "phaseBRecoverUncached";

                module.context().createLocalSlot(
                        probe,
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    assertSame(prelude,
                                            activation.preludeOrNullForRuntime());

                                    var cold =
                                            ProtosDispatchTestSupport.direct(
                                                    callee, null, 41L);

                                    var entry =
                                            new ProtosDispatchTestSupport.DirectEntry(
                                                    target, cold.targetArguments());

                                    assertNull(entry.targetArguments()[3]);

                                    Object result =
                                            ProtosDispatchTestSupport.enter(entry);

                                    assertEquals(Boolean.TRUE, result);
                                    assertUnpublished(entry.targetArguments());

                                    return result;
                                }));

                assertEquals(Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                evaluate(probe + "()\n",
                                        "plat084-cold-" + probe + ".protos",
                                        module)));

                assertEquals(expectedTier, root.getBytecodeNode().getTier());

                assertTrue(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));
                assertFalse(initial.isValid());

                var settled = root.callerNeedsStability();

                assertNotSame(initial, settled);
                assertTrue(settled.isValid());

                assertFalse(original.hasCallerNeed(need));
                assertFalse(other.hasCallerNeed(need));
                assertSame(originalStable, original.callerNeedsStability());
                assertSame(otherStable, other.callerNeedsStability());

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    var next = ProtosDispatchTestSupport.direct(
                            callee, prelude, 41L);

                    var entry = new ProtosDispatchTestSupport.DirectEntry(
                            target, next.targetArguments());

                    assertEquals(Boolean.TRUE,
                            ProtosDispatchTestSupport.enter(entry));

                    assertUnpublished(entry.targetArguments());

                    assertSame(settled, root.callerNeedsStability());
                    assertTrue(settled.isValid());
                    assertFalse(root.hasCallerNeed(exact));
                }
            }
        });
    }

    @Test
    void escapedClosureRetainsRecoveredCreatorPreludeInBothTiers()
            throws Exception {
        boolean verifyCompilation =
                Boolean.getBoolean("protos.plat084.splitCompilation");

        withSplitCompilationCore(verifyCompilation, module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();

            ProtosPrelude foreignPrelude =
                    otherPreludeModule().prelude().orElseThrow();

            assertNotSame(prelude, foreignPrelude);

            for (boolean cached : new boolean[] {false, true}) {
                ProtosClosureValue creator = executablePreludeFree(
                        closure("(x) => { (y) => { y } }", module));

                RootCallTarget originalTarget = directTarget(creator);

                ProtosBytecodeRootNode original = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        originalTarget.getRootNode());

                var callNode =
                        com.oracle.truffle.api.nodes.DirectCallNode.create(
                                originalTarget);

                assertTrue(callNode.isCallTargetCloningAllowed());
                callNode.cloneCallTarget();

                RootCallTarget target = assertInstanceOf(
                        RootCallTarget.class,
                        callNode.getClonedCallTarget());

                ProtosBytecodeRootNode root = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        target.getRootNode());

                assertNotSame(original, root);
                assertNull(creator.preludeOrNullForRuntime());

                root.getBytecodeNode().setUncachedThreshold(
                        cached ? 0 : Integer.MAX_VALUE);

                var expectedTier = cached
                        ? com.oracle.truffle.api.bytecode.BytecodeTier.CACHED
                        : com.oracle.truffle.api.bytecode.BytecodeTier.UNCACHED;

                int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
                int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

                var initial = root.callerNeedsStability();
                var originalStable = original.callerNeedsStability();

                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));

                var transported = ProtosDispatchTestSupport.direct(
                        creator, prelude, 41L);

                var warm = new ProtosDispatchTestSupport.DirectEntry(
                        target, transported.targetArguments());

                ProtosClosureValue warmClosure = assertInstanceOf(
                        ProtosClosureValue.class,
                        ProtosDispatchTestSupport.enter(warm));

                assertSame(prelude, warmClosure.preludeOrNullForRuntime());
                assertUnpublished(warm.targetArguments());
                assertSame(prelude, warm.targetArguments()[3]);

                assertEquals(expectedTier, root.getBytecodeNode().getTier());
                assertSame(initial, root.callerNeedsStability());
                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));

                if (cached && verifyCompilation) {
                    compileSplitCaller(target);
                }

                String probe = cached
                        ? "phaseCCreatorCached"
                        : "phaseCCreatorUncached";

                List<ProtosClosureValue> escaped = new ArrayList<>();

                module.context().createLocalSlot(
                        probe,
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    assertSame(
                                            prelude,
                                            activation.preludeOrNullForRuntime());

                                    var cold =
                                            ProtosDispatchTestSupport.direct(
                                                    creator, null, 41L);

                                    var entry =
                                            new ProtosDispatchTestSupport.DirectEntry(
                                                    target,
                                                    cold.targetArguments());

                                    assertNull(entry.targetArguments()[3]);

                                    ProtosClosureValue result = assertInstanceOf(
                                            ProtosClosureValue.class,
                                            ProtosDispatchTestSupport.enter(entry));

                                    assertSame(
                                            prelude,
                                            result.preludeOrNullForRuntime());

                                    assertUnpublished(entry.targetArguments());
                                    assertNull(entry.targetArguments()[3]);

                                    escaped.add(result);
                                    return Boolean.TRUE;
                                }));

                assertEquals(
                        Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                evaluate(
                                        probe + "()\n",
                                        "plat084-creator-" + probe + ".protos",
                                        module)));

                assertEquals(1, escaped.size());

                ProtosClosureValue recoveredClosure = escaped.get(0);

                assertNotSame(warmClosure, recoveredClosure);
                assertSame(prelude, recoveredClosure.preludeOrNullForRuntime());

                assertTrue(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));
                assertFalse(initial.isValid());

                var settled = root.callerNeedsStability();

                assertNotSame(initial, settled);
                assertTrue(settled.isValid());

                assertFalse(original.hasCallerNeed(need));
                assertSame(originalStable, original.callerNeedsStability());

                if (cached && verifyCompilation) {
                    var next = ProtosDispatchTestSupport.direct(
                            creator, prelude, 41L);

                    var entry = new ProtosDispatchTestSupport.DirectEntry(
                            target, next.targetArguments());

                    assertInstanceOf(
                            ProtosClosureValue.class,
                            ProtosDispatchTestSupport.enter(entry));

                    compileSplitCaller(target);
                }

                ProtosClosureValue callerClosure = ownPrelude(
                        closure("() => 0", module), prelude);

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    Object[] callerArguments =
                            ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                    callerClosure, (Object) null, SUPPLIED);

                    var frame = com.oracle.truffle.api.Truffle.getRuntime()
                            .createVirtualFrame(
                                    callerArguments,
                                    com.oracle.truffle.api.frame.FrameDescriptor
                                            .newBuilder().build());

                    Object[] arguments =
                            ProtosFrameArguments.functionCallArguments(
                                    new Object[] {41L});

                    ProtosClosureValue result = assertInstanceOf(
                            ProtosClosureValue.class,
                            ProtosFunctionCallDispatchersFactory
                                    .FunctionDirectInvokeNodeGen.getUncached()
                                    .execute(
                                            frame,
                                            null,
                                            callNode,
                                            original,
                                            creator,
                                            arguments,
                                            null));

                    assertSame(prelude, result.preludeOrNullForRuntime());
                    assertUnpublished(arguments);
                    assertUnpublished(callerArguments);
                    assertSame(prelude, arguments[3]);
                    assertSame(root, callNode.getCurrentRootNode());
                    assertSame(settled, root.callerNeedsStability());
                    assertTrue(settled.isValid());
                    assertFalse(root.hasCallerNeed(exact));
                }

                if (cached && verifyCompilation) {
                    var validLastTier =
                            target.getClass().getMethod("isValidLastTier");
                    validLastTier.setAccessible(true);

                    assertEquals(
                            Boolean.TRUE,
                            validLastTier.invoke(target),
                            "stable transported calls preserve installed compilation");
                }

                // Both Closures have escaped the creating invocation.
                // A different caller must not replace their own Prelude.
                ProtosClosureValue foreignCaller = ownPrelude(
                        closure("() => 0", module), foreignPrelude);

                for (ProtosClosureValue child :
                        List.of(warmClosure, recoveredClosure)) {

                    RootCallTarget childTarget = directTarget(child);

                    ProtosBytecodeRootNode childRoot = assertInstanceOf(
                            ProtosBytecodeRootNode.class,
                            childTarget.getRootNode());

                    Object[] callerArguments =
                            ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                    foreignCaller, (Object) null, SUPPLIED);

                    var frame = com.oracle.truffle.api.Truffle.getRuntime()
                            .createVirtualFrame(
                                    callerArguments,
                                    com.oracle.truffle.api.frame.FrameDescriptor
                                            .newBuilder().build());

                    Object[] arguments =
                            ProtosFrameArguments.functionCallArguments(
                                    new Object[] {43L});

                    Object outcome =
                            ProtosFunctionCallDispatchersFactory
                                    .FunctionDirectInvokeNodeGen.getUncached()
                                    .execute(
                                            frame,
                                            null,
                                            com.oracle.truffle.api.nodes.DirectCallNode
                                                    .create(childTarget),
                                            childRoot,
                                            child,
                                            arguments,
                                            null);

                    assertInteger(43, outcome);
                    assertSame(prelude, child.preludeOrNullForRuntime());
                    assertNull(arguments[3]);
                    assertUnpublished(callerArguments);
                }
            }
        });
    }

    @Test
    void capturingClosuresRetainInheritedCreatorPreludeAfterEscape()
            throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();

            ProtosClosureValue creator = executablePreludeFree(
                    closure("(x) => { (y) => { x + y } }", module));

            assertNull(creator.preludeOrNullForRuntime());

            module.context().createLocalSlot(
                    "phaseCCapturingCreator", creator);

            ProtosClosureValue first = assertInstanceOf(
                    ProtosClosureValue.class,
                    evaluate(
                            "phaseCCapturingCreator(41)\n",
                            "plat084-capture-first.protos",
                            module));

            ProtosClosureValue second = assertInstanceOf(
                    ProtosClosureValue.class,
                    evaluate(
                            "phaseCCapturingCreator(100)\n",
                            "plat084-capture-second.protos",
                            module));

            assertNotSame(first, second);

            assertSame(prelude, first.preludeOrNullForRuntime());
            assertSame(prelude, second.preludeOrNullForRuntime());

            module.context().createLocalSlot("phaseCEscapedFirst", first);
            module.context().createLocalSlot("phaseCEscapedSecond", second);

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertInteger(
                        42,
                        evaluate(
                                "phaseCEscapedFirst(1)\n",
                                "plat084-escaped-first.protos",
                                module));

                assertInteger(
                        102,
                        evaluate(
                                "phaseCEscapedSecond(2)\n",
                                "plat084-escaped-second.protos",
                                module));

                assertSame(prelude, first.preludeOrNullForRuntime());
                assertSame(prelude, second.preludeOrNullForRuntime());
            }
        });
    }

    @Test
    void restBindingRecoversTheOwningPreludeInBothTiers()
            throws Exception {
        boolean verifyCompilation =
                Boolean.getBoolean("protos.plat084.splitCompilation");

        withSplitCompilationCore(verifyCompilation, module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();

            for (boolean cached : new boolean[] {false, true}) {
                ProtosClosureValue callee = executablePreludeFree(
                        closure("(first, ...rest) => { rest }", module));

                RootCallTarget originalTarget = directTarget(callee);

                ProtosBytecodeRootNode original = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        originalTarget.getRootNode());

                var callNode =
                        com.oracle.truffle.api.nodes.DirectCallNode.create(
                                originalTarget);

                assertTrue(callNode.isCallTargetCloningAllowed());
                callNode.cloneCallTarget();

                RootCallTarget target = assertInstanceOf(
                        RootCallTarget.class,
                        callNode.getClonedCallTarget());

                ProtosBytecodeRootNode root = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        target.getRootNode());

                var siblingCall =
                        com.oracle.truffle.api.nodes.DirectCallNode.create(
                                originalTarget);

                assertTrue(siblingCall.isCallTargetCloningAllowed());
                siblingCall.cloneCallTarget();

                ProtosBytecodeRootNode sibling = assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        siblingCall.getCurrentRootNode());

                assertNotSame(original, root);
                assertNotSame(original, sibling);
                assertNotSame(root, sibling);

                assertNull(callee.preludeOrNullForRuntime());

                root.getBytecodeNode().setUncachedThreshold(
                        cached ? 0 : Integer.MAX_VALUE);

                var expectedTier = cached
                        ? com.oracle.truffle.api.bytecode.BytecodeTier.CACHED
                        : com.oracle.truffle.api.bytecode.BytecodeTier.UNCACHED;

                int need = ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE;
                int exact = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

                var initial = root.callerNeedsStability();
                var originalStable = original.callerNeedsStability();
                var siblingStable = sibling.callerNeedsStability();

                boolean originalPreludeNeed = original.hasCallerNeed(need);
                boolean originalExactNeed = original.hasCallerNeed(exact);

                assertTrue(originalStable.isValid());
                assertTrue(siblingStable.isValid());

                assertFalse(sibling.hasCallerNeed(need));
                assertFalse(sibling.hasCallerNeed(exact));

                assertFalse(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));

                var transported = ProtosDispatchTestSupport.direct(
                        callee, prelude, 1L, 2L, 3L);

                var warm = new ProtosDispatchTestSupport.DirectEntry(
                        target, transported.targetArguments());

                var warmArray = assertInstanceOf(
                        com.guillermomolina.protos.runtime.ProtosArrayValue.class,
                        ProtosDispatchTestSupport.enter(warm));

                assertSame(
                        prelude.arrayPrototype(),
                        warmArray.parent().orElseThrow());

                assertTrue(warmArray.isFrozen());
                assertEquals(2, warmArray.indexedSnapshot().size());
                assertInteger(2, warmArray.indexedSnapshot().get(0));
                assertInteger(3, warmArray.indexedSnapshot().get(1));

                assertUnpublished(warm.targetArguments());
                assertEquals(expectedTier, root.getBytecodeNode().getTier());
                assertSame(initial, root.callerNeedsStability());

                if (cached && verifyCompilation) {
                    compileSplitCaller(target);
                }

                String probe = cached
                        ? "phaseCRestCached"
                        : "phaseCRestUncached";

                module.context().createLocalSlot(
                        probe,
                        ProtosClosureValue.externalClosure(
                                (activation, supplied) -> {
                                    assertSame(
                                            prelude,
                                            activation.preludeOrNullForRuntime());

                                    var cold =
                                            ProtosDispatchTestSupport.direct(
                                                    callee, null, 10L, 20L, 30L);

                                    var entry =
                                            new ProtosDispatchTestSupport.DirectEntry(
                                                    target,
                                                    cold.targetArguments());

                                    assertNull(entry.targetArguments()[3]);

                                    var result = assertInstanceOf(
                                            com.guillermomolina.protos.runtime
                                                    .ProtosArrayValue.class,
                                            ProtosDispatchTestSupport.enter(entry));

                                    assertSame(
                                            prelude.arrayPrototype(),
                                            result.parent().orElseThrow());

                                    assertTrue(result.isFrozen());
                                    assertNotSame(warmArray, result);

                                    assertEquals(
                                            2, result.indexedSnapshot().size());

                                    assertInteger(
                                            20, result.indexedSnapshot().get(0));

                                    assertInteger(
                                            30, result.indexedSnapshot().get(1));

                                    assertUnpublished(entry.targetArguments());
                                    assertNull(entry.targetArguments()[3]);

                                    return Boolean.TRUE;
                                }));

                assertEquals(
                        Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                evaluate(
                                        probe + "()\n",
                                        "plat084-rest-" + probe + ".protos",
                                        module)));

                assertTrue(root.hasCallerNeed(need));
                assertFalse(root.hasCallerNeed(exact));
                assertFalse(initial.isValid());

                var settled = root.callerNeedsStability();

                assertNotSame(initial, settled);
                assertTrue(settled.isValid());

                assertEquals(
                        originalPreludeNeed,
                        original.hasCallerNeed(need));

                assertEquals(
                        originalExactNeed,
                        original.hasCallerNeed(exact));

                assertSame(
                        originalStable,
                        original.callerNeedsStability());

                assertTrue(originalStable.isValid());

                assertFalse(sibling.hasCallerNeed(need));
                assertFalse(sibling.hasCallerNeed(exact));

                assertSame(
                        siblingStable,
                        sibling.callerNeedsStability());

                assertTrue(siblingStable.isValid());

                ProtosClosureValue callerClosure = ownPrelude(
                        closure("() => 0", module), prelude);

                for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                    Object[] callerArguments =
                            ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                    callerClosure, (Object) null, SUPPLIED);

                    var frame = com.oracle.truffle.api.Truffle.getRuntime()
                            .createVirtualFrame(
                                    callerArguments,
                                    com.oracle.truffle.api.frame.FrameDescriptor
                                            .newBuilder().build());

                    Object[] arguments =
                            ProtosFrameArguments.functionCallArguments(
                                    new Object[] {1L, 2L, 3L});

                    var result = assertInstanceOf(
                            com.guillermomolina.protos.runtime.ProtosArrayValue.class,
                            ProtosFunctionCallDispatchersFactory
                                    .FunctionDirectInvokeNodeGen.getUncached()
                                    .execute(
                                            frame,
                                            null,
                                            callNode,
                                            original,
                                            callee,
                                            arguments,
                                            null));

                    assertSame(
                            prelude.arrayPrototype(),
                            result.parent().orElseThrow());

                    assertTrue(result.isFrozen());
                    assertNotSame(warmArray, result);
                    assertEquals(2, result.indexedSnapshot().size());

                    assertInteger(2, result.indexedSnapshot().get(0));
                    assertInteger(3, result.indexedSnapshot().get(1));

                    assertUnpublished(arguments);
                    assertUnpublished(callerArguments);
                    assertSame(prelude, arguments[3]);

                    assertSame(settled, root.callerNeedsStability());
                    assertTrue(settled.isValid());
                    assertFalse(root.hasCallerNeed(exact));

                    assertEquals(
                            originalPreludeNeed,
                            original.hasCallerNeed(need));

                    assertEquals(
                            originalExactNeed,
                            original.hasCallerNeed(exact));

                    assertSame(
                            originalStable,
                            original.callerNeedsStability());

                    assertTrue(originalStable.isValid());

                    assertFalse(sibling.hasCallerNeed(need));
                    assertFalse(sibling.hasCallerNeed(exact));

                    assertSame(
                            siblingStable,
                            sibling.callerNeedsStability());

                    assertTrue(siblingStable.isValid());
                }

                if (cached && verifyCompilation) {
                    compileSplitCaller(target);
                }
            }
        });
    }

    @Test
    void firstPreludeFreeInvocationInheritsTheCallersActualPrelude() throws Exception {
        withCore(module -> {
            ProtosPrelude other = otherPreludeModule().prelude().orElseThrow();
            assertNotSame(module.prelude().orElseThrow(), other);
            ProtosClosureValue callerClosure = ownPrelude(closure("() => 0", module), other);
            for (boolean indirect : new boolean[] {false, true}) {
                ProtosClosureValue callee = executablePreludeFree(closure("(x) => { x == 1 }", module));
                RootCallTarget target = directTarget(callee);
                ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
                assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE),
                        "the callee is not pre-warmed");
                assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
                Object[] callerArguments = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        callerClosure, (Object) null, SUPPLIED);
                var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                        callerArguments,
                        com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
                Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[] {1L});
                Object outcome = indirect
                        ? ProtosFunctionCallDispatchersFactory.FunctionIndirectInvokeNodeGen
                                .getUncached()
                                .execute(frame, null, target, callee, arguments, null)
                        : ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                                .getUncached()
                                .execute(frame, null,
                                        com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                                        root, callee, arguments, null);
                assertEquals(Boolean.TRUE, ProtosNumericValueSupport.guestValue(outcome),
                        "indirect=" + indirect);
                assertSame(other, arguments[3],
                        "the caller's actual Prelude is transported (indirect=" + indirect + ")");
                assertUnpublished(callerArguments);
                assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            }
        });
    }

    /**
     * An explicitly supplied semantic caller stays authoritative for a
     * Prelude-free callee even under a physical frame of another Prelude.
     */
    @Test
    void explicitCallerStaysAuthoritativeForPreludeFreeCallee() throws Exception {
        withCore(module -> {
            ProtosPrelude other = otherPreludeModule().prelude().orElseThrow();
            ProtosClosureValue frameClosure = ownPrelude(closure("() => 0", module), other);
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            frameClosure, (Object) null, SUPPLIED),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            ProtosActivation requested = ProtosActivation.forClosureInvocation(
                    closure("() => 1", module), List.of(), module.prelude().orElseThrow());
            ProtosClosureValue callee = executablePreludeFree(closure("(x) => { x == 1 }", module));
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
            Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[] {1L});
            Object outcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                    .getUncached()
                    .execute(frame, null,
                            com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                            root, callee, arguments, requested);
            assertEquals(Boolean.TRUE, ProtosNumericValueSupport.guestValue(outcome));
            assertSame(requested, arguments[3], "the explicit caller is never replaced");
        });
    }

    /**
     * A Prelude-free Closure calling another Prelude-free Closure: the first
     * invocation of the chain forwards the inherited Prelude through every
     * link, without warming invocations.
     */
    @Test
    void transitivePreludeFreeChainInheritsOnFirstInvocation() throws Exception {
        withCore(module -> {
            ProtosPrelude other = otherPreludeModule().prelude().orElseThrow();
            ProtosClosureValue callerClosure = ownPrelude(closure("() => 0", module), other);
            ProtosClosureValue inner = executablePreludeFree(closure("(x) => { x == 1 }", module));
            ProtosClosureValue outer = executablePreludeFree(closure("(f, x) => { f(x) }", module));
            RootCallTarget target = directTarget(outer);
            ProtosBytecodeRootNode outerRoot = (ProtosBytecodeRootNode) target.getRootNode();
            ProtosBytecodeRootNode innerRoot =
                    (ProtosBytecodeRootNode) directTarget(inner).getRootNode();
            assertFalse(outerRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            assertFalse(innerRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                            callerClosure, (Object) null, SUPPLIED),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            Object[] arguments =
                    ProtosFrameArguments.functionCallArguments(new Object[] {inner, 1L});
            Object outcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                    .getUncached()
                    .execute(frame, null,
                            com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                            outerRoot, outer, arguments, null);
            assertEquals(Boolean.TRUE, ProtosNumericValueSupport.guestValue(outcome));
            assertSame(other, arguments[3]);
            assertFalse(outerRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertFalse(innerRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
        });
    }

    /**
     * An ordinary Closure that owns its Prelude keeps the compact route:
     * no caller payload, no publication, no registered need and no
     * invalidation across repeated direct and indirect invocations.
     */
    @Test
    void ownPreludeCalleeKeepsTheNullCallerPayload() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue callee = closure("(x) => { x == 1 }", module);
            assertSame(module.prelude().orElseThrow(), callee.preludeOrNullForRuntime());
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
            assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            var stable = root.callerNeedsStability();
            var callNode = com.oracle.truffle.api.nodes.DirectCallNode.create(target);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                Object[] callerArguments = ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                        callerClosure, (Object) null, SUPPLIED);
                var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                        callerArguments,
                        com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
                Object[] direct = ProtosFrameArguments.functionCallArguments(new Object[] {1L});
                assertEquals(Boolean.TRUE, ProtosNumericValueSupport.guestValue(
                        ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                                .getUncached()
                                .execute(frame, null, callNode, root, callee, direct, null)));
                Object[] indirect = ProtosFrameArguments.functionCallArguments(new Object[] {1L});
                assertEquals(Boolean.TRUE, ProtosNumericValueSupport.guestValue(
                        ProtosFunctionCallDispatchersFactory.FunctionIndirectInvokeNodeGen
                                .getUncached()
                                .execute(frame, null, target, callee, indirect, null)));
                assertSame(null, direct[3], "no caller payload");
                assertSame(null, indirect[3], "no caller payload");
                assertUnpublished(callerArguments);
            }
            assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));
            assertFalse(root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertSame(stable, root.callerNeedsStability(), "no repeated invalidation");
            assertTrue(stable.isValid());
        });
    }


    @Test
    void indirectTargetChangesKeepCallerTransportSelective() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosPrelude callerPrelude =
                    module.prelude().orElseThrow();

            ProtosClosureValue plain =
                    closure("(x) => { x == 1 }", module);
            ProtosClosureValue demanding =
                    closure("(x) => { x == 2 }", module);

            RootCallTarget plainTarget = directTarget(plain);
            RootCallTarget demandingTarget = directTarget(demanding);

            ProtosBytecodeRootNode plainRoot =
                    assertInstanceOf(
                            ProtosBytecodeRootNode.class,
                            plainTarget.getRootNode());

            ProtosBytecodeRootNode demandingRoot =
                    assertInstanceOf(
                            ProtosBytecodeRootNode.class,
                            demandingTarget.getRootNode());

            assertNotSame(plainRoot, demandingRoot);
            assertFalse(plainRoot.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));

            demandingRoot.requestCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);

            var plainStability = plainRoot.callerNeedsStability();
            var demandingStability =
                    demandingRoot.callerNeedsStability();

            var invoke =
                    ProtosFunctionCallDispatchersFactory
                            .FunctionIndirectInvokeNodeGen.getUncached();

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                Object[] callerArguments =
                        ProtosFrameArguments.compactDirectClosureCallOneNoHome(
                                callerClosure, (Object) null, SUPPLIED);

                var frame =
                        com.oracle.truffle.api.Truffle.getRuntime()
                                .createVirtualFrame(
                                        callerArguments,
                                        com.oracle.truffle.api.frame
                                                .FrameDescriptor
                                                .newBuilder().build());

                Object[] first =
                        ProtosFrameArguments.functionCallArguments(
                                new Object[] {1L});

                assertEquals(Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                invoke.execute(
                                        frame, null, plainTarget,
                                        plain, first, null)));

                assertSame(null, first[3]);

                Object[] second =
                        ProtosFrameArguments.functionCallArguments(
                                new Object[] {2L});

                assertEquals(Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                invoke.execute(
                                        frame, null, demandingTarget,
                                        demanding, second, null)));

                assertSame(callerPrelude, second[3]);

                Object[] third =
                        ProtosFrameArguments.functionCallArguments(
                                new Object[] {1L});

                assertEquals(Boolean.TRUE,
                        ProtosNumericValueSupport.guestValue(
                                invoke.execute(
                                        frame, null, plainTarget,
                                        plain, third, null)));

                assertSame(null, third[3]);
                assertUnpublished(callerArguments);
            }

            assertFalse(plainRoot.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE));

            assertFalse(plainRoot.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));

            assertFalse(demandingRoot.hasCallerNeed(
                    ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));

            assertSame(plainStability,
                    plainRoot.callerNeedsStability());
            assertSame(demandingStability,
                    demandingRoot.callerNeedsStability());

            assertTrue(plainStability.isValid());
            assertTrue(demandingStability.isValid());
        });
    }

    // ---- helpers ---------------------------------------------------------------------

    /** The same definition and captures, without an own prelude; never executed. */
    private static ProtosClosureValue preludeFree(ProtosClosureValue template) {
        return new ProtosClosureValue(
                template.definition(),
                template.capturedLexicalContexts(),
                template.capturedReceiver());
    }

    /** The same definition, captures and execution plan, without an own prelude; executable. */
    private static ProtosClosureValue executablePreludeFree(ProtosClosureValue template) {
        return new ProtosClosureValue(
                template.definition(),
                template.capturedLexicalContexts(),
                template.capturedReceiver(),
                template.methodHome().orElse(null),
                template.returnHome().orElse(null),
                null,
                template.executionPlan().orElseThrow());
    }

    /** The same definition and captures, with {@code prelude} as its own prelude; never executed. */
    private static ProtosClosureValue ownPrelude(ProtosClosureValue template, ProtosPrelude prelude) {
        return new ProtosClosureValue(
                template.definition(),
                template.capturedLexicalContexts(),
                template.capturedReceiver(),
                template.methodHome().orElse(null),
                template.returnHome().orElse(null),
                prelude);
    }

    /** A module of a second, independently bootstrapped prelude in the current Context. */
    private static ProtosActivation otherPreludeModule() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosActivation domainModule(
            ProtosActivation module, ProtosActorExecutionDomain domain) {
        ProtosPrelude prelude = module.prelude().orElseThrow();
        return prelude.newModuleActivation(
                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
    }

    private static void assertUnpublished(Object[] arguments) {
        assertInstanceOf(ProtosClosureValue.class, arguments[0]);
    }

    private static void assertSameProvenance(ProtosActivation expected, ProtosActivation actual) {
        assertSame(expected.prelude().orElse(null), actual.prelude().orElse(null));
        assertSame(expected.actorModuleState(), actual.actorModuleState());
        assertSame(expected.currentModuleKey().orElse(null), actual.currentModuleKey().orElse(null));
        assertSame(expected.executionDomain(), actual.executionDomain());
        assertSame(expected.task().orElse(null), actual.task().orElse(null));
    }

    private static ProtosClosureValue late(ProtosActivation module) {
        return assertInstanceOf(
                ProtosClosureValue.class, module.context().readLocalSlot("late").orElseThrow());
    }

    /**
     * Moves the named module function's root to the cached Bytecode tier on
     * its next entry, so its operation nodes and their caches exist.
     */
    private static void enterCachedTier(String function, ProtosActivation module) {
        functionRoot(function, module).getBytecodeNode().setUncachedThreshold(0);
    }

    private static ProtosBytecodeRootNode functionRoot(String function, ProtosActivation module) {
        ProtosClosureValue closure = assertInstanceOf(
                ProtosClosureValue.class,
                module.context().readLocalSlot(function).orElseThrow());
        return closure.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException absent) {
                // Continue with the superclass.
            }
        }
        throw new NoSuchFieldException(owner.getClass().getName() + "." + name);
    }

    private interface CoreTest {
        void run(ProtosActivation module) throws Exception;
    }

    private interface ModuleAction<T> {
        T run(ProtosActivation module) throws Exception;
    }

    /**
     * One Context of a possibly shared Engine. With {@code debugger}, a Truffle debugger session
     * is attached to the Engine before any lowering (PLAT067-B).
     */
    private static final class Harness implements AutoCloseable {
        private final Context context;
        private final DebuggerSession debugger;
        private ProtosPrelude prelude;

        Harness(boolean debugger, Engine engine) {
            Context.Builder builder = Context.newBuilder(ProtosLanguage.ID);
            if (engine != null) {
                builder.engine(engine);
            }
            this.context = builder.build();
            this.debugger =
                    debugger
                            ? Debugger.find(context.getEngine()).startSession(event -> {})
                            : null;
            context.initialize(ProtosLanguage.ID);
        }

        <T> T call(ModuleAction<T> action) throws Exception {
            context.enter();
            try {
                if (prelude == null) {
                    prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                }
                return action.run(prelude.newModuleActivation());
            } finally {
                context.leave();
            }
        }

        static ProtosClosureValue identityClosure(ProtosActivation module) {
            return closure("(value) => { value }\n", module);
        }

        @Override
        public void close() {
            if (debugger != null) {
                debugger.close();
            }
            context.close();
        }
    }

    private static void withCore(CoreTest test) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                test.run(prelude.newModuleActivation());
            } finally {
                context.leave();
            }
        }
    }

    private static Object evaluate(String characters, String name, ProtosActivation activation) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, name)
                        .mimeType(ProtosLanguage.MIME_TYPE)
                        .build();
        CallTarget target = ProtosLanguageContext.current().parsePublic(source);
        return target.call(activation);
    }

    private static ProtosClosureValue closure(String characters, ProtosActivation activation) {
        return assertInstanceOf(
                ProtosClosureValue.class,
                evaluate(characters, "i115b-closure.protos", activation));
    }

    /**
     * I115 suspension seal: a pending invocation's B5 header gains its exact
     * caller only at the suspension boundary, from the live caller frame or
     * an explicit host caller. Partial payloads are replaced; exact payloads,
     * published activations and every other slot are preserved; nothing is
     * synthesized; no caller demand is registered.
     */
    @Test
    void suspensionSealReplacesOnlyPartialCallerProvenance() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), prelude);
            ProtosActivation other = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), prelude);
            Object[] liveCallerHeader = ProtosFrameArguments.publishedInvocation(
                    caller, directTarget(callerClosure));
            ProtosClosureValue callee = closure("(x) => x", module);
            ProtosBytecodeRootNode calleeRoot =
                    (ProtosBytecodeRootNode) directTarget(callee).getRootNode();
            boolean exactNeedBefore =
                    calleeRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);

            for (Object partial : new Object[] {null, prelude}) {
                Object[] arguments = ProtosDispatchTestSupport
                        .direct(callee, partial, SUPPLIED).targetArguments();
                Object[] before = arguments.clone();

                ProtosFrameArguments.sealSuspendedCaller(arguments, liveCallerHeader, null);
                assertSame(caller, arguments[3], "partial B5[3] is sealed with the live caller");
                for (int index = 0; index < arguments.length; index++) {
                    if (index != 3) {
                        assertSame(before[index], arguments[index], "slot " + index + " is unchanged");
                    }
                }

                // Repeated suspension is idempotent: an exact caller is never replaced.
                ProtosFrameArguments.sealSuspendedCaller(
                        arguments, ProtosFrameArguments.publishedInvocation(
                                other, directTarget(callerClosure)), other);
                assertSame(caller, arguments[3]);
                assertSame(caller, ProtosFrameArguments.compactCaller(arguments),
                        "the sealed caller answers without stack recovery");
            }

            // Host/native entry: the explicit exact caller seals; nothing is synthesized.
            Object[] hosted = ProtosDispatchTestSupport.direct(callee, null, SUPPLIED).targetArguments();
            ProtosFrameArguments.sealSuspendedCaller(hosted, null, null);
            assertSame(null, hosted[3], "no caller is synthesized without a live source");
            ProtosFrameArguments.sealSuspendedCaller(hosted, null, module);
            assertSame(module, hosted[3]);

            // A published invocation already carries its own provenance.
            Object[] published = ProtosFrameArguments.publishedInvocation(
                    other, directTarget(callerClosure));
            Object publishedCaller = published[3];
            ProtosFrameArguments.sealSuspendedCaller(published, liveCallerHeader, caller);
            assertSame(publishedCaller, published[3]);
            assertSame(other, published[0]);

            // A Task-owned call keeps its explicit B5[2] Task.
            ProtosTask task = module.executionDomain().createTask(null, current -> {});
            Object[] owned = ProtosFrameArguments.taskFunctionCallArguments(task, new Object[] {SUPPLIED});
            ProtosFrameArguments.completeDispatchedHeader(
                    owned, callee, null, ProtosReturnHome.unobservable());
            ProtosFrameArguments.sealSuspendedCaller(owned, liveCallerHeader, null);
            assertSame(task, owned[2], "the explicit Task is preserved");
            assertSame(caller, owned[3]);
            assertSame(task, ProtosFrameArguments.compactTask(owned));

            assertEquals(exactNeedBefore,
                    calleeRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                    "sealing registers no caller-publication demand");
        });
    }

    /**
     * A suspension seal without a guest caller frame (a host entry) uses only the explicit
     * caller: an exact Activation is sealed as is, an unpublished compact caller header is
     * materialized once into its own exact Activation, repeated seals never replace it, and the
     * Closure, Task and ReturnHome slots keep their identities.
     */
    @Test
    void frameLessSuspensionSealKeepsExplicitCallerTaskAndHome() throws Exception {
        withCore(module -> {
            ProtosClosureValue callee = closure("(x) => x", module);
            ProtosClosureValue callerClosure = closure("(x) => x", module);

            Object[] exact = ProtosDispatchTestSupport.direct(callee, null, SUPPLIED).targetArguments();
            Object[] before = exact.clone();
            ProtosFrameArguments.sealSuspendedCaller(exact, null, module);
            assertSame(module, exact[3], "the explicit exact caller is sealed unchanged");
            for (int index = 0; index < exact.length; index++) {
                if (index != 3) {
                    assertSame(before[index], exact[index], "slot " + index + " is unchanged");
                }
            }

            Object[] callerHeader = ProtosDispatchTestSupport
                    .direct(callerClosure, module, SUPPLIED).targetArguments();
            assertInstanceOf(ProtosClosureValue.class, callerHeader[0], "caller not yet published");
            Object[] hosted = ProtosDispatchTestSupport.direct(callee, null, SUPPLIED).targetArguments();
            Object[] hostedBefore = hosted.clone();
            ProtosFrameArguments.sealSuspendedCaller(hosted, null, callerHeader);
            ProtosActivation sealed = assertInstanceOf(ProtosActivation.class, hosted[3]);
            assertSame(callerHeader[0], sealed, "the caller is materialized in its own header");
            assertSame(sealed, ProtosFrameArguments.compactCaller(hosted));
            ProtosFrameArguments.sealSuspendedCaller(hosted, null, callerHeader);
            ProtosFrameArguments.sealSuspendedCaller(hosted, null, module);
            assertSame(sealed, hosted[3], "a sealed exact caller is never replaced");
            for (int index = 0; index < hosted.length; index++) {
                if (index != 3) {
                    assertSame(hostedBefore[index], hosted[index], "slot " + index + " is unchanged");
                }
            }

            ProtosTask task = module.executionDomain().createTask(null, current -> {});
            Object[] owned = ProtosFrameArguments.taskFunctionCallArguments(task, new Object[] {SUPPLIED});
            ProtosReturnHome home = ProtosReturnHome.unobservable();
            ProtosFrameArguments.completeDispatchedHeader(owned, callee, null, home);
            ProtosFrameArguments.sealSuspendedCaller(owned, null, module);
            assertSame(task, owned[2], "the explicit Task is preserved");
            assertSame(module, owned[3]);
            assertSame(home, owned[4], "the ReturnHome identity is preserved");
            assertSame(task, ProtosFrameArguments.compactTask(owned));
        });
    }

    /**
     * Frame-less Task entries (explicit caller, no guest frame) that really suspend resume with
     * their exact results: an unpublished caller, a callee that materializes its own activation,
     * an owner that consumes a ^ into its own physical home after resumption, and a ^ that does
     * not belong to the intermediate callee and propagates through it to its owner.
     */
    @Test
    void frameLessTaskEntriesResumeWithExactCallerHomeAndTask() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module =
                        prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                evaluate("""
                        plain: (future) => { future.value() }
                        materializing: (future) => {
                            r: future.value()
                            context.hasSlot("r")
                            r
                        }
                        owner: (future) => {
                            escape: (x) => { ^x }
                            r: future.value()
                            escape(r)
                            0
                        }
                        callZero: (f) => { f() }
                        outer: (future) => {
                            inner: () => {
                                r: future.value()
                                ^r
                            }
                            callZero(inner)
                            0
                        }
                        """, "i115b-frameless-define.protos", module);
                enterCachedTier("callZero", module);
                for (String name : List.of("plain", "materializing", "owner", "outer")) {
                    ProtosClosureValue entry = closure(name + "\n", module);
                    for (int round = 0; round < 3; round++) {
                        ProtosFutureValue wait =
                                new ProtosFutureValue(prelude.futurePrototype(), domain);
                        ProtosObjectValue resolved =
                                new ProtosObjectValue(ProtosObjectValue.rootObject());
                        ProtosTask task = domain.createTask(null, current ->
                                ProtosBytecodeTaskExecution.executeRequest(
                                        current,
                                        ProtosCallRequest.taskEntry(
                                                entry, current, new Object[] {wait}, module)));
                        assertTrue(domain.dispatchOne());
                        assertEquals(ProtosTask.State.SUSPENDED, task.state(),
                                name + ": really suspended");
                        assertTrue(wait.resolve(resolved, module));
                        assertTrue(domain.dispatchOne());
                        assertEquals(ProtosTask.State.COMPLETED, task.state(),
                                () -> name + ": failure=" + task.failure());
                        assertSame(resolved, task.result().orElseThrow(),
                                name + ": exact resumed result");
                    }
                }
                assertTrue(module.task().isEmpty(), "the explicit caller never adopted a Task");
            } finally {
                context.leave();
            }
        }
    }

    /** A normal, non-suspending dispatched call leaves B5[3] unpublished. */
    @Test
    void nonSuspendingDispatchedCallDoesNotPublishItsCaller() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            ProtosClosureValue callee = closure("(x) => x", module);
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(
                            caller, directTarget(callerClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            Object outcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                    .getUncached()
                    .execute(frame, null,
                            com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                            root, callee, arguments, null);
            assertFalse(ProtosTailCallContinuation.isSuspended(outcome));
            // The proven effective root returns its exact outcome with no
            // suspension seal, so B5[3] keeps whatever transport supplied.
            assertTrue(root.provablyNonSuspendingBody());
            assertSame(SUPPLIED, outcome);
            if (!root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE)
                    && !root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION)) {
                assertSame(null, arguments[3], "an ordinary result publishes no caller");
            }
        });
    }

    /**
     * Each ReturnHome route of the cached identity PIC, driven through the
     * existing route methods of ProtosFunctionCallDispatchers with the
     * fixture's route asserted first (never assumed):
     *
     * <ul>
     *   <li>UNOBSERVABLE: the identity definition already proven by
     *       identityTargetIsProvenAndEntersSynchronously returns its exact
     *       result, carries the unobservable marker and publishes no caller
     *       it does not need.
     *   <li>CAPTURED: a Closure capturing its owner's physical home carries
     *       that exact home; completing the callee leaves the owner's home
     *       active, and the owner later consumes its own ^. No proof is
     *       asserted for this callee: an unproven root keeps the
     *       suspension-aware route, and its real suspension is covered by
     *       capturedRouteSuspensionKeepsTheOwnerHomeForTheResumedReturn.
     *   <li>OWNED_PHYSICAL: the general FunctionDirectInvokeNode owns a fresh
     *       materialized home, consumes the ^ that targets it and closes it.
     *       The Task-owned ownership regression remains
     *       identityRoutesKeepCapturedHomeTaskAndReturnOwnershipIndependent.
     * </ul>
     */
    @Test
    void returnHomeRoutesKeepResultsHomesAndOwnership() throws Exception {
        withCore(module -> {
            // UNOBSERVABLE
            evaluate("make: () => { (value) => { value } }\n", "i115b-route-unobservable.protos", module);
            ProtosClosureValue identity = closure("make()\n", module);
            RootCallTarget identityTarget = directTarget(identity);
            ProtosBytecodeRootNode identityRoot =
                    (ProtosBytecodeRootNode) identityTarget.getRootNode();
            assertTrue(identityRoot.provablyNonSuspendingBody(), "established proven fixture");
            assertEquals(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                    ProtosFunctionCallDispatchers.classifyReturnHome(identity, identityRoot));
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(caller, directTarget(callerClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            Object[] unobservable =
                    ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            Object identityOutcome = ProtosFunctionCallDispatchers.invokeUnobservableHome(
                    frame, null,
                    ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                    com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                    com.oracle.truffle.api.nodes.DirectCallNode.create(identityTarget),
                    identityRoot, identity, unobservable, null);
            assertSame(SUPPLIED, identityOutcome, "exact result");
            assertSame(ProtosReturnHome.unobservable(), unobservable[4]);
            if (!identityRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE)
                    && !identityRoot.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION)) {
                assertSame(null, unobservable[3], "an ordinary result publishes no caller");
            }

            // CAPTURED
            List<ProtosReturnHome> captured = new ArrayList<>();
            module.context().createLocalSlot("viaCapturedRoute", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        ProtosClosureValue callee = (ProtosClosureValue) supplied.get(0);
                        RootCallTarget target = directTarget(callee);
                        ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
                        assertEquals(ProtosFunctionCallDispatchers.ReturnHomeMode.CAPTURED,
                                ProtosFunctionCallDispatchers.classifyReturnHome(callee, root));
                        ProtosReturnHome home = callee.capturedReturnHomeOrNullForRuntime();
                        assertTrue(home.isMaterialized());
                        assertTrue(home.isActive());
                        Object[] arguments = ProtosFrameArguments.functionCallArguments(
                                new Object[] {supplied.get(1)});
                        Object outcome = ProtosFunctionCallDispatchers.invokeCapturedHome(
                                null, null,
                                ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                                com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                                com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                                root, callee, arguments, activation);
                        assertFalse(ProtosTailCallContinuation.isSuspended(outcome));
                        assertInteger(2, outcome);
                        assertSame(home, arguments[4], "the exact captured home");
                        assertTrue(home.isActive(), "the callee never closes the owner's home");
                        // Framed entry of the same captured route.
                        assertInstanceOf(ProtosBytecodeRootNodeGen.class, root);
                        Object[] framedArguments = ProtosFrameArguments.functionCallArguments(
                                new Object[] {supplied.get(1)});
                        Object framedOutcome = ProtosFunctionCallDispatchers.invokeCapturedHome(
                                frame, null,
                                ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                                com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                                com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                                root, callee, framedArguments, activation);
                        assertFalse(ProtosTailCallContinuation.isSuspended(framedOutcome));
                        assertInteger(2, framedOutcome);
                        assertSame(home, framedArguments[4], "the exact captured home");
                        assertSame(activation, framedArguments[3], "exact explicit caller");
                        assertTrue(home.isActive(), "the framed callee never closes the owner's home");

                        var splitCall =
                                com.oracle.truffle.api.nodes.DirectCallNode
                                        .create(target);

                        assertTrue(splitCall.isCallTargetCloningAllowed());
                        splitCall.cloneCallTarget();
                        assertNotNull(splitCall.getClonedCallTarget());

                        ProtosBytecodeRootNode effective = assertInstanceOf(
                                ProtosBytecodeRootNode.class,
                                splitCall.getCurrentRootNode());

                        assertNotSame(root, effective);

                        int exactNeed =
                                ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

                        assertFalse(effective.hasCallerNeed(exactNeed));

                        var originalStability = root.callerNeedsStability();
                        var splitStability = effective.callerNeedsStability();

                        effective.requestCallerNeed(exactNeed);

                        assertFalse(splitStability.isValid());
                        assertSame(
                                originalStability,
                                root.callerNeedsStability());

                        Object[] splitArguments =
                                ProtosFrameArguments.functionCallArguments(
                                        new Object[] {supplied.get(1)});

                        Object splitOutcome =
                                ProtosFunctionCallDispatchers.invokeCapturedHome(
                                        frame, null,
                                        ProtosFunctionCallDispatchersFactory
                                                .PrepareInvocationTaskNodeGen
                                                .getUncached(),
                                        com.oracle.truffle.api.profiles
                                                .InlinedConditionProfile
                                                .getUncached(),
                                        splitCall, root, callee,
                                        splitArguments, null);

                        assertFalse(
                                ProtosTailCallContinuation.isSuspended(
                                        splitOutcome));

                        assertInteger(2, splitOutcome);

                        assertSame(
                                caller, splitArguments[3],
                                "the effective split root requires the frame caller");

                        assertSame(
                                home, splitArguments[4],
                                "splitting preserves the exact captured home");

                        assertTrue(home.isActive());

                        assertSame(
                                originalStability,
                                root.callerNeedsStability());
                        captured.add(home);
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    capturedOwner: () => {
                        escape: (flag) => {
                            flag.ifTrue() { ^1 }
                            2
                        }
                        viaCapturedRoute(escape, false)
                        escape(true)
                        0
                    }
                    """, "i115b-route-captured.protos", module);
            for (int round = 0; round < 2; round++) {
                captured.clear();
                assertInteger(1, evaluate("capturedOwner()\n", "i115b-route-captured-run.protos", module));
                assertEquals(1, captured.size());
                assertFalse(captured.get(0).isActive(), "only the owner closed its home");
            }

            // OWNED_PHYSICAL
            ProtosClosureValue owner = closure(
                    "(value) => { escape: () => { ^value }\n escape()\n 0 }\n", module);
            RootCallTarget ownerTarget = directTarget(owner);
            ProtosBytecodeRootNode ownerRoot = (ProtosBytecodeRootNode) ownerTarget.getRootNode();
            assertEquals(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                    ProtosFunctionCallDispatchers.classifyReturnHome(owner, ownerRoot));
            for (int round = 0; round < 2; round++) {
                Object[] owned = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                Object ownedOutcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                        .getUncached()
                        .execute(null, null,
                                com.oracle.truffle.api.nodes.DirectCallNode.create(ownerTarget),
                                ownerRoot, owner, owned, module);
                assertSame(SUPPLIED, ownedOutcome, "the owned home consumed its ^");
                ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, owned[4]);
                assertTrue(home.isMaterialized());
                assertFalse(home.isActive(), "the owner closed its home");
            }
            assertInstanceOf(ProtosBytecodeRootNodeGen.class, ownerRoot);
            List<ProtosReturnHome> framedHomes = new ArrayList<>();
            for (int round = 0; round < 3; round++) {
                Object supplied = round == 0 ? SUPPLIED : (Object) (round * 1000L);
                Object[] owned = ProtosFrameArguments.functionCallArguments(new Object[] {supplied});
                Object ownedOutcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                        .getUncached()
                        .execute(frame, null,
                                com.oracle.truffle.api.nodes.DirectCallNode.create(ownerTarget),
                                ownerRoot, owner, owned, caller);
                if (round == 0) {
                    assertSame(SUPPLIED, ownedOutcome, "the framed owned home consumed its ^");
                } else {
                    assertInteger(round * 1000L, ownedOutcome);
                }
                assertSame(caller, owned[3], "exact explicit caller");
                ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, owned[4]);
                assertTrue(home.isMaterialized());
                assertFalse(home.isActive(), "the owner closed its home");
                for (ProtosReturnHome earlier : framedHomes) {
                    assertNotSame(earlier, home, "independent invocations own fresh homes");
                }
                framedHomes.add(home);
            }
        });
    }

    /**
     * Distinct external callbacks share their language's wrapper
     * implementation target at one function site and one method site, without exhausting
     * target-keyed caches.
     * Every invocation keeps its exact result, its argument and its role:
     * only the method invocation observes the holder as its receiver.
     */
    @Test
    void builtinFunctionAndMethodSitesShareTargetsAndKeepInvocationStateExact() throws Exception {
        withCore(module -> {
            int bodies = 6;
            List<ProtosObjectValue> results = new ArrayList<>();
            List<Object> receivers = new ArrayList<>();
            StringBuilder holders = new StringBuilder();
            for (int index = 0; index < bodies; index++) {
                final long expectedArgument = index;
                ProtosObjectValue result = new ProtosObjectValue(ProtosObjectValue.rootObject());
                results.add(result);
                module.context().createLocalSlot("native" + index, ProtosClosureValue.externalClosure(
                        (activation, supplied) -> {
                            assertEquals(1, supplied.size());
                            assertInteger(expectedArgument, supplied.get(0));
                            receivers.add(activation.receiver());
                            return result;
                        }));
                holders.append("holder").append(index)
                        .append(": { probe: native").append(index).append(" }\n");
            }
            evaluate("""
                    callFunction: (f, value) => { f(value) }
                    callMethod: (o, value) => { o.probe(value) }
                    """ + holders, "perf049-builtin-define.protos", module);
            enterCachedTier("callFunction", module);
            enterCachedTier("callMethod", module);
            for (int round = 0; round < 2; round++) {
                for (int index = 0; index < bodies; index++) {
                    ProtosObjectValue holder = assertInstanceOf(ProtosObjectValue.class,
                            module.context().readLocalSlot("holder" + index).orElseThrow());
                    receivers.clear();
                    assertSame(results.get(index), evaluate(
                            "callFunction(native" + index + ", " + index + ")\n",
                            "perf049-builtin-function.protos", module));
                    assertEquals(1, receivers.size());
                    assertNotSame(holder, receivers.get(0), "a function call has no holder receiver");
                    receivers.clear();
                    assertSame(results.get(index), evaluate(
                            "callMethod(holder" + index + ", " + index + ")\n",
                            "perf049-builtin-method.protos", module));
                    assertEquals(1, receivers.size());
                    assertSame(holder, receivers.get(0), "a method call binds its exact receiver");
                    if (round == 0 && index == 1) {
                        List<RootCallTarget> direct = siteTargets(functionRoot("callFunction", module));
                        assertFalse(direct.isEmpty(), "the builtin cache entered directly");
                        for (RootCallTarget target : direct) {
                            assertInstanceOf(ProtosBuiltinCallRootNode.class, target.getRootNode());
                        }
                    }
                }
            }
            // Six instances of one implementation declaration: one implementation target.
            ProtosClosureValue callback = (ProtosClosureValue)
                    module.context().readLocalSlot("native0").orElseThrow();
            RootCallTarget expected = ProtosLanguageContext.current().languageForRuntime()
                    .builtinCallTarget(callback.builtinDeclarationOrNullForRuntime());
            for (String function : List.of("callFunction", "callMethod")) {
                String operation = function.equals("callFunction") ? "CallUnaryMethod" : "CallBinaryMethod";
                ProtosBytecodeRootNode root = functionRoot(function, module);
                List<RootCallTarget> direct = siteTargets(root, operation);
                assertFalse(direct.isEmpty(), function);
                assertTrue(direct.stream().allMatch(target -> target == expected), direct::toString);
                assertFalse(hasIndirectEntry(root, operation),
                        function + ": one shared wrapper target stays within the direct cache");
            }
        });
    }

    /**
     * One guest function site and one guest method site see more distinct
     * source definitions than the identity and shared-target caches admit,
     * and keep entering them afterwards: lexical captures, captured and
     * fresh ReturnHomes, ordinary errors, a newly demanded caller
     * Activation and a redefined method slot all stay exact.
     */
    @Test
    void indirectSourceInvocationsStayExactPastTheDirectCaches() throws Exception {
        withCore(module -> {
            StringBuilder define = new StringBuilder("""
                    callOne: (f, value) => { f(value) }
                    sendOne: (o, value) => { o.run(value) }
                    capturedOwner: (seed) => {
                        escape: (value) => { ^(seed + value) }
                        callOne(escape, 1)
                        0
                    }
                    ownedEscape: (value) => {
                        escape: () => { ^value }
                        escape()
                        0
                    }
                    failing: (value) => { value.noSuchMessageForThisTest() }
                    """);
            for (int index = 0; index < PAST_CACHE_LIMITS; index++) {
                define.append("make").append(index).append(": (k) => { (v) => { v + k + ")
                        .append(index).append(" } }\n");
                define.append("runner").append(index).append(": { run: (v) => { v * 2 + ")
                        .append(index).append(" } }\n");
            }
            evaluate(define.toString(), "perf049-indirect-define.protos", module);
            enterCachedTier("callOne", module);
            enterCachedTier("sendOne", module);
            for (int round = 0; round < 2; round++) {
                for (int index = 0; index < PAST_CACHE_LIMITS; index++) {
                    assertInteger(100L + 2 * index, evaluate(
                            "callOne(make" + index + "(100), " + index + ")\n",
                            "perf049-indirect-captures.protos", module));
                    assertInteger(3L * index, evaluate(
                            "sendOne(runner" + index + ", " + index + ")\n",
                            "perf049-indirect-method.protos", module));
                }
            }
            assertTrue(hasIndirectEntry(
                            functionRoot("callOne", module), "CallUnaryMethod"),
                    "the function site went past its direct caches");
            assertTrue(hasIndirectEntry(
                            functionRoot("sendOne", module), "CallBinaryMethod"),
                    "the method site went past its direct caches");

            for (int index = 0; index < PAST_CACHE_LIMITS; index++) {
                assertInteger(200L + 2 * index, evaluate(
                        "callOne(make" + index + "(200), " + index + ")\n",
                        "perf049-indirect-after.protos", module));
            }
            // A captured home crosses the indirect intermediate call; only its owner consumes it.
            for (long seed = 10; seed <= 30; seed += 10) {
                assertInteger(seed + 1, evaluate(
                        "capturedOwner(" + seed + ")\n", "perf049-indirect-captured.protos", module));
            }
            // A fresh physical home per invocation, with the exact result identity.
            for (int round = 0; round < 3; round++) {
                ProtosObjectValue marker = new ProtosObjectValue(ProtosObjectValue.rootObject());
                module.context().createLocalSlot("marker" + round, marker);
                assertSame(marker, evaluate(
                        "callOne(ownedEscape, marker" + round + ")\n",
                        "perf049-indirect-owned.protos", module));
            }
            // An ordinary guest error propagates through the indirect call.
            ProtosSignalException failure = assertThrows(
                    ProtosSignalException.class, () -> evaluate(
                            "callOne(failing, 1)\n",
                            "perf049-indirect-error.protos", module));
            assertSame(
                    evaluate("SlotNotFound\n", "perf049-error-category.protos", module),
                    failure.error().parent().orElseThrow());
            assertInteger(201, evaluate(
                    "callOne(make0(200), 1)\n", "perf049-indirect-recovered.protos", module));
            // The exact caller Activation is demanded after being unnecessary.
            ProtosBytecodeRootNode inner = assertInstanceOf(ProtosBytecodeRootNode.class,
                    directTarget(closure("make1(0)\n", module)).getRootNode());
            inner.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            assertTrue(inner.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION));
            assertInteger(306, evaluate(
                    "callOne(make1(300), 5)\n", "perf049-indirect-demand.protos", module));
            // A method slot redefined after its caches were populated.
            evaluate("runner2.run = (v) => { v * 10 }\n", "perf049-indirect-redefine.protos", module);
            assertInteger(70, evaluate(
                    "sendOne(runner2, 7)\n", "perf049-indirect-redefined.protos", module));
            assertInteger(17, evaluate(
                    "sendOne(runner3, 7)\n", "perf049-indirect-unchanged.protos", module));
        });
    }

    /**
     * A nested chain suspends below a function call, a method call and a
     * Task-owned entry. After resumption the original callers are off-stack;
     * the resumed frames observe their sealed callers and the owning Task.
     */
    @Test
    void resumedNestedCallerChainObservesSealedProvenance() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            List<ProtosTask> observed = new ArrayList<>();
            var currentWait = new java.util.concurrent.atomic.AtomicReference<ProtosFutureValue>();
            module.context().createLocalSlot("currentWait", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> currentWait.get()));
            module.context().createLocalSlot("observe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        observed.add(activation.taskForRuntime());
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    leaf: () => {
                        currentWait().value()
                        probe: () => { observe() }
                        probe()
                        observe()
                        7
                    }
                    middle: () => { leaf() + 1 }
                    holder: { step: () => { middle() + 1 } }
                    outer: () => { holder.step() + 1 }
                    """, "i115-sealed-chain.protos", module);
            ProtosClosureValue outer = closure("outer", module);

            for (int round = 0; round < 3; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                currentWait.set(wait);
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(outer, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "round " + round);
                assertTrue(wait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(), "round " + round);
                assertInteger(10, task.result().orElseThrow());
                assertEquals(2, observed.size(), "each observation runs exactly once");
                for (ProtosTask seen : observed) {
                    assertSame(task, seen, "resumed frames keep their Task provenance");
                }
            }
        });
    }

    /**
     * PLAT070: a new source callee invoked inside a resumed source caller
     * has a ContinuationRootNode as its immediate physical caller. Recovery
     * reads the continuation's saved semantic source frame, so the recovered
     * caller is the exact activation of the original source invocation, never
     * the resumer. The callee registers its caller need once, and later rounds
     * converge through ordinary exact transport with the same identity.
     */
    @Test
    void newCalleeInsideResumedCallerRecoversTheSavedSourceActivation() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            var currentWait = new java.util.concurrent.atomic.AtomicReference<ProtosFutureValue>();
            List<ProtosActivation> marked = new ArrayList<>();
            List<ProtosActivation> recovered = new ArrayList<>();
            module.context().createLocalSlot("currentWait", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> currentWait.get()));
            module.context().createLocalSlot("mark", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        marked.add(innermostSourceActivation(!marked.isEmpty()));
                        return ProtosNullValue.INSTANCE;
                    }));
            module.context().createLocalSlot("recover", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        recovered.add(recoverInnermostSemanticCaller());
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    leaf: () => {
                        mark()
                        currentWait().value()
                        probe: () => { recover() }
                        probe()
                        mark()
                        currentWait().value()
                        probe()
                        mark()
                        7
                    }
                    outer: () => { leaf() + 1 }
                    """, "i115-continuation-caller.protos", module);
            ProtosClosureValue outer = closure("outer", module);

            for (int round = 0; round < 3; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                currentWait.set(wait);
                marked.clear();
                recovered.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(outer, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "round " + round);
                ProtosFutureValue secondWait =
                        new ProtosFutureValue(
                                prelude.futurePrototype(),
                                module.executionDomain());
                currentWait.set(secondWait);

                assertTrue(wait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());

                assertEquals(ProtosTask.State.SUSPENDED, task.state(),
                        "second suspension, round " + round);
                assertEquals(2, marked.size());
                assertEquals(1, recovered.size());

                assertTrue(secondWait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());

                assertEquals(ProtosTask.State.COMPLETED, task.state(),
                        "round " + round);
                assertInteger(8, task.result().orElseThrow());

                assertEquals(3, marked.size(), "round " + round);
                assertEquals(2, recovered.size(), "round " + round);
                ProtosActivation source = marked.get(0);
                assertSame(source, marked.get(1),
                        "the resumed source invocation keeps its published identity");
                assertSame(source, marked.get(2),
                        "the second resumption preserves the original activation");
                assertSame(source, recovered.get(0),
                        "the new callee recovers the saved source activation, not the resumer");
                assertSame(source, recovered.get(1),
                        "the second resumption preserves the semantic caller");
            }
        });
    }

    /**
     * Test-only: the exact activation of the innermost source invocation on
     * the active stack. A resumed invocation executes under its
     * ContinuationRootNode, whose saved source frame carries that activation
     * (same normalization as ProtosPerf025's sourceFrame helper).
     */
    private static ProtosActivation innermostSourceActivation(
            boolean expectedResumed) {
        ProtosActivation found = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(
                instance -> {
                    var root =
                            ((RootCallTarget) instance.getCallTarget()).getRootNode();

                    boolean resumed = root instanceof
                            com.oracle.truffle.api.bytecode.ContinuationRootNode;

                    if (root instanceof com.oracle.truffle.api.bytecode.ContinuationRootNode
                            continuation) {
                        root = (ProtosBytecodeRootNode) continuation.getSourceRootNode();
                    }
                    if (!(root instanceof ProtosBytecodeRootNode semantic)
                            || !semantic.isSemanticActivationRoot()) {
                        return null;
                    }
                    var frame = instance.getFrame(
                            resumed
                                    ? com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_ONLY
                                    : com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_WRITE);

                    assertEquals(expectedResumed, resumed,
                            "physical root must match the execution phase");

                    if (resumed) {
                        Object[] arguments = frame.getArguments();
                        assertEquals(2, arguments.length);

                        var saved = assertInstanceOf(
                                com.oracle.truffle.api.frame.MaterializedFrame.class,
                                arguments[0]);

                        assertSame(semantic.getFrameDescriptor(),
                                saved.getFrameDescriptor());

                        return ProtosFrameArguments.activation(saved);
                    }
                    return ProtosFrameArguments.activation(frame);
                });
        assertNotNull(found, "a source invocation is active");
        return found;
    }

    /**
     * Cold, test-only probe: from inside a native body, locate the innermost
     * semantic source invocation on the active stack and run the production
     * caller recovery for it without registering demand.
     */
    private static ProtosActivation recoverInnermostSemanticCaller() {
        Object[] calleeArguments = com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(
                instance -> {
                    if (((RootCallTarget) instance.getCallTarget()).getRootNode()
                                    instanceof ProtosBytecodeRootNode semantic
                            && semantic.isSemanticActivationRoot()) {
                        return instance.getFrame(
                                com.oracle.truffle.api.frame.FrameInstance.FrameAccess.READ_ONLY)
                                .getArguments();
                    }
                    return null;
                });
        assertNotNull(calleeArguments, "a semantic callee is active");
        return ProtosReadCallerFrameNode.resolve(calleeArguments, false);
    }

    /**
     * A structured {@link ProtosCallRequest} supplies its exact caller
     * explicitly. Even when the dispatch executes under a VirtualFrame that
     * carries another activation, the explicit caller is transported.
     */
    @Test
    void structuredRequestExactCallerWinsOverThePresentFrame() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            ProtosClosureValue frameClosure = closure("() => 0", module);
            ProtosActivation frameActivation = ProtosActivation.forClosureInvocation(
                    frameClosure, List.of(), prelude);
            ProtosActivation requested = ProtosActivation.forClosureInvocation(
                    closure("() => 1", module), List.of(), prelude);
            ProtosClosureValue callee = closure("(x) => x", module);
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(
                            frameActivation, directTarget(frameClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());

            for (boolean exactNeed : new boolean[] {false, true}) {
                if (exactNeed) {
                    root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
                }
                Object[] arguments =
                        ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                Object outcome = ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen
                        .getUncached()
                        .execute(frame, null,
                                com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                                root, callee, arguments, requested);
                assertFalse(ProtosTailCallContinuation.isSuspended(outcome));
                assertSame(requested, arguments[3],
                        "the explicit structured caller is transported (need=" + exactNeed + ")");
            }
        });
    }

    /**
     * Ordinary source dispatch without an explicit caller keeps selective
     * transport: no caller unless the callee needs one, and once the exact
     * need is registered the frame's own activation is transported.
     */
    @Test
    void ordinarySourceDispatchKeepsSelectiveCallerTransport() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            ProtosClosureValue callee = closure("(x) => x", module);
            RootCallTarget target = directTarget(callee);
            ProtosBytecodeRootNode root = (ProtosBytecodeRootNode) target.getRootNode();
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(
                            caller, directTarget(callerClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            var callNode = com.oracle.truffle.api.nodes.DirectCallNode.create(target);

            Object[] first = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen.getUncached()
                    .execute(frame, null, callNode, root, callee, first, null);
            if (!root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE)
                    && !root.hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION)) {
                assertSame(null, first[3], "no need: no caller is transported or published");
            }

            root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            Object[] second = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            ProtosFunctionCallDispatchersFactory.FunctionDirectInvokeNodeGen.getUncached()
                    .execute(frame, null, callNode, root, callee, second, null);
            assertSame(caller, second[3], "registered need transports the frame's exact caller");
        });
    }

    /**
     * A callee whose effective root proves it never observes its Task
     * receives no prepared Task: B5[2] keeps exactly what the call site
     * supplied, the caller frame stays unpublished, and the result is the
     * exact argument. A callee without the proof, or one that registered an
     * exact caller need, keeps the ordinary inherited Task transport.
     */
    @Test
    void taskFreeCalleeSkipsOnlyTheUnconsumedTaskTransport() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosTask inherited = domain.createTask(null, current -> {});
            ProtosTask explicit = domain.createTask(null, current -> {});
            ProtosActivation owner = domainModule(module, domain);
            owner.attachTask(inherited);
            module.context().createLocalSlot("observe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> supplied.get(0)));
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue free = closure("(value) => { value }\n", module);
            // A local creation fails the Task proof without needing the caller:
            // the synthetic caller frame is not on the Truffle stack.
            ProtosClosureValue demanding = closure("(value) => { x: 1\n value }\n", module);
            RootCallTarget freeTarget = directTarget(free);
            RootCallTarget demandingTarget = directTarget(demanding);
            ProtosBytecodeRootNode freeRoot = (ProtosBytecodeRootNode) freeTarget.getRootNode();
            ProtosBytecodeRootNode demandingRoot =
                    (ProtosBytecodeRootNode) demandingTarget.getRootNode();
            assertTrue(freeRoot.taskObservationProvenAbsent());
            assertTrue(freeRoot.admitsTaskTransportOmission());
            assertFalse(demandingRoot.taskObservationProvenAbsent());
            assertFalse(demandingRoot.admitsTaskTransportOmission());

            Object[] published = ProtosFrameArguments.compactDirectClosureCallOne(
                    callerClosure, owner, null, SUPPLIED);
            ProtosActivation publishedCaller = ProtosFrameArguments.activation(published);
            List<Object[]> callerHeaders = List.of(
                    ProtosFrameArguments.compactDirectClosureCallOne(
                            callerClosure, owner, null, SUPPLIED),
                    published,
                    ProtosFrameArguments.compactDirectClosureCallOne(
                            callerClosure, owner, explicit, SUPPLIED),
                    ProtosFrameArguments.compactDirectClosureCallOne(
                            callerClosure, module, null, SUPPLIED));
            ProtosTask[] callerTasks = {inherited, inherited, explicit, null};
            assertSame(inherited, publishedCaller.task().orElseThrow());

            for (int index = 0; index < callerHeaders.size(); index++) {
                Object[] callerHeader = callerHeaders.get(index);
                var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                        callerHeader,
                        com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
                assertSame(callerTasks[index],
                        ProtosFrameArguments.admittedCompactTask(callerHeader));
                for (ProtosTask suppliedTask : new ProtosTask[] {null, explicit}) {
                    Object token = new ProtosObjectValue(ProtosObjectValue.rootObject());
                    Object[] freeHeader =
                            ProtosFrameArguments.functionCallArguments(new Object[] {token});
                    freeHeader[2] = suppliedTask;
                    assertSame(token, unobservable(frame, freeRoot, freeTarget, free, freeHeader));
                    assertSame(free, freeHeader[0], "the callee is never published");
                    assertSame(ProtosFrameArguments.functionCallMarker(), freeHeader[1]);
                    assertSame(suppliedTask, freeHeader[2], "no Task is prepared or replaced");
                    assertSame(null, freeHeader[3], "no caller is transported");
                    assertSame(ProtosReturnHome.unobservable(), freeHeader[4]);

                    Object[] demandingHeader =
                            ProtosFrameArguments.functionCallArguments(new Object[] {token});
                    demandingHeader[2] = suppliedTask;
                    assertSame(token, unobservable(
                            frame, demandingRoot, demandingTarget, demanding, demandingHeader));
                    assertSame(suppliedTask != null ? suppliedTask : callerTasks[index],
                            demandingHeader[2], "a demanding callee keeps the inherited Task");
                }
                if (callerHeader != published) {
                    assertUnpublished(callerHeader);
                }
            }

            // An exact-activation need withdraws the omission for later calls.
            com.oracle.truffle.api.Assumption stability = freeRoot.callerNeedsStability();
            assertTrue(stability.isValid());
            assertTrue(freeRoot.admitsTaskTransportOmission());
            freeRoot.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            assertFalse(stability.isValid(), "the previous stability Assumption is invalidated");
            assertTrue(freeRoot.taskObservationProvenAbsent(), "the static proof is kept");
            assertFalse(freeRoot.admitsTaskTransportOmission());
            Object[] callerHeader = ProtosFrameArguments.compactDirectClosureCallOne(
                    callerClosure, owner, null, SUPPLIED);
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    callerHeader,
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            Object[] header = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            assertSame(SUPPLIED, unobservable(frame, freeRoot, freeTarget, free, header),
                    "the guest result is unchanged");
            assertSame(inherited, header[2], "the exact Task is transported");
            assertInstanceOf(ProtosActivation.class, header[3], "the required caller is transported");
            assertSame(inherited, ((ProtosActivation) header[3]).task().orElseThrow());

            // An explicit structured caller keeps the ordinary transport.
            ProtosClosureValue other = closure("(item) => { item }\n", module);
            RootCallTarget otherTarget = directTarget(other);
            ProtosBytecodeRootNode otherRoot = (ProtosBytecodeRootNode) otherTarget.getRootNode();
            if (otherRoot.admitsTaskTransportOmission()) {
                Object[] structured =
                        ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                ProtosFunctionCallDispatchers.invokeUnobservableHome(
                        frame, null,
                        ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                        com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                        com.oracle.truffle.api.nodes.DirectCallNode.create(otherTarget),
                        otherRoot, other, structured, publishedCaller);
                assertSame(inherited, structured[2]);
                assertSame(publishedCaller, structured[3]);
            }
        });
    }

    /**
     * Inside a real Task, Task-free callees and Task-demanding callees (Task
     * observation, nested calls, methods, lexical captures, non-local
     * return, Error handling and suspension with resumption) all keep the
     * exact Task identity, across rounds that pass every cache limit.
     */
    @Test
    void builtinRecognitionPreservesTaskAcrossSuccessAndHandledFailure() throws Exception {
        withCore(module -> {
            List<ProtosTask> observed = new ArrayList<>();

            module.context().createLocalSlot(
                    "observeRecognitionTask",
                    ProtosClosureValue.externalClosure((activation, supplied) -> {
                        observed.add(activation.taskForRuntime());
                        return ProtosNullValue.INSTANCE;
                    }));

            evaluate("""
                    recognize: (value) => { String.recognizes(value) }
                    guardedRecognition: () => {
                        Error.handle(
                            () => { String.recognizes() },
                            (caught) => {
                                observeRecognitionTask()
                                true
                            })
                    }
                    recognizeUnderTask: () => {
                        observeRecognitionTask()
                        accepted: recognize("abc")
                        rejected: recognize(1)
                        handled: guardedRecognition()
                        observeRecognitionTask()
                        accepted && (rejected == false) && handled
                    }
                    """, "builtin-recognition-task.protos", module);

            ProtosClosureValue entry = closure("recognizeUnderTask", module);

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                observed.clear();

                ProtosTask task = module.executionDomain().createTask(
                        null, current -> ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(
                                        entry, current, new Object[0], module)));

                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                assertEquals(Boolean.TRUE, task.result().orElseThrow());

                assertEquals(3, observed.size());

                for (ProtosTask actual : observed) {
                    assertSame(task, actual);
                }
            }

            assertEquals(Boolean.TRUE,
                    evaluate("recognize(\"abc\")", "recognition-ordinary.protos", module));

            assertEquals(Boolean.FALSE,
                    evaluate("recognize(1)", "recognition-ordinary.protos", module));
        });
    }

    @Test
    void taskDemandingCalleesKeepTheExactTaskAroundTaskFreeCallees() throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            List<ProtosTask> observed = new ArrayList<>();
            var currentWait = new java.util.concurrent.atomic.AtomicReference<ProtosFutureValue>();
            Object token = new ProtosObjectValue(ProtosObjectValue.rootObject());
            module.context().createLocalSlot("token", token);
            module.context().createLocalSlot("currentWait", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> currentWait.get()));
            module.context().createLocalSlot("observe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        observed.add(activation.taskForRuntime());
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    leaf: (value) => { value }
                    same: (left, right) => { left === right }
                    observing: (value) => { observe()\n value }
                    nested: (value) => { observing(leaf(value)) }
                    holder: { step: (value) => { observe()\n leaf(value) } }
                    captured: 5
                    capturing: (value) => { observe()\n captured }
                    escaping: () => { true.ifTrue(() => { observe()\n ^ leaf(3) })\n 0 }
                    guarded: () => {
                        Error.handle(() => { leaf(1)\n Error().signal() },
                            (caught) => { observe()\n 10 })
                    }
                    waiting: () => { currentWait().value()\n observe()\n leaf(1) }
                    outer: () => {
                        leaf(1) + observing(2) + nested(3) + holder.step(4) + capturing(0) + escaping() + guarded() + waiting()
                    }
                    """, "i115-task-demand.protos", module);
            assertTrue(functionRoot("leaf", module).taskObservationProvenAbsent());
            assertTrue(functionRoot("same", module).taskObservationProvenAbsent());
            for (String demanding : List.of(
                    "observing", "nested", "capturing", "escaping", "guarded", "waiting")) {
                assertFalse(functionRoot(demanding, module).taskObservationProvenAbsent(), demanding);
            }
            ProtosClosureValue outer = closure("outer", module);

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                currentWait.set(wait);
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(outer, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "round " + round);
                assertTrue(wait.resolve(ProtosNullValue.INSTANCE, module));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(), "round " + round);
                assertInteger(29, task.result().orElseThrow());
                assertEquals(7, observed.size(), "round " + round);
                for (ProtosTask seen : observed) {
                    assertSame(task, seen, "every observation sees the exact running Task");
                }
            }
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(token, evaluate("leaf(token)", "i115-task-free.protos", module));
                assertEquals(Boolean.TRUE, evaluate("same(token, token)", "i115-task-free.protos", module));
            }
            assertFalse(functionRoot("leaf", module)
                    .hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                    "a Task-free callee is never materialized");
        });
    }

    // ---- Call preparation separated from the physical invocation (I115) -----------

    /**
     * I115 A: the shared call preparation keeps an explicit function Task,
     * inherits the caller's Task otherwise, never overwrites a method's
     * methodHome, and prepares nothing when the callee admits omitting Task
     * transport.
     * Entries with and without a caller Task are covered.
     */
    @Test
    void callPreparationKeepsExplicitTaskInheritedTaskAndMethodHome() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosTask inherited = domain.createTask(null, current -> {});
            ProtosTask explicit = domain.createTask(null, current -> {});
            ProtosActivation owner = domainModule(module, domain);
            owner.attachTask(inherited);
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            ProtosBytecodeRootNode root =
                    (ProtosBytecodeRootNode) directTarget(callee).getRootNode();
            root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            assertFalse(root.admitsTaskTransportOmission(), "transport is required");
            ProtosClosureValue freeCallee = closure("(item) => { item }\n", module);
            ProtosBytecodeRootNode freeRoot =
                    (ProtosBytecodeRootNode) directTarget(freeCallee).getRootNode();

            for (ProtosActivation entry : new ProtosActivation[] {owner, module}) {
                ProtosTask callerTask = entry == owner ? inherited : null;
                Object[] callerHeader = ProtosFrameArguments.compactDirectClosureCallOne(
                        callerClosure, entry, null, SUPPLIED);
                var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                        callerHeader,
                        com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
                assertSame(callerTask, ProtosFrameArguments.admittedCompactTask(callerHeader));

                Object[] withExplicit =
                        ProtosFrameArguments.taskFunctionCallArguments(explicit, new Object[] {SUPPLIED});
                assertSame(explicit, prepare(frame, root, callee, withExplicit, null), "the explicit Task wins");
                assertSame(explicit, withExplicit[2]);
                assertSame(callee, withExplicit[0]);
                assertSame(ProtosReturnHome.unobservable(), withExplicit[4]);

                Object[] plain = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                assertSame(callerTask, prepare(frame, root, callee, plain, null), "the caller's Task is inherited");
                assertSame(callerTask, plain[2]);

                ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
                ProtosObjectValue methodHome = new ProtosObjectValue(ProtosObjectValue.rootObject());
                Object[] method = ProtosFrameArguments.methodCallArguments(
                        receiver, methodHome, new Object[] {SUPPLIED});
                assertSame(callerTask, prepare(frame, root, callee, method, null));
                assertSame(methodHome, method[2], "methodHome is never overwritten");
                assertSame(receiver, method[1]);
                if (callerTask != null) {
                    ProtosActivation exact = assertInstanceOf(ProtosActivation.class, method[3],
                            "a Task-owned method keeps an exact caller");
                    assertSame(callerTask, exact.taskForRuntime());
                }

                Object[] untransported =
                        ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                untransported[2] = explicit;
                if (freeRoot.admitsTaskTransportOmission()) {
                    unobservableFrom(frame, freeRoot, freeCallee, untransported, null);
                    assertSame(explicit, untransported[2], "B5[2] keeps what the site supplied");
                    assertSame(freeCallee, untransported[0]);
                    assertSame(ProtosReturnHome.unobservable(), untransported[4]);
                }
            }
        });
    }

    /**
     * I115 B: once the callee needs the exact caller, a deferred caller
     * header is published once and every later preparation transports that
     * same Activation; an already published caller keeps its identity.
     */
    @Test
    void callPreparationPublishesDeferredCallerOnceAndKeepsPublishedIdentity() throws Exception {
        withCore(module -> {
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            ProtosBytecodeRootNode root =
                    (ProtosBytecodeRootNode) directTarget(callee).getRootNode();
            root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);

            Object[] deferred = ProtosFrameArguments.compactDirectClosureCallOne(
                    callerClosure, module, null, SUPPLIED);
            assertUnpublished(deferred);
            var deferredFrame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    deferred, com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            ProtosActivation first = null;
            for (int round = 0; round < 3; round++) {
                Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                prepare(deferredFrame, root, callee, arguments, null);
                ProtosActivation transported =
                        assertInstanceOf(ProtosActivation.class, arguments[3]);
                if (first == null) {
                    first = transported;
                }
                assertSame(first, transported, "one Activation for the deferred caller");
                assertSame(first, ProtosFrameArguments.publishedActivation(deferred));
            }
            assertSameProvenance(module, first);

            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            var publishedFrame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(caller, directTarget(callerClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            for (int round = 0; round < 2; round++) {
                Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                prepare(publishedFrame, root, callee, arguments, null);
                assertSame(caller, arguments[3], "the published caller keeps its identity");
            }
        });
    }

    /**
     * I115 C: a callee that really suspends below a warm direct call site
     * resumes with its exact result and observes the owning Task, while
     * ordinary results through the same site never register a caller need.
     */
    @Test
    void suspensionAfterDirectCallKeepsContinuationAndOrdinaryResultsStayUnpublished()
            throws Exception {
        withCore(module -> {
            ProtosPrelude prelude = module.prelude().orElseThrow();
            List<ProtosTask> observed = new ArrayList<>();
            var currentWait = new java.util.concurrent.atomic.AtomicReference<ProtosFutureValue>();
            Object token = new ProtosObjectValue(ProtosObjectValue.rootObject());
            module.context().createLocalSlot("token", token);
            module.context().createLocalSlot("currentWait", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> currentWait.get()));
            module.context().createLocalSlot("observe", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        observed.add(activation.taskForRuntime());
                        return ProtosNullValue.INSTANCE;
                    }));
            evaluate("""
                    leafPlain: (value) => { value }
                    waitingOne: (value) => { r: currentWait().value()\n observe()\n r }
                    callOne: (f, value) => { f(value) }
                    outer: () => { callOne(waitingOne, 0) }
                    """, "i115-prepare-suspend.protos", module);
            enterCachedTier("callOne", module);
            ProtosClosureValue outer = closure("outer", module);
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                ProtosFutureValue wait =
                        new ProtosFutureValue(prelude.futurePrototype(), module.executionDomain());
                ProtosObjectValue resolved = new ProtosObjectValue(ProtosObjectValue.rootObject());
                currentWait.set(wait);
                observed.clear();
                ProtosTask task = module.executionDomain().createTask(null, current ->
                        ProtosBytecodeTaskExecution.executeRequest(
                                current,
                                ProtosCallRequest.taskEntry(outer, current, new Object[0], module)));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state(), "round " + round);
                assertTrue(wait.resolve(resolved, module));
                assertTrue(module.executionDomain().dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state(),
                        () -> "failure=" + task.failure());
                assertSame(resolved, task.result().orElseThrow(), "the original continuation resumed");
                assertEquals(1, observed.size());
                assertSame(task, observed.get(0), "the resumed callee observes its own Task");
            }
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(token, evaluate("callOne(leafPlain, token)",
                        "i115-prepare-ordinary.protos", module));
            }
            assertFalse(functionRoot("leafPlain", module)
                    .hasCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION),
                    "ordinary results force no caller publication");
        });
    }

    /**
     * I115 D: one warm call site reaches Closures that capture the homes of
     * distinct owner invocations while sharing one executable target, and an
     * owner of a fresh physical home. Each ^ reaches its exact owner through
     * the intermediate invocation, which never closes the captured home.
     */
    @Test
    void capturedAndPhysicalHomesStayExactAcrossSharedTargetPreparation() throws Exception {
        withCore(module -> {
            evaluate("""
                    callIt: (f, flag) => { f(flag) }
                    owner: (n) => {
                        escape: (flag) => {
                            flag.ifTrue() { ^n }
                            2
                        }
                        callIt(escape, false)
                        callIt(escape, true)
                        0
                    }
                    physical: (value) => {
                        escape: () => { ^value }
                        escape()
                        0
                    }
                    """, "i115-prepare-homes.protos", module);
            enterCachedTier("callIt", module);
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertInteger(round, evaluate("owner(" + round + ")\n",
                        "i115-prepare-homes-owner.protos", module));
                assertInteger(round, evaluate("callIt(physical, " + round + ")\n",
                        "i115-prepare-homes-physical.protos", module));
            }
        });
    }

    /**
     * I115 E: without a guest frame the explicit caller is transported and
     * supplies the Task; with a frame, the explicit structured caller still
     * wins and the frame's own caller header is never published.
     */
    @Test
    void hostAndStructuredEntriesKeepTheExplicitCallerThroughPreparation() throws Exception {
        withCore(module -> {
            ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
            ProtosTask task = domain.createTask(null, current -> {});
            ProtosActivation requested = domainModule(module, domain);
            requested.attachTask(task);
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosClosureValue callee = closure("(value) => { value }\n", module);
            ProtosBytecodeRootNode root =
                    (ProtosBytecodeRootNode) directTarget(callee).getRootNode();

            Object[] callerHeader = ProtosFrameArguments.compactDirectClosureCallOne(
                    callerClosure, module, null, SUPPLIED);
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    callerHeader, com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            for (boolean exactNeed : new boolean[] {false, true}) {
                if (exactNeed) {
                    root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
                }
                Object[] host = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                assertSame(task, prepare(null, root, callee, host, requested));
                assertSame(requested, host[3], "the host entry transports its explicit caller");
                assertSame(task, host[2]);

                Object[] structured =
                        ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
                assertSame(task, prepare(frame, root, callee, structured, requested));
                assertSame(requested, structured[3], "the structured caller wins (need=" + exactNeed + ")");
                assertUnpublished(callerHeader);
            }

            // A Task-less frame Activation yields to the explicit caller's Task.
            Object[] taskless = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            assertSame(task, prepare(frame, root, callee, taskless, requested));
            assertSame(task, taskless[2], "the explicit caller's Task is inherited");

            ProtosTask frameTask = domain.createTask(null, current -> {});
            ProtosActivation frameOwner = domainModule(module, domain);
            frameOwner.attachTask(frameTask);
            ProtosClosureValue taskedCallerClosure = closure("() => 1", module);
            Object[] taskedHeader = ProtosFrameArguments.compactDirectClosureCallOne(
                    taskedCallerClosure, frameOwner, null, SUPPLIED);
            var taskedFrame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    taskedHeader, com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            assertSame(frameTask, ProtosFrameArguments.admittedCompactTask(taskedHeader));

            // Frame Task A, explicit caller Task B: exactly B is inherited.
            Object[] overridden = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            assertSame(task, prepare(taskedFrame, root, callee, overridden, requested));
            assertSame(task, overridden[2]);
            assertSame(requested, overridden[3]);

            // Frame Task A, explicit caller without a Task: A is not inherited.
            ProtosActivation unowned = domainModule(module, domain);
            Object[] notInherited = ProtosFrameArguments.functionCallArguments(new Object[] {SUPPLIED});
            assertNull(prepare(taskedFrame, root, callee, notInherited, unowned));
            assertNotSame(frameTask, notInherited[2], "the frame's Task must not leak");
            assertNull(notInherited[2]);

            // An explicit B5[2] Task C survives a differently owned explicit caller.
            ProtosTask explicitTask = domain.createTask(null, current -> {});
            Object[] explicitEntry =
                    ProtosFrameArguments.taskFunctionCallArguments(explicitTask, new Object[] {SUPPLIED});
            assertSame(explicitTask, prepare(taskedFrame, root, callee, explicitEntry,
                    requested));
            assertSame(explicitTask, explicitEntry[2]);

            // A Task-owned method keeps methodHome and transports the explicit caller.
            ProtosObjectValue receiver = new ProtosObjectValue(ProtosObjectValue.rootObject());
            ProtosObjectValue methodHome = new ProtosObjectValue(ProtosObjectValue.rootObject());
            Object[] method = ProtosFrameArguments.methodCallArguments(
                    receiver, methodHome, new Object[] {SUPPLIED});
            assertSame(task, prepare(taskedFrame, root, callee, method, requested));
            assertSame(methodHome, method[2], "methodHome is preserved");
            assertSame(requested, method[3], "the explicit Task owner is transported");
            assertUnpublished(taskedHeader);
            assertTrue(module.task().isEmpty(), "no synthetic Activation adopted a Task");
        });
    }

    /**
     * I115 F: a site warmed while the callee admitted Task-transport
     * omission keeps its results after the callee registers an exact caller
     * need, and the next preparation transports the exact caller identity.
     */
    @Test
    void omittedTransportYieldsToLaterExactActivationNeed() throws Exception {
        withCore(module -> {
            Object token = new ProtosObjectValue(ProtosObjectValue.rootObject());
            module.context().createLocalSlot("token", token);
            evaluate("""
                    leafFree: (value) => { value }
                    callOne: (f, value) => { f(value) }
                    """, "i115-prepare-needs.protos", module);
            enterCachedTier("callOne", module);
            ProtosBytecodeRootNode freeRoot = functionRoot("leafFree", module);
            assertTrue(freeRoot.admitsTaskTransportOmission());
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(token, evaluate("callOne(leafFree, token)",
                        "i115-prepare-needs-before.protos", module));
            }
            freeRoot.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
            assertFalse(freeRoot.admitsTaskTransportOmission());
            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                assertSame(token, evaluate("callOne(leafFree, token)",
                        "i115-prepare-needs-after.protos", module));
            }

            ProtosClosureValue free = assertInstanceOf(
                    ProtosClosureValue.class, module.context().readLocalSlot("leafFree").orElseThrow());
            RootCallTarget freeTarget = directTarget(free);
            ProtosClosureValue callerClosure = closure("() => 0", module);
            ProtosActivation caller = ProtosActivation.forClosureInvocation(
                    callerClosure, List.of(), module.prelude().orElseThrow());
            var frame = com.oracle.truffle.api.Truffle.getRuntime().createVirtualFrame(
                    ProtosFrameArguments.publishedInvocation(caller, directTarget(callerClosure)),
                    com.oracle.truffle.api.frame.FrameDescriptor.newBuilder().build());
            Object[] header = ProtosFrameArguments.functionCallArguments(new Object[] {token});
            assertSame(token, unobservable(frame, freeRoot, freeTarget, free, header));
            assertSame(caller, header[3], "the exact caller identity is transported");
        });
    }

    /**
     * Prepares one header through the real UNOBSERVABLE invocation route and
     * returns the Task it transported: B5[2] of a function header, or the
     * Task of the exact caller a Task-owned method retains in B5[3].
     */
    private static ProtosTask prepare(
            com.oracle.truffle.api.frame.VirtualFrame frame,
            ProtosBytecodeRootNode root,
            ProtosClosureValue callee,
            Object[] arguments,
            Object explicitCaller) {
        unobservableFrom(frame, root, callee, arguments, explicitCaller);
        if (arguments[2] instanceof ProtosTask task) {
            return task;
        }
        if (arguments[2] == null) {
            return null;
        }
        return arguments[3] instanceof ProtosActivation caller ? caller.taskForRuntime() : null;
    }

    private static Object unobservableFrom(
            com.oracle.truffle.api.frame.VirtualFrame frame,
            ProtosBytecodeRootNode root,
            ProtosClosureValue callee,
            Object[] arguments,
            Object explicitCaller) {
        return ProtosFunctionCallDispatchers.invokeUnobservableHome(
                frame, null,
                ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                com.oracle.truffle.api.nodes.DirectCallNode.create(directTarget(callee)),
                root, callee, arguments, explicitCaller);
    }

    private static Object unobservable(
            com.oracle.truffle.api.frame.VirtualFrame frame,
            ProtosBytecodeRootNode root,
            RootCallTarget target,
            ProtosClosureValue callee,
            Object[] arguments) {
        return ProtosFunctionCallDispatchers.invokeUnobservableHome(
                frame, null,
                ProtosFunctionCallDispatchersFactory.PrepareInvocationTaskNodeGen.getUncached(),
                com.oracle.truffle.api.profiles.InlinedConditionProfile.getUncached(),
                com.oracle.truffle.api.nodes.DirectCallNode.create(target),
                root, callee, arguments, null);
    }

    private static void assertInteger(long expected, Object actual) {
        // Compact Truffle roots may return JVM primitive integers.
        if (actual instanceof Long number) {
            assertEquals(expected, number.longValue());
            return;
        }
        if (actual instanceof Integer number) {
            assertEquals(expected, number.longValue());
            return;
        }
        assertEquals(
                Long.toString(expected),
                com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                        .integerDecimalText(actual));
    }

    /** I115: the effective CallTarget the shared dispatcher enters for a source Closure. */
    private static RootCallTarget directTarget(ProtosClosureValue closure) {
        RootCallTarget target =
                ProtosClosureCallPreparation.functionCallTarget(
                        closure, ProtosLanguageContext.current());
        assertNotNull(target);
        return target;
    }

    private static boolean provenNonSuspending(RootCallTarget target) {
        return target != null
                && target.getRootNode() instanceof ProtosBytecodeRootNode root
                && root.provablyNonSuspendingBody();
    }

    private static boolean bytecodeTarget(RootCallTarget target) {
        return target != null && target.getRootNode() instanceof ProtosBytecodeRootNode;
    }

    /**
     * I115: the callee root of a root's single terminal Call1 site, read from
     * the DirectCallNode(s) its shared-dispatcher PIC installed.
     */
    private static ProtosBytecodeRootNode tailCallee(ProtosBytecodeRootNode root)
            throws Exception {
        List<RootCallTarget> targets = siteTargets(root);
        assertTrue(!targets.isEmpty(), "the terminal site has a direct entry");
        ProtosBytecodeRootNode callee = null;
        for (RootCallTarget target : targets) {
            ProtosBytecodeRootNode cached =
                    assertInstanceOf(ProtosBytecodeRootNode.class, target.getRootNode());
            if (callee != null) {
                assertSame(callee, cached, "one callee per site in this chain");
            }
            callee = cached;
        }
        return callee;
    }

    /** I115: the direct CallTargets of a function's single CallUnaryMethod site. */
    private static List<RootCallTarget> tierEntries(String function, ProtosActivation module)
            throws Exception {
        return siteTargets(functionRoot(function, module));
    }

    static List<RootCallTarget> siteTargets(ProtosBytecodeRootNode root) throws Exception {
        return siteTargets(root, "CallUnaryMethod");
    }

    static List<RootCallTarget> siteTargets(ProtosBytecodeRootNode root, String operation) throws Exception {
        List<RootCallTarget> targets = new ArrayList<>();

        for (var call : siteDirectCalls(root, operation)) {
            targets.add((RootCallTarget) call.getCallTarget());
        }

        return targets;
    }

    private static List<com.oracle.truffle.api.nodes.DirectCallNode> siteDirectCalls(
            ProtosBytecodeRootNode root, String operation) throws Exception {
        Node[] cachedNodes = (Node[]) field(root.getBytecodeNode(), "cachedNodes_");

        List<com.oracle.truffle.api.nodes.DirectCallNode> calls =
                new ArrayList<>();

        int sites = 0;
        for (Node node : cachedNodes) {
            if (node == null || !node.getClass().getSimpleName().startsWith(operation)) {
                continue;
            }
            sites++;
            collectDirectCalls(
                    node,
                    calls,
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
                    0);
        }
        assertEquals(1, sites, "expected exactly one " + operation + " site");
        return calls;
    }

    private static void assertLegalCallerPayload(Object payload) {
        assertTrue(payload == null
                        || payload instanceof ProtosPrelude
                        || payload instanceof ProtosActivation,
                () -> "illegal B5[3] payload: " + payload);
    }

    /** Whether the selected invocation operation owns an indirect call. */
    static boolean hasIndirectEntry(
            ProtosBytecodeRootNode root,
            String operationPrefix) throws Exception {
        Node[] cachedNodes = (Node[]) field(root.getBytecodeNode(), "cachedNodes_");
        java.util.Set<Object> seen =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int sites = 0;
        boolean indirect = false;
        for (Node node : cachedNodes) {
            if (node == null
                    || !node.getClass().getSimpleName().startsWith(operationPrefix)) {
                continue;
            }
            sites++;
            indirect |= findIndirect(node, seen, 0);
        }
        assertEquals(1, sites, "expected exactly one " + operationPrefix + " site");
        return indirect;
    }

    /* Walks only DSL-generated holders; never parents or roots. */
    private static boolean findIndirect(Object value, java.util.Set<Object> seen, int depth)
            throws ReflectiveOperationException {
        if (value == null || depth > 8 || !seen.add(value)) {
            return false;
        }
        if (value instanceof com.oracle.truffle.api.nodes.IndirectCallNode) {
            return true;
        }
        if (value instanceof com.oracle.truffle.api.nodes.RootNode
                || value instanceof com.oracle.truffle.api.bytecode.BytecodeNode
                || !value.getClass().getName().contains("Gen")) {
            return false;
        }
        for (Class<?> type = value.getClass();
                type != null && type != Node.class && type != Object.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        || field.getType().isPrimitive()) {
                    continue;
                }
                field.setAccessible(true);
                if (findIndirect(field.get(value), seen, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /* Walks only DSL-generated holders of the site; never parents or roots. */
    private static void collectDirectCalls(
            Object value,
            List<com.oracle.truffle.api.nodes.DirectCallNode> calls,
            java.util.Set<Object> seen,
            int depth)
            throws ReflectiveOperationException {
        if (value == null || depth > 8 || !seen.add(value)) {
            return;
        }
        if (value instanceof com.oracle.truffle.api.nodes.DirectCallNode direct) {
            calls.add(direct);
            return;
        }
        if (value instanceof com.oracle.truffle.api.nodes.RootNode
                || value instanceof com.oracle.truffle.api.bytecode.BytecodeNode
                || !value.getClass().getName().contains("Gen")) {
            return;
        }
        for (Class<?> type = value.getClass();
                type != null && type != Node.class && type != Object.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        || field.getType().isPrimitive()) {
                    continue;
                }
                field.setAccessible(true);
                collectDirectCalls(field.get(value), calls, seen, depth + 1);
            }
        }
    }

}
