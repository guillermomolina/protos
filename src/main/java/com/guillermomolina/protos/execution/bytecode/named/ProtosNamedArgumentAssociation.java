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

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * I143 / D237-MIX-C: association of already evaluated positional and
 * named values with the selected Closure's declared parameters.
 *
 * <p>This helper performs no guest evaluation, creates no parameter
 * slots, and executes no defaults. Its caller must select the actual
 * callable first and translate a null result into a fresh Protos Error
 * before parameter binding.
 *
 * <p>Only named-call sites need this representation. Positional-only
 * calls retain their existing PLAT060-B5 binding path.
 */
final class ProtosNamedArgumentAssociation {
    private ProtosNamedArgumentAssociation() {}

    /**
     * A label and its already evaluated guest value.
     *
     * <p>The guest's canonical null is an ordinary non-null value.
     */
    record NamedValue(String name, Object value) {
        NamedValue {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
            if (name.isEmpty()) {
                throw new IllegalArgumentException(
                        "empty named argument label");
            }
        }
    }

    /**
     * Association established before any formal default executes.
     *
     * <p>The presence vector is independent from the values. Therefore
     * absence never aliases an explicitly supplied canonical null.
     */
    static final class Association {
        private final Object[] values;
        private final boolean[] present;
        private final List<?> restValues;
        private final boolean hasRest;

        private Association(
                Object[] values,
                boolean[] present,
                List<?> restValues,
                boolean hasRest) {
            this.values = values.clone();
            this.present = present.clone();
            this.restValues = List.copyOf(restValues);
            this.hasRest = hasRest;
        }

        int ordinaryParameterCount() {
            return values.length;
        }

        boolean isPresent(int index) {
            return present[index];
        }

        Object valueAt(int index) {
            if (!present[index]) {
                throw new IllegalStateException(
                        "unsupplied parameter has no bound value");
            }
            return values[index];
        }

        boolean hasRest() {
            return hasRest;
        }

        List<?> restValues() {
            return restValues;
        }

        /**
         * The supplied arguments of an ordinary call that binds the same
         * parameters, up to the last supplied one. An earlier omitted
         * parameter reads canonical null, unless it has a default: then its
         * position holds Java null, which the callee observes as absent.
         *
         * <p>There is never a rest suffix: positional arguments that reach
         * the rest parameter occupy every other one, so any name collides.
         */
        Object[] placedArguments(List<CanonicalParameter> parameters) {
            int length = values.length;
            while (length > 0 && !present[length - 1]) {
                length--;
            }
            Object[] placed = new Object[length];
            for (int index = 0; index < length; index++) {
                if (present[index]) {
                    placed[index] = values[index];
                } else if (parameters.get(index).defaultValue().isEmpty()) {
                    placed[index] = ProtosNullValue.INSTANCE;
                }
            }
            return placed;
        }
    }

    /**
     * The association of one call site with one parameter list, independent of
     * the argument values: for each supplied position, the source-order index
     * of the argument that goes there, or what an omitted parameter holds.
     */
    static final class Placement {
        private static final int ABSENT = -1;
        private static final int NULL = -2;

        @CompilationFinal(dimensions = 1)
        private final int[] sources;

        private Placement(int[] sources) {
            this.sources = sources;
        }

        /** Null when the association is invalid. */
        static Placement ofOrNull(String[] labels, List<CanonicalParameter> parameters) {
            // The indices take the place of the values, so there is one
            // definition of the association rules.
            List<Integer> positional = new ArrayList<>();
            List<NamedValue> named = new ArrayList<>();
            for (int index = 0; index < labels.length; index++) {
                if (labels[index] == null) {
                    positional.add(index);
                } else {
                    named.add(new NamedValue(labels[index], index));
                }
            }
            Association association = associate(parameters, positional, named);
            if (association == null) {
                return null;
            }
            Object[] placed = association.placedArguments(parameters);
            int[] sources = new int[placed.length];
            for (int index = 0; index < placed.length; index++) {
                sources[index] = placed[index] == null ? ABSENT
                        : placed[index] instanceof Integer source ? source : NULL;
            }
            return new Placement(sources);
        }

        @ExplodeLoop
        Object[] place(Object[] supplied) {
            Object[] placed = new Object[sources.length];
            for (int index = 0; index < sources.length; index++) {
                int source = sources[index];
                if (source >= 0) {
                    placed[index] = supplied[source];
                } else if (source == NULL) {
                    placed[index] = ProtosNullValue.INSTANCE;
                }
            }
            return placed;
        }
    }

