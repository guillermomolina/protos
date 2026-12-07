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

import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.serialization.BytecodeDeserializer;
import com.oracle.truffle.api.bytecode.serialization.BytecodeSerializer;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOError;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Prepared executable code of one compiled source: the Bytecode DSL groups
 * the lowering produced, written as inert bytes and rebuilt without the
 * canonical tree, the lowerer or any root of the compilation that produced
 * them.
 *
 * <p>{@link #capture} writes every group reachable from an entry root through
 * the generated {@code serialize} of that group, together with the static
 * metadata its roots and Closure plans need. {@link #read} admits such bytes
 * for an exactly matching {@link Source} and keeps only inert data: the
 * admitted Source, the root and plan metadata, and each group's payload.
 * {@link LocalGroups} is the executable side: it belongs to one Context,
 * rebuilds a group with the generated {@code deserialize} only when a member
 * of it is first required, and reuses it afterwards. Roots, call targets and
 * plans are never shared between Contexts.
 *
 * <p>Within a group, a Closure creation refers to its prepared plan through a
 * {@link ProtosClosureExecutionPlanCell}; the bytes identify that cell by the
 * position of its root in the group. A selected callback holder refers to
 * the entry root of another, independently lowered group; that group is
 * rebuilt first.
 */
final class ProtosPreparedCode {
    private static final int MAGIC = 0x50524550;
    private static final int FORMAT_VERSION = 2;

    /* The closed set of constant representations. */
    static final byte TAG_NULL_VALUE = 1;
    static final byte TAG_HOST_STRING = 2;
    static final byte TAG_TRUFFLE_STRING = 3;
    static final byte TAG_LONG = 4;
    static final byte TAG_DOUBLE = 5;
    static final byte TAG_BOOLEAN = 6;
    static final byte TAG_INTEGER = 7;
    static final byte TAG_BIG_INTEGER = 8;
    static final byte TAG_LONG_ARRAY = 9;
    static final byte TAG_SOURCE = 10;
    static final byte TAG_SOURCE_SECTION = 11;
    static final byte TAG_STRING_VALUE = 12;
    static final byte TAG_ROOT_OBJECT = 13;
    static final byte TAG_NAMED_LOOKUP = 14;
    static final byte TAG_NAMED_RESOLVE_WRITE = 15;
    static final byte TAG_SLOT_ASSIGN_RESOLVED = 16;
    static final byte TAG_PLAN_CELL = 17;
    static final byte TAG_SELECTED_CALLBACK = 18;

    private static final byte KIND_NONE = 0;
    private static final byte KIND_TOP_LEVEL = 1;
    private static final byte KIND_CLOSURE = 2;

    /** One planned root: the prepared code, its group and its position in that group. */
    record Member(ProtosPreparedCode code, int group, int member) {}

    /** Static facts of one root; never dynamic execution state. */
    private record RootMetadata(
            boolean semanticActivationRoot,
            boolean loweredAfterStandardPublication,
            boolean provablyNonSuspendingBody,
            boolean taskObservationProvenAbsent,
            boolean returnHomeProvenUnobservable,
            ProtosBytecodeRootNode.LexicalFrameLayout lexicalFrameLayout,
            byte kind,
            int sectionStart,
            int sectionLength) {}

    /** Static facts of one prepared Closure plan. */
    private record PlanMetadata(
            ProtosClosureExecutionPlan.Template template) {

        PlanMetadata(
                Member member,
                ProtosClosureExecutionPlan.DefinitionMetadata definition,
                List<String> capturedCellNames,
                List<Integer> creatorCellIndices,
                boolean mayObserveReturnHome) {
            this(new ProtosClosureExecutionPlan.Template(
                    definition,
                    capturedCellNames,
                    creatorCellIndices,
                    member.code().source(),
                    mayObserveReturnHome,
                    member));
        }

        Member member() {
            return template.preparedMember();
        }

        ProtosClosureExecutionPlan.DefinitionMetadata definition() {
            return template.definitionMetadata();
        }

        List<String> capturedCellNames() {
            return template.capturedCellNamesForTooling();
        }

        List<Integer> creatorCellIndices() {
            return template.creatorCellIndicesForTooling();
        }

        boolean mayObserveReturnHome() {
            return template.mayObserveReturnHome();
        }
    }

    private record Group(
            RootMetadata[] roots,
            PlanMetadata[] plans,
            int[] selectedCallbacks,
            byte[] payload) {}

    private final Source source;
    private final int entryMember;
    private final Group[] groups;
    private final Member[] selectedCallbacks;
    /*
     * Only for the prepared standard Object: the admitted inert code of the Context-local
     * projection of each initial member that the Object publication installs, by member of the
     * entry group. Assigned once by readObject before this code is returned; empty otherwise.
     */
    private volatile Map<Integer, ProtosPreparedCode> objectProjections = Map.of();

    private ProtosPreparedCode(
            Source source, int entryMember, Group[] groups, Member[] selectedCallbacks) {
        this.source = source;
        this.entryMember = entryMember;
        this.groups = groups;
        this.selectedCallbacks = selectedCallbacks;
    }

    Source source() {
        return source;
    }

    int groupCount() {
        return groups.length;
    }

    // Writing --------------------------------------------------------------------------------

    /**
     * The prepared bytes of every group reachable from {@code entry}, compiled from {@code
     * source}. The lowering is not repeated: each group is replayed by its own generated
     * serialization. Nothing of the compilation is retained once this returns.
     */
    @TruffleBoundary
    static byte[] capture(ProtosBytecodeRootNode entry, Source source) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(source, "source");
        return new Writer(source).write(entry, null);
    }

    /**
     * The prepared bytes of the groups of an independently lowered Closure {@code plan}, whose
     * activation root is the entry of its own group. Nothing creates that Closure inside the
     * group, so the entry member is recorded with {@code plan} before the group is written;
     * otherwise this is exactly {@link #capture(ProtosBytecodeRootNode, Source)}.
     */
    @TruffleBoundary
    static byte[] capture(ProtosClosureExecutionPlan plan) {
        Objects.requireNonNull(plan, "plan");
        Source source = plan.source().orElseThrow(
                () -> new IllegalArgumentException("a prepared Closure plan has no Source"));
        return new Writer(source).write(plan.bytecodeActivationRootForInspection(), plan);
    }

    private static final class GroupDraft {
        final int id;
        final BytecodeRootNodes<ProtosBytecodeRootNode> nodes;
        final IdentityHashMap<ProtosBytecodeRootNode, Integer> positions = new IdentityHashMap<>();
        final TreeMap<Integer, ProtosClosureExecutionPlan> plans = new TreeMap<>();
        final IdentityHashMap<ProtosClosureExecutionPlanCell, Integer> cells = new IdentityHashMap<>();
        final Map<Integer, ProtosClosureExecutionPlanCell> cellOfMember = new TreeMap<>();
        final LinkedHashSet<Integer> selectedCallbacks = new LinkedHashSet<>();
        byte[] payload;

        GroupDraft(int id, BytecodeRootNodes<ProtosBytecodeRootNode> nodes) {
            this.id = id;
            this.nodes = nodes;
            List<ProtosBytecodeRootNode> roots = nodes.getNodes();
            for (int index = 0; index < roots.size(); index++) {
                positions.put(roots.get(index), index);
            }
        }
    }

    /** One write session; it holds the compilation's roots and plans only while it runs. */
    private static final class Writer implements BytecodeSerializer {
        private final Source source;
        private final IdentityHashMap<BytecodeRootNodes<?>, GroupDraft> groups = new IdentityHashMap<>();
        private final List<GroupDraft> order = new ArrayList<>();
        private final ArrayDeque<GroupDraft> pending = new ArrayDeque<>();
        private final IdentityHashMap<ProtosSelectedCallbackPlan, Integer> holders = new IdentityHashMap<>();
        private final List<int[]> holderMembers = new ArrayList<>();
        private GroupDraft current;

        Writer(Source source) {
            this.source = source;
        }

        byte[] write(ProtosBytecodeRootNode entry, ProtosClosureExecutionPlan entryPlan) {
            GroupDraft entryGroup = draft(groupOf(entry));
            Integer entryMember = entryGroup.positions.get(entry);
            if (entryPlan != null) {
                recordPlan(entryGroup, entryMember, entryPlan);
            }
            while (!pending.isEmpty()) {
                current = pending.removeFirst();
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try {
                    current.nodes.serialize(new DataOutputStream(bytes), this);
                } catch (IOException | IOError failure) {
                    throw new IllegalStateException(failure(current.id) + ": cannot be written", failure);
                } catch (RuntimeException failure) {
                    throw new IllegalStateException(failure(current.id) + ": " + failure.getMessage(), failure);
                }
                current.payload = bytes.toByteArray();
            }
            current = null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try {
                DataOutputStream out = new DataOutputStream(bytes);
                out.writeInt(MAGIC);
                out.writeInt(FORMAT_VERSION);
                writeSourceIdentity(out, source);
                out.writeInt(entryMember);
                out.writeInt(order.size());
                out.writeInt(holderMembers.size());
                for (int[] holder : holderMembers) {
                    out.writeInt(holder[0]);
                    out.writeInt(holder[1]);
                }
                for (GroupDraft group : order) {
                    writeGroup(out, group);
                }
                out.flush();
            } catch (IOException impossible) {
                throw new IllegalStateException(impossible);
            }
            return bytes.toByteArray();
        }

        private String failure(int group) {
            return "prepared code of " + source.getName() + ", group " + group;
        }

        private GroupDraft draft(BytecodeRootNodes<ProtosBytecodeRootNode> nodes) {
            GroupDraft existing = groups.get(nodes);
            if (existing != null) {
                return existing;
            }
            GroupDraft created = new GroupDraft(order.size(), nodes);
            groups.put(nodes, created);
            order.add(created);
            pending.addLast(created);
            return created;
        }

        @Override
        public void serialize(SerializerContext context, DataOutput out, Object object) throws IOException {
            if (object instanceof ProtosClosureExecutionPlanCell cell) {
                out.writeByte(TAG_PLAN_CELL);
                out.writeInt(cellMember(cell));
            } else if (object instanceof ProtosSelectedCallbackPlan holder) {
                out.writeByte(TAG_SELECTED_CALLBACK);
                int id = holder(holder);
                current.selectedCallbacks.add(id);
                out.writeInt(id);
            } else {
                writeConstant(out, object);
            }
        }

        private int cellMember(ProtosClosureExecutionPlanCell cell) {
            Integer known = current.cells.get(cell);
            if (known != null) {
                return known;
            }
            ProtosClosureExecutionPlan plan = cell.plan();
            ProtosBytecodeRootNode root = plan.bytecodeActivationRootForInspection();
            if (root.getRootNodes() != current.nodes) {
                throw new IllegalStateException("a plan cell refers to a root of another group");
            }
            int member = current.positions.get(root);
            if (current.cellOfMember.putIfAbsent(member, cell) != null) {
                throw new IllegalStateException("two plan cells represent member " + member);
            }
            recordPlan(current, member, plan);
            current.cells.put(cell, member);
            return member;
        }

        private int holder(ProtosSelectedCallbackPlan holder) {
            Integer known = holders.get(holder);
            if (known != null) {
                return known;
            }
            ProtosClosureExecutionPlan plan = holder.preparedPlan();
            ProtosBytecodeRootNode root = plan.bytecodeActivationRootForInspection();
            GroupDraft group = draft(groupOf(root));
            int member = group.positions.get(root);
            recordPlan(group, member, plan);
            int id = holderMembers.size();
            holderMembers.add(new int[] {group.id, member});
            holders.put(holder, id);
            return id;
        }

        private static void recordPlan(GroupDraft group, int member, ProtosClosureExecutionPlan plan) {
            ProtosClosureExecutionPlan previous = group.plans.putIfAbsent(member, plan);
            if (previous != null && previous != plan) {
                throw new IllegalStateException("two plans represent member " + member);
            }
        }

        private void writeConstant(DataOutput out, Object object) throws IOException {
            if (object instanceof String text) {
                out.writeByte(TAG_HOST_STRING);
                writeChars(out, text);
            } else if (object instanceof TruffleString text) {
                if (!text.isCompatibleToUncached(TruffleString.Encoding.UTF_16)) {
                    throw new IllegalArgumentException(
                            "prepared code admits only UTF-16 TruffleString constants");
                }
                out.writeByte(TAG_TRUFFLE_STRING);
                writeChars(out, text.toJavaStringUncached());
            } else if (object instanceof Long value) {
                out.writeByte(TAG_LONG);
                out.writeLong(value);
            } else if (object instanceof Double value) {
                out.writeByte(TAG_DOUBLE);
                out.writeLong(Double.doubleToRawLongBits(value));
            } else if (object instanceof Boolean value) {
                out.writeByte(TAG_BOOLEAN);
                out.writeBoolean(value);
            } else if (object instanceof Integer value) {
                out.writeByte(TAG_INTEGER);
                out.writeInt(value);
            } else if (object instanceof BigInteger value) {
                out.writeByte(TAG_BIG_INTEGER);
                byte[] magnitude = value.toByteArray();
                out.writeInt(magnitude.length);
                out.write(magnitude);
            } else if (object instanceof long[] values) {
                out.writeByte(TAG_LONG_ARRAY);
                out.writeInt(values.length);
                for (long value : values) {
                    out.writeLong(value);
                }
            } else if (object instanceof Source value) {
                requireCapturedSource(value);
                out.writeByte(TAG_SOURCE);
            } else if (object instanceof SourceSection section) {
                if (!section.isAvailable()) {
                    throw new IllegalArgumentException("prepared code cannot represent an unavailable SourceSection");
                }
                requireCapturedSource(section.getSource());
                out.writeByte(TAG_SOURCE_SECTION);
                out.writeInt(section.getCharIndex());
                out.writeInt(section.getCharLength());
            } else if (object instanceof ProtosStringValue value) {
                out.writeByte(TAG_STRING_VALUE);
                writeChars(out, value.value());
            } else if (object == ProtosNullValue.INSTANCE) {
                out.writeByte(TAG_NULL_VALUE);
            } else if (object == ProtosObjectValue.rootObject()) {
                out.writeByte(TAG_ROOT_OBJECT);
            } else if (object == ProtosNamedLexicalAccess.LOOKUP) {
                out.writeByte(TAG_NAMED_LOOKUP);
            } else if (object == ProtosNamedLexicalAccess.RESOLVE_WRITE) {
                out.writeByte(TAG_NAMED_RESOLVE_WRITE);
            } else if (object == ProtosSlotMutation.ASSIGN_RESOLVED) {
                out.writeByte(TAG_SLOT_ASSIGN_RESOLVED);
            } else {
                throw new IllegalArgumentException("prepared code cannot represent a constant of type "
                        + (object == null ? "null" : object.getClass().getName()));
            }
        }

        private void requireCapturedSource(Source value) {
            if (value != source && !value.equals(source)) {
                throw new IllegalArgumentException("a constant refers to another Source: " + value.getName());
            }
        }

        private void writeGroup(DataOutputStream out, GroupDraft group) throws IOException {
            List<ProtosBytecodeRootNode> roots = group.nodes.getNodes();
            /*
             * Exact root positions are part of the static metadata. The roots
             * of the compilation materialize their lazy source information
             * here, during preparation, never during a guest invocation.
             */
            group.nodes.ensureSourceInformation();
            out.writeInt(roots.size());
            for (int index = 0; index < roots.size(); index++) {
                writeRoot(out, roots.get(index), group.plans.containsKey(index), group.id);
            }
            out.writeInt(group.plans.size());
            for (Map.Entry<Integer, ProtosClosureExecutionPlan> planned : group.plans.entrySet()) {
                out.writeInt(planned.getKey());
                writePlan(out, planned.getValue());
            }
            out.writeInt(group.selectedCallbacks.size());
            for (int holder : group.selectedCallbacks) {
                out.writeInt(holder);
            }
            out.writeInt(group.payload.length);
            out.write(group.payload);
        }

        private void writeRoot(
                DataOutputStream out, ProtosBytecodeRootNode root, boolean planned, int group)
                throws IOException {
            out.writeBoolean(root.isSemanticActivationRoot());
            out.writeBoolean(root.loweredAfterStandardPublication());
            out.writeBoolean(root.provablyNonSuspendingBody());
            out.writeBoolean(root.taskObservationProvenAbsent());
            out.writeBoolean(root.returnHomeProvenUnobservable());
            ProtosBytecodeRootNode.LexicalFrameLayout layout = root.lexicalFrameLayoutOrNull();
            out.writeBoolean(layout != null);
            if (layout != null) {
                out.writeInt(layout.size());
                for (int index = 0; index < layout.size(); index++) {
                    writeChars(out, layout.name(index));
                    out.writeBoolean(layout.isCell(index));
                    out.writeBoolean(layout.isParameter(index));
                    out.writeInt(layout.ordinal(index));
                }
                out.writeInt(layout.region());
            }
            byte kind = !root.isSemanticActivationRoot()
                    ? KIND_NONE
                    : planned ? KIND_CLOSURE : KIND_TOP_LEVEL;
            out.writeByte(kind);
            if (kind == KIND_NONE) {
                return;
            }
            SourceSection section = root.getSourceSection();
            if (section == null || !section.isAvailable()) {
                throw new IllegalStateException(failure(group) + ": a semantic root has no source position");
            }
            requireCapturedSource(section.getSource());
            ProtosDiagnosticRootIdentity.Span recorded = root.diagnosticRootSpan();
            if (recorded != null
                    && (recorded.start() != section.getCharIndex()
                            || recorded.length() != section.getCharLength()
                            || !recorded.kind().equals(kindName(kind)))) {
                throw new IllegalStateException(
                        failure(group) + ": the diagnostic root identity differs from the root position");
            }
            out.writeInt(section.getCharIndex());
            out.writeInt(section.getCharLength());
        }

        private static void writePlan(DataOutputStream out, ProtosClosureExecutionPlan plan)
                throws IOException {
            ProtosClosureExecutionPlan.DefinitionMetadata definition = plan.definitionMetadataForRuntime();
            out.writeInt(definition.span().startOffset());
            out.writeInt(definition.span().endOffset());
            out.writeInt(definition.parameters().size());
            for (ProtosClosureExecutionPlan.DefinitionMetadata.Parameter parameter : definition.parameters()) {
                writeChars(out, parameter.name());
                out.writeBoolean(parameter.rest());
                out.writeBoolean(parameter.hasDefault());
            }
            List<String> names = plan.capturedCellNamesForTooling();
            out.writeInt(names.size());
            for (String name : names) {
                writeChars(out, name);
            }
            List<Integer> indices = plan.creatorCellIndicesForTooling();
            out.writeInt(indices.size());
            for (int index : indices) {
                out.writeInt(index);
            }
            out.writeBoolean(!plan.returnHomeProvenUnobservableForRuntime());
        }
    }

    /*
     * The generated root declares its group with a wildcard; every group of
     * this interpreter holds ProtosBytecodeRootNode roots only.
     */
    @SuppressWarnings("unchecked")
    private static BytecodeRootNodes<ProtosBytecodeRootNode> groupOf(ProtosBytecodeRootNode root) {
        return (BytecodeRootNodes<ProtosBytecodeRootNode>) root.getRootNodes();
    }

    private static void writeChars(DataOutput out, String text) throws IOException {
        out.writeInt(text.length());
        out.writeChars(text);
    }

    private static void writeSourceIdentity(DataOutput out, Source source) throws IOException {
        out.writeUTF(contentDigest(source));
        out.writeInt(source.getLength());
    }

    private static String contentDigest(Source source) {
        return ProtosCompilerFrontend.sha256(
                source.getCharacters().toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String kindName(byte kind) {
        return kind == KIND_CLOSURE
                ? ProtosDiagnosticRootIdentity.CLOSURE
                : ProtosDiagnosticRootIdentity.TOP_LEVEL;
    }

    // Reading --------------------------------------------------------------------------------

    /**
     * Admits prepared {@code bytes} for {@code source}, whose characters must be exactly those
     * the bytes were written from. Every count, position and reference is checked here; the
     * group payloads are checked when a Context rebuilds them.
     *
     * @throws IllegalArgumentException when the bytes are incomplete, inconsistent, of another
     *     format version or of another source content
     */
    @TruffleBoundary
    static ProtosPreparedCode read(byte[] bytes, Source source) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(source, "source");
        try {
            return new Reader(bytes).read(source);
        } catch (IOException incomplete) {
            throw new IllegalArgumentException("incomplete prepared code", incomplete);
        }
    }

    /**
     * Admits the prepared standard Object {@code initial} for {@code source} together with its
     * post-publication {@code projections}, by member of its entry group. Each projection must
     * be prepared code of the same source content whose entry is a Closure root with the
     * definition, signature, captures, return-home fact and position of the initial member it
     * projects. The projections stay inert: no root of them is built here.
     *
     * @throws IllegalArgumentException when any of the bytes are invalid or a projection does not
     *     correspond to its initial member
     */
    @TruffleBoundary
    static ProtosPreparedCode readObject(
            byte[] initial, Map<Integer, byte[]> projections, Source source) {
        Objects.requireNonNull(projections, "projections");
        ProtosPreparedCode code = read(initial, source);
        Map<Integer, ProtosPreparedCode> admitted = new TreeMap<>();
        for (Map.Entry<Integer, byte[]> projection : projections.entrySet()) {
            ProtosPreparedCode variant = read(projection.getValue(), source);
            code.requireProjection(projection.getKey(), variant);

            // The independently serialized post-publication entry
            // implements the same logical Closure as the initial
            // member. Admission has already verified their static
            // definition metadata and their publication phases.
            //
            // Retain the initial inert template identity, exactly
            // as ordinary language-owned executable projections do.
            // The variant still owns its distinct serialized group,
            // root metadata, bytecode and physical entry position.
            variant.groups[0].plans[variant.entryMember] =
                    code.groups[0].plans[projection.getKey()];

            admitted.put(projection.getKey(), variant);
        }
        code.objectProjections = Map.copyOf(admitted);
        return code;
    }

    private void requireProjection(int member, ProtosPreparedCode projection) {
        Group initial = groups[0];
        if (member < 0 || member >= initial.plans.length || initial.plans[member] == null) {
            throw new IllegalArgumentException("Object projection of member " + member + " without a plan");
        }
        Group entry = projection.groups[0];
        PlanMetadata expected = initial.plans[member];
        PlanMetadata actual = entry.plans[projection.entryMember];
        if (actual == null) {
            throw new IllegalArgumentException("Object projection of member " + member + " has no entry plan");
        }
        RootMetadata expectedRoot = initial.roots[member];
        RootMetadata actualRoot = entry.roots[projection.entryMember];
        if (expectedRoot.loweredAfterStandardPublication()
                || !actualRoot.loweredAfterStandardPublication()) {
            throw new IllegalArgumentException(
                    "Object projection has an invalid publication phase");
        }
        boolean same = expected.definition().span().startOffset() == actual.definition().span().startOffset()
                && expected.definition().span().endOffset() == actual.definition().span().endOffset()
                && expected.definition().parameters().equals(actual.definition().parameters())
                && expected.capturedCellNames().equals(actual.capturedCellNames())
                && expected.creatorCellIndices().equals(actual.creatorCellIndices())
                && expected.mayObserveReturnHome() == actual.mayObserveReturnHome()
                && expectedRoot.kind() == actualRoot.kind()
                && expectedRoot.sectionStart() == actualRoot.sectionStart()
                && expectedRoot.sectionLength() == actualRoot.sectionLength();
        if (!same) {
            throw new IllegalArgumentException("Object projection of member " + member + " differs from it");
        }
    }

    /**
     * The admitted post-publication projection of the prepared standard Object member {@code
     * member}, or {@code null} when {@code member} has none.
     */
    ProtosPreparedCode objectProjectionOrNull(Member member) {
        if (member.code() != this || member.group() != 0) {
            return null;
        }
        return objectProjections.get(member.member());
    }

    private static final class Reader {
        private final ByteArrayInputStream bytes;
        private final DataInputStream in;

        Reader(byte[] bytes) {
            this.bytes = new ByteArrayInputStream(bytes);
            this.in = new DataInputStream(this.bytes);
        }

        ProtosPreparedCode read(Source source) throws IOException {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("not prepared code");
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                throw new IllegalArgumentException("unknown prepared code format version " + version);
            }
            String digest = in.readUTF();
            int length = in.readInt();
            if (length != source.getLength() || !digest.equals(contentDigest(source))) {
                throw new IllegalArgumentException("prepared code belongs to another source content");
            }
            int entryMember = in.readInt();
            int groupCount = count();
            if (groupCount == 0) {
                throw new IllegalArgumentException("prepared code has no group");
            }
            int holderCount = count();
            int[][] holderPositions = new int[holderCount][];
            for (int holder = 0; holder < holderCount; holder++) {
                int group = in.readInt();
                int member = in.readInt();
                if (group <= 0 || group >= groupCount) {
                    throw new IllegalArgumentException("invalid selected callback group " + group);
                }
                holderPositions[holder] = new int[] {group, member};
            }
            ProtosPreparedCode code = new ProtosPreparedCode(
                    source, entryMember, new Group[groupCount], new Member[holderCount]);
            for (int group = 0; group < groupCount; group++) {
                code.groups[group] = readGroup(code, group, holderCount);
            }
            if (entryMember < 0 || entryMember >= code.groups[0].roots.length) {
                throw new IllegalArgumentException("invalid entry member " + entryMember);
            }
            for (int holder = 0; holder < holderCount; holder++) {
                int group = holderPositions[holder][0];
                int member = holderPositions[holder][1];
                if (member < 0 || member >= code.groups[group].plans.length
                        || code.groups[group].plans[member] == null) {
                    throw new IllegalArgumentException("invalid selected callback member " + member);
                }
                code.selectedCallbacks[holder] = code.groups[group].plans[member].member();
            }
            if (bytes.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after prepared code");
            }
            return code;
        }

        /** A non-negative count that cannot exceed the bytes still unread. */
        private int count() throws IOException {
            int count = in.readInt();
            if (count < 0 || count > bytes.available()) {
                throw new IllegalArgumentException("invalid prepared code count " + count);
            }
            return count;
        }

        private String chars() throws IOException {
            int length = in.readInt();
            if (length < 0 || length > bytes.available() / 2) {
                throw new IllegalArgumentException("invalid prepared code text length " + length);
            }
            char[] chars = new char[length];
            for (int index = 0; index < length; index++) {
                chars[index] = in.readChar();
            }
            return new String(chars);
        }

        private Group readGroup(ProtosPreparedCode code, int group, int holderCount) throws IOException {
            int rootCount = count();
            if (rootCount == 0) {
                throw new IllegalArgumentException("prepared group " + group + " has no root");
            }
            RootMetadata[] roots = new RootMetadata[rootCount];
            for (int root = 0; root < rootCount; root++) {
                roots[root] = readRoot(code.source);
            }
            PlanMetadata[] plans = new PlanMetadata[rootCount];
            int planCount = count();
            for (int planned = 0; planned < planCount; planned++) {
                int member = in.readInt();
                if (member < 0 || member >= rootCount || plans[member] != null) {
                    throw new IllegalArgumentException("invalid planned member " + member);
                }
                if (roots[member].kind != KIND_CLOSURE) {
                    throw new IllegalArgumentException("planned member " + member + " is not a Closure root");
                }
                plans[member] = readPlan(new Member(code, group, member), code.source);
            }
            for (int root = 0; root < rootCount; root++) {
                if (roots[root].kind == KIND_CLOSURE && plans[root] == null) {
                    throw new IllegalArgumentException("Closure root " + root + " has no plan");
                }
            }
            int[] selectedCallbacks = new int[count()];
            for (int index = 0; index < selectedCallbacks.length; index++) {
                int holder = in.readInt();
                if (holder < 0 || holder >= holderCount) {
                    throw new IllegalArgumentException("invalid selected callback reference " + holder);
                }
                selectedCallbacks[index] = holder;
            }
            byte[] payload = new byte[count()];
            in.readFully(payload);
            return new Group(roots, plans, selectedCallbacks, payload);
        }

        private RootMetadata readRoot(Source source) throws IOException {
            boolean semantic = in.readBoolean();
            boolean afterPublication = in.readBoolean();
            boolean nonSuspending = in.readBoolean();
            boolean taskAbsent = in.readBoolean();
            boolean returnHomeUnobservable = in.readBoolean();
            ProtosBytecodeRootNode.LexicalFrameLayout layout = null;
            if (in.readBoolean()) {
                int size = count();
                String[] names = new String[size];
                boolean[] cells = new boolean[size];
                boolean[] parameters = new boolean[size];
                int[] ordinals = new int[size];
                for (int index = 0; index < size; index++) {
                    names[index] = chars().intern();
                    cells[index] = in.readBoolean();
                    parameters[index] = in.readBoolean();
                    ordinals[index] = in.readInt();
                }
                layout = new ProtosBytecodeRootNode.LexicalFrameLayout(
                        names, cells, in.readInt(), parameters, ordinals);
            }
            byte kind = in.readByte();
            if (kind == KIND_NONE) {
                return new RootMetadata(
                        semantic, afterPublication, nonSuspending, taskAbsent,
                        returnHomeUnobservable, layout, kind, -1, -1);
            }
            if ((kind != KIND_TOP_LEVEL && kind != KIND_CLOSURE) || !semantic) {
                throw new IllegalArgumentException("invalid root kind " + kind);
            }
            int start = in.readInt();
            int length = in.readInt();
            requireSection(source, start, length);
            return new RootMetadata(
                    semantic, afterPublication, nonSuspending, taskAbsent,
                    returnHomeUnobservable, layout, kind, start, length);
        }

        private PlanMetadata readPlan(Member member, Source source) throws IOException {
            int start = in.readInt();
            int end = in.readInt();
            if (start < 0 || end < start || end > source.getLength()) {
                throw new IllegalArgumentException("invalid definition span " + start + ".." + end);
            }
            int parameterCount = count();
            ProtosClosureExecutionPlan.DefinitionMetadata.Parameter[] parameters =
                    new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter[parameterCount];
            for (int index = 0; index < parameterCount; index++) {
                parameters[index] = new ProtosClosureExecutionPlan.DefinitionMetadata.Parameter(
                        chars().intern(), in.readBoolean(), in.readBoolean());
            }
            String[] names = new String[count()];
            for (int index = 0; index < names.length; index++) {
                names[index] = chars().intern();
            }
            Integer[] indices = new Integer[count()];
            for (int index = 0; index < indices.length; index++) {
                int cell = in.readInt();
                if (cell < 0 || cell >= names.length) {
                    throw new IllegalArgumentException("invalid creator cell index " + cell);
                }
                indices[index] = cell;
            }
            return new PlanMetadata(
                    member,
                    ProtosClosureExecutionPlan.DefinitionMetadata.prepared(
                            new SourceSpan(start, end), List.of(parameters)),
                    List.of(names),
                    List.of(indices),
                    in.readBoolean());
        }
    }

    private static void requireSection(Source source, int start, int length) {
        if (start < 0 || length < 0 || start > source.getLength() - length) {
            throw new IllegalArgumentException("invalid source position " + start + "+" + length);
        }
    }

    // Language-owned restoration --------------------------------------------------------------

    /** Physical groups rebuilt for one language instance. */
    LocalGroups newLocalGroups(ProtosLanguage language) {
        return new LocalGroups(this, Objects.requireNonNull(language, "language"));
    }

    private record RestoredGroup(
            BytecodeRootNodes<ProtosBytecodeRootNode> nodes,
            ProtosClosureExecutionPlan[] plans,
            ProtosClosureExecutionPlanCell[] cells) {}

    /**
     * The executable groups of one prepared code owned by one language. A group is rebuilt when a
     * member of it is first required, after the independent groups its selected callbacks need,
     * and is published only once complete; later requests reuse it.
     */
    static final class LocalGroups {
        private final ProtosPreparedCode code;
        private final ProtosLanguage language;
        private final RestoredGroup[] restored;
        private final boolean[] restoring;
        private final ProtosSelectedCallbackPlan[] holders;

        private LocalGroups(ProtosPreparedCode code, ProtosLanguage language) {
            this.code = code;
            this.language = language;
            this.restored = new RestoredGroup[code.groups.length];
            this.restoring = new boolean[code.groups.length];
            this.holders = new ProtosSelectedCallbackPlan[code.selectedCallbacks.length];
        }

        ProtosPreparedCode code() {
            return code;
        }

        /** The rebuilt entry root of the compiled source. */
        @TruffleBoundary
        synchronized ProtosBytecodeRootNode entryRoot() {
            return group(0).nodes.getNode(code.entryMember);
        }

        /** The plan of the rebuilt entry root, for prepared code captured from a Closure plan. */
        @TruffleBoundary
        synchronized ProtosClosureExecutionPlan entryPlan() {
            ProtosClosureExecutionPlan plan = group(0).plans[code.entryMember];
            if (plan == null) {
                throw new IllegalStateException("the entry member of " + code + " has no Closure plan");
            }
            return plan;
        }

        /** The plan of {@code member} in this language. */
        @TruffleBoundary
        synchronized ProtosClosureExecutionPlan plan(Member member) {
            if (member.code() != code) {
                throw new IllegalArgumentException("member of other prepared code");
            }
            return group(member.group()).plans[member.member()];
        }

        /** The rebuilt roots of {@code group}, rebuilding it when absent. */
        @TruffleBoundary
        synchronized BytecodeRootNodes<ProtosBytecodeRootNode> rootNodes(int group) {
            return group(group).nodes;
        }

        /** Whether {@code group} was already rebuilt in this language; never rebuilds it. */
        synchronized boolean isRestored(int group) {
            return restored[group] != null;
        }

        private RestoredGroup group(int index) {
            RestoredGroup existing = restored[index];
            if (existing != null) {
                return existing;
            }
            if (restoring[index]) {
                throw new IllegalArgumentException(
                        "prepared code has a circular dependency through group " + index);
            }
            restoring[index] = true;
            try {
                RestoredGroup built = restore(index);
                restored[index] = built;
                return built;
            } finally {
                restoring[index] = false;
            }
        }

        private RestoredGroup restore(int index) {
            Group group = code.groups[index];
            for (int holder : group.selectedCallbacks) {
                if (holders[holder] == null) {
                    Member target = code.selectedCallbacks[holder];
                    holders[holder] = new ProtosSelectedCallbackPlan(
                            group(target.group()).plans[target.member()]);
                }
            }
            ProtosClosureExecutionPlanCell[] cells = new ProtosClosureExecutionPlanCell[group.roots.length];
            for (int member = 0; member < cells.length; member++) {
                if (group.plans[member] != null) {
                    cells[member] = ProtosClosureExecutionPlanCell.pendingGroup();
                }
            }
            byte[] payload = group.payload;
            BytecodeRootNodes<ProtosBytecodeRootNode> nodes;
            try {
                nodes = ProtosBytecodeRootNodeGen.deserialize(
                        language,
                        CanonicalToBytecodeLowerer.parseConfig(),
                        () -> new DataInputStream(new ByteArrayInputStream(payload)),
                        new GroupReader(code, holders, cells, payload.length));
            } catch (IOException | IOError | RuntimeException invalid) {
                throw new IllegalArgumentException("invalid prepared group " + index, invalid);
            }
            List<ProtosBytecodeRootNode> roots = nodes.getNodes();
            if (roots.size() != group.roots.length) {
                throw new IllegalArgumentException("prepared group " + index + " rebuilt "
                        + roots.size() + " roots instead of " + group.roots.length);
            }
            for (int member = 0; member < roots.size(); member++) {
                restoreRoot(roots.get(member), group.roots[member], group.plans[member]);
            }
            ProtosClosureExecutionPlan[] plans = new ProtosClosureExecutionPlan[roots.size()];
            for (int member = 0; member < roots.size(); member++) {
                PlanMetadata metadata = group.plans[member];
                if (metadata != null) {
                    plans[member] = ProtosClosureExecutionPlan.prepared(
                            metadata.template(),
                            language,
                            roots.get(member));
                }
            }
            for (int member = 0; member < cells.length; member++) {
                if (cells[member] != null) {
                    cells[member].freeze(plans[member]);
                }
            }
            return new RestoredGroup(nodes, plans, cells);
        }

        /** Static facts on a new root, before any plan of its group is published. */
        private void restoreRoot(ProtosBytecodeRootNode root, RootMetadata metadata, PlanMetadata plan) {
            root.recordLoweredAfterStandardPublication(
                    metadata.loweredAfterStandardPublication());
            if (metadata.semanticActivationRoot()) {
                root.markSemanticActivationRoot();
            }
            if (plan != null) {
                for (ProtosClosureExecutionPlan.DefinitionMetadata.Parameter parameter
                        : plan.definition().parameters()) {
                    if (parameter.rest()) {
                        root.requestCallerNeed(ProtosBytecodeRootNode.NEEDS_CALLER_PRELUDE);
                        break;
                    }
                }
            }
            root.recordReturnHomeProvenUnobservable(metadata.returnHomeProvenUnobservable());
            root.recordProvablyNonSuspendingBody(metadata.provablyNonSuspendingBody());
            root.recordTaskObservationProvenAbsent(metadata.taskObservationProvenAbsent());
            if (metadata.lexicalFrameLayout() != null) {
                root.recordLexicalFrameLayout(metadata.lexicalFrameLayout());
            }
            if (ProtosDiagnosticRootIdentity.ENABLED && metadata.kind() != KIND_NONE) {
                ProtosDiagnosticRootIdentity.record(
                        root,
                        new ProtosDiagnosticRootIdentity.Span(
                                code.source,
                                metadata.sectionStart(),
                                metadata.sectionLength(),
                                kindName(metadata.kind())));
            }
            if (metadata.semanticActivationRoot()) {
                root.getBytecodeNode().setUncachedThreshold(0);
            }
        }

        /** Test access: the cells of a rebuilt group, by member; never rebuilds it. */
        synchronized ProtosClosureExecutionPlanCell[] cellsForTesting(int group) {
            return restored[group] == null ? null : restored[group].cells.clone();
        }

        /** Test access: the selected callback holders created so far. */
        synchronized ProtosSelectedCallbackPlan[] selectedCallbacksForTesting() {
            return holders.clone();
        }
    }

    /**
     * The constant reader of one group. Truffle invokes it again for every reparse of the group,
     * so a reference always resolves to the same cell, holder or admitted Source.
     */
    private static final class GroupReader implements BytecodeDeserializer {
        private final ProtosPreparedCode code;
        private final ProtosSelectedCallbackPlan[] holders;
        private final ProtosClosureExecutionPlanCell[] cells;
        private final int limit;

        GroupReader(
                ProtosPreparedCode code,
                ProtosSelectedCallbackPlan[] holders,
                ProtosClosureExecutionPlanCell[] cells,
                int limit) {
            this.code = code;
            this.holders = holders;
            this.cells = cells;
            this.limit = limit;
        }

        @Override
        public Object deserialize(DeserializerContext context, DataInput in) throws IOException {
            byte tag = in.readByte();
            switch (tag) {
                case TAG_NULL_VALUE:
                    return ProtosNullValue.INSTANCE;
                case TAG_HOST_STRING:
                    return chars(in).intern();
                case TAG_TRUFFLE_STRING:
                    return TruffleString.fromJavaStringUncached(chars(in), TruffleString.Encoding.UTF_16);
                case TAG_LONG:
                    return in.readLong();
                case TAG_DOUBLE:
                    return Double.longBitsToDouble(in.readLong());
                case TAG_BOOLEAN:
                    return in.readBoolean();
                case TAG_INTEGER:
                    return in.readInt();
                case TAG_BIG_INTEGER: {
                    int length = length(in, 1);
                    if (length == 0) {
                        throw new IOException("empty BigInteger constant");
                    }
                    byte[] magnitude = new byte[length];
                    in.readFully(magnitude);
                    return new BigInteger(magnitude);
                }
                case TAG_LONG_ARRAY: {
                    long[] values = new long[length(in, Long.BYTES)];
                    for (int index = 0; index < values.length; index++) {
                        values[index] = in.readLong();
                    }
                    return values;
                }
                case TAG_SOURCE:
                    return code.source;
                case TAG_SOURCE_SECTION: {
                    int start = in.readInt();
                    int length = in.readInt();
                    try {
                        requireSection(code.source, start, length);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException(invalid.getMessage(), invalid);
                    }
                    return code.source.createSection(start, length);
                }
                case TAG_STRING_VALUE:
                    try {
                        return new ProtosStringValue(chars(in));
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException(invalid.getMessage(), invalid);
                    }
                case TAG_ROOT_OBJECT:
                    return ProtosObjectValue.rootObject();
                case TAG_NAMED_LOOKUP:
                    return ProtosNamedLexicalAccess.LOOKUP;
                case TAG_NAMED_RESOLVE_WRITE:
                    return ProtosNamedLexicalAccess.RESOLVE_WRITE;
                case TAG_SLOT_ASSIGN_RESOLVED:
                    return ProtosSlotMutation.ASSIGN_RESOLVED;
                case TAG_PLAN_CELL: {
                    int member = in.readInt();
                    if (member < 0 || member >= cells.length || cells[member] == null) {
                        throw new IOException("invalid plan cell member " + member);
                    }
                    return cells[member];
                }
                case TAG_SELECTED_CALLBACK: {
                    int holder = in.readInt();
                    if (holder < 0 || holder >= holders.length || holders[holder] == null) {
                        throw new IOException("invalid selected callback reference " + holder);
                    }
                    return holders[holder];
                }
                default:
                    throw new IOException("unknown prepared constant tag " + tag);
            }
        }

        private int length(DataInput in, int unit) throws IOException {
            int length = in.readInt();
            if (length < 0 || length > limit / unit) {
                throw new IOException("invalid prepared constant length " + length);
            }
            return length;
        }

        private String chars(DataInput in) throws IOException {
            char[] chars = new char[length(in, Character.BYTES)];
            for (int index = 0; index < chars.length; index++) {
                chars[index] = in.readChar();
            }
            return new String(chars);
        }
    }

    @Override
    public String toString() {
        return "ProtosPreparedCode[" + source.getName() + ", groups=" + groups.length + "]";
    }
}
