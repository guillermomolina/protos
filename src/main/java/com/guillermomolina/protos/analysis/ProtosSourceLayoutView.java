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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.guillermomolina.protos.analysis;

import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.lexer.ProtosLexer.TriviaKind;
import com.guillermomolina.protos.lexer.ProtosLexer.TriviaOccurrence;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ExpressionElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.MapEntryElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ObjectItemElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorKind;
import com.guillermomolina.protos.parser.ast.SurfaceArgument;
import com.guillermomolina.protos.parser.ast.SurfaceArrayConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceAssignment;
import com.guillermomolina.protos.parser.ast.SurfaceBinary;
import com.guillermomolina.protos.parser.ast.SurfaceCall;
import com.guillermomolina.protos.parser.ast.SurfaceContextualFor;
import com.guillermomolina.protos.parser.ast.SurfaceContextualIf;
import com.guillermomolina.protos.parser.ast.SurfaceContextualMatch;
import com.guillermomolina.protos.parser.ast.SurfaceContextualUntil;
import com.guillermomolina.protos.parser.ast.SurfaceContextualWhile;
import com.guillermomolina.protos.parser.ast.SurfaceClosure;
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
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable editor-neutral on-demand source-layout view.
 *
 * <p>The immutable snapshot remains the exact raw-source authority. This view
 * groups canonical token occurrences, the canonical Surface AST, opt-in trivia,
 * and parser source facts. It is not a CST and owns no formatter policy.</p>
 */
public final class ProtosSourceLayoutView {
    public enum CommentPlacement {
        OWN_LINE,
        END_OF_LINE,
        EMBEDDED_BETWEEN_TOKENS
    }

    public enum CommentBoundaryKind {
        NONE,
        SEQUENCE_SEPARATOR,
        TRAILING_CLOSURE,
        CONTEXTUAL_WHILE_BEFORE_LPAREN,
        CONTEXTUAL_WHILE_AFTER_LPAREN,
        CONTEXTUAL_IF_BEFORE_LPAREN,
        CONTEXTUAL_IF_AFTER_LPAREN,
        CONTEXTUAL_IF_BEFORE_ELSE,
        CONTEXTUAL_IF_AFTER_ELSE,
        CONTEXTUAL_UNTIL_BEFORE_KEYWORD,
        CONTEXTUAL_UNTIL_BEFORE_LPAREN,
        CONTEXTUAL_UNTIL_AFTER_LPAREN,
        CONTEXTUAL_FOR_BEFORE_LPAREN,
        CONTEXTUAL_FOR_AFTER_LPAREN,
        CONTEXTUAL_FOR_BEFORE_IN,
        CONTEXTUAL_FOR_AFTER_IN,
        CONTEXTUAL_FOR_AFTER_BINDER,
        CONTEXTUAL_FOR_BEFORE_START,
        CONTEXTUAL_FOR_AFTER_START,
        CONTEXTUAL_FOR_BEFORE_STOP,
        CONTEXTUAL_FOR_AFTER_STOP,
        CONTEXTUAL_FOR_BEFORE_STEP,
        CONTEXTUAL_MATCH_BEFORE_LPAREN,
        CONTEXTUAL_MATCH_AFTER_LPAREN,
        CONTEXTUAL_MATCH_BEFORE_RPAREN,
        CONTEXTUAL_MATCH_BEFORE_TABLE,
        MAP_TABLE_EMPTY,
        MAP_TABLE_BEFORE_FIRST_ENTRY,
        MAP_TABLE_AFTER_LAST_ENTRY,
        MAP_ENTRY_BEFORE_COLON,
        MAP_ENTRY_AFTER_COLON,
        BRACED_BODY_EMPTY,
        BRACED_BODY_BEFORE_FIRST,
        BRACED_BODY_AFTER_LAST,
        NON_LOCAL_RETURN_OPERAND,
        NAMED_ARGUMENT_BEFORE_COLON,
        NAMED_ARGUMENT_AFTER_COLON,
        DOCUMENT_PREFIX,
        DOCUMENT_SUFFIX
    }

    /**
     * Source-position-independent location in the canonical Surface tree.
     */
    public record StructuralPath(
            String root,
            List<StructuralStep> steps) {
        public StructuralPath {
            Objects.requireNonNull(root, "root");
            if (root.isEmpty()) {
                throw new IllegalArgumentException(
                        "structural path root must not be empty");
            }
            steps = List.copyOf(
                    Objects.requireNonNull(steps, "steps"));
        }

        static StructuralPath programRoot() {
            return new StructuralPath("program", List.of());
        }

        StructuralPath child(String role) {
            return child(role, -1);
        }

        StructuralPath child(String role, int index) {
            List<StructuralStep> childSteps =
                    new ArrayList<>(steps);
            childSteps.add(new StructuralStep(role, index));
            return new StructuralPath(root, childSteps);
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder(root);
            for (StructuralStep step : steps) {
                text.append('/').append(step.role());
                if (step.index() >= 0) {
                    text.append('[')
                            .append(step.index())
                            .append(']');
                }
            }
            return text.toString();
        }
    }

    public record StructuralStep(
            String role,
            int index) {
        public StructuralStep {
            Objects.requireNonNull(role, "role");
            if (role.isEmpty()) {
                throw new IllegalArgumentException(
                        "structural role must not be empty");
            }
            if (index < -1) {
                throw new IllegalArgumentException(
                        "structural index must be -1 or non-negative");
            }
        }
    }

    public record CommentAttachment(
            TriviaOccurrence comment,
            CommentPlacement placement,
            Optional<StructuralPath> preceding,
            Optional<StructuralPath> following,
            CommentBoundaryKind boundaryKind,
            Optional<SequenceSeparatorKind> sequenceSeparatorKind) {
        public CommentAttachment {
            Objects.requireNonNull(comment, "comment");
            Objects.requireNonNull(placement, "placement");
            Objects.requireNonNull(preceding, "preceding");
            Objects.requireNonNull(following, "following");
            Objects.requireNonNull(boundaryKind, "boundaryKind");
            Objects.requireNonNull(
                    sequenceSeparatorKind,
                    "sequenceSeparatorKind");

            if (comment.kind() != TriviaKind.LINE_COMMENT
                    && comment.kind() != TriviaKind.BLOCK_COMMENT) {
                throw new IllegalArgumentException(
                        "comment attachment requires comment trivia");
            }

            if ((boundaryKind
                            == CommentBoundaryKind.SEQUENCE_SEPARATOR)
                    != sequenceSeparatorKind.isPresent()) {
                throw new IllegalArgumentException(
                        "sequence separator kind must exist only "
                                + "for sequence boundaries");
            }
        }
    }

    public enum StructuralFormKind {
        GROUP,
        ARRAY_CONSTRUCTION,
        MAP_CONSTRUCTION,
        CONTEXTUAL_MATCH,
        CLOSURE_EXPRESSION_BODY,
        CLOSURE_BLOCK_BODY
    }

    public record TokenSpelling(
            TokenType type,
            String rawText) {
        public TokenSpelling {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(rawText, "rawText");
        }
    }

    public record CommentProjection(
            TriviaKind kind,
            String rawText,
            CommentPlacement placement,
            Optional<StructuralPath> preceding,
            Optional<StructuralPath> following,
            CommentBoundaryKind boundaryKind,
            Optional<SequenceSeparatorKind> sequenceSeparatorKind,
            boolean blankLineBefore,
            boolean blankLineAfter) {
        public CommentProjection {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(rawText, "rawText");
            Objects.requireNonNull(placement, "placement");
            Objects.requireNonNull(preceding, "preceding");
            Objects.requireNonNull(following, "following");
            Objects.requireNonNull(boundaryKind, "boundaryKind");
            Objects.requireNonNull(
                    sequenceSeparatorKind,
                    "sequenceSeparatorKind");
        }
    }

    public record StructuralFormProjection(
            StructuralPath path,
            StructuralFormKind kind) {
        public StructuralFormProjection {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(kind, "kind");
        }
    }

