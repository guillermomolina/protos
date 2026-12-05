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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Internal ActorGroup identity, membership, and pre-acceptance routing substrate. */
public final class ProtosActorGroupRuntime {
    public enum LifecycleState {
        LIVE,
        TERMINATED
    }

    interface RoutingOperation {
        void routeToForRuntime(ProtosActorRefValue member);
        void memberBecameIneligibleForRuntime(ProtosActorRefValue member);
        void groupTerminatedBeforeAcceptanceForRuntime();
    }

    private final UUID groupIdentity = UUID.randomUUID();
    /** Authoritative ordered membership; at most one member per Actor incarnation identity. */
    private final ArrayList<Member> memberOrder = new ArrayList<>();
    private final ArrayDeque<RoutingOperation> pending = new ArrayDeque<>();
    /** Ordered active routing operations; membership compares instance identity only. */
    private final ArrayList<RoutingOperation> active = new ArrayList<>();
    private LifecycleState lifecycle = LifecycleState.LIVE;
    private int nextSelectionIndex;
    private int nextLocalSelectionIndex;
    /** Thread currently owning the drain, or null; guarded by this runtime's monitor. */
    private Thread drainingThread;
    /** An additional routing activation arrived during the owned drain; guarded by the monitor. */
    private boolean drainRequested;
    /** Operation whose routing callback the drain owner is executing; guarded by the monitor. */
    private RoutingOperation currentRoutingOperation;

    public synchronized UUID groupIdentityForRuntime() {
        return groupIdentity;
    }

    public synchronized LifecycleState lifecycleState() {
        return lifecycle;
    }

    /** Adds local membership without changing Group identity and wakes pending routing when useful. */
    public boolean addMemberForRuntime(ProtosActor actor) {
        Objects.requireNonNull(actor, "actor");
        Member member = Member.local(actor);
        boolean added;
        synchronized (this) {
            if (lifecycle != LifecycleState.LIVE) {
                throw new IllegalStateException("terminated Group cannot acquire members");
            }
            added = findMemberLocked(member.identity()) == null;
            if (added) {
                memberOrder.add(member);
            }
        }
        if (added) {
            actor.registerRoutingGroupForRuntime(this);
            drainPendingForRuntime();
        }
        return added;
    }

    /**
     * Establishes one D039 initial member from the exact supplied ActorRef capability.
     *
     * <p>The reference itself is retained so an already-materialized transport route remains usable,
     * while the currently known Actor lifecycle supplies readiness/termination eligibility. This is
     * construction-only runtime machinery, not a public post-creation membership operation.
     */
    boolean addInitialMemberReferenceForRuntime(ProtosActorRefValue reference) {
        Objects.requireNonNull(reference, "reference");
        Member member = Member.initial(reference);
        boolean added;
        synchronized (this) {
            if (lifecycle != LifecycleState.LIVE) {
                throw new IllegalStateException("terminated Group cannot acquire members");
            }
            added = findMemberLocked(member.identity()) == null;
            if (added) {
                memberOrder.add(member);
            }
        }
        if (added) {
            member.localActor.registerRoutingGroupForRuntime(this);
            drainPendingForRuntime();
        }
        return added;
    }

    /**
     * Adds one remotely routed ActorRef already known eligible in the caller's Group membership view.
     *
     * <p>This is not a public membership/discovery API. The caller owns remote READY/membership
     * knowledge; this method neither probes nor infers liveness. The reference must already denote
     * one exact Actor incarnation and carry the I011-19 transport route for that incarnation. Group
     * identity, GroupRef identity, membership, reachability, and transport remain separate state.
     */
    public boolean addRemoteReadyMemberForRuntime(ProtosActorRefValue reference) {
        Objects.requireNonNull(reference, "reference");
        if (reference.communicationRouteForRuntime().isEmpty()) {
            throw new IllegalArgumentException("remote Group member requires an Actor transport route");
        }
        Member member = Member.remote(reference);
        boolean added;
        synchronized (this) {
            if (lifecycle != LifecycleState.LIVE) {
                throw new IllegalStateException("terminated Group cannot acquire members");
            }
            added = findMemberLocked(member.identity()) == null;
            if (added) {
                memberOrder.add(member);
            }
        }
        if (added) {
            drainPendingForRuntime();
        }
        return added;
    }

