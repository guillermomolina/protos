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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosIndexedSnapshot;
import com.guillermomolina.protos.runtime.ProtosMapValue;
import com.guillermomolina.protos.runtime.numeric.ProtosNumericHashKey;

/**
 * Prepared state of the structured Map match and read-lookup invocations,
 * which compare guest keys through C-prime hash and equality calls.
 */
final class ProtosStructuredMapQueryCalls {
    private ProtosStructuredMapQueryCalls() {}

    static final class PreparedMapMatchCall {
        private final ProtosActivation activation;
        private final ProtosMapValue subject;
        private final ProtosStandardMapProtocol.StableAssociation[] matcherSnapshot;
        private final ProtosStandardMapProtocol.StableAssociation[] subjectSnapshot;
        private Object[] selectedValues;
        /* Allocated at the first consumed capture; a zero-capture match never allocates it. */
        private ProtosCaptureArrayBuilder captures;

        private int requirementIndex;
        private int candidateIndex;
        private int childIndex;

        private ProtosNumericHashKey queryHash;
        private ProtosStandardMapProtocol.StableAssociation selectedAssociation;

        private boolean hashAccepted;
        private boolean comparisonEntered;
        private boolean mismatch;

        PreparedMapMatchCall(
                Object receiver,
                Object[] supplied,
                ProtosActivation activation) {
            this.activation =
                    java.util.Objects.requireNonNull(
                            activation,
                            "activation");

            if (!(receiver instanceof ProtosMapValue matcher)
                    || supplied.length != 1) {
                throw ProtosCoreErrors.signal(
                        activation,
                        ProtosCoreErrors.newError(activation));
            }

            Object subjectValue = supplied[0];
            if (!(subjectValue instanceof ProtosMapValue subjectMap)) {
                subject = null;
                matcherSnapshot = new ProtosStandardMapProtocol.StableAssociation[0];
                subjectSnapshot = new ProtosStandardMapProtocol.StableAssociation[0];
                mismatch = true;
                return;
            }

            subject = subjectMap;
            matcherSnapshot =
                    ProtosStandardMapProtocol.stableSnapshot(matcher);
            subjectSnapshot =
                    ProtosStandardMapProtocol.stableSnapshot(subjectMap);
        }

        boolean hasRequirement() {
            return !mismatch
                    && requirementIndex < matcherSnapshot.length;
        }

        /*
         * The current requirement's matcher key: the receiver of both the
         * hash and the equality send.
         */
        Object comparisonKey() {
            if (!hasRequirement()) {
                throw new IllegalStateException(
                        "Map.match comparison key requested without a current requirement");
            }
            return matcherSnapshot[requirementIndex].key();
        }

        /*
         * The current same-hash subject candidate's representative key: the
         * equality argument. Its recorded hash is never recomputed.
         */
        Object candidateKey() {
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map.match candidate key requested without a candidate");
            }
            return subjectSnapshot[candidateIndex].key();
        }

        /* The exact semantic caller of the hash and equality sends. */
        ProtosActivation comparisonCaller() {
            return activation;
        }

