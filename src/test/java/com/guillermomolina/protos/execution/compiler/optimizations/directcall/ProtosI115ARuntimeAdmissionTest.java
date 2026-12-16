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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosExecutionContextValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.runtime.control.ProtosReturnHome;
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.object.Shape;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;

/**
 * I115-A foundations for direct Closure admission and execution: the
 * Prelude-free {@code call} selection, the reusable canonical root
 * {@code Object.call} Shape/final-location certificate, and the per-definition executable facts a
 * later direct-call cache entry installs. These are structural assertions on
 * real guest-materialized Closures plus guest call sites whose results prove
 * the generic path still observes {@code call} overrides; nothing here
 * measures time or depends on compilation.
 */
final class ProtosI115ARuntimeAdmissionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final int PAST_CACHE_LIMITS = 12;

    @Test
    void dispatchedHeadersUseEffectiveProofAndBindOnlyFreshOwners() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            ProtosClosureValue plain = closure("() => 42", module);
            ProtosClosureValue returning = closure("() => ^42", module);
            for (ProtosClosureValue selected : List.of(plain, returning)) {
                selected.detachExecutionPlanForGlobalPublicationForRuntime();
                Object[] arguments = ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
                assertInteger(42, ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                        .execute(null, false, selected, arguments, module, null));
                ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, arguments[4]);
                if (selected == plain) {
                    assertSame(ProtosReturnHome.unobservable(), home);
                } else {
                    assertTrue(home.isMaterialized());
                    assertFalse(home.isActive());
                    assertNull(home.ownerTaskForRuntime());
                }
            }

            java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();
            module.context().createLocalSlot("probeHome", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        ProtosReturnHome home = ((ProtosClosureValue) supplied.get(0))
                                .returnHome().orElseThrow();
                        assertTrue(home.isActive());
                        assertSame(task, home.ownerTaskForRuntime());
                        probes.incrementAndGet();
                        return Long.valueOf(42);
                    }));
            ProtosClosureValue template = closure("() => { probeHome(() => ^42) }", module);
            ProtosClosureValue deferred = template.parallelProjectionDeferred(
                    template.capturedLexicalContexts(), template.capturedReceiver(),
                    module.prelude().orElseThrow(), () -> template.executionPlan().orElseThrow());
            Object[] deferredHeader = ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
            assertInteger(42, ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                    .execute(null, false, deferred, deferredHeader, module, null));
            assertEquals(1, probes.get());
            assertTrue(assertInstanceOf(ProtosReturnHome.class, deferredHeader[4]).isMaterialized());
            assertFalse(((ProtosReturnHome) deferredHeader[4]).isActive());

            ProtosReturnHome captured = new ProtosReturnHome();
            captured.bindOwnerTaskForRuntime(task);
            ProtosClosureValue child = new ProtosClosureValue(
                    plain.definition(), plain.capturedLexicalContexts(), plain.capturedReceiver(),
                    null, captured, module.prelude().orElseThrow(),
                    ProtosClosureCallPreparation.effectiveExecutionPlan(
                            plain, ProtosLanguageContext.current().languageForRuntime()));
            Object[] arguments = ProtosFrameArguments.functionCallArguments(new Object[0]);
            assertInteger(42, ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                    .execute(null, false, child, arguments, module, null));
            assertSame(captured, arguments[4]);
            assertTrue(captured.isActive());
            assertSame(task, captured.ownerTaskForRuntime());
        });
    }

    @Test
    void nonLocalReturnPayloadIdentitySurvivesCachedAndIndirectDispatch() throws Exception {
        withCore(module -> {
            Object token = new com.guillermomolina.protos.runtime.ProtosObjectValue(
                    com.guillermomolina.protos.runtime.ProtosObjectValue.rootObject());
            module.context().createLocalSlot("returnToken", token);
            ProtosClosureValue parent = closure("() => 42", module);
            var dispatch = new HeaderDispatchRoot(
                    ProtosLanguageContext.current().languageForRuntime(), module)
                    .getCallTarget();
            ProtosClosureValue cached = closure("() => ^returnToken", module);
            for (int i = 0; i < PAST_CACHE_LIMITS * 2; i++) {
                ProtosClosureValue selected = i < PAST_CACHE_LIMITS ? cached
                        : closure("() => { unused: " + i + "\n^returnToken }", module);
                Object[] header = ProtosFrameArguments.functionCallArguments(new Object[0]);
                Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                        parent, module, null, new Object[] {selected, header});
                caller[3] = null;
                assertSame(token, dispatch.call(caller));
                ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, header[4]);
                assertFalse(home.isActive());
                assertNull(home.ownerTaskForRuntime());
            }
        });
    }

    @Test
    void taskHeadersKeepIndependentCallerAndHomeContractsAcrossPicTiers() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            ProtosClosureValue parent = closure("() => 42", module);
            ProtosClosureValue template = closure("() => { unused: () => ^42\n42 }", module);
            var dispatch = new HeaderDispatchRoot(ProtosLanguageContext.current().languageForRuntime())
                    .getCallTarget();
            ProtosReturnHome previous = null;
            for (int tier = 0; tier < 3; tier++) {
                ProtosClosureValue same = null;
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    ProtosClosureValue body = tier == 2
                            ? closure("() => { unused: () => ^" + i + "\n42 }", module) : template;
                    ProtosClosureValue selected = tier == 0 && same != null ? same
                            : new ProtosClosureValue(body.definition(), body.capturedLexicalContexts(),
                                    body.capturedReceiver(), null, null,
                                    module.prelude().orElseThrow(), body.executionPlan().orElseThrow());
                    same = selected;
                    if (tier == 2) {
                        selected.detachExecutionPlanForGlobalPublicationForRuntime();
                    }
                    Object[] header = ProtosFrameArguments.functionCallArguments(new Object[0]);
                    Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                            parent, module, task, new Object[] {selected, header});
                    caller[3] = null;
                    assertInteger(42, dispatch.call(caller));
                    assertSame(parent, caller[0], "Task-only function transport does not publish");
                    assertNull(header[3]);
                    assertSame(task, header[5]);
                    ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, header[4]);
                    assertTrue(home.isMaterialized());
                    assertNotSame(previous, home);
                    assertFalse(home.isActive());
                    assertNull(home.ownerTaskForRuntime());
                    previous = home;
                }
            }
            ProtosClosureValue plain = closure("() => 42", module);
            ProtosReturnHome captured = new ProtosReturnHome();
            captured.bindOwnerTaskForRuntime(task);
            for (ProtosReturnHome capture : new ProtosReturnHome[] {null, captured}) {
                ProtosClosureValue selected = new ProtosClosureValue(
                        plain.definition(), plain.capturedLexicalContexts(), plain.capturedReceiver(),
                        null, capture, module.prelude().orElseThrow(), plain.executionPlan().orElseThrow());
                Object[] header = ProtosFrameArguments.functionCallArguments(new Object[0]);
                Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                        parent, module, task, new Object[] {selected, header});
                caller[3] = null;
                assertInteger(42, dispatch.call(caller));
                assertNull(header[3]);
                assertSame(task, header[5]);
                assertSame(capture == null ? ProtosReturnHome.unobservable() : captured, header[4]);
            }
            assertTrue(captured.isActive());
            assertSame(task, captured.ownerTaskForRuntime());
            Object[] taskFree = ProtosFrameArguments.functionCallArguments(new Object[0]);
            Object[] taskFreeCaller = ProtosFrameArguments.compactDirectClosureCall(
                    parent, module, null, new Object[] {plain, taskFree});
            taskFreeCaller[3] = null;
            assertInteger(42, dispatch.call(taskFreeCaller));
            assertSame(parent, taskFreeCaller[0]);
            assertNull(taskFree[2]);
            assertNull(taskFree[5]);
            assertNull(taskFree[3]);
            assertSame(ProtosReturnHome.unobservable(), taskFree[4]);
        });
    }

    /**
     * I115-A: the identity PIC mode is decided by the captured home first,
     * then by the proof of the supplied effective root; never by the
     * Closure's own plan, a Task or the lifecycle state of the home.
     */
    @Test
    void returnHomeModeFollowsCapturedHomeThenTheEffectiveRootProof() throws Exception {
        withCore(module -> {
            ProtosClosureValue plain = closure("() => 42", module);
            ProtosClosureValue returning = closure("() => { unused: () => ^42\n42 }", module);
            ProtosBytecodeRootNode plainRoot = effectiveRoot(plain);
            ProtosBytecodeRootNode returningRoot = effectiveRoot(returning);
            assertTrue(plainRoot.returnHomeProvenUnobservable());
            assertFalse(returningRoot.returnHomeProvenUnobservable());

            assertNull(plain.capturedReturnHomeOrNullForRuntime());
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                    ProtosFunctionCallDispatchers.classifyReturnHome(plain, plainRoot));
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                    ProtosFunctionCallDispatchers.classifyReturnHome(returning, returningRoot));
            // The proof is the supplied effective root's, not the Closure plan's.
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                    ProtosFunctionCallDispatchers.classifyReturnHome(plain, returningRoot));
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                    ProtosFunctionCallDispatchers.classifyReturnHome(plain, null));

            ProtosReturnHome physical = new ProtosReturnHome();
            ProtosClosureValue captured = withCapturedHome(plain, physical, module);
            ProtosClosureValue marker =
                    withCapturedHome(returning, ProtosReturnHome.unobservable(), module);
            for (ProtosBytecodeRootNode root : java.util.Arrays.asList(plainRoot, returningRoot, null)) {
                // A proven root never turns a captured physical home into a virtual one.
                assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.CAPTURED,
                        ProtosFunctionCallDispatchers.classifyReturnHome(captured, root));
                // A captured marker is kept even when the root proof is absent.
                assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                        ProtosFunctionCallDispatchers.classifyReturnHome(marker, root));
            }
            assertSame(physical, captured.capturedReturnHomeOrNullForRuntime());
            assertSame(ProtosReturnHome.unobservable(), marker.capturedReturnHomeOrNullForRuntime());
            assertTrue(physical.isActive());
            assertNull(physical.ownerTaskForRuntime());

            physical.closeOwned();
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.CAPTURED,
                    ProtosFunctionCallDispatchers.classifyReturnHome(captured, plainRoot),
                    "an inactive captured home is still captured");
            ProtosClosureValue primitiveMarker = withCapturedHome(plain,
                    ProtosReturnHome.unobservableAcceptingPrimitiveResultForRuntime(), module);
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.CAPTURED,
                    ProtosFunctionCallDispatchers.classifyReturnHome(primitiveMarker, plainRoot),
                    "only the canonical marker selects the virtual route");

            // An immediate method invocation never runs under a captured home:
            // only the effective root's proof decides between the marker and a
            // fresh physical home.
            for (ProtosClosureValue selected : List.of(captured, marker, primitiveMarker)) {
                assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                        ProtosFunctionCallDispatchers.classifyReturnHome(selected, plainRoot, true));
                assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                        ProtosFunctionCallDispatchers.classifyReturnHome(
                                selected, returningRoot, true));
                assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                        ProtosFunctionCallDispatchers.classifyReturnHome(selected, null, true));
            }
            assertSame(physical, captured.capturedReturnHomeOrNullForRuntime(),
                    "classification never replaces the captured home");
        });
    }

    /**
     * I115-A: one warm identity PIC entry per Closure keeps its mode's exact
     * header and lifecycle on every call; the Task travels in every mode.
     */
    @Test
    void identityPicKeepsEachReturnHomeModeAcrossRepeatedCalls() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            java.util.concurrent.atomic.AtomicInteger probes =
                    new java.util.concurrent.atomic.AtomicInteger();
            module.context().createLocalSlot("probeOwnedHome", ProtosClosureValue.externalClosure(
                    (activation, supplied) -> {
                        ProtosReturnHome home = ((ProtosClosureValue) supplied.get(0))
                                .capturedReturnHomeOrNullForRuntime();
                        assertTrue(home.isMaterialized());
                        assertTrue(home.isActive());
                        assertSame(task, home.ownerTaskForRuntime());
                        probes.incrementAndGet();
                        return Long.valueOf(42);
                    }));
            ProtosClosureValue parent = closure("() => 42", module);
            ProtosClosureValue virtual = closure("() => 42", module);
            ProtosClosureValue owned = closure("() => { probeOwnedHome(() => ^42) }", module);
            ProtosClosureValue template = closure("() => { unused: () => ^42\n42 }", module);
            ProtosReturnHome outer = new ProtosReturnHome();
            outer.bindOwnerTaskForRuntime(task);
            ProtosClosureValue captured = withCapturedHome(template, outer, module);
            ProtosClosureValue marker =
                    withCapturedHome(template, ProtosReturnHome.unobservable(), module);
            for (ProtosClosureValue selected : List.of(virtual, owned, captured, marker)) {
                // Host-caller mode: an owning callee that materializes its own
                // Activation needs an explicit caller, not stack recovery.
                var dispatch = new HeaderDispatchRoot(
                        ProtosLanguageContext.current().languageForRuntime(), module)
                        .getCallTarget();
                ProtosReturnHome previous = null;
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    Object[] header =
                            ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
                    Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                            parent, module, null, new Object[] {selected, header});
                    caller[3] = null;
                    assertInteger(42, dispatch.call(caller));
                    if (selected == owned) {
                        // The capturing body publishes its own Activation into
                        // slot 0 only; the Task and home slots are unchanged.
                        assertInstanceOf(ProtosActivation.class, header[0]);
                    } else {
                        assertSame(selected, header[0], "an ordinary call publishes nothing");
                    }
                    assertSame(task, header[5], "the Task travels in every mode");
                    assertSame(parent, caller[0], "the caller is not published");
                    ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, header[4]);
                    if (selected == owned) {
                        assertTrue(home.isMaterialized());
                        assertNotSame(previous, home, "each owning invocation has its own home");
                        assertFalse(home.isActive());
                        assertNull(home.ownerTaskForRuntime());
                    } else if (selected == captured) {
                        assertSame(outer, home);
                    } else {
                        assertSame(ProtosReturnHome.unobservable(), home);
                    }
                    previous = home;
                }
            }
            assertEquals(PAST_CACHE_LIMITS, probes.get());
            assertTrue(outer.isActive(), "the inner Closure never closes its owner's home");
            assertSame(task, outer.ownerTaskForRuntime());
        });
    }

    /**
     * I115-A: Closures sharing one CallTarget but capturing different homes
     * saturate the identity PIC and reach the target tier, and distinct
     * definitions reach the megamorphic tier; neither reuses the mode of the
     * first Closure.
     */
    @Test
    void targetAndMegamorphicTiersSelectTheHomePerClosure() throws Exception {
        for (boolean distinctDefinitions : new boolean[] {false, true}) {
            withCore(module -> {
                var task = module.executionDomain().createTask(null, current -> {});
                ProtosClosureValue parent = closure("() => 42", module);
                ProtosClosureValue template = closure("() => { unused: () => ^42\n42 }", module);
                ProtosReturnHome outer = new ProtosReturnHome();
                outer.bindOwnerTaskForRuntime(task);
                ProtosReturnHome[] captures = {outer, null, ProtosReturnHome.unobservable()};
                var dispatch = new HeaderDispatchRoot(
                        ProtosLanguageContext.current().languageForRuntime()).getCallTarget();
                ProtosReturnHome previous = null;
                for (int i = 0; i < PAST_CACHE_LIMITS * 2; i++) {
                    ProtosClosureValue body = distinctDefinitions
                            ? closure("() => { unused: () => ^" + i + "\n42 }", module) : template;
                    ProtosReturnHome capture = captures[i % captures.length];
                    ProtosClosureValue selected = withCapturedHome(body, capture, module);
                    Object[] header = ProtosFrameArguments.functionCallArguments(new Object[0]);
                    Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                            parent, module, task, new Object[] {selected, header});
                    caller[3] = null;
                    assertInteger(42, dispatch.call(caller));
                    assertSame(task, header[5]);
                    ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, header[4]);
                    if (capture == null) {
                        assertTrue(home.isMaterialized());
                        assertNotSame(previous, home);
                        assertNotSame(outer, home);
                        assertFalse(home.isActive());
                        assertNull(home.ownerTaskForRuntime());
                    } else {
                        assertSame(capture, home);
                    }
                    previous = home;
                }
                assertTrue(outer.isActive());
                assertSame(task, outer.ownerTaskForRuntime());
            });
        }
    }

    /**
     * The single guarded invocation site: an ordinary Closure with an
     * unobservable home returns normally through the identity, shared-target
     * (direct) and megamorphic (indirect) tiers without publishing an
     * Activation or materializing a home.
     */
    @Test
    void unobservableHomeCompletesNormallyAcrossAllPicTiers() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            ProtosClosureValue parent = closure("() => 42", module);
            ProtosClosureValue template = closure("() => 42", module);
            var dispatch = new HeaderDispatchRoot(
                    ProtosLanguageContext.current().languageForRuntime(), module)
                    .getCallTarget();
            for (int tier = 0; tier < 3; tier++) {
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    ProtosClosureValue selected = switch (tier) {
                        case 0 -> template;
                        case 1 -> withCapturedHome(template, null, module);
                        default -> closure("() => " + (42 + i), module);
                    };
                    long expected = tier == 2 ? 42 + i : 42;
                    Object[] header =
                            ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
                    Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                            parent, module, null, new Object[] {selected, header});
                    caller[3] = null;
                    assertInteger(expected, dispatch.call(caller));
                    assertSame(selected, header[0], "no Activation is published");
                    assertSame(task, header[5]);
                    assertSame(parent, caller[0], "the caller is not published");
                    assertSame(ProtosReturnHome.unobservable(), header[4]);
                    assertFalse(((ProtosReturnHome) header[4]).isMaterialized());
                }
            }
        });
    }

    /**
     * A non-local return raised by an inner Closure is consumed by its owning
     * invocation in the single guarded call site, on every PIC tier: the
     * transferred value wins over the trailing expression, the owned home is
     * closed and every invocation owns an independent home.
     */
    @Test
    void ownedHomeConsumesItsNonLocalReturnAcrossAllPicTiers() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            evaluate("invokeInner: (f) => { f() }\n", "owned-home-helper.protos", module);
            ProtosClosureValue parent = closure("() => 42", module);
            ProtosClosureValue template =
                    closure("() => { invokeInner(() => { ^7 })\n99 }", module);
            var dispatch = new HeaderDispatchRoot(
                    ProtosLanguageContext.current().languageForRuntime(), module)
                    .getCallTarget();
            ProtosReturnHome previous = null;
            for (int tier = 0; tier < 3; tier++) {
                for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                    ProtosClosureValue selected = switch (tier) {
                        case 0 -> template;
                        case 1 -> withCapturedHome(template, null, module);
                        default -> closure(
                                "() => { invokeInner(() => { ^" + (100 + i) + " })\n99 }", module);
                    };
                    long expected = tier == 2 ? 100 + i : 7;
                    Object[] header =
                            ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
                    Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                            parent, module, null, new Object[] {selected, header});
                    caller[3] = null;
                    assertInteger(expected, dispatch.call(caller));
                    assertSame(task, header[5], "the Task is inherited unchanged");
                    assertSame(parent, caller[0], "the caller is not published");
                    ProtosReturnHome home = assertInstanceOf(ProtosReturnHome.class, header[4]);
                    assertTrue(home.isMaterialized());
                    assertNotSame(previous, home, "each owning invocation has its own home");
                    assertFalse(home.isActive(), "the owner closed its home");
                    assertNull(home.ownerTaskForRuntime());
                    previous = home;
                }
            }
        });
    }

    /**
     * A Closure carrying another invocation's home never consumes the
     * transfer aimed at that owner: the exact non-local return propagates out
     * of the intermediate call, on every PIC tier, and the outer home stays
     * active and bound to its Task.
     */
    @Test
    void capturedHomePropagatesTheTransferAcrossAllPicTiers() throws Exception {
        withCore(module -> {
            var task = module.executionDomain().createTask(null, current -> {});
            ProtosClosureValue parent = closure("() => 42", module);
            ProtosClosureValue template = closure("() => { ^7 }", module);
            ProtosReturnHome outer = new ProtosReturnHome();
            outer.bindOwnerTaskForRuntime(task);
            ProtosClosureValue same = withCapturedHome(template, outer, module);
            var dispatch = new HeaderDispatchRoot(
                    ProtosLanguageContext.current().languageForRuntime(), module)
                    .getCallTarget();
            try {
                for (int tier = 0; tier < 3; tier++) {
                    for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                        ProtosClosureValue selected = switch (tier) {
                            case 0 -> same;
                            case 1 -> withCapturedHome(template, outer, module);
                            default -> withCapturedHome(
                                    closure("() => { ^" + (100 + i) + " }", module), outer, module);
                        };
                        long expected = tier == 2 ? 100 + i : 7;
                        Object[] header =
                                ProtosFrameArguments.taskFunctionCallArguments(task, new Object[0]);
                        Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                                parent, module, null, new Object[] {selected, header});
                        caller[3] = null;
                        var transfer = assertThrows(
                                com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException.class,
                                () -> dispatch.call(caller));
                        assertSame(outer, transfer.target(), "the transfer keeps its owner");
                        assertInteger(expected, transfer.value());
                        assertSame(outer, header[4]);
                        assertSame(task, header[5]);
                        assertTrue(outer.isActive(), "the intermediate call never closes the owner");
                        assertSame(task, outer.ownerTaskForRuntime());
                    }
                }
            } finally {
                outer.closeOwned();
            }
            assertFalse(outer.isActive(), "the owner closes its home after the scenario");
            assertNull(outer.ownerTaskForRuntime());
        });
    }

    /**
     * One Closure (and one CallTarget) reached alternately as an immediate
     * method and as an ordinary Closure, through the identity, shared-target
     * and megamorphic tiers, Task-owned and Task-free, then uncached. The
     * ordinary role keeps the captured home by identity; the method role owns
     * a fresh physical home (active and bound to the invoking Task while it
     * runs, closed on completion) or, under a proven-unobservable root, the
     * shared marker. The captured home is never consumed, closed or rebound.
     */
    @Test
    void methodAndOrdinaryRolesOfOneClosureSelectIndependentHomes() throws Exception {
        for (boolean taskOwned : new boolean[] {false, true}) {
            withCore(module -> {
                var task = taskOwned
                        ? module.executionDomain().createTask(null, current -> {}) : null;
                ProtosReturnHome outer = new ProtosReturnHome();
                if (task != null) {
                    outer.bindOwnerTaskForRuntime(task);
                }
                ProtosReturnHome[] observed = new ProtosReturnHome[1];
                Object[] observedOwner = new Object[1];
                Object invokingTask = taskOwned ? task : module.taskForRuntime();
                module.context().createLocalSlot("probeMethodHome", ProtosClosureValue.externalClosure(
                        (activation, supplied) -> {
                            ProtosReturnHome home = ((ProtosClosureValue) supplied.get(0))
                                    .capturedReturnHomeOrNullForRuntime();
                            assertTrue(home.isMaterialized());
                            assertTrue(home.isActive(), "the effective home is active while it runs");
                            observed[0] = home;
                            observedOwner[0] = home.ownerTaskForRuntime();
                            return Long.valueOf(0);
                        }));
                ProtosObjectValue receiver = assertInstanceOf(ProtosObjectValue.class,
                        evaluate("Object {}\n", "i115-method-receiver.protos", module));
                ProtosClosureValue parent = closure("() => 42", module);
                ProtosClosureValue returningTemplate =
                        closure("() => {\n    probeMethodHome(() => { ^0 })\n    ^7\n}", module);
                ProtosClosureValue quietTemplate = closure("() => 7", module);
                ProtosClosureValue returning = withCapturedHome(returningTemplate, outer, module);
                ProtosClosureValue quiet = withCapturedHome(quietTemplate, outer, module);
                ProtosActivation explicitCaller = ProtosActivation.forClosureInvocation(
                        parent, List.of(), module.prelude().orElseThrow(),
                        module.actorModuleState(), module.currentModuleKey().orElse(null),
                        module.executionDomain());
                if (task != null) {
                    explicitCaller.attachTask(task);
                }
                ProtosLanguage language =
                        ProtosLanguageContext.current().languageForRuntime();
                CallTarget observableDispatch =
                        new HeaderDispatchRoot(language, explicitCaller).getCallTarget();
                CallTarget quietDispatch =
                        new HeaderDispatchRoot(language, explicitCaller).getCallTarget();
                ProtosReturnHome previous = null;
                try {
                    for (int tier = 0; tier < 4; tier++) {
                        for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                            boolean method = i % 2 == 0;
                            boolean observable = (i / 2) % 2 == 0;
                            CallTarget dispatch = observable
                                    ? observableDispatch : quietDispatch;
                            ProtosClosureValue selected = switch (tier) {
                                case 0, 3 -> observable ? returning : quiet;
                                case 1 -> withCapturedHome(
                                        observable ? returningTemplate : quietTemplate, outer, module);
                                default -> withCapturedHome(closure(observable
                                        ? "() => {\n    probeMethodHome(() => { ^0 })\n    ^"
                                                + (100 + i) + "\n}"
                                        : "() => " + (100 + i), module), outer, module);
                            };
                            long expected = tier == 2 ? 100 + i : 7;
                            int tierIndex = tier;
                            Object[] header = ProtosFrameArguments.functionCallArguments(new Object[0]);
                            if (method) {
                                ProtosFrameArguments.bindMethod(header, receiver, receiver);
                            }
                            observed[0] = null;
                            if (!method && observable) {
                                // The ordinary role runs under, and returns to, the captured home.
                                var transfer = assertThrows(
                                        com.guillermomolina.protos.runtime.control.ProtosNonLocalReturnException.class,
                                        () -> dispatchInTier(tierIndex, dispatch, parent, module,
                                                task, selected, header));
                                assertSame(outer, transfer.target());
                                assertInteger(expected, transfer.value());
                                assertSame(outer, header[4]);
                                assertSame(outer, observed[0]);
                                assertSame(task, observedOwner[0]);
                            } else {
                                assertInteger(expected, dispatchInTier(
                                        tierIndex, dispatch, parent, module, task, selected, header));
                                ProtosReturnHome home =
                                        assertInstanceOf(ProtosReturnHome.class, header[4]);
                                if (!method) {
                                    assertSame(outer, home, "an ordinary call keeps the capture");
                                } else if (observable) {
                                    assertTrue(home.isMaterialized());
                                    assertNotSame(outer, home);
                                    assertNotSame(previous, home, "each method call owns its home");
                                    assertSame(home, observed[0]);
                                    assertSame(invokingTask, observedOwner[0],
                                            "the method home belongs to the invoking Task");
                                    assertFalse(home.isActive(), "the method closed its home");
                                    assertNull(home.ownerTaskForRuntime());
                                    previous = home;
                                } else {
                                    assertSame(ProtosReturnHome.unobservable(), home,
                                            "a proven-unobservable method allocates no home");
                                }
                            }
                            assertTrue(outer.isActive(), "the captured home is never closed");
                            assertSame(task, outer.ownerTaskForRuntime(),
                                    "the captured home is never rebound");
                            assertSame(outer, selected.capturedReturnHomeOrNullForRuntime());
                        }
                    }
                } finally {
                    outer.closeOwned();
                }
            });
        }
    }

    /**
     * Tiers 0-2 enter the adopted cached site from a compact caller frame;
     * tier 3 is the uncached dispatcher with an explicit caller Activation
     * carrying the same Task.
     */
    private static Object dispatchInTier(
            int tier,
            CallTarget dispatch,
            ProtosClosureValue parent,
            ProtosActivation module,
            com.guillermomolina.protos.runtime.ProtosTask task,
            ProtosClosureValue selected,
            Object[] header) {
        if (tier < 3) {
            Object[] caller = ProtosFrameArguments.compactDirectClosureCall(
                    parent, module, task, new Object[] {selected, header});
            return dispatch.call(caller);
        }
        ProtosActivation caller = ProtosActivation.forClosureInvocation(
                parent, List.of(), module.prelude().orElseThrow(),
                module.actorModuleState(), module.currentModuleKey().orElse(null),
                module.executionDomain());
        com.guillermomolina.protos.runtime.ProtosTask callerTask =
                task != null ? task : module.taskForRuntime();
        if (callerTask != null) {
            caller.attachTask(callerTask);
        }
        return ProtosFunctionCallDispatchersFactory.CallNodeGen.getUncached()
                .execute(null, false, selected, header, caller, null);
    }

    private static ProtosBytecodeRootNode effectiveRoot(ProtosClosureValue closure) {
        return assertInstanceOf(ProtosBytecodeRootNode.class,
                ProtosClosureCallPreparation.functionCallTarget(
                        closure, ProtosLanguageContext.current()).getRootNode());
    }

    private static ProtosClosureValue withCapturedHome(
            ProtosClosureValue template, ProtosReturnHome home, ProtosActivation module) {
        return new ProtosClosureValue(
                template.definition(), template.capturedLexicalContexts(),
                template.capturedReceiver(), null, home, module.prelude().orElseThrow(),
                template.executionPlan().orElseThrow());
    }

    /** Component fixture exercising one adopted shared-dispatch site. */
    private static final class HeaderDispatchRoot extends com.oracle.truffle.api.nodes.RootNode {
        @Child private ProtosFunctionCallDispatchers.CallNode dispatch =
                ProtosFunctionCallDispatchersFactory.CallNodeGen.create();

        private final ProtosActivation hostCaller;

        HeaderDispatchRoot(ProtosLanguage language) {
            this(language, null);
        }

        HeaderDispatchRoot(ProtosLanguage language, ProtosActivation hostCaller) {
            super(language);
            this.hostCaller = hostCaller;
        }

        @Override
        public Object execute(com.oracle.truffle.api.frame.VirtualFrame frame) {
            Object[] caller = frame.getArguments();
            // This fixture is not a semantic source root, so host entries
            // supply their caller explicitly rather than asking for stack recovery.
            int suppliedOffset = ProtosFrameArguments.SUPPLIED_ARGUMENT_OFFSET;
            return dispatch.execute(hostCaller == null ? frame : null,
                    false, caller[suppliedOffset],
                    (Object[]) caller[suppliedOffset + 1], hostCaller, null);
        }
    }

    @Test
    void nonLocalReturnsSurviveAllDispatcherTiers() throws Exception {
        withCore(module -> {
            evaluate("""
                    invoke: (f, value) => { f(value) }
                    same: (value) => { ^value }
                    owner: (value) => {
                        invoke((v) => { ^v }, value)
                        0
                    }
                    """, "i115-home-tiers.protos", module);
            closure("invoke", module).executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting().getBytecodeNode().setUncachedThreshold(0);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(42, evaluate("invoke(same, 42)", "i115-home-identity.protos", module));
                assertInteger(42, evaluate("owner(42)", "i115-home-captured.protos", module));
                assertInteger(42, evaluate("invoke((v) => { ^v }, 42)",
                        "i115-home-distinct-" + i + ".protos", module));
            }
        });
    }


    /**
     * I115: one call site through the shared dispatcher's three tiers
     * (FunctionCachedCallNode): a repeated Closure (identity), fresh Closures
     * of one definition (code root, each with its own captures) and distinct
     * definitions past the cache limits (megamorphic, IndirectCallNode). The
     * selected CallTarget belongs to the entered Context.
     */
    @Test
    void sharedDispatcherPicKeepsResultsAcrossIdentityRootAndMegamorphicTiers()
            throws Exception {
        withCore(module -> {
            evaluate("""
                    callOne: (f, value) => { f(value) }
                    make: (seed) => { (value) => { seed + value } }
                    same: make(1)
                    """, "i115-pic-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(11, evaluate("callOne(same, 10)\n", "i115-pic-identity.protos", module));
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(10 + i,
                        evaluate("callOne(make(" + i + "), 10)\n", "i115-pic-root.protos", module));
            }
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(1 + i,
                        evaluate("callOne((value) => { value + " + i + " }, 1)\n",
                                "i115-pic-megamorphic.protos", module));
            }
            assertInteger(11, evaluate("callOne(same, 10)\n", "i115-pic-after.protos", module));

            ProtosLanguageContext context = ProtosLanguageContext.current();
            RootCallTarget target =
                    ProtosClosureCallPreparation.functionCallTarget(closure("same\n", module), context);
            assertNotNull(target);
            assertSame(
                    context.languageForRuntime(),
                    target.getRootNode().getLanguage(ProtosLanguage.class),
                    "the CallTarget belongs to the entered Context");
            assertTrue(closure("same\n", module).codeStableAssumptionForRuntime().isValid());
        });
    }


    @Test
    void factorialLocalTypeProfilesAcrossRecursiveCalls()
            throws Exception {
        withCore(module -> {
            evaluate("""
                    factorial: (n) => {
                        result: 1
                        (n > 1).ifTrue() {
                            result = n * factorial(n - 1)
                        }
                        result
                    }
                    """, "i115-factorial-definition.protos", module);

            ProtosClosureValue factorial =
                    assertInstanceOf(
                            ProtosClosureValue.class,
                            module.context()
                                    .readLocalSlot("factorial")
                                    .orElseThrow());

            ProtosBytecodeRootNode root = effectiveRoot(factorial);

            System.out.println(
                    "FACTORIAL_ROOT=" + root);

            System.out.println(
                    "FACTORIAL_TARGET=" + root.getCallTarget());

            printFactorialProfiles(root, "BEFORE_FIRST_CALL");

            int[] inputs = {0, 1, 5, 20};

            long[] expected = {
                    1L,
                    1L,
                    120L,
                    2432902008176640000L
            };

            String[] sources = {
                    "zero",
                    "one",
                    "five",
                    "twenty"
            };

            for (int index = 0; index < inputs.length; index++) {
                String phase = sources[index];

                System.out.println(
                        "FACTORIAL_PHASE_BEGIN=" + phase);

                assertInteger(
                        expected[index],
                        evaluate(
                                "factorial(" + inputs[index] + ")\n",
                                "i115-factorial-" + phase + ".protos",
                                module));

                printFactorialProfiles(root, "AFTER_" + phase);

                System.out.println(
                        "FACTORIAL_PHASE_END=" + phase);
            }

            System.out.println("FACTORIAL_STEADY_BEGIN");

            for (int round = 0; round < PAST_CACHE_LIMITS; round++) {
                System.out.println(
                        "FACTORIAL_STEADY_ROUND=" + round);

                assertInteger(
                        2432902008176640000L,
                        evaluate(
                                "factorial(20)\n",
                                "i115-factorial-twenty.protos",
                                module));

                assertSame(root, effectiveRoot(factorial));

                printFactorialProfiles(
                        root, "STEADY_" + round);
            }

            System.out.println("FACTORIAL_STEADY_END");
            System.out.println("FACTORIAL_RESULT_IDENTITY=PASS");
        });
    }

    private static void printFactorialProfiles(
            ProtosBytecodeRootNode root,
            String phase) {

        var bytecode = root.getBytecodeNode();

        for (var local : bytecode.getLocals()) {
            System.out.println(
                    "FACTORIAL_LOCAL"
                    + " phase=" + phase
                    + " index=" + local.getLocalIndex()
                    + " offset=" + local.getLocalOffset()
                    + " name=" + local.getName()
                    + " start=" + local.getStartIndex()
                    + " end=" + local.getEndIndex()
                    + " profile=" + local.getTypeProfile());
        }

        if (phase.equals("BEFORE_FIRST_CALL")
                || phase.equals("AFTER_five")
                || phase.equals("STEADY_11")) {

            for (var instruction : bytecode.getInstructions()) {
                System.out.println(
                        "FACTORIAL_INSTRUCTION"
                        + " phase=" + phase
                        + " bci=" + instruction.getBytecodeIndex()
                        + " name=" + instruction.getName()
                        + " instruction=" + instruction);
            }
        }
    }

    @Test
    void i115FactorialUsesDynamicBooleanControl() throws Exception {
        withCore(module -> {
            evaluate("""
                    factorial: (n) => {
                        result: 1
                        (n > 1).ifTrue() {
                            result = n * factorial(n - 1)
                        }
                        result
                    }
                    """, "i115-factorial-definition.protos", module);

            assertInteger(
                    1,
                    evaluate("factorial(0)\n",
                            "i115-factorial-zero.protos", module));
            assertInteger(
                    1,
                    evaluate("factorial(1)\n",
                            "i115-factorial-one.protos", module));
            assertInteger(
                    120,
                    evaluate("factorial(5)\n",
                            "i115-factorial-five.protos", module));
            assertInteger(
                    2432902008176640000L,
                    evaluate("factorial(20)\n",
                            "i115-factorial-twenty.protos", module));
        });
    }

    @Test
    void i115BooleanControlUsesSameSemanticsForDynamicReceivers()
            throws Exception {
        withCore(module -> {
            evaluate("""
                    choose: (n) => {
                        result: 10
                        (n > 1).ifTrue() {
                            result = result + 7
                        }
                        result
                    }
                    """, "i115-boolean-definition.protos", module);

            assertInteger(
                    10,
                    evaluate("choose(0)\n",
                            "i115-boolean-false.protos", module));
            assertInteger(
                    17,
                    evaluate("choose(2)\n",
                            "i115-boolean-true.protos", module));

            assertInteger(
                    42,
                    evaluate("true.ifTrue(() => { 42 })\n",
                            "i115-literal-true.protos", module));

            assertSame(
                    ProtosNullValue.INSTANCE,
                    evaluate("false.ifTrue(() => { 42 })\n",
                            "i115-literal-false.protos", module));
        });
    }

    @Test
    void completedCreatorCapturesShareOneDeferredOwnerContext() throws Exception {
        withCore(module -> {
            evaluate("""
                    makeDurable: (seed) => {
                        f: (value) => { later + value }
                        later: seed
                        f
                    }
                    durable: makeDurable(7)
                    """, "i115a-durable-owner.protos", module);
            // `later` is declared after the Closure, so the Closure uses its
            // creator's Context (a cell-only Closure would not: PLAT066-C).
            ProtosClosureValue escaped = closure("durable", module);
            var environment = escaped.capturedLexicalEnvironmentForRuntime();
            assertNotNull(environment);
            assertTrue(environment.isDeferredForRuntime());
            ProtosActivation owner = environment.deferredOwnerForRuntime();
            assertNull(owner.materializedContextOrNullForRuntime());
            assertSame(environment, owner.lexicalEnvironmentForClosureCapture());
            ProtosObjectValue observed = environment.context();
            assertSame(observed, owner.context());
            assertSame(observed, escaped.capturedLexicalContexts().get(0));
            assertSame(observed, environment.context());
            assertInteger(12, evaluate("durable(5)", "i115a-durable-read.protos", module));
        });
    }

    @Test
    void freshClosuresOfOneDefinitionShareExecutableFactsButNotCaptures() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: (seed) => {
                        f: (value) => { later + value }
                        later: seed
                        f
                    }
                    first: make(1)
                    second: make(2)
                    """, "i115a-fresh-define.protos", module);
            ProtosClosureValue first = closure("first\n", module);
            ProtosClosureValue second = closure("second\n", module);
            assertNotSame(first, second);
            assertSame(first.definition(), second.definition());

            ProtosClosureExecutionPlan template = first.preparedExecutionPlanOrNullForRuntime();
            assertNotNull(template);
            assertSame(template, second.preparedExecutionPlanOrNullForRuntime());
            assertSame(first.definition(), template.definitionForRuntime());

            ProtosLanguageContext context = ProtosLanguageContext.current();
            DispatchFacts firstFacts =
                    dispatchFacts(
                            first, context);
            DispatchFacts secondFacts =
                    dispatchFacts(
                            second, context);
            assertNotNull(firstFacts);
            assertNotNull(secondFacts);
            assertSame(first.definition(), firstFacts.definition());
            assertSame(template, firstFacts.template());
            assertSame(template, firstFacts.effectivePlan());
            assertSame(context, firstFacts.enteredContext());
            assertFalse(firstFacts.projectionRequired());
            assertSame(template.bytecodeActivationTargetForComposition(), firstFacts.target());
            assertSame(firstFacts.target(), secondFacts.target());
            // I115: the dispatcher's function path does not depend on the root
            // Object.call certificate (approved D013 divergence).

            // Captures and receivers stay per instance.
            assertNotSame(first.capturedLexicalContexts(), second.capturedLexicalContexts());
            assertInteger(11, evaluate("first(10)\n", "i115a-fresh-first.protos", module));
            assertInteger(12, evaluate("second(10)\n", "i115a-fresh-second.protos", module));
        });
    }

    @Test
    void localCallLookupChangesOnlyTheTargetedClosure() throws Exception {
        withCore(module -> {
            evaluate("make: () => { (value) => { value } }\n",
                    "i115c-local-call.protos", module);
            ProtosClosureValue first = closure("make()\n", module);
            ProtosClosureValue second = closure("make()\n", module);
            assertNotSame(first, second);
            assertSame(first.definition(), second.definition());
            ProtosPrelude prelude = module.prelude().orElseThrow();
            ProtosObjectValue root = ProtosObjectValue.rootObject();
            Object standard = root.readLocalSlot("call").orElseThrow();
            for (ProtosClosureValue current : List.of(first, second)) {
                assertFalse(current.hasLocalSlot("call"));
                var selected = ProtosValueLookup.lookup(current, "call", prelude).orElseThrow();
                assertSame(root, selected.home());
                assertSame(standard, selected.value());
            }
            first.createLocalSlot("call", ProtosNullValue.INSTANCE);
            ProtosClosureValue replacement = closure("make()\n", module);
            for (Object value : List.of(ProtosNullValue.INSTANCE, replacement)) {
                first.assignLocalSlot("call", value);
                assertTrue(first.hasLocalSlot("call"));
                var selected = ProtosValueLookup.lookup(first, "call", prelude).orElseThrow();
                assertSame(first, selected.home());
                assertSame(value, selected.value());
                assertFalse(second.hasLocalSlot("call"));
                var sibling = ProtosValueLookup.lookup(second, "call", prelude).orElseThrow();
                assertSame(root, sibling.home());
                assertSame(standard, sibling.value());
            }
            assertSame(replacement, first.removeLocalSlot("call"));
            assertFalse(first.hasLocalSlot("call"));
            var restored = ProtosValueLookup.lookup(first, "call", prelude).orElseThrow();
            assertSame(root, restored.home());
            assertSame(standard, restored.value());
            assertFalse(second.hasLocalSlot("call"));
            var sibling = ProtosValueLookup.lookup(second, "call", prelude).orElseThrow();
            assertSame(root, sibling.home());
            assertSame(standard, sibling.value());
        });
    }

    /*
     * PLAT084-C replaced the Context-projection certificate: compatible Contexts share an
     * effective executable. The remaining transition is global publication, which detaches the
     * physical plan and invalidates only that Closure's code-stability certificate while its
     * inert definition template is kept.
     */
    @Test
    void publicationDetachInvalidatesOnlyItsCodeCertificate()
            throws Exception {
        withCore(module -> {
            evaluate(
                    "make: () => { (value) => { value } }\n",
                    "i115c-projection-definition.protos",
                    module);

            ProtosClosureValue first = closure("make()\n", module);
            ProtosClosureValue second = closure("make()\n", module);

            assertFalse(first.isPublishedWithoutPhysicalPlanForRuntime());
            ProtosClosureExecutionPlan.Template template =
                    first.executionTemplateOrNullForRuntime();
            assertSame(template, second.executionTemplateOrNullForRuntime());

            Assumption firstCertificate = first.codeStableAssumptionForRuntime();
            Assumption secondCertificate = second.codeStableAssumptionForRuntime();

            assertTrue(firstCertificate.isValid());
            assertTrue(secondCertificate.isValid());

            first.detachExecutionPlanForGlobalPublicationForRuntime();

            assertFalse(firstCertificate.isValid());
            assertTrue(secondCertificate.isValid());
            assertTrue(first.isPublishedWithoutPhysicalPlanForRuntime());
            assertNull(first.preparedExecutionPlanOrNullForRuntime());
            assertSame(template, first.executionTemplateOrNullForRuntime());

            Assumption restored = first.codeStableAssumptionForRuntime();

            assertNotSame(firstCertificate, restored);
            assertTrue(restored.isValid());
            assertTrue(secondCertificate.isValid());
        });
    }

    @Test
    void homeCertificateRejectsObservableCapturedHome()
            throws Exception {
        withCore(module -> {
            evaluate(
                    "make: () => { (value) => { value } }\n",
                    "i115c-home-definition.protos",
                    module);

            ProtosClosureValue ordinary = closure("make()\n", module);
            ProtosClosureExecutionPlan template =
                    ordinary.preparedExecutionPlanOrNullForRuntime();

            ProtosLanguageContext context =
                    ProtosLanguageContext.current();

            DispatchFacts facts =
                    dispatchFacts(
                                    ordinary, context);

            assertNotNull(facts);
            assertTrue(
                    stableUnobservableHome(
                            ordinary, facts));

            ProtosReturnHome home = new ProtosReturnHome();

            ProtosClosureValue captured =
                    new ProtosClosureValue(
                            ordinary.definition(),
                            ordinary.capturedLexicalContexts(),
                            ordinary.capturedReceiver(),
                            null,
                            home,
                            module.prelude().orElseThrow(),
                            template);

            assertSame(
                    home,
                    captured.invocationReturnHomeForRuntime());

            assertFalse(
                    stableUnobservableHome(
                            captured, facts));
        });
    }


    @Test
    void definitionTierHomeEligibilityIsPerInstance()
            throws Exception {
        withCore(module -> {
            evaluate(
                    "make: () => { (value) => { value } }\n",
                    "i115c-definition-home.protos",
                    module);

            ProtosClosureValue ordinary =
                    closure("make()\n", module);

            ProtosClosureExecutionPlan template =
                    ordinary.preparedExecutionPlanOrNullForRuntime();

            assertNotNull(template);
            assertTrue(
                    template.returnHomeProvenUnobservableForRuntime());

            // A Closure without a captured ReturnHome relies
            // on the immutable template proof.
            ProtosClosureValue owning =
                    new ProtosClosureValue(
                            ordinary.definition(),
                            ordinary.capturedLexicalContexts(),
                            ordinary.capturedReceiver(),
                            null,
                            null,
                            module.prelude().orElseThrow(),
                            template);

            assertTrue(
                    owning.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            true));

            assertFalse(
                    owning.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            false));

            // A real captured ReturnHome cannot be replaced by
            // the unobservable marker, regardless of the plan.
            ProtosReturnHome realHome = new ProtosReturnHome();

            ProtosClosureValue observable =
                    new ProtosClosureValue(
                            ordinary.definition(),
                            ordinary.capturedLexicalContexts(),
                            ordinary.capturedReceiver(),
                            null,
                            realHome,
                            module.prelude().orElseThrow(),
                            template);

            assertSame(
                    realHome,
                    observable.invocationReturnHomeForRuntime());

            assertFalse(
                    observable.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            true));

            assertFalse(
                    observable.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            false));

            // A Closure capturing the explicit unobservable
            // marker does not need the template proof.
            ProtosClosureValue marker =
                    new ProtosClosureValue(
                            ordinary.definition(),
                            ordinary.capturedLexicalContexts(),
                            ordinary.capturedReceiver(),
                            null,
                            ProtosReturnHome.unobservable(),
                            module.prelude().orElseThrow(),
                            template);

            assertTrue(
                    marker.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            true));

            assertTrue(
                    marker.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                            false));

            // All three Closures share the executable template.
            assertSame(
                    template,
                    owning.preparedExecutionPlanOrNullForRuntime());

            assertSame(
                    template,
                    observable.preparedExecutionPlanOrNullForRuntime());

            assertSame(
                    template,
                    marker.preparedExecutionPlanOrNullForRuntime());
            // Definition-tier admission must be established
            // before caching the executable target.
            assertTrue(
                    templateHomeAdmitted(
                            owning, template));
            assertFalse(
                    templateHomeAdmitted(
                            observable, template));
            assertTrue(
                    templateHomeAdmitted(
                            marker, template));
            assertFalse(
                    templateHomeAdmitted(
                            owning, null));

        });
    }

    @Test
    void sourceClosureClassificationIsIndependentOfCallSelection() throws Exception {
        withCore(module -> {
            evaluate("make: () => { (value) => { value } }\n", "i115a-select-define.protos", module);
            ProtosClosureValue source = closure("make()\n", module);
            ProtosLanguageContext context = ProtosLanguageContext.current();

            assertSame(source, functionSelection(source));
            assertSame(source, functionSelection(source));

            Object standardCall =
                    ProtosObjectValue.rootObject().readLocalSlot("call").orElseThrow();
            ProtosClosureValue nativeClosure =
                    assertInstanceOf(ProtosClosureValue.class, standardCall);
            assertRejected(nativeClosure, context);
            assertRejected(ProtosNullValue.INSTANCE, context);
            assertRejected(module.context(), context);

            source.createLocalSlot("call", ProtosNullValue.INSTANCE);
            assertTrue(source.hasLocalCallSlotForRuntime());
            assertSame(source, functionSelection(source));
            assertNotNull(dispatchFacts(source, context));
            source.assignLocalSlot("call", closure("make()\n", module));
            assertTrue(source.hasLocalCallSlotForRuntime());
            assertSame(source, functionSelection(source));
            assertNotNull(dispatchFacts(source, context));
            // A local canonical alias does not change the Closure's source representation.
            source.assignLocalSlot("call", standardCall);
            assertTrue(source.hasLocalCallSlotForRuntime());
            assertSame(source, functionSelection(source));
            assertNotNull(dispatchFacts(source, context));
            source.removeLocalSlot("call");
            assertFalse(source.hasLocalCallSlotForRuntime());
            assertSame(source, functionSelection(source));
            assertNotNull(dispatchFacts(source, context));
            assertNull(dispatchFacts(source, null));
        });
    }

    @Test
    void warmCallSiteSelectsOverridesAndRestoresDirectDispatch() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    callOne: (f, value) => { f(value) }
                    late: make()
                    """, "i115a-warm-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(make(), 7)\n", "i115a-warm.protos", module));
            }
            for (int round = 0; round < 2; round++) {
                evaluate("late.call: (value) => { 100 + value }\n", "i115a-warm-override.protos", module);
                assertInteger(107, evaluate("callOne(late, 7)\n", "i115a-warm-overridden.protos", module));
                assertInteger(107, evaluate("late.call(7)\n", "i115a-explicit-overridden.protos", module));
                evaluate("late.removeSlot(\"call\")\n", "i115a-warm-remove.protos", module);
                assertInteger(7, evaluate("callOne(late, 7)\n", "i115a-warm-restored.protos", module));
                evaluate("late.call: (value) => { 200 + value }\n", "i115a-warm-recreate.protos", module);
                assertInteger(207, evaluate("callOne(late, 7)\n", "i115a-warm-recreated.protos", module));
                assertInteger(207, evaluate("late.call(7)\n", "i115a-explicit-recreated.protos", module));
                evaluate("late.removeSlot(\"call\")\n", "i115a-warm-remove-again.protos", module);
                assertInteger(7, evaluate("callOne(make(), 7)\n", "i115a-warm-fresh.protos", module));
            }
        });
    }

    @Test
    void callOverrideCreatedDuringArgumentEvaluationIsSelected() throws Exception {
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
                    """, "i115a-argument-define.protos", module);
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callWith(make(), plain)\n", "i115a-argument-warm.protos", module));
            }
            for (int round = 0; round < 2; round++) {
                assertInteger(107, evaluate("callWith(late, arm)\n", "i115a-argument-arm.protos", module));
                assertInteger(107, evaluate("late.call(7)\n", "i115a-argument-explicit.protos", module));
                evaluate("late.removeSlot(\"call\")\n", "i115a-argument-remove.protos", module);
                assertInteger(7, evaluate("callWith(late, plain)\n", "i115a-argument-plain.protos", module));
            }
        });
    }

    @Test
    void shapeSpecializedCallSelectionFollowsShapeAndLocalCallValue() throws Exception {
        withCore(module -> {
            evaluate("make: () => { (value) => { value } }\n",
                    "shape-selection-define.protos", module);
            ProtosClosureValue source = closure("make()\n", module);
            var selection = ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
            assertNotNull(selection);
            assertTrue(selection.isValid());
            assertTrue(source.usesObjectStorageForRuntime());
            Object standardCall =
                    ProtosObjectValue.rootObject().readLocalSlot("call").orElseThrow();
            ProtosClosureValue custom = closure("make()\n", module);

            // Fresh source and native Closures store slots in their own object.
            ProtosClosureValue nativeClosure =
                    assertInstanceOf(ProtosClosureValue.class, standardCall);
            assertTrue(custom.usesObjectStorageForRuntime());
            assertTrue(nativeClosure.usesObjectStorageForRuntime());

            // An ordinary slot other than `call` keeps the storage invariant
            // and the inherited canonical selection.
            Shape fresh = source.getShape();
            source.createLocalSlot("tag", 1L);
            assertTrue(source.usesObjectStorageForRuntime());
            assertNotSame(fresh, source.getShape());
            assertFalse(selectedForShape(source, selection, fresh));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // Canonical selection and a current Shape without `call`.
            Shape plain = source.getShape();
            assertNull(plain.getProperty("call"));
            assertTrue(selectedForShape(
                    source, selection, plain));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // An invalidated or missing canonical selection.
            Assumption invalidated =
                    com.oracle.truffle.api.Truffle.getRuntime().createAssumption();
            invalidated.invalidate();
            var stale = new ProtosStandardObjectProtocol.CanonicalRootCallSelection(
                    selection.rootShape(), invalidated);
            assertFalse(stale.isValid());
            assertFalse(selectedForShape(
                    source, stale, plain));
            assertFalse(selectedForShape(
                    source, null, plain));

            // A custom local `call` changes the Shape and is not canonical.
            source.createLocalSlot("call", custom);
            assertTrue(source.usesObjectStorageForRuntime());
            Shape withCall = source.getShape();
            assertNotSame(plain, withCall);
            assertNotNull(withCall.getProperty("call"));
            assertFalse(selectedForShape(
                    source, selection, plain));
            assertFalse(selectedForShape(
                    source, selection, withCall));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // The standard implementation installed locally is canonical.
            source.assignLocalSlot("call", standardCall);
            assertSame(withCall, source.getShape());
            assertTrue(selectedForShape(
                    source, selection, withCall));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // Replacing that value without a Shape change is observed.
            source.assignLocalSlot("call", custom);
            assertSame(withCall, source.getShape());
            assertFalse(selectedForShape(
                    source, selection, withCall));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // Restoring the standard implementation is canonical again.
            source.assignLocalSlot("call", standardCall);
            assertSame(withCall, source.getShape());
            assertTrue(selectedForShape(
                    source, selection, withCall));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // Removal yields a Shape without `call`; the stale Shape is rejected.
            source.removeLocalSlot("call");
            assertNotSame(withCall, source.getShape());
            assertFalse(selectedForShape(
                    source, selection, withCall));
            assertShapeSelectionAgreesWithGeneric(source, selection);

            // Removal restores the inherited canonical selection.
            assertFalse(source.hasLocalCallSlotForRuntime());
            assertTrue(source.usesObjectStorageForRuntime());
            assertTrue(selectedForShape(source, selection, source.getShape()));

            // An invalidated selection is rejected for every Shape state.
            assertFalse(selectedForShape(source, stale, source.getShape()));
            custom.createLocalSlot("call", standardCall);
            assertFalse(selectedForShape(custom, stale, custom.getShape()));

            // Shape-specialized and generic classification agree for all
            // representative Closures.
            for (ProtosClosureValue each : List.of(source, custom, nativeClosure)) {
                assertTrue(each.usesObjectStorageForRuntime());
                assertShapeSelectionAgreesWithGeneric(each, selection);
            }
            custom.assignLocalSlot("call", source);
            assertFalse(selectedForShape(custom, selection, custom.getShape()));
            assertShapeSelectionAgreesWithGeneric(custom, selection);
        });
    }

    @Test
    void sameShapeLocalCallReplacementKeepsDynamicSelection() throws Exception {
        withCore(module -> {
            evaluate("""
                    make: () => { (value) => { value } }
                    custom: (value) => { 100 + value }
                    callOne: (f, value) => { f(value) }
                    late: make()
                    sibling: make()
                    """, "same-shape-define.protos", module);
            ProtosClosureValue late = closure("late\n", module);
            ProtosClosureValue sibling = closure("sibling\n", module);
            ProtosClosureValue custom = closure("custom\n", module);
            Object standardCall =
                    ProtosObjectValue.rootObject().readLocalSlot("call").orElseThrow();

            // Warm the site with the inherited standard selection.
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                assertInteger(7, evaluate("callOne(late, 7)\n", "same-shape-warm.protos", module));
            }

            // A local slot holding the standard implementation keeps the body.
            late.createLocalSlot("call", standardCall);
            Shape withCall = late.getShape();
            assertInteger(7, evaluate("callOne(late, 7)\n", "same-shape-standard.protos", module));

            for (int round = 0; round < 2; round++) {
                // Replacing one local value with another preserves the Shape.
                late.assignLocalSlot("call", custom);
                assertSame(withCall, late.getShape());
                assertInteger(107, evaluate("callOne(late, 7)\n", "same-shape-custom.protos", module));
                assertInteger(7, evaluate("callOne(sibling, 7)\n", "same-shape-sibling.protos", module));

                late.assignLocalSlot("call", standardCall);
                assertSame(withCall, late.getShape());
                assertInteger(7, evaluate("callOne(late, 7)\n", "same-shape-restored.protos", module));
                assertInteger(7, evaluate("callOne(sibling, 7)\n", "same-shape-sibling-restored.protos", module));
            }

            // A non-Closure `call` raises the ordinary Error; the body is not entered.
            late.assignLocalSlot("call", 5L);
            assertThrows(RuntimeException.class,
                    () -> evaluate("callOne(late, 7)\n", "same-shape-not-callable.protos", module));
            late.assignLocalSlot("call", standardCall);
            assertInteger(7, evaluate("callOne(late, 7)\n", "same-shape-standard-again.protos", module));

            // Removal restores inherited canonical dispatch.
            late.removeLocalSlot("call");
            assertFalse(late.hasLocalCallSlotForRuntime());
            assertInteger(7, evaluate("callOne(late, 7)\n", "same-shape-removed.protos", module));
            assertInteger(7, evaluate("callOne(sibling, 7)\n", "same-shape-sibling-removed.protos", module));
        });
    }

    @Test
    void canonicalSelectionIsNotInferredFromShapeOfNonObjectBindings() throws Exception {
        withCore(module -> {
            evaluate("custom: (value) => { 100 + value }\n", "non-object-define.protos", module);
            ProtosClosureValue custom = closure("custom\n", module);
            assertTrue(custom.usesObjectStorageForRuntime());

            // An execution context's bindings live in its own authority, not
            // in its Shape: a Shape without `call` does not prove absence.
            ProtosExecutionContextValue context =
                    new ProtosExecutionContextValue(ProtosObjectValue.rootObject());
            context.createLocalSlot("call", custom);
            assertFalse(context.usesObjectStorageForRuntime());
            assertTrue(context.hasLocalCallSlotForRuntime());
            assertNull(context.getShape().getProperty("call"));
            assertNull(ProtosValueLookup.propertyGetterWithFinalAssumption(
                    context.getShape(), "call"));
            // Its ordinary slot behavior is preserved.
            assertSame(custom, context.readLocalSlot("call").orElseThrow());
            assertFalse(context.usesObjectStorageForRuntime());
        });
    }

    private static boolean selectedForShape(
            ProtosClosureValue closure,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection,
            Shape cachedShape) {
        return ProtosFunctionCallDispatchers.hasCanonicalCallSelectionForShape(
                closure, selection, cachedShape,
                ProtosValueLookup.propertyGetterWithFinalAssumption(cachedShape, "call"));
    }

    private static void assertShapeSelectionAgreesWithGeneric(
            ProtosClosureValue closure,
            ProtosStandardObjectProtocol.CanonicalRootCallSelection selection) {
        assertEquals(
                ProtosFunctionCallDispatchers.hasCanonicalCallSelection(closure, selection),
                selectedForShape(
                        closure, selection, closure.getShape()));
    }

    @Test
    void validRootCertificateIsReusedAndTheFrozenRootRejectsMutation() throws Exception {
        withCore(module -> {
            var first = ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
            assertNotNull(first);
            assertTrue(first.isValid());
            assertSame(ProtosObjectValue.rootObject().getShape(), first.rootShape());
            assertTrue(first.callSelectionStable().isValid());
            for (int i = 0; i < PAST_CACHE_LIMITS; i++) {
                var next = ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
                assertNotNull(next);
                assertTrue(next.isValid());
                assertSame(first.rootShape(), next.rootShape());
                assertSame(first.callSelectionStable(), next.callSelectionStable());
                assertTrue(ProtosStandardObjectProtocol.isCanonicalRootCallSelectionForRuntime());
            }

            ProtosObjectValue root = ProtosObjectValue.rootObject();
            assertTrue(root.isFrozen());
            Object standardCall = root.readLocalSlot("call").orElseThrow();
            assertThrows(IllegalStateException.class,
                    () -> root.assignLocalSlot("call", ProtosNullValue.INSTANCE));
            assertThrows(IllegalStateException.class, () -> root.removeLocalSlot("call"));
            assertSame(standardCall, root.readLocalSlot("call").orElseThrow());
            assertTrue(first.isValid());
        });
    }

    /**
     * The bootstrapped root is frozen and shared by the whole suite, so root
     * {@code call} mutations run against a separate copy of the Protos
     * classes (and therefore a separate, still-open root singleton) loaded by
     * an isolated class loader.
     */
    @Test
    void rootCallCertificateFollowsRootMutationsInAnIsolatedBootstrap() throws Throwable {
        URL[] locations = {
            ProtosObjectValue.class.getProtectionDomain().getCodeSource().getLocation(),
            ProtosI115ARuntimeAdmissionTest.class.getProtectionDomain().getCodeSource().getLocation()
        };
        try (ProtosFirstClassLoader loader = new ProtosFirstClassLoader(
                locations, ProtosI115ARuntimeAdmissionTest.class.getClassLoader())) {
            Class<?> scenario = Class.forName(IsolatedRootCallScenario.class.getName(), true, loader);
            assertNotSame(IsolatedRootCallScenario.class, scenario);
            Method run = scenario.getDeclaredMethod("run");
            run.setAccessible(true);
            try {
                run.invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }

    @Test
    void distinctTemplatesOfOneDefinitionKeepDistinctTargets() throws Exception {
        withCore(module -> {
            evaluate("make: () => { (value) => { value } }\n", "i115a-templates-define.protos", module);
            ProtosClosureValue first = closure("make()\n", module);
            ProtosLanguageContext context = ProtosLanguageContext.current();
            ProtosClosureExecutionPlan template = first.preparedExecutionPlanOrNullForRuntime();
            ProtosClosureExecutionPlan otherTemplate = template.rebuildBytecodeForLanguage(
                    first.definition(), context.languageForRuntime());
            assertNotSame(template, otherTemplate);
            ProtosClosureValue other = new ProtosClosureValue(
                    first.definition(), first.capturedLexicalContexts(), first.capturedReceiver(),
                    null, null, module.prelude().orElseThrow(), otherTemplate);

            DispatchFacts firstFacts =
                    dispatchFacts(first, context);
            DispatchFacts otherFacts =
                    dispatchFacts(other, context);
            assertSame(firstFacts.definition(), otherFacts.definition());
            assertSame(template.bytecodeActivationTargetForComposition(), firstFacts.target());
            assertSame(otherTemplate.bytecodeActivationTargetForComposition(), otherFacts.target());
            assertNotSame(firstFacts.target(), otherFacts.target());
        });
    }

    @Test
    void foreignContextClosureUsesTheEnteredContextProjection() throws Exception {
        try (Harness first = new Harness(null);
                Harness second = new Harness(null)) {
            ProtosClosureValue firstClosure = first.call(() -> first.closure());
            ProtosClosureValue secondClosure = second.call(() -> second.closure());
            assertProjectedInto(second, firstClosure);
            assertProjectedInto(first, secondClosure);

            first.run(() -> {
                DispatchFacts own =
                        dispatchFacts(
                                firstClosure, ProtosLanguageContext.current());
                assertFalse(own.projectionRequired());
                assertSame(own.template(), own.effectivePlan());
                assertSame(
                        ProtosLanguageContext.current().languageForRuntime(),
                        own.effectivePlan().language().orElseThrow());
            });
        }
    }

    /**
     * PLAT084-C: compatible Contexts of one shared Engine share one language
     * instance, so the prepared plan created by the other Context is the
     * compatible effective executable of the entered Context: it is reused,
     * never rebuilt merely because the entered Context differs.
     */
    @Test
    void otherContextTemplateOfASharedEngineIsProjected() throws Exception {
        try (Engine engine = Engine.create();
                Harness first = new Harness(engine);
                Harness second = new Harness(engine)) {
            ProtosClosureValue firstClosure = first.call(() -> first.closure());
            ProtosClosureValue secondClosure = second.call(() -> second.closure());
            assertReusedIn(second, firstClosure);
            assertReusedIn(first, secondClosure);
        }
    }

    /**
     * Distinct Engines own distinct language instances: a plan of the other
     * Engine is projected through the entered language's executable cache and
     * never entered directly. PLAT067-B: no compilation profile is involved.
     */
    @Test
    void otherEngineTemplateIsProjected() throws Exception {
        try (Harness first = new Harness(null);
                Harness second = new Harness(null)) {
            ProtosClosureValue firstClosure = first.call(() -> first.closure());
            ProtosClosureValue secondClosure = second.call(() -> second.closure());
            assertProjectedInto(second, firstClosure);
            assertProjectedInto(first, secondClosure);
        }
    }

    private static void assertReusedIn(
            Harness destination, ProtosClosureValue other) throws Exception {
        ProtosClosureExecutionPlan template = other.preparedExecutionPlanOrNullForRuntime();
        RootCallTarget target = template.bytecodeActivationTargetForComposition();
        destination.run(() -> {
            ProtosLanguageContext context = ProtosLanguageContext.current();
            assertSame(context.languageForRuntime(), template.language().orElseThrow());
            int projections = context.projectedBytecodeExecutionPlanCountForTesting();
            DispatchFacts facts = dispatchFacts(other, context);
            assertNotNull(facts);
            assertFalse(facts.projectionRequired());
            assertSame(template, facts.effectivePlan());
            assertSame(target, facts.target());
            assertSame(template,
                    context.bytecodeExecutionPlanForDefinition(other.definition(), template));
            assertEquals(projections, context.projectedBytecodeExecutionPlanCountForTesting());
        });
    }

    @Test
    void deferredPlanIsNeverMaterializedByAdmission() throws Exception {
        withCore(module -> {
            evaluate("make: () => { (value) => { value } }\n", "i115a-deferred-define.protos", module);
            ProtosClosureValue prepared = closure("make()\n", module);
            ProtosClosureExecutionPlan plan = prepared.preparedExecutionPlanOrNullForRuntime();
            ProtosPrelude prelude = module.prelude().orElseThrow();
            ProtosLanguageContext context = ProtosLanguageContext.current();
            int[] rematerializations = {0};

            ProtosClosureValue deferred = prepared.parallelProjectionDeferred(
                    List.of(prelude.newExecutionContext()), ProtosNullValue.INSTANCE, prelude,
                    () -> {
                        rematerializations[0]++;
                        return plan;
                    });
            assertNull(deferred.preparedExecutionPlanOrNullForRuntime());
            assertSame(deferred, functionSelection(deferred));
            assertNull(dispatchFacts(deferred, context));
            assertFalse(deferred.hasUnobservableInvocationReturnHomeForRuntime());
            assertEquals(0, rematerializations[0]);

            ProtosClosureValue overridden = prepared.parallelProjectionDeferred(
                    List.of(prelude.newExecutionContext()), ProtosNullValue.INSTANCE, prelude,
                    () -> {
                        rematerializations[0]++;
                        throw new IllegalStateException("I115-A: admission must not prepare a plan");
                    });
            overridden.createLocalSlot("call", prepared);
            // I115: source functions bypass local call selection.
            // The deferred plan must still remain unmaterialized.
            assertSame(overridden, functionSelection(overridden));
            assertNull(dispatchFacts(overridden, context));
            assertEquals(0, rematerializations[0]);

            // I115-A: the mode selector reads only the captured home and the
            // supplied root; it never prepares the deferred plan itself.
            ProtosBytecodeRootNode preparedRoot = ProtosFunctionCallDispatchers.calleeRootOrNull(
                    plan.bytecodeActivationTargetForComposition());
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.OWNED_PHYSICAL,
                    ProtosFunctionCallDispatchers.classifyReturnHome(deferred, null));
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                    ProtosFunctionCallDispatchers.classifyReturnHome(deferred, preparedRoot));
            assertNull(deferred.preparedExecutionPlanOrNullForRuntime());
            assertEquals(0, rematerializations[0]);

            // Lazy rematerialization still happens when an invocation needs it.
            assertSame(plan, deferred.executionPlanForRuntimeInvocation());
            assertEquals(1, rematerializations[0]);
            assertSame(plan, deferred.preparedExecutionPlanOrNullForRuntime());
            DispatchFacts facts =
                    dispatchFacts(deferred, context);
            assertNotNull(facts);
            assertSame(plan.bytecodeActivationTargetForComposition(), facts.target());
            assertEquals(1, rematerializations[0]);
        });
    }

    private static void assertProjectedInto(
            Harness destination, ProtosClosureValue foreign) throws Exception {
        ProtosClosureExecutionPlan template = foreign.preparedExecutionPlanOrNullForRuntime();
        RootCallTarget foreignTarget = template.bytecodeActivationTargetForComposition();
        destination.run(() -> {
            ProtosLanguageContext context = ProtosLanguageContext.current();
            DispatchFacts facts =
                    dispatchFacts(foreign, context);
            assertNotNull(facts);
            assertTrue(facts.projectionRequired());
            assertSame(template, facts.template());
            assertNotSame(template, facts.effectivePlan());
            assertSame(facts.effectivePlan(),
                    context.bytecodeExecutionPlanForDefinition(foreign.definition(), template));
            assertSame(context.languageForRuntime(), facts.effectivePlan().language().orElseThrow());
            assertNotSame(foreignTarget, facts.target());
            assertSame(facts.effectivePlan().bytecodeActivationTargetForComposition(), facts.target());

            // I115-A: the mode proof comes from the entered Context's root.
            ProtosBytecodeRootNode effectiveRoot =
                    ProtosFunctionCallDispatchers.calleeRootOrNull(facts.target());
            assertSame(context.languageForRuntime(),
                    effectiveRoot.getLanguage(ProtosLanguage.class));
            assertNotSame(foreignTarget.getRootNode(), effectiveRoot);
            assertSame(ProtosFunctionCallDispatchers.ReturnHomeMode.UNOBSERVABLE,
                    ProtosFunctionCallDispatchers.classifyReturnHome(foreign, effectiveRoot));

            DispatchFacts again =
                    dispatchFacts(foreign, context);
            assertSame(facts.effectivePlan(), again.effectivePlan());
            assertSame(facts.target(), again.target());
        });
    }

    private static void assertRejected(Object receiver, ProtosLanguageContext context) {
        assertNull(functionSelection(receiver));
        assertNull(functionSelection(receiver));
        if (receiver instanceof ProtosClosureValue closure) {
            assertNull(dispatchFacts(closure, context));
        }
    }

    /**
     * Runs inside {@link ProtosFirstClassLoader}: every Protos class it names
     * is that loader's private copy, whose root Object has not been
     * bootstrapped or frozen.
     */
    public static final class IsolatedRootCallScenario {
        private IsolatedRootCallScenario() {}

        public static void run() throws Exception {
            ProtosObjectValue root = ProtosObjectValue.rootObject();
            assertFalse(root.isFrozen());
            assertFalse(root.hasLocalSlot("call"));
            assertNull(certificate());

            Field field = ProtosStandardObjectProtocol.class.getDeclaredField("STANDARD_CALL");
            field.setAccessible(true);
            Object standardCall = field.get(null);
            ProtosClosureValue sourceShaped =
                    new ProtosClosureValue(null, List.of(), ProtosNullValue.INSTANCE);
            // This fixture has no source definition: it is never a
            // source function, regardless of the root call certificate.
            assertNull(functionSelection(sourceShaped));

            root.createLocalSlot("call", standardCall);
            var a = certificate();
            assertNotNull(a);
            assertTrue(a.isValid());
            assertSame(root.getShape(), a.rootShape());
            assertTrue(a.callSelectionStable().isValid());
            assertSame(a.callSelectionStable(), certificate().callSelectionStable());
            assertNull(functionSelection(sourceShaped));

            root.assignLocalSlot("call", ProtosNullValue.INSTANCE);
            assertFalse(a.isValid());
            assertNull(certificate());
            assertFalse(ProtosStandardObjectProtocol.isCanonicalRootCallSelectionForRuntime());
            assertNull(functionSelection(sourceShaped));

            root.assignLocalSlot("call", standardCall);
            var b = certificate();
            assertNotNull(b, "restoring the canonical selection must rebuild its proof");
            assertTrue(b.isValid());
            assertNotSame(a, b);
            assertFalse(a.isValid());

            root.removeLocalSlot("call");
            assertFalse(a.isValid());
            assertFalse(b.isValid());
            assertNull(certificate());
            assertNull(functionSelection(sourceShaped));

            root.createLocalSlot("call", standardCall);
            var c = certificate();
            assertNotNull(c);
            assertTrue(c.isValid());
            assertNotSame(a, c);
            assertFalse(a.isValid());

            // Assigning even the identical value invalidates the old proof.
            // A canonical selection can establish a new independent proof.
            root.assignLocalSlot("call", standardCall);
            assertFalse(c.isValid());
            assertFalse(c.callSelectionStable().isValid());

            var d = certificate();
            assertNotNull(d, "canonical selection must rebuild after identical assignment");
            assertTrue(d.isValid());
            assertNotSame(c, d);
            assertSame(root.getShape(), d.rootShape());
            assertTrue(d.callSelectionStable().isValid());
            assertNull(functionSelection(sourceShaped));

            // Mutations of an unrelated root slot change the Shape but never
            // the call behavior, so the issued certificate stays valid.
            Shape beforeUnrelated = root.getShape();
            root.createLocalSlot("unrelatedRootSlot", ProtosNullValue.INSTANCE);
            assertNotSame(beforeUnrelated, root.getShape());
            assertNotSame(root.getShape(), d.rootShape());
            assertTrue(d.isValid(), "creating an unrelated slot must keep the call proof");
            assertTrue(d.callSelectionStable().isValid());
            assertSame(d.callSelectionStable(), certificate().callSelectionStable());

            root.assignLocalSlot("unrelatedRootSlot", standardCall);
            assertTrue(d.isValid(), "assigning an unrelated slot must keep the call proof");
            assertSame(d.callSelectionStable(), certificate().callSelectionStable());

            root.removeLocalSlot("unrelatedRootSlot");
            assertFalse(root.hasLocalSlot("unrelatedRootSlot"));
            assertTrue(d.isValid(), "removing an unrelated slot must keep the call proof");
            assertSame(d.callSelectionStable(), certificate().callSelectionStable());

            // Reassigning call to the standard value invalidates the proof.
            Assumption beforeSameValue = d.callSelectionStable();
            root.assignLocalSlot("call", standardCall);
            assertFalse(d.isValid());
            assertFalse(beforeSameValue.isValid());
            var e = certificate();
            assertNotNull(e);
            assertNotSame(beforeSameValue, e.callSelectionStable());

            // Another behavior abandons the canonical selection entirely.
            root.assignLocalSlot("call", sourceShaped);
            assertFalse(e.isValid());
            assertNull(certificate());
            assertFalse(ProtosStandardObjectProtocol.isCanonicalRootCallSelectionForRuntime());

            root.assignLocalSlot("call", standardCall);
            var f = certificate();
            assertNotNull(f);
            assertTrue(f.isValid());

            // Removing call invalidates the previous proof.
            root.removeLocalSlot("call");
            assertFalse(f.isValid());
            assertNull(certificate());

            // Restoring the standard behavior admits a fresh certificate.
            root.createLocalSlot("call", standardCall);
            var g = certificate();
            assertNotNull(g);
            assertTrue(g.isValid());
            assertNotSame(f, g);
            assertNotSame(f.callSelectionStable(), g.callSelectionStable());
            assertSame(root.getShape(), g.rootShape());
            assertFalse(f.isValid());

            setAttributeRootCallSelection(root, standardCall, sourceShaped);
        }

        /**
         * The bytecode attribute assignment keeps root {@code call} writes
         * away from the direct property write and on the generic path, which
         * goes through the lexical binding authority. A null frame is used
         * only for successful assignments, which never consult it.
         */
        private static void setAttributeRootCallSelection(
                ProtosObjectValue root, Object standardCall, ProtosClosureValue otherBehavior) {
            ProtosObjectValue ordinary = new ProtosObjectValue(root);
            assertTrue(ProtosBytecodeRootNode.SetAttribute.isRootCallAssignment("call", root));
            assertFalse(ProtosBytecodeRootNode.SetAttribute.isRootCallAssignment("call", ordinary));
            assertFalse(ProtosBytecodeRootNode.SetAttribute.isRootCallAssignment("unrelatedRootSlot", root));

            var issued = certificate();
            assertNotNull(issued);
            assertTrue(issued.isValid());

            // Ordinary slots keep the normal property contract and never
            // touch the call proof, including a local call on another object.
            ordinary.createLocalSlot("value", ProtosNullValue.INSTANCE);
            ProtosBytecodeRootNode.SetAttribute.generic("value", standardCall, ordinary, null);
            assertSame(standardCall, ordinary.readLocalSlot("value").orElseThrow());
            ordinary.createLocalSlot("call", ProtosNullValue.INSTANCE);
            ProtosBytecodeRootNode.SetAttribute.generic("call", standardCall, ordinary, null);
            assertSame(standardCall, ordinary.readLocalSlot("call").orElseThrow());
            root.createLocalSlot("unrelatedRootSlot", ProtosNullValue.INSTANCE);
            ProtosBytecodeRootNode.SetAttribute.generic("unrelatedRootSlot", standardCall, root, null);
            assertSame(standardCall, root.readLocalSlot("unrelatedRootSlot").orElseThrow());
            root.removeLocalSlot("unrelatedRootSlot");
            assertTrue(issued.isValid(), "unrelated assignments must keep the call proof");
            assertSame(issued.callSelectionStable(), certificate().callSelectionStable());

            // A different behavior invalidates the proof and abandons it.
            ProtosBytecodeRootNode.SetAttribute.generic("call", otherBehavior, root, null);
            assertFalse(issued.isValid());
            assertFalse(issued.callSelectionStable().isValid());
            assertNull(certificate());
            assertFalse(ProtosStandardObjectProtocol.isCanonicalRootCallSelectionForRuntime());

            // Restoring the standard behavior admits a fresh certificate.
            ProtosBytecodeRootNode.SetAttribute.generic("call", standardCall, root, null);
            var restored = certificate();
            assertNotNull(restored);
            assertTrue(restored.isValid());
            assertNotSame(issued, restored);

            // Reassigning the identical standard behavior still invalidates.
            ProtosBytecodeRootNode.SetAttribute.generic("call", standardCall, root, null);
            assertFalse(restored.isValid());
            assertFalse(restored.callSelectionStable().isValid());
            var again = certificate();
            assertNotNull(again);
            assertTrue(again.isValid());
            assertNotSame(restored.callSelectionStable(), again.callSelectionStable());
        }

        private static ProtosStandardObjectProtocol.CanonicalRootCallSelection certificate() {
            return ProtosStandardObjectProtocol.canonicalRootCallSelectionOrNullForRuntime();
        }
    }

    /** Child-first for Protos classes only; platform and test libraries stay shared. */
    private static final class ProtosFirstClassLoader extends URLClassLoader {
        private static final String PROTOS_PREFIX = "com.guillermomolina.protos.";

        ProtosFirstClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(PROTOS_PREFIX)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    loaded = findClass(name);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    @FunctionalInterface
    private interface Producer<T> {
        T get() throws Exception;
    }

    /** One raw Polyglot Context with a published Core, entered only while an action runs. */
    private static final class Harness implements AutoCloseable {
        private final Context context;
        private ProtosPrelude prelude;

        /** A Context of {@code engine}, or of its own Engine when {@code engine} is null. */
        Harness(Engine engine) {
            Context.Builder builder = Context.newBuilder(ProtosLanguage.ID);
            if (engine != null) {
                builder.engine(engine);
            }
            this.context = builder.build();
            context.initialize(ProtosLanguage.ID);
        }

        void run(Action action) throws Exception {
            call(() -> {
                action.run();
                return null;
            });
        }

        <T> T call(Producer<T> action) throws Exception {
            context.enter();
            try {
                if (prelude == null) {
                    prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                }
                return action.get();
            } finally {
                context.leave();
            }
        }

        /** Must run entered. */
        ProtosClosureValue closure() {
            return ProtosI115ARuntimeAdmissionTest.closure(
                    "(value) => { value }\n", prelude.newModuleActivation());
        }

        @Override
        public void close() {
            context.close();
        }
    }

    private interface CoreTest {
        void run(ProtosActivation module) throws Exception;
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
                evaluate(characters, "i115a-closure.protos", activation));
    }

    private static void assertInteger(long expected, Object actual) {
        // Compact Truffle roots may return an unboxed JVM integer.
        if (actual instanceof Long number) {
            assertEquals(expected, number.longValue());
            return;
        }
        if (actual instanceof Integer number) {
            assertEquals(expected, number.longValue());
            return;
        }

        // Preserve exact semantic Integer checking for guest values.
        assertEquals(
                Long.toString(expected),
                com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                        .integerDecimalText(actual));
    }

    /*
     * I115: the facts the shared dispatcher's function path uses for one
     * source Closure in the entered Context (ProtosFunctionCallDispatchers):
     * the effective plan and CallTarget, never the Closure instance.
     */
    private record DispatchFacts(
            com.guillermomolina.protos.semantic.ast.CanonicalClosure definition,
            ProtosClosureExecutionPlan template,
            ProtosClosureExecutionPlan effectivePlan,
            ProtosLanguageContext enteredContext,
            boolean projectionRequired,
            RootCallTarget target) {}

    private static DispatchFacts dispatchFacts(
            ProtosClosureValue closure, ProtosLanguageContext context) {
        if (context == null
                || !ProtosFunctionCallDispatchers.CallNode.isSourceFunction(closure)) {
            return null;
        }

        // Admission inspection must not materialize a deferred execution plan.
        ProtosClosureExecutionPlan template =
                closure.preparedExecutionPlanOrNullForRuntime();
        if (template == null) {
            return null;
        }

        RootCallTarget target = ProtosClosureCallPreparation.functionCallTarget(closure, context);
        if (target == null) {
            return null;
        }
        boolean projectionRequired =
                template.language().orElseThrow() != context.languageForRuntime();
        ProtosClosureExecutionPlan effective =
                projectionRequired
                        ? context.bytecodeExecutionPlanForDefinition(closure.definition(), template)
                        : template;
        return new DispatchFacts(
                closure.definition(), template, effective, context, projectionRequired, target);
    }

    /** The function-path selection: a source Closure by representation only. */
    private static Object functionSelection(Object value) {
        return value instanceof ProtosClosureValue closure
                        && ProtosFunctionCallDispatchers.CallNode.isSourceFunction(closure)
                ? closure
                : null;
    }

    private static boolean templateHomeAdmitted(
            ProtosClosureValue closure, ProtosClosureExecutionPlan template) {
        return closure != null
                && template != null
                && closure.hasUnobservableReturnHomeUnderTemplateProofForRuntime(
                        template.returnHomeProvenUnobservableForRuntime());
    }

    private static boolean stableUnobservableHome(ProtosClosureValue closure, DispatchFacts facts) {
        return closure != null
                && facts != null
                && closure.preparedExecutionPlanOrNullForRuntime() == facts.template()
                && closure.hasUnobservableInvocationReturnHomeForRuntime();
    }

}
