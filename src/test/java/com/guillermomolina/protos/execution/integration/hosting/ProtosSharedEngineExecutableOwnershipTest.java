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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActorExecutionDomain;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.ProtosValueLookup;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.Source;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * PLAT084-C executable ownership: executable code is owned by the language instance and shared
 * by compatible Contexts of one explicit Engine, while module state, Core state and every
 * invocation-owned carrier stay Context-local. Retention checks are structural assertions about
 * cache keys and root fields; no forced garbage collection is involved.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
final class ProtosSharedEngineExecutableOwnershipTest {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();

    private static final List<String> PUBLISHED_SOURCE_SELECTORS =
            List.of("init", "==", "match", "ifNull", "ifNotNull", "createSlot", "updateSlot");

    /** Module globals read and written by a shared Closure root, plus primitive control. */
    private static final String PROGRAM =
            """
            total: 0
            bump: (n) => {
                total = total + n
                total
            }
            firstTwo: (xs) => {
                xs.each((x) => { (x == 2).ifTrue(() => { ^x }) })
                0
            }
            values: [1, 2, 3, 4]
            values.each((v) => { bump(v) })
            subject: 3
            word: "a" + "b"
            checks: (word == "ab") && subject.match(3) && (firstTwo(values) == 2)
            0
            """;

