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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.ToolingProjection;
import com.guillermomolina.protos.execution.bootstrap.generated.GeneratedFrontendSeed;
import com.guillermomolina.protos.lexer.HandwrittenLexerOracle;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.lexer.TriviaKind;
import com.guillermomolina.protos.lexer.TriviaOccurrence;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.HandwrittenParserOracle;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ContextualElseOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ExpressionElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.MapEntryElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ObjectItemElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorFact;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorKind;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SingleParameterClosureForm;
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
import com.guillermomolina.protos.parser.ast.SurfaceMapConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceMember;
import com.guillermomolina.protos.parser.ast.SurfaceMultipleSlotCreation;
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
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.source.SourceSpan;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Witnesses of the private Protos frontend entry point and of the private written-tree
 * comparison, which no public Standard Library operation reaches.
 *
 * <p>Both private sources are loaded and invoked inside the private compiler Context of the
 * production frontend owner of one ordinary Context; every guest answer is reduced to inert
 * observations (Strings, Booleans and projected Surface records) before the Context is left.
 * The handwritten Java recognizer appears here only as the temporary test-only differential
 * oracle of the existing comparisons; it is never the implementation under test.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class ProtosPrivateFrontendTest {
    static final ProtosModuleKey FRONTEND =
            ProtosModuleKey.source("std:source/internal/Frontend.protos");
    static final ProtosModuleKey COMPARISON =
            ProtosModuleKey.source("std:source/internal/WrittenTreeComparison.protos");

    /** Variant slots that may hold records or Arrays of records. */
    static final List<String> CHILD_SLOTS = List.of(
            "expressions", "expression", "receiver", "arguments", "trailingBody", "index", "table",
            "parentExpression", "items", "parameters", "body", "operand", "left", "right",
            "target", "targets", "value", "condition", "trueBody", "falseBody", "iterable",
            "initial", "terminal", "step", "subject", "defaultValue", "entries", "key");

    private ProtosFrontendTestOwner frontend;

    private synchronized ProtosFrontendTestOwner frontend() {
        if (frontend == null) {
            frontend = ProtosFrontendTestOwner.open();
            frontend.recognize("x");
            assertTrue(frontend.isReady(), frontend.failure());
        }
        return frontend;
    }

    @AfterAll
    void close() {
        if (frontend != null) {
            frontend.close();
        }
        frontend = null;
    }

    private <T> T entered(Supplier<T> action) {
        return frontend().withCompilerEntered(action);
    }

    // Guest access (compiler entered) -----------------------------------------------------------

    private static List<Object> arguments(String text, boolean withRetention, boolean retain) {
        long scalars = text.codePointCount(0, text.length());
        long bound = 4 * scalars + 8;
        List<Object> result = new ArrayList<>();
        result.add(new ProtosStringValue(text));
        if (withRetention) {
            result.add(retain);
        }
        result.addAll(List.of(scalars, scalars + 1, bound, bound));
        return result;
    }

    private ProtosObjectValue tooling(String text) {
        return (ProtosObjectValue) frontend.invokeEntered(
                FRONTEND, "parseTooling", arguments(text, false, false));
    }

    private ProtosObjectValue strict(String text, boolean retain) {
        return (ProtosObjectValue) frontend.invokeEntered(
                FRONTEND, "parseSource", arguments(text, true, retain));
    }

    private boolean sameWrittenTree(Object first, Object second) {
        Object answer = frontend.invokeEntered(COMPARISON, "sameWrittenTree", List.of(first, second));
        if (!(answer instanceof Boolean same)) {
            throw new IllegalStateException("comparison answered no Boolean");
        }
        return same;
    }

    private static Object slot(Object value, String name) {
        return ((ProtosObjectValue) value).readLocalSlot(name)
                .orElseThrow(() -> new IllegalStateException("missing slot " + name));
    }

    private static boolean isNull(Object value) {
        return value == null || value instanceof ProtosNullValue;
    }

    private static boolean isRecord(Object value) {
        return value instanceof ProtosObjectValue object && !(value instanceof ProtosArrayValue)
                && object.readLocalSlot("kind").orElse(null) instanceof ProtosStringValue;
    }

    private static String text(Object value, String name) {
        return ((ProtosStringValue) slot(value, name)).value();
    }

    private static String span(Object span) {
        return slot(span, "start") + " " + slot(span, "end");
    }

    private static List<Object> items(Object array) {
        ProtosArrayValue values = (ProtosArrayValue) array;
        List<Object> result = new ArrayList<>();
        for (int i = 0; i < values.indexedSize(); i++) {
            result.add(values.indexedAt(i));
        }
        return result;
    }

    /** Every record of the tree rooted at {@code root}, by identity, iteratively. */
    private static Set<Object> reachable(Object root) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            Object node = pending.pop();
            if (!seen.add(node)) {
                continue;
            }
            boolean literal = "Literal".equals(text(node, "kind"));
            for (String name : CHILD_SLOTS) {
                if (literal && name.equals("value")) {
                    continue;
                }
                Object value = ((ProtosObjectValue) node).readLocalSlot(name).orElse(null);
                if (value instanceof ProtosArrayValue) {
                    for (Object element : items(value)) {
                        if (isRecord(element)) {
                            pending.push(element);
                        }
                    }
                } else if (isRecord(value)) {
                    pending.push(value);
                }
            }
        }
        return seen;
    }

    /** Inert observations of the tooling facts of one source. */
    record Facts(
            List<String> separators,
            List<String> forms,
            List<String> trailing,
            List<String> elses,
            List<String> untils,
            boolean identical) {}

    private Facts facts(String text) {
        return entered(() -> {
            ProtosObjectValue result = tooling(text);
            Object root = slot(result, "root");
            Object facts = slot(result, "facts");
            Set<Object> tree = reachable(root);
            boolean identical = true;

            List<String> separators = new ArrayList<>();
            for (Object fact : items(slot(facts, "sequenceSeparators"))) {
                Object preceding = slot(fact, "preceding");
                Object following = slot(fact, "following");
                identical &= tree.contains(preceding) && tree.contains(following);
                separators.add(text(fact, "context") + " " + text(fact, "kind") + " "
                        + span(slot(fact, "separatorSpan")) + " "
                        + text(preceding, "kind") + " " + text(following, "kind"));
            }
            List<String> forms = new ArrayList<>();
            for (Object fact : items(slot(facts, "singleParameterClosureForms"))) {
                Object closure = slot(fact, "closure");
                identical &= tree.contains(closure)
                        && text(closure, "parameterForm").equals(text(fact, "form"))
                        && items(slot(closure, "parameters")).size() == 1;
                forms.add(text(fact, "form"));
            }
            List<String> trailing = new ArrayList<>();
            for (Object fact : items(slot(facts, "trailingClosureOrigins"))) {
                Object owner = slot(fact, "owner");
                Object body = slot(fact, "body");
                String kind = text(owner, "kind");
                Object attached = switch (kind) {
                    case "Call" -> slot(owner, "trailingBody");
                    case "ContextualIf" -> slot(owner, "trueBody");
                    default -> slot(owner, "body");
                };
                identical &= tree.contains(owner) && attached == body;
                trailing.add(kind + " " + text(body, "kind"));
            }
            List<String> elses = new ArrayList<>();
            for (Object fact : items(slot(facts, "contextualElseOrigins"))) {
                Object owner = slot(fact, "owner");
                identical &= tree.contains(owner)
                        && slot(owner, "falseBody") == slot(fact, "falseBody")
                        && slot(owner, "elseSpan") == slot(fact, "elseSpan");
                elses.add(span(slot(fact, "elseSpan")) + " " + text(slot(fact, "falseBody"), "kind"));
            }
            List<String> untils = new ArrayList<>();
            for (Object fact : items(slot(facts, "contextualUntilOrigins"))) {
                Object owner = slot(fact, "owner");
                identical &= tree.contains(owner)
                        && slot(owner, "body") == slot(fact, "body")
                        && slot(owner, "keywordSpan") == slot(fact, "untilSpan");
                untils.add(span(slot(fact, "untilSpan")) + " " + span(slot(fact, "suffixSpan")));
            }
            return new Facts(separators, forms, trailing, elses, untils, identical);
        });
    }

    private boolean same(String first, String second) {
        return entered(() -> sameWrittenTree(
                slot(strict(first, false), "root"), slot(strict(second, false), "root")));
    }

    // Separator facts ----------------------------------------------------------------------------

    @Test
    void semicolonAndLogicalNewlineSeparators() {
        Facts facts = facts("a; b\n\nc");
        assertEquals(List.of(
                "PROGRAM SEMICOLON 1 2 Name Name",
                "PROGRAM LOGICAL_NEWLINE 4 6 Name Name"), facts.separators());
        assertTrue(facts.identical());
    }

    @Test
    void nestedSequencesReportInnerSeparatorsFirst() {
        Facts facts = facts("f() {\n  x; y\n}\nz");
        assertEquals(List.of(
                "CLOSURE_BODY SEMICOLON 9 10 Name Name",
                "PROGRAM LOGICAL_NEWLINE 14 15 Call Name"), facts.separators());
        assertEquals(List.of("Call BracedBody"), facts.trailing());
        assertTrue(facts.identical());
    }

    @Test
    void newlineFactsFollowAllSemicolonsOfTheFollowingLine() {
        Facts facts = facts("a\nb; c\n d; e");
        assertEquals(List.of(
                "PROGRAM SEMICOLON 3 4 Name Name",
                "PROGRAM LOGICAL_NEWLINE 1 2 Name Name",
                "PROGRAM SEMICOLON 9 10 Name Name",
                "PROGRAM LOGICAL_NEWLINE 6 7 Name Name"),
                facts.separators());
        assertTrue(facts.identical());
    }

    @Test
    void objectAndMapSequencesNameTheirContexts() {
        Facts facts = facts("o: { a: 1\n b: 2 }\nm: %{ 1: 2; 3: 4 }");
        assertEquals(List.of(
                "OBJECT_BODY LOGICAL_NEWLINE 9 10 ObjectItem ObjectItem",
                "MAP_CONSTRUCTION SEMICOLON 28 29 MapEntry MapEntry",
                "PROGRAM LOGICAL_NEWLINE 17 18 SlotCreation SlotCreation"), facts.separators());
        assertTrue(facts.identical());
        assertEquals(List.of("MAP_CONSTRUCTION LOGICAL_NEWLINE 15 16 MapEntry MapEntry"),
                facts("match(v) { 1: a\n 2: b }").separators());
    }

    @Test
    void consecutiveLogicalNewlinesFormOneInterval() {
        assertEquals(List.of("PROGRAM LOGICAL_NEWLINE 1 8 Name Name"),
                facts("a\n// c\n\nb").separators());
        assertEquals(List.of("PROGRAM LOGICAL_NEWLINE 1 5 Name Name"),
                facts("a\r\n\r\nb").separators());
    }

    @Test
    void nonSeparatingNewlinesAreNotFacts() {
        assertEquals(List.of(), facts("\n\na\n\n").separators());
        assertEquals(List.of(), facts("f() {\n}\n").separators());
        assertEquals(List.of(), facts("f(a,\n b)").separators());
        assertEquals(List.of("PROGRAM SEMICOLON 4 5 Member Name"), facts("a\n.b; c").separators());
    }

    @Test
    void blockCommentNewlinesKeepTheTrailingBodyAttached() {
        Facts facts = facts("f() /* c\n */ { x }");
        assertEquals(List.of(), facts.separators());
        assertEquals(List.of("Call BracedBody"), facts.trailing());
        assertTrue(facts.identical());
    }

    @Test
    void bodyAfterLineCommentIsDetached() {
        Facts facts = facts("f() // c\n{ x }");
        assertEquals(List.of("PROGRAM LOGICAL_NEWLINE 8 9 Call Object"), facts.separators());
        assertEquals(List.of(), facts.trailing());
        assertTrue(facts.identical());
    }

    // Closure and contextual facts -------------------------------------------------------------

    @Test
    void contextualTrailingBodiesElseAndUntil() {
        Facts facts = facts("if(a) { b } else { c }\nwhile(a) { b }\n{ b } until(a)\n"
                + "for(i in xs) { i }\nfor(i, 0, 9) { i }");
        assertEquals(List.of(
                "ContextualIf BracedBody",
                "ContextualWhile BracedBody",
                "ContextualFor BracedBody",
                "ContextualFor BracedBody"), facts.trailing());
        assertEquals(List.of("12 16 BracedBody"), facts.elses());
        assertEquals(List.of("44 49 44 52"), facts.untils());
        assertEquals(List.of(), facts.forms());
        assertEquals(4, facts.separators().size());
        assertTrue(facts.identical());
    }

    @Test
    void singleParameterClosureForms() {
        Facts facts = facts("x => x\n(y) => y\n(a, b) => a\n(...r) => r\n(q: 1) => q\n() => 0");
        assertEquals(List.of("BARE", "PARENTHESIZED", "PARENTHESIZED", "PARENTHESIZED"),
                facts.forms());
        assertTrue(facts.identical());
    }

    // Unchanged trees and results ---------------------------------------------------------------

    @Test
    void factsDoNotChangeTheWrittenTree() {
        String text = "p: { ...base; x: a.b(c, d: 1, ...e) { f } }\nif(a) { b } else { c }\n"
                + "{ b } until(a)\nfor(i, 0, 9, 2) { i }\nmatch(a) { 1: b; 2: c }\ny: z => ^z";
        List<Object> observed = entered(() -> {
            ProtosObjectValue plain = strict(text, false);
            ProtosObjectValue kept = strict(text, true);
            ProtosObjectValue tooled = tooling(text);
            SurfaceSequence plainTree =
                    ProtosGuestSurfaceProjection.project(slot(plain, "root"), text);
            SurfaceSequence toolTree =
                    ProtosGuestSurfaceProjection.project(slot(tooled, "root"), text);
            return List.of(
                    plainTree.equals(toolTree),
                    sameWrittenTree(slot(plain, "root"), slot(tooled, "root")),
                    isNull(slot(plain, "source")) && isNull(slot(plain, "pieces"))
                            && plain.readLocalSlot("facts").isEmpty(),
                    text(kept, "source").equals(text)
                            && text(tooled, "source").equals(text)
                            && items(slot(tooled, "pieces")).size()
                                    == items(slot(kept, "pieces")).size(),
                    items(slot(slot(tooled, "facts"), "contextualElseOrigins")).size());
        });
        assertEquals(List.of(true, true, true, true, 1), observed);
    }

    // Written-tree comparison -------------------------------------------------------------------

    @Test
    void commentsAndLayoutDoNotDistinguishTrees() {
        assertTrue(same("a: f(1, 2)  // c\nb", "a: f(1,\n    2)\n\n/* x */ b"));
        assertTrue(same("o: { m: () => { x; y } }", "o: {\n  m: () => {\n    x\n    y\n  }\n}"));
    }

    @Test
    void structurallyDifferentTreesAreDistinguished() {
        assertFalse(same("o: { m: () => 1 }", "o: { m: () => 2 }"));
        assertFalse(same("o: { m: () => 1 }", "o: { n: () => 1 }"));
        assertFalse(same("x: 1.0", "x: 1.00"));
        assertFalse(same("x: 0x10", "x: 16"));
        assertFalse(same("a + b", "a - b"));
        assertFalse(same("x => x", "(x) => x"));
        assertFalse(same("(x) => x", "(x: 1) => x"));
        assertFalse(same("f(a: 1)", "f(1)"));
        assertFalse(same("f(...a)", "f(a)"));
        assertFalse(same("f() { x }", "f({ x })"));
        assertFalse(same("() => { ^x }", "() => { return x }"));
        assertFalse(same("(a)", "a"));
        assertFalse(same("if(a) { b }", "if(a) { b } else { }"));
        assertFalse(same("a; b", "a"));
        assertFalse(same("x: true", "x: false"));
        assertFalse(same("x: 'a'", "x: 'b'"));
    }

    @Test
    void deepTreesAreComparedWithoutRecursion() {
        int depth = 2000;
        String open = "(".repeat(depth);
        String close = ")".repeat(depth);
        assertTrue(same(open + "a" + close, open + " a " + close));
        assertFalse(same(open + "a" + close, open + "b" + close));
    }

    // I190-B typed tooling projection -------------------------------------------------------------

    /** A supplementary scalar (U+1F600), two UTF-16 units. */
    static final String WIDE = "\uD83D\uDE00";
    /** A supplementary identifier scalar (U+10428 DESERET SMALL LETTER LONG I). */
    static final String WIDE_LETTER = "\uD801\uDC28";

    /**
     * The temporary Java differential oracle: lexer with trivia, then the tooling parser with a
     * fact builder. Used only as an expectation, never as a fallback of the projection.
     */
    record Oracle(
            SurfaceSequence program,
            List<TokenOccurrence> tokens,
            List<TriviaOccurrence> trivia,
            ProtosParserSourceFacts facts) {}

    private static Oracle oracle(String text) {
        List<TriviaOccurrence> trivia = new ArrayList<>();
        List<TokenOccurrence> tokens = new HandwrittenLexerOracle(text).tokenizeOccurrencesWithTrivia(trivia::add);
        HandwrittenParserOracle.SourceFactsBuilder builder = new HandwrittenParserOracle.SourceFactsBuilder();
        SurfaceSequence program = HandwrittenParserOracle.forTooling(tokens, builder).parseProgram();
        return new Oracle(program, tokens, trivia, builder.build());
    }

    private ToolingProjection projectedTooling(String text) {
        return frontend().parseTooling(text);
    }

    /** Strict or recovering lexing by the guest {@code std:source/lexer} with explicit bounds. */
    private ProtosObjectValue lex(String text, boolean recover) {
        long scalars = text.codePointCount(0, text.length());
        return (ProtosObjectValue) frontend.invokeEntered(
                ProtosCompilerFrontend.LEXER,
                "lex",
                List.of(new ProtosStringValue(text), recover, scalars, scalars + 1));
    }

    /**
     * Projects {@code text} through the tooling entry point and requires the program, the tokens,
     * the trivia and all five fact families to equal the oracle's, in order, and every fact to
     * refer to instances of the projected program.
     */
    private ToolingProjection assertMatchesOracle(String text) {
        Oracle expected = oracle(text);
        ToolingProjection actual = projectedTooling(text);
        assertEquals(expected.tokens(), actual.tokens(), "tokens of " + text);
        assertEquals(expected.trivia(), actual.trivia(), "trivia of " + text);
        assertEquals(expected.program(), actual.program(), "program of " + text);
        assertEquals(expected.facts().sequenceSeparators(), actual.sequenceSeparators(),
                "separators of " + text);
        assertEquals(expected.facts().singleParameterClosureForms(), actual.singleParameterClosureForms(),
                "parameter forms of " + text);
        assertEquals(expected.facts().trailingClosureOrigins(), actual.trailingClosureOrigins(),
                "trailing origins of " + text);
        assertEquals(expected.facts().contextualElseOrigins(), actual.contextualElseOrigins(),
                "else origins of " + text);
        assertEquals(expected.facts().contextualUntilOrigins(), actual.contextualUntilOrigins(),
                "until origins of " + text);
        assertFactsReferToProgram(actual);
        return actual;
    }

    /** Every Surface instance reachable from {@code program}, by identity, iteratively. */
    private static Set<Object> surfaceNodes(SurfaceSequence program) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.push(program);
        while (!pending.isEmpty()) {
            Object node = pending.pop();
            if (!seen.add(node)) {
                continue;
            }
            List<Object> next = new ArrayList<>();
            switch (node) {
                case SurfaceSequence sequence -> next.addAll(sequence.expressions());
                case SurfaceGroup group -> next.add(group.expression());
                case SurfaceMember member -> next.add(member.receiver());
                case SurfaceCall call -> {
                    next.add(call.receiver());
                    next.addAll(call.arguments());
                }
                case SurfaceSuperSend send -> next.addAll(send.arguments());
                case SurfaceArrayConstruction array -> next.addAll(array.arguments());
                case SurfaceArgument argument -> next.add(argument.expression());
                case SurfaceIndex index -> {
                    next.add(index.receiver());
                    next.add(index.index());
                }
                case SurfaceMapConstruction map -> next.addAll(map.entries());
                case SurfaceMapConstruction.Entry entry -> {
                    next.add(entry.key());
                    next.add(entry.value());
                }
                case SurfaceObject object -> {
                    object.parent().ifPresent(next::add);
                    next.addAll(object.items());
                }
                case SurfaceObjectItem item -> next.add(item.expression());
                case SurfaceClosure closure -> {
                    next.addAll(closure.parameters());
                    next.add(closure.body());
                }
                case SurfaceParameter parameter -> parameter.defaultValue().ifPresent(next::add);
                case SurfaceUnary unary -> next.add(unary.operand());
                case SurfaceBinary binary -> {
                    next.add(binary.left());
                    next.add(binary.right());
                }
                case SurfaceSlotCreation creation -> {
                    next.add(creation.target());
                    next.add(creation.value());
                }
                case SurfaceAssignment assignment -> {
                    next.add(assignment.target());
                    next.add(assignment.value());
                }
                case SurfaceMultipleSlotCreation creation -> {
                    next.addAll(creation.targets());
                    next.add(creation.value());
                }
                case SurfaceNonLocalReturn exit -> next.add(exit.expression());
                case SurfaceContextualIf branch -> {
                    next.add(branch.condition());
                    next.add(branch.trueBranch());
                    next.add(branch.falseBranch());
                }
                case SurfaceContextualWhile loop -> {
                    next.add(loop.condition());
                    next.add(loop.body());
                }
                case SurfaceContextualUntil loop -> {
                    next.add(loop.body());
                    next.add(loop.condition());
                }
                case SurfaceContextualFor loop -> {
                    next.add(loop.iterable());
                    next.add(loop.start());
                    next.add(loop.stop());
                    next.add(loop.step());
                    next.add(loop.body());
                }
                case SurfaceContextualMatch match -> {
                    next.add(match.subject());
                    next.add(match.table());
                }
                default -> { }
            }
            for (Object child : next) {
                if (child != null) {
                    pending.push(child);
                }
            }
        }
        return seen;
    }

    private static Object referent(SequenceElement element) {
        return switch (element) {
            case ExpressionElement expression -> expression.expression();
            case ObjectItemElement item -> item.item();
            case MapEntryElement entry -> entry.entry();
        };
    }

    private static void assertReachable(Set<Object> nodes, Object value, String what) {
        assertTrue(nodes.contains(value), what + " is not an instance of the projected program");
    }

    private static void assertFactsReferToProgram(ToolingProjection projection) {
        Set<Object> nodes = surfaceNodes(projection.program());
        for (SequenceSeparatorFact fact : projection.sequenceSeparators()) {
            assertReachable(nodes, referent(fact.preceding()), "preceding element");
            assertReachable(nodes, referent(fact.following()), "following element");
        }
        projection.singleParameterClosureForms()
                .forEach(form -> assertReachable(nodes, form.closure(), "single-parameter Closure"));
        for (TrailingClosureOrigin origin : projection.trailingClosureOrigins()) {
            assertReachable(nodes, origin.owner(), "trailing owner");
            assertReachable(nodes, origin.closure(), "trailing Closure");
        }
        for (ContextualElseOrigin origin : projection.contextualElseOrigins()) {
            assertReachable(nodes, origin.owner(), "else owner");
            assertSame(origin.owner().falseBranch(), origin.falseBranch());
        }
        projection.contextualUntilOrigins().forEach(origin -> {
            assertReachable(nodes, origin.owner(), "until owner");
            assertSame(origin.owner().body(), origin.body());
        });
    }

    private static TrailingClosureOrigin originOf(ToolingProjection projection, SurfaceExpression owner) {
        List<TrailingClosureOrigin> found = projection.trailingClosureOrigins().stream()
                .filter(origin -> origin.owner() == owner)
                .toList();
        assertEquals(1, found.size(), "one trailing origin per owner");
        return found.get(0);
    }

    // Lexical projection --------------------------------------------------------------------------

    static final List<String> LEXICAL_SOURCES = List.of(
            "",
            "  \t ",
            "// only a comment",
            "/* " + WIDE + " */\r\n// c\r\t\n",
            "a \t + b // c" + WIDE + "\r\nx /* " + WIDE + "\n */ + y\rz\n",
            "/*" + WIDE + "*/ " + WIDE_LETTER + "x: 'a\\n\\u{1F600}b' + 0x1F + 1_000 + 2.50e3",
            "s: \"" + WIDE + "\\t\" ; t: '\\\\' // " + WIDE + "\n" + WIDE_LETTER + " === null");

    @Test
    void lexicalProjectionMatchesTheOracle() {
        for (String text : LEXICAL_SOURCES) {
            Oracle expected = oracle(text);
            ToolingProjection tooled = projectedTooling(text);
            ProtosGuestSurfaceProjection.LexicalProjection lexed = entered(() ->
                    ProtosGuestSurfaceProjection.projectLexical(slot(lex(text, false), "pieces"), text));
            assertEquals(expected.tokens(), tooled.tokens(), "tooling tokens of " + text);
            assertEquals(expected.trivia(), tooled.trivia(), "tooling trivia of " + text);
            assertEquals(expected.tokens(), lexed.tokens(), "lexer tokens of " + text);
            assertEquals(expected.trivia(), lexed.trivia(), "lexer trivia of " + text);
            TokenOccurrence eof = tooled.tokens().get(tooled.tokens().size() - 1);
            assertEquals(TokenType.EOF, eof.token().type());
            assertEquals("", eof.token().lexeme());
            assertEquals(new SourceSpan(text.length(), text.length()), eof.span());
            assertEquals(1, tooled.tokens().stream().filter(t -> t.token().type() == TokenType.EOF).count());
        }
    }

    @Test
    void lexicalProjectionKeepsSpellingsDecodedValuesAndNewlineSpans() {
        String text = "/*" + WIDE + "*/ " + WIDE_LETTER + "x: 'a\\n\\u{1F600}b' + 0x1F + 1_000 + 2.50e3\r\n"
                + "y\rz";
        List<TokenOccurrence> tokens = projectedTooling(text).tokens();
        List<String> observed = new ArrayList<>();
        for (TokenOccurrence occurrence : tokens) {
            observed.add(occurrence.token().type() + " " + occurrence.span().startOffset() + " "
                    + occurrence.span().endOffset());
        }
        assertEquals(List.of(
                "IDENTIFIER 7 10", "COLON 10 11", "STRING 12 27", "PLUS 28 29", "NUMBER 30 34",
                "PLUS 35 36", "NUMBER 37 42", "PLUS 43 44", "NUMBER 45 51", "NEWLINE 51 53",
                "IDENTIFIER 53 54", "NEWLINE 54 55", "IDENTIFIER 55 56", "EOF 56 56"), observed);
        assertEquals(WIDE_LETTER + "x", tokens.get(0).token().lexeme());
        assertEquals("a\n" + WIDE + "b", tokens.get(2).token().lexeme());
        assertEquals(List.of("0x1F", "1_000", "2.50e3"), List.of(
                tokens.get(4).token().lexeme(), tokens.get(6).token().lexeme(), tokens.get(8).token().lexeme()));
        assertEquals("\n", tokens.get(9).token().lexeme());
        assertEquals("\n", tokens.get(11).token().lexeme());
        assertEquals(List.of(
                new TriviaOccurrence(TriviaKind.BLOCK_COMMENT, new SourceSpan(0, 6)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(6, 7)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(11, 12)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(27, 28)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(29, 30)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(34, 35)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(36, 37)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(42, 43)),
                new TriviaOccurrence(TriviaKind.HORIZONTAL_WHITESPACE, new SourceSpan(44, 45))),
                projectedTooling(text).trivia());
    }

    // Surface and source facts ----------------------------------------------------------------

    static final List<String> FACT_SOURCES = List.of(
            "/*" + WIDE + "*/ a\n/*" + WIDE + "*/ b; c; d\ne",
            "o: {\n  '" + WIDE + "'\n  a: 1; b: f(1) {\n    x; '" + WIDE + "'; y\n    z\n  }\n"
                    + "  c: %{ 1: 2\n 3: '" + WIDE + "'; 5: 6 }\n}",
            "r: match(v) { '" + WIDE + "': a\n 2: b; 3: c }",
            "'" + WIDE + "'; f: x => x\ng: (y) => '" + WIDE + "'\nh: (a, b) => a",
            "'" + WIDE + "'; f(1) { a }\nif(c) { '" + WIDE + "' } else { b }\nwhile(c) { a; b }\n"
                    + "for(i in xs) { '" + WIDE + "'; i }\nfor(i, 0, 9, 2) { i }\n{ '" + WIDE + "' } until(c)");

    @Test
    void toolingProjectionMatchesTheOracle() {
        for (String text : FACT_SOURCES) {
            assertMatchesOracle(text);
        }
    }

    @Test
    void separatorFactsReferToTheProjectedElements() {
        ToolingProjection projection = assertMatchesOracle(FACT_SOURCES.get(0));
        List<SurfaceExpression> expressions = projection.program().expressions();
        List<SequenceSeparatorFact> facts = projection.sequenceSeparators();
        // Semicolons of a line precede the logical newline that introduced it.
        assertEquals(List.of(
                SequenceSeparatorKind.SEMICOLON, SequenceSeparatorKind.SEMICOLON,
                SequenceSeparatorKind.LOGICAL_NEWLINE, SequenceSeparatorKind.LOGICAL_NEWLINE),
                facts.stream().map(SequenceSeparatorFact::kind).toList());
        int[][] pairs = {{1, 2}, {2, 3}, {0, 1}, {3, 4}};
        for (int i = 0; i < pairs.length; i++) {
            assertSame(expressions.get(pairs[i][0]), referent(facts.get(i).preceding()));
            assertSame(expressions.get(pairs[i][1]), referent(facts.get(i).following()));
        }

        ToolingProjection object = assertMatchesOracle(FACT_SOURCES.get(1));
        SurfaceObject body = (SurfaceObject) ((SurfaceSlotCreation) object.program().expressions().get(0)).value();
        List<SequenceSeparatorFact> objectFacts = object.sequenceSeparators().stream()
                .filter(fact -> fact.context() == ProtosParserSourceFacts.SequenceContext.OBJECT_BODY)
                .toList();
        assertEquals(3, objectFacts.size());
        for (SequenceSeparatorFact fact : objectFacts) {
            assertTrue(body.items().stream().anyMatch(item -> item == referent(fact.preceding())));
            assertTrue(body.items().stream().anyMatch(item -> item == referent(fact.following())));
        }
        SurfaceMapConstruction map =
                (SurfaceMapConstruction) ((SurfaceSlotCreation) body.items().get(3).expression()).value();
        assertEntrySeparators(object, map);

        ToolingProjection match = assertMatchesOracle(FACT_SOURCES.get(2));
        SurfaceContextualMatch table =
                (SurfaceContextualMatch) ((SurfaceSlotCreation) match.program().expressions().get(0)).value();
        assertEntrySeparators(match, table.table());
    }

    /**
     * Requires the two MAP_CONSTRUCTION facts of an {@code e0 NEWLINE e1; e2} table: the semicolon
     * of the following line first, then the logical newline, each referring to the entries.
     */
    private static void assertEntrySeparators(ToolingProjection projection, SurfaceMapConstruction map) {
        List<SequenceSeparatorFact> facts = projection.sequenceSeparators().stream()
                .filter(fact -> fact.context() == ProtosParserSourceFacts.SequenceContext.MAP_CONSTRUCTION)
                .toList();
        assertEquals(List.of(SequenceSeparatorKind.SEMICOLON, SequenceSeparatorKind.LOGICAL_NEWLINE),
                facts.stream().map(SequenceSeparatorFact::kind).toList());
        assertSame(map.entries().get(1), referent(facts.get(0).preceding()));
        assertSame(map.entries().get(2), referent(facts.get(0).following()));
        assertSame(map.entries().get(0), referent(facts.get(1).preceding()));
        assertSame(map.entries().get(1), referent(facts.get(1).following()));
    }

    @Test
    void singleParameterFormsReferToTheProjectedClosures() {
        ToolingProjection projection = assertMatchesOracle(FACT_SOURCES.get(3));
        List<SurfaceExpression> expressions = projection.program().expressions();
        assertEquals(2, projection.singleParameterClosureForms().size());
        assertSame(((SurfaceSlotCreation) expressions.get(1)).value(),
                projection.singleParameterClosureForms().get(0).closure());
        assertEquals(SingleParameterClosureForm.BARE, projection.singleParameterClosureForms().get(0).form());
        assertSame(((SurfaceSlotCreation) expressions.get(2)).value(),
                projection.singleParameterClosureForms().get(1).closure());
        assertEquals(SingleParameterClosureForm.PARENTHESIZED,
                projection.singleParameterClosureForms().get(1).form());
    }

    @Test
    void attachedClosureFactsReuseTheProjectedClosures() {
        ToolingProjection projection = assertMatchesOracle(FACT_SOURCES.get(4));
        List<SurfaceExpression> expressions = projection.program().expressions();

        SurfaceCall call = (SurfaceCall) expressions.get(1);
        SurfaceArgument last = call.arguments().get(call.arguments().size() - 1);
        assertSame(last.expression(), originOf(projection, call).closure());

        SurfaceContextualIf branch = (SurfaceContextualIf) expressions.get(2);
        assertSame(branch.trueBranch(), originOf(projection, branch).closure());
        ContextualElseOrigin elseOrigin = projection.contextualElseOrigins().get(0);
        assertSame(branch, elseOrigin.owner());
        assertSame(branch.falseBranch(), elseOrigin.falseBranch());

        SurfaceContextualWhile loop = (SurfaceContextualWhile) expressions.get(3);
        assertSame(loop.body(), originOf(projection, loop).closure());

        for (int index : new int[] {4, 5}) {
            SurfaceContextualFor each = (SurfaceContextualFor) expressions.get(index);
            SurfaceClosure body = originOf(projection, each).closure();
            assertSame(each.body(), body);
            assertEquals(1, body.parameters().size());
            assertEquals("i", body.parameters().get(0).name());
            assertTrue(body.parameters().get(0).span().endOffset() <= body.span().startOffset(),
                    "the binder keeps its header span");
        }

        SurfaceContextualUntil until = (SurfaceContextualUntil) expressions.get(6);
        assertEquals(1, projection.contextualUntilOrigins().size());
        assertSame(until, projection.contextualUntilOrigins().get(0).owner());
        assertSame(until.body(), projection.contextualUntilOrigins().get(0).body());
        assertEquals(until.untilSpan(), projection.contextualUntilOrigins().get(0).untilSpan());
    }

    // Lexical recovery ------------------------------------------------------------------------

    @Test
    void recoveringLexerPartitionsMalformedSourceLosslessly() {
        String text = "/*" + WIDE + "*/ " + WIDE + " a\n'x\nb 'c";
        List<List<String>> observed = entered(() -> {
            ProtosObjectValue result = lex(text, true);
            List<String> pieces = new ArrayList<>();
            StringBuilder rebuilt = new StringBuilder();
            for (Object piece : items(slot(result, "pieces"))) {
                pieces.add(text(piece, "kind") + " " + slot(piece, "start") + " " + slot(piece, "end"));
                rebuilt.append(text(piece, "rawText"));
            }
            List<String> diagnostics = new ArrayList<>();
            for (Object diagnostic : items(slot(result, "diagnostics"))) {
                diagnostics.add(text(diagnostic, "code") + " " + slot(diagnostic, "start") + " "
                        + slot(diagnostic, "end"));
            }
            return List.of(pieces, diagnostics, List.of(rebuilt.toString()));
        });
        assertEquals(List.of(
                "BLOCK_COMMENT 0 5", "HORIZONTAL_WHITESPACE 5 6", "ERROR 6 7",
                "HORIZONTAL_WHITESPACE 7 8", "IDENTIFIER 8 9", "NEWLINE 9 10", "ERROR 10 12",
                "NEWLINE 12 13", "IDENTIFIER 13 14", "HORIZONTAL_WHITESPACE 14 15", "ERROR 15 17",
                "EOF 17 17"), observed.get(0));
        assertEquals(List.of(
                "UNEXPECTED_SCALAR 6 7", "STRING_NEWLINE 10 12", "UNTERMINATED_STRING 15 17"),
                observed.get(1));
        assertEquals(text, observed.get(2).get(0));
        int[] utf16 = ProtosGuestSurfaceProjection.utf16Offsets(text);
        assertEquals(new SourceSpan(7, 9), new SourceSpan(utf16[6], utf16[7]));
        assertEquals(WIDE, text.substring(utf16[6], utf16[7]));
        assertEquals("'x", text.substring(utf16[10], utf16[12]));
        assertEquals("'c", text.substring(utf16[15], utf16[17]));
        assertEquals(text.length(), utf16[17]);
    }

    // Failure containment ---------------------------------------------------------------------

    private static String rejection(Supplier<?> projection) {
        try {
            projection.get();
            return "accepted";
        } catch (ProtosGuestSurfaceProjection.MalformedRecordException rejected) {
            return "rejected";
        }
    }

    @Test
    void malformedProjectionInputIsRejected() {
        List<String> outcomes = entered(() -> {
            ProtosObjectValue result = (ProtosObjectValue) frontend.invokeEntered(
                    FRONTEND, "parseTooling", arguments("a; b", false, false));
            Object pieces = slot(result, "pieces");
            Object recovered = slot(lex("a " + WIDE, true), "pieces");
            return List.of(
                    rejection(() -> ProtosGuestSurfaceProjection.projectTooling(result, "a; c")),
                    rejection(() -> ProtosGuestSurfaceProjection.projectTooling(
                            strict("a; b", true), "a; b")),
                    rejection(() -> ProtosGuestSurfaceProjection.projectLexical(
                            slot(result, "facts"), "a; b")),
                    rejection(() -> ProtosGuestSurfaceProjection.projectLexical(
                            recovered, "a " + WIDE)),
                    rejection(() -> ProtosGuestSurfaceProjection.projectLexical(pieces, "a; bc")),
                    rejection(() -> ProtosGuestSurfaceProjection.projectLexical(pieces, "a;")),
                    rejection(() -> ProtosGuestSurfaceProjection.projectLexical(pieces, "a; b")));
        });
        assertEquals(List.of(
                "rejected", "rejected", "rejected", "rejected", "rejected", "rejected", "accepted"),
                outcomes);
    }

    @Test
    void factReferencesMustBelongToTheProjectedTree() {
        List<String> outcomes = entered(() -> {
            String sequenceSource = "a; b";
            ProtosObjectValue sequence = tooling(sequenceSource);

            String validSequence = rejection(() ->
                    ProtosGuestSurfaceProjection.projectTooling(
                            sequence, sequenceSource));

            Object foreignRoot = slot(
                    strict(sequenceSource, false), "root");
            Object foreignExpression = items(
                    slot(foreignRoot, "expressions")).get(0);

            ProtosObjectValue separator = (ProtosObjectValue) items(
                    slot(slot(sequence, "facts"),
                            "sequenceSeparators")).get(0);

            separator.assignLocalSlot("preceding", foreignExpression);

            String foreignReference = rejection(() ->
                    ProtosGuestSurfaceProjection.projectTooling(
                            sequence, sequenceSource));

            String trailingSource = "f() { a }\nb";
            ProtosObjectValue trailing = tooling(trailingSource);

            String validTrailing = rejection(() ->
                    ProtosGuestSurfaceProjection.projectTooling(
                            trailing, trailingSource));

            Object incompatibleOwner = items(
                    slot(slot(trailing, "root"), "expressions")).get(1);

            ProtosObjectValue origin = (ProtosObjectValue) items(
                    slot(slot(trailing, "facts"),
                            "trailingClosureOrigins")).get(0);

            origin.assignLocalSlot("owner", incompatibleOwner);

            String incompatibleReference = rejection(() ->
                    ProtosGuestSurfaceProjection.projectTooling(
                            trailing, trailingSource));

            return List.of(
                    validSequence,
                    foreignReference,
                    validTrailing,
                    incompatibleReference);
        });

        assertEquals(
                List.of("accepted", "rejected", "accepted", "rejected"),
                outcomes);
    }

    @Test
    void sourceFailuresYieldNoToolingResultAndKeepTheOwnerUsable() {
        ParseError syntax = assertThrows(ParseError.class, () -> projectedTooling("f("));
        assertTrue(syntax.isUnexpectedEndOfSource());
        assertThrows(ParseError.class, () -> projectedTooling("a b"));
        LexicalError lexical =
                assertThrows(LexicalError.class, () -> projectedTooling(WIDE + " a"));
        assertEquals(0, lexical.offset().orElse(-1));
        assertTrue(frontend().isReady(), frontend().failure());
        assertMatchesOracle("a; b");
    }

    // CoreRoot written-tree compatibility -----------------------------------------------------

    static final String CORE_FIXTURE = """
            Account: {
                balance: 0
                limit: 1_000
                deposit: (amount, note: 'x') => {
                    balance = balance + amount
                    log(note, level: 1) { it }
                    this
                }
            }
            """;

    /**
     * Compares the standard Object source {@code first} with the selected source {@code second}
     * through the private {@code Frontend.sameObjectSource} operation the compiler invokes; a
     * source failure propagates from that operation before any comparison answer exists.
     */
    private String compareWritten(String first, String second) {
        return entered(() -> {
            Object answer;
            try {
                answer = frontend.invokeEntered(FRONTEND, "sameObjectSource",
                        List.of(new ProtosStringValue(first), new ProtosStringValue(second)));
            } catch (ProtosSignalException failure) {
                Object family = failure.error().parent().orElse(null);
                boolean syntax = family == slot(frontend.parserModule(), "ParseError");
                return (syntax ? "SYNTAX " : "FAILED ") + text(failure.error(), "code");
            }
            if (!(answer instanceof Boolean same)) {
                throw new AssertionError("sameObjectSource answered no Boolean: " + answer);
            }
            return same ? "COMPATIBLE" : "INCOMPATIBLE";
        });
    }

    private String variant(String from, String to) {
        assertTrue(CORE_FIXTURE.contains(from), from);
        return CORE_FIXTURE.replace(from, to);
    }

    @Test
    void identicalAndRelaidObjectTreesAreCompatible() {
        assertEquals("COMPATIBLE", compareWritten(CORE_FIXTURE, CORE_FIXTURE));
        String relaid = """
                // The account prototype.
                Account: { balance: 0; limit: 1_000
                    /* deposit */ deposit: (amount,
                            note: 'x') => { balance = balance + amount; log(note, level: 1) { it }; this }
                }
                """;
        assertEquals("COMPATIBLE", compareWritten(CORE_FIXTURE, relaid));
    }

    @Test
    void changedObjectTreesAreIncompatible() {
        List<String> variants = List.of(
                variant("balance + amount", "balance - amount"),
                variant("limit: 1_000", "maximum: 1_000"),
                variant("(amount, note", "(value, note"),
                variant("note: 'x'", "note: 'y'"),
                variant("log(note, level: 1)", "log(note, 1)"),
                variant("log(note, level: 1)", "log(...note, level: 1)"),
                variant("log(note, level: 1) { it }", "log(note, level: 1, { it })"),
                variant("1_000", "1000"),
                variant("balance = balance + amount\n        log(note, level: 1) { it }",
                        "log(note, level: 1) { it }\n        balance = balance + amount"));
        for (String changed : variants) {
            assertEquals("INCOMPATIBLE", compareWritten(CORE_FIXTURE, changed), changed);
        }
    }

    @Test
    void malformedObjectSourceFailsBeforeComparison() {
        assertTrue(compareWritten(CORE_FIXTURE, variant("this\n", "this +\n    }\n")).startsWith("SYNTAX "));
        assertTrue(compareWritten(variant("limit: 1_000", "limit: 1__000"), CORE_FIXTURE)
                .startsWith("FAILED "));
        // Identical characters never bypass strict recognition of the standard source.
        String malformed = variant("this\n", "this +\n    }\n");
        assertTrue(compareWritten(malformed, malformed).startsWith("SYNTAX "));
        String lexical = variant("limit: 1_000", "limit: 1__000");
        assertTrue(compareWritten(lexical, lexical).startsWith("FAILED "));
    }

    // Private host diagnostics ------------------------------------------------------------------

    /** A valid String holding a supplementary scalar, so scalar and UTF-16 positions differ. */
    static final String WIDE_PREFIX = "w: '" + WIDE + "'\n";

    static List<String> lexicalDiagnosticCases() {
        List<String> bodies = List.of(
                "12__34",
                "12_",
                "1.2__3",
                "1e2__3",
                "0x1_G",
                "0xG",
                "0x1G",
                "0b102",
                "0x1.2",
                "2e+",
                "2e_3",
                "12name",
                "'a\\qb'",
                "\"\"\"\n    a\\q\n    \"\"\"",
                "'abc\\",
                "'\\u{12G}'",
                "'\\u{110000}'",
                "'\\u{D800}'",
                "'\\u0041'",
                "'\\u{0000041}'",
                "'a\nb'",
                "'abc",
                "\"\"\"abc",
                "a ~~> b",
                "/* open",
                "a\u00A0b",
                "a\u2028b",
                "cafe\u0301",
                WIDE,
                "\"\"\"\n x\n  \"\"\"");
        List<String> cases = new ArrayList<>(bodies);
        for (String body : bodies) {
            cases.add(WIDE_PREFIX + body);
        }
        return cases;
    }

    /** The first failure of the temporary Java oracle lexer for {@code text}. */
    private static LexicalError oracleLexical(String text) {
        return assertThrows(LexicalError.class, () -> new HandwrittenLexerOracle(text).tokenize(), text);
    }

    /** Strict private lexing with host diagnostics, translated while the compiler is entered. */
    private RuntimeException privateLexical(String text) {
        long scalars = text.codePointCount(0, text.length());
        return entered(() -> {
            try {
                frontend.invokeEntered(FRONTEND, "lexSource",
                        List.of(new ProtosStringValue(text), false, scalars, scalars + 1, true));
            } catch (ProtosSignalException signal) {
                return frontend.translate(signal, text);
            }
            return null;
        });
    }

    /**
     * Characterizes, against the temporary former recognizer, how host admission of malformed
     * UTF-16 differs from it: host admission rejects the first unpaired surrogate before any guest
     * recognition, wherever it occurs, while the former recognizer accepted one inside a comment,
     * reported its own message inside a literal or at top level, and reported an earlier lexical
     * failure first. No case substitutes a replacement character.
     */
    @Test
    void hostUtf16AdmissionDiffersFromTheFormerRecognizerOnlyAsCharacterized() {
        String admission = "Source contains an unpaired UTF-16 surrogate at UTF-16 source offset ";
        // Comments: accepted by the former recognizer, rejected by host admission.
        for (String text : List.of("x // \uD800", "x /* \uDC00 */", "/* \uD800\uD800 */ y")) {
            new HandwrittenLexerOracle(text).tokenize();
            int unpaired = 0;
            while (!Character.isSurrogate(text.charAt(unpaired))) {
                unpaired++;
            }
            int offset = unpaired;
            LexicalError host = assertThrows(LexicalError.class, () -> frontend().recognize(text), text);
            assertEquals(offset, host.offset().orElse(-1), text);
            assertEquals(admission + offset, host.getMessage(), text);
        }
        // Literals and top level: both reject at the same offset with different descriptions.
        for (String text : List.of("'\uDC00'", "\"a\uD800\"", "\"\"\"\n  \uD800\n  \"\"\"", "a + \uD800")) {
            LexicalError former = oracleLexical(text);
            LexicalError host = assertThrows(LexicalError.class, () -> frontend().recognize(text), text);
            assertEquals(former.offset(), host.offset(), text);
            assertEquals(admission + host.offset().orElseThrow(), host.getMessage(), text);
            assertFalse(former.getMessage().startsWith(admission), text);
        }
        // Precedence: an earlier lexical failure is reported first only by the former recognizer.
        String earlier = "12__34 \uD800";
        assertEquals(2, oracleLexical(earlier).offset().orElse(-1));
        LexicalError host = assertThrows(LexicalError.class, () -> frontend().recognize(earlier));
        assertEquals(7, host.offset().orElse(-1));
        assertTrue(frontend().isReady(), frontend().failure());
    }

    @ParameterizedTest
    @MethodSource("lexicalDiagnosticCases")
    void privateLexicalDiagnosticsMatchTheOracle(String text) {
        LexicalError expected = oracleLexical(text);
        RuntimeException lexed = privateLexical(text);
        assertTrue(lexed instanceof LexicalError, text + " -> " + lexed);
        LexicalError actual = (LexicalError) lexed;
        assertEquals(expected.offset(), actual.offset(), text);
        assertEquals(expected.getMessage(), actual.getMessage(), text);
        LexicalError parsed =
                assertThrows(LexicalError.class, () -> projectedTooling(text), text);
        assertEquals(expected.offset(), parsed.offset(), text);
        assertEquals(expected.getMessage(), parsed.getMessage(), text);
        assertTrue(frontend().isReady(), frontend().failure());
    }

    @Test
    void privateSyntaxDiagnosticsNameTheActualToken() {
        for (String prefix : List.of("", WIDE_PREFIX)) {
            String rparen = prefix + "1 + )";
            ParseError expected = assertThrows(ParseError.class, () -> new HandwrittenParserOracle(rparen).parseProgram());
            ParseError actual = assertThrows(ParseError.class, () -> projectedTooling(rparen));
            assertTrue(actual.getMessage().contains("RPAREN"), actual.getMessage());
            assertEquals(expected.span(), actual.span(), rparen);
            assertFalse(actual.isUnexpectedEndOfSource());

            String incomplete = prefix + "f(1, ";
            ParseError expectedEof =
                    assertThrows(ParseError.class, () -> new HandwrittenParserOracle(incomplete).parseProgram());
            ParseError eof = assertThrows(ParseError.class, () -> projectedTooling(incomplete));
            assertTrue(eof.getMessage().contains("EOF"), eof.getMessage());
            assertEquals(expectedEof.span(), eof.span(), incomplete);
            assertTrue(eof.isUnexpectedEndOfSource());
            assertEquals(expectedEof.isUnexpectedEndOfSource(), eof.isUnexpectedEndOfSource());
        }
        ParseError expected = assertThrows(ParseError.class, () -> projectedTooling("(a b"));
        assertTrue(expected.getMessage().contains("but found IDENTIFIER"), expected.getMessage());
        assertTrue(frontend().isReady(), frontend().failure());
        assertMatchesOracle("a; b");
    }

    /** The own slot names of the public failure signalled by {@code action}. */
    private Set<String> publicFailureSlots(Supplier<Object> action) {
        return entered(() -> {
            try {
                action.get();
            } catch (ProtosSignalException signal) {
                return Set.copyOf(signal.error().localSlotsSnapshot().keySet());
            }
            throw new AssertionError("public operation did not fail");
        });
    }

    @Test
    void publicDiagnosticsKeepTheirExactShape() {
        Set<String> publicFields = Set.of("code", "start", "end");
        for (String text : List.of("12__34", "'\\q'", "a ~~> b", WIDE_PREFIX + "0x1G")) {
            assertEquals(publicFields, publicFailureSlots(() -> lex(text, false)), text);
            long scalars = text.codePointCount(0, text.length());
            long bound = 4 * scalars + 8;
            assertEquals(publicFields, publicFailureSlots(() -> frontend.invokeEntered(
                    ProtosCompilerFrontend.PARSER, "parse",
                    List.of(new ProtosStringValue(text), false, scalars, scalars + 1, bound, bound))),
                    text);
        }
        for (String text : List.of("1 + )", "f(1, ", "(a, a) => a")) {
            long scalars = text.codePointCount(0, text.length());
            long bound = 4 * scalars + 8;
            assertEquals(publicFields, publicFailureSlots(() -> frontend.invokeEntered(
                    ProtosCompilerFrontend.PARSER, "parse",
                    List.of(new ProtosStringValue(text), false, scalars, scalars + 1, bound, bound))),
                    text);
            assertEquals(publicFields, publicFailureSlots(() -> strict(text, false)), text);
        }
        List<Set<String>> recovered = entered(() -> {
            List<Set<String>> shapes = new ArrayList<>();
            for (Object diagnostic : items(slot(lex("12__34 '\\q' a ~~> b /* x", true), "diagnostics"))) {
                shapes.add(Set.copyOf(((ProtosObjectValue) diagnostic).localSlotsSnapshot().keySet()));
            }
            return shapes;
        });
        assertEquals(4, recovered.size());
        for (Set<String> shape : recovered) {
            assertEquals(publicFields, shape);
        }
    }

    // Generated inventory ------------------------------------------------------------------------

    @Test
    void generatedManifestDigestMatchesThePackagedInventory() throws IOException {
        byte[] inventory = Files.readAllBytes(frontend().trustedRoot().resolve(ProtosCompilerFrontend.MANIFEST));
        assertEquals(GeneratedFrontendSeed.MANIFEST_SHA256, ProtosCompilerFrontend.sha256(inventory));
        List<String> identities = new ArrayList<>();
        StringBuilder canonical = new StringBuilder();
        for (GeneratedFrontendSeed.Entry entry : GeneratedFrontendSeed.entries()) {
            identities.add(entry.identity());
            canonical.append(entry.identity()).append('\n');
        }
        assertEquals(frontend().manifest(), identities);
        assertEquals(GeneratedFrontendSeed.MANIFEST_SHA256,
                ProtosCompilerFrontend.sha256(canonical.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(70, identities.size());
        assertTrue(identities.contains("protos/lib/source/internal/Frontend.protos"));
        assertTrue(identities.contains("protos/lib/source/internal/WrittenTreeComparison.protos"));
    }
}
