# Protos Process I/O v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-09-04

This document is the primary normative owner of Protos Process I/O bootstrap, arguments, environment, standard streams, Actor delegation of Process-local I/O authority, and Process-termination I/O boundaries.

The modular I/O specification consists of `IO_CORE.md`, `BYTE_IO.md`, `TEXT_IO.md`, `FILESYSTEM.md`, `PROCESS_IO.md`, `ENTROPY.md`, `CLOCK.md`, `TIMING.md`, and `EXTERNAL_PROCESS.md`. Legacy section numbers from `IO_CORE.md` and the applicable sibling I/O module are intentionally retained so historical citations remain understandable. Normative ownership now belongs to these modules; the former monolithic file is removed by revision 326.

## 22. Protos Process and I/O Bootstrap

A Protos `Process` is an execution domain, not an operating-system process.

Every Protos execution has exactly one Process execution domain and begins with one RootActor. The Process exists conceptually even when the RootActor is the only Actor ever created.

Existence of the Process does not require heavyweight Actor, Node, Cluster, routing, or distributed-runtime infrastructure. A minimal standalone execution may represent the Process with only lightweight bootstrap/runtime state.

A standalone launcher may map one Protos Process to one operating-system process, but that mapping is not normative. A managed Node/Cluster runtime may host Protos Processes differently.

The Process host provisions Process-local application-facing facilities. In a standalone command-line execution these will normally derive from the host operating system; in managed, embedded, sandboxed, or clustered execution they may be virtualized, redirected, restricted, or absent.

For I/O/bootstrap purposes, the standardized Process-facing operations are conceptually:

```text
process.args()
process.environment()

process.stdin()
process.stdinEncoding()

process.stdout()
process.stdoutEncoding()

process.stderr()
process.stderrEncoding()

process.setExitCode(code)
```

`process.setExitCode(code)` selects the exit status of a standalone program; §28.2
defines it.

In a persistent CLI REPL session (`../concurrency/FUTURES_AND_TASKS.md` §29,
Persistent CLI REPL execution and suspension) the host command-input channel
belongs exclusively to the REPL for the whole session, whether it is a terminal
or a stream or programmatic route. Guest Process stdin is therefore absent from
that Process's bootstrap state (§25.1, §25.2). This does not affect stdin
provisioning for file, `-e`, `run`, `debug`, service, bundled Tool or standard
Polyglot embedding execution.

`Process` is the standard prototype of runtime-backed Process capability objects.
The prototype may be present in the frozen prelude because it carries no instance
authority; possessing/importing it cannot recover a Process capability.

### Root bootstrap acquisition

Before the initial RootActor's initial module body evaluates its first source
expression, the host provisions exactly one local slot named `process` on that
module's `moduleContext`. Its value is the RootActor's Process capability and
delegates to `Process`. The slot is bootstrap-local state, not a prelude/global
binding, import side effect, intrinsic, or service locator. The same rule applies
to a standalone non-importable initial entry. Imported modules receive no such
slot and can use Process only when ordinary code passes them a capability. It also
applies, together with the other bootstrap-local grants, to the initial module of
a RootActor started through the optional message-service bootstrap entry; see
RootActor message-service bootstrap entry authority (D225-B1).

The Process is the custodian of Process-local host authority. Its capability grants
only operations standardized here and authority explicitly returned by them; it
does not imply filesystem, network, subprocess, Node, Cluster, or arbitrary native
authority. There is one logical Process domain but multiple Actor-local capability
proxies may denote authority into it.

### Root filesystem capability provisioning

Filesystem authority remains separate from Process authority. When the host grants the initial program a default Core Filesystem capability, before the first source expression it provisions an additional local slot named `filesystem` on the same initial `moduleContext`. When no default filesystem authority is granted, that slot is absent rather than bound to `null`. The slot is bootstrap-local, not prelude/global state, an intrinsic, import side effect, or service locator; imported modules do not receive it automatically and Process possession alone cannot recover it. Additional/restricted Filesystem capabilities may be supplied explicitly. Filesystem capabilities have no Core P-transfer contract and cross Actor boundaries only through an explicit Actor-safe proxy/delegation contract; otherwise ordinary non-transferable-capability rules apply. Path and Encoding carry no such authority.

**Standalone application Filesystem grant (D280-P2).** A standalone application host may grant that default Filesystem over exactly one existing host directory selected before guest execution. The host also selects, exactly once and before guest execution, the provider policy of that one grant: the portable policy is an ordinary controlled-namespace writable authorization (`FILESYSTEM.md` §20.1) and is the standalone CLI default when a directory is granted without an explicit mode; the reinforced policy is a provider that remains confined under concurrent namespace changes and whose platform requirements, when unmet, refuse the grant before guest execution. Neither policy falls back to the other, neither creates authority when no directory is granted, and neither is inherited by imported modules, package preflight, other Actors or other Processes. Selecting a policy changes no other rule of this section and does not change the Embedding filesystem grant below. An ordinary standalone CLI application that selects no capability receives a portable grant over the invocation directory; see Standalone CLI default application grants.

**Standalone application Filesystem ordinary-access-profile assurance.** A standalone application host may additionally assert, for that one reinforced grant only, the explicit immutable host ordinary-access-profile assurance defined by `FILESYSTEM.md` §20.5, which remains the sole owner of the conditions, admission, effects and outcomes of safe publication. In the standalone CLI the assertion is the single valueless option `--assure-filesystem-ordinary-access-profile`, default off, given at most once. It is admitted only for ordinary application execution (SOURCE, `-e`, REPL, `run`, `debug`, and SOURCE and MODULE services) and only together with `--allow-filesystem=<directory>` and an explicit `--filesystem-mode=reinforced`; the reinforced policy without the option carries no assurance, and no grant carries it by default. It is recognized only in the option region before the application entry; for `run` and `debug` the regions before and after the subcommand are merged before any dependency between options is checked, and one occurrence in each region is a duplicate. Arguments after the entry are application data in `process.args()` and never assert anything. The assurance is bound immutably to that exact grant and is the host's statement, not a certification: it is never inferred from the directory, its path, permissions, ownership, metadata, mode, provider, package or guest argument, and it is not transferred to package preflight, resolution or materialization authority, imported modules, other Actors or other Processes. It is independent of Entropy: it grants no Entropy, and its validity does not depend on the presence of the independently granted Entropy capability. A valued form, a repeated occurrence, a missing root, a missing or non-reinforced mode, or use with a bundled Tool, help or version is a launcher usage error with exit status 2 before provisioning or guest execution. A reinforced grant that cannot be provisioned is an application bootstrap failure with exit status 1 before guest execution. Neither failure falls back to another policy, to an unassured grant or to absence of the grant.

Creating another Actor does not implicitly inherit Process. Explicitly supplying
a Process capability in an Actor message or `Actor.spawn` initialization vector
uses a Process-specific delegation contract: the destination receives an Actor-
local proxy to the same logical Process authority, with no authority amplification
or mutable alias to the source wrapper. This does not make open files, sockets,
native handles, or arbitrary resources transferable. Process has no Core P-transfer
contract and cannot be supplied/captured into isolated parallel execution.

### Bootstrap data and acquisition identity

`process.args()` and `process.environment()` expose stable bootstrap content, not
live host state. For each accessor whose bootstrap state can be established
successfully, the ordered contents (the application-argument Strings, or the
represented native Environment entries) are established once for the lifetime of
that Protos Process. Every successful acquisition, through any Actor-local Process
capability/proxy denoting the same logical Process, observes that same content.
Contents belonging to distinct Protos Processes are independent even when they
happen to be equal.

Stable content is the portable contract; the identity of the container returned
by an acquisition is not. Separate successful acquisitions of `process.args()`, or
of `process.environment()`, from the same or from different Processes or Actors
have no portable identity relation in either direction. Portable code therefore
MUST NOT rely on these results being the same object and MUST NOT rely on them
being different objects:

```text
a: process.args()
b: process.args()
a === b    -> unspecified
a !== b    -> unspecified

e1: process.environment()
e2: process.environment()
e1 === e2  -> unspecified
e1 !== e2  -> unspecified
```

The same holds for every observation derived from identity: `identityHashOf`,
default equality and hash where they derive from identity, and `IdentityMap`
keying. An implementation may return one retained object, materialize a fresh
object per acquisition, share immutable backing storage, defer conversion, or
memoize and later rematerialize results, provided the retained content contract
holds: count, order, values, native-name semantics, representability, and
success/failure outcome are identical for every acquisition. No global
semantic-identity registry, permanent wrapper allocation, or stable physical
address is required.

