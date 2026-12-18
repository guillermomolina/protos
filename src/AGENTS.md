# Protos source

Apply root AGENTS.md and AGENTS.work/IMPLEMENTATION.md. Report ambiguity,
contradictions, excessive cost or apparent infeasibility before deviating
from the spec. Route any observable optimization trade-off through AGENTS.work/DESIGN.md.

## Engineering

- Preserve semantics across representation, caching, compilation, dispatch,
  scheduling and synchronization. Keep host and Truffle details behind
  semantic boundaries. Special objects, caches and sentinels must have no
  observable identity unless specified.
- Pay only for capabilities in use. Measure and justify unavoidable
  cross-cutting costs. Keep single-threaded and local paths free of
  unnecessary concurrency or distributed machinery. Prefer independent
  progress and local state. Minimize coordination, global locks, shared
  mutation and blocking. Avoid forced asynchrony, lock-free complexity
  and background workers when simple synchronous operations suffice.
- Reuse layers without overloading them. Use clear names and control flow,
  accurate comments and established style. Introduce no lint, compiler,
  static analysis or formatting errors. Suppress only genuinely inapplicable
  warnings, narrowly and with a clear reason.
- When selecting checks, follow AGENTS.work/VALIDATION.md. Default src/main to executable impact
  and src/test to test impact. Classify by actual behavior across paths.
  Test specified semantics, including equivalence to the same node's
  generic/uncached specialization. Establish correctness and tests before
  further specialization. Never fall back to message sends or retired paths.

## Language boundaries

- Core bootstrap only supplies irreducible host machinery. Implement
  expressible Core behavior in protos/lib/core/ through ordinary Protos
  mechanisms. Expose host primitives through ordinary protocols wherever
  possible. Mark temporary Java scaffolding and never extend it to new
  standard families for convenience. Architecture reference in
  guillermomolina/protos-project-docs at
  docs/project/architecture/CORE_BOOTSTRAP_ARCHITECTURE.md.
- Keep lexer, tokens, parser, semantic AST, validation, Truffle lowering
  and runtime distinct. Parse exactly the grammar, including significant
  newlines, precedence, associativity, fixed operators, contextual "...",
  trailing closures, indexing and assignment. No automatic semicolon
  insertion. Separate semantic rejection from syntax where possible.
- Follow normative owners over runtime pseudocode. Never expose Java null
  as Protos null, use reference equality for specified value identity,
  or leak differing collection, numeric, string or threading semantics.
  Translate internal exceptions to specified conditions at boundaries.
- Prefer standard Truffle mechanisms for specialization, frames,
  instrumentation, interop and optimization. Localize framework details.

## Truffle implementation precedent (inviolable)

These rules are inviolable for every Java production change under `src/main/`.
No task, deadline, convenience or Protos-specific property overrides them.

1. **Copy precedent; never invent.** Every Java production mechanism (node
   shape, specialization, annotation, cache, profile, frame/slot layout,
   inline cache, call protocol, object storage, interop) MUST copy an existing
   solution from another Truffle language, primarily GraalJS (Bytecode DSL
   version), TruffleRuby and GraalPy. Before proposing a production change,
   identify the equivalent method, annotation and behavior in one of those
   implementations and state it in the report. A change without verifiable
   equivalent precedent does not enter the patch.
2. **Primitive types.** Protos uses only `long`, `double` and `boolean` as
   primitive representations. Do not introduce `int`, `float`, `short`,
   `byte` or `char` specializations as Protos value representations.
3. **Message syntax, internal execution.** `if`, `while`, `until`, `&&`,
   `||`, `!`, arithmetic and comparison operators, `at`, `atPut`, slot
   access, object creation, Arrays, `each`, `for`, `caseOf`, `match` and
   similar constructs keep message syntax and message semantics, but their
   ordinary execution MUST be internal, specialized and optimizable by
   GraalVM, with no message send on the hot path. That Protos allows
   suspension or slot modification is not a reason to deviate: other Truffle
   languages support equivalent dynamism with the same techniques (assumptions,
   shape checks, invalidation, deoptimization).
4. **No reintroduction of legacy infrastructure.** The previous Protos
   execution infrastructure MUST NOT return, including through fallbacks,
   slow paths, alternative routes or compatibility shims. The reference
   resolution for hot-path problems is I115 together with
   `protos/examples/algorithms/bubble-sort.protos`.
5. **No removal or bypass.** Do not remove existing infrastructure copied
   from other Truffle languages, and do not add mechanisms that avoid using
   it.
6. **Naming and comments.** Java production identifiers (variables, classes,
   enums, constants, methods) and comments MUST NOT reference work items
   (`Ixxx`, `PLATxxx`, `PERFxxx`, ...); test code may. Production code and its
   comments MUST NOT mention other Truffle languages; precedent is cited in
   the report and Pull Request description, not in the source.
7. **KISS and pay as you grow.** Copy the smallest precedent that solves the
   current need. Do not build speculative frameworks, registries or layers.

When no precedent can be found, or a rule conflicts with the specification,
STOP and report it; do not improvise.

## Guest execution backend and Java execution tests
<!-- AUD012 PLAT035 BYTECODE-ONLY-EXECUTION -->

PLAT035 establishes Truffle Bytecode DSL as the only executable Protos backend.
The canonical AST remains the backend-independent semantic representation; it is
not an executable fallback.

The retired executable-AST backend, including `CanonicalToTruffleLowerer`,
`ProtosExpressionNode`, `ProtosRootNode`, `ProtosRootFactory`,
`ProtosExecution`, and the associated legacy execution-node tree, MUST NOT be
reintroduced.

Production and production-representative guest execution must run inside the
appropriate initialized Polyglot/Process execution context and use the canonical
Bytecode-backed execution boundary. Source-backed closures must execute through
a CallTarget owned by the language instance of the entered compatible Truffle sharing layer. Compatible Contexts
belonging to that same language instance may reuse executable roots, CallTargets
and immutable executable metadata. A CallTarget belonging to another language
instance or Engine must not be entered directly; resolve the executable through
the destination language. Context, Process, Actor, lexical, module and capability
state remain isolated.

Declared native builtins follow the same executable ownership rule.
Each builtin implementation has an inert static declaration identifying
its Language-owned root. Compatible Contexts share that root and its
CallTarget, not the native body instances or installation state.

Builtin dispatch uses effective root identity for direct-call caches and
indexed Language-owned root access for megamorphic calls. Concrete
builtin kernels are created through NodeFactory and adopted by their
owning roots. Root cloning preserves the executable declaration but
creates independent adaptive nodes.

Externally supplied native callbacks use dedicated wrapper declarations
and retain their actual callable bodies as invocation-owned state.
Globally published Closures must not retain Engine-owned executable
roots or CallTargets.

`ProtosSourceCompiler` itself is not globally forbidden: compiler/frontend,
backend, compile-only, architecture, or other explicitly bounded implementation
tests may legitimately exercise it. New direct Java guest-entry paths must not be
introduced merely for convenience. Ordinary Java semantic tests that need real
guest execution should use the established hosted/test execution boundary unless
the test is explicitly about a lower-level compiler or execution component.

`scripts/legacy_execution_guard.py` is the fail-closed repository prevention
gate for growth of direct/legacy execution dependencies and for reintroduction
of the retired executable-AST backend. Do not weaken, bypass, or reset that gate
to accommodate a new dependency; classify and justify the execution path or use
the canonical Bytecode-backed boundary.
