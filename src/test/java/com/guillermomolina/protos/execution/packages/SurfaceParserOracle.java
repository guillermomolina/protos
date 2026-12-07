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

import com.guillermomolina.protos.lexer.HandwrittenLexerOracle;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.HandwrittenParserOracle;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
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
import com.guillermomolina.protos.source.SourceSpan;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test-only projection of the existing Java tooling parser into the test-local record
 * projection emitted by the dependent package fixture ({@code parse} modes).
 *
 * <p>The Java lexer and {@link HandwrittenParserOracle#forTooling} (the temporary test-only oracle) parse the source; nothing is
 * canonicalized, lowered, compiled or executed. The normalization is explicit and narrow: the
 * root Surface sequence becomes the Program spanning the whole source, UTF-16 offsets become
 * Unicode scalar offsets, a written Closure body is distinguished from the synthetic sequence of
 * an expression body, a trailing Closure is separated from the explicit arguments, the
 * contextual {@code for} binder is read from its synthetic body Parameter, and delimiter or
 * keyword spans absent from the Java Surface AST are derived from the Java token occurrences and
 * source facts. No grammar is recognized here.</p>
 */
final class SurfaceParserOracle {
    /** Outcome class of one source. */
    enum Status {
        OK,
        LEXICAL,
        SYNTAX
    }

    /** One oracle outcome; {@code projection} is present only for {@link Status#OK}. */
    record Outcome(Status status, String projection) {
        String line() {
            return status == Status.OK ? "PARSE OK " + projection : "PARSE " + status.name();
        }
    }

    private final String source;
    private final int[] scalars;
    private final List<TokenOccurrence> tokens;
    private final Set<SurfaceClosure> trailingClosures =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<SurfaceClosure, ProtosParserSourceFacts.SingleParameterClosureForm> forms =
            new IdentityHashMap<>();
    private final Map<SurfaceContextualIf, SourceSpan> elseSpans = new IdentityHashMap<>();

    private SurfaceParserOracle(
            String source, List<TokenOccurrence> occurrences, ProtosParserSourceFacts facts) {
        this.source = source;
        this.scalars = ProtosI185SourceLexerTestSupport.scalarIndex(source);
        List<TokenOccurrence> significant = new ArrayList<>();
        for (TokenOccurrence occurrence : occurrences) {
            // EOF has a zero-width interval at the last token's end. It must
            // not replace that written token in before(end) span queries.
            if (occurrence.token().type() != TokenType.NEWLINE
                    && occurrence.token().type() != TokenType.EOF) {
                significant.add(occurrence);
            }
        }
        this.tokens = significant;
        for (ProtosParserSourceFacts.TrailingClosureOrigin origin : facts.trailingClosureOrigins()) {
            if (origin.owner() instanceof SurfaceCall) {
                trailingClosures.add(origin.closure());
            }
        }
        for (ProtosParserSourceFacts.SingleParameterClosureSourceForm form
                : facts.singleParameterClosureForms()) {
            forms.put(form.closure(), form.form());
        }
        for (ProtosParserSourceFacts.ContextualElseOrigin origin : facts.contextualElseOrigins()) {
            elseSpans.put(origin.owner(), origin.elseSpan());
        }
    }

    /** Parses {@code source} with the Java tooling parser and projects the result. */
    static Outcome parse(String source) {
        List<TokenOccurrence> occurrences;
        try {
            occurrences = new HandwrittenLexerOracle(source).tokenizeOccurrences();
        } catch (LexicalError failure) {
            return new Outcome(Status.LEXICAL, null);
        }
        HandwrittenParserOracle.SourceFactsBuilder facts = new HandwrittenParserOracle.SourceFactsBuilder();
        SurfaceSequence program;
        try {
            program = HandwrittenParserOracle.forTooling(occurrences, facts).parseProgram();
        } catch (ParseError failure) {
            return new Outcome(Status.SYNTAX, null);
        }
        SurfaceParserOracle oracle = new SurfaceParserOracle(source, occurrences, facts.build());
        StringBuilder out = new StringBuilder();
        oracle.record(out, "Program", 0, source.length());
        oracle.list(out, program.expressions());
        out.append(')');
        return new Outcome(Status.OK, out.toString());
    }

    // Field encoding --------------------------------------------------------------------------

    private int scalar(int utf16) {
        return scalars[utf16];
    }

    private void record(StringBuilder out, String kind, int start, int end) {
        out.append('(').append(kind).append(' ').append(scalar(start)).append(' ')
                .append(scalar(end));
    }

    private void record(StringBuilder out, String kind, SourceSpan span) {
        record(out, kind, span.startOffset(), span.endOffset());
    }

    private static void text(StringBuilder out, String text) {
        out.append(' ');
        if (text.isEmpty()) {
            out.append('.');
        } else {
            out.append(Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private static void word(StringBuilder out, String word) {
        out.append(' ').append(word);
    }

    private static void nil(StringBuilder out) {
        out.append(" _");
    }

    private void span(StringBuilder out, int start, int end) {
        out.append(' ').append(scalar(start)).append(':').append(scalar(end));
    }

    private void span(StringBuilder out, SourceSpan span) {
        span(out, span.startOffset(), span.endOffset());
    }

    private void span(StringBuilder out, TokenOccurrence token) {
        span(out, token.span());
    }

    private void list(StringBuilder out, List<? extends SurfaceExpression> expressions) {
        out.append(" [");
        for (int i = 0; i < expressions.size(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            expression(out, expressions.get(i));
        }
        out.append(']');
    }

    private void child(StringBuilder out, SurfaceExpression expression) {
        if (expression == null) {
            nil(out);
        } else {
            out.append(' ');
            expression(out, expression);
        }
    }

    // Token navigation (significant tokens, UTF-16 offsets) -------------------------------------

    /** First significant token starting at or after {@code offset}. */
    private TokenOccurrence after(int offset) {
        int low = 0;
        int high = tokens.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (tokens.get(middle).span().startOffset() < offset) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return tokens.get(low);
    }

    /** Last significant token ending at or before {@code offset}. */
    private TokenOccurrence before(int offset) {
        int low = 0;
        int high = tokens.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (tokens.get(middle).span().endOffset() <= offset) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return tokens.get(low - 1);
    }

    /** The token following {@code token}. */
    private TokenOccurrence next(TokenOccurrence token) {
        return after(token.span().endOffset());
    }

    private TokenOccurrence firstOfType(int offset, TokenType type) {
        TokenOccurrence token = after(offset);
        while (token.token().type() != type) {
            token = next(token);
        }
        return token;
    }

    // Projection ------------------------------------------------------------------------------

    private void expression(StringBuilder out, SurfaceExpression expression) {
        switch (expression) {
            case SurfaceLiteral literal -> {
                record(out, "Literal", literal.span());
                word(out, literal.kind().name());
                if (literal.kind() == SurfaceLiteral.Kind.NUMBER
                        || literal.kind() == SurfaceLiteral.Kind.STRING) {
                    text(out, literal.value());
                } else {
                    switch (literal.kind()) {
                        case TRUE -> word(out, "true");
                        case FALSE -> word(out, "false");
                        case NULL -> nil(out);
                        default -> throw new IllegalStateException("unexpected literal kind");
                    }
                }
            }
            case SurfaceName name -> {
                record(out, "Name", name.span());
                text(out, name.name());
            }
            case SurfaceIntrinsic intrinsic -> {
                record(out, "Intrinsic", intrinsic.span());
                word(out, intrinsic.kind() == SurfaceIntrinsic.Kind.THIS ? "this" : "context");
            }
            case SurfaceGroup group -> {
                record(out, "Group", group.span());
                child(out, group.expression());
            }
            case SurfaceMember member -> {
                record(out, "Member", member.span());
                child(out, member.receiver());
                text(out, member.name());
                span(out, before(member.span().endOffset()));
            }
            case SurfaceCall call -> call(out, call);
            case SurfaceSuperSend send -> {
                record(out, "SuperSend", send.span());
                TokenOccurrence name = next(next(after(send.span().startOffset())));
                text(out, send.message());
                span(out, name);
                arguments(out, send.arguments());
                span(out, next(name).span().startOffset(), send.span().endOffset());
            }
            case SurfaceIndex index -> {
                record(out, "Index", index.span());
                child(out, index.receiver());
                child(out, index.index());
                span(out, after(index.receiver().span().endOffset()).span().startOffset(),
                        index.span().endOffset());
            }
            case SurfaceArrayConstruction array -> {
                record(out, "ArrayConstruction", array.span());
                arguments(out, array.arguments());
            }
            case SurfaceMapConstruction map -> {
                record(out, "MapConstruction", map.span());
                out.append(' ');
                table(out, after(map.span().startOffset() + 1).span().startOffset(), map);
            }
            case SurfaceObject object -> object(out, object);
            case SurfaceClosure closure -> closure(out, closure);
            case SurfaceUnary unary -> {
                record(out, "Unary", unary.span());
                word(out, unary.operator());
                span(out, after(unary.span().startOffset()));
                child(out, unary.operand());
            }
            case SurfaceBinary binary -> {
                record(out, "Binary", binary.span());
                word(out, binary.operator());
                span(out, after(binary.left().span().endOffset()));
                child(out, binary.left());
                child(out, binary.right());
            }
            case SurfaceSlotCreation creation -> {
                record(out, "SlotCreation", creation.span());
                child(out, creation.target());
                span(out, after(creation.target().span().endOffset()));
                child(out, creation.value());
            }
            case SurfaceAssignment assignment -> {
                record(out, "Assignment", assignment.span());
                child(out, assignment.target());
                span(out, after(assignment.target().span().endOffset()));
                child(out, assignment.value());
            }
            case SurfaceMultipleSlotCreation creation -> {
                record(out, "MultipleSlotCreation", creation.span());
                list(out, creation.targets());
                SurfaceName last = creation.targets().get(creation.targets().size() - 1);
                TokenOccurrence close = after(last.span().endOffset());
                span(out, creation.span().startOffset(), close.span().endOffset());
                span(out, next(close));
                child(out, creation.value());
            }
            case SurfaceNonLocalReturn exit -> {
                record(out, "NonLocalReturn", exit.span());
                word(out, exit.spelling().lexeme());
                span(out, after(exit.span().startOffset()));
                child(out, exit.expression());
            }
            case SurfaceContextualIf conditional -> {
                record(out, "ContextualIf", conditional.span());
                child(out, conditional.condition());
                header(out, conditional.span(), conditional.trueBranch().span().startOffset());
                body(out, conditional.trueBranch());
                SourceSpan elseSpan = elseSpans.get(conditional);
                if (conditional.falseBranch() == null) {
                    nil(out);
                    nil(out);
                } else {
                    span(out, elseSpan);
                    body(out, conditional.falseBranch());
                }
            }
            case SurfaceContextualWhile loop -> {
                record(out, "ContextualWhile", loop.span());
                child(out, loop.condition());
                header(out, loop.span(), loop.body().span().startOffset());
                body(out, loop.body());
            }
            case SurfaceContextualUntil loop -> {
                record(out, "ContextualUntil", loop.span());
                body(out, loop.body());
                span(out, loop.untilSpan());
                child(out, loop.condition());
                span(out, after(loop.untilSpan().endOffset()).span().startOffset(),
                        loop.span().endOffset());
            }
            case SurfaceContextualFor loop -> {
                record(out, "ContextualFor", loop.span());
                word(out, loop.kind().name());
                SurfaceParameter binder = loop.body().parameters().get(0);
                text(out, binder.name());
                span(out, binder.span());
                header(out, loop.span(), loop.body().span().startOffset());
                child(out, loop.iterable());
                child(out, loop.start());
                child(out, loop.stop());
                child(out, loop.step());
                body(out, loop.body());
            }
            case SurfaceContextualMatch selection -> {
                record(out, "ContextualMatch", selection.span());
                child(out, selection.subject());
                header(out, selection.span(), selection.table().span().startOffset());
                out.append(' ');
                table(out, selection.table().span().startOffset(), selection.table());
            }
            default -> throw new IllegalStateException(
                    "unprojected Surface node " + expression.getClass().getSimpleName());
        }
        out.append(')');
    }

    /** The parenthesized header after the keyword at {@code owner}'s start, closed before {@code bodyStart}. */
    private void header(StringBuilder out, SourceSpan owner, int bodyStart) {
        TokenOccurrence open = next(after(owner.startOffset()));
        span(out, open.span().startOffset(), before(bodyStart).span().endOffset());
    }

    private void call(StringBuilder out, SurfaceCall call) {
        record(out, "Call", call.span());
        child(out, call.receiver());
        List<SurfaceArgument> explicit = call.arguments();
        SurfaceClosure trailing = null;
        if (!explicit.isEmpty()
                && explicit.get(explicit.size() - 1).expression() instanceof SurfaceClosure closure
                && trailingClosures.contains(closure)) {
            trailing = closure;
            explicit = explicit.subList(0, explicit.size() - 1);
        }
        arguments(out, explicit);
        int open = after(call.receiver().span().endOffset()).span().startOffset();
        int close = trailing == null
                ? call.span().endOffset()
                : before(trailing.span().startOffset()).span().endOffset();
        span(out, open, close);
        if (trailing == null) {
            nil(out);
        } else {
            body(out, trailing);
        }
    }

    private void arguments(StringBuilder out, List<SurfaceArgument> arguments) {
        out.append(" [");
        for (int i = 0; i < arguments.size(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            SurfaceArgument argument = arguments.get(i);
            record(out, "Argument", argument.span());
            if (argument.spread()) {
                word(out, "SPREAD");
                nil(out);
                nil(out);
            } else if (argument.name().isPresent()) {
                String name = argument.name().get();
                word(out, "NAMED");
                text(out, name);
                span(out, argument.span().startOffset(), argument.span().startOffset() + name.length());
            } else {
                word(out, "POSITIONAL");
                nil(out);
                nil(out);
            }
            child(out, argument.expression());
            out.append(')');
        }
        out.append(']');
    }

    private void object(StringBuilder out, SurfaceObject object) {
        record(out, "Object", object.span());
        child(out, object.parent().orElse(null));
        out.append(" [");
        for (int i = 0; i < object.items().size(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            SurfaceObjectItem item = object.items().get(i);
            record(out, "ObjectItem", item.span());
            word(out, item.composition() ? "COMPOSITION" : "EXPRESSION");
            child(out, item.expression());
            out.append(')');
        }
        out.append(']');
        int open = object.parent().isPresent()
                ? firstOfType(object.parent().get().span().endOffset(), TokenType.LBRACE)
                        .span().startOffset()
                : object.span().startOffset();
        span(out, open, object.span().endOffset());
    }

    private void closure(StringBuilder out, SurfaceClosure closure) {
        record(out, "Closure", closure.span());
        List<SurfaceParameter> parameters = closure.parameters();
        int searchFrom = parameters.isEmpty()
                ? closure.span().startOffset()
                : parameters.get(parameters.size() - 1).span().endOffset();
        TokenOccurrence arrow = firstOfType(searchFrom, TokenType.FAT_ARROW);
        out.append(" [");
        for (int i = 0; i < parameters.size(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            parameter(out, parameters.get(i));
        }
        out.append(']');
        boolean bare = parameters.size() == 1
                && forms.get(closure) == ProtosParserSourceFacts.SingleParameterClosureForm.BARE;
        word(out, bare ? "BARE" : "PARENTHESIZED");
        span(out, closure.span().startOffset(), before(arrow.span().startOffset()).span().endOffset());
        span(out, arrow);
        if (closure.expressionBody()) {
            child(out, closure.body().expressions().get(0));
        } else {
            out.append(' ');
            record(out, "BracedBody",
                    firstOfType(arrow.span().endOffset(), TokenType.LBRACE).span().startOffset(),
                    closure.span().endOffset());
            list(out, closure.body().expressions());
            out.append(')');
        }
    }

    private void parameter(StringBuilder out, SurfaceParameter parameter) {
        record(out, "Parameter", parameter.span());
        int start = parameter.span().startOffset();
        int end = parameter.span().endOffset();
        if (parameter.rest()) {
            word(out, "REST");
            text(out, parameter.name());
            span(out, end - parameter.name().length(), end);
            nil(out);
        } else if (parameter.defaultValue().isPresent()) {
            word(out, "DEFAULT");
            text(out, parameter.name());
            span(out, start, start + parameter.name().length());
            child(out, parameter.defaultValue().get());
        } else {
            word(out, "PLAIN");
            text(out, parameter.name());
            span(out, start, start + parameter.name().length());
            nil(out);
        }
        out.append(')');
    }

    /** A written braced body: a trailing, contextual or Closure body Closure of the Java AST. */
    private void body(StringBuilder out, SurfaceClosure closure) {
        out.append(' ');
        record(out, "BracedBody", closure.span());
        list(out, closure.body().expressions());
        out.append(')');
    }

    private void table(StringBuilder out, int open, SurfaceMapConstruction table) {
        record(out, "MapTable", open, table.span().endOffset());
        out.append(" [");
        for (int i = 0; i < table.entries().size(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            SurfaceMapConstruction.Entry entry = table.entries().get(i);
            record(out, "MapEntry", entry.span());
            child(out, entry.key());
            child(out, entry.value());
            out.append(')');
        }
        out.append("])");
    }
}