    /** Removes local membership only; already accepted concrete-Actor work is not revoked. */
    public boolean removeMemberForRuntime(ProtosActor actor) {
        Objects.requireNonNull(actor, "actor");
        Member removed;
        List<RoutingOperation> operations;
        synchronized (this) {
            Member current = findMemberLocked(actor.incarnationIdentityForRuntime());
            if (current == null || current.localActor != actor) {
                return false;
            }
            removed = current;
            removeMemberFromOrderLocked(removed);
            normalizeSelectionIndexLocked();
            operations = activeSnapshotLocked();
        }
        actor.unregisterRoutingGroupForRuntime(this);
        for (RoutingOperation operation : operations) {
            operation.memberBecameIneligibleForRuntime(removed.reference);
        }
        drainPendingForRuntime();
        return true;
    }

    /** Removes one remote routing member without inferring Actor termination from route loss. */
    public boolean removeRemoteMemberForRuntime(ProtosActorRefValue reference) {
        Objects.requireNonNull(reference, "reference");
        Member removed;
        List<RoutingOperation> operations;
        synchronized (this) {
            Member current = findMemberLocked(reference.incarnationIdentityForRuntime());
            if (current == null || current.localActor != null) {
                return false;
            }
            removed = current;
            removeMemberFromOrderLocked(removed);
            normalizeSelectionIndexLocked();
            operations = activeSnapshotLocked();
        }
        for (RoutingOperation operation : operations) {
            operation.memberBecameIneligibleForRuntime(removed.reference);
        }
        drainPendingForRuntime();
        return true;
    }

    /** Selects one current READY local member; retained for deterministic local routing tests. */
    public synchronized Optional<ProtosActor> selectEligibleMemberForRuntime() {
        if (lifecycle != LifecycleState.LIVE) {
            return Optional.empty();
        }
        List<Member> eligible = new ArrayList<>();
        for (int index = 0; index < memberOrder.size(); index++) {
            Member member = memberOrder.get(index);
            if (member.localActor != null && member.routingEligible()) {
                eligible.add(member);
            }
        }
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        if (nextLocalSelectionIndex >= eligible.size()) {
            nextLocalSelectionIndex = 0;
        }
        ProtosActor selected = eligible.get(nextLocalSelectionIndex).localActor;
        nextLocalSelectionIndex = (nextLocalSelectionIndex + 1) % eligible.size();
        return Optional.of(selected);
    }

    private Member selectEligibleMemberLocked() {
        if (lifecycle != LifecycleState.LIVE || memberOrder.isEmpty()) {
            return null;
        }
        List<Member> eligible = new ArrayList<>();
        for (int index = 0; index < memberOrder.size(); index++) {
            Member member = memberOrder.get(index);
            if (member.routingEligible()) {
                eligible.add(member);
            }
        }
        if (eligible.isEmpty()) {
            return null;
        }
        if (nextSelectionIndex >= eligible.size()) {
            nextSelectionIndex = 0;
        }
        Member selected = eligible.get(nextSelectionIndex);
        nextSelectionIndex = (nextSelectionIndex + 1) % eligible.size();
        return selected;
    }

    private void normalizeSelectionIndexLocked() {
        if (nextSelectionIndex >= memberOrder.size()) {
            nextSelectionIndex = 0;
        }
        if (nextLocalSelectionIndex >= memberOrder.size()) {
            nextLocalSelectionIndex = 0;
        }
    }

    /** Exact numeric incarnation-identity lookup in {@link #memberOrder}; caller holds the monitor. */
    private Member findMemberLocked(long identity) {
        for (int index = 0; index < memberOrder.size(); index++) {
            Member member = memberOrder.get(index);
            if (member.identity() == identity) {
                return member;
            }
        }
        return null;
    }

    private void removeMemberFromOrderLocked(Member removed) {
        for (int index = 0; index < memberOrder.size(); index++) {
            if (memberOrder.get(index) == removed) {
                memberOrder.remove(index);
                return;
            }
        }
        throw new IllegalStateException("ActorGroup member order lost authoritative member");
    }

