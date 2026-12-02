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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosActor;
import com.guillermomolina.protos.runtime.ProtosActorValueTransfer;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Explicit same-Process spawn provisioning; every other Actor, Process or P crossing fails. */
final class ProtosTimingTransferTest {
    @Test
    void spawnProvisioningMaterializesOneSlotlessLocalRepresentationPerIdentity() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            x.timing.createLocalSlot("sourceLocal", ProtosNumericValueSupport.integer(1));
            ProtosObjectValue holder = new ProtosObjectValue(ProtosObjectValue.rootObject());
            holder.createLocalSlot("timing", x.timing);
            ProtosActivation local = x.activation(x.worker());
            List<Object> snapshot =
                    ProtosActorValueTransfer.snapshotSpawnArguments(List.of(x.timing, holder, x.timing), x.owner);
            List<?> arguments = ProtosActorValueTransfer.materializeArguments(snapshot, local);
            ProtosTimingCapabilityValue delegated = assertInstanceOf(ProtosTimingCapabilityValue.class, arguments.get(0));
            assertNotSame(x.timing, delegated);
            assertSame(delegated, arguments.get(2));
            assertSame(delegated,
                    ((ProtosObjectValue) arguments.get(1)).readLocalSlot("timing").orElseThrow());
            assertSame(x.prelude.timingPrototypeForRuntime(), delegated.parent().orElseThrow());
            assertFalse(delegated.hasLocalSlot("sourceLocal"));
            assertFalse(delegated.rootGrantForRuntime());
            assertTrue(delegated.ownedByForRuntime(local));
            assertFalse(delegated.ownedByForRuntime(x.owner));
            assertTrue(x.timing.ownedByForRuntime(x.owner));
        }
    }

    @Test
    void delegatedRepresentationsShareTheTemporalDomainButNotOwnership() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActivation local = x.activation(x.worker());
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            x.provider.at(42);
            assertEquals("42", ProtosNumericValueSupport.integerDecimalText(
                    x.send(delegated, "monotonicNanoseconds", local)));
            assertEquals("42", ProtosNumericValueSupport.integerDecimalText(x.sample()));
            x.assertSignals("InvalidIOArgument", () -> x.send(delegated, "monotonicNanoseconds", x.owner));
            x.assertSignals("InvalidIOArgument", () -> x.send(x.timing, "monotonicNanoseconds", local));
            ProtosFutureValue foreignUse = assertInstanceOf(ProtosFutureValue.class,
                    x.send(delegated, "atNanoseconds", x.owner, ProtosNumericValueSupport.integer(1)));
            x.assertFailed(foreignUse, "InvalidIOArgument");
            x.timing.retireForRuntime();
            x.assertSignals("IOLifecycleError", () -> x.send(delegated, "monotonicNanoseconds", local));
        }
    }

    @Test
    void independentWorkerTerminationLeavesOtherRepresentationsUsable() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActor first = x.worker();
            ProtosActivation firstLocal = x.activation(first);
            ProtosActivation secondLocal = x.activation(x.worker());
            x.delegate(firstLocal);
            ProtosTimingCapabilityValue second = x.delegate(secondLocal);
            first.requestTerminationForRuntime();
            assertFalse(x.timing.retiredForRuntime());
            assertTrue(assertInstanceOf(ProtosFutureValue.class,
                    x.send(second, "atNanoseconds", secondLocal, ProtosNumericValueSupport.integer(5))).isPending());
            assertTrue(x.at(5).isPending());
        }
    }

    @Test
    void ordinaryMessagesRepliesNestedGraphsAndDescendantsAreRejected() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosObjectValue descendant = new ProtosObjectValue(x.timing);
            ProtosObjectValue nested = new ProtosObjectValue(ProtosObjectValue.rootObject());
            nested.createLocalSlot("child", descendant);
            nested.createLocalSlot("cycle", nested);
            nested.createLocalSlot("grant", x.timing);
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotValue(x.timing, x.owner));
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotArguments(List.of(x.timing), x.owner));
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotValue(nested, x.owner));
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotValue(descendant, x.owner));
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotArguments(
                    List.of(ProtosNumericValueSupport.integer(7), nested), x.owner));
        }
    }

    @Test
    void retiredForeignDomainAndCrossProcessSpawnsFailAtomically() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosActivation local = x.activation(x.worker());
            ProtosTimingCapabilityValue delegated = x.delegate(local);
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotSpawnArguments(
                    List.of(delegated), x.owner));
            ProtosProcessRuntime other = new ProtosProcessRuntime(x.prelude.actorRefPrototypeForRuntime());
            try {
                ProtosActivation foreign = x.activation(other.rootActorForRuntime());
                assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotSpawnArguments(
                        List.of(x.timing), foreign));
                List<Object> snapshot =
                        ProtosActorValueTransfer.snapshotSpawnArguments(List.of(x.timing), x.owner);
                assertThrows(RuntimeException.class,
                        () -> ProtosActorValueTransfer.materializeArguments(snapshot, foreign));
            } finally {
                other.requestTerminationForRuntime();
            }
            x.timing.retireForRuntime();
            assertNonTransferable(x, () -> ProtosActorValueTransfer.snapshotSpawnArguments(
                    List.of(x.timing), x.owner));
        }
    }

    @Test
    void isolatedParallelExecutionRejectsGrantsDescendantsAndHolders() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosObjectValue holder = new ProtosObjectValue(ProtosObjectValue.rootObject());
            holder.createLocalSlot("authority", x.timing);
            Method copy = parallelCopyMethod();
            for (Object value : List.of(x.timing, new ProtosObjectValue(x.timing), holder)) {
                InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                        () -> copy.invoke(null, value, x.owner, new IdentityHashMap<Object, Object>()));
                assertEquals("NonParallel", failure.getCause().getClass().getSimpleName());
            }
            Object sample = ProtosNumericValueSupport.integerFromHost(
                    java.math.BigInteger.TWO.pow(90), x.prelude);
            Object copied = copy.invoke(null, sample, x.owner, new IdentityHashMap<Object, Object>());
            assertEquals(ProtosNumericValueSupport.integerDecimalText(sample),
                    ProtosNumericValueSupport.integerDecimalText(copied));
            assertEquals(ProtosNumericValueSupport.integerDecimalText(sample),
                    ProtosNumericValueSupport.integerDecimalText(
                            ProtosActorValueTransfer.snapshotValue(sample, x.owner)));
        }
    }

    @Test
    void forgedRepresentationsConferNoAuthority() throws Exception {
        try (var x = new ProtosTimingTestProvider.Fixture()) {
            ProtosObjectValue forged = new ProtosObjectValue(x.prelude.timingPrototypeForRuntime());
            ProtosObjectValue descendant = new ProtosObjectValue(x.timing);
            x.assertSignals("InvalidIOArgument", () -> x.send(forged, "monotonicNanoseconds", x.owner));
            x.assertSignals("InvalidIOArgument", () -> x.send(descendant, "monotonicNanoseconds", x.owner));
            x.assertFailed(assertInstanceOf(ProtosFutureValue.class, x.send(forged, "atNanoseconds", x.owner,
                    ProtosNumericValueSupport.integer(1))), "InvalidIOArgument");
            x.assertFailed(assertInstanceOf(ProtosFutureValue.class, x.send(descendant, "observeUntil", x.owner,
                    x.pending(), ProtosNumericValueSupport.integer(1))), "InvalidIOArgument");
            assertEquals(0, x.provider.samples.get());
            assertFalse(x.prelude.newExecutionContext().hasLocalSlot("timing"));
        }
    }

    private static void assertNonTransferable(ProtosTimingTestProvider.Fixture x, Runnable action) {
        ProtosSignalException failure = assertThrows(ProtosSignalException.class, action::run);
        assertSame(x.error("NonTransferableValue"), failure.error().parent().orElseThrow());
    }

    private static Method parallelCopyMethod() throws Exception {
        Class<?> transfer = Class.forName("com.guillermomolina.protos.execution.ProtosParallelRuntime$Transfer");
        Method copy = transfer.getDeclaredMethod("copy", Object.class,
                com.guillermomolina.protos.runtime.ProtosActivation.class, IdentityHashMap.class);
        copy.setAccessible(true);
        return copy;
    }
}
