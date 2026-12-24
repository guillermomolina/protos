# Core Language Specification v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-09-11
Normative I/O-domain semantics are defined in `io/IO_CORE.md`. The independently granted monotonic Timing capability (monotonic coordinates, one-shot timers and Future deadline observation) is owned by [`io/TIMING.md`](io/TIMING.md).

Normative semantic-domain ownership is modularized under `semantics/`: `OBJECT_MODEL.md`, `EXECUTION_AND_CONTROL.md`, `CALLABLES.md`, `MODULES.md`, `ERRORS.md`, `VALUES_AND_COLLECTIONS.md`, `MATCHING.md`, and `CRYPTO.md` (ordinary Standard Library HMAC-SHA256; not Core or I/O). Compatibility headings retained in this document are navigation only.


The independently importable Standard Library `std:auth/jwt` is normatively owned by [`auth/JWT.md`](auth/JWT.md); reusable canonical `std:text/base64url` is owned by [`encoding/BASE64URL.md`](encoding/BASE64URL.md). Neither adds Core or Prelude bindings.

The ordinary Standard Library `std:sqlite` is normatively owned by
[`semantics/SQLITE.md`](semantics/SQLITE.md); it introduces neither a new Core
type nor a global storage capability.

The independently importable Standard Library `std:markdown` is normatively owned by
[`semantics/MARKDOWN.md`](semantics/MARKDOWN.md); it adds no Core or Prelude binding.

The independently importable ordinary Standard Library MODULE `std:xml/xml` is
normatively owned by [`semantics/XML.md`](semantics/XML.md); it introduces
neither a Core type nor a Prelude binding nor external authority.

The independently importable source-analysis Standard Library MODULEs
`std:source/lexer`, `std:source/highlight` and `std:source/parser` are owned by
[`semantics/SOURCE_ANALYSIS.md`](semantics/SOURCE_ANALYSIS.md), including the
written Surface AST contract; they add no Core or Prelude bindings.

The independently importable ordinary Standard Library MODULE `std:html` is
normatively owned by [`semantics/HTML.md`](semantics/HTML.md); it introduces
neither a Core type nor a Prelude binding nor external authority.

The independently importable ordinary Standard Library MODULE
`std:io/commands` (reusable external command descriptions and ordered byte
pipelines over an explicitly supplied execution capability) is normatively
owned by [`io/COMMANDS.md`](io/COMMANDS.md); it introduces neither a Core type
nor a Prelude binding nor execution authority.

The independently importable ordinary Standard Library MODULE
`std:terminal/screen` (explicit controlling-terminal acquisition, pending
logical cells, explicit presentation and synchronous input events) is
normatively owned by [`io/TERMINAL.md`](io/TERMINAL.md); it introduces neither
a Core type nor a Prelude binding nor ambient terminal authority.

The independently importable ordinary Standard Library MODULEs
`std:i18n/locale`, `std:i18n/catalog`, `std:i18n/translator` and
`std:i18n/plural` (canonical language tags, immutable message catalogs,
explicit ordered translation and CLDR cardinal plurals) are normatively owned
by [`semantics/INTERNATIONALIZATION.md`](semantics/INTERNATIONALIZATION.md);
they introduce neither a Core type nor a Prelude binding nor external
authority.

The independently importable ordinary Standard Library MODULE `std:clipboard`
(explicit synchronous text exchange with the CLIPBOARD selection of a Wayland
seat, with cooperative service of published text) is normatively owned by
[`io/CLIPBOARD.md`](io/CLIPBOARD.md); it introduces neither a Core type nor a
Prelude binding nor ambient authority.

The ordinary Standard Library MODULEs `std:ui` (minimal semantic widget
prototypes) and `std:ui/terminal` (keyboard-only modal and borrowed regional presentation of those
widgets on a terminal Screen) are normatively owned by
[`ui/WIDGETS.md`](ui/WIDGETS.md); they introduce neither a Core type nor a
Prelude binding nor ambient terminal authority.

