# Cost-aware task decomposition

After the required audit and before implementation, assess whether the requested
work is too large, costly, risky, or uncertain to implement safely as one
monolithic change. When coherent independent boundaries exist, prefer a sequence
of smaller implementation slices over one oversized patch.

This assessment is continuous, not a one-time pre-implementation gate. If work
that initially looked bounded becomes materially costly, slow, context-heavy,
failure-prone, or repeatedly requires broadening the patch or reworking the same
surface, the agent MUST stop expanding the current slice and automatically
subdivide the remaining work before continuing whenever independently valid
boundaries exist. Do not wait until an oversized patch, harness, or validation
cycle has already become difficult to reason about.

Automatic decomposition of already-approved implementation work does not require
user approval when it preserves the requested parent outcome, approved
semantics, priorities, and dependency order. The agent should choose the
smallest useful next slice, complete and publish that slice under the ordinary
validation/publication rules, then re-audit current `origin/main` before the next
slice.

Ask the user before decomposition only when the proposed split would itself make
or expose a substantive design choice, alter the requested outcome or priority,
require an independently invalid intermediate state, or leave multiple materially
different dependency orders whose choice has project-level consequences. Cost or
agent difficulty alone is not a reason to return the decomposition decision to
the user.

Signals that decomposition is appropriate include, without being mechanical
thresholds:

- several independently meaningful behaviors, subsystems, or semantic owners
would change at once;
- the expected diff or validation surface is large enough that failures would be
difficult to localize;
- one part can establish a prerequisite or invariant that later parts can build
on independently;
- a monolithic change would create an unnecessarily long validation/publication
cycle or large exposure to concurrent `origin/main` movement;
- implementation uncertainty is concentrated in separable areas;
- available environment, tool, memory, context, or execution constraints make a
smaller validated unit materially safer to complete.

Decomposition is an implementation strategy, **not a reduction of the requested
outcome**. If the user asks to implement or close a parent item completely, the
parent remains open until every slice required for that outcome is implemented,
validated, and published. Completing one convenient slice is not evidence that
the parent task is complete.

A good slice SHOULD:

- have one narrow, explainable objective;
- state its prerequisites and the invariants it establishes for later slices;
- be independently reviewable and validatable;
- leave the repository in a coherent, buildable/publishable state under the
adaptive validation policy;
- avoid temporary observable semantics that will immediately be replaced by a
later slice;
- minimize overlap with unrelated files and concurrent work;
- make failure or rollback attributable to that slice rather than to a large
mixed change.

Order slices by real dependency. Prefer foundational representation or internal
mechanism before behavior that depends on it, and behavior before final
cross-slice closure/conformance. Do not create a dependency merely to force a
preferred order when two slices can progress independently.

Do not create a new formal project work item or GitHub sub-issue merely because
an informal task was decomposed. A sub-item deserves independent GitHub tracking
when it has durable project identity: for example, it can be blocked, assigned,
reviewed, validated, or completed independently. Cost-driven micro-decomposition,
diagnostic attempts, launcher revisions, and other execution-only splits remain
inside the parent Issue/checklist, local plan, or publication report. When an
already-formal family uses slice suffixes (for example `Ixxx-A` or `LIBxxx-B`),
preserve that identifier in the owning durable record and GitHub tracking only
when the slice meets this independent-identity criterion.

When such an independently tracked child Issue is created, its native GitHub
parent relationship MUST also be established under the **Native GitHub Issue
hierarchy** rule in `AGENTS.work/COORDINATION.md`; a textual parent note alone is
not sufficient.

Before starting each subsequent slice, request a fetch and inspect the current
`origin/main` and re-check the assumptions that slice depends on. A previously
published slice is historical evidence, not permission to assume that unrelated
concurrent changes have not altered the implementation surface.

For an explicitly requested complete implementation in an automated workflow,
agents SHOULD continue through the derived slices until the parent outcome is
closed, unless a genuine normative blocker, environment limitation, failed
validation, publication conflict, or user-requested stopping point prevents
further progress. Do not ask the user to choose among obvious implementation
slices when the dependency order can be derived from the audited repository.

When the workflow requires the maintainer to execute commands manually, provide
one safe bounded slice at a time. After the maintainer reports successful
publication, continue from the new `origin/main` with the next required slice
without reopening design decisions that were already closed, unless current
repository evidence invalidates them.

Do not decompose a change when the semantics or repository invariants require it
to be atomic, when no independently valid intermediate state exists, or when the
coordination/ledger overhead of slicing would exceed the risk it removes. In
that case, keep the change atomic and explain the reason in the implementation
plan/report.
