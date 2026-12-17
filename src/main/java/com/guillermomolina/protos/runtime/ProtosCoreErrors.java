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
package com.guillermomolina.protos.runtime;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.Objects;

/** Typed construction/signaling API for the closed standard Core Error taxonomy. */
public final class ProtosCoreErrors {
    public enum StandardError {
        ERROR("Error"),
        INVALID_RETURN("InvalidReturn"),
        SLOT_NOT_FOUND("SlotNotFound"),
        INVALID_SUPER("InvalidSuper"),
        CANCELLED("Cancelled"),
        FUTURE_RESOLUTION_CYCLE("FutureResolutionCycle"),
        REQUEST_OUTCOME_UNCERTAIN("RequestOutcomeUncertain"),
        NON_TRANSFERABLE_VALUE("NonTransferableValue"),
        NON_PARALLEL_VALUE("NonParallelValue"),
        DEADLINE_EXCEEDED("DeadlineExceeded"),
        FOREIGN_ERROR("ForeignError"),
        INVALID_PREDICATE_RESULT("InvalidPredicateResult"),
        INVALID_COMPARATOR_RESULT("InvalidComparatorResult"),
        INVALID_COMPARATOR_ORDER("InvalidComparatorOrder"),
        I_O_ERROR("IOError"),
        INVALID_I_O_ARGUMENT("InvalidIOArgument"),
        I_O_LIFECYCLE_ERROR("IOLifecycleError"),
        I_O_CAPACITY_EXHAUSTED("IOCapacityExhausted"),
        ENCODING_ERROR("EncodingError"),
        LINE_TOO_LONG("LineTooLong");
        private final String prototypeName;
        StandardError(String prototypeName) { this.prototypeName = prototypeName; }
        public String prototypeName() { return prototypeName; }
    }

    private ProtosCoreErrors() {}

    private static ProtosPrelude requirePrelude(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        return requireBootstrappedPrelude(activation.prelude().orElse(null));
    }

    /**
     * The effective Prelude that constructs a standard Error occurrence; its
     * absence is the same host failure as an Activation without a Prelude.
     */
    public static ProtosPrelude requireBootstrappedPrelude(ProtosPrelude prelude) {
        if (prelude == null) {
            throw new IllegalStateException(
                    "standard Error taxonomy is unavailable before Core prelude bootstrap");
        }
        return prelude;
    }

    public static ProtosObjectValue prototype(
            ProtosActivation activation, StandardError standardError) {
        Objects.requireNonNull(standardError, "standardError");
        ProtosPrelude prelude = requirePrelude(activation);
        return standardError == StandardError.ERROR
                ? prelude.errorPrototype()
                : prelude.standardErrorPrototype(standardError.prototypeName());
    }

    public static ProtosObjectValue newOccurrence(
            ProtosActivation activation, StandardError standardError) {
        return new ProtosObjectValue(prototype(activation, standardError));
    }

    /**
     * Fresh standard failure occurrence for runtime paths that own only the Core prelude, such as
     * ordinary member lookup.
     */
    public static ProtosObjectValue newOccurrence(
            ProtosPrelude prelude, StandardError standardError) {
        Objects.requireNonNull(prelude, "prelude");
        Objects.requireNonNull(standardError, "standardError");
        return new ProtosObjectValue(
                standardError == StandardError.ERROR
                        ? prelude.errorPrototype()
                        : prelude.standardErrorPrototype(standardError.prototypeName()));
    }

    public static ProtosObjectValue newError(ProtosActivation activation) {
        return newOccurrence(activation, StandardError.ERROR);
    }

    public static ProtosObjectValue newInvalidReturn(ProtosActivation activation) {
        return newOccurrence(activation, StandardError.INVALID_RETURN);
    }

    public static ProtosObjectValue newSlotNotFound(ProtosActivation activation) {
        return newOccurrence(activation, StandardError.SLOT_NOT_FOUND);
    }

    public static ProtosObjectValue newInvalidSuper(ProtosActivation activation) {
        return newOccurrence(activation, StandardError.INVALID_SUPER);
    }

    public static ProtosObjectValue newUnqualifiedLookupError(ProtosActivation activation) {
        return newSlotNotFound(activation);
    }

    public static boolean isError(ProtosActivation activation, Object value) {
        return isError(requirePrelude(activation), value);
    }

    private static boolean isError(ProtosPrelude prelude, Object value) {
        if (!(value instanceof ProtosObjectValue object)) return false;
        ProtosObjectValue root = prelude.errorPrototype();
        ProtosObjectValue current = object;
        while (true) {
            if (current == root) return true;
            Object parent = current.parent().orElse(null);
            if (!(parent instanceof ProtosObjectValue parentObject)) return false;
            current = parentObject;
        }
    }

    /**
     * Build the host control transfer for an already-existing Error object.
     * This never clones, enriches, wraps, or coerces the supplied value.
     */
    public static ProtosSignalException signal(
            ProtosActivation activation, ProtosObjectValue error) {
        Objects.requireNonNull(error, "error");
        if (!isError(activation, error)) {
            throw new IllegalArgumentException(
                    "semantic signaling requires an Error object from the current Core prelude");
        }
        return selectHandlerIfNeeded(activation, new ProtosSignalException(error));
    }

    /**
     * Signals a fresh standard Error from an invocation's own effective
     * Prelude and dynamic-control state, without an Activation. A null state
     * selects no handler.
     */
    public static ProtosSignalException signalNewError(
            ProtosPrelude prelude, ProtosDynamicControlState state) {
        ProtosSignalException transfer = new ProtosSignalException(
                newOccurrence(requireBootstrappedPrelude(prelude), StandardError.ERROR));
        if (state != null) {
            selectMatchingHandlerFrame(state, transfer);
        }
        return transfer;
    }

    /**
     * Selects the handler of {@code transfer} from a dynamic-control state;
     * a null state or an already selected transfer selects nothing.
     */
    public static ProtosSignalException selectHandlerIfNeeded(
            ProtosDynamicControlState state, ProtosSignalException transfer) {
        Objects.requireNonNull(transfer, "transfer");
        if (state != null && transfer.selectedHandlerFrame().isEmpty()) {
            selectMatchingHandlerFrame(state, transfer);
        }
        return transfer;
    }

    public static ProtosSignalException selectHandlerIfNeeded(
            ProtosActivation activation, ProtosSignalException transfer) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(transfer, "transfer");
        if (transfer.selectedHandlerFrame().isPresent()) {
            return transfer;
        }
        selectMatchingHandlerFrame(activation, transfer);
        return transfer;
    }

    /*
     * TEST009-E: handler selection reads the monitor-guarded dynamic control state
     * and scans its handlers; it runs only while an Error is being signaled and has
     * no partial-evaluation value. Inlined, the synchronized state reads were
     * expanded into the exception path of every compiled handler site.
     */
    @TruffleBoundary
    private static void selectMatchingHandlerFrame(
            ProtosActivation activation, ProtosSignalException transfer) {
        activation.dynamicControlStateIfPresent()
                .flatMap(state -> state.selectMatchingHandler(transfer.error()))
                .ifPresent(transfer::selectHandlerFrame);
    }

    @TruffleBoundary
    private static void selectMatchingHandlerFrame(
            ProtosDynamicControlState state, ProtosSignalException transfer) {
        state.selectMatchingHandler(transfer.error())
                .ifPresent(transfer::selectHandlerFrame);
    }

}
