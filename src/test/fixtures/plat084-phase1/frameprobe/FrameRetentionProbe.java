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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.graalvm.polyglot.Context;

import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.BytecodeTier;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.runtime.OptimizedCallTarget;

public final class FrameRetentionProbe {

    private static final int OWNER = 0;
    private static final int READ_CAPTURE = 1;
    private static final int READ_OTHER = 2;
    private static final int CLEAR_OTHER = 3;
    private static final int OTHER_CLEARED = 4;
    private static final int STACK_OWNER = 5;
    private static final int READ_BLOCK = 6;
    private static final int BLOCK_CLEARED = 7;

    private record Program(
            RootCallTarget[] targets,
            boolean scoped) {

        RootCallTarget target(int index) {
            return targets[index];
        }

        Object call(int index, Object... args) {
            return target(index).call(args);
        }
    }

    private record Watch(
            String label,
            WeakReference<Object> reference,
            ReferenceQueue<Object> queue) {}

    private record Snapshot(
            ContinuationResult completed,
            Watch[] slots,
            Watch frame,
            Watch arguments) {}

    private record Capture(
            MaterializedFrame frame,
            Watch[] slots,
            Watch frameWatch,
            Watch arguments) {}

    private record Chain(
            MaterializedFrame leaf,
            Watch[] watches) {}

    private record Detached(
            RootCallTarget code,
            Object value,
            Watch[] watches) {}

    private record StackState(
            ContinuationResult continuation,
            Watch outer,
            Watch inner) {}

    private static Watch watch(String label, Object value) {
        assertNotNull(value);
        var queue = new ReferenceQueue<Object>();

        return new Watch(
            label,
            new WeakReference<>(value, queue),
            queue
        );
    }

