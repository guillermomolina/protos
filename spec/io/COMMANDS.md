# Standard Library external commands and byte pipelines

Language version: 0.1
Status: Draft
Decision: D274-C1

This document is the primary normative owner of `std:io/commands`, an
independently importable ordinary Standard Library MODULE that composes the
existing external execution capability into reusable command descriptions and
ordered streaming byte pipelines. It introduces no grammar construct, Core
type, Prelude binding, Error prototype, runtime family, scheduler, native
transport or authority.

The following owners remain authoritative and are not redefined here:

- `EXTERNAL_PROCESS.md`: the execution grant, `start`, children, endpoints,
  `ExitStatus`, launch commitment, termination requests and Process custody;
- `BYTE_IO.md` and `IO_CORE.md`: `ByteReadable`, `ByteWritable`, `Closable`,
  operation Futures, commitment, closure, backpressure and I/O Error
  categories;
- `../concurrency/FUTURES_AND_TASKS.md` and `../concurrency/ACTORS.md`:
  Futures, `then`, cancellation, structured ownership, `ensure` unwind and
  Actor termination;
- `../semantics/ERRORS.md`, `../semantics/MODULES.md` and
  `../semantics/VALUES_AND_COLLECTIONS.md`: Error identity and cleanup
  precedence, module import, and collections.

## 1. Scope, authority and non-goals

`std:io/commands` is ordinary library code over public protocols. Importing it
creates no execution capability, external child, Task, worker, transport,
scheduler or pending operation, and grants no authority. The module never
obtains, infers or stores execution authority on its own: a run receives the
execution capability as an explicit argument from code that already holds it.

The module does not invoke a shell and does not parse command strings. There is
no shell syntax, quoting, expansion, globbing, command substitution, pipe
grammar, native direct pipe, process group, job control, PTY, portable signal
number, descendant-tree termination, timeout, environment inheritance,
automatic text conversion, whole-output capture or distributed execution.
The module launches only with `start` and never uses an owned group
(`EXTERNAL_PROCESS.md` §7.1) by itself.

A command description is data. A **live child** is a capability-backed
`ChildProcess` created by `execution.start` (`EXTERNAL_PROCESS.md` §2). An
external child is an operating-system process, never a Protos Process
(`PROCESS_IO.md`).

Filesystem confinement does not confine an external child
(`EXTERNAL_PROCESS.md` §1).

## 2. Public API

The public module members are exactly:

```text
Commands.command(executable, arguments, environment, workingDirectory)
    -> frozen command description
Commands.run(execution, commands, stdin, stdout, stderr)
    -> live run handle
```

The live run handle exposes exactly:

```text
run.wait()  -> Future<RunResult>
run.stop()  -> run
```

Every argument is required. There are no default arguments, overloads,
implicit execution authority or implicit environment. Ordinary invocation,
arity and dispatch rules apply first.

The private objects that implement a run (coordinator, workers, ledgers,
records of pending operations) are not public types and have no observable
identity beyond this section.

## 3. Command descriptions

`command(executable, arguments, environment, workingDirectory)` validates and
snapshots its arguments and answers a fresh frozen ordinary object whose own
slots are exactly `executable`, `arguments`, `environment` and
`workingDirectory`.

| Argument | Admitted values |
|---|---|
| `executable` | a `String` |
| `arguments` | a standard `Array` containing only `String`s |
| `environment` | a normal standard `Map` whose keys and values are all `String`s |
| `workingDirectory` | `null` or a `String` |

An `IdentityMap`, a non-Map, a non-Array or any element outside these domains
is rejected. Invalid data signals an ordinary synchronous `Error`; no
description is produced.

The description holds a fresh frozen `Array` copy of `arguments` and a fresh
frozen normal `Map` copy of `environment`. The caller's `Array` and `Map` are
never frozen, retained or mutated, and their later mutation does not affect the
description. The `Map` is the **complete** environment of the child: an empty
`Map` selects an empty environment and nothing is inherited.