The result of `process.args()` is an ordinary frozen `Array` (§23) and follows the
ordinary Array identity and Actor/P transfer rules of
`../semantics/VALUES_AND_COLLECTIONS.md` and the concurrency modules. The result of
`process.environment()` is an `Environment` (§24); it does not become an `Array`
or `Map`, and any Actor transfer of an already acquired Environment follows the
independently applicable ordinary transfer rules. This section grants no new Actor
or P transferability. Process itself has no Core P-transfer contract and this
section does not make it available inside P.

An Actor that has an explicitly delegated Process capability and calls one of
these accessors observes the same stable content as every other acquisition from
that logical Process; it does not receive a pass-by-value copy of another Actor's
accessor result.

If bootstrap data is invalid so that an accessor consistently fails, no
successful result is produced by that acquisition and no identity relation is
created among separate failure Error objects. Error construction and identity
remain governed by the standard Error semantics. Once Process termination commits,
no Process capability/proxy from that execution domain remains usable to acquire
these results; any value already copied across an independently permitted
isolation boundary follows that destination value's ordinary lifetime rules.

---
### Standard Polyglot embedding bootstrap and authority

This subsection applies when a host embeds Protos through a standard Polyglot
Context. Module placement of host evaluations is owned by
`../semantics/MODULES.md` (Host-initiated evaluations in an embedded
RootActor).

Each Polyglot Context has at most one Protos Process, created lazily. Building
the Context, or querying its binding scope before any evaluation, does not
create the Process, the RootActor, or Core runtime state. The first valid host
evaluation initializes the Process and its RootActor and executes the
RootActor's initial module.

Only that initial module receives the bootstrap-local slots defined in this
section: `process` always, and `filesystem`, `network`, `resolver`, `entropy`, `clock`, `timing`, `execution` and `hostPaths` only
when the corresponding independent authority is granted, under Root filesystem
capability provisioning, Root network capability provisioning and Root resolver
capability provisioning, Root entropy capability provisioning, Root Clock capability provisioning, Root Timing capability provisioning, Root external execution capability provisioning and Root host path capability provisioning. Later host entries do not receive implicit duplicates
of those slots.

Process arguments, environment, and standard streams are derived from the
embedding language environment supplied by the Polyglot host (the Truffle
`TruffleLanguage.Env`), and remain governed by §§23–25, including their
snapshot and authority rules. Filesystem authority is bounded by the authority
the host grants to the Context. Loading Core library resources from the
distribution, language home, or an internal packaged resource confers no
general filesystem authority. No default `Network` capability is created
unless the host explicitly grants network authority; `NETWORK.md` owns network
semantics. The standard Polyglot embedding defines no Resolver grant: neither
the Context's socket authorization nor any other Context permission confers
one, so an embedded Process's initial `resolver` slot is absent (Root resolver
capability provisioning). Entropy is independently controlled by the explicit
`protos.AllowEntropy` option, defaulting to `false` (Root entropy capability
provisioning). Clock is independently controlled by `protos.AllowClock`,
default `false` (Root Clock capability provisioning). Timing is independently
controlled by `protos.AllowTiming`, default `false` (Root Timing capability
provisioning). External execution is
independently controlled by `protos.AllowExecution`, default `false`; no other
Context permission, including permission to create host processes, confers it
(Root external execution capability provisioning).

The Process persists across host evaluations in the same Context; evaluations
do not repeat bootstrap. Concurrent host entries that would execute unsafely in
the same RootActor are rejected rather than serialized by a universal call
gate. An unhandled Error that terminates the RootActor terminates the Process
(`../concurrency/ACTORS.md` §24C and §32); a later evaluation in the same
Context does not recreate or restart the Process.

A host evaluation and a host-initiated invocation of an extracted Closure
execute without an implicit Task, may suspend, and may leave asynchronous work
pending when they return, under `../concurrency/FUTURES_AND_TASKS.md` §29,
"Suspendible host-initiated RootActor entries".

Closing the Context respects §28 Process-Control Boundary: Process
termination, revocation of Process-local authority, and transfer of remaining
resources to host cleanup custody. No guest callback executes after the
terminal boundary. `IO_CORE.md` owns the detailed resource lifecycle rules.

#### Embedding filesystem grant

The Context's effective file-access authorization, after every restriction the
host applies, is the host grant that determines eligibility for the initial
`filesystem` slot. That authorization may come from the Context's I/O access
configuration, from host filesystem access, from a host-supplied custom
filesystem provider, or from a broad access grant only insofar as file access
remains effectively authorized after restrictions. Without effective
file-access authorization, the `filesystem` slot is absent, never bound to
`null`.

The provisioned capability never exceeds the host's effective authority. Every
operation through it is performed through the provider configured for the
Context and is bound by that provider's restrictions; an implementation must
not bypass a virtual, restricted, or custom provider by accessing a broader
host filesystem directly. Internal Core resource access creates no guest
Filesystem authority. The slot remains bootstrap-local as stated above: it is
not a global binding and is not injected into later host entries.

#### Embedding filesystem base

The base of the initial Filesystem capability is the Context's effective
working directory, interpreted within the namespace authorized by the Context's
filesystem provider. `Path.relative()` denotes that base, and every guest Path
supplied to the capability is interpreted relative to it under `FILESYSTEM.md`
§20 and §20.1. There is no mutable Process-global Protos working directory.
The base is not implicitly the host's physical root, and no operation falls
back to a broader host filesystem. Links, aliases, mounts, and concurrent
namespace changes cannot carry resolution outside the authorized namespace.

Provisioning fails closed. When the host grants effective file access but the
Context's working-directory base cannot be safely represented and confined
within the configured filesystem provider, initial Process bootstrap fails
before any source expression of the initial module executes.

The failure is reported to the embedding host as a bootstrap provisioning
failure. It is not silently converted into a successful bootstrap with the
`filesystem` slot absent, and it does not introduce a new public Protos Error
category. No Filesystem capability with an unconfined, approximated, or broader
base may be provisioned, and no partially established Filesystem capability
becomes reachable by guest code.

This failure condition does not require a physical host directory for virtual
or custom filesystem providers. It applies when a safely representable and
confined base cannot be established, not merely because an ordinary filesystem
operation could subsequently fail; such operation failures after successful
provisioning remain governed by `FILESYSTEM.md` and `IO_CORE.md`.

Failed provisioning follows the existing bootstrap cleanup and lifecycle rules:
a failed bootstrap establishes no reusable Process and is not the termination
of an established Process. Without effective file-access authorization, the
`filesystem` slot remains absent as stated above. Successful provisioning does
not require eager initialization of filesystem operation resources that the
program does not use.

#### Embedding network grant and thread policy

The Context's effective socket-access authorization, after every restriction
the host applies, is the explicit host grant for the initial `network` slot
under Root network capability provisioning. A broad access grant counts only
through the socket authorization it effectively confers. Socket authorization
is the host-side permission; the Network capability is the guest-side
possession of authority derived from it. Without effective socket
authorization, the `network` slot is absent. With it, the provisioned
`Network` is bounded by the authority the host actually granted, exposes only
the standardized `NETWORK.md` operations, and acquires connections or
listeners only through `connectTcp()` and `listenTcp()`. Addresses and
endpoints remain data, not authority. This grant introduces no public network
policy object, endpoint, protocol, DNS, or datagram option, and no automatic
Actor or isolated-parallel transfer.

Network provisioning is independent of the Context's permission to create
guest threads: that permission is not a precondition for receiving `network`.
An implementation must respect both the socket authorization and the effective
thread policy. When guest thread creation is not permitted, the implementation
must not introduce hidden threads that execute guest code; explicit suspension
in such a Process follows `../concurrency/FUTURES_AND_TASKS.md` §29,
"Suspension in a Process without guest thread creation", and isolated parallel
work follows `../concurrency/PARALLEL_EXECUTION.md` §71.7D. Host-only threads or
equivalent backend machinery remain under Process and Context custody, never
execute guest code, and are retired by Process termination. An unused Network
capability creates no poller, worker, or network resource. After termination,
every Network-derived capability is unusable and no guest callback runs. No
per-Actor networking model or mandatory scheduler is implied.

## 23. Process Arguments

