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

package frameprobe;

import static org.junit.jupiter.api.Assertions.*;

import org.graalvm.polyglot.Context;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.runtime.OptimizedCallTarget;

public final class ContextPresenceProbe {

    private static final int OUTER = 0;
    private static final int INNER = 1;

    private static final int READ_OUTER = 2;
    private static final int READ_INNER = 3;

    private static final int ACCESS_OUTER = 4;
    private static final int ACCESS_INNER = 5;

    private static final int WRITE_OUTER = 6;
    private static final int WRITE_INNER = 7;

    private static final int CLEAR_OUTER = 8;
    private static final int CLEAR_INNER = 9;

    private static final int CLEARED_OUTER = 10;
    private static final int CLEARED_INNER = 11;

    private static final int SELECT = 12;

    // These are diagnostic identities, not Protos runtime values.
    private static final Object MISSING = new Object();
    private static final Object PRESENT_MARKER = new Object();

    private record Activation(
        ContinuationResult outer,
        ContinuationResult inner
    ) {}

    private static BytecodeRootNodes<NumericFrameRoot> create(
        ProbeLanguage language,
        boolean cached
    ) {
        var group = NumericFrameRootGen.create(
            language,
            BytecodeConfig.DEFAULT,
            b -> {
                b.beginRoot();

                var outer = b.createLocal("value", null);

                b.beginStoreLocal(outer);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                b.beginRoot();

                var inner = b.createLocal("value", null);

                b.beginStoreLocal(inner);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginLoadLocalMaterialized(outer);
                b.emitLoadArgument(0);
                b.endLoadLocalMaterialized();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginLoadLocalMaterialized(inner);
                b.emitLoadArgument(0);
                b.endLoadLocalMaterialized();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(outer);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(inner);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginWriteObject(outer);
                b.emitLoadArgument(0);
                b.emitLoadArgument(1);
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginWriteObject(inner);
                b.emitLoadArgument(0);
                b.emitLoadArgument(1);
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginClearCapturedLocal(outer);
                b.emitLoadArgument(0);
                b.endClearCapturedLocal();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginClearCapturedLocal(inner);
                b.emitLoadArgument(0);
                b.endClearCapturedLocal();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(outer);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(inner);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();


                // Arguments:
                // 0: inner frame
                // 1: outer frame
                // 2: diagnostic missing result
                b.beginRoot();
                b.beginReturn();

                b.beginConditional();

                b.beginIsCleared(inner);
                b.emitLoadArgument(0);
                b.endIsCleared();

                b.beginConditional();

                b.beginIsCleared(outer);
                b.emitLoadArgument(1);
                b.endIsCleared();

                b.emitLoadArgument(2);

                b.beginReadObject(outer);
                b.emitLoadArgument(1);
                b.endReadObject();

                b.endConditional();

                b.beginReadObject(inner);
                b.emitLoadArgument(0);
                b.endReadObject();

                b.endConditional();

                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(inner);
                b.endReturn();

                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(outer);
                b.endReturn();

                b.endRoot();
            }
        );

        assertEquals(13, group.getNodes().size());

        for (var node : group.getNodes()) {
            node.getBytecodeNode()
                .setUncachedThreshold(cached ? 0 : 10000);
        }

        return group;
    }

    private static Object invoke(
        BytecodeRootNodes<NumericFrameRoot> group,
        int root,
        Object... arguments
    ) {
        return group.getNode(root)
            .getCallTarget()
            .call(arguments);
    }

    private static Activation activate(
        BytecodeRootNodes<NumericFrameRoot> group,
        long outerValue,
        long innerValue
    ) {
        var outer = (ContinuationResult)
            invoke(group, OUTER, outerValue);

        var inner = (ContinuationResult)
            invoke(group, INNER, innerValue);

        assertSame(outer.getFrame(), outer.getResult());
        assertSame(inner.getFrame(), inner.getResult());

        assertNotSame(
            outer.getFrame(),
            inner.getFrame()
        );

        assertNotSame(
            outer.getFrame().getFrameDescriptor(),
            inner.getFrame().getFrameDescriptor()
        );

        return new Activation(outer, inner);
    }

    private static Object selected(
        BytecodeRootNodes<NumericFrameRoot> group,
        Activation activation
    ) {
        return invoke(
            group, SELECT,
            activation.inner().getFrame(),
            activation.outer().getFrame(),
            MISSING
        );
    }

    private static void verify(
        BytecodeRootNodes<NumericFrameRoot> group,
        boolean outer,
        MaterializedFrame frame,
        Object expected
    ) {
        assertEquals(
            expected,
            invoke(
                group,
                outer ? READ_OUTER : READ_INNER,
                frame
            )
        );

        assertEquals(
            expected,
            invoke(
                group,
                outer ? ACCESS_OUTER : ACCESS_INNER,
                frame
            )
        );

        assertEquals(
            false,
            invoke(
                group,
                outer ? CLEARED_OUTER : CLEARED_INNER,
                frame
            )
        );
    }