    private static void checkpoint(String label) {
        System.out.println("BATCH9_CHECKPOINT=" + label);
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

        // A bounded collection attempt is not a GC guarantee.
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

    private static void sameReferent(Watch watch, Object value) {
        assertNotNull(value, watch.label());
        assertTrue(
            watch.reference().refersTo(value),
            watch.label()
        );
    }

    private static boolean directSlotEdge(
            MaterializedFrame frame, Watch watch) {

        int count = frame.getFrameDescriptor().getNumberOfSlots();

        for (int index = 0; index < count; index++) {
            if (frame.isObject(index)) {
                Object value = frame.getValue(index);

                if (value != null
                        && watch.reference().refersTo(value)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static void reportSlot(
            String phase,
            MaterializedFrame frame,
            Watch watch) {

        System.out.println(
            "STRUCTURE_SLOT_EDGE="
            + phase + ":" + watch.label() + ":"
            + directSlotEdge(frame, watch)
        );
    }

    private static Object[] arguments() {
        Object[] args = new Object[9];

        for (int i = 0; i < args.length; i++) {
            args[i] = new Object();
        }

        return args;
    }

    private static String[] labels(boolean task) {
        return new String[] {
            "invoked-closure",
            "receiver",
            task ? "task" : "method-home",
            task ? "prelude" : "caller",
            "return-home",
            "positional",
            "captured-local",
            "other-root-local",
            "block-local"
        };
    }

    private static void positiveControls()
            throws InterruptedException {

        Object holder = new Object();
        var live = watch("retained-control", holder);
        var dead = watch("release-control", new Object());

        retained("control", holder, live);
        released("control", dead);

        Reference.reachabilityFence(holder);

        checkpoint("positive-controls");
    }

    private static Object[] verifyArgumentArray(
            String role,
            Object[] supplied,
            MaterializedFrame frame) {

        var actual = frame.getArguments();

        assertEquals(supplied.length, actual.length);

        for (int i = 0; i < supplied.length; i++) {
            assertSame(
                supplied[i],
                actual[i],
                role + ":argument:" + i
            );
        }

        System.out.println(
            "ARGUMENT_ARRAY_IDENTITY="
            + role + ":"
            + (supplied == actual ? "SAME" : "DISTINCT")
        );

        return actual;
    }

    private static ContinuationResult suspend(
            Program program,
            Object[] args) {

        var result = (ContinuationResult)
            program.call(OWNER, args);

        assertSame(result.getFrame(), result.getResult());
        verifyArgumentArray(
            "owner", args, result.getFrame()
        );

        return result;
    }

    private static ContinuationResult advance(
            ContinuationResult previous) {

        var next = (ContinuationResult)
            previous.continueWith(null);

        assertSame(previous.getFrame(), next.getFrame());
        assertSame(next.getFrame(), next.getResult());

        return next;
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

    private static void warm(Program program) {
        var args = arguments();
        var first = suspend(program, args);
        var frame = first.getFrame();

        assertSame(args[6], program.call(READ_CAPTURE, frame));
        assertSame(args[7], program.call(READ_OTHER, frame));
        assertSame(args[8], program.call(READ_BLOCK, frame));

        program.call(CLEAR_OTHER, frame);
        assertEquals(true, program.call(OTHER_CLEARED, frame));

        Arrays.fill(
            frame.getArguments(), 6, 9, null
        );

        var second = advance(first);

        assertEquals(
            program.scoped(),
            program.call(BLOCK_CLEARED, frame)
        );

        assertNull(second.continueWith(null));

        compile(program.target(OWNER));
        compile(first.getContinuationCallTarget());
        compile(second.getContinuationCallTarget());

        System.out.println("BATCH9_OWNER_COMPILED=YES");
    }

    private static void verifyHeader(
            MaterializedFrame frame,
            Watch[] slots) {

        var args = frame.getArguments();

        for (int i = 0; i < 6; i++) {
            sameReferent(slots[i], args[i]);
        }

        for (int i = 6; i < args.length; i++) {
            assertNull(args[i]);
        }
    }

    private static Snapshot complete(
            Program program,
            boolean task,
            boolean jit) {

        String role = task ? "task" : "method";
        var args = arguments();
        var names = labels(task);
        var slots = new Watch[args.length];

        for (int i = 0; i < args.length; i++) {
            slots[i] = watch(names[i], args[i]);
        }

        var first = suspend(program, args);
        var frame = first.getFrame();

        var arrayWatch = watch(
            "argument-array", frame.getArguments()
        );

        var frameWatch = watch("declaring-frame", frame);

        if (jit) {
            valid(program.target(OWNER));
            valid(first.getContinuationCallTarget());
        }

        sameReferent(
            slots[6], program.call(READ_CAPTURE, frame)
        );

        sameReferent(
            slots[7], program.call(READ_OTHER, frame)
        );

        sameReferent(
            slots[8], program.call(READ_BLOCK, frame)
        );

        // Remove fixture-only argument aliases to the three locals.
        // This is an experimental intervention, not an ABI proposal.
        Arrays.fill(
            frame.getArguments(), 6, 9, null
        );

        verifyHeader(frame, slots);

        for (int i = 0; i < 6; i++) {
            System.out.println(
                "STRUCTURE_ARGUMENT_EDGE="
                + role + ":" + i + ":" + names[i]
            );
        }

        checkpoint(role + "-abi");

        assertTrue(
            directSlotEdge(frame, slots[8])
        );

        reportSlot(role + "-before-block-end", frame, slots[8]);

        var second = advance(first);

        if (jit) {
            valid(second.getContinuationCallTarget());
        }

        assertEquals(
            program.scoped(),
            program.call(BLOCK_CLEARED, frame)
        );

        if (!program.scoped()) {
            sameReferent(
                slots[8], program.call(READ_BLOCK, frame)
            );
        }

        assertEquals(
            !program.scoped(),
            directSlotEdge(frame, slots[8])
        );

        reportSlot(role + "-after-block-end", frame, slots[8]);

        checkpoint(role + "-block");

        assertNull(second.continueWith(null));

        // A completed continuation still holds its genuine frame.
        assertSame(frame, second.getFrame());
        assertSame(frame, second.getResult());

        sameReferent(arrayWatch, frame.getArguments());

        verifyHeader(frame, slots);

        sameReferent(
            slots[6], program.call(READ_CAPTURE, frame)
        );

        sameReferent(
            slots[7], program.call(READ_OTHER, frame)
        );

        reportSlot(role + "-after-return", frame, slots[6]);
        reportSlot(role + "-after-return", frame, slots[7]);
        reportSlot(role + "-after-return", frame, slots[8]);

        checkpoint(role + "-completed");

        return new Snapshot(
            second, slots, frameWatch, arrayWatch
        );
    }

    private static Watch[] liveWatches(
            Program program,
            Watch[] slots,
            Watch frame,
            Watch args,
            boolean otherCleared) {

        var watches = new ArrayList<Watch>();

        watches.addAll(Arrays.asList(slots).subList(0, 7));

        if (!otherCleared) {
            watches.add(slots[7]);
        }

        if (!program.scoped()) {
            watches.add(slots[8]);
        }

        watches.add(frame);
        watches.add(args);

        return watches.toArray(Watch[]::new);
    }

    private static Capture retainCompletedContinuation(
            Program program,
            boolean task,
            boolean jit) throws InterruptedException {

        String role = task ? "task" : "method";
        var snapshot = complete(program, task, jit);

        retained(
            role + "-completed-continuation",
            snapshot,
            liveWatches(
                program,
                snapshot.slots(),
                snapshot.frame(),
                snapshot.arguments(),
                false
            )
        );

        if (program.scoped()) {
            released(
                role + "-automatic-block-clear",
                snapshot.slots()[8]
            );
        }

        Reference.reachabilityFence(snapshot);

        return new Capture(
            snapshot.completed().getFrame(),
            snapshot.slots(),
            snapshot.frame(),
            snapshot.arguments()
        );
    }

    private static Watch[] exerciseCapture(
            Program program,
            boolean task,
            boolean jit) throws InterruptedException {

        String role = task ? "task" : "method";
        var capture = retainCompletedContinuation(
            program, task, jit
        );

        // No ContinuationResult is deliberately retained here.
        retained(
            role + "-frame-capture-only",
            capture,
            liveWatches(
                program,
                capture.slots(),
                capture.frameWatch(),
                capture.arguments(),
                false
            )
        );

        sameReferent(
            capture.slots()[6],
            program.call(READ_CAPTURE, capture.frame())
        );

        program.call(CLEAR_OTHER, capture.frame());

        assertEquals(
            true,
            program.call(OTHER_CLEARED, capture.frame())
        );

        assertFalse(
            directSlotEdge(
                capture.frame(), capture.slots()[7]
            )
        );

        reportSlot(
            role + "-explicit-clear",
            capture.frame(),
            capture.slots()[7]
        );

        released(
            role + "-explicit-clear",
            capture.slots()[7]
        );

        retained(
            role + "-capture-after-clear",
            capture,
            liveWatches(
                program,
                capture.slots(),
                capture.frameWatch(),
                capture.arguments(),
                true
            )
        );

        checkpoint(role + "-clear");

        var all = new ArrayList<Watch>(
            Arrays.asList(capture.slots())
        );

        all.add(capture.frameWatch());
        all.add(capture.arguments());

        Reference.reachabilityFence(capture);

        return all.toArray(Watch[]::new);
    }

    private static MaterializedFrame completedFrame(
            Program program,
            Object value) {

        var args = arguments();
        args[6] = value;

        var first = suspend(program, args);

        var frame = first.getFrame();

        Arrays.fill(
            frame.getArguments(), 6, 9, null
        );

        var second = advance(first);

        assertNull(second.continueWith(null));

        return second.getFrame();
    }

    private static Chain createChain(Program program) {
        var outer = completedFrame(program, new Object());
        var middle = completedFrame(program, outer);
        var leaf = completedFrame(program, middle);

        assertNotSame(outer, middle);
        assertNotSame(middle, leaf);

        assertSame(
            middle, program.call(READ_CAPTURE, leaf)
        );

        assertSame(
            outer, program.call(READ_CAPTURE, middle)
        );

        return new Chain(
            leaf,
            new Watch[] {
                watch("outer-frame", outer),
                watch("middle-frame", middle),
                watch("leaf-frame", leaf),
                watch(
                    "outer-value",
                    program.call(READ_CAPTURE, outer)
                )
            }
        );
    }

    private static Watch[] exerciseChain(
            Program program) throws InterruptedException {

        var chain = createChain(program);

        retained("transitive", chain, chain.watches());

        assertNotNull(
            program.call(READ_CAPTURE, chain.leaf())
        );

        Reference.reachabilityFence(chain);

        checkpoint("transitive");

        return chain.watches();
    }

    private static Detached detach(
            Program program,
            boolean cell) {

        var frame = completedFrame(program, new Object());
        var value = program.call(READ_CAPTURE, frame);

        return new Detached(
            program.target(OWNER),
            cell ? value : null,
            new Watch[] {
                watch("source-frame", frame),
                watch("source-arguments", frame.getArguments()),
                watch("source-receiver", frame.getArguments()[1]),
                watch("source-captured-value", value)
            }
        );
    }

    private static Watch[] exerciseDetached(
            Program program,
            boolean cell) throws InterruptedException {

        String phase = cell
            ? "cell-control"
            : "code-only-control";

        var detached = detach(program, cell);

        assertSame(program.target(OWNER), detached.code());

        if (cell) {
            sameReferent(
                detached.watches()[3], detached.value()
            );

            released(
                phase,
                Arrays.copyOf(detached.watches(), 3)
            );

            retained(
                phase, detached, detached.watches()[3]
            );

        } else {
            assertNull(detached.value());
            released(phase, detached.watches());
        }

        Reference.reachabilityFence(detached);

        checkpoint(phase);

        return detached.watches();
    }

    private static StackState startStack(Program program) {
        var outer = completedFrame(program, new Object());
        var args = new Object[] {outer};

        var continuation = (ContinuationResult)
            program.call(STACK_OWNER, args);

        assertNull(continuation.getResult());

        var inner = continuation.getFrame();

        var frameArguments = verifyArgumentArray(
            "stack", args, inner
        );

        var outerWatch = watch("stack-outer-frame", outer);
        var innerWatch = watch("stack-inner-frame", inner);

        // Only the live operand should need the outer frame.
        frameArguments[0] = null;

        assertNull(inner.getArguments()[0]);

        assertTrue(
            directSlotEdge(inner, outerWatch),
            "Suspended operand must retain its outer frame"
        );

        reportSlot("stack-suspended", inner, outerWatch);

        return new StackState(
            continuation, outerWatch, innerWatch
        );
    }

    private static boolean resumeStack(
            Program program, StackState state) {

        var outer = (MaterializedFrame)
            state.outer().reference().get();

        assertNotNull(outer);

        var replacement = new Object();

        assertNull(
            state.continuation().continueWith(replacement)
        );

        assertSame(
            replacement,
            program.call(READ_CAPTURE, outer)
        );

        var inner = state.continuation().getFrame();

        boolean edge = directSlotEdge(inner, state.outer());

        reportSlot("stack-completed", inner, state.outer());

        Reference.reachabilityFence(outer);

        return edge;
    }

    private static void warmStack(Program program) {
        var state = startStack(program);

        resumeStack(program, state);

        compile(program.target(STACK_OWNER));
        compile(state.continuation().getContinuationCallTarget());

        System.out.println("BATCH9_STACK_COMPILED=YES");
    }

    private static Watch[] exerciseStack(
            Program program,
            boolean jit) throws InterruptedException {

        var state = startStack(program);

        if (jit) {
            valid(program.target(STACK_OWNER));
            valid(state.continuation().getContinuationCallTarget());
        }

        retained(
            "live-operand",
            state,
            state.outer(),
            state.inner()
        );

        boolean remainingEdge = resumeStack(program, state);

        if (remainingEdge) {
            retained(
                "completed-stack-edge",
                state,
                state.outer()
            );
        } else {
            released(
                "completed-stack-no-visible-edge",
                state.outer()
            );
        }

        Reference.reachabilityFence(state);

        checkpoint("operand-stack");

        return new Watch[] {
            state.outer(),
            state.inner()
        };
    }

    private static <T extends RootNode & BytecodeRootNode>
            Program program(
                BytecodeRootNodes<T> group,
                boolean scoped,
                String tier) {

        assertEquals(8, group.getNodes().size());

        for (var root : group.getNodes()) {
            root.getBytecodeNode().setUncachedThreshold(
                tier.equals("uncached") ? 10000 : 0
            );
        }

        RootCallTarget[] targets = group.getNodes().stream()
            .map(RootNode::getCallTarget)
            .toArray(RootCallTarget[]::new);

        return new Program(targets, scoped);
    }


    private static Program createNumericFrameRoot(
            ProbeLanguage language, String tier) {

        var group = NumericFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(6);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(7);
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

                // The first operand remains live across the yield.
                b.beginRoot();
                b.beginWriteObject(captured);
                b.emitLoadArgument(0);
                b.beginYield();
                b.emitLoadNull();
                b.endYield();
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginBlock();

                var block = b.createLocal("block", null);

                b.beginStoreLocal(block);
                b.emitLoadArgument(8);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(block);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(block);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.endBlock();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();

                b.endRoot();
            }
        );

        return program(group, false, tier);
    }


    private static Program createPrimitiveFrameRoot(
            ProbeLanguage language, String tier) {

        var group = PrimitiveFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(6);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(7);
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

                // The first operand remains live across the yield.
                b.beginRoot();
                b.beginWriteObject(captured);
                b.emitLoadArgument(0);
                b.beginYield();
                b.emitLoadNull();
                b.endYield();
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginBlock();

                var block = b.createLocal("block", null);

                b.beginStoreLocal(block);
                b.emitLoadArgument(8);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(block);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(block);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.endBlock();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();

                b.endRoot();
            }
        );

        return program(group, false, tier);
    }


    private static Program createNumericScopedFrameRoot(
            ProbeLanguage language, String tier) {

        var group = NumericScopedFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(6);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(7);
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

                // The first operand remains live across the yield.
                b.beginRoot();
                b.beginWriteObject(captured);
                b.emitLoadArgument(0);
                b.beginYield();
                b.emitLoadNull();
                b.endYield();
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginBlock();

                var block = b.createLocal("block", null);

                b.beginStoreLocal(block);
                b.emitLoadArgument(8);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(block);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(block);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.endBlock();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();

                b.endRoot();
            }
        );

        return program(group, true, tier);
    }


