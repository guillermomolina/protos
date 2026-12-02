# Core Timing capability (D269-F2, D269-F2.1-B)

## 1. Protocol and authority

`Timing` is an authority-free, frozen standard Core protocol whose immediate
delegation parent is `Object`. Its only own methods are the three ordinary
operations:

```protos
timing.monotonicNanoseconds()        // -> Integer
timing.atNanoseconds(deadline)       // -> Future
timing.observeUntil(source, deadline) // -> Future
```

The protocol is retained privately by Core. It is not a Prelude binding, a
constructor, a Standard Library module or an ambient service. Possessing its
prototype, copying ordinary slots or delegating to a grant or to the protocol
cannot create authority. Only an authentic host-provisioned grant, or an
Actor-local representation derived from one under §8, authorizes operations;
apparent shape or delegation-parent equality alone is insufficient.

The three operations are ordinary messages. Timing introduces no grammar,
intrinsic selector semantics, primitive type, public Timer or Deadline value,
sleep instruction, periodic timer or hidden Task.

Timing authority is independent of Process, Filesystem, Network, Resolver,
Entropy, Clock, external execution, inspection and foreign access. None
implies or is implied by Timing. `PROCESS_IO.md` owns initial RootActor
bootstrap placement and opt-in policy. Without explicit authorization the
bootstrap-local `timing` slot is absent, never a `null` placeholder. Importing
code does not acquire Timing.

## 2. Monotonic coordinates

```protos
timing.monotonicNanoseconds()  // -> Integer
```

The operation accepts exactly zero arguments and synchronously returns one
exact nonnegative semantic `Integer`: the elapsed nanoseconds of the grant's
**temporal domain** since that domain's origin. The origin is non-civil,
belongs to the provisioned temporal domain and is fixed when the domain is
provisioned at runtime. Every Actor-local representation derived from one
grant (§8) shares that temporal domain and its origin.

Successive samples of one temporal domain are nondecreasing; repeated equal
samples are permitted. Nanoseconds specify the integer unit, not physical
resolution. There is no portable guarantee that the coordinate advances while
the host is suspended, no wall-clock conversion, no global epoch and no
comparison of coordinates across temporal domains, Processes or Nodes. There
is no signed-64 semantic maximum: a coordinate is an exact mathematical
Integer.

An implementation must not report an elapsed interval that its host counter
cannot reliably establish. An observation that would be negative, would
decrease, or cannot otherwise be established is a provider failure (§5).

A deadline is an ordinary nonnegative `Integer` interpreted in the temporal
domain of the receiving capability. It carries no hidden authority or
provenance. Completed Integer observations are ordinary transferable numeric
data.

Observation creates no Future, Task, suspension, background work, guest
callback or Standard Library import. Loading the source-backed protocol
performs no observation.

## 3. One-shot timers

```protos
timing.atNanoseconds(deadline)  // -> Future
```

The operation accepts exactly one argument, a nonnegative semantic `Integer`,
including values beyond the signed-64 range. It returns a fresh ordinary
non-task-backed Future that resolves to canonical `null` no earlier than the
moment the temporal domain reaches `deadline`. When the deadline is already
reached at admission the Future may already be resolved. Terminal publication
and consumer resumption may occur later than the deadline; no upper bound on
that delay is defined.

Cancelling the timer Future before its outcome has been irreversibly selected
requires an observation of the temporal domain. If that observation establishes
that the deadline has not been reached, the Future is cancelled with the ordinary
cancelled state. If it establishes that the deadline has been reached, the
resolution is selected even if the corresponding host notification has not yet
been delivered. If the observation fails, the Future fails with a fresh
`IOError`; a failed observation is never evidence that the deadline has not
been reached. Ordinary cancellation after irreversible selection never rewrites
that outcome. The same rule applies to cancelling an observation (§4), whose
established expiry selects `DeadlineExceeded`.

## 4. Exact Future deadline observation

```protos
timing.observeUntil(source, deadline)  // -> Future
```

