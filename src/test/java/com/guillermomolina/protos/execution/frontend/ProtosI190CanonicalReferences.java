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

import com.guillermomolina.protos.semantic.ast.CanonicalAssign;
import com.guillermomolina.protos.semantic.ast.CanonicalCall;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalCompose;
import com.guillermomolina.protos.semantic.ast.CanonicalCreate;
import com.guillermomolina.protos.semantic.ast.CanonicalIntrinsic;
import com.guillermomolina.protos.semantic.ast.CanonicalLiteral;
import com.guillermomolina.protos.semantic.ast.CanonicalLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalMapConstruction;
import com.guillermomolina.protos.semantic.ast.CanonicalMember;
import com.guillermomolina.protos.semantic.ast.CanonicalNamedArgument;
import com.guillermomolina.protos.semantic.ast.CanonicalObject;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.guillermomolina.protos.semantic.ast.CanonicalReturn;
import com.guillermomolina.protos.semantic.ast.CanonicalSend;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.guillermomolina.protos.semantic.ast.CanonicalSpread;
import com.guillermomolina.protos.semantic.ast.CanonicalSuperSend;
import com.guillermomolina.protos.source.SourceSpan;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Inert typed transcription of the 25 canonical-parity observations captured before retirement.
 * Source and every canonical field (including error locations) are retained. No recognizer or
 * reflection is used. Authority: baseline.tsv SHA-256
 * 172327ff1241773d24eb9efe515336c8916e9e161e3b26988fa33c855f5b2e37.
 */
final class ProtosI190CanonicalReferences {
    static final int COUNT = 25;
    record Expected(String source, String status, Object canonical) {}

    private ProtosI190CanonicalReferences() {}