Descriptor construction performs only these portable domain checks. Native
representability (including embedded NUL), native environment-name
equivalence, executable resolution and working-directory admission belong to
`execution.start` (`EXTERNAL_PROCESS.md` §3.6) and are observed only when a run
starts that stage.

A description contains data only: no execution authority, child reference,
registry entry, executable closure or identity token. Descriptions are
reusable across repeated and concurrent runs.

## 4. Run admission

`run(execution, commands, stdin, stdout, stderr)` performs admission
synchronously, before any Task, external child or operation exists:

1. `commands` must be a nonempty standard `Array`; its elements are snapshot.
2. `stderr` must be a standard `Array` with exactly one entry per command; it
   is snapshot.
3. Each element of `commands` must be an ordinary object whose own slots are
   exactly the four description slots. Each is snapshot through the same
   validation as §3. A structurally equivalent ordinary record is admitted;
   descriptions are not authenticated by ancestry, registration or identity.
4. Malformed input signals an ordinary synchronous `Error`.

`stdin` is `null` or a `ByteReadable`; `stdout` and each `stderr` entry are
`null` or a `ByteWritable`. These are **borrowed** application endpoints.
Admission does not read, write, flush or close them and introduces no trait
introspection; a nonconforming object fails through ordinary dispatch when it
is first used. The supplied `execution` value is retained; admission performs
no speculative start.

Later mutation of the caller's Arrays or of description fields does not affect
the run. On success `run` answers a fresh Actor-local live run handle
immediately. The run's work is performed by one ordinary structured producer
(a `Closure.future()` Task) of the invoking execution
(`FUTURES_AND_TASKS.md` §24) and by ordinary same-Actor child Tasks of that
producer. A run creates no detached Task, Actor or scheduler.

## 5. Pipeline topology and launch

For `N` commands, stage `i` (zero-based) runs `commands[i]`. Bytes flow:

- from borrowed `stdin` to stage 0's stdin, when `stdin` is non-null;
- from stage `i`'s stdout to stage `i + 1`'s stdin (a **link**);
- from stage `N - 1`'s stdout to borrowed `stdout`, or are drained and
  discarded when `stdout` is `null`;
- from each stage's stderr to `stderr[i]`, or are drained and discarded when
  that entry is `null`.

Stages are started one at a time from the last stage toward the first, with
`execution.start(description.executable, description.arguments,
description.environment, description.workingDirectory)`. At most one start is
outstanding. Immediately after a child is acquired its three endpoints are
acquired, its exit observation is submitted, its stderr route and (for the last
stage) its stdout route begin, and the link to the following stage begins. After
stage 0 is acquired the input route begins when `stdin` is non-null; otherwise
stage 0's stdin is closed to deliver EOF. A one-command run follows the same
rules.

No further stage is started once the run is stopped (§8).

## 6. Byte transfer

Each route is an independent ordered transfer with at most one outstanding
operation. A route repeatedly reads with `read(maxBytes)` and, when a
destination exists, writes the exact returned `Bytes` value and awaits that
write before the next read. A short read is normal. A `null` read ends that
source for the run, even for a borrowed source that could later become readable
again. Each stream's byte order is preserved; no global order across streams is
defined.

The implementation-selected `maxBytes` is finite. Payload retention is bounded
per route by that chunk bound; coordination state is proportional to the number
of commands, excluding recorded failure and cancellation records. No route
converts, decodes or encodes bytes, captures whole output, buffers through an
unbounded queue, retries a failed write or `IOError`, or guesses the prefix a
failed write contributed.

On ordinary EOF the route closes the owned child endpoints it used: the
receiving child stdin after every earlier write completed, and the drained child
stdout or stderr. When one route closes two owned endpoints, both closes are
submitted before either is awaited. Borrowed endpoints are **never** closed,
flushed, aborted or shut down by a run.

Each non-null read result must be a nonempty standard `Bytes` sequence of at
most the requested size (`BYTE_IO.md`). Any other result, and any operation
return value that is not an operation Future, is a malformed protocol return:
it is an ordinary Error (§10), never forwarded, never taken as EOF and never
recorded as an operation failure.

