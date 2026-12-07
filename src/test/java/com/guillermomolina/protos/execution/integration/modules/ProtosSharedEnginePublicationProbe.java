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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;

/** Fresh-process evidence for the monotonic initial standard Object publication. */
public final class ProtosSharedEnginePublicationProbe {
    private static Context context(Engine engine) {
        return Context.newBuilder(ProtosLanguage.ID).engine(engine)
                .option("protos.CoreRoot", Path.of("protos", "lib", "core").toAbsolutePath().toString())
                .build();
    }

    private static ProtosBytecodeRootNode root(CallTarget target) {
        return assertInstanceOf(ProtosBytecodeRootNode.class,
                assertInstanceOf(RootCallTarget.class, target).getRootNode());
    }

    public static void main(String[] arguments) throws Exception {
        assertFalse(ProtosObjectValue.rootObject().isFrozen());
        if (arguments.length != 1) {
            throw new IllegalArgumentException("expected parse, cache or race");
        }
        if (arguments[0].equals("parse")) {
            parseBeforePublication();
        } else if (arguments[0].equals("cache")) {
            importCacheAcrossPublication();
        } else if (arguments[0].equals("race")) {
            phaseWinnerAcrossPublication();
        } else {
            throw new IllegalArgumentException(arguments[0]);
        }
        System.out.println("PASS " + arguments[0]);
    }

    private static void parseBeforePublication() {
        var retained = org.graalvm.polyglot.Source.newBuilder(ProtosLanguage.ID, "40 + 2\n",
                "prepublication.protos").mimeType(ProtosLanguage.MIME_TYPE).buildLiteral();
        try (Engine engine = Engine.create(); Context context = context(engine)) {
            assertFalse(
                    ProtosObjectValue.rootObject().isFrozen(),
                    "a fresh Context has not published Object");

            var executable = context.parse(retained);
            ProtosLanguageContext owner;
            context.enter();
            try {
                owner = ProtosLanguageContext.current();
                assertNull(owner.embeddedProcessOrNull(), "host parse must not create the application Process");
                assertTrue(
                        ProtosObjectValue.rootObject().isFrozen(),
                        "the private compiler publishes Object before application recognition");
                assertNull(owner.embeddedProcessOrNull());
            } finally {
                context.leave();
            }
            AtomicInteger entries = new AtomicInteger();
            var observed = new java.util.concurrent.atomic.AtomicReference<ProtosBytecodeRootNode>();
            try (var listener = org.graalvm.polyglot.management.ExecutionListener.newBuilder()
                    .roots(true).sourceFilter(candidate -> candidate.getName().equals(retained.getName()))
                    .onEnter(event -> {
                        ProtosBytecodeRootNode executing = assertInstanceOf(ProtosBytecodeRootNode.class,
                                com.oracle.truffle.api.Truffle.getRuntime().iterateFrames(frame ->
                                        ((RootCallTarget) frame.getCallTarget()).getRootNode()));
                        assertTrue(executing.loweredAfterStandardPublication(),
                                "application lowering follows private compiler bootstrap");
                        observed.compareAndSet(null, executing);
                        assertSame(observed.get(), executing, "the retained executable keeps its physical root");
                        entries.incrementAndGet();
                    }).attach(engine)) {
                assertEquals(42L, executable.execute().asLong());
                assertEquals(1, entries.get());
                assertEquals(42L, executable.execute().asLong());
                assertEquals(2, entries.get());
            }
            assertTrue(ProtosObjectValue.rootObject().isFrozen());
            assertNotNull(owner.embeddedProcessOrNull());
            assertTrue(
                    observed.get().loweredAfterStandardPublication(),
                    "recorded lowering phase is immutable");
            context.enter();
            try {
                assertTrue(root(owner.parsePublic(Source.newBuilder(ProtosLanguage.ID,
                        "21 * 2\n", "postpublication.protos").build())).loweredAfterStandardPublication());
            } finally {
                context.leave();
            }
        }
    }