    static Expected at(int index) {
        return switch (index) {
            case 0 -> new Expected("",
                    "OK", new CanonicalSequence(List.of(), new SourceSpan(0, 0)));
            case 1 -> new Expected("   \t \r\n  ",
                    "OK", new CanonicalSequence(List.of(), new SourceSpan(9, 9)));
            case 2 -> new Expected("// line comment\n/* block\n comment */\nx",
                    "OK", new CanonicalSequence(List.of(new CanonicalLookup("x", new SourceSpan(37, 38))), new SourceSpan(37, 38)));
            case 3 -> new Expected("a\n\nb\r\nc\rd; e",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalLookup("a", new SourceSpan(0, 1)),
                    new CanonicalLookup("b", new SourceSpan(3, 4)),
                    new CanonicalLookup("c", new SourceSpan(6, 7)),
                    new CanonicalLookup("d", new SourceSpan(8, 9)),
                    new CanonicalLookup("e", new SourceSpan(11, 12))),
                new SourceSpan(0, 12)));
            case 4 -> new Expected("\u00e9t\u00e9: 1\n\ud801\udc37: '\ud83d\ude00'\ncaf\u00e9.\u65e5()",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalCreate(
                        Optional.empty(),
                        "\u00e9t\u00e9",
                        new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(5, 6)),
                        new SourceSpan(0, 6)),
                    new CanonicalCreate(
                        Optional.empty(),
                        "\ud801\udc37",
                        new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "\ud83d\ude00", new SourceSpan(11, 15)),
                        new SourceSpan(7, 15)),
                    new CanonicalSend(
                        new CanonicalLookup("caf\u00e9", new SourceSpan(16, 20)),
                        "\u65e5",
                        List.of(),
                        new SourceSpan(16, 24),
                        false)),
                new SourceSpan(0, 24)));
            case 5 -> new Expected("0x1F; 0b1010; 0o17; 1_000; 1.50; 2e3; 6.02e-23; 123456789012345678901234567890",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0x1F", new SourceSpan(0, 4)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0b1010", new SourceSpan(6, 12)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0o17", new SourceSpan(14, 18)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1_000", new SourceSpan(20, 25)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1.50", new SourceSpan(27, 31)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "2e3", new SourceSpan(33, 36)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "6.02e-23", new SourceSpan(38, 46)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "123456789012345678901234567890", new SourceSpan(48, 78))),
                new SourceSpan(0, 78)));
            case 6 -> new Expected("'a\\n\\t\\u{1F600}\\\\'; \"q\\\"\"; \"\"\"\n  triple\n    indented\n  \"\"\"",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "a\n\t\ud83d\ude00\\", new SourceSpan(0, 18)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "q\"", new SourceSpan(20, 25)),
                    new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "triple\n  indented", new SourceSpan(27, 58))),
                new SourceSpan(0, 58)));
            case 7 -> new Expected("p: { ...base; x: 1; y: 2 }\nq: animal { name: 'Rex' }\n{ ...a; ...b }",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalCreate(
                        Optional.empty(),
                        "p",
                        new CanonicalObject(
                            Optional.empty(),
                            new CanonicalSequence(
                                List.of(
                                    new CanonicalCompose(new CanonicalLookup("base", new SourceSpan(8, 12)), new SourceSpan(5, 12)),
                                    new CanonicalCreate(
                                        Optional.empty(),
                                        "x",
                                        new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(17, 18)),
                                        new SourceSpan(14, 18)),
                                    new CanonicalCreate(
                                        Optional.empty(),
                                        "y",
                                        new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "2", new SourceSpan(23, 24)),
                                        new SourceSpan(20, 24))),
                                new SourceSpan(3, 26)),
                            new SourceSpan(3, 26)),
                        new SourceSpan(0, 26)),
                    new CanonicalCreate(
                        Optional.empty(),
                        "q",
                        new CanonicalObject(
                            Optional.of(new CanonicalLookup("animal", new SourceSpan(30, 36))),
                            new CanonicalSequence(
                                List.of(
                                    new CanonicalCreate(
                                        Optional.empty(),
                                        "name",
                                        new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "Rex", new SourceSpan(45, 50)),
                                        new SourceSpan(39, 50))),
                                new SourceSpan(30, 52)),
                            new SourceSpan(30, 52)),
                        new SourceSpan(27, 52)),
                    new CanonicalObject(
                        Optional.empty(),
                        new CanonicalSequence(
                            List.of(
                                new CanonicalCompose(new CanonicalLookup("a", new SourceSpan(58, 59)), new SourceSpan(55, 59)),
                                new CanonicalCompose(new CanonicalLookup("b", new SourceSpan(64, 65)), new SourceSpan(61, 65))),
                            new SourceSpan(53, 67)),
                        new SourceSpan(53, 67))),
                new SourceSpan(0, 67)));
            case 8 -> new Expected("f(a, b: 1, ...rest)\n(x, y: 2, ...more) => x\n[a, ...items, b]",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalCall(
                        new CanonicalLookup("f", new SourceSpan(0, 1)),
                        List.of(
                            new CanonicalLookup("a", new SourceSpan(2, 3)),
                            new CanonicalNamedArgument(
                                "b",
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(8, 9)),
                                new SourceSpan(5, 9)),
                            new CanonicalSpread(new CanonicalLookup("rest", new SourceSpan(14, 18)), new SourceSpan(11, 18))),
                        new SourceSpan(0, 19),
                        false),
                    new CanonicalClosure(
                        List.of(
                            new CanonicalParameter("x", Optional.empty(), false, new SourceSpan(21, 22)),
                            new CanonicalParameter(
                                "y",
                                Optional.of(new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "2", new SourceSpan(27, 28))),
                                false,
                                new SourceSpan(24, 28)),
                            new CanonicalParameter("more", Optional.empty(), true, new SourceSpan(30, 37))),
                        new CanonicalSequence(List.of(new CanonicalLookup("x", new SourceSpan(42, 43))), new SourceSpan(42, 43)),
                        new SourceSpan(20, 43)),
                    new CanonicalCall(
                        new CanonicalLookup("Array", new SourceSpan(44, 60)),
                        List.of(
                            new CanonicalLookup("a", new SourceSpan(45, 46)),
                            new CanonicalSpread(new CanonicalLookup("items", new SourceSpan(51, 56)), new SourceSpan(48, 56)),
                            new CanonicalLookup("b", new SourceSpan(58, 59))),
                        new SourceSpan(44, 60),
                        true)),
                new SourceSpan(0, 60)));
            case 9 -> new Expected("x => x * 2\n(a, b) => { a + b }\n() => {}\nx => y => x + y",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalClosure(
                        List.of(new CanonicalParameter("x", Optional.empty(), false, new SourceSpan(0, 1))),
                        new CanonicalSequence(
                            List.of(
                                new CanonicalSend(
                                    new CanonicalLookup("x", new SourceSpan(5, 6)),
                                    "*",
                                    List.of(new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "2", new SourceSpan(9, 10))),
                                    new SourceSpan(5, 10),
                                    false)),
                            new SourceSpan(5, 10)),
                        new SourceSpan(0, 10)),
                    new CanonicalClosure(
                        List.of(
                            new CanonicalParameter("a", Optional.empty(), false, new SourceSpan(12, 13)),
                            new CanonicalParameter("b", Optional.empty(), false, new SourceSpan(15, 16))),
                        new CanonicalSequence(
                            List.of(
                                new CanonicalSend(
                                    new CanonicalLookup("a", new SourceSpan(23, 24)),
                                    "+",
                                    List.of(new CanonicalLookup("b", new SourceSpan(27, 28))),
                                    new SourceSpan(23, 28),
                                    false)),
                            new SourceSpan(23, 28)),
                        new SourceSpan(11, 30)),
                    new CanonicalClosure(
                        List.of(),
                        new CanonicalSequence(List.of(), new SourceSpan(38, 38)),
                        new SourceSpan(31, 39)),
                    new CanonicalClosure(
                        List.of(new CanonicalParameter("x", Optional.empty(), false, new SourceSpan(40, 41))),
                        new CanonicalSequence(
                            List.of(
                                new CanonicalClosure(
                                    List.of(new CanonicalParameter("y", Optional.empty(), false, new SourceSpan(45, 46))),
                                    new CanonicalSequence(
                                        List.of(
                                            new CanonicalSend(
                                                new CanonicalLookup("x", new SourceSpan(50, 51)),
                                                "+",
                                                List.of(new CanonicalLookup("y", new SourceSpan(54, 55))),
                                                new SourceSpan(50, 55),
                                                false)),
                                        new SourceSpan(50, 55)),
                                    new SourceSpan(45, 55))),
                            new SourceSpan(45, 55)),
                        new SourceSpan(40, 55))),
                new SourceSpan(0, 55)));
            case 10 -> new Expected("list.each() { item }\nf(a) { b }\nobj.method(1) { x => x }",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalSend(
                        new CanonicalLookup("list", new SourceSpan(0, 4)),
                        "each",
                        List.of(
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("item", new SourceSpan(14, 18))), new SourceSpan(14, 18)),
                                new SourceSpan(12, 20))),
                        new SourceSpan(0, 20),
                        false),
                    new CanonicalCall(
                        new CanonicalLookup("f", new SourceSpan(21, 22)),
                        List.of(
                            new CanonicalLookup("a", new SourceSpan(23, 24)),
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("b", new SourceSpan(28, 29))), new SourceSpan(28, 29)),
                                new SourceSpan(26, 31))),
                        new SourceSpan(21, 31),
                        false),
                    new CanonicalSend(
                        new CanonicalLookup("obj", new SourceSpan(32, 35)),
                        "method",
                        List.of(
                            new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(43, 44)),
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(
                                    List.of(
                                        new CanonicalClosure(
                                            List.of(new CanonicalParameter("x", Optional.empty(), false, new SourceSpan(48, 49))),
                                            new CanonicalSequence(List.of(new CanonicalLookup("x", new SourceSpan(53, 54))), new SourceSpan(53, 54)),
                                            new SourceSpan(48, 54))),
                                    new SourceSpan(48, 54)),
                                new SourceSpan(46, 56))),
                        new SourceSpan(32, 56),
                        false)),
                new SourceSpan(0, 56)));
            case 11 -> new Expected("if(a) { b }\nif(a) { b } else { c }\nwhile(x < 10) { x = x + 1 }",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalSend(
                        new CanonicalLookup("a", new SourceSpan(3, 4)),
                        "ifTrue",
                        List.of(
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("b", new SourceSpan(8, 9))), new SourceSpan(8, 9)),
                                new SourceSpan(6, 11))),
                        new SourceSpan(0, 11),
                        true),
                    new CanonicalSend(
                        new CanonicalLookup("a", new SourceSpan(15, 16)),
                        "ifTrueIfFalse",
                        List.of(
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("b", new SourceSpan(20, 21))), new SourceSpan(20, 21)),
                                new SourceSpan(18, 23)),
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("c", new SourceSpan(31, 32))), new SourceSpan(31, 32)),
                                new SourceSpan(29, 34))),
                        new SourceSpan(12, 34),
                        true),
                    new CanonicalSend(
                        new CanonicalClosure(
                            List.of(),
                            new CanonicalSequence(
                                List.of(
                                    new CanonicalSend(
                                        new CanonicalLookup("x", new SourceSpan(41, 42)),
                                        "<",
                                        List.of(new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "10", new SourceSpan(45, 47))),
                                        new SourceSpan(41, 47),
                                        false)),
                                new SourceSpan(41, 47)),
                            new SourceSpan(41, 47)),
                        "whileTrue",
                        List.of(
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(
                                    List.of(
                                        new CanonicalAssign(
                                            Optional.empty(),
                                            "x",
                                            new CanonicalSend(
                                                new CanonicalLookup("x", new SourceSpan(55, 56)),
                                                "+",
                                                List.of(new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(59, 60))),
                                                new SourceSpan(55, 60),
                                                false),
                                            new SourceSpan(51, 60))),
                                    new SourceSpan(51, 60)),
                                new SourceSpan(49, 62))),
                        new SourceSpan(35, 62),
                        true)),
                new SourceSpan(0, 62)));
            case 12 -> new Expected("{ step() } until(done)\nfor(i in xs) { i }\nfor(i, 0, 10) { i }\nfor(i, 0, 10, 2) { i }",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalSend(
                        new CanonicalClosure(
                            List.of(),
                            new CanonicalSequence(
                                List.of(
                                    new CanonicalCall(new CanonicalLookup("step", new SourceSpan(2, 6)), List.of(), new SourceSpan(2, 8), false)),
                                new SourceSpan(2, 8)),
                            new SourceSpan(0, 10)),
                        "untilTrue",
                        List.of(
                            new CanonicalClosure(
                                List.of(),
                                new CanonicalSequence(List.of(new CanonicalLookup("done", new SourceSpan(17, 21))), new SourceSpan(17, 21)),
                                new SourceSpan(17, 21))),
                        new SourceSpan(0, 22),
                        false),
                    new CanonicalSend(
                        new CanonicalLookup("xs", new SourceSpan(32, 34)),
                        "each",
                        List.of(
                            new CanonicalClosure(
                                List.of(new CanonicalParameter("i", Optional.empty(), false, new SourceSpan(27, 28))),
                                new CanonicalSequence(List.of(new CanonicalLookup("i", new SourceSpan(38, 39))), new SourceSpan(38, 39)),
                                new SourceSpan(36, 41))),
                        new SourceSpan(23, 41),
                        false),
                    new CanonicalSend(
                        new CanonicalCall(
                            new CanonicalLookup("Range", new SourceSpan(42, 45)),
                            List.of(
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0", new SourceSpan(49, 50)),
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "10", new SourceSpan(52, 54))),
                            new SourceSpan(42, 54),
                            false),
                        "each",
                        List.of(
                            new CanonicalClosure(
                                List.of(new CanonicalParameter("i", Optional.empty(), false, new SourceSpan(46, 47))),
                                new CanonicalSequence(List.of(new CanonicalLookup("i", new SourceSpan(58, 59))), new SourceSpan(58, 59)),
                                new SourceSpan(56, 61))),
                        new SourceSpan(42, 61),
                        false),
                    new CanonicalSend(
                        new CanonicalCall(
                            new CanonicalLookup("Range", new SourceSpan(62, 65)),
                            List.of(
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0", new SourceSpan(69, 70)),
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "10", new SourceSpan(72, 74))),
                            new SourceSpan(62, 74),
                            false),
                        "eachStep",
                        List.of(
                            new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "2", new SourceSpan(76, 77)),
                            new CanonicalClosure(
                                List.of(new CanonicalParameter("i", Optional.empty(), false, new SourceSpan(66, 67))),
                                new CanonicalSequence(List.of(new CanonicalLookup("i", new SourceSpan(81, 82))), new SourceSpan(81, 82)),
                                new SourceSpan(79, 84))),
                        new SourceSpan(62, 84),
                        false)),
                new SourceSpan(0, 84)));
            case 13 -> new Expected("match(v) { 0: 'zero'; Any: { other } }\n%{ k: v; 'a': 1 }",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalSend(
                        new CanonicalLookup("v", new SourceSpan(6, 7)),
                        "caseOf",
                        List.of(
                            new CanonicalMapConstruction(
                                new CanonicalLookup("Map", new SourceSpan(9, 38)),
                                List.of(
                                    new CanonicalMapConstruction.Entry(
                                        new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "0", new SourceSpan(11, 12)),
                                        new CanonicalClosure(
                                            List.of(),
                                            new CanonicalSequence(
                                                List.of(new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "zero", new SourceSpan(14, 20))),
                                                new SourceSpan(14, 20)),
                                            new SourceSpan(14, 20)),
                                        new SourceSpan(11, 20)),
                                    new CanonicalMapConstruction.Entry(
                                        new CanonicalLookup("Any", new SourceSpan(22, 25)),
                                        new CanonicalClosure(
                                            List.of(),
                                            new CanonicalSequence(
                                                List.of(
                                                    new CanonicalObject(
                                                        Optional.empty(),
                                                        new CanonicalSequence(List.of(new CanonicalLookup("other", new SourceSpan(29, 34))), new SourceSpan(27, 36)),
                                                        new SourceSpan(27, 36))),
                                                new SourceSpan(27, 36)),
                                            new SourceSpan(27, 36)),
                                        new SourceSpan(22, 36))),
                                new SourceSpan(9, 38))),
                        new SourceSpan(0, 38),
                        false),
                    new CanonicalMapConstruction(
                        new CanonicalLookup("Map", new SourceSpan(39, 56)),
                        List.of(
                            new CanonicalMapConstruction.Entry(
                                new CanonicalLookup("k", new SourceSpan(42, 43)),
                                new CanonicalLookup("v", new SourceSpan(45, 46)),
                                new SourceSpan(42, 46)),
                            new CanonicalMapConstruction.Entry(
                                new CanonicalLiteral(CanonicalLiteral.Kind.STRING, "a", new SourceSpan(48, 51)),
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(53, 54)),
                                new SourceSpan(48, 54))),
                        new SourceSpan(39, 56))),
                new SourceSpan(0, 56)));
            case 14 -> new Expected("super.init(a, b: 1)\nsuper.foo()",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalSuperSend(
                        "init",
                        List.of(
                            new CanonicalLookup("a", new SourceSpan(11, 12)),
                            new CanonicalNamedArgument(
                                "b",
                                new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(17, 18)),
                                new SourceSpan(14, 18))),
                        new SourceSpan(0, 19)),
                    new CanonicalSuperSend("foo", List.of(), new SourceSpan(20, 31))),
                new SourceSpan(0, 31)));
            case 15 -> new Expected("^x\nreturn x + 1\nreturn (y)",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalReturn(new CanonicalLookup("x", new SourceSpan(1, 2)), new SourceSpan(0, 2)),
                    new CanonicalReturn(
                        new CanonicalSend(
                            new CanonicalLookup("x", new SourceSpan(10, 11)),
                            "+",
                            List.of(new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(14, 15))),
                            new SourceSpan(10, 15),
                            false),
                        new SourceSpan(3, 15)),
                    new CanonicalReturn(new CanonicalLookup("y", new SourceSpan(24, 25)), new SourceSpan(16, 26))),
                new SourceSpan(0, 26)));
            case 16 -> new Expected("a.b.c(d)[e].f = g\nthis.x: 1\ncontext",
                    "OK", new CanonicalSequence(
                List.of(
                    new CanonicalAssign(
                        Optional.of(new CanonicalSend(
                            new CanonicalSend(
                                new CanonicalMember(new CanonicalLookup("a", new SourceSpan(0, 1)), "b", new SourceSpan(0, 3)),
                                "c",
                                List.of(new CanonicalLookup("d", new SourceSpan(6, 7))),
                                new SourceSpan(0, 8),
                                false),
                            "at",
                            List.of(new CanonicalLookup("e", new SourceSpan(9, 10))),
                            new SourceSpan(0, 11),
                            false)),
                        "f",
                        new CanonicalLookup("g", new SourceSpan(16, 17)),
                        new SourceSpan(0, 17)),
                    new CanonicalCreate(
                        Optional.of(new CanonicalIntrinsic(CanonicalIntrinsic.Kind.THIS, new SourceSpan(18, 22))),
                        "x",
                        new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", new SourceSpan(26, 27)),
                        new SourceSpan(18, 27)),
                    new CanonicalIntrinsic(CanonicalIntrinsic.Kind.CONTEXT, new SourceSpan(28, 35))),
                new SourceSpan(0, 35)));
            case 17 -> new Expected("((((((((((((((((((((((((((((((x))))))))))))))))))))))))))))))",
                    "OK", new CanonicalSequence(List.of(new CanonicalLookup("x", new SourceSpan(30, 31))), new SourceSpan(0, 61)));
            case 18 -> new Expected("f(",
                    "SYNTAX", new SourceSpan(2, 2));
            case 19 -> new Expected("a b",
                    "SYNTAX", new SourceSpan(2, 3));
            case 20 -> new Expected("a @",
                    "LEXICAL", OptionalInt.of(2));
            case 21 -> new Expected("'unterminated",
                    "LEXICAL", OptionalInt.of(0));
            case 22 -> new Expected("x: (",
                    "SYNTAX", new SourceSpan(4, 4));
            case 23 -> new Expected("{ a: 1",
                    "SYNTAX", new SourceSpan(6, 6));
            case 24 -> new Expected("/* unterminated",
                    "LEXICAL", OptionalInt.of(0));
            default -> throw new AssertionError("uncaptured canonical case " + index);
        };
    }
}