    public record SequenceSeparatorProjection(
            ProtosParserSourceFacts.SequenceContext context,
            StructuralPath preceding,
            SequenceSeparatorKind kind,
            boolean blankLine,
            StructuralPath following) {
        public SequenceSeparatorProjection {
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(preceding, "preceding");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(following, "following");
        }
    }

    public record ClosureFormProjection(
            StructuralPath closure,
            ProtosParserSourceFacts.SingleParameterClosureForm form) {
        public ClosureFormProjection {
            Objects.requireNonNull(closure, "closure");
            Objects.requireNonNull(form, "form");
        }
    }

    public record TrailingClosureProjection(
            StructuralPath call,
            StructuralPath closure) {
        public TrailingClosureProjection {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(closure, "closure");
        }
    }

    /**
     * D211 paired {@code else} of a two-arm contextual if. {@code elseToken}
     * is the index of the {@code else} identifier in the projected token
     * list, so the token boundary survives without source offsets.
     */
    public record ContextualElseProjection(
            StructuralPath conditional,
            int elseToken,
            StructuralPath falseBranch) {
        public ContextualElseProjection {
            Objects.requireNonNull(conditional, "conditional");
            Objects.requireNonNull(falseBranch, "falseBranch");
            if (elseToken < 0) {
                throw new IllegalArgumentException(
                        "else token index must be non-negative");
            }
        }
    }

    /**
     * D183 preservation evidence without source offsets.
     *
     * <p>Ordering is represented by immutable list order. Raw spellings come
     * from the exact immutable snapshot, while structural relationships use
     * Surface-tree paths rather than absolute source positions.</p>
     */
    public record SourcePreservationProjection(
            List<TokenSpelling> tokens,
            List<CommentProjection> comments,
            List<StructuralFormProjection> structuralForms,
            List<SequenceSeparatorProjection> sequenceSeparators,
            List<ClosureFormProjection> closureForms,
            List<TrailingClosureProjection> trailingClosures,
            List<ContextualElseProjection> contextualElses) {
        public SourcePreservationProjection {
            tokens = List.copyOf(
                    Objects.requireNonNull(tokens, "tokens"));
            comments = List.copyOf(
                    Objects.requireNonNull(comments, "comments"));
            structuralForms = List.copyOf(
                    Objects.requireNonNull(
                            structuralForms,
                            "structuralForms"));
            sequenceSeparators = List.copyOf(
                    Objects.requireNonNull(
                            sequenceSeparators,
                            "sequenceSeparators"));
            closureForms = List.copyOf(
                    Objects.requireNonNull(
                            closureForms,
                            "closureForms"));
            trailingClosures = List.copyOf(
                    Objects.requireNonNull(
                            trailingClosures,
                            "trailingClosures"));
            contextualElses = List.copyOf(
                    Objects.requireNonNull(
                            contextualElses,
                            "contextualElses"));
        }
    }

    private final ProtosDocumentSnapshot snapshot;
    private final List<TokenOccurrence> tokenOccurrences;
    private final SurfaceSequence program;
    private final List<TriviaOccurrence> trivia;
    private final ProtosParserSourceFacts sourceFacts;
    private final List<CommentAttachment> commentAttachments;
    private final StructuralIndex structuralIndex;

