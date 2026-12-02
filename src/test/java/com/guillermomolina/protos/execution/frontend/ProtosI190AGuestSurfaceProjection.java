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

import com.guillermomolina.protos.parser.ast.SurfaceArgument;
import com.guillermomolina.protos.parser.ast.SurfaceArrayConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceAssignment;
import com.guillermomolina.protos.parser.ast.SurfaceBinary;
import com.guillermomolina.protos.parser.ast.SurfaceCall;
import com.guillermomolina.protos.parser.ast.SurfaceClosure;
import com.guillermomolina.protos.parser.ast.SurfaceContextualFor;
import com.guillermomolina.protos.parser.ast.SurfaceContextualIf;
import com.guillermomolina.protos.parser.ast.SurfaceContextualMatch;
import com.guillermomolina.protos.parser.ast.SurfaceContextualUntil;
import com.guillermomolina.protos.parser.ast.SurfaceContextualWhile;
import com.guillermomolina.protos.parser.ast.SurfaceExpression;
import com.guillermomolina.protos.parser.ast.SurfaceGroup;
import com.guillermomolina.protos.parser.ast.SurfaceIndex;
import com.guillermomolina.protos.parser.ast.SurfaceIntrinsic;
import com.guillermomolina.protos.parser.ast.SurfaceLiteral;
import com.guillermomolina.protos.parser.ast.SurfaceMapConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceMember;
import com.guillermomolina.protos.parser.ast.SurfaceMultipleSlotCreation;
import com.guillermomolina.protos.parser.ast.SurfaceName;
import com.guillermomolina.protos.parser.ast.SurfaceNonLocalReturn;
import com.guillermomolina.protos.parser.ast.SurfaceObject;
import com.guillermomolina.protos.parser.ast.SurfaceObjectItem;
import com.guillermomolina.protos.parser.ast.SurfaceParameter;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.parser.ast.SurfaceSlotCreation;
import com.guillermomolina.protos.parser.ast.SurfaceSuperSend;
import com.guillermomolina.protos.parser.ast.SurfaceUnary;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.source.SourceSpan;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;

/**
 * I190-A typed projection of the written tree answered by the trusted compiler-owned Protos
 * Parser into the existing Java Surface AST records.
 *
 * <p>This is a direct conversion, not a transport: exact own slots of the fresh ordinary records
 * are read through {@link ProtosObjectValue#readLocalSlot}, Arrays through their existing indexed
 * storage, Strings through {@link ProtosStringValue#value()} and Integers as their Long
 * representation. No guest message is dispatched, no interop or reflection is used and nothing
 * is recognized: every syntactic decision and source fact comes from the Protos parser. The only
 * source access is slicing the already recognized span of a {@code true}/{@code false}/{@code
 * null} literal to keep its written spelling.
 *
 * <p>The established structural differences between the guest written representation and the
 * Java records are applied here (see {@code SurfaceParserOracle} for the inverse description):
 * the Program spans the source while the Java sequence spans its expressions (or the EOF point);
 * a written braced body becomes the Java sequence of a parameterless (or binder) Closure; a
 * trailing body becomes the final positional argument; MapTable entries become nested {@link
 * SurfaceMapConstruction.Entry} records; scalar offsets become UTF-16 offsets.
 *
 * <p>Traversal is iterative, so a deep tree cannot exhaust the host stack, and every record shape,
 * field type and range is checked. A record reached twice is rejected: the parser answers a tree.
 * Upstream counterpart: GraalPy {@code AstModuleBuiltins.obj2sst()} with the typed
 * {@code Obj2SstBase.lookupAndConvert*} field and sequence conversions.
 */