`process.args()` returns an ordinary Core `Array` containing exactly the application-argument Strings supplied to the Protos execution, in the order supplied. The Array is frozen before it is exposed.

The result has no Process-specific type, prototype, or protocol. Its `size`, `at`, indexing, `each`, equality, identity, freezing, mutation-failure, and Actor/P transfer behavior are exactly those of the standard `Array` defined in `../semantics/VALUES_AND_COLLECTIONS.md` for a frozen receiver; this document adds no operation to it and removes none. In particular, mutation such as `atPut` fails under the ordinary frozen-Array rule.

Every element is a valid Protos `String`. Freezing is shallow, which is sufficient because every element is an immutable String.

An empty application-argument sequence produces an empty frozen `Array`.

The host-launcher/executable argument corresponding to facilities such as POSIX `argv[0]` is not part of this application-argument sequence.

Program/executable identity, invocation details, and host-native argv representation are outside this I/O model.

The complete portable argument sequence is validated as one operation. If any application argument supplied by the host cannot be represented as a valid Protos String, `process.args()` fails rather than returning a partial Array, deferring failure to a later `at(index)`, introducing invalid Unicode, or using lossy conversion.

The application-argument sequence is one stable Process-bootstrap content established for the lifetime of that Protos Process. Every successful `process.args()` call yields an Array with the same argument count, order, and String values.

Representability is part of that same stable contract. If the supplied bootstrap argument sequence cannot form the complete portable String sequence, repeated `process.args()` calls for that Process fail consistently with that bootstrap condition; an implementation must not make one call fail and a later call succeed merely by re-reading a changed host-native argument area, changing conversion strategy, or observing host mutation after Process bootstrap.

Conversely, once the portable argument sequence has been established successfully, later mutation or rewriting of host-native argv storage, launcher metadata, process-title storage, or another host representation does not alter the Protos content and cannot make a later `process.args()` call fail or return different values. The Array returned by one call is frozen, so no Protos code can alter the content observed by another acquisition through the returned value.

This stability does not require eager String allocation or copying at Process startup. An implementation may retain an immutable captured representation, validate eagerly or lazily, cache conversion results, or use another representation strategy, provided all calls are observationally equivalent to one bootstrap-time logical content and keep the success/failure outcome stable. Container identity across acquisitions is governed by §22 and is not portable.

`process.args()` does not re-query a live operating-system process-information facility on each invocation. A future host/native process-inspection API may expose mutable or best-effort native argument information separately, but that information is not the standardized Protos application-argument content.

Host-specific APIs may later expose a native representation separately.

Arguments are immutable Process bootstrap data, not live Process authority. An acquired argument Array is an ordinary frozen Array and may be supplied to another Actor according to the ordinary transfer rules for such Arrays; such transfer is distinct from calling `process.args()` through a delegated Process capability as defined in §22.

---
## 24. Environment

`process.environment()` returns the Process's standardized read-only `Environment` snapshot.

`Environment` is outside the required Core prelude and is not specified as a subtype of `Map`.

The portable protocol is conceptually:

```text
environment.get(name)
environment.contains(name)
environment.each(block)
```

`name` must be a Protos `String`.

A lookup name must also be losslessly representable as exactly one valid native environment-variable name in the represented Environment's native name domain. If the supplied String cannot be represented there — for example because the native environment format forbids one of its characters, uses a representation that cannot encode the String losslessly, or would require truncation, replacement, normalization, delimiter reinterpretation, or another lossy transformation — both `get(name)` and `contains(name)` signal a query-name representation/validity error.

Such a failure is not absence. `get(name)` must not return `null`, and `contains(name)` must not return `false`, merely because an implementation cannot express the requested Protos String as a native environment name. The failure is determined before value decoding or ordinary lookup-result selection.

If the String is a valid representable native name, lookup then uses the represented environment's native name-identity rules. Native case-insensitive comparison where applicable is an identity rule, not permission to apply implementation-selected Unicode normalization or lossy case conversion before entering the native name domain.

This rule deliberately leaves the concrete native name repertoire at the host/environment boundary. Protos does not require POSIX byte-name rules, Windows environment-block rules, or any particular native encoding as universal language semantics. It does require implementations representing the same native environment to agree that an unrepresentable query is an error rather than silently treating it as a missing binding.

`get(name)` returns the String value when the named variable exists and is representable as valid Protos Unicode text. It returns `null` when the variable is absent after a valid representable-name lookup. It signals an error when the variable exists but its value cannot be represented as a valid Protos String.

`contains(name)` returns whether the variable exists according to the represented environment's native name-identity rules after the query name has passed the representation/validity check above. It does not need to decode the variable's value merely to determine existence; therefore an existing entry with a non-Unicode value still makes `contains(name)` return `true` when its name is representable and matches.

Environment lookup distinguishes an absent valid native name from a Protos String that cannot be losslessly represented as one native environment-variable name; the latter makes both get and contains fail rather than returning null/false.

`each(block)` invokes the callback with `(name, value)` String pairs in one canonical Environment iteration order.

After the complete portable `(String, String)` representation validation described below succeeds, entries are ordered by their `name` Strings using lexicographic comparison of Unicode scalar values. At the first scalar position where two names differ, the name whose scalar value is numerically smaller comes first. If one name's scalar sequence is an exact prefix of the other, the shorter name comes first. Equal name Strings cannot occur as two distinct entries because the Environment is a single-valued mapping under its native name-identity rules.

This ordering is defined directly for Environment enumeration; it does not require or define a general String ordering operator. It performs no Unicode normalization, locale collation, native case folding, filesystem-style comparison, or host-environment ordering. The already represented Protos String values are compared exactly as scalar sequences.

`block` uses the same ordinary polymorphic callback-invocation domain as the standard Core `each` operations; `Environment.each` is not Closure-only. After ordinary receiver/argument evaluation has established the Environment and supplied `block`, the operation validates that `block` is callable without invoking it. A non-callable callback fails at that point, before Environment entry representability validation and before any user callback can run.

After callback callability has been established, and before the first callback invocation of that `each(block)` call, the Environment validates that every entry belonging to the portable snapshot can be represented as a valid `(String, String)` pair. If any entry's name or value is not representable as a Protos String, `each(block)` signals the representation error and invokes `block` zero times for that call.

This ordering gives deterministic validation precedence when more than one condition is invalid: callback callability is established first; complete Environment-to-String representability is established second; callback execution begins only after both validations succeed. Neither validation invokes arbitrary user callback code.

This prevalidation makes portable-representation failure atomic with respect to user callbacks: an implementation cannot expose an implementation-dependent prefix/subset of valid entries and only then discover an invalid-Unicode entry according to host enumeration order.

When all required validation succeeds and every callback invocation returns normally, `each(block)` returns the Environment receiver itself. Callback return values are ignored for the `each` result; the result is not `null`, the last callback result, a newly allocated collection, or an implementation-selected value. An empty valid Environment therefore invokes the callback zero times and still returns its receiver.

The rule does not require a particular physical representation or a second host-environment read. The Process Environment is already a stable snapshot; an implementation may validate eagerly when constructing that snapshot, cache validation state, retain native entries, or validate on first enumeration, provided each call has the observable behavior above.

Once representability has been established, callbacks are invoked in the canonical Environment name order defined above. The order is therefore portable for one standardized Environment snapshot and cannot depend on host enumeration order, native environment-block ordering, hash-table layout, decoder/materialization order, or implementation scheduling.

If `block` itself signals an error or otherwise performs an ordinary non-local control effect, callbacks that already occurred earlier in that canonical order are not rolled back and later entries are not invoked by that call. The prevalidation guarantee concerns Environment-to-String representation failure, not transactional execution of arbitrary Protos code.

No entry is silently omitted because it cannot be represented as String. Host-specific/native APIs may expose such entries losslessly through a separate native representation.

Environment variable name identity follows the semantics of the represented environment. In particular, a POSIX-like environment may distinguish case while a Windows-like environment may treat names case-insensitively.

The standardized portable Environment is a single-valued mapping under those native name-identity rules. The Process bootstrap environment therefore must not expose two or more native entries that compare as the same environment-variable name under the represented environment's own identity semantics.

If the supplied native bootstrap environment contains such duplicate-equivalent entries, `process.environment()` fails rather than constructing an Environment whose `get(name)`, `contains(name)`, or `each(block)` behavior would depend on host enumeration order, first/last-match convention, case-preserving spelling, or implementation-specific deduplication.