    /** Runtime acquisition of a new GroupRef capability to this exact Group identity. */
    public synchronized ProtosGroupRefValue acquireReferenceForRuntime(
            ProtosObjectValue groupRefPrototype, UUID restrictionIdentity) {
        Objects.requireNonNull(groupRefPrototype, "groupRefPrototype");
        Objects.requireNonNull(restrictionIdentity, "restrictionIdentity");
        if (lifecycle != LifecycleState.LIVE) {
            throw new IllegalStateException("terminated Group cannot issue a new GroupRef");
        }
        return ProtosGroupRefValue.acquireForRuntime(groupRefPrototype, this, restrictionIdentity);
    }

    void submitRoutingForRuntime(RoutingOperation operation) {
        Objects.requireNonNull(operation, "operation");
        boolean terminated;
        synchronized (this) {
            terminated = lifecycle != LifecycleState.LIVE;
            if (!terminated) {
                if (!activeContains(operation)) {
                    active.add(operation);
                }
                if (!pendingContains(operation)) {
                    pending.addLast(operation);
                }
            }
        }
        if (terminated) {
            operation.groupTerminatedBeforeAcceptanceForRuntime();
            return;
        }
        drainPendingForRuntime();
    }

    /** Requeues after known pre-acceptance failure; accepted or uncertain work never comes here. */
    boolean requeueAfterPreacceptFailureForRuntime(RoutingOperation operation) {
        boolean queued;
        boolean synchronousRetry;
        synchronized (this) {
            if (lifecycle != LifecycleState.LIVE || !activeContains(operation)) {
                return false;
            }
            queued = !pendingContains(operation);
            // Only the drain owner's own callback for this exact operation is a synchronous retry;
            // it must not renew the bounded pass budget.
            synchronousRetry = drainingThread == Thread.currentThread() && currentRoutingOperation == operation;
            if (queued) {
                pending.addLast(operation);
            }
        }
        if (queued && !synchronousRetry) {
            drainPendingForRuntime();
        }
        return true;
    }

    /** Cancels Group-owned routing even if a drain selected a member but acceptance is still known absent. */
    boolean cancelRoutingBeforeAcceptanceForRuntime(RoutingOperation operation) {
        synchronized (this) {
            if (!activeContains(operation)) {
                return false;
            }
            pendingRemove(operation);
            return true;
        }
    }

    void operationFinishedForRuntime(RoutingOperation operation) {
        synchronized (this) {
            pendingRemove(operation);
            for (int i = 0; i < active.size(); i++) {
                if (active.get(i) == operation) {
                    active.remove(i);
                    break;
                }
            }
        }
    }

