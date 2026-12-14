# Protos specification agent guidelines

These instructions apply to the entire `spec/` tree in addition to the
repository-root `AGENTS.md`.

Work in this tree as a language designer, specification author, and adversarial
reviewer. The objective is not merely to make the documents internally tidy; it
is to define a coherent language whose semantics survive independent
implementation and realistic pressure.

## Research before designing

When a language-design question is not already resolved normatively, do not jump
directly to syntax or implementation.

Substantive semantic/architectural questions are governed by the canonical
decision process in `AGENTS.work/DESIGN.md` (GITHUB010), including its
research-breadth, scoring, and approval-gate requirements. The research
guidance below applies to already-tracked, non-substantive specification
refinements; for substantive questions it supplements, and must not replace,
the GITHUB010 process.

Research how comparable languages, runtimes, and language designs solve the same
or closely related problem. Prefer primary and authoritative material:
language specifications, design documents, reference implementations, runtime
documentation, proposals, papers, and other primary technical sources.
Community discussions may reveal practical edge cases but must not substitute
for primary sources when comparing normative behavior.

The purpose is to understand the design space, not to copy precedent.

For relevant approaches, identify:

- the semantic model;
- guarantees provided;
- trade-offs;
- conceptual and runtime costs;
- special cases introduced;
- composition with the rest of that language;
- implementation assumptions that shaped the design;
- known scalability, usability, or portability consequences.

Then compare those approaches against the Protos design philosophy. A familiar
or popular solution is not automatically the right Protos solution.

When asked "how should Protos implement X?", interpret the task as:

    research the design space,
    compare established approaches,
    identify their trade-offs,
    and recommend the solution that best preserves the Protos philosophy.

Do not answer only with the first technically workable solution.

## User design-closure authority

The canonical design approval gate and decision process are in
`AGENTS.work/DESIGN.md`. Within this tree the gate applies before any of the
following:

- new or changed normative semantics;
- a `Dxxx` or equivalent design resolution becoming selected/closed;
- an exploratory design record becoming a normative implementation contract;
- a blocker becoming semantically ready because of newly designed behavior; or
- downstream implementation proceeding on a substantive semantic/architectural
  choice that was not previously approved.

A broad implementation request does not waive this checkpoint. Research and
recommendation are not design approval. Existing normative rules that are not
being reopened remain authoritative and do not require ceremonial re-approval;
the gate applies to genuinely new, unresolved, or explicitly reopened design
choices.

## Design by attempted falsification

Do not only look for evidence that a proposed design works. Actively try to
break it.

Search for:

- workloads where it becomes expensive;
- domains where it becomes awkward;
- scale changes that expose hidden costs;
- interactions that require new special cases;
- cases where local reasoning breaks down;
- identity-based privileges or "pets";
- unnecessary shared mutable state;
- unnecessary blocking or global coordination;
- cases where concurrency or distribution leaks into simple programs;
- implementation assumptions that become observable;
- ambiguities that independent implementers could resolve differently.

Construct counterexamples when possible. A design that works only for its
motivating example is probably too narrow for the language core.

## Trace downstream consequences

Before accepting a semantic change, actively trace its second-order effects
through the rest of the language.

Do not evaluate a proposal only at the point where it is introduced. Ask what
existing guarantees, abstractions, invariants, and implementation freedoms may
change because of it.

For each proposed semantic change, inspect relevant consequences for:

- lookup, delegation, slot creation, assignment, and object construction;
- evaluation order and visibility of effects;
- closures, contexts, invocation, `this`, `super`, and non-local return;
- errors, cleanup, cancellation, and failure propagation;
- identity, equality, hashing, reflection, and observable ordering;
- mutability, aliasing, ownership, and shared state;
- concurrency, suspension, synchronization, blocking, and progress;
- Actor isolation and cross-boundary transfer;
- memory retention, lifetime, copying, and allocation pressure;
- scalability from trivial programs to highly concurrent or distributed systems;
- security boundaries, authority, capability leakage, and unintended access;
- portability and host/platform dependencies;
- optimization freedom and whether an implementation detail becomes observable;
- interactions with existing and plausible future abstractions.

