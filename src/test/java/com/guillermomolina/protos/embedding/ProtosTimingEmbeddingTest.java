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

import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import java.nio.file.Path;
import java.util.Map;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.Test;

/** Explicit, independent per-Context Polyglot Timing grant (PROCESS_IO.md, TIMING.md). */
final class ProtosTimingEmbeddingTest {
    private static final String CORE =
            Path.of("protos", "lib", "core").toAbsolutePath().toString();

    private static final String SOURCE =
            """
            initialTiming: context.hasSlot("timing")
            initialClock: context.hasSlot("clock")
            sample: () => { Integer.recognizes(timing.monotonicNanoseconds()) }
            0
            """;

    private static Context context(boolean timing, boolean clock) {
        return Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE)
                .option("protos.AllowTiming", Boolean.toString(timing))
                .option("protos.AllowClock", Boolean.toString(clock))
                .allowIO(IOAccess.NONE)
                .build();
    }

    private static ProtosEmbeddedProcess embedded(Context context) {
        context.enter();
        try {
            return ProtosLanguageContext.current().embeddedProcessOrNull();
        } finally {
            context.leave();
        }
    }

    private static Value member(Context context, String name) {
        return context.getBindings(ProtosLanguage.ID).getMember(name);
    }

    @Test
    void deniedByDefaultExplicitFalseAndAllowAllAccess() {
        for (Context context : new Context[] {
                Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", CORE)
                        .allowIO(IOAccess.NONE).build(),
                context(false, false),
                Context.newBuilder(ProtosLanguage.ID).option("protos.CoreRoot", CORE)
                        .allowAllAccess(true).build()}) {
            try (context) {
                context.eval(ProtosLanguage.ID, SOURCE);
                assertFalse(member(context, "initialTiming").asBoolean());
                assertTrue(embedded(context).processForTesting().rootTimingForRuntime().isEmpty());
            }
        }
    }

    @Test
    void timingAndClockAreIndependentlyAuthorized() {
        try (Context timingOnly = context(true, false)) {
            timingOnly.eval(ProtosLanguage.ID, SOURCE);
            assertTrue(member(timingOnly, "initialTiming").asBoolean());
            assertFalse(member(timingOnly, "initialClock").asBoolean());
            assertTrue(member(timingOnly, "sample").execute().asBoolean());
        }
        try (Context clockOnly = context(false, true)) {
            clockOnly.eval(ProtosLanguage.ID, SOURCE);
            assertFalse(member(clockOnly, "initialTiming").asBoolean());
            assertTrue(member(clockOnly, "initialClock").asBoolean());
        }
    }

    @Test
    void grantedTimersObservationsAndDeadlineErrorsComposeInOrdinaryProtos() {
        try (Context context = context(true, false)) {
            Value outcome = context.eval(ProtosLanguage.ID,
                    """
                    now: timing.monotonicNanoseconds()
                    elapsed: timing.atNanoseconds(now).value() === null
                    shortWait: timing.atNanoseconds(timing.monotonicNanoseconds() + 1000000).value() === null
                    done: timing.atNanoseconds(0)
                    mirrored: timing.observeUntil(done, timing.monotonicNanoseconds() + 1000000000).value() === null
                    distant: timing.atNanoseconds(timing.monotonicNanoseconds() + 3600000000000)
                    expired: DeadlineExceeded.handle(() => {
                        timing.observeUntil(distant, 0).value()
                        false
                    }, (error) => { (error.parent() === DeadlineExceeded) && (DeadlineExceeded.parent() === Error) })
                    distant.cancel()
                    cancelled: Cancelled.handle(() => { distant.value(); false }, (error) => { true })
                    elapsed && shortWait && mirrored && expired && cancelled
                    """);
            assertTrue(outcome.asBoolean());
            assertEquals(0, embedded(context).processForTesting().rootTimingForRuntime().orElseThrow()
                    .liveRegistrationCountForTesting());
        }
    }

    @Test
    void secondEvaluationAndImportsReceiveNoBootstrapLocalGrant() {
        try (Context context = context(true, false)) {
            ProtosEmbeddedModules.install(context, Map.of("app:timing-probe",
                    "this.hadTiming: context.hasSlot(\"timing\")\n"));
            context.eval(ProtosLanguage.ID,
                    "hadRootTiming: context.hasSlot(\"timing\")\n"
                            + "probe: import(\"app:timing-probe\")\n"
                            + "hadImportedTiming: probe.hadTiming\n0");
            assertTrue(member(context, "hadRootTiming").asBoolean());
            assertFalse(member(context, "hadImportedTiming").asBoolean());
            assertFalse(context.eval(ProtosLanguage.ID, "context.hasSlot(\"timing\")").asBoolean());
        }
    }

    @Test
    void contextCloseAndFatalFailureRetireOnlyTheirOwnGrant() {
        ProtosTimingCapabilityValue survivorGrant;
        try (Context survivor = context(true, false)) {
            survivor.eval(ProtosLanguage.ID, SOURCE);
            survivorGrant = embedded(survivor).processForTesting().rootTimingForRuntime().orElseThrow();
            ProtosTimingCapabilityValue closedGrant;
            try (Context closed = context(true, false)) {
                closed.eval(ProtosLanguage.ID, SOURCE + "pending: timing.atNanoseconds(timing.monotonicNanoseconds() + 3600000000000)\n0\n");
                closedGrant = embedded(closed).processForTesting().rootTimingForRuntime().orElseThrow();
                assertEquals(1, closedGrant.liveRegistrationCountForTesting());
            }
            assertTrue(closedGrant.retiredForRuntime());
            assertEquals(0, closedGrant.liveRegistrationCountForTesting());
            assertFalse(survivorGrant.retiredForRuntime());
            assertTrue(member(survivor, "sample").execute().asBoolean());

            try (Context failing = context(true, false)) {
                failing.eval(ProtosLanguage.ID, SOURCE);
                ProtosTimingCapabilityValue grant =
                        embedded(failing).processForTesting().rootTimingForRuntime().orElseThrow();
                assertThrows(PolyglotException.class,
                        () -> failing.eval(ProtosLanguage.ID, "Error().signal()\n0"));
                assertTrue(grant.retiredForRuntime());
            }
        }
        assertTrue(survivorGrant.retiredForRuntime());
    }
}