    private static Context.Builder builder(Engine engine) {
        Context.Builder builder =
                Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).option("protos.CoreRoot", CORE);
        return engine == null ? builder : builder.engine(engine);
    }

    private static ProtosLanguageContext languageContext(Context context) {
        // Creates the language Context only (never the Process), so it can be inspected.
        context.initialize(ProtosLanguage.ID);
        context.enter();
        try {
            return ProtosLanguageContext.current();
        } finally {
            context.leave();
        }
    }

    private static ProtosLanguage language(Context context) {
        return languageContext(context).languageForTesting();
    }

    private static long bump(Context context, long amount) {
        return context.getBindings(ProtosLanguage.ID).getMember("bump").execute(amount).asLong();
    }

    @Test
    void compatibleContextsOfOneEngineShareTheLanguageButNotModuleState() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            assertSame(language(first), language(second));
            assertNotSame(languageContext(first), languageContext(second));

            first.eval(ProtosLanguage.ID, PROGRAM);
            second.eval(ProtosLanguage.ID, PROGRAM);
            for (int round = 1; round <= 20; round++) {
                assertEquals(10 + round, bump(first, 1));
                assertEquals(10 + 2L * round, bump(second, 2));
            }
            assertTrue(first.getBindings(ProtosLanguage.ID).getMember("checks").asBoolean());
            assertTrue(second.getBindings(ProtosLanguage.ID).getMember("checks").asBoolean());
        }
    }

    @Test
    void sequentialContextsOfARetainedEngineReuseTheLanguage() {
        try (Engine engine = Engine.create()) {
            ProtosLanguage firstLanguage;
            try (Context first = builder(engine).build()) {
                firstLanguage = language(first);
                first.eval(ProtosLanguage.ID, PROGRAM);
                assertEquals(11, bump(first, 1));
            }
            try (Context reopened = builder(engine).build()) {
                assertSame(firstLanguage, language(reopened));
                reopened.eval(ProtosLanguage.ID, PROGRAM);
                assertEquals(11, bump(reopened, 1), "module state never crosses Contexts");
            }
        }
    }

    @Test
    void distinctEnginesOwnDistinctLanguagesAndTargets() {
        try (Context first = builder(null).build();
                Context second = builder(null).build()) {
            ProtosLanguage firstLanguage = language(first);
            ProtosLanguage secondLanguage = language(second);
            assertNotSame(firstLanguage, secondLanguage);
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            // Same implementation declaration, different Engines: independent executables.
            assertNotSame(
                    builtinTarget(first, integerOperation(first, "+")),
                    builtinTarget(second, integerOperation(second, "+")));
        }
    }

    @Test
    void incompatibleLanguageOptionsDoNotShareTheLanguage() {
        try (Engine engine = Engine.create();
                Context plain = builder(engine).build();
                Context inspecting = builder(engine).option("protos.Inspect", "true").build();
                Context alsoPlain = builder(engine).option("protos.Inspect", "false").build()) {
            assertNotSame(language(plain), language(inspecting));
            // The effective value decides, not whether the option was supplied explicitly.
            assertSame(language(plain), language(alsoPlain));
            plain.eval(ProtosLanguage.ID, "0");
            inspecting.eval(ProtosLanguage.ID, "0");
            alsoPlain.eval(ProtosLanguage.ID, "0");
            // Incompatible Contexts own independent builtin executables.
            assertNotSame(
                    builtinTarget(plain, integerOperation(plain, "+")),
                    builtinTarget(inspecting, integerOperation(inspecting, "+")));
            assertSame(
                    builtinTarget(plain, integerOperation(plain, "+")),
                    builtinTarget(alsoPlain, integerOperation(alsoPlain, "+")));
        }
    }

    @Test
    void importedModuleTargetsAreSharedWhileModuleInstancesStayLocal() {
        Map<String, String> catalog =
                Map.of(
                        "app:state", "loads: 0\n",
                        "app:once",
                        "state: import(\"app:state\")\nstate.loads = state.loads + 1\n");
        String program = "x: import(\"app:once\")\nimport(\"app:state\").loads";
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosEmbeddedModules.install(first, catalog);
            ProtosEmbeddedModules.install(second, catalog);
            ProtosLanguage language = language(first);

            assertEquals(1, first.eval(ProtosLanguage.ID, program).asInt());
            int compiled = language.importSourceTargetCountForTesting();
            assertTrue(compiled > 0, "Core and module sources use the language import cache");

            assertEquals(1, second.eval(ProtosLanguage.ID, program).asInt(),
                    "each Context initializes its own module instance");
            assertEquals(compiled, language.importSourceTargetCountForTesting(),
                    "Core and module targets of the second Context are cache hits");
        }
    }

    @Test
    void importCacheComparesExactCharactersAndKeepsDistinctIdentities() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosLanguageContext languageContext = languageContext(first);
            languageContext(second);
            ProtosLanguage language = languageContext.languageForTesting();
            AtomicInteger compilations = new AtomicInteger();
            first.enter();
            try {
                // Explicit URIs: a synthesized literal URI would encode the content digest.
                Source original = source("1\n", "identity.protos", "protos-test:/identity");
                Source changed = source("2\n", "identity.protos", "protos-test:/identity");
                Source renamed = source("1\n", "other-identity.protos", "protos-test:/other");
                CallTarget target = cached(language, languageContext, original, compilations);
                assertSame(target, cached(language, languageContext, original, compilations));
                assertEquals(1, compilations.get());

                CallTarget changedTarget = cached(language, languageContext, changed, compilations);
                assertNotSame(target, changedTarget, "changed content replaces the entry");
                assertEquals(2, compilations.get());
                assertSame(changedTarget, cached(language, languageContext, changed, compilations));

                CallTarget renamedTarget = cached(language, languageContext, renamed, compilations);
                assertNotSame(changedTarget, renamedTarget);
                assertEquals(3, compilations.get(), "equal content never merges identities");

                assertNotSame(target, cached(language, languageContext, original, compilations));
                assertEquals(4, compilations.get());
            } finally {
                first.leave();
            }
        }
    }

    private static Source source(String characters, String name, String uri) {
        return Source.newBuilder(ProtosLanguage.ID, characters, name)
                .uri(java.net.URI.create(uri))
                .mimeType(ProtosLanguage.MIME_TYPE)
                .build();
    }

    @Test
    void concurrentEqualImportRequestsCompileOnceAndShareOneTarget() throws Exception {
        ExecutorService carriers = Executors.newFixedThreadPool(2);
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosLanguageContext firstContext = languageContext(first);
            ProtosLanguageContext secondContext = languageContext(second);
            ProtosLanguage language = firstContext.languageForTesting();
            AtomicInteger compilations = new AtomicInteger();
            java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(2);
            Source admitted = source("1\n", "concurrent.protos", "protos-test:/concurrent");
            Future<CallTarget> a = carriers.submit(() -> acquire(first, start, language,
                    firstContext, admitted, compilations));
            Future<CallTarget> b = carriers.submit(() -> acquire(second, start, language,
                    secondContext, admitted, compilations));
            assertSame(a.get(8, TimeUnit.SECONDS), b.get(8, TimeUnit.SECONDS));
            assertEquals(1, compilations.get());
        } finally {
            carriers.shutdownNow();
        }
    }

    private static CallTarget acquire(
            Context context,
            java.util.concurrent.CyclicBarrier start,
            ProtosLanguage language,
            ProtosLanguageContext languageContext,
            Source source,
            AtomicInteger compilations) throws Exception {
        context.enter();
        try {
            start.await(5, TimeUnit.SECONDS);
            return cached(language, languageContext, source, compilations);
        } finally {
            context.leave();
        }
    }

    @Test
    void failedReplacementKeepsThePreviousSuccessfulTarget() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosLanguageContext languageContext = languageContext(first);
            languageContext(second);
            ProtosLanguage language = languageContext.languageForTesting();
            AtomicInteger compilations = new AtomicInteger();
            first.enter();
            try {
                Source good = source("1\n", "replace.protos", "protos-test:/replace");
                Source broken = source("f(\n", "replace.protos", "protos-test:/replace");
                CallTarget target = cached(language, languageContext, good, compilations);
                assertThrows(RuntimeException.class,
                        () -> cached(language, languageContext, broken, compilations));
                assertSame(target, cached(language, languageContext, good, compilations));
                assertEquals(2, compilations.get(), "the good entry was never replaced");
            } finally {
                first.leave();
            }
        }
    }

    private static CallTarget cached(
            ProtosLanguage language,
            ProtosLanguageContext context,
            Source source,
            AtomicInteger compilations) {
        return language.cachedImportSourceTarget(
                source,
                admitted -> {
                    compilations.incrementAndGet();
                    return context.parsePublic(Source.newBuilder(admitted).cached(false).build());
                });
    }

    @Test
    void publishedObjectMethodsRetainOnlyInertTemplates() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            String program = "o: { a: 1 }\no.match(o) && (o == o)";
            assertTrue(first.eval(ProtosLanguage.ID, program).asBoolean());
            assertTrue(second.eval(ProtosLanguage.ID, program).asBoolean());
            for (String selector : PUBLISHED_SOURCE_SELECTORS) {
                ProtosClosureValue method =
                        (ProtosClosureValue)
                                ProtosObjectValue.rootObject().readLocalSlot(selector).orElseThrow();
                assertTrue(method.isPublishedWithoutPhysicalPlanForRuntime(), selector);
                assertNull(method.preparedExecutionPlanOrNullForRuntime(), selector);
                assertNotNull(method.executionTemplateOrNullForRuntime(), selector);
            }
            assertNoFieldOfType(
                    ProtosClosureExecutionPlan.Template.class,
                    TruffleLanguage.class,
                    Node.class,
                    CallTarget.class,
                    ProtosLanguageContext.class,
                    ProtosObjectValue.class);
        }
    }

    @Test
    void oneImplementationDeclarationSharesOneTargetAcrossCompatibleContexts() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            ProtosClosureValue firstAdd = integerOperation(first, "+");
            ProtosClosureValue secondAdd = integerOperation(second, "+");
            assertSame(firstAdd.builtinDeclarationOrNullForRuntime(), secondAdd.builtinDeclarationOrNullForRuntime());
            assertSame(builtinTarget(first, firstAdd), builtinTarget(second, secondAdd));
            // The shared executable runs each invocation's own body in its own Context.
            assertEquals(5L, first.eval(ProtosLanguage.ID, "2 + 3").asLong());
            assertEquals(9L, second.eval(ProtosLanguage.ID, "4 + 5").asLong());
        }
    }

    @Test
    void differentImplementationsNeverShareATarget() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            // Implementations of the former general category.
            ProtosClosureValue freeze = rootOperation("freeze");
            ProtosClosureValue parent = rootOperation("parent");
            assertNotSame(builtinTarget(context, freeze), builtinTarget(context, parent));
            ProtosClosureValue mapSize = preludeOperation(context, ProtosPrelude::mapPrototype, "size");
            ProtosClosureValue mapAt = preludeOperation(context, ProtosPrelude::mapPrototype, "at");
            assertNotSame(builtinTarget(context, mapSize), builtinTarget(context, mapAt));
            assertNotSame(builtinTarget(context, freeze), builtinTarget(context, mapSize));
        }
    }

    @Test
    void operationsSharingOneBodyClassOwnDistinctTargets() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            List<String> selectors = List.of(
                    "+", "-", "*", "/", "div", "mod", "bitAnd", "bitOr", "bitXor", "shiftLeft",
                    "shiftRight");
            Class<?> bodyClass = integerOperation(context, "+").nativeBodyOrNullForRuntime().getClass();
            java.util.Set<Object> targets = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<>());
            java.util.Set<String> names = new java.util.HashSet<>();
            for (String selector : selectors) {
                ProtosClosureValue operation = integerOperation(context, selector);
                // One Java class implements every canonical Integer operation.
                assertSame(bodyClass, operation.nativeBodyOrNullForRuntime().getClass(), selector);
                com.oracle.truffle.api.RootCallTarget target = builtinTarget(context, operation);
                assertTrue(targets.add(target), selector + " must own its own target");
                String name = target.getRootNode().getName();
                assertTrue(names.add(name), selector + " root name must name its operation");
                assertEquals(operation.builtinDeclarationOrNullForRuntime().diagnosticName(), name);
            }
            // The arithmetic of each operation still executes through its own executable.
            assertEquals(5L, context.eval(ProtosLanguage.ID, "2 + 3").asLong());
            assertEquals(-1L, context.eval(ProtosLanguage.ID, "2 - 3").asLong());
            assertEquals(6L, context.eval(ProtosLanguage.ID, "2 * 3").asLong());
        }
    }

    /*
     * Two external suspension-capable callbacks, each with its own ordinary and
     * continuation bodies; both are carried by the wrapper class that
     * suspensionCapableExternalClosure creates. The measure scale is installation state.
     */
    private static ProtosClosureValue measureOperation(long scale) {
        return ProtosClosureValue.suspensionCapableExternalClosure(
                (activation, supplied) -> Long.valueOf(scale),
                (activation, supplied) -> Long.valueOf(scale + 1));
    }

    private static ProtosClosureValue labelOperation() {
        return ProtosClosureValue.suspensionCapableExternalClosure(
                (activation, supplied) -> "label",
                (activation, supplied) -> "label-continued");
    }

    private static Object invokeIn(Context context, ProtosClosureValue closure) {
        ProtosLanguageContext languageContext = languageContext(context);
        context.enter();
        try {
            return ProtosClosureInvoker.invoke(
                    closure, List.of(),
                    languageContext.numericFactoryPreludeForRuntime().newModuleActivation());
        } finally {
            context.leave();
        }
    }

    @Test
    void externalContinuationCallbacksShareWrapperCodeAndKeepTheirOwnBodies() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            ProtosClosureValue measureInFirst = measureOperation(10);
            ProtosClosureValue measureInSecond = measureOperation(20);
            ProtosClosureValue label = labelOperation();
            assertSame(
                    measureInFirst.nativeBodyOrNullForRuntime().getClass(),
                    label.nativeBodyOrNullForRuntime().getClass(),
                    "both operations use the shared wrapper class");
            assertSame(builtinTarget(first, measureInFirst), builtinTarget(first, label));
            assertEquals(10L, invokeIn(first, measureInFirst));
            assertEquals("label", invokeIn(first, label));
            // The same declaration in compatible Contexts shares its target; each installation
            // executes its own body.
            assertSame(builtinTarget(first, measureInFirst), builtinTarget(second, measureInSecond));
            assertEquals(20L, invokeIn(second, measureInSecond));
            assertEquals(10L, invokeIn(first, measureInFirst));
        }
        try (Context first = builder(null).build();
                Context second = builder(null).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            ProtosClosureValue measure = measureOperation(3);
            assertNotSame(builtinTarget(first, measure), builtinTarget(second, measure),
                    "different Engines own different targets");
            assertEquals(3L, invokeIn(first, measure));
            assertEquals(3L, invokeIn(second, measure));
        }
    }

    @Test
    void concurrentAcquisitionOfOneImplementationPublishesOneTarget() throws Exception {
        ExecutorService carriers = Executors.newFixedThreadPool(2);
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            List<Future<List<Object>>> runs = new java.util.ArrayList<>();
            long[] scales = {100, 200};
            Context[] contexts = {first, second};
            for (int carrier = 0; carrier < 2; carrier++) {
                Context context = contexts[carrier];
                long scale = scales[carrier];
                runs.add(carriers.submit(() -> {
                    start.await();
                    List<Object> observed = new java.util.ArrayList<>();
                    for (int round = 0; round < 25; round++) {
                        ProtosClosureValue measure = measureOperation(scale + round);
                        observed.add(builtinTarget(context, measure));
                        assertEquals(scale + round, invokeIn(context, measure));
                    }
                    return observed;
                }));
            }
            start.countDown();
            List<Object> targets = new java.util.ArrayList<>();
            for (Future<List<Object>> run : runs) {
                targets.addAll(run.get(8, TimeUnit.SECONDS));
            }
            Object published = targets.get(0);
            assertTrue(targets.stream().allMatch(target -> target == published),
                    "every concurrent acquisition observes the one published target");
            assertSame(published, builtinTarget(first, measureOperation(1)));
        } finally {
            carriers.shutdownNow();
        }
    }

    @Test
    void concurrentContextInitializationPublishesOneCompleteRootSet() throws Exception {
        ExecutorService carriers = Executors.newFixedThreadPool(2);
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            List<Future<ProtosLanguage>> initialized = new java.util.ArrayList<>();
            for (Context context : List.of(first, second)) {
                initialized.add(carriers.submit(() -> {
                    start.await();
                    ProtosLanguage owner = language(context);
                    for (ProtosBuiltinDeclaration declaration : ProtosBuiltinDeclaration.values()) {
                        assertNotNull(owner.builtinRoot(declaration), declaration.name());
                    }
                    return owner;
                }));
            }
            start.countDown();
            ProtosLanguage owner = initialized.get(0).get(8, TimeUnit.SECONDS);
            assertSame(owner, initialized.get(1).get(8, TimeUnit.SECONDS));
            for (ProtosBuiltinDeclaration declaration : ProtosBuiltinDeclaration.values()) {
                assertSame(owner.builtinRoot(declaration), language(second).builtinRoot(declaration));
            }
        } finally {
            carriers.shutdownNow();
        }
    }

    @Test
    void concreteFactoriesCreateIndependentKernelsWithoutGuestState() {
        int kernels = 0;
        for (ProtosBuiltinDeclaration declaration : ProtosBuiltinDeclaration.values()) {
            var factory = declaration.kernelFactoryOrNull();
            if (factory == null) {
                continue;
            }
            kernels++;
            ProtosBuiltinKernelNode first = factory.createNode();
            ProtosBuiltinKernelNode second = factory.createNode();
            assertNotSame(first, second, declaration.name());
            assertNull(first.getParent());
            assertNull(second.getParent());
            assertNoFieldOfType(
                    first.getClass(),
                    ProtosNativeClosureBody.class,
                    ProtosClosureValue.class,
                    ProtosObjectValue.class,
                    ProtosPrelude.class,
                    ProtosLanguageContext.class);
        }
        assertEquals(30, kernels, "String, Encoding, Array, Object, IdentityMap, Map, Core recognition, interop and foreign indexed-access kernels");
    }

    private static Object invokeCompactKernel(
            ProtosActivation caller, Object receiver,
            String selector, Object... supplied) {
        ProtosPrelude prelude = caller.prelude().orElseThrow();
        var selected = ProtosValueLookup.lookup(receiver, selector, prelude)
                .orElseThrow();
        var closure = (ProtosClosureValue) selected.value();
        var target = ProtosLanguageContext.current().builtinCallTarget(closure);
        var home = new com.guillermomolina.protos.runtime.control.ProtosReturnHome();

        Object[] arguments = ProtosCompactCallTestSupport.compactImmediateMethodCall(
                closure, receiver, selected.home(), caller, home, supplied);

        // Only the owning Core is transported, in its own position. No exact caller is required.
        arguments[3] = null;

        try {
            return target.call(arguments);
        } finally {
            assertSame(closure, arguments[0],
                    selector + " must keep the invocation compact");
            assertSame(null, arguments[3], "no caller is recovered or published");
            assertSame(closure.preludeOrNullForRuntime() != null
                            ? closure.preludeOrNullForRuntime() : prelude,
                    arguments[5], "the effective Prelude position");
            assertFalse(home.isActive(),
                    selector + " must close its owning return home");
        }
    }

    @Test
    void standardRecognitionFamiliesShareCompactExecutionWithoutSharingAuthority() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");

            context.enter();
            try {
                ProtosPrelude prelude =
                        ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                ProtosActivation caller = prelude.newModuleActivation();

                var owners = List.of(
                        prelude.stringPrototype(),
                        prelude.integerPrototype(),
                        prelude.smallIntegerPrototype(),
                        prelude.bigIntegerPrototype(),
                        prelude.fractionPrototype(),
                        prelude.floatPrototype(),
                        prelude.complexPrototype(),
                        prelude.arrayPrototype());

                Object largeInteger =
                        com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(
                                java.math.BigInteger.ONE.shiftLeft(63),
                                prelude);

                Object fraction =
                        com.guillermomolina.protos.runtime.ProtosNumericValueSupport.divideIntegersExactly(
                                1L, 2L, prelude);

                Object complex =
                        com.guillermomolina.protos.runtime.ProtosComplexNumericSupport.normalize(
                                1L, 2L, prelude);

                Object[] candidates = {
                        new com.guillermomolina.protos.runtime.ProtosStringValue("abc"),
                        7L,
                        largeInteger,
                        fraction,
                        1.5d,
                        complex,
                        prelude.newArray(List.of(1L)),
                        prelude.newFrozenArray(List.of(1L))
                };

                boolean[][] expected = {
                        {true,  false, false, false, false, false, false, false},
                        {false, true,  true,  false, false, false, false, false},
                        {false, true,  false, false, false, false, false, false},
                        {false, false, true,  false, false, false, false, false},
                        {false, false, false, true,  false, false, false, false},
                        {false, false, false, false, true,  false, false, false},
                        {false, false, false, false, false, true,  false, false},
                        {false, false, false, false, false, false, true,  true}
                };

                var targets = new java.util.HashSet<RootCallTarget>();

                var factories = List.of(
                        ProtosStandardRecognitionFactory.StringNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.IntegerNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.SmallIntegerNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.BigIntegerNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.FractionNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.FloatNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.ComplexNodeFactory.getInstance(),
                        ProtosStandardRecognitionFactory.ArrayNodeFactory.getInstance());

                assertEquals(8, new java.util.HashSet<>(factories).size());

                for (int family = 0; family < owners.size(); family++) {
                    ProtosObjectValue owner = owners.get(family);

                    ProtosClosureValue closure =
                            (ProtosClosureValue) owner.readLocalSlot("recognizes")
                                    .orElseThrow();

                    var declaration = closure.builtinDeclarationOrNullForRuntime();

                    assertSame(
                            factories.get(family),
                            declaration.kernelFactoryOrNull());

                    assertNotNull(
                            declaration.kernelFactoryOrNull().getUncachedInstance());

                    var target =
                            ProtosLanguageContext.current().builtinCallTarget(closure);

                    assertTrue(targets.add(target),
                            "each declaration owns a distinct executable");

                    for (int candidate = 0; candidate < candidates.length; candidate++) {
                        assertEquals(
                                expected[family][candidate],
                                invokeCompactKernel(
                                        caller, owner, "recognizes", candidates[candidate]),
                                "family=" + family + ", candidate=" + candidate);

                        var supplied = List.of(candidates[candidate]);
                        var bound = closure.bindMethod(owner, owner);
                        var activation = ProtosActivation.forClosureInvocation(
                                bound, supplied, prelude);

                        assertEquals(
                                expected[family][candidate],
                                closure.nativeBodyOrNullForRuntime().execute(
                                        activation, supplied),
                                "native body entry must preserve recognition semantics");
                    }

                    // Canonical owner prototypes are not family members.
                    for (ProtosObjectValue otherOwner : owners) {
                        assertEquals(Boolean.FALSE,
                                invokeCompactKernel(
                                        caller, owner, "recognizes", otherOwner));
                    }

                    // Mere delegation does not confer family membership.
                    ProtosObjectValue descendant = new ProtosObjectValue(owner);

                    assertEquals(Boolean.FALSE,
                            invokeCompactKernel(
                                    caller, owner, "recognizes", descendant));

                    // The exact canonical receiver remains mandatory.
                    assertThrows(ProtosSignalException.class,
                            () -> invokeCompactKernel(
                                    caller, descendant, "recognizes", candidates[0]));

                    var missing = assertThrows(ProtosSignalException.class,
                            () -> invokeCompactKernel(
                                    caller, owner, "recognizes"));

                    var excess = assertThrows(ProtosSignalException.class,
                            () -> invokeCompactKernel(
                                    caller, owner, "recognizes",
                                    candidates[0], candidates[1]));

                    assertSame(prelude.errorPrototype(),
                            missing.error().parent().orElseThrow());

                    assertSame(prelude.errorPrototype(),
                            excess.error().parent().orElseThrow());

                    assertNotSame(missing.error(), excess.error());

                    var root = (ProtosBuiltinCallRootNode) target.getRootNode();

                    assertTrue(root.admitsDeferredCaller());
                    assertNotNull(root.kernelForTesting());
                }

                assertEquals(8, targets.size());

            } finally {
                context.leave();
            }
        }
    }

    @Test
    void positionalKernelsConsumeCompactOperandsOnSuccessAndError() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            context.enter();
            try {
                ProtosPrelude prelude =
                        ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                ProtosActivation caller = prelude.newModuleActivation();

                var text = new com.guillermomolina.protos.runtime.ProtosStringValue("ab");
                var suffix = new com.guillermomolina.protos.runtime.ProtosStringValue("c");

                assertEquals(2L,
                        invokeCompactKernel(caller, text, "size"));

                var first = (com.guillermomolina.protos.runtime.ProtosStringValue)
                        invokeCompactKernel(caller, text, "at", 0L);
                assertEquals("a", first.value());

                var joined = (com.guillermomolina.protos.runtime.ProtosStringValue)
                        invokeCompactKernel(caller, text, "+", suffix);
                assertEquals("abc", joined.value());

                var aggregate = (com.guillermomolina.protos.runtime.ProtosStringValue)
                        invokeCompactKernel(caller, text, "concat", suffix, text);
                assertEquals("abcab", aggregate.value());

                assertEquals(ProtosStandardHashSupport.stringHash(text),
                        invokeCompactKernel(caller, text, "hash"));

                assertEquals(Boolean.TRUE,
                        invokeCompactKernel(caller, prelude.stringPrototype(), "recognizes", text));

                assertEquals(Boolean.FALSE,
                        invokeCompactKernel(caller, prelude.stringPrototype(), "recognizes", 1L));

                var array = prelude.newArray(List.of(10L, 20L));

                assertEquals(2L,
                        invokeCompactKernel(caller, array, "size"));
                assertEquals(10L,
                        invokeCompactKernel(caller, array, "at", 0L));
                assertEquals(30L,
                        invokeCompactKernel(caller, array, "atPut", 0L, 30L));
                assertEquals(30L, array.indexedAt(0));

                Object utf8 = prelude.encodingPrototype()
                        .readLocalSlot("UTF8").orElseThrow();

                var bytes = (com.guillermomolina.protos.runtime.ProtosBytesValue)
                        invokeCompactKernel(caller, utf8, "encode", text);

                assertSame(prelude.bytesPrototypeForRuntime(),
                        bytes.parent().orElseThrow());
                assertEquals(2, bytes.indexedSize());
                assertEquals(97L, bytes.indexedLongAt(0));

                var decoded = (com.guillermomolina.protos.runtime.ProtosStringValue)
                        invokeCompactKernel(caller, utf8, "decode", bytes);
                assertEquals("ab", decoded.value());

                var ordinary = new ProtosObjectValue(ProtosObjectValue.rootObject());
                assertFalse(ordinary.isFrozen());
                var frozen = (ProtosObjectValue) invokeCompactKernel(caller, ordinary, "freeze");
                assertSame(ordinary, frozen);
                assertTrue(frozen.isFrozen());

                var freezeClosure = (ProtosClosureValue)
                        ProtosValueLookup.lookup(ordinary, "freeze", prelude)
                                .orElseThrow().value();
                var freezeRoot = (ProtosBuiltinCallRootNode)
                        ProtosLanguageContext.current().builtinCallTarget(freezeClosure)
                                .getRootNode();
                assertTrue(freezeRoot.admitsDeferredCaller());
                assertNotNull(freezeRoot.kernelForTesting());

                var freezeArityError = assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, ordinary, "freeze", 1L));
                assertSame(prelude.errorPrototype(),
                        freezeArityError.error().parent().orElseThrow());

                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "freeze"));

                var slotted = new ProtosObjectValue(ProtosObjectValue.rootObject());
                slotted.createLocalSlot("slot", 1L);
                var slotName =
                        new com.guillermomolina.protos.runtime.ProtosStringValue("slot");
                assertEquals(Boolean.TRUE,
                        invokeCompactKernel(caller, slotted, "hasSlot", slotName));
                assertEquals(1L,
                        invokeCompactKernel(caller, slotted, "slotValue", slotName));
                var slotNames =
                        (com.guillermomolina.protos.runtime.ProtosArrayValue)
                                invokeCompactKernel(caller, slotted, "slotNames");
                assertEquals(1, slotNames.indexedSize());
                assertEquals(1L,
                        invokeCompactKernel(caller, slotted, "removeSlot", slotName));
                assertEquals(Boolean.FALSE,
                        invokeCompactKernel(caller, slotted, "hasSlot", slotName));

                var identityMap =
                        new com.guillermomolina.protos.runtime.ProtosIdentityMapValue(
                                prelude.identityMapPrototype());
                var key = new Object();
                assertEquals(2L,
                        invokeCompactKernel(caller, identityMap, "atPut", key, 2L));
                assertEquals(2L,
                        invokeCompactKernel(caller, identityMap, "remove", key));

                var mapFactory = (ProtosObjectValue) prelude.bindings()
                        .readLocalSlot("Map").orElseThrow();
                var constructedMap =
                        (com.guillermomolina.protos.runtime.ProtosMapValue)
                                invokeCompactKernel(caller, mapFactory, "construct");
                assertSame(mapFactory, constructedMap.parent().orElseThrow());

                var slotArityError = assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, slotted, "slotValue"));
                assertSame(prelude.errorPrototype(),
                        slotArityError.error().parent().orElseThrow());

                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, identityMap, "atPut", key));

                var firstError = assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "size", 1L));

                var secondError = assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "at", 99L));

                assertSame(prelude.errorPrototype(),
                        firstError.error().parent().orElseThrow());
                assertSame(prelude.errorPrototype(),
                        secondError.error().parent().orElseThrow());
                assertNotSame(firstError.error(), secondError.error());

                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "+", 1L));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "concat", 1L));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, text, "hash", 1L));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, array, "at", -1L));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, utf8, "encode", 1L));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(caller, utf8, "decode", text));
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(
                                caller, prelude.stringPrototype(), "recognizes"));

                array.freeze();
                assertThrows(ProtosSignalException.class,
                        () -> invokeCompactKernel(
                                caller, array, "atPut", 0L, 99L));
                assertEquals(30L, array.indexedAt(0));
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void builtinCallerDemandIsMonotonicAndIndependentAcrossClones() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");

            ProtosClosureValue closure =
                    preludeOperation(context, ProtosPrelude::stringPrototype, "recognizes");

            ProtosBuiltinCallRootNode original =
                    (ProtosBuiltinCallRootNode) builtinTarget(context, closure).getRootNode();

            ProtosBuiltinCallRootNode first =
                    (ProtosBuiltinCallRootNode) original.cloneUninitialized();

            ProtosBuiltinCallRootNode second =
                    (ProtosBuiltinCallRootNode) original.cloneUninitialized();

            assertTrue(first.admitsDeferredCaller());
            assertTrue(second.admitsDeferredCaller());

            var originalBefore = original.callerNeedsStability();
            var firstBefore = first.callerNeedsStability();
            var secondBefore = second.callerNeedsStability();

            assertNotNull(firstBefore);
            assertNotNull(secondBefore);
            assertNotSame(firstBefore, secondBefore);

            int need = ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION;

            first.requestCallerNeed(need);

            assertFalse(firstBefore.isValid());
            assertFalse(first.admitsDeferredCaller());

            assertTrue(secondBefore.isValid());
            assertTrue(second.admitsDeferredCaller());

            assertSame(originalBefore, original.callerNeedsStability());
            assertTrue(originalBefore.isValid());

            var settled = first.callerNeedsStability();

            for (int round = 0; round < 12; round++) {
                first.requestCallerNeed(need);
                assertSame(settled, first.callerNeedsStability());
                assertTrue(settled.isValid());
                assertFalse(first.admitsDeferredCaller());
            }

            ProtosBuiltinCallRootNode fresh =
                    (ProtosBuiltinCallRootNode) first.cloneUninitialized();

            assertTrue(fresh.admitsDeferredCaller());
            assertNotSame(settled, fresh.callerNeedsStability());
        }
    }

    @Test
    void stringRecognitionKernelDoesNotRequireMaterializedActivation() throws Exception {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");

            ProtosClosureValue closure =
                    preludeOperation(context, ProtosPrelude::stringPrototype, "recognizes");
            RootCallTarget target = builtinTarget(context, closure);

            ProtosBuiltinCallRootNode root =
                    (ProtosBuiltinCallRootNode) target.getRootNode();
            ProtosBuiltinCallRootNode clone =
                    (ProtosBuiltinCallRootNode) root.cloneUninitialized();

            context.enter();
            try {
                ProtosPrelude prelude =
                        ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                ProtosObjectValue prototype = prelude.stringPrototype();

                ProtosClosureValue bound = closure.bindMethod(prototype, prototype);
                ProtosActivation caller = ProtosActivation.forClosureInvocation(
                        bound, List.of(), prelude);

                Object string =
                        new com.guillermomolina.protos.runtime.ProtosStringValue("abc");

                for (RootCallTarget executable :
                        List.of(target, clone.getCallTarget())) {

                    // Ordinary compact invocations with an exact explicit caller.
                    for (Object value : List.of(string, 1L, prototype)) {
                        var home = new com.guillermomolina.protos.runtime.control.ProtosReturnHome();

                        Object[] arguments = ProtosCompactCallTestSupport.compactImmediateMethodCall(
                                closure, prototype, prototype, caller, home,
                                new Object[] {value});

                        assertEquals(value == string, executable.call(arguments));
                        assertSame(closure, arguments[0],
                                "ordinary kernel execution must keep its activation compact");
                        assertSame(caller, arguments[3],
                                "the explicit caller must remain authoritative");
                        assertFalse(home.isActive(),
                                "the owning invocation must close its return home");
                    }

                    // A valid predicate does not need to recover a missing caller.
                    var noCallerHome =
                            new com.guillermomolina.protos.runtime.control.ProtosReturnHome();
                    Object[] noCaller = ProtosCompactCallTestSupport.compactImmediateMethodCall(
                            closure, prototype, prototype, caller, noCallerHome,
                            new Object[] {string});
                    noCaller[3] = null;

                    assertEquals(true, executable.call(noCaller));
                    assertSame(closure, noCaller[0]);
                    assertNull(noCaller[3]);
                    assertFalse(noCallerHome.isActive());

                    // Published host entry uses the same adopted kernel.
                    var published = ProtosActivation.forClosureInvocation(
                            bound, List.of(string), prelude);
                    assertEquals(true, executable.call(published, bound));

                    // Invalid arity retains the existing fresh guest Error path.
                    for (Object[] supplied :
                            List.<Object[]>of(new Object[0], new Object[] {string, string})) {
                        var errorHome =
                                new com.guillermomolina.protos.runtime.control.ProtosReturnHome();
                        Object[] invalid = ProtosCompactCallTestSupport.compactImmediateMethodCall(
                                closure, prototype, prototype, caller, errorHome, supplied);

                        assertThrows(ProtosSignalException.class,
                                () -> executable.call(invalid));
                        assertSame(closure, invalid[0],
                                "ordinary argument Errors do not require an activation");
                        assertFalse(errorHome.isActive());
                    }

                    // Merely using the selected body does not authorize another receiver.
                    var receiverHome =
                            new com.guillermomolina.protos.runtime.control.ProtosReturnHome();
                    Object[] wrongReceiver = ProtosCompactCallTestSupport.compactImmediateMethodCall(
                            closure, string, prototype, caller, receiverHome,
                            new Object[] {string});

                    assertThrows(ProtosSignalException.class,
                            () -> executable.call(wrongReceiver));
                    assertSame(closure, wrongReceiver[0],
                            "receiver validation does not require an activation");
                    assertFalse(receiverHome.isActive());
                }

                assertNotNull(root.kernelForTesting());
                assertNotNull(clone.kernelForTesting());
                assertNotSame(root.kernelForTesting(), clone.kernelForTesting());
                assertNull(structuredChild(root));
                assertNull(structuredChild(clone));
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void clonedBuiltinRootsKeepOnlyTheImplementationIdentity() throws Exception {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            ProtosBuiltinCallRootNode unopened = (ProtosBuiltinCallRootNode)
                    language(context).builtinRoot(ProtosBuiltinDeclaration.STANDARD_ENCODING_PROTOCOL_ENCODE);
            assertNull(unopened.kernelForTesting(), "Context initialization creates only inert roots");
            assertNull(structuredChild(unopened));
            context.eval(ProtosLanguage.ID, "0");
            ProtosClosureValue encode = preludeOperation(context, ProtosPrelude::encodingPrototype, "encode");
            com.oracle.truffle.api.RootCallTarget published = builtinTarget(context, encode);
            ProtosBuiltinCallRootNode original = (ProtosBuiltinCallRootNode) published.getRootNode();
            assertTrue(original.isCloningAllowed());
            assertFalse(original.shouldAlwaysClone(), "ordinary encoding does not request splitting");

            ProtosBuiltinCallRootNode clone =
                    (ProtosBuiltinCallRootNode) original.cloneUninitialized();
            ProtosBuiltinCallRootNode secondClone =
                    (ProtosBuiltinCallRootNode) original.cloneUninitialized();
            assertNotSame(original, clone);
            assertEquals(original.getName(), clone.getName());
            assertSame(original.declarationForTesting(), clone.declarationForTesting());
            assertSame(
                    original.getLanguage(ProtosLanguage.class),
                    clone.getLanguage(ProtosLanguage.class));
            assertNull(original.kernelForTesting(), "ordinary kernel is lazy");
            assertNull(structuredChild(original));
            assertNull(clone.kernelForTesting(), "clone starts without an adopted kernel");
            assertNull(structuredChild(clone), "clone starts without structured dispatch");
            assertNull(secondClone.kernelForTesting());
            assertNull(structuredChild(secondClone));
            // The clone's target never replaces the published one.
            com.oracle.truffle.api.RootCallTarget cloneTarget = clone.getCallTarget();
            com.oracle.truffle.api.RootCallTarget secondCloneTarget = secondClone.getCallTarget();
            assertNotSame(published, cloneTarget);
            assertSame(published, builtinTarget(context, encode));
            context.enter();
            try {
                ProtosPrelude prelude = ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                Object utf8 = prelude.encodingPrototype().readLocalSlot("UTF8").orElseThrow();
                var selected = com.guillermomolina.protos.runtime.ProtosValueLookup
                        .lookup(utf8, "encode", prelude).orElseThrow();
                assertSame(encode, selected.value());
                ProtosClosureValue boundEncode = encode.bindMethod(utf8, selected.home());
                assertSame(selected.home(), boundEncode.methodHome().orElseThrow());
                assertSame(encode.builtinDeclarationOrNullForRuntime(),
                        boundEncode.builtinDeclarationOrNullForRuntime());
                List<?> supplied = List.of(new com.guillermomolina.protos.runtime.ProtosStringValue("a"));
                assertNull(clone.kernelForTesting(), "clone kernel is still lazy before its first call");
                for (com.oracle.truffle.api.RootCallTarget target : List.of(published, cloneTarget, secondCloneTarget)) {
                    var invocation = com.guillermomolina.protos.runtime.ProtosActivation
                            .forClosureInvocation(boundEncode, supplied, prelude);
                    var bytes = org.junit.jupiter.api.Assertions.assertInstanceOf(
                            com.guillermomolina.protos.runtime.ProtosBytesValue.class,
                            target.call(invocation, boundEncode));
                    assertSame(prelude.bytesPrototypeForRuntime(), bytes.parent().orElseThrow());
                    assertEquals(1, bytes.indexedSize());
                    assertEquals(97L, bytes.indexedLongAt(0));
                }
                assertNotNull(original.kernelForTesting());
                assertNotNull(clone.kernelForTesting(), "valid invocation adopts the clone kernel");
                assertNotSame(original.kernelForTesting(), clone.kernelForTesting());
                assertNotNull(secondClone.kernelForTesting());
                assertNotSame(clone.kernelForTesting(), secondClone.kernelForTesting());
                for (Node own : descendants(clone.kernelForTesting())) {
                    for (Node other : descendants(secondClone.kernelForTesting())) {
                        assertNotSame(own, other, "distinct clones never share adaptive kernel children");
                    }
                }
                assertNull(structuredChild(original), "ordinary execution does not adopt structured dispatch");
                assertNull(structuredChild(clone), "ordinary clone execution does not adopt structured dispatch");
                assertNull(structuredChild(secondClone));
                for (Node originalChild : original.kernelForTesting().getChildren()) {
                    for (Node cloneChild : clone.kernelForTesting().getChildren()) {
                        assertNotSame(originalChild, cloneChild, "codec children belong to their kernel");
                    }
                }
                for (com.oracle.truffle.api.RootCallTarget target : List.of(published, cloneTarget, secondCloneTarget)) {
                    var invalidArity = com.guillermomolina.protos.runtime.ProtosActivation
                            .forClosureInvocation(boundEncode, List.of(), prelude);
                    assertThrows(com.guillermomolina.protos.runtime.ProtosSignalException.class,
                            () -> target.call(invalidArity, boundEncode),
                            "invalid arity must signal a guest Error from a valid invocation activation");
                }
                assertSame(published, builtinTarget(context, encode),
                        "calling a clone must not replace the declaration's published target");
            } finally {
                context.leave();
            }
            // Both wrapper roots execute the invocation's own body.
            ProtosClosureValue label = labelOperation();
            ProtosBuiltinCallRootNode labelRoot =
                    (ProtosBuiltinCallRootNode) builtinTarget(context, label).getRootNode();
            com.oracle.truffle.api.RootCallTarget labelClone =
                    ((ProtosBuiltinCallRootNode) labelRoot.cloneUninitialized()).getCallTarget();
            ProtosLanguageContext languageContext = languageContext(context);
            context.enter();
            try {
                assertEquals("label", labelRoot.getCallTarget().call(
                        com.guillermomolina.protos.runtime.ProtosActivation.forClosureInvocation(
                                label, List.of(), languageContext.numericFactoryPreludeForRuntime()), label));
                assertEquals("label", labelClone.call(
                        com.guillermomolina.protos.runtime.ProtosActivation.forClosureInvocation(
                                label, List.of(), languageContext.numericFactoryPreludeForRuntime()), label));
            } finally {
                context.leave();
            }
            assertNoFieldOfType(
                    ProtosBuiltinCallRootNode.class,
                    ProtosNativeClosureBody.class,
                    ProtosClosureValue.class,
                    ProtosObjectValue.class);
        }
    }

    @Test
    void structuredBuiltinDispatchIsLazySharedAndClonedWithoutInvocationState() throws Exception {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosBuiltinCallRootNode original = (ProtosBuiltinCallRootNode)
                    language(first).builtinRoot(ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE);
            assertNull(structuredChild(original));
            for (Context context : List.of(first, second)) {
                context.eval(ProtosLanguage.ID, "callback: () => { [] }\n0");
            }
            assertNull(structuredChild(original), "bootstrap and callback creation do not call this builtin");
            var published = original.getCallTarget();
            ProtosActivation firstInvocation = null;
            for (Context context : List.of(first, second)) {
                context.enter();
                try {
                    ProtosPrelude prelude = ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                    ProtosClosureValue conditional = standardIfTrue(prelude);
                    assertSame(published, ProtosLanguageContext.current().builtinCallTarget(conditional));
                    ProtosClosureValue callback = (ProtosClosureValue) ProtosLanguageContext.current()
                            .embeddedProcessOrNull().selectedModuleContext().orElseThrow()
                            .readLocalSlot("callback").orElseThrow();
                    ProtosActivation invocation = ProtosActivation.forClosureInvocation(
                            conditional, List.of(callback), prelude);
                    if (firstInvocation == null) {
                        firstInvocation = invocation;
                    } else {
                        assertNotSame(firstInvocation, invocation);
                        assertNotSame(firstInvocation.prelude().orElseThrow(), prelude);
                    }
                    var result = org.junit.jupiter.api.Assertions.assertInstanceOf(
                            com.guillermomolina.protos.runtime.ProtosArrayValue.class,
                            published.call(invocation, conditional));
                    assertSame(prelude.arrayPrototype(), result.parent().orElseThrow());
                    Node adopted = structuredChild(original);
                    assertNotNull(adopted);
                    assertSame(original, adopted.getParent());
                    CallTarget structuredTarget = ProtosTaskCPrimeEntryExecution
                            .structuredDispatchTargetForEnteredContext(conditional.builtinDeclarationOrNullForRuntime());
                    assertDirectStructuredTarget(adopted, structuredTarget);
                    assertSame(language(context), ((com.oracle.truffle.api.RootCallTarget) structuredTarget)
                            .getRootNode().getLanguage(ProtosLanguage.class));
                    assertNoInvocationState(adopted, firstInvocation);

                    // Clone after execution: its children are adopted only by its own first call.
                    ProtosBuiltinCallRootNode clone = (ProtosBuiltinCallRootNode) original.cloneUninitialized();
                    assertNull(clone.kernelForTesting());
                    assertNull(structuredChild(clone));
                    var cloneInvocation = ProtosActivation.forClosureInvocation(
                            conditional, List.of(callback), prelude);
                    var cloneResult = org.junit.jupiter.api.Assertions.assertInstanceOf(
                            com.guillermomolina.protos.runtime.ProtosArrayValue.class,
                            clone.getCallTarget().call(cloneInvocation, conditional));
                    assertSame(prelude.arrayPrototype(), cloneResult.parent().orElseThrow());
                    Node cloneChild = structuredChild(clone);
                    assertNotNull(cloneChild);
                    assertSame(clone, cloneChild.getParent());
                    assertDirectStructuredTarget(cloneChild, structuredTarget);
                    for (Node own : descendants(adopted)) {
                        for (Node cloned : descendants(cloneChild)) {
                            assertNotSame(own, cloned, "adaptive nodes belong to their root");
                        }
                    }
                    assertNoInvocationState(cloneChild, cloneInvocation);
                    assertSame(published, ProtosLanguageContext.current().builtinCallTarget(conditional));
                    assertSame(structuredTarget, ProtosTaskCPrimeEntryExecution
                            .structuredDispatchTargetForEnteredContext(conditional.builtinDeclarationOrNullForRuntime()));
                } finally {
                    context.leave();
                }
            }
        }
    }

    @Test
    void structuredBuiltinAlternatesNormalGuestErrorAndNonLocalReturn() throws Exception {
        try (Engine engine = Engine.create(); Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, """
                    normal: () => { true.ifTrue(...[() => { observe(); 17 }]) }
                    fail: () => { true.ifTrue(...[() => { Error().signal() }]) }
                    handledFail: () => {
                        Error.handle(
                            () => { fail() },
                            (error) => { 31 }
                        )
                    }
                    escape: () => {
                        true.ifTrue(...[() => { ^29 }])
                        0
                    }
                    0
                    """);
            ProtosI115SharedEngineInternalExecutionTest.functionRoot(context, "normal")
                    .getBytecodeNode().setUncachedThreshold(0);
            ProtosBuiltinCallRootNode root = (ProtosBuiltinCallRootNode)
                    language(context).builtinRoot(ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE);
            var published = root.getCallTarget();
            context.enter();
            try {
                ProtosPrelude prelude = ProtosLanguageContext.current().numericFactoryPreludeForRuntime();
                ProtosClosureValue conditional = standardIfTrue(prelude);
                CallTarget structuredTarget = ProtosTaskCPrimeEntryExecution
                        .structuredDispatchTargetForEnteredContext(ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE);
                BuiltinExecution[] observed = {null};
                ProtosLanguageContext.current().embeddedProcessOrNull().selectedModuleContext().orElseThrow()
                        .createLocalSlot("observe", ProtosClosureValue.externalClosure((activation, supplied) -> {
                            assertTrue(supplied.isEmpty());
                            observed[0] = observeBuiltinExecution(published, structuredTarget);
                            return 0L;
                        }));
                for (int round = 0; round < 4; round++) {
                    observed[0] = null;
                    assertEquals(17L, context.getBindings(ProtosLanguage.ID).getMember("normal").execute().asLong());
                    assertNotNull(observed[0], "normal callback must observe both executing call edges");
                    assertNotNull(structuredChild(observed[0].effectiveRoot()),
                            "spread sends execute a specialized builtin root");
                    var invalid = ProtosActivation.forClosureInvocation(conditional, List.of(1L), prelude);
                    assertThrows(ProtosSignalException.class, () -> published.call(invalid, conditional));
                    assertEquals(31L, context.getBindings(ProtosLanguage.ID)
                            .getMember("handledFail").execute().asLong());
                    assertEquals(29L, context.getBindings(ProtosLanguage.ID).getMember("escape").execute().asLong());
                    assertEquals(17L, context.getBindings(ProtosLanguage.ID).getMember("normal").execute().asLong());
                    assertSame(published, ProtosLanguageContext.current().builtinCallTarget(conditional));
                }

                // An uncaught outermost host Error terminates the Process.
                // Exercise this only after all alternating invocations.
                var failure = assertThrows(
                        org.graalvm.polyglot.PolyglotException.class,
                        () -> context.getBindings(ProtosLanguage.ID)
                                .getMember("fail").execute());
                assertTrue(failure.isGuestException());
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void structuredBuiltinSuspendsResumesAndCancelsWithoutReplayingCallbacks() throws Exception {
        try (Engine engine = Engine.create(); Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            context.enter();
            try {
                ProtosLanguageContext state = ProtosLanguageContext.current();
                ProtosPrelude prelude = state.numericFactoryPreludeForRuntime();
                var target = state.compileAdmittedSource(source("""
                        (() => {
                            true.ifTrue(...[() => { probe()\n gate.value() }])
                        }).ensure(() => { cleanup() })
                        """, "structured-builtin-suspension.protos", "protos-test:/structured-builtin-suspension"));
                ((ProtosBytecodeRootNode) ((com.oracle.truffle.api.RootCallTarget) target).getRootNode())
                        .getBytecodeNode().setUncachedThreshold(0);
                CallTarget published = state.languageForTesting()
                        .builtinRoot(ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE).getCallTarget();
                CallTarget structuredTarget = ProtosTaskCPrimeEntryExecution
                        .structuredDispatchTargetForEnteredContext(ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE);
                for (boolean cancel : new boolean[] {false, true, false}) {
                    ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                    ProtosActivation module = prelude.newModuleActivation(
                            new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                    ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
                    ProtosFutureValue completion = new ProtosFutureValue(prelude.futurePrototype(), domain);
                    AtomicInteger callbacks = new AtomicInteger();
                    AtomicInteger cleanups = new AtomicInteger();
                    BuiltinExecution[] observed = {null};
                    module.context().createLocalSlot("gate", gate);
                    module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                observed[0] = observeBuiltinExecution(published, structuredTarget);
                                return (long) callbacks.incrementAndGet();
                            }));
                    module.context().createLocalSlot("cleanup", ProtosClosureValue.externalClosure(
                            (activation, supplied) -> (long) cleanups.incrementAndGet()));
                    ProtosTask task = domain.createTask(null, completion,
                            current -> ProtosBytecodeTaskExecution.execute(current, target, module));
                    completion.attachProducerTask(task, module);
                    assertTrue(domain.dispatchOne());
                    assertEquals(ProtosTask.State.SUSPENDED, task.state());
                    assertEquals(1, callbacks.get());
                    assertEquals(0, cleanups.get());
                    assertNotNull(observed[0], "probe must observe both call edges before suspension");
                    ProtosBuiltinCallRootNode effective = observed[0].effectiveRoot();
                    assertNotNull(structuredChild(effective));
                    assertDirectStructuredTarget(structuredChild(effective), structuredTarget);
                    ProtosObjectValue result = new ProtosObjectValue(prelude.contextPrototype());
                    if (cancel) {
                        assertTrue(completion.cancelRequest());
                    } else {
                        assertTrue(gate.resolve(result, module));
                    }
                    assertTrue(domain.dispatchOne());
                    assertEquals(cancel ? ProtosTask.State.CANCELLED : ProtosTask.State.COMPLETED, task.state());
                    assertEquals(1, callbacks.get(), "the completed callback prefix must not replay");
                    assertEquals(1, cleanups.get(), "cleanup runs once on terminal exit");
                    if (cancel) {
                        assertEquals(ProtosFutureValue.State.CANCELLED, completion.state());
                        assertEquals(ProtosFutureValue.State.PENDING, gate.state());
                        assertTrue(gate.resolve(result, module));
                    } else {
                        assertSame(result, task.result().orElseThrow());
                    }
                    assertFalse(domain.dispatchOne(), "terminal invocation retains no runnable waiter");
                }
            } finally {
                context.leave();
            }
        }
    }

    /* Comma-separated guest expressions {@code base + n + from} .. {@code base + n + (to - 1)}. */
    private static String shiftedElements(int from, int to) {
        StringBuilder elements = new StringBuilder();
        for (int index = from; index < to; index++) {
            if (index > from) {
                elements.append(", ");
            }
            elements.append("base + n + ").append(index);
        }
        return elements.toString();
    }

    /* Comma-separated guest Integer literals {@code from} .. {@code to - 1}. */
    private static String integerElements(int from, int to) {
        StringBuilder elements = new StringBuilder();
        for (int index = from; index < to; index++) {
            if (index > from) {
                elements.append(", ");
            }
            elements.append(index);
        }
        return elements.toString();
    }

    /**
     * Reused Array.match and Map.match sites building more than thirty-two captures from
     * Context-local state, alternating homogeneous and heterogeneous capture representations.
     */
    private static final String STRUCTURAL_MATCH_PROGRAM =
            """
            base: 0
            setBase: (n) => {
                base = n
                base
            }
            Pass: { match: (subject) => subject }
            arrayMany: (n) => [Pass, Pass].match([[FIRST], [SECOND]])
            mapMany: (n) => %{ "x": Pass; "y": Pass }.match(%{ "y": [SECOND]; "x": [FIRST] })
            arrayMixed: (n) => [Pass, Pass].match([[base + n, 2.5, true], [null]])
            mapMixed: (n) => %{ "x": Pass; "y": Pass }.match(%{ "y": [null]; "x": [base + n, 2.5, true] })
            many: (m, expected, offset) => {
                (m.size() == 40) && (m[0] == expected + offset) &&
                    (m[17] == expected + offset + 17) && (m[39] == expected + offset + 39)
            }
            mixed: (h, expected, offset) => {
                (h.size() == 4) && (h[0] == expected + offset) && (h[1] == 2.5) &&
                    (h[2] == true) && (h[3] == null)
            }
            verifyWith: (build, mix, expected, offset) => {
                m: build(offset)
                h: mix(offset)
                n: build(offset)
                m[0] = 0
                (m !== n) && (m[0] == 0) && many(n, expected, offset) &&
                    mixed(h, expected, offset) && (h !== m)
            }
            verify: (expected, offset) => {
                verifyWith(arrayMany, arrayMixed, expected, offset) &&
                    verifyWith(mapMany, mapMixed, expected, offset)
            }
            0
            """
                    .replace("FIRST", shiftedElements(0, 20))
                    .replace("SECOND", shiftedElements(20, 40));

    @Test
    void structuralMatchCapturesAreSharedButBuildContextLocalArrays() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            assertSame(language(first), language(second));
            assertNotSame(languageContext(first), languageContext(second));

            first.eval(ProtosLanguage.ID, STRUCTURAL_MATCH_PROGRAM);
            second.eval(ProtosLanguage.ID, STRUCTURAL_MATCH_PROGRAM);

            var firstBindings = first.getBindings(ProtosLanguage.ID);
            var secondBindings = second.getBindings(ProtosLanguage.ID);

            assertEquals(100L, firstBindings.getMember("setBase").execute(100L).asLong());
            assertEquals(200L, secondBindings.getMember("setBase").execute(200L).asLong());

            for (int round = 1; round <= 10; round++) {
                assertTrue(firstBindings.getMember("verify")
                        .execute(100L, (long) round).asBoolean());
                assertTrue(secondBindings.getMember("verify")
                        .execute(200L, (long) round).asBoolean());
            }

            first.close();
            for (int round = 11; round <= 15; round++) {
                assertTrue(secondBindings.getMember("verify")
                        .execute(200L, (long) round).asBoolean());
            }
        }
    }

    /*
     * A first matcher probes and contributes seventeen captures, a second waits on the gate, and
     * a third probes again and contributes one capture; ensure observes cleanup.
     */
    private static final String ARRAY_MATCH_SUSPENSION_PROGRAM =
            """
            First: {
                match: (subject) => {
                    probe()
                    subject
                }
            }
            Gated: { match: (subject) => gate.value() }
            Third: {
                match: (subject) => {
                    after()
                    [subject]
                }
            }
            (() => {
                [First, Gated, Third].match([[CAPTURES], 0, 7])
            }).ensure(() => { cleanup() })
            """
                    .replace("CAPTURES", integerElements(0, 17));

    private static final String MAP_MATCH_SUSPENSION_PROGRAM =
            """
            First: {
                match: (subject) => {
                    probe()
                    subject
                }
            }
            Gated: { match: (subject) => gate.value() }
            Third: {
                match: (subject) => {
                    after()
                    [subject]
                }
            }
            (() => {
                %{ "a": First; "b": Gated; "c": Third }.match(%{ "c": 7; "b": 0; "a": [CAPTURES] })
            }).ensure(() => { cleanup() })
            """
                    .replace("CAPTURES", integerElements(0, 17));

    @Test
    void structuralMatchSuspendsResumesAndCancelsWithoutReplayingMatchers() throws Exception {
        try (Engine engine = Engine.create(); Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            context.enter();
            try {
                ProtosLanguageContext state = ProtosLanguageContext.current();
                ProtosPrelude prelude = state.numericFactoryPreludeForRuntime();
                String[][] programs = {
                    {ARRAY_MATCH_SUSPENSION_PROGRAM, "array-match-suspension"},
                    {MAP_MATCH_SUSPENSION_PROGRAM, "map-match-suspension"},
                };
                for (String[] program : programs) {
                    var target = state.compileAdmittedSource(source(
                            program[0], program[1] + ".protos", "protos-test:/" + program[1]));
                    for (boolean cancel : new boolean[] {false, true, false}) {
                        ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                        ProtosActivation module = prelude.newModuleActivation(
                                new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                        ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
                        ProtosFutureValue completion = new ProtosFutureValue(prelude.futurePrototype(), domain);
                        AtomicInteger probes = new AtomicInteger();
                        AtomicInteger afters = new AtomicInteger();
                        AtomicInteger cleanups = new AtomicInteger();
                        module.context().createLocalSlot("gate", gate);
                        module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure(
                                (activation, supplied) -> (long) probes.incrementAndGet()));
                        module.context().createLocalSlot("after", ProtosClosureValue.externalClosure(
                                (activation, supplied) -> (long) afters.incrementAndGet()));
                        module.context().createLocalSlot("cleanup", ProtosClosureValue.externalClosure(
                                (activation, supplied) -> (long) cleanups.incrementAndGet()));
                        ProtosTask task = domain.createTask(null, completion,
                                current -> ProtosBytecodeTaskExecution.execute(current, target, module));
                        completion.attachProducerTask(task, module);
                        assertTrue(domain.dispatchOne());
                        assertEquals(ProtosTask.State.SUSPENDED, task.state());
                        assertEquals(1, probes.get());
                        assertEquals(0, afters.get());
                        assertEquals(0, cleanups.get());
                        ProtosArrayValue gated = prelude.newArray(List.of(99L));
                        if (cancel) {
                            assertTrue(completion.cancelRequest());
                        } else {
                            assertTrue(gate.resolve(gated, module));
                        }
                        assertTrue(domain.dispatchOne());
                        assertEquals(cancel ? ProtosTask.State.CANCELLED : ProtosTask.State.COMPLETED, task.state());
                        assertEquals(1, probes.get(), "the completed matcher prefix must not replay");
                        assertEquals(1, cleanups.get(), "cleanup runs once on terminal exit");
                        if (cancel) {
                            assertEquals(0, afters.get());
                            assertEquals(ProtosFutureValue.State.CANCELLED, completion.state());
                            assertEquals(ProtosFutureValue.State.PENDING, gate.state());
                            assertTrue(gate.resolve(gated, module));
                            assertEquals(0, afters.get(), "a cancelled invocation is not reactivated");
                        } else {
                            assertEquals(1, afters.get());
                            ProtosArrayValue captures =
                                    (ProtosArrayValue) task.result().orElseThrow();
                            assertEquals(19, captures.indexedSize());
                            for (int index = 0; index < 17; index++) {
                                assertEquals((long) index, captures.indexedAt(index));
                            }
                            assertEquals(99L, captures.indexedAt(17));
                            assertEquals(7L, captures.indexedAt(18));
                            assertSame(prelude.arrayPrototype(), captures.parent().orElseThrow());
                        }
                        assertFalse(domain.dispatchOne(), "terminal invocation retains no runnable waiter");
                        assertEquals(1, probes.get());
                        assertEquals(cancel ? 0 : 1, afters.get());
                        assertEquals(1, cleanups.get());
                    }
                }
            } finally {
                context.leave();
            }
        }
    }

    /** One multi-entry Map construction site whose entries read Context-local state. */
    private static final String MAP_CONSTRUCTION_PROGRAM =
            """
            base: 0
            setBase: (n) => {
                base = n
                base
            }
            build: (n) => {
                %{ "a": base + n; "b": base + n + 1; "c": base + n + 2; "d": base + n + 3 }
            }
            verify: (expected, offset) => {
                m: build(offset)
                n: build(offset)
                m.atPut("a", 0)
                (m !== n) && (m["a"] == 0) &&
                    (n["a"] == expected + offset) &&
                    (n["b"] == expected + offset + 1) &&
                    (n["c"] == expected + offset + 2) &&
                    (n["d"] == expected + offset + 3) &&
                    (n.size() == 4)
            }
            0
            """;

    @Test
    void multiEntryMapConstructionIsSharedButBuildsContextLocalMaps() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            assertSame(language(first), language(second));
            assertNotSame(languageContext(first), languageContext(second));

            first.eval(ProtosLanguage.ID, MAP_CONSTRUCTION_PROGRAM);
            second.eval(ProtosLanguage.ID, MAP_CONSTRUCTION_PROGRAM);

            var firstBindings = first.getBindings(ProtosLanguage.ID);
            var secondBindings = second.getBindings(ProtosLanguage.ID);

            assertEquals(100L, firstBindings.getMember("setBase").execute(100L).asLong());
            assertEquals(200L, secondBindings.getMember("setBase").execute(200L).asLong());

            for (int round = 1; round <= 10; round++) {
                assertTrue(firstBindings.getMember("verify")
                        .execute(100L, (long) round).asBoolean());
                assertTrue(secondBindings.getMember("verify")
                        .execute(200L, (long) round).asBoolean());
            }

            assertEquals(300L, firstBindings.getMember("setBase").execute(300L).asLong());
            assertTrue(firstBindings.getMember("verify").execute(300L, 11L).asBoolean());
            assertTrue(secondBindings.getMember("verify").execute(200L, 11L).asBoolean());
        }
    }

    @Test
    void multiEntryMapConstructionSuspendsInEarlyHashWithoutReplay() throws Exception {
        try (Engine engine = Engine.create(); Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            context.enter();
            try {
                ProtosLanguageContext state = ProtosLanguageContext.current();
                ProtosPrelude prelude = state.numericFactoryPreludeForRuntime();
                var target = state.compileAdmittedSource(source("""
                        trail: ""
                        note: (s) => {
                            trail = trail + s
                            s
                        }
                        Gated: Object {
                            hash: () => {
                                note("h")
                                probe()
                                gate.value()
                                note("H")
                                7
                            }
                        }
                        k: Gated {}
                        m: %{ note("a"): note("1"); k: note("2"); note("c"): note("3"); note("d"): note("4") }
                        (m.size() == 4) && (m["a"] == "1") && (m["c"] == "3") && (m["d"] == "4") && (trail == "a12hHc3d4")
                        """, "map-construction-suspension.protos", "protos-test:/map-construction-suspension"));
                ((ProtosBytecodeRootNode) ((com.oracle.truffle.api.RootCallTarget) target).getRootNode())
                        .getBytecodeNode().setUncachedThreshold(0);
                ProtosActorExecutionDomain domain = new ProtosActorExecutionDomain();
                ProtosActivation module = prelude.newModuleActivation(
                        new ProtosActorModuleState(), null, prelude.newExecutionContext(), domain);
                ProtosFutureValue gate = new ProtosFutureValue(prelude.futurePrototype(), domain);
                ProtosFutureValue completion = new ProtosFutureValue(prelude.futurePrototype(), domain);
                AtomicInteger probes = new AtomicInteger();
                module.context().createLocalSlot("gate", gate);
                module.context().createLocalSlot("probe", ProtosClosureValue.externalClosure(
                        (activation, supplied) -> (long) probes.incrementAndGet()));
                ProtosTask task = domain.createTask(null, completion,
                        current -> ProtosBytecodeTaskExecution.execute(current, target, module));
                completion.attachProducerTask(task, module);
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.SUSPENDED, task.state());
                assertEquals(1, probes.get());
                assertTrue(gate.resolve(new ProtosObjectValue(prelude.contextPrototype()), module));
                assertTrue(domain.dispatchOne());
                assertEquals(ProtosTask.State.COMPLETED, task.state());
                // The program checks the exact trail: no completed key, value or
                // hash is replayed and each later association runs exactly once.
                assertEquals(1, probes.get(), "the suspended hash must not replay");
                assertSame(Boolean.TRUE, task.result().orElseThrow());
                assertFalse(domain.dispatchOne(), "terminal invocation retains no runnable waiter");
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void distinctEachCallSitesSplitBothLayersAndKeepPublishedDefinitions() throws Exception {
        String program = """
                normal: () => {
                    [1].each(...[(n) => { observe(0); n }])
                    17
                }
                fail: () => {
                    [1].each(...[(n) => { observe(1); Error().signal() }])
                    0
                }
                handledFail: () => {
                    Error.handle(() => { fail() }, (error) => { 31 })
                }
                escape: () => {
                    [1].each(...[(n) => { observe(2); ^29 }])
                    0
                }
                0
                """;
        // One retained Source: the engine's parse cache holds Sources weakly, so evaluating
        // the text twice could reparse after a GC and produce a different root in the second
        // Context.
        org.graalvm.polyglot.Source source =
                org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, program, "each.protos").buildLiteral();
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            var declaration = ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_EACH;
            List<Map<Long, BuiltinExecution>> observations = new java.util.ArrayList<>();
            for (Context context : List.of(first, second)) {
                context.eval(source);
                Map<Long, BuiltinExecution> observed = new java.util.HashMap<>();
                observations.add(observed);
                context.enter();
                try {
                    CallTarget published = language(context).builtinRoot(declaration).getCallTarget();
                    CallTarget structuredTarget = ProtosTaskCPrimeEntryExecution
                            .structuredDispatchTargetForEnteredContext(declaration);
                    ProtosLanguageContext.current().embeddedProcessOrNull().selectedModuleContext().orElseThrow()
                            .createLocalSlot("observe", ProtosClosureValue.externalClosure((activation, supplied) -> {
                                assertEquals(1, supplied.size());
                                Long scenario = org.junit.jupiter.api.Assertions.assertInstanceOf(Long.class, supplied.get(0));
                                assertTrue(scenario >= 0 && scenario < 3, "known each scenario");
                                observed.put(scenario, observeBuiltinExecution(published, structuredTarget));
                                return 0L;
                            }));
                } finally {
                    context.leave();
                }
                for (String name : List.of("normal", "fail", "escape")) {
                    ProtosI115SharedEngineInternalExecutionTest.functionRoot(context, name)
                            .getBytecodeNode().setUncachedThreshold(0);
                }
                for (int round = 0; round < 16; round++) {
                    observed.clear();
                    assertEquals(17L, context.getBindings(ProtosLanguage.ID).getMember("normal").execute().asLong());
                    assertEquals(31L, context.getBindings(ProtosLanguage.ID).getMember("handledFail").execute().asLong());
                    assertEquals(29L, context.getBindings(ProtosLanguage.ID).getMember("escape").execute().asLong());
                    assertEquals(3, observed.size(), "all three callbacks must observe execution each round");
                    // Compare physical sites and executed targets within this Context only.
                    for (long scenario = 0; scenario < 3; scenario++) {
                        for (long previous = 0; previous < scenario; previous++) {
                            BuiltinExecution own = observed.get(scenario);
                            BuiltinExecution other = observed.get(previous);
                            assertNotSame(own.outerCall(), other.outerCall());
                            assertNotSame(own.executingBuiltin(), other.executingBuiltin());
                            assertNotSame(own.innerCall(), other.innerCall());
                            assertNotSame(own.executingStructured(), other.executingStructured());
                        }
                    }
                }
            }
            var published = language(first).builtinRoot(declaration).getCallTarget();
            assertSame(published, language(second).builtinRoot(declaration).getCallTarget());
            List<DirectCallNode> outerCalls = new java.util.ArrayList<>();
            List<CallTarget> outerTargets = new java.util.ArrayList<>();
            List<Node> structuredChildren = new java.util.ArrayList<>();
            List<CallTarget> innerTargets = new java.util.ArrayList<>();
            first.enter();
            try {
                var structuredTarget = ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(declaration);
                for (String name : List.of("normal", "fail", "escape")) {
                    var sourceRoot = ProtosI115SharedEngineInternalExecutionTest.functionRoot(first, name);
                    assertSame(sourceRoot, ProtosI115SharedEngineInternalExecutionTest.functionRoot(second, name));
                    BuiltinExecution observed = observations.get(0).get((long) List.of("normal", "fail", "escape").indexOf(name));
                    assertNotNull(observed, "missing runtime observation for " + name);
                    DirectCallNode call = observed.outerCall();
                    assertSame(published, observed.originalBuiltin());
                    assertSame(published, call.getCallTarget(), "identity guards retain the published target");
                    assertSame(observed.executingBuiltin(), observed.effectiveRoot().getCallTarget());
                    assertNotSame(published, observed.executingBuiltin());
                    var effective = observed.effectiveRoot();
                    assertSame(declaration, effective.declarationForTesting());
                    assertSame(language(first), effective.getLanguage(ProtosLanguage.class));
                    assertTrue(effective.shouldAlwaysClone());
                    assertNull(effective.kernelForTesting());
                    Node child = structuredChild(effective);
                    assertNotNull(child);
                    assertDirectStructuredTarget(child, structuredTarget);
                    assertNoInvocationState(child, null);
                    assertNoFieldOfType(ProtosBuiltinCallRootNode.class, ProtosActivation.class,
                            ProtosPrelude.class, ProtosLanguageContext.class, ProtosTask.class,
                            ProtosClosureValue.class, com.guillermomolina.protos.runtime.control.ProtosReturnHome.class);
                    var inner = directCallsTo(child, structuredTarget);
                    assertEquals(1, inner.size());
                    assertSame(observed.innerCall(), inner.get(0));
                    assertSame(structuredTarget, observed.originalStructured());
                    assertNotSame(structuredTarget, observed.executingStructured());
                    for (int index = 0; index < outerCalls.size(); index++) {
                        assertNotSame(outerCalls.get(index), call);
                        assertNotSame(outerTargets.get(index), observed.executingBuiltin());
                        assertNotSame(structuredChildren.get(index), child);
                        for (Node own : descendants(structuredChildren.get(index))) {
                            for (Node other : descendants(child)) {
                                assertNotSame(own, other, "call sites own independent adaptive children");
                            }
                        }
                        assertNotSame(innerTargets.get(index), observed.executingStructured());
                    }
                    outerCalls.add(call);
                    outerTargets.add(observed.executingBuiltin());
                    structuredChildren.add(child);
                    innerTargets.add(observed.executingStructured());
                    assertSame(published, language(first).builtinRoot(declaration).getCallTarget());
                    assertSame(structuredTarget,
                            ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(declaration));
                }
                second.enter();
                try {
                    assertSame(published, language(second).builtinRoot(declaration).getCallTarget());
                    assertSame(structuredTarget,
                            ProtosTaskCPrimeEntryExecution.structuredDispatchTargetForEnteredContext(declaration));
                    for (BuiltinExecution observed : observations.get(1).values()) {
                        assertSame(published, observed.originalBuiltin());
                        assertSame(structuredTarget, observed.originalStructured());
                    }
                } finally {
                    second.leave();
                }
            } finally {
                first.leave();
            }
        }
    }

    private static List<DirectCallNode> directCallsTo(Node node, CallTarget original) {
        return descendants(node).stream().filter(DirectCallNode.class::isInstance)
                .map(DirectCallNode.class::cast).filter(call -> call.getCallTarget() == original).toList();
    }

    /** Identities only: no activation, frame or invocation payload escapes stack inspection. */
    private record BuiltinExecution(
            DirectCallNode outerCall,
            CallTarget originalBuiltin,
            CallTarget executingBuiltin,
            ProtosBuiltinCallRootNode effectiveRoot,
            DirectCallNode innerCall,
            CallTarget originalStructured,
            CallTarget executingStructured) {}

    private static BuiltinExecution observeBuiltinExecution(CallTarget published, CallTarget structuredTarget) {
        CallTarget[] preceding = {null};
        DirectCallNode[] inner = {null};
        CallTarget[] structured = {null};
        CallTarget[] builtin = {null};
        ProtosBuiltinCallRootNode[] effective = {null};
        BuiltinExecution observed = Truffle.getRuntime().iterateFrames(frame -> {
            CallTarget executing = frame.getCallTarget();
            Node edge = frame.getCallNode();
            // Walking outward, this caller's edge invokes the preceding callee.
            if (inner[0] != null) {
                assertTrue(edge instanceof DirectCallNode, "missing outer builtin direct-call edge");
                DirectCallNode outer = (DirectCallNode) edge;
                assertSame(builtin[0], preceding[0], "outer edge must immediately follow the builtin frame");
                assertSame(preceding[0], outer.getCurrentCallTarget(), "outer edge must invoke the observed builtin");
                assertSame(published, outer.getCallTarget(), "outer edge must select the exact published builtin");
                return new BuiltinExecution(outer, published, builtin[0], effective[0],
                        inner[0], structuredTarget, structured[0]);
            }
            if (edge instanceof DirectCallNode direct
                    && direct.getCallTarget() == structuredTarget
                    && direct.getCurrentCallTarget() == preceding[0]) {
                effective[0] = org.junit.jupiter.api.Assertions.assertInstanceOf(
                        ProtosBuiltinCallRootNode.class, ((RootCallTarget) executing).getRootNode(),
                        "inner edge must execute inside a builtin root");
                assertSame(((ProtosBuiltinCallRootNode) ((RootCallTarget) published).getRootNode()).declarationForTesting(),
                        effective[0].declarationForTesting(), "inner edge must belong to the expected declaration");
                inner[0] = direct;
                structured[0] = preceding[0];
                builtin[0] = executing;
            }
            preceding[0] = executing;
            return null;
        });
        assertNotNull(inner[0], "missing inner structured direct-call edge for the exact published target");
        assertNotNull(observed, "missing outer builtin direct-call edge for the observed structured invocation");
        assertNotSame(published, observed.executingBuiltin(), "the executing builtin target must be split");
        assertNotSame(structuredTarget, observed.executingStructured(), "the executing structured target must be split");
        assertSame(((RootCallTarget) published).getRootNode().getLanguage(ProtosLanguage.class),
                observed.effectiveRoot().getLanguage(ProtosLanguage.class));
        assertSame(observed.effectiveRoot().getLanguage(ProtosLanguage.class),
                ((RootCallTarget) observed.executingStructured()).getRootNode().getLanguage(ProtosLanguage.class));
        try {
            Node child = structuredChild(observed.effectiveRoot());
            assertNotNull(child, "observed builtin must have an adopted structured child");
            assertSame(observed.effectiveRoot(), child.getParent());
            assertTrue(descendants(child).stream().anyMatch(node -> node == observed.innerCall()),
                    "observed inner edge must belong to this builtin's structured child");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("cannot inspect the observed builtin's structured child", failure);
        }
        return observed;
    }

    private static ProtosClosureValue standardIfTrue(ProtosPrelude prelude) {
        return (ProtosClosureValue) ProtosValueLookup.readMember(Boolean.TRUE, "ifTrue", prelude).orElseThrow();
    }

    private static Node structuredChild(ProtosBuiltinCallRootNode root) throws ReflectiveOperationException {
        Field child = ProtosBuiltinCallRootNode.class.getDeclaredField("structuredCall");
        child.setAccessible(true);
        return (Node) child.get(root);
    }

    private static List<Node> descendants(Node node) {
        List<Node> nodes = new java.util.ArrayList<>();
        nodes.add(node);
        for (Node child : node.getChildren()) {
            nodes.addAll(descendants(child));
        }
        return nodes;
    }

    private static void assertDirectStructuredTarget(Node node, CallTarget expected) {
        List<DirectCallNode> calls = descendants(node).stream()
                .filter(DirectCallNode.class::isInstance).map(DirectCallNode.class::cast).toList();
        assertFalse(calls.isEmpty(), "structured dispatch adopts a direct-call specialization");
        for (DirectCallNode call : calls) {
            assertSame(expected, call.getCallTarget(), "the original target is declaration-owned");
            assertNotSame(expected, call.getCurrentCallTarget(), "the effective structured target is split");
            assertSame(((com.oracle.truffle.api.RootCallTarget) expected).getRootNode().getLanguage(ProtosLanguage.class),
                    ((com.oracle.truffle.api.RootCallTarget) call.getCurrentCallTarget())
                            .getRootNode().getLanguage(ProtosLanguage.class));
        }
    }

    private static void assertNoInvocationState(Node node, ProtosActivation first) throws IllegalAccessException {
        for (Node child : descendants(node)) {
            // Inspect the dispatch DSL hierarchy, without depending on VM implementation classes.
            if (!(child instanceof ProtosBuiltinCallRootNode.StructuredCallNode)) {
                continue;
            }
            for (Class<?> type = child.getClass(); type != Node.class; type = type.getSuperclass()) {
                assertNoFieldOfType(type, ProtosActivation.class, ProtosClosureValue.class,
                        ProtosPrelude.class, ProtosLanguageContext.class, ProtosObjectValue.class,
                        ProtosTask.class, ProtosNativeClosureBody.class,
                        com.guillermomolina.protos.runtime.control.ProtosReturnHome.class);
                for (Field field : type.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object retained = field.get(child);
                    if (first != null) {
                        assertNotSame(first, retained, field.getName());
                    }
                    assertFalse(retained instanceof ProtosActivation
                            || retained instanceof ProtosPrelude
                            || retained instanceof ProtosLanguageContext
                            || retained instanceof ProtosTask
                            || retained instanceof ProtosClosureValue
                            || retained instanceof com.guillermomolina.protos.runtime.control.ProtosReturnHome);
                    if (retained instanceof Object[] values) {
                        for (Object value : values) {
                            if (first != null) {
                                assertNotSame(first, value, field.getName());
                            }
                            assertFalse(value instanceof ProtosActivation
                                    || value instanceof ProtosPrelude
                                    || value instanceof ProtosLanguageContext
                                    || value instanceof ProtosTask
                                    || value instanceof ProtosClosureValue
                                    || value instanceof com.guillermomolina.protos.runtime.control.ProtosReturnHome);
                        }
                    }
                }
            }
        }
    }

    @Test
    void aliasingAndRebindingKeepTheImplementationIdentity() {
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            ProtosClosureValue add = integerOperation(context, "+");
            ProtosObjectValue holder = new ProtosObjectValue(ProtosObjectValue.rootObject());
            holder.createLocalSlot("alias", add);
            ProtosClosureValue alias = (ProtosClosureValue) holder.readLocalSlot("alias").orElseThrow();
            assertSame(add.builtinDeclarationOrNullForRuntime(), alias.builtinDeclarationOrNullForRuntime());
            assertSame(builtinTarget(context, add), builtinTarget(context, alias));
            ProtosClosureValue rebound = add.bindMethod(holder, holder);
            assertNotSame(add, rebound);
            assertSame(add.builtinDeclarationOrNullForRuntime(), rebound.builtinDeclarationOrNullForRuntime());
            assertSame(add.nativeBodyOrNullForRuntime(), rebound.nativeBodyOrNullForRuntime());
            assertSame(builtinTarget(context, add), builtinTarget(context, rebound));
            assertEquals(7L, context.eval(ProtosLanguage.ID, "3 + 4").asLong());
        }
    }

    @Test
    void builtinRootsAndDeclarationsRetainNoInvocationOrGuestState() throws Exception {
        assertNoFieldOfType(
                ProtosBuiltinCallRootNode.class,
                ProtosNativeClosureBody.class,
                ProtosClosureValue.class,
                ProtosLanguageContext.class,
                ProtosObjectValue.class,
                ProtosPrelude.class);
        for (Class<?> nested : ProtosLanguage.class.getDeclaredClasses()) {
            assertFalse(nested.getSimpleName().equals("BuiltinKey"), "no dynamic builtin key");
        }
        java.util.Set<Integer> indices = new java.util.HashSet<>();
        for (ProtosBuiltinDeclaration declaration : ProtosBuiltinDeclaration.values()) {
            assertTrue(indices.add(declaration.ordinal()), declaration.name());
            assertNotNull(declaration.diagnosticName());
        }
        assertNoFieldOfType(
                ProtosBuiltinDeclaration.class,
                ProtosNativeClosureBody.class,
                ProtosClosureValue.class,
                ProtosLanguageContext.class,
                ProtosObjectValue.class,
                ProtosPrelude.class,
                CallTarget.class,
                Node.class,
                Engine.class);
        // A globally published native Closure never retains an Engine-owned executable.
        assertNoFieldOfType(
                ProtosClosureValue.class,
                CallTarget.class,
                ProtosLanguage.class,
                Engine.class);
        try (Engine engine = Engine.create();
                Context context = builder(engine).build()) {
            context.eval(ProtosLanguage.ID, "0");
            ProtosBuiltinCallRootNode root = (ProtosBuiltinCallRootNode)
                    builtinTarget(context, integerOperation(context, "+")).getRootNode();
            assertSame(
                    integerOperation(context, "+").builtinDeclarationOrNullForRuntime(),
                    root.declarationForTesting());
            assertNull(root.kernelForTesting(), "Integer arithmetic retains its existing compact kernel");
        }
    }

    private static ProtosClosureValue rootOperation(String selector) {
        return (ProtosClosureValue) ProtosObjectValue.rootObject().readLocalSlot(selector).orElseThrow();
    }

    private static ProtosClosureValue integerOperation(Context context, String selector) {
        return preludeOperation(context, ProtosPrelude::integerPrototype, selector);
    }

    private static ProtosClosureValue preludeOperation(
            Context context,
            java.util.function.Function<ProtosPrelude, ProtosObjectValue> owner,
            String selector) {
        ProtosLanguageContext languageContext = languageContext(context);
        context.enter();
        try {
            return (ProtosClosureValue) owner.apply(languageContext.numericFactoryPreludeForRuntime())
                    .readLocalSlot(selector)
                    .orElseThrow();
        } finally {
            context.leave();
        }
    }

    private static com.oracle.truffle.api.RootCallTarget builtinTarget(
            Context context, ProtosClosureValue closure) {
        ProtosLanguageContext languageContext = languageContext(context);
        context.enter();
        try {
            return languageContext.builtinCallTarget(closure);
        } finally {
            context.leave();
        }
    }

    @Test
    void builtinDispatchUsesIndexedRootsAndEffectiveRootGuards() throws Exception {
        Path execution = Path.of("src/main/java/com/guillermomolina/protos/execution");
        String language = java.nio.file.Files.readString(
                execution.resolve("host/embedding/ProtosLanguage.java"));
        int lookup = language.indexOf("RootCallTarget builtinCallTarget(");
        int nextOwner = language.indexOf("ProtosTaskCPrimeEntryExecution.Plan taskCPrimeEntryPlanForRuntime(", lookup);
        assertTrue(lookup >= 0 && nextOwner > lookup, "builtin lookup source region must exist");
        String builtins = language.substring(lookup, nextOwner);
        assertTrue(builtins.contains("builtinRoots[declaration.ordinal()]"),
                "builtin root lookup must index the Language array by declaration ordinal");
        assertTrue(builtins.contains("return builtinRoot(declaration).getCallTarget();"),
                "builtin target must come from the declaration-indexed root");
        for (String forbidden : List.of("computeIfAbsent", "new BuiltinKey", "getClass()",
                "@TruffleBoundary", "Map<")) {
            assertFalse(builtins.contains(forbidden), "indexed builtin lookup must not contain " + forbidden);
        }
        String dispatcher = java.nio.file.Files.readString(
                execution.resolve("bytecode/activation/ProtosFunctionCallDispatchers.java"));
        assertTrue(dispatcher.contains("builtinRoot(cachedLanguage, closure) == cachedRoot"), "builtin PIC must guard the effective root identity");
        assertTrue(dispatcher.contains("createBuiltinDirectCallNode(cachedRoot.getCallTarget())"), "builtin PIC must directly call the guarded root");
        assertTrue(dispatcher.contains("language.builtinRoot(closure.builtinDeclarationOrNullForRuntime())"), "effective root must resolve through the closure declaration");
        assertTrue(dispatcher.contains("@Megamorphic"), "builtin dispatch must retain its megamorphic specialization");
        assertTrue(dispatcher.contains("FunctionIndirectInvokeNode"), "megamorphic dispatch must retain indirect invocation");
        assertFalse(dispatcher.contains("implementationOf("), "dynamic body-class identity must be absent");
        assertFalse(dispatcher.contains("nativeNameOrNullForRuntime"), "textual builtin identity must be absent");
    }

    @Test
    void executableCachesAreLanguageOwnedAndKeyedByInertState() {
        assertNoFieldOfType(
                ProtosLanguage.class, ProtosLanguageContext.class, TruffleLanguage.Env.class);
        assertNoFieldOfType(
                ProtosLanguageContext.class,
                ProtosClosureExecutionPlan.class,
                com.oracle.truffle.api.RootCallTarget.class,
                ProtosTaskCPrimeEntryExecution.Plan.class,
                ProtosActorBootstrapCPrimeExecution.Plan.class,
                ProtosTextWriterCPrimeExecution.Plan.class,
                ProtosTextReaderCPrimeExecution.Plan.class,
                ProtosBufferedByteReaderCPrimeExecution.Plan.class,
                ProtosBufferedByteWriterCPrimeExecution.Plan.class,
                ProtosIoReleaseCPrimeExecution.Plan.class);
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosLanguageContext firstContext = languageContext(first);
            ProtosLanguageContext secondContext = languageContext(second);
            first.enter();
            try {
                assertSame(
                        firstContext.taskCPrimeEntryPlanForRuntime(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_EACH),
                        secondContext.taskCPrimeEntryPlanForRuntime(ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_EACH));
                assertSame(
                        firstContext.ioReleaseCPrimePlanForRuntime(),
                        secondContext.ioReleaseCPrimePlanForRuntime());
            } finally {
                first.leave();
            }
        }
    }

    @Test
    void concurrentInvocationsOfOneSharedExecutableKeepIndependentState() throws Exception {
        ExecutorService carriers = Executors.newFixedThreadPool(2);
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, PROGRAM);
            second.eval(ProtosLanguage.ID, PROGRAM);
            Future<Long> firstRun = carriers.submit(() -> repeatBump(first, 100));
            Future<Long> secondRun = carriers.submit(() -> repeatBump(second, 100));
            assertEquals(110L, firstRun.get(8, TimeUnit.SECONDS));
            assertEquals(110L, secondRun.get(8, TimeUnit.SECONDS));
        } finally {
            carriers.shutdownNow();
        }
    }

    private static long repeatBump(Context context, int times) {
        long last = 0;
        for (int index = 0; index < times; index++) {
            last = bump(context, 1);
        }
        return last;
    }

    @Test
    void closingOneCompatibleContextLeavesTheOtherExecuting() {
        try (Engine engine = Engine.create();
                Context survivor = builder(engine).build()) {
            Context closing = builder(engine).build();
            closing.eval(ProtosLanguage.ID, PROGRAM);
            survivor.eval(ProtosLanguage.ID, PROGRAM);
            assertEquals(11, bump(closing, 1));
            closing.close();
            for (int round = 1; round <= 10; round++) {
                assertEquals(10 + round, bump(survivor, 1));
            }
            assertFalse(survivor.getBindings(ProtosLanguage.ID).getMember("checks").isNull());
        }
    }

    @Test
    void ownerFreeSelectionsValidateTheActualChainAndRetainNoOwner() {
        ProtosObjectValue parent = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue value = new ProtosObjectValue(ProtosObjectValue.rootObject());
        parent.createLocalSlot("member", value);
        ProtosObjectValue first = new ProtosObjectValue(parent);
        ProtosObjectValue second = new ProtosObjectValue(parent);
        com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection shared =
                com.guillermomolina.protos.runtime.ProtosValueLookup
                        .selectInheritedStructural(first, "member")
                        .withoutOwners();
        assertTrue(shared.isOwnerFree());
        assertSame(parent, shared.liveInheritedHomeOrNull(first));
        assertSame(parent, shared.liveInheritedHomeOrNull(second));
        assertSame(value, shared.readFrom(parent));
        assertThrows(Throwable.class, shared::home, "owner-free selections answer no chain query");

        // A nearer shadowing slot changes the examined Shape: the shared facts no longer match.
        second.createLocalSlot("unrelated", value);
        ProtosObjectValue shadowingParent = new ProtosObjectValue(ProtosObjectValue.rootObject());
        shadowingParent.createLocalSlot("other", value);
        assertNull(shared.liveInheritedHomeOrNull(new ProtosObjectValue(shadowingParent)));
    }

    private static final int[] CHAIN_LENGTHS = {1, 31, 32, 33, 200};

    /* A delegation chain of {@code length} objects whose farthest object owns "member". */
    private static ProtosObjectValue[] chain(int length, Object member) {
        ProtosObjectValue[] chain = new ProtosObjectValue[length];
        ProtosObjectValue parent = ProtosObjectValue.rootObject();
        for (int index = length - 1; index >= 0; index--) {
            chain[index] = new ProtosObjectValue(parent);
            parent = chain[index];
        }
        chain[length - 1].createLocalSlot("member", member);
        return chain;
    }

    @Test
    void structuralUnrollingRequiresPartialEvaluationConstants()
            throws Exception {
        String source = java.nio.file.Files.readString(Path.of(
                "src/main/java/com/guillermomolina/protos/"
                        + "runtime/ProtosValueLookup.java"));

        String[][] methods = {
            {
                "public ProtosObjectValue liveHomeOrNull(Object origin) {",
                "private ProtosObjectValue liveHomeOrNullUnrolled(Object origin) {",
                "shapes"
            },
            {
                "public boolean isValid() {",
                "private boolean isValidUnrolled() {",
                "chain"
            },
            {
                "public boolean allOwnersFrozen() {",
                "private boolean allOwnersFrozenUnrolled() {",
                "chain"
            }
        };

        for (String[] method : methods) {
            int start = source.indexOf(method[0]);
            assertTrue(start >= 0, method[0]);

            int end = source.indexOf("\n        }", start);
            assertTrue(end > start, method[0]);

            String admission = source.substring(start, end);

            assertTrue(admission.contains(
                    "CompilerDirectives.isPartialEvaluationConstant(shapes)"),
                    method[0]);

            assertTrue(admission.contains(
                    "CompilerDirectives.isPartialEvaluationConstant("
                            + method[2] + ".length)"),
                    method[0]);

            assertTrue(admission.contains(
                    method[2] + ".length < MAX_UNROLLED_CHAIN_LENGTH"),
                    method[0]);

            if (method[2].equals("chain")) {
                assertTrue(admission.contains(
                        "CompilerDirectives.isPartialEvaluationConstant(chain)"),
                        method[0]);
            }

            assertTrue(source.contains(
                    "@ExplodeLoop\n        " + method[1]),
                    method[1]);

            int unrolledStart = source.indexOf(method[1]);
            assertTrue(unrolledStart >= 0, method[1]);

            int unrolledEnd =
                    source.indexOf("\n        }", unrolledStart);
            assertTrue(unrolledEnd > unrolledStart, method[1]);

            String unrolled =
                    source.substring(unrolledStart, unrolledEnd);

            assertTrue(unrolled.contains(
                    "CompilerAsserts.partialEvaluationConstant(shapes)"),
                    method[1]);

            assertTrue(unrolled.contains(
                    "CompilerAsserts.partialEvaluationConstant(length)"),
                    method[1]);

            assertTrue(unrolled.contains("index < length"),
                    method[1]);
        }
    }

    @Test
    void structuralSelectionRevalidatesAfterFreeze() {
        for (int length : CHAIN_LENGTHS) {
            ProtosObjectValue[] owners = chain(length, "member");

            var before =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(owners[0], "member");

            assertNotNull(before);
            assertTrue(before.isValid());
            assertFalse(before.allOwnersFrozen());

            for (ProtosObjectValue owner : owners) {
                owner.freeze();
            }

            assertFalse(before.isValid(),
                    "freezing changes the captured Shapes");

            assertFalse(before.allOwnersFrozen(),
                    "obsolete mutable Shapes cannot prove frozen ownership");

            var after =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(owners[0], "member");

            assertNotNull(after);
            assertTrue(after.isValid());
            assertTrue(after.allOwnersFrozen());
            assertSame(owners[length - 1], after.home());
            assertEquals("member", after.read());

            var shared = after.withoutOwners();

            assertSame(owners[length - 1],
                    shared.liveHomeOrNull(owners[0]));
        }
    }

    @Test
    void structuralSelectionHasNoDepthLimitAroundTheUnrollingBound() {
        for (int length : CHAIN_LENGTHS) {
            Object firstValue = "first-" + length;
            Object secondValue = "second-" + length;
            ProtosObjectValue[] first = chain(length, firstValue);
            ProtosObjectValue[] second = chain(length, secondValue);
            com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection selection =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(first[0], "member");
            assertNotNull(selection, "length " + length);
            assertSame(first[length - 1], selection.home(), "length " + length);
            // Owner-bearing validation never rejects a valid chain because of its length.
            assertTrue(selection.isValid(), "length " + length);
            assertFalse(selection.allOwnersFrozen(), "mutable chain, length " + length);
            ProtosObjectValue[] frozen = chain(length, "frozen-" + length);
            for (ProtosObjectValue object : frozen) {
                object.freeze();
            }
            com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection frozenSelection =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(frozen[0], "member");
            assertTrue(frozenSelection.isValid(), "frozen, length " + length);
            assertTrue(frozenSelection.allOwnersFrozen(), "frozen, length " + length);
            assertSame(frozen[length - 1], frozenSelection.home());
            assertEquals("frozen-" + length, frozenSelection.read());
            com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection shared =
                    selection.withoutOwners();
            // Equal Shapes, different owners: each live chain answers its own owner and value.
            assertSame(first[length - 1], shared.liveHomeOrNull(first[0]), "length " + length);
            assertSame(second[length - 1], shared.liveHomeOrNull(second[0]), "length " + length);
            assertSame(firstValue, shared.readFrom(shared.liveHomeOrNull(first[0])));
            assertSame(secondValue, shared.readFrom(shared.liveHomeOrNull(second[0])));
            // A rewritten value is read from the current owner.
            first[length - 1].assignLocalSlot("member", "rewritten");
            assertEquals("rewritten", shared.readFrom(shared.liveHomeOrNull(first[0])));
            // A nearer slot changes an examined Shape anywhere in the chain.
            if (length > 1) {
                second[length / 2].createLocalSlot("unrelated", secondValue);
                assertNull(shared.liveHomeOrNull(second[0]), "length " + length);
            }
            // Removal is observed; a recreated slot is selected again from the actual chain.
            first[length - 1].removeLocalSlot("member");
            assertNull(shared.liveHomeOrNull(first[0]), "length " + length);
            assertFalse(selection.isValid(), "removal changes the owner Shape, length " + length);
            first[length - 1].createLocalSlot("member", "recreated");
            com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection recreated =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(first[0], "member").withoutOwners();
            assertEquals("recreated", recreated.readFrom(recreated.liveHomeOrNull(first[0])));
            com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection reselected =
                    com.guillermomolina.protos.runtime.ProtosValueLookup
                            .selectStructural(first[0], "member");
            assertTrue(reselected.isValid(), "length " + length);
            assertSame(first[length - 1], reselected.home());
            assertEquals("recreated", reselected.read());
            if (length > 1) {
                // A Shape change of an intermediate object invalidates the owner-bearing form.
                first[length / 2].createLocalSlot("unrelated", firstValue);
                assertFalse(reselected.isValid(), "length " + length);
            }
            // A shorter or longer actual chain never matches the observed Shapes.
            assertNull(shared.liveHomeOrNull(chain(length + 1, firstValue)[0]), "length " + length);
        }
    }

    @Test
    void sharedLongDelegationChainsSelectEachContextsOwnersAndValues() {
        StringBuilder program = new StringBuilder(
                "probe: (o) => { o.member }\nsetMember: (o, v) => { o.member = v }\n");
        for (int length : CHAIN_LENGTHS) {
            program.append("c").append(length).append("_0: { member: ").append(length).append(" }\n");
            for (int index = 1; index < length; index++) {
                program.append("c").append(length).append('_').append(index)
                        .append(": c").append(length).append('_').append(index - 1)
                        .append(" { pad: ").append(index).append(" }\n");
            }
        }
        program.append("0\n");
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, program.toString());
            second.eval(ProtosLanguage.ID, program.toString());
            for (int length : CHAIN_LENGTHS) {
                String deepest = "c" + length + "_" + (length - 1);
                setMember(second, "c" + length + "_0", length * 10L);
                for (int round = 0; round < 12; round++) {
                    assertEquals(length, probe(first, deepest), "first, length " + length);
                    assertEquals(length * 10L, probe(second, deepest), "second, length " + length);
                }
                setMember(first, "c" + length + "_0", 7L);
                assertEquals(7L, probe(first, deepest), "redefined, length " + length);
                assertEquals(length * 10L, probe(second, deepest), "isolated, length " + length);
            }
        }
    }

    private static void setMember(Context context, String object, long value) {
        org.graalvm.polyglot.Value bindings = context.getBindings(ProtosLanguage.ID);
        bindings.getMember("setMember").execute(bindings.getMember(object), value);
    }

    private static long probe(Context context, String object) {
        org.graalvm.polyglot.Value bindings = context.getBindings(ProtosLanguage.ID);
        return bindings.getMember("probe").execute(bindings.getMember(object)).asLong();
    }

    /** Storage and lexical selection over the same physical roots with Context-local values. */
    private static final String STORAGE =
            """
            g: 1
            readGlobal: () => { g }
            writeGlobal: (v) => {
                g = v
                g
            }
            shadow: () => {
                g: 500
                g
            }
            first: { value: 1 }
            second: { value: 2 }
            target: first
            retarget: () => {
                target.value = (() => {
                    target = second
                    9
                })()
                (first.value * 10) + second.value
            }
            frozen: { k: 3 }
            frozen.freeze()
            readFrozen: () => { frozen.k }
            holder: {
                base: 40
                describe: () => { this.base + g }
            }
            describeHolder: () => { holder.describe() }
            Proto: {
                tag: 1
                who: () => [this, this.tag]
            }
            child: Proto()
            child.tag: 7
            inherited: () => {
                pair: child.who()
                (pair[0] === child) && (pair[1] == 7)
            }
            capture: (n) => { () => { n + g } }
            capturedValue: (n) => { capture(n)() }
            0
            """;

    @Test
    void sharedStorageRootsUseEachContextsActualOwnersAndValues() {
        org.graalvm.polyglot.Source program =
                org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, STORAGE, "storage.protos").buildLiteral();
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(program);
            second.eval(program);
            // Equal Shapes, different values: each Context reads its own module binding.
            second.getBindings(ProtosLanguage.ID).getMember("writeGlobal").execute(2);
            long expectedFirst = 1;
            for (int round = 0; round < 8; round++) {
                assertEquals(expectedFirst, first.getBindings(ProtosLanguage.ID).getMember("readGlobal").execute().asLong());
                assertEquals(2, second.getBindings(ProtosLanguage.ID).getMember("readGlobal").execute().asLong());
                // Same-Shape reassignment is observed by the next read.
                assertEquals(round + 10, first.getBindings(ProtosLanguage.ID).getMember("writeGlobal").execute(round + 10).asLong());
                expectedFirst = round + 10;
                assertEquals(expectedFirst, first.getBindings(ProtosLanguage.ID).getMember("readGlobal").execute().asLong());
                assertEquals(2, second.getBindings(ProtosLanguage.ID).getMember("readGlobal").execute().asLong());
                // The nearer local slot shadows the module binding.
                assertEquals(500, first.getBindings(ProtosLanguage.ID).getMember("shadow").execute().asLong());
                assertEquals(3, second.getBindings(ProtosLanguage.ID).getMember("readFrozen").execute().asLong());
                // The receiver's actual owner and this Context's globals.
                assertEquals(40 + round + 10, first.getBindings(ProtosLanguage.ID).getMember("describeHolder").execute().asLong());
                assertEquals(42, second.getBindings(ProtosLanguage.ID).getMember("describeHolder").execute().asLong());
                assertEquals(7 + 2, second.getBindings(ProtosLanguage.ID).getMember("capturedValue").execute(7).asLong());
                // An inherited method: the actual receiver, selected from its own prototype.
                assertTrue(first.getBindings(ProtosLanguage.ID).getMember("inherited").execute().asBoolean());
                assertTrue(second.getBindings(ProtosLanguage.ID).getMember("inherited").execute().asBoolean());
            }
            // Separate prototypes and receivers per Context, one physical executable.
            assertSame(
                    ProtosI115SharedEngineInternalExecutionTest.functionRoot(first, "inherited"),
                    ProtosI115SharedEngineInternalExecutionTest.functionRoot(second, "inherited"));
            // The assignment destination is the receiver evaluated before the right-hand side.
            assertEquals(92, first.getBindings(ProtosLanguage.ID).getMember("retarget").execute().asLong());
            assertEquals(92, second.getBindings(ProtosLanguage.ID).getMember("retarget").execute().asLong());
        }
    }

    /** Many Closures of one template (one physical target) through one call site. */
    private static final String DISPATCH =
            """
            offset: 0
            setOffset: (value) => { offset = value }
            maker: (n) => {
                (x) => { x + n + offset }
            }
            fns: [maker(10), maker(20), maker(30), maker(40), maker(50), maker(60), maker(70), maker(80)]
            probe: (f, x) => {
                [1, 2, 3].each((v) => {
                    (v == x).ifTrue(() => { ^f(v) })
                })
                0
            }
            0
            """;

    @Test
    void closuresOfOneSharedTemplateKeepActualCapturesAndReturnHomes() {
        org.graalvm.polyglot.Source program =
                org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, DISPATCH, "dispatch.protos").buildLiteral();
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(program);
            second.eval(program);
            second.getBindings(ProtosLanguage.ID).getMember("setOffset").execute(1000);
            for (int round = 0; round < 4; round++) {
                for (int index = 0; index < 8; index++) {
                    long n = 10L * (index + 1);
                    String call = "probe(fns[" + index + "], 2)";
                    assertEquals(2 + n, first.getBindings(ProtosLanguage.ID).getMember("probe").execute(
                            first.getBindings(ProtosLanguage.ID).getMember("fns").getArrayElement(index), 2).asLong(), call);
                    assertEquals(2 + n + 1000, second.getBindings(ProtosLanguage.ID).getMember("probe").execute(
                            second.getBindings(ProtosLanguage.ID).getMember("fns").getArrayElement(index), 2).asLong(), call);
                    // No match: the ReturnHome is never used and the body answers normally.
                    assertEquals(0, second.getBindings(ProtosLanguage.ID).getMember("probe").execute(
                            second.getBindings(ProtosLanguage.ID).getMember("fns").getArrayElement(index), 9).asLong());
                }
            }
        }
    }

    @Test
    void standardEncodingResultsBelongToEachInstallationsBytesPrototype() {
        String program = """
                encodeAb: () => { Encoding.UTF8.encode("ab") }
                checkParent: () => { encodeAb().parent() === expectedBytes }
                checkSize: () => { encodeAb().size() == 2 }
                checkFirstOctet: () => { encodeAb()[0] == 97 }
                checkSecondOctet: () => { encodeAb()[1] == 98 }
                checkFreshness: () => { encodeAb() !== encodeAb() }
                0
                """;
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            assertSame(language(first), language(second));
            first.eval(ProtosLanguage.ID, program);
            second.eval(ProtosLanguage.ID, program);
            for (Context context : List.of(first, second)) {
                context.enter();
                try {
                    // Bytes is standardized without being a required Core-prelude binding.
                    ProtosLanguageContext.current().embeddedProcessOrNull()
                            .selectedModuleContext().orElseThrow()
                            .createLocalSlot("expectedBytes", bytesPrototype(context));
                } finally {
                    context.leave();
                }
            }
            for (int round = 0; round < 8; round++) {
                for (Context context : List.of(first, second)) {
                    for (String check : List.of("checkParent", "checkSize", "checkFirstOctet",
                            "checkSecondOctet", "checkFreshness")) {
                        assertTrue(org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                                () -> context.getBindings(ProtosLanguage.ID).getMember(check).execute(),
                                check).asBoolean(), check);
                    }
                }
            }
            ProtosClosureValue firstEncode =
                    preludeOperation(first, ProtosPrelude::encodingPrototype, "encode");
            ProtosClosureValue secondEncode =
                    preludeOperation(second, ProtosPrelude::encodingPrototype, "encode");
            ProtosClosureValue firstDecode =
                    preludeOperation(first, ProtosPrelude::encodingPrototype, "decode");
            com.oracle.truffle.api.RootCallTarget encodeTarget = builtinTarget(first, firstEncode);
            assertSame(encodeTarget, builtinTarget(second, secondEncode));
            assertNotSame(encodeTarget, builtinTarget(first, firstDecode));
            assertSame(
                    ProtosBuiltinDeclaration.STANDARD_ENCODING_PROTOCOL_ENCODE,
                    ((ProtosBuiltinCallRootNode) encodeTarget.getRootNode()).declarationForTesting());
            // Distinct installations: each result's parent is its own Context's Bytes prototype.
            assertNotSame(bytesPrototype(first), bytesPrototype(second));
            assertNoFieldOfType(
                    ProtosBuiltinCallRootNode.class,
                    ProtosObjectValue.class,
                    com.guillermomolina.protos.runtime.ProtosPrelude.class);
        }
    }

    @Test
    void allSevenCPrimePlansAreSharedAndRetainNoInvocationState() {
        Class<?>[] forbidden = {
            ProtosLanguageContext.class,
            ProtosObjectValue.class,
            ProtosClosureValue.class,
            com.guillermomolina.protos.runtime.ProtosPrelude.class,
            com.guillermomolina.protos.runtime.ProtosActivation.class
        };
        for (Class<?> plan : List.of(
                ProtosTaskCPrimeEntryExecution.Plan.class,
                ProtosActorBootstrapCPrimeExecution.Plan.class,
                ProtosTextWriterCPrimeExecution.Plan.class,
                ProtosTextReaderCPrimeExecution.Plan.class,
                ProtosBufferedByteReaderCPrimeExecution.Plan.class,
                ProtosBufferedByteWriterCPrimeExecution.Plan.class,
                ProtosIoReleaseCPrimeExecution.Plan.class)) {
            assertNoFieldOfType(plan, forbidden);
        }
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            ProtosLanguageContext a = languageContext(first);
            ProtosLanguageContext b = languageContext(second);
            first.enter();
            try {
                var declarations =
                        ProtosTaskCPrimeEntryExecution.structuredDeclarations();
                assertEquals(31, declarations.size());

                var targets = new java.util.HashSet<>();
                for (ProtosBuiltinDeclaration declaration : declarations) {
                    var firstPlan = a.taskCPrimeEntryPlanForRuntime(declaration);
                    var secondPlan = b.taskCPrimeEntryPlanForRuntime(declaration);

                    assertSame(firstPlan, secondPlan, declaration.name());
                    assertTrue(targets.add(firstPlan.target()),
                            "Distinct declarations must own distinct targets: " + declaration);
                }
                assertEquals(31, targets.size());
                assertSame(a.actorBootstrapCPrimePlanForRuntime(), b.actorBootstrapCPrimePlanForRuntime());
                assertSame(a.textWriterCPrimePlanForRuntime(), b.textWriterCPrimePlanForRuntime());
                assertSame(a.textReaderCPrimePlanForRuntime(), b.textReaderCPrimePlanForRuntime());
                assertSame(a.bufferedByteReaderCPrimePlanForRuntime(),
                        b.bufferedByteReaderCPrimePlanForRuntime());
                assertSame(a.bufferedByteWriterCPrimePlanForRuntime(),
                        b.bufferedByteWriterCPrimePlanForRuntime());
                assertSame(a.ioReleaseCPrimePlanForRuntime(), b.ioReleaseCPrimePlanForRuntime());
            } finally {
                first.leave();
            }
        }
    }

    @Test
    void importTargetsAndTemplateProjectionsRecordTheirActualLoweringPhase() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            // Evaluating guest code completes Core bootstrap, which publishes the standard Object.
            first.eval(ProtosLanguage.ID, "0");
            ProtosLanguageContext languageContext = languageContext(first);
            languageContext(second);
            ProtosLanguage language = languageContext.languageForTesting();
            first.enter();
            try {
                boolean published = ProtosObjectValue.rootObject().isFrozen();
                CallTarget target = cached(language, languageContext,
                        source("1\n", "phase.protos", "protos-test:/phase"), new AtomicInteger());
                ProtosBytecodeRootNode root = (ProtosBytecodeRootNode)
                        ((com.oracle.truffle.api.RootCallTarget) target).getRootNode();
                assertEquals(published, root.loweredAfterStandardPublication());
                assertTrue(root.admissibleForCurrentStandardPublication());

                // A published Object Closure keeps only its inert template; its execution uses
                // this language's projection lowered for the current phase.
                ProtosClosureValue method = (ProtosClosureValue)
                        ProtosObjectValue.rootObject().readLocalSlot("match").orElseThrow();
                ProtosClosureExecutionPlan projected =
                        language.executionPlanForTemplate(method.executionTemplateOrNullForRuntime());
                assertEquals(published, projected.loweredAfterStandardPublication());
                assertSame(projected,
                        language.executionPlanForTemplate(method.executionTemplateOrNullForRuntime()));
            } finally {
                first.leave();
            }
        }
    }

    @Test
    void cancellingOneCompatibleContextLeavesTheOtherExecuting() throws Exception {
        ExecutorService carrier = Executors.newSingleThreadExecutor();
        try (Engine engine = Engine.create();
                Context survivor = builder(engine).build()) {
            Context cancelled = builder(engine).build();
            try {
                cancelled.eval(ProtosLanguage.ID, PROGRAM);
                cancelled.eval(org.graalvm.polyglot.Source.newBuilder(
                        ProtosLanguage.ID, """
                        spin: () => {
                            Range(0, 9223372036854775807).each((i) => { i })
                        }
                        0
                        """, "spin.protos").buildLiteral());
                var spin = cancelled.getBindings(ProtosLanguage.ID).getMember("spin");
                survivor.eval(ProtosLanguage.ID, PROGRAM);
                java.util.concurrent.CountDownLatch looping = new java.util.concurrent.CountDownLatch(1);
                try (org.graalvm.polyglot.management.ExecutionListener listener =
                        org.graalvm.polyglot.management.ExecutionListener.newBuilder().roots(true)
                                // Parsing finished before attachment; observe entry into spin's body.
                                .sourceFilter(candidate -> candidate.getName().equals("spin.protos"))
                                .onEnter(event -> looping.countDown())
                                .attach(engine)) {
                    Future<?> run = carrier.submit(() -> spin.execute());
                    assertTrue(looping.await(5, TimeUnit.SECONDS), "the cancelled Context is executing");
                    cancelled.close(true);
                    java.util.concurrent.ExecutionException failure = assertThrows(
                            java.util.concurrent.ExecutionException.class,
                            () -> run.get(5, TimeUnit.SECONDS));
                    assertTrue(failure.getCause() instanceof org.graalvm.polyglot.PolyglotException cancel
                            && cancel.isCancelled(), () -> String.valueOf(failure.getCause()));
                }
                for (int round = 1; round <= 10; round++) {
                    assertEquals(10 + round, bump(survivor, 1), "the survivor keeps its own state");
                }
            } finally {
                cancelled.close(true);
            }
        } finally {
            carrier.shutdownNow();
            assertTrue(carrier.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void sharedCollectionFactoryProofUsesTheActualPreludeIdentity() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");

            ProtosPrelude firstPrelude =
                    languageContext(first).numericFactoryPreludeForRuntime();
            ProtosPrelude secondPrelude =
                    languageContext(second).numericFactoryPreludeForRuntime();

            assertNotSame(firstPrelude, secondPrelude);

            for (boolean map : new boolean[] {false, true}) {
                ProtosObjectValue firstPrototype = map
                        ? firstPrelude.mapPrototype()
                        : firstPrelude.arrayPrototype();

                ProtosObjectValue secondPrototype = map
                        ? secondPrelude.mapPrototype()
                        : secondPrelude.arrayPrototype();

                assertNotSame(firstPrototype, secondPrototype);

                var proof = ProtosBytecodeRootNode.MakeArray
                        .sharedFactoryProof(firstPrototype, firstPrelude, map);

                assertNotNull(proof);

                assertTrue(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, firstPrototype, firstPrelude));

                assertTrue(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, secondPrototype, secondPrelude));

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, firstPrototype, secondPrelude));

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, secondPrototype, firstPrelude));

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, firstPrototype, null));

                ProtosObjectValue firstDerived =
                        new ProtosObjectValue(firstPrototype);
                firstDerived.freeze();

                ProtosObjectValue secondDerived =
                        new ProtosObjectValue(secondPrototype);
                secondDerived.freeze();

                var derivedProof = ProtosBytecodeRootNode.MakeArray
                        .sharedFactoryProof(firstDerived, firstPrelude, map);

                assertNotNull(derivedProof);

                assertTrue(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        derivedProof, firstDerived, firstPrelude));

                assertTrue(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        derivedProof, secondDerived, secondPrelude));

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        derivedProof, firstDerived, secondPrelude));

                ProtosObjectValue overridden =
                        new ProtosObjectValue(firstPrototype);

                overridden.createLocalSlot(
                        "call",
                        ProtosObjectValue.rootObject()
                                .readLocalSlot("call").orElseThrow());

                overridden.freeze();

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        derivedProof, overridden, firstPrelude));

                ProtosObjectValue bindings =
                        new ProtosObjectValue(firstPrelude.contextPrototype());

                bindings.createLocalSlot(
                        "Context", firstPrelude.contextPrototype());

                bindings.createLocalSlot(
                        "Error", firstPrelude.errorPrototype());

                // Map has an invalid binding; Array is absent.
                bindings.createLocalSlot("Map", 1L);
                bindings.freeze();

                ProtosPrelude reduced =
                        new ProtosPrelude(
                                bindings, firstPrelude.contextPrototype());

                assertFalse(ProtosBytecodeRootNode.MakeArray.liveStandardFactory(
                        proof, firstPrototype, reduced));

                assertFalse(reduced.isArrayPrototypeForRuntime(firstPrototype));
                assertFalse(reduced.isMapPrototypeForRuntime(firstPrototype));

                assertFalse(reduced.isArrayPrototypeForRuntime(null));
                assertFalse(reduced.isMapPrototypeForRuntime(null));
            }
        }
    }

    @Test
    void sharedSpecializationProofsRetainOnlyOwnerFreeFacts() throws Exception {
        for (Class<?> proof : List.of(
                ProtosBytecodeRootNode.MakeRange.SharedConstructionProof.class,
                ProtosBytecodeRootNode.AdmitsStandardLongMatch.SharedLongMatchProof.class,
                ProtosBytecodeRootNode.AdmitsDirectLongCaseOf.SharedTableProof.class,
                ProtosBytecodeRootNode.AdmitsStandardCaseAny.SharedAnyProof.class,
                ProtosBytecodeRootNode.MakeArray.SharedFactoryProof.class,
                ProtosNumericSelectionNode.SourceBackedProof.class)) {
            assertNoFieldOfType(
                    proof,
                    ProtosObjectValue.class,
                    ProtosClosureValue.class,
                    com.guillermomolina.protos.runtime.ProtosPrelude.class,
                    ProtosLanguageContext.class,
                    TruffleLanguage.class,
                    com.oracle.truffle.api.frame.Frame.class);
        }
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, PROGRAM);
            languageContext(second);
            first.enter();
            try {
                com.guillermomolina.protos.runtime.ProtosPrelude prelude =
                        languageContext(first).numericFactoryPreludeForRuntime();
                ProtosObjectValue bindings = prelude.bindings();
                ProtosObjectValue range = (ProtosObjectValue) bindings.readLocalSlot("Range").orElseThrow();
                ProtosObjectValue map = (ProtosObjectValue) bindings.readLocalSlot("Map").orElseThrow();
                ProtosObjectValue any = (ProtosObjectValue) bindings.readLocalSlot("Any").orElseThrow();
                List<Object> proofs = List.of(
                        ProtosBytecodeRootNode.MakeRange.sharedConstructionProof(range, prelude),
                        ProtosBytecodeRootNode.AdmitsStandardLongMatch.sharedLongMatch(prelude),
                        ProtosBytecodeRootNode.AdmitsDirectLongCaseOf.sharedTable(map, prelude, true),
                        ProtosBytecodeRootNode.AdmitsStandardCaseAny.sharedAny(any, prelude),
                        ProtosNumericSelectionNode.sourceBackedProof(prelude, "negated", "SmallInteger"),
                        ProtosNumericSelectionNode.sourceBackedProof(prelude, "%", "SmallInteger"));
                for (Object proof : proofs) {
                    assertNotNull(proof, "the standard Core installation admits every shared proof");
                    assertOwnerFree(proof);
                }
                com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection admitted =
                        com.guillermomolina.protos.runtime.ProtosValueLookup.selectStructural(range, "construct");
                assertTrue(ProtosBytecodeRootNode.PrepareRangeIteration
                        .sharedRecognizes(admitted, prelude).isOwnerFree());
                assertTrue(ProtosBytecodeRootNode.PrepareRangeIteration
                        .sharedBinding(admitted, prelude, "Range").isOwnerFree());
            } finally {
                first.leave();
            }
        }
    }

    private static ProtosObjectValue bytesPrototype(Context context) {
        ProtosLanguageContext languageContext = languageContext(context);
        context.enter();
        try {
            return languageContext.numericFactoryPreludeForRuntime().bytesPrototypeForRuntime();
        } finally {
            context.leave();
        }
    }

    @Test
    void sharedInheritedInvocationUsesTheActualMethodHome() {
        org.graalvm.polyglot.Source source = org.graalvm.polyglot.Source.newBuilder(
                ProtosLanguage.ID, "invokeInherited: (child) => { child.observe() }\n0",
                "actual-method-home.protos").buildLiteral();
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            AtomicInteger[] observations = {new AtomicInteger(), new AtomicInteger()};
            ProtosObjectValue[] prototypes = new ProtosObjectValue[2];
            ProtosObjectValue[] children = new ProtosObjectValue[2];
            int index = 0;
            for (Context context : List.of(first, second)) {
                context.eval(source);
                context.enter();
                try {
                    int installation = index++;
                    ProtosObjectValue prototype = new ProtosObjectValue(ProtosObjectValue.rootObject());
                    ProtosObjectValue child = new ProtosObjectValue(prototype);
                    prototypes[installation] = prototype;
                    children[installation] = child;
                    prototype.createLocalSlot("observe", ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                assertTrue(supplied.isEmpty());
                                assertSame(child, activation.receiver());
                                assertSame(prototype, activation.methodHome().orElseThrow());
                                assertNotSame(activation.receiver(), activation.methodHome().orElseThrow());
                                observations[installation].incrementAndGet();
                                return 701L + installation;
                            }));
                    ProtosLanguageContext.current().embeddedProcessOrNull()
                            .selectedModuleContext().orElseThrow().createLocalSlot("child", child);
                } finally {
                    context.leave();
                }
            }
            assertNotSame(prototypes[0], prototypes[1]);
            assertNotSame(children[0], children[1]);
            assertSame(ProtosI115SharedEngineInternalExecutionTest.functionRoot(first, "invokeInherited"),
                    ProtosI115SharedEngineInternalExecutionTest.functionRoot(second, "invokeInherited"));
            for (int round = 0; round < 4; round++) {
                assertEquals(701L, first.getBindings(ProtosLanguage.ID).getMember("invokeInherited").execute(
                        first.getBindings(ProtosLanguage.ID).getMember("child")).asLong());
                assertEquals(702L, second.getBindings(ProtosLanguage.ID).getMember("invokeInherited").execute(
                        second.getBindings(ProtosLanguage.ID).getMember("child")).asLong());
            }
            assertEquals(4, observations[0].get());
            assertEquals(4, observations[1].get());
        }
    }

    /* Every structural selection reachable from a proof holder is owner-free. */
    private static void assertOwnerFree(Object holder) throws IllegalAccessException {
        for (Field field : holder.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(holder);
            if (value instanceof com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection selection) {
                assertTrue(selection.isOwnerFree(),
                        holder.getClass().getSimpleName() + "." + field.getName() + " retains owners");
            } else if (value instanceof com.guillermomolina.protos.runtime.ProtosValueLookup.StructuralSelection[] selections) {
                for (var selection : selections) {
                    assertTrue(selection.isOwnerFree(), holder.getClass().getSimpleName() + "." + field.getName());
                }
            } else if (value != null && value.getClass().getName().startsWith("com.guillermomolina.protos.execution.")) {
                assertOwnerFree(value);
            }
        }
    }

    private static <T> T entered(
            ProtosPolyglotExecutionContext context, java.util.function.Supplier<T> action) {
        return context.callEntered(action);
    }

    private static ProtosPrelude bootstrapIn(ProtosPolyglotExecutionContext context) {
        return entered(
                context,
                () -> {
                    try {
                        return new ProtosCoreBootstrap().bootstrap(Path.of(CORE));
                    } catch (java.io.IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
    }

    private static CallTarget compiledIn(ProtosPolyglotExecutionContext context, Source source) {
        return entered(context, () -> ProtosLanguageContext.current().compileAdmittedSource(source));
    }

    @Test
    void discoveryContextsOfOneRuntimeHostShareItsEngineAndExecutables() {
        try (ProtosPolyglotRuntimeHost runtimeHost = ProtosPolyglotRuntimeHost.open()) {
            ProtosPolyglotExecutionContext first = runtimeHost.openDiscoveryContext();
            ProtosPolyglotExecutionContext second = runtimeHost.openDiscoveryContext();
            try {
                // Independent Preludes are established before any executable is captured.
                ProtosPrelude firstPrelude = bootstrapIn(first);
                ProtosPrelude secondPrelude = bootstrapIn(second);
                ProtosLanguageContext firstState = entered(first, ProtosLanguageContext::current);
                ProtosLanguageContext secondState = entered(second, ProtosLanguageContext::current);
                assertNotSame(first, second);
                assertNotSame(firstState, secondState);
                assertNotSame(firstPrelude, secondPrelude);
                assertSame(firstPrelude, firstState.numericFactoryPreludeForRuntime());
                assertSame(secondPrelude, secondState.numericFactoryPreludeForRuntime());

                assertSame(runtimeHost.engineForTesting(), first.engineForTesting());
                assertSame(runtimeHost.engineForTesting(), second.engineForTesting());
                assertSame(firstState.languageForTesting(), secondState.languageForTesting());
                assertEquals(2, runtimeHost.activeContextCountForTesting());

                Source original = source("41 + 1\n", "discovery.protos", "protos-test:/discovery");
                CallTarget target = compiledIn(first, original);
                assertSame(target, compiledIn(second, original));

                // A live Context keeps the host open.
                assertThrows(IllegalStateException.class, runtimeHost::close);

                first.close();
                assertTrue(first.isClosedForTesting());
                assertEquals(1, runtimeHost.activeContextCountForTesting());

                ProtosExecutionOutcome outcome =
                        entered(
                                second,
                                () -> {
                                    assertSame(target,
                                            ProtosLanguageContext.current()
                                                    .compileAdmittedSource(original));
                                    return ProtosRootTaskExecution.execute(
                                            target, secondPrelude.newModuleActivation());
                                });
                assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state(),
                        () -> "error=" + outcome.error());
                assertEquals("42",
                        com.guillermomolina.protos.runtime.ProtosNumericValueSupport
                                .integerDecimalText(outcome.value()));

                // Only now: changed characters of the same identity replace the entry.
                Source changed = source("43\n", "discovery.protos", "protos-test:/discovery");
                CallTarget changedTarget = compiledIn(second, changed);
                assertNotSame(target, changedTarget, "changed characters never reuse an obsolete target");
                assertSame(changedTarget, compiledIn(second, changed));
                Source sameName = source("43\n", "discovery.protos", "protos-test:/other-discovery");
                CallTarget otherTarget = compiledIn(second, sameName);
                assertNotSame(changedTarget, otherTarget, "a shared name never merges identities");
                assertNotSame(target, otherTarget);
            } finally {
                first.close();
                second.close();
            }
            assertEquals(0, runtimeHost.activeContextCountForTesting());
            runtimeHost.close();
            assertThrows(IllegalStateException.class, runtimeHost::openDiscoveryContext);
            assertEquals(0, runtimeHost.activeContextCountForTesting());
        }
    }

    @Test
    void discoveryContextsOfDistinctHostsOrLayersDoNotShareExecutables() {
        try (ProtosPolyglotRuntimeHost firstHost = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotRuntimeHost secondHost = ProtosPolyglotRuntimeHost.open()) {
            assertNotSame(firstHost.engineForTesting(), secondHost.engineForTesting());
            Source admitted = source("1\n", "hosts.protos", "protos-test:/hosts");
            try (ProtosPolyglotExecutionContext first = firstHost.openDiscoveryContext();
                    ProtosPolyglotExecutionContext second = secondHost.openDiscoveryContext();
                    ProtosPolyglotExecutionContext inspecting =
                            ProtosPolyglotExecutionContext.open(
                                    firstHost.engineForTesting(),
                                    java.io.InputStream.nullInputStream(),
                                    java.io.OutputStream.nullOutputStream(),
                                    java.io.OutputStream.nullOutputStream(),
                                    () -> {},
                                    true)) {
                CallTarget target =
                        entered(first, () -> ProtosLanguageContext.current().compileAdmittedSource(admitted));
                assertNotSame(target,
                        entered(second, () -> ProtosLanguageContext.current().compileAdmittedSource(admitted)));
                assertNotSame(
                        entered(first, () -> ProtosLanguageContext.current().languageForTesting()),
                        entered(inspecting, () -> ProtosLanguageContext.current().languageForTesting()),
                        "an incompatible sharing layer keeps its own language instance");
                assertNotSame(target,
                        entered(inspecting, () -> ProtosLanguageContext.current().compileAdmittedSource(admitted)));
            }
            assertEquals(0, firstHost.activeContextCountForTesting());
            assertEquals(0, secondHost.activeContextCountForTesting());
        }
    }

    private static void assertNoFieldOfType(Class<?> owner, Class<?>... forbidden) {
        for (Field field : owner.getDeclaredFields()) {
            for (Class<?> type : forbidden) {
                assertFalse(
                        type.isAssignableFrom(field.getType()),
                        owner.getSimpleName() + "." + field.getName() + " retains "
                                + type.getSimpleName());
            }
        }
    }
}
