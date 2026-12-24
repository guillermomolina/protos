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

package com.guillermomolina.protos.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.semantic.ast.CanonicalExpression;
import org.junit.jupiter.api.Test;

/** I177: canonical trees compare by meaning, independently of source positions. */
class CanonicalSemanticEqualityTest {

    /** Each row is a source, the same source laid out differently, and changed meanings. */
    private static final String[][] CASES = {
        {"a = 1", "\n\n  a  =  1", "b = 1", "a = 2", "x.a = 1", "a: 1"},
        {"x.a = 1", "x . a = 1", "y.a = 1", "a = 1"},
        {"a: 1", "a :  1", "b: 1", "a: 2", "x.a: 1"},
        {"(a, b): c", "( a ,b ) :  c", "(a, d): c", "(a, b): d", "(b, a): c"},
        {"f(1, 2)", "f( 1 ,2 )", "g(1, 2)", "f(1)", "f(2, 1)", "f(1, 2, 3)"},
        {"[1, 2]", "[ 1,2 ]", "[1]", "[2, 1]", "Array(1, 2)"},
        {"(x) => { x }", "( x )=>{x}", "(y) => { x }", "(x) => { y }", "() => { x }"},
        {"(x: 1) => { x }", "( x :1 ) => { x }", "(x: 2) => { x }", "(x) => { x }"},
        {"(...x) => { x }", "( ...x ) => { x }", "(x) => { x }"},
        {"() => { ^1 }", "() => {^ 1}", "() => { ^2 }", "() => { 1 }"},
        {"a === b", "a  ===  b", "a !== b", "b === a", "a === c"},
        {"a !== b", "a  !==  b", "a === b", "b !== a", "a !== c"},
        {"a != b", "a  !=  b", "a == b", "b != a", "a != c"},
        {"a[0] = 1", "a[ 0 ]  =  1", "b[0] = 1", "a[1] = 1", "a[0] = 2"},
        {"this", "  this", "context", "null"},
        {"\"a\"", "  \"a\"", "\"b\"", "a"},
        {"1", "  1", "2", "\"1\""},
        {"true", "  true", "false", "null"},
        {"%{ 1: 2 }", "%{1:2}", "%{ 1: 3 }", "%{ 2: 2 }", "%{}", "{ a: 2 }"},
        {"a.b", "a . b", "a.c", "c.b", "a.b()"},
        {"f(a: 1)", "f( a :1 )", "f(b: 1)", "f(a: 2)", "f(1)"},
        {"{ a: 1 }", "{a:1}", "{ a: 2 }", "{}", "p { a: 1 }"},
        {"p { a: 1 }", "p {a:1}", "q { a: 1 }", "{ a: 1 }"},
        {"a.m(1)", "a . m( 1 )", "a.n(1)", "b.m(1)", "a.m(2)", "a.m()"},
        {"a + b", "a+b", "a - b", "b + a", "a + c"},
        {"a\nb", "a\n\n\nb", "a", "b\na", "a\nb\nc"},
        {"f(...a)", "f( ...a )", "f(...b)", "f(a)"},
        {"{ m: () => { super.m(1) } }", "{m:()=>{super.m( 1 )}}",
            "{ m: () => { super.n(1) } }", "{ m: () => { super.m(2) } }",
            "{ m: () => { this.m(1) } }"},
        {"if(a) { b } else { c }", "if( a ){b}else{c}",
            "if(a) { c } else { b }", "if(a) { b }"},
    };

    @Test
    void ignoresLayoutAndDetectsEveryChangedPart() {
        for (String[] row : CASES) {
            CanonicalExpression original = canonical(row[0]);
            CanonicalExpression relaid = canonical(row[1]);
            assertNotEquals(original, relaid, "positions should differ: " + row[1]);
            assertEquals(true, original.equalsSemantic(relaid), row[1]);
            assertEquals(true, relaid.equalsSemantic(original), row[1]);
            for (int index = 2; index < row.length; index++) {
                String message = row[0] + " vs " + row[index];
                assertEquals(false, original.equalsSemantic(canonical(row[index])), message);
                assertEquals(false, canonical(row[index]).equalsSemantic(original), message);
            }
        }
    }

    private static CanonicalExpression canonical(String source) {
        return new Canonicalizer().canonicalize(new ProtosParser(source).parseProgram());
    }
}