This duplicate-name validation is performed against native environment-name identity, before any rule that would make ambiguity depend on conversion to Protos String. Two POSIX-like names that differ only by case remain distinct because that represented environment treats them as distinct; two Windows-like names that differ only by case conflict when that represented environment treats them as the same name.

Duplicate-equivalent entries are rejected even when their values happen to be equal. Equality of values does not make duplicate callback count, preserved name spelling, or future native-boundary behavior semantically unambiguous.

The standardized view does not silently choose the first entry, choose the last entry, merge entries, or invent a canonical spelling. A host-specific/native environment API may expose a raw environment representation separately when an embedding needs to preserve host states that do not form a valid standardized Environment mapping.

The standardized portable Environment view is immutable for the Process lifetime. Core v0.1 provides no operation to mutate or reload the current Process environment.

The represented native/bootstrap environment itself is one stable Process-bootstrap snapshot. Repeated successful `process.environment()` calls observe the same stable content defined in §22, the same native-name domain, the same set of native entries, the same native name-identity relationships, and therefore the same standardized Environment lookup/enumeration semantics.

Acquisition validity is part of that stable bootstrap contract. If the supplied bootstrap environment cannot form a valid standardized Environment — for example because it contains duplicate-equivalent native names under the represented environment's own identity rules — repeated `process.environment()` calls for that Process fail consistently with that same bootstrap condition. An implementation must not make one acquisition fail and a later one succeed by re-reading a changed host environment, observing native mutation, changing enumeration order, or switching first/last-winner policy.

Conversely, once `process.environment()` has successfully established the standardized snapshot, later mutation of an operating-system environment block, embedding-host environment object, launcher state, or other native source does not add, remove, rename, or change bindings in that Protos Environment and cannot make a later `process.environment()` acquisition fail.

This stability does not require eager copying, decoding, or complete String validation at Process startup. The implementation may capture a native snapshot representation, materialize the Environment lazily, cache duplicate-name or representation metadata, and validate individual String conversions according to the existing `get`, `contains`, and `each` rules. Those choices are permitted only when every acquisition is observationally equivalent to one bootstrap-time native Environment snapshot, and keeps the acquisition success/failure outcome stable.

`process.environment()` therefore does not re-query a live host environment on each invocation. A future host/native environment-inspection facility may expose mutable, refreshed, or raw native state separately, but such state is not the standardized Process Environment.

Protos does not place invalid Unicode, surrogate escapes, or lossy replacements into `String` merely to preserve arbitrary host environment bytes. Host-specific/native APIs may expose exact native representations separately.

The snapshot is Process bootstrap data, not live Process authority. The identity of separately acquired Environment objects is not portable and is governed by §22.

---
## 25. Standard Input, Output, and Error

Process standard streams are independently optional byte-oriented capabilities.

When available:

```text
process.stdin()  -> ByteReadable
process.stdout() -> ByteWritable
process.stderr() -> ByteWritable
```

They do not inherently expose text, buffering, terminal, seek, file, or lifecycle protocols merely because a particular host resource happens to possess such properties.

In particular, standard-stream capabilities do not expose `Closable` by default. Their underlying lifecycle belongs to the Process/host.

Redirection changes the resource behind a standard-stream capability, not the capability protocol itself.

A standard output may therefore be backed by a terminal, file, pipe, null sink, logging facility, cluster service, or another host-defined destination while remaining a ByteWritable capability.

### 25.1 Availability

Availability of stdin, stdout, and stderr is independent.

Requesting an unavailable standard-stream capability fails. It does not return `null` and does not fabricate a silent dummy stream.

Absence of stdin is distinct from EOF:

```text
process.stdin() unavailable    -> capability acquisition error
stdin.read(n) returns null     -> EOF on an available input sequence
```

An available input connected to an empty source or null device is an ordinary input resource whose reads may immediately produce EOF.

An available output connected to a sink that intentionally discards bytes is an ordinary successful ByteWritable resource. Successful writes to such a sink are not treated as unavailable output.

If an already acquired standard stream later encounters a broken pipe, host failure, or other I/O error, the affected operation fails normally. That is an operation failure, not retroactive absence of the capability.

Availability of each standard stream is established at Process bootstrap and remains semantically stable for the Process lifetime. A host may internally redirect or replace implementation resources only when the observable capability contract remains the same.

The standardized `process.stdin()`, `process.stdout()`, `process.stderr()`, and corresponding `*Encoding()` accessors are synchronous capability/configuration lookups over that already-established Process bootstrap state. They do not perform a new external acquisition whose completion may wait, and invoking them does not introduce hidden Protos suspension.

An implementation may lazily allocate an ordinary local wrapper, proxy, descriptor object, or other representation when one of these accessors is called, but that materialization must itself be non-waiting in the semantic sense required here. If making a usable standard-stream binding available would require an operation that can wait — for example negotiating a remote service, waiting for a device, opening a deferred external endpoint, or performing another asynchronous host acquisition — that work belongs to Process-host/bootstrap provisioning or to a separately specified asynchronous capability-acquisition protocol. It must not be hidden inside these non-Future accessors.

Failure of one of these accessors therefore reports only the already-established unavailability or invalid bootstrap configuration applicable to that binding. It is not a delayed asynchronous attempt to discover whether the host can eventually obtain a stream.

Standard-stream accessors are non-waiting lookups over bootstrap-established bindings; pay-as-you-grow may defer local representation allocation, but not a potentially waiting external acquisition behind a non-Future call.

Each available standard-stream binding denotes one Process-local logical byte stream for the Process lifetime. Repeated calls to `process.stdin()`, `process.stdout()`, or `process.stderr()` do not create fresh independent input sequences or output-ordering domains.

The runtime may return the same capability object on repeated access or distinct Actor-local/view/proxy objects. Physical object identity is not normative. Every capability obtained for one standard-input binding participates in that binding's single `ByteReadable` input-consumption ordering domain. Every capability obtained for one standard-output or standard-error binding participates in that binding's single logical `ByteWritable` output flow and its ordering/backpressure semantics.

This remains true if an implementation internally duplicates native descriptors/handles, rematerializes a proxy, or replaces a host/backend object while preserving the standard-stream binding. Such implementation machinery cannot duplicate stdin bytes, create per-access stdout/stderr ordering domains, reset logical stream state, or otherwise make repeated accessor calls behave like opening independent resources.

`stdout` and `stderr` remain distinct logical output bindings even if a particular host routes both to the same backend destination. Their lack of a Protos-defined relative order is not changed by accidental backend identity.

Repeated calls to a corresponding `*Encoding()` accessor may likewise return the same `Encoding` object or semantically equivalent immutable descriptors; their physical identity is not normative. The encoding association belongs to the stable standard-stream binding, not to whichever capability object happened to be returned by one accessor call.

**Persistent CLI REPL input authority (D298-C2-R1).** In a persistent CLI REPL
session stdin is unavailable from bootstrap for the Process lifetime, because
the host command-input channel belongs exclusively to the REPL (§22).
`process.stdin()` fails, on every call, under the existing capability
acquisition error rules for an unavailable standard stream; neither Error
object identity nor diagnostic wording is prescribed. That absence is not EOF, `null`, a
fabricated empty readable, a dynamically revoked stream, a busy condition or a
new operation-failure protocol. Delegated views of the Process obtain no
additional input authority. stdout, stderr, their encoding associations, their
ordered byte flows and every independent grant are unaffected.

Core v0.1 defines no required `hasStdin()`, `hasStdout()`, or `hasStderr()` query.

### 25.2 Standard-stream text encoding

For each available standard stream, the Process also defines a host-selected text encoding:

```text
process.stdinEncoding()  -> Encoding
process.stdoutEncoding() -> Encoding
process.stderrEncoding() -> Encoding
```

The encoding association is established at Process bootstrap and remains semantically stable with the corresponding standard-stream binding.

If the corresponding stream capability is unavailable, requesting its associated encoding also fails.

Accordingly, in a persistent CLI REPL session `process.stdinEncoding()` is
absent and fails under the same existing capability acquisition error rules as
`process.stdin()` (§25.1), without prescribing Error identity or wording; `stdoutEncoding()` and `stderrEncoding()` are
unaffected.

The returned Encoding need not be one of the four portable named encodings. It may be a host-provided encoding descriptor.

