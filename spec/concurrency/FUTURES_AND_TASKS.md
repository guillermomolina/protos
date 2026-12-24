# Protos Futures and Tasks v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-10-25

This document is the primary normative owner of Core Future and task semantics
that have been migrated out of `../PROTOS_LANGUAGE_SPEC.md` and the
now archived
[`CONCURRENCY_DESIGN.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/history/protos-docs-2026-11-15/docs/design/CONCURRENCY_DESIGN.md).

During modularization, legacy section numbers are retained where useful so
existing citations remain understandable. Compatibility headings left in the
former monolithic documents are references only and do not define duplicate
normative authority.

## 26. Futures

`Future` is the standard prototype object for Core Future values and delegates
directly to `Object`. Every Future object produced by a Core Future-producing
operation has `Future` as its immediate delegation parent unless that operation
explicitly specifies a different standard parent relation. Future state,
ownership, producer kind, cancellation, or distribution never inserts another
Protos-visible ancestor.

There are no `async` functions and no `await` keyword.

An ordinary function may simply return a Future.

Returning a Future from an ordinary synchronous invocation does not itself create,
close, transfer, re-parent, or wait a structured-concurrency ownership
scope, and does not make that synchronous invocation a Task. Structured ownership
is defined in §24: when a current Task exists, newly started task-backed
asynchronous work belongs to that Task's structured execution scope, and
synchronous Closure and method activations executing within it remain in that
scope; when an Actor-local execution has no current Task, newly started
task-backed asynchronous work belongs to the root asynchronous scope of that
Actor incarnation. A Future that has no producing Task is governed exclusively
by the contract of its producer and does not acquire a structured ownership
relation. Ownership belongs to the
producer of the asynchronous work, never to a returned value merely because that
value is or contains a Future. A pending Future can therefore cross an ordinary
synchronous return immediately while its task-backed producer, when any, remains
owned by the structured execution scope or Actor-incarnation root asynchronous
scope in which it was started.

### Future result identity

Unless the normative contract of a Core-standard operation expressly says that
its Future result is an already-existing Future object, every successfully
dispatched invocation that produces a Future as its operation result produces a
fresh standard Future identity belonging to that invocation. Futures produced
by distinct such invocations are therefore distinct under `===` and `!==`, have
their own identity as observed by `identityHashOf` and `IdentityMap`, and do not
become the same Future merely because they have the same producer, arguments,
logical operation, immediately known outcome, or eventual terminal outcome.

This rule applies equally when the produced Future can be terminal immediately.
An implementation must not reuse a cached resolved, failed, or cancelled Future
as the result identity of distinct invocations, and it must not share one pending
result Future between distinct invocations. Consequently, cancellation,
continuation attachment, waiting, or other Future-local observation of one such
result cannot act on another invocation merely through accidental Future
aliasing.

Fresh Future identity is distinct from the identity of the eventual outcome.
Resolution and adoption retain the value/Error identity rules specified below;
creating distinct result Futures does not by itself require copying, cloning, or
freshening the values or Errors that those Futures eventually observe.

The rule does not apply when an operation's normative contract expressly returns
a pre-existing Future, including a Future receiver or another Future supplied or
obtained under that contract. Such an operation preserves the identity required
by its own result rule rather than manufacturing a replacement Future merely
because the result happens to be a Future.

Freshness is semantic, not an allocation prescription. Implementations may use
scalar replacement, allocation elision, virtualization, pooling, shared immutable
backing, canonical terminal-state representation, cached completion metadata, or
other internal sharing provided all Protos-observable Future identities and
Future-local effects remain exactly as specified.

## 27. Asynchronous Execution

A closure may request asynchronous execution:

```js
work: () => {
    calculate()
}

resultFuture: work.future()
```

`future()` is a visible message whose fundamental implementation reaches a runtime primitive.

### Resolver lookups are operation Futures, not Tasks

A `Resolver.lookupAddresses(name)` call (`../io/NETWORK.md` §14, D223-A1) returns an ordinary I/O operation Future owned by the calling Actor's execution domain. It does not spawn a Task, start asynchronous guest execution, or enter the caller's structured-concurrency scope as a child. Waiting on it, cancelling it, and observing its outcome follow the existing Future rules of this document and the commitment rules of `../io/IO_CORE.md` §4: its outcome is settled only in the owning Actor domain, pre-commit cancellation yields the ordinary `cancelled` outcome, and host name-service workers never execute guest code or settle the Future directly.

### Ordinary ownership of `future`

The standard `future` selector is the ordinary local Closure-valued
`Object.future` slot specified by `../semantics/CALLABLES.md`. Ordinary lookup,
reflection, extraction, shadowing/override behavior, and the semantic-Closure
receiver-domain check are owned there. In particular, merely finding the
inherited selector does not make a non-Closure receiver a Closure; if the
standard behavior is selected for such a receiver, its invocation fails under
that receiver-domain contract before this section creates or schedules work.

This section owns the behavior after that standard receiver-domain validation:
a valid Closure receiver requests the asynchronous execution described below and
returns the corresponding Future. Reaching scheduler/runtime primitives is
implementation machinery and does not replace the ordinary `Object.future` slot
or its observable lookup behavior.

Conceptually:

```text
closure
   ↓
create pending Future
   ↓
create/schedule closure execution
   ↓
return Future immediately
```

The same closure may execute synchronously:

```js
result: work()
```

or asynchronously:

```js
future: work.future()
```

Asynchrony belongs to **the execution of a closure**, not to its definition.

### Cancellation of asynchronous execution

Cancellation of Future-producing asynchronous work is a concurrency-domain
facility. The normative semantics of `Future.cancel()`, cooperative cancellation,
portable observation boundaries, cancellation-runnable suspended/pre-start work,
resume precedence, cleanup, and producer-specific commitment boundaries are owned
by `FUTURES_AND_TASKS.md` §23 and the structured-unwind rules of §24.

The language-level fact that `closure.future()` requests asynchronous execution
through an ordinary message is unchanged. No additional cancellation syntax,
asynchronous exception mechanism, or hidden implementation-selected checkpoint is
introduced by this language specification.

## 28. Future State, Resolution, Failure, and Adoption

This section is the primary normative owner of the Core v0.1 Future
state/resolution model.

A Future has exactly one of four states:

```text
pending
resolved(value)
failed(error)
cancelled
```

`pending` is the only non-terminal state. `resolved`, `failed`, and `cancelled`
are terminal. The first terminal transition is stable: later producer,
completion, cancellation, or adoption bookkeeping cannot rewrite the Future's
terminal outcome.

Normal completion with an ordinary non-Future value resolves the Future with
that value. Unhandled asynchronous failure fails the Future with the applicable
`Error`; there is no separate promise-rejection mechanism.

### Domain-local failure preserves Error identity

When a Future becomes failed with an `Error` already belonging to the same
Protos value/isolation domain as that Future, the Future records that exact Error
object. Failure recording does not clone, wrap, snapshot, reconstruct, or
otherwise substitute it.

Consequently, later observations that re-signal the stored failure use that same
domain-local Error object. This identity rule does not preserve producer control
state, dynamic handlers, activation frames, continuations, return homes, or
resumption authority.

Boundary-specific transformation happens before failure is recorded in the
receiving Future. In particular, P first transfers/reconstructs an Error into the
caller domain and then fails the caller Future with that transferred object.
Actor-fatal Errors do not implicitly cross Actor boundaries.

### Future resolution adopts Future outcomes

When Future resolution is given another Future instead of an ordinary value, the
destination adopts the source Future's eventual terminal outcome rather than
resolving to a nested Future.

While the adopted source is pending, the destination remains `pending`.
Adoption bookkeeping is not a fifth Future state and is not a language-visible
slot or object category.

Adoption mirrors the source terminal outcome exactly:

```text
source resolved(value) -> destination resolved(value)
source failed(error)    -> destination failed(error)
source cancelled        -> destination cancelled
```

Resolution uses the same resolved value object. Failure uses the same Error
object when both Futures are already in the same value/isolation domain, subject
to the boundary rule above. Propagating an adopted terminal outcome does not
invoke ordinary Protos transformation or handler code merely to perform that
propagation.

Adoption transfers only eventual outcome. It does not transfer Future identity,
task identity, or structured ownership. It creates no upstream
cancellation: cancelling an adopting destination never requests cancellation of
the adopted source and never changes that source's ownership.

Adoption is a cancellation-aware pending operation under the cancellation rules
owned by `FUTURES_AND_TASKS.md` §23. If destination cancellation and
adopted-source completion race, the first terminal transition of the destination
wins; later bookkeeping has no effect.

Future-adoption cycles are invalid. Direct self-adoption and any transitive
pending adoption that would make the destination reachable from the source's
adoption chain fail the destination with a fresh standard
`FutureResolutionCycle` failure occurrence. `FutureResolutionCycle` delegates
directly to `Error`; creation and identity of the Error instance are owned by
`../semantics/ERRORS.md`. A cycle must not remain implementation-dependently
pending.

Implementations may represent adoption with callbacks, dependency nodes, waiter
lists, graph edges, or another mechanism. Such bookkeeping must not execute
ordinary Protos code inline merely because the source Future becomes terminal.

## 29. Obtaining a Future's Value

This section is the primary normative owner of the Core v0.1
`Future.value()` observation semantics.

```text
future.value()
```

observes the Future's stable state defined in §28.

For a resolved Future, `value()` returns the resolved value immediately.

For a failed Future, `value()` signals the exact stored domain-local `Error`
object in the consumer's then-current dynamic handler context. This is a new
non-resumable signaling event at the consumer observation point. It is not a
continuation of the producer's original signaling operation and carries no
producer stack frame, handler frame, continuation token, return home, or other
resumption authority.

If a consumer handler handles that re-signaled Error, the handler result belongs
only to the consumer-side handling boundary. It cannot resume, retry, or inject a
value into the producer computation that originally failed. Repeated observations
of the same failed Future are repeated consumer-side signaling events and
re-signal the same stored Error object, subject to the value-domain boundary
rules of §28.

### Cancelled Future observation

`Cancelled` is a standard Error prototype and standard-prelude binding delegating
directly to `Error`.

A cancelled Future stores only the `cancelled` terminal state; cancellation does
not store a `Cancelled` Error object in the Future.

Each call to `value()` that observes a cancelled Future creates a **fresh standard
failure occurrence** whose Error instance delegates directly to `Cancelled`, then
signals that fresh instance in the consumer's then-current dynamic handler
context under `../semantics/ERRORS.md`. The `Cancelled` prototype itself is never
implicitly signaled by cancellation observation.

Consequently, two distinct observations of the same cancelled Future receive
distinct Error identities, while each individual handler receives the exact
fresh Error object created for that observation. Each observation is a new
non-resumable signaling event; it does not resume or recreate the cancelled
producer computation.

This cancellation-observation Error is distinct from the Future's `cancelled`
terminal state: the state is stored on the Future, while the fresh `Cancelled`
instance exists only as the Error outcome of that particular `value()`
observation unless ordinary program references keep it reachable.

### Pending Future observation and lost-wakeup exclusion

For a pending Future, `value()` explicitly suspends the current execution until
that Future becomes terminal or the waiting task observes its own cancellation.
Suspension does not require blocking an operating-system thread.

The decision to suspend and registration of the waiting continuation are
semantically atomic with respect to the Future's first terminal transition.
There is no interval in which `value()` has committed to waiting because it saw
`pending` while the Future can become terminal without either observing that
waiter or causing the attempted suspension to observe the terminal state.

Equivalently, every conforming implementation must ensure one of these outcomes:

```text
Future terminal transition happens first
    -> the consumer does not remain suspended on that Future

waiter registration happens first
    -> that terminal transition makes the registered consumer eligible to resume
```

When a Future makes its first terminal transition, every still-live continuation
registered as waiting on that Future becomes eligible to resume. One waiter must
not be skipped merely because another waiter is also registered. Terminalization
must clear or make inert the pending waiter registrations so a terminal Future
does not retain suspended continuations indefinitely.

A waiter becoming eligible does not imply immediate execution and does not create
a global ordering among independent runnable work. Implementations may use locks,
CAS, generation counters, register-then-recheck, callbacks, waiter nodes, queues,
condition variables, or another mechanism. Spurious internal wake-ups are
permitted only when semantically invisible; lost terminal notifications and
duplicate semantic resumptions are not.

### Interaction with waiting-task cancellation

Calling `value()` is an explicit suspension point, so a task-backed consumer is
subject to the cooperative cancellation semantics owned by
`FUTURES_AND_TASKS.md` §23.

If cancellation of the waiting task is already pending at the suspension
boundary, cancellation is honored instead of installing a live waiter. If the
task is already suspended and cancellation is requested later, the task becomes
cancellation-runnable without waiting for the observed Future to complete.

Before a suspended task resumes ordinary Protos code or receives a successful
`value()` result, the ordinary resume cancellation boundary applies. Therefore,
if the observed Future becomes terminal and the waiting task also has cancellation
pending at that resume boundary, cancellation of the waiting task wins for that
consumer. The observed Future retains its own terminal outcome unchanged.

Cancelling one waiting task never calls `cancel()` on the observed Future and
does not affect other waiters on that Future.

A non-task-backed execution context that is otherwise permitted to suspend may
also call `value()`. It is not manufactured into a hidden task-backed Future
merely to wait; it waits under its enclosing lifecycle and has no task
cancellation flag to consult.

### Suspension in a Process without guest thread creation

This subsection is the normative owner of D306-A. It applies to a Process
whose host does not permit guest thread creation (`../io/PROCESS_IO.md`,
Embedding network grant and thread policy). Such a host gives the
implementation no execution capacity that may preserve a suspended guest
execution, and the implementation must not introduce a hidden thread that
executes guest code to obtain one.

It does not apply to a host-initiated entry ("Suspendible host-initiated
RootActor entries" below), which waits on the host's own calling thread. It
applies to every other execution of that Process that reaches an explicit
suspension point, including a Task, a `then()` continuation and guest code
invoked by a runtime-owned operation. A callback of a synchronous foreign
operation remains governed exclusively by "Synchronous foreign callbacks and
the current Task" below.

1. An explicit suspension point whose prerequisite is already satisfied
   completes normally. In particular, `value()` on a terminal Future does not
   suspend.
2. When the operation would actually suspend, the cancellation-first rule of
   "Interaction with waiting-task cancellation" applies first: a pending
   cancellation of the waiting task is honored instead.
3. Otherwise the operation signals a fresh standard failure occurrence of
   category `Error` (`../semantics/ERRORS.md`) at that point, before the
   suspension commits. No waiter is installed, the observed Future and its
   other waiters are unaffected, and no Task, thread or continuation is created
   to avoid the failure.
4. The signaled Error follows the ordinary rules: it may be handled within the
   execution, it fails a task-backed Future when it escapes the task, and it is
   fatal under `ACTORS.md` §24C when it escapes an Actor turn. Cleanup that
   would suspend during a cancellation unwind fails in the same way, under the
   cleanup rules of §24.
5. Whether this subsection applies is fixed by the host's thread policy for the
   lifetime of the Process. It does not depend on scheduling, load, timing or
   the identity of the Future's producer. Whether a particular observation
   actually suspends does: it depends on whether the observed Future is already
   terminal, and therefore on the execution order of independent work, which
   remains unspecified (`ACTORS.md` §7). A program whose observations need not
   suspend under every order may therefore complete under one conforming
   execution order and signal this Error under another.

Runtime-owned operations may still wait internally for their own lower
operations; such waits are not explicit suspension points of guest code and
are not governed by this subsection. This subsection standardizes no thread,
carrier or continuation mechanism.

In such a Process, `Closure.parallel(...)` returns an already terminal Future
(`PARALLEL_EXECUTION.md` §71.7D), so observing that Future completes under
rule 1. Suspension points inside the isolated computation are governed by this
subsection.

### Suspendible host-initiated RootActor entries

A host-initiated entry is a synchronous invocation of Protos code by the
embedding host from outside any Protos execution. In a standard Polyglot
embedding (`../io/PROCESS_IO.md`, Standard Polyglot embedding bootstrap and
authority), every host evaluation of a source, including the first one, which
initializes the RootActor's initial module, and every invocation of an extracted
Protos Closure through the standard Polyglot execute operation is such an entry,
under the same rules. A host-initiated entry is not a callback invoked by a synchronous foreign
operation within the dynamic extent of Protos code; that case remains governed
exclusively by "Synchronous foreign callbacks and the current Task" below.

Such an entry executes in the RootActor as a synchronous RootActor entry
(`ACTORS.md` §24C) and is a non-task-backed execution context permitted to
suspend at explicit suspension points, including `value()` on a pending Future.
The following rules apply:

1. From the host's perspective the entry remains synchronous: it returns only
   the entry's final result, or propagates only its final failure, after the
   guest computation has completed or terminated.
2. A suspension preserves the guest continuation and resumes it at the
   suspension point. Resumption never re-evaluates expressions that completed
   before the suspension point and never duplicates their effects.
3. The absence of a task does not by itself prevent an explicit suspension.
   The pending-observation, lost-wakeup, and eligibility rules of this section
   apply unchanged.
4. Permission to suspend imposes no cost on entries that do not suspend. An
   entry is not required to allocate a task, root task, scheduler, waiter,
   rich activation, or suspension machinery merely because it could suspend.
5. A suspended entry waits under the lifecycle of its Process and of the
   embedding Context. It has no task cancellation flag. Process termination,
   including termination caused by closing the Context, ends the wait: the
   suspended continuation is never resumed and no guest code executes after
   the terminal boundary (`../io/PROCESS_IO.md` §28). The host observes the
   entry as terminated rather than as a successful result.
6. Suspension of the entry neither cancels nor otherwise affects the observed
   Future, whose terminal outcome remains governed by §28; other waiters are
   unaffected.
7. A suspended entry retains exclusive custody of host entry into the
   RootActor: a further host entry attempted before it completes or is
   terminated remains subject to the unsafe-concurrent-entry rule of
   `../io/PROCESS_IO.md`. It releases execution exclusivity of its suspended
   guest segment only: other eligible guest segments of the same RootActor,
   including the producer of the observed Future, may execute, one at a time
   and under ordinary Actor-local exclusivity. The existing weak-fairness rules
   apply under their ordinary prerequisites; no latency bound, execution order
   or preemption is introduced (`ACTORS.md` §24D). Actor-local mutable state may
   therefore change between the suspension and the resumption, as across any
   other explicit suspension point. No other guest segment of the RootActor
   executes concurrently with the resumed entry. Other Actors and isolated
   parallel work continue to make independent progress as their own rules
   permit.
8. An Error that escapes the entry's outermost dynamic handler boundary,
   including one signaled by a resumed observation, follows the fatal RootActor
   rule of `ACTORS.md` §24C and §32.
9. The entry does not materialize a Task merely by entering Protos. If it
   starts task-backed asynchronous work, that task belongs to the root
   asynchronous scope of the RootActor incarnation (§24). Returning a Future
   from the entry neither waits for its terminal state nor closes its
   ownership. Tasks of the same RootActor may execute while the entry is
   suspended only as rule 7 permits. An entry yields the RootActor only at an
   explicit suspension point that actually suspends, and no auxiliary task is
   created to represent the entry or its wait.
10. Returning or failing does not by itself make the entry wait for, or cancel,
    asynchronous work it started. In a standard Polyglot embedding, no guest
    code of the RootActor executes between host entries, except the cleanup that
    termination requires: eligible RootActor work, including
    the delivery of completed I/O to its Futures, advances only while an entry
    is suspended (rule 7). An entry that never suspends advances none of it. A
    Future of the RootActor may therefore remain pending indefinitely, and its
    work may never start, when no later entry suspends. An idle host is not a
    scheduling point for `ACTORS.md` §7. An Error that escapes the entry keeps
    the consequences of rule 8, and termination keeps its required cancellation
    and cleanup (§24). Other Actors and isolated parallel work are not
    restricted by this rule.

Illustrative cases (descriptive, not Protos syntax):

- **Non-suspending entry starting work.** A host entry calls
  `work.future()` and returns the Future. The task belongs to the RootActor
  incarnation's root asynchronous scope; the entry returns without waiting for
  it; no implicit RootTask exists. If the RootActor incarnation later
  terminates, the pending task receives a cancellation request and termination
  waits for its unwind and cleanup.
- **Evaluation starting work.** A host evaluates a source that calls
  `work.future()` and does not observe the Future. The evaluation returns while
  the task is pending. The task executes when a later entry suspends, for
  example by calling `value()` on that Future or on any other pending one.
- **Suspended entry.** A host entry starts a RootActor task and then calls
  `value()` on its Future. The entry suspends, the task becomes able to execute
  in the RootActor, and its completion makes the entry eligible to resume. The
  resumed entry observes any Actor-local state the task changed. Another host
  entry attempted meanwhile is still rejected.

This section standardizes no host thread, carrier, lock, waiter structure,
task representation, or continuation mechanism; an implementation may block
the calling host thread, park a continuation, or use any other mechanism that
preserves these observations.

### Persistent CLI REPL execution and suspension

This subsection is the normative owner of D298-C2-R1 for execution and
suspension. It applies only to the persistent interactive REPL of the
standalone command-line launcher (the **CLI REPL**), whether its command input
arrives through a terminal or through a stream or programmatic route. It is
independent of
"Suspendible host-initiated RootActor entries" above (HOST-FUT-1) and of
"Actor initialization suspension" below: it neither grants nor receives their
permissions, and rules 1–10 of HOST-FUT-1 continue to govern standard Polyglot
embedding entries. Input authority of the CLI REPL is owned by
`../io/PROCESS_IO.md` §22 and §25; its recovery boundary by `ACTORS.md` §24C;
its lexical context by `../semantics/MODULES.md`.

1. **One session.** A CLI REPL session has exactly one Protos Process, one
   RootActor incarnation and one persistent non-importable lexical context
   (`../semantics/MODULES.md`). A **submitted unit** is one complete unit of
   command input accepted by the REPL. Every submitted unit executes in that
   RootActor incarnation against that exact lexical context. Incomplete input
   and input that fails to parse execute no guest code.
2. **No implicit structure.** Executing a submitted unit creates no implicit
   Task, RootTask, synthetic Closure or separate structured scope. Task-backed
   asynchronous work started while no Task is current belongs to the existing
   root asynchronous scope of the RootActor incarnation (§24). Returning or
   displaying a Future as the result of a submitted unit neither observes,
   cancels, detaches nor waits for it.
3. **Progress between inputs.** While the REPL waits for further command input
   and no submitted unit is executing or suspended, eligible Actor-local Tasks,
   continuations and runtime-owned completions of the RootActor may execute,
   independently of whether more input arrives. The existing weak-fairness
   rules apply under their ordinary prerequisites. No latency bound, ordering
   relative to input arrival, or preemption is introduced (`ACTORS.md` §24D).
4. **Suspension.** A submitted unit may suspend at an explicit suspension
   point, including `value()` on a pending Future. The pending-observation,
   lost-wakeup and eligibility rules of this section apply unchanged.
5. **Custody and exclusivity during suspension.** A suspended submitted unit
   retains exclusive custody of the REPL submission: no second submitted unit
   and no concurrent arbitrary host entry is admitted until it completes or is
   invalidated. It releases execution exclusivity of its suspended guest
   segment only: other eligible guest segments of the same RootActor,
   including the producer of the observed Future, may execute, serially and
   under ordinary Actor-local exclusivity. Suspension does not unwind the unit:
   no handler is selected, no `ensure` block runs and no return home is exited
   because of the suspension.
6. **Exactly-once resumption.** When the observation becomes eligible to
   resume, the exact suspended continuation resumes once. Expressions that
   completed before the suspension point are not re-evaluated and their effects
   are not duplicated. Result identity, re-signaling of a failed Future's
   Error, fresh `Cancelled` observations (§28, Cancelled Future observation),
   return homes, `ensure` continuity and ordinary Future ownership are
   preserved exactly as for any other suspended observation. Committed cleanup
   is never undone, and suspension changes no Future ownership.
7. **Synchronous foreign callbacks.** A callback invoked by a synchronous
   foreign operation within a submitted unit remains governed exclusively by
   "Synchronous foreign callbacks and the current Task" below and never
   actually suspends.
8. **Termination.** Termination of the session's Process or RootActor
   incarnation invalidates a suspended submitted unit: its continuation is
   never resumed, it produces no successful result, and its wait registration
   is released or rendered inert. Required cancellation and cleanup of the
   root asynchronous scope follow §24 and `../io/PROCESS_IO.md` §28.
9. **Errors.** An Error that escapes the outermost dynamic handler boundary of
   a submitted unit, including one re-signaled by a resumed observation,
   follows the bounded CLI REPL recovery boundary of `ACTORS.md` §24C.
10. **Coherent presentation.** The terminal result or final `Error` of a
    submitted unit is observed for presentation under the same Actor-local
    execution admission as the guest segment that produced it, before any other
    segment of the RootActor may run. Only inert diagnostic text leaves that
    admission; no live guest value, Error object or continuation is retained by
    the presentation.

Like a suspended host entry (HOST-FUT-1 rule 7), a suspended submitted unit does
not retain RootActor exclusivity against other segments of the same RootActor.
Unlike Actor initialization suspension, the persistent REPL does not execute the
Actor service-initialization sequence and introduces no READY cutover. This
subsection standardizes no host thread, lock, scheduler, waiter structure, Task
representation or continuation mechanism.

### Actor initialization suspension

This subsection is the normative owner of D251-A1. It is independent of
"Suspendible host-initiated RootActor entries" above (HOST-FUT-1): neither
grants the other's permission, and neither extends suspension permission to a
callback of a synchronous foreign operation, which remains governed exclusively
by "Synchronous foreign callbacks and the current Task" below, including when
that callback is invoked from initialization code.

An **Actor initialization continuation** is the single logical initialization
of one Actor incarnation (`ACTORS.md`, Bootstrap representation and
initialization): execution of its initial SOURCE or MODULE initializer
(`../semantics/MODULES.md`), every nested import that initializer executes,
and the selection and invocation of its bootstrap binding. It exists for an
Actor created by `Actor.spawn` and for the RootActor in message-service mode.
The following rules apply:

1. A `value()` call on a pending Future may suspend an Actor initialization
   continuation although no Task exists. The absence of a task does not by
   itself prevent that explicit suspension.
2. The permission covers the initial SOURCE or MODULE initializer, the nested
   imports it executes, and the bootstrap binding invocation, both for
   `Actor.spawn` and for the RootActor in service mode. It is granted by the
   initialization being executed, not by the Actor merely being
   `INITIALIZING`; in particular a RootActor that is `INITIALIZING` while
   serving direct host entries gains nothing from this subsection.
3. During the suspension the Actor remains `INITIALIZING` and the
   initialization retains the Actor's execution exclusivity: no other Protos
   code of that Actor executes ordinary guest code, no message is dispatched,
   and no task of the same Actor runs.
4. Internal completions of Futures owned by that Actor's domain may progress
   within that owning domain while the initialization is suspended, so that the
   awaited Future can become terminal. This progress executes no arbitrary
   task, no external message, and no user callback that this specification does
   not otherwise authorize.
5. No implicit task is created for the initialization, and no new structured
   cancellation relationship is introduced by suspending it. Tasks started by
   initialization code keep their ordinary ownership (§24).
6. No progress is promised when the awaited Future's producer needs another
   task of the same Actor that remains excluded by the initialization. There is
   no automatic reentry, implicit yield, or auxiliary task created to avoid it.
7. The lost-wakeup exclusion, the atomic observer registration with respect to
   the first terminal transition, the observation of a resolved, failed, or
   cancelled Future, and the prohibition of duplicate resumption in this
   section apply unchanged. Resumption continues the suspended continuation at
   the suspension point and never re-evaluates expressions that completed
   before it or duplicates their effects.
8. Suspension is not an unwind. It does not by itself run any `ensure` body
   (`../semantics/EXECUTION_AND_CONTROL.md`), and it does not turn `import()`
   into a waiting operation: an import still returns its cached, possibly
   partially initialized result immediately (`../semantics/MODULES.md`).
9. Termination of the Actor or of its Process invalidates a suspended
   initialization continuation definitively. A later terminal transition of the
   awaited Future cannot execute guest code of that initialization and cannot
   publish `READY`. Suspension neither cancels nor otherwise affects the
   observed Future.

   Invalidation is immediate, but it is not itself the end of the
   initialization. A continuation that is suspended when termination begins is
   invalidated at once and can never resume; releasing what it retains is then
   performed within the Actor's own execution domain, without resuming guest
   code and without running any `ensure` body. A segment of the initialization
   that is already executing guest code when termination begins is not
   interrupted: it runs until it next suspends or ends, after which it is
   invalidated in the same way. In both cases the Actor does not become
   `TERMINATED` until that release has happened and no such segment is still
   executing. This clarifies rule 9; it adds no implicit suspension and no
   reentry.

Permission to suspend imposes no cost on initializations that never suspend.
This subsection standardizes no carrier, lock, waiter structure, or
continuation mechanism; a conforming implementation must not block a shared
execution carrier for the duration of the wait in a way that changes the
observations above.

## 30. Future Composition

Core v0.1 standardizes the ordinary Future transformation operation:

```text
future.then(transform)
    -> Future
```

`then` is an ordinary message on a Future value and introduces no new syntax or
executable value kind. Its normative continuation-task ownership, execution
domain, scheduling, source-outcome propagation, flattening, cancellation, and
ordering semantics are owned by
`FUTURES_AND_TASKS.md` under `Future then() continuations`.

Automatic flattening uses the Future resolution/adoption semantics owned by
this specification in §28. The concurrency model owns the continuation task's
execution, ownership, cancellation, and scheduling consequences.
The `transform` value is not Closure-only. It must be ordinarily invokable under
the callability-inspection protocol owned by `../semantics/CALLABLES.md`; no
hidden callback protocol or Closure-identity shortcut is introduced.

### Waiting for multiple Futures

Core v0.1 standardizes the ordinary Future coordination operation:

```text
Future.all(futures...)
    -> Future
```

`Future.all` is an ordinary message on the standard Future prototype and
introduces no new syntax, Task kind, or wait-set object. Its normative argument
validation, aggregate identity/kind, deterministic terminal selection, result
ordering, source ownership, cancellation, failure propagation, and empty-input
semantics are owned by `FUTURES_AND_TASKS.md` §24E.

General argument-evaluation, Array, Error-object identity, and ordinary message
rules from this language specification continue to apply where referenced by
that owning contract.

### No generic Future race/select in Core

Core v0.1 defines no standard `Future.race(...)`, `Future.select(...)`, or
equivalent first-completion combinator.

Independent Future terminalizations do not acquire a portable global total order
merely so a race API can pick a winner. Core therefore does not expose scheduler,
callback, carrier, I/O-backend, polling, or host completion timing as a semantic
selection rule.

`Future.all(...)` is the standard deterministic multi-Future coordination
operation. A future wait-any/select facility must define an independent semantic
priority or event-ordering contract rather than deriving meaning from
implementation-selected completion timing.

### Non-local return and Actor boundaries

A non-local return (`^`) never targets an activation in another Actor.

Actor communication transfers values, not execution contexts, continuations, or
return-home authority. Destination Actor code can unwind only through return
homes belonging to its own execution domain. `send()` and `request()` do not
become hidden control-transfer channels merely because destination code executes
`^`.

Actor replacement does not preserve or recreate return homes from the terminated
incarnation.

## 31. Structured Concurrency

Structured ownership of Future-producing child work is a concurrency-domain
facility. Its normative ownership, normal-exit waiting, error/cancellation
unwind, cleanup, Actor-local lifetime, and non-task-backed Future
semantics are owned by `FUTURES_AND_TASKS.md` §24.

The cooperative non-preemption rule for ordinary Actor-local
`closure.future()` work is owned by `ACTORS.md` §24D.

The exact scheduler representation remains implementation machinery.

# Concurrency-domain Future and task contracts

The following contracts were previously embedded in the mixed concurrency design
ledger. Their CLOSED status and observable semantics are preserved; this document
is now their primary normative location.

### Future `then()` continuations

This section is the primary normative owner of the Core v0.1
`Future.then(transform) -> Future` concurrency-domain semantics.

After ordinary receiver and argument-expression evaluation completes,
`future.then(transform)` validates the exact resulting `transform` value as
ordinarily invokable using the read-only callability-inspection protocol owned by
`../semantics/CALLABLES.md`. Validation does not invoke `transform`.

If that validation fails, the call immediately signals the ordinary
non-invokable-argument Error for this API. No continuation task or destination
Future is created, registered, scheduled, or otherwise made observable. This
validation is eager and independent of the source Future's state: a pending,
resolved, failed, or cancelled source does not defer, suppress, or replace it.

Only after successful validation does the call create a distinct continuation
task and a destination Future. The continuation is asynchronous work owned under
the general rule of §24: when a current Task exists, it is child work of that
Task's structured execution scope; when a legitimate Actor-local execution has no
current Task, it belongs to the root asynchronous scope of that Actor
incarnation. In either case the continuation is exactly one distinct task; no
additional Task is created to represent the root asynchronous scope. An
ordinary synchronous activation that merely
calls `then()` does not become a new structured owner solely because that call
occurred inside it.

Completion of the source Future only makes the continuation runnable. It does not
execute `transform` inline, reentrantly, or inside the task or Actor turn that
completes the source Future. This remains true when the source Future was already
terminal when `then()` was called.

The continuation executes as ordinary task work in the Actor/execution domain of
the activation that created it. For a resolved source, it invokes `transform`
through ordinary polymorphic parenthesized invocation with the source value as
the sole argument. That later invocation performs a fresh ordinary `call` lookup
under `CALLABLES.md`; eager validation does not pin or cache the Closure selected
during inspection, so intervening ordinary mutation or shadowing remains
observable under the general invocation rules.

A failed source fails the destination with the same error without invoking
`transform`; a cancelled source cancels the destination without invoking
`transform`. A Future returned by `transform` is flattened through the Future
resolution/adoption semantics owned by `FUTURES_AND_TASKS.md` §28.

That generic adoption contract owns outcome mirroring, cycle failure,
destination/source identity separation, first-terminal-transition stability, and
the absence of upstream cancellation or ownership transfer during adoption.

Cancellation is downstream-only for this continuation edge:
cancelling the destination requests cancellation of the continuation but does not
cancel the source Future. It does not change the ownership or lifetime of the
source Future.

The first execution of every newly created asynchronous task is a portable
cancellation-observation boundary before any ordinary Protos code in that task
executes. A cancellation request for a not-yet-started task must make that task
eligible to reach this boundary even when the task was waiting for a semantic
prerequisite that has not become ready. Cancellation does not satisfy, complete,
or otherwise modify that prerequisite.

Therefore, if the destination of `then()` is cancelled while its continuation is
waiting for a still-pending source Future, the continuation becomes
cancellation-runnable without waiting for the source. The request is honored
before inspecting the source outcome or invoking `transform`; the destination
becomes cancelled and `transform` is not invoked. The source Future remains
unchanged.

The same rule applies when the source had already completed but the continuation
had not yet begun its first turn. This prevents scheduler or source-completion
timing from deciding whether a never-started continuation nevertheless performs
ordinary Protos side effects.

Once a task has begun ordinary Protos execution, no additional cancellation
boundary is implied merely by method calls, closure invocation, allocations, loop
back-edges, or other non-suspending execution. The existing explicit-suspension,
resume, and cancellation-aware-operation boundaries remain unchanged.

No additional total ordering is introduced between independent continuations.

## 23. Cancellation

**CLOSED --- REVISED**

This section is the primary normative owner of Core v0.1 cooperative
cancellation semantics, including `Future.cancel()` and portable cancellation
observation/wake-up boundaries unless a more specific domain contract explicitly
specializes an operation's commitment/effect behavior.

Cancellation is cooperative.

Protos does not arbitrarily interrupt Actor code in the middle of an
instruction by injecting asynchronous exceptions.

Cancellation requests are observed at portable cancellation boundaries,
not at implementation-selected runtime safepoints.

Every explicit suspension point is a mandatory cancellation observation boundary.
A pending request is observed before the task suspends or, if suspension has
already occurred, before that task resumes ordinary Protos execution. An operation
whose normative contract is cancellation-aware may additionally observe a request
while its underlying work is pending, subject to that operation's commitment and
effect rules.

A cancellation request made while a task is already suspended must make that
task eligible to resume for cancellation without waiting for the condition that
originally suspended it to complete. Otherwise structured cancellation could
wait forever for a child suspended on a Future, timer, I/O operation, or other
condition that never becomes ready.

Likewise, cancellation of a task that has been created but has not yet begun its
first ordinary Protos instruction must not wait indefinitely for an unmet
pre-start scheduling prerequisite. The task becomes eligible to reach its
mandatory first-execution cancellation boundary without that prerequisite being
made true. Making the task cancellation-runnable is idempotent and does not
authorize duplicate execution, preemption of currently executing ordinary code,
or satisfaction/cancellation of an unrelated prerequisite or upstream Future.

This cancellation wake-up resumes only the waiting task's control flow. It does
not by itself cancel, fail, complete, or otherwise modify the Future or other
condition being awaited, and it does not request cancellation of an upstream
producer. Multiple tasks may wait on the same Future without cancellation of one
waiter affecting the others or the Future itself.

The existing resume boundary remains authoritative. If a task was suspended and
its cancellation request is pending when it is selected to resume into Protos,
cancellation is honored before the suspended operation can return a successful
result or execute further ordinary Protos code. Thus, if awaited completion made
the task runnable but cancellation became pending before that resume boundary,
the consumer observes cancellation; the awaited Future retains its own terminal
outcome unchanged. If the task already crossed the resume boundary and completed
the suspension operation before cancellation was requested, that completed
observation is not retroactively rewritten.

This is a prompt cancellation guarantee for the suspended consumer, not upstream
cancellation propagation. Producer-specific cancellation remains explicit
through that producer's own Future or capability contract.

Ordinary non-suspending execution does not acquire hidden cancellation points from
method calls, allocations, loop back-edges, interpreter/JIT polls, garbage
collection, host calls, or similar runtime machinery. CPU-bound Protos code that
does not explicitly suspend or enter a cancellation-aware operation may therefore
complete normally after cancellation was requested.

An implementation may use additional internal polling or carrier interruption only
when it cannot change the Protos-observable point at which cancellation takes
effect.

Cancelling a Future requests cancellation of its work. For a task-backed Future,
honoring that request begins the task's cancellation unwind, which also performs
the structured-child obligations of §24 ("Abnormal owner termination"); a
cancellation request already honored is not re-delivered within that unwind.

`Future.cancel()` is an idempotent request operation and returns the same Future
object on every call. If the Future is already terminal, `cancel()` is a no-op
with respect to Future state and outcome and still returns that Future. For a
pending Future, returning normally means only that the cancellation request was
recorded; it does not assert that cancellation has already taken effect or that
the eventual terminal state must be `cancelled`.

Cancelling a SendOperation attempts to prevent further delivery while
that remains safe.

Before concrete-Actor acceptance, cancellation may remove or stop the
operation where the runtime can still do so safely.

If the destination has already accepted the message, cancellation cannot
unsend it.

If the runtime cannot determine whether acceptance occurred,
cancellation may end in an uncertain delivery state rather than assuming
that the message was cancelled before delivery. For `request()`, whose public result
is an ordinary Future and therefore has no uncertain terminal state, this outcome
is represented by failure with the standard `RequestOutcomeUncertain` error.

Principle:

> Cancellation never reverses effects that have already occurred.

## 24. Structured Concurrency

**CLOSED --- REVISED**

This section is the primary normative owner of Core v0.1 structured ownership
semantics for Future-producing child work, including structured lifetime,
cancellation unwind, and cleanup.

The existing structured-concurrency semantics for Futures remain.

Structured ownership is scoped to asynchronous task execution, not to every
ordinary synchronous invocation frame. Each task-backed asynchronous computation
has one structured execution scope. Ordinary Closure calls, method calls,
`whileTrue` condition/body activations, `ensure` body/cleanup activations, and other
synchronous nested invocations performed by that computation execute inside the
same current structured execution scope unless they themselves start a distinct
asynchronous computation. Core exposes no public Task or scope object merely to
represent this relationship.

The task's structured execution scope is the ordinary owner of task-backed
asynchronous work. The single normative exception is the root asynchronous
scope of an Actor incarnation, which owns such work when a legitimate
Actor-local execution has no current Task ("Actor-incarnation root asynchronous
scope" below). An ordinary synchronous activation never by itself constitutes a
new structured owner. The detailed rules for both cases are those of this
section and its subsections.

Task-backed asynchronous child work created while a structured execution scope is
current is owned by that scope. Starting a
distinct child task creates a new structured execution scope for work that child
itself later creates, so the ownership relation remains recursively structured
without making synchronous call-stack depth part of the concurrency tree.

An ordinary synchronous invocation can therefore return while task-backed work it
created remains pending. Returning the Future itself, storing it, wrapping it in
another ordinary value, or otherwise letting it escape that invocation does not
transfer, re-parent, duplicate, or remove its ownership edge. No escape
analysis or result-shape inspection participates in ownership. The edge remains
attached to the same surrounding structured execution scope until the child is
terminal.

### Actor-incarnation root asynchronous scope

The preceding rules apply unchanged whenever an Actor-local execution has a
current Task: task-backed asynchronous child work it starts belongs to that
Task's structured execution scope, the child creates its own structured
execution scope for work it later starts, and no implicit re-parenting occurs.

A legitimate Actor-local execution may instead have no current Task, for
example a synchronous host-initiated RootActor entry (§29). Task-backed
asynchronous work started by such an execution belongs to the **root
asynchronous scope** of the Actor incarnation in which it executes. This rule is
general Actor-local semantics, not specific to any library facility.

The root asynchronous scope:

- belongs to exactly one concrete Actor incarnation;
- is not a Task, has no public identity, and is not represented by any Protos
  value;
- is not detached and is not a Process-global scope;
- cannot be transferred to another Actor;
- does not survive termination of its Actor incarnation and is not inherited
  by a replacement incarnation; and
- grants no authority.

The root asynchronous scope is established on demand. An execution that starts
no task-backed asynchronous work need not materialize it. Once established, it
remains associated with the Actor incarnation after the synchronous activation
that started the work returns.

Return from a synchronous activation that has no current Task does not
implicitly wait for, cancel, or observe the task-backed work it started, does
not close the root asynchronous scope, does not change the identity of the
corresponding Futures, and does not transfer ownership to the returned value.

The root asynchronous scope ends with its Actor incarnation. Termination of the
incarnation requests cooperative cancellation of its pending Actor-local tasks
and waits for their required unwind and cleanup under the Actor-termination
rules below.

Establishing the root asynchronous scope does not fabricate a RootTask or any
other Task, and does not turn the originating synchronous activation into a
task-backed execution. The rule adds no Task of its own: a task-backed Future
keeps exactly the task its producing operation requires (for example the task
created by `Closure.future()` or the continuation task of `Future.then()`), while
a Future with no producing task, including an ordinary I/O-producer Future,
acquires no task because the root asynchronous scope exists, keeps its own
producer contract, and acquires no structured ownership edge from this rule.
Core exposes no public scope type, no scope-creation operation, no `Future.detach()`, and no detached
Tasks.

Structured ownership bounds child lifetime but does not implicitly observe child
results. When the owning asynchronous computation itself reaches otherwise normal
terminal completion, its structured execution scope waits for every
child to become terminal. A child's failed or cancelled terminal state does not by
itself fail or cancel that normally completing owner. Failure or cancellation
becomes observable to owner code only through the ordinary Future observation
operations, such as `value()`.

This deliberately avoids hidden "unobserved failure" or "failure consumed" state:
whether an owner completes normally cannot depend on whether some previous read of
a child Future happened to observe its failure. The Future remains an ordinary
eventual-result object whose terminal outcome is stable and may be observed more
than once.

### Abnormal owner termination

When the owning asynchronous computation begins terminal unwind because it
failed, a cancellation request is recorded on every structured child task of its
scope that is still pending. The owner remains obligated to wait until those
children are terminal, including their required unwind and cleanup, and its
Future does not become terminal before that obligation is discharged. The
owner's original Error keeps its identity; only a failure of the owner's own
cleanup can replace it, under the cleanup-precedence rules of
`../semantics/ERRORS.md`.

When a cancellation request on the owning computation is honored and its unwind
begins, a cancellation request is likewise recorded on every structured child
task still pending. The owner waits for those children to become terminal,
including their required unwind and cleanup, and does not become `cancelled`
before that obligation is discharged. A failure of the owner's own cleanup makes
its Future `failed` with that cleanup Error under the cancellation-unwind rule
below.

In both cases each child remains an independent task with its own Future.
Child cancellation is cooperative under §23: a child observes the request only
at portable cancellation boundaries, may need to suspend to complete its own
cleanup, and keeps its own terminal outcome, including its original Error if it
fails. No cancellation checkpoint is invented for this purpose. A child's
failure, including a failure of its cleanup, is not adopted by the owner and
does not replace the owner's Error or cancellation; child outcomes remain
observable only through their own Futures.

An owner never completes its Future while it still has structured children that
must perform unwind or cleanup, and no child is silently separated from its
structured scope. No deadline bounds that cleanup: cleanup that never finishes
can prevent the owner from terminating. No additional task is created to cancel
children or to run their cleanup.

Owner cancellation or failure does not request cancellation of a
non-task-backed producer merely because a task awaiting that producer's Future
is cancelled; the consumer/producer cancellation rules of §23 and §29 remain
authoritative. The Actor-termination rules below and the commitment rules of
already-committed I/O operations are unchanged.

Cancellation unwind includes the task's applicable `ensure` cleanup.
Once a cancellation request has been honored and has begun that unwind, the same
request is not re-delivered at suspension boundaries reached by cleanup for that
unwind. This permits resource cleanup to suspend without being immediately
cancelled by the cancellation it is already handling. If cleanup fails, that
failure replaces the cancellation transfer and the task fails; if cleanup
completes, cancellation continues and the Future becomes cancelled only after
cleanup is complete. This rule does not create a general user-visible
cancellation-mask facility. The same unwind performs the child-cancellation and
waiting obligations of "Abnormal owner termination" above; Errors of children are
not implicitly propagated as Errors of the owner.

Illustrative cases (descriptive, not Protos syntax):

- **Owner failure.** An owning task fails while two children are pending. Both
  children receive cancellation requests; the owner waits for their unwind and
  cleanup; the owner's Future then fails with the owner's original Error unless
  the owner's own cleanup failed. A child whose cleanup fails records that Error
  in its own Future only.
- **Owner cancellation.** An owning task's cancellation is honored while a child
  is suspended on I/O. The child receives a cancellation request and becomes
  cancellation-runnable; the owner's Future becomes `cancelled` only after the
  child is terminal and the owner's cleanup has completed. It does not terminate
  prematurely.

Core exposes no `Future.detach()` operation. No Core operation removes,
transfers, or re-parents a task-backed child's structured-ownership edge while
the child remains nonterminal.

A non-task-backed Future, including one produced directly by an I/O facility,
has no structured task ownership edge; its lifetime and cancellation follow its
producer's own contract.

An Actor-local task may outlive the synchronous activation that created it,
but it cannot outlive the Actor
incarnation whose mutable state and serial execution domain it uses.

When termination of an Actor incarnation begins while its hosting runtime remains
able to execute Protos cleanup, every pending Actor-local task belonging to that
incarnation receives a cooperative cancellation request.

Termination also records a cancellation request on every still-pending
non-task-backed Future representing an asynchronous operation initiated by that
Actor incarnation. This includes, when applicable, I/O-operation Futures and
communication-operation Futures such as `request()`. Actor termination is
therefore a cancellation-request boundary for outstanding Actor-originated
asynchronous operations; it is not permission for such operations to continue
or disappear according to implementation accident.

This Actor-lifecycle request does not invent stronger cancellation than the
producer already provides. An operation that can still satisfy its ordinary
cancellation contract may become cancelled. An operation that has already crossed
its commitment/acceptance boundary keeps the effects and outcome constraints of
its own protocol; Actor termination cannot roll those effects back, convert them
into pre-commit cancellation, or transparently retry them.

The incarnation stops accepting or dispatching new ordinary message work. Task
execution that occurs thereafter is limited to reaching the existing portable
cancellation boundaries and performing the cancellation unwind and applicable
`ensure` cleanup required to terminate those tasks.

A task is never silently re-parented to the RootActor, Process, a
replacement Actor, or another runtime scope merely so it can continue running
after its Actor terminates. Its Future follows the ordinary cancellation-unwind
rule: successful cleanup permits the Future to become `cancelled`; a cleanup
failure makes that Future `failed` with the cleanup error. Replacement creates a
fresh Actor execution domain and inherits none of these tasks.

Actor termination waits for the required cancellation unwind of Actor-local
tasks, but does not generally wait for every non-task-backed producer Future to
become terminal. Once the cancellation request has been recorded, any residual
producer/backend work that cannot yet terminate safely remains under
runtime/producer custody and may proceed only as allowed by that operation's
existing commitment and cancellation rules. No continuation of the terminated
Actor is resumed merely to observe such a later outcome.

Termination cleanup may itself suspend and therefore has no bounded-time liveness
guarantee. Catastrophic loss of the Process, runtime, or underlying execution
capacity may make further Protos cleanup impossible; this does not authorize the
task to continue in another Actor or execution domain. The portable guarantee
here governs semantic Actor termination while the runtime remains capable of
executing the required cleanup.

When an explicit isolated parallel operation creates work whose result
is represented by a Future, that work participates in the same
structured ownership, waiting, failure, and cooperative-cancellation
model unless an API explicitly provides different ownership semantics.
Its isolated execution does not turn it into an Actor and does not give
it Actor identity, a mailbox, independent supervision, or independent
lifecycle semantics.

Actor creation does not automatically establish the same ownership
relationship.

Structured concurrency therefore governs Future-producing child work,
including isolated parallel computations, but not Actor lifetime in
general.

## 24E. Waiting for Multiple Futures with `Future.all(...)`

**CLOSED**

This section is the primary normative owner of the Core v0.1
`Future.all(futures...) -> Future` concurrency-domain semantics.

Core v0.1 standardizes the ordinary Future-protocol operation:

```text
Future.all(futures...)
    -> Future
```

`Future` here denotes the standard Future prototype object; `all` is an ordinary
message on that object and introduces no new syntax, Task kind, wait-set object,
or scheduler identity.

After ordinary argument evaluation left-to-right, every supplied argument must
be a Future value in the current execution domain. Validation is synchronous in
ascending argument-index order. The first non-Future argument signals an `Error`
and no aggregate Future is created.

The returned aggregate is a fresh non-task-backed Future representing only this
multi-Future observation. It does not own, re-parent, cancel, or otherwise
change any source Future or its producer.

For zero arguments:

```text
Future.all()
```

returns an already-resolved Future whose value is a fresh empty standard Array.

For one or more source Futures, let their argument positions be `0 .. n-1`.
The aggregate observes each source's stable terminal outcome and applies one
deterministic ascending-index frontier.

For each source position, the logical outcomes are:

```text
resolved(value)
failed(error)
cancelled
```

A resolved source contributes its resolved value at the same index of the final
result Array.

The aggregate may resolve successfully only when every source Future is resolved.
Its value is then one fresh standard Array:

```text
[result0, result1, ..., resultN]
```

with exactly the source-argument order, independent of source completion order.

Failure/cancellation selection is also argument-order deterministic. The
aggregate becomes terminal at the lowest source index whose outcome is not
`resolved`, but only after every lower index is known to be `resolved`.

Therefore:

- a failed source at index `i` fails the aggregate with that same Error only when
  every source `0 .. i-1` is resolved;
- a cancelled source at index `i` cancels the aggregate only when every source
  `0 .. i-1` is resolved;
- a later failure/cancellation cannot overtake an unresolved lower index;
- if a lower source later fails/cancels, that lower outcome wins;
- physical completion order, callback scheduling, carrier choice, or registration
  order cannot select the aggregate terminal outcome.

This ordered frontier intentionally differs from completion-race semantics.
`Future.all(...)` is the deterministic wait-for-all combinator; first-completion
selection remains a separate `select`/`race` design topic.

Cancelling the aggregate Future abandons only the aggregate observation. It does
not request cancellation of any source Future, does not alter any source terminal
state, and does not propagate upstream cancellation. Once aggregate cancellation
wins its ordinary first-terminal transition, later source completions are ignored
by that aggregate.

Repeated source Future identity is allowed. Each argument position is one logical
observation slot. If the same Future appears more than once and resolves, its same
resolved value occupies each corresponding result position; no source is
duplicated or re-executed.

The aggregate itself has no structured task-ownership edge.

A pending aggregate must not retain arbitrary completed-source implementation
state beyond what is necessary to produce the specified result or deterministic
frontier decision. Once the aggregate becomes terminal or its cancellation is
honored, source registrations must be removed or made inert so long-lived source
Futures cannot retain dead aggregate observation state without bound.

The implementation may realize the operation with callbacks, compact waiter
registrations, bitmaps, counters, continuation records, polling already-terminal
state, or another mechanism. Such choices are non-observable provided the
ordered result, terminal-outcome selection, cancellation isolation, and
registration-lifetime rules above are preserved.

## 24F. No Generic Future Race/Select in Core

**CLOSED**

Core v0.1 does not standardize a generic `Future.race(...)`,
`Future.select(...)`, wait-any object, or another Future combinator whose result
is chosen by whichever independent source Future happens to become terminal
"first".

This is a semantic boundary, not an implementation omission.

Independent Future producers may become terminal because of Actor scheduling,
P scheduling, I/O completion, communication, cancellation, host events, or other
concurrent causes. Core deliberately does not define one global portable clock or
total event order across such independent terminal transitions.

Therefore a generic first-completion API would have to choose one of two
undesirable semantics:

- expose implementation observation order, callback order, carrier timing,
  kernel completion order, or scheduler timing as a language-visible winner; or
- impose an unrelated fixed priority such as argument index and call that
  priority a "race", even when another source actually became terminal earlier.

Core v0.1 does neither.

In particular, implementations must not add a standard-looking race/select
operation whose winner may differ solely because of thread scheduling, callback
registration order, polling cadence, work stealing, I/O backend choice, or other
non-semantic machinery.

`Future.all(...)` remains the standardized deterministic multi-Future
coordination primitive. It preserves argument order and deterministic
failure/cancellation selection without exposing completion timing.

Libraries and future standard facilities may define selection when they have an
independent semantic ordering rule. Examples include an explicit caller-supplied
priority, a protocol-defined message/order position, a timer/clock contract, or
another domain-specific event ordering. Such a facility must specify:

- what events are eligible;
- the exact selection/priority rule;
- behavior when several eligible outcomes are already available;
- behavior for semantically unordered concurrent events;
- result/failure/cancellation representation;
- whether losing operations continue, are merely unobserved, or receive explicit
  cancellation requests;
- registration/removal lifetime and resource bounds.

A future facility may use ordinary Futures internally, but Future terminalization
alone does not manufacture a portable total order between independent producers.

This closure preserves scheduler independence: concurrency may affect when an
answer becomes available, but generic Core Future coordination does not expose
implementation-selected timing as which answer is observed.

The independently granted Timing capability (`../io/TIMING.md`) is such a
facility with an independent semantic ordering rule: `observeUntil` compares
one source Future's original terminal transition with an absolute monotonic
deadline of an explicitly provisioned temporal domain, under the eligibility,
selection, cancellation and registration rules of `../io/TIMING.md` §§4–6. It
is not a generic race between independent producers, and its existence does
not add `Future.race`, `Future.select` or a wait-any operation to Core.

## External OS launch and wait Futures (D229-B1)

The `start`, `wait` and `terminate` Futures of `../io/EXTERNAL_PROCESS.md` are
ordinary Actor-originated non-task-backed I/O-operation Futures; none is an
implicit Protos Task. The launch commitment frontier is an internal operation
frontier under `../io/IO_CORE.md` §4, not an additional public Future state.
Cancellation of a start Future that loses to commitment does not produce a
`cancelled` outcome that hides a possibly created child; the Future instead
resolves or fails as `EXTERNAL_PROCESS.md` §4 requires.

The terminal exit outcome of a child is retained by the child's runtime
custody independently of any Future or active observer; the child's lifecycle
does not depend on the existence of waiters. Each `wait()` returns a fresh Future observing
that retained outcome; cancelling one such Future affects only that Future,
never the child, its retained outcome or other waiters. Future cancellation
never terminates a child. When the backend cannot reliably establish the exit
outcome or its terminal category, the wait Future fails through the ordinary
failed-Future mechanism with a fresh `IOError`; no additional Future state
exists.

## 24G. Future Ownership and Actor Lifecycle Matrix

**CLOSED**

The interaction between Future ownership and Actor lifecycle is fully determined
in Core v0.1 by the existing structured-concurrency and Actor-termination rules.
It is not an implementation-selectable policy.

The normative cases are:

```text
Actor-local task-backed Future
    -> producing task belongs to that Actor execution domain
    -> Actor termination requests cooperative cancellation
    -> Actor waits for required task cancellation unwind/ensure cleanup
    -> task cannot continue as ordinary Protos work after Actor termination

Actor-local task-backed Future created by an execution without a current Task
    -> task belongs to the root asynchronous scope of the initiating Actor
       incarnation (§24)
    -> the synchronous activation may return while that task is pending
    -> Actor termination requests cooperative cancellation
    -> Actor waits for required task cancellation unwind/ensure cleanup
    -> no re-parenting to RootActor, Process, another Actor, or a replacement
       incarnation
    -> the Future keeps its ordinary terminal outcome

Actor-originated non-task-backed Future
    -> no structured task ownership edge exists
    -> Actor termination records a cancellation request on the pending operation
    -> producer-specific commitment/cancellation semantics remain authoritative
    -> Actor generally does not wait for backend work that must safely continue
    -> no later continuation may resume ordinary code in the terminated Actor

P-result Future created from Actor-local code
    -> structured ownership follows the creating activation
    -> P execution remains isolated from Actor mutable state
    -> Actor termination requests cancellation through the existing structured
       ownership/lifecycle rules
    -> P work does not gain an independent Actor-like lifetime

pure observation Future with no Actor-originated producer ownership
    -> follows the explicit contract of that observation facility
    -> merely holding the Future does not extend Actor lifetime

Timing timer or deadline-observation Future (`../io/TIMING.md`)
    -> Actor-originated non-task-backed Future; no Task is created
    -> owns no source Future and never cancels it
    -> Actor termination cutover cancels it while it is still pending, even
       when its outcome was already selected but not yet published
    -> an already terminal Future is never rewritten
    -> Actor termination waits for no timer and runs no guest code
```

The Timing row is the explicit exception of `../io/TIMING.md` §7 to the
general non-task-backed row: it does not alter ordinary I/O commitment,
the committed lifecycle-close publication rule or any other producer's
cancellation contract.

A Future object surviving as an ordinary value after its originating Actor has
terminated does not keep that Actor incarnation alive, resurrect it, or authorize
continuation execution inside its former mutable domain. The Future may still
carry a stable terminal outcome or, for producer/backend work whose contract
allows it, may later become terminal under runtime/producer custody.

Likewise, Actor replacement does not inherit pending tasks, continuation state,
Future producer ownership, or Actor-local mutable execution from the terminated
incarnation. A replacement is a fresh Actor domain.

Core defines no hidden "orphan Future" policy that may choose among continuing,
cancelling, re-parenting, abandoning, or migrating Actor-local work according to
runtime convenience. Each case above follows its already-defined ownership and
producer contract.

This section is a consolidation of existing normative rules, not a new lifetime
mechanism. It closes the former open ledger item `Future ownership interaction
with Actor lifecycle`.

# Actor-turn integration migrated from legacy §5

### Dynamic error handlers and task suspension

Dynamic error-handler frames are local to the task whose execution installed
them. They are not Actor-global mutable state.

If a task suspends at an explicit suspension point while a protected handler
scope remains active, that handler scope is retained as part of the suspended
task's continuation. When the same task resumes, the scope is active again until
normal completion or unwind leaves it. Other runnable work executed by the Actor
during the suspension does not see or inherit the suspended task's handlers.

Creating a distinct asynchronous Future/task does not inherit or copy the
creator's active dynamic handler frames. This includes a Future continuation
created by `then()`: the continuation is a distinct task and handles only errors
under handlers that are dynamically installed in that continuation's own
execution. If an asynchronous task fails without handling its error, the error is
recorded by its Future and is re-signaled only when a consumer observes that
failure under the ordinary Future rules.

This rule prevents handler installation from becoming hidden Actor-wide state,
prevents unrelated task failures from being intercepted by another task's
temporary scope, and avoids retaining a creator's dynamic stack for the lifetime
of asynchronously spawned work.

### Synchronous foreign callbacks and the current Task

A Protos callback invoked by a synchronous foreign operation within its dynamic
extent (`../semantics/VALUES_AND_COLLECTIONS.md`, "Synchronous foreign
callbacks") runs in the current Task and in the same structured execution scope
as the originating foreign call, like any other synchronous nested activation.
Callback invocation creates no Task, Future, structured-concurrency scope, or
cancellation checkpoint. Work created by the callback is owned exactly as if it
were created by that activation without the intervening foreign frames.

The callback may run ordinary Protos code, including operations that may
suspend, as long as no actual suspension of the current Task occurs across the
foreign dynamic extent. For example, `value()` on an already-terminal Future
does not suspend and completes normally. An operation inside the callback that
would actually suspend the current Task is rejected before that suspension
commits: it signals a fresh standard failure occurrence of category `Error`
(`../semantics/ERRORS.md`) at that point, and no waiter is installed. The
implementation never captures or retains the foreign/host/native stack, never
creates a hidden child Task to preserve it, and introduces no second
continuation model.

Cancellation is unchanged by callback entry. A cancellation request already
pending for the Task remains pending and is observed only at the ordinary
portable cancellation boundaries of §23 that the executing code actually
reaches; a callback that reaches none may complete before observing it. When
an operation that would suspend is reached with cancellation already pending,
the ordinary cancellation-first rule (§29, "Interaction with waiting-task
cancellation") applies and cancellation is honored instead of suspending.
Nothing in this rule introduces preemption or standardizes cancellation of the
foreign operation itself.

This prohibition applies whenever Protos execution is nested inside the dynamic
extent of a synchronous foreign operation, including a callback reached during
a host-initiated entry. It does not apply to the outermost host-initiated entry
itself, which has no enclosing Protos execution and no foreign frames between it
and the host; that entry is governed by §29, "Suspendible host-initiated
RootActor entries". Being host-initiated does not exempt a nested callback from
this rule.

### Failed Future observation does not transfer producer control state

Future failure transport carries an Error outcome, not the producer's dynamic
control stack.