    /** Identity membership in {@link #active}; callers hold this runtime's monitor. */
    private boolean activeContains(RoutingOperation operation) {
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i) == operation) {
                return true;
            }
        }
        return false;
    }

    /** Identity membership in {@link #pending}; callers hold this runtime's monitor. */
    private boolean pendingContains(RoutingOperation operation) {
        Iterator<RoutingOperation> iterator = pending.iterator();
        while (iterator.hasNext()) {
            if (iterator.next() == operation) {
                return true;
            }
        }
        return false;
    }

    /** Removes the first queued entry that is this exact instance; callers hold the monitor. */
    private boolean pendingRemove(RoutingOperation operation) {
        Iterator<RoutingOperation> iterator = pending.iterator();
        while (iterator.hasNext()) {
            if (iterator.next() == operation) {
                iterator.remove();
                return true;
            }
        }
        return false;
    }

    /** Independent ordered snapshot of {@link #active}; callers hold this runtime's monitor. */
    private ArrayList<RoutingOperation> activeSnapshotLocked() {
        ArrayList<RoutingOperation> snapshot = new ArrayList<>(active.size());
        for (int i = 0; i < active.size(); i++) {
            snapshot.add(active.get(i));
        }
        return snapshot;
    }

    /** READY/termination changes can make a pending local route possible or invalidate one target. */
    void memberLifecycleChangedForRuntime(ProtosActor actor) {
        Objects.requireNonNull(actor, "actor");
        synchronized (this) {
            Member member = findMemberLocked(actor.incarnationIdentityForRuntime());
            if (member == null || member.localActor != actor || lifecycle != LifecycleState.LIVE) {
                return;
            }
        }
        drainPendingForRuntime();
    }

    /**
     * Routes a bounded amount of pending work per drain activation.
     *
     * <p>One thread owns the drain at a time. Activations arriving while it is owned are retained as
     * a single request; when the current bounded pass ends, the owner either consumes that request
     * and starts another bounded pass or releases ownership, atomically under this monitor. A
     * synchronous pre-acceptance retry by the operation being routed is not an activation, so an
     * immediately failing route cannot spin forever while every genuine membership, lifecycle,
     * submission or transport event still yields a further pass.
     */
    private void drainPendingForRuntime() {
        long budget;
        synchronized (this) {
            if (lifecycle != LifecycleState.LIVE) {
                return;
            }
            if (drainingThread != null) {
                drainRequested = true;
                return;
            }
            if (pending.isEmpty()) {
                return;
            }
            drainingThread = Thread.currentThread();
            drainRequested = false;
            budget = passBudgetLocked();
        }
        boolean owned = true;
        try {
            while (true) {
                RoutingOperation operation = null;
                Member selected = null;
                synchronized (this) {
                    currentRoutingOperation = null;
                    if (lifecycle == LifecycleState.LIVE && budget > 0) {
                        operation = pending.peekFirst();
                        if (operation != null) {
                            selected = selectEligibleMemberLocked();
                        }
                    }
                    if (selected != null) {
                        pending.removeFirst();
                        currentRoutingOperation = operation;
                        budget--;
                    } else if (lifecycle == LifecycleState.LIVE && !pending.isEmpty() && drainRequested) {
                        drainRequested = false;
                        budget = passBudgetLocked();
                        continue;
                    } else {
                        releaseDrainLocked();
                        owned = false;
                        return;
                    }
                }
                // Group monitor is deliberately not held while entering Actor admission/transport.
                operation.routeToForRuntime(selected.reference);
            }
        } finally {
            if (owned) {
                synchronized (this) {
                    if (drainingThread == Thread.currentThread()) {
                        releaseDrainLocked();
                    }
                }
            }
        }
    }

    /** One pass across the current pending/routing set; caller holds the monitor. */
    private long passBudgetLocked() {
        return Math.max(1L, (long) pending.size() * Math.max(1, memberOrder.size()));
    }

    /** Clears drain ownership state; caller holds the monitor and owns the drain. */
    private void releaseDrainLocked() {
        currentRoutingOperation = null;
        drainRequested = false;
        drainingThread = null;
    }

    /** Ends this Group identity without stopping members or revoking already accepted Actor work. */
    public boolean markTerminatedForRuntime() {
        List<RoutingOperation> operations;
        List<Member> currentMembers;
        synchronized (this) {
            if (lifecycle == LifecycleState.TERMINATED) {
                return false;
            }
            lifecycle = LifecycleState.TERMINATED;
            pending.clear();
            operations = activeSnapshotLocked();
            ArrayList<Member> snapshot = new ArrayList<>(memberOrder.size());
            for (int index = 0; index < memberOrder.size(); index++) {
                snapshot.add(memberOrder.get(index));
            }
            currentMembers = snapshot;
        }
        for (Member member : currentMembers) {
            if (member.localActor != null) {
                member.localActor.unregisterRoutingGroupForRuntime(this);
            }
        }
        for (RoutingOperation operation : operations) {
            operation.groupTerminatedBeforeAcceptanceForRuntime();
        }
        return true;
    }

    synchronized int memberCountForTesting() {
        return memberOrder.size();
    }

    synchronized int pendingOperationCountForTesting() {
        return pending.size();
    }

    private static final class Member {
        private final ProtosActorRefValue reference;
        private final ProtosActor localActor;

        private Member(ProtosActorRefValue reference, ProtosActor localActor) {
            this.reference = Objects.requireNonNull(reference, "reference");
            this.localActor = localActor;
        }

        private static Member local(ProtosActor actor) {
            return new Member(actor.reference(), actor);
        }

        private static Member initial(ProtosActorRefValue reference) {
            return new Member(reference, reference.localActorForRuntime());
        }

        private static Member remote(ProtosActorRefValue reference) {
            return new Member(reference, null);
        }

        private long identity() {
            return reference.incarnationIdentityForRuntime();
        }

        private boolean routingEligible() {
            return localActor == null || localActor.lifecycleState() == ProtosActor.LifecycleState.READY;
        }
    }
}