    private static void clear(
        BytecodeRootNodes<NumericFrameRoot> group,
        boolean outer,
        MaterializedFrame frame
    ) {
        var root = group.getNode(
            outer ? OUTER : INNER
        );

        var profile = root.getBytecodeNode()
            .getLocals().get(0).getTypeProfile();

        invoke(
            group,
            outer ? CLEAR_OUTER : CLEAR_INNER,
            frame
        );

        assertEquals(
            true,
            invoke(
                group,
                outer ? CLEARED_OUTER : CLEARED_INNER,
                frame
            )
        );

        assertEquals(
            profile,
            root.getBytecodeNode()
                .getLocals().get(0).getTypeProfile()
        );
    }

    private static void checkpoint(
        boolean report, String name
    ) {
        if (report) {
            System.out.println("CONTEXT_CHECKPOINT=" + name);
        }
    }

    private static void sequence(
        BytecodeRootNodes<NumericFrameRoot> group,
        boolean report
    ) {
        var first = activate(group, 41L, 7L);
        var second = activate(group, 84L, 90L);

        var outer = first.outer().getFrame();
        var inner = first.inner().getFrame();

        assertNotSame(
            outer, second.outer().getFrame()
        );

        assertNotSame(
            inner, second.inner().getFrame()
        );

        verify(group, true, outer, 41L);
        verify(group, false, inner, 7L);

        assertEquals(7L, selected(group, first));
        assertEquals(90L, selected(group, second));

        checkpoint(report, "initial-selection");

        clear(group, false, inner);

        assertEquals(41L, selected(group, first));
        assertEquals(90L, selected(group, second));

        checkpoint(report, "removal-reveals-outer");

        invoke(group, WRITE_OUTER, outer, 42L);

        assertEquals(42L, selected(group, first));

        checkpoint(report, "outer-update-visible");

        invoke(
            group, WRITE_INNER, inner, PRESENT_MARKER
        );

        assertSame(
            PRESENT_MARKER, selected(group, first)
        );

        assertEquals(
            false, invoke(group, CLEARED_INNER, inner)
        );

        checkpoint(report, "recreated-nearer-present");

        // A physically present Java null is not a cleared slot.
        // This is a host-level diagnostic, not guest null.
        invoke(group, WRITE_INNER, inner, null);

        assertEquals(
            false, invoke(group, CLEARED_INNER, inner)
        );

        assertNull(
            invoke(group, ACCESS_INNER, inner)
        );

        assertNull(selected(group, first));

        checkpoint(report, "physical-null-distinct-from-clear");

        clear(group, false, inner);
        clear(group, true, outer);

        assertSame(MISSING, selected(group, first));

        assertEquals(90L, selected(group, second));

        checkpoint(report, "lexical-exhaustion");

        invoke(group, WRITE_OUTER, outer, 3.25d);

        assertEquals(3.25d, selected(group, first));

        invoke(group, WRITE_INNER, inner, true);

        assertEquals(true, selected(group, first));

        invoke(group, WRITE_INNER, inner, 123L);

        verify(group, true, outer, 3.25d);
        verify(group, false, inner, 123L);

        checkpoint(report, "primitive-type-transitions");

        assertEquals(
            123L, first.inner().continueWith(null)
        );

        assertEquals(
            3.25d, first.outer().continueWith(null)
        );

        checkpoint(report, "owner-resume-observes-storage");

        clear(group, false, inner);

        assertEquals(3.25d, selected(group, first));

        invoke(group, WRITE_INNER, inner, 456L);

        assertEquals(456L, selected(group, first));

        assertEquals(
            90L, second.inner().continueWith(null)
        );

        assertEquals(
            84L, second.outer().continueWith(null)
        );

        checkpoint(report, "post-return-and-independent-activations");
    }

    public static void main(String[] args) {

        String tier = args[0];

        boolean jit = tier.equals("jit");

        try (Context context = Context.newBuilder(ProbeLanguage.ID)
            .allowExperimentalOptions(true)
            .option("engine.Compilation", Boolean.toString(jit))
            .option("engine.BackgroundCompilation", "false")
            .option("engine.MultiTier", "true")
            .option("engine.CompilationFailureAction", "Throw")
            .option("engine.TraceCompilation", Boolean.toString(jit))
            .build()) {

            context.initialize(ProbeLanguage.ID);
            context.enter();

            try {
                var language = ProbeLanguage.REF.get(null);

                var group = create(
                    language, !tier.equals("uncached")
                );

                if (jit) {
                    sequence(group, false);

                    var target = (OptimizedCallTarget)
                        group.getNode(SELECT).getCallTarget();

                    assertTrue(target.compile(true));
                    assertTrue(target.isValidLastTier());

                    System.out.println(
                        "COMPILED_SELECTION=YES"
                    );
                }

                sequence(group, true);

                if (jit) {
                    var target = (OptimizedCallTarget)
                        group.getNode(SELECT).getCallTarget();

                    System.out.println(
                        "SELECTION_VALID_AFTER_SEQUENCE="
                        + target.isValidLastTier()
                    );
                }

                System.out.println("BATCH7_TIER=" + tier);
                System.out.println("BATCH7_CHECKPOINTS=9");
                System.out.println("BATCH7_COMPLETED=YES");

            } finally {
                context.leave();
            }
        }
    }
}
