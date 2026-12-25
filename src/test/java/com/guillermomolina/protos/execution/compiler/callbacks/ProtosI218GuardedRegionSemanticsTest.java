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
import static org.junit.jupiter.api.Assertions.assertSame;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * I218 (PLAT087-C): every callback literal of a standard construct runs as an
 * inline region of its root, guarded by the receiver kind and, for Closure
 * receivers of loops, by the per-selector "not overridden" Assumption. When
 * the receiver selects another behavior, the literal becomes a genuine Closure
 * declared over the materialized root frame: its reads and writes reach the
 * same bindings, and its non-local return leaves the same root.
 */
final class ProtosI218GuardedRegionSemanticsTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static String run(ProtosActivation module, String expression) throws Exception {
        return ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate(expression, module));
    }

    @Test
    void customIfTrueReceivesACallbackWritingTheRootBinding() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                custom: { ifTrue: (callback) => callback() }
                run: (b) => {
                    x: 1
                    b.ifTrue(() => { x = x + 41 })
                    x
                }
                """, module);
        assertEquals("42", run(module, "run(true)"));
        assertEquals("1", run(module, "run(false)"));
        assertEquals("42", run(module, "run(custom)"));
        assertEquals("42", run(module, "run(true)"));
    }

    @Test
    void customEachReceivesACallbackAccumulatingIntoTheRoot() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                bag: { each: (callback) => { callback(5)
                    callback(6) } }
                run: (r) => {
                    sum: 0
                    r.each((v) => { sum = sum + v })
                    sum
                }
                """, module);
        assertEquals("3", run(module, "run([1, 2])"));
        assertEquals("11", run(module, "run(bag)"));
        assertEquals("3", run(module, "run([1, 2])"));
    }

    @Test
    void closureWhileTrueSlotAddedAfterWarmupSelectsTheOverride() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                run: (condition) => {
                    n: 0
                    result: condition.whileTrue(() => { n = n + 1 })
                    result * 100 + n
                }
                limited: (limit) => {
                    count: 0
                    () => {
                        count = count + 1
                        count <= limit
                    }
                }
                warm: () => {
                    total: 0
                    i: 0
                    (() => i < 200).whileTrue(() => {
                        total = total + run(limited(3))
                        i = i + 1
                    })
                    total
                }
                """, module);
        // The standard loop answers its last body value (3) after 3 visits.
        assertEquals("60600", run(module, "warm()"));
        ProtosTestExecutionSupport.evaluate("""
                overridden: limited(3)
                overridden.whileTrue: (body) => {
                    body()
                    body()
                    9
                }
                """, module);
        assertEquals("902", run(module, "run(overridden)"));
        assertEquals("303", run(module, "run(limited(3))"));
    }

    @Test
    void nonLocalReturnLeavesTheRootFromInlineAndSlowPathCallbacks() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                custom: { ifTrue: (callback) => { callback()
                    0 } }
                run: (b) => {
                    b.ifTrue(() => { ^ 7 })
                    3
                }
                nested: () => {
                    [1, 2, 3].each((v) => {
                        (v == 2).ifTrue(() => { ^ v * 10 })
                    })
                    0
                }
                """, module);
        assertEquals("7", run(module, "run(true)"));
        assertEquals("3", run(module, "run(false)"));
        assertEquals("7", run(module, "run(custom)"));
        assertEquals("20", run(module, "nested()"));
    }

    @Test
    void nestedCapturesFromTheSlowPathSeeTheRootBindings() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                bag: { each: (callback) => { callback(5)
                    callback(6) } }
                run: (r) => {
                    k: 3
                    r.each((v) => {
                        inner: () => k + v
                        k = inner()
                    })
                    k
                }
                """, module);
        assertEquals("6", run(module, "run([1, 2])"));
        assertEquals("14", run(module, "run(bag)"));
    }

    @Test
    void nestedSlowPathCallbacksReadAndWriteEveryDeclarationFrame() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                bag: { each: (callback) => { callback(5)
                    callback(6) } }
                custom: { ifTrue: (callback) => callback() }
                run: (r, c) => {
                    total: 0
                    r.each((v) => {
                        part: v
                        r.each((w) => {
                            c.ifTrue(() => {
                                part = part + w
                                total = total + part + v
                            })
                        })
                    })
                    total
                }
                """, module);
        // v=5: 10+5, 16+5; v=6: 11+6, 17+6.
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals("76", run(module, "run([5, 6], true)"));
            assertEquals("76", run(module, "run(bag, true)"));
            assertEquals("76", run(module, "run([5, 6], custom)"));
            assertEquals("76", run(module, "run(bag, custom)"));
        }
    }

    @Test
    void slowPathCallbackSeesEveryKindOfDeclaredLocal() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                custom: { ifTrue: (callback) => callback() }
                keep: (c, first, second) => {
                    value: first
                    seen: null
                    c.ifTrue(() => {
                        seen = value
                        value = second
                    })
                    [seen, value]
                }
                check: (c, first, second) => {
                    pair: keep(c, first, second)
                    ((pair[0] == first) && (pair[1] == second)).ifTrueIfFalse(() => 1, () => 0)
                }
                all: (c) => {
                    check(c, 1, 2) + check(c, 1.5, 2.5) + check(c, "a", "b") +
                        check(c, 1, "b") + check(c, "a", 2) + check(c, 2.5, 3)
                }
                """, module);
        for (int repeat = 0; repeat < 50; repeat++) {
            assertEquals("6", run(module, "all(custom)"));
            assertEquals("6", run(module, "all(true)"));
        }
    }

    @Test
    void slowPathCallbackOutlivesTheActivationThatDeclaredIt() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                keeper: {
                    kept: null
                    ifTrue: (callback) => {
                        this.kept = callback
                        0
                    }
                }
                run: (c, start) => {
                    x: start
                    c.ifTrue(() => {
                        x = x + 1
                        x
                    })
                    0
                }
                run(keeper, 40)
                first: keeper.kept
                run(keeper, 70)
                second: keeper.kept
                """, module);
        assertEquals("41", run(module, "first()"));
        assertEquals("71", run(module, "second()"));
        assertEquals("42", run(module, "first()"));
    }

    @Test
    void concurrentFirstUseLowersADeclaredCallbackOnce() throws Exception {
        AtomicInteger lowerings = new AtomicInteger();
        ProtosClosureExecutionPlan plan = anyPlan();
        ProtosClosureExecutionPlanCell cell =
                ProtosClosureExecutionPlanCell.declaredCallback(root -> {
                    lowerings.incrementAndGet();
                    return plan;
                });
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<ProtosClosureExecutionPlan>> results = new ArrayList<>();
            for (int index = 0; index < threads; index++) {
                results.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return cell.planDeclaredOver(null);
                }));
            }
            for (Future<ProtosClosureExecutionPlan> result : results) {
                assertSame(plan, result.get(10, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, lowerings.get());
    }

    private static ProtosClosureExecutionPlan anyPlan() throws Exception {
        ProtosActivation module = module();
        Object closure = ProtosTestExecutionSupport.evaluate("() => 1", module);
        return ((ProtosClosureValue) closure).executionPlanForRuntimeInvocation();
    }

    @Test
    void objectInsideARegionSelectsRegionBindingsByName() throws Exception {
        ProtosActivation module = module();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    out: 0
                    base: 100
                    [1, 2].each((name) => {
                        o: { name: name
                            base: base }
                        out = out + o.name + o.base
                    })
                    out
                }
                """, module);
        assertEquals("203", run(module, "run()"));
    }
}