The independently importable ordinary Standard Library MODULE `std:observable`
(explicit Actor-local observable values and on-demand computed values) is
normatively owned by [`semantics/OBSERVABLES.md`](semantics/OBSERVABLES.md); it
introduces neither a Core type nor a Prelude binding nor any authority.

Normative concurrency-domain semantics are defined by the modular specifications
under `concurrency/`. Non-normative unresolved concurrency design notes are archived in
[`CONCURRENCY_DESIGN.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/history/protos-docs-2026-11-15/docs/design/CONCURRENCY_DESIGN.md)
and are not a source of observable behavior.
## Language Name

The language defined by this specification is named **Protos**.

## 1. Principles

The language is an object-oriented language based exclusively on **prototypes and delegation**.

There are no classes.

Every observable value is an object. This includes numbers, strings, booleans, closures, errors, futures, execution contexts, and `null`.

An implementation may internally represent some objects using immediate values, tagged pointers, specialized memory layouts, or other optimizations, provided that these optimizations are not observable through the language semantics.

The language has a uniform execution model. There is no fundamental semantic distinction between "global code", "local variables", and "properties". Execution always takes place within contexts, and contexts are themselves objects.

The language favors objects and messages over keywords and special syntactic constructs.

Core v0.1 does not provide arbitrary custom symbolic binary operators. The
accepted symbolic source surface and its precedence are fixed by
`PROTOS_GRAMMAR.md`. Ordinary named messages/calls remain the extensibility
mechanism for user-defined behavior, and `Object.alias` does not create new
source-level operator spellings.

## 1.1 Identifier Syntax and Reserved Words

The primary normative owner of identifier lexing, Unicode/NFC requirements, reserved words, and contextual member-name syntax is `PROTOS_GRAMMAR.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## 1.2 Dynamic Typing

Core v0.1 is dynamically typed.

Slots and parameters do not carry mandatory static type declarations. A slot may hold objects with different behavior over time, subject only to the normal object-state and assignment rules.

Message validity is determined dynamically by receiver behavior and delegation. The language does not introduce overload resolution by declared argument type.

Implementations and tools may infer types, specialize code, or expose optional analysis, but such information must not change observable language semantics.

## 2. Objects

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 3. Slot Creation and Modification

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 4. Execution Context

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## Module Contexts and Top-Level Bindings

The primary normative contract formerly contained here has moved to `semantics/MODULES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 5. `this`

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 6. Unqualified Lookup

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 7. Unqualified Assignment

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 8. `super`

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 8.1 Evaluation Order

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 9. Closures

Closure syntax and mandatory syntactic desugaring are owned by
`PROTOS_GRAMMAR.md`. Closure value/capture/invocation semantics are owned by
`semantics/CALLABLES.md`. This heading is a compatibility/navigation anchor and
is not an independent normative owner.
## 10. Closures and Methods

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 11. Extracted Methods

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 12. Closures and `super`

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 13. Return Semantics

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 14. Return from Escaped Closures

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 15. `null`

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 16. Booleans

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 17. Iteration and Loops

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

Standard looping is ordinary Closure messaging: the four standard loop
selectors `whileTrue`, `whileFalse` (pre-test, receiver is the condition) and
`untilTrue`, `untilFalse` (post-test, receiver is the body) are ordinary
Closure-valued slots of `Object` (D212). Their algorithms are owned by
`semantics/EXECUTION_AND_CONTROL.md` and their slot placement by
`semantics/CALLABLES.md`. Only `whileTrue` has contextual source syntax
(`while(condition) { body }`).

## 18. Trailing Closures

Trailing-closure syntax, attachment, and mandatory desugaring are owned by
`PROTOS_GRAMMAR.md`; the resulting Closure obeys
`semantics/CALLABLES.md`. This heading is a compatibility/navigation anchor and
is not an independent normative owner.
## 19. Separators, Line Breaks, and Comments

The primary normative owner of whitespace, comments, NEWLINE tokens, separators, and continuation grammar is `PROTOS_GRAMMAR.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## 20. Object Composition

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 21. Equality and Identity

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 21.1 Fixed Symbolic Operator Surface

The accepted symbolic source spellings, precedence, associativity, and lexical
rejection rules are owned by `PROTOS_GRAMMAR.md`. Arbitrary custom symbolic
binary operators are not part of Core v0.1. The fixed surface includes the
D233-B1 bitwise and shift operators (`&`, `|`, `~` binary and unary, `<<`,
`>>`), which lower to ordinary `bitAnd`/`bitOr`/`bitXor`/`bitNot`/`shiftLeft`/
`shiftRight` message sends. This heading is a
compatibility/navigation anchor and is not an independent normative owner.
## 22. Open Objects

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 23. Closed Objects

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 24. Frozen Objects

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 25. Errors

The primary normative contract formerly contained here has moved to `semantics/ERRORS.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## 26. Futures

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 27. Asynchronous Execution

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 28. Future State, Resolution, Failure, and Adoption

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 29. Obtaining a Future's Value

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 30. Future Composition

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 31. Structured Concurrency

The normative contract formerly contained in this section has moved to `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor; it defines no independent duplicate contract.

## 32. Primitives

Expressing an operation through messages does not require its entire implementation to be written in the language.

For example, arithmetic messages may ultimately execute native arithmetic primitives.

Likewise:

```js
closure.future()
```

may ultimately invoke a scheduler primitive.

A primitive is an implementation mechanism, not an exception to the object model.

## 33. Constructs Outside the Semantic Core

The core does not require these as semantic primitives:

```text
class
extends
new

var
let
const

function

async
await

for

undefined

try
catch
throw
finally
```

`if` and `else` are not reserved words. The exact contextual expressions
`if(condition) { ... }` and `if(condition) { ... } else { ... }` are approved
(D211) and defined, with their recognition limits and their mandatory desugaring
to ordinary `ifTrue` / `ifTrueIfFalse` sends whose receiver is the eagerly
evaluated condition, by `PROTOS_GRAMMAR.md` (Optional Control-flow Sugar). Every
other spelling of `if` or `else` keeps its ordinary identifier, call, and member
meaning. Conditional execution itself remains the ordinary Boolean protocol owned
by `semantics/VALUES_AND_COLLECTIONS.md`; no conditional runtime primitive
exists.

`return` is not a reserved word. The contextual expression `return expression`
is approved (D234-B2-S1) as an exact spelling of the non-local return
`^expression`, with the same captured return home, and is defined, with its
recognition limits, by `PROTOS_GRAMMAR.md` (Contextual `return` expression)
and `semantics/CALLABLES.md` (Return Semantics). Every other spelling of
`return` keeps its ordinary identifier meaning.
`while` is not a reserved word; the exact contextual expression
`while(condition) { body }` is approved (D210-Q2) and defined, with its
recognition limits and its desugaring to the ordinary `whileTrue` send, by
`PROTOS_GRAMMAR.md`.

`match` is not a reserved word. The exact contextual expression
`match(subject) { key: action ... }` is approved (D263-C) as mandatory syntax
sugar over ordinary `caseOf`, ordinary Map construction, and ordinary Closure
creation: the subject becomes the receiver of an ordinary `caseOf` send whose
single argument is an ordinary Map construction, and each entry action is its
explicit Closure literal or an implicit parameterless Closure around the
written expression. Its recognition limits, action classification, and
desugaring are defined by `PROTOS_GRAMMAR.md` (Contextual `match` expression);
selection semantics remain owned by `semantics/MATCHING.md`. Every other
spelling of `match` keeps its ordinary identifier, call, and member meaning,
and no pattern grammar or matching runtime primitive exists.

## 34. Core Language Invariants

```text
Everything is an object.

The language is dynamically typed.

There are no classes.

Object is the unique root object and has no delegation parent.

Every other object has exactly one delegation parent.

Every delegation chain terminates at Object.

Every object may serve as a delegation parent.

An object's delegation parent cannot change after creation.

Reads may delegate.

Writes never delegate.

: creates.
= modifies.

null is the only absence value.

A missing slot is not null; it is an error.

Execution contexts are objects; their standard prototype is `Context`.

Closures capture lexical contexts by reference.

Methods dynamically receive their receiver.

Inner closures capture that receiver.

Extracted methods remain bound to their receiver.

super preserves both the receiver and the lookup origin.

^ performs a non-local return.

Errors are objects and are signaled.

Futures are objects.

Asynchrony is a property of an execution,
not a separate category of function.

Objects may be closed or frozen.

Horizontal composition does not modify the delegation chain.

Top-level bindings are slots of a module execution context: a SOURCE import yields that complete context, while a MODULE initializer's bare top-level bindings stay private and its public object exposes only the slots published with `this.Name: value`.

There is no special global-variable category.

Modules do not implicitly share mutable global state.

Actors share no mutable Protos state; any Protos object physically shared between Actors through the standard prelude is semantically immutable for the duration of that sharing.
```

## Conditional Protocol and Truthiness

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Error Signaling and Handling

The primary normative owner of Core Error signaling, dynamic handlers, matching, unwinding, and non-resumable failure semantics is `semantics/ERRORS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Module Loading, Identity, and Cycles

The primary normative contract formerly contained here has moved to `semantics/MODULES.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## Indexed Access Syntax

Indexed-expression grammar and mandatory lowering are owned by `PROTOS_GRAMMAR.md`; standard collection `at`/`atPut` behavior is owned by `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Standard Array Indexed Semantics

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility and navigation anchor; it is not a second normative owner.

## Standard Array Parallel Operations

Core defines no parallel Array operations; parallel Array algorithms are Standard Library functions of `std:collections/array`. The Core placement boundary is owned by `concurrency/PARALLEL_EXECUTION.md` §71.6. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Invocation Arguments, Defaults, Rest, and Spread

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Polymorphic Invocation and Object Construction

The primary normative contract formerly contained here has moved to `semantics/CALLABLES.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner. In summary only: `receiver(args)` always selects the ordinary member `call`; the standard `Object.call` executes a Closure receiver or, for any other ordinary receiver, sends the ordinary message `construct`; the standard `Object.construct` creates a fresh child and sends `init` (D239-C1).

## Contextual Meaning of `...`

The primary normative owner of the context-sensitive grammar and mandatory lowering of `...` is `PROTOS_GRAMMAR.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Resource Cleanup and `ensure`

The primary normative contract formerly contained here has moved to `semantics/EXECUTION_AND_CONTROL.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Numeric Equality Across Families

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Float Special Values and Identity

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Float Signed Zero Semantics

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Parameter Name Uniqueness

The primary normative contract formerly contained here has moved to `PROTOS_GRAMMAR.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Numeric Model

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Text, Bytes, and Character Encodings

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Prefix Operators and Protocol-Based Negation

The primary normative owner of prefix-operator syntax and mandatory message-send lowering is `PROTOS_GRAMMAR.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## String Literal Semantics

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## String Indexing, Mutability, and Encoded Representations

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Maps, Hashing, and Key Equality

The primary normative contract formerly contained here has moved to `semantics/VALUES_AND_COLLECTIONS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Future Cancellation

The primary normative owner of Future cancellation state, `cancel()`, cancellation
boundaries, unwind effects, and cancelled-result observation is
`concurrency/FUTURES_AND_TASKS.md`; standard Error construction/category semantics
are owned by `semantics/ERRORS.md`. This heading remains as a
compatibility/navigation anchor and is not an independent normative owner.

## Future Failure and Dynamic Error Context

The primary normative owner of Future failure recording, observation, and dynamic-handler boundaries is `concurrency/FUTURES_AND_TASKS.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Concurrency Memory Semantics

The primary normative owner of the applicable Actor-local task, Actor-isolation, completion-visibility, and isolated-P boundary contracts is `concurrency/FUTURES_AND_TASKS.md`, `concurrency/ACTORS.md`, and `concurrency/PARALLEL_EXECUTION.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.

## Core Reflection

The primary normative contract formerly contained here has moved to `semantics/OBJECT_MODEL.md`. This heading remains as a compatibility/navigation anchor and is not an independent normative owner.