    private static void importCacheAcrossPublication() {
        Source source = Source.newBuilder(ProtosLanguage.ID, "42\n", "phase-transition.protos").build();
        try (Engine engine = Engine.create(); Context context = context(engine)) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguageContext owner = ProtosLanguageContext.current();
                ProtosLanguage language = owner.languageForTesting();
                AtomicInteger compilations = new AtomicInteger();
                assertFalse(ProtosObjectValue.rootObject().isFrozen());
                CallTarget target = language.cachedImportSourceTarget(source, requested -> {
                    compilations.incrementAndGet();
                    assertFalse(ProtosObjectValue.rootObject().isFrozen(), "request began before publication");
                    // A different Engine publishes normally; it never recursively writes this cache.
                    try (Engine publisherEngine = Engine.create(); Context publisher = context(publisherEngine)) {
                        assertEquals(0L, publisher.eval(ProtosLanguage.ID, "0").asLong());
                    }
                    assertTrue(ProtosObjectValue.rootObject().isFrozen());
                    return owner.parsePublic(Source.newBuilder(requested).cached(false).build());
                });
                assertTrue(root(target).loweredAfterStandardPublication());
                assertSame(target, language.cachedImportSourceTarget(source, ignored -> {
                    compilations.incrementAndGet();
                    throw new AssertionError("the actual postpublication key must already contain the target");
                }));
                assertEquals(1, compilations.get());
            } finally {
                context.leave();
            }
        }
    }

    /** Two mapping callbacks execute on separate host threads. The postpublication mapping
     * owns its key before the prepublication request returns its postpublication candidate.
     * Neither mapping callback performs another write to this language's import cache. */
    private static void phaseWinnerAcrossPublication() throws Exception {
        Source source = Source.newBuilder(ProtosLanguage.ID, "42\n", "phase-winner.protos").build();
        var preRequested = new java.util.concurrent.CountDownLatch(1);
        var postMappingHeld = new java.util.concurrent.CountDownLatch(1);
        var preCompiled = new java.util.concurrent.CountDownLatch(1);
        var preCandidate = new java.util.concurrent.atomic.AtomicReference<CallTarget>();
        var postCandidate = new java.util.concurrent.atomic.AtomicReference<CallTarget>();
        AtomicInteger compilations = new AtomicInteger();
        try (Engine engine = Engine.create(); Context first = context(engine); Context second = context(engine)) {
            first.initialize(ProtosLanguage.ID);
            second.initialize(ProtosLanguage.ID);
            var carriers = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var pre = carriers.submit(() -> {
                    first.enter();
                    try {
                        ProtosLanguageContext owner = ProtosLanguageContext.current();
                        return owner.languageForTesting().cachedImportSourceTarget(source, requested -> {
                            compilations.incrementAndGet();
                            assertFalse(ProtosObjectValue.rootObject().isFrozen());
                            preRequested.countDown();
                            await(postMappingHeld);
                            CallTarget target = owner.parsePublic(Source.newBuilder(requested).cached(false).build());
                            assertTrue(root(target).loweredAfterStandardPublication());
                            preCandidate.set(target);
                            preCompiled.countDown();
                            return target;
                        });
                    } finally {
                        first.leave();
                    }
                });
                await(preRequested);
                try (Engine publisherEngine = Engine.create(); Context publisher = context(publisherEngine)) {
                    assertEquals(0L, publisher.eval(ProtosLanguage.ID, "0").asLong());
                }
                var post = carriers.submit(() -> {
                    second.enter();
                    try {
                        ProtosLanguageContext owner = ProtosLanguageContext.current();
                        return owner.languageForTesting().cachedImportSourceTarget(source, requested -> {
                            compilations.incrementAndGet();
                            assertTrue(ProtosObjectValue.rootObject().isFrozen());
                            postMappingHeld.countDown();
                            CallTarget target = owner.parsePublic(Source.newBuilder(requested).cached(false).build());
                            assertTrue(root(target).loweredAfterStandardPublication());
                            postCandidate.set(target);
                            await(preCompiled);
                            return target;
                        });
                    } finally {
                        second.leave();
                    }
                });
                CallTarget winner = post.get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertSame(winner, pre.get(30, java.util.concurrent.TimeUnit.SECONDS));
                assertSame(postCandidate.get(), winner);
                assertNotSame(preCandidate.get(), winner, "the already-held actual-phase mapping wins");
                assertEquals(2, compilations.get());
                first.enter();
                try {
                    assertSame(winner, ProtosLanguageContext.current().languageForTesting()
                            .cachedImportSourceTarget(source, ignored -> {
                                throw new AssertionError("the phase winner must already be cached");
                            }));
                } finally {
                    first.leave();
                }
            } finally {
                carriers.shutdownNow();
                assertTrue(carriers.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS));
            }
        }
    }

    private static void await(java.util.concurrent.CountDownLatch latch) {
        try {
            assertTrue(latch.await(30, java.util.concurrent.TimeUnit.SECONDS), "phase handshake timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("phase handshake interrupted", interrupted);
        }
    }
}
