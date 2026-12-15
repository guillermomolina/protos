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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosTask;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.bytecode.ContinuationRootNode;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.frame.FrameInstance;
import com.oracle.truffle.api.frame.FrameInstanceVisitor;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.nodes.RootNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * ReadFrameNode-style cold caller recovery.
 *
 * The ordinary dispatcher leaves the caller slot empty until the
 * effective callee requests it. On first demand, a Truffle stack walk
 * recovers the active caller and registers the callee's caller need.
 * Subsequent calls use the existing demand-driven B6 transport.
 *
 * FrameInstance observations and the temporary Frame remain confined to
 * this cold recovery operation while the caller is on the active stack.
 * Only the returned exact ProtosActivation may be retained by the invocation;
 * no frame or wrapper escapes into a B6 caller slot. Escaping captures resolve
 * their owner before returning; this fallback cannot recover a completed frame.
 * The ordinary direct-call
 * path gains no persistent frame, wrapper, or allocation.
 *
 * <p>The active stack is not a source of caller identity after continuation
 * resumption: the original caller frame has returned, and whatever frames
 * now surround the resumed continuation are its resumer, not its caller. A
 * suspended invocation's exact caller is sealed into its B6[3] at the
 * original suspension boundary
 * ({@link ProtosFrameArguments#sealSuspendedCaller}). When this walk finds
 * the invocation executing under a non-semantic (continuation) root, it
 * fails instead of reading any outer frame. There is no synthetic-frame,
 * module, registry or thread-local fallback.
 *
 * <p>A new callee invoked from inside a resumed source caller is different:
 * its immediate physical caller is a {@link ContinuationRootNode} whose
 * source root is the semantic caller. The continuation root's own arguments
 * belong to the continuation calling convention; the caller is the saved
 * source interpreter frame in the first continuation argument, admitted
 * only when its descriptor matches the semantic source root. A continuation root that
 * cannot supply such a frame fails closed and never lends its resumer.
 */
final class ProtosReadCallerFrameNode {

    private record LocatedCaller(
            Frame frame,
            RootNode calleeRoot,
            ProtosActivation activation,
            ProtosActivation.Reference callerReference) {}

    /** Walk outcome for a callee found under a resumed continuation root. */
    private static final LocatedCaller RESUMED_CALLEE =
            new LocatedCaller(null, null, null, null);

    /** Walk outcome for a continuation caller without a valid saved source frame. */
    private static final LocatedCaller INVALID_CONTINUATION_CALLER =
            new LocatedCaller(null, null, null, null);

    private ProtosReadCallerFrameNode() {}

    /**
     * Recovers a missing inherited Prelude without publishing an activation.
     * Only semantic invocations between the requesting frame and the admitted
     * provenance owner acquire the missing transport demand.
     */
    @TruffleBoundary
    static ProtosPrelude resolvePrelude(Object[] currentArguments) {
        ProtosActivation.Reference currentReference =
                ProtosFrameArguments.getCurrentFrameInfo(currentArguments);

        if (currentReference == null) {
            return null;
        }

        List<RootNode> missing = new ArrayList<>();

        Optional<ProtosPrelude> located = Truffle.getRuntime().iterateFrames(
                new FrameInstanceVisitor<Optional<ProtosPrelude>>() {
                    private boolean foundCurrent;

                    @Override
                    public Optional<ProtosPrelude> visitFrame(
                            FrameInstance instance) {
                        if (!(instance.getCallTarget()
                                instanceof RootCallTarget target)) {
                            return null;
                        }

                        RootNode root = target.getRootNode();

                        boolean semantic =
                                (root instanceof ProtosBytecodeRootNode source
                                        && source.isSemanticActivationRoot())
                                || root instanceof ProtosBuiltinCallRootNode;

                        if (!semantic
                                && !(root instanceof ContinuationRootNode)) {
                            return null;
                        }

                        Frame frame = instance.getFrame(
                                FrameInstance.FrameAccess.READ_ONLY);

                        if (root instanceof ContinuationRootNode continuation) {
                            MaterializedFrame saved =
                                    savedSourceFrame(frame, continuation);

                            if (!foundCurrent) {
                                if (saved != null
                                        && ProtosFrameArguments.getCurrentFrameInfo(
                                                saved.getArguments())
                                                        == currentReference) {
                                    // A resumer is not the original caller.
                                    return Optional.empty();
                                }
                                return null;
                            }

                            // The saved source frame owns the provenance.
                            return saved == null
                                    ? Optional.empty()
                                    : Optional.ofNullable(
                                            ProtosFrameArguments.preludeOrNull(
                                                    saved.getArguments()));
                        }

                        Object[] arguments = frame.getArguments();

                        if (!foundCurrent) {
                            if (ProtosFrameArguments.getCurrentFrameInfo(
                                    arguments) != currentReference) {
                                return null;
                            }

                            if (!semantic
                                    || !ProtosFrameArguments.hasActivation(arguments)) {
                                return Optional.empty();
                            }

                            foundCurrent = true;

                            if (ProtosFrameArguments
                                    .inheritsUntransportedCallerPrelude(arguments)) {
                                missing.add(root);
                                return null;
                            }

                            return Optional.ofNullable(
                                    ProtosFrameArguments.preludeOrNull(arguments));
                        }

                        if (!semantic
                                || !ProtosFrameArguments.hasActivation(arguments)) {
                            return null;
                        }

                        ProtosPrelude prelude =
                                ProtosFrameArguments.preludeOrNull(arguments);

                        if (prelude != null) {
                            return Optional.of(prelude);
                        }

                        if (!ProtosFrameArguments
                                .inheritsUntransportedCallerPrelude(arguments)) {
                            // Existing provenance must not be replaced by an
                            // unrelated older physical frame.
                            return Optional.empty();
                        }

                        missing.add(root);
                        return null;
                    }
                });

        if (located == null || located.isEmpty()) {
            return null;
        }

        /*
         * A successful recovery proves the dependency. Learn only on the
         * roots whose current invocations lack the required transport.
         */
        for (RootNode root : missing) {
            if (root instanceof ProtosBytecodeRootNode source) {
                source.requestCallerNeed(
                        ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
            } else if (root instanceof ProtosBuiltinCallRootNode builtin) {
                builtin.requestCallerNeed(
                        ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
            }
        }

        ProtosPrelude prelude = located.get();
        currentReference.setPrelude(prelude);
        return prelude;
    }

    @TruffleBoundary
    static ProtosActivation resolve(Object[] calleeArguments) {
        return resolve(calleeArguments, true);
    }

    /**
     * @param registerCallerDemand whether the callee records
     *     NEEDS_EXACT_ACTIVATION; the suspension seal materializes a live
     *     caller without registering demand merely because a suspension
     *     occurred
     */
    @TruffleBoundary
    static ProtosActivation resolve(
            Object[] calleeArguments, boolean registerCallerDemand) {
        ProtosActivation.Reference calleeReference =
                ProtosFrameArguments.getCurrentFrameInfo(calleeArguments);

        if (calleeReference == null) {
            throw new IllegalStateException(
                    "caller recovery requires an active invocation reference");
        }

        ProtosActivation.Reference knownCaller =
                calleeReference.getCallerInfo();

        if (knownCaller != null && knownCaller.getActivation() != null) {
            if (registerCallerDemand) {
                registerExactCallerNeed(calleeReference.getRootNode());
            }
            return knownCaller.getActivation();
        }

        LocatedCaller located =
                locateCaller(calleeReference, true);

        ProtosActivation caller = located.activation();

        if (caller == null) {
            caller = ProtosFrameArguments.activation(
                    located.frame().getArguments(),
                    registerCallerDemand);
        }

        /*
         * PRootNode.updateCallerFlags / ReadFrameNode:
         * register the missing caller dependency and invalidate
         * incoming direct-call assumptions for subsequent calls.
         */
        if (located.callerReference() != null) {
            calleeReference.setCallerInfo(located.callerReference());
        }

        if (registerCallerDemand) {
            registerExactCallerNeed(located.calleeRoot());
        }

        return caller;
    }

    /**
     * Recover the caller identity without requesting writable
     * access or publishing an activation.
     */
    @TruffleBoundary
    static ProtosActivation.Reference resolveCallerReference(
            ProtosActivation.Reference calleeReference,
            boolean registerCallerDemand) {

        ProtosActivation.Reference caller =
                calleeReference.getCallerInfo();

        if (caller == null) {
            LocatedCaller located =
                    locateCaller(calleeReference, false);
            caller = located.callerReference();

            if (caller != null) {
                calleeReference.setCallerInfo(caller);
            }
        }

        if (caller != null && registerCallerDemand) {
            registerCallerNeed(
                    calleeReference.getRootNode(),
                    ProtosBytecodeRootNode.NEEDS_FRAME_REFERENCE);
        }

        return caller;
    }

    private static LocatedCaller locateCaller(
            ProtosActivation.Reference calleeReference,
            boolean needsActivation) {

        ProtosActivation.Reference knownCaller =
                calleeReference.getCallerInfo();

        LocatedCaller located = Truffle.getRuntime().iterateFrames(
                new FrameInstanceVisitor<LocatedCaller>() {
                    private boolean foundCallee = knownCaller != null;
                    private RootNode calleeRoot = knownCaller != null
                            ? calleeReference.getRootNode()
                            : null;

                    @Override
                    public LocatedCaller visitFrame(
                            FrameInstance instance) {
                        RootNode root = ((RootCallTarget)
                                instance.getCallTarget()).getRootNode();

                        if (!foundCallee) {
                            if (root instanceof ContinuationRootNode continuation) {
                                MaterializedFrame saved = savedSourceFrame(
                                        instance.getFrame(
                                                FrameInstance.FrameAccess.READ_ONLY),
                                        continuation);
                                if (saved != null
                                        && ProtosFrameArguments.getCurrentFrameInfo(
                                                saved.getArguments())
                                                        == calleeReference) {
                                    return RESUMED_CALLEE;
                                }
                                return null;
                            }

                            if (!(root instanceof ProtosBytecodeRootNode semanticRoot
                                            && semanticRoot.isSemanticActivationRoot())
                                    && !(root instanceof ProtosBuiltinCallRootNode)) {
                                return null;
                            }

                            Frame frame = instance.getFrame(
                                    FrameInstance.FrameAccess.READ_ONLY);

                            if (ProtosFrameArguments.getCurrentFrameInfo(
                                    frame.getArguments()) == calleeReference) {
                                foundCallee = true;
                                if (root instanceof ProtosBytecodeRootNode
                                        semantic
                                        && semantic.isSemanticActivationRoot()) {
                                    calleeRoot = semantic;
                                } else if (root instanceof ProtosBuiltinCallRootNode) {
                                    calleeRoot = root;
                                } else {
                                    // Resumed continuation: outer frames are
                                    // its resumer, never its caller.
                                    return RESUMED_CALLEE;
                                }
                            }
                            return null;
                        }

                        if (root instanceof ContinuationRootNode continuation) {
                            Frame frame = instance.getFrame(
                                    FrameInstance.FrameAccess.READ_ONLY);
                            MaterializedFrame saved =
                                    savedSourceFrame(frame, continuation);
                            if (saved == null) {
                                return knownCaller != null
                                        ? null
                                        : INVALID_CONTINUATION_CALLER;
                            }

                            Object[] arguments = saved.getArguments();

                            ProtosActivation.Reference reference =
                                    ProtosFrameArguments.getCurrentFrameInfo(
                                            arguments);

                            if (knownCaller != null
                                    && reference != knownCaller) {
                                return null;
                            }

                            if (!needsActivation) {
                                return new LocatedCaller(
                                        null, calleeRoot, null, reference);
                            }
                            if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
                                return new LocatedCaller(
                                        null,
                                        calleeRoot,
                                        ProtosFrameArguments.publishedActivation(arguments),
                                    ProtosFrameArguments.getCurrentFrameInfo(arguments));
                            }

                            return new LocatedCaller(
                                    saved,
                                    calleeRoot,
                                    null,
                                    ProtosFrameArguments.getCurrentFrameInfo(arguments));
                        }

                        boolean sourceRoot =
                                root instanceof ProtosBytecodeRootNode semantic
                                        && semantic.isSemanticActivationRoot();
                        boolean builtinRoot =
                                root instanceof ProtosBuiltinCallRootNode;

                        if (!sourceRoot && !builtinRoot) {
                            return null;
                        }

                        Frame frame = instance.getFrame(
                                FrameInstance.FrameAccess.READ_ONLY);
                        Object[] arguments = frame.getArguments();

                        if (!ProtosFrameArguments.hasActivation(arguments)) {
                            return null;
                        }

                        ProtosActivation.Reference reference =
                                ProtosFrameArguments.getCurrentFrameInfo(arguments);

                        if (knownCaller != null && reference != knownCaller) {
                            return null;
                        }

                        if (!needsActivation) {
                            return new LocatedCaller(
                                    null, calleeRoot, null, reference);
                        }

                        if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
                            return new LocatedCaller(
                                    null,
                                    calleeRoot,
                                    ProtosFrameArguments.publishedActivation(arguments),
                                    ProtosFrameArguments.getCurrentFrameInfo(arguments));
                        }

                        return new LocatedCaller(
                                instance.getFrame(
                                        FrameInstance.FrameAccess.READ_WRITE),
                                calleeRoot,
                                null,
                                ProtosFrameArguments.getCurrentFrameInfo(arguments));
                    }
                });

        if (located == RESUMED_CALLEE) {
            throw new IllegalStateException(
                    "I115: resumed invocation has no sealed caller;"
                            + " stack recovery cannot identify a returned caller frame");
        }
        if (located == INVALID_CONTINUATION_CALLER) {
            throw new IllegalStateException(
                    "I115: continuation caller has no saved semantic source frame;"
                            + " its resumer cannot stand in for the caller");
        }
        if (located == null) {
            throw new IllegalStateException(
                    "I115: caller frame unavailable for stack recovery");
        }

        return located;
    }

    /**
     * Recover inherited invocation state without publishing the
     * intermediate activations. Only the requested invocation
     * receives a newly materialized activation.
     */
    @TruffleBoundary
    static ProtosActivation.Reference resolveCallerProvenance(
            Object[] currentArguments,
            boolean registerCallerDemand) {

        ProtosActivation.Reference current =
                ProtosFrameArguments.getCurrentFrameInfo(
                        currentArguments);

        if (current == null) {
            throw new IllegalStateException(
                    "provenance recovery requires an active invocation reference");
        }

        List<RootNode> missing = new ArrayList<>();

        var visitor = new FrameInstanceVisitor<ProtosActivation>() {
            private ProtosActivation.Reference previous = current;
            private ProtosActivation.Reference expected =
                    current.getCallerInfo();

            private boolean foundCurrent = expected != null;

            private ProtosPrelude inheritedPrelude;
            private ProtosModuleKey inheritedModuleKey;
            private ProtosTask inheritedTask;

            @Override
            public ProtosActivation visitFrame(FrameInstance instance) {
                if (!(instance.getCallTarget()
                        instanceof RootCallTarget target)) {
                    return null;
                }

                RootNode root = target.getRootNode();
                Frame frame;
                boolean resumed = root instanceof ContinuationRootNode;

                if (root instanceof ContinuationRootNode continuation) {
                    frame = savedSourceFrame(
                            instance.getFrame(
                                    FrameInstance.FrameAccess.READ_ONLY),
                            continuation);

                    if (frame == null) {
                        if (foundCurrent && expected == null) {
                            throw new IllegalStateException(
                                    "continuation has no saved semantic provenance");
                        }
                        return null;
                    }
                } else if ((root instanceof ProtosBytecodeRootNode source
                                && source.isSemanticActivationRoot())
                        || root instanceof ProtosBuiltinCallRootNode) {

                    frame = instance.getFrame(
                            FrameInstance.FrameAccess.READ_ONLY);
                } else {
                    return null;
                }

                Object[] arguments = frame.getArguments();

                if (!ProtosFrameArguments.hasActivation(arguments)) {
                    return null;
                }

                ProtosActivation.Reference reference =
                        ProtosFrameArguments.getCurrentFrameInfo(arguments);

                if (!foundCurrent) {
                    if (reference != current) {
                        return null;
                    }

                    if (resumed) {
                        throw new IllegalStateException(
                                "resumed invocation has no sealed provenance");
                    }

                    foundCurrent = true;
                    return null;
                }

                if (expected != null && reference != expected) {
                    return null;
                }

                if (previous != null) {
                    if (reference != null
                            && previous.getCallerInfo() == null) {
                        previous.setCallerInfo(reference);
                    }

                    if (registerCallerDemand) {
                        missing.add(previous.getRootNode());
                    }
                }

                if (ProtosFrameArguments.hasPublishedActivation(arguments)) {
                    return ProtosFrameArguments.publishedActivation(arguments);
                }

                if (reference == null) {
                    throw new IllegalStateException(
                            "compact caller has no invocation reference");
                }

                ProtosClosureValue closure =
                        ProtosFrameArguments.compactClosure(arguments);

                if (inheritedPrelude == null) {
                    inheritedPrelude =
                            ProtosFrameArguments.preludeOrNull(arguments);
                }

                if (inheritedModuleKey == null) {
                    inheritedModuleKey =
                            closure.definingModuleKeyOrNullForRuntime();
                }

                if (inheritedTask == null) {
                    inheritedTask =
                            ProtosFrameArguments.compactTask(arguments);
                }

                ProtosActivation authority =
                        ProtosFrameArguments.transportedCallerActivation(
                                ProtosFrameArguments.getCallerFrameInfo(arguments));

                if (authority != null) {
                    return authority;
                }

                ProtosActivation knownAuthority =
                        reference.getProvenanceAuthority();

                if (knownAuthority != null) {
                    if (inheritedPrelude == null) {
                        inheritedPrelude = reference.getPrelude();
                    }

                    if (inheritedModuleKey == null) {
                        inheritedModuleKey = reference.getModuleKey();
                    }

                    if (inheritedTask == null) {
                        inheritedTask = reference.getTask();
                    }

                    return knownAuthority;
                }

                expected = reference.getCallerInfo();

                if (expected != null
                        && expected.getProvenanceAuthority() != null) {
                    if (inheritedPrelude == null) {
                        inheritedPrelude = expected.getPrelude();
                    }

                    if (inheritedModuleKey == null) {
                        inheritedModuleKey = expected.getModuleKey();
                    }

                    if (inheritedTask == null) {
                        inheritedTask = expected.getTask();
                    }

                    return expected.getProvenanceAuthority();
                }

                if (resumed) {
                    throw new IllegalStateException(
                            "resumed caller has no sealed provenance");
                }

                previous = reference;
                return null;
            }
        };

        ProtosActivation authority =
                Truffle.getRuntime().iterateFrames(visitor);

        if (authority == null) {
            throw new IllegalStateException(
                    "caller provenance unavailable for stack recovery");
        }

        ProtosActivation.Reference provenance =
                ProtosFrameArguments.recordProvenance(
                        currentArguments,
                        authority,
                        visitor.inheritedPrelude,
                        visitor.inheritedModuleKey,
                        visitor.inheritedTask);

        for (RootNode root : missing) {
            registerCallerNeed(
                    root,
                    ProtosBytecodeRootNode.NEEDS_CALLER_PROVENANCE);
        }

        return provenance;
    }

    private static void registerExactCallerNeed(RootNode root) {
        registerCallerNeed(
                root, ProtosBytecodeRootNode.NEEDS_EXACT_ACTIVATION);
    }

    private static void registerCallerNeed(RootNode root, int need) {
        if (root instanceof ProtosBytecodeRootNode source) {
            source.requestCallerNeed(need);
        } else if (root instanceof ProtosBuiltinCallRootNode builtin) {
            builtin.requestCallerNeed(need);
        }
    }

    /**
     * Same normalization as ProtosDiagnosticTraceCapture: a continuation
     * root's semantic identity is its source root, and its saved interpreter
     * frame is the source invocation's frame. Returns null unless both are
     * genuine semantic activation state.
     */
    private static MaterializedFrame savedSourceFrame(
            Frame continuationFrame, ContinuationRootNode continuation) {
        if (!(continuation.getSourceRootNode() instanceof ProtosBytecodeRootNode semantic)
                || !semantic.isSemanticActivationRoot()) {
            return null;
        }
        Object[] arguments = continuationFrame.getArguments();
        if (arguments.length != 2
                || !(arguments[0] instanceof MaterializedFrame candidate)
                || candidate.getFrameDescriptor() != semantic.getFrameDescriptor()) {
            return null;
        }
        return ProtosFrameArguments.hasActivation(candidate)
                ? candidate : null;
    }
}
