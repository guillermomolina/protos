# Observable values (`std:observable`)

`std:observable` provides explicit, Actor-local observable values and
on-demand computed values. It is an ordinary optional Standard Library module:
importing it needs no grant, creates no Task and registers nothing.

```js
Observables: import("std:observable")
Observable: Observables.Observable
Computed: Observables.Computed
```

The normative contract is
[`spec/semantics/OBSERVABLES.md`](../../../spec/semantics/OBSERVABLES.md); it
wins over this guide.

## Observable values

An `Observable` holds one value by exact reference. `value()` answers it and
`set(value)` replaces it and answers the observable itself.

```js
count: Observable(1)
count.set(2).set(3)
print(count.value())          // 3
```

### Changes are identity changes

A write counts as a change only when the new value is not semantically
identical (`===`) to the stored one. User-defined `==` or `hash` is never
called.

- Separately built Strings with the same text are the same value: no change.
- Two different objects with equal contents are a change.
- `4` and `4.0` are different identities: a change.
- Storing the same object again is never a change.

An Observable keeps its value, subscriptions and notifying flag in an ordinary
state record of its own. Freezing in Protos is shallow: `observable.freeze()`
or `subscription.freeze()` freezes only the outer object, so writing,
subscribing and unsubscribing keep working. Reaching into that internal record
reflectively is not part of the supported API.

Ordinary object slots are not reactive. Changing a field, an Array element or a
Map entry inside the stored object is not a write and is not observed. To
publish such a change, store a different object.

## Subscriptions

`subscribe(callback)` registers a Closure and answers a subscription. The
callback runs synchronously inside `set`, in registration order, with the
previous and the new value. Its result is ignored.

```js
temperature: Observable(20)
alarm: temperature.subscribe((previous, value) => {
    if(value > 30) { print("too hot") }
})
temperature.set(35)           // too hot
alarm.unsubscribe()           // answers null; calling it again is harmless
```

Only a real Closure is accepted (a receiver-bound method extracted with
`object.method` is one); an object that is merely callable through a `call`
slot is rejected. Registering the same Closure twice creates two independent
subscriptions.

Registration and removal are explicit. A subscription stays active until
`unsubscribe()` removes it; removal also drops the subscription's references to
the observable and the callback.

During one notification:

- a subscription created by a callback does not receive the current change;
- a subscription removed before its turn is skipped;
- removing a subscription whose callback is already running does not stop it.

### One write at a time per observable

While an observable is notifying, every `set` on that same observable signals
an Error, even one that would store the identical value. Reading it, adding or
removing subscriptions and writing other observables are all allowed. A cycle
in which observers write back to an observable that is still notifying
therefore fails instead of looping.

### Failures are fail-fast

The value is committed before any callback runs. If a callback signals an
Error (or leaves by a non-local return or cancellation), that propagates out of
`set` unchanged: the new value and every earlier callback effect remain, the
remaining callbacks are not called, and nothing is retried. The observable then
accepts writes again.

### Synchronous callbacks and suspension

Callbacks are ordinary synchronous calls. Asynchronous work happens only if the
callback starts it, for example with `.future()`; a returned Future is not
awaited. If a callback suspends, for example by calling `value()` on a pending
Future, the observable stays in its notifying state until the callback
finishes, so other Tasks cannot write it meanwhile. Keep callbacks short when
the observable is written often.

## Computed values

A `Computed` names its source observables explicitly and calculates a result
only when asked.

```js
price: Observable(12)
quantity: Observable(3)
total: Computed(Array(price, quantity), (unitPrice, units) => unitPrice * units)
print(total.value())          // 36
quantity.set(4)
print(total.value())          // 48
```

- The sources Array is copied and frozen at construction; later changes to
  your Array do not matter. Each source must be a distinct `Observable`.
- `value()` reads the stored value of every source directly from the
  Observable's library state, in order; it does not call the sources'
  `value()` methods, so overriding a source's `value()` does not change
  what a Computed sees. It then calls the calculation once with those values.
  Nothing is cached: every call calculates again, and
  nothing is recomputed automatically when a source changes.
- Reading the sources is not a deep copy: a mutable object is passed by
  reference.
- If the calculation suspends, its arguments stay the values read when the
  call started; another Task may change the sources meanwhile without
  affecting this evaluation.
- An observable that the calculation reads without declaring it as a source is
  an ordinary read; it does not become a dependency.

### Invalidation

`onInvalidate(callback)` registers the callback on every source and answers one
subscription that removes all of them. The callback receives no arguments.

```js
stale: { flag: false }
watch: total.onInvalidate(() => { stale.flag = true })
price.set(13)                 // stale.flag is now true; nothing was calculated
watch.unsubscribe()
```

Invalidation means "a source changed", not "the result changed". It never runs
the calculation, so it is also reported when the result would be the same, and
for a source the calculation would not use this time. Each source change
reports separately; there is no batching and no guaranteed delivery (a failing
earlier observer can prevent later ones from running).

## Coherent changes

Every `set` is one independent change. Writing two observables one after the
other lets observers see the combination in between:

```js
width: Observable(1)
height: Observable(1)
area: Computed(Array(width, height), (w, h) => w * h)
area.onInvalidate(() => { print(area.value()) })
width.set(4)                  // 4  (4 x 1, an intermediate state)
height.set(5)                 // 20
```

When several fields must change together, keep them in one state object and
replace that object: one write, one notification.

```js
size: Observable({
    width: 1
    height: 1
})
size.set({
    width: 4
    height: 5
})
```

## Actors and parallel work

Observables are ordinary Actor-local objects. An observable with a subscription
holds a Closure and therefore cannot be sent to another Actor. Send the data
from `value()` instead: it crosses as an ordinary copy when its object graph
satisfies the ordinary transfer rules (a stored Closure or Future, for
example, still cannot cross). Nothing propagates
between Actors or parallel computations: a copy is independent.

## Not provided

There are no reactive widgets, automatic dependency tracking, caching,
batching or transactions, reliable delivery or distributed observables.

## API reference

| Operation | Arguments | Result |
|---|---|---|
| `Observable(initialValue)` | any value | a new independent Observable |
| `observable.value()` | none | the exact stored value |
| `observable.set(value)` | any value; signals while this observable is notifying | the observable |
| `observable.subscribe(callback)` | a Closure called as `callback(previous, value)` | a new subscription |
| `Computed(sources, calculate)` | an Array of distinct Observables; a Closure invoked with the source values as positional arguments | a new Computed |
| `computed.value()` | none | the exact result of `calculate(...sourceValues)` |
| `computed.onInvalidate(callback)` | a Closure called with no arguments | a new grouped subscription |
| `subscription.unsubscribe()` | none; repeatable | `null` |

Invalid arguments (a non-Closure callback, a bad sources Array, an
uninitialized receiver) signal an ordinary `Error` before anything changes.
Failures while an admitted callback runs are different: a callback that
signals an Error does so after the new value has been committed, and that
value stays. Ordinary flexible Closure argument binding applies: surplus
positional arguments are ignored and omitted parameters receive null or
their declared defaults.

## Learning material

- Tutorials:
  [observable values](../../../protos/tutorials/21-observables/01-observable-values.protos),
  [subscriptions](../../../protos/tutorials/21-observables/02-subscriptions.protos),
  [computed values](../../../protos/tutorials/21-observables/03-computed-values.protos),
  [composite state](../../../protos/tutorials/21-observables/04-composite-state.protos).
- Examples:
  [configuration](../../../protos/examples/observable/configuration.protos),
  [progress](../../../protos/examples/observable/progress.protos),
  [inventory](../../../protos/examples/observable/inventory.protos).