The fundamental standard stream remains byte-oriented. Text access is obtained by explicitly layering a `TextReader` or `TextWriter` over the byte capability using the corresponding Process encoding.

Conceptually:

```text
TextReader(process.stdin(), process.stdinEncoding())
TextWriter(process.stdout(), process.stdoutEncoding())
TextWriter(process.stderr(), process.stderrEncoding())
```

A host or standard library may provide convenient preconstructed text adapters, but those adapters are not the fundamental standard-stream protocol and do not change the byte-oriented Process contract.

No global relative ordering is guaranteed between stdout and stderr. Each is its own ordered output flow.

---
## 26. Actors and Process-Local I/O Authority

A Process may contain only its RootActor or may contain additional Actors according to the concurrency model.

Host capabilities are not implicitly inherited when another Actor is created.

A new Actor receives only capabilities explicitly provisioned for it at creation or explicitly delegated to it later according to the relevant Actor/capability transfer mechanism.

The Process capability itself is not an ordinary cross-Actor value that should be copied merely to grant one subordinate facility. Instead, authority is delegated at the granularity appropriate to the facility.

Selecting the exit status (§28.2) is reserved to the RootActor: a delegated Process proxy does not carry it to another Actor.

For example, an Actor that needs output may receive an Actor-safe output capability without automatically receiving stdin, environment, filesystem authority, or every other capability held by the delegator.

A live non-transferable host resource such as an open file or socket is not made transferable merely because another Actor needs equivalent access. The runtime may instead provision an Actor-local proxy/capability routed to an appropriate service while preserving the observable protocol and isolation semantics.

### Non-transferable live resources are never auto-proxied

Actor transfer of an existing live resource and provisioning a new proxy are
different semantic operations.

If a `send()`/`request()` payload or reply graph contains a live resource that is
non-transferable under the concurrency model, transfer fails with the ordinary
`NonTransferableValue` rule. The runtime must not make that transfer succeed by
silently creating a proxy, reopening the resource, duplicating a native handle,
or substituting another routed capability.

An Actor-local proxy/capability may be provisioned only through a distinct
facility whose contract defines its resource target, authority, identity,
ordering, failure, cancellation, close/lifetime, and state-sharing semantics.
Such a proxy is a new capability value; it is not the original resource becoming
transferable.

Different Actors may therefore hold distinct Actor-local capability objects that ultimately refer to the same Process-local service without sharing ordinary mutable Protos object identity.

`TcpAcceptor` (`NETWORK.md` §§8 and 11) is a normative example of such explicit Actor-local provisioning. Each `TcpAcceptor` derives from one specific logical listener, and every Actor-local representation derived from that listener shares its logical acceptance domain. One Process may contain multiple independent logical listeners; their acceptance domains are never merged, and each `TcpListener` keeps the owning authority of its own resource. Process-local custody provides no path to recover `Network` authority or any other listener. Different Actors of the same Process may hold distinct acceptance capabilities denoting the same logical acceptance domain; each Actor obtains its own connections when it accepts, and the Protos representations share no mutable state between Actors. Provisioning grants no `Network` or other additional authority, requires no mediation by RootActor or any other ordinary Actor, and may use internal host mechanisms. This capability has no remote provisioning between Processes, and its existence creates no general I/O resource-transfer facility; it remains provisioning of a distinct capability, not transfer of the original live listener.

The runtime may optimize same-Process access aggressively. No observable message hop through RootActor or another ordinary Actor is required merely because Process is the semantic custodian of the capability.

Process-local standard input, including repeated accessor results and capabilities delegated to multiple Actors, denotes the one logical input sequence of that standard-input binding unless a stronger explicitly different host capability is provisioned separately. Distinct Actor-local proxies for that stdin therefore share the `ByteReadable` input-consumption ordering domain rather than creating independent streams.

Each Actor's own read invocation order is preserved. Reads issued concurrently by independently progressing Actors have no predetermined cross-Actor order; routing/admission may choose either request first, but once chosen that relative order is stable and determines which request receives the next logical input. Bytes, EOF, and failures are not duplicated or reassigned merely because requests arrived through different proxies or native completions occurred in a different host order.

Delegated capability objects that denote the same standard output denote one logical output flow even when different Actors hold distinct Actor-local proxies. Each Actor's write invocation order is preserved. Writes issued concurrently by independent Actors have no predetermined cross-Actor order, but the routed output flow chooses one stable order for them; successful writes are not byte-interleaved merely because they arrived through different proxies.

This ordering does not impose a global scheduler order between Actors and does not make proxy object identity observable as an ordering primitive. It is only the serialization required by the shared output flow once competing writes reach that flow.

---
## 28. Process-Control Boundary

Process termination does not synthesize successful TCP `abort()` or its Future.
Explicit TCP retirement (`NETWORK.md` §9.1) remains subject to the authority
revocation and host-custody rules below, including when cleanup fails: no
resource returns to program custody. This adds no termination policy.

The Protos Process I/O and bootstrap model owned by this document does not itself define the creation or control of external operating-system children. Those operations belong exclusively to the separately granted external execution capability specified in `EXTERNAL_PROCESS.md` (Root external execution capability provisioning).

An external OS child is not a Protos Process, and launching one creates no Protos execution domain. Process IDs, `kill`, POSIX signals, process groups and sessions remain outside portable Protos, except that `EXTERNAL_PROCESS.md` §7.1 defines the end of a group that the execution capability itself created.

The separation is semantic:

```text
Protos Process
    != operating-system process
```

Terminating a Protos Process means terminating that Protos execution domain. In a standalone launcher this may naturally cause the hosting operating-system process to exit; in a managed runtime it need not terminate the operating-system process that hosts other Protos execution domains or runtime services.

Process termination is a resource-custody boundary, not an implicit successful `close()`, `flush()`, `sync()`, `shutdownRead()`, or `shutdownWrite()` over every I/O object formerly reachable from that Process. Termination does not synthesize user-visible lifecycle Futures, run arbitrary Protos cleanup callbacks, promise buffered output propagation, establish durability, or convert pending I/O into successful operation results.

Once Process termination commits, no Process-local I/O capability or proxy from that execution domain remains usable by Protos code. Host/runtime machinery must revoke or detach the terminated Process's routes to Process-local authority even when the hosting operating-system process, runtime service, or backend remains alive.

Any live backend resource whose remaining custody exists solely on behalf of the terminating Process transfers to implementation/host cleanup custody. That cleanup must no longer depend on reachability, garbage-collection timing, or execution of Protos code in the terminated Process. The implementation may release such resources synchronously or asynchronously and may use backend-specific safe cleanup mechanisms, but it must not return them to program custody or resurrect a usable Protos capability merely because cleanup is delayed, fails, or has uncertain backend state.

Termination does not roll back I/O effects that committed before the termination boundary. Pending or internally executing operations need not be allowed to finish merely to make Process termination graceful; implementation/host cleanup may cancel, abandon, or finish backend work as required to safely retire the Process. No portable Protos program may infer from Process termination whether an unobserved pending operation produced additional host-visible effect beyond effects already constrained by that operation's own commitment semantics.

A backend resource deliberately shared independently of the terminating Process is not necessarily destroyed merely because one Process loses access to it. Termination releases/revokes that Process's authority and custody contribution; it does not revoke separately provisioned authority held by another Process, host service, peer, or external principal.

Exact physical-release timing and backend consequences after custody has transferred to the host/runtime are outside portable Protos semantics, just as failed-close residual cleanup state is. A standalone operating-system process may obtain stronger automatic reclamation from its host; a managed runtime must provide the same Protos-level authority revocation without relying on whole-OS-process exit.

External OS children created under `EXTERNAL_PROCESS.md` expose stdin/stdout/stderr endpoints that use the I/O protocols defined here and in `BYTE_IO.md`. Live children and endpoints held exclusively on behalf of a terminating Process are resources in the sense of this section: termination revokes guest access and transfers them to host-only cleanup custody, including the best-effort termination and reap obligation of `EXTERNAL_PROCESS.md` §8, which covers the whole group of a child started in its own group. A Filesystem capability, including a confined or virtual one, does not confine an external OS child.

Termination of a persistent CLI REPL session (`:quit`, `:exit` or end of command input) follows `../concurrency/FUTURES_AND_TASKS.md` §29 (Persistent CLI REPL execution and suspension): no new ordinary guest execution is admitted except the required cancellation and cleanup of the RootActor incarnation's root asynchronous scope, a suspended submitted unit is invalidated and never resumed, guest cleanup that already committed is not undone, and residual host resource custody follows this section unchanged. This introduces no arbitrary preemption and no new interrupt policy.