Several routes may share one borrowed destination. Their writes are ordinary
invocations on that object, keeping its own invocation-order contract; no extra
lock, identity comparison or cross-route chronological order is introduced.

Child exit is not EOF (`EXTERNAL_PROCESS.md` §§5-6): exit observation and every
route complete independently.

## 7. Operations, failures and cancellations

Each required operation of a run belongs to exactly one record identified by:

| Field | Values |
|---|---|
| `stage` | zero-based stage Integer |
| `phase` | `"launch"`, `"transfer"`, `"wait"`, `"terminate"`, `"close"` |
| `stream` | `null`, `"stdin"`, `"stdout"`, `"stderr"` |
| `operation` | `"start"`, `"read"`, `"write"`, `"wait"`, `"terminate"`, `"close"` |

Attribution: a link read belongs to the upstream stage's `"stdout"` and a link
write to the downstream stage's `"stdin"`; an input read or write belongs to
stage 0 `"stdin"`; a final output read or write belongs to stage `N - 1`
`"stdout"`; a stderr read or write belongs to its own stage `"stderr"`; start,
wait and terminate have stream `null`; a close belongs to the closed endpoint.

A **failed** operation is recorded with the exact Error its Future reports; the
Error is never replaced, wrapped, normalized or frozen. A **cancelled**
operation is one whose Future is genuinely `cancelled`. A failed Future whose
stored Error delegates to `Cancelled` is a failure, not a cancellation; the two
are distinguished by the existing observation contract (repeated observation of
a cancelled Future signals fresh occurrences, of a failed Future the same
stored Error; `FUTURES_AND_TASKS.md` §29). Each actual failure or cancellation is
recorded exactly once.

Cancellation of the Task observing an operation is a structured control
transfer of that Task, not an operation cancellation, and is never recorded as
one.

A nonzero exit or verified signal termination is ordinary data, not a failure.
A wait that cannot establish a verified status fails with `IOError`
(`EXTERNAL_PROCESS.md` §5) and is recorded as a `"wait"` failure; no status is
synthesized.

A stop is requested (§8) as soon as any required operation fails or is
cancelled, including a failed start.

Every required operation is observed independently of every unrelated
route: an exit observation, a route's transfer or close, and the close of the
first stage's stdin for a `null` input each latch the stop as soon as their own
failure or cancellation is observed, without waiting for another route or for
EOF.

A failed Future whose stored Error delegates to `Cancelled` keeps that exact
Error identity as a failure record.

Errors of the library itself, of nonconforming endpoints and of malformed
protocol returns are not operation outcomes. Such an unexpected Error latches
the stop, and the run's producer fails with that exact Error under ordinary
failing-Future semantics (§10); no result is published.

## 8. Stop

`run.stop()` sets the run's stop latch synchronously and answers the same run
handle. It is explicit, idempotent and never waits. After the run's result has
been published it has no effect. A stop latched before the run's producer first
executes prevents every start.

The same latch is set by any required-operation failure or cancellation. A
nonzero or signal exit alone does not set it.

When the latch is set, the run first submits, without awaiting any of them:

1. cancellation requests for pending starts and transfers;
2. one best-effort `terminate()` request for every acquired child;
3. one `close()` request for every acquired owned endpoint not already
   submitted for close;

and keeps every exit observation. Requests are submitted for all children and
endpoints before any outcome is awaited, and none is repeated.

A synchronous Error raised while submitting one request does not prevent the
other submissions; it is then an unexpected Error of the run (§7).

A stop does not cancel the producer: the producer continues to observe the
actual outcome of every required operation. Failures and cancellations caused by
the stop (for example `IOLifecycleError` from a read of a closed endpoint, or a
cancelled read) are recorded like any other.

Cancelling a start does not establish that no child exists
(`EXTERNAL_PROCESS.md` §4). The run observes the original start Future. If it
yields a child after the stop, that child is recorded as acquired, its endpoints
are acquired, termination and close requests are submitted for it, and its exit
is observed; no further stage is started. A start that fails or is genuinely
cancelled records that outcome.

