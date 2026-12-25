# Process, I/O, Filesystems, and Authority

> **Status:** Non-normative programming guide
>
> **Primary normative owners:** `spec/io/PROCESS_IO.md`, `spec/io/IO_CORE.md`,
> `spec/io/BYTE_IO.md`, `spec/io/TEXT_IO.md`, and `spec/io/FILESYSTEM.md`
>
> Related normative owners: `spec/io/NETWORK.md`,
> `spec/concurrency/FUTURES_AND_TASKS.md`,
> `spec/concurrency/ACTORS.md`, `spec/concurrency/PARALLEL_EXECUTION.md`,
> `spec/semantics/VALUES_AND_COLLECTIONS.md`, and `spec/semantics/ERRORS.md`

## Write output and access a file

Begin with the [system-resource lessons](../../protos/tutorials/12-system-resources/).
Run the process-output lesson first; for the filesystem round trip, grant an
existing disposable directory as described in the
[tutorial overview](../../protos/tutorials/README.md). Use
[the launcher table](#what-each-launcher-grants) to check which capabilities
your execution host supplies.

Then continue with three filesystem lessons:
[portable paths](../../protos/tutorials/12-system-resources/10-portable-paths.protos)
(lexical Path operations, no grant),
[file and directory operations](../../protos/tutorials/12-system-resources/11-file-and-directory-operations.protos)
(`--allow-filesystem=<dir>`) and
[temporary files](../../protos/tutorials/12-system-resources/12-temporary-files.protos)
(`--allow-filesystem=<dir>` and `--allow-entropy`).

Tests of an external package project receive authority differently: the
Test Tool hands each Case an `environment` object, and a read-only fixture
directory granted with `protos test --project . --fixtures DIR` is reached
as `environment.filesystem`, never through an ambient `filesystem` binding.
Network and Resolver are likewise separate Case grants
(`--allow-network`, `--allow-resolver`). See
[the Case environment](tools/test-tool.md#fresh-process-and-the-case-environment).

## Understand the model

Protos I/O is organized around explicit capabilities rather than a global
operating-system namespace.

The key mental model is:

> A `Process` is a Protos execution domain and custodian of Process-local
> bootstrap authority. `Filesystem` is a separate namespace capability. `Path`
> is an authority-free structural value. Open `File`, byte-stream, and text
> wrappers expose only the operations their concrete capabilities actually
> support.

That separation is deliberate.

A path does not grant access to anything.

A Process does not imply filesystem authority.

An imported module does not automatically inherit ambient Process or Filesystem
authority.

A wrapper does not automatically inherit every capability of the object it
wraps.

I/O that may wait returns ordinary Futures and suspends only when ordinary Future
operations such as `value()` are used.

## Start with authority, not filenames

A useful way to read Protos I/O code is to ask:

```text
What value carries the authority for this operation?
```

For example:

```text
Path.relative().child("settings.json")
```

only constructs a Path value.

It does not read a file, consult the current directory, touch an operating-system
namespace, or discover a default Filesystem.

The actual authority enters here:

```text
filesystem.open(path)
```

where `filesystem` is an explicitly provisioned `Filesystem` capability.

This yields a general rule:

> Data that describes a resource and authority to access a resource are separate
> values.

The same boundary applies to native code: `import("std:ffi")` composes public
declarations without acquiring native authority, while
`import("ffi:sqlite3")` explicitly enters an external provider and logical
library that the host has authorized. This is trusted in-process C execution,
not a `Filesystem` capability: `Filesystem` does not confine native code. See
the [public `std:ffi` guide](library/ffi.md#security-and-limits) and its
[authority model](library/ffi.md#imports-and-authority).

That distinction keeps ordinary data transferable and easy to reason about while
making access boundaries visible.

## A Protos Process is not an operating-system process

Every Protos execution has exactly one Protos `Process` domain and begins with one
RootActor.

A standalone launcher may map that Process to one operating-system process, but
that mapping is not the language model.

A managed runtime could host Protos Processes differently.

The Process exists to define one execution/failure/bootstrap domain, not to expose
a portable PID, POSIX process table, signal API, subprocess API, or arbitrary host
process introspection.

Core v0.1 deliberately leaves those host/process-control facilities outside this
I/O model.

## The initial module receives `process` locally

Before the RootActor's initial module evaluates its first source expression, the
host provisions a local binding:

```protos
process
```

on that initial module's `moduleContext`.

This is bootstrap-local state.

It is **not**:

```text
a global variable
a prelude singleton
an intrinsic
an import side effect
a service locator
```

Imported modules do not receive `process` automatically.

If imported code needs Process authority, ordinary code must pass the capability
or a narrower capability derived from it.

This is the same explicit-authority principle used elsewhere in Protos.

## Filesystem authority is separately provisioned

A host may also provision a bootstrap-local:

```protos
filesystem
```

binding on the initial module context.

That authority is independent of `process`.

Possessing a Process capability does not provide an operation that recovers a
Filesystem.

When no default Filesystem authority is granted, the `filesystem` binding is
absent; it is not bound to `null`.

Imported modules likewise do not receive the initial Filesystem automatically.

This lets an embedder or tool give a program exactly the namespace authority it
needs without turning filesystem access into ambient global state.

The standalone application CLI is such a host. It trusts the local program you
start: without any permission option it grants the directory in which `protos`
was invoked, together with the other common capabilities (see
[Permissions of a local program](tools/cli.md#permissions-of-a-local-program)).
With `--restricted` it grants none, and `--allow-filesystem=<directory>` selects
another directory; see
[Explicit standalone Filesystem grant](#explicit-standalone-filesystem-grant-d248-b).
Bundled tools may receive specifically confined Filesystem capabilities
because their launcher contract grants them explicitly, and never receive the
CLI grant.

### Explicit standalone Filesystem grant (D248-B)

`protos --allow-filesystem=<directory> ...` (also with `-e`, the REPL, `run`
and `debug`) is a decision of whoever starts the Process, exactly like a Java
host choosing to provision a capability. It does not change the Process/Actor
authority model: the capability is still one bootstrap-local `filesystem`
binding of the RootActor's initial module, it is absent when no Filesystem is
granted, and nothing propagates it automatically.

The capability's namespace is the selected, already existing host directory,
recursively. `Path.relative()` names it, and every Path is resolved below it
through exact components without following links; the host path is never
visible to Protos code. A `File` keeps referring to the file it opened even if
that file's name is later renamed, replaced or removed.

There is one Filesystem API, served by one of two providers that the person
starting the Process selects with `--filesystem-mode` (D280-P2):

- `portable`, the default, uses the ordinary provider of the host filesystem.
  It relies on the host keeping the directory, its ancestors and its mounts
  stable and under the host's control while the program runs; it is not
  protection against another process changing that namespace concurrently.
- `reinforced` uses the kernel-confined Linux provider described below.

The selection happens once at startup and never falls back in either
direction. Safe byte publication additionally requires the host's explicit
`--assure-filesystem-ordinary-access-profile` on a `reinforced` grant (see
[Filesystem: explicit open, write, and close](#filesystem-explicit-open-write-and-close));
like the grant itself it stays host-local to this Process and implies no other
capability. A grant without `--filesystem-mode` prints one migration notice on
stderr, because before I194 the unqualified grant meant `reinforced`; existing
deployments that rely on kernel confinement add `--filesystem-mode=reinforced`.
Neither mode sandboxes the whole process.

Startup refuses the grant (exit `1`, before any guest code) when the directory
is missing, is not a directory or is a final symbolic link, or, under
`reinforced`, when the host cannot provide the kernel confinement that mode
relies on: Linux x86_64 with `openat2` and a Landlock ABI of at least 3. Under
`reinforced` the directory is opened once at startup and that opened
directory, not its path text, is the authority, no other mount is entered, and
every operation of one grant runs on its own Landlock-restricted thread. Namespace mutations such as `remove` and
`replace` are checked against the current directory hierarchy, including when
a parent directory was moved outside the grant after its descriptor was opened.
An already-open File retains access through its descriptor: moving its entry
does not retroactively revoke previously authorized reads or writes. This
confines the granted capability, not the whole JVM; see the
[CLI guide](tools/cli.md#filesystem-authority-d248-b--d280-p2--i155--i156--i194)
for the platform contract and the limits.

```protos
Files: import("std:io/files")
ProcessStreams: import("std:io/process_streams")

// Received through the RootActor bootstrap-local context.
store: filesystem
out: ProcessStreams.stdoutWriter(process)

// A nested file under the authorized directory; "logs" must already exist.
log: Path.relative().child("logs").child("today.txt")

file: store.open(log, read: true, write: true, create: true).value()
file.seekToEnd().value()
file.write(Encoding.UTF8.encode("started\n")).value()
file.close().value()

out.writeLine(Files.readAllText(store, log, Encoding.UTF8).value()).value()
```

Run it as `protos --allow-filesystem=./app-data app.protos` after creating
`./app-data/logs`. The ordinary lifetime and commitment rules apply unchanged:
`open(..., create: true)` publishes its creation only once the open commits;
each `write` commits independently and a failed write may contribute an
unreported prefix. If that prefix's length cannot be determined, the File's
logical position is indeterminate until a successful `seek` or `seekToEnd`.
The File stays bound to the resource it opened even if
its entry is later replaced or removed; and closing the File releases it. Any File still open when the Process terminates is
revoked with the capability. Neither `write`, `close` nor `replace` promises
crash durability; only an explicit `sync()` on a File that offers it requests
that, and Files of the portable provider do not offer it.

### Confined tree operations with `std:io/files`

`std:io/files` builds directory trees, exclusive writes, streaming copies,
tree copies, traversal and glob on top of the grant, entirely in Protos
source. It needs no extra authority: every call names `filesystem`
explicitly. What it relies on is the provider's stronger guarantees (no-follow
metadata, strict reads, exclusive creation, confined removal), which the
`--allow-filesystem` grant provides in both modes and other providers refuse
with `IOError` rather than approximating.

```protos
Files: import("std:io/files")
Paths: import("std:io/paths")

Files.createDirectories(filesystem, Paths.parse("logs/2026")).value()
Files.writeNewText(filesystem, Paths.parse("logs/2026/first.txt"), "one", Encoding.UTF8).value()
Files.copy(filesystem, Paths.parse("logs/2026/first.txt"), filesystem, Paths.parse("logs/copy.txt")).value()
Files.glob(filesystem, Paths.parse("logs"), "**/*.txt").value()
```

Bounded loading also uses explicit Filesystem authority:

```protos
bytes: Files.readBoundedBytes(filesystem, Paths.parse("logs/2026/first.txt"), 4096).value()
text: Encoding.UTF8.decode(bytes)
```

`readBoundedBytes` requires the provider's strict no-follow existing regular-file
read guarantees; a captured or suitably provisioned live read-only provider
can supply these without mutation authority. Unsupported providers fail closed
with `IOError`, with no weaker opening path. The required inclusive limit is
in encoded octets. At most one extra octet is read to detect excess; a larger
file fails without returning partial Bytes. No concurrent-content snapshot is
promised. To distinguish a potentially new file, observe `Files.metadata`
separately: only proven absence yields `null`; failed reading never means
absence, and the two observations are not atomic.

A Path below some `root` is only a **lexical subtree** of the capability: it
names entries by components, nothing more. The **authority boundary** is the
capability itself. Operating on `Paths.parse("logs")` does not create a
smaller capability, and a link inside `logs` that points elsewhere is neither
followed nor treated as a directory; traversal, copying and removal stop at
it. Conversely, nothing confines an operation to `logs` except the Paths you
pass: hand a narrower authority to other code only by granting a different
capability, not by choosing a subdirectory Path. These operations are not
atomic and see a live namespace: completed steps remain after a failure, and
concurrent changes may affect later steps. See
[`examples/filesystem/library-files.protos`](../../protos/examples/filesystem/library-files.protos)
and the [`std:io/files` reference](library/io.md#confined-file-and-tree-operations).

`Files.createTemporaryFile(filesystem, parent, entropy)` and
`Files.createTemporaryDirectory(filesystem, parent, entropy)` additionally
require an Entropy grant (given by default to a local command-line program, or
with `--allow-entropy`). They attempt
one exclusive creation with a name containing exactly 32 lowercase hexadecimal
characters from 16 random bytes; optional `prefix:` and `suffix:` must preserve
one portable component. A collision fails without retrying. The File operation
answers a frozen `{path, file}` record; the caller owns the live File, closure
and removal. Neither operation promises private permissions or automatic
deletion. Before publication the helper closes an acquired or late File on
cancellation, while leaving its pathname intact.

`Files.setTimes(file, accessedEpochNanoseconds, modifiedEpochNanoseconds)`
uses explicit exact Integer timestamps, including negative values, without a
Clock or implicit current time. Exact decomposition checks native seconds,
not whether the original nanoseconds fit 64 bits. It shares File ordering and
commitment, preserves the cursor and acts on the selected descriptor even if
the old pathname is replaced. Writable authority and optional provider support
are required. Linux checks exact readback and fails on clamping or unsupported
precision; after commitment a failure can leave changed timestamps without
rollback. These are Standard Library operations, with no new public Core
selectors. See the [temporary resources reference](library/io.md#temporary-resources-and-explicit-timestamps).

Because the grant belongs to the Process, a future Protos shell running many
commands inside one authorized session can hand the same capability to each
in-Process command explicitly, without prompting per operation. Child Protos
Processes are a separate design that has not been selected, and operating-system
child processes need their own `execution` grant (below); nothing about this
grant implies either.

In the standard Polyglot embedding, the initial module receives `filesystem`
only when the host Context effectively allows file access. Its base is the
Context's working directory within the filesystem provider the host configured,
and every operation goes through that provider, so a virtual, restricted, or
read-only provider keeps its restrictions. If file access is allowed but that
working directory cannot be safely established, the first evaluation fails
before any guest code runs instead of starting without the binding.

## External OS execution is a separate authority

Launching an operating-system program is not part of `process`. It needs its
own grant, `execution`. The command line includes it in the default permissions
of a local program; these commands grant it alone:

```sh
protos --allow-execution app.protos
protos run --allow-execution Main
```

In an embedding, the selection is `protos.AllowExecution` (see the Java
embedding guide). No other option implies it, and it implies nothing else: it
gives no Filesystem, Network, Resolver, Entropy or Clock authority, and no
shell. Only the initial RootActor module receives `execution`; imported modules,
spawned Actors and bundled tools do not receive it implicitly.

`start` takes exactly four arguments:

```protos
child: execution.start("/bin/echo", ["hello", "$HOME"], Map(), null).value()
```

1. the executable: an absolute path, or a simple name resolved by the host's
   fixed search policy (a relative path containing a separator is rejected);
2. the argument Array of Strings, passed exactly as given, with no shell
   expansion (`$HOME` above is printed literally);
3. the environment Map from String names to String values. It is the whole
   child environment and nothing is inherited. Duplicate names under the host's
   native name equivalence are rejected;
4. the working directory: an absolute String, or `null` for the grant's stable
   default directory.

Invalid arguments fail the returned Future with `InvalidIOArgument` before
anything is launched; an unresolvable program or a denied launch fails with
`IOError`. `start` never blocks the calling Actor: its Future resolves to a
`ChildProcess` once the child exists and is in Process custody.

A child has three independent byte endpoints. `child.stdin()` is writable and
closable; `child.stdout()` and `child.stderr()` are readable and closable. They
follow the ordinary byte I/O rules: reads return Bytes, `null` at EOF, or fail,
and cancelling a read never reorders or loses bytes. There is no text decoding,
no merging of stdout and stderr, and no automatic draining, so a child that
fills an unread pipe can block. Buffering is finite: a few kilobytes plus the
OS pipe per endpoint, so backpressure reaches the child instead of the host
collecting unbounded output. Closing stdin delivers every byte already written
and then sends EOF to the child; closing an endpoint never terminates the child.

`child.wait()` returns a fresh Future for the child's exit, and
`child.terminate()` submits a best-effort termination request. Exit is not EOF:
output produced before the exit can still be read afterwards.

**Ending a program and everything it started.** `terminate()` reaches only the
direct child, and a program can ignore it. When you need to end its descendants
too, launch it with `execution.startGroup`, which takes the same four arguments
as `start` but puts the child in a process group of its own:

```protos
child: execution.startGroup("/bin/sh", ["-c", "make test"], environment, null).value()
// ... later:
child.endGroup().value()
```

`child.endGroup()` forces the end of the group at once, without asking first. It
works even when the direct child has already exited, and its Future resolves to
`null` only when no member of the group is executing. You can repeat it.
Cancelling its Future after the request was sent does not undo it. To give the
program a chance to finish first, ask, wait for as long as you choose, and then
force (this needs the `timing` capability):

```protos
child.terminate().value()
deadline: timing.monotonicNanoseconds() + 5000000000
DeadlineExceeded.handle(() => {
    timing.observeUntil(child.wait(), deadline).value()
}, (error) => { null })
child.endGroup().value()
```

Know the limits:

- a group is not every descendant. A program that moves to another group or
  session, or that another service starts, is not reached;
- `endGroup()` on a child of `start` fails with `InvalidIOArgument`;
- where groups are not supported, `startGroup` fails with `IOError` and starts
  nothing. The current provider supports Linux only, and Contexts embedded in
  Java do not support groups;
- a child in its own group does not receive Ctrl+C from the terminal, and the
  group can stay alive if the Protos host itself is killed;
- a group whose descendants are still running keeps its place among the 16
  children that a Process may have, even after the direct child exits.

The end of an Actor does not end a group. When the Process terminates, the host
requests the termination of the direct child and then forces the end of the whole
group.

`std:io/commands` calls only `start` on the object it receives. To run its
commands in groups, pass it an adapter object whose `start` calls `startGroup`
and keeps each child.

**Custody.** The Process, not the guest object, owns each child. Losing the last
reference never leaves a child unmanaged. When the Process terminates, guest
access ends at once, live children receive a termination request, endpoint
handles are closed, and the host keeps tracking each child until it is really
released: the supervisor confirmed the reap, every handle release was
confirmed, and the child's internal transfer threads and pipes stopped. A child
that was reaped and whose handles were closed stays in custody while one of
those threads is still running. Sending a termination request, or a supervisor
that failed, does not count as release. A handle whose close failed is treated
as uncertain: it is never closed a second time, and the child stays in custody.

Closing stdout or stderr releases the logical reader and never blocks the Actor:
later reads of that endpoint fail and the close Future completes. The native
handle itself is closed later by the endpoint's transfer thread. EOF arrives
only when every native writer of the pipe has closed it, so while the child, or
a descendant that inherited the pipe, keeps the other end open and silent, that
native release stays pending and the child stays in custody. Reaping the child does not close its
pipes, and `wait()` is independent of EOF and of `close()`.

**Exit status.** What `wait()` reports depends on who supplied the process
provider:

1. *Protos host (CLI and runtime-owned Contexts).* The host installs its own
   native POSIX provider when it builds the Context of a Process that holds the
   Execution grant, and records that fact itself. After the single confirmed
   reap, `wait()` resolves to an `ExitStatus`: a normal exit has `exited()`
   true and the real code (143 stays a normal exit with code 143); a signal
   termination has `signaled()` true and `exitCode()` null.
2. *Embedder-supplied provider.* Protos cannot verify an arbitrary embedder's
   process handler, so `wait()` fails with `IOError` instead of inventing an
   `ExitStatus`; its completion still marks the confirmed reap.
3. *Supervision failure.* If the supervisor itself fails, `wait()` fails with
   `IOError` and the child is not treated as reaped: it stays in custody.
4. *Uncertain creation or reclamation.* A child whose creation or reap cannot be
   confirmed is retained by the host; nothing is reported as released.

Execution authority, the host's permission to create processes, and Filesystem
access are separate: a child is never confined by Protos Filesystem authority.
Closing stdin completes only once every written byte was handed to the
child, so it stays pending while the child does not read its input. The bounded
number of host workers does not make either finish sooner.

The child is in custody from the instant the operating system created it,
before its endpoints are connected. Connecting them completes only once every
pipe is really registered with the host's I/O poller and its transfer thread
started; a failure there is detected before anything is published. If
connecting the endpoints fails part way, no `ChildProcess` is published and the
child is terminated and stays in custody. The `start` Future does not fail yet:
it stays pending until the child is reaped, its handles are released and every
internal transfer thread it had already started has really stopped; only then is
the admission slot returned and `start` fails with `IOError`. If that cleanup
cannot be confirmed (a failed supervisor or an uncertain release), the Future
stays pending and the child stays in custody. A cleanup attempt that could not
finish is attempted again by a later close; it never repeats a reap or an
uncertain close.

**Provider and validation limits.** The standalone host selects the Linux
POSIX provider before building its Context. An external embedding host must
install it explicitly; authorizing process creation does not establish which
provider is installed. An unverified embedding provider cannot be declared
conformant to the output contract. The JDK provider may lose a descendant's
late output when it retires streams at direct-child exit. Loading failure is
explicit and never falls back to that provider.

The supplied JVM result covers 33 embedding tests before this consolidation,
not the final focal suite. Native Image remains unvalidated, including native
library loading and SIGPIPE survival. Its new regression must report a broken
pipe and then launch another child and evaluate guest arithmetic in the same
Protos host. Execution and Filesystem never grant each other: an embedding
Context needs only host process-creation authorization for `execution`, and it
can hold that grant with `IOAccess.NONE` and no `filesystem` slot. The launch
working directory is a host path passed to the provider, not guest file access.
The embedding regressions for this, and the separate Native CLI case without a
Filesystem grant, remain to be run; neither surface demonstrates the other.

A native start can create a child yet fail to confirm its reap. In that case
the existing launcher retains the handle and keeps reclamation pending instead
of reporting that no child remains. A persistent supervision failure or an
uncertain release can retain that launch indefinitely. The POSIX provider
receives the host PID from the creating call itself, so no later identity query
exists; the PID is never exposed to guest code. Argument-arena closure remains a
failure point, a fatal JVM error during a committed creation is not recovered,
typed POSIX status cannot cross Truffle's decorated Process, and the existing
reclamation loop is not accredited recovery from a fatal JVM error. These and
the separate Context-close integration limitation remain publication blockers.
See [Java embedding](embedding/java.md#explicit-external-execution-authorization).

### Ask for a secret without showing it

Protos has no hidden-input operation. Take a password or token from an
environment variable first: it also works in scripts, services and CI, where
nobody can answer a prompt. `get` returns `null` when the variable is missing:

```protos
token: process.environment().get("APP_TOKEN")
```

When a person runs the program in a terminal, it can start `bash` to ask:

```protos
script: "IFS= read -r -s -p \"$1\" s </dev/tty 2>/dev/tty || exit 1; printf '\\n' >/dev/tty; printf %s \"$s\""
child: execution.start("bash", ["-c", script, "bash", "Token: "], Map(), null).value()
child.stdin().close().value()
line: TextReader(child.stdout(), Encoding.UTF8).readLine(4096).value()
status: child.wait().value()
```

The child's standard streams are pipes, but it keeps the controlling terminal
of the program, so `bash` can prompt and read through `/dev/tty`. The secret
returns through the stdout pipe; never put a secret in the argument Array,
which other local processes may be able to read.

Check `status` before using `line`:

- exit code 0: `line` is the secret. `null` here means that the user entered an
  empty line, which the program must accept or reject itself;
- anything else: there is no secret. The user cancelled, for example with
  Ctrl+D, or there is no terminal. The recipe never falls back to visible input.

Use `execution.start` for this, not `startGroup`: the child of `startGroup` is
outside the terminal's foreground group, and the system normally stops such a
process when it uses the terminal.

Limits:

- It needs `bash` and `/dev/tty`. Windows is not covered.
- Linux truncates a typed line longer than 4095 bytes, without an error.
- Input that is not valid UTF-8 fails the `readLine` Future.
- No `Screen` may be open, and nothing else may be reading the terminal.
- If only the Protos program is ended while the prompt is open, for example with
  `kill` (SIGTERM) or SIGKILL, `bash` keeps waiting and the terminal stays
  without echo. Pressing Enter ends that `bash` and restores echo. Ctrl+C does
  not have this problem, because it reaches both processes.
- If `bash` itself is killed with SIGKILL, the terminal can stay without echo.
  Type `stty echo` and press Enter to restore it.
- The secret is an ordinary immutable String. Protos does not promise to erase
  it from memory.

The complete program is
[`hidden-secret.protos`](../../protos/examples/io/hidden-secret.protos).

### Delegation and current limits

**Delegation to another Actor.** The grant is never inherited, but it can be
handed over explicitly, as a message argument or an `Actor.spawn`
initialization argument, to another Actor of the same Process:

```protos
worker: Actor.spawn("./worker.protos", "worker")
worker.request("build", execution).value()
```

The initial grant works only inside the exact RootActor it was installed in;
the host binds it to that Actor once, before any guest code runs. The receiver
of a delegation gets a fresh view that works only inside that receiving Actor,
not in the sender and not in any third Actor, and carries exactly the same
authority, never more. Every view shares one revocation: when
the Process terminates, all of them stop launching together. Children started
through a view belong to the same Process custody. Each child belongs to the
Actor whose `start` created it, and it and its endpoints work only inside that
Actor; delegating the grant lets the receiver start children of its own but
gives it no control over the children the sender started. Children and their
endpoints are never transferable between Actors; sending one fails with
`NonTransferableValue`. Neither the grant nor its views enter parallel
execution; an `ExitStatus`, being terminated data, does.

**Current limitations.** A Process
admits a bounded number of children at a time (16), and a `start` beyond that
fails with `IOCapacityExhausted` before anything is launched.

**Closing with children still in custody.** The CLI host closes a Process's
Context only after every launch in progress has finished and every child has
been reaped, released and its transport stopped. If that cannot be established
within the bounded close wait, the close is refused: it is reported as a
failure, the Context is not closed and stays counted by its host, and guest
access stays revoked. The host retries the refused close once more when it is
itself closed; that retry performs the real close only if the custody was
discharged in the meantime, which nothing guarantees. The refusal belongs to
that Context only and does not make other Contexts of the host fail. This
refusal handling is a current, partial implementation measure; in a Java
embedding that owns its `Context`, a close cannot be retried at all (see the
Java embedding guide).

## Composing commands and byte pipelines with `std:io/commands`

`execution.start` is the low-level capability: one child, three raw byte
endpoints, and your code decides who reads what. The Standard Library module
`std:io/commands` is an ordinary composition layer above it. It does not
replace the capability and adds no authority: you pass `execution` to it
explicitly, and importing the module grants or starts nothing.

```protos
Commands: import("std:io/commands")

sort: Commands.command("/usr/bin/sort", [], Map(), null)
unique: Commands.command("/usr/bin/uniq", ["-c"], Map(), null)

run: Commands.run(execution, [sort, unique], null, process.stdout(), [null, process.stderr()])
result: run.wait().value()
```

A **command description** is a frozen data record (executable, argument Array,
complete environment Map, working directory). It holds no authority and can be
reused for many runs. `Commands.run` starts the stages from last to first,
connects stdout of each stage to stdin of the next, and streams raw Bytes with
one bounded chunk in flight per route; it never captures whole output and never
converts bytes to text. There is no shell and no command-string parsing.

The routes are **byte** routes. `stdin` is a `ByteReadable` (or `null` for an
immediate EOF), `stdout` and each `stderr` entry are `ByteWritable`s (or `null`
to drain and discard). Raw `process.stdout()` fits directly. A
[TextReader/TextWriter](#textreader-and-textwriter-are-explicit-layers) is not a
byte endpoint and cannot be a route; encode or decode text at an explicit
boundary of your application, around conforming byte endpoints. The pipeline
never decodes. The endpoints you pass
are **borrowed**: the run never closes, flushes or shuts them down. The child
endpoints are owned by the run and closed by it.

`run.wait()` answers a fresh Future of one frozen result (`started`,
`statuses`, `failures`, `cancelledOperations`, `error`, `stopped`, `success`);
cancelling that Future only stops observing. `run.stop()` asks every child to
terminate and closes the run's child endpoints without waiting. A nonzero exit
or a signal is reported as data in `statuses`. Every required operation is
watched on its own, so any failure stops the run without waiting for an
unrelated route; an unexpected Error (including a value that breaks the byte
protocol) fails the run instead of producing a result. A stopped or failed
pipeline may not deliver every byte already written. A child's exit is not EOF, and a
descendant that keeps a pipe open can delay completion. The children stay under
the Process custody described above. See the
[I/O helpers guide](library/io.md#external-commands-and-byte-pipelines-stdiocommands)
and [`COMMANDS.md`](../../spec/io/COMMANDS.md).

## Process authority can be delegated to another Actor

Creating another Actor does not implicitly inherit the Process capability.

If code explicitly supplies a Process capability across an Actor boundary, the
standard Process delegation contract rematerializes an Actor-local proxy to the
same logical Process authority.

That is explicit capability delegation, not shared mutable wrapper identity.

The destination does not gain more Process authority than the source capability
carried.

This special Process delegation also does not make arbitrary resources
transferable.

In particular, it does not imply that an open `File`, a native handle, or any
other non-transferable live resource can cross an Actor boundary.

`Process` has no Core P-transfer contract and cannot be captured or supplied into
isolated P execution.

## `process.args()` is a frozen ordinary Array

The Process argument interface is:

```protos
args: process.args()
```

The result is an ordinary Core `Array` of the application-argument Strings, in
the order supplied, frozen before it is exposed. It has no Process-specific type
or protocol: `size()`, `at(index)`, indexing, and `each(block)` are the ordinary
Array operations, and mutation such as `atPut` fails because the Array is frozen.

```protos
args.size()
args.at(0)
args.atPut(0, "x")   // fails: the Array is frozen
```

Every element is a valid Protos `String`. With no application arguments the
result is an empty frozen Array.

The launcher/executable identity analogous to POSIX `argv[0]` is not part of
this application-argument sequence.

The portable contract is the stable content, not the identity of the container.
Two calls observe the same count, order, and Strings, but whether they return the
same Array object is unspecified:

```protos
a: process.args()
b: process.args()

a === b    // not portable: may be true or false
```

Portable code compares or uses the contents and never relies on either outcome.
Because the Array is frozen and its elements are Strings, it can be passed to
another Actor under the ordinary Array transfer rules.

## Argument capture is stable against host mutation

`process.args()` does not re-read a mutable native argument area on every call.

Conceptually:

```text
Process bootstrap
    |
    | establish one portable argument snapshot
    v
stable Protos argument sequence
```

Once established successfully, later host-native argument mutation does not alter
the Protos values.

If the complete native argument set cannot be represented as valid Protos
Strings, acquisition fails rather than exposing a partial or lossy snapshot.

This follows a recurring Protos boundary rule:

> Host representation is validated at the boundary; invalid host state does not
> leak into ordinary Protos values.

## Choose the exit status

A program started as a source file, with `-e`, `run` or `debug` can choose the
status that the shell or the calling program receives:

```protos
process.setExitCode(3)
```

`code` is an Integer from 0 to 255. Anything else fails in the call and keeps the
previous choice. Without a call, a program that completes ends with 0.

The call returns `null` and **does not stop the program**. Execution continues,
`ensure` cleanup and child Tasks finish, and any of them may still change the
status; the last call wins. To stop early, return from your own function:

```protos
main: (args) => {
    if(args.size() == 0) { return 2 }
    0
}
process.setExitCode(main(process.args()))
```

An uncaught Error still ends the program with 1, whatever it selected. Wait for
your output before finishing, so that a failed write is reported too.

Only the RootActor can choose the status. An imported module needs `process`
passed to it, and another Actor cannot do it even with a delegated Process. The
call also fails in the REPL, services, embedded programs, bundled Tools and Test
Tool Cases.

To end with the exit code of a child process:

```protos
status: child.wait().value()
process.setExitCode(status.exitCode())
```

If a signal ended the child, `exitCode()` is `null` and the call fails: check
`status.signaled()` first and choose a status.

## `process.environment()` is a read-only snapshot, not a Map

The Process environment interface is:

```protos
env: process.environment()
```

with the conceptual protocol:

```text
get(name)
contains(name)
each(block)
```

It is not specified as a standard `Map`.

Like the argument sequence, a successfully established Environment has stable
content for the logical Process. Whether separate calls to `process.environment()`
return the same object is unspecified and not portable.

`get(name)` distinguishes:

```text
valid representable name, present      -> String value
valid representable name, absent       -> null
name not representable in native domain -> Error
present value not representable as String -> Error
```

An unrepresentable query name is not silently treated as absence.

`contains(name)` can determine existence without requiring the value itself to
decode successfully.

Enumeration validates the portable `(String, String)` representation before
running user callbacks and uses the specification's deterministic Unicode-scalar
name ordering rather than host enumeration order.

## Standard streams are byte capabilities

The Process standard-stream accessors are:

```protos
process.stdin()
process.stdout()
process.stderr()
```

These are synchronous capability lookups.

The streams are byte-oriented.

Text encoding is deliberately not implicit.

Each stream is independently optional.

A Process may have:

```text
stdin only
stdout only
stdout + stderr
all three
none
```

according to what the host provisioned.

Redirection changes the resource behind the capability; it does not change the
portable byte protocol.

### When a write to a standard stream fails

A standard stream can stop accepting data while the program runs, for example
when the disk is full or the reader of a pipe has closed. The write then fails
with an `IOError`, like any other failed write:

```protos
IOError.handle(() => {
    print("result")
}, (error) => {
    process.stderr().write(Encoding.UTF8.encode("cannot write the result\n")).value()
})
```

If the program does not handle it, the `protos` command ends with status `1`.

## Standard-stream encodings are explicit associations

The corresponding text associations are:

```protos
process.stdinEncoding()
process.stdoutEncoding()
process.stderrEncoding()
```

Each successful accessor returns an `Encoding` descriptor associated with that
Process standard stream.

This does not make byte streams secretly textual.

The program still chooses to create a text wrapper explicitly:

```protos
reader: TextReader(process.stdin(), process.stdinEncoding())
writer: TextWriter(process.stdout(), process.stdoutEncoding())
```

The host-selected Encoding may be one of the portable descriptors or another
explicitly provisioned Encoding semantic value.

There is no hidden locale/default codec lookup inside `TextReader` or
`TextWriter`.

## Encoding descriptors carry configuration, not I/O authority

The standard portable Encoding descriptors are:

```text
Encoding.UTF8
Encoding.UTF16LE
Encoding.UTF16BE
Encoding.Latin1
```

An Encoding descriptor is reusable and authority-free.

It describes conversion semantics; it does not identify an open stream or grant
access to one.

The one-shot operations are synchronous:

```protos
bytes: Encoding.UTF8.encode(text)
text: Encoding.UTF8.decode(bytes)
```

`encode` produces a fresh open `Bytes` result.

`decode` produces a Protos `String`.

String-to-byte conversion is never implicit merely because an I/O method needs
bytes.

## Encoding family membership is semantic, not duck typing

An ordinary object does not become an Encoding merely because it provides:

```text
encode
decode
```

or delegates to an Encoding object.

Parameters that require an Encoding descriptor accept only members of that
semantic family.

This keeps host-provided stateful codecs, portable descriptors, wrapper
construction, and transfer semantics coherent.

A wrapper never needs to guess whether a lookalike object is "probably an
encoding".

## TextReader and TextWriter are explicit layers

Portable borrowing construction is:

```protos
reader: TextReader(source, encoding)
writer: TextWriter(target, encoding)
```

where:

```text
source satisfies ByteReadable
target satisfies ByteWritable
encoding is an Encoding descriptor
```

Each successful construction creates a fresh wrapper identity and fresh
per-flow codec state.

The wrapper's decoder/encoder state is not shared merely because two wrappers use
the same Encoding descriptor.

This separation is important for stateful encodings and concurrent independent
flows.

## Borrowing versus owning is a lifetime decision

Borrowing wrappers are:

```protos
TextReader(source, encoding)
TextWriter(target, encoding)
```

Owning wrappers are:

```protos
TextReader.owning(source, encoding)
TextWriter.owning(target, encoding)
```

Ownership changes cleanup responsibility; it does not enlarge authority.

A borrowing wrapper closes its own wrapper lifecycle without implicitly taking
ownership of the underlying resource.

An owning wrapper includes release of the underlying closable resource in its
lifecycle.

For a TextWriter, close must finish any required encoder-final bytes before an
owned target is released.

Choose ownership according to who is responsible for resource lifetime, not
according to convenience at one call site.

## TextReader has one ordered decoded-input domain

A standard TextReader provides:

```text
readText()
readLine()
readLine(maxBytes)
close()
```

The text-reading operations share one logical decoder/input sequence.

They are not independent readers that can race past each other merely because
several Futures are pending.

`readText()` is progress-oriented: once useful complete decoded text is
returnable, the operation does not wait merely to fill a preferred larger
buffer.

`readLine()` recognizes LF, CR, and CRLF framing and omits the terminator from
the returned String.

`readLine(maxBytes)` applies an explicit encoded-source byte bound rather than a
character-count guess.

EOF with no remaining text is `null`.

## TextWriter has one ordered encoder/output domain

A standard TextWriter provides the current text-output wrapper surface:

```text
writeText(text)
writeLine(text)
flush()
close()
```

Text output is encoded explicitly using that wrapper's Encoding descriptor.

`writeLine` uses the standard line-output contract rather than host-dependent
newline selection.

TextWriter close is a real lifecycle boundary: stateful encoder finalization must
happen before the wrapper finishes closing.

Borrowing versus owning still controls whether the underlying target itself is
released by that wrapper lifecycle.

## There is no universal `Stream` object

Core I/O is capability-oriented.

The standardized byte-facing capability protocols include concepts such as:

```text
ByteReadable
ByteWritable
Flushable
Closable
ByteSeekable
ByteSized
Truncatable
Syncable
ReadShutdown
WriteShutdown
```

These names describe observable capability protocols.

Core does not require every resource to inherit from one universal semantic
`Stream` prototype.

This lets a File, Process standard stream, buffered wrapper, future socket, or
other resource expose only the operations it can implement correctly.

## Wrapping does not automatically forward capabilities

Suppose a byte target is seekable, closable, syncable, and writable.

A wrapper over it is not automatically all of those things.

A wrapper exposes a capability only when the wrapper itself defines the correct
observable protocol over its own state.

For example, a text wrapper has codec state and text-ordering semantics that make
blindly forwarding arbitrary seek behavior incorrect.

Protos therefore avoids a "whatever the child has, the wrapper has" rule.

Capability shape is part of the object contract.

## Operations that may wait return ordinary Futures

Byte and text I/O operations that may wait use the ordinary Future abstraction.

For example:

```protos
future: source.read(4096)
chunk: future.value()
```

The operation invocation itself does not introduce hidden Protos suspension.

Suspension occurs at the ordinary Future observation boundary when a pending
Future is awaited.

This means I/O composes with the same task ownership, cancellation, Actor
termination, and Error observation rules explained in
[chapter 08](08-futures-and-structured-concurrency.md).

I/O does not create a parallel async universe.

## Invalid I/O arguments still use the Future result channel

After a standardized Future-returning I/O operation has been successfully
dispatched, semantic I/O argument errors use a failed returned Future.

For example, an invalid byte-read maximum or an invalid write payload does not
invent a second synchronous exception path for the standard asynchronous
operation.

Conceptually:

```text
valid dispatch
    |
    +-- invalid I/O argument known now -> already-failed Future
    |
    +-- operation may proceed          -> pending/resolved/failed Future
```

This keeps one result channel after dispatch.

Ordinary language failures that prevent dispatch itself still follow ordinary
language semantics.

## `COMMITTED` is an operation property, not a Future state

The standard Future states remain:

```text
pending
resolved
failed
cancelled
```

I/O additionally needs to reason about whether an operation has crossed an
irreversible semantic effect boundary.

Conceptually:

```text
PENDING
  |
  +--> CANCELLED
  |
  +--> COMMITTED --> RESOLVED
  |
  +--> COMMITTED --> FAILED
```

`COMMITTED` is not a fifth Future state.

It answers a different question:

> Can cancellation still make the operation observably as though its irreversible
> effect never happened?

Once the answer becomes no, cancellation cannot rewrite that history.

## Actor termination is a cancellation request, not rollback

When an Actor terminates, pending Actor-originated asynchronous I/O receives the
same strength of cancellation request as ordinary `Future.cancel()`.

That request wins only while the particular I/O operation can still satisfy its
pre-commit cancellation contract.

Actor termination does not:

```text
roll back already committed output
implicitly flush a stream
implicitly sync a file
implicitly close shared Process streams
undo an accepted resource effect
```

Residual backend work needed to finish an already committed effect may continue
under runtime custody without executing ordinary Protos code in the dead Actor.

## Reads return data, EOF, or failure distinctly

The standard byte-readable operation is:

```protos
future: source.read(maxBytes)
```

`maxBytes` must be an Integer greater than zero.

A successful non-EOF result is a fresh open `Bytes` with between 1 and
`maxBytes` octets.

`null` means EOF for the receiver's current sequence state.

An empty `Bytes()` result is not used to mean "no data yet" and is not used to
mean EOF.

If no data is currently returnable and EOF is not established, the Future
remains pending.

A read may return fewer bytes than requested.

## Read cancellation preserves the logical input sequence

If cancellation wins before a read commits, that read consumes no observable
input bytes.

Likewise, an ordinary failed ByteReadable read consumes zero observable bytes.

An implementation that read ahead from a host source may need to buffer,
reposition, or otherwise reconcile those bytes so the later Protos-visible input
sequence remains correct.

This is why a native syscall having happened is not by itself the Protos
commitment rule.

The portable sequence is the authority.

## Writes snapshot mutable Bytes at invocation

The standard byte-writable operation is:

```protos
future: target.write(bytes)
```

For admitted output work, the logical size and octets of the supplied `Bytes` are
captured during invocation.

Later caller mutation does not rewrite the already-admitted output.

Conceptually:

```text
mutable caller Bytes
      |
      | invocation-time logical snapshot
      v
admitted write payload
```

This does not require eager copying.

Copy-on-write or other representations are allowed when caller mutation remains
ordinary and cannot alter the captured write.

## Output backpressure must remain bounded

The snapshot rule does not authorize an unlimited output queue.

A logical output flow has finite effective capacity for admitted retained write
work.

If the implementation cannot reserve bounded state needed to preserve another
write snapshot, that write may fail before admission with the standard capacity
failure outcome.

The runtime must not silently accumulate unbounded pending payloads or block the
Protos caller inside `write()` waiting for memory.

Backpressure remains an end-to-end semantic concern across wrappers and routing.

## Successful writes do not imply flush or durability

A successful `write(bytes)` means the complete logical byte sequence has been
accepted by that receiver according to its write semantics.

It does **not** automatically mean:

```text
all buffering flushed
data made durable
remote peer consumed it
terminal rendered it
storage synchronized
```

Those are separate capabilities and operations.

Semantic distinctions such as `write`, `flush`, and `sync` remain visible instead
of being collapsed into one vague notion of "done".

## One logical flow has one ordering domain

Operations against one logical byte/text flow have the ordering guarantees of
that flow.

Multiple Actor-local wrappers may denote one shared logical standard stream.

Physical wrapper identity is not what defines the ordering domain.

Conversely, two objects that happen to reach the same host device are not
automatically one Protos logical flow unless their capability semantics say so.

For writes in one defined order, successful logical write byte sequences do not
interleave with each other.

The implementation may still use partial native writes, batching, or buffering
internally.

## `close()` is an irreversible lifecycle cutover

For a standard `Closable` receiver:

```protos
future: receiver.close()
```

close begins the receiver's permanent closing lifecycle before returning its
Future.

That cutover is itself irreversible.

Therefore cancelling the close Future does not roll back the close lifecycle.

Operations ordered before or after that cutover are classified by the standard
lifecycle/commitment rules.

A previously accepted operation that had already committed keeps its terminal
aftermath.

A previously accepted but still uncommitted operation may be
closure-terminated with `IOLifecycleError`.

A later operation requiring the resource to remain open is rejected.

## Repeated lifecycle calls use fresh Future identities

A standardized idempotent Future-returning lifecycle operation does not need one
canonical Future object.

Each successful dispatch creates a fresh standard Future identity.

Those Futures can still observe one shared underlying lifecycle outcome.

For example, repeated close observations do not mean repeated physical close
attempts simply because the Future objects are distinct.

Future identity and resource-lifecycle identity remain different concepts.

## Path is an immutable structural value

`Path` represents path structure.

It is not Filesystem authority and it does not consult a host filesystem when
constructed.

A Path is an ordered sequence of normal component Strings. The empty Path
denotes the interpreting Filesystem's configured base, and every Path is
interpreted downward from that base. There is no rooted Path and no parent
component.

The portable construction protocol is:

```protos
Path.relative()
path.child(name)
```

`child(name)` appends exactly one normal component; the empty String, `"."` and
`".."` are rejected.

The String supplied to `child` is not parsed as a mini host path.

Characters such as:

```text
/
\
:
```

inside that one component do not magically become host separators, drive
syntax, or UNC structure.

There is no implicit String-to-Path coercion.

Runnable companion:

- [`../../protos/tutorials/06-path-values/01-structure-and-identity.protos`](../../protos/tutorials/06-path-values/01-structure-and-identity.protos)

## Path equality is structural; Path identity is ordinary identity

Two Path values can compare equal because their ordered component String
sequences are equal.

That does not make them the same semantic object identity.

So keep these questions separate:

```text
Do these Paths describe the same structural path value?
Are these the same Path object identity?
Does this Filesystem capability authorize that path?
What resource does this open operation select now?
```

They are different semantic questions.

This also means a Path hash is filesystem-independent; it is not a lookup into a
live namespace.

## Filesystem is namespace authority

A `Filesystem` capability defines authority over one filesystem namespace view.

It is not a global `FileSystem` singleton and it is not recovered from a Path.

The same structural Path can produce different results under different
Filesystem capabilities because the authority and namespace views are different.

Conversely, having a broad-looking Path value does not widen a confined
Filesystem capability.

The backend must fail rather than escape or ambiguously exceed the authority
represented by that capability.

## Opening produces a stable File capability

The fundamental open operation is:

```protos
fileFuture: filesystem.open(path)
file: fileFuture.value()
```

or, with named options (D241-B):

```text
filesystem.open(path, read: true, write: false, create: false, createNew: false, truncate: false)
    -> Future<File>
```

Every option is an optional named parameter with exactly the defaults shown;
there is no options object. An unknown label or a positional/named collision is
an ordinary call Error before `open` runs; a correctly bound but invalid value
or combination answers a failed `Future<InvalidIOArgument>`.

The default one-argument form means:

```text
read access
existing target
preserve content
positioned placement
```

A successful open selects one authorized resource and returns a `File` capability
bound to that selected resource.

Later namespace changes do not retarget the already-open File merely because the
Path spelling now refers to something else.

This is a crucial distinction:

```text
Path -> namespace selection at open time -> stable File resource capability
```

After open, File operations act on the selected resource, not by repeatedly
resolving the original Path.

## Open options are explicit dimensions

Core does not define its file-open semantics in terms of opaque host mode
strings such as:

```text
"r"
"w"
"a"
"r+"
```

Instead, open configuration separates:

```text
read/write access
existing/create/createNew
preserve/truncate
```

The public options object uses the standard local Boolean slots:

```text
read
write
create
createNew
truncate
```

Only the captured standard local slots participate. There is no append option or
append mode; any other local slot, including `append`, makes the options invalid.

The configuration is snapshotted at invocation so later mutation of the options
object cannot change an already invoked open.

Invalid combinations fail before target namespace/resource effects.

## Open operations are independent acquisitions

Two outstanding opens do not become ordered merely because:

```text
they use the same Filesystem
they use equal Paths
the same Actor invoked them in source order
```

If the program requires one open's result/effect before invoking another, it
creates that dependency explicitly by awaiting or otherwise sequencing the first
operation.

This prevents a Filesystem capability from becoming an unnecessary global
namespace-operation queue.

Each individual open still obeys its own race-safe selection, confinement,
commitment, and stable-resource-binding contract.

## File capability shape is exact

A `File` is an already-open resource.

The methods present on that File depend on the capability descriptor acquired at
open.

A File may expose, as applicable:

```text
read
write
position
seek
seekBy
seekToEnd
size
truncate
sync
close
```

`close` is part of the standard File lifecycle.

Other operations are present only when that concrete File capability supports
their complete contracts.

A File does not gain seek/truncate/sync merely because the host resource could
possibly perform some approximate operation.

The language-visible capability shape must be truthful.

## Writes are positioned; there is no append mode

A writable File writes relative to that File's logical position.

A File that exposes `ByteSeekable` lets a program compose:

```text
seekToEnd()
write(bytes)
```

That is two ordinary operations on one File, not an append mode. The write
starts at the File's logical position; it does not re-select the end at write
time. The composition is not atomic and gives no placement, non-overlap, or
non-interleaving guarantee against writes through other File capabilities,
aliases, or external writers selecting the same resource.

## File position is logical, not a leaked native cursor

For positioned Files, Protos exposes one logical sequence position for the File
capability.

The runtime may use host offsets, positional I/O, buffering, or another backend
strategy, but native cursor accidents must not leak into the portable contract.

Operations such as:

```text
position
seek
seekBy
seekToEnd
read
write
```

compose through that logical position.

An implementation can optimize representation as long as the same Protos
sequence is observed.

## `sync()` is stronger than `write()`

A File that exposes `sync` provides a distinct durability-oriented capability.

`write()` success alone does not imply durable persistence.

`sync()` exists precisely because contribution to the File and synchronization
to the resource's durability boundary are distinct operations.

Likewise, closing a resource should not be mentally substituted for an explicit
durability contract unless the concrete normative operation says so.

## Namespace mutation is separate from File I/O

The currently implemented Filesystem namespace mutation operations are:

```protos
filesystem.replace(sourcePath, targetPath)
filesystem.remove(path)
```

Both return Futures resolving according to the Filesystem operation contract.

`replace` changes namespace visibility atomically at its semantic effect/commit
cutover.

`remove` is a namespace-entry operation and is non-recursive under the current
Core contract.

These operations do not retroactively retarget already-open File capabilities.

This lets programs reason independently about:

```text
open resource lifetime
namespace naming/publication
file content and cursor
durability
```

rather than collapsing them into a single host-path abstraction.

## Failed publication does not imply compensating rollback

Filesystem and file operations use explicit commitment semantics.

If an operation commits an irreversible namespace/content effect and later
fails for another reason, Core does not generally invent compensating rollback
that restores prior external state.

Programs that need transactional workflows build them with the appropriate
higher-level protocol.

The runtime must preserve the standard operation's atomicity/commitment boundary;
it must not fabricate a stronger transaction model than the capability promises.

## File and Filesystem are live authority, not ordinary transferable data

Open `File` and `Filesystem` capabilities carry live authority.

The current Core reference implementation rejects their ordinary direct Actor
transfer with the standard non-transferable capability behavior and gives them no
P-transfer contract.

The runtime does not silently make such transfer succeed by:

```text
reopening the same Path
duplicating an OS handle
inventing a proxy
granting the destination a new Filesystem
```

A separately designed safe proxy/delegation facility could define its own
contract in the future, but it would be a new explicitly provisioned capability,
not transparent transfer of the original live resource.

Path and Encoding values do not carry that live resource authority.

## Process standard streams are authority too

`process.stdin()`, `process.stdout()`, and `process.stderr()` are not ordinary
byte arrays.

They are Process-local stream capabilities.

A Process capability delegated to another Actor lets that Actor acquire its own
standard stream view according to the Process contract, preserving the shared
logical Process flow without exposing a source Actor's physical wrapper.

This is a capability-specific rule.

It does not generalize into "all streams are transferable".

## Resource lifetime should be explicit

Whenever code acquires a closable resource, decide who owns closing it.

For explicit low-level code, the pattern is conceptually:

```protos
file: filesystem.open(path).value()

(() => {
    // use file
}).ensure() {
    file.close().value()
}
```

The exact body can use the Error/cleanup mechanics explained in
[chapter 07](07-errors-handlers-ensure-and-resource-lifetime.md).

When a TextReader/TextWriter should own the underlying File, the owning wrapper
form can encapsulate that release responsibility.

What should be avoided is accidental ownership:

```text
two independent components both assume the other closes
a borrowed wrapper unexpectedly closes a shared target
a live File is dropped with no clear custodian
cleanup depends on normal-return-only code
```

Authority and lifetime should have one understandable owner.

## A Process stream wrapper is normally borrowing

For Process standard streams, code usually does not own the Process's stream
lifetime merely because it wants text conversion.

For example:

```protos
writer: TextWriter(process.stdout(), process.stdoutEncoding())
writer.writeLine("hello").value()
writer.close().value()
```

uses a borrowing TextWriter.

Closing that wrapper finalizes the wrapper's codec/output lifecycle but does not
mean the application owns and closes the Process standard-output capability.

This is one reason the borrowing/owning distinction is explicit.

## The current repository already uses these boundaries

Bundled Protos tools use the same ordinary capabilities rather than a
tool-specific I/O universe.

For example:

- [`../../protos/tools/package/ManifestCommand.protos`](../../protos/tools/package/ManifestCommand.protos)
  opens `package.toml` through an explicitly supplied confined Filesystem and
  wraps the resulting File in an owning UTF-8 TextReader;
- [`../../protos/tools/package/MetadataPublication.protos`](../../protos/tools/package/MetadataPublication.protos)
  uses explicit open/write/close plus Filesystem replacement for metadata
  publication;
- [`../../protos/tools/test/Main.protos`](../../protos/tools/test/Main.protos)
  constructs a TextWriter from `process.stdout()` and
  `process.stdoutEncoding()`.

These are implementation/tool consumers of the standard capabilities, not
normative definitions of them.

They are useful evidence that the authority model is practical without adding an
ambient host-I/O escape hatch.

## The Path tutorial is already executable

The existing learning material includes:

- [`../../protos/tutorials/06-path-values/01-structure-and-identity.protos`](../../protos/tutorials/06-path-values/01-structure-and-identity.protos)

which demonstrates the authority-free structural Path model.

Continue with the [system-resource lessons](../../protos/tutorials/12-system-resources/).
Start with `01-process-stream-output.protos` for CLI output. For
`02-filesystem-text-roundtrip.protos`, follow the explicit Filesystem grant
instructions in the [tutorial overview](../../protos/tutorials/README.md).

## List a directory and use a host-provisioned captured tree

Use `entries` to observe a directory through a Filesystem capability:

```text
filesystem.entries(path) -> Future<Array>
```

There is no guest operation that captures, snapshots, clones or freezes an
arbitrary subtree into a new Filesystem. Stable captured trees are provisioned
only by the host/runtime: for example, Package Tool content custody captures a
selected package root once through secure no-follow traversal into immutable
backing and hands guest code an ordinary read-only Filesystem over that capture.
Guest code then verifies and uses that same Filesystem through `entries` and
`open`; it never sees a source Path, backing location or capture selector.

A captured Filesystem remains an ordinary read-only Filesystem capability with no
standard `close()` obligation. Files opened from it retain their normal File
lifecycle. Hosts/backends that cannot provide `entries` still fail it through the
ordinary Future/`IOError` boundary rather than weakening confinement.

## What each launcher grants

The bootstrap-local slots an initial module receives depend on who starts the
Process. For the D247-C CLI interface (older releases do not provide these options):

| Launcher | `process` | `filesystem` | `network` | `resolver` | `entropy` | `clock` | `timing` |
|---|---|---|---|---|---|---|---|
| `protos file.protos`, `protos -e`, REPL, `protos run <entry>`, `protos debug file.protos`, with no permission option | Bound | The invocation directory | Bound | Bound | Bound | Bound | Bound |
| The same with `--restricted` or any capability option | Bound | Only with `--allow-filesystem=<dir>` | Only with `--allow-network` | Only with `--allow-resolver` | Only with `--allow-entropy` | Only with `--allow-clock` | Only with `--allow-timing` |
| SOURCE or MODULE service (`--service=<binding>`) | Bound | Only with `--allow-filesystem=<dir>` | Only with `--allow-network` | Only with `--allow-resolver` | Only with `--allow-entropy` | Only with `--allow-clock` | Only with `--allow-timing` |
| Java Polyglot embedding (portable JVM only) | Bound | Only when the Context allows file access | Only when the Context allows socket access | Not bound | Only with `protos.AllowEntropy=true` | Only with `protos.AllowClock=true` | Only with `protos.AllowTiming=true` |
| Bundled Tools | Bound | Only confined capabilities that the Tool's launcher contract grants | Not bound | Not bound | Not bound | Not bound | Not bound |
| Java host with explicitly selected capabilities | Bound | As selected | As selected | Only if explicitly granted | Only if explicitly granted | Only if explicitly granted | Only if explicitly granted |
| `ProtosRootActorServiceSession.open` (RootActor message-service entry) | Bound | Only with a `FilesystemGrant` directory | Only with `NetworkGrant.HOST_NETWORK` | Only with `ResolverGrant.HOST_RESOLVER` | Only with `EntropyGrant.HOST_ENTROPY` | Only with `ClockGrant.HOST_CLOCK` | Only with `TimingGrant.HOST_TIMING` |

The Native and portable JVM command lines use the same explicit CLI authority
contract. `execution` and `hostPaths` follow the same rows as `timing`: bound by
default for an ordinary command-line program, otherwise only with
`--allow-execution` or `--allow-host-paths`, and never for a service that does
not list them. Embedding does not provide `hostPaths`. Naming any capability option replaces the
default with exactly the options given ([details](tools/cli.md#permissions-of-a-local-program)).
`--allow-network` grants only initial TCP authority,
`--allow-filesystem=<dir>` grants only one confined Filesystem, and
`--allow-entropy` grants only the independent secure-byte capability. None of
these flags implies another. `--allow-resolver` independently grants only name
resolution to the initial RootActor module. Bundled
Tools receive none of these application grants.

When a slot is not bound, the name is simply absent from the initial module;
referencing it fails like any other unbound name.

The embedding rules, including the `IOAccess` settings that grant each slot, are
in [Embedding Protos in a Java application](embedding/java.md#authority-and-thread-policy).
Code supplied through the [`app:` catalog](embedding/application-modules.md)
receives no authority either: it must be passed capabilities explicitly.

## The RootActor service entry receives the same grants

A host may start the RootActor through the optional message-service bootstrap
entry (D225-B1, `spec/io/PROCESS_IO.md`; see [Actors, ActorRefs, and Actor
Groups](10-actors-actorrefs-and-groups.md#the-rootactor-has-two-entry-modes)).
Its initial module receives exactly the bootstrap-local slots an ordinary
initial module would receive under the same host grants: always `process`, and
`network`, `resolver`, `entropy` or `filesystem` only when the host grants each one.
These grants are independent, and choosing service entry grants nothing.

On the standalone CLI, `--service=<binding>` explicitly selects this entry
for SOURCE files and exported root-package MODULE bindings, independent of
`--allow-network`. No `Host` import or exported name automatically opts into
service mode. A service keeps its Process and package-resource scope alive
until its termination; RootActor READY is distinct from HTTP `Host.ready()`.
The CLI does not promise an implicit graceful HTTP drain on SIGINT or SIGTERM.

On the standalone CLI, `--service=<binding>` explicitly selects the D225-B1
RootActor service entry for SOURCE files or exported root-package MODULE
bindings. This is independent of `--allow-network`: merely importing a Host or
exporting a service name never selects the mode or grants TCP access. The CLI
owns the Process and any external package custody until Process termination.
RootActor READY is distinct from HTTP `Host.ready()`; no implicit graceful HTTP
drain is guaranteed on SIGINT or SIGTERM.

The slots stay RootActor-local for the whole life of the service. Its behavior
methods can use them because they close over the initial module, but nothing
else can reach them:

- imported modules, including the module a Worker or other Actor loads, do not
  receive them;
- Actors the service creates start without them;
- a GroupRef or ActorRef denoting the RootActor carries no capability; and
- passing `network`, `resolver` or `entropy` in a message or `Actor.spawn` argument fails
  with `NonTransferableValue`, because neither has an Actor-transfer contract.

So when an HTTP Worker needs something that requires the network or name
resolution, it asks the RootActor service by message, and the service performs
the operation with its own capability. Process termination, including after a
fatal RootActor failure, and closing the hosting session retire the granted
capabilities and their resources.

## Secure entropy is an explicit RootActor capability (D243-C)

A Protos program does not acquire cryptographically secure randomness just by
importing a library, possessing `process`, or having `network`, `resolver` or
`filesystem`. The host must independently grant the bootstrap-local `entropy`
slot to the RootActor's initial module. Without the grant the binding is
**absent**, not `null`. An ordinary frozen `Entropy` prototype contains the
methods but no power to mint a grant. SOURCE/MODULE imports do not change
that boundary.

For a direct CLI program, select `--allow-entropy`:

```sh
bin/protos --allow-entropy protos/examples/entropy/secure-bytes.protos
```

For a long-lived message service, combine the separate service selection and
permission:

```sh
bin/protos --allow-entropy --service=service protos/examples/entropy/actor-broker.protos
```

For package applications use `protos run --allow-entropy <entry>` (and
`--service=<binding>` only when deliberately running a service). The CLI
permits `--allow-network` alongside `--allow-entropy`; neither implies the
other. Bundled Tools never receive an Entropy grant. Java Polyglot embedders
must explicitly select `protos.AllowEntropy=true` on their own Context; default
and `allowAllAccess` alone grant none.

The public protocol has only two methods:

```protos
first: entropy.bytes(16)    // Future<Bytes>
second: entropy.bytes(32)   // Future<Bytes>
// Within a suspendible RootActor task/turn:
sixteen: first.value()
thirtyTwo: second.value()
entropy.close().value()      // Future<entropy>
```

`bytes(count)` admits only an Integer from `0` through `65536`. Every success
returns one fresh independent, mutable standard `Bytes` with the exact number
of octets; zero returns a new empty Bytes without using the random source.
Wrong arguments fail through the Future with `InvalidIOArgument`. A secure
provider failure becomes `IOError` without partial data. Close is an
idempotent, irreversible Future-returning lifecycle; an operation after close
cutover fails with `IOLifecycleError`. `Future.value()` uses the existing
suspension contract and must **not** be used to wait on a pending operation
inside an unsuspendible RootActor bootstrap. Generation executes outside the
Actor turn; operation commitment and cancellation obey `IO_CORE.md`.

The Entropy **grant** itself is non-transferable: attempts through `send`,
`request`/reply, Actor spawn or nested object graphs fail with
`NonTransferableValue`; isolated P capture fails with `NonParallelValue`.
Completed `Bytes` are ordinary transferable data, copied across Actor/P
boundaries without shared mutable byte buffers. A child Actor or HTTP Worker
can request Bytes through an `ActorRef`/`GroupRef` to an authorized RootActor
broker. In `std:http/Host.owningWithFactory`, Worker `initialization` uses
ordinary Actor transfer and can contain the broker reference, **never** the
Entropy grant. No privileged Worker delegation is implied.

Process termination or host close revokes only that Process's grant. Another
Process/Context keeps its independent grant. JVM and Native rely on trusted,
securely initialized host CSPRNG facilities; do not use deterministic PRNGs,
fixed seeds or Native build-time captured generator state for secrets. Secure
bytes do not imply mathematical uniqueness, guaranteed zeroization, or safe
storage/logging of secret material.

The normative contract is [`spec/io/ENTROPY.md`](../../spec/io/ENTROPY.md);
see the [CLI guide](tools/cli.md#explicit-secure-entropy---allow-entropy-d243-c--i157)
and [Java embedding](embedding/java.md#explicit-entropy-authorization).

## Name resolution is a separate capability

`std:network/resolvers` (D223-A1, `spec/io/NETWORK.md` §14) turns a hostname
into numeric `IpAddress` candidates. Resolution authority is its own
capability: the bootstrap-local `resolver` slot exists only when the host
grants it explicitly. A `network` grant does not imply it, socket permission
does not imply it, and a `resolver` grant does not imply `network`. Importing
the module yields only the authority-free `Resolver` protocol and
`ResolutionError`; it starts no name service.

The CLI explicitly grants this capability with `--allow-resolver` for SOURCE,
`-e`, REPL, `run`, `debug` and SOURCE/MODULE services. For resolution without
TCP, run `bin/protos --allow-resolver protos/examples/io/resolver-only.protos`.
For a connection, select `--allow-network --allow-resolver` independently.
Real queries depend on host name services and are manual examples.

```protos
originalHostname: "api.github.com"
addresses: resolver.lookupAddresses(originalHostname).value()
endpoint: IpEndpoint(addresses[0], 443)
connection: network.connectTcp(endpoint).value()
```

- `lookupAddresses(name)` takes a String of ASCII NR-LDH labels or strict
  IDNA2008 A-labels (`xn--`), case-insensitive, with an optional terminal
  root dot. One-label names such as `localhost` are allowed. Labels have at
  most 63 octets and the name at most 253. Unicode input, numeric address
  text, and other names fail with `InvalidIOArgument` before any lookup; no
  search domain is ever appended.
- Success is a fresh frozen Array of 1 to 64 distinct `IpAddress` values in
  advisory order. Order does not promise reachability or a preferred family.
- Failures are fresh `ResolutionError` occurrences whose `kind` is
  `"noAddress"`, `"unavailable"`, `"denied"`, or `"limit"`. More than 64
  distinct addresses is `"limit"`; the result is never truncated.
- The lookup Future is an ordinary operation Future, not a Task. Cancelling it
  before the result is published suppresses that result, but an operating-system
  lookup that is already running may still finish.
- `close()` is idempotent, answers the Resolver, fails later lookups with
  `IOLifecycleError`, and closes no Network, connection, HTTP, or TLS resource.
- `connectTcp` takes only an `IpEndpoint`. Keep using the original hostname as
  the TLS reference identity and the HTTP `Host` value.
- A Resolver cannot be sent to another Actor or into P. The resolved
  `IpAddress` values can.

Connect-by-name, Happy Eyeballs, DNS record APIs, DNSSEC, DNS over HTTPS or
TLS, TTL/cache APIs, search domains, Actor delegation, and timeouts remain
deferred. See [`hostname-resolution.protos`](../../protos/examples/io/hostname-resolution.protos).

For the practical next step, the [networking guide](library/networking.md) and
the [TLS client guide](library/tls.md) follow one explicit chain: a `resolver`
answers `IpAddress` values; an `IpAddress` and a port make an `IpEndpoint`;
`network.connectTcp` turns the endpoint into a connection; the original
hostname plus an explicitly selected trust authenticate that connection with
`std:tls/client`; and the authenticated duplex carries one `std:http/client`
exchange.

## Practical examples

The examples below use only operations implemented in the current runtime.
Each one marks the authority it needs.

### Process: arguments and standard output

Runs under the standalone CLI, for example
`protos main.protos one two`:

```protos
ProcessStreams: import("std:io/process_streams")

writer: ProcessStreams.stdoutWriter(process)
writer.writeLine("Process output uses explicit Process authority").value()
writer.close().value()

print(process.args().size())
```

This is the executable tutorial
[`12-system-resources/01-process-stream-output.protos`](../../protos/tutorials/12-system-resources/01-process-stream-output.protos).

### Filesystem: whole-file text helpers

Needs a host that binds `filesystem`, such as `protos --allow-filesystem=<dir>`
or a Java embedding with file access. `std:io/files` provides `readAllBytes`, `writeAllBytes`,
`readAllText`, and `writeAllText`; each takes the Filesystem explicitly and
returns a Future:

```protos
Files: import("std:io/files")

path: Path.relative().child("notes.txt")
Files.writeAllText(filesystem, path, "explicit authority", Encoding.UTF8).value()
Files.readAllText(filesystem, path, Encoding.UTF8).value()
```

This is the executable tutorial
[`12-system-resources/02-filesystem-text-roundtrip.protos`](../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos).
The helpers always close the File they open.

### Filesystem: explicit open, write, and close

Safe byte publication through `std:io/files.publishBytes` additionally needs
explicit Entropy and a host-assured supported Filesystem. The ordinary
`--allow-filesystem=<dir>` grant, portable or reinforced, does not assert an
ordinary POSIX access profile and therefore does not enable publication. The
person starting a standalone application may assert it explicitly for one
reinforced grant:

```sh
protos \
    --allow-filesystem=./publication-demo \
    --filesystem-mode=reinforced \
    --assure-filesystem-ordinary-access-profile \
    --allow-entropy \
    protos/examples/filesystem/safe-publication.protos
```

An embedder may equivalently use
`FilesystemGrant.directoryWithOrdinaryAccessProfile(root)`. Either way it is a
host assertion made after establishing the access-metadata and
protected-binding obligations described in the
[I/O library guide](library/io.md#safe-byte-publication), not something Protos
detects, and it grants no Entropy: `--allow-entropy` stays a separate decision.
Observe both the receipt's completion and outcome, since cancellation can
follow committed publication and cleanup can retain staging. There is no target
rollback. The complete program is
[`examples/filesystem/safe-publication.protos`](../../protos/examples/filesystem/safe-publication.protos).

The same effect through the File capability, with the open options spelled out
as named arguments and the File closed by `ensure`:

```protos
path: Path.relative().child("data.bin")
file: filesystem.open(
    path,
    read: false,
    write: true,
    create: true,
    truncate: true
).value()

(() => {
    file.write(Encoding.UTF8.encode("hello")).value()
}).ensure() {
    file.close().value()
}
```

Without option arguments, `filesystem.open(path)` opens an existing file for
reading.

### Filesystem: listing and namespace mutation

```protos
names: filesystem.entries(Path.relative()).value()
filesystem.replace(Path.relative().child("data.bin"), Path.relative().child("data.old")).value()
filesystem.remove(Path.relative().child("data.old")).value()
```

`entries` observes one directory, `replace` publishes one name over another,
and `remove` is non-recursive. All paths are relative to the Filesystem's own
base; there is no absolute or parent path that escapes it.

### Network: one TCP connection

Needs a host that binds `network`; currently only a Java embedding whose Context
allows socket access. Addresses are numeric; there is no DNS lookup and no
String endpoint:

```protos
IpAddress: import("std:network/ip_addresses").IpAddress
IpEndpoint: import("std:network/ip_endpoints").IpEndpoint

loopback: IpAddress(4, 2130706433)    // 127.0.0.1
connection: network.connectTcp(IpEndpoint(loopback, 8080)).value()
connection.write(Encoding.UTF8.encode("ping")).value()
connection.shutdownWrite().value()
reply: connection.read(4096).value()    // Bytes, or null at EOF
connection.close().value()
```

`Future.cancel()` requests cancellation of one operation; it cannot undo a
committed write. `close()` rejects new work and waits for committed aftermath.
`shutdownRead()` ends input, while `shutdownWrite()` ends output after its
preceding clean frontier. When the application instead needs permanent
transport retirement without waiting for the peer to consume pending output,
it can explicitly invoke:

```protos
retirement: connection.abort()
retirement.value()    // The exact connection after required aftermath and safe release
```

Abort can escalate pending close and prevents further write attempts. Earlier
partial effects remain; a previously admitted attempt completing the whole
write successfully retains success. Repeated close/abort calls return distinct
Futures observing one retirement. Abort preserves endpoint snapshots, ordinary
object state and Actor/P restrictions; it grants no new authority. It provides no
automatic timeout, TCP RST guarantee or real-time deadline. HTTP Host shutdown
remains cooperative. The [networking guide](library/networking.md#ending-a-tcp-connection)
compares all five operations and explains failure handling. The executable
cookbook [`examples/io/tcp-abort.protos`](../../protos/examples/io/tcp-abort.protos)
runs with `bin/protos --allow-network protos/examples/io/tcp-abort.protos`
over loopback.

A listener takes three required arguments, `ipVersion`, `address`, and `port`;
`address: null` and `port: null` are supplied values, and `port: null` selects a
free port. Omitting any of the three answers a failed `Future<InvalidIOArgument>`:

```protos
listener: network.listenTcp(
    ipVersion: 4,
    address: loopback,
    port: null
).value()
listener.localPort()
accepted: listener.accept().value()
```

Only TCP over numeric IPv4/IPv6 endpoints is standardized. The operations follow
[`spec/io/NETWORK.md`](../../spec/io/NETWORK.md); the embedding tests in
[`ProtosEmbeddedNetworkTest.java`](../../src/test/java/com/guillermomolina/protos/execution/integration/network/ProtosEmbeddedNetworkTest.java)
exercise them.

## Practical authority flow

A useful conceptual flow is:

```text
host / embedder
      |
      +--> initial module `process`
      |       |
      |       +--> args/environment snapshots
      |       +--> optional standard byte streams
      |       +--> explicit standard-stream Encodings
      |
      +--> optional initial `filesystem`
              |
              +--> Path + open configuration
              |
              v
            File capability
              |
              +--> byte operations
              +--> optional seek/size/truncate/sync
              +--> close
              |
              +--> optional explicit TextReader/TextWriter wrapper
```

No arrow is implied merely because two boxes are nearby.

In particular:

```text
Path                  -/-> Filesystem authority
Process               -/-> Filesystem recovery
import(module)        -/-> Process/Filesystem inheritance
TextReader wrapper    -/-> arbitrary source capabilities
Actor boundary        -/-> automatic live-resource transfer
P boundary            -/-> ambient I/O authority
write success         -/-> flush/durability
File Path spelling    -/-> later File retargeting
```

Those non-arrows are as important as the positive APIs.

## Choose the narrowest capability you can

If a function only needs to decode bytes, pass:

```text
Bytes + Encoding
```

rather than Process.

If it only needs to read text from one source, pass a TextReader or the specific
source/Encoding needed to construct one.

If it only needs one already-open File, pass that capability inside the same
authority domain rather than a Filesystem that can open more names.

If it needs namespace access, pass a confined Filesystem rather than relying on a
current directory.

If a module only needs argument data, consider passing the already acquired
immutable argument values rather than the whole Process capability.

The smallest sufficient capability reduces accidental authority and makes tests
easier to construct.

## Keep host policy at the boundary

Portable Protos code should not infer semantics from:

```text
POSIX file descriptors
Windows HANDLEs
native path separators
native current directory
locale-default encodings
host newline conventions
errno values
JVM stream classes
native file cursor behavior
```

Those facts may matter to an implementation or embedding host.

They become Protos behavior only through an explicit normative capability
contract.

This preserves portability without forcing Protos to pretend every host is the
same.

## Practical rules to remember

1. A Protos Process is an execution/bootstrap domain, not a portable
   operating-system process abstraction.
2. The RootActor initial module receives `process` as a local bootstrap
   capability; imports do not receive it automatically.
3. `filesystem` is a separate optional bootstrap capability and cannot be
   recovered from Process.
4. The standalone application CLI grants the invocation directory to a local
   program that selects no permission; `--restricted` grants no Filesystem and
   `--allow-filesystem=<dir>` grants that existing directory instead.
5. Process capability delegation to another Actor is explicit; Process has no
   Core P-transfer contract.
6. `process.args()` returns a frozen ordinary Array with stable content; the
   identity of separate results is not portable.
7. `process.environment()` returns a read-only Environment with stable content,
   not specified as Map; the identity of separate results is not portable.
8. stdin/stdout/stderr are independently optional byte capabilities.
9. Standard-stream Encoding associations are explicit; byte streams are never
   implicitly text.
10. Encoding descriptors carry conversion configuration, not I/O authority.
11. `TextReader`/`TextWriter` construction is explicit and creates fresh
    per-flow codec state.
12. Borrowing and owning wrappers differ in resource-lifetime responsibility,
    not authority.
13. There is no universal Core Stream prototype; concrete capability shape is
    authoritative.
14. I/O operations that may wait return ordinary Futures and introduce no hidden
    suspension.
15. After successful dispatch, invalid semantic I/O arguments use the operation's
    failed Future result channel.
16. `COMMITTED` is an I/O operation property, not a fifth Future state.
17. Actor termination requests cancellation of pending Actor-originated I/O but
    does not roll back committed effects or implicitly flush/sync/close shared
    resources.
18. Byte reads return fresh non-empty Bytes, `null` EOF, or failure; empty Bytes
    is not a no-data/EOF sentinel.
19. Pre-commit read cancellation/failure preserves the logical input sequence and
    consumes zero observable bytes.
20. Admitted byte writes snapshot the supplied mutable Bytes during invocation.
21. Output retention/backpressure is bounded; write snapshotting is not permission
    for an unbounded queue.
22. Successful `write` does not imply flush, sync, durability, peer receipt, or
    terminal presentation.
23. `close()` establishes an irreversible lifecycle cutover; cancelling its Future
    does not reopen the resource.
24. Repeated idempotent lifecycle calls produce fresh Futures that may observe one
    shared lifecycle outcome.
25. `Path` is an immutable authority-free ordered sequence of normal component
    Strings, built with `relative` and `child`.
26. `child(name)` appends one component and does not parse host path syntax.
27. Path has no rooted form and no parent component; reflection `parent()`
    keeps its object-model meaning.
28. Path equality is structural while semantic object identity remains distinct.
29. Filesystem carries namespace authority; Path does not.
30. `filesystem.open(path)` defaults to read/existing/preserve/positioned and
    returns a Future for a stable selected File capability.
31. Open options are named parameters captured once as explicit dimensions,
    not opaque host mode strings.
32. Independent opens are not implicitly serialized merely by same Filesystem,
    Path, or Actor source order.
33. A File exposes only the read/write/seek/size/truncate/sync capabilities its
    acquired descriptor actually promises, plus its standard close lifecycle.
34. File writes are positioned; Core defines no append open option or mode.
35. File position is a logical Protos property, not leaked native cursor state.
36. `sync()` is distinct from ordinary `write()` completion.
37. Current Filesystem namespace mutation uses explicit `replace` and non-recursive
    `remove`; neither retargets already-open Files.
38. Live File/Filesystem authority is not ordinary Actor/P-transferable data and
    Core never silently reopens, duplicates, or auto-proxies it.
39. Resource lifetime should have one explicit owner; use `ensure` or owning
    wrappers where appropriate.
40. `Filesystem.entries` is the only standard tree-observation operation; D171
    removed the public `captureTree` selector, and stable captured trees are
    provisioned only by the host/runtime as ordinary read-only Filesystems.

## Normative references

For exact behavior, consult:

- [`../../spec/io/PROCESS_IO.md`](../../spec/io/PROCESS_IO.md) for Process
  bootstrap, args/environment, standard streams, standard-stream Encoding
  associations, Process Actor delegation, and Process termination boundaries;
- [`../../spec/io/IO_CORE.md`](../../spec/io/IO_CORE.md) for capability shape,
  Future-returning I/O, commitment/cancellation, close/lifecycle, ownership, and
  cross-cutting I/O rules;
- [`../../spec/io/BYTE_IO.md`](../../spec/io/BYTE_IO.md) for ByteReadable,
  ByteWritable, flush, seek, size, truncate, sync, and byte-flow behavior;
- [`../../spec/io/TEXT_IO.md`](../../spec/io/TEXT_IO.md) for Encoding,
  TextReader, line framing, TextWriter, and codec/lifecycle composition;
- [`../../spec/io/FILESYSTEM.md`](../../spec/io/FILESYSTEM.md) for Path,
  Filesystem authority, File opening, File behavior, namespace operations, and
  D046 tree-observation semantics;
- [`../../spec/io/NETWORK.md`](../../spec/io/NETWORK.md) for Network
  authority, numeric IP addresses and endpoints, and TCP connections and
  listeners;
- [`../../spec/concurrency/FUTURES_AND_TASKS.md`](../../spec/concurrency/FUTURES_AND_TASKS.md)
  for the Future/cancellation/structured-ownership substrate reused by I/O;
- [`../../spec/concurrency/ACTORS.md`](../../spec/concurrency/ACTORS.md) for Actor
  isolation and live-resource transfer boundaries;
- [`../../spec/concurrency/PARALLEL_EXECUTION.md`](../../spec/concurrency/PARALLEL_EXECUTION.md)
  for the absence of ambient standard I/O authority inside P;
- [chapter 07](07-errors-handlers-ensure-and-resource-lifetime.md) for cleanup
  and explicit resource lifetime;
- [chapter 08](08-futures-and-structured-concurrency.md) for asynchronous result
  observation and structured ownership;
- [chapter 10](10-actors-actorrefs-and-groups.md) for Actor capability transfer
  and isolation.

Those normative documents define Protos. This chapter supplies the
programmer-facing model for keeping Process authority, filesystem authority,
resource lifetime, data conversion, and asynchronous effects explicit rather
than smuggling host globals into ordinary code.

## Runnable system/resource learning material

The shipped learning material keeps the authority boundary visible rather than
making examples work by granting hidden ambient access.

- [`../../protos/examples/io/encoding-and-bytes.protos`](../../protos/examples/io/encoding-and-bytes.protos)
  is a standalone-CLI cookbook example for the authority-free
  `Encoding`/mutable-`Bytes` boundary.
- [`../../protos/tutorials/12-system-resources/01-process-stream-output.protos`](../../protos/tutorials/12-system-resources/01-process-stream-output.protos)
  runs through the ordinary standalone CLI. It obtains text output only from the
  bootstrap-local `process` capability and its Process-selected Encoding.
- [`../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos`](../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos)
  requires a host that explicitly provisions bootstrap-local `filesystem`
  authority, such as `protos --allow-filesystem=<existing-directory>`. The LM006
  system/resource integration harness executes that source with deterministic
  confined test storage.

The ordinary standalone application CLI therefore does **not** run the Filesystem
lesson merely because it can read the lesson's source file; it needs the
explicit grant. Source discovery and filesystem authority remain separate
concerns.

## Wall-clock observation is explicit RootActor authority (D253-C1)

Clock is independently authorized with `--allow-clock` in the CLI or
`Context.newBuilder("protos").option("protos.AllowClock", "true")` in JVM
embedding. Its default is absence. The host installs a genuine `clock` local
before the first expression of the initial RootActor SOURCE or MODULE; a MODULE
receives it in its private initializer context. Imports, later host evaluations
and Workers receive no automatic grant. Process, Network, Filesystem, Resolver,
Entropy, inspection and broad host access imply no Clock authority.

```sh
bin/protos --allow-clock protos/examples/clock/current-time.protos
```

```protos
Instant: import("std:datetime/instant")
epochNanoseconds: clock.epochNanoseconds()
now: Instant(epochNanoseconds)
Integer.recognizes(epochNanoseconds) && Instant.recognizes(now)
```

The result is an exact, unbounded Integer count of wall-clock nanoseconds since
1970-01-01T00:00:00Z; negative values are valid. This observation is synchronous,
with no Future or `.value()`, unlike Entropy generation. Nanosecond units do not
promise nanosecond physical resolution. Samples may repeat, go backward or jump;
Clock supplies no monotonicity, anti-rollback or time-attestation guarantee.

Clock cannot cross Actor messages, requests, replies, spawn initialization or P,
even nested in a graph or delegation parent. A RootActor may send completed
Integer samples as ordinary data. Process/Context termination and host revocation
retire only the affected grant. Service READY preserves it. There is no guest
`close()`. Invalid admission signals `InvalidIOArgument`, retirement signals
`IOLifecycleError`, and provider failure signals `IOError` synchronously.
See [`CLOCK.md`](../../spec/io/CLOCK.md).

## Monotonic timing, timers and deadlines are explicit RootActor authority

Timing is independently authorized with `--allow-timing` in the CLI or
`Context.newBuilder("protos").option("protos.AllowTiming", "true")` in JVM
embedding. Its default is absence. Like `clock`, the host installs a genuine
`timing` local before the first expression of the initial RootActor SOURCE or
MODULE, in a MODULE's private initializer context. Imports, later host
evaluations, service READY and spawned Actors receive no automatic grant. Clock
and Timing are independent: neither flag implies the other, and Process,
Network, Filesystem, Resolver, Entropy, inspection and broad host access imply
neither.

```sh
bin/protos --allow-timing protos/examples/timing/deadline.protos
```

```protos
millisecond: 1000000
deadline: timing.monotonicNanoseconds() + 250 * millisecond
timing.atNanoseconds(deadline).value()             // a one-shot timer
outcome: timing.observeUntil(work, deadline)        // work is any Future you own
```

`timing.monotonicNanoseconds()` synchronously returns an exact nonnegative
Integer of nanoseconds since a non-civil origin of the grant's temporal domain.
Samples never decrease and may repeat; nanoseconds are the unit, not the
resolution, and the value has no relation to wall time, other Processes or
other Nodes. Coordinates have no signed-64 maximum. Relative delays, periodic
work, retries and backoff are ordinary Integer arithmetic and ordinary Protos
composition over absolute deadlines.

`timing.atNanoseconds(deadline)` returns a fresh Future that resolves to `null`
no earlier than `deadline`; an elapsed deadline may already be resolved.
`timing.observeUntil(source, deadline)` returns a fresh Future that mirrors the
exact value, recorded Error or cancellation of `source` when `source` becomes
terminal *before* `deadline`. If the deadline is reached first, or `source`
becomes terminal exactly at the deadline, the observation fails with a fresh
`DeadlineExceeded`, an Error that is neither an `IOError` nor `Cancelled`. The
decisive event is the source's own terminal transition, not when a callback or
waiting Task happens to run. Publication may be later than the deadline: Timing
is not a hard real-time guarantee.

Observing is not owning. A deadline never cancels the observed work, aborts a
connection or closes a resource; cancelling an observation never cancels its
source. Cancelling an observation or timer before its outcome is selected needs a
temporal reading: if the deadline has already been reached the expiry outcome
wins, and if the reading fails the Future fails with `IOError`. Host revocation
preserves outcomes already selected and otherwise resolves an established timer
expiry, fails an established observation expiry with `DeadlineExceeded`, or
fails with `IOLifecycleError`. Cancelling owned work (`work.cancel()`), aborting a TCP connection
(`connection.abort()`, [`NETWORK.md`](../../spec/io/NETWORK.md)) and observing
a deadline are separate, explicit operations, and a deadline does not prove that
an external operation had no effect.

A RootActor may explicitly provision an Actor it spawns by passing `timing` in
`Actor.spawn` initialization arguments; the worker receives its own
Actor-local representation of the same temporal domain. Timing cannot cross
ordinary messages, requests, replies, other Processes or P. When an Actor
terminates, its still-pending timers and observations are cancelled; other
Actors keep their representations. Process/Context termination and host
revocation retire the grant without running guest code. Invalid arguments,
retired authority, registration capacity and provider failure report
`InvalidIOArgument`, `IOLifecycleError`, `IOCapacityExhausted` and `IOError`
(failed Futures for the asynchronous operations, synchronous signals for
`monotonicNanoseconds`). See [`TIMING.md`](../../spec/io/TIMING.md).

Clock and Timing answer different questions: `--allow-clock` provides civil
wall-clock instants ([`examples/clock/current-time.protos`](../../protos/examples/clock/current-time.protos)),
while `--allow-timing` provides a monotonic, non-civil domain for timers and
deadlines that never maps to a calendar time. The executable lessons are
[`09-futures/04-deadline-observation.protos`](../../protos/tutorials/09-futures/04-deadline-observation.protos)
(`bin/protos --allow-timing ...`) and the cookbook
[`examples/timing/deadline.protos`](../../protos/examples/timing/deadline.protos).

## Resource-oriented learning map

| Topic | Executable material | Grant |
|---|---|---|
| Arguments and standard output | [`12-system-resources/01-process-stream-output.protos`](../../protos/tutorials/12-system-resources/01-process-stream-output.protos) | none (`process` is bound) |
| Command-line specifications | [`12-system-resources/08-command-line-options.protos`](../../protos/tutorials/12-system-resources/08-command-line-options.protos) | none |
| Filesystem, File ownership, TextReader/TextWriter | [`12-system-resources/02-filesystem-text-roundtrip.protos`](../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos), [`examples/filesystem/cli-confined-data.protos`](../../protos/examples/filesystem/cli-confined-data.protos) | `--allow-filesystem=<dir>` |
| Buffered byte I/O and whole-file helpers | [I/O helpers guide](library/io.md) | as for the underlying capability |
| Clock | [`examples/clock/current-time.protos`](../../protos/examples/clock/current-time.protos) | `--allow-clock` |
| Timing | [`09-futures/04-deadline-observation.protos`](../../protos/tutorials/09-futures/04-deadline-observation.protos), [`examples/timing/deadline.protos`](../../protos/examples/timing/deadline.protos) | `--allow-timing` |
| Entropy | [`examples/entropy/secure-bytes.protos`](../../protos/examples/entropy/secure-bytes.protos), [`examples/entropy/actor-broker.protos`](../../protos/examples/entropy/actor-broker.protos) | `--allow-entropy` |
| External processes | [`examples/io/external-execution.protos`](../../protos/examples/io/external-execution.protos) | `--allow-execution` |
| Hidden terminal prompt for a secret | [`examples/io/hidden-secret.protos`](../../protos/examples/io/hidden-secret.protos) | `--allow-execution` |
| Name resolution | [`examples/io/resolver-only.protos`](../../protos/examples/io/resolver-only.protos), [`examples/io/hostname-resolution.protos`](../../protos/examples/io/hostname-resolution.protos) | `--allow-resolver` (plus `--allow-network` to connect) |
| TCP, abort, HTTP and TLS | [`examples/io/tcp-abort.protos`](../../protos/examples/io/tcp-abort.protos), [`examples/io/tls-client-over-tcp.protos`](../../protos/examples/io/tls-client-over-tcp.protos), [`13-http/`](../../protos/tutorials/13-http/) | `--allow-network` |
| FFI and SQLite | [`12-system-resources/04-ffi-ownership-and-borrows.protos`](../../protos/tutorials/12-system-resources/04-ffi-ownership-and-borrows.protos) through [`07-sqlite-durable-transactions.protos`](../../protos/tutorials/12-system-resources/07-sqlite-durable-transactions.protos) | `--allow-library alias=target` |
| Runtime facts versus inspection | [`examples/runtime-introspection/info.protos`](../../protos/examples/runtime-introspection/info.protos), [`inspect.protos`](../../protos/examples/runtime-introspection/inspect.protos) | none / `--inspect` |

Each example states its exact launch command in its header comment.

[Back to the guide](README.md)