        void enterComparison() {
            if (!hasRequirement()) {
                throw new IllegalStateException(
                        "Map.match comparison entered without a current requirement");
            }
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match attempted to nest its own comparison scope");
            }
            subject.enterComparison();
            comparisonEntered = true;
        }

        void leaveComparison() {
            if (!comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match comparison scope left without entry");
            }
            subject.leaveComparison();
            comparisonEntered = false;
        }

        ProtosCallRequest prepareHash() {
            if (!hasRequirement() || hashAccepted) {
                throw new IllegalStateException(
                        "Map.match hash requested in an invalid state");
            }

            return ProtosCallRequest.send(
                    comparisonKey(), "hash", comparisonCaller(), new Object[0]);
        }

        void acceptHash(Object result) {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match hash accepted before comparison-scope exit");
            }
            if (!hasRequirement() || hashAccepted) {
                throw new IllegalStateException(
                        "Map.match hash accepted in an invalid state");
            }

            queryHash =
                    ProtosStandardMapProtocol.requireHashResultForStructured(
                            result,
                            activation);
            candidateIndex = 0;
            selectedAssociation = null;
            hashAccepted = true;
        }

        boolean needsEquality() {
            requireHashAccepted();

            if (selectedAssociation != null) {
                return false;
            }

            while (candidateIndex < subjectSnapshot.length
                    && !subjectSnapshot[candidateIndex]
                            .recordedHash()
                            .equals(queryHash)) {
                candidateIndex++;
            }

            return candidateIndex < subjectSnapshot.length;
        }

        ProtosCallRequest prepareEquality() {
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map.match equality requested without a candidate");
            }

            return ProtosCallRequest.send(
                    comparisonKey(),
                    "==",
                    comparisonCaller(),
                    new Object[] {candidateKey()});
        }

        void acceptEquality(Object result) {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match equality accepted before comparison-scope exit");
            }
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map.match equality accepted without a candidate");
            }

            boolean equal =
                    ProtosStandardMapProtocol.requireEqualityResultForStructured(
                            result,
                            activation);

            if (equal) {
                selectedAssociation =
                        subjectSnapshot[candidateIndex];
            } else {
                candidateIndex++;
            }
        }

        void finishRequirement() {
            requireHashAccepted();

            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match requirement finished with an active comparison scope");
            }
            if (needsEquality()) {
                throw new IllegalStateException(
                        "Map.match requirement finished before candidate exhaustion");
            }

            if (selectedAssociation == null) {
                mismatch = true;
                return;
            }

            if (selectedValues == null) {
                selectedValues = new Object[matcherSnapshot.length];
            }
            selectedValues[requirementIndex] = selectedAssociation.value();

            requirementIndex++;
            candidateIndex = 0;
            queryHash = null;
            selectedAssociation = null;
            hashAccepted = false;
        }

        boolean hasChildMatcher() {
            return !mismatch && childIndex < requirementIndex;
        }

        ProtosCallRequest prepareChildMatcher() {
            return ProtosCallRequest.send(
                    currentChildMatcher(),
                    "match",
                    activation,
                    new Object[] {currentChildSubject()});
        }

        /*
         * The current mapped-value matcher. Every requirement has already
         * been resolved, so the lowering sends it {@code match} through the
         * ordinary specialized invocation operations.
         */
        Object currentChildMatcher() {
            if (!hasChildMatcher()) {
                throw new IllegalStateException(
                        "Map.match child matcher requested after terminal outcome");
            }
            return matcherSnapshot[childIndex].value();
        }

        /* The mapped value resolved for the current requirement. */
        Object currentChildSubject() {
            if (!hasChildMatcher()) {
                throw new IllegalStateException(
                        "Map.match child matcher requested after terminal outcome");
            }
            return selectedValues[childIndex];
        }

        void acceptChildOutcome(Object outcome) {
            if (!hasChildMatcher()) {
                throw new IllegalStateException(
                        "Map.match child outcome accepted after terminal outcome");
            }

            if (outcome == Boolean.FALSE) {
                mismatch = true;
                return;
            }

            if (outcome == Boolean.TRUE) {
                childIndex++;
                return;
            }

            if (outcome instanceof ProtosArrayValue childCaptures) {
                ProtosIndexedSnapshot observedCaptures =
                        childCaptures.indexedGenerationSnapshot();

                if (observedCaptures.length() == 0) {
                    throw ProtosCoreErrors.signal(
                            activation,
                            ProtosCoreErrors.newError(activation));
                }

                for (int captureIndex = 0;
                        captureIndex < observedCaptures.length();
                        captureIndex++) {
                    if (captures == null) {
                        captures = new ProtosCaptureArrayBuilder();
                    }
                    captures.add(observedCaptures.at(captureIndex));
                }
                childIndex++;
                return;
            }

            throw ProtosCoreErrors.signal(
                    activation,
                    ProtosCoreErrors.newError(activation));
        }

        Object finish(ProtosArrayValue.FromArrayNode fromArray) {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map.match finished with an active comparison scope");
            }
            if (hasRequirement()) {
                throw new IllegalStateException(
                        "Map.match finished before requirement resolution completed");
            }
            if (hasChildMatcher()) {
                throw new IllegalStateException(
                        "Map.match finished before child matcher exhaustion");
            }

            if (mismatch) {
                return Boolean.FALSE;
            }

            if (captures == null || captures.isEmpty()) {
                return Boolean.TRUE;
            }

            return fromArray.execute(
                    activation
                            .prelude()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "standard Map.match requires an owning Core prelude"))
                            .arrayPrototype(),
                    captures.toObjectArray());
        }

        private void requireHashAccepted() {
            if (!hashAccepted) {
                throw new IllegalStateException(
                        "Map.match requirement used before hash acceptance");
            }
        }
    }

    static final class PreparedMapReadLookupCall {
        private final ProtosStandardMapProtocol.StructuredReadLookupKind kind;
        private final ProtosMapValue map;
        private final Object key;
        private final Object fallback;
        private final ProtosActivation activation;
        private ProtosNumericHashKey queryHash;
        private ProtosMapValue.Candidates candidates;
        private int index;
        private ProtosMapValue.Entry match;
        private boolean hashAccepted;
        private boolean comparisonEntered;
        private boolean fallbackPrepared;

        PreparedMapReadLookupCall(
                ProtosStandardMapProtocol.StructuredReadLookupKind kind,
                Object receiver,
                Object[] supplied,
                ProtosActivation activation) {
            this.kind = java.util.Objects.requireNonNull(kind, "kind");
            this.activation = java.util.Objects.requireNonNull(activation, "activation");
            int expectedArity =
                    kind == ProtosStandardMapProtocol.StructuredReadLookupKind.AT_IF_ABSENT
                            ? 2
                            : 1;
            if (!(receiver instanceof ProtosMapValue value)
                    || supplied.length != expectedArity) {
                throw ProtosCoreErrors.signal(
                        activation,
                        ProtosCoreErrors.newError(activation));
            }
            this.map = value;
            this.key = supplied[0];
            this.fallback =
                    kind == ProtosStandardMapProtocol.StructuredReadLookupKind.AT_IF_ABSENT
                            ? supplied[1]
                            : null;
        }

        /* The query key: the receiver of both the hash and the equality send. */
        Object comparisonKey() {
            return key;
        }

        /* The representative key of the current candidate: the equality argument. */
        Object candidateKey() {
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map read lookup candidate key requested without a candidate");
            }
            return candidates.get(index).key();
        }

        /* The exact semantic caller of the hash and equality sends. */
        ProtosActivation comparisonCaller() {
            return activation;
        }

        void enterComparison() {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map read lookup attempted to nest its own comparison scope");
            }
            map.enterComparison();
            comparisonEntered = true;
        }

        void leaveComparison() {
            if (!comparisonEntered) {
                throw new IllegalStateException(
                        "Map read lookup comparison scope left without entry");
            }
            map.leaveComparison();
            comparisonEntered = false;
        }

        ProtosCallRequest prepareHash() {
            if (hashAccepted) {
                throw new IllegalStateException(
                        "Map read lookup hash callback prepared after hash acceptance");
            }
            return ProtosCallRequest.send(
                    comparisonKey(), "hash", comparisonCaller(), new Object[0]);
        }

        void acceptHash(Object result) {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map read lookup hash result accepted before comparison-scope exit");
            }
            if (hashAccepted) {
                throw new IllegalStateException(
                        "Map read lookup hash result accepted twice");
            }
            queryHash =
                    ProtosStandardMapProtocol.requireHashResultForStructured(
                            result,
                            activation);
            candidates = map.candidatesForRecordedHash(queryHash);
            hashAccepted = true;
        }

        boolean needsEquality() {
            requireHashAccepted();
            if (match != null) {
                return false;
            }
            return index < candidates.size();
        }

        ProtosCallRequest prepareEquality() {
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map read lookup equality callback requested without a candidate");
            }
            return ProtosCallRequest.send(
                    comparisonKey(),
                    "==",
                    comparisonCaller(),
                    new Object[] {candidateKey()});
        }

        void acceptEquality(Object result) {
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map read lookup equality result accepted before comparison-scope exit");
            }
            if (!needsEquality()) {
                throw new IllegalStateException(
                        "Map read lookup equality result accepted without a candidate");
            }
            boolean equal =
                    ProtosStandardMapProtocol.requireEqualityResultForStructured(
                            result,
                            activation);
            if (equal) {
                match = candidates.get(index);
            } else {
                index++;
            }
        }

        boolean needsFallback() {
            requireSearchComplete();
            return kind == ProtosStandardMapProtocol.StructuredReadLookupKind.AT_IF_ABSENT
                    && match == null;
        }

        ProtosCallRequest prepareFallback() {
            if (!needsFallback() || fallbackPrepared) {
                throw new IllegalStateException(
                        "Map.atIfAbsent fallback requested in an invalid state");
            }
            fallbackPrepared = true;
            return ProtosCallRequest.call(
                    fallback,
                    new Object[0],
                    activation);
        }

        Object finishFallback(Object result) {
            requireSearchComplete();
            if (kind != ProtosStandardMapProtocol.StructuredReadLookupKind.AT_IF_ABSENT
                    || match != null
                    || !fallbackPrepared) {
                throw new IllegalStateException(
                        "Map.atIfAbsent fallback result accepted in an invalid state");
            }
            return result;
        }

        Object finish() {
            requireSearchComplete();

            return switch (kind) {
                case AT -> {
                    if (match == null) {
                        throw ProtosCoreErrors.signal(
                                activation,
                                ProtosCoreErrors.newError(activation));
                    }
                    yield match.value();
                }
                case CONTAINS_KEY ->
                        match == null
                                ? Boolean.FALSE
                                : Boolean.TRUE;
                case AT_IF_ABSENT -> {
                    if (match == null) {
                        throw new IllegalStateException(
                                "Map.atIfAbsent absent path requires its fallback result");
                    }
                    yield match.value();
                }
            };
        }

        private void requireSearchComplete() {
            requireHashAccepted();
            if (comparisonEntered) {
                throw new IllegalStateException(
                        "Map read lookup finished with an active comparison scope");
            }
            if (needsEquality()) {
                throw new IllegalStateException(
                        "Map read lookup used before candidate exhaustion");
            }
        }

        private void requireHashAccepted() {
            if (!hashAccepted) {
                throw new IllegalStateException(
                        "Map read lookup used before hash acceptance");
            }
        }
    }
}