    private static Program createPrimitiveScopedFrameRoot(
            ProbeLanguage language, String tier) {

        var group = PrimitiveScopedFrameRootGen.create(
            language, BytecodeConfig.DEFAULT, b -> {

                b.beginRoot();

                var captured = b.createLocal("captured", null);
                var other = b.createLocal("other", null);

                b.beginStoreLocal(captured);
                b.emitLoadArgument(6);
                b.endStoreLocal();

                b.beginStoreLocal(other);
                b.emitLoadArgument(7);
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

                // The first operand remains live across the yield.
                b.beginRoot();
                b.beginWriteObject(captured);
                b.emitLoadArgument(0);
                b.beginYield();
                b.emitLoadNull();
                b.endYield();
                b.endWriteObject();
                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();
                b.endRoot();

                b.beginBlock();

                var block = b.createLocal("block", null);

                b.beginStoreLocal(block);
                b.emitLoadArgument(8);
                b.endStoreLocal();

                b.beginRoot();
                b.beginReturn();
                b.beginReadObject(block);
                b.emitLoadArgument(0);
                b.endReadObject();
                b.endReturn();
                b.endRoot();

                b.beginRoot();
                b.beginReturn();
                b.beginIsCleared(block);
                b.emitLoadArgument(0);
                b.endIsCleared();
                b.endReturn();
                b.endRoot();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.endBlock();

                b.beginYield();
                b.emitMaterializeFrame();
                b.endYield();

                b.beginReturn();
                b.emitLoadNull();
                b.endReturn();

                b.endRoot();
            }
        );

        return program(group, true, tier);
    }


