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

import com.guillermomolina.protos.lexer.Token;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.lexer.TriviaKind;
import com.guillermomolina.protos.lexer.TriviaOccurrence;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ContextualElseOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ContextualUntilOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ExpressionElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.MapEntryElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ObjectItemElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceContext;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorFact;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorKind;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SingleParameterClosureForm;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SingleParameterClosureSourceForm;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.TrailingClosureOrigin;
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
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Typed projection of the written tree answered by the trusted compiler-owned Protos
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
 * Java records are applied here:
 * the Program spans the source while the Java sequence spans its expressions (or the EOF point);
 * a written braced body becomes the Java sequence of a parameterless (or binder) Closure; a
 * trailing body becomes the final positional argument; MapTable entries become nested {@link
 * SurfaceMapConstruction.Entry} records; scalar offsets become UTF-16 offsets.
 *
 * <p>Traversal is iterative, so a deep tree cannot exhaust the host stack, and every record shape,
 * field type and range is checked. A record reached twice is rejected: the parser answers a tree.
 * Required and optional fields, typed sequences and booleans are converted separately, checking
 * the expected record family before each conversion.
 *
 * <p>Only the inert results cross the compiler Context boundary; the nested result records are
 * the public typed tooling data of the Protos frontend.
 */
public final class ProtosGuestSurfaceProjection {
    /** A guest record that is not a well-formed written record of the trusted parser. */
    static final class MalformedRecordException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        MalformedRecordException(String message) {
            super("malformed parser record: " + message);
        }
    }

    /**
     * Inert typed projection of one complete private {@code Frontend.parseTooling} result:
     * the recognized source the frontend retained, the written Program, the retained grammar
     * tokens and trivia, and the five source-fact families, every fact referring to the very
     * Surface instances of {@code program}.
     */
    public record ToolingProjection(
            String source,
            SurfaceSequence program,
            List<TokenOccurrence> tokens,
            List<TriviaOccurrence> trivia,
            List<SequenceSeparatorFact> sequenceSeparators,
            List<SingleParameterClosureSourceForm> singleParameterClosureForms,
            List<TrailingClosureOrigin> trailingClosureOrigins,
            List<ContextualElseOrigin> contextualElseOrigins,
            List<ContextualUntilOrigin> contextualUntilOrigins) {
        public ToolingProjection {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(program, "program");
            tokens = List.copyOf(tokens);
            trivia = List.copyOf(trivia);
            sequenceSeparators = List.copyOf(sequenceSeparators);
            singleParameterClosureForms = List.copyOf(singleParameterClosureForms);
            trailingClosureOrigins = List.copyOf(trailingClosureOrigins);
            contextualElseOrigins = List.copyOf(contextualElseOrigins);
            contextualUntilOrigins = List.copyOf(contextualUntilOrigins);
        }

        /** The five source-fact families of {@link #program()}. */
        public ProtosParserSourceFacts sourceFacts() {
            return ProtosParserSourceFacts.of(
                    sequenceSeparators,
                    singleParameterClosureForms,
                    trailingClosureOrigins,
                    contextualElseOrigins,
                    contextualUntilOrigins);
        }
    }

    /** Inert typed projection of a strict lexical partition: grammar tokens and trivia. */
    public record LexicalProjection(List<TokenOccurrence> tokens, List<TriviaOccurrence> trivia) {
        public LexicalProjection {
            tokens = List.copyOf(tokens);
            trivia = List.copyOf(trivia);
        }
    }

    /** Grammar piece kinds: the guest lexer spells each exactly as its TokenType constant. */
    private static final Map<String, TokenType> TOKEN_TYPES = tokenTypes();

    private final String source;
    private final int[] utf16;
    private final int scalars;
    private final IdentityHashMap<ProtosObjectValue, Object> values = new IdentityHashMap<>();
    /**
     * Each written BracedBody that the projection turned into an attached Closure (trailing Call
     * body, contextual if/else branch, while/until/for body) and that very Closure. Kept apart
     * from {@link #values}, whose representation of records is unchanged.
     */
    private final IdentityHashMap<ProtosObjectValue, SurfaceClosure> attached = new IdentityHashMap<>();
    private ProtosObjectValue programRecord;

    private ProtosGuestSurfaceProjection(String source) {
        this.source = source;
        this.utf16 = utf16Offsets(source);
        this.scalars = utf16.length - 1;
    }

    /**
     * Projects the guest Program {@code root} recognized from exactly {@code source}. Must run while
     * the compiler Context that owns {@code root} is entered; the answer holds no guest value.
     */
    @TruffleBoundary
    static SurfaceSequence project(Object root, String source) {
        return new ProtosGuestSurfaceProjection(source).projectProgram(root);
    }

    /**
     * Projects the complete answer {@code { root, source, pieces, facts }} of the private {@code
     * Frontend.parseTooling} for exactly {@code source}. One projection instance projects the
     * Program once and resolves every fact through its identity map. Must run while the compiler
     * Context that owns {@code result} is entered; the answer holds no guest value, and a
     * malformed answer yields no partial result.
     */
    @TruffleBoundary
    static ToolingProjection projectTooling(Object result, String source) {
        ProtosGuestSurfaceProjection projection = new ProtosGuestSurfaceProjection(source);
        ProtosObjectValue answer = record(result, "tooling result");
        if (!source.equals(text(answer, "source"))) {
            throw new MalformedRecordException("retained source differs from the recognized source");
        }
        SurfaceSequence program = projection.projectProgram(field(answer, "root"));
        LexicalProjection lexical = projection.projectPieces(field(answer, "pieces"));
        ProtosObjectValue facts = child(answer, "facts");
        return new ToolingProjection(
                source,
                program,
                lexical.tokens(),
                lexical.trivia(),
                projection.sequenceSeparators(facts),
                projection.singleParameterClosureForms(facts),
                projection.trailingClosureOrigins(facts),
                projection.contextualElseOrigins(facts),
                projection.contextualUntilOrigins(facts));
    }

    /**
     * Projects the strict {@code pieces} Array the guest lexer answered for exactly {@code source}.
     * Must run while the compiler Context that owns {@code pieces} is entered.
     */
    @TruffleBoundary
    static LexicalProjection projectLexical(Object pieces, String source) {
        return new ProtosGuestSurfaceProjection(source).projectPieces(pieces);
    }

    private static Map<String, TokenType> tokenTypes() {
        Map<String, TokenType> types = new java.util.HashMap<>();
        for (TokenType type : TokenType.values()) {
            types.put(type.name(), type);
        }
        return Map.copyOf(types);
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
        programRecord = root;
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
        SurfaceClosure closure =
                new SurfaceClosure(parameters, bodySequence(body), false, span(requireKind(body, "BracedBody")));
        if (attached.put(body, closure) != null) {
            throw new MalformedRecordException("a braced body occurs twice in the tree");
        }
        return closure;
    }

    /** The Java sequence of a written braced body; an empty body spans between its braces. */
    private SurfaceSequence bodySequence(ProtosObjectValue body) {
        List<SurfaceExpression> items = valuesOf(bodyItems(body), SurfaceExpression.class);
        long start = integer(body, "start");
        long end = integer(body, "end");
        return new SurfaceSequence(items, sequenceSpan(items, span(start + 1, end - 1)));
    }

    // Retained lexical pieces ----------------------------------------------------------------------

    /**
     * Converts the already recognized pieces: grammar pieces become tokens with their guest
     * lexeme (NUMBER spelling, decoded STRING value, canonical NEWLINE, empty EOF), trivia keep
     * their kind and exact interval only. Source characters are never examined: the pieces must
     * partition the source contiguously and end with the single EOF piece; ERROR and unknown
     * pieces are rejected.
     */
    private LexicalProjection projectPieces(Object piecesValue) {
        if (!(piecesValue instanceof ProtosArrayValue array)) {
            throw new MalformedRecordException("pieces is not an Array");
        }
        int size = array.indexedSize();
        List<TokenOccurrence> tokens = new ArrayList<>(size);
        List<TriviaOccurrence> trivia = new ArrayList<>();
        long expectedStart = 0;
        boolean ended = false;
        for (int i = 0; i < size; i++) {
            ProtosObjectValue piece = record(array.indexedAt(i), "piece");
            if (ended) {
                throw new MalformedRecordException("piece after EOF");
            }
            long start = integer(piece, "start");
            long end = integer(piece, "end");
            if (start != expectedStart) {
                throw new MalformedRecordException("non-contiguous source partition at " + start);
            }
            SourceSpan span = span(start, end);
            String pieceKind = kind(piece);
            TriviaKind triviaKind = switch (pieceKind) {
                case "HORIZONTAL_WHITESPACE" -> TriviaKind.HORIZONTAL_WHITESPACE;
                case "LINE_COMMENT" -> TriviaKind.LINE_COMMENT;
                case "BLOCK_COMMENT" -> TriviaKind.BLOCK_COMMENT;
                case "ERROR" -> throw new MalformedRecordException(
                        "ERROR piece in a strict projection at " + start);
                default -> null;
            };
            if (triviaKind != null) {
                if (start == end || !isNull(field(piece, "lexeme"))) {
                    throw new MalformedRecordException("malformed trivia piece at " + start);
                }
                trivia.add(new TriviaOccurrence(triviaKind, span));
            } else {
                TokenType type = TOKEN_TYPES.get(pieceKind);
                if (type == null) {
                    throw new MalformedRecordException("unknown piece kind " + pieceKind);
                }
                String lexeme = text(piece, "lexeme");
                if (type == TokenType.EOF) {
                    if (start != scalars || end != scalars || !lexeme.isEmpty()) {
                        throw new MalformedRecordException("malformed EOF piece at " + start);
                    }
                    ended = true;
                } else if (start == end) {
                    throw new MalformedRecordException("empty token piece at " + start);
                } else if (type == TokenType.NEWLINE && !"\n".equals(lexeme)) {
                    throw new MalformedRecordException("non-canonical NEWLINE lexeme at " + start);
                }
                tokens.add(new TokenOccurrence(new Token(type, lexeme), span));
            }
            expectedStart = end;
        }
        if (!ended) {
            throw new MalformedRecordException("missing EOF piece");
        }
        return new LexicalProjection(tokens, trivia);
    }

    // Source facts -------------------------------------------------------------------------------

    /**
     * The Surface value already projected for {@code reference}, resolved by identity only. A
     * record outside the projected tree, the Program record itself or a value of another type is
     * rejected.
     */
    private <T> T projected(ProtosObjectValue reference, Class<T> type) {
        if (reference == programRecord || !values.containsKey(reference)) {
            throw new MalformedRecordException("fact refers to a record outside the projected tree");
        }
        return value(reference, type);
    }

    /** Requires {@code body} to be the written BracedBody projected as exactly {@code closure}. */
    private void requireAttached(ProtosObjectValue body, SurfaceClosure closure) {
        if (closure == null || attached.get(requireKind(body, "BracedBody")) != closure) {
            throw new MalformedRecordException("fact body is not the owner's attached Closure");
        }
    }

    private List<SequenceSeparatorFact> sequenceSeparators(ProtosObjectValue facts) {
        List<SequenceSeparatorFact> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "sequenceSeparators")) {
            SequenceContext context = switch (text(fact, "context")) {
                case "PROGRAM" -> SequenceContext.PROGRAM;
                case "CLOSURE_BODY" -> SequenceContext.CLOSURE_BODY;
                case "OBJECT_BODY" -> SequenceContext.OBJECT_BODY;
                case "MAP_CONSTRUCTION" -> SequenceContext.MAP_CONSTRUCTION;
                default -> throw new MalformedRecordException("unsupported sequence context");
            };
            SequenceSeparatorKind kind = switch (text(fact, "kind")) {
                case "SEMICOLON" -> SequenceSeparatorKind.SEMICOLON;
                case "LOGICAL_NEWLINE" -> SequenceSeparatorKind.LOGICAL_NEWLINE;
                default -> throw new MalformedRecordException("unsupported separator kind");
            };
            out.add(new SequenceSeparatorFact(
                    context,
                    element(context, child(fact, "preceding")),
                    kind,
                    spanField(fact, "separatorSpan"),
                    element(context, child(fact, "following"))));
        }
        return out;
    }

    private SequenceElement element(SequenceContext context, ProtosObjectValue reference) {
        return switch (context) {
            case PROGRAM, CLOSURE_BODY -> new ExpressionElement(projected(reference, SurfaceExpression.class));
            case OBJECT_BODY -> new ObjectItemElement(projected(reference, SurfaceObjectItem.class));
            case MAP_CONSTRUCTION -> new MapEntryElement(
                    projected(reference, SurfaceMapConstruction.Entry.class));
        };
    }

    private List<SingleParameterClosureSourceForm> singleParameterClosureForms(ProtosObjectValue facts) {
        List<SingleParameterClosureSourceForm> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "singleParameterClosureForms")) {
            SurfaceClosure closure = projected(child(fact, "closure"), SurfaceClosure.class);
            if (closure.parameters().size() != 1) {
                throw new MalformedRecordException("single-parameter form of another Closure");
            }
            SingleParameterClosureForm form = switch (text(fact, "form")) {
                case "BARE" -> SingleParameterClosureForm.BARE;
                case "PARENTHESIZED" -> SingleParameterClosureForm.PARENTHESIZED;
                default -> throw new MalformedRecordException("unsupported parameter form");
            };
            out.add(new SingleParameterClosureSourceForm(closure, form));
        }
        return out;
    }

    private List<TrailingClosureOrigin> trailingClosureOrigins(ProtosObjectValue facts) {
        List<TrailingClosureOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "trailingClosureOrigins")) {
            SurfaceExpression owner = projected(child(fact, "owner"), SurfaceExpression.class);
            SurfaceClosure closure = switch (owner) {
                case SurfaceCall call -> finalPositionalClosure(call);
                case SurfaceContextualWhile loop -> loop.body();
                case SurfaceContextualIf branch -> branch.trueBranch();
                case SurfaceContextualFor loop -> loop.body();
                default -> throw new MalformedRecordException(
                        "unsupported trailing body owner " + owner.getClass().getSimpleName());
            };
            requireAttached(child(fact, "body"), closure);
            out.add(new TrailingClosureOrigin(owner, closure));
        }
        return out;
    }

    /** The Closure of the final positional argument of {@code call}, or {@code null}. */
    private static SurfaceClosure finalPositionalClosure(SurfaceCall call) {
        List<SurfaceArgument> arguments = call.arguments();
        if (arguments.isEmpty()) {
            return null;
        }
        SurfaceArgument last = arguments.get(arguments.size() - 1);
        return !last.spread() && last.name().isEmpty() && last.expression() instanceof SurfaceClosure closure
                ? closure
                : null;
    }

    private List<ContextualElseOrigin> contextualElseOrigins(ProtosObjectValue facts) {
        List<ContextualElseOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "contextualElseOrigins")) {
            SurfaceContextualIf owner = projected(child(fact, "owner"), SurfaceContextualIf.class);
            requireAttached(child(fact, "falseBody"), owner.falseBranch());
            out.add(new ContextualElseOrigin(owner, spanField(fact, "elseSpan"), owner.falseBranch()));
        }
        return out;
    }

    private List<ContextualUntilOrigin> contextualUntilOrigins(ProtosObjectValue facts) {
        List<ContextualUntilOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "contextualUntilOrigins")) {
            SurfaceContextualUntil owner = projected(child(fact, "owner"), SurfaceContextualUntil.class);
            requireAttached(child(fact, "body"), owner.body());
            out.add(new ContextualUntilOrigin(
                    owner, owner.body(), spanField(fact, "untilSpan"), spanField(fact, "suffixSpan")));
        }
        return out;
    }

    private static SourceSpan sequenceSpan(List<SurfaceExpression> items, SourceSpan empty) {
        if (items.isEmpty()) {
            return empty;
        }
        return new SourceSpan(
                items.get(0).span().startOffset(), items.get(items.size() - 1).span().endOffset());
    }
}