Selecting an exit status (§28.2) does not terminate the Protos Process, and no Protos program can end an operating-system process that hosts it.

### 28.1. Opt-in standalone cooperative interruption (D297-C1-R1, D314-B)

The standalone executable provides the valueless, default-off option
`--cooperative-interrupt`, accepted once before a direct SOURCE filename, before
`-e` and its source, or before the logical MODULE entry of ordinary `run`.
For `run` it may precede or follow the subcommand, always before the entry.
After the entry the identical token is an ordinary application argument.
Duplicates, attached values and incompatible modes are usage errors (status 2).
The policy excludes programmatic CLI calls, Polyglot embedding, RootActor
service mode, REPL, Debug Adapter, bundled Tools, help and version.

Initial support is Linux x86-64 on JVM and Native distributions. The host sources
are SIGINT, including Ctrl+C from a real controlling terminal and external SIGINT
without a controlling terminal, and SIGTERM. Both request the same interruption.
A signal that the program inherits as ignored stays ignored, which is not an
error. Any other selection that cannot be established fails visibly before
application execution, without fallback and with no handler left installed.

Acceptance begins after ordinary host preparation, application provisioning and
package preflight, before the first guest expression. The exact existing
application RootTask is associated before its first ordinary guest instruction.
At most one accepted interruption before association is retained and delivered
through existing pre-start cancellation. An accepted interruption requests only
that Task's existing cooperative cancellation. Repeated interruption, by the same
or the other signal, is idempotent: it adds no stronger request, timeout,
escalation, Task, scheduler or Actor, does not cut cleanup short and does not
change the exit status selected by the first accepted signal. Before acceptance
begins, the ordinary host behavior of each signal applies.

The launcher-side application execution boundary seals acceptance when observing
the terminal application outcome, before Process, Context, RuntimeHost and package
resource retirement; exceptional exit seals the extent as well. A request accepted
after Task terminalization but before sealing may affect launcher status without
rewriting the Task outcome. Requests after sealing are ignored throughout
retirement until the exact previous host handlers are restored, once, including
exceptional exit paths. The request is not forwarded to external children.

Exit status is the status selected by the program (§28.2), or 0 when none was
selected, for ordinary completion without accepted interruption; 1 for an
ordinary application, provisioning or cleanup failure, or unrelated cancellation;
2 for usage; 70 for internal toolchain failure, including failure to restore the
previous handlers; and, for accepted interruption with completed or cancelled
guest outcome and no prevailing failure, 130 when the first accepted signal was
SIGINT and 143 when it was SIGTERM. A failed guest outcome always retains
failure precedence, Error identity and terminal diagnostic trace. A restoration
failure preserves earlier diagnostics. Statuses 130 and 143 are launcher classifications,
not a new Future state or proof of operating-system signal termination.

The policy grants no Filesystem, Entropy, Clock, Timing, Network, Screen,
Clipboard, native-library or other authority and creates no guest selector,
bootstrap slot, prototype, Error family, public signal API or signal object.
It never executes arbitrary guest code in a signal handler, injects asynchronous
exceptions, preempts ordinary execution or cancels an entire Context or Actor.
The option is independent of the standalone Filesystem ordinary-access-profile
assurance selector: neither enables the other, and each retains its own admission
rules when both are selected for ordinary application execution.

Existing cancellation boundaries and producer/consumer independence in
`../concurrency/FUTURES_AND_TASKS.md` §23, structured ownership and cancellation
unwind in §24, `ensure` in `../semantics/EXECUTION_AND_CONTROL.md`, cleanup
precedence in `../semantics/ERRORS.md` and commitment/custody in `IO_CORE.md`
remain authoritative. Observing an already-resolved Future acquires no new
cancellation boundary. Applications may deliberately compose a bounded operation
with ordinary `future().value()` to reach actual suspension in the same Actor.

Screen and Clipboard restoration remain ordinary application cleanup under
`TERMINAL.md` and `CLIPBOARD.md`; Filesystem commitment and publication receipts
remain governed by `FILESYSTEM.md`. Interruption provides no implicit close,
rollback, retry, autosave, deadline, forced termination or guaranteed cleanup.
Non-suspending CPU execution and unfinished cleanup have no bounded liveness
promise: with this option SIGTERM does not end such a program, and only SIGKILL,
which allows no cleanup, does. External interruption is distinct from an application's normal Quit
confirmation and may abandon unsaved in-memory data without reversing committed
effects. This bounded launcher policy does not change the distinction between
Protos Process termination and operating-system process control, and is not a
portable POSIX signal API. Any broader host-signal API remains outside this document.

### 28.2. Program-selected exit status (D312-B)

`process.setExitCode(code)` records the exit status of a standalone program and
returns `null`. It ends, interrupts and flushes nothing: execution continues, and
the status is used when the program finishes.

```protos
process.setExitCode(main(process.args()))
```

`code` is an Integer from 0 to 255. Any other value, or any other number of
arguments, fails the call with an Error, without truncation and without changing
the recorded status. Every value in the range is allowed, including 1, 2, 70,
130 and 143, which the launcher also uses; the number alone does not identify who
selected it. The last successful call wins, and 0 selects success again.

The call succeeds only when all of these hold; otherwise it fails with an Error and
changes nothing:

- the program was started by the standalone executable as a direct SOURCE, with
  `-e`, with `run` or with `debug`. The REPL, RootActor service mode, embedding,
  bundled Tools and Test Tool Cases do not admit it;
- the caller executes in the RootActor. Another Actor fails even if it holds a
  Process proxy. An imported module needs a Process capability passed to it;
- the application RootTask is not terminal. Its structured children and its
  `ensure` cleanup may still select the status.

The exit status is the first of these that applies:

1. 70, for an internal toolchain failure;
2. 1, for an application, provisioning or cleanup failure, or an unrelated
   cancellation;
3. 130 or 143, for an accepted interruption (§28.1);
4. the selected status;
5. 0.

Usage errors keep status 2, before any guest execution. Output already written is
kept, but the program must wait for its own writes: if one fails and its Error
escapes, status 1 applies. Other Actors are stopped as without a selection and
cannot change the status.

The normal exit code of an external child can be passed on directly with
`process.setExitCode(status.exitCode())`. After a signal termination `exitCode()` is
`null` (`EXTERNAL_PROCESS.md`), so that call fails and the program must choose a
status itself.

---


### Root network capability provisioning (D047)

D047 / specification revision `0.1.388` keeps Network authority separate
from Process authority. When the host grants the initial program a default Core
`Network` capability, before the first source expression it provisions an
additional local slot named `network` on the same initial `moduleContext`. When
no default network authority is granted, that slot is absent rather than bound to
`null`.

The slot is bootstrap-local, not prelude/global state, an intrinsic, import side
effect, or service locator. Imported modules do not receive it automatically and
possessing `Process` cannot recover it. Additional or more restricted Network
capabilities may be supplied explicitly. Network authority is not implied by
Filesystem authority or by source/package loading authority.

`Network`, `TcpConnection`, and `TcpListener` have no initial Actor- or P-transfer
contract; `NETWORK.md` owns their networking semantics while the concurrency
specifications own boundary behavior.

The standalone CLI grants this slot, through the `--allow-network` application
permission or by default (Standalone CLI default application grants),
only to the initial application RootActor module and never to bundled Tools. The external-project Test Tool Case grant below is a distinct Tool
option, not this application permission.

### Root resolver capability provisioning (D223-A1)

D223-A1 keeps name-resolution authority separate from Process, Filesystem and
Network authority. When the host independently grants the initial program a
`Resolver` capability (`NETWORK.md` §14), before the first source expression it
provisions an additional local slot named `resolver` on the same initial
`moduleContext`. Without that grant the slot is absent rather than
bound to `null`. The grant is separately optional: each of `filesystem`,
`network` and `resolver` may be present or absent independently, and the
existing `process`, `filesystem`, `network` and `resources` slots are
unchanged.

