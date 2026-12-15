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

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

import org.graalvm.polyglot.Context;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.runtime.OptimizedCallTarget;

public final class SplitFrameRetentionProbe {

    private static final int FRAME = 0;
    private static final int ARGUMENTS = 1;
    private static final int CAPTURED = 2;
    private static final int OTHER = 3;
    private static final int HEADER = 4;
    private static final int CONTINUATION = 5;

    private record Watch(
            String label,
            WeakReference<Object> reference,
            ReferenceQueue<Object> queue) {}

    private record Activation(
            Object holder,
            Watch[] watches) {

        MaterializedFrame frame() {
            if (holder instanceof ContinuationResult continuation) {
                return continuation.getFrame();
            }

            return (MaterializedFrame) holder;
        }
    }

    private record Selection(
            Activation retained,
            Watch[] discarded) {}

    private record Program(
            RootCallTarget original,
            RootCallTarget splitOwner,
            RootCallTarget caller,
            RootCallTarget readCaptured,
            RootCallTarget readOther,
            RootCallTarget clearOther,
            RootCallTarget otherCleared,
            boolean jit) {}

    private static final class CallSite extends RootNode {

        @Child private DirectCallNode call;

        CallSite(CallTarget target) {
            super(null);
            this.call = DirectCallNode.create(target);
        }

        @Override
        public Object execute(VirtualFrame frame) {
            return call.call(frame.getArguments());
        }

        RootCallTarget split() {
            assertTrue(call.isCallTargetCloningAllowed());
            assertTrue(call.cloneCallTarget());
            assertTrue(call.isCallTargetCloned());

            assertNotSame(
                call.getCallTarget(),
                call.getClonedCallTarget()
            );

            return (RootCallTarget) call.getClonedCallTarget();
        }
    }

    private static Watch watch(String label, Object value) {
        assertNotNull(value);

        var queue = new ReferenceQueue<Object>();

        return new Watch(
            label,
            new WeakReference<>(value, queue),
            queue
        );
    }

    private static void same(Watch watch, Object value) {
        assertNotNull(value, watch.label());

        assertTrue(
            watch.reference().refersTo(value),
            watch.label()
        );
    }

    private static void checkpoint(String label) {
        System.out.println("BATCH9B_CHECKPOINT=" + label);
    }

    private static void pulse() throws InterruptedException {
        System.gc();
        Thread.sleep(25L);
    }

    private static void retained(
            String phase,
            Object holder,
            Watch... watches) throws InterruptedException {

        pulse();

        for (var watch : watches) {

            assertFalse(
                watch.reference().refersTo(null),
                phase + ":" + watch.label()
            );

            System.out.println(
                "GC_ALIVE_WITH_HOLDER="
                + phase + ":" + watch.label()
            );
        }

        Reference.reachabilityFence(holder);
    }

    private static void released(
            String phase,
            Watch... watches) throws InterruptedException {

        for (int attempt = 0; attempt < 8; attempt++) {

            boolean pending = false;

            for (var watch : watches) {
                pending |= !watch.reference().refersTo(null);
            }

            if (!pending) {
                break;
            }

            pulse();
        }

        for (var watch : watches) {

            boolean cleared = watch.reference().refersTo(null);
            boolean queued = watch.queue().poll() != null;

            assertFalse(queued && !cleared);

            System.out.println(
                (cleared ? "GC_COLLECTED=" : "GC_INCONCLUSIVE=")
                + phase + ":" + watch.label()
                + ":QUEUE=" + queued
            );
        }
    }

