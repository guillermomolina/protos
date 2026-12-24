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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorKind;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ast.SurfaceArrayConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceBinary;
import com.guillermomolina.protos.parser.ast.SurfaceCall;
import com.guillermomolina.protos.parser.ast.SurfaceClosure;
import com.guillermomolina.protos.parser.ast.SurfaceContextualFor;
import com.guillermomolina.protos.parser.ast.SurfaceContextualIf;
import com.guillermomolina.protos.parser.ast.SurfaceContextualMatch;
import com.guillermomolina.protos.parser.ast.SurfaceContextualUntil;
import com.guillermomolina.protos.parser.ast.SurfaceContextualWhile;
import com.guillermomolina.protos.parser.ast.SurfaceGroup;
import com.guillermomolina.protos.parser.ast.SurfaceLiteral;
import com.guillermomolina.protos.parser.ast.SurfaceMapConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceName;
import com.guillermomolina.protos.parser.ast.SurfaceNonLocalReturn;
import com.guillermomolina.protos.parser.ast.SurfaceUnary;
import com.guillermomolina.protos.source.SourceSpan;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProtosSourceLayoutViewTest {
    private final ProtosStaticAnalysisCore core =
            new ProtosStaticAnalysisCore();

    @Test
    void bug040ProjectsMapEntryAndObjectItemCommentBoundaries() {
        for (boolean map : List.of(true, false)) {
            String source = (map ? "%{" : "{") + "\n"
                    + "    " + (map ? "0" : "first") + ": 1 // trailing\n"
                    + "    // first\n\n"
                    + "    // second\n"
                    + "    " + (map ? "1" : "second") + ": 2\n"
                    + "    // repeated\n"
                    + "    " + (map ? "2" : "third") + ": 3\n"
                    + "    // repeated\n"
                    + "    " + (map ? "3" : "fourth") + ": 4\n}";
            var view = core.sourceLayout(
                    new ProtosDocumentSnapshot("memory:bug040-boundaries", 1L, source));
            Object root = view.program().expressions().get(0);
            List<ProtosSourceLayoutView.StructuralPath> paths;
            if (map) {
                paths = assertInstanceOf(SurfaceMapConstruction.class, root).entries()
                        .stream().map(entry -> view.pathOfNode(entry).orElseThrow()).toList();
            } else {
                paths = assertInstanceOf(
                        com.guillermomolina.protos.parser.ast.SurfaceObject.class, root).items()
                        .stream().map(item -> view.pathOfNode(item).orElseThrow()).toList();
            }
            var projection = view.preservationProjection();
            var comments = projection.comments();
            var separators = projection.sequenceSeparators();
            assertEquals(5, comments.size(), source);
            assertEquals(3, separators.size(), source);
            assertEquals(List.of("// trailing", "// first", "// second",
                            "// repeated", "// repeated"),
                    comments.stream().map(ProtosSourceLayoutView.CommentProjection::rawText)
                            .toList());
            for (int index = 0; index < separators.size(); index++) {
                var separator = separators.get(index);
                assertEquals(map ? ProtosParserSourceFacts.SequenceContext.MAP_CONSTRUCTION
                                : ProtosParserSourceFacts.SequenceContext.OBJECT_BODY,
                        separator.context());
                assertEquals(paths.get(index), separator.preceding());
                assertEquals(paths.get(index + 1), separator.following());
                assertEquals(SequenceSeparatorKind.LOGICAL_NEWLINE, separator.kind());
                assertEquals(index == 0, separator.blankLine());
            }
            for (int index = 0; index < comments.size(); index++) {
                var comment = comments.get(index);
                int boundary = index < 3 ? 0 : index - 2;
                assertEquals("LINE_COMMENT", comment.kind().name());
                assertEquals(ProtosSourceLayoutView.CommentBoundaryKind.SEQUENCE_SEPARATOR,
                        comment.boundaryKind());
                assertEquals(index == 0 ? ProtosSourceLayoutView.CommentPlacement.END_OF_LINE
                                : ProtosSourceLayoutView.CommentPlacement.OWN_LINE,
                        comment.placement());
                assertEquals(paths.get(boundary), comment.preceding().orElseThrow());
                assertEquals(paths.get(boundary + 1), comment.following().orElseThrow());
                assertEquals(SequenceSeparatorKind.LOGICAL_NEWLINE,
                        comment.sequenceSeparatorKind().orElseThrow());
                assertEquals(index == 2, comment.blankLineBefore());
                assertEquals(index == 1, comment.blankLineAfter());
            }
            org.junit.jupiter.api.Assertions.assertNotEquals(
                    comments.get(3).preceding(), comments.get(4).preceding());
            org.junit.jupiter.api.Assertions.assertNotEquals(
                    comments.get(3).following(), comments.get(4).following());
        }
    }

    @Test
    void bug040ProjectsIdenticalCommentsAtNestedStructuralPaths() {
        String source = "{\n"
                + "mapping: %{\n"
                + "0: { first: 1\n// repeated\nsecond: 2 }\n"
                + "// repeated\n1: 2\n}\n"
                + "// repeated\n"
                + "action: () => { first: 1\n// repeated\nsecond: 2 }\n}";
        var projection = core.sourceLayout(
                new ProtosDocumentSnapshot("memory:bug040-nested", 1L, source))
                .preservationProjection();
        assertEquals(4, projection.comments().size());
        assertEquals(4L, projection.comments().stream()
                .map(ProtosSourceLayoutView.CommentProjection::preceding).distinct().count());
        assertEquals(4L, projection.comments().stream()
                .map(ProtosSourceLayoutView.CommentProjection::following).distinct().count());
        for (var comment : projection.comments()) {
            assertEquals("// repeated", comment.rawText());
            assertEquals(ProtosSourceLayoutView.CommentPlacement.OWN_LINE, comment.placement());
            assertEquals(ProtosSourceLayoutView.CommentBoundaryKind.SEQUENCE_SEPARATOR,
                    comment.boundaryKind());
            var separator = projection.sequenceSeparators().stream()
                    .filter(boundary -> comment.preceding().orElseThrow()
                                    .equals(boundary.preceding())
                            && comment.following().orElseThrow().equals(boundary.following()))
                    .toList();
            assertEquals(1, separator.size());
            String role = switch (separator.get(0).context()) {
                case MAP_CONSTRUCTION -> "entry";
                case OBJECT_BODY -> "item";
                case CLOSURE_BODY -> "expression";
                default -> throw new AssertionError("Unexpected boundary context");
            };
            var preceding = comment.preceding().orElseThrow().steps();
            var following = comment.following().orElseThrow().steps();
            assertEquals(role, preceding.get(preceding.size() - 1).role());
            assertEquals(role, following.get(following.size() - 1).role());
            assertEquals(0, preceding.get(preceding.size() - 1).index());
            assertEquals(1, following.get(following.size() - 1).index());
        }
    }

    @Test
    void bug040PreservationProjectionDistinguishesLossyValidCandidates() {
        for (String prefix : List.of("%{", "{")) {
            String original = prefix + "\n0: 1 // first\n// second\n1: 2\n2: 3\n}";
            // Numeric slot names are Map keys; use ordinary slot names for Objects.
            if (prefix.equals("{")) {
                original = original.replace("0:", "first:")
                        .replace("1:", "second:").replace("2:", "third:");
            }
            String next = prefix.equals("%{") ? "1: 2" : "second: 2";
            String first = prefix.equals("%{") ? "0: 1" : "first: 1";
            String[] candidates = {
                original.replace(" // first", ""),
                original.replace("// second", "// second\n// second"),
                original.replace("// first", "// swapped")
                        .replace("// second", "// first").replace("// swapped", "// second"),
                original.replace("// second\n", "")
                        .replace(next + "\n", next + "\n// second\n"),
                original.replace(" // first", "\n// first"),
                original.replace("// second", "// changed"),
                original.replace(" // first", "")
                        .replace(first, first.substring(0, first.length() - 1)
                                + "\"// first\""),
                original.replace("// second\n", "// second\n\n")
            };
            var before = core.sourceLayout(new ProtosDocumentSnapshot(
                    "memory:bug040-before", 1L, original)).preservationProjection();
            for (String candidate : candidates) {
                var snapshot = new ProtosDocumentSnapshot("memory:bug040-candidate", 2L, candidate);
                assertInstanceOf(ProtosStaticParseResult.Parsed.class, core.parse(snapshot), candidate);
                var after = core.sourceLayout(snapshot).preservationProjection();
                org.junit.jupiter.api.Assertions.assertNotEquals(
                        before.comments(), after.comments(), candidate);
                org.junit.jupiter.api.Assertions.assertNotEquals(before, after, candidate);
            }
        }
    }

    @Test
    void bug033AttachesNamedArgumentCommentsToTheirExactBoundaries() {
        String source =
                "f(first /* before */: /* after */ "
                        + "g(inner /* nested-before */: "
                        + "/* nested-after */ 2))";

        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:bug033-named-comment-boundaries",
                                1L,
                                source));

        SurfaceCall outer =
                assertInstanceOf(
                        SurfaceCall.class,
                        view.program().expressions().get(0));

        SurfaceCall inner =
                assertInstanceOf(
                        SurfaceCall.class,
                        outer.arguments().get(0).expression());

        var outerArgument = outer.arguments().get(0);
        var innerArgument = inner.arguments().get(0);

        var attachments = view.commentAttachments();

        assertEquals(4, attachments.size());

        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .NAMED_ARGUMENT_BEFORE_COLON,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .NAMED_ARGUMENT_AFTER_COLON,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .NAMED_ARGUMENT_BEFORE_COLON,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .NAMED_ARGUMENT_AFTER_COLON),
                attachments.stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList());

        for (int index = 0; index < attachments.size(); index++) {
            var argument = index < 2 ? outerArgument : innerArgument;
            var attachment = attachments.get(index);

            assertEquals(
                    view.pathOfNode(argument).orElseThrow(),
                    attachment.preceding().orElseThrow());
            assertEquals(
                    view.pathOf(argument.expression()).orElseThrow(),
                    attachment.following().orElseThrow());
        }

        assertEquals(
                attachments.stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList(),
                view.preservationProjection().comments().stream()
                        .map(ProtosSourceLayoutView.CommentProjection::boundaryKind)
                        .toList());
    }

    @Test
    void buildsOnDemandFromExactSnapshotAndCanonicalSurfaceAst() {
        ProtosDocumentSnapshot snapshot =
                new ProtosDocumentSnapshot(
                        "memory:layout",
                        1L,
                        "(value)\nx => x");

        ProtosSourceLayoutView view =
                core.sourceLayout(snapshot);

        assertSame(snapshot, view.snapshot());
        assertInstanceOf(
                SurfaceGroup.class,
                view.program().expressions().get(0));

        SurfaceClosure closure =
                assertInstanceOf(
                        SurfaceClosure.class,
                        view.program().expressions().get(1));

        assertTrue(closure.expressionBody());
    }

    @Test
    void contextualForRegistersHeaderAndBodyPathsWithASingleBinderPath() {
        ProtosSourceLayoutView generic =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i141-for-generic",
                                1L,
                                "for(item in items) { item }"));
        SurfaceContextualFor genericLoop =
                assertInstanceOf(
                        SurfaceContextualFor.class,
                        generic.program().expressions().get(0));
        assertEquals(
                "program/expression[0]",
                generic.pathOf(genericLoop).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/iterable",
                generic.pathOf(genericLoop.iterable()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/body",
                generic.pathOf(genericLoop.body()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/body/parameter[0]",
                generic.pathOfNode(genericLoop.binder()).orElseThrow().toString());

        ProtosSourceLayoutView numeric =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i141-for-numeric",
                                1L,
                                "for(i, 0, 9, 3) { i }"));
        SurfaceContextualFor numericLoop =
                assertInstanceOf(
                        SurfaceContextualFor.class,
                        numeric.program().expressions().get(0));
        assertEquals(
                "program/expression[0]/start",
                numeric.pathOf(numericLoop.start()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/stop",
                numeric.pathOf(numericLoop.stop()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/step",
                numeric.pathOf(numericLoop.step()).orElseThrow().toString());

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                numeric.preservationProjection();
        assertEquals(1, projection.trailingClosures().size());
        assertEquals(
                "program/expression[0]",
                projection.trailingClosures().get(0).call().toString());
        assertEquals(
                "program/expression[0]/body",
                projection.trailingClosures().get(0).closure().toString());
        assertEquals(List.of(), projection.closureForms());
    }

    @Test
    void contextualForHeaderCommentsAttachToTheirHeaderBoundaries() {
        ProtosSourceLayoutView generic =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i141-for-generic-comments",
                                1L,
                                "for /* a */ ( /* b */ item /* c */ in /* d */ items)"
                                        + " /* e */ { item }"));
        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_BEFORE_LPAREN,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_AFTER_LPAREN,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_BEFORE_IN,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_AFTER_IN,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .TRAILING_CLOSURE),
                generic.commentAttachments().stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList());
        assertTrue(
                generic.commentAttachments().stream()
                        .allMatch(
                                attachment ->
                                        attachment.preceding().orElseThrow().toString()
                                                .equals("program/expression[0]")));
        assertEquals(
                "program/expression[0]/body/parameter[0]",
                generic.commentAttachments().get(1).following().orElseThrow().toString());
        assertEquals(
                "program/expression[0]/iterable",
                generic.commentAttachments().get(3).following().orElseThrow().toString());

        ProtosSourceLayoutView numeric =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i141-for-numeric-comments",
                                1L,
                                "for(i, /* s */ 0, /* t */ 3, /* u */ 1) { i }"));
        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_BEFORE_START,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_BEFORE_STOP,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_BEFORE_STEP),
                numeric.commentAttachments().stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList());
        assertEquals(
                "program/expression[0]/stop",
                numeric.commentAttachments().get(1).following().orElseThrow().toString());

        ProtosSourceLayoutView beforeCommas =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i141-for-numeric-before-commas",
                                1L,
                                "for(i /* p */, 0 /* q */, 10 /* r */, -2) { i }"));
        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_AFTER_BINDER,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_AFTER_START,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_FOR_AFTER_STOP),
                beforeCommas.commentAttachments().stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList());

        // Each comment ends before the comma token it precedes.
        List<com.guillermomolina.protos.lexer.TokenOccurrence> commas =
                beforeCommas.tokenOccurrences().stream()
                        .filter(token -> token.token().type() == TokenType.COMMA)
                        .toList();
        assertEquals(3, commas.size());
        for (int index = 0; index < 3; index++) {
            SourceSpan comment =
                    beforeCommas.commentAttachments().get(index).comment().span();
            assertTrue(comment.endOffset() <= commas.get(index).span().startOffset());
            if (index > 0) {
                assertTrue(comment.startOffset() >= commas.get(index - 1).span().endOffset());
            }
        }
    }

    @Test
    void projectsBitwiseOperatorTokensAndNodesWithExactSpans() {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i137-bitwise",
                                3L,
                                "a ~ ~b\na << n\na | b & c"));

        assertEquals(
                List.of(
                        TokenType.IDENTIFIER, TokenType.TILDE, TokenType.TILDE,
                        TokenType.IDENTIFIER, TokenType.NEWLINE,
                        TokenType.IDENTIFIER, TokenType.SHIFT_LEFT,
                        TokenType.IDENTIFIER, TokenType.NEWLINE,
                        TokenType.IDENTIFIER, TokenType.PIPE, TokenType.IDENTIFIER,
                        TokenType.AMPERSAND, TokenType.IDENTIFIER, TokenType.EOF),
                view.tokenOccurrences().stream()
                        .map(occurrence -> occurrence.token().type())
                        .toList());
        assertEquals(new SourceSpan(2, 3), view.tokenOccurrences().get(1).span());
        assertEquals(new SourceSpan(4, 5), view.tokenOccurrences().get(2).span());
        assertEquals(new SourceSpan(9, 11), view.tokenOccurrences().get(6).span());

        SurfaceBinary xor =
                assertInstanceOf(
                        SurfaceBinary.class,
                        view.program().expressions().get(0));
        assertEquals("~", xor.operator());
        assertEquals(new SourceSpan(0, 6), xor.span());
        SurfaceUnary not = assertInstanceOf(SurfaceUnary.class, xor.right());
        assertEquals("~", not.operator());
        assertEquals(new SourceSpan(4, 6), not.span());
        assertTrue(view.pathOf(not).isPresent());

        SurfaceBinary shift =
                assertInstanceOf(
                        SurfaceBinary.class,
                        view.program().expressions().get(1));
        assertEquals("<<", shift.operator());
        assertEquals(new SourceSpan(7, 13), shift.span());

        SurfaceBinary or =
                assertInstanceOf(
                        SurfaceBinary.class,
                        view.program().expressions().get(2));
        assertEquals("|", or.operator());
        assertEquals(new SourceSpan(14, 23), or.span());
        SurfaceBinary and = assertInstanceOf(SurfaceBinary.class, or.right());
        assertEquals("&", and.operator());
        assertEquals(new SourceSpan(18, 23), and.span());
        assertTrue(view.pathOf(and).isPresent());
    }

    @Test
    void structuralPathsReuseCanonicalSurfaceNodes() {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:paths",
                                2L,
                                "(value)\n"
                                        + "x => x\n"
                                        + "[first, second]\n"
                                        + "%{\"key\": value}"));

        SurfaceGroup group =
                assertInstanceOf(
                        SurfaceGroup.class,
                        view.program().expressions().get(0));
        SurfaceName groupedName =
                assertInstanceOf(
                        SurfaceName.class,
                        group.expression());

        assertEquals(
                "program/expression[0]",
                view.pathOf(group)
                        .orElseThrow()
                        .toString());
        assertEquals(
                "program/expression[0]/expression",
                view.pathOf(groupedName)
                        .orElseThrow()
                        .toString());

        SurfaceClosure closure =
                assertInstanceOf(
                        SurfaceClosure.class,
                        view.program().expressions().get(1));

        assertEquals(
                "program/expression[1]/body",
                view.pathOf(closure.body())
                        .orElseThrow()
                        .toString());

        SurfaceArrayConstruction array =
                assertInstanceOf(
                        SurfaceArrayConstruction.class,
                        view.program().expressions().get(2));

        assertEquals(
                "program/expression[2]/argument[1]/expression",
                view.pathOf(
                                array.arguments()
                                        .get(1)
                                        .expression())
                        .orElseThrow()
                        .toString());

        SurfaceMapConstruction map =
                assertInstanceOf(
                        SurfaceMapConstruction.class,
                        view.program().expressions().get(3));

        assertEquals(
                "program/expression[3]/entry[0]/key",
                view.pathOf(map.entries().get(0).key())
                        .orElseThrow()
                        .toString());
        assertEquals(
                "program/expression[3]/entry[0]/value",
                view.pathOf(map.entries().get(0).value())
                        .orElseThrow()
                        .toString());
    }

    @Test
    void classifiesAndStructurallyAttachesComments() {
        String source =
                "a: 1 // eol\n"
                        + "// own\n"
                        + "b: foo /* embedded */ + bar\n"
                        + "c: foo() /* between\n"
                        + "call */ { body() }";

        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:comments",
                                3L,
                                source));

        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentPlacement.END_OF_LINE,
                        ProtosSourceLayoutView.CommentPlacement.OWN_LINE,
                        ProtosSourceLayoutView.CommentPlacement
                                .EMBEDDED_BETWEEN_TOKENS,
                        ProtosSourceLayoutView.CommentPlacement
                                .EMBEDDED_BETWEEN_TOKENS),
                view.commentAttachments()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .CommentAttachment::placement)
                        .toList());

        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .SEQUENCE_SEPARATOR,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .SEQUENCE_SEPARATOR,
                        ProtosSourceLayoutView.CommentBoundaryKind.NONE,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .TRAILING_CLOSURE),
                view.commentAttachments()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .CommentAttachment::boundaryKind)
                        .toList());

        assertEquals(
                SequenceSeparatorKind.LOGICAL_NEWLINE,
                view.commentAttachments()
                        .get(0)
                        .sequenceSeparatorKind()
                        .orElseThrow());

        assertEquals(
                SequenceSeparatorKind.LOGICAL_NEWLINE,
                view.commentAttachments()
                        .get(1)
                        .sequenceSeparatorKind()
                        .orElseThrow());

        ProtosSourceLayoutView.CommentAttachment trailing =
                view.commentAttachments().get(3);

        assertTrue(trailing.preceding().isPresent());
        assertTrue(trailing.following().isPresent());
        assertTrue(
                trailing.preceding()
                        .orElseThrow()
                        .toString()
                        .startsWith("program/expression[2]"));
        assertTrue(
                trailing.following()
                        .orElseThrow()
                        .toString()
                        .contains("/argument[0]/expression"));
    }

    @Test
    void bug022ClassifiesLeadingBlockCommentWithoutPredecessor() {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:bug022-leading",
                                1L,
                                "/* probe */\nx: 10\n"));

        assertEquals(1, view.commentAttachments().size());

        ProtosSourceLayoutView.CommentAttachment comment =
                view.commentAttachments().get(0);

        assertEquals(
                ProtosSourceLayoutView.CommentPlacement.OWN_LINE,
                comment.placement());
        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.DOCUMENT_PREFIX,
                comment.boundaryKind());
        assertTrue(comment.preceding().isEmpty());
        assertTrue(comment.following().isPresent());
    }

    @Test
    void bug022DistinguishesDocumentSuffixFromInternalComment() {
        ProtosSourceLayoutView trailing =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:bug022-suffix",
                                2L,
                                "x: 10\n/* footer */"));

        assertEquals(1, trailing.commentAttachments().size());

        ProtosSourceLayoutView.CommentAttachment footer =
                trailing.commentAttachments().get(0);

        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.DOCUMENT_SUFFIX,
                footer.boundaryKind());
        assertEquals(
                ProtosSourceLayoutView.CommentPlacement.OWN_LINE,
                footer.placement());
        assertTrue(footer.preceding().isPresent());
        assertTrue(footer.following().isEmpty());

        ProtosSourceLayoutView internal =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:bug022-internal",
                                3L,
                                "{ /* internal */ x: 1 }"));

        assertEquals(1, internal.commentAttachments().size());

        ProtosSourceLayoutView.CommentBoundaryKind boundary =
                internal.commentAttachments().get(0).boundaryKind();

        assertTrue(
                boundary !=
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .DOCUMENT_PREFIX);
        assertTrue(
                boundary !=
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .DOCUMENT_SUFFIX);
    }

    @Test
    void bug024KeepsPhysicalBlankLineFactsIndependentOfCommentAttachment() {
        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:bug024-eol-after-blank",
                                        1L,
                                        "a: 1\n"
                                                + "\n"
                                                + "b: 2 // note\n"
                                                + "c: 3\n"))
                        .preservationProjection();

        assertEquals(1, projection.comments().size());

        ProtosSourceLayoutView.CommentProjection note =
                projection.comments().get(0);

        assertEquals("// note", note.rawText());
        assertEquals(
                ProtosSourceLayoutView.CommentPlacement.END_OF_LINE,
                note.placement());
        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.SEQUENCE_SEPARATOR,
                note.boundaryKind());
        assertEquals(
                SequenceSeparatorKind.LOGICAL_NEWLINE,
                note.sequenceSeparatorKind().orElseThrow());
        assertEquals(true, note.blankLineBefore());
        assertEquals(false, note.blankLineAfter());

        List<ProtosSourceLayoutView.SequenceSeparatorProjection>
                separators = projection.sequenceSeparators();

        assertEquals(2, separators.size());
        assertEquals(true, separators.get(0).blankLine());
        assertEquals(false, separators.get(1).blankLine());
        assertEquals(note.preceding().orElseThrow(),
                separators.get(1).preceding());
        assertEquals(note.following().orElseThrow(),
                separators.get(1).following());
    }

    @Test
    void commentRelationshipIsIndependentOfSourceOffsets() {
        ProtosSourceLayoutView first =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:first",
                                4L,
                                "a: 1\n// note\nb: 2"));

        ProtosSourceLayoutView shifted =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:shifted",
                                5L,
                                "\n\n  a: 1\n// note\nb: 2"));

        ProtosSourceLayoutView.CommentAttachment left =
                first.commentAttachments().get(0);
        ProtosSourceLayoutView.CommentAttachment right =
                shifted.commentAttachments().get(0);

        assertEquals(left.placement(), right.placement());
        assertEquals(
                left.boundaryKind(),
                right.boundaryKind());
        assertEquals(
                left.preceding(),
                right.preceding());
        assertEquals(
                left.following(),
                right.following());
        assertEquals(
                left.sequenceSeparatorKind(),
                right.sequenceSeparatorKind());
    }

    @Test
    void projectsBlankLinePresenceWithoutTreatingCommentLinesAsBlank() {
        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:blank-lines",
                                        7L,
                                        "a\n"
                                                + "b\n"
                                                + "\n"
                                                + "c\n"
                                                + "   \n"
                                                + "d\n"
                                                + "// note\n"
                                                + "e"))
                        .preservationProjection();

        assertEquals(
                List.of(
                        false,
                        true,
                        true,
                        false),
                projection.sequenceSeparators()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .SequenceSeparatorProjection
                                        ::blankLine)
                        .toList());
    }

    @Test
    void projectsOwnLineCommentAdjacentBlankLines() {
        String source =
                "a\n"
                        + "\n"
                        + "// before\n"
                        + "b\n"
                        + "// after\n"
                        + "\n"
                        + "c\n"
                        + "\n"
                        + "// both\n"
                        + "\n"
                        + "d";

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:comment-blank-lines",
                                        8L,
                                        source))
                        .preservationProjection();

        assertEquals(
                List.of(
                        true,
                        false,
                        true),
                projection.comments()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .CommentProjection
                                        ::blankLineBefore)
                        .toList());

        assertEquals(
                List.of(
                        false,
                        true,
                        true),
                projection.comments()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .CommentProjection
                                        ::blankLineAfter)
                        .toList());
    }

    @Test
    void preservationProjectionUsesRawSpellingAndStructuralAuthorities() {
        String source =
                "(café); [1_000]\n"
                        + "%{\"k\": 0xFF}\n"
                        + "x => x\n"
                        + "(y) => y\n"
                        + "foo() /* tail */ { body() }";

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:projection",
                                        6L,
                                        source))
                        .preservationProjection();

        List<String> rawTokens =
                projection.tokens()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .TokenSpelling::rawText)
                        .toList();

        assertTrue(rawTokens.contains("café"));
        assertTrue(rawTokens.contains("1_000"));
        assertTrue(rawTokens.contains("\"k\""));
        assertTrue(rawTokens.contains("0xFF"));

        assertTrue(
                projection.structuralForms()
                        .stream()
                        .anyMatch(
                                form ->
                                        form.kind()
                                                == ProtosSourceLayoutView
                                                        .StructuralFormKind
                                                        .GROUP));

        assertTrue(
                projection.structuralForms()
                        .stream()
                        .anyMatch(
                                form ->
                                        form.kind()
                                                == ProtosSourceLayoutView
                                                        .StructuralFormKind
                                                        .ARRAY_CONSTRUCTION));

        assertTrue(
                projection.structuralForms()
                        .stream()
                        .anyMatch(
                                form ->
                                        form.kind()
                                                == ProtosSourceLayoutView
                                                        .StructuralFormKind
                                                        .MAP_CONSTRUCTION));

        assertEquals(
                List.of(
                        ProtosParserSourceFacts
                                .SingleParameterClosureForm.BARE,
                        ProtosParserSourceFacts
                                .SingleParameterClosureForm.PARENTHESIZED),
                projection.closureForms()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .ClosureFormProjection::form)
                        .toList());

        assertEquals(
                1,
                projection.trailingClosures().size());

        assertEquals(
                "/* tail */",
                projection.comments().get(0).rawText());

        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.TRAILING_CLOSURE,
                projection.comments().get(0).boundaryKind());

        assertTrue(
                projection.sequenceSeparators()
                        .stream()
                        .anyMatch(
                                separator ->
                                        separator.kind()
                                                == SequenceSeparatorKind
                                                        .SEMICOLON));

        assertTrue(
                projection.sequenceSeparators()
                        .stream()
                        .anyMatch(
                                separator ->
                                        separator.kind()
                                                == SequenceSeparatorKind
                                                        .LOGICAL_NEWLINE));
    }

    @Test
    void preservationProjectionKeepsTripleDoubleRawWhitespace() {
        String source =
                "\"\"\"\r\n"
                        + "\talpha\r\n"
                        + "  \r\n"
                        + "\tbeta\r\n"
                        + "\t\"\"\"";

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:projection-triple",
                                        7L,
                                        source))
                        .preservationProjection();

        assertEquals(1, projection.tokens().size());
        assertEquals(
                source,
                projection.tokens().get(0).rawText());
    }

    @Test
    void preservationProjectionCarriesNoSourceOffsets() {
        ProtosSourceLayoutView.SourcePreservationProjection projection =
                core.sourceLayout(
                                new ProtosDocumentSnapshot(
                                        "memory:no-offsets",
                                        8L,
                                        "a; b\n// note\nc"))
                        .preservationProjection();

        assertEquals(
                List.of(
                        SequenceSeparatorKind.SEMICOLON,
                        SequenceSeparatorKind.LOGICAL_NEWLINE),
                projection.sequenceSeparators()
                        .stream()
                        .map(
                                ProtosSourceLayoutView
                                        .SequenceSeparatorProjection::kind)
                        .toList());

        assertTrue(
                projection.comments()
                        .stream()
                        .allMatch(
                                comment ->
                                        comment.preceding().isPresent()
                                                || comment.following()
                                                        .isPresent()));
    }

    @Test
    void exactSnapshotRemainsRawLiteralSpellingAuthority() {
        String source =
                "'a'\n"
                        + "\"a\"\n"
                        + "\"\\n\"\n"
                        + "\"\\u{0A}\"\n"
                        + "1000\n"
                        + "1_000\n"
                        + "0xff\n"
                        + "0xFF\n"
                        + "2e3\n"
                        + "2E3";

        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:raw",
                                2L,
                                source));

        assertEquals(
                List.of(
                        "'a'",
                        "\"a\"",
                        "\"\\n\"",
                        "\"\\u{0A}\"",
                        "1000",
                        "1_000",
                        "0xff",
                        "0xFF",
                        "2e3",
                        "2E3"),
                view.program().expressions().stream()
                        .map(
                                expression ->
                                        view.sourceText(
                                                assertInstanceOf(
                                                                SurfaceLiteral.class,
                                                                expression)
                                                        .span()))
                        .toList());
    }

    @Test
    void contextualWhileHasStablePathsAndRealSpans() {
        String source = "while(n > 1) { n = n - 1 }\nfoo() { body() }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-while",
                                7L,
                                source));

        SurfaceContextualWhile loop =
                assertInstanceOf(
                        SurfaceContextualWhile.class,
                        view.program().expressions().get(0));

        assertEquals(
                "program/expression[0]",
                view.pathOf(loop).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/condition",
                view.pathOf(loop.condition()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/body",
                view.pathOf(loop.body()).orElseThrow().toString());
        assertEquals(
                "while(n > 1) { n = n - 1 }",
                view.sourceText(loop.span()));
        assertEquals("n > 1", view.sourceText(loop.condition().span()));
        assertEquals(new SourceSpan(13, 26), loop.body().span());

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                view.preservationProjection();

        SurfaceCall call =
                assertInstanceOf(
                        SurfaceCall.class,
                        view.program().expressions().get(1));
        assertEquals(2, projection.trailingClosures().size());
        assertEquals(
                view.pathOf(loop).orElseThrow(),
                projection.trailingClosures().get(0).call());
        assertEquals(
                view.pathOf(loop.body()).orElseThrow(),
                projection.trailingClosures().get(0).closure());
        assertEquals(
                view.pathOf(call).orElseThrow(),
                projection.trailingClosures().get(1).call());
    }

    @Test
    void contextualWhileBlockCommentProjectsOneTrailingClosureBoundary() {
        assertContextualWhileCommentBoundary(
                "while(n > 0) /* comment */ { body() }",
                "/* comment */");
    }

    @Test
    void contextualWhileMultilineBlockCommentKeepsTrailingClosureBoundary() {
        assertContextualWhileCommentBoundary(
                "while(n > 0) /* one\n two */ { body() }",
                "/* one\n two */");
    }

    @Test
    void contextualWhileCommentBeforeLeftParenthesisAttachesToCondition() {
        assertContextualWhileHeaderComments(
                "while /* before */ (n > 0) { n = n - 1 }",
                List.of("/* before */"),
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_WHILE_BEFORE_LPAREN));
    }

    @Test
    void contextualWhileCommentAfterLeftParenthesisAttachesToCondition() {
        assertContextualWhileHeaderComments(
                "while(/* after */ n > 0) { n = n - 1 }",
                List.of("/* after */"),
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_WHILE_AFTER_LPAREN));
    }

    @Test
    void contextualWhileCommentsOnBothSidesOfLeftParenthesis() {
        assertContextualWhileHeaderComments(
                "while /* before */ (/* after */ n > 0) { n = n - 1 }",
                List.of("/* before */", "/* after */"),
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_WHILE_BEFORE_LPAREN,
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_WHILE_AFTER_LPAREN));
    }

    @Test
    void contextualWhileMultilineCommentBeforeLeftParenthesis() {
        assertContextualWhileHeaderComments(
                "while /* one\n two */ (n > 0) { n = n - 1 }",
                List.of("/* one\n two */"),
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind
                                .CONTEXTUAL_WHILE_BEFORE_LPAREN));
    }

    @Test
    void commentInsideContextualWhileConditionIsNotAHeaderBoundary() {
        String source = "while(n /* inner */ > 0) { n = n - 1 }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-while-inner",
                                9L,
                                source));

        assertEquals(1, view.commentAttachments().size());
        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.NONE,
                view.commentAttachments().get(0).boundaryKind());
    }

    @Test
    void contextualIfHasStablePathsAndProjectsBothBranchOrigins() {
        String source = "if(a) { b } else { c }\nif(d) { e }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-if",
                                11L,
                                source));

        SurfaceContextualIf paired =
                assertInstanceOf(
                        SurfaceContextualIf.class,
                        view.program().expressions().get(0));
        SurfaceContextualIf single =
                assertInstanceOf(
                        SurfaceContextualIf.class,
                        view.program().expressions().get(1));

        assertEquals(
                "program/expression[0]",
                view.pathOf(paired).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/condition",
                view.pathOf(paired.condition()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/trueBranch",
                view.pathOf(paired.trueBranch()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/falseBranch",
                view.pathOf(paired.falseBranch()).orElseThrow().toString());
        assertEquals(
                "program/expression[1]/trueBranch",
                view.pathOf(single.trueBranch()).orElseThrow().toString());
        assertEquals("if(a) { b } else { c }", view.sourceText(paired.span()));
        assertEquals("{ c }", view.sourceText(paired.falseBranch().span()));

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                view.preservationProjection();
        assertEquals(2, projection.trailingClosures().size());
        assertEquals(
                view.pathOf(paired).orElseThrow(),
                projection.trailingClosures().get(0).call());
        assertEquals(
                view.pathOf(paired.trueBranch()).orElseThrow(),
                projection.trailingClosures().get(0).closure());
        assertEquals(
                view.pathOf(single).orElseThrow(),
                projection.trailingClosures().get(1).call());

        assertEquals(1, projection.contextualElses().size());
        ProtosSourceLayoutView.ContextualElseProjection contextualElse =
                projection.contextualElses().get(0);
        assertEquals(view.pathOf(paired).orElseThrow(), contextualElse.conditional());
        assertEquals(
                view.pathOf(paired.falseBranch()).orElseThrow(),
                contextualElse.falseBranch());
        assertEquals(7, contextualElse.elseToken());
        assertEquals(
                "else",
                projection.tokens().get(contextualElse.elseToken()).rawText());
    }

    @Test
    void i176ContextualMatchHeaderCommentsAttachToFourDistinctBoundaries() {
        String source =
                "match /* a */ (/* b */ x /* c */) /* d */ {\n    0: y\n    Any: z\n}";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i176-contextual-match-comments",
                                1L,
                                source));

        SurfaceContextualMatch match =
                assertInstanceOf(
                        SurfaceContextualMatch.class,
                        view.program().expressions().get(0));
        String matchPath = view.pathOf(match).orElseThrow().toString();
        String subjectPath = view.pathOf(match.subject()).orElseThrow().toString();
        String tablePath = view.pathOf(match.table()).orElseThrow().toString();
        assertEquals(matchPath + "/subject", subjectPath);
        assertEquals(matchPath + "/table", tablePath);
        assertEquals(
                tablePath + "/entry[1]/value",
                view.pathOf(match.table().entries().get(1).value())
                        .orElseThrow()
                        .toString());

        List<String> texts = List.of("/* a */", "/* b */", "/* c */", "/* d */");
        List<ProtosSourceLayoutView.CommentBoundaryKind> kinds = List.of(
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_LPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_MATCH_AFTER_LPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_RPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_MATCH_BEFORE_TABLE);
        List<String> preceding = List.of(matchPath, matchPath, subjectPath, subjectPath);
        List<String> following = List.of(subjectPath, subjectPath, tablePath, tablePath);

        List<ProtosSourceLayoutView.CommentAttachment> attachments =
                view.commentAttachments();
        assertEquals(texts.size(), attachments.size());
        for (int index = 0; index < attachments.size(); index++) {
            ProtosSourceLayoutView.CommentAttachment attachment = attachments.get(index);
            int start = source.indexOf(texts.get(index));
            assertEquals(
                    new SourceSpan(start, start + texts.get(index).length()),
                    attachment.comment().span());
            assertEquals(kinds.get(index), attachment.boundaryKind());
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.EMBEDDED_BETWEEN_TOKENS,
                    attachment.placement());
            assertEquals(preceding.get(index), attachment.preceding().orElseThrow().toString());
            assertEquals(following.get(index), attachment.following().orElseThrow().toString());
        }
    }

    @Test
    void i176ContextualMatchProjectsItsOwnStructuralFormAndMapEntrySeparators() {
        String source = "match(x) { 0: y; Any: z }\n%{ 1: 2 }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:i176-contextual-match-forms",
                                1L,
                                source));
        SurfaceContextualMatch match =
                assertInstanceOf(
                        SurfaceContextualMatch.class,
                        view.program().expressions().get(0));
        String matchPath = view.pathOf(match).orElseThrow().toString();
        String tablePath = view.pathOf(match.table()).orElseThrow().toString();
        String mapPath =
                view.pathOf(view.program().expressions().get(1)).orElseThrow().toString();

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                view.preservationProjection();
        List<String> forms =
                projection.structuralForms().stream()
                        .map(form -> form.path() + "=" + form.kind())
                        .toList();
        assertTrue(forms.contains(matchPath + "=CONTEXTUAL_MATCH"), forms.toString());
        assertTrue(forms.contains(mapPath + "=MAP_CONSTRUCTION"), forms.toString());
        assertTrue(
                forms.stream().noneMatch(form -> form.startsWith(tablePath + "=")),
                forms.toString());

        List<ProtosSourceLayoutView.SequenceSeparatorProjection> mapSeparators =
                projection.sequenceSeparators().stream()
                        .filter(candidate -> candidate.context()
                                == ProtosParserSourceFacts.SequenceContext.MAP_CONSTRUCTION)
                        .toList();
        assertEquals(1, mapSeparators.size());
        ProtosSourceLayoutView.SequenceSeparatorProjection separator =
                mapSeparators.get(0);
        assertEquals(SequenceSeparatorKind.SEMICOLON, separator.kind());
        assertEquals(tablePath + "/entry[0]", separator.preceding().toString());
        assertEquals(tablePath + "/entry[1]", separator.following().toString());
    }

    @Test
    void i176MapTableEdgeAndColonCommentsAttachToTheirOwnBoundaries() {
        for (String prefix : List.of("match(x) ", "%")) {
            String source = prefix + "{ /* a */ /* b */ 0 /* c */: /* d */ 1 /* e */ }";
            ProtosSourceLayoutView view = i176View(source);
            SurfaceMapConstruction table = i176Table(view);
            SurfaceMapConstruction.Entry entry = table.entries().get(0);
            String tablePath = i176Path(view, table);
            String entryPath = view.pathOfNode(entry).orElseThrow().toString();
            String keyPath = i176Path(view, entry.key());
            String valuePath = i176Path(view, entry.value());

            assertEquals(
                    List.of(
                            "MAP_TABLE_BEFORE_FIRST_ENTRY " + tablePath + " -> " + entryPath,
                            "MAP_TABLE_BEFORE_FIRST_ENTRY " + tablePath + " -> " + entryPath,
                            "MAP_ENTRY_BEFORE_COLON " + keyPath + " -> " + valuePath,
                            "MAP_ENTRY_AFTER_COLON " + keyPath + " -> " + valuePath,
                            "MAP_TABLE_AFTER_LAST_ENTRY " + entryPath + " -> " + tablePath),
                    i176Attachments(view),
                    source);
            i176AssertCommentSpans(source, view);
            assertTrue(
                    view.commentAttachments().stream().allMatch(
                            attachment -> attachment.placement()
                                    == ProtosSourceLayoutView.CommentPlacement
                                            .EMBEDDED_BETWEEN_TOKENS),
                    source);
        }
    }

    @Test
    void i176EmptyTableCommentsBelongToTheTable() {
        for (String prefix : List.of("match(x) ", "%")) {
            String source = prefix + "{ /* empty */ }";
            ProtosSourceLayoutView view = i176View(source);
            String tablePath = i176Path(view, i176Table(view));
            assertEquals(
                    List.of("MAP_TABLE_EMPTY " + tablePath + " -> " + tablePath),
                    i176Attachments(view),
                    source);
            i176AssertCommentSpans(source, view);
        }

        ProtosSourceLayoutView contextual = i176View("match(x) { /* empty */ }");
        SurfaceContextualMatch match = assertInstanceOf(
                SurfaceContextualMatch.class,
                contextual.program().expressions().get(0));
        assertEquals(
                i176Path(contextual, match) + "/table",
                i176Path(contextual, match.table()));
        List<String> forms = contextual.preservationProjection().structuralForms().stream()
                .map(form -> form.kind().name())
                .toList();
        assertEquals(List.of("CONTEXTUAL_MATCH"), forms);
        assertTrue(contextual.preservationProjection().tokens().stream()
                .noneMatch(token -> token.type() == TokenType.PERCENT));
    }

    @Test
    void i176RepeatedCommentTextKeepsDistinctBoundaries() {
        for (String prefix : List.of("match(x) ", "%")) {
            String source = prefix + "{ /* s */ 0: /* s */ 1 /* s */ }";
            ProtosSourceLayoutView view = i176View(source);
            assertEquals(
                    List.of(
                            "MAP_TABLE_BEFORE_FIRST_ENTRY",
                            "MAP_ENTRY_AFTER_COLON",
                            "MAP_TABLE_AFTER_LAST_ENTRY"),
                    view.commentAttachments().stream()
                            .map(attachment -> attachment.boundaryKind().name())
                            .toList(),
                    source);
            i176AssertCommentSpans(source, view);
        }
    }

    @Test
    void i176NestedTablesOwnOnlyTheirOwnEdgeComments() {
        String contextual = "match(x) { 0: match(y) { /* inner */ 1: 2 } /* outer */ }";
        ProtosSourceLayoutView view = i176View(contextual);
        SurfaceMapConstruction outer = i176Table(view);
        SurfaceContextualMatch inner = assertInstanceOf(
                SurfaceContextualMatch.class,
                outer.entries().get(0).value());
        String innerTable = i176Path(view, inner.table());
        assertEquals(i176Path(view, outer) + "/entry[0]/value/table", innerTable);
        assertEquals(
                List.of(
                        "MAP_TABLE_BEFORE_FIRST_ENTRY " + innerTable + " -> "
                                + view.pathOfNode(inner.table().entries().get(0))
                                        .orElseThrow(),
                        "MAP_TABLE_AFTER_LAST_ENTRY "
                                + view.pathOfNode(outer.entries().get(0)).orElseThrow()
                                + " -> " + i176Path(view, outer)),
                i176Attachments(view));

        String map = "%{ 0: %{ /* inner */ 1: 2 } /* outer */ }";
        ProtosSourceLayoutView mapView = i176View(map);
        SurfaceMapConstruction mapOuter = i176Table(mapView);
        SurfaceMapConstruction mapInner = assertInstanceOf(
                SurfaceMapConstruction.class,
                mapOuter.entries().get(0).value());
        assertEquals(
                List.of(
                        "MAP_TABLE_BEFORE_FIRST_ENTRY " + i176Path(mapView, mapInner) + " -> "
                                + mapView.pathOfNode(mapInner.entries().get(0)).orElseThrow(),
                        "MAP_TABLE_AFTER_LAST_ENTRY "
                                + mapView.pathOfNode(mapOuter.entries().get(0)).orElseThrow()
                                + " -> " + i176Path(mapView, mapOuter)),
                i176Attachments(mapView));
    }

    @Test
    void i176ContextualMatchesInMapKeysAndValuesOwnTheirTables() {
        String source = "%{ match(a) { /* key */ 1: 2 }: match(b) { 3: 4 /* value */ } }";
        ProtosSourceLayoutView view = i176View(source);
        SurfaceMapConstruction map = i176Table(view);
        SurfaceContextualMatch key = assertInstanceOf(
                SurfaceContextualMatch.class, map.entries().get(0).key());
        SurfaceContextualMatch value = assertInstanceOf(
                SurfaceContextualMatch.class, map.entries().get(0).value());
        assertEquals(
                List.of(
                        "MAP_TABLE_BEFORE_FIRST_ENTRY " + i176Path(view, key.table()) + " -> "
                                + view.pathOfNode(key.table().entries().get(0)).orElseThrow(),
                        "MAP_TABLE_AFTER_LAST_ENTRY "
                                + view.pathOfNode(value.table().entries().get(0)).orElseThrow()
                                + " -> " + i176Path(view, value.table())),
                i176Attachments(view));
    }

    @Test
    void i176SubjectAndPostfixCommentsKeepTheirOwnBoundaries() {
        String source = "match(x /* subject */) { /* table */ 0: 1 /* last */ }.name";
        ProtosSourceLayoutView view = i176View(source);
        assertEquals(
                List.of(
                        "CONTEXTUAL_MATCH_BEFORE_RPAREN",
                        "MAP_TABLE_BEFORE_FIRST_ENTRY",
                        "MAP_TABLE_AFTER_LAST_ENTRY"),
                view.commentAttachments().stream()
                        .map(attachment -> attachment.boundaryKind().name())
                        .toList());
        i176AssertCommentSpans(source, view);
    }

    @Test
    void i176OwnLineAndEndOfLineEdgeCommentsAreProjectedAccurately() {
        for (String prefix : List.of("match(x) ", "%")) {
            String source = prefix + "{\n    // first\n    0: 1 // last\n}";
            ProtosSourceLayoutView view = i176View(source);
            List<ProtosSourceLayoutView.CommentAttachment> attachments =
                    view.commentAttachments();
            assertEquals(2, attachments.size(), source);
            assertEquals(
                    ProtosSourceLayoutView.CommentBoundaryKind.MAP_TABLE_BEFORE_FIRST_ENTRY,
                    attachments.get(0).boundaryKind());
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.OWN_LINE,
                    attachments.get(0).placement());
            assertEquals(
                    ProtosSourceLayoutView.CommentBoundaryKind.MAP_TABLE_AFTER_LAST_ENTRY,
                    attachments.get(1).boundaryKind());
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.END_OF_LINE,
                    attachments.get(1).placement());
            i176AssertCommentSpans(source, view);
        }
    }

    private ProtosSourceLayoutView i176View(String source) {
        return core.sourceLayout(
                new ProtosDocumentSnapshot("memory:i176-table-comments", 1L, source));
    }

    /** The outermost table: a contextual match's table or an ordinary Map. */
    private static SurfaceMapConstruction i176Table(ProtosSourceLayoutView view) {
        Object first = view.program().expressions().get(0);
        while (first instanceof com.guillermomolina.protos.parser.ast.SurfaceMember member) {
            first = member.receiver();
        }
        if (first instanceof SurfaceContextualMatch match) {
            return match.table();
        }
        return assertInstanceOf(SurfaceMapConstruction.class, first);
    }

    private static String i176Path(
            ProtosSourceLayoutView view,
            com.guillermomolina.protos.parser.ast.SurfaceExpression expression) {
        return view.pathOf(expression).orElseThrow().toString();
    }

    private static List<String> i176Attachments(ProtosSourceLayoutView view) {
        return view.commentAttachments().stream()
                .map(attachment -> attachment.boundaryKind().name() + " "
                        + attachment.preceding().orElseThrow() + " -> "
                        + attachment.following().orElseThrow())
                .toList();
    }

    /** Every attachment covers exactly one written comment, in source order. */
    private static void i176AssertCommentSpans(String source, ProtosSourceLayoutView view) {
        int searchFrom = 0;
        for (ProtosSourceLayoutView.CommentAttachment attachment : view.commentAttachments()) {
            SourceSpan span = attachment.comment().span();
            assertTrue(span.startOffset() >= searchFrom, source);
            String text = source.substring(span.startOffset(), span.endOffset());
            assertTrue(text.startsWith("/*") || text.startsWith("//"), text);
            searchFrom = span.endOffset();
        }
    }

    @Test
    void contextualIfCommentsAttachToFiveDistinctBoundaries() {
        String source =
                "if /* a */ (/* b */ x) /* c */ { y } /* d */ else /* e */ { z }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-if-comments",
                                12L,
                                source));

        SurfaceContextualIf conditional =
                assertInstanceOf(
                        SurfaceContextualIf.class,
                        view.program().expressions().get(0));
        String conditionalPath = view.pathOf(conditional).orElseThrow().toString();
        String conditionPath =
                view.pathOf(conditional.condition()).orElseThrow().toString();
        String truePath =
                view.pathOf(conditional.trueBranch()).orElseThrow().toString();
        String falsePath =
                view.pathOf(conditional.falseBranch()).orElseThrow().toString();

        List<String> texts =
                List.of("/* a */", "/* b */", "/* c */", "/* d */", "/* e */");
        List<ProtosSourceLayoutView.CommentBoundaryKind> kinds = List.of(
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_IF_BEFORE_LPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_IF_AFTER_LPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.TRAILING_CLOSURE,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_IF_BEFORE_ELSE,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_IF_AFTER_ELSE);
        List<String> following =
                List.of(conditionPath, conditionPath, truePath, falsePath, falsePath);

        List<ProtosSourceLayoutView.CommentAttachment> attachments =
                view.commentAttachments();
        assertEquals(texts.size(), attachments.size());
        for (int index = 0; index < attachments.size(); index++) {
            ProtosSourceLayoutView.CommentAttachment attachment =
                    attachments.get(index);
            int start = source.indexOf(texts.get(index));
            assertEquals(
                    new SourceSpan(start, start + texts.get(index).length()),
                    attachment.comment().span());
            assertEquals(kinds.get(index), attachment.boundaryKind());
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.EMBEDDED_BETWEEN_TOKENS,
                    attachment.placement());
            assertEquals(
                    conditionalPath,
                    attachment.preceding().orElseThrow().toString());
            assertEquals(
                    following.get(index),
                    attachment.following().orElseThrow().toString());
        }

        List<ProtosSourceLayoutView.CommentProjection> projected =
                view.preservationProjection().comments();
        assertEquals(texts, projected.stream()
                .map(ProtosSourceLayoutView.CommentProjection::rawText)
                .toList());
        assertEquals(kinds, projected.stream()
                .map(ProtosSourceLayoutView.CommentProjection::boundaryKind)
                .toList());
    }

    @Test
    void nestedContextualIfElsesProjectDistinctOwners() {
        String source = "if(a) { if(b) { 1 } else { 2 } } else { 3 }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-if-nested",
                                13L,
                                source));

        SurfaceContextualIf outer =
                assertInstanceOf(
                        SurfaceContextualIf.class,
                        view.program().expressions().get(0));
        SurfaceContextualIf inner =
                assertInstanceOf(
                        SurfaceContextualIf.class,
                        outer.trueBranch().body().expressions().get(0));

        List<ProtosSourceLayoutView.ContextualElseProjection> elses =
                view.preservationProjection().contextualElses();
        assertEquals(2, elses.size());
        assertEquals(view.pathOf(inner).orElseThrow(), elses.get(0).conditional());
        assertEquals(
                view.pathOf(inner.falseBranch()).orElseThrow(),
                elses.get(0).falseBranch());
        assertEquals(view.pathOf(outer).orElseThrow(), elses.get(1).conditional());
        assertEquals(
                view.pathOf(outer.falseBranch()).orElseThrow(),
                elses.get(1).falseBranch());
        assertEquals(
                "program/expression[0]/trueBranch/body/expression[0]",
                view.pathOf(inner).orElseThrow().toString());
    }

    @Test
    void contextualUntilHasStablePathsAndRealSpans() {
        String source = "{ n = n - 1 } until(n == 0)\nfoo() { body() }";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-until",
                                14L,
                                source));

        SurfaceContextualUntil loop =
                assertInstanceOf(
                        SurfaceContextualUntil.class,
                        view.program().expressions().get(0));

        assertEquals(
                "program/expression[0]",
                view.pathOf(loop).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/body",
                view.pathOf(loop.body()).orElseThrow().toString());
        assertEquals(
                "program/expression[0]/condition",
                view.pathOf(loop.condition()).orElseThrow().toString());
        assertEquals(
                "{ n = n - 1 } until(n == 0)",
                view.sourceText(loop.span()));
        assertEquals("{ n = n - 1 }", view.sourceText(loop.body().span()));
        assertEquals("until", view.sourceText(loop.untilSpan()));
        assertEquals("n == 0", view.sourceText(loop.condition().span()));

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                view.preservationProjection();
        SurfaceCall call =
                assertInstanceOf(
                        SurfaceCall.class,
                        view.program().expressions().get(1));
        assertEquals(1, projection.trailingClosures().size());
        assertEquals(
                view.pathOf(call).orElseThrow(),
                projection.trailingClosures().get(0).call());
    }

    @Test
    void contextualUntilCommentsAttachToThreeDistinctSuffixBoundaries() {
        String source = "{ y } /* a */ until /* b */ (/* c */ x)";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-until-comments",
                                15L,
                                source));

        SurfaceContextualUntil loop =
                assertInstanceOf(
                        SurfaceContextualUntil.class,
                        view.program().expressions().get(0));
        String loopPath = view.pathOf(loop).orElseThrow().toString();
        String conditionPath =
                view.pathOf(loop.condition()).orElseThrow().toString();

        List<String> texts = List.of("/* a */", "/* b */", "/* c */");
        List<ProtosSourceLayoutView.CommentBoundaryKind> kinds = List.of(
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_UNTIL_BEFORE_KEYWORD,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_UNTIL_BEFORE_LPAREN,
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_UNTIL_AFTER_LPAREN);

        List<ProtosSourceLayoutView.CommentAttachment> attachments =
                view.commentAttachments();
        assertEquals(texts.size(), attachments.size());
        for (int index = 0; index < attachments.size(); index++) {
            ProtosSourceLayoutView.CommentAttachment attachment =
                    attachments.get(index);
            int start = source.indexOf(texts.get(index));
            assertEquals(
                    new SourceSpan(start, start + texts.get(index).length()),
                    attachment.comment().span());
            assertEquals(kinds.get(index), attachment.boundaryKind());
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.EMBEDDED_BETWEEN_TOKENS,
                    attachment.placement());
            assertEquals(
                    loopPath,
                    attachment.preceding().orElseThrow().toString());
            assertEquals(
                    conditionPath,
                    attachment.following().orElseThrow().toString());
        }

        assertEquals(kinds, view.preservationProjection().comments().stream()
                .map(ProtosSourceLayoutView.CommentProjection::boundaryKind)
                .toList());
    }

    @Test
    void nonLocalReturnOperandCommentsAttachInsideTheReturn() {
        for (String source : List.of(
                "return /* c */ value",
                "^ /* c */ value",
                "return /* one\n two */ value")) {
            ProtosSourceLayoutView view =
                    core.sourceLayout(
                            new ProtosDocumentSnapshot(
                                    "memory:i138-return-comment",
                                    17L,
                                    source));

            SurfaceNonLocalReturn nonLocalReturn =
                    assertInstanceOf(
                            SurfaceNonLocalReturn.class,
                            view.program().expressions().get(0),
                            source);
            assertEquals(1, view.commentAttachments().size(), source);
            ProtosSourceLayoutView.CommentAttachment attachment =
                    view.commentAttachments().get(0);
            assertEquals(
                    ProtosSourceLayoutView.CommentBoundaryKind.NON_LOCAL_RETURN_OPERAND,
                    attachment.boundaryKind(),
                    source);
            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.EMBEDDED_BETWEEN_TOKENS,
                    attachment.placement(),
                    source);
            assertEquals(
                    view.pathOf(nonLocalReturn).orElseThrow().toString(),
                    attachment.preceding().orElseThrow().toString(),
                    source);
            assertEquals(
                    view.pathOf(nonLocalReturn.expression()).orElseThrow().toString(),
                    attachment.following().orElseThrow().toString(),
                    source);
        }
    }

    @Test
    void bug032ClassifiesCaretOperandCommentsAcrossNewlines() {
        String[][] samples = {
            {"^\n// own-line comment\n42", "OWN_LINE"},
            {"^ // end-of-line comment\n42", "END_OF_LINE"},
            {"^\n/* own-line block */\n42", "OWN_LINE"},
            {"^\n/* first line\n second line */\n42", "OWN_LINE"},
            {"^\n\n// separated comment\n\n42", "OWN_LINE"}
        };

        for (String[] sample : samples) {
            String source = sample[0];
            ProtosSourceLayoutView view =
                    core.sourceLayout(
                            new ProtosDocumentSnapshot(
                                    "memory:bug032-layout",
                                    1L,
                                    source));

            assertEquals(1, view.program().expressions().size(), source);

            SurfaceNonLocalReturn nonLocalReturn =
                    assertInstanceOf(
                            SurfaceNonLocalReturn.class,
                            view.program().expressions().get(0),
                            source);

            assertEquals(1, view.commentAttachments().size(), source);

            ProtosSourceLayoutView.CommentAttachment attachment =
                    view.commentAttachments().get(0);

            assertEquals(
                    ProtosSourceLayoutView.CommentBoundaryKind
                            .NON_LOCAL_RETURN_OPERAND,
                    attachment.boundaryKind(),
                    source);

            assertEquals(
                    ProtosSourceLayoutView.CommentPlacement.valueOf(sample[1]),
                    attachment.placement(),
                    source);

            assertEquals(
                    view.pathOf(nonLocalReturn).orElseThrow(),
                    attachment.preceding().orElseThrow(),
                    source);

            assertEquals(
                    view.pathOf(nonLocalReturn.expression()).orElseThrow(),
                    attachment.following().orElseThrow(),
                    source);
        }
    }

    @Test
    void multilineBlockCommentBeforeUntilKeepsTheSuffixBoundary() {
        String source = "{ y } /* one\n two */ until(x)";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-until-multiline",
                                16L,
                                source));

        assertInstanceOf(
                SurfaceContextualUntil.class,
                view.program().expressions().get(0));
        assertEquals(1, view.commentAttachments().size());
        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.CONTEXTUAL_UNTIL_BEFORE_KEYWORD,
                view.commentAttachments().get(0).boundaryKind());
    }

    @Test
    void commentsInsideContextualUntilBodyAndConditionAreNotSuffixBoundaries() {
        String source = "{ y /* body */ } until(x /* inner */ > 0)";
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-until-inner",
                                17L,
                                source));

        assertEquals(
                List.of(
                        ProtosSourceLayoutView.CommentBoundaryKind.BRACED_BODY_AFTER_LAST,
                        ProtosSourceLayoutView.CommentBoundaryKind.NONE),
                view.commentAttachments().stream()
                        .map(ProtosSourceLayoutView.CommentAttachment::boundaryKind)
                        .toList());
    }

    @Test
    void bug064CommentsAtBodyEdgesAttachToTheirOwnBraces() {
        assertBodyEdges("f: () => {\n    // a\n    1 // b\n}",
                "BRACED_BODY_BEFORE_FIRST program/expression[0]/value/body"
                        + " -> program/expression[0]/value/body/expression[0]",
                "BRACED_BODY_AFTER_LAST program/expression[0]/value/body/expression[0]"
                        + " -> program/expression[0]/value/body");
        assertBodyEdges("x: { /* a */ y: 1 /* b */ }",
                "BRACED_BODY_BEFORE_FIRST program/expression[0]/value"
                        + " -> program/expression[0]/value/item[0]",
                "BRACED_BODY_AFTER_LAST program/expression[0]/value/item[0]"
                        + " -> program/expression[0]/value");
        assertBodyEdges("f() { // a\n}\n{ /* b */ }",
                "BRACED_BODY_EMPTY program/expression[0]/argument[0]/expression/body"
                        + " -> program/expression[0]/argument[0]/expression/body",
                "BRACED_BODY_EMPTY program/expression[1] -> program/expression[1]");
        assertBodyEdges("{ /* a */ { b } /* c */ }",
                "BRACED_BODY_BEFORE_FIRST program/expression[0]"
                        + " -> program/expression[0]/item[0]",
                "BRACED_BODY_AFTER_LAST program/expression[0]/item[0]"
                        + " -> program/expression[0]");
    }

    private void assertBodyEdges(String source, String... expected) {
        assertEquals(
                List.of(expected),
                core.sourceLayout(
                                new ProtosDocumentSnapshot("memory:bug064-edges", 1L, source))
                        .commentAttachments().stream()
                        .map(attachment -> attachment.boundaryKind()
                                + " " + attachment.preceding().orElseThrow()
                                + " -> " + attachment.following().orElseThrow())
                        .toList(),
                source);
    }

    private void assertContextualWhileHeaderComments(
            String source,
            List<String> commentTexts,
            List<ProtosSourceLayoutView.CommentBoundaryKind> kinds) {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-while-header",
                                10L,
                                source));

        SurfaceContextualWhile loop =
                assertInstanceOf(
                        SurfaceContextualWhile.class,
                        view.program().expressions().get(0));
        String loopPath = view.pathOf(loop).orElseThrow().toString();
        String conditionPath =
                view.pathOf(loop.condition()).orElseThrow().toString();
        assertEquals("program/expression[0]", loopPath);
        assertEquals("program/expression[0]/condition", conditionPath);

        List<ProtosSourceLayoutView.CommentAttachment> attachments =
                view.commentAttachments();
        assertEquals(commentTexts.size(), attachments.size());
        for (int index = 0; index < attachments.size(); index++) {
            ProtosSourceLayoutView.CommentAttachment attachment =
                    attachments.get(index);
            String text = commentTexts.get(index);
            int start = source.indexOf(text);
            assertEquals(kinds.get(index), attachment.boundaryKind());
            assertEquals(
                    new SourceSpan(start, start + text.length()),
                    attachment.comment().span());
            assertEquals(
                    loopPath,
                    attachment.preceding().orElseThrow().toString());
            assertEquals(
                    conditionPath,
                    attachment.following().orElseThrow().toString());
        }

        List<ProtosSourceLayoutView.CommentProjection> projected =
                view.preservationProjection().comments();
        assertEquals(commentTexts, projected.stream()
                .map(ProtosSourceLayoutView.CommentProjection::rawText)
                .toList());
        assertEquals(kinds, projected.stream()
                .map(ProtosSourceLayoutView.CommentProjection::boundaryKind)
                .toList());
    }

    private void assertContextualWhileCommentBoundary(
            String source,
            String commentText) {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:contextual-while-comment",
                                8L,
                                source));

        SurfaceContextualWhile loop =
                assertInstanceOf(
                        SurfaceContextualWhile.class,
                        view.program().expressions().get(0));
        String loopPath = view.pathOf(loop).orElseThrow().toString();
        String bodyPath = view.pathOf(loop.body()).orElseThrow().toString();

        List<ProtosSourceLayoutView.CommentAttachment> attachments =
                view.commentAttachments();
        assertEquals(1, attachments.size());
        ProtosSourceLayoutView.CommentAttachment attachment =
                attachments.get(0);
        assertEquals(
                ProtosSourceLayoutView.CommentBoundaryKind.TRAILING_CLOSURE,
                attachment.boundaryKind());
        assertEquals(
                loopPath,
                attachment.preceding().orElseThrow().toString());
        assertEquals(
                bodyPath,
                attachment.following().orElseThrow().toString());
        int start = source.indexOf("/*");
        assertEquals(
                new SourceSpan(start, start + commentText.length()),
                attachment.comment().span());

        ProtosSourceLayoutView.SourcePreservationProjection projection =
                view.preservationProjection();
        assertEquals(1, projection.trailingClosures().size());
        assertEquals(
                loopPath,
                projection.trailingClosures().get(0).call().toString());
        assertEquals(
                bodyPath,
                projection.trailingClosures().get(0).closure().toString());
        assertEquals(
                List.of(ProtosSourceLayoutView.CommentBoundaryKind.TRAILING_CLOSURE),
                projection.comments().stream()
                        .map(ProtosSourceLayoutView.CommentProjection::boundaryKind)
                        .toList());
        assertEquals(commentText, projection.comments().get(0).rawText());
    }

    @Test
    void carriesParserSourceFactsWithoutChangingOrdinaryParsePath() {
        ProtosSourceLayoutView view =
                core.sourceLayout(
                        new ProtosDocumentSnapshot(
                                "memory:facts",
                                3L,
                                "a; b\nc"));

        assertEquals(
                List.of(
                        SequenceSeparatorKind.SEMICOLON,
                        SequenceSeparatorKind.LOGICAL_NEWLINE),
                view.sourceFacts()
                        .sequenceSeparators()
                        .stream()
                        .map(fact -> fact.kind())
                        .toList());
    }
}