The standalone CLI recognizes the boolean `--allow-resolver` flag, independent
of Network and every other grant; an application that selects no capability may
also receive Resolver by default (Standalone CLI default application grants). The flag grants only
the private `resolver` slot of the initial application RootActor module for
direct SOURCE, `-e`, REPL, `run`, `debug`, SOURCE services and package MODULE
services. It is unavailable to bundled Tools, help and version invocations.
It may appear once before the application entry (including before or after
`run` or `debug`); duplicates and forms with `=` are CLI errors with status 2.
After the file, expression or package entry it is an application argument.
This selection creates no global Process permission and no automatic grant to
imports, other Actors, isolated P operations or child Processes. It changes no
standard Polyglot embedding authorization contract.

No existing authority implies a Resolver grant. Process authority, Filesystem
authority, a `Network` capability, host socket permissions, thread-creation
permissions, and source/package import authority each confer no `resolver`
slot, and a `resolver` slot confers none of them. The slot is bootstrap-local,
not prelude/global state, an intrinsic, import side effect, or service locator.
Imported modules, other Actors' module contexts, and later host evaluations do
not receive it automatically, and possessing `Process` cannot recover it.

A granted Resolver lives at most as long as its Process incarnation and its
provisioning host. Its host resources are retired when it is closed or when the
host that provisioned it is closed; Process termination makes it unusable and
no guest callback runs afterwards. A Resolver has no Actor- or P-transfer
contract (`NETWORK.md` §§11, 14.9).

### External-project Test Tool Case Network and Resolver grants (D282-B1)

The bundled Test Tool exposes a narrowly scoped exception for external project
Cases. It is a Test Tool option surface, not an application permission, and it
does not redefine either capability or the application permission syntax and
error classification above:

- After the `test` subcommand, `--allow-network` and `--allow-resolver` are
  independent, valueless, default-off Test Tool options interpreted by the Test
  Tool's own option parser. Each is accepted at most once and only together
  with an explicit `--project`. Without `--project`, duplicated, or with an
  attached `=` form, they are Test Tool option errors, never a repository-mode
  execution. A token consumed as the literal value of another selected option
  is that value, never a grant. Before the `test` subcommand the same spellings
  remain application permissions, which are unavailable to bundled Tools.
- Neither option grants any authority to the Test Tool Process, test
  declaration evaluation, declaration rematerialization, signature validation,
  imported modules or Actors created by a Case. Neither implies the other.
- Each Case admitted for execution receives its own authentic `Network` and/or
  `Resolver` capability only as the `network` and/or `resolver` slot of the
  ordinary frozen environment passed to the selected Test, after its
  declaration was rematerialized and its complete signature validated. Without
  the corresponding option the slot is absent, not bound to `null`. Host-private
  preparation may precede declaration evaluation where Process construction
  requires it, but performs no connect, listen or lookup and is never
  guest-visible.
- No grant is provisioned for listing, a valid empty shard, or a Case that
  never reaches execution admission.
- The granted capabilities are bound to that Case's fresh Process incarnation:
  its termination retires them and the resources they acquired under the
  existing Process termination and host custody rules of this document and
  `NETWORK.md`. The provisioning host and its shared host infrastructure
  outlive individual Cases. Cancellation, Timing observation and resource
  semantics are unchanged.

### Root entropy capability provisioning (D243-C)

Entropy is a live, narrow, independently host-granted capability whose contract
is owned by `ENTROPY.md`. When and only when the host grants it to
the initial RootActor, the host installs the local slot `entropy` on that
initial SOURCE or MODULE's private `moduleContext` before the first source
expression. Without the grant, the slot is **absent**, not bound to `null`.
The same rule applies to direct and explicit message-service initial entries.

The authority-free frozen `Entropy` protocol cannot mint a concrete grant.
This slot is bootstrap-local, not a prelude/global binding, import effect,
service locator, public module export or recoverable Process operation.
Imported modules, later host-initiated entries and Actors created from the
RootActor do not inherit it. The Process capability, Filesystem, Network,
Resolver, permission to import SOURCE/MODULE code, socket/file/thread access,
foreign interop and inspection do not imply entropy authorization. Nor does
Entropy confer any of those permissions.

In the standalone CLI the `--allow-entropy` selection is independent
of `--allow-network`, service mode and other grants; without any selection,
Standalone CLI default application grants apply. In standard Java Polyglot
embedding, only an explicit enabled `protos.AllowEntropy` option grants it;
that option defaults to `false` and is not implied by `allowAllAccess`,
`allowIO`, file, socket or thread permission. The Context's first initial
module alone receives the grant; subsequent evaluations do not.

The grant is owned by at most one Process incarnation and host. Its usable
authority is revoked at `close()`, Process termination or host closure, without
running guest code in a terminated Actor. Revocation affects no independent
grant. The grant has no ordinary Actor or isolated-P transfer contract,
although completed generated Bytes are ordinary data (`ENTROPY.md` §4).

### Root Clock capability provisioning (D253-C1)

`CLOCK.md` owns the independently host-granted synchronous Clock protocol.
Only when the host authorizes it, the host installs the genuine grant as the
local slot `clock` before the first expression of the initial RootActor SOURCE
or MODULE. In a MODULE it belongs to the private initializer context, never
implicitly to the public module object. This applies to both direct-entry and
message-service bootstrap. Without authorization the slot is absent.

The CLI selects `--allow-clock` independently; without any selection,
Standalone CLI default application grants apply. Standard Polyglot embedding
selects `protos.AllowClock`, default `false`; `allowAllAccess`, host access,
`allowIO`, file/socket/native access, inspection and `protos.AllowEntropy` do
not imply it. Clock grants none of those permissions. Later host evaluations,
imports and spawned Actors receive no automatic `clock` slot. Service READY
preserves the grant; Process/Context termination or host revocation retires it.

### Root Timing capability provisioning (D269-F2)

`TIMING.md` owns the independently host-granted monotonic Timing protocol.
Only when the host authorizes it, the host installs the genuine grant as the
local slot `timing` before the first expression of the initial RootActor SOURCE
or MODULE. In a MODULE it belongs to the private initializer context, never
implicitly to the public module object. This applies to both direct-entry and
message-service bootstrap. Without authorization the slot is absent, not bound
to `null`. The slot is installed once per Process incarnation: later host
evaluations and the resumption of a suspended initialization never duplicate
it.

The CLI selects `--allow-timing` independently; without any selection,
Standalone CLI default application grants apply. Standard Polyglot embedding
selects `protos.AllowTiming`, default `false`; `allowAllAccess`, host access,
`allowIO`, file/socket/native access, host thread creation, inspection,
`protos.AllowClock` and `protos.AllowEntropy` do not imply it. Timing grants
none of those permissions, and Clock does not imply Timing or the reverse.
Imports, service READY and spawned Actors receive no automatic `timing` slot;
explicit same-Process `Actor.spawn` provisioning is owned by `TIMING.md` §8.
Timing authority has its own lifecycle: service READY preserves the grant;
Process termination, Context shutdown or host revocation retires it and its
registrations without guest execution (`TIMING.md` §7).

### Bundled Test Tool interactive presentation authority (D292-C1-R1, D293-C1-R1)

When the bundled Test Tool's interactive presentation is explicitly selected
(`protos test --tui`), the CLI may provision the Test Tool's own Process with
exactly the authority its presentation needs: the host-authorized native
libraries of its terminal Screen (`ncursesw` and `libc`) and the existing
monotonic Timing grant as its initial RootActor `timing` slot. These grants
belong exclusively to the explicitly selected Tool presentation. They never
extend to Case discovery, rematerialization, execution or Process snapshots,
which keep the authority they have without the selection, and they neither
imply nor are implied by any explicit Case grant, such as the Test Tool's
`--allow-timing`. Without the selection no such grant exists. This introduces
no general bundled Tool authority mechanism and does not change the embedding
or native-access permission contract. The same existing Timing grant serves
both the presentation refresh deadline and the single shared cooperative
admission-pause timer. Pause and irreversible Stop affect admission only;
already admitted Cases retain their independent execution authority. No grant
is acquired for unadmitted work, and no new authority or delegation is added.

### Root external execution capability provisioning (D229-B1)

`EXTERNAL_PROCESS.md` owns the independently host-granted external OS execution
capability. Only when the host grants it to the initial RootActor,
the host installs the genuine grant as the local slot `execution` before the
first expression of the initial RootActor SOURCE or MODULE. In a MODULE it
belongs to the private initializer context, never implicitly to the public
module object. This applies to both direct-entry and message-service bootstrap.
Without the grant the slot is absent, not bound to `null`.