    private static boolean directSlotEdge(
            MaterializedFrame frame, Watch watch) {

        int count = frame.getFrameDescriptor().getNumberOfSlots();

        for (int i = 0; i < count; i++) {

            if (frame.isObject(i)) {

                var value = frame.getValue(i);

                if (value != null
                        && watch.reference().refersTo(value)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static Object[] arguments() {
        return new Object[] {
            new Object(),
            new Object(),
            new Object()
        };
    }

    private static ContinuationResult suspend(
            RootCallTarget target,
            Object[] supplied) {

        var continuation = (ContinuationResult)
            target.call(supplied);

        var frame = continuation.getFrame();

        assertSame(frame, continuation.getResult());

        var actual = frame.getArguments();

        assertEquals(supplied.length, actual.length);

        for (int i = 0; i < supplied.length; i++) {
            assertSame(supplied[i], actual[i]);
        }

        System.out.println(
            "SPLIT_ARGUMENT_ARRAY_IDENTITY="
            + (supplied == actual ? "SAME" : "DISTINCT")
        );

        return continuation;
    }

    private static ContinuationResult warm(
            RootCallTarget target) {

        var supplied = arguments();

        var continuation = suspend(target, supplied);

        var actual = continuation.getFrame().getArguments();

        actual[0] = null;
        actual[1] = null;

        assertSame(
            supplied == actual
                ? continuation.getFrame().getArguments()[2]
                : supplied[2],
            actual[2]
        );

        assertNotNull(continuation.continueWith(null));

        return continuation;
    }

    private static void compile(RootCallTarget target) {
        var optimized = (OptimizedCallTarget) target;

        assertTrue(optimized.compile(true));
        assertTrue(optimized.isValidLastTier());
    }

    private static void valid(RootCallTarget target) {
        assertTrue(
            ((OptimizedCallTarget) target).isValidLastTier()
        );
    }

    private static Program setup(
            RootCallTarget[] targets,
            boolean jit) {

        var original = targets[0];

        var callSite = new CallSite(original);
        var caller = callSite.getCallTarget();

        var warmOriginal = warm(caller);

        var splitOwner = callSite.split();

        var originalRoot = original.getRootNode();
        var splitRoot = splitOwner.getRootNode();

        assertNotSame(originalRoot, splitRoot);

        assertSame(
            ((BytecodeRootNode) originalRoot).getRootNodes(),
            ((BytecodeRootNode) splitRoot).getRootNodes()
        );

        assertSame(
            originalRoot.getFrameDescriptor(),
            splitRoot.getFrameDescriptor()
        );

        ((BytecodeRootNode) splitRoot)
            .getBytecodeNode()
            .setUncachedThreshold(0);

        var warmSplit = warm(caller);

        assertSame(
            originalRoot,
            warmOriginal.getContinuationRootNode()
                .getSourceRootNode()
        );

        assertSame(
            splitRoot,
            warmSplit.getContinuationRootNode()
                .getSourceRootNode()
        );

        assertNotSame(
            warmOriginal.getFrame(),
            warmSplit.getFrame()
        );

        assertSame(
            warmOriginal.getFrame().getFrameDescriptor(),
            warmSplit.getFrame().getFrameDescriptor()
        );

        assertNotSame(
            warmOriginal.getContinuationCallTarget(),
            warmSplit.getContinuationCallTarget()
        );

        if (jit) {

            compile(original);
            compile(splitOwner);

            compile(warmOriginal.getContinuationCallTarget());
            compile(warmSplit.getContinuationCallTarget());

            System.out.println(
                "BATCH9B_OWNERS_AND_CONTINUATIONS_COMPILED=YES"
            );
        }

        System.out.println("ACTUAL_SPLIT=YES");
        System.out.println("SHARED_DESCRIPTOR=YES");
        System.out.println("DISTINCT_OWNER_ROOTS=YES");
        System.out.println("DISTINCT_CONTINUATION_TARGETS=YES");

        checkpoint("split-owner");

        return new Program(
            original,
            splitOwner,
            caller,
            targets[1],
            targets[2],
            targets[3],
            targets[4],
            jit
        );
    }

    private static Activation activate(
            Program program,
            boolean split,
            boolean keepContinuation) {

        String role = split ? "clone" : "original";

        var expectedTarget = split
            ? program.splitOwner()
            : program.original();

        if (program.jit()) {
            valid(expectedTarget);
        }

        var supplied = arguments();

        var continuation = suspend(
            split ? program.caller() : program.original(),
            supplied
        );

        assertSame(
            expectedTarget.getRootNode(),
            continuation.getContinuationRootNode()
                .getSourceRootNode()
        );

        if (program.jit()) {
            valid(continuation.getContinuationCallTarget());
        }

        var frame = continuation.getFrame();
        var actual = frame.getArguments();

        var watches = new Watch[] {
            watch(role + "-frame", frame),
            watch(role + "-arguments", actual),
            watch(role + "-captured", supplied[0]),
            watch(role + "-other", supplied[1]),
            watch(role + "-header", supplied[2]),
            watch(role + "-continuation", continuation)
        };

        // Remove only fixture argument aliases to stored locals.
        actual[0] = null;
        actual[1] = null;

        assertNull(actual[0]);
        assertNull(actual[1]);

        same(watches[HEADER], actual[2]);

        same(
            watches[CAPTURED],
            program.readCaptured().call(frame)
        );

        same(
            watches[OTHER],
            program.readOther().call(frame)
        );

        same(
            watches[CAPTURED],
            continuation.continueWith(null)
        );

        assertSame(frame, continuation.getFrame());

        same(watches[ARGUMENTS], frame.getArguments());

        assertTrue(directSlotEdge(frame, watches[CAPTURED]));
        assertTrue(directSlotEdge(frame, watches[OTHER]));

        return new Activation(
            keepContinuation ? continuation : frame,
            watches
        );
    }

    private static void verifyIndependent(
            Activation first,
            Activation second) {

        var a = first.frame();
        var b = second.frame();

        assertNotSame(a, b);

        assertSame(
            a.getFrameDescriptor(),
            b.getFrameDescriptor()
        );

        assertNotSame(a.getArguments(), b.getArguments());

        for (int i : new int[] {CAPTURED, OTHER, HEADER}) {

            var value = first.watches()[i].reference().get();

            assertNotNull(value);

            assertFalse(
                second.watches()[i].reference().refersTo(value)
            );
        }

        for (int i : new int[] {FRAME, CAPTURED, OTHER, HEADER}) {

            assertFalse(
                directSlotEdge(a, second.watches()[i])
            );

            assertFalse(
                directSlotEdge(b, first.watches()[i])
            );
        }

        assertFalse(
            first.watches()[HEADER].reference()
                .refersTo(b.getArguments()[2])
        );

        assertFalse(
            second.watches()[HEADER].reference()
                .refersTo(a.getArguments()[2])
        );

        Reference.reachabilityFence(first);
        Reference.reachabilityFence(second);
    }

    private static Selection select(
            Program program,
            boolean keepSplit,
            boolean keepContinuation,
            String scenario) {

        var original = activate(
            program, false, keepContinuation
        );

        var clone = activate(
            program, true, keepContinuation
        );

        verifyIndependent(original, clone);

        checkpoint(scenario + ":independent");

        return keepSplit
            ? new Selection(clone, original.watches())
            : new Selection(original, clone.watches());
    }

    private static Watch[] exercise(
            Program program,
            boolean keepSplit,
            boolean keepContinuation,
            String scenario) throws InterruptedException {

        var selection = select(
            program,
            keepSplit,
            keepContinuation,
            scenario
        );

        var activation = selection.retained();
        var watches = activation.watches();

        // Both executable owners and their shared descriptor
        // remain live through Program and CallSite.
        released(
            scenario + ":peer-dropped",
            selection.discarded()
        );

        retained(
            scenario + ":retained-owner",
            activation,
            watches[FRAME],
            watches[ARGUMENTS],
            watches[CAPTURED],
            watches[OTHER],
            watches[HEADER]
        );

        if (keepContinuation) {

            retained(
                scenario + ":completed-continuation",
                activation,
                watches[CONTINUATION]
            );

        } else {

            released(
                scenario + ":continuation-not-held",
                watches[CONTINUATION]
            );
        }

        checkpoint(scenario + ":peer-dropped");

        var frame = activation.frame();

        same(
            watches[CAPTURED],
            program.readCaptured().call(frame)
        );

        same(
            watches[OTHER],
            program.readOther().call(frame)
        );

        assertEquals(
            false,
            program.otherCleared().call(frame)
        );

        assertNull(program.clearOther().call(frame));

        assertEquals(
            true,
            program.otherCleared().call(frame)
        );

        assertFalse(directSlotEdge(frame, watches[OTHER]));

        assertTrue(directSlotEdge(frame, watches[CAPTURED]));

        released(
            scenario + ":explicit-clear",
            watches[OTHER]
        );

        retained(
            scenario + ":after-clear",
            activation,
            watches[FRAME],
            watches[ARGUMENTS],
            watches[CAPTURED],
            watches[HEADER]
        );

        checkpoint(scenario + ":clear");

        Reference.reachabilityFence(selection);
        Reference.reachabilityFence(program);

        return watches;
    }

    private static void scenario(
            Program program,
            boolean keepSplit,
            boolean keepContinuation) throws InterruptedException {

        String name =
            (keepSplit ? "clone" : "original")
            + "-"
            + (keepContinuation ? "continuation" : "frame");

        released(
            name + ":all-dropped",
            exercise(
                program,
                keepSplit,
                keepContinuation,
                name
            )
        );

        assertSame(
            program.original().getRootNode().getFrameDescriptor(),
            program.splitOwner().getRootNode().getFrameDescriptor()
        );

        checkpoint(name + ":all-dropped");

        Reference.reachabilityFence(program);
    }


    private static RootCallTarget[] createNumericSerializableFrameRoot(
            ProbeLanguage language) {

        var group = NumericSerializableFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(1);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(captured);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(other);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginClearCapturedLocal(other);
                b.emitLoadArgument(0);
                b.endClearCapturedLocal();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(other);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(captured);
                b.endReturn();

                b.endRoot();
            }
        );

        assertEquals(5, group.getNodes().size());

        for (var root : group.getNodes()) {
            root.getBytecodeNode().setUncachedThreshold(0);
        }

        return group.getNodes().stream()
            .map(RootNode::getCallTarget)
            .toArray(RootCallTarget[]::new);
    }


    private static RootCallTarget[] createPrimitiveSerializableFrameRoot(
            ProbeLanguage language) {

        var group = PrimitiveSerializableFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(0);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(1);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(captured);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(other);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginClearCapturedLocal(other);
                b.emitLoadArgument(0);
                b.endClearCapturedLocal();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(other);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadLocal(captured);
                b.endReturn();

                b.endRoot();
            }
        );

        assertEquals(5, group.getNodes().size());

        for (var root : group.getNodes()) {
            root.getBytecodeNode().setUncachedThreshold(0);
        }

        return group.getNodes().stream()
            .map(RootNode::getCallTarget)
            .toArray(RootCallTarget[]::new);
    }