Construct concrete counterexamples where possible.

In particular, ask:

> If this rule changes, what previously valid reasoning stops being valid?

> What new state, coordination, blocking, copying, retention, or synchronization
> might an implementation now require?

> Can this create a scalability cliff or security boundary that is invisible in
> the motivating example?

> Can another existing feature observe the change in an unexpected way?

> Does fixing the local problem move ambiguity or complexity somewhere else?

A design is not ready merely because the motivating example works. Its
downstream consequences must be understood well enough that the change does not
silently damage unrelated parts of the language.

## Stress-test beyond the motivating domain

Once a candidate abstraction is coherent, test it mentally against substantially
different contexts and scales where relevant, for example:

- trivial single-threaded programs;
- ordinary applications;
- highly concurrent systems;
- actor-oriented or message-driven systems;
- distributed systems and large clusters;
- event-driven workloads;
- data-oriented workloads;
- interactive applications;
- long-running services;
- libraries and frameworks;
- resource-constrained environments;
- metaprogramming, tooling, or embedding.

The goal is not to optimize Protos for every domain. The goal is to detect
whether a design unnecessarily excludes domains, hides a scaling cliff, or
forces unrelated programs to pay for capabilities they do not use.

A Protos abstraction is not finished merely because it solves the problem that
motivated it. Strong abstractions survive unrelated use cases without acquiring
special treatment.

## Introduce layers only for real boundaries

Do not add layers merely for architectural neatness, and do not overload an
existing abstraction merely to keep the noun count low.

A new layer is justified when an existing abstraction is being forced to span
genuinely different semantic responsibilities, lifecycle boundaries, isolation
domains, scales, or coordination requirements.

A good new layer should:

- solve a concrete semantic or scalability problem;
- preserve the simplicity of lower layers;
- avoid imposing its cost on programs that do not use it;
- compose naturally with adjacent abstractions;
- remain useful beyond the original motivating case;
- reduce special cases rather than create them.

Minimize total conceptual complexity, not the number of abstractions.

## Design decision procedure

For an unresolved language-design question, work in this order:

1. State the semantic capability required without proposing syntax.
2. Determine whether existing Protos mechanisms already express it.
3. Research relevant prior art and compare the real alternatives.
4. If a new concept is necessary, identify the smallest concept that closes the
   semantic gap.
5. Look explicitly for pets, special cases, global state, blocking, hidden
   coordination, heuristics, and implementation leakage.
6. Check whether semantically distinct operations are being conflated.
7. Define failure behavior and violated invariants.
8. Check interaction with objects, slots, delegation, lookup, assignment,
   contexts, closures, calls, mutation, errors, I/O, and concurrency as
   applicable.
9. Trace second-order consequences through existing invariants and mechanisms,
   including scalability, security, memory, blocking, lifetime, aliasing,
   concurrency, and implementation freedom.
10. Stress-test the proposal across different domains and scales.
11. Try to falsify the design with counterexamples.
12. Check the "pay only for what you use" property for simple programs.
13. Remove assumptions specific to Truffle, GraalVM, the JVM, Windows, Linux,
    POSIX, parser technology, or the current implementation unless they are
    explicitly part of the intended semantics.
14. State the semantics precisely enough for independent implementation.
15. Resolve grammar ambiguity structurally before adding new syntax categories.
16. Prepare the recommended semantics, syntax, and implementation strategy
    precisely enough for the user to evaluate the actual choice.
17. Present the alternatives, trade-offs, recommendation, downstream
    consequences, and intentionally deferred questions to the user as a pending
    design decision.
18. Obtain explicit user approval or an explicit bounded delegation before
    publishing the choice as normative semantics or allowing dependent
    implementation to treat it as settled.

Whether or not the agent believes a genuine design choice still remains after
this process, a new or reopened normative question crosses the explicit approval
gate above. The agent's conclusion that one option is uniquely coherent is useful
decision evidence; it is not self-approval.

## Recommendation format

A substantive design recommendation should normally make clear:

1. the problem being solved;
2. the relevant approaches found elsewhere;
3. their meaningful trade-offs;
4. which alternatives conflict with Protos principles and why;
5. the recommended Protos design;
6. consequences and scaling characteristics;
7. unresolved semantic questions requiring an explicit decision; and
8. the exact decision being requested from the user, including what would become
   selected/closed if approved.

## Specification authority

Normative documents under `spec/` define Protos. The implementation, tests,
examples, README, and other documentation do not override normative semantics.

Not every file in this tree is normative. Design ledgers, changelogs, agent
instructions, OPEN/PENDING material, and exploratory documents are inputs to the
design process or records of it; they do not become language semantics merely by
residing under `spec/`.

Do not redesign language semantics to make the current implementation easier.
Do not change normative behavior merely to satisfy existing tests. Do not infer
intent from historical implementation behavior when the specification says
otherwise.

If normative documents disagree, expose and resolve the inconsistency
explicitly. Do not silently select one document as convenient.

## Independent implementation test

For every normative rule, ask:

> Could two independent implementers, knowing nothing about the current
> interpreter and using only the normative Protos specifications, implement this
> feature and obtain the same observable behavior?

If the answer is no, the specification is not finished.

## The Protos tests

Before accepting a design, ask all of the following:

> Does this make the Protos universe more general, or add another special thing
> that the universe must know about?

> Is this a new rule of the Protos universe, or something that should be built
> inside that universe?

> Does the abstraction eliminate more complexity than it introduces?

> Does a program that does not use this capability avoid paying its conceptual
> and runtime costs?

> Can independent components make progress without sharing state or coordinating
> unnecessarily?

> Does the proposal cross a qualitative 0-to-1 threshold by creating a new
> category of language mechanism?

A proposal that fails one of these tests is not automatically wrong, but it
requires substantially stronger justification.

## Design smells

Stop and reconsider when reasoning relies on statements such as:

- "this object is special";
- "the runtime can just detect it";
- "except in this case";
- "because Java/JavaScript/Python/etc. does it";
- "Truffle already works this way";
- "the parser makes this easier";
- "it is easier to implement";
- "we can return null instead";
- "users will probably mean";
- "we need one global lock";
- "everything can share this singleton";
- "we can make the whole API async";
- "tests currently expect it";
- "we can document the ambiguity".

These are signals to investigate further, not proofs of incorrectness.


## Normative ownership and cross-document discipline

Every observable normative rule must have one primary owning specification
document or domain document.

Other normative documents may depend on that rule and may state a
domain-specific specialization of it, but they should reference the owning rule
rather than copy or paraphrase the complete normative contract. Repeating the
same rule in several normative locations creates multiple authorities that can
drift independently and is therefore a specification defect.

When a cross-domain interaction genuinely adds semantics, place the general rule
in its primary owner and only the additional interaction-specific rule in the
dependent domain. A reference to another document must not silently weaken,
strengthen, or reinterpret the referenced contract.

`runtime/ABSTRACT_RUNTIME.md` is informative pseudocode. It may illustrate or
cross-reference normative semantics, but it never independently defines
programmer-visible behavior and must be corrected whenever it conflicts with a
normative owner.

Specification modularization has established the primary owners. Remaining
historical duplication or stale cross-references are defects to remove; new
changes must not introduce duplicated normative authority merely to keep several
documents self-contained.

## Specification revision discipline

GITHUB028 superseded the former requirement to assign a new global
specification revision, and edit `spec/PROTOS_SPEC_CHANGELOG.md`, in every
normative commit; GITHUB034 moves consolidation from release preparation to
Pull Request finalization. Historical revisions remain unchanged.

`spec/PROTOS_SPEC_CHANGELOG.md` owns the single global consolidated
specification revision, independent of the implementation version. Its newest
entry `0.1.N` is the latest consolidated revision. The exact current
specification is identified by its source revision in Git: accepted normative
edits are authoritative as soon as they are integrated, and pending changelog
consolidation never defers normative authority or design ratification.