The slot is bootstrap-local, not a prelude/global binding, import effect,
service locator, public module export or recoverable Process operation.
Imported modules, later host-initiated entries and Actors created from the
RootActor do not inherit it; explicit Actor delegation is governed by
`EXTERNAL_PROCESS.md` §9. Process, Filesystem, Network, Resolver, Entropy,
Clock and Timing authority, socket/file/thread or host-process-creation permission,
import authority, foreign interop and inspection do not imply it, and it
implies none of them.

The standalone CLI selects the grant with `--allow-execution`; without any
selection, Standalone CLI default application grants apply. Standard
Polyglot embedding selects it only with the explicit option
`protos.AllowExecution`, which defaults to `false`. No generic host permission suffices: in particular
`allowCreateProcess`, `allowAllAccess`, `allowIO`, native access, FFM,
`protos.AllowEntropy`, `protos.AllowClock`, `protos.AllowTiming` and the Filesystem, Network and
Resolver selections do not imply it. Selecting it never widens the native
permissions the host actually confers, and a host that cannot sustain the
custody and cleanup obligations of `EXTERNAL_PROCESS.md` §8 does not provision
it. Later host evaluations, imports and spawned Actors receive no automatic
`execution` slot. Launch, custody and `ExitStatus` semantics are owned by
`EXTERNAL_PROCESS.md`.

Process termination revokes the grant and every child and endpoint access
derived from it, under §28 and `EXTERNAL_PROCESS.md` §8. Revocation affects no
independent grant of another Process or Context.

### Root host path capability provisioning (D310-G)

`FILESYSTEM.md` §20.6 owns the `hostPaths` capability. Only when the host grants
it, the host installs it as the local slot `hostPaths` of the initial RootActor
module, SOURCE or MODULE, before its first expression. In a MODULE it belongs to
the private initializer context. Without the grant the slot is absent, not bound
to `null`.

The slot is bootstrap-local, not a prelude/global binding, import effect,
service locator or public module export. Imported modules, other Actors,
isolated P and other Processes do not receive it. No other grant implies it, and
it implies none of them. In particular it does not change the `filesystem` grant
or its provider policy.

The standalone CLI selects it with the valueless option `--allow-host-paths`,
given at most once and recognized only where the other capability options are;
without any selection, Standalone CLI default application grants apply. Embedding
and bundled Tools do not provide it. Process termination revokes it with every
Filesystem located through it.

### Standalone CLI default application grants (D307-C)

The standalone `protos` command line trusts the local program its user starts.
Its published default policy is itself a host grant, decided by the launcher
before guest execution; it adds no ambient authority to the language.

**Default.** An ordinary application invocation (direct SOURCE file, `-e`,
REPL, `run` or `debug`) that selects no capability of this set receives all of
them, as if each had been granted individually:

- `filesystem`, over the directory in which `protos` was invoked, with the
  portable policy;
- `network`, `resolver`, `entropy`, `clock`, `timing` and `execution`; and
- `hostPaths`, whose relative text starts at that same directory.

The set is closed. A capability introduced later is not granted by default
unless this section is changed to include it.

**Explicit selection.** Selecting any capability of the set, with
`--allow-filesystem=<directory>`, `--allow-network`, `--allow-resolver`,
`--allow-entropy`, `--allow-clock`, `--allow-timing`, `--allow-execution` or
`--allow-host-paths`,
replaces the default: the application receives exactly the capabilities it
lists. `--filesystem-mode` and
`--assure-filesystem-ordinary-access-profile` keep requiring an explicit
`--allow-filesystem=<directory>`; neither applies to the default Filesystem.
`--allow-library`, `--foreign-provider-path` and `--inspect` remain explicit,
are never part of the default and do not replace it.

**`--restricted`.** This option suppresses the default. Alone it grants no
capability of the set; combined with explicit selections it grants exactly
those. It is valueless, is given at most once and is recognized only before the
application entry; for `run` and `debug` the regions before and after the
subcommand are one region. After the entry it is an application argument. A
valued form, a repetition, or use with a bundled Tool, help or version is a
usage error with exit status 2 before provisioning or guest execution.

**Services and other hosts.** An application started with
`--service=<binding>` never receives the default; it receives only what is
explicitly selected. `--restricted` is accepted there and has no additional
effect. Bundled Tools, the Test Tool's Cases and every embedding likewise
receive no default from this section and keep their own contracts.

**Unavailable default capability.** If the host cannot provision a capability
that was granted only by default, the launcher reports it on standard error
before guest execution, leaves that slot absent and starts the program with the
rest. An explicitly selected capability that cannot be provisioned still
refuses the bootstrap with exit status 1. Neither case substitutes another
provider or a different directory. The default Filesystem emits no notice about
its provider policy. For an `execution` capability granted only by default, the
host may defer the part of its provisioning that can be verified only by loading
its native process provider until the first `start`. A failure found then fails
that `start` with `IOError` and creates no child; the slot remains present.

**Reach.** Default grants follow the same rules as explicit ones: they are slots
of the RootActor's initial module only. Imported modules, other Actors, isolated
P, other Processes, and package preflight, resolution and materialization do not
receive them. Source text, a project manifest or lock, any other project file
and environment variables can neither enable, widen nor suppress this policy;
only the command line selects it.

Neither the default, an explicit selection nor `--restricted` is a sandbox. They
determine which Protos capabilities the application receives, not the
operating-system authority of the process that hosts it; untrusted programs
require isolation established outside Protos.

### Host grants and trusted native libraries (D259-B2+A)

Filesystem, Network, Resolver, Entropy, Clock, Timing, external execution, host path, and other
capability grants govern the corresponding Protos APIs of a Protos Process.
They do not confine a C library the host explicitly authorized as
`TRUSTED_IN_PROCESS` (`../semantics/FFI.md`): such a library runs with the
authority of the operating-system process that hosts the Protos Process, which
may host other Protos Processes. Library authorization introduces no Core
capability and no bootstrap slot.

The `protos` command line authorizes libraries with the repeatable option
`--allow-library alias=target`, which must appear before the application
entry. The target is an exact load name or an absolute path, with the meaning
of `../semantics/FFI.md`. The option is accepted for file, `-e`, and REPL
entries and for the `run` and `debug` application modes; it is not offered by
the bundled `test`, `package`, `lint`, `format`, or `language-server` tools.
A duplicate alias, a malformed assignment, or a relative target is a
configuration error. The option does not by itself grant the trust required to
load the FFM provider JAR. It changes no existing grant and does not affect
`process.args()`.

### RootActor message-service bootstrap entry authority (D225-B1)

When the host explicitly selects the optional RootActor message-service bootstrap
entry (`../concurrency/ACTORS.md` §32), the RootActor's initial module receives
exactly the bootstrap-local capabilities that an ordinary initial RootActor
module receives under the same host grants: `process` always, and each of
`filesystem`, `network`, `resolver`, `entropy`, `clock`, `timing`, `execution`, `hostPaths` and, where applicable, `resources` only when
the existing host policy provisions it, under Root bootstrap acquisition, Root
filesystem capability provisioning, Root network capability provisioning, Root
resolver capability provisioning, Root entropy capability provisioning, Root Clock capability provisioning, Root Timing capability provisioning, Root external execution capability provisioning and Root host path capability provisioning. These grants remain independent of one another.

Selecting the message-service entry is not itself a grant. In particular it is
not authorization to grant Network, Resolver, Entropy, Clock, Timing, external execution or host paths, it creates no capability that the
host policy would not otherwise provision, and it does not imply any other grant.
The standalone CLI does not apply its default application grants to this entry
(Standalone CLI default application grants).
Module source that the host makes resolvable for the Process, such as an
embedding's application module catalog, is code, not authority: modules loaded
from it are ordinary imported modules and receive none of these slots.

The slots are installed on that initial module's `moduleContext` before its first
source expression, remain bootstrap-local RootActor state while the RootActor
later serves messages, and are not reachable through the RootActor's behavior,
an `ActorRef` or `GroupRef` denoting the RootActor, or message dispatch. Imported
modules, Actors created by the service, and their module contexts do not acquire
them; such an Actor receives authority only through an explicit transfer or
delegation contract, and `Network`, `Resolver`, `Entropy`, `Clock` and the other live resources
without such a contract still fail ordinary Actor transfer with
`NonTransferableValue`.

Process termination, including termination after a fatal RootActor failure, and
the host's release of the Process retire these capabilities and their resources
exactly as for a direct-entry Process.
