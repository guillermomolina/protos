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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosExecutionContextValue;
import com.guillermomolina.protos.runtime.ProtosLexicalBindingAuthority;
import com.guillermomolina.protos.runtime.ProtosLexicalEnvironment;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeTier;
import com.oracle.truffle.api.source.Source;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * I115-S1c-L regression evidence: the observed Context of a Closure
 * activation is the live frame-backed view of its original frame, with one
 * physical value and one membership state per binding.
 */
final class ProtosI115PublishedLexicalContextTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    @Test
    void establishedLocalIsVisibleWithExactValueAndActivationIdentity() throws Exception {
        withFixture(f -> {
            Object value = newObject();
            ProtosClosureValue closure = closure(f, "((value) => { x: value\n context })");
            ProtosActivation activation = invocation(f, closure, value);
            Object result = closure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(activation);
            assertSame(activation.context(), result);
            assertTrue(activation.context().hasLocalSlot("x"));
            assertSame(value, local(activation.context(), "x"));
            assertTrue(operations(activationNode(closure)).contains("PublishCurrentClosureContext"));
        });
    }

    @Test
    void unestablishedLocalIsAbsent() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f,
                    "(() => { absentBeforeCreation: context.hasSlot(\"x\")\n"
                            + " x: 7\n presentAfterCreation: context.hasSlot(\"x\")\n"
                            + " absentBeforeCreation })");
            ProtosActivation activation = invocation(f, closure);
            Object result = closure.executionPlan().orElseThrow()
                    .executeBytecodeActivationForTesting(activation);
            assertSame(Boolean.FALSE, result);
            assertSame(Boolean.TRUE, local(activation.context(), "presentAfterCreation"));
            assertEquals(7L, local(activation.context(), "x"));
        });
    }

    @Test
    void canonicalNullLocalIsPresent() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f, "(() => { x: null\n context })");
            assertTrue(context.hasLocalSlot("x"));
            assertSame(ProtosNullValue.INSTANCE, local(context, "x"));
        });
    }

    @Test
    void primitiveIntegerAndFloatReflectAsGuestValues() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f, "(() => { i: 17\n d: 2.5\n context })");
            assertEquals(17L, assertInstanceOf(Long.class, local(context, "i")));
            assertEquals(2.5, assertInstanceOf(Double.class, local(context, "d")));
        });
    }

    @Test
    void repeatedObservationKeepsIdentity() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f, "(() => { first: context\n context })");
            assertSame(context, local(context, "first"));
        });
    }

    @Test
    void lexicalAssignmentAfterPublicationChangesObservedValue() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f, "(() => { x: 1\n saved: context\n x = 7\n saved })");
            ProtosObjectValue context = assertInstanceOf(ProtosObjectValue.class, execute(f, closure));
            assertEquals(7L, local(context, "x"));
            assertTrue(operations(activationNode(closure)).contains("AssignLexicalLocal"));
            assertFalse(operations(activationNode(closure)).contains("StoreScoped"));
        });
    }

    @Test
    void contextAssignmentChangesPhysicalLocalRead() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure =
                    closure(f, "((replacement) => { x: 1\n saved: context\n saved.x = replacement\n x })");
            Object replacement = newObject();
            assertSame(replacement, execute(f, closure, replacement));
            assertTrue(operations(activationNode(closure)).contains("LoadLexicalLocal"));
        });
    }

    @Test
    void ownedCellReflectsItsActualGuestValue() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f, "(() => { x: 3\n reader: (() => x)\n context })");
            ProtosClosureValue reader = callable(context, "reader");
            assertEquals(3L, local(context, "x"));
            assertEquals(ProtosCapturedBindingTestSupport.capturedBinding(reader, 0).valueOrNull(), local(context, "x"));
        });
    }

    @Test
    void contextAndCapturedClosureMutateEachOtherThroughOneCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: 1\n setter: ((v) => x = v)\n getter: (() => x)\n context })");
            Object fromClosure = newObject();
            execute(f, callable(context, "setter"), fromClosure);
            assertSame(fromClosure, local(context, "x"));
            Object fromContext = newObject();
            context.assignLocalSlot("x", fromContext);
            assertSame(fromContext, execute(f, callable(context, "getter")));
        });
    }

    @Test
    void contextAssignmentUpdatesTwoSiblingCapturesWithoutReplacingCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: 1\n first: (() => x)\n second: (() => x)\n context })");
            ProtosClosureValue first = callable(context, "first");
            ProtosClosureValue second = callable(context, "second");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(first, 0);
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(second, 0));
            Object replacement = newObject();
            context.assignLocalSlot("x", replacement);
            assertSame(replacement, execute(f, first));
            assertSame(replacement, execute(f, second));
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(first, 0));
        });
    }

    @Test
    void closureAndObservedContextShareOneLexicalOwner() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: {}\n reader: (() => late)\n context })");
            ProtosClosureValue reader = callable(context, "reader");
            assertSame(context, reader.capturedLexicalContexts().get(0));
            Object value = local(context, "x");
            context.createLocalSlot("late", value);
            assertSame(value, execute(f, reader));
        });
    }

    @Test
    void dynamicNameDoesNotOverwriteStaticLocalOrCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: {}\n y: {}\n reader: (() => y)\n context })");
            Object x = local(context, "x");
            Object y = local(context, "y");
            Object extra = newObject();
            context.createLocalSlot("additional", extra);
            assertSame(x, local(context, "x"));
            assertSame(y, local(context, "y"));
            assertSame(y, execute(f, callable(context, "reader")));
            assertSame(extra, local(context, "additional"));
        });
    }

    @Test
    void moduleReadGlobalRetainsLiveModuleAuthority() throws Exception {
        withFixture(f -> {
            ProtosClosureValue reader = closure(f, "x: {}\n () => x");
            Object replacement = newObject();
            f.module.context().assignLocalSlot("x", replacement);
            assertSame(replacement, execute(f, reader));
            assertTrue(operations(activationNode(reader)).contains("ReadGlobal"));
            assertFalse(operations(activationNode(reader)).contains("EnsureCurrentClosureLexicalView"));
        });
    }

    @Test
    void publicationPreservesReturnHomeIdentityAndOwnerCompletion() throws Exception {
        withFixture(f -> {
            ProtosClosureValue maker = closure(f,
                    "(() => { x: 1\n saved: context\n escape: (() => { ^x })\n saved })");
            ProtosActivation activation = invocation(f, maker);
            var home = activation.returnHome().orElseThrow();
            assertTrue(home.isActive());
            ProtosObjectValue context = assertInstanceOf(ProtosObjectValue.class,
                    maker.executionPlan().orElseThrow().executeBytecodeActivationForTesting(activation));
            assertSame(home, activation.returnHome().orElseThrow());
            assertSame(home, callable(context, "escape").capturedReturnHomeOrNullForRuntime());
            assertFalse(home.isActive());
            assertEquals(1L, local(context, "x"));
        });
    }

    @Test
    void unobservedPlainLocalRootKeepsDirectInstructionsWithoutPublication() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f, "(() => { x: 1\n x = 2\n x })");
            List<String> names = operations(activationNode(closure));
            assertTrue(names.stream().anyMatch(n -> n.startsWith("load.local")));
            assertTrue(names.stream().anyMatch(n -> n.startsWith("store.local")));
            assertFalse(names.contains("PublishCurrentClosureContext"));
            assertFalse(names.contains("EnsureCurrentClosureLexicalView"));
            assertFalse(names.contains("CurrentActivation"));
            assertEquals(2L, execute(f, closure));
        });
    }

    @Test
    void removalClearsOriginalLocalAndSharedCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: {}\n y: {}\n reader: (() => y)\n context })");
            Object x = local(context, "x");
            Object y = local(context, "y");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(callable(context, "reader"), 0);
            assertSame(x, context.removeLocalSlot("x"));
            assertSame(y, context.removeLocalSlot("y"));
            assertFalse(context.hasLocalSlot("x"));
            assertFalse(context.hasLocalSlot("y"));
            assertSame(null, cell.valueOrNull());
            context.createLocalSlot("y", x);
            assertSame(x, cell.valueOrNull());
        });
    }

    @Test
    void snapshotsAndBoundedEnumerationObservePhysicalStorage() throws Exception {
        withFixture(f -> {
            ProtosExecutionContextValue context = assertInstanceOf(ProtosExecutionContextValue.class,
                    observed(f, "(() => { x: 1\n context })"));
            ProtosLexicalBindingAuthority authority = context.lexicalBindingAuthorityForRuntime();
            var snapshot = authority.bindingsSnapshot();
            var names = new java.util.ArrayList<String>();
            assertFalse(authority.appendBindingNamesToBounded(names, 0));
            assertTrue(names.isEmpty());
            assertTrue(authority.appendBindingNamesToBounded(names, 1));
            assertEquals(List.of("x"), names);
            context.assignLocalSlot("x", 2L);
            assertEquals(1L, snapshot.get("x"));
            assertThrows(UnsupportedOperationException.class, () -> snapshot.put("z", 3L));
            names.clear();
            var values = new java.util.ArrayList<Object>();
            authority.appendBindingsTo(names, values);
            assertEquals(List.of("x"), names);
            assertEquals(List.of(2L), values);
        });
    }

    @Test
    void authorityHandoffPreservesExistingContextAndDynamicBindings() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f, "(() => { x: 1\n context })");
            ProtosActivation activation = invocation(f, closure);
            ProtosObjectValue before = activation.context();
            Object extra = newObject();
            before.createLocalSlot("additional", extra);
            Object result = closure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(activation);
            assertSame(before, result);
            assertSame(extra, local(before, "additional"));
            assertEquals(1L, local(before, "x"));
            var authority = activation.publishedClosureLexicalAuthorityForRuntime();
            activation.installPublishedClosureLexicalAuthorityForRuntime(authority);
            assertSame(authority, activation.publishedClosureLexicalAuthorityForRuntime());
            assertThrows(IllegalStateException.class, () -> activation.installPublishedClosureLexicalAuthorityForRuntime(
                    ProtosLexicalBindingAuthority.newMapBackedForRuntime()));
        });
    }

    @Test
    void compactSourceInvocationPublishesItsOwnContextAndKeepsItAfterReturn() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = assertInstanceOf(ProtosObjectValue.class, run(f,
                    "make: (() => { x: {}\n original: context\n context })\n make()"));
            assertTrue(context.hasLocalSlot("x"));
            assertSame(context, local(context, "original"));
        });
    }

    @Test
    void closedAndFrozenContextRulesStillGuardPhysicalStorage() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f, "(() => { x: 1\n context })");
            context.close();
            context.assignLocalSlot("x", 2L);
            assertEquals(2L, local(context, "x"));
            assertThrows(IllegalStateException.class, () -> context.createLocalSlot("late", 3L));
            assertThrows(IllegalStateException.class, () -> context.removeLocalSlot("x"));
            context.freeze();
            assertThrows(IllegalStateException.class, () -> context.assignLocalSlot("x", 3L));
            assertEquals(2L, local(context, "x"));
        });
    }

    @Test
    void preexistingCaptureObservesPublicationAndLiveFrameMembershipWithoutContextReplacement() throws Exception {
        withFixture(f -> {
            Object fallback = newObject();
            Object nearer = newObject();
            Object recreated = newObject();
            f.module.context().createLocalSlot("liveName", fallback);
            ProtosClosureValue ownerClosure = closure(f,
                    "(() => { local: 1\n shared: 2\n getter: (() => shared)\n context })");
            Object[] ownerArguments = ProtosCompactCallTestSupport.compactDirectClosureCall(
                    ownerClosure, f.module, null, new Object[0]);
            ProtosActivation owner = ProtosFrameArguments.activation(ownerArguments);
            ProtosLexicalEnvironment environment = owner.lexicalEnvironmentForClosureCapture();
            assertTrue(environment.isDeferredForRuntime());
            assertNull(environment.materializedContextOrNullForRuntime());
            assertNull(owner.materializedContextOrNullForRuntime());
            ProtosClosureValue template = closure(f, "(() => liveName)");
            ProtosClosureValue reader = new ProtosClosureValue(
                    template.definition(), environment, newObject(), null, null,
                    f.module.prelude().orElseThrow(), template.executionPlan().orElseThrow());
            var sameTarget = reader.executionPlan().orElseThrow().bytecodeActivationRootForTesting().getCallTarget();
            ProtosActivation readerState = ProtosFrameArguments.activation(
                    ProtosCompactCallTestSupport.compactDirectClosureCall(reader, f.module, null, new Object[0]));
            ProtosLexicalSelectionNode selection = ProtosLexicalSelectionNodeGen.create();
            var get = com.oracle.truffle.api.object.DynamicObject.GetNode.create();
            for (int repeat = 0; repeat < 8; repeat++) {
                assertSame(fallback, selection.execute(readerState, "liveName", false));
            }
            int outerDepth = ProtosLexicalSelectionNode.ownerDepth(environment, "liveName");
            assertTrue(outerDepth > 0);
            var outerOwner = ProtosLexicalSelectionNode.ownerOrNull(environment, outerDepth);
            assertNull(owner.materializedContextOrNullForRuntime());

            ProtosExecutionContextValue context = assertInstanceOf(ProtosExecutionContextValue.class,
                    ownerClosure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(owner));
            var authority = owner.publishedClosureLexicalAuthorityForRuntime();
            assertSame(authority, context.lexicalBindingAuthorityForRuntime());
            assertSame(context, owner.context());
            assertSame(environment, reader.capturedLexicalEnvironmentForRuntime());
            assertSame(outerOwner, ProtosLexicalSelectionNode.ownerOrNull(environment,
                    ProtosLexicalSelectionNode.ownerDepth(environment, "liveName")));
            assertSame(fallback, selection.execute(readerState, "liveName", false));
            assertSame(fallback, execute(f, reader));

            // The captured node remains deferred even though its owner has published a frame view.
            assertTrue(environment.isDeferredForRuntime());
            assertTrue(environment.mayHoldBindingsForRuntime());
            context.createLocalSlot("liveName", nearer);
            assertSame(authority, context.lexicalBindingAuthorityForRuntime());
            assertFalse(ProtosLexicalSelectionNode.nearerScopesLackBinding(
                    environment, outerDepth, "liveName"));
            assertSame(environment, ProtosLexicalSelectionNode.ownerOrNull(environment,
                    ProtosLexicalSelectionNode.ownerDepth(environment, "liveName")));
            assertSame(nearer, selection.execute(readerState, "liveName", false));
            assertSame(nearer, execute(f, reader));
            assertTrue(environment.isDeferredForRuntime());
            assertSame(context, environment.context());
            assertSame(context, reader.capturedLexicalContexts().get(0));
            assertSame(authority, context.lexicalBindingAuthorityForRuntime());
            assertNull(get.execute(context, "liveName", null));

            for (int repeat = 0; repeat < 8; repeat++) {
                context.assignLocalSlot("liveName", ProtosNullValue.INSTANCE);
                assertTrue(authority.containsBinding("liveName"));
                assertSame(ProtosNullValue.INSTANCE, selection.execute(readerState, "liveName", false));
                assertSame(ProtosNullValue.INSTANCE, execute(f, reader));
                assertSame(ProtosNullValue.INSTANCE, context.removeLocalSlot("liveName"));
                assertFalse(authority.containsBinding("liveName"));
                assertSame(fallback, selection.execute(readerState, "liveName", false));
                assertSame(fallback, execute(f, reader));
                assertSame(outerOwner, ProtosLexicalSelectionNode.ownerOrNull(environment,
                        ProtosLexicalSelectionNode.ownerDepth(environment, "liveName")));
                context.createLocalSlot("liveName", recreated);
                assertSame(recreated, selection.execute(readerState, "liveName", false));
                assertSame(recreated, execute(f, reader));
                assertSame(recreated, authority.readBinding("liveName").orElseThrow());
                assertNull(get.execute(context, "liveName", null));
                assertSame(context, owner.context());
                assertSame(context, environment.context());
                assertSame(authority, context.lexicalBindingAuthorityForRuntime());
                assertSame(sameTarget, reader.executionPlan().orElseThrow()
                        .bytecodeActivationRootForTesting().getCallTarget());
            }
            assertNull(readerState.materializedContextOrNullForRuntime());
        });
    }

    // ---- Guest-level D179 semantics -------------------------------------------

    @Test
    void removedBindingRevealsOuterLexicalBindingAndRecreationRestoresIt() throws Exception {
        withFixture(f -> assertEquals(213L, run(f,
                "make: () => {\n"
                        + " x: 1\n"
                        + " inner: () => {\n"
                        + "  x: 2\n"
                        + "  saved: context\n"
                        + "  read: () => x\n"
                        + "  before: read()\n"
                        + "  saved.removeSlot(\"x\")\n"
                        + "  after: read()\n"
                        + "  x: 3\n"
                        + "  again: read()\n"
                        + "  before * 100 + after * 10 + again\n"
                        + " }\n"
                        + " inner()\n"
                        + "}\n"
                        + "make()")));
    }

    @Test
    void removedBindingRevealsReceiverSlotAfterLexicalExhaustion() throws Exception {
        withFixture(f -> assertEquals(7L, run(f,
                "holder: {\n"
                        + " y: 7\n"
                        + " probe: () => {\n"
                        + "  y: 1\n"
                        + "  saved: context\n"
                        + "  saved.removeSlot(\"y\")\n"
                        + "  y\n"
                        + " }\n"
                        + "}\n"
                        + "holder.probe()")));
    }

    @Test
    void duplicateCreationIsRejected() throws Exception {
        withFixture(f -> {
            assertThrows(ProtosSignalException.class,
                    () -> execute(f, closure(f, "(() => { x: 1\n x: 2 })")));
            assertThrows(ProtosSignalException.class,
                    () -> execute(f, closure(f, "(() => { saved: context\n saved.x: 1\n x: 2 })")));
        });
    }

    @Test
    void presentGuestNullIsNotAbsence() throws Exception {
        withFixture(f -> {
            assertSame(ProtosNullValue.INSTANCE, run(f,
                    "make: () => { x: 5\n inner: () => { x: null\n saved: context\n x }\n inner() }\n"
                            + "make()"));
            assertEquals(5L, run(f,
                    "makeAfterRemoval: () => { x: 5\n inner: () => { x: null\n saved: context\n"
                            + " saved.removeSlot(\"x\")\n x }\n inner() }\n"
                            + "makeAfterRemoval()"));
        });
    }

    @Test
    void frozenAndClosedContextsRejectLexicalMutation() throws Exception {
        withFixture(f -> {
            assertThrows(ProtosSignalException.class, () -> execute(f, closure(f,
                    "(() => { x: 1\n saved: context\n saved.freeze()\n x = 2 })")));
            assertThrows(ProtosSignalException.class, () -> execute(f, closure(f,
                    "(() => { saved: context\n saved.close()\n y: 1 })")));
            assertEquals(2L, execute(f, closure(f,
                    "(() => { y: 1\n saved: context\n saved.close()\n y = 2\n y })")));
        });
    }

    @Test
    void separateInvocationsNeverShareLocalState() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f, "((v) => { x: v\n context })");
            ProtosObjectValue first = assertInstanceOf(ProtosObjectValue.class, execute(f, make, 1L));
            ProtosObjectValue second = assertInstanceOf(ProtosObjectValue.class, execute(f, make, 2L));
            assertNotSame(first, second);
            first.assignLocalSlot("x", 10L);
            assertEquals(10L, local(first, "x"));
            assertEquals(2L, local(second, "x"));
        });
    }

    @Test
    void publishedViewsShareCoordinatesWithoutSharingInvocationValues() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f, "((v) => { x: v\n context })");
            ProtosActivation first = invocation(f, make, 1L);
            ProtosActivation second = invocation(f, make, 2L);
            var plan = make.executionPlan().orElseThrow();
            var root = plan.bytecodeActivationRootForTesting();
            root.getRootNodes().ensureComplete();
            root.getBytecodeNode().setUncachedThreshold(0);
            plan.executeBytecodeActivationForTesting(first);
            plan.executeBytecodeActivationForTesting(second);

            var firstView = assertInstanceOf(ProtosBytecodeLexicalFrameView.class,
                    first.publishedClosureLexicalAuthorityForRuntime());
            var secondView = assertInstanceOf(ProtosBytecodeLexicalFrameView.class,
                    second.publishedClosureLexicalAuthorityForRuntime());
            var offsets = ProtosBytecodeLexicalFrameView.class.getDeclaredField("localOffsets");
            offsets.setAccessible(true);
            assertSame(offsets.get(firstView), offsets.get(secondView));

            first.context().assignLocalSlot("x", 10L);
            assertEquals(10L, local(first.context(), "x"));
            assertEquals(2L, local(second.context(), "x"));
            root.getRootNodes().ensureSourceInformation();
            second.context().assignLocalSlot("x", 20L);
            assertEquals(10L, local(first.context(), "x"));
            assertEquals(20L, local(second.context(), "x"));
        });
    }

    @Test
    void generatedRangeIsPublishedOnceAndSharedWithoutSharingInvocationStorage() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f, "((v) => { x: v\n context })");
            ProtosBytecodeRootNode root = make.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
            assertSame(null, root.lexicalFrameRangeOrNull());
            assertEquals(2, root.lexicalFrameLayoutOrNull().size());
            ProtosActivation firstActivation = invocation(f, make, 1L);
            ProtosObjectValue preexisting = firstActivation.context();
            Object dynamic = newObject();
            preexisting.createLocalSlot("dynamic", dynamic);
            assertSame(preexisting, make.executionPlan().orElseThrow()
                    .executeBytecodeActivationForTesting(firstActivation));
            var range = root.lexicalFrameRangeOrNull();
            assertNotNull(range);
            assertEquals(root.lexicalFrameLayoutOrNull().size(), range.getLength());
            assertSame(dynamic, local(preexisting, "dynamic"));
            var authority = firstActivation.publishedClosureLexicalAuthorityForRuntime();
            assertNotNull(authority);
            root.getRootNodes().ensureComplete();
            ProtosObjectValue second = assertInstanceOf(ProtosObjectValue.class, execute(f, make, 2L));
            assertSame(range, root.lexicalFrameRangeOrNull(), "reparse must not republish the accessor");
            assertNotSame(preexisting, second);
            assertFalse(second.hasLocalSlot("dynamic"));
            assertEquals(1L, preexisting.removeLocalSlot("x"));
            preexisting.createLocalSlot("x", ProtosNullValue.INSTANCE);
            assertSame(ProtosNullValue.INSTANCE, local(preexisting, "x"));
            assertEquals(2L, local(second, "x"));
            assertSame(authority, firstActivation.publishedClosureLexicalAuthorityForRuntime());
            assertSame(preexisting, firstActivation.context());
            assertEquals(1L, operations(root.getBytecodeNode()).stream()
                    .filter("BindLexicalFrameRange"::equals).count());
        });
    }

    @Test
    void emptyClosureLayoutKeepsPreexistingDynamicContextWithoutRangePublication() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f, "(() => context)");
            ProtosBytecodeRootNode root = make.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
            assertNotNull(root.lexicalFrameLayoutOrNull());
            assertEquals(0, root.lexicalFrameLayoutOrNull().size());
            ProtosActivation activation = invocation(f, make);
            ProtosObjectValue preexisting = activation.context();
            Object value = newObject();
            preexisting.createLocalSlot("dynamic", value);
            assertSame(preexisting, make.executionPlan().orElseThrow()
                    .executeBytecodeActivationForTesting(activation));
            assertSame(value, local(preexisting, "dynamic"));
            assertSame(null, root.lexicalFrameRangeOrNull());
            assertFalse(operations(root.getBytecodeNode()).contains("BindLexicalFrameRange"));
            assertSame(value, preexisting.removeLocalSlot("dynamic"));
        });
    }

    @Test
    void retainedViewFollowsBytecodeTierTransitionAndReparse() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f, "((v) => { x: v\n context })");
            ProtosBytecodeRootNode root =
                    make.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
            root.getBytecodeNode().setUncachedThreshold(1);
            assertEquals(BytecodeTier.UNCACHED, root.getBytecodeNode().getTier());
            ProtosObjectValue early = assertInstanceOf(ProtosObjectValue.class, execute(f, make, 1L));
            execute(f, make, 2L);
            execute(f, make, 3L);
            assertEquals(BytecodeTier.CACHED, root.getBytecodeNode().getTier());
            assertEquals(1L, local(early, "x"));
            root.getRootNodes().ensureSourceInformation();
            early.assignLocalSlot("x", 4L);
            assertEquals(4L, local(early, "x"));
        });
    }

    @Test
    void retainedViewPreservesBindingPresenceAcrossReparse() throws Exception {
        withFixture(f -> {
            ProtosClosureValue make = closure(f,
                    "(() => { ordinary: 1\n captured: 2\n reader: (() => captured)\n context })");
            ProtosActivation activation = invocation(f, make);
            ProtosExecutionContextValue retained = assertInstanceOf(ProtosExecutionContextValue.class,
                    make.executionPlan().orElseThrow().executeBytecodeActivationForTesting(activation));
            ProtosLexicalBindingAuthority authority = retained.lexicalBindingAuthorityForRuntime();
            ProtosClosureValue reader = callable(retained, "reader");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(reader, 0);

            assertEquals(1L, retained.removeLocalSlot("ordinary"));
            assertFalse(authority.containsBinding("ordinary"));
            assertTrue(retained.readLocalSlot("ordinary").isEmpty());
            retained.assignLocalSlot("captured", ProtosNullValue.INSTANCE);
            assertTrue(authority.containsBinding("captured"));
            assertSame(ProtosNullValue.INSTANCE, local(retained, "captured"));
            assertSame(ProtosNullValue.INSTANCE, execute(f, reader));

            make.executionPlan().orElseThrow().bytecodeActivationRootForTesting()
                    .getRootNodes().ensureSourceInformation();

            assertFalse(retained.hasLocalSlot("ordinary"));
            assertFalse(authority.containsBinding("ordinary"));
            assertTrue(authority.readBinding("ordinary").isEmpty());
            assertTrue(retained.hasLocalSlot("captured"));
            assertTrue(authority.containsBinding("captured"));
            assertSame(ProtosNullValue.INSTANCE, authority.readBinding("captured").orElseThrow());
            assertSame(ProtosNullValue.INSTANCE, execute(f, reader));
            retained.createLocalSlot("ordinary", 3L);
            assertEquals(3L, authority.readBinding("ordinary").orElseThrow());
            retained.assignLocalSlot("captured", 4L);
            assertEquals(3L, retained.removeLocalSlot("ordinary"));
            retained.createLocalSlot("ordinary", ProtosNullValue.INSTANCE);
            assertSame(ProtosNullValue.INSTANCE, authority.readBinding("ordinary").orElseThrow());
            assertEquals(4L, retained.removeLocalSlot("captured"));
            assertFalse(authority.containsBinding("captured"));
            retained.createLocalSlot("captured", 4L);
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(reader, 0));
            assertEquals(4L, cell.valueOrNull());
            assertEquals(4L, execute(f, reader));
            assertSame(authority, retained.lexicalBindingAuthorityForRuntime());
            assertSame(retained, activation.context());
        });
    }

    @Test
    void publishedBindingsStayAuthoritativeAfterAdmittedOperations() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f,
                    "(() => { a: [3, 4]\n n: a[0] + a[1]\n saved: context\n"
                            + " Base: { tag: 5 }\n o: Base {}\n t: 0\n i: 0\n"
                            + " while(i < 3) {\n t = t + o.tag\n i = i + 1\n }\n"
                            + " saved.n = n * t\n result: n\n Base.tag = 1\n"
                            + " result + o.tag })");
            ProtosActivation activation = invocation(f, closure);
            Object result = closure.executionPlan().orElseThrow()
                    .executeBytecodeActivationForTesting(activation);
            assertEquals(106L, result);
            assertEquals(105L, local(activation.context(), "n"));
        });
    }

    // D262-A guest reflective createSlot/updateSlot enter the same frame-backed
    // authority as lexical execution: no second store, no duplicate binding.

    @Test
    void reflectiveCreationOutsideLayoutDoesNotOverwriteLocalOrCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: 1\n y: 2\n reader: (() => y)\n saved: context\n"
                            + " saved.createSlot(\"additional\", 7)\n context })");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(callable(context, "reader"), 0);
            assertEquals(1L, local(context, "x"));
            assertEquals(2L, local(context, "y"));
            assertEquals(2L, cell.valueOrNull());
            assertEquals(2L, execute(f, callable(context, "reader")));
            assertEquals(7L, local(context, "additional"));
        });
    }

    @Test
    void reflectiveUpdateChangesDeclaredLocalPhysicalValue() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f,
                    "((replacement) => { x: 1\n saved: context\n"
                            + " saved.updateSlot(\"x\", replacement)\n x })");
            Object replacement = newObject();
            assertSame(replacement, execute(f, closure, replacement));
            assertTrue(operations(activationNode(closure)).contains("LoadLexicalLocal"));
        });
    }

    @Test
    void reflectiveUpdateOfCapturedBindingKeepsSharedCell() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { x: 1\n first: (() => x)\n second: (() => x)\n saved: context\n"
                            + " update: ((v) => saved.updateSlot(\"x\", v))\n context })");
            ProtosClosureValue first = callable(context, "first");
            ProtosClosureValue second = callable(context, "second");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(first, 0);
            Object replacement = newObject();
            assertSame(replacement, execute(f, callable(context, "update"), replacement));
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(first, 0));
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(second, 0));
            assertSame(replacement, cell.valueOrNull());
            assertSame(replacement, execute(f, first));
            assertSame(replacement, execute(f, second));
            assertSame(replacement, local(context, "x"));
        });
    }

    @Test
    void reflectiveRecreationAfterRemovalReusesOriginalBinding() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { y: {}\n reader: (() => y)\n saved: context\n"
                            + " recreate: ((v) => { saved.removeSlot(\"y\")\n"
                            + " saved.createSlot(\"y\", v) })\n context })");
            ProtosClosureValue reader = callable(context, "reader");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(reader, 0);
            Object replacement = newObject();
            assertSame(replacement, execute(f, callable(context, "recreate"), replacement));
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(reader, 0));
            assertSame(replacement, cell.valueOrNull());
            assertSame(replacement, local(context, "y"));
            assertSame(replacement, execute(f, reader));
        });
    }

    @Test
    void reflectionAndLexicalExecutionObserveOneValueAndMembership() throws Exception {
        withFixture(f -> assertSame(Boolean.TRUE, execute(f, closure(f,
                "(() => { saved: context\n saved.createSlot(\"late\", 5)\n a: late\n"
                        + " saved.updateSlot(\"late\", 6)\n"
                        + " (a == 5) && (late == 6) && saved.hasSlot(\"late\")"
                        + " && (saved.slotValue(\"late\") == 6) })"))));
    }

    @Test
    void separatelyConstructedEqualNameSelectsTheDeclaredBinding() throws Exception {
        withFixture(f -> {
            ProtosObjectValue context = observed(f,
                    "(() => { xy: 1\n saved: context\n"
                            + " saved.updateSlot(\"x\" + \"y\", 2)\n context })");
            assertEquals(2L, local(context, "xy"));
            assertEquals(
                    1L,
                    context.localSlotsSnapshot().keySet().stream()
                            .filter("xy"::equals)
                            .count());
        });
    }

    @Test
    void reflectiveSendToOrdinaryObjectKeepsDirectLocalInstructions() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f,
                    "((o) => { x: 1\n o.createSlot(\"k\", x)\n x = 2\n x })");
            ProtosObjectValue target = newObject();
            assertEquals(2L, execute(f, closure, target));
            assertEquals(1L, local(target, "k"));
            List<String> names = operations(activationNode(closure));
            assertTrue(names.stream().anyMatch(n -> n.startsWith("load.local")));
            assertTrue(names.stream().anyMatch(n -> n.startsWith("store.local")));
            assertFalse(names.contains("PublishCurrentClosureContext"));
            assertFalse(names.contains("EnsureCurrentClosureLexicalView"));
        });
    }

    @Test
    void publishedCaptureSurvivesLaterInvocationArgumentFailure() throws Exception {
        withFixture(f -> {
            ProtosObjectValue holder = newObject();
            holder.createLocalSlot("saved", ProtosNullValue.INSTANCE);
            f.module.context().createLocalSlot("holder", holder);
            ProtosClosureValue closure = closure(f,
                    "((value) => { x: value\n reader: (() => x)\n"
                            + " holder.saved = reader\n"
                            + " context.removeSlot(\"value\")\n"
                            + " holder.missing(x, Error().signal())\n later: 9 })");
            Object value = newObject();
            ProtosActivation activation = invocation(f, closure, value);
            ProtosObjectValue observed = activation.context();
            assertThrows(ProtosSignalException.class,
                    () -> closure.executionPlan().orElseThrow()
                            .executeBytecodeActivationForTesting(activation));

            ProtosClosureValue reader = callable(holder, "saved");
            var cell = ProtosCapturedBindingTestSupport.capturedBinding(reader, 0);
            assertSame(value, execute(f, reader));
            assertSame(value, cell.valueOrNull());
            assertSame(observed, activation.context());
            assertTrue(observed.hasLocalSlot("x"));
            assertSame(value, local(observed, "x"));
            assertFalse(observed.hasLocalSlot("value"));
            assertFalse(observed.hasLocalSlot("later"));
            Object replacement = newObject();
            observed.assignLocalSlot("x", replacement);
            assertEquals(cell, ProtosCapturedBindingTestSupport.capturedBinding(reader, 0));
            assertSame(replacement, execute(f, reader));
        });
    }

    @Test
    void externalNameReadDoesNotPrematurelyInstallFrameAuthority() throws Exception {
        withFixture(f -> {
            ProtosClosureValue closure = closure(f,
                    "(() => { x: 7\n Encoding })");

            var root = closure.executionPlan().orElseThrow()
                    .bytecodeActivationRootForTesting();

            var layout = root.lexicalFrameLayoutOrNull();
            assertNotNull(layout);
            assertTrue(layout.indexOf("x") >= 0);
            assertEquals(-1, layout.indexOf("Encoding"));

            BytecodeNode bytecode = root.getBytecodeNode();
            var site = bytecode.getInstructionsAsList().stream()
                    .filter(instruction -> instruction.getName()
                            .contains("AccessNamedLexicalCurrent"))
                    .filter(instruction -> instruction.getArguments().stream()
                            .anyMatch(argument -> argument.getKind()
                                    == com.oracle.truffle.api.bytecode.Instruction.Argument.Kind.CONSTANT
                                    && "Encoding".equals(argument.asConstant())))
                    .findFirst().orElseThrow();

            Object encoding = f.module.prelude().orElseThrow()
                    .bindings().readLocalSlot("Encoding").orElseThrow();

            ProtosActivation activation = invocation(f, closure);
            ProtosObjectValue context = activation.context();

            var entry = ProtosDispatchTestSupport.rich(
                    root.getCallTarget(), activation);

            var frame = com.oracle.truffle.api.Truffle.getRuntime()
                    .createVirtualFrame(
                            entry.targetArguments(), root.getFrameDescriptor());

            var selection = ProtosLexicalSelectionNodeGen.getUncached();

            assertNull(activation.publishedClosureLexicalAuthorityForRuntime());

            for (int repeat = 0; repeat < 4; repeat++) {
                assertSame(encoding,
                        ProtosBytecodeRootNode.AccessNamedLexicalCurrent.compact(
                                ProtosNamedLexicalAccess.LOOKUP, "Encoding",
                                frame, root, bytecode, site.getBytecodeIndex(),
                                selection));

                assertNull(activation.publishedClosureLexicalAuthorityForRuntime());

                for (Object shadow : List.of(Boolean.TRUE, ProtosNullValue.INSTANCE)) {
                    context.createLocalSlot("Encoding", shadow);

                    assertSame(shadow,
                            ProtosBytecodeRootNode.AccessNamedLexicalCurrent.compact(
                                    ProtosNamedLexicalAccess.LOOKUP, "Encoding",
                                    frame, root, bytecode, site.getBytecodeIndex(),
                                    selection));

                    assertNull(activation.publishedClosureLexicalAuthorityForRuntime());
                    assertSame(context, activation.context());

                    context.removeLocalSlot("Encoding");
                }
            }

            // Genuine root execution must still preserve the published
            // activation's physical bindings when leaving the root.
            assertSame(encoding, ProtosDispatchTestSupport.enter(entry));
            assertSame(context, activation.context());
            assertNotNull(activation.publishedClosureLexicalAuthorityForRuntime());
            assertEquals(7L, local(context, "x"));
        });
    }

    @Test
    void publishedActivationWhoseScopeNeverEscapedRetainsNoFrameView() throws Exception {
        withFixture(f -> {
            ProtosClosureValue normal = closure(f, "(() => { x: 7\n x })");
            ProtosClosureValue failing = closure(f, "(() => { x: 7\n Error().signal() })");
            for (int repeat = 0; repeat < 4; repeat++) {
                ProtosActivation returned = publishedCompactInvocation(f, normal);
                assertEquals(7L, enter(normal, returned));
                assertFalse(returned.lexicalScopeEscapedForRuntime());
                assertNull(returned.publishedClosureLexicalAuthorityForRuntime());

                ProtosActivation thrown = publishedCompactInvocation(f, failing);
                assertThrows(ProtosSignalException.class, () -> enter(failing, thrown));
                assertFalse(thrown.lexicalScopeEscapedForRuntime());
                assertNull(thrown.publishedClosureLexicalAuthorityForRuntime());
            }
        });
    }

    @Test
    void capturedEnvironmentKeepsItsBindingsAfterNormalAndExceptionalExit() throws Exception {
        withFixture(f -> {
            ProtosClosureValue normal = closure(f, "(() => { x: 7\n x })");
            ProtosClosureValue failing = closure(f, "(() => { x: 7\n Error().signal() })");
            for (int repeat = 0; repeat < 4; repeat++) {
                // An unescaped exit first, so the site has seen both states.
                assertEquals(7L, execute(f, normal));
                ProtosActivation returned = publishedCompactInvocation(f, normal);
                ProtosLexicalEnvironment afterReturn = returned.lexicalEnvironmentForClosureCapture();
                assertEquals(7L, enter(normal, returned));
                assertLiveAfterExit(returned, afterReturn);

                ProtosActivation thrown = publishedCompactInvocation(f, failing);
                ProtosLexicalEnvironment afterThrow = thrown.lexicalEnvironmentForClosureCapture();
                assertThrows(ProtosSignalException.class, () -> enter(failing, thrown));
                assertLiveAfterExit(thrown, afterThrow);
            }
        });
    }

    @Test
    void existingContextKeepsItsBindingsAfterNormalAndExceptionalExit() throws Exception {
        withFixture(f -> {
            for (String body : List.of("x", "Error().signal()")) {
                ProtosClosureValue closure = closure(f, "(() => { x: 7\n " + body + " })");
                ProtosActivation activation = invocation(f, closure);
                ProtosObjectValue context = activation.context();
                if (body.equals("x")) {
                    assertEquals(7L, enter(closure, activation));
                } else {
                    assertThrows(ProtosSignalException.class, () -> enter(closure, activation));
                }
                assertSame(context, activation.context());
                assertEquals(7L, local(context, "x"));
                context.assignLocalSlot("x", 8L);
                assertEquals(8L, local(context, "x"));
            }
        });
    }

    /* The activation an ordinary guest call publishes: its Context is still deferred. */
    private static ProtosActivation publishedCompactInvocation(
            Fixture fixture, ProtosClosureValue closure) {
        ProtosActivation activation = ProtosFrameArguments.activation(
                ProtosCompactCallTestSupport.compactDirectClosureCall(
                        closure, fixture.module, null, new Object[0]));
        assertNull(activation.materializedContextOrNullForRuntime());
        return activation;
    }

    private static Object enter(ProtosClosureValue closure, ProtosActivation activation) {
        return closure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(activation);
    }

    private static void assertLiveAfterExit(
            ProtosActivation activation, ProtosLexicalEnvironment environment) {
        assertNotNull(activation.publishedClosureLexicalAuthorityForRuntime());
        assertTrue(environment.isDeferredForRuntime());
        assertEquals(7L, environment.readLocalSlotForRuntime("x").orElseThrow());
        environment.assignLocalSlotForRuntime("x", 8L);
        assertEquals(8L, local(environment.context(), "x"));
    }

    /* Instruction names without the custom-operation prefix and quickening suffix. */
    private static List<String> operations(BytecodeNode node) {
        return node.getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of)
                .map(name -> name.startsWith("c.") ? name.substring(2) : name)
                .map(name -> name.indexOf('$') < 0 ? name : name.substring(0, name.indexOf('$')))
                .toList();
    }

    private static BytecodeNode activationNode(ProtosClosureValue closure) {
        return closure.executionPlan()
                .orElseThrow()
                .bytecodeActivationRootForTesting()
                .getBytecodeNode();
    }

    private record Fixture(ProtosLanguage language, ProtosActivation module) {}

    private interface FixtureTest {
        void run(Fixture fixture) throws Exception;
    }

    private static void withFixture(FixtureTest test) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosPrelude prelude =
                        new ProtosCoreBootstrap().bootstrap(
                                java.nio.file.Path.of("protos", "lib", "core"));

                test.run(
                        new Fixture(
                                LANGUAGE_REF.get(null),
                                prelude.newModuleActivation()));
            } finally {
                context.leave();
            }
        }
    }

    private static ProtosClosureValue closure(Fixture fixture, String characters) {
        return assertInstanceOf(ProtosClosureValue.class, run(fixture, characters));
    }

    private static ProtosActivation invocation(Fixture fixture, ProtosClosureValue closure, Object... supplied) {
        return ProtosActivation.forClosureInvocation(
                closure,
                List.of(supplied),
                fixture.module.prelude().orElseThrow(),
                fixture.module.actorModuleState(),
                fixture.module.currentModuleKey().orElse(null),
                fixture.module.executionDomain());
    }

    private static Object execute(Fixture fixture, ProtosClosureValue closure, Object... supplied) {
        return closure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(
                invocation(fixture, closure, supplied));
    }

    private static ProtosObjectValue observed(Fixture fixture, String source) {
        return assertInstanceOf(ProtosObjectValue.class, execute(fixture, closure(fixture, source)));
    }

    private static Object local(ProtosObjectValue object, String name) {
        return object.readLocalSlot(name).orElseThrow();
    }

    private static ProtosClosureValue callable(ProtosObjectValue object, String name) {
        return assertInstanceOf(ProtosClosureValue.class, local(object, name));
    }

    private static Object run(Fixture fixture, String characters) {
        return lower(fixture.language, characters).getCallTarget().call(fixture.module);
    }

    private static ProtosBytecodeRootNode lower(ProtosLanguage language, String characters) {
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, "i115-published-context.protos").build();
        return new CanonicalToBytecodeLowerer(language, source).lowerRoot(canonicalize(characters));
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer().canonicalize(new ProtosParser(characters).parseProgram());
    }

    private static ProtosObjectValue newObject() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject());
    }
}
