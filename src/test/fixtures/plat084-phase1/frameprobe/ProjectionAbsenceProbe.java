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
import com.oracle.truffle.runtime.OptimizedCallTarget;

public final class ProjectionAbsenceProbe {

    private static final int SOURCE_OWNER = 0;
    private static final int LOCAL_OWNER = 1;
    private static final int READ_CAPTURE = 2;
    private static final int WRITE_CAPTURE = 3;
    private static final int READ_LOCAL = 4;
    private static final int WRITE_LOCAL = 5;

    // Diagnostic outcome only; not a Protos guest value.
    private static final Object MISSING = new Object();

    private static BytecodeRootNodes<NumericFrameRoot> create(
        ProbeLanguage language, boolean cached
    ) {
        var group = NumericFrameRootGen.create(
            language,
            BytecodeConfig.DEFAULT,
            b -> {
                b.beginRoot();

                var source = b.createLocal("source", null);

                b.beginStoreLocal(source);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                // A genuine independent invocation owns this local.
                b.beginRoot();

                var local = b.createLocal("local", null);

                b.beginStoreLocal(local);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                // Arguments:
                // 0: capture admitted by this diagnostic invocation
                // 1: actual declaring frame, or null when discarded
                // 2: result supplied by the diagnostic fallback
                b.beginRoot();
                b.beginReturn();
                b.beginConditional();

                b.emitLoadArgument(0);

                b.beginReadObject(source);
                b.emitLoadArgument(1);
                b.endReadObject();

                b.emitLoadArgument(2);

                b.endConditional();
                b.endReturn();
                b.endRoot();

                // Arguments:
                // 0: capture admitted
                // 1: declaring frame, or null
                // 2: new value
                // 3: diagnostic missing result
                b.beginRoot();

                b.beginIfThen();
                b.emitLoadArgument(0);

                b.beginBlock();

                b.beginWriteObject(source);
                b.emitLoadArgument(1);
                b.emitLoadArgument(2);
                b.endWriteObject();

                b.beginReturn();
                b.emitLoadArgument(2);
                b.endReturn();

                b.endBlock();

                b.endIfThen();

                b.beginReturn();
                b.emitLoadArgument(3);
                b.endReturn();

                b.endRoot();

                // Ordinary capture of a fresh local activation.
                b.beginRoot();
                b.beginReturn();

                b.beginLoadLocalMaterialized(local);
                b.emitLoadArgument(0);
                b.endLoadLocalMaterialized();

                b.endReturn();
                b.endRoot();

                b.beginRoot();

                b.beginStoreLocalMaterialized(local);
                b.emitLoadArgument(0);
                b.emitLoadArgument(1);
                b.endStoreLocalMaterialized();

                b.beginReturn();
                b.emitLoadArgument(1);
                b.endReturn();

                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(local);
                b.endReturn();

                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(source);
                b.endReturn();

                b.endRoot();
            }
        );

        assertEquals(6, group.getNodes().size());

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

    private static ContinuationResult suspend(
        BytecodeRootNodes<NumericFrameRoot> group,
        int root, Object value
    ) {
        var continuation = (ContinuationResult)
            invoke(group, root, value);

        assertSame(
            continuation.getFrame(),
            continuation.getResult()
        );

        return continuation;
    }

    private static void checkpoint(
        boolean report, String name
    ) {
        if (report) {
            System.out.println(
                "PROJECTION_CHECKPOINT=" + name
            );
        }
    }

    private static void sequence(
        BytecodeRootNodes<NumericFrameRoot> group,
        boolean report
    ) {

        var source = suspend(group, SOURCE_OWNER, 42L);
        var sourceFrame = source.getFrame();

        var readTarget = group.getNode(READ_CAPTURE)
            .getCallTarget();

        var writeTarget = group.getNode(WRITE_CAPTURE)
            .getCallTarget();

        assertEquals(
            42L,
            readTarget.call(true, sourceFrame, MISSING)
        );

        assertEquals(
            43L,
            writeTarget.call(
                true, sourceFrame, 43L, MISSING
            )
        );

        assertEquals(
            43L,
            readTarget.call(true, sourceFrame, MISSING)
        );

        checkpoint(report, "ordinary-capture-access");

        // Exactly the same executable, with no source frame.
        assertSame(
            MISSING,
            readTarget.call(false, null, MISSING)
        );

        checkpoint(report, "discarded-capture-read");

        // A supplied fallback is observed without accessing
        // the original frame. This does not implement lookup.
        assertEquals(
            900L,
            readTarget.call(false, null, 900L)
        );

        checkpoint(report, "discarded-capture-fallback");

        assertSame(
            MISSING,
            writeTarget.call(
                false, null, 999L, MISSING
            )
        );

        assertEquals(
            43L,
            readTarget.call(true, sourceFrame, MISSING)
        );

        checkpoint(report, "discarded-capture-write");

        // Two independent real local activations.
        // Neither receives the source frame.
        var first = suspend(group, LOCAL_OWNER, 10L);
        var second = suspend(group, LOCAL_OWNER, 20L);

        assertNotSame(
            first.getFrame(),
            second.getFrame()
        );

        assertNotSame(
            first.getFrame().getFrameDescriptor(),
            sourceFrame.getFrameDescriptor()
        );

        assertEquals(
            10L,
            invoke(group, READ_LOCAL, first.getFrame())
        );

        assertEquals(
            20L,
            invoke(group, READ_LOCAL, second.getFrame())
        );

        checkpoint(report, "fresh-local-activations");

        assertEquals(
            11L,
            invoke(
                group,
                WRITE_LOCAL,
                first.getFrame(),
                11L
            )
        );

        assertEquals(
            11L,
            invoke(group, READ_LOCAL, first.getFrame())
        );

        assertEquals(
            20L,
            invoke(group, READ_LOCAL, second.getFrame())
        );

        assertEquals(
            43L,
            readTarget.call(true, sourceFrame, MISSING)
        );

        checkpoint(report, "independent-local-storage");

        assertEquals(11L, first.continueWith(null));
        assertEquals(20L, second.continueWith(null));
        assertEquals(43L, source.continueWith(null));

        checkpoint(report, "independent-owner-resumption");

        assertEquals(
            12L,
            invoke(
                group,
                WRITE_LOCAL,
                first.getFrame(),
                12L
            )
        );

        assertEquals(
            12L,
            invoke(group, READ_LOCAL, first.getFrame())
        );

        assertSame(
            MISSING,
            readTarget.call(false, null, MISSING)
        );

        assertSame(
            MISSING,
            writeTarget.call(
                false, null, 888L, MISSING
            )
        );

        assertEquals(
            43L,
            readTarget.call(true, sourceFrame, MISSING)
        );

        assertSame(
            readTarget,
            group.getNode(READ_CAPTURE).getCallTarget()
        );

        assertSame(
            writeTarget,
            group.getNode(WRITE_CAPTURE).getCallTarget()
        );

        checkpoint(report, "shared-code-after-return");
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

                    for (int index : new int[] {
                        READ_CAPTURE,
                        WRITE_CAPTURE,
                        READ_LOCAL,
                        WRITE_LOCAL
                    }) {

                        var target = (OptimizedCallTarget)
                            group.getNode(index)
                                .getCallTarget();

                        assertTrue(target.compile(true));
                        assertTrue(target.isValidLastTier());
                    }

                    System.out.println(
                        "PROJECTION_COMPILED_TARGETS=4"
                    );
                }

                sequence(group, true);

                if (jit) {

                    for (int index : new int[] {
                        READ_CAPTURE,
                        WRITE_CAPTURE,
                        READ_LOCAL,
                        WRITE_LOCAL
                    }) {

                        var target = (OptimizedCallTarget)
                            group.getNode(index)
                                .getCallTarget();

                        System.out.println(
                            "PROJECTION_TARGET_VALID="
                            + index + ":"
                            + target.isValidLastTier()
                        );
                    }
                }

                System.out.println("BATCH8_TIER=" + tier);
                System.out.println("BATCH8_CHECKPOINTS=8");
                System.out.println("BATCH8_COMPLETED=YES");

            } finally {
                context.leave();
            }
        }
    }
}
