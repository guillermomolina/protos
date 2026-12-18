# Implementation

Apply root AGENTS.md. For behavior changes follow its investigation order.
Verify historical claims against the current revision. Search by concept,
symbol and dependency beyond prompt hints. Follow relevant references.
Report conflicting clauses and compatibility consequences. Difficulty,
expense or missing local tools never justify skipping an available audit,
changing semantics or inventing a publication path. Preserve the current
specification even during 0.1. Report accidental behavior that contradicts it.

## Read on demand in AGENTS.work/

- Assess scope before coding and throughout. For large, risky, uncertain
  or expanding work, read DECOMPOSITION.md before proceeding. Split
  automatically at independently valid boundaries when warranted.
- Experimental I190-A frontend, seed or launcher work → BOOTSTRAP.md.
- Before validation or selecting coverage → VALIDATION.md.
- Implementation versioning and changelog, including integration
  finalization and archive policy → VERSIONING.md. Ordinary PR fragments
  follow changelog/pending/README.md.
- Publication → PUBLICATION.md. Durable records also require REFERENCE.md (DOC002).

## Implementation blockers

`guillermomolina/protos-project-docs:docs/project/registries/IMPLEMENTATION_BLOCKERS.md`
is the durable project-record ledger for implementation work that cannot proceed
without unresolved normative semantics. It records implementation state only;
it is not part of the Protos specification.

When implementation work reaches a semantic dependency that is not normatively
closed or otherwise precise enough to implement without guessing:

- do not invent the missing semantics;
- do not block unrelated implementation work;
- add or update a blocker in the ledger;
- give the blocker a stable identifier;
- identify the blocked implementation area;
- state the exact normative dependency;
- identify the specification documents or sections that own the decision;
- state an objective, verifiable unblock condition;
- record what implementation work may safely continue independently.

A blocker must be based on a normative condition, not on a predicted revision,
commit SHA, implementation strategy, agent-specific memory, or expected wording
of a future specification change.

Before beginning implementation work, inspect the ledger.
Re-check every relevant `BLOCKED` or `READY` entry against the current normative
specification on the current `main` branch of `guillermomolina/protos`.
Never rely on the specification state that existed when the blocker was
recorded.

If a `BLOCKED` entry's unblock condition is now satisfied, mark it `READY`,
re-audit the affected semantics against the current specification, and resume
the work when it is within the current task or when no higher-priority
independent work takes precedence.

When the blocked implementation is completed, superseded, or no longer
applicable, mark the entry `CLOSED` and briefly record why. Do not delete closed
entries merely to hide project history.


## Dependencies

Avoid adding dependencies when the functionality is small and reasonably implementable within the project.

Before adding a dependency, check whether the JDK, GraalVM/Truffle platform, or an existing project dependency already provides the required functionality.

Do not upgrade Java, GraalVM, Truffle, build tooling, parser libraries, or other foundational dependencies as part of unrelated work.

Keep GraalVM and Truffle versions deliberately pinned and compatible.

Dependency changes that affect the language implementation architecture should be explained before they are made.

## Source file size

Keep hand-written source files focused and reasonably small.

When a source file reaches approximately 600 lines, assess whether it contains separable responsibilities.

Do not normally let a hand-written source file exceed 800 lines; split it into cohesive components before adding substantial new code.

These thresholds are guidelines rather than mechanical limits.

Split by semantic or architectural responsibility, not into arbitrary numbered fragments.

Existing oversized files do not have to be split for a small unrelated change.

Generated files, vendored code, lock files, fixtures, and primarily declarative data are exempt.

## Consistency and reuse

Before implementing or changing a feature, inspect nearby code and comparable features to identify established project patterns.

Prefer extending existing lexer, parser, AST, runtime, protocol, and Truffle abstractions over introducing parallel implementations.

New work must fit the conventions of the layer being modified.

Keep responsibilities clear between:

- lexical analysis
- parsing
- semantic AST
- semantic validation
- runtime object model
- invocation and dispatch
- execution contexts
- Truffle execution
- standard protocols
- host interoperability

Do not move behavior between these layers merely for convenience if doing so obscures the semantic model.

## Source-code documentation

Documentation for new or materially changed code is proportional: explain what
the code alone cannot.

New or materially changed code MUST document:

- public APIs and externally observable contracts where the code itself does
not make the contract sufficiently clear;
- non-obvious invariants, constraints, edge cases, and semantic assumptions;
and
- implementation decisions whose rationale would not be evident to a future
maintainer.

Do not add comments or documentation that merely restate self-explanatory
code. Documentation must explain contracts, constraints, or rationale rather
than narrate implementation syntax.
