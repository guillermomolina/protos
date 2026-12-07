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

package com.guillermomolina.protos.semantic;

import com.guillermomolina.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.guillermomolina.protos.parser.ast.SurfaceExpression;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.semantic.ast.CanonicalDerivedInequality;
import com.guillermomolina.protos.semantic.ast.CanonicalIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalLookup;
import com.guillermomolina.protos.semantic.ast.CanonicalNotIdentity;
import com.guillermomolina.protos.semantic.ast.CanonicalSend;
import org.junit.jupiter.api.Test;

class CanonicalizerEqualityTest {
    private final Canonicalizer canonicalizer = new Canonicalizer();

    @Test
    void lowersSemanticEqualityToOrdinaryMessageSend() {
        CanonicalSend equality =
                assertInstanceOf(CanonicalSend.class, canonicalizeOnly("a == b"));

        assertEquals("==", equality.message());
        assertEquals("a", assertInstanceOf(CanonicalLookup.class, equality.receiver()).name());
        assertEquals(1, equality.arguments().size());
        assertEquals(
                "b",
                assertInstanceOf(CanonicalLookup.class, equality.arguments().get(0)).name());
    }

    @Test
    void lowersSemanticInequalityToDerivedCanonicalNode() {
        CanonicalDerivedInequality inequality =
                assertInstanceOf(
                        CanonicalDerivedInequality.class,
                        canonicalizeOnly("a != b"));

        assertEquals(
                "a",
                assertInstanceOf(CanonicalLookup.class, inequality.left()).name());
        assertEquals(
                "b",
                assertInstanceOf(CanonicalLookup.class, inequality.right()).name());
    }

    @Test
    void lowersIdentityToDedicatedNonDispatchableCanonicalNode() {
        CanonicalIdentity identity =
                assertInstanceOf(CanonicalIdentity.class, canonicalizeOnly("a === b"));

        assertEquals("a", assertInstanceOf(CanonicalLookup.class, identity.left()).name());
        assertEquals("b", assertInstanceOf(CanonicalLookup.class, identity.right()).name());
    }

    @Test
    void lowersNonIdentityToDedicatedNonDispatchableCanonicalNode() {
        CanonicalNotIdentity nonIdentity =
                assertInstanceOf(CanonicalNotIdentity.class, canonicalizeOnly("a !== b"));

        assertEquals(
                "a",
                assertInstanceOf(CanonicalLookup.class, nonIdentity.left()).name());
        assertEquals(
                "b",
                assertInstanceOf(CanonicalLookup.class, nonIdentity.right()).name());
    }

    private Object canonicalizeOnly(String source) {
        SurfaceExpression surface = only(source);
        return canonicalizer.canonicalize(surface);
    }

    private SurfaceExpression only(String source) {
        SurfaceSequence program = ProtosTestFrontend.parse(source);
        assertEquals(1, program.expressions().size());
        return program.expressions().get(0);
    }
}