    /**
     * Returns null when a label is unknown, refers to rest, or attempts
     * to assign an already supplied parameter.
     *
     * <p>Callers must raise a fresh guest Error at the actual invocation
     * boundary. No Java exception from this validation becomes a guest
     * error by accident.
     *
     * <p>Positional values are already expanded, including all spreads.
     * Their ordinals never shift to fill holes left by named arguments.
     */
    static Association associate(
            List<CanonicalParameter> parameters,
            List<?> positional,
            List<NamedValue> named) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(positional, "positional");
        Objects.requireNonNull(named, "named");

        int ordinaryCount = parameters.size();
        boolean hasRest = false;

        for (int index = 0; index < parameters.size(); index++) {
            if (parameters.get(index).rest()) {
                if (index != parameters.size() - 1) {
                    throw new IllegalArgumentException(
                            "rest must be the final formal parameter");
                }
                ordinaryCount = index;
                hasRest = true;
            }
        }

        Object[] values = new Object[ordinaryCount];
        boolean[] present = new boolean[ordinaryCount];

        int suppliedOrdinary = Math.min(
                positional.size(), ordinaryCount);

        for (int index = 0; index < suppliedOrdinary; index++) {
            values[index] = Objects.requireNonNull(
                    positional.get(index), "positional argument");
            present[index] = true;
        }

        for (NamedValue item : named) {
            Objects.requireNonNull(item, "named argument");

            int matched = -1;

            for (int index = 0; index < ordinaryCount; index++) {
                if (parameters.get(index).name().equals(item.name())) {
                    matched = index;
                    break;
                }
            }

            if (matched < 0 || present[matched]) {
                return null;
            }

            values[matched] = item.value();
            present[matched] = true;
        }

        List<?> restValues = hasRest
                ? List.copyOf(positional.subList(
                        Math.min(ordinaryCount, positional.size()),
                        positional.size()))
                : List.of();

        return new Association(
                values, present, restValues, hasRest);
    }

    /**
     * I143 / D237: classification of an already selected executable
     * implementation. Selection itself belongs to the ordinary D013
     * lookup path, not to this helper.
     *
     * <p>A null classification means invalid name association or a
     * native implementation without a declared named signature.
     * The future caller must signal a fresh generic guest Error.
     */
    sealed interface SelectedBinding
            permits SourceBinding, StandardForward {}

    /**
     * Association for the exact selected source Closure.
     * The invocation will use this Closure, not a statically guessed
     * receiver or an earlier call candidate.
     */
    record SourceBinding(
            ProtosClosureValue selected,
            Association association)
            implements SelectedBinding {
        SourceBinding {
            Objects.requireNonNull(selected, "selected");
            Objects.requireNonNull(association, "association");
        }
    }

    /**
     * The actual standard Object.call implementation owns transparent
     * forwarding, including copied, inherited or extracted instances.
     * No binding against a native wrapper signature is attempted.
     */
    record StandardForward(
            List<?> positional,
            List<NamedValue> named)
            implements SelectedBinding {
        StandardForward {
            positional = List.copyOf(
                    Objects.requireNonNull(positional, "positional"));
            named = List.copyOf(
                    Objects.requireNonNull(named, "named"));
        }
    }

    /**
     * Consumes the evaluated vector only after ordinary selection.
     * The positional-only route never enters this operation.
     */
    static SelectedBinding classifySelectedImplementation(
            ProtosClosureValue selected,
            ProtosPreparedCalls.PreparedArgumentVector supplied) {
        Objects.requireNonNull(supplied, "supplied");
        if (!supplied.hasNamedArguments()) {
            throw new IllegalArgumentException(
                    "named classification requires a named call site");
        }
        return classifySelectedImplementation(
                selected,
                supplied.positionalSnapshot(),
                supplied.namedSnapshot());
    }

    /**
     * The selected executable implementation, not selector spelling or
     * methodHome, determines whether standard forwarding is permitted.
     *
     * <p>All native behaviors other than the actual standard Object.call
     * and Object.construct implementations (D239-C1) remain positional-only
     * until an explicit semantic named signature is introduced.
     */
    static SelectedBinding classifySelectedImplementation(
            ProtosClosureValue selected,
            List<?> positional,
            List<NamedValue> named) {
        Objects.requireNonNull(selected, "selected");
        Objects.requireNonNull(positional, "positional");
        Objects.requireNonNull(named, "named");

        if (named.isEmpty()) {
            throw new IllegalArgumentException(
                    "named classification requires at least one label");
        }

        if (ProtosStandardObjectProtocol
                        .isStandardCallImplementation(selected)
                || ProtosStandardObjectProtocol
                        .isStandardConstructImplementation(selected)) {
            return new StandardForward(positional, named);
        }

        if (selected.nativeBody().isPresent()) {
            return null;
        }

        CanonicalClosure definition = selected.definition();
        if (definition == null) {
            return null;
        }

        Association result = associate(
                definition.parameters(), positional, named);

        return result == null
                ? null
                : new SourceBinding(selected, result);
    }
}
