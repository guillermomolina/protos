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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosExecutionContextValue;
import com.guillermomolina.protos.runtime.ProtosLexicalCell;
import com.guillermomolina.protos.runtime.ProtosLexicalEnvironment;
import com.guillermomolina.protos.runtime.ProtosModuleBindingLocation;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.source.Source;
import java.util.List;
import java.util.Set;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * I115 focal evidence for the single lexical storage model chosen at
 * lowering time: module (ROOT) declarations are NAME bindings of the module
 * context, ordinary Closure bindings are Bytecode DSL locals, bindings
 * captured by a nested Closure are shared cells, dynamic names are one name
 * operation, and explicit targets keep member operations. Every assertion
 * inspects the emitted instructions as well as the value.
 */
final class ProtosI115LexicalStorageConvergenceTest {
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    /** Storage-selection operations retired by I115; never emitted for any binding. */
    private static final Set<String> RETIRED_SELECTION =
            Set.of(
                    "IsCompactLocalFrame",
                    "ReadRootFrameLocal",
                    "ResolveRootFrameLocalWriteTarget",
                    "AssignRootFrameLocal",
                    "CreateCurrentFrameLocal",
                    "InstallFrameLexicalAuthority",
                    "BindUnaryFrameParameter",
                    "BindRequiredFrameParameter",
                    "BindClosureFrameParameter",
                    "BindClosureIndexedParameter",
                    "ReadFrameLocal",
                    "ReadCapturedFrameLocalAtRoot",
                    "EnsureLiveFrameLexicalAuthority",
                    "PromoteFrameLexicalAuthority",
                    // I115-S1c-L: no legacy frame-authority or captured-access
                    // operation and no uninitialized-binding shortcut reappears.
                    "UninitializedBinding",
                    "ReadCapturedFrameLocal",
                    "ResolveCapturedWritableLexicalTarget",
                    "SelectCapturedMaterializedOwnerFrame",
                    "ResolveCapturedMaterializedWritableLexicalTarget",
                    "ReadInlineCapturedFrameLocal");

    private static final Set<String> CELL_OPERATIONS =
            Set.of(
                    "CreateCell",
                    "LoadCell",
                    "StoreCell",
                    "LoadCapturedCell",
                    "CaptureClosureCells",
                    "LoadLexicalCell",
                    "SelectLexicalCellWrite",
                    "AssignLexicalCell",
                    "CreateLexicalCell");

    /* I115-S1c-L operations that bind or project an escaped frame. */
    private static final Set<String> FRAME_PUBLICATION =
            Set.of("EnsureCurrentClosureLexicalView", "PublishCurrentClosureContext");

    /* The first invocation precedes x's establishment in the captured module. */
    /* Executions that warm an activation root before its reads are rechecked. */
    private static final int WARM_ROUNDS = 200;

    private static final String MODULE_CANDIDATE_SOURCE =
            "reader: (() => x)\n"
                    + "receiver: { x: {}\n read: reader }\n"
                    + "before: receiver.read()\n"
                    + "x: {}\n"
                    + "reader";

    @Test
    void moduleRootCreatesItsBindingsInTheModuleContext() throws Exception {
        withFixture(
                fixture -> {
                    ProtosBytecodeRootNode root = lower(fixture.language, "x: 1\ny: x\ny");
                    List<String> names = operations(root.getBytecodeNode());

                    assertEquals(1L, root.getCallTarget().call(fixture.module));
                    assertEquals(1L, slot(fixture.module, "x"));
                    assertEquals(1L, slot(fixture.module, "y"));
                    assertTrue(names.contains("CreateCurrentLocalSlot"), names::toString);
                    assertNoRetiredSelection(names);
                    assertNoCellOperation(names);
                });
    }

    @Test
    void moduleRootCandidateFallsBackToPreludeBeforeEstablishment() throws Exception {
        withFixture(
                fixture -> {
                    ProtosBytecodeRootNode root =
                            lower(
                                    fixture.language,
                                    "before: Context\nContext: {}\nafter: Context\nbefore");
                    List<String> names = operations(root.getBytecodeNode());
                    ProtosObjectValue preludeContext =
                            fixture.module.prelude().orElseThrow().contextPrototype();

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertSame(preludeContext, root.getCallTarget().call(fixture.module));
                    assertSame(preludeContext, slot(fixture.module, "before"));
                    Object moduleContext = slot(fixture.module, "Context");
                    assertNotSame(preludeContext, moduleContext);
                    assertSame(moduleContext, slot(fixture.module, "after"));
                });
    }

    @Test
    void sourceBackedModuleBindingsArePublishedByTheGeneralCreation() throws Exception {
        withFixture(
                fixture -> {
                    Object result =
                            run(
                                    fixture,
                                    "ifNotNull: ((value) => value)\n"
                                            + "ifNull: ((value) => value)\n"
                                            + "ifNotNull");

                    assertSame(slot(fixture.module, "ifNotNull"), result);
                    assertInstanceOf(ProtosClosureValue.class, slot(fixture.module, "ifNull"));
                });
    }

    @Test
    void twoModulesDoNotShareMutableBindings() throws Exception {
        withFixture(
                fixture -> {
                    ProtosActivation other =
                            fixture.module.prelude().orElseThrow().newModuleActivation();
                    lower(fixture.language, "x: 1").getCallTarget().call(fixture.module);
                    lower(fixture.language, "x: 2").getCallTarget().call(other);

                    assertEquals(1L, slot(fixture.module, "x"));
                    assertEquals(2L, slot(other, "x"));
                    assertNotSame(fixture.module.context(), other.context());
                });
    }

