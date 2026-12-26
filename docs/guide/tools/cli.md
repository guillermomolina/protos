# The `protos` command line

One executable, `protos`, runs programs and starts every developer tool. This
page lists the commands the current driver implements, their exit codes, and
how the Native and portable JVM distributions differ. `protos --help` prints
the same command summary.

The dispatch code is
[`ProtosCli.java`](../../../src/main/java/com/guillermomolina/protos/cli/ProtosCli.java).

## Commands at a glance

| Command | What it does | Guide |
|---|---|---|
| `protos [--inspect] [--restricted] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable\|reinforced [--assure-filesystem-ordinary-access-profile]]] [--service=<binding>] <file> [args...]` | Runs one source file | below |
| `protos [--inspect] [--restricted] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable\|reinforced [--assure-filesystem-ordinary-access-profile]]] -e <source> [args...]` | Runs one source String | below |
| `protos [--inspect] [--restricted] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable\|reinforced [--assure-filesystem-ordinary-access-profile]]]` | Starts the interactive REPL | below |
| `protos run [--restricted] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable\|reinforced [--assure-filesystem-ordinary-access-profile]]] [--service=<binding>] <entry> [args...]` | Runs a root-package logical entry of the project in the current directory | below |
| `protos debug [--restricted] [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable\|reinforced [--assure-filesystem-ordinary-access-profile]]] <file> [args...]` | Runs one file under the Debug Adapter Protocol | below |
| `protos format [<file>]` | Prints the canonical formatting of one document | below |
| `protos lint [--output text\|json] [--fail-on-warning] [<file>]` | Reports parser errors and lint warnings without running code | below |
| `protos language-server` | Starts the Language Server Protocol service on stdin/stdout | [Language server](language-server.md) |
| `protos test [options]` | Runs the bundled Test Tool on the repository corpus, or on one explicitly selected project with `--project <dir>` | [Test Tool](test-tool.md) |
| `protos package [args...]` | Runs the bundled Package Tool | [Package Tool](package-tool.md) |
| `protos -h`, `protos --help` | Prints usage | |
| `protos -v`, `protos --version` | Prints `Protos <version>` | |