The operation accepts exactly two arguments: `source`, a genuine Future of the
current Actor execution domain, and `deadline`, a nonnegative semantic
`Integer`. It returns a fresh ordinary non-task-backed observation Future. The
observation neither owns nor cancels `source`; `source` keeps its producer,
ownership, adoption and cancellation contract unchanged.

The decisive source event is the original semantic terminal transition of
`source` (resolution, failure or cancellation). Delayed notification, callback
execution, Task resumption or kernel completion time never replaces that event.
Outcomes are selected as follows:

| Condition | Observation outcome |
| --- | --- |
| Admission at or beyond the deadline | fails with `DeadlineExceeded` |
| Admission before the deadline, source already terminal | mirrors the source |
| Pending source becomes terminal before the deadline | mirrors the source |
| Source becomes terminal exactly at the deadline | fails with `DeadlineExceeded` |
| Source becomes terminal after the deadline | fails with `DeadlineExceeded` |
| Observation cancellation wins before the deadline and before irreversible selection | cancelled |
| Ordinary cancellation after irreversible selection | selected outcome preserved |

Admission at or beyond the deadline selects `DeadlineExceeded` even when the
source became terminal earlier. A source terminal transition and the
deadline are compared in the observation's temporal domain at the source's
terminal transition: equality selects `DeadlineExceeded`.

Mirroring preserves the exact resolved value, or the exact recorded Error
object of a failed source, without guest callbacks and without adoption. A
cancelled source yields the ordinary cancelled state. Each expired observation
records one fresh `DeadlineExceeded` occurrence; repeated observation of that
failed Future preserves that recorded Error identity. Independent observations
of one source are independent Futures: they share neither identity nor
cancellation ownership, and cancelling one never removes or affects another.

Core still defines no generic `Future.race`, `Future.select` or wait-any
operation (`../concurrency/FUTURES_AND_TASKS.md` §24F). The temporal ordering
above is the independent semantic ordering contract that §24F requires.

## 5. Errors

| Category | Used for |
| --- | --- |
| `InvalidIOArgument` | invalid receiver, arity, non-Integer or negative deadline, or a `source` that is not a genuine Future of the current Actor execution domain |
| `IOLifecycleError` | retired authority |
| `IOCapacityExhausted` | refusal by the bounded registration admission of §6 |
| `IOError` | provider failure, including an observation that cannot be established |
| `DeadlineExceeded` | expired `observeUntil` observation |

`DeadlineExceeded` delegates directly to `Error` (`../semantics/ERRORS.md`). It
is neither an `IOError` nor `Cancelled`.

Semantic argument validation precedes every temporal observation and provider
registration. `monotonicNanoseconds` reports every failure by an ordinary
synchronous signal. `atNanoseconds` and `observeUntil`, once successfully
dispatched, report semantic validation and operational failures through fresh
failed Futures; ordinary language-level failures before successful dispatch
(for example lookup or arity failures of the message send itself) keep their
existing semantics. Host implementation details must not escape through
provider-failure diagnostics. A provider failure observed while selecting the
outcome of one observation fails only that observation; it never delays,
alters or fails `source`.

## 6. Registrations, retention and limits

Each pending timer or observation holds at most one registration in its
temporal domain and, for an observation, one registration on `source`. Every
terminal outcome, cancellation, retirement and termination removes or safely
retires those registrations; a cancelled registration does not retain guest
state indefinitely. An already-decidable operation creates no registration.

Each temporal domain admits a finite, implementation-defined number of
simultaneously retained registrations. The bound is not a portable minimum or
a language-visible constant. A registration is retained from admission until
its outcome is published or discarded and every host notification registered
for it has been withdrawn or has completed. An already-decidable operation
consumes no registration capacity. An operation that would exceed the bound is
refused with a fresh failed Future of `IOCapacityExhausted` and creates no
registration.

A deadline beyond the host's notification range remains valid and is never
truncated; the implementation may wait in bounded steps and re-establish the
exact deadline before each subsequent step. A host notification that arrives
before the deadline is reached never resolves a timer or expires an
observation early. No recurring background polling exists while no operation
requires it. Synchronous observation, an already-decidable operation and a
grant without operations require no host notification service.

