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

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosNamedArgumentAssociation.Association;
import com.guillermomolina.protos.execution.ProtosNamedArgumentAssociation.NamedValue;
import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * I143: which parameters the selected callee observes as supplied, read from
 * the arguments that it receives.
 */
class ProtosI143NamedActivationPresenceTest {

    @Test
    void missingPositionsDoNotSuppressTheirDefaults() {
        CanonicalClosure definition =
                definition("(a: 10, b: 20, c: 30) => c");

        Association associated = associate(
                definition,
                List.of(),
                List.of(new NamedValue("c", 99)));

        assertArrayEquals(
                new Object[] {null, null, 99},
                associated.placedArguments(definition.parameters()));

        Object[] arguments = arguments(definition, associated);

        assertFalse(has(arguments, 0));
        assertFalse(has(arguments, 1));
        assertTrue(has(arguments, 2));

        assertEquals(99, supplied(arguments, 2));
    }

    @Test
    void explicitNullSuppressesDefault() {
        CanonicalClosure definition =
                definition("(a: 10, b: 20) => a");

        Association associated = associate(
                definition,
                List.of(),
                List.of(new NamedValue(
                        "a", ProtosNullValue.INSTANCE)));

        Object[] arguments = arguments(definition, associated);

        assertTrue(has(arguments, 0));
        assertFalse(has(arguments, 1));

        assertSame(
                ProtosNullValue.INSTANCE,
                supplied(arguments, 0));
    }

    @Test
    void positionalOrdinalsDoNotFillNamedHoles() {
        CanonicalClosure definition =
                definition("(a, b, c) => c");

        Association associated = associate(
                definition,
                List.of(1),
                List.of(new NamedValue("c", 30)));

        Object[] arguments = arguments(definition, associated);

        assertTrue(has(arguments, 0));
        assertFalse(associated.isPresent(1));
        assertTrue(has(arguments, 2));

        // Without a default, an omitted parameter just reads canonical null.
        assertEquals(1, supplied(arguments, 0));
        assertSame(ProtosNullValue.INSTANCE, supplied(arguments, 1));
        assertEquals(30, supplied(arguments, 2));
    }

    @Test
    void restReceivesOnlyExcessPositionals() {
        CanonicalClosure definition =
                definition("(a, b, ...rest) => rest");

        Association associated = associate(
                definition,
                List.of(1, 2, 3, 4),
                List.of(new NamedValue("b", 99)));

        // Named assignment to b collides with positional ordinal 1.
        org.junit.jupiter.api.Assertions.assertNull(associated);

        associated = associate(
                definition,
                List.of(1, 2, 3, 4),
                List.of(new NamedValue("a", 99)));

        org.junit.jupiter.api.Assertions.assertNull(associated);
    }

    @Test
    void noncollidingNamedBindingLeavesRestEmpty() {
        CanonicalClosure definition =
                definition("(a, b, c, ...rest) => rest");

        Association associated = associate(
                definition,
                List.of(1, 2),
                List.of(new NamedValue("c", 30)));

        org.junit.jupiter.api.Assertions.assertNotNull(associated);

        Object[] arguments = arguments(definition, associated);

        assertArrayEquals(
                new Object[] {1, 2, 30},
                associated.placedArguments(definition.parameters()));

        assertTrue(has(arguments, 0));
        assertTrue(has(arguments, 1));
        assertTrue(has(arguments, 2));

        assertEquals(3, ProtosFrameArguments.suppliedArgumentCount(arguments));
    }

    @Test
    void excessPositionalsPopulateRestWithoutNamedArguments() {
        CanonicalClosure definition =
                definition("(a, b, c, ...rest) => rest");

        ProtosActivation activation =
                plainActivation(
                        definition,
                        List.of(1, 2, 3, 4, 5));

        assertEquals(
                List.of(4, 5),
                activation.suppliedArgumentsForRuntime().subList(
                        3, activation.suppliedArgumentsForRuntime().size()));
    }

    @Test
    void namedFormalCollidesWhenPositionalRestIsNonempty() {
        CanonicalClosure definition =
                definition("(a, b, c, ...rest) => rest");

        // A nonempty rest requires all ordinary positional
        // ordinals to be occupied. Therefore c is already bound.
        Association associated = associate(
                definition,
                List.of(1, 2, 3, 4, 5),
                List.of(new NamedValue("c", 30)));

        org.junit.jupiter.api.Assertions.assertNull(associated);
    }

    @Test
    void positionalOnlyKeepsCountSemantics() {
        CanonicalClosure definition =
                definition("(a, b, c) => c");

        Object[] arguments =
                ProtosFrameArguments.functionCallArguments(new Object[] {1, 2});

        assertTrue(has(arguments, 0));
        assertTrue(has(arguments, 1));
        assertFalse(has(arguments, 2));

        // The supplied packet holds exactly what the call supplied; the
        // unsupplied position is absent (D203 reads it as canonical null).
        assertEquals(2, ProtosFrameArguments.suppliedArgumentCount(arguments));
        assertSame(ProtosNullValue.INSTANCE, supplied(arguments, 2));
    }

    private static boolean has(Object[] arguments, int index) {
        return ProtosFrameArguments.hasSuppliedParameter(arguments, index);
    }

    private static Object supplied(Object[] arguments, int index) {
        return ProtosFrameArguments.compactSuppliedArgumentOrNull(arguments, index);
    }

    private static Association associate(
            CanonicalClosure definition,
            List<?> positional,
            List<NamedValue> named) {
        return ProtosNamedArgumentAssociation.associate(
                definition.parameters(), positional, named);
    }

    /** The arguments the selected callee receives. */
    private static Object[] arguments(
            CanonicalClosure definition,
            Association associated) {
        return ProtosFrameArguments.functionCallArguments(
                associated.placedArguments(definition.parameters()));
    }

    private static ProtosActivation plainActivation(
            CanonicalClosure definition,
            List<?> supplied) {
        ProtosObjectValue contextPrototype =
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject());
        ProtosObjectValue bindings =
                new ProtosObjectValue(contextPrototype);

        bindings.createLocalSlot("Context", contextPrototype);
        bindings.createLocalSlot(
                "Error",
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject()));
        bindings.createLocalSlot(
                "Array",
                new ProtosObjectValue(
                        ProtosObjectValue.rootObject()));
        bindings.freeze();

        ProtosPrelude prelude =
                new ProtosPrelude(
                        bindings, contextPrototype);

        ProtosClosureValue closure =
                new ProtosClosureValue(
                        definition,
                        List.of(),
                        ProtosObjectValue.rootObject());

        return ProtosActivation.forClosureInvocation(
                closure, supplied, prelude);
    }

    private static CanonicalClosure definition(String source) {
        SurfaceSequence program =
                new ProtosParser(source).parseProgram();

        return (CanonicalClosure)
                new Canonicalizer().canonicalize(
                        program.expressions().get(0));
    }
}
