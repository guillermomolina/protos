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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

/**
 * PERF084: a host {@code eval} lowers its program before the standard Object
 * is published, so every invocation runs the projection of the current phase.
 * A raw source-method SEND in that projection still installs its
 * identity-keyed direct cache entry, whose target is the projection the
 * method runs; results are unchanged.
 */
final class ProtosPerf084DirectSendProjectionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");

    private static final String METHOD_CALL = """
            receiver: {
                identity: (value) => { value }
            }

            run: () => {
                i: 0
                sink: 0

                (() => i < 1000).whileTrue() {
                    sink = sink + receiver.identity(i)
                    i = i + 1
                }

                sink
            }
            """;

    @Test
    void sendInPostPublicationProjectionUsesDirectCache() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE.toAbsolutePath().toString())
                .build()) {
            context.eval(ProtosLanguage.ID, METHOD_CALL);
            Value run = context.getBindings(ProtosLanguage.ID).getMember("run");
            for (int call = 0; call < 3; call++) {
                assertEquals(499500L, run.execute().asLong());
            }
            context.enter();
            try {
                assertTrue(ProtosObjectValue.rootObject().isFrozen(),
                        "the program runs after standard publication");
                ProtosClosureValue closure = (ProtosClosureValue) field(
                        ProtosLanguageContext.current().hostBindingsScope().readMember("run"),
                        "closure");
                ProtosClosureExecutionPlan prepared =
                        closure.preparedExecutionPlanOrNullForRuntime();
                // Publication is process-wide: only the first program of a fresh process is
                // lowered before it and runs a projection; both cases must use the direct cache.
                ProtosBytecodeRootNode effective = ProtosClosureCallPreparation
                        .effectiveExecutionPlan(
                                closure, ProtosLanguageContext.current().languageForRuntime())
                        .bytecodeActivationRootForTesting();
                if (prepared.admissibleForCurrentStandardPublication()) {
                    assertSame(prepared.bytecodeActivationRootForTesting(), effective);
                } else {
                    assertNotSame(prepared.bytecodeActivationRootForTesting(), effective);
                }

                List<Object> entries = directSendEntries(effective);
                assertEquals(1, entries.size(), "one direct entry for receiver.identity");
                DirectCallNode call = (DirectCallNode) field(entries.get(0), "callNode_");
                ProtosBytecodeRootNode callee = (ProtosBytecodeRootNode)
                        ((RootCallTarget) call.getCallTarget()).getRootNode();
                // I218: the cached callee is bound from callNode, so callee is that value.
                assertTrue(callee.admissibleForCurrentStandardPublication(),
                        "the cached target is the current-phase projection");
            } finally {
                context.leave();
            }
        }
    }

    private static List<Object> directSendEntries(ProtosBytecodeRootNode root)
            throws ReflectiveOperationException {
        Node[] cachedNodes = (Node[]) field(root.getBytecodeNode(), "cachedNodes_");
        List<Object> entries = new ArrayList<>();
        for (Node node : cachedNodes) {
            if (node == null || !node.getClass().getSimpleName().equals("CallBinaryMethod_Node")) {
                continue;
            }
            for (Object entry = field(node, "callDirectSourceSend_cache");
                    entry != null;
                    entry = field(entry, "next_")) {
                entries.add(entry);
            }
        }
        return entries;
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException absent) {
                // Continue with the superclass.
            }
        }
        throw new NoSuchFieldException(owner.getClass().getName() + "." + name);
    }
}
