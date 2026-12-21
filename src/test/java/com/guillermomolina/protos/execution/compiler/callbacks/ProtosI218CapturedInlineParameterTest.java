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
import static org.junit.jupiter.api.Assertions.assertSame;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * I218 (PLAT087 A1): a parameter of an inline {@code each} callback that a
 * nested Closure captures lives in the scope frame of that callback
 * invocation, so every visit binds a fresh parameter and later writes are
 * observed by the capturing Closure.
 */
final class ProtosI218CapturedInlineParameterTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    @Test
    void everyVisitCapturesItsOwnParameter() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    readers: [null, null, null]
                    i: 0
                    [10, 20, 30].each((x) => {
                        readers[i] = () => x
                        i = i + 1
                    })
                    readers[0]() * 10000 + readers[1]() * 100 + readers[2]()
                }
                """, module);
        assertEquals("102030", ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate("run()", module)));
    }

    @Test
    void everyStringVisitCapturesItsOwnScalar() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        assertSame(Boolean.TRUE, ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    readers: [null, null, null]
                    i: 0
                    for(scalar in "A😀B") {
                        readers[i] = () => scalar
                        i = i + 1
                    }
                    ((i == 3) && (readers[0]() == "A") &&
                        (readers[1]() == "😀") && (readers[2]() == "B"))
                }
                run()
                """, module));
    }

    @Test
    void writesAfterCaptureAreObservedByTheCapturingClosure() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    readers: [null, null]
                    i: 0
                    [1, 2].each((x) => {
                        readers[i] = () => x
                        x = x + 40
                        i = i + 1
                    })
                    readers[0]() * 100 + readers[1]()
                }
                """, module);
        assertEquals("4142", ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate("run()", module)));
    }

    @Test
    void everyVisitCapturesItsOwnCreation() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    readers: [null, null, null]
                    i: 0
                    [1, 2, 3].each((x) => {
                        y: x * 10
                        readers[i] = () => y
                        y = y + 1
                        i = i + 1
                    })
                    readers[0]() * 10000 + readers[1]() * 100 + readers[2]()
                }
                """, module);
        assertEquals("112131", ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate("run()", module)));
    }

    @Test
    void parameterlessCallbackCapturesFreshCreationPerInvocation() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    readers: [null, null]
                    i: 0
                    (() => i < 2).whileTrue(() => {
                        z: i + 5
                        readers[i] = () => z
                        i = i + 1
                    })
                    readers[0]() * 100 + readers[1]()
                }
                """, module);
        assertEquals("506", ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate("run()", module)));
    }

    @Test
    void contextOfAnInlineCallbackViewsItsCapturedBinding() throws Exception {
        ProtosActivation module = new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
        ProtosTestExecutionSupport.evaluate("""
                run: () => {
                    reader: null
                    (true).ifTrue(() => {
                        w: 7
                        reader = () => w
                        context.w = 9
                    })
                    reader()
                }
                """, module);
        assertEquals("9", ProtosNumericValueSupport.integerDecimalText(
                ProtosTestExecutionSupport.evaluate("run()", module)));
    }
}