    @Test
    void closureWithTwoLocalsUsesOnlyNativeLocals() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure = closure(fixture, "(() => { a: 1\n b: a\n b })");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.stream().anyMatch(name -> name.startsWith("store.local")), names::toString);
                    assertTrue(names.stream().anyMatch(name -> name.startsWith("load.local")), names::toString);
                    assertFalse(names.contains("Lookup"), names::toString);
                    assertFalse(names.contains("CurrentActivation"), names::toString);
                    assertNoRetiredSelection(names);
                    assertNoCellOperation(names);
                    assertEquals(1L, execute(fixture, closure));
                });
    }

    @Test
    void unaryParameterIsStoredFromTheCallAbiIntoItsLocal() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure = closure(fixture, "((n) => n)");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.contains("CopySuppliedArguments"), names::toString);
                    assertTrue(names.stream().anyMatch(name -> name.startsWith("load.local")), names::toString);
                    assertNoRetiredSelection(names);
                    assertNoCellOperation(names);
                    assertEquals(7L, execute(fixture, closure, 7L));
                });
    }

    @Test
    void multipleDefaultAndRestParametersUseTheirClassifiedStorage() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure = closure(fixture, "((a, b: a, ...rest) => b)");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.contains("LoadSuppliedArgument"), names::toString);
                    assertTrue(names.contains("HasSuppliedArgument"), names::toString);
                    assertTrue(names.contains("LoadRestArguments"), names::toString);
                    assertNoRetiredSelection(names);
                    assertNoCellOperation(names);
                    // The default evaluates after a is bound.
                    assertEquals(3L, execute(fixture, closure, 3L));
                    assertEquals(4L, execute(fixture, closure, 3L, 4L));
                });
    }

    @Test
    void longAndDoubleValuesKeepTheirRepresentationThroughLocals() throws Exception {
        withFixture(
                fixture -> {
                    assertInstanceOf(
                            Long.class,
                            execute(fixture, closure(fixture, "(() => { i: 1\n j: i\n j })")));
                    assertInstanceOf(
                            Double.class,
                            execute(fixture, closure(fixture, "(() => { d: 2.5\n e: d\n e })")));
                });
    }

    @Test
    void immediateLiteralCallKeepsDirectInlineStorage()
            throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue outer =
                            closure(fixture, """
                                    (() => {
                                        value: 41
                                        (() => value + 1)()
                                    })
                                    """);

                    List<String> names =
                            operations(activationNode(outer));

                    assertFalse(names.contains("CreateCell"), names::toString);
                    assertFalse(names.contains("StoreCell"), names::toString);
                    assertFalse(names.contains("LoadCell"), names::toString);
                    assertFalse(names.contains("CaptureClosureCells"), names::toString);
                    assertTrue(
                            names.stream().anyMatch(
                                    name -> name.startsWith("load.local")),
                            names::toString);
                    assertNoRetiredSelection(names);
                    assertEquals(42L, execute(fixture, outer));
                });
    }

    @Test
    void capturedBindingIsOneCellSharedByReference() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure =
                            closure(
                                    fixture,
                                    "(() => { a: 1\n"
                                            + " set: ((v) => a = v)\n"
                                            + " get: (() => a)\n"
                                            + " set(5)\n"
                                            + " get() })");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.contains("CreateCell"), names::toString);
                    assertTrue(names.contains("StoreCell"), names::toString);
                    assertTrue(names.contains("CaptureClosureCells"), names::toString);
                    assertNoRetiredSelection(names);
                    assertEquals(5L, execute(fixture, closure));
                });
    }

    @Test
    void twoClosuresCapturingOneBindingShareTheSameCell() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue object =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "(() => { a: 1\n"
                                                            + " o: { first: (() => a)\n"
                                                            + " second: (() => a) }\n"
                                                            + " o })")));
                    ProtosClosureValue first =
                            assertInstanceOf(
                                    ProtosClosureValue.class,
                                    object.readLocalSlot("first").orElseThrow());
                    ProtosClosureValue second =
                            assertInstanceOf(
                                    ProtosClosureValue.class,
                                    object.readLocalSlot("second").orElseThrow());

                    ProtosLexicalCell[] firstCells = first.capturedCellsForRuntime();
                    ProtosLexicalCell[] secondCells = second.capturedCellsForRuntime();
                    assertEquals(1, firstCells.length);
                    assertEquals(1, secondCells.length);
                    assertNotSame(firstCells, secondCells);

                    ProtosLexicalCell cell = firstCells[0];
                    assertSame(cell, secondCells[0]);
                    assertEquals(1L, cell.valueOrNullForRuntime());

                    cell.setForRuntime(9L);
                    assertEquals(9L, execute(fixture, first));
                    assertEquals(9L, execute(fixture, second));
                    assertSame(firstCells, first.capturedCellsForRuntime());
                    assertSame(secondCells, second.capturedCellsForRuntime());
                    assertSame(cell, firstCells[0]);
                    assertSame(cell, secondCells[0]);

                    List<String> reader = operations(activationNode(first));
                    assertTrue(reader.contains("LoadCapturedCell"), reader::toString);
                    assertTrue(reader.contains("LoadCell"), reader::toString);
                    assertNoRetiredSelection(reader);
                });
    }

    @Test
    void freshCapturingClosuresKeepIndependentCellsAndSharedCode() throws Exception {
        withFixture(fixture -> {
            ProtosClosureValue factory = closure(fixture, """
                    (start) => {
                        value: start
                        () => {
                            value = value + 1
                            value
                        }
                    }
                    """);

            ProtosClosureValue first = assertInstanceOf(
                    ProtosClosureValue.class,
                    execute(fixture, factory, 10L));
            ProtosClosureValue second = assertInstanceOf(
                    ProtosClosureValue.class,
                    execute(fixture, factory, 100L));

            assertNotSame(first, second);

            ProtosLexicalCell[] firstCells = first.capturedCellsForRuntime();
            ProtosLexicalCell[] secondCells = second.capturedCellsForRuntime();

            assertEquals(1, firstCells.length);
            assertEquals(1, secondCells.length);
            assertNotSame(firstCells, secondCells);
            assertNotSame(firstCells[0], secondCells[0]);

            ProtosLexicalCell firstCell = firstCells[0];
            ProtosLexicalCell secondCell = secondCells[0];

            assertSame(
                    first.executionPlan().orElseThrow()
                            .bytecodeActivationRootForTesting().getCallTarget(),
                    second.executionPlan().orElseThrow()
                            .bytecodeActivationRootForTesting().getCallTarget());

            assertEquals(11L, execute(fixture, first));
            assertEquals(101L, execute(fixture, second));
            assertEquals(12L, execute(fixture, first));
            assertEquals(102L, execute(fixture, second));

            assertSame(firstCells, first.capturedCellsForRuntime());
            assertSame(secondCells, second.capturedCellsForRuntime());
            assertSame(firstCell, firstCells[0]);
            assertSame(secondCell, secondCells[0]);

            assertEquals(12L, firstCell.valueOrNullForRuntime());
            assertEquals(102L, secondCell.valueOrNullForRuntime());
        });
    }

    @Test
    void freshCapturingClosureInsideLoopKeepsItsOwnBinding() throws Exception {
        withFixture(fixture -> {
            Object result = run(fixture, """
                    run: () => {
                        block: 0
                        total: 0
                        while(block < 8) {
                            value: block
                            rounds: () => {
                                value = value + 1
                                value
                            }
                            total = total + rounds()
                            block = block + 1
                        }
                        total
                    }
                    run()
                    """);
            assertEquals(36L, result);
        });
    }

    @Test
    void rebindingAndParallelProjectionPreserveCaptureLayout() throws Exception {
        withFixture(fixture -> {
            ProtosClosureValue factory = closure(fixture, """
                    (start) => {
                        first: start
                        second: start + 1
                        () => first + second
                    }
                    """);

            ProtosClosureValue original = assertInstanceOf(
                    ProtosClosureValue.class,
                    execute(fixture, factory, 10L));

            ProtosLexicalCell[] originalCells =
                    original.capturedCellsForRuntime();

            assertEquals(2, originalCells.length);
            assertNotSame(originalCells[0], originalCells[1]);

            ProtosLexicalCell firstCell = originalCells[0];
            ProtosLexicalCell secondCell = originalCells[1];

            ProtosObjectValue receiver = newObject();
            ProtosObjectValue home = newObject();

            ProtosClosureValue bound = original.bindMethod(receiver, home);

            assertNotSame(original, bound);
            assertSame(receiver, bound.capturedReceiver());
            assertSame(home, bound.methodHome().orElseThrow());
            assertSame(originalCells, bound.capturedCellsForRuntime());
            assertSame(firstCell, bound.capturedCellsForRuntime()[0]);
            assertSame(secondCell, bound.capturedCellsForRuntime()[1]);

            ProtosClosureExecutionPlan plan =
                    original.executionPlan().orElseThrow();

            ProtosPrelude prelude = fixture.module.prelude().orElseThrow();

            ProtosClosureValue projected = original.parallelProjection(
                    List.of(), newObject(), prelude, plan);

            var rematerializations =
                    new java.util.concurrent.atomic.AtomicInteger();

            ProtosClosureValue deferred = original.parallelProjectionDeferred(
                    List.of(), newObject(), prelude, () -> {
                        rematerializations.incrementAndGet();
                        return plan;
                    });

            ProtosLexicalCell[] projectedCells =
                    projected.capturedCellsForRuntime();
            ProtosLexicalCell[] deferredCells =
                    deferred.capturedCellsForRuntime();

            assertEquals(originalCells.length, projectedCells.length);
            assertEquals(originalCells.length, deferredCells.length);

            assertNotSame(originalCells, projectedCells);
            assertNotSame(originalCells, deferredCells);
            assertNotSame(projectedCells, deferredCells);

            for (int index = 0; index < originalCells.length; index++) {
                assertNotSame(originalCells[index], projectedCells[index]);
                assertNotSame(originalCells[index], deferredCells[index]);
                assertNotSame(projectedCells[index], deferredCells[index]);

                assertTrue(projectedCells[index]
                        .isDiscardedParallelCaptureForRuntime());
                assertTrue(deferredCells[index]
                        .isDiscardedParallelCaptureForRuntime());

                assertNull(projectedCells[index].valueOrNullForRuntime());
                assertNull(deferredCells[index].valueOrNullForRuntime());
            }

            assertEquals(21L, execute(fixture, original));
            assertSame(originalCells, original.capturedCellsForRuntime());
            assertSame(firstCell, originalCells[0]);
            assertSame(secondCell, originalCells[1]);

            assertSame(projectedCells, projected.capturedCellsForRuntime());
            assertSame(deferredCells, deferred.capturedCellsForRuntime());
            assertNull(deferred.preparedExecutionPlanOrNullForRuntime());
            assertEquals(0, rematerializations.get());
        });
    }

    @Test
    void moduleCaptureReadsTheModuleContextNotAPrivateLocal() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure = closure(fixture, "x: 1\n(() => x)");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertNoCellOperation(names);
                    assertNoRetiredSelection(names);

                    fixture.module.context().assignLocalSlot("x", 9L);
                    assertEquals(9L, execute(fixture, closure));
                    int readGlobals = readGlobalCount(closure);
                    for (long round = 0; round < WARM_ROUNDS; round++) {
                        fixture.module.context().assignLocalSlot("x", round);
                        assertEquals(round, execute(fixture, closure), "the warmed read observes the module context");
                    }
                    fixture.module.context().assignLocalSlot("x", 2.5d);
                    assertEquals(2.5d, execute(fixture, closure), "a representation change is observed");
                    assertEquals(readGlobals, readGlobalCount(closure));
                });
    }

    @Test
    void absentCapturedModuleBindingFallsBackToExactReceiverValue() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue reader = closure(fixture, MODULE_CANDIDATE_SOURCE);
                    List<String> names = operations(activationNode(reader));
                    ProtosObjectValue receiver =
                            assertInstanceOf(ProtosObjectValue.class, slot(fixture.module, "receiver"));

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertSame(receiver.readLocalSlot("x").orElseThrow(), slot(fixture.module, "before"));
                    int readGlobals = readGlobalCount(reader);
                    Object moduleValue = slot(fixture.module, "x");
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        assertSame(moduleValue, execute(fixture, reader));
                    }
                    fixture.module.context().removeLocalSlot("x");
                    assertSame(receiver.readLocalSlot("x").orElseThrow(), run(fixture, "receiver.read()"),
                            "after warming, an absent binding still falls back to the exact receiver value");
                    assertEquals(readGlobals, readGlobalCount(reader));
                });
    }

    @Test
    void establishedCapturedModuleBindingTakesPrecedenceOverReceiver() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue reader = closure(fixture, MODULE_CANDIDATE_SOURCE);
                    List<String> names = operations(activationNode(reader));
                    Object moduleValue = slot(fixture.module, "x");

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertNotSame(slot(fixture.module, "before"), moduleValue);
                    assertSame(moduleValue, run(fixture, "receiver.read()"));
                    int readGlobals = readGlobalCount(reader);
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        assertSame(moduleValue, execute(fixture, reader));
                    }
                    assertSame(moduleValue, run(fixture, "receiver.read()"),
                            "after warming, the module binding still takes precedence");
                    assertEquals(readGlobals, readGlobalCount(reader));
                });
    }

    @Test
    void absentCapturedModuleBindingWithoutFallbackSignalsSlotNotFound() throws Exception {
        withFixture(
                fixture -> {
                    ProtosSignalException failure =
                            assertThrows(
                                    ProtosSignalException.class,
                                    () -> run(fixture, "reader: (() => x)\nreader()\nx: {}"));
                    ProtosClosureValue reader =
                            assertInstanceOf(ProtosClosureValue.class, slot(fixture.module, "reader"));
                    List<String> names = operations(activationNode(reader));

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertSame(
                            ProtosCoreErrors.prototype(
                                    fixture.module, ProtosCoreErrors.StandardError.SLOT_NOT_FOUND),
                            failure.error().parent().orElseThrow());
                    int readGlobals = readGlobalCount(reader);
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        ProtosSignalException absent =
                                assertThrows(ProtosSignalException.class, () -> execute(fixture, reader));
                        assertSame(
                                ProtosCoreErrors.prototype(
                                        fixture.module, ProtosCoreErrors.StandardError.SLOT_NOT_FOUND),
                                absent.error().parent().orElseThrow(),
                                "an absent binding signals SlotNotFound");
                    }
                    fixture.module.context().createLocalSlot("x", 3L);
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        assertEquals(3L, execute(fixture, reader), "an established binding is observed");
                    }
                    fixture.module.context().removeLocalSlot("x");
                    ProtosSignalException warmed =
                            assertThrows(ProtosSignalException.class, () -> execute(fixture, reader));
                    assertSame(
                            ProtosCoreErrors.prototype(
                                    fixture.module, ProtosCoreErrors.StandardError.SLOT_NOT_FOUND),
                            warmed.error().parent().orElseThrow(),
                            "after warming, a removed binding still signals SlotNotFound");
                    fixture.module.context().createLocalSlot("x", 4L);
                    assertEquals(4L, execute(fixture, reader), "a recreated binding is observed");
                    assertEquals(readGlobals, readGlobalCount(reader));
                });
    }

    @Test
    void dynamicNameIsOneNameOperation() throws Exception {
        withFixture(
                fixture -> {
                    List<String> names =
                            operations(activationNode(closure(fixture, "(() => unknownName)")));

                    assertEquals(1, names.stream().filter("Lookup"::equals).count(), names::toString);
                    assertNoCellOperation(names);
                    assertNoRetiredSelection(names);
                });
    }

    @Test
    void explicitTargetCreationRemainsAMemberOperation() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure =
                            closure(fixture, "(() => { o: { y: 0 }\n o.x: 1\n o })");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.contains("CreateAttribute"), names::toString);
                    ProtosObjectValue object =
                            assertInstanceOf(ProtosObjectValue.class, execute(fixture, closure));
                    assertEquals(1L, object.readLocalSlot("x").orElseThrow());
                });
    }

    @Test
    void closureWithoutCapturesCreatesNoCellAndMaterializesNoContext() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure =
                            closure(fixture, "(() => { a: 1\n f: (() => 2)\n a })");
                    List<String> names = operations(activationNode(closure));

                    assertNoCellOperation(names);
                    assertFalse(names.contains("CurrentActivation"), names::toString);
                    assertEquals(0, closure.capturedCellsForRuntime().length);
                    assertEquals(1L, execute(fixture, closure));
                });
    }

    @Test
    void observedContextHoldsEstablishedLocalBindings() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue observed =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(fixture, closure(fixture, "(() => { x: 1\n context })")));

                    /*
                     * I115-S1c-L: the observed Context is the live frame-backed
                     * view of the Closure activation, so its established LOCAL
                     * binding is a binding of the Context (formerly recorded as
                     * a KNOWN I115 SEMANTIC DIVERGENCE).
                     */
                    assertTrue(observed.hasLocalSlot("x"));
                    assertEquals(1L, observed.readLocalSlot("x").orElseThrow());
                });
    }

    // ---- I115-S1c-L: live frame projection and physical access -------------

    @Test
    void observedContextSharesTheExactPhysicalValueOfALocal() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosClosureValue closure =
                            closure(fixture, "((v) => { x: v\n context })");
                    ProtosObjectValue observed =
                            assertInstanceOf(ProtosObjectValue.class, execute(fixture, closure, value));

                    assertSame(value, observed.readLocalSlot("x").orElseThrow());
                    List<String> names = operations(activationNode(closure));
                    assertTrue(names.contains("PublishCurrentClosureContext"), names::toString);
                    assertNoRetiredSelection(names);
                });
    }

    @Test
    void capturedCellKeepsOneIdentityAcrossSiblingsAndContextMutation() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue observed =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "(() => { a: 1\n"
                                                            + " first: (() => a)\n"
                                                            + " second: (() => a)\n"
                                                            + " context })")));
                    ProtosClosureValue first =
                            assertInstanceOf(ProtosClosureValue.class, observed.readLocalSlot("first").orElseThrow());
                    ProtosClosureValue second =
                            assertInstanceOf(ProtosClosureValue.class, observed.readLocalSlot("second").orElseThrow());
                    ProtosLexicalCell cell = first.capturedCellsForRuntime()[0];
                    assertSame(cell, second.capturedCellsForRuntime()[0]);

                    observed.assignLocalSlot("a", 9L);
                    assertEquals(9L, execute(fixture, first));
                    assertEquals(9L, execute(fixture, second));
                    assertSame(cell, first.capturedCellsForRuntime()[0]);
                });
    }

    @Test
    void removalAndRecreationChangeActualMembershipOfLocalAndCell() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue observed =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "(() => { local: 1\n captured: 2\n"
                                                            + " reader: (() => captured)\n"
                                                            + " context })")));
                    ProtosClosureValue reader =
                            assertInstanceOf(ProtosClosureValue.class, observed.readLocalSlot("reader").orElseThrow());
                    ProtosLexicalCell cell = reader.capturedCellsForRuntime()[0];

                    assertEquals(1L, observed.removeLocalSlot("local"));
                    assertEquals(2L, observed.removeLocalSlot("captured"));
                    assertFalse(observed.hasLocalSlot("local"));
                    assertFalse(observed.hasLocalSlot("captured"));
                    assertFalse(cell.isPresentForRuntime());

                    observed.createLocalSlot("local", 3L);
                    observed.createLocalSlot("captured", 4L);
                    assertEquals(3L, observed.readLocalSlot("local").orElseThrow());
                    assertSame(cell, reader.capturedCellsForRuntime()[0]);
                    assertEquals(4L, execute(fixture, reader));
                });
    }

    @Test
    void unobservedLocalReadStaysADirectLocalRead() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure = closure(fixture, "(() => { x: 1\n y: x\n y })");
                    List<String> names = operations(activationNode(closure));

                    assertTrue(names.stream().anyMatch(name -> name.startsWith("load.local")), names::toString);
                    assertFalse(names.contains("LoadLexicalLocal"), names::toString);
                    assertFalse(names.contains("Lookup"), names::toString);
                    assertTrue(names.stream().noneMatch(FRAME_PUBLICATION::contains), names::toString);
                    assertFalse(names.contains("CurrentActivation"), names::toString);
                    assertEquals(1L, execute(fixture, closure));
                });
    }

    @Test
    void admittedModuleReadKeepsReadGlobal() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue reader = closure(fixture, "x: 5\n(() => x)");
                    List<String> names = operations(activationNode(reader));

                    assertTrue(names.contains("ReadGlobal"), names::toString);
                    assertFalse(names.contains("Lookup"), names::toString);
                    assertTrue(names.stream().noneMatch(FRAME_PUBLICATION::contains), names::toString);
                    assertEquals(5L, execute(fixture, reader));
                    int readGlobals = readGlobalCount(reader);
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        assertEquals(5L, execute(fixture, reader));
                    }
                    fixture.module.context().assignLocalSlot("x", 6L);
                    assertEquals(6L, execute(fixture, reader), "the warmed read observes the new value");
                    assertEquals(readGlobals, readGlobalCount(reader));
                    assertFalse(operations(activationNode(reader)).contains("Lookup"));
                });
    }

    @Test
    void ordinaryLocalAndCellReadsAreNeverNamedLexicalAccesses() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue closure =
                            closure(
                                    fixture,
                                    "(() => { a: 1\n b: 2\n get: (() => b)\n a + get() })");
                    List<String> names = operations(activationNode(closure));
                    ProtosClosureValue reader =
                            assertInstanceOf(
                                    ProtosClosureValue.class,
                                    execute(fixture, closure(fixture, "(() => { b: 2\n (() => b) })")));
                    List<String> readerNames = operations(activationNode(reader));

                    assertFalse(names.contains("Lookup"), names::toString);
                    assertFalse(readerNames.contains("Lookup"), readerNames::toString);
                    assertTrue(readerNames.contains("LoadCell"), readerNames::toString);
                    assertNoRetiredSelection(names);
                    assertNoRetiredSelection(readerNames);
                    assertEquals(3L, execute(fixture, closure));
                });
    }

    @Test
    void objectMemberReadingAnEnclosingParameterKeepsTheFastPath() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosClosureValue make =
                            closure(fixture, "((name) => { d: { label: name }\n d.label })");
                    List<String> names = operations(activationNode(make));

                    assertSame(value, execute(fixture, make, value));
                    assertTrue(names.stream().noneMatch(FRAME_PUBLICATION::contains), names::toString);
                    assertNoRetiredSelection(names);
                });
    }

    @Test
    void sameNameMemberReadsTheEnclosingParameterBeforeItIsCreated() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosClosureValue make =
                            closure(fixture, "((name) => { d: { name: name }\n d.name })");
                    List<String> names = operations(activationNode(make));

                    assertSame(value, execute(fixture, make, value));
                    assertTrue(names.contains("EnsureCurrentClosureLexicalView"), names::toString);
                    assertNoRetiredSelection(names);
                });
    }

    @Test
    void readAfterMemberEstablishmentSelectsTheNewMember() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosObjectValue built =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "((name) => { d: { before: name\n"
                                                            + " name: 7\n"
                                                            + " after: name }\n d })"),
                                            value));

                    assertSame(value, built.readLocalSlot("before").orElseThrow());
                    assertEquals(7L, built.readLocalSlot("name").orElseThrow());
                    assertEquals(7L, built.readLocalSlot("after").orElseThrow());
                });
    }

    @Test
    void successiveInvocationsDoNotShareConstructionLexicalStorage() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue first = newObject();
                    ProtosObjectValue second = newObject();
                    ProtosClosureValue make =
                            closure(fixture, "((name) => { d: { name: name }\n d })");

                    ProtosObjectValue firstBuilt =
                            assertInstanceOf(ProtosObjectValue.class, execute(fixture, make, first));
                    ProtosObjectValue secondBuilt =
                            assertInstanceOf(ProtosObjectValue.class, execute(fixture, make, second));

                    assertNotSame(firstBuilt, secondBuilt);
                    assertSame(first, firstBuilt.readLocalSlot("name").orElseThrow());
                    assertSame(second, secondBuilt.readLocalSlot("name").orElseThrow());
                });
    }

    @Test
    void capturedCellIsReadBeforeTheSameNameMemberIsCreated() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosClosureValue make =
                            closure(
                                    fixture,
                                    "((name) => { reader: (() => name)\n"
                                            + " d: { name: name }\n"
                                            + " d.name })");
                    List<String> names = operations(activationNode(make));

                    assertSame(value, execute(fixture, make, value));
                    assertTrue(names.contains("CreateCell"), names::toString);
                    assertTrue(names.contains("EnsureCurrentClosureLexicalView"), names::toString);
                });
    }

    @Test
    void nestedConstructionKeepsTheGenuineEnclosingLexicalContext() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosObjectValue outer =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "((name) => { outer: { name: 1\n"
                                                            + " inner: { name: name } }\n outer })"),
                                            value));
                    ProtosObjectValue inner =
                            assertInstanceOf(ProtosObjectValue.class, outer.readLocalSlot("inner").orElseThrow());

                    // The enclosing object under construction is not a lexical scope.
                    assertSame(value, inner.readLocalSlot("name").orElseThrow());
                    assertEquals(1L, outer.readLocalSlot("name").orElseThrow());
                });
    }

    @Test
    void absentMemberWithoutEnclosingBindingSignalsTheLookupError() throws Exception {
        withFixture(
                fixture -> {
                    ProtosClosureValue make = closure(fixture, "(() => { d: { name: name }\n d })");

                    assertThrows(ProtosSignalException.class, () -> execute(fixture, make));
                });
    }

    @Test
    void closureCreatedInsideAnObjectDoesNotCaptureItsMembers() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue value = newObject();
                    ProtosObjectValue built =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            closure(
                                                    fixture,
                                                    "((name) => { d: { name: 7\n get: (() => name) }\n d })"),
                                            value));
                    ProtosClosureValue get =
                            assertInstanceOf(ProtosClosureValue.class, built.readLocalSlot("get").orElseThrow());

                    assertSame(value, execute(fixture, get));
                });
    }

    @Test
    void progressGroupDescriptorShapeResolvesEveryEnclosingParameter() throws Exception {
        withFixture(
                fixture -> {
                    ProtosObjectValue name = newObject();
                    ProtosObjectValue subtrees = newObject();
                    ProtosObjectValue directories = newObject();
                    ProtosObjectValue subdivided = newObject();
                    ProtosClosureValue progressGroupDescriptor =
                            closure(
                                    fixture,
                                    "((name, subtreeValues, directoryValues, subdivided) => {\n"
                                            + "    descriptor: {\n"
                                            + "        name: name\n"
                                            + "        subtrees: subtreeValues\n"
                                            + "        directories: directoryValues\n"
                                            + "        subdivided: subdivided\n"
                                            + "    }\n"
                                            + "    descriptor\n"
                                            + "})");
                    ProtosObjectValue descriptor =
                            assertInstanceOf(
                                    ProtosObjectValue.class,
                                    execute(
                                            fixture,
                                            progressGroupDescriptor,
                                            name,
                                            subtrees,
                                            directories,
                                            subdivided));

                    assertSame(name, descriptor.readLocalSlot("name").orElseThrow());
                    assertSame(subtrees, descriptor.readLocalSlot("subtrees").orElseThrow());
                    assertSame(directories, descriptor.readLocalSlot("directories").orElseThrow());
                    assertSame(subdivided, descriptor.readLocalSlot("subdivided").orElseThrow());
                });
    }

    private static void assertNoRetiredSelection(List<String> names) {
        assertTrue(
                names.stream().noneMatch(RETIRED_SELECTION::contains),
                () -> "retired storage selection emitted: " + names);
    }

    private static void assertNoCellOperation(List<String> names) {
        assertTrue(
                names.stream().noneMatch(CELL_OPERATIONS::contains),
                () -> "cell operation emitted without a captured binding: " + names);
    }

    /* Instruction names without the custom-operation prefix and quickening suffix. */
    private static List<String> operations(BytecodeNode node) {
        return node.getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of)
                .map(name -> name.startsWith("c.") ? name.substring(2) : name)
                .map(name -> name.indexOf('$') < 0 ? name : name.substring(0, name.indexOf('$')))
                .toList();
    }

    @Test
    void cachedMapBackedOwnerFollowsItsOneTimeFrameAuthorityHandoff() throws Exception {
        withFixture(f -> {
            ProtosClosureValue ownerClosure = closure(f,
                    "(() => { local: 1\n shared: 2\n getter: (() => shared)\n context })");
            ProtosActivation owner = ProtosActivation.forClosureInvocation(
                    ownerClosure, List.of(), f.module.prelude().orElseThrow(),
                    f.module.actorModuleState(), f.module.currentModuleKey().orElse(null),
                    f.module.executionDomain());
            ProtosExecutionContextValue context = assertInstanceOf(
                    ProtosExecutionContextValue.class, owner.context());
            Object before = newObject();
            Object after = newObject();
            context.createLocalSlot("liveName", before);
            ProtosObjectValue outer = newObject();
            Object fallback = newObject();
            outer.createLocalSlot("liveName", fallback);
            ProtosLexicalEnvironment environment = ProtosLexicalEnvironment.ofContexts(List.of(context, outer));
            var oldAuthority = context.lexicalBindingAuthorityForRuntime();
            var get = com.oracle.truffle.api.object.DynamicObject.GetNode.getUncached();
            assertNull(get.execute(context, "liveName", null));

            ProtosClosureValue template = closure(f, "(() => liveName)");
            ProtosClosureValue reader = new ProtosClosureValue(
                    template.definition(), environment, newObject(), null, null,
                    f.module.prelude().orElseThrow(), template.executionPlan().orElseThrow());
            ProtosActivation readerState = ProtosFrameArguments.activation(
                    ProtosFrameArguments.compactDirectClosureCall(reader, f.module, null, new Object[0]));
            ProtosLexicalSelectionNode reads = ProtosLexicalSelectionNodeGen.create();
            ProtosLexicalSelectionNode writes = ProtosLexicalSelectionNodeGen.create();
            ProtosLexicalEnvironment singleScope = ProtosLexicalEnvironment.ofContexts(List.of(context));
            assertNull(singleScope.outer());
            ProtosModuleBindingLocation oldLocation = assertInstanceOf(ProtosModuleBindingLocation.class,
                    ProtosModuleBindingLocation.ofOrNull(context, "liveName"));
            assertTrue(oldLocation.hasCurrentStorage());
            assertSame(before, oldLocation.readOrNull(get));
            assertInstanceOf(ProtosModuleBindingLocation.class,
                    ProtosLexicalSelectionNode.moduleLocationOrNull(singleScope, "liveName"));
            ProtosObjectValue singleReceiver = newObject();
            singleReceiver.createLocalSlot("liveName", fallback);
            ProtosClosureValue singleReader = new ProtosClosureValue(
                    template.definition(), singleScope, singleReceiver, null, null,
                    f.module.prelude().orElseThrow(), template.executionPlan().orElseThrow());
            ProtosActivation singleReaderState = ProtosFrameArguments.activation(
                    ProtosFrameArguments.compactDirectClosureCall(singleReader, f.module, null, new Object[0]));
            ProtosLexicalSelectionNode singleReads = ProtosLexicalSelectionNodeGen.create();
            for (int repeat = 0; repeat < WARM_ROUNDS; repeat++) {
                assertSame(before, reads.execute(readerState, "liveName", false));
                assertSame(before, singleReads.execute(singleReaderState, "liveName", false));
                assertSame(context, singleScope.materializedContextOrNullForRuntime());
            }
            var selectedBeforeHandoff = assertInstanceOf(
                    ProtosFrameLocalBindings.ResolvedLexicalWriteTarget.class,
                    writes.execute(readerState, "liveName", true));
            assertSame(context, ownerClosure.executionPlan().orElseThrow()
                    .executeBytecodeActivationForTesting(owner));
            assertSame(context, owner.context());
            assertSame(context, environment.context());
            assertSame(environment, reader.capturedLexicalEnvironmentForRuntime());
            assertSame(context, reader.capturedLexicalContexts().get(0));
            var authority = owner.publishedClosureLexicalAuthorityForRuntime();
            assertSame(authority, context.lexicalBindingAuthorityForRuntime());
            assertNotSame(oldAuthority, authority);
            assertFalse(oldLocation.hasCurrentStorage());
            assertFalse(oldLocation.storageInstallationAssumption().isValid(),
                    "A retired location cannot establish an installation proof");
            assertNull(ProtosModuleBindingLocation.ofOrNull(context, "liveName"));
            assertSame(before, reads.execute(readerState, "liveName", false));
            assertSame(before, singleReads.execute(singleReaderState, "liveName", false));
            ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                    readerState, selectedBeforeHandoff, "liveName", after);
            assertSame(after, reads.execute(readerState, "liveName", false));
            assertSame(after, singleReads.execute(singleReaderState, "liveName", false));
            assertSame(before, oldLocation.readOrNull(get));
            assertFalse(oldLocation.hasCurrentStorage());
            assertSame(after, authority.readBinding("liveName").orElseThrow());
            assertSame(after, context.readLocalSlot("liveName").orElseThrow());
            assertNull(get.execute(context, "liveName", null));

            ProtosClosureValue cellReader = assertInstanceOf(ProtosClosureValue.class,
                    context.readLocalSlot("getter").orElseThrow());
            ProtosLexicalCell cell = cellReader.capturedCellsForRuntime()[0];
            context.assignLocalSlot("local", before);
            context.assignLocalSlot("shared", after);
            assertSame(before, authority.readBinding("local").orElseThrow());
            assertSame(after, cell.valueOrNullForRuntime());
            assertSame(after, execute(f, cellReader));
            assertTrue(operations(activationNode(ownerClosure)).contains("CreateCell"));
            assertNull(get.execute(context, "local", null));
            assertNull(get.execute(context, "shared", null));
            assertSame(before, context.removeLocalSlot("local"));
            assertFalse(authority.containsBinding("local"));
            context.createLocalSlot("local", ProtosNullValue.INSTANCE);
            assertTrue(authority.containsBinding("local"));
            assertSame(ProtosNullValue.INSTANCE, authority.readBinding("local").orElseThrow());
            assertSame(after, context.removeLocalSlot("shared"));
            assertNull(cell.valueOrNullForRuntime());
            assertFalse(authority.containsBinding("shared"));
            context.createLocalSlot("shared", ProtosNullValue.INSTANCE);
            assertSame(cell, cellReader.capturedCellsForRuntime()[0]);
            assertSame(ProtosNullValue.INSTANCE, cell.valueOrNullForRuntime());
            assertSame(ProtosNullValue.INSTANCE, execute(f, cellReader));
            context.assignLocalSlot("shared", before);
            assertSame(before, execute(f, cellReader));

            for (int repeat = 0; repeat < 8; repeat++) {
                context.assignLocalSlot("liveName", ProtosNullValue.INSTANCE);
                assertTrue(authority.containsBinding("liveName"));
                assertSame(ProtosNullValue.INSTANCE, reads.execute(readerState, "liveName", false));
                assertSame(ProtosNullValue.INSTANCE, singleReads.execute(singleReaderState, "liveName", false));
                var selected = assertInstanceOf(ProtosFrameLocalBindings.ResolvedLexicalWriteTarget.class,
                        writes.execute(readerState, "liveName", true));
                context.removeLocalSlot("liveName");
                assertFalse(authority.containsBinding("liveName"));
                assertSame(fallback, reads.execute(readerState, "liveName", false));
                assertSame(fallback, singleReads.execute(singleReaderState, "liveName", false));
                assertTrue(singleScope.readLocalSlotForRuntime("liveName").isEmpty());
                assertThrows(ProtosSignalException.class,
                        () -> ProtosFrameLocalBindings.assignResolvedLexicalTarget(
                                readerState, selected, "liveName", after));
                assertFalse(context.hasLocalSlot("liveName"));
                assertSame(fallback, outer.readLocalSlot("liveName").orElseThrow());
                context.createLocalSlot("liveName", before);
                assertSame(before, reads.execute(readerState, "liveName", false));
                assertSame(before, singleReads.execute(singleReaderState, "liveName", false));
                var recreated = assertInstanceOf(ProtosFrameLocalBindings.ResolvedLexicalWriteTarget.class,
                        writes.execute(readerState, "liveName", true));
                ProtosFrameLocalBindings.assignResolvedLexicalTarget(readerState, recreated, "liveName", after);
                assertSame(after, reads.execute(readerState, "liveName", false));
                assertSame(after, singleReads.execute(singleReaderState, "liveName", false));
                assertSame(after, authority.readBinding("liveName").orElseThrow());
                assertSame(authority, context.lexicalBindingAuthorityForRuntime());
                assertNotSame(oldAuthority, context.lexicalBindingAuthorityForRuntime());
                assertFalse(oldLocation.hasCurrentStorage());
                assertSame(context, singleScope.context());
                assertSame(singleScope, singleReader.capturedLexicalEnvironmentForRuntime());
            }
            owner.installPublishedClosureLexicalAuthorityForRuntime(authority);
            assertSame(context, owner.context());
            assertSame(authority, context.lexicalBindingAuthorityForRuntime());
            assertSame(environment, reader.capturedLexicalEnvironmentForRuntime());
            assertNull(readerState.materializedContextOrNullForRuntime());
            assertNull(singleReaderState.materializedContextOrNullForRuntime());
        });
    }

    /* ReadGlobal operations, quickened or not, of the Closure's activation root. */
    private static int readGlobalCount(ProtosClosureValue closure) {
        return (int) operations(activationNode(closure)).stream()
                .filter("ReadGlobal"::equals)
                .count();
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

    /** Runs a module source whose final expression is the Closure under test. */
    private static ProtosClosureValue closure(Fixture fixture, String characters) {
        return assertInstanceOf(ProtosClosureValue.class, run(fixture, characters));
    }

    private static Object execute(Fixture fixture, ProtosClosureValue closure, Object... supplied) {
        ProtosActivation invocation =
                ProtosActivation.forClosureInvocation(
                        closure,
                        List.of(supplied),
                        fixture.module.prelude().orElseThrow(),
                        fixture.module.actorModuleState(),
                        fixture.module.currentModuleKey().orElse(null),
                        fixture.module.executionDomain());
        return closure.executionPlan().orElseThrow().executeBytecodeActivationForTesting(invocation);
    }

    private static Object run(Fixture fixture, String characters) {
        return lower(fixture.language, characters).getCallTarget().call(fixture.module);
    }

    private static ProtosBytecodeRootNode lower(ProtosLanguage language, String characters) {
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, "i115-storage.protos").build();
        return new CanonicalToBytecodeLowerer(language, source).lowerRoot(canonicalize(characters));
    }

    private static CanonicalSequence canonicalize(String characters) {
        return (CanonicalSequence)
                new Canonicalizer().canonicalize(new ProtosParser(characters).parseProgram());
    }

    private static Object slot(ProtosActivation module, String name) {
        return module.context().readLocalSlot(name).orElseThrow();
    }

    private static ProtosObjectValue newObject() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject());
    }

    // Production lexical storage transitions under cached and Tier 2 execution.

    private record TransitionPair(
            ProtosObjectValue holder,
            ProtosClosureValue writer,
            ProtosClosureValue reader,
            ProtosLexicalCell cell) {}

    private static void transitionCheckpoint(
            String scenario, String stage) {

        System.out.println(
                "BATCH9F_CHECKPOINT=" + scenario + ":" + stage);
    }

    private static com.oracle.truffle.api.RootCallTarget transitionTarget(
            ProtosClosureValue closure) {

        return closure.executionPlan()
                .orElseThrow()
                .bytecodeActivationRootForTesting()
                .getCallTarget();
    }

    private static Object transitionCompilerMethod(
            Object target, String name, Object... arguments) {

        try {

            for (Class<?> type = target.getClass();
                    type != null;
                    type = type.getSuperclass()) {

                for (var method : type.getDeclaredMethods()) {

                    if (method.getName().equals(name)
                            && method.getParameterCount()
                                    == arguments.length) {

                        method.setAccessible(true);

                        return method.invoke(target, arguments);
                    }
                }
            }

        } catch (ReflectiveOperationException error) {

            throw new AssertionError(
                    "Cannot invoke compiler method " + name,
                    error);
        }

        throw new AssertionError(
                "Missing compiler method " + name);
    }

    private static boolean transitionValid(
            ProtosClosureValue closure) {

        return (Boolean) transitionCompilerMethod(
                transitionTarget(closure), "isValid");
    }

    private static void transitionState(
            String scenario,
            String stage,
            String role,
            ProtosClosureValue closure) {

        var target = transitionTarget(closure);

        System.out.println(
                "BATCH9F_TARGET_STATE="
                        + scenario + ":" + stage + ":" + role
                        + ":valid=" + transitionValid(closure)
                        + ":tier=" + transitionCompilerMethod(
                                target, "highestCompiledTier")
                        + ":bytecode=" + activationNode(closure).getTier());
    }

    private static void requireTransitionTier(
            String scenario,
            String stage,
            String role,
            ProtosClosureValue closure,
            boolean jit) {

        assertEquals(
                "CACHED",
                activationNode(closure).getTier().name());

        var target = transitionTarget(closure);

        if (jit) {

            if (!transitionValid(closure)
                    || !Integer.valueOf(2).equals(
                            transitionCompilerMethod(
                                    target, "highestCompiledTier"))) {

                assertEquals(
                        Boolean.TRUE,
                        transitionCompilerMethod(
                                target, "compile", true));
            }

            assertEquals(
                    2,
                    transitionCompilerMethod(
                            target, "highestCompiledTier"));

            assertTrue(
                    transitionValid(closure),
                    role + " is not compiled");

        } else {

            assertFalse(transitionValid(closure));
        }

        transitionState(
                scenario, stage, role, closure);
    }

    private static void assertTransitionValue(
            Object expected, Object actual) {

        assertTrue(actual != null);

        if (expected instanceof ProtosObjectValue
                || expected == ProtosNullValue.INSTANCE) {

            assertSame(expected, actual);

        } else {

            assertEquals(expected.getClass(), actual.getClass());
            assertEquals(expected, actual);
        }
    }

    private static TransitionPair transitionPair(
            Fixture fixture,
            ProtosClosureValue factory,
            long initial,
            boolean observed) {

        var holder = assertInstanceOf(
                ProtosObjectValue.class,
                execute(fixture, factory, initial));

        var writer = assertInstanceOf(
                ProtosClosureValue.class,
                holder.readLocalSlot("writer").orElseThrow());

        var reader = assertInstanceOf(
                ProtosClosureValue.class,
                holder.readLocalSlot("reader").orElseThrow());

        assertEquals(1, writer.capturedCellsForRuntime().length);
        assertEquals(1, reader.capturedCellsForRuntime().length);

        var cell = reader.capturedCellsForRuntime()[0];

        assertSame(cell, writer.capturedCellsForRuntime()[0]);

        assertTransitionValue(initial, cell.valueOrNullForRuntime());

        if (observed) {

            assertTransitionValue(
                    initial,
                    holder.readLocalSlot("x").orElseThrow());
        }

        return new TransitionPair(holder, writer, reader, cell);
    }

    private static void verifyTransitionPair(
            Fixture fixture,
            TransitionPair pair,
            Object expected,
            boolean observed) {

        assertSame(
                pair.cell(),
                pair.reader().capturedCellsForRuntime()[0]);

        assertSame(
                pair.cell(),
                pair.writer().capturedCellsForRuntime()[0]);

        assertTrue(pair.cell().isPresentForRuntime());

        assertTransitionValue(
                expected,
                pair.cell().valueOrNullForRuntime());

        assertTransitionValue(
                expected,
                execute(fixture, pair.reader()));

        if (observed) {

            assertTransitionValue(
                    expected,
                    pair.holder().readLocalSlot("x").orElseThrow());
        }
    }

    private static Object[] transitionValues() {

        return new Object[] {
            31L,
            2.5d,
            Boolean.TRUE,
            newObject(),
            ProtosNullValue.INSTANCE,
            47L
        };
    }

    private static final String[] TRANSITION_STAGES = {
        "long",
        "double",
        "boolean",
        "object",
        "null",
        "long-again"
    };

    private static void productionCellTransitions(
            Fixture fixture,
            boolean jit,
            boolean observed)
            throws Exception {

        String scenario =
                (observed ? "observed-cell" : "direct-cell")
                + (jit ? "-jit" : "-cached");

        String characters = observed
                ? "(start) => {\n"
                        + "x: start\n"
                        + "writer: (v) => { x = v\n x }\n"
                        + "reader: () => x\n"
                        + "context\n"
                        + "}"
                : "(start) => {\n"
                        + "x: start\n"
                        + "{ writer: (v) => { x = v\n x }\n"
                        + "reader: () => x }\n"
                        + "}";

        var factory = closure(fixture, characters);

        var first = transitionPair(
                fixture, factory, 11L, observed);

        var second = transitionPair(
                fixture, factory, 100L, observed);

        assertNotSame(first.holder(), second.holder());

        assertNotSame(first.cell(), second.cell());

        assertSame(
                transitionTarget(first.writer()),
                transitionTarget(second.writer()));

        assertSame(
                transitionTarget(first.reader()),
                transitionTarget(second.reader()));

        activationNode(first.writer()).setUncachedThreshold(0);
        activationNode(first.reader()).setUncachedThreshold(0);

        transitionCheckpoint(scenario, "setup");

        for (long round = 0; round < 64L; round++) {

            assertTransitionValue(
                    11L, execute(fixture, first.writer(), 11L));

            assertTransitionValue(
                    100L, execute(fixture, second.writer(), 100L));

            verifyTransitionPair(
                    fixture, first, 11L, observed);

            verifyTransitionPair(
                    fixture, second, 100L, observed);
        }

        transitionCheckpoint(scenario, "warm");

        requireTransitionTier(
                scenario, "initial", "writer",
                first.writer(), jit);

        requireTransitionTier(
                scenario, "initial", "reader",
                first.reader(), jit);

        transitionCheckpoint(scenario, "tier");

        Object[] values = transitionValues();

        for (int index = 0; index < values.length; index++) {

            String stage = TRANSITION_STAGES[index];

            Object value = values[index];

            transitionState(
                    scenario, stage + "-before", "writer",
                    first.writer());

            transitionState(
                    scenario, stage + "-before", "reader",
                    first.reader());

            // Execute the real production writer.
            assertTransitionValue(
                    value,
                    execute(fixture, first.writer(), value));

            transitionState(
                    scenario, stage + "-after-write", "writer",
                    first.writer());

            transitionState(
                    scenario, stage + "-after-write", "reader",
                    first.reader());

            verifyTransitionPair(
                    fixture, first, value, observed);

            verifyTransitionPair(
                    fixture, second, 100L, observed);

            transitionState(
                    scenario, stage + "-after-read", "reader",
                    first.reader());

            if (observed) {

                // Mutate the independent owner's cell via its genuine Context.
                // Neither the first binding nor cell identity may change.

                second.holder().assignLocalSlot("x", value);

                verifyTransitionPair(
                        fixture, second, value, true);

                verifyTransitionPair(
                        fixture, first, value, true);

                second.holder().assignLocalSlot("x", 100L);

                verifyTransitionPair(
                        fixture, second, 100L, true);

                transitionState(
                        scenario, stage + "-after-context-write",
                        "writer", first.writer());

                transitionState(
                        scenario, stage + "-after-context-write",
                        "reader", first.reader());
            }

            // Recover only when compilation is absent or invalid.
            // No artificial invalidation is injected.

            for (long round = 0; round < 16L; round++) {

                assertTransitionValue(
                        value,
                        execute(fixture, first.writer(), value));

                verifyTransitionPair(
                        fixture, first, value, observed);
            }

            requireTransitionTier(
                    scenario, stage + "-recovered",
                    "writer", first.writer(), jit);

            requireTransitionTier(
                    scenario, stage + "-recovered",
                    "reader", first.reader(), jit);

            transitionCheckpoint(scenario, stage);
        }

        verifyTransitionPair(
                fixture, first, 47L, observed);

        verifyTransitionPair(
                fixture, second, 100L, observed);

        transitionCheckpoint(scenario, "complete");

        System.out.println(
                "BATCH9F_SCENARIO_COMPLETED=" + scenario);
    }

    private static void productionLocalTransitions(
            Fixture fixture, boolean jit)
            throws Exception {

        String scenario =
                "observed-local" + (jit ? "-jit" : "-cached");

        var factory = closure(
                fixture,
                "(v) => { x: v\n context }");

        assertNoCellOperation(
                operations(activationNode(factory)));

        activationNode(factory).setUncachedThreshold(0);

        var first = assertInstanceOf(
                ProtosExecutionContextValue.class,
                execute(fixture, factory, 11L));

        var second = assertInstanceOf(
                ProtosExecutionContextValue.class,
                execute(fixture, factory, 100L));

        assertNotSame(first, second);

        assertTrue(first.lexicalBindingAuthorityForRuntime() != null);

        assertTrue(second.lexicalBindingAuthorityForRuntime() != null);

        assertNotSame(
                first.lexicalBindingAuthorityForRuntime(),
                second.lexicalBindingAuthorityForRuntime());

        transitionCheckpoint(scenario, "setup");

        for (long round = 0; round < 64L; round++) {

            var fresh = assertInstanceOf(
                    ProtosObjectValue.class,
                    execute(fixture, factory, round));

            assertTransitionValue(
                    round,
                    fresh.readLocalSlot("x").orElseThrow());
        }

        transitionCheckpoint(scenario, "warm");

        requireTransitionTier(
                scenario, "initial", "owner",
                factory, jit);

        transitionCheckpoint(scenario, "tier");

        Object[] values = transitionValues();

        for (int index = 0; index < values.length; index++) {

            String stage = TRANSITION_STAGES[index];
            Object value = values[index];

            transitionState(
                    scenario, stage + "-before",
                    "owner", factory);

            // The real frame-backed Context writes a materialized
            // activation whose owning executable is retained.

            first.assignLocalSlot("x", value);

            transitionState(
                    scenario, stage + "-after-context-write",
                    "owner", factory);

            assertTransitionValue(
                    value,
                    first.readLocalSlot("x").orElseThrow());

            assertTransitionValue(
                    100L,
                    second.readLocalSlot("x").orElseThrow());

            var fresh = assertInstanceOf(
                    ProtosObjectValue.class,
                    execute(fixture, factory, 71L));

            assertTransitionValue(
                    71L,
                    fresh.readLocalSlot("x").orElseThrow());

            assertTransitionValue(
                    value,
                    first.readLocalSlot("x").orElseThrow());

            transitionState(
                    scenario, stage + "-after-fresh-owner",
                    "owner", factory);

            for (long round = 0; round < 16L; round++) {

                var warm = assertInstanceOf(
                        ProtosObjectValue.class,
                        execute(fixture, factory, 71L));

                assertTransitionValue(
                        71L,
                        warm.readLocalSlot("x").orElseThrow());
            }

            requireTransitionTier(
                    scenario, stage + "-recovered",
                    "owner", factory, jit);

            transitionCheckpoint(scenario, stage);
        }

        assertTransitionValue(
                47L,
                first.readLocalSlot("x").orElseThrow());

        assertTransitionValue(
                100L,
                second.readLocalSlot("x").orElseThrow());

        transitionCheckpoint(scenario, "complete");

        System.out.println(
                "BATCH9F_SCENARIO_COMPLETED=" + scenario);
    }

    private static void withTransitionFixture(
            boolean jit, FixtureTest test)
            throws Exception {

        try (var engine =
                    org.graalvm.polyglot.Engine
                            .newBuilder(ProtosLanguage.ID)
                            .allowExperimentalOptions(true)
                            .option(
                                    "engine.Compilation",
                                    Boolean.toString(jit))
                            .option(
                                    "engine.BackgroundCompilation",
                                    "false")
                            .option("engine.MultiTier", "true")
                            .option(
                                    "engine.CompilationFailureAction",
                                    "Throw")
                            .option(
                                    "engine.TraceCompilation",
                                    Boolean.toString(jit))
                            .build();

                Context context =
                        Context.newBuilder(ProtosLanguage.ID)
                                .engine(engine)
                                .build()) {

            context.initialize(ProtosLanguage.ID);
            context.enter();

            try {

                ProtosPrelude prelude =
                        new ProtosCoreBootstrap().bootstrap(
                                java.nio.file.Path.of(
                                        "protos", "lib", "core"));

                test.run(new Fixture(
                        LANGUAGE_REF.get(null),
                        prelude.newModuleActivation()));

            } finally {

                context.leave();
            }
        }
    }

    private static void transitionMatrix(boolean jit)
            throws Exception {

        withTransitionFixture(
                jit,
                fixture -> productionCellTransitions(
                        fixture, jit, false));

        withTransitionFixture(
                jit,
                fixture -> productionCellTransitions(
                        fixture, jit, true));

        withTransitionFixture(
                jit,
                fixture -> productionLocalTransitions(
                        fixture, jit));
    }

    @Test
    void productionCachedStorageTransitions()
            throws Exception {

        transitionMatrix(false);
    }

    @Test
    void productionCompiledStorageTransitions()
            throws Exception {

        transitionMatrix(true);
    }

}