    private ProtosSourceLayoutView(
            ProtosDocumentSnapshot snapshot,
            List<TokenOccurrence> tokenOccurrences,
            SurfaceSequence program,
            List<TriviaOccurrence> trivia,
            ProtosParserSourceFacts sourceFacts,
            List<CommentAttachment> commentAttachments,
            StructuralIndex structuralIndex) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.tokenOccurrences = List.copyOf(tokenOccurrences);
        this.program = Objects.requireNonNull(program, "program");
        this.trivia = List.copyOf(trivia);
        this.sourceFacts = Objects.requireNonNull(sourceFacts, "sourceFacts");
        this.commentAttachments = List.copyOf(commentAttachments);
        this.structuralIndex =
                Objects.requireNonNull(
                        structuralIndex,
                        "structuralIndex");
    }

    public static ProtosSourceLayoutView create(
            ProtosDocumentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");

        List<TriviaOccurrence> trivia = new ArrayList<>();
        List<TokenOccurrence> tokenOccurrences =
                new ProtosLexer(snapshot.characters())
                        .tokenizeOccurrencesWithTrivia(trivia::add);

        ProtosParserSourceFacts.Builder sourceFacts =
                new ProtosParserSourceFacts.Builder();

        SurfaceSequence program =
                ProtosParser.forTooling(
                                tokenOccurrences,
                                sourceFacts)
                        .parseProgram();

        ProtosParserSourceFacts builtSourceFacts =
                sourceFacts.build();

        StructuralIndex structuralIndex =
                StructuralIndex.create(program);

        List<CommentAttachment> commentAttachments =
                attachComments(
                        snapshot.characters(),
                        tokenOccurrences,
                        trivia,
                        builtSourceFacts,
                        structuralIndex);

        return new ProtosSourceLayoutView(
                snapshot,
                tokenOccurrences,
                program,
                trivia,
                builtSourceFacts,
                commentAttachments,
                structuralIndex);
    }

    public ProtosDocumentSnapshot snapshot() {
        return snapshot;
    }

    public List<TokenOccurrence> tokenOccurrences() {
        return tokenOccurrences;
    }

    public SurfaceSequence program() {
        return program;
    }

    public List<TriviaOccurrence> trivia() {
        return trivia;
    }

    public ProtosParserSourceFacts sourceFacts() {
        return sourceFacts;
    }

    public List<CommentAttachment> commentAttachments() {
        return commentAttachments;
    }

    public Optional<StructuralPath> pathOf(
            SurfaceExpression expression) {
        Objects.requireNonNull(expression, "expression");
        return structuralIndex.pathOf(expression);
    }

    /**
     * Returns the structural path of a canonical Surface/parser node retained
     * by this tooling view.
     *
     * <p>This tool-neutral access includes non-expression sequence elements
     * such as Map entries and Object items. It exposes only the path already
     * owned by the B1 structural index and introduces no formatting policy.
     */
    public Optional<StructuralPath> pathOfNode(Object node) {
        Objects.requireNonNull(node, "node");
        return structuralIndex.pathOf(node);
    }

    public SourcePreservationProjection preservationProjection() {
        List<TokenSpelling> projectedTokens =
                new ArrayList<>();

        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.token().type() == TokenType.EOF) {
                continue;
            }

            projectedTokens.add(
                    new TokenSpelling(
                            occurrence.token().type(),
                            sourceText(occurrence.span())));
        }

        List<CommentProjection> projectedComments =
                commentAttachments.stream()
                        .map(
                                attachment ->
                                        new CommentProjection(
                                                attachment.comment().kind(),
                                                sourceText(
                                                        attachment
                                                                .comment()
                                                                .span()),
                                                attachment.placement(),
                                                attachment.preceding(),
                                                attachment.following(),
                                                attachment.boundaryKind(),
                                                attachment
                                                        .sequenceSeparatorKind(),
                                                adjacentBlankLineBefore(
                                                        attachment
                                                                .comment()
                                                                .span()),
                                                adjacentBlankLineAfter(
                                                        attachment
                                                                .comment()
                                                                .span())))
                        .toList();

        List<StructuralFormProjection> projectedForms =
                new ArrayList<>();
        // A contextual match table is written without '%': it is projected
        // only through its owning CONTEXTUAL_MATCH form.
        Map<Object, Boolean> contextualMatchTables =
                new IdentityHashMap<>();
        for (StructuralNode structuralNode :
                structuralIndex.nodes) {
            if (structuralNode.node()
                    instanceof SurfaceContextualMatch match) {
                contextualMatchTables.put(match.table(), Boolean.TRUE);
            }
        }

        for (StructuralNode structuralNode :
                structuralIndex.nodes) {
            Object node = structuralNode.node();

            if (node instanceof SurfaceGroup) {
                projectedForms.add(
                        new StructuralFormProjection(
                                structuralNode.path(),
                                StructuralFormKind.GROUP));
            } else if (node
                    instanceof SurfaceArrayConstruction) {
                projectedForms.add(
                        new StructuralFormProjection(
                                structuralNode.path(),
                                StructuralFormKind
                                        .ARRAY_CONSTRUCTION));
            } else if (node
                    instanceof SurfaceContextualMatch) {
                projectedForms.add(
                        new StructuralFormProjection(
                                structuralNode.path(),
                                StructuralFormKind
                                        .CONTEXTUAL_MATCH));
            } else if (node
                    instanceof SurfaceMapConstruction map
                    && !contextualMatchTables.containsKey(map)) {
                projectedForms.add(
                        new StructuralFormProjection(
                                structuralNode.path(),
                                StructuralFormKind
                                        .MAP_CONSTRUCTION));
            } else if (node instanceof SurfaceClosure closure) {
                projectedForms.add(
                        new StructuralFormProjection(
                                structuralNode.path(),
                                closure.expressionBody()
                                        ? StructuralFormKind
                                                .CLOSURE_EXPRESSION_BODY
                                        : StructuralFormKind
                                                .CLOSURE_BLOCK_BODY));
            }
        }

        List<SequenceSeparatorProjection> projectedSeparators =
                new ArrayList<>();

        for (ProtosParserSourceFacts.SequenceSeparatorFact fact :
                sourceFacts.sequenceSeparators()) {
            Optional<StructuralPath> preceding =
                    structuralIndex.pathOf(
                            sequenceElementObject(
                                    fact.preceding()));
            Optional<StructuralPath> following =
                    structuralIndex.pathOf(
                            sequenceElementObject(
                                    fact.following()));

            if (preceding.isEmpty()
                    || following.isEmpty()) {
                throw new IllegalStateException(
                        "parser separator fact is absent "
                                + "from canonical Surface tree");
            }

            projectedSeparators.add(
                    new SequenceSeparatorProjection(
                            fact.context(),
                            preceding.orElseThrow(),
                            fact.kind(),
                            separatorHasBlankLine(
                                    fact.separatorSpan()),
                            following.orElseThrow()));
        }

        List<ClosureFormProjection> projectedClosureForms =
                new ArrayList<>();

        for (ProtosParserSourceFacts
                        .SingleParameterClosureSourceForm fact :
                sourceFacts.singleParameterClosureForms()) {
            StructuralPath path =
                    structuralIndex.pathOf(fact.closure())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "closure source fact "
                                                            + "is absent from "
                                                            + "canonical "
                                                            + "Surface tree"));

            projectedClosureForms.add(
                    new ClosureFormProjection(
                            path,
                            fact.form()));
        }

        List<TrailingClosureProjection> projectedTrailingClosures =
                new ArrayList<>();

        for (ProtosParserSourceFacts.TrailingClosureOrigin fact :
                sourceFacts.trailingClosureOrigins()) {
            StructuralPath call =
                    structuralIndex.pathOf(fact.owner())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "trailing call fact "
                                                            + "is absent from "
                                                            + "canonical "
                                                            + "Surface tree"));

            StructuralPath closure =
                    structuralIndex.pathOf(fact.closure())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "trailing closure fact "
                                                            + "is absent from "
                                                            + "canonical "
                                                            + "Surface tree"));

            projectedTrailingClosures.add(
                    new TrailingClosureProjection(
                            call,
                            closure));
        }

        List<ContextualElseProjection> projectedContextualElses =
                new ArrayList<>();

        for (ProtosParserSourceFacts.ContextualElseOrigin fact :
                sourceFacts.contextualElseOrigins()) {
            StructuralPath conditional =
                    structuralIndex.pathOf(fact.owner())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "contextual else owner "
                                                            + "is absent from "
                                                            + "canonical "
                                                            + "Surface tree"));

            StructuralPath falseBranch =
                    structuralIndex.pathOf(fact.falseBranch())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "contextual else closure "
                                                            + "is absent from "
                                                            + "canonical "
                                                            + "Surface tree"));

            projectedContextualElses.add(
                    new ContextualElseProjection(
                            conditional,
                            projectedTokenIndex(fact.elseSpan()),
                            falseBranch));
        }

        return new SourcePreservationProjection(
                projectedTokens,
                projectedComments,
                projectedForms,
                projectedSeparators,
                projectedClosureForms,
                projectedTrailingClosures,
                projectedContextualElses);
    }

    private int projectedTokenIndex(SourceSpan tokenSpan) {
        int index = 0;

        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.token().type() == TokenType.EOF) {
                continue;
            }

            if (occurrence.span().startOffset()
                    == tokenSpan.startOffset()) {
                return index;
            }

            index++;
        }

        throw new IllegalStateException(
                "source fact token is absent from the token stream");
    }

    private boolean separatorHasBlankLine(
            SourceSpan separatorSpan) {
        TokenOccurrence previousNewline = null;

        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.token().type() != TokenType.NEWLINE) {
                continue;
            }

            if (occurrence.span().startOffset()
                    < separatorSpan.startOffset()) {
                continue;
            }

            if (occurrence.span().endOffset()
                    > separatorSpan.endOffset()) {
                break;
            }

            if (previousNewline != null
                    && horizontalWhitespaceOnly(
                            snapshot.characters(),
                            previousNewline.span().endOffset(),
                            occurrence.span().startOffset())) {
                return true;
            }

            previousNewline = occurrence;
        }

        return false;
    }

    private boolean adjacentBlankLineBefore(
            SourceSpan commentSpan) {
        String source = snapshot.characters();
        int commentLineStart =
                logicalLineStart(
                        source,
                        commentSpan.startOffset());

        if (commentLineStart == 0) {
            return false;
        }

        int previousLineEnd = commentLineStart;
        char last =
                source.charAt(
                        previousLineEnd - 1);

        if (last == '\n'
                && previousLineEnd >= 2
                && source.charAt(previousLineEnd - 2) == '\r') {
            previousLineEnd -= 2;
        } else if (last == '\n'
                || last == '\r') {
            previousLineEnd -= 1;
        } else {
            return false;
        }

        int previousLineStart =
                logicalLineStart(
                        source,
                        previousLineEnd);

        return horizontalWhitespaceOnly(
                source,
                previousLineStart,
                previousLineEnd);
    }

    private boolean adjacentBlankLineAfter(
            SourceSpan commentSpan) {
        String source = snapshot.characters();
        int commentLineEnd =
                logicalLineEnd(
                        source,
                        commentSpan.endOffset());

        if (commentLineEnd >= source.length()) {
            return false;
        }

        int nextLineStart = commentLineEnd;
        char first =
                source.charAt(
                        nextLineStart);

        if (first == '\r'
                && nextLineStart + 1 < source.length()
                && source.charAt(nextLineStart + 1) == '\n') {
            nextLineStart += 2;
        } else if (first == '\n'
                || first == '\r') {
            nextLineStart += 1;
        } else {
            return false;
        }

        if (nextLineStart >= source.length()) {
            return false;
        }

        int nextLineEnd =
                logicalLineEnd(
                        source,
                        nextLineStart);

        return horizontalWhitespaceOnly(
                source,
                nextLineStart,
                nextLineEnd);
    }

    public String sourceText(SourceSpan span) {
        Objects.requireNonNull(span, "span");

        if (span.endOffset() > snapshot.characters().length()) {
            throw new IllegalArgumentException(
                    "source span exceeds immutable snapshot length");
        }

        return snapshot.characters().substring(
                span.startOffset(),
                span.endOffset());
    }

    private static List<CommentAttachment> attachComments(
            String source,
            List<TokenOccurrence> tokenOccurrences,
            List<TriviaOccurrence> trivia,
            ProtosParserSourceFacts sourceFacts,
            StructuralIndex structuralIndex) {
        List<CommentAttachment> attachments =
                new ArrayList<>();

        SourceSpan firstCodeToken = null;
        SourceSpan lastCodeToken = null;

        for (TokenOccurrence token : tokenOccurrences) {
            if (token.token().type() == TokenType.NEWLINE
                    || token.token().type() == TokenType.EOF) {
                continue;
            }

            if (firstCodeToken == null) {
                firstCodeToken = token.span();
            }
            lastCodeToken = token.span();
        }

        for (TriviaOccurrence occurrence : trivia) {
            if (occurrence.kind() != TriviaKind.LINE_COMMENT
                    && occurrence.kind() != TriviaKind.BLOCK_COMMENT) {
                continue;
            }

            CommentPlacement placement =
                    classifyComment(
                            source,
                            occurrence.span());

            if (firstCodeToken == null
                    || occurrence.span().endOffset()
                            <= firstCodeToken.startOffset()) {
                attachments.add(
                        new CommentAttachment(
                                occurrence,
                                placement,
                                Optional.empty(),
                                structuralIndex.nearestFollowing(
                                        occurrence.span()),
                                CommentBoundaryKind.DOCUMENT_PREFIX,
                                Optional.empty()));
                continue;
            }

            if (occurrence.span().startOffset()
                    >= lastCodeToken.endOffset()) {
                attachments.add(
                        new CommentAttachment(
                                occurrence,
                                placement,
                                structuralIndex.nearestPreceding(
                                        occurrence.span()),
                                Optional.empty(),
                                CommentBoundaryKind.DOCUMENT_SUFFIX,
                                Optional.empty()));
                continue;
            }

            Optional<ResolvedBoundary> boundary =
                    trailingClosureBoundary(
                            occurrence.span(),
                            tokenOccurrences,
                            sourceFacts,
                            structuralIndex);

            if (boundary.isEmpty()) {
                boundary =
                        sequenceBoundary(
                                occurrence.span(),
                                sourceFacts,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        contextualHeaderBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        contextualForHeaderBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        contextualMatchHeaderBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        nonLocalReturnOperandBoundary(
                                occurrence.span(),
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        namedArgumentBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        contextualElseBoundary(
                                occurrence.span(),
                                sourceFacts,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        contextualUntilBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                sourceFacts,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        mapTableCommentBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isEmpty()) {
                boundary =
                        bracedBodyCommentBoundary(
                                occurrence.span(),
                                tokenOccurrences,
                                structuralIndex);
            }

            if (boundary.isPresent()) {
                ResolvedBoundary resolved =
                        boundary.orElseThrow();

                attachments.add(
                        new CommentAttachment(
                                occurrence,
                                placement,
                                Optional.of(resolved.preceding()),
                                Optional.of(resolved.following()),
                                resolved.kind(),
                                resolved.sequenceSeparatorKind()));
                continue;
            }

            attachments.add(
                    new CommentAttachment(
                            occurrence,
                            placement,
                            structuralIndex.nearestPreceding(
                                    occurrence.span()),
                            structuralIndex.nearestFollowing(
                                    occurrence.span()),
                            CommentBoundaryKind.NONE,
                            Optional.empty()));
        }

        return List.copyOf(attachments);
    }

    private static Optional<ResolvedBoundary>
            trailingClosureBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    ProtosParserSourceFacts sourceFacts,
                    StructuralIndex structuralIndex) {
        for (ProtosParserSourceFacts.TrailingClosureOrigin origin
                : sourceFacts.trailingClosureOrigins()) {
            int closureStart =
                    origin.closure().span().startOffset();

            TokenOccurrence close =
                    lastRightParenthesisBefore(
                            tokenOccurrences,
                            origin.owner()
                                    .span()
                                    .startOffset(),
                            closureStart);

            if (close == null
                    || comment.startOffset()
                            < close.span().endOffset()
                    || comment.endOffset() > closureStart) {
                continue;
            }

            Optional<StructuralPath> callPath =
                    structuralIndex.pathOf(origin.owner());
            Optional<StructuralPath> closurePath =
                    structuralIndex.pathOf(origin.closure());

            if (callPath.isPresent()
                    && closurePath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                callPath.orElseThrow(),
                                closurePath.orElseThrow(),
                                CommentBoundaryKind.TRAILING_CLOSURE,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * D210-Q2 and D211 header comments: between the contextual {@code while}
     * or {@code if} and its opening {@code (}, or between that {@code (} and
     * the first condition token. Both attach from the real contextual node to
     * its real condition, with a boundary kind distinct per construct.
     */
    private static Optional<ResolvedBoundary>
            contextualHeaderBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            SurfaceExpression owner;
            SurfaceExpression condition;
            CommentBoundaryKind beforeParenthesis;
            CommentBoundaryKind afterParenthesis;
            if (structuralNode.node()
                    instanceof SurfaceContextualWhile contextualWhile) {
                owner = contextualWhile;
                condition = contextualWhile.condition();
                beforeParenthesis =
                        CommentBoundaryKind.CONTEXTUAL_WHILE_BEFORE_LPAREN;
                afterParenthesis =
                        CommentBoundaryKind.CONTEXTUAL_WHILE_AFTER_LPAREN;
            } else if (structuralNode.node()
                    instanceof SurfaceContextualIf contextualIf) {
                owner = contextualIf;
                condition = contextualIf.condition();
                beforeParenthesis =
                        CommentBoundaryKind.CONTEXTUAL_IF_BEFORE_LPAREN;
                afterParenthesis =
                        CommentBoundaryKind.CONTEXTUAL_IF_AFTER_LPAREN;
            } else {
                continue;
            }

            int ownerStart = owner.span().startOffset();
            int conditionStart =
                    condition.span().startOffset();
            if (comment.startOffset() < ownerStart
                    || comment.endOffset() > conditionStart) {
                continue;
            }

            TokenOccurrence keyword = null;
            TokenOccurrence open = null;
            for (TokenOccurrence occurrence : tokenOccurrences) {
                if (occurrence.span().startOffset() < ownerStart) {
                    continue;
                }
                if (keyword == null) {
                    keyword = occurrence;
                    continue;
                }
                open = occurrence;
                break;
            }

            if (keyword == null
                    || open == null
                    || keyword.token().type() != TokenType.IDENTIFIER
                    || open.token().type() != TokenType.LPAREN) {
                continue;
            }

            CommentBoundaryKind kind;
            if (comment.startOffset() >= keyword.span().endOffset()
                    && comment.endOffset() <= open.span().startOffset()) {
                kind = beforeParenthesis;
            } else if (comment.startOffset() >= open.span().endOffset()) {
                kind = afterParenthesis;
            } else {
                continue;
            }

            Optional<StructuralPath> ownerPath =
                    structuralIndex.pathOf(owner);
            Optional<StructuralPath> conditionPath =
                    structuralIndex.pathOf(condition);
            if (ownerPath.isPresent() && conditionPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                ownerPath.orElseThrow(),
                                conditionPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * Contextual match header comments, between header tokens but outside
     * the subject and the table: between {@code match} and {@code (}, or
     * between that {@code (} and the subject (both attach from the
     * contextual node to its subject); between the subject and {@code )}, or
     * between {@code )} and the table's opening brace (both attach from the
     * subject to the actual table). No trailing Closure is involved.
     */
    private static Optional<ResolvedBoundary>
            contextualMatchHeaderBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            if (!(structuralNode.node()
                    instanceof SurfaceContextualMatch match)) {
                continue;
            }

            int ownerStart = match.span().startOffset();
            int subjectStart = match.subject().span().startOffset();
            int subjectEnd = match.subject().span().endOffset();
            int tableStart = match.table().span().startOffset();
            if (comment.startOffset() < ownerStart
                    || comment.endOffset() > tableStart
                    || (comment.startOffset() < subjectEnd
                            && comment.endOffset() > subjectStart)) {
                continue;
            }

            TokenOccurrence keyword = null;
            TokenOccurrence open = null;
            for (TokenOccurrence occurrence : tokenOccurrences) {
                if (occurrence.span().startOffset() < ownerStart) {
                    continue;
                }
                if (keyword == null) {
                    keyword = occurrence;
                    continue;
                }
                open = occurrence;
                break;
            }
            TokenOccurrence close =
                    lastRightParenthesisBefore(
                            tokenOccurrences,
                            subjectEnd,
                            tableStart);

            if (keyword == null
                    || open == null
                    || close == null
                    || keyword.token().type() != TokenType.IDENTIFIER
                    || open.token().type() != TokenType.LPAREN) {
                continue;
            }

            CommentBoundaryKind kind;
            Object preceding;
            Object following;
            if (comment.startOffset() >= keyword.span().endOffset()
                    && comment.endOffset() <= open.span().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_LPAREN;
                preceding = match;
                following = match.subject();
            } else if (comment.startOffset() >= open.span().endOffset()
                    && comment.endOffset() <= subjectStart) {
                kind = CommentBoundaryKind.CONTEXTUAL_MATCH_AFTER_LPAREN;
                preceding = match;
                following = match.subject();
            } else if (comment.startOffset() >= subjectEnd
                    && comment.endOffset() <= close.span().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_RPAREN;
                preceding = match.subject();
                following = match.table();
            } else if (comment.startOffset() >= close.span().endOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_TABLE;
                preceding = match.subject();
                following = match.table();
            } else {
                continue;
            }

            Optional<StructuralPath> precedingPath =
                    structuralIndex.pathOf(preceding);
            Optional<StructuralPath> followingPath =
                    structuralIndex.pathOf(following);
            if (precedingPath.isPresent() && followingPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                precedingPath.orElseThrow(),
                                followingPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * D231-F2-PURE header comments of a contextual for, between header
     * tokens but outside every header expression: between {@code for} and
     * {@code (}, between {@code (} and the binder, between the binder and
     * {@code in}, between {@code in} and the iterable, or (numeric form)
     * before or after the exact {@code ,} token separating two consecutive
     * header elements, with a distinct kind for each side. Each attaches
     * from the contextual node to the header element that follows it; the
     * binder is addressed by its single registration as the body Closure's
     * parameter. Comments between {@code )} and {@code '{'} are
     * {@link CommentBoundaryKind#TRAILING_CLOSURE} comments.
     */
    private static Optional<ResolvedBoundary>
            contextualForHeaderBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            if (!(structuralNode.node()
                    instanceof SurfaceContextualFor loop)) {
                continue;
            }

            int ownerStart = loop.span().startOffset();
            SurfaceParameter binder = loop.binder();
            if (comment.startOffset() < ownerStart
                    || comment.endOffset()
                            > loop.body().span().startOffset()) {
                continue;
            }

            TokenOccurrence open = null;
            for (TokenOccurrence occurrence : tokenOccurrences) {
                if (occurrence.span().startOffset() > ownerStart) {
                    open = occurrence;
                    break;
                }
            }
            if (open == null
                    || open.token().type() != TokenType.LPAREN) {
                continue;
            }

            CommentBoundaryKind kind = null;
            Object following = null;
            if (comment.endOffset() <= open.span().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_FOR_BEFORE_LPAREN;
                following = binder;
            } else if (comment.startOffset() >= open.span().endOffset()
                    && comment.endOffset() <= binder.span().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_FOR_AFTER_LPAREN;
                following = binder;
            } else if (loop.kind() == SurfaceContextualFor.Kind.GENERIC) {
                TokenOccurrence separator = null;
                for (TokenOccurrence occurrence : tokenOccurrences) {
                    if (occurrence.span().startOffset()
                            >= binder.span().endOffset()) {
                        separator = occurrence;
                        break;
                    }
                }
                int iterableStart = loop.iterable().span().startOffset();
                if (separator == null) {
                    continue;
                }
                if (comment.startOffset() >= binder.span().endOffset()
                        && comment.endOffset()
                                <= separator.span().startOffset()) {
                    kind = CommentBoundaryKind.CONTEXTUAL_FOR_BEFORE_IN;
                    following = binder;
                } else if (comment.startOffset()
                                >= separator.span().endOffset()
                        && comment.endOffset() <= iterableStart) {
                    kind = CommentBoundaryKind.CONTEXTUAL_FOR_AFTER_IN;
                    following = loop.iterable();
                }
            } else {
                List<SurfaceExpression> elements = new ArrayList<>();
                elements.add(loop.start());
                elements.add(loop.stop());
                if (loop.step() != null) {
                    elements.add(loop.step());
                }
                List<CommentBoundaryKind> beforeComma = List.of(
                        CommentBoundaryKind.CONTEXTUAL_FOR_AFTER_BINDER,
                        CommentBoundaryKind.CONTEXTUAL_FOR_AFTER_START,
                        CommentBoundaryKind.CONTEXTUAL_FOR_AFTER_STOP);
                List<CommentBoundaryKind> afterComma = List.of(
                        CommentBoundaryKind.CONTEXTUAL_FOR_BEFORE_START,
                        CommentBoundaryKind.CONTEXTUAL_FOR_BEFORE_STOP,
                        CommentBoundaryKind.CONTEXTUAL_FOR_BEFORE_STEP);
                int previousEnd = binder.span().endOffset();
                for (int index = 0; index < elements.size(); index++) {
                    SurfaceExpression element = elements.get(index);
                    int elementStart = element.span().startOffset();
                    if (comment.startOffset() >= previousEnd
                            && comment.endOffset() <= elementStart) {
                        TokenOccurrence comma = firstTokenOfTypeBetween(
                                tokenOccurrences,
                                TokenType.COMMA,
                                previousEnd,
                                elementStart);
                        if (comma == null) {
                            break;
                        }
                        if (comment.endOffset() <= comma.span().startOffset()) {
                            kind = beforeComma.get(index);
                        } else if (comment.startOffset()
                                >= comma.span().endOffset()) {
                            kind = afterComma.get(index);
                        }
                        following = element;
                        break;
                    }
                    previousEnd = element.span().endOffset();
                }
            }

            if (kind == null) {
                continue;
            }

            Optional<StructuralPath> ownerPath =
                    structuralIndex.pathOf(loop);
            Optional<StructuralPath> followingPath =
                    structuralIndex.pathOf(following);
            if (ownerPath.isPresent() && followingPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                ownerPath.orElseThrow(),
                                followingPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * I138: comments between a non-local return's {@code ^} or contextual
     * {@code return} and its operand attach from the return node to its
     * operand, so the formatter keeps them inside the return instead of
     * moving them across it.
     */
    private static Optional<ResolvedBoundary>
            nonLocalReturnOperandBoundary(
                    SourceSpan comment,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            if (!(structuralNode.node()
                    instanceof SurfaceNonLocalReturn nonLocalReturn)) {
                continue;
            }

            SurfaceExpression operand = nonLocalReturn.expression();
            if (comment.startOffset() < nonLocalReturn.span().startOffset()
                    || comment.endOffset() > operand.span().startOffset()) {
                continue;
            }

            Optional<StructuralPath> ownerPath =
                    structuralIndex.pathOf(nonLocalReturn);
            Optional<StructuralPath> operandPath =
                    structuralIndex.pathOf(operand);
            if (ownerPath.isPresent() && operandPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                ownerPath.orElseThrow(),
                                operandPath.orElseThrow(),
                                CommentBoundaryKind.NON_LOCAL_RETURN_OPERAND,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * D237: comments within a named argument's literal label/colon/value
     * header attach to that argument and its value expression. The canonical
     * SurfaceArgument owns the name; no label text is reconstructed here.
     */
    private static Optional<ResolvedBoundary>
            namedArgumentBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            if (!(structuralNode.node() instanceof SurfaceArgument argument)
                    || argument.name().isEmpty()) {
                continue;
            }

            SourceSpan value = argument.expression().span();
            if (comment.startOffset() < argument.span().startOffset()
                    || comment.endOffset() > value.startOffset()) {
                continue;
            }

            TokenOccurrence colon =
                    firstTokenOfTypeBetween(
                            tokenOccurrences,
                            TokenType.COLON,
                            argument.span().startOffset(),
                            value.startOffset());

            if (colon == null) {
                continue;
            }

            CommentBoundaryKind kind;
            if (comment.endOffset() <= colon.span().startOffset()) {
                kind = CommentBoundaryKind.NAMED_ARGUMENT_BEFORE_COLON;
            } else if (comment.startOffset()
                    >= colon.span().endOffset()) {
                kind = CommentBoundaryKind.NAMED_ARGUMENT_AFTER_COLON;
            } else {
                continue;
            }

            Optional<StructuralPath> argumentPath =
                    structuralIndex.pathOf(argument);
            Optional<StructuralPath> valuePath =
                    structuralIndex.pathOf(argument.expression());

            if (argumentPath.isPresent() && valuePath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                argumentPath.orElseThrow(),
                                valuePath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * D211 paired-else comments: between the true branch's closing brace and
     * {@code else}, or between {@code else} and the false branch's opening
     * brace. Such comments cannot contain a logical newline (that would
     * have prevented pairing). Both attach from the contextual if node to
     * its false-branch Closure.
     */
    private static Optional<ResolvedBoundary>
            contextualElseBoundary(
                    SourceSpan comment,
                    ProtosParserSourceFacts sourceFacts,
                    StructuralIndex structuralIndex) {
        for (ProtosParserSourceFacts.ContextualElseOrigin origin
                : sourceFacts.contextualElseOrigins()) {
            int trueBranchEnd =
                    origin.owner().trueBranch().span().endOffset();
            int falseBranchStart =
                    origin.falseBranch().span().startOffset();
            if (comment.startOffset() < trueBranchEnd
                    || comment.endOffset() > falseBranchStart) {
                continue;
            }

            CommentBoundaryKind kind;
            if (comment.endOffset()
                    <= origin.elseSpan().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_IF_BEFORE_ELSE;
            } else if (comment.startOffset()
                    >= origin.elseSpan().endOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_IF_AFTER_ELSE;
            } else {
                continue;
            }

            Optional<StructuralPath> ownerPath =
                    structuralIndex.pathOf(origin.owner());
            Optional<StructuralPath> falseBranchPath =
                    structuralIndex.pathOf(origin.falseBranch());
            if (ownerPath.isPresent() && falseBranchPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                ownerPath.orElseThrow(),
                                falseBranchPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * D212 suffix comments: between the body's closing brace and
     * {@code until}, between {@code until} and its {@code (}, or between that
     * {@code (} and the first condition token. Comments inside the body stay
     * Closure-body comments and comments inside the condition stay ordinary
     * condition comments. All three attach from the contextual until node to
     * its real condition.
     */
    private static Optional<ResolvedBoundary>
            contextualUntilBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    ProtosParserSourceFacts sourceFacts,
                    StructuralIndex structuralIndex) {
        for (ProtosParserSourceFacts.ContextualUntilOrigin origin
                : sourceFacts.contextualUntilOrigins()) {
            int bodyEnd = origin.body().span().endOffset();
            int conditionStart =
                    origin.owner().condition().span().startOffset();
            if (comment.startOffset() < bodyEnd
                    || comment.endOffset() > conditionStart) {
                continue;
            }

            TokenOccurrence open = null;
            for (TokenOccurrence occurrence : tokenOccurrences) {
                if (occurrence.span().startOffset()
                        >= origin.untilSpan().endOffset()) {
                    open = occurrence;
                    break;
                }
            }
            if (open == null
                    || open.token().type() != TokenType.LPAREN) {
                continue;
            }

            CommentBoundaryKind kind;
            if (comment.endOffset()
                    <= origin.untilSpan().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_UNTIL_BEFORE_KEYWORD;
            } else if (comment.startOffset()
                            >= origin.untilSpan().endOffset()
                    && comment.endOffset() <= open.span().startOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_UNTIL_BEFORE_LPAREN;
            } else if (comment.startOffset() >= open.span().endOffset()) {
                kind = CommentBoundaryKind.CONTEXTUAL_UNTIL_AFTER_LPAREN;
            } else {
                continue;
            }

            Optional<StructuralPath> ownerPath =
                    structuralIndex.pathOf(origin.owner());
            Optional<StructuralPath> conditionPath =
                    structuralIndex.pathOf(origin.owner().condition());
            if (ownerPath.isPresent() && conditionPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                ownerPath.orElseThrow(),
                                conditionPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    private static TokenOccurrence firstTokenOfTypeBetween(
            List<TokenOccurrence> tokenOccurrences,
            TokenType type,
            int lowerBound,
            int upperBound) {
        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.span().startOffset() >= upperBound) {
                break;
            }
            if (occurrence.token().type() == type
                    && occurrence.span().startOffset() >= lowerBound) {
                return occurrence;
            }
        }
        return null;
    }

    private static TokenOccurrence lastRightParenthesisBefore(
            List<TokenOccurrence> tokenOccurrences,
            int lowerBound,
            int upperBound) {
        TokenOccurrence result = null;

        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.span().startOffset() >= upperBound) {
                break;
            }

            if (occurrence.token().type() == TokenType.RPAREN
                    && occurrence.span().startOffset() >= lowerBound
                    && occurrence.span().endOffset() <= upperBound) {
                result = occurrence;
            }
        }

        return result;
    }

    /**
     * Comments at the edges of a braced Map entry table or around an entry's
     * own {@code :}. A table is any Map construction entry table, written with
     * {@code %} or as the table of a contextual match. Ownership is decided
     * only from the actual opening and closing brace tokens and the actual
     * entry colon token, so these comments never migrate outside the braces
     * or across the colon. Intervals of distinct tables are disjoint, because
     * a nested table lies inside an entry's key or value.
     */
    private static Optional<ResolvedBoundary>
            mapTableCommentBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        for (StructuralNode structuralNode : structuralIndex.nodes) {
            if (!(structuralNode.node()
                    instanceof SurfaceMapConstruction table)) {
                continue;
            }

            SourceSpan tableSpan = table.span();
            if (comment.startOffset() < tableSpan.startOffset()
                    || comment.endOffset() > tableSpan.endOffset()) {
                continue;
            }

            TokenOccurrence open =
                    firstTokenOfTypeBetween(
                            tokenOccurrences,
                            TokenType.LBRACE,
                            tableSpan.startOffset(),
                            tableSpan.endOffset());
            TokenOccurrence close = null;
            for (TokenOccurrence occurrence : tokenOccurrences) {
                if (occurrence.token().type() == TokenType.RBRACE
                        && occurrence.span().endOffset()
                                == tableSpan.endOffset()) {
                    close = occurrence;
                    break;
                }
            }
            if (open == null || close == null) {
                continue;
            }

            List<SurfaceMapConstruction.Entry> entries = table.entries();
            Object preceding = null;
            Object following = null;
            CommentBoundaryKind kind = null;

            if (entries.isEmpty()) {
                if (comment.startOffset() >= open.span().endOffset()
                        && comment.endOffset() <= close.span().startOffset()) {
                    kind = CommentBoundaryKind.MAP_TABLE_EMPTY;
                    preceding = table;
                    following = table;
                }
            } else {
                SurfaceMapConstruction.Entry first = entries.get(0);
                SurfaceMapConstruction.Entry last =
                        entries.get(entries.size() - 1);
                if (comment.startOffset() >= open.span().endOffset()
                        && comment.endOffset()
                                <= first.span().startOffset()) {
                    kind = CommentBoundaryKind.MAP_TABLE_BEFORE_FIRST_ENTRY;
                    preceding = table;
                    following = first;
                } else if (comment.startOffset() >= last.span().endOffset()
                        && comment.endOffset() <= close.span().startOffset()) {
                    kind = CommentBoundaryKind.MAP_TABLE_AFTER_LAST_ENTRY;
                    preceding = last;
                    following = table;
                } else {
                    for (SurfaceMapConstruction.Entry entry : entries) {
                        int keyEnd = entry.key().span().endOffset();
                        int valueStart = entry.value().span().startOffset();
                        if (comment.startOffset() < keyEnd
                                || comment.endOffset() > valueStart) {
                            continue;
                        }
                        TokenOccurrence colon =
                                firstTokenOfTypeBetween(
                                        tokenOccurrences,
                                        TokenType.COLON,
                                        keyEnd,
                                        valueStart);
                        if (colon == null) {
                            break;
                        }
                        if (comment.endOffset() <= colon.span().startOffset()) {
                            kind = CommentBoundaryKind.MAP_ENTRY_BEFORE_COLON;
                        } else if (comment.startOffset()
                                >= colon.span().endOffset()) {
                            kind = CommentBoundaryKind.MAP_ENTRY_AFTER_COLON;
                        }
                        preceding = entry.key();
                        following = entry.value();
                        break;
                    }
                }
            }

            if (kind == null) {
                continue;
            }

            Optional<StructuralPath> precedingPath =
                    structuralIndex.pathOf(preceding);
            Optional<StructuralPath> followingPath =
                    structuralIndex.pathOf(following);
            if (precedingPath.isPresent() && followingPath.isPresent()) {
                return Optional.of(
                        new ResolvedBoundary(
                                precedingPath.orElseThrow(),
                                followingPath.orElseThrow(),
                                kind,
                                Optional.empty()));
            }
        }

        return Optional.empty();
    }

    /**
     * Comments at the edges of a braced Closure or Object body. Ownership is
     * decided from the code tokens on both sides of the comment, so a comment
     * outside the body's own braces never matches. The body's Sequence, or
     * the Object itself, is the owner on the side of the brace.
     */
    private static Optional<ResolvedBoundary>
            bracedBodyCommentBoundary(
                    SourceSpan comment,
                    List<TokenOccurrence> tokenOccurrences,
                    StructuralIndex structuralIndex) {
        TokenOccurrence before = null;
        TokenOccurrence after = null;
        for (TokenOccurrence occurrence : tokenOccurrences) {
            if (occurrence.token().type() == TokenType.NEWLINE) {
                continue;
            }
            if (occurrence.span().endOffset() <= comment.startOffset()) {
                before = occurrence;
            } else if (occurrence.span().startOffset()
                    >= comment.endOffset()) {
                after = occurrence;
                break;
            }
        }
        if (before == null || after == null) {
            return Optional.empty();
        }

        boolean afterOpen = before.token().type() == TokenType.LBRACE;
        boolean beforeClose = after.token().type() == TokenType.RBRACE;
        if (!afterOpen && !beforeClose) {
            return Optional.empty();
        }

        for (StructuralNode structuralNode : structuralIndex.nodes) {
            Object owner;
            List<?> elements;
            if (structuralNode.node() instanceof SurfaceClosure closure
                    && !closure.expressionBody()) {
                owner = closure.body();
                elements = closure.body().expressions();
            } else if (structuralNode.node()
                    instanceof SurfaceObject object) {
                owner = object;
                elements = object.items();
            } else {
                continue;
            }

            boolean closesOwner =
                    beforeClose
                            && after.span().endOffset()
                                    == structuralNode.span().endOffset();
            Object preceding = owner;
            Object following = owner;
            CommentBoundaryKind kind;

            if (elements.isEmpty()) {
                if (!afterOpen || !closesOwner) {
                    continue;
                }
                kind = CommentBoundaryKind.BRACED_BODY_EMPTY;
            } else if (afterOpen
                    && after.span().startOffset()
                            == bodyElementSpan(elements.getFirst())
                                    .startOffset()) {
                kind = CommentBoundaryKind.BRACED_BODY_BEFORE_FIRST;
                following = elements.getFirst();
            } else if (closesOwner
                    && before.span().endOffset()
                            == bodyElementSpan(elements.getLast())
                                    .endOffset()) {
                kind = CommentBoundaryKind.BRACED_BODY_AFTER_LAST;
                preceding = elements.getLast();
            } else {
                continue;
            }

            return Optional.of(
                    new ResolvedBoundary(
                            structuralIndex.pathOf(preceding).orElseThrow(),
                            structuralIndex.pathOf(following).orElseThrow(),
                            kind,
                            Optional.empty()));
        }

        return Optional.empty();
    }

    private static SourceSpan bodyElementSpan(Object element) {
        return element instanceof SurfaceObjectItem item
                ? item.span()
                : ((SurfaceExpression) element).span();
    }

    private static Optional<ResolvedBoundary> sequenceBoundary(
            SourceSpan comment,
            ProtosParserSourceFacts sourceFacts,
            StructuralIndex structuralIndex) {
        ResolvedBoundary best = null;
        int bestWidth = Integer.MAX_VALUE;

        for (ProtosParserSourceFacts.SequenceSeparatorFact fact
                : sourceFacts.sequenceSeparators()) {
            SourceSpan precedingSpan =
                    fact.preceding().span();
            SourceSpan followingSpan =
                    fact.following().span();

            if (comment.startOffset()
                            < precedingSpan.endOffset()
                    || comment.endOffset()
                            > followingSpan.startOffset()) {
                continue;
            }

            Optional<StructuralPath> preceding =
                    structuralIndex.pathOf(
                            sequenceElementObject(
                                    fact.preceding()));
            Optional<StructuralPath> following =
                    structuralIndex.pathOf(
                            sequenceElementObject(
                                    fact.following()));

            if (preceding.isEmpty()
                    || following.isEmpty()) {
                continue;
            }

            int width =
                    followingSpan.startOffset()
                            - precedingSpan.endOffset();

            if (width < bestWidth) {
                bestWidth = width;
                best =
                        new ResolvedBoundary(
                                preceding.orElseThrow(),
                                following.orElseThrow(),
                                CommentBoundaryKind.SEQUENCE_SEPARATOR,
                                Optional.of(fact.kind()));
            }
        }

        return Optional.ofNullable(best);
    }

    private static Object sequenceElementObject(
            SequenceElement element) {
        return switch (element) {
            case ExpressionElement expression ->
                    expression.expression();
            case ObjectItemElement item ->
                    item.item();
            case MapEntryElement entry ->
                    entry.entry();
        };
    }

    private static CommentPlacement classifyComment(
            String source,
            SourceSpan span) {
        int lineStart =
                logicalLineStart(
                        source,
                        span.startOffset());
        int lineEnd =
                logicalLineEnd(
                        source,
                        span.endOffset());

        boolean beforeWhitespace =
                horizontalWhitespaceOnly(
                        source,
                        lineStart,
                        span.startOffset());

        boolean afterWhitespace =
                horizontalWhitespaceOnly(
                        source,
                        span.endOffset(),
                        lineEnd);

        boolean spansLogicalNewline =
                containsLogicalNewline(
                        source,
                        span.startOffset(),
                        span.endOffset());

        if (beforeWhitespace && afterWhitespace) {
            return CommentPlacement.OWN_LINE;
        }

        if (!spansLogicalNewline
                && !beforeWhitespace
                && afterWhitespace) {
            return CommentPlacement.END_OF_LINE;
        }

        return CommentPlacement.EMBEDDED_BETWEEN_TOKENS;
    }

    private static int logicalLineStart(
            String source,
            int offset) {
        for (int index = offset - 1;
                index >= 0;
                index--) {
            char character = source.charAt(index);

            if (character == '\n'
                    || character == '\r') {
                return index + 1;
            }
        }

        return 0;
    }

    private static int logicalLineEnd(
            String source,
            int offset) {
        for (int index = offset;
                index < source.length();
                index++) {
            char character = source.charAt(index);

            if (character == '\n'
                    || character == '\r') {
                return index;
            }
        }

        return source.length();
    }

    private static boolean horizontalWhitespaceOnly(
            String source,
            int start,
            int end) {
        for (int index = start;
                index < end;
                index++) {
            char character = source.charAt(index);

            if (character != ' '
                    && character != '\t') {
                return false;
            }
        }

        return true;
    }

    private static boolean containsLogicalNewline(
            String source,
            int start,
            int end) {
        for (int index = start;
                index < end;
                index++) {
            char character = source.charAt(index);

            if (character == '\n'
                    || character == '\r') {
                return true;
            }
        }

        return false;
    }

    private record ResolvedBoundary(
            StructuralPath preceding,
            StructuralPath following,
            CommentBoundaryKind kind,
            Optional<SequenceSeparatorKind>
                    sequenceSeparatorKind) {
    }

    private record StructuralNode(
            Object node,
            SourceSpan span,
            StructuralPath path) {
    }

    private static final class StructuralIndex {
        private final Map<Object, StructuralPath> paths =
                new IdentityHashMap<>();

        private final List<StructuralNode> nodes =
                new ArrayList<>();

        static StructuralIndex create(
                SurfaceSequence program) {
            StructuralIndex index = new StructuralIndex();
            index.registerExpression(
                    program,
                    StructuralPath.programRoot());
            return index;
        }

        Optional<StructuralPath> pathOf(Object node) {
            return Optional.ofNullable(paths.get(node));
        }

        Optional<StructuralPath> nearestPreceding(
                SourceSpan comment) {
            StructuralNode best = null;

            for (StructuralNode candidate : nodes) {
                if (candidate.span().endOffset()
                        > comment.startOffset()) {
                    continue;
                }

                if (best == null
                        || candidate.span().endOffset()
                                > best.span().endOffset()
                        || candidate.span().endOffset()
                                        == best.span().endOffset()
                                && deeper(
                                        candidate.path(),
                                        best.path())) {
                    best = candidate;
                }
            }

            return best == null
                    ? Optional.empty()
                    : Optional.of(best.path());
        }

        Optional<StructuralPath> nearestFollowing(
                SourceSpan comment) {
            StructuralNode best = null;

            for (StructuralNode candidate : nodes) {
                if (candidate.span().startOffset()
                        < comment.endOffset()) {
                    continue;
                }

                if (best == null
                        || candidate.span().startOffset()
                                < best.span().startOffset()
                        || candidate.span().startOffset()
                                        == best.span().startOffset()
                                && deeper(
                                        candidate.path(),
                                        best.path())) {
                    best = candidate;
                }
            }

            return best == null
                    ? Optional.empty()
                    : Optional.of(best.path());
        }

        private static boolean deeper(
                StructuralPath left,
                StructuralPath right) {
            return left.steps().size()
                    > right.steps().size();
        }

        private void register(
                Object node,
                SourceSpan span,
                StructuralPath path) {
            Objects.requireNonNull(node, "node");
            Objects.requireNonNull(span, "span");
            Objects.requireNonNull(path, "path");

            paths.put(node, path);
            nodes.add(
                    new StructuralNode(
                            node,
                            span,
                            path));
        }

        private void registerArgument(
                SurfaceArgument argument,
                StructuralPath path) {
            register(argument, argument.span(), path);
            registerExpression(
                    argument.expression(),
                    path.child("expression"));
        }

        private void registerParameter(
                SurfaceParameter parameter,
                StructuralPath path) {
            register(parameter, parameter.span(), path);
            parameter.defaultValue()
                    .ifPresent(
                            value ->
                                    registerExpression(
                                            value,
                                            path.child("defaultValue")));
        }

        private void registerObjectItem(
                SurfaceObjectItem item,
                StructuralPath path) {
            register(item, item.span(), path);
            registerExpression(
                    item.expression(),
                    path.child("expression"));
        }

        private void registerMapEntry(
                SurfaceMapConstruction.Entry entry,
                StructuralPath path) {
            register(entry, entry.span(), path);
            registerExpression(
                    entry.key(),
                    path.child("key"));
            registerExpression(
                    entry.value(),
                    path.child("value"));
        }

        private void registerExpression(
                SurfaceExpression expression,
                StructuralPath path) {
            register(expression, expression.span(), path);

            switch (expression) {
                case SurfaceLiteral ignored -> {
                }
                case SurfaceName ignored -> {
                }
                case SurfaceIntrinsic ignored -> {
                }
                case SurfaceSequence sequence -> {
                    for (int index = 0;
                            index < sequence.expressions().size();
                            index++) {
                        registerExpression(
                                sequence.expressions().get(index),
                                path.child("expression", index));
                    }
                }
                case SurfaceGroup group ->
                        registerExpression(
                                group.expression(),
                                path.child("expression"));
                case SurfaceMember member ->
                        registerExpression(
                                member.receiver(),
                                path.child("receiver"));
                case SurfaceCall call -> {
                    registerExpression(
                            call.receiver(),
                            path.child("receiver"));
                    for (int index = 0;
                            index < call.arguments().size();
                            index++) {
                        registerArgument(
                                call.arguments().get(index),
                                path.child("argument", index));
                    }
                }
                case SurfaceContextualWhile loop -> {
                    registerExpression(
                            loop.condition(),
                            path.child("condition"));
                    registerExpression(
                            loop.body(),
                            path.child("body"));
                }
                case SurfaceContextualIf conditional -> {
                    registerExpression(
                            conditional.condition(),
                            path.child("condition"));
                    registerExpression(
                            conditional.trueBranch(),
                            path.child("trueBranch"));
                    if (conditional.falseBranch() != null) {
                        registerExpression(
                                conditional.falseBranch(),
                                path.child("falseBranch"));
                    }
                }
                case SurfaceContextualUntil loop -> {
                    registerExpression(
                            loop.body(),
                            path.child("body"));
                    registerExpression(
                            loop.condition(),
                            path.child("condition"));
                }
                case SurfaceContextualFor loop -> {
                    // The binder is registered once, as the body Closure's
                    // parameter, under body/parameter[0].
                    if (loop.kind() == SurfaceContextualFor.Kind.GENERIC) {
                        registerExpression(
                                loop.iterable(),
                                path.child("iterable"));
                    } else {
                        registerExpression(
                                loop.start(),
                                path.child("start"));
                        registerExpression(
                                loop.stop(),
                                path.child("stop"));
                        if (loop.step() != null) {
                            registerExpression(
                                    loop.step(),
                                    path.child("step"));
                        }
                    }
                    registerExpression(
                            loop.body(),
                            path.child("body"));
                }
                case SurfaceArrayConstruction array -> {
                    for (int index = 0;
                            index < array.arguments().size();
                            index++) {
                        registerArgument(
                                array.arguments().get(index),
                                path.child("argument", index));
                    }
                }
                case SurfaceContextualMatch match -> {
                    registerExpression(
                            match.subject(),
                            path.child("subject"));
                    registerExpression(
                            match.table(),
                            path.child("table"));
                }
                case SurfaceMapConstruction map -> {
                    for (int index = 0;
                            index < map.entries().size();
                            index++) {
                        registerMapEntry(
                                map.entries().get(index),
                                path.child("entry", index));
                    }
                }
                case SurfaceIndex index -> {
                    registerExpression(
                            index.receiver(),
                            path.child("receiver"));
                    registerExpression(
                            index.index(),
                            path.child("index"));
                }
                case SurfaceUnary unary ->
                        registerExpression(
                                unary.operand(),
                                path.child("operand"));
                case SurfaceBinary binary -> {
                    registerExpression(
                            binary.left(),
                            path.child("left"));
                    registerExpression(
                            binary.right(),
                            path.child("right"));
                }
                case SurfaceNonLocalReturn nonLocalReturn ->
                        registerExpression(
                                nonLocalReturn.expression(),
                                path.child("expression"));
                case SurfaceSlotCreation creation -> {
                    registerExpression(
                            creation.target(),
                            path.child("target"));
                    registerExpression(
                            creation.value(),
                            path.child("value"));
                }
                case SurfaceMultipleSlotCreation creation -> {
                    for (int index = 0;
                            index < creation.targets().size();
                            index++) {
                        registerExpression(
                                creation.targets().get(index),
                                path.child("target", index));
                    }
                    registerExpression(
                            creation.value(),
                            path.child("value"));
                }
                case SurfaceAssignment assignment -> {
                    registerExpression(
                            assignment.target(),
                            path.child("target"));
                    registerExpression(
                            assignment.value(),
                            path.child("value"));
                }
                case SurfaceSuperSend superSend -> {
                    for (int index = 0;
                            index < superSend.arguments().size();
                            index++) {
                        registerArgument(
                                superSend.arguments().get(index),
                                path.child("argument", index));
                    }
                }
                case SurfaceObject object -> {
                    object.parent()
                            .ifPresent(
                                    parent ->
                                            registerExpression(
                                                    parent,
                                                    path.child("parent")));
                    for (int index = 0;
                            index < object.items().size();
                            index++) {
                        registerObjectItem(
                                object.items().get(index),
                                path.child("item", index));
                    }
                }
                case SurfaceClosure closure -> {
                    for (int index = 0;
                            index < closure.parameters().size();
                            index++) {
                        registerParameter(
                                closure.parameters().get(index),
                                path.child("parameter", index));
                    }
                    registerExpression(
                            closure.body(),
                            path.child("body"));
                }
            }
        }
    }
}