`--foreign-provider-path <paths>` may precede `<file>`, `-e`, the REPL, or the
`run`/`debug` entry; see [Foreign interoperability](../interop/README.md).
`--allow-library <alias>=<target>` (repeatable) may precede the same forms and
authorizes one native library for the `protos-ffm` provider; no library is
authorized by default, and it grants no Protos capability. On the portable JVM
it never loads a provider by itself. The installed Native executable integrates
the generic provider, so there `--allow-library` alone registers it, loading
the library only when the program imports `ffi:<alias>`; see the
[FFM provider guide](../interop/ffm-provider.md#native-image-integrated-provider).
`--inspect` may precede only `<file>`, `-e`, or the REPL; see
[Inspection](#inspection) below.

## Permissions of a local program

**A program you start from the command line is trusted by default.** Running
`protos app.protos`, `protos -e ...`, the REPL, `protos run Main` or
`protos debug app.protos` without any permission option gives its initial
module these capabilities:

| Slot | Authority |
|---|---|
| `filesystem` | Read and write in the directory where you invoked `protos`, recursively |
| `hostPaths` | Finding any other file or directory by its ordinary path, to read and write with your user account |
| `network`, `resolver` | TCP connections and listeners; host name lookup |
| `execution` | Launching other programs with your user account |
| `entropy`, `clock`, `timing` | Secure random bytes, wall-clock time, monotonic time |

> **Changed default.** Earlier releases granted none of these unless you asked.
> Run code you do not trust in an isolated account, container or virtual
> machine: neither the default, a shorter list nor `--restricted` is an
> operating-system sandbox.

You can choose less:

```sh
protos app.protos                                  # all of the above
protos --allow-network app.protos                  # only network
protos --restricted app.protos                     # none of them
protos --restricted --allow-clock app.protos       # only clock
```

- Any of `--allow-filesystem`, `--allow-network`, `--allow-resolver`,
  `--allow-entropy`, `--allow-clock`, `--allow-timing`, `--allow-execution` and
  `--allow-host-paths`
  replaces the default with exactly the capabilities you list.
- `--restricted` starts from none. It takes no value, may be given once, and
  goes before the entry (for `run` and `debug`, before or after the
  subcommand). After the entry it is an ordinary application argument.
- `--allow-library`, `--foreign-provider-path` and `--inspect` are always
  explicit. They are not in the default and do not replace it.
- A program started with `--service=<binding>` never receives the default: list
  what it needs. `--restricted` is accepted there and changes nothing.
- Bundled Tools (`test`, `package`, `format`, `lint`, `language-server`) and
  programs embedded in Java do not receive the default.
- Only the initial module receives the slots. Imported modules and Actors get a
  capability only when your code passes it to them, where that is allowed.
- Project files and environment variables cannot change these permissions.
- If the current directory cannot be granted, `protos` says so on stderr and the
  program starts without `filesystem`. A directory you named explicitly still
  stops startup with exit code 1.
- On a system where `protos` cannot launch programs, it says so on stderr and
  the program starts without `execution`. With the default, the native support
  for launching is loaded by the first `execution.start`, which fails with
  `IOError` if it cannot be loaded. With `--allow-execution` it is loaded at
  startup, and a failure stops the program before it runs.

A capability name is an ordinary slot of the initial module. A program that
declares its own top-level `clock:`, `network:`, `hostPaths:` and so on now finds
that name taken: rename the declaration or run with `--restricted`.

### Files outside the current directory

`filesystem` covers only the directory where you started `protos`. For any other
path, use `hostPaths`:

```text
Files: import("std:io/files")
source: hostPaths.locate("/etc/hosts").value()
text: Files.readAllText(source.filesystem, source.path, Encoding.UTF8).value()
```

`locate` answers a Filesystem over the directory that contains the file, and the
Path of the file in it. See
[Host paths](../library/io.md#files-outside-the-launch-directory-hostpaths).

### Cooperative standalone interruption

Select `--cooperative-interrupt` once before a SOURCE filename or `-e`, or
before the logical MODULE entry of ordinary `run`. For `run`, either side of
the subcommand is accepted. After the filename, inline source or MODULE entry,
the token is an ordinary `process.args()` element:

```sh
protos --cooperative-interrupt app.protos
protos --cooperative-interrupt -e 'print("hello")'
protos --cooperative-interrupt run Main
protos run --cooperative-interrupt Main
```

The option is valueless and default-off. Duplicates, attached values and REPL,
debug, services, bundled Tools (including the interactive Test Tool), help,
version or programmatic CLI selection are usage errors (2). Polyglot embedding
is unaffected. Initial support is Linux x86-64 JVM and Native; an unavailable
selected policy fails before application execution (1), without fallback.

SIGINT, from real Ctrl+C or external delivery (also without a controlling
terminal), and SIGTERM, as sent by `kill`, systemd or a container runtime,
request cancellation of the exact application RootTask. The policy
starts after preparation and package preflight, seals at terminal application
observation before resource retirement, ignores subsequent signals during
retirement and restores the previous handlers. The first accepted signal counts:
later ones, of either kind, neither escalate nor cut cleanup short. A signal that
the program inherits as ignored stays ignored. Neither signal is forwarded to
external children.
No capability or native-library grant is implied.
The option composes with `--assure-filesystem-ordinary-access-profile` for ordinary
application execution. Assurance still requires an explicit Filesystem root and
`--filesystem-mode=reinforced`; neither option implies the other or grants Entropy.
Assurance alone retains its REPL, debug and service admission; selecting cooperative
interruption excludes those modes.

Accepted interruption with completed/cancelled guest outcome returns 130 when the
first signal was SIGINT and 143 when it was SIGTERM. systemd treats 143 as a
failure unless the unit lists it in `SuccessExitStatus=143`.
Application, provisioning or cleanup failure prevails (1), unrelated cancellation
is 1, and internal toolchain or handler-restoration failure is 70. Guest Error
identity and diagnostic traces are retained, including earlier diagnostics if
restoration fails.

Applications choose actual suspension boundaries. Non-suspending CPU execution
is not preempted; observing an already-resolved Future does not guarantee a
checkpoint. With this option SIGTERM no longer ends a program that does not reach
a suspension: such a program needs SIGKILL, which allows no cleanup. Supervisors
such as systemd send it after their own stop timeout. See the runnable [cooperative Screen example](../../../protos/examples/terminal/cooperative-interruption.protos):
`readEvent.future().value()` composes ordinary Task/Future execution in the same
Actor, and `ensure` observes the exact close Future. Screen/native-library grants
remain independent; the portable JVM also needs its trusted FFM provider.

External interruption is distinct from normal Quit confirmation and can abandon
unsaved in-memory edits. It adds no rollback, retry, autosave, forced termination,
cleanup deadline or restoration guarantee under forced process termination.
Committed operation outcomes and publication receipts must still be observed.

### Foreign providers with `run` and `debug`

Portable JVM, with an external provider JAR:

```sh
protos run --foreign-provider-path provider.jar \
  --allow-library sqlite3=libsqlite3.so.0 Main

protos debug --foreign-provider-path provider.jar \
  --allow-library sqlite3=libsqlite3.so.0 app.protos

protos --foreign-provider-path provider.jar \
  --allow-library sqlite3=libsqlite3.so.0 run Main

protos --foreign-provider-path provider.jar \
  --allow-library sqlite3=libsqlite3.so.0 debug app.protos
```

Installed Native executable, with the integrated FFM provider and no
provider JAR:

```sh
protos run --allow-library sqlite3=libsqlite3.so.0 Main
protos debug --allow-library sqlite3=libsqlite3.so.0 app.protos
```

- Both options may precede the subcommand or follow it, but always before the
  `run` entry or the `debug` file; the two positions are combined, and an
  alias may still be given only once. After the entry or file the same
  spellings are ordinary `process.args()` elements.
- On the portable JVM, authorizing a library is independent of trusting the
  provider JAR: the JAR is trusted by `--foreign-provider-path`, each library
  by its own `--allow-library`, and neither implies the other or any Protos
  capability. On Native, the integrated FFM provider loads no external Java
  code, but each library still requires its own explicit `--allow-library`;
  `--foreign-provider-path` is unavailable there.
- `TRUSTED_IN_PROCESS` provides no confinement: the provider and every
  authorized library run with the full authority of the operating-system
  process.
- `run` and `debug` create no new class of guest permission: the options only
  select the application RuntimeHost. Package preflight and external package
  materialization keep their existing mechanisms and never receive provider
  or library authority.
- Bundled CLI Tools (`test`, `package`, `format`, `lint`, `language-server`)
  never receive these options; giving them is a usage error (exit 2).
- `--inspect` remains limited to file, `-e`, and REPL execution.


## Running programs

```sh
protos hello.protos first second
protos -e 'print(process.args().size())' a b c
```

- Everything after the file or `-e` source is an application argument,
  available through `process.args()`. The file or source itself is not
  included.
- Standard input, output, and error are byte streams associated with UTF-8.
- File and `-e` execution print only what the program writes; the REPL also
  shows each evaluation result.
- If a write to standard output or standard error fails, the program gets an
  `IOError`. Unhandled, it ends the program with status `1`. This also applies
  when a later command in a pipe closes early, as in `protos app.protos | head`.
  See [failed writes](../11-process-io-filesystems-and-authority.md#when-a-write-to-a-standard-stream-fails).
- Imports such as `import("./util.protos")` resolve relative to the importing
  file, inside the entry file's directory tree. There is no current-directory
  fallback and no implicit `.protos` extension.

`print(value)` is a host-provided convenience installed only in the initial
CLI entry context, including the initial module of a source file started with
`--service=<binding>`. It writes a line to Process stdout and is not a Core or
standard Prelude binding. Closures defined in that context can capture it
through ordinary lexical lookup. Imported SOURCEs and MODULE initializers have
their own contexts and do not automatically receive the caller's local
`print`. Pass an output callable explicitly when they need it; see
[the two-file SOURCE example](../06-modules-and-imports.md#passing-cli-output-to-an-imported-source).

The interactive REPL supports line editing, history and TAB completion.
`:help` lists the REPL commands; `:quit`, `:exit` or Ctrl-D exits.
Ctrl-C cancels the current input.

### Executable scripts

A source file can begin with an interpreter line. On Linux and macOS, save this
as `hello`, without needing a `.protos` extension:

```text
#!/usr/bin/env protos
print("hello")
```

Then make it executable and run it like any other command, with `protos` on
your `PATH`:

```sh
chmod +x hello
./hello first second
```

- `#!` must be the first two characters of the file. A byte order mark, a space,
  an empty line or a comment before it is an error.
- End the line with `LF`. Protos also accepts `CRLF`, but the operating system
  would then look for a program whose name ends in a carriage return.
- `env` receives everything after its name as one argument. To pass options to
  `protos`, use `env -S` where it is available:
  `#!/usr/bin/env -S protos --restricted`.
- For Protos the line is only a comment. It grants no permissions by itself:
  the script has those described in
  [Permissions of a local program](#permissions-of-a-local-program).

### Explicit Resolver authority (`--allow-resolver`)

`--allow-resolver` is a boolean flag. It grants only the
initial application RootActor module's private `resolver` slot. When Resolver
is not granted ([default permissions](#permissions-of-a-local-program)) the slot
is absent, never `null`. The flag grants name resolution, not TCP;
`--allow-network` grants TCP, not Resolver. Both may be selected independently
of Filesystem, Entropy, Clock, inspection, foreign access and service mode.

It is available for direct SOURCE, `-e`, REPL, `run`, `debug`, direct SOURCE
services and package MODULE services, on the JVM and Native CLI:

```sh
bin/protos --allow-resolver protos/examples/io/resolver-only.protos
protos --allow-resolver -e 'print(context.hasSlot("resolver"))'
protos --allow-resolver
protos debug --allow-resolver entry.protos
protos run --allow-resolver Main
protos --allow-resolver --service=service server.protos
protos run --allow-resolver --service=service Server
bin/protos --allow-network --allow-resolver protos/examples/io/hostname-resolution.protos
```

Give the flag exactly once before the file, expression or logical package
entry. For `run` and `debug`, it may precede the subcommand or follow it before
the entry; duplicates across those regions are errors. Forms with `=`, missing
required entries, and uses with help, version, `lint`, `package`, `format` or
`language-server`, or before the `test` subcommand, fail with status `2`. After
`test` the same spelling is the separate Test Tool option described in
[Test Tool Case grants](#test-tool-case-grants-for-external-projects). After an entry,
`--allow-resolver` is an ordinary application argument and grants nothing.
Launcher flags before the entry do not appear in `process.args()`.

Package preflight, planning and materialization receive no Resolver grant.
Imports, other Actors, isolated P operations and child Processes do not inherit
it. A service keeps its capability after READY until explicit close, Process
termination or provisioning-host close. Importing `std:network/resolvers`
provides only authority-free protocol objects. Real hostname queries depend on
the host environment and remain manual examples, outside deterministic tests.

See [networking](../library/networking.md) and the
[authority guide](../11-process-io-filesystems-and-authority.md#name-resolution-is-a-separate-capability).

### Explicit secure Entropy (`--allow-entropy`, D243-C / I157)

`--allow-entropy` is an independent opt-in for the **initial RootActor
module's** local `entropy` grant, not an ambient random source. When Entropy is not granted
([default permissions](#permissions-of-a-local-program)) the slot is
**absent**, not `null`. The flag supplies only `entropy.bytes(count) -> Future<Bytes>`
and `entropy.close() -> Future<entropy>`, not Network, Filesystem, Resolver,
subprocess authority, inspection or foreign interop. No import or other flag
can mint an Entropy grant. Application SOURCE and MODULE entries, REPL, `-e`,
`debug` and the explicit RootActor service mode may use it:

```sh
protos --allow-entropy entry.protos
protos --allow-entropy -e 'print(entropy.bytes(16).value().size())'
protos --allow-entropy
protos debug --allow-entropy entry.protos
protos run --allow-entropy Main
protos --allow-entropy --service=service server.protos
protos run --allow-entropy --service=service Server
protos --allow-network --allow-entropy entry.protos
```

The flag belongs **before** the direct file or `-e` source, or after `run` or
`debug` but before its entry. After the entry, identical text is an ordinary
`process.args()` value. Duplicate flags, unsupported placement, or using it
with `--help`/`--version` as application execution are usage errors (exit 2).
It is rejected for bundled `package`, `test`, `format`, `lint`, the Language
Server and other Tools. `--service` is a mode selection, **not** an Entropy
permission, and still cannot be used with `-e`, REPL or `debug`.

Every successful `bytes(count)` produces fresh, independent mutable Bytes with
exactly `count` cryptographically secure octets for Integer `0..65536`.
Wrong counts fail through `InvalidIOArgument` Futures, provider failures
through `IOError`, and post-close calls through `IOLifecycleError`. A pending
Future may suspend only in a context allowed by the usual Future rules.
The live grant cannot cross Actor or P boundaries, but completed Bytes are
ordinary copied data. A RootActor broker may serve Workers via ActorRef;
`Host.owningWithFactory` Worker initialization cannot carry the grant.
See [the process/authority guide](../11-process-io-filesystems-and-authority.md#secure-entropy-is-an-explicit-rootactor-capability-d243-c) and
[`spec/io/ENTROPY.md`](../../../spec/io/ENTROPY.md).

### Network authority and RootActor service mode (D247-C / I154)

`--allow-network` and `--service=<binding>` are independent options;
`--allow-entropy` is a third independent permission option.
`--allow-network` provisions host TCP access only through the initial
RootActor module's bootstrap-local `network` binding. Naming it replaces the
[default permissions](#permissions-of-a-local-program).
It does **not** grant a DNS `resolver`, `filesystem`, foreign/native access,
authority to imported modules or child Actors, or permissions to bundled Tools.
It is not a per-host or per-port restriction. (After the `test` subcommand,
`--allow-network` is instead the Test Tool option described in
[Test Tool Case grants](#test-tool-case-grants-for-external-projects).)

`--service=<binding>` opts into D225-B1 RootActor message-service bootstrap
instead of one-shot evaluation. For a direct SOURCE file it selects an own
SOURCE-local binding such as `service: ...`. For `protos run` it selects an
exported own MODULE binding such as `this.service: ...`, not a private binding.
The bootstrap installs the returned behavior at RootActor READY, which is
**not** evidence that a TCP listener or HTTP Host is ready. The application
must signal listener readiness separately (or await `Host.ready()`).

```sh
protos --allow-network server.protos
protos --allow-network -e 'print(network === network)'
protos --allow-network
protos debug --allow-network server.protos
protos --service=service source-service.protos
protos --allow-network --service=service source-service.protos
protos run --allow-network --service=service Server
```

Options must precede the direct file or `-e` source, or follow `run`/`debug`
before their entry. `--service` applies only to direct SOURCE files and `run`,
not `-e`, REPL or `debug`. None of these options applies to bundled Tools or the
Language Server. Duplicated, invalid and unsupported selections exit with
usage status `2`. Arguments after the entry remain literal `process.args()`
values, including arguments that resemble CLI options.

A service remains alive until its Process terminates, keeping the owning
Context, RuntimeHost and any package resource scope valid throughout Actor
message turns. Service mode itself grants no authority. `Host.owning` owns its
listener and Workers, not the RootActor service. No automatic graceful HTTP
drain is promised on SIGINT, SIGTERM or OS-forced termination: a program must
explicitly request `Host.shutdown("drain")` when graceful draining is required.

### Test Tool Case grants for external projects

After the `test` subcommand, `--allow-network` and `--allow-resolver` are not
application permissions: they are independent, default-off, valueless options
of the bundled Test Tool, interpreted by its own option parser and accepted
only with an explicit `--project`, each at most once:

```sh
protos test --project . --allow-network
protos test --project . --allow-resolver
protos test --project . --allow-network --allow-resolver
protos test --project . --allow-network --allow-timing --jobs 4
```

- They authorize only admitted external project Cases, which receive the
  capabilities as `environment.network` and `environment.resolver`. The Test
  Tool Process itself, test declarations, imported modules, listing and empty
  shards receive nothing; without the option the slot is absent.
- Network is ordinary host TCP authority, not a loopback sandbox, and does not
  imply Resolver; numeric IP operations need no Resolver. Resolver does not
  imply Network; its results follow the host name service and its caching.
- Each Case keeps its fresh Process: its connections, listeners and Resolver
  are retired with it, while physical host infrastructure may be shared.
  Cancellation and Timing observation semantics are unchanged.
- Without `--project`, duplicated or with an attached `=` value, they are Test
  Tool option errors (exit `1`). Given before `test`, they remain application
  permissions, which bundled Tools reject with usage status `2`.

See [Network and Resolver grants](test-tool.md#network-and-resolver-grants).
The [pricing project](../../../protos/examples/modules/public-module-pricing/README.md#testing-the-package)
is a complete external project with one test group per grant. Its commands
put every Test Tool option after `test`, for example
`protos test --project . --group fixtures --fixtures tests/fixtures`. The
project is tested with its checked-in manifest and lock: the CLI does not
generate locks or install dependencies.

### Filesystem authority (D248-B / D280-P2 / I155 / I156 / I194)

`--allow-filesystem=<directory>` grants the initial RootActor module one
bootstrap-local `filesystem` binding over exactly one existing host directory.
Without any capability option, an ordinary program instead receives the
directory in which `protos` was invoked, through the portable provider and
without a notice ([default permissions](#permissions-of-a-local-program)). When
no Filesystem is granted there is no `filesystem` binding at all (the name is
absent, not `null`), and no confinement machinery is started.

```sh
protos --allow-filesystem=./data app.protos
protos --allow-filesystem=./data -e 'print(filesystem === filesystem)'
protos --allow-filesystem=./data
protos run --allow-filesystem=./data app
protos run --allow-filesystem=./data --filesystem-mode=portable app
protos run --allow-filesystem=./data --filesystem-mode=reinforced app
protos debug --allow-filesystem=./data app.protos
```

There is one Filesystem API and one grant option. The optional
`--filesystem-mode=` selects which provider serves that one grant:

| Mode | Provider | Host responsibility |
|---|---|---|
| `portable` (default) | The ordinary provider of the host filesystem, used through exact path components below the directory | The host keeps the directory, its ancestors and mounts stable and under its control; it is not protection against a hostile process changing that namespace concurrently |
| `reinforced` | The kernel-confined Linux provider described [below](#platform-contract-and-confinement) | The platform requirements below; otherwise startup is refused |

Both modes give the program the same capability and the same `std:io/files`
library. The provider is selected once, before any guest expression runs, and
never falls back: a `reinforced` grant that cannot be provided fails, and a
`portable` grant never becomes reinforced. Neither mode is a sandbox of the
whole process. The portable provider does not offer `File.sync` or
`Files.setTimes`.

#### Safe publication assurance (`--assure-filesystem-ordinary-access-profile`)

Safe byte publication (`Files.publishBytes`) depends on the grant, not on the
mode alone:

| Grant | `Files.publishBytes` |
|---|---|
| `portable` (default or explicit) | Not available: completion fails with `IOError`, no effect |
| `reinforced` without the assurance | Not available: completion fails with `IOError`, no effect |
| `reinforced` with `--assure-filesystem-ordinary-access-profile` | Available through the reinforced provider, with an independently granted Entropy |

```sh
protos run \
    --allow-filesystem=./data \
    --filesystem-mode=reinforced \
    --assure-filesystem-ordinary-access-profile \
    --allow-entropy \
    Main
```

`--assure-filesystem-ordinary-access-profile` takes no value and is off by
default. It is the host's **assertion**, not a certification and not a
detection: by giving it you state that, for the whole lifetime of the grant,
the granted directory and everything publication touches below it have an
ordinary POSIX access profile, carry no relevant ACL, default ACL, security
label or other unknown access restriction, keep stable access metadata, and
that the staging and parent bindings used during publication and cleanup stay
protected from other writers. Protos never infers this from the path, the
directory's permission bits or owner, the mode, the package or any program
argument. Creating the directory with `mkdir` or adjusting it with `chmod` is
not by itself evidence that these conditions hold; the host must establish and
maintain them (for example a dedicated directory, owned and written only by
the account running the program, on a filesystem without ACL or security
labeling policy for it). The complete normative conditions are in
`spec/io/FILESYSTEM.md` §20.5; the receipt and outcome are described in the
[I/O guide](../library/io.md#safe-byte-publication).

- It requires `--allow-filesystem=<dir>` and an explicit
  `--filesystem-mode=reinforced`. Reinforced mode alone does not enable safe
  publication, and there is no way to assert it for a portable grant.
- It grants no Entropy. Publication also needs `--allow-entropy`; without it
  the program still receives the assured `filesystem`, but `entropy` is
  absent. The two flags are independent and neither implies the other.
- It is accepted for SOURCE, `-e`, REPL, `run`, `debug` and SOURCE or MODULE
  `--service` execution, at most once, before the entry (for `run` and
  `debug`, before or after the subcommand). After the entry it is an ordinary
  `process.args()` element and asserts nothing.
- It applies only to that one grant of that one invocation. Package preflight,
  resolution and materialization, imported modules, other Actors and other
  Processes never receive it.

**Migration.** Before I194, `--allow-filesystem` always selected the
reinforced provider. It now selects `portable` by default and, when no mode is
given, prints one notice on stderr before the program starts (never on
stdout or the debug protocol stream). Deployments that rely on kernel
confinement add `--filesystem-mode=reinforced`; giving either mode explicitly
silences the notice.

- `<directory>` is a host-native absolute or relative path. A relative path is
  resolved against the directory in which `protos` was invoked, never against
  the source file, the package root, `package.toml` or a module identity.
- The directory must already exist and its final component must not be a
  symbolic link. It is never created for you. Under `reinforced` it is opened
  once at startup; from then on the opened directory, not its path text, is
  the authority, and renaming or replacing an ancestor of the path afterwards
  does not move the grant. Under `portable` it is validated once at startup
  and the host must keep that path and its ancestors stable for the grant's
  lifetime.
- Access is recursive but confined to that directory. Guest code names files
  with Core paths: `Path.relative()` is the authorized directory itself and
  `child(name)` selects one entry below it. Symbolic links (intermediate or
  final) are never followed, `..` and separator-containing components are
  refused. Under `reinforced` no other mount, including a bind mount of the
  same filesystem, is ever entered; under `portable` the host excludes
  unwanted mounts from the directory. The authorized directory itself may be a
  mount point.
- The capability is the ordinary Core `Filesystem`: `open(path, read:, write:,
  create:, createNew:, truncate:)`, `entries(path)`, `replace(source, target)`
  and `remove(path)`. There is no `mkdir`, no append mode, no general
  rename/move, no recursive delete and no way to reach the host path itself.
  `open` returns a File only for a regular file.
- A `File` stays bound to the file it opened: renaming, replacing or removing
  its name later does not retarget it. Files and the grant live as long as the
  Process that received it (including a `--service` RootActor until the Process
  really terminates) and are revoked when it ends.
- The grant is not inherited: imported modules, other Actors, isolated
  parallel work, subprocesses, package preflight and bundled Tools receive
  nothing. Pass the capability explicitly where Protos permits it. The
  launcher's own authority to read source files and resolve packages is
  separate and never becomes guest authority.
- It is independent of `--inspect`, `--allow-network` and `--allow-resolver`: none of them implies another.

The option may be given once, before the direct file, `-e` or the REPL, or
after `run`/`debug` but before their entry. After the entry it is an ordinary
`process.args()` element and grants nothing. It is refused for `package`,
`test`, `format`, `lint` and `language-server`. `--filesystem-mode` and
`--assure-filesystem-ordinary-access-profile` follow the same placement rules,
in any order with `--allow-filesystem`, each at most once in total across both
positions of `run`/`debug`; both options of a `run`/`debug` invocation are
merged before their requirements are checked. Neither is available to bundled
Tools, `--help` or `--version`.

A duplicated, bare (`--allow-filesystem`), empty or malformed option exits with
usage status `2`, and so does a repeated, bare, empty or unknown
`--filesystem-mode` or one given without `--allow-filesystem`. A repeated or
valued `--assure-filesystem-ordinary-access-profile` (`=`, `=true`, `=false`
or any other value) exits with status `2`, as does one given without
`--allow-filesystem=<dir>` or without an explicit `--filesystem-mode=reinforced`;
the diagnostic names the missing requirement. Startup is refused with status `1`, before any guest
expression runs (and under `debug` without a `PROTOS_DEBUG_READY` record), when:

- the directory does not exist, is a file, or its final component is a
  symbolic link; or
- `reinforced` was selected and the host cannot provide the kernel
  confinement described below. This applies equally with the assurance; it
  never falls back to an unassured or portable grant.

#### Platform contract and confinement

This section describes `--filesystem-mode=reinforced`. That provider is
implemented on Linux x86_64 only. Confinement is enforced by the kernel:

- every entry below the directory is selected relative to the opened directory
  with `openat2` and `RESOLVE_BENEATH`, `RESOLVE_NO_SYMLINKS`,
  `RESOLVE_NO_MAGICLINKS` and `RESOLVE_NO_XDEV`; and
- all file operations of one grant run on one dedicated Landlock-restricted
  thread. Its policy grants the filesystem rights needed by the backend,
  including namespace-creation rights used for replacement; the Protos API
  exposes only its documented operations. Namespace mutations are checked
  against the current hierarchy, including a parent directory moved outside
  the grant after its descriptor was acquired.

Landlock does not retroactively revoke access through an already-open File
descriptor. Reads and writes through that descriptor retain the authorization
established when the file was opened, even if its entry is later moved.
This is distinct from the namespace-mutation confinement tested by T04/T05.

The host kernel must serve Landlock ABI 3 or later (it provides the `REFER`
and `TRUNCATE` rights). On any other operating system or architecture, on a
kernel without a sufficient Landlock ABI, when Landlock is disabled, or when a
seccomp or security policy refuses the required calls, the grant is refused at
startup. There is no weaker fallback.

The native calls are made through the Java 25 Foreign Function & Memory API
(PLAT073-C); Protos ships no JNI library or C code for this feature. The JVM
launcher already runs with `--enable-native-access=ALL-UNNAMED`; the Native
Image executable registers the same calls at build time. Both apply the same
fail-closed rules.

This confines the operations of the granted Filesystem capability. It is not a
sandbox of the whole JVM or of the operating-system process: native libraries,
privileged host changes (such as new mounts made by an administrator),
pre-existing hard links and separately authorized OS processes are outside
what the flag can confine.

### Futures and input in the REPL

The REPL keeps one Process, one RootActor and one top-level context for the
whole session. Each complete input runs in that context; incomplete input waits
for more lines and executes nothing.

Asynchronous work keeps running while the REPL waits for your next line. An
input that returns a Future shows the Future itself and does not wait for it;
call `value()` to wait for its result:

```text
protos> f: (() => { print("working"); 42 }).future()
<future>
protos> working
f.value()
42
```

Exactly where `working` appears depends on scheduling. An input that calls
`value()` on a pending Future waits without starting a Task of its own, and
other work of the RootActor keeps running meanwhile. Bindings, Closures and
objects keep their identity across such waits, and nothing that ran before the
wait is repeated. An input that ends with an unhandled guest `Error` prints it
and the session continues with its bindings and committed effects intact.
`:quit`, `:exit` or end of input cancels pending work and runs its committed
cleanup before the REPL exits.

The REPL reads your commands from standard input, so that input is not
available to guest code: in the REPL `process.stdin()` and
`process.stdinEncoding()` fail with the ordinary unavailable-stream Error,
while `process.stdout()` and `process.stderr()` work as usual. Running a file
or `-e` keeps guest stdin available.

### TAB completion in the REPL

On a terminal, press TAB to complete:

- REPL commands `:help`, `:quit` and `:exit`, when entering a command.
- Currently present lexical binding names from the persistent REPL context,
  including names visible in its actual lexical-parent chain.
- Additional identifiers and language syntax only where the Protos parser and
  static analyzer can establish a valid completion position.
- Slot names after `name.` or `this.`, including slots the receiver inherits
  through ordinary delegation.

For example, after `sessionVariable: 42`, typing `sess` and pressing TAB
can complete the existing name to `sessionVariable`. Completion also supports
editing inside an identifier and within expressions where the parser proves
the cursor position safe.

Completion of a bare name reads binding **names**, not their values. It does
not execute guest expressions, import modules, search files or infer names from
previous commands. Removing a binding changes what
the next TAB can suggest; a binding whose value is `null` is still present.

#### Selector completion

After a member-access dot, TAB offers the slot names of the receiver and of its
delegation ancestors up to `Object`:

```protos
animal: {
    alive: true
    speak: () => { "..." }
}
dog: animal {
    name: "Rex"
    method: () => { "fetch" }
}
```

Typing `dog.met` and pressing TAB completes to `dog.method`; `dog.` followed by
TAB lists `method` and `name` (own slots) before `alive` and `speak` (delegated
slots), and then the slots inherited from `Object`. A slot defined on `dog`
hides a slot with the same name on `animal`. Within each delegation level names
are ordered by Unicode scalar value. Data slots and Closure-valued slots are
offered alike: completing a name does not prove that reading or calling it will
succeed.

The receiver must be an existing lexical binding name or `this`, optionally in
parentheses, as in `(dog).met` or `((this)).met`. A name that is not currently
bound offers nothing; there is no fallback to `this`. Completion works while
editing inside a selector and inside a larger expression such as
`print(dog.met)`, but not for assignment or slot-creation targets such as
`dog.name = ...`.

No selector completion is offered for computed receivers: calls
(`makeDog().me`), imports, indexing (`items[0].me`), member chains
(`dog.owner.na`), literals, object or collection constructions, `context`,
`super`, or foreign values.

Selector completion never executes guest code. TAB reads only the value of the
one present lexical binding that names the receiver, then enumerates slot
**names** along the ordinary delegation chain; it does not read slot values or
call `slotNames()`, `parent()`, getters or methods.

Selector completion has fixed resource limits per TAB and fails closed: while
the REPL is busy evaluating, after its Process has ended, or when the receiver
has too many slot names or delegation ancestors, TAB offers no selectors and
leaves the input unchanged. At most 256 selector suggestions are shown.

Completion is conservative: unfinished or invalid source may have no
suggestions. An unmatched TAB leaves the input intact. Multiline input is
handled using the pending source when its position can be established safely.

TAB completion is available on the interactive terminal in both JVM and
Native distributions. When the REPL receives piped input instead of a terminal,
it uses its existing stream behavior without terminal completion.

### Inspection

```sh
protos --inspect show.protos
protos --inspect -e 'Inspect: import("std:inspect")'
protos --inspect
protos --foreign-provider-path plugins --inspect show.protos
```

`--inspect` authorizes the [`std:inspect`](../library/inspect.md) module for
this one invocation; without it the import signals an ordinary `Error`. It
takes no value and grants nothing else.

- It must appear before the file, `-e`, or the REPL start, and can be combined
  with `--foreign-provider-path` in either order.
- It may be given only once; repeating it is a usage error (status `2`).
- Before any other command (`run`, `debug`, `package`, `test`, `format`,
  `lint`, `language-server`, `--help`, `--version`, `-h`, `-v`) it is a usage
  error (status `2`): the flag applies only to file, `-e`, or REPL execution.
- Arguments after the file or the `-e` source are application arguments and
  are kept intact in `process.args()`, even one spelled `--inspect`; such an
  argument does not authorize inspection.

### `protos run`

`protos run <entry>` executes an entry of the root package of the Protos
project in the current directory (a directory with `package.toml` and no
legacy `protos.toml` entry). It selects the logical `<entry>/module.protos`
MODULE, **not** a direct-file SOURCE. Its preflight requires a consistent
existing `protos.lock` (no public lock-generation command exists). Run it from
the actual package root rather than the repository root; see the
[package-exports tutorial](../../../protos/tutorials/08-language-interactions/06-package-exports/package.toml)
and [Package Tool](package-tool.md).
Neither `run` nor `<entry>` appears in `process.args()`. The default grants
no Network, Resolver, Entropy or Filesystem authority. Explicit `--allow-network` grants
initial RootActor TCP access; independent `--allow-resolver` grants name
resolution; independent `--allow-entropy` grants secure-byte
generation; independent `--allow-filesystem=<dir>` confines Filesystem access
to the selected pre-existing directory, and with an explicit
`--filesystem-mode=reinforced` the optional
`--assure-filesystem-ordinary-access-profile` enables safe publication for that
grant. None affects Package Tool preflight.
`--service=<binding>` selects the long-lived RootActor service entry.

### `protos debug`

`protos debug [--allow-network] [--allow-resolver] [--allow-entropy] [--allow-clock] [--allow-timing] [--allow-execution] [--allow-host-paths] [--allow-filesystem=<dir> [--filesystem-mode=portable|reinforced [--assure-filesystem-ordinary-access-profile]]] <file>` runs one file through the standard Debug Adapter Protocol
debugger. Before guest execution it writes exactly one `PROTOS_DEBUG_READY`
JSON record to standard output; afterwards guest output travels over DAP. It is
intended to be launched by an editor integration rather than by hand. Filesystem
options, including the publication assurance, are validated and the grant is
provisioned before that record: an invalid combination (status `2`) or a
refused grant (status `1`) never publishes it.

### Exit status

| Status | Meaning |
|---|---|
| `0` | The program completed without selecting another status |
| `0`–`255` | The program completed and selected this status with `process.setExitCode(code)` |
| `1` | Syntax error, uncaught Error (`Error: ...` on stderr), unreadable source file, or a `--allow-filesystem` directory that cannot be provisioned (with or without the publication assurance) |
| `2` | Command-line usage error (`protos: <message>` and `Try 'protos --help'.` on stderr) |
| `70` | Internal error in the toolchain itself |
| `130` | The program was interrupted by SIGINT under `--cooperative-interrupt` and did not fail |
| `143` | The same, when the first accepted signal was SIGTERM |

A program selects its own status and then finishes normally:

```protos
process.setExitCode(main(process.args()))
```

An uncaught Error, an accepted interruption or an internal error still decides the
status, whatever the program selected. See
[Choose the exit status](../11-process-io-filesystems-and-authority.md#choose-the-exit-status).

## `protos format`

```sh
protos format main.protos > main.formatted.protos
cat main.protos | protos format
```

`format` reads one whole UTF-8 document from the file, or from stdin when no
file is given, and writes its canonical form to stdout. It **never modifies
files**, never executes the source, and does not resolve imports. There are no
style options: the canonical style is fixed.

| Status | Meaning |
|---|---|
| `0` | Formatted output written |
| `1` | Invalid source (echoed unchanged on stdout, diagnostic on stderr), or unreadable / non-UTF-8 input |
| `2` | Usage error (for example more than one file) |
| `70` | Internal formatter error |

To format in place, redirect to a temporary file and move it yourself after
checking the status.

## `protos lint`

`protos lint` statically checks one file, or stdin, without executing it:

```sh
protos lint main.protos
protos lint --output json --fail-on-warning main.protos
```

It parses the source once. A parser error is reported alone; on a successful
parse the lint rules run.

### Rules

| Rule | Reports |
|---|---|
| `protos/unreachable-after-nonlocal-return` | Expressions after a `^` non-local return that is a direct child of the same braced Closure body |
| `protos/always-different-fresh-object` | `x === <object literal>`: a freshly created object can never be identical to an earlier value |

Both rules are warnings. There are no other rules, no rule configuration, no
suppression comments, and no automatic fixes.

### Text output

One line per diagnostic, on stdout:

```text
main.protos:3:4-3:9: warning [lint protos/unreachable-after-nonlocal-return]: <message>
main.protos:0:7-0:7: error [parser]: <message>
```

The range is `startLine:startCharacter-endLine:endCharacter`, **zero-based**,
with characters counted in UTF-16 code units (the LSP convention). Stdin is
reported as `<stdin>`.

### JSON output

`--output json` writes one JSON document (schema version 1):

```json
{"schemaVersion":1,"source":"main.protos","status":"valid","diagnostics":[
  {"origin":"lint","code":"protos/always-different-fresh-object","severity":"warning",
   "message":"...","range":{"start":{"line":2,"character":0},"end":{"line":2,"character":12}}}]}
```

(Shown wrapped; the real output is one line.) `status` is `"valid"` or
`"invalid"`. Parser diagnostics have `"origin":"parser"` and `"code":null`.
Diagnostics are ordered by start, end, then rule.

### Exit status

| Status | Meaning |
|---|---|
| `0` | Source parsed; warnings are allowed |
| `1` | Parser error, or any warning with `--fail-on-warning` |
| `2` | Usage error (unknown or repeated option, bad `--output` value, more than one file) |
| `3` | The source could not be read or is not valid UTF-8 |
| `70` | Internal error |

On statuses `2`, `3`, and `70` stdout is empty and the message is on stderr. A
CI gate is simply:

```sh
protos lint --fail-on-warning src/main.protos
```

## Native and portable JVM

| | Native Linux x86_64 | Portable JVM |
|---|---|---|
| Requirements | Linux x86_64, dynamic glibc 2.39 or newer; no JDK | GraalVM 25.6.5.1 (JDK 25.0.5.1) |
| PLAT073-C implementation bytecode | AOT Native executable; no installed JDK or Java classfiles required | Java 25 classfile major 69; Java 21 runtime unsupported |
| Guest execution | Truffle guest JIT; successful Tier-2 compilation is a required acceptance gate | Optimizing runtime with guest JIT |
| Commands on this page | All available | All available |
| `--foreign-provider-path` | Not available: no dynamic plugin loading | Available |
| `--allow-library` | Available: integrated generic FFM provider, finite C signature set; OS-provided libraries | Available with an explicit provider JAR |
| `--inspect` | Available | Available |
| Default permissions, `--restricted`, `--allow-network`, `--allow-resolver`, `--allow-entropy`, `--allow-clock`, `--allow-timing`, `--allow-host-paths`, `--allow-filesystem=<dir>`, `--service` | Available | Available |
| `--allow-execution` | Accepted; child launch not yet verified on the Native executable | Available; `wait()` returns an `ExitStatus` (see below) |
| Java embedding | Not available | Available through the standard Polyglot API ([guide](../embedding/java.md)) |

Download and installation are described in [Try Protos](../00-try-protos.md).

### Explicit wall-clock authority (`--allow-clock`, D253-C1 / I163)

`--allow-clock` grants only the initial application RootActor module's private
`clock` slot, absent when [not granted](#permissions-of-a-local-program). `clock.epochNanoseconds()` synchronously returns
an exact Integer; it grants no Network, Entropy, Filesystem, Resolver or inspection.
It is available for SOURCE, `-e`, REPL, debug, package/workspace run and services:

```sh
bin/protos --allow-clock protos/examples/clock/current-time.protos
protos --allow-clock -e 'print(Integer.recognizes(clock.epochNanoseconds()))'
protos --allow-clock
protos debug --allow-clock entry.protos
protos run --allow-clock Main
protos --allow-clock --service=service server.protos
protos run --allow-clock --service=service Server
protos --allow-network --allow-entropy --allow-clock entry.protos
```

Place the flag before the source, or after `debug`/`run` and before its entry.
After the source path or expression it is an application argument. Duplicates,
invalid placement and help/version-only requests are usage errors (exit 2).
Bundled package/test/format/lint Tools and the Language Server reject it.
Service mode itself grants no Clock. Package preflight and materialization
receive no application Clock authority. Samples are wall time, not monotonic
measurements; the [authority guide](../11-process-io-filesystems-and-authority.md)
explains lifecycle and isolation.

### Explicit monotonic timing (`--allow-timing`)

`--allow-timing` grants only the initial application RootActor module's private
`timing` slot, absent when [not granted](#permissions-of-a-local-program). It is independent of `--allow-clock`: neither
flag implies the other, and it grants no Network, Entropy, Filesystem, Resolver,
execution or inspection authority. `timing.monotonicNanoseconds()` returns an
exact Integer; `timing.atNanoseconds(deadline)` and
`timing.observeUntil(source, deadline)` return ordinary Futures. It is available
for SOURCE, `-e`, REPL, debug, package/workspace run and services:

```sh
bin/protos --allow-timing protos/examples/timing/deadline.protos
protos --allow-timing -e 'print(timing.atNanoseconds(timing.monotonicNanoseconds()).value())'
protos --allow-timing
protos debug --allow-timing entry.protos
protos run --allow-timing Main
protos --allow-timing --service=service server.protos
protos run --allow-timing --service=service Server
protos --allow-clock --allow-timing entry.protos
```

Placement, duplicates and bundled-Tool rejection follow `--allow-clock`: place
the flag before the source, or after `debug`/`run` and before its entry; after
the source path or expression it is an application argument. Selecting service
mode does not imply Timing, but an explicitly authorized application service
receives the grant in its initial RootActor module. Package tooling and
preflight never inherit application Timing authority. A RootActor shares Timing with a spawned
Actor only by passing it explicitly in `Actor.spawn` initialization arguments.
Coordinates are exact nanoseconds of a monotonic, non-civil domain, not wall
time; deadlines are not a hard real-time guarantee, and observing a deadline
never cancels the observed work. The
[authority guide](../11-process-io-filesystems-and-authority.md) explains the
semantics, lifecycle and isolation.

### Explicit external OS execution (`--allow-execution`, D229-B1 / I166)

`--allow-execution` grants only the initial application RootActor module's
private `execution` slot, absent when
[not granted](#permissions-of-a-local-program). `execution.start(executable,
arguments, environment, workingDirectory)` launches one program directly. There
is no shell: arguments are passed exactly, and the environment `Map` is the
whole child environment. The flag grants no Filesystem, Network, Resolver,
Entropy, Clock or inspection authority, and none of those flags imply it. Only
the Process Context of the authorized application may create processes. It is
available for SOURCE, `-e`, REPL, debug, package/workspace run and services:

```sh
bin/protos --allow-execution protos/examples/io/external-execution.protos
protos --allow-execution -e 'print(context.hasSlot("execution"))'
protos --allow-execution
protos debug --allow-execution entry.protos
protos run --allow-execution Main
protos --allow-execution --service=service server.protos
protos run --allow-execution --service=service Server
```

Place the flag before the source, or after `debug`/`run` and before its entry.
After the source path or expression it is an application argument, kept in
order. Duplicates, `--allow-execution=<value>`, invalid placement and
help/version-only requests are usage errors (exit 2). Bundled
package/test/format/lint Tools and the Language Server reject it. Package
resolution, preflight and materialization never receive it.

The CLI host installs its native POSIX process provider for the granted
Process, so `child.wait()` resolves to an `ExitStatus` once the child is
reaped: a normal exit reports its real code (143 included), a signal
termination reports `signaled()` true and a null `exitCode()`. A supervision
failure fails `wait()` with `IOError` and keeps the child in custody. `wait()`
never waits for EOF, and closing an endpoint never terminates the child.
Children are reclaimed when the application Process ends: live children
receive a termination request, then a forced termination after a bounded wait.

`execution.startGroup(...)` launches a program in a process group of its own, and
`child.endGroup()` forces the end of that whole group. It needs the native
process provider, which supports Linux; elsewhere it fails with `IOError` and
starts nothing. A program in its own group does not receive Ctrl+C from the
terminal. If the `protos` process itself is killed, the group can stay alive.

The [authority guide](../11-process-io-filesystems-and-authority.md) describes
endpoints, custody and current limitations.
