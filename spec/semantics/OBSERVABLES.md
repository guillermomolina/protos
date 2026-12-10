# Protos Observable Values v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-09

This document is the single normative owner of the ordinary Standard Library
MODULE `std:observable` (D288-C1): explicit Actor-local observable values with
synchronous subscriptions, and on-demand computed values over an explicit list
of observable sources.

The MODULE adds no Core type, no Prelude binding, no syntax, no slot
interception, no Task, no scheduler and no authority. Existing contracts are
not redefined here: object construction and invocation (`CALLABLES.md`), the
object model, freezing, closing and reflection (`OBJECT_MODEL.md`), semantic
identity, Arrays, IdentityMap and its iteration snapshot
(`VALUES_AND_COLLECTIONS.md`), Errors, `Error.handle` and `ensure`
(`ERRORS.md`, `EXECUTION_AND_CONTROL.md`), Futures, suspension and cancellation
(`../concurrency/FUTURES_AND_TASKS.md`), Actor transfer
(`../concurrency/ACTORS.md`) and isolated parallel execution
(`../concurrency/PARALLEL_EXECUTION.md`).

---

## 1. Module surface

```js
Observables: import("std:observable")
Observable: Observables.Observable
Computed: Observables.Computed
```

`std:observable` is an ordinary MODULE. Its public slots are exactly
`Observable` and `Computed`. Both are ordinary prototypes delegating directly to
`Object`; construction is ordinary prototype invocation
(call -> construct -> init). No subscription prototype is exported:
subscription handles are ordinary objects answered by the subscription
operations (§4).

Importing the MODULE creates no Task, starts no scheduler, allocates no
resource, registers no observer and requires no host grant. The MODULE keeps no
module-global registry of instances, no current-emission state and no
Actor-wide flag.

Every invalid argument domain or receiver state described below signals an
ordinary Error whose immediate parent is `Error`, before the rejected operation
has any effect. Admission of a callback (§3.4, §5.3) is a separate, earlier
stage than its ordinary invocation: admission checks only that the argument is
a semantic Closure. An invocation-time failure of an admitted callback, such
as an Error signalled by the callback during a notification, is an ordinary callback
failure under §3.5 and does not undo a write already committed.

## 2. Receiver-local state

Every initialized instance keeps its state in receiver-local slots created by
its own `init`. An Observable and a subscription handle each keep an ordinary
mutable state record in one local slot. For an Observable, that record holds
the exact stored value, the lazily allocated registrations and the emission
guard. A Computed keeps its source snapshot, retained source states and
calculation Closure in its own local slots (§5.1).
Normal operations after initialization mutate only the contained mutable
state records, never the public object's own slot table.
Each public operation first requires that its receiver owns the required
state; otherwise it signals. In particular, the prototypes themselves, an object
delegating to a prototype without having been initialized, and an object
delegating to an initialized instance all signal: inherited state of an
ancestor never becomes the state of a descendant.

The state slots are ordinary slots. They are visible to ordinary reflection and
may be read, replaced or removed by any code holding the object; ordinary
delegation and override of the public operations remain available. Such
manipulation is outside this contract and its effects are unspecified. This
MODULE provides no unforgeable security boundary.

Freezing or closing an instance is the ordinary object operation, and standard
Core freezing is shallow. Freezing the public exterior of an Observable or of a
subscription handle does not freeze its contained state record, so `set`,
`subscribe`, `unsubscribe` and the release of an emission guard (§3.6) keep
working after such a freeze, including a freeze performed by a callback during
a notification. Reflective mutation, replacement or freezing of a
library-internal state record or of the registrations it holds is outside the
supported public protocol, and its effects are unspecified.

## 3. Observable

### 3.1 Construction

`Observable(initialValue)` creates an independent instance holding
`initialValue` by exact reference. Every Protos value is admitted, including
`null`, Booleans, numbers, Strings, mutable objects, Arrays, Maps, Closures and
Futures. The value is not copied, converted, frozen, invoked or observed.

### 3.2 `value()`

Answers the exact currently stored value. It invokes no callback, observes no
Future and introduces no suspension point.

### 3.3 `set(value)`

The steps are, in order:

1. Require initialized receiver state.
2. If the receiver is emitting (§3.6), signal. Nothing else happens, not even
   an identity comparison; this holds when `value` is identical to the stored
   value.
3. Read the previous exact value.
4. If `previous === value` under primitive semantic identity, answer the
   receiver. No notification occurs.
