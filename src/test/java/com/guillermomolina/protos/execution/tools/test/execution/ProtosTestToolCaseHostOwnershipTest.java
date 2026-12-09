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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.graalvm.polyglot.Engine;
import org.junit.jupiter.api.Test;

/**
 * Behavioral ownership of the Case RuntimeHost through the actual private CLI owner,
 * {@code ProtosCli.TestToolInvocationResources}, reached by test-side reflection only, over real
 * RuntimeHosts and hosted Process Contexts. Without interactive presentation Cases use the
 * Tool session's host; with it, exactly one separate host is opened lazily, shared by every
 * hosted Case Context, and retired once without affecting the Tool host.
 */
final class ProtosTestToolCaseHostOwnershipTest {
    private static final String OWNER =
            "com.guillermomolina.protos.cli.ProtosCli$TestToolInvocationResources";

    private static Object newOwner(Supplier<ProtosPolyglotRuntimeHost> separateCaseHost)
            throws Exception {
        Constructor<?> constructor = Class.forName(OWNER).getDeclaredConstructor(Supplier.class);
        constructor.setAccessible(true);
        return constructor.newInstance(separateCaseHost);
    }

    private static ProtosPolyglotRuntimeHost caseHost(Object owner, ProtosPolyglotRuntimeHost tool)
            throws Exception {
        Method method =
                owner.getClass()
                        .getDeclaredMethod("caseRuntimeHost", ProtosPolyglotRuntimeHost.class);
        method.setAccessible(true);
        return (ProtosPolyglotRuntimeHost) method.invoke(owner, tool);
    }

    private static void closeExecution(Object owner) throws Exception {
        Method method = owner.getClass().getDeclaredMethod("closeExecution");
        method.setAccessible(true);
        try {
            method.invoke(owner);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception exception) {
                throw exception;
            }
            throw failure;
        }
    }

    private record Hosted(ProtosProcessRuntime process, ProtosPolyglotProcessContext context) {}

    private static Hosted hostCase(ProtosPolyglotRuntimeHost host) {
        ProtosObjectValue actorRefPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject()).freeze();
        ProtosProcessRuntime process = new ProtosProcessRuntime(actorRefPrototype);
        return new Hosted(
                process,
                host.hostProcess(
                        process,
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream()));
    }

    private static void terminate(Hosted hosted) {
        assertTrue(hosted.process().requestTerminationForRuntime());
        assertTrue(hosted.context().isClosedForTesting());
    }

    @Test
    void ordinaryInvocationUsesTheToolHostAndOpensNoOtherHost() throws Exception {
        try (ProtosPolyglotRuntimeHost tool = ProtosPolyglotRuntimeHost.open()) {
            Object owner = newOwner(null);
            assertSame(tool, caseHost(owner, tool));
            assertSame(tool, caseHost(owner, tool));
            closeExecution(owner);
            // The Tool host is never closed through the Case-host owner.
            terminate(hostCase(tool));
        }
    }

    @Test
    void interactiveInvocationSharesExactlyOneSeparateCaseHostAndEngine() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        List<ProtosPolyglotRuntimeHost> hosts = new ArrayList<>();
        try (ProtosPolyglotRuntimeHost tool = ProtosPolyglotRuntimeHost.open()) {
            Object owner =
                    newOwner(
                            () -> {
                                opened.incrementAndGet();
                                ProtosPolyglotRuntimeHost host = ProtosPolyglotRuntimeHost.open();
                                hosts.add(host);
                                return host;
                            });
            assertEquals(0, opened.get(), "the separate Case host is acquired lazily");

            ProtosPolyglotRuntimeHost first = caseHost(owner, tool);
            ProtosPolyglotRuntimeHost second = caseHost(owner, tool);
            assertEquals(1, opened.get());
            assertSame(first, second);
            assertNotSame(tool, first);

            Engine caseEngine = first.engineForTesting();
            assertNotSame(tool.engineForTesting(), caseEngine);

            // Several hosted Case Contexts run on the one shared Case Engine.
            Hosted a = hostCase(first);
            Hosted b = hostCase(first);
            assertSame(caseEngine, a.context().engineForTesting());
            assertSame(caseEngine, b.context().engineForTesting());
            assertNotSame(tool.engineForTesting(), a.context().engineForTesting());

            // Case Contexts are retired before their host, as the drained execution scope does.
            terminate(a);
            terminate(b);

            closeExecution(owner);
            // Retired: no further Case Context, and the owner forgot it.
            assertThrows(IllegalStateException.class, () -> hostCase(first));
            closeExecution(owner);
            assertEquals(1, opened.get());
            assertEquals(1, hosts.size());

            // The Tool host remains usable after Case resources were retired.
            terminate(hostCase(tool));
        }
    }

    @Test
    void refusedCaseHostCloseRetainsOwnershipUntilRetirement() throws Exception {
        try (ProtosPolyglotRuntimeHost tool = ProtosPolyglotRuntimeHost.open();
                ProtosPolyglotRuntimeHost cases = ProtosPolyglotRuntimeHost.open()) {
            AtomicInteger opened = new AtomicInteger();

            Object owner = newOwner(() -> {
                opened.incrementAndGet();
                return cases;
            });

            assertSame(cases, caseHost(owner, tool));

            Hosted active = hostCase(cases);

            try {
                assertThrows(
                        IllegalStateException.class,
                        () -> closeExecution(owner));

                var retained = owner.getClass().getDeclaredField("caseHost");
                retained.setAccessible(true);

                assertSame(
                        cases,
                        retained.get(owner),
                        "A refused close must not abandon the owned Case host");

                assertEquals(1, opened.get());
            } finally {
                terminate(active);
                closeExecution(owner);
            }

            assertThrows(IllegalStateException.class, () -> hostCase(cases));
            assertEquals(1, opened.get());

            terminate(hostCase(tool));
        }
    }
}