A stop may terminate a child before it would naturally have exited, and a
failed or stopped pipeline is not guaranteed to deliver every byte a child
emitted before the cleanup. An ordinary early closure by a downstream consumer
races with the upstream writes, so different runs of the same pipeline may
observe different sets of outcomes; the deterministic record ordering of §9
orders the outcomes actually observed and does not make racing effects
identical.

`stop()` does not promise that a child exits, that descendants are terminated,
or that the run completes by any deadline. Native resources not yet discharged
remain under the existing Process custody (`EXTERNAL_PROCESS.md` §8); a run
never transfers custody.

## 9. Wait and the result

`run.wait()` answers a fresh ordinary downstream Future of the run's producer on
every call. Cancelling such a Future cancels only that observation: it never
cancels the producer, stops the run, cancels another observation, terminates a
child or revokes a capability. Successful observations of a completed run answer
the identical result object.

A run publishes its result only after every required operation outcome has been
observed, every route has finished, every acquired owned endpoint has been
submitted for close and every acquired child's exit observation has completed.
The result is a fresh frozen ordinary object with exactly these own slots:

| Slot | Content |
|---|---|
| `started` | frozen `Array` of Booleans in stage order; `true` only for a stage whose child was acquired |
| `statuses` | frozen `Array` in stage order of verified `ExitStatus` values or `null` |
| `failures` | frozen `Array` of frozen records with exactly `stage`, `phase`, `stream`, `error` |
| `cancelledOperations` | frozen `Array` of frozen records with exactly `stage`, `phase`, `stream`, `operation` |
| `error` | the `error` of the first record of `failures`, or `null` |
| `stopped` | `true` when the stop latch was set before publication |
| `success` | see below |

`success` is `true` exactly when every stage was acquired, every status is a
verified normal exit with exit code `0`, no required operation failed or was
cancelled, and the run was not stopped.

Records are ordered deterministically by phase (`launch`, `transfer`, `wait`,
`terminate`, `close`), then stage, then stream (`null`, `stdin`, `stdout`,
`stderr`), then the order in which the run issued the operations. The order does
not depend on which failure first caused a stop. No failure is suppressed,
including failures induced by a stop, and no shell `pipefail`, `SIGPIPE`
inference or status replacement is applied.

Completion may never occur: a committed operation, a descendant retaining a
writer, an unresponsive child or a borrowed endpoint may delay it indefinitely.

## 10. Structured cancellation and abnormal termination

The run's producer executes under `ensure`. When the producer's Task is
cancelled or fails unexpectedly, its unwind sets the stop latch, submits the
requests of §8, retains every pending operation, and observes the outcomes of
outstanding operations while the Actor remains live, recovering a child from a
start that committed late. Abnormal unwind never produces a result: the
producer's Future becomes `cancelled` or `failed` under the ordinary unwind and
cleanup-precedence rules (`FUTURES_AND_TASKS.md` §24, `ERRORS.md`).

During abnormal unwind each outstanding operation is observed through a fresh
downstream `then` continuation created inside the unwind, never by a direct
wait that depends on a publication the Actor may no longer accept. If the Actor
begins termination, those continuations are cancelled under the ordinary Actor
termination rules; their cancellation is not evidence that the original
operation was cancelled, so no source failure, cancellation or acquired child is
fabricated. A continuation that failed with the operation's stored Error,
including a stored `Cancelled` Error, reports that failure; only a genuinely
cancelled continuation leaves the operation's outcome unknown to the cleanup.
Children and native obligations not discharged by then remain under
Process custody (`EXTERNAL_PROCESS.md` §8).

## 11. Platform limits

Verified `ExitStatus` classification, termination delivery and endpoint
behavior are those of the execution backend (`EXTERNAL_PROCESS.md` §10). A
backend that cannot verify a terminal category reports `IOError` for waits,
which a run records as `"wait"` failures. The chunk size used for reads is an
implementation choice, not a portable guarantee.