5. Commit `value` as the stored value.
6. If the receiver has no registered subscription, answer the receiver.
7. Mark the receiver as emitting, deliver the notification (§3.5), release the
   emission mark on every exit path through ordinary `ensure` semantics, and
   answer the receiver on normal completion.

Change detection is exclusively the primitive, non-overridable semantic
identity `===` of `VALUES_AND_COLLECTIONS.md`. No `==`, `hash`, `equals` or
other user-overridable message is sent. Consequently:

- separately produced semantically identical values, such as two Strings with
  the same scalar sequence, are not a change;
- distinct objects with equal contents are a change;
- `1` and `1.0`, and `0.0` and `-0.0`, are distinct identities and therefore
  changes;
- storing again the same mutable object is not a change, whatever happened
  inside it.

Ordinary object slots are not reactive. Mutation inside a stored object,
including Array, Map or slot mutation, is not observed and produces no
notification.

### 3.4 `subscribe(callback)`

Requires initialized receiver state, then requires `callback` to be a semantic
Closure under the same Closure-only admission as the `body` and `handler`
arguments of `Error.handle` (`ERRORS.md`). An ordinary object that is merely
invokable through a `call` slot is rejected. Admission never invokes the
callback.

On success the exact Closure is registered at the end of the receiver's
registration order, and a fresh subscription handle (§4) is answered. Every
successful registration has a fresh identity: registering the same Closure
twice creates two independent registrations, each invoked once per
notification. Registration executes no application code and does not suspend.
It is permitted at any time, including during an emission of the same
receiver.

### 3.5 Notification

A notification is delivered synchronously in the Task executing `set`. Before
invoking any callback it establishes a logical snapshot of the receiver's
registrations in registration order, with exactly the snapshot semantics of
standard `IdentityMap.each`. For each snapshot entry, in order:

- if the registration has been removed since the snapshot, it is skipped and
  its callback does not start;
- otherwise its exact Closure is invoked as an ordinary call with exactly two
  arguments, under the ordinary flexible Closure argument binding rules, `callback(previousValue, newValue)`, the exact previous and newly
  committed values.

Consequences:

- a registration created during the emission does not participate in it;
- removing a registration whose callback has not yet started prevents that
  callback from starting, including self-removal of later registrations;
- removing a registration whose callback is executing does not interrupt it.

The callback is invoked as its own value: a receiver-bound Closure keeps its
receiver, and lexical captures and the return home established by its creation
are preserved. The normal result of a callback, including a Future, is
ignored; nothing is awaited.

Notification is fail-fast and has no rollback. If a callback signals an Error,
performs a non-local return or is unwound by cancellation, that transfer
propagates unchanged under the existing Error, non-local return and
cancellation rules, after the emission mark is released by `ensure`. The
committed value and every effect already performed remain; the remaining
callbacks are not invoked. There is no retry, queue, deferred delivery or
recovery.

### 3.6 Emission guard and reentrancy

The emission mark belongs to the individual instance and is active for the
complete dynamic extent of step 7 of §3.3, including any suspension of a
callback. While it is active, every `set` on that instance signals under step 2,
whether issued by a nested call in the emitting Task or by another Task of the
same Actor that runs while the emitting callback is suspended.

While an instance is emitting, `value()`, `subscribe`, `unsubscribe` and every
operation on other instances remain permitted. A nested write to a different
instance proceeds normally and may emit in turn. A synchronous cycle that
writes an instance that is already emitting therefore signals before that
instance is modified a second time; the instances written before the cycle
keep their committed values.

Because the guard stays active while a callback is suspended, callbacks that
suspend delay further writes to their source. The guard introduces no lock,
no queue and no scheduling dependency.

## 4. Subscriptions

A subscription handle is an ordinary identity-bearing object. Its only public
operation is `unsubscribe()`, which:

- removes every registration the handle still owns from its source or sources,
  using identity-keyed removal;
- prevents every pending invocation of those registrations within an active
  emission snapshot from starting, without interrupting an invocation already
  executing;
- releases the handle's references to its sources and to the registered
  callbacks, so a handle retained after removal does not retain them;
- answers `null`; and
- is idempotent: later calls have no effect and answer `null`.

An emission snapshot established before the removal may still reference the
removed registration until that emission ends, but never starts its callback.
Lifetime does not depend on garbage collection, weak references or
finalization: a registration exists exactly from its successful creation until
`unsubscribe()` removes it.

## 5. Computed

### 5.1 Construction

`Computed(sources, calculate)` requires, in order:

