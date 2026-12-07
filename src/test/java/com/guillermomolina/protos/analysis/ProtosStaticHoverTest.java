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

package com.guillermomolina.protos.analysis;

import com.guillermomolina.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.analysis.ProtosStaticHoverResult.Kind;
import com.guillermomolina.protos.analysis.ProtosStaticHoverResult.Section;
import com.guillermomolina.protos.source.SourceSpan;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProtosStaticHoverTest {

    private final ProtosStaticAnalysisCore core = ProtosTestFrontend.analysis();

    @Test
    void provenClosureParameterReferenceIsLabeledProvenBinding() {
        String source = "f: (value) => {\n  value\n}";
        int reference = source.lastIndexOf("value");

        ProtosStaticHoverResult result = hover(source, reference + 2).orElseThrow();

        assertEquals(span(reference, "value"), result.span());
        assertEquals(
                List.of(new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: value"))),
                result.sections());
    }

    @Test
    void provenDefaultedAndRestParametersKeepDeclarationSyntaxSeparate() {
        String defaulted = "f: (first, second: 2) => second";
        ProtosStaticHoverResult defaultedResult =
                hover(defaulted, defaulted.lastIndexOf("second")).orElseThrow();
        assertEquals(
                List.of(
                        new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: second")),
                        new Section(Kind.SYNTAX, List.of("Default value present"))),
                defaultedResult.sections());

        String rest = "f: (...items) => items";
        ProtosStaticHoverResult restResult =
                hover(rest, rest.lastIndexOf("items")).orElseThrow();
        assertEquals(
                List.of(
                        new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: items")),
                        new Section(Kind.SYNTAX, List.of("Rest parameter"))),
                restResult.sections());
    }

    @Test
    void contextualForBinderOutsideTheClosureSpanHasHoverFacts() {
        String source = "for(item in items) { item }";
        int declaration = source.indexOf("item");

        ProtosStaticHoverResult declared = hover(source, declaration + 1).orElseThrow();
        assertEquals(span(declaration, "item"), declared.span());
        assertEquals(
                syntax(
                        "Closure parameter declaration: item",
                        "Closure parameters: (item)"),
                declared.sections());

        int reference = source.lastIndexOf("item");
        ProtosStaticHoverResult proven = hover(source, reference).orElseThrow();
        assertEquals(span(reference, "item"), proven.span());
        assertEquals(
                List.of(new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: item"))),
                proven.sections());

        String numeric = "for(i, 0, 3) { i }";
        ProtosStaticHoverResult numericDeclared =
                hover(numeric, numeric.indexOf("i")).orElseThrow();
        assertEquals(span(numeric.indexOf("i"), "i"), numericDeclared.span());
        assertTrue(hover(numeric, numeric.indexOf("for")).isEmpty());
        assertTrue(hover(source, source.indexOf(" in ") + 1).isEmpty());
    }

    @Test
    void parameterDeclarationsPublishOnlyTheExactIdentifierSpan() {
        String source = "f: (first, second: 2, ...rest) => { first }";

        int first = source.indexOf("first");
        ProtosStaticHoverResult plain = hover(source, first).orElseThrow();
        assertEquals(span(first, "first"), plain.span());
        assertEquals(
                syntax(
                        "Closure parameter declaration: first",
                        "Closure parameters: (first, second: <default>, ...rest)"),
                plain.sections());

        int second = source.indexOf("second");
        ProtosStaticHoverResult defaulted = hover(source, second + 5).orElseThrow();
        assertEquals(span(second, "second"), defaulted.span());
        assertEquals(
                syntax(
                        "Closure parameter declaration: second",
                        "Default value present",
                        "Closure parameters: (first, second: <default>, ...rest)"),
                defaulted.sections());

        int rest = source.indexOf("rest");
        ProtosStaticHoverResult restResult = hover(source, rest).orElseThrow();
        assertEquals(span(rest, "rest"), restResult.span());
        assertEquals(
                syntax(
                        "Closure parameter declaration: rest",
                        "Rest parameter",
                        "Closure parameters: (first, second: <default>, ...rest)"),
                restResult.sections());

        // Neither the default expression operator nor the rest spread is the name.
        assertTrue(hover(source, source.indexOf("= 2")).isEmpty());
        assertTrue(hover(source, source.indexOf("...")).isEmpty());

        String bare = "f: value => value";
        ProtosStaticHoverResult bareResult = hover(bare, bare.indexOf("value")).orElseThrow();
        assertEquals(span(bare.indexOf("value"), "value"), bareResult.span());
        assertEquals(
                syntax("Closure parameter declaration: value", "Closure parameters: (value)"),
                bareResult.sections());
    }

    @Test
    void closureFirstTokenDescribesShapeWithoutClaimingCallers() {
        String source = "f: (first, second: 2, ...rest) => { first }\nf(1)";
        int open = source.indexOf('(');
        ProtosStaticHoverResult closure = hover(source, open).orElseThrow();
        assertEquals(new SourceSpan(open, open + 1), closure.span());
        assertEquals(
                syntax(
                        "Closure",
                        "Parameters: (first, second: <default>, ...rest)",
                        "Body form: braced"),
                closure.sections());

        // Syntax of the Closure is not a proof that 'f' or 'f(1)' resolves to it.
        assertTrue(hover(source, source.lastIndexOf("f(1)")).isEmpty());
        assertTrue(hover(source, source.indexOf("f:")).isEmpty());

        String parameterless = "g: () => 1";
        assertEquals(
                syntax("Closure", "Parameters: none", "Body form: expression"),
                hover(parameterless, parameterless.indexOf('(')).orElseThrow().sections());

        String trailing = "run() {\n  1\n}";
        int brace = trailing.indexOf('{');
        ProtosStaticHoverResult trailingResult = hover(trailing, brace).orElseThrow();
        assertEquals(new SourceSpan(brace, brace + 1), trailingResult.span());
        assertEquals(
                syntax("Closure", "Parameters: none", "Body form: braced"),
                trailingResult.sections());
    }

    @Test
    void literalsPublishOnlyTheirSyntacticCategory() {
        List<List<String>> cases = List.of(
                List.of("x: 12.5", "12.5", "Number literal"),
                List.of("x: 'text'", "'text'", "String literal"),
                List.of("x: \"text\"", "\"text\"", "String literal"),
                List.of("x: true", "true", "Literal: true"),
                List.of("x: false", "false", "Literal: false"),
                List.of("x: null", "null", "Literal: null"));
        for (List<String> literal : cases) {
            String source = literal.get(0);
            String token = literal.get(1);
            int start = source.indexOf(token);
            ProtosStaticHoverResult result =
                    hover(source, start + token.length() - 1).orElseThrow();

            assertEquals(span(start, token), result.span(), source);
            assertEquals(syntax(literal.get(2)), result.sections(), source);
        }
    }

    @Test
    void sameNamedParametersOfIndependentClosuresProveTheirOwnDeclaration() {
        String source = "a: (value) => value\nb: (value, other) => value";
        int firstReference = source.indexOf("value", source.indexOf("=>"));
        int secondReference = source.lastIndexOf("value");

        assertEquals(span(firstReference, "value"), hover(source, firstReference).orElseThrow().span());
        assertEquals(span(secondReference, "value"), hover(source, secondReference).orElseThrow().span());

        // Hover reuses D110 exactly; each reference proves its own declaration.
        assertEquals(
                span(source.indexOf("value"), "value"),
                core.definition(snapshot(source), firstReference).orElseThrow().targets().get(0).span());
        assertEquals(
                span(source.indexOf("value", source.indexOf("b:")), "value"),
                core.definition(snapshot(source), secondReference).orElseThrow().targets().get(0).span());
    }

    @Test
    void opaqueInvocationNestedCaptureAndDynamicMembersAreNotProven() {
        String invocation = "f: (value) => {\n  sink(value)\n  value\n}";
        assertProven(hover(invocation, invocation.indexOf("value", invocation.indexOf("sink"))));
        assertTrue(hover(invocation, invocation.lastIndexOf("value")).isEmpty());
        assertTrue(hover(invocation, invocation.indexOf("sink")).isEmpty());

        String nested = "f: (outer) => {\n  nested: (inner) => {\n    outer\n    inner\n  }\n}";
        assertTrue(hover(nested, nested.lastIndexOf("outer")).isEmpty());
        assertProven(hover(nested, nested.lastIndexOf("inner")));

        String member = "f: (value) => value.name\nobject.slot";
        assertProven(hover(member, member.indexOf("value", member.indexOf("=>"))));
        assertTrue(hover(member, member.indexOf("name")).isEmpty());
        assertTrue(hover(member, member.indexOf("object")).isEmpty());
        assertTrue(hover(member, member.indexOf("slot")).isEmpty());
    }

    @Test
    void contextualIfExposesConditionAndBothBranchesWithoutAKeywordBinding() {
        String source = "f: (n) => {\n  if(n) { (k) => k } else { (j) => j }\n}";
        int header = source.indexOf("if(");
        int condition = source.indexOf("n", header);
        int trueBrace = source.indexOf('{', header);
        int falseBrace = source.indexOf('{', source.indexOf("else"));
        int trueReference = source.indexOf("k", source.indexOf("=>", header));
        int falseReference = source.lastIndexOf("j");

        assertTrue(hover(source, header).isEmpty());
        assertTrue(hover(source, source.indexOf("else")).isEmpty());
        assertProven(hover(source, condition));
        assertEquals(
                syntax("Closure", "Parameters: none", "Body form: braced"),
                hover(source, trueBrace).orElseThrow().sections());
        assertEquals(
                syntax("Closure", "Parameters: none", "Body form: braced"),
                hover(source, falseBrace).orElseThrow().sections());
        assertEquals(span(trueReference, "k"), hover(source, trueReference).orElseThrow().span());
        assertEquals(span(falseReference, "j"), hover(source, falseReference).orElseThrow().span());
    }

    @Test
    void i176ContextualMatchExposesSubjectAndOriginalEntriesWithoutAKeywordBinding() {
        String source =
                "f: (n) => {\n  match(n) {\n    1: 2\n    [Capture]: (k) => k\n  }\n}";
        int header = source.indexOf("match(");
        int subject = source.indexOf("n", header);
        int literal = source.indexOf("2", header);
        int parameter = source.indexOf("k", source.indexOf("[Capture]"));
        int reference = source.lastIndexOf("k");

        assertTrue(hover(source, header).isEmpty());
        assertProven(hover(source, subject));
        assertEquals(
                syntax("Number literal"),
                hover(source, literal).orElseThrow().sections());
        assertEquals(
                span(parameter, "k"),
                hover(source, parameter).orElseThrow().span());
        assertEquals(span(reference, "k"), hover(source, reference).orElseThrow().span());
    }

    @Test
    void contextualUntilExposesBodyAndConditionWithoutAKeywordBinding() {
        String source = "f: (n) => {\n  { (k) => k } until(((j) => j)(n))\n}";
        int bodyBrace = source.indexOf('{', source.indexOf("=>") + 4);
        int keyword = source.indexOf("until");
        int bodyReference = source.indexOf("k", source.indexOf("=>", bodyBrace));
        int conditionReference = source.lastIndexOf("j");

        assertTrue(hover(source, keyword).isEmpty());
        assertEquals(
                syntax("Closure", "Parameters: none", "Body form: braced"),
                hover(source, bodyBrace).orElseThrow().sections());
        assertEquals(span(bodyReference, "k"), hover(source, bodyReference).orElseThrow().span());
        assertEquals(
                span(conditionReference, "j"),
                hover(source, conditionReference).orElseThrow().span());
    }

    @Test
    void invalidSourceOffsetsAndUninformativePositionsReturnEmpty() {
        assertTrue(hover("f: (value) => {", 4).isEmpty());

        String source = "f: (value) => value\n";
        assertTrue(hover(source, -1).isEmpty());
        assertTrue(hover(source, source.length()).isEmpty());
        assertTrue(hover(source, source.indexOf(':')).isEmpty());
        assertTrue(hover(source, source.indexOf("=>")).isEmpty());
        assertTrue(hover(source, source.indexOf(' ')).isEmpty());
    }

    @Test
    void sessionResultRetainsExactSnapshotFreshness() {
        ProtosStaticAnalysisSession session = new ProtosStaticAnalysisSession(ProtosTestFrontend.analysis());
        session.openWorkspace("workspace");
        String source = "x: 1";
        session.putDocument("workspace", new ProtosDocumentSnapshot("doc", 1L, source));

        ProtosStaticHoverResult result =
                session.hoverCurrent("workspace", "doc", source.indexOf('1')).orElseThrow();
        assertTrue(session.isCurrent("workspace", result));

        session.putDocument("workspace", new ProtosDocumentSnapshot("doc", 2L, "x: 'one'"));
        assertFalse(session.isCurrent("workspace", result));

        session.closeDocument("workspace", "doc");
        assertFalse(session.isCurrent("workspace", result));
        assertTrue(session.hoverCurrent("workspace", "doc", 3).isEmpty());
    }

    @Test
    void provenOrdinarySlotIsNeverDescribedAsAClosureParameter() {
        String source = "mensaje: \"Hola\"\nmensaje";
        int reference = source.lastIndexOf("mensaje");

        // Definition proves the slot origin, but hover describes only parameters.
        assertTrue(core.definition(snapshot(source), reference).isPresent());
        Optional<ProtosStaticHoverResult> result = hover(source, reference);
        assertTrue(result.isEmpty()
                || result.get().sections().stream()
                        .flatMap(section -> section.facts().stream())
                        .noneMatch(fact -> fact.startsWith("Closure parameter")));
    }

    @Test
    void capturedOuterParameterProvenByImmediateInvocationIsLabeledProvenBinding() {
        String source = "f: (exterior) => {\n  (() => exterior)()\n}";
        int reference = source.lastIndexOf("exterior");

        ProtosStaticHoverResult result = hover(source, reference).orElseThrow();

        assertEquals(span(reference, "exterior"), result.span());
        assertEquals(
                List.of(new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: exterior"))),
                result.sections());
    }

    @Test
    void capturedOuterSlotIsNeverDescribedAsAClosureParameter() {
        String source = "x: 1\n(() => x)()\n";
        int reference = source.lastIndexOf("x");

        // Definition proves the captured slot origin; hover still describes
        // only parameters and must not call a `:` slot a Closure parameter.
        assertEquals(
                new SourceSpan(0, 1),
                core.definition(snapshot(source), reference).orElseThrow().targets().get(0).span());
        Optional<ProtosStaticHoverResult> result = hover(source, reference);
        assertTrue(result.isEmpty()
                || result.get().sections().stream()
                        .flatMap(section -> section.facts().stream())
                        .noneMatch(fact -> fact.startsWith("Closure parameter")));
    }

    @Test
    void identifierOnlyDefinitionTargetsKeepParameterModifiersInHover() {
        String defaulted = "f: (first, second: 2) => second";
        int defaultedRead = defaulted.lastIndexOf("second");
        assertEquals(
                span(defaulted.indexOf("second"), "second"),
                core.definition(snapshot(defaulted), defaultedRead)
                        .orElseThrow().targets().get(0).span());
        assertEquals(
                List.of(
                        new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: second")),
                        new Section(Kind.SYNTAX, List.of("Default value present"))),
                hover(defaulted, defaultedRead).orElseThrow().sections());

        String rest = "f: (...items) => items";
        int restRead = rest.lastIndexOf("items");
        assertEquals(
                span(rest.indexOf("items"), "items"),
                core.definition(snapshot(rest), restRead).orElseThrow().targets().get(0).span());
        assertEquals(
                List.of(
                        new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: items")),
                        new Section(Kind.SYNTAX, List.of("Rest parameter"))),
                hover(rest, restRead).orElseThrow().sections());
    }

    @Test
    void lexicalNavigationCandidatesAreNotPresentedAsProvenBindings() {
        // Definition navigates both captures lexically; hover keeps the exact
        // proof and so publishes no binding for either read.
        String source = "x: 1\nf: (exterior) => {\n  ejecutar(() => exterior + x)\n}\n";
        int parameterRead = source.lastIndexOf("exterior");
        int slotRead = source.lastIndexOf("x");
        assertEquals(
                span(source.indexOf("exterior"), "exterior"),
                core.definition(snapshot(source), parameterRead)
                        .orElseThrow().targets().get(0).span());
        assertEquals(
                new SourceSpan(0, 1),
                core.definition(snapshot(source), slotRead).orElseThrow().targets().get(0).span());
        assertNoProvenBinding(hover(source, parameterRead));
        assertNoProvenBinding(hover(source, slotRead));

        // The parameter declaration itself keeps its exact identifier span and
        // classification, and an inner parameter is still only its own.
        String shadow = "f: (valor) => {\n  ejecutar((valor) => valor)\n}\n";
        int innerRead = shadow.lastIndexOf("valor");
        int innerDeclaration = shadow.indexOf("valor", shadow.indexOf("ejecutar"));
        assertEquals(
                span(innerDeclaration, "valor"),
                core.definition(snapshot(shadow), innerRead).orElseThrow().targets().get(0).span());
        assertEquals(
                List.of(new Section(Kind.PROVEN_BINDING, List.of("Closure parameter: valor"))),
                hover(shadow, innerRead).orElseThrow().sections());
    }

    @Test
    void i176ContextualMatchHoverMatchesExplicitExpansion() {
        for (String[] pair : I176_PAIRS) {
            for (String name : List.of(pair[2], pair[3])) {
                List<Integer> contextual = i176Occurrences(pair[0], name);
                List<Integer> explicit = i176Occurrences(pair[1], name);
                assertEquals(explicit.size(), contextual.size(), name);
                for (int index = 0; index < contextual.size(); index++) {
                    assertEquals(
                            hoverLabel(pair[1], explicit.get(index)),
                            hoverLabel(pair[0], contextual.get(index)),
                            name + "#" + index + " in\n" + pair[0]);
                }
            }
        }
    }

    @Test
    void i176ContextualMatchHoverExposesNoSyntheticTokens() {
        String source = I176_PAIRS.get(0)[0];
        assertTrue(hover(source, source.indexOf("match(")).isEmpty());
        assertTrue(hover(source, source.indexOf("1: {") + 1).isEmpty());
    }

    private String hoverLabel(String source, int offset) {
        return hover(source, offset)
                .map(result -> i176OccurrenceLabel(source, result.span()) + " " + result.sections())
                .orElse("none");
    }

    private static final List<String[]> I176_PAIRS = List.of(
            new String[] {
                "f: (outer) => {\n    match(1) {\n        1: {\n            inner: 10\n"
                        + "            copy: inner\n            captured: outer\n        }\n    }\n}",
                "f: (outer) => {\n    1.caseOf(%{\n        1: () => ({\n            inner: 10\n"
                        + "            copy: inner\n            captured: outer\n        })\n    })\n}",
                "inner", "outer"},
            new String[] {
                "f: (outer) => {\n    match(1) {\n        1: {\n            run: (param) => "
                        + "match(param) {\n                Any: param + outer\n            }\n"
                        + "        }\n    }\n}",
                "f: (outer) => {\n    1.caseOf(%{\n        1: () => ({\n            run: (param) => "
                        + "param.caseOf(%{\n                Any: () => param + outer\n            })\n"
                        + "        })\n    })\n}",
                "param", "outer"},
            new String[] {
                "f: (value) => {\n    match(value) {\n        0: (local: 1) + local\n"
                        + "        Any: (local: 2) + local\n    }\n    local\n}",
                "f: (value) => {\n    value.caseOf(%{\n        0: () => (local: 1) + local\n"
                        + "        Any: () => (local: 2) + local\n    })\n    local\n}",
                "local", "value"},
            new String[] {
                "f: (value) => {\n    match(value) {\n        [Capture]: ((item) => item)\n    }\n}",
                "f: (value) => {\n    value.caseOf(%{\n        [Capture]: ((item) => item)\n    })\n}",
                "item", "value"});

    private static String i176OccurrenceLabel(String source, SourceSpan span) {
        String name = source.substring(span.startOffset(), span.endOffset());
        int count = 0;
        int index = source.indexOf(name);
        while (index >= 0 && index < span.startOffset()) {
            count++;
            index = source.indexOf(name, index + 1);
        }
        return name + "#" + count;
    }

    private static List<Integer> i176Occurrences(String source, String name) {
        List<Integer> offsets = new java.util.ArrayList<>();
        for (int index = source.indexOf(name); index >= 0; index = source.indexOf(name, index + 1)) {
            offsets.add(index);
        }
        return offsets;
    }

    private static void assertNoProvenBinding(Optional<ProtosStaticHoverResult> result) {
        assertTrue(result.isEmpty()
                || result.get().sections().stream()
                        .noneMatch(section -> section.kind() == Kind.PROVEN_BINDING));
    }

    private Optional<ProtosStaticHoverResult> hover(String source, int sourceOffset) {
        return core.hover(snapshot(source), sourceOffset);
    }

    private static ProtosDocumentSnapshot snapshot(String source) {
        return new ProtosDocumentSnapshot("test.protos", 1L, source);
    }

    private static void assertProven(Optional<ProtosStaticHoverResult> result) {
        assertTrue(result.isPresent());
        assertEquals(Kind.PROVEN_BINDING, result.get().sections().get(0).kind());
    }

    private static List<Section> syntax(String... facts) {
        return List.of(new Section(Kind.SYNTAX, List.of(facts)));
    }

    private static SourceSpan span(int start, String token) {
        return new SourceSpan(start, start + token.length());
    }
}
