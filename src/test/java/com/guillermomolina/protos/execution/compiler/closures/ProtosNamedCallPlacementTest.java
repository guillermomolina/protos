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

import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * D237 through repeated calls of one site: the cached placement of named
 * arguments must agree with the general association in every case.
 */
class ProtosNamedCallPlacementTest {

    /** A default between supplied parameters runs once per call, in the callee. */
    @Test
    void omittedMiddleParameterEvaluatesItsDefaultOnEveryCall() throws Exception {
        assertHolds("""
                state: { defaults: 0 }
                f: (a, b: (() => { state.defaults = state.defaults + 1; a * 10 })(), c: 7) => (a * 10000) + (b * 100) + c
                run: (n) => {
                    ok: true
                    i: 0
                    while(i < n) {
                        if(f(2, c: 5) != 22005) { ok = false }
                        i = i + 1
                    }
                    ok
                }
                run(20) && (state.defaults == 20)
                """);
    }

    /** An omitted parameter without a default is null, not an Error. */
    @Test
    void omittedParameterWithoutDefaultReadsNull() throws Exception {
        assertHolds("""
                f: (a, b, c) => (a == 1) && (b === null) && (c == 3)
                run: () => {
                    ok: true
                    i: 0
                    while(i < 20) { if(!f(1, c: 3)) { ok = false }
                        i = i + 1 }
                    ok
                }
                run()
                """);
    }

    /** Null given by name is a supplied value. */
    @Test
    void explicitNullStillSuppressesTheDefault() throws Exception {
        assertHolds("""
                f: (a: 1, b: 2, c: 3) => (a == 1) && (b === null) && (c == 4)
                run: () => {
                    ok: true
                    i: 0
                    while(i < 20) { if(!f(c: 4, b: null)) { ok = false }
                        i = i + 1 }
                    ok
                }
                run()
                """);
    }

    /** The placement belongs to the selected definition, not to the site. */
    @Test
    void oneSiteFollowsEachSelectedParameterOrder() throws Exception {
        assertHolds("""
                one: (x, y) => (x * 10) + y
                two: (y, x) => (x * 10) + y
                three: (z: 9, y: 0, x: 0) => (x * 10) + y + z - 9
                four: (x, y, z: 5) => (x * 10) + y + z - 5
                five: (y: 0, z: 4, x: 0) => (x * 10) + y + z - 4
                apply: (f) => f(y: 2, x: 1)
                all: Array(one, two, three, four, five)
                ok: true
                round: 0
                while(round < 10) {
                    for(f in all) { if(apply(f) != 12) { ok = false } }
                    round = round + 1
                }
                ok
                """);
    }

    /** A custom call replaces the body even at a site that already ran it. */
    @Test
    void aCallSlotAssignedLaterIsSelected() throws Exception {
        assertHolds("""
                f: (value) => value
                f.other: 0
                apply: () => f(value: 3)
                before: 0
                i: 0
                while(i < 10) { before = apply()
                    i = i + 1 }
                f.call: (value) => value + 100
                (before == 3) && (apply() == 103)
                """);
    }

    /** Reassigning the method changes both the names and the receiver's behavior. */
    @Test
    void aReplacedMethodBindsItsOwnNames() throws Exception {
        assertHolds("""
                holder: { base: 5
                    run: (value, by: 1) => this.base + value + by }
                apply: () => holder.run(1, by: 2)
                first: 0
                i: 0
                while(i < 10) { first = apply()
                    i = i + 1 }
                holder.run = (by, value: 0, other: 0) => this.base + (by * 100)
                rejected: Error.handle(() => { apply(); false }, (caught) => { true })
                holder.run = (value, other: 7, by: 0) => (this.base * 1000) + (value * 100) + (other * 10) + by
                (first == 8) && rejected && (apply() == 5172)
                """);
    }

    /** Closures and context use inside a default do not change what was supplied. */
    @Test
    void presenceSurvivesMaterializingTheActivation() throws Exception {
        assertHolds("""
                f: (a, b: (() => context.hasSlot("a") || true)(), c: (() => 1)(), d: 4) => {
                    read: () => (a == 1) && (b == true) && (c == 1) && (d == 9)
                    read()
                }
                run: () => {
                    ok: true
                    i: 0
                    while(i < 20) { if(!f(1, d: 9)) { ok = false }
                        i = i + 1 }
                    ok
                }
                run()
                """);
    }

    /** A caret return inside a callback ends the function called by name. */
    @Test
    void aCaretReturnLeavesTheNamedCallee() throws Exception {
        assertHolds("""
                find: (items, wanted: 0) => {
                    items.each((item) => { if(item == wanted) { ^item * 2 } })
                    0 - 1
                }
                run: () => {
                    total: 0
                    i: 0
                    while(i < 20) { total = total + find(Array(1, 2, 3), wanted: 2)
                        i = i + 1 }
                    total
                }
                run() == 80
                """);
    }

    private static void assertHolds(String source) throws Exception {
        assertSame(Boolean.TRUE, ProtosTestExecutionSupport.evaluate(
                source,
                new ProtosCoreBootstrap()
                        .bootstrap(Path.of("protos", "lib", "core"))
                        .newModuleActivation()));
    }
}