1. `sources` satisfies `Array.recognizes`. A fresh shallow snapshot of its
   elements is made through ordinary Array construction, preserving exact
   element identities and order.
2. Visit every snapshot element in declaration order. For each element:
   - Require an admitted source: an object that delegates (directly or
     transitively) to `Observable` and owns its own complete Observable
     state record (§2). The `Observable` prototype, uninitialized
     descendants, descendants of instances, `Computed` instances and every
     other value are rejected.
   - Reject an identity already encountered, using an `IdentityMap`.
   - Retain the admitted source state before proceeding to the next element.
3. `calculate` is a semantic Closure under the admission of §3.4.

The snapshot is then frozen and stored with the exact `calculate` Closure,
together with a frozen Array of the exact state records of the admitted
sources, in declaration order. These retained state references are what every
later `value()` and `onInvalidate` uses; admission is never repeated.
Later mutation of the supplied Array does not change the sources. Construction
does not evaluate `calculate`, read the sources' values beyond admission, or
subscribe to any source. No global dependency graph exists.

Admission uses ordinary reflection (`hasSlot`, `slotValue`, `parent`). Those
messages are ordinary and overridable; admission is not a privileged,
non-overridable recognizer, and a malformed candidate that overrides them may
run application code during admission. The supported source domain is
Observables with the standard reflective behavior and intact library-owned
state. Under §2 admission is not a security boundary. Ordinary delegation and
overriding of the public `value()` remain available; they do not change what a
Computed captures.

### 5.2 `value()`

Each call independently:

1. captures the exact stored value of every source in declaration order from
   the retained source state records (§5.1). No message, neither `value()` nor
   a reflection message, is sent to the source objects, so for admitted
   sources with intact library-owned state capture executes no application
   code and does not suspend;
2. only after capture is complete, invokes `calculate` exactly once with the
   captured values as positional arguments; and
3. answers its exact normal result.

Nothing is cached or memoized; every call evaluates again. There is no eager
recomputation, dirty state or transitive propagation, and a returned Future is
neither observed nor awaited. Errors and other control transfers of `calculate`
propagate unchanged.

Capture is not a deep snapshot: captured mutable objects remain ordinary
references. If `calculate` suspends, its captured arguments remain unchanged as
bindings; sources are not read again after resumption, and overlapping
evaluations capture independently. Observables read inside `calculate` that are
not declared sources are ordinary reads and create no dependency.

### 5.3 `onInvalidate(callback)`

Requires initialized receiver state and a semantic Closure `callback` under the
admission of §3.4, without invoking it. It then registers, through the retained source state records, on each
declared source in declaration order, one ordinary registration whose callback ignores
the previous and new values and invokes `callback` with no arguments. It
answers one grouped subscription handle (§4) owning all those registrations.
Before inserting any association, the handle retains the complete fixed
Array of source states as its owned sources. If registration does not
complete normally, cleanup through ordinary `ensure` semantics removes every
association already added, skips absent associations and releases the
handle's retained source states. Normal completion of cleanup preserves
the original control transfer under the existing `ensure` rules.

Invalidation reports that a declared source changed under §3.3; it is not a
result-change notification. It never evaluates `calculate`, compares results
or recomputes anything; it is delivered even when the calculated result would
be unchanged and for sources an evaluation would not use. Each changed source
delivers its own invalidation: there is no coalescing, batching or global
ordering across sources, and a failure in an earlier observer of a source may
prevent a later invalidation callback from running (§3.5). There is no
reliable-delivery guarantee.

## 6. Coherence of related changes

Each `set` is an independent change. Writing several sources in sequence
notifies after each write, so observers and invalidated calculations may
observe intermediate combinations. No batching or transaction facility is
provided. An application that needs one coherent change stores a composite
state object in a single Observable and replaces it with a different object;
that replacement is one change and one notification.

## 7. Actors and isolated parallel execution

Instances, handles and registrations are ordinary Actor-local objects with no
special transfer rule, marker or exception:

- across Actors, the ordinary transfer rules of `../concurrency/ACTORS.md`
  apply to the complete graph; an instance whose graph contains a registered
  Closure is therefore not transferable, and data answered by `value()`
  crosses under the ordinary data-transfer rules;
- under isolated parallel execution, the ordinary P value graph and Closure
  projection rules of `../concurrency/PARALLEL_EXECUTION.md` apply; a projected
  callback has no caller captures;
- no notification, invalidation or value propagates implicitly between
  Actors, P computations or independent instances. A copy of an instance or
  of its value is an independent object.

The MODULE confers no ownership, authority or capability.