final class ProtosI190AGuestSurfaceProjection {
    /** A guest record that is not a well-formed written record of the trusted parser. */
    static final class MalformedRecordException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        MalformedRecordException(String message) {
            super("I190-A malformed parser record: " + message);
        }
    }

    private final String source;
    private final int[] utf16;
    private final int scalars;
    private final IdentityHashMap<ProtosObjectValue, Object> values = new IdentityHashMap<>();

    private ProtosI190AGuestSurfaceProjection(String source) {
        this.source = source;
        this.utf16 = utf16Offsets(source);
        this.scalars = utf16.length - 1;
    }

    /**
     * Projects the guest Program {@code root} recognized from exactly {@code source}. Must run while
     * the compiler Context that owns {@code root} is entered; the answer holds no guest value.
     */
    static SurfaceSequence project(Object root, String source) {
        return new ProtosI190AGuestSurfaceProjection(source).projectProgram(root);
    }

    /** UTF-16 offset of every scalar position 0..scalars of {@code text} (inclusive). */
    static int[] utf16Offsets(String text) {
        int[] offsets = new int[text.codePointCount(0, text.length()) + 1];
        int unit = 0;
        int scalar = 0;
        while (unit < text.length()) {
            offsets[scalar++] = unit;
            unit += Character.charCount(text.codePointAt(unit));
        }
        offsets[scalar] = unit;
        return offsets;
    }

    private SurfaceSequence projectProgram(Object rootValue) {
        ProtosObjectValue root = record(rootValue, "Program root");
        requireKind(root, "Program");
        if (integer(root, "start") != 0 || integer(root, "end") != scalars) {
            throw new MalformedRecordException("Program does not span the source");
        }
        ArrayDeque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[] {root, Boolean.FALSE});
        while (!stack.isEmpty()) {
            Object[] frame = stack.peek();
            ProtosObjectValue current = (ProtosObjectValue) frame[0];
            if (frame[1] == Boolean.TRUE) {
                stack.pop();
                if (values.containsKey(current)) {
                    throw new MalformedRecordException("a record occurs twice in the tree");
                }
                values.put(current, build(current));
            } else {
                frame[1] = Boolean.TRUE;
                List<ProtosObjectValue> children = children(current);
                for (int i = children.size() - 1; i >= 0; i--) {
                    stack.push(new Object[] {children.get(i), Boolean.FALSE});
                }
            }
        }
        return (SurfaceSequence) values.get(root);
    }

    // Typed own-slot access --------------------------------------------------------------------

    private static ProtosObjectValue record(Object value, String what) {
        if (!(value instanceof ProtosObjectValue object) || value instanceof ProtosArrayValue) {
            throw new MalformedRecordException(what + " is not a record");
        }
        return object;
    }

    private static Object field(ProtosObjectValue record, String name) {
        Optional<Object> value = record.readLocalSlot(name);
        if (value.isEmpty()) {
            throw new MalformedRecordException("missing field " + name);
        }
        return value.get();
    }

    private static boolean isNull(Object value) {
        return value == null || value instanceof ProtosNullValue;
    }

    private static String text(ProtosObjectValue record, String name) {
        if (field(record, name) instanceof ProtosStringValue string) {
            return string.value();
        }
        throw new MalformedRecordException("field " + name + " is not a String");
    }

    private static long integer(ProtosObjectValue record, String name) {
        if (field(record, name) instanceof Long value) {
            return value;
        }
        throw new MalformedRecordException("field " + name + " is not an Integer");
    }

    private static ProtosObjectValue child(ProtosObjectValue record, String name) {
        return record(field(record, name), "field " + name);
    }

    private static ProtosObjectValue optionalChild(ProtosObjectValue record, String name) {
        Object value = field(record, name);
        return isNull(value) ? null : record(value, "field " + name);
    }

    private static List<ProtosObjectValue> children(ProtosObjectValue record, String name) {
        if (!(field(record, name) instanceof ProtosArrayValue array)) {
            throw new MalformedRecordException("field " + name + " is not an Array");
        }
        int size = array.indexedSize();
        List<ProtosObjectValue> items = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            items.add(record(array.indexedAt(i), "element of " + name));
        }
        return items;
    }

    private static String kind(ProtosObjectValue record) {
        return text(record, "kind");
    }

    private static ProtosObjectValue requireKind(ProtosObjectValue record, String expected) {
        if (!expected.equals(kind(record))) {
            throw new MalformedRecordException("expected " + expected + " but found " + kind(record));
        }
        return record;
    }

    private SourceSpan span(long start, long end) {
        if (start < 0 || start > end || end > scalars) {
            throw new MalformedRecordException("invalid span " + start + ":" + end);
        }
        return new SourceSpan(utf16[(int) start], utf16[(int) end]);
    }

    private SourceSpan span(ProtosObjectValue record) {
        return span(integer(record, "start"), integer(record, "end"));
    }

    private SourceSpan spanField(ProtosObjectValue record, String name) {
        ProtosObjectValue region = child(record, name);
        return span(integer(region, "start"), integer(region, "end"));
    }

    @SuppressWarnings("unchecked")
    private <T> T value(ProtosObjectValue record, Class<T> type) {
        Object projected = values.get(record);
        if (!type.isInstance(projected)) {
            throw new MalformedRecordException(
                    "record " + kind(record) + " cannot be used as " + type.getSimpleName());
        }
        return (T) projected;
    }

    private <T> List<T> valuesOf(List<ProtosObjectValue> records, Class<T> type) {
        List<T> projected = new ArrayList<>(records.size());
        for (ProtosObjectValue record : records) {
            projected.add(value(record, type));
        }
        return projected;
    }

    private SurfaceExpression expression(ProtosObjectValue record) {
        return value(record, SurfaceExpression.class);
    }

    // Structure ------------------------------------------------------------------------------

    /** Records whose Java values the construction of {@code record} references, in order. */
    private static List<ProtosObjectValue> children(ProtosObjectValue record) {
        List<ProtosObjectValue> out = new ArrayList<>();
        switch (kind(record)) {
            case "Program" -> out.addAll(children(record, "expressions"));
            case "Literal", "Name", "Intrinsic" -> { }
            case "Group", "ObjectItem", "NonLocalReturn", "Argument" -> out.add(child(record, "expression"));
            case "Member" -> out.add(child(record, "receiver"));
            case "Call" -> {
                out.add(child(record, "receiver"));
                out.addAll(children(record, "arguments"));
                ProtosObjectValue trailing = optionalChild(record, "trailingBody");
                if (trailing != null) {
                    out.addAll(bodyItems(trailing));
                }
            }
            case "SuperSend", "ArrayConstruction" -> out.addAll(children(record, "arguments"));
            case "Index" -> {
                out.add(child(record, "receiver"));
                out.add(child(record, "index"));
            }
            case "MapConstruction" -> out.addAll(tableEntries(child(record, "table")));
            case "Object" -> {
                ProtosObjectValue parent = optionalChild(record, "parentExpression");
                if (parent != null) {
                    out.add(parent);
                }
                out.addAll(children(record, "items"));
            }
            case "Closure" -> {
                out.addAll(children(record, "parameters"));
                ProtosObjectValue body = child(record, "body");
                if ("BracedBody".equals(kind(body))) {
                    out.addAll(bodyItems(body));
                } else {
                    out.add(body);
                }
            }
            case "Unary" -> out.add(child(record, "operand"));
            case "Binary" -> {
                out.add(child(record, "left"));
                out.add(child(record, "right"));
            }
            case "SlotCreation", "Assignment" -> {
                out.add(child(record, "target"));
                out.add(child(record, "value"));
            }
            case "MultipleSlotCreation" -> {
                for (ProtosObjectValue target : children(record, "targets")) {
                    out.add(requireKind(target, "Name"));
                }
                out.add(child(record, "value"));
            }
            case "ContextualIf" -> {
                out.add(child(record, "condition"));
                out.addAll(bodyItems(child(record, "trueBody")));
                ProtosObjectValue falseBody = optionalChild(record, "falseBody");
                if (falseBody != null) {
                    out.addAll(bodyItems(falseBody));
                }
            }
            case "ContextualWhile" -> {
                out.add(child(record, "condition"));
                out.addAll(bodyItems(child(record, "body")));
            }
            case "ContextualUntil" -> {
                out.addAll(bodyItems(child(record, "body")));
                out.add(child(record, "condition"));
            }
            case "ContextualFor" -> {
                for (String name : List.of("iterable", "initial", "terminal", "step")) {
                    ProtosObjectValue part = optionalChild(record, name);
                    if (part != null) {
                        out.add(part);
                    }
                }
                out.addAll(bodyItems(child(record, "body")));
            }
            case "ContextualMatch" -> {
                out.add(child(record, "subject"));
                out.addAll(tableEntries(child(record, "table")));
            }
            case "Parameter" -> {
                ProtosObjectValue defaultValue = optionalChild(record, "defaultValue");
                if (defaultValue != null) {
                    out.add(defaultValue);
                }
            }
            case "MapEntry" -> {
                out.add(child(record, "key"));
                out.add(child(record, "value"));
            }
            default -> throw new MalformedRecordException("unsupported record kind " + kind(record));
        }
        return out;
    }

    private static List<ProtosObjectValue> bodyItems(ProtosObjectValue body) {
        return children(requireKind(body, "BracedBody"), "expressions");
    }

    private static List<ProtosObjectValue> tableEntries(ProtosObjectValue table) {
        return children(requireKind(table, "MapTable"), "entries");
    }

    // Construction ---------------------------------------------------------------------------

    private Object build(ProtosObjectValue record) {
        SourceSpan span = span(record);
        return switch (kind(record)) {
            case "Program" -> {
                List<SurfaceExpression> items =
                        valuesOf(children(record, "expressions"), SurfaceExpression.class);
                yield new SurfaceSequence(items, sequenceSpan(items, span(scalars, scalars)));
            }
            case "Literal" -> literal(record, span);
            case "Name" -> new SurfaceName(text(record, "name"), span);
            case "Intrinsic" -> new SurfaceIntrinsic(
                    switch (text(record, "name")) {
                        case "this" -> SurfaceIntrinsic.Kind.THIS;
                        case "context" -> SurfaceIntrinsic.Kind.CONTEXT;
                        default -> throw new MalformedRecordException("unsupported intrinsic");
                    },
                    span);
            case "Group" -> new SurfaceGroup(expression(child(record, "expression")), span);
            case "Member" -> new SurfaceMember(
                    expression(child(record, "receiver")), text(record, "name"), span);
            case "Call" -> {
                List<SurfaceArgument> arguments =
                        valuesOf(children(record, "arguments"), SurfaceArgument.class);
                ProtosObjectValue trailing = optionalChild(record, "trailingBody");
                if (trailing != null) {
                    SurfaceClosure body = bracedClosure(trailing, List.of());
                    arguments.add(new SurfaceArgument(false, Optional.empty(), body, body.span()));
                }
                yield new SurfaceCall(expression(child(record, "receiver")), arguments, span);
            }
            case "SuperSend" -> new SurfaceSuperSend(
                    text(record, "name"),
                    valuesOf(children(record, "arguments"), SurfaceArgument.class),
                    span);
            case "Index" -> new SurfaceIndex(
                    expression(child(record, "receiver")), expression(child(record, "index")), span);
            case "ArrayConstruction" -> new SurfaceArrayConstruction(
                    valuesOf(children(record, "arguments"), SurfaceArgument.class), span);
            case "MapConstruction" -> new SurfaceMapConstruction(
                    valuesOf(tableEntries(child(record, "table")), SurfaceMapConstruction.Entry.class),
                    span);
            case "Object" -> {
                ProtosObjectValue parent = optionalChild(record, "parentExpression");
                yield new SurfaceObject(
                        parent == null ? Optional.empty() : Optional.of(expression(parent)),
                        valuesOf(children(record, "items"), SurfaceObjectItem.class),
                        span);
            }
            case "ObjectItem" -> new SurfaceObjectItem(
                    switch (text(record, "form")) {
                        case "COMPOSITION" -> true;
                        case "EXPRESSION" -> false;
                        default -> throw new MalformedRecordException("unsupported object item form");
                    },
                    expression(child(record, "expression")),
                    span);
            case "Closure" -> closure(record, span);
            case "Unary" -> new SurfaceUnary(
                    text(record, "operator"), expression(child(record, "operand")), span);
            case "Binary" -> new SurfaceBinary(
                    expression(child(record, "left")),
                    text(record, "operator"),
                    expression(child(record, "right")),
                    span);
            case "SlotCreation" -> new SurfaceSlotCreation(
                    expression(child(record, "target")), expression(child(record, "value")), span);
            case "Assignment" -> new SurfaceAssignment(
                    expression(child(record, "target")), expression(child(record, "value")), span);
            case "MultipleSlotCreation" -> new SurfaceMultipleSlotCreation(
                    valuesOf(children(record, "targets"), SurfaceName.class),
                    expression(child(record, "value")),
                    span);
            case "NonLocalReturn" -> new SurfaceNonLocalReturn(
                    expression(child(record, "expression")),
                    switch (text(record, "spelling")) {
                        case "^" -> SurfaceNonLocalReturn.Spelling.CARET;
                        case "return" -> SurfaceNonLocalReturn.Spelling.RETURN;
                        default -> throw new MalformedRecordException("unsupported return spelling");
                    },
                    span);
            case "ContextualIf" -> {
                ProtosObjectValue falseBody = optionalChild(record, "falseBody");
                yield new SurfaceContextualIf(
                        expression(child(record, "condition")),
                        bracedClosure(child(record, "trueBody"), List.of()),
                        falseBody == null ? null : bracedClosure(falseBody, List.of()),
                        span);
            }
            case "ContextualWhile" -> new SurfaceContextualWhile(
                    expression(child(record, "condition")),
                    bracedClosure(child(record, "body"), List.of()),
                    span);
            case "ContextualUntil" -> new SurfaceContextualUntil(
                    bracedClosure(child(record, "body"), List.of()),
                    expression(child(record, "condition")),
                    spanField(record, "keywordSpan"),
                    span);
            case "ContextualFor" -> contextualFor(record, span);
            case "ContextualMatch" -> {
                ProtosObjectValue table = child(record, "table");
                yield new SurfaceContextualMatch(
                        expression(child(record, "subject")),
                        new SurfaceMapConstruction(
                                valuesOf(tableEntries(table), SurfaceMapConstruction.Entry.class),
                                span(table)),
                        span);
            }
            case "Argument" -> {
                SurfaceExpression operand = expression(child(record, "expression"));
                yield switch (text(record, "form")) {
                    case "SPREAD" -> new SurfaceArgument(true, Optional.empty(), operand, span);
                    case "NAMED" -> new SurfaceArgument(
                            false, Optional.of(text(record, "name")), operand, span);
                    case "POSITIONAL" -> new SurfaceArgument(false, Optional.empty(), operand, span);
                    default -> throw new MalformedRecordException("unsupported argument form");
                };
            }
            case "Parameter" -> {
                String form = text(record, "form");
                ProtosObjectValue defaultValue = optionalChild(record, "defaultValue");
                if (!List.of("PLAIN", "DEFAULT", "REST").contains(form)
                        || ("DEFAULT".equals(form) != (defaultValue != null))) {
                    throw new MalformedRecordException("inconsistent parameter form");
                }
                yield new SurfaceParameter(
                        text(record, "name"),
                        defaultValue == null ? Optional.empty() : Optional.of(expression(defaultValue)),
                        "REST".equals(form),
                        span);
            }
            case "MapEntry" -> new SurfaceMapConstruction.Entry(
                    expression(child(record, "key")), expression(child(record, "value")), span);
            default -> throw new MalformedRecordException("unsupported record kind " + kind(record));
        };
    }

    private SurfaceLiteral literal(ProtosObjectValue record, SourceSpan span) {
        String literalKind = text(record, "literalKind");
        return switch (literalKind) {
            case "NUMBER" -> new SurfaceLiteral(SurfaceLiteral.Kind.NUMBER, text(record, "value"), span);
            case "STRING" -> new SurfaceLiteral(SurfaceLiteral.Kind.STRING, text(record, "value"), span);
            // The guest value is the Boolean or null itself; the written spelling is the
            // already recognized span (source slicing, not recognition).
            case "TRUE", "FALSE", "NULL" -> new SurfaceLiteral(
                    SurfaceLiteral.Kind.valueOf(literalKind),
                    source.substring(span.startOffset(), span.endOffset()),
                    span);
            default -> throw new MalformedRecordException("unsupported literal kind");
        };
    }

    private SurfaceClosure closure(ProtosObjectValue record, SourceSpan span) {
        List<SurfaceParameter> parameters =
                valuesOf(children(record, "parameters"), SurfaceParameter.class);
        ProtosObjectValue body = child(record, "body");
        if ("BracedBody".equals(kind(body))) {
            return new SurfaceClosure(parameters, bodySequence(body), false, span);
        }
        SurfaceExpression expression = expression(body);
        return new SurfaceClosure(
                parameters, new SurfaceSequence(List.of(expression), expression.span()), true, span);
    }

    private SurfaceContextualFor contextualFor(ProtosObjectValue record, SourceSpan span) {
        SurfaceContextualFor.Kind kind = switch (text(record, "form")) {
            case "GENERIC" -> SurfaceContextualFor.Kind.GENERIC;
            case "NUMERIC" -> SurfaceContextualFor.Kind.NUMERIC;
            default -> throw new MalformedRecordException("unsupported for form");
        };
        // The header binder is the single plain parameter of the body Closure; its span stays in
        // the header even though it precedes the Closure's braced span.
        SurfaceParameter binder = new SurfaceParameter(
                text(record, "binder"), Optional.empty(), false, spanField(record, "binderSpan"));
        return new SurfaceContextualFor(
                kind,
                optionalExpression(record, "iterable"),
                optionalExpression(record, "initial"),
                optionalExpression(record, "terminal"),
                optionalExpression(record, "step"),
                bracedClosure(child(record, "body"), List.of(binder)),
                span);
    }

    private SurfaceExpression optionalExpression(ProtosObjectValue record, String name) {
        ProtosObjectValue part = optionalChild(record, name);
        return part == null ? null : expression(part);
    }

    private SurfaceClosure bracedClosure(ProtosObjectValue body, List<SurfaceParameter> parameters) {
        return new SurfaceClosure(parameters, bodySequence(body), false, span(requireKind(body, "BracedBody")));
    }

    /** The Java sequence of a written braced body; an empty body spans between its braces. */
    private SurfaceSequence bodySequence(ProtosObjectValue body) {
        List<SurfaceExpression> items = valuesOf(bodyItems(body), SurfaceExpression.class);
        long start = integer(body, "start");
        long end = integer(body, "end");
        return new SurfaceSequence(items, sequenceSpan(items, span(start + 1, end - 1)));
    }

    private static SourceSpan sequenceSpan(List<SurfaceExpression> items, SourceSpan empty) {
        if (items.isEmpty()) {
            return empty;
        }
        return new SourceSpan(
                items.get(0).span().startOffset(), items.get(items.size() - 1).span().endOffset());
    }
}
