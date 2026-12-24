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

import com.guillermomolina.protos.runtime.ProtosObjectValue;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * PLAT084 closed-Context retention: executable code outlives a Context through its Engine, so
 * neither that code nor its inline caches may keep a closed Context or its guest objects alive.
 * Unlike {@link ProtosSharedEngineExecutableOwnershipTest}, these checks force garbage collection.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
final class ProtosClosedContextRetentionTest {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();
    private static final long COLLECTION_LIMIT_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final int CALLS = 50;

    private static final Map<String, String> MODULES =
            Map.of("app:counter", "count: 0\nadd: (n) => { count = count + n }\n");

    /** Module, object, Closure and builtin operations, all executed through shared code. */
    private static final String PROGRAM =
            """
            counter: import("app:counter")
            point: {
                x: 3
                scaled: (factor) => { this.x * factor }
            }
            values: [1, 2, 3, 4]
            total: 0
            step: (n) => {
                values.each((v) => { total = total + v })
                counter.add(n)
                total = total + point.scaled(n)
                total
            }
            0
            """;

    @Test
    void aRetainedEngineDoesNotKeepItsClosedContextAlive() throws Exception {
        try (Engine engine = Engine.create()) {
            assertCollected(runAndClose(engine));
        }
    }

    @Test
    void anOpenContextSharingTheCodeDoesNotKeepAClosedOneAlive() throws Exception {
        try (Engine engine = Engine.create();
                Context survivor = open(engine)) {
            run(survivor);
            Map<String, WeakReference<Object>> closed = runAndClose(engine);
            // The survivor executes the shared code again after the other Context has closed.
            assertEquals(13L * (CALLS + 1), step(survivor));
            assertCollected(closed);
        }
    }

    private static Context open(Engine engine) {
        Context context =
                Context.newBuilder(ProtosLanguage.ID)
                        .allowCreateThread(true)
                        .option("protos.CoreRoot", CORE)
                        .engine(engine)
                        .build();
        ProtosEmbeddedModules.install(context, MODULES);
        return context;
    }

    private static void run(Context context) {
        context.eval(ProtosLanguage.ID, PROGRAM);
        for (int call = 1; call <= CALLS; call++) {
            assertEquals(13L * call, step(context));
        }
    }

    /** Each call adds the four values (10) and the scaled point (3). */
    private static long step(Context context) {
        return context.getBindings(ProtosLanguage.ID).getMember("step").execute(1).asLong();
    }

    /** A separate method, so no local of the calling test keeps the closed Context reachable. */
    private static Map<String, WeakReference<Object>> runAndClose(Engine engine) {
        try (Context context = open(engine)) {
            run(context);
            return observe(context);
        }
    }

    private static Map<String, WeakReference<Object>> observe(Context context) {
        context.enter();
        try {
            ProtosLanguageContext languageContext = ProtosLanguageContext.current();
            ProtosObjectValue module =
                    languageContext.embeddedProcessOrNull().selectedModuleContext().orElseThrow();
            Map<String, WeakReference<Object>> observed = new LinkedHashMap<>();
            observed.put("language Context", new WeakReference<>(languageContext));
            observed.put(
                    "Prelude",
                    new WeakReference<>(languageContext.numericFactoryPreludeForRuntime()));
            observed.put("module context", new WeakReference<>(module));
            for (String name : List.of("counter", "point", "values", "step")) {
                observed.put(name, new WeakReference<>(module.readLocalSlot(name).orElseThrow()));
            }
            return observed;
        } finally {
            context.leave();
        }
    }

    private static void assertCollected(Map<String, WeakReference<Object>> observed)
            throws InterruptedException {
        long start = System.nanoTime();
        List<String> retained = retained(observed);
        while (!retained.isEmpty() && System.nanoTime() - start < COLLECTION_LIMIT_NANOS) {
            System.gc();
            Thread.sleep(20);
            retained = retained(observed);
        }
        assertEquals(List.of(), retained, "still reachable after their Context closed");
    }

    private static List<String> retained(Map<String, WeakReference<Object>> observed) {
        return observed.entrySet().stream()
                .filter(entry -> !entry.getValue().refersTo(null))
                .map(Map.Entry::getKey)
                .toList();
    }
}
