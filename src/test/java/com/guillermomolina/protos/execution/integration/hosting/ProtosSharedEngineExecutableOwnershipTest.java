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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.TruffleLanguage;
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
                Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", CORE);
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
            assertNotSame(
                    firstLanguage.builtinCallTarget(ProtosBuiltinCallRootNode.Kind.GENERAL),
                    secondLanguage.builtinCallTarget(ProtosBuiltinCallRootNode.Kind.GENERAL));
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
    void builtinWrappersAreSharedByKindAndRetainNoBody() {
        try (Engine engine = Engine.create();
                Context first = builder(engine).build();
                Context second = builder(engine).build()) {
            first.eval(ProtosLanguage.ID, "0");
            second.eval(ProtosLanguage.ID, "0");
            ProtosLanguageContext firstContext = languageContext(first);
            ProtosLanguageContext secondContext = languageContext(second);
            ProtosNativeClosureBody one = (activation, supplied) -> 1L;
            ProtosNativeClosureBody two = (activation, supplied) -> 2L;
            assertSame(firstContext.builtinCallTarget(one), secondContext.builtinCallTarget(two));
            // A kind-keyed wrapper executes the actual body of each invocation's own Closure,
            // each inside its own entered Context of the retained Engine.
            first.enter();
            try {
                assertEquals(1L, ProtosClosureInvoker.invoke(
                        ProtosClosureValue.nativeClosure(one), List.of(),
                        firstContext.numericFactoryPreludeForRuntime().newModuleActivation()));
            } finally {
                first.leave();
            }
            second.enter();
            try {
                assertEquals(2L, ProtosClosureInvoker.invoke(
                        ProtosClosureValue.nativeClosure(two), List.of(),
                        secondContext.numericFactoryPreludeForRuntime().newModuleActivation()));
            } finally {
                second.leave();
            }
            assertSame(
                    ProtosBuiltinCallRootNode.Kind.GENERAL,
                    ((ProtosBuiltinCallRootNode)
                                    ((com.oracle.truffle.api.RootCallTarget)
                                                    firstContext.builtinCallTarget(one))
                                            .getRootNode())
                            .kindForTesting());
            assertNoFieldOfType(
                    ProtosBuiltinCallRootNode.class,
                    ProtosNativeClosureBody.class,
                    ProtosClosureValue.class,
                    ProtosLanguageContext.class);
        }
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
                        firstContext.taskCPrimeEntryPlanForRuntime(),
                        secondContext.taskCPrimeEntryPlanForRuntime());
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
            assertSame(
                    language(first).builtinCallTarget(ProtosBuiltinCallRootNode.Kind.ENCODING_ENCODE),
                    language(second).builtinCallTarget(ProtosBuiltinCallRootNode.Kind.ENCODING_ENCODE));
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
                assertSame(a.taskCPrimeEntryPlanForRuntime(), b.taskCPrimeEntryPlanForRuntime());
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
                    prototype.createLocalSlot("observe", ProtosClosureValue.nativeClosure(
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