    public static void main(String[] args)
            throws InterruptedException {

        String configuration = args[0];
        String tier = args[1];

        assertTrue(
            tier.equals("cached") || tier.equals("jit")
        );

        boolean jit = tier.equals("jit");

        try (Context context = Context.newBuilder(ProbeLanguage.ID)
                .allowExperimentalOptions(true)
                .option("engine.Compilation", Boolean.toString(jit))
                .option("engine.BackgroundCompilation", "false")
                .option("engine.MultiTier", "true")
                .option("engine.CompilationFailureAction", "Throw")
                .option("engine.TraceCompilation", Boolean.toString(jit))
                .option("engine.Splitting", "true")
                .option("engine.SplittingAllowForcedSplits", "true")
                .build()) {

            context.initialize(ProbeLanguage.ID);
            context.enter();

            try {
                var language = ProbeLanguage.REF.get(null);

                RootCallTarget[] targets = switch (configuration) {

                    case "numeric" ->
                        createNumericSerializableFrameRoot(language);

                    case "primitive" ->
                        createPrimitiveSerializableFrameRoot(language);

                    default ->
                        throw new AssertionError(configuration);
                };

                var program = setup(targets, jit);

                for (boolean split : new boolean[] {false, true}) {

                    for (boolean continuation :
                            new boolean[] {false, true}) {

                        scenario(program, split, continuation);
                    }
                }

                assertNotSame(
                    program.original().getRootNode(),
                    program.splitOwner().getRootNode()
                );

                assertSame(
                    program.original().getRootNode()
                        .getFrameDescriptor(),
                    program.splitOwner().getRootNode()
                        .getFrameDescriptor()
                );

                checkpoint("code-retained");

                System.out.println(
                    "BATCH9B_CONFIGURATION=" + configuration
                );

                System.out.println("BATCH9B_TIER=" + tier);
                System.out.println("BATCH9B_COMPLETED=YES");

                Reference.reachabilityFence(program);
                Reference.reachabilityFence(targets);

            } finally {
                context.leave();
            }
        }
    }
}