    private static Program create(
            ProbeLanguage language,
            String configuration,
            String tier) {

        return switch (configuration) {
            case "numeric-flat" -> createNumericFrameRoot(language, tier);
            case "primitive-flat" -> createPrimitiveFrameRoot(language, tier);
            case "numeric-scoped" -> createNumericScopedFrameRoot(language, tier);
            case "primitive-scoped" -> createPrimitiveScopedFrameRoot(language, tier);
            default -> throw new AssertionError(configuration);
        };
    }

    public static void main(String[] args)
            throws InterruptedException {

        String configuration = args[0];
        String tier = args[1];
        boolean jit = tier.equals("jit");

        assertTrue(
            List.of("uncached", "cached", "jit").contains(tier)
        );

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

                var program = create(
                    language, configuration, tier
                );

                positiveControls();

                if (jit) {
                    warm(program);
                    warmStack(program);
                }

                released(
                    "method-last-capture-dropped",
                    exerciseCapture(program, false, jit)
                );

                released(
                    "task-last-capture-dropped",
                    exerciseCapture(program, true, jit)
                );

                released(
                    "transitive-last-capture-dropped",
                    exerciseChain(program)
                );

                released(
                    "cell-control-dropped",
                    exerciseDetached(program, true)
                );

                released(
                    "code-only-control-dropped",
                    exerciseDetached(program, false)
                );

                released(
                    "operand-stack-owner-dropped",
                    exerciseStack(program, jit)
                );

                var root = (BytecodeRootNode)
                    program.target(OWNER).getRootNode();

                assertEquals(
                    tier.equals("uncached")
                        ? BytecodeTier.UNCACHED
                        : BytecodeTier.CACHED,
                    root.getBytecodeNode().getTier()
                );

                checkpoint("tier");

                System.out.println(
                    "BATCH9_CONFIGURATION=" + configuration
                );

                System.out.println("BATCH9_TIER=" + tier);
                System.out.println("BATCH9_COMPLETED=YES");

                Reference.reachabilityFence(program);

            } finally {
                context.leave();
            }
        }
    }
}
