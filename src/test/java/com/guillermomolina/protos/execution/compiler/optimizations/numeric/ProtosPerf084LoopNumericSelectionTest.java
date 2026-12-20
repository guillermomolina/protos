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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * PERF084: the numeric selection guard of every {@code <} and {@code +}
 * reads the caller Prelude from the current frame arguments alone. Loops,
 * their local bindings, Closures capturing those bindings and redefined
 * operators at the same sites keep their semantics, also once the sites are
 * warm.
 */
final class ProtosPerf084LoopNumericSelectionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @Test
    void integerLoopOverLocalBindingsStaysExactWhenWarm() {
        assertEquals(499500L * 50L, evalLong("""
                run: () => {
                    i: 0
                    sink: 0
                    (() => i < 1000).whileTrue() {
                        sink = sink + i
                        i = i + 1
                    }
                    sink
                }
                calls: 0
                total: 0
                (() => calls < 50).whileTrue() {
                    total = total + run()
                    calls = calls + 1
                }
                total
                """));
    }

    @Test
    void closuresCapturingLoopBindingsObserveEveryWrite() {
        assertTrue(evalBoolean("""
                run: () => {
                    i: 0
                    sink: 0
                    seen: 0
                    observe: () => { seen = sink }
                    bump: () => { i = i + 1 }
                    (() => i < 100).whileTrue() {
                        sink = sink + i
                        observe()
                        bump()
                    }
                    (i == 100) && (sink == 4950) && (seen == 4950)
                }
                ok: true
                n: 0
                (() => n < 20).whileTrue() {
                    ok = ok && run()
                    n = n + 1
                }
                ok
                """));
    }

    @Test
    void redefinedOperatorsAtWarmLoopSitesStillRunTheirBehavior() {
        assertTrue(evalBoolean("""
                log: {
                    plus: 0
                    less: 0
                }
                behavior: {
                    plus: (other) => {
                        log.plus = log.plus + 1
                        1000
                    }
                    less: (other) => {
                        log.less = log.less + 1
                        log.less < 3
                    }
                }
                box: { ...behavior.alias("plus", "+").alias("less", "<") }
                add: (a, b) => { a + b }
                warm: 0
                k: 0
                (() => k < 200).whileTrue() {
                    warm = add(warm, 1)
                    k = k + 1
                }
                mixed: add(box, 1)
                after: add(2, 3)
                turns: 0
                (() => box < 0).whileTrue() {
                    turns = turns + 1
                }
                values: (warm == 200) && (mixed == 1000) && (after == 5)
                values && (log.plus == 1) && (turns == 2) && (log.less == 3)
                """));
    }

    private static long evalLong(String source) {
        try (Context context = context()) {
            return context.eval(ProtosLanguage.ID, source).asLong();
        }
    }

    private static boolean evalBoolean(String source) {
        try (Context context = context()) {
            return context.eval(ProtosLanguage.ID, source).asBoolean();
        }
    }

    private static Context context() {
        String core = CORE.toAbsolutePath().toString();
        return Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", core).build();
    }
}