## 7. Lifetime, termination and revocation

A grant belongs to its provisioning host and at most one Process incarnation.
It cannot be reused in another Context, rebound or revived. There is no guest
`close()`, Closable implementation or lifecycle Future.

**Actor termination.** As an explicit exception to the general
non-task-backed Future termination rule, the termination cutover of an Actor
retires that Actor's local Timing registrations and cancels every still-pending
timer and observation Future it originated, including one whose outcome was
already selected internally but not yet published as a terminal Future state.
A Future that is already terminal is never rewritten. Retiring an observer
never alters its `source`. Termination waits for no timer or observation, adds
no termination obligation and runs no guest code, and it requires no successful
temporal observation. This exception does not
extend the committed lifecycle-close publication of `IO_CORE.md`. Termination
of one Actor never revokes another Actor's Timing representation.

**Host revocation.** Host revocation of a grant retires its temporal domain for
every Actor-local representation at one cutover. For an Actor that remains
active, outcomes irreversibly selected before the cutover are preserved. Every
operation still undecided at the cutover follows the retirement rule, whatever
order in which an implementation visits pending registrations: an established
timer expiry resolves to `null`, an established observation expiry fails with
`DeadlineExceeded`, and otherwise the operation fails with a fresh
`IOLifecycleError`. A source terminal transition after the cutover never
selects the source's outcome for such an observation. Expiry is established at the
retirement frontier itself, from the temporal coordinate established at the
cutover (or, when no new coordinate can be established then, the last
coordinate previously established in that domain); a deadline reached only
after the cutover, during later registration withdrawal or publication, never
converts a retirement failure into expiry. Later operations of a retired
representation report `IOLifecycleError` (`monotonicNanoseconds` by signal, the
asynchronous operations by failed Future). Process termination and Context
shutdown retire the corresponding authority and its registrations without
requiring guest execution.

## 8. Isolation and explicit Actor provisioning

A genuine Timing capability may be explicitly included in the `Actor.spawn`
initialization arguments (`../concurrency/ACTORS.md` §8) for a same-Process
child, under the same atomic graph validation and same-Process placement
contract as `TcpAcceptor` (`NETWORK.md` §11). The destination receives one new
Actor-local representation per source identity in the transferred graph,
sharing the same temporal domain and origin; aliases within the graph remain
aliases. No source-local slot, structural state, pending Future or ordinary
mutable Protos identity is copied or shared. A representation that is retired,
foreign to the spawning Actor's domain or Process, or otherwise not authentic
fails the complete initialization with `NonTransferableValue`.

A Timing capability is an ordinary object: as for `TcpAcceptor`, ordinary
structural slots that guest code adds to it confer no authority, and explicit
spawn provisioning omits them.

Timing is otherwise non-transferable: ordinary `send`, `request`, replies,
cross-Process placement and isolated P execution reject graphs reaching it,
including nested containers, cycles and delegation-parent edges, with
`NonTransferableValue` or `NonParallelValue`
(`../concurrency/PARALLEL_EXECUTION.md`). No Actor inherits `timing`
implicitly. Completed Integer observations remain ordinary data.

## 9. Composition and limits

Relative delays, periodic execution, retries, backoff and other application
policies are ordinary Protos composition over these operations:

```protos
deadline: timing.monotonicNanoseconds() + 250000000
outcome: timing.observeUntil(work, deadline)
```

Timing performs no implicit producer cancellation, connection abort, resource
close or preemption. A deadline does not prove that an external operation had
no effect, cleanup may exceed a deadline, and Timing provides no hard real-time
publication or physical resource-release bound. Explicit TCP abort remains
governed by `NETWORK.md`.

## 10. Hosts and portability

Trusted hosts may inject deterministic time providers. Guest code cannot
create a grant or select a provider. JVM embedding and the standalone JVM and
native CLI preserve the same observable contract; no syscall, operating system
or physical resolution is mandated. Observations occur at runtime, never during
compilation or native image generation. Retention is bounded under §6, and a
program that does not use Timing pays for none of it.