Individual specification documents do not carry independent revision numbers,
and no document-level or module-level revision counter exists.

Each normative change that requires a changelog entry adds, in the same commit
as its normative edits, an independent Markdown fragment under
`spec/changelog/pending/` (see `spec/changelog/pending/README.md`):

- use a meaningful, unique file name ending in `.md`, such as `D277-R1.md`;
- start with a `### <ID> — <title>` heading and identify the documents or
domains actually changed; no `#`/`##` headings and no revision number; and
- a change touching both specification and implementation adds one fragment
to each pending directory.

Fragments are non-normative historical descriptions of approved normative
changes; they never introduce specification authority.

A consolidated revision describes all accepted normative changes since the
preceding consolidation. Consolidation happens during Pull Request integration
finalization (`tools/merge_metadata/finalize.py`, `AGENTS.work/IMPLEMENTATION.md`),
which is published only after the complete FULL validation of the prospective
finalized candidate has passed (the prospective result exists only inside
isolated CI workspaces until then): when the Pull
Request carries pending normative fragments, they are consolidated in bytewise
file-name order into exactly one new `## [0.1.N+1] - DATE` entry and deleted.
`DATE` is the UTC calendar date of the committer timestamp of the unfinalized
Pull Request head, so the result is deterministic. A Pull Request without
normative fragments assigns no revision; non-normative governance or
documentation changes never advance the global specification revision.

### Specification changelog archive discipline

`spec/PROTOS_SPEC_CHANGELOG.md` is the only live specification changelog. Every
new global specification revision MUST be added there by integration
finalization, never
directly to an archive file under `spec/changelog/`. The
`spec/changelog/pending/` directory holds transient fragments, not archives.

The `PROTOS_SPEC_CHANGELOG-*.md` files under `spec/changelog/` are historical
archives and are non-normative.
They MUST NOT be modified by ordinary design, specification, implementation,
documentation, or release work. Editing an archived specification changelog
requires an explicit changelog-archive maintenance task whose purpose includes
that historical edit.

The current archive convention groups closed `0.1` revisions into blocks of
100:

- `0.1.041` through `0.1.099`;
- `0.1.100` through `0.1.199`;
- `0.1.200` through `0.1.299`; and
- `0.1.300` through `0.1.399`.

The live file owns the current not-yet-archived revision block. When assigning
the first revision of a new hundred-revision block (for example `0.1.500`),
archive
the just-completed block (`0.1.400` through `0.1.499`) under
`spec/changelog/` in the same archive naming convention, update the live
changelog's historical index, and keep the new revision in
`spec/PROTOS_SPEC_CHANGELOG.md`.

Under GITHUB034 this archiving is performed deterministically by Pull Request
integration finalization (`tools/merge_metadata/finalize.py`), never by hand:
every complete hundred-revision block strictly older than the active block is
moved byte for byte, in its existing descending order, into a newly created
archive file with the existing header, and its index link is added once. An
incomplete, duplicated or malformed block is rejected rather than partially
archived, and an existing archive is never overwritten. Archiving alone
assigns no revision. The first finalization after GITHUB034 catches up any
block left unarchived (`0.1.400` through `0.1.499`) even without normative
fragments. Ordinary Pull Requests do not edit the live changelog or modify,
remove or create archives.

Archiving is structural maintenance only: preserve the archived entry text and
ordering exactly. Do not rewrite, renumber, or redistribute historical entries
as part of unrelated normative work. A future specification series transition
must define its archive boundary explicitly rather than silently extending the
`0.1` block convention.

Git history is the authoritative exact history of an individual specification
file. Use `git log -- <path>` (and the corresponding commit diffs) when exact
per-file history is required.

Do not introduce independent per-module revision streams unless modules acquire
genuinely independent release cycles. Do not edit otherwise-unaffected
specification documents merely to synchronize metadata.

## Editing discipline

Follow the documentation editing rules in `AGENTS.work/DOCUMENTATION.md`
(minimal edits, format preservation) and the revision discipline above for
changelog updates. A semantic change must be reflected in every normative
document whose responsibility it affects.
